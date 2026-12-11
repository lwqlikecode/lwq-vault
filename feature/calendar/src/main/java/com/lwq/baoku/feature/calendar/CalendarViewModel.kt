package com.lwq.baoku.feature.calendar

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.lwq.baoku.core.data.TaskRepository
import com.lwq.baoku.core.data.model.Task
import com.lwq.baoku.core.data.taskRepository
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

/**
 * State holder for both calendar views.
 *
 * Every destination builds its own instance, and each instance queries its own month source. Only
 * the tasks for the **currently shown month** are queried: the month grid follows the shared
 * [CalendarMonthStore], while a day view is pinned to its route date's month on construction
 * ([dayViewMonth]), so its very first query is already the right month — even after a process
 * restart has reset the store back to "now".
 *
 * "Currently shown month" is a [StateFlow] passed in rather than read from
 * [CalendarMonthStore] directly, for exactly that reason: the two views answer the question
 * differently, and taking it as a parameter is what lets a day view stop depending on the store.
 * The instances are separate: the grid and a day view share no list and no query, and their
 * contents are not guaranteed to agree.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class CalendarViewModel(
    private val repo: TaskRepository,
    month: StateFlow<YearMonth> = CalendarMonthStore.month,
) : ViewModel() {

    val month: StateFlow<YearMonth> = month

    val tasks: StateFlow<List<Task>> = month
        .flatMapLatest { repo.observeDueBetweenIncludingDone(startOf(it), startOf(it.plusMonths(1))) }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = emptyList(),
        )

    fun previousMonth() = CalendarMonthStore.shift(-1)

    fun nextMonth() = CalendarMonthStore.shift(1)

    fun today() = CalendarMonthStore.backToToday()

    companion object {
        /**
         * @param initialMonth when given, the shared month is aligned to it **before** the
         *   ViewModel exists and this instance reads only that month. Doing it here instead of in
         *   a `LaunchedEffect` is the difference between "the right month from the first query"
         *   and "the fresh process's month for one frame, then the right one after the flash".
         */
        fun factory(context: Context, initialMonth: YearMonth? = null) = viewModelFactory {
            initializer {
                val monthSource = initialMonth?.let { month ->
                    CalendarMonthStore.alignTo(month)
                    pinnedMonth(month)
                } ?: CalendarMonthStore.month
                CalendarViewModel(
                    repo = taskRepository(context),
                    month = monthSource,
                )
            }
        }
    }
}

/** Monday-first day of week, matching [com.lwq.baoku.core.designsystem.components.LwqMonthGrid]. */
internal fun LocalDate.isMondayFirstIndex(): Int = dayOfWeek.value - 1

/**
 * The rows a day view shows: this list's tasks whose due date is [date].
 *
 * Kept out of the composable so the day list's contract ("my rows come from the month I was given,
 * filtered to my date") is a plain function rather than something only a device can check.
 */
internal fun List<Task>.dueOn(date: LocalDate, zone: ZoneId = ZoneId.systemDefault()): List<Task> =
    filter { it.dueDate(zone) == date }

/** How many of a day's tasks are still open, and how many were finished. */
internal data class DayMark(val open: Int, val done: Int)

/**
 * Open/finished counts per day, for the month grid's two kinds of dot.
 *
 * Aggregated from the **including done** month list, so a day whose work is all finished still
 * keeps its mark instead of falling back to "nothing here". A task without a due date cannot be
 * placed on the grid at all, so the null bucket is dropped rather than spread over empty cells.
 */
internal fun List<Task>.dayMarks(zone: ZoneId = ZoneId.systemDefault()): Map<LocalDate, DayMark> =
    mapNotNull { task -> task.dueDate(zone)?.let { it to task } }
        .groupBy({ it.first }, { it.second })
        .mapValues { (_, rows) ->
            val done = rows.count { it.isDone }
            DayMark(open = rows.size - done, done = done)
        }

/**
 * The month's rows that still have work left in them.
 *
 * This is what the system-calendar **write** path and the card's count are about: an event is a
 * reminder to do the thing, so a finished task should not be pushed into the calendar. Removal is
 * deliberately *not* filtered through this — see [com.lwq.baoku.feature.calendar.CalendarSyncSheet].
 */
internal fun List<Task>.openOnly(): List<Task> = filter { !it.isDone }

private fun startOf(month: YearMonth, zone: ZoneId = ZoneId.systemDefault()): Instant =
    month.atDay(1).atStartOfDay(zone).toInstant()
