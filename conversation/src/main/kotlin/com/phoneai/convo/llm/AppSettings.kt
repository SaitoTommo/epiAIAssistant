package com.phoneai.convo.llm

import android.content.Context
import com.phoneai.convo.mcp.McpServerConfig
import kotlinx.serialization.encodeToString
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class ModelProfile(
    val id: String = java.util.UUID.randomUUID().toString(),
    val name: String,
    val baseUrl: String,
    val model: String,
    val apiKey: String = "",
    val provider: String = AppSettings.EMBEDDING_PROVIDER_CLOUD,
    val maxToolIterations: Int = AppSettings.DEFAULT_MAX_TOOL_ITERATIONS,
    /** Which chat system-prompt variant this profile should run with:
     *  "full" (verbose contracts for weaker models) or "lean" (strong models). */
    val promptVersion: String = AppSettings.PROMPT_VERSION_FULL,
    val apiProtocol: ApiProtocol = ApiProtocol.CHAT_COMPLETIONS,
    val compatibilityPluginId: String = "",
    val maxOutputTokens: Int = 0,
)

/** User-configurable LLM endpoint. Phase 1 defaults target LM Studio on the
 * dev host (10.0.2.2 = host loopback from the Android emulator). On a real
 * phone the user sets their PC's LAN IP. */
class AppSettings(context: Context) {

    private val prefs = com.phoneai.convo.config.ConfigPreferences.open(context)
    private val json = Json { ignoreUnknownKeys = true }

    var apiProtocol: ApiProtocol
        get() = ApiProtocol.valueOf(prefs.getString("api_protocol", "CHAT_COMPLETIONS")!!)
        set(value) { prefs.edit().putString("api_protocol", value.name).apply() }

    var compatibilityPluginId: String
        get() = prefs.getString("compatibility_plugin", "")!!
        set(value) { prefs.edit().putString("compatibility_plugin", value).apply() }

    var maxOutputTokens: Int
        get() = prefs.getInt("max_output_tokens", 0)
        set(value) { prefs.edit().putInt("max_output_tokens", value).apply() }

    var appLanguage: String
        get() = prefs.getString(KEY_APP_LANGUAGE, LANGUAGE_SYSTEM)
            ?.takeIf { it == LANGUAGE_SYSTEM || it == LANGUAGE_EN || it == LANGUAGE_ZH }
            ?: LANGUAGE_SYSTEM
        set(value) {
            prefs.edit().putString(
                KEY_APP_LANGUAGE,
                value.takeIf { it == LANGUAGE_SYSTEM || it == LANGUAGE_EN || it == LANGUAGE_ZH } ?: LANGUAGE_SYSTEM,
            ).apply()
        }

    fun currentProfile(): ModelProfile = ModelProfile(
        id = "active", name = "当前模型", baseUrl = baseUrl, model = model, apiKey = apiKey,
        maxToolIterations = maxToolIterations, promptVersion = systemPromptVersion,
        apiProtocol = apiProtocol, compatibilityPluginId = compatibilityPluginId,
        maxOutputTokens = maxOutputTokens,
    )

    var llmProfiles: List<ModelProfile>
        get() = readProfiles("llm_profiles")
        set(value) { prefs.edit().putString("llm_profiles", json.encodeToString(value)).apply() }

    var embeddingProfiles: List<ModelProfile>
        get() = readProfiles("embedding_profiles")
        set(value) { prefs.edit().putString("embedding_profiles", json.encodeToString(value)).apply() }

    private fun readProfiles(key: String): List<ModelProfile> =
        runCatching { json.decodeFromString<List<ModelProfile>>(prefs.getString(key, "[]") ?: "[]") }
            .getOrDefault(emptyList())

    var baseUrl: String
        get() = prefs.getString(KEY_URL, DEFAULT_URL) ?: DEFAULT_URL
        set(v) { prefs.edit().putString(KEY_URL, v).apply() }

    var model: String
        get() = prefs.getString(KEY_MODEL, DEFAULT_MODEL) ?: DEFAULT_MODEL
        set(v) { prefs.edit().putString(KEY_MODEL, v).apply() }

