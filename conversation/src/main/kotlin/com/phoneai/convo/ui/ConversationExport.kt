package com.phoneai.convo.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import androidx.core.content.FileProvider
import com.phoneai.convo.agent.ChatItem
import com.phoneai.convo.llm.AppSettings
import java.io.File
import java.io.FileOutputStream
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

private const val MAX_TOOL_ARGUMENT_CHARS = 1_200
private const val MAX_TOOL_VALUE_CHARS = 320
private const val MAX_TOOL_RESULT_CHARS = 1_200
private val exportJson = Json { ignoreUnknownKeys = true }

/**
 * Builds one adaptive HTML document for a selected-message share. The document
 * is rendered by the same full-height off-screen WebView used for card export,
 * so Markdown, cards, images, and long content share one layout engine.
 */
fun buildConversationShareDocument(
    items: List<ChatItem>,
    darkTheme: Boolean,
    palette: CardThemePalette? = null,
): String {
    val isChinese = appIsChinese()
    val blocks = items.joinToString("\n") { item -> shareBlockHtml(item, isChinese) }
    val snippet = """
        <main class="conversation-export">
          <style>
            .conversation-export{
              box-sizing:border-box;
              width:100%;
              padding:24px;
              display:flex;
              flex-direction:column;
              gap:16px;
              font-family:var(--phoneai-font-family);
              color:var(--phoneai-on-surface);
              background:transparent!important;
            }
            .conversation-export .message{
              box-sizing:border-box;
              width:min(86%, 920px);
              padding:18px 20px;
              border:1px solid var(--phoneai-outline-variant);
              border-radius:22px;
              color:var(--phoneai-on-surface);
              background:var(--phoneai-surface);
              overflow-wrap:anywhere;
            }
            .conversation-export .message.user{
              align-self:flex-end;
              background:var(--phoneai-primary-container);
              color:var(--phoneai-on-primary-container);
            }
            .conversation-export .message.user .meta,
            .conversation-export .message.user .markdown :where(h1,h2,h3,h4,h5,h6,p,span,div,li,strong,em,del,code){
              color:var(--phoneai-on-primary-container)!important;
            }
            .conversation-export .message.assistant,
            .conversation-export .message.tool,
            .conversation-export .message.attachment,
            .conversation-export .message.card-action{align-self:flex-start}
            .conversation-export .message.error{
              align-self:flex-start;
              background:var(--phoneai-error-container);
              color:var(--phoneai-on-error-container);
            }
            .conversation-export .message.error .meta,
            .conversation-export .message.error .markdown :where(h1,h2,h3,h4,h5,h6,p,span,div,li,strong,em,del,code){
              color:var(--phoneai-on-error-container)!important;
            }
            .conversation-export .meta{
              margin-bottom:9px;
              font-size:12px;
              line-height:18px;
              color:var(--phoneai-on-surface-variant);
            }
            .conversation-export .user .meta{color:var(--phoneai-on-primary-container);opacity:.72}
            .conversation-export .error .meta{color:var(--phoneai-on-error-container);opacity:.76}
            .conversation-export .markdown{font-size:16px;line-height:1.58}
            .conversation-export .markdown>*:first-child{margin-top:0}
            .conversation-export .markdown>*:last-child{margin-bottom:0}
            .conversation-export .markdown h1{font-size:25px;line-height:1.25;margin:16px 0 8px}
            .conversation-export .markdown h2{font-size:21px;line-height:1.3;margin:14px 0 7px}
            .conversation-export .markdown h3{font-size:18px;line-height:1.35;margin:12px 0 6px}
            .conversation-export .markdown p{margin:7px 0}
            .conversation-export .markdown ul,.conversation-export .markdown ol{margin:7px 0;padding-left:24px}
            .conversation-export .markdown blockquote{
              margin:9px 0;padding:5px 12px;border-left:4px solid var(--phoneai-outline);
              color:var(--phoneai-on-surface-variant)
            }
            .conversation-export .markdown pre{
              margin:9px 0;padding:12px;border-radius:12px;overflow-wrap:anywhere;white-space:pre-wrap;
              background:var(--phoneai-surface-container);font-family:monospace;font-size:13px
            }
            .conversation-export .markdown code{
              padding:2px 5px;border-radius:5px;background:var(--phoneai-surface-container);
              font-family:monospace;font-size:.9em
            }
            .conversation-export .markdown pre code{padding:0;background:transparent}
            .conversation-export .markdown table{width:100%;border-collapse:collapse;margin:9px 0;font-size:14px}
            .conversation-export .markdown th,.conversation-export .markdown td{
              padding:7px;border:1px solid var(--phoneai-outline-variant);text-align:left
            }
            .conversation-export .markdown a{color:var(--phoneai-primary)}
            .conversation-export .tool-name{font-size:16px;font-weight:700;margin-bottom:8px}
            .conversation-export .tool-section-label{
              margin:10px 0 6px;font-size:12px;font-weight:700;color:var(--phoneai-on-surface-variant)
            }
            .conversation-export .tool-args{display:grid;grid-template-columns:max-content 1fr;gap:6px 12px;margin:0}
            .conversation-export .tool-args dt{font-weight:650;color:var(--phoneai-on-surface-variant)}
            .conversation-export .tool-args dd{margin:0;min-width:0;white-space:pre-wrap;font-family:monospace;font-size:13px}
            .conversation-export .tool-output{
              margin:0;padding:10px 12px;border-radius:12px;white-space:pre-wrap;overflow-wrap:anywhere;
              color:var(--phoneai-on-surface);background:var(--phoneai-surface-container);
              font-family:monospace;font-size:13px;line-height:1.45
            }
            .conversation-export .truncated{margin-top:8px;font-size:12px;color:var(--phoneai-on-surface-variant)}
            .conversation-export .shared-image{display:block;max-width:100%;height:auto;border-radius:14px}
            .conversation-export .embedded-card{
              width:100%;box-sizing:border-box;padding:0;background:transparent!important
            }
          </style>
          $blocks
        </main>
    """.trimIndent()
    return buildCardDocument(
        snippet,
        reserveToolbarSpace = false,
        darkTheme = darkTheme,
        lightPalette = if (!darkTheme && palette != null) palette else DEFAULT_LIGHT_CARD_PALETTE,
        darkPalette = if (darkTheme && palette != null) palette else DEFAULT_DARK_CARD_PALETTE,
    )
}

