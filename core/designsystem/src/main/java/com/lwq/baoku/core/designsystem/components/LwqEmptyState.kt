package com.lwq.baoku.core.designsystem.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.lwq.baoku.core.designsystem.theme.LocalLwqTokens

/**
 * Placeholder for an empty list.
 *
 * One implementation for both skins: an empty state is typography and spacing, and
 * the upstream empty-state components drag in their own illustration assets.
 */
@Composable
fun LwqEmptyState(
    title: String,
    subtitle: String? = null,
    icon: ImageVector? = null,
    modifier: Modifier = Modifier,
) {
    val tokens = LocalLwqTokens.current
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 32.dp, vertical = 56.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        if (icon != null) {
            LwqIcon(
                icon = icon,
                size = 44.dp,
                tint = tokens.colors.textSecondary.copy(alpha = 0.4f),
            )
            Spacer(Modifier.height(14.dp))
        }
        Box {
            LwqText(
                text = title,
                color = tokens.colors.textSecondary,
                style = androidx.compose.ui.text.TextStyle(textAlign = TextAlign.Center),
            )
        }
        if (subtitle != null) {
            Spacer(Modifier.height(6.dp))
            LwqText(
                text = subtitle,
                color = tokens.colors.textSecondary.copy(alpha = 0.6f),
                style = androidx.compose.ui.text.TextStyle(textAlign = TextAlign.Center),
            )
        }
    }
}
