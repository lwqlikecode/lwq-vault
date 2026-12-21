package com.lwq.baoku.core.designsystem.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lwq.baoku.core.designsystem.LwqSkin
import com.lwq.baoku.core.designsystem.theme.LocalLwqSkin
import com.lwq.baoku.core.designsystem.theme.LocalLwqTokens
import com.lwq.baoku.core.designsystem.theme.LwqMotion

/**
 * Horizontal filter pills.
 *
 * Selected state is a filled `primaryContainer` pill; unselected is a bare label on
 * the page. Row + horizontalScroll rather than LazyRow: five fixed filters never
 * need recycling, and a lazy row would clip the scroll ripple at the edges.
 *
 * Blue Archive keeps the same pill metrics but uses a white/light-blue idle state
 * and a cyan selected state, so selection is readable without relying on hue alone.
 */
@Composable
fun LwqChips(
    labels: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val tokens = LocalLwqTokens.current
    val skin = LocalLwqSkin.current
    val scroll = rememberScrollState()
    Row(
        modifier = modifier.horizontalScroll(scroll),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        labels.forEachIndexed { index, label ->
            val selected = index == selectedIndex
            val shape = RoundedCornerShape(tokens.shapes.pill)
            val background by animateColorAsState(
                targetValue = when {
                    skin == LwqSkin.BlueArchive && selected -> BaPalette.Cyan
                    skin == LwqSkin.BlueArchive -> BaPalette.White
                    selected -> tokens.colors.primaryContainer
                    else -> tokens.colors.surfaceVariant
                },
                animationSpec = LwqMotion.content(skin),
                label = "chipBackground",
            )
            Row(
                modifier = Modifier
                    .background(background, shape)
                    .then(
                        if (skin == LwqSkin.BlueArchive) {
                            Modifier.border(
                                width = 1.dp,
                                color = if (selected) {
                                    BaPalette.Cyan
                                } else {
                                    BaPalette.Cyan.copy(alpha = 0.42f)
                                },
                                shape = shape,
                            )
                        } else {
                            Modifier
                        },
                    )
                    .clickable { onSelect(index) }
                    .padding(horizontal = 14.dp, vertical = 8.dp),
            ) {
                LwqText(
                    text = label,
                    // 13sp with 14dp side padding is what lets all five filter labels
                    // fit a 373dp-wide phone; at the default size the fifth pill was
                    // clipped by the screen edge.
                    fontSize = 13.sp,
                    color = if (skin == LwqSkin.BlueArchive) {
                        BaPalette.Navy
                    } else if (selected) {
                        tokens.colors.primary
                    } else {
                        tokens.colors.textSecondary
                    },
                )
            }
        }
    }
}
