package com.lwq.baoku.core.reminder

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

/**
 * Known-literal table tests for [RecurrenceEngine.nextAfter].
 *
 * Every expected value is a hand-written literal taken from a worked example (or, for the DST
 * cases, from a one-off probe of `java.time` itself), never a value recomputed with the
 * production code. Only the public seam is exercised: the parser, the frequency enum and the
 * occurrence cursor are invisible from here.
 */
class RecurrenceEngineTest {

    private fun next(
        rrule: String,
        start: String,
        after: String,
        zone: ZoneId = UTC,
    ): Instant? = RecurrenceEngine.nextAfter(rrule, Instant.parse(start), Instant.parse(after), zone)

    // Slice 1: plain DAILY in a zone without DST.

    @Test
    fun `daily with after before start returns start as first occurrence`() {
        assertEquals(
            Instant.parse("2024-03-01T09:00:00Z"),
            next("FREQ=DAILY", "2024-03-01T09:00:00Z", "2024-02-28T23:59:59Z"),
        )
    }

    @Test
    fun `daily with after equal to start skips to the next day`() {
        assertEquals(
            Instant.parse("2024-03-02T09:00:00Z"),
            next("FREQ=DAILY", "2024-03-01T09:00:00Z", "2024-03-01T09:00:00Z"),
        )
    }

    @Test
    fun `daily with after between occurrences returns the following occurrence`() {
        assertEquals(
            Instant.parse("2024-03-02T09:00:00Z"),
            next("FREQ=DAILY", "2024-03-01T09:00:00Z", "2024-03-01T12:00:00Z"),
        )
    }

    // Slice 2: INTERVAL and the calendar-aligned frequencies.

    @Test
    fun `daily interval three steps three days at a time`() {
        assertEquals(
            Instant.parse("2024-03-04T09:00:00Z"),
            next("FREQ=DAILY;INTERVAL=3", "2024-03-01T09:00:00Z", "2024-03-01T09:00:00Z"),
        )
        assertEquals(
            Instant.parse("2024-03-07T09:00:00Z"),
            next("FREQ=DAILY;INTERVAL=3", "2024-03-01T09:00:00Z", "2024-03-05T00:00:00Z"),
        )
    }

    @Test
    fun `weekly keeps the weekday of start`() {
        // 2024-03-01 is a Friday, so every occurrence is a Friday.
        assertEquals(
            Instant.parse("2024-03-08T09:00:00Z"),
            next("FREQ=WEEKLY", "2024-03-01T09:00:00Z", "2024-03-01T09:00:00Z"),
        )
    }

    @Test
    fun `weekly interval two lands on the same weekday two weeks later`() {
        assertEquals(
            Instant.parse("2024-03-15T09:00:00Z"),
            next("FREQ=WEEKLY;INTERVAL=2", "2024-03-01T09:00:00Z", "2024-03-01T09:00:00Z"),
        )
        assertEquals(
            Instant.parse("2024-03-29T09:00:00Z"),
            next("FREQ=WEEKLY;INTERVAL=2", "2024-03-01T09:00:00Z", "2024-03-20T00:00:00Z"),
        )
    }

    @Test
    fun `monthly keeps the day of month`() {
        assertEquals(
            Instant.parse("2024-02-15T09:00:00Z"),
            next("FREQ=MONTHLY", "2024-01-15T09:00:00Z", "2024-01-15T09:00:00Z"),
        )
    }

    @Test
    fun `monthly interval three advances three calendar months`() {
        assertEquals(
            Instant.parse("2024-04-15T09:00:00Z"),
            next("FREQ=MONTHLY;INTERVAL=3", "2024-01-15T09:00:00Z", "2024-01-20T00:00:00Z"),
        )
    }

    // Slice 3: COUNT, UNTIL and exhaustion.

    @Test
    fun `count includes the start occurrence`() {
        assertEquals(
            Instant.parse("2024-03-02T09:00:00Z"),
            next("FREQ=DAILY;COUNT=3", "2024-03-01T09:00:00Z", "2024-03-01T09:00:00Z"),
        )
        assertEquals(
            Instant.parse("2024-03-03T09:00:00Z"),
            next("FREQ=DAILY;COUNT=3", "2024-03-01T09:00:00Z", "2024-03-02T09:00:00Z"),
        )
        assertNull(next("FREQ=DAILY;COUNT=3", "2024-03-01T09:00:00Z", "2024-03-03T09:00:00Z"))
    }

