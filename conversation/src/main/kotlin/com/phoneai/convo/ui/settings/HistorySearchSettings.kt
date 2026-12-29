package com.phoneai.convo.ui.settings

import androidx.compose.material3.*
import androidx.compose.runtime.*
import com.phoneai.convo.llm.AppSettings
import com.phoneai.convo.ui.tr

@Composable
fun HistorySearchSettings(settings: AppSettings) {
    var mode by remember { mutableStateOf(settings.historySearchMode) }
    var expanded by remember { mutableStateOf(false) }
    val labels = mapOf(
        "hybrid" to tr("混合（推荐）", "Hybrid (Recommended)"),
        "keyword" to tr("关键词", "Keyword"),
        "vector" to tr("向量", "Vector"),
    )
    SettingsCard(
        title = tr("历史搜索", "History Search"),
        hint = tr(
            "三种模式均支持时间范围。关键词不依赖向量模型；混合模式在向量不可用时会标记降级。",
            "All three modes support time ranges. Keyword mode does not depend on an embedding model; Hybrid mode is marked as degraded when embeddings are unavailable.",
        ),
    ) {
        OutlinedButton(onClick = { expanded = true }) { Text(tr("默认模式：${labels[mode]}", "Default mode: ${labels[mode]}")) }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            labels.forEach { (value, label) ->
                DropdownMenuItem(text = { Text(label) }, onClick = {
                    mode = value; settings.historySearchMode = value; expanded = false
                })
            }
        }
    }
}
