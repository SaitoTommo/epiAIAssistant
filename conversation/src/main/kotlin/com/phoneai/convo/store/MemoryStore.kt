package com.phoneai.convo.store

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.UUID

@Serializable
data class MemoryEntry(
    val id: String,
    val content: String,
    val createdAt: String,
    val updatedAt: String,
    val metadata: MemoryMetadata = MemoryMetadata(),
)

object MemoryStore {
    private const val PREFS = "phoneai_memory"
    private const val KEY_ENTRIES = "entries"
    private const val MAX_ENTRIES = 20
    private const val MAX_CONTENT_CHARS = MemoryValidation.MAX_CONTENT_CHARS

    private val json = Json { ignoreUnknownKeys = true }
    private val tsFmt = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")

    fun list(context: Context): List<MemoryEntry> =
        synchronized(this) {
            val entries = readEntries(context)
            val normalized = enforceLimits(entries)
            if (normalized != entries) writeEntries(context, normalized)
            normalized
        }

    fun maxEntries(): Int = MAX_ENTRIES

    fun maxContentChars(): Int = MAX_CONTENT_CHARS

    fun promptBlock(context: Context): String {
        val entries = list(context).filter { it.metadata.status == "active" }
        if (entries.isEmpty()) {
            return "【长期记忆】\n暂无。"
        }
        return entries.joinToString(
            prefix = "【长期记忆】\n",
            separator = "\n",
        ) { "- [${it.metadata.label()}；观察于 ${it.metadata.observedAt.takeIf { t -> t > 0 }?.let(java.time.Instant::ofEpochMilli) ?: it.updatedAt}] ${it.content}" }
    }

    fun add(context: Context, content: String, metadata: MemoryMetadata = MemoryMetadata(), automatic: Boolean = false): MemoryEntry? =
        synchronized(this) {
            metadata.validate()
            if (automatic && isBlocked(context, content, metadata)) return@synchronized null
            if (!MemoryValidation.accepts(content)) return@synchronized null
            val clean = sanitizeContent(content)
            if (clean.isBlank()) return@synchronized null
            readEntries(context).firstOrNull { it.content == clean }?.let { return@synchronized if (automatic) update(context, it.id, content, metadata, true) else it }
            if (metadata.claimKey.isNotBlank()) readEntries(context).firstOrNull { it.metadata.claimKey == metadata.claimKey }?.let {
                return@synchronized update(context, it.id, content, metadata, automatic)
            }
            if (readEntries(context).size >= MAX_ENTRIES) return@synchronized null
            val now = nowTs()
            val entry = MemoryEntry(
                id = UUID.randomUUID().toString(),
                content = clean,
                createdAt = now,
                updatedAt = now,
                metadata = metadata,
            )
            val entries = enforceLimits(readEntries(context) + entry)
            writeEntries(context, entries)
            entries.firstOrNull { it.id == entry.id }
        }

    fun update(context: Context, id: String, content: String, metadata: MemoryMetadata? = null, automatic: Boolean = false): MemoryEntry? =
        synchronized(this) {
            if (!MemoryValidation.accepts(content)) return@synchronized null
            val clean = sanitizeContent(content)
            if (id.isBlank() || clean.isBlank()) return@synchronized null
            var updated: MemoryEntry? = null
            val now = nowTs()
            val entries = readEntries(context).map { entry ->
                if (entry.id == id) {
                    val next = metadata ?: entry.metadata.copy(certainty = "explicit", reason = "用户或主对话修改", observedAt = System.currentTimeMillis())
                    next.validate()
                    if (automatic) {
                        require(!isBlocked(context, content, next)) { "用户已选择不再记住该信息" }
                        require(next.observedAt >= entry.metadata.observedAt) { "旧证据不能覆盖较新的记录" }
                        require(!(entry.metadata.certainty == "explicit" && next.certainty == "inferred" && clean != entry.content)) { "推断不能覆盖明确事实；请核对用户最新陈述" }
                    }
                    entry.copy(content = clean, updatedAt = now, metadata = next.copy(evidence =
                        (entry.metadata.evidence + next.evidence).distinctBy { it.id }.sortedByDescending { it.observedAt }.take(30))).also { updated = it }
                } else {
                    entry
                }
            }
            writeEntries(context, enforceLimits(entries))
            updated
        }

