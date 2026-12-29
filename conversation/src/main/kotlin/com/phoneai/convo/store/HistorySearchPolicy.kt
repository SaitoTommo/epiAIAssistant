package com.phoneai.convo.store

import java.time.OffsetDateTime
import java.util.Locale

/** Pure policy shared by chat search and background consolidation. */
object HistorySearchPolicy {
    val modes = setOf("hybrid", "keyword", "vector")

    fun parseTime(value: String?): Long? = value?.takeIf { it.isNotBlank() }?.let {
        try { OffsetDateTime.parse(it).toInstant().toEpochMilli() }
        catch (_: Exception) { throw IllegalArgumentException("时间必须是带时区的 ISO 8601，例如 2026-09-23T00:00:00+02:00") }
    }

    fun inRange(time: Long, start: Long?, end: Long?): Boolean =
        (start == null || time >= start) && (end == null || time < end)

    /** Quoted phrases are mandatory. Han bigrams tolerate unsegmented Chinese
     * queries; Latin words use boundaries so 'app' does not match 'apple'. */
    fun keywordScore(query: String, text: String): Double {
        val source = text.lowercase(Locale.ROOT)
        val q = query.lowercase(Locale.ROOT).trim()
        val phrases = Regex("[\"“]([^\"”]+)[\"”]").findAll(q).map { it.groupValues[1] }.toList()
        if (phrases.any { !source.contains(it) }) return 0.0
        val terms = Regex("[\\p{IsHan}]+|[\\p{L}\\p{N}_-]+").findAll(q).flatMap {
            val term = it.value
            if (term.all { c -> Character.UnicodeScript.of(c.code) == Character.UnicodeScript.HAN } && term.length > 2)
                term.windowed(2).asSequence() else sequenceOf(term)
        }.distinct().toList()
        if (terms.isEmpty()) return 0.0
        val matched = terms.count { term ->
            if (term.any { Character.UnicodeScript.of(it.code) == Character.UnicodeScript.HAN }) source.contains(term)
            else Regex("(?<![\\p{L}\\p{N}_])${Regex.escape(term)}(?![\\p{L}\\p{N}_])").containsMatchIn(source)
        }
        if (matched == 0) return 0.0
        return matched.toDouble() / terms.size + (if (source.contains(q)) 1.0 else 0.0) + phrases.size
    }

    fun fusedScore(keywordRank: Int?, vectorRank: Int?): Double =
        (keywordRank?.let { 1.0 / (60 + it) } ?: 0.0) + (vectorRank?.let { 1.0 / (60 + it) } ?: 0.0)
}
