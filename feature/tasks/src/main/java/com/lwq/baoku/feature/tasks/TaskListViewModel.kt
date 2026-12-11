package com.lwq.baoku.feature.tasks

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.lwq.baoku.core.data.TaskRepository
import com.lwq.baoku.core.data.model.Importance
import com.lwq.baoku.core.data.model.Task
import com.lwq.baoku.core.data.model.TaskFilter
import com.lwq.baoku.core.data.taskRepository
import com.lwq.baoku.core.reminder.CompletionResult
import com.lwq.baoku.core.reminder.TaskReminders
import com.lwq.baoku.core.reminder.taskReminders
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.Instant

/** How long typing must pause before the database is asked again. */
private const val SearchDebounceMillis = 220L

/** How long a completion failure stays on screen before it clears itself. */
private const val NoticeMillis = 6_000L

/**
 * State holder for the task list.
 *
 * The list is a single Flow derived from (filter, query): switching a tab or typing
 * in search both just re-point it at a different DAO query, so there is no "reload"
 * path that can disagree with itself. `WhileSubscribed(5_000)` keeps the query alive
 * across a configuration change but drops it when the screen is really gone.
 *
 * Every write that can change a reminder goes through [reminders] in the same coroutine as the
 * write itself. The alarm side is derived from the stored row, so the order is always "write,
 * then re-read" — never "schedule from what the screen thought the row was".
 */
@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
class TaskListViewModel(
    private val repo: TaskRepository,
    private val reminders: TaskReminders,
) : ViewModel() {

    private val _filter = MutableStateFlow(TaskFilter.Today)
    val filter: StateFlow<TaskFilter> = _filter

    private val _query = MutableStateFlow("")
    val query: StateFlow<String> = _query

    /**
     * A one-line report for something the user must not be told by silence.
     *
     * Only completions that changed nothing land here: a rule the app cannot evaluate, or a tap
     * on a task that has already moved to its next period. Successful completions, including a
     * recurring task advancing, are visible in the list itself.
     */
    private val _notice = MutableStateFlow<String?>(null)
    val notice: StateFlow<String?> = _notice

    /**
     * What the DAO actually queries on.
     *
     * The text field keeps its own immediate copy ([query]) so typing never lags; only the
     * database call waits. Clearing the box skips the wait — the user pressed "clear" and
     * expects the full list back at once, not 220ms later.
     */
    private val debouncedQuery: Flow<String> = _query
        .debounce { if (it.isBlank()) 0L else SearchDebounceMillis }
        .distinctUntilChanged()

    val tasks: StateFlow<List<Task>> =
        combine(_filter, debouncedQuery) { filter, query -> filter to query }
            .flatMapLatest { (filter, query) ->
                // An active search ignores the tab: the user typing a word wants that
                // word's results, not "that word within 今天".
                if (query.isBlank()) repo.observe(filter) else repo.search(query)
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5_000),
                initialValue = emptyList(),
            )

    fun setFilter(filter: TaskFilter) {
        _filter.value = filter
    }

    fun setQuery(query: String) {
        _query.value = query
    }

    fun dismissNotice() {
        _notice.value = null
    }

    fun create(
        title: String,
        notes: String,
        dueAt: Instant?,
        allDay: Boolean,
        importance: Importance,
        reminderAt: Instant?,
        rrule: String?,
        onCreated: (Long) -> Unit = {},
    ) {
        if (title.isBlank()) return
        viewModelScope.launch {
            val id = repo.create(
                title = title,
                notes = notes,
                dueAt = dueAt,
                allDay = allDay,
                importance = importance,
                reminderAt = reminderAt,
                rrule = rrule,
            )
            // Arm (or clear) before the caller is told: `onCreated` navigates, and a new task's
            // detail page must not be able to open on a row whose alarm has not been settled
            // yet. The scheduler reads storage, so this is the row that was just written, never
            // the draft the screen passed in.
            reminders.reschedule(id)
            onCreated(id)
        }
    }

    fun update(task: Task) {
        viewModelScope.launch {
            repo.update(task)
            reminders.reschedule(task.id)
        }
    }

    /**
     * The single entrance for the checkbox and the detail page's completion button.
     *
     * Checking a task is not `setDone(true)` any more: a recurring row has to advance to its next
     * period instead of being closed, and deciding that requires the whole row. [done] = false is
     * a plain reopen, which is the only direction `TaskCompletion` deliberately does not handle.
     */
    fun setDone(task: Task, done: Boolean) {
        viewModelScope.launch {
            applyDone(repo, reminders, task, done)?.let(::showNotice)
        }
    }

    fun delete(id: Long) {
        viewModelScope.launch {
            repo.delete(id)
            reminders.cancel(id)
        }
    }

    fun reorder(id: Long, beforeId: Long?, afterId: Long?) {
        viewModelScope.launch { repo.reorder(id, beforeId, afterId) }
    }

    /** Turns the outcomes that wrote nothing into something the user can read. */
    private fun showNotice(text: String) {
        _notice.value = text
        viewModelScope.launch {
            delay(NoticeMillis)
            if (_notice.value == text) _notice.value = null
        }
    }

    companion object {
        fun factory(context: Context) = viewModelFactory {
            initializer {
                val app = context.applicationContext
                TaskListViewModel(taskRepository(app), taskReminders(app))
            }
        }
    }
}

/**
 * Applies one completion/reopen and returns the message the screen should show, if any.
 *
 * Shared by the list (through [TaskListViewModel.setDone]) and the detail page so both report the
 * same thing for the same row. A `null` answer means "the row changed as asked, say nothing".
 */
internal suspend fun applyDone(
    repo: TaskRepository,
    reminders: TaskReminders,
    task: Task,
    done: Boolean,
): String? {
    if (!done) {
        repo.setDone(task.id, false)
        reminders.reschedule(task.id)
        return null
    }
    return when (val result = reminders.complete(task.id, task.dueAt)) {
        is CompletionResult.Failed -> "无法完成这条待办：${result.reason}"
        CompletionResult.Stale -> "这条待办已经不在当前这一期了"
        CompletionResult.Missing -> "这条待办已经不在了"
        CompletionResult.Completed,
        CompletionResult.AlreadyDone,
        is CompletionResult.Advanced,
        -> null
    }
}
