package com.phoneai.convo.ui.settings

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.phoneai.convo.llm.ModelProfile
import com.phoneai.convo.ui.AppLocale
import com.phoneai.convo.ui.tr

@Composable
fun ModelProfilesEditor(
    profiles: List<ModelProfile>,
    current: ModelProfile,
    onProfilesChange: (List<ModelProfile>) -> Unit,
    onLoad: (ModelProfile) -> Unit,
    applyHint: String,
) {
    val context = LocalContext.current
    var name by remember { mutableStateOf("") }
    var selectedId by remember { mutableStateOf<String?>(null) }
    var expanded by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    val localizedApplyHint = when (applyHint) {
        "载入后点顶部「保存」生效。" -> tr("载入后点顶部「保存」生效。", "Takes effect after tapping “Save” at the top.")
        "载入后点「应用并重建向量库」。" -> tr("载入后点「应用并重建向量库」。", "Takes effect after tapping “Apply & Rebuild Vector Store”.")
        else -> applyHint
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Box {
            OutlinedButton(onClick = { expanded = true }, enabled = profiles.isNotEmpty()) {
                Text(tr("载入已保存配置（${profiles.size}）", "Load Saved Profile (${profiles.size})"))
            }
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                profiles.forEach { profile ->
                    val versionLabel = if (profile.promptVersion == com.phoneai.convo.llm.AppSettings.PROMPT_VERSION_LEAN) {
                        tr(" · 精简提示词", " · Lean prompt")
                    } else ""
                    DropdownMenuItem(text = { Text(profile.name + versionLabel) }, onClick = {
                        selectedId = profile.id
                        name = profile.name
                        onLoad(profile)
                        expanded = false
                        status = AppLocale.tr(
                            context,
                            "已载入：${profile.name}。$localizedApplyHint",
                            "Loaded: ${profile.name}. $localizedApplyHint",
                        )
                    })
                }
            }
        }
        OutlinedTextField(value = name, onValueChange = { name = it },
            label = { Text(tr("配置名称", "Profile Name")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(enabled = name.isNotBlank(), onClick = {
                val profile = current.copy(id = java.util.UUID.randomUUID().toString(), name = name.trim())
                onProfilesChange(profiles + profile)
                selectedId = profile.id
                status = AppLocale.tr(context, "已另存为：${profile.name}", "Saved as: ${profile.name}")
            }) { Text(tr("另存为新配置", "Save as New Profile")) }
            TextButton(enabled = name.isNotBlank() && profiles.any { it.id == selectedId }, onClick = {
                onProfilesChange(profiles.map {
                    if (it.id == selectedId) current.copy(id = it.id, name = name.trim()) else it
                })
                status = AppLocale.tr(context, "已更新保存的配置", "Saved profile updated")
            }) { Text(tr("更新", "Update")) }
            TextButton(enabled = profiles.any { it.id == selectedId }, onClick = {
                onProfilesChange(profiles.filterNot { it.id == selectedId })
                selectedId = null
                status = AppLocale.tr(context, "已删除保存的配置，当前使用的模型不变", "Saved profile deleted; the current model is unchanged")
            }) { Text(tr("删除", "Delete")) }
        }
        Text(localizedApplyHint, style = MaterialTheme.typography.bodySmall)
        if (status.isNotBlank()) Text(status, style = MaterialTheme.typography.bodySmall)
    }
}
