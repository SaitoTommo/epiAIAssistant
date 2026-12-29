package com.phoneai.convo

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Html
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.livedata.observeAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import com.phoneai.convo.ui.decodeBitmapRespectingExif
import com.phoneai.convo.ui.rememberAttachmentBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.material3.LocalContentColor
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.phoneai.convo.BuildConfig
import com.phoneai.convo.agent.Agent
import com.phoneai.convo.agent.ChatItem
import com.phoneai.convo.agent.SharedAgent
import com.phoneai.convo.ui.ShortTermMemoryToolCard
import com.phoneai.base.BaseEventLog
import com.phoneai.base.skills.AlarmSkill
import com.phoneai.convo.assist.AppLaunchBridge
import com.phoneai.convo.assist.FloatingBallController
import com.phoneai.convo.assist.ForegroundAppTracker
import com.phoneai.convo.assist.PhoneAiVoiceInteractionService
import com.phoneai.convo.store.MemoryEntry
import com.phoneai.convo.store.MemoryStore
import com.phoneai.convo.store.ConversationStore
import com.phoneai.convo.store.EmbeddingLatencyTrace
import com.phoneai.convo.store.ShortTermMemoryStore
import com.phoneai.convo.store.ShortTermMemoryIndexWorker
import com.phoneai.convo.scheduler.AgentTaskDeletionImpact
import com.phoneai.convo.scheduler.AgentTaskManager
import com.phoneai.convo.scheduler.AgentTaskStore
import com.phoneai.convo.llm.AppSettings
import com.phoneai.convo.llm.LlmClient
import com.phoneai.convo.mcp.BaseMcpSupport
import com.phoneai.convo.mcp.McpBridge
import com.phoneai.convo.mcp.McpOAuthConfig
import com.phoneai.convo.mcp.McpOAuthCoordinator
import com.phoneai.convo.mcp.McpServerConfig
import com.phoneai.convo.mcp.McpServerInfo
import com.phoneai.convo.ui.ChatComposerBar
import com.phoneai.convo.ui.ChatDrawerContent
import com.phoneai.convo.ui.ChatEmptyState
import com.phoneai.convo.ui.ChatSelectionBottomBar
import com.phoneai.convo.ui.ChatTopBar
import com.phoneai.convo.ui.GenerationLoadingCard
import com.phoneai.convo.ui.MarkdownMessageText
import com.phoneai.convo.ui.ExportManager
import com.phoneai.convo.ui.ExportTrace
import com.phoneai.convo.ui.exportApplicationLog
import com.phoneai.convo.ui.DEFAULT_DARK_CARD_PALETTE
import com.phoneai.convo.ui.DEFAULT_LIGHT_CARD_PALETTE
import com.phoneai.convo.ui.buildCardDocument
import com.phoneai.convo.ui.buildConversationShareDocument
import com.phoneai.convo.ui.resolveAdaptiveCardPalettes
import com.phoneai.convo.ui.toCardThemePalette
import com.phoneai.convo.ui.saveCardBitmap
import com.phoneai.convo.ui.saveCardHtml
import com.phoneai.convo.ui.shareCardBitmap
import com.phoneai.convo.ui.renderFullCardBitmap
import com.phoneai.convo.ui.renderFullConversationBitmap
import com.phoneai.convo.ui.shareConversationSnapshot
import com.phoneai.convo.ui.PhoneAiTheme
import com.phoneai.convo.ui.AppLocale
import com.phoneai.convo.ui.LocalIsChinese
import com.phoneai.convo.ui.tr
import com.phoneai.convo.ui.settings.TaskSettingsPage
import com.phoneai.convo.ui.settings.BaseMcpResourceManagerDialog
import com.phoneai.convo.ui.settings.AttachmentManagerDialog
import com.phoneai.convo.voice.TtsPlaybackController
import com.phoneai.convo.voice.VoiceMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.io.File
import kotlin.math.ceil

private const val TAG = "PhoneAI-Convo"

class MainActivity : ComponentActivity() {

    private lateinit var settings: AppSettings
    private var baseMcpReturnToken by mutableStateOf(0)
    private var requestedConversationId by mutableStateOf<String?>(null)
    private var requestedConversationToken by mutableStateOf(0)
    private var requestedRuntimePermissions by mutableStateOf<List<String>>(emptyList())
    private var requestedRuntimePermissionToken by mutableStateOf(0)
    private var overlayPermissionToken by mutableStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Log.i(TAG, "MainActivity.onCreate taskId=$taskId isTaskRoot=$isTaskRoot intent=${intent.toMainLog()}")
        settings = AppSettings(this)
        com.phoneai.convo.accumulation.DailyDistillScheduler.rescheduleFromSettings(this)
        val tasksBeforeRecovery = AgentTaskStore.list(this).size
        AgentTaskManager.rescheduleAll(this)
        val removedOrphanTasks = tasksBeforeRecovery - AgentTaskStore.list(this).size
        if (removedOrphanTasks > 0) {
            Toast.makeText(
                this,
                AppLocale.tr(
                    this,
                    "关联会话或消息已不存在，已取消 $removedOrphanTasks 个定时任务",
                    "The linked conversation or message no longer exists; cancelled $removedOrphanTasks scheduled tasks",
                ),
                Toast.LENGTH_LONG,
            ).show()
        }
        if (handleShortcutIntent(intent)) return
        handleBaseMcpReturnIntent(intent)
        McpOAuthCoordinator.handleRedirect(this, intent.data ?: Uri.EMPTY)
        handleRuntimePermissionIntent(intent)
        requestedConversationId = intent.getStringExtra(EXTRA_CONVERSATION_ID)
        val assistContext = intent.getStringExtra(EXTRA_ASSIST_CONTEXT)
        val shouldPickImage = intent.getBooleanExtra(EXTRA_PICK_IMAGE, false)
        val shouldPickFile = intent.getBooleanExtra(EXTRA_PICK_FILE, false)
        val shouldCaptureCamera = intent.getBooleanExtra(EXTRA_CAPTURE_CAMERA, false)
        enableEdgeToEdge()
        setContent {
            PhoneAiTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background,
                ) {
                    ChatScreen(
                        settings,
                        assistContext,
                        shouldPickImage,
                        shouldPickFile,
                        shouldCaptureCamera,
                        baseMcpReturnToken,
                        requestedConversationId,
                        requestedConversationToken,
                        requestedRuntimePermissions,
                        requestedRuntimePermissionToken,
                        overlayPermissionToken,
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        Log.i(TAG, "MainActivity.onNewIntent taskId=$taskId intent=${intent.toMainLog()}")
        setIntent(intent)
        handleShortcutIntent(intent)
        handleBaseMcpReturnIntent(intent)
        McpOAuthCoordinator.handleRedirect(this, intent.data ?: Uri.EMPTY)
        handleRuntimePermissionIntent(intent)
        intent.getStringExtra(EXTRA_CONVERSATION_ID)?.let {
            requestedConversationId = it
            requestedConversationToken++
        }
    }

    override fun onResume() {
        super.onResume()
        AppLaunchBridge.attach(this)
        overlayPermissionToken++
        Log.i(TAG, "MainActivity.onResume taskId=$taskId")
    }

    override fun onPause() {
        Log.i(TAG, "MainActivity.onPause taskId=$taskId")
        AppLaunchBridge.detach(this)
        super.onPause()
    }

    private fun handleShortcutIntent(intent: Intent?): Boolean {
        if (intent?.action != ACTION_OPEN_FLOATING) return false
        Log.i(TAG, "handleShortcutIntent taskId=$taskId ready=${PhoneAiVoiceInteractionService.isReady()} intent=${intent.toMainLog()}")
        if (PhoneAiVoiceInteractionService.isReady()) {
            val restoreScheduled = ForegroundAppTracker.restorePreviousAppThenShowAssist(
                context = this,
                reason = "main-activity-shortcut",
                source = "main_activity_shortcut_restore_wait",
            )
            if (!restoreScheduled) {
                PhoneAiVoiceInteractionService.showFloatingSession(
                    source = "main_activity_shortcut_after_return",
                    delayMillis = SHORTCUT_FALLBACK_SHOW_DELAY_MS,
                )
            }
            moveTaskToBack(true)
            Log.i(
                TAG,
                "handleShortcutIntent restoreScheduled=$restoreScheduled " +
                    "moveTaskToBack requested taskId=$taskId",
            )
            return true
        }
        Toast.makeText(
            this,
            AppLocale.tr(
                this,
                "请先把 Epi AI Assistant 设为默认数字助理，然后再使用悬浮窗快捷方式",
                "Set Epi AI Assistant as the default digital assistant before using the floating shortcut",
            ),
            Toast.LENGTH_LONG,
        ).show()
        try {
            startActivity(Intent(Settings.ACTION_VOICE_INPUT_SETTINGS))
        } catch (_: Exception) {
            startActivity(Intent(Settings.ACTION_SETTINGS))
        }
        finish()
        return true
    }

    private fun handleBaseMcpReturnIntent(intent: Intent?) {
        if (intent?.action != BaseMcpSupport.ACTION_BASE_MCP_RETURNED) return
        BaseMcpSupport.markForegroundWakeReturned()
        baseMcpReturnToken++
        Log.i(TAG, "handleBaseMcpReturnIntent token=$baseMcpReturnToken intent=${intent.toMainLog()}")
    }

    private fun handleRuntimePermissionIntent(intent: Intent?) {
        if (intent?.action != ACTION_REQUEST_RUNTIME_PERMISSIONS) return
        requestedRuntimePermissions = intent.getStringArrayExtra(EXTRA_RUNTIME_PERMISSIONS)
            ?.filter { it.isNotBlank() }
            .orEmpty()
        requestedRuntimePermissionToken++
        Log.i(TAG, "handleRuntimePermissionIntent token=$requestedRuntimePermissionToken permissions=$requestedRuntimePermissions")
    }

    private fun Intent?.toMainLog(): String {
        if (this == null) return "null"
        return "action=$action component=$component package=${getPackage()} flags=0x${flags.toString(16)} " +
            "categories=$categories data=$data extras=${extras?.keySet()}"
    }

    companion object {
        const val ACTION_OPEN_FLOATING = "com.phoneai.convo.action.OPEN_FLOATING"
        const val EXTRA_ASSIST_CONTEXT = "com.phoneai.convo.extra.ASSIST_CONTEXT"
        const val EXTRA_CONVERSATION_ID = "com.phoneai.convo.extra.CONVERSATION_ID"
        const val EXTRA_PICK_IMAGE = "com.phoneai.convo.extra.PICK_IMAGE"
        const val EXTRA_PICK_FILE = "com.phoneai.convo.extra.PICK_FILE"
        const val EXTRA_CAPTURE_CAMERA = "com.phoneai.convo.extra.CAPTURE_CAMERA"
        const val ACTION_REQUEST_RUNTIME_PERMISSIONS = "com.phoneai.convo.action.REQUEST_RUNTIME_PERMISSIONS"
        const val EXTRA_RUNTIME_PERMISSIONS = "com.phoneai.convo.extra.RUNTIME_PERMISSIONS"
        private const val SHORTCUT_FALLBACK_SHOW_DELAY_MS = 450L
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChatScreen(
    settings: AppSettings,
    initialAssistContext: String?,
    shouldPickImage: Boolean = false,
    shouldPickFile: Boolean = false,
    shouldCaptureCamera: Boolean = false,
    baseMcpReturnToken: Int = 0,
    requestedConversationId: String? = null,
    requestedConversationToken: Int = 0,
    requestedRuntimePermissions: List<String> = emptyList(),
    requestedRuntimePermissionToken: Int = 0,
    overlayPermissionToken: Int = 0,
) {
    val context = LocalContext.current
    val isChinese = LocalIsChinese.current
    fun l(zh: String, en: String): String = if (isChinese) zh else en
    val darkTheme = isSystemInDarkTheme()
    val conversationShareBackground = MaterialTheme.colorScheme.surface.toArgb()
    val conversationSharePalette = MaterialTheme.colorScheme.toCardThemePalette()
    val scope = rememberCoroutineScope()
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    var bridge by remember { mutableStateOf<McpBridge?>(SharedAgent.bridge) }
    var agent by remember { mutableStateOf<Agent?>(SharedAgent.agent) }
    var status by remember { mutableStateOf(if (isChinese) "未连接基础服务" else "Base service not connected") }
    var input by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    var voiceMode by remember { mutableStateOf(VoiceMode.Text) }
    val attachmentDrafts = remember { mutableStateMapOf<String, List<ChatItem.Attachment>>() }
    val pendingAttachments = attachmentDrafts[SharedAgent.currentId].orEmpty()
    var importingAttachments by remember { mutableStateOf(0) }
    var imagePickerConversationId by remember { mutableStateOf<String?>(null) }
    var filePickerConversationId by remember { mutableStateOf<String?>(null) }
    var cameraConversationId by remember { mutableStateOf<String?>(null) }
    var pendingCameraFile by remember { mutableStateOf<File?>(null) }
    var pendingMessageDeleteIndex by remember { mutableStateOf<Int?>(null) }
    var pendingTruncateRetryIndex by remember { mutableStateOf<Int?>(null) }
    var pendingConversationDelete by remember { mutableStateOf<ConversationStore.ConvMeta?>(null) }
    var pendingDeletionImpact by remember { mutableStateOf<AgentTaskDeletionImpact?>(null) }
    data class PendingPrompt(val conversationId: String, val text: String, val attachments: List<ChatItem.Attachment>)
    val queuedPrompts = remember { mutableStateListOf<PendingPrompt>() }
    val items = SharedAgent.items // shared across main app + floating panel
    val interruptedRetryIndex = SharedAgent.interruptedGenerationRetryIndex
    val messageListState = rememberLazyListState()
    val selectedMessageIndices = remember { mutableStateListOf<Int>() }
    val selectionMode = selectedMessageIndices.isNotEmpty()
    val selectedCardIds = selectedMessageIndices.mapNotNull { index ->
        (items.getOrNull(index) as? ChatItem.Card)?.id
    }.toSet()
    val conversationSharing = ExportManager.isActive("conversation-share")
    val conversationSaving = ExportManager.isActive("conversation-save-image")

    fun exportSelectedConversation(
        operation: String,
        key: String,
        failurePrefix: String,
        action: suspend (Context, Bitmap, String) -> Unit,
    ) {
        val traceId = ExportTrace.begin(operation)
        val selectedIndices = selectedMessageIndices.sorted()
        val chosen = selectedIndices.mapNotNull(items::getOrNull)
        ExportTrace.log(
            traceId,
            "UI CLICK",
            "selectedIndices=$selectedIndices chosen=${chosen.size} types=${chosen.groupingBy { it::class.java.simpleName }.eachCount()} darkTheme=$darkTheme",
        )
        ExportManager.launch(context, key, failurePrefix, traceId) { appContext ->
            val document = buildConversationShareDocument(chosen, darkTheme, palette = conversationSharePalette)
            ExportTrace.log(traceId, "CONVERSATION HTML READY", "chars=${document.length}")
            val bitmap = renderFullConversationBitmap(
                context = appContext,
                document = document,
                widthPx = 1080,
                backgroundColor = conversationShareBackground,
                traceId = traceId,
            )
            action(appContext, bitmap, traceId)
        }
    }

    fun selectCard(card: ChatItem.Card, toggle: Boolean) {
        val index = items.indexOfFirst { it is ChatItem.Card && it.id == card.id }
        if (index < 0) return
        if (toggle && index in selectedMessageIndices) selectedMessageIndices.remove(index)
        else if (index !in selectedMessageIndices) selectedMessageIndices.add(index)
    }

    val tts = remember {
        TtsPlaybackController(
            context = context,
            onMode = { voiceMode = it },
            onComplete = {},
        )
    }

    DisposableEffect(Unit) {
        onDispose { tts.shutdown() }
    }

    val runtimePermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        Log.i(TAG, "ChatScreen.runtimePermissions result=$result")
        val denied = result.filterValues { !it }.keys
        if (denied.isNotEmpty()) {
            val deniedLabels = denied.joinToString { runtimePermissionLabel(context, it) }
            items.add(ChatItem.Err(AppLocale.tr(context, "权限未全部授予：$deniedLabels", "Not all permissions granted: $deniedLabels"), nowTs()))
        }
    }

    fun requestMissingRuntimePermissions(permissions: List<String>, reason: String) {
        val missing = permissions
            .filter { ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED }
            .distinct()
        Log.i(TAG, "ChatScreen.requestMissingRuntimePermissions reason=$reason missing=$missing")
        if (missing.isNotEmpty()) {
            runtimePermissionLauncher.launch(missing.toTypedArray())
        }
    }

    LaunchedEffect(Unit) {
        requestMissingRuntimePermissions(defaultStartupRuntimePermissions(), "startup")
    }

    LaunchedEffect(requestedRuntimePermissionToken, requestedRuntimePermissions) {
        if (requestedRuntimePermissionToken > 0 && requestedRuntimePermissions.isNotEmpty()) {
            requestMissingRuntimePermissions(requestedRuntimePermissions, "tool-request")
        }
    }

    LaunchedEffect(initialAssistContext) {
        initialAssistContext?.let {
            if (items.isEmpty()) {
                items.add(ChatItem.Tool(it, ts = nowTs()))
            }
        }
    }

    fun resetVisibleGenerationState() {
        busy = false
        voiceMode = VoiceMode.Text
        tts.stop()
    }

    fun startNewConversation() {
        SharedAgent.saveIfConnected(context)
        resetVisibleGenerationState()
        scope.launch {
            busy = true
            SharedAgent.startNew()
            agent = null
            bridge = SharedAgent.bridge
            status = if (bridge != null) {
                l("新对话已创建，发送消息时连接 LLM", "New conversation created; LLM connects when you send a message")
            } else {
                l("未连接基础服务", "Base service not connected")
            }
            busy = false
        }
        scope.launch { drawerState.close() }
    }

    fun connect() {
        Log.i(TAG, "ChatScreen.connect: starting — model=${settings.model} baseUrl=${settings.baseUrl}")
        scope.launch {
            busy = true
            status = l("连接中…", "Connecting…")
            var pendingBridge: McpBridge? = null
            try {
                Log.i(TAG, "ChatScreen.connect: step 1 — McpBridge()")
                val b = McpBridge(settings.mcpServers, context)
                pendingBridge = b
                BaseMcpSupport.connectWithWake(context, b) { status = it }
                bridge = b
                Log.i(TAG, "ChatScreen.connect: step 2 — LlmClient.checkAvailable()")
                status = l("检查 LLM 服务中…", "Checking LLM service…")
                val llm = LlmClient.fromSettings(context)
                llm.checkAvailable()
                Log.i(TAG, "ChatScreen.connect: step 3 — Agent.init()")
                status = l("发现技能中…", "Discovering skills…")
                val a = SharedAgent.configure(
                    context,
                    b,
                    llm,
                    settings.maxToolIterations,
                    onProgress = { status = it },
                )
                agent = a
                status = l("就绪 | ${settings.model} | ${formatBuildTime()}", "Ready | ${settings.model} | ${formatBuildTime()}")
                Log.i(TAG, "ChatScreen.connect: ✓ READY — model=${settings.model}")
            } catch (e: Exception) {
                Log.e(TAG, "ChatScreen.connect: FAILED — ${e.message}", e)
                withContext(Dispatchers.IO) { pendingBridge?.close() }
                bridge = null
                agent = null
                status = BaseMcpSupport.explainError(e, "连接")
            }
            busy = false
        }
    }

    fun ensureCurrentAgentReady() {
        if (SharedAgent.bridge == null) {
            agent = null
            status = l("未连接基础服务", "Base service not connected")
            return
        }
        scope.launch {
            busy = true
            agent = null
            status = l("正在重新连接 LLM 服务…", "Reconnecting to LLM service…")
            try {
                SharedAgent.reconnectLlmForRequest { status = it }
                agent = SharedAgent.ensureAgent(context, onProgress = { status = it })
                bridge = SharedAgent.bridge
                agent?.refreshTools { status = it }
                status = l("就绪 | ${settings.model} | ${formatBuildTime()}", "Ready | ${settings.model} | ${formatBuildTime()}")
            } catch (e: Exception) {
                Log.e(TAG, "ChatScreen.ensureCurrentAgentReady: FAILED — ${e.message}", e)
                status = BaseMcpSupport.explainError(e, "初始化当前对话")
            }
            busy = false
        }
    }

    LaunchedEffect(requestedConversationToken, requestedConversationId) {
        val targetId = requestedConversationId?.takeIf { it.isNotBlank() } ?: return@LaunchedEffect
        SharedAgent.switchTo(context, targetId)
        bridge = SharedAgent.bridge
        agent = null
        ensureCurrentAgentReady()
    }

    // Auto-connect on startup; when Base returns after foreground MCP bootstrap,
    // this token changes and triggers another connection attempt.
    LaunchedEffect(baseMcpReturnToken) {
        val sharedBridge = SharedAgent.bridge
        if (sharedBridge != null) {
            Log.i(TAG, "ChatScreen: shared runtime found — rechecking LLM before ready")
            bridge = sharedBridge
            ensureCurrentAgentReady()
        } else {
            connect()
        }
    }

    fun runUserText(prompt: PendingPrompt) {
        val attachments = prompt.attachments
        val effectiveText = prompt.text.ifBlank { if (attachments.isNotEmpty()) "请阅读这些附件" else "" }
        if (effectiveText.isBlank()) return
        Log.i(TAG, "ChatScreen.runUserText: conv=${prompt.conversationId} attachments=${attachments.size}")
        val cid = prompt.conversationId
        val gen = SharedAgent.beginGeneration(cid)
        if (attachments.isNotEmpty()) {
            attachments.forEach { SharedAgent.routeItem(it, gen, cid, context) }
            if (cid == SharedAgent.currentId) SharedAgent.saveIfConnected(context)
        }
        SharedAgent.launchGeneration(
            context,
            cid,
            gen,
            phase = "请求",
            onProgress = { if (cid == SharedAgent.currentId) status = it },
        ) { activeAgent, guarded ->
            if (attachments.isNotEmpty()) {
                activeAgent.runWithAttachments(effectiveText, attachments, guarded)
            } else {
                activeAgent.run(effectiveText, guarded)
            }
        }
    }

    // Built-in ASR is intentionally disconnected. See ASR_RESTORE.md before re-enabling it.

    fun send() {
        val text = input
        if (importingAttachments > 0) return
        val cid = SharedAgent.currentId
        val attachments = attachmentDrafts[cid].orEmpty().toList()
        if (text.isBlank() && attachments.isEmpty()) return
        val prompt = PendingPrompt(cid, text, attachments)
        attachmentDrafts.remove(cid)
        Log.i(TAG, "ChatScreen.send: text='${text.take(80)}'")
        input = ""
        if (busy || SharedAgent.isGenerating(cid)) {
            queuedPrompts.add(prompt)
            status = l("消息已排队，当前对话就绪后发送…", "Message queued; it will be sent once this conversation is ready…")
        } else {
            runUserText(prompt)
        }
    }

    LaunchedEffect(busy, queuedPrompts.toList(), SharedAgent.generatingConvIds.toList()) {
        if (!busy) {
            val readyIndex = queuedPrompts.indexOfFirst { !SharedAgent.isGenerating(it.conversationId) }
            if (readyIndex >= 0) runUserText(queuedPrompts.removeAt(readyIndex))
        }
    }

    // Import originals locally. The LLM receives metadata and uses ReadAttachment on demand.
    // Keep each picker result bound to the conversation that opened it.
    fun reportAttachmentFailure(cid: String, message: String) {
        if (cid == SharedAgent.currentId) items.add(ChatItem.Err(message, nowTs()))
        else Toast.makeText(context, message, Toast.LENGTH_LONG).show()
    }

    fun importAttachments(cid: String, uris: List<Uri>, source: String) {
        if (uris.isEmpty()) return
        importingAttachments++
        scope.launch {
            try {
                for (uri in uris) {
                    try {
                        val attachment = withContext(Dispatchers.IO) {
                            val imported = ConversationStore.importAttachment(context, cid, uri, source, nowTs())
                            if (imported.mimeType.startsWith("image/")) {
                                imported.copy(content = uriToBase64Jpeg(context, uri).orEmpty())
                            } else imported
                        }
                        attachmentDrafts[cid] = attachmentDrafts[cid].orEmpty() + attachment
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (e: Exception) {
                        Log.e(TAG, "Attachment import failed: $uri", e)
                        reportAttachmentFailure(cid, AppLocale.tr(context, "附件处理失败：${e.message}", "Failed to process attachment: ${e.message}"))
                    }
                }
            } finally {
                importingAttachments--
            }
        }
    }

    val imagePickerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia()
    ) { uris ->
        val cid = imagePickerConversationId
        imagePickerConversationId = null
        if (cid != null) importAttachments(cid, uris, "picker")
    }

    val filePickerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        val cid = filePickerConversationId
        filePickerConversationId = null
        if (cid != null) importAttachments(cid, uris, "upload")
    }

    val cameraLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.TakePicture()
    ) { captured ->
        val photoFile = pendingCameraFile
        val cid = cameraConversationId
        pendingCameraFile = null
        cameraConversationId = null
        if (captured && photoFile != null && photoFile.exists() && cid != null) {
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", photoFile)
            importAttachments(cid, listOf(uri), "camera")
        }
    }

