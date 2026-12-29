package com.phoneai.convo.ui.settings

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import com.phoneai.base.mcp.BaseMcpResourceStore
import com.phoneai.convo.mcp.BaseMcpSupport
import com.phoneai.convo.mcp.McpBridge
import com.phoneai.convo.mcp.McpResourceDescriptor
import com.phoneai.convo.mcp.McpServerConfig
import com.phoneai.convo.ui.AppLocale
import com.phoneai.convo.ui.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@Composable
fun BaseMcpResourceManagerDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var resources by remember { mutableStateOf<List<McpResourceDescriptor>>(emptyList()) }
    var currentFolder by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf<McpResourceDescriptor?>(null) }
    var content by remember { mutableStateOf<String?>(null) }
    var loadingList by remember { mutableStateOf(false) }
    var loadingContent by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf("") }
    var pendingExportName by remember { mutableStateOf("") }
    var pendingExportContent by remember { mutableStateOf("") }
    var deleteCandidate by remember { mutableStateOf<McpResourceDescriptor?>(null) }

    fun reloadResources(afterLoad: (() -> Unit)? = null) {
        scope.launch {
            loadingList = true
            errorText = ""
            runCatching { loadBaseResources(context) }
                .onSuccess {
                    resources = it
                    afterLoad?.invoke()
                }
                .onFailure {
                    errorText = AppLocale.tr(context, "读取资源列表失败：${it.message}", "Failed to load resource list: ${it.message}")
                }
            loadingList = false
        }
    }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("*/*"),
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.openOutputStream(uri)?.use { output ->
                    output.write(pendingExportContent.toByteArray(Charsets.UTF_8))
                } ?: error(AppLocale.tr(context, "无法打开导出位置", "Unable to open export location"))
            }.onSuccess {
                Toast.makeText(context, AppLocale.tr(context, "已导出 $pendingExportName", "Exported $pendingExportName"), Toast.LENGTH_SHORT).show()
            }.onFailure {
                Toast.makeText(context, AppLocale.tr(context, "导出失败：${it.message}", "Export failed: ${it.message}"), Toast.LENGTH_LONG).show()
            }
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            scope.launch {
                loadingList = true
                errorText = ""
                val result = runCatching {
                    withContext(Dispatchers.IO) {
                        val displayName = queryDisplayName(context, uri)
                        val targetPath = listOf(currentFolder, displayName)
                            .filter { it.isNotBlank() }
                            .joinToString("/")
                        require(resources.none { it.uri == "skill://$targetPath" }) {
                            AppLocale.tr(
                                context,
                                "当前文件夹已存在 $displayName（包括内置只读资源）",
                                "This folder already contains $displayName (including built-in read-only resources)",
                            )
                        }
                        context.contentResolver.openInputStream(uri)?.use { input ->
                            BaseMcpResourceStore.importFile(context, currentFolder, displayName, input)
                        } ?: error(AppLocale.tr(context, "无法读取所选文件", "Unable to read the selected file"))
                    }
                }
                result.onSuccess { importedUri ->
                    BaseMcpSupport.reloadBaseMcpResources(context)
                    delay(700)
                    reloadResources {
                        Toast.makeText(context, AppLocale.tr(context, "已导入 $importedUri", "Imported $importedUri"), Toast.LENGTH_SHORT).show()
                    }
                }.onFailure {
                    errorText = AppLocale.tr(context, "导入失败：${it.message}", "Import failed: ${it.message}")
                    loadingList = false
                }
            }
        }
    }

    fun openResource(resource: McpResourceDescriptor) {
        selected = resource
        content = null
        loadingContent = true
        errorText = ""
        scope.launch {
            runCatching { readBaseResource(context, resource.uri) }
                .onSuccess { content = it }
                .onFailure { errorText = AppLocale.tr(context, "读取资源失败：${it.message}", "Failed to read resource: ${it.message}") }
            loadingContent = false
        }
    }

    deleteCandidate?.let { resource ->
        AlertDialog(
            onDismissRequest = { deleteCandidate = null },
            title = { Text(tr("删除资源文件？", "Delete resource file?")) },
            text = { Text(tr("将永久删除 ${resource.uri}。此操作无法撤销。", "This permanently deletes ${resource.uri}. This action cannot be undone.")) },
            confirmButton = {
                TextButton(onClick = {
                    deleteCandidate = null
                    scope.launch {
                        val deleted = withContext(Dispatchers.IO) {
                            BaseMcpResourceStore.deleteFile(context, resource.uri)
                        }
                        if (deleted) {
                            selected = null
                            content = null
                            BaseMcpSupport.reloadBaseMcpResources(context)
                            delay(700)
                            reloadResources {
                                Toast.makeText(context, AppLocale.tr(context, "资源已删除", "Resource deleted"), Toast.LENGTH_SHORT).show()
                            }
                        } else {
                            errorText = AppLocale.tr(
                                context,
                                "删除失败：该资源是内置只读文件或已不存在",
                                "Delete failed: this resource is built-in read-only or no longer exists",
                            )
                        }
                    }
                }) { Text(tr("删除", "Delete"), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { deleteCandidate = null }) { Text(tr("取消", "Cancel")) } },
        )
    }

    LaunchedEffect(Unit) { reloadResources() }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 28.dp),
            shape = RoundedCornerShape(24.dp),
            tonalElevation = 6.dp,
        ) {
            Column(Modifier.fillMaxSize().padding(16.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    if (selected != null || currentFolder.isNotBlank()) {
                        IconButton(onClick = {
                            if (selected != null) {
                                selected = null
                                content = null
                            } else {
                                currentFolder = currentFolder.substringBeforeLast('/', "")
                            }
                            errorText = ""
                        }) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = tr("返回上一级", "Go up one level"))
                        }
                    }
                    val headerTitle = selected?.name
                        ?: if (currentFolder.isNotBlank()) "skill://$currentFolder/" else tr("Base MCP资源管理", "Base MCP Resource Manager")
                    Text(
                        headerTitle,
                        style = MaterialTheme.typography.titleLarge,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                    )
                    if (selected == null) {
                        IconButton(onClick = { reloadResources() }, enabled = !loadingList) {
                            Icon(Icons.Default.Refresh, contentDescription = tr("刷新资源", "Refresh resources"))
                        }
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Default.Close, contentDescription = tr("关闭", "Close"))
                    }
                }
                HorizontalDivider()

                if (selected == null) {
                    ResourceFolder(
                        resources = resources,
                        folderPath = currentFolder,
                        loading = loadingList,
                        errorText = errorText,
                        onOpenFolder = { child ->
                            currentFolder = listOf(currentFolder, child).filter { it.isNotBlank() }.joinToString("/")
                            errorText = ""
                        },
                        onOpenResource = { openResource(it) },
                        modifier = Modifier.weight(1f),
                    )
                    val targetPrefix = if (currentFolder.isBlank()) "skill://" else "skill://$currentFolder/"
                    OutlinedButton(
                        onClick = { importLauncher.launch(arrayOf("*/*")) },
                        enabled = !loadingList,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(tr("导入到 $targetPrefix", "Import to $targetPrefix"))
                    }
                } else {
                    val resource = selected ?: return@Column
                    Text(
                        resource.uri,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 12.dp),
                    )
                    if (resource.description.isNotBlank()) {
                        Text(resource.description, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp))
                    }
                    Text(
                        if (BaseMcpResourceStore.isWritable(context, resource.uri)) tr("用户资源 | 可删除", "User resource | deletable")
                        else tr("内置资源 | 只读", "Built-in resource | read-only"),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                    Box(
                        modifier = Modifier.weight(1f).fillMaxWidth().padding(vertical = 12.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        when {
                            loadingContent -> CircularProgressIndicator(Modifier.size(36.dp))
                            errorText.isNotBlank() -> Text(errorText, color = MaterialTheme.colorScheme.error)
                            else -> Surface(
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxSize(),
                            ) {
                                SelectionContainer {
                                    Text(
                                        content.orEmpty(),
                                        style = MaterialTheme.typography.bodySmall,
                                        modifier = Modifier.padding(12.dp).verticalScroll(rememberScrollState()),
                                    )
                                }
                            }
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                        if (BaseMcpResourceStore.isWritable(context, resource.uri)) {
                            OutlinedButton(onClick = { deleteCandidate = resource }) {
                                Icon(Icons.Default.Delete, contentDescription = null)
                                Text(tr("删除", "Delete"), modifier = Modifier.padding(start = 6.dp))
                            }
                        }
                        OutlinedButton(
                            onClick = {
                                pendingExportName = resourceFileName(resource)
                                pendingExportContent = content.orEmpty()
                                exportLauncher.launch(pendingExportName)
                            },
                            enabled = content != null && !loadingContent,
                        ) { Text(tr("导出", "Export")) }
                        Button(
                            onClick = { shareBaseResource(context, resource, content.orEmpty()) },
                            enabled = content != null && !loadingContent,
                        ) {
                            Icon(Icons.Default.Share, contentDescription = null)
                            Text(tr("分享", "Share"), modifier = Modifier.padding(start = 6.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ResourceFolder(
    resources: List<McpResourceDescriptor>,
    folderPath: String,
    loading: Boolean,
    errorText: String,
    onOpenFolder: (String) -> Unit,
    onOpenResource: (McpResourceDescriptor) -> Unit,
    modifier: Modifier = Modifier,
) {
    val prefix = folderPath.takeIf { it.isNotBlank() }?.let { "$it/" }.orEmpty()
    val visible = resources.mapNotNull { resource ->
        val path = resource.uri.removePrefix("skill://")
        if (!path.startsWith(prefix)) return@mapNotNull null
        val remainder = path.removePrefix(prefix)
        remainder.takeIf { it.isNotBlank() }?.let { resource to it }
    }
    val folders = visible.mapNotNull { (_, remainder) -> remainder.substringBefore('/').takeIf { '/' in remainder } }
        .distinct().sorted()
    val files = visible.filter { (_, remainder) -> '/' !in remainder }.map { it.first }.sortedBy { it.name }

    Box(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        when {
            loading -> CircularProgressIndicator(Modifier.size(36.dp))
            errorText.isNotBlank() -> Text(errorText, color = MaterialTheme.colorScheme.error)
            folders.isEmpty() && files.isEmpty() -> Text(tr("当前文件夹为空，可从外部导入资源", "This folder is empty. You can import resources from outside."))
            else -> LazyColumn(
                modifier = Modifier.fillMaxSize().padding(top = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(folders, key = { "folder:$it" }) { folder ->
                    ResourceRow(title = "📁 $folder", subtitle = tr("文件夹", "Folder"), onClick = { onOpenFolder(folder) })
                }
                items(files, key = { it.uri }) { resource ->
                    ResourceRow(resource.name, resource.uri, resource.description) { onOpenResource(resource) }
                }
            }
        }
    }
}

@Composable
private fun ResourceRow(title: String, subtitle: String, description: String = "", onClick: () -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
    ) {
        Column(Modifier.padding(12.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (description.isNotBlank()) {
                Text(description, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp))
            }
        }
    }
}

private suspend fun loadBaseResources(context: Context): List<McpResourceDescriptor> = withContext(Dispatchers.IO) {
    val bridge = McpBridge(listOf(McpServerConfig.base()), context)
    try {
        BaseMcpSupport.connectWithWake(context, bridge)
        bridge.listResourceDescriptors()
    } finally {
        bridge.close()
    }
}

private suspend fun readBaseResource(context: Context, uri: String): String = withContext(Dispatchers.IO) {
    val bridge = McpBridge(listOf(McpServerConfig.base()), context)
    try {
        BaseMcpSupport.connectWithWake(context, bridge)
        bridge.readResource(uri)
    } finally {
        bridge.close()
    }
}

private fun queryDisplayName(context: Context, uri: android.net.Uri): String {
    val fromCursor = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
        ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
    return fromCursor?.takeIf { it.isNotBlank() } ?: uri.lastPathSegment ?: "resource.txt"
}

private fun shareBaseResource(context: Context, resource: McpResourceDescriptor, content: String) {
    runCatching {
        val directory = File(context.cacheDir, "base_mcp_resources").also { it.mkdirs() }
        val file = File(directory, resourceFileName(resource))
        file.writeText(content, Charsets.UTF_8)
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = resource.mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, resource.name)
            clipData = ClipData.newUri(context.contentResolver, file.name, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(sendIntent, AppLocale.tr(context, "分享 Base MCP 资源", "Share Base MCP resource")))
    }.onFailure {
        Toast.makeText(context, AppLocale.tr(context, "分享失败：${it.message}", "Share failed: ${it.message}"), Toast.LENGTH_LONG).show()
    }
}

private fun resourceFileName(resource: McpResourceDescriptor): String {
    val path = resource.uri.substringAfter("://", resource.uri)
    val safe = path.replace(Regex("[^A-Za-z0-9._-]+"), "_").trim('_').ifBlank { "resource.txt" }
    if (safe.substringAfterLast('.', "").isNotBlank()) return safe
    val extension = when (resource.mimeType.lowercase()) {
        "text/markdown" -> "md"
        "text/html" -> "html"
        "application/json" -> "json"
        else -> "txt"
    }
    return "$safe.$extension"
}
