package com.phoneai.convo.assist

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CropFree
import androidx.compose.material.icons.filled.CropSquare
import androidx.compose.material.icons.filled.Gesture
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.phoneai.convo.R
import com.phoneai.convo.agent.ChatItem
import com.phoneai.convo.agent.SharedAgent
import com.phoneai.convo.ui.GenerationLoadingCard
import com.phoneai.convo.ui.LocalIsChinese
import com.phoneai.convo.ui.MarkdownMessageText
import com.phoneai.convo.ui.ShortTermMemoryToolCard
import com.phoneai.convo.ui.rememberAttachmentBitmap
import com.phoneai.convo.ui.tr
import com.phoneai.convo.voice.TtsPlaybackController
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Floating assist panel embedded in VoiceInteractionSession via ComposeView.
 * Displays screenshot preview, conversation history, and text input.
 *
 * States handled:
 * - Idle: initial "连接中..." status
 * - Screenshotting: "正在截取屏幕..." spinner
 * - HasScreenshot: thumbnail + input
 * - Loading: spinner + "AI 思考中..."
 * - Response: AI response text in conversation bubbles
 * - Error: error bubble with message
 * - NoScreenshot (API < 34): text-only input
 */
@Composable
fun FloatingAssistPanel(
    screenshotBitmap: Bitmap?,
    conversationItems: List<ChatItem>,
    userInputText: String,
    isLoading: Boolean,
    isGenerating: Boolean,
    isInitializing: Boolean,
    statusText: String,
    hasScreenshot: Boolean,
    screenshotRequested: Boolean,
    captureMode: CaptureSelectionMode?,
    captureUiHidden: Boolean,
    onTextChange: (String) -> Unit,
    onSend: () -> Unit,
    onStopGeneration: () -> Unit,
    interruptedGenerationRetryIndex: Int? = null,
    onRetryGeneration: (() -> Unit)? = null,
    onDismiss: () -> Unit,
    onOpenFullApp: () -> Unit,
    onCaptureModeChange: (CaptureSelectionMode?) -> Unit,
    onSelectionStarted: () -> Unit,
    onSelectionFinished: (CaptureSelection) -> Unit,
    onSelectionCancelled: () -> Unit,
    onCaptureFullScreen: () -> Unit,
    onPickImage: (() -> Unit)? = null,
    onPickFile: (() -> Unit)? = null,
    onCaptureCamera: (() -> Unit)? = null,
) {
    var fullscreenBitmap by remember { mutableStateOf<Bitmap?>(null) }
    val isChinese = LocalIsChinese.current
    val displayStatusText = localizeFloatingStatus(statusText, isChinese)
    val showGenerationLoading = isGenerating || isInitializing
    val loadingStatus = if (isGenerating) tr("AI 正在生成...", "Generating...") else displayStatusText

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 8.dp, vertical = 8.dp),
        contentAlignment = Alignment.BottomCenter,
    ) {
        val density = LocalDensity.current
        val isPortrait = maxHeight >= maxWidth
        val screenMaxHeight = maxHeight
        var inputHeightPx by remember { mutableStateOf(0) }
        val inputHeight = if (inputHeightPx > 0) {
            with(density) { inputHeightPx.toDp() }
        } else {
            if (isPortrait) 96.dp else 78.dp
        }
        val panelGap = 8.dp
        val availableAboveInput = (maxHeight - inputHeight - panelGap).coerceAtLeast(160.dp)
        val contentMaxHeight = if (isPortrait) {
            availableAboveInput * 0.9f
        } else {
            availableAboveInput
        }

        SelectionOverlay(
            captureMode = captureMode,
            captureUiHidden = captureUiHidden,
            onSelectionStarted = onSelectionStarted,
            onSelectionFinished = onSelectionFinished,
            onSelectionCancelled = onSelectionCancelled,
            modifier = Modifier.fillMaxSize(),
        )

        if (!captureUiHidden) {
            Column(
                modifier = Modifier.align(Alignment.TopStart),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                WindowControlsCard(
                    onDismiss = onDismiss,
                    onOpenFullApp = onOpenFullApp,
                )
                CaptureControlsCard(
                    captureMode = captureMode,
                    screenshotRequested = screenshotRequested,
                    onCaptureModeChange = onCaptureModeChange,
                    onCaptureFullScreen = onCaptureFullScreen,
                )
            }

        if (captureMode == null) {
        if (isPortrait) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Bottom,
            ) {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = contentMaxHeight),
                    shape = RoundedCornerShape(24.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.96f),
                    contentColor = MaterialTheme.colorScheme.onSurface,
                    tonalElevation = 4.dp,
                    shadowElevation = 8.dp,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        HeaderRow(
                            statusText = displayStatusText,
                            isLoading = isLoading,
                            isGenerating = showGenerationLoading,
                            onStopGeneration = onStopGeneration,
                            onOpenFullApp = onOpenFullApp,
                            onDismiss = onDismiss,
                        )

                        Spacer(Modifier.height(8.dp))

                        if (screenshotRequested) {
                            ScreenshottingIndicator()
                            Spacer(Modifier.height(8.dp))
                        } else if (!showGenerationLoading && !hasScreenshot && displayStatusText.isNotBlank()) {
                            StatusBanner(displayStatusText)
                            Spacer(Modifier.height(8.dp))
                        }

                        if (conversationItems.isNotEmpty() || showGenerationLoading || interruptedGenerationRetryIndex != null) {
                            ConversationList(
                                items = conversationItems,
                                onFullscreen = { fullscreenBitmap = it },
                                isGenerating = showGenerationLoading,
                                loadingStatus = loadingStatus,
                                onStopGeneration = onStopGeneration,
                                showInterruptedRetry = interruptedGenerationRetryIndex != null,
                                onRetryGeneration = onRetryGeneration,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 40.dp, max = 260.dp),
                            )
                        }
                    }
                }

                Spacer(Modifier.height(panelGap))

                InputDock(
                    userInputText = userInputText,
                    enabled = !isGenerating,
                    hasScreenshot = hasScreenshot,
                    isGenerating = isGenerating,
                    onStopGeneration = onStopGeneration,
                    onTextChange = onTextChange,
                    onSend = onSend,
                    onPickImage = onPickImage,
                    onPickFile = onPickFile,
                    onCaptureCamera = onCaptureCamera,
                    onHeightChanged = { inputHeightPx = it },
                )

                Spacer(Modifier.height(16.dp))
            }
        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = screenMaxHeight * 0.84f),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.Bottom,
            ) {
                Surface(
                    modifier = Modifier
                        .weight(0.46f)
                        .heightIn(max = screenMaxHeight * 0.72f),
                    shape = RoundedCornerShape(24.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.96f),
                    contentColor = MaterialTheme.colorScheme.onSurface,
                    tonalElevation = 4.dp,
                    shadowElevation = 8.dp,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                ) {
                    Column(Modifier.padding(12.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_phoneai_mark),
                                contentDescription = "Epi AI",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                text = "Epi AI",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        if (screenshotRequested) {
                            ScreenshottingIndicator()
                        } else if (displayStatusText.isNotBlank()) {
                            StatusBanner(displayStatusText)
                        }
                    }
                }

                Surface(
                    modifier = Modifier
                        .weight(0.54f)
                        .heightIn(min = 220.dp, max = screenMaxHeight * 0.84f),
                    shape = RoundedCornerShape(24.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.96f),
                    contentColor = MaterialTheme.colorScheme.onSurface,
                    tonalElevation = 4.dp,
                    shadowElevation = 8.dp,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                ) {
                    Column(Modifier.padding(12.dp)) {
                        HeaderRow(
                            statusText = displayStatusText,
                            isLoading = isLoading,
                            isGenerating = showGenerationLoading,
                            onStopGeneration = onStopGeneration,
                            onOpenFullApp = onOpenFullApp,
                            onDismiss = onDismiss,
                        )
                        Spacer(Modifier.height(8.dp))
                        ConversationList(
                            items = conversationItems,
                            onFullscreen = { fullscreenBitmap = it },
                            isGenerating = showGenerationLoading,
                            loadingStatus = loadingStatus,
                            onStopGeneration = onStopGeneration,
                            showInterruptedRetry = interruptedGenerationRetryIndex != null,
                            onRetryGeneration = onRetryGeneration,
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f),
                        )
                        Spacer(Modifier.height(8.dp))
                        InputDockContent(
                            userInputText = userInputText,
                            enabled = !isGenerating,
                            hasScreenshot = hasScreenshot,
                            isGenerating = isGenerating,
                            onStopGeneration = onStopGeneration,
                            onTextChange = onTextChange,
                            onSend = onSend,
                            onPickImage = onPickImage,
                            onPickFile = onPickFile,
                            onCaptureCamera = onCaptureCamera,
                        )
                    }
                }
            }
        }

            if ((screenshotBitmap != null && hasScreenshot) || screenshotRequested) {
                PendingScreenshotCard(
                    bitmap = if (hasScreenshot) screenshotBitmap else null,
                    isLoading = screenshotRequested,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(bottom = inputHeight + 28.dp, end = 2.dp),
                )
            }
        }
        }

        fullscreenBitmap?.let { bmp ->
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.92f))
                    .clickable { fullscreenBitmap = null },
                contentAlignment = Alignment.Center,
            ) {
                Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = null,
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    contentScale = ContentScale.Fit,
                )
            }
        }
    }
}