    var apiKey: String
        get() = prefs.getString(KEY_KEY, "") ?: ""
        set(v) { prefs.edit().putString(KEY_KEY, v).apply() }

    var maxToolIterations: Int
        get() = prefs.getInt(KEY_MAX_TOOL_ITERATIONS, DEFAULT_MAX_TOOL_ITERATIONS)
        set(v) {
            prefs.edit()
                .putInt(KEY_MAX_TOOL_ITERATIONS, v.coerceIn(1, 50))
                .apply()
        }

    var baseMcpUrl: String
        get() = prefs.getString(KEY_BASE_MCP_URL, DEFAULT_BASE_MCP_URL) ?: DEFAULT_BASE_MCP_URL
        set(v) { prefs.edit().putString(KEY_BASE_MCP_URL, v.ifBlank { DEFAULT_BASE_MCP_URL }).apply() }

    var baseMcpAuthType: String
        get() = prefs.getString(KEY_BASE_MCP_AUTH_TYPE, "none") ?: "none"
        set(v) { prefs.edit().putString(KEY_BASE_MCP_AUTH_TYPE, v.ifBlank { "none" }).apply() }

    var baseMcpApiKey: String
        get() = prefs.getString(KEY_BASE_MCP_API_KEY, "") ?: ""
        set(v) { prefs.edit().putString(KEY_BASE_MCP_API_KEY, v).apply() }

    var extraMcpConfigJson: String
        get() = prefs.getString(KEY_EXTRA_MCP_CONFIG_JSON, DEFAULT_EXTRA_MCP_CONFIG_JSON) ?: DEFAULT_EXTRA_MCP_CONFIG_JSON
        set(v) { prefs.edit().putString(KEY_EXTRA_MCP_CONFIG_JSON, v.ifBlank { DEFAULT_EXTRA_MCP_CONFIG_JSON }).apply() }

    var floatingBallEnabled: Boolean
        get() = prefs.getBoolean(KEY_FLOATING_BALL_ENABLED, false)
        set(v) { prefs.edit().putBoolean(KEY_FLOATING_BALL_ENABLED, v).apply() }

    var floatingBallAutoHideAtEdge: Boolean
        get() = prefs.getBoolean(KEY_FLOATING_BALL_AUTO_HIDE_AT_EDGE, true)
        set(v) { prefs.edit().putBoolean(KEY_FLOATING_BALL_AUTO_HIDE_AT_EDGE, v).apply() }

    var floatingBallX: Int
        get() = prefs.getInt(KEY_FLOATING_BALL_X, Int.MIN_VALUE)
        set(v) { prefs.edit().putInt(KEY_FLOATING_BALL_X, v).apply() }

    var floatingBallY: Int
        get() = prefs.getInt(KEY_FLOATING_BALL_Y, Int.MIN_VALUE)
        set(v) { prefs.edit().putInt(KEY_FLOATING_BALL_Y, v).apply() }

    var floatingBallPeeked: Boolean
        get() = prefs.getBoolean(KEY_FLOATING_BALL_PEEKED, false)
        set(v) { prefs.edit().putBoolean(KEY_FLOATING_BALL_PEEKED, v).apply() }

    var shortTermMemoryEnabled: Boolean
        get() = prefs.getBoolean(KEY_SHORT_TERM_MEMORY_ENABLED, DEFAULT_SHORT_TERM_MEMORY_ENABLED)
        set(v) { prefs.edit().putBoolean(KEY_SHORT_TERM_MEMORY_ENABLED, v).apply() }

    var shortTermMemoryEmbeddingProvider: String
        get() = prefs.getString(KEY_SHORT_TERM_MEMORY_EMBEDDING_PROVIDER, EMBEDDING_PROVIDER_LOCAL)
            ?.takeIf { it in EMBEDDING_PROVIDERS }
            ?: EMBEDDING_PROVIDER_LOCAL
        set(v) {
            prefs.edit().putString(
                KEY_SHORT_TERM_MEMORY_EMBEDDING_PROVIDER,
                v.takeIf { it in EMBEDDING_PROVIDERS } ?: EMBEDDING_PROVIDER_LOCAL,
            ).apply()
        }

