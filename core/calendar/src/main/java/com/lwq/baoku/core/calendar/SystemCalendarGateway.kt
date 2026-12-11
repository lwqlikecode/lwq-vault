package com.lwq.baoku.core.calendar

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.provider.CalendarContract
import java.util.TimeZone

/**
 * The system-calendar boundary: read which calendars we may write to, then create or update
 * events in one of them.
 *
 * **One-way by design.** Tasks are pushed into the system calendar; nothing is ever pulled
 * back. A two-way sync would need a conflict model for rows the user edited in their calendar
 * app, and that is the M5 problem, not this one. The only thing read back is the event id of
 * rows we wrote earlier, so pressing "write" twice does not duplicate everything.
 *
 * Every method blocks on a `ContentResolver` call, so callers must be on a background
 * dispatcher. Keeping the interface free of `suspend` is what lets this module stay out of the
 * coroutines dependency graph.
 */

/**
 * One event we wrote earlier: which event, which task it belongs to, and which calendar it is in.
 *
 * The calendar is part of the identity because the same task can legitimately have an event in
 * two calendars, and an update has to target the event in the calendar it was written into.
 */
data class ProviderEventLink(val eventId: Long, val taskId: Long, val calendarId: Long)

/** Where an event is, as far as the provider is willing to say. See [SystemCalendarGateway.locateEvent]. */
sealed interface EventLocation {
    data class Found(val calendarId: Long) : EventLocation
    data object NotFound : EventLocation
    data class Unknown(val reason: String) : EventLocation
}

interface SystemCalendarGateway {

    /** Calendars this app may add events to. Empty when the permission is missing. */
    fun writableCalendars(): List<SystemCalendar>

    /**
     * Events we wrote earlier, one entry per event — **not** one entry per task.
     *
     * Read from [CalendarContract.Events.CUSTOM_APP_URI], which survives reinstall and does
     * not depend on app-private storage. Providers that drop unknown columns return an empty
     * list, which is why [CalendarEventLinks] keeps a local copy as well.
     *
     * A list and not a map keyed by `taskId`: the same task can have an event in two calendars,
     * and a map silently kept only the last row it saw, so the write path created a duplicate in
     * whichever calendar it was pointed at. Rows that cannot be parsed (no marker, no calendar id)
     * are skipped one by one — one bad row must not cost the whole lookup.
     *
     * **Empty is an answer, an exception is not.** An empty list says the lookup ran and found
     * nothing we wrote. A lookup that could not run at all throws [CalendarWriteException] (no
     * permission, provider error, cursor failure): "I could not ask" is not "there is nothing",
     * and a caller about to delete events has to tell those two apart before counting a task as
     * already gone.
     */
    fun linkedEvents(): List<ProviderEventLink>

    /**
     * Says which calendar [eventId] lives in, for links written before the calendar was part of
     * the key.
     *
     * A legacy link carries only the event id, and updating or skipping an event depends on
     * knowing whether it is already in the target calendar. So the answer is three-valued:
     * [EventLocation.Found], [EventLocation.NotFound] (the row is gone — the user deleted it, so
     * write a fresh one), and [EventLocation.Unknown] (the provider could not tell us, e.g. no
     * permission or a missing column). Unknown must never be treated as NotFound: guessing a
     * calendar would either duplicate the event or rewrite the wrong one.
     *
     * This never throws — a failure is reported as [EventLocation.Unknown] so the caller can count
     * it as a retryable failure instead of aborting the run.
     */
    fun locateEvent(eventId: Long): EventLocation

    fun createEvent(calendarId: Long, taskId: Long, draft: CalendarEventDraft): Long

    fun updateEvent(eventId: Long, draft: CalendarEventDraft): Boolean

    fun eventExists(eventId: Long): Boolean

    /**
     * Deletes one event we wrote earlier.
     *
     * Returns false when the row was already gone — an unticked or deleted event in the user's own
     * calendar app is not an error, and the caller counts it separately from a real failure.
     */
    fun deleteEvent(eventId: Long): Boolean
}

/** Marks an event as ours, and which task it belongs to. */
const val TaskEventUriPrefix = "lwq://task/"

fun taskEventUri(taskId: Long): String = "$TaskEventUriPrefix$taskId"

fun systemCalendarGateway(context: Context): SystemCalendarGateway = AndroidCalendarGateway(context)

class AndroidCalendarGateway(private val context: Context) : SystemCalendarGateway {

    private val resolver get() = context.applicationContext.contentResolver

