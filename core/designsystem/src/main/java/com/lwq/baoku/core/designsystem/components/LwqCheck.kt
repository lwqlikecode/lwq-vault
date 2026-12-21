package com.lwq.baoku.core.designsystem.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.lwq.baoku.core.designsystem.LwqSkin
import com.lwq.baoku.core.designsystem.theme.LocalLwqSkin
import com.lwq.baoku.core.designsystem.theme.LocalLwqTokens
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.basic.Check

/**
 * Completion toggle for a task row.
 *
 * Material 3 and Miuix keep the round toggle drawn by hand: Miuix's checkbox is a
 * square HyperOS checkbox and Material's is a small square too, while the reference
 * designs for those skins read better with a circle. The Blue Archive branch uses a
 * rounded square and keeps the same tick, with a 44dp minimum hot zone around a box the
 * size of the old circle. That 44dp is part of the layout — it is the touch target the
 * parent row measures, not an invisible overlay — while the drawn box keeps its size,
 * so checking a task never changes the layout.
 */
@Composable
fun LwqCheck(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 22.dp,
) {
    when (LocalLwqSkin.current) {
        LwqSkin.BlueArchive -> BaCheck(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = modifier,
            size = size,
        )

        LwqSkin.Miuix, LwqSkin.Material3 -> CircleCheck(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = modifier,
            size = size,
        )
    }
}

@Composable
private fun CircleCheck(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 22.dp,
) {
    val tokens = LocalLwqTokens.current
    val primary = tokens.colors.primary
    val idle = tokens.colors.textSecondary.copy(alpha = 0.45f)

    // The tick pops slightly when it appears, which is what makes tapping one feel
    // like a completed action rather than a state that silently changed.
    val tickScale by animateFloatAsState(
        targetValue = if (checked) 1f else 0.6f,
        animationSpec = spring(dampingRatio = 0.55f, stiffness = 900f),
        label = "checkTick",
    )

    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .then(
                if (checked) {
                    Modifier.background(primary)
                } else {
                    Modifier.border(1.5.dp, idle, CircleShape)
                },
            )
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) { onCheckedChange(!checked) },
        contentAlignment = Alignment.Center,
    ) {
        if (checked) {
            Box(Modifier.graphicsLayer { scaleX = tickScale; scaleY = tickScale }) {
                LwqIcon(
                    icon = MiuixIcons.Basic.Check,
                    size = size * 0.66f,
                    tint = tokens.colors.onPrimary,
                    contentDescription = null,
                )
            }
        }
    }
}

@Composable
private fun BaCheck(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 22.dp,
) {
    // The tick pops slightly when it appears, which is what makes tapping one feel
    // like a completed action rather than a state that silently changed.
    val tickScale by animateFloatAsState(
        targetValue = if (checked) 1f else 0.6f,
        animationSpec = spring(dampingRatio = 0.55f, stiffness = 900f),
        label = "checkTick",
    )

    Box(
        modifier = modifier
            // The 44dp minimum is the hot zone this row lays out — it reserves the space.
            // Only the touch target grows; the drawn box below stays at the visual size.
            .sizeIn(minWidth = BaMinTouchTarget, minHeight = BaMinTouchTarget)
            .toggleable(
                value = checked,
                role = Role.Checkbox,
                onValueChange = onCheckedChange,
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ),
        contentAlignment = Alignment.Center,
    ) {
        val boxShape = RoundedCornerShape(size * 0.28f)
        Box(
            modifier = Modifier
                .size(size)
                .clip(boxShape)
                .background(if (checked) BaPalette.Cyan else BaPalette.White)
                .then(
                    if (checked) {
                        Modifier
                    } else {
                        Modifier.border(
                            width = 1.5.dp,
                            color = BaPalette.Navy.copy(alpha = 0.55f),
                            shape = boxShape,
                        )
                    },
                ),
            contentAlignment = Alignment.Center,
        ) {
            if (checked) {
                Box(Modifier.graphicsLayer { scaleX = tickScale; scaleY = tickScale }) {
                    LwqIcon(
                        icon = MiuixIcons.Basic.Check,
                        size = size * 0.68f,
                        tint = BaPalette.Navy,
                        contentDescription = null,
                    )
                }
            }
        }
    }
}
