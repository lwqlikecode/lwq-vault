package com.lwq.baoku.feature.calendar

import com.lwq.baoku.core.data.model.Importance
import com.lwq.baoku.core.data.model.Task
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

/**
 * The day view's month contract, as pure state.
 *
 * The bug this guards: [CalendarMonthStore] is process-level, so after a process restart it is
 * back at "now" while the restored route can still be a day in some other month. A day view that
 * reads its month from the store then queries the wrong month and lists nothing.
 *
 * Two rules, both testable without Compose and without Android:
 * 1. a day view queries the month of its **route date** — [dayViewMonth];
 * 2. entering a day view **aligns** the shared month to that date — [CalendarMonthStore.alignTo],
 *    so pressing back lands on a month grid that agrees with the day that was just open.
 */
class CalendarDayMonthContractTest {

    @Test
    fun dayViewQueriesTheMonthOfItsRouteDate() {
        assertEquals(YearMonth.of(2026, 11), dayViewMonth(LocalDate.of(2026, 11, 28)))
        assertEquals(YearMonth.of(2025, 2), dayViewMonth(LocalDate.of(2025, 2, 1)))
        assertEquals(YearMonth.of(2024, 12), dayViewMonth(LocalDate.of(2024, 12, 31)))
    }

    @Test
    fun aligningTheSharedMonthReplacesTheRestoredMonth() {
        CalendarMonthStore.alignTo(YearMonth.of(2020, 3))
        val date = LocalDate.of(2026, 11, 28)

        CalendarMonthStore.alignTo(dayViewMonth(date))

        assertEquals(YearMonth.of(2026, 11), CalendarMonthStore.month.value)
    }

    @Test
    fun aligningTwiceKeepsTheSameMonth() {
        val date = LocalDate.of(2026, 11, 28)
        CalendarMonthStore.alignTo(dayViewMonth(date))
        val once = CalendarMonthStore.month.value

        CalendarMonthStore.alignTo(dayViewMonth(date))

        assertEquals(once, CalendarMonthStore.month.value)
    }

    @Test
    fun dayMonthSourceIsPinnedToTheDateNotToTheStore() {
        CalendarMonthStore.alignTo(YearMonth.of(2020, 3))
        val date = LocalDate.of(2026, 11, 28)
        val source = pinnedMonth(dayViewMonth(date))

        // Some other entry point (the other door, or the month grid) moves the shared month.
        CalendarMonthStore.shift(-2)

        assertEquals(YearMonth.of(2026, 11), source.value)
        assertNotEquals(CalendarMonthStore.month.value, source.value)
    }

    @Test
    fun dayRowsComeFromTheDateAlignedMonthList() {
        val date = LocalDate.of(2026, 11, 28)
        val tasks = listOf(
            task(id = 1, date = date),
            task(id = 2, date = date.plusDays(1)),
            task(id = 3, date = date.minusMonths(1)),
        )

        val dayRows = tasks.dueOn(date, ZoneId.systemDefault())

        assertEquals(listOf(1L), dayRows.map { it.id })
        assertTrue(dayRows.all { it.dueDate(ZoneId.systemDefault()) == date })
    }

    private fun task(id: Long, date: LocalDate): Task = Task(
        id = id,
        title = "t$id",
        notes = "",
        dueAt = date.atTime(9, 0).atZone(ZoneId.systemDefault()).toInstant(),
        allDay = false,
        importance = Importance.None,
        reminderAt = null,
        rrule = null,
        doneAt = null,
        sortOrder = id,
        createdAt = Instant.EPOCH,
        updatedAt = Instant.EPOCH,
    )
}
