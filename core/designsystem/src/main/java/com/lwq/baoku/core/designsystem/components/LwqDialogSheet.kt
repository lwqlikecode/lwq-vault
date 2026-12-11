package com.lwq.baoku.core.designsystem.components

import android.view.WindowManager
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.lwq.baoku.core.designsystem.theme.LocalLwqTokens

enum class LwqSheetPosition { Center, Bottom }

/**
 * The app's only floating-layer container.
 *
 * A `Dialog`, not a `Popup`: the dimmed page behind is what makes the sheet read as
 * floating at all, and a popup can only draw its own card — pressed against a card of
 * the same colour it used to disappear. The card is `tokens.colors.elevated` with a
 * `hairline` outline; `surfaceVariant` is deliberately not used (it is darker than a
 * card in light mode and lighter in dark mode, i.e. backwards).
 *
 * [visible] drives the whole lifetime, not the caller's composition: dropping the caller's
 * `if (cond)` is what used to make "closed" a hard cut, and it is also what lost the content
 * mid-close. The sheet stays composed while the reveal animates back to 0 and only then
 * leaves; [onExited] is the place to clear the data it was showing. See
 * [LwqAnimatedDialogHost] for the state machine.
 *
 * @param onDismiss the user asked to close (system back, scrim, or a control inside). It only
 *   *requests*: the owner flips [visible] to false, which is what actually starts the exit.
 * @param onExited the sheet has left the composition. Clear editing buffers here, not in
 *   [onDismiss] — otherwise the text being edited vanishes during the exit animation.
 */
@Composable
fun LwqDialogSheet(
    visible: Boolean,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    position: LwqSheetPosition = LwqSheetPosition.Center,
    onExited: () -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    val tokens = LocalLwqTokens.current

    LwqAnimatedDialogHost(
        visible = visible,
        onDismiss = onDismiss,
        onExited = onExited,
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
        configureWindow = { window ->
            // Resize rather than pan: a panning window slides the whole card up and leaves the
            // area behind it stale, and on this ROM the edge-to-edge variant lost touch
            // altogether. Resize keeps the window's touch surface in step with what is drawn.
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        },
    ) { overlay ->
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
                    .background(Color.Black.copy(alpha = 0.34f * overlay.reveal))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        // Still live while closing: a second tap is the same request to close,
                        // and it cannot reach anything that writes.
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
                    // While the exit animation runs nothing inside the card answers a tap:
                    // a second tap on 保存/删除 during the fade would be a second write.
                    .lwqOverlayGuard(overlay.interactive)
                    .graphicsLayer {
                        alpha = overlay.reveal
                        // Centre sheets scale on both axes. Scaling x only kept the card at full
                        // height while it slid wider, which read as a horizontal wipe rather
                        // than something growing towards the eye - most obvious in the first
                        // frame, where the card stood tall and pinched. Bottom sheets never
                        // scale: they rise from the edge, and growing them there would fight
                        // the translation below.
                        val scale = 0.94f + 0.06f * overlay.reveal
                        val centre = position == LwqSheetPosition.Center
                        scaleX = if (centre) scale else 1f
                        scaleY = if (centre) scale else 1f
                        transformOrigin = if (centre) {
                            TransformOrigin(0.5f, 0.5f)
                        } else {
                            TransformOrigin(0.5f, 1f)
                        }
                        translationY = if (position == LwqSheetPosition.Bottom) {
                            (1f - overlay.reveal) * 48.dp.toPx()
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
