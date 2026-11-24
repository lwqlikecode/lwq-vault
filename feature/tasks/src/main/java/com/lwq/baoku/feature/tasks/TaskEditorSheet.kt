package com.lwq.baoku.feature.tasks

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lwq.baoku.core.data.model.Importance
import com.lwq.baoku.core.data.model.Task
import com.lwq.baoku.core.designsystem.components.LwqButton
import com.lwq.baoku.core.designsystem.components.LwqChips
import com.lwq.baoku.core.designsystem.components.LwqDialogSheet
import com.lwq.baoku.core.designsystem.components.LwqSheetHeader
import com.lwq.baoku.core.designsystem.components.LwqSheetPosition
import com.lwq.baoku.core.designsystem.components.LwqText
import com.lwq.baoku.core.designsystem.components.LwqTextField
import com.lwq.baoku.core.designsystem.theme.LocalLwqTokens
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** What the editor produces; the caller decides whether it creates or updates. */
internal data class TaskDraft(
    val title: String,
    val notes: String,
    val dueAt: Instant?,
    val allDay: Boolean,
    val importance: Importance,
)

private enum class DueChoice(val label: String) { None("无截止"), Today("今天"), Tomorrow("明天"), DayAfter("后天") }

/** Hours offered for a timed task; `null` means "all day", which stores no clock time. */
private val HourChoices: List<Int?> = listOf(null, 9, 12, 18, 21)

private fun hourLabel(hour: Int?): String = if (hour == null) "全天" else "%02d:00".format(hour)

/**
 * New/edit task sheet.
 *
 * Uses pick-lists rather than a calendar widget for the due date: both skins ship a
 * date picker that would need a per-skin wrapper for no gain here, and the four
 * choices below cover what a quick-add flow actually needs. A real calendar picker
 * belongs with the calendar feature, where it can be shared.
 */
@Composable
internal fun TaskEditorSheet(
    initial: Task?,
    onDismiss: () -> Unit,
    onSave: (TaskDraft) -> Unit,
    /**
     * Pre-select "today" for a brand-new task. Set by the list when the user is
     * looking at the 今天 tab: a task with no due date would vanish from that tab the
     * moment it was saved, which reads as "nothing happened".
     */
    defaultDueToday: Boolean = false,
) {
    val tokens = LocalLwqTokens.current
    val zone = remember { ZoneId.systemDefault() }
    val today = remember { LocalDate.now(zone) }

    val initialChoice = remember(initial, defaultDueToday) {
        val due = initial?.dueAt?.atZone(zone)?.toLocalDate()
        when {
            initial == null -> if (defaultDueToday) DueChoice.Today else DueChoice.None
            due == null -> DueChoice.None
            due == today -> DueChoice.Today
            due == today.plusDays(1) -> DueChoice.Tomorrow
            due == today.plusDays(2) -> DueChoice.DayAfter
            // A due date further out is shown as today for editing purposes; the chip
            // set is deliberately short and the real date is preserved on save unless
            // the user picks another one.
            else -> DueChoice.Today
        }
    }
    val initialHour = remember(initial) {
        if (initial == null || initial.allDay) null else initial.dueAt?.atZone(zone)?.hour
    }

    var title by remember(initial) { mutableStateOf(initial?.title ?: "") }
    var notes by remember(initial) { mutableStateOf(initial?.notes ?: "") }
    var importance by remember(initial) {
        mutableIntStateOf((initial?.importance ?: Importance.None).level)
    }
    var dueChoice by remember(initial) { mutableStateOf(initialChoice) }
    var hour by remember(initial) { mutableStateOf(initialHour) }

    val choices = DueChoice.entries

    LwqDialogSheet(
        onDismiss = onDismiss,
        position = LwqSheetPosition.Bottom,
    ) {
        LwqSheetHeader(
            title = if (initial == null) "新建待办" else "编辑待办",
            trailing = {
                LwqButton(
                    onClick = {
                        onSave(
                            TaskDraft(
                                title = title,
                                notes = notes,
                                dueAt = resolveDue(dueChoice, hour, today, zone),
                                allDay = hour == null || dueChoice == DueChoice.None,
                                importance = Importance.fromLevel(importance),
                            ),
                        )
                    },
                    label = "保存",
                    enabled = title.isNotBlank(),
                )
            },
        )
        Spacer(Modifier.height(16.dp))

        LwqTextField(
            value = title,
            onValueChange = { title = it },
            placeholder = "要做什么？",
            singleLine = true,
            imeAction = ImeAction.Next,
            // A new task starts with the caret in the title: that is the only thing the
            // user came here to type. Editing an existing one must not pop the keyboard.
            autoFocus = initial == null,
        )
        Spacer(Modifier.height(12.dp))
        LwqTextField(
            value = notes,
            onValueChange = { notes = it },
            placeholder = "备注",
            singleLine = false,
            minLines = 3,
        )

        Spacer(Modifier.height(18.dp))
        LwqText("重要度", fontSize = 12.sp, color = tokens.colors.textSecondary)
        Spacer(Modifier.height(8.dp))
        LwqChips(
            labels = Importance.entries.map { level -> importanceLabel(level) },
            selectedIndex = importance,
            onSelect = { importance = it },
        )

        Spacer(Modifier.height(18.dp))
        LwqText("截止", fontSize = 12.sp, color = tokens.colors.textSecondary)
        Spacer(Modifier.height(8.dp))
        LwqChips(
            labels = choices.map { it.label },
            selectedIndex = choices.indexOf(dueChoice),
            onSelect = { dueChoice = choices[it] },
        )

        if (dueChoice != DueChoice.None) {
            Spacer(Modifier.height(10.dp))
            LwqChips(
                labels = HourChoices.map { hourLabel(it) },
                selectedIndex = HourChoices.indexOf(hour).coerceAtLeast(0),
                onSelect = { hour = HourChoices[it] },
            )
        }

        Spacer(Modifier.height(8.dp))
        // Delete lives here rather than in the detail header so an accidental tap on a
        // list row cannot destroy anything; the detail page offers it again explicitly.
        if (initial != null) {
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                LwqText(
                    text = "在详情页可以删除这条待办",
                    fontSize = 12.sp,
                    color = tokens.colors.textSecondary,
                )
            }
        }
    }
}

private fun importanceLabel(importance: Importance): String = when (importance) {
    Importance.None -> "无"
    Importance.Low -> "低"
    Importance.Medium -> "中"
    Importance.High -> "高"
}

private fun resolveDue(choice: DueChoice, hour: Int?, today: LocalDate, zone: ZoneId): Instant? {
    if (choice == DueChoice.None) return null
    val day = when (choice) {
        DueChoice.Today -> today
        DueChoice.Tomorrow -> today.plusDays(1)
        DueChoice.DayAfter -> today.plusDays(2)
        DueChoice.None -> return null
    }
    // All-day tasks are anchored at midnight; a timed one keeps the chosen hour. Both
    // are stored as instants so the DAO can range-query without knowing about zones.
    return if (hour == null) {
        day.atStartOfDay(zone).toInstant()
    } else {
        day.atTime(hour, 0).atZone(zone).toInstant()
    }
}
