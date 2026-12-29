package com.phoneai.convo.llm

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

@Serializable
enum class ApiProtocol(val label: String, val suffix: String) {
    CHAT_COMPLETIONS("Chat Completions", "/chat/completions"),
    RESPONSES("Responses", "/responses"),
    ANTHROPIC("Anthropic Messages", "/messages"),
    GEMINI("Gemini generateContent", ""),
}

/**
 * Canonical chat history stays compatible with old conversations. Native blocks travel alongside
 * it, scoped to a protocol AND model, and never reach another API.
 */
object ProtocolCodec {
    private val json = Json { ignoreUnknownKeys = true }

    fun url(base: String, protocol: ApiProtocol, model: String): String =
        base.trimEnd('/') +
            if (protocol == ApiProtocol.GEMINI) "/models/$model:generateContent"
            else protocol.suffix

    private data class RequestData(
        val model: String,
        val history: List<JsonElement>,
        val tools: JsonArray,
        val system: String,
        val limit: Int,
        val nativeScope: String,
    )

    fun encode(
        protocol: ApiProtocol,
        model: String,
        messages: JsonArray,
        tools: JsonArray,
        maxTokens: Int,
        nativeScope: String = "",
    ): JsonObject {
        if (protocol == ApiProtocol.CHAT_COMPLETIONS)
            return chatRequest(model, messages, tools, maxTokens)
        val request =
            RequestData(
                model = model,
                history = messages.filter { it.jsonObject.text("role") != "system" },
                tools = tools,
                system =
                    messages
                        .filter { it.jsonObject.text("role") == "system" }
                        .joinToString("\n") { it.jsonObject.text("content") },
                limit = maxTokens.takeIf { it > 0 } ?: 4096,
                nativeScope = nativeScope,
            )
        return when (protocol) {
            ApiProtocol.RESPONSES -> responsesRequest(request)
            ApiProtocol.ANTHROPIC -> anthropicRequest(request)
            ApiProtocol.GEMINI -> geminiRequest(request)
            else -> error("Unsupported protocol")
        }
    }

    private fun chatRequest(model: String, messages: JsonArray, tools: JsonArray, maxTokens: Int) =
        buildJsonObject {
            put("model", model)
            put(
                "messages",
                JsonArray(
                    messages.map {
                        JsonObject(it.jsonObject.filterKeys { key -> key != "_native" })
                    }
                ),
            )
            if (tools.isNotEmpty()) {
                put("tools", tools)
                put("tool_choice", "auto")
            }
            put("temperature", 0.3)
            if (maxTokens > 0) put("max_tokens", maxTokens)
        }

    private fun responsesRequest(request: RequestData): JsonObject =
        with(request) {
            val protocol = ApiProtocol.RESPONSES
            buildJsonObject {
                put("model", model)
                put("store", false)
                put("max_output_tokens", limit)
                put("include", buildJsonArray { add("reasoning.encrypted_content") })
                put("instructions", system)
                put(
                    "input",
                    buildJsonArray {
                        history.forEach { element ->
                            val m = element.jsonObject
                            val native = native(m, protocol, model, nativeScope)
                            if (native != null) native.jsonArray.forEach { add(it) }
                            else if (m.text("role") == "tool")
                                add(
                                    buildJsonObject {
                                        put("type", "function_call_output")
                                        put("call_id", m.text("tool_call_id"))
                                        put("output", m.text("content"))
                                    }
                                )
                            else {
                                if (m["content"] != JsonNull && m["content"] != null)
                                    add(
                                        buildJsonObject {
                                            put("role", m.text("role"))
                                            put(
                                                "content",
                                                parts(m["content"], protocol, m.text("role")),
                                            )
                                        }
                                    )
                                m.calls().forEach { call ->
                                    add(
                                        buildJsonObject {
                                            put("type", "function_call")
                                            put("call_id", call.text("id"))
                                            put("name", call["function"]!!.jsonObject.text("name"))
                                            put(
                                                "arguments",
                                                call["function"]!!.jsonObject.text("arguments"),
                                            )
                                        }
                                    )
                                }
                            }
                        }
                    },
                )
                if (tools.isNotEmpty())
                    put(
                        "tools",
                        JsonArray(
                            tools.map { tool ->
                                buildJsonObject {
                                    put("type", "function")
                                    put("strict", false)
                                    tool.jsonObject["function"]!!.jsonObject.forEach { (k, v) ->
                                        put(k, v)
                                    }
                                }
                            }
                        ),
                    )
            }
        }

