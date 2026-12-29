package com.phoneai.convo.mcp

import android.content.Context
import android.util.Log
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.defaultRequest
import io.ktor.client.plugins.sse.SSE
import io.ktor.http.HttpHeaders
import io.modelcontextprotocol.kotlin.sdk.client.Client
import io.modelcontextprotocol.kotlin.sdk.client.mcpStreamableHttp
import io.modelcontextprotocol.kotlin.sdk.types.CallToolResult
import io.modelcontextprotocol.kotlin.sdk.types.ListPromptsRequest
import io.modelcontextprotocol.kotlin.sdk.types.ListPromptsResult
import io.modelcontextprotocol.kotlin.sdk.types.ListResourceTemplatesRequest
import io.modelcontextprotocol.kotlin.sdk.types.ListResourceTemplatesResult
import io.modelcontextprotocol.kotlin.sdk.types.ListResourcesRequest
import io.modelcontextprotocol.kotlin.sdk.types.ListResourcesResult
import io.modelcontextprotocol.kotlin.sdk.types.ListToolsResult
import io.modelcontextprotocol.kotlin.sdk.types.McpJson
import io.modelcontextprotocol.kotlin.sdk.types.ReadResourceRequest
import io.modelcontextprotocol.kotlin.sdk.types.ReadResourceRequestParams
import io.modelcontextprotocol.kotlin.sdk.types.TextResourceContents
import com.phoneai.base.BaseEventLog
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.IOException

