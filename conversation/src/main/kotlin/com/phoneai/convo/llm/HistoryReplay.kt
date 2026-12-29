package com.phoneai.convo.llm

import kotlinx.serialization.json.*

/**
 * Replay a complete assistant/tool bundle, including interrupted calls. Native signatures belong to
 * the whole assistant response, so splitting that response into one assistant message per completed
 * tool would corrupt signed history.
 */
object HistoryReplay {
    data class ToolResult(val callId: String, val content: String)

    fun bundle(rawAssistant: String, results: List<ToolResult>): List<JsonObject> {
        val assistant = Json.parseToJsonElement(rawAssistant).jsonObject
        val calls = assistant["tool_calls"] as? JsonArray ?: return listOf(assistant)
        val saved = results.associateBy { it.callId }
        return listOf(assistant) +
            calls.map { call ->
                val id = call.jsonObject["id"]!!.jsonPrimitive.content
                buildJsonObject {
                    put("role", "tool")
                    put("tool_call_id", id)
                    put(
                        "content",
                        saved[id]?.content?.takeIf { it.isNotBlank() }
                            ?: "This tool's execution or result was interrupted. Its outcome is unknown. Do not assume success or automatically repeat side effects.",
                    )
                }
            }
    }
}
