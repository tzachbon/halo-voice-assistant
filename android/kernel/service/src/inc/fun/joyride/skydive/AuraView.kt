package inc.`fun`.joyride.skydive

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RuntimeShader
import android.os.SystemClock
import android.view.RoundedCorner
import android.view.View

/** [spin] is how often a second the colors go around the screen. */
internal enum class Aura(val energy: Float, val speed: Float, val grey: Float, val spin: Float = speed * .05f) {
    IDLE(.40f, .5f, 0f),
    CONNECTING(.55f, 1f, 0f),
    LISTENING(.45f, .8f, 0f),
    SPEAKING(.80f, 1.4f, 0f),
    WORKING(.90f, 3f, 0f, .55f),
    MUTED(.30f, .3f, 1f),
}

/** Fine dots along the inside edge of the screen that pile up with the voice, or the ring. It never takes touches. */
internal class AuraView(context: Context, private val circle: Boolean = false) : View(context) {
    private companion object {
        const val FRAME_MS = 33L
        // How far the tallest pile can reach, in dots of UNIT_DP.
        const val REACH = 48f
        const val UNIT_DP = 1.58f
        const val SHADER = """
            uniform float2 size;
            uniform float radius;
            uniform float unit;
            uniform float reach;
            uniform float phase;
            uniform float energy;
            uniform float grey;
            uniform float strength;
            // How far the colors went around, and how much two lights run with them while Halo works.
            uniform float spun;
            uniform float busy;
            // The user's voice, from low to high pitch.
            uniform float bands[5];
        """ + HALO_TINT + """
            half4 main(float2 p) {
                float2 c = size * .5;
                float gap = 3.0 * unit;
                float2 cell = floor(p / gap);
                float2 m = (cell + .5) * gap;
                float bend = max(radius, 24.0 * unit);
                float2 q = abs(m - c) - c + bend;
                // Distance of this dot from the rounded edge, growing inward.
                float d = (bend - length(max(q, 0.0)) - min(max(q.x, q.y), 0.0)) / unit;
                if (d < .8) return half4(0.0);
                float t = atan((m.y - c.y) / size.y, (m.x - c.x) / size.x);
                float up = (1.0 - m.y / size.y) * 4.0;
                float voice = 0.0;
                for (int i = 0; i < 5; i++) voice += bands[i] * max(0.0, 1.0 - abs(up - float(i)));

                // Piles of different widths drift along the border. The voice at this height makes them grow.
                float pile = .5 + .27 * sin(t * 4.0 + phase * 1.1) + .16 * sin(t * 9.0 - phase * 2.9) + .07 * sin(t * 21.0 + phase * 6.2);
                float run = pow(.5 + .5 * cos(t * 2.0 + spun * 12.5663706), 5.0) * busy;
                float high = 1.0 + (5.0 + 9.0 * run + 14.0 * energy * energy * (.4 + 1.2 * pile) + 37.0 * voice * (.35 + .85 * pile)) * strength;
                float deep = high - d;
                float seed = hash(cell), flicker = .5 + .5 * sin(phase * (2.0 + seed * 5.0) + seed * 40.0);
                float a = .55 + .45 * clamp(deep / 9.0, 0.0, 1.0) + .25 * voice + .3 * run;
                // Ragged at the surface, with a few loose dots beyond it.
                if (deep < 5.0 && seed > .7) a -= .4;
                if (deep <= 0.0) a = seed > .95 && deep > -8.0 ? min(voice * 5.0, .5) * flicker : 0.0;
                a = clamp(a * (.7 + .3 * flicker), 0.0, 1.0);
                float r = unit * (.50 + .64 * clamp(deep / 13.0 + .12, 0.0, 1.0) + .16 * voice) * (.82 + .18 * flicker);
                a *= 1.0 - smoothstep(r - .5, r + .5, length(p - m));

                // Talking also lights the edge behind the dots.
                a = max(a, clamp(voice * strength, 0.0, 1.0) * .42 * exp(-d / 9.0));
                a *= 1.0 - smoothstep(reach * .85, reach, d);
                half3 color = mix(tint(t / 6.2831853 + spun), half3(1.0), half(.6 * run));
                color = mix(color, half3(.62 + .3 * run), half(grey));
                return half4(color * half(a), half(a));
            }
        """
    }

