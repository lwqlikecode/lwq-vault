package com.lwq.baoku.core.calendar

import com.lwq.baoku.core.data.model.Importance
import com.lwq.baoku.core.data.model.Task
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/** Fixed zone so an all-day draft is the same instant on every machine. */
internal val TestZone: ZoneId = ZoneId.of("Asia/Shanghai")

/** The calendar the tests write into unless they say otherwise. */
internal const val TestCalendarId: Long = 1L

/**
 * The system-calendar boundary, in memory.
 *
 * Holds events the way a provider does — an event table plus the `CUSTOM_APP_URI` / `CALENDAR_ID`
 * marker we wrote into it — so a test can reproduce the states the sync cares about: linked and
 * present, linked and gone (the user deleted it in their calendar app), linked in *another*
 * calendar, and never linked. No `ContentResolver`, no permission, no device.
 */
internal class FakeSystemCalendarGateway : SystemCalendarGateway {

    /** eventId -> the values last written. */
    val events = linkedMapOf<Long, CalendarEventDraft>()

    /** eventId -> the marker the event carries, i.e. what the provider side remembers about it. */
    val providerLinks = linkedMapOf<Long, ProviderEventLink>()

    var calendars: List<SystemCalendar> = listOf(SystemCalendar(id = TestCalendarId, displayName = "本地日历", accountName = null))
    var nextEventId: Long = 100L
    var linkedEventsThrows: Boolean = false

    /** Forces [locateEvent]'s answer, for the "provider cannot say which calendar" branch. */
    var locateResultOverride: EventLocation? = null

    /** Task ids whose write/delete must throw, to exercise "one failure does not abort the run". */
    val failingTaskIds = mutableSetOf<Long>()

    /** Single event ids whose delete must throw, for "one of two links fails, the other is dropped". */
    val failingEventIds = mutableSetOf<Long>()

    val createCalls = mutableListOf<Pair<Long, Long>>()
    val updateCalls = mutableListOf<Long>()
    val deleteCalls = mutableListOf<Long>()

    /** An event that exists on the device but has no `CUSTOM_APP_URI` of ours. */
    fun seedForeignEvent(eventId: Long) {
        events[eventId] = draftFor(taskId = 0L)
    }

    /** An event an earlier run of ours wrote, complete with its provider-side link. */
    fun seedLinkedEvent(eventId: Long, taskId: Long, calendarId: Long = TestCalendarId) {
        events[eventId] = draftFor(taskId)
        providerLinks[eventId] = ProviderEventLink(eventId = eventId, taskId = taskId, calendarId = calendarId)
    }

    override fun writableCalendars(): List<SystemCalendar> = calendars

    override fun linkedEvents(): List<ProviderEventLink> {
        if (linkedEventsThrows) throw CalendarWriteException("provider 拒绝查询我们的标记")
        return providerLinks.values.toList()
    }

    override fun locateEvent(eventId: Long): EventLocation {
        locateResultOverride?.let { return it }
        val link = providerLinks[eventId]
        return when {
            link != null -> EventLocation.Found(link.calendarId)
            eventId in events -> EventLocation.Unknown("fake 没有记录事件 $eventId 属于哪个日历")
            else -> EventLocation.NotFound
        }
    }

    override fun createEvent(calendarId: Long, taskId: Long, draft: CalendarEventDraft): Long {
        if (taskId in failingTaskIds) throw CalendarWriteException("事件写入被拒绝：$taskId")
        val id = nextEventId++
        events[id] = draft
        providerLinks[id] = ProviderEventLink(eventId = id, taskId = taskId, calendarId = calendarId)
        createCalls += calendarId to taskId
        return id
    }

    override fun updateEvent(eventId: Long, draft: CalendarEventDraft): Boolean {
        if (eventId !in events) return false
        events[eventId] = draft
        updateCalls += eventId
        return true
    }

    override fun eventExists(eventId: Long): Boolean = eventId in events

    override fun deleteEvent(eventId: Long): Boolean {
        // The provider knows an event only by its id, so the "this one must fail" hooks are keyed
        // off the marker it carries and the id itself — the same information `ContentResolver`
        // would have.
        val taskId = providerLinks[eventId]?.taskId
        if (taskId != null && taskId in failingTaskIds) throw CalendarWriteException("事件删除被拒绝：$taskId")
        if (eventId in failingEventIds) throw CalendarWriteException("事件删除被拒绝：event $eventId")
        deleteCalls += eventId
        providerLinks.remove(eventId)
        return events.remove(eventId) != null
    }

    private fun draftFor(taskId: Long): CalendarEventDraft = CalendarEventDraft(
        title = "event-$taskId",
        description = "",
        startMillis = 0L,
        endMillis = 1L,
        allDay = false,
    )
}

/**
 * The local link map, in memory.
 *
 * [initial] keeps its original `taskId -> eventId` shape but now means **legacy** keys: those are
 * exactly what a file written by an older version of the app contains, so every pre-existing test
 * that seeds a link now walks the migration branch for free.
 */
internal class InMemoryLinkStore(
    initial: Map<Long, Long> = emptyMap(),
    initialKeys: Map<TaskCalendarKey, Long> = emptyMap(),
) : CalendarEventLinkStore {

    private val map = linkedMapOf<TaskCalendarKey, Long>().apply { putAll(initialKeys) }
    private val legacyMap = linkedMapOf<Long, Long>().apply { putAll(initial) }

    override fun all(): Map<TaskCalendarKey, Long> = map.toMap()

    override fun put(key: TaskCalendarKey, eventId: Long) {
        map[key] = eventId
    }

    override fun forget(key: TaskCalendarKey) {
        map.remove(key)
    }

    override fun legacy(): Map<Long, Long> = legacyMap.toMap()

    override fun forgetLegacy(taskId: Long) {
        legacyMap.remove(taskId)
    }

    /** What the composite-key half of the `SharedPreferences` file would contain after the run. */
    fun snapshot(): Map<TaskCalendarKey, Long> = map.toMap()

    /** The legacy (bare `taskId`) half, which a correct migration empties out. */
    fun legacySnapshot(): Map<Long, Long> = legacyMap.toMap()
}

/** A task due at 09:00 on [date] in [TestZone]; [dueAt] overrides it, null means "no date". */
internal fun testTask(
    id: Long,
    date: LocalDate? = LocalDate.of(2026, 11, 28),
    dueAt: Instant? = date?.atTime(LocalTime.of(9, 0))?.atZone(TestZone)?.toInstant(),
    allDay: Boolean = false,
    title: String = "task-$id",
    rrule: String? = null,
): Task = Task(
    id = id,
    title = title,
    notes = "",
    dueAt = dueAt,
    allDay = allDay,
    importance = Importance.None,
    reminderAt = null,
    rrule = rrule,
    doneAt = null,
    sortOrder = id,
    createdAt = Instant.EPOCH,
    updatedAt = Instant.EPOCH,
)
