package com.lwq.baoku.core.calendar

import com.lwq.baoku.core.data.model.Task
import java.time.ZoneId

/**
 * What one "write to system calendar" run did.
 *
 * Reported in pieces rather than as a single success flag: "wrote 3, updated 2" and "wrote 0,
 * failed 5 because there is no writable calendar" are both actionable, and a boolean throws
 * away the difference.
 */
data class SyncOutcome(
    val created: Int,
    val updated: Int,
    val skipped: Int,
    val failed: Int,
    /** First failure message, for the UI to show instead of a bare count. */
    val reason: String? = null,
) {
    val touched: Int get() = created + updated
}

/**
 * Pushes tasks into one system calendar, idempotently.
 *
 * The identity of an event is worked out in this order:
 * 1. the local link map (survives a provider that drops `CUSTOM_APP_URI`);
 * 2. the `CUSTOM_APP_URI` marker on events we wrote earlier (survives a reinstall);
 * 3. otherwise it is new.
 *
 * Only after [SystemCalendarGateway.eventExists] says the event is still there is an update
 * attempted. A user who deleted the event in their calendar app should get it back on the next
 * run, not have an update silently fail against a dead id.
 */
class CalendarSync(
    private val gateway: SystemCalendarGateway,
    private val links: CalendarEventLinks,
) {

    fun sync(
        tasks: List<Task>,
        calendarId: Long,
        zone: ZoneId = ZoneId.systemDefault(),
    ): SyncOutcome {
        // A provider that refuses the lookup must not abort the run: the local map still
        // covers everything written from this install.
        val providerLinks = runCatching { gateway.linkedEvents() }.getOrDefault(emptyMap())
        val localLinks = links.all()

        var created = 0
        var updated = 0
        var skipped = 0
        var failed = 0
        var reason: String? = null

        tasks.forEach { task ->
            val draft = task.toCalendarDraft(zone)
            if (draft == null) {
                skipped++
                return@forEach
            }
            val known = localLinks[task.id] ?: providerLinks[task.id]
            try {
                if (known != null && gateway.eventExists(known)) {
                    if (gateway.updateEvent(known, draft)) {
                        updated++
                        links.put(task.id, known)
                    } else {
                        // The row disappeared between the existence check and the update.
                        links.put(task.id, gateway.createEvent(calendarId, task.id, draft))
                        created++
                    }
                } else {
                    links.put(task.id, gateway.createEvent(calendarId, task.id, draft))
                    created++
                }
            } catch (e: CalendarWriteException) {
                failed++
                if (reason == null) reason = e.message
            }
        }
        return SyncOutcome(created = created, updated = updated, skipped = skipped, failed = failed, reason = reason)
    }
}
