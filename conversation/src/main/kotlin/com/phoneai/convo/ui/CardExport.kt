package com.phoneai.convo.ui

import android.app.Activity
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.MediaStore
import android.view.View
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.sqrt
import kotlinx.coroutines.suspendCancellableCoroutine

private const val MAX_CARD_BITMAP_PIXELS = 24_000_000L
private const val OFFSCREEN_INITIAL_HEIGHT_PX = 320
private const val HEIGHT_SAMPLE_DELAY_MS = 50L
private const val MAX_HEIGHT_SAMPLE_ATTEMPTS = 12
private const val REQUIRED_STABLE_HEIGHT_SAMPLES = 2

private class ExportWebView(context: Context) : WebView(context) {
    fun completeContentHeightPx(): Int = max(
        ceil(contentHeight * scale).toInt(),
        computeVerticalScrollRange(),
    ).coerceAtLeast(1)
}

data class CardThemePalette(
    val background: String,
    val surface: String,
    val surfaceContainer: String,
    val onSurface: String,
    val onSurfaceVariant: String,
    val primary: String,
    val onPrimary: String,
    val primaryContainer: String,
    val onPrimaryContainer: String,
    val secondary: String,
    val outline: String,
    val outlineVariant: String,
    val error: String,
    val errorContainer: String,
    val onErrorContainer: String,
)

val DEFAULT_LIGHT_CARD_PALETTE = CardThemePalette(
    background = "#f6f8fc",
    surface = "#fcfcff",
    surfaceContainer = "#e9eef6",
    onSurface = "#172033",
    onSurfaceVariant = "#475569",
    primary = "#4f46e5",
    onPrimary = "#ffffff",
    primaryContainer = "#e0e7ff",
    onPrimaryContainer = "#28236d",
    secondary = "#0f766e",
    outline = "#8492a6",
    outlineVariant = "#cbd5e1",
    error = "#ba1a1a",
    errorContainer = "#ffdad6",
    onErrorContainer = "#93000a",
)

val DEFAULT_DARK_CARD_PALETTE = CardThemePalette(
    background = "#0b1120",
    surface = "#111827",
    surfaceContainer = "#1e293b",
    onSurface = "#e5eaf2",
    onSurfaceVariant = "#cbd5e1",
    primary = "#a5b4fc",
    onPrimary = "#25205f",
    primaryContainer = "#3730a3",
    onPrimaryContainer = "#e0e7ff",
    secondary = "#5eead4",
    outline = "#94a3b8",
    outlineVariant = "#334155",
    error = "#ffb4ab",
    errorContainer = "#93000a",
    onErrorContainer = "#ffdad6",
)

fun ColorScheme.toCardThemePalette(): CardThemePalette {
    fun Color.toCssHex(): String = String.format(Locale.US, "#%06x", toArgb() and 0xFFFFFF)
    return CardThemePalette(
        background = background.toCssHex(),
        surface = surface.toCssHex(),
        surfaceContainer = surfaceContainer.toCssHex(),
        onSurface = onSurface.toCssHex(),
        onSurfaceVariant = onSurfaceVariant.toCssHex(),
        primary = primary.toCssHex(),
        onPrimary = onPrimary.toCssHex(),
        primaryContainer = primaryContainer.toCssHex(),
        onPrimaryContainer = onPrimaryContainer.toCssHex(),
        secondary = secondary.toCssHex(),
        outline = outline.toCssHex(),
        outlineVariant = outlineVariant.toCssHex(),
        error = error.toCssHex(),
        errorContainer = errorContainer.toCssHex(),
        onErrorContainer = onErrorContainer.toCssHex(),
    )
}

fun resolveAdaptiveCardPalettes(context: Context): Pair<CardThemePalette, CardThemePalette> {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        dynamicLightColorScheme(context).toCardThemePalette() to
            dynamicDarkColorScheme(context).toCardThemePalette()
    } else {
        DEFAULT_LIGHT_CARD_PALETTE to DEFAULT_DARK_CARD_PALETTE
    }
}

