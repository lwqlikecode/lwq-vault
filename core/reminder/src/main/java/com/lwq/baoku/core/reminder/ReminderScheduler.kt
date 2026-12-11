package com.lwq.baoku.core.reminder

import java.time.Instant

/**
 * The one thing [TaskReminders] needs from the platform: "wake me at an instant".
 *
 * Deliberately narrower than `AlarmManager`. Scheduling a reminder is three questions — may I
 * schedule exactly right now, put one alarm at this instant for this task, and drop the alarm
 * that belongs to this task — and nothing above this seam ever sees an `AlarmManager`, a
 * `PendingIntent` or a request code. That is what lets the whole reminder policy be tested on
 * the JVM while the real adapter stays a thin translation of these three calls.
 *
 * [taskId] is the identity: one task has at most one pending reminder, so scheduling twice for
 * the same task replaces the first alarm instead of arming two of them.
 *
 * [at] is the instant to wake up at (the task's `reminderAt`). [dueAt] rides along so the fired
 * alarm can prove it still matches the row it was armed for; it is `null` when the task has no
 * due instant, which is a legal state the alarm has to be able to describe.
 */
internal interface ReminderScheduler {

    /** Whether an exact alarm may be armed at all right now. */
    fun canScheduleExact(): Boolean

    /** Arms (or replaces) the reminder for [taskId]. The caller has already checked [at] is future. */
    fun schedule(taskId: Long, at: Instant, dueAt: Instant?)

    /** Drops the reminder for [taskId]. Safe to call when nothing is armed. */
    fun cancel(taskId: Long)
}
