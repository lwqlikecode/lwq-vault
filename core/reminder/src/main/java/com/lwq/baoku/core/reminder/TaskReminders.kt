package com.lwq.baoku.core.reminder

import android.content.Context
import com.lwq.baoku.core.data.TaskRepository
import com.lwq.baoku.core.data.model.Task
import com.lwq.baoku.core.data.model.TaskFilter
import com.lwq.baoku.core.data.taskRepository
import kotlinx.coroutines.flow.first
import java.time.Instant
import java.time.ZoneId

/**
 * The single caller seam for task reminders.
 *
 * Every screen, editor action and broadcast receiver goes through these five calls. Nothing
 * outside this module ever sees an `AlarmManager`, a `PendingIntent`, a request code or a
 * notification id, and no caller can arm an alarm behind the policy's back: "this reminder is
 * still worth waking up for" is decided here, once, from the stored row.
 *
 * The policy is one sentence: a task has an alarm exactly when it is open, has a reminder, and
 * that reminder is still in the future. Every failure of that sentence — gone, deleted, done,
 * undated reminder, elapsed reminder, no exact-alarm permission — results in [cancel], never in
 * a late alarm and never in a silently inexact one. Firing something that already passed would
 * turn a reboot into a burst of stale notifications, and an inexact alarm would tell the user
 * the reminder is reliable when it is not.
 *
 * [completion] is injected rather than built here so this class and [TaskCompletion] are tested
 * against the same fakes; [clock] is injected so the past/future boundary is a literal in tests.
 */
class TaskReminders internal constructor(
    private val repo: TaskRepository,
    private val scheduler: ReminderScheduler,
    private val completion: TaskCompletion,
    private val clock: () -> Instant,
) {

    /** Whether an exact alarm may be armed right now; `false` means reminders are off, not late. */
    fun canScheduleExact(): Boolean = scheduler.canScheduleExact()

    /**
     * Drops the alarm for [taskId] without consulting the row.
     *
     * Used by the editor when the user clears a reminder, and by the policy itself; safe when
     * nothing is armed.
     */
    fun cancel(taskId: Long) {
        scheduler.cancel(taskId)
    }

    /**
     * Completes [taskId] as the tap on the notification armed for [expectedDueAt].
     *
     * The alarm side follows the write, not the request: a one-off or already-finished row is
     * [cancel]led, an advanced series arms its new period immediately (the row is open again and
     * its next reminder is the only thing that can wake the user), and the two outcomes that
     * touched nothing leave the pending alarm alone. A stale tap must not cancel the *current*
     * period's alarm — that alarm is still correct — and a failed advance must not re-arm the
     * past one, which would fire the same broken reminder on every reboot.
     *
     * Returns the [CompletionResult] unchanged so the caller can report it.
     */
    suspend fun complete(taskId: Long, expectedDueAt: Instant?): CompletionResult {
        val result = completion.complete(taskId, expectedDueAt)
        when (result) {
            CompletionResult.Missing,
            CompletionResult.AlreadyDone,
            CompletionResult.Completed -> cancel(taskId)

            is CompletionResult.Advanced -> apply(taskId, result.task)

            CompletionResult.Stale,
            is CompletionResult.Failed -> Unit
        }
        return result
    }

    /** Re-reads one row and brings its alarm in line with the stored state. */
    suspend fun reschedule(taskId: Long) {
        apply(taskId, repo.observeById(taskId).first())
    }

    /**
     * Brings every open task's alarm in line with storage.
     *
     * The pass after a reboot, a timezone change or a manual clock change. Only `TaskFilter.All`
     * is read (the open rows), and each row goes through the same rule as [reschedule], so a
     * reminder whose instant elapsed while the device was off is dropped instead of fired late.
     */
    suspend fun rescheduleAll() {
        repo.observe(TaskFilter.All).first().forEach { task -> apply(task.id, task) }
    }

    /**
     * The whole policy, applied to one already-read row.
     *
     * [taskId] is passed separately because a missing row still has to be cancelled by id.
     * Order matters only for readability: there is no partial state to reach — every branch
     * either arms exactly one alarm or guarantees none is left.
     */
    private fun apply(taskId: Long, task: Task?) {
        val reminderAt = task?.reminderAt
        if (task == null || task.doneAt != null || reminderAt == null) {
            scheduler.cancel(taskId)
            return
        }
        // Past or exactly now: the moment has passed, so there is nothing to wake the user for.
        if (!reminderAt.isAfter(clock())) {
            scheduler.cancel(taskId)
            return
        }
        // No exact-alarm permission: cancel rather than downgrade. An inexact alarm would fire
        // at an unpredictable time and teach the user to distrust every reminder.
        if (!scheduler.canScheduleExact()) {
            scheduler.cancel(taskId)
            return
        }
        scheduler.schedule(taskId, reminderAt, task.dueAt)
    }
}

/**
 * The real [TaskReminders], wired to the singleton database, the system alarm clock and the
 * device zone.
 *
 * Built on demand instead of held as a singleton: every piece it owns is cheap and stateless,
 * and rebuilding it per call means a receiver that runs after a timezone change reads the new
 * zone rather than one captured at process start.
 */
fun taskReminders(context: Context): TaskReminders {
    val app = context.applicationContext
    val repo = taskRepository(app)
    return TaskReminders(
        repo = repo,
        scheduler = AlarmReminderScheduler(app),
        completion = TaskCompletion(repo, ZoneId.systemDefault()),
        clock = Instant::now,
    )
}
