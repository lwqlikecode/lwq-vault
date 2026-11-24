package com.lwq.baoku.core.designsystem.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.lwq.baoku.core.designsystem.theme.LocalLwqTokens
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Add

/**
 * Round primary action button.
 *
 * Hand-drawn rather than the upstream FABs: Miuix's is a squircle at its own
 * elevation and Material's is a rounded square, so keeping one shape across skins
 * means owning it here.
 *
 * **Not a glass surface, and it cannot be one.** A FAB sits *inside* the content container
 * that `Modifier.lwqGlassSource` records, so sampling that same backdrop from here makes the
 * recorded layer contain its own sampler: HWUI recurses through `RenderNode::prepareTreeImpl`
 * until the stack dies (verified — a native stack overflow with 500+ frames, not a Kotlin
 * exception). Glass is only legal on surfaces that are siblings *above* the recorded
 * container, which is exactly what the navigation bar is.
 */
@Composable
fun LwqFab(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector = MiuixIcons.Regular.Add,
    contentDescription: String? = null,
) {
    val tokens = LocalLwqTokens.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.92f else 1f,
        label = "fabPress",
    )

    Box(
        modifier = modifier
            .size(56.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .shadow(12.dp, CircleShape, clip = false)
            .background(tokens.colors.primary, CircleShape)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        LwqIcon(
            icon = icon,
            size = 26.dp,
            tint = tokens.colors.onPrimary,
            contentDescription = contentDescription,
        )
    }
}