    @Test
    fun `count of one exposes only the start occurrence`() {
        assertEquals(
            Instant.parse("2024-03-01T09:00:00Z"),
            next("FREQ=DAILY;COUNT=1", "2024-03-01T09:00:00Z", "2024-02-20T09:00:00Z"),
        )
        assertNull(next("FREQ=DAILY;COUNT=1", "2024-03-01T09:00:00Z", "2024-03-01T09:00:00Z"))
    }

    @Test
    fun `until with a utc datetime is inclusive`() {
        assertEquals(
            Instant.parse("2024-03-03T09:00:00Z"),
            next("FREQ=DAILY;UNTIL=20240303T090000Z", "2024-03-01T09:00:00Z", "2024-03-02T09:00:00Z"),
        )
        assertNull(next("FREQ=DAILY;UNTIL=20240303T090000Z", "2024-03-01T09:00:00Z", "2024-03-03T09:00:00Z"))
    }

    @Test
    fun `until with a date covers the whole local day`() {
        assertEquals(
            Instant.parse("2024-03-03T09:00:00Z"),
            next("FREQ=DAILY;UNTIL=20240303", "2024-03-01T09:00:00Z", "2024-03-02T09:00:00Z"),
        )
        assertNull(next("FREQ=DAILY;UNTIL=20240303", "2024-03-01T09:00:00Z", "2024-03-03T09:00:00Z"))
    }

    @Test
    fun `until with a date is read in the caller zone`() {
        // In New York the date 2024-03-03 ends at 2024-03-04T04:59:59.999999999Z, so the
        // 22:30 local occurrence on 2024-03-03 (03-04T03:30Z) is still inside the rule.
        assertEquals(
            Instant.parse("2024-03-04T03:30:00Z"),
            next("FREQ=DAILY;UNTIL=20240303", "2024-03-01T03:30:00Z", "2024-03-03T03:30:00Z", NY),
        )
        assertNull(next("FREQ=DAILY;UNTIL=20240303", "2024-03-01T03:30:00Z", "2024-03-04T03:30:00Z", NY))
    }

    @Test
    fun `until before start yields no occurrence at all`() {
        assertNull(next("FREQ=DAILY;UNTIL=20240201T000000Z", "2024-03-01T09:00:00Z", "2024-01-01T00:00:00Z"))
    }

    @Test
    fun `weekly with count walks the same weekday and then stops`() {
        assertEquals(
            Instant.parse("2024-03-22T09:00:00Z"),
            next("FREQ=WEEKLY;COUNT=4", "2024-03-01T09:00:00Z", "2024-03-15T09:00:00Z"),
        )
        assertNull(next("FREQ=WEEKLY;COUNT=4", "2024-03-01T09:00:00Z", "2024-03-22T09:00:00Z"))
    }

    @Test
    fun `monthly with until stops inside the boundary month`() {
        assertEquals(
            Instant.parse("2024-05-15T09:00:00Z"),
            next("FREQ=MONTHLY;UNTIL=20240515T090000Z", "2024-01-15T09:00:00Z", "2024-04-20T00:00:00Z"),
        )
        assertNull(next("FREQ=MONTHLY;UNTIL=20240515T090000Z", "2024-01-15T09:00:00Z", "2024-05-15T09:00:00Z"))
    }

    // Slice 4: short months, DST, far range and rejected input.

    @Test
    fun `monthly skips months that lack the start day instead of clamping`() {
        // 2024-01-31 has no February counterpart: RFC 5545 drops the date, it does not clamp.
        assertEquals(
            Instant.parse("2024-03-31T09:00:00Z"),
            next("FREQ=MONTHLY", "2024-01-31T09:00:00Z", "2024-01-31T09:00:00Z"),
        )
        assertEquals(
            Instant.parse("2024-05-31T09:00:00Z"),
            next("FREQ=MONTHLY", "2024-01-31T09:00:00Z", "2024-03-31T09:00:00Z"),
        )
        assertEquals(
            Instant.parse("2024-07-31T09:00:00Z"),
            next("FREQ=MONTHLY", "2024-01-31T09:00:00Z", "2024-05-31T09:00:00Z"),
        )
    }