    override fun writableCalendars(): List<SystemCalendar> = runCatching {
        val projection = arrayOf(
            CalendarContract.Calendars._ID,
            CalendarContract.Calendars.CALENDAR_DISPLAY_NAME,
            CalendarContract.Calendars.ACCOUNT_NAME,
        )
        // Contributor is the lowest level that may insert events; read-only calendars would
        // show up in the picker and then fail on the first write.
        val selection = "${CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL} >= ?" +
            " AND ${CalendarContract.Calendars.VISIBLE} = 1" +
            " AND ${CalendarContract.Calendars.DELETED} = 0"
        resolver.query(
            CalendarContract.Calendars.CONTENT_URI,
            projection,
            selection,
            arrayOf(CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR.toString()),
            "${CalendarContract.Calendars.CALENDAR_DISPLAY_NAME} ASC",
        )?.use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    add(
                        SystemCalendar(
                            id = cursor.getLong(0),
                            displayName = cursor.getString(1) ?: "日历 ${cursor.getLong(0)}",
                            accountName = cursor.getString(2),
                        ),
                    )
                }
            }
        }.orEmpty()
    }.getOrDefault(emptyList())

    override fun linkedEvents(): List<ProviderEventLink> = try {
        resolver.query(
            CalendarContract.Events.CONTENT_URI,
            arrayOf(
                CalendarContract.Events._ID,
                CalendarContract.Events.CALENDAR_ID,
                CalendarContract.Events.CUSTOM_APP_URI,
            ),
            "${CalendarContract.Events.CUSTOM_APP_URI} LIKE ?",
            arrayOf("$TaskEventUriPrefix%"),
            null,
        )?.use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    // Skipped per row, not per query: one row with a scrambled marker must not
                    // cost us the proof that the other events are ours.
                    val marker = cursor.getString(2) ?: continue
                    val taskId = marker.removePrefix(TaskEventUriPrefix).toLongOrNull() ?: continue
                    // Without the calendar we cannot update or de-duplicate this event, so the row
                    // is as good as unreadable here; the link stays untouched for a later run.
                    if (cursor.isNull(1)) continue
                    add(
                        ProviderEventLink(
                            eventId = cursor.getLong(0),
                            taskId = taskId,
                            calendarId = cursor.getLong(1),
                        ),
                    )
                }
            }
        }.orEmpty()
    } catch (e: SecurityException) {
        // No read permission: the caller cannot know which events are ours, so this must not
        // come back as "nothing found".
        throw CalendarWriteException("没有读取系统日历的权限，无法确认哪些事件是我们写的", e)
    } catch (e: RuntimeException) {
        // A provider or cursor failure is equally indistinguishable from an empty result to the
        // caller, so it crosses the boundary as a failure with its cause intact.
        throw CalendarWriteException("查询系统日历中的事件失败", e)
    }

    /**
     * Never throws: a provider that cannot answer becomes [EventLocation.Unknown], because the
     * caller has to count that separately from "the event is gone".
     */
    override fun locateEvent(eventId: Long): EventLocation {
        val target = ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, eventId)
        return try {
            resolver.query(target, arrayOf(CalendarContract.Events.CALENDAR_ID), null, null, null)?.use { cursor ->
                when {
                    !cursor.moveToFirst() -> EventLocation.NotFound
                    cursor.isNull(0) -> EventLocation.Unknown("系统日历没有给出这条事件所属的日历")
                    else -> EventLocation.Found(cursor.getLong(0))
                }
            } ?: EventLocation.Unknown("查询系统日历中的事件失败：provider 没有返回结果")
        } catch (e: SecurityException) {
            EventLocation.Unknown("没有读取系统日历的权限，无法确认这条事件属于哪个日历")
        } catch (e: RuntimeException) {
            // Covers a provider that does not expose CALENDAR_ID at all (missing column) as well
            // as a cursor that dies midway.
            EventLocation.Unknown("查询系统日历中的事件失败：${e.message ?: e::class.java.simpleName}")
        }
    }

    override fun createEvent(calendarId: Long, taskId: Long, draft: CalendarEventDraft): Long {
        val uri = try {
            resolver.insert(CalendarContract.Events.CONTENT_URI, values(taskId, draft, calendarId))
        } catch (e: SecurityException) {
            throw CalendarWriteException("没有日历写入权限", e)
        } ?: throw CalendarWriteException("系统日历拒绝了这条事件")
        return ContentUris.parseId(uri)
    }

    override fun updateEvent(eventId: Long, draft: CalendarEventDraft): Boolean {
        val target = ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, eventId)
        return try {
            // No CALENDAR_ID and no CUSTOM_APP_URI on update: moving an existing event
            // between calendars is a different operation, and rewriting our own marker would
            // silently re-key the link if the provider is strict about custom columns.
            resolver.update(target, values(taskId = null, draft = draft, calendarId = null), null, null) > 0
        } catch (e: SecurityException) {
            throw CalendarWriteException("没有日历写入权限", e)
        }
    }

    override fun eventExists(eventId: Long): Boolean = runCatching {
        resolver.query(
            ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, eventId),
            arrayOf(CalendarContract.Events._ID),
            null,
            null,
            null,
        )?.use { it.count > 0 } ?: false
    }.getOrDefault(false)

    override fun deleteEvent(eventId: Long): Boolean {
        val target = ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, eventId)
        return try {
            // No existence check first: `delete` already reports how many rows it removed, and a
            // separate query would only add a window for the row to disappear in between.
            resolver.delete(target, null, null) > 0
        } catch (e: SecurityException) {
            throw CalendarWriteException("没有日历写入权限", e)
        }
    }

    /**
     * The `ContentValues` for one event, built from [eventFieldValues].
     *
     * Deliberately thin: every decision about *which* columns an event needs lives in that pure
     * function, which a JVM unit test can call. Here we only translate its encoding — a `null`
     * value becomes `putNull` (clear the column) and an absent key never reaches this loop, so the
     * column is left untouched.
     */
    private fun values(taskId: Long?, draft: CalendarEventDraft, calendarId: Long?): ContentValues {
        val fields = eventFieldValues(
            taskId = taskId,
            draft = draft,
            calendarId = calendarId,
            // All-day events are anchored to UTC midnight by contract; a local zone there shifts the
            // event by the offset and lands it on the wrong day in some viewers.
            timeZoneId = if (draft.allDay) "UTC" else TimeZone.getDefault().id,
        )
        return ContentValues().apply {
            fields.forEach { (column, value) ->
                when (value) {
                    null -> putNull(column)
                    is Long -> put(column, value)
                    is Int -> put(column, value)
                    is String -> put(column, value)
                    else -> put(column, value.toString())
                }
            }
        }
    }
}
