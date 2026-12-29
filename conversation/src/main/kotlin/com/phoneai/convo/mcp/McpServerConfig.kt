package com.phoneai.convo.mcp

import kotlinx.serialization.Serializable
import java.util.UUID

@Serializable
data class McpOAuthConfig(
    val authorizationUrl: String = "",
    val tokenUrl: String = "",
    val clientId: String = "",
    val clientSecret: String = "",
    val scopes: String = "",
    val redirectUri: String = "phoneai://oauth/callback",
)

@Serializable
data class McpServerConfig(
    val id: String,
    val alias: String,
    val url: String,
    val authType: String = "none",
    val apiKey: String = "",
    val headers: Map<String, String> = emptyMap(),
    val oauth: McpOAuthConfig = McpOAuthConfig(),
    val extraConfigJson: String = "{}",
    val builtIn: Boolean = false,
    val enabled: Boolean = true,
) {
    companion object {
        const val AUTH_NONE = "none"
        const val AUTH_HEADERS = "headers"
        const val AUTH_OAUTH = "oauth"

        const val BASE_ID = "base"
        const val DEFAULT_BASE_URL = "http://127.0.0.1:8765/mcp"

        fun base(
            url: String = DEFAULT_BASE_URL,
            authType: String = "none",
            apiKey: String = "",
            extraConfigJson: String = "{}",
        ) = McpServerConfig(
            id = BASE_ID,
            alias = "Base",
            url = url.ifBlank { DEFAULT_BASE_URL },
            authType = authType.ifBlank { "none" },
            apiKey = apiKey,
            extraConfigJson = extraConfigJson.ifBlank { "{}" },
            builtIn = true,
            enabled = true,
        )

        fun external(alias: String = "New MCP") = McpServerConfig(
            id = UUID.randomUUID().toString(),
            alias = alias,
            url = "",
            extraConfigJson = "{}",
        )
    }
}

data class McpToolRef(
    val server: McpServerConfig,
    val tool: io.modelcontextprotocol.kotlin.sdk.types.Tool,
    val exposedName: String,
)

data class McpServerInfo(
    val tools: List<String> = emptyList(),
    val skills: List<String> = emptyList(),
    val resources: List<String> = emptyList(),
    val resourceTemplates: List<String> = emptyList(),
    val prompts: List<String> = emptyList(),
    val errors: List<String> = emptyList(),
)

data class McpResourceDescriptor(
    val uri: String,
    val name: String,
    val description: String = "",
    val mimeType: String = "text/plain",
)
