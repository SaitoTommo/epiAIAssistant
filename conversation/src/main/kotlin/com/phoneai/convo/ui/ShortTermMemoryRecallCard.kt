package com.phoneai.convo.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.phoneai.convo.agent.ChatItem

@Composable
fun ShortTermMemoryToolCard(
    item: ChatItem.ShortTermMemory,
    compact: Boolean = false,
) {
    var expanded by remember(item.ts, item.entries) { mutableStateOf(false) }
    val outputScrollState = rememberScrollState()
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Surface(
            color = MaterialTheme.colorScheme.surfaceVariant,
            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            shape = RoundedCornerShape(8.dp),
            modifier = Modifier.clickable { expanded = !expanded },
        ) {
            Column(Modifier.padding(horizontal = 8.dp, vertical = 5.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(Icons.Filled.Build, contentDescription = null, modifier = Modifier.size(if (compact) 13.dp else 14.dp))
                    Text("short_term_memory_recall", style = MaterialTheme.typography.labelSmall)
                    Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(if (compact) 13.dp else 14.dp))
                    Text(tr("${item.entries.size} 条", "${item.entries.size} entries"), style = MaterialTheme.typography.labelSmall, fontStyle = FontStyle.Italic)
                    Text(item.ts, style = MaterialTheme.typography.labelSmall)
                }
                if (expanded) {
                    Spacer(Modifier.height(8.dp))
                    Text(tr("输出", "Output"), style = MaterialTheme.typography.labelSmall)
                    Spacer(Modifier.height(4.dp))
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerHighest,
                        shape = RoundedCornerShape(6.dp),
                        modifier = Modifier.widthIn(
                            min = if (compact) 200.dp else 240.dp,
                            max = if (compact) 320.dp else 360.dp,
                        ),
                    ) {
                        SelectionContainer {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(max = if (compact) 220.dp else 280.dp)
                                    .verticalScroll(outputScrollState)
                                    .padding(8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    text = tr(
                                        "仅供当前这一次请求使用，不会进入对话历史，下一轮将自动移除。",
                                        "For this request only; not added to chat history and removed automatically on the next turn.",
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                    fontStyle = FontStyle.Italic,
                                )
                                item.entries.forEachIndexed { index, entry ->
                                    if (index > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                        Text(
                                            text = "${index + 1}. ${entry.conversationTitle}",
                                            modifier = Modifier.weight(1f),
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = FontWeight.Medium,
                                        )
                                        Text(
                                            text = tr("余弦分数 %.2f".format(entry.similarity), "Cosine %.2f".format(entry.similarity)),
                                            style = MaterialTheme.typography.labelSmall,
                                        )
                                    }
                                    Text(text = tr("用户：${entry.userText}", "User: ${entry.userText}"), style = MaterialTheme.typography.bodySmall)
                                    Text(text = tr("助手：${entry.assistantText}", "Assistant: ${entry.assistantText}"), style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