    private fun anthropicRequest(request: RequestData): JsonObject =
        with(request) {
            val protocol = ApiProtocol.ANTHROPIC
            buildJsonObject {
                put("model", model)
                put("system", system)
                put("max_tokens", limit)
                put(
                    "messages",
                    mergeRoles(
                        history.map { element ->
                            val m = element.jsonObject
                            buildJsonObject {
                                put(
                                    "role",
                                    if (m.text("role") == "tool") "user" else m.text("role"),
                                )
                                put(
                                    "content",
                                    native(m, protocol, model, nativeScope)
                                        ?: buildJsonArray {
                                            if (m.text("role") == "tool")
                                                add(
                                                    buildJsonObject {
                                                        put("type", "tool_result")
                                                        put("tool_use_id", m.text("tool_call_id"))
                                                        put("content", m.text("content"))
                                                    }
                                                )
                                            else {
                                                parts(m["content"], protocol, m.text("role"))
                                                    .forEach { add(it) }
                                                m.calls().forEach { call ->
                                                    add(
                                                        buildJsonObject {
                                                            val f = call["function"]!!.jsonObject
                                                            put("type", "tool_use")
                                                            put("id", call.text("id"))
                                                            put("name", f.text("name"))
                                                            put(
                                                                "input",
                                                                json.parseToJsonElement(
                                                                    f.text("arguments").ifBlank {
                                                                        "{}"
                                                                    }
                                                                ),
                                                            )
                                                        }
                                                    )
                                                }
                                            }
                                        },
                                )
                            }
                        },
                        "content",
                    ),
                )
                if (tools.isNotEmpty())
                    put(
                        "tools",
                        JsonArray(
                            tools.map { tool ->
                                val f = tool.jsonObject["function"]!!.jsonObject
                                buildJsonObject {
                                    put("name", f.text("name"))
                                    put("description", f.text("description"))
                                    put(
                                        "input_schema",
                                        f["parameters"] ?: buildJsonObject { put("type", "object") },
                                    )
                                }
                            }
                        ),
                    )
            }
        }

    private fun geminiRequest(request: RequestData): JsonObject =
        with(request) {
            val protocol = ApiProtocol.GEMINI
            buildJsonObject {
                put(
                    "systemInstruction",
                    buildJsonObject {
                        put(
                            "parts",
                            buildJsonArray { add(buildJsonObject { put("text", system) }) },
                        )
                    },
                )
                put("generationConfig", buildJsonObject { put("maxOutputTokens", limit) })
                put(
                    "contents",
                    mergeRoles(
                        history.map { element ->
                            val m = element.jsonObject
                            val saved = native(m, protocol, model, nativeScope)
                            if (saved != null) saved.jsonObject
                            else
                                buildJsonObject {
                                    put(
                                        "role",
                                        if (m.text("role") == "assistant") "model" else "user",
                                    )
                                    put(
                                        "parts",
                                        buildJsonArray {
                                            if (m.text("role") == "tool") {
                                                val call =
                                                    history
                                                        .asSequence()
                                                        .flatMap {
                                                            it.jsonObject.calls().asSequence()
                                                        }
                                                        .firstOrNull {
                                                            it.text("id") == m.text("tool_call_id")
                                                        }
                                                add(
                                                    buildJsonObject {
                                                        put(
                                                            "functionResponse",
                                                            buildJsonObject {
                                                                // Gemini may omit call IDs. Our
                                                                // local bookkeeping ID must not
                                                                // become a fabricated wire ID.
                                                                val callId = m.text("tool_call_id")
                                                                if (!callId.startsWith("gemini_"))
                                                                    put("id", callId)
                                                                put(
                                                                    "name",
                                                                    call
                                                                        ?.get("function")
                                                                        ?.jsonObject
                                                                        ?.text("name")
                                                                        ?: error(
                                                                            "Tool call missing from history"
                                                                        ),
                                                                )
                                                                put(
                                                                    "response",
                                                                    buildJsonObject {
                                                                        put(
                                                                            "result",
                                                                            m.text("content"),
                                                                        )
                                                                    },
                                                                )
                                                            },
                                                        )
                                                    }
                                                )
                                            } else {
                                                parts(m["content"], protocol, m.text("role"))
                                                    .forEach { add(it) }
                                                m.calls().forEach { call ->
                                                    add(
                                                        buildJsonObject {
                                                            put(
                                                                "functionCall",
                                                                buildJsonObject {
                                                                    val f =
                                                                        call["function"]!!
                                                                            .jsonObject
                                                                    put("id", call.text("id"))
                                                                    put("name", f.text("name"))
                                                                    put(
                                                                        "args",
                                                                        json.parseToJsonElement(
                                                                            f.text("arguments")
                                                                                .ifBlank { "{}" }
                                                                        ),
                                                                    )
                                                                },
                                                            )
                                                        }
                                                    )
                                                }
                                            }
                                        },
                                    )
                                }
                        },
                        "parts",
                    ),
                )
                if (tools.isNotEmpty())
                    put(
                        "tools",
                        buildJsonArray {
                            add(
                                buildJsonObject {
                                    put(
                                        "functionDeclarations",
                                        JsonArray(
                                            tools.map { tool ->
                                                val f = tool.jsonObject["function"]!!.jsonObject
                                                buildJsonObject {
                                                    put("name", f.text("name"))
                                                    put("description", f.text("description"))
                                                    put(
                                                        "parameters",
                                                        f["parameters"]
                                                            ?: buildJsonObject {
                                                                put("type", "object")
                                                            },
                                                    )
                                                }
                                            }
                                        ),
                                    )
                                }
                            )
                        },
                    )
            }
        }