// ── Sub-composables ──────────────────────────────────────────────

@Composable
private fun WindowControlsCard(
    onDismiss: () -> Unit,
    onOpenFullApp: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.96f),
        contentColor = MaterialTheme.colorScheme.onSurface,
        tonalElevation = 2.dp,
        shadowElevation = 6.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
    ) {
        Row(
            modifier = Modifier.padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FloatingToolButton(
                selected = false,
                onClick = onDismiss,
                contentDescription = tr("关闭悬浮窗", "Close floating panel"),
            ) {
                Icon(Icons.Filled.Close, contentDescription = null, modifier = Modifier.size(18.dp))
            }
            FloatingToolButton(
                selected = false,
                onClick = onOpenFullApp,
                contentDescription = tr("打开完整应用", "Open full app"),
            ) {
                Icon(Icons.Filled.OpenInFull, contentDescription = null, modifier = Modifier.size(18.dp))
            }
        }
    }
}

@Composable
private fun CaptureControlsCard(
    captureMode: CaptureSelectionMode?,
    screenshotRequested: Boolean,
    onCaptureModeChange: (CaptureSelectionMode?) -> Unit,
    onCaptureFullScreen: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.96f),
        contentColor = MaterialTheme.colorScheme.onSurface,
        tonalElevation = 2.dp,
        shadowElevation = 6.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
    ) {
        Row(
            modifier = Modifier.padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FloatingToolButton(
                selected = captureMode == CaptureSelectionMode.Rectangle,
                onClick = {
                    onCaptureModeChange(
                        if (captureMode == CaptureSelectionMode.Rectangle) null else CaptureSelectionMode.Rectangle,
                    )
                },
                contentDescription = tr("矩形框选", "Rectangle selection"),
            ) {
                Icon(Icons.Filled.CropSquare, contentDescription = null, modifier = Modifier.size(18.dp))
            }
            FloatingToolButton(
                selected = captureMode == CaptureSelectionMode.Freeform,
                onClick = {
                    onCaptureModeChange(
                        if (captureMode == CaptureSelectionMode.Freeform) null else CaptureSelectionMode.Freeform,
                    )
                },
                contentDescription = tr("自由形状框选", "Freeform selection"),
            ) {
                Icon(Icons.Filled.Gesture, contentDescription = null, modifier = Modifier.size(18.dp))
            }
            FloatingToolButton(
                selected = screenshotRequested,
                onClick = onCaptureFullScreen,
                enabled = !screenshotRequested,
                contentDescription = tr("截取全屏", "Capture full screen"),
            ) {
                if (screenshotRequested) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                    )
                } else {
                    Icon(Icons.Filled.CropFree, contentDescription = null, modifier = Modifier.size(18.dp))
                }
            }
        }
    }
}