class McpBridge(
    private val servers: List<McpServerConfig> = listOf(McpServerConfig.base()),
    private val context: Context? = null,
) {
    private data class Runtime(
        val config: McpServerConfig,
        val http: HttpClient,
        val client: Client,
    )

    private data class ToolRoute(
        val runtime: Runtime,
        val actualName: String,
    )

    private val runtimes = mutableListOf<Runtime>()
    private val toolRoutes = mutableMapOf<String, ToolRoute>()

    suspend fun connectAll(onProgress: (String) -> Unit = {}) {
        close()
        record("MCP 初始化：检查 ${servers.size} 个配置")
        servers.filterNot { it.enabled && it.url.isNotBlank() }.forEach { server ->
            val reason = if (!server.enabled) "已禁用" else "URL 为空"
            record("MCP 跳过 ${server.alias.ifBlank { server.id }}：$reason")
        }
        val enabledServers = servers.filter { it.enabled && it.url.isNotBlank() }
        require(enabledServers.isNotEmpty()) {
            record("MCP 初始化失败：没有启用且配置 URL 的服务器")
            "No enabled MCP servers configured"
        }
        onProgress("正在连接 ${enabledServers.size} 个 MCP 服务…")
        for (server in enabledServers) {
            val alias = server.alias.ifBlank { server.id }
            var http: HttpClient? = null
            try {
                val resolved = resolveAuth(server)
                val clientHttp = httpClient(resolved)
                http = clientHttp
                onProgress("连接${alias} MCP…")
                record("MCP 加载：开始连接 $alias（${resolved.url}，${if (resolved.builtIn) "内置" else "第三方"}）")
                val client = clientHttp.mcpStreamableHttp(url = resolved.url)
                runtimes.add(Runtime(resolved, clientHttp, client))
                record("MCP 加载：已连接 $alias")
            } catch (e: Exception) {
                http?.close()
                val message = e.message.orEmpty().ifBlank { e.javaClass.simpleName }
                record("MCP 加载失败：$alias（${message.take(300)}）")
                if (server.builtIn) throw e
                record("MCP 跳过第三方服务 $alias，继续初始化其他服务")
            }
        }
        require(runtimes.isNotEmpty()) {
            record("MCP 初始化失败：没有服务器连接成功")
            "No MCP servers connected"
        }
        onProgress("MCP 服务连接完成，正在发现工具…")
        record("MCP 初始化完成：已连接 ${runtimes.size}/${enabledServers.size} 个服务")
    }

    suspend fun connect(url: String = McpServerConfig.DEFAULT_BASE_URL): Client {
        val base = McpServerConfig.base(url)
        close()
        val resolved = resolveAuth(base)
        val http = httpClient(resolved)
        val client = http.mcpStreamableHttp(url = resolved.url)
        runtimes.add(Runtime(resolved, http, client))
        return client
    }

    fun client(): Client =
        runtimes.firstOrNull { it.config.id == McpServerConfig.BASE_ID }?.client
            ?: runtimes.firstOrNull()?.client
            ?: error("not connected - call connectAll() first")

    suspend fun listToolRefs(onProgress: (String) -> Unit = {}): List<McpToolRef> {
        if (runtimes.isEmpty()) connectAll(onProgress)
        return listToolRefsFromConnectedRuntimes(onProgress)
    }

    suspend fun callTool(exposedName: String, arguments: Map<String, JsonElement>): CallToolResult =
        retryMcpOperation("tool $exposedName") {
            val route = resolveRoute(exposedName)
            route.runtime.client.callTool(name = route.actualName, arguments = arguments)
        }

    suspend fun readResource(uri: String): String =
        retryMcpOperation("resource $uri") {
            readResourceOnce(uri)
        }

    suspend fun listResourcesCatalog(): String {
        if (runtimes.isEmpty()) connectAll()
        return retryMcpOperation("list resources") {
            listResourcesCatalogOnce()
        }
    }

    suspend fun listResourceDescriptors(
        serverId: String = McpServerConfig.BASE_ID,
    ): List<McpResourceDescriptor> {
        if (runtimes.isEmpty()) connectAll()
        return retryMcpOperation("list resources for $serverId") {
            val runtime = runtimes.firstOrNull { it.config.id == serverId }
                ?: error("MCP server is not connected: $serverId")
            val element = McpJson.encodeToJsonElement(
                ListResourcesResult.serializer(),
                runtime.client.listResources(ListResourcesRequest()),
            )
            val resources = element.jsonObject["resources"] as? JsonArray ?: return@retryMcpOperation emptyList()
            resources.mapNotNull { item ->
                val obj = item as? JsonObject ?: return@mapNotNull null
                val uri = obj["uri"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                McpResourceDescriptor(
                    uri = uri,
                    name = obj["name"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                        ?: uri.substringAfterLast('/').ifBlank { uri },
                    description = obj["description"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    mimeType = obj["mimeType"]?.jsonPrimitive?.contentOrNull
                        ?: obj["mime_type"]?.jsonPrimitive?.contentOrNull
                        ?: "text/plain",
                )
            }
        }
    }

    private suspend fun <T> retryMcpOperation(label: String, block: suspend () -> T): T {
        return try {
            block()
        } catch (first: Exception) {
            if (!isRecoverableMcpError(first)) throw first
            Log.w(TAG, "McpBridge.$label failed recoverably; reconnecting MCP runtimes: ${first.message}", first)
            reconnectAndRefreshTools()
            try {
                block()
            } catch (second: Exception) {
                throw IllegalStateException(
                    "MCP 连接已中断并已尝试自动重连，但 $label 重试仍失败：${second.message}",
                    second,
                )
            }
        }
    }

    private suspend fun readResourceOnce(uri: String): String {
        var lastError: Exception? = null
        for (runtime in runtimes) {
            try {
                Log.i(TAG, "McpBridge.readResource: ${runtime.config.alias} uri=$uri")
                val r = runtime.client.readResource(ReadResourceRequest(ReadResourceRequestParams(uri = uri)))
                return r.contents.joinToString { (it as? TextResourceContents)?.text ?: "" }
            } catch (e: Exception) {
                lastError = e
            }
        }
        throw lastError ?: IllegalStateException("No MCP server available for $uri")
    }

    private suspend fun listResourcesCatalogOnce(): String {
        val lines = mutableListOf<String>()
        for (runtime in runtimes) {
            lines.add("server=${runtime.config.alias} id=${runtime.config.id}")
            val resources = runCatching {
                resourceCatalogItems(
                    McpJson.encodeToJsonElement(
                        ListResourcesResult.serializer(),
                        runtime.client.listResources(ListResourcesRequest()),
                    ),
                    key = "resources",
                    kind = "resource",
                )
            }.getOrElse { listOf("  resources error: ${it.message}") }
            val templates = runCatching {
                resourceCatalogItems(
                    McpJson.encodeToJsonElement(
                        ListResourceTemplatesResult.serializer(),
                        runtime.client.listResourceTemplates(ListResourceTemplatesRequest()),
                    ),
                    key = "resourceTemplates",
                    kind = "resource_template",
                )
            }.getOrElse { listOf("  resource templates error: ${it.message}") }

            lines.addAll(if (resources.isEmpty()) listOf("  resources: (none)") else resources)
            lines.addAll(if (templates.isEmpty()) listOf("  resource templates: (none)") else templates)
        }
        return lines.joinToString("\n")
    }

    private fun resolveRoute(exposedName: String): ToolRoute {
        toolRoutes[exposedName]?.let { return it }
        val runtime = runtimes.firstOrNull()
            ?: error("not connected - call connectAll() first")
        Log.w(TAG, "McpBridge.resolveRoute: route cache miss for $exposedName; using first runtime")
        return ToolRoute(runtime, exposedName)
    }

    private suspend fun reconnectAndRefreshTools() {
        connectAll()
        listToolRefsFromConnectedRuntimes()
    }

    private suspend fun listToolRefsFromConnectedRuntimes(
        onProgress: (String) -> Unit = {},
    ): List<McpToolRef> {
        toolRoutes.clear()
        val refs = mutableListOf<McpToolRef>()
        val usedNames = mutableSetOf<String>()
        for (runtime in runtimes.toList()) {
            val alias = runtime.config.alias.ifBlank { runtime.config.id }
            onProgress("注册${alias}mcp工具…")
            record("MCP 工具注册：开始读取 $alias 的工具列表")
            val listed = try {
                runtime.client.listTools()
            } catch (e: Exception) {
                val message = e.message.orEmpty().ifBlank { e.javaClass.simpleName }
                record("MCP 工具注册失败：$alias（${message.take(300)}）")
                if (runtime.config.builtIn) throw e
                record("MCP 工具注册：跳过第三方服务 $alias，保留其他 MCP 工具")
                continue
            }
            for (tool in listed.tools) {
                val baseName = if (runtime.config.id == McpServerConfig.BASE_ID) {
                    tool.name
                } else {
                    "${safeToolPrefix(runtime.config.alias)}__${tool.name}"
                }
                val exposedName = uniqueToolName(baseName, usedNames)
                usedNames.add(exposedName)
                toolRoutes[exposedName] = ToolRoute(runtime, tool.name)
                refs.add(McpToolRef(runtime.config, tool, exposedName))
            }
            record("MCP 工具注册完成：$alias，注册 ${listed.tools.size} 个工具")
        }
        record("MCP 工具注册总计：${refs.size} 个工具")
        return refs
    }

    private fun isRecoverableMcpError(error: Throwable): Boolean {
        val chain = generateSequence(error as Throwable?) { it.cause }.toList()
        if (chain.any { it is CancellationException }) return false
        if (chain.any { it is IOException }) return true

        val joined = chain.joinToString("\n") { it.message.orEmpty() }.lowercase()
        if (joined.isBlank()) return false
        if (NON_RECOVERABLE_HTTP.any { joined.contains(it) }) return false

        return RECOVERABLE_MCP_PATTERNS.any { joined.contains(it) } ||
            RECOVERABLE_HTTP_STATUS.any { joined.contains(it) }
    }

    suspend fun inspectServer(config: McpServerConfig): McpServerInfo {
        val resolved = resolveAuth(config)
        val http = httpClient(resolved)
        return try {
            val client = http.mcpStreamableHttp(url = resolved.url)
            val errors = mutableListOf<String>()
            val tools = runCatching { listToolsText(client) }
                .getOrElse { errors.add("tools: ${it.message}"); emptyList() }
            val resourceInfo = runCatching { listResourcesText(client) }
                .getOrElse { errors.add("resources: ${it.message}"); emptyList() }
            val templates = runCatching { listResourceTemplatesText(client) }
                .getOrElse { errors.add("resource templates: ${it.message}"); emptyList() }
            val prompts = runCatching { listPromptsText(client) }
                .getOrElse { errors.add("prompts: ${it.message}"); emptyList() }
            client.close()
            val skills = (resourceInfo + templates).filter { it.contains("skill://") }
            val resources = resourceInfo.filterNot { it.contains("skill://") }
            McpServerInfo(
                tools = tools,
                skills = skills,
                resources = resources,
                resourceTemplates = templates.filterNot { it.contains("skill://") },
                prompts = prompts,
                errors = errors,
            )
        } catch (e: Exception) {
            McpServerInfo(errors = listOf(e.message ?: "connect failed"))
        } finally {
            http.close()
        }
    }

    suspend fun close() {
        for (runtime in runtimes) {
            runCatching { runtime.client.close() }
            runtime.http.close()
        }
        runtimes.clear()
        toolRoutes.clear()
    }

    private fun httpClient(server: McpServerConfig): HttpClient =
        HttpClient(CIO) {
            install(SSE)
            defaultRequest {
                configuredHeaders(server).forEach { (name, value) ->
                    if (name.isNotBlank() && value.isNotBlank()) headers.append(name, value)
                }
            }
        }

    private suspend fun resolveAuth(server: McpServerConfig): McpServerConfig {
        val configured = withAdvancedConfig(server)
        if (configured.authType != McpServerConfig.AUTH_OAUTH || context == null) return configured
        val token = McpOAuthClient.accessToken(context, configured) ?: return configured
        return configured.copy(authType = "bearer", apiKey = token)
    }

    private fun withAdvancedConfig(server: McpServerConfig): McpServerConfig {
        val advanced = runCatching { Json.parseToJsonElement(server.extraConfigJson).jsonObject }
            .getOrNull() ?: return server
        val headers = advanced["headers"]
            ?.jsonObject
            ?.mapValues { it.value.jsonPrimitive.contentOrNull.orEmpty() }
            .orEmpty()
        val oauth = advanced["oauth"]?.jsonObject
        if (headers.isEmpty() && oauth == null) return server
        val configuredOAuth = server.oauth.copy(
            authorizationUrl = oauth?.get("authorizationUrl")?.jsonPrimitive?.contentOrNull
                ?: oauth?.get("authorization_url")?.jsonPrimitive?.contentOrNull
                ?: server.oauth.authorizationUrl,
            tokenUrl = oauth?.get("tokenUrl")?.jsonPrimitive?.contentOrNull
                ?: oauth?.get("token_url")?.jsonPrimitive?.contentOrNull
                ?: server.oauth.tokenUrl,
            clientId = oauth?.get("clientId")?.jsonPrimitive?.contentOrNull
                ?: oauth?.get("client_id")?.jsonPrimitive?.contentOrNull
                ?: server.oauth.clientId,
            clientSecret = oauth?.get("clientSecret")?.jsonPrimitive?.contentOrNull
                ?: oauth?.get("client_secret")?.jsonPrimitive?.contentOrNull
                ?: server.oauth.clientSecret,
            scopes = oauth?.get("scopes")?.jsonPrimitive?.contentOrNull ?: server.oauth.scopes,
            redirectUri = oauth?.get("redirectUri")?.jsonPrimitive?.contentOrNull
                ?: oauth?.get("redirect_uri")?.jsonPrimitive?.contentOrNull
                ?: server.oauth.redirectUri,
        )
        return server.copy(headers = server.headers + headers, oauth = configuredOAuth)
    }

    private fun configuredHeaders(server: McpServerConfig): Map<String, String> {
        val headers = linkedMapOf<String, String>()
        when (server.authType) {
            "bearer" -> if (server.apiKey.isNotBlank()) {
                headers[HttpHeaders.Authorization] = "Bearer ${server.apiKey}"
            }
            "api_key" -> if (server.apiKey.isNotBlank()) headers["X-API-Key"] = server.apiKey
        }
        headers.putAll(server.headers)
        val advancedHeaders = runCatching {
            Json.parseToJsonElement(server.extraConfigJson)
                .jsonObject["headers"]
                ?.jsonObject
                ?.mapValues { it.value.jsonPrimitive.contentOrNull.orEmpty() }
                .orEmpty()
        }.getOrDefault(emptyMap())
        headers.putAll(advancedHeaders)
        return headers
    }

    private suspend fun listToolsText(client: Client): List<String> =
        resultItems(McpJson.encodeToJsonElement(ListToolsResult.serializer(), client.listTools()), "tools")

    private suspend fun listResourcesText(client: Client): List<String> =
        resultItems(McpJson.encodeToJsonElement(ListResourcesResult.serializer(), client.listResources(ListResourcesRequest())), "resources")

    private suspend fun listResourceTemplatesText(client: Client): List<String> =
        resultItems(McpJson.encodeToJsonElement(ListResourceTemplatesResult.serializer(), client.listResourceTemplates(ListResourceTemplatesRequest())), "resourceTemplates")

    private suspend fun listPromptsText(client: Client): List<String> =
        resultItems(McpJson.encodeToJsonElement(ListPromptsResult.serializer(), client.listPrompts(ListPromptsRequest())), "prompts")

    private fun resultItems(element: JsonElement, key: String): List<String> {
        val array = element.jsonObject[key] as? JsonArray ?: return emptyList()
        return array.mapNotNull { item ->
            val obj = item as? JsonObject ?: return@mapNotNull item.toString()
            val name = obj["name"]?.jsonPrimitive?.contentOrNull
            val uri = obj["uri"]?.jsonPrimitive?.contentOrNull
            val description = obj["description"]?.takeIf { it.jsonPrimitive.contentOrNull?.isNotBlank() == true }
                ?.jsonPrimitive
                ?.contentOrNull
            listOfNotNull(name ?: uri, description)
                .joinToString(" - ")
                .ifBlank { obj.toString() }
        }
    }

    private fun resourceCatalogItems(element: JsonElement, key: String, kind: String): List<String> {
        val array = element.jsonObject[key] as? JsonArray ?: return emptyList()
        return array.mapNotNull { item ->
            val obj = item as? JsonObject ?: return@mapNotNull "  $kind ${item}"
            val uri = obj["uri"]?.jsonPrimitive?.contentOrNull
                ?: obj["uriTemplate"]?.jsonPrimitive?.contentOrNull
                ?: obj["uri_template"]?.jsonPrimitive?.contentOrNull
            val name = obj["name"]?.jsonPrimitive?.contentOrNull
            val description = obj["description"]?.jsonPrimitive?.contentOrNull
            val mimeType = obj["mimeType"]?.jsonPrimitive?.contentOrNull
                ?: obj["mime_type"]?.jsonPrimitive?.contentOrNull
            val parts = listOfNotNull(
                uri?.let { "uri=$it" },
                name?.let { "name=$it" },
                mimeType?.let { "mime=$it" },
                description?.let { "description=$it" },
            )
            "  $kind ${parts.joinToString(" ")}".takeIf { parts.isNotEmpty() }
        }
    }

    private fun safeToolPrefix(alias: String): String {
        val clean = alias.lowercase()
            .replace(Regex("[^a-z0-9_]+"), "_")
            .trim('_')
        return if (clean.isBlank()) "mcp" else clean.take(24)
    }

    private fun uniqueToolName(baseName: String, usedNames: Set<String>): String {
        val clean = baseName.replace(Regex("[^A-Za-z0-9_-]+"), "_").take(60)
        if (clean !in usedNames) return clean
        var index = 2
        while ("${clean}_$index" in usedNames) index++
        return "${clean}_$index"
    }

    private fun record(message: String) {
        Log.i(TAG, message)
        BaseEventLog.add(message)
    }

    companion object {
        private const val TAG = "PhoneAI-Convo"

        private val NON_RECOVERABLE_HTTP = listOf(
            "http 400",
            "http 401",
            "http 403",
            "http 404",
            "bad request",
            "unauthorized",
            "forbidden",
        )

        private val RECOVERABLE_HTTP_STATUS = listOf(
            "http 408",
            "http 409",
            "http 425",
            "http 429",
            "http 500",
            "http 502",
            "http 503",
            "http 504",
            "http 520",
            "http 522",
            "http 524",
        )

        private val RECOVERABLE_MCP_PATTERNS = listOf(
            "not connected - call connectall() first",
            "no mcp server available",
            "no mcp servers connected",
            "route cache miss",
            "session not found",
            "session expired",
            "session closed",
            "session invalid",
            "session missing",
            "streamable http error",
            "-32000",
            "connection refused",
            "failed to connect",
            "connect timed out",
            "connection timed out",
            "timeout",
            "socket closed",
            "connection reset",
            "broken pipe",
            "eof",
            "unexpected end",
            "network is unreachable",
            "host is unreachable",
            "disconnected",
            "closed channel",
        )
    }
}
