package com.lwq.baoku.core.reminder

import java.time.DateTimeException
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle
import java.time.temporal.ChronoUnit
import java.util.Locale

/**
 * Recurrence evaluator for the subset of RFC 5545 this app stores in a task's RRULE column.
 *
 * The seam is deliberately one call: [nextAfter] answers "what is the first occurrence strictly
 * after a given instant?" and leaves wall-clock scheduling, alarms, persistence and UI to
 * callers. Nothing here depends on Android, so the whole evaluator is JVM-testable.
 *
 * Supported surface, and nothing else:
 * - `FREQ` = `DAILY`, `WEEKLY`, `MONTHLY`.
 * - `INTERVAL` = positive integer, default `1`.
 * - `COUNT` = positive integer; the total number of occurrences **including** DTSTART.
 * - `UNTIL` = `yyyyMMdd'T'HHmmss'Z'` (UTC instant) or `yyyyMMdd` (a date in the caller zone,
 *   covering that whole local day). The boundary is inclusive.
 *
 * The rule string may carry an `RRULE:` prefix, keys and values are case-insensitive, and
 * anything else — unknown keys, duplicate keys, a missing `FREQ`, a malformed or unsupported
 * value — throws [IllegalArgumentException]. An exhausted rule returns `null`; it never throws
 * for a legal rule.
 *
 * Time semantics:
 * - Occurrences advance on the calendar of [ZoneId], not by fixed 24-hour multiples, and they
 *   keep DTSTART's local wall-clock time (hour, minute, second, nanosecond).
 * - `WEEKLY` keeps DTSTART's weekday; `MONTHLY` keeps DTSTART's day of month.
 * - `MONTHLY` skips a month that has no such day instead of clamping: from 2024-01-31 the next
 *   occurrence is 2024-03-31, never 2024-02-29. A skipped month produces no occurrence and
 *   therefore does not consume `COUNT`.
 *
 * DST behaviour comes straight from [ZonedDateTime.atZone], and callers must not assume
 * "same local hour exists":
 * - Spring gap: a local time that does not exist is moved forward by the length of the gap, so
 *   2024-03-10 02:30 in `America/New_York` becomes 03:30 EDT (the same instant as 07:30Z). The
 *   next occurrence still starts from DTSTART's own wall clock, so the series does not drift.
 * - Autumn overlap: a local time that occurs twice resolves to the earlier offset, so
 *   2024-11-03 01:30 in `America/New_York` is 01:30 EDT (05:30Z), not 01:30 EST.
 *
 * Determinism and limits: evaluation never loops unbounded. It starts from an estimate of how
 * far the calendar must advance and walks forward under a hard cap of [MAX_STEPS] occurrence
 * steps; a rule that would need more than that (or one whose instants leave the representable
 * range) returns `null` rather than hanging. For the supported frequencies that cap is far
 * beyond any date the app can display, so long-range calls such as "the next daily occurrence
 * after the year 9999" still answer exactly.
 */
object RecurrenceEngine {

    /**
     * Returns the first occurrence strictly after [after], or `null` when the rule is exhausted.
     *
     * [start] is the rule's DTSTART and counts as the first occurrence, so an [after] earlier
     * than [start] yields [start] itself and `after == start` yields the second occurrence.
     * [zone] defines the calendar the rule advances on and the meaning of a date-only `UNTIL`.
     */
    fun nextAfter(rrule: String, start: Instant, after: Instant, zone: ZoneId): Instant? {
        val rule = parse(rrule, zone)
        val startLocal = start.atZone(zone)
        if (rule.until != null && start.isAfter(rule.until)) return null
        if (after.isBefore(start)) return start

        // DTSTART is occurrence #1. COUNT is only counted from the beginning of the series, so
        // the fast estimate is used only when no count has to be tracked.
        var emitted = 1L
        var index = startIndex(rule, startLocal, after)
        var walked = 0L
        while (walked < MAX_STEPS) {
            if (rule.count != null && emitted >= rule.count) return null
            when (val step = occurrenceAt(rule, startLocal, index)) {
                is Step.At -> {
                    val candidate = step.value.toInstant()
                    if (rule.until != null && candidate.isAfter(rule.until)) return null
                    emitted++
                    if (candidate.isAfter(after)) return candidate
                }
                Step.Skipped -> Unit
                Step.Exhausted -> return null
            }
            index++
            walked++
        }
        return null
    }

    /** One step of the walk: a real occurrence, a month without such a day, or the end of time. */
    private sealed class Step {
        class At(val value: ZonedDateTime) : Step()
        object Skipped : Step()
        object Exhausted : Step()
    }

