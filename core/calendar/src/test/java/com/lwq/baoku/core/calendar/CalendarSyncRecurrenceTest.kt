package com.lwq.baoku.core.calendar

import android.provider.CalendarContract
import com.lwq.baoku.core.data.model.Task
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

/**
 * `Task.rrule` -> provider columns: `RRULE` + `DURATION` for a recurring event, `DTEND` for a
 * one-off, and — the part that is easy to get wrong and impossible to see in the UI — an explicit
 * `putNull` of the two recurrence columns when a rule is removed.
 *
 * Asserted through [eventFieldValues], the pure map the gateway pours into `ContentValues`, because
 * `ContentValues()` throws `Stub!` in a JVM test and [FakeSystemCalendarGateway] only keeps the
 * draft, not the columns. The column names are `CalendarContract.Events.*` compile-time strings, so
 * they are usable here without an Android runtime.
 *
 * The rule is never interpreted: not re-counted, not trimmed, not expanded. A rule the app "fixes"
 * is a rule the user's calendar app disagrees with.
 */
class CalendarSyncRecurrenceTest {

    private val daily = "FREQ=DAILY;COUNT=3"

    private fun fieldsOf(
        draft: CalendarEventDraft,
        taskId: Long? = 7L,
        calendarId: Long? = TestCalendarId,
        timeZoneId: String = TestZone.id,
    ): Map<String, Any?> = eventFieldValues(
        taskId = taskId,
        draft = draft,
        calendarId = calendarId,
        timeZoneId = timeZoneId,
    )

    private fun draftOf(task: Task): CalendarEventDraft =
        requireNotNull(task.toCalendarDraft(TestZone)) { "task without a due date has no draft" }

    // --- the rule travels verbatim -------------------------------------------------------------

    @Test
    fun carriesTheRuleUnchangedAllTheWayToDraftAndColumns() {
        val draft = draftOf(testTask(id = 7, rrule = daily))

        assertEquals("the rule must not be normalised", daily, draft.rrule)
        assertEquals(daily, fieldsOf(draft)[CalendarContract.Events.RRULE])
    }

    /**
     * A rule with stray whitespace is still the user's rule. Trimming it here would make us write a
     * different rule than the one stored on the task, and the two would drift on every edit.
     */
    @Test
    fun doesNotTrimOrRepairTheRule() {
        val spaced = "FREQ=DAILY; COUNT=3"
        val draft = draftOf(testTask(id = 7, rrule = spaced))

        assertEquals(spaced, draft.rrule)
        assertEquals(spaced, fieldsOf(draft)[CalendarContract.Events.RRULE])
    }

    // --- recurring: RRULE + DURATION, no DTEND -------------------------------------------------

    @Test
    fun recurringEventWritesDurationAndClearsDtend() {
        val draft = draftOf(testTask(id = 7, rrule = daily))
        val fields = fieldsOf(draft)

        assertTrue(
            "DTEND must be present-and-null so the column is putNull'ed",
            fields.containsKey(CalendarContract.Events.DTEND),
        )
        assertNull(fields[CalendarContract.Events.DTEND])
        assertEquals("PT1800S", fields[CalendarContract.Events.DURATION])
    }

    // --- one-off: DTEND restored, both recurrence columns cleared ------------------------------

    @Test
    fun oneOffEventClearsRuleAndDurationAndRestoresDtend() {
        val draft = draftOf(testTask(id = 7, rrule = null))
        val fields = fieldsOf(draft)

        assertTrue(fields.containsKey(CalendarContract.Events.RRULE))
        assertNull("a removed rule must be putNull'ed, not left alone", fields[CalendarContract.Events.RRULE])
        assertTrue(fields.containsKey(CalendarContract.Events.DURATION))
        assertNull("a leftover DURATION would keep the series alive", fields[CalendarContract.Events.DURATION])
        assertEquals(draft.endMillis, fields[CalendarContract.Events.DTEND])
    }

    // --- all-day events -------------------------------------------------------------------------

    @Test
    fun allDayRecurringEventUsesADayLongDuration() {
        val draft = draftOf(testTask(id = 7, allDay = true, rrule = "FREQ=WEEKLY"))

        assertEquals("PT86400S", fieldsOf(draft)[CalendarContract.Events.DURATION])
    }

