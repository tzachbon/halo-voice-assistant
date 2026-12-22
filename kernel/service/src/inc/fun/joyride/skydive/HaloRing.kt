package inc.`fun`.joyride.skydive

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RuntimeShader

/** The colors that the border and the ring share: violet, blue and cyan around a circle. */
internal const val HALO_TINT = """
    float hash(float2 p) { return fract(sin(dot(p, float2(12.9898, 78.233))) * 43758.5453); }
    half3 tint(float turn) {
        float k = .5 + .5 * sin(turn * 6.2831853);
        half3 violet = half3(.55, .25, 1.0), blue = half3(.30, .42, 1.0), cyan = half3(.22, .83, 1.0);
        return k < .5 ? mix(violet, blue, half(k * 2.0)) : mix(blue, cyan, half(k * 2.0 - 1.0));
    }
"""

/** A ring of light made of fine grains. Android can only draw it on the GPU. */
internal class HaloRing(private val grains: Int, private val core: Boolean) {
    private companion object {
        const val SHADER = """
            uniform float2 center;
            uniform float half_;
            uniform float time;
            uniform float loud;
            uniform float grey;
            uniform float grains;
            uniform float core;
        """ + HALO_TINT + """
            // A bright spot travels around the ring, with a fainter one opposite.
            float2 lights(float a) {
                float one = .5 + .5 * cos(a - time * 1.1), two = .5 + .5 * cos(a - time * 1.1 + 2.6);
                return float2(one * one * one * one, two * two * two * two * two * two);
            }
            // Distance from the rim, which sways gently. Negative is inside.
            float off(float r, float a) {
                return r - .66 - .02 * loud - (.012 + .018 * loud) * (sin(a * 2.0 + time * 1.3) + .6 * sin(a * 3.0 - time * 1.9));
            }
            half4 main(float2 p) {
                float2 v = (p - center) / half_;
                float r = length(v), a = atan(v.y, v.x);
                if (r > 1.0) return half4(0.0);
                float o = off(r, a);
                float2 lit = lights(a);
                float soft = exp(-o * o / .017) * (.16 + .34 * lit.x + .12 * loud);
                half3 color = tint(a / 6.2831853 + time * .04);

                // Each row of grains circles at its own speed.
                float wide = 6.2831853 * .66 / grains;
                float row = floor(r / wide);
                float turn = time * (.10 + .30 * hash(float2(row, 3.0)));
                float slot = floor((a - turn) / 6.2831853 * grains);
                float id = mod(slot, grains);
                float2 cell = float2(id, row);
                float ga = (slot + .5 + (hash(cell + 7.0) - .5) * .44) / grains * 6.2831853 + turn;
                float gr = (row + .5 + (hash(cell + 19.0) - .5) * .44) * wide;
                float go = off(gr, ga);
                float2 gl = lights(ga);
                float fade = go < 0.0 ? exp(go / (.07 + .09 * gl.x)) : exp(-go / (.05 + .08 * loud));
                float many = exp(-go * go / .0022) + (go < 0.0 ? .42 * exp(go / .13) : .20 * exp(-go / .12));
                float there = step(hash(cell + 31.0), many);
                float grain = there * clamp((.42 + .95 * gl.x + .35 * gl.y + .25 * loud) * fade, 0.0, 1.0);
                float size = wide * half_ * (.24 + .26 * hash(cell + 43.0));
                float apart = length(v - gr * float2(cos(ga), sin(ga))) * half_;
                grain *= 1.0 - smoothstep(size - .5, size + .5, apart);

                color = mix(color, half3(1.0), half(clamp(grain * gl.x * fade, 0.0, 1.0) * .85));
                float alpha = clamp(soft + grain, 0.0, 1.0);
                float dot_ = core * (1.0 - smoothstep(.030, .030 + 1.5 / half_, r));
                color = mix(color, half3(1.0), half(dot_));
                alpha = max(alpha, dot_);
                color = mix(color, half3(dot(color, half3(.3, .5, .2))), half(grey));
                // A faint shadow keeps it visible on a white screen.
                float shadow = .22 * exp(-o * o / .010);
                return half4(color * half(alpha), half(alpha + shadow * (1.0 - alpha)));
            }
        """
    }

    private val shader = RuntimeShader(SHADER)
    private val paint = Paint().also { it.shader = shader }

    /** [half] is the distance from the center to the edge of the picture. The ring itself is at two thirds of it. */
    fun draw(canvas: Canvas, x: Float, y: Float, half: Float, time: Float, loud: Float, grey: Float) {
        if (!canvas.isHardwareAccelerated) return
        shader.setFloatUniform("center", x, y)
        shader.setFloatUniform("half_", half)
        shader.setFloatUniform("time", time)
        shader.setFloatUniform("loud", loud.coerceIn(0f, 1f))
        shader.setFloatUniform("grey", grey)
        shader.setFloatUniform("grains", grains.toFloat())
        shader.setFloatUniform("core", if (core) 1f else 0f)
        canvas.drawRect(x - half, y - half, x + half, y + half, paint)
    }
}
