package com.lwq.baoku.core.sync

import com.lwq.baoku.core.data.TaskSyncRecord
import com.lwq.baoku.core.data.TaskSyncStore

/** A record with every field spelled out, so a test only states what it actually cares about. */
internal fun syncRecord(
    syncId: String,
    title: String = "task-$syncId",
    notes: String = "",
    dueAt: Long? = null,
    allDay: Boolean = false,
    importance: Int = 0,
    reminderAt: Long? = null,
    rrule: String? = null,
    doneAt: Long? = null,
    sortOrder: Long = 1024L,
    createdAt: Long = 1_700_000_000_000L,
    updatedAt: Long = 1_700_000_000_000L,
    updatedBy: String = "local",
    deletedAt: Long? = null,
): TaskSyncRecord = TaskSyncRecord(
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

/** The remote file, in memory. Records what it was asked to write so a test can prove it was not. */
internal class FakeWebDavClient(var remote: RemoteFile? = null) : WebDavClient {

    val gets = mutableListOf<WebDavConfig>()
    val puts = mutableListOf<PutCall>()

    /** Thrown instead of answering, to exercise a round that fails while reading or writing. */
    var getFailure: Exception? = null
    var putFailure: Exception? = null

    override suspend fun get(config: WebDavConfig): RemoteFile? {
        gets += config
        getFailure?.let { throw it }
        return remote
    }

    override suspend fun put(config: WebDavConfig, body: String, previous: RemoteFile?): String? {
        // Recorded before the failure so the assertion "it did try" stays possible.
        puts += PutCall(body = body, previous = previous)
        putFailure?.let { throw it }
        val written = RemoteFile(body = body, etag = "\"etag-${puts.size}\"")
        remote = written
        return written.etag
    }

    data class PutCall(val body: String, val previous: RemoteFile?)
}

/**
 * The local table, in memory.
 *
 * [applyRemote] mimics the only behaviour the engine depends on: the winners land in the table,
 * and a configured guard failure aborts the round without touching anything.
 */
internal class RecordingTaskSyncStore(var local: List<TaskSyncRecord>) : TaskSyncStore {

    val applied = mutableListOf<Applied>()
    var prepareCalls = 0
    var guardFailure: Exception? = null

    val lastApplied: Applied? get() = applied.lastOrNull()

    override suspend fun prepareForSync(): List<TaskSyncRecord> {
        prepareCalls++
        return local
    }

    override suspend fun applyRemote(
        records: List<TaskSyncRecord>,
        expectedLocal: List<TaskSyncRecord>,
    ) {
        applied += Applied(records = records, expectedLocal = expectedLocal)
        guardFailure?.let { throw it }
        val byId = local.associateBy { it.syncId }.toMutableMap()
        records.forEach { byId[it.syncId] = it }
        local = byId.values.toList()
    }

    data class Applied(
        val records: List<TaskSyncRecord>,
        val expectedLocal: List<TaskSyncRecord>,
    )
}

/** Every configuration here is valid input; the engine re-validates it on entry. */
internal fun testConfig(
    strategy: SyncConflictStrategy = SyncConflictStrategy.LastWriteWins,
): WebDavConfig = WebDavConfig(
    url = "https://dav.example.com/vault/tasks.json",
    username = "vault-user",
    password = "vault-secret",
    conflictStrategy = strategy,
)

/** A remote file holding [tasks], with an ETag so a conditional PUT can be asserted. */
internal fun remoteFileOf(tasks: List<TaskSyncRecord>, etag: String? = "\"etag-remote\""): RemoteFile =
    RemoteFile(body = TaskSnapshot.encode(tasks, deviceId = "device-b", generatedAt = 1_600_000_000_000L), etag = etag)
