package com.lwq.baoku.feature.calendar

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lwq.baoku.core.calendar.CalendarEventLinks
import com.lwq.baoku.core.calendar.CalendarSync
import com.lwq.baoku.core.calendar.RevokeOutcome
import com.lwq.baoku.core.calendar.SyncOutcome
import com.lwq.baoku.core.calendar.SystemCalendar
import com.lwq.baoku.core.calendar.systemCalendarGateway
import com.lwq.baoku.core.data.model.Task
import com.lwq.baoku.core.designsystem.components.LwqButton
import com.lwq.baoku.core.designsystem.components.LwqDialogSheet
import com.lwq.baoku.core.designsystem.components.LwqSheetHeader
import com.lwq.baoku.core.designsystem.components.LwqSheetPosition
import com.lwq.baoku.core.designsystem.components.LwqText
import com.lwq.baoku.core.designsystem.theme.LocalLwqTokens
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val CalendarPermissions = arrayOf(
    Manifest.permission.READ_CALENDAR,
    Manifest.permission.WRITE_CALENDAR,
)

/** Which of the sheet's two jobs is on the IO dispatcher right now. */
private enum class SheetJob { None, Writing, Revoking }

/**
 * Writes the month's tasks into one system calendar, and takes them back out again.
 *
 * The picker is a plain list of rows rather than `LwqSelectRow`: that row opens a `Popup`, and a
 * popup inside a dialog is a second window stacked on the first — the same shape that produced
 * the "keyboard floating over a closed sheet" class of bugs. A list costs four lines and cannot
 * desynchronise from the dialog's own window.
 *
 * Removal is a **separate** control from the write button, not its inverse: it does not care which
 * calendar is selected (an event already written stays where it was written), and it acts on the
 * ids of the month's tasks, so it removes exactly the set the write button would have touched.
 *
 * The two jobs are given **different** task sets on purpose. [openTasks] is what gets written — a
 * finished task is not something the calendar should nag about. [revokeTaskIds] is every dated id
 * in the month, finished ones included: an event written while the task was open must still be
 * removable after it was completed. Feeding the write set to both would quietly make "finished →
 * the event is stuck there forever" true.
 */
@Composable
fun CalendarSyncSheet(
    visible: Boolean,
    openTasks: List<Task>,
    revokeTaskIds: List<Long>,
    onDismiss: () -> Unit,
    onExited: () -> Unit = {},
) {
    // One session per open: a sheet that finished closing re-reads the writable calendars and
    // forgets the last outcome, while a reopened-mid-exit one keeps what it was showing.
    var session by remember { mutableIntStateOf(0) }
    key(session) {
        CalendarSyncSheetSession(
            visible = visible,
            openTasks = openTasks,
            revokeTaskIds = revokeTaskIds,
            onDismiss = onDismiss,
            onExited = {
                session += 1
                onExited()
            },
        )
    }
}

