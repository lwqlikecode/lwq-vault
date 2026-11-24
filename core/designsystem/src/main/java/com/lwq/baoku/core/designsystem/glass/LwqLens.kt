package com.lwq.baoku.core.designsystem.glass

import androidx.compose.runtime.Immutable
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.blur.BackdropEffectScope
import top.yukonga.miuix.kmp.blur.isRuntimeShaderSupported
import top.yukonga.miuix.kmp.blur.runtimeShaderEffect

/**
 * Parameters for the refraction lens.
 *
 * Deliberately a plain data class: `miuix-blur` is an `implementation` dependency of this
 * module (see [LwqGlassController]), so the library's `BackdropEffectScope` must not leak
 * into a public signature. Callers describe the lens; the plumbing stays in here.
 */
@Immutable
data class LwqLensSpec(
    /** Width of the band along the edge that bends. Everything inside it is untouched. */
    val refractionHeight: Dp = 12.dp,
    /** Maximum displacement at the outer edge of that band. */
    val refractionAmount: Dp = 14.dp,
    /** Corner radius of the surface, in dp. Circles pass half their size. */
    val cornerRadius: Dp = 20.dp,
    /** Adds a radial component to the gradient so the surface reads as convex. */
    val depthEffect: Boolean = false,
    /**
     * 0 disables dispersion entirely and switches to the single-sample shader. Anything
     * above ~0.1 costs seven texture fetches per pixel, so only ever enable it on a
     * surface small enough to afford it (the drag bead), and only while pressed.
     */
    val chromaticAberration: Float = 0f,
) {
    /** True when this spec would displace nothing; callers use it to skip the effect. */
    val isNeutral: Boolean
        get() = refractionHeight <= 0.dp || refractionAmount <= 0.dp
}

/**
 * Screen-space refraction, injected into the backdrop's effect chain.
 *
 * The pipeline is `miuix-blur`'s: the container recorded by [Modifier.lwqGlassSource] is
 * bound to `uniform shader content`, and everything below is a function from sampling
 * coordinate to sampling coordinate. No `RenderEffect`, no pre-rendered bitmap.
 *
 * How it works, in one paragraph: compute the signed distance to the surface's rounded
 * rectangle; pixels farther inside than [LwqLensSpec.refractionHeight] are returned
 * untouched; inside the band, displace the sampling coordinate along the distance
 * field's gradient (i.e. the edge normal) by an amount that follows
 * `1 - sqrt(1 - t²)` — a circular profile, strongest at the outer edge. The result is that
 * background content appears to be sucked into the rim of the glass rather than merely
 * showing through it.
 */
internal fun BackdropEffectScope.lwqLens(spec: LwqLensSpec) {
    if (!isRuntimeShaderSupported() || spec.isNeutral) return

    val amountPx = spec.refractionAmount.toPx()
    val heightPx = spec.refractionHeight.toPx()

    // The lens samples outside the drawn rect near the rim. Without enough padding the
    // texture lookup lands beyond the recorded layer and returns transparent, which shows
    // up as a dark halo tracing the shape.
    if (padding < amountPx) padding = amountPx

    // The backdrop texture is downscaled before the shader sees it, so every length uniform
    // has to be expressed in that same (smaller) space. `size` is already in those units.
    val factor = downscaleFactor.toFloat().coerceAtLeast(1f)
    val dispersed = spec.chromaticAberration > 0f

    runtimeShaderEffect(
        if (dispersed) LensKeyDispersed else LensKeyPlain,
        if (dispersed) LensShaderDispersed else LensShaderPlain,
        "content",
    ) {
        setFloatUniform("size", size.width, size.height)
        setFloatUniform("radius", spec.cornerRadius.toPx() / factor)
        setFloatUniform("refractionHeight", heightPx / factor)
        setFloatUniform("refractionAmount", amountPx / factor)
        setFloatUniform("depthEffect", if (spec.depthEffect) 1f else 0f)
        if (dispersed) setFloatUniform("dispersion", spec.chromaticAberration)
    }
}

private const val LensKeyPlain = "lwq.lens.plain"
private const val LensKeyDispersed = "lwq.lens.dispersed"

/**
 * Shared prelude: the SDF, its gradient by central differences, and the circular profile.
 *
 * The gradient is numeric rather than analytic on purpose — the analytic form of a rounded
 * rect's gradient has to special-case every corner region, and getting it subtly wrong
 * shows up as refraction pointing the wrong way only at the corners, which is exactly
 * where it is most visible.
 */
