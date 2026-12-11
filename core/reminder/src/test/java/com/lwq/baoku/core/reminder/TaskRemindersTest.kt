package com.lwq.baoku.core.reminder

import com.lwq.baoku.core.data.ImportOutcome
import com.lwq.baoku.core.data.TaskRepository
import com.lwq.baoku.core.data.model.Importance
import com.lwq.baoku.core.data.model.Task
import com.lwq.baoku.core.data.model.TaskFilter
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

/**
 * Behaviour of [TaskReminders], written against two fakes: the repository boundary and the
 * alarm boundary.
 *
 * Both fakes live in this file. The assertions are about *which* alarm operations the public
 * methods produce, in order, for a given stored row — never about how the real `AlarmManager`
 * adapter is written. Nothing here touches Android, so the whole policy (cancel instead of
 * schedule, a stale tap never re-arms, a finished period arms the next one) is reviewed on the
 * JVM; the platform half is a device acceptance item.
 *
 * A soft-deleted row is indistinguishable from a missing one at this seam — `observeById`
 * returns `null` for both — so "deleted" is expressed as "not in the fake".
 */
class TaskRemindersTest {

    // Slice 1: completion drives the alarm through the same seam.

    @Test
    fun `completing a one-off task drops its alarm`() = runBlocking {
        val repo = FakeReminderRepository(task(id = 1L, dueAt = D1, reminderAt = R1))
        val scheduler = FakeScheduler()

        assertEquals(CompletionResult.Completed, reminders(repo, scheduler).complete(1L, D1))

        assertEquals(listOf(FakeScheduler.Call.Cancel(1L)), scheduler.calls)
    }

    @Test
    fun `advancing a recurring task arms the next period immediately`() = runBlocking {
        val repo = FakeReminderRepository(
            task(id = 1L, dueAt = D1, reminderAt = R1, rrule = "FREQ=DAILY"),
        )
        val scheduler = FakeScheduler()

        val result = reminders(repo, scheduler).complete(1L, D1)

        assertTrue("expected an advance, was $result", result is CompletionResult.Advanced)
        // The written row carries the next period and the same one-hour lead, so the alarm that
        // lands next is the new due instant minus that lead — not the old alarm again.
        assertEquals(listOf(FakeScheduler.Call.Schedule(1L, R2, D2)), scheduler.calls)
    }

    @Test
    fun `a stale completion neither re-arms nor cancels the current period`() = runBlocking {
        val repo = FakeReminderRepository(
            task(id = 1L, dueAt = D1, reminderAt = R1, rrule = "FREQ=DAILY"),
        )
        val scheduler = FakeScheduler()

        // A second tap on a notification whose due instant the row has already left.
        val result = reminders(repo, scheduler).complete(1L, YESTERDAY)

        assertEquals(CompletionResult.Stale, result)
        // The alarm for the *current* period is still pending and still correct: touching it
        // here would either cancel a live reminder or re-arm a stale one.
        assertTrue(scheduler.calls.isEmpty())
    }

    @Test
    fun `completing a missing or finished task still drops its alarm`() = runBlocking {
        val missing = FakeReminderRepository()
        val missingScheduler = FakeScheduler()
        assertEquals(CompletionResult.Missing, reminders(missing, missingScheduler).complete(9L, D1))
        assertEquals(listOf(FakeScheduler.Call.Cancel(9L)), missingScheduler.calls)

        val done = FakeReminderRepository(task(id = 2L, dueAt = D1, reminderAt = R1, doneAt = NOW))
        val doneScheduler = FakeScheduler()
        assertEquals(CompletionResult.AlreadyDone, reminders(done, doneScheduler).complete(2L, D1))
        assertEquals(listOf(FakeScheduler.Call.Cancel(2L)), doneScheduler.calls)
    }

    @Test
    fun `a rule that cannot be evaluated leaves the alarm alone`() = runBlocking {
        val repo = FakeReminderRepository(
            task(id = 1L, dueAt = D1, reminderAt = R1, rrule = "FREQ=HOURLY"),
        )
        val scheduler = FakeScheduler()

        assertTrue(reminders(repo, scheduler).complete(1L, D1) is CompletionResult.Failed)
        // Nothing was written and nothing moved: re-arming here would chew through the same
        // past alarm over and over, and cancelling would hide a reminder the user still has.
        assertTrue(scheduler.calls.isEmpty())
    }

