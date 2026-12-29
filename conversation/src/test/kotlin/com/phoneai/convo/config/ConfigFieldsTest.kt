package com.phoneai.convo.config

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class ConfigFieldsTest {
    @Test
    fun configurationRejectsWrongTypesAndOutOfRangeValues() {
        assertThrows(IllegalArgumentException::class.java) {
            ConfigFields.byName.getValue("maxToolIterations").decode(JsonPrimitive(0))
        }
        assertThrows(IllegalArgumentException::class.java) {
            ConfigFields.byName.getValue("shortTermMemoryMinSimilarity").decode(JsonPrimitive(1.1))
        }
        assertThrows(IllegalArgumentException::class.java) {
            ConfigFields.byName.getValue("apiProtocol").decode(JsonPrimitive("AUTO"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            ConfigFields.byName.getValue("accumulationTime").decode(JsonPrimitive("25:00"))
        }
        assertEquals(
            "RESPONSES",
            ConfigFields.byName.getValue("apiProtocol").decode(JsonPrimitive("RESPONSES")),
        )
    }

    @Test
    fun internalCursorsAreNeverWritableFields() {
        assertFalse(ConfigFields.byName.containsKey("accumulationLastProcessedThroughMillis"))
        assertFalse(ConfigFields.byName.containsKey("floatingBallPeeked"))
        assertFalse(ConfigFields.isUserPreference("accumulation_next_at"))
        assertFalse(ConfigFields.isUserPreference("accumulation_last_processed_through"))
        assertFalse(ConfigFields.isUserPreference("__tested_profile"))
        assertTrue(ConfigFields.isUserPreference("api_protocol"))
    }

    @Test
    fun nestedCredentialsAreRedactedBeforeToolResults() {
        val input =
            Json.parseToJsonElement(
                """{"apiKey":"secret1","oauth":{"clientSecret":"secret2"},"headers":{"X-Token":"secret3"},"url":"https://example.test"}"""
            )
        val output = ConfigFields.redact(input).toString()
        assertFalse(output.contains("secret"))
        assertTrue(output.contains("https://example.test"))
        assertTrue(output.contains("configured"))
    }
}
