package com.lwq.baoku.core.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.lwq.baoku.core.database.LwqDatabase
import com.lwq.baoku.core.database.TaskEntity
import com.lwq.baoku.core.data.model.Importance
import com.lwq.baoku.core.data.model.Task
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.first
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.ZoneId

/**
 * Behaviour of [RoomTaskRepository] against a real Room database running on the local
 * JVM. Every assertion goes through the repository's public surface, so the tests survive
 * a rewrite of the DAO SQL as long as the visible behaviour stays the same.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RoomTaskRepositoryTest {

    private lateinit var db: LwqDatabase
    private lateinit var repo: RoomTaskRepository

    /** Every database this test opened, so teardown closes all of them. */
    private val openDatabases = ArrayList<LwqDatabase>()

    /**
     * Fixed, manually advanced clock. Wall-clock `Instant.now()` would make "did
     * updatedAt refresh" untestable, because two calls can land in the same millisecond.
     */
    private var clock: Long = 1_700_000_000_000L

    @Before
    fun setUp() {
        db = openDatabase()
        repo = repositoryOver(db)
    }

    @After
    fun tearDown() {
        openDatabases.forEach { it.close() }
        openDatabases.clear()
    }

    private fun openDatabase(): LwqDatabase {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val created = Room.inMemoryDatabaseBuilder(context, LwqDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        openDatabases += created
        return created
    }

    /** A second, empty database, for import tests that must not collide with their source. */
    private fun emptyRepository(): RoomTaskRepository = repositoryOver(openDatabase())

    private fun repositoryOver(database: LwqDatabase) = RoomTaskRepository(
        dao = database.taskDao(),
        zone = ZoneId.of("UTC"),
        now = { Instant.ofEpochMilli(clock) },
    )

    private fun tick() {
        clock += 1_000L
    }

    // ---- 1. soft delete hides a task from the detail lookup --------------------

    @Test
    fun observeByIdShowsLiveTaskAndHidesSoftDeletedOne() = runBlocking {
        val id = repo.create(title = "milk")

        assertEquals("milk", repo.observeById(id).first()?.title)

        tick()
        repo.delete(id)

        assertNull(
            "a soft-deleted row is a sync tombstone; the detail screen must not render it",
            repo.observeById(id).first(),
        )
    }

    // ---- 2. update must not silently rewrite the sync columns ----------------

    @Test
    fun updateDoesNotResurrectSoftDeletedTask() = runBlocking {
        val id = repo.create(title = "milk")
        // Exactly what a detail screen holds when it was opened before the delete.
        val stale = repo.observeById(id).first()!!

        tick()
        repo.delete(id)

        tick()
        repo.update(stale.copy(title = "milk, edited"))

        assertNull(
            "editing from a pre-delete snapshot must not clear deletedAt",
            repo.observeById(id).first(),
        )

        // Bring the row back the way the undo path does and read it through the repository
        // again: the deleted title is what must survive, not the edit that lost the race. An
        // observeById-only assertion would pass even if the stale title had been written.
        db.taskDao().restore(id, clock)
        assertEquals("milk", repo.observeById(id).first()?.title)
    }

    @Test
    fun updateKeepsForeignUpdatedByAndRefreshesUpdatedAt() = runBlocking {
        // updatedBy is a sync column the domain model deliberately does not expose, so the
        // row is seeded and read back through the DAO; the edit itself goes through the
        // repository like every other assertion here.
        val id = db.taskDao().insert(
            TaskEntity(
                title = "from a peer device",
                sortOrder = 1024L,
                createdAt = clock,
                updatedAt = clock,
                updatedBy = "device-b",
            ),
        )
        val stored = repo.observeById(id).first()!!

        tick()
        repo.update(stored.copy(title = "from a peer device, edited"))

        val reloaded = repo.observeById(id).first()!!
        assertEquals("from a peer device, edited", reloaded.title)
        assertEquals(
            "updatedAt is the one timestamp the edit is allowed to move",
            Instant.ofEpochMilli(clock),
            reloaded.updatedAt,
        )
        assertEquals(
            "a local edit must not claim the row was written by 'local'",
            "device-b",
            db.taskDao().byId(id)?.updatedBy,
        )
    }

    // ---- 3. the create channel carries reminder + recurrence into the row ----

    @Test
    fun createStoresReminderAndRule() = runBlocking {
        val reminder = Instant.ofEpochMilli(clock + 3_600_000L)

        val id = repo.create(
            title = "standup",
            reminderAt = reminder,
            rrule = "FREQ=DAILY;COUNT=7",
        )

        val stored = repo.observeById(id).first()!!
        assertEquals(reminder, stored.reminderAt)
        assertEquals("FREQ=DAILY;COUNT=7", stored.rrule)
    }

    @Test
    fun exportImportRoundTripKeepsReminderAndRule() = runBlocking {
        val reminder = Instant.ofEpochMilli(clock + 3_600_000L)
        repo.create(title = "standup", reminderAt = reminder, rrule = "FREQ=WEEKLY;BYDAY=MO")

        val json = repo.exportJson()
        val target = emptyRepository()

        assertEquals(ImportOutcome(imported = 1, skipped = 0), target.importJson(json))

        val imported = target.search("standup").first().single()
        assertEquals(reminder, imported.reminderAt)
        assertEquals("FREQ=WEEKLY;BYDAY=MO", imported.rrule)
    }

    // ---- 4. regression guard: search still hides what the rest of the app hides ----

    @Test
    fun searchMatchesLiveTasksOnly() = runBlocking {
        repo.create(title = "buy apples")
        val bananas = repo.create(title = "buy bananas")

        tick()
        repo.delete(bananas)

        assertEquals(
            listOf("buy apples"),
            repo.search("buy").first().map { it.title },
        )
    }

    // ---- 5. compare-and-advance: one period, no whole-row overwrite ----------

    @Test
    fun advanceIfCurrentWritesOnlyTheNextPeriodFields() = runBlocking {
        val id = repo.create(
            title = "standup",
            notes = "keep me",
            dueAt = D1,
            importance = Importance.High,
            reminderAt = R1,
            rrule = "FREQ=DAILY;COUNT=3",
        )
        // Exactly what the completion holds after reading the row.
        val current = repo.observeById(id).first()!!
        tick()

        // Only the three period columns may reach the database; every other field on the
        // argument is a decoy a whole-row write would happily apply.
        val advanced = current.copy(
            dueAt = D2,
            reminderAt = R2,
            rrule = "FREQ=DAILY;COUNT=2",
            title = "decoy title",
            notes = "decoy notes",
            importance = Importance.Low,
            doneAt = D2,
        )

        assertTrue(
            "a snapshot the row still matches must be advanced",
            repo.advanceIfCurrent(current, advanced),
        )

        val after = repo.observeById(id).first()!!
        assertEquals(D2, after.dueAt)
        assertEquals(R2, after.reminderAt)
        assertEquals("FREQ=DAILY;COUNT=2", after.rrule)
        assertEquals(
            "advancing a period is a write, so updatedAt moves to the clock",
            Instant.ofEpochMilli(clock),
            after.updatedAt,
        )
        assertEquals("standup", after.title)
        assertEquals("keep me", after.notes)
        assertEquals(Importance.High, after.importance)
        assertNull("advancing must never complete the row", after.doneAt)
    }

    @Test
    fun advanceIfCurrentRefusesARowThatIsAlreadyDone() = runBlocking {
        val id = repo.create(
            title = "standup",
            dueAt = D1,
            reminderAt = R1,
            rrule = "FREQ=DAILY;COUNT=3",
        )
        val current = repo.observeById(id).first()!!
        // No tick: the finish lands on the same updatedAt the snapshot carries, so only the
        // doneAt guard can refuse this advance. A test that ticked first would pass even
        // against an implementation that never looks at doneAt.
        repo.setDone(id, true)

        val refused = repo.advanceIfCurrent(current, current.copy(dueAt = D2, reminderAt = R2))

        assertFalse("a finished row must not be moved to its next period", refused)
        val after = repo.observeById(id).first()!!
        assertEquals(D1, after.dueAt)
        assertEquals(R1, after.reminderAt)
        assertEquals("FREQ=DAILY;COUNT=3", after.rrule)
        assertEquals(Instant.ofEpochMilli(clock), after.doneAt)
    }

    @Test
    fun advanceIfCurrentRefusesASnapshotWhoseDueInstantMoved() = runBlocking {
        val id = repo.create(title = "standup", dueAt = D1, rrule = "FREQ=DAILY;COUNT=3")
        val current = repo.observeById(id).first()!!
        // Another writer moved the due instant but left updatedAt alone, so the due-instant
        // guard is the only thing that can refuse this advance.
        db.taskDao().update(db.taskDao().byId(id)!!.copy(dueAt = D3.toEpochMilli()))

        val refused = repo.advanceIfCurrent(current, current.copy(dueAt = D2))

        assertFalse("a snapshot for a due instant the row has left must not advance it", refused)
        assertEquals(D3, repo.observeById(id).first()!!.dueAt)
    }

    @Test
    fun advanceIfCurrentRefusesASnapshotTheRowHasMovedPast() = runBlocking {
        val id = repo.create(title = "standup", dueAt = D1, rrule = "FREQ=DAILY;COUNT=3")
        val current = repo.observeById(id).first()!!
        // A normal edit from another screen: same due instant, newer updatedAt.
        tick()
        repo.update(current.copy(notes = "edited elsewhere"))

        val refused = repo.advanceIfCurrent(current, current.copy(dueAt = D2))

        assertFalse("a snapshot older than the stored row must not advance it", refused)
        val after = repo.observeById(id).first()!!
        assertEquals(D1, after.dueAt)
        assertEquals("edited elsewhere", after.notes)
    }

    @Test
    fun advanceIfCurrentMatchesARowThatHasNoDueInstant() = runBlocking {
        // A recurring row with no due instant is not advanced by TaskCompletion today, but the
        // seam must not depend on that: "same due instant" has to treat null as a value, or a
        // future caller would find the write refused by its own guard.
        val id = repo.create(title = "someday", rrule = "FREQ=DAILY")
        val current = repo.observeById(id).first()!!
        assertNull(current.dueAt)
        tick()

        assertTrue(
            "two null due instants are the same due instant",
            repo.advanceIfCurrent(current, current.copy(dueAt = D1)),
        )
        assertEquals(D1, repo.observeById(id).first()!!.dueAt)
    }

    // ---- 6. the calendar's "including done" window, and what it must not loosen ----

    @Test
    fun observeDueBetweenIncludingDoneReturnsOpenAndFinishedRows() = runBlocking {
        val open = repo.create(title = "still to do", dueAt = D1)
        val finished = repo.create(title = "already done", dueAt = D2)
        tick()
        repo.setDone(finished, true)

        assertEquals(
            "the calendar shows the day's record, so a finished row stays in the window",
            listOf(open, finished),
            repo.observeDueBetweenIncludingDone(MARCH, APRIL).first().map { it.id },
        )
    }

    @Test
    fun observeDueBetweenStaysOpenOnly() = runBlocking {
        // The protection test for this feature: Today and the list tabs read this exact method,
        // and "the calendar needed to see finished tasks" must not leak finished rows into them.
        val open = repo.create(title = "still to do", dueAt = D1)
        val finished = repo.create(title = "already done", dueAt = D2)
        tick()
        repo.setDone(finished, true)

        assertEquals(
            listOf(open),
            repo.observeDueBetween(MARCH, APRIL).first().map { it.id },
        )
    }

    @Test
    fun bothWindowQueriesHideSoftDeletedRows() = runBlocking {
        val live = repo.create(title = "live", dueAt = D1)
        val liveFinished = repo.create(title = "live, finished", dueAt = D2)
        val deleted = repo.create(title = "deleted", dueAt = D1)
        val deletedFinished = repo.create(title = "deleted, finished", dueAt = D2)

        tick()
        repo.setDone(liveFinished, true)
        repo.setDone(deletedFinished, true)
        tick()
        repo.delete(deleted)
        repo.delete(deletedFinished)

        assertEquals(
            "a tombstone is not part of the day's record",
            listOf(live, liveFinished),
            repo.observeDueBetweenIncludingDone(MARCH, APRIL).first().map { it.id },
        )
        assertEquals(
            listOf(live),
            repo.observeDueBetween(MARCH, APRIL).first().map { it.id },
        )
    }

    @Test
    fun bothWindowQueriesUseTheSameHalfOpenMonth() = runBlocking {
        // The first day of April belongs to April, not to March. Both windows must agree on that,
        // or a month grid and a day view would disagree about one day of the month.
        val inside = repo.create(title = "in march", dueAt = D3)
        val boundary = repo.create(title = "april 1st", dueAt = APRIL)

        assertEquals(
            listOf(inside),
            repo.observeDueBetweenIncludingDone(MARCH, APRIL).first().map { it.id },
        )
        assertEquals(
            listOf(boundary),
            repo.observeDueBetweenIncludingDone(APRIL, MAY).first().map { it.id },
        )
    }

    private companion object {
        val MARCH: Instant = Instant.parse("2024-03-01T00:00:00Z")
        val APRIL: Instant = Instant.parse("2024-04-01T00:00:00Z")
        val MAY: Instant = Instant.parse("2024-05-01T00:00:00Z")
        val D1: Instant = Instant.parse("2024-03-01T09:00:00Z")
        val D2: Instant = Instant.parse("2024-03-02T09:00:00Z")
        val D3: Instant = Instant.parse("2024-03-05T09:00:00Z")
        val R1: Instant = Instant.parse("2024-03-01T08:30:00Z")
        val R2: Instant = Instant.parse("2024-03-02T08:30:00Z")
    }
}