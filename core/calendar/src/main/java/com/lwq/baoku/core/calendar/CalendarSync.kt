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
 * Pushes tasks into one system calendar, idempotently, and takes them back out again.
 *
 * A task's event is identified by `(calendarId, taskId)`, and the identity is worked out in this
 * order:
 * 1. the exact composite key in the local map (survives a provider that drops `CUSTOM_APP_URI`);
 * 2. a legacy `taskId`-only key, migrated once we have asked the provider which calendar the event
 *    is really in ([SystemCalendarGateway.locateEvent]);
 * 3. an event of ours for the same task, found through the `CUSTOM_APP_URI` marker (survives a
 *    reinstall);
 * 4. otherwise it is new.
 *
 * Two of those branches end in "skip" rather than a write: an event we already own in a *different*
 * calendar means the task already exists on the device, and writing it again here would leave the
 * user with two events for one task. Only a task whose event we cannot locate at all gets a new one.
 *
 * Only after [SystemCalendarGateway.eventExists] says the event is still there is an update
 * attempted. A user who deleted the event in their calendar app should get it back on the next
 * run, not have an update silently fail against a dead id.
 */
class CalendarSync(
    private val gateway: SystemCalendarGateway,
    private val links: CalendarEventLinkStore,
) {

    fun sync(
        tasks: List<Task>,
        calendarId: Long,
        zone: ZoneId = ZoneId.systemDefault(),
    ): SyncOutcome {
        // A provider that refuses the lookup must not abort the run: the local map still
        // covers everything written from this install.
        val providerLinks = runCatching { gateway.linkedEvents() }.getOrDefault(emptyList())
        val localLinks = links.all().toMutableMap()
        val legacyLinks = links.legacy().toMutableMap()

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
            val targetKey = TaskCalendarKey(calendarId = calendarId, taskId = task.id)
            val target = resolveTarget(task, targetKey, localLinks, legacyLinks, providerLinks)
            when (target) {
                is Resolved.Failed -> {
                    failed++
                    if (reason == null) reason = target.why
                }

                is Resolved.Skipped -> {
                    skipped++
                    if (reason == null) reason = target.why
                }

                is Resolved.Existing -> try {
                    if (gateway.eventExists(target.eventId) && gateway.updateEvent(target.eventId, draft)) {
                        updated++
                        // Re-put on the update path as well: the key is what makes the next run
                        // able to find this event when the provider drops the marker column.
                        links.put(targetKey, target.eventId)
                    } else {
                        // The row disappeared between the existence check and the update.
                        links.put(targetKey, gateway.createEvent(calendarId, task.id, draft))
                        created++
                    }
                } catch (e: CalendarWriteException) {
                    failed++
                    if (reason == null) reason = e.message
                }

                Resolved.Create -> try {
                    links.put(targetKey, gateway.createEvent(calendarId, task.id, draft))
                    created++
                } catch (e: CalendarWriteException) {
                    failed++
                    if (reason == null) reason = e.message
                }
            }
        }
        return SyncOutcome(created = created, updated = updated, skipped = skipped, failed = failed, reason = reason)
    }

    /**
     * Works out which event, if any, this task already has in [targetKey]'s calendar.
     *
     * The legacy branch is the delicate one. A legacy key cannot be used without knowing its
     * calendar, so the provider is asked; and when the provider cannot answer
     * ([EventLocation.Unknown]) the safe move is to **keep the old key and write nothing**. Guessing
     * a calendar would either duplicate the event or rewrite the wrong one, and silently dropping
     * the key would orphan the event in the user's calendar.
     */
    private fun resolveTarget(
        task: Task,
        targetKey: TaskCalendarKey,
        localLinks: MutableMap<TaskCalendarKey, Long>,
        legacyLinks: MutableMap<Long, Long>,
        providerLinks: List<ProviderEventLink>,
    ): Resolved {
        localLinks[targetKey]?.let { return Resolved.Existing(it) }

        val legacyEventId = legacyLinks[task.id]
        if (legacyEventId != null) {
            val where = gateway.locateEvent(legacyEventId)
            if (where is EventLocation.Unknown) return Resolved.Failed(where.reason)
            legacyLinks.remove(task.id)
            if (where is EventLocation.Found) {
                val actualKey = TaskCalendarKey(calendarId = where.calendarId, taskId = task.id)
                // One explicit migration, in the store's own single transaction.
                links.migrate(legacyTaskId = task.id, key = actualKey, eventId = legacyEventId)
                localLinks[actualKey] = legacyEventId
                return if (where.calendarId == targetKey.calendarId) {
                    Resolved.Existing(legacyEventId)
                } else {
                    // Ours already, just not here: migrating the key is the whole job.
                    Resolved.Skipped(EventInAnotherCalendar)
                }
            }
            // NotFound: the event is gone from the device, so the legacy key is a stale memory
            // of it. Drop it and let the provider lookup (then the create path) decide.
            links.forgetLegacy(task.id)
        }
        return resolveThroughProvider(task, targetKey, localLinks, providerLinks)
    }

    private fun resolveThroughProvider(
        task: Task,
        targetKey: TaskCalendarKey,
        localLinks: MutableMap<TaskCalendarKey, Long>,
        providerLinks: List<ProviderEventLink>,
    ): Resolved {
        val mine = providerLinks.filter { it.taskId == task.id }
        if (mine.isEmpty()) return Resolved.Create

        mine.firstOrNull { it.calendarId == targetKey.calendarId }?.let { row ->
            links.put(targetKey, row.eventId)
            localLinks[targetKey] = row.eventId
            return Resolved.Existing(row.eventId)
        }

        // Every event of ours for this task lives in another calendar. That is still proof the
        // task is already in the user's calendar, so record where and do not write a second one.
        val elsewhere = mine.first()
        val actualKey = TaskCalendarKey(calendarId = elsewhere.calendarId, taskId = task.id)
        links.put(actualKey, elsewhere.eventId)
        localLinks[actualKey] = elsewhere.eventId
        return Resolved.Skipped(EventInAnotherCalendar)
    }

    /**
     * Takes the events for [taskIds] back out of the system calendar.
     *
     * A task may own more than one event (one per calendar), so **counting is per task**, not per
     * event: two deletes for one task is one "deleted". Resolved links are the local ones — every
     * composite key for the task plus its legacy key — and only a task with neither falls back to
     * the provider marker.
     *
     * Three outcomes are counted apart because the user acts on them differently: deleted events
     * are gone, absent ones were already not there (the user deleted them, or the month was never
     * written), and failures are the only ones worth retrying.
     *
     * A failing delete does not stop the batch, and **only its own link is kept**: forgetting it
     * would lose the only proof that the event is ours, leaving an orphan the next run cannot find.
     * Every other key of the same task is dropped, because those events are provably gone.
     *
     * A failed marker lookup is *not* proof of absence: it says the provider could not tell us
     * anything, so an unlinked task counts as failed (retryable) rather than absent (done).
     */
    fun revoke(taskIds: List<Long>): RevokeOutcome {
        // Keep the failure instead of flattening it to "no links": on this path the difference
        // decides between telling the user "nothing to remove" and "try again".
        val providerLookup = runCatching { gateway.linkedEvents() }
        val providerLinks = providerLookup.getOrDefault(emptyList())
        val lookupFailure = providerLookup.exceptionOrNull()
        val localLinks = links.all()
        val legacyLinks = links.legacy()

        var deleted = 0
        var alreadyAbsent = 0
        var failed = 0
        var reason: String? = null
        val handled = HashSet<Long>()

        taskIds.forEach { taskId ->
            // The same id twice in one batch would otherwise delete and then re-count it.
            if (!handled.add(taskId)) return@forEach

            val keyedTargets = localLinks.filterKeys { it.taskId == taskId }.toList()
            val legacyEventId = legacyLinks[taskId]
            if (keyedTargets.isEmpty() && legacyEventId == null) {
                when (val fallback = revokeThroughProvider(taskId, providerLinks, lookupFailure)) {
                    is ProviderRevoke.Failed -> {
                        failed++
                        if (reason == null) reason = fallback.why
                    }

                    ProviderRevoke.Deleted -> deleted++
                    ProviderRevoke.AlreadyAbsent -> alreadyAbsent++
                }
                return@forEach
            }

            var removedAny = false
            var failure: CalendarWriteException? = null
            keyedTargets.forEach { (key, eventId) ->
                try {
                    if (gateway.deleteEvent(eventId)) removedAny = true
                    links.forget(key)
                } catch (e: CalendarWriteException) {
                    // Kept: the failing key is the only handle on an event that may still exist.
                    if (failure == null) failure = e
                }
            }
            if (legacyEventId != null) {
                try {
                    if (gateway.deleteEvent(legacyEventId)) removedAny = true
                    links.forgetLegacy(taskId)
                } catch (e: CalendarWriteException) {
                    if (failure == null) failure = e
                }
            }

            if (failure != null) {
                failed++
                if (reason == null) reason = failure.message
            } else if (removedAny) {
                deleted++
            } else {
                alreadyAbsent++
            }
        }
        return RevokeOutcome(
            deleted = deleted,
            alreadyAbsent = alreadyAbsent,
            failed = failed,
            reason = reason,
        )
    }

    /**
     * Deletes the events a task owns when the local map knows nothing about it.
     *
     * Only the provider marker is left to go on, so a lookup that never ran cannot be reported as
     * "nothing to remove".
     */
    private fun revokeThroughProvider(
        taskId: Long,
        providerLinks: List<ProviderEventLink>,
        lookupFailure: Throwable?,
    ): ProviderRevoke {
        val rows = providerLinks.filter { it.taskId == taskId }
        if (rows.isEmpty()) {
            return if (lookupFailure != null) {
                // The provider never answered, so "no link" proves nothing here.
                ProviderRevoke.Failed(providerLookupReason(lookupFailure))
            } else {
                ProviderRevoke.AlreadyAbsent
            }
        }
        var removedAny = false
        var failure: CalendarWriteException? = null
        rows.forEach { row ->
            try {
                if (gateway.deleteEvent(row.eventId)) removedAny = true
            } catch (e: CalendarWriteException) {
                if (failure == null) failure = e
            }
        }
        val firstFailure = failure
        return when {
            firstFailure != null -> ProviderRevoke.Failed(firstFailure.message ?: "删除系统日历事件失败")
            removedAny -> ProviderRevoke.Deleted
            // Every row was already gone: the provider still had the marker, the event did not.
            else -> ProviderRevoke.AlreadyAbsent
        }
    }

    /** Says which lookup failed, keeping whatever detail the gateway attached to it. */
    private fun providerLookupReason(failure: Throwable): String =
        "查询系统日历中的事件失败：${failure.message ?: failure::class.java.simpleName}"

    /** What [resolveTarget] decided for one task. */
    private sealed interface Resolved {
        /** This event, in the target calendar: update it (or replace it if the row is gone). */
        data class Existing(val eventId: Long) : Resolved

        /** No event of ours for this task: create one. */
        data object Create : Resolved

        /** On purpose nothing was written; the user's calendar already agrees. */
        data class Skipped(val why: String) : Resolved

        /** Nothing was written *and* something is wrong; retryable. */
        data class Failed(val why: String) : Resolved
    }

    /** What deleting a task's provider-only rows did, counted per task. */
    private sealed interface ProviderRevoke {
        data object Deleted : ProviderRevoke
        data object AlreadyAbsent : ProviderRevoke
        data class Failed(val why: String) : ProviderRevoke
    }

    private companion object {
        /** Shared wording for both branches that find the task's event in a different calendar. */
        const val EventInAnotherCalendar = "任务事件已存在于其他日历"
    }
}

/**
 * What one "remove from system calendar" run did.
 *
 * Deliberately not a [SyncOutcome]: "updated" and "already absent" both mean "nothing to do", but
 * only one of them means the user's calendar actually changed, and the sheet has to say which.
 */
data class RevokeOutcome(
    /** Events this run actually removed. */
    val deleted: Int,
    /** Tasks with nothing left to remove: never written, or deleted already in the calendar app. */
    val alreadyAbsent: Int,
    val failed: Int,
    /** First failure message, for the UI to show instead of a bare count. */
    val reason: String? = null,
) {
    val total: Int get() = deleted + alreadyAbsent + failed
}
