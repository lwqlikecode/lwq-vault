package com.lwq.baoku.core.reminder

import com.lwq.baoku.core.data.TaskRepository
import com.lwq.baoku.core.data.model.Task
import kotlinx.coroutines.flow.first
import java.time.Duration
import java.time.Instant
import java.time.ZoneId

/**
 * Everything that can come out of a completion attempt.
 *
 * The split is deliberate: a caller needs to tell "nothing was there" from "nothing had to
 * happen" from "the row moved on", and only the last two are quiet successes.
 */
sealed interface CompletionResult {

    /** The row is gone (deleted or never existed); nothing was written. */
    data object Missing : CompletionResult

    /** The row already carries a `doneAt`; nothing was written a second time. */
    data object AlreadyDone : CompletionResult

    /**
     * The row moved on before this completion could be written, so nothing was written.
     *
     * Two ways in: the caller expected a different due instant than the stored one, so this
     * completion came from an out-of-date notification; or the snapshot was still the expected
     * one when read but another write landed first, so the compare-and-advance was refused.
     */
    data object Stale : CompletionResult

    /** The row was finally marked done — a one-off task, or the last period of a series. */
    data object Completed : CompletionResult

    /** A recurring task moved to its next period and is still open. Carries the written row. */
    data class Advanced(val task: Task) : CompletionResult

    /** The stored rule could not be evaluated (unsupported or malformed); nothing was written. */
    data class Failed(val reason: String) : CompletionResult
}

/**
 * The single place the app is allowed to say "this task is done".
 *
 * A completion is one operation on one row, never a history: no new row, no per-period archive,
 * and the recurring task keeps the same id for its whole life. When the rule still has a period
 * left the row is moved to it and stays open; only the last period of a series — or a task with
 * no rule at all — actually receives a `doneAt`. Callers must not use this as an audit trail:
 * "already completed this one" is expressed by the due instant having moved on, not by a record.
 *
 * [repo] is the public repository seam and [zone] is the calendar the rule advances on, so the
 * same call is testable on the JVM and inside the app.
 */
class TaskCompletion(
    private val repo: TaskRepository,
    private val zone: ZoneId,
) {

    /**
     * Completes [taskId] as the result of the notification that fired for [expectedDueAt].
     *
     * [expectedDueAt] is the due instant the notification was scheduled against. It is the guard
     * against the same notification completing two periods: a second attempt arrives with the
     * instant the row has already left, is reported as [CompletionResult.Stale] and writes
     * nothing.
     *
     * Returns [CompletionResult.Missing] when the row is gone, [CompletionResult.AlreadyDone]
     * when it already carries a `doneAt`, and [CompletionResult.Advanced] when a recurring task
     * was moved to its next period. A rule whose stored text cannot be evaluated is reported as
     * [CompletionResult.Failed] instead of propagating; every other repository error is the
     * caller's business and is left to propagate.
     */
    suspend fun complete(taskId: Long, expectedDueAt: Instant?): CompletionResult {
        val current = repo.observeById(taskId).first() ?: return CompletionResult.Missing
        if (current.doneAt != null) return CompletionResult.AlreadyDone
        if (current.dueAt != expectedDueAt) return CompletionResult.Stale

        val dueAt = current.dueAt
        val rrule = current.rrule
        // No rule, a blank rule, or a recurring row with no due instant: there is no period to
        // move to, so the row is simply closed instead of being left in limbo.
        if (rrule.isNullOrBlank() || dueAt == null) {
            repo.setDone(taskId, true)
            return CompletionResult.Completed
        }

        val nextDue = try {
            // The current due instant is this period's DTSTART, so the next occurrence is the
            // first one strictly after it.
            RecurrenceEngine.nextAfter(rrule, dueAt, dueAt, zone)
        } catch (error: IllegalArgumentException) {
            return CompletionResult.Failed(error.message ?: error.toString())
        }

        // An exhausted series (COUNT=1, or UNTIL already reached) ends here; the row is not
        // moved to a null due instant.
        if (nextDue == null) {
            repo.setDone(taskId, true)
            return CompletionResult.Completed
        }

        // Keep the lead time the user chose: the reminder stays as far before the new due
        // instant as it was before the old one. No reminder stays no reminder.
        val lead = current.reminderAt?.let { reminderAt -> Duration.between(reminderAt, dueAt) }
        val updated = current.copy(
            dueAt = nextDue,
            reminderAt = lead?.let { offset -> nextDue.minus(offset) },
            // The new due instant becomes the next DTSTART, so COUNT has to shrink by the
            // period that just passed — otherwise every period would restart the series.
            rrule = withoutSpentPeriod(rrule) ?: rrule,
        )
        // A compare-and-advance, not a blind write: if any other write landed on the row since
        // [current] was read, the snapshot is out of date and moving the period would undo it.
        if (!repo.advanceIfCurrent(current, updated)) return CompletionResult.Stale
        return CompletionResult.Advanced(updated)
    }

    /**
     * [rrule] with its `COUNT` reduced by one, or `null` when it has no `COUNT`.
     *
     * Everything else is preserved verbatim: the other keys, their order, the `RRULE:` prefix and
     * any `UNTIL`. The rule has already been accepted by [RecurrenceEngine], so the `COUNT` value
     * is a positive integer; anything else is left alone rather than guessed at.
     */
    private fun withoutSpentPeriod(rrule: String): String? {
        val head = prefixLength(rrule)
        var found = false
        val body = rrule.substring(head).split(';').map { segment ->
            val equals = segment.indexOf('=')
            val key = if (equals < 0) segment else segment.substring(0, equals).trim()
            val remaining = if (equals < 0) null else segment.substring(equals + 1).trim().toLongOrNull()
            if (remaining != null && key.equals(COUNT_KEY, ignoreCase = true)) {
                found = true
                segment.substring(0, equals + 1) + (remaining - 1L)
            } else {
                segment
            }
        }.joinToString(";")
        return if (found) rrule.substring(0, head) + body else null
    }

    /** Length of a leading `RRULE:` (in any case), or 0 when the rule has no prefix. */
    private fun prefixLength(rrule: String): Int {
        val colon = rrule.indexOf(':')
        if (colon < 0) return 0
        return if (rrule.substring(0, colon).trim().equals(RRULE_KEY, ignoreCase = true)) colon + 1 else 0
    }

    private companion object {
        const val COUNT_KEY = "COUNT"
        const val RRULE_KEY = "RRULE"
    }
}
