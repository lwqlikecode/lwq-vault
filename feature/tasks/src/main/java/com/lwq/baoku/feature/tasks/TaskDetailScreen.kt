package com.lwq.baoku.feature.tasks

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lwq.baoku.core.data.dueBucket
import com.lwq.baoku.core.data.dueLabel
import com.lwq.baoku.core.data.model.DueBucket
import com.lwq.baoku.core.data.model.Importance
import com.lwq.baoku.core.data.model.Task
import com.lwq.baoku.core.data.taskRepository
import com.lwq.baoku.core.designsystem.components.LwqButton
import com.lwq.baoku.core.designsystem.components.LwqCard
import com.lwq.baoku.core.designsystem.components.LwqCheck
import com.lwq.baoku.core.designsystem.components.LwqDialogSheet
import com.lwq.baoku.core.designsystem.components.LwqEmptyState
import com.lwq.baoku.core.designsystem.components.LwqIconButton
import com.lwq.baoku.core.designsystem.components.LwqSheetPosition
import com.lwq.baoku.core.designsystem.components.LwqText
import com.lwq.baoku.core.designsystem.navigation.LocalBottomBarInset
import com.lwq.baoku.core.designsystem.theme.LocalLwqTokens
import com.lwq.baoku.core.reminder.taskReminders
import java.time.ZoneId
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Back
import top.yukonga.miuix.kmp.icon.extended.Delete
import top.yukonga.miuix.kmp.icon.extended.Edit
import top.yukonga.miuix.kmp.icon.extended.Tasks

/**
 * Full-screen detail destination. In two-pane mode the same content is rendered inline
 * with `onBack == null`, which is why the back button is conditional rather than the
 * whole screen being forked.
 */
@Composable
fun TaskDetailScreen(
    taskId: Long,
    onBack: () -> Unit,
) {
    TaskDetailContent(taskId = taskId, onBack = onBack)
}

@Composable
internal fun TaskDetailContent(
    taskId: Long,
    onBack: (() -> Unit)?,
    /**
     * Called after this task is deleted.
     *
     * Two-pane mode passes this to clear the selection; without it the right pane keeps
     * observing a row that no longer exists and settles on "这条待办不存在" — an error message
     * for a completely intentional action. Single-pane mode leaves it null and falls back to
     * [onBack], which pops the destination.
     */
    onDeleted: (() -> Unit)? = null,
) {
    val tokens = LocalLwqTokens.current
    val context = LocalContext.current
    val repo = remember { taskRepository(context.applicationContext) }
    val reminders = remember { taskReminders(context.applicationContext) }
    val scope = rememberCoroutineScope()
    val task by remember(taskId) {
        repo.observeById(taskId)
    }.collectAsStateWithLifecycle(initialValue = null)

    var editorOpen by remember { mutableStateOf(false) }
    // The row the sheet renders is snapshotted when it opens. Reading the live flow instead
    // would rewrite the card the moment the save lands — or blank it while the exit plays,
    // since a deleted row arrives as null.
    var editorTask by remember { mutableStateOf<Task?>(null) }
    var deleteOpen by remember { mutableStateOf(false) }
    var deleteTask by remember { mutableStateOf<Task?>(null) }
    // What a completion attempt answered when it did not simply work. The row is unchanged in
    // those cases, so the page has to say why instead of looking like a dead button.
    var notice by remember { mutableStateOf<String?>(null) }
    val inset = LocalBottomBarInset.current

    /** One path for both the checkbox and the button, so they can never disagree. */
    val onToggleDone: (Task, Boolean) -> Unit = { target, done ->
        scope.launch { notice = applyDone(repo, reminders, target, done) }
    }

    Column(Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (onBack != null) {
                LwqIconButton(
                    icon = MiuixIcons.Regular.Back,
                    onClick = onBack,
                    contentDescription = "返回",
                )
            } else {
                Spacer(Modifier.width(8.dp))
            }
            Spacer(Modifier.weight(1f))
            val current = task
            if (current != null) {
                LwqIconButton(
                    icon = MiuixIcons.Regular.Edit,
                    onClick = {
                        editorTask = current
                        editorOpen = true
                    },
                    contentDescription = "编辑",
                )
                LwqIconButton(
                    icon = MiuixIcons.Regular.Delete,
                    onClick = {
                        deleteTask = current
                        deleteOpen = true
                    },
                    tint = tokens.colors.danger,
                    contentDescription = "删除",
                )
            }
        }

        val current = task
        if (current == null) {
            LwqEmptyState(
                title = "这条待办不存在",
                subtitle = "可能已经被删除了",
                icon = MiuixIcons.Regular.Tasks,
                modifier = Modifier.fillMaxWidth(),
            )
        } else {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp),
            ) {
                Row(verticalAlignment = Alignment.Top) {
                    LwqCheck(
                        checked = current.isDone,
                        onCheckedChange = { done -> onToggleDone(current, done) },
                        size = 26.dp,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                    Spacer(Modifier.width(14.dp))
                    LwqText(
                        text = current.title,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (current.isDone) tokens.colors.textSecondary else tokens.colors.textPrimary,
                        // Same strike-through as the list row: a done task must read as
                        // done in both places, not just where there is room for colour.
                        style = if (current.isDone) {
                            TextStyle(textDecoration = TextDecoration.LineThrough)
                        } else {
                            null
                        },
                    )
                }

                Spacer(Modifier.height(20.dp))
                DetailMeta(current)
                Spacer(Modifier.height(16.dp))

                if (current.notes.isNotBlank()) {
                    LwqText("备注", fontSize = 12.sp, color = tokens.colors.textSecondary)
                    Spacer(Modifier.height(6.dp))
                    LwqCard {
                        LwqText(current.notes, fontSize = 14.sp)
                    }
                }

                Spacer(Modifier.height(24.dp))
                LwqButton(
                    onClick = { onToggleDone(current, !current.isDone) },
                    label = if (current.isDone) "标记为未完成" else "标记为已完成",
                )
                if (notice != null) {
                    Spacer(Modifier.height(10.dp))
                    LwqText(notice.orEmpty(), fontSize = 12.sp, color = tokens.colors.danger)
                }
                // Clear of the floating bar; the page scrolls so nothing hides behind it.
                Spacer(Modifier.height(inset + 24.dp))
            }
        }
    }

    // Both sheets sit outside any `current != null` branch: they own an exit animation, and a
    // row that disappears (deleted while the sheet is closing) must not tear the dialog out
    // from under that animation.
    TaskEditorSheet(
        visible = editorOpen,
        initial = editorTask,
        onDismiss = { editorOpen = false },
        onSave = { draft ->
            val target = editorTask
            if (target != null) {
                scope.launch {
                    repo.update(
                        target.copy(
                            title = draft.title,
                            notes = draft.notes,
                            dueAt = draft.dueAt,
                            allDay = draft.allDay,
                            importance = draft.importance,
                            reminderAt = draft.reminderAt,
                            rrule = draft.rrule,
                        ),
                    )
                    // The deadline or the lead time may have moved, so the alarm is rebuilt
                    // from the row that was just written rather than from the editor's draft.
                    reminders.reschedule(target.id)
                }
            }
            editorOpen = false
        },
        // The row reference is dropped only after the sheet has left, so the card keeps
        // rendering what was being edited for as long as it is on screen.
        onExited = { editorTask = null },
    )

    LwqDialogSheet(
        visible = deleteOpen && deleteTask != null,
        onDismiss = { deleteOpen = false },
        position = LwqSheetPosition.Center,
        onExited = { deleteTask = null },
    ) {
        val target = deleteTask
        if (target != null) {
            LwqText("删除这条待办？", fontSize = 17.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(8.dp))
            LwqText(
                text = "删除后不会立刻从数据库消失，而是标记为删除，等同步完成后再清理。",
                fontSize = 13.sp,
                color = tokens.colors.textSecondary,
            )
            Spacer(Modifier.height(18.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
            ) {
                LwqButton(onClick = { deleteOpen = false }, label = "取消")
                LwqButton(
                    onClick = {
                        deleteOpen = false
                        scope.launch {
                            repo.delete(target.id)
                            // Nothing to wake the user for once the row is a tombstone.
                            reminders.cancel(target.id)
                            (onDeleted ?: onBack)?.invoke()
                        }
                    },
                    label = "删除",
                )
            }
        }
    }
}

