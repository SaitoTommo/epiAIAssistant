package com.phoneai.convo.accumulation

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class AccumulationModelsTest {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    @Test fun runRoundTripsThroughJsonAndUnknownFieldsAreTolerated() {
        val run = DistillRun(
            id = "r1", date = "2026-09-19", startedAt = 1L, finishedAt = 2L,
            status = DistillRunStatus.COMPLETED, modelProfileName = "本地小模型", modelUsed = "qwen3.5-9b",
            roundsInput = 3, llmCalls = 2, promptTokens = 5000, completionTokens = 300,
            conversationId = "20260919_210000", summary = "记忆+1",
            actions = listOf(
                DistillAction("a1", DistillActionType.MEMORY_ADD, "新增记忆", memoryId = "m1", after = "用户叫 June ho"),
                DistillAction("a2", DistillActionType.MEMORY_DELETE, "删除记忆", memoryId = "m2", before = "旧条目", undone = true, undoNote = "已恢复为新条目"),
            ),
        )
        val encoded = json.encodeToString(run)
        val decoded = json.decodeFromString<DistillRun>(encoded)
        assertEquals(run, decoded)
        // Forward compatibility: a future field must not break old readers.
        val withExtra = encoded.removeSuffix("}") + ",\"futureField\":42}"
        assertEquals(run, json.decodeFromString<DistillRun>(withExtra))
    }
}
