package com.phoneai.convo.llm

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class ProtocolCodecTest {
    @Test
    fun opaquePayloadCannotCrossEndpointOrCredentialScope() {
        val source =
            obj(
                """{"status":"completed","output":[{"type":"reasoning","encrypted_content":"private-payload"}]}"""
            )
        val decoded = ProtocolCodec.decode(ApiProtocol.RESPONSES, "m", source, "endpoint-a")
        val assistant = decoded["choices"]!!.jsonArray.first().jsonObject["message"]!!.jsonObject
        val sameEndpoint =
            ProtocolCodec.encode(
                ApiProtocol.RESPONSES,
                "m",
                JsonArray(listOf(assistant)),
                JsonArray(emptyList()),
                100,
                "endpoint-a",
            )
        val otherEndpoint =
            ProtocolCodec.encode(
                ApiProtocol.RESPONSES,
                "m",
                JsonArray(listOf(assistant)),
                JsonArray(emptyList()),
                100,
                "endpoint-b",
            )
        assertTrue(sameEndpoint.toString().contains("private-payload"))
        assertFalse(otherEndpoint.toString().contains("private-payload"))
    }

    private val messages =
        array(
            """[
      {"role":"system","content":"system rules"},
      {"role":"user","content":"question"},
      {"role":"assistant","content":"checking","tool_calls":[{"id":"call-1","type":"function","function":{"name":"lookup","arguments":"{\"query\":\"value\"}"}}]},
      {"role":"tool","tool_call_id":"call-1","content":"answer"}
    ]"""
        )
    private val tools =
        array(
            """[{"type":"function","function":{"name":"lookup","description":"Find data","parameters":{"type":"object","properties":{"query":{"type":"string"}}}}}]"""
        )

    @Test
    fun eachProtocolBuildsItsOwnWireFormat() {
        val chat = ProtocolCodec.encode(ApiProtocol.CHAT_COMPLETIONS, "m", messages, tools, 0)
        assertEquals(messages, chat["messages"])
        assertFalse(chat.containsKey("max_tokens"))

        val responses = ProtocolCodec.encode(ApiProtocol.RESPONSES, "m", messages, tools, 128)
        assertEquals("system rules", responses["instructions"]!!.jsonPrimitive.content)
        assertEquals(
            "call-1",
            responses["input"]!!.jsonArray.last().jsonObject["call_id"]!!.jsonPrimitive.content,
        )
        assertEquals(
            "function",
            responses["tools"]!!.jsonArray.first().jsonObject["type"]!!.jsonPrimitive.content,
        )

        val anthropic = ProtocolCodec.encode(ApiProtocol.ANTHROPIC, "m", messages, tools, 256)
        assertEquals(256, anthropic["max_tokens"]!!.jsonPrimitive.int)
        assertEquals(
            "tool_result",
            anthropic["messages"]!!
                .jsonArray
                .last()
                .jsonObject["content"]!!
                .jsonArray
                .first()
                .jsonObject["type"]!!
                .jsonPrimitive
                .content,
        )

        val gemini = ProtocolCodec.encode(ApiProtocol.GEMINI, "m", messages, tools, 512)
        val result =
            gemini["contents"]!!
                .jsonArray
                .last()
                .jsonObject["parts"]!!
                .jsonArray
                .first()
                .jsonObject["functionResponse"]!!
                .jsonObject
        assertEquals("lookup", result["name"]!!.jsonPrimitive.content)
        assertEquals(
            512,
            gemini["generationConfig"]!!.jsonObject["maxOutputTokens"]!!.jsonPrimitive.int,
        )
    }

    @Test
    fun responsesReplaysEncryptedReasoningAndCallsWithoutDependingOnServerState() {
        val source =
            obj(
                """{"status":"completed","output":[
          {"type":"reasoning","id":"r","encrypted_content":"opaque"},
          {"type":"function_call","call_id":"c","name":"lookup","arguments":"{}"}
        ],"usage":{"input_tokens":12,"output_tokens":4,"input_tokens_details":{"cached_tokens":8}}}"""
            )
        val decoded = ProtocolCodec.decode(ApiProtocol.RESPONSES, "m", source)
        val assistant = decoded["choices"]!!.jsonArray.first().jsonObject["message"]!!.jsonObject
        val replay =
            ProtocolCodec.encode(
                ApiProtocol.RESPONSES,
                "m",
                JsonArray(listOf(assistant)),
                tools,
                100,
            )
        assertEquals(source["output"], replay["input"])
        assertEquals(false, replay["store"]!!.jsonPrimitive.boolean)
        assertEquals(12, decoded["usage"]!!.jsonObject["prompt_tokens"]!!.jsonPrimitive.int)
        val anotherModel =
            ProtocolCodec.encode(
                ApiProtocol.RESPONSES,
                "other",
                JsonArray(listOf(assistant)),
                tools,
                100,
            )
        assertFalse(anotherModel.toString().contains("opaque"))
    }

    @Test
    fun anthropicPreservesSignedThinkingDuringToolContinuation() {
        val source =
            obj(
                """{"stop_reason":"tool_use","content":[
          {"type":"thinking","thinking":"private reasoning","signature":"signed"},
          {"type":"tool_use","id":"c","name":"lookup","input":{}}
        ],"usage":{"input_tokens":10,"output_tokens":3}}"""
            )
        val normalized = ProtocolCodec.decode(ApiProtocol.ANTHROPIC, "m", source)
        val assistant = normalized["choices"]!!.jsonArray.first().jsonObject["message"]!!.jsonObject
        val replay =
            ProtocolCodec.encode(
                ApiProtocol.ANTHROPIC,
                "m",
                JsonArray(listOf(assistant)),
                tools,
                100,
            )
        assertEquals(
            source["content"],
            replay["messages"]!!.jsonArray.first().jsonObject["content"],
        )
        val chat =
            ProtocolCodec.encode(
                ApiProtocol.CHAT_COMPLETIONS,
                "m",
                JsonArray(listOf(assistant)),
                tools,
                0,
            )
        assertFalse(chat.toString().contains("_native"))
        assertFalse(chat.toString().contains("signed"))
    }

    @Test
    fun geminiPreservesThoughtSignatureAndHidesThoughtTextFromReply() {
        val source =
            obj(
                """{"responseId":"r","candidates":[{"finishReason":"STOP","content":{"role":"model","parts":[
          {"text":"hidden","thought":true},
          {"functionCall":{"name":"lookup","args":{}},"thoughtSignature":"signature"}
        ]}}],"usageMetadata":{"promptTokenCount":20,"candidatesTokenCount":5,"cachedContentTokenCount":10}}"""
            )
        val normalized = ProtocolCodec.decode(ApiProtocol.GEMINI, "m", source)
        val assistant = normalized["choices"]!!.jsonArray.first().jsonObject["message"]!!.jsonObject
        assertEquals("", assistant["content"]!!.jsonPrimitive.content)
        val replay =
            ProtocolCodec.encode(ApiProtocol.GEMINI, "m", JsonArray(listOf(assistant)), tools, 100)
        assertEquals(
            source["candidates"]!!.jsonArray.first().jsonObject["content"],
            replay["contents"]!!.jsonArray.first(),
        )
    }

    @Test
    fun imageDataIsConvertedForAllThreeNewProtocols() {
        val input =
            array(
                """[{"role":"user","content":[{"type":"image_url","image_url":{"url":"data:image/png;base64,YWJj"}}]}]"""
            )
        for (protocol in listOf(ApiProtocol.RESPONSES, ApiProtocol.ANTHROPIC, ApiProtocol.GEMINI)) {
            val request = ProtocolCodec.encode(protocol, "m", input, JsonArray(emptyList()), 100)
            assertTrue(request.toString().contains("YWJj"))
            assertFalse(request.toString().contains("image_url\":{\"url"))
        }
    }

    @Test
    fun truncatedResponsesNeverBecomeExecutableToolCalls() {
        assertThrows(IllegalArgumentException::class.java) {
            ProtocolCodec.decode(
                ApiProtocol.RESPONSES,
                "m",
                obj("""{"status":"incomplete","output":[]}"""),
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            ProtocolCodec.decode(
                ApiProtocol.ANTHROPIC,
                "m",
                obj("""{"stop_reason":"max_tokens","content":[]}"""),
            )
        }
    }

    private fun array(value: String) = Json.parseToJsonElement(value).jsonArray

    private fun obj(value: String) = Json.parseToJsonElement(value).jsonObject
}
