package com.lwq.baoku.feature.calendar

import com.lwq.baoku.core.data.model.Importance
import com.lwq.baoku.core.data.model.Task
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * The month grid's two kinds of dot, as pure state.
 *
 * The month query now returns finished rows too, so "how many dots" is no longer one number per
 * day. Two things have to hold for the grid to stay readable and for the write path to stay
 * honest:
 * 1. [dayMarks] splits a day's rows into open and finished counts, and drops rows with no due date
 *    (they cannot be placed on the grid at all);
 * 2. [openOnly] is what the system-calendar write path feeds on, so a finished task is not written
 *    back into the calendar.
 */
class CalendarDayMarkContractTest {

    private val zone: ZoneId = ZoneId.systemDefault()

    @Test
    fun dayMarksSplitOneDayIntoOpenAndFinished() {
        val day = LocalDate.of(2026, 11, 28)
        val tasks = listOf(
            task(id = 1, date = day),
            task(id = 2, date = day),
            task(id = 3, date = day, done = true),
        )

        val marks = tasks.dayMarks(zone)

        assertEquals(1, marks.size)
        assertEquals(DayMark(open = 2, done = 1), marks[day])
    }

    @Test
    fun aDayWhoseWorkIsAllFinishedKeepsItsMark() {
        val day = LocalDate.of(2026, 11, 28)
        val tasks = listOf(
            task(id = 1, date = day, done = true),
            task(id = 2, date = day, done = true),
        )

        assertEquals(DayMark(open = 0, done = 2), tasks.dayMarks(zone)[day])
    }

    @Test
    fun dayMarksKeepDaysApart() {
        val day = LocalDate.of(2026, 11, 28)
        val tasks = listOf(
            task(id = 1, date = day),
            task(id = 2, date = day.plusDays(1), done = true),
        )

        val marks = tasks.dayMarks(zone)

        assertEquals(DayMark(open = 1, done = 0), marks[day])
        assertEquals(DayMark(open = 0, done = 1), marks[day.plusDays(1)])
    }

    @Test
    fun tasksWithoutADueDateAreNotOnTheGrid() {
        val day = LocalDate.of(2026, 11, 28)
        val tasks = listOf(
            task(id = 1, date = day),
            task(id = 2, date = null),
            task(id = 3, date = null, done = true),
        )

        val marks = tasks.dayMarks(zone)

        assertEquals(setOf(day), marks.keys)
        assertEquals(DayMark(open = 1, done = 0), marks[day])
    }

    @Test
    fun openOnlyDropsFinishedRows() {
        val day = LocalDate.of(2026, 11, 28)
        val tasks = listOf(
            task(id = 1, date = day),
            task(id = 2, date = day, done = true),
            task(id = 3, date = day.plusDays(1)),
            // Undated but open: still something to write, the sync path skips it separately.
            task(id = 4, date = null),
        )

        assertEquals(listOf(1L, 3L, 4L), tasks.openOnly().map { it.id })
        assertTrue(tasks.openOnly().none { it.isDone })
    }

    @Test
    fun openOnlyOfAnEmptyMonthIsEmpty() {
        assertTrue(emptyList<Task>().openOnly().isEmpty())
        assertTrue(emptyList<Task>().dayMarks(zone).isEmpty())
    }

    private fun task(id: Long, date: LocalDate?, done: Boolean = false): Task = Task(
        id = id,
        title = "t$id",
        notes = "",
        dueAt = date?.atTime(9, 0)?.atZone(zone)?.toInstant(),
        allDay = false,
        importance = Importance.None,
        reminderAt = null,
        rrule = null,
        doneAt = if (done) Instant.ofEpochMilli(1_700_000_000_000L) else null,
        sortOrder = id,
        createdAt = Instant.EPOCH,
        updatedAt = Instant.EPOCH,
    )
}
