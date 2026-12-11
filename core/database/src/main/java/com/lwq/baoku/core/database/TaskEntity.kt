package com.lwq.baoku.core.database

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * One row of the task table.
 *
 * Timestamps are epoch milliseconds (UTC) rather than `Long?`-in-days so a task can
 * carry a wall-clock time; `allDay` tells the UI to render the date only. Every
 * column is nullable-where-sensible instead of being defaulted to 0, because
 * "no due date" and "due at the epoch" are different states the UI must tell apart.
 *
 * `sortOrder` is spaced by 1024 on insert so a drag only rewrites one row
 * (see [com.lwq.baoku.core.database.TaskDao.reorder]).
 */
@Entity(
    tableName = "task",
    indices = [
        Index("doneAt"),
        Index("deletedAt"),
        Index("sortOrder"),
        // Unique, but nullable: SQLite allows many NULLs in a UNIQUE index, which is exactly
        // the window between "row exists" and "row has been through its first sync".
        Index(value = ["syncId"], unique = true),
    ],
)
data class TaskEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,

    /**
     * Stable cross-device identity, independent of the local auto-increment [id].
     *
     * Nullable on purpose. Rows written by the UI carry no sync id at all and get one the
     * first time they take part in a sync round; the database itself never invents one,
     * because a migration cannot know a uuid and a SQL-generated default would fork the
     * identity of rows already uploaded from another device.
     */
    val syncId: String? = null,

    val title: String,
    val notes: String = "",

    /** Due instant, epoch millis UTC. Null = no due date. */
    val dueAt: Long? = null,
    /** When true [dueAt] is rendered as a date without a time. */
    val allDay: Boolean = false,

    /** 0 = none, 1 = low, 2 = medium, 3 = high. Kept as Int so the DB stays sortable. */
    val importance: Int = 0,

    @ColumnInfo(name = "reminderAt")
    val reminderAt: Long? = null,

    /** RRULE string, stored verbatim; parsing lands in M3. */
    val rrule: String? = null,

    /** Completion instant; null = open. Soft state, the row survives. */
    val doneAt: Long? = null,

    /** Manual ordering inside a list. Ascending. */
    val sortOrder: Long = 0L,

    val createdAt: Long,
    val updatedAt: Long,

    /** Who last wrote the row, for sync conflict messages. Local rows start as "local". */
    val updatedBy: String = "local",

    /** Soft delete: non-null = hidden, kept for sync tombstones. */
    val deletedAt: Long? = null,
)