private fun CardThemePalette.toCssVariables(): String = buildString {
    appendLine("--phoneai-background:$background;")
    appendLine("--phoneai-surface:$surface;")
    appendLine("--phoneai-surface-container:$surfaceContainer;")
    appendLine("--phoneai-on-surface:$onSurface;")
    appendLine("--phoneai-on-surface-variant:$onSurfaceVariant;")
    appendLine("--phoneai-primary:$primary;")
    appendLine("--phoneai-on-primary:$onPrimary;")
    appendLine("--phoneai-primary-container:$primaryContainer;")
    appendLine("--phoneai-on-primary-container:$onPrimaryContainer;")
    appendLine("--phoneai-secondary:$secondary;")
    appendLine("--phoneai-outline:$outline;")
    appendLine("--phoneai-outline-variant:$outlineVariant;")
    appendLine("--phoneai-error:$error;")
    appendLine("--phoneai-error-container:$errorContainer;")
    appendLine("--phoneai-on-error-container:$onErrorContainer;")
}

fun buildCardDocument(
    html: String,
    reserveToolbarSpace: Boolean,
    darkTheme: Boolean? = null,
    lightPalette: CardThemePalette = DEFAULT_LIGHT_CARD_PALETTE,
    darkPalette: CardThemePalette = DEFAULT_DARK_CARD_PALETTE,
): String = buildString {
    val themeAttribute = when (darkTheme) {
        true -> " data-phoneai-theme='dark'"
        false -> " data-phoneai-theme='light'"
        null -> ""
    }
    append("<!DOCTYPE html><html$themeAttribute><head><meta charset='utf-8'>")
    append("<meta name='viewport' content='width=device-width, initial-scale=1'>")
    append("<meta name='color-scheme' content='light dark'>")
    append("<style>")
    append(
        """
        :root{
          color-scheme:light dark;
          --phoneai-font-family:system-ui,-apple-system,BlinkMacSystemFont,"Segoe UI",Roboto,"Noto Sans CJK SC","Noto Sans SC",Arial,sans-serif;
          ${lightPalette.toCssVariables()}
        }
        @media (prefers-color-scheme:dark){
          :root:not([data-phoneai-theme]){
            ${darkPalette.toCssVariables()}
          }
        }
        :root[data-phoneai-theme='dark']{
          ${darkPalette.toCssVariables()}
        }
        html,body{
          margin:0;
          padding:0;
          color:var(--phoneai-on-surface);
          background:transparent!important;
          font-family:var(--phoneai-font-family);
        }
        body{padding-top:${if (reserveToolbarSpace) 44 else 0}px;box-sizing:border-box;}
        a{text-decoration:none}
        .phoneai-card-host{
          color:var(--phoneai-on-surface);
          background:transparent!important;
          background-color:transparent!important;
          font-family:var(--phoneai-font-family);
        }
        .phoneai-card-host :where(h1,h2,h3,h4,h5,h6,p,span,div,li,label,td,th,strong,small,a,button):not([data-phoneai-tone]){
          color:var(--phoneai-on-surface)!important;
        }
        .phoneai-card-host [data-phoneai-tone='primary']{color:var(--phoneai-primary)!important}
        .phoneai-card-host [data-phoneai-tone='secondary']{color:var(--phoneai-on-surface-variant)!important}
        .phoneai-card-host [data-phoneai-tone='error']{color:var(--phoneai-error)!important}
        .phoneai-card-host [data-phoneai-tone='on-primary']{color:var(--phoneai-on-primary)!important}
        .phoneai-card-host [data-phoneai-tone='on-primary-container']{color:var(--phoneai-on-primary-container)!important}
        .phoneai-card-host [data-phoneai-tone='on-error-container']{color:var(--phoneai-on-error-container)!important}
        .phoneai-card-host :where(input,textarea,select){
          color:var(--phoneai-on-surface)!important;
          caret-color:var(--phoneai-primary);
          background-color:var(--phoneai-surface-container)!important;
          border-color:var(--phoneai-outline)!important;
          font-family:var(--phoneai-font-family)!important;
        }
        .phoneai-card-host :where(input,textarea)::placeholder{
          color:var(--phoneai-on-surface-variant)!important;
          opacity:1;
        }
        .phoneai-card-host svg:not([data-phoneai-multicolor]){
          color:inherit;
        }
        .phoneai-card-host svg:not([data-phoneai-multicolor]) :where(path,circle,rect,polygon,polyline,line,ellipse):not([fill='none']){
          fill:currentColor!important;
        }
        .phoneai-card-host svg:not([data-phoneai-multicolor]) :where(path,circle,rect,polygon,polyline,line,ellipse)[stroke]:not([stroke='none']){
          stroke:currentColor!important;
        }
        """.trimIndent()
    )
    append("</style></head><body><div class='phoneai-card-host'>")
    append(html)
    append("</div><style>")
    append(".phoneai-card-host{background:transparent!important;background-color:transparent!important;}")
    append(".phoneai-card-host> :not(style){background:transparent!important;background-color:transparent!important;}")
    append("</style></body></html>")
}

