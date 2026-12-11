package com.lwq.baoku.core.designsystem.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lwq.baoku.core.designsystem.theme.LocalLwqTokens
import java.time.LocalDate
import java.time.YearMonth

/**
 * Month grid, with no dialog around it.
 *
 * Deliberately not wrapped in a sheet here: the task editor wants it **inline**, expanded
 * under its own "选择日期" row. Putting a dialog inside the editor's dialog would mean two
 * windows stacked, and the outer one holds input focus — the exact combination that leaves a
 * keyboard floating over a closed sheet (see ARCHITECTURE "浮层与焦点"). Only [LwqDatePickerSheet]
 * adds the dialog, for callers that have no sheet of their own.
 *
 * Weeks start on Monday — the app is Chinese-first, and a Sunday-first grid puts the weekend
 * in the wrong place for how a week is read here.
 *
 * @param selected highlighted day, or null when nothing is chosen yet.
 * @param onSelect called for a day tap; the caller decides whether to collapse the grid.
 */
@Composable
fun LwqMonthGrid(
    selected: LocalDate?,
    onSelect: (LocalDate) -> Unit,
    modifier: Modifier = Modifier,
    initialMonth: YearMonth? = null,
) {
    val tokens = LocalLwqTokens.current
    val today = remember { LocalDate.now() }
    var month by remember(initialMonth, selected) {
        mutableStateOf(initialMonth ?: selected?.let(YearMonth::from) ?: YearMonth.from(today))
    }

    Column(modifier) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            MonthArrow(label = "‹") { month = month.minusMonths(1) }
            Spacer(Modifier.weight(1f))
            LwqText(
                text = "${month.year} 年 ${month.monthValue} 月",
                fontSize = 16.sp,
                fontWeight = FontWeight.Medium,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.weight(1f))
            MonthArrow(label = "›") { month = month.plusMonths(1) }
        }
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

        // DayOfWeek.value is 1..7 starting at Monday, so leading blanks are value - 1.
        val lead = month.atDay(1).dayOfWeek.value - 1
        val dayCount = month.lengthOfMonth()
        val rows = (lead + dayCount + 6) / 7
        for (row in 0 until rows) {
            Row(Modifier.fillMaxWidth()) {
                for (column in 0 until 7) {
                    val dayNumber = row * 7 + column - lead + 1
                    Box(
                        modifier = Modifier.weight(1f).aspectRatio(1f).padding(2.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (dayNumber in 1..dayCount) {
                            val date = month.atDay(dayNumber)
                            DayCell(
                                date = date,
                                selected = selected == date,
                                today = date == today,
                                onClick = { onSelect(date) },
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * [LwqMonthGrid] in a sheet, for callers that are not already inside one.
 *
 * Same lifetime rule as [LwqDialogSheet]: [visible] stays true until the exit has played out,
 * and only then is [onExited] called.
 *
 * @param onPick the chosen date, or null for "no due date". The caller closes the sheet.
 */
@Composable
fun LwqDatePickerSheet(
    visible: Boolean,
    initial: LocalDate?,
    onDismiss: () -> Unit,
    onPick: (LocalDate?) -> Unit,
    modifier: Modifier = Modifier,
    onExited: () -> Unit = {},
) {
    // Same session rule as every other overlay: the highlighted day survives an exit that gets
    // reopened, and a sheet that finished closing starts again from [initial] next time.
    var session by remember { mutableIntStateOf(0) }
    key(session) {
        LwqDatePickerSheetSession(
            visible = visible,
            initial = initial,
            onDismiss = onDismiss,
            onPick = onPick,
            modifier = modifier,
            onExited = {
                session += 1
                onExited()
            },
        )
    }
}

@Composable
private fun LwqDatePickerSheetSession(
    visible: Boolean,
    initial: LocalDate?,
    onDismiss: () -> Unit,
    onPick: (LocalDate?) -> Unit,
    modifier: Modifier,
    onExited: () -> Unit,
) {
    val today = remember { LocalDate.now() }
    var selected by remember(initial) { mutableStateOf(initial) }

    LwqDialogSheet(
        visible = visible,
        onDismiss = onDismiss,
        modifier = modifier,
        position = LwqSheetPosition.Center,
        onExited = onExited,
    ) {
        LwqMonthGrid(
            selected = selected,
            onSelect = { selected = it },
            initialMonth = YearMonth.from(initial ?: today),
        )
        Spacer(Modifier.height(12.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
        ) {
            LwqButton(onClick = { onPick(null) }, label = "无截止")
            LwqButton(onClick = { onPick(today) }, label = "今天")
            LwqButton(onClick = { onPick(selected ?: today) }, label = "确定")
        }
    }
}

private val WeekdayLabels = listOf("一", "二", "三", "四", "五", "六", "日")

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
private fun DayCell(
    date: LocalDate,
    selected: Boolean,
    today: Boolean,
    onClick: () -> Unit,
) {
    val tokens = LocalLwqTokens.current
    Column(
        modifier = Modifier
            .size(36.dp)
            .clip(CircleShape)
            .background(if (selected) tokens.colors.primary else Color.Transparent)
            // Today keeps an outline when it is not the selected day: it is a landmark, not a
            // selection, and the two must stay distinguishable.
            .then(
                if (today && !selected) {
                    Modifier.border(1.dp, tokens.colors.primary, CircleShape)
                } else {
                    Modifier
                },
            )
            .clickable(onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        LwqText(
            text = "${date.dayOfMonth}",
            fontSize = 14.sp,
            fontWeight = if (today) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) tokens.colors.onPrimary else tokens.colors.textPrimary,
            textAlign = TextAlign.Center,
        )
    }
}