@Composable
private fun FloatingToolButton(
    selected: Boolean,
    onClick: () -> Unit,
    contentDescription: String,
    enabled: Boolean = true,
    content: @Composable () -> Unit,
) {
    val colors = IconButtonDefaults.filledTonalIconButtonColors(
        containerColor = if (selected) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f)
        },
        contentColor = if (selected) {
            MaterialTheme.colorScheme.onPrimaryContainer
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        },
    )
    FilledTonalIconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.size(38.dp),
        colors = colors,
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
            content()
        }
    }
}

@Composable
private fun PendingScreenshotCard(
    bitmap: Bitmap?,
    isLoading: Boolean,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier
            .width(136.dp)
            .height(92.dp),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.96f),
        contentColor = MaterialTheme.colorScheme.onSurface,
        tonalElevation = 2.dp,
        shadowElevation = 7.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(4.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)),
            contentAlignment = Alignment.Center,
        ) {
            if (bitmap != null) {
                Image(
                    bitmap = bitmap.asImageBitmap(),
                    contentDescription = tr("待发送截图", "Pending screenshot"),
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                )
            }
            if (isLoading) {
                CircularProgressIndicator(
                    modifier = Modifier.size(22.dp),
                    strokeWidth = 2.dp,
                )
            }
        }
    }
}

@Composable
private fun SelectionOverlay(
    captureMode: CaptureSelectionMode?,
    captureUiHidden: Boolean,
    onSelectionStarted: () -> Unit,
    onSelectionFinished: (CaptureSelection) -> Unit,
    onSelectionCancelled: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }
    var canvasOriginOnScreen by remember { mutableStateOf(Offset.Zero) }
    var points by remember { mutableStateOf<List<Offset>>(emptyList()) }
    var drawingMode by remember { mutableStateOf<CaptureSelectionMode?>(null) }

    LaunchedEffect(captureUiHidden, captureMode) {
        if (!captureUiHidden && drawingMode == null) points = emptyList()
        if (captureMode == null) {
            points = emptyList()
            drawingMode = null
        }
    }

    Box(
        modifier = modifier
            .onGloballyPositioned { coordinates ->
                canvasSize = coordinates.size
                canvasOriginOnScreen = coordinates.positionOnScreen()
            }
            .pointerInput(captureMode) {
                if (captureMode == null) return@pointerInput
                detectDragGestures(
                    onDragStart = { offset ->
                        drawingMode = captureMode
                        points = listOf(offset)
                        onSelectionStarted()
                    },
                    onDrag = { change, _ ->
                        val mode = drawingMode ?: return@detectDragGestures
                        change.consume()
                        val next = points + change.position
                        points = if (mode == CaptureSelectionMode.Rectangle && next.size > 2) {
                            listOf(next.first(), next.last())
                        } else {
                            next
                        }
                    },
                    onDragEnd = {
                        val mode = drawingMode
                        val selectedPoints = points
                        drawingMode = null
                        if (mode != null && selectedPoints.size >= 2 && canvasSize.width > 0 && canvasSize.height > 0) {
                            onSelectionFinished(
                                CaptureSelection(
                                    mode = mode,
                                    points = selectedPoints.map { CapturePoint(it.x, it.y) },
                                    viewWidth = canvasSize.width,
                                    viewHeight = canvasSize.height,
                                    viewLeftOnScreen = canvasOriginOnScreen.x,
                                    viewTopOnScreen = canvasOriginOnScreen.y,
                                    screenWidth = context.resources.displayMetrics.widthPixels,
                                    screenHeight = context.resources.displayMetrics.heightPixels,
                                ),
                            )
                        } else {
                            points = emptyList()
                            onSelectionCancelled()
                        }
                    },
                    onDragCancel = {
                        drawingMode = null
                        points = emptyList()
                        onSelectionCancelled()
                    },
                )
            },
    ) {
        if (captureUiHidden || points.isNotEmpty()) {
            Canvas(Modifier.fillMaxSize()) {
                if (captureUiHidden) {
                    drawRect(Color.Black.copy(alpha = 0.08f))
                }
                val mode = drawingMode ?: captureMode
                if (mode != null && points.size >= 2) {
                    val stroke = Stroke(
                        width = 4.dp.toPx(),
                        cap = StrokeCap.Round,
                        join = StrokeJoin.Round,
                    )
                    val color = Color(0xFF64D2FF)
                    if (mode == CaptureSelectionMode.Rectangle) {
                        val start = points.first()
                        val end = points.last()
                        drawRect(
                            color = color,
                            topLeft = Offset(min(start.x, end.x), min(start.y, end.y)),
                            size = Size(abs(end.x - start.x), abs(end.y - start.y)),
                            style = stroke,
                        )
                    } else {
                        val path = Path().apply {
                            moveTo(points.first().x, points.first().y)
                            points.drop(1).forEach { lineTo(it.x, it.y) }
                        }
                        drawPath(path = path, color = color, style = stroke)
                    }
                }
            }
        }
    }
}

