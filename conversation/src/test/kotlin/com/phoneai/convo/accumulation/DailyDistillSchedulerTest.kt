package com.phoneai.convo.accumulation

import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class DailyDistillSchedulerTest {
    private val zone: ZoneId = ZoneId.of("Asia/Shanghai")

    private fun at(y: Int, mo: Int, d: Int, h: Int, mi: Int = 0, s: Int = 0) =
        LocalDate.of(y, mo, d).atTime(h, mi, s).atZone(zone).toInstant().toEpochMilli()

    @Test fun futureTimeTodayWins() {
        val now = at(2026, 3, 5, 10, 0)
        assertEquals(at(2026, 3, 5, 21, 0), DailyDistillScheduler.computeNextTrigger("21:00", now, zone))
    }

    @Test fun passedSlotMovesToTomorrowAndMissedDaysRollIntoTheCursor() {
        // No same-day catch-up: the next occurrence handles it; the run reads
        // everything after the cursor, so skipped days' rounds are distilled
        // by the later run (covered by DistillInputBuilder window tests).
        val now = at(2026, 3, 5, 23, 30)
        assertEquals(at(2026, 3, 6, 21, 0), DailyDistillScheduler.computeNextTrigger("21:00", now, zone))
    }

    @Test fun exactBoundaryInFutureStillCountsAsToday() {
        val now = at(2026, 3, 5, 20, 59, 59)
        assertEquals(at(2026, 3, 5, 21, 0), DailyDistillScheduler.computeNextTrigger("21:00", now, zone))
    }

    @Test fun midnightSlotTomorrowWhenPassedEarly() {
        val now = at(2026, 3, 5, 1, 0)
        assertEquals(at(2026, 3, 6, 0, 55), DailyDistillScheduler.computeNextTrigger("00:55", now, zone))
    }

    @Test fun retryPolicyConstantsMatchProductDecision() {
        assertEquals(10 * 60 * 1000L, DailyDistillScheduler.RETRY_DELAY_MS)
        assertEquals(3, DailyDistillScheduler.MAX_CONSECUTIVE_FAILURES)
    }
}
