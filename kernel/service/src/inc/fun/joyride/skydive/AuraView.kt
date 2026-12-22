package inc.`fun`.joyride.skydive

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RuntimeShader
import android.os.SystemClock
import android.view.RoundedCorner
import android.view.View

internal enum class Aura(val energy: Float, val speed: Float, val grey: Float) {
    IDLE(.40f, .5f, 0f),
    CONNECTING(.55f, 1f, 0f),
    LISTENING(.45f, .8f, 0f),
    SPEAKING(.80f, 1.4f, 0f),
    WORKING(.90f, 2.6f, 0f),
    MUTED(.30f, .3f, 1f),
}

/** A colorful glow along the inside edge of the screen, or of a circle. It never takes touches. */
internal class AuraView(context: Context, private val circle: Boolean = false) : View(context) {
    private companion object {
        const val FRAME_MS = 33L
        const val SHADER = """
            uniform float2 size;
            uniform float radius;
            uniform float reach;
            uniform float phase;
            uniform float energy;
            uniform float grey;
            half3 tint(float t) {
                t = fract(t) * 4.0;
                half3 violet = half3(.49, .30, 1.0), pink = half3(1.0, .27, .62);
                half3 amber = half3(1.0, .66, .25), cyan = half3(.16, .80, 1.0);
                if (t < 1.0) return mix(violet, pink, half(smoothstep(0.0, 1.0, t)));
                if (t < 2.0) return mix(pink, amber, half(smoothstep(1.0, 2.0, t)));
                if (t < 3.0) return mix(amber, cyan, half(smoothstep(2.0, 3.0, t)));
                return mix(cyan, violet, half(smoothstep(3.0, 4.0, t)));
            }
            half4 main(float2 p) {
                float2 c = size * .5;
                float2 q = abs(p - c) - c + radius;
                // Distance from the rounded edge, growing inward.
                float d = radius - length(max(q, 0.0)) - min(max(q.x, q.y), 0.0);
                if (d < 0.0) return half4(0.0);
                float turn = atan((p.y - c.y) / size.y, (p.x - c.x) / size.x);
                float wave = .5 + .3 * sin(turn * 3.0 + phase * 1.7) + .2 * sin(turn * 5.0 - phase * 1.1);
                float glow = exp(-d / (reach * (.08 + .22 * energy) * (.55 + .75 * wave)));
                float a = glow * (.55 + .45 * energy) * (1.0 - smoothstep(reach * .6, reach, d));
                half3 color = mix(tint(turn / 6.2831853 + phase * .05), half3(.62), half(grey));
                return half4(color * half(a), half(a));
            }
        """
    }

    private val shader = RuntimeShader(SHADER)
    private val paint = Paint().apply { shader = this@AuraView.shader }
    private var last = 0L
    private var phase = 0f
    private var energy = 0f
    private var speed = 0f
    private var grey = 0f
    private var voice = 0f
    private var busyUntil = 0L

    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

    var state = Aura.IDLE
        set(value) {
            field = value
            invalidate()
        }

    /** Loudness of the user's voice, from 0 to 1. */
    fun level(value: Float) { voice = maxOf(voice, value.coerceIn(0f, 1f)) }

    /** Shows work for a moment after each action on the screen. */
    fun work() {
        busyUntil = SystemClock.uptimeMillis() + 1_500L
        invalidate()
    }

    private fun corner(): Float {
        if (circle) return minOf(width, height) / 2f
        return (rootWindowInsets?.getRoundedCorner(RoundedCorner.POSITION_TOP_LEFT)?.radius ?: 0).toFloat()
    }

    override fun onDraw(canvas: Canvas) {
        // Android can only run this shader on the GPU.
        if (width == 0 || height == 0 || !canvas.isHardwareAccelerated) return
        val now = SystemClock.uptimeMillis()
        val moving = ValueAnimator.areAnimatorsEnabled()
        val shown = if (now < busyUntil && state != Aura.MUTED) Aura.WORKING else state
        val dt = if (last == 0L) 0f else ((now - last) / 1000f).coerceAtMost(.1f)
        last = now
        val ease = if (moving) (dt * 6f).coerceAtMost(1f) else 1f
        energy += (minOf(1f, shown.energy + voice * .55f) - energy) * ease
        speed += (shown.speed - speed) * ease
        grey += (shown.grey - grey) * ease
        voice *= 1f - (dt * 5f).coerceAtMost(1f)
        phase += dt * speed

        val reach = if (circle) width * .42f else 64f * resources.displayMetrics.density
        shader.setFloatUniform("size", width.toFloat(), height.toFloat())
        shader.setFloatUniform("radius", corner())
        shader.setFloatUniform("reach", reach)
        shader.setFloatUniform("phase", phase)
        shader.setFloatUniform("energy", energy)
        shader.setFloatUniform("grey", grey)
        val w = width.toFloat()
        val h = height.toFloat()
        if (circle) canvas.drawRect(0f, 0f, w, h, paint)
        else {
            // Shade only the edges. The middle of the screen stays free.
            val band = minOf(reach, w / 2, h / 2)
            canvas.drawRect(0f, 0f, w, band, paint)
            canvas.drawRect(0f, h - band, w, h, paint)
            canvas.drawRect(0f, band, band, h - band, paint)
            canvas.drawRect(w - band, band, w, h - band, paint)
        }
        if (moving) postInvalidateDelayed(FRAME_MS)
    }
}
