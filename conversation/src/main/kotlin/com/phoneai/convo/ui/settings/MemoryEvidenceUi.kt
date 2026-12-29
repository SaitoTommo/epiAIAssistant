package com.phoneai.convo.ui.settings

import android.content.Intent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.phoneai.convo.MainActivity
import com.phoneai.convo.store.*
import com.phoneai.convo.ui.AppLocale
import com.phoneai.convo.ui.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

@Composable
private fun localizedMemoryLabel(metadata: MemoryMetadata): String {
    val category = when (metadata.category) {
        "profile" -> tr("个人信息", "Profile")
        "preference" -> tr("兴趣偏好", "Preferences")
        "workflow" -> tr("工作流", "Workflow")
        else -> tr("长期事实", "Long-term Fact")
    }
    val certainty = if (metadata.certainty == "inferred") {
        tr("推断，待核实", "Inferred, unverified")
    } else {
        tr("明确记录", "Explicit")
    }
    val status = when (metadata.status) {
        "active" -> tr("有效", "Active")
        "historical" -> tr("历史", "Historical")
        "superseded" -> tr("已替代", "Superseded")
        else -> metadata.status
    }
    return "$category · $certainty · $status"
}

@Composable
fun EvidenceLinks(evidence: List<MemoryEvidence>) {
    val context = LocalContext.current
    evidence.distinctBy { it.id }.forEach { ref ->
        Text("${java.time.Instant.ofEpochMilli(ref.observedAt).atZone(java.time.ZoneId.systemDefault()).toLocalDate()} · ${ref.quote}",
            style = MaterialTheme.typography.bodySmall)
        TextButton(onClick = {
            context.startActivity(Intent(context, MainActivity::class.java).apply {
                putExtra(MainActivity.EXTRA_CONVERSATION_ID, ref.conversationId)
                addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            })
        }) { Text(tr("打开来源会话 · ${ref.turnId.take(12)}", "Open source chat · ${ref.turnId.take(12)}")) }
    }
}

@Composable
fun MemoryEvidenceDetails(memory: MemoryEntry, onChanged: () -> Unit) {
    val context = LocalContext.current
    var show by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    val label = localizedMemoryLabel(memory.metadata)
    Text(label, style = MaterialTheme.typography.labelSmall)
    TextButton(onClick = { show = true }) {
        Text(tr("依据与管理（${memory.metadata.evidence.size} 条来源）", "Evidence & Manage (${memory.metadata.evidence.size} sources)"))
    }
    if (show) AlertDialog(onDismissRequest = { show = false }, title = { Text(tr("记忆依据", "Memory Evidence")) },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(memory.content)
                Text(label)
                Text(if (memory.metadata.reason.isBlank()) tr("旧版或手动记录，尚无整理理由。", "Legacy or manual entry; no curation reason recorded yet.") else memory.metadata.reason)
                if (memory.metadata.certainty == "inferred" || memory.metadata.status != "active") TextButton(onClick = {
                    val reason = AppLocale.tr(context, "用户在记忆管理页确认属实", "Confirmed as accurate by the user in Memory Management")
                    runCatching { MemoryStore.update(context, memory.id, memory.content,
                        memory.metadata.copy(certainty = "explicit", status = "active", reason = reason, observedAt = System.currentTimeMillis())) }
                        .onSuccess { show = false; onChanged() }.onFailure { error = it.message.orEmpty() }
                }) { Text(tr("确认属实并设为当前信息", "Confirm as Current")) }
                if (memory.metadata.evidence.isEmpty()) Text(tr("没有保存原始来源。", "No original sources were saved."))
                EvidenceLinks(memory.metadata.evidence)
                if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
                Text(
                    tr(
                        "“不再记住”会移除此记忆并阻止自动整理从相同主题键、内容或来源重新写回，同时清除可能含有该信息的近期摘要。",
                        "“Forget” removes this memory and prevents automatic curation from writing it back from the same topic key, content, or sources; it also clears recent summaries that may contain it.",
                    ),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }, confirmButton = { TextButton(onClick = { show = false }) { Text(tr("关闭", "Close")) } },
        dismissButton = { TextButton(onClick = {
            runCatching { MemoryStore.forget(context, memory.id) }.onSuccess { show = false; onChanged() }
                .onFailure { error = it.message ?: AppLocale.tr(context, "操作失败", "Operation failed") }
        }) { Text(tr("不再记住", "Forget")) } })
}

@Composable
fun RecentSummarySection() {
    val context = LocalContext.current
    var summary by remember { mutableStateOf(RecentSummary()) }
    var editing by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    LaunchedEffect(Unit) {
        while (true) {
            summary = withContext(Dispatchers.IO) { RecentSummaryStore.get(context) }
            delay(5000)
        }
    }
    SettingsCard(
        title = tr("最近在聊什么", "Recent Context"),
        hint = tr(
            "滚动保留目标、决定、未完成事项和下一步；超过30天未更新的摘要不再自动提供给助手。",
            "Rolling summary of goals, decisions, open items, and next steps; summaries not updated for over 30 days are no longer provided to the assistant automatically.",
        ),
    ) {
        Text(if (summary.text.isBlank()) tr("暂无近期摘要；可在自动记忆整理中设置刷新频率。", "No recent summary yet; set the refresh frequency in Automatic Memory Curation.") else summary.text)
        Row {
            TextButton(onClick = { draft = summary.text; editing = true }) { Text(tr("编辑", "Edit")) }
            TextButton(onClick = {
                runCatching { RecentSummaryStore.save(context, summary.copy(text = "", evidence = emptyList(), updatedAt = System.currentTimeMillis()), force = true) }
                    .onSuccess { summary = RecentSummaryStore.get(context) }.onFailure { error = it.message.orEmpty() }
            }) { Text(tr("清除", "Clear")) }
        }
        if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
        var sources by remember { mutableStateOf(false) }
        if (summary.evidence.isNotEmpty()) {
            TextButton(onClick = { sources = !sources }) { Text(if (sources) tr("收起来源", "Hide Sources") else tr("查看来源", "View Sources")) }
            if (sources) EvidenceLinks(summary.evidence)
        }
    }
    if (editing) AlertDialog(onDismissRequest = { editing = false }, title = { Text(tr("编辑近期摘要", "Edit Recent Summary")) },
        text = { OutlinedTextField(value = draft, onValueChange = { draft = it.take(2000) }, minLines = 4,
            maxLines = 10, supportingText = { Text("${draft.length}/2000") }) },
        confirmButton = { TextButton(onClick = {
            runCatching { RecentSummaryStore.save(context, summary.copy(text = draft, through = System.currentTimeMillis(), updatedAt = System.currentTimeMillis()), force = true) }
                .onSuccess { summary = RecentSummaryStore.get(context); editing = false }
                .onFailure { error = it.message.orEmpty(); editing = false }
        }) { Text(tr("保存", "Save")) } }, dismissButton = { TextButton(onClick = { editing = false }) { Text(tr("取消", "Cancel")) } })
}
