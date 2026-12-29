package com.phoneai.convo.llm

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class HistoryReplayTest {
    @Test
    fun interruptedParallelToolBundleRetainsNativeSignatureAndClosesEveryCall() {
        val raw =
            """{"role":"assistant","content":"Checking","tool_calls":[
          {"id":"a","function":{"name":"one","arguments":"{}"}},
          {"id":"b","function":{"name":"two","arguments":"{}"}}
        ],"_native":{"protocol":"ANTHROPIC","model":"m","payload":[{"signature":"signed"}]}}"""
        val replay = HistoryReplay.bundle(raw, listOf(HistoryReplay.ToolResult("a", "completed")))
        assertEquals(3, replay.size)
        assertEquals(Json.parseToJsonElement(raw), replay.first())
        assertEquals("completed", replay[1]["content"]!!.jsonPrimitive.content)
        assertEquals("b", replay[2]["tool_call_id"]!!.jsonPrimitive.content)
        assertTrue(replay[2]["content"]!!.jsonPrimitive.content.contains("outcome is unknown"))
    }

    @Test
    fun normalAssistantReplyDoesNotCreateSyntheticToolMessages() {
        val replay =
            HistoryReplay.bundle("""{"role":"assistant","content":"answer"}""", emptyList())
        assertEquals(1, replay.size)
    }
}