    val launchImagePicker: () -> Unit = {
        imagePickerConversationId = SharedAgent.currentId
        imagePickerLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    }
    val launchFilePicker: () -> Unit = {
        filePickerConversationId = SharedAgent.currentId
        filePickerLauncher.launch(arrayOf("*/*"))
    }
    val launchCameraCapture: () -> Unit = {
        try {
            val (uri, file) = createCameraCaptureTarget(context)
            pendingCameraFile = file
            cameraConversationId = SharedAgent.currentId
            cameraLauncher.launch(uri)
        } catch (e: Exception) {
            Log.e(TAG, "ChatScreen.camera: launch failed — ${e.message}", e)
            items.add(ChatItem.Err(AppLocale.tr(context, "无法打开系统相机: ${e.message}", "Unable to open system camera: ${e.message}"), nowTs()))
        }
    }

    // Auto-launch image picker when opened from floating panel "+" button
    LaunchedEffect(shouldPickImage) {
        if (shouldPickImage) {
            snapshotFlow { busy }.first { !it }
            launchImagePicker()
        }
    }

    LaunchedEffect(shouldPickFile) {
        if (shouldPickFile) {
            snapshotFlow { busy }.first { !it }
            launchFilePicker()
        }
    }

    LaunchedEffect(shouldCaptureCamera) {
        if (shouldCaptureCamera) {
            snapshotFlow { busy }.first { !it }
            launchCameraCapture()
        }
    }

    /** Card button routing. slot: 0=top, 1=above_input, 2=inline. */
    fun handleCardAction(card: ChatItem.Card, spec: String, slot: Int) {
        val action = spec.substringBefore('?')
        Log.i(TAG, "ChatScreen.handleCardAction: action=$action spec=$spec slot=$slot")
        if (action == "dismiss") {
            Log.i(TAG, "ChatScreen.handleCardAction: dismiss card slot=$slot")
            SharedAgent.dismissVisibleCard(context, card)
        } else {
            val actionItem = ChatItem.CardAction(action, nowTs())
            items.add(actionItem)
            SharedAgent.markDirty(actionItem)
            SharedAgent.saveIfConnected(context)
            val cid = SharedAgent.currentId
            val gen = SharedAgent.beginGeneration(cid)
            SharedAgent.launchGeneration(context, cid, gen, phase = "卡片操作") { activeAgent, guarded ->
                activeAgent.continueWith("（用户在卡片上点击了按钮：$spec）", guarded)
            }
        }
    }

    val generationActive = SharedAgent.isGenerating
    val showGenerationLoading = busy || generationActive
    val generationStatus = if (generationActive) l("AI 正在生成...", "Generating...") else status

    LaunchedEffect(items.size, showGenerationLoading) {
        if (items.isNotEmpty() || showGenerationLoading) {
            withFrameNanos { }
            val lastIndex = messageListState.layoutInfo.totalItemsCount - 1
            if (lastIndex >= 0) {
                messageListState.animateScrollToItem(lastIndex)
            }
        }
    }

    // ── Conversation history drawer ────────────────────────────────
    val convList = remember { mutableStateListOf<ConversationStore.ConvMeta>() }
    val timerList = remember { mutableStateListOf<AlarmSkill.TimerEntry>() }
    var isLoadingConversations by remember { mutableStateOf(true) }

    LaunchedEffect(Unit) {
        try {
            val (loadedConvs, loadedTimers) = withContext(Dispatchers.IO) {
                ConversationStore.listConversations(context) to
                    AlarmSkill(context).listTimers().filter { it.enabled }
            }
            convList.clear()
            convList.addAll(loadedConvs)
            timerList.clear()
            timerList.addAll(loadedTimers)
        } finally {
            isLoadingConversations = false
        }
    }

    suspend fun refreshTimers() {
        val loaded = withContext(Dispatchers.IO) {
            AlarmSkill(context).listTimers().filter { it.enabled }
        }
        timerList.clear()
        timerList.addAll(loaded)
    }

    suspend fun refreshConversations() {
        val loaded = withContext(Dispatchers.IO) {
            ConversationStore.listConversations(context)
        }
        convList.clear()
        convList.addAll(loaded)
    }

    fun performDeleteConversation(c: ConversationStore.ConvMeta) {
        attachmentDrafts.remove(c.id)
        queuedPrompts.removeAll { it.conversationId == c.id }
        AgentTaskManager.deleteAllForConversation(context, c.id)
        SharedAgent.removeConversationSession(c.id)
        ConversationStore.deleteConversation(context, c.id)
        convList.removeAll { it.id == c.id }
        if (SharedAgent.currentId == c.id) {
            resetVisibleGenerationState()
            scope.launch {
                busy = true
                SharedAgent.startNew()
                agent = null
                bridge = SharedAgent.bridge
                busy = false
            }
        }
    }

    fun requestDeleteConversation(c: ConversationStore.ConvMeta) {
        val impact = AgentTaskManager.previewConversationDeletion(context, c.id)
        if (impact.totalCount > 0) {
            pendingConversationDelete = c
            pendingDeletionImpact = impact
        } else {
            performDeleteConversation(c)
        }
    }

    fun performDeleteMessageAt(index: Int) {
        val item = items.getOrNull(index) ?: return
        AgentTaskManager.deleteForItems(context, listOf(item))
        SharedAgent.removeVisibleItemAt(context, index)
        agent = SharedAgent.agent
        scope.launch { refreshConversations() }
    }

    fun deleteMessageAt(index: Int) {
        val item = items.getOrNull(index) ?: return
        val impact = AgentTaskManager.previewItemsDeletion(context, listOf(item))
        if (impact.totalCount > 0) {
            pendingMessageDeleteIndex = index
            pendingDeletionImpact = impact
        } else {
            performDeleteMessageAt(index)
        }
    }

    fun branchConversationAt(index: Int) {
        resetVisibleGenerationState()
        val branchId = SharedAgent.branchVisibleConversationAt(context, index) ?: return
        scope.launch { refreshConversations() }
        scope.launch {
            busy = true
            try {
                agent = null
                if (SharedAgent.bridge != null) {
                    SharedAgent.reconnectLlmForRequest { status = it }
                    agent = SharedAgent.ensureAgent(context, branchId)
                }
                bridge = SharedAgent.bridge
                status = if (agent != null) {
                    l("就绪 | ${settings.model} | ${formatBuildTime()}", "Ready | ${settings.model} | ${formatBuildTime()}")
                } else {
                    l("未连接基础服务", "Base service not connected")
                }
            } finally {
                busy = false
            }
        }
    }

    fun retryGenerationFrom(
        index: Int,
        truncateAtIndex: Boolean = true,
        taskDeletionConfirmed: Boolean = false,
        allowInterruptedRetry: Boolean = false,
    ) {
        if (truncateAtIndex && !allowInterruptedRetry && !taskDeletionConfirmed &&
            items.getOrNull(index).let { it !is ChatItem.Assistant && it !is ChatItem.Err }
        ) return
        resetVisibleGenerationState()
        val cid = SharedAgent.currentId
        if (truncateAtIndex) {
            val removed = items.drop(index)
            val impact = AgentTaskManager.previewItemsDeletion(context, removed)
            if (impact.totalCount > 0 && !taskDeletionConfirmed) {
                pendingTruncateRetryIndex = index
                pendingDeletionImpact = impact
                return
            }
            AgentTaskManager.deleteForItems(context, removed)
            if (!SharedAgent.truncateVisibleConversationBefore(context, index)) return
        } else {
            SharedAgent.rebuildVisibleAgentHistory()
        }
        val gen = SharedAgent.beginGeneration(cid)
        SharedAgent.launchGeneration(context, cid, gen, phase = "重新生成") { activeAgent, guarded ->
            activeAgent.regenerate(guarded)
        }
    }

    val drawerVisible by remember(drawerState) {
        derivedStateOf { drawerState.isOpen || drawerState.targetValue == DrawerValue.Open }
    }
    LaunchedEffect(drawerVisible) {
        if (drawerVisible) {
            isLoadingConversations = true
            try {
                val (loadedConvs, loadedTimers) = withContext(Dispatchers.IO) {
                    ConversationStore.listConversations(context) to
                        AlarmSkill(context).listTimers().filter { it.enabled }
                }
                convList.clear()
                convList.addAll(loadedConvs)
                timerList.clear()
                timerList.addAll(loadedTimers)
            } finally {
                isLoadingConversations = false
            }
        }
    }

    BackHandler(
        enabled = selectionMode || drawerState.isOpen || drawerState.targetValue == DrawerValue.Open,
    ) {
        if (selectionMode) {
            selectedMessageIndices.clear()
        } else {
            scope.launch { drawerState.close() }
        }
    }

    pendingDeletionImpact?.let { impact ->
        val deletingConversation = pendingConversationDelete
        val deletingMessageIndex = pendingMessageDeleteIndex
        val truncatingIndex = pendingTruncateRetryIndex
        AlertDialog(
            onDismissRequest = {
                pendingDeletionImpact = null
                pendingConversationDelete = null
                pendingMessageDeleteIndex = null
                pendingTruncateRetryIndex = null
            },
            title = {
                Text(
                    if (deletingConversation != null) tr("删除会话和定时任务？", "Delete conversation and scheduled tasks?")
                    else tr("删除内容和定时任务？", "Delete content and scheduled tasks?"),
                )
            },
            text = {
                val first = impact.tasks.firstOrNull()?.messageToSelf
                val body = if (deletingConversation != null) {
                    tr(
                        "该会话关联 ${impact.totalCount} 个定时任务记录，其中 ${impact.activeCount} 个仍处于活动状态。删除会话后，这些任务也会被取消并永久删除。",
                        "This conversation is linked to ${impact.totalCount} scheduled task records, of which ${impact.activeCount} are still active. Deleting the conversation will also cancel and permanently delete these tasks.",
                    )
                } else {
                    tr(
                        "这些内容关联 ${impact.totalCount} 个定时任务记录，其中 ${impact.activeCount} 个仍处于活动状态。继续操作会同时取消并永久删除这些任务。",
                        "This content is linked to ${impact.totalCount} scheduled task records, of which ${impact.activeCount} are still active. Continuing will also cancel and permanently delete these tasks.",
                    )
                }
                val latestTask = first?.let { tr("\n\n最近任务：$it", "\n\nLatest task: $it") }
                Text(body + latestTask.orEmpty())
            },
            confirmButton = {
                TextButton(onClick = {
                    val latest = when {
                        deletingConversation != null ->
                            AgentTaskManager.previewConversationDeletion(context, deletingConversation.id)
                        deletingMessageIndex != null ->
                            items.getOrNull(deletingMessageIndex)
                                ?.let { AgentTaskManager.previewItemsDeletion(context, listOf(it)) }
                                ?: AgentTaskDeletionImpact(emptyList())
                        truncatingIndex != null ->
                            AgentTaskManager.previewItemsDeletion(context, items.drop(truncatingIndex))
                        else -> AgentTaskDeletionImpact(emptyList())
                    }
                    if (latest.tasks.map { it.id }.toSet() != impact.tasks.map { it.id }.toSet()) {
                        pendingDeletionImpact = latest
                    } else {
                        when {
                            deletingConversation != null -> performDeleteConversation(deletingConversation)
                            deletingMessageIndex != null -> performDeleteMessageAt(deletingMessageIndex)
                            truncatingIndex != null ->
                                retryGenerationFrom(
                                    truncatingIndex,
                                    truncateAtIndex = true,
                                    taskDeletionConfirmed = true,
                                    allowInterruptedRetry = true,
                                )
                        }
                        Toast.makeText(
                            context,
                            AppLocale.tr(
                                context,
                                "已删除内容，并取消 ${impact.totalCount} 个定时任务",
                                "Deleted content and cancelled ${impact.totalCount} scheduled tasks",
                            ),
                            Toast.LENGTH_LONG,
                        ).show()
                        pendingDeletionImpact = null
                        pendingConversationDelete = null
                        pendingMessageDeleteIndex = null
                        pendingTruncateRetryIndex = null
                    }
                }) {
                    Text(
                        if (deletingConversation != null) {
                            tr("删除会话和 ${impact.totalCount} 个任务", "Delete conversation and ${impact.totalCount} tasks")
                        } else {
                            tr("删除内容和 ${impact.totalCount} 个任务", "Delete content and ${impact.totalCount} tasks")
                        },
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    pendingDeletionImpact = null
                    pendingConversationDelete = null
                    pendingMessageDeleteIndex = null
                    pendingTruncateRetryIndex = null
                }) { Text(tr("取消", "Cancel")) }
            },
        )
    }

    if (showSettings) {
        SettingsScreen(
            settings = settings,
            overlayPermissionToken = overlayPermissionToken,
            onBack = { showSettings = false },
            onSaved = { result ->
                showSettings = false
                SharedAgent.saveIfConnected(context)
                SharedAgent.updateRuntimeSettings(result.maxToolIterations)
                if (result.requiresReconnect) {
                    status = l(
                        "设置已保存，后续轮次使用新连接 | ${settings.model}",
                        "Settings saved; new connection will be used for later turns | ${settings.model}",
                    )
                } else {
                    agent = SharedAgent.agent
                    bridge = SharedAgent.bridge
                    status = l("设置已保存 | ${settings.model} | ${formatBuildTime()}", "Settings saved | ${settings.model} | ${formatBuildTime()}")
                }
            },
        )
        return
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        gesturesEnabled = true,
        drawerContent = {
            ChatDrawerContent(
                conversations = convList.toList(),
                currentConversationId = SharedAgent.currentId,
                timers = timerList.toList(),
                drawerVisible = drawerVisible,
                isLoadingConversations = isLoadingConversations,
                onNewConversation = { startNewConversation() },
                onOpenConversation = { c ->
                    SharedAgent.saveIfConnected(context)
                    SharedAgent.switchTo(context, c.id)
                    resetVisibleGenerationState()
                    agent = SharedAgent.agent
                    bridge = SharedAgent.bridge
                    ensureCurrentAgentReady()
                    scope.launch { drawerState.close() }
                },
                onDeleteConversation = { c -> requestDeleteConversation(c) },
                onDeleteTimer = { timer ->
                    scope.launch {
                        try {
                            withContext(Dispatchers.IO) {
                                AlarmSkill(context).removeTimer(timer.id)
                            }
                            refreshTimers()
                        } catch (e: Exception) {
                            Log.e(TAG, "Timer delete failed: ${e.message}", e)
                        }
                    }
                },
            )
        }
    ) {
    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            ChatTopBar(
                conversationTitle = SharedAgent.currentTitle,
                status = status,
                showGenerationLoading = showGenerationLoading,
                onToggleDrawer = {
                    scope.launch {
                        if (drawerState.isOpen) drawerState.close() else drawerState.open()
                    }
                },
                onNewConversation = { startNewConversation() },
                onOpenSettings = {
                    SharedAgent.saveIfConnected(context)
                    showSettings = true
                },
            )
        }
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            CardBatchSlot(
                cards = SharedAgent.activeCards("top"),
                expandedCardIds = SharedAgent.expandedCardIds.toSet(),
                onSelect = { SharedAgent.expandCard(context, it.id) },
                onAction = { card, spec -> handleCardAction(card, spec, 0) },
                onCollapse = { SharedAgent.collapseCard(context, it.id) },
                onDismiss = { SharedAgent.dismissVisibleCard(context, it) },
                onDelete = { SharedAgent.deleteVisibleCard(context, it) },
                selectionMode = selectionMode,
                selectedCardIds = selectedCardIds,
                onLongPress = { selectCard(it, false) },
                onToggleSelection = { selectCard(it, true) },
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
            )

