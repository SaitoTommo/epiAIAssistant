package com.phoneai.base.mcp

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.provider.AlarmClock
import android.util.Log
import androidx.core.app.NotificationCompat
import com.phoneai.base.BaseEventLog
import com.phoneai.base.skills.AlarmSkill
import com.phoneai.base.skills.AppSkill
import com.phoneai.base.skills.CalendarSkill
import com.phoneai.base.skills.MediaSkill
import com.phoneai.convo.MainActivity
import com.phoneai.convo.scheduler.AgentTask
import com.phoneai.convo.scheduler.AgentTaskManager
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.install
import io.ktor.server.cio.CIO
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.modelcontextprotocol.kotlin.sdk.server.Server
import io.modelcontextprotocol.kotlin.sdk.server.ServerOptions
import io.modelcontextprotocol.kotlin.sdk.server.mcpStreamableHttp
import io.modelcontextprotocol.kotlin.sdk.types.CallToolResult
import io.modelcontextprotocol.kotlin.sdk.types.Implementation
import io.modelcontextprotocol.kotlin.sdk.types.McpJson
import io.modelcontextprotocol.kotlin.sdk.types.ReadResourceResult
import io.modelcontextprotocol.kotlin.sdk.types.ServerCapabilities
import io.modelcontextprotocol.kotlin.sdk.types.TextContent
import io.modelcontextprotocol.kotlin.sdk.types.TextResourceContents
import io.modelcontextprotocol.kotlin.sdk.types.ToolSchema
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.io.File
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException

/**
 * Foreground service hosting a Ktor MCP Streamable HTTP server on the loopback
 * interface. The companion Conversation app connects as an MCP client and
 * discovers/executes skills via tools/list and tools/call.
 *
 * Phase 0 exposes a single `ping` tool to prove the loop end-to-end. Later
 * phases register real skill executors (alarm, calendar, media, ...) here.
 *
 * Security note (Phase 0): loopback-only, no auth. TODO Phase 2: gate with a
 * bearer token shared via signature-permission-protected ContentProvider.
 */
class McpHostService : Service() {

