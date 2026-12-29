package com.phoneai.convo.accumulation

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class DistillToolContractTest {
    @Test fun recentReviewCannotMutateProfileOrSkills() {
        val names = DistillPrompt.tools(true).map { it.jsonObject["function"]!!.jsonObject["name"]!!.jsonPrimitive.content }.toSet()
        assertEquals(setOf("search_conversation_history", "read_evidence", "set_recent_summary"), names)
    }
    @Test fun memoryWritesRequireProvenanceAndClassification() {
        val fn = DistillPrompt.tools().map { it.jsonObject["function"]!!.jsonObject }.first { it["name"]!!.jsonPrimitive.content == "add_memory" }
        val required = fn["parameters"]!!.jsonObject["required"]!!.jsonArray.map { it.jsonPrimitive.content }
        assertTrue(required.containsAll(listOf("evidence_ids", "category", "certainty", "status", "claim_key", "reason")))
    }
    @Test fun mutationReceiptsUseStableTargetsAndCanonicalKeyOrder() {
        val a = buildJsonObject { put("memory_index", 0); put("content", "喜欢中文") }
        val b = buildJsonObject { put("content", "喜欢中文"); put("memory_index", 4) }
        assertEquals(DistillMutationJournal.key("batch", "update", a, "id"), DistillMutationJournal.key("batch", "update", b, "id"))
        assertNotEquals(DistillMutationJournal.key("batch", "update", a, "id"), DistillMutationJournal.key("batch", "update", a, "other"))
    }
}