    @Test
    fun allDayOneOffEventEndsAtTheNextUtcMidnight() {
        val draft = draftOf(testTask(id = 7, allDay = true))
        val utcMidnight = LocalDate.of(2026, 11, 28).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

        assertEquals(utcMidnight, draft.startMillis)
        assertEquals(utcMidnight + 86_400_000L, fieldsOf(draft)[CalendarContract.Events.DTEND])
        // The zone is the caller's decision (the gateway picks UTC for all-day); here we only pin
        // that whatever it picks is copied into the column verbatim.
        assertEquals(
            TestZone.id,
            fieldsOf(draft)[CalendarContract.Events.EVENT_TIMEZONE],
        )
    }

    // --- reminders stay out of this module -----------------------------------------------------

    @Test
    fun neverAsksForAnAlarm() {
        assertEquals(0, fieldsOf(draftOf(testTask(id = 7, rrule = daily)))[CalendarContract.Events.HAS_ALARM])
        assertEquals(0, fieldsOf(draftOf(testTask(id = 7)))[CalendarContract.Events.HAS_ALARM])
    }

    // --- the update path omits the identity columns instead of nulling them ---------------------

    @Test
    fun updatePathOmitsCalendarAndMarkerInsteadOfClearingThem() {
        val fields = fieldsOf(draftOf(testTask(id = 7, rrule = daily)), taskId = null, calendarId = null)

        assertFalse(
            "CALENDAR_ID absent means untouched; null would try to move the event",
            fields.containsKey(CalendarContract.Events.CALENDAR_ID),
        )
        assertFalse(
            "CUSTOM_APP_URI absent means untouched; null would drop our own marker",
            fields.containsKey(CalendarContract.Events.CUSTOM_APP_URI),
        )
        // The rest of the row is still written on update.
        assertEquals(daily, fields[CalendarContract.Events.RRULE])
    }

    // --- end to end through the sync loop ------------------------------------------------------

    /**
     * The draft layer is where the rule would be dropped by accident (a `copy()` that forgets it,
     * or a mapping that rebuilds the draft by hand). One run through [CalendarSync.sync] pins it.
     */
    @Test
    fun syncWritesTheRuleIntoTheEventItCreates() {
        val gateway = FakeSystemCalendarGateway()
        val links = InMemoryLinkStore()

        val outcome = CalendarSync(gateway, links)
            .sync(listOf(testTask(id = 7, rrule = daily)), TestCalendarId, TestZone)

        assertEquals(1, outcome.created)
        assertEquals(daily, gateway.events.getValue(100L).rrule)
        assertEquals(mapOf(TaskCalendarKey(calendarId = TestCalendarId, taskId = 7L) to 100L), links.snapshot())
    }

    /**
     * Dropping the rule in a later edit has to reach the provider as a clear. The fake keeps drafts
     * rather than columns, so this checks the half it can see (the draft no longer repeats); the
     * `putNull` half is covered by [oneOffEventClearsRuleAndDurationAndRestoresDtend], which is the
     * map the update path actually writes.
     */
    @Test
    fun syncWithoutTheRuleUpdatesTheEventToAOneOff() {
        val gateway = FakeSystemCalendarGateway()
        val links = InMemoryLinkStore()
        val sync = CalendarSync(gateway, links)
        sync.sync(listOf(testTask(id = 7, rrule = daily)), TestCalendarId, TestZone)

        val second = sync.sync(listOf(testTask(id = 7, rrule = null)), TestCalendarId, TestZone)

        assertEquals(0, second.created)
        assertEquals(1, second.updated)
        assertEquals(1, gateway.events.size)
        assertNull(gateway.events.getValue(100L).rrule)
        val updateFields = fieldsOf(gateway.events.getValue(100L), taskId = null, calendarId = null)
        assertNull(updateFields[CalendarContract.Events.RRULE])
        assertNull(updateFields[CalendarContract.Events.DURATION])
        assertEquals(gateway.events.getValue(100L).endMillis, updateFields[CalendarContract.Events.DTEND])
    }
}
