package com.lwq.baoku.core.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The pure merge: everything that decides which of two versions of one syncId survives.
 *
 * The tests that matter most here are the small ones. A merge that only handles "one side edited
 * the text" converges, but a merge that treats "same text, later stamp" as identical leaves the
 * newer stamp stuck on the device that wrote it, and a merge that breaks a full tie differently on
 * each device never converges at all.
 */
class TaskSyncMergeTest {

    @Test
    fun aLaterStampWinsEvenWhenTheContentIsIdentical() {
        val local = syncRecord("a", updatedAt = 2_000L, updatedBy = "device-a")
        val remote = syncRecord("a", updatedAt = 1_000L, updatedBy = "device-b")

        val outcome = TaskSyncMerge.merge(listOf(local), listOf(remote), SyncConflictStrategy.LastWriteWins)

        // Both sides hold a different version, so this is a conflict, and the local winner has to
        // travel: skipping the upload because "the task looks the same" would freeze the stamp.
        assertEquals(1, outcome.conflicts)
        assertEquals(1, outcome.uploaded)
        assertEquals(0, outcome.downloaded)
        assertEquals(local, outcome.merged.single())
        assertTrue(outcome.remoteWinners.isEmpty())
    }

    @Test
    fun anAuthorBreakArbitratesTwoRowsWithTheSameTimestampOnBothDevices() {
        val local = syncRecord("a", updatedAt = 5_000L, updatedBy = "device-a")
        val remote = syncRecord("a", updatedAt = 5_000L, updatedBy = "device-b")

        val forward = TaskSyncMerge.merge(listOf(local), listOf(remote), SyncConflictStrategy.LastWriteWins)
        val backward = TaskSyncMerge.merge(listOf(remote), listOf(local), SyncConflictStrategy.LastWriteWins)

        assertEquals(remote, forward.merged.single())
        assertEquals(remote, backward.merged.single())
        assertEquals(1, forward.conflicts)
        assertEquals(1, backward.conflicts)
    }

    @Test
    fun aCompleteTieOnStampAndAuthorIsBrokenTheSameWayOnBothDevices() {
        val left = syncRecord("a", title = "alpha", updatedAt = 7_000L, updatedBy = "device-a")
        val right = syncRecord("a", title = "beta", updatedAt = 7_000L, updatedBy = "device-a")

        val forward = TaskSyncMerge.merge(listOf(left), listOf(right), SyncConflictStrategy.LastWriteWins)
        val backward = TaskSyncMerge.merge(listOf(right), listOf(left), SyncConflictStrategy.LastWriteWins)

        assertEquals(forward.merged.single(), backward.merged.single())
        assertEquals(1, forward.conflicts)
        assertEquals(1, backward.conflicts)
    }

    @Test
    fun identicalRowsAreNotAConflictAndCauseNoWrites() {
        val row = syncRecord("a", title = "same", updatedAt = 3_000L)

        val outcome = TaskSyncMerge.merge(listOf(row), listOf(row), SyncConflictStrategy.LastWriteWins)

        assertEquals(0, outcome.conflicts)
        assertEquals(0, outcome.uploaded)
        assertEquals(0, outcome.downloaded)
        assertTrue(outcome.remoteWinners.isEmpty())
        assertEquals(row, outcome.merged.single())
    }

    @Test
    fun preferLocalKeepsTheLocalVersionOfARealConflict() {
        val local = syncRecord("a", title = "mine", updatedAt = 1_000L)
        val remote = syncRecord("a", title = "theirs", updatedAt = 9_000L)

        val outcome = TaskSyncMerge.merge(listOf(local), listOf(remote), SyncConflictStrategy.PreferLocal)

        assertEquals(local, outcome.merged.single())
        assertEquals(1, outcome.conflicts)
        assertEquals(1, outcome.uploaded)
        assertEquals(0, outcome.downloaded)
    }

    @Test
    fun preferRemoteTakesTheRemoteVersionAndReportsItAsDownloaded() {
        val local = syncRecord("a", title = "mine", updatedAt = 9_000L)
        val remote = syncRecord("a", title = "theirs", updatedAt = 1_000L)

        val outcome = TaskSyncMerge.merge(listOf(local), listOf(remote), SyncConflictStrategy.PreferRemote)

        assertEquals(remote, outcome.merged.single())
        assertEquals(1, outcome.conflicts)
        assertEquals(0, outcome.uploaded)
        assertEquals(1, outcome.downloaded)
        assertEquals(remote, outcome.remoteWinners.single())
    }

    @Test
    fun aLocalOnlyRowIsUploaded() {
        val local = syncRecord("a")

        val outcome = TaskSyncMerge.merge(listOf(local), emptyList(), SyncConflictStrategy.LastWriteWins)

        assertEquals(1, outcome.uploaded)
        assertEquals(0, outcome.downloaded)
        assertEquals(0, outcome.conflicts)
        assertEquals(local, outcome.merged.single())
    }

    @Test
    fun aRemoteOnlyRowIsDownloaded() {
        val remote = syncRecord("b")

        val outcome = TaskSyncMerge.merge(emptyList(), listOf(remote), SyncConflictStrategy.LastWriteWins)

        assertEquals(0, outcome.uploaded)
        assertEquals(1, outcome.downloaded)
        assertEquals(0, outcome.conflicts)
        assertEquals(remote, outcome.remoteWinners.single())
    }

    @Test
    fun aTombstoneIsAnOrdinaryRowAndSurvivesTheMerge() {
        val local = syncRecord("a", title = "alive", updatedAt = 1_000L)
        val remote = syncRecord("a", title = "alive", updatedAt = 2_000L, deletedAt = 2_000L)

        val outcome = TaskSyncMerge.merge(listOf(local), listOf(remote), SyncConflictStrategy.LastWriteWins)

        assertEquals(2_000L, outcome.merged.single().deletedAt)
        assertEquals(1, outcome.downloaded)
        assertEquals(1, outcome.conflicts)
    }

    @Test
    fun theMergedOrderIsIndependentOfTheInputOrder() {
        val a = syncRecord("a")
        val b = syncRecord("b")
        val c = syncRecord("c")

        val forward = TaskSyncMerge.merge(listOf(a, b), listOf(c), SyncConflictStrategy.LastWriteWins)
        val backward = TaskSyncMerge.merge(listOf(b, a), listOf(c), SyncConflictStrategy.LastWriteWins)

        // Same bytes on both devices, so an upload that adds nothing does not look like a revision.
        assertEquals(forward.merged, backward.merged)
        assertEquals(listOf("a", "b", "c"), forward.merged.map { it.syncId })
    }

    @Test
    fun conflictsNeverCountRowsThatOnlyOneSideHolds() {
        val local = syncRecord("a")
        val remoteLocalOnly = syncRecord("b")

        val outcome = TaskSyncMerge.merge(
            local = listOf(local),
            remote = listOf(remoteLocalOnly),
            strategy = SyncConflictStrategy.LastWriteWins,
        )

        assertEquals(0, outcome.conflicts)
        assertEquals(2, outcome.merged.size)
        // Only the local-only row is new to the remote file; the remote-only row is already there.
        assertEquals(1, outcome.uploaded)
        assertEquals(1, outcome.downloaded)
    }
}
