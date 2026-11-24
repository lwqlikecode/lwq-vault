package com.lwq.baoku.core.designsystem.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.lwq.baoku.core.designsystem.theme.LocalLwqTokens
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.basic.Check

/**
 * Round completion toggle for a task row.
 *
 * Hand-drawn instead of the upstream checkboxes on purpose: Miuix's is a square
 * HyperOS checkbox and Material's is a small square too, while a todo list reads
 * better with the circle that both reference designs use. The tick is `miuix-icons`,
 * so no new dependency.
 */
@Composable
fun LwqCheck(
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
