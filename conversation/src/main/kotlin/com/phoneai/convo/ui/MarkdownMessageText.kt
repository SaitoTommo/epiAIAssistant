package com.phoneai.convo.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Renders a markdown string in a chat bubble using Compose's native AnnotatedString.
 * Supports: headings, bold, italic, strikethrough, inline code, code blocks,
 * horizontal rules, bullet/numbered lists, tables, blockquotes, and [links](url).
 * No external markdown library dependency.
 */
@Composable
fun MarkdownMessageText(
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle = MaterialTheme.typography.bodyMedium,
    color: Color = MaterialTheme.colorScheme.onSurfaceVariant,
) {
    val baseStyle = style.copy(color = color)
    val codeBg = color.copy(alpha = 0.10f)
    val linkColor = MaterialTheme.colorScheme.primary
    val monoStyle = SpanStyle(fontFamily = FontFamily.Monospace, fontSize = (style.fontSize * 0.92f).value.sp)
    val linkStyles = TextLinkStyles(SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline))
    val uriHandler = LocalUriHandler.current

    SelectionContainer {
        Column(modifier = modifier.fillMaxWidth()) {
            val blocks = parseMarkdownBlocks(text.trim())
            for ((index, block) in blocks.withIndex()) {
                when (block) {
                is MdBlock.Heading -> {
                    val headingStyle = when (block.level) {
                        1 -> MaterialTheme.typography.titleLarge.copy(color = color)
                        2 -> MaterialTheme.typography.titleMedium.copy(color = color)
                        else -> baseStyle.copy(fontWeight = FontWeight.SemiBold)
                    }
                    Text(
                        text = buildInlineAnnotated(block.text, baseStyle, monoStyle, linkStyles, uriHandler),
                        style = headingStyle,
                    )
                }

                is MdBlock.Code -> {
                    Surface(
                        color = codeBg,
                        shape = RoundedCornerShape(6.dp),
                        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                    ) {
                        Text(
                            text = AnnotatedString(block.text),
                            style = baseStyle.copy(
                                fontFamily = FontFamily.Monospace,
                                fontSize = (style.fontSize * 0.88f).value.sp,
                            ),
                            modifier = Modifier.padding(8.dp),
                        )
                    }
                }

                is MdBlock.Quote -> {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(vertical = 2.dp),
                    ) {
                        Box(
                            Modifier
                                .width(3.dp)
                                .height(24.dp)
                                .background(color.copy(alpha = 0.4f), RoundedCornerShape(2.dp)),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = buildInlineAnnotated(block.text, baseStyle.copy(fontStyle = FontStyle.Italic), monoStyle, linkStyles, uriHandler),
                            style = baseStyle.copy(fontStyle = FontStyle.Italic, color = color.copy(alpha = 0.85f)),
                        )
                    }
                }

                is MdBlock.Bullet -> {
                    Row(Modifier.fillMaxWidth().padding(start = 4.dp)) {
                        Text("•", style = baseStyle, modifier = Modifier.width(12.dp))
                        Text(
                            text = buildInlineAnnotated(block.text, baseStyle, monoStyle, linkStyles, uriHandler),
                            style = baseStyle,
                        )
                    }
                }

                is MdBlock.Numbered -> {
                    Row(Modifier.fillMaxWidth().padding(start = 4.dp)) {
                        Text("${block.number}.", style = baseStyle, modifier = Modifier.width(18.dp))
                        Text(
                            text = buildInlineAnnotated(block.text, baseStyle, monoStyle, linkStyles, uriHandler),
                            style = baseStyle,
                        )
                    }
                }

                is MdBlock.Table -> {
                    Surface(
                        tonalElevation = 0.dp,
                        shape = RoundedCornerShape(6.dp),
                        color = Color.Transparent,
                        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                    ) {
                        BoxWithConstraints(Modifier.fillMaxWidth()) {
                            val tableWidth = maxOf(maxWidth, 140.dp * block.headers.size)
                            Column(Modifier.horizontalScroll(rememberScrollState())) {
                                Column(Modifier.width(tableWidth).padding(2.dp)) {
                                    Row(Modifier.fillMaxWidth()) {
                                        block.headers.forEach { header ->
                                            Text(
                                                text = buildInlineAnnotated(header.trim(), baseStyle.copy(fontWeight = FontWeight.Bold), monoStyle, linkStyles, uriHandler),
                                                style = baseStyle.copy(fontWeight = FontWeight.Bold),
                                                modifier = Modifier.weight(1f).padding(horizontal = 4.dp),
                                            )
                                        }
                                    }
                                    HorizontalDivider(
                                        thickness = 0.5.dp,
                                        color = color.copy(alpha = 0.3f),
                                        modifier = Modifier.padding(vertical = 2.dp),
                                    )
                                    block.rows.forEach { row ->
                                        Row(Modifier.fillMaxWidth()) {
                                            block.headers.indices.forEach { column ->
                                                val cell = row.getOrElse(column) { "" }
                                                Text(
                                                    text = buildInlineAnnotated(cell.trim(), baseStyle, monoStyle, linkStyles, uriHandler),
                                                    style = baseStyle.copy(fontSize = (style.fontSize * 0.94f).value.sp),
                                                    modifier = Modifier.weight(1f).padding(horizontal = 4.dp),
                                                )
                                            }
                                        }
                                        Spacer(Modifier.height(1.dp))
                                    }
                                }
                            }
                        }
                    }
                }
                is MdBlock.HorizontalRule -> {
                    HorizontalDivider(
                        thickness = 0.8.dp,
                        color = color.copy(alpha = 0.32f),
                        modifier = Modifier.padding(vertical = 6.dp),
                    )
                }

                is MdBlock.Paragraph -> {
                    Text(
                        text = buildInlineAnnotated(block.text, baseStyle, monoStyle, linkStyles, uriHandler),
                        style = baseStyle,
                    )
                }
            }
                if (index < blocks.lastIndex) Spacer(Modifier.height(1.dp))
            }
        }
    }
}

