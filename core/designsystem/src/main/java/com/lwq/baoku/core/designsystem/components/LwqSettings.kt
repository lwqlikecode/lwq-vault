package com.lwq.baoku.core.designsystem.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.Card as MaterialCard
import androidx.compose.material3.CardDefaults as MaterialCardDefaults
import androidx.compose.material3.Icon as MaterialIcon
import androidx.compose.material3.RadioButton as MaterialRadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Switch as MaterialSwitch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text as MaterialText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import com.lwq.baoku.core.designsystem.LwqSkin
import com.lwq.baoku.core.designsystem.theme.LocalLwqSkin
import com.lwq.baoku.core.designsystem.theme.LocalLwqTokens
import top.yukonga.miuix.kmp.basic.Card as MiuixCard
import top.yukonga.miuix.kmp.basic.CardDefaults as MiuixCardDefaults
import top.yukonga.miuix.kmp.basic.Icon as MiuixIcon
import top.yukonga.miuix.kmp.basic.RadioButton as MiuixRadioButton
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Switch as MiuixSwitch
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.basic.ArrowUpDown
import top.yukonga.miuix.kmp.icon.basic.Check

/**
 * Settings scaffolding. The two skins deliberately differ in grouping:
 *
 * - Miuix merges a section into ONE rounded card (rows share it), which is the HyperOS idiom.
 * - Material 3 gives every row its own card with an 8dp gap, which is what M3 settings look like.
 *
 * A selected radio row fills with `primaryContainer` in both skins.
 */
@Composable
fun LwqScreenTitle(text: String, modifier: Modifier = Modifier) {
    val tokens = LocalLwqTokens.current
    BasicText(
        text = text,
        modifier = modifier,
        style = TextStyle(
            fontSize = 27.sp,
            fontWeight = FontWeight.SemiBold,
            color = tokens.colors.textPrimary,
        ),
    )
}

@Composable
fun LwqSettingsGroup(
    title: String? = null,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val skin = LocalLwqSkin.current
    val tokens = LocalLwqTokens.current

    Column(modifier.fillMaxWidth()) {
        if (title != null) {
            when (skin) {
                LwqSkin.Miuix -> SmallTitle(title)
                LwqSkin.Material3 -> MaterialText(
                    text = title,
                    modifier = Modifier.padding(start = 4.dp, top = 6.dp, bottom = 8.dp),
                    color = tokens.colors.textSecondary,
                )

                LwqSkin.BlueArchive -> Column(
                    modifier = Modifier.padding(start = 4.dp, top = 6.dp, bottom = 10.dp),
                ) {
                    LwqText(
                        text = title,
                        color = if (tokens.colors.isLight) BaPalette.Navy else tokens.colors.textPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(Modifier.height(5.dp))
                    Box(
                        Modifier
                            .width(30.dp)
                            .height(3.dp)
                            .background(
                                color = tokens.colors.accent,
                                shape = RoundedCornerShape(2.dp),
                            ),
                    )
                }
            }
        }
        when (skin) {
            LwqSkin.Miuix -> MiuixCard(
                modifier = Modifier.fillMaxWidth(),
                cornerRadius = 18.dp,
                insideMargin = PaddingValues(0.dp),
                colors = MiuixCardDefaults.defaultColors(tokens.colors.surface),
            ) {
                content()
            }

            LwqSkin.Material3 -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                content()
            }

            LwqSkin.BlueArchive -> Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(BaCardShape)
                    .background(tokens.colors.surface)
                    .border(1.dp, BaPalette.Cyan.copy(alpha = 0.22f), BaCardShape),
                content = content,
            )
        }
    }
}

/** The background a settings row paints for itself: none in Miuix (the group card does it). */
@Composable
private fun rowSurface(highlighted: Boolean): Modifier {
    val tokens = LocalLwqTokens.current
    return when (LocalLwqSkin.current) {
        LwqSkin.Miuix -> if (highlighted) {
            Modifier.background(tokens.colors.primaryContainer)
        } else {
            Modifier
        }

        LwqSkin.Material3 -> Modifier.background(
            color = if (highlighted) tokens.colors.primaryContainer else tokens.colors.surface,
            shape = RoundedCornerShape(16.dp),
        )

        LwqSkin.BlueArchive -> if (highlighted) {
            // The group card clips this row, so the edge lands inside its rounded corner.
            // Pale blue is the light-scheme fill; dark mode uses the theme's container so
            // the row text still contrasts.
            val fill = if (tokens.colors.isLight) {
                BaPalette.LightBlue
            } else {
                tokens.colors.primaryContainer
            }
            Modifier.drawBehind {
                drawRect(fill)
                drawRect(BaPalette.Cyan, size = Size(4.dp.toPx(), size.height))
            }
        } else {
            Modifier
        }
    }
}