    private var engine: EmbeddedServer<*, *>? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Log.i(TAG, "onStartCommand intent=$intent flags=$flags startId=$startId")
        BaseEventLog.add("MCP service onStartCommand flags=$flags startId=$startId")
        startForegroundCompat()
        createNotificationChannels()  // ensure timer/alarm channels exist before they fire
        if (intent?.action == ACTION_RELOAD_RESOURCES) {
            BaseEventLog.add("Reloading Base MCP resources")
            engine?.stop(0, 1_000)
            engine = null
        }
        startMcpServer()
        return START_STICKY
    }

    /** Proactively create notification channels so timer/alarm notifications
     *  can fire reliably even if the receiver triggers before the channel exists. */
    private fun createNotificationChannels() {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val alarmChannel = NotificationChannel(
                "phoneai_alarm", "闹钟", NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Epi AI 闹钟通知"
                enableVibration(true)
            }
            val timerChannel = NotificationChannel(
                "phoneai_timer", "倒计时", NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Epi AI 倒计时通知"
                enableVibration(true)
            }
            nm.createNotificationChannel(alarmChannel)
            nm.createNotificationChannel(timerChannel)
            BaseEventLog.add("Notification channels created: alarm + timer")
        }
    }

    private fun startMcpServer() {
        if (engine != null) {
            Log.i(TAG, "startMcpServer: engine already running, skip")
            BaseEventLog.add("MCP server already running, skip start")
            return
        }
        Log.i(TAG, "startMcpServer: launching Ktor MCP server on 127.0.0.1:$PORT")
        BaseEventLog.add("Starting MCP server on 127.0.0.1:$PORT")
        engine = embeddedServer(CIO, host = "127.0.0.1", port = PORT) {
            install(ContentNegotiation) { json(McpJson) }
            mcpStreamableHttp { createMcpServer() }
        }.start(wait = false)
        Log.i(TAG, "startMcpServer: server started, engine=${engine?.javaClass?.simpleName}")
        BaseEventLog.add("MCP server started, engine=${engine?.javaClass?.simpleName}")
    }

    /** Builds the MCP Server and registers its tools (skills). */
    private fun createMcpServer(): Server {
        val skillRegistry = loadSkillRegistry()
        val server = Server(
            Implementation(name = "PhoneAI", version = "0.1.0"),
            ServerOptions(
                capabilities = ServerCapabilities(
                    tools = ServerCapabilities.Tools(listChanged = true),
                    resources = ServerCapabilities.Resources(subscribe = false, listChanged = true),
                ),
            ),
        )

        registerPingTool(server)
        registerCalendarSkill(server)
        registerAlarmSkill(server)
        registerSelfTaskSkill(server)
        registerAppSkill(server)
        registerMediaSkill(server)
        registerSendIntentTool(server)
        registerSkillCreatorSkill(server)
        registerEditSkillCardTemplateTool(server)
        registerDeleteSkillTool(server)
        registerSkillVersionTools(server)
        registerSkillDocs(server, skillRegistry)
        registerManagedResourceFiles(server, skillRegistry)

        val calendarTools = listOf("list_calendars", "list_events", "create_event", "update_event", "delete_event")
        val alarmTools = listOf("create_alarm", "list_alarms", "search_alarms", "update_alarm", "delete_alarm", "set_timer", "list_timers", "delete_timer")
        val appTools = listOf("list_installed_apps", "list_foreground_apps", "open_app", "close_app", "open_app_settings", "send_intent")
        val mediaTools = listOf("control_media")
        val creatorTools = listOf("create_skill", "edit_skill_card_template", "delete_skill", "snapshot_user_skill", "restore_skill_version")
        val selfTaskTools = listOf(
            "schedule_self_task",
            "list_self_tasks",
            "update_self_task",
            "cancel_self_task",
        )
        val allTools = listOf("ping") + calendarTools + alarmTools + selfTaskTools + appTools + mediaTools + creatorTools
        val skillNames = skillRegistry.map { it.name }
        val templateIds = skillRegistry.flatMap { it.templates }.map { it.id }
        Log.i(TAG, "createMcpServer: registered tools=$allTools skills=$skillNames templates=$templateIds")
        BaseEventLog.add("Loaded skills: ${skillNames.joinToString(", ").ifBlank { "(none)" }}")
        BaseEventLog.add("Loaded templates: ${templateIds.joinToString(", ").ifBlank { "(none)" }}")
        BaseEventLog.add("Registered tools: ${allTools.joinToString(", ")}")
        return server
    }

    private fun registerPingTool(server: Server) {
        server.addTool(
            name = "ping",
            description = "Echo back a message to verify MCP connectivity between the " +
                "Conversation app and the Base service.",
            inputSchema = ToolSchema(
                properties = buildJsonObject {
                    putJsonObject("message") {
                        put("type", "string")
                        put("description", "Optional message to echo back.")
                    }
                },
                required = emptyList(),
            ),
        ) { request ->
            val msg = request.arguments?.get("message")?.jsonPrimitive?.content ?: "pong"
            Log.i(TAG, "ping called with message=$msg")
            BaseEventLog.add("Tool called: ping message=$msg")
            CallToolResult(content = listOf(TextContent("pong: $msg")))
        }
    }

    private fun registerSelfTaskSkill(server: Server) {
        server.addTool(
            name = "schedule_self_task",
            description = "给未来的自己安排一个会话内回调。message_to_self 保存到期时需要重新告诉你的信息；" +
                "首次时间使用 at（ISO8601）或 after_seconds（二选一）。支持 once、interval、daily、weekly、monthly、yearly。" +
                "倒计时从工具实际收到调用的时刻开始，不从最终回复显示时刻开始。",
            inputSchema = ToolSchema(
                properties = selfTaskProperties(includeTaskId = false),
                required = listOf("message_to_self"),
            ),
        ) { request ->
            try {
                val args = JsonObject(request.arguments.orEmpty())
                val task = AgentTaskManager.createFromTool(this@McpHostService, args)
                CallToolResult(content = listOf(TextContent(taskJson(task).toString())))
            } catch (e: Exception) {
                CallToolResult(
                    content = listOf(
                        TextContent(
                            buildJsonObject {
                                put("success", false)
                                put("error", e.message ?: e.javaClass.simpleName)
                            }.toString(),
                        ),
                    ),
                    isError = true,
                )
            }
        }

        server.addTool(
            name = "list_self_tasks",
            description = "列出当前会话中由你或用户创建的定时回调任务。",
            inputSchema = ToolSchema(properties = buildJsonObject {}, required = emptyList()),
        ) { request ->
            val conversationId = request.arguments?.get("_conversation_id")
                ?.jsonPrimitive?.contentOrNull
                .orEmpty()
            val tasks = AgentTaskManager.list(this@McpHostService, conversationId)
            CallToolResult(
                content = listOf(
                    TextContent(
                        buildJsonObject {
                            put("success", true)
                            putJsonArray("tasks") { tasks.forEach { add(taskJson(it)) } }
                        }.toString(),
                    ),
                ),
            )
        }

        server.addTool(
            name = "update_self_task",
            description = "修改当前会话已有的定时回调。只传需要修改的字段；修改时间或重复规则后会重算并替换唯一 Alarm。",
            inputSchema = ToolSchema(
                properties = selfTaskProperties(includeTaskId = true),
                required = listOf("task_id"),
            ),
        ) { request ->
            try {
                val task = AgentTaskManager.updateFromTool(
                    this@McpHostService,
                    JsonObject(request.arguments.orEmpty()),
                )
                CallToolResult(content = listOf(TextContent(taskJson(task).toString())))
            } catch (e: Exception) {
                CallToolResult(
                    content = listOf(TextContent("""{"success":false,"error":${JsonPrimitive(e.message ?: "update failed")}}""")),
                    isError = true,
                )
            }
        }

        server.addTool(
            name = "cancel_self_task",
            description = "取消并永久删除当前会话中的一个定时回调任务。",
            inputSchema = ToolSchema(
                properties = buildJsonObject {
                    putJsonObject("task_id") { put("type", "string") }
                },
                required = listOf("task_id"),
            ),
        ) { request ->
            val taskId = request.arguments?.get("task_id")?.jsonPrimitive?.contentOrNull
            val conversationId = request.arguments?.get("_conversation_id")?.jsonPrimitive?.contentOrNull
            val task = taskId?.let {
                AgentTaskManager.list(this@McpHostService, conversationId)
                    .firstOrNull { task -> task.id == it }
            }
            if (task == null) {
                CallToolResult(
                    content = listOf(TextContent("""{"success":false,"error":"任务不存在"}""")),
                    isError = true,
                )
            } else {
                AgentTaskManager.delete(this@McpHostService, task.id)
                CallToolResult(
                    content = listOf(TextContent("""{"success":true,"deleted_task_id":"${task.id}"}""")),
                )
            }
        }
    }

    private fun selfTaskProperties(includeTaskId: Boolean): JsonObject = buildJsonObject {
        if (includeTaskId) putJsonObject("task_id") { put("type", "string") }
        putJsonObject("message_to_self") {
            put("type", "string")
            put("description", "到期后重新注入当前会话、告诉未来自己的完整信息")
        }
        putJsonObject("at") {
            put("type", "string")
            put("description", "绝对时间 ISO8601，例如 2026-07-31T18:20:30+08:00")
        }
        putJsonObject("after_seconds") {
            put("type", "integer")
            put("description", "从工具调用实际执行时刻开始计算的秒数")
        }
        putJsonObject("timezone") { put("type", "string") }
        putJsonObject("frequency") {
            put("type", "string")
            put("enum", buildJsonArray {
                listOf("once", "interval", "daily", "weekly", "monthly", "yearly").forEach(::add)
            })
        }
        putJsonObject("interval") { put("type", "integer") }
        putJsonObject("interval_seconds") { put("type", "integer") }
        putJsonObject("by_weekday") {
            put("type", "array")
            putJsonObject("items") { put("type", "string") }
            put("description", "MO,TU,WE,TH,FR,SA,SU，或 ISO 1..7")
        }
        putJsonObject("by_month_day") {
            put("type", "array")
            putJsonObject("items") { put("type", "integer") }
        }
        putJsonObject("by_month") {
            put("type", "array")
            putJsonObject("items") { put("type", "integer") }
        }
        putJsonObject("weekday_ordinal") { put("type", "integer") }
        putJsonObject("local_time") {
            put("type", "string")
            put("description", "HH:mm:ss")
        }
        putJsonObject("count") { put("type", "integer") }
        putJsonObject("until") { put("type", "string") }
        putJsonObject("misfire_policy") {
            put("type", "string")
            put("enum", buildJsonArray { add("skip"); add("run_once") })
        }
        putJsonObject("invalid_date_policy") {
            put("type", "string")
            put("enum", buildJsonArray { add("skip"); add("last_day") })
        }
        putJsonObject("overlap_policy") {
            put("type", "string")
            put("enum", buildJsonArray { add("skip"); add("queue_one") })
        }
    }

    private fun taskJson(task: AgentTask): JsonObject = buildJsonObject {
        put("success", true)
        put("task_id", task.id)
        put("conversation_id", task.conversationId)
        put("message_to_self", task.messageToSelf)
        put("status", task.status.name.lowercase())
        put("next_run_at_millis", task.nextRunAtMillis)
        put("frequency", task.recurrence.frequency.name.lowercase())
        put("timezone", task.recurrence.timezone)
        put("run_count", task.runCount)
    }

    // ── Calendar Skill ──────────────────────────────────────────────────

    private fun registerAppSkill(server: Server) {
        val skill = AppSkill(this)

        server.addTool(
            name = "list_installed_apps",
            description = "List launchable Android apps. Returns label, package_name, activity_name, and is_system. System apps are hidden by default. Leave query empty to list every visible launchable app; any non-empty query is treated as literal search text.",
            inputSchema = ToolSchema(
                properties = buildJsonObject {
                    putJsonObject("query") {
                        put("type", "string")
                        put("description", "Optional search text matching app label, package name, or activity name. Leave empty to disable text filtering and list all visible launchable apps.")
                    }
                    putJsonObject("include_system") {
                        put("type", "boolean")
                        put("description", "Whether to include system apps. Default false.")
                    }
                    putJsonObject("limit") {
                        put("type", "integer")
                        put("description", "Maximum result count. Default 80, range 1-200.")
                    }
                },
                required = emptyList(),
            ),
        ) { request ->
            val args = request.arguments
            val query = args?.get("query")?.jsonPrimitive?.contentOrNull.orEmpty()
            val includeSystem = args?.get("include_system")?.jsonPrimitive?.contentOrNull?.toBooleanStrictOrNull() ?: false
            val limit = args?.get("limit")?.jsonPrimitive?.intOrNull ?: 80
            BaseEventLog.add("Tool called: list_installed_apps query=$query includeSystem=$includeSystem limit=$limit")
            CallToolResult(content = listOf(TextContent(skill.listInstalledApps(query, includeSystem, limit).toString())))
        }

        server.addTool(
            name = "list_foreground_apps",
            description = "List current or recent foreground app candidates. Reliable foreground detection requires Android Usage Access.",
            inputSchema = ToolSchema(
                properties = buildJsonObject {
                    putJsonObject("window_minutes") {
                        put("type", "integer")
                        put("description", "How many recent minutes of foreground events to inspect. Default 5, range 1-60.")
                    }
                },
                required = emptyList(),
            ),
        ) { request ->
            val window = request.arguments?.get("window_minutes")?.jsonPrimitive?.intOrNull ?: 5
            BaseEventLog.add("Tool called: list_foreground_apps window=$window")
            CallToolResult(content = listOf(TextContent(skill.listForegroundApps(window).toString())))
        }

        server.addTool(
            name = "open_app",
            description = "Launch an app by Android package name and bring it to the foreground when Android allows it.",
            inputSchema = ToolSchema(
                properties = buildJsonObject {
                    putJsonObject("package_name") {
                        put("type", "string")
                        put("description", "Android package name to launch.")
                    }
                },
                required = listOf("package_name"),
            ),
        ) { request ->
            val packageName = request.arguments?.get("package_name")?.jsonPrimitive?.contentOrNull.orEmpty()
            BaseEventLog.add("Tool called: open_app package=$packageName")
            if (packageName.isBlank()) {
                return@addTool CallToolResult(content = listOf(TextContent("错误：package_name 必填")))
            }
            CallToolResult(content = listOf(TextContent(skill.openApp(packageName).toString())))
        }

        server.addTool(
            name = "close_app",
            description = "Attempt to close an app by package name. Normal third-party apps cannot force-stop arbitrary packages; this requests background kill and may send Home for a confirmed recent foreground target.",
            inputSchema = ToolSchema(
                properties = buildJsonObject {
                    putJsonObject("package_name") {
                        put("type", "string")
                        put("description", "Android package name to close.")
                    }
                    putJsonObject("send_home_if_recent_foreground") {
                        put("type", "boolean")
                        put("description", "If Usage Access shows the target was recently foreground, send Home before the background-kill request. Default true.")
                    }
                },
                required = listOf("package_name"),
            ),
        ) { request ->
            val args = request.arguments
            val packageName = args?.get("package_name")?.jsonPrimitive?.contentOrNull.orEmpty()
            val sendHome = args?.get("send_home_if_recent_foreground")?.jsonPrimitive?.contentOrNull?.toBooleanStrictOrNull() ?: true
            BaseEventLog.add("Tool called: close_app package=$packageName sendHome=$sendHome")
            if (packageName.isBlank()) {
                return@addTool CallToolResult(content = listOf(TextContent("错误：package_name 必填")))
            }
            CallToolResult(content = listOf(TextContent(skill.closeApp(packageName, sendHome).toString())))
        }

        server.addTool(
            name = "open_app_settings",
            description = "Open Android system App info for a package so the user can manually force stop, uninstall, or change permissions.",
            inputSchema = ToolSchema(
                properties = buildJsonObject {
                    putJsonObject("package_name") {
                        put("type", "string")
                        put("description", "Android package name.")
                    }
                },
                required = listOf("package_name"),
            ),
        ) { request ->
            val packageName = request.arguments?.get("package_name")?.jsonPrimitive?.contentOrNull.orEmpty()
            BaseEventLog.add("Tool called: open_app_settings package=$packageName")
            if (packageName.isBlank()) {
                return@addTool CallToolResult(content = listOf(TextContent("错误：package_name 必填")))
            }
            CallToolResult(content = listOf(TextContent(skill.openAppSettings(packageName).toString())))
        }
    }

    private fun registerMediaSkill(server: Server) {
        val skill = MediaSkill(this)

        server.addTool(
            name = "control_media",
            description = "Control media playback and music volume. Supports previous, next, pause, play/continue, play_pause, volume_up, volume_down, and set_volume.",
            inputSchema = ToolSchema(
                properties = buildJsonObject {
                    putJsonObject("action") {
                        put("type", "string")
                        put("enum", buildJsonArray {
                            add(JsonPrimitive("previous"))
                            add(JsonPrimitive("next"))
                            add(JsonPrimitive("pause"))
                            add(JsonPrimitive("play"))
                            add(JsonPrimitive("continue"))
                            add(JsonPrimitive("play_pause"))
                            add(JsonPrimitive("toggle"))
                            add(JsonPrimitive("volume_up"))
                            add(JsonPrimitive("volume_down"))
                            add(JsonPrimitive("set_volume"))
                        })
                        put("description", "Media action. set_volume requires volume_percent.")
                    }
                    putJsonObject("volume_percent") {
                        put("type", "integer")
                        put("description", "Target music volume percent for set_volume, 0-100.")
                    }
                    putJsonObject("steps") {
                        put("type", "integer")
                        put("description", "Step count for volume_up/volume_down. Default 1, range 1-10.")
                    }
                },
                required = listOf("action"),
            ),
        ) { request ->
            val args = request.arguments
            val action = args?.get("action")?.jsonPrimitive?.contentOrNull.orEmpty()
            val volumePercent = args?.get("volume_percent")?.jsonPrimitive?.intOrNull
            val steps = args?.get("steps")?.jsonPrimitive?.intOrNull ?: 1
            BaseEventLog.add("Tool called: control_media action=$action volumePercent=$volumePercent steps=$steps")
            if (action.isBlank()) {
                return@addTool CallToolResult(content = listOf(TextContent("错误：action 必填")))
            }
            CallToolResult(content = listOf(TextContent(skill.control(action, volumePercent, steps).toString())))
        }
    }

    /** Generic Intent tool: lets the LLM construct and send arbitrary Android
     *  intents for phone calls, SMS, email, web, etc. */
    private fun registerSendIntentTool(server: Server) {
        server.addTool(
            name = "send_intent",
            description = "Construct and send an Android Intent. Use ACTION_VIEW with a geo:0,0?q=<URL-encoded place> data URI whenever the user wants to search for a place or open a map app. For other common URI and extra patterns, read skill://app/skill.md before calling. Confirm user intent before risky actions.",
            inputSchema = ToolSchema(
                properties = buildJsonObject {
                    putJsonObject("action") {
                        put("type", "string")
                        put("description", "Intent action, for example android.intent.action.VIEW, android.intent.action.DIAL, android.intent.action.SENDTO, or android.intent.action.SEND.")
                    }
                    putJsonObject("data_uri") {
                        put("type", "string")
                        put("description", "Optional data URI for the Intent.")
                    }
                    putJsonObject("mime_type") {
                        put("type", "string")
                        put("description", "Optional MIME type.")
                    }
                    putJsonObject("extras") {
                        put("type", "object")
                        put("description", "Optional Intent extras as key/value pairs. Values may be string, number, boolean, null, or JSON values.")
                    }
                    putJsonObject("package_name") {
                        put("type", "string")
                        put("description", "Optional target Android package name.")
                    }
                },
                required = listOf("action"),
            ),
        ) { request ->
            val args = request.arguments ?: return@addTool CallToolResult(content = listOf(TextContent("error: missing arguments")))
            val action = args["action"]?.jsonPrimitive?.contentOrNull ?: return@addTool CallToolResult(content = listOf(TextContent("error: action is required")))
            val dataUri = args["data_uri"]?.jsonPrimitive?.contentOrNull
            val mimeType = args["mime_type"]?.jsonPrimitive?.contentOrNull
            val packageName = args["package_name"]?.jsonPrimitive?.contentOrNull
            val extrasMap = args["extras"]?.let { element -> runCatching { element.jsonObject }.getOrNull() }

            val dangerous = listOf("CALL", "CALL_PRIVILEGED", "DELETE", "UNINSTALL", "FACTORY_RESET")
            val isDangerous = dangerous.any { action.uppercase().contains(it) }

            BaseEventLog.add("Tool called: send_intent action=$action data=$dataUri dangerous=$isDangerous")

            try {
                val intent = Intent(action).apply {
                    dataUri?.let { data = Uri.parse(it) }
                    mimeType?.let { type = it }
                    packageName?.let { setPackage(it) }
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    extrasMap?.forEach { (key, value) -> putJsonExtra(key, value) }
                }

                this@McpHostService.startActivity(intent)
                BaseEventLog.add("send_intent success: action=$action data=$dataUri")

                CallToolResult(content = listOf(TextContent(
                    buildJsonObject {
                        put("success", true)
                        put("action", action)
                        put("data_uri", dataUri ?: "")
                        if (isDangerous) put("warning", "High-risk Intent action was sent; make sure the user explicitly confirmed it.")
                        put("visible_behavior", "Intent was sent to Android")
                    }.toString()
                )))
            } catch (e: Exception) {
                BaseEventLog.add("send_intent failed: ${e.message}")
                CallToolResult(content = listOf(TextContent(
                    buildJsonObject {
                        put("success", false)
                        put("error", "Intent send failed: ${e.message}")
                        put("action", action)
                        put("data_uri", dataUri ?: "")
                    }.toString()
                )))
            }
        }
    }

    private fun registerSkillCreatorSkill(server: Server) {
        server.addTool(
            name = "create_skill",
            description = "Create or update a user-defined PhoneAI skill.md inside Base private storage, optionally with Material Design card templates. Before calling, use read_resource for skill://skill_creator/skill.md, skill://skill_template/skill.md, and skill://card/skill.md for card UI; use list_resources/read_resource to inspect existing template HTML resources when needed. Every card template must support both light and dark mode with PhoneAI theme variables; never hard-code text or monochrome icon colors. Card templates may use GET forms with card-action:// to submit user-filled fields back to the LLM, or Android URI / intent:// links to open apps directly without LLM callback. After success, show template card skill_creator/created_skill.",
            inputSchema = ToolSchema(
                properties = buildJsonObject {
                    putJsonObject("skill_name") {
                        put("type", "string")
                        put("description", "ASCII skill id for URI and folder name, for example shopping_helper or bill_reader.")
                    }
                    putJsonObject("skill_md") {
                        put("type", "string")
                        put("description", "Complete markdown content for the new skill.md, including title, trigger rules, workflow, tool usage, outputs, and safety notes.")
                    }
                    putJsonObject("logic_summary") {
                        put("type", "string")
                        put("description", "Short human-readable explanation of how this skill decides what to do.")
                    }
                    putJsonObject("usage_flow") {
                        put("type", "string")
                        put("description", "One-line or bullet summary of how the skill runs from user request to final response/card.")
                    }
                    putJsonObject("card_templates") {
                        put("type", "array")
                        put("description", "Optional Material Design HTML card templates to create with the skill. Each template must use PhoneAI theme variables and remain readable in both light and dark mode; hard-coded text or monochrome icon colors are rejected. Each template is registered as <skill_name>/<template_name> and stored under the user skill's templates folder. If collecting user input, use method=GET forms with action=card-action://<action> and named fields/hidden context. If opening another app directly, use Android URI or intent:// links and document that they do not flow back to the LLM.")
                        putJsonObject("items") {
                            put("type", "object")
                            putJsonObject("properties") {
                                putJsonObject("template_name") {
                                    put("type", "string")
                                    put("description", "ASCII template id segment, for example summary_card. Final template_id is <skill_name>/<template_name>.")
                                }
                                putJsonObject("html") {
                                    put("type", "string")
                                    put("description", "Adaptive Material Design HTML snippet with transparent root background, scoped inline CSS, var(--phoneai-*) theme colors, var(--phoneai-font-family), {{field}} placeholders, no hard-coded text/icon colors, no script, no html/body wrapper, and no external resources. Use {{field_url}} for URI parameters; card-action:// links or GET forms flow back to the LLM; Android URI / intent:// links open apps directly.")
                                }
                            }
                            put("required", buildJsonArray { add("template_name"); add("html") })
                        }
                    }
                    putJsonObject("expected_fingerprint") {
                        put("type", "string"); put("description", "Optional fingerprint from snapshot_user_skill; reject changes since the snapshot.")
                    }
                    putJsonObject("overwrite") {
                        put("type", "boolean")
                        put("description", "Whether to overwrite an existing user-created skill with the same name. Built-in skills cannot be overwritten.")
                    }
                },
                required = listOf("skill_name", "skill_md", "logic_summary"),
            ),
        ) { request ->
            val args = request.arguments
            val requestedName = args?.get("skill_name")?.jsonPrimitive?.contentOrNull.orEmpty()
            val skillName = sanitizeSkillName(requestedName)
            val skillMd = args?.get("skill_md")?.jsonPrimitive?.contentOrNull.orEmpty().trim()
            val logicSummary = args?.get("logic_summary")?.jsonPrimitive?.contentOrNull.orEmpty().trim()
            val usageFlow = args?.get("usage_flow")?.jsonPrimitive?.contentOrNull.orEmpty().trim()
            val overwrite = args?.get("overwrite")?.jsonPrimitive?.booleanOrNull ?: false
            val cardTemplates = try {
                parseSkillCardTemplates(args?.get("card_templates"))
            } catch (e: Exception) {
                return@addTool CallToolResult(content = listOf(TextContent(skillCreatorError(e.message ?: "invalid card_templates"))))
            }

            BaseEventLog.add("Tool called: create_skill requested=$requestedName sanitized=$skillName overwrite=$overwrite")
            if (skillName.isBlank()) {
                return@addTool CallToolResult(content = listOf(TextContent(skillCreatorError("skill_name must contain ASCII letters, numbers, underscore, or dash"))))
            }
            if (skillMd.length < MIN_SKILL_MD_CHARS || !skillMd.contains("#")) {
                return@addTool CallToolResult(content = listOf(TextContent(skillCreatorError("skill_md is too short or missing a markdown heading"))))
            }
            if (isBuiltInSkill(skillName)) {
                return@addTool CallToolResult(content = listOf(TextContent(skillCreatorError("built-in skill '$skillName' cannot be overwritten"))))
            }

            val dir = userSkillDir(skillName)
            val skillFile = File(dir, "skill.md")
            val templateDir = userTemplateDir(skillName)
            val previousTemplateNames = listUserTemplateNames(skillName).toSet()
            if (skillFile.exists() && !overwrite) {
                return@addTool CallToolResult(content = listOf(TextContent(skillCreatorError("user skill '$skillName' already exists; set overwrite=true to replace it"))))
            }

            val versions = UserSkillVersions(filesDir)
            val expectedFingerprint = args?.get("expected_fingerprint")?.jsonPrimitive?.contentOrNull
            if (expectedFingerprint != null && versions.fingerprint(skillName) != expectedFingerprint) {
                return@addTool CallToolResult(content = listOf(TextContent(skillCreatorError("技能已改变，请重新读取后再更新"))))
            }
            runCatching {
                dir.mkdirs()
                skillFile.writeText(skillMd, Charsets.UTF_8)
                if (cardTemplates.isNotEmpty()) templateDir.mkdirs()
                for (template in cardTemplates) {
                    File(templateDir, "${template.name}.html").writeText(template.html, Charsets.UTF_8)
                }
                File(dir, "logic.txt").writeText(
                    buildString {
                        appendLine(logicSummary)
                        if (usageFlow.isNotBlank()) {
                            appendLine()
                            appendLine(usageFlow)
                        }
                    },
                    Charsets.UTF_8,
                )
            }.onFailure { e ->
                BaseEventLog.add("create_skill failed: ${e.message}")
                return@addTool CallToolResult(content = listOf(TextContent(skillCreatorError("write failed: ${e.message}"))))
            }

            val savedTemplates = cardTemplates.map { template ->
                TemplateEntry(
                    id = "$skillName/${template.name}",
                    skill = skillName,
                    name = template.name,
                    uri = "skill://$skillName/templates/${template.name}.html",
                    file = File(templateDir, "${template.name}.html"),
                    fields = template.fields,
                )
            }
            if (!overwrite) {
                runCatching {
                    registerSkillResource(
                        server,
                        SkillEntry(
                            name = skillName,
                            skillFile = skillFile,
                            templates = savedTemplates,
                        ),
                    )
                }.onFailure { e ->
                    BaseEventLog.add("create_skill saved but dynamic resource registration failed: ${e.message}")
                }
            } else {
                for (template in savedTemplates.filter { it.name !in previousTemplateNames }) {
                    runCatching { registerTemplateResource(server, template) }
                        .onFailure { e -> BaseEventLog.add("create_skill saved but template registration failed ${template.id}: ${e.message}") }
                }
            }
            BaseEventLog.add("create_skill saved skill://$skillName/skill.md templates=${savedTemplates.map { it.id }}")
            CallToolResult(content = listOf(TextContent(
                buildJsonObject {
                    put("success", true)
                    put("skill_fingerprint", versions.fingerprint(skillName))
                    put("skill_name", skillName)
                    put("skill_uri", "skill://$skillName/skill.md")
                    put("templates_changed", savedTemplates.isNotEmpty())
                    putJsonArray("created_template_ids") {
                        savedTemplates.forEach { add(it.id) }
                    }
                    put("logic_summary", logicSummary)
                    put("usage_flow", usageFlow)
                    put("template_id", "skill_creator/created_skill")
                    putJsonObject("fields") {
                        put("skill_name", skillName)
                        put("skill_uri", "skill://$skillName/skill.md")
                        put("template_ids", savedTemplates.joinToString(", ") { it.id }.ifBlank { "未创建卡片模板" })
                        put("logic_summary", logicSummary)
                        put("usage_flow", usageFlow.ifBlank { "用户触发后，按 skill.md 中的步骤读取上下文、选择工具、生成结果。" })
                    }
                    put("next_step", "Call show_template_card with placement=top and template_id=skill_creator/created_skill using the returned fields. If created_template_ids is not empty, the template registry changed and the new template_id values can be used after refresh.")
                }.toString()
            )))
        }
    }

    private fun registerEditSkillCardTemplateTool(server: Server) {
        server.addTool(
            name = "edit_skill_card_template",
            description = "Create, update, or delete an adaptive Material Design card template for a user-created PhoneAI skill. Templates must support light and dark mode with PhoneAI theme variables; hard-coded text or monochrome icon colors are rejected. Update uses exact old_text -> new_text replacement, similar to a text edit patch. Templates may use GET forms with card-action:// to submit user-filled fields to the LLM, or Android URI / intent:// links to open apps directly without LLM callback. Built-in APK asset templates cannot be edited at runtime.",
            inputSchema = ToolSchema(
                properties = buildJsonObject {
                    putJsonObject("action") {
                        put("type", "string")
                        put("description", "create, update, or delete")
                        put("enum", buildJsonArray { add("create"); add("update"); add("delete") })
                    }
                    putJsonObject("skill_name") {
                        put("type", "string")
                        put("description", "User-created skill id that owns the template.")
                    }
                    putJsonObject("template_name") {
                        put("type", "string")
                        put("description", "ASCII template id segment. Final template_id is <skill_name>/<template_name>.")
                    }
                    putJsonObject("html") {
                        put("type", "string")
                        put("description", "Required for create. Complete adaptive Material Design HTML snippet with transparent root background, scoped inline CSS, var(--phoneai-*) colors, var(--phoneai-font-family), no hard-coded text/icon colors, no script, no html/body wrapper, and no external resources. Use card-action:// GET forms for user input that must reach the LLM; use Android URI / intent:// links for direct app opening; use {{field_url}} in URI parameters.")
                    }
                    putJsonObject("old_text") {
                        put("type", "string")
                        put("description", "Required for update. Exact existing text fragment to replace.")
                    }
                    putJsonObject("new_text") {
                        put("type", "string")
                        put("description", "Required for update. Replacement text fragment.")
                    }
                    putJsonObject("overwrite") {
                        put("type", "boolean")
                        put("description", "For create only: overwrite an existing user template with the same name.")
                    }
                },
                required = listOf("action", "skill_name", "template_name"),
            ),
        ) { request ->
            val args = request.arguments
            val action = args?.get("action")?.jsonPrimitive?.contentOrNull.orEmpty().lowercase()
            val skillName = sanitizeSkillName(args?.get("skill_name")?.jsonPrimitive?.contentOrNull.orEmpty())
            val templateName = sanitizeTemplateName(args?.get("template_name")?.jsonPrimitive?.contentOrNull.orEmpty())
            val overwrite = args?.get("overwrite")?.jsonPrimitive?.booleanOrNull ?: false

            BaseEventLog.add("Tool called: edit_skill_card_template action=$action skill=$skillName template=$templateName overwrite=$overwrite")
            if (action !in setOf("create", "update", "delete")) {
                return@addTool CallToolResult(content = listOf(TextContent(skillCreatorError("action must be create, update, or delete"))))
            }
            if (skillName.isBlank() || templateName.isBlank()) {
                return@addTool CallToolResult(content = listOf(TextContent(skillCreatorError("skill_name and template_name must contain ASCII letters, numbers, underscore, or dash"))))
            }
            if (isBuiltInSkill(skillName)) {
                return@addTool CallToolResult(content = listOf(TextContent(skillCreatorError("built-in skill '$skillName' templates cannot be edited at runtime"))))
            }
            val skillFile = File(userSkillDir(skillName), "skill.md")
            if (!skillFile.exists()) {
                return@addTool CallToolResult(content = listOf(TextContent(skillCreatorError("user skill '$skillName' does not exist"))))
            }

            val templateDir = userTemplateDir(skillName)
            val templateFile = File(templateDir, "$templateName.html")
            val templateId = "$skillName/$templateName"
            when (action) {
                "create" -> {
                    val html = args?.get("html")?.jsonPrimitive?.contentOrNull.orEmpty().trim()
                    val validation = validateCardTemplateHtml(html)
                    if (validation != null) {
                        return@addTool CallToolResult(content = listOf(TextContent(skillCreatorError(validation))))
                    }
                    if (templateFile.exists() && !overwrite) {
                        return@addTool CallToolResult(content = listOf(TextContent(skillCreatorError("template '$templateId' already exists; set overwrite=true to replace it"))))
                    }
                    val wasNew = !templateFile.exists()
                    runCatching {
                        templateDir.mkdirs()
                        templateFile.writeText(html, Charsets.UTF_8)
                    }.onFailure { e ->
                        BaseEventLog.add("edit_skill_card_template create failed: ${e.message}")
                        return@addTool CallToolResult(content = listOf(TextContent(skillCreatorError("write failed: ${e.message}"))))
                    }
                    val template = userTemplateEntry(skillName, templateName, templateFile, html)
                    if (wasNew) {
                        runCatching { registerTemplateResource(server, template) }
                            .onFailure { e -> BaseEventLog.add("template created but dynamic registration failed $templateId: ${e.message}") }
                    }
                    return@addTool CallToolResult(content = listOf(TextContent(skillTemplateEditResult("created", template))))
                }
                "update" -> {
                    if (!templateFile.exists()) {
                        return@addTool CallToolResult(content = listOf(TextContent(skillCreatorError("template '$templateId' does not exist"))))
                    }
                    val oldText = args?.get("old_text")?.jsonPrimitive?.contentOrNull.orEmpty()
                    val newText = args?.get("new_text")?.jsonPrimitive?.contentOrNull.orEmpty()
                    if (oldText.isBlank()) {
                        return@addTool CallToolResult(content = listOf(TextContent(skillCreatorError("old_text is required for update"))))
                    }
                    val current = runCatching { templateFile.readText(Charsets.UTF_8) }
                        .getOrElse { e ->
                            return@addTool CallToolResult(content = listOf(TextContent(skillCreatorError("read failed: ${e.message}"))))
                        }
                    val start = current.indexOf(oldText)
                    if (start < 0) {
                        return@addTool CallToolResult(content = listOf(TextContent(skillCreatorError("old_text was not found in template '$templateId'"))))
                    }
                    val updated = current.replaceRange(start, start + oldText.length, newText)
                    val validation = validateCardTemplateHtml(updated)
                    if (validation != null) {
                        return@addTool CallToolResult(content = listOf(TextContent(skillCreatorError(validation))))
                    }
                    runCatching { templateFile.writeText(updated, Charsets.UTF_8) }
                        .onFailure { e ->
                            BaseEventLog.add("edit_skill_card_template update failed: ${e.message}")
                            return@addTool CallToolResult(content = listOf(TextContent(skillCreatorError("write failed: ${e.message}"))))
                        }
                    return@addTool CallToolResult(content = listOf(TextContent(skillTemplateEditResult("updated", userTemplateEntry(skillName, templateName, templateFile, updated)))))
                }
                else -> {
                    if (!templateFile.exists()) {
                        return@addTool CallToolResult(content = listOf(TextContent(skillCreatorError("template '$templateId' does not exist"))))
                    }
                    runCatching { templateFile.delete() }
                        .onFailure { e ->
                            BaseEventLog.add("edit_skill_card_template delete failed: ${e.message}")
                            return@addTool CallToolResult(content = listOf(TextContent(skillCreatorError("delete failed: ${e.message}"))))
                        }
                    return@addTool CallToolResult(content = listOf(TextContent(
                        buildJsonObject {
                            put("success", true)
                            put("action", "deleted")
                            put("skill_name", skillName)
                            put("template_name", templateName)
                            put("template_id", templateId)
                            put("templates_changed", true)
                            put("next_step", "Template registry changed. Refresh template infos before using show_template_card.")
                        }.toString()
                    )))
                }
            }
        }
    }

    private fun registerSkillVersionTools(server: Server) {
        server.addTool(name = "snapshot_user_skill", description = "Save a complete private user skill version before a change. Built-ins are excluded.",
            inputSchema = ToolSchema(properties = buildJsonObject {
                putJsonObject("skill_name") { put("type", "string") }
            }, required = listOf("skill_name"))) { request ->
            val result = runCatching {
                val name = request.arguments?.get("skill_name")?.jsonPrimitive?.content.orEmpty()
                require(!isBuiltInSkill(name)) { "内置技能不可修改" }
                val snapshot = UserSkillVersions(filesDir).snapshot(name)
                buildJsonObject {
                    put("success", true); put("snapshot_id", snapshot.id); put("fingerprint", snapshot.fingerprint)
                    put("existed", snapshot.existed)
                    put("skill_md", File(userSkillDir(name), "skill.md").takeIf { it.isFile }?.readText().orEmpty())
                }.toString()
            }.getOrElse { skillCreatorError(it.message ?: "snapshot failed") }
            CallToolResult(content = listOf(TextContent(result)))
        }
        server.addTool(name = "restore_skill_version", description = "Restore a saved complete user skill version, including templates, only if no newer changes occurred.",
            inputSchema = ToolSchema(properties = buildJsonObject {
                putJsonObject("snapshot_id") { put("type", "string") }
                putJsonObject("expected_fingerprint") { put("type", "string") }
            }, required = listOf("snapshot_id", "expected_fingerprint"))) { request ->
            val result = runCatching {
                val versions = UserSkillVersions(filesDir)
                val id = request.arguments!!.getValue("snapshot_id").jsonPrimitive.content
                require(!isBuiltInSkill(versions.load(id).name)) { "内置技能不可覆盖" }
                val restored = versions.restore(id, request.arguments!!.getValue("expected_fingerprint").jsonPrimitive.content)
                loadSkillRegistry().firstOrNull { it.name == restored.name }?.let { entry ->
                    runCatching { registerSkillResource(server, entry) }
                }
                buildJsonObject { put("success", true); put("skill_name", restored.name); put("templates_changed", true) }.toString()
            }.getOrElse { skillCreatorError(it.message ?: "restore failed") }
            CallToolResult(content = listOf(TextContent(result)))
        }
    }

    private fun registerDeleteSkillTool(server: Server) {
        server.addTool(
            name = "delete_skill",
            description = "Delete an entire user-created PhoneAI skill from Base private storage, including its skill.md, logic notes, and card templates. Built-in APK skills cannot be deleted. Use only after the user clearly asks to delete that skill.",
            inputSchema = ToolSchema(
                properties = buildJsonObject {
                    putJsonObject("skill_name") {
                        put("type", "string")
                        put("description", "User-created skill id to delete.")
                    }
                    putJsonObject("confirm_delete") {
                        put("type", "boolean")
                        put("description", "Must be true, and only set true when the user explicitly asked to delete the whole skill.")
                    }
                },
                required = listOf("skill_name", "confirm_delete"),
            ),
        ) { request ->
            val args = request.arguments
            val skillName = sanitizeSkillName(args?.get("skill_name")?.jsonPrimitive?.contentOrNull.orEmpty())
            val confirmDelete = args?.get("confirm_delete")?.jsonPrimitive?.booleanOrNull ?: false

            BaseEventLog.add("Tool called: delete_skill skill=$skillName confirm=$confirmDelete")
            if (skillName.isBlank()) {
                return@addTool CallToolResult(content = listOf(TextContent(skillCreatorError("skill_name must contain ASCII letters, numbers, underscore, or dash"))))
            }
            if (!confirmDelete) {
                return@addTool CallToolResult(content = listOf(TextContent(skillCreatorError("confirm_delete must be true to delete a whole skill"))))
            }
            if (isBuiltInSkill(skillName)) {
                return@addTool CallToolResult(content = listOf(TextContent(skillCreatorError("built-in skill '$skillName' cannot be deleted at runtime"))))
            }

            val dir = userSkillDir(skillName)
            if (!dir.exists()) {
                return@addTool CallToolResult(content = listOf(TextContent(skillCreatorError("user skill '$skillName' does not exist"))))
            }
            val deletedTemplateIds = listUserTemplateNames(skillName).map { "$skillName/$it" }
            val safetyError = validateUserSkillDeleteTarget(dir)
            if (safetyError != null) {
                return@addTool CallToolResult(content = listOf(TextContent(skillCreatorError(safetyError))))
            }

            val deleted = runCatching { dir.deleteRecursively() }
                .getOrElse { e ->
                    BaseEventLog.add("delete_skill failed: ${e.message}")
                    return@addTool CallToolResult(content = listOf(TextContent(skillCreatorError("delete failed: ${e.message}"))))
                }
            if (!deleted || dir.exists()) {
                return@addTool CallToolResult(content = listOf(TextContent(skillCreatorError("delete failed: skill directory still exists"))))
            }

            BaseEventLog.add("delete_skill removed skill://$skillName/skill.md templates=$deletedTemplateIds")
            CallToolResult(content = listOf(TextContent(
                buildJsonObject {
                    put("success", true)
                    put("action", "deleted")
                    put("skill_name", skillName)
                    put("skill_uri", "skill://$skillName/skill.md")
                    put("templates_changed", true)
                    putJsonArray("deleted_template_ids") {
                        deletedTemplateIds.forEach { add(it) }
                    }
                    put("next_step", "The user-created skill was deleted. Template registry changed; refresh template infos before using show_template_card.")
                }.toString()
            )))
        }
    }


    private fun Intent.putJsonExtra(key: String, value: JsonElement) {
        when (value) {
            JsonNull -> putExtra(key, null as String?)
            is JsonPrimitive -> when {
                value.toString().startsWith("\"") -> putExtra(key, value.contentOrNull.orEmpty())
                value.booleanOrNull != null -> putExtra(key, value.booleanOrNull!!)
                value.intOrNull != null -> putExtra(key, value.intOrNull!!)
                value.longOrNull != null -> putExtra(key, value.longOrNull!!)
                value.doubleOrNull != null -> putExtra(key, value.doubleOrNull!!)
                else -> putExtra(key, value.contentOrNull ?: value.toString())
            }
            else -> putExtra(key, value.toString())
        }
    }

    /** Registers 5 calendar MCP tools: list_calendars, list_events, create_event,
     *  update_event, delete_event. All operate on the Android Calendar Provider. */
    private fun registerCalendarSkill(server: Server) {
        val skill = CalendarSkill(this)

        // ── list_calendars ───────────────────────────────────────────────
        server.addTool(
            name = "list_calendars",
            description = "列出设备上所有日历账户（id, name, account）。用于多账户场景让用户选择。",
            inputSchema = ToolSchema(
                properties = buildJsonObject { /* no params */ },
                required = emptyList(),
            ),
        ) { request ->
            Log.i(TAG, "list_calendars called")
            BaseEventLog.add("Tool called: list_calendars")
            requireRuntimePermissionsForTool(
                "list_calendars",
                listOf(Manifest.permission.READ_CALENDAR),
            )?.let { return@addTool it }
            try {
                val calendars = skill.listCalendars()
                val json = buildJsonArray {
                    for (c in calendars) {
                        add(buildJsonObject {
                            put("id", c.id)
                            put("display_name", c.displayName)
                            put("account_name", c.accountName)
                            put("account_type", c.accountType)
                            put("visible", c.visible)
                            put("is_primary", c.isPrimary)
                        })
                    }
                }
                val count = calendars.size
                // Build items_html for template card (server-side, fast)
                val itemsHtml = calendars.joinToString("") { c ->
                    "<a class=\"cal-row\" href=\"card-action://select_account?calendar_id=${c.id}\" " +
                        "style=\"display:block;padding:10px 14px;border:1px solid var(--phoneai-outline-variant);border-radius:12px;" +
                        "text-decoration:none;color:var(--phoneai-on-surface);margin-bottom:8px\">" +
                        "<span style=\"display:block;font-size:15px;font-weight:500\">${escapeHtml(c.displayName)}</span>" +
                        "<span data-phoneai-tone=\"secondary\" style=\"display:block;font-size:12px;color:var(--phoneai-on-surface-variant);margin-top:2px\">${escapeHtml(c.accountName)}</span>" +
                        "</a>"
                }
                Log.i(TAG, "list_calendars: $count calendar(s)")
                BaseEventLog.add("list_calendars returned $count calendar(s)")
                val msg = if (count >= 2) {
                    json.toString() + "\n\n检测到多个日历账户。请先调用 read_resource(uri=\"skill://card/skill.md\") 读取卡片协议，" +
                        "再用 show_template_card(placement=\"above_input\", template_id=\"calendar/account_picker\", " +
                        "fields={items_html: \"${escapeHtml(itemsHtml)}\"}) 推送选择卡片。" +
                        "推送卡片后请停止，等待用户在卡片上做出选择。用户的选择会以 card-action 回流给你，你再继续操作。"
                } else json.toString()
                CallToolResult(content = listOf(TextContent(msg)))
            } catch (e: SecurityException) {
                Log.e(TAG, "list_calendars: permission denied", e)
                BaseEventLog.add("list_calendars failed: permission denied")
                CallToolResult(content = listOf(TextContent(
                    "错误：没有日历权限。请在系统设置中授予 PhoneAI 日历权限。"
                )))
            } catch (e: Exception) {
                Log.e(TAG, "list_calendars: unexpected error", e)
                BaseEventLog.add("list_calendars failed: ${e.message}")
                CallToolResult(content = listOf(TextContent("错误：${e.message}")))
            }
        }

        // ── list_events ──────────────────────────────────────────────────
        server.addTool(
            name = "list_events",
            description = "按时间范围查询日历事件。**强烈建议不传 calendar_id**，一次性查询所有日历的事件（速度快）。返回事件列表含 calendar_id 和 account_name，方便区分属于哪个账户。",
            inputSchema = ToolSchema(
                properties = buildJsonObject {
                    putJsonObject("calendar_id") {
                        put("type", "integer")
                        put("description", "日历账户 ID（可选，不传则查全部日历）")
                    }
                    putJsonObject("start_time") {
                        put("type", "string")
                        put("description", "查询起始时间 ISO8601 格式，例如 2026-07-01T00:00:00")
                    }
                    putJsonObject("end_time") {
                        put("type", "string")
                        put("description", "查询结束时间 ISO8601 格式，例如 2026-07-02T00:00:00")
                    }
                },
                required = listOf("start_time", "end_time"),
            ),
        ) { request ->
            val calendarId = request.arguments?.get("calendar_id")?.jsonPrimitive?.longOrNull
            val startStr = request.arguments?.get("start_time")?.jsonPrimitive?.content
            val endStr = request.arguments?.get("end_time")?.jsonPrimitive?.content
            Log.i(TAG, "list_events called calendarId=$calendarId start=$startStr end=$endStr")
            BaseEventLog.add("Tool called: list_events calendarId=$calendarId start=$startStr end=$endStr")
            requireRuntimePermissionsForTool(
                "list_events",
                listOf(Manifest.permission.READ_CALENDAR),
            )?.let { return@addTool it }
            if (startStr == null || endStr == null) {
                return@addTool CallToolResult(
                    content = listOf(TextContent("错误：start_time 和 end_time 必填"))
                )
            }
            try {
                val startMillis = parseIso8601ToEpochMillis(startStr)
                val endMillis = parseIso8601ToEpochMillis(endStr)
                val events = skill.listEvents(calendarId, startMillis, endMillis)
                // Build calendar-id → display-name map for items_html
                val calMap = skill.listCalendars().associate { it.id to it.displayName }
                val json = buildJsonArray {
                    for (e in events) {
                        val acctName = calMap[e.calendarId] ?: ""
                        add(buildJsonObject {
                            put("id", e.id); put("calendar_id", e.calendarId)
                            put("title", e.title)
                            put("start_time", epochMillisToIso8601(e.startTime))
                            put("end_time", epochMillisToIso8601(e.endTime))
                            put("start_time_local", epochMillisToLocalTime(e.startTime))
                            put("end_time_local", epochMillisToLocalTime(e.endTime))
                            put("account_name", acctName)
                            put("location", e.location?.let { JsonPrimitive(it) } ?: JsonNull)
                            put("description", e.description?.let { JsonPrimitive(it) } ?: JsonNull)
                            put("all_day", e.allDay)
                        })
                    }
                }
                // Build items_html for template card
                val itemsHtml = events.joinToString("") { e ->
                    val acctName = escapeHtml(calMap[e.calendarId] ?: "")
                    "<a class=\"evt\" href=\"card-action://select_event?event_id=${e.id}\" " +
                        "style=\"display:block;padding:10px 14px;border:1px solid var(--phoneai-outline-variant);border-radius:12px;" +
                        "text-decoration:none;color:var(--phoneai-on-surface);margin-bottom:8px\">" +
                        "<span style=\"display:block;font-size:15px;font-weight:500\">${escapeHtml(e.title)}</span>" +
                        "<span data-phoneai-tone=\"secondary\" style=\"display:block;font-size:12px;color:var(--phoneai-on-surface-variant);margin-top:2px\">" +
                        "${epochMillisToLocalTime(e.startTime)} → ${epochMillisToLocalTime(e.endTime)}</span>" +
                        "<span data-phoneai-tone=\"secondary\" style=\"display:block;font-size:12px;color:var(--phoneai-on-surface-variant)\">${acctName}</span>" +
                        "</a>"
                }
                Log.i(TAG, "list_events: ${events.size} event(s)")
                BaseEventLog.add("list_events returned ${events.size} event(s)")
                val msg = if (events.size >= 2) {
                    json.toString() + "\n\n找到多个事件。请先调用 read_resource(uri=\"skill://card/skill.md\") 读取卡片协议，" +
                        "再用 show_template_card(placement=\"inline\", template_id=\"calendar/event_list\", " +
                        "fields={items_html: \"${escapeHtml(itemsHtml)}\"}) 展示事件列表。" +
                        "推送卡片后请停止，等待用户在卡片上做出选择。用户的选择会以 card-action 回流给你，你再继续操作。"
                } else json.toString()
                CallToolResult(content = listOf(TextContent(msg)))
            } catch (e: DateTimeParseException) {
                CallToolResult(content = listOf(TextContent("错误：时间格式不正确，请使用 ISO8601 格式（例如 2026-07-01T08:00:00）")))
            } catch (e: SecurityException) {
                CallToolResult(content = listOf(TextContent("错误：没有日历权限。")))
            } catch (e: Exception) {
                CallToolResult(content = listOf(TextContent("错误：${e.message}")))
            }
        }

        // ── create_event ─────────────────────────────────────────────────
        server.addTool(
            name = "create_event",
            description = "在系统日历中创建新事件，也用于创建普通提醒。calendar_id 可选，不传则自动使用主日历。用户说【提醒我...】时，event_type=reminder，创建一个 1 分钟长度的日历事件：title 写提醒内容，start_time 为提醒时间，end_time 可省略（默认 start_time+1分钟）；不要改用 create_alarm。提醒默认开始时提醒；普通日程默认提前30分钟提醒；但必须优先遵守用户已记住的默认提醒提前量偏好。可用 reminder_minutes_before 显式指定提前多少分钟提醒。如果用户要求【以后默认提前 X 分钟提醒】，LLM 应先调用记忆工具保存该偏好。创建成功后需推送 event_card 卡片。",
            inputSchema = ToolSchema(
                properties = buildJsonObject {
                    putJsonObject("calendar_id") {
                        put("type", "integer")
                        put("description", "日历账户 ID（可选，不传则使用主日历）")
                    }
                    putJsonObject("title") {
                        put("type", "string")
                        put("description", "事件标题")
                    }
                    putJsonObject("start_time") {
                        put("type", "string")
                        put("description", "事件开始时间 ISO8601")
                    }
                    putJsonObject("end_time") {
                        put("type", "string")
                        put("description", "事件结束时间 ISO8601。提醒可省略，默认 start_time+1分钟；普通日程省略时默认 start_time+30分钟。")
                    }
                    putJsonObject("description") {
                        put("type", "string")
                        put("description", "事件描述（可选）")
                    }
                    putJsonObject("location") {
                        put("type", "string")
                        put("description", "事件地点（可选）")
                    }
                    putJsonObject("event_type") {
                        put("type", "string")
                        put("enum", buildJsonArray {
                            add(JsonPrimitive("event"))
                            add(JsonPrimitive("reminder"))
                        })
                        put("description", "event=普通日程，reminder=提醒。用户说【提醒我...】时必须传 reminder。默认 event。")
                    }
                    putJsonObject("reminder_minutes_before") {
                        put("type", "integer")
                        put("description", "提前多少分钟提醒。event_type=reminder 默认 0（开始时提醒）；event 默认 30。")
                    }
                },
                required = listOf("title", "start_time"),
            ),
        ) { request ->
            var calendarId = request.arguments?.get("calendar_id")?.jsonPrimitive?.longOrNull
            val title = request.arguments?.get("title")?.jsonPrimitive?.content
            val startStr = request.arguments?.get("start_time")?.jsonPrimitive?.content
            val endStr = request.arguments?.get("end_time")?.jsonPrimitive?.content
            val description = request.arguments?.get("description")?.jsonPrimitive?.content
            val location = request.arguments?.get("location")?.jsonPrimitive?.content
            val eventType = request.arguments?.get("event_type")?.jsonPrimitive?.contentOrNull ?: "event"
            val isReminder = eventType == "reminder"
            val reminderMinutesBefore = request.arguments?.get("reminder_minutes_before")?.jsonPrimitive?.intOrNull
                ?: if (isReminder) 0 else 30
            requireRuntimePermissionsForTool(
                "create_event",
                listOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR),
            )?.let { return@addTool it }
            // Default to primary calendar if not specified
            var calName = ""
            if (calendarId == null) {
                val calendars = skill.listCalendars()
                val primary = calendars.find { it.isPrimary } ?: calendars.firstOrNull()
                calendarId = primary?.id
                calName = primary?.displayName ?: "主日历"
            } else {
                calName = skill.listCalendars().find { it.id == calendarId }?.displayName ?: "日历"
            }
            Log.i(TAG, "create_event: title=$title calendarId=$calendarId calName=$calName")
            BaseEventLog.add("Tool called: create_event title=$title calendarId=$calendarId")
            if (calendarId == null || title == null || startStr == null) {
                return@addTool CallToolResult(
                    content = listOf(TextContent("错误：未找到可用日历账户。请先在设备上添加日历账户，或显式指定 calendar_id。"))
                )
            }
            try {
                val startMillis = parseIso8601ToEpochMillis(startStr)
                val endMillis = endStr?.let { parseIso8601ToEpochMillis(it) }
                    ?: startMillis + if (isReminder) 60_000L else 30 * 60_000L
                val eventId = skill.createEvent(
                    calendarId,
                    title,
                    startMillis,
                    endMillis,
                    description,
                    location,
                    reminderMinutesBefore,
                )
                val event = skill.getEvent(eventId)
                val json = buildJsonObject {
                    put("id", eventId)
                    put("event_type", eventType)
                    put("reminder_minutes_before", reminderMinutesBefore)
                    if (event != null) {
                        put("calendar_id", event.calendarId)
                        put("account_name", calName)
                        put("title", event.title)
                        put("start_time", epochMillisToIso8601(event.startTime))
                        put("end_time", epochMillisToIso8601(event.endTime))
                        put("start_time_local", epochMillisToLocalTime(event.startTime))
                        put("end_time_local", epochMillisToLocalTime(event.endTime))
                        put("location", event.location?.let { JsonPrimitive(it) } ?: JsonNull)
                        put("description", event.description?.let { JsonPrimitive(it) } ?: JsonNull)
                        put("all_day", event.allDay)
                    }
                }
                BaseEventLog.add("create_event success: id=$eventId")
                CallToolResult(content = listOf(TextContent(
                    json.toString() +
                        "\n\n已添加到「${calName}」。如果你想默认使用其他日历账户，请告诉我，我会用记忆工具记住你的偏好。" +
                        "\n提醒设置：${reminderMinutesBefore} 分钟前提醒；提醒方式由系统日历 App 处理，通常是系统日历通知/铃声。" +
                        "\n\n接下来请调用 read_resource(uri=\"skill://card/skill.md\") 读取通用卡片协议，" +
                        "再调用 read_resource(uri=\"skill://calendar/skill.md\") 读取日历 skill 文档，" +
                        "最后用 show_template_card(placement=\"top\", template_id=\"calendar/event_card\", " +
                        "fields={event_id,title,account_name,start_time_local,end_time_local,reminder_text,location,description}) 推送事件确认卡片。" +
                        " reminder_text 传 \"${reminderMinutesBefore} 分钟前提醒\"。" +
                        "空字段传 \"—\"。"
                )))
            } catch (e: DateTimeParseException) {
                CallToolResult(content = listOf(TextContent("错误：时间格式不正确，请使用 ISO8601 格式")))
            } catch (e: SecurityException) {
                CallToolResult(content = listOf(TextContent("错误：没有日历权限。")))
            } catch (e: Exception) {
                CallToolResult(content = listOf(TextContent("错误：${e.message}")))
            }
        }

        // ── update_event ─────────────────────────────────────────────────
        server.addTool(
            name = "update_event",
            description = "修改已有的日历事件。只需传要修改的字段，未传字段保持不变。修改成功后需推送 event_card 卡片确认。",
            inputSchema = ToolSchema(
                properties = buildJsonObject {
                    putJsonObject("event_id") {
                        put("type", "integer")
                        put("description", "要修改的事件 ID")
                    }
                    putJsonObject("calendar_id") {
                        put("type", "integer")
                        put("description", "迁移到目标日历 ID（可选）")
                    }
                    putJsonObject("title") {
                        put("type", "string")
                        put("description", "新标题（可选）")
                    }
                    putJsonObject("start_time") {
                        put("type", "string")
                        put("description", "新开始时间 ISO8601（可选）")
                    }
                    putJsonObject("end_time") {
                        put("type", "string")
                        put("description", "新结束时间 ISO8601（可选）")
                    }
                    putJsonObject("description") {
                        put("type", "string")
                        put("description", "新描述（可选）")
                    }
                    putJsonObject("location") {
                        put("type", "string")
                        put("description", "新地点（可选）")
                    }
                },
                required = listOf("event_id"),
            ),
        ) { request ->
            val eventId = request.arguments?.get("event_id")?.jsonPrimitive?.longOrNull
            val calendarId = request.arguments?.get("calendar_id")?.jsonPrimitive?.longOrNull
            val title = request.arguments?.get("title")?.jsonPrimitive?.content
            val startStr = request.arguments?.get("start_time")?.jsonPrimitive?.content
            val endStr = request.arguments?.get("end_time")?.jsonPrimitive?.content
            val description = request.arguments?.get("description")?.jsonPrimitive?.content
            val location = request.arguments?.get("location")?.jsonPrimitive?.content
            Log.i(TAG, "update_event: eventId=$eventId title=$title")
            BaseEventLog.add("Tool called: update_event eventId=$eventId")
            requireRuntimePermissionsForTool(
                "update_event",
                listOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR),
            )?.let { return@addTool it }
            if (eventId == null) {
                return@addTool CallToolResult(
                    content = listOf(TextContent("错误：event_id 必填"))
                )
            }
            try {
                val startMillis = startStr?.let { parseIso8601ToEpochMillis(it) }
                val endMillis = endStr?.let { parseIso8601ToEpochMillis(it) }
                val updated = skill.updateEvent(eventId, calendarId, title, startMillis, endMillis, description, location)
                val calName = skill.listCalendars().find { it.id == updated.calendarId }?.displayName ?: ""
                val json = buildJsonObject {
                    put("id", updated.id)
                    put("calendar_id", updated.calendarId)
                    put("account_name", calName)
                    put("title", updated.title)
                    put("start_time", epochMillisToIso8601(updated.startTime))
                    put("end_time", epochMillisToIso8601(updated.endTime))
                    put("start_time_local", epochMillisToLocalTime(updated.startTime))
                    put("end_time_local", epochMillisToLocalTime(updated.endTime))
                    put("location", updated.location?.let { JsonPrimitive(it) } ?: JsonNull)
                    put("description", updated.description?.let { JsonPrimitive(it) } ?: JsonNull)
                    put("all_day", updated.allDay)
                }
                BaseEventLog.add("update_event success: id=$eventId")
                CallToolResult(content = listOf(TextContent(
                    json.toString() +
                        "\n\n接下来请调用 read_resource(uri=\"skill://card/skill.md\") 读取通用卡片协议，" +
                        "再调用 read_resource(uri=\"skill://calendar/skill.md\") 读取日历 skill 文档，" +
                        "最后用 show_template_card(placement=\"top\", template_id=\"calendar/event_card\", " +
                        "fields={event_id,title,account_name,start_time_local,end_time_local,reminder_text,location,description}) 推送事件更新确认卡片。" +
                        " reminder_text 传 \"按原日历提醒设置\"。" +
                        "空字段传 \"—\"。"
                )))
            } catch (e: DateTimeParseException) {
                CallToolResult(content = listOf(TextContent("错误：时间格式不正确，请使用 ISO8601 格式")))
            } catch (e: SecurityException) {
                CallToolResult(content = listOf(TextContent("错误：没有日历权限。")))
            } catch (e: Exception) {
                CallToolResult(content = listOf(TextContent("错误：${e.message}")))
            }
        }

        // ── delete_event ─────────────────────────────────────────────────
        server.addTool(
            name = "delete_event",
            description = "删除指定的日历事件。删除成功后需推送确认卡片告知用户。",
            inputSchema = ToolSchema(
                properties = buildJsonObject {
                    putJsonObject("event_id") {
                        put("type", "integer")
                        put("description", "要删除的事件 ID")
                    }
                },
                required = listOf("event_id"),
            ),
        ) { request ->
            val eventId = request.arguments?.get("event_id")?.jsonPrimitive?.longOrNull
            Log.i(TAG, "delete_event: eventId=$eventId")
            BaseEventLog.add("Tool called: delete_event eventId=$eventId")
            requireRuntimePermissionsForTool(
                "delete_event",
                listOf(Manifest.permission.WRITE_CALENDAR),
            )?.let { return@addTool it }
            if (eventId == null) {
                return@addTool CallToolResult(
                    content = listOf(TextContent("错误：event_id 必填"))
                )
            }
            try {
                skill.deleteEvent(eventId)
                val json = buildJsonObject {
                    put("deleted", true)
                    put("event_id", eventId)
                }
                BaseEventLog.add("delete_event success: id=$eventId")
                CallToolResult(content = listOf(TextContent(
                    json.toString() +
                        "\n\n接下来请调用 read_resource(uri=\"skill://card/skill.md\") 读取通用卡片协议，" +
                        "再用 show_template_card(placement=\"top\", template_id=\"calendar/event_deleted_card\", " +
                        "fields={event_id:\"$eventId\", title:\"事件\", " +
                        "hint:\"事件已从日历中删除\"}) 推送删除确认卡片。"
                )))
            } catch (e: SecurityException) {
                CallToolResult(content = listOf(TextContent("错误：没有日历权限。")))
            } catch (e: Exception) {
                CallToolResult(content = listOf(TextContent("错误：${e.message}")))
            }
        }
    }

    private fun requireRuntimePermissionsForTool(
        toolName: String,
        permissions: List<String>,
    ): CallToolResult? {
        val missing = permissions
            .filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
            .distinct()
        if (missing.isEmpty()) return null

        BaseEventLog.add("Tool $toolName missing permissions: ${missing.joinToString()}")
        val requested = try {
            startActivity(Intent(this, MainActivity::class.java).apply {
                action = MainActivity.ACTION_REQUEST_RUNTIME_PERMISSIONS
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
                putExtra(MainActivity.EXTRA_RUNTIME_PERMISSIONS, missing.toTypedArray())
            })
            true
        } catch (e: Exception) {
            Log.e(TAG, "request permissions failed for $toolName: ${e.message}", e)
            false
        }

        val labels = missing.joinToString("、") { runtimePermissionLabel(it) }
        val message = if (requested) {
            "需要${labels}权限。我已打开 PhoneAI 权限请求，请授权后再重试 $toolName。"
        } else {
            "需要${labels}权限，但无法自动打开权限请求。请在系统设置中授予 PhoneAI 权限后重试 $toolName。"
        }
        return CallToolResult(content = listOf(TextContent(message)))
    }

    private fun runtimePermissionLabel(permission: String): String =
        when (permission) {
            Manifest.permission.READ_CALENDAR -> "读取日历"
            Manifest.permission.WRITE_CALENDAR -> "写入日历"
            Manifest.permission.RECORD_AUDIO -> "麦克风"
            Manifest.permission.CALL_PHONE -> "拨打电话"
            Manifest.permission.POST_NOTIFICATIONS -> "通知"
            else -> permission.substringAfterLast('.')
        }

    // ── Alarm Skill ──────────────────────────────────────────────────────

    /** Registers 5 alarm MCP tools using PhoneAI managed alarms. */
    private fun registerAlarmSkill(server: Server) {
        val skill = AlarmSkill(this)

        // ── create_alarm ─────────────────────────────────────────────────
        server.addTool(
            name = "create_alarm",
            description = "在系统时钟 App 中创建闹钟。仅当用户明确说闹钟/起床叫我/每天工作日响铃等强闹钟需求时使用; 普通提醒不要用本工具, 应使用 create_event 创建日历提醒。传入绝对时间 ISO8601。重复闹钟用 days_of_week。Android 系统没有公开 API 供程序化修改或删除系统时钟闹钟, 因此修改删除需使用 update_alarm/delete_alarm 打开系统时钟 App 让用户手动操作。",
            inputSchema = ToolSchema(
                properties = buildJsonObject {
                    putJsonObject("time_iso8601") {
                        put("type", "string")
                        put("description", "闹钟触发时间 ISO8601，如 2026-07-01T08:30:00")
                    }
                    putJsonObject("label") {
                        put("type", "string")
                        put("description", "闹钟标签（可选）")
                    }
                    putJsonObject("days_of_week") {
                        put("type", "array")
                        put("description", "重复日，空=一次性。值: 1(周日) 2(周一) 3(周二) 4(周三) 5(周四) 6(周五) 7(周六)。如 [2,3,4,5,6] 表示工作日")
                    }
                    putJsonObject("workday_only") {
                        put("type", "boolean")
                        put("description", "仅工作日响铃。为 true 时会读取系统日历节假日，跳过放假日。")
                    }
                },
                required = listOf("time_iso8601"),
            ),
        ) { request ->
            val timeStr = request.arguments?.get("time_iso8601")?.jsonPrimitive?.content
            val label = request.arguments?.get("label")?.jsonPrimitive?.content
            val daysElement = request.arguments?.get("days_of_week")
            val daysArr = if (daysElement is JsonArray) daysElement else null
            val workdayOnly = request.arguments?.get("workday_only")?.jsonPrimitive?.contentOrNull == "true"
            BaseEventLog.add("Tool called: create_alarm time=$timeStr label=$label days=$daysArr")
            if (timeStr == null) {
                return@addTool CallToolResult(
                    content = listOf(TextContent("错误：time_iso8601 必填"))
                )
            }
            try {
                val triggerMillis = parseIso8601ToEpochMillis(timeStr)
                val cal = java.util.Calendar.getInstance().apply { timeInMillis = triggerMillis }
                val hour = cal.get(java.util.Calendar.HOUR_OF_DAY)
                val minute = cal.get(java.util.Calendar.MINUTE)
                val daysOfWeek = if (daysArr != null) {
                    (0 until daysArr.size).mapNotNull { daysArr[it].jsonPrimitive.intOrNull }.filter { it in 1..7 }
                } else emptyList()

                val entry = AlarmSkill.AlarmEntry(
                    id = java.util.UUID.randomUUID().toString(),
                    hour = hour,
                    minute = minute,
                    triggerTimeMillis = triggerMillis,
                    daysOfWeek = daysOfWeek,
                    label = label,
                    workdayOnly = workdayOnly,
                )
                val stored = skill.addAlarmRecord(entry)  // save local record for tracking
                BaseEventLog.add("create_alarm: local record saved id=${stored.id}, will launch system clock")
                return@addTool CallToolResult(content = listOf(TextContent(
                    buildJsonObject {
                        put("mode", "conversation_system_clock_intent")
                        put("intent_action", "android.intent.action.SET_ALARM")
                        put("id", stored.id)
                        put("hour", stored.hour)
                        put("minute", stored.minute)
                        put("trigger_time", epochMillisToIso8601(stored.triggerTimeMillis))
                        put("days_of_week", buildJsonArray { stored.daysOfWeek.forEach { add(JsonPrimitive(it.toLong())) } })
                        put("label", stored.label?.let { JsonPrimitive(it) } ?: JsonNull)
                        put("workday_only", stored.workdayOnly)
                    }.toString() +
                        "\n\n系统时钟 App 已打开闹钟设置界面，用户可在系统时钟中确认或修改。" +
                        "Android 系统不支持程序化修改/删除系统时钟闹钟（没有公开 API），" +
                        "如需修改或删除，请使用 update_alarm / delete_alarm 工具打开系统时钟 App 让用户手动操作。" +
                        "闹钟记录已保存在本地，可通过 list_alarms 查询。"
                )))
            } catch (e: Exception) {
                CallToolResult(content = listOf(TextContent("错误：${e.message}")))
            }
        }

        // ── list_alarms ──────────────────────────────────────────────────
        server.addTool(
            name = "list_alarms",
            description = "列出已创建的闹钟本地记录。用于查看曾通过 create_alarm 设置过哪些闹钟。注意：Android 系统不支持通过公开 API 查询系统时钟 App 中的闹钟，因此这里只能查到本助手创建的记录。",
            inputSchema = ToolSchema(
                properties = buildJsonObject { /* no params */ },
                required = emptyList(),
            ),
        ) { request ->
            BaseEventLog.add("Tool called: list_alarms")
            try {
                val alarms = skill.listAlarms()
                val json = buildJsonArray {
                    for (a in alarms) {
                        add(buildJsonObject {
                            put("id", a.id)
                            put("hour", a.hour)
                            put("minute", a.minute)
                            put("trigger_time", epochMillisToIso8601(a.triggerTimeMillis))
                            put("days_of_week", buildJsonArray { a.daysOfWeek.forEach { add(JsonPrimitive(it.toLong())) } })
                            put("label", a.label?.let { JsonPrimitive(it) } ?: JsonNull)
                            put("enabled", a.enabled)
                            put("ringtone_uri", a.ringtoneUri?.let { JsonPrimitive(it) } ?: JsonNull)
                            put("workday_only", a.workdayOnly)
                        })
                    }
                }
                val itemsHtml = alarms.joinToString("") { a ->
                    "<a class=\"alarm-row\" href=\"card-action://select_alarm?alarm_id=${a.id}\" " +
                        "style=\"display:block;padding:10px 14px;border:1px solid var(--phoneai-outline-variant);border-radius:12px;" +
                        "text-decoration:none;color:var(--phoneai-on-surface);margin-bottom:8px\">" +
                        "<span data-phoneai-tone=\"primary\" style=\"display:block;font-size:18px;font-weight:600;color:var(--phoneai-primary)\">" +
                        "${String.format("%02d", a.hour)}:${String.format("%02d", a.minute)}</span>" +
                        (if (a.label != null) "<span style=\"display:block;font-size:14px;margin-top:2px\">${escapeHtml(a.label)}</span>" else "") +
                        "<span data-phoneai-tone=\"secondary\" style=\"display:block;font-size:12px;color:var(--phoneai-on-surface-variant);margin-top:2px\">" +
                        alarmDaysText(a.daysOfWeek, a.workdayOnly) + "</span>" +
                        "</a>"
                }
                BaseEventLog.add("list_alarms returned ${alarms.size} record(s)")
                val msg = if (alarms.size >= 2) {
                    json.toString() + "\n\n找到多个闹钟记录。请调用 read_resource(uri=\"skill://card/skill.md\") 读取卡片协议，" +
                        "再用 show_template_card(placement=\"inline\", template_id=\"alarm/alarm_list\", " +
                        "fields={items_html: \"${escapeHtml(itemsHtml)}\"}) 展示闹钟列表。" +
                        "推送卡片后请停止，等待用户在卡片上做出选择。"
                } else json.toString()
                CallToolResult(content = listOf(TextContent(msg)))
            } catch (e: Exception) {
                CallToolResult(content = listOf(TextContent("错误：${e.message}")))
            }
        }

        // ── search_alarms ────────────────────────────────────────────────
        server.addTool(
            name = "search_alarms",
            description = "按时间模糊搜索已创建的闹钟记录（±N 分钟窗口）。仅用于用户明确要查找/修改/删除闹钟；普通提醒走 create_event。注意：本工具只搜索本助手创建的记录，无法搜索系统时钟 App 中由用户手动创建的闹钟。",
            inputSchema = ToolSchema(
                properties = buildJsonObject {
                    putJsonObject("time_iso8601") {
                        put("type", "string")
                        put("description", "目标时间 ISO8601")
                    }
                    putJsonObject("window_minutes") {
                        put("type", "integer")
                        put("description", "搜索窗口（分钟），默认 1")
                    }
                },
                required = listOf("time_iso8601"),
            ),
        ) { request ->
            val timeStr = request.arguments?.get("time_iso8601")?.jsonPrimitive?.content
            val window = request.arguments?.get("window_minutes")?.jsonPrimitive?.intOrNull ?: 1
            BaseEventLog.add("Tool called: search_alarms time=$timeStr window=$window")
            if (timeStr == null) {
                return@addTool CallToolResult(
                    content = listOf(TextContent("错误：time_iso8601 必填"))
                )
            }
            try {
                val targetMillis = parseIso8601ToEpochMillis(timeStr)
                val results = skill.searchAlarms(targetMillis, window)
                val json = buildJsonArray {
                    for (a in results) {
                        add(buildJsonObject {
                            put("id", a.id); put("hour", a.hour); put("minute", a.minute)
                            put("trigger_time", epochMillisToIso8601(a.triggerTimeMillis))
                            put("label", a.label?.let { JsonPrimitive(it) } ?: JsonNull)
                            put("days_of_week", buildJsonArray { a.daysOfWeek.forEach { add(JsonPrimitive(it.toLong())) } })
                            put("workday_only", a.workdayOnly)
                        })
                    }
                }
                val itemsHtml = results.joinToString("") { a ->
                    "<a class=\"alarm-row\" href=\"card-action://select_alarm?alarm_id=${a.id}\" " +
                        "style=\"display:block;padding:10px 14px;border:1px solid var(--phoneai-outline-variant);border-radius:12px;" +
                        "text-decoration:none;color:var(--phoneai-on-surface);margin-bottom:8px\">" +
                        "<span data-phoneai-tone=\"primary\" style=\"display:block;font-size:18px;font-weight:600;color:var(--phoneai-primary)\">" +
                        "${String.format("%02d", a.hour)}:${String.format("%02d", a.minute)}</span>" +
                        (if (a.label != null) "<span style=\"display:block;font-size:14px;margin-top:2px\">${escapeHtml(a.label)}</span>" else "") +
                        "<span data-phoneai-tone=\"secondary\" style=\"display:block;font-size:12px;color:var(--phoneai-on-surface-variant);margin-top:2px\">" +
                        alarmDaysText(a.daysOfWeek, a.workdayOnly) + "</span>" +
                        "</a>"
                }
                BaseEventLog.add("search_alarms returned ${results.size} result(s)")
                val msg = if (results.size >= 2) {
                    json.toString() + "\n\n找到多个闹钟。请调用 read_resource(uri=\"skill://card/skill.md\") 读取卡片协议，" +
                        "再用 show_template_card(placement=\"inline\", template_id=\"alarm/alarm_list\", " +
                        "fields={items_html: \"${escapeHtml(itemsHtml)}\"}) 展示闹钟列表。" +
                        "推送卡片后请停止，等待用户在卡片上做出选择。用户的选择会以 card-action 回流给你，你再继续操作。"
                } else json.toString()
                CallToolResult(content = listOf(TextContent(msg)))
            } catch (e: Exception) {
                CallToolResult(content = listOf(TextContent("错误：${e.message}")))
            }
        }

        // ── set_timer ────────────────────────────────────────────────────
        server.addTool(
            name = "set_timer",
            description = "创建倒计时。倒计时到期后会有系统通知提醒。倒计时列表可在侧边栏的倒计时列表中查看。",
            inputSchema = ToolSchema(
                properties = buildJsonObject {
                    putJsonObject("seconds") {
                        put("type", "integer")
                        put("description", "倒计时秒数")
                    }
                    putJsonObject("label") {
                        put("type", "string")
                        put("description", "倒计时标签（可选）")
                    }
                },
                required = listOf("seconds"),
            ),
        ) { request ->
            val seconds = request.arguments?.get("seconds")?.jsonPrimitive?.intOrNull
            val label = request.arguments?.get("label")?.jsonPrimitive?.content
            BaseEventLog.add("Tool called: set_timer seconds=$seconds label=$label")
            if (seconds == null) {
                return@addTool CallToolResult(
                    content = listOf(TextContent("错误：seconds 必填"))
                )
            }
            try {
                val timer = skill.createTimer(seconds, label)
                BaseEventLog.add("set_timer success: ${seconds}s id=${timer.id}")
                CallToolResult(content = listOf(TextContent(
                    buildJsonObject {
                        put("id", timer.id)
                        put("duration_seconds", timer.durationSeconds)
                        put("trigger_time", epochMillisToIso8601(timer.triggerTimeMillis))
                        put("label", timer.label?.let { JsonPrimitive(it) } ?: JsonNull)
                        put("enabled", timer.enabled)
                    }.toString() +
                        "\n\n已启动 ${seconds} 秒倒计时。${if (label != null) "标签：「$label」" else ""}" +
                        "\n倒计时到期后会有系统通知提醒，可在侧边栏倒计时列表中查看实时剩余时间。"
                )))
            } catch (e: Exception) {
                CallToolResult(content = listOf(TextContent("错误：${e.message}")))
            }
        }

        // ── list_timers ──────────────────────────────────────────────────
        server.addTool(
            name = "list_timers",
            description = "列出 PhoneAI 本地倒计时。",
            inputSchema = ToolSchema(
                properties = buildJsonObject { },
                required = emptyList(),
            ),
        ) { request ->
            BaseEventLog.add("Tool called: list_timers")
            try {
                val timers = skill.listTimers()
                val json = buildJsonArray {
                    timers.forEach { t ->
                        add(buildJsonObject {
                            put("id", t.id)
                            put("duration_seconds", t.durationSeconds)
                            put("trigger_time", epochMillisToIso8601(t.triggerTimeMillis))
                            put("label", t.label?.let { JsonPrimitive(it) } ?: JsonNull)
                            put("enabled", t.enabled)
                        })
                    }
                }
                CallToolResult(content = listOf(TextContent(json.toString())))
            } catch (e: Exception) {
                CallToolResult(content = listOf(TextContent("错误：${e.message}")))
            }
        }

        // ── delete_timer ─────────────────────────────────────────────────
        server.addTool(
            name = "delete_timer",
            description = "取消并删除 PhoneAI 本地倒计时。",
            inputSchema = ToolSchema(
                properties = buildJsonObject {
                    putJsonObject("timer_id") {
                        put("type", "string")
                        put("description", "倒计时 ID")
                    }
                },
                required = listOf("timer_id"),
            ),
        ) { request ->
            val timerId = request.arguments?.get("timer_id")?.jsonPrimitive?.content
            BaseEventLog.add("Tool called: delete_timer id=$timerId")
            if (timerId == null) {
                return@addTool CallToolResult(content = listOf(TextContent("错误：timer_id 必填")))
            }
            try {
                val removed = skill.removeTimer(timerId)
                CallToolResult(content = listOf(TextContent(
                    if (removed != null) {
                        "PhoneAI 本地倒计时已取消并删除（倒计时 ID=$timerId）。"
                    } else {
                        "未找到该 PhoneAI 本地倒计时记录（ID=$timerId）。"
                    }
                )))
            } catch (e: Exception) {
                CallToolResult(content = listOf(TextContent("错误：${e.message}")))
            }
        }

        // ── update_alarm ──────────────────────────────────────────────────
        server.addTool(
            name = "update_alarm",
            description = "修改闹钟。Android 系统没有公开 API 支持程序化修改系统时钟闹钟，因此本工具会打开系统时钟 App 供用户手动修改。你必须清楚告知用户：Android 系统限制，无法程序化修改闹钟，请在打开的时钟 App 中手动找到对应闹钟进行修改，完成后告诉我。",
            inputSchema = ToolSchema(
                properties = buildJsonObject {
                    putJsonObject("alarm_id") {
                        put("type", "string")
                        put("description", "要修改的闹钟 ID（通过 list_alarms 获取）")
                    }
                },
                required = listOf("alarm_id"),
            ),
        ) { request ->
            val alarmId = request.arguments?.get("alarm_id")?.jsonPrimitive?.content
            BaseEventLog.add("Tool called: update_alarm id=$alarmId")
            try {
                val intent = Intent(AlarmClock.ACTION_SHOW_ALARMS).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                this@McpHostService.startActivity(intent)
                BaseEventLog.add("update_alarm: launched system clock for id=$alarmId")
                CallToolResult(content = listOf(TextContent(
                    buildJsonObject {
                        put("success", true)
                        put("mode", "launch_system_clock")
                        put("action", "ACTION_SHOW_ALARMS")
                        put("alarm_id", alarmId ?: "")
                        put("visible_behavior", "系统时钟 App 已打开，请告知用户手动找到并修改对应闹钟。")
                        put("warning", "Android 没有公开 API 支持程序化修改系统时钟闹钟，必须由用户手动操作。")
                    }.toString() +
                        "\n\n已打开系统时钟应用。请告知用户：由于 Android 系统限制，无法程序化修改闹钟，请在打开的时钟 App 中手动找到对应闹钟并修改。完成后告诉我。"
                )))
            } catch (e: Exception) {
                BaseEventLog.add("update_alarm failed: ${e.message}")
                CallToolResult(content = listOf(TextContent(
                    buildJsonObject {
                        put("success", false)
                        put("error", "无法打开系统时钟 App：${e.message}")
                        put("fallback", "请告知用户手动打开系统时钟 App 修改闹钟。")
                    }.toString()
                )))
            }
        }

        // ── delete_alarm ─────────────────────────────────────────────────
        server.addTool(
            name = "delete_alarm",
            description = "删除闹钟。Android 系统没有公开 API 支持程序化删除系统时钟闹钟，因此本工具会打开系统时钟 App 并删除本地记录。你必须清楚告知用户：Android 系统限制，无法程序化删除闹钟，请在打开的时钟 App 中手动删除对应闹钟，完成后告诉我。",
            inputSchema = ToolSchema(
                properties = buildJsonObject {
                    putJsonObject("alarm_id") {
                        put("type", "string")
                        put("description", "闹钟 ID（通过 list_alarms 获取）")
                    }
                },
                required = listOf("alarm_id"),
            ),
        ) { request ->
            val alarmId = request.arguments?.get("alarm_id")?.jsonPrimitive?.content
            BaseEventLog.add("Tool called: delete_alarm id=$alarmId")
            if (alarmId == null) {
                return@addTool CallToolResult(
                    content = listOf(TextContent("错误：alarm_id 必填"))
                )
            }
            try {
                val removed = skill.removeAlarmRecord(alarmId)  // remove local tracking record
                val intent = Intent(AlarmClock.ACTION_SHOW_ALARMS).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                this@McpHostService.startActivity(intent)
                BaseEventLog.add("delete_alarm: record removed=$removed id=$alarmId, launched system clock")
                CallToolResult(content = listOf(TextContent(
                    buildJsonObject {
                        put("success", true)
                        put("mode", "launch_system_clock")
                        put("action", "ACTION_SHOW_ALARMS")
                        put("alarm_id", alarmId)
                        put("local_record_deleted", removed != null)
                        put("visible_behavior", "系统时钟 App 已打开，本地记录已删除。请告知用户手动找到并删除对应闹钟。")
                        put("warning", "Android 没有公开 API 支持程序化删除系统时钟闹钟，必须由用户手动操作。")
                    }.toString() +
                        "\n\n已打开系统时钟应用，本地闹钟记录已清除。请告知用户：由于 Android 系统限制，无法程序化删除闹钟，请在打开的时钟 App 中手动删除对应闹钟。完成后告诉我。"
                )))
            } catch (e: Exception) {
                BaseEventLog.add("delete_alarm failed: ${e.message}")
                CallToolResult(content = listOf(TextContent("错误：${e.message}")))
            }
        }
    }

    // ── Time helpers ─────────────────────────────────────────────────────

    /** LLM passes the user's local time. Always interpret as device local timezone
     *  and convert to UTC epoch millis — the server owns timezone conversion. */
    private fun parseIso8601ToEpochMillis(iso: String): Long {
        val localDateTime = try {
            // Naive datetime without TZ info (e.g. "2026-07-01T08:30:00") → local time
            LocalDateTime.parse(iso, DateTimeFormatter.ISO_LOCAL_DATE_TIME)
        } catch (e: DateTimeParseException) {
            // Input has timezone offset → normalize to device local time
            ZonedDateTime.parse(iso).withZoneSameInstant(ZoneId.systemDefault()).toLocalDateTime()
        }
        return localDateTime.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    }

    private fun epochMillisToIso8601(millis: Long): String =
        Instant.ofEpochMilli(millis).toString()

    /** Format epoch millis as local-time string (e.g. "7月1日 10:00"). */
    private fun epochMillisToLocalTime(millis: Long): String {
        val fmt = java.time.format.DateTimeFormatter.ofPattern("M月d日 HH:mm")
        return Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()).format(fmt)
    }

    private fun alarmDaysText(daysOfWeek: List<Int>, workdayOnly: Boolean): String {
        if (daysOfWeek.isEmpty()) return if (workdayOnly) "仅工作日" else "仅一次"
        val names = mapOf(
            java.util.Calendar.SUNDAY to "周日",
            java.util.Calendar.MONDAY to "周一",
            java.util.Calendar.TUESDAY to "周二",
            java.util.Calendar.WEDNESDAY to "周三",
            java.util.Calendar.THURSDAY to "周四",
            java.util.Calendar.FRIDAY to "周五",
            java.util.Calendar.SATURDAY to "周六",
        )
        val repeat = daysOfWeek.sorted().joinToString("、") { names[it] ?: it.toString() }
        return if (workdayOnly) "$repeat（跳过节假日）" else repeat
    }

    /** Basic HTML-escape to prevent injection in server-generated card HTML. */
    private fun escapeHtml(s: String): String =
        s.replace("&", "&amp;")
         .replace("<", "&lt;")
         .replace(">", "&gt;")
         .replace("\"", "&quot;")

    /** Exposes each skill's skill.md as an MCP resource for the agent to read. */
    private fun registerSkillDocs(server: Server, skills: List<SkillEntry>) {
        for (skill in skills) {
            registerSkillResource(server, skill)
        }

        server.addResource(
            uri = "skill://templates/index.json",
            name = "card template registry",
            description = "Base 启动时按 skill 名 + template 名自动注册的卡片模板索引",
            mimeType = "application/json",
        ) { request ->
            Log.i(TAG, "readResource uri=${request.uri}")
            BaseEventLog.add("Template registry read: ${request.uri}")
            val text = buildTemplateIndex(loadSkillRegistry())
            ReadResourceResult(
                contents = listOf(TextResourceContents(text, request.uri, "application/json"))
            )
        }

        server.addResource(
            uri = "skill://skills/index.json",
            name = "skill registry",
            description = "当前可用 skill、卡片规范及其模板资源索引",
            mimeType = "application/json",
        ) { request ->
            Log.i(TAG, "readResource uri=${request.uri}")
            ReadResourceResult(
                contents = listOf(TextResourceContents(buildSkillIndex(loadSkillRegistry()), request.uri, "application/json")),
            )
        }
    }

    private fun registerManagedResourceFiles(server: Server, skills: List<SkillEntry>) {
        val registeredUris = buildSet {
            add("skill://templates/index.json")
            add("skill://skills/index.json")
            skills.forEach { skill ->
                add("skill://${skill.name}/skill.md")
                skill.templates.forEach { add(it.uri) }
            }
        }
        BaseMcpResourceStore.listFiles(this)
            .filterNot { it.uri in registeredUris }
            .forEach { managed ->
                server.addResource(
                    uri = managed.uri,
                    name = managed.file.name,
                    description = "用户导入的 Base MCP 资源文件",
                    mimeType = managed.mimeType,
                ) { request ->
                    val text = managed.file.takeIf { it.exists() }
                        ?.readText(Charsets.UTF_8)
                        .orEmpty()
                    ReadResourceResult(
                        contents = listOf(TextResourceContents(text, request.uri, managed.mimeType)),
                    )
                }
            }
    }

    private fun registerSkillResource(server: Server, entry: SkillEntry) {
        server.addResource(
            uri = "skill://${entry.name}/skill.md",
            name = "${entry.name} skill",
            description = "skill ${entry.name} 的说明文档",
            mimeType = "text/markdown",
        ) { request ->
            Log.i(TAG, "readResource uri=${request.uri}")
            BaseEventLog.add("Resource read: ${request.uri}")
            val text = readSkillText(entry)
            ReadResourceResult(
                contents = listOf(TextResourceContents(text, request.uri, "text/markdown"))
            )
        }

        for (template in entry.templates) registerTemplateResource(server, template)
    }

    private fun registerTemplateResource(server: Server, templateEntry: TemplateEntry) {
        server.addResource(
            uri = templateEntry.uri,
            name = "${templateEntry.id} card template",
            description = "template_id=${templateEntry.id} 的本地 HTML 卡片模板",
            mimeType = "text/html",
        ) { request ->
            Log.i(TAG, "readResource uri=${request.uri}")
            BaseEventLog.add("Template read: ${request.uri}")
            val text = readTemplateText(templateEntry)
            BaseEventLog.add("Template HTML ${templateEntry.id}: ${text.singleLinePreview()}")
            ReadResourceResult(
                contents = listOf(TextResourceContents(text, request.uri, "text/html"))
            )
        }
    }

    private fun loadSkillRegistry(): List<SkillEntry> {
        val names = assets.list("skills").orEmpty()
        BaseEventLog.add("Scanning skills asset directory: ${names.joinToString(", ").ifBlank { "(empty)" }}")
        val builtInSkills = names.mapNotNull { name ->
            val files = assets.list("skills/$name").orEmpty().toSet()
            if (!files.contains("skill.md")) return@mapNotNull null
            val templateNames = assets.list("skills/$name/templates").orEmpty()
                .filter { it.endsWith(".html") }
                .map { it.removeSuffix(".html") }
                .filter { it.isNotBlank() }
                .sorted()
            SkillEntry(
                name = name,
                skillAssetPath = "skills/$name/skill.md",
                templates = templateNames.map { templateName ->
                    val templatePath = "skills/$name/templates/$templateName.html"
                    TemplateEntry(
                        id = "$name/$templateName",
                        skill = name,
                        name = templateName,
                        uri = "skill://$name/templates/$templateName.html",
                        assetPath = templatePath,
                        fields = extractTemplateFields(readAssetText(templatePath, "")),
                    )
                },
            )
        }
        val userSkills = userSkillsRoot().listFiles { file -> file.isDirectory }.orEmpty()
            .mapNotNull { dir ->
                val skillName = sanitizeSkillName(dir.name)
                val skillFile = File(dir, "skill.md")
                if (skillName.isBlank() || !skillFile.exists() || isBuiltInSkill(skillName, builtInSkills)) {
                    null
                } else {
                    SkillEntry(
                        name = skillName,
                        skillFile = skillFile,
                        templates = listUserTemplateEntries(skillName),
                    )
                }
            }
        return (builtInSkills + userSkills).sortedBy { it.name }
    }

    private fun buildTemplateIndex(skills: List<SkillEntry>): String {
        val templates = skills.flatMap { it.templates }
        return buildString {
            append("{\"templates\":[")
            templates.forEachIndexed { index, template ->
                if (index > 0) append(',')
                append("{")
                append("\"id\":\"").append(template.id.jsonEscape()).append("\",")
                append("\"skill\":\"").append(template.skill.jsonEscape()).append("\",")
                append("\"name\":\"").append(template.name.jsonEscape()).append("\",")
                append("\"template_uri\":\"").append(template.uri.jsonEscape()).append("\",")
                append("\"fields\":[")
                template.fields.forEachIndexed { fieldIndex, field ->
                    if (fieldIndex > 0) append(',')
                    append("\"").append(field.jsonEscape()).append("\"")
                }
                append("]")
                append("}")
            }
            append("]}")
        }
    }

    private fun buildSkillIndex(skills: List<SkillEntry>): String = buildString {
        append("{\"skills\":[")
        skills.forEachIndexed { index, skill ->
            if (index > 0) append(',')
            append("{\"id\":\"").append(skill.name.jsonEscape())
                .append("\",\"uri\":\"skill://").append(skill.name.jsonEscape())
                .append("/skill.md\",\"template_ids\":[")
            skill.templates.forEachIndexed { templateIndex, template ->
                if (templateIndex > 0) append(',')
                append('\"').append(template.id.jsonEscape()).append('\"')
            }
            append("]}")
        }
        append("]}")
    }

    private fun extractTemplateFields(text: String): List<String> {
        val token = Regex("\\{\\{\\s*([A-Za-z0-9_.-]+)\\s*\\}\\}")
        return token.findAll(text)
            .map { it.groupValues[1] }
            .filterNot { it.endsWith("_url") }
            .distinct()
            .sorted()
            .toList()
    }

    private fun readSkillText(entry: SkillEntry): String {
        val file = entry.skillFile
        if (file != null && file.exists()) {
            return runCatching { file.readText(Charsets.UTF_8) }
                .getOrElse { e ->
                    Log.e(TAG, "failed to read ${file.absolutePath}", e)
                    BaseEventLog.add("Skill file read failed: ${entry.name} error=${e.message}")
                    "# ${entry.name} skill\n(skill.md read failed)"
                }
        }
        val assetPath = entry.skillAssetPath
        return if (assetPath != null) {
            readAssetText(assetPath, "# ${entry.name} skill\n(skill.md read failed)")
        } else {
            "# ${entry.name} skill\n(skill.md missing)"
        }
    }

    private fun readTemplateText(template: TemplateEntry): String {
        val file = template.file
        if (file != null && file.exists()) {
            return runCatching { file.readText(Charsets.UTF_8) }
                .getOrElse { e ->
                    Log.e(TAG, "failed to read ${file.absolutePath}", e)
                    BaseEventLog.add("Template file read failed: ${template.id} error=${e.message}")
                    ""
                }
        }
        return template.assetPath?.let { readAssetText(it, "") }.orEmpty()
    }

    private fun readAssetText(path: String, fallback: String): String {
        return try {
            assets.open(path).bufferedReader().use { it.readText() }
        } catch (e: Exception) {
            Log.e(TAG, "failed to read $path", e)
            BaseEventLog.add("Asset read failed: $path error=${e.message}")
            fallback
        }
    }

    private fun userSkillsRoot(): File =
        File(filesDir, USER_SKILLS_DIR).also { it.mkdirs() }

    private fun userSkillDir(skillName: String): File =
        File(userSkillsRoot(), skillName)

    private fun userTemplateDir(skillName: String): File =
        File(userSkillDir(skillName), "templates")

    private fun validateUserSkillDeleteTarget(targetDir: File): String? {
        val root = runCatching { userSkillsRoot().canonicalFile }.getOrElse { e ->
            return "cannot resolve user skills root: ${e.message}"
        }
        val target = runCatching { targetDir.canonicalFile }.getOrElse { e ->
            return "cannot resolve skill directory: ${e.message}"
        }
        val rootPath = root.path.trimEnd(File.separatorChar)
        val targetPath = target.path
        return when {
            targetPath == rootPath -> "refusing to delete the user skills root"
            !targetPath.startsWith(rootPath + File.separator) -> "refusing to delete outside the user skills root"
            else -> null
        }
    }

    private fun sanitizeSkillName(raw: String): String =
        raw.trim()
            .lowercase()
            .replace(Regex("[^a-z0-9_-]+"), "_")
            .trim('_', '-')
            .take(48)

    private fun sanitizeTemplateName(raw: String): String =
        sanitizeSkillName(raw)

    private fun listUserTemplateNames(skillName: String): List<String> =
        userTemplateDir(skillName).listFiles { file -> file.isFile && file.extension.equals("html", ignoreCase = true) }
            .orEmpty()
            .map { sanitizeTemplateName(it.nameWithoutExtension) }
            .filter { it.isNotBlank() }
            .distinct()
            .sorted()

    private fun listUserTemplateEntries(skillName: String): List<TemplateEntry> =
        userTemplateDir(skillName).listFiles { file -> file.isFile && file.extension.equals("html", ignoreCase = true) }
            .orEmpty()
            .mapNotNull { file ->
                val templateName = sanitizeTemplateName(file.nameWithoutExtension)
                if (templateName.isBlank()) return@mapNotNull null
                val html = runCatching { file.readText(Charsets.UTF_8) }.getOrDefault("")
                userTemplateEntry(skillName, templateName, file, html)
            }
            .distinctBy { it.id }
            .sortedBy { it.id }

    private fun userTemplateEntry(skillName: String, templateName: String, file: File, html: String): TemplateEntry =
        TemplateEntry(
            id = "$skillName/$templateName",
            skill = skillName,
            name = templateName,
            uri = "skill://$skillName/templates/$templateName.html",
            file = file,
            fields = extractTemplateFields(html),
        )

    private fun parseSkillCardTemplates(element: JsonElement?): List<UserCardTemplate> {
        val array = element as? JsonArray ?: return emptyList()
        val parsed = array.mapIndexed { index, item ->
            val obj = item as? JsonObject
                ?: throw IllegalArgumentException("card_templates[$index] must be an object")
            val templateName = sanitizeTemplateName(obj["template_name"]?.jsonPrimitive?.contentOrNull.orEmpty())
            if (templateName.isBlank()) {
                throw IllegalArgumentException("card_templates[$index].template_name must contain ASCII letters, numbers, underscore, or dash")
            }
            val html = obj["html"]?.jsonPrimitive?.contentOrNull.orEmpty().trim()
            val validation = validateCardTemplateHtml(html)
            if (validation != null) throw IllegalArgumentException("card_templates[$index] invalid: $validation")
            UserCardTemplate(
                name = templateName,
                html = html,
                fields = extractTemplateFields(html),
            )
        }
        val duplicate = parsed.groupBy { it.name }.entries.firstOrNull { it.value.size > 1 }?.key
        if (duplicate != null) {
            throw IllegalArgumentException("card_templates contains duplicate template_name '$duplicate'")
        }
        return parsed
    }

    private fun validateCardTemplateHtml(html: String): String? {
        val lower = html.lowercase()
        val unsafeCssColor = Regex(
            """(?:^|[;{]\s*)(color|fill|stroke)\s*:\s*([^;}]+)""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.MULTILINE),
        ).findAll(html).firstOrNull { match ->
            val value = match.groupValues[2].trim().lowercase()
            "var(--phoneai-" !in value &&
                value !in setOf("currentcolor", "inherit", "transparent", "none")
        }
        val htmlWithoutMulticolorSvg = Regex(
            """<svg\b(?=[^>]*\bdata-phoneai-multicolor\b)[^>]*>.*?</svg>""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
        ).replace(html, "")
        val unsafeSvgColor = Regex(
            """\s(fill|stroke)\s*=\s*["']([^"']+)["']""",
            RegexOption.IGNORE_CASE,
        ).findAll(htmlWithoutMulticolorSvg).firstOrNull { match ->
            val value = match.groupValues[2].trim().lowercase()
            value !in setOf("currentcolor", "inherit", "transparent", "none") &&
                !value.startsWith("var(--phoneai-")
        }
        return when {
            html.length < MIN_CARD_TEMPLATE_CHARS -> "card template html is too short"
            "<script" in lower -> "card template html must not contain script"
            "<html" in lower || "<body" in lower || "<!doctype" in lower -> "card template must be an HTML snippet, not a full document"
            Regex("""\s(src|href)\s*=\s*["']https?://""", RegexOption.IGNORE_CASE).containsMatchIn(html) -> "card template must not load external resources"
            "phoneai-card" !in html -> "card template root must include the phoneai-card class"
            !Regex("""background(?:-color)?\s*:\s*transparent""", RegexOption.IGNORE_CASE).containsMatchIn(html) -> "card template root must keep a transparent background"
            "--phoneai-font-family" !in lower -> "card template must use var(--phoneai-font-family) so typography follows the host"
            "border-radius" !in lower -> "card template must use Material Design card shape"
            unsafeCssColor != null -> "card template must not hard-code text or icon ${unsafeCssColor.groupValues[1]}; use a --phoneai-* theme variable or currentColor"
            unsafeSvgColor != null -> "card template must not hard-code SVG ${unsafeSvgColor.groupValues[1]}; use currentColor or mark a truly multicolor SVG with data-phoneai-multicolor"
            else -> null
        }
    }

    private fun skillTemplateEditResult(action: String, template: TemplateEntry): String =
        buildJsonObject {
            put("success", true)
            put("action", action)
            put("skill_name", template.skill)
            put("template_name", template.name)
            put("template_id", template.id)
            put("template_uri", template.uri)
            put("templates_changed", true)
            putJsonArray("fields") {
                template.fields.forEach { add(it) }
            }
            put("next_step", "Template registry changed. Refresh template infos before using show_template_card with ${template.id}.")
        }.toString()

    private fun isBuiltInSkill(name: String): Boolean =
        assets.list("skills").orEmpty().any { it == name }

    private fun isBuiltInSkill(name: String, builtInSkills: List<SkillEntry>): Boolean =
        builtInSkills.any { it.name == name }

    private fun skillCreatorError(message: String): String =
        buildJsonObject {
            put("success", false)
            put("error", message)
        }.toString()

    private data class SkillEntry(
        val name: String,
        val skillAssetPath: String? = null,
        val skillFile: File? = null,
        val templates: List<TemplateEntry>,
    )

    private data class TemplateEntry(
        val id: String,
        val skill: String,
        val name: String,
        val uri: String,
        val assetPath: String? = null,
        val file: File? = null,
        val fields: List<String>,
    )

    private data class UserCardTemplate(
        val name: String,
        val html: String,
        val fields: List<String>,
    )

    override fun onDestroy() {
        Log.i(TAG, "onDestroy: stopping MCP engine")
        BaseEventLog.add("MCP service destroyed; stopping engine")
        engine?.stop(500, 1000)
        engine = null
        super.onDestroy()
    }

    private fun startForegroundCompat() {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "MCP Bridge", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val notif: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Epi AI Assistant")
            .setContentText("MCP bridge running")
            .setSmallIcon(android.R.drawable.ic_menu_info_details)
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIF_ID, notif)
        }
    }

    companion object {
        const val ACTION_RELOAD_RESOURCES = "com.phoneai.base.mcp.action.RELOAD_RESOURCES"
        const val PORT = 8765
        private const val TAG = "BaseMCP"
        private const val CHANNEL_ID = "phoneai_mcp"
        private const val NOTIF_ID = 1
        private const val USER_SKILLS_DIR = "user_skills"
        private const val MIN_SKILL_MD_CHARS = 180
        private const val MIN_CARD_TEMPLATE_CHARS = 120
    }
}

private fun String.jsonEscape(): String =
    buildString {
        for (ch in this@jsonEscape) {
            when (ch) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> append(ch)
            }
        }
    }

private fun String.singleLinePreview(maxLength: Int = 900): String {
    val compact = replace("\r", " ").replace("\n", " ").replace(Regex("\\s+"), " ").trim()
    return if (compact.length <= maxLength) compact else compact.take(maxLength) + "..."
}