/**
 * Renders a card in a dedicated software WebView whose viewport is resized to
 * the document's real content height. This avoids capturing only the visible
 * on-screen WebView tiles when a card is taller than its initial viewport.
 */
suspend fun renderFullCardBitmap(
    context: Context,
    document: String,
    widthPx: Int,
    backgroundColor: Int,
    traceId: String,
): Bitmap = renderFullWebViewBitmap(
    context = context,
    document = document,
    widthPx = widthPx,
    backgroundColor = backgroundColor,
    traceId = traceId,
    initialViewportHeightPx = OFFSCREEN_INITIAL_HEIGHT_PX,
    contentKind = "card",
)

/**
 * Conversation exports are full HTML documents, not intrinsic-height cards.
 * Give them a real document viewport so their flex/block layout is established
 * before reading the complete scroll content height.
 */
suspend fun renderFullConversationBitmap(
    context: Context,
    document: String,
    widthPx: Int,
    backgroundColor: Int,
    traceId: String,
): Bitmap = renderFullWebViewBitmap(
    context = context,
    document = document,
    widthPx = widthPx,
    backgroundColor = backgroundColor,
    traceId = traceId,
    initialViewportHeightPx = context.resources.displayMetrics.heightPixels.coerceAtLeast(1),
    contentKind = "conversation",
)

