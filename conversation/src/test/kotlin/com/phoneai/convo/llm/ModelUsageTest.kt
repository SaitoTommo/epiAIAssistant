package com.phoneai.convo.llm

import java.time.LocalDate
import java.time.YearMonth
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test

class ModelUsageTest {
    private fun parse(json: String, embedding: Boolean = false) =
        ModelUsage.parse(Json.parseToJsonElement(json).jsonObject, embedding)

    @Test fun cachedInputIsASubsetNotExtraTokens() {
        val usage = parse("""{"usage":{"prompt_tokens":1000,"completion_tokens":100,"total_tokens":1100,"prompt_tokens_details":{"cached_tokens":800}}}""")
        val totals = UsageTotals().add(usage)
        assertEquals(1100L, totals["total"])
        assertEquals(800L, totals["cached"])
        assertEquals(0.8, totals.cacheRate!!, 0.00001)
    }

    @Test fun missingFieldsRemainUnknownAndDoNotDistortCacheRate() {
        val totals = UsageTotals()
            .add(parse("""{"usage":{"prompt_tokens":100,"completion_tokens":10,"prompt_tokens_details":{"cached_tokens":50}}}"""))
            .add(parse("""{"usage":{"prompt_tokens":900,"completion_tokens":90}}"""))
            .add(parse("""{}"""))
        assertEquals(3L, totals["responses"])
        assertEquals(2L, totals["totalKnown"])
        assertEquals(1L, totals["cacheKnown"])
        assertEquals(0.5, totals.cacheRate!!, 0.00001)
        assertNull(UsageTotals().add(parse("""{}""")).cacheRate)
    }

    @Test fun periodAggregationWeightsTokensInsteadOfAveragingPercentages() {
        val first = UsageTotals().add(ModelUsage(100, 10, 110, 100))
        val next = UsageTotals().add(ModelUsage(900, 90, 990, 0))
        val merged = UsageTotals.fromJson((first + next).toJson())
        assertEquals(1100L, merged["total"])
        assertEquals(0.1, merged.cacheRate!!, 0.00001)
    }

    @Test fun handlesEmbeddingAndInvalidProviderCounts() {
        val embedding = parse("""{"usage":{"prompt_tokens":42,"total_tokens":42}}""", true)
        assertEquals(42L, embedding.input)
        assertEquals(0L, embedding.output)
        assertNull(embedding.cached)
        val invalid = parse("""{"usage":{"prompt_tokens":10,"completion_tokens":-1,"prompt_tokens_details":{"cached_tokens":11}}}""")
        assertNull(invalid.output)
        assertNull(invalid.cached)
        assertNull(invalid.total)
    }

    @Test fun alternateTokenNamesAndLongCountersAreSupported() {
        val usage = parse("""{"usage":{"input_tokens":3000000000,"output_tokens":2,"input_tokens_details":{"cached_tokens":0}}}""")
        assertEquals(3000000002L, usage.total)
        assertEquals(0.0, UsageTotals().add(usage).cacheRate!!, 0.00001)
    }

    @Test fun calendarPeriodsCoverCrossYearWeeksAndHistoricalLeapMonths() {
        val newYear = LocalDate.of(2027, 1, 1)
        assertEquals(LocalDate.of(2026, 12, 28), UsagePeriod.WEEK.start(newYear))
        assertEquals(newYear, UsagePeriod.TODAY.start(newYear))
        val leapMonthEnd = YearMonth.of(2024, 2).atEndOfMonth()
        assertEquals(LocalDate.of(2024, 2, 29), leapMonthEnd)
        assertEquals(LocalDate.of(2024, 2, 1), UsagePeriod.MONTH.start(leapMonthEnd))
    }
}