    @Test
    fun `monthly skipped months do not consume count`() {
        // Counted occurrences are 01-31, 03-31, 05-31: the dropped February does not count.
        assertEquals(
            Instant.parse("2024-05-31T09:00:00Z"),
            next("FREQ=MONTHLY;COUNT=3", "2024-01-31T09:00:00Z", "2024-03-31T09:00:00Z"),
        )
        assertNull(next("FREQ=MONTHLY;COUNT=3", "2024-01-31T09:00:00Z", "2024-05-31T09:00:00Z"))
    }

    @Test
    fun `daily across spring forward keeps the local wall clock hour`() {
        // 09:30 EST on 03-09 becomes 09:30 EDT on 03-10: 23 real hours, same local hour.
        assertEquals(
            Instant.parse("2024-03-10T13:30:00Z"),
            next("FREQ=DAILY", "2024-03-09T14:30:00Z", "2024-03-09T14:30:00Z", NY),
        )
        assertEquals(
            Instant.parse("2024-03-11T13:30:00Z"),
            next("FREQ=DAILY", "2024-03-09T14:30:00Z", "2024-03-10T13:30:00Z", NY),
        )
    }

    @Test
    fun `weekly across spring forward keeps the local wall clock hour`() {
        assertEquals(
            Instant.parse("2024-03-10T13:30:00Z"),
            next("FREQ=WEEKLY", "2024-03-03T14:30:00Z", "2024-03-03T14:30:00Z", NY),
        )
    }

    @Test
    fun `local time inside the spring gap moves forward by the gap and does not drift`() {
        // 02:30 does not exist on 2024-03-10 in New York; java.time resolves it as 03:30 EDT.
        assertEquals(
            Instant.parse("2024-03-10T07:30:00Z"),
            next("FREQ=DAILY", "2024-03-09T07:30:00Z", "2024-03-09T07:30:00Z", NY),
        )
        // The following day is back at 02:30 local (06:30Z), so the gap did not shift the series.
        assertEquals(
            Instant.parse("2024-03-11T06:30:00Z"),
            next("FREQ=DAILY", "2024-03-09T07:30:00Z", "2024-03-10T07:30:00Z", NY),
        )
    }

    @Test
    fun `local time inside the autumn overlap takes the earlier offset`() {
        // 01:30 happens twice on 2024-11-03; java.time picks the earlier (EDT) reading.
        assertEquals(
            Instant.parse("2024-11-03T05:30:00Z"),
            next("FREQ=DAILY", "2024-11-02T05:30:00Z", "2024-11-02T05:30:00Z", NY),
        )
        assertEquals(
            Instant.parse("2024-11-04T06:30:00Z"),
            next("FREQ=DAILY", "2024-11-02T05:30:00Z", "2024-11-03T05:30:00Z", NY),
        )
    }

    @Test
    fun `daily far future stays exact`() {
        assertEquals(
            Instant.parse("2224-03-02T09:00:00Z"),
            next("FREQ=DAILY", "2024-03-01T09:00:00Z", "2224-03-01T09:00:00Z"),
        )
    }

    @Test
    fun `daily past the year 9000 still answers instead of running out of steps`() {
        assertEquals(
            Instant.parse("9999-01-02T09:00:00Z"),
            next("FREQ=DAILY", "2024-03-01T09:00:00Z", "9999-01-01T09:00:00Z"),
        )
    }

    @Test
    fun `monthly far future stays exact`() {
        assertEquals(
            Instant.parse("3024-02-15T09:00:00Z"),
            next("FREQ=MONTHLY", "2024-01-15T09:00:00Z", "3024-01-15T09:00:00Z"),
        )
    }

    @Test
    fun `rrule prefix and key case are irrelevant`() {
        assertEquals(
            Instant.parse("2024-03-15T09:00:00Z"),
            next("RRULE:FREQ=WEEKLY;INTERVAL=2", "2024-03-01T09:00:00Z", "2024-03-01T09:00:00Z"),
        )
        assertEquals(
            Instant.parse("2024-03-15T09:00:00Z"),
            next("rrule:freq=weekly;interval=2", "2024-03-01T09:00:00Z", "2024-03-01T09:00:00Z"),
        )
    }

