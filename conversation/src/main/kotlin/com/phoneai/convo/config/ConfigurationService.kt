package com.phoneai.convo.config

import android.content.Context
import com.phoneai.convo.llm.*
import com.phoneai.convo.mcp.McpServerConfig
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*

/**
 * One configuration API for native screens and the assistant. Credentials are only accepted by
 * saveCredential(), which is called by a local card action.
 */
class ConfigurationService(private val context: Context) {
    private val prefs = ConfigPreferences.open(context)
    private val settings
        get() = AppSettings(context)

    private val json = Json { ignoreUnknownKeys = true }
    val revision: Long
        get() = prefs.getLong("__revision", 0)

    fun plugins(): List<CompatibilityPlugin> =
        json.decodeFromString(prefs.getString("compatibility_plugins", "[]")!!)

    fun plugin(id: String): CompatibilityPlugin? =
        if (id.isBlank()) null
        else plugins().firstOrNull { it.id == id } ?: error("Compatibility plugin missing: $id")

    fun installationId(): String =
        synchronized(ConfigPreferences.lock) {
            prefs.getString("installation_id", null)
                ?: UUID.randomUUID().toString().also {
                    check(prefs.edit().putString("installation_id", it).commit())
                }
        }

    fun describe(domain: String = "all"): JsonObject = buildJsonObject {
        put("revision", revision)
        put(
            "domains",
            JsonArray(
                listOf(
                        "llm_profiles",
                        "embedding_profiles",
                        "plugins",
                        "mcp",
                        "llm",
                        "embedding",
                        "memory",
                        "schedule",
                        "general",
                        "tasks",
                        "history",
                    )
                    .map(::JsonPrimitive)
            ),
        )
        put(
            "fields",
            JsonArray(
                ConfigFields.all
                    .filter { domain == "all" || it.domain == domain }
                    .map { it.describe() }
            ),
        )
        put(
            "operations",
            JsonArray(
                listOf("create", "update", "delete", "install", "uninstall", "patch", "restore")
                    .map(::JsonPrimitive)
            ),
        )
        put(
            "profileSchema",
            json.parseToJsonElement(
                """{"required":["name","baseUrl","model"],"optional":["apiProtocol","compatibilityPluginId","maxOutputTokens","maxToolIterations","promptVersion"],"protocols":["CHAT_COMPLETIONS","RESPONSES","ANTHROPIC","GEMINI"]}"""
            ),
        )
        put(
            "pluginSchema",
            json.parseToJsonElement(
                """{"schemaVersion":1,"required":["id","name","version","allowedOrigins"],"optional":["pathPrefixes","headers","authMode","presets"],"variables":["appVersion","installationId","conversationId","sessionId"],"authModes":["protocol","bearer","api-key","google-api-key","none"],"presetKeys":["CHAT_COMPLETIONS","RESPONSES","ANTHROPIC","GEMINI"],"presetFields":["baseUrl","modelsUrl"]}"""
            ),
        )
        put(
            "instructions",
            "先 read 获取 revision；change 传 expectedRevision 和唯一 operationId。接入点修改默认只保存，activate 才切换。Key 只能通过 config_request_credential 卡片输入。tasks 操作使用现有任务字段。",
        )
    }

    fun read(domain: String, id: String = ""): JsonObject =
        synchronized(ConfigPreferences.lock) {
            buildJsonObject {
                put("revision", revision)
                put("domain", domain)
                com.phoneai.convo.agent.SharedAgent.configurationWarning?.let {
                    put("runtimeWarning", it)
                }
                put(
                    "data",
                    when (domain) {
                        "plugins" ->
                            json.encodeToJsonElement(
                                plugins().filter { id.isBlank() || it.id == id }
                            )
                        "llm_profiles",
                        "embedding_profiles" ->
                            JsonArray(
                                profiles(domain)
                                    .filter { id.isBlank() || it.id == id }
                                    .map { profileView(it) }
                            )
                        "mcp" -> ConfigFields.redact(json.encodeToJsonElement(settings.mcpServers))
                        "active" -> profileView(settings.currentProfile())
                        "history" ->
                            JsonArray(
                                history().map {
                                    JsonObject(
                                        it.jsonObject.filterKeys { key -> key != "previous" }
                                    )
                                }
                            )
                        "tasks" -> TaskConfiguration.read(context)
                        else ->
                            buildJsonObject {
                                require(
                                    domain in ConfigFields.all.map { it.domain } || domain == "all"
                                ) {
                                    "Unknown configuration domain"
                                }
                                ConfigFields.all
                                    .filter { domain == "all" || it.domain == domain }
                                    .forEach { field ->
                                        put(
                                            field.name,
                                            prefs.all[field.key]?.let(ConfigPreferences::element)
                                                ?: field.default,
                                        )
                                    }
                            }
                    },
                )
            }
        }

