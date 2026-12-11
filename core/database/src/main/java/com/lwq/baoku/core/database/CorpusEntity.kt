package com.lwq.baoku.core.database

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * One row of the corpus table: a single piece of text the user chose to keep.
 *
 * Deliberately not a variant of [TaskEntity]. A corpus entry has no completion, no due
 * date and no reminder — it is text, not work — and giving it those columns would invite
 * the list screens to treat it as something to finish.
 *
 * Rows are soft-deleted for the same reason tasks are: a tombstone is what lets a future
 * sync propagate the deletion, and it costs one nullable column. Every query filters
 * `deletedAt IS NULL`.
 */
@Entity(
    tableName = "corpus",
    indices = [
        Index("createdAt"),
        Index("deletedAt"),
    ],
)
data class CorpusEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,

    /** The saved text. Never blank: the editor refuses to save an empty entry. */
    val text: String,

    /** Optional note — where the line came from, why it is worth keeping. */
    val note: String = "",

    val createdAt: Long,
    val updatedAt: Long,

    /** Soft delete: non-null = hidden, kept for a future sync tombstone. */
    val deletedAt: Long? = null,
)
