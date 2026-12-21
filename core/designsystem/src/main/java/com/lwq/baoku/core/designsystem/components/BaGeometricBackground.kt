package com.lwq.baoku.core.designsystem.components

import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PointMode
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Blue Archive 弹窗的浅灰内容面（浅色模式使用）。BA 的颜色常量统一放在
 * [BaPalette]，这里只补一个它没有的面板灰。
 */
internal val BaDialogPanel = Color(0xFFF0F0F0)

/** 右上到左下的斜带角度（度）。两处亮带共用同一个方向，避免互相打架。 */
private const val BandAngle = 112f

/**
 * 页面级几何底纹：淡网格 + 少量十字/细点 + 两道宽斜向渐淡亮带。
 *
 * 纯静态绘制：没有动画、没有触摸处理、没有子组合；路径与渐变在缓存块里一次算好，
 * 只在尺寸/配色变化时重建。调用方把它贴在页面底色之后即可，正文绘制在其上。
 * 只应交给 Blue Archive 皮肤使用，Material/Miuix 的底依旧是纯色。
 */
fun Modifier.baGeometricBackdrop(dark: Boolean): Modifier = drawWithCache {
    val step = 28.dp.toPx()
    val hair = 0.8.dp.toPx()
    val crossReach = 4.dp.toPx()

    val grid = Path()
    var x = step
    while (x < size.width) {
        grid.moveTo(x, 0f)
        grid.lineTo(x, size.height)
        x += step
    }
    var y = step
    while (y < size.height) {
        grid.moveTo(0f, y)
        grid.lineTo(size.width, y)
        y += step
    }

    // 十字与细点按固定算式挑交点，数量随面积线性增长而密度恒定。
    val crosses = Path()
    val dots = ArrayList<Offset>()
    var col = 0
    var gx = 0f
    while (gx <= size.width) {
        var row = 0
        var gy = 0f
        while (gy <= size.height) {
            when ((col * 3 + row * 5) % 17) {
                0 -> {
                    crosses.moveTo(gx - crossReach, gy)
                    crosses.lineTo(gx + crossReach, gy)
                    crosses.moveTo(gx, gy - crossReach)
                    crosses.lineTo(gx, gy + crossReach)
                }
                6, 11 -> dots.add(Offset(gx, gy))
            }
            gy += step
            row++
        }
        gx += step
        col++
    }

    val wideCentre = Offset(size.width * 0.82f, size.height * 0.24f)
    val narrowCentre = Offset(size.width * 0.95f, size.height * 0.62f)
    val wideWidth = 132.dp.toPx()
    val narrowWidth = 56.dp.toPx()
    val wideBand = bandPath(size, wideCentre, wideWidth, BandAngle)
    val narrowBand = bandPath(size, narrowCentre, narrowWidth, BandAngle)
    val gridColor = if (dark) Color.White.copy(alpha = 0.06f) else BaPalette.Navy.copy(alpha = 0.05f)
    val crossColor = BaPalette.Cyan.copy(alpha = if (dark) 0.30f else 0.45f)
    val dotColor = if (dark) Color.White.copy(alpha = 0.18f) else BaPalette.Navy.copy(alpha = 0.16f)
    val wideBandBrush = bandBrush(
        wideCentre,
        wideWidth,
        BandAngle,
        BaPalette.Cyan.copy(alpha = if (dark) 0.10f else 0.16f),
    )
    val narrowBandBrush = bandBrush(
        narrowCentre,
        narrowWidth,
        BandAngle,
        BaPalette.Cyan.copy(alpha = if (dark) 0.06f else 0.09f),
    )

    onDrawBehind {
        drawPath(grid, gridColor, style = Stroke(width = hair))
        drawPath(crosses, crossColor, style = Stroke(width = hair * 1.3f, cap = StrokeCap.Round))
        drawPoints(dots, PointMode.Points, dotColor, strokeWidth = hair * 1.8f, cap = StrokeCap.Round)
        drawPath(wideBand, brush = wideBandBrush)
        drawPath(narrowBand, brush = narrowBandBrush)
    }
}

/**
 * 弹窗底板的几何装饰，画在浅灰内容面之后、正文之下：
 * 左上渐淡三角拼片、右下渐淡三角 + 斜向亮带。
 *
 * 与 [baGeometricBackdrop] 一样纯绘制、无触摸；四条边按 [shape] 的轮廓裁掉，
 * 不会溢出圆角，更不会盖在文字和控件上。内容滚动不参与。
 */