// ── Block-level parsing ──────────────────────────────────────────────

private sealed class MdBlock {
    data class Heading(val level: Int, val text: String) : MdBlock()
    data class Code(val text: String) : MdBlock()
    data class Quote(val text: String) : MdBlock()
    data class Bullet(val text: String) : MdBlock()
    data class Numbered(val number: Int, val text: String) : MdBlock()
    data class Table(val headers: List<String>, val rows: List<List<String>>) : MdBlock()
    object HorizontalRule : MdBlock()
    data class Paragraph(val text: String) : MdBlock()
}

private fun parseMarkdownBlocks(text: String): List<MdBlock> {
    val lines = text.lines()
    val blocks = mutableListOf<MdBlock>()
    var i = 0

    while (i < lines.size) {
        val line = lines[i]

        when {
            // Code fence block
            line.trimStart().startsWith("```") -> {
                val codeLines = mutableListOf<String>()
                i++
                while (i < lines.size) {
                    if (lines[i].trimStart().startsWith("```")) { i++; break }
                    codeLines.add(lines[i])
                    i++
                }
                val body = codeLines.joinToString("\n").trim()
                if (body.isNotBlank()) blocks.add(MdBlock.Code(body))
            }

            // Heading: # ## ### etc.
            line.startsWith("#") && line.trimStart().startsWith("#") -> {
                val trimmed = line.trimStart()
                val level = trimmed.takeWhile { it == '#' }.length
                val heading = trimmed.drop(level).trim()
                if (heading.isNotBlank()) blocks.add(MdBlock.Heading(level.coerceIn(1, 6), heading))
                i++
            }

            // Table: starts with | and has a separator row following
            line.trimStart().startsWith("|") && isTableBlock(lines, i) -> {
                val headers = splitMarkdownTableRow(line)
                i++
                if (i < lines.size && lines[i].trimStart().startsWith("|") && lines[i].contains("---")) i++
                val rows = mutableListOf<List<String>>()
                while (i < lines.size && lines[i].trimStart().startsWith("|")) {
                    rows.add(splitMarkdownTableRow(lines[i]))
                    i++
                }
                if (headers.isNotEmpty() && headers.any { it.isNotBlank() }) {
                    blocks.add(MdBlock.Table(headers, rows))
                }
            }

            // Horizontal rule: ---, ***, ___, optionally separated by spaces.
            line.isHorizontalRule() -> {
                blocks.add(MdBlock.HorizontalRule)
                i++
            }

            // Blockquote: > text (consecutive lines merged)
            line.trimStart().startsWith(">") -> {
                val quoteLines = mutableListOf<String>()
                while (i < lines.size && lines[i].trimStart().startsWith(">")) {
                    quoteLines.add(lines[i].trimStart().dropWhile { it == '>' || it == ' ' })
                    i++
                }
                val body = quoteLines.filter { it.isNotBlank() }.joinToString(" ").trim()
                if (body.isNotBlank()) blocks.add(MdBlock.Quote(body))
            }

            // Bullet: - * or •
            line.matchesBullet() -> {
                val txt = line.dropWhile { it == '-' || it == '*' || it == ' ' || it == '\t' || it == '•' }.trim()
                if (txt.isNotBlank()) blocks.add(MdBlock.Bullet(txt))
                i++
            }

            // Numbered: 1. 2. etc.
            line.matchesNumbered() -> {
                val numStr = line.takeWhile { it.isDigit() }
                val number = numStr.toIntOrNull() ?: 1
                val txt = line.drop(numStr.length).dropWhile { it == '.' || it == ' ' || it == '\t' }.trim()
                if (txt.isNotBlank()) blocks.add(MdBlock.Numbered(number, txt))
                i++
            }

            // Empty line: skip
            line.isBlank() -> { i++ }

            // Regular paragraph
            else -> {
                val paraLines = mutableListOf<String>()
                while (i < lines.size && lines[i].isNotBlank() &&
                    !lines[i].trimStart().startsWith("```") &&
                    !(lines[i].trimStart().startsWith("|") && isTableBlock(lines, i)) &&
                    !lines[i].trimStart().startsWith(">") &&
                    !lines[i].matchesBullet() &&
                    !lines[i].matchesNumbered() &&
                    !lines[i].isHorizontalRule() &&
                    !(lines[i].startsWith("#") && lines[i].trimStart().startsWith("#"))
                ) {
                    paraLines.add(lines[i])
                    i++
                }
                val para = paraLines.joinToString(" ").trim()
                if (para.isNotBlank()) blocks.add(MdBlock.Paragraph(para))
            }
        }
    }

    return blocks
}

