package com.lwq.baoku.core.calendar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Taking our events back out of the system calendar.
 *
 * The month sheet offers "write this month" next to "remove this month", and the second one has to
 * survive the same mess the first one does: a link map that is stale, a provider that refuses the
 * marker query, one event that somebody already deleted in their calendar app, and one delete that
 * throws in the middle of the batch.
 *
 * Identity resolution is deliberately the same order as the write path — local map, then
 * `CUSTOM_APP_URI` — so the sheet can never delete an event the write path would have updated.
 *
 * One task may own one event per calendar, so the counts here are **per task**: removing a task's
 * two events is one "deleted", not two.
 */
class CalendarSyncRevokeTest {

    private val calendarId = TestCalendarId

    private fun key(taskId: Long, calendarId: Long = TestCalendarId) =
        TaskCalendarKey(calendarId = calendarId, taskId = taskId)

    @Test
    fun revokingRemovesTheEventTheWriteJustCreated() {
        val gateway = FakeSystemCalendarGateway()
        val links = InMemoryLinkStore()
        val sync = CalendarSync(gateway, links)
        sync.sync(listOf(testTask(id = 7)), calendarId, TestZone)

        val outcome = sync.revoke(listOf(7L))

        assertEquals(1, outcome.deleted)
        assertEquals(0, outcome.alreadyAbsent)
        assertEquals(0, outcome.failed)
        assertNull(outcome.reason)
        assertEquals(listOf(100L), gateway.deleteCalls)
        assertTrue(gateway.events.isEmpty())
        assertTrue(links.snapshot().isEmpty())
        assertTrue(links.legacySnapshot().isEmpty())
    }

    @Test
    fun fallsBackToTheProviderMarkerWhenTheLocalMapWasLost() {
        val gateway = FakeSystemCalendarGateway().apply { seedLinkedEvent(eventId = 55L, taskId = 7L) }
        val links = InMemoryLinkStore()

        val outcome = CalendarSync(gateway, links).revoke(listOf(7L))

        assertEquals(1, outcome.deleted)
        assertEquals(listOf(55L), gateway.deleteCalls)
        assertTrue(gateway.events.isEmpty())
    }

    @Test
    fun countsAnEventTheUserAlreadyDeletedAsAbsentAndDropsTheStaleLink() {
        val gateway = FakeSystemCalendarGateway()
        val links = InMemoryLinkStore(mapOf(7L to 55L))

        val outcome = CalendarSync(gateway, links).revoke(listOf(7L))

        assertEquals(0, outcome.deleted)
        assertEquals(1, outcome.alreadyAbsent)
        assertEquals(0, outcome.failed)
        assertTrue(gateway.events.isEmpty())
        assertTrue(links.snapshot().isEmpty())
        assertTrue("the dead legacy key must be dropped", links.legacySnapshot().isEmpty())
    }

    @Test
    fun countsATaskThatWasNeverWrittenAsAbsent() {
        val gateway = FakeSystemCalendarGateway()

        val outcome = CalendarSync(gateway, InMemoryLinkStore()).revoke(listOf(999L))

        assertEquals(0, outcome.deleted)
        assertEquals(1, outcome.alreadyAbsent)
        assertTrue(gateway.deleteCalls.isEmpty())
    }

    @Test
    fun keepsDeletingAfterOneDeleteThrows() {
        val gateway = FakeSystemCalendarGateway()
        val links = InMemoryLinkStore()
        val sync = CalendarSync(gateway, links)
        sync.sync(listOf(testTask(id = 7), testTask(id = 8), testTask(id = 9)), calendarId, TestZone)
        gateway.failingTaskIds += 8L

        val outcome = sync.revoke(listOf(7L, 8L, 9L))

        assertEquals(2, outcome.deleted)
        assertEquals(1, outcome.failed)
        assertEquals(0, outcome.alreadyAbsent)
        assertTrue(outcome.reason!!.contains("8"))
        assertEquals(setOf(key(8L)), links.snapshot().keys)
        assertEquals(2, gateway.deleteCalls.size)
    }

    @Test
    fun deletesOnceWhenTheSameTaskIsListedTwice() {
        val gateway = FakeSystemCalendarGateway()
        val links = InMemoryLinkStore()
        val sync = CalendarSync(gateway, links)
        sync.sync(listOf(testTask(id = 7)), calendarId, TestZone)

        val outcome = sync.revoke(listOf(7L, 7L))

        assertEquals(1, outcome.deleted)
        assertEquals(1, gateway.deleteCalls.size)
    }

    @Test
    fun stillDeletesSomethingItCanProveFromTheLocalMapWhenTheProviderLookupFails() {
        val gateway = FakeSystemCalendarGateway().apply { linkedEventsThrows = true }
        val links = InMemoryLinkStore()
        val sync = CalendarSync(gateway, links)
        runCatching { sync.sync(listOf(testTask(id = 7)), calendarId, TestZone) }
        gateway.linkedEventsThrows = true

        val outcome = sync.revoke(listOf(7L))

        assertEquals(1, outcome.deleted)
        assertEquals(0, outcome.failed)
        assertTrue(links.snapshot().isEmpty())
    }

