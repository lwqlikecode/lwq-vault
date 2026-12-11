package com.lwq.baoku.core.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

/**
 * Every query filters `deletedAt IS NULL`: a soft-deleted row is a sync tombstone,
 * not something the UI may show. Kept explicit per query instead of a Room
 * `@View` so the predicates stay readable next to what they select.
 */
@Dao
interface TaskDao {

    // ---- reads -------------------------------------------------------------

    @Query("SELECT * FROM task WHERE deletedAt IS NULL AND doneAt IS NULL ORDER BY sortOrder, id")
    fun observeOpen(): Flow<List<TaskEntity>>

    @Query(
        """
        SELECT * FROM task
        WHERE deletedAt IS NULL AND doneAt IS NULL
          AND dueAt IS NOT NULL AND dueAt >= :from AND dueAt < :to
        ORDER BY allDay DESC, dueAt, sortOrder
        """,
    )
    fun observeDueBetween(from: Long, to: Long): Flow<List<TaskEntity>>

    /**
     * The same window as [observeDueBetween] without its `doneAt IS NULL` predicate.
     *
     * The two exist side by side on purpose: the calendar wants to show what was **finished** on
     * a day, while Today and the list tabs are lists of work left to do and must keep hiding
     * completed rows.
     */
    @Query(
        """
        SELECT * FROM task
        WHERE deletedAt IS NULL
          AND dueAt IS NOT NULL AND dueAt >= :from AND dueAt < :to
        ORDER BY allDay DESC, dueAt, sortOrder
        """,
    )
    fun observeDueBetweenIncludingDone(from: Long, to: Long): Flow<List<TaskEntity>>

    @Query(
        """
        SELECT * FROM task
        WHERE deletedAt IS NULL AND doneAt IS NULL AND dueAt IS NOT NULL
        ORDER BY allDay DESC, dueAt, sortOrder
        """,
    )
    fun observeScheduled(): Flow<List<TaskEntity>>

    @Query(
        """
        SELECT * FROM task
        WHERE deletedAt IS NULL AND doneAt IS NULL AND importance > 0
        ORDER BY importance DESC, sortOrder
        """,
    )
    fun observeImportant(): Flow<List<TaskEntity>>

    @Query("SELECT * FROM task WHERE deletedAt IS NULL AND doneAt IS NOT NULL ORDER BY doneAt DESC")
    fun observeCompleted(): Flow<List<TaskEntity>>

    /** Free-text search over title and notes, newest first. */
    @Query(
        """
        SELECT * FROM task
        WHERE deletedAt IS NULL
          AND (title LIKE '%' || :query || '%' OR notes LIKE '%' || :query || '%')
        ORDER BY doneAt IS NOT NULL, sortOrder
        """,
    )
    fun search(query: String): Flow<List<TaskEntity>>

    @Query("SELECT * FROM task WHERE id = :id AND deletedAt IS NULL")
    fun observeById(id: Long): Flow<TaskEntity?>

    @Query("SELECT * FROM task WHERE id = :id AND deletedAt IS NULL")
    suspend fun byId(id: Long): TaskEntity?

    @Query("SELECT COUNT(*) FROM task WHERE deletedAt IS NULL AND doneAt IS NULL")
    fun observeOpenCount(): Flow<Int>

    /** Highest sortOrder among open rows, used to append at the end. */
    @Query("SELECT MAX(sortOrder) FROM task WHERE deletedAt IS NULL")
    suspend fun maxSortOrder(): Long?

    /** Sort order of the row before/after a target position, for midpoint insertion. */
    @Query("SELECT sortOrder FROM task WHERE id = :id")
    suspend fun sortOrderOf(id: Long): Long?

    /** One-shot snapshot of the open list, used to renormalise sortOrder. */
    @Query("SELECT * FROM task WHERE deletedAt IS NULL AND doneAt IS NULL ORDER BY sortOrder, id")
    suspend fun observeOpenSnapshot(): List<TaskEntity>

    /**
     * Every live row, completed ones included, for export. Tombstones are excluded on
     * purpose: an export is a portable copy of the user's tasks, not a database dump.
     */
    @Query("SELECT * FROM task WHERE deletedAt IS NULL ORDER BY sortOrder, id")
    suspend fun allActive(): List<TaskEntity>

    // ---- sync reads --------------------------------------------------------

    /**
     * The whole table, tombstones included — the one read where the file-level
     * `deletedAt IS NULL` rule does not apply.
     *
     * A tombstone is the only way a delete can travel to another device, so a sync round
     * must see it. Ordered by the same key the UI uses so a diff between two rounds is
     * stable and reviewable.
     */
    @Query("SELECT * FROM task ORDER BY sortOrder, id")
    suspend fun allForSync(): List<TaskEntity>

    /**
     * The local rows already claiming these sync ids, for the upsert's "update vs insert"
     * decision. Takes the ids in one statement instead of one query per record, so a
     * 500-record payload stays one round trip. Rows without a sync id can never match.
     */
    @Query("SELECT * FROM task WHERE syncId IN (:syncIds)")
    suspend fun bySyncIds(syncIds: List<String>): List<TaskEntity>