    fun change(args: JsonObject): JsonObject =
        synchronized(ConfigPreferences.lock) {
            val operationId = args.string("operationId")
            require(operationId.isNotBlank()) { "operationId is required" }
            val completed =
                json.parseToJsonElement(prefs.getString("__operations", "{}")!!).jsonObject
            completed[operationId]?.let {
                return@synchronized it.jsonObject
            }
            require(args["expectedRevision"]?.jsonPrimitive?.longOrNull == revision) {
                "Configuration changed; read again and retry with its revision"
            }
            val domain = args.string("domain")
            val action = args.string("action")
            val id = args.string("id")
            val data = args["data"] as? JsonObject ?: buildJsonObject {}
            rejectCredentials(data, plugin = domain == "plugins")
            val editor =
                prefs.edit().putString("user_change_marker", "$domain/$action/$operationId")
            var resultId = id
            val changedOAuthEndpoints = mutableSetOf<String>()
            when (domain) {
                "llm_profiles",
                "embedding_profiles" -> {
                    val existing = profiles(domain)
                    val old = existing.firstOrNull { it.id == id }
                    val next =
                        when (action) {
                            "create" -> {
                                resultId = UUID.randomUUID().toString()
                                val profile =
                                    json.decodeFromJsonElement<ModelProfile>(
                                        JsonObject(data + ("id" to JsonPrimitive(resultId)))
                                    )
                                validateProfile(profile, embedding = domain == "embedding_profiles")
                                existing + profile
                            }
                            "update" -> {
                                requireNotNull(old) { "Profile not found" }
                                val combined =
                                    json.encodeToJsonElement(old.copy(apiKey = "")).jsonObject +
                                        data +
                                        ("id" to JsonPrimitive(id))
                                val decoded =
                                    json.decodeFromJsonElement<ModelProfile>(JsonObject(combined))
                                val profile =
                                    decoded.copy(
                                        apiKey =
                                            if (
                                                decoded.baseUrl.trimEnd('/') ==
                                                    old.baseUrl.trimEnd('/')
                                            )
                                                old.apiKey
                                            else ""
                                    )
                                validateProfile(profile, embedding = domain == "embedding_profiles")
                                existing.map { if (it.id == id) profile else it }
                            }
                            "delete" -> {
                                requireNotNull(old) { "Profile not found" }
                                require(
                                    domain != "llm_profiles" || settings.accumulationProfileId != id
                                ) {
                                    "Profile is referenced by memory accumulation"
                                }
                                existing.filterNot { it.id == id }
                            }
                            else -> error("Unsupported profile operation")
                        }
                    editor.putString(domain, json.encodeToString(next))
                }
                "plugins" -> {
                    val existing = plugins()
                    val next =
                        when (action) {
                            "install",
                            "create",
                            "update" -> {
                                val value = CompatibilityPlugin.parse(data.toString())
                                require(action == "update" || existing.none { it.id == value.id }) {
                                    "Plugin already installed; use update"
                                }
                                require(action != "update" || existing.any { it.id == value.id }) {
                                    "Plugin not installed"
                                }
                                resultId = value.id
                                existing.filterNot { it.id == value.id } + value
                            }
                            "uninstall",
                            "delete" -> {
                                require(existing.any { it.id == id }) { "Plugin not found" }
                                require(
                                    settings.compatibilityPluginId != id &&
                                        settings.llmProfiles.none { it.compatibilityPluginId == id }
                                ) {
                                    "Plugin is referenced; detach it from current and saved profiles first"
                                }
                                existing.filterNot { it.id == id }
                            }
                            else -> error("Unsupported plugin operation")
                        }
                    editor.putString("compatibility_plugins", json.encodeToString(next))
                }
                "mcp" -> {
                    val existing = settings.mcpServers
                    val targetId = id.ifBlank { McpServerConfig.BASE_ID }
                    val old = existing.firstOrNull { it.id == targetId }
                    val edits =
                        if (action == "patch")
                            buildJsonObject {
                                data.forEach { (key, value) ->
                                    when (key) {
                                        "baseMcpUrl" -> put("url", value)
                                        "baseMcpAuthType" -> put("authType", value)
                                        else -> error("Unknown MCP scalar field")
                                    }
                                }
                            }
                        else data
                    val servers =
                        when (action) {
                            "create" -> {
                                resultId = UUID.randomUUID().toString()
                                existing +
                                    json.decodeFromJsonElement<McpServerConfig>(
                                        JsonObject(
                                            data +
                                                mapOf(
                                                    "id" to JsonPrimitive(resultId),
                                                    "builtIn" to JsonPrimitive(false),
                                                )
                                        )
                                    )
                            }
                            "update",
                            "patch" -> {
                                requireNotNull(old) { "MCP server not found" }
                                val value =
                                    json.decodeFromJsonElement<McpServerConfig>(
                                        JsonObject(
                                            json.encodeToJsonElement(old).jsonObject +
                                                edits +
                                                mapOf(
                                                    "id" to JsonPrimitive(old.id),
                                                    "builtIn" to JsonPrimitive(old.builtIn),
                                                )
                                        )
                                    )
                                val boundValue =
                                    if (value.url.trimEnd('/') == old.url.trimEnd('/')) value
                                    else {
                                        changedOAuthEndpoints.add(old.id)
                                        value.copy(
                                            apiKey = "",
                                            headers = emptyMap(),
                                            oauth = value.oauth.copy(clientSecret = ""),
                                        )
                                    }
                                existing.map { if (it.id == targetId) boundValue else it }
                            }
                            "delete" -> {
                                requireNotNull(old)
                                require(!old.builtIn) { "The built-in MCP entry cannot be deleted" }
                                existing.filterNot { it.id == id }
                            }
                            else -> error("Unsupported MCP operation")
                        }
                    servers.forEach { CompatibilityPlugin.origin(it.url) }
                    editor.putString("mcp_servers", json.encodeToString(servers))
                    servers
                        .first { it.builtIn }
                        .let { base ->
                            editor
                                .putString("base_mcp_url", base.url)
                                .putString("base_mcp_auth_type", base.authType)
                                .putString("base_mcp_api_key", base.apiKey)
                                .putString("extra_mcp_config_json", base.extraConfigJson)
                        }
                }
                "history" -> {
                    require(action == "restore")
                    val record =
                        history()
                            .firstOrNull { it.jsonObject["revision"]?.jsonPrimitive?.content == id }
                            ?.jsonObject ?: error("Revision unavailable")
                    restore(editor, record["previous"]!!.jsonObject)
                }
                "tasks" -> {
                    val taskResult = TaskConfiguration.change(context, action, id, data)
                    editor.putString("task_change_marker", operationId)
                    resultId = taskResult
                }
                else -> {
                    require(action == "patch") { "Use patch for scalar settings" }
                    require(data.isNotEmpty()) { "No fields supplied" }
                    data.forEach { (name, value) ->
                        val field =
                            ConfigFields.byName[name] ?: error("Unknown/read-only field: $name")
                        require(field.domain == domain) { "Field is outside the requested domain" }
                        require(
                            name !in
                                setOf("baseUrl", "model", "apiProtocol", "compatibilityPluginId")
                        ) {
                            "Save a model profile and use config_activate to change the active endpoint"
                        }
                        ConfigPreferences.put(editor, field.key, field.decode(value))
                    }
                }
            }
            val result = buildJsonObject {
                val needsOverlay =
                    domain == "general" &&
                        data["floatingBallEnabled"]?.jsonPrimitive?.booleanOrNull == true &&
                        !com.phoneai.convo.assist.FloatingBallController.canDrawOverlays(context)
                put("status", if (needsOverlay) "needs_permission" else "saved")
                put("saved", true)
                if (needsOverlay)
                    put("permission", "android.settings.action.MANAGE_OVERLAY_PERMISSION")
                put("id", resultId)
                put("revision", revision + 1)
                put(
                    "effect",
                    "New settings are consumed at the next request boundary; Android permissions may still be required.",
                )
            }
            val operations =
                completed.entries.toList().takeLast(99).associate { it.toPair() } +
                    (operationId to result)
            editor.putString("__operations", JsonObject(operations).toString())
            check(editor.commit()) { "Configuration commit failed" }
            changedOAuthEndpoints.forEach {
                com.phoneai.convo.mcp.McpOAuthTokenStore.clear(context, it)
            }
            result
        }