    /**
     * A failed marker query is not proof of absence. With nothing in the local map either, the
     * only honest count is "failed": the event may still be on the device, so the sheet must offer
     * a retry instead of telling the user there was nothing to remove.
     */
    @Test
    fun countsAProviderLookupFailureAsFailedWhenThereIsNoLocalLink() {
        val gateway = FakeSystemCalendarGateway().apply { linkedEventsThrows = true }
        val links = InMemoryLinkStore()

        val outcome = CalendarSync(gateway, links).revoke(listOf(999L))

        assertEquals(0, outcome.deleted)
        assertEquals(0, outcome.alreadyAbsent)
        assertEquals(1, outcome.failed)
        assertTrue("reason should name the failed provider lookup but was $outcome", outcome.reason!!.contains("provider"))
        assertTrue(gateway.deleteCalls.isEmpty())
        assertTrue(links.snapshot().isEmpty())
    }

    // --- one task, several calendars ------------------------------------------------------------

    @Test
    fun deletesEveryCalendarEventOfTheSameTaskAndCountsItOnce() {
        val gateway = FakeSystemCalendarGateway().apply {
            seedLinkedEvent(eventId = 55L, taskId = 7L, calendarId = 1L)
            seedLinkedEvent(eventId = 66L, taskId = 7L, calendarId = 2L)
        }
        val links = InMemoryLinkStore(
            initialKeys = mapOf(key(7L, calendarId = 1L) to 55L, key(7L, calendarId = 2L) to 66L),
        )

        val outcome = CalendarSync(gateway, links).revoke(listOf(7L))

        assertEquals("one task removed, however many events it owned", 1, outcome.deleted)
        assertEquals(0, outcome.alreadyAbsent)
        assertEquals(0, outcome.failed)
        assertEquals(listOf(55L, 66L), gateway.deleteCalls)
        assertTrue(gateway.events.isEmpty())
        assertTrue(links.snapshot().isEmpty())
    }

    /**
     * Two links, one delete throws. The failing key has to survive — it is the only handle on an
     * event that may still be in the user's calendar — while the key whose event really was
     * deleted is dropped. Both belong to the same task, so the task counts once, as failed.
     */
    @Test
    fun keepsOnlyTheFailingLinkWhenOneOfTwoDeletesThrows() {
        val gateway = FakeSystemCalendarGateway().apply {
            seedLinkedEvent(eventId = 55L, taskId = 7L, calendarId = 1L)
            seedLinkedEvent(eventId = 66L, taskId = 7L, calendarId = 2L)
            failingEventIds += 55L
        }
        val links = InMemoryLinkStore(
            initialKeys = mapOf(key(7L, calendarId = 1L) to 55L, key(7L, calendarId = 2L) to 66L),
        )

        val outcome = CalendarSync(gateway, links).revoke(listOf(7L))

        assertEquals(0, outcome.deleted)
        assertEquals(0, outcome.alreadyAbsent)
        assertEquals(1, outcome.failed)
        assertTrue("reason should name the failing event but was $outcome", outcome.reason!!.contains("55"))
        assertEquals(mapOf(key(7L, calendarId = 1L) to 55L), links.snapshot())
        assertEquals(listOf(66L), gateway.deleteCalls)
        assertTrue(gateway.eventExists(55L))
    }

    /** A file written before the composite key can hold a legacy key for a task that also has one. */
    @Test
    fun handlesTheLegacyLinkAndTheNewLinkOfTheSameTask() {
        val gateway = FakeSystemCalendarGateway().apply {
            seedLinkedEvent(eventId = 55L, taskId = 7L, calendarId = 1L)
            seedLinkedEvent(eventId = 66L, taskId = 7L, calendarId = 2L)
        }
        val links = InMemoryLinkStore(
            initial = mapOf(7L to 55L),
            initialKeys = mapOf(key(7L, calendarId = 2L) to 66L),
        )

        val outcome = CalendarSync(gateway, links).revoke(listOf(7L))

        assertEquals(1, outcome.deleted)
        assertEquals(0, outcome.alreadyAbsent)
        assertEquals(0, outcome.failed)
        assertEquals(listOf(66L, 55L), gateway.deleteCalls)
        assertTrue(links.snapshot().isEmpty())
        assertTrue(links.legacySnapshot().isEmpty())
    }

    @Test
    fun countsATaskWhoseEveryLinkIsAlreadyGoneAsAbsentOnce() {
        val gateway = FakeSystemCalendarGateway()
        val links = InMemoryLinkStore(
            initialKeys = mapOf(key(7L, calendarId = 1L) to 55L, key(7L, calendarId = 2L) to 66L),
        )

        val outcome = CalendarSync(gateway, links).revoke(listOf(7L))

        assertEquals(0, outcome.deleted)
        assertEquals(1, outcome.alreadyAbsent)
        assertEquals(0, outcome.failed)
        assertTrue(links.snapshot().isEmpty())
    }
}
