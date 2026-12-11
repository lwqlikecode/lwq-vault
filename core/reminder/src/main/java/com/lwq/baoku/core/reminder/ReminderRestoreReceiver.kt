package com.lwq.baoku.core.reminder

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Puts every reminder back on the clock after the device comes back.
 *
 * AlarmManager forgets its alarms across a reboot, and a clock or timezone change moves every
 * `RTC_WAKEUP` instant relative to wall-clock time, so both need a pass. The pass is
 * [TaskReminders.rescheduleAll], which only arms reminders that are still in the future — a
 * reminder that elapsed while the device was off is dropped, never fired late.
 *
 * This is a **separate receiver from [ReminderActionReceiver]**, and it has to be `exported`:
 * `BOOT_COMPLETED`, `TIME_SET`, `TIMEZONE_CHANGED` and `MY_PACKAGE_REPLACED` are implicit
 * system broadcasts, which the platform will only deliver to a receiver that declares an
 * `intent-filter` and is exported. The exposure is the minimum such a broadcast allows: the
 * filter lists only those four actions, the handler never reads an extra, and the only thing
 * this component can be made to do is re-read the database and re-derive the alarms. A hostile
 * app that sends one of these actions achieves exactly what a reboot achieves — no task id can
 * be injected, because none is read.
 *
 * The two in-app actions (FIRE / COMPLETE) stay in the non-exported receiver above, where no
 * external app can reach them.
 */
class ReminderRestoreReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
            Intent.ACTION_MY_PACKAGE_REPLACED -> Unit

            else -> {
                Log.w(TAG, "ignoring unexpected action: ${intent.action}")
                return
            }
        }

        val pending = goAsync()
        val app = context.applicationContext
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                taskReminders(app).rescheduleAll()
            } catch (error: Throwable) {
                Log.e(TAG, "rescheduling after ${intent.action} failed", error)
            } finally {
                pending.finish()
            }
        }
    }

    private companion object {
        const val TAG = "LwqReminder"
    }
}
