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

/** A pointer, or the ring on Home, made of light and fine grains. Android can only draw it on the GPU. */
internal class Grains(private val shape: Pointer, private val grains: Int, private val core: Boolean = true) {
    private companion object {
        const val INPUTS = """
            uniform float2 center;
            uniform float half_;
            uniform float time;
            uniform float loud;
            uniform float grey;
            uniform float grains;
            // The dot inside the ring, or the comet instead of the arrow.
            uniform float core;
        """ + HALO_TINT
        const val RING = INPUTS + """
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
        const val SHAPES = INPUTS + """
            float edge(float2 p, float2 a, float2 b) {
                float2 e = b - a, w = p - a;
                return length(w - e * clamp(dot(w, e) / dot(e, e), 0.0, 1.0));
            }
            float side(float2 p, float2 a, float2 b) {
                float2 e = b - a, w = p - a;
                return e.x * w.y - e.y * w.x;
            }
            // How likely a grain is at g, how bright it is, how white, and its color.
            float4 arrow(float2 g) {
                float2 a = float2(-.52, -.56), b = float2(.60, -.10), c = float2(.10, .10), e = float2(-.08, .62);
                float d = min(min(edge(g, a, b), edge(g, b, c)), min(edge(g, c, e), edge(g, e, a)));
                // Two triangles that share the line from the tip to the notch.
                bool inside = (side(g, a, b) > 0.0 && side(g, b, c) > 0.0 && side(g, c, a) > 0.0) ||
                    (side(g, a, c) > 0.0 && side(g, c, e) > 0.0 && side(g, e, a) > 0.0);
                float tip = length(g - a), run = .5 + .5 * sin(tip * 7.0 - time * 3.2), lit = exp(-tip / .42);
                float many = inside ? .40 + exp(-d / .05) : exp(-d * d / .0009) + .12 * exp(-d / .08);
                float bright = inside ? .34 + .75 * exp(-d / .06) : .6 * exp(-d / .05);
                return float4(many, bright + .35 * lit + .18 * run + .2 * loud, lit * .95 * (inside ? 1.0 : .3), .95 - tip * .52 + time * .02);
            }
            float4 comet(float2 g) {
                float2 v = g + .44;
                float along = dot(v, float2(.7071)), across = dot(v, float2(-.7071, .7071)), far = length(v);
                float r = .21 + .02 * loud, head = 1.0 - smoothstep(r * .75, r * 1.25, far);
                float k = clamp(along / (1.20 + .15 * loud), 0.0, 1.0), wide = r * (1.0 - k) * 1.25 + .05;
                across += .07 * sin(along * 7.0 - time * 4.0) * k;
                float tail = along > 0.0 ? exp(-1.6 * across * across / (wide * wide)) * pow(1.0 - k, .8) : 0.0;
                return float4(head * 1.1 + tail * .85 + .10 * exp(-max(far - r, 0.0) / .08),
                    head * (.75 + .4 * loud) + tail * (1.0 - .30 * k) + .15,
                    head * (.5 + .5 * exp(-far * far / .012)) + tail * .25 * (1.0 - k), .92 - .62 * k + time * .02);
            }
            float4 at(float2 g) { return core > .5 ? comet(g) : arrow(g); }
            half4 main(float2 p) {
                float2 v = (p - center) / half_;
                float r = length(v), wide = 6.2831853 * .66 / grains;
                if (r > 1.0) return half4(0.0);
                // Grains drift through the shape, on a tilted grid so that no rows show.
                float2 go = (core > .5 ? float2(.34, .34) : float2(.045, .05)) * time;
                float2x2 tilt = float2x2(.848, .530, -.530, .848);
                float2 cell = floor(tilt * (v - go) / wide);
                float2 g = (cell + .5 + (float2(hash(cell + 7.0), hash(cell + 19.0)) - .5) * .60) * wide * tilt + go;
                float4 here = at(g), soft = at(v);
                float seed = hash(cell + 31.0), flicker = .8 + .2 * sin(time * (2.0 + seed * 5.0) + seed * 40.0);
                float grain = step(seed, here.x) * clamp(here.y, 0.0, 1.0) * flicker;
                float size = wide * half_ * (.25 + .24 * hash(cell + 43.0));
                grain *= 1.0 - smoothstep(size - .5, size + .5, length(v - g) * half_);

                half3 color = mix(tint(soft.w), half3(1.0), half(clamp(grain * here.z, 0.0, 1.0) * .85));
                float alpha = clamp(clamp(soft.x * soft.y, 0.0, 1.0) * .30 + grain, 0.0, 1.0);
                color = mix(color, half3(dot(color, half3(.3, .5, .2))), half(grey));
                float shadow = .26 * clamp(soft.x, 0.0, 1.0);
                return half4(color * half(alpha), half(alpha + shadow * (1.0 - alpha))) * half(1.0 - smoothstep(.92, 1.0, r));
            }
        """
    }

    private val shader = RuntimeShader(if (shape == Pointer.HALO) RING else SHAPES)
    private val paint = Paint().also { it.shader = shader }

    /** [half] is the distance from the center to the edge of the picture. */
    fun draw(canvas: Canvas, x: Float, y: Float, half: Float, time: Float, loud: Float, grey: Float) {
        if (!canvas.isHardwareAccelerated) return
        shader.setFloatUniform("center", x, y)
        shader.setFloatUniform("half_", half)
        shader.setFloatUniform("time", time)
        shader.setFloatUniform("loud", loud.coerceIn(0f, 1f))
        shader.setFloatUniform("grey", grey)
        shader.setFloatUniform("grains", grains.toFloat())
        shader.setFloatUniform("core", if (shape == Pointer.COMET || (shape == Pointer.HALO && core)) 1f else 0f)
        canvas.drawRect(x - half, y - half, x + half, y + half, paint)
    }
}
