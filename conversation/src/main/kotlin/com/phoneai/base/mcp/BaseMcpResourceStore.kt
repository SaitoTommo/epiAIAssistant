package com.phoneai.base.mcp

import android.content.Context
import java.io.File
import java.io.InputStream

object BaseMcpResourceStore {
    private const val USER_RESOURCES_DIR = "user_skills"
    private const val MAX_IMPORT_BYTES = 5L * 1024L * 1024L

    data class ManagedFile(
        val uri: String,
        val file: File,
        val mimeType: String,
    )

    fun listFiles(context: Context): List<ManagedFile> {
        val root = root(context)
        return root.walkTopDown()
            .filter { it.isFile && !it.name.startsWith(".import-") }
            .mapNotNull { file ->
                val relative = runCatching { file.relativeTo(root).invariantSeparatorsPath }.getOrNull()
                    ?: return@mapNotNull null
                if (relative.isBlank()) return@mapNotNull null
                ManagedFile(
                    uri = "skill://$relative",
                    file = file,
                    mimeType = mimeTypeFor(file.name),
                )
            }
            .sortedBy { it.uri }
            .toList()
    }

    fun isWritable(context: Context, uri: String): Boolean =
        resolveFile(context, uri)?.isFile == true

    fun importFile(
        context: Context,
        folderPath: String,
        displayName: String,
        input: InputStream,
    ): String {
        val safeName = sanitizeFileName(displayName)
        require(safeName.isNotBlank()) { "文件名无效" }
        require(isSupportedTextFile(safeName)) {
            "仅支持文本资源文件：md、txt、html、json、xml、yaml、css 或 js"
        }
        val folder = resolveFolder(context, folderPath)
        folder.mkdirs()
        val target = File(folder, safeName).canonicalFile
        require(isInsideRoot(context, target)) { "拒绝写入 Base MCP 资源目录之外" }
        require(!target.exists()) { "当前文件夹已存在 $safeName" }
        val temporary = File.createTempFile(".import-", ".tmp", folder)
        try {
            temporary.outputStream().use { output ->
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                var total = 0L
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    require(total <= MAX_IMPORT_BYTES) { "导入文件不能超过 5 MB" }
                    output.write(buffer, 0, count)
                }
            }
            require(temporary.renameTo(target)) { "无法保存导入文件" }
        } finally {
            if (temporary.exists()) temporary.delete()
        }
        return "skill://${target.relativeTo(root(context)).invariantSeparatorsPath}"
    }

    fun deleteFile(context: Context, uri: String): Boolean {
        val target = resolveFile(context, uri) ?: return false
        require(isInsideRoot(context, target)) { "拒绝删除 Base MCP 资源目录之外的文件" }
        if (!target.isFile || !target.delete()) return false
        var parent = target.parentFile
        val root = root(context).canonicalFile
        while (parent != null && parent != root && parent.isDirectory && parent.list().isNullOrEmpty()) {
            if (!parent.delete()) break
            parent = parent.parentFile
        }
        return true
    }

    private fun resolveFile(context: Context, uri: String): File? {
        if (!uri.startsWith("skill://")) return null
        val relative = uri.removePrefix("skill://").trim('/')
        if (relative.isBlank()) return null
        val file = runCatching { File(root(context), relative).canonicalFile }.getOrNull() ?: return null
        return file.takeIf { isInsideRoot(context, it) }
    }

    private fun resolveFolder(context: Context, folderPath: String): File {
        val relative = folderPath.trim('/')
        val folder = File(root(context), relative).canonicalFile
        require(folder == root(context).canonicalFile || isInsideRoot(context, folder)) {
            "目标文件夹不在 Base MCP 资源目录内"
        }
        return folder
    }

    private fun isInsideRoot(context: Context, file: File): Boolean {
        val rootPath = root(context).canonicalFile.path.trimEnd(File.separatorChar)
        val filePath = file.canonicalFile.path
        return filePath.startsWith(rootPath + File.separator)
    }

    private fun root(context: Context): File =
        File(context.filesDir, USER_RESOURCES_DIR).also { it.mkdirs() }

    private fun sanitizeFileName(raw: String): String = raw
        .substringAfterLast('/')
        .substringAfterLast('\\')
        .replace(Regex("[\\x00-\\x1F\\x7F]"), "_")
        .trim()
        .trim('.', ' ')
        .take(120)

    fun mimeTypeFor(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
        "md", "markdown" -> "text/markdown"
        "html", "htm" -> "text/html"
        "json" -> "application/json"
        "xml" -> "application/xml"
        "yaml", "yml" -> "application/yaml"
        "css" -> "text/css"
        "js" -> "text/javascript"
        else -> "text/plain"
    }

    private fun isSupportedTextFile(name: String): Boolean =
        name.substringAfterLast('.', "").lowercase() in setOf(
            "md", "markdown", "txt", "html", "htm", "json", "xml", "yaml", "yml", "css", "js",
        )
}
