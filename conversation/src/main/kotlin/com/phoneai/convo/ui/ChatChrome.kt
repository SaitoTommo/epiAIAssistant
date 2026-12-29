package com.phoneai.convo.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.phoneai.convo.R

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatTopBar(
    conversationTitle: String,
    status: String,
    showGenerationLoading: Boolean,
    onToggleDrawer: () -> Unit,
    onNewConversation: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    TopAppBar(
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = MaterialTheme.colorScheme.surface,
            scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer,
        ),
        navigationIcon = {
            IconButton(onClick = onToggleDrawer) {
                Icon(Icons.Filled.Menu, contentDescription = tr("打开对话列表", "Open conversations"))
            }
        },
        title = {
            val titleText = if (conversationTitle == "新对话" || conversationTitle == "New chat") "Epi AI" else conversationTitle
            val isError = status.contains("失败") || status.contains("错误") || status.contains("未连接") ||
                status.contains("Failed", ignoreCase = true) ||
                status.contains("Error", ignoreCase = true) ||
                status.contains("Disconnected", ignoreCase = true)
            val isConnecting = showGenerationLoading ||
                status.contains("连接") ||
                status.contains("检查") ||
                status.contains("发现") ||
                status.contains("初始化") ||
                status.contains("中") ||
                status.contains("Connect", ignoreCase = true) ||
                status.contains("Check", ignoreCase = true) ||
                status.contains("Discover", ignoreCase = true) ||
                status.contains("Initializ", ignoreCase = true) ||
                status.contains("Loading", ignoreCase = true)
            val dotColor = when {
                isError -> MaterialTheme.colorScheme.error
                isConnecting -> MaterialTheme.colorScheme.outline
                else -> MaterialTheme.colorScheme.tertiary
            }
            val statusText = if (showGenerationLoading) tr("AI 正在生成…", "Generating…") else status
            Column {
                Text(
                    text = titleText,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!showGenerationLoading || isError) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(dotColor),
                        )
                        Text(
                            text = statusText,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        },
        actions = {
            IconButton(onClick = onNewConversation) {
                Icon(Icons.Filled.Add, contentDescription = tr("新对话", "New chat"))
            }
            IconButton(onClick = onOpenSettings) {
                Icon(Icons.Filled.Settings, contentDescription = tr("设置", "Settings"))
            }
        },
    )
}

@Composable
fun ChatEmptyState(
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.primaryContainer,
            modifier = Modifier.size(64.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    painter = painterResource(R.drawable.ic_phoneai_mark),
                    contentDescription = "Epi AI",
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(36.dp),
                )
            }
        }
        Spacer(Modifier.height(16.dp))
        Text(
            tr("有什么可以帮你？", "How can I help you?"),
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            tr(
                "可以直接对话，或让助手操作日历、闹钟、应用与屏幕内容",
                "Chat naturally or ask Epi AI to control your calendar, alarms, apps, and screen",
            ),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}