fun shareConversationSnapshot(context: Context, bitmap: Bitmap, traceId: String) {
    val dir = File(context.cacheDir, "shared_cards").also { it.mkdirs() }
    val file = File(dir, "conversation_${System.currentTimeMillis()}.png")
    ExportTrace.log(
        traceId,
        "CONVERSATION SHARE FILE WRITE START",
        "path=${file.absolutePath} bitmap=${bitmap.width}x${bitmap.height}",
    )
    val compressed = FileOutputStream(file).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    check(compressed) { AppLocale.tr(context, "PNG 压缩失败", "PNG compression failed") }
    ExportTrace.log(traceId, "CONVERSATION SHARE FILE READY", "exists=${file.exists()} bytes=${file.length()}")
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    ExportTrace.log(traceId, "CONVERSATION SHARE URI READY", "uri=$uri")
    val sendIntent = Intent(Intent.ACTION_SEND).apply {
        type = "image/png"
        putExtra(Intent.EXTRA_STREAM, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    val chooser = Intent.createChooser(sendIntent, AppLocale.tr(context, "分享所选对话记录", "Share selected conversation")).apply {
        if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    val handlers = context.packageManager.queryIntentActivities(sendIntent, 0)
    ExportTrace.log(
        traceId,
        "CONVERSATION SHARE CHOOSER START",
        "handlers=${handlers.size} context=${context::class.java.simpleName} newTask=${context !is Activity}",
    )
    context.startActivity(chooser)
    ExportTrace.log(traceId, "CONVERSATION SHARE CHOOSER DISPATCHED")
}

private fun appIsChinese(): Boolean = when (AppLocale.mode) {
    AppSettings.LANGUAGE_ZH -> true
    AppSettings.LANGUAGE_EN -> false
    else -> java.util.Locale.getDefault().language.equals("zh", ignoreCase = true)
}

private fun shareBlockHtml(item: ChatItem, isChinese: Boolean): String = when (item) {
    is ChatItem.User -> messageBlock(
        "user",
        if (isChinese) "你 | ${item.ts}" else "You | ${item.ts}",
        markdownToHtml(item.text),
        "on-primary-container",
    )
    is ChatItem.Assistant -> messageBlock("assistant", "Epi AI | ${item.ts}", markdownToHtml(item.text))
    is ChatItem.ShortTermMemory -> ""
    is ChatItem.Err -> messageBlock(
        "error",
        if (isChinese) "错误 | ${item.ts}" else "Error | ${item.ts}",
        markdownToHtml(item.text),
        "on-error-container",
    )
    is ChatItem.Tool -> toolBlock(item, isChinese)
    is ChatItem.ScheduledCallback -> messageBlock(
        "scheduled-callback",
        if (isChinese) "定时回调 | ${item.ts}" else "Scheduled callback | ${item.ts}",
        markdownToHtml(item.text),
    )
    is ChatItem.CardAction -> messageBlock(
        "card-action",
        if (isChinese) "卡片操作 | ${item.ts}" else "Card action | ${item.ts}",
        "<div class=\"markdown\"><p>${escapeHtml(item.action)}</p></div>",
    )
    is ChatItem.Attachment -> attachmentBlock(item, isChinese)
    is ChatItem.Card -> """
        <section class="embedded-card">
          <div class="meta" data-phoneai-tone="secondary">${if (isChinese) "AI 卡片" else "AI Card"} | ${escapeHtml(item.ts)}</div>
          ${item.html}
        </section>
    """.trimIndent()
}

private fun messageBlock(
    cssClass: String,
    meta: String,
    bodyHtml: String,
    tone: String? = null,
): String {
    val toneAttribute = tone?.let { " data-phoneai-tone=\"$it\"" }.orEmpty()
    return """
        <section class="message $cssClass"$toneAttribute>
          <div class="meta" data-phoneai-tone="secondary">${escapeHtml(meta)}</div>
          $bodyHtml
        </section>
    """.trimIndent()
}

private fun attachmentBlock(item: ChatItem.Attachment, isChinese: Boolean): String {
    val image = if (item.mimeType.startsWith("image/") && item.content.isNotBlank()) {
        val mime = item.mimeType.takeIf { it.matches(Regex("""image/[A-Za-z0-9.+-]+""")) } ?: "image/jpeg"
        """<img class="shared-image" src="data:$mime;base64,${item.content}" alt="${escapeHtml(item.fileName)}">"""
    } else {
        "<div class=\"markdown\"><p>${escapeHtml(item.fileName)}<br>${escapeHtml(item.mimeType)}</p></div>"
    }
    return messageBlock("attachment", if (isChinese) "附件 | ${item.ts}" else "Attachment | ${item.ts}", image)
}

private fun toolBlock(item: ChatItem.Tool, isChinese: Boolean): String {
    val raw = item.arguments.trim()
    val parsed = runCatching { exportJson.parseToJsonElement(raw) }.getOrNull()
    val entries = when (parsed) {
        is JsonObject -> parsed.entries.map { it.key to compactJsonValue(it.value) }
        null -> listOf(
            (if (isChinese) "原始参数" else "Raw arguments") to
                if (raw.isBlank()) (if (isChinese) "无参数" else "No arguments") else raw,
        )
        else -> listOf((if (isChinese) "参数" else "Arguments") to compactJsonValue(parsed))
    }
    var used = 0
    var truncated = false
    val rows = buildString {
        entries.forEach { (key, originalValue) ->
            if (used >= MAX_TOOL_ARGUMENT_CHARS) {
                truncated = true
                return@forEach
            }
            val remaining = MAX_TOOL_ARGUMENT_CHARS - used
            val value = originalValue.truncateShareText(minOf(MAX_TOOL_VALUE_CHARS, remaining))
            truncated = truncated || value.length < originalValue.length
            used += value.length
            append("<dt>${escapeHtml(key)}</dt><dd>${escapeHtml(value)}</dd>")
        }
    }
    val note = if (truncated) {
        """<div class="truncated" data-phoneai-tone="secondary">${
            if (isChinese) "参数内容过长，分享图中已截断。" else "Arguments were truncated in the shared image."
        }</div>"""
    } else {
        ""
    }
    val rawResult = item.result.trim()
    val result = rawResult.truncateShareText(MAX_TOOL_RESULT_CHARS)
    val resultBlock = if (rawResult.isBlank()) {
        """<div class="truncated" data-phoneai-tone="secondary">${
            if (isChinese) "此条历史记录没有保存工具输出。" else "No tool output was saved for this history entry."
        }</div>"""
    } else {
        val resultNote = if (result.length < rawResult.length) {
            """<div class="truncated" data-phoneai-tone="secondary">${
                if (isChinese) "输出内容过长，分享图中已截断。" else "Output was truncated in the shared image."
            }</div>"""
        } else {
            ""
        }
        """
          <div class="tool-section-label">${if (isChinese) "输出摘要" else "Output Summary"}</div>
          <pre class="tool-output">${escapeHtml(result)}</pre>
          $resultNote
        """.trimIndent()
    }
    return """
        <section class="message tool">
          <div class="meta" data-phoneai-tone="secondary">${
              if (isChinese) "工具调用" else "Tool call"
          } | ${escapeHtml(item.ts)}</div>
          <div class="tool-name">${escapeHtml(item.name)}</div>
          <div class="tool-section-label">${if (isChinese) "输入参数" else "Input Arguments"}</div>
          <dl class="tool-args">$rows</dl>
          $note
          $resultBlock
        </section>
    """.trimIndent()
}

private fun compactJsonValue(value: JsonElement): String = when (value) {
    is JsonPrimitive -> if (value.isString) value.content else value.toString()
    is JsonArray -> value.joinToString(prefix = "[", postfix = "]") { compactJsonValue(it) }
    is JsonObject -> value.entries.joinToString(prefix = "{", postfix = "}") {
        "${it.key}: ${compactJsonValue(it.value)}"
    }
}

private fun String.truncateShareText(maxChars: Int): String {
    if (length <= maxChars) return this
    return take((maxChars - 1).coerceAtLeast(0)).trimEnd() + "…"
}

private fun markdownToHtml(markdown: String): String {
    val lines = markdown.trim().lines()
    val output = StringBuilder("<div class=\"markdown\">")
    var index = 0
    while (index < lines.size) {
        val line = lines[index]
        when {
            line.trimStart().startsWith("```") -> {
                val code = mutableListOf<String>()
                index++
                while (index < lines.size && !lines[index].trimStart().startsWith("```")) {
                    code += lines[index++]
                }
                if (index < lines.size) index++
                output.append("<pre><code>${escapeHtml(code.joinToString("\n"))}</code></pre>")
            }
            line.matches(Regex("""^\s*#{1,6}\s+.*$""")) -> {
                val trimmed = line.trimStart()
                val level = trimmed.takeWhile { it == '#' }.length.coerceIn(1, 3)
                output.append("<h$level>${inlineMarkdown(trimmed.dropWhile { it == '#' }.trim())}</h$level>")
                index++
            }
            line.trimStart().startsWith(">") -> {
                val quote = mutableListOf<String>()
                while (index < lines.size && lines[index].trimStart().startsWith(">")) {
                    quote += lines[index++].trimStart().removePrefix(">").trimStart()
                }
                output.append("<blockquote>${inlineMarkdown(quote.joinToString(" "))}</blockquote>")
            }
            isMarkdownTable(lines, index) -> {
                val headers = splitTableRow(line)
                index += 2
                val rows = mutableListOf<List<String>>()
                while (index < lines.size && lines[index].trimStart().startsWith("|")) {
                    rows += splitTableRow(lines[index++])
                }
                output.append("<table><thead><tr>")
                headers.forEach { output.append("<th>${inlineMarkdown(it)}</th>") }
                output.append("</tr></thead><tbody>")
                rows.forEach { row ->
                    output.append("<tr>")
                    row.forEach { output.append("<td>${inlineMarkdown(it)}</td>") }
                    output.append("</tr>")
                }
                output.append("</tbody></table>")
            }
            line.trimStart().matches(Regex("""[-*•]\s+.*""")) -> {
                output.append("<ul>")
                while (index < lines.size && lines[index].trimStart().matches(Regex("""[-*•]\s+.*"""))) {
                    val text = lines[index++].trimStart().drop(1).trimStart()
                    output.append("<li>${inlineMarkdown(text)}</li>")
                }
                output.append("</ul>")
            }
            line.trimStart().matches(Regex("""\d+\.\s+.*""")) -> {
                output.append("<ol>")
                while (index < lines.size && lines[index].trimStart().matches(Regex("""\d+\.\s+.*"""))) {
                    val text = lines[index++].trimStart().replaceFirst(Regex("""^\d+\.\s+"""), "")
                    output.append("<li>${inlineMarkdown(text)}</li>")
                }
                output.append("</ol>")
            }
            line.isBlank() -> index++
            else -> {
                val paragraph = mutableListOf<String>()
                while (index < lines.size && lines[index].isNotBlank() &&
                    !lines[index].trimStart().startsWith("```") &&
                    !lines[index].trimStart().startsWith(">") &&
                    !lines[index].trimStart().matches(Regex("""[-*•]\s+.*""")) &&
                    !lines[index].trimStart().matches(Regex("""\d+\.\s+.*""")) &&
                    !lines[index].matches(Regex("""^\s*#{1,6}\s+.*$""")) &&
                    !isMarkdownTable(lines, index)
                ) {
                    paragraph += lines[index++]
                }
                output.append("<p>${inlineMarkdown(paragraph.joinToString(" "))}</p>")
            }
        }
    }
    return output.append("</div>").toString()
}

private fun inlineMarkdown(text: String): String {
    var html = escapeHtml(text)
    html = Regex("""`([^`]+)`""").replace(html) { "<code>${it.groupValues[1]}</code>" }
    html = Regex("""\*\*\*([^*]+)\*\*\*""").replace(html) { "<strong><em>${it.groupValues[1]}</em></strong>" }
    html = Regex("""\*\*([^*]+)\*\*""").replace(html) { "<strong>${it.groupValues[1]}</strong>" }
    html = Regex("""~~([^~]+)~~""").replace(html) { "<del>${it.groupValues[1]}</del>" }
    html = Regex("""(?<!\*)\*([^*]+)\*(?!\*)""").replace(html) { "<em>${it.groupValues[1]}</em>" }
    html = Regex("""\[([^\]]+)]\(([^)\s]+)\)""").replace(html) {
        """<a href="${it.groupValues[2]}">${it.groupValues[1]}</a>"""
    }
    return html
}

private fun isMarkdownTable(lines: List<String>, index: Int): Boolean {
    if (index + 1 >= lines.size || !lines[index].trimStart().startsWith("|")) return false
    return lines[index + 1].trim().matches(Regex("""\|?[\s:|-]*---[\s:|-]*\|?"""))
}

private fun splitTableRow(line: String): List<String> =
    line.trim().trim('|').split('|').map { it.trim() }

private fun escapeHtml(value: String): String = buildString(value.length) {
    value.forEach { char ->
        append(
            when (char) {
                '&' -> "&amp;"
                '<' -> "&lt;"
                '>' -> "&gt;"
                '"' -> "&quot;"
                '\'' -> "&#39;"
                else -> char
            },
        )
    }
}
