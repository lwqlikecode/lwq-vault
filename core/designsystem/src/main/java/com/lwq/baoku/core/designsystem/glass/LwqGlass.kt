package com.lwq.baoku.core.designsystem.glass

import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.lwq.baoku.core.designsystem.LwqSkin
import com.lwq.baoku.core.designsystem.theme.LocalLwqSkin
import com.lwq.baoku.core.designsystem.theme.LocalLwqTokens
import top.yukonga.miuix.kmp.blur.BlurDefaults
import top.yukonga.miuix.kmp.blur.LayerBackdrop
import top.yukonga.miuix.kmp.blur.blur
import top.yukonga.miuix.kmp.blur.colorControls
import top.yukonga.miuix.kmp.blur.drawBackdrop
import top.yukonga.miuix.kmp.blur.highlight.Highlight
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.noiseDither
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop

/**
 * Liquid glass: a surface that samples and blurs whatever is rendered *behind* it.
 *
 * Built on `miuix-blur` 0.9.4 rather than hand-rolled. That library already solves the
 * parts that are individually easy to get wrong: recording the backdrop into a
 * `GraphicsLayer` at pixel-grid-stable size, inverting the surface's own transform when
 * sampling (so a transformed bar still reads the right pixels), adaptive downscaling of
 * the blur kernel, kernel-reach padding, cross-fading between downscale levels while the
 * radius changes, and noise dithering against banding. Re-implementing that on
 * `RenderEffect` would be re-deriving ~4700 lines for a smaller subset.
 *
 * Two-piece API, mirroring the library:
 *
 * - [rememberLwqGlassController] creates the recording target; null means "no glass".
 * - [Modifier.lwqGlassSource] on the content container records it.
 * - [Modifier.lwqGlassSurface] on the floating surface samples, blurs and tints it.
 *
 * Every piece degrades to a no-op, so a caller never needs an `if (glass != null)` of its
 * own beyond passing the nullable controller through.
 */
object LwqGlassSupport {

    /**
     * True when the platform can run the effect pipeline at all.
     *
     * The library's own gate: its blur/colour/shader effects all start with
     * `if (!isRuntimeShaderSupported()) return`, and `Modifier.drawBackdrop` ANDs its
     * `enabled` argument with the same check. That is Android 13 (API 33) and up —
     * everything below it is `RenderEffect`-less.
     */
    val available: Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

    /** Why glass cannot be offered, or null when it can. Shown as a settings subtitle. */
    val unavailableReason: String?
        get() = when {
            !available -> "Android 13 及以上才支持背景模糊"
            else -> null
        }
}

/** Defaults for the glass surface; sized for the floating navigation capsule. */
object LwqGlassDefaults {
    /**
     * Blur radius in dp. The capsule is ~52dp tall, so 20dp (the library default) smears
     * a whole row of content into mush; 16dp keeps shapes readable as they pass underneath
     * while still clearly reading as glass rather than a tinted plate.
     */
    val BlurRadius: Dp = 16.dp

    /** How much of the surface colour is laid back over the blur. */
    const val TintAlpha: Float = 0.55f
}

/**
 * Opaque handle to the recorded backdrop.
 *
 * Deliberately does not expose the library's `LayerBackdrop`: modules above
 * `:core:designsystem` must not be able to reach into a dependency that this module keeps
 * as `implementation`, otherwise the two skins' rendering stack would start leaking into
 * feature code.
 */
@Stable
class LwqGlassController internal constructor(
    internal val backdrop: LayerBackdrop,
    /** Resolved light/dark at creation time; drives which highlight preset is used. */
    internal val isLight: Boolean,
)

/**
 * Creates the glass controller for the current subtree, or null when glass must not run.
 *
 * Null in three cases, and the caller does not distinguish them:
 *
 * 1. the user switched blur off;
 * 2. the active skin is not MIUIX — glass is a MIUIX-only surface treatment, so both
 *    Material 3 and Blue Archive return null and keep their own rendering;
 * 3. the platform is below API 33, where the library's effects are all inert.
 */
