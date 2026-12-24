package inc.`fun`.joyride.skydive

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.accessibilityservice.GestureDescription.StrokeDescription
import android.graphics.Path
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.hypot

/** A continued stroke keeps one Android pointer down across separate commands. Main thread only. */
internal class SkydiveGesture(private val ax: SkydiveWindows, private val screen: Rect,
    private val overlay: SkydiveOverlays, private val holdLimitMs: Long) {
    private companion object {
        // About 50 pixels a second. Android throws a page from 50 dp a second.
        const val CREEP_PX = 8f
        const val CREEP_MS = 150L
        // Some drawing apps read one point per frame, so a fast finger would cut the corners.
        const val DRAW_PX_PER_MS = 1.5f
        const val DRAW_POINT_MS = 34L
        const val DRAW_LONGEST_MS = 10_000L
        // Android can't take back a stroke, so a long one is drawn in pieces of about this length.
        const val DRAW_PIECE_MS = 700L
    }
    private val main = Handler(Looper.getMainLooper())
    private var held: Touch? = null
    private var lastId = 0L
    private var flying = 0
    private var landed = Long.MIN_VALUE / 2
    // The click can run just after Android reports the end of the touch.
    val touching get() = flying > 0 || SystemClock.uptimeMillis() - landed < 500L

    private inner class Touch(val id: Long, var x: Float, var y: Float) {
        var stroke = StrokeDescription(at(x, y), 0, 16, true)
        var pending = false
        var cancelled = false
        val expiry = Runnable { if (held === this) cancel() }

        fun send(done: (Boolean) -> Unit) {
            pending = true
            dispatch(stroke) { ok ->
                pending = false
                if (!ok) clear()
                if (cancelled && ok) release {}
                done(ok && !cancelled)
            }
        }

        fun clear() {
            main.removeCallbacks(expiry)
            if (held === this) held = null
        }

        fun release(done: (Boolean) -> Unit) {
            clear()
            // Only continue the original pointer. Never retry a failed release as a new tap.
            dispatch(stroke.continueStroke(at(x, y), 0, 1, false), done)
        }
    }

    private var drawings = 0

    /** Draws along [points] without lifting the finger. */
    private fun trace(points: List<Pair<Float, Float>>, done: (Boolean) -> Unit) {
        val mine = ++drawings
        val steps = points.zipWithNext { a, b -> maxOf((hypot(b.first - a.first, b.second - a.second) / DRAW_PX_PER_MS).toLong(), DRAW_POINT_MS) }
        val slow = minOf(1f, DRAW_LONGEST_MS / maxOf(steps.sum(), 1).toFloat())
        fun piece(from: Int, before: StrokeDescription?) {
            val path = at(points[from].first, points[from].second)
            var to = from
            var time = 0L
            while (to < points.lastIndex && time < DRAW_PIECE_MS) {
                time += (steps[to++] * slow).toLong()
                path.lineTo(points[to].first, points[to].second)
            }
            val more = to < points.lastIndex
            val last = maxOf(time, 45)
            overlay.point(points[to].first, points[to].second, false, last)
            val stroke = before?.continueStroke(path, 0, last, more) ?: StrokeDescription(path, 0, last, more)
            dispatch(stroke) { ok ->
                if (!ok || !more) done(ok)
                else if (mine == drawings) piece(to, stroke)
                else dispatch(stroke.continueStroke(at(points[to].first, points[to].second), 0, 1, false)) { done(false) }
            }
        }
        piece(0, null)
    }

    fun cancel(id: Long? = null) {
        if (id == null) drawings++
        // A cancel may arrive before its down, or after a later gesture has begun.
        if (id != null) {
            if (id < lastId) return
            lastId = id
        }
        val touch = held ?: return
        if (touch.cancelled) return
        touch.cancelled = true
        main.removeCallbacks(touch.expiry)
        if (!touch.pending) touch.release {}
    }

    private fun at(x: Float, y: Float) = Path().apply { moveTo(x, y) }

    fun apply(method: String, p: JSONObject, width: Int, height: Int, done: (Boolean) -> Unit) {
        val sx = screen.width().toFloat() / width
        val sy = screen.height().toFloat() / height
        val x = onScreen(p.optInt("x", p.optInt("from_x", -1)), width, screen.width()).toFloat()
        val y = onScreen(p.optInt("y", p.optInt("from_y", -1)), height, screen.height()).toFloat()
        if (!screen.contains(x.toInt(), y.toInt())) return done(false)
        val phase = p.optString("phase")
        val id = p.optLong("gesture_id", -1)
        val touch = held
        if (touch != null && (touch.pending || touch.cancelled || method != "drag" ||
                id != touch.id || id <= 0 || (phase != "move" && phase != "up"))) return done(false)
        if (phase == "down" && id <= lastId) return done(false)
        // Later points of a touch go to the window where it started.
        if (method != "skydive_cursor" && phase != "move" && phase != "up" && overlay.covers(x, y)) return done(false)
        overlay.point(x, y, method == "click" || phase == "down" || (method == "drag" && phase.isEmpty()))
        when (method) {
            "skydive_cursor" -> done(true)
            "click" -> dispatch(StrokeDescription(at(x, y), 0,
                if (p.optString("mouse_button") == "right") 600 else 45), done)
            "pinch" -> {
                // Both fingers stay on the screen, clear of its edges, where Android has gestures of its own.
                val edge = screen.width() * .08f
                val most = screen.width() * .3f
                val middle = x.coerceIn(edge + most, screen.width() - edge - most)
                val near = screen.width() * .06f
                val (from, to) = if (p.getBoolean("in")) near to most else most to near
                if (overlay.covers(middle - from, y) || overlay.covers(middle + from, y)) return done(false)
                dispatch(done, *listOf(-1, 1).map { side ->
                    StrokeDescription(at(middle + side * from, y).apply { lineTo(middle + side * to, y) }, 0, 400)
                }.toTypedArray())
            }
            "draw" -> {
                val points = p.getJSONArray("points")
                val all = mutableListOf(x to y)
                for (i in 1 until points.length()) points.getJSONArray(i).let { point ->
                    val next = (point.getInt(0) * sx).coerceIn(0f, screen.width() - 1f) to (point.getInt(1) * sy).coerceIn(0f, screen.height() - 1f)
                    // A long line is drawn in parts, so it can end between them. Android rejects a part that goes nowhere.
                    val from = all.last()
                    val parts = ceil(hypot(next.first - from.first, next.second - from.second) / (DRAW_PX_PER_MS * DRAW_PIECE_MS / 2)).toInt()
                    for (part in 1..parts) all.add(from.first + (next.first - from.first) * part / parts to from.second + (next.second - from.second) * part / parts)
                }
                trace(all, done)
            }
            "drag" -> when (phase) {
                "down" -> {
                    lastId = id
                    val next = Touch(id, x, y)
                    held = next
                    main.postDelayed(next.expiry, holdLimitMs)
                    next.send(done)
                }
                "move" -> {
                    if (touch == null) return done(false)
                    // Android rejects an empty continuation. Keep the existing pointer instead.
                    if (x == touch.x && y == touch.y) return done(true)
                    val path = at(touch.x, touch.y).apply { lineTo(x, y) }
                    touch.stroke = touch.stroke.continueStroke(path, 0, 32, true)
                    touch.x = x
                    touch.y = y
                    touch.send(done)
                }
                "up" -> if (touch != null && touch.x == x && touch.y == y) touch.release(done) else done(false)
                "" -> {
                    // Android refuses a path that leaves the screen, and the last part of this one is built later.
                    val endX = (p.getInt("to_x") * sx).coerceIn(0f, screen.width() - 1f)
                    val endY = (p.getInt("to_y") * sy).coerceIn(0f, screen.height() - 1f)
                    overlay.point(endX, endY, false, 200)
                    val far = endY - y
                    // Sideways, the throw is what turns a page or opens a menu.
                    if (abs(far) <= abs(endX - x))
                        return dispatch(StrokeDescription(at(x, y).apply { lineTo(endX, endY) }, 0, 200), done)
                    // A finger that lifts at full speed throws the page almost three times too far, also when it rests first.
                    // One that creeps over the last pixels leaves the page where it is.
                    val part = 1 - minOf(CREEP_PX, abs(far) / 2) / abs(far)
                    val nearX = x + (endX - x) * part
                    val nearY = y + far * part
                    val move = StrokeDescription(at(x, y).apply { lineTo(nearX, nearY) }, 0, 200, true)
                    dispatch(move) { ok ->
                        if (ok) dispatch(move.continueStroke(at(nearX, nearY).apply { lineTo(endX, endY) }, 0, CREEP_MS, false), done)
                        else done(false)
                    }
                }
                else -> done(false)
            }
            else -> done(false)
        }
    }

    private fun dispatch(stroke: StrokeDescription, done: (Boolean) -> Unit) = dispatch(done, stroke)

    private fun dispatch(done: (Boolean) -> Unit, vararg strokes: StrokeDescription) {
        val gesture = GestureDescription.Builder().apply { strokes.forEach(::addStroke) }.build()
        flying++
        fun land(ok: Boolean) {
            flying--
            landed = SystemClock.uptimeMillis()
            done(ok)
        }
        val callback = object : AccessibilityService.GestureResultCallback() {
            override fun onCompleted(description: GestureDescription) = land(true)
            override fun onCancelled(description: GestureDescription) = land(false)
        }
        val accepted = try { ax.dispatchGesture(gesture, callback, main) }
        catch (e: RuntimeException) {
            Log.w("Joyride", "Touch dispatch failed", e)
            false
        }
        if (!accepted) land(false)
    }
}
