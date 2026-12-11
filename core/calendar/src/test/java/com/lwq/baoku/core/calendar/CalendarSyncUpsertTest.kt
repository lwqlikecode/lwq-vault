package com.lwq.baoku.core.calendar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Characterisation tests for the write path, written against the behaviour that already exists.
 *
 * The point is not to change [CalendarSync.sync] but to pin it: the revoke path shares both the
 * link resolution and the "one failure must not abort the run" rule, and a refactor of the sync
 * loop that quietly changes either would be invisible in the UI until a user's calendar filled up
 * with duplicates.
 *
 * The second half covers the part that is genuinely new: a link is now keyed by
 * `(calendarId, taskId)`, so the same task may own one event per calendar, and a link written by an
 * older version has to be migrated by asking the provider where its event actually lives.
 */
class CalendarSyncUpsertTest {

    private val calendarId = TestCalendarId

    private fun key(taskId: Long, calendarId: Long = TestCalendarId) =
        TaskCalendarKey(calendarId = calendarId, taskId = taskId)

    @Test
    fun createsAnEventForATaskThatWasNeverWritten() {
        val gateway = FakeSystemCalendarGateway()
        val links = InMemoryLinkStore()

        val outcome = CalendarSync(gateway, links).sync(
            tasks = listOf(testTask(id = 7)),
            calendarId = calendarId,
            zone = TestZone,
        )

        assertEquals(1, outcome.created)
        assertEquals(0, outcome.updated)
        assertEquals(0, outcome.failed)
        assertNull(outcome.reason)
        assertEquals(mapOf(key(7L) to 100L), links.snapshot())
        assertTrue(links.legacySnapshot().isEmpty())
        assertEquals(listOf(calendarId to 7L), gateway.createCalls)
        assertTrue(gateway.eventExists(100L))
    }

    @Test
    fun updatesTheEventAnEarlierRunCreatedInsteadOfWritingASecondOne() {
        val gateway = FakeSystemCalendarGateway()
        val links = InMemoryLinkStore()
        val sync = CalendarSync(gateway, links)
        sync.sync(listOf(testTask(id = 7)), calendarId, TestZone)

        val second = sync.sync(listOf(testTask(id = 7, title = "renamed")), calendarId, TestZone)

        assertEquals(0, second.created)
        assertEquals(1, second.updated)
        assertEquals(1, gateway.events.size)
        assertEquals("renamed", gateway.events.getValue(100L).title)
    }

    /**
     * The legacy link points at an event that is no longer on the device, so `locateEvent` answers
     * `NotFound`: the stale key has to go and a fresh event has to be written, otherwise the task
     * would be silently unlinked from a dead id forever.
     */
    @Test
    fun writesAFreshEventWhenTheUserDeletedOursInTheCalendarApp() {
        val gateway = FakeSystemCalendarGateway()
        // The local map still points at an event that is no longer on the device.
        val links = InMemoryLinkStore(mapOf(7L to 55L))

        val outcome = CalendarSync(gateway, links).sync(listOf(testTask(id = 7)), calendarId, TestZone)

        assertEquals(1, outcome.created)
        assertEquals(0, outcome.updated)
        assertEquals(0, gateway.updateCalls.size)
        assertEquals(mapOf(key(7L) to 100L), links.snapshot())
        assertTrue("the dead legacy key must not survive", links.legacySnapshot().isEmpty())
    }

    @Test
    fun findsTheEventThroughTheProviderMarkerWhenTheLocalMapIsEmpty() {
        val gateway = FakeSystemCalendarGateway().apply { seedLinkedEvent(eventId = 55L, taskId = 7L) }
        val links = InMemoryLinkStore()

        val outcome = CalendarSync(gateway, links).sync(listOf(testTask(id = 7)), calendarId, TestZone)

        assertEquals(0, outcome.created)
        assertEquals(1, outcome.updated)
        assertEquals(listOf(55L), gateway.updateCalls)
        assertEquals(mapOf(key(7L) to 55L), links.snapshot())
    }

