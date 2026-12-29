package com.phoneai.convo.assist

import android.app.assist.AssistContent
import android.app.assist.AssistStructure
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.service.voice.VoiceInteractionSession
import android.util.Base64
import android.util.Log
import android.view.View
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.phoneai.convo.BuildConfig
import com.phoneai.convo.MainActivity
import com.phoneai.convo.agent.Agent
import com.phoneai.convo.agent.ChatItem
import com.phoneai.convo.agent.SharedAgent
import com.phoneai.convo.llm.AppSettings
import com.phoneai.convo.llm.LlmClient
import com.phoneai.convo.mcp.BaseMcpSupport
import com.phoneai.convo.mcp.McpBridge
import com.phoneai.convo.store.ConversationStore
import com.phoneai.convo.ui.PhoneAiTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.ceil
import kotlin.math.floor

/**
 * Floating Compose panel shown by the system when the user triggers the
 * assistant. It hosts the shared agent, text input, and user-driven screenshot
 * capture flow. Built-in microphone ASR is intentionally disabled.
 */
class PhoneAiVoiceInteractionSession(context: Context) : VoiceInteractionSession(context) {

    var screenshotBitmap by mutableStateOf<Bitmap?>(null)
        private set
    val conversationItems get() = SharedAgent.items
    var userInputText by mutableStateOf("")
        private set
    var isLoading by mutableStateOf(false)
        private set
    var isInitializing by mutableStateOf(true)
        private set
    var statusText by mutableStateOf("正在初始化...")
        private set
    var hasScreenshot by mutableStateOf(false)
        private set
    var awaitingScreenshot by mutableStateOf(false)
        private set
    var captureMode by mutableStateOf<CaptureSelectionMode?>(null)
        private set
    var captureUiHidden by mutableStateOf(false)
        private set

    private var pendingBase64: String? = null
    private var pendingScreenshotMimeType: String = JPEG_MIME_TYPE
    private var pendingScreenshotFileName: String = JPEG_FILE_NAME
    private var agent: Agent? = null
    private var bridge: McpBridge? = null
    private var llm: LlmClient? = null
    private val settings = AppSettings(context)
    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private var agentInitJob: kotlinx.coroutines.Job? = null
    private var agentReady = false
    private val queuedPrompts = mutableListOf<String>()
    private val mainHandler = Handler(Looper.getMainLooper())
    private var screenshotTimeoutRunnable: Runnable? = null
    private var screenshotTarget: ScreenshotTarget? = null
    private val screenshotSessionId = ScreenshotTrace.newSession()
    private var screenshotTraceId: String? = null
    private var pendingSelection: CaptureSelection? = null
    private var selectionSourceBitmap: Bitmap? = null
    private var deferredScreenshotReceived = false
    private var deferredScreenshot: Bitmap? = null

