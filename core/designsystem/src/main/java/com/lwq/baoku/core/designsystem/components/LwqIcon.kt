package com.lwq.baoku.core.designsystem.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon as MaterialIcon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.lwq.baoku.core.designsystem.LwqSkin
import com.lwq.baoku.core.designsystem.theme.LocalLwqSkin
import com.lwq.baoku.core.designsystem.theme.LocalLwqTokens
import top.yukonga.miuix.kmp.basic.Icon as MiuixIcon

/**
 * The one place that renders an icon.
 *
 * Icons come from `miuix-icons` regardless of skin: they are plain [ImageVector]s and
 * the same set is used by both skins, so a feature module never has to ship two.
 */
@Composable
fun LwqIcon(
    icon: ImageVector,
    modifier: Modifier = Modifier,
    size: Dp = 22.dp,
    tint: Color? = null,
    contentDescription: String? = null,
) {
    val color = tint ?: LocalLwqTokens.current.colors.textSecondary
    when (LocalLwqSkin.current) {
        LwqSkin.Miuix -> MiuixIcon(icon, contentDescription, modifier.size(size), color)
        LwqSkin.Material3 -> MaterialIcon(
            imageVector = icon,
            contentDescription = contentDescription,
            modifier = modifier.size(size),
            tint = color,
        )

        // Blue Archive draws icons with the stock Material primitive under MaterialTheme;
        // `color` is already the active skin's token, so no extra palette is read here.
        LwqSkin.BlueArchive -> MaterialIcon(
            imageVector = icon,
            contentDescription = contentDescription,
            modifier = modifier.size(size),
            tint = color,
        )
    }
}

/**
 * Circular tap target for a single icon.
 *
 * The press feedback is a 0.88 scale plus a faint disc, drawn here rather than taken
 * from an upstream `IconButton`: the two skins' ripples scale differently and the
 * disc doubles as the visual affordance in both.
 */
@Composable
fun LwqIconButton(
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 40.dp,
    iconSize: Dp = 22.dp,
    tint: Color? = null,
    background: Color? = null,
    contentDescription: String? = null,
) {
    val tokens = LocalLwqTokens.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.88f else 1f,
        label = "iconButtonPress",
    )

    Box(
        modifier = modifier
            .size(size)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(CircleShape)
            .then(if (background != null) Modifier.background(background) else Modifier)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        LwqIcon(
            icon = icon,
            size = iconSize,
            tint = tint ?: tokens.colors.textPrimary,
            contentDescription = contentDescription,
        )
    }
}