    var shortTermMemoryCloudEmbeddingBaseUrl: String
        get() = prefs.getString(KEY_SHORT_TERM_MEMORY_CLOUD_BASE_URL, DEFAULT_CLOUD_EMBEDDING_BASE_URL)
            ?: DEFAULT_CLOUD_EMBEDDING_BASE_URL
        set(v) { prefs.edit().putString(KEY_SHORT_TERM_MEMORY_CLOUD_BASE_URL, v.trim()).apply() }

    var shortTermMemoryCloudEmbeddingApiKey: String
        get() = prefs.getString(KEY_SHORT_TERM_MEMORY_CLOUD_API_KEY, "") ?: ""
        set(v) { prefs.edit().putString(KEY_SHORT_TERM_MEMORY_CLOUD_API_KEY, v.trim()).apply() }

    var shortTermMemoryCloudEmbeddingModel: String
        get() = prefs.getString(KEY_SHORT_TERM_MEMORY_CLOUD_MODEL, DEFAULT_CLOUD_EMBEDDING_MODEL)
            ?: DEFAULT_CLOUD_EMBEDDING_MODEL
        set(v) { prefs.edit().putString(KEY_SHORT_TERM_MEMORY_CLOUD_MODEL, v.trim()).apply() }

    var historySearchMode: String
        get() = prefs.getString("history_search_mode", "hybrid")?.takeIf { it in com.phoneai.convo.store.HistorySearchPolicy.modes } ?: "hybrid"
        set(value) { require(value in com.phoneai.convo.store.HistorySearchPolicy.modes); prefs.edit().putString("history_search_mode", value).apply() }

    var shortTermMemoryTopK: Int
        get() = prefs.getInt(KEY_SHORT_TERM_MEMORY_TOP_K, DEFAULT_SHORT_TERM_MEMORY_TOP_K).coerceIn(1, 10)
        set(v) { prefs.edit().putInt(KEY_SHORT_TERM_MEMORY_TOP_K, v.coerceIn(1, 10)).apply() }

    var shortTermMemoryRecentRoundLimit: Int
        get() = prefs.getInt(
            KEY_SHORT_TERM_MEMORY_RECENT_ROUND_LIMIT,
            DEFAULT_SHORT_TERM_MEMORY_RECENT_ROUND_LIMIT,
        ).coerceIn(1, 100)
        set(v) { prefs.edit().putInt(KEY_SHORT_TERM_MEMORY_RECENT_ROUND_LIMIT, v.coerceIn(1, 100)).apply() }

    var shortTermMemoryMinSimilarity: Float
        get() = prefs.getFloat(KEY_SHORT_TERM_MEMORY_MIN_SIMILARITY, DEFAULT_SHORT_TERM_MEMORY_MIN_SIMILARITY).coerceIn(0f, 1f)
        set(v) { prefs.edit().putFloat(KEY_SHORT_TERM_MEMORY_MIN_SIMILARITY, v.coerceIn(0f, 1f)).apply() }

    var shortTermMemoryMaxReferenceTokens: Int
        get() = prefs.getInt(KEY_SHORT_TERM_MEMORY_MAX_REFERENCE_TOKENS, DEFAULT_SHORT_TERM_MEMORY_MAX_REFERENCE_TOKENS)
            .coerceIn(256, 8192)
        set(v) { prefs.edit().putInt(KEY_SHORT_TERM_MEMORY_MAX_REFERENCE_TOKENS, v.coerceIn(256, 8192)).apply() }

    var activeMemoryMode: String
        get() = prefs.getString(KEY_ACTIVE_MEMORY_MODE, DEFAULT_ACTIVE_MEMORY_MODE)
            ?.takeIf { it in ACTIVE_MEMORY_MODES }
            ?: DEFAULT_ACTIVE_MEMORY_MODE
        set(v) {
            prefs.edit().putString(
                KEY_ACTIVE_MEMORY_MODE,
                v.takeIf { it in ACTIVE_MEMORY_MODES } ?: DEFAULT_ACTIVE_MEMORY_MODE,
            ).apply()
        }

