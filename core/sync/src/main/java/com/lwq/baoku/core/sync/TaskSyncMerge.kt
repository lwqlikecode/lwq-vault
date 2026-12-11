package com.lwq.baoku.core.sync

import com.lwq.baoku.core.data.TaskSyncRecord

/** Everything one merge decided; the engine turns this into store and network calls. */
internal data class MergeOutcome(
    /** Union of both sides by syncId, in ascending syncId order. */
    val merged: List<TaskSyncRecord>,
    /** Rows the remote side won, so the local store has to take them. */
    val remoteWinners: List<TaskSyncRecord>,
    /** Rows the remote file gains or has replaced relative to the copy just read. */
    val uploaded: Int,
    /** syncIds both sides hold with a different version. */
    val conflicts: Int,
) {
    /**
     * Rows the local table must insert or replace: exactly the remote winners, because a row
     * that already exists locally in the winning version needs no write at all.
     */
    val downloaded: Int get() = remoteWinners.size
}

/**
 * Pure merge of the local and remote snapshots. No I/O, no clock: everything here is a
 * function of the two lists and the chosen strategy, which is what makes two devices
 * converge instead of ping-ponging an ever-changing file.
 */
internal object TaskSyncMerge {

    fun merge(
        local: List<TaskSyncRecord>,
        remote: List<TaskSyncRecord>,
        strategy: SyncConflictStrategy,
    ): MergeOutcome {
        val localById = local.associateBy { it.syncId }
        val remoteById = remote.associateBy { it.syncId }

        val merged = ArrayList<TaskSyncRecord>(localById.size + remoteById.size)
        val remoteWinners = ArrayList<TaskSyncRecord>()
        var uploaded = 0
        var conflicts = 0

        // Sorting the ids keeps the uploaded bytes identical on both devices, so an
        // upload that changes nothing else does not look like a new revision.
        for (syncId in (localById.keys + remoteById.keys).sorted()) {
            val localRow = localById[syncId]
            val remoteRow = remoteById[syncId]

            // A record is a full row, so any difference - including a stamp written by the
            // other device - is a version both sides really hold. Counting it as a conflict
            // is what keeps the newer stamp travelling instead of being swallowed as "same".
            if (localRow != null && remoteRow != null && localRow != remoteRow) conflicts++

            val remoteWon: Boolean
            val winner: TaskSyncRecord
            when {
                localRow == null -> {
                    winner = remoteRow!!
                    remoteWon = true
                }
                remoteRow == null -> {
                    winner = localRow
                    remoteWon = false
                }
                else -> {
                    remoteWon = when (strategy) {
                        SyncConflictStrategy.PreferLocal -> false
                        SyncConflictStrategy.PreferRemote -> true
                        SyncConflictStrategy.LastWriteWins -> beats(remoteRow, localRow)
                    }
                    winner = if (remoteWon) remoteRow else localRow
                }
            }
            merged += winner

            if (remoteRow != winner) uploaded++

            // A local winner is already in the table; writing it back would only churn the
            // store, and the store's expectedLocal guard exists to catch real edits.
            if (remoteWon && localRow != winner) remoteWinners += winner
        }

        return MergeOutcome(
            merged = merged,
            remoteWinners = remoteWinners,
            uploaded = uploaded,
            conflicts = conflicts,
        )
    }

    /**
     * Whether [candidate] is the later write, as a total order: timestamp, then author, then
     * a canonical form of the content. Both devices compute it identically, so an exact
     * timestamp tie still converges on the same row instead of each keeping its own.
     */
    private fun beats(candidate: TaskSyncRecord, incumbent: TaskSyncRecord): Boolean {
        if (candidate.updatedAt != incumbent.updatedAt) {
            return candidate.updatedAt > incumbent.updatedAt
        }
        if (candidate.updatedBy != incumbent.updatedBy) {
            return candidate.updatedBy > incumbent.updatedBy
        }
        return candidate.comparisonKey() > incumbent.comparisonKey()
    }
}

/**
 * Canonical text of every content field, used only to break a tie the clock and the author
 * could not break. updatedAt/updatedBy are excluded because [TaskSyncMerge.beats] only gets
 * here when both are equal on the two rows.
 *
 * Each field is length-prefixed, so two different rows can never produce the same key; a
 * separator-based join could collide on text the user actually typed, and a collision would
 * let the two devices keep different winners forever.
 */
internal fun TaskSyncRecord.comparisonKey(): String = buildString {
    appendField(syncId)
    appendField(title)
    appendField(notes)
    appendField(dueAt?.toString())
    appendField(allDay.toString())
    appendField(importance.toString())
    appendField(reminderAt?.toString())
    appendField(rrule)
    appendField(doneAt?.toString())
    appendField(sortOrder.toString())
    appendField(createdAt.toString())
    appendField(deletedAt?.toString())
}

private fun StringBuilder.appendField(value: String?) {
    if (value == null) {
        append("-\u001f")
        return
    }
    append('+').append(value.length).append('#').append(value).append('\u001f')
}