private fun isTableBlock(lines: List<String>, startIndex: Int): Boolean {
    if (startIndex + 1 >= lines.size) return false
    val next = lines[startIndex + 1].trimStart()
    return next.startsWith("|") && next.contains("---")
}

private fun String.isHorizontalRule(): Boolean {
    val compact = trim().filterNot { it == ' ' || it == '\t' }
    if (compact.length < 3) return false
    val marker = compact.first()
    return marker in charArrayOf('-', '*', '_') && compact.all { it == marker }
}

// ── Inline parsing: bold, italic, code, strikethrough, links ────────

private fun buildInlineAnnotated(
    text: String,
    baseStyle: TextStyle,
    monoStyle: SpanStyle,
    linkStyles: TextLinkStyles,
    uriHandler: androidx.compose.ui.platform.UriHandler,
): AnnotatedString = buildAnnotatedString {
    var pos = 0
    while (pos < text.length) {
        when {
            // Link: [text](url)
            text[pos] == '[' -> {
                val closeBracket = text.indexOf(']', pos + 1)
                val openParen = if (closeBracket > pos) text.indexOf('(', closeBracket + 1) else -1
                val closeParen = if (openParen > closeBracket) text.indexOf(')', openParen + 1) else -1
                val isValidLink = closeBracket > pos && openParen == closeBracket + 1 && closeParen > openParen

                if (isValidLink) {
                    val label = text.substring(pos + 1, closeBracket)
                    val url = text.substring(openParen + 1, closeParen)
                    val display = label.ifBlank { url }
                    val link = LinkAnnotation.Clickable(
                        tag = url.ifBlank { display },
                        styles = linkStyles,
                        linkInteractionListener = {
                            try { uriHandler.openUri(url) } catch (_: Exception) {}
                        },
                    )
                    withLink(link) { append(display) }
                    pos = closeParen + 1
                } else {
                    append(text[pos])
                    pos++
                }
            }

            // Bold + Italic: ***text***
            text.startsWith("***", pos) -> {
                val end = text.indexOf("***", pos + 3)
                if (end > pos) {
                    withStyle(SpanStyle(fontWeight = FontWeight.Bold, fontStyle = FontStyle.Italic)) {
                        append(text.substring(pos + 3, end))
                    }
                    pos = end + 3
                } else { append(text[pos]); pos++ }
            }

            // Bold: **text**
            text.startsWith("**", pos) -> {
                val end = text.indexOf("**", pos + 2)
                if (end > pos) {
                    withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
                        append(text.substring(pos + 2, end))
                    }
                    pos = end + 2
                } else { append(text[pos]); pos++ }
            }

            // Italic: *text* (but not **)
            text[pos] == '*' && !text.startsWith("**", pos) -> {
                val end = text.indexOf('*', pos + 1)
                if (end > pos + 1) {
                    withStyle(SpanStyle(fontStyle = FontStyle.Italic)) {
                        append(text.substring(pos + 1, end))
                    }
                    pos = end + 1
                } else { append(text[pos]); pos++ }
            }

            // Inline code: `text`
            text[pos] == '`' -> {
                val end = text.indexOf('`', pos + 1)
                if (end > pos) {
                    withStyle(monoStyle) {
                        append(text.substring(pos + 1, end))
                    }
                    pos = end + 1
                } else { append(text[pos]); pos++ }
            }

            // Strikethrough: ~~text~~
            text.startsWith("~~", pos) -> {
                val end = text.indexOf("~~", pos + 2)
                if (end > pos + 2) {
                    withStyle(SpanStyle(textDecoration = TextDecoration.LineThrough)) {
                        append(text.substring(pos + 2, end))
                    }
                    pos = end + 2
                } else { append(text[pos]); pos++ }
            }

            // Strikethrough: ~text~ (kept for model output that uses single tildes)
            text[pos] == '~' -> {
                val end = text.indexOf('~', pos + 1)
                if (end > pos + 1) {
                    withStyle(SpanStyle(textDecoration = TextDecoration.LineThrough)) {
                        append(text.substring(pos + 1, end))
                    }
                    pos = end + 1
                } else { append(text[pos]); pos++ }
            }

            else -> {
                append(text[pos])
                pos++
            }
        }
    }
}

private fun String.matchesBullet(): Boolean {
    val t = trimStart()
    return t.startsWith("- ") || t.startsWith("* ") || t.startsWith("• ")
}

private fun String.matchesNumbered(): Boolean {
    val t = trimStart()
    val digits = t.takeWhile { it.isDigit() }
    return digits.isNotEmpty() && t.drop(digits.length).startsWith(". ")
}
