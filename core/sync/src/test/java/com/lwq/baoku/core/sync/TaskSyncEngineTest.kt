package com.lwq.baoku.core.sync

import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * One sync round, end to end, with the network and the database replaced by in-memory fakes.
 *
 * The interesting question in every test here is not "did it merge" but "which effect was allowed
 * to happen, and in which order". Three of them are load-bearing:
 *
 * - the local guard runs even when the remote contributed nothing, because the file just read is
 *   the evidence the table has not changed;
 * - the upload happens only after that guard accepted the round;
 * - a remote file that cannot be read in full fails the round before anything is written.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TaskSyncEngineTest {

    private val fixedNow = 1_750_000_000_000L

    private fun engine(store: RecordingTaskSyncStore, client: FakeWebDavClient) = TaskSyncEngine(
        store = store,
        client = client,
        deviceId = "device-a",
        now = { fixedNow },
    )

    private fun config(strategy: SyncConflictStrategy = SyncConflictStrategy.LastWriteWins) =
        testConfig(strategy)

    @Test
    fun aMissingRemoteFileIsCreatedEvenWhenBothSidesHoldNoTasks() {
        val store = RecordingTaskSyncStore(emptyList())
        val client = FakeWebDavClient(remote = null)

        val result = runBlocking { engine(store, client).sync(config()) }

        assertEquals(1, client.puts.size)
        assertNull(client.puts.single().previous)
        val written = JSONObject(client.puts.single().body)
        assertEquals("lwq-vault.sync.tasks", written.getString("format"))
        assertEquals(1, written.getInt("version"))
        assertEquals("device-a", written.getString("deviceId"))
        assertEquals(fixedNow, written.getLong("generatedAt"))
        assertEquals(0, written.getJSONArray("tasks").length())

        assertEquals(0, result.uploaded)
        assertEquals(0, result.downloaded)
        assertEquals(0, result.conflicts)
        assertEquals(0, result.total)
        assertEquals(fixedNow, result.finishedAt)

        // Creating a file is still a round: the guard had to clear the local table first.
        assertEquals(1, store.applied.size)
        assertTrue(store.lastApplied!!.records.isEmpty())
    }

    @Test
    fun anExistingEmptyRemoteFileIsNotReinitialised() {
        val store = RecordingTaskSyncStore(emptyList())
        val client = FakeWebDavClient(remote = remoteFileOf(emptyList()))

        val result = runBlocking { engine(store, client).sync(config()) }

        assertEquals(0, client.puts.size)
        assertEquals(0, result.total)
        assertEquals(1, store.applied.size)
    }

    @Test
    fun aRemoteFileThatAlreadyHoldsEveryTaskIsNotWrittenAgain() {
        val local = listOf(syncRecord("a", title = "买牛奶", updatedAt = 5_000L))
        val store = RecordingTaskSyncStore(local)
        val client = FakeWebDavClient(remote = remoteFileOf(local))

        val result = runBlocking { engine(store, client).sync(config()) }

        assertEquals(0, client.puts.size)
        assertEquals(0, result.uploaded)
        assertEquals(0, result.downloaded)
        assertEquals(0, result.conflicts)
        assertEquals(1, result.total)
        assertEquals(1, store.applied.size)
    }

    @Test
    fun aNewLocalTaskIsUploadedWithIfMatchAgainstTheEtagJustRead() {
        val shared = syncRecord("a", updatedAt = 1_000L)
        val store = RecordingTaskSyncStore(listOf(shared, syncRecord("b")))
        val client = FakeWebDavClient(remote = remoteFileOf(listOf(shared)))

        val result = runBlocking { engine(store, client).sync(config()) }

        assertEquals(1, result.uploaded)
        assertEquals(0, result.downloaded)
        assertEquals(2, result.total)
        val put = client.puts.single()
        assertEquals("\"etag-remote\"", put.previous!!.etag)
        assertEquals(2, JSONObject(put.body).getJSONArray("tasks").length())
    }

    @Test
    fun aRemoteWinnerReachesTheStoreThroughTheGuardBeforeAnyUpload() {
        val localRow = syncRecord("a", title = "mine", updatedAt = 1_000L)
        val remoteRow = syncRecord("a", title = "theirs", updatedAt = 9_000L)
        val store = RecordingTaskSyncStore(listOf(localRow))
        val client = FakeWebDavClient(remote = remoteFileOf(listOf(remoteRow)))

        val result = runBlocking { engine(store, client).sync(config()) }

        assertEquals(1, result.downloaded)
        assertEquals(1, result.conflicts)
        // The remote already holds the winner, so there is nothing to write back.
        assertEquals(0, result.uploaded)
        assertEquals(0, client.puts.size)
        assertEquals(listOf(remoteRow), store.lastApplied!!.records)
        assertEquals(listOf(localRow), store.lastApplied!!.expectedLocal)
        assertEquals(remoteRow, store.local.single())
    }

    @Test
    fun anEmptyWinnerListStillGoesThroughTheLocalGuard() {
        val local = listOf(syncRecord("a"))
        val store = RecordingTaskSyncStore(local)
        val client = FakeWebDavClient(remote = remoteFileOf(emptyList()))

        runBlocking { engine(store, client).sync(config()) }

        assertEquals(1, store.applied.size)
        assertTrue(store.lastApplied!!.records.isEmpty())
        assertEquals(local, store.lastApplied!!.expectedLocal)
        assertEquals(1, client.puts.size)
    }

    @Test
    fun aRoundRejectedByTheLocalGuardIsNeverUploaded() {
        val local = listOf(syncRecord("a"))
        val store = RecordingTaskSyncStore(local)
        val refusal = IllegalStateException("本地待办在同步期间发生变化，请重试")
        store.guardFailure = refusal
        val client = FakeWebDavClient(remote = remoteFileOf(emptyList()))

        val failure = expectFailure { runBlocking { engine(store, client).sync(config()) } }

        assertEquals(refusal, failure)
        assertEquals(1, store.applied.size)
        assertEquals(0, client.puts.size)
    }

    @Test
    fun aRemoteFileFromANewerVersionFailsBeforeTheLocalTableIsTouched() {
        val newer = JSONObject(TaskSnapshot.encode(emptyList(), deviceId = "device-b", generatedAt = 1L))
        newer.put("version", 2)
        val store = RecordingTaskSyncStore(listOf(syncRecord("a")))
        val client = FakeWebDavClient(remote = RemoteFile(body = newer.toString(), etag = null))

        expectFailure { runBlocking { engine(store, client).sync(config()) } }

        assertEquals(1, store.prepareCalls)
        assertEquals(0, store.applied.size)
        assertEquals(0, client.puts.size)
    }

    @Test
    fun aTombstoneTravelsInTheUploadedSnapshot() {
        val tombstone = syncRecord(
            syncId = "a",
            title = "买牛奶",
            createdAt = 1_000L,
            updatedAt = 2_000L,
            deletedAt = 2_000L,
        )
        val store = RecordingTaskSyncStore(listOf(tombstone))
        val client = FakeWebDavClient(remote = null)

        val result = runBlocking { engine(store, client).sync(config()) }

        assertEquals(1, result.total)
        assertEquals(1, result.uploaded)
        val row = JSONObject(client.puts.single().body).getJSONArray("tasks").getJSONObject(0)
        assertEquals(2_000L, row.getLong("deletedAt"))
    }

    @Test
    fun anInvalidConfigurationIsRejectedBeforeAnyRequest() {
        val store = RecordingTaskSyncStore(emptyList())
        val client = FakeWebDavClient(remote = null)

        expectFailure {
            runBlocking {
                engine(store, client).sync(
                    WebDavConfig(url = "http://dav.example.com/tasks.json", username = "u", password = "p"),
                )
            }
        }

        assertTrue(client.gets.isEmpty())
        assertEquals(0, store.prepareCalls)
    }

    @Test
    fun statisticsReportUploadsDownloadsConflictsAndTheMergedTotal() {
        val sharedLocal = syncRecord("a", title = "A2", updatedAt = 2_000L)
        val sharedRemote = syncRecord("a", title = "A1", updatedAt = 1_000L)
        val remoteOnly = syncRecord("b")
        val localOnly = syncRecord("c")
        val store = RecordingTaskSyncStore(listOf(sharedLocal, localOnly))
        val client = FakeWebDavClient(remote = remoteFileOf(listOf(sharedRemote, remoteOnly)))

        val result = runBlocking { engine(store, client).sync(config()) }

        assertEquals(2, result.uploaded)
        assertEquals(1, result.downloaded)
        assertEquals(1, result.conflicts)
        assertEquals(3, result.total)
        assertEquals(1, client.puts.size)
    }

    @Test
    fun preferRemoteOverwritesTheLocalRowAndWritesNothingBack() {
        val localRow = syncRecord("a", title = "mine", updatedAt = 9_000L)
        val remoteRow = syncRecord("a", title = "theirs", updatedAt = 1_000L)
        val store = RecordingTaskSyncStore(listOf(localRow))
        val client = FakeWebDavClient(remote = remoteFileOf(listOf(remoteRow)))

        val result = runBlocking { engine(store, client).sync(config(SyncConflictStrategy.PreferRemote)) }

        assertEquals(remoteRow, store.local.single())
        assertEquals(1, result.downloaded)
        assertEquals(0, result.uploaded)
        assertEquals(0, client.puts.size)
    }

    @Test
    fun aReadFailureStopsTheRoundBeforeTheLocalTableIsTouched() {
        val store = RecordingTaskSyncStore(listOf(syncRecord("a")))
        val client = FakeWebDavClient(remote = null)
        client.getFailure = IOException("连接已断开")

        expectFailure { runBlocking { engine(store, client).sync(config()) } }

        assertEquals(0, store.applied.size)
        assertEquals(0, client.puts.size)
    }

    @Test
    fun aWriteConflictIsReportedAfterTheLocalTableWasAlreadyUpdated() {
        val localRow = syncRecord("a", updatedAt = 1_000L)
        val store = RecordingTaskSyncStore(listOf(localRow))
        val client = FakeWebDavClient(remote = remoteFileOf(emptyList()))
        client.putFailure = WebDavConflictException("远端同步文件已被其他设备修改，请重新同步")

        val failure = expectFailure { runBlocking { engine(store, client).sync(config()) } }

        assertTrue(failure is WebDavConflictException)
        // The order is deliberate: the local winner is committed first, and the upload is the
        // step that fails, so the next round simply re-merges the same rows.
        assertEquals(1, store.applied.size)
        assertEquals(1, client.puts.size)
    }

    @Test
    fun checkReadsAndParsesTheRemoteFileWithoutWritingAnything() {
        val store = RecordingTaskSyncStore(listOf(syncRecord("a")))
        val client = FakeWebDavClient(remote = remoteFileOf(listOf(syncRecord("b"))))

        runBlocking { engine(store, client).check(config()) }

        assertEquals(1, client.gets.size)
        assertEquals(0, client.puts.size)
        assertEquals(0, store.prepareCalls)
        assertEquals(0, store.applied.size)
    }

    @Test
    fun checkAcceptsAMissingRemoteFileWithoutCreatingIt() {
        val store = RecordingTaskSyncStore(emptyList())
        val client = FakeWebDavClient(remote = null)

        runBlocking { engine(store, client).check(config()) }

        assertEquals(0, client.puts.size)
        assertEquals(0, store.prepareCalls)
    }

    @Test
    fun checkFailsOnARemoteFileItCannotParse() {
        val store = RecordingTaskSyncStore(emptyList())
        val client = FakeWebDavClient(remote = RemoteFile(body = "not a snapshot", etag = null))

        expectFailure { runBlocking { engine(store, client).check(config()) } }

        assertEquals(0, client.puts.size)
        assertEquals(0, store.prepareCalls)
    }

    private fun expectFailure(block: () -> Unit): Exception {
        try {
            block()
        } catch (error: Exception) {
            return error
        }
        fail("expected the call to fail")
        throw AssertionError("unreachable")
    }
}