    private fun mergeRoles(messages: List<JsonObject>, field: String): JsonArray {
        val result = mutableListOf<JsonObject>()
        for (m in messages) {
            if (result.lastOrNull()?.text("role") == m.text("role")) {
                val previous = result.removeAt(result.lastIndex)
                result.add(
                    JsonObject(
                        previous +
                            (field to JsonArray(previous[field]!!.jsonArray + m[field]!!.jsonArray))
                    )
                )
            } else result.add(m)
        }
        return JsonArray(result)
    }

    private fun parts(content: JsonElement?, protocol: ApiProtocol, role: String): JsonArray =
        buildJsonArray {
            val blocks =
                when (content) {
                    null,
                    JsonNull -> emptyList()
                    is JsonArray -> content.toList()
                    else ->
                        listOf(
                            buildJsonObject {
                                put("type", "text")
                                put("text", content.jsonPrimitive.content)
                            }
                        )
                }
            blocks.forEach { block ->
                val b = block.jsonObject
                if (b.text("type") == "image_url") {
                    val url = b["image_url"]!!.jsonObject.text("url")
                    when (protocol) {
                        ApiProtocol.RESPONSES ->
                            add(
                                buildJsonObject {
                                    put("type", "input_image")
                                    put("image_url", url)
                                }
                            )
                        ApiProtocol.ANTHROPIC ->
                            add(
                                buildJsonObject {
                                    put("type", "image")
                                    put("source", imageSource(url, anthropic = true))
                                }
                            )
                        ApiProtocol.GEMINI ->
                            add(
                                buildJsonObject {
                                    put("inlineData", imageSource(url, anthropic = false))
                                }
                            )
                        else -> error("Unsupported image")
                    }
                } else if (b.text("text").isNotBlank())
                    add(
                        buildJsonObject {
                            if (protocol != ApiProtocol.GEMINI)
                                put(
                                    "type",
                                    if (protocol == ApiProtocol.RESPONSES) {
                                        if (role == "assistant") "output_text" else "input_text"
                                    } else "text",
                                )
                            put("text", b.text("text"))
                        }
                    )
            }
        }

    private fun imageSource(url: String, anthropic: Boolean): JsonObject = buildJsonObject {
        if (url.startsWith("data:")) {
            require(url.contains(";base64,")) { "Image must use base64 encoding" }
            if (anthropic) put("type", "base64")
            put(
                if (anthropic) "media_type" else "mimeType",
                url.substringAfter("data:").substringBefore(';'),
            )
            put("data", url.substringAfter(";base64,"))
        } else {
            require(anthropic) { "Gemini image input requires embedded image data" }
            put("type", "url")
            put("url", url)
        }
    }

