package com.lwq.baoku.core.reminder

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.lwq.baoku.core.data.model.Task
import com.lwq.baoku.core.featureapi.taskDetailDeepLink
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * The notification half of a reminder, kept in one place: channel, identity, text, tap target
 * and the "done" action.
 *
 * The channel is created here and nowhere else, because a channel created twice with a different
 * importance silently keeps the first one — one definition, one place to change it.
 *
 * Everything is addressed by task id, so a second reminder for the same task replaces the first
 * notification instead of stacking next to it, and cancelling one never disturbs another task.
 */
internal object ReminderNotifications {

    private const val CHANNEL_ID = "task-reminders"
    private const val CHANNEL_NAME = "任务提醒"
    private const val CHANNEL_DESCRIPTION = "任务到点时的提醒"

    private const val TAG = "LwqReminder"

    /** The channel, created on first use and idempotent afterwards. */
    fun channel(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, CHANNEL_NAME, NotificationManager.IMPORTANCE_HIGH).apply {
                description = CHANNEL_DESCRIPTION
            },
        )
    }

    /**
     * Whether a notification may actually be posted.
     *
     * From API 33 the app needs `POST_NOTIFICATIONS` at runtime. A reminder that cannot be shown
     * is not an error: the alarm still fired, the row is unchanged, and the user sees the task in
     * the list. Nothing here may crash the process because a grant is missing.
     */
    fun canPost(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED

    /** Posts (or replaces) the reminder notification for [task]. */
    @SuppressLint("MissingPermission") // checked through canPost() immediately above
    fun show(context: Context, task: Task) {
        if (!canPost(context)) {
            Log.i(TAG, "no POST_NOTIFICATIONS grant; reminder for task ${task.id} not shown")
            return
        }
        channel(context)
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle(task.title)
            .setContentText(describe(task))
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(openTask(context, task.id))
            .addAction(
                0,
                "完成",
                ReminderIntents.completePendingIntent(context, task.id, task.dueAt),
            )
            .build()
        NotificationManagerCompat.from(context).notify(notificationId(task.id), notification)
    }

    /** Drops the notification for [taskId]; safe when none is showing. */
    fun cancel(context: Context, taskId: Long) {
        NotificationManagerCompat.from(context).cancel(notificationId(taskId))
    }

    /**
     * One notification per task. `Long.hashCode()` is enough here: ids are small, and a collision
     * would at worst replace another task's notification — never its alarm, which is keyed by the
     * request code *and* the `lwq://reminder/<id>` URI.
     */
    private fun notificationId(taskId: Long): Int = taskId.hashCode()

    /**
     * The tap target: the same `lwq://task/<id>` deep link the calendar and tests use.
     *
     * `setPackage` keeps the intent inside this app, so no other installed app can claim the
     * scheme, and `NEW_TASK` makes a tap from the notification shade reuse the running task
     * (`MainActivity.onNewIntent`) instead of piling a second instance on top.
     */
    private fun openTask(context: Context, taskId: Long): PendingIntent {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(taskDetailDeepLink(taskId)))
            .setPackage(context.packageName)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return PendingIntent.getActivity(
            context,
            taskId.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    /**
     * Reminder body: the due instant, said the way the task screen says it.
     *
     * A task with no due instant is legal, so it gets its own sentence instead of an empty line.
     */
    private fun describe(task: Task): String {
        val dueAt = task.dueAt ?: return "该任务没有设定截止时间"
        return "截止 " + format(dueAt, task.allDay)
    }

    private fun format(at: Instant, allDay: Boolean): String {
        val zone: ZoneId = ZoneId.systemDefault()
        val pattern = if (allDay) "M'月'd'日' EEEE 全天" else "M'月'd'日' HH:mm"
        return DateTimeFormatter.ofPattern(pattern, Locale.CHINA).format(at.atZone(zone))
    }
}
