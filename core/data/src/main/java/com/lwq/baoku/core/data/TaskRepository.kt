package com.lwq.baoku.core.data

import com.lwq.baoku.core.database.LwqDatabase
import com.lwq.baoku.core.database.TaskDao
import com.lwq.baoku.core.database.TaskEntity
import com.lwq.baoku.core.data.model.Importance
import com.lwq.baoku.core.data.model.Task
import com.lwq.baoku.core.data.model.TaskFilter
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.time.Instant
import java.time.ZoneId

/**
 * Everything the task screens are allowed to do to stored data.
 *
 * An interface, not a class, so the screens depend on behaviour rather than on Room.
 */
interface TaskRepository {
    fun observe(filter: TaskFilter): Flow<List<Task>>
    fun observeById(id: Long): Flow<Task?>
    fun search(query: String): Flow<List<Task>>

    /**
     * Open tasks whose due instant falls in `[from, to)`.
     *
     * The calendar asks by month rather than by [TaskFilter] because a month is not one of
     * the list tabs, and a filtered tab would silently change meaning as "today" moves.
     * `to` is exclusive so `[first day of month, first day of next month)` covers exactly
     * one month without double-counting the boundary day.
     */
    fun observeDueBetween(from: Instant, to: Instant): Flow<List<Task>>

    /**
     * Same window as [observeDueBetween], completed tasks included.
     *
     * Only the calendar asks for this: a month grid and a day view are a record of what happened,
     * not a to-do list, so a task finished on that day must still appear. Today and the list tabs
     * stay on [observeDueBetween] — "finished" is a different tab there, not extra rows.
     */
    fun observeDueBetweenIncludingDone(from: Instant, to: Instant): Flow<List<Task>>

    /**
     * Creates an open task. [reminderAt] and [rrule] are stored verbatim; scheduling a
     * reminder and expanding a recurrence rule are separate, later concerns.
     */
    suspend fun create(
        title: String,
        notes: String = "",
        dueAt: Instant? = null,
        allDay: Boolean = false,
        importance: Importance = Importance.None,
        reminderAt: Instant? = null,
        rrule: String? = null,
    ): Long

    suspend fun update(task: Task)
    suspend fun setDone(id: Long, done: Boolean)
    suspend fun delete(id: Long)

    /**
     * Moves a recurring row to its next period, but only if the row still looks like
     * [current] — the snapshot the caller read before computing the advance.
     *
     * This is not [update] with extra steps: only the period columns (`dueAt`,
     * `reminderAt`, `rrule`) and `updatedAt` are written, and the write is guarded on the
     * row being live, still open, and still carrying [current]'s `dueAt` and `updatedAt`.
     * [updated] therefore donates its period fields and nothing else. Returns `false` and
     * writes nothing when any guard fails, which is how a completion learns that a
     * concurrent edit, completion or delete beat it to the row.
     */
    suspend fun advanceIfCurrent(current: Task, updated: Task): Boolean

    /**
     * Moves [id] so it sits between [beforeId] and [afterId] (either may be null for
     * "to the very start/end"). Only the moved row is written unless the gap between
     * its new neighbours has been exhausted, in which case the list is renormalised.
     */
    suspend fun reorder(id: Long, beforeId: Long?, afterId: Long?)

    /** Every live task rendered as a transfer file. Tombstones are not exported. */
    suspend fun exportJson(): String

    /**
     * Imports a transfer file. Rows whose (title, due date) already exist are skipped
     * instead of duplicated; ids from the file are ignored and reassigned.
     */
    suspend fun importJson(json: String): ImportOutcome
}

/** Gap between neighbours on insert; leaves room for ~10 midpoint drops before a renormalise. */
private const val SORT_GAP = 1024L