            val itemsSnapshot = items.toList()
            val activeInlineCards = SharedAgent.activeCards("inline")
            val inlineBatchByAnchor = remember(itemsSnapshot, activeInlineCards) {
                activeInlineCards
                    .groupBy { it.batchId }
                    .mapNotNull { (batchId, cards) ->
                        val anchorIndex = itemsSnapshot.indexOfFirst {
                            it is ChatItem.Card &&
                                it.placement == "inline" &&
                                it.batchId == batchId
                        }
                        anchorIndex.takeIf { it >= 0 }?.let { anchorIndex to (batchId to cards) }
                    }
                    .associate { it.first to it.second }
            }
            val messageDisplayItems = remember(itemsSnapshot, inlineBatchByAnchor) {
                buildList {
                    itemsSnapshot.forEachIndexed { index, item ->
                        if (item is ChatItem.Card) {
                            inlineBatchByAnchor[index]?.let { batch ->
                                add(MessageDisplayItem.InlineCardBatch(batch.first, batch.second))
                            }
                        } else {
                            add(MessageDisplayItem.Message(index, item))
                        }
                    }
                }
            }
            val expandedCardIds = SharedAgent.expandedCardIds.toSet()
            LazyColumn(
                state = messageListState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (messageDisplayItems.isEmpty() && !showGenerationLoading) {
                    item(key = "empty-state") {
                        ChatEmptyState(
                            modifier = Modifier.fillParentMaxSize(),
                        )
                    }
                }
                items(
                    items = messageDisplayItems,
                    key = { displayItem ->
                        when (displayItem) {
                            is MessageDisplayItem.InlineCardBatch -> "card-batch:${displayItem.batchId}"
                            is MessageDisplayItem.Message ->
                                "msg:${displayItem.index}:${displayItem.item.ts}:${displayItem.item::class.simpleName}"
                        }
                    },
                ) { displayItem ->
                    when (displayItem) {
                        is MessageDisplayItem.InlineCardBatch -> {
                            CardBatchSlot(
                                cards = displayItem.cards,
                                expandedCardIds = expandedCardIds,
                                onSelect = { SharedAgent.expandCard(context, it.id) },
                                onAction = { card, spec -> handleCardAction(card, spec, 2) },
                                onCollapse = { SharedAgent.collapseCard(context, it.id) },
                                onDismiss = { SharedAgent.dismissVisibleCard(context, it) },
                                onDelete = { SharedAgent.deleteVisibleCard(context, it) },
                                selectionMode = selectionMode,
                                selectedCardIds = selectedCardIds,
                                onLongPress = { selectCard(it, false) },
                                onToggleSelection = { selectCard(it, true) },
                            )
                        }
                        is MessageDisplayItem.Message -> {
                            val index = displayItem.index
                            val item = displayItem.item
                            Box(Modifier.fillMaxWidth()) {
                                ChatBubble(
                                    item,
                                    cardForTool = (item as? ChatItem.Tool)?.let { SharedAgent.cardForTool(it.toolCallId) },
                                    onShowCardBatch = { SharedAgent.showCardBatch(context, it) },
                                    tts = tts,
                                    voiceMode = voiceMode,
                                    onDelete = { deleteMessageAt(index) },
                                    onBranch = { branchConversationAt(index) },
                                    onRetry = if (item is ChatItem.Assistant || item is ChatItem.Err) ({ retryGenerationFrom(index) }) else null,
                                    onLongPress = {
                                        if (index !in selectedMessageIndices) selectedMessageIndices.add(index)
                                    },
                                )
                                if (selectionMode) {
                                    Box(
                                        Modifier
                                            .matchParentSize()
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(
                                                if (index in selectedMessageIndices) MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                                                else Color.Transparent,
                                            )
                                            .clickable {
                                                if (index in selectedMessageIndices) selectedMessageIndices.remove(index)
                                                else selectedMessageIndices.add(index)
                                            },
                                    ) {
                                        if (index in selectedMessageIndices) {
                                            Icon(
                                                Icons.Filled.Check,
                                                contentDescription = tr("已选择", "Selected"),
                                                tint = MaterialTheme.colorScheme.primary,
                                                modifier = Modifier.align(Alignment.TopStart).padding(6.dp),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                if (interruptedRetryIndex != null && !showGenerationLoading) {
                    item(key = "interrupted-generation-retry") {
                        EmptyAssistantResponseBubble(
                            message = tr("本轮生成已停止，可以清除未完成的思考和工具记录后重试。", "Generation stopped; you can retry after clearing unfinished thinking and tool records."),
                            onRetry = {
                                retryGenerationFrom(
                                    interruptedRetryIndex,
                                    allowInterruptedRetry = true,
                                )
                            },
                        )
                    }
                } else if (items.lastOrNull() is ChatItem.User && !showGenerationLoading) {
                    item(key = "missing-assistant-response") {
                        EmptyAssistantResponseBubble(
                            onRetry = { retryGenerationFrom(items.size, truncateAtIndex = false) },
                        )
                    }
                }
                if (showGenerationLoading) {
                    item(key = "generation-loading") {
                        GenerationLoadingCard(
                            onStop = if (generationActive) ({
                                SharedAgent.stopGeneration()
                                busy = false
                                voiceMode = VoiceMode.Text
                            }) else null,
                            statusText = generationStatus,
                        )
                    }
                }
                item(key = "message-list-bottom-spacer") {
                    Spacer(Modifier.height(48.dp))
                }
            }

            CardBatchSlot(
                cards = SharedAgent.activeCards("above_input"),
                expandedCardIds = SharedAgent.expandedCardIds.toSet(),
                onSelect = { SharedAgent.expandCard(context, it.id) },
                onAction = { card, spec -> handleCardAction(card, spec, 1) },
                onCollapse = { SharedAgent.collapseCard(context, it.id) },
                onDismiss = { SharedAgent.dismissVisibleCard(context, it) },
                onDelete = { SharedAgent.deleteVisibleCard(context, it) },
                selectionMode = selectionMode,
                selectedCardIds = selectedCardIds,
                onLongPress = { selectCard(it, false) },
                onToggleSelection = { selectCard(it, true) },
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
            )

            if (selectionMode) {
                ChatSelectionBottomBar(
                    allSelected = selectedMessageIndices.size == items.size && items.isNotEmpty(),
                    selectedCount = selectedMessageIndices.size,
                    onToggleSelectAll = { checked ->
                        selectedMessageIndices.clear()
                        if (checked) selectedMessageIndices.addAll(items.indices)
                    },
                    onClearSelection = { selectedMessageIndices.clear() },
                    canExport = !conversationSharing && !conversationSaving,
                    onSaveImage = {
                        exportSelectedConversation(
                            operation = "conversation-save-image",
                            key = "conversation-save-image",
                            failurePrefix = AppLocale.tr(context, "对话截图保存失败", "Failed to save conversation screenshot"),
                        ) { appContext, bitmap, traceId ->
                            val message = withContext(Dispatchers.IO) {
                                saveCardBitmap(
                                    context = appContext,
                                    bitmap = bitmap,
                                    baseName = "conversation_selection",
                                    traceId = traceId,
                                )
                            }
                            ExportTrace.log(traceId, "CONVERSATION SAVE RESULT", message)
                            Toast.makeText(appContext, message, Toast.LENGTH_LONG).show()
                        }
                    },
                    onShare = {
                        exportSelectedConversation(
                            operation = "conversation-share",
                            key = "conversation-share",
                            failurePrefix = AppLocale.tr(context, "分享生成失败", "Failed to generate share image"),
                        ) { appContext, bitmap, traceId ->
                            shareConversationSnapshot(appContext, bitmap, traceId)
                        }
                    },
                )
            } else {
                ChatComposerBar(
                    input = input,
                    onInputChange = { input = it },
                    pendingAttachments = pendingAttachments,
                    importingAttachments = importingAttachments,
                    actionsEnabled = !busy && importingAttachments == 0 && !generationActive,
                    generationActive = generationActive,
                    canSend = importingAttachments == 0 && (input.isNotBlank() || pendingAttachments.isNotEmpty()),
                    onSend = { send() },
                    onStopGeneration = {
                        SharedAgent.stopGeneration()
                        busy = false
                        voiceMode = VoiceMode.Text
                    },
                    onRemoveAttachment = { attachment ->
                        val cid = attachment.globalId.substringBefore(':')
                        attachmentDrafts[cid] = attachmentDrafts[cid].orEmpty().filterNot { it.globalId == attachment.globalId }
                    },
                    onPickImages = launchImagePicker,
                    onCaptureCamera = launchCameraCapture,
                    onPickFiles = launchFilePicker,
                )
            }
        }  // close Scaffold body Column
    }  // close Scaffold
    }  // close ModalNavigationDrawer

}

private sealed interface MessageDisplayItem {
    data class InlineCardBatch(
        val batchId: String,
        val cards: List<ChatItem.Card>,
    ) : MessageDisplayItem

    data class Message(
        val index: Int,
        val item: ChatItem,
    ) : MessageDisplayItem
}

@Composable
private fun ChatBubble(
    item: ChatItem,
    cardForTool: ChatItem.Card? = null,
    onShowCardBatch: (ChatItem.Card) -> Unit = {},
    tts: TtsPlaybackController? = null,
    voiceMode: VoiceMode = VoiceMode.Text,
    onDelete: () -> Unit = {},
    onBranch: () -> Unit = {},
    onRetry: (() -> Unit)? = null,
    onLongPress: () -> Unit = {},
) = when (item) {
    is ChatItem.User -> Bubble(item.text, item.ts, alignEnd = true, primary = true, onDelete = onDelete, onBranch = onBranch, onLongPress = onLongPress)
    is ChatItem.Assistant -> {
        if (tts != null) AssistantBubble(item, tts, voiceMode, onDelete, onBranch, onRetry, onLongPress)
        else Bubble(item.text, item.ts, alignEnd = false, renderMarkdown = true, onDelete = onDelete, onBranch = onBranch, onLongPress = onLongPress)
    }
    is ChatItem.ShortTermMemory -> ShortTermMemoryToolCard(item)
    is ChatItem.CardAction -> ActionChip(item.action, item.ts, onLongPress)
    is ChatItem.Tool -> ToolChip(item, cardForTool, onShowCardBatch, onLongPress)
    is ChatItem.ScheduledCallback -> Bubble(
        tr("⏱ 定时回调\n${item.text}", "⏱ Scheduled callback\n${item.text}"),
        item.ts,
        alignEnd = false,
        scheduledCallback = true,
        renderMarkdown = true,
        onDelete = onDelete,
        onBranch = onBranch,
        onLongPress = onLongPress,
    )
    is ChatItem.Err -> Bubble(tr("错误：${item.text}", "Error: ${item.text}"), item.ts, alignEnd = false, isError = true, renderMarkdown = true, onDelete = onDelete, onBranch = onBranch, onRetry = onRetry, onLongPress = onLongPress)
    is ChatItem.Card -> Unit
    is ChatItem.Attachment -> AttachmentBubble(item, onDelete = onDelete, onBranch = onBranch, onLongPress = onLongPress)
}

@Composable
private fun AssistantBubble(
    item: ChatItem.Assistant,
    tts: TtsPlaybackController,
    voiceMode: VoiceMode,
    onDelete: () -> Unit,
    onBranch: () -> Unit,
    onRetry: (() -> Unit)?,
    onLongPress: () -> Unit,
) {
    val msgId = item.ts
    val ttsState = when {
        tts.activeId == msgId && tts.playbackMode == VoiceMode.Speaking -> "speaking"
        tts.activeId == msgId && tts.playbackMode == VoiceMode.Paused -> "paused"
        else -> "idle"
    }

    val bubbleContentColor = MaterialTheme.colorScheme.onSurface
    val bubbleMetaColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
    Row(
        Modifier.fillMaxWidth().padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.Start,
    ) {
        Surface(
            tonalElevation = 0.dp,
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            contentColor = bubbleContentColor,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
            shape = RoundedCornerShape(topStart = 6.dp, topEnd = 20.dp, bottomStart = 20.dp, bottomEnd = 20.dp),
            modifier = Modifier.widthIn(max = 356.dp).combinedClickable(onClick = {}, onLongClick = onLongPress),
        ) {
            Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                SelectionContainer {
                    MarkdownMessageText(
                        text = item.text,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(item.ts, style = MaterialTheme.typography.labelSmall, color = bubbleMetaColor)
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        MessageControls(onDelete = onDelete, onBranch = onBranch, onRetry = onRetry, tint = bubbleMetaColor)
                        // Stop button (speaking or paused)
                        if (ttsState == "speaking" || ttsState == "paused") {
                            MessageIconButton(onClick = { tts.stop() }, tint = bubbleMetaColor) {
                                Icon(Icons.Filled.Stop, contentDescription = tr("停止朗读", "Stop reading aloud"), modifier = Modifier.size(16.dp))
                            }
                        }
                        // Pause / Resume / Speak
                        MessageIconButton(onClick = {
                            when (ttsState) {
                                "speaking" -> tts.pause()
                                "paused" -> tts.resume()
                                "idle" -> {
                                    tts.speak(item.text, 1.0f, msgId)
                                }
                            }
                        }, tint = bubbleMetaColor) {
                            Icon(
                                imageVector = when (ttsState) {
                                    "speaking" -> Icons.Filled.Pause
                                    "paused" -> Icons.Filled.PlayArrow
                                    else -> Icons.AutoMirrored.Filled.VolumeUp
                                },
                                contentDescription = when (ttsState) {
                                    "speaking" -> tr("暂停朗读", "Pause reading aloud")
                                    "paused" -> tr("继续朗读", "Resume reading aloud")
                                    else -> tr("朗读", "Read aloud")
                                },
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Bubble(
    text: String,
    ts: String,
    alignEnd: Boolean,
    primary: Boolean = false,
    isError: Boolean = false,
    scheduledCallback: Boolean = false,
    renderMarkdown: Boolean = false,
    onDelete: () -> Unit = {},
    onBranch: () -> Unit = {},
    onRetry: (() -> Unit)? = null,
    onLongPress: () -> Unit = {},
) {
    val containerColor = when {
        primary -> MaterialTheme.colorScheme.primaryContainer
        isError -> MaterialTheme.colorScheme.errorContainer
        scheduledCallback -> MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.75f)
        else -> MaterialTheme.colorScheme.surfaceContainerLow
    }
    val contentColor = when {
        primary -> MaterialTheme.colorScheme.onPrimaryContainer
        isError -> MaterialTheme.colorScheme.onErrorContainer
        scheduledCallback -> MaterialTheme.colorScheme.onTertiaryContainer
        else -> MaterialTheme.colorScheme.onSurface
    }
    val metaColor = when {
        primary -> MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.65f)
        isError -> MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.7f)
        scheduledCallback -> MaterialTheme.colorScheme.onTertiaryContainer.copy(alpha = 0.7f)
        else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
    }
    val shape = if (alignEnd) {
        RoundedCornerShape(topStart = 20.dp, topEnd = 6.dp, bottomStart = 20.dp, bottomEnd = 20.dp)
    } else {
        RoundedCornerShape(topStart = 6.dp, topEnd = 20.dp, bottomStart = 20.dp, bottomEnd = 20.dp)
    }
    Row(
        Modifier.fillMaxWidth().padding(vertical = 2.dp),
        horizontalArrangement = if (alignEnd) Arrangement.End else Arrangement.Start
    ) {
        Surface(
            tonalElevation = 0.dp,
            color = containerColor,
            contentColor = contentColor,
            shape = shape,
            border = if (primary || isError) null else {
                BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
            },
            modifier = Modifier.widthIn(max = 356.dp).combinedClickable(onClick = {}, onLongClick = onLongPress)
        ) {
            Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                SelectionContainer {
                    if (renderMarkdown) {
                        MarkdownMessageText(
                            text = text,
                            style = MaterialTheme.typography.bodyMedium,
                            color = contentColor,
                        )
                    } else {
                        Text(text, style = MaterialTheme.typography.bodyMedium, color = contentColor)
                    }
                }
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(ts, style = MaterialTheme.typography.labelSmall, color = metaColor)
                    MessageControls(
                        onDelete = onDelete,
                        onBranch = onBranch,
                        onRetry = onRetry,
                        tint = metaColor,
                    )
                }
            }
        }
    }
}

@Composable
private fun EmptyAssistantResponseBubble(
    message: String? = null,
    onRetry: () -> Unit,
) {
    val resolvedMessage = message ?: tr(
        "当前暂无来自 LLM 的响应信息，可以重试生成。",
        "No response from the LLM yet; you can retry generation.",
    )
    Row(
        Modifier.fillMaxWidth().padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.Start,
    ) {
        Surface(
            tonalElevation = 0.dp,
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            contentColor = MaterialTheme.colorScheme.onSurface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
            shape = RoundedCornerShape(topStart = 6.dp, topEnd = 20.dp, bottomStart = 20.dp, bottomEnd = 20.dp),
            modifier = Modifier.widthIn(max = 356.dp),
        ) {
            Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                Text(
                    resolvedMessage,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    MessageIconButton(onClick = onRetry) {
                        Icon(Icons.Filled.Refresh, contentDescription = tr("重新生成", "Regenerate"), modifier = Modifier.size(16.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun AttachmentBubble(
    item: ChatItem.Attachment,
    onDelete: () -> Unit = {},
    onBranch: () -> Unit = {},
    onLongPress: () -> Unit = {},
) {
    val context = LocalContext.current
    val isImage = item.mimeType.startsWith("image/")
    var showFullscreen by remember { mutableStateOf(false) }
    val imageState = rememberAttachmentBitmap(item, maxDimension = 1024)
    val bitmap = imageState.bitmap
    val metaColor = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.65f)
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), horizontalArrangement = Arrangement.End) {
        Surface(
            tonalElevation = 0.dp,
            color = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            shape = RoundedCornerShape(topStart = 20.dp, topEnd = 6.dp, bottomStart = 20.dp, bottomEnd = 20.dp),
            modifier = Modifier.widthIn(max = 280.dp).combinedClickable(
                onClick = { if (isImage) showFullscreen = true else openAttachmentWithExternalApp(context, item) },
                onLongClick = onLongPress,
            ),
        ) {
            Column(Modifier.padding(10.dp)) {
                if (isImage && bitmap != null) {
                    Image(bitmap = bitmap.asImageBitmap(), contentDescription = item.fileName,
                        modifier = Modifier.fillMaxWidth().heightIn(max = 200.dp).clip(RoundedCornerShape(12.dp)),
                        contentScale = ContentScale.Fit)
                } else if (isImage && imageState.isLoading) {
                    Box(
                        modifier = Modifier.fillMaxWidth().height(160.dp).clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.08f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.dp,
                            color = metaColor,
                        )
                    }
                } else {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            imageVector = if (isImage) Icons.Filled.PhotoCamera else Icons.Filled.AttachFile,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            item.fileName,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                    }
                }
                TextButton(
                    onClick = { openAttachmentWithExternalApp(context, item) },
                    modifier = Modifier.align(Alignment.End),
                    colors = ButtonDefaults.textButtonColors(
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    ),
                ) {
                    Text(tr("用其他应用打开", "Open with another app"))
                }
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(item.ts, style = MaterialTheme.typography.labelSmall, color = metaColor)
                    MessageControls(onDelete = onDelete, onBranch = onBranch, tint = metaColor)
                }
            }
        }
    }
    if (showFullscreen && bitmap != null) {
        val fullscreenState = rememberAttachmentBitmap(item, maxDimension = 2048)
        Dialog(onDismissRequest = { showFullscreen = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.92f)).clickable { showFullscreen = false },
                contentAlignment = Alignment.Center) {
                Image(bitmap = (fullscreenState.bitmap ?: bitmap).asImageBitmap(), contentDescription = item.fileName,
                    modifier = Modifier.fillMaxWidth().padding(16.dp), contentScale = ContentScale.Fit)
            }
        }
    }
}

@Composable
private fun MessageControls(
    onDelete: () -> Unit,
    onBranch: () -> Unit,
    onRetry: (() -> Unit)? = null,
    tint: Color = MaterialTheme.colorScheme.onSurfaceVariant,
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MessageIconButton(onClick = onBranch, tint = tint) {
            BranchIcon()
        }
        onRetry?.let {
            MessageIconButton(onClick = it, tint = tint) {
                Icon(Icons.Filled.Refresh, contentDescription = tr("重新生成", "Regenerate"), modifier = Modifier.size(16.dp))
            }
        }
        MessageIconButton(onClick = onDelete, tint = tint) {
            Icon(Icons.Filled.Delete, contentDescription = tr("删除消息", "Delete message"), modifier = Modifier.size(16.dp))
        }
    }
}

@Composable
private fun MessageIconButton(
    onClick: () -> Unit,
    tint: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    content: @Composable () -> Unit,
) {
    IconButton(
        onClick = onClick,
        modifier = Modifier.size(32.dp),
        colors = IconButtonDefaults.iconButtonColors(contentColor = tint),
    ) {
        content()
    }
}

@Composable
private fun BranchIcon() {
    val branchColor = LocalContentColor.current
    Canvas(modifier = Modifier.size(16.dp)) {
        val strokeWidth = 3.0f
        val centerLeft = Offset(size.width * 0.22f, size.height * 0.5f)
        val middle = Offset(size.width * 0.52f, size.height * 0.5f)
        val topRight = Offset(size.width * 0.82f, size.height * 0.24f)
        val bottomRight = Offset(size.width * 0.82f, size.height * 0.76f)
        drawLine(branchColor, centerLeft, middle, strokeWidth = strokeWidth, cap = StrokeCap.Round)
        drawLine(branchColor, middle, topRight, strokeWidth = strokeWidth, cap = StrokeCap.Round)
        drawLine(branchColor, middle, bottomRight, strokeWidth = strokeWidth, cap = StrokeCap.Round)
        drawCircle(branchColor, radius = 2.6f, center = centerLeft)
        drawCircle(branchColor, radius = 2.6f, center = topRight)
        drawCircle(branchColor, radius = 2.6f, center = bottomRight)
    }
}

@Composable
private fun ToolChip(
    item: ChatItem.Tool,
    card: ChatItem.Card?,
    onShowCardBatch: (ChatItem.Card) -> Unit,
    onLongPress: () -> Unit = {},
) {
    val name = item.name
    val arguments = item.arguments
    val result = item.result
    val ts = item.ts
    var expanded by remember(name, arguments, result, ts) { mutableStateOf(false) }
    val rows = remember(arguments) { toolArgumentRows(arguments) }
    val context = LocalContext.current
    val isCardTool = name == "show_card" || name == "show_template_card"
    val cardTitle = card?.let { extractCardTitle(it.html, context) }
    val outputScrollState = rememberScrollState()
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainer,
            shape = RoundedCornerShape(14.dp),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
            modifier = Modifier.combinedClickable(onClick = { expanded = !expanded }, onLongClick = onLongPress)
        ) {
            Column(Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(Icons.Filled.Build, contentDescription = null, modifier = Modifier.size(14.dp))
                    Text(name, style = MaterialTheme.typography.labelSmall)
                    Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(14.dp))
                    if (isCardTool && card != null) {
                        Text(
                            cardTitle.orEmpty(),
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.widthIn(max = 150.dp),
                        )
                        Text(
                            text = if (card.deleted) tr("已删除", "Deleted") else tr("已显示", "Shown"),
                            style = MaterialTheme.typography.labelSmall,
                            fontStyle = FontStyle.Italic,
                        )
                    } else {
                        Text(ts, style = MaterialTheme.typography.labelSmall)
                    }
                    Spacer(Modifier.width(2.dp))
                    Icon(
                        imageVector = if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                        contentDescription = if (expanded) tr("收起", "Collapse") else tr("展开", "Expand"),
                        modifier = Modifier.size(16.dp),
                    )
                }
                if (expanded) {
                    Spacer(Modifier.height(6.dp))
                    if (rows.isEmpty()) {
                        Text(
                            tr("无参数", "No arguments"),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        ToolArgsTable(rows)
                    }
                    if (result.isNotBlank()) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            tr("输出", "Output"),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(4.dp))
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainerHighest,
                            shape = RoundedCornerShape(6.dp),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier.widthIn(min = 240.dp, max = 360.dp),
                        ) {
                            SelectionContainer {
                                Text(
                                    text = result,
                                    style = MaterialTheme.typography.bodySmall,
                                    fontFamily = FontFamily.Monospace,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(128.dp)
                                        .verticalScroll(outputScrollState)
                                        .padding(8.dp),
                                )
                            }
                        }
                    }
                    if (isCardTool && card != null) {
                        Spacer(Modifier.height(8.dp))
                        Button(
                            onClick = { onShowCardBatch(card) },
                            modifier = Modifier.align(Alignment.End),
                        ) {
                            Text(tr("显示", "Show"))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ToolArgsTable(rows: List<Pair<String, String>>) {
    Column(Modifier.widthIn(min = 240.dp, max = 360.dp)) {
        Row(Modifier.fillMaxWidth().padding(bottom = 4.dp)) {
            Text(tr("参数", "Argument"), modifier = Modifier.weight(0.35f), style = MaterialTheme.typography.labelSmall)
            Text(tr("值", "Value"), modifier = Modifier.weight(0.65f), style = MaterialTheme.typography.labelSmall)
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        rows.forEach { (key, value) ->
            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                Text(
                    key,
                    modifier = Modifier.weight(0.35f),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    value,
                    modifier = Modifier.weight(0.65f),
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                )
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
        }
    }
}

@Composable
private fun ActionChip(action: String, ts: String, onLongPress: () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Surface(
            color = MaterialTheme.colorScheme.secondaryContainer,
            shape = RoundedCornerShape(8.dp),
            modifier = Modifier.combinedClickable(onClick = {}, onLongClick = onLongPress),
        ) {
            Text(
                tr("👤 卡片操作: $action  $ts", "👤 Card action: $action  $ts"),
                Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                style = MaterialTheme.typography.labelSmall
            )
        }
    }
}

@Composable
private fun CardBatchSlot(
    cards: List<ChatItem.Card>,
    expandedCardIds: Set<String>,
    onSelect: (ChatItem.Card) -> Unit,
    onAction: (ChatItem.Card, String) -> Unit,
    onCollapse: (ChatItem.Card) -> Unit,
    onDismiss: (ChatItem.Card) -> Unit,
    onDelete: (ChatItem.Card) -> Unit,
    selectionMode: Boolean,
    selectedCardIds: Set<String>,
    onLongPress: (ChatItem.Card) -> Unit,
    onToggleSelection: (ChatItem.Card) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (cards.isEmpty()) return
    val expandedCards = cards.filter { it.id in expandedCardIds }
    val foldedCards = cards.filterNot { it.id in expandedCardIds }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        expandedCards.forEach { card ->
            key(card.id) {
                Box(Modifier.fillMaxWidth()) {
                    CardFrame(
                        cardId = card.id,
                        html = card.html,
                        onAction = { onAction(card, it) },
                        onCollapse = { onCollapse(card) },
                        onDismiss = { onDismiss(card) },
                        onDelete = { onDelete(card) },
                        selectionMode = selectionMode,
                        onLongPress = { onLongPress(card) },
                    )
                    if (selectionMode) {
                        CardSelectionOverlay(
                            selected = card.id in selectedCardIds,
                            onToggle = { onToggleSelection(card) },
                            onLongPress = { onLongPress(card) },
                        )
                    }
                }
            }
        }
        if (foldedCards.isNotEmpty()) {
            val rowState = rememberLazyListState()
            LaunchedEffect(foldedCards.map { it.id }) {
                rowState.scrollToItem((foldedCards.size - 3).coerceAtLeast(0))
            }
            BoxWithConstraints(
                Modifier
                    .fillMaxWidth()
                    .offset(y = (-2).dp)
                    .padding(vertical = 4.dp),
            ) {
                val tileWidth = (maxWidth - 20.dp) / 3
                LazyRow(
                    state = rowState,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    items(foldedCards, key = { it.id }) { card ->
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            contentColor = MaterialTheme.colorScheme.onSurface,
                            shape = RoundedCornerShape(16.dp),
                            tonalElevation = 2.dp,
                            modifier = Modifier
                                .width(tileWidth)
                                .combinedClickable(
                                    onClick = {
                                        if (selectionMode) onToggleSelection(card) else onSelect(card)
                                    },
                                    onLongClick = { onLongPress(card) },
                                ),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = extractCardTitle(card.html, LocalContext.current),
                                    style = MaterialTheme.typography.titleSmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                Icon(
                                    if (card.id in selectedCardIds) Icons.Filled.Check else Icons.Filled.ExpandMore,
                                    contentDescription = if (card.id in selectedCardIds) tr("已选择", "Selected") else tr("展开卡片", "Expand card"),
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Sandboxed full-content card WebView. JS is off, network is blocked, and
 * vertical gestures belong to the outer conversation scroller. */
@Composable
private fun CardFrame(
    cardId: String,
    html: String,
    onAction: (String) -> Unit,
    onCollapse: () -> Unit,
    onDismiss: () -> Unit,
    onDelete: () -> Unit,
    selectionMode: Boolean = false,
    onLongPress: () -> Unit = {},
) {
    val context = LocalContext.current
    val darkTheme = isSystemInDarkTheme()
    val activePalette = MaterialTheme.colorScheme.toCardThemePalette()
    val exportBackground = MaterialTheme.colorScheme.surface.toArgb()
    var webView by remember(cardId) { mutableStateOf<WebView?>(null) }
    var showSaveMenu by remember(cardId) { mutableStateOf(false) }
    val exportKey = "card:$cardId"
    val exporting = ExportManager.isActive(exportKey)
    fun exportBitmap(operation: String, action: (Context, Bitmap, String) -> Unit) {
        val traceId = ExportTrace.begin(operation)
        ExportTrace.log(
            traceId,
            "UI CLICK",
            "cardId=$cardId htmlChars=${html.length} darkTheme=$darkTheme webViewPresent=${webView != null}",
        )
        val cardView = webView ?: run {
            ExportTrace.log(traceId, "UI BLOCKED", "reason=card WebView is not ready")
            Toast.makeText(context, AppLocale.tr(context, "卡片仍在加载，请稍候", "Card is still loading; please wait"), Toast.LENGTH_SHORT).show()
            return
        }
        val widthPx = cardView.width
        ExportTrace.log(
            traceId,
            "CARD WEBVIEW READY",
            "width=$widthPx height=${cardView.height} contentHeight=${cardView.contentHeight} scale=${cardView.scale}",
        )
        val document = buildCardDocument(
            html,
            reserveToolbarSpace = false,
            darkTheme = darkTheme,
            lightPalette = if (darkTheme) DEFAULT_LIGHT_CARD_PALETTE else activePalette,
            darkPalette = if (darkTheme) activePalette else DEFAULT_DARK_CARD_PALETTE,
        )
        ExportTrace.log(traceId, "CARD HTML READY", "chars=${document.length}")
        ExportManager.launch(context, exportKey, AppLocale.tr(context, "卡片导出失败", "Failed to export card"), traceId) { appContext ->
            val bitmap = renderFullCardBitmap(
                context = appContext,
                document = document,
                widthPx = widthPx,
                backgroundColor = exportBackground,
                traceId = traceId,
            )
            action(appContext, bitmap, traceId)
        }
    }
    Box(Modifier.fillMaxWidth()) {
            CardWebView(
                cardId = cardId,
                html = html,
                onAction = onAction,
                selectionMode = selectionMode,
                onLongPress = onLongPress,
                onWebViewReady = {
                webView = it
                },
            )
            Surface(
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.82f),
                contentColor = MaterialTheme.colorScheme.onSurface,
                shape = RoundedCornerShape(16.dp),
                tonalElevation = 2.dp,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(6.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = {
                            exportBitmap("card-share") { appContext, bitmap, traceId ->
                                shareCardBitmap(appContext, bitmap, cardId, traceId)
                            }
                        },
                        enabled = !exporting,
                        modifier = Modifier.size(36.dp),
                    ) {
                        Icon(Icons.Filled.Share, contentDescription = tr("分享完整卡片", "Share full card"), modifier = Modifier.size(18.dp))
                    }
                    Box {
                        IconButton(
                            onClick = {
                                val traceId = ExportTrace.begin("card-save-menu")
                                ExportTrace.log(traceId, "UI CLICK", "cardId=$cardId")
                                showSaveMenu = true
                                ExportTrace.log(traceId, "SAVE MENU OPENED")
                            },
                            enabled = !exporting,
                            modifier = Modifier.size(36.dp),
                        ) {
                            Icon(Icons.Filled.Save, contentDescription = tr("保存卡片", "Save card"), modifier = Modifier.size(18.dp))
                        }
                        DropdownMenu(expanded = showSaveMenu, onDismissRequest = { showSaveMenu = false }) {
                            DropdownMenuItem(
                                text = { Text(tr("保存为 HTML", "Save as HTML")) },
                                leadingIcon = { Icon(Icons.Filled.Html, contentDescription = null) },
                                onClick = {
                                    showSaveMenu = false
                                    val traceId = ExportTrace.begin("card-save-html")
                                    ExportTrace.log(
                                        traceId,
                                        "UI CLICK",
                                        "cardId=$cardId htmlChars=${html.length} darkTheme=adaptive",
                                    )
                                    val (lightPalette, darkPalette) = resolveAdaptiveCardPalettes(context)
                                    val document = buildCardDocument(
                                        html,
                                        reserveToolbarSpace = false,
                                        darkTheme = null,
                                        lightPalette = lightPalette,
                                        darkPalette = darkPalette,
                                    )
                                    ExportTrace.log(traceId, "CARD HTML READY", "chars=${document.length}")
                                    ExportManager.launch(context, exportKey, AppLocale.tr(context, "HTML 保存失败", "Failed to save HTML"), traceId) { appContext ->
                                        val message = withContext(Dispatchers.IO) {
                                            saveCardHtml(appContext, document, cardId, traceId)
                                        }
                                        ExportTrace.log(traceId, "SAVE HTML RESULT", message)
                                        Toast.makeText(appContext, message, Toast.LENGTH_LONG).show()
                                    }
                                },
                            )
                            DropdownMenuItem(
                                text = { Text(tr("保存为图片", "Save as image")) },
                                leadingIcon = { Icon(Icons.Filled.Image, contentDescription = null) },
                                onClick = {
                                    showSaveMenu = false
                                    exportBitmap("card-save-image") { appContext, bitmap, traceId ->
                                        val message = saveCardBitmap(appContext, bitmap, cardId, traceId)
                                        ExportTrace.log(traceId, "SAVE IMAGE RESULT", message)
                                        Toast.makeText(appContext, message, Toast.LENGTH_LONG).show()
                                    }
                                },
                            )
                        }
                    }
                    IconButton(
                        onClick = {
                            showSaveMenu = false
                            onCollapse()
                        },
                        modifier = Modifier.size(36.dp),
                    ) {
                        Icon(Icons.Filled.ExpandLess, contentDescription = tr("最小化卡片", "Minimize card"), modifier = Modifier.size(18.dp))
                    }
                    IconButton(onClick = onDelete, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.Filled.Delete, contentDescription = tr("删除卡片", "Delete card"), modifier = Modifier.size(18.dp))
                    }
                    IconButton(onClick = onDismiss, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.Filled.Close, contentDescription = tr("关闭卡片", "Close card"), modifier = Modifier.size(18.dp))
                    }
                }
            }
        }
}

private fun extractCardTitle(html: String, context: Context): String {
    val candidates = listOf(
        Regex("""data-card-title\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE),
        Regex("""<title\b[^>]*>(.*?)</title>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)),
        Regex(
            """<([a-z][a-z0-9]*)\b[^>]*class\s*=\s*["'][^"']*\btitle\b[^"']*["'][^>]*>(.*?)</\1>""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
        ),
        Regex("""<h[1-3]\b[^>]*>(.*?)</h[1-3]>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)),
    )
    for ((index, pattern) in candidates.withIndex()) {
        val match = pattern.find(html) ?: continue
        val raw = match.groupValues[if (index == 2) 2 else 1]
        val title = android.text.Html.fromHtml(
            raw.replace(Regex("<[^>]+>"), " "),
            android.text.Html.FROM_HTML_MODE_LEGACY,
        ).toString().replace(Regex("\\s+"), " ").trim()
        if (title.isNotEmpty()) return title.take(120)
    }
    return AppLocale.tr(context, "信息卡片", "Info card")
}

@Composable
private fun CardWebView(
    cardId: String,
    html: String,
    onAction: (String) -> Unit,
    selectionMode: Boolean = false,
    onLongPress: () -> Unit = {},
    onWebViewReady: (WebView?) -> Unit = {},
) {
    var consumed by remember(cardId) { mutableStateOf(false) }
    var contentHeightPx by remember(cardId) { mutableIntStateOf(80) }
    val darkTheme = isSystemInDarkTheme()
    val colorScheme = MaterialTheme.colorScheme
    val activePalette = remember(colorScheme) { colorScheme.toCardThemePalette() }
    val webViewBackground = android.graphics.Color.TRANSPARENT
    val density = LocalDensity.current
    val wrapped = remember(html, darkTheme, activePalette) {
        buildCardDocument(
            html,
            reserveToolbarSpace = true,
            darkTheme = darkTheme,
            lightPalette = if (darkTheme) DEFAULT_LIGHT_CARD_PALETTE else activePalette,
            darkPalette = if (darkTheme) activePalette else DEFAULT_DARK_CARD_PALETTE,
        )
    }
    fun publishContentHeight(view: WebView) {
        val measured = ceil(view.contentHeight * view.scale).toInt()
        if (measured > 0 && measured != contentHeightPx) {
            contentHeightPx = measured
        }
    }

    fun updateInteraction(view: WebView) {
        val enabled = !selectionMode
        view.isEnabled = enabled
        view.isClickable = enabled
        view.isLongClickable = enabled
        view.isFocusable = enabled
        view.isFocusableInTouchMode = enabled
        if (!enabled) view.clearFocus()
    }

    Box(Modifier.fillMaxWidth()) {
        key(cardId) {
            AndroidView(
                factory = { ctx ->
                    WebView(ctx).apply {
                        setBackgroundColor(webViewBackground)
                        isVerticalScrollBarEnabled = false
                        overScrollMode = WebView.OVER_SCROLL_NEVER
                        settings.javaScriptEnabled = false
                        settings.allowFileAccess = false
                        settings.allowContentAccess = false
                        settings.blockNetworkLoads = true
                        settings.domStorageEnabled = false
                        @Suppress("DEPRECATION")
                        settings.saveFormData = false
                        webViewClient = object : WebViewClient() {
                            override fun onPageFinished(view: WebView, url: String?) {
                                super.onPageFinished(view, url)
                                view.post { publishContentHeight(view) }
                                view.postDelayed({ publishContentHeight(view) }, 100L)
                                view.postDelayed({ publishContentHeight(view) }, 300L)
                            }

                            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                                val uri: Uri = request.url
                                // This branch MUST precede ordinary actions and URL logging.
                                if (uri.scheme == "card-credential") {
                                    if (!consumed) {
                                        consumed = true
                                        val result = com.phoneai.convo.config.CredentialCards.submit(
                                            ctx, cardId, SharedAgent.currentId, uri,
                                        )
                                        view.clearFormData()
                                        view.loadDataWithBaseURL(null, "<p>${android.text.TextUtils.htmlEncode(result.message)}</p>", "text/html", "UTF-8", null)
                                        SharedAgent.finishCredentialCard(ctx, cardId, result.message)
                                        onAction(result.continuation)
                                    }
                                    return true
                                }
                                if (uri.scheme == "card-action") {
                                    if (!consumed) {
                                        consumed = true
                                        val action = uri.host.orEmpty()
                                        val query = uri.query.orEmpty()
                                        onAction(if (query.isEmpty()) action else "$action?$query")
                                    }
                                    return true
                                }
                                try {
                                    val intent = if (uri.scheme == "intent") {
                                        Intent.parseUri(uri.toString(), Intent.URI_INTENT_SCHEME)
                                    } else {
                                        Intent(Intent.ACTION_VIEW, uri)
                                    }.apply {
                                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    }
                                    view.context.startActivity(intent)
                                } catch (e: Exception) {
                                    Log.w("PhoneAI-Convo", "Card link blocked or unavailable: $uri (${e.message})")
                                }
                                return true  // block all other navigation in sandbox
                            }
                        }
                        setOnLongClickListener {
                            onLongPress()
                            true
                        }
                        updateInteraction(this)
                        tag = wrapped
                        loadDataWithBaseURL(null, wrapped, "text/html", "utf-8", null)
                        onWebViewReady(this)
                    }
                },
                update = { view ->
                    updateInteraction(view)
                    if (view.tag != wrapped) {
                        view.stopLoading()
                        view.loadUrl("about:blank")
                        view.setBackgroundColor(webViewBackground)
                        view.tag = wrapped
                        view.loadDataWithBaseURL(null, wrapped, "text/html", "utf-8", null)
                    } else {
                        view.setBackgroundColor(webViewBackground)
                    }
                },
                onRelease = { view ->
                    onWebViewReady(null)
                    view.stopLoading()
                    view.loadUrl("about:blank")
                    view.destroy()
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(with(density) { contentHeightPx.toDp() }.coerceAtLeast(80.dp))
            )
        }
        if (consumed) {
            Box(
                Modifier
                    .matchParentSize()
                    .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.18f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {}
                    )
            )
        }
    }
}

private fun nowTs(): String = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))

private fun formatBuildTime(): String {
    val instant = java.time.Instant.ofEpochMilli(BuildConfig.BUILD_TIME_MILLIS)
    val local = java.time.LocalDateTime.ofInstant(instant, java.time.ZoneId.systemDefault())
    return "build ${local.format(DateTimeFormatter.ofPattern("MM-dd HH:mm"))}"
}

private val toolArgsJson = Json { ignoreUnknownKeys = true; isLenient = true }

private fun toolArgumentRows(arguments: String): List<Pair<String, String>> {
    if (arguments.isBlank()) return emptyList()
    return try {
        val obj = toolArgsJson.parseToJsonElement(arguments).jsonObject
        obj.entries.map { (key, value) -> key to compactToolArgValue(value) }
    } catch (_: Exception) {
        listOf("raw" to arguments.truncateMiddle())
    }
}

private fun compactToolArgValue(value: JsonElement): String {
    val text = if (value is JsonPrimitive) {
        value.contentOrNull ?: value.toString()
    } else {
        value.toString()
    }
    return text.truncateMiddle()
}

private fun String.truncateMiddle(maxLength: Int = 1800): String {
    if (length <= maxLength) return this
    val head = take(maxLength / 2)
    val tail = takeLast(maxLength / 2)
    return "$head\n...\n$tail"
}

private fun createCameraCaptureTarget(context: android.content.Context): Pair<Uri, File> {
    val dir = File(context.cacheDir, "camera").also { it.mkdirs() }
    val file = File(dir, "photo_${System.currentTimeMillis()}.jpg")
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    return uri to file
}

private fun openAttachmentWithExternalApp(context: android.content.Context, item: ChatItem.Attachment) {
    val attachmentId = item.globalId.ifBlank { item.fileRef }
    val uri = ConversationStore.attachmentContentUri(context, attachmentId, SharedAgent.currentId)
    if (uri == null) {
        Toast.makeText(context, AppLocale.tr(context, "附件文件不存在", "Attachment file does not exist"), Toast.LENGTH_SHORT).show()
        return
    }
    val openIntent = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(uri, item.mimeType.ifBlank { "*/*" })
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    val chooser = Intent.createChooser(openIntent, AppLocale.tr(context, "打开附件", "Open attachment"))
    try {
        context.startActivity(chooser)
    } catch (e: Exception) {
        Toast.makeText(context, AppLocale.tr(context, "没有可打开该附件的应用", "No app can open this attachment"), Toast.LENGTH_SHORT).show()
    }
}

/** Read a content URI (e.g. from Photo Picker) into a base64-encoded JPEG string.
 *  Returns null if the image can't be decoded or is too large (>20 MB). */
private fun uriToBase64Jpeg(context: android.content.Context, uri: android.net.Uri): String? {
    return try {
        val maxBytes = 20L * 1024 * 1024
        val inputSize = context.contentResolver.openFileDescriptor(uri, "r")?.use { it.statSize } ?: 0L
        if (inputSize > maxBytes) return null

        val inputStream = context.contentResolver.openInputStream(uri) ?: return null
        val bytes = inputStream.use { it.readBytes() }
        // Small EXIF-correct UI preview; ReadAttachment continues to read the original.
        val bitmap = decodeBitmapRespectingExif(bytes, 512) ?: return null

        val stream = java.io.ByteArrayOutputStream()
        bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 85, stream)
        bitmap.recycle()
        android.util.Base64.encodeToString(stream.toByteArray(), android.util.Base64.NO_WRAP)
    } catch (_: Exception) {
        null
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsScreen(
    settings: AppSettings,
    overlayPermissionToken: Int,
    onBack: () -> Unit,
    onSaved: (SettingsSaveResult) -> Unit,
) {
    val context = LocalContext.current
    val configService = remember(context) { com.phoneai.convo.config.ConfigurationService(context) }
    val configRevision by com.phoneai.convo.config.ConfigPreferences.revisions.collectAsState()
    var loadedRevision by remember { mutableStateOf(configService.revision) }
    var selectedTab by remember { mutableStateOf(0) }
    var url by remember { mutableStateOf(settings.baseUrl) }
    var model by remember { mutableStateOf(settings.model) }
    var key by remember { mutableStateOf(settings.apiKey) }
    var maxToolIterations by remember { mutableStateOf(settings.maxToolIterations.toString()) }
    var mcpServers by remember { mutableStateOf(settings.mcpServers) }
    var promptVersion by remember { mutableStateOf(settings.systemPromptVersion) }
    var apiProtocol by remember { mutableStateOf(settings.apiProtocol) }
    var compatibilityPluginId by remember { mutableStateOf(settings.compatibilityPluginId) }
    var maxOutputTokens by remember { mutableStateOf(settings.maxOutputTokens.toString()) }
    var loadedProfile by remember { mutableStateOf(settings.currentProfile()) }
    var loadedServers by remember { mutableStateOf(settings.mcpServers) }

    LaunchedEffect(configRevision) {
        val draft = loadedProfile.copy(baseUrl = url, model = model, apiKey = key,
            maxToolIterations = maxToolIterations.toIntOrNull() ?: 12, promptVersion = promptVersion,
            apiProtocol = apiProtocol, compatibilityPluginId = compatibilityPluginId,
            maxOutputTokens = maxOutputTokens.toIntOrNull() ?: 0)
        val latest = settings.currentProfile()
        val latestServers = settings.mcpServers
        if (latest == loadedProfile && latestServers == loadedServers) {
            // Saving/importing profiles or plugins must not invalidate this
            // screen's draft when the active connection itself is unchanged.
            loadedRevision = configService.revision
        }
        if (draft == loadedProfile && mcpServers == loadedServers) {
            url = latest.baseUrl
            model = latest.model
            key = latest.apiKey
            maxToolIterations = latest.maxToolIterations.toString()
            promptVersion = latest.promptVersion
            apiProtocol = latest.apiProtocol
            compatibilityPluginId = latest.compatibilityPluginId
            maxOutputTokens = latest.maxOutputTokens.toString()
            mcpServers = settings.mcpServers
            loadedProfile = latest
            loadedServers = mcpServers
            loadedRevision = configService.revision
        }
    }

    BackHandler(onBack = onBack)

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = tr("返回", "Back"))
                    }
                },
                title = { Text(tr("设置", "Settings")) },
                actions = {
                    TextButton(onClick = {
                        val before = SettingsConnectionSnapshot.from(settings)
                        val saved = runCatching {
                            configService.saveConnectionDraft(
                                settings.currentProfile().copy(
                                    baseUrl = url.trim(), model = model.trim(), apiKey = key.trim(),
                                    maxToolIterations = maxToolIterations.toIntOrNull() ?: AppSettings.DEFAULT_MAX_TOOL_ITERATIONS,
                                    promptVersion = promptVersion, apiProtocol = apiProtocol,
                                    compatibilityPluginId = compatibilityPluginId,
                                    maxOutputTokens = maxOutputTokens.toIntOrNull() ?: 0,
                                ), mcpServers, loadedRevision,
                            )
                        }
                        if (saved.isFailure) {
                            Toast.makeText(context, saved.exceptionOrNull()?.message ?: AppLocale.tr(context, "配置保存失败", "Failed to save settings"), Toast.LENGTH_LONG).show()
                            return@TextButton
                        }
                        val after = SettingsConnectionSnapshot.from(settings)
                        onSaved(
                            SettingsSaveResult(
                                requiresReconnect = before != after,
                                maxToolIterations = settings.maxToolIterations,
                            ),
                        )
                    }) { Text(tr("保存", "Save")) }
                },
            )
        },
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            ScrollableTabRow(selectedTabIndex = selectedTab) {
                listOf(
                    tr("通用", "General"),
                    tr("模型", "Models"),
                    tr("用量", "Usage"),
                    "MCP",
                    tr("记忆", "Memory"),
                    tr("任务", "Tasks"),
                    tr("日志", "Logs"),
                    tr("开源", "Notices"),
                ).forEachIndexed { index, title ->
                    Tab(
                        selected = selectedTab == index,
                        onClick = { selectedTab = index },
                        text = { Text(title) },
                    )
                }
            }
            when (selectedTab) {
                0 -> GeneralSettingsPage(
                    settings = settings,
                    overlayPermissionToken = overlayPermissionToken,
                )
                1 -> LlmSettingsPage(
                    settings = settings,
                    url = url,
                    onUrlChange = { url = it },
                    model = model,
                    onModelChange = { model = it },
                    apiKey = key,
                    onApiKeyChange = { key = it },
                    maxToolIterations = maxToolIterations,
                    onMaxToolIterationsChange = { maxToolIterations = it.filter { ch -> ch.isDigit() }.take(2) },
                    promptVersion = promptVersion,
                    onPromptVersionChange = { promptVersion = it },
                    apiProtocol = apiProtocol,
                    onApiProtocolChange = { apiProtocol = it },
                    compatibilityPluginId = compatibilityPluginId,
                    onCompatibilityPluginIdChange = { compatibilityPluginId = it },
                    maxOutputTokens = maxOutputTokens,
                    onMaxOutputTokensChange = { maxOutputTokens = it },
                )
                2 -> com.phoneai.convo.ui.settings.ModelUsagePage()
                3 -> McpSettingsPage(
                    servers = mcpServers,
                    onServersChange = { mcpServers = it },
                )
                4 -> MemorySettingsPage(onCompressionStarted = onBack)
                5 -> TaskSettingsPage()
                6 -> McpLogPage()
                else -> OpenSourceNoticesPage()
            }
        }
    }
}

