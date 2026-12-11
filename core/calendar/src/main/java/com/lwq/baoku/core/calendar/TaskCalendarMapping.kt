package com.lwq.baoku.core.calendar

import com.lwq.baoku.core.data.model.Task
import java.time.ZoneId
import java.time.ZoneOffset

/** Length of a timed event derived from a task that only carries a due instant. */
private const val DefaultEventMinutes = 30L

/**
 * Turns a task into an event, or null when there is nothing to put on a calendar.
 *
 * An all-day task anchors to **UTC midnight**, because that is how `CalendarContract` defines
 * all-day events: pass a local midnight and the event shows up on the previous day for anyone
 * east of UTC. A timed task keeps the instant it was stored with, so the event lands on the
 * same moment the app considers it due.
 */
fun Task.toCalendarDraft(zone: ZoneId = ZoneId.systemDefault()): CalendarEventDraft? {
    val due = dueAt ?: return null
    val start = if (allDay) {
        dueDate(zone)?.atStartOfDay(ZoneOffset.UTC)?.toInstant() ?: due
    } else {
        due
    }
    // UTC has no DST, so +86400s is exactly the next midnight for an all-day event.
    val end = if (allDay) start.plusSeconds(86_400) else start.plusSeconds(DefaultEventMinutes * 60)
    return CalendarEventDraft(
        title = title,
        description = notes,
        startMillis = start.toEpochMilli(),
        endMillis = end.toEpochMilli(),
        allDay = allDay,
        // Verbatim. Even a rule with stray whitespace or an unsupported FREQ is the user's, and a
        // rewritten rule is a rule the calendar app will silently disagree with.
        rrule = rrule,
    )
}