private suspend fun renderFullWebViewBitmap(
    context: Context,
    document: String,
    widthPx: Int,
    backgroundColor: Int,
    traceId: String,
    initialViewportHeightPx: Int,
    contentKind: String,
): Bitmap = suspendCancellableCoroutine { continuation ->
    val safeWidth = widthPx.coerceAtLeast(context.resources.displayMetrics.widthPixels.coerceAtLeast(1))
    val startedAt = SystemClock.elapsedRealtime()
    // An off-screen WebView is never attached to a window. View.post/postDelayed
    // therefore queues work until an attachment that will never happen. Use a
    // main-looper Handler for every deferred render step instead.
    val mainHandler = Handler(Looper.getMainLooper())
    ExportTrace.log(
        traceId,
        "WEBVIEW CREATE",
        "kind=$contentKind requestedWidth=$widthPx safeWidth=$safeWidth initialHeight=$initialViewportHeightPx screen=${context.resources.displayMetrics.widthPixels}x${context.resources.displayMetrics.heightPixels} htmlChars=${document.length} background=${String.format("#%08X", backgroundColor)} thread=${Thread.currentThread().name}",
    )
    val webView = ExportWebView(context)
    var completed = false

    fun finish(result: Result<Bitmap>) {
        if (completed) {
            ExportTrace.log(traceId, "WEBVIEW FINISH IGNORED", "alreadyCompleted=true")
            return
        }
        completed = true
        mainHandler.removeCallbacksAndMessages(null)
        result.fold(
            onSuccess = {
                ExportTrace.log(
                    traceId,
                    "WEBVIEW BITMAP READY",
                    "bitmap=${it.width}x${it.height} bytes=${it.allocationByteCount} elapsedMs=${SystemClock.elapsedRealtime() - startedAt}",
                )
            },
            onFailure = { ExportTrace.failure(traceId, "WEBVIEW RENDER", it) },
        )
        webView.stopLoading()
        webView.destroy()
        ExportTrace.log(traceId, "WEBVIEW DESTROYED", "continuationActive=${continuation.isActive}")
        if (continuation.isActive) {
            result.fold(
                onSuccess = { continuation.resume(it) },
                onFailure = { continuation.resumeWith(Result.failure(it)) },
            )
        }
    }

    fun render(
        attempt: Int = 0,
        previousHeight: Int = -1,
        stableSamples: Int = 0,
    ) {
        mainHandler.postDelayed({
            if (completed) return@postDelayed
            try {
                val contentHeight = webView.completeContentHeightPx()
                val nextStableSamples = if (contentHeight == previousHeight) stableSamples + 1 else 0
                if (
                    attempt < MAX_HEIGHT_SAMPLE_ATTEMPTS &&
                    (contentHeight <= 1 || nextStableSamples < REQUIRED_STABLE_HEIGHT_SAMPLES)
                ) {
                    ExportTrace.log(
                        traceId,
                        "WEBVIEW HEIGHT RETRY",
                        "attempt=$attempt contentHeight=$contentHeight raw=${webView.contentHeight} scrollRange=${webView.completeContentHeightPx()} scale=${webView.scale} stableSamples=$nextStableSamples",
                    )
                    render(attempt + 1, contentHeight, nextStableSamples)
                    return@postDelayed
                }
                val sourceHeight = contentHeight.coerceAtLeast(1)
                val outputScale = if (safeWidth.toLong() * sourceHeight <= MAX_CARD_BITMAP_PIXELS) {
                    1f
                } else {
                    sqrt(MAX_CARD_BITMAP_PIXELS.toDouble() / (safeWidth.toLong() * sourceHeight)).toFloat()
                }
                val outputWidth = (safeWidth * outputScale).toInt().coerceAtLeast(1)
                val outputHeight = (sourceHeight * outputScale).toInt().coerceAtLeast(1)
                ExportTrace.log(
                    traceId,
                    "WEBVIEW MEASURE",
                    "attempt=$attempt contentHeight=$contentHeight source=${safeWidth}x$sourceHeight output=${outputWidth}x$outputHeight scale=$outputScale pixels=${outputWidth.toLong() * outputHeight}",
                )
                webView.measure(
                    View.MeasureSpec.makeMeasureSpec(safeWidth, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(sourceHeight, View.MeasureSpec.EXACTLY),
                )
                webView.layout(0, 0, safeWidth, sourceHeight)
                webView.scrollTo(0, 0)
                webView.invalidate()
                mainHandler.postDelayed({
                    if (completed) return@postDelayed
                    try {
                        val bitmap = Bitmap.createBitmap(outputWidth, outputHeight, Bitmap.Config.ARGB_8888)
                        val canvas = Canvas(bitmap)
                        canvas.drawColor(backgroundColor)
                        canvas.scale(outputScale, outputScale)
                        webView.draw(canvas)
                        ExportTrace.log(traceId, "WEBVIEW DRAW COMPLETE")
                        finish(Result.success(bitmap))
                    } catch (e: Throwable) {
                        finish(Result.failure(e))
                    }
                }, HEIGHT_SAMPLE_DELAY_MS)
            } catch (e: Throwable) {
                finish(Result.failure(e))
            }
        }, if (attempt == 0) 32L else HEIGHT_SAMPLE_DELAY_MS)
    }

    webView.apply {
        setLayerType(View.LAYER_TYPE_SOFTWARE, null)
        setWillNotDraw(false)
        setBackgroundColor(backgroundColor)
        isVerticalScrollBarEnabled = false
        settings.javaScriptEnabled = false
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        settings.blockNetworkLoads = true
        settings.domStorageEnabled = false
        webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView, url: String?) {
                super.onPageFinished(view, url)
                ExportTrace.log(
                    traceId,
                    "WEBVIEW PAGE FINISHED",
                    "url=$url contentHeight=${view.contentHeight} scale=${view.scale}",
                )
                render()
            }
        }
        measure(
            View.MeasureSpec.makeMeasureSpec(safeWidth, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(initialViewportHeightPx, View.MeasureSpec.EXACTLY),
        )
        layout(0, 0, safeWidth, initialViewportHeightPx)
        loadDataWithBaseURL(null, document, "text/html", "utf-8", null)
        ExportTrace.log(traceId, "WEBVIEW LOAD REQUESTED")
    }

    continuation.invokeOnCancellation {
        ExportTrace.log(traceId, "WEBVIEW CONTINUATION CANCELLED", "completed=$completed")
        if (!completed) {
            completed = true
            mainHandler.removeCallbacksAndMessages(null)
            mainHandler.post {
                webView.stopLoading()
                webView.destroy()
            }
        }
    }
}

