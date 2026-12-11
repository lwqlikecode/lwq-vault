package com.lwq.baoku.feature.calendar

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.time.LocalDate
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
 * Being process-level is also this store's one hazard: a process restart puts it back on
 * `YearMonth.now()` while Navigation can restore the user straight onto a **day route in another
 * month**. That is why a day view never reads its month from here — see [dayViewMonth] and
 * [dayMonthSource] — and why entering one calls [alignTo] so the month grid behind it agrees.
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

    /**
     * Points the shared month at [month], unconditionally.
     *
     * Not expressed as a `shift`: the caller knows which month it means (`YearMonth.from(date)`),
     * and a delta would have to be computed from a month that a restart has already invalidated.
     * Assigning an equal value emits nothing, so calling this on every entry into the same month
     * cannot re-trigger the task query.
     */
    fun alignTo(month: YearMonth) {
        _month.value = month
    }
}

/**
 * The month a day view must query: the month of its **route date**.
 *
 * The single rule that makes a restored day view survive a process restart. A day view that asked
 * the store instead would query whatever month the fresh process defaulted to and list nothing,
 * even though the tasks for the day it is showing exist.
 */
internal fun dayViewMonth(date: LocalDate): YearMonth = YearMonth.from(date)

/**
 * Month source pinned to [month] and never following [CalendarMonthStore].
 *
 * A day view has its own month by construction, so a shift made through the other entry point (or
 * the month grid under it) can never swap the list out from under a screen the user is reading.
 * The factory hands one of these in whenever a month is passed explicitly.
 */
internal fun pinnedMonth(month: YearMonth): StateFlow<YearMonth> = MutableStateFlow(month)