    /** Chat system prompt variant: "full" keeps the verbose contracts for
     *  weaker models; "lean" is the compressed version for strong models. */
    var systemPromptVersion: String
        get() = prefs.getString(KEY_SYSTEM_PROMPT_VERSION, PROMPT_VERSION_FULL)
            ?.takeIf { it == PROMPT_VERSION_FULL || it == PROMPT_VERSION_LEAN }
            ?: PROMPT_VERSION_FULL
        set(v) {
            prefs.edit().putString(
                KEY_SYSTEM_PROMPT_VERSION,
                v.takeIf { it == PROMPT_VERSION_FULL || it == PROMPT_VERSION_LEAN } ?: PROMPT_VERSION_FULL,
            ).apply()
        }

    // ── Daily auto memory accumulation (每日自动沉淀) ───────────────

    var accumulationMode: String
        get() = prefs.getString("accumulation_mode", null)?.takeIf { it in com.phoneai.convo.accumulation.DistillSchedulePolicy.modes }
            ?: if (prefs.contains(KEY_ACCUMULATION_ENABLED) || prefs.contains(KEY_ACCUMULATION_TIME)) "daily" else "combined"
        set(value) { require(value in com.phoneai.convo.accumulation.DistillSchedulePolicy.modes); prefs.edit().putString("accumulation_mode", value).apply() }
    var accumulationTurnThreshold: Int
        get() = prefs.getInt("accumulation_turn_threshold", 20).coerceIn(1, 1000)
        set(value) { prefs.edit().putInt("accumulation_turn_threshold", value.coerceIn(1, 1000)).apply() }
    var accumulationWeekday: Int
        get() = prefs.getInt("accumulation_weekday", 7).coerceIn(1, 7)
        set(value) { prefs.edit().putInt("accumulation_weekday", value.coerceIn(1, 7)).apply() }
    var accumulationNextAt: Long
        get() = prefs.getLong("accumulation_next_at", 0)
        set(value) { prefs.edit().putLong("accumulation_next_at", value).commit() }
    var recentSummaryTurnThreshold: Int
        get() = prefs.getInt("recent_summary_turn_threshold", 5).coerceIn(0, 100)
        set(value) { prefs.edit().putInt("recent_summary_turn_threshold", value.coerceIn(0, 100)).apply() }

    var accumulationEnabled: Boolean
        get() = prefs.getBoolean(KEY_ACCUMULATION_ENABLED, DEFAULT_ACCUMULATION_ENABLED)
        set(v) { prefs.edit().putBoolean(KEY_ACCUMULATION_ENABLED, v).apply() }

    /** Daily trigger, "HH:mm" device-local. Invalid stored values fall back to the default. */
    var accumulationTime: String
        get() = prefs.getString(KEY_ACCUMULATION_TIME, DEFAULT_ACCUMULATION_TIME)
            ?.takeIf { ACCUMULATION_TIME_REGEX.matches(it) }
            ?: DEFAULT_ACCUMULATION_TIME
        set(v) {
            prefs.edit().putString(
                KEY_ACCUMULATION_TIME,
                v.takeIf { ACCUMULATION_TIME_REGEX.matches(it) } ?: DEFAULT_ACCUMULATION_TIME,
            ).apply()
        }

    /** ModelProfile id used for distillation; "" = follow the current chat model. */
    var accumulationProfileId: String
        get() = prefs.getString(KEY_ACCUMULATION_PROFILE_ID, "") ?: ""
        set(v) { prefs.edit().putString(KEY_ACCUMULATION_PROFILE_ID, v).apply() }

