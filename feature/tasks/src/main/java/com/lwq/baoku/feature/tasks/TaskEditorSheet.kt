package com.lwq.baoku.feature.tasks

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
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
import com.lwq.baoku.core.reminder.RecurrenceEngine
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.Locale

/** What the editor produces; the caller decides whether it creates or updates. */
internal data class TaskDraft(
    val title: String,
    val notes: String,
    val dueAt: Instant?,
    val allDay: Boolean,
    val importance: Importance,
    val reminderAt: Instant?,
    val rrule: String?,
)

/**
 * Quick date presets. They set [dueDate] like any other pick — they are shortcuts, not a
 * closed vocabulary.
 */
private enum class DueQuick(val days: Long) { Today(0), Tomorrow(1), DayAfter(2) }

/**
 * Times offered for a timed task; `null` means "all day", which stores no clock time.
 *
 * A task whose stored time is not in this list (10:37, or 10:00) keeps that time as one
 * extra chip instead of being rounded to a neighbour — see [timeOptions].
 */
private val TimeChoices: List<LocalTime?> = listOf(
    null,
    LocalTime.of(9, 0),
    LocalTime.of(12, 0),
    LocalTime.of(18, 0),
    LocalTime.of(21, 0),
)

private fun timeLabel(time: LocalTime?): String =
    if (time == null) "全天" else "%02d:%02d".format(time.hour, time.minute)

/**
 * A reminder as the editor holds it, before it becomes an instant.
 *
 * The distinction matters for the "follow the due date" rule: a [Lead] is a statement about the
 * *relationship* to the deadline (one hour before it), so moving the deadline must move the
 * reminder with it — whatever that distance is, preset or not, before the deadline or after it.
 * A [Fixed] value is an instant with nothing left to measure it against: a row stored without a
 * due date, or a lead frozen at the instant it resolved to when the user cleared the deadline.
 * It must survive an "open and save" untouched.
 */
private sealed interface ReminderChoice {
    data object None : ReminderChoice
    data class Lead(val offset: Duration) : ReminderChoice
    data class Fixed(val at: Instant) : ReminderChoice
}

/**
 * The preset lead times, in the order they are shown.
 *
 * Labels come from [leadLabel] rather than being spelled out here, so the same distance reads
 * identically in the chips and on the detail page.
 */
private val ReminderLeads: List<Duration> = listOf(
    Duration.ZERO,
    Duration.ofMinutes(5),
    Duration.ofMinutes(15),
    Duration.ofHours(1),
    Duration.ofDays(1),
)

/**
 * The instant to store for this choice, or `null` when nothing should be stored.
 *
 * A [ReminderChoice.Lead] only ever exists alongside a deadline: [initialReminder] builds one
 * only from a stored pair that has a due instant, the preset chips are offered only while there
 * is one, and clearing the deadline freezes the lead into a [ReminderChoice.Fixed] first. That
 * invariant is why the `null` in `dueAt?.minus` cannot be reached — a lead never quietly turns
 * into "no reminder" on save.
 */
private fun ReminderChoice.resolve(dueAt: Instant?): Instant? = when (this) {
    ReminderChoice.None -> null
    is ReminderChoice.Lead -> dueAt?.minus(offset)
    is ReminderChoice.Fixed -> at
}

/**
 * Reads the stored pair back into a choice.
 *
 * Any stored reminder that has a deadline is restored as the distance to that deadline — not
 * only the presets. A row holding "提前7分钟" or a reminder that sits past its due instant is
 * still a relationship to the deadline, and treating it as a fixed instant would break the one
 * guarantee this control makes: move the deadline, keep the lead. The round trip is exact
 * (`dueAt.minus(between) == reminderAt`), so opening and saving an untouched task stores the
 * same instant it started with.
 */
private fun initialReminder(task: Task?): ReminderChoice {
    val at = task?.reminderAt ?: return ReminderChoice.None
    val due = task.dueAt ?: return ReminderChoice.Fixed(at)
    return ReminderChoice.Lead(Duration.between(at, due))
}

/** One recurrence preset; `null` is "no rule at all". */
private data class RrulePreset(val label: String, val value: String?)

private val RrulePresets: List<RrulePreset> = listOf(
    RrulePreset("不重复", null),
    RrulePreset("每天", "FREQ=DAILY"),
    RrulePreset("每周", "FREQ=WEEKLY"),
    RrulePreset("每月", "FREQ=MONTHLY"),
)

/**
 * A rule folded to a comparable shape: no `RRULE:` prefix, upper case, no surrounding space.
 *
 * Only used to decide which chip is lit; the stored text is never rewritten from this.
 */
