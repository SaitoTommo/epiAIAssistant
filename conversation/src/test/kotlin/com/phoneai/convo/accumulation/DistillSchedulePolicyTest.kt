package com.phoneai.convo.accumulation

import java.time.OffsetDateTime
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class DistillSchedulePolicyTest {
    private fun at(s: String) = OffsetDateTime.parse(s).toInstant().toEpochMilli()
    @Test fun weeklyMovesToNextSelectedDay() {
        assertEquals(at("2026-09-27T21:00:00+02:00"), DistillSchedulePolicy.next("21:00",
            at("2026-09-23T12:00:00+02:00"), ZoneId.of("Europe/Amsterdam"), 7))
    }
    @Test fun exactSlotDoesNotRunTwiceAndDstRetainsWallTime() {
        assertEquals(at("2026-10-25T21:00:00+01:00"), DistillSchedulePolicy.next("21:00",
            at("2026-10-24T21:00:00+02:00"), ZoneId.of("Europe/Amsterdam")))
    }
}
