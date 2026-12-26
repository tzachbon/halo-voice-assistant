// Halo's ring of light and fine grains, the same as on Android (android/kernel/service, Grains.kt).
#include <metal_stdlib>
using namespace metal;

namespace halo {
constant float turnaround = 6.2831853f;
inline float hash(float2 p) { return fract(sin(dot(p, float2(12.9898f, 78.233f))) * 43758.5453f); }
// Violet, blue and cyan around the circle
inline float3 tint(float turn) {
    float k = 0.5f + 0.5f * sin(turn * turnaround);
    float3 violet = float3(0.55f, 0.25f, 1.0f), blue = float3(0.30f, 0.42f, 1.0f), cyan = float3(0.22f, 0.83f, 1.0f);
    return k < 0.5f ? mix(violet, blue, k * 2.0f) : mix(blue, cyan, k * 2.0f - 1.0f);
}
// A bright spot travels around the ring, with a fainter one opposite.
inline float2 lights(float a, float time) {
    float one = 0.5f + 0.5f * cos(a - time * 1.1f), two = 0.5f + 0.5f * cos(a - time * 1.1f + 2.6f);
    return float2(one * one * one * one, two * two * two * two * two * two);
}
// Distance from the rim, which sways gently. Negative is inside.
inline float off(float r, float a, float time, float loud) {
    return r - 0.66f - 0.02f * loud - (0.012f + 0.018f * loud) * (sin(a * 2.0f + time * 1.3f) + 0.6f * sin(a * 3.0f - time * 1.9f));
}
}

/// `side` is the width in points, `scale` the pixels in a point, `loud` the voice from 0 to 1.
[[ stitchable ]] half4 haloRing(float2 position, half4 source, float side, float scale, float time, float loud, float grey, float grains) {
    float reach = side * scale * 0.5f;
    float2 v = position / side * 2.0f - 1.0f;
    float r = length(v);
    if (r > 1.0f || r < 0.001f) return half4(0);
    float a = atan2(v.y, v.x), o = halo::off(r, a, time, loud);
    float2 lit = halo::lights(a, time);
    float soft = exp(-o * o / 0.017f) * (0.16f + 0.34f * lit.x + 0.12f * loud);
    float3 color = halo::tint(a / halo::turnaround + time * 0.04f);

    // Each row of grains circles at its own speed.
    float wide = halo::turnaround * 0.66f / grains, row = floor(r / wide);
    float turn = time * (0.10f + 0.30f * halo::hash(float2(row, 3.0f)));
    float slot = floor((a - turn) / halo::turnaround * grains);
    float2 cell = float2(slot - grains * floor(slot / grains), row);
    float ga = (slot + 0.5f + (halo::hash(cell + 7.0f) - 0.5f) * 0.44f) / grains * halo::turnaround + turn;
    float gr = (row + 0.5f + (halo::hash(cell + 19.0f) - 0.5f) * 0.44f) * wide;
    float go = halo::off(gr, ga, time, loud);
    float2 gl = halo::lights(ga, time);
    float fade = go < 0.0f ? exp(go / (0.07f + 0.09f * gl.x)) : exp(-go / (0.05f + 0.08f * loud));
    float many = exp(-go * go / 0.0022f) + (go < 0.0f ? 0.42f * exp(go / 0.13f) : 0.20f * exp(-go / 0.12f));
    float grain = step(halo::hash(cell + 31.0f), many) * saturate((0.42f + 0.95f * gl.x + 0.35f * gl.y + 0.25f * loud) * fade);
    float size = wide * reach * (0.24f + 0.26f * halo::hash(cell + 43.0f));
    grain *= 1.0f - smoothstep(size - 0.5f, size + 0.5f, length(v - gr * float2(cos(ga), sin(ga))) * reach);

    color = mix(color, float3(1.0f), saturate(grain * gl.x * fade) * 0.85f);
    color = mix(color, float3(dot(color, float3(0.3f, 0.5f, 0.2f))), grey);
    float alpha = saturate(soft + grain);
    return half4(half3(color * alpha), half(alpha)) * source.a;
}
