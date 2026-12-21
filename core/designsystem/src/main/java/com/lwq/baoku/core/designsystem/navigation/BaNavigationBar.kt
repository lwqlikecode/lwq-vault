package com.lwq.baoku.core.designsystem.navigation

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.Icon as MaterialIcon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lwq.baoku.core.designsystem.components.BaPalette
import com.lwq.baoku.core.designsystem.theme.LocalLwqSkin
import com.lwq.baoku.core.designsystem.theme.LocalLwqTokens
import com.lwq.baoku.core.designsystem.theme.LwqMotion

private val BaLightPlate = Color(0xFFD9F1FA)
private val BaDarkPlate = Color(0xFF122740)
private val BaLightMuted = Color(0xFF4B6C80)
private val BaDarkMuted = Color(0xFFA9C8DA)

private val BaBarVerticalPadding = 5.dp
private val BaItemHeight = 62.dp
private val BaIconSize = 24.dp
private val BaLabelSize = 11.sp
private val BaMinItemWidth = 44.dp
private val BaMaxFloatingItemWidth = 84.dp
private val BaFloatingSideMargin = 12.dp
private val BaSelectedShape = RoundedCornerShape(12.dp)
private val BaYellowLineShape = RoundedCornerShape(2.dp)

/**
 * Blue Archive bottom navigation: a native Compose bar with the same two anchoring
 * contracts as the other skins.
 *
 * - Attached: a full-width plate glued to the bottom edge, with rounded top corners.
 * - Floating: a compact rounded plate centred above the content.
 *
 * The bar is deliberately opaque: it does not draw or consume the Miuix liquid glass, so
 * any `glass` controller passed for the floating style simply has no effect here. Icons
 * stay upright, every tab is a 44dp-plus target, and narrow widths scroll their tabs
 * instead of squeezing labels or overflowing the screen.
 */
@Composable
internal fun BaNavigationBar(
    style: LwqNavBarStyle,
    items: List<LwqNavItem>,
    currentId: String,
    onSelect: (LwqNavItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (items.isEmpty()) return

    val light = LocalLwqTokens.current.colors.isLight
    val floating = style == LwqNavBarStyle.Floating
    val plateShape = if (floating) {
        RoundedCornerShape(18.dp)
    } else {
        RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)
    }
    val plateColor = if (light) BaLightPlate else BaDarkPlate
    val lineColor = if (light) BaPalette.Cyan.copy(alpha = 0.62f) else BaPalette.Cyan.copy(alpha = 0.42f)
    val muted = if (light) BaLightMuted else BaDarkMuted

    BoxWithConstraints(
        modifier = modifier.fillMaxWidth(),
        contentAlignment = Alignment.Center,
    ) {
        val sideMargin = if (floating) BaFloatingSideMargin else 0.dp
        val available = (maxWidth - sideMargin * 2).coerceAtLeast(0.dp)
        val perItem = available / items.size
        val overflow = perItem < BaMinItemWidth
        val slot = when {
            overflow -> BaMinItemWidth
            floating -> minOf(perItem, BaMaxFloatingItemWidth)
            else -> perItem
        }
        val rowWidth = if (!floating && !overflow) maxWidth else slot * items.size
        val plateWidth = when {
            !floating -> maxWidth
            rowWidth > available -> available
            else -> rowWidth
        }
        val barHeight = BaItemHeight + BaBarVerticalPadding * 2
        val scrollState = rememberScrollState()

        Box(
            modifier = Modifier
                .width(plateWidth)
                .height(barHeight)
                .shadow(
                    elevation = if (floating) 12.dp else 4.dp,
                    shape = plateShape,
                    clip = false,
                )
                .clip(plateShape)
                .background(plateColor, plateShape)
                .then(
                    if (floating) {
                        Modifier.border(1.dp, lineColor, plateShape)
                    } else {
                        Modifier
                    },
                ),
        ) {
            // Thin cyan top rule; it fades into the rounded ends instead of stopping hard.
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(
                        Brush.horizontalGradient(
                            0f to Color.Transparent,
                            0.22f to lineColor,
                            0.78f to lineColor,
                            1f to Color.Transparent,
                        ),
                    ),
            )

            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .fillMaxWidth()
                    .height(BaItemHeight)
                    .horizontalScroll(scrollState),
            ) {
                Row(
                    modifier = Modifier
                        .width(rowWidth)
                        .fillMaxHeight(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    items.forEach { item ->
                        BaNavItem(
                            item = item,
                            selected = item.id == currentId,
                            onClick = { onSelect(item) },
                            slotWidth = slot,
                            muted = muted,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun BaNavItem(
    item: LwqNavItem,
    selected: Boolean,
    onClick: () -> Unit,
    slotWidth: Dp,
    muted: Color,
) {
    val skin = LocalLwqSkin.current
    val contentColor by animateColorAsState(
        targetValue = if (selected) BaPalette.Navy else muted,
        animationSpec = LwqMotion.content(skin),
        label = "baNavContent",
    )
    val surfaceColor by animateColorAsState(
        targetValue = if (selected) BaPalette.LightBlue else Color.Transparent,
        animationSpec = LwqMotion.content(skin),
        label = "baNavSurface",
    )
    val indicatorColor by animateColorAsState(
        targetValue = if (selected) BaPalette.Yellow else Color.Transparent,
        animationSpec = LwqMotion.content(skin),
        label = "baNavIndicator",
    )

    Box(
        modifier = Modifier
            .width(slotWidth)
            .fillMaxHeight()
            .selectable(
                selected = selected,
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                role = Role.Tab,
                onClick = onClick,
            )
            .semantics { contentDescription = item.label }
            .padding(horizontal = 3.dp, vertical = 3.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight()
                .clip(BaSelectedShape)
                .background(surfaceColor, BaSelectedShape)
                .padding(horizontal = 2.dp, vertical = 2.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            // No rotation or mirroring: the icon stays upright in every state.
            MaterialIcon(
                imageVector = item.icon,
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(BaIconSize),
            )
            Spacer(Modifier.height(2.dp))
            BasicText(
                text = item.label,
                modifier = Modifier.clearAndSetSemantics { },
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
                style = TextStyle(
                    color = contentColor,
                    fontSize = BaLabelSize,
                    lineHeight = 14.sp,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                    textAlign = TextAlign.Center,
                ),
            )
            Spacer(Modifier.height(3.dp))
            Box(
                modifier = Modifier
                    .width(20.dp)
                    .height(3.dp)
                    .background(indicatorColor, BaYellowLineShape),
            )
        }
    }
}
