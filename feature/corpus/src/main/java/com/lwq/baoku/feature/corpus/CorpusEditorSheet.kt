package com.lwq.baoku.feature.corpus

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.lwq.baoku.core.data.model.CorpusEntry
import com.lwq.baoku.core.designsystem.components.LwqButton
import com.lwq.baoku.core.designsystem.components.LwqDialogSheet
import com.lwq.baoku.core.designsystem.components.LwqSheetHeader
import com.lwq.baoku.core.designsystem.components.LwqSheetPosition
import com.lwq.baoku.core.designsystem.components.LwqTextField

/**
 * New/edit sheet for one corpus entry.
 *
 * Two fields and nothing else: the text itself, plus an optional note about where it came
 * from. There is deliberately no tag, folder or rating control — the point of this tool is
 * that saving a line costs one tap and one paste.
 *
 * [initial] decides create vs. edit; the caller owns which one it means.
 *
 * [initial] is deliberately not cleared on dismiss: the caller keeps it until [onExited]
 * fires, so the text being edited stays readable through the exit animation.
 */
@Composable
internal fun CorpusEditorSheet(
    visible: Boolean,
    initial: CorpusEntry?,
    onDismiss: () -> Unit,
    onSave: (text: String, note: String) -> Unit,
    onExited: () -> Unit = {},
) {
    // One session per open/close cycle, same rule as the task editor: a reopened-mid-exit
    // sheet keeps the text the user was typing, while a sheet that finished closing starts
    // clean — a cancelled 新增 does not reappear as the body of the next one.
    var session by remember { mutableIntStateOf(0) }
    key(session) {
        CorpusEditorSheetSession(
            visible = visible,
            initial = initial,
            onDismiss = onDismiss,
            onSave = onSave,
            onExited = {
                session += 1
                onExited()
            },
        )
    }
}

@Composable
private fun CorpusEditorSheetSession(
    visible: Boolean,
    initial: CorpusEntry?,
    onDismiss: () -> Unit,
    onSave: (text: String, note: String) -> Unit,
    onExited: () -> Unit,
) {
    var text by remember(initial) { mutableStateOf(initial?.text ?: "") }
    var note by remember(initial) { mutableStateOf(initial?.note ?: "") }

    LwqDialogSheet(
        visible = visible,
        onDismiss = onDismiss,
        position = LwqSheetPosition.Bottom,
        onExited = onExited,
    ) {
        LwqSheetHeader(
            title = if (initial == null) "新增语料" else "编辑语料",
            trailing = {
                LwqButton(
                    onClick = { onSave(text, note) },
                    label = "保存",
                    // A blank body would be an invisible row, so the button stays off until
                    // there is something to keep. The repository rejects it too.
                    enabled = text.isNotBlank(),
                )
            },
        )
        Spacer(Modifier.height(16.dp))

        LwqTextField(
            value = text,
            onValueChange = { text = it },
            placeholder = "正文",
            singleLine = false,
            minLines = 5,
            // A new entry starts with the caret in the body: that is what the user came to
            // paste. Editing keeps the keyboard down so they can see the whole row first.
            autoFocus = initial == null,
        )
        Spacer(Modifier.height(12.dp))
        LwqTextField(
            value = note,
            onValueChange = { note = it },
            placeholder = "备注（可选）：出处、为什么留着",
            singleLine = false,
            minLines = 2,
        )
    }
}