internal fun Modifier.baDialogGeometricDecor(shape: Shape, dark: Boolean): Modifier = drawWithCache {
    val outline = shape.createOutline(size, layoutDirection, this)
    val clip = when (outline) {
        is Outline.Rounded -> Path().apply { addRoundRect(outline.roundRect) }
        is Outline.Generic -> outline.path
        else -> null
    }

    // 左上：主三角 + 更小一层拼片，都从左上角向右下渐淡。
    val topWidth = 208.dp.toPx()
    val topHeight = 92.dp.toPx()
    val topMain = triangle(0f, 0f, topWidth, 0f, 0f, topHeight)
    val topSmall = triangle(0f, 0f, topWidth * 0.56f, 0f, 0f, topHeight * 0.52f)
    val topMainBrush = Brush.linearGradient(
        colors = listOf(
            BaPalette.Cyan.copy(alpha = if (dark) 0.22f else 0.55f),
            BaPalette.Cyan.copy(alpha = if (dark) 0.10f else 0.24f),
            Color.Transparent,
        ),
        start = Offset.Zero,
        end = Offset(topWidth, topHeight),
    )
    val topSmallBrush = Brush.linearGradient(
        colors = listOf(
            BaPalette.Navy.copy(alpha = if (dark) 0.16f else 0.12f),
            Color.Transparent,
        ),
        start = Offset.Zero,
        end = Offset(topWidth * 0.56f, topHeight * 0.52f),
    )

    // 右下：角落拼片 + 两道与页面同方向的斜带。
    val cornerWidth = 116.dp.toPx()
    val cornerHeight = 138.dp.toPx()
    val corner = triangle(
        size.width, size.height,
        size.width - cornerWidth, size.height,
        size.width, size.height - cornerHeight,
    )
    val cornerBrush = Brush.linearGradient(
        colors = listOf(
            Color.Transparent,
            BaPalette.Cyan.copy(alpha = if (dark) 0.16f else 0.20f),
        ),
        start = Offset(size.width - cornerWidth, size.height - cornerHeight),
        end = Offset(size.width, size.height),
    )
    val wideCentre = Offset(size.width - 36.dp.toPx(), size.height - 44.dp.toPx())
    val narrowCentre = Offset(size.width - 10.dp.toPx(), size.height - 86.dp.toPx())
    val wideWidth = 58.dp.toPx()
    val narrowWidth = 26.dp.toPx()
    val wideBand = bandPath(size, wideCentre, wideWidth, BandAngle)
    val narrowBand = bandPath(size, narrowCentre, narrowWidth, BandAngle)
    val wideBandBrush = bandBrush(
        wideCentre,
        wideWidth,
        BandAngle,
        BaPalette.Cyan.copy(alpha = if (dark) 0.12f else 0.16f),
    )
    val narrowBandBrush = bandBrush(
        narrowCentre,
        narrowWidth,
        BandAngle,
        BaPalette.Cyan.copy(alpha = if (dark) 0.08f else 0.10f),
    )

    val paint: DrawScope.() -> Unit = {
        drawPath(corner, cornerBrush)
        drawPath(wideBand, wideBandBrush)
        drawPath(narrowBand, narrowBandBrush)
        drawPath(topMain, topMainBrush)
        drawPath(topSmall, topSmallBrush)
    }

    onDrawBehind {
        if (clip != null) {
            clipPath(clip) { paint() }
        } else {
            paint()
        }
    }
}

/** A triangle spanning (x1,y1) - (x2,y2) - (x3,y3); inline so callers stay readable. */
private fun triangle(
    x1: Float,
    y1: Float,
    x2: Float,
    y2: Float,
    x3: Float,
    y3: Float,
): Path = Path().apply {
    moveTo(x1, y1)
    lineTo(x2, y2)
    lineTo(x3, y3)
    close()
}

/**
 * A parallelogram band through [centre], [width] wide along the normal of [angleDegrees],
 * long enough to leave the canvas on both ends.
 */
private fun bandPath(size: Size, centre: Offset, width: Float, angleDegrees: Float): Path {
    val radians = angleDegrees * PI / 180.0
    val dx = cos(radians).toFloat()
    val dy = sin(radians).toFloat()
    // Normal is the direction vector rotated by 90 degrees.
    val nx = -dy
    val ny = dx
    val halfLength = hypot(size.width, size.height)
    val halfWidth = width / 2f
    val p1 = Offset(centre.x + nx * halfWidth + dx * halfLength, centre.y + ny * halfWidth + dy * halfLength)
    val p2 = Offset(centre.x + nx * halfWidth - dx * halfLength, centre.y + ny * halfWidth - dy * halfLength)
    val p3 = Offset(centre.x - nx * halfWidth - dx * halfLength, centre.y - ny * halfWidth - dy * halfLength)
    val p4 = Offset(centre.x - nx * halfWidth + dx * halfLength, centre.y - ny * halfWidth + dy * halfLength)
    return Path().apply {
        moveTo(p1.x, p1.y)
        lineTo(p2.x, p2.y)
        lineTo(p3.x, p3.y)
        lineTo(p4.x, p4.y)
        close()
    }
}

/** Fades a band from transparent at both edges to [color] in the middle. */
private fun bandBrush(centre: Offset, width: Float, angleDegrees: Float, color: Color): Brush {
    val radians = angleDegrees * PI / 180.0
    val nx = -sin(radians).toFloat()
    val ny = cos(radians).toFloat()
    val halfWidth = width / 2f
    return Brush.linearGradient(
        colors = listOf(Color.Transparent, color, Color.Transparent),
        start = Offset(centre.x - nx * halfWidth, centre.y - ny * halfWidth),
        end = Offset(centre.x + nx * halfWidth, centre.y + ny * halfWidth),
    )
}
