package com.phoneai.convo.accumulation

import android.content.Context
import android.util.Log
import com.phoneai.convo.agent.ChatItem
import com.phoneai.convo.llm.AppSettings
import com.phoneai.convo.llm.ModelProfile
import com.phoneai.convo.store.ConversationStore
import com.phoneai.convo.store.MemoryStore
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.jsonPrimitive

/** Facade for the daily distillation pipeline: single-run guard, transcript
 *  conversation (每日沉淀 YYYY-MM-DD, written locally so the whole process is
 *  reviewable), input windowing, DistillRunner invocation, cursor advancement
 *  and per-action undo. */
object AccumulationManager {
    private const val TAG = "PhoneAI-Distill"
    private val running = AtomicBoolean(false)

    val isRunning: Boolean get() = running.get()

    fun todayTitle(date: LocalDate = LocalDate.now()) = "自动记忆整理 $date"

    suspend fun runOnce(context: Context, manual: Boolean, recentOnly: Boolean = false): DistillRun? {
        if (!running.compareAndSet(false, true)) {
            Log.i(TAG, "runOnce skipped: another distillation is already running")
            return null
        }
        val app = context.applicationContext
        var runId: String? = null
        try {
            return withContext(Dispatchers.IO) {
                if (!manual && DistillProgressStore.pending(app, recentOnly).isEmpty()) {
                    Log.i(TAG, "runOnce not triggered: no new conversation rounds")
                    return@withContext null
                }
                // We own the process-wide guard; remaining RUNNING rows belong to interrupted processes.
                AccumulationRunStore.list(app).filter { it.status == DistillRunStatus.RUNNING }.forEach { stale ->
                    AccumulationRunStore.finish(app, stale.id) { it.copy(status = DistillRunStatus.FAILED,
                        finishedAt = System.currentTimeMillis(), error = "进程中断；已保留操作记录和未处理轮次，继续恢复") }
                }
                execute(app, manual, recentOnly) { runId = it }
            }
        } catch (e: Exception) {
            Log.e(TAG, "distillation run crashed", e)
            runId?.let { id ->
                AccumulationRunStore.finish(app, id) {
                    it.copy(status = DistillRunStatus.FAILED, finishedAt = System.currentTimeMillis(), error = e.message ?: e.javaClass.simpleName)
                }
            }
            if (e is kotlinx.coroutines.CancellationException) throw e
            return runId?.let { AccumulationRunStore.get(app, it) }
        } finally {
            running.set(false)
        }
    }

