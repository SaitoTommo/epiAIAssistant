package com.phoneai.base.mcp

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.Base64
import java.util.UUID
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** Server-owned snapshots, never arbitrary model-supplied paths or file bodies.
 * Restores the complete directory, including removal of newly added templates. */
class UserSkillVersions(private val filesDir: File) {
    @Serializable data class Snapshot(val id: String, val name: String, val existed: Boolean,
        val files: Map<String, String>, val fingerprint: String, val createdAt: Long)
    private val json = Json { ignoreUnknownKeys = true }
    private val versions = File(filesDir, "user_skill_versions").also { it.mkdirs() }
    private val root = File(filesDir, "user_skills").also { it.mkdirs() }.canonicalFile

    private fun directory(name: String): File {
        require(Regex("^[a-z0-9_-]{1,48}$").matches(name)) { "无效技能名" }
        return File(root, name).canonicalFile.also { require(it.parentFile == root) }
    }

    private fun contents(name: String): Map<String, String> {
        val dir = directory(name)
        if (!dir.exists()) return emptyMap()
        val files = dir.walkTopDown().filter { it.isFile }.toList()
        require(files.size <= 100 && files.sumOf { it.length() } <= 5 * 1024 * 1024) { "技能过大，无法创建完整快照" }
        return files.associate { file ->
            require(file.canonicalPath.startsWith(dir.path + File.separator)) { "拒绝目录外的链接" }
            file.relativeTo(dir).invariantSeparatorsPath to Base64.getEncoder().encodeToString(file.readBytes())
        }
    }

    fun fingerprint(name: String): String = digest(directory(name).exists(), contents(name))

    fun snapshot(name: String): Snapshot {
        val files = contents(name)
        val existed = directory(name).exists()
        val result = Snapshot(UUID.randomUUID().toString(), name, existed, files, digest(existed, files), System.currentTimeMillis())
        val target = File(versions, "${result.id}.json")
        target.writeText(json.encodeToString(result))
        return result
    }

    fun load(id: String): Snapshot {
        require(Regex("^[a-f0-9-]{36}$").matches(id)) { "无效版本编号" }
        return json.decodeFromString<Snapshot>(File(versions, "$id.json").readText())
    }

    fun restore(id: String, expectedFingerprint: String): Snapshot {
        val s = load(id)
        require(fingerprint(s.name) == expectedFingerprint) { "技能已有后续修改，拒绝覆盖；请先查看最新版本" }
        require(digest(s.existed, s.files) == s.fingerprint) { "版本快照校验失败" }
        val dir = directory(s.name)
        val staging = File(versions, "restore-${UUID.randomUUID()}")
        val backup = File(versions, "backup-${UUID.randomUUID()}")
        try {
            if (s.existed) {
                staging.mkdirs()
                s.files.forEach { (path, encoded) ->
                    val file = File(staging, path).canonicalFile
                    require(file.path.startsWith(staging.canonicalPath + File.separator)) { "快照路径越界" }
                    file.parentFile!!.mkdirs(); file.writeBytes(Base64.getDecoder().decode(encoded))
                }
            }
            if (dir.exists()) Files.move(dir.toPath(), backup.toPath(), StandardCopyOption.ATOMIC_MOVE)
            try {
                if (s.existed) Files.move(staging.toPath(), dir.toPath(), StandardCopyOption.ATOMIC_MOVE)
            } catch (e: Exception) {
                if (backup.exists()) Files.move(backup.toPath(), dir.toPath(), StandardCopyOption.ATOMIC_MOVE)
                throw e
            }
            return s
        } finally {
            // Generated paths are confined to the private versions directory.
            if (staging.exists()) staging.deleteRecursively()
            if (backup.exists() && fingerprint(s.name) == s.fingerprint) backup.deleteRecursively()
        }
    }

    private fun digest(existed: Boolean, files: Map<String, String>): String = MessageDigest.getInstance("SHA-256")
        .digest((existed.toString() + json.encodeToString<Map<String, String>>(files.toSortedMap())).toByteArray())
        .joinToString("") { "%02x".format(it) }
}
