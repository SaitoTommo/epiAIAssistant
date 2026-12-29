package com.phoneai.convo.ui.settings

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.phoneai.convo.scheduler.AgentTask
import com.phoneai.convo.scheduler.AgentTaskCreator
import com.phoneai.convo.scheduler.AgentTaskManager
import com.phoneai.convo.scheduler.AgentTaskStatus
import com.phoneai.convo.scheduler.AgentTaskScheduler
import com.phoneai.convo.scheduler.NewAgentTaskSpec
import com.phoneai.convo.scheduler.RecurrenceCalculator
import com.phoneai.convo.scheduler.RecurrenceFrequency
import com.phoneai.convo.scheduler.RecurrenceRule
import com.phoneai.convo.scheduler.MisfirePolicy
import com.phoneai.convo.scheduler.InvalidDatePolicy
import com.phoneai.convo.scheduler.OverlapPolicy
import com.phoneai.convo.agent.ChatItem
import com.phoneai.convo.agent.SharedAgent
import com.phoneai.convo.store.ConversationStore
import com.phoneai.convo.ui.LocalIsChinese
import com.phoneai.convo.ui.tr
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.LocalDateTime
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

@Composable
fun TaskSettingsPage() {
    val context = LocalContext.current
    val isChinese = LocalIsChinese.current
    fun loc(zh: String, en: String): String = if (isChinese) zh else en
    var refreshToken by remember { mutableIntStateOf(0) }
    var page by remember { mutableIntStateOf(0) }
    var query by remember { mutableStateOf("") }
    var editing by remember { mutableStateOf<AgentTask?>(null) }
    var creating by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<AgentTask?>(null) }
    var statusText by remember { mutableStateOf("") }
    var taskPage by remember { mutableStateOf<com.phoneai.convo.scheduler.AgentTaskPage?>(null) }
    var canScheduleExact by remember { mutableStateOf(true) }
    LaunchedEffect(refreshToken, page, query) {
        val (loadedPage, exactAllowed) = withContext(Dispatchers.IO) {
            AgentTaskManager.listPage(context, page, 20, query = query) to
                AgentTaskScheduler.canScheduleExact(context)
        }
        taskPage = loadedPage
        canScheduleExact = exactAllowed
    }

    LaunchedEffect(Unit) {
        while (true) {
            delay(5_000L)
            refreshToken++
        }
    }

    fun reload(message: String = "") {
        statusText = message
        refreshToken++
    }

    Scaffold(
        floatingActionButton = {
            FloatingActionButton(onClick = { creating = true }) {
                Icon(Icons.Filled.Add, contentDescription = tr("新建任务", "New task"))
            }
        },
    ) { padding ->
        val loaded = taskPage
        if (loaded == null) {
            Box(
                Modifier
                    .padding(padding)
                    .fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    CircularProgressIndicator()
                    Text(
                        tr("正在加载任务…", "Loading tasks…"),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        } else {
        Column(
            Modifier
                .padding(padding)
                .padding(SettingsPagePadding)
                .fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(SettingsCardSpacing),
        ) {
            if (!canScheduleExact) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                    ),
                ) {
                    Column(Modifier.padding(16.dp)) {
                        Text(tr("需要精确闹钟权限", "Exact alarm permission required"), style = MaterialTheme.typography.titleSmall)
                        Text(
                            tr(
                                "定时任务只使用 AlarmManager；未授权时不会切换到其他调度器。",
                                "Scheduled tasks only use AlarmManager; no fallback scheduler is used without permission.",
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        TextButton(onClick = {
                            context.startActivity(
                                Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM).apply {
                                    data = Uri.parse("package:${context.packageName}")
                                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                },
                            )
                        }) { Text(tr("授予权限", "Grant permission")) }
                    }
                }
            }
            OutlinedTextField(
                value = query,
                onValueChange = {
                    query = it
                    page = 0
                },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(tr("搜索任务", "Search tasks")) },
                singleLine = true,
            )
            if (statusText.isNotBlank()) {
                Text(
                    statusText,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(SettingsCardSpacing),
            ) {
                if (loaded.items.isEmpty()) {
                    item {
                        Text(
                            tr("暂无定时任务", "No scheduled tasks"),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(16.dp),
                        )
                    }
                }
                items(loaded.items, key = { it.id }) { task ->
                    TaskRow(
                        task = task,
                        onEdit = { editing = task },
                        onPauseResume = {
                            runCatching {
                                if (task.status == AgentTaskStatus.PAUSED) {
                                    AgentTaskManager.resume(context, task.id)
                                } else {
                                    AgentTaskManager.pause(context, task.id)
                                }
                            }.onSuccess {
                                reload(
                                    if (task.status == AgentTaskStatus.PAUSED) {
                                        loc("任务已恢复", "Task resumed")
                                    } else {
                                        loc("任务已暂停", "Task paused")
                                    },
                                )
                            }.onFailure {
                                reload(loc("操作失败：${it.message}", "Operation failed: ${it.message}"))
                            }
                        },
                        onDelete = { deleting = task },
                    )
                }
            }
            Row(
                Modifier.fillMaxWidth().padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                TextButton(
                    onClick = { page-- },
                    enabled = page > 0,
                ) { Text(tr("上一页", "Prev")) }
                Text(tr("${loaded.page + 1}/${loaded.pageCount} | 共 ${loaded.total} 条", "${loaded.page + 1}/${loaded.pageCount} | ${loaded.total} total"))
                TextButton(
                    onClick = { page++ },
                    enabled = page + 1 < loaded.pageCount,
                ) { Text(tr("下一页", "Next")) }
            }
        }
        }
    }

    if (creating || editing != null) {
        TaskEditorDialog(
            existing = editing,
            onDismiss = {
                creating = false
                editing = null
            },
            onSaved = {
                creating = false
                editing = null
                reload(
                    if (it.creator == AgentTaskCreator.USER && it.runCount == 0) {
                        loc("任务已保存", "Task saved")
                    } else {
                        loc("任务已更新", "Task updated")
                    },
                )
            },
            onError = { statusText = it },
        )
    }

    deleting?.let { task ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(tr("删除定时任务？", "Delete scheduled task?")) },
            text = {
                Text(
                    tr(
                        "“${task.messageToSelf}”将被取消并永久删除；所属会话不会被删除。",
                        "“${task.messageToSelf}” will be cancelled and permanently deleted; its conversation will not be deleted.",
                    ),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    AgentTaskManager.delete(context, task.id)
                    deleting = null
                    reload(loc("已取消并删除定时任务", "Scheduled task cancelled and deleted"))
                }) { Text(tr("取消并删除任务", "Cancel and delete task")) }
            },
            dismissButton = {
                TextButton(onClick = { deleting = null }) { Text(tr("保留", "Keep")) }
            },
        )
    }
}