private data class SettingsSaveResult(
    val requiresReconnect: Boolean,
    val maxToolIterations: Int,
)

private data class SettingsConnectionSnapshot(
    val baseUrl: String,
    val apiProtocol: com.phoneai.convo.llm.ApiProtocol,
    val compatibilityPluginId: String,
    val maxOutputTokens: Int,
    val model: String,
    val apiKey: String,
    val mcpServers: List<McpServerConnectionSnapshot>,
) {
    companion object {
        fun from(settings: AppSettings): SettingsConnectionSnapshot =
            SettingsConnectionSnapshot(
                baseUrl = settings.baseUrl.trim(),
                apiProtocol = settings.apiProtocol,
                compatibilityPluginId = settings.compatibilityPluginId,
                maxOutputTokens = settings.maxOutputTokens,
                model = settings.model.trim(),
                apiKey = settings.apiKey.trim(),
                mcpServers = settings.mcpServers.map { McpServerConnectionSnapshot.from(it) },
            )
    }
}

private data class McpServerConnectionSnapshot(
    val id: String,
    val alias: String,
    val url: String,
    val authType: String,
    val apiKey: String,
    val headers: Map<String, String>,
    val oauth: McpOAuthConfig,
    val extraConfigJson: String,
    val enabled: Boolean,
) {
    companion object {
        fun from(server: McpServerConfig): McpServerConnectionSnapshot =
            McpServerConnectionSnapshot(
                id = server.id,
                alias = server.alias.trim(),
                url = server.url.trim(),
                authType = server.authType.trim(),
                apiKey = server.apiKey.trim(),
                headers = server.headers.mapKeys { it.key.trim() }.mapValues { it.value.trim() },
                oauth = server.oauth,
                extraConfigJson = server.extraConfigJson.trim().ifBlank { "{}" },
                enabled = server.enabled,
            )
    }
}

