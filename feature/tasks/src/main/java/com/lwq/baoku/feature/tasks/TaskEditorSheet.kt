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
import com.lwq.baoku.core.designsystem.components.LwqMonthGrid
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

/**
 * Quick date presets. They set [dueDate] like any other pick — they are shortcuts, not a
 * closed vocabulary.
 */
private enum class DueQuick(val days: Long) { Today(0), Tomorrow(1), DayAfter(2) }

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

    val initialDue = remember(initial, defaultDueToday, today) {
        when {
            // Editing keeps the real date, however far out it is. The old chip vocabulary
            // forced anything past 后天 to display as 今天, which showed the wrong day and
            // silently rewrote it on save.
            initial != null -> initial.dueAt?.atZone(zone)?.toLocalDate()
            defaultDueToday -> today
            else -> null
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
    var dueDate by remember(initial) { mutableStateOf(initialDue) }
    var hour by remember(initial) { mutableStateOf(initialHour) }
    var pickerOpen by remember(initial) { mutableStateOf(false) }

    // 无截止 · 今天 · 明天 · 后天 ·（若选中的是更远的日期）它自己。
    // The extra chip is read-only in effect — it exists so the interface can state the truth
    // about a date the presets cannot name.
    val quickDates = remember(today) { DueQuick.entries.map { today.plusDays(it.days) } }
    val extraDate = dueDate?.takeIf { it !in quickDates }
    val dueLabels = buildList {
        add("无截止")
        quickDates.forEach { add(shortDateLabel(it, today)) }
        if (extraDate != null) add(shortDateLabel(extraDate, today))
    }
    val dueIndex = when {
        dueDate == null -> 0
        extraDate != null -> quickDates.size + 1
        else -> quickDates.indexOf(dueDate) + 1
    }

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
                                dueAt = resolveDue(dueDate, hour, zone),
                                allDay = hour == null || dueDate == null,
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
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            LwqText("截止", fontSize = 12.sp, color = tokens.colors.textSecondary)
            Spacer(Modifier.weight(1f))
            LwqText(
                text = dueSummary(dueDate, hour),
                fontSize = 12.sp,
                color = if (dueDate == null) tokens.colors.textSecondary else tokens.colors.primary,
            )
        }
        Spacer(Modifier.height(8.dp))
        LwqChips(
            labels = dueLabels,
            selectedIndex = dueIndex,
            onSelect = { index ->
                dueDate = when (index) {
                    0 -> null
                    in 1..quickDates.size -> quickDates[index - 1]
                    else -> extraDate
                }
            },
        )
        Spacer(Modifier.height(10.dp))
        LwqButton(
            onClick = { pickerOpen = !pickerOpen },
            label = if (pickerOpen) "收起日历" else "选择日期",
        )
        if (pickerOpen) {
            Spacer(Modifier.height(10.dp))
            LwqMonthGrid(
                selected = dueDate,
                onSelect = { date ->
                    dueDate = date
                    pickerOpen = false
                },
            )
        }

        if (dueDate != null) {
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

private fun resolveDue(date: LocalDate?, hour: Int?, zone: ZoneId): Instant? {
    if (date == null) return null
    // All-day tasks are anchored at midnight; a timed one keeps the chosen hour. Both are
    // stored as instants so the DAO can range-query without knowing about zones.
    return if (hour == null) {
        date.atStartOfDay(zone).toInstant()
    } else {
        date.atTime(hour, 0).atZone(zone).toInstant()
    }
}

/** 今天 / 明天 / 后天 when the date is one of them, otherwise the literal month and day. */
private fun shortDateLabel(date: LocalDate, today: LocalDate): String = when (date) {
    today -> "今天"
    today.plusDays(1) -> "明天"
    today.plusDays(2) -> "后天"
    else -> "%d月%d日".format(date.monthValue, date.dayOfMonth)
}

/** The resolved due date as one line above the chips, so a far-off date is never a mystery. */
private fun dueSummary(date: LocalDate?, hour: Int?): String = when {
    date == null -> "无"
    hour == null -> "%d月%d日 · 全天".format(date.monthValue, date.dayOfMonth)
    else -> "%d月%d日 %02d:00".format(date.monthValue, date.dayOfMonth, hour)
}
