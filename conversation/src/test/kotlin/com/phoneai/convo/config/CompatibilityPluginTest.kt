package com.phoneai.convo.config

import com.phoneai.convo.llm.ApiProtocol
import org.junit.Assert.*
import org.junit.Test

class CompatibilityPluginTest {
    @Test
    fun expandsAllTemplateVariablesAndPreservesLiteralText() {
        val result =
            CompatibilityPlugin.expand(
                "PhoneAI/\${appVersion} \${installationId}:\${conversationId} session=\${sessionId}",
                mapOf(
                    "appVersion" to "dev",
                    "installationId" to "install",
                    "conversationId" to "chat",
                    "sessionId" to "install:chat",
                ),
            )
        assertEquals("PhoneAI/dev install:chat session=install:chat", result)
        assertEquals("literal {braces}", CompatibilityPlugin.expand("literal {braces}", emptyMap()))
    }

    private fun plugin(
        headers: Map<String, String> = mapOf("x-provider-session" to "\${sessionId}")
    ) =
        CompatibilityPlugin(
            id = "test",
            name = "Test",
            version = "1",
            allowedOrigins = listOf("https://example.test"),
            pathPrefixes = listOf("/inference/go"),
            headers = headers,
            presets =
                mapOf(
                    ApiProtocol.RESPONSES to
                        EndpointPreset("https://example.test/inference/go/openai/v1")
                ),
        )

    @Test
    fun originAndPathMatchingCannotLeakRulesToAnotherHostOrSiblingPath() {
        val value = plugin().validate()
        assertTrue(value.matches("https://example.test/inference/go/openai/v1/responses"))
        assertFalse(value.matches("https://example.test.evil/inference/go/openai/v1/responses"))
        assertFalse(value.matches("https://example.test/inference/go-other/responses"))
        assertFalse(value.matches("http://example.test/inference/go/responses"))
    }

    @Test
    fun conversationHeaderIsStableAndDifferentForAnotherConversation() {
        val value = plugin().validate()
        val url = "https://example.test/inference/go/openai/v1/responses"
        val first = value.requestHeaders(url, mapOf("sessionId" to "install:conversation-a"))
        assertEquals(
            first,
            value.requestHeaders(url, mapOf("sessionId" to "install:conversation-a")),
        )
        assertNotEquals(
            first,
            value.requestHeaders(url, mapOf("sessionId" to "install:conversation-b")),
        )
    }

    @Test
    fun secretsAndTransportHeadersAreNotAllowedInManifests() {
        for (header in listOf("Authorization", "x-api-key", "Host", "Content-Length", "Cookie")) {
            assertThrows(IllegalArgumentException::class.java) {
                plugin(mapOf(header to "value")).validate()
            }
        }
    }

    @Test
    fun malformedAndUnknownVariablesFailBeforeSending() {
        assertThrows(IllegalStateException::class.java) {
            plugin(mapOf("X-Test" to "\${unknown}")).validate()
        }
        assertThrows(IllegalArgumentException::class.java) {
            plugin(mapOf("X-Test" to "value\r\nInjected: yes")).validate()
        }
        assertThrows(IllegalArgumentException::class.java) {
            CompatibilityPlugin.parse(" ".repeat(262145))
        }
        assertThrows(IllegalArgumentException::class.java) {
            plugin().copy(schemaVersion = 9).validate()
        }
    }
}