    fun installPlugin(text: String, replace: Boolean = false): JsonObject {
        val plugin = CompatibilityPlugin.parse(text)
        return change(
            buildJsonObject {
                put("operationId", UUID.randomUUID().toString())
                put("expectedRevision", revision)
                put("domain", "plugins")
                put("action", if (replace) "update" else "install")
                put("data", json.encodeToJsonElement(plugin))
            }
        )
    }

    private fun profiles(domain: String): List<ModelProfile> =
        if (domain == "embedding_profiles") settings.embeddingProfiles else settings.llmProfiles

    /** Native settings save uses the same durable editor as agent operations. */
    fun saveConnectionDraft(
        profile: ModelProfile,
        servers: List<McpServerConfig>,
        expectedRevision: Long,
    ) =
        synchronized(ConfigPreferences.lock) {
            require(expectedRevision == revision) { "配置已被其他入口修改，请重新载入设置后保存" }
            validateProfile(profile)
            val editor = prefs.edit()
            editor
                .putString("url", profile.baseUrl)
                .putString("model", profile.model)
                .putString("key", profile.apiKey)
                .putString("api_protocol", profile.apiProtocol.name)
                .putString("compatibility_plugin", profile.compatibilityPluginId)
                .putInt("max_output_tokens", profile.maxOutputTokens)
                .putInt("max_tool_iterations", profile.maxToolIterations)
                .putString("system_prompt_version", profile.promptVersion)
                .putString("mcp_servers", json.encodeToString(servers))
            val base = servers.first { it.id == McpServerConfig.BASE_ID }
            editor
                .putString("base_mcp_url", base.url)
                .putString("base_mcp_auth_type", base.authType)
                .putString("base_mcp_api_key", base.apiKey)
                .putString("extra_mcp_config_json", base.extraConfigJson)
            check(editor.commit()) { "配置保存失败" }
        }

