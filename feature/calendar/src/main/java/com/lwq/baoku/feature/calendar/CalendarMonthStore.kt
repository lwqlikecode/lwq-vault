package com.lwq.baoku.feature.calendar

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.time.YearMonth

/**
 * The month every calendar entry point is currently looking at.
 *
 * Process-level rather than per-ViewModel because the calendar has **two identities** during the
 * transition: `calendar` (the main-bar tab) and `toolbox/calendar` (the toolbox entry). Those are
 * two routes and therefore two back stack entries, so a month held inside either screen's
 * ViewModel would let "the same calendar" show two different months depending on which door the
 * user came through.
 *
 * Same shape as `LwqSettingsStore`: one fact, one owner, read through a StateFlow.
 */
object CalendarMonthStore {

    private val _month = MutableStateFlow(YearMonth.now())
    val month: StateFlow<YearMonth> = _month

    fun shift(months: Long) {
        _month.value = _month.value.plusMonths(months)
    }

    fun backToToday() {
        _month.value = YearMonth.now()
    }
}
