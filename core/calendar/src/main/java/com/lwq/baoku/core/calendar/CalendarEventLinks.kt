package com.lwq.baoku.core.calendar

import android.content.Context

/**
 * Which task, in which system calendar.
 *
 * A task may have an event in more than one calendar (the user picked calendar A last month and
 * B this month, or moved one by hand). Keying the local mirror by `taskId` alone silently kept
 * only the last of them, and the next run wrote a second event into the first calendar.
 */
data class TaskCalendarKey(val calendarId: Long, val taskId: Long)

/**
 * The local `(calendarId, taskId) -> eventId` mirror, as a seam.
 *
 * Read the whole map once per run, record a link, drop a link. Depending on this instead of on
 * [CalendarEventLinks] is what lets the sync's behaviour be tested on the JVM with a map, without
 * a `ContentResolver`.
 *
 * [legacy] is the pre-multi-calendar format: a bare `taskId` key with no calendarId. Those keys
 * cannot be used to update an event, because an update has to know which event in which calendar
 * it targets, so [all] never returns them — they are resolved one at a time through
 * [SystemCalendarGateway.locateEvent] and then migrated with [migrate]. Dropping them without
 * migrating would forget every link written by an earlier version of the app.
 */
interface CalendarEventLinkStore {

    /** New-format links only. Legacy (bare `taskId`) keys are never in here. */
    fun all(): Map<TaskCalendarKey, Long>

    fun put(key: TaskCalendarKey, eventId: Long)

    fun forget(key: TaskCalendarKey)

    /** Legacy links: `taskId -> eventId`, written before the composite key existed. */
    fun legacy(): Map<Long, Long>

    fun forgetLegacy(taskId: Long)

    /**
     * Moves a legacy link to its composite key and records [eventId] in one step.
     *
     * Overridden by the real store so both writes land in a single `SharedPreferences` transaction:
     * two `apply()` calls can be torn apart by the process dying in between, leaving the legacy key
     * gone and no new key written — an orphan event the next run could never find again.
     */
    fun migrate(legacyTaskId: Long, key: TaskCalendarKey, eventId: Long) {
        forgetLegacy(legacyTaskId)
        put(key, eventId)
    }
}

/**
 * Local mirror of the `(calendarId, taskId) -> eventId` links.
 *
 * `CUSTOM_APP_URI` on the event is the primary source: it survives a reinstall and does not
 * depend on app-private storage. Not every calendar provider keeps unknown columns, though, so
 * this map is the fallback for those.
 *
 * A `SharedPreferences` file rather than a Room table on purpose. Losing it costs at most one
 * duplicate event; a table would cost a schema version and a migration for data that can be
 * rebuilt by writing the events again.
 *
 * Keys are encoded `"<calendarId>:<taskId>"`. The colon is the format marker: a key that is pure
 * digits is a legacy key, which is why [all] and [legacy] can be told apart by shape alone and a
 * half-migrated file is still readable.
 */
class CalendarEventLinks(context: Context) : CalendarEventLinkStore {

    private val prefs = context.applicationContext
        .getSharedPreferences("lwq_calendar_links", Context.MODE_PRIVATE)

    override fun all(): Map<TaskCalendarKey, Long> = buildMap {
        prefs.all.forEach { (rawKey, value) ->
            val eventId = value as? Long ?: return@forEach
            val key = decodeKey(rawKey) ?: return@forEach
            put(key, eventId)
        }
    }

    override fun put(key: TaskCalendarKey, eventId: Long) {
        prefs.edit().putLong(encodeKey(key), eventId).apply()
    }

    override fun forget(key: TaskCalendarKey) {
        prefs.edit().remove(encodeKey(key)).apply()
    }

    override fun legacy(): Map<Long, Long> = buildMap {
        prefs.all.forEach { (rawKey, value) ->
            val taskId = rawKey.toLongOrNull() ?: return@forEach
            val eventId = value as? Long ?: return@forEach
            put(taskId, eventId)
        }
    }

    override fun forgetLegacy(taskId: Long) {
        prefs.edit().remove(taskId.toString()).apply()
    }

    override fun migrate(legacyTaskId: Long, key: TaskCalendarKey, eventId: Long) {
        // One editor, one `apply()`: remove and put have to become visible together.
        prefs.edit()
            .remove(legacyTaskId.toString())
            .putLong(encodeKey(key), eventId)
            .apply()
    }

    private fun encodeKey(key: TaskCalendarKey): String = "${key.calendarId}:${key.taskId}"

    private fun decodeKey(rawKey: String): TaskCalendarKey? {
        // A legacy key has no colon at all, so this is also the migration marker.
        if (':' !in rawKey) return null
        val parts = rawKey.split(':', limit = 2)
        val calendarId = parts[0].toLongOrNull() ?: return null
        val taskId = parts[1].toLongOrNull() ?: return null
        return TaskCalendarKey(calendarId = calendarId, taskId = taskId)
    }
}