    @Test
    fun countsATaskWithoutADueDateAsSkipped() {
        val gateway = FakeSystemCalendarGateway()

        val outcome = CalendarSync(gateway, InMemoryLinkStore())
            .sync(listOf(testTask(id = 7, dueAt = null)), calendarId, TestZone)

        assertEquals(0, outcome.created)
        assertEquals(1, outcome.skipped)
        assertEquals(0, gateway.createCalls.size)
    }

    @Test
    fun keepsWritingAfterOneTaskFails() {
        val gateway = FakeSystemCalendarGateway().apply { failingTaskIds += 8L }

        val outcome = CalendarSync(gateway, InMemoryLinkStore()).sync(
            tasks = listOf(testTask(id = 7), testTask(id = 8), testTask(id = 9)),
            calendarId = calendarId,
            zone = TestZone,
        )

        assertEquals(2, outcome.created)
        assertEquals(1, outcome.failed)
        assertTrue(outcome.reason!!.contains("8"))
        assertEquals(listOf(7L, 9L), gateway.createCalls.map { it.second })
    }

    @Test
    fun stillWritesWhenTheProviderRefusesTheLinkLookup() {
        val gateway = FakeSystemCalendarGateway().apply { linkedEventsThrows = true }

        val outcome = CalendarSync(gateway, InMemoryLinkStore())
            .sync(listOf(testTask(id = 7)), calendarId, TestZone)

        assertEquals(1, outcome.created)
        assertEquals(0, outcome.failed)
    }

    // --- composite key -------------------------------------------------------------------------

    /**
     * The reason `linkedEvents()` stopped being a `Map`: with a map keyed by `taskId`, the second
     * row silently overwrote the first, so this task looked like it lived only in calendar 2 and
     * the next write into calendar 1 produced a duplicate.
     */
    @Test
    fun doesNotSwallowTwoEventsOfTheSameTaskInDifferentCalendars() {
        val gateway = FakeSystemCalendarGateway().apply {
            seedLinkedEvent(eventId = 55L, taskId = 7L, calendarId = 1L)
            seedLinkedEvent(eventId = 66L, taskId = 7L, calendarId = 2L)
        }
        val links = InMemoryLinkStore()

        assertEquals(2, gateway.linkedEvents().size)

        val outcome = CalendarSync(gateway, links).sync(listOf(testTask(id = 7)), calendarId = 1L, zone = TestZone)

        assertEquals("an event of ours already exists, so nothing may be created", 0, outcome.created)
        assertEquals(1, outcome.updated)
        assertEquals(listOf(55L), gateway.updateCalls)
        assertEquals(mapOf(key(7L, calendarId = 1L) to 55L), links.snapshot())
    }

    @Test
    fun migratesALegacyLinkWhenTheEventIsStillInTheTargetCalendar() {
        val gateway = FakeSystemCalendarGateway().apply {
            seedLinkedEvent(eventId = 55L, taskId = 7L, calendarId = calendarId)
        }
        val links = InMemoryLinkStore(mapOf(7L to 55L))

        val outcome = CalendarSync(gateway, links).sync(listOf(testTask(id = 7)), calendarId, TestZone)

        assertEquals(0, outcome.created)
        assertEquals(1, outcome.updated)
        assertEquals(0, outcome.skipped)
        assertEquals(0, outcome.failed)
        assertEquals(listOf(55L), gateway.updateCalls)
        assertEquals(1, gateway.events.size)
        assertEquals(mapOf(key(7L) to 55L), links.snapshot())
        assertTrue("migration must move the key, not copy it", links.legacySnapshot().isEmpty())
    }

    /**
     * The event is ours and still on the device, just in another calendar. Migrating the key is the
     * whole job — writing a second event here would give the user two events for one task.
     */
    @Test
    fun migratesLegacyLinkToTheCalendarTheEventActuallyLivesIn() {
        val anotherCalendar = 2L
        val gateway = FakeSystemCalendarGateway().apply {
            seedLinkedEvent(eventId = 55L, taskId = 7L, calendarId = anotherCalendar)
        }
        val links = InMemoryLinkStore(mapOf(7L to 55L))

        val outcome = CalendarSync(gateway, links).sync(listOf(testTask(id = 7)), calendarId = 1L, zone = TestZone)

        assertEquals(0, outcome.created)
        assertEquals(0, outcome.updated)
        assertEquals(1, outcome.skipped)
        assertTrue(gateway.createCalls.isEmpty())
        assertTrue("no duplicate event may be created", gateway.updateCalls.isEmpty())
        assertEquals(mapOf(key(7L, calendarId = anotherCalendar) to 55L), links.snapshot())
        assertTrue(links.legacySnapshot().isEmpty())
        assertTrue("reason should explain the skip but was $outcome", outcome.reason!!.contains("其他日历"))
    }

