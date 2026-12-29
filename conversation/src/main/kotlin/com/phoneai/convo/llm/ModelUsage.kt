package com.phoneai.convo.llm

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

internal data class ModelUsage(val input: Long?, val output: Long?, val total: Long?, val cached: Long?) {
    companion object {
        fun parse(response: JsonObject, embedding: Boolean = false): ModelUsage {
            val usage = response["usage"] as? JsonObject
            val input = usage.count("prompt_tokens") ?: usage.count("input_tokens")
            val output = if (embedding) 0L else usage.count("completion_tokens") ?: usage.count("output_tokens")
            val total = usage.count("total_tokens") ?: if (input != null && output != null) input + output else null
            val details = (usage?.get("prompt_tokens_details") ?: usage?.get("input_tokens_details")) as? JsonObject
            val cached = details.count("cached_tokens")?.takeIf { input != null && it <= input }
            return ModelUsage(input, output, total, cached)
        }
    }
}

private fun JsonObject?.count(key: String): Long? =
    (this?.get(key) as? JsonPrimitive)?.longOrNull?.takeIf { it >= 0 }

/** Separate field coverage keeps missing provider usage from looking like zero usage. */
internal class UsageTotals(private val values: Map<String, Long> = emptyMap()) {
    operator fun get(key: String): Long = values[key] ?: 0L
    val cacheRate: Double?
        get() = if (this["cacheInput"] > 0) this["cached"].toDouble() / this["cacheInput"] else null

    operator fun plus(other: UsageTotals): UsageTotals = UsageTotals(
        (values.keys + other.values.keys).associateWith { this[it] + other[it] },
    )

    fun add(usage: ModelUsage): UsageTotals {
        val next = values.toMutableMap()
        fun add(key: String, value: Long) { next[key] = (next[key] ?: 0L) + value }
        add("responses", 1)
        listOf("input" to usage.input, "output" to usage.output, "total" to usage.total).forEach { (key, value) ->
            if (value != null) { add(key, value); add("${key}Known", 1) }
        }
        if (usage.cached != null && usage.input != null) {
            add("cached", usage.cached)
            add("cacheInput", usage.input)
            add("cacheKnown", 1)
        }
        return UsageTotals(next)
    }

    fun toJson(): JsonObject = buildJsonObject { values.forEach { (key, value) -> put(key, value) } }

    companion object {
        fun fromJson(json: JsonObject): UsageTotals = UsageTotals(
            json.mapNotNull { (key, _) -> json.count(key)?.let { key to it } }.toMap(),
        )
    }
}

internal enum class UsagePeriod(val label: String) {
    TODAY("今天"), WEEK("本周"), MONTH("每月");

    fun start(today: LocalDate): LocalDate = when (this) {
        TODAY -> today
        WEEK -> today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        MONTH -> today.withDayOfMonth(1)
    }
}
