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
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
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

/**
 * State holder for the task list.
 *
 * The list is a single Flow derived from (filter, query): switching a tab or typing
 * in search both just re-point it at a different DAO query, so there is no "reload"
 * path that can disagree with itself. `WhileSubscribed(5_000)` keeps the query alive
 * across a configuration change but drops it when the screen is really gone.
 */
@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
class TaskListViewModel(private val repo: TaskRepository) : ViewModel() {

    private val _filter = MutableStateFlow(TaskFilter.Today)
    val filter: StateFlow<TaskFilter> = _filter

    private val _query = MutableStateFlow("")
    val query: StateFlow<String> = _query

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

    fun create(
        title: String,
        notes: String,
        dueAt: Instant?,
        allDay: Boolean,
        importance: Importance,
        onCreated: (Long) -> Unit = {},
    ) {
        if (title.isBlank()) return
        viewModelScope.launch {
            val id = repo.create(title, notes, dueAt, allDay, importance)
            onCreated(id)
        }
    }

    fun update(task: Task) {
        viewModelScope.launch { repo.update(task) }
    }

    fun setDone(id: Long, done: Boolean) {
        viewModelScope.launch { repo.setDone(id, done) }
    }

    fun delete(id: Long) {
        viewModelScope.launch { repo.delete(id) }
    }

    fun reorder(id: Long, beforeId: Long?, afterId: Long?) {
        viewModelScope.launch { repo.reorder(id, beforeId, afterId) }
    }

    companion object {
        fun factory(context: Context) = viewModelFactory {
            initializer { TaskListViewModel(taskRepository(context)) }
        }
    }
}
