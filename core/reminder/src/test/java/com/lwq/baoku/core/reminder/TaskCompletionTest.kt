package com.lwq.baoku.core.reminder

import com.lwq.baoku.core.data.ImportOutcome
import com.lwq.baoku.core.data.TaskRepository
import com.lwq.baoku.core.data.model.Importance
import com.lwq.baoku.core.data.model.Task
import com.lwq.baoku.core.data.model.TaskFilter
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

/**
 * Known-literal table tests for [TaskCompletion.complete].
 *
 * Every expectation is a hand-written value, not one recomputed with the code under test: the
 * due instants, the reminder lead time and the rewritten rules are all spelled out literally so
 * a wrong advance shows up as a diff instead of agreeing with itself.
 *
 * Only the public seam is exercised — one call plus the repository state and write log. The
 * helpers that decide how a rule is rewritten stay private and are never asserted on.
 */
class TaskCompletionTest {

    // Slice 1: the two non-recurring outcomes.

    @Test
    fun `task without a rule is completed through setDone`() = runBlocking {
        val oneOff = FakeTaskRepository(task(rrule = null))
        assertEquals(CompletionResult.Completed, TaskCompletion(oneOff, UTC).complete(1L, D1))
        assertEquals(listOf(1L to true), oneOff.setDoneCalls)
        assertTrue(oneOff.updateCalls.isEmpty())

        // A blank rule means "not recurring" as well: it must neither throw nor block the user.
        val blank = FakeTaskRepository(task(rrule = "   "))
        assertEquals(CompletionResult.Completed, TaskCompletion(blank, UTC).complete(1L, D1))
        assertEquals(listOf(1L to true), blank.setDoneCalls)
        assertTrue(blank.updateCalls.isEmpty())
    }

    @Test
    fun `completing the same task twice writes only once`() = runBlocking {
        val repo = FakeTaskRepository(task(rrule = null))
        val completion = TaskCompletion(repo, UTC)

        assertEquals(CompletionResult.Completed, completion.complete(1L, D1))
        assertEquals(CompletionResult.AlreadyDone, completion.complete(1L, D1))

        assertEquals(listOf(1L to true), repo.setDoneCalls)
        assertTrue(repo.updateCalls.isEmpty())
    }

    // Slice 2: the two guards that must leave the row untouched.

    @Test
    fun `missing task is reported without any write`() = runBlocking {
        val repo = FakeTaskRepository(initial = null)

        assertEquals(CompletionResult.Missing, TaskCompletion(repo, UTC).complete(7L, D1))

        assertTrue(repo.setDoneCalls.isEmpty())
        assertTrue(repo.updateCalls.isEmpty())
    }

    @Test
    fun `stale expected due instant does not advance the series`() = runBlocking {
        val repo = FakeTaskRepository(task(rrule = "FREQ=DAILY"))

        // A second completion arriving from a notification that was already handled: the row
        // has moved on to D1, so completing "D0 again" must not push it to D2.
        val stale = TaskCompletion(repo, UTC).complete(1L, Instant.parse("2024-02-29T09:00:00Z"))

        assertEquals(CompletionResult.Stale, stale)
        assertTrue(repo.setDoneCalls.isEmpty())
        assertTrue(repo.updateCalls.isEmpty())
        assertEquals(D1, repo.stored?.dueAt)
    }

    // Slice 3: advancing one row in place.

    @Test
    fun `daily advance keeps the reminder lead time`() = runBlocking {
        val repo = FakeTaskRepository(
            task(rrule = "FREQ=DAILY", reminderAt = Instant.parse("2024-03-01T08:30:00Z")),
        )

        val result = TaskCompletion(repo, UTC).complete(1L, D1)

        assertTrue("expected an advance, was $result", result is CompletionResult.Advanced)
        val advanced = (result as CompletionResult.Advanced).task
        assertEquals(D2, advanced.dueAt)
        assertEquals(Instant.parse("2024-03-02T08:30:00Z"), advanced.reminderAt)
        assertEquals(null, advanced.doneAt)
        assertEquals("FREQ=DAILY", advanced.rrule)
        assertEquals(1L, advanced.id)
        assertEquals(listOf(advanced), repo.updateCalls)
        assertTrue(repo.setDoneCalls.isEmpty())
    }

