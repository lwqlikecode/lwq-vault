package com.lwq.baoku.feature.calendar

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.lwq.baoku.core.data.model.Importance
import com.lwq.baoku.core.data.model.Task
import com.lwq.baoku.core.designsystem.components.LwqCard
import com.lwq.baoku.core.designsystem.components.LwqEmptyState
import com.lwq.baoku.core.designsystem.components.LwqIconButton
import com.lwq.baoku.core.designsystem.components.LwqText
import com.lwq.baoku.core.designsystem.navigation.LocalBottomBarInset
import com.lwq.baoku.core.designsystem.theme.LocalLwqTokens
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Back
import top.yukonga.miuix.kmp.icon.extended.Months

private val TimeFormat = DateTimeFormatter.ofPattern("HH:mm")
private val WeekdayNames = listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")

/**
 * Day view: everything due on one date.
 *
 * A full-screen route rather than an expanding panel under the month grid. It is also the first
 * page in the app whose route is declared by a **tool** (`CalendarTool.immersiveRoutes`), which is
 * what finally exercises the aggregation path that until now only type-checked.
 *
 * Filters its single date out of the query result for the month it was given, instead of reading
 * the month grid's list. Each destination queries its own month source, so the rows here and the
 * dots on the grid are not guaranteed to agree.
 *
 * The month it queries is **its own route date's**, handed to the ViewModel as an explicit
 * `initialMonth`. Reading the shared [CalendarMonthStore] here would make a restored route (after
 * a process restart, where the store is back on "now") show an empty screen for a day that has
 * tasks. Passing it through the factory also aligns the shared month, so the month grid the user
 * returns to is the one they were reading.
 *
 * [onOpenTask] is a plain `(Long) -> Unit` rather than a `NavController`: this module must not
 * depend on `:feature:tasks` to reach its detail screen, so the host supplies the navigation and
 * the route string comes from the `core:feature-api` contract.
 */
@Composable
fun CalendarDayScreen(
    date: LocalDate,
    onBack: () -> Unit,
    onOpenTask: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val dateMonth = remember(date) { dayViewMonth(date) }
    val vm: CalendarViewModel = viewModel(
        factory = CalendarViewModel.factory(
            context = context.applicationContext,
            initialMonth = dateMonth,
        ),
    )
    val tasks by vm.tasks.collectAsStateWithLifecycle()

    val tokens = LocalLwqTokens.current
    val inset = LocalBottomBarInset.current
    val today = remember { LocalDate.now() }
    val dayTasks = remember(tasks, date) { tasks.dueOn(date) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LwqIconButton(
                icon = MiuixIcons.Regular.Back,
                onClick = onBack,
                contentDescription = "返回",
            )
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                LwqText(
                    text = "${date.monthValue} 月 ${date.dayOfMonth} 日",
                    fontSize = 24.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.height(2.dp))
                LwqText(
                    text = buildString {
                        append(WeekdayNames[date.dayOfWeek.value - 1])
                        if (date == today) append(" · 今天")
                        append(" · ${dayTasks.size} 条待办")
                    },
                    fontSize = 12.sp,
                    color = tokens.colors.textSecondary,
                )
            }
        }
        Spacer(Modifier.height(16.dp))

        if (dayTasks.isEmpty()) {
            LwqEmptyState(
                title = "这一天没有待办",
                subtitle = "在待办页给任务选上这个日期，它就会出现在这里",
                icon = MiuixIcons.Regular.Months,
            )
        } else {
            dayTasks.forEach { task ->
                DayTaskCard(task = task, onClick = { onOpenTask(task.id) })
                Spacer(Modifier.height(8.dp))
            }
        }
        Spacer(Modifier.height(inset + 24.dp))
    }
}

@Composable
private fun DayTaskCard(task: Task, onClick: () -> Unit) {
    val tokens = LocalLwqTokens.current
    // A finished row stays in the day's record instead of vanishing from it, so it is marked as
    // finished rather than removed: struck through and in the secondary colour.
    val done = task.isDone
    // Click target: the shape is clipped and made clickable *outside* `LwqCard`, because the card
    // itself does no clipping and takes no `onClick`. Its internal padding sits further in than
    // this modifier, so the whole card is tappable, not just the text inside it.
    LwqCard(
        modifier = Modifier
            .clip(RoundedCornerShape(tokens.shapes.medium))
            .clickable(onClick = onClick),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                LwqText(
                    text = task.title,
                    // LwqText has no decoration parameter; a one-field style carries it without
                    // widening the shared component for a single caller.
                    style = if (done) TextStyle(textDecoration = TextDecoration.LineThrough) else null,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    color = if (done) tokens.colors.textSecondary else tokens.colors.textPrimary,
                )
                Spacer(Modifier.height(3.dp))
                LwqText(
                    text = buildString {
                        if (done) append("已完成 · ")
                        // A task with no due times is all-day; the flag is what decides, not the
                        // clock, so an all-day task never shows a made-up 00:00.
                        append(if (task.allDay) "全天" else task.dueAt?.let {
                            it.atZone(ZoneId.systemDefault()).format(TimeFormat)
                        } ?: "全天")
                        if (task.importance != Importance.None) append(" · ${task.importance.label()}")
                    },
                    fontSize = 12.sp,
                    color = tokens.colors.textSecondary,
                )
                if (task.notes.isNotBlank()) {
                    Spacer(Modifier.height(6.dp))
                    LwqText(
                        text = task.notes,
                        fontSize = 12.sp,
                        color = tokens.colors.textSecondary,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

private fun Importance.label(): String = when (this) {
    Importance.None -> "普通"
    Importance.Low -> "低"
    Importance.Medium -> "中"
    Importance.High -> "高"
}
