package com.lwq.baoku.core.data

import android.content.Context
import androidx.room.withTransaction
import com.lwq.baoku.core.database.LwqDatabase
import com.lwq.baoku.core.database.TaskDao
import com.lwq.baoku.core.database.TaskEntity
import java.util.UUID

/**
 * A task in the portable sync format. Milliseconds and integer importance keep this contract
 * independent from both the UI domain model and Room's local auto-increment primary key.
 */
data class TaskSyncRecord(
    val syncId: String,
    val title: String,
    val notes: String = "",
    val dueAt: Long? = null,
    val allDay: Boolean = false,
    val importance: Int = 0,
    val reminderAt: Long? = null,
    val rrule: String? = null,
    val doneAt: Long? = null,
    val sortOrder: Long = 0L,
    val createdAt: Long,
    val updatedAt: Long,
    val updatedBy: String = "local",
    val deletedAt: Long? = null,
)

/** Sync-only storage surface. UI edits continue to use [TaskRepository]. */
interface TaskSyncStore {
    /** Assigns missing stable ids and returns every row, tombstones included. */
    suspend fun prepareForSync(): List<TaskSyncRecord>

    /**
     * Upserts remote winners by syncId while preserving existing local primary keys.
     * The transaction must first prove that the complete local table still equals
     * [expectedLocal], aborting without writes when the user edited during network IO.
     */
    suspend fun applyRemote(records: List<TaskSyncRecord>, expectedLocal: List<TaskSyncRecord>)
}

/**
 * The Room implementation of [TaskSyncStore].
 *
 * Both calls are one transaction over the whole table. Sync is a compare-and-swap: a round
 * either applies the payload it decided on, or applies nothing. `sortOrder` spacing
 * invariants, the tombstone retention window and the auto-increment keys are all decided
 * elsewhere, and half a payload would leave the local ordering inconsistent with the file
 * the peer will upload next.
 *
 * @param newSyncId injectable so tests can name ids deterministically; production default is
 *   a random uuid, never a value derived from the local row id.
 */