fun shareCardBitmap(context: Context, bitmap: Bitmap, baseName: String, traceId: String) {
    val dir = File(context.cacheDir, "shared_cards").also { it.mkdirs() }
    val file = File(dir, "${safeName(baseName)}_${System.currentTimeMillis()}.png")
    ExportTrace.log(traceId, "SHARE FILE WRITE START", "path=${file.absolutePath} bitmap=${bitmap.width}x${bitmap.height}")
    val compressed = FileOutputStream(file).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    check(compressed) { AppLocale.tr(context, "PNG 压缩失败", "PNG compression failed") }
    ExportTrace.log(traceId, "SHARE FILE WRITE SUCCESS", "exists=${file.exists()} bytes=${file.length()}")
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    ExportTrace.log(traceId, "SHARE URI READY", "authority=${context.packageName}.fileprovider uri=$uri")
    val sendIntent = Intent(Intent.ACTION_SEND).apply {
        type = "image/png"
        putExtra(Intent.EXTRA_STREAM, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    val chooser = Intent.createChooser(sendIntent, AppLocale.tr(context, "分享完整卡片", "Share full card")).apply {
        if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    val handlers = context.packageManager.queryIntentActivities(sendIntent, 0)
    ExportTrace.log(
        traceId,
        "SHARE CHOOSER START",
        "handlers=${handlers.size} context=${context::class.java.simpleName} newTask=${context !is Activity}",
    )
    context.startActivity(chooser)
    ExportTrace.log(traceId, "SHARE CHOOSER DISPATCHED")
}

fun saveCardBitmap(context: Context, bitmap: Bitmap, baseName: String, traceId: String): String {
    val displayName = "${safeName(baseName)}_${System.currentTimeMillis()}.png"
    ExportTrace.log(
        traceId,
        "SAVE IMAGE START",
        "name=$displayName api=${Build.VERSION.SDK_INT} bitmap=${bitmap.width}x${bitmap.height}",
    )
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, displayName)
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/PhoneAI")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val uri = requireNotNull(context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values))
        ExportTrace.log(traceId, "SAVE IMAGE URI CREATED", "uri=$uri")
        val compressed = context.contentResolver.openOutputStream(uri)?.use {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
            ?: error(AppLocale.tr(context, "无法打开图片输出流", "Unable to open image output stream"))
        check(compressed) { AppLocale.tr(context, "PNG 压缩失败", "PNG compression failed") }
        values.clear()
        values.put(MediaStore.Images.Media.IS_PENDING, 0)
        val updated = context.contentResolver.update(uri, values, null, null)
        ExportTrace.log(traceId, "SAVE IMAGE SUCCESS", "uri=$uri pendingRowsUpdated=$updated")
        return AppLocale.tr(context, "图片已保存到 Pictures/PhoneAI/$displayName", "Image saved to Pictures/PhoneAI/$displayName")
    }
    val dir = File(context.getExternalFilesDir(Environment.DIRECTORY_PICTURES), "PhoneAI").also { it.mkdirs() }
    val file = File(dir, displayName)
    val compressed = FileOutputStream(file).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    check(compressed) { AppLocale.tr(context, "PNG 压缩失败", "PNG compression failed") }
    ExportTrace.log(traceId, "SAVE IMAGE SUCCESS", "path=${file.absolutePath} bytes=${file.length()}")
    return AppLocale.tr(context, "图片已保存到 ${dir.absolutePath}/$displayName", "Image saved to ${dir.absolutePath}/$displayName")
}

fun saveCardHtml(context: Context, document: String, baseName: String, traceId: String): String {
    val displayName = "${safeName(baseName)}_${System.currentTimeMillis()}.html"
    ExportTrace.log(traceId, "SAVE HTML START", "name=$displayName api=${Build.VERSION.SDK_INT} chars=${document.length}")
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, displayName)
            put(MediaStore.Downloads.MIME_TYPE, "text/html")
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/PhoneAI")
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val uri = requireNotNull(context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values))
        context.contentResolver.openOutputStream(uri)?.bufferedWriter(Charsets.UTF_8)?.use { it.write(document) }
            ?: error(AppLocale.tr(context, "无法打开 HTML 输出流", "Unable to open HTML output stream"))
        values.clear()
        values.put(MediaStore.Downloads.IS_PENDING, 0)
        val updated = context.contentResolver.update(uri, values, null, null)
        ExportTrace.log(traceId, "SAVE HTML SUCCESS", "uri=$uri pendingRowsUpdated=$updated")
        return AppLocale.tr(context, "HTML 已保存到 Downloads/PhoneAI/$displayName", "HTML saved to Downloads/PhoneAI/$displayName")
    }
    val dir = File(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "PhoneAI").also { it.mkdirs() }
    val file = File(dir, displayName)
    file.writeText(document, Charsets.UTF_8)
    ExportTrace.log(traceId, "SAVE HTML SUCCESS", "path=${file.absolutePath} bytes=${file.length()}")
    return AppLocale.tr(context, "HTML 已保存到 ${dir.absolutePath}/$displayName", "HTML saved to ${dir.absolutePath}/$displayName")
}

private fun safeName(value: String): String = value
    .replace(Regex("[^A-Za-z0-9._-]"), "_")
    .take(48)
    .ifBlank { "phoneai_card" }