@Composable
private fun TaskRow(
    task: AgentTask,
    onEdit: () -> Unit,
    onPauseResume: () -> Unit,
    onDelete: () -> Unit,
) {
    val context = LocalContext.current
    val conversationTitle = remember(task.conversationId) {
        ConversationStore.listConversations(context)
            .firstOrNull { it.id == task.conversationId }
            ?.title
            ?: task.conversationId
    }
    Card(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onEdit),
    ) {
        Column(Modifier.padding(12.dp)) {
            Text(task.messageToSelf, style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.height(4.dp))
            Text(
                tr("会话：$conversationTitle", "Conversation: $conversationTitle"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                "${statusLabel(task.status)} | ${recurrenceLabel(task)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                tr("下一次：${formatTime(task.nextRunAtMillis, task.recurrence.timezone)}", "Next: ${formatTime(task.nextRunAtMillis, task.recurrence.timezone)}"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                tr(
                    "来源：${if (task.creator == AgentTaskCreator.AGENT) "Agent" else "用户"} | 已执行 ${task.runCount} 次",
                    "Source: ${if (task.creator == AgentTaskCreator.AGENT) "Agent" else "User"} | ${task.runCount} runs",
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (!task.lastError.isNullOrBlank()) {
                Text(
                    tr("失败：${task.lastError}", "Failed: ${task.lastError}"),
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                if (task.status in setOf(
                        AgentTaskStatus.SCHEDULED,
                        AgentTaskStatus.PAUSED,
                    )
                ) {
                    IconButton(onClick = onPauseResume) {
                        Icon(
                            if (task.status == AgentTaskStatus.PAUSED) Icons.Filled.PlayArrow else Icons.Filled.Pause,
                            contentDescription = if (task.status == AgentTaskStatus.PAUSED) tr("恢复", "Resume") else tr("暂停", "Pause"),
                        )
                    }
                }
                IconButton(onClick = onEdit) {
                    Icon(Icons.Filled.Edit, contentDescription = tr("编辑", "Edit"))
                }
                IconButton(onClick = onDelete) {
                    Icon(Icons.Filled.Delete, contentDescription = tr("删除", "Delete"))
                }
            }
        }
    }
}

@Composable
private fun TaskEditorDialog(
    existing: AgentTask?,
    onDismiss: () -> Unit,
    onSaved: (AgentTask) -> Unit,
    onError: (String) -> Unit,
) {
    val context = LocalContext.current
    val conversations = remember { ConversationStore.listConversations(context) }
    var conversationId by remember {
        mutableStateOf(existing?.conversationId ?: conversations.firstOrNull()?.id.orEmpty())
    }
    var conversationMenu by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf(existing?.messageToSelf.orEmpty()) }
    var at by remember {
        mutableStateOf(
            existing?.let { formatIso(it.nextRunAtMillis, it.recurrence.timezone) }.orEmpty(),
        )
    }
    var afterSeconds by remember { mutableStateOf("") }
    var timezone by remember {
        mutableStateOf(existing?.recurrence?.timezone ?: ZoneId.systemDefault().id)
    }
    var frequency by remember {
        mutableStateOf(existing?.recurrence?.frequency ?: RecurrenceFrequency.ONCE)
    }
    var frequencyMenu by remember { mutableStateOf(false) }
    var interval by remember { mutableStateOf(existing?.recurrence?.interval?.toString() ?: "1") }
    var intervalSeconds by remember {
        mutableStateOf(existing?.recurrence?.intervalSeconds?.toString().orEmpty())
    }
    var weekdays by remember {
        mutableStateOf(existing?.recurrence?.byWeekday?.joinToString(",").orEmpty())
    }
    var monthDays by remember {
        mutableStateOf(existing?.recurrence?.byMonthDay?.joinToString(",").orEmpty())
    }
    var months by remember {
        mutableStateOf(existing?.recurrence?.byMonth?.joinToString(",").orEmpty())
    }
    var weekdayOrdinal by remember {
        mutableStateOf(existing?.recurrence?.weekdayOrdinal?.toString().orEmpty())
    }
    var localTime by remember { mutableStateOf(existing?.recurrence?.localTime.orEmpty()) }
    var count by remember { mutableStateOf(existing?.recurrence?.count?.toString().orEmpty()) }
    var until by remember {
        mutableStateOf(
            existing?.recurrence?.untilMillis
                ?.let { formatIso(it, timezone) }
                .orEmpty(),
        )
    }
    var misfirePolicy by remember {
        mutableStateOf(existing?.misfirePolicy ?: MisfirePolicy.RUN_ONCE)
    }
    var invalidDatePolicy by remember {
        mutableStateOf(existing?.invalidDatePolicy ?: InvalidDatePolicy.LAST_DAY)
    }
    var overlapPolicy by remember {
        mutableStateOf(existing?.overlapPolicy ?: OverlapPolicy.SKIP)
    }
    var policyMenu by remember { mutableStateOf<String?>(null) }

    val isChinese = LocalIsChinese.current
    fun loc(zh: String, en: String): String = if (isChinese) zh else en
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (existing == null) tr("新建定时任务", "New scheduled task") else tr("编辑定时任务", "Edit scheduled task")) },
        text = {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                item {
                    Column {
                        FilledTonalButton(
                            onClick = { conversationMenu = true },
                            enabled = existing == null,
                        ) {
                            val title = conversations.firstOrNull { it.id == conversationId }?.title
                                ?: tr("选择所属会话", "Select conversation")
                            Text(title)
                        }
                        DropdownMenu(
                            expanded = conversationMenu,
                            onDismissRequest = { conversationMenu = false },
                        ) {
                            conversations.forEach { conversation ->
                                DropdownMenuItem(
                                    text = { Text(conversation.title) },
                                    onClick = {
                                        conversationId = conversation.id
                                        conversationMenu = false
                                    },
                                )
                            }
                        }
                    }
                }
                item {
                    OutlinedTextField(
                        value = message,
                        onValueChange = { message = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text(tr("给未来 Agent 的信息", "Message to future Agent")) },
                        minLines = 2,
                    )
                }
                item {
                    Text(tr("首次执行时间：绝对时间和延迟秒数二选一", "First run: choose either an absolute time or a delay in seconds"), style = MaterialTheme.typography.labelMedium)
                }
                item {
                    OutlinedTextField(
                        value = at,
                        onValueChange = { at = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text(tr("ISO8601 绝对时间", "ISO8601 absolute time")) },
                        placeholder = { Text("2026-07-31T18:20:30+08:00") },
                    )
                }
                item {
                    OutlinedTextField(
                        value = afterSeconds,
                        onValueChange = { afterSeconds = it.filter(Char::isDigit) },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text(tr("多少秒之后", "Delay in seconds")) },
                    )
                }
                item {
                    OutlinedTextField(
                        value = timezone,
                        onValueChange = { timezone = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text(tr("时区", "Time zone")) },
                    )
                }
                item {
                    Column {
                        FilledTonalButton(onClick = { frequencyMenu = true }) {
                            Text(tr("重复：${frequency.name.lowercase()}", "Repeat: ${frequency.name.lowercase()}"))
                        }
                        DropdownMenu(
                            expanded = frequencyMenu,
                            onDismissRequest = { frequencyMenu = false },
                        ) {
                            RecurrenceFrequency.entries.forEach {
                                DropdownMenuItem(
                                    text = { Text(it.name.lowercase()) },
                                    onClick = {
                                        frequency = it
                                        frequencyMenu = false
                                    },
                                )
                            }
                        }
                    }
                }
                item {
                    OutlinedTextField(
                        value = interval,
                        onValueChange = { interval = it.filter(Char::isDigit) },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text(tr("每几个周期", "Every N periods")) },
                    )
                }
                if (frequency == RecurrenceFrequency.INTERVAL) {
                    item {
                        OutlinedTextField(
                            value = intervalSeconds,
                            onValueChange = { intervalSeconds = it.filter(Char::isDigit) },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text(tr("重复间隔秒数（至少15）", "Interval seconds (min 15)")) },
                        )
                    }
                }
                if (frequency in setOf(
                        RecurrenceFrequency.WEEKLY,
                        RecurrenceFrequency.MONTHLY,
                    )
                ) {
                    item {
                        OutlinedTextField(
                            value = weekdays,
                            onValueChange = { weekdays = it },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text(tr("星期（1=周一…7=周日，逗号分隔）", "Weekdays (1=Mon…7=Sun, comma-separated)")) },
                        )
                    }
                }
                if (frequency in setOf(
                        RecurrenceFrequency.MONTHLY,
                        RecurrenceFrequency.YEARLY,
                    )
                ) {
                    item {
                        OutlinedTextField(
                            value = monthDays,
                            onValueChange = { monthDays = it },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text(tr("每月日期，-1=最后一天", "Day of month, -1=last day")) },
                        )
                    }
                    item {
                        OutlinedTextField(
                            value = weekdayOrdinal,
                            onValueChange = { weekdayOrdinal = it.filter { ch -> ch.isDigit() || ch == '-' } },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text(tr("第几个星期，-1=最后一个", "Weekday ordinal, -1=last")) },
                        )
                    }
                }
                if (frequency == RecurrenceFrequency.YEARLY) {
                    item {
                        OutlinedTextField(
                            value = months,
                            onValueChange = { months = it },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text(tr("月份，逗号分隔", "Months, comma-separated")) },
                        )
                    }
                }
                if (frequency in setOf(
                        RecurrenceFrequency.DAILY,
                        RecurrenceFrequency.WEEKLY,
                        RecurrenceFrequency.MONTHLY,
                        RecurrenceFrequency.YEARLY,
                    )
                ) {
                    item {
                        OutlinedTextField(
                            value = localTime,
                            onValueChange = { localTime = it },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text(tr("本地时间 HH:mm:ss", "Local time HH:mm:ss")) },
                        )
                    }
                }
                item {
                    OutlinedTextField(
                        value = count,
                        onValueChange = { count = it.filter(Char::isDigit) },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text(tr("最多执行次数（可空）", "Max runs (optional)")) },
                    )
                }
                item {
                    OutlinedTextField(
                        value = until,
                        onValueChange = { until = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text(tr("截止时间 ISO8601（可空）", "Until ISO8601 (optional)")) },
                    )
                }
                item {
                    Column {
                        Text(tr("异常策略", "Error policies"), style = MaterialTheme.typography.labelMedium)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            FilledTonalButton(onClick = { policyMenu = "misfire" }) {
                                Text(tr("错过：${misfirePolicy.name.lowercase()}", "Misfire: ${misfirePolicy.name.lowercase()}"))
                            }
                            FilledTonalButton(onClick = { policyMenu = "invalid" }) {
                                Text(tr("无效日期：${invalidDatePolicy.name.lowercase()}", "Invalid date: ${invalidDatePolicy.name.lowercase()}"))
                            }
                        }
                        FilledTonalButton(onClick = { policyMenu = "overlap" }) {
                            Text(tr("重叠：${overlapPolicy.name.lowercase()}", "Overlap: ${overlapPolicy.name.lowercase()}"))
                        }
                        DropdownMenu(
                            expanded = policyMenu != null,
                            onDismissRequest = { policyMenu = null },
                        ) {
                            when (policyMenu) {
                                "misfire" -> MisfirePolicy.entries.forEach { value ->
                                    DropdownMenuItem(
                                        text = { Text(value.name.lowercase()) },
                                        onClick = {
                                            misfirePolicy = value
                                            policyMenu = null
                                        },
                                    )
                                }
                                "invalid" -> InvalidDatePolicy.entries.forEach { value ->
                                    DropdownMenuItem(
                                        text = { Text(value.name.lowercase()) },
                                        onClick = {
                                            invalidDatePolicy = value
                                            policyMenu = null
                                        },
                                    )
                                }
                                "overlap" -> OverlapPolicy.entries.forEach { value ->
                                    DropdownMenuItem(
                                        text = { Text(value.name.lowercase()) },
                                        onClick = {
                                            overlapPolicy = value
                                            policyMenu = null
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    runCatching {
                        require(conversationId.isNotBlank()) { loc("请选择所属会话", "Please select a conversation") }
                        require(message.isNotBlank()) { loc("请输入给未来 Agent 的信息", "Please enter a message for the future Agent") }
                        val rule = RecurrenceRule(
                            frequency = frequency,
                            interval = interval.toIntOrNull() ?: 1,
                            intervalSeconds = intervalSeconds.toLongOrNull(),
                            byWeekday = parseInts(weekdays),
                            byMonthDay = parseInts(monthDays),
                            byMonth = parseInts(months),
                            weekdayOrdinal = weekdayOrdinal.toIntOrNull(),
                            localTime = localTime.ifBlank { null },
                            timezone = timezone,
                            count = count.toIntOrNull(),
                            untilMillis = until.takeIf(String::isNotBlank)?.let {
                                RecurrenceCalculator.parseFirstRun(it, null, timezone, 0L)
                            },
                        )
                        if (existing == null) {
                            val sourceTurnId = UUID.randomUUID().toString()
                            val sourceMessageId = UUID.randomUUID().toString()
                            val sourceToolCallId = UUID.randomUUID().toString()
                            val created = AgentTaskManager.create(
                                context,
                                NewAgentTaskSpec(
                                    conversationId = conversationId,
                                    messageToSelf = message,
                                    creator = AgentTaskCreator.USER,
                                    at = at.takeIf(String::isNotBlank),
                                    afterSeconds = afterSeconds.toLongOrNull(),
                                    timezone = timezone,
                                    recurrence = rule,
                                    misfirePolicy = misfirePolicy,
                                    invalidDatePolicy = invalidDatePolicy,
                                    overlapPolicy = overlapPolicy,
                                    sourceTurnId = sourceTurnId,
                                    sourceMessageId = sourceMessageId,
                                    sourceToolCallId = sourceToolCallId,
                                ),
                            )
                            SharedAgent.appendExternalItem(
                                context,
                                conversationId,
                                ChatItem.Tool(
                                    name = "schedule_self_task",
                                    arguments = loc("由用户在设置页创建", "Created by user in Settings"),
                                    ts = LocalDateTime.now().format(
                                        DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"),
                                    ),
                                    result = loc(
                                        "已创建定时任务 ${created.id}：${created.messageToSelf}",
                                        "Created scheduled task ${created.id}: ${created.messageToSelf}",
                                    ),
                                    messageId = sourceMessageId,
                                    turnId = sourceTurnId,
                                    toolCallId = sourceToolCallId,
                                ),
                            )
                            created
                        } else {
                            val next = if (afterSeconds.isNotBlank()) {
                                RecurrenceCalculator.parseFirstRun(
                                    null,
                                    afterSeconds.toLongOrNull(),
                                    timezone,
                                )
                            } else {
                                RecurrenceCalculator.parseFirstRun(
                                    at,
                                    null,
                                    timezone,
                                )
                            }
                            AgentTaskManager.update(
                                context,
                                existing.copy(
                                    messageToSelf = message,
                                    firstScheduledAtMillis = next,
                                    nextRunAtMillis = next,
                                    recurrence = rule,
                                    misfirePolicy = misfirePolicy,
                                    invalidDatePolicy = invalidDatePolicy,
                                    overlapPolicy = overlapPolicy,
                                ),
                            )
                        }
                    }.onSuccess(onSaved)
                        .onFailure { onError(loc("保存失败：${it.message}", "Save failed: ${it.message}")) }
                },
            ) { Text(tr("保存", "Save")) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(tr("取消", "Cancel")) }
        },
    )
}

private fun parseInts(text: String): List<Int> =
    text.split(',')
        .mapNotNull { it.trim().toIntOrNull() }

@Composable
private fun statusLabel(status: AgentTaskStatus): String = when (status) {
    AgentTaskStatus.SCHEDULED -> tr("待执行", "Scheduled")
    AgentTaskStatus.RUNNING -> tr("执行中", "Running")
    AgentTaskStatus.PAUSED -> tr("已暂停", "Paused")
    AgentTaskStatus.COMPLETED -> tr("已完成", "Completed")
    AgentTaskStatus.FAILED -> tr("失败", "Failed")
}

@Composable
private fun recurrenceLabel(task: AgentTask): String = when (task.recurrence.frequency) {
    RecurrenceFrequency.ONCE -> tr("一次性", "Once")
    RecurrenceFrequency.INTERVAL -> tr("每 ${task.recurrence.intervalSeconds} 秒", "Every ${task.recurrence.intervalSeconds}s")
    RecurrenceFrequency.DAILY -> tr("每 ${task.recurrence.interval} 天", "Every ${task.recurrence.interval}d")
    RecurrenceFrequency.WEEKLY -> tr("每 ${task.recurrence.interval} 周", "Every ${task.recurrence.interval}w")
    RecurrenceFrequency.MONTHLY -> tr("每 ${task.recurrence.interval} 月", "Every ${task.recurrence.interval}mo")
    RecurrenceFrequency.YEARLY -> tr("每 ${task.recurrence.interval} 年", "Every ${task.recurrence.interval}y")
}

private fun formatTime(millis: Long, timezone: String): String =
    DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
        .withZone(ZoneId.of(timezone))
        .format(Instant.ofEpochMilli(millis))

private fun formatIso(millis: Long, timezone: String): String =
    DateTimeFormatter.ISO_OFFSET_DATE_TIME
        .format(Instant.ofEpochMilli(millis).atZone(ZoneId.of(timezone)))
