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
 * Only the tasks for the **currently shown month** are queried. A day view reads its day out of
 * that same list instead of running its own query: every day reachable from the grid belongs to
 * that month, and one query means the month grid and the day list can never disagree about what
 * is on a given day.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class CalendarViewModel(private val repo: TaskRepository) : ViewModel() {

    val month: StateFlow<YearMonth> = CalendarMonthStore.month

    val tasks: StateFlow<List<Task>> = month
        .flatMapLatest { repo.observeDueBetween(startOf(it), startOf(it.plusMonths(1))) }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = emptyList(),
        )

    fun previousMonth() = CalendarMonthStore.shift(-1)

    fun nextMonth() = CalendarMonthStore.shift(1)

    fun today() = CalendarMonthStore.backToToday()

    companion object {
        fun factory(context: Context) = viewModelFactory {
            initializer { CalendarViewModel(taskRepository(context)) }
        }
    }
}

/** Monday-first day of week, matching [com.lwq.baoku.core.designsystem.components.LwqMonthGrid]. */
internal fun LocalDate.isMondayFirstIndex(): Int = dayOfWeek.value - 1

private fun startOf(month: YearMonth, zone: ZoneId = ZoneId.systemDefault()): Instant =
    month.atDay(1).atStartOfDay(zone).toInstant()
