package com.lwq.baoku.core.designsystem.navigation

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon as MaterialIcon
import androidx.compose.material3.NavigationBar as MaterialNavigationBar
import androidx.compose.material3.NavigationBarItem as MaterialNavigationBarItem
import androidx.compose.material3.Text as MaterialText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.lwq.baoku.core.designsystem.LwqSkin
import com.lwq.baoku.core.designsystem.glass.LwqGlassController
import com.lwq.baoku.core.designsystem.theme.LocalLwqSkin
import com.lwq.baoku.core.designsystem.theme.LocalLwqTokens
import com.lwq.baoku.core.designsystem.theme.LwqMotion
import top.yukonga.miuix.kmp.basic.NavigationBar
import top.yukonga.miuix.kmp.basic.NavigationBarDisplayMode
import top.yukonga.miuix.kmp.basic.NavigationBarItem

/** How the bottom navigation is anchored. */
enum class LwqNavBarStyle {
    /** Full-width bar glued to the bottom edge. */
    Attached,

    /** Rounded capsule floating above the content. */
    Floating,
}

data class LwqNavItem(
    val id: String,
    val label: String,
    val icon: ImageVector,
)

/**
 * How much room a scrollable screen must leave at the very end of its content so the
 * floating bar never sits on top of the last item.
 *
 * This is a content-padding value, NOT a container inset: the scroll view itself still
 * fills the screen, so content genuinely passes underneath the bar while scrolling, and
 * only when scrolled to the end does the last item stop above it.
 *
 * Deliberately a dynamic [compositionLocalOf], not a static one: this value animates while
 * the bar slides in/out, and a static local would recompose everything under the provider
 * on every frame instead of just the readers.
 */
val LocalBottomBarInset = compositionLocalOf { 0.dp }

/**
 * Bottom navigation in either anchoring style, in whichever skin is active.
 *
 * Miuix: the attached style uses Miuix's `NavigationBar`; the floating style is drawn by
 * [MiuixFloatingNavBar], because the liquid highlight ball needs layered drawing and a
 * capsule that does not clip it. Material: `NavigationBar` for the attached case and a
 * hand-built capsule for the floating one, since Material3 has no floating variant.
 *
 * @param glass liquid-glass controller for the floating capsule. Null (the default, and
 *   always the case outside the Miuix skin) keeps the plain opaque bar.
 */
@Composable
fun LwqNavigationBar(
    style: LwqNavBarStyle,
    items: List<LwqNavItem>,
    currentId: String,
    onSelect: (LwqNavItem) -> Unit,
    modifier: Modifier = Modifier,
    glass: LwqGlassController? = null,
) {
    when (LocalLwqSkin.current) {
        LwqSkin.Miuix -> MiuixNavBar(style, items, currentId, onSelect, modifier, glass)
        LwqSkin.Material3 -> MaterialNavBar(style, items, currentId, onSelect, modifier)
        // Blue Archive keeps its own opaque bar: `glass` is ignored by design.
        LwqSkin.BlueArchive -> BaNavigationBar(style, items, currentId, onSelect, modifier)
    }
}

@Composable
private fun MiuixNavBar(
    style: LwqNavBarStyle,
    items: List<LwqNavItem>,
    currentId: String,
    onSelect: (LwqNavItem) -> Unit,
    modifier: Modifier,
    glass: LwqGlassController?,
) {
    val tokens = LocalLwqTokens.current
    when (style) {
        LwqNavBarStyle.Attached -> NavigationBar(
            modifier = modifier,
            color = tokens.colors.surface,
            showDivider = true,
            defaultWindowInsetsPadding = false,
            mode = NavigationBarDisplayMode.IconAndText,
        ) {
            items.forEach { item ->
                NavigationBarItem(
                    selected = item.id == currentId,
                    onClick = { onSelect(item) },
                    icon = item.icon,
                    label = item.label,
                )
            }
        }

        // Miuix's FloatingNavigationBar cannot host the liquid highlight ball (it clips to
        // the pill and its item draws no indicator at all), so the floating capsule is
        // drawn by LwqFloatingNavBar — see that file for the full reasoning.
        LwqNavBarStyle.Floating -> MiuixFloatingNavBar(
            items = items,
            currentId = currentId,
            onSelect = onSelect,
            modifier = modifier,
            glass = glass,
        )
    }
}

@Composable
private fun MaterialNavBar(
    style: LwqNavBarStyle,
    items: List<LwqNavItem>,
    currentId: String,
    onSelect: (LwqNavItem) -> Unit,
    modifier: Modifier,
) {
    val tokens = LocalLwqTokens.current
    val skin = LocalLwqSkin.current
    when (style) {
        LwqNavBarStyle.Attached -> MaterialNavigationBar(
            modifier = modifier,
            containerColor = tokens.colors.surface,
        ) {
            items.forEach { item ->
                MaterialNavigationBarItem(
                    selected = item.id == currentId,
                    onClick = { onSelect(item) },
                    icon = { MaterialIcon(item.icon, item.label) },
                    label = { MaterialText(item.label) },
                )
            }
        }

        LwqNavBarStyle.Floating -> Row(
            modifier = modifier
                .shadow(12.dp, RoundedCornerShape(tokens.shapes.pill), clip = false)
                .background(tokens.colors.surface, RoundedCornerShape(tokens.shapes.pill))
                .padding(horizontal = 18.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            items.forEach { item ->
                val selected = item.id == currentId
                val contentColor by animateColorAsState(
                    targetValue = if (selected) tokens.colors.primary else tokens.colors.textSecondary,
                    animationSpec = LwqMotion.content(skin),
                    label = "floatingItemColor",
                )
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .clickable { onSelect(item) }
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    MaterialIcon(
                        imageVector = item.icon,
                        contentDescription = item.label,
                        tint = contentColor,
                        modifier = Modifier.size(22.dp),
                    )
                    Spacer(Modifier.height(2.dp))
                    MaterialText(
                        text = item.label,
                        color = contentColor,
                    )
                }
            }
        }
    }
}
