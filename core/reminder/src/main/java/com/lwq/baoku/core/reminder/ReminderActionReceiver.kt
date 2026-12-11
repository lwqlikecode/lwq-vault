package com.lwq.baoku.core.reminder

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.lwq.baoku.core.data.taskRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.time.Instant

/**
 * Handles the two intents this module arms: FIRE (an alarm went off) and COMPLETE (the user
 * tapped "完成" on the notification).
 *
 * Not exported: both intents are explicit `PendingIntent`s aimed at this component, so nothing
 * outside the app can make the receiver run. That is the whole security story for these two
 * actions — there is no `intent-filter`, so no implicit broadcast can reach it either.
 *
 * Both paths go through `goAsync()` because they read and write the database, and both call
 * `finish()` in a `finally` so a crash inside the handler can never leave the receiver's
 * process slot pending. Failures are logged with the action name, because a silently dropped
 * reminder is the one bug a user reports as "it just didn't ring".
 */
class ReminderActionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        val app = context.applicationContext
        // goAsync() hands us a bare receiver slot with no scope of its own; this one dies with
        // the job, so nothing outlives the broadcast.
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                when (val action = intent.action) {
                    ReminderIntents.ACTION_FIRE -> fire(app, intent)
                    ReminderIntents.ACTION_COMPLETE -> complete(app, intent)
                    else -> Log.w(TAG, "ignoring unexpected action: $action")
                }
            } catch (error: Throwable) {
                // Includes CancellationException-free failures from Room; the reminder is lost
                // either way, so the only useful thing left is a diagnosable line.
                Log.e(TAG, "reminder action failed: ${intent.action}", error)
            } finally {
                pending.finish()
            }
        }
    }

    /**
     * Shows the notification for an alarm that went off, if it is still the right alarm.
     *
     * The row is re-read before anything is shown. An alarm is a snapshot of the moment it was
     * armed, and by the time it fires the task may have been deleted, completed, rescheduled or
     * moved by a completion of the *previous* period. All four cases are answered from storage:
     * the due instant carried by the alarm has to equal the stored one, and the stored reminder
     * has to be due already. A stale alarm stays silent — no notification, no writes.
     */
    private suspend fun fire(context: Context, intent: Intent) {
        val taskId = intent.taskIdExtra()
        if (taskId == null) {
            Log.w(TAG, "skipping alarm without a task id")
            return
        }
        val expectedDueAt = intent.expectedDueExtra()
        val task = taskRepository(context).observeById(taskId).first()
        if (task == null) {
            Log.i(TAG, "stale alarm: task $taskId no longer exists")
            return
        }
        // `task` is from another module, so its properties are read once into locals: smart
        // casts across a module boundary are not available, and the values must not be re-read
        // separately either (the row could be written between two reads).
        val reminderAt = task.reminderAt
        val reason = when {
            task.doneAt != null -> "task $taskId is already done"
            task.dueAt != expectedDueAt -> "task $taskId moved from $expectedDueAt"
            reminderAt == null -> "task $taskId has no reminder left"
            reminderAt.isAfter(Instant.now()) -> "task $taskId reminder is not due yet"
            else -> null
        }
        if (reason != null) {
            Log.i(TAG, "stale alarm: $reason")
            return
        }
        ReminderNotifications.show(context, task)
    }

    /**
     * Completes the task the notification was armed for, then removes the notification.
     *
     * The completion is the same call the app uses, so a recurring series advances exactly once;
     * [TaskReminders.complete] also does the alarm bookkeeping for every outcome. Repeating the
     * tap is safe: a second delivery arrives with a due instant the row has left and is reported
     * as stale without writing anything. The notification is dropped either way — a stale
     * notification is exactly the thing that should not survive the tap that produced it.
     */
    private suspend fun complete(context: Context, intent: Intent) {
        val taskId = intent.taskIdExtra()
        if (taskId == null) {
            Log.w(TAG, "skipping completion without a task id")
            return
        }
        val result = taskReminders(context).complete(taskId, intent.expectedDueExtra())
        Log.i(TAG, "notification completion for task $taskId: $result")
        ReminderNotifications.cancel(context, taskId)
    }

    private companion object {
        const val TAG = "LwqReminder"
    }
}
