package com.phoneai.convo.llm

import com.phoneai.convo.config.CompatibilityPlugin
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.Assert.*
import org.junit.Test

class LlmTransportTest {
    @Test
    fun redirectsNeverForwardCredentialsOrSessionHeaders() = runBlocking {
        MockWebServer().use { origin ->
            MockWebServer().use { destination ->
                origin.enqueue(
                    MockResponse()
                        .setResponseCode(307)
                        .setHeader("Location", destination.url("/capture"))
                )
                destination.enqueue(MockResponse().setBody(chatResponse))
                try {
                    client(origin, ApiProtocol.CHAT_COMPLETIONS)
                        .chat(messages, JsonArray(emptyList()), "c")
                    fail("A redirect must require an explicit endpoint change")
                } catch (error: LlmHttpException) {
                    assertEquals(307, error.statusCode)
                    assertEquals("redirect_requires_explicit_endpoint", error.category)
                }
                assertNull(destination.takeRequest(200, TimeUnit.MILLISECONDS))
            }
        }
    }

    @Test
    fun providerErrorBodiesCannotEchoCredentialsIntoExceptions() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(
                MockResponse()
                    .setResponseCode(401)
                    .setBody("echo Authorization: Bearer test-credential")
            )
            try {
                client(server, ApiProtocol.CHAT_COMPLETIONS)
                    .chat(messages, JsonArray(emptyList()), "c")
                fail("Expected authentication failure")
            } catch (error: LlmHttpException) {
                assertEquals("authentication", error.category)
                assertFalse(error.toString().contains("test-credential"))
            }
        }
    }

    private val messages =
        Json.parseToJsonElement("""[{"role":"user","content":"test"}]""").jsonArray

    @Test
    fun sharedClientKeepsConcurrentConversationHeadersSeparate() = runBlocking {
        MockWebServer().use { server ->
            repeat(3) { server.enqueue(MockResponse().setBody(chatResponse)) }
            val client = client(server, ApiProtocol.CHAT_COMPLETIONS)
            awaitAll(
                async { client.chat(messages, JsonArray(emptyList()), "conversation-a") },
                async { client.chat(messages, JsonArray(emptyList()), "conversation-b") },
            )
            client.chat(messages, JsonArray(emptyList()), "conversation-a")
            val requests = List(3) { server.takeRequest(5, TimeUnit.SECONDS)!! }
            val sessions = requests.map { it.getHeader("x-provider-session")!! }
            assertEquals(2, sessions.distinct().size)
            assertEquals(2, sessions.count { it.endsWith(":conversation-a") })
            assertEquals(1, sessions.count { it.endsWith(":conversation-b") })
            requests.forEach {
                assertEquals("Bearer test-credential", it.getHeader("Authorization"))
                assertTrue(it.getHeader("User-Agent")!!.startsWith("PhoneAI/"))
                assertEquals("/v1/chat/completions", it.path)
            }
        }
    }

    @Test
    fun everyProtocolUsesItsPathAndNormalizesTheReply() = runBlocking {
        val fixtures =
            mapOf(
                ApiProtocol.CHAT_COMPLETIONS to chatResponse,
                ApiProtocol.RESPONSES to
                    """{"status":"completed","output":[{"type":"message","role":"assistant","content":[{"type":"output_text","text":"OK"}]}]}""",
                ApiProtocol.ANTHROPIC to
                    """{"stop_reason":"end_turn","content":[{"type":"text","text":"OK"}]}""",
                ApiProtocol.GEMINI to
                    """{"candidates":[{"finishReason":"STOP","content":{"role":"model","parts":[{"text":"OK"}]}}]}""",
            )
        for ((protocol, response) in fixtures) {
            MockWebServer().use { server ->
                server.enqueue(MockResponse().setBody(response))
                assertEquals(
                    "OK",
                    client(server, protocol).chat(messages, JsonArray(emptyList()), "c").content,
                )
                val request = server.takeRequest(5, TimeUnit.SECONDS)!!
                assertEquals(
                    if (protocol == ApiProtocol.GEMINI) "/v1/models/test-model:generateContent"
                    else "/v1${protocol.suffix}",
                    request.path,
                )
                // The compatibility plugin overrides native authentication consistently.
                assertEquals("Bearer test-credential", request.getHeader("Authorization"))
                assertNull(request.getHeader("x-api-key"))
                assertNull(request.getHeader("x-goog-api-key"))
            }
        }
    }

    @Test
    fun nativeAuthenticationWorksWithoutACompatibilityPlugin() = runBlocking {
        for ((protocol, header) in
            listOf(ApiProtocol.ANTHROPIC to "x-api-key", ApiProtocol.GEMINI to "x-goog-api-key")) {
            MockWebServer().use { server ->
                server.enqueue(MockResponse().setBody("""{"data":[]}"""))
                LlmClient(server.url("/v1").toString(), "test-credential", "m", protocol = protocol)
                    .listModels()
                val request = server.takeRequest(5, TimeUnit.SECONDS)!!
                assertEquals("test-credential", request.getHeader(header))
                assertNull(request.getHeader("x-provider-session"))
                assertNull(request.getHeader("Authorization"))
                if (protocol == ApiProtocol.ANTHROPIC)
                    assertEquals("2023-06-01", request.getHeader("anthropic-version"))
            }
        }
    }

    @Test
    fun cancellationDoesNotWaitForTheReadTimeout() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
            val started = System.nanoTime()
            val operation = async {
                client(server, ApiProtocol.CHAT_COMPLETIONS)
                    .chat(messages, JsonArray(emptyList()), "c")
            }
            assertNotNull(withContext(Dispatchers.IO) { server.takeRequest(5, TimeUnit.SECONDS) })
            operation.cancelAndJoin()
            assertTrue(TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - started) < 5)
        }
    }

    private fun client(server: MockWebServer, protocol: ApiProtocol): LlmClient {
        val origin = server.url("/").toString().trimEnd('/')
        val plugin =
            CompatibilityPlugin(
                    id = "test",
                    name = "Local transport test",
                    version = "1",
                    allowedOrigins = listOf(origin),
                    authMode = "bearer",
                    headers = mapOf("x-provider-session" to "\${sessionId}"),
                )
                .validate()
        return LlmClient(
            server.url("/v1").toString(),
            "test-credential",
            "test-model",
            protocol = protocol,
            pluginSnapshot = plugin,
        )
    }

    companion object {
        private const val chatResponse =
            """{"choices":[{"finish_reason":"stop","message":{"role":"assistant","content":"OK"}}]}"""
    }
}
