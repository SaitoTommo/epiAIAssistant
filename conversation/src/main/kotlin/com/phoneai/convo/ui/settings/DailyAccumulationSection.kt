package com.phoneai.convo.ui.settings

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.phoneai.convo.accumulation.AccumulationManager
import com.phoneai.convo.accumulation.AccumulationRunStore
import com.phoneai.convo.accumulation.DailyDistillExecutionService
import com.phoneai.convo.accumulation.DailyDistillScheduler
import com.phoneai.convo.accumulation.DistillActionType
import com.phoneai.convo.accumulation.DistillInputBuilder
import com.phoneai.convo.accumulation.DistillRun
import com.phoneai.convo.accumulation.DistillRunStatus
import com.phoneai.convo.llm.AppSettings
import com.phoneai.convo.store.ConversationStore
import com.phoneai.convo.ui.AppLocale
import com.phoneai.convo.ui.LocalIsChinese
import com.phoneai.convo.ui.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 通用设置页「自动记忆沉淀」卡片：开关、时间、模型、权限提示、今日状态、
 *  立即沉淀与最近记录（逐条撤销）。视觉遵循 SettingsUiKit（同用量页）。 */
@Composable
fun DailyAccumulationSection(settings: AppSettings) {
    val context = LocalContext.current
    val isChinese = LocalIsChinese.current
    val scope = rememberCoroutineScope()

    var enabled by remember { mutableStateOf(settings.accumulationEnabled) }
    var mode by remember { mutableStateOf(settings.accumulationMode) }
    var modeMenu by remember { mutableStateOf(false) }
    var threshold by remember { mutableStateOf(settings.accumulationTurnThreshold.toString()) }
    var weekday by remember { mutableStateOf(settings.accumulationWeekday) }
    var weekMenu by remember { mutableStateOf(false) }
    var recentThreshold by remember { mutableStateOf(settings.recentSummaryTurnThreshold.toString()) }
    val modeLabels = mapOf(
        "manual" to tr("仅手动", "Manual Only"),
        "turns" to tr("按新增轮数", "By Turns"),
        "daily" to tr("每天", "Daily"),
        "weekly" to tr("每周", "Weekly"),
        "combined" to tr("轮数或每周", "Turns or Weekly"),
    )
    val weekdayShort = listOf(
        tr("一", "Mon"), tr("二", "Tue"), tr("三", "Wed"), tr("四", "Thu"),
        tr("五", "Fri"), tr("六", "Sat"), tr("日", "Sun"),
    )
    var timeText by remember { mutableStateOf(settings.accumulationTime) }
    var profileId by remember { mutableStateOf(settings.accumulationProfileId) }
    var profileMenu by remember { mutableStateOf(false) }
    var timeDialog by remember { mutableStateOf(false) }
    var statusText by remember { mutableStateOf("") }
    var runs by remember { mutableStateOf<List<DistillRun>>(emptyList()) }
    var pendingRounds by remember { mutableStateOf(-1) }
    var managerRunning by remember { mutableStateOf(false) }
    var exactAlarmAllowed by remember { mutableStateOf(true) }
    var expandedRunId by remember { mutableStateOf<String?>(null) }
    var refreshTick by remember { mutableIntStateOf(0) }

    val profiles = remember(refreshTick, settings.llmProfiles) { settings.llmProfiles }
    val profileLabel = profiles.firstOrNull { it.id == profileId }?.name ?: tr("跟随当前模型", "Follow Current Model")

    LaunchedEffect(refreshTick) {
        while (true) {
            withContext(Dispatchers.IO) {
                runs = AccumulationRunStore.list(context).take(10)
                managerRunning = AccumulationManager.isRunning
                exactAlarmAllowed = DailyDistillScheduler.canScheduleExact(context)
                pendingRounds = com.phoneai.convo.accumulation.DistillProgressStore.pending(context).size
            }
            delay(5_000)
        }
    }

    SettingsCard(
        title = tr("自动记忆整理", "Automatic Memory Curation"),
        hint = tr(
            "按轮数或时间回顾未处理对话；首次升级会重新检查历史以修复旧游标遗漏。全过程写入「自动记忆整理」会话，可查看来源与撤销。",
            "Review unprocessed conversations by turns or schedule; the first run after an upgrade rechecks history to repair missed cursor entries. The full process is saved in the “Automatic Memory Curation” conversation, where you can view sources and undo actions.",
        ),
        trailing = {
            Switch(
                checked = enabled,
                onCheckedChange = { next ->
                    enabled = next
                    settings.accumulationMode = mode
                    settings.accumulationEnabled = next
                    DailyDistillScheduler.rescheduleFromSettings(context)
                    refreshTick++
                },
            )
        },
    ) {
        if (enabled) {
            Box {
                OutlinedButton(onClick = { modeMenu = true }) { Text(tr("触发：${modeLabels[mode]}", "Trigger: ${modeLabels[mode]}")) }
                DropdownMenu(expanded = modeMenu, onDismissRequest = { modeMenu = false }) {
                    modeLabels.forEach { (value, label) -> DropdownMenuItem(text = { Text(label) }, onClick = {
                        mode = value; settings.accumulationMode = value; modeMenu = false
                        DailyDistillScheduler.rescheduleFromSettings(context, reset = true); refreshTick++
                    }) }
                }
            }
            if (mode == "turns" || mode == "combined") OutlinedTextField(value = threshold,
                onValueChange = { threshold = it.filter(Char::isDigit).take(4); threshold.toIntOrNull()?.takeIf { n -> n in 1..1000 }?.let { n -> settings.accumulationTurnThreshold = n; DailyDistillScheduler.checkSoon(context) } },
                label = { Text(tr("每多少新增轮次（1–1000）", "New turns per run (1–1000)")) }, singleLine = true)
            if (mode == "weekly" || mode == "combined") Box {
                OutlinedButton(onClick = { weekMenu = true }) { Text(tr("每周${weekdayShort[weekday - 1]}", "Every ${weekdayShort[weekday - 1]}")) }
                DropdownMenu(expanded = weekMenu, onDismissRequest = { weekMenu = false }) {
                    (1..7).forEach { day -> DropdownMenuItem(text = { Text(tr("星期${weekdayShort[day - 1]}", weekdayShort[day - 1])) }, onClick = {
                        weekday = day; settings.accumulationWeekday = day; weekMenu = false
                        DailyDistillScheduler.rescheduleFromSettings(context, reset = true); refreshTick++
                    }) }
                }
            }
            if (mode != "manual") OutlinedTextField(value = recentThreshold, onValueChange = {
                recentThreshold = it.filter(Char::isDigit).take(3)
                recentThreshold.toIntOrNull()?.takeIf { n -> n in 0..100 }?.let { n -> settings.recentSummaryTurnThreshold = n }
            }, label = { Text(tr("近期摘要刷新轮数（0 关闭，默认 5）", "Recent summary refresh turns (0 = off, default 5)")) }, singleLine = true)
            Text(
                if (settings.accumulationNextAt > 0 && mode in setOf("daily", "weekly", "combined"))
                    tr(
                        "下次计划：${java.time.Instant.ofEpochMilli(settings.accumulationNextAt).atZone(java.time.ZoneId.systemDefault())}（可能受系统节电延后）",
                        "Next scheduled: ${java.time.Instant.ofEpochMilli(settings.accumulationNextAt).atZone(java.time.ZoneId.systemDefault())} (may be delayed by battery optimization)",
                    )
                else tr("按轮数触发或手动运行", "Triggered by turns or run manually"),
                style = MaterialTheme.typography.bodySmall,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(enabled = mode in setOf("daily", "weekly", "combined"), onClick = { timeDialog = true }, shape = RoundedCornerShape(12.dp)) {
                    Text(tr("时间 $timeText", "Time $timeText"))
                }
                Box {
                    OutlinedButton(onClick = { profileMenu = true }, shape = RoundedCornerShape(12.dp)) {
                        Text(tr("模型 $profileLabel", "Model $profileLabel"), maxLines = 1)
                    }
                    DropdownMenu(expanded = profileMenu, onDismissRequest = { profileMenu = false }) {
                        DropdownMenuItem(
                            text = { Text(tr("跟随当前模型（${settings.model}）", "Follow current model (${settings.model})")) },
                            onClick = {
                                profileId = ""
                                settings.accumulationProfileId = ""
                                profileMenu = false
                            },
                        )
                        profiles.forEach { profile ->
                            DropdownMenuItem(
                                text = { Text("${profile.name} | ${profile.model}") },
                                onClick = {
                                    profileId = profile.id
                                    settings.accumulationProfileId = profile.id
                                    profileMenu = false
                                },
                            )
                        }
                    }
                }
            }
            if (!exactAlarmAllowed) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        tr("未授予精确闹钟权限，将使用系统允许的延后调度", "Exact alarm permission not granted; system-delayed scheduling will be used"),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = {
                        runCatching {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                                context.startActivity(
                                    Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM)
                                        .setData(Uri.fromParts("package", context.packageName, null))
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                )
                            }
                        }
                    }) { Text(tr("去授予", "Grant")) }
                }
            }
            Text(
                buildString {
                    val pending = if (pendingRounds < 0) "…" else "$pendingRounds"
                    append(if (isChinese) "待沉淀 $pending 轮" else "Pending: $pending turns")
                    val latest = runs.firstOrNull()
                    if (latest != null) {
                        val status = statusLabel(latest.status, isChinese)
                        append(if (isChinese) " | 上次 ${latest.date} $status" else " | Last ${latest.date} $status")
                        if (latest.llmCalls > 0) {
                            append(
                                if (isChinese) "（${latest.promptTokens}+${latest.completionTokens} tokens | ${latest.llmCalls} 次调用）"
                                else " (${latest.promptTokens}+${latest.completionTokens} tokens | ${latest.llmCalls} calls)",
                            )
                        }
                    }
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (statusText.isNotBlank()) {
                Text(statusText, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    enabled = !managerRunning,
                    shape = RoundedCornerShape(12.dp),
                    onClick = {
                        statusText = AppLocale.tr(context, "已触发，正在后台沉淀…", "Triggered; curating in the background…")
                        context.startForegroundService(
                            Intent(context, DailyDistillExecutionService::class.java)
                                .putExtra(DailyDistillExecutionService.EXTRA_MANUAL, true),
                        )
                        scope.launch { repeat(12) { delay(5_000); refreshTick++ } }
                    },
                ) { Text(if (managerRunning) tr("沉淀进行中…", "Curating…") else tr("立即沉淀一次", "Curate Now")) }
                TextButton(
                    enabled = !managerRunning,
                    onClick = {
                        settings.accumulationLastProcessedThroughMillis = 0L
                        com.phoneai.convo.accumulation.DistillProgressStore.reset(context)
                        statusText = AppLocale.tr(context, "处理记录已清零，下次将重新检查全部历史", "Processed records cleared; all history will be rechecked next time")
                        refreshTick++
                    },
                ) { Text(tr("重新检查历史", "Recheck History")) }
            }
        }
    }

    if (runs.isNotEmpty()) {
        Column(
            Modifier.fillMaxWidth().padding(top = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(tr("最近沉淀记录", "Recent Curation Runs"), style = MaterialTheme.typography.titleSmall)
            runs.forEach { run ->
                Card(
                    Modifier
                        .fillMaxWidth()
                        .clickable { expandedRunId = if (expandedRunId == run.id) null else run.id },
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                ) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                tr(
                                    "${run.date} | ${statusLabel(run.status, isChinese)}${if (run.manual) " | 手动" else ""}",
                                    "${run.date} | ${statusLabel(run.status, isChinese)}${if (run.manual) " | Manual" else ""}",
                                ),
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                if (expandedRunId == run.id) tr("收起", "Collapse") else tr("展开", "Expand"),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                        if (expandedRunId != run.id && run.summary.isNotBlank()) {
                            Text(run.summary, style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                        }
                        if (expandedRunId == run.id) {
                            run.error?.let {
                                Text(tr("错误：$it", "Error: $it"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                            }
                            if (run.actions.isEmpty()) {
                                Text(
                                    if (run.summary.isBlank()) tr("无操作", "No actions") else run.summary,
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                            run.actions.forEach { action ->
                                Text(action.summary + (action.skillName?.let { " | $it" } ?: ""), style = MaterialTheme.typography.labelMedium)
                                if (action.reason.isNotBlank()) Text(action.reason, style = MaterialTheme.typography.bodySmall)
                                var details by remember(action.id) { mutableStateOf(false) }
                                TextButton(onClick = { details = !details }) {
                                    Text(if (details) tr("收起变化", "Hide Changes") else tr("查看前后内容与来源", "View Before/After and Sources"))
                                }
                                if (details) {
                                    Text(
                                        tr("修改前：${action.before ?: "无"}", "Before: ${action.before ?: "None"}"),
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                    Text(
                                        tr("修改后：${action.after ?: "无"}", "After: ${action.after ?: "None"}"),
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                    EvidenceLinks(action.evidence)
                                }
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        "${actionLabel(action.type, isChinese)} ${action.after ?: action.before ?: ""}",
                                        style = MaterialTheme.typography.bodySmall,
                                        modifier = Modifier.weight(1f),
                                        maxLines = 2,
                                    )
                                    if (action.undone) {
                                        Text(action.undoNote ?: tr("已撤销", "Undone"), style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    } else {
                                        TextButton(enabled = !managerRunning, onClick = {
                                            statusText = AppLocale.tr(context, "撤销中…", "Undoing…")
                                            scope.launch {
                                                val failure = AppLocale.tr(context, "撤销失败：", "Undo failed: ")
                                                statusText = runCatching { AccumulationManager.undo(context, run.id, action.id) }.getOrElse { "$failure${it.message}" }
                                                refreshTick++
                                            }
                                        }) { Text(tr("撤销", "Undo")) }
                                    }
                                }
                            }
                            if (run.conversationId != null) {
                                Text(
                                    tr(
                                        "完整过程见会话「自动记忆整理 ${run.date}」",
                                        "See the full process in the “Automatic Memory Curation ${run.date}” conversation",
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (timeDialog) {
        var draft by remember { mutableStateOf(timeText) }
        val valid = draft.matches(Regex("^([01]\\d|2[0-3]):[0-5]\\d$"))
        AlertDialog(
            onDismissRequest = { timeDialog = false },
            title = { Text(tr("整理时间", "Curation Time")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(
                        value = draft,
                        onValueChange = { draft = it.filter { ch -> ch.isDigit() || ch == ':' }.take(5) },
                        label = { Text(tr("24 小时制，如 21:30", "24-hour format, e.g. 21:30")) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    )
                    if (!valid) Text(tr("请输入有效时间 HH:mm", "Enter a valid time (HH:mm)"), color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall)
                    Text(
                        tr(
                            "错过的排程顺延到下一时点，未沉淀内容届时一并处理；失败后 10 分钟自动重试（最多 3 次）。",
                            "Missed runs are deferred to the next scheduled time, and pending content is processed then; failures retry after 10 minutes (up to 3 times).",
                        ),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = { TextButton(enabled = valid, onClick = {
                timeText = draft
                settings.accumulationTime = draft
                DailyDistillScheduler.rescheduleFromSettings(context, reset = true)
                timeDialog = false
                refreshTick++
            }) { Text(tr("保存", "Save")) } },
            dismissButton = { TextButton(onClick = { timeDialog = false }) { Text(tr("取消", "Cancel")) } },
        )
    }
}

private fun statusLabel(status: DistillRunStatus, isChinese: Boolean): String = when (status) {
    DistillRunStatus.RUNNING -> if (isChinese) "进行中" else "In Progress"
    DistillRunStatus.COMPLETED -> if (isChinese) "已完成" else "Completed"
    DistillRunStatus.SKIPPED -> if (isChinese) "已跳过" else "Skipped"
    DistillRunStatus.FAILED -> if (isChinese) "失败" else "Failed"
}

private fun actionLabel(type: DistillActionType, isChinese: Boolean): String = when (type) {
    DistillActionType.RECENT_UPDATE -> if (isChinese) "近期摘要" else "Recent Summary"
    DistillActionType.MEMORY_ADD -> if (isChinese) "记忆 | 新增" else "Memory | Add"
    DistillActionType.MEMORY_UPDATE -> if (isChinese) "记忆 | 更新" else "Memory | Update"
    DistillActionType.MEMORY_DELETE -> if (isChinese) "记忆 | 删除" else "Memory | Delete"
    DistillActionType.SKILL_CREATE -> if (isChinese) "技能 | 创建" else "Skill | Create"
}
