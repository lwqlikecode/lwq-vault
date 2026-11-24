package com.lwq.baoku.core.data.model

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** How much a task matters. Stored as an Int in the DB so it stays sortable. */
enum class Importance(val level: Int) {
    None(0),
    Low(1),
    Medium(2),
    High(3),
    ;

    companion object {
        fun fromLevel(level: Int): Importance =
            entries.firstOrNull { it.level == level } ?: None
    }
}

/**
 * A task as the UI sees it.
 *
 * Separate from `TaskEntity` so screens never hold a Room type: the entity is free
 * to grow sync columns, and this stays the shape the list and detail screens want.
 */
data class Task(
    val id: Long,
    val title: String,
    val notes: String,
    val dueAt: Instant?,
    val allDay: Boolean,
    val importance: Importance,
    val reminderAt: Instant?,
    val rrule: String?,
    val doneAt: Instant?,
    val sortOrder: Long,
    val createdAt: Instant,
    val updatedAt: Instant,
) {
    val isDone: Boolean get() = doneAt != null

    /**
     * Due date in the device zone. Kept here rather than in the UI so every screen
     * agrees on which day a task belongs to.
     */
    fun dueDate(zone: ZoneId = ZoneId.systemDefault()): LocalDate? =
        dueAt?.atZone(zone)?.toLocalDate()
}

/**
 * The five list tabs. Deliberately not a free-form query object: each one has a
 * fixed meaning and its own DAO call, so "why is this task missing" is answerable
 * by reading one enum entry instead of guessing at a predicate.
 */
enum class TaskFilter(val label: String) {
    Today("今天"),
    Scheduled("计划"),
    All("全部"),
    Important("重要"),
    Completed("已完成"),
}

/** Where a task sits relative to today, used for the overdue/today colour cue. */
enum class DueBucket { None, Overdue, Today, Upcoming }
