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
 * **Why this is not a glass surface** — two separate findings, both measured:
 *
 * 1. *It cannot sample the shell's backdrop.* A FAB inside the content container that
 *    `Modifier.lwqGlassSource` records would be sampling a layer that contains itself; HWUI
 *    recurses through `RenderNode::prepareTreeImpl` until the native stack dies (500+ frames,
 *    a tombstone rather than a catchable exception).
 * 2. *Even with its own nested backdrop it buys nothing.* Recording a second backdrop on the
 *    list pane and making the FAB its sibling **does work** (verified — no recursion, the disc
 *    renders as tinted glass). But the list deliberately reserves `inset + 96dp` of bottom
 *    padding so rows never run underneath the FAB, so what the FAB would sample is always
 *    uniform card. A blur of uniform card is uniform card: the glass is invisible, and all
 *    that is left is the tan tint and a second recorded layer per frame.
 *
 * The shell's bar works for the opposite reason: content genuinely scrolls under it.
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