    private fun nowTs(): String = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))

    private fun CaptureSelection.summary(): String =
        "mode=$mode points=${points.size} view=${viewWidth}x$viewHeight origin=$viewLeftOnScreen,$viewTopOnScreen screen=${screenWidth}x$screenHeight"

    // Built-in microphone ASR is intentionally disconnected. See ASR_RESTORE.md.

    private val composeHost = object : LifecycleOwner, SavedStateRegistryOwner, ViewModelStoreOwner {
        val controller = SavedStateRegistryController.create(this)
        override val savedStateRegistry: SavedStateRegistry get() = controller.savedStateRegistry
        override val lifecycle: Lifecycle = LifecycleRegistry(this).also {
            it.currentState = Lifecycle.State.INITIALIZED
        }
        override val viewModelStore: ViewModelStore = ViewModelStore()
    }.also { it.controller.performRestore(null) }

    override fun onCreateContentView(): View {
        ScreenshotTrace.log(
            screenshotSessionId,
            "CREATE CONTENT VIEW",
            "sessionObject=${System.identityHashCode(this)} pending=${pendingRecaptureSummary()}",
        )
        Log.i(TAG, "onCreateContentView")
        (composeHost.lifecycle as LifecycleRegistry).currentState = Lifecycle.State.CREATED
        return ComposeView(context).apply {
            setViewTreeLifecycleOwner(composeHost)
            setViewTreeSavedStateRegistryOwner(composeHost)
            setViewTreeViewModelStoreOwner(composeHost)
            setContent {
                PhoneAiTheme {
                    FloatingAssistPanel(
                        screenshotBitmap = screenshotBitmap,
                        conversationItems = conversationItems,
                        userInputText = userInputText,
                        isLoading = isLoading,
                        isGenerating = SharedAgent.isGenerating(SharedAgent.currentId),
                        isInitializing = isInitializing,
                        statusText = statusText,
                        hasScreenshot = hasScreenshot,
                        screenshotRequested = awaitingScreenshot,
                        captureMode = captureMode,
                        captureUiHidden = captureUiHidden,
                        onTextChange = { userInputText = it },
                        onSend = { handleSend() },
                        onStopGeneration = {
                            SharedAgent.stopGeneration()
                            isLoading = false
                        },
                        interruptedGenerationRetryIndex = SharedAgent.interruptedGenerationRetryIndex,
                        onRetryGeneration = { retryInterruptedGeneration() },
                        onDismiss = { dismissSession() },
                        onOpenFullApp = { dismissThenLaunchMain() },
                        onCaptureModeChange = {
                            ScreenshotTrace.log(
                                screenshotSessionId,
                                "CAPTURE MODE CHANGE",
                                "from=$captureMode to=$it",
                            )
                            captureMode = it
                        },
                        onSelectionStarted = { beginSelectionScreenshot() },
                        onSelectionFinished = { completeSelectionScreenshot(it) },
                        onSelectionCancelled = { cancelSelectionScreenshot() },
                        onCaptureFullScreen = { requestFullScreenScreenshot() },
                        onPickImage = { launchMainActivityForImage() },
                        onPickFile = { launchMainActivityForFile() },
                        onCaptureCamera = { launchMainActivityForCamera() },
                    )
                }
            }
        }
    }

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onHandleAssist(data: Bundle?, structure: AssistStructure?, content: AssistContent?) {
        super.onHandleAssist(data, structure, content)
        ScreenshotTrace.log(
            screenshotTraceId ?: screenshotSessionId,
            "ON HANDLE ASSIST",
            "source=${data?.getString("source")} assistPackage=${data?.getString(Intent.EXTRA_ASSIST_PACKAGE)} assistUid=${data?.getInt(Intent.EXTRA_ASSIST_UID, -1)} dataKeys=${data?.keySet()} structure=${structure != null} content=${content != null} target=$screenshotTarget awaiting=$awaitingScreenshot pending=${pendingRecaptureSummary()}",
        )
        Log.i(
            TAG,
            "onHandleAssist dataKeys=${data?.keySet()} source=${data?.getString("source")} " +
                "assistPackage=${data?.getString(Intent.EXTRA_ASSIST_PACKAGE)} " +
                "assistUid=${data?.getInt(Intent.EXTRA_ASSIST_UID, -1)} " +
                "structure=${structure != null} content=${content != null} " +
                "hasScreenshot=$hasScreenshot awaiting=$awaitingScreenshot data=${data.toDebugSummary()}",
        )

        // Check if this is a recapture session (finish + re-show for screenshot)
        val recapture = consumePendingRecapture()
        if (recapture != null) {
            screenshotTraceId = recapture.traceId
            ScreenshotTrace.log(
                screenshotTraceId,
                "RECAPTURE RESTORED IN ASSIST",
                "target=${recapture.target} selection=${recapture.selection?.summary()} session=$screenshotSessionId",
            )
            Log.i(TAG, "onHandleAssist: recapture mode target=${recapture.target} selection=${recapture.selection != null}")
            // Only clear previous screenshot pending; keep conversation intact.
            clearPendingScreenshot()
            cancelScreenshotTimeout()
            screenshotTarget = recapture.target
            pendingSelection = recapture.selection
            selectionSourceBitmap = null
            awaitingScreenshot = true
            captureUiHidden = true
            captureMode = null
            statusText = "正在截取屏幕... API=${Build.VERSION.SDK_INT} target=${recapture.target}"
            if (deferredScreenshotReceived) {
                val screenshot = deferredScreenshot
                deferredScreenshotReceived = false
                deferredScreenshot = null
                ScreenshotTrace.log(
                    screenshotTraceId,
                    "DEFERRED SCREENSHOT CONSUMED",
                    "bitmap=${screenshot != null} size=${screenshot?.width}x${screenshot?.height} target=${recapture.target}",
                )
                processScreenshot(screenshot, recapture.target, screenshotTraceId ?: screenshotSessionId)
            } else {
                scheduleScreenshotTimeout()
            }
            // Reconnect to shared agent (don't start new conversation)
            startAgentInit()
            return
        }

        // Normal session start: full reset
        ScreenshotTrace.log(
            screenshotSessionId,
            "NORMAL SESSION INITIALIZE",
            "no pending recapture; clearing screenshot state",
        )
        clearPendingScreenshot()
        resetScreenshotRequestState()
        captureMode = null
        SharedAgent.startNew()
        agent = null
        agentReady = false
        isInitializing = true
        queuedPrompts.clear()
        userInputText = ""
        isLoading = false
        statusText = "正在连接 LLM 服务，请稍候..."
        startAgentInit()
    }

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onHandleScreenshot(screenshot: Bitmap?) {
        super.onHandleScreenshot(screenshot)
        val callbackTraceId = screenshotTraceId ?: peekPendingRecaptureTraceId() ?: screenshotSessionId
        ScreenshotTrace.log(
            callbackTraceId,
            "ON HANDLE SCREENSHOT",
            "bitmap=${screenshot != null} size=${screenshot?.width}x${screenshot?.height} target=$screenshotTarget awaiting=$awaitingScreenshot pending=${pendingRecaptureSummary()} session=$screenshotSessionId",
        )
        Log.i(
            TAG,
            "onHandleScreenshot bitmap=${screenshot != null} size=${screenshot?.width}x${screenshot?.height} " +
                "target=$screenshotTarget awaiting=$awaitingScreenshot",
        )
        val target = screenshotTarget
        if (target == null) {
            if (peekPendingRecaptureTraceId() != null) {
                // Android does not guarantee whether screenshot or assist data
                // arrives first. Keep the system bitmap reference briefly and
                // process it after onHandleAssist restores the capture target.
                // Do not copy here: full-screen ARGB bitmaps are large.
                deferredScreenshotReceived = true
                deferredScreenshot = screenshot
                ScreenshotTrace.log(
                    callbackTraceId,
                    "SCREENSHOT DEFERRED",
                    "reason=callback-before-assist bitmap=${screenshot != null} size=${screenshot?.width}x${screenshot?.height} pending=${pendingRecaptureSummary()}",
                )
                screenshotTraceId = callbackTraceId
                awaitingScreenshot = true
                captureUiHidden = true
                statusText = "截图已返回，正在等待系统上下文..."
                scheduleScreenshotTimeout()
                return
            }
            ScreenshotTrace.log(
                callbackTraceId,
                "SCREENSHOT IGNORED",
                "reason=target-null without pending recapture; pending=${pendingRecaptureSummary()}",
            )
            Log.i(TAG, "Ignoring screenshot with no active user capture request")
            awaitingScreenshot = false
            captureUiHidden = false
            return
        }
        processScreenshot(screenshot, target, callbackTraceId)
    }

    private fun processScreenshot(
        screenshot: Bitmap?,
        target: ScreenshotTarget,
        callbackTraceId: String,
    ) {
        cancelScreenshotTimeout()
        if (screenshot == null) {
            ScreenshotTrace.log(callbackTraceId, "SCREENSHOT NULL", "target=$target api=${Build.VERSION.SDK_INT}")
            val apiInfo = "API=${Build.VERSION.SDK_INT}"
            resetScreenshotRequestState()
            if (!hasScreenshot) statusText = "截图获取失败: bitmap=null target=$target $apiInfo — 请重试"
            return
        }

        try {
            ScreenshotTrace.log(callbackTraceId, "SCREENSHOT COPY START", "target=$target")
            val bitmap = screenshot.copy(Bitmap.Config.ARGB_8888, false)
            when (target) {
                ScreenshotTarget.FullScreen -> {
                    ScreenshotTrace.log(callbackTraceId, "FULLSCREEN ACCEPT", "size=${bitmap.width}x${bitmap.height}")
                    setPendingScreenshot(
                        bitmap = bitmap,
                        mimeType = JPEG_MIME_TYPE,
                        fileName = JPEG_FILE_NAME,
                        format = Bitmap.CompressFormat.JPEG,
                        quality = JPEG_QUALITY,
                    )
                    resetScreenshotRequestState()
                    statusText = "截图已准备 (全屏 ${bitmap.width}x${bitmap.height})"
                }
                ScreenshotTarget.Selection -> {
                    ScreenshotTrace.log(
                        callbackTraceId,
                        "SELECTION SOURCE READY",
                        "size=${bitmap.width}x${bitmap.height} selection=${pendingSelection?.summary()}",
                    )
                    selectionSourceBitmap = bitmap
                    tryCompleteSelectionCrop()
                }
            }
            ScreenshotTrace.log(callbackTraceId, "SCREENSHOT ACCEPTED", "target=$target size=${bitmap.width}x${bitmap.height}")
            Log.i(TAG, "Screenshot accepted for target=$target size=${bitmap.width}x${bitmap.height}")
        } catch (e: Exception) {
            ScreenshotTrace.failure(callbackTraceId, "SCREENSHOT PROCESSING", e)
            Log.e(TAG, "Screenshot processing failed", e)
            resetScreenshotRequestState()
            statusText = "截图处理失败: ${e.message} [API=${Build.VERSION.SDK_INT}]"
            hasScreenshot = false
        }
    }

    override fun onShow(args: Bundle?, showArgs: Int) {
        super.onShow(args, showArgs)
        FloatingBallController.onSessionShown(context)
        (composeHost.lifecycle as LifecycleRegistry).currentState = Lifecycle.State.RESUMED
        ScreenshotTrace.log(
            screenshotTraceId ?: screenshotSessionId,
            "ON SHOW",
            "showArgs=$showArgs source=${args?.getString("source")} target=$screenshotTarget awaiting=$awaitingScreenshot pending=${pendingRecaptureSummary()}",
        )
        Log.i(
            TAG,
            "onShow showArgs=$showArgs argsKeys=${args?.keySet()} source=${args?.getString("source")} " +
                "args=${args.toDebugSummary()}",
        )
    }

    override fun onHide() {
        ScreenshotTrace.log(
            screenshotTraceId ?: screenshotSessionId,
            "ON HIDE",
            "target=$screenshotTarget awaiting=$awaitingScreenshot timeoutScheduled=${screenshotTimeoutRunnable != null}",
        )
        (composeHost.lifecycle as LifecycleRegistry).currentState = Lifecycle.State.STARTED
        cancelScreenshotTimeout()
        super.onHide()
        FloatingBallController.onSessionHidden(context)
        Log.i(TAG, "onHide")
    }

    override fun onDestroy() {
        ScreenshotTrace.log(
            screenshotTraceId ?: screenshotSessionId,
            "ON DESTROY",
            "target=$screenshotTarget awaiting=$awaitingScreenshot pending=${pendingRecaptureSummary()}",
        )
        Log.i(TAG, "onDestroy: cleaning up")
        (composeHost.lifecycle as LifecycleRegistry).currentState = Lifecycle.State.DESTROYED
        cancelScreenshotTimeout()
        scope.cancel()
        try {
            bridge?.takeIf { it !== SharedAgent.bridge }?.let { b -> runBlocking { b.close() } }
        } catch (_: Exception) {}
        try { composeHost.viewModelStore.clear() } catch (_: Exception) {}
        FloatingBallController.onSessionHidden(context)
        screenshotBitmap = null
        pendingBase64 = null
        deferredScreenshotReceived = false
        deferredScreenshot = null
        agent = null
        bridge = null
        llm = null
        super.onDestroy()
    }

    private fun scheduleScreenshotTimeout() {
        cancelScreenshotTimeout()
        val scheduledTarget = screenshotTarget ?: pendingRecapture?.target
        ScreenshotTrace.log(
            screenshotTraceId ?: screenshotSessionId,
            "TIMEOUT SCHEDULE",
            "target=$scheduledTarget delayMs=$SCREENSHOT_TIMEOUT_MS awaiting=$awaitingScreenshot",
        )
        val timeout = Runnable {
            if (!awaitingScreenshot) {
                ScreenshotTrace.log(
                    screenshotTraceId ?: screenshotSessionId,
                    "TIMEOUT SKIPPED",
                    "target=$screenshotTarget awaiting=false",
                )
                return@Runnable
            }
            val timedOutTarget = screenshotTarget ?: pendingRecapture?.target
            ScreenshotTrace.log(
                screenshotTraceId ?: screenshotSessionId,
                "TIMEOUT FIRED",
                "target=$timedOutTarget pending=${pendingRecaptureSummary()}",
            )
            resetScreenshotRequestState()
            statusText = "截图获取超时 target=$timedOutTarget, 请重试"
            Log.w(TAG, "Screenshot timed out")
        }
        screenshotTimeoutRunnable = timeout
        mainHandler.postDelayed(timeout, SCREENSHOT_TIMEOUT_MS)
    }

    private fun cancelScreenshotTimeout() {
        screenshotTimeoutRunnable?.let {
            mainHandler.removeCallbacks(it)
            ScreenshotTrace.log(
                screenshotTraceId ?: screenshotSessionId,
                "TIMEOUT CANCEL",
                "target=$screenshotTarget awaiting=$awaitingScreenshot",
            )
        }
        screenshotTimeoutRunnable = null
    }

    private fun requestFullScreenScreenshot() {
        ScreenshotTrace.log(screenshotSessionId, "FULLSCREEN CLICK", "captureMode=$captureMode")
        captureMode = null  // disable selection overlay to prevent gesture interception
        requestSystemScreenshot(ScreenshotTarget.FullScreen)
    }

    private fun beginSelectionScreenshot() {
        ScreenshotTrace.log(
            screenshotSessionId,
            "SELECTION DRAG START",
            "mode=$captureMode",
        )
        if (captureMode == null) {
            ScreenshotTrace.log(screenshotSessionId, "SELECTION START IGNORED", "reason=captureMode-null")
            return
        }
        // Don't request screenshot yet — wait until user finishes drawing.
        // Calling hide()+show() here would destroy the window mid-drag and
        // cancel the gesture, making selection impossible.
    }

    private fun completeSelectionScreenshot(selection: CaptureSelection) {
        ScreenshotTrace.log(
            screenshotSessionId,
            "SELECTION DRAG FINISH",
            selection.summary(),
        )
        pendingSelection = selection
        // Now request the screenshot (user has finished drawing, safe to hide/show)
        requestSystemScreenshot(ScreenshotTarget.Selection)
    }

    private fun cancelSelectionScreenshot() {
        ScreenshotTrace.log(
            screenshotTraceId ?: screenshotSessionId,
            "SELECTION CANCEL",
            "target=$screenshotTarget pendingSelection=${pendingSelection?.summary()}",
        )
        pendingSelection = null
        selectionSourceBitmap = null
        resetScreenshotRequestState()
        statusText = "已取消框选"
    }

    private fun requestSystemScreenshot(target: ScreenshotTarget) {
        val apiLevel = Build.VERSION.SDK_INT
        val traceId = ScreenshotTrace.begin(target.name, screenshotSessionId)
        screenshotTraceId = traceId
        ScreenshotTrace.log(
            traceId,
            "REQUEST VALIDATE",
            "api=$apiLevel selection=${pendingSelection?.summary()} serviceReady=${PhoneAiVoiceInteractionService.isReady()}",
        )
        if (apiLevel < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ScreenshotTrace.log(traceId, "REQUEST BLOCKED", "reason=api-too-low api=$apiLevel")
            statusText = "截图需要 Android 14+ (当前API:$apiLevel)，请直接输入文字"
            return
        }
        Log.i(TAG, "requestSystemScreenshot: target=$target api=$apiLevel using session restart")
        statusText = "正在截取屏幕... API:$apiLevel target=$target"

        // Store the request so the replacement session picks it up.
        // finish() + re-showSession() reliably triggers SHOW_WITH_SCREENSHOT
        // on API 35+, where show() on an already-visible session is a no-op.
        pendingRecapture = PendingRecapture(
            target = target,
            selection = if (target == ScreenshotTarget.Selection) pendingSelection else null,
            traceId = traceId,
        )
        FloatingBallController.onSessionReplacementRequested(context)
        ScreenshotTrace.log(traceId, "PENDING RECAPTURE SAVED", pendingRecaptureSummary())
        try {
            ScreenshotTrace.log(traceId, "OLD SESSION FINISH START")
            finish()
            ScreenshotTrace.log(traceId, "OLD SESSION FINISH RETURNED")
        } catch (e: Exception) {
            ScreenshotTrace.failure(traceId, "OLD SESSION FINISH", e)
            Log.e(TAG, "finish() during screenshot request failed", e)
            pendingRecapture = null
            statusText = "截图异常: finish失败 ${e.javaClass.simpleName}: ${e.message}"
            return
        }
        // Re-create the session after finish completes. SHOW_WITH_SCREENSHOT
        // in showFloatingSession() triggers a fresh screenshot from the system.
        mainHandler.postDelayed({
            ScreenshotTrace.log(traceId, "RESHOW DISPATCH", "outerDelayMs=300 innerDelayMs=250")
            Log.i(TAG, "requestSystemScreenshot: re-showing session for recapture")
            val accepted = PhoneAiVoiceInteractionService.showFloatingSession("screenshot_recapture", 250)
            ScreenshotTrace.log(traceId, "RESHOW SCHEDULE RESULT", "accepted=$accepted")
        }, 300)
    }

    private fun tryCompleteSelectionCrop() {
        val source = selectionSourceBitmap ?: run {
            ScreenshotTrace.log(screenshotTraceId, "CROP WAIT", "reason=selectionSourceBitmap-null")
            return
        }
        val selection = pendingSelection ?: run {
            ScreenshotTrace.log(screenshotTraceId, "CROP WAIT", "reason=pendingSelection-null")
            return
        }
        ScreenshotTrace.log(
            screenshotTraceId,
            "CROP START",
            "source=${source.width}x${source.height} ${selection.summary()}",
        )
        val cropped = cropSelection(source, selection)
        if (cropped == null) {
            ScreenshotTrace.log(screenshotTraceId, "CROP REJECTED", "reason=selection-too-small-or-invalid")
            resetScreenshotRequestState()
            statusText = "框选范围太小 (需>=${MIN_SELECTION_PX}px)，请重新框选"
            return
        }
        setPendingScreenshot(
            bitmap = cropped.bitmap,
            mimeType = cropped.mimeType,
            fileName = cropped.fileName,
            format = cropped.format,
            quality = cropped.quality,
        )
        resetScreenshotRequestState()
        captureMode = null
        statusText = "截图已准备 (框选 ${cropped.bitmap.width}x${cropped.bitmap.height})"
        ScreenshotTrace.log(
            screenshotTraceId,
            "CROP SUCCESS",
            "output=${cropped.bitmap.width}x${cropped.bitmap.height} mime=${cropped.mimeType}",
        )
    }

    private fun cropSelection(source: Bitmap, selection: CaptureSelection): EncodedBitmap? {
        if (selection.viewWidth <= 0 || selection.viewHeight <= 0 || selection.points.size < 2) return null
        val coordinateWidth = selection.screenWidth.takeIf { it > 0 } ?: selection.viewWidth
        val coordinateHeight = selection.screenHeight.takeIf { it > 0 } ?: selection.viewHeight
        val scaleX = source.width / coordinateWidth.toFloat()
        val scaleY = source.height / coordinateHeight.toFloat()
        val points = selection.points.map {
            CapturePoint(
                x = ((selection.viewLeftOnScreen + it.x) * scaleX).coerceIn(0f, source.width.toFloat()),
                y = ((selection.viewTopOnScreen + it.y) * scaleY).coerceIn(0f, source.height.toFloat()),
            )
        }
        val minX = points.minOf { it.x }
        val maxX = points.maxOf { it.x }
        val minY = points.minOf { it.y }
        val maxY = points.maxOf { it.y }
        val left = floor(minX - SELECTION_PADDING_PX).toInt().coerceIn(0, source.width - 1)
        val top = floor(minY - SELECTION_PADDING_PX).toInt().coerceIn(0, source.height - 1)
        val right = ceil(maxX + SELECTION_PADDING_PX).toInt().coerceIn(left + 1, source.width)
        val bottom = ceil(maxY + SELECTION_PADDING_PX).toInt().coerceIn(top + 1, source.height)
        val width = right - left
        val height = bottom - top
        Log.i(
            TAG,
            "cropSelection mode=${selection.mode} source=${source.width}x${source.height} " +
                "screen=${coordinateWidth}x$coordinateHeight overlayOrigin=" +
                "${selection.viewLeftOnScreen},${selection.viewTopOnScreen} " +
                "overlaySize=${selection.viewWidth}x${selection.viewHeight} " +
                "scale=$scaleX,$scaleY crop=$left,$top,$right,$bottom padding=$SELECTION_PADDING_PX",
        )
        ScreenshotTrace.log(
            screenshotTraceId,
            "CROP MAPPING",
            "mode=${selection.mode} source=${source.width}x${source.height} screen=${coordinateWidth}x$coordinateHeight overlayOrigin=${selection.viewLeftOnScreen},${selection.viewTopOnScreen} overlaySize=${selection.viewWidth}x${selection.viewHeight} scale=$scaleX,$scaleY crop=$left,$top,$right,$bottom padding=$SELECTION_PADDING_PX",
        )
        if (width < MIN_SELECTION_PX || height < MIN_SELECTION_PX) return null

        return when (selection.mode) {
            CaptureSelectionMode.Rectangle -> EncodedBitmap(
                bitmap = Bitmap.createBitmap(source, left, top, width, height),
                mimeType = JPEG_MIME_TYPE,
                fileName = JPEG_FILE_NAME,
                format = Bitmap.CompressFormat.JPEG,
                quality = JPEG_QUALITY,
            )
            CaptureSelectionMode.Freeform -> {
                if (points.size < 3) return null
                val output = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(output)
                val path = Path().apply {
                    moveTo(points.first().x - left, points.first().y - top)
                    points.drop(1).forEach { lineTo(it.x - left, it.y - top) }
                    close()
                }
                val expandedPath = Path()
                Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = SELECTION_PADDING_PX * 2f
                    strokeJoin = Paint.Join.ROUND
                    strokeCap = Paint.Cap.ROUND
                }.getFillPath(path, expandedPath)
                expandedPath.op(path, Path.Op.UNION)
                canvas.save()
                canvas.clipPath(expandedPath)
                canvas.drawBitmap(source, -left.toFloat(), -top.toFloat(), Paint(Paint.ANTI_ALIAS_FLAG))
                canvas.restore()
                EncodedBitmap(
                    bitmap = output,
                    mimeType = PNG_MIME_TYPE,
                    fileName = PNG_FILE_NAME,
                    format = Bitmap.CompressFormat.PNG,
                    quality = PNG_QUALITY,
                )
            }
        }
    }

    private fun setPendingScreenshot(
        bitmap: Bitmap,
        mimeType: String,
        fileName: String,
        format: Bitmap.CompressFormat,
        quality: Int,
    ) {
        ScreenshotTrace.log(
            screenshotTraceId ?: screenshotSessionId,
            "SET PENDING SCREENSHOT",
            "size=${bitmap.width}x${bitmap.height} mime=$mimeType file=$fileName format=$format quality=$quality",
        )
        screenshotBitmap = bitmap
        hasScreenshot = true
        val stream = ByteArrayOutputStream()
        bitmap.compress(format, quality, stream)
        pendingBase64 = Base64.encodeToString(stream.toByteArray(), Base64.NO_WRAP)
        pendingScreenshotMimeType = mimeType
        pendingScreenshotFileName = fileName
    }

    private fun clearPendingScreenshot() {
        ScreenshotTrace.log(
            screenshotTraceId ?: screenshotSessionId,
            "CLEAR PENDING SCREENSHOT",
            "hadBitmap=${screenshotBitmap != null} hadBase64=${pendingBase64 != null} hasScreenshot=$hasScreenshot",
        )
        screenshotBitmap = null
        pendingBase64 = null
        pendingScreenshotMimeType = JPEG_MIME_TYPE
        pendingScreenshotFileName = JPEG_FILE_NAME
        hasScreenshot = false
    }

    private fun resetScreenshotRequestState() {
        ScreenshotTrace.log(
            screenshotTraceId ?: screenshotSessionId,
            "RESET REQUEST STATE",
            "target=$screenshotTarget awaiting=$awaitingScreenshot captureUiHidden=$captureUiHidden",
        )
        cancelScreenshotTimeout()
        awaitingScreenshot = false
        captureUiHidden = false
        screenshotTarget = null
        pendingSelection = null
        selectionSourceBitmap = null
        deferredScreenshotReceived = false
        deferredScreenshot = null
    }

    @Suppress("DEPRECATION")
    private fun Bundle?.toDebugSummary(): String {
        if (this == null) return "null"
        return keySet().joinToString(prefix = "{", postfix = "}") { key ->
            val value = try {
                get(key)
            } catch (e: Exception) {
                return@joinToString "$key=<${e.javaClass.simpleName}>"
            }
            val valueText = value?.toString()?.let {
                if (it.length > DEBUG_VALUE_LIMIT) it.take(DEBUG_VALUE_LIMIT) + "..." else it
            }
            "$key=${value?.javaClass?.simpleName}:$valueText"
        }
    }

    private fun startAgentInit() {
        Log.i(TAG, "startAgentInit: called agentReady=$agentReady jobActive=${agentInitJob?.isActive}")
        if (agentReady) {
            Log.i(TAG, "startAgentInit: skip, already ready")
            return
        }
        if (agentInitJob?.isActive == true) {
            Log.i(TAG, "startAgentInit: skip, job already active")
            return
        }

        val shared = SharedAgent.agent
        val sharedBridge = SharedAgent.bridge
        if (shared != null && sharedBridge != null) {
            Log.i(TAG, "startAgentInit: shared Agent found; rechecking LLM before ready")
            bridge = sharedBridge
            agentInitJob = scope.launch {
                try {
                    statusText = "正在重新连接 LLM 服务..."
                    SharedAgent.reconnectLlmForRequest { statusText = it }
                    agent = shared
                    agentReady = true
                    isInitializing = false
                    statusText = readyStatusText()
                    flushQueuedPrompt()
                } catch (e: Exception) {
                    Log.e(TAG, "LLM reconnect failed on shared Agent", e)
                    val explanation = BaseMcpSupport.explainError(e, "连接 LLM")
                    statusText = explanation
                    addConv("error", explanation)
                    agentReady = false
                    isInitializing = false
                }
            }
            return
        }
        if (sharedBridge != null) {
            Log.i(TAG, "startAgentInit: creating Agent for current conversation on shared bridge")
            bridge = sharedBridge
            agentInitJob = scope.launch {
                try {
                    statusText = "初始化当前对话..."
                    SharedAgent.reconnectLlmForRequest { statusText = it }
                    val a = SharedAgent.ensureAgent(context, onProgress = { statusText = it })
                    agent = a
                    agentReady = true
                    isInitializing = false
                    statusText = readyStatusText()
                    flushQueuedPrompt()
                } catch (e: Exception) {
                    Log.e(TAG, "Agent init failed on shared bridge", e)
                    val explanation = BaseMcpSupport.explainError(e, "初始化")
                    statusText = explanation
                    addConv("error", explanation)
                    agentReady = false
                    isInitializing = false
                }
            }
            return
        }

        BaseMcpSupport.requestBaseMcpForegroundStart(context, "floating_session_start")
        Log.i(TAG, "startAgentInit: launching coroutine...")
        agentInitJob = scope.launch {
            try {
                statusText = "正在连接基础服务..."
                val b = McpBridge(settings.mcpServers, context)
                BaseMcpSupport.connectWithWake(context, b) { statusText = it }
                bridge = b

                statusText = "检查 LLM 服务..."
                val client = LlmClient.fromSettings(context)
                withContext(Dispatchers.IO) { client.reconnectAndCheckAvailable() }
                llm = client

                statusText = "初始化 AI 引擎..."
                val a = SharedAgent.configure(
                    context,
                    b,
                    client,
                    settings.maxToolIterations,
                    onProgress = { statusText = it },
                )
                agent = a
                agentReady = true
                isInitializing = false
                statusText = readyStatusText()
                flushQueuedPrompt()
            } catch (e: Exception) {
                Log.e(TAG, "Agent init failed", e)
                val explanation = BaseMcpSupport.explainError(e, "初始化")
                statusText = explanation
                addConv("error", explanation)
                agentReady = false
                isInitializing = false
            }
        }
    }

    private fun readyStatusText(): String = when {
        hasScreenshot && pendingBase64 != null -> "截图已准备"
        awaitingScreenshot -> "正在截取屏幕..."
        else -> "已就绪，请输入文字描述"
    }

    private fun handleSend() {
        val text = userInputText.trim()
        if (text.isBlank()) return
        userInputText = ""

        if (!agentReady || agent == null) {
            queuedPrompts.add(text)
            statusText = "消息已排队，初始化完成后发送..."
            return
        }

        if (pendingBase64 != null) {
            sendWithScreenshot(text)
        } else {
            sendTextOnly(text)
        }
    }

    private fun sendWithScreenshot(prompt: String) {
        if (agent == null) return
        val base64 = pendingBase64 ?: return
        val mimeType = pendingScreenshotMimeType
        val fileName = pendingScreenshotFileName
        clearPendingScreenshot()
        val cid = SharedAgent.currentId
        val ts = nowTs()
        val screenshotAttachment = try {
            val bytes = Base64.decode(base64, Base64.DEFAULT)
            ConversationStore.importBytesAttachment(
                context = context,
                convId = cid,
                bytes = bytes,
                fileName = fileName,
                mimeType = mimeType,
                source = "screenshot",
                ts = ts,
            ).copy(content = base64)
        } catch (e: Exception) {
            Log.e(TAG, "failed to import screenshot attachment", e)
            ChatItem.Attachment(mimeType, fileName, base64, "", ts)
        }
        val gen = SharedAgent.beginGeneration(cid)
        SharedAgent.routeItem(screenshotAttachment, gen, cid)
        SharedAgent.saveIfConnected(context)
        Log.i(TAG, "sendWithScreenshot: prompt=$prompt base64Len=${base64.length} mime=$mimeType")
        isLoading = true
        statusText = "AI 正在分析截图..."
        SharedAgent.launchGeneration(
            context,
            cid,
            gen,
            phase = "请求",
            onProgress = { statusText = it },
        ) { activeAgent, guarded ->
            if (screenshotAttachment.globalId.isNotBlank() || screenshotAttachment.fileRef.isNotBlank()) {
                activeAgent.runWithAttachments(prompt, listOf(screenshotAttachment), onItem = guarded)
            } else {
                activeAgent.runWithImage(prompt, base64, onItem = guarded)
            }
        }.invokeOnCompletion {
            mainHandler.post { finishLocalGenerationUi(cid) }
        }
    }

    private fun sendTextOnly(text: String) {
        if (agent == null) return
        Log.i(TAG, "sendTextOnly: text=$text")
        isLoading = true
        statusText = "AI 思考中..."
        val cid = SharedAgent.currentId
        val gen = SharedAgent.beginGeneration(cid)
        SharedAgent.launchGeneration(
            context,
            cid,
            gen,
            phase = "请求",
            onProgress = { statusText = it },
        ) { activeAgent, guarded ->
            activeAgent.run(text, guarded)
        }.invokeOnCompletion {
            mainHandler.post { finishLocalGenerationUi(cid) }
        }
    }

    private fun retryInterruptedGeneration() {
        val retryIndex = SharedAgent.interruptedGenerationRetryIndex ?: return
        val cid = SharedAgent.currentId
        if (!SharedAgent.truncateVisibleConversationBefore(context, retryIndex)) return
        val gen = SharedAgent.beginGeneration(cid)
        isLoading = true
        statusText = "正在重新生成..."
        SharedAgent.launchGeneration(
            context,
            cid,
            gen,
            phase = "重新生成",
            onProgress = { statusText = it },
        ) { activeAgent, guarded ->
            activeAgent.regenerate(guarded)
        }.invokeOnCompletion {
            mainHandler.post { finishLocalGenerationUi(cid) }
        }
    }

    private fun finishLocalGenerationUi(convId: String) {
        if (SharedAgent.currentId != convId) return
        isLoading = false
        if (!SharedAgent.isGenerating(convId)) {
            statusText = readyStatusText()
            flushQueuedPrompt()
        }
    }

    private fun flushQueuedPrompt() {
        if (!agentReady || agent == null || SharedAgent.isGenerating(SharedAgent.currentId)) return
        val text = queuedPrompts.removeFirstOrNull() ?: return
        if (pendingBase64 != null) sendWithScreenshot(text) else sendTextOnly(text)
    }

    private fun addConv(role: String, text: String) {
        val item = when (role) {
            "user" -> ChatItem.User(text, nowTs())
            "error" -> ChatItem.Err(text, nowTs())
            else -> ChatItem.Tool(text, "", nowTs())
        }
        SharedAgent.items.add(item)
        SharedAgent.markDirty(item)
    }

    private fun dismissSession() {
        Log.i(TAG, "dismissSession")
        finish()
    }

    private fun dismissThenLaunchMain() {
        Log.i(TAG, "dismissThenLaunchMain")
        hide()
        mainHandler.postDelayed({
            context.startActivity(Intent(context, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                putExtra(MainActivity.EXTRA_CONVERSATION_ID, SharedAgent.currentId)
                putExtra(
                    MainActivity.EXTRA_ASSIST_CONTEXT,
                    if (hasScreenshot) "从悬浮窗跳转。已选择截图。" else "从悬浮窗跳转。",
                )
            })
        }, 300)
    }

    private fun launchMainActivityForImage() {
        Log.i(TAG, "launchMainActivityForImage")
        hide()
        context.startActivity(Intent(context, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            putExtra(MainActivity.EXTRA_PICK_IMAGE, true)
        })
    }

    private fun launchMainActivityForFile() {
        Log.i(TAG, "launchMainActivityForFile")
        hide()
        context.startActivity(Intent(context, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            putExtra(MainActivity.EXTRA_PICK_FILE, true)
        })
    }

    private fun launchMainActivityForCamera() {
        Log.i(TAG, "launchMainActivityForCamera")
        hide()
        context.startActivity(Intent(context, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            putExtra(MainActivity.EXTRA_CAPTURE_CAMERA, true)
        })
    }

    private fun formatBuildTime(): String {
        val instant = Instant.ofEpochMilli(BuildConfig.BUILD_TIME_MILLIS)
        val local = LocalDateTime.ofInstant(instant, ZoneId.systemDefault())
        return "build ${local.format(DateTimeFormatter.ofPattern("MM-dd HH:mm"))}"
    }

    private enum class ScreenshotTarget {
        FullScreen,
        Selection,
    }

    private data class EncodedBitmap(
        val bitmap: Bitmap,
        val mimeType: String,
        val fileName: String,
        val format: Bitmap.CompressFormat,
        val quality: Int,
    )

    companion object {
        private const val TAG = "PhoneAI-Floating"
        private const val JPEG_QUALITY = 85
        private const val PNG_QUALITY = 100
        private const val JPEG_MIME_TYPE = "image/jpeg"
        private const val PNG_MIME_TYPE = "image/png"
        private const val JPEG_FILE_NAME = "screenshot.jpg"
        private const val PNG_FILE_NAME = "screenshot.png"
        private const val MIN_SELECTION_PX = 12
        private const val SELECTION_PADDING_PX = 8f
        private const val SCREENSHOT_REQUEST_DELAY_MS = 120L
        private const val SCREENSHOT_TIMEOUT_MS = 6_000L
        private const val DEBUG_VALUE_LIMIT = 180

        /** Carries a screenshot request across session restart (finish + re-show). */
        private var pendingRecapture: PendingRecapture? = null

        private data class PendingRecapture(
            val target: ScreenshotTarget,
            val selection: CaptureSelection?,
            val traceId: String,
        )

        private fun consumePendingRecapture(): PendingRecapture? {
            val r = pendingRecapture
            pendingRecapture = null
            return r
        }

        private fun peekPendingRecaptureTraceId(): String? = pendingRecapture?.traceId

        private fun pendingRecaptureSummary(): String =
            pendingRecapture?.let {
                "present=true target=${it.target} selection=${it.selection != null} trace=${it.traceId}"
            } ?: "present=false"
    }
}
