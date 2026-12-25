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
import kotlin.math.roundToInt

/** Touches the screen for the user. Main thread only. */
internal class SkydiveGesture(private val ax: SkydiveWindows, private val screen: Rect,
    private val overlay: SkydiveOverlays) {
    companion object {
        // About 50 pixels a second. Android throws a page from 50 dp a second.
        private const val CREEP_PX = 8f
        private const val CREEP_MS = 150L
        // Some drawing apps read one point per frame, so a fast finger would cut the corners.
        private const val DRAW_PX_PER_MS = 1.5f
        private const val DRAW_POINT_MS = 34L
        private const val DRAW_LONGEST_MS = 10_000L
        // Android can't take back a stroke, so a long one is drawn in pieces of about this length.
        private const val DRAW_PIECE_MS = 700L

        /**
         * Where the two fingers of a zoom land and lift around [x]. Both stay on the screen, clear of its edges, where Android has gestures of its own.
         * Whole pixels, because Android rounds a touch.
         */
        internal fun fingers(x: Float, width: Int, closer: Boolean): List<Pair<Float, Float>> {
            val edge = width * .08f
            val most = width * .3f
            val middle = x.coerceIn(edge + most, width - edge - most)
            val near = width * .06f
            val (from, to) = if (closer) near to most else most to near
            return listOf(-1, 1).map { side -> (middle + side * from).roundToInt().toFloat() to (middle + side * to).roundToInt().toFloat() }
        }
    }
    private val main = Handler(Looper.getMainLooper())
    private var flying = 0
    private var landed = Long.MIN_VALUE / 2
    // The click can run just after Android reports the end of the touch.
    val touching get() = flying > 0 || SystemClock.uptimeMillis() - landed < 500L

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

    /** Ends a drawing. */
    fun cancel() { drawings++ }

    private fun at(x: Float, y: Float) = Path().apply { moveTo(x, y) }

    fun apply(method: String, p: JSONObject, width: Int, height: Int, done: (Boolean) -> Unit) {
        val sx = screen.width().toFloat() / width
        val sy = screen.height().toFloat() / height
        val x = onScreen(p.optInt("x", p.optInt("from_x", -1)), width, screen.width()).toFloat()
        val y = onScreen(p.optInt("y", p.optInt("from_y", -1)), height, screen.height()).toFloat()
        if (!screen.contains(x.toInt(), y.toInt())) return done(false)
        // The two fingers of a zoom land beside this point, and are checked there.
        if (method != "pinch" && overlay.covers(x, y)) return done(false)
        overlay.point(x, y, method == "click" || method == "drag")
        when (method) {
            "click" -> dispatch(StrokeDescription(at(x, y), 0, 45), done)
            "pinch" -> {
                val fingers = fingers(x, screen.width(), p.getBoolean("in"))
                if (fingers.any { (from) -> overlay.covers(from, y) }) return done(false)
                dispatch(done, *fingers.map { (from, to) -> StrokeDescription(at(from, y).apply { lineTo(to, y) }, 0, 400) }.toTypedArray())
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
            "drag" -> {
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
