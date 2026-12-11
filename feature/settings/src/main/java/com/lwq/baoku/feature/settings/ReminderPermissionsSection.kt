package com.lwq.baoku.feature.settings

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
// The miuix icon set also exports a `Settings` name; the alias keeps the platform class usable
// below while `MiuixIcons.Regular.Settings` stays spelled the way the rest of the app spells it.
import android.provider.Settings as SystemSettings
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.lwq.baoku.core.designsystem.components.LwqSettingsGroup
import com.lwq.baoku.core.designsystem.components.LwqSettingsRow
import com.lwq.baoku.core.reminder.taskReminders
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Alarm
import top.yukonga.miuix.kmp.icon.extended.Settings

/**
 * The system facts task reminders depend on, and nothing else.
 *
 * The rows report state instead of owning it: the notification grant, the app-wide notification
 * switch and the exact-alarm grant all live in system settings, so the only honest UI is a
 * reading of the platform's own answer plus a way to get there. The screen therefore never arms,
 * cancels or downgrades an alarm itself — granting exact alarms is followed by one
 * `TaskReminders.rescheduleAll()` pass, which is the same policy every other entry point goes
 * through.
 */
@Composable
internal fun ReminderPermissionsSection(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val appContext = context.applicationContext
    val scope = rememberCoroutineScope()

    val initial = remember { readReminderAccess(context) }
    var access by remember { mutableStateOf(initial) }
    // A denial from the in-app dialog is worth showing: on API 33+ a second request can be
    // swallowed by the system without any prompt, and a row that keeps saying "点击请求" would
    // then look broken. After a denial the row points at the system page instead.
    var notificationDenied by remember { mutableStateOf(false) }

    // Last exact-alarm grant seen. Deliberately not Compose state: it exists to detect one
    // transition inside refresh(), and as state it would re-run the pass on unrelated recompositions.
    val lastExactAlarm = remember { ExactAlarmHandoff(initial.exactAlarmAllowed) }

    val refresh = {
        val next = readReminderAccess(context)
        val wasAllowed = lastExactAlarm.allowed
        access = next
        lastExactAlarm.allowed = next.exactAlarmAllowed
        // The one transition that leaves stored reminders unscheduled: while the grant was
        // missing, TaskReminders cancelled every alarm rather than firing an inexact one. The
        // user just fixed that in system settings, so the saved future reminders get their
        // alarms back — once, off the main thread, through the module's own seam.
        if (wasAllowed == false && next.exactAlarmAllowed) {
            scope.launch {
                withContext(Dispatchers.IO) { taskReminders(appContext).rescheduleAll() }
            }
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        notificationDenied = !granted
        refresh()
    }

    // Coming back from the permission dialog and from system settings both land here.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { refresh() }

    val runtimeNotificationRequest = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

    LwqSettingsGroup(title = "提醒", modifier = modifier) {
        LwqSettingsRow(
            title = "通知权限",
            subtitle = when {
                access.notificationsAllowed -> "已允许 · 点击管理通知"
                access.notificationsGranted -> "系统通知已关闭 · 点击开启"
                runtimeNotificationRequest && !notificationDenied -> "未允许 · 点击请求授权"
                else -> "未允许 · 点击在系统设置中开启"
            },
            icon = MiuixIcons.Regular.Settings,
            onClick = {
                when {
                    // The grant is held and only the system switch is off: a permission request
                    // would return instantly and change nothing, so the switch is where to go.
                    access.notificationsGranted -> openNotificationSettings(appContext)
                    runtimeNotificationRequest && !notificationDenied ->
                        permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)

                    else -> openNotificationSettings(appContext)
                }
            },
            trailing = { Chevron() },
        )

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            LwqSettingsRow(
                title = "精确闹钟",
                subtitle = if (access.exactAlarmAllowed) {
                    "已允许 · 提醒准时触发"
                } else {
                    "未允许 · 提醒不会触发，点击授权"
                },
                icon = MiuixIcons.Regular.Alarm,
                onClick = { openExactAlarmSettings(appContext) },
                trailing = { Chevron() },
            )
        } else {
            // API 26-30 arms exact alarms without a grant. A switch here would toggle nothing.
            LwqSettingsRow(
                title = "精确闹钟",
                subtitle = "当前系统无需额外权限",
                icon = MiuixIcons.Regular.Alarm,
            )
        }
    }
}

/** What the platform currently says about both grants. */
private data class ReminderAccess(
    val notificationsGranted: Boolean,
    val notificationsEnabled: Boolean,
    val exactAlarmAllowed: Boolean,
) {
    /**
     * The row's single answer. The two notification facts are not the same one: the runtime
     * grant can be held while the app-wide switch is off, and reminders are silent in exactly
     * that state, so "allowed" has to mean both.
     */
    val notificationsAllowed: Boolean get() = notificationsGranted && notificationsEnabled
}

/** Remembers the previously observed exact-alarm grant so one transition can be detected. */
private class ExactAlarmHandoff(var allowed: Boolean?)

private fun readReminderAccess(context: Context): ReminderAccess = ReminderAccess(
    notificationsGranted = notificationsGranted(context),
    notificationsEnabled = systemNotificationsEnabled(context),
    exactAlarmAllowed = exactAlarmAllowed(context),
)

/**
 * API 33+ holds the runtime grant; below that there is no runtime grant to hold, so the answer
 * is always `true` and the system switch alone decides.
 */
private fun notificationsGranted(context: Context): Boolean =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
    } else {
        true
    }

/** The app-wide switch in system settings. Off here means silent even with the grant held. */
private fun systemNotificationsEnabled(context: Context): Boolean =
    context.getSystemService(NotificationManager::class.java)?.areNotificationsEnabled() == true

/** API 31+ can refuse exact alarms; below that exact alarms need no permission at all. */
private fun exactAlarmAllowed(context: Context): Boolean =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        context.getSystemService(AlarmManager::class.java)?.canScheduleExactAlarms() == true
    } else {
        true
    }

private fun openNotificationSettings(context: Context) {
    val intent = Intent(SystemSettings.ACTION_APP_NOTIFICATION_SETTINGS)
        .putExtra(SystemSettings.EXTRA_APP_PACKAGE, context.packageName)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    startSafely(context, intent)
}

private fun openExactAlarmSettings(context: Context) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
    // The package uri is what makes the system open this app's row instead of a generic list.
    val intent = Intent(SystemSettings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM)
        .setData(Uri.fromParts("package", context.packageName, null))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    startSafely(context, intent)
}

/**
 * A ROM without the settings activity behind these actions must not crash the settings screen;
 * the row keeps showing the platform's real answer either way.
 */
private fun startSafely(context: Context, intent: Intent) {
    runCatching { context.startActivity(intent) }
        .onFailure { error -> Log.w(TAG, "cannot open ${intent.action}", error) }
}

private const val TAG = "LwqSettings"
