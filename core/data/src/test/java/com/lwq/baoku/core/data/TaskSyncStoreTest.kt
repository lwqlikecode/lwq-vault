package com.lwq.baoku.core.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.lwq.baoku.core.database.LwqDatabase
import com.lwq.baoku.core.database.TaskEntity
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Behaviour of [RoomTaskSyncStore] against a real Room database on the local JVM.
 *
 * The store is the only place where "what the engine read" and "what the table holds" are
 * compared, so these tests are about two promises rather than about SQL: the snapshot a round
 * uploads names ids the database really carries, and a round whose snapshot no longer matches
 * writes nothing at all.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TaskSyncStoreTest {

    private lateinit var db: LwqDatabase
    private lateinit var store: RoomTaskSyncStore

    /**
     * Deterministic sync ids, handed out in call order. An empty deque makes a second stamp of
     * an already stamped row fail loudly instead of silently minting a second identity.
     */
    private val ids = ArrayDeque<String>()

    @Before
    fun setUp() {
        db = openDatabase()
        ids.addAll(listOf("sync-1", "sync-2", "sync-3", "sync-4"))
        store = RoomTaskSyncStore(db, newSyncId = { ids.removeFirst() })
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun openDatabase(): LwqDatabase = Room.inMemoryDatabaseBuilder(
        ApplicationProvider.getApplicationContext<Context>(),
        LwqDatabase::class.java,
    ).allowMainThreadQueries().build()

    // ---- prepareForSync -------------------------------------------------------

    @Test
    fun prepareForSyncStampsEveryRowAndReturnsTheWholeTable() = runBlocking {
        seed(title = "first", sortOrder = 1024L)
        seed(title = "second", sortOrder = 2048L, deletedAt = T0 + 1L)
        seed(title = "third", sortOrder = 3072L, doneAt = T0 + 2L)

        val snapshot = store.prepareForSync()

        assertEquals(
            "a tombstone is the only way a delete reaches another device, so it is in scope",
            listOf("first", "second", "third"),
            snapshot.map { it.title },
        )
        assertEquals(listOf("sync-1", "sync-2", "sync-3"), snapshot.map { it.syncId })
        assertEquals(
            "the ids in the returned records are the ids the table now stores",
            listOf("sync-1", "sync-2", "sync-3"),
            db.taskDao().allForSync().map { it.syncId },
        )
    }

    @Test
    fun prepareForSyncLeavesBusinessTimestampsAlone() = runBlocking {
        val id = seed(
            title = "unchanged",
            notes = "keep",
            dueAt = T0 + 60_000L,
            importance = 2,
            reminderAt = T0 + 30_000L,
            rrule = "FREQ=DAILY",
            sortOrder = 4096L,
            createdAt = T0 - 5_000L,
            updatedAt = T0 - 1_000L,
            updatedBy = "device-b",
            deletedAt = T0 + 7L,
        )

        val record = store.prepareForSync().single()

        assertEquals("sync-1", record.syncId)
        assertEquals("joining a sync round is not a content change", T0 - 5_000L, record.createdAt)
        assertEquals(T0 - 1_000L, record.updatedAt)
        assertEquals("device-b", record.updatedBy)
        assertEquals(T0 + 7L, record.deletedAt)
        assertEquals("unchanged", record.title)
        assertEquals("keep", record.notes)
        assertEquals(T0 + 60_000L, record.dueAt)
        assertEquals(2, record.importance)
        assertEquals(T0 + 30_000L, record.reminderAt)
        assertEquals("FREQ=DAILY", record.rrule)
        assertEquals(4096L, record.sortOrder)

        val stored = db.taskDao().allForSync().single()
        assertEquals(id, stored.id)
        assertEquals("sync-1", stored.syncId)
        assertEquals(T0 - 5_000L, stored.createdAt)
        assertEquals(T0 - 1_000L, stored.updatedAt)
        assertEquals(T0 + 7L, stored.deletedAt)
    }

    @Test
    fun secondPrepareKeepsTheIdsItAlreadyHandedOut() = runBlocking {
        seed(title = "first", sortOrder = 1024L)
        seed(title = "second", sortOrder = 2048L)

        val first = store.prepareForSync()
        // Rows that already carry an id are not re-stamped, so this keeps the generator intact.
        val second = store.prepareForSync()

        assertEquals(first, second)
        assertEquals(
            "the first round consumed two ids; the second round must consume none",
            listOf("sync-3", "sync-4"),
            ids.toList(),
        )
    }

    @Test
    fun prepareForSyncStampsOnlyTheRowsThatNeverSynced() = runBlocking {
        seed(title = "already synced", syncId = "kept-forever", sortOrder = 1024L)
        seed(title = "brand new", sortOrder = 2048L)

        val snapshot = store.prepareForSync()

        assertEquals(listOf("kept-forever", "sync-1"), snapshot.map { it.syncId })
        assertEquals(
            "exactly one uuid was needed, so the rest of the queue is untouched",
            listOf("sync-2", "sync-3", "sync-4"),
            ids.toList(),
        )
    }

    // ---- applyRemote: the optimistic guard ------------------------------------

    @Test
    fun emptyRemotePayloadStillComparesTheSnapshot() = runBlocking {
        val id = seed(title = "milk", sortOrder = 1024L)
        val snapshot = store.prepareForSync()
        editTitleThroughTheUiPath(id, "milk, edited during sync")

        val failure = localChanged { store.applyRemote(emptyList(), snapshot) }

        assertEquals(RoomTaskSyncStore.LOCAL_CHANGED_MESSAGE, failure.message)
        assertEquals(
            "an empty payload is still a claim about the local table; the edit must survive",
            "milk, edited during sync",
            db.taskDao().allForSync().single().title,
        )
    }

    @Test
    fun emptyRemotePayloadOnAnUnchangedTableWritesNothing() = runBlocking {
        seed(title = "first", sortOrder = 1024L)
        seed(title = "second", sortOrder = 2048L)
        seed(title = "tombstone", sortOrder = 3072L, deletedAt = T0)
        val snapshot = store.prepareForSync()
        val before = db.taskDao().allForSync()

        store.applyRemote(emptyList(), snapshot)

        assertEquals(
            "the whole table, tombstones included, is unchanged row for row",
            before,
            db.taskDao().allForSync(),
        )
    }

    @Test
    fun aRowCreatedDuringTheRoundAbortsTheApply() = runBlocking {
        val id = seed(title = "existing", sortOrder = 1024L)
        val snapshot = store.prepareForSync()
        // A task the user created while the round was talking to the network: no sync id yet,
        // so it cannot equal anything in the snapshot.
        seed(title = "created during sync", sortOrder = 2048L)

        val failure = localChanged {
            store.applyRemote(
                listOf(record(syncId = "sync-1", title = "renamed by the peer")),
                snapshot,
            )
        }

        assertEquals(RoomTaskSyncStore.LOCAL_CHANGED_MESSAGE, failure.message)
        val rows = db.taskDao().allForSync()
        assertEquals(2, rows.size)
        assertEquals(
            "the remote winner must not reach the table of a stale round",
            "existing",
            rows.single { it.id == id }.title,
        )
        assertNull(
            "the new row is left exactly as the UI wrote it, still waiting for its own round",
            rows.single { it.title == "created during sync" }.syncId,
        )
    }

    @Test
    fun aRowPurgedDuringTheRoundAbortsTheApply() = runBlocking {
        seed(title = "live", sortOrder = 1024L)
        seed(title = "tombstone", sortOrder = 2048L, deletedAt = T0)
        val snapshot = store.prepareForSync()
        val before = db.taskDao().allForSync()
        // The retention window can drop a tombstone while the round is in flight.
        db.taskDao().purgeDeletedBefore(T0 + 1L)

        val failure = localChanged { store.applyRemote(emptyList(), snapshot) }

        assertEquals(RoomTaskSyncStore.LOCAL_CHANGED_MESSAGE, failure.message)
        assertEquals(
            "the guard runs before any write, and the purge is not undone by it",
            before.filter { it.deletedAt == null },
            db.taskDao().allForSync(),
        )
    }

    @Test
    fun aRowDeletedDuringTheRoundAbortsTheApply() = runBlocking {
        val id = seed(title = "milk", sortOrder = 1024L)
        val snapshot = store.prepareForSync()
        db.taskDao().softDelete(id, T0 + 5L)

        val failure = localChanged { store.applyRemote(emptyList(), snapshot) }

        assertEquals(RoomTaskSyncStore.LOCAL_CHANGED_MESSAGE, failure.message)
        assertEquals(T0 + 5L, db.taskDao().allForSync().single().deletedAt)
    }

    @Test
    fun aSnapshotThatMissesALocalRowAbortsTheApply() = runBlocking {
        // The engine handed over a snapshot that lacks a row the table already holds. Even a
        // payload that says nothing about it must be refused, because uploading the merged file
        // afterwards would silently drop the row from every other device.
        seed(title = "invisible to the snapshot", sortOrder = 1024L)
        store.prepareForSync()

        val failure = localChanged {
            store.applyRemote(listOf(record(syncId = "remote-1", title = "peer")), emptyList())
        }

        assertEquals(RoomTaskSyncStore.LOCAL_CHANGED_MESSAGE, failure.message)
        assertEquals(
            listOf("invisible to the snapshot"),
            db.taskDao().allForSync().map { it.title },
        )
    }

    // ---- applyRemote: the write itself --------------------------------------

    @Test
    fun remoteRowWithAnUnknownSyncIdIsInsertedWithAFreshLocalKey() = runBlocking {
        val snapshot = store.prepareForSync()

        store.applyRemote(
            listOf(
                record(
                    syncId = "remote-1",
                    title = "from the peer",
                    notes = "carried over",
                    dueAt = T0 + 3_600_000L,
                    allDay = true,
                    importance = 3,
                    reminderAt = T0 + 3_000_000L,
                    rrule = "FREQ=WEEKLY",
                    doneAt = T0 + 10L,
                    sortOrder = 5120L,
                    createdAt = T0 - 60_000L,
                    updatedAt = T0 - 30_000L,
                    updatedBy = "device-b",
                ),
            ),
            snapshot,
        )

        val stored = db.taskDao().allForSync().single()
        assertTrue("a remote row must not choose the local auto-increment key", stored.id > 0L)
        assertEquals("remote-1", stored.syncId)
        assertEquals("from the peer", stored.title)
        assertEquals("carried over", stored.notes)
        assertEquals(T0 + 3_600_000L, stored.dueAt)
        assertTrue(stored.allDay)
        assertEquals(3, stored.importance)
        assertEquals(T0 + 3_000_000L, stored.reminderAt)
        assertEquals("FREQ=WEEKLY", stored.rrule)
        assertEquals(T0 + 10L, stored.doneAt)
        assertEquals(5120L, stored.sortOrder)
        assertEquals(T0 - 60_000L, stored.createdAt)
        assertEquals(T0 - 30_000L, stored.updatedAt)
        assertEquals("device-b", stored.updatedBy)
    }

    @Test
    fun remoteWinnerKeepsTheLocalPrimaryKeyAndReplacesTheWholeRow() = runBlocking {
        val id = seed(
            title = "local title",
            notes = "local notes",
            sortOrder = 1024L,
            createdAt = T0 - 90_000L,
            updatedAt = T0 - 90_000L,
        )
        val snapshot = store.prepareForSync()

        store.applyRemote(
            listOf(
                record(
                    syncId = "sync-1",
                    title = "peer title",
                    notes = "peer notes",
                    importance = 1,
                    sortOrder = 6144L,
                    createdAt = T0 - 90_000L,
                    updatedAt = T0,
                    updatedBy = "device-b",
                ),
            ),
            snapshot,
        )

        val stored = db.taskDao().allForSync().single()
        assertEquals(
            "calendar links, reminders and the open screen all point at this key",
            id,
            stored.id,
        )
        assertEquals("peer title", stored.title)
        assertEquals("peer notes", stored.notes)
        assertEquals(1, stored.importance)
        assertEquals(6144L, stored.sortOrder)
        assertEquals(T0 - 90_000L, stored.createdAt)
        assertEquals(T0, stored.updatedAt)
        assertEquals("device-b", stored.updatedBy)
    }

    @Test
    fun aRemoteTombstoneHidesTheLocalRowAndKeepsTheRowItself() = runBlocking {
        val id = seed(title = "delete me remotely", sortOrder = 1024L)
        val snapshot = store.prepareForSync()

        store.applyRemote(
            listOf(snapshot.single().copy(deletedAt = T0 + 999L, updatedAt = T0 + 999L)),
            snapshot,
        )

        assertTrue("a tombstone is hidden from the UI", db.taskDao().allActive().isEmpty())
        val stored = db.taskDao().allForSync().single()
        assertEquals(id, stored.id)
        assertEquals(T0 + 999L, stored.deletedAt)
        assertEquals(
            "the row survives as the record of the delete",
            "delete me remotely",
            stored.title,
        )
    }

    @Test
    fun aRemoteRestoreBringsALocalTombstoneBack() = runBlocking {
        val id = seed(title = "restored elsewhere", sortOrder = 1024L, deletedAt = T0 - 5L)
        val snapshot = store.prepareForSync()
        assertEquals(T0 - 5L, snapshot.single().deletedAt)

        store.applyRemote(
            listOf(snapshot.single().copy(deletedAt = null, updatedAt = T0 + 1L)),
            snapshot,
        )

        val stored = db.taskDao().allActive().single()
        assertEquals(id, stored.id)
        assertNull(stored.deletedAt)
        assertEquals(
            "the row is updated in place, not duplicated next to its tombstone",
            listOf(id),
            db.taskDao().allForSync().map { it.id },
        )
    }

    @Test
    fun rowsThePayloadDoesNotMentionAreLeftAlone() = runBlocking {
        seed(title = "untouched", sortOrder = 1024L)
        seed(title = "peer wins this one", sortOrder = 2048L)
        val snapshot = store.prepareForSync()

        store.applyRemote(
            listOf(snapshot.single { it.title == "peer wins this one" }.copy(title = "renamed")),
            snapshot,
        )

        assertEquals(
            "the engine owns the merge; the store may not delete what the payload omits",
            listOf("untouched", "renamed"),
            db.taskDao().allForSync().map { it.title },
        )
    }

    @Test
    fun aPayloadThatRepeatsASyncIdAppliesOnce() = runBlocking {
        val snapshot = store.prepareForSync()

        store.applyRemote(
            listOf(
                record(syncId = "remote-1", title = "older"),
                record(syncId = "remote-1", title = "newer", updatedAt = T0 + 1L),
            ),
            snapshot,
        )

        val stored = db.taskDao().allForSync().single()
        assertEquals("later occurrence wins", "newer", stored.title)
        assertEquals("remote-1", stored.syncId)
    }

    @Test
    fun aRoundThatDownloadsNothingStillKeepsTheIdsItGenerated() = runBlocking {
        seed(title = "local only", sortOrder = 1024L)
        val snapshot = store.prepareForSync()

        // Nothing to download: the local record is the winner and travels up instead.
        store.applyRemote(emptyList(), snapshot)

        val stored = db.taskDao().allForSync().single()
        assertEquals("sync-1", stored.syncId)
        assertNotEquals("a sync id is never the local row id", stored.id.toString(), stored.syncId)
    }

    // ---- helpers -------------------------------------------------------------

    /**
     * Runs a round that must be refused, and hands back the refusal.
     *
     * The explicit `AssertionError` cannot be swallowed by the `catch` below: a round that
     * wrongly succeeded still fails the test.
     */
    private suspend fun localChanged(block: suspend () -> Unit): IllegalStateException = try {
        block()
        throw AssertionError("expected the optimistic guard to refuse this round")
    } catch (error: IllegalStateException) {
        error
    }

    private suspend fun seed(
        title: String,
        syncId: String? = null,
        notes: String = "",
        dueAt: Long? = null,
        allDay: Boolean = false,
        importance: Int = 0,
        reminderAt: Long? = null,
        rrule: String? = null,
        doneAt: Long? = null,
        sortOrder: Long = 1024L,
        createdAt: Long = T0 - 60_000L,
        updatedAt: Long = T0 - 60_000L,
        updatedBy: String = "local",
        deletedAt: Long? = null,
    ): Long = db.taskDao().insert(
        TaskEntity(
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
        ),
    )

    /** What an edit screen writes: the column-targeted path the repository uses. */
    private suspend fun editTitleThroughTheUiPath(id: Long, title: String) {
        val row = db.taskDao().byId(id)!!
        db.taskDao().updateContent(
            id = id,
            title = title,
            notes = row.notes,
            dueAt = row.dueAt,
            allDay = row.allDay,
            importance = row.importance,
            reminderAt = row.reminderAt,
            rrule = row.rrule,
            doneAt = row.doneAt,
            sortOrder = row.sortOrder,
            createdAt = row.createdAt,
            updatedAt = row.updatedAt + 1L,
        )
    }

    private fun record(
        syncId: String,
        title: String = "task",
        notes: String = "",
        dueAt: Long? = null,
        allDay: Boolean = false,
        importance: Int = 0,
        reminderAt: Long? = null,
        rrule: String? = null,
        doneAt: Long? = null,
        sortOrder: Long = 1024L,
        createdAt: Long = T0 - 60_000L,
        updatedAt: Long = T0,
        updatedBy: String = "device-b",
        deletedAt: Long? = null,
    ) = TaskSyncRecord(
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

    private companion object {
        /** A fixed instant, so "did a business timestamp move" is a real question. */
        const val T0 = 1_700_000_000_000L
    }
}
