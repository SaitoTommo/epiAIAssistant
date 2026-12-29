package com.phoneai.convo.llm

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Test

class ModelProfileTest {
    @Test fun preservesMultipleLlmAndEmbeddingConfigurations() {
        val profiles = listOf(
            ModelProfile(name = "LLM A", baseUrl = "https://example.test/v1", model = "chat-a", apiKey = "test-key-a", maxToolIterations = 9),
            ModelProfile(name = "LLM B", baseUrl = "https://example.test/other", model = "chat-b", apiKey = "test-key-b"),
            ModelProfile(name = "云端向量", baseUrl = "https://example.test/embed", model = "embedding-a", apiKey = "test-embedding", provider = "cloud"),
            ModelProfile(name = "本地向量", baseUrl = "", model = "", apiKey = "", provider = "local"),
        )
        assertEquals(profiles, Json.decodeFromString<List<ModelProfile>>(Json.encodeToString(profiles)))
    }
}