    @Test
    fun `count of three walks down one step per completed period then finishes`() = runBlocking {
        val repo = FakeTaskRepository(
            task(rrule = "RRULE:FREQ=DAILY;UNTIL=20240310T090000Z;COUNT=3"),
        )
        val completion = TaskCompletion(repo, UTC)

        // The current due instant becomes the next DTSTART, so COUNT has to shrink with it —
        // otherwise every period would restart the series at three.
        val first = (completion.complete(1L, D1) as CompletionResult.Advanced).task
        assertEquals(D2, first.dueAt)
        assertEquals("RRULE:FREQ=DAILY;UNTIL=20240310T090000Z;COUNT=2", first.rrule)
        assertEquals(null, first.reminderAt)
        assertEquals(null, first.doneAt)

        val second = (completion.complete(1L, D2) as CompletionResult.Advanced).task
        assertEquals(D3, second.dueAt)
        assertEquals("RRULE:FREQ=DAILY;UNTIL=20240310T090000Z;COUNT=1", second.rrule)

        // COUNT=1 leaves no further occurrence: the last period is a real completion.
        assertEquals(CompletionResult.Completed, completion.complete(1L, D3))

        assertEquals(listOf(1L to true), repo.setDoneCalls)
        assertEquals(2, repo.updateCalls.size)
        assertEquals(D3, repo.stored?.dueAt)
        assertTrue(repo.stored?.doneAt != null)
    }

    // Slice 4: the ends of a series and rejected rules.

    @Test
    fun `count of one finishes the task instead of leaving it undated`() = runBlocking {
        val repo = FakeTaskRepository(task(rrule = "FREQ=DAILY;COUNT=1"))

        assertEquals(CompletionResult.Completed, TaskCompletion(repo, UTC).complete(1L, D1))

        assertEquals(listOf(1L to true), repo.setDoneCalls)
        assertTrue(repo.updateCalls.isEmpty())
        assertEquals(D1, repo.stored?.dueAt)
    }

    @Test
    fun `recurring task without a due instant still completes`() = runBlocking {
        val repo = FakeTaskRepository(task(dueAt = null, rrule = "FREQ=DAILY"))

        assertEquals(CompletionResult.Completed, TaskCompletion(repo, UTC).complete(1L, null))

        assertEquals(listOf(1L to true), repo.setDoneCalls)
        assertTrue(repo.updateCalls.isEmpty())
    }

    @Test
    fun `unsupported rule fails without writing`() = runBlocking {
        val repo = FakeTaskRepository(task(rrule = "FREQ=HOURLY"))

        val result = TaskCompletion(repo, UTC).complete(1L, D1)

        assertTrue("expected a failure, was $result", result is CompletionResult.Failed)
        assertTrue((result as CompletionResult.Failed).reason.isNotBlank())
        assertTrue(repo.setDoneCalls.isEmpty())
        assertTrue(repo.updateCalls.isEmpty())
        assertEquals(D1, repo.stored?.dueAt)
    }

    // Slice 5: the advance is a compare-and-set, not a blind write.

    @Test
    fun `an advance the repository refuses is reported as stale`() = runBlocking {
        val repo = FakeTaskRepository(task(rrule = "FREQ=DAILY"))
        // The row changes between the read the completion does and the write it asks for: a
        // normal edit from another screen, newer updatedAt, same due instant. Writing the
        // snapshot back here would silently undo that edit.
        repo.onRead = { row -> repo.replace(row.copy(title = "edited elsewhere")) }

        val result = TaskCompletion(repo, UTC).complete(1L, D1)

        assertEquals(CompletionResult.Stale, result)
        assertTrue("nothing may be written over the newer row", repo.updateCalls.isEmpty())
        assertTrue(repo.setDoneCalls.isEmpty())
        assertEquals("the concurrent edit survives", "edited elsewhere", repo.stored?.title)
        assertEquals(D1, repo.stored?.dueAt)
    }

    private companion object {
        val UTC: ZoneId = ZoneId.of("UTC")
        val D1: Instant = Instant.parse("2024-03-01T09:00:00Z")
        val D2: Instant = Instant.parse("2024-03-02T09:00:00Z")
        val D3: Instant = Instant.parse("2024-03-03T09:00:00Z")
    }
}