    @Test
    fun createsAFreshEventWhenTheLegacyEventIsGone() {
        val gateway = FakeSystemCalendarGateway()
        val links = InMemoryLinkStore(mapOf(7L to 55L))

        val outcome = CalendarSync(gateway, links).sync(listOf(testTask(id = 7)), calendarId, TestZone)

        assertEquals(1, outcome.created)
        assertEquals(0, outcome.skipped)
        assertEquals(mapOf(key(7L) to 100L), links.snapshot())
        assertTrue(links.legacySnapshot().isEmpty())
    }

    /**
     * The dangerous branch: the provider cannot say which calendar the old event is in. Guessing
     * would either duplicate the event or rewrite the wrong one, so nothing is written and the old
     * key is kept intact for the next run.
     */
    @Test
    fun keepsTheLegacyLinkAndWritesNothingWhenTheProviderCannotSayWhichCalendar() {
        val gateway = FakeSystemCalendarGateway().apply {
            locateResultOverride = EventLocation.Unknown("读取事件所属日历失败")
        }
        val links = InMemoryLinkStore(mapOf(7L to 55L))

        val outcome = CalendarSync(gateway, links).sync(listOf(testTask(id = 7)), calendarId, TestZone)

        assertEquals(0, outcome.created)
        assertEquals(0, outcome.updated)
        assertEquals(0, outcome.skipped)
        assertEquals(1, outcome.failed)
        assertEquals("读取事件所属日历失败", outcome.reason)
        assertTrue(gateway.createCalls.isEmpty())
        assertTrue(gateway.updateCalls.isEmpty())
        assertTrue(links.snapshot().isEmpty())
        assertEquals("the old key is the only handle left on the event", mapOf(7L to 55L), links.legacySnapshot())
    }

    @Test
    fun staysIdempotentAcrossTheRunThatMigratesALegacyLink() {
        val gateway = FakeSystemCalendarGateway().apply {
            seedLinkedEvent(eventId = 55L, taskId = 7L, calendarId = calendarId)
        }
        val links = InMemoryLinkStore(mapOf(7L to 55L))
        val sync = CalendarSync(gateway, links)

        val first = sync.sync(listOf(testTask(id = 7)), calendarId, TestZone)
        val second = sync.sync(listOf(testTask(id = 7)), calendarId, TestZone)

        assertEquals(1, first.updated)
        assertEquals(0, second.created)
        assertEquals(1, second.updated)
        assertEquals(1, gateway.events.size)
        assertEquals(listOf(55L, 55L), gateway.updateCalls)
        assertEquals(mapOf(key(7L) to 55L), links.snapshot())
    }

    /**
     * No local link at all, and the provider shows this task's event in another calendar. The
     * event is proof the task is already in the user's calendar, so this must not create another.
     */
    @Test
    fun skipsCreatingWhenTheProviderShowsTheEventInAnotherCalendar() {
        val anotherCalendar = 2L
        val gateway = FakeSystemCalendarGateway().apply {
            seedLinkedEvent(eventId = 55L, taskId = 7L, calendarId = anotherCalendar)
        }
        val links = InMemoryLinkStore()

        val outcome = CalendarSync(gateway, links).sync(listOf(testTask(id = 7)), calendarId = 1L, zone = TestZone)

        assertEquals(0, outcome.created)
        assertEquals(1, outcome.skipped)
        assertTrue(gateway.createCalls.isEmpty())
        assertEquals(1, gateway.events.size)
        assertEquals(mapOf(key(7L, calendarId = anotherCalendar) to 55L), links.snapshot())
        assertTrue(outcome.reason!!.contains("其他日历"))
    }
}