private fun normalizeRule(raw: String?): String? = ruleBody(raw)?.uppercase(Locale.ROOT)

/** Whether [raw] is one of the four preset rules the chips can express. */
private fun isPresetRule(raw: String): Boolean {
    val normalized = normalizeRule(raw) ?: return false
    return RrulePresets.any { preset -> normalizeRule(preset.value) == normalized }
}

/**
 * Validates a rule against its own start instant before it is allowed to be saved.
 *
 * [RecurrenceEngine.nextAfter] is the same evaluator the completion path uses, so a rule that
 * passes here is one the app can actually advance. A `null` answer means a legal rule that is
 * already exhausted (`COUNT=1`, or an `UNTIL` in the past) — that is not an error. Only a rule
 * the engine refuses to parse is reported, and a rule with no due instant is refused outright:
 * a recurrence that can never advance would leave the task impossible to finish.
 */
private fun validateRrule(rrule: String?, dueAt: Instant?, zone: ZoneId): String? {
    if (rrule == null) return null
    if (dueAt == null) return "重复需要截止日期"
    return try {
        RecurrenceEngine.nextAfter(rrule, start = dueAt, after = dueAt, zone = zone)
        null
    } catch (error: IllegalArgumentException) {
        // The engine's message names the offending key ("unsupported key: BYDAY"); that detail
        // is what tells the user what to retype, so it is kept inside a Chinese sentence.
        "重复规则无法保存：请检查 FREQ / INTERVAL / COUNT / UNTIL 的写法（${error.message ?: "格式不正确"}）"
    }
}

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
    visible: Boolean,
    initial: Task?,
    onDismiss: () -> Unit,
    onSave: (TaskDraft) -> Unit,
    /**
     * Pre-select "today" for a brand-new task. Set by the list when the user is
     * looking at the 今天 tab: a task with no due date would vanish from that tab the
     * moment it was saved, which reads as "nothing happened".
     */
    defaultDueToday: Boolean = false,
    onExited: () -> Unit = {},
) {
    // One session = one open, from mount to a finished exit. The whole draft lives under
    // key(session), so the two cases stay distinct:
    // - reopened mid-exit: no onExited fired, session unchanged, the draft is still there;
    // - closed and opened again: new session, fields seeded from `initial` again, so a
    //   cancelled 新建 does not come back to life as the prefilled title of the next one.
    var session by remember { mutableIntStateOf(0) }
    key(session) {
        TaskEditorSheetSession(
            visible = visible,
            initial = initial,
            onDismiss = onDismiss,
            onSave = onSave,
            defaultDueToday = defaultDueToday,
            onExited = {
                session += 1
                onExited()
            },
        )
    }
}