private const val SdfPrelude = """
uniform shader content;
uniform float2 size;
uniform float radius;
uniform float refractionHeight;
uniform float refractionAmount;
uniform float depthEffect;

float sdRoundRect(float2 p, float2 halfSize, float r) {
    float2 q = abs(p) - (halfSize - float2(r));
    return length(max(q, float2(0.0))) + min(max(q.x, q.y), 0.0) - r;
}

float2 gradSd(float2 p, float2 halfSize, float r) {
    float e = 0.5;
    float dx = sdRoundRect(p + float2(e, 0.0), halfSize, r)
             - sdRoundRect(p - float2(e, 0.0), halfSize, r);
    float dy = sdRoundRect(p + float2(0.0, e), halfSize, r)
             - sdRoundRect(p - float2(0.0, e), halfSize, r);
    return float2(dx, dy) / (2.0 * e);
}

float circleMap(float x) {
    float c = clamp(x, 0.0, 1.0);
    return 1.0 - sqrt(max(0.0, 1.0 - c * c));
}

// Displacement for one sample: zero outside the band, circular profile inside it, along
// the outward normal (so content is pulled inward), optionally biased radially so the
// surface reads as a bump instead of a bevel.
float2 lensOffset(float2 centered, float2 halfSize, float r, float sd) {
    float band = max(refractionHeight, 0.0001);
    float t = circleMap(1.0 + sd / band);
    float d = t * refractionAmount;

    float2 g = gradSd(centered, halfSize, min(r * 1.5, min(halfSize.x, halfSize.y)));
    float gl = length(g);
    g = gl > 0.0001 ? g / gl : float2(0.0);

    if (depthEffect > 0.5) {
        float pl = length(centered);
        float2 radial = pl > 0.0001 ? centered / pl : float2(0.0);
        float2 mixed = g + radial;
        float ml = length(mixed);
        g = ml > 0.0001 ? mixed / ml : g;
    }
    return d * g;
}
"""

private val LensShaderPlain = """
$SdfPrelude

half4 main(float2 coord) {
    float2 halfSize = size * 0.5;
    float2 centered = coord - halfSize;
    float r = clamp(radius, 0.0, min(halfSize.x, halfSize.y));
    float sd = sdRoundRect(centered, halfSize, r);

    // Everything deeper than the band is passed straight through: this early-out is what
    // makes a neutral (press progress 0) surface cost almost nothing.
    if (-sd >= refractionHeight) {
        return content.eval(coord);
    }
    return content.eval(coord + lensOffset(centered, halfSize, r, sd));
}
"""

/**
 * Seven-tap spectral split. Strength scales with `x * y` inside the surface, so the
 * rainbow only gathers in the four corners and fades to nothing along both axes — a
 * uniform dispersion looks like a chromatic-aberration bug rather than like glass.
 *
 * Channel weights sum to 1 per channel, so a flat backdrop comes back unchanged.
 */
private val LensShaderDispersed = """
$SdfPrelude
uniform float dispersion;

half4 main(float2 coord) {
    float2 halfSize = size * 0.5;
    float2 centered = coord - halfSize;
    float r = clamp(radius, 0.0, min(halfSize.x, halfSize.y));
    float sd = sdRoundRect(centered, halfSize, r);

    if (-sd >= refractionHeight) {
        return content.eval(coord);
    }

    float2 offset = lensOffset(centered, halfSize, r, sd);
    float2 refracted = coord + offset;

    float spread = dispersion * (centered.x * centered.y)
                 / max(halfSize.x * halfSize.y, 0.0001);
    float2 split = offset * spread;

    half4 red    = content.eval(refracted + split);
    half4 orange = content.eval(refracted + split * 0.666667);
    half4 yellow = content.eval(refracted + split * 0.333333);
    half4 green  = content.eval(refracted);
    half4 cyan   = content.eval(refracted - split * 0.333333);
    half4 blue   = content.eval(refracted - split * 0.666667);
    half4 purple = content.eval(refracted - split);

    float3 rgb = float3(
        (red.r + orange.r + yellow.r) / 3.5 + purple.r / 7.0,
        orange.g / 7.0 + (yellow.g + green.g + cyan.g) / 3.5,
        (cyan.b + blue.b + purple.b) / 3.0
    );
    float a = (red.a + orange.a + yellow.a + green.a
             + cyan.a + blue.a + purple.a) / 7.0;

    return half4(half3(clamp(rgb, 0.0, 1.0)), half(clamp(a, 0.0, 1.0)));
}
"""
