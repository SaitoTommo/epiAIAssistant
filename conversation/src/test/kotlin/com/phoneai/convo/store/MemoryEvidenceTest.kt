package com.phoneai.convo.store

import kotlinx.serialization.json.Json
import kotlinx.serialization.encodeToString
import org.junit.Assert.*
import org.junit.Test

class MemoryEvidenceTest {
    @Test fun legacyEntriesLoadWithoutLosingContent() {
        val entry = Json.decodeFromString<MemoryEntry>("""{"id":"old","content":"喜欢中文","createdAt":"2026-01-01","updatedAt":"2026-01-01"}""")
        assertEquals("喜欢中文", entry.content)
        assertEquals("active", entry.metadata.status)
        assertTrue(entry.metadata.evidence.isEmpty())
    }
    @Test fun evidenceAndInferenceSurviveSerialization() {
        val m = MemoryMetadata("profile", "inferred", "active", "profile.residence", "多次日常采购，尚未明确确认",
            listOf(MemoryEvidence("c:t", "c", "t", 100, "在荷兰买菜")), 100)
        m.validate()
        assertEquals(m, Json.decodeFromString<MemoryMetadata>(Json.encodeToString(m)))
        assertTrue(m.label().contains("待核实"))
    }
    @Test(expected = IllegalArgumentException::class) fun invalidCategoryIsRejected() {
        MemoryMetadata(category = "unknown").validate()
    }
}