    private fun profileView(profile: ModelProfile): JsonObject =
        JsonObject(
            json.encodeToJsonElement(profile.copy(apiKey = "")).jsonObject.filterKeys {
                it != "apiKey"
            } + ("credentialConfigured" to JsonPrimitive(profile.apiKey.isNotBlank()))
        )

    private fun validateProfile(profile: ModelProfile, embedding: Boolean = false) {
        require(profile.name.isNotBlank()) { "Profile name required" }
        if (embedding && profile.provider == "local") return
        CompatibilityPlugin.origin(profile.baseUrl)
        require(profile.model.isNotBlank()) { "Model id required" }
        if (profile.apiProtocol == ApiProtocol.GEMINI) {
            require(
                profile.model.matches(Regex("[A-Za-z0-9][A-Za-z0-9._/-]*")) &&
                    profile.model.split('/').none { it == "." || it == ".." }
            ) {
                "Invalid Gemini model path"
            }
        }
        require(profile.maxOutputTokens in 0..1_000_000 && profile.maxToolIterations in 1..50)
        require(profile.promptVersion in setOf("full", "lean")) { "Unsupported prompt version" }
        if (profile.compatibilityPluginId.isNotBlank()) {
            require(!embedding) { "Compatibility plugins apply to chat models only" }
            require(
                plugin(profile.compatibilityPluginId)!!.matches(
                    ProtocolCodec.url(profile.baseUrl, profile.apiProtocol, profile.model)
                )
            ) {
                "Endpoint outside plugin scope"
            }
        }
    }

    private fun history(): JsonArray =
        json.parseToJsonElement(prefs.getString("__history", "[]")!!).jsonArray