@Composable
private fun CalendarSyncSheetSession(
    visible: Boolean,
    openTasks: List<Task>,
    revokeTaskIds: List<Long>,
    onDismiss: () -> Unit,
    onExited: () -> Unit,
) {
    val context = LocalContext.current
    val tokens = LocalLwqTokens.current
    val scope = rememberCoroutineScope()

    var granted by remember { mutableStateOf(hasCalendarPermission(context)) }
    var calendars by remember { mutableStateOf<List<SystemCalendar>>(emptyList()) }
    var selectedId by remember { mutableStateOf<Long?>(null) }
    var job by remember { mutableStateOf(SheetJob.None) }
    var outcome by remember { mutableStateOf<SyncOutcome?>(null) }
    var revokeOutcome by remember { mutableStateOf<RevokeOutcome?>(null) }

    // The write path skips a task with no date; the removal side is handed its ids by the caller,
    // which is the only place that still sees the finished rows this sheet must not write.
    val busy = job != SheetJob.None

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { result ->
        granted = CalendarPermissions.all { result[it] == true }
    }

    // Calendars are only readable once the permission is in hand, and the permission can arrive
    // long after the sheet opened (the launcher is asynchronous).
    LaunchedEffect(granted) {
        if (granted) {
            calendars = withContext(Dispatchers.IO) {
                systemCalendarGateway(context.applicationContext).writableCalendars()
            }
            if (selectedId == null) selectedId = calendars.firstOrNull()?.id
        }
    }

    LwqDialogSheet(
        visible = visible,
        onDismiss = onDismiss,
        position = LwqSheetPosition.Bottom,
        onExited = onExited,
    ) {
        LwqSheetHeader("写入系统日历") {
            LwqButton(onClick = onDismiss, label = "关闭")
        }
        Spacer(Modifier.height(8.dp))
        LwqText(
            text = "只会往系统日历里写，不会把系统日历的改动读回来。写过的事件下次更新而不是再写一条。",
            fontSize = 12.sp,
            color = tokens.colors.textSecondary,
        )
        Spacer(Modifier.height(14.dp))

        when {
            !granted -> {
                LwqText(
                    text = "需要日历读写权限才能找到可写入的日历，并识别之前写过的事件。",
                    fontSize = 13.sp,
                    color = tokens.colors.textSecondary,
                )
                Spacer(Modifier.height(12.dp))
                LwqButton(
                    onClick = { permissionLauncher.launch(CalendarPermissions) },
                    label = "授予日历权限",
                )
            }

            calendars.isEmpty() -> {
                LwqText(
                    text = "这台设备上没有可写入的日历。请在系统日历应用里添加一个账号或本地日历后再试。",
                    fontSize = 13.sp,
                    color = tokens.colors.textSecondary,
                )
            }

            else -> {
                LwqText(text = "目标日历", fontSize = 13.sp, fontWeight = FontWeight.Medium)
                Spacer(Modifier.height(6.dp))
                calendars.forEach { calendar ->
                    CalendarRow(
                        calendar = calendar,
                        selected = calendar.id == selectedId,
                        onClick = { selectedId = calendar.id },
                    )
                    Spacer(Modifier.height(6.dp))
                }

                Spacer(Modifier.height(8.dp))
                outcome?.let { result ->
                    LwqText(
                        text = describe(result),
                        fontSize = 12.sp,
                        color = if (result.failed > 0) tokens.colors.danger else tokens.colors.textSecondary,
                    )
                    Spacer(Modifier.height(10.dp))
                }

                LwqButton(
                    onClick = {
                        val target = selectedId ?: return@LwqButton
                        job = SheetJob.Writing
                        outcome = null
                        scope.launch {
                            val result = withContext(Dispatchers.IO) {
                                sync(context).sync(tasks = openTasks, calendarId = target)
                            }
                            outcome = result
                            job = SheetJob.None
                        }
                    },
                    label = if (job == SheetJob.Writing) "写入中…" else "写入 ${openTasks.size} 条",
                    enabled = !busy && openTasks.isNotEmpty(),
                )
            }
        }

        // Removal needs the permission and a known set of ids — never a writable calendar, because
        // it only has to delete events that already exist.
        if (granted && revokeTaskIds.isNotEmpty()) {
            Spacer(Modifier.height(18.dp))
            LwqText(text = "从系统日历移除", fontSize = 13.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(4.dp))
            LwqText(
                text = "删掉本月这 ${revokeTaskIds.size} 条待办之前写进系统日历的事件。事件写在哪个日历都行，与上面选中的目标日历无关。",
                fontSize = 12.sp,
                color = tokens.colors.textSecondary,
            )
            revokeOutcome?.let { result ->
                Spacer(Modifier.height(8.dp))
                LwqText(
                    text = describe(result),
                    fontSize = 12.sp,
                    color = if (result.failed > 0) tokens.colors.danger else tokens.colors.textSecondary,
                )
            }
            Spacer(Modifier.height(10.dp))
            LwqButton(
                onClick = {
                    job = SheetJob.Revoking
                    revokeOutcome = null
                    scope.launch {
                        val result = withContext(Dispatchers.IO) {
                            sync(context).revoke(revokeTaskIds)
                        }
                        revokeOutcome = result
                        job = SheetJob.None
                    }
                },
                label = if (job == SheetJob.Revoking) "移除中…" else "移除本月 ${revokeTaskIds.size} 条",
                enabled = !busy,
            )
        }
        Spacer(Modifier.height(8.dp))
    }
}

/**
 * One sync object per call.
 *
 * The sheet is a short-lived overlay over a shared month store, and both jobs run on the IO
 * dispatcher; constructing it here keeps the "no DI framework in this module" rule and matches how
 * the write button already did it.
 */
private fun sync(context: Context): CalendarSync = CalendarSync(
    gateway = systemCalendarGateway(context.applicationContext),
    links = CalendarEventLinks(context.applicationContext),
)

@Composable
private fun CalendarRow(
    calendar: SystemCalendar,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val tokens = LocalLwqTokens.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(tokens.shapes.small))
            .background(if (selected) tokens.colors.primaryContainer else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(Modifier.weight(1f)) {
            LwqText(text = calendar.label, fontSize = 14.sp)
            calendar.accountLabel?.let {
                Spacer(Modifier.height(2.dp))
                LwqText(text = it, fontSize = 11.sp, color = tokens.colors.textSecondary)
            }
        }
        if (selected) {
            LwqText(text = "✓", fontSize = 14.sp, color = tokens.colors.primary)
        }
    }
}

private fun describe(outcome: SyncOutcome): String {
    val parts = buildList {
        if (outcome.created > 0) add("新建 ${outcome.created} 条")
        if (outcome.updated > 0) add("更新 ${outcome.updated} 条")
        if (outcome.skipped > 0) add("跳过 ${outcome.skipped} 条")
        if (outcome.failed > 0) add("失败 ${outcome.failed} 条")
    }
    val summary = if (parts.isEmpty()) "没有可写入的待办" else parts.joinToString("，")
    return outcome.reason?.let { "$summary（$it）" } ?: summary
}

private fun describe(outcome: RevokeOutcome): String {
    val parts = buildList {
        if (outcome.deleted > 0) add("删除 ${outcome.deleted} 条")
        if (outcome.alreadyAbsent > 0) add("已不存在 ${outcome.alreadyAbsent} 条")
        if (outcome.failed > 0) add("失败 ${outcome.failed} 条")
    }
    val summary = if (parts.isEmpty()) "没有可移除的事件" else parts.joinToString("，")
    return outcome.reason?.let { "$summary（$it）" } ?: summary
}

private fun hasCalendarPermission(context: Context): Boolean =
    CalendarPermissions.all {
        context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED
    }
