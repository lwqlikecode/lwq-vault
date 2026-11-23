package com.lwq.baoku.core.designsystem.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.lwq.baoku.core.designsystem.theme.LocalLwqTokens

/**
 * Surface card. Both skins share one implementation because the only thing that
 * differs is colour and corner radius, and those already come from tokens.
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
    Column(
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
