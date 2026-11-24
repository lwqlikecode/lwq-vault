package com.lwq.baoku.core.data

import com.lwq.baoku.core.database.TaskEntity
import com.lwq.baoku.core.data.model.DueBucket
import com.lwq.baoku.core.data.model.Importance
import com.lwq.baoku.core.data.model.Task
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Entity <-> domain mapping, kept in one place so no screen needs a Room type. */
fun TaskEntity.toDomain(): Task = Task(
    id = id,
    title = title,
    notes = notes,
    dueAt = dueAt?.let(Instant::ofEpochMilli),
    allDay = allDay,
    importance = Importance.fromLevel(importance),
    reminderAt = reminderAt?.let(Instant::ofEpochMilli),
    rrule = rrule,
    doneAt = doneAt?.let(Instant::ofEpochMilli),
    sortOrder = sortOrder,
    createdAt = Instant.ofEpochMilli(createdAt),
    updatedAt = Instant.ofEpochMilli(updatedAt),
)

/**
 * Which day-bucket a task falls in, computed against a zone so a task due at
 * 00:30 belongs to the same day the user sees in the list.
 */
fun Task.dueBucket(now: Instant = Instant.now(), zone: ZoneId = ZoneId.systemDefault()): DueBucket {
    val due = dueAt ?: return DueBucket.None
    if (isDone) return DueBucket.None
    val dueDay = due.atZone(zone).toLocalDate()
    val today = now.atZone(zone).toLocalDate()
    return when {
        dueDay.isBefore(today) -> DueBucket.Overdue
        dueDay == today -> DueBucket.Today
        else -> DueBucket.Upcoming
    }
}

/** Human-readable due label: 今天 / 明天 / 周三 / 3月14日, empty when no due date. */
fun Task.dueLabel(now: Instant = Instant.now(), zone: ZoneId = ZoneId.systemDefault()): String {
    val due = dueAt ?: return ""
    val dueDay = due.atZone(zone).toLocalDate()
    val today: LocalDate = now.atZone(zone).toLocalDate()
    val days = java.time.temporal.ChronoUnit.DAYS.between(today, dueDay)
    val dayPart = when {
        days == 0L -> "今天"
        days == 1L -> "明天"
        days == -1L -> "昨天"
        days > 1 && days < 7 -> "${days}天后"
        days < -1 && days > -7 -> "逾期 ${-days} 天"
        else -> "${dueDay.monthValue}月${dueDay.dayOfMonth}日"
    }
    // All-day tasks carry no meaningful clock time; showing 00:00 would be a lie.
    if (allDay) return dayPart
    val time = due.atZone(zone).toLocalTime()
    return "%s %02d:%02d".format(dayPart, time.hour, time.minute)
}
