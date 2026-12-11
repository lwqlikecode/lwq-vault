package com.lwq.baoku.core.calendar

/** A calendar on this device that the app is allowed to contribute events to. */
data class SystemCalendar(
    val id: Long,
    val displayName: String,
    val accountName: String?,
) {
    /**
     * Name to show the user.
     *
     * MIUI's local calendar reports its display name as the untranslated resource key
     * `calendar_displayname_local` (verified on M610BB by querying the provider directly), and its
     * account as `account_name_local`. Printing those verbatim reads as a bug in our app, so
     * anything shaped like a resource identifier falls back to a plain label.
     */
    val label: String
        get() = if (isResourceKey(displayName)) "本地日历" else displayName

    /** Account line under [label]; null when the provider gave us a resource key. */
    val accountLabel: String?
        get() = accountName?.takeUnless { isResourceKey(it) }
}

/** `calendar_displayname_local` yes, `user@gmail.com` and `Personal` no. */
private fun isResourceKey(value: String): Boolean =
    value.isNotEmpty() && value.all { it.isLowerCase() || it.isDigit() || it == '_' }

/**
 * One event exactly as it will be handed to `CalendarContract`.
 *
 * Deliberately not a `Task`: this module owns the boundary with the system calendar, and a
 * transport shape that is not a Room-backed model is what stops the rest of the app from
 * growing a dependency on `CalendarContract` field names.
 */
data class CalendarEventDraft(
    val title: String,
    val description: String,
    val startMillis: Long,
    val endMillis: Long,
    val allDay: Boolean,
    /**
     * The task's recurrence rule, copied verbatim — never re-counted, trimmed, validated or
     * expanded here.
     *
     * Default `null` on purpose: a one-off event is the shape almost every caller wants, and it
     * keeps the many existing constructions of this draft compiling unchanged. How the rule turns
     * into provider columns (`RRULE` + `DURATION`, no `DTEND`) lives in [eventFieldValues].
     */
    val rrule: String? = null,
)

/**
 * Thrown when the provider refuses a write.
 *
 * A `SecurityException` from a missing permission and a `null` URI from a provider that
 * rejected the row are the same thing to the caller: the event is not there. Collapsing them
 * keeps the sync code from having to know which failure mode it hit.
 */
class CalendarWriteException(message: String, cause: Throwable? = null) : Exception(message, cause)
