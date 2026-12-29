package com.phoneai.convo.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.phoneai.base.skills.AlarmSkill
import com.phoneai.convo.R
import com.phoneai.convo.store.ConversationStore
import kotlinx.coroutines.delay
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
fun ChatDrawerContent(
    conversations: List<ConversationStore.ConvMeta>,
    currentConversationId: String,
    timers: List<AlarmSkill.TimerEntry>,
    drawerVisible: Boolean,
    isLoadingConversations: Boolean = false,
    onNewConversation: () -> Unit,
    onOpenConversation: (ConversationStore.ConvMeta) -> Unit,
    onDeleteConversation: (ConversationStore.ConvMeta) -> Unit,
    onDeleteTimer: (AlarmSkill.TimerEntry) -> Unit,
) {
    val isChinese = LocalIsChinese.current
    val conversationsSnapshot = conversations.toList()
    val groupedConversations = remember(conversationsSnapshot, isChinese) {
        groupConversationsByTime(conversationsSnapshot, isChinese)
    }

    ModalDrawerSheet(
        drawerContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        drawerShape = RoundedCornerShape(topEnd = 28.dp, bottomEnd = 28.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.primaryContainer,
                modifier = Modifier.size(36.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        painter = painterResource(R.drawable.ic_phoneai_mark),
                        contentDescription = "Epi AI",
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
            Column {
                Text(
                    "Epi AI",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    tr("个人系统助手", "Personal System Assistant"),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        FilledTonalButton(
            onClick = onNewConversation,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .height(48.dp),
            shape = RoundedCornerShape(16.dp),
        ) {
            Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(tr("开启新对话", "New Chat"))
        }

        if (timers.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp),
            ) {
                DrawerTimersSection(
                    timers = timers,
                    drawerVisible = drawerVisible,
                    onDelete = onDeleteTimer,
                )
            }
        }

        Spacer(Modifier.height(12.dp))
        Row(
            modifier = Modifier.padding(start = 24.dp, end = 24.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                tr("对话记录", "Conversations"),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (isLoadingConversations && conversations.isNotEmpty()) {
                Spacer(Modifier.width(8.dp))
                CircularProgressIndicator(
                    modifier = Modifier.size(14.dp),
                    strokeWidth = 1.8.dp,
                )
            }
        }

        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 16.dp),
        ) {
            if (isLoadingConversations && conversations.isEmpty()) {
                item(key = "loading-history") {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        LinearProgressIndicator(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 24.dp, vertical = 8.dp)
                                .clip(RoundedCornerShape(4.dp)),
                        )
                        Text(
                            tr("正在加载对话记录…", "Loading conversations…"),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 24.dp, vertical = 4.dp),
                        )
                        repeat(3) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 20.dp, vertical = 6.dp)
                                    .height(52.dp)
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(
                                        MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.6f),
                                    ),
                            )
                        }
                    }
                }
            } else if (!isLoadingConversations && conversations.isEmpty()) {
                item(key = "empty-history") {
                    Text(
                        tr("暂无历史对话", "No conversations yet"),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 24.dp, vertical = 12.dp),
                    )
                }
            } else {
                groupedConversations.forEach { group ->
                    item(key = "header:${group.title}") {
                        Text(
                            group.title,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(
                                start = 24.dp,
                                end = 24.dp,
                                top = 12.dp,
                                bottom = 4.dp,
                            ),
                        )
                    }
                    items(group.conversations, key = { it.id }) { conv ->
                        ConversationHistoryRow(
                            conv = conv,
                            selected = conv.id == currentConversationId,
                            onOpen = { onOpenConversation(conv) },
                            onDelete = { onDeleteConversation(conv) },
                        )
                    }
                }
            }
        }
    }
}

private data class ConversationTimeGroup(
    val title: String,
    val conversations: List<ConversationStore.ConvMeta>,
)

