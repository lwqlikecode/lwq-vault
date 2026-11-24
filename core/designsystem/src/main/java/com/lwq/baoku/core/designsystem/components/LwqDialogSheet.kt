package com.lwq.baoku.core.designsystem.components

import android.view.WindowManager
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import com.lwq.baoku.core.designsystem.theme.LocalLwqSkin
import com.lwq.baoku.core.designsystem.theme.LocalLwqTokens
import com.lwq.baoku.core.designsystem.theme.LwqMotion

enum class LwqSheetPosition { Center, Bottom }

/**
 * The app's only floating-layer container.
 *
 * A [Dialog], not a `Popup`: the dimmed page behind is what makes the sheet read as
 * floating at all, and a popup can only draw its own card — pressed against a card of
 * the same colour it used to disappear. The card is `tokens.colors.elevated` with a
 * `hairline` outline; `surfaceVariant` is deliberately not used (it is darker than a
 * card in light mode and lighter in dark mode, i.e. backwards).
 */
@Composable
fun LwqDialogSheet(
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    position: LwqSheetPosition = LwqSheetPosition.Center,
    content: @Composable ColumnScope.() -> Unit,
) {
    val tokens = LocalLwqTokens.current
    val skin = LocalLwqSkin.current

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            // **Do not set this to false.** It makes the window edge-to-edge and leaves
            // `imePadding()` to lift the card — which on this ROM broke touch *entirely* while
            // the keyboard was up: not just the buttons, the scrim stopped responding too
            // (verified by tapping the scrim: the sheet did not dismiss). The whole dialog
            // window stopped receiving taps, so from the user's side "保存" simply did nothing
            // until they closed the keyboard.
            //
            // Letting the platform resize the window instead, and leaving the insets
            // un-consumed, is the combination that works.
            decorFitsSystemWindows = true,
        ),
    ) {
        // The dialog owns its own window, so the activity's bar appearance no longer
        // applies and status icons would flip to white on a light page.
        val view = LocalView.current
        SideEffect {
            val dialogWindow = (view.parent as? DialogWindowProvider)?.window ?: return@SideEffect
            // The platform dims the activity behind a dialog by default, and that dim is
            // faded out on the platform's clock - independent of our own scrim. With both
            // in play the main screen flashed bright for about a second after the sheet
            // closed. The scrim below is the only dim this app wants, so turn the
            // platform's off entirely.
            dialogWindow.setDimAmount(0f)
            // Resize rather than pan: a panning window slides the whole card up and leaves the
            // area behind it stale, and on this ROM the edge-to-edge variant lost touch
            // altogether. Resize keeps the window's touch surface in step with what is drawn.
            dialogWindow.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            WindowCompat.getInsetsController(dialogWindow, view).apply {
                isAppearanceLightStatusBars = tokens.colors.isLight
                isAppearanceLightNavigationBars = tokens.colors.isLight
            }
        }

        val reveal = remember { Animatable(0f) }
        LaunchedEffect(Unit) { reveal.animateTo(1f, LwqMotion.overlay(skin)) }

        val shape = when (position) {
            LwqSheetPosition.Center -> RoundedCornerShape(tokens.shapes.large)
            // Only the top corners: a bottom sheet that rounds its bottom corners
            // floats off the screen edge and shows the dimmed page underneath.
            LwqSheetPosition.Bottom -> RoundedCornerShape(
                topStart = tokens.shapes.large,
                topEnd = tokens.shapes.large,
                bottomStart = 0.dp,
                bottomEnd = 0.dp,
            )
        }

        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = when (position) {
                LwqSheetPosition.Center -> Alignment.Center
                LwqSheetPosition.Bottom -> Alignment.BottomCenter
            },
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.34f * reveal.value))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onDismiss,
                    ),
            )

            Column(
                modifier = modifier
                    .then(
                        when (position) {
                            LwqSheetPosition.Center -> Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 28.dp)
                            LwqSheetPosition.Bottom -> Modifier.fillMaxWidth()
                        },
                    )
                    .graphicsLayer {
                        alpha = reveal.value
                        val scale = 0.94f + 0.06f * reveal.value
                        scaleX = if (position == LwqSheetPosition.Center) scale else 1f
                        scaleY = 1f
                        transformOrigin = if (position == LwqSheetPosition.Center) {
                            TransformOrigin(0.5f, 0.5f)
                        } else {
                            TransformOrigin(0.5f, 1f)
                        }
                        translationY = if (position == LwqSheetPosition.Bottom) {
                            (1f - reveal.value) * 48.dp.toPx()
                        } else {
                            0f
                        }
                    }
                    .shadow(
                        elevation = if (position == LwqSheetPosition.Center) 28.dp else 18.dp,
                        shape = shape,
                        clip = false,
                    )
                    .background(tokens.colors.elevated, shape)
                    .border(1.dp, tokens.colors.hairline, shape)
                    .windowInsetsPadding(WindowInsets.navigationBars)
                    // A bottom sheet with text fields must ride above the keyboard; the
                    // dialog window is edge-to-edge, so nothing else lifts it.
                    .imePadding()
                    .padding(horizontal = tokens.spacing.large, vertical = tokens.spacing.large),
            ) {
                // Scrollable content: with the keyboard up, an editor sheet (title +
                // notes + two chip rows) is taller than what is left of the screen, and
                // without this its bottom rows were simply clipped with no way to reach
                // them.
                Column(
                    Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                ) {
                    content()
                }
            }
        }
    }
}

/** Standard sheet header: title on the left, optional confirm action on the right. */
@Composable
fun LwqSheetHeader(
    title: String,
    modifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.weight(1f)) {
            LwqText(title)
        }
        if (trailing != null) trailing()
    }
}