@Composable
private fun GeneralSettingsPage(
    settings: AppSettings,
    overlayPermissionToken: Int,
) {
    val context = LocalContext.current
    var ballEnabled by remember(overlayPermissionToken) {
        mutableStateOf(settings.floatingBallEnabled && FloatingBallController.canDrawOverlays(context))
    }
    var autoHideAtEdge by remember { mutableStateOf(settings.floatingBallAutoHideAtEdge) }
    var waitingForOverlayPermission by remember { mutableStateOf(false) }
    var showAttachmentManager by remember { mutableStateOf(false) }

    if (showAttachmentManager) {
        AttachmentManagerDialog(onDismiss = { showAttachmentManager = false })
    }

    fun enableBallAfterPermissionCheck() {
        if (!FloatingBallController.canDrawOverlays(context)) {
            waitingForOverlayPermission = true
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:${context.packageName}"),
            )
            runCatching { context.startActivity(intent) }.onFailure {
                Toast.makeText(
                    context,
                    AppLocale.tr(context, "无法打开悬浮层权限设置，请手动授予权限", "Cannot open overlay permission settings; please grant permission manually"),
                    Toast.LENGTH_LONG,
                ).show()
            }
            return
        }
        settings.floatingBallEnabled = true
        ballEnabled = true
        if (!FloatingBallController.start(context)) {
            settings.floatingBallEnabled = false
            ballEnabled = false
            Toast.makeText(
                context,
                AppLocale.tr(context, "悬浮球启动失败，请检查悬浮层权限", "Failed to start floating ball; check overlay permission"),
                Toast.LENGTH_LONG,
            ).show()
        }
    }

    val overlayPermissionGranted = FloatingBallController.canDrawOverlays(context)
    LaunchedEffect(overlayPermissionToken, overlayPermissionGranted) {
        if (!overlayPermissionGranted && settings.floatingBallEnabled) {
            settings.floatingBallEnabled = false
            settings.floatingBallPeeked = false
            ballEnabled = false
            FloatingBallController.stop(context)
        } else if (overlayPermissionGranted && (settings.floatingBallEnabled || waitingForOverlayPermission)) {
            waitingForOverlayPermission = false
            ballEnabled = true
            settings.floatingBallEnabled = true
            FloatingBallController.start(context)
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(com.phoneai.convo.ui.settings.SettingsPagePadding),
        verticalArrangement = Arrangement.spacedBy(com.phoneai.convo.ui.settings.SettingsCardSpacing),
    ) {
        item {
            com.phoneai.convo.ui.settings.SettingsCard(
                title = tr("语言", "Language"),
                hint = tr(
                    "默认跟随系统：中文系统显示中文，其他语言默认显示英语。",
                    "Follows device language by default: Chinese on Chinese devices, English otherwise.",
                ),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        AppSettings.LANGUAGE_SYSTEM to tr("跟随系统", "System"),
                        AppSettings.LANGUAGE_EN to "English",
                        AppSettings.LANGUAGE_ZH to "简体中文",
                    ).forEach { (option, label) ->
                        FilterChip(
                            selected = AppLocale.mode == option,
                            onClick = { AppLocale.setLanguage(context, option) },
                            label = { Text(label) },
                        )
                    }
                }
            }
        }
        item {
            com.phoneai.convo.ui.settings.SettingsCard(
                title = tr("设备级助手行为", "Assistant Behavior"),
                hint = tr(
                    "悬浮球显示在其他应用上层，不启动主界面；点击进入时保留前台应用作为上下文。",
                    "The floating ball appears above other apps without opening the main UI; tapping it keeps the foreground app as context.",
                ),
            ) {
                com.phoneai.convo.ui.settings.SettingsSwitchRow(
                    title = tr("悬浮球", "Floating Ball"),
                    subtitle = when {
                        !overlayPermissionGranted -> tr("需要允许在其他应用上层显示", "Allow display over other apps")
                        ballEnabled -> tr("点击打开悬浮窗，长按半隐藏或关闭", "Tap to open the panel, long-press to hide or close")
                        else -> null
                    },
                    checked = ballEnabled,
                    onCheckedChange = { enabled ->
                        if (enabled) enableBallAfterPermissionCheck() else {
                            settings.floatingBallEnabled = false
                            settings.floatingBallPeeked = false
                            ballEnabled = false
                            FloatingBallController.stop(context)
                        }
                    },
                )
                com.phoneai.convo.ui.settings.SettingsSwitchRow(
                    title = tr("靠边自动半隐藏", "Auto-hide at Edge"),
                    subtitle = tr("拖到屏幕边缘自动隐藏四分之三", "Snap to the screen edge and hide three quarters"),
                    checked = autoHideAtEdge,
                    onCheckedChange = { enabled ->
                        autoHideAtEdge = enabled
                        settings.floatingBallAutoHideAtEdge = enabled
                        FloatingBallController.refresh(context)
                    },
                )
                if (!overlayPermissionGranted) {
                    Button(onClick = { enableBallAfterPermissionCheck() }) {
                        Text(tr("授予悬浮层权限", "Grant overlay permission"))
                    }
                }
            }
        }
        item {
            com.phoneai.convo.ui.settings.SettingsCard(title = tr("数据与附件", "Data & Attachments")) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(tr("附件管理", "Attachment Manager"), style = MaterialTheme.typography.bodyLarge)
                        Text(
                            tr("查看、删除或分享历史对话附件", "View, delete, or share attachments from past conversations"),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    OutlinedButton(onClick = { showAttachmentManager = true }) { Text(tr("打开", "Open")) }
                }
            }
        }
        item { com.phoneai.convo.ui.settings.DailyAccumulationSection(settings = settings) }
    }

}