    private fun restore(editor: android.content.SharedPreferences.Editor, saved: JsonObject) {
        val current = prefs.snapshot()
        // Restore user configuration, never installation identity or runtime progress.
        val keys =
            ConfigFields.byKey.keys +
                setOf(
                    "llm_profiles",
                    "embedding_profiles",
                    "mcp_servers",
                    "compatibility_plugins",
                    "key",
                    "short_term_memory_cloud_api_key",
                    "base_mcp_api_key",
                    "extra_mcp_config_json",
                )
        (current.keys + saved.keys)
            .filter { it in keys }
            .forEach { key ->
                val value = saved[key]
                val field = ConfigFields.byKey[key]
                val restored =
                    when {
                        value == null || value == JsonNull -> null
                        field != null -> field.decode(value)
                        else -> value.jsonPrimitive.content
                    }
                ConfigPreferences.put(editor, key, restored)
            }
    }

    private fun rejectCredentials(value: JsonElement, plugin: Boolean = false) {
        when (value) {
            is JsonObject ->
                value.forEach { (key, item) ->
                    require(!CredentialVault.sensitive(key)) {
                        "Use the local credential card for secrets"
                    }
                    if (key == "headers" && !plugin)
                        require(item.jsonObject.isEmpty()) {
                            "Configure MCP header values with the local credential card"
                        }
                    rejectCredentials(item, plugin)
                }
            is JsonArray -> value.forEach { rejectCredentials(it, plugin) }
            else -> Unit
        }
    }

    internal fun credentialTarget(target: String): String {
        val parts = target.split(':', limit = 2)
        val id = parts.getOrElse(1) { "" }
        return when (parts[0]) {
            "llm_profile" ->
                settings.llmProfiles.firstOrNull { it.id == id }?.baseUrl
                    ?: error("Profile not found")
            "embedding_profile" ->
                settings.embeddingProfiles.firstOrNull { it.id == id }?.baseUrl
                    ?: error("Profile not found")
            "active" -> settings.baseUrl
            "embedding" -> settings.shortTermMemoryCloudEmbeddingBaseUrl
            "mcp" ->
                settings.mcpServers.firstOrNull { it.id == id }?.url
                    ?: error("MCP server not found")
            else -> error("Unknown credential target")
        }
    }

    internal fun saveCredential(
        target: String,
        expectedEndpoint: String,
        value: String,
        field: String = "apiKey",
    ) =
        synchronized(ConfigPreferences.lock) {
            require(credentialTarget(target) == expectedEndpoint) {
                "Endpoint changed; request a new credential card"
            }
            require(value.isNotBlank() && !value.contains('\r') && !value.contains('\n')) {
                "Credential must be nonempty and single-line"
            }
            val id = target.substringAfter(':', "")
            when (target.substringBefore(':')) {
                "llm_profile" ->
                    settings.llmProfiles =
                        settings.llmProfiles.map {
                            if (it.id == id) it.copy(apiKey = value) else it
                        }
                "embedding_profile" ->
                    settings.embeddingProfiles =
                        settings.embeddingProfiles.map {
                            if (it.id == id) it.copy(apiKey = value) else it
                        }
                "active" -> settings.apiKey = value
                "embedding" -> settings.shortTermMemoryCloudEmbeddingApiKey = value
                "mcp" ->
                    settings.mcpServers =
                        settings.mcpServers.map {
                            if (it.id != id) it
                            else
                                when {
                                    field == "apiKey" -> it.copy(apiKey = value)
                                    field == "clientSecret" ->
                                        it.copy(oauth = it.oauth.copy(clientSecret = value))
                                    field == "extraConfigJson" -> {
                                        json.parseToJsonElement(value)
                                        it.copy(extraConfigJson = value)
                                    }
                                    field.startsWith("header:") ->
                                        it.copy(
                                            headers =
                                                it.headers +
                                                    (field.removePrefix("header:") to value)
                                        )
                                    else -> error("Unknown MCP credential field")
                                }
                        }
            }
        }

