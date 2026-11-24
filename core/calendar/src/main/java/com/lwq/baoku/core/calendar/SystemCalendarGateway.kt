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
interface SystemCalendarGateway {

    /** Calendars this app may add events to. Empty when the permission is missing. */
    fun writableCalendars(): List<SystemCalendar>

    /**
     * Events we wrote earlier, as `taskId -> eventId`.
     *
     * Read from [CalendarContract.Events.CUSTOM_APP_URI], which survives reinstall and does
     * not depend on app-private storage. Providers that drop unknown columns return an empty
     * map, which is why [CalendarEventLinks] keeps a local copy as well.
     */
    fun linkedEvents(): Map<Long, Long>

    fun createEvent(calendarId: Long, taskId: Long, draft: CalendarEventDraft): Long

    fun updateEvent(eventId: Long, draft: CalendarEventDraft): Boolean

    fun eventExists(eventId: Long): Boolean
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

    override fun linkedEvents(): Map<Long, Long> = runCatching {
        resolver.query(
            CalendarContract.Events.CONTENT_URI,
            arrayOf(CalendarContract.Events._ID, CalendarContract.Events.CUSTOM_APP_URI),
            "${CalendarContract.Events.CUSTOM_APP_URI} LIKE ?",
            arrayOf("$TaskEventUriPrefix%"),
            null,
        )?.use { cursor ->
            buildMap {
                while (cursor.moveToNext()) {
                    val marker = cursor.getString(1) ?: continue
                    val taskId = marker.removePrefix(TaskEventUriPrefix).toLongOrNull() ?: continue
                    put(taskId, cursor.getLong(0))
                }
            }
        }.orEmpty()
    }.getOrDefault(emptyMap())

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

    private fun values(taskId: Long?, draft: CalendarEventDraft, calendarId: Long?): ContentValues =
        ContentValues().apply {
            if (calendarId != null) put(CalendarContract.Events.CALENDAR_ID, calendarId)
            if (taskId != null) {
                put(CalendarContract.Events.CUSTOM_APP_URI, taskEventUri(taskId))
            }
            put(CalendarContract.Events.TITLE, draft.title)
            put(CalendarContract.Events.DESCRIPTION, draft.description)
            put(CalendarContract.Events.DTSTART, draft.startMillis)
            put(CalendarContract.Events.DTEND, draft.endMillis)
            put(CalendarContract.Events.ALL_DAY, if (draft.allDay) 1 else 0)
            // All-day events are anchored to UTC midnight by contract; a local zone there
            // shifts the event by the offset and lands it on the wrong day in some viewers.
            put(
                CalendarContract.Events.EVENT_TIMEZONE,
                if (draft.allDay) "UTC" else TimeZone.getDefault().id,
            )
            put(CalendarContract.Events.HAS_ALARM, 0)
        }
}
