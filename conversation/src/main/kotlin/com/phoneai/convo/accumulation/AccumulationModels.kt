package com.phoneai.convo.accumulation

import kotlinx.serialization.Serializable

/** Lifecycle of one daily distillation run. SKIPPED means there were no new
 *  text rounds — recorded without any LLM call. */
@Serializable
enum class DistillRunStatus { RUNNING, COMPLETED, SKIPPED, FAILED }

/** One applied (or attempted) distillation action. These records are the
 *  audit trail the user reviews, and the anchor for 撤销. */
@Serializable
enum class DistillActionType { MEMORY_ADD, MEMORY_UPDATE, MEMORY_DELETE, SKILL_CREATE, RECENT_UPDATE }

@Serializable
data class DistillAction(
    val id: String,                       // UUID — undo anchor, stable across edits
    val type: DistillActionType,
    val summary: String,                  // model's one-line reason, captured at apply time
    val memoryId: String? = null,         // ADD/UPDATE: entry id after apply; DELETE: lost id
    val before: String? = null,           // UPDATE/DELETE: snapshot for undo
    val after: String? = null,            // ADD/UPDATE: applied content
    val skillName: String? = null,        // SKILL_CREATE: server-sanitized name
    val failed: Boolean = false,          // tool ran but apply failed (memory full, etc.)
    val undone: Boolean = false,
    val undoNote: String? = null,
    val beforeEntry: com.phoneai.convo.store.MemoryEntry? = null,
    val afterEntry: com.phoneai.convo.store.MemoryEntry? = null,
    val beforeRecent: com.phoneai.convo.store.RecentSummary? = null,
    val afterRecent: com.phoneai.convo.store.RecentSummary? = null,
    val evidence: List<com.phoneai.convo.store.MemoryEvidence> = emptyList(),
    val reason: String = "",
    val skillSnapshotId: String? = null,
    val skillAfterFingerprint: String? = null,
)

@Serializable
data class DistillRun(
    val id: String,
    val date: String,                     // yyyy-MM-dd device local, at run start
    val startedAt: Long,
    val finishedAt: Long? = null,
    val status: DistillRunStatus,
    val manual: Boolean = false,
    val recentOnly: Boolean = false,
    val modelProfileName: String,         // chosen profile name or "跟随当前模型"
    val modelUsed: String = "",
    val roundsInput: Int = 0,
    val llmCalls: Int = 0,
    val promptTokens: Int = 0,
    val completionTokens: Int = 0,
    val conversationId: String? = null,   // 每日沉淀 transcript conversation
    val summary: String = "",
    val error: String? = null,
    val actions: List<DistillAction> = emptyList(),
)
