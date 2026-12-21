package com.lwq.baoku.core.designsystem.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button as MaterialButton
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text as MaterialText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.lwq.baoku.core.designsystem.LwqSkin
import com.lwq.baoku.core.designsystem.theme.LocalLwqSkin
import com.lwq.baoku.core.designsystem.theme.LocalLwqTokens
import top.yukonga.miuix.kmp.basic.Button as MiuixButton
import top.yukonga.miuix.kmp.basic.Text as MiuixText

@Composable
fun LwqButton(
    onClick: () -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    when (LocalLwqSkin.current) {
        LwqSkin.Miuix -> MiuixButton(
            onClick = onClick,
            modifier = modifier,
            enabled = enabled,
        ) {
            MiuixText(label)
        }

        LwqSkin.Material3 -> MaterialButton(
            onClick = onClick,
            modifier = modifier,
            enabled = enabled,
            shape = RoundedCornerShape(LocalLwqTokens.current.shapes.small),
        ) {
            Row(Modifier.padding(horizontal = 4.dp)) {
                MaterialText(label)
            }
        }

        LwqSkin.BlueArchive -> {
            val interactionSource = remember { MutableInteractionSource() }
            val pressed by interactionSource.collectIsPressedAsState()
            val pressScale by animateFloatAsState(
                targetValue = if (pressed && enabled) 0.95f else 1f,
                animationSpec = tween(durationMillis = 167),
                label = "baButtonPress",
            )
            MaterialButton(
                onClick = onClick,
                modifier = modifier
                    .defaultMinSize(minWidth = BaMinTouchTarget, minHeight = BaMinTouchTarget)
                    .graphicsLayer {
                        scaleX = pressScale
                        scaleY = pressScale
                    },
                enabled = enabled,
                shape = BaSlantShape(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = BaPalette.Cyan,
                    contentColor = BaPalette.Navy,
                    disabledContainerColor = BaPalette.LightBlue,
                    disabledContentColor = BaPalette.DisabledInk,
                ),
                elevation = ButtonDefaults.buttonElevation(
                    defaultElevation = 2.dp,
                    pressedElevation = 0.dp,
                    disabledElevation = 0.dp,
                ),
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp),
                interactionSource = interactionSource,
            ) {
                // The background is sheared, the label is not.
                MaterialText(text = label, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}