@Composable
fun LwqSettingsRow(
    title: String,
    subtitle: String? = null,
    icon: ImageVector? = null,
    onClick: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    val tokens = LocalLwqTokens.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(rowSurface(false))
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            LeadingIcon(icon)
            Spacer(Modifier.width(14.dp))
        }
        Column(Modifier.weight(1f)) {
            LwqText(title)
            if (subtitle != null) {
                Spacer(Modifier.height(3.dp))
                LwqText(subtitle, color = tokens.colors.textSecondary)
            }
        }
        if (trailing != null) {
            Spacer(Modifier.width(12.dp))
            trailing()
        }
    }
}

@Composable
fun LwqRadioRow(
    title: String,
    subtitle: String? = null,
    icon: ImageVector? = null,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val skin = LocalLwqSkin.current
    val tokens = LocalLwqTokens.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(rowSurface(selected))
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            LeadingIcon(icon)
            Spacer(Modifier.width(14.dp))
        }
        Column(Modifier.weight(1f)) {
            LwqText(title)
            if (subtitle != null) {
                Spacer(Modifier.height(3.dp))
                LwqText(subtitle, color = tokens.colors.textSecondary)
            }
        }
        Spacer(Modifier.width(12.dp))
        when (skin) {
            LwqSkin.Miuix -> MiuixRadioButton(selected, onClick)
            LwqSkin.Material3 -> MaterialRadioButton(selected = selected, onClick = onClick)
            LwqSkin.BlueArchive -> MaterialRadioButton(
                selected = selected,
                onClick = onClick,
                colors = RadioButtonDefaults.colors(
                    selectedColor = BaPalette.Cyan,
                    unselectedColor = tokens.colors.textSecondary,
                ),
            )
        }
    }
}

@Composable
fun LwqSwitch(checked: Boolean, onCheckedChange: (Boolean) -> Unit, enabled: Boolean = true) {
    val tokens = LocalLwqTokens.current
    when (LocalLwqSkin.current) {
        LwqSkin.Miuix -> MiuixSwitch(checked, onCheckedChange, enabled = enabled)
        LwqSkin.Material3 -> MaterialSwitch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            enabled = enabled,
        )

        LwqSkin.BlueArchive -> MaterialSwitch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            enabled = enabled,
            colors = SwitchDefaults.colors(
                checkedThumbColor = BaPalette.White,
                checkedTrackColor = BaPalette.Cyan,
                uncheckedThumbColor = tokens.colors.textPrimary,
                uncheckedTrackColor = tokens.colors.surfaceVariant,
                uncheckedBorderColor = tokens.colors.textSecondary.copy(alpha = 0.55f),
            ),
        )
    }
}

@Composable
fun LwqSwitchRow(
    title: String,
    subtitle: String? = null,
    icon: ImageVector? = null,
    checked: Boolean,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit,
) {
    LwqSettingsRow(
        title = title,
        subtitle = subtitle,
        icon = icon,
        // A disabled row must not toggle on tap either - the row click is a second target
        // that would otherwise stay live while the switch itself is greyed out.
        onClick = if (enabled) {
            { onCheckedChange(!checked) }
        } else {
            null
        },
        trailing = {
            LwqSwitch(checked = checked, onCheckedChange = onCheckedChange, enabled = enabled)
        },
    )
}

/**
 * A settings row whose trailing side shows the current value; tapping it opens a popup
 * list under the row.
 */
