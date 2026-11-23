package com.lwq.baoku.core.designsystem.components

import androidx.compose.material3.Text as MaterialText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import com.lwq.baoku.core.designsystem.LwqSkin
import com.lwq.baoku.core.designsystem.theme.LocalLwqSkin
import com.lwq.baoku.core.designsystem.theme.LocalLwqTokens
import top.yukonga.miuix.kmp.basic.Text as MiuixText

/**
 * Text that renders in whichever skin is active.
 *
 * Feature modules use this instead of importing either upstream `Text`, which is what
 * keeps them skin-agnostic.
 */
@Composable
fun LwqText(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    style: TextStyle? = null,
) {
    when (LocalLwqSkin.current) {
        // Positional args: (text, modifier, color) - Miuix's Text takes the colour third.
        LwqSkin.Miuix -> MiuixText(text, modifier, color)
        LwqSkin.Material3 -> MaterialText(
            text = text,
            modifier = modifier,
            color = if (color == Color.Unspecified) LocalLwqTokens.current.colors.textPrimary else color,
            style = style ?: TextStyle.Default,
        )
    }
}
