package com.lwq.baoku.core.designsystem.glass

import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.runtime.Immutable
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.fastCoerceAtMost
import top.yukonga.miuix.kmp.blur.BackdropEffectScope
import top.yukonga.miuix.kmp.blur.isRuntimeShaderSupported
import top.yukonga.miuix.kmp.blur.runtimeShaderEffect

/**
 * Parameters for the refraction lens.
 *
 * Deliberately a plain data class: `miuix-blur` is an `implementation` dependency of this
 * module (see [LwqGlassController]), so the library's `BackdropEffectScope` must not leak
 * into a public signature. Callers describe the lens; the plumbing stays in here.
 *
 * There is no corner radius here on purpose. The shape is already carried by
 * `Modifier.lwqGlassSurface`, and reading the four radii off it (see [cornerRadiiPx]) keeps
 * the SDF and the clip in lockstep — a hand-passed radius drifts the moment someone edits
 * the shape, and the failure mode is a refraction band that sits off the visible edge.
 */
@Immutable
data class LwqLensSpec(
    /** Width of the band along the edge that bends. Everything deeper is untouched. */
    val refractionHeight: Dp = 12.dp,
    /** Maximum displacement at the outer edge of that band. */
    val refractionAmount: Dp = 14.dp,
    /** Adds a radial component to the gradient so the surface reads as convex. */
    val depthEffect: Boolean = false,
    /**
     * 0 disables dispersion entirely and switches to the single-sample shader. Anything
     * above ~0.1 costs seven texture fetches per pixel, so only enable it on a surface
     * small enough to afford it (the drag bead) and only while it is moving.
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
 * Ported from InstallerX-Revived's `ui/library/liquid/Lens.kt` (Apache-2.0), itself adapted
 * from [Kyant0/AndroidLiquidGlass](https://github.com/Kyant0/AndroidLiquidGlass). Three
 * details of that implementation are load-bearing and were all wrong in the first version
 * of this file:
 *
 * 1. **`size` is in full-resolution pixels while the shader runs on the downscaled
 *    texture.** Every length — size, padding, radii, band, displacement — has to be
 *    divided by [BackdropEffectScope.downscaleFactor], otherwise the SDF's half-size is
 *    twice the real surface and the band lands far outside the visible edge.
 * 2. **Enlarging `padding` moves the shape inside the shader's coordinate space.** The
 *    texture handed to the shader is `padding` pixels larger on every side than the
 *    surface, so the SDF must be centred at `size/2 + padding`. Skipping this shift puts
 *    the refraction band off by exactly the padding, which is why the bead only showed a
 *    bend at one edge with absurdly large parameters.
 * 3. **Displacement is negative**, i.e. sampling moves *towards* the centre. A pixel in
 *    the rim then shows content from further inside the surface, so the ring magnifies the
 *    backdrop and the image appears to be dragged out towards the rim. Sampling outwards
 *    instead (the intuitive sign) squeezes the backdrop inward and reads as a smear.
 */
internal fun BackdropEffectScope.lwqLens(spec: LwqLensSpec) {
    if (!isRuntimeShaderSupported() || spec.isNeutral) return

    val amountPx = spec.refractionAmount.toPx()
    val heightPx = spec.refractionHeight.toPx()

    // The lens samples outside the drawn rect near the rim. Without enough padding the
    // texture lookup lands beyond the recorded layer and returns transparent, which shows
    // up as a dark halo tracing the shape.
    if (padding < amountPx) padding = amountPx

    val radii = cornerRadiiPx() ?: return

    val dispersed = spec.chromaticAberration > 0f

    // The backdrop texture is downscaled before the shader sees it, so every length uniform
    // has to be expressed in that same (smaller) space.
    val factor = downscaleFactor.toFloat().coerceAtLeast(1f)
    val scaledPadding = padding / factor
    val scaledRadii = FloatArray(radii.size) { radii[it] / factor }

    runtimeShaderEffect(
        if (dispersed) LensKeyDispersed else LensKeyPlain,
        if (dispersed) LensShaderDispersed else LensShaderPlain,
        "content",
    ) {
        setFloatUniform("size", size.width / factor, size.height / factor)
        setFloatUniform("offset", -scaledPadding, -scaledPadding)
        setFloatUniform("cornerRadii", scaledRadii)
        setFloatUniform("refractionHeight", heightPx / factor)
        // Negative: see (3) above. The shader adds `d * grad` with `grad` pointing outwards,
        // so the sign here is what decides between magnification and a smear.
        setFloatUniform("refractionAmount", -amountPx / factor)
        setFloatUniform("depthEffect", if (spec.depthEffect) 1f else 0f)
        if (dispersed) setFloatUniform("dispersion", spec.chromaticAberration)
    }
}

private const val LensKeyPlain = "lwq.lens.plain"
private const val LensKeyDispersed = "lwq.lens.dispersed"

/**
 * Reads the four corner radii off the surface's own shape, capped at half the short side.
 *
 * This is what lets the same spec drive the bead (a circle: all four radii = half its
 * size) and the capsule (a pill: all four = half its height) without either caller having
 * to restate geometry that the shape already encodes.
 */
private fun BackdropEffectScope.cornerRadiiPx(): FloatArray? {
    val cornerShape = shape as? CornerBasedShape ?: return null
    val maxRadius = size.minDimension / 2f
    val isLtr = layoutDirection == LayoutDirection.Ltr
    val topLeft = (if (isLtr) cornerShape.topStart else cornerShape.topEnd).toPx(size, this)
    val topRight = (if (isLtr) cornerShape.topEnd else cornerShape.topStart).toPx(size, this)
    val bottomRight = (if (isLtr) cornerShape.bottomEnd else cornerShape.bottomStart).toPx(size, this)
    val bottomLeft = (if (isLtr) cornerShape.bottomStart else cornerShape.bottomEnd).toPx(size, this)
    return floatArrayOf(
        topLeft.fastCoerceAtMost(maxRadius),
        topRight.fastCoerceAtMost(maxRadius),
        bottomRight.fastCoerceAtMost(maxRadius),
        bottomLeft.fastCoerceAtMost(maxRadius),
    )
}

/**
 * Shared prelude: the rounded-rect SDF, its analytic gradient, and the circular profile.
 *
 * The gradient is analytic rather than numeric on purpose. A central difference is easy to
 * write but samples the SDF a half pixel away, and once the texture is downscaled that half
 * pixel is a quarter of the band — the corners then bend in slightly different directions
 * from the straight edges, which is exactly where the eye notices it.
 */
private const val RoundedRectSdf = """
uniform shader content;
uniform float2 size;
uniform float2 offset;
uniform float4 cornerRadii;
uniform float refractionHeight;
uniform float refractionAmount;
uniform float depthEffect;

float radiusAt(float2 coord, float4 radii) {
    if (coord.x >= 0.0) {
        if (coord.y <= 0.0) return radii.y;
        else return radii.z;
    } else {
        if (coord.y <= 0.0) return radii.x;
        else return radii.w;
    }
}

float sdRoundedRect(float2 coord, float2 halfSize, float radius) {
    float2 cornerCoord = abs(coord) - (halfSize - float2(radius));
    float outside = length(max(cornerCoord, 0.0)) - radius;
    float inside = min(max(cornerCoord.x, cornerCoord.y), 0.0);
    return outside + inside;
}

float2 gradSdRoundedRect(float2 coord, float2 halfSize, float radius) {
    float2 cornerCoord = abs(coord) - (halfSize - float2(radius));
    if (cornerCoord.x >= 0.0 || cornerCoord.y >= 0.0) {
        return sign(coord) * normalize(max(cornerCoord, 0.0));
    } else {
        float gradX = step(cornerCoord.y, cornerCoord.x);
        return sign(coord) * float2(gradX, 1.0 - gradX);
    }
}

float circleMap(float x) {
    return 1.0 - sqrt(1.0 - x * x);
}

// Centred coordinate of the pixel inside the surface, plus everything the two shaders
// below need: the SDF value and the displacement vector at this pixel.
float2 centeredCoord(float2 coord) {
    return (coord + offset) - size * 0.5;
}

// Displacement for one sample. The gradient radius is inflated by 1.5 before being capped,
// so the corner arcs get a smooth normal instead of snapping between the two axis-aligned
// branches of gradSdRoundedRect; capping at the short half-side keeps that inflation from
// turning a pill's straight edges into a diagonal.
//
// Both normalisations are guarded: the reference implementation divides by the vector
// length directly, which yields NaN at the exact centre and on the flat part of a
// degenerate gradient, and a NaN sampling coordinate renders as a flickering black wedge
// rather than as anything diagnosable.
float2 lensOffset(float2 centered, float2 halfSize, float radius, float sd) {
    float d = circleMap(1.0 - -sd / refractionHeight) * refractionAmount;
    float gradRadius = min(radius * 1.5, min(halfSize.x, halfSize.y));
    float2 grad = gradSdRoundedRect(centered, halfSize, gradRadius);
    float gradLength = length(grad);
    grad = gradLength > 0.0001 ? grad / gradLength : float2(0.0);
    if (depthEffect > 0.5) {
        float radialLength = length(centered);
        float2 radial = radialLength > 0.0001 ? centered / radialLength : float2(0.0);
        float2 mixed = grad + radial;
        float mixedLength = length(mixed);
        grad = mixedLength > 0.0001 ? mixed / mixedLength : grad;
    }
    return d * grad;
}
"""

private val LensShaderPlain = """
$RoundedRectSdf

half4 main(float2 coord) {
    float2 halfSize = size * 0.5;
    float2 centered = centeredCoord(coord);
    float radius = radiusAt(centered, cornerRadii);
    float sd = sdRoundedRect(centered, halfSize, radius);

    // Everything deeper than the band is passed straight through: this early-out is what
    // makes a resting surface cost a single texture fetch.
    if (-sd >= refractionHeight) {
        return content.eval(coord);
    }
    return content.eval(coord + lensOffset(centered, halfSize, radius, min(sd, 0.0)));
}
"""

/**
 * Seven-tap spectral split. Strength scales with `x * y` inside the surface, so the rainbow
 * only gathers in the four corners and fades to nothing along both axes — a uniform
 * dispersion looks like a chromatic-aberration bug rather than like glass.
 *
 * Channel weights are the reference implementation's exactly (two taps at 1/3.5 for the
 * dominant channels, one at 1/7 for the wings, blue at 1/3). They sum to 1 per channel, so
 * a flat backdrop comes back unchanged.
 */
private val LensShaderDispersed = """
$RoundedRectSdf
uniform float dispersion;

half4 main(float2 coord) {
    float2 halfSize = size * 0.5;
    float2 centered = centeredCoord(coord);
    float radius = radiusAt(centered, cornerRadii);
    float sd = sdRoundedRect(centered, halfSize, radius);

    if (-sd >= refractionHeight) {
        return content.eval(coord);
    }

    float2 offsetVec = lensOffset(centered, halfSize, radius, min(sd, 0.0));
    float2 refracted = coord + offsetVec;

    float intensity = dispersion * ((centered.x * centered.y) / (halfSize.x * halfSize.y));
    float2 split = offsetVec * intensity;

    half4 color = half4(0.0);

    half4 red = content.eval(refracted + split);
    color.r += red.r / 3.5;
    color.a += red.a / 7.0;

    half4 orange = content.eval(refracted + split * (2.0 / 3.0));
    color.r += orange.r / 3.5;
    color.g += orange.g / 7.0;
    color.a += orange.a / 7.0;

    half4 yellow = content.eval(refracted + split * (1.0 / 3.0));
    color.r += yellow.r / 3.5;
    color.g += yellow.g / 3.5;
    color.a += yellow.a / 7.0;

    half4 green = content.eval(refracted);
    color.g += green.g / 3.5;
    color.a += green.a / 7.0;

    half4 cyan = content.eval(refracted - split * (1.0 / 3.0));
    color.g += cyan.g / 3.5;
    color.b += cyan.b / 3.0;
    color.a += cyan.a / 7.0;

    half4 blue = content.eval(refracted - split * (2.0 / 3.0));
    color.b += blue.b / 3.0;
    color.a += blue.a / 7.0;

    half4 purple = content.eval(refracted - split);
    color.r += purple.r / 7.0;
    color.b += purple.b / 3.0;
    color.a += purple.a / 7.0;

    return color;
}
"""
