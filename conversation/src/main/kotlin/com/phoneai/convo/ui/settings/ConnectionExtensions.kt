package com.phoneai.convo.ui.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.phoneai.convo.config.ConfigurationService
import com.phoneai.convo.llm.ApiProtocol
import com.phoneai.convo.llm.ProtocolCodec
import com.phoneai.convo.ui.AppLocale
import com.phoneai.convo.ui.tr
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Optional compatibility is separate from wire protocol selection. Presets are applied only by an
 * explicit user click; installing a file never switches APIs.
 */
@Composable
fun ConnectionExtensions(
    protocol: ApiProtocol,
    onProtocolChange: (ApiProtocol) -> Unit,
    pluginId: String,
    onPluginChange: (String) -> Unit,
    maxOutputTokens: String,
    onMaxOutputTokensChange: (String) -> Unit,
    baseUrl: String,
    model: String,
    onBaseUrlChange: (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val service = remember(context) { ConfigurationService(context) }
    var refresh by remember { mutableIntStateOf(0) }
    val plugins = remember(refresh) { service.plugins() }
    var protocolMenu by remember { mutableStateOf(false) }
    var pluginMenu by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var imported by remember { mutableStateOf<String?>(null) }
    val filePicker =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null)
                scope.launch {
                    runCatching {
                            val text =
                                withContext(Dispatchers.IO) {
                                    context.contentResolver.openInputStream(uri)?.use {
                                        val output = java.io.ByteArrayOutputStream()
                                        val buffer = ByteArray(8192)
                                        while (true) {
                                            val count = it.read(buffer)
                                            if (count < 0) break
                                            require(output.size() + count <= 262144) {
                                                AppLocale.tr(context, "插件超过 256 KiB", "Plugin exceeds 256 KiB")
                                            }
                                            output.write(buffer, 0, count)
                                        }
                                        output.toString("UTF-8")
                                    } ?: error(AppLocale.tr(context, "无法读取文件", "Unable to read file"))
                                }
                            com.phoneai.convo.config.CompatibilityPlugin.parse(text)
                            imported = text
                        }
                        .onFailure { status = it.message.orEmpty() }
                }
        }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(tr("API 协议", "API Protocol"), style = MaterialTheme.typography.labelLarge)
        Box {
            OutlinedButton(onClick = { protocolMenu = true }) { Text(protocol.label) }
            DropdownMenu(expanded = protocolMenu, onDismissRequest = { protocolMenu = false }) {
                ApiProtocol.entries.forEach { value ->
                    DropdownMenuItem(
                        text = { Text(value.label) },
                        onClick = {
                            onProtocolChange(value)
                            protocolMenu = false
                        },
                    )
                }
            }
        }
        Text(
            tr("最终请求：${ProtocolCodec.url(baseUrl, protocol, model)}", "Final request: ${ProtocolCodec.url(baseUrl, protocol, model)}"),
            style = MaterialTheme.typography.bodySmall,
        )
        OutlinedTextField(
            value = maxOutputTokens,
            onValueChange = { onMaxOutputTokensChange(it.filter(Char::isDigit).take(7)) },
            label = { Text(tr("最大输出 token（0：使用协议默认）", "Max output tokens (0: use protocol default)")) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Text(tr("兼容插件", "Compatibility Plugin"), style = MaterialTheme.typography.labelLarge)
        Box {
            OutlinedButton(onClick = { pluginMenu = true }) {
                val selectedName = plugins.firstOrNull { it.id == pluginId }?.name
                Text(
                    selectedName ?: if (pluginId.isBlank()) tr("无", "None") else tr("缺失：$pluginId", "Missing: $pluginId")
                )
            }
            DropdownMenu(expanded = pluginMenu, onDismissRequest = { pluginMenu = false }) {
                DropdownMenuItem(
                    text = { Text(tr("无", "None")) },
                    onClick = {
                        onPluginChange("")
                        pluginMenu = false
                    },
                )
                plugins.forEach { plugin ->
                    DropdownMenuItem(
                        text = { Text("${plugin.name} ${plugin.version}") },
                        onClick = {
                            onPluginChange(plugin.id)
                            pluginMenu = false
                        },
                    )
                }
            }
        }
        val selected = plugins.firstOrNull { it.id == pluginId }
        selected?.let { plugin ->
            Text(
                tr(
                    "${plugin.id} | ${plugin.version}\n适用地址：${plugin.allowedOrigins.joinToString()}\n请求头：${plugin.headers.keys.joinToString()}",
                    "${plugin.id} | ${plugin.version}\nAllowed origins: ${plugin.allowedOrigins.joinToString()}\nHeaders: ${plugin.headers.keys.joinToString()}",
                ),
                style = MaterialTheme.typography.bodySmall,
            )
            plugin.presets[protocol]?.let { preset ->
                TextButton(onClick = { onBaseUrlChange(preset.baseUrl) }) { Text(tr("填入该协议的插件地址预设", "Fill in the plugin URL preset for this protocol")) }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(
                onClick = {
                    filePicker.launch(
                        arrayOf("application/json", "text/plain", "application/octet-stream")
                    )
                }
            ) {
                Text(tr("导入插件 JSON", "Import Plugin JSON"))
            }
            if (selected != null)
                TextButton(
                    onClick = {
                        runCatching {
                                service.change(
                                    buildJsonObject {
                                        put("domain", "plugins")
                                        put("action", "uninstall")
                                        put("id", selected.id)
                                        put("expectedRevision", service.revision)
                                        put("operationId", UUID.randomUUID().toString())
                                    }
                                )
                                onPluginChange("")
                                refresh++
                                status = AppLocale.tr(context, "插件已卸载", "Plugin uninstalled")
                            }
                            .onFailure { status = it.message.orEmpty() }
                    }
                ) {
                    Text(tr("卸载所选插件", "Uninstall Selected Plugin"))
                }
        }
        if (status.isNotBlank()) Text(status, style = MaterialTheme.typography.bodySmall)
    }

    imported?.let { text ->
        val plugin = com.phoneai.convo.config.CompatibilityPlugin.parse(text)
        val exists = plugins.any { it.id == plugin.id }
        AlertDialog(
            onDismissRequest = { imported = null },
            title = { Text(if (exists) tr("更新兼容插件", "Update Compatibility Plugin") else tr("安装兼容插件", "Install Compatibility Plugin")) },
            text = {
                Text(
                    tr(
                        "${plugin.name} ${plugin.version}\n${plugin.allowedOrigins.joinToString()}\n请求头：${plugin.headers.keys.joinToString()}\n安装不会切换当前配置。",
                        "${plugin.name} ${plugin.version}\n${plugin.allowedOrigins.joinToString()}\nHeaders: ${plugin.headers.keys.joinToString()}\nInstalling does not switch the current configuration.",
                    )
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        runCatching { service.installPlugin(text, replace = exists) }
                            .onSuccess {
                                refresh++
                                status = AppLocale.tr(context, "插件已保存", "Plugin saved")
                            }
                            .onFailure { status = it.message.orEmpty() }
                        imported = null
                    }
                ) {
                    Text(if (exists) tr("替换版本", "Replace Version") else tr("安装", "Install"))
                }
            },
            dismissButton = { TextButton(onClick = { imported = null }) { Text(tr("取消", "Cancel")) } },
        )
    }
}
