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

    @Query("SELECT * FROM task WHERE id = :id")
    fun observeById(id: Long): Flow<TaskEntity?>

    @Query("SELECT * FROM task WHERE id = :id")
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

    // ---- writes ------------------------------------------------------------

    @Insert
    suspend fun insert(entity: TaskEntity): Long

    @Insert
    suspend fun insertAll(entities: List<TaskEntity>): List<Long>

    @Update
    suspend fun update(entity: TaskEntity)

    @Query("UPDATE task SET doneAt = :doneAt, updatedAt = :now WHERE id = :id")
    suspend fun setDone(id: Long, doneAt: Long?, now: Long)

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
}
