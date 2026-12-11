package com.lwq.baoku.core.calendar

import android.provider.CalendarContract

/**
 * Which `CalendarContract.Events` column gets which value for one event.
 *
 * Pulled out of the gateway as a pure function for one reason: `ContentValues` is an Android class
 * and constructing one in a JVM unit test throws `Stub!`. The *decision* about which columns an
 * event needs — in particular whether it is a recurring event (`RRULE` + `DURATION`) or a one-off
 * (`DTEND`) — is the part that can be wrong in a way nobody notices until a user's calendar shows
 * the wrong schedule, so it has to be testable without a device. The column names are
 * `CalendarContract.Events.*` constants, which are compile-time inlined strings; only the
 * `ContentValues` box they are poured into stays on the Android side.
 *
 * Encoding: **key present with a `null` value means `putNull`** (clear that column), **key absent
 * means leave the column alone**. The distinction is not cosmetic — `updateEvent` reuses this map,
 * so "this event used to repeat and no longer does" is only expressible as an explicit `null`.
 *
 * @param taskId stamped into `CUSTOM_APP_URI` when non-null; omitted (not nulled) on update.
 * @param calendarId written only when creating; omitted on update, because moving an event between
 *   calendars is a different operation.
 * @param timeZoneId already resolved by the caller (`"UTC"` for all-day events, the device zone
 *   otherwise) so this function never reads the ambient time zone and stays deterministic.
 */
internal fun eventFieldValues(
    taskId: Long?,
    draft: CalendarEventDraft,
    calendarId: Long?,
    timeZoneId: String,
): Map<String, Any?> = buildMap<String, Any?> {
    // Absent, not null: on the update path we must not touch either column.
    if (calendarId != null) put(CalendarContract.Events.CALENDAR_ID, calendarId)
    if (taskId != null) put(CalendarContract.Events.CUSTOM_APP_URI, taskEventUri(taskId))

    put(CalendarContract.Events.TITLE, draft.title)
    put(CalendarContract.Events.DESCRIPTION, draft.description)
    put(CalendarContract.Events.DTSTART, draft.startMillis)
    put(CalendarContract.Events.ALL_DAY, if (draft.allDay) 1 else 0)
    put(CalendarContract.Events.EVENT_TIMEZONE, timeZoneId)
    // Reminders are out of scope for this module and are never written to the Reminders table.
    put(CalendarContract.Events.HAS_ALARM, 0)

    if (draft.rrule != null) {
        // A recurring event must not carry DTEND: providers derive each instance's end from
        // DURATION, and a leftover DTEND either wins (truncating the series) or makes the row
        // inconsistent depending on the provider.
        put(CalendarContract.Events.RRULE, draft.rrule)
        put(CalendarContract.Events.DURATION, durationOf(draft.startMillis, draft.endMillis))
        put(CalendarContract.Events.DTEND, null)
    } else {
        // The other half of the same contract, and the only guard against a stale rule: the
        // update path writes these same columns, so without the two nulls a once-recurring event
        // would keep repeating forever and only recoverable by editing it in the calendar app.
        put(CalendarContract.Events.RRULE, null)
        put(CalendarContract.Events.DURATION, null)
        put(CalendarContract.Events.DTEND, draft.endMillis)
    }
}

/**
 * RFC 2445 duration for a recurring event, in seconds: `PT<seconds>S`.
 *
 * `CalendarContract` reads `DURATION` in the RFC 2445 form, and seconds is the finest unit a task
 * can express here. A negative span (an end before the start) collapses to `PT0S` rather than a
 * negative duration, which providers reject.
 */
private fun durationOf(startMillis: Long, endMillis: Long): String =
    "PT${(endMillis - startMillis).coerceAtLeast(0L) / 1000L}S"