@Composable
private fun ConversationHistoryRow(
    conv: ConversationStore.ConvMeta,
    selected: Boolean,
    onOpen: () -> Unit,
    onDelete: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 2.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(
                if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,
            )
            .clickable(onClick = onOpen)
            .padding(start = 12.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                conv.title,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.titleSmall,
                color = if (selected) {
                    MaterialTheme.colorScheme.onSecondaryContainer
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
            )
            Spacer(Modifier.height(2.dp))
            Text(
                tr(
                    "${conv.messageCount} 条 · ${formatConvDate(conv.updatedAt)}",
                    "${conv.messageCount} msgs · ${formatConvDate(conv.updatedAt)}",
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.labelSmall,
                color = if (selected) {
                    MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.75f)
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
        }
        IconButton(
            onClick = onDelete,
            modifier = Modifier.size(36.dp),
            colors = IconButtonDefaults.iconButtonColors(
                contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            ),
        ) {
            Icon(
                Icons.Filled.DeleteOutline,
                contentDescription = tr("删除对话", "Delete conversation"),
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

private fun groupConversationsByTime(
    conversations: List<ConversationStore.ConvMeta>,
    isChinese: Boolean,
): List<ConversationTimeGroup> {
    val zone = ZoneId.systemDefault()
    val today = LocalDate.now(zone)
    val yesterday = today.minusDays(1)
    val startOfWeek = today.with(DayOfWeek.MONDAY)
    val todayLabel = if (isChinese) "今天" else "Today"
    val yesterdayLabel = if (isChinese) "昨天" else "Yesterday"
    val weekLabel = if (isChinese) "本周" else "This Week"
    val earlierLabel = if (isChinese) "更早" else "Earlier"

    val buckets = linkedMapOf(
        todayLabel to mutableListOf<ConversationStore.ConvMeta>(),
        yesterdayLabel to mutableListOf(),
        weekLabel to mutableListOf(),
        earlierLabel to mutableListOf(),
    )

    conversations.forEach { conv ->
        val day = Instant.ofEpochMilli(conv.updatedAt).atZone(zone).toLocalDate()
        val key = when {
            day == today -> todayLabel
            day == yesterday -> yesterdayLabel
            !day.isBefore(startOfWeek) -> weekLabel
            else -> earlierLabel
        }
        buckets.getValue(key).add(conv)
    }

    return buckets.mapNotNull { (title, items) ->
        if (items.isEmpty()) null else ConversationTimeGroup(title, items.sortedByDescending { it.updatedAt })
    }
}

@Composable
private fun DrawerTimersSection(
    timers: List<AlarmSkill.TimerEntry>,
    drawerVisible: Boolean,
    onDelete: (AlarmSkill.TimerEntry) -> Unit,
) {
    var timerTick by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(drawerVisible, timers.isNotEmpty()) {
        if (drawerVisible && timers.isNotEmpty()) {
            while (true) {
                timerTick = System.currentTimeMillis()
                delay(1000L)
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                Icons.Filled.Timer,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(16.dp),
            )
            Spacer(Modifier.width(6.dp))
            Text(
                tr("进行中的倒计时", "Active Timers"),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(4.dp))
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 220.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            timers.forEach { timer ->
                TimerRow(
                    timer = timer,
                    tick = timerTick,
                    onDelete = { onDelete(timer) },
                )
            }
        }
    }
}

@Composable
private fun TimerRow(
    timer: AlarmSkill.TimerEntry,
    tick: Long,
    onDelete: () -> Unit,
) {
    val isChinese = LocalIsChinese.current
    val remainingMs = maxOf(0L, timer.triggerTimeMillis - tick)
    val remainingSec = remainingMs / 1000
    val isExpired = remainingMs <= 0

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            Icons.Filled.Timer,
            contentDescription = tr("倒计时", "Timer"),
            tint = if (isExpired) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                timer.label ?: tr("倒计时", "Timer"),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.titleSmall,
            )
            Text(
                if (isExpired) tr("已到期", "Done") else formatDuration(remainingSec, isChinese),
                maxLines = 1,
                style = MaterialTheme.typography.bodySmall,
                color = if (isExpired) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
        }
        IconButton(
            onClick = onDelete,
            modifier = Modifier.size(32.dp),
            colors = IconButtonDefaults.iconButtonColors(
                contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            ),
        ) {
            Icon(
                Icons.Filled.Close,
                contentDescription = tr("删除倒计时", "Delete timer"),
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

private fun formatDuration(totalSeconds: Long, isChinese: Boolean): String {
    val h = totalSeconds / 3600
    val m = (totalSeconds % 3600) / 60
    val s = totalSeconds % 60
    if (!isChinese) {
        return when {
            h > 0 -> "${h}h ${m}m ${s}s"
            m > 0 -> "${m}m ${s}s"
            else -> "${s}s"
        }
    }
    return when {
        h > 0 -> "${h}时${m}分${s}秒"
        m > 0 -> "${m}分${s}秒"
        else -> "${s}秒"
    }
}

private fun formatConvDate(epochMillis: Long): String {
    val instant = Instant.ofEpochMilli(epochMillis)
    val local = java.time.LocalDateTime.ofInstant(instant, ZoneId.systemDefault())
    return local.format(DateTimeFormatter.ofPattern("MM-dd HH:mm"))
}