class RoomTaskSyncStore(
    private val db: LwqDatabase,
    private val newSyncId: () -> String = { UUID.randomUUID().toString() },
) : TaskSyncStore {

    /**
     * Stamps every row that has no sync id yet, then returns the full table.
     *
     * The stamp is written per row before the row is returned, so the caller can upload ids
     * that really live in the database: a crash between "uploaded" and "stamped" would
     * otherwise hand the same task a second identity on the next round. Nothing else about
     * the row is touched — `createdAt`, `updatedAt`, `deletedAt` stay exactly as the user's
     * device left them, because taking part in a sync is not a content change.
     */
    override suspend fun prepareForSync(): List<TaskSyncRecord> = db.withTransaction {
        val dao = db.taskDao()
        // Only the rows that have never synced are stamped, so a second round does not
        // churn ids the peer already knows about.
        dao.rowsMissingSyncId().forEach { dao.assignSyncId(it.id, newSyncId()) }
        // The records are built from a read taken *after* the writes above, never from the
        // id this function generated: the file has to name identities the database really
        // holds. A local id used as a sync id would fork the moment two devices share one.
        dao.allForSync().map { row ->
            row.toSyncRecord(checkNotNull(row.syncId) { "task ${row.id} 缺少 syncId" })
        }
    }

    /**
     * Applies the remote winners, after proving nobody touched the local table meanwhile.
     *
     * The equality guard runs before any early exit, empty payload included: "the peer
     * uploaded the snapshot I compared against" is a claim about the local table, and an
     * empty payload does not make it any less true. A mismatch means the file the engine
     * read is already stale, so the round has to be recomputed rather than written.
     */
    override suspend fun applyRemote(
        records: List<TaskSyncRecord>,
        expectedLocal: List<TaskSyncRecord>,
    ) {
        db.withTransaction {
            val dao = db.taskDao()
            requireUnchangedSince(dao.allForSync(), expectedLocal)
            if (records.isNotEmpty()) upsert(dao, records)
        }
    }

    private suspend fun upsert(dao: TaskDao, records: List<TaskSyncRecord>) {
        // One payload may not repeat a syncId: the second write would trip the unique index
        // instead of updating. Last occurrence wins, matching "later record is newer" for a
        // batch that arrived without a revision order.
        val winners = records.associateBy { it.syncId }.values.toList()
        val localIds = dao.bySyncIds(winners.map { it.syncId })
            .associate { entity -> entity.syncId to entity.id }

        val updates = ArrayList<TaskEntity>(winners.size)
        val inserts = ArrayList<TaskEntity>(winners.size)
        winners.forEach { winner ->
            when (val localId = localIds[winner.syncId]) {
                // The remote row is new on this device: id 0 lets Room assign the key.
                null -> inserts += winner.toEntity()
                // Existing row: it keeps the key the rest of the app already references
                // (calendar links, reminders, the screen that is open right now).
                else -> updates += winner.toEntity(id = localId)
            }
        }
        if (updates.isNotEmpty()) dao.updateSyncRows(updates)
        if (inserts.isNotEmpty()) dao.insertSyncRows(inserts)
    }

    /**
     * Fails the round when the local table is not the one the engine compared against.
     *
     * A row with a null `syncId` is a row that appeared after [prepareForSync] — it cannot
     * equal anything in [expectedLocal], so it drops out of the comparison below and makes
     * the count differ. That is the intended reading: a task created during the round makes
     * the round stale, and stamping it here would upload a row the engine never saw.
     */
    private fun requireUnchangedSince(
        local: List<TaskEntity>,
        expectedLocal: List<TaskSyncRecord>,
    ) {
        val observed = local.mapNotNull { entity ->
            entity.syncId?.let { syncId -> entity.toSyncRecord(syncId) }
        }
        val unchanged = observed.size == local.size &&
            observed.size == expectedLocal.size &&
            observed.sortedBy { it.syncId } == expectedLocal.sortedBy { it.syncId }
        check(unchanged) { LOCAL_CHANGED_MESSAGE }
    }

    companion object {
        /**
         * The single refusal message of the optimistic guard, so the sync engine can tell a
         * "recompute this round" abort from a programming error without matching on types.
         */
        const val LOCAL_CHANGED_MESSAGE = "本地待办在同步期间发生变化，请重试"
    }
}

/**
 * Entity -> portable record. The mapping lives here, and only here: the UI domain model must
 * not grow a `syncId`, an `updatedBy` or a `deletedAt`, because none of them is a user-facing
 * field and a screen writing one would silently invent sync state.
 */
private fun TaskEntity.toSyncRecord(syncId: String): TaskSyncRecord = TaskSyncRecord(
    syncId = syncId,
    title = title,
    notes = notes,
    dueAt = dueAt,
    allDay = allDay,
    importance = importance,
    reminderAt = reminderAt,
    rrule = rrule,
    doneAt = doneAt,
    sortOrder = sortOrder,
    createdAt = createdAt,
    updatedAt = updatedAt,
    updatedBy = updatedBy,
    deletedAt = deletedAt,
)

/**
 * Portable record -> entity. [id] is the local auto-increment key to keep, or 0 for a row the
 * database has not seen before. Every other column travels verbatim: a remote winner is a
 * complete row, tombstone included.
 */
private fun TaskSyncRecord.toEntity(id: Long = 0L): TaskEntity = TaskEntity(
    id = id,
    syncId = syncId,
    title = title,
    notes = notes,
    dueAt = dueAt,
    allDay = allDay,
    importance = importance,
    reminderAt = reminderAt,
    rrule = rrule,
    doneAt = doneAt,
    sortOrder = sortOrder,
    createdAt = createdAt,
    updatedAt = updatedAt,
    updatedBy = updatedBy,
    deletedAt = deletedAt,
)

/** Convenience for the sync engine: one store per process, over the singleton database. */
fun taskSyncStore(context: Context): TaskSyncStore = RoomTaskSyncStore(LwqDatabase.get(context))
