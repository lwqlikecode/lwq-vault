package com.lwq.baoku.core.designsystem.glass

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.layer.CompositingStrategy
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.node.requireGraphicsContext
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp

/**
 * A dark band hugging the inside of a shape, fading towards the centre.
 *
 * Ported from InstallerX-Revived's `ui/library/liquid/InnerShadow.kt` (Apache-2.0), itself
 * adapted from [Kyant0/AndroidLiquidGlass](https://github.com/Kyant0/AndroidLiquidGlass).
 *
 * Why it matters for glass: blur + tint + refraction all describe *what you see through* the
 * surface. None of them says how *thick* it is. An inner shadow does, because a rim that is
 * darker than the body reads as material that has depth — the same cue a real pane of glass
 * gives along its edge, where light has more glass to travel through.
 *
 * Implementation note: it is drawn by recording an offscreen layer, painting the shape in
 * [color], then punching the same shape back out with [BlendMode.Clear] offset by [offset].
 * What survives is only the crescent the punch missed — then blurred and clipped back to the
 * shape. That is why the offset is usually a fraction of the radius: at offset == radius the
 * crescent disappears entirely.
 */
@Immutable
data class LwqInnerShadow(
    /** Blur applied to the crescent. Bigger radius = softer, deeper-looking rim. */
    val radius: Dp = 12.dp,
    /** How far the punch is shifted. Must stay below [radius] or nothing is left to draw. */
    val offset: DpOffset = DpOffset(0.dp, 4.dp),
    val color: Color = Color.Black.copy(alpha = 0.18f),
    val alpha: Float = 1f,
    val blendMode: BlendMode = DrawScope.DefaultBlendMode,
) {
    companion object {
        @Stable
        val Default: LwqInnerShadow = LwqInnerShadow()
    }
}

/**
 * Draws [shadow] inside this element's [shape], on top of its content.
 *
 * Must come *after* the glass surface in the modifier chain: earlier modifiers draw first, so
 * anything placed before this one ends up underneath the rim rather than covered by it.
 */
fun Modifier.lwqInnerShadow(shape: Shape, shadow: () -> LwqInnerShadow?): Modifier =
    this then LwqInnerShadowElement(shape, shadow)

private class LwqInnerShadowElement(
    val shape: Shape,
    val shadow: () -> LwqInnerShadow?,
) : ModifierNodeElement<LwqInnerShadowNode>() {

    override fun create(): LwqInnerShadowNode = LwqInnerShadowNode(shape, shadow)

    override fun update(node: LwqInnerShadowNode) {
        node.shape = shape
        node.shadow = shadow
        node.invalidateDraw()
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "lwqInnerShadow"
        properties["shape"] = shape
        properties["shadow"] = shadow
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is LwqInnerShadowElement) return false
        if (shape != other.shape) return false
        if (shadow != other.shadow) return false
        return true
    }

    override fun hashCode(): Int {
        var result = shape.hashCode()
        result = 31 * result + shadow.hashCode()
        return result
    }
}

private class LwqInnerShadowNode(
    var shape: Shape,
    var shadow: () -> LwqInnerShadow?,
) : Modifier.Node(), DrawModifierNode {

    // The node draws its own content plus a layer; without this Compose would invalidate the
    // whole node on every state change inside it.
    override val shouldAutoInvalidate: Boolean = false

    private var shadowLayer: GraphicsLayer? = null
    private val paint = Paint()
    private val clipPath = Path()
    private var previousRadius = Float.NaN

    override fun ContentDrawScope.draw() {
        drawContent()

        val shadow = shadow() ?: return
        val layer = shadowLayer ?: return

        val radius = shadow.radius.toPx()
        val offsetX = shadow.offset.x.toPx()
        val offsetY = shadow.offset.y.toPx()

        val outline = shape.createOutline(size, layoutDirection, this)
        clipPath.reset()
        when (outline) {
            is Outline.Rectangle -> clipPath.addRect(outline.rect)
            is Outline.Rounded -> clipPath.addRoundRect(outline.roundRect)
            is Outline.Generic -> clipPath.addPath(outline.path)
        }

        paint.color = shadow.color
        layer.alpha = shadow.alpha
        layer.blendMode = shadow.blendMode
        // Rebuilding the RenderEffect every frame would recompile the blur; the radius only
        // changes when a caller animates it, so cache on the value.
        if (previousRadius != radius) {
            layer.renderEffect = if (radius > 0f) BlurEffect(radius, radius, TileMode.Decal) else null
            previousRadius = radius
        }

        layer.record {
            drawContext.canvas.let { canvas ->
                canvas.save()
                canvas.clipPath(clipPath)
                canvas.drawOutline(outline, paint)
                canvas.translate(offsetX, offsetY)
                canvas.drawOutline(outline, ClearMaskPaint)
                canvas.translate(-offsetX, -offsetY)
                canvas.restore()
            }
        }

        drawContext.canvas.let { canvas ->
            canvas.save()
            canvas.clipPath(clipPath)
            drawLayer(layer)
            canvas.restore()
        }
    }

    override fun onAttach() {
        shadowLayer = requireGraphicsContext().createGraphicsLayer().apply {
            compositingStrategy = CompositingStrategy.Offscreen
        }
    }

    override fun onDetach() {
        shadowLayer?.let { layer ->
            requireGraphicsContext().releaseGraphicsLayer(layer)
            shadowLayer = null
        }
    }
}

/** Punches the offset copy out of the filled shape, leaving only the crescent. */
private val ClearMaskPaint: Paint = Paint().apply {
    blendMode = BlendMode.Clear
}