    // Slice 2: rescheduling one row.

    @Test
    fun `a future reminder is armed for its own instant`() = runBlocking {
        val repo = FakeReminderRepository(task(id = 4L, dueAt = D1, reminderAt = R1))
        val scheduler = FakeScheduler()

        reminders(repo, scheduler).reschedule(4L)

        assertEquals(listOf(FakeScheduler.Call.Schedule(4L, R1, D1)), scheduler.calls)
    }

    @Test
    fun `a reminder without a due instant is still armable`() = runBlocking {
        val repo = FakeReminderRepository(task(id = 5L, dueAt = null, reminderAt = R1))
        val scheduler = FakeScheduler()

        reminders(repo, scheduler).reschedule(5L)

        assertEquals(listOf(FakeScheduler.Call.Schedule(5L, R1, null)), scheduler.calls)
    }

    @Test
    fun `every unusable row cancels instead of arming`() = runBlocking {
        val rows = listOf(
            "missing" to FakeReminderRepository(),
            "done" to FakeReminderRepository(task(id = 1L, dueAt = D1, reminderAt = R1, doneAt = NOW)),
            "no reminder" to FakeReminderRepository(task(id = 1L, dueAt = D1, reminderAt = null)),
            "reminder in the past" to FakeReminderRepository(task(id = 1L, dueAt = D1, reminderAt = R0)),
            "reminder exactly now" to FakeReminderRepository(task(id = 1L, dueAt = D1, reminderAt = NOW)),
            "no exact permission" to FakeReminderRepository(task(id = 1L, dueAt = D1, reminderAt = R1)),
        )
        val scheduler = FakeScheduler()

        rows.forEach { (label, repo) ->
            scheduler.calls.clear()
            // The last row is perfect except for the missing permission: it must still cancel
            // rather than quietly degrade to an inexact alarm.
            scheduler.exact = label != "no exact permission"

            reminders(repo, scheduler).reschedule(1L)

            assertEquals(label, listOf(FakeScheduler.Call.Cancel(1L)), scheduler.calls)
        }
    }

    @Test
    fun `canScheduleExact reports the platform answer unchanged`() {
        assertTrue(reminders(FakeReminderRepository(), FakeScheduler()).canScheduleExact())
        assertFalse(reminders(FakeReminderRepository(), FakeScheduler(exact = false)).canScheduleExact())
    }

    @Test
    fun `cancel drops the alarm for one task only`() {
        val scheduler = FakeScheduler()

        reminders(FakeReminderRepository(), scheduler).cancel(7L)

        assertEquals(listOf(FakeScheduler.Call.Cancel(7L)), scheduler.calls)
    }

    // Slice 3: the boot / clock-change pass.

    @Test
    fun `rescheduleAll arms only the rows that are still worth waking up for`() = runBlocking {
        val repo = FakeReminderRepository(
            task(id = 1L, dueAt = D1, reminderAt = R1),
            task(id = 2L, dueAt = D1, reminderAt = R0),
            // A finished row never reaches this pass: `TaskFilter.All` is the open list, the
            // same one the tasks screen shows. There is no alarm to drop either — a reboot
            // already cleared the system's queue.
            task(id = 3L, dueAt = D1, reminderAt = R1, doneAt = NOW),
            task(id = 4L, dueAt = D1, reminderAt = null),
        )
        val scheduler = FakeScheduler()

        reminders(repo, scheduler).rescheduleAll()

        // A reminder that elapsed while the device was off is dropped, not fired late: waking
        // the user for something that already passed is the one thing a boot pass must not do.
        assertEquals(
            listOf(
                FakeScheduler.Call.Schedule(1L, R1, D1),
                FakeScheduler.Call.Cancel(2L),
                FakeScheduler.Call.Cancel(4L),
            ),
            scheduler.calls,
        )
    }

    @Test
    fun `rescheduleAll with nothing stored touches nothing`() = runBlocking {
        val scheduler = FakeScheduler()

        reminders(FakeReminderRepository(), scheduler).rescheduleAll()

        assertTrue(scheduler.calls.isEmpty())
    }

