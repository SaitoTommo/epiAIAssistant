package com.phoneai.convo.config

import kotlinx.serialization.json.*

/** Public configuration vocabulary. Internal cursors are deliberately absent. */
data class ConfigField(
    val name: String,
    val key: String,
    val domain: String,
    val kind: String,
    val default: JsonElement,
    val minimum: Double? = null,
    val maximum: Double? = null,
    val choices: List<String> = emptyList(),
) {
    fun validate(value: Any?) {
        when (kind) {
            "boolean" -> require(value is Boolean) { "$name must be a boolean" }
            "integer" -> require(value is Int) { "$name must be an integer" }
            "number" ->
                require(value is Float && value.isFinite()) { "$name must be a finite number" }
            else -> require(value is String) { "$name must be a string" }
        }
        if (value is Number) {
            require(minimum == null || value.toDouble() >= minimum) { "$name is below its minimum" }
            require(maximum == null || value.toDouble() <= maximum) { "$name exceeds its maximum" }
        }
        if (choices.isNotEmpty()) require(value in choices) { "Unsupported $name" }
        if (name == "accumulationTime")
            require((value as String).matches(Regex("([01]\\d|2[0-3]):[0-5]\\d"))) {
                "Time must use HH:mm"
            }
    }

    fun decode(value: JsonElement): Any =
        when (kind) {
            "boolean" -> value.jsonPrimitive.boolean
            "integer" -> value.jsonPrimitive.int
            "number" -> value.jsonPrimitive.float
            else -> value.jsonPrimitive.content
        }.also { validate(it) }

    fun describe() = buildJsonObject {
        put("name", name)
        put("domain", domain)
        put("type", kind)
        put("default", default)
        minimum?.let { put("minimum", it) }
        maximum?.let { put("maximum", it) }
        if (choices.isNotEmpty()) put("enum", JsonArray(choices.map(::JsonPrimitive)))
    }
}

object ConfigFields {
    private fun string(
        name: String,
        key: String,
        domain: String,
        default: String,
        choices: List<String> = emptyList(),
    ) = ConfigField(name, key, domain, "string", JsonPrimitive(default), choices = choices)

    private fun integer(
        name: String,
        key: String,
        domain: String,
        default: Int,
        min: Int,
        max: Int,
    ) =
        ConfigField(
            name,
            key,
            domain,
            "integer",
            JsonPrimitive(default),
            min.toDouble(),
            max.toDouble(),
        )

    private fun boolean(name: String, key: String, domain: String, default: Boolean) =
        ConfigField(name, key, domain, "boolean", JsonPrimitive(default))

    val all =
        listOf(
            string("baseUrl", "url", "llm", "http://10.0.2.2:1234/v1"),
            string("model", "model", "llm", "qwen/qwen3.5-9b"),
            string(
                "apiProtocol",
                "api_protocol",
                "llm",
                "CHAT_COMPLETIONS",
                listOf("CHAT_COMPLETIONS", "RESPONSES", "ANTHROPIC", "GEMINI"),
            ),
            string("compatibilityPluginId", "compatibility_plugin", "llm", ""),
            integer("maxOutputTokens", "max_output_tokens", "llm", 0, 0, 1_000_000),
            integer("maxToolIterations", "max_tool_iterations", "llm", 12, 1, 50),
            string(
                "systemPromptVersion",
                "system_prompt_version",
                "llm",
                "full",
                listOf("full", "lean"),
            ),
            string("baseMcpUrl", "base_mcp_url", "mcp", "http://127.0.0.1:8765/mcp"),
            string(
                "baseMcpAuthType",
                "base_mcp_auth_type",
                "mcp",
                "none",
                listOf("none", "headers", "oauth"),
            ),
            boolean("floatingBallEnabled", "floating_ball_enabled", "general", false),
            boolean(
                "floatingBallAutoHideAtEdge",
                "floating_ball_auto_hide_at_edge",
                "general",
                true,
            ),
            boolean("shortTermMemoryEnabled", "short_term_memory_enabled", "memory", false),
            string(
                "shortTermMemoryEmbeddingProvider",
                "short_term_memory_embedding_provider",
                "embedding",
                "local",
                listOf("local", "cloud"),
            ),
            string(
                "shortTermMemoryCloudEmbeddingBaseUrl",
                "short_term_memory_cloud_base_url",
                "embedding",
                "https://api.openai.com/v1",
            ),
            string(
                "shortTermMemoryCloudEmbeddingModel",
                "short_term_memory_cloud_model",
                "embedding",
                "text-embedding-3-small",
            ),
            string(
                "historySearchMode",
                "history_search_mode",
                "memory",
                "hybrid",
                listOf("hybrid", "keyword", "vector"),
            ),
            integer("shortTermMemoryTopK", "short_term_memory_top_k", "memory", 3, 1, 10),
            integer(
                "shortTermMemoryRecentRoundLimit",
                "short_term_memory_recent_round_limit",
                "memory",
                50,
                1,
                100,
            ),
            ConfigField(
                "shortTermMemoryMinSimilarity",
                "short_term_memory_min_similarity",
                "memory",
                "number",
                JsonPrimitive(0.45f),
                0.0,
                1.0,
            ),
            integer(
                "shortTermMemoryMaxReferenceTokens",
                "short_term_memory_max_reference_tokens",
                "memory",
                2048,
                256,
                8192,
            ),
            string(
                "activeMemoryMode",
                "active_memory_mode",
                "memory",
                "bullets",
                listOf("off", "bullets", "paragraph"),
            ),
            boolean("accumulationEnabled", "accumulation_enabled", "schedule", false),
            string(
                "accumulationMode",
                "accumulation_mode",
                "schedule",
                "combined",
                listOf("manual", "turns", "daily", "weekly", "combined"),
            ),
            integer(
                "accumulationTurnThreshold",
                "accumulation_turn_threshold",
                "schedule",
                20,
                1,
                1000,
            ),
            integer("accumulationWeekday", "accumulation_weekday", "schedule", 7, 1, 7),
            integer(
                "recentSummaryTurnThreshold",
                "recent_summary_turn_threshold",
                "schedule",
                5,
                0,
                100,
            ),
            string("accumulationTime", "accumulation_time", "schedule", "21:00"),
            string("accumulationProfileId", "accumulation_profile_id", "schedule", ""),
        )
    val byName = all.associateBy { it.name }
    val byKey = all.associateBy { it.key }

    fun isUserPreference(key: String): Boolean =
        key in byKey ||
            key in
                setOf(
                    "llm_profiles",
                    "embedding_profiles",
                    "mcp_servers",
                    "compatibility_plugins",
                    "key",
                    "short_term_memory_cloud_api_key",
                    "base_mcp_api_key",
                    "extra_mcp_config_json",
                    "user_change_marker",
                    "task_change_marker",
                )

    fun redact(value: JsonElement, secret: Boolean = false): JsonElement =
        when (value) {
            is JsonObject ->
                JsonObject(
                    value.mapValues { (key, v) ->
                        redact(v, secret || CredentialVault.sensitive(key) || key == "headers")
                    }
                )
            is JsonArray -> JsonArray(value.map { redact(it, secret) })
            is JsonPrimitive ->
                if (
                    secret || (value.isString && value.content.startsWith(CredentialVault.PREFIX))
                ) {
                    JsonPrimitive(if (value.content.isBlank()) "not_configured" else "configured")
                } else value
            else -> value
        }
}
