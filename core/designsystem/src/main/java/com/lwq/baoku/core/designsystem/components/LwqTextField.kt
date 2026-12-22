package com.lwq.baoku.core.designsystem.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lwq.baoku.core.designsystem.theme.LocalLwqTokens
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Close
import top.yukonga.miuix.kmp.icon.extended.Search

/**
 * Text input for both skins.
 *
 * Drawn on `BasicTextField` instead of the upstream `TextField`s: Miuix's takes
 * inline-class packed overloads whose parameter names differ from Material's, and
 * matching either one would leak a skin assumption into every screen. Here the
 * chrome is ours (tokens colour, radius, focus ring) and only the text/caret comes
 * from foundation.
 */
@Composable
fun LwqTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "",
    label: String? = null,
    singleLine: Boolean = true,
    minLines: Int = 1,
    enabled: Boolean = true,
    imeAction: ImeAction = ImeAction.Default,
    onImeAction: (() -> Unit)? = null,
    autoFocus: Boolean = false,
    // Both default to the foundation defaults, so every existing call site keeps its current
    // behaviour. They exist for the WebDAV form: a URL wants the URI keyboard and a password
    // needs its characters masked while the value itself stays plain text.
    keyboardType: KeyboardType = KeyboardType.Text,
    visualTransformation: VisualTransformation = VisualTransformation.None,
) {
    val tokens = LocalLwqTokens.current
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val focusRequester = remember { FocusRequester() }

    LaunchedEffect(autoFocus) {
        if (autoFocus) {
            // Wait for the node to be attached: requesting focus in the very first
            // composition of a freshly shown dialog is silently ignored.
            withFrameNanos { }
            focusRequester.requestFocus()
        }
    }

    Column(modifier) {
        if (label != null) {
            LwqText(label, color = tokens.colors.textSecondary)
            Spacer(Modifier.height(6.dp))
        }
        val shape = RoundedCornerShape(tokens.shapes.medium)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .background(tokens.colors.surfaceVariant, shape)
                .then(
                    if (focused) {
                        Modifier.border(1.dp, tokens.colors.primary, shape)
                    } else {
                        Modifier
                    },
                )
                .padding(horizontal = 14.dp, vertical = 12.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(focusRequester),
                enabled = enabled,
                textStyle = TextStyle(
                    color = tokens.colors.textPrimary,
                    fontSize = 16.sp,
                ),
                singleLine = singleLine,
                minLines = minLines,
                visualTransformation = visualTransformation,
                cursorBrush = SolidColor(tokens.colors.primary),
                interactionSource = interaction,
                keyboardOptions = KeyboardOptions(imeAction = imeAction, keyboardType = keyboardType),
                keyboardActions = lwqTextFieldKeyboardActions(onImeAction),
                decorationBox = { inner ->
                    if (value.isEmpty() && placeholder.isNotEmpty()) {
                        LwqText(placeholder, color = tokens.colors.textSecondary.copy(alpha = 0.7f))
                    }
                    inner()
                },
            )
        }
    }
}

internal fun lwqTextFieldKeyboardActions(onImeAction: (() -> Unit)?): KeyboardActions = KeyboardActions(
    onDone = { onImeAction?.invoke() },
    onGo = { onImeAction?.invoke() },
    onSend = { onImeAction?.invoke() },
    onSearch = { onImeAction?.invoke() },
)

/**
 * Search field: a pill with a magnifier and a clear button. Kept separate from
 * [LwqTextField] because the leading/trailing icon slots are what make it read as
 * search rather than as a form field.
 */
@Composable
fun LwqSearchField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "搜索",
) {
    val tokens = LocalLwqTokens.current
    val shape = RoundedCornerShape(tokens.shapes.pill)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(44.dp)
            .background(tokens.colors.surfaceVariant, shape)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LwqIcon(MiuixIcons.Regular.Search, size = 18.dp, tint = tokens.colors.textSecondary)
        Spacer(Modifier.width(10.dp))
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                modifier = Modifier.fillMaxWidth(),
                textStyle = TextStyle(color = tokens.colors.textPrimary, fontSize = 15.sp),
                singleLine = true,
                cursorBrush = SolidColor(tokens.colors.primary),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                decorationBox = { inner ->
                    if (value.isEmpty()) {
                        LwqText(placeholder, color = tokens.colors.textSecondary.copy(alpha = 0.7f))
                    }
                    inner()
                },
            )
        }
        if (value.isNotEmpty()) {
            Spacer(Modifier.width(8.dp))
            LwqIconButton(
                icon = MiuixIcons.Regular.Close,
                onClick = { onValueChange("") },
                size = 24.dp,
                iconSize = 16.dp,
                tint = tokens.colors.textSecondary,
                contentDescription = "清除",
            )
        }
    }
}