@Composable
fun LwqSelectRow(
    title: String,
    subtitle: String? = null,
    icon: ImageVector? = null,
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
) {
    val tokens = LocalLwqTokens.current
    val skin = LocalLwqSkin.current
    val density = LocalDensity.current
    var expanded by remember { mutableStateOf(false) }
    var anchorRight by remember { mutableStateOf(0f) }
    var anchorBottom by remember { mutableStateOf(0f) }

    Box(
        modifier = Modifier.onGloballyPositioned { coordinates ->
            val bounds = coordinates.boundsInWindow()
            anchorRight = bounds.right
            anchorBottom = bounds.bottom
        },
    ) {
        LwqSettingsRow(
            title = title,
            subtitle = subtitle,
            icon = icon,
            onClick = { expanded = true },
            trailing = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    LwqText(
                        text = options.getOrElse(selectedIndex) { "" },
                        color = tokens.colors.textSecondary,
                    )
                    Spacer(Modifier.width(4.dp))
                    LeadingIcon(MiuixIcons.Basic.ArrowUpDown, size = 18.dp)
                }
            },
        )
    }

    // The anchor decides whether a card can be placed at all: without a measurement the offset
    // would land at (0,0) and then jump into place, which reads as a flash in the corner.
    val sheetVisible = expanded && anchorBottom > 0f

    // A dialog rather than a Popup: the dimmed page behind is what makes the sheet read as
    // floating. A popup can only draw its own card, so pressed against a card of the same
    // colour it disappeared. Same host as LwqDialogSheet, so the exit is the same animation
    // and the same rule: the window dim and the system-bar appearance are set once, in there.
    LwqAnimatedDialogHost(
        visible = sheetVisible,
        onDismiss = { expanded = false },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            // Deliberately the opposite of LwqDialogSheet: this card carries no text field, so
            // it must not inherit the sheet's input-method behaviour. Its position is computed
            // from window coordinates and would be shifted again by a resizing window.
            decorFitsSystemWindows = false,
        ),
    ) { overlay ->
        Box(Modifier.fillMaxSize()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    // The scrim rides the same reveal as the card. Left at a fixed 0.34 it used
                    // to slam the whole page dark in the first frame and stay lit after the card
                    // was gone — two different clocks on one animation.
                    .background(Color.Black.copy(alpha = 0.34f * overlay.reveal))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = { expanded = false },
                    ),
            )

            val cardWidth = 240.dp
            val gap = 10.dp
            val cardWidthPx = with(density) { cardWidth.toPx() }
            val gapPx = with(density) { gap.toPx() }
            val sheetShape = RoundedCornerShape(if (skin == LwqSkin.BlueArchive) 14.dp else 20.dp)
            val sheetColor = tokens.colors.elevated
            val sheetElevation = if (skin == LwqSkin.BlueArchive) 18.dp else 28.dp

            Column(
                modifier = Modifier
                    .offset {
                        IntOffset(
                            x = (anchorRight - cardWidthPx - gapPx).toInt(),
                            y = (anchorBottom + gapPx).toInt(),
                        )
                    }
                    .width(cardWidth)
                    // An option tapped during the exit would apply a value while the row is
                    // already closing; the guard drops those taps until it is open again.
                    .lwqOverlayGuard(overlay.interactive)
                    .graphicsLayer {
                        alpha = overlay.reveal
                        val scale = 0.92f + 0.08f * overlay.reveal
                        scaleX = scale
                        scaleY = scale
                        transformOrigin = TransformOrigin(0.85f, 0f)
                    }
                    .shadow(sheetElevation, sheetShape, clip = false)
                    .then(
                        if (skin == LwqSkin.BlueArchive) {
                            Modifier.clip(sheetShape)
                        } else {
                            Modifier
                        },
                    )
                    .background(sheetColor, sheetShape)
                    .padding(vertical = 6.dp),
            ) {
                options.forEachIndexed { index, label ->
                    val selected = index == selectedIndex
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .then(
                                if (skin == LwqSkin.BlueArchive) {
                                    rowSurface(selected)
                                } else {
                                    Modifier
                                },
                            )
                            .clickable {
                                onSelect(index)
                                expanded = false
                            }
                            .padding(horizontal = 18.dp, vertical = 13.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        LwqText(
                            text = label,
                            color = when {
                                skin == LwqSkin.BlueArchive -> tokens.colors.textPrimary
                                selected -> tokens.colors.primary
                                else -> tokens.colors.textPrimary
                            },
                        )
                        Spacer(Modifier.weight(1f))
                        if (selected) {
                            LeadingIcon(
                                MiuixIcons.Basic.Check,
                                size = 18.dp,
                                tint = if (skin == LwqSkin.BlueArchive) {
                                    tokens.colors.textPrimary
                                } else {
                                    tokens.colors.primary
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LeadingIcon(
    icon: ImageVector,
    size: androidx.compose.ui.unit.Dp = 22.dp,
    tint: Color? = null,
) {
    val tokens = LocalLwqTokens.current
    val skin = LocalLwqSkin.current
    val color = tint ?: tokens.colors.textSecondary
    when (skin) {
        LwqSkin.Miuix -> MiuixIcon(icon, null, Modifier.size(size), color)
        LwqSkin.Material3, LwqSkin.BlueArchive -> MaterialIcon(
            imageVector = icon,
            contentDescription = null,
            modifier = Modifier.size(size),
            tint = color,
        )
    }
}