    fun delete(context: Context, id: String): Boolean =
        synchronized(this) {
            val before = readEntries(context)
            val after = before.filterNot { it.id == id }
            writeEntries(context, after)
            after.size != before.size
        }

    fun replaceAll(context: Context, entries: List<MemoryEntry>) =
        synchronized(this) {
            writeEntries(context, enforceLimits(entries))
        }

    @Synchronized fun forget(context: Context, id: String): Boolean {
        val entry = list(context).firstOrNull { it.id == id } ?: return false
        val p = prefs(context)
        val blocks = p.getStringSet("blocked", emptySet()).orEmpty().toMutableSet()
        blocks += "text:${entry.content}"
        if (entry.metadata.claimKey.isNotBlank()) blocks += "key:${entry.metadata.claimKey}"
        blocks.addAll(entry.metadata.evidence.map { "source:${it.id}" })
        check(p.edit().putStringSet("blocked", blocks).commit())
        // A prior recent summary may repeat the forgotten information.
        RecentSummaryStore.save(context, RecentSummary(through = RecentSummaryStore.get(context).through))
        return delete(context, id)
    }

    fun blockedRules(context: Context): String = prefs(context).getStringSet("blocked", emptySet()).orEmpty().joinToString("\n")

    fun isBlocked(context: Context, content: String, metadata: MemoryMetadata): Boolean {
        val blocked = prefs(context).getStringSet("blocked", emptySet()).orEmpty()
        return "text:$content" in blocked || (metadata.claimKey.isNotBlank() && "key:${metadata.claimKey}" in blocked) ||
            metadata.evidence.any { "source:${it.id}" in blocked }
    }

    @Synchronized fun restore(context: Context, entry: MemoryEntry): Boolean {
        val others = list(context).filterNot { it.id == entry.id }
        if (others.size >= MAX_ENTRIES) return false
        writeEntries(context, others + entry)
        return true
    }

    private fun readEntries(context: Context): List<MemoryEntry> {
        val raw = prefs(context).getString(KEY_ENTRIES, "[]") ?: "[]"
        return runCatching { json.decodeFromString<List<MemoryEntry>>(raw) }
            .getOrDefault(emptyList())
            .mapNotNull { entry ->
                val content = sanitizeContent(entry.content)
                if (entry.id.isBlank() || content.isBlank()) null
                else entry.copy(content = content)
            }
            .distinctBy { it.id }
            .sortedBy { it.updatedAt }
    }

    private fun writeEntries(context: Context, entries: List<MemoryEntry>) {
        check(prefs(context).edit()
            .putString(KEY_ENTRIES, json.encodeToString(entries.sortedBy { it.updatedAt })).commit()) { "记忆保存失败" }
    }

    private fun enforceLimits(entries: List<MemoryEntry>): List<MemoryEntry> {
        val clean = entries
            .map { it.copy(content = sanitizeContent(it.content)) }
            .filter { it.id.isNotBlank() && it.content.isNotBlank() }
            .distinctBy { it.id }
            .sortedBy { it.updatedAt }

        return clean.takeLast(MAX_ENTRIES)
    }

    private fun sanitizeContent(content: String): String =
        content
            .replace(Regex("\\s+"), " ")
            .trim()
            .let { if (it.length <= MAX_CONTENT_CHARS) it else it.take(MAX_CONTENT_CHARS).trimEnd() }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun nowTs(): String = LocalDateTime.now().format(tsFmt)
}
