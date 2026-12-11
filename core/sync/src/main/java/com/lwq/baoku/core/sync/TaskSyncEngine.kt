package com.lwq.baoku.core.sync

import com.lwq.baoku.core.data.TaskSyncStore

/**
 * One manual WebDAV sync round over the task table.
 *
 * The scope is deliberately narrow: tasks and their tombstones only, one remote file, no
 * background scheduling, no cursors. Everything that decides *what* the merged state is lives in
 * [TaskSyncMerge] and [TaskSnapshot]; this class only orders the four effects and decides which
 * of them are allowed to happen.
 *
 * The order is the correctness argument:
 *
 * 1. [TaskSyncStore.prepareForSync] freezes the local snapshot this round merges (and stamps ids
 *    on rows that never synced).
 * 2. The remote file is read and parsed. A file this app cannot fully understand fails the round
 *    *before* anything local is written, so a bad remote copy is never "fixed" by an upload of
 *    the half-merged result.
 * 3. [TaskSyncStore.applyRemote] is called with the remote winners **and** the snapshot from step
 *    1, even when there are no winners. That call is a compare-and-swap: it aborts with an
 *    `IllegalStateException` (message `RoomTaskSyncStore.LOCAL_CHANGED_MESSAGE`) when the user
 *    edited a task while the network was busy. An empty winner list does not make the check any
 *    less necessary - the file we just read is our evidence about the table, and a task added
 *    meanwhile is missing from it.
 * 4. Only after that guard succeeded is the merged snapshot uploaded. Uploading first would let a
 *    local edit made during the round be silently replaced from the file we wrote.
 *
 * @param now injected clock, so a test can assert the stamps without waiting on wall time.
 */
class TaskSyncEngine(
    private val store: TaskSyncStore,
    private val client: WebDavClient,
    private val deviceId: String,
    private val now: () -> Long = System::currentTimeMillis,
) {

    /**
     * Proves that the configured file and account work, and that the file is readable.
     *
     * Nothing else: no task row is read from the store, nothing is written locally and nothing is
     * written remotely, not even when the file does not exist yet. Parsing the remote copy is part
     * of the check on purpose - a reachable file in another format would otherwise be "green" and
     * then fail on the first real sync.
     *
     * @throws IllegalArgumentException for a rejected configuration, an unparseable or unsupported
     *   remote file, or a transport failure carrying the server's own text.
     */
    suspend fun check(config: WebDavConfig) {
        val validated = config.validated()
        val remote = client.get(validated) ?: return
        TaskSnapshot.decode(remote.body)
    }

    /**
     * Runs one full round and reports what it did.
     *
     * `uploaded` counts the rows the remote file gains or has replaced relative to the copy just
     * read, `downloaded` the rows this device had to insert or replace, `conflicts` the syncIds
     * both sides held in different versions, and `total` the rows the merged snapshot contains -
     * tombstones included, because they are part of what future rounds merge.
     */
    suspend fun sync(config: WebDavConfig): SyncResult {
        val validated = config.validated()

        val local = store.prepareForSync()

        val remoteFile = client.get(validated)
        val remote = remoteFile?.let { file -> TaskSnapshot.decode(file.body) }.orEmpty()

        val outcome = TaskSyncMerge.merge(local, remote, validated.conflictStrategy)

        // Always called, empty winners included: this is the only place that can prove the table
        // is still the one the merge was computed from.
        store.applyRemote(outcome.remoteWinners, local)

        val remoteMissing = remoteFile == null
        // A missing file is created even when the merged snapshot is empty: "the file exists and
        // says there are no tasks" is a different state from "no sync has ever run here", and
        // creating it is what lets a second device discover the account is set up.
        if (remoteMissing || outcome.uploaded > 0) {
            val snapshot = TaskSnapshot.encode(
                tasks = outcome.merged,
                deviceId = deviceId,
                generatedAt = now(),
            )
            client.put(validated, snapshot, remoteFile)
        }

        return SyncResult(
            uploaded = outcome.uploaded,
            downloaded = outcome.downloaded,
            conflicts = outcome.conflicts,
            total = outcome.merged.size,
            finishedAt = now(),
        )
    }
}