    private suspend fun execute(app: Context, manual: Boolean, recentOnly: Boolean, onRunCreated: (String) -> Unit): DistillRun {
        val settings = AppSettings(app)
        val now = System.currentTimeMillis()
        val date = LocalDate.now()
        val title = todayTitle(date)
        val conversationId = ConversationStore.listConversations(app).firstOrNull { it.title == title }?.id
            ?: ConversationStore.newId().also { id ->
                ConversationStore.saveConversation(app, id, title, now, emptyList())
            }
        val profile = settings.llmProfiles.firstOrNull { it.id.isNotBlank() && it.id == settings.accumulationProfileId }
        val profileName = profile?.name ?: "跟随当前模型"
        val baseUrl = profile?.baseUrl?.takeIf { it.isNotBlank() } ?: settings.baseUrl
        val apiKey = profile?.apiKey ?: settings.apiKey
        val model = profile?.model?.takeIf { it.isNotBlank() } ?: settings.model

        return DistillRun(
            id = UUID.randomUUID().toString(),
            date = date.toString(),
            startedAt = now,
            status = DistillRunStatus.RUNNING,
            manual = manual,
            recentOnly = recentOnly,
            modelProfileName = profileName,
            modelUsed = model,
            conversationId = conversationId,
        ).let { run ->
            AccumulationRunStore.start(app, run)
            onRunCreated(run.id)

            val append = { item: ChatItem -> ConversationStore.appendMessages(app, conversationId, listOf(item)) }
            append(ChatItem.User("【自动记忆整理】${if (manual) "手动触发" else "定时触发"}：回顾新增对话和相关历史，整理长期记忆并按需创建技能（模型：$profileName）", ts()))

            val pending = DistillProgressStore.pending(app, recentOnly)
            val selected = if (recentOnly) pending.takeLast(16).asReversed() else pending
            if (selected.isEmpty()) {
                append(ChatItem.Assistant("没有新的未沉淀对话轮次，未调用模型。", ts()))
                Log.i(TAG, "run ${run.id.take(8)} skipped: no new rounds")
                return finishRun(app, settings, run.id, newCursor = now, advanced = true) {
                    it.copy(status = DistillRunStatus.SKIPPED, summary = "无新增对话轮次", finishedAt = now)
                }
            }

            val (block, usedRounds) = DistillInputBuilder.buildRoundsBlock(selected)
            val truncated = pending.size - usedRounds
            val consumed = selected.take(usedRounds)
            val newCursor = consumed.maxOf { it.createdAt }
            val memories = MemoryStore.list(app)
            val runner = DistillRunner(app, baseUrl, apiKey, model, memories, onItem = append,
                inputRounds = consumed, recentOnly = recentOnly, profile = profile, sessionId = run.id, onAction = { action ->
                    AccumulationRunStore.finish(app, run.id) { it.copy(actions = it.actions + action) }
                })
            val outcome = runner.run(todayText = "${java.time.Instant.ofEpochMilli(consumed.minOf { it.createdAt })} 至 ${java.time.Instant.ofEpochMilli(consumed.maxOf { it.createdAt })}（整理于 ${describeToday(date)}）", roundCount = usedRounds, roundsBlock = block)
            val ok = outcome.transportError == null
            if (ok) DistillProgressStore.acknowledge(app, if (recentOnly) pending else consumed, recentOnly)
            val counts = outcome.actions.filterNot { it.failed }.groupingBy { it.type }.eachCount()
            val actionSummary = buildString {
                append("记忆+${counts[DistillActionType.MEMORY_ADD] ?: 0}")
                append("/更新${counts[DistillActionType.MEMORY_UPDATE] ?: 0}")
                append("/删${counts[DistillActionType.MEMORY_DELETE] ?: 0}")
                append("，技能${counts[DistillActionType.SKILL_CREATE] ?: 0}，近期摘要${counts[DistillActionType.RECENT_UPDATE] ?: 0}")
            }
            val backlogNote = when {
                !ok -> "；本次输入未确认完成，将在重试时重新检查"
                recentOnly && truncated > 0 -> "；近期摘要仅使用最新窗口，其余 $truncated 轮仍由长期整理独立处理"
                truncated > 0 -> "；另有 $truncated 轮待处理对话，将在后续运行继续沉淀"
                else -> ""
            }
            append(ChatItem.Assistant("本次运行结束：$actionSummary。${outcome.summary}$backlogNote", ts()))
            Log.i(TAG, "run ${run.id.take(8)} ${if (ok) "completed" else "FAILED"}: calls=${outcome.llmCalls} tokens=${outcome.promptTokens}+${outcome.completionTokens} backlog=$truncated")
            finishRun(app, settings, run.id, newCursor, advanced = ok) {
                it.copy(
                    status = if (ok) DistillRunStatus.COMPLETED else DistillRunStatus.FAILED,
                    finishedAt = System.currentTimeMillis(),
                    llmCalls = outcome.llmCalls,
                    promptTokens = outcome.promptTokens,
                    completionTokens = outcome.completionTokens,
                    roundsInput = usedRounds,
                    actions = outcome.actions,
                    summary = if (ok) "$actionSummary；${outcome.summary}".take(400) else it.summary,
                    error = outcome.transportError,
                )
            }
        }
    }

    private fun finishRun(
        app: Context,
        settings: AppSettings,
        runId: String,
        newCursor: Long,
        advanced: Boolean,
        patch: (DistillRun) -> DistillRun,
    ): DistillRun {
        if (advanced) settings.accumulationLastProcessedThroughMillis = newCursor
        return AccumulationRunStore.finish(app, runId, patch)
            ?: AccumulationRunStore.get(app, runId)
            ?: error("run vanished: $runId")
    }