@Composable
private fun CardSelectionOverlay(
    selected: Boolean,
    onToggle: () -> Unit,
    onLongPress: () -> Unit,
) {
    Box(
        Modifier
            .fillMaxSize()
            .clip(RoundedCornerShape(16.dp))
            .background(if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.14f) else Color.Transparent)
            .combinedClickable(
                onClick = onToggle,
                onLongClick = onLongPress,
            ),
    ) {
        if (selected) {
            Icon(
                Icons.Filled.Check,
                contentDescription = tr("已选择卡片", "Card selected"),
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.align(Alignment.TopStart).padding(6.dp),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LlmSettingsPage(
    settings: AppSettings,
    url: String,
    onUrlChange: (String) -> Unit,
    model: String,
    onModelChange: (String) -> Unit,
    apiKey: String,
    onApiKeyChange: (String) -> Unit,
    maxToolIterations: String,
    onMaxToolIterationsChange: (String) -> Unit,
    promptVersion: String,
    onPromptVersionChange: (String) -> Unit,
    apiProtocol: com.phoneai.convo.llm.ApiProtocol,
    onApiProtocolChange: (com.phoneai.convo.llm.ApiProtocol) -> Unit,
    compatibilityPluginId: String,
    onCompatibilityPluginIdChange: (String) -> Unit,
    maxOutputTokens: String,
    onMaxOutputTokensChange: (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var models by remember(url, apiKey, apiProtocol, compatibilityPluginId) { mutableStateOf(emptyList<String>()) }
    var modelsLoaded by remember(url, apiKey, apiProtocol, compatibilityPluginId) { mutableStateOf(false) }
    var modelsLoading by remember(url, apiKey, apiProtocol, compatibilityPluginId) { mutableStateOf(false) }
    var modelsError by remember(url, apiKey, apiProtocol, compatibilityPluginId) { mutableStateOf<String?>(null) }
    var modelMenuExpanded by remember { mutableStateOf(false) }
    var embeddingProvider by remember { mutableStateOf(settings.shortTermMemoryEmbeddingProvider) }
    var cloudEmbeddingUrl by remember { mutableStateOf(settings.shortTermMemoryCloudEmbeddingBaseUrl) }
    var cloudEmbeddingKey by remember { mutableStateOf(settings.shortTermMemoryCloudEmbeddingApiKey) }
    var cloudEmbeddingModel by remember { mutableStateOf(settings.shortTermMemoryCloudEmbeddingModel) }
    var confirmEmbeddingChange by remember { mutableStateOf(false) }
    var llmProfiles by remember { mutableStateOf(settings.llmProfiles) }
    var embeddingProfiles by remember { mutableStateOf(settings.embeddingProfiles) }
    var applyingEmbeddingChange by remember { mutableStateOf(false) }

    fun loadModels() {
        if (modelsLoading) return
        scope.launch {
            modelsLoading = true
            modelsError = null
            runCatching {
                LlmClient.fromProfile(context, settings.currentProfile().copy(
                    baseUrl = url.trim(), apiKey = apiKey.trim(), model = model.trim(),
                    apiProtocol = apiProtocol, compatibilityPluginId = compatibilityPluginId,
                )).listModels()
            }.onSuccess { result ->
                models = result
                modelsLoaded = true
            }.onFailure { error ->
                modelsLoaded = true
                modelsError = error.message ?: error.javaClass.simpleName
            }
            modelsLoading = false
        }
    }

    val query = model.trim()
    val matchingModels = models
        .filter { query.isBlank() || it.contains(query, ignoreCase = true) }
        .take(100)

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(com.phoneai.convo.ui.settings.SettingsPagePadding),
        verticalArrangement = Arrangement.spacedBy(com.phoneai.convo.ui.settings.SettingsCardSpacing),
    ) {
        item {
            com.phoneai.convo.ui.settings.SettingsCard(
                title = tr("LLM 连接", "LLM Connection"),
                hint = tr(
                    "模拟器访问宿主机用 10.0.2.2，真机用 PC 局域网 IP。",
                    "Use 10.0.2.2 from the emulator to reach the host; use your PC\'s LAN IP on a physical device.",
                ),
            ) {
                com.phoneai.convo.ui.settings.ModelProfilesEditor(
                    profiles = llmProfiles,
                    current = com.phoneai.convo.llm.ModelProfile(name = "", baseUrl = url.trim(), model = model.trim(), apiKey = apiKey.trim(),
                        maxToolIterations = maxToolIterations.toIntOrNull()?.coerceIn(1, 50) ?: AppSettings.DEFAULT_MAX_TOOL_ITERATIONS,
                        promptVersion = promptVersion, apiProtocol = apiProtocol,
                        compatibilityPluginId = compatibilityPluginId,
                        maxOutputTokens = maxOutputTokens.toIntOrNull() ?: 0),
                    onProfilesChange = { llmProfiles = it; settings.llmProfiles = it },
                    onLoad = {
                        onUrlChange(it.baseUrl)
                        onModelChange(it.model)
                        onApiKeyChange(it.apiKey)
                        onMaxToolIterationsChange(it.maxToolIterations.toString())
                        onPromptVersionChange(it.promptVersion)
                        onApiProtocolChange(it.apiProtocol)
                        onCompatibilityPluginIdChange(it.compatibilityPluginId)
                        onMaxOutputTokensChange(it.maxOutputTokens.toString())
                    },
                    applyHint = tr("载入后点顶部「保存」生效。", "Takes effect after tapping “Save” at the top."),
                )
                com.phoneai.convo.ui.settings.ConnectionExtensions(
                    protocol = apiProtocol, onProtocolChange = onApiProtocolChange,
                    pluginId = compatibilityPluginId, onPluginChange = onCompatibilityPluginIdChange,
                    maxOutputTokens = maxOutputTokens, onMaxOutputTokensChange = onMaxOutputTokensChange,
                    baseUrl = url, model = model, onBaseUrlChange = onUrlChange,
                )
                OutlinedTextField(
                    value = url,
                    onValueChange = onUrlChange,
                    label = { Text("API Base URL") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                ExposedDropdownMenuBox(
                    expanded = modelMenuExpanded,
                    onExpandedChange = { expanded ->
                        modelMenuExpanded = expanded
                        if (expanded && !modelsLoaded) loadModels()
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    OutlinedTextField(
                        value = model,
                        onValueChange = onModelChange,
                        label = { Text(tr("模型", "Model")) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().menuAnchor(MenuAnchorType.PrimaryEditable),
                        trailingIcon = {
                            ExposedDropdownMenuDefaults.TrailingIcon(expanded = modelMenuExpanded)
                        },
                    )
                    ExposedDropdownMenu(
                        expanded = modelMenuExpanded,
                        onDismissRequest = { modelMenuExpanded = false },
                        modifier = Modifier.heightIn(max = 320.dp),
                    ) {
                        when {
                            modelsLoading -> DropdownMenuItem(
                                text = { Text(tr("正在获取可用模型…", "Fetching available models…")) },
                                onClick = {},
                                enabled = false,
                            )
                            modelsError != null -> {
                                DropdownMenuItem(
                                    text = { Text(tr("获取失败：${modelsError}", "Fetch failed: ${modelsError}"), maxLines = 2, overflow = TextOverflow.Ellipsis) },
                                    onClick = {},
                                    enabled = false,
                                )
                                DropdownMenuItem(
                                    text = { Text(tr("重试", "Retry")) },
                                    onClick = { loadModels() },
                                )
                            }
                            matchingModels.isEmpty() -> DropdownMenuItem(
                                text = { Text(if (modelsLoaded) tr("没有匹配的模型", "No matching models") else tr("点击展开以获取模型列表", "Tap to expand and fetch the model list")) },
                                onClick = {},
                                enabled = false,
                            )
                            else -> matchingModels.forEach { modelId ->
                                DropdownMenuItem(
                                    text = { Text(modelId, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                    onClick = {
                                        onModelChange(modelId)
                                        modelMenuExpanded = false
                                    },
                                )
                            }
                        }
                    }
                }
                OutlinedTextField(
                    value = apiKey,
                    onValueChange = onApiKeyChange,
                    label = { Text(tr("API Key（本地服务可空）", "API Key (optional for local service)")) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth(),
                    visualTransformation = PasswordVisualTransformation(),
                )
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedTextField(
                        value = maxToolIterations,
                        onValueChange = onMaxToolIterationsChange,
                        label = { Text(tr("最大工具轮次", "Max tool rounds")) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f),
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(tr("提示词", "Prompt"), style = MaterialTheme.typography.labelMedium)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            FilterChip(
                                selected = promptVersion == AppSettings.PROMPT_VERSION_FULL,
                                onClick = { onPromptVersionChange(AppSettings.PROMPT_VERSION_FULL) },
                                label = { Text(tr("完整", "Full")) },
                            )
                            FilterChip(
                                selected = promptVersion == AppSettings.PROMPT_VERSION_LEAN,
                                onClick = { onPromptVersionChange(AppSettings.PROMPT_VERSION_LEAN) },
                                label = { Text(tr("精简", "Lean")) },
                            )
                        }
                    }
                }
                Text(
                    tr(
                        "精简版省约一半规则 token，适合强模型；完整版指令约束更细，适合弱模型。随配置存档。",
                        "Lean saves about half of the rule tokens and suits stronger models; Full gives more detailed constraints and suits weaker models. Stored with the profile.",
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        item {
            com.phoneai.convo.ui.settings.SettingsCard(
                title = tr("Embedding 模型（历史搜索）", "Embedding Model (History Search)"),
                hint = tr(
                    "云端模式会把对话文字发送到所配置的服务（工具、卡片和附件不发送）；本地模式全程留在设备上。",
                    "Cloud mode sends conversation text to the configured service (tools, cards, and attachments are not sent); Local mode stays entirely on-device.",
                ),
            ) {
                com.phoneai.convo.ui.settings.ModelProfilesEditor(
                    profiles = embeddingProfiles,
                    current = com.phoneai.convo.llm.ModelProfile(name = "", baseUrl = cloudEmbeddingUrl.trim(),
                        model = cloudEmbeddingModel.trim(), apiKey = cloudEmbeddingKey.trim(), provider = embeddingProvider),
                    onProfilesChange = { embeddingProfiles = it; settings.embeddingProfiles = it },
                    onLoad = {
                        embeddingProvider = it.provider
                        cloudEmbeddingUrl = it.baseUrl
                        cloudEmbeddingKey = it.apiKey
                        cloudEmbeddingModel = it.model
                    },
                    applyHint = tr("载入后点「应用并重建向量库」。", "Takes effect after tapping “Apply & Rebuild Vector Store”."),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = embeddingProvider == AppSettings.EMBEDDING_PROVIDER_LOCAL,
                        onClick = { embeddingProvider = AppSettings.EMBEDDING_PROVIDER_LOCAL },
                        label = { Text(tr("本地 EmbeddingGemma", "Local EmbeddingGemma")) },
                    )
                    FilterChip(
                        selected = embeddingProvider == AppSettings.EMBEDDING_PROVIDER_CLOUD,
                        onClick = { embeddingProvider = AppSettings.EMBEDDING_PROVIDER_CLOUD },
                        label = { Text(tr("云端兼容接口", "Cloud API")) },
                    )
                }
                if (embeddingProvider == AppSettings.EMBEDDING_PROVIDER_CLOUD) {
                    OutlinedTextField(
                        value = cloudEmbeddingUrl,
                        onValueChange = { cloudEmbeddingUrl = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text(tr("OpenAI 兼容 Base URL", "OpenAI-compatible Base URL")) },
                        placeholder = { Text("https://api.openai.com/v1") },
                        singleLine = true,
                    )
                    OutlinedTextField(
                        value = cloudEmbeddingModel,
                        onValueChange = { cloudEmbeddingModel = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text(tr("Embedding 模型", "Embedding Model")) },
                        placeholder = { Text("text-embedding-3-small") },
                        singleLine = true,
                    )
                    OutlinedTextField(
                        value = cloudEmbeddingKey,
                        onValueChange = { cloudEmbeddingKey = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text(tr("API Key（可留空）", "API Key (optional)")) },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                    )
                }
                Button(
                    onClick = { confirmEmbeddingChange = true },
                    enabled = !applyingEmbeddingChange && (
                        embeddingProvider == AppSettings.EMBEDDING_PROVIDER_LOCAL ||
                            (cloudEmbeddingUrl.isNotBlank() && cloudEmbeddingModel.isNotBlank())
                        ),
                ) { Text(if (applyingEmbeddingChange) tr("正在应用…", "Applying…") else tr("应用并重建向量库", "Apply & Rebuild Vector Store")) }
            }
        }

    }

    if (confirmEmbeddingChange) {
        AlertDialog(
            onDismissRequest = { confirmEmbeddingChange = false },
            title = { Text(tr("切换 Embedding 来源？", "Switch embedding source?")) },
            text = {
                Text(
                    tr(
                        "应用后会删除当前短期记忆向量数据库，并使用${if (embeddingProvider == AppSettings.EMBEDDING_PROVIDER_CLOUD) "云端接口" else "本地模型"}从原始对话完整重建。原始对话不会删除。",
                        "Applying will delete the current short-term memory vector database and fully rebuild it from the original conversations using ${if (embeddingProvider == AppSettings.EMBEDDING_PROVIDER_CLOUD) "the cloud API" else "the local model"}. The original conversations will not be deleted.",
                    ),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmEmbeddingChange = false
                    applyingEmbeddingChange = true
                    settings.shortTermMemoryEmbeddingProvider = embeddingProvider
                    settings.shortTermMemoryCloudEmbeddingBaseUrl = cloudEmbeddingUrl
                    settings.shortTermMemoryCloudEmbeddingApiKey = cloudEmbeddingKey
                    settings.shortTermMemoryCloudEmbeddingModel = cloudEmbeddingModel
                    WorkManager.getInstance(context.applicationContext)
                        .cancelUniqueWork(ShortTermMemoryIndexWorker.UNIQUE_WORK_NAME)
                    scope.launch {
                        withContext(Dispatchers.IO) { ShortTermMemoryStore.resetVectorDatabase(context) }
                        if (settings.shortTermMemoryEnabled) {
                            ShortTermMemoryIndexWorker.enqueueRebuild(context)
                        }
                        applyingEmbeddingChange = false
                        Toast.makeText(
                            context,
                            if (settings.shortTermMemoryEnabled) {
                                AppLocale.tr(context, "旧向量库已删除，正在后台完整重建", "Old vector database deleted; full rebuild is running in the background")
                            } else {
                                AppLocale.tr(context, "旧向量库已删除；启用短期记忆后可重建", "Old vector database deleted; rebuild after enabling short-term memory")
                            },
                            Toast.LENGTH_LONG,
                        ).show()
                    }
                }) { Text(tr("删除旧库并应用", "Delete Old Store and Apply")) }
            },
            dismissButton = { TextButton(onClick = { confirmEmbeddingChange = false }) { Text(tr("取消", "Cancel")) } },
        )
    }
}

@Composable
private fun McpSettingsPage(
    servers: List<McpServerConfig>,
    onServersChange: (List<McpServerConfig>) -> Unit,
) {
    var editing by remember { mutableStateOf<McpServerConfig?>(null) }
    var showBaseResources by remember { mutableStateOf(false) }

    if (showBaseResources) {
        BaseMcpResourceManagerDialog(onDismiss = { showBaseResources = false })
    }

    editing?.let { server ->
        McpServerConfigPage(
            initial = server,
            onCancel = { editing = null },
            onSave = { saved ->
                onServersChange(
                    if (servers.any { it.id == saved.id }) {
                        servers.map { if (it.id == saved.id) saved else it }
                    } else {
                        servers + saved
                    }
                )
                editing = null
            },
        )
        return
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(com.phoneai.convo.ui.settings.SettingsPagePadding),
        verticalArrangement = Arrangement.spacedBy(com.phoneai.convo.ui.settings.SettingsCardSpacing),
    ) {
        item {
            com.phoneai.convo.ui.settings.SettingsCard(
                title = "Base MCP",
                hint = tr("内置本地服务，提供日历、闹钟、应用控制等工具。", "Built-in local service providing calendar, alarm, app control, and other tools."),
                trailing = {
                    OutlinedButton(onClick = { showBaseResources = true }) { Text(tr("资源管理", "Manage Resources")) }
                },
            ) {}
        }
        item {
            com.phoneai.convo.ui.settings.SettingsCard(
                title = tr("外部 MCP 服务", "External MCP Servers"),
                hint = tr("Streamable HTTP 连接；修改后需保存并重连会话生效。", "Streamable HTTP connection; save and reconnect the session for changes to take effect."),
                trailing = {
                    TextButton(onClick = { editing = McpServerConfig.external("New MCP") }) { Text(tr("＋ 添加", "+ Add")) }
                },
            ) {}
        }
        items(servers, key = { it.id }) { server ->
            McpServerRow(
                server = server,
                onEnabledChange = { enabled ->
                    onServersChange(servers.map { if (it.id == server.id) it.copy(enabled = enabled) else it })
                },
                onConfigure = { editing = server },
                onDelete = {
                    if (!server.builtIn) {
                        onServersChange(servers.filterNot { it.id == server.id })
                    }
                },
            )
        }
    }
}

@Composable
private fun McpServerRow(
    server: McpServerConfig,
    onEnabledChange: (Boolean) -> Unit,
    onConfigure: () -> Unit,
    onDelete: () -> Unit,
) {
    Surface(
        tonalElevation = 1.dp,
        color = if (server.enabled) {
            MaterialTheme.colorScheme.surfaceVariant
        } else {
            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
        },
        shape = RoundedCornerShape(8.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier.padding(start = 12.dp, end = 8.dp, top = 12.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Switch(
                checked = server.enabled,
                onCheckedChange = onEnabledChange,
            )
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(server.alias, style = MaterialTheme.typography.titleMedium, maxLines = 1)
                Text(
                    "${if (server.enabled) tr("已启用", "Enabled") else tr("已关闭", "Disabled")} | ${mcpAuthLabel(server.authType, LocalContext.current)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (server.enabled) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    maxLines = 1,
                )
                Text(
                    server.url.ifBlank { tr("未配置 URI", "No URI configured") },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
            TextButton(onClick = onConfigure, contentPadding = PaddingValues(horizontal = 8.dp)) {
                Text(tr("配置", "Configure"))
            }
            TextButton(
                onClick = onDelete,
                enabled = !server.builtIn,
                contentPadding = PaddingValues(horizontal = 8.dp),
            ) {
                Text("X")
            }
        }
    }
}

private fun mcpAuthLabel(authType: String, context: Context): String = when (authType) {
    McpServerConfig.AUTH_HEADERS, "bearer", "api_key" -> "Header"
    McpServerConfig.AUTH_OAUTH -> "OAuth"
    else -> AppLocale.tr(context, "无认证", "No Auth")
}

@Composable
private fun McpServerConfigPage(
    initial: McpServerConfig,
    onCancel: () -> Unit,
    onSave: (McpServerConfig) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var alias by remember(initial.id) { mutableStateOf(initial.alias) }
    var uri by remember(initial.id) { mutableStateOf(initial.url) }
    var authType by remember(initial.id) {
        mutableStateOf(
            when (initial.authType) {
                "bearer", "api_key" -> McpServerConfig.AUTH_HEADERS
                else -> initial.authType.ifBlank { McpServerConfig.AUTH_NONE }
            },
        )
    }
    var headerRows by remember(initial.id) {
        mutableStateOf(
            when {
                initial.headers.isNotEmpty() -> initial.headers.entries.map { it.key to it.value }
                initial.authType == "bearer" && initial.apiKey.isNotBlank() ->
                    listOf("Authorization" to "Bearer ${initial.apiKey}")
                initial.authType == "api_key" && initial.apiKey.isNotBlank() ->
                    listOf("X-API-Key" to initial.apiKey)
                else -> listOf("" to "")
            },
        )
    }
    var authorizationUrl by remember(initial.id) { mutableStateOf(initial.oauth.authorizationUrl) }
    var tokenUrl by remember(initial.id) { mutableStateOf(initial.oauth.tokenUrl) }
    var clientId by remember(initial.id) { mutableStateOf(initial.oauth.clientId) }
    var clientSecret by remember(initial.id) { mutableStateOf(initial.oauth.clientSecret) }
    var scopes by remember(initial.id) { mutableStateOf(initial.oauth.scopes) }
    var redirectUri by remember(initial.id) {
        mutableStateOf(initial.oauth.redirectUri.ifBlank { "phoneai://oauth/callback" })
    }
    var extraConfig by remember(initial.id) { mutableStateOf(initial.extraConfigJson.ifBlank { "{}" }) }
    var enabled by remember(initial.id) { mutableStateOf(initial.enabled) }
    var advancedMode by remember(initial.id) { mutableStateOf(false) }
    var oauthStatus by remember(initial.id) { mutableStateOf("") }
    var expanded by remember(initial.id) { mutableStateOf(false) }
    var loadingInfo by remember(initial.id) { mutableStateOf(false) }
    var serverInfo by remember(initial.id) { mutableStateOf<McpServerInfo?>(null) }

    fun draft(): McpServerConfig =
        initial.copy(
            alias = alias.trim().ifBlank { if (initial.builtIn) "Base" else "MCP Server" },
            url = uri.trim(),
            authType = authType,
            apiKey = "",
            headers = headerRows
                .map { it.first.trim() to it.second }
                .filter { it.first.isNotBlank() && it.second.isNotBlank() }
                .toMap(),
            oauth = McpOAuthConfig(
                authorizationUrl = authorizationUrl.trim(),
                tokenUrl = tokenUrl.trim(),
                clientId = clientId.trim(),
                clientSecret = clientSecret,
                scopes = scopes.trim(),
                redirectUri = redirectUri.trim().ifBlank { "phoneai://oauth/callback" },
            ),
            extraConfigJson = extraConfig.trim().ifBlank { "{}" },
            enabled = enabled,
            builtIn = initial.builtIn,
        )

    fun loadInfo() {
        val config = draft().copy(enabled = true)
        if (config.url.isBlank()) {
            serverInfo = McpServerInfo(errors = listOf(AppLocale.tr(context, "请先填写 MCP URI", "Enter the MCP URI first")))
            return
        }
        scope.launch {
            loadingInfo = true
            serverInfo = withContext(Dispatchers.IO) {
                McpBridge(listOf(config), context).inspectServer(config)
            }
            loadingInfo = false
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(com.phoneai.convo.ui.settings.SettingsPagePadding),
        verticalArrangement = Arrangement.spacedBy(com.phoneai.convo.ui.settings.SettingsCardSpacing),
    ) {
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onCancel, contentPadding = PaddingValues(horizontal = 0.dp)) {
                    Text(tr("< 返回", "< Back"))
                }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = { onSave(draft()) }) {
                    Text(tr("完成", "Done"))
                }
            }
        }
        item {
            Text(tr("MCP 服务器别名", "MCP Server Alias"), style = MaterialTheme.typography.labelSmall)
            OutlinedTextField(alias, { alias = it }, singleLine = true, modifier = Modifier.fillMaxWidth())
        }
        item {
            Text("MCP URI", style = MaterialTheme.typography.labelSmall)
            OutlinedTextField(uri, { uri = it }, singleLine = true, modifier = Modifier.fillMaxWidth())
        }
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = enabled, onCheckedChange = { enabled = it })
                Text(tr("启用此 MCP 服务器", "Enable this MCP server"))
            }
        }
        item {
            Text(tr("身份验证方式", "Authentication"), style = MaterialTheme.typography.labelSmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(
                    McpServerConfig.AUTH_NONE to tr("无认证", "No Auth"),
                    McpServerConfig.AUTH_HEADERS to tr("自定义 Header", "Custom Headers"),
                    McpServerConfig.AUTH_OAUTH to tr("OAuth", "OAuth 2.0"),
                ).forEach { (value, label) ->
                    FilterChip(
                        selected = authType == value,
                        onClick = { authType = value },
                        label = { Text(label) },
                    )
                }
            }
        }
        if (authType == McpServerConfig.AUTH_HEADERS) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(tr("请求 Header", "Request Headers"), style = MaterialTheme.typography.labelSmall)
                    Text(
                        tr(
                            "支持 Authorization、X-API-Key、租户标识等任意字段。敏感值可使用 \${VAR} 形式，但 Android 不会自动读取 PC 环境变量。",
                            "Supports arbitrary fields such as Authorization, X-API-Key, and tenant identifiers. Sensitive values can use the \${VAR} form, but Android does not read PC environment variables automatically.",
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    headerRows.forEachIndexed { index, row ->
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            OutlinedTextField(
                                value = row.first,
                                onValueChange = { value ->
                                    headerRows = headerRows.toMutableList().also { it[index] = value to row.second }
                                },
                                label = { Text(tr("字段名", "Field Name")) },
                                singleLine = true,
                                modifier = Modifier.weight(0.9f),
                            )
                            OutlinedTextField(
                                value = row.second,
                                onValueChange = { value ->
                                    headerRows = headerRows.toMutableList().also { it[index] = row.first to value }
                                },
                                label = { Text(tr("值", "Value")) },
                                singleLine = true,
                                modifier = Modifier.weight(1.1f),
                            )
                            IconButton(
                                onClick = {
                                    headerRows = headerRows.toMutableList().also { it.removeAt(index) }
                                        .ifEmpty { mutableListOf("" to "") }
                                },
                            ) {
                                Icon(Icons.Default.Delete, contentDescription = tr("删除 Header", "Delete Header"))
                            }
                        }
                    }
                    OutlinedButton(onClick = { headerRows = headerRows + ("" to "") }) {
                        Text(tr("增加 Header", "Add Header"))
                    }
                }
            }
        }
        if (authType == McpServerConfig.AUTH_OAUTH) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(tr("OAuth 配置", "OAuth Settings"), style = MaterialTheme.typography.labelSmall)
                    Text(
                        tr(
                            "使用 Authorization Code + PKCE。授权完成后 Token 会加密保存在本机，不写入 MCP 配置 JSON。",
                            "Uses Authorization Code + PKCE. After authorization, the token is stored encrypted on this device and is not written to the MCP config JSON.",
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedTextField(
                        authorizationUrl,
                        { authorizationUrl = it },
                        label = { Text("Authorization URL") },
                        placeholder = { Text("https://login.example.com/oauth/authorize") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        tokenUrl,
                        { tokenUrl = it },
                        label = { Text("Token URL") },
                        placeholder = { Text("https://login.example.com/oauth/token") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        clientId,
                        { clientId = it },
                        label = { Text("Client ID") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        clientSecret,
                        { clientSecret = it },
                        label = { Text(tr("Client Secret（公共客户端可留空）", "Client Secret (optional for public clients)")) },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        scopes,
                        { scopes = it },
                        label = { Text(tr("Scopes（空格分隔）", "Scopes (space-separated)")) },
                        placeholder = { Text("openid profile") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        redirectUri,
                        { redirectUri = it },
                        label = { Text(tr("回调 URI", "Redirect URI")) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Button(
                            onClick = {
                                oauthStatus = AppLocale.tr(context, "正在打开浏览器授权…", "Opening browser for authorization…")
                                McpOAuthCoordinator.start(context, draft()) { result ->
                                    oauthStatus = result.fold(
                                        onSuccess = { AppLocale.tr(context, "OAuth 授权成功，可保存并连接", "OAuth authorized; you can save and connect") },
                                        onFailure = { AppLocale.tr(context, "OAuth 授权失败：${it.message}", "OAuth authorization failed: ${it.message}") },
                                    )
                                }.onFailure { oauthStatus = AppLocale.tr(context, "无法开始 OAuth：${it.message}", "Unable to start OAuth: ${it.message}") }
                            },
                            enabled = authorizationUrl.isNotBlank() && tokenUrl.isNotBlank() && clientId.isNotBlank(),
                        ) { Text(tr("开始 OAuth 授权", "Start OAuth Authorization")) }
                        if (oauthStatus.isNotBlank()) {
                            Text(
                                oauthStatus,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (
                                    oauthStatus.contains("失败") || oauthStatus.contains("无法") ||
                                        oauthStatus.contains("failed", ignoreCase = true) ||
                                        oauthStatus.contains("Unable", ignoreCase = true)
                                ) {
                                    MaterialTheme.colorScheme.error
                                } else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(start = 8.dp),
                            )
                        }
                    }
                }
            }
        }
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(tr("高级配置", "Advanced Settings"), style = MaterialTheme.typography.labelSmall)
                    Text(
                        tr(
                            "像 Claude Code / Codex 一样直接编辑 MCP 扩展参数。Android 当前执行 Streamable HTTP，不执行本地 stdio 命令。",
                            "Edit extended MCP parameters directly like Claude Code / Codex. Android currently runs Streamable HTTP and does not run local stdio commands.",
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(checked = advancedMode, onCheckedChange = { advancedMode = it })
            }
        }
        if (advancedMode) {
            item {
                OutlinedTextField(
                    extraConfig,
                    { extraConfig = it },
                    label = { Text(tr("扩展 MCP 配置 JSON", "Extended MCP Config JSON")) },
                    placeholder = { Text("{\"headers\":{\"X-Tenant-Id\":\"demo\"}}") },
                    minLines = 6,
                    maxLines = 14,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    tr(
                        "支持的扩展字段：headers、oauth.authorizationUrl、oauth.tokenUrl、oauth.clientId、oauth.clientSecret、oauth.scopes、oauth.redirectUri。OAuth 参数仍建议使用上面的图形化表单，避免敏感信息误写入 JSON。",
                        "Supported extended fields: headers, oauth.authorizationUrl, oauth.tokenUrl, oauth.clientId, oauth.clientSecret, oauth.scopes, oauth.redirectUri. Using the form above for OAuth parameters is still recommended to avoid accidentally writing sensitive data into JSON.",
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
        }
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    tr("MCP Server信息", "MCP Server Info"),
                    color = MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.titleSmall,
                )
                Spacer(Modifier.weight(1f))
                TextButton(onClick = {
                    expanded = !expanded
                    if (expanded && serverInfo == null) loadInfo()
                }) {
                    Text(if (expanded) tr("折叠", "Collapse") else tr("展开", "Expand"))
                }
            }
        }
        if (expanded) {
            item {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    OutlinedButton(onClick = { loadInfo() }, enabled = !loadingInfo) {
                        Text(if (loadingInfo) tr("读取中", "Loading") else tr("刷新", "Refresh"))
                    }
                }
            }
            val info = serverInfo
            if (info == null && loadingInfo) {
                item { Text(tr("正在读取 MCP 能力...", "Reading MCP capabilities..."), color = MaterialTheme.colorScheme.onSurfaceVariant) }
            } else if (info != null) {
                item { McpInfoSection("MCP Skills", info.skills) }
                item { McpInfoSection("MCP Resource", info.resources + info.resourceTemplates) }
                item { McpInfoSection("MCP Tools", info.tools) }
                item { McpInfoSection("MCP Prompt", info.prompts) }
                if (info.errors.isNotEmpty()) {
                    item { McpInfoSection(tr("读取错误", "Read Errors"), info.errors) }
                }
            }
        }
    }
}

@Composable
private fun McpInfoSection(title: String, values: List<String>) {
    Column(Modifier.fillMaxWidth()) {
        Text(title, style = MaterialTheme.typography.titleSmall)
        Surface(
            color = MaterialTheme.colorScheme.surfaceVariant,
            shape = RoundedCornerShape(8.dp),
            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
        ) {
            if (values.isEmpty()) {
                Text(
                    tr("暂无", "None"),
                    modifier = Modifier.padding(12.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                )
            } else {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    values.forEach { value ->
                        Text(value, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}

@Composable
private fun MemorySettingsPage(onCompressionStarted: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings = remember { AppSettings(context) }
    val cloudEmbedding = settings.shortTermMemoryEmbeddingProvider == AppSettings.EMBEDDING_PROVIDER_CLOUD
    val memories = remember { mutableStateListOf<MemoryEntry>() }
    var newMemory by remember { mutableStateOf("") }
    var editing by remember { mutableStateOf<MemoryEntry?>(null) }
    var editText by remember { mutableStateOf("") }
    var statusText by remember { mutableStateOf("") }
    var shortMemoryEnabled by remember { mutableStateOf(settings.shortTermMemoryEnabled) }
    var shortMemoryTopK by remember { mutableStateOf(settings.shortTermMemoryTopK.toString()) }
    var shortMemorySimilarity by remember { mutableStateOf(settings.shortTermMemoryMinSimilarity.toString()) }
    var shortMemoryMaxTokens by remember { mutableStateOf(settings.shortTermMemoryMaxReferenceTokens.toString()) }
    var activeMemoryMode by remember { mutableStateOf(settings.activeMemoryMode) }
    var ragStats by remember { mutableStateOf<ShortTermMemoryStore.Stats?>(null) }
    var downloadingModel by remember { mutableStateOf(false) }
    var showModelDownloadDialog by remember { mutableStateOf(false) }
    var confirmModelDelete by remember { mutableStateOf(false) }
    var huggingFaceToken by remember { mutableStateOf("") }
    val defaultLatencyTestQuery = tr(
        "帮我回忆之前讨论过的自动短期记忆方案",
        "Help me recall the automatic short-term memory plan discussed earlier",
    )
    var latencyTestQuery by remember { mutableStateOf(defaultLatencyTestQuery) }
    var runningLatencyTest by remember { mutableStateOf(false) }
    var latencyReport by remember { mutableStateOf(emptyList<String>()) }
    var memoriesLoaded by remember { mutableStateOf(false) }
    val rebuildWorkInfos by remember(context) {
        WorkManager.getInstance(context.applicationContext)
            .getWorkInfosForUniqueWorkLiveData(ShortTermMemoryIndexWorker.UNIQUE_WORK_NAME)
    }.observeAsState(emptyList())
    // Prefer the active request when a previous completed unique-work record
    // is still present; otherwise show the newest terminal result.
    val rebuildWorkInfo = rebuildWorkInfos.firstOrNull { !it.state.isFinished }
        ?: rebuildWorkInfos.lastOrNull()
    val rebuildingRag = rebuildWorkInfo?.state in setOf(
        WorkInfo.State.ENQUEUED,
        WorkInfo.State.RUNNING,
        WorkInfo.State.BLOCKED,
    )

    fun startBackgroundSync() {
        ShortTermMemoryIndexWorker.enqueueIncremental(context)
        statusText = AppLocale.tr(context, "正在后台检查新增对话，只会补充缺失索引", "Checking for new conversations in the background; only missing index entries will be added")
    }

    fun startBackgroundRebuild() {
        ShortTermMemoryIndexWorker.enqueueRebuild(context)
        statusText = AppLocale.tr(context, "已启动完整后台重建，可以离开此页面", "Full background rebuild started; you can leave this page")
    }

    fun reload() {
        scope.launch {
            val loaded = withContext(Dispatchers.IO) { MemoryStore.list(context) }
            memories.clear()
            memories.addAll(loaded)
            memoriesLoaded = true
        }
    }

    fun reloadRagStats() {
        scope.launch(Dispatchers.IO) {
            val stats = runCatching { ShortTermMemoryStore.stats(context) }.getOrNull()
            withContext(kotlinx.coroutines.Dispatchers.Main) { ragStats = stats }
        }
    }

    LaunchedEffect(Unit) { reload(); reloadRagStats() }
    LaunchedEffect(Unit) {
        if (BuildConfig.EMBEDDING_LATENCY_TEST) {
            latencyReport = withContext(Dispatchers.IO) {
                EmbeddingLatencyTrace.snapshot(context)
            }
        }
    }
    LaunchedEffect(
        rebuildWorkInfo?.progress?.getInt(ShortTermMemoryIndexWorker.PROGRESS_COMPLETED, -1),
    ) {
        if (rebuildingRag) reloadRagStats()
    }
    LaunchedEffect(rebuildWorkInfo?.state) {
        if (rebuildWorkInfo?.state?.isFinished == true) reloadRagStats()
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(com.phoneai.convo.ui.settings.SettingsPagePadding),
        verticalArrangement = Arrangement.spacedBy(com.phoneai.convo.ui.settings.SettingsCardSpacing),
    ) {
        if (BuildConfig.EMBEDDING_LATENCY_TEST) {
            item(key = "embedding-latency") {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                tonalElevation = 2.dp,
                color = MaterialTheme.colorScheme.secondaryContainer,
                shape = RoundedCornerShape(10.dp),
            ) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(tr("Embedding 延迟测试版", "Embedding Latency Test Build"), style = MaterialTheme.typography.titleMedium)
                    Text(
                        tr(
                            "该 APK 覆盖当前 Debug 版安装并保留其模型、对话和索引数据。记录主动搜索中的查询向量、SQLite 余弦检索、LLM 请求、整轮完成和回复后入库耗时。",
                            "This APK installs over the current Debug build and keeps its models, conversations, and index data. It records query embedding, SQLite cosine search, LLM request, full turn completion, and post-reply indexing timings for active searches.",
                        ),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    OutlinedTextField(
                        value = latencyTestQuery,
                        onValueChange = { latencyTestQuery = it.take(500) },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text(tr("本地检索基准文本", "Local Search Benchmark Text")) },
                        minLines = 2,
                        maxLines = 4,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                runningLatencyTest = true
                                scope.launch {
                                    val result = runCatching {
                                        ShortTermMemoryStore.benchmarkSearch(
                                            context = context,
                                            queryText = latencyTestQuery,
                                            recentRoundLimit = null,
                                            topK = shortMemoryTopK.toIntOrNull() ?: 3,
                                            minSimilarity = shortMemorySimilarity.toFloatOrNull() ?: AppSettings.DEFAULT_SHORT_TERM_MEMORY_MIN_SIMILARITY,
                                            maxReferenceTokens = shortMemoryMaxTokens.toIntOrNull() ?: 2048,
                                            repetitions = 5,
                                        )
                                    }
                                    statusText = result.fold(
                                        onSuccess = {
                                            AppLocale.tr(
                                                context,
                                                "检索基准完成：5 次共 ${it.totalMs}ms，平均 ${it.averageMs}ms",
                                                "Benchmark complete: 5 runs total ${it.totalMs}ms, average ${it.averageMs}ms",
                                            )
                                        },
                                        onFailure = { AppLocale.tr(context, "检索基准失败：${it.message}", "Benchmark failed: ${it.message}") },
                                    )
                                    latencyReport = withContext(Dispatchers.IO) {
                                        EmbeddingLatencyTrace.snapshot(context)
                                    }
                                    runningLatencyTest = false
                                }
                            },
                            enabled = !runningLatencyTest && latencyTestQuery.isNotBlank() && ragStats?.modelAvailable == true,
                        ) { Text(if (runningLatencyTest) tr("测试中…", "Testing…") else tr("连续测试 5 次", "Run 5 Tests")) }
                        OutlinedButton(onClick = {
                            scope.launch {
                                latencyReport = withContext(Dispatchers.IO) {
                                    EmbeddingLatencyTrace.snapshot(context)
                                }
                            }
                        }) {
                            Text(tr("刷新记录", "Refresh Records"))
                        }
                        OutlinedButton(onClick = {
                            EmbeddingLatencyTrace.clear(context)
                            latencyReport = emptyList()
                        }) { Text(tr("清空", "Clear")) }
                    }
                    Text(
                        tr(
                            "记录说明：query_embedding 是向量推理或云端请求；memory_search 包含 SQLite 余弦检索；llm_request 是模型服务耗时。",
                            "Notes: query_embedding is vector inference or a cloud request; memory_search covers SQLite cosine search; llm_request is model service time.",
                        ),
                        style = MaterialTheme.typography.labelSmall,
                    )
                    SelectionContainer {
                        Text(
                            latencyReport.take(16).joinToString("\n").ifBlank { tr("暂无测试记录", "No test records yet") },
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                }
            }
            }
        }
        item(key = "history-search-settings") {
            com.phoneai.convo.ui.settings.HistorySearchSettings(settings)
        }
        item(key = "history-vector-index") {
        com.phoneai.convo.ui.settings.SettingsCard(
            title = tr("历史向量索引", "History Vector Index"),
            hint = tr(
                "自动为新对话文字建立索引（工具、卡片、附件不入库）；关闭不删除旧索引。云端模式会发送对话文字。",
                "Automatically index new conversation text (tools, cards, and attachments are not indexed); turning it off does not delete existing indexes. Cloud mode sends conversation text.",
            ),
        ) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(tr("自动建立索引", "Auto-build Index"), style = MaterialTheme.typography.bodyLarge)
                    }
                    Switch(
                        checked = shortMemoryEnabled,
                        onCheckedChange = { enabled ->
                            if (enabled && ragStats?.modelAvailable != true) {
                                statusText = if (cloudEmbedding) {
                                    AppLocale.tr(context, "请先在模型设置配置云端 Embedding", "Configure cloud embedding in Models settings first")
                                } else {
                                    AppLocale.tr(context, "请先手动下载 EmbeddingGemma 模型", "Download the EmbeddingGemma model manually first")
                                }
                                if (!cloudEmbedding) showModelDownloadDialog = true
                            } else {
                                shortMemoryEnabled = enabled
                                settings.shortTermMemoryEnabled = enabled
                            }
                            if (enabled && ragStats?.modelAvailable == true) {
                                startBackgroundSync()
                            }
                        },
                        enabled = !rebuildingRag,
                    )
                }
                ShortTermMemoryRebuildProgress(rebuildWorkInfo)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = shortMemoryTopK,
                        onValueChange = { value ->
                            shortMemoryTopK = value.filter(Char::isDigit).take(2)
                            shortMemoryTopK.toIntOrNull()?.let { settings.shortTermMemoryTopK = it }
                        },
                        modifier = Modifier.weight(1f),
                        label = { Text(tr("最多结果", "Max Results")) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    )
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = shortMemorySimilarity,
                        onValueChange = { value ->
                            shortMemorySimilarity = value.filter { it.isDigit() || it == '.' }.take(4)
                            shortMemorySimilarity.toFloatOrNull()?.let { settings.shortTermMemoryMinSimilarity = it }
                        },
                        modifier = Modifier.weight(1f),
                        label = { Text(tr("最低余弦分数", "Min Cosine Score")) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    )
                    OutlinedTextField(
                        value = shortMemoryMaxTokens,
                        onValueChange = { value ->
                            shortMemoryMaxTokens = value.filter(Char::isDigit).take(4)
                            shortMemoryMaxTokens.toIntOrNull()?.let { settings.shortTermMemoryMaxReferenceTokens = it }
                        },
                        modifier = Modifier.weight(1f),
                        label = { Text(tr("最大参考 token", "Max Reference Tokens")) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    )
                }
                Text(
                    if (cloudEmbedding) {
                        tr(
                            "模型：${settings.shortTermMemoryCloudEmbeddingModel} | 向量维度：${ragStats?.vectorDimension?.toString() ?: "等待首次返回"}（云端原始维度）",
                            "Model: ${settings.shortTermMemoryCloudEmbeddingModel} | Vector dimension: ${ragStats?.vectorDimension?.toString() ?: "Waiting for first response"} (raw cloud dimension)",
                        )
                    } else {
                        tr(
                            "模型：EmbeddingGemma 300M | 向量维度：768（使用模型完整输出并归一化）",
                            "Model: EmbeddingGemma 300M | Vector dimension: 768 (full model output, normalized)",
                        )
                    },
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(tr("存储：SQLite | 查询：余弦相似度 | 当前索引：${ragStats?.indexedRounds ?: 0} 轮", "Storage: SQLite | Search: cosine similarity | Current index: ${ragStats?.indexedRounds ?: 0} rounds"), style = MaterialTheme.typography.bodySmall)
                Text(
                    if (ragStats?.modelAvailable == true) {
                        val sizeMiB = (ragStats?.modelBytes ?: 0L) / (1024.0 * 1024.0)
                        tr(
                            "模型资源：${ragStats?.modelSource}${if (sizeMiB > 0) " | %.1f MiB".format(sizeMiB) else ""}",
                            "Model resource: ${ragStats?.modelSource}${if (sizeMiB > 0) " | %.1f MiB".format(sizeMiB) else ""}",
                        )
                    } else if (rebuildingRag && rebuildWorkInfo?.progress
                            ?.getString(ShortTermMemoryIndexWorker.PROGRESS_STAGE) in setOf(
                            ShortTermMemoryIndexWorker.STAGE_INDEXING,
                            ShortTermMemoryIndexWorker.STAGE_COMPLETE,
                        )
                    ) {
                        tr("模型资源：后台索引任务已加载", "Model resource: loaded by the background indexing task")
                    } else if (ragStats == null) {
                        tr("模型资源：正在检测…", "Model resource: detecting…")
                    } else {
                        tr("模型资源：未安装（需 Hugging Face 授权）", "Model resource: not installed (Hugging Face license required)")
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = when {
                        ragStats?.modelAvailable == true || rebuildingRag -> MaterialTheme.colorScheme.primary
                        ragStats == null -> MaterialTheme.colorScheme.onSurfaceVariant
                        else -> MaterialTheme.colorScheme.error
                    },
                )
                if (!cloudEmbedding) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { showModelDownloadDialog = true },
                            enabled = !downloadingModel && !rebuildingRag,
                        ) { Text(if (downloadingModel) tr("下载中…", "Downloading…") else tr("手动下载模型", "Download Model Manually")) }
                        OutlinedButton(
                            onClick = { confirmModelDelete = true },
                            enabled = ragStats?.canDeleteModel == true && !downloadingModel && !rebuildingRag,
                        ) { Text(tr("删除模型", "Delete Model")) }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { startBackgroundSync() },
                        enabled = !rebuildingRag && !downloadingModel && ragStats?.modelAvailable == true,
                    ) { Text(tr("增量索引", "Incremental Index")) }
                    OutlinedButton(
                        onClick = { startBackgroundRebuild() },
                        enabled = !rebuildingRag && !downloadingModel && ragStats?.modelAvailable == true,
                    ) { Text(if (rebuildingRag) tr("后台建立中…", "Building in background…") else tr("重建索引", "Rebuild Index")) }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            statusText = AppLocale.tr(context, "正在清空短期记忆向量数据库…", "Clearing short-term memory vector database…")
                            scope.launch {
                                withContext(Dispatchers.IO) { ShortTermMemoryStore.clear(context) }
                                statusText = AppLocale.tr(context, "已清空短期记忆向量数据库", "Short-term memory vector database cleared")
                                reloadRagStats()
                            }
                        },
                        enabled = !rebuildingRag && !downloadingModel,
                    ) { Text(tr("清空数据库", "Clear Database")) }
                }
            }
        }
        }
        if (statusText.isNotBlank()) {
            item(key = "memory-status") {
                Text(statusText, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelSmall)
            }
        }
        item(key = "active-memory") {
        com.phoneai.convo.ui.settings.SettingsCard(
            title = tr("Active Memory 工作记忆", "Active Memory"),
            hint = tr(
                "LLM 把相关历史用自己的话概括为当前会话的工作记忆（不复制原文）；不同模式的数据互不覆盖。",
                "The LLM summarizes relevant history in its own words as working memory for the current session (without copying originals); data from different modes do not overwrite each other.",
            ),
        ) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    listOf(
                        "off" to tr("关闭", "Off"),
                        "bullets" to tr("逐条要点", "Bullet Points"),
                        "paragraph" to tr("整段文字", "Paragraph"),
                    ).forEach { (mode, label) ->
                        FilterChip(
                            selected = activeMemoryMode == mode,
                            onClick = {
                                activeMemoryMode = mode
                                settings.activeMemoryMode = mode
                            },
                            label = { Text(label) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                Text(
                    when (activeMemoryMode) {
                        "bullets" -> tr("逐条要点：使用独立 ID 增加、修改和删除每条工作记忆。", "Bullet Points: add, edit, and delete each working memory item using a separate ID.")
                        "paragraph" -> tr("整段文字：通过精确 old_text → new_text 替换实现追加、修改和删除。", "Paragraph: append, edit, and delete via exact old_text → new_text replacement.")
                        else -> tr("关闭：不向系统提示词注入 Active Memory，也不提供相关工具。", "Off: Active Memory is not injected into the system prompt and related tools are unavailable.")
                    },
                    style = MaterialTheme.typography.labelSmall,
                )
            }
        }
        }
        item(key = "recent-summary") {
            com.phoneai.convo.ui.settings.RecentSummarySection()
        }
        item(key = "long-term-memory") {
        com.phoneai.convo.ui.settings.SettingsCard(
            title = tr("长期记忆管理", "Long-Term Memory"),
            hint = tr(
                "共 ${MemoryStore.maxEntries()} 条、每条 ≤100 字；「压缩记忆」会新开会话展示完整整理过程。",
                "Up to ${MemoryStore.maxEntries()} entries, each ≤100 characters; “Compress Memory” opens a new conversation showing the full curation process.",
            ),
        ) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                value = newMemory,
                onValueChange = { newMemory = it.take(100) },
                modifier = Modifier.weight(1f),
                singleLine = false,
                maxLines = 3,
                placeholder = { Text(tr("新增记忆", "New Memory")) },
                supportingText = { Text("${newMemory.length}/100") },
            )
            Button(onClick = {
                val content = newMemory
                scope.launch {
                    val shouldCompress = memories.size >= MemoryStore.maxEntries()
                    statusText = if (shouldCompress) AppLocale.tr(context, "记忆已满，请先点击压缩记忆，在整理会话完成后再添加。", "Memory is full; tap Compress Memory first and add again after the curation conversation finishes.") else ""
                    try {
                        if (shouldCompress) return@launch
                        val saved = MemoryStore.add(context, content)
                        if (saved == null) {
                            statusText = AppLocale.tr(context, "保存失败：记忆已满或内容不符合限制", "Save failed: memory is full or content violates the limits")
                            return@launch
                        }
                        newMemory = ""
                        reload()
                        statusText = AppLocale.tr(context, "已保存", "Saved")
                    } catch (e: Exception) {
                        Log.e(TAG, "MemorySettingsPage.add failed: ${e.message}", e)
                        statusText = AppLocale.tr(context, "保存失败：${e.message ?: "LLM 不可用"}", "Save failed: ${e.message ?: "LLM unavailable"}")
                    }
                }
            }, enabled = newMemory.isNotBlank()) { Text(tr("添加", "Add")) }
        }
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                tr("${memories.size}/${MemoryStore.maxEntries()} 条", "${memories.size}/${MemoryStore.maxEntries()} entries"),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.labelMedium,
            )
            Spacer(Modifier.weight(1f))
            OutlinedButton(
                onClick = {
                    try {
                        SharedAgent.startMemoryCompression(context)
                        onCompressionStarted()
                    } catch (e: Exception) {
                        statusText = AppLocale.tr(context, "无法开始整理：${e.message ?: "LLM 不可用"}", "Unable to start curation: ${e.message ?: "LLM unavailable"}")
                    }
                },
                enabled = memories.size > 1,
            ) { Text(tr("压缩记忆（新会话）", "Compress Memory (New Conversation)")) }
        }
        Spacer(Modifier.height(8.dp))
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!memoriesLoaded && memories.isEmpty()) {
                Text(tr("正在加载记忆…", "Loading memories…"), color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else if (memories.isEmpty()) {
                Text(tr("暂无记忆", "No memories yet"), color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else memories.groupBy { it.metadata.category }.forEach { (category, group) ->
                Text(
                    when (category) {
                        "profile" -> tr("个人信息", "Profile")
                        "preference" -> tr("兴趣与偏好", "Preferences")
                        "workflow" -> tr("可复用工作流", "Workflows")
                        else -> tr("其他长期事实", "Other Facts")
                    },
                    style = MaterialTheme.typography.titleSmall,
                )
                group.forEach { memory ->
                com.phoneai.convo.ui.settings.MemoryEvidenceDetails(memory, onChanged = { reload() })
                MemoryRow(
                    memory = memory,
                    onEdit = {
                        editing = memory
                        editText = memory.content
                    },
                    onDelete = {
                        MemoryStore.delete(context, memory.id)
                        reload()
                    },
                )
            }
        }
        }
        }
        }
        }
    }

    val editingMemory = editing
    if (editingMemory != null) {
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text(tr("编辑记忆", "Edit Memory")) },
            text = {
                OutlinedTextField(
                    value = editText,
                    onValueChange = { editText = it.take(100) },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 3,
                    maxLines = 5,
                    supportingText = { Text("${editText.length}/100") },
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    MemoryStore.update(context, editingMemory.id, editText)
                    editing = null
                    reload()
                }) { Text(tr("保存", "Save")) }
            },
            dismissButton = {
                TextButton(onClick = { editing = null }) { Text(tr("取消", "Cancel")) }
            },
        )
    }

    if (showModelDownloadDialog) {
        AlertDialog(
            onDismissRequest = { if (!downloadingModel) showModelDownloadDialog = false },
            title = { Text(tr("手动下载 EmbeddingGemma", "Download EmbeddingGemma Manually")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        tr(
                            "模型约 188 MB。请先在官方页面接受模型许可，再输入具有读取权限的 Hugging Face Token。Token 仅用于本次下载，不会保存。",
                            "The model is about 188 MB. Accept the model license on the official page first, then enter a Hugging Face Token with read permission. The token is used only for this download and is not saved.",
                        ),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    OutlinedTextField(
                        value = huggingFaceToken,
                        onValueChange = { huggingFaceToken = it.trim().take(256) },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Hugging Face Read Token") },
                        placeholder = { Text("hf_…") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        enabled = !downloadingModel,
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val token = huggingFaceToken
                        showModelDownloadDialog = false
                        downloadingModel = true
                        statusText = AppLocale.tr(context, "正在下载 EmbeddingGemma 模型和 tokenizer（约 188 MB）…", "Downloading EmbeddingGemma model and tokenizer (about 188 MB)…")
                        scope.launch {
                            try {
                                val result = ShortTermMemoryStore.downloadModel(context, token)
                                statusText = AppLocale.tr(
                                    context,
                                    "模型下载完成：%.1f MiB".format(result.bytes / (1024.0 * 1024.0)),
                                    "Model download complete: %.1f MiB".format(result.bytes / (1024.0 * 1024.0)),
                                )
                                reloadRagStats()
                                if (shortMemoryEnabled) {
                                    startBackgroundSync()
                                }
                            } catch (error: Exception) {
                                statusText = AppLocale.tr(context, "模型下载失败：${error.message ?: "未知错误"}", "Model download failed: ${error.message ?: "Unknown error"}")
                            } finally {
                                huggingFaceToken = ""
                                downloadingModel = false
                            }
                        }
                    },
                    enabled = huggingFaceToken.isNotBlank() && !downloadingModel,
                ) { Text(tr("开始下载", "Start Download")) }
            },
            dismissButton = {
                Row {
                    TextButton(
                        onClick = {
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(ShortTermMemoryStore.MODEL_PAGE_URL)))
                        },
                    ) { Text(tr("打开许可页面", "Open License Page")) }
                    TextButton(onClick = { showModelDownloadDialog = false; huggingFaceToken = "" }) { Text(tr("取消", "Cancel")) }
                }
            },
        )
    }

    if (confirmModelDelete) {
        AlertDialog(
            onDismissRequest = { confirmModelDelete = false },
            title = { Text(tr("删除本地模型？", "Delete local model?")) },
            text = { Text(tr("将同时删除 EmbeddingGemma 模型、tokenizer 和全部短期记忆向量数据库，以释放本地空间。原始对话不会被删除。", "This will also delete the EmbeddingGemma model, tokenizer, and all short-term memory vector databases to free local space. Original conversations will not be deleted.")) },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmModelDelete = false
                        statusText = AppLocale.tr(context, "正在删除模型和向量数据库…", "Deleting model and vector databases…")
                        scope.launch {
                            val freed = withContext(Dispatchers.IO) {
                                ShortTermMemoryStore.deleteDownloadedModel(context)
                            }
                            settings.shortTermMemoryEnabled = false
                            shortMemoryEnabled = false
                            statusText = AppLocale.tr(
                                context,
                                "已删除模型和向量数据库，释放 %.1f MiB".format(freed / (1024.0 * 1024.0)),
                                "Deleted model and vector databases, freed %.1f MiB".format(freed / (1024.0 * 1024.0)),
                            )
                            reloadRagStats()
                        }
                    },
                ) { Text(tr("删除", "Delete")) }
            },
            dismissButton = { TextButton(onClick = { confirmModelDelete = false }) { Text(tr("取消", "Cancel")) } },
        )
    }
}