@Composable
private fun TaskEditorSheetSession(
    visible: Boolean,
    initial: Task?,
    onDismiss: () -> Unit,
    onSave: (TaskDraft) -> Unit,
    defaultDueToday: Boolean,
    onExited: () -> Unit,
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
    // Minute-accurate on purpose. Keeping only the hour made "open and save" a silent
    // edit: 10:37 came back as 10:00. Seconds are dropped because no control in this
    // sheet can express them and every write here lands on a whole minute anyway.
    val initialTime = remember(initial) {
        if (initial == null || initial.allDay) {
            null
        } else {
            initial.dueAt?.atZone(zone)?.toLocalTime()?.let { LocalTime.of(it.hour, it.minute) }
        }
    }

    var title by remember(initial) { mutableStateOf(initial?.title ?: "") }
    var notes by remember(initial) { mutableStateOf(initial?.notes ?: "") }
    var importance by remember(initial) {
        mutableIntStateOf((initial?.importance ?: Importance.None).level)
    }
    var dueDate by remember(initial) { mutableStateOf(initialDue) }
    var time by remember(initial) { mutableStateOf(initialTime) }
    var pickerOpen by remember(initial) { mutableStateOf(false) }

    // Reminder and recurrence are held as the user's intent, not as resolved instants: the
    // resolved values are derived from these plus the due date on every recomposition, which is
    // what makes a preset reminder follow a deadline that moves.
    var reminder by remember(initial) { mutableStateOf(initialReminder(initial)) }
    var rruleText by remember(initial) { mutableStateOf(initial?.rrule.orEmpty()) }
    var rruleEditing by remember(initial) {
        mutableStateOf(initial?.rrule?.let { !isPresetRule(it) } ?: false)
    }
    var saveError by remember(initial) { mutableStateOf<String?>(null) }

    val dueAt = resolveDue(dueDate, time, zone)
    val reminderAt = reminder.resolve(dueAt)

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

    /**
     * Clears or moves the deadline.
     *
     * A preset reminder is anchored to the deadline, so dropping the deadline would make it
     * unresolvable. It is frozen at the instant it currently resolves to instead of being
     * dropped: the field must never disappear because the user edited a neighbouring control.
     */
    val setDueDate: (LocalDate?) -> Unit = { newDate ->
        if (newDate == null && reminder is ReminderChoice.Lead) {
            reminderAt?.let { reminder = ReminderChoice.Fixed(it) }
        }
        dueDate = newDate
    }

    // 全天 · 预设时间（+ 当前值，若它不落在预设里）。The extra entry is what keeps a 10:37
    // task honest: the chip that is lit is the time the row actually holds, not 全天.
    // Inserted in time order rather than appended, so 10:37 sits between 09:00 and 12:00
    // and the selected chip is on screen without scrolling.
    val timeOptions: List<LocalTime?> = remember(time) {
        val presets = TimeChoices.filterNotNull()
        val current = time
        val ordered = if (current != null && current !in presets) {
            (presets + current).sorted()
        } else {
            presets
        }
        listOf(null) + ordered
    }

    // Preset reminders need a deadline to be measured against; without one only "不提醒" and a
    // frozen instant are offered. Every chip carries the choice it selects, so the lit chip and
    // the stored value can never describe two different reminders.
    val reminderOptions: List<Pair<String, ReminderChoice>> = buildList {
        add("不提醒" to ReminderChoice.None)
        if (dueAt != null) {
            ReminderLeads.forEach { lead -> add(leadLabel(lead) to ReminderChoice.Lead(lead)) }
        }
        // A frozen instant is only possible when there is no deadline left to measure against.
        val fixed = reminder as? ReminderChoice.Fixed
        if (fixed != null) {
            add(("自定义 " + instantLabel(fixed.at, zone)) to fixed)
        }
        // A stored lead the presets cannot name — "提前7分钟", or one that sits past the
        // deadline — gets its own chip. Without it the lit chip would fall back to "不提醒"
        // while a reminder is still armed.
        val lead = reminder as? ReminderChoice.Lead
        if (lead != null && lead.offset !in ReminderLeads) {
            add(leadLabel(lead.offset) to lead)
        }
    }
    val reminderIndex = reminderOptions.indexOfFirst { it.second == reminder }.coerceAtLeast(0)

    val presetRuleIndex = RrulePresets.indexOfFirst { preset ->
        normalizeRule(preset.value) == normalizeRule(rruleText)
    }
    val rruleLabels = RrulePresets.map { it.label } + "自定义"
    val rruleIndex = if (rruleEditing) RrulePresets.size else presetRuleIndex.takeIf { it >= 0 } ?: RrulePresets.size

    LwqDialogSheet(
        visible = visible,
        onDismiss = onDismiss,
        position = LwqSheetPosition.Bottom,
        onExited = onExited,
    ) {
        LwqSheetHeader(
            title = if (initial == null) "新建待办" else "编辑待办",
            trailing = {
                LwqButton(
                    onClick = {
                        val rule = rruleText.trim().ifBlank { null }
                        val problem = validateRrule(rule, dueAt, zone)
                        if (problem != null) {
                            // Stay open, keep every field: the user has to be able to see and
                            // fix the rule they typed instead of losing it to a dismissal.
                            saveError = problem
                        } else {
                            saveError = null
                            onSave(
                                TaskDraft(
                                    title = title,
                                    notes = notes,
                                    dueAt = dueAt,
                                    allDay = time == null || dueDate == null,
                                    importance = Importance.fromLevel(importance),
                                    reminderAt = reminderAt,
                                    rrule = rule,
                                ),
                            )
                        }
                    },
                    label = "保存",
                    enabled = title.isNotBlank(),
                )
            },
        )
        Spacer(Modifier.height(16.dp))

        if (saveError != null) {
            LwqText(saveError.orEmpty(), fontSize = 12.sp, color = tokens.colors.danger)
            Spacer(Modifier.height(10.dp))
        }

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
                text = dueSummary(dueDate, time),
                fontSize = 12.sp,
                color = if (dueDate == null) tokens.colors.textSecondary else tokens.colors.primary,
            )
        }
        Spacer(Modifier.height(8.dp))
        LwqChips(
            labels = dueLabels,
            selectedIndex = dueIndex,
            onSelect = { index ->
                setDueDate(
                    when (index) {
                        0 -> null
                        in 1..quickDates.size -> quickDates[index - 1]
                        else -> extraDate
                    },
                )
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
                    setDueDate(date)
                    pickerOpen = false
                },
            )
        }

        if (dueDate != null) {
            Spacer(Modifier.height(10.dp))
            LwqChips(
                labels = timeOptions.map { timeLabel(it) },
                // timeOptions always contains the current value, so this never falls to -1.
                selectedIndex = timeOptions.indexOf(time),
                onSelect = { index -> time = timeOptions[index] },
            )
        }

        Spacer(Modifier.height(18.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            LwqText("提醒", fontSize = 12.sp, color = tokens.colors.textSecondary)
            Spacer(Modifier.weight(1f))
            LwqText(
                text = reminderLabel(reminderAt, dueAt, zone),
                fontSize = 12.sp,
                color = if (reminderAt == null) tokens.colors.textSecondary else tokens.colors.primary,
            )
        }
        Spacer(Modifier.height(8.dp))
        LwqChips(
            labels = reminderOptions.map { it.first },
            selectedIndex = reminderIndex,
            // The chip carries the choice, so selecting the lit one is a no-op rather than a
            // rewrite, and selecting "不提醒" is the only way to clear a reminder.
            onSelect = { index -> reminder = reminderOptions[index].second },
        )
        if (dueAt == null) {
            Spacer(Modifier.height(8.dp))
            LwqText(
                text = if (reminder is ReminderChoice.Fixed) {
                    "这条提醒没有截止日期，会按上面的时刻提醒；选「不提醒」可清除"
                } else {
                    "先设置截止日期，才能用提前提醒"
                },
                fontSize = 12.sp,
                color = tokens.colors.textSecondary,
            )
        }

        Spacer(Modifier.height(18.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            LwqText("重复", fontSize = 12.sp, color = tokens.colors.textSecondary)
            Spacer(Modifier.weight(1f))
            LwqText(
                text = rruleLabel(rruleText) ?: "无",
                fontSize = 12.sp,
                color = if (rruleText.isBlank()) tokens.colors.textSecondary else tokens.colors.primary,
            )
        }
        Spacer(Modifier.height(8.dp))
        if (dueAt == null) {
            // A recurrence with no deadline is a rule that can never advance, so it is not
            // offered at all; a rule that already exists is shown and can be cleared.
            LwqText("重复需要截止日期", fontSize = 12.sp, color = tokens.colors.textSecondary)
            if (rruleText.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                LwqText(
                    text = "现有规则 " + rruleText.trim(),
                    fontSize = 12.sp,
                    color = tokens.colors.textSecondary,
                )
                Spacer(Modifier.height(8.dp))
                LwqButton(
                    onClick = {
                        rruleText = ""
                        rruleEditing = false
                        saveError = null
                    },
                    label = "清除重复",
                )
            }
        } else {
            LwqChips(
                labels = rruleLabels,
                selectedIndex = rruleIndex,
                onSelect = { index ->
                    if (index in RrulePresets.indices) {
                        // Choosing a preset over a custom rule is an explicit user action, so it
                        // is allowed to replace the text.
                        rruleText = RrulePresets[index].value.orEmpty()
                        rruleEditing = false
                    } else {
                        rruleEditing = true
                    }
                    saveError = null
                },
            )
            if (rruleEditing) {
                Spacer(Modifier.height(10.dp))
                LwqTextField(
                    value = rruleText,
                    onValueChange = {
                        rruleText = it
                        saveError = null
                    },
                    placeholder = "FREQ=DAILY;COUNT=5",
                    singleLine = true,
                    imeAction = ImeAction.Done,
                )
            }
        }

        Spacer(Modifier.height(14.dp))
        // The current pair in one line: it is what the acceptance checks read off the screen,
        // and it also tells the user exactly what "保存" is about to store.
        LwqText(
            text = "摘要 提醒 " + reminderLabel(reminderAt, dueAt, zone) +
                " · 重复 " + (rruleLabel(rruleText) ?: "无"),
            fontSize = 12.sp,
            color = tokens.colors.textSecondary,
        )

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

private fun resolveDue(date: LocalDate?, time: LocalTime?, zone: ZoneId): Instant? {
    if (date == null) return null
    // All-day tasks are anchored at midnight; a timed one keeps the time it was given,
    // minute included. Both are stored as instants so the DAO can range-query without
    // knowing about zones.
    return if (time == null) {
        date.atStartOfDay(zone).toInstant()
    } else {
        date.atTime(time).atZone(zone).toInstant()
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
private fun dueSummary(date: LocalDate?, time: LocalTime?): String = when {
    date == null -> "无"
    time == null -> "%d月%d日 · 全天".format(date.monthValue, date.dayOfMonth)
    else -> "%d月%d日 %02d:%02d".format(date.monthValue, date.dayOfMonth, time.hour, time.minute)
}
