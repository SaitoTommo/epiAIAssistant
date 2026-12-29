package com.phoneai.convo.config

import com.phoneai.convo.llm.ApiProtocol
import java.net.URI
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable data class EndpointPreset(val baseUrl: String, val modelsUrl: String = "")

@Serializable
data class CompatibilityPlugin(
    val schemaVersion: Int = 1,
    val id: String,
    val name: String,
    val version: String,
    val allowedOrigins: List<String>,
    val pathPrefixes: List<String> = listOf("/"),
    val headers: Map<String, String> = emptyMap(),
    val authMode: String = "protocol",
    val presets: Map<ApiProtocol, EndpointPreset> = emptyMap(),
) {
    fun validate(): CompatibilityPlugin = apply {
        require(schemaVersion == 1) { "Unsupported plugin schema version" }
        require(id.matches(Regex("[a-zA-Z0-9][a-zA-Z0-9._-]{0,79}"))) { "Invalid plugin id" }
        require(name.isNotBlank() && version.isNotBlank()) { "Plugin name/version required" }
        require(authMode in setOf("protocol", "bearer", "api-key", "google-api-key", "none")) {
            "Unsupported authentication mode"
        }
        require(
            allowedOrigins.isNotEmpty() && allowedOrigins.all { origin(it) == it.trimEnd('/') }
        ) {
            "Origins must include scheme and host only"
        }
        require(
            pathPrefixes.isNotEmpty() &&
                pathPrefixes.all { it.startsWith('/') && !it.contains("..") }
        ) {
            "Invalid plugin path prefix"
        }
        headers.forEach { (key, value) ->
            require(
                key.matches(Regex("[A-Za-z0-9-]+")) &&
                    key.lowercase() !in
                        setOf(
                            "authorization",
                            "x-api-key",
                            "x-goog-api-key",
                            "host",
                            "cookie",
                            "content-length",
                            "content-type",
                            "connection",
                        )
            ) {
                "Reserved/invalid plugin header: $key"
            }
            require(!value.contains('\r') && !value.contains('\n')) { "Invalid header value" }
            expand(value, variables)
        }
        presets.values.forEach {
            require(matches(it.baseUrl)) { "Preset outside plugin scope" }
            if (it.modelsUrl.isNotBlank())
                require(matches(it.modelsUrl)) { "Models URL outside plugin scope" }
        }
    }

    fun matches(url: String): Boolean =
        runCatching {
                val uri = URI(url)
                require(uri.path.split('/').none { it == "." || it == ".." }) {
                    "Endpoint path must be normalized"
                }
                allowedOrigins.any { origin(it) == origin(url) } &&
                    pathPrefixes.any { prefix ->
                        uri.path == prefix.trimEnd('/') ||
                            uri.path.startsWith(prefix.trimEnd('/') + "/")
                    }
            }
            .getOrDefault(false)

    fun requestHeaders(url: String, values: Map<String, String>): Map<String, String> {
        require(matches(url)) { "Plugin $id does not allow this endpoint" }
        return headers.mapValues { (_, value) -> expand(value, values) }
    }

    companion object {
        private val variables =
            setOf("appVersion", "installationId", "conversationId", "sessionId").associateWith {
                "value"
            }
        // Android uses ICU regex, which rejects an unescaped closing brace.
        // Escape both template delimiters rather than relying on JVM leniency.
        private val token = Regex("\\$\\{([^}]+)\\}")
        private val json = Json { ignoreUnknownKeys = false }

        fun parse(text: String): CompatibilityPlugin {
            require(text.toByteArray().size <= 262144) { "Plugin exceeds 256 KiB" }
            return json.decodeFromString<CompatibilityPlugin>(text).validate()
        }

        fun expand(value: String, variables: Map<String, String>): String {
            val result =
                token.replace(value) {
                    variables[it.groupValues[1]]
                        ?: error("Unknown/unavailable plugin variable: ${it.groupValues[1]}")
                }
            require(!result.contains('\r') && !result.contains('\n') && !result.contains("\${")) {
                "Invalid expanded header"
            }
            return result
        }

        fun origin(url: String): String {
            val uri = URI(url)
            require(
                uri.scheme in setOf("https", "http") &&
                    !uri.host.isNullOrBlank() &&
                    uri.userInfo == null &&
                    uri.query == null &&
                    uri.fragment == null
            ) {
                "Invalid endpoint URL"
            }
            return "${uri.scheme.lowercase()}://${uri.host.lowercase()}" +
                if (uri.port == -1) "" else ":${uri.port}"
        }
    }
}