    private fun reminders(
        repo: TaskRepository,
        scheduler: ReminderScheduler,
        now: Instant = NOW,
    ): TaskReminders = TaskReminders(
        repo = repo,
        scheduler = scheduler,
        completion = TaskCompletion(repo, UTC),
        clock = { now },
    )

    private companion object {
        val UTC: ZoneId = ZoneId.of("UTC")
        val NOW: Instant = Instant.parse("2024-03-01T08:00:00Z")
        val YESTERDAY: Instant = Instant.parse("2024-02-29T09:00:00Z")
        val R0: Instant = Instant.parse("2024-03-01T07:00:00Z")
        val R1: Instant = Instant.parse("2024-03-01T08:30:00Z")
        val D1: Instant = Instant.parse("2024-03-01T09:00:00Z")
        val R2: Instant = Instant.parse("2024-03-02T08:30:00Z")
        val D2: Instant = Instant.parse("2024-03-02T09:00:00Z")
    }
}

/** A row with everything defaulted, so each test states only what it is about. */
private fun task(
    id: Long,
    dueAt: Instant?,
    reminderAt: Instant?,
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
 * The alarm boundary, in memory: an ordered log of what the policy asked the platform to do.
 *
 * [exact] stands in for `AlarmManager.canScheduleExactAlarms()`, which is a property of the
 * device (permission, allowlist) rather than of the code under test.
 */
private class FakeScheduler(var exact: Boolean = true) : ReminderScheduler {

    sealed interface Call {
        data class Schedule(val taskId: Long, val at: Instant, val dueAt: Instant?) : Call
        data class Cancel(val taskId: Long) : Call
    }

    val calls = mutableListOf<Call>()

    override fun canScheduleExact(): Boolean = exact

    override fun schedule(taskId: Long, at: Instant, dueAt: Instant?) {
        calls += Call.Schedule(taskId, at, dueAt)
    }

    override fun cancel(taskId: Long) {
        calls += Call.Cancel(taskId)
    }
}

private const val NOT_USED = "TaskReminders only reads observe/observeById and writes through TaskCompletion"

/**
 * The repository boundary, in memory, with the two reads the policy makes.
 *
 * `TaskFilter.All` returns the open rows, the way `dao.observeOpen()` does, and writes are
 * applied so a completion can move a row and the policy then sees the moved row instead of a
 * stale copy.
 */
private class FakeReminderRepository(vararg initial: Task) : TaskRepository {

    private val state = MutableStateFlow(initial.toList())

    override fun observeById(id: Long): Flow<Task?> =
        state.map { rows -> rows.firstOrNull { it.id == id } }

    override fun observe(filter: TaskFilter): Flow<List<Task>> =
        state.map { rows -> rows.filter { it.doneAt == null } }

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

    override suspend fun update(task: Task) {
        state.value = state.value.map { if (it.id == task.id) task else it }
    }

    override suspend fun advanceIfCurrent(current: Task, updated: Task): Boolean {
        val stored = state.value.firstOrNull { it.id == current.id } ?: return false
        if (stored.doneAt != null || stored != current) return false
        // Only the period columns move, the way the real conditional UPDATE does.
        state.value = state.value.map { row ->
            if (row.id != current.id) {
                row
            } else {
                row.copy(
                    dueAt = updated.dueAt,
                    reminderAt = updated.reminderAt,
                    rrule = updated.rrule,
                )
            }
        }
        return true
    }

    override suspend fun setDone(id: Long, done: Boolean) {
        state.value = state.value.map {
            if (it.id == id) it.copy(doneAt = if (done) DONE_STAMP else null) else it
        }
    }

    override suspend fun delete(id: Long) = error(NOT_USED)

    override suspend fun reorder(id: Long, beforeId: Long?, afterId: Long?) = error(NOT_USED)

    override suspend fun exportJson(): String = error(NOT_USED)

    override suspend fun importJson(json: String): ImportOutcome = error(NOT_USED)

    private companion object {
        val DONE_STAMP: Instant = Instant.parse("2024-03-01T09:30:00Z")
    }
}
