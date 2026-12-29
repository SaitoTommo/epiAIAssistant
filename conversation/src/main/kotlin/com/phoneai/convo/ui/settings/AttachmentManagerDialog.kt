package com.phoneai.convo.ui.settings

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.phoneai.convo.agent.SharedAgent
import com.phoneai.convo.store.ConversationStore
import com.phoneai.convo.ui.AppLocale
import com.phoneai.convo.ui.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun AttachmentManagerDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var attachments by remember { mutableStateOf<List<ConversationStore.AttachmentInfo>>(emptyList()) }
    var selectedAttachment by remember { mutableStateOf<ConversationStore.AttachmentInfo?>(null) }
    var selectedIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var deleteCandidates by remember { mutableStateOf<List<ConversationStore.AttachmentInfo>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf("") }

    fun reload() {
        scope.launch {
            loading = true
            errorText = ""
            runCatching {
                withContext(Dispatchers.IO) {
                    ConversationStore.listAttachments(context, "all", "")
                        .filterNot { it.source.startsWith("ReadAttachment:") }
                }
            }.onSuccess { loaded ->
                attachments = loaded
                selectedIds = selectedIds.intersect(loaded.mapTo(mutableSetOf()) { it.globalId })
            }.onFailure {
                errorText = AppLocale.tr(context, "读取附件失败：${it.message}", "Failed to read attachments: ${it.message}")
            }
            loading = false
        }
    }

    if (deleteCandidates.isNotEmpty()) {
        val candidates = deleteCandidates
        AlertDialog(
            onDismissRequest = { deleteCandidates = emptyList() },
            title = {
                Text(
                    if (candidates.size == 1) tr("删除附件？", "Delete attachment?")
                    else tr("删除 ${candidates.size} 个附件？", "Delete ${candidates.size} attachments?")
                )
            },
            text = {
                Text(
                    if (candidates.size == 1) {
                        tr(
                            "将永久删除“${candidates.first().fileName}”的资源文件。原对话消息和日期不会改变，但附件将无法再读取。",
                            "This permanently deletes the resource file for “${candidates.first().fileName}”. The original chat messages and dates remain unchanged, but the attachment can no longer be read.",
                        )
                    } else {
                        tr(
                            "将永久删除已选附件的资源文件。原对话消息和日期不会改变，但附件将无法再读取。",
                            "This permanently deletes the resource files for the selected attachments. The original chat messages and dates remain unchanged, but the attachments can no longer be read.",
                        )
                    },
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    deleteCandidates = emptyList()
                    scope.launch {
                        loading = true
                        var deleted = 0
                        var released = 0L
                        candidates.forEach { attachment ->
                            runCatching { SharedAgent.deleteAttachment(context, attachment.globalId) }
                                .getOrNull()
                                ?.let { bytes -> deleted += 1; released += bytes }
                        }
                        selectedAttachment = null
                        selectedIds = emptySet()
                        Toast.makeText(
                            context,
                            AppLocale.tr(context, "已删除 $deleted 个附件，释放 ${formatFileSize(released)}", "Deleted $deleted attachment(s), freed ${formatFileSize(released)}"),
                            Toast.LENGTH_SHORT,
                        ).show()
                        reload()
                    }
                }) { Text(tr("删除", "Delete"), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { deleteCandidates = emptyList() }) { Text(tr("取消", "Cancel")) } },
        )
    }

    LaunchedEffect(Unit) { reload() }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 28.dp),
            shape = RoundedCornerShape(24.dp),
            tonalElevation = 6.dp,
        ) {
            Column(Modifier.fillMaxSize().padding(16.dp)) {
                val headerTitle = selectedAttachment?.fileName
                    ?: if (selectedIds.isNotEmpty()) tr("已选择 ${selectedIds.size} 个附件", "${selectedIds.size} attachments selected")
                    else tr("附件管理", "Attachment Manager")
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    if (selectedAttachment != null) {
                        IconButton(onClick = { selectedAttachment = null; errorText = "" }) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = tr("返回附件列表", "Back to attachment list"))
                        }
                    }
                    Text(
                        headerTitle,
                        style = MaterialTheme.typography.titleLarge,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (selectedAttachment == null) {
                        IconButton(onClick = { reload() }, enabled = !loading) {
                            Icon(Icons.Default.Refresh, contentDescription = tr("刷新附件", "Refresh attachments"))
                        }
                    }
                    IconButton(onClick = onDismiss) { Icon(Icons.Default.Close, contentDescription = tr("关闭", "Close")) }
                }
                HorizontalDivider()
                if (selectedAttachment == null) {
                    AttachmentList(
                        attachments = attachments,
                        selectedIds = selectedIds,
                        loading = loading,
                        errorText = errorText,
                        onOpen = { selectedAttachment = it },
                        onToggle = { attachment ->
                            selectedIds = if (attachment.globalId in selectedIds) selectedIds - attachment.globalId
                            else selectedIds + attachment.globalId
                        },
                        modifier = Modifier.weight(1f),
                    )
                    Row(
                        Modifier.fillMaxWidth().padding(top = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TextButton(
                            onClick = {
                                selectedIds = if (selectedIds.size == attachments.size) emptySet()
                                else attachments.mapTo(mutableSetOf()) { it.globalId }
                            },
                            enabled = attachments.isNotEmpty() && !loading,
                        ) {
                            Text(
                                if (selectedIds.size == attachments.size && attachments.isNotEmpty()) tr("取消全选", "Deselect All")
                                else tr("全选", "Select All")
                            )
                        }
                        Spacer(Modifier.weight(1f))
                        OutlinedButton(
                            onClick = { deleteCandidates = attachments.filter { it.globalId in selectedIds } },
                            enabled = selectedIds.isNotEmpty() && !loading,
                        ) {
                            Icon(Icons.Default.Delete, contentDescription = null)
                            Text(tr("删除", "Delete"), modifier = Modifier.padding(start = 6.dp))
                        }
                        Button(
                            onClick = { shareAttachments(context, attachments.filter { it.globalId in selectedIds }) },
                            enabled = selectedIds.isNotEmpty() && !loading,
                        ) {
                            Icon(Icons.Default.Share, contentDescription = null)
                            Text(tr("分享", "Share"), modifier = Modifier.padding(start = 6.dp))
                        }
                    }
                } else {
                    val attachment = selectedAttachment ?: return@Column
                    AttachmentDetails(attachment, Modifier.weight(1f))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                        OutlinedButton(onClick = { deleteCandidates = listOf(attachment) }) {
                            Icon(Icons.Default.Delete, contentDescription = null)
                            Text(tr("删除", "Delete"), modifier = Modifier.padding(start = 6.dp))
                        }
                        OutlinedButton(onClick = { openAttachment(context, attachment) }) {
                            Icon(Icons.Default.Visibility, contentDescription = null)
                            Text(tr("查看", "View"), modifier = Modifier.padding(start = 6.dp))
                        }
                        Button(onClick = { shareAttachments(context, listOf(attachment)) }) {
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
private fun AttachmentList(
    attachments: List<ConversationStore.AttachmentInfo>,
    selectedIds: Set<String>,
    loading: Boolean,
    errorText: String,
    onOpen: (ConversationStore.AttachmentInfo) -> Unit,
    onToggle: (ConversationStore.AttachmentInfo) -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        when {
            loading && attachments.isEmpty() -> CircularProgressIndicator(Modifier.size(36.dp))
            errorText.isNotBlank() -> Text(errorText, color = MaterialTheme.colorScheme.error)
            attachments.isEmpty() -> Text(tr("暂无已上传附件", "No uploaded attachments"))
            else -> LazyColumn(
                modifier = Modifier.fillMaxSize().padding(top = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(attachments, key = { it.globalId }) { attachment ->
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth().clickable {
                            if (selectedIds.isEmpty()) onOpen(attachment) else onToggle(attachment)
                        },
                    ) {
                        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = attachment.globalId in selectedIds, onCheckedChange = { onToggle(attachment) })
                            Column(Modifier.weight(1f).padding(start = 8.dp)) {
                                Text(attachment.fileName, style = MaterialTheme.typography.titleSmall, maxLines = 2)
                                val createdLabel = if (attachment.createdAt.isBlank()) tr("未知日期", "Unknown date") else attachment.createdAt
                                Text(
                                    "$createdLabel · ${formatFileSize(attachment.sizeBytes)}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Text(
                                    attachment.globalId,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AttachmentDetails(attachment: ConversationStore.AttachmentInfo, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val unknown = tr("未知", "Unknown")
        val created = if (attachment.createdAt.isBlank()) unknown else attachment.createdAt
        val type = if (attachment.mimeType.isBlank()) unknown else attachment.mimeType
        val source = if (attachment.source.isBlank()) unknown else attachment.source
        Text(tr("上传日期：$created", "Uploaded: $created"), style = MaterialTheme.typography.bodySmall)
        Text(tr("类型：$type · ${formatFileSize(attachment.sizeBytes)}", "Type: $type · ${formatFileSize(attachment.sizeBytes)}"), style = MaterialTheme.typography.bodySmall)
        Text(tr("来源：$source", "Source: $source"), style = MaterialTheme.typography.bodySmall)
        Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
            SelectionContainer {
                Text(tr("附件 ID：\n${attachment.globalId}", "Attachment ID:\n${attachment.globalId}"), modifier = Modifier.padding(12.dp), style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

private fun openAttachment(context: Context, attachment: ConversationStore.AttachmentInfo) {
    val uri = ConversationStore.attachmentContentUri(context, attachment.globalId, attachment.conversationId)
    if (uri == null) {
        Toast.makeText(context, AppLocale.tr(context, "附件文件不存在", "Attachment file does not exist"), Toast.LENGTH_SHORT).show()
        return
    }
    val intent = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(uri, attachment.mimeType.ifBlank { "*/*" })
        clipData = ClipData.newUri(context.contentResolver, attachment.fileName, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    runCatching { context.startActivity(Intent.createChooser(intent, AppLocale.tr(context, "查看附件", "View attachment"))) }
        .onFailure { Toast.makeText(context, AppLocale.tr(context, "没有可查看该附件的应用", "No app available to view this attachment"), Toast.LENGTH_SHORT).show() }
}

private fun shareAttachments(context: Context, attachments: List<ConversationStore.AttachmentInfo>) {
    if (attachments.isEmpty()) return
    val entries = attachments.mapNotNull { attachment ->
        ConversationStore.attachmentContentUri(context, attachment.globalId, attachment.conversationId)
            ?.let { uri -> attachment to uri }
    }
    if (entries.isEmpty()) {
        Toast.makeText(context, AppLocale.tr(context, "已选附件文件不存在", "Selected attachment files do not exist"), Toast.LENGTH_SHORT).show()
        return
    }
    val mimeType = entries.map { it.first.mimeType }.distinct().singleOrNull()?.ifBlank { "*/*" } ?: "*/*"
    val uris = ArrayList(entries.map { it.second })
    val intent = Intent(if (uris.size == 1) Intent.ACTION_SEND else Intent.ACTION_SEND_MULTIPLE).apply {
        type = mimeType
        if (uris.size == 1) putExtra(Intent.EXTRA_STREAM, uris.first())
        else putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
        clipData = ClipData.newUri(context.contentResolver, entries.first().first.fileName, uris.first()).also { clip ->
            entries.drop(1).forEach { (attachment, uri) -> clip.addItem(ClipData.Item(attachment.fileName, null, uri)) }
        }
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    runCatching { context.startActivity(Intent.createChooser(intent, AppLocale.tr(context, "分享附件", "Share attachment"))) }
        .onFailure { Toast.makeText(context, AppLocale.tr(context, "无法分享附件：${it.message}", "Unable to share attachments: ${it.message}"), Toast.LENGTH_LONG).show() }
}

private fun formatFileSize(bytes: Long): String = when {
    bytes >= 1024L * 1024L -> "%.1f MiB".format(bytes / (1024.0 * 1024.0))
    bytes >= 1024L -> "%.1f KiB".format(bytes / 1024.0)
    else -> "$bytes B"
}
