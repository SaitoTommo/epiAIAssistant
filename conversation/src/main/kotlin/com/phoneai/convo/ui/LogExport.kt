package com.phoneai.convo.ui

import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import com.phoneai.base.BaseEventLog
import com.phoneai.convo.BuildConfig
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

fun exportApplicationLog(context: Context) {
    val timestamp = LocalDateTime.now()
    val fileStamp = timestamp.format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"))
    val displayStamp = timestamp.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))
    val directory = File(context.cacheDir, "shared_logs").also { it.mkdirs() }
    val file = File(directory, "EpiAI-log-$fileStamp.txt")

    BaseEventLog.add("[LOG EXPORT] Preparing ${file.name}")
    val content = buildString {
        appendLine("Epi AI Assistant diagnostic log")
        appendLine("Exported: $displayStamp")
        appendLine("Version: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
        appendLine("Android API: ${android.os.Build.VERSION.SDK_INT}")
        appendLine("Device: ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}")
        appendLine()
        append(BaseEventLog.snapshot())
        appendLine()
    }
    file.writeText(content, Charsets.UTF_8)

    val uri = FileProvider.getUriForFile(
        context,
        "${context.packageName}.fileprovider",
        file,
    )
    val sendIntent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_STREAM, uri)
        putExtra(Intent.EXTRA_SUBJECT, AppLocale.tr(context, "Epi AI 日志 $displayStamp", "Epi AI Log $displayStamp"))
        clipData = ClipData.newUri(context.contentResolver, file.name, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(sendIntent, AppLocale.tr(context, "导出 Epi AI 日志", "Export Epi AI Log")))
}
