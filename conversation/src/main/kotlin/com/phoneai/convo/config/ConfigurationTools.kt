package com.phoneai.convo.config

import android.content.Context
import com.phoneai.convo.agent.ChatItem
import com.phoneai.convo.llm.AppSettings
import com.phoneai.convo.mcp.McpBridge
import kotlinx.serialization.json.*

/**
 * Small, stable tools; field descriptions are loaded on demand rather than inflating every model
 * request with the entire settings schema.
 */
object ConfigurationTools {
    val names =
        setOf(
            "config_describe",
            "config_read",
            "config_change",
            "config_test",
            "config_activate",
            "config_request_credential",
        )

    fun schemas(): List<JsonObject> =
        names.map { name ->
            val description =
                when (name) {
                    "config_describe" -> "查看可配置领域、字段和插件格式。先了解 schema，再 read 获取 revision。"
                    "config_read" -> "读取配置、接入点、插件、当前模型(active)或历史(history)。凭据只返回是否已配置。"
                    "config_change" ->
                        "按用户要求修改配置；需 expectedRevision 和唯一 operationId。新增/编辑模型只保存。data 不接受密钥；调用 config_request_credential。tasks 使用现有任务参数。"
                    "config_test" -> "测试指定模型接入点的真实生成能力，或 MCP 服务连接。可能消耗一次模型请求。"
                    "config_activate" -> "仅在用户要求切换时使用；先测试指定模型配置，生效于后续完整轮次，当前轮继续使用原连接。"
                    else ->
                        "使用现有卡片让用户本地填写凭据。target 为 llm_profile:<id>、embedding_profile:<id>、active、embedding 或 mcp:<id>；field 默认 apiKey，MCP 也支持 clientSecret、header:<名称>、extraConfigJson。不要让用户在聊天中发送密钥。"
                }
            buildJsonObject {
                put("type", "function")
                put(
                    "function",
                    buildJsonObject {
                        put("name", name)
                        put("description", description)
                        put(
                            "parameters",
                            buildJsonObject {
                                put("type", "object")
                                put(
                                    "properties",
                                    buildJsonObject {
                                        listOf(
                                                "domain",
                                                "id",
                                                "action",
                                                "operationId",
                                                "target",
                                                "field",
                                            )
                                            .forEach { key ->
                                                put(key, buildJsonObject { put("type", "string") })
                                            }
                                        put(
                                            "expectedRevision",
                                            buildJsonObject { put("type", "integer") },
                                        )
                                        put(
                                            "data",
                                            buildJsonObject {
                                                put("type", "object")
                                                put("additionalProperties", true)
                                            },
                                        )
                                    },
                                )
                            },
                        )
                    },
                )
            }
        }

    suspend fun call(
        context: Context,
        name: String,
        args: JsonObject,
        conversationId: String,
        timestamp: String,
        onItem: (ChatItem) -> Unit,
    ): String {
        val service = ConfigurationService(context)
        val result =
            when (name) {
                "config_describe" -> service.describe(args.string("domain").ifBlank { "all" })
                "config_read" ->
                    service.read(args.string("domain").ifBlank { "all" }, args.string("id"))
                "config_change" -> {
                    val scoped =
                        if (args.string("domain") == "tasks") {
                            val data = args["data"] as? JsonObject ?: buildJsonObject {}
                            JsonObject(
                                args +
                                    ("data" to
                                        JsonObject(
                                            data +
                                                ("_conversation_id" to
                                                    JsonPrimitive(conversationId))
                                        ))
                            )
                        } else args
                    service.change(scoped)
                }
                "config_test" -> {
                    if (args.string("domain") == "mcp") {
                        val server =
                            AppSettings(context).mcpServers.firstOrNull {
                                it.id == args.string("id")
                            } ?: error("MCP server not found")
                        val bridge = McpBridge(listOf(server), context)
                        try {
                            bridge.connectAll()
                            bridge.listToolRefs()
                            buildJsonObject {
                                put("status", "verified")
                                put("stage", "mcp_discovery")
                            }
                        } finally {
                            bridge.close()
                        }
                    } else if (args.string("domain") == "embedding_profiles") {
                        service.testEmbedding(args.string("id"))
                    } else service.test(args.string("id"), conversationId)
                }
                "config_activate" -> {
                    val revision =
                        args["expectedRevision"]?.jsonPrimitive?.long
                            ?: error("expectedRevision required")
                    if (args.string("domain") == "embedding_profiles") {
                        service.activateEmbedding(args.string("id"), revision)
                    } else service.activate(args.string("id"), revision)
                }
                "config_request_credential" -> {
                    onItem(
                        CredentialCards.create(
                            context,
                            args.string("target"),
                            args.string("field").ifBlank { "apiKey" },
                            conversationId,
                            timestamp,
                        )
                    )
                    buildJsonObject {
                        put("status", "awaiting_local_input")
                        put("target", args.string("target"))
                        put("nextStep", "等待用户提交本地卡片。收到 credential_saved 回调后再测试；不要请求用户在聊天中发送 Key。")
                    }
                }
                else -> error("Unknown configuration tool")
            }
        return result.toString()
    }
}