    /** Watermark (epoch millis): rounds created after this are fed to the next
     *  distillation run. Advanced only on COMPLETED/SKIPPED so a failed run
     *  re-reads the same window instead of silently losing content. */
    var accumulationLastProcessedThroughMillis: Long
        get() = prefs.getLong(KEY_ACCUMULATION_LAST_PROCESSED_THROUGH, 0L)
        set(v) { prefs.edit().putLong(KEY_ACCUMULATION_LAST_PROCESSED_THROUGH, v).apply() }

    var mcpServers: List<McpServerConfig>
        get() {
            val raw = prefs.getString(KEY_MCP_SERVERS, null)
            val saved = raw
                ?.let { runCatching { json.decodeFromString<List<McpServerConfig>>(it) }.getOrNull() }
                .orEmpty()
                .filter { it.id.isNotBlank() }
            val base = saved.firstOrNull { it.id == McpServerConfig.BASE_ID }
                ?.let { it.copy(builtIn = true, alias = it.alias.ifBlank { "Base" }) }
                ?: McpServerConfig.base(baseMcpUrl, baseMcpAuthType, baseMcpApiKey, extraMcpConfigJson)
            val external = saved
                .filterNot { it.id == McpServerConfig.BASE_ID }
                .map { it.copy(alias = it.alias.ifBlank { "MCP Server" }) }
            return listOf(base) + external
        }
        set(v) {
            val normalized = normalizeMcpServers(v)
            val base = normalized.first { it.id == McpServerConfig.BASE_ID }
            prefs.edit()
                .putString(KEY_MCP_SERVERS, json.encodeToString(normalized))
                .putString(KEY_BASE_MCP_URL, base.url)
                .putString(KEY_BASE_MCP_AUTH_TYPE, base.authType)
                .putString(KEY_BASE_MCP_API_KEY, base.apiKey)
                .putString(KEY_EXTRA_MCP_CONFIG_JSON, base.extraConfigJson)
                .apply()
        }

    private fun normalizeMcpServers(servers: List<McpServerConfig>): List<McpServerConfig> {
        val base = servers.firstOrNull { it.id == McpServerConfig.BASE_ID }
            ?: McpServerConfig.base(baseMcpUrl, baseMcpAuthType, baseMcpApiKey, extraMcpConfigJson)
        val normalizedBase = base.copy(
            id = McpServerConfig.BASE_ID,
            alias = base.alias.ifBlank { "Base" },
            url = base.url.ifBlank { McpServerConfig.DEFAULT_BASE_URL },
            authType = base.authType.ifBlank { "none" },
            extraConfigJson = base.extraConfigJson.ifBlank { "{}" },
            builtIn = true,
            enabled = base.enabled,
        )
        val external = servers
            .filterNot { it.id == McpServerConfig.BASE_ID }
            .distinctBy { it.id }
            .map { server ->
                server.copy(
                    alias = server.alias.ifBlank { "MCP Server" },
                    authType = server.authType.ifBlank { "none" },
                    extraConfigJson = server.extraConfigJson.ifBlank { "{}" },
                    builtIn = false,
                )
            }
        return listOf(normalizedBase) + external
    }

