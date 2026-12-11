package com.lwq.baoku.core.reminder

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import java.time.Instant

/**
 * Identity and payload of the two intents this module sends to itself.
 *
 * The alarm carries an explicit component, an action and a `data` URI, and the completion
 * action carries a third distinguishing piece. All three matter: `AlarmManager.cancel` only
 * matches a `PendingIntent` whose component, action, data, type, categories and request code
 * are all equal, so cancelling an alarm armed yesterday requires rebuilding exactly the same
 * identity — which is why it is built here instead of at each call site.
 *
 * The data URI is `lwq://reminder/<taskId>`, i.e. the request code alone does not have to be
 * collision free: two tasks whose `hashCode()` happens to agree still differ in the URI, so one
 * alarm can never cancel or overwrite another. That is also why `Long.hashCode()` is good
 * enough as a request code.
 *
 * `expectedDueAt` rides along as a long plus a `has` flag instead of a nullable extra, because
 * a task with no due instant is a legal state and "absent" and "null" must not be conflated.
 */
internal object ReminderIntents {

    const val ACTION_FIRE = "com.lwq.baoku.core.reminder.action.FIRE"
    const val ACTION_COMPLETE = "com.lwq.baoku.core.reminder.action.COMPLETE"

    const val EXTRA_TASK_ID = "com.lwq.baoku.core.reminder.extra.TASK_ID"
    const val EXTRA_HAS_DUE = "com.lwq.baoku.core.reminder.extra.HAS_DUE"
    const val EXTRA_DUE_AT = "com.lwq.baoku.core.reminder.extra.DUE_AT"

    private const val URI_SCHEME = "lwq"
    private const val URI_HOST = "reminder"

    private val FLAGS_IMMUTABLE = PendingIntent.FLAG_IMMUTABLE
    private val FLAGS_UPDATE = PendingIntent.FLAG_UPDATE_CURRENT or FLAGS_IMMUTABLE
    private val FLAGS_NO_CREATE = PendingIntent.FLAG_NO_CREATE or FLAGS_IMMUTABLE

    /** Arms-side intent: "this task's reminder is due". */
    fun firePendingIntent(context: Context, taskId: Long, dueAt: Instant?): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            requestCode(taskId),
            fireIntent(context, taskId).putExpected(taskId, dueAt),
            FLAGS_UPDATE,
        )

    /**
     * The already-created version of [firePendingIntent], or `null` when nothing is armed.
     *
     * Used for cancelling: `FLAG_NO_CREATE` never mints a new intent, so dropping a reminder
     * for a task that never had one cannot leave a stray `PendingIntent` behind.
     */
    fun armedFirePendingIntent(context: Context, taskId: Long): PendingIntent? =
        PendingIntent.getBroadcast(context, requestCode(taskId), fireIntent(context, taskId), FLAGS_NO_CREATE)

    /** Notification-action intent: "the user says this period is done". */
    fun completePendingIntent(context: Context, taskId: Long, dueAt: Instant?): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            requestCode(taskId),
            completeIntent(context, taskId).putExpected(taskId, dueAt),
            FLAGS_UPDATE,
        )

    private fun fireIntent(context: Context, taskId: Long): Intent =
        Intent(context, ReminderActionReceiver::class.java)
            .setAction(ACTION_FIRE)
            .setData(uri(taskId, suffix = null))

    private fun completeIntent(context: Context, taskId: Long): Intent =
        Intent(context, ReminderActionReceiver::class.java)
            .setAction(ACTION_COMPLETE)
            .setData(uri(taskId, suffix = "complete"))

    private fun uri(taskId: Long, suffix: String?): Uri =
        Uri.Builder()
            .scheme(URI_SCHEME)
            .authority(URI_HOST)
            .appendPath(taskId.toString())
            .apply { if (suffix != null) appendPath(suffix) }
            .build()

    private fun requestCode(taskId: Long): Int = taskId.hashCode()

    private fun Intent.putExpected(taskId: Long, dueAt: Instant?): Intent = apply {
        putExtra(EXTRA_TASK_ID, taskId)
        putExtra(EXTRA_HAS_DUE, dueAt != null)
        putExtra(EXTRA_DUE_AT, dueAt?.toEpochMilli() ?: 0L)
    }
}

/** The task this intent is about, or `null` when the intent was not built by this module. */
internal fun Intent.taskIdExtra(): Long? =
    if (hasExtra(ReminderIntents.EXTRA_TASK_ID)) getLongExtra(ReminderIntents.EXTRA_TASK_ID, -1L) else null

/**
 * The due instant the alarm was armed against, with `null` meaning "the task had no due instant".
 *
 * This is the value a fired alarm is checked against: if the row's due instant has moved on, the
 * alarm is stale and must stay silent.
 */
internal fun Intent.expectedDueExtra(): Instant? =
    if (getBooleanExtra(ReminderIntents.EXTRA_HAS_DUE, false)) {
        Instant.ofEpochMilli(getLongExtra(ReminderIntents.EXTRA_DUE_AT, 0L))
    } else {
        null
    }
