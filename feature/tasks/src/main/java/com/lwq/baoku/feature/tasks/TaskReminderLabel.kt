package com.lwq.baoku.feature.tasks

import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.util.Locale

/**
 * Wording for the two reminder columns, shared by the editor and the detail page.
 *
 * Both screens have to say the same thing about the same stored pair, and the detail page must
 * describe what a row already holds without opening the editor — otherwise "saved" looks like
 * "dropped", which is exactly the failure a reminder control must not have.
 *
 * Display only: nothing here evaluates a rule. Advancing a series is
 * [com.lwq.baoku.core.reminder.RecurrenceEngine]'s job, and a rule this file cannot name is
 * shown verbatim instead of being summarised into something the app would refuse to run.
 */

/** An instant as the wall-clock the user will see it at, minute precision. */
internal fun instantLabel(at: Instant, zone: ZoneId): String =
    at.atZone(zone).let { "%d月%d日 %02d:%02d".format(it.monthValue, it.dayOfMonth, it.hour, it.minute) }

/**
 * How far a reminder sits from its deadline, in the words the editor's chips use.
 *
 * Negative durations are stated as "after the deadline" rather than being rounded away: a
 * stored reminder that sits past its due instant is unusual but real, and hiding the sign would
 * describe a different alarm than the one that is armed.
 */
internal fun leadLabel(lead: Duration): String = when {
    lead.isZero -> "截止时"
    // `Duration.isNegative()` is a Java 9 method; the comparison is Java 8 and desugars with
    // the rest of java.time, which this module already depends on.
    lead < Duration.ZERO -> "截止后" + spanLabel(lead.negated())
    else -> "提前" + spanLabel(lead)
}

/** A duration as 天 / 小时 / 分钟, falling back to the ISO form for anything else. */
private fun spanLabel(span: Duration): String {
    val minutes = span.toMinutes()
    if (span != Duration.ofMinutes(minutes)) return span.toString()
    // Hours and minutes are combined rather than collapsed into "463分钟": a stored reminder
    // that sits 7h43m before its deadline is a real (if unusual) value and must read like one.
    return when {
        minutes % (24 * 60) == 0L -> "${minutes / (24 * 60)}天"
        minutes % 60 == 0L -> "${minutes / 60}小时"
        minutes < 60 -> "${minutes}分钟"
        else -> "${minutes / 60}小时${minutes % 60}分钟"
    }
}

/** The reminder as one line: its instant, plus the lead it implies when there is a deadline. */
internal fun reminderLabel(reminderAt: Instant?, dueAt: Instant?, zone: ZoneId): String {
    if (reminderAt == null) return "无"
    val at = instantLabel(reminderAt, zone)
    if (dueAt == null) return at
    return at + " · " + leadLabel(Duration.between(reminderAt, dueAt))
}

/** The rule text without its `RRULE:` prefix, or `null` when nothing is stored. */
internal fun ruleBody(raw: String?): String? {
    val body = raw?.trim().orEmpty()
    if (body.isEmpty()) return null
    val bare = if (body.startsWith(RRULE_PREFIX, ignoreCase = true)) {
        body.substring(RRULE_PREFIX.length).trim()
    } else {
        body
    }
    return bare.ifEmpty { null }
}

/**
 * A stored rule in words, keeping every segment the wording cannot express verbatim.
 *
 * `null` means "no rule at all"; the callers decide how to render that. Only the subset the
 * evaluator supports is named — a rule carrying anything else is returned unchanged, because
 * calling `FREQ=DAILY;BYDAY=MO` "每天" would promise an advance the engine will refuse.
 */
internal fun rruleLabel(raw: String?): String? {
    val body = ruleBody(raw) ?: return null
    val segments = body.split(';').map { it.trim() }.filter { it.isNotEmpty() }
    if (segments.isEmpty()) return body
    if (segments.any { it.substringBefore('=').trim().uppercase(Locale.ROOT) !in NamedRuleKeys }) return body

    val frequency = segments
        .firstOrNull { it.substringBefore('=').trim().equals(FREQ_KEY, ignoreCase = true) }
        ?.substringAfter('=', "")
        ?.trim()
        ?.uppercase(Locale.ROOT)
    // A missing or unnamed FREQ falls back to the stored text: guessing a frequency would show a
    // rule the evaluator will not run.
    val name = frequency?.let { FrequencyNames[it] } ?: return body

    // INTERVAL / COUNT / UNTIL stay in their stored spelling: they are the parameters that make
    // "每天" mean "every second day, five times", and paraphrasing them would lose that.
    val rest = segments.filterNot { it.substringBefore('=').trim().equals(FREQ_KEY, ignoreCase = true) }
    return if (rest.isEmpty()) name else name + "（" + rest.joinToString(";") + "）"
}

private const val RRULE_PREFIX = "RRULE:"

private const val FREQ_KEY = "FREQ"

/** The rule keys the evaluator understands; anything else disqualifies the short form. */
private val NamedRuleKeys = setOf("FREQ", "INTERVAL", "COUNT", "UNTIL")

private val FrequencyNames = mapOf("DAILY" to "每天", "WEEKLY" to "每周", "MONTHLY" to "每月")