@Composable
private fun ShortTermMemoryRebuildProgress(workInfo: WorkInfo?) {
    if (workInfo == null) return
    val completed = workInfo.progress.getInt(ShortTermMemoryIndexWorker.PROGRESS_COMPLETED, 0)
    val total = workInfo.progress.getInt(ShortTermMemoryIndexWorker.PROGRESS_TOTAL, 0)
    val stage = workInfo.progress.getString(ShortTermMemoryIndexWorker.PROGRESS_STAGE).orEmpty()
    val mode = workInfo.progress.getString(ShortTermMemoryIndexWorker.PROGRESS_MODE)
        ?: workInfo.outputData.getString(ShortTermMemoryIndexWorker.OUTPUT_MODE)
        ?: ShortTermMemoryIndexWorker.MODE_INCREMENTAL
    val incremental = mode == ShortTermMemoryIndexWorker.MODE_INCREMENTAL
    val message = when (workInfo.state) {
        WorkInfo.State.ENQUEUED, WorkInfo.State.BLOCKED ->
            tr("后台索引检查已排队，可以离开此页面", "Background index check queued; you can leave this page")
        WorkInfo.State.RUNNING -> when {
            stage == ShortTermMemoryIndexWorker.STAGE_CHECKING ->
                tr("正在检查尚未索引的文字对话轮次…可以离开此页面", "Checking text conversation rounds not yet indexed… you can leave this page")
            total > 0 -> {
                val percent = (completed * 100 / total).coerceIn(0, 100)
                val actionZh = if (incremental) "补充索引" else "重建索引"
                val actionEn = if (incremental) "adding to the index" else "rebuilding the index"
                tr(
                    "正在后台$actionZh：$completed/$total（$percent%）。可以离开此页面，任务会继续运行",
                    "Background $actionEn: $completed/$total ($percent%). You can leave this page; the task will continue running",
                )
            }
            else -> tr("正在后台准备索引…可以离开此页面", "Preparing background indexing… you can leave this page")
        }
        WorkInfo.State.SUCCEEDED -> {
            val indexed = workInfo.outputData.getInt(ShortTermMemoryIndexWorker.OUTPUT_INDEXED_COUNT, 0)
            when {
                incremental && indexed == 0 ->
                    tr("索引已经是最新状态，没有需要补充的对话轮次", "Index is already up to date; no conversation rounds need to be added")
                incremental ->
                    tr("增量索引已完成，本次新增 $indexed 轮文字对话索引", "Incremental indexing complete; added $indexed text conversation rounds")
                else ->
                    tr("完整索引已重建，共建立 $indexed 轮文字对话索引", "Full index rebuilt; created $indexed text conversation rounds")
            }
        }
        WorkInfo.State.FAILED -> {
            val error = workInfo.outputData.getString(ShortTermMemoryIndexWorker.OUTPUT_ERROR).orEmpty()
            tr("后台索引失败：${error.ifBlank { "未知错误" }}", "Background indexing failed: ${error.ifBlank { "Unknown error" }}")
        }
        WorkInfo.State.CANCELLED -> tr("后台索引已取消", "Background indexing cancelled")
    }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (workInfo.state == WorkInfo.State.RUNNING || workInfo.state == WorkInfo.State.ENQUEUED) {
            if (total > 0 && stage == ShortTermMemoryIndexWorker.STAGE_INDEXING) {
                LinearProgressIndicator(
                    progress = { (completed.toFloat() / total).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth(),
                )
            } else {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
        }
        Text(
            message,
            style = MaterialTheme.typography.bodySmall,
            color = when (workInfo.state) {
                WorkInfo.State.FAILED -> MaterialTheme.colorScheme.error
                WorkInfo.State.SUCCEEDED -> MaterialTheme.colorScheme.primary
                else -> MaterialTheme.colorScheme.onSurfaceVariant
            },
        )
    }
}

@Composable
private fun MemoryRow(
    memory: MemoryEntry,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    Surface(
        tonalElevation = 1.dp,
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = RoundedCornerShape(8.dp),
        modifier = Modifier.fillMaxWidth().clickable(onClick = onEdit),
    ) {
        Row(
            Modifier.padding(start = 12.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(memory.content, style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(4.dp))
                Text(
                    memory.updatedAt,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            TextButton(
                onClick = onDelete,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
            ) {
                Icon(Icons.Filled.Close, contentDescription = tr("删除记忆", "Delete memory"), modifier = Modifier.size(18.dp))
            }
        }
    }
}

private data class OpenSourceNotice(
    val name: String,
    val version: String,
    val license: String,
    val purpose: String,
    val purposeEn: String,
)

private fun defaultStartupRuntimePermissions(): List<String> =
    buildList {
        add(Manifest.permission.READ_CALENDAR)
        add(Manifest.permission.WRITE_CALENDAR)
        add(Manifest.permission.CALL_PHONE)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            add(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

private fun runtimePermissionLabel(context: Context, permission: String): String =
    when (permission) {
        Manifest.permission.READ_CALENDAR -> AppLocale.tr(context, "读取日历", "Read calendar")
        Manifest.permission.WRITE_CALENDAR -> AppLocale.tr(context, "写入日历", "Write calendar")
        Manifest.permission.CALL_PHONE -> AppLocale.tr(context, "拨打电话", "Make phone calls")
        Manifest.permission.POST_NOTIFICATIONS -> AppLocale.tr(context, "通知", "Notifications")
        else -> permission.substringAfterLast('.')
    }

@Composable
private fun McpLogPage() {
    val context = LocalContext.current
    var logLines by remember { mutableStateOf(emptyList<String>()) }
    var lastRawLog by remember { mutableStateOf<String?>(null) }
    var logLoaded by remember { mutableStateOf(false) }
    var autoScroll by remember { mutableStateOf(true) }
    val listState = rememberLazyListState()

    LaunchedEffect(Unit) {
        while (true) {
            val raw = withContext(Dispatchers.Default) { BaseEventLog.snapshot() }
            if (raw != lastRawLog) {
                val lines = withContext(Dispatchers.Default) {
                    if (raw.isBlank()) emptyList() else raw.split("\n")
                }
                lastRawLog = raw
                logLines = lines
            }
            logLoaded = true
            kotlinx.coroutines.delay(1000L)
        }
    }

    LaunchedEffect(autoScroll, logLines.size) {
        if (!autoScroll || logLines.isEmpty()) return@LaunchedEffect
        withFrameNanos { }
        val targetIndex = logLines.lastIndex
        try {
            listState.scrollToItem(targetIndex)
        } catch (_: IllegalArgumentException) {
            // The list can be remeasured between the snapshot and the scroll.
        } catch (_: IndexOutOfBoundsException) {
            // Ignore a stale target while the log list is being replaced.
        }
    }

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                tr("共 ${logLines.size} 条", "${logLines.size} lines"),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = {
                autoScroll = !autoScroll
            }) {
                Text(
                    if (autoScroll) tr("自动滚动: 开", "Auto-scroll: On") else tr("自动滚动: 关", "Auto-scroll: Off"),
                    style = MaterialTheme.typography.labelSmall,
                )
            }
            TextButton(onClick = {
                runCatching { exportApplicationLog(context) }
                    .onFailure {
                        BaseEventLog.add("[LOG EXPORT] Failed: ${it.javaClass.simpleName}: ${it.message}")
                        Toast.makeText(
                            context,
                            AppLocale.tr(context, "日志导出失败：${it.message}", "Failed to export logs: ${it.message}"),
                            Toast.LENGTH_LONG,
                        ).show()
                    }
            }) {
                Icon(
                    imageVector = Icons.Default.Share,
                    contentDescription = tr("导出日志", "Export logs"),
                    modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(4.dp))
                Text(tr("导出", "Export"), style = MaterialTheme.typography.labelSmall)
            }
            TextButton(onClick = {
                BaseEventLog.clear()
                lastRawLog = ""
                logLines = emptyList()
            }) {
                Text(tr("清除", "Clear"), style = MaterialTheme.typography.labelSmall)
            }
        }
        HorizontalDivider()
        when {
            !logLoaded -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            }
            logLines.isEmpty() -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(tr("暂无日志", "No logs"), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            else -> {
                SelectionContainer {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize().padding(horizontal = 8.dp),
                    ) {
                        itemsIndexed(logLines, key = { index, _ -> index }) { _, line ->
                            Text(
                                text = line,
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = FontFamily.Monospace,
                                modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun OpenSourceNoticesPage() {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(com.phoneai.convo.ui.settings.SettingsPagePadding),
        verticalArrangement = Arrangement.spacedBy(com.phoneai.convo.ui.settings.SettingsCardSpacing),
    ) {
        item {
            Text(
                tr(
                    "本页列出当前应用直接使用或随包分发的主要第三方组件。传递依赖以各组件自身声明为准。",
                    "This page lists the main third-party components used directly or distributed with the app. Transitive dependencies are governed by their own declarations.",
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        items(OPEN_SOURCE_NOTICES, key = { it.name }) { notice ->
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(notice.name, style = MaterialTheme.typography.titleSmall)
                    Text(
                        tr("版本：${notice.version}", "Version: ${notice.version}"),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        tr("许可/条款：${notice.license}", "License: ${notice.license}"),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(tr(notice.purpose, notice.purposeEn), style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

private val OPEN_SOURCE_NOTICES = listOf(
    OpenSourceNotice(
        name = "AndroidX Activity Compose",
        version = "1.9.3",
        license = "Apache License 2.0",
        purpose = "Compose Activity 集成和生命周期入口。",
        purposeEn = "Compose Activity integration and lifecycle entry point.",
    ),
    OpenSourceNotice(
        name = "Jetpack Compose UI / Material 3",
        version = "BOM 2024.12.01",
        license = "Apache License 2.0",
        purpose = "主界面、悬浮窗和设置页的原生 Compose UI。",
        purposeEn = "Native Compose UI for the main screen, floating panel, and settings pages.",
    ),
    OpenSourceNotice(
        name = "AndroidX Core / Lifecycle / DataStore / SavedState",
        version = "Core 1.13.1, Lifecycle 2.8.7, DataStore 1.1.1, SavedState 1.2.1",
        license = "Apache License 2.0",
        purpose = "Android 兼容能力、服务生命周期、设置存储和状态恢复。",
        purposeEn = "Android compatibility, service lifecycle, settings storage, and state restoration.",
    ),
    OpenSourceNotice(
        name = "Kotlin / Kotlinx Coroutines / Kotlinx Serialization",
        version = "Kotlin 2.2.21, Coroutines 1.9.0",
        license = "Apache License 2.0",
        purpose = "Kotlin 语言运行时、协程异步执行和 JSON 序列化。",
        purposeEn = "Kotlin language runtime, coroutine asynchronous execution, and JSON serialization.",
    ),
    OpenSourceNotice(
        name = "Model Context Protocol Kotlin SDK",
        version = "0.10.0",
        license = "Apache License 2.0 / MIT",
        purpose = "Assistant 与 Base 之间的 MCP 客户端和服务端协议实现。",
        purposeEn = "MCP client and server protocol implementation between Assistant and Base.",
    ),
    OpenSourceNotice(
        name = "Ktor",
        version = "3.2.3",
        license = "Apache License 2.0",
        purpose = "MCP Streamable HTTP 客户端、服务端和 JSON 传输。",
        purposeEn = "MCP Streamable HTTP client, server, and JSON transport.",
    ),
    OpenSourceNotice(
        name = "OkHttp",
        version = "4.12.0",
        license = "Apache License 2.0",
        purpose = "OpenAI 兼容 LLM HTTP 请求。",
        purposeEn = "OpenAI-compatible LLM HTTP requests.",
    ),
    OpenSourceNotice(
        name = "Google ML Kit Text Recognition Chinese",
        version = "16.0.1",
        license = "Google ML Kit Terms of Service",
        purpose = "本机 OCR 文本识别。该 SDK 不是按典型开源许可证分发。",
        purposeEn = "On-device OCR text recognition. This SDK is not distributed under a typical open-source license.",
    ),
    OpenSourceNotice(
        name = "Android Gradle Plugin",
        version = "8.11.0",
        license = "Apache License 2.0",
        purpose = "Android 应用构建工具。",
        purposeEn = "Android app build tooling.",
    ),
)