    /** Normalize only at the boundary. The native payload remains available for replay. */
    fun decode(
        protocol: ApiProtocol,
        model: String,
        root: JsonObject,
        nativeScope: String = "",
    ): JsonObject {
        if (protocol == ApiProtocol.CHAT_COMPLETIONS) return root
        val texts = mutableListOf<String>()
        val calls = mutableListOf<JsonObject>()
        fun call(id: String, name: String, args: JsonElement) {
            calls.add(
                buildJsonObject {
                    put("id", id)
                    put("type", "function")
                    put(
                        "function",
                        buildJsonObject {
                            put("name", name)
                            put(
                                "arguments",
                                if (args is JsonPrimitive && args.isString) args.content
                                else args.toString(),
                            )
                        },
                    )
                }
            )
        }
        val saved: JsonElement =
            when (protocol) {
                ApiProtocol.RESPONSES -> {
                    require(root.text("status") == "completed") {
                        "Responses did not complete: ${root.text("status")}"
                    }
                    (root["output"] as? JsonArray ?: error("Missing Responses output")).also {
                        output ->
                        output.forEach { e ->
                            val o = e.jsonObject
                            if (o.text("type") == "function_call")
                                call(
                                    o.text("call_id"),
                                    o.text("name"),
                                    o["arguments"] ?: JsonPrimitive("{}"),
                                )
                            if (o.text("type") == "message")
                                (o["content"] as? JsonArray)?.forEach { p ->
                                    val v = p.jsonObject
                                    if (v.text("type") == "output_text") texts.add(v.text("text"))
                                    if (v.text("type") == "refusal") texts.add(v.text("refusal"))
                                }
                        }
                    }
                }
                ApiProtocol.ANTHROPIC -> {
                    require(root.text("stop_reason") !in setOf("max_tokens", "pause_turn")) {
                        "Anthropic response was incomplete"
                    }
                    (root["content"] as? JsonArray ?: error("Missing Anthropic content")).also {
                        blocks ->
                        blocks.forEach { e ->
                            val b = e.jsonObject
                            if (b.text("type") == "text") texts.add(b.text("text"))
                            if (b.text("type") == "tool_use")
                                call(b.text("id"), b.text("name"), b["input"] ?: buildJsonObject {})
                        }
                    }
                }
                ApiProtocol.GEMINI -> {
                    val responseId =
                        root.text("responseId").ifBlank { java.util.UUID.randomUUID().toString() }
                    val candidate =
                        root["candidates"]?.jsonArray?.firstOrNull()?.jsonObject
                            ?: error("Gemini returned no candidate")
                    require(candidate.text("finishReason") in setOf("STOP", "")) {
                        "Gemini response did not complete: ${candidate.text("finishReason")}"
                    }
                    (candidate["content"] ?: error("Missing Gemini content")).also { c ->
                        c.jsonObject["parts"]!!.jsonArray.forEachIndexed { index, e ->
                            val b = e.jsonObject
                            if (
                                b["thought"]?.jsonPrimitive?.booleanOrNull != true &&
                                    b["text"] != null
                            )
                                texts.add(b.text("text"))
                            b["functionCall"]?.jsonObject?.let { f ->
                                call(
                                    f.text("id").ifBlank { "gemini_${responseId}_$index" },
                                    f.text("name"),
                                    f["args"] ?: buildJsonObject {},
                                )
                            }
                        }
                    }
                }
                else -> error("Unsupported protocol")
            }
        val usage =
            root["usage"] as? JsonObject
                ?: root["usageMetadata"] as? JsonObject
                ?: buildJsonObject {}
        return buildJsonObject {
            put(
                "choices",
                buildJsonArray {
                    add(
                        buildJsonObject {
                            put("finish_reason", if (calls.isEmpty()) "stop" else "tool_calls")
                            put(
                                "message",
                                buildJsonObject {
                                    put("role", "assistant")
                                    put("content", texts.joinToString("\n"))
                                    if (calls.isNotEmpty()) put("tool_calls", JsonArray(calls))
                                    put(
                                        "_native",
                                        buildJsonObject {
                                            put("protocol", protocol.name)
                                            put("model", model)
                                            put("scope", nativeScope)
                                            put("payload", saved)
                                        },
                                    )
                                },
                            )
                        }
                    )
                },
            )
            put(
                "usage",
                buildJsonObject {
                    val input = usage["input_tokens"] ?: usage["promptTokenCount"]
                    val output = usage["output_tokens"] ?: usage["candidatesTokenCount"]
                    if (input != null) put("prompt_tokens", input)
                    if (output != null) put("completion_tokens", output)
                    val cached =
                        usage["input_tokens_details"]?.jsonObject?.get("cached_tokens")
                            ?: usage["cache_read_input_tokens"]
                            ?: usage["cachedContentTokenCount"]
                    if (cached != null)
                        put(
                            "prompt_tokens_details",
                            buildJsonObject { put("cached_tokens", cached) },
                        )
                },
            )
        }
    }

    private fun native(
        message: JsonObject,
        protocol: ApiProtocol,
        model: String,
        scope: String,
    ): JsonElement? {
        val saved = message["_native"] as? JsonObject ?: return null
        if (
            saved.text("protocol") != protocol.name ||
                saved.text("model") != model ||
                saved.text("scope") != scope
        )
            return null
        return saved["payload"]
    }

    private fun JsonObject.calls() =
        (get("tool_calls") as? JsonArray)?.map { it.jsonObject }.orEmpty()

    private fun JsonObject.text(key: String) = (get(key) as? JsonPrimitive)?.contentOrNull.orEmpty()
}