    private fun occurrenceAt(rule: Rule, startLocal: ZonedDateTime, index: Long): Step {
        val steps = multiplyOrNull(index, rule.interval) ?: return Step.Exhausted
        return try {
            when (rule.freq) {
                Freq.MONTHLY -> {
                    val target = YearMonth.from(startLocal).plusMonths(steps)
                    // No such day in that month: drop the date instead of clamping to month end.
                    if (startLocal.dayOfMonth > target.lengthOfMonth()) Step.Skipped
                    else Step.At(target.atDay(startLocal.dayOfMonth).atTime(startLocal.toLocalTime()).atZone(startLocal.zone))
                }
                Freq.DAILY -> Step.At(startLocal.plusDays(steps))
                Freq.WEEKLY -> Step.At(startLocal.plusWeeks(steps))
            }
        } catch (_: DateTimeException) {
            Step.Exhausted
        } catch (_: ArithmeticException) {
            Step.Exhausted
        }
    }

    /**
     * First index worth testing: a deliberately low estimate of where [after] sits, so the walk
     * never skips a candidate. Only used when no COUNT has to be tracked from the beginning.
     */
    private fun startIndex(rule: Rule, startLocal: ZonedDateTime, after: Instant): Long {
        if (rule.count != null) return 1L
        val afterLocal = after.atZone(startLocal.zone)
        val distance = when (rule.freq) {
            Freq.DAILY -> ChronoUnit.DAYS.between(startLocal.toLocalDate(), afterLocal.toLocalDate())
            Freq.WEEKLY -> ChronoUnit.WEEKS.between(startLocal.toLocalDate(), afterLocal.toLocalDate())
            Freq.MONTHLY -> ChronoUnit.MONTHS.between(YearMonth.from(startLocal), YearMonth.from(afterLocal))
        }
        if (distance <= 0L) return 1L
        return maxOf(1L, Math.floorDiv(distance, rule.interval) - 1L)
    }

    private fun multiplyOrNull(left: Long, right: Long): Long? = try {
        Math.multiplyExact(left, right)
    } catch (_: ArithmeticException) {
        null
    }

    private enum class Freq { DAILY, WEEKLY, MONTHLY }

    private class Rule(val freq: Freq, val interval: Long, val count: Long?, val until: Instant?)

    private fun parse(rrule: String, zone: ZoneId): Rule {
        val body = rrule.trim().let {
            if (it.uppercase(Locale.ROOT).startsWith(RRULE_PREFIX)) it.substring(RRULE_PREFIX.length).trim() else it
        }
        if (body.isEmpty()) throw IllegalArgumentException("empty rrule")

        var freq: Freq? = null
        var interval = 1L
        var count: Long? = null
        var until: Instant? = null
        val seen = HashSet<String>()

        for (segment in body.split(';')) {
            val kv = segment.split('=')
            if (kv.size != 2) throw IllegalArgumentException("malformed segment: $segment")
            val key = kv[0].trim().uppercase(Locale.ROOT)
            val value = kv[1].trim()
            if (!seen.add(key)) throw IllegalArgumentException("duplicate key: $key")
            when (key) {
                "FREQ" -> freq = when (value.uppercase(Locale.ROOT)) {
                    "DAILY" -> Freq.DAILY
                    "WEEKLY" -> Freq.WEEKLY
                    "MONTHLY" -> Freq.MONTHLY
                    else -> throw IllegalArgumentException("unsupported FREQ: $value")
                }
                "INTERVAL" -> interval = parsePositive(value, "INTERVAL")
                "COUNT" -> count = parsePositive(value, "COUNT")
                "UNTIL" -> until = parseUntil(value, zone)
                else -> throw IllegalArgumentException("unsupported key: $key")
            }
        }
        return Rule(freq ?: throw IllegalArgumentException("missing FREQ"), interval, count, until)
    }

    private fun parsePositive(raw: String, name: String): Long =
        raw.toLongOrNull()?.takeIf { it >= 1L } ?: throw IllegalArgumentException("invalid $name: $raw")

    private fun parseUntil(raw: String, zone: ZoneId): Instant {
        try {
            return when {
                UNTIL_DATE_TIME.matches(raw) ->
                    LocalDateTime.parse(raw, UNTIL_DATE_TIME_FORMAT).toInstant(ZoneOffset.UTC)
                UNTIL_DATE.matches(raw) ->
                    LocalDate.parse(raw, UNTIL_DATE_FORMAT).atTime(LocalTime.MAX).atZone(zone).toInstant()
                else -> throw IllegalArgumentException("invalid UNTIL: $raw")
            }
        } catch (_: DateTimeException) {
            throw IllegalArgumentException("invalid UNTIL: $raw")
        }
    }

    private const val RRULE_PREFIX = "RRULE:"

    /** Hard cap on the occurrence walk; past it the rule reports exhaustion instead of looping. */
    private const val MAX_STEPS = 1_000_000L

    private val UNTIL_DATE_TIME = Regex("""\d{8}T\d{6}Z""")
    private val UNTIL_DATE = Regex("""\d{8}""")
    private val UNTIL_DATE_TIME_FORMAT: DateTimeFormatter =
        DateTimeFormatter.ofPattern("uuuuMMdd'T'HHmmss'Z'", Locale.ROOT).withResolverStyle(ResolverStyle.STRICT)
    private val UNTIL_DATE_FORMAT: DateTimeFormatter =
        DateTimeFormatter.BASIC_ISO_DATE.withResolverStyle(ResolverStyle.STRICT)
}