@Composable
fun rememberLwqGlassController(enabled: Boolean): LwqGlassController? {
    val skin = LocalLwqSkin.current
    if (skin != LwqSkin.Miuix || !enabled || !LwqGlassSupport.available) return null

    val isLight = LocalLwqTokens.current.colors.isLight
    val backdrop = rememberLayerBackdrop()
    // Rebuild on a light/dark flip so the highlight preset follows the theme; the
    // GraphicsLayer itself survives because rememberLayerBackdrop keys on it.
    return remember(backdrop, isLight) { LwqGlassController(backdrop, isLight) }
}

/**
 * Marks this container as the content the glass surfaces sample.
 *
 * Put it on the scroll/content container, not on the surface: the surface reads *this*
 * container's rendered output, offset by their relative position, which is what makes
 * scrolled content genuinely appear to pass underneath the bar.
 */
fun Modifier.lwqGlassSource(controller: LwqGlassController?): Modifier =
    if (controller == null) this else this.layerBackdrop(controller.backdrop)

/**
 * Turns this composable into a glass surface: samples [controller]'s recorded content,
 * blurs it, lays [tint] over it and lights the edge.
 *
 * @param controller from [rememberLwqGlassController]; null makes this a no-op.
 * @param shape the surface outline. The blur is drawn as a rectangle, so this modifier
 *   clips to [shape] first — without that the blurred plate spills past the corners.
 * @param tint colour laid over the blur to keep content from bleeding through at full
 *   strength; pass it with alpha already applied.
 * @param blurRadius kernel radius in dp.
 * @param highlightEdge draw the specular rim. Off for surfaces that already carry their
 *   own outline, so the two do not double up.
 * @param lens optional refraction lens (see [LwqLensSpec]). Null leaves the surface as
 *   plain blur+tint. Radii come from [shape], so the same spec fits a circle and a pill;
 *   what has to change between them is the band width, not the plumbing — a band that is
 *   large relative to the short side leaves no flat glass in the middle and the surface
 *   reads as a wave.
 * @param saturation colour boost applied to the blurred backdrop; `1f` disables the pass.
 *   Blur averages neighbouring pixels, which drains saturation, and glass that drains the
 *   colour out of what it shows reads as fog. Only raise it — the app's pages are close to
 *   monochrome, so there is little for a stronger setting to over-saturate.
 */
fun Modifier.lwqGlassSurface(
    controller: LwqGlassController?,
    shape: Shape,
    tint: Color,
    blurRadius: Dp = LwqGlassDefaults.BlurRadius,
    highlightEdge: Boolean = true,
    lens: LwqLensSpec? = null,
    saturation: Float = 1.5f,
): Modifier {
    if (controller == null) return this

    val highlight: Highlight? = if (highlightEdge) {
        if (controller.isLight) Highlight.GlassStrokeSmallLight else Highlight.GlassStrokeSmallDark
    } else {
        null
    }

    return this
        .clip(shape)
        .drawBackdrop(
            backdrop = controller.backdrop,
            shape = { shape },
            effects = {
                // `effects` runs inside a Density, so dp converts here without a lookup.
                blur(blurRadius.toPx())
                // Vibrancy (InstallerX-Revived's `liquid/Vibrancy.kt`). A blurred backdrop is
                // also a *washed out* one — averaging neighbouring pixels pulls every colour
                // towards the local mean. Pushing saturation back up is what makes the content
                // behind the glass look like something seen through dye rather than through
                // fog. Contrast and brightness stay neutral: on this app's near-monochrome
                // pages they only moved the surfaces away from the tokens they are supposed
                // to sit on.
                if (saturation != 1f) {
                    colorControls(brightness = 0f, contrast = 1f, saturation = saturation)
                }
                // Refraction is applied to the already-blurred backdrop: displacing first
                // and blurring afterwards would soften the very edge curvature the lens is
                // there to draw.
                if (lens != null) lwqLens(lens)
                noiseDither(BlurDefaults.NoiseCoefficient)
            },
            highlight = { highlight },
            onDrawSurface = { drawRect(tint) },
            enabled = true,
        )
}
