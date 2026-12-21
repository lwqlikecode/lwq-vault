package com.lwq.baoku.core.designsystem.navigation

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon as MaterialIcon
import androidx.compose.material3.Text as MaterialText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.lwq.baoku.core.designsystem.LwqSkin
import com.lwq.baoku.core.designsystem.NavigationRailWidth
import com.lwq.baoku.core.designsystem.theme.LocalLwqSkin
import com.lwq.baoku.core.designsystem.theme.LocalLwqTokens
import com.lwq.baoku.core.designsystem.theme.LwqMotion
import top.yukonga.miuix.kmp.basic.Icon as MiuixIcon
import top.yukonga.miuix.kmp.basic.Text as MiuixText

/**
 * Left navigation rail for Medium/Expanded layouts, in whichever skin is active.
 * Same public shape as [LwqNavigationBar] so :app can swap one for the other.
 */
@Composable
fun LwqNavigationRail(
    items: List<LwqNavItem>,
    currentId: String,
    onSelect: (LwqNavItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    val tokens = LocalLwqTokens.current
    Column(
        modifier = modifier
            .width(NavigationRailWidth.dp)
            .fillMaxHeight()
            .background(tokens.colors.surface)
            .padding(vertical = tokens.spacing.large),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(tokens.spacing.medium),
    ) {
        items.forEach { item ->
            RailEntry(
                icon = item.icon,
                label = item.label,
                selected = item.id == currentId,
                onClick = { onSelect(item) },
            )
        }
    }
}

@Composable
private fun RailEntry(icon: ImageVector, label: String, selected: Boolean, onClick: () -> Unit) {
    val tokens = LocalLwqTokens.current
    val skin = LocalLwqSkin.current
    val badgeColor by animateColorAsState(
        targetValue = if (selected) tokens.colors.primary else tokens.colors.surfaceVariant,
        animationSpec = LwqMotion.content(skin),
        label = "railBadge",
    )
    val contentColor by animateColorAsState(
        targetValue = if (selected) tokens.colors.onPrimary else tokens.colors.textSecondary,
        animationSpec = LwqMotion.content(skin),
        label = "railContent",
    )

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .clickable(onClick = onClick)
            .padding(vertical = tokens.spacing.xs, horizontal = 6.dp),
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .background(
                    color = badgeColor,
                    shape = RoundedCornerShape(tokens.shapes.medium + 2.dp),
                ),
            contentAlignment = Alignment.Center,
        ) {
            when (skin) {
                LwqSkin.Miuix -> MiuixIcon(icon, label, Modifier.size(22.dp), contentColor)
                LwqSkin.Material3 -> MaterialIcon(icon, label, Modifier.size(22.dp), contentColor)
                LwqSkin.BlueArchive -> MaterialIcon(icon, label, Modifier.size(22.dp), contentColor)
            }
        }
        Spacer(Modifier.height(2.dp))
        when (skin) {
            LwqSkin.Miuix -> MiuixText(label)
            LwqSkin.Material3 -> MaterialText(label, color = tokens.colors.textPrimary)
            LwqSkin.BlueArchive -> MaterialText(label, color = tokens.colors.textPrimary)
        }
    }
}