    /** Reverts one applied action. Undo acts against the CURRENT stores — the
     *  entry may have since been edited or evicted, in which case we report
     *  honestly instead of guessing. Transcript history is never rewritten. */
    suspend fun undo(context: Context, runId: String, actionId: String): String = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val run = AccumulationRunStore.get(app, runId) ?: return@withContext "沉淀记录不存在"
        val action = run.actions.firstOrNull { it.id == actionId } ?: return@withContext "操作记录不存在"
        if (action.undone) return@withContext action.undoNote ?: "已撤销"
        var succeeded = false
        val result: String = when (action.type) {
            DistillActionType.MEMORY_ADD -> {
                val current = MemoryStore.list(app).firstOrNull { it.id == action.memoryId }
                if (current == null || (action.afterEntry != null && current != action.afterEntry)) "记忆已删除或发生后续修改，未覆盖"
                else { succeeded = MemoryStore.delete(app, current.id); "已撤销新增记忆" }
            }
            DistillActionType.MEMORY_UPDATE, DistillActionType.MEMORY_DELETE -> {
                val current = MemoryStore.list(app).firstOrNull { it.id == action.memoryId }
                if (action.type == DistillActionType.MEMORY_UPDATE && action.afterEntry != null && current != action.afterEntry) "已有后续修改，不能覆盖"
                else if (action.type == DistillActionType.MEMORY_DELETE && current != null) "条目已恢复，未覆盖"
                else {
                    val old = action.beforeEntry
                    succeeded = if (old != null) MemoryStore.restore(app, old)
                        else if (current != null) MemoryStore.update(app, current.id, action.before.orEmpty()) != null
                        else MemoryStore.add(app, action.before.orEmpty()) != null
                    if (succeeded) "已恢复原记忆及来源" else "恢复失败，可能容量已满"
                }
            }
            DistillActionType.RECENT_UPDATE -> {
                val current = com.phoneai.convo.store.RecentSummaryStore.get(app)
                if (action.afterRecent != current) "近期摘要已有后续修改，未覆盖"
                else {
                    succeeded = com.phoneai.convo.store.RecentSummaryStore.save(app,
                        action.beforeRecent ?: com.phoneai.convo.store.RecentSummary(), force = true)
                    "已还原近期摘要"
                }
            }
            DistillActionType.SKILL_CREATE -> undoSkill(app, action).let { succeeded = it.first; it.second }
        }
        note(app, runId, actionId, undone = succeeded, result)
    }

    /** (success, user-visible text). An overwrite action (before-snapshot present)
     *  is undone by writing the old skill.md back; a fresh create is undone by
     *  delete_skill. Built-ins are refused server-side either way; a Base outage
     *  is reported honestly and the action stays undoable. */
    private suspend fun undoSkill(app: Context, action: DistillAction): Pair<Boolean, String> {
        val name = action.skillName?.takeIf { it.isNotBlank() }
            ?: return false to "该记录缺少技能名，无法撤销"
        val bridge = SkillBridge(app)
        val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
        fun callOk(result: String): Boolean = runCatching {
            json.parseToJsonElement(result).let { it as? kotlinx.serialization.json.JsonObject }
                ?.get("success")?.jsonPrimitive?.content == "true"
        }.getOrDefault(false)
        if (action.skillSnapshotId != null && action.skillAfterFingerprint != null) {
            return try {
                val result = bridge.callTool("restore_skill_version", mapOf(
                    "snapshot_id" to kotlinx.serialization.json.JsonPrimitive(action.skillSnapshotId),
                    "expected_fingerprint" to kotlinx.serialization.json.JsonPrimitive(action.skillAfterFingerprint)))
                if (callOk(result)) true to "已恢复技能完整版本（含卡片模板）" else false to "未还原：${result.take(240)}"
            } catch (e: Exception) { false to "版本恢复失败：${e.message}" }
        }
        val oldMd = action.before
        return try {
            if (oldMd.isNullOrBlank()) {
                val result = bridge.callTool(
                    "delete_skill",
                    mapOf(
                        "skill_name" to kotlinx.serialization.json.JsonPrimitive(name),
                        "confirm_delete" to kotlinx.serialization.json.JsonPrimitive(true),
                    ),
                )
                if (callOk(result)) true to "已删除技能 $name" else false to "服务端拒绝撤销：${result.take(160)}"
            } else {
                val result = bridge.callTool(
                    "create_skill",
                    mapOf(
                        "skill_name" to kotlinx.serialization.json.JsonPrimitive(name),
                        "skill_md" to kotlinx.serialization.json.JsonPrimitive(oldMd),
                        "logic_summary" to kotlinx.serialization.json.JsonPrimitive("撤销沉淀，恢复旧版说明"),
                        "overwrite" to kotlinx.serialization.json.JsonPrimitive(true),
                    ),
                )
                if (callOk(result)) {
                    true to "已恢复技能 $name 旧版说明（本次更新新增的卡片模板未回滚）"
                } else {
                    false to "恢复失败：${result.take(160)}"
                }
            }
        } catch (e: Exception) {
            false to "Base 服务不可用，技能 $name 未撤销：${e.message ?: e.javaClass.simpleName}"
        }
    }

    private fun note(app: Context, runId: String, actionId: String, undone: Boolean, text: String): String {
        AccumulationRunStore.markActionUndone(app, runId, actionId, undone, text)
        return text
    }

    private fun describeToday(date: LocalDate): String {
        val weekday = date.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.CHINA)
        return "$date $weekday"
    }

    private fun ts(): String = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
        .withZone(ZoneId.systemDefault())
        .format(Instant.now())

    /** Profile resolution kept next to the runner for symmetry with tests. */
    internal fun resolveProfile(settings: AppSettings): Pair<ModelProfile?, String> {
        val profile = settings.llmProfiles.firstOrNull { it.id.isNotBlank() && it.id == settings.accumulationProfileId }
        return profile to (profile?.name ?: "跟随当前模型")
    }
}
