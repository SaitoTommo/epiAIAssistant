package com.phoneai.convo.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.phoneai.convo.llm.ModelUsageStore
import com.phoneai.convo.llm.UsageTotals
import com.phoneai.convo.llm.UsagePeriod
import com.phoneai.convo.ui.tr
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.util.Locale
import kotlinx.coroutines.delay

@Composable
fun ModelUsagePage() {
    val context = LocalContext.current
    var day by remember { mutableStateOf(LocalDate.now()) }
    var zone by remember { mutableStateOf(ZoneId.systemDefault().id) }
    var period by remember { mutableStateOf(UsagePeriod.TODAY) }
    var selectedMonth by remember { mutableStateOf<YearMonth?>(null) }
    var monthDialog by remember { mutableStateOf(false) }
    var resetDialog by remember { mutableStateOf(false) }
    var yearInput by remember { mutableStateOf("") }
    var monthInput by remember { mutableStateOf("") }
    var llm by remember { mutableStateOf(ModelUsageStore.summary(context)) }
    var embedding by remember { mutableStateOf(ModelUsageStore.summary(context, embedding = true)) }
    fun refresh() {
        day = LocalDate.now()
        zone = ZoneId.systemDefault().id
        val end = if (period == UsagePeriod.MONTH) (selectedMonth ?: YearMonth.from(day)).atEndOfMonth() else day
        llm = ModelUsageStore.summary(context, period, day = end)
        embedding = ModelUsageStore.summary(context, period, embedding = true, day = end)
    }
    LaunchedEffect(context, period, selectedMonth) {
        while (true) { refresh(); delay(5_000) }
    }

    val end = if (period == UsagePeriod.MONTH) (selectedMonth ?: YearMonth.from(day)).atEndOfMonth() else day
    val total = llm + embedding

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(SettingsPagePadding),
        verticalArrangement = Arrangement.spacedBy(SettingsCardSpacing),
    ) {
        // 统计范围选择
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            UsagePeriod.entries.forEach { option ->
                val label = when (option) {
                    UsagePeriod.TODAY -> tr("今天", "Today")
                    UsagePeriod.WEEK -> tr("本周", "This Week")
                    UsagePeriod.MONTH -> tr("每月", "Monthly")
                }
                FilterChip(
                    selected = period == option,
                    onClick = { period = option; refresh() },
                    label = { Text(label) },
                    shape = RoundedCornerShape(50),
                )
            }
            Spacer(Modifier.weight(1f))
            IconButton(onClick = { refresh() }) {
                Icon(Icons.Default.Refresh, contentDescription = tr("刷新用量", "Refresh usage"))
            }
            IconButton(onClick = { resetDialog = true }) {
                Icon(Icons.Default.Delete, contentDescription = tr("重置用量统计", "Reset usage stats"))
            }
        }
        if (period == UsagePeriod.MONTH) {
            val month = selectedMonth ?: YearMonth.from(day)
            OutlinedButton(
                onClick = {
                    yearInput = month.year.toString()
                    monthInput = month.monthValue.toString()
                    monthDialog = true
                },
                shape = RoundedCornerShape(12.dp),
            ) { Text(tr("选择月份：${month.year} 年 ${month.monthValue} 月", "Select month: ${month.year}-${month.monthValue.toString().padStart(2, '0')}")) }
        }

        // 合计 Hero 卡片
        Card(
            Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
        ) {
            Column(
                Modifier.padding(start = 20.dp, end = 20.dp, top = 18.dp, bottom = 20.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    tr("合计 Token", "Total Tokens"),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    total.display("total"),
                    style = MaterialTheme.typography.headlineLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    tr(
                        "${period.start(end)} 至 $end · $zone" + if (period == UsagePeriod.WEEK) " · 本周从周一开始" else "",
                        "${period.start(end)} to $end · $zone" + if (period == UsagePeriod.WEEK) " · Week starts Monday" else "",
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    HeroStat(tr("输入", "Input"), total.display("input"), Modifier.weight(1f))
                    HeroStat(tr("输出", "Output"), total.display("output"), Modifier.weight(1f))
                }
            }
        }

        // LLM 明细
        UsageGroupCard(
            title = tr("LLM（所有模型合计）", "LLM (All Models)"),
            trailing = tr("${llm["responses"]} 次响应", "${llm["responses"]} responses"),
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                StatTile(tr("总 Token", "Total Tokens"), llm.display("total"), Modifier.weight(1f))
                StatTile(
                    tr("缓存命中率", "Cache Hit Rate"),
                    llm.cacheRate?.let { String.format(Locale.US, "%.1f%%", it * 100) } ?: tr("暂无数据", "No data"),
                    Modifier.weight(1f),
                )
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                StatTile(tr("输入", "Input"), llm.display("input"), Modifier.weight(1f))
                StatTile(tr("输出", "Output"), llm.display("output"), Modifier.weight(1f))
            }
            StatLine(tr("缓存输入 Token", "Cached Input Tokens"), llm.display("cached", "cacheKnown"))
            Text(
                tr(
                    "缓存数据覆盖 ${llm["cacheKnown"]}/${llm["responses"]} 次响应；命中率按这些响应的缓存输入 Token ÷ 输入 Token 计算。",
                    "Cache data covers ${llm["cacheKnown"]}/${llm["responses"]} responses; hit rate is cached input tokens divided by input tokens across those responses.",
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        // Embedding 明细
        UsageGroupCard(
            title = tr("云端 Embedding（所有模型合计）", "Cloud Embedding (All Models)"),
            trailing = tr("${embedding["responses"]} 次响应", "${embedding["responses"]} responses"),
        ) {
            StatLine(tr("总 Token", "Total Tokens"), embedding.display("total"))
        }

        Text(
            tr(
                "从此版本开始在本机累计，按响应收到时的设备日期归档，跨月和重启后保留，可查询历史月份。包含工具调用中的每次模型请求和连通性探测，不回填历史用量。未收到用量的取消、失败请求及本地向量推理不计入；部分字段未返回时仅显示已知量，不代表服务端账单。",
                "Usage accumulates locally from this version onward, archived by device date when each response is received, retained across months and restarts, and queryable by historical month. Includes every model request during tool calls and connectivity probes; does not backfill past usage. Cancelled or failed requests with no reported usage and local embedding inference are excluded. When some fields are not returned, only known values are shown and do not represent a server-side bill.",
            ),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp, bottom = 16.dp),
        )
    }

    if (resetDialog) {
        AlertDialog(
            onDismissRequest = { resetDialog = false },
            title = { Text(tr("重置用量统计？", "Reset usage stats?")) },
            text = {
                Text(
                    tr(
                        "将删除本机记录的全部历史用量数据（含 LLM 与 Embedding），无法恢复。此操作不影响模型配置和对话内容。",
                        "This will delete all locally recorded historical usage data (LLM and Embedding) and cannot be undone. Model settings and conversations are not affected.",
                    ),
                )
            },
            confirmButton = { TextButton(onClick = {
                ModelUsageStore.resetAll(context)
                resetDialog = false
                refresh()
            }) { Text(tr("重置", "Reset"), color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { resetDialog = false }) { Text(tr("取消", "Cancel")) } },
        )
    }

    if (monthDialog) {
        val year = yearInput.toIntOrNull()
        val month = monthInput.toIntOrNull()
        val valid = year != null && year in 1..9999 && month != null && month in 1..12
        AlertDialog(
            onDismissRequest = { monthDialog = false },
            title = { Text(tr("选择统计月份", "Select month")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = yearInput, onValueChange = { yearInput = it.filter(Char::isDigit).take(4) },
                        label = { Text(tr("年份，如 2026", "Year, e.g. 2026")) }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                    OutlinedTextField(value = monthInput, onValueChange = { monthInput = it.filter(Char::isDigit).take(2) },
                        label = { Text(tr("月份，1–12", "Month, 1–12")) }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                    if (!valid) Text(tr("请输入有效的年份和月份", "Please enter a valid year and month"))
                }
            },
            confirmButton = { TextButton(enabled = valid, onClick = {
                selectedMonth = YearMonth.of(year!!, month!!)
                monthDialog = false
                refresh()
            }) { Text(tr("查看", "View")) } },
            dismissButton = { TextButton(onClick = { monthDialog = false }) { Text(tr("取消", "Cancel")) } },
        )
    }
}

@Composable
private fun UsageGroupCard(
    title: String,
    trailing: String,
    content: @Composable ColumnScope.() -> Unit,
) {
    Card(
        Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(trailing, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            content()
        }
    }
}

@Composable
private fun StatTile(label: String, value: String, modifier: Modifier = Modifier) {
    Card(
        modifier,
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun HeroStat(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun StatLine(label: String, value: String) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun UsageTotals.display(key: String, knownKey: String = "${key}Known"): String {
    if (this["responses"] == 0L) return tr("暂无记录", "No records")
    if (this[knownKey] == 0L) return tr("未知（服务未返回）", "Unknown (not returned)")
    val value = String.format(Locale.US, "%,d", this[key])
    return if (this[knownKey] < this["responses"]) tr("$value（部分已知）", "$value (partial)") else value
}