/** Stamp a fake `setDone` writes, so a second completion sees a done row. */
private val DONE_STAMP: Instant = Instant.parse("2024-03-01T10:00:00Z")

private const val NOT_USED = "TaskCompletion only reads observeById and writes through the advance/setDone seams"

/** A task row with everything defaulted, so each test states only what it is about. */
private fun task(
    id: Long = 1L,
    dueAt: Instant? = Instant.parse("2024-03-01T09:00:00Z"),
    reminderAt: Instant? = null,
    rrule: String? = null,
    doneAt: Instant? = null,
): Task = Task(
    id = id,
    title = "task-$id",
    notes = "",
    dueAt = dueAt,
    allDay = false,
    importance = Importance.None,
    reminderAt = reminderAt,
    rrule = rrule,
    doneAt = doneAt,
    sortOrder = id,
    createdAt = Instant.EPOCH,
    updatedAt = Instant.EPOCH,
)

/**
 * The repository boundary, in memory: one row plus a log of what was written to it.
 *
 * Writes actually change [stored], the way the real repository does, so "complete twice" and
 * "walk a COUNT series" are expressible without re-seeding between calls.
 */
private class FakeTaskRepository(initial: Task?) : TaskRepository {

    private val state = MutableStateFlow(initial)

    val setDoneCalls = mutableListOf<Pair<Long, Boolean>>()

    /** Everything a write seam was asked to apply, whichever seam carried it. */
    val updateCalls = mutableListOf<Task>()

    /** The compare-and-advance attempts, so a test can count refusals as well as writes. */
    val advanceCalls = mutableListOf<Pair<Task, Task>>()

    /**
     * Runs once, right after the row has been read — the window a concurrent writer wins.
     */
    var onRead: (Task) -> Unit = {}

    /** What the next read would return. */
    val stored: Task? get() = state.value

    /** A write that did not come from the code under test. */
    fun replace(task: Task) {
        state.value = task
    }

    override fun observeById(id: Long): Flow<Task?> = state
        .map { task -> task?.takeIf { it.id == id } }
        .onEach { row ->
            if (row != null) {
                val hook = onRead
                onRead = {}
                hook(row)
            }
        }

    override suspend fun update(task: Task) {
        updateCalls += task
        state.value = task
    }

    override suspend fun advanceIfCurrent(current: Task, updated: Task): Boolean {
        advanceCalls += current to updated
        // The real repository refuses unless the stored row is still exactly the snapshot:
        // same id, still live, still open, same due instant, same updatedAt.
        val stored = state.value?.takeIf { it.id == current.id } ?: return false
        if (stored.doneAt != null || stored != current) return false
        updateCalls += updated
        state.value = stored.copy(
            dueAt = updated.dueAt,
            reminderAt = updated.reminderAt,
            rrule = updated.rrule,
        )
        return true
    }

    override suspend fun setDone(id: Long, done: Boolean) {
        setDoneCalls += id to done
        state.value = state.value
            ?.takeIf { it.id == id }
            ?.copy(doneAt = if (done) DONE_STAMP else null)
    }

    override fun observe(filter: TaskFilter): Flow<List<Task>> = error(NOT_USED)

    override fun search(query: String): Flow<List<Task>> = error(NOT_USED)

    override fun observeDueBetween(from: Instant, to: Instant): Flow<List<Task>> = error(NOT_USED)

    override fun observeDueBetweenIncludingDone(from: Instant, to: Instant): Flow<List<Task>> =
        error(NOT_USED)

    override suspend fun create(
        title: String,
        notes: String,
        dueAt: Instant?,
        allDay: Boolean,
        importance: Importance,
        reminderAt: Instant?,
        rrule: String?,
    ): Long = error(NOT_USED)

    override suspend fun delete(id: Long) = error(NOT_USED)

    override suspend fun reorder(id: Long, beforeId: Long?, afterId: Long?) = error(NOT_USED)

    override suspend fun exportJson(): String = error(NOT_USED)

    override suspend fun importJson(json: String): ImportOutcome = error(NOT_USED)
}