@Composable
private fun HeaderRow(
    statusText: String,
    isLoading: Boolean,
    isGenerating: Boolean,
    onStopGeneration: () -> Unit,
    onOpenFullApp: (() -> Unit)? = null,
    onDismiss: (() -> Unit)? = null,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_phoneai_mark),
                contentDescription = "Epi AI",
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = "Epi AI",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
        Spacer(Modifier.width(6.dp))
        if (isLoading) {
            CircularProgressIndicator(
                modifier = Modifier.size(14.dp),
                strokeWidth = 2.dp,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        Spacer(Modifier.weight(1f))
        Text(
            text = statusText,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            modifier = Modifier.weight(1f, fill = false),
        )
        Spacer(Modifier.width(4.dp))
        if (isGenerating) {
            TextButton(
                onClick = onStopGeneration,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
            ) {
                Text(tr("停止", "Stop"), fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
            }
        }
        if (onOpenFullApp != null) {
            TextButton(
                onClick = onOpenFullApp,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.primary),
            ) {
                Text(tr("全屏", "Full"), fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
            }
        }
        if (onDismiss != null) {
            TextButton(
                onClick = onDismiss,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurfaceVariant),
            ) {
                Text(tr("关闭", "Close"), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun ScreenshotPreview(bitmap: Bitmap, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.5f),
        contentColor = MaterialTheme.colorScheme.onSurface,
        tonalElevation = 1.dp,
    ) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            Image(
                bitmap = bitmap.asImageBitmap(),
                contentDescription = tr("屏幕截图", "Screenshot"),
                modifier = Modifier
                    .fillMaxSize()
                    .clip(RoundedCornerShape(10.dp)),
            )
        }
    }
}

@Composable
private fun ScreenshottingIndicator() {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 8.dp),
    ) {
        CircularProgressIndicator(
            modifier = Modifier.size(16.dp),
            strokeWidth = 2.dp,
            color = MaterialTheme.colorScheme.primary,
        )
        Spacer(Modifier.width(10.dp))
        Text(
            text = tr("正在截取屏幕...", "Capturing screen..."),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun StatusBanner(text: String) {
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.6f),
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSecondaryContainer,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
        )
    }
}

@Composable
private fun InputDock(
    userInputText: String,
    enabled: Boolean,
    hasScreenshot: Boolean,
    isGenerating: Boolean,
    onStopGeneration: () -> Unit,
    onTextChange: (String) -> Unit,
    onSend: () -> Unit,
    onPickImage: (() -> Unit)?,
    onPickFile: (() -> Unit)?,
    onCaptureCamera: (() -> Unit)?,
    onHeightChanged: (Int) -> Unit,
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .onSizeChanged { onHeightChanged(it.height) },
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.96f),
        contentColor = MaterialTheme.colorScheme.onSurface,
        tonalElevation = 2.dp,
        shadowElevation = 6.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
    ) {
        InputDockContent(
            userInputText = userInputText,
            enabled = enabled,
            hasScreenshot = hasScreenshot,
            isGenerating = isGenerating,
            onStopGeneration = onStopGeneration,
            onTextChange = onTextChange,
            onSend = onSend,
            onPickImage = onPickImage,
            onPickFile = onPickFile,
            onCaptureCamera = onCaptureCamera,
            embeddedInSurface = true,
        )
    }
}

