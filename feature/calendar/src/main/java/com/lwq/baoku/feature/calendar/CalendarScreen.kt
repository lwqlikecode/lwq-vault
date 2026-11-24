package com.lwq.baoku.feature.calendar

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.lwq.baoku.core.designsystem.components.LwqButton
import com.lwq.baoku.core.designsystem.components.LwqCard
import com.lwq.baoku.core.designsystem.components.LwqText
import com.lwq.baoku.core.designsystem.navigation.LocalBottomBarInset
import com.lwq.baoku.core.designsystem.theme.LocalLwqTokens
import java.time.LocalDate
import java.time.YearMonth

private val WeekdayLabels = listOf("一", "二", "三", "四", "五", "六", "日")

/**
 * Month view.
 *
 * The grid shows a dot per due task rather than a count: at this cell size a two-digit number
 * reads as a badge and competes with the day number, while three dots answer "is anything here"
 * at a glance — which is the only question a month grid has to answer. Tapping a day opens the
 * day view; the day itself is where the titles live.
 *
 * Both entry points (main-bar tab and toolbox) render this exact composable. The month comes from
 * [CalendarMonthStore], not from local state, so the two doors cannot disagree.
 */
@Composable
fun CalendarScreen(
    onOpenDay: (LocalDate) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val vm: CalendarViewModel = viewModel(factory = CalendarViewModel.factory(context.applicationContext))
    val month by vm.month.collectAsStateWithLifecycle()
    val tasks by vm.tasks.collectAsStateWithLifecycle()

    val tokens = LocalLwqTokens.current
    val inset = LocalBottomBarInset.current
    val today = remember { LocalDate.now() }
    // Only days with a due date can carry a dot, and a task without one cannot be placed on the
    // grid at all, so the null bucket is dropped instead of spread over every empty cell.
    val dueCounts = remember(tasks) {
        tasks.mapNotNull { task -> task.dueDate()?.let { it to task } }
            .groupBy({ it.first }, { it.second })
            .mapValues { it.value.size }
    }
    var showSync by remember { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp),
    ) {
        Spacer(Modifier.height(16.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            LwqText(text = "日历", fontSize = 27.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.weight(1f))
            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .clickable { vm.today() }
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            ) {
                LwqText(text = "今天", fontSize = 14.sp, color = tokens.colors.primary)
            }
        }
        Spacer(Modifier.height(12.dp))

        MonthHeader(
            month = month,
            onPrevious = vm::previousMonth,
            onNext = vm::nextMonth,
        )
        Spacer(Modifier.height(10.dp))

        Row(Modifier.fillMaxWidth()) {
            WeekdayLabels.forEach { label ->
                LwqText(
                    text = label,
                    modifier = Modifier.weight(1f),
                    fontSize = 11.sp,
                    color = tokens.colors.textSecondary,
                    textAlign = TextAlign.Center,
                )
            }
        }
        Spacer(Modifier.height(4.dp))

        MonthGrid(
            month = month,
            today = today,
            dueCounts = dueCounts,
            onOpenDay = onOpenDay,
        )

        Spacer(Modifier.height(16.dp))
        SystemCalendarCard(
            dueCount = tasks.size,
            onWrite = { showSync = true },
        )
        Spacer(Modifier.height(inset + 24.dp))
    }

    if (showSync) {
        CalendarSyncSheet(
            tasks = tasks,
            onDismiss = { showSync = false },
        )
    }
}

@Composable
private fun MonthHeader(
    month: YearMonth,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        MonthArrow(label = "‹", onClick = onPrevious)
        Spacer(Modifier.weight(1f))
        LwqText(
            text = "${month.year} 年 ${month.monthValue} 月",
            fontSize = 17.sp,
            fontWeight = FontWeight.Medium,
        )
        Spacer(Modifier.weight(1f))
        MonthArrow(label = "›", onClick = onNext)
    }
}

@Composable
private fun MonthGrid(
    month: YearMonth,
    today: LocalDate,
    dueCounts: Map<LocalDate, Int>,
    onOpenDay: (LocalDate) -> Unit,
) {
    // DayOfWeek.value is 1..7 starting at Monday, so the leading blanks are value - 1.
    val lead = month.atDay(1).dayOfWeek.value - 1
    val dayCount = month.lengthOfMonth()
    val rows = (lead + dayCount + 6) / 7

    Column {
        for (row in 0 until rows) {
            Row(Modifier.fillMaxWidth()) {
                for (column in 0 until 7) {
                    val dayNumber = row * 7 + column - lead + 1
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .aspectRatio(0.92f)
                            .padding(2.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (dayNumber in 1..dayCount) {
                            val date = month.atDay(dayNumber)
                            DayCell(
                                day = dayNumber,
                                dueCount = dueCounts[date] ?: 0,
                                isToday = date == today,
                                onClick = { onOpenDay(date) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DayCell(
    day: Int,
    dueCount: Int,
    isToday: Boolean,
    onClick: () -> Unit,
) {
    val tokens = LocalLwqTokens.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .clip(RoundedCornerShape(10.dp))
            .background(if (isToday) tokens.colors.primaryContainer else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        LwqText(
            text = "$day",
            fontSize = 14.sp,
            fontWeight = if (isToday) FontWeight.SemiBold else FontWeight.Normal,
            color = if (isToday) tokens.colors.primary else tokens.colors.textPrimary,
        )
        Spacer(Modifier.height(4.dp))
        // Fixed-height dot strip: without it a day with no tasks would be one line shorter and
        // the whole grid would stagger.
        Row(
            modifier = Modifier.height(5.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            repeat(minOf(dueCount, 3)) {
                Box(
                    Modifier
                        .size(4.dp)
                        .clip(CircleShape)
                        .background(tokens.colors.primary),
                )
            }
        }
    }
}

@Composable
private fun MonthArrow(label: String, onClick: () -> Unit) {
    val tokens = LocalLwqTokens.current
    Box(
        modifier = Modifier
            .size(36.dp)
            .clip(CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        LwqText(
            text = label,
            fontSize = 20.sp,
            color = tokens.colors.textPrimary,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun SystemCalendarCard(dueCount: Int, onWrite: () -> Unit) {
    val tokens = LocalLwqTokens.current
    LwqCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                LwqText(text = "系统日历", fontSize = 15.sp, fontWeight = FontWeight.Medium)
                Spacer(Modifier.height(3.dp))
                LwqText(
                    text = if (dueCount == 0) {
                        "本月没有带日期的待办"
                    } else {
                        "把本月 $dueCount 条待办写入系统日历"
                    },
                    fontSize = 12.sp,
                    color = tokens.colors.textSecondary,
                )
            }
            Spacer(Modifier.width(12.dp))
            LwqButton(
                onClick = onWrite,
                label = "写入",
                enabled = dueCount > 0,
            )
        }
    }
}