    suspend fun test(profileId: String, conversationId: String): JsonObject {
        val profile =
            if (profileId == "active") settings.currentProfile()
            else
                settings.llmProfiles.firstOrNull { it.id == profileId }
                    ?: error("Profile not found")
        validateProfile(profile)
        val fingerprint = fingerprint(profile)
        val client = LlmClient.fromProfile(context, profile)
        try {
            client.chat(
                buildJsonArray {
                    add(
                        buildJsonObject {
                            put("role", "user")
                            put("content", "Verify this PhoneAI model connection by replying OK.")
                        }
                    )
                },
                JsonArray(emptyList()),
                conversationId,
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            return buildJsonObject {
                put("status", "failed")
                put("stage", "generation")
                if (error is LlmHttpException) {
                    put("httpStatus", error.statusCode)
                    put("category", error.category)
                }
                put("message", "连接或生成验证失败，请检查地址、协议、模型与凭据；原活动配置保持不变。")
            }
        }
        prefs.edit().putString("__tested_$profileId", fingerprint).apply()
        return buildJsonObject {
            put("status", "verified")
            put("stage", "generation")
            put("id", profileId)
            put("revision", revision)
        }
    }

    fun activate(id: String, expectedRevision: Long): JsonObject =
        synchronized(ConfigPreferences.lock) {
            require(expectedRevision == revision) {
                "Configuration changed; read again before activation"
            }
            val profile =
                settings.llmProfiles.firstOrNull { it.id == id } ?: error("Profile not found")
            require(prefs.getString("__tested_$id", "") == fingerprint(profile)) {
                "Test this exact profile before activation"
            }
            val editor = prefs.edit()
            editor
                .putString("url", profile.baseUrl)
                .putString("model", profile.model)
                .putString("key", profile.apiKey)
                .putString("api_protocol", profile.apiProtocol.name)
                .putString("compatibility_plugin", profile.compatibilityPluginId)
                .putInt("max_output_tokens", profile.maxOutputTokens)
                .putInt("max_tool_iterations", profile.maxToolIterations)
                .putString("system_prompt_version", profile.promptVersion)
            check(editor.commit())
            buildJsonObject {
                put("status", "active_for_next_turn")
                put("id", id)
                put("revision", revision)
            }
        }

    private fun fingerprint(profile: ModelProfile): String {
        val value =
            json.encodeToString(profile) +
                profile.compatibilityPluginId
                    .takeIf { it.isNotBlank() }
                    ?.let { json.encodeToString(plugin(it)) }
                    .orEmpty()
        return java.security.MessageDigest.getInstance("SHA-256")
            .digest(value.toByteArray())
            .joinToString("") { "%02x".format(it) }
    }

    suspend fun testEmbedding(id: String): JsonObject {
        val profile =
            settings.embeddingProfiles.firstOrNull { it.id == id }
                ?: error("Embedding profile not found")
        validateProfile(profile, embedding = true)
        val verified =
            if (profile.provider == "local") {
                com.phoneai.convo.store.ShortTermMemoryStore.isModelAvailable(context)
            } else {
                try {
                    LlmClient.fromProfile(context, profile).verifyEmbedding()
                    true
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    false
                }
            }
        if (verified) prefs.edit().putString("__tested_embedding_$id", fingerprint(profile)).apply()
        return buildJsonObject {
            put("status", if (verified) "verified" else "failed")
            put(
                "stage",
                if (profile.provider == "local") "local_assets" else "embedding_generation",
            )
            put("id", id)
            put("revision", revision)
        }
    }

    fun activateEmbedding(id: String, expectedRevision: Long): JsonObject =
        synchronized(ConfigPreferences.lock) {
            require(expectedRevision == revision) {
                "Configuration changed; read again before activation"
            }
            val profile =
                settings.embeddingProfiles.firstOrNull { it.id == id }
                    ?: error("Embedding profile not found")
            require(prefs.getString("__tested_embedding_$id", "") == fingerprint(profile)) {
                "Test this embedding profile before activation"
            }
            check(
                prefs
                    .edit()
                    .putString("short_term_memory_embedding_provider", profile.provider)
                    .putString("short_term_memory_cloud_base_url", profile.baseUrl)
                    .putString("short_term_memory_cloud_model", profile.model)
                    .putString("short_term_memory_cloud_api_key", profile.apiKey)
                    .commit()
            )
            buildJsonObject {
                put("status", "saved_reindex_scheduled_if_enabled")
                put("id", id)
                put("revision", revision)
            }
        }
}

internal fun JsonObject.string(name: String): String =
    (get(name) as? JsonPrimitive)?.contentOrNull.orEmpty()