    /**
     * Rows that have never been through a sync round, in the same stable order as
     * [allForSync].
     *
     * Read-then-stamp instead of "stamp everything on insert": the database must not invent
     * an identity, because a uuid generated in SQL cannot be reproduced by a test and would
     * also be written for rows the user deleted before ever syncing. Tombstones are included
     * on purpose — a delete that happened offline still needs an id to travel.
     */
    @Query("SELECT * FROM task WHERE syncId IS NULL ORDER BY sortOrder, id")
    suspend fun rowsMissingSyncId(): List<TaskEntity>

    // ---- writes ------------------------------------------------------------

    @Insert
    suspend fun insert(entity: TaskEntity): Long

    @Insert
    suspend fun insertAll(entities: List<TaskEntity>): List<Long>

    @Update
    suspend fun update(entity: TaskEntity)

    /**
     * Writes only the columns an edit screen owns.
     *
     * `@Update` replaces the whole row, so an entity built from the domain model (which
     * carries no `deletedAt`/`updatedBy`) silently clears the tombstone and resets the
     * sync author to the column default. Everything sync owns is left untouched here.
     *
     * `deletedAt IS NULL` is the other half of that promise: an edit computed from a
     * pre-delete snapshot must not write into the tombstone, or restoring the row would
     * bring back an edit the user made on a task they had already deleted. Completed rows
     * stay editable, which is why there is no `doneAt` predicate.
     */
    @Query(
        """
        UPDATE task SET
            title = :title,
            notes = :notes,
            dueAt = :dueAt,
            allDay = :allDay,
            importance = :importance,
            reminderAt = :reminderAt,
            rrule = :rrule,
            doneAt = :doneAt,
            sortOrder = :sortOrder,
            createdAt = :createdAt,
            updatedAt = :updatedAt
        WHERE id = :id AND deletedAt IS NULL
        """,
    )
    suspend fun updateContent(
        id: Long,
        title: String,
        notes: String,
        dueAt: Long?,
        allDay: Boolean,
        importance: Int,
        reminderAt: Long?,
        rrule: String?,
        doneAt: Long?,
        sortOrder: Long,
        createdAt: Long,
        updatedAt: Long,
    )

    @Query("UPDATE task SET doneAt = :doneAt, updatedAt = :now WHERE id = :id")
    suspend fun setDone(id: Long, doneAt: Long?, now: Long)

    /**
     * Moves one row to its next period, touching only the period columns.
     *
     * Deliberately not a whole-row write: a completion holds a snapshot, and writing the
     * snapshot back would undo an edit that landed while the notification was in flight.
     * Returns the number of rows changed so the caller can tell "advanced" from "the row
     * moved on / was deleted".
     */
    @Query(
        """
        UPDATE task SET
            dueAt = :dueAt,
            reminderAt = :reminderAt,
            rrule = :rrule,
            updatedAt = :now
        WHERE id = :id AND deletedAt IS NULL AND doneAt IS NULL
          -- Null-safe: "no due date" is a value the snapshot can match, not a non-comparison.
          AND ((:expectedDueAt IS NULL AND dueAt IS NULL) OR dueAt = :expectedDueAt)
          AND updatedAt = :expectedUpdatedAt
        """,
    )
    suspend fun advancePeriod(
        id: Long,
        expectedDueAt: Long?,
        expectedUpdatedAt: Long,
        dueAt: Long?,
        reminderAt: Long?,
        rrule: String?,
        now: Long,
    ): Int

    /** Soft delete. The row stays as a tombstone so a future sync can propagate it. */
    @Query("UPDATE task SET deletedAt = :now, updatedAt = :now WHERE id = :id")
    suspend fun softDelete(id: Long, now: Long)

    @Query("UPDATE task SET deletedAt = NULL, updatedAt = :now WHERE id = :id")
    suspend fun restore(id: Long, now: Long)

    @Query("UPDATE task SET sortOrder = :sortOrder, updatedAt = :now WHERE id = :id")
    suspend fun setSortOrder(id: Long, sortOrder: Long, now: Long)

    /** Hard-deletes tombstones older than the retention window. */
    @Query("DELETE FROM task WHERE deletedAt IS NOT NULL AND deletedAt < :before")
    suspend fun purgeDeletedBefore(before: Long): Int

    // ---- sync writes -------------------------------------------------------

    /**
     * Stamps a row that has not been through a sync round yet.
     *
     * `syncId IS NULL` keeps this idempotent: a second round, or a concurrent one, cannot
     * overwrite an id a peer device has already seen. Returns the number of rows changed,
     * so the caller can tell "stamped now" from "already had an id".
     */
    @Query("UPDATE task SET syncId = :syncId WHERE id = :id AND syncId IS NULL")
    suspend fun assignSyncId(id: Long, syncId: String): Int

    /**
     * Whole-row write for remote winners.
     *
     * Deliberately not the column-targeted [updateContent] guard: a remote record carries
     * the complete entity, tombstone and `sortOrder`/`updatedBy` included, and those are
     * exactly the columns an edit-screen write must not touch. Callers are responsible for
     * passing entities that already carry their local `id`; that id is the only local
     * state a remote write is not allowed to change.
     */
    @Update
    suspend fun updateSyncRows(entities: List<TaskEntity>)

    /**
     * Insert channel for remote winners.
     *
     * Entities arrive with `id = 0`, so Room assigns the local auto-increment key itself —
     * a remote row must never choose a local primary key, or it could collide with a row
     * created offline. The returned keys are the assigned ones, in argument order.
     */
    @Insert
    suspend fun insertSyncRows(entities: List<TaskEntity>): List<Long>
}
