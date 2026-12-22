package inc.`fun`.joyride.skydive

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.*
import android.graphics.drawable.Drawable
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import inc.`fun`.joyride.R
import kotlin.math.roundToInt

/** The cursor tip, pulse and injected touch all share the same screen coordinate.
 * Only the images move. Gesture delivery never waits for an animation. */
internal class SkydivePointer(context: Context) : FrameLayout(context) {
    private val d = resources.displayMetrics.density
    private val glide = PathInterpolator(.2f, 0f, .15f, 1f)
    private val ink = 0xff161522.toInt()
    // A visual position only. Input authorization and gesture coordinates belong to the current window.
    private var destination: PointF? = null
    private var available = false
    private var greeting: SkydiveAnnouncement? = null
    private var greetingPending = false
    private var connecting = false
    private var greetingText = ""
    private var greetingStays = false
    private val look = Look(context)
    private var worn = Pointer.ARROW
    private val ring by lazy { HaloRing(grains = 150, core = true) }
    private val trail = HaloTrail(RING_DP * .66f * d, d)
    private val dust = Paint(Paint.ANTI_ALIAS_FLAG)
    private var last = 0L
    private var time = 0f
    private var heard = 0f
    private var loud = 0f
    private val cursor = ImageView(context).apply {
    }
    private val shadow = Paint().apply { setShadowLayer(2.5f*d, 0f, 1f*d, 0xbd10142c.toInt()) }
    // Animate only rotation, around the tip. Gliding and pressing own translation and scale.
    private val idle = CursorIdle()
    private val rocking = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = CursorIdle.PERIOD_MS
        repeatCount = ValueAnimator.INFINITE
        addUpdateListener { cursor.rotation = idle.angle(it.currentPlayTime) }
    }
    private val pulse = object : View(context) {
        private val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        override fun onDraw(canvas: Canvas) {
            pen.color = ink
            pen.strokeWidth = 5 * d
            canvas.drawCircle(width/2f, height/2f, 27*d, pen)
            pen.color = Color.WHITE
            pen.strokeWidth = 3 * d
            canvas.drawCircle(width/2f, height/2f, 27*d, pen)
        }
    }
    private val halo = object : Drawable() {
        override fun draw(canvas: Canvas) = ring.draw(canvas, bounds.exactCenterX(), bounds.exactCenterY(), RING_DP * d, time, loud, 0f)
        override fun setAlpha(alpha: Int) {}
        override fun setColorFilter(filter: ColorFilter?) {}
        @Deprecated("Deprecated in Java")
        override fun getOpacity() = PixelFormat.TRANSLUCENT
    }

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        setWillNotDraw(false)
        clipChildren = false // Let the greeting's shadow extend beyond the text view.
        // Touch coordinates and the parked cursor are measured from the left edge.
        layoutDirection = LAYOUT_DIRECTION_LTR
        addView(pulse, (62*d).toInt(), (62*d).toInt())
        addView(cursor, (44*d).toInt(), (44*d).toInt())
        wear(look.pointer)
        look.watch(this) { if (look.pointer != worn) wear(look.pointer) }
        targetChanged(false)
    }

    /** Loudness of the user's voice, from 0 to 1. */
    fun hear(level: Float) { heard = maxOf(heard, level.coerceIn(0f, 1f)) }

    /** Runs the ring and draws its loose grains behind it. */
    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (worn != Pointer.HALO || cursor.alpha == 0f) {
            last = 0L
            return
        }
        if (!ValueAnimator.areAnimatorsEnabled()) return
        val now = SystemClock.uptimeMillis()
        val dt = if (last == 0L) 0f else ((now - last) / 1000f).coerceAtMost(.1f)
        last = now
        time += dt
        loud += (heard - loud) * (dt * 10f).coerceAtMost(1f)
        heard *= 1f - (dt * 5f).coerceAtMost(1f)
        trail.step(dt, cursor.x + cursor.pivotX, cursor.y + cursor.pivotY)
        trail.each { x, y, radius, alpha, turn ->
            dust.color = haloTint(turn + time * .04f, alpha)
            canvas.drawCircle(x, y, radius, dust)
        }
        cursor.invalidate()
        if (trail.count > 0 || loud > .02f) postInvalidateOnAnimation() else postInvalidateDelayed(33L)
    }

    /** Changes the picture and keeps the point that taps where it is. */
    private fun wear(next: Pointer) {
        worn = next
        if (next == Pointer.HALO) {
            // The ring needs the GPU, and draws past its 44 dp box.
            cursor.setLayerType(LAYER_TYPE_NONE, null)
            cursor.setImageDrawable(halo)
        } else {
            cursor.setLayerType(LAYER_TYPE_SOFTWARE, shadow)
            cursor.setImageResource(next.art)
        }
        trail.clear()
        invalidate()
        cursor.pivotX = next.x * d
        cursor.pivotY = next.y * d
        val at = destination ?: return
        cursor.animate().cancel()
        cursor.translationX = at.x - cursor.pivotX
        cursor.translationY = at.y - cursor.pivotY
        val sx = flipX(at.x)
        val sy = flipY(at.y)
        cursor.scaleX = sx * .4f
        cursor.scaleY = sy * .4f
        cursor.animate().scaleX(sx).scaleY(sy).setDuration(320)
            .setInterpolator(android.view.animation.OvershootInterpolator(3f)).start()
    }

    // Mirror the picture near an edge that would cut it off.
    private fun flipX(x: Float) = if (worn != Pointer.HALO && x + (45 - worn.x)*d > width) -1f else 1f
    private fun flipY(y: Float) = if (!worn.upright && y + (45 - worn.y)*d > height) -1f else 1f

    private fun prepareBubble() {
        if (greeting != null) return
        greeting = SkydiveAnnouncement(context, GREETING_MS, besideCursor = true).apply {
            // Keep the moving tip in front. A separate alpha layer would clip the soft shadow.
            translationZ = -1f
            forceHasOverlappingRendering(false)
        }
        addView(greeting, LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.TOP or Gravity.START).apply {
            rightMargin = (12*d).roundToInt()
        })
    }

    fun connecting() {
        prepareBubble()
        connecting = true
        greetingPending = true
        showIfReady()
    }

    /** [stay] keeps the words up until the first action, for something the user should repeat. */
    fun greet(text: String, stay: Boolean = false) {
        if (greeting != null && !connecting) return
        prepareBubble()
        greetingText = text
        greetingStays = stay
        connecting = false
        greetingPending = true
        if (!available) targetChanged(false) else showIfReady()
    }

    fun finishConnecting() {
        connecting = false
        dismissGreeting()
        if (!available) targetChanged(false)
    }

    fun dismissGreeting() {
        greetingPending = false
        greeting?.fadeOut()
    }

    fun targetChanged(available: Boolean) {
        this.available = available
        pulse.animate().cancel()
        pulse.alpha = 0f
        if (available || connecting) {
            showIfReady()
        } else {
            greeting?.dismiss()
            cursor.animate().cancel()
            cursor.alpha = 0f
            stopIdle()
        }
    }

    private fun stopIdle() {
        rocking.cancel()
        cursor.rotation = 0f
        idle.reset()
    }

    override fun onDetachedFromWindow() {
        stopIdle()
        super.onDetachedFromWindow()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (oldw > 0 && oldh > 0) {
            cursor.animate().cancel()
            cursor.alpha = 0f
            destination = null
            if (connecting) greetingPending = true else dismissGreeting()
        }
        showIfReady()
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        val bubble = greeting ?: return
        if (bubble.visibility == VISIBLE) {
            // Align the middle of the bubble with the pointer, including wrapped text.
            val top = (cursor.y + middle - bubble.height / 2f).roundToInt()
            bubble.offsetTopAndBottom(top - bubble.top)
        }
    }

    // The arrow fills only the top of its box.
    private val middle get() = (if (worn == Pointer.ARROW) 17 else 22) * d

    private fun showIfReady() {
        if ((!available && !connecting) || width == 0 || height == 0) return
        // Show connection status before Home is ready without enabling input.
        if (cursor.alpha == 0f) {
            val last = destination
            // Park the pointer just left of center, one-third down the screen.
            val startX = width * .38f - cursor.measuredWidth / 2f + cursor.pivotX
            val startY = height / 3f - middle + cursor.pivotY
            move(last?.x ?: startX, last?.y ?: startY, false, 0)
        }
        val bubble = greeting ?: return
        if (!isAttachedToWindow) return
        if (!rocking.isStarted && ValueAnimator.areAnimatorsEnabled()) rocking.start()
        if (!greetingPending) return
        // onSizeChanged runs after measuring the children. Change the text outside that layout.
        if (isInLayout) {
            post { showIfReady() }
            return
        }
        val params = bubble.layoutParams as LayoutParams
        params.leftMargin = (cursor.x + cursor.width + (if (worn == Pointer.HALO) 16 else 8)*d).roundToInt()
        val text = if (connecting) context.getString(R.string.connecting) else greetingText
        greetingPending = !bubble.show(text, persistent = connecting || greetingStays)
    }

    fun point(x: Float, y: Float, press: Boolean = false, travelMs: Long = 100) {
        if (!available) return
        dismissGreeting()
        move(x, y, press, travelMs)
    }

    private fun move(x: Float, y: Float, press: Boolean, travelMs: Long) {
        val moved = destination?.equals(x, y) != true
        if (moved) destination = PointF(x, y)
        if (width == 0 || height == 0) return
        if (rocking.isStarted && (moved || press)) {
            idle.move(rocking.currentPlayTime, if (press) maxOf(travelMs, PRESS_MS) else travelMs)
        }
        val left = x - cursor.pivotX
        val top = y - cursor.pivotY
        val sx = flipX(x)
        val sy = flipY(y)
        // A move and its click often arrive before the same display frame. Scale independently
        // so the click never cancels the trip to the point or delays the injected gesture.
        if (moved || cursor.alpha == 0f) {
            cursor.animate().cancel()
            cursor.scaleX = sx
            cursor.scaleY = sy
            if (cursor.alpha == 0f) {
                cursor.translationX = left
                cursor.translationY = top
                cursor.alpha = 1f
            } else {
                cursor.animate().translationX(left).translationY(top)
                    .setDuration(travelMs).setInterpolator(glide).start()
            }
        }
        invalidate()
        if (!press) return
        if (worn == Pointer.HALO && ValueAnimator.areAnimatorsEnabled()) trail.burst(x, y) else ripple(x, y)
        cursor.scaleX = sx * .82f
        cursor.scaleY = sy * (if (worn == Pointer.HALO) .82f else .74f)
        cursor.animate().scaleX(sx).scaleY(sy).setDuration(PRESS_MS)
            .setInterpolator(android.view.animation.OvershootInterpolator(2f)).start()
    }

    private fun ripple(x: Float, y: Float) {
        pulse.animate().cancel()
        pulse.translationX = x - 31*d
        pulse.translationY = y - 31*d
        pulse.alpha = 1f
        pulse.scaleX = .25f
        pulse.scaleY = .25f
        pulse.animate().scaleX(1f).scaleY(1f).alpha(0f).setDuration(310).start()
    }

    private companion object {
        const val GREETING_MS = 4_000L
        const val PRESS_MS = 190L
        // From the ring's center to the edge of its picture.
        const val RING_DP = 41f
        // The same colors as HALO_TINT.
        val TINTS = arrayOf(floatArrayOf(.55f, .25f, 1f), floatArrayOf(.30f, .42f, 1f), floatArrayOf(.22f, .83f, 1f))
        fun haloTint(turn: Float, alpha: Float): Int {
            val at = 1f + kotlin.math.sin(turn * 2 * Math.PI).toFloat()
            val i = at.toInt().coerceAtMost(1)
            fun part(n: Int) = TINTS[i][n] + (TINTS[i + 1][n] - TINTS[i][n]) * (at - i)
            return Color.argb(alpha.coerceIn(0f, 1f), part(0), part(1), part(2))
        }
    }
}
