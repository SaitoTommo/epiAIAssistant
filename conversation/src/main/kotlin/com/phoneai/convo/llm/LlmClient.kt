package com.phoneai.convo.llm

import android.content.Context
import android.util.Log
import com.phoneai.base.BaseEventLog
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response as OkHttpResponse

/**
 * Cancellable HTTP boundary shared by the four wire protocols. Each instance captures one immutable
 * endpoint/plugin snapshot; conversation identity is supplied per call so simultaneous
 * conversations cannot share session headers.
 */
class LlmClient(
    private val baseUrl: String,
    private val apiKey: String,
    private val model: String,
    context: Context? = null,
    private val protocol: ApiProtocol = ApiProtocol.CHAT_COMPLETIONS,
    private val compatibilityPluginId: String = "",
    private val maxOutputTokens: Int = 0,
    private val pluginSnapshot: com.phoneai.convo.config.CompatibilityPlugin? = null,
) {
    private val usageContext = context?.applicationContext
    private val config = usageContext?.let { com.phoneai.convo.config.ConfigurationService(it) }
    private val installationId = config?.installationId() ?: java.util.UUID.randomUUID().toString()
    private val plugin =
        pluginSnapshot
            ?: compatibilityPluginId
                .takeIf { it.isNotBlank() }
                ?.let { config?.plugin(it) ?: error("Plugin requires an application context") }
    // Opaque replay payloads must not cross endpoints or credential identities.
    private val nativeScope =
        java.security.MessageDigest.getInstance("SHA-256")
            .digest("$baseUrl|$apiKey|$protocol".toByteArray())
            .joinToString("") { "%02x".format(it) }
    private val http =
        OkHttpClient.Builder()
            // Do not forward API keys or plugin headers through redirects.
            .followRedirects(false)
            .followSslRedirects(false)
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(180, TimeUnit.SECONDS)
            .build()

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    data class ToolCall(val id: String, val name: String, val arguments: String)

    data class Response(
        val rawMessage: JsonObject,
        val content: String?,
        val toolCalls: List<ToolCall>,
        val promptTokens: Int?,
        val completionTokens: Int?,
    )

    suspend fun chat(
        messages: JsonArray,
        tools: JsonArray,
        conversationId: String = "connection-check",
    ): Response =
        withContext(Dispatchers.IO) {
            val startTime = System.currentTimeMillis()
            val body =
                ProtocolCodec.encode(protocol, model, messages, tools, maxOutputTokens, nativeScope)
                    .toString()
            val url = ProtocolCodec.url(baseUrl, protocol, model)
            Log.i(
                TAG,
                "LlmClient.chat: → POST $url model=$model msgs=${messages.size} tools=${tools.size} bodyBytes=${body.length}",
            )
            BaseEventLog.add("LLM 请求发送：model=$model messages=${messages.size} tools=${tools.size}")

            val req =
                Request.Builder()
                    .url(url)
                    .post(body.toRequestBody("application/json".toMediaType()))
                    .apply {
                        requestHeaders(url, conversationId).forEach { (name, value) ->
                            header(name, value)
                        }
                    }
                    .build()

            val respBody =
                executeCancellable(req).use { resp ->
                    val text = resp.body?.string().orEmpty()
                    val elapsed = System.currentTimeMillis() - startTime
                    if (!resp.isSuccessful) {
                        Log.e(TAG, "LlmClient.chat: ← FAIL HTTP ${resp.code} in ${elapsed}ms")
                        throw LlmHttpException.from(resp.code, text)
                    }
                    Log.i(
                        TAG,
                        "LlmClient.chat: ← HTTP ${resp.code} in ${elapsed}ms, body=${text.length} chars",
                    )
                    text
                }

            val root =
                ProtocolCodec.decode(
                    protocol,
                    model,
                    json.parseToJsonElement(respBody).jsonObject,
                    nativeScope,
                )
            usageContext?.let { ModelUsageStore.record(it, root) }
            val usage = root["usage"]?.jsonObject
            val promptTokens = usage?.get("prompt_tokens")?.jsonPrimitive?.contentOrNull ?: "?"
            val completionTokens =
                usage?.get("completion_tokens")?.jsonPrimitive?.contentOrNull ?: "?"
            Log.i(TAG, "LlmClient.chat: tokens prompt=$promptTokens completion=$completionTokens")

            val choices =
                root["choices"] as? JsonArray
                    ?: throw IllegalStateException(
                        "Malformed LLM response: missing choices array (${respBody.take(300)})"
                    )
            val firstChoice =
                choices.firstOrNull() as? JsonObject
                    ?: throw IllegalStateException(
                        "Malformed LLM response: empty choices array (${respBody.take(300)})"
                    )
            val msg =
                firstChoice["message"] as? JsonObject
                    ?: throw IllegalStateException(
                        "Malformed LLM response: missing choices[0].message (${respBody.take(300)})"
                    )
            val content = msg["content"]?.jsonPrimitive?.contentOrNull
            val finishReason = firstChoice["finish_reason"]?.jsonPrimitive?.contentOrNull ?: "?"
            Log.i(
                TAG,
                "LlmClient.chat: finish_reason=$finishReason content='${(content ?: "").take(200)}'",
            )

            val rawToolCalls = msg["tool_calls"] as? JsonArray
            BaseEventLog.add(
                "LLM 响应截获：finish_reason=$finishReason raw_tool_calls=${rawToolCalls?.size ?: 0}"
            )
            val toolCalls =
                rawToolCalls?.mapIndexedNotNull { index, tc -> parseToolCall(tc, index) }
                    ?: emptyList()
            if (rawToolCalls != null && rawToolCalls.size != toolCalls.size) {
                val message = "工具调用解析不完整：收到 ${rawToolCalls.size} 个，成功解析 ${toolCalls.size} 个"
                Log.w(TAG, "LlmClient.chat: $message")
                BaseEventLog.add(message)
            }
            if (toolCalls.isNotEmpty()) {
                Log.i(
                    TAG,
                    "LlmClient.chat: ${toolCalls.size} tool_calls parsed: ${toolCalls.joinToString { it.name }}",
                )
                BaseEventLog.add(
                    "工具调用已截获：${toolCalls.joinToString { "${it.name}(id=${it.id.take(40)})" }}"
                )
            } else if (finishReason == "tool_calls" || finishReason == "function_call") {
                val message = "LLM 声明 finish_reason=$finishReason，但没有解析出可执行的工具调用"
                Log.e(TAG, "LlmClient.chat: $message")
                BaseEventLog.add("工具调用截获失败：$message")
                throw IllegalStateException(message)
            }
            Response(
                rawMessage = msg,
                content = content,
                toolCalls = toolCalls,
                promptTokens = promptTokens.toIntOrNull(),
                completionTokens = completionTokens.toIntOrNull(),
            )
        }

    /**
     * OkHttp's blocking execute() does not stop when its coroutine is cancelled. Enqueue the
     * request and tie coroutine cancellation to Call.cancel() so the generation stop action
     * interrupts the network request immediately.
     */
    private suspend fun executeCancellable(request: Request): OkHttpResponse =
        suspendCancellableCoroutine { continuation ->
            val call = http.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(
                object : Callback {
                    override fun onFailure(call: Call, e: IOException) {
                        if (continuation.isActive) {
                            continuation.resumeWith(Result.failure(e))
                        }
                    }

                    override fun onResponse(call: Call, response: OkHttpResponse) {
                        if (continuation.isActive) {
                            continuation.resume(response)
                        } else {
                            response.close()
                        }
                    }
                }
            )
        }

    private fun parseToolCall(element: JsonElement, index: Int): ToolCall? {
        val obj =
            element as? JsonObject
                ?: run {
                    logMalformedToolCall(index, "不是对象", element.toString())
                    return null
                }
        val fn =
            obj["function"] as? JsonObject
                ?: run {
                    logMalformedToolCall(index, "缺少 function", obj.toString())
                    return null
                }
        val name =
            fn["name"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                ?: run {
                    logMalformedToolCall(index, "缺少 function.name", obj.toString())
                    return null
                }
        val id =
            obj["id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                ?: "tool_call_$index"
        val arguments =
            when (val raw = fn["arguments"]) {
                null -> "{}"
                is JsonObject -> raw.toString()
                is JsonArray -> raw.toString()
                else -> raw.jsonPrimitive.contentOrNull ?: raw.toString()
            }.ifBlank { "{}" }
        return ToolCall(id = id, name = name, arguments = arguments)
    }

    private fun logMalformedToolCall(index: Int, reason: String, raw: String) {
        val compact = raw.replace(Regex("\\s+"), " ").take(500)
        Log.w(TAG, "LlmClient.chat: skip malformed tool_call[$index] ($reason): $compact")
        BaseEventLog.add("工具调用解析失败：index=$index reason=$reason raw=$compact")
    }

    /**
     * Discovery is deliberately separate from generation: it proves reachability, not permission to
     * call a particular model. Explicit config_test does that.
     */
    suspend fun checkAvailable() {
        listModels()
    }

    suspend fun reconnectAndCheckAvailable() = checkAvailable()

    /** Probe a candidate cloud embedding profile without changing active settings. */
    suspend fun verifyEmbedding() =
        withContext(Dispatchers.IO) {
            val url = baseUrl.trimEnd('/') + "/embeddings"
            val body =
                buildJsonObject {
                        put("model", model)
                        put("input", "PhoneAI connection verification")
                    }
                    .toString()
            val request =
                Request.Builder()
                    .url(url)
                    .post(body.toRequestBody("application/json".toMediaType()))
                    .apply { if (apiKey.isNotBlank()) header("Authorization", "Bearer $apiKey") }
                    .build()
            executeCancellable(request).use { response ->
                require(response.isSuccessful) { "Embedding HTTP ${response.code}" }
                val root = json.parseToJsonElement(response.body?.string().orEmpty()).jsonObject
                val embedding =
                    root["data"]?.jsonArray?.firstOrNull()?.jsonObject?.get("embedding")?.jsonArray
                        ?: error("Missing embedding vector")
                require(
                    embedding.isNotEmpty() &&
                        embedding.all { it.jsonPrimitive.content.toDouble().isFinite() }
                ) {
                    "Invalid embedding vector"
                }
                usageContext?.let { ModelUsageStore.record(it, root, embedding = true) }
            }
        }

    private fun requestHeaders(url: String, conversationId: String): Map<String, String> {
        val headers =
            linkedMapOf("User-Agent" to "PhoneAI/${com.phoneai.convo.BuildConfig.VERSION_NAME}")
        val auth =
            plugin?.authMode?.takeUnless { it == "protocol" }
                ?: when (protocol) {
                    ApiProtocol.ANTHROPIC -> "api-key"
                    ApiProtocol.GEMINI -> "google-api-key"
                    else -> "bearer"
                }
        if (apiKey.isNotBlank())
            when (auth) {
                "bearer" -> headers["Authorization"] = "Bearer $apiKey"
                "api-key" -> headers["x-api-key"] = apiKey
                "google-api-key" -> headers["x-goog-api-key"] = apiKey
            }
        if (protocol == ApiProtocol.ANTHROPIC) headers["anthropic-version"] = "2023-06-01"
        plugin
            ?.requestHeaders(
                url,
                mapOf(
                    "appVersion" to com.phoneai.convo.BuildConfig.VERSION_NAME,
                    "installationId" to installationId,
                    "conversationId" to conversationId,
                    "sessionId" to "$installationId:$conversationId",
                ),
            )
            ?.let { headers.putAll(it) }
        return headers
    }

    /** Lists model IDs from the OpenAI-compatible GET /models endpoint. */
    suspend fun listModels(): List<String> =
        withContext(Dispatchers.IO) {
            val url =
                plugin?.presets?.get(protocol)?.modelsUrl?.takeIf { it.isNotBlank() }
                    ?: (baseUrl.trimEnd('/') + "/models")
            Log.i(TAG, "LlmClient.listModels: → GET $url")
            BaseEventLog.add("LLM 模型列表：请求 $url")
            val req =
                Request.Builder()
                    .url(url)
                    .get()
                    .apply {
                        requestHeaders(url, "discovery").forEach { (name, value) ->
                            header(name, value)
                        }
                    }
                    .build()

            val responseText =
                executeCancellable(req).use { resp ->
                    val text = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        Log.e(TAG, "LlmClient.listModels: ← FAIL HTTP ${resp.code}")
                        BaseEventLog.add("LLM 模型列表失败：HTTP ${resp.code}")
                        throw LlmHttpException.from(resp.code, text)
                    }
                    Log.i(
                        TAG,
                        "LlmClient.listModels: ← HTTP ${resp.code} body=${text.length} chars",
                    )
                    text
                }

            val root = json.parseToJsonElement(responseText)
            val data =
                when (root) {
                    is JsonObject ->
                        (root["data"] ?: root["models"]) as? JsonArray ?: JsonArray(emptyList())
                    is JsonArray -> root
                    else -> JsonArray(emptyList())
                }
            val models =
                data
                    .mapNotNull { item ->
                        (item as? JsonObject)
                            ?.let { it["id"] ?: it["name"] }
                            ?.jsonPrimitive
                            ?.contentOrNull
                            ?.removePrefix("models/")
                            ?.takeIf { it.isNotBlank() }
                    }
                    .distinct()
                    .sorted()
            Log.i(TAG, "LlmClient.listModels: parsed ${models.size} models")
            BaseEventLog.add("LLM 模型列表：获得 ${models.size} 个可用模型")
            models
        }

    companion object {
        fun fromSettings(context: Context): LlmClient =
            fromProfile(context, AppSettings(context).currentProfile())

        fun fromProfile(context: Context, profile: ModelProfile): LlmClient =
            LlmClient(
                profile.baseUrl,
                profile.apiKey,
                profile.model,
                context,
                profile.apiProtocol,
                profile.compatibilityPluginId,
                profile.maxOutputTokens,
            )

        private const val TAG = "PhoneAI-Convo"
    }
}