@Composable
private fun DetailMeta(task: Task) {
    val tokens = LocalLwqTokens.current
    val due = task.dueLabel()
    val bucket = task.dueBucket()
    val zone = remember { ZoneId.systemDefault() }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (due.isNotEmpty()) {
            MetaRow(
                label = "截止",
                value = due,
                valueColor = when (bucket) {
                    DueBucket.Overdue -> tokens.colors.danger
                    DueBucket.Today -> tokens.colors.primary
                    else -> tokens.colors.textPrimary
                },
            )
        }
        // 提醒 and 重复 read the stored columns directly: a value the user set in the editor has
        // to be checkable here, otherwise "saved" and "silently dropped" look the same. Both
        // rows stay absent when nothing is stored, so "no reminder" is not a permanent label.
        if (task.reminderAt != null) {
            MetaRow(
                label = "提醒",
                value = reminderLabel(task.reminderAt, task.dueAt, zone),
                valueColor = tokens.colors.textPrimary,
            )
        }
        rruleLabel(task.rrule)?.let { rule ->
            MetaRow(label = "重复", value = rule, valueColor = tokens.colors.textPrimary)
        }
        if (task.importance != Importance.None) {
            MetaRow(
                label = "重要度",
                value = when (task.importance) {
                    Importance.Low -> "低"
                    Importance.Medium -> "中"
                    Importance.High -> "高"
                    Importance.None -> "无"
                },
                valueColor = tokens.colors.textPrimary,
            )
        }
        if (task.isDone) {
            MetaRow(label = "状态", value = "已完成", valueColor = tokens.colors.textPrimary)
        }
    }
}

@Composable
private fun MetaRow(label: String, value: String, valueColor: androidx.compose.ui.graphics.Color) {
    val tokens = LocalLwqTokens.current
    Row(Modifier.fillMaxWidth()) {
        Box(Modifier.width(64.dp)) {
            LwqText(label, fontSize = 13.sp, color = tokens.colors.textSecondary)
        }
        LwqText(value, fontSize = 13.sp, color = valueColor)
    }
}
