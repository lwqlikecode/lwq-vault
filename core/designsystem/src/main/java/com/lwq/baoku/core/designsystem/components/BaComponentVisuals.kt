package com.lwq.baoku.core.designsystem.components

import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.min
import kotlin.math.tan

/**
 * Colours and geometry shared by the Blue Archive branches of the public components.
 * The rest of the design system keeps reading the semantic tokens; these values are
 * the one place where the BA decorative palette is allowed to live.
 */
internal object BaPalette {
    val Cyan = Color(0xFF72DAFF)
    val LightBlue = Color(0xFFEAF4FF)
    val White = Color(0xFFFFFFFF)
    val Yellow = Color(0xFFFFD340)
    val Navy = Color(0xFF2D4C72)
    val DisabledInk = Color(0xFF556370)
}

internal val BaMinTouchTarget = 44.dp

internal val BaCardShape = RoundedCornerShape(14.dp)

/**
 * A 10-degree parallelogram with rounded corners. Only the background is sheared:
 * text and hit targets stay upright and rectangular.
 */
internal class BaSlantShape(
    private val angleDegrees: Float = 10f,
    private val cornerRadius: Dp = 6.dp,
) : Shape {
    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density,
    ): Outline {
        val slant = min(
            (size.height * tan(Math.toRadians(angleDegrees.toDouble()))).toFloat(),
            size.width * 0.2f,
        )
        val radius = min(with(density) { cornerRadius.toPx() }, size.height * 0.25f)
        val path = Path()
        path.addRoundedPolygon(
            points = listOf(
                Offset(slant, 0f),
                Offset(size.width, 0f),
                Offset(size.width - slant, size.height),
                Offset(0f, size.height),
            ),
            radius = radius,
        )
        return Outline.Generic(path)
    }
}

/**
 * Flat white content bar for the Blue Archive skin: a continuous cyan left edge, a
 * pale blue foot triangle and restrained geometric fragments fading in from the right.
 * Callers keep their own padding because this only decorates the surface.
 */
internal fun Modifier.baContentBarSurface(
    fill: Color = BaPalette.White,
    shape: Shape = BaCardShape,
): Modifier = this
    .shadow(elevation = 3.dp, shape = shape, clip = false)
    .clip(shape)
    .background(fill)
    .drawBehind { drawBaContentBarDecor() }

private fun DrawScope.drawBaContentBarDecor() {
    val width = size.width
    val height = size.height

    // The cyan edge runs the full height, so rows that use the bar still read as one strip.
    drawRect(color = BaPalette.Cyan, size = Size(5.dp.toPx(), height))

    // Bottom-left triangle: a light blue foot that never touches the upright text.
    val footHeight = min(24.dp.toPx(), height * 0.5f)
    val footWidth = min(30.dp.toPx(), width * 0.3f)
    val foot = Path().apply {
        moveTo(0f, height)
        lineTo(0f, height - footHeight)
        lineTo(footWidth, height)
        close()
    }
    drawPath(
        path = foot,
        brush = Brush.linearGradient(
            colors = listOf(
                BaPalette.Cyan.copy(alpha = 0.28f),
                BaPalette.Cyan.copy(alpha = 0.05f),
            ),
            start = Offset(0f, height - footHeight),
            end = Offset(footWidth, height),
        ),
    )

    // Right-hand fragments: low alpha only, so long text stays readable on top of them.
    val sheen = Brush.horizontalGradient(
        colors = listOf(
            Color.Transparent,
            BaPalette.Cyan.copy(alpha = 0.16f),
            BaPalette.Cyan.copy(alpha = 0.05f),
        ),
        startX = width * 0.58f,
        endX = width,
    )
    val band = (width * 0.075f).coerceIn(10.dp.toPx(), 26.dp.toPx())
    val gap = band * 0.45f
    val skew = min(height * 0.18f, width * 0.06f)
    var right = width
    repeat(2) {
        val left = right - band
        val fragment = Path().apply {
            moveTo(left + skew, 0f)
            lineTo(right + skew, 0f)
            lineTo(right, height)
            lineTo(left, height)
            close()
        }
        drawPath(fragment, sheen)
        right = left - gap
    }
}

private fun Path.addRoundedPolygon(points: List<Offset>, radius: Float) {
    if (points.size < 3) return
    val count = points.size
    for (index in 0 until count) {
        val previous = points[(index - 1 + count) % count]
        val current = points[index]
        val next = points[(index + 1) % count]
        val toPrevious = previous - current
        val toNext = next - current
        val previousLength = toPrevious.getDistance()
        val nextLength = toNext.getDistance()
        if (previousLength == 0f || nextLength == 0f) continue
        val start = current + toPrevious / previousLength * min(radius, previousLength / 2f)
        val end = current + toNext / nextLength * min(radius, nextLength / 2f)
        if (index == 0) {
            moveTo(start.x, start.y)
        } else {
            lineTo(start.x, start.y)
        }
        quadraticTo(current.x, current.y, end.x, end.y)
    }
    close()
}
