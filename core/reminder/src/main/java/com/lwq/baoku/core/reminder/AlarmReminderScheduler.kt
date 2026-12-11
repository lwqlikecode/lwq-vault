package com.lwq.baoku.core.reminder

import android.app.AlarmManager
import android.content.Context
import android.os.Build
import android.util.Log
import java.time.Instant

/**
 * The real [ReminderScheduler]: `AlarmManager` plus the exact-alarm permission check.
 *
 * `setExactAndAllowWhileIdle` is the only arming call used. A reminder that arrives whenever the
 * system feels like it is worse than no reminder at all, so an unavailable exact alarm is
 * reported through [canScheduleExact] and the policy cancels instead of downgrading —
 * `setWindow`/`setAndAllowWhileIdle` are deliberately absent from this file.
 *
 * Permission handling:
 * - API 31+: `canScheduleExactAlarms()` decides. `SCHEDULE_EXACT_ALARM` is declared in the
 *   manifest, but declaring it is not the same as holding it: the user can revoke it, and the
 *   system can refuse to grant it. `USE_EXACT_ALARM` is intentionally not requested — that
 *   permission is reserved for alarm-clock and calendar apps and is not reviewable here.
 * - API 26-30: exact alarms need no permission, so [canScheduleExact] is always true.
 *
 * The scheduler never throws for a permission that vanished between the check and the call: a
 * revoked grant can arrive mid-flight, and a `SecurityException` escaping a broadcast receiver
 * would crash the process for something the policy already treats as "cancel and move on".
 */
internal class AlarmReminderScheduler(private val context: Context) : ReminderScheduler {

    private val alarms: AlarmManager? = context.getSystemService(AlarmManager::class.java)

    override fun canScheduleExact(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            alarms?.canScheduleExactAlarms() == true
        } else {
            true
        }

    override fun schedule(taskId: Long, at: Instant, dueAt: Instant?) {
        val manager = alarms ?: return
        if (!canScheduleExact()) {
            // The grant can be withdrawn between the policy's check and this call; treat the
            // lost race the same way the policy would have: no alarm at all.
            cancel(taskId)
            return
        }
        try {
            manager.setExactAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP,
                at.toEpochMilli(),
                ReminderIntents.firePendingIntent(context, taskId, dueAt),
            )
        } catch (error: SecurityException) {
            // Same race, one layer lower: the platform refuses the exact alarm.
            Log.e(TAG, "exact alarm refused for task $taskId", error)
            cancel(taskId)
        }
    }

    override fun cancel(taskId: Long) {
        val manager = alarms ?: return
        val pending = ReminderIntents.armedFirePendingIntent(context, taskId) ?: return
        manager.cancel(pending)
        pending.cancel()
    }

    private companion object {
        const val TAG = "LwqReminder"
    }
}
