package com.phoneai.convo.accumulation

import android.content.Context
import android.util.Log
import com.phoneai.convo.llm.AppSettings
import com.phoneai.convo.mcp.BaseMcpSupport
import com.phoneai.convo.mcp.McpBridge
import com.phoneai.convo.mcp.McpServerConfig
import io.modelcontextprotocol.kotlin.sdk.types.CallToolResult
import io.modelcontextprotocol.kotlin.sdk.types.TextContent
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Narrow helper for the distiller's only remote touchpoint: the local Base
 *  MCP server's skill tools/resources. Wakes the host service on a connection
 *  failure and retries once (mirrors Agent's recovery), but NEVER throws the
 *  run down — a skill step failing is reported to the model and the run can
 *  still complete its memory work. */
class SkillBridge(private val context: Context) {
    private val json = Json { ignoreUnknownKeys = true }
    private val bridgeRef = AtomicReference<McpBridge?>(null)

    private fun bridge(): McpBridge = bridgeRef.get() ?: synchronized(this) {
        bridgeRef.get() ?: McpBridge(
            listOf(McpServerConfig.base(settings().baseMcpUrl, settings().baseMcpAuthType, settings().baseMcpApiKey)),
            context,
        ).also { bridgeRef.set(it) }
    }

    /** Returns the tool's text payload (JSON in practice). Throws only when the
     *  call still fails after wake+retry — callers map that to an error result. */
    suspend fun callTool(name: String, arguments: Map<String, JsonElement>): String = withContext(Dispatchers.IO) {
        val bridge = bridge()
        val text = try {
            toolText(bridge.callTool(name, arguments))
        } catch (first: Exception) {
            Log.w(TAG, "skill tool $name failed (${first.message}); waking Base and retrying once")
            BaseMcpSupport.connectWithWake(context, bridge)
            toolText(bridge.callTool(name, arguments))
        }
        Log.i(TAG, "skill tool $name → ${text.take(200)}")
        text
    }

    /** Existing skill ids from skill://skills/index.json; empty when the index
     *  is unreachable — a missing pre-check must not block creation attempts
     *  (the server still refuses built-ins and, with overwrite=false, collisions). */
    suspend fun existingSkillNames(): Set<String> = runCatching {
        withContext(Dispatchers.IO) {
            val raw = readResource(SKILLS_INDEX_URI)
            json.parseToJsonElement(raw).jsonObject["skills"]?.jsonArray
                ?.mapNotNull { it.jsonObject["id"]?.jsonPrimitive?.content }
                ?.toSet().orEmpty()
        }
    }.getOrElse {
        Log.w(TAG, "skill index unavailable: ${it.message}")
        emptySet()
    }

    suspend fun readResource(uri: String): String {
        val bridge = bridge()
        return try {
            bridge.readResource(uri)
        } catch (first: Exception) {
            BaseMcpSupport.connectWithWake(context, bridge)
            bridge.readResource(uri)
        }
    }

    private fun toolText(result: CallToolResult): String =
        result.content.joinToString { (it as? TextContent)?.text ?: it.toString() }

    private fun settings() = AppSettings(context.applicationContext)

    companion object {
        private const val TAG = "PhoneAI-Distill"
        const val SKILLS_INDEX_URI = "skill://skills/index.json"
    }
}
