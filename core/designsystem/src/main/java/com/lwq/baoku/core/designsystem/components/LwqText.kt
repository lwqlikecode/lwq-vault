package com.lwq.baoku.core.designsystem.components

import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import com.lwq.baoku.core.designsystem.theme.LocalLwqTokens

/**
 * Text rendered in whichever skin is active.
 *
 * Built on `BasicText` rather than on either upstream `Text`. Typography is not a
 * skin difference — a list title must be the same size in both — so routing it
 * through a shared foundation primitive is what keeps them equal. It also means
 * [style], [fontSize] and friends actually apply: the previous version forwarded
 * `style` only on the Material branch and silently dropped it on Miuix, which made
 * per-screen type hierarchy impossible.
 */
@Composable
fun LwqText(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    style: TextStyle? = null,
    fontSize: TextUnit? = null,
    fontWeight: FontWeight? = null,
    textAlign: TextAlign? = null,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Clip,
    // Last in the list so existing positional callers keep their meaning. Defaults to the
    // BasicText value, so nothing changes unless a caller asks for a floor.
    minLines: Int = 1,
) {
    val tokens = LocalLwqTokens.current
    var resolved = style ?: TextStyle.Default

    // Only fill in the colour when neither the caller nor the style supplied one:
    // an explicit colour must win, and a style's own colour must survive.
    if (color != Color.Unspecified) {
        resolved = resolved.copy(color = color)
    } else if (resolved.color == Color.Unspecified) {
        resolved = resolved.copy(color = tokens.colors.textPrimary)
    }
    if (fontSize != null) resolved = resolved.copy(fontSize = fontSize)
    if (fontWeight != null) resolved = resolved.copy(fontWeight = fontWeight)
    if (textAlign != null) resolved = resolved.copy(textAlign = textAlign)

    BasicText(
        text = text,
        modifier = modifier,
        style = resolved,
        maxLines = maxLines,
        minLines = minLines,
        overflow = overflow,
    )
}
