package com.lwq.baoku.core.designsystem.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.lwq.baoku.core.designsystem.LwqSkin
import com.lwq.baoku.core.designsystem.theme.LocalLwqSkin
import com.lwq.baoku.core.designsystem.theme.LocalLwqTokens

/**
 * Surface card. Material 3 and Miuix share one implementation because only colour
 * and corner radius differ there; the Blue Archive branch adds its own flat content
 * bar decoration behind the same padded [ColumnScope].
 *
 * It stretches to the parent width by default: inside a Column the intrinsic width is
 * just the text, which made cards look squeezed on the Material 3 skin.
 */
@Composable
fun LwqCard(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val tokens = LocalLwqTokens.current
    when (LocalLwqSkin.current) {
        LwqSkin.BlueArchive -> {
            Box(
                modifier = Modifier
                    // fillMaxWidth first, then the caller's modifier: an explicit width
                    // from the caller must win, otherwise this default would make narrow
                    // cards impossible.
                    .fillMaxWidth()
                    .then(modifier)
                    // tokens.colors.surface is white in the light BA scheme and its
                    // dark counterpart in dark mode, so the text inside stays readable.
                    .baContentBarSurface(fill = tokens.colors.surface),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(
                            horizontal = tokens.spacing.large,
                            vertical = tokens.spacing.medium,
                        ),
                    content = content,
                )
            }
        }

        LwqSkin.Miuix, LwqSkin.Material3 -> Column(
            // fillMaxWidth first, then the caller's modifier: an explicit width from the
            // caller must win, otherwise this default would make narrow cards impossible.
            modifier = Modifier
                .fillMaxWidth()
                .then(modifier)
                .background(
                    color = tokens.colors.surface,
                    shape = RoundedCornerShape(tokens.shapes.medium),
                )
                .padding(horizontal = tokens.spacing.large, vertical = tokens.spacing.medium),
            content = content,
        )
    }
}