@Composable
private fun InputDockContent(
    userInputText: String,
    enabled: Boolean,
    hasScreenshot: Boolean,
    isGenerating: Boolean,
    onStopGeneration: () -> Unit,
    onTextChange: (String) -> Unit,
    onSend: () -> Unit,
    onPickImage: (() -> Unit)?,
    onPickFile: (() -> Unit)?,
    onCaptureCamera: (() -> Unit)? = null,
    embeddedInSurface: Boolean = false,
) {
    val rowContent: @Composable () -> Unit = {
        InputRow(
            text = userInputText,
            onTextChange = onTextChange,
            onSend = onSend,
            enabled = enabled,
            hasScreenshot = hasScreenshot,
            isGenerating = isGenerating,
            onStopGeneration = onStopGeneration,
            placeholder = if (hasScreenshot) {
                tr("输入指令或直接发送…", "Enter command or send…")
            } else {
                tr("问点什么，或输入手机指令…", "Ask anything or give a phone command…")
            },
            onPickImage = onPickImage,
            onPickFile = onPickFile,
            onCaptureCamera = onCaptureCamera,
        )
    }
    if (embeddedInSurface) {
        rowContent()
    } else {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            contentColor = MaterialTheme.colorScheme.onSurface,
            tonalElevation = 2.dp,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
        ) {
            rowContent()
        }
    }
}

@Composable
private fun ConversationList(
    items: List<ChatItem>,
    onFullscreen: ((Bitmap) -> Unit)? = null,
    isGenerating: Boolean = false,
    loadingStatus: String = "",
    onStopGeneration: () -> Unit = {},
    showInterruptedRetry: Boolean = false,
    onRetryGeneration: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val scrollState = rememberScrollState()

    LaunchedEffect(items.size, isGenerating) {
        if (items.isNotEmpty() || isGenerating) {
            withFrameNanos { }
            scrollState.animateScrollTo(scrollState.maxValue)
        }
    }

    Column(
        modifier = modifier.verticalScroll(scrollState),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Spacer(Modifier.height(2.dp))
        items.filterNot { item ->
            item is ChatItem.Card && (
                item.deleted ||
                    item.batchId != SharedAgent.activeCardBatchId ||
                    item.placement != "inline"
                )
        }.forEach { item ->
            key(
                when (item) {
                    is ChatItem.Card -> item.id
                    else -> "${item::class.simpleName}:${item.ts}:${item.hashCode()}"
                },
            ) {
                ConversationBubble(item = item, onFullscreen = onFullscreen)
            }
        }
        if (showInterruptedRetry && onRetryGeneration != null && !isGenerating) {
            key("interrupted-generation-retry") {
                InterruptedGenerationBubble(onRetry = onRetryGeneration)
            }
        }
        if (isGenerating) {
            key("generation-loading") {
                GenerationLoadingCard(
                    onStop = if (loadingStatus == "AI 正在生成..." || loadingStatus == "Generating...") onStopGeneration else null,
                    compact = true,
                    statusText = loadingStatus,
                )
            }
        }
        Spacer(Modifier.height(2.dp))
    }
} // close ConversationList