    companion object {
        const val DEFAULT_URL = "http://10.0.2.2:1234/v1"   // emulator → host
        const val DEFAULT_MODEL = "qwen/qwen3.5-9b"
        const val DEFAULT_MAX_TOOL_ITERATIONS = 12
        const val DEFAULT_BASE_MCP_URL = "http://127.0.0.1:8765/mcp"
        const val DEFAULT_EXTRA_MCP_CONFIG_JSON = "[]"
        const val DEFAULT_SHORT_TERM_MEMORY_ENABLED = false
        const val EMBEDDING_PROVIDER_LOCAL = "local"
        const val EMBEDDING_PROVIDER_CLOUD = "cloud"
        val EMBEDDING_PROVIDERS = setOf(EMBEDDING_PROVIDER_LOCAL, EMBEDDING_PROVIDER_CLOUD)
        const val DEFAULT_CLOUD_EMBEDDING_BASE_URL = "https://api.openai.com/v1"
        const val DEFAULT_CLOUD_EMBEDDING_MODEL = "text-embedding-3-small"
        const val DEFAULT_SHORT_TERM_MEMORY_TOP_K = 3
        const val DEFAULT_SHORT_TERM_MEMORY_RECENT_ROUND_LIMIT = 50
        const val DEFAULT_SHORT_TERM_MEMORY_MIN_SIMILARITY = 0.45f
        const val DEFAULT_SHORT_TERM_MEMORY_MAX_REFERENCE_TOKENS = 2048
        const val DEFAULT_ACTIVE_MEMORY_MODE = "bullets"
        val ACTIVE_MEMORY_MODES = setOf("off", "bullets", "paragraph")
        const val PROMPT_VERSION_FULL = "full"
        const val PROMPT_VERSION_LEAN = "lean"
        const val LANGUAGE_SYSTEM = "system"
        const val LANGUAGE_EN = "en"
        const val LANGUAGE_ZH = "zh"
        const val KEY_APP_LANGUAGE = "app_language"
        private const val KEY_SYSTEM_PROMPT_VERSION = "system_prompt_version"
        const val DEFAULT_ACCUMULATION_ENABLED = false
        const val DEFAULT_ACCUMULATION_TIME = "21:00"
        private val ACCUMULATION_TIME_REGEX = Regex("^([01]\\d|2[0-3]):[0-5]\\d$")
        private const val KEY_ACCUMULATION_ENABLED = "accumulation_enabled"
        private const val KEY_ACCUMULATION_TIME = "accumulation_time"
        private const val KEY_ACCUMULATION_PROFILE_ID = "accumulation_profile_id"
        private const val KEY_ACCUMULATION_LAST_PROCESSED_THROUGH = "accumulation_last_processed_through"
        private const val KEY_URL = "url"
        private const val KEY_MODEL = "model"
        private const val KEY_KEY = "key"
        private const val KEY_MAX_TOOL_ITERATIONS = "max_tool_iterations"
        private const val KEY_BASE_MCP_URL = "base_mcp_url"
        private const val KEY_BASE_MCP_AUTH_TYPE = "base_mcp_auth_type"
        private const val KEY_BASE_MCP_API_KEY = "base_mcp_api_key"
        private const val KEY_EXTRA_MCP_CONFIG_JSON = "extra_mcp_config_json"
        private const val KEY_MCP_SERVERS = "mcp_servers"
        private const val KEY_FLOATING_BALL_ENABLED = "floating_ball_enabled"
        private const val KEY_FLOATING_BALL_AUTO_HIDE_AT_EDGE = "floating_ball_auto_hide_at_edge"
        private const val KEY_FLOATING_BALL_X = "floating_ball_x"
        private const val KEY_FLOATING_BALL_Y = "floating_ball_y"
        private const val KEY_FLOATING_BALL_PEEKED = "floating_ball_peeked"
        private const val KEY_SHORT_TERM_MEMORY_ENABLED = "short_term_memory_enabled"
        private const val KEY_SHORT_TERM_MEMORY_EMBEDDING_PROVIDER = "short_term_memory_embedding_provider"
        private const val KEY_SHORT_TERM_MEMORY_CLOUD_BASE_URL = "short_term_memory_cloud_base_url"
        private const val KEY_SHORT_TERM_MEMORY_CLOUD_API_KEY = "short_term_memory_cloud_api_key"
        private const val KEY_SHORT_TERM_MEMORY_CLOUD_MODEL = "short_term_memory_cloud_model"
        private const val KEY_SHORT_TERM_MEMORY_TOP_K = "short_term_memory_top_k"
        private const val KEY_SHORT_TERM_MEMORY_RECENT_ROUND_LIMIT = "short_term_memory_recent_round_limit"
        private const val KEY_SHORT_TERM_MEMORY_MIN_SIMILARITY = "short_term_memory_min_similarity"
        private const val KEY_SHORT_TERM_MEMORY_MAX_REFERENCE_TOKENS = "short_term_memory_max_reference_tokens"
        private const val KEY_ACTIVE_MEMORY_MODE = "active_memory_mode"
    }
}