    @Test
    fun `unsupported keys are rejected`() {
        assertThrows(IllegalArgumentException::class.java) {
            next("FREQ=DAILY;BYDAY=MO", "2024-03-01T09:00:00Z", "2024-03-01T09:00:00Z")
        }
        assertThrows(IllegalArgumentException::class.java) {
            next("FREQ=DAILY;WKST=SU", "2024-03-01T09:00:00Z", "2024-03-01T09:00:00Z")
        }
    }

    @Test
    fun `unsupported frequency is rejected`() {
        assertThrows(IllegalArgumentException::class.java) {
            next("FREQ=HOURLY", "2024-03-01T09:00:00Z", "2024-03-01T09:00:00Z")
        }
        assertThrows(IllegalArgumentException::class.java) {
            next("FREQ=YEARLY", "2024-03-01T09:00:00Z", "2024-03-01T09:00:00Z")
        }
    }

    @Test
    fun `missing frequency is rejected`() {
        assertThrows(IllegalArgumentException::class.java) {
            next("INTERVAL=2", "2024-03-01T09:00:00Z", "2024-03-01T09:00:00Z")
        }
        assertThrows(IllegalArgumentException::class.java) {
            next("", "2024-03-01T09:00:00Z", "2024-03-01T09:00:00Z")
        }
        assertThrows(IllegalArgumentException::class.java) {
            next("RRULE:", "2024-03-01T09:00:00Z", "2024-03-01T09:00:00Z")
        }
    }

    @Test
    fun `duplicate keys are rejected`() {
        assertThrows(IllegalArgumentException::class.java) {
            next("FREQ=DAILY;FREQ=WEEKLY", "2024-03-01T09:00:00Z", "2024-03-01T09:00:00Z")
        }
        assertThrows(IllegalArgumentException::class.java) {
            next("FREQ=DAILY;INTERVAL=1;INTERVAL=2", "2024-03-01T09:00:00Z", "2024-03-01T09:00:00Z")
        }
        assertThrows(IllegalArgumentException::class.java) {
            next("FREQ=DAILY;COUNT=2;count=3", "2024-03-01T09:00:00Z", "2024-03-01T09:00:00Z")
        }
    }

    @Test
    fun `invalid interval is rejected`() {
        for (bad in listOf("0", "-3", "1.5", "abc", "")) {
            assertThrows("INTERVAL=$bad", IllegalArgumentException::class.java) {
                next("FREQ=DAILY;INTERVAL=$bad", "2024-03-01T09:00:00Z", "2024-03-01T09:00:00Z")
            }
        }
    }

    @Test
    fun `invalid count is rejected`() {
        for (bad in listOf("0", "-1", "two", "")) {
            assertThrows("COUNT=$bad", IllegalArgumentException::class.java) {
                next("FREQ=DAILY;COUNT=$bad", "2024-03-01T09:00:00Z", "2024-03-01T09:00:00Z")
            }
        }
    }

    @Test
    fun `invalid until is rejected`() {
        for (bad in listOf("2024-03-03", "20240303T090000", "20240303T0900Z", "20241332T090000Z", "20240230")) {
            assertThrows("UNTIL=$bad", IllegalArgumentException::class.java) {
                next("FREQ=DAILY;UNTIL=$bad", "2024-03-01T09:00:00Z", "2024-03-01T09:00:00Z")
            }
        }
    }

    @Test
    fun `malformed rule strings are rejected`() {
        for (bad in listOf("FREQ", "FREQ=DAILY;;INTERVAL=2", "=DAILY", "FREQ=DAILY;")) {
            assertThrows(bad, IllegalArgumentException::class.java) {
                next(bad, "2024-03-01T09:00:00Z", "2024-03-01T09:00:00Z")
            }
        }
    }

    private companion object {
        val UTC: ZoneId = ZoneId.of("UTC")
        val NY: ZoneId = ZoneId.of("America/New_York")
    }
}