    private val shader = RuntimeShader(SHADER)
    private val paint = Paint().apply { shader = this@AuraView.shader }
    private val ring by lazy { Grains(Pointer.HALO, grains = 300, core = false) }
    private var last = 0L
    private var phase = 0f
    private var energy = 0f
    private var speed = 0f
    private var grey = 0f
    private var spin = 0f
    private var turn = 0f
    private var running = 0f
    private val bars = VoiceBars()
    private var strength = 1f
    private var busyUntil = 0L

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        val look = Look(context)
        look.watch(this) {
            strength = look.glow.strength
            invalidate()
        }
    }

    var state = Aura.IDLE
        set(value) {
            field = value
            // Nothing arrives while the microphone is paused, so let the piles settle.
            if (value != Aura.LISTENING) bars.level(DoubleArray(VoiceSpectrum.BANDS), SystemClock.uptimeMillis())
            invalidate()
        }

    /** The user's voice in [VoiceSpectrum.BANDS] bands, each from 0 to 1. */
    fun hear(bands: DoubleArray) {
        if (state == Aura.LISTENING && ValueAnimator.areAnimatorsEnabled() && bars.level(bands, SystemClock.uptimeMillis())) invalidate()
    }

    /** Whether Halo works on a request, also while it only waits for an answer. */
    var busy = false
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    /** Shows work for a moment after each action on the screen. */
    fun work() {
        busyUntil = SystemClock.uptimeMillis() + 1_500L
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        // Android can only run this shader on the GPU.
        if (width == 0 || height == 0 || !canvas.isHardwareAccelerated) return
        val now = SystemClock.uptimeMillis()
        val moving = ValueAnimator.areAnimatorsEnabled()
        val shown = if (busy || now < busyUntil) Aura.WORKING else state
        val dt = if (last == 0L) 0f else ((now - last) / 1000f).coerceAtMost(.1f)
        last = now
        val ease = if (moving) (dt * 6f).coerceAtMost(1f) else 1f
        energy += (shown.energy - energy) * ease
        speed += (shown.speed - speed) * ease
        // Grey says that Halo can't hear the user, also while it works.
        grey += (state.grey - grey) * ease
        spin += (shown.spin - spin) * ease
        running += ((if (shown == Aura.WORKING) 1f else 0f) - running) * ease
        val talking = bars.advance(now)
        phase += dt * speed
        turn = (turn + dt * spin) % 1f

        val w = width.toFloat()
        val h = height.toFloat()
        // The ring sits near the edge of the view, with room for loose grains.
        if (circle) ring.draw(canvas, w / 2, h / 2, minOf(w, h) * .6f, phase * 1.4f, energy * .5f, grey)
        else {
            val unit = UNIT_DP * resources.displayMetrics.density
            shader.setFloatUniform("size", w, h)
            shader.setFloatUniform("radius", (rootWindowInsets?.getRoundedCorner(RoundedCorner.POSITION_TOP_LEFT)?.radius ?: 0).toFloat())
            shader.setFloatUniform("unit", unit)
            shader.setFloatUniform("reach", REACH)
            shader.setFloatUniform("phase", phase)
            shader.setFloatUniform("energy", energy)
            shader.setFloatUniform("grey", grey)
            shader.setFloatUniform("strength", strength)
            shader.setFloatUniform("spun", turn)
            shader.setFloatUniform("busy", running)
            shader.setFloatUniform("bands", bars.heights)
            // Shade only the edges. The middle of the screen stays free.
            val band = minOf(REACH * unit, w / 2, h / 2)
            canvas.drawRect(0f, 0f, w, band, paint)
            canvas.drawRect(0f, h - band, w, h, paint)
            canvas.drawRect(0f, band, band, h - band, paint)
            canvas.drawRect(w - band, band, w, h - band, paint)
        }
        // Follow speech and the race at the full frame rate. The slow drift needs less.
        if (talking || moving && running > .05f) postInvalidateOnAnimation() else if (moving) postInvalidateDelayed(FRAME_MS)
    }
}
