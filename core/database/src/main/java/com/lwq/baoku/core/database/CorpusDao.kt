package com.lwq.baoku.core.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/**
 * Corpus reads and writes.
 *
 * Every read filters `deletedAt IS NULL`, same rule as [TaskDao]: a tombstone is sync
 * bookkeeping, not a row the UI may show. Ordering is newest first because a corpus is
 * read by "what did I just save", not by manual drag order — there is no `sortOrder`
 * column here on purpose.
 */
@Dao
interface CorpusDao {

    // ---- reads -------------------------------------------------------------

    @Query("SELECT * FROM corpus WHERE deletedAt IS NULL ORDER BY createdAt DESC, id DESC")
    fun observeAll(): Flow<List<CorpusEntity>>

    @Query("SELECT * FROM corpus WHERE id = :id AND deletedAt IS NULL")
    fun observeById(id: Long): Flow<CorpusEntity?>

    @Query("SELECT COUNT(*) FROM corpus WHERE deletedAt IS NULL")
    fun observeCount(): Flow<Int>

    /** One-shot snapshot used by export and import de-duplication. */
    @Query("SELECT * FROM corpus WHERE deletedAt IS NULL ORDER BY createdAt DESC, id DESC")
    suspend fun allActive(): List<CorpusEntity>

    // ---- writes ------------------------------------------------------------

    @Insert
    suspend fun insert(entity: CorpusEntity): Long

    @Insert
    suspend fun insertAll(entities: List<CorpusEntity>): List<Long>

    /**
     * Writes only the two columns the editor owns.
     *
     * Not `@Update`: the domain model carries no `deletedAt`, so a whole-row write built
     * from it would clear a tombstone. `deletedAt IS NULL` is the other half — an edit
     * computed from a snapshot the user had already deleted must not resurrect it.
     */
    @Query(
        """
        UPDATE corpus SET
            text = :text,
            note = :note,
            updatedAt = :now
        WHERE id = :id AND deletedAt IS NULL
        """,
    )
    suspend fun updateContent(id: Long, text: String, note: String, now: Long)

    /** Soft delete. The row stays as a tombstone. */
    @Query("UPDATE corpus SET deletedAt = :now, updatedAt = :now WHERE id = :id AND deletedAt IS NULL")
    suspend fun softDelete(id: Long, now: Long)

    /** "Clear all": one tombstone write over every live row, never a `DELETE FROM`. */
    @Query("UPDATE corpus SET deletedAt = :now, updatedAt = :now WHERE deletedAt IS NULL")
    suspend fun softDeleteAll(now: Long): Int
}