@Composable
private fun InterruptedGenerationBubble(onRetry: () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surfaceContainer,
        contentColor = MaterialTheme.colorScheme.onSurface,
        shape = RoundedCornerShape(14.dp),
        tonalElevation = 1.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
    ) {
        Row(
            modifier = Modifier.padding(start = 10.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = tr("生成已停止，可清除未完成记录后重试", "Generation stopped. Clear the unfinished record and retry."),
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TextButton(
                onClick = onRetry,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.primary),
            ) {
                Icon(Icons.Filled.Refresh, contentDescription = tr("重新生成", "Regenerate"), modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(3.dp))
                Text(tr("重试", "Retry"), fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun ConversationBubble(item: ChatItem, onFullscreen: ((Bitmap) -> Unit)? = null) {
    when (item) {
        is ChatItem.User -> TextBubble(item.text, item.ts, alignEnd = true, isPrimary = true)
        is ChatItem.Assistant -> AssistantTextBubble(item)
        is ChatItem.ShortTermMemory -> ShortTermMemoryToolCard(item, compact = true)
        is ChatItem.Err -> TextBubble(tr("错误：${item.text}", "Error: ${item.text}"), item.ts, alignEnd = false, isMuted = true, isError = true)
        is ChatItem.Tool -> ToolChip(item.name, item.arguments, item.result, item.ts)
        is ChatItem.ScheduledCallback -> TextBubble(
            tr("⏱ 定时回调\n${item.text}", "⏱ Scheduled callback\n${item.text}"),
            item.ts,
            alignEnd = false,
            isMuted = true,
        )
        is ChatItem.CardAction -> ActionChip(item.action, item.ts)
        is ChatItem.Attachment -> AttachmentBubble(item, onFullscreen)
        is ChatItem.Card -> CardInfoBubble(item)
    }
}

@Composable
private fun AssistantTextBubble(item: ChatItem.Assistant) {
    val context = LocalContext.current
    val tts = remember { TtsPlaybackController(context, {}, {}) }
    var ttsState by remember { mutableStateOf("idle") }

    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
        horizontalArrangement = Arrangement.Start,
    ) {
        Surface(
            tonalElevation = 1.dp,
            color = MaterialTheme.colorScheme.surfaceContainer,
            contentColor = MaterialTheme.colorScheme.onSurface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
            shape = RoundedCornerShape(topStart = 6.dp, topEnd = 18.dp, bottomStart = 18.dp, bottomEnd = 18.dp),
            modifier = Modifier.widthIn(max = 300.dp),
        ) {
            Column(Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
                SelectionContainer {
                    MarkdownMessageText(
                        text = item.text,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(item.ts, style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f))
                    Row {
                        if (ttsState == "speaking" || ttsState == "paused") {
                            TextButton(
                                onClick = { tts.stop(); ttsState = "idle" },
                                contentPadding = PaddingValues(horizontal = 2.dp),
                            ) {
                                Icon(Icons.Filled.Stop, contentDescription = tr("停止朗读", "Stop speaking"), modifier = Modifier.size(16.dp))
                            }
                        }
                        TextButton(onClick = {
                            when (ttsState) {
                                "speaking" -> { tts.pause(); ttsState = "paused" }
                                "paused" -> { tts.resume(); ttsState = "speaking" }
                                "idle" -> { ttsState = "speaking"; tts.speak(item.text, 1.0f) }
                            }
                        }, contentPadding = PaddingValues(horizontal = 2.dp)) {
                            Icon(
                                imageVector = when (ttsState) {
                                    "speaking" -> Icons.Filled.Pause
                                    "paused" -> Icons.Filled.PlayArrow
                                    else -> Icons.AutoMirrored.Filled.VolumeUp
                                },
                                contentDescription = when (ttsState) {
                                    "speaking" -> tr("暂停朗读", "Pause speaking")
                                    "paused" -> tr("继续朗读", "Resume speaking")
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

    DisposableEffect(Unit) { onDispose { tts.shutdown() } }
}

@Composable
private fun TextBubble(
    text: String,
    ts: String,
    alignEnd: Boolean,
    isPrimary: Boolean = false,
    isMuted: Boolean = false,
    isError: Boolean = false,
    renderMarkdown: Boolean = false,
) {
    val containerColor = when {
        isError -> MaterialTheme.colorScheme.errorContainer
        isPrimary -> MaterialTheme.colorScheme.primaryContainer
        else -> MaterialTheme.colorScheme.surfaceContainer
    }
    val contentColor = when {
        isError -> MaterialTheme.colorScheme.onErrorContainer
        isPrimary -> MaterialTheme.colorScheme.onPrimaryContainer
        else -> MaterialTheme.colorScheme.onSurface
    }
    val bubbleShape = if (alignEnd) {
        RoundedCornerShape(topStart = 18.dp, topEnd = 6.dp, bottomStart = 18.dp, bottomEnd = 18.dp)
    } else {
        RoundedCornerShape(topStart = 6.dp, topEnd = 18.dp, bottomStart = 18.dp, bottomEnd = 18.dp)
    }
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
        horizontalArrangement = if (alignEnd) Arrangement.End else Arrangement.Start,
    ) {
        Surface(
            tonalElevation = 1.dp,
            color = containerColor,
            contentColor = contentColor,
            shape = bubbleShape,
            border = if (!isPrimary && !isError) {
                BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
            } else {
                null
            },
            modifier = Modifier.widthIn(max = 300.dp),
        ) {
            Column(Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
                SelectionContainer {
                    if (renderMarkdown) {
                        MarkdownMessageText(
                            text = text,
                            style = MaterialTheme.typography.bodySmall,
                            color = contentColor,
                        )
                    } else {
                        Text(text, style = MaterialTheme.typography.bodySmall, color = contentColor)
                    }
                }
                Text(ts, style = MaterialTheme.typography.labelSmall,
                    color = contentColor.copy(alpha = 0.6f))
            }
        }
    }
}

// ── Tool chip (collapsible, same as main ChatScreen) ─────────────

@Composable
private fun ToolChip(name: String, arguments: String, result: String, ts: String) {
    var expanded by remember(name, arguments, result, ts) { mutableStateOf(false) }
    val rows = remember(arguments) { floatToolArgs(arguments) }
    val outputScrollState = rememberScrollState()
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            contentColor = MaterialTheme.colorScheme.onSurface,
            shape = RoundedCornerShape(14.dp),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
            modifier = Modifier.clickable { expanded = !expanded }
        ) {
            Column(Modifier.padding(horizontal = 8.dp, vertical = 5.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(Icons.Filled.Build, contentDescription = null, modifier = Modifier.size(13.dp))
                    Text(name, style = MaterialTheme.typography.labelSmall)
                    Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(13.dp))
                    Text(ts, style = MaterialTheme.typography.labelSmall)
                }
                if (expanded) {
                    Spacer(Modifier.height(6.dp))
                    if (rows.isEmpty()) {
                        Text(tr("无参数", "No arguments"), style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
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
                            contentColor = MaterialTheme.colorScheme.onSurface,
                            shape = RoundedCornerShape(6.dp),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier.widthIn(min = 200.dp, max = 320.dp),
                        ) {
                            SelectionContainer {
                                Text(
                                    text = result,
                                    style = MaterialTheme.typography.bodySmall,
                                    fontFamily = FontFamily.Monospace,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(104.dp)
                                        .verticalScroll(outputScrollState)
                                        .padding(8.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ToolArgsTable(rows: List<Pair<String, String>>) {
    Column(Modifier.widthIn(min = 200.dp, max = 320.dp)) {
        Row(Modifier.fillMaxWidth().padding(bottom = 4.dp)) {
            Text(tr("参数", "Parameter"), modifier = Modifier.weight(0.35f), style = MaterialTheme.typography.labelSmall)
            Text(tr("值", "Value"), modifier = Modifier.weight(0.65f), style = MaterialTheme.typography.labelSmall)
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        rows.forEach { (key, value) ->
            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                Text(key, modifier = Modifier.weight(0.35f),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(value, modifier = Modifier.weight(0.65f),
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace)
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
        }
    }
}

// ── Card info (simplified card display for floating panel) ────────

@Composable
private fun CardInfoBubble(card: ChatItem.Card) {
    val context = LocalContext.current
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Surface(
            color = MaterialTheme.colorScheme.tertiaryContainer,
            contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.widthIn(max = 300.dp),
        ) {
            Column(Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
                if (card.id.startsWith("credential:")) {
                    TextButton(onClick = {
                        context.startActivity(android.content.Intent(context, com.phoneai.convo.MainActivity::class.java)
                            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
                    }) { Text(tr("打开主界面填写凭据", "Open the app to enter credentials")) }
                }
                Text(tr("📋 卡片 (${card.placement})", "📋 Card (${card.placement})"), style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onTertiaryContainer)
                Text(card.ts, style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onTertiaryContainer.copy(alpha = 0.5f))
            }
        }
    }
}

@Composable
private fun ActionChip(action: String, ts: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Surface(
            color = MaterialTheme.colorScheme.secondaryContainer,
            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
            shape = RoundedCornerShape(14.dp),
        ) {
            Text("👤 $action  $ts",
                Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
private fun AttachmentBubble(item: ChatItem.Attachment,
    onFullscreen: ((Bitmap) -> Unit)? = null,
) {
    val isImage = item.mimeType.startsWith("image/")
    val imageState = rememberAttachmentBitmap(item, maxDimension = 768)
    val bitmap = imageState.bitmap

    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), horizontalArrangement = Arrangement.End) {
        Surface(
            color = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            shape = RoundedCornerShape(topStart = 18.dp, topEnd = 6.dp, bottomStart = 18.dp, bottomEnd = 18.dp),
            modifier = Modifier.widthIn(max = 220.dp)
                .clickable { if (isImage) bitmap?.let { onFullscreen?.invoke(it) } }
        ) {
            Column(Modifier.padding(8.dp)) {
                if (isImage && bitmap != null) {
                    Image(bitmap = bitmap.asImageBitmap(), contentDescription = item.fileName,
                        modifier = Modifier.fillMaxWidth().heightIn(max = 150.dp).clip(RoundedCornerShape(8.dp)),
                        contentScale = ContentScale.Fit)
                } else if (isImage && imageState.isLoading) {
                    Box(
                        modifier = Modifier.fillMaxWidth().height(120.dp).clip(RoundedCornerShape(8.dp))
                            .background(MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.08f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.6f),
                        )
                    }
                } else {
                    // Non-image: show file icon + name
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            imageVector = if (isImage) Icons.Filled.PhotoCamera else Icons.Filled.AttachFile,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(item.fileName, style = MaterialTheme.typography.bodySmall)
                    }
                }
                Text(item.ts, style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.6f))
            }
        }
    }
}

// ── Tool argument helpers ─────────────────────────────────────────

private val floatToolJson = Json { ignoreUnknownKeys = true; isLenient = true }

private fun floatToolArgs(arguments: String): List<Pair<String, String>> {
    if (arguments.isBlank()) return emptyList()
    return try {
        val obj = floatToolJson.parseToJsonElement(arguments).jsonObject
        obj.entries.map { (key, value) -> key to floatCompactValue(value) }
    } catch (_: Exception) {
        listOf("raw" to arguments.take(200))
    }
}

private fun floatCompactValue(value: JsonElement): String {
    val text = if (value is JsonPrimitive) value.contentOrNull ?: value.toString() else value.toString()
    return if (text.length <= 200) text else text.take(200) + "…"
}

private fun localizeFloatingStatus(status: String, isChinese: Boolean): String {
    if (isChinese || status.isBlank()) return status
    return when {
        status == "就绪" -> "Ready"
        status.startsWith("就绪") -> status.replaceFirst("就绪", "Ready")
        status == "连接中…" || status == "连接中..." -> "Connecting…"
        status.contains("正在连接 LLM 服务") -> "Connecting to LLM service…"
        status.contains("正在连接基础服务") -> "Connecting to base service…"
        status.contains("检查 LLM 服务") -> "Checking LLM service…"
        status.contains("初始化") -> "Initializing…"
        status.contains("正在截取屏幕") -> "Capturing screen..."
        status.contains("截图已准备") -> "Screenshot ready"
        status.contains("已取消框选") -> "Selection cancelled"
        status.contains("截图需要 Android 14") -> "Screenshot requires Android 14+; type your message instead"
        status.contains("正在重新连接") -> "Reconnecting…"
        status.contains("消息已排队") -> "Message queued…"
        status.contains("正在分析截图") -> "Analyzing screenshot…"
        status.contains("思考中") -> "Thinking…"
        status.contains("正在重新生成") -> "Regenerating…"
        status.contains("AI 正在生成") -> "Generating..."
        status.contains("已就绪") -> status.replace("已就绪", "Ready")
        status.contains("截图获取失败") || status.contains("截图处理失败") || status.contains("截图异常") ->
            "Screenshot failed; please retry"
        status.contains("截图获取超时") -> "Screenshot timed out; please retry"
        status.contains("框选范围太小") -> "Selection too small; please select again"
        else -> status
    }
}

@Composable
private fun InputRow(
    text: String,
    onTextChange: (String) -> Unit,
    onSend: () -> Unit,
    enabled: Boolean,
    hasScreenshot: Boolean,
    isGenerating: Boolean,
    onStopGeneration: () -> Unit,
    placeholder: String,
    onPickImage: (() -> Unit)? = null,
    onPickFile: (() -> Unit)? = null,
    onCaptureCamera: (() -> Unit)? = null,
) {
    var showAttachmentMenu by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 6.dp, vertical = 6.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        if (onPickImage != null || onPickFile != null || onCaptureCamera != null) {
            Box {
                IconButton(
                    onClick = { showAttachmentMenu = true },
                    enabled = enabled,
                    modifier = Modifier.size(40.dp),
                    colors = IconButtonDefaults.iconButtonColors(
                        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    ),
                ) {
                    Icon(
                        Icons.Filled.Add,
                        contentDescription = tr("添加附件", "Add attachment"),
                        modifier = Modifier.size(22.dp),
                    )
                }
                DropdownMenu(
                    expanded = showAttachmentMenu,
                    onDismissRequest = { showAttachmentMenu = false },
                    shape = RoundedCornerShape(18.dp),
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                ) {
                    if (onPickImage != null) {
                        DropdownMenuItem(
                            text = { Text(tr("图片", "Photos")) },
                            leadingIcon = { Icon(Icons.Filled.Image, contentDescription = null) },
                            onClick = {
                                showAttachmentMenu = false
                                onPickImage()
                            },
                        )
                    }
                    if (onCaptureCamera != null) {
                        DropdownMenuItem(
                            text = { Text(tr("拍照", "Camera")) },
                            leadingIcon = { Icon(Icons.Filled.PhotoCamera, contentDescription = null) },
                            onClick = {
                                showAttachmentMenu = false
                                onCaptureCamera()
                            },
                        )
                    }
                    if (onPickFile != null) {
                        if (onPickImage != null || onCaptureCamera != null) {
                            HorizontalDivider()
                        }
                        DropdownMenuItem(
                            text = { Text(tr("其他", "Files")) },
                            leadingIcon = { Icon(Icons.Filled.AttachFile, contentDescription = null) },
                            onClick = {
                                showAttachmentMenu = false
                                onPickFile()
                            },
                        )
                    }
                }
            }
        }
        if (onCaptureCamera != null) {
            IconButton(
                onClick = onCaptureCamera,
                enabled = enabled,
                modifier = Modifier.size(40.dp),
                colors = IconButtonDefaults.iconButtonColors(
                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                ),
            ) {
                Icon(
                    Icons.Filled.PhotoCamera,
                    contentDescription = tr("拍照", "Camera"),
                    modifier = Modifier.size(22.dp),
                )
            }
        }
        Box(
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 6.dp, vertical = 10.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            BasicTextField(
                value = text,
                onValueChange = onTextChange,
                enabled = enabled,
                modifier = Modifier.fillMaxWidth(),
                textStyle = MaterialTheme.typography.bodyMedium.copy(
                    color = MaterialTheme.colorScheme.onSurface,
                ),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                maxLines = 4,
                decorationBox = { innerTextField ->
                    if (text.isEmpty()) {
                        Text(
                            text = placeholder,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    innerTextField()
                },
            )
        }
        if (isGenerating) {
            FilledIconButton(
                onClick = onStopGeneration,
                modifier = Modifier.size(40.dp),
                shape = CircleShape,
                colors = IconButtonDefaults.filledIconButtonColors(
                    containerColor = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                ),
            ) {
                Icon(
                    Icons.Filled.Stop,
                    contentDescription = tr("停止生成", "Stop generating"),
                    modifier = Modifier.size(20.dp),
                )
            }
        } else {
            FilledIconButton(
                onClick = onSend,
                enabled = enabled && (text.isNotBlank() || hasScreenshot),
                modifier = Modifier.size(40.dp),
                shape = CircleShape,
                colors = IconButtonDefaults.filledIconButtonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                    disabledContainerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                    disabledContentColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f),
                ),
            ) {
                Icon(
                    Icons.AutoMirrored.Filled.Send,
                    contentDescription = tr("发送", "Send"),
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}
