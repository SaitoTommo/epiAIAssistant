package com.phoneai.convo.store

import org.junit.Assert.*
import org.junit.Test

class HistorySearchPolicyTest {
    @Test fun timeRangeIsOffsetAwareAndHalfOpen() {
        val start = HistorySearchPolicy.parseTime("2026-09-23T00:00:00+02:00")!!
        assertEquals(HistorySearchPolicy.parseTime("2026-09-22T22:00:00Z"), start)
        assertTrue(HistorySearchPolicy.inRange(start, start, start + 1))
        assertFalse(HistorySearchPolicy.inRange(start + 1, start, start + 1))
    }
    @Test(expected = IllegalArgumentException::class) fun localTimeWithoutOffsetIsRejected() {
        HistorySearchPolicy.parseTime("2026-09-23T00:00:00")
    }
    @Test fun chineseWordsAndLatinBoundaries() {
        assertTrue(HistorySearchPolicy.keywordScore("荷兰买菜", "我在荷兰超市买菜") > 0)
        assertEquals(0.0, HistorySearchPolicy.keywordScore("app", "apple"), 0.0)
        assertTrue(HistorySearchPolicy.keywordScore("JUMBO", "去 Jumbo 买菜") > 0)
        assertEquals(0.0, HistorySearchPolicy.keywordScore("\"Albert Heijn\" 买菜", "Albert 去买菜"), 0.0)
    }
    @Test fun independentRanksFuseWithoutMixingScoreScales() {
        assertTrue(HistorySearchPolicy.fusedScore(2, 2) > HistorySearchPolicy.fusedScore(null, 1))
        assertTrue(HistorySearchPolicy.fusedScore(1, null) > 0)
    }
}