class RoomTaskRepository(
    private val dao: TaskDao,
    private val zone: ZoneId = ZoneId.systemDefault(),
    private val now: () -> Instant = Instant::now,
) : TaskRepository {

    override fun observe(filter: TaskFilter): Flow<List<Task>> {
        val flow = when (filter) {
            TaskFilter.Today -> {
                // "Today" is a calendar day in the device zone, not a 24h window from now.
                val start = now().atZone(zone).toLocalDate().atStartOfDay(zone).toInstant()
                val end = start.atZone(zone).toLocalDate().plusDays(1).atStartOfDay(zone).toInstant()
                dao.observeDueBetween(start.toEpochMilli(), end.toEpochMilli())
            }
            TaskFilter.Scheduled -> dao.observeScheduled()
            TaskFilter.All -> dao.observeOpen()
            TaskFilter.Important -> dao.observeImportant()
            TaskFilter.Completed -> dao.observeCompleted()
        }
        return flow.map { rows -> rows.map(TaskEntity::toDomain) }
    }

    override fun observeById(id: Long): Flow<Task?> =
        dao.observeById(id).map { it?.toDomain() }

    override fun search(query: String): Flow<List<Task>> =
        dao.search(query.trim()).map { rows -> rows.map(TaskEntity::toDomain) }

    override fun observeDueBetween(from: Instant, to: Instant): Flow<List<Task>> =
        dao.observeDueBetween(from.toEpochMilli(), to.toEpochMilli())
            .map { rows -> rows.map(TaskEntity::toDomain) }

    override fun observeDueBetweenIncludingDone(from: Instant, to: Instant): Flow<List<Task>> =
        dao.observeDueBetweenIncludingDone(from.toEpochMilli(), to.toEpochMilli())
            .map { rows -> rows.map(TaskEntity::toDomain) }

    override suspend fun create(
        title: String,
        notes: String,
        dueAt: Instant?,
        allDay: Boolean,
        importance: Importance,
        reminderAt: Instant?,
        rrule: String?,
    ): Long {
        val stamp = now().toEpochMilli()
        val next = (dao.maxSortOrder() ?: 0L) + SORT_GAP
        return dao.insert(
            TaskEntity(
                title = title.trim(),
                notes = notes,
                dueAt = dueAt?.toEpochMilli(),
                allDay = allDay,
                importance = importance.level,
                reminderAt = reminderAt?.toEpochMilli(),
                rrule = rrule,
                sortOrder = next,
                createdAt = stamp,
                updatedAt = stamp,
            ),
        )
    }

    override suspend fun update(task: Task) {
        // Column-targeted on purpose: `Task` has no deletedAt/updatedBy, so a whole-row
        // write would resurrect a tombstone and claim a peer's row as written by "local".
        dao.updateContent(
            id = task.id,
            title = task.title.trim(),
            notes = task.notes,
            dueAt = task.dueAt?.toEpochMilli(),
            allDay = task.allDay,
            importance = task.importance.level,
            reminderAt = task.reminderAt?.toEpochMilli(),
            rrule = task.rrule,
            doneAt = task.doneAt?.toEpochMilli(),
            sortOrder = task.sortOrder,
            createdAt = task.createdAt.toEpochMilli(),
            updatedAt = now().toEpochMilli(),
        )
    }

    override suspend fun setDone(id: Long, done: Boolean) {
        dao.setDone(id, if (done) now().toEpochMilli() else null, now().toEpochMilli())
    }

    override suspend fun advanceIfCurrent(current: Task, updated: Task): Boolean {
        val rows = dao.advancePeriod(
            id = current.id,
            expectedDueAt = current.dueAt?.toEpochMilli(),
            expectedUpdatedAt = current.updatedAt.toEpochMilli(),
            dueAt = updated.dueAt?.toEpochMilli(),
            reminderAt = updated.reminderAt?.toEpochMilli(),
            rrule = updated.rrule,
            now = now().toEpochMilli(),
        )
        return rows == 1
    }

    override suspend fun delete(id: Long) {
        dao.softDelete(id, now().toEpochMilli())
    }

    override suspend fun reorder(id: Long, beforeId: Long?, afterId: Long?) {
        val before = beforeId?.let { dao.sortOrderOf(it) }
        val after = afterId?.let { dao.sortOrderOf(it) }
        val stamp = now().toEpochMilli()

        val target: Long? = when {
            // Dropped at the very top.
            before == null && after != null -> after - SORT_GAP
            // Dropped at the very bottom.
            before != null && after == null -> before + SORT_GAP
            before != null && after != null -> {
                // No integer left between the neighbours: rewrite the whole order.
                if (after - before < 2) return renormalise(id, beforeId, afterId)
                (before + after) / 2
            }
            else -> null
        }
        if (target != null) dao.setSortOrder(id, target, stamp)
    }

    override suspend fun exportJson(): String =
        TaskTransfer.encode(dao.allActive().map(TaskEntity::toDomain))

    override suspend fun importJson(json: String): ImportOutcome {
        val drafts = TaskTransfer.decode(json)
        if (drafts.isEmpty()) return ImportOutcome(imported = 0, skipped = 0)

        // Dedupe on (title, due date), scoped to what is already stored. Chosen over a
        // content hash because the user's mental model of "the same task" is its name and
        // when it is due, not its notes or importance.
        val seen = dao.allActive()
            .map { it.title.trim() to it.dueAt }
            .toMutableSet()

        val stamp = now().toEpochMilli()
        var nextOrder = (dao.maxSortOrder() ?: 0L) + SORT_GAP
        val pending = ArrayList<TaskEntity>(drafts.size)
        var skipped = 0

        drafts.forEach { draft ->
            val key = draft.title.trim() to draft.dueAt?.toEpochMilli()
            // Second occurrence inside the same file is skipped too, otherwise importing
            // a file twice in a row would still double everything up.
            if (!seen.add(key)) {
                skipped++
            } else {
                pending += TaskEntity(
                    title = draft.title.trim(),
                    notes = draft.notes,
                    dueAt = draft.dueAt?.toEpochMilli(),
                    allDay = draft.allDay,
                    importance = draft.importance.level,
                    reminderAt = draft.reminderAt?.toEpochMilli(),
                    rrule = draft.rrule,
                    doneAt = draft.doneAt?.toEpochMilli(),
                    sortOrder = nextOrder,
                    createdAt = draft.createdAt?.toEpochMilli() ?: stamp,
                    updatedAt = stamp,
                )
                nextOrder += SORT_GAP
            }
        }
        if (pending.isNotEmpty()) dao.insertAll(pending)
        return ImportOutcome(imported = pending.size, skipped = skipped)
    }

    /**
     * Rewrites sortOrder as a dense 1024-spaced sequence over the current order, then
     * re-applies the drop. Only reached when repeated midpoint inserts exhaust the gap.
     */
    private suspend fun renormalise(id: Long, beforeId: Long?, afterId: Long?) {
        val ordered = dao.observeOpenSnapshot()
        val stamp = now().toEpochMilli()
        ordered.forEachIndexed { index, row ->
            dao.setSortOrder(row.id, (index + 1) * SORT_GAP, stamp)
        }
        // Recompute neighbours against the fresh, evenly spaced orders.
        val freshBefore = beforeId?.let { dao.sortOrderOf(it) }
        val freshAfter = afterId?.let { dao.sortOrderOf(it) }
        val target = when {
            freshBefore == null && freshAfter != null -> freshAfter - SORT_GAP
            freshBefore != null && freshAfter == null -> freshBefore + SORT_GAP
            freshBefore != null && freshAfter != null -> (freshBefore + freshAfter) / 2
            else -> return
        }
        dao.setSortOrder(id, target, stamp)
    }
}

/** Convenience for screens: one repository per process, built from the singleton DB. */
fun taskRepository(context: android.content.Context): TaskRepository =
    RoomTaskRepository(LwqDatabase.get(context).taskDao())
