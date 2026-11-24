package com.lwq.baoku.core.calendar

import android.content.Context

/**
 * Local mirror of the `taskId -> eventId` links.
 *
 * `CUSTOM_APP_URI` on the event is the primary source: it survives a reinstall and does not
 * depend on app-private storage. Not every calendar provider keeps unknown columns, though, so
 * this map is the fallback for those.
 *
 * A `SharedPreferences` file rather than a Room table on purpose. Losing it costs at most one
 * duplicate event; a table would cost a schema version and a migration for data that can be
 * rebuilt by writing the events again.
 */
class CalendarEventLinks(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences("lwq_calendar_links", Context.MODE_PRIVATE)

    fun all(): Map<Long, Long> = prefs.all.entries.mapNotNull { (key, value) ->
        val taskId = key.toLongOrNull() ?: return@mapNotNull null
        val eventId = value as? Long ?: return@mapNotNull null
        taskId to eventId
    }.toMap()

    fun put(taskId: Long, eventId: Long) {
        prefs.edit().putLong(taskId.toString(), eventId).apply()
    }

    fun forget(taskId: Long) {
        prefs.edit().remove(taskId.toString()).apply()
    }
}
