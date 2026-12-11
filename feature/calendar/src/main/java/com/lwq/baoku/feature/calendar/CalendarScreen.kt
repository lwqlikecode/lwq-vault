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
import com.lwq.baoku.core.designsystem.components.LwqIconButton
import com.lwq.baoku.core.designsystem.components.LwqText
import com.lwq.baoku.core.designsystem.navigation.LocalBottomBarInset
import com.lwq.baoku.core.designsystem.theme.LocalLwqTokens
import java.time.LocalDate
import java.time.YearMonth
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Back

private val WeekdayLabels = listOf("一", "二", "三", "四", "五", "六", "日")

/** Dots one cell may show, split between open and finished. */
private const val MaxDots = 3

/** Finished dots are the same hue at reduced weight: activity, not a second category of alert. */
private const val DoneDotAlpha = 0.35f

/**
 * Month view.
 *
 * The grid shows a dot per due task rather than a count: at this cell size a two-digit number
 * reads as a badge and competes with the day number, while three dots answer "is anything here"
 * at a glance — which is the only question a month grid has to answer. Finished tasks keep a dot
 * of their own (same hue, lighter), so a day whose work is done still looks like a day that had
 * work on it. Tapping a day opens the day view; the day itself is where the titles live.
 *
 * Both entry points (main-bar tab and toolbox) render this exact composable. The month comes from
 * [CalendarMonthStore], not from local state, so the two doors cannot disagree.
 *
 * The two doors do differ in *hierarchy*, and that is what [onBack] carries. The main-bar tab is a
 * first-level page: it is one of the destinations the bottom bar switches between, so it must not
 * paint an in-page back button — [onBack] stays `null` and the title row is untouched. Reached from
 * the toolbox, this same screen is a pushed sub-page with no way out of it on its own, so the
 * caller hands in `popBackStack` and the row grows a leading back button. Keeping it a nullable
 * parameter rather than a flag is deliberate: a caller can only get the button by actually
 * supplying the pop, so "visible back action that does nothing" cannot be written by accident.
 */
@Composable
fun CalendarScreen(
    onOpenDay: (LocalDate) -> Unit,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val vm: CalendarViewModel = viewModel(factory = CalendarViewModel.factory(context.applicationContext))
    val month by vm.month.collectAsStateWithLifecycle()
    val tasks by vm.tasks.collectAsStateWithLifecycle()

    val tokens = LocalLwqTokens.current
    val inset = LocalBottomBarInset.current
    val today = remember { LocalDate.now() }
    // Recomputed only when the month list changes; see dayMarks() for what it counts and why a
    // task with no due date cannot appear on the grid at all.
    val marks = remember(tasks) { tasks.dayMarks() }
    var showSync by remember { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp),
    ) {
        Spacer(Modifier.height(16.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            // Only the toolbox door passes onBack; the main-bar tab renders the row it always has.
            // The 8.dp gap is symmetric with the day view's title row, so the two stacked pages
            // do not jump when the user moves between them.
            if (onBack != null) {
                LwqIconButton(
                    icon = MiuixIcons.Regular.Back,
                    onClick = onBack,
                    contentDescription = "返回",
                )
                Spacer(Modifier.width(8.dp))
            }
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
            marks = marks,
            onOpenDay = onOpenDay,
        )

        Spacer(Modifier.height(16.dp))
        SystemCalendarCard(
            dueCount = tasks.openOnly().size,
            onWrite = { showSync = true },
        )
        Spacer(Modifier.height(inset + 24.dp))
    }

    // Writing only ever feeds the open subset; removal needs the ids of **every** dated task,
    // finished ones included, or an event written before the task was completed could never
    // be taken back out.
    CalendarSyncSheet(
        visible = showSync,
        openTasks = tasks.openOnly(),
        revokeTaskIds = tasks.filter { it.dueAt != null }.map { it.id },
        onDismiss = { showSync = false },
    )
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
    marks: Map<LocalDate, DayMark>,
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
                                mark = marks[date] ?: DayMark(open = 0, done = 0),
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
    mark: DayMark,
    isToday: Boolean,
    onClick: () -> Unit,
) {
    val tokens = LocalLwqTokens.current
    // Open dots come first so a day that still has work reads as open at a glance even when its
    // three-dot budget is shared with finished ones.
    val openDots = minOf(mark.open, MaxDots)
    val doneDots = minOf(mark.done, MaxDots - openDots)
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
            repeat(openDots) {
                Box(
                    Modifier
                        .size(4.dp)
                        .clip(CircleShape)
                        .background(tokens.colors.primary),
                )
            }
            repeat(doneDots) {
                Box(
                    Modifier
                        .size(4.dp)
                        .clip(CircleShape)
                        .background(tokens.colors.primary.copy(alpha = DoneDotAlpha)),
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
