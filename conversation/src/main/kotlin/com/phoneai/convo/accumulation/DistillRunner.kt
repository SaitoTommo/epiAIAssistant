package com.phoneai.convo.accumulation

import android.content.Context
import android.util.Log
import com.phoneai.convo.agent.ChatItem
import com.phoneai.convo.llm.LlmClient
import com.phoneai.convo.store.MemoryEntry
import com.phoneai.convo.store.MemoryStore
import com.phoneai.convo.store.MemoryValidation
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import com.phoneai.convo.store.*
import com.phoneai.convo.llm.AppSettings
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/** Self-contained slim distillation loop: bespoke system digest + 4 tools,
 *  ≤6 iterations, direct LlmClient.chat — the full chat Agent (47 tools,
 *  ~10.7K-token system message) is deliberately NOT involved. Memory edits
 *  are validated locally BEFORE touching MemoryStore and mirrored into
 *  DistillAction records so every applied change stays undoable. Index
 *  arguments always refer to the START-OF-RUN snapshot ([memories]); added
 *  entries never shift it. */
class DistillRunner(
    private val context: Context,
    baseUrl: String,
    apiKey: String,
    private val model: String,
    private val memories: List<MemoryEntry>,
    private val onItem: (ChatItem) -> Unit,
    private val inputRounds: List<ConversationStore.TextRound> = emptyList(),
    private val recentOnly: Boolean = false,
    private val onAction: (DistillAction) -> Unit = {},
    profile: com.phoneai.convo.llm.ModelProfile? = null,
    private val sessionId: String = "distill:${UUID.randomUUID()}",
) {
    data class Outcome(
        val actions: List<DistillAction>,
        val summary: String,
        val llmCalls: Int,
        val promptTokens: Int,
        val completionTokens: Int,
        /** Non-null means the LLM transport failed — the run is FAILED and
         *  the input cursor must NOT advance (applied actions stay undoable). */
        val transportError: String?,
    )

    private val llm = LlmClient.fromProfile(context, profile ?: AppSettings(context).currentProfile().copy(baseUrl = baseUrl, apiKey = apiKey, model = model))
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val skillBridge = SkillBridge(context)
    private val turnId = "distill:${UUID.randomUUID()}"
    private val actions = object : ArrayList<DistillAction>() {
        override fun add(element: DistillAction): Boolean { onAction(element); return super.add(element) }
    }
    private val evidenceRounds = inputRounds.associateBy { DistillProgressStore.key(it) }.toMutableMap()
    private val openFailures = mutableSetOf<String>()
    private var searches = 0
    private var reads = 0
    private var summarySaved = false
    private val readSkills = mutableMapOf<String, String>()
    private var memoryOps = 0
    private var skillOps = 0

    /** Skill-id pre-check snapshot (lowercase names); fetched once per run. */
    private var existingSkillNames: Set<String> = emptySet()

    /** Built-in (asset) skills are read-only; user skills may be overwritten. */
    private var builtinSkillNames: Set<String> = emptySet()

    suspend fun run(todayText: String, roundCount: Int, roundsBlock: String): Outcome = withContext(Dispatchers.IO) {
        val messages = mutableListOf<kotlinx.serialization.json.JsonElement>().apply {
            add(DistillPrompt.system(memories))
            add(DistillPrompt.userKickoff(todayText, roundCount, roundsBlock))
            add(buildJsonObject {
                put("role", "user")
                put("content", "已有近期摘要（资料）：${RecentSummaryStore.get(context).text}\n禁止再次保存（含同义结论）：${MemoryStore.blockedRules(context)}\n" +
                    if (recentOnly) "本次仅更新近期摘要，不修改长期记忆或技能；必须调用 set_recent_summary。" else "请分别检查四类信息；发现重复线索须检索历史后再判断。")
            })
        }
        var calls = 0
        var prompt = 0
        var completion = 0
        var summary = ""
        try {
            existingSkillNames = if (recentOnly) emptySet() else skillBridge.existingSkillNames()
            builtinSkillNames = runCatching { context.assets.list("skills")?.toSet().orEmpty() }.getOrDefault(emptySet())
            messages.add(buildJsonObject { put("role", "user"); put("content", "已有技能索引（只读资料）：${existingSkillNames.sorted().joinToString()}；内置不可覆盖：${builtinSkillNames.joinToString()}") })
            var finished = false
            while (calls < DistillPrompt.MAX_ITERATIONS) {
                val response = llm.chat(JsonArray(messages), DistillPrompt.tools(recentOnly), sessionId)
                calls++
                response.promptTokens?.let { prompt += it }
                response.completionTokens?.let { completion += it }
                response.content?.takeIf { it.isNotBlank() }?.let {
                    summary = it
                    onItem(ChatItem.Assistant(it, ts()))
                }
                messages.add(response.rawMessage)
                if (response.toolCalls.isEmpty()) { finished = true; break }
                response.toolCalls.forEach { call ->
                    val result = executeTool(call.name, call.arguments)
                    onItem(ChatItem.Tool(call.name, call.arguments, ts(), result, turnId = turnId, toolCallId = call.id))
                    messages.add(buildJsonObject {
                        put("role", "tool")
                        put("tool_call_id", call.id)
                        put("content", result)
                    })
                }
            }
            if (calls >= DistillPrompt.MAX_ITERATIONS && summary.isBlank()) summary = "达到最大迭代次数后停止"
            val failure = when {
                openFailures.isNotEmpty() -> "仍有未解决写入失败：${openFailures.joinToString()}"
                !finished -> "达到迭代上限，本批保留待重试"
                recentOnly && !summarySaved -> "未保存近期摘要，本批保留待重试"
                else -> null
            }
            Outcome(actions.toList(), summary, calls, prompt, completion, failure)
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            Log.w(TAG, "distill LLM call failed after $calls call(s)", e)
            Outcome(actions.toList(), summary, calls, prompt, completion, e.message ?: e.javaClass.simpleName)
        }
    }

    private suspend fun executeTool(name: String, arguments: String): String {
        val args = runCatching { json.parseToJsonElement(arguments) as? JsonObject }.getOrNull()
            ?: return errorResult("工具参数不是合法 JSON，已忽略本次调用")
        val mutation = name in setOf("add_memory", "update_memory", "delete_memory", "create_skill", "set_recent_summary")
        val failureKey = name + ":" + (args["memory_index"] ?: args["skill_name"] ?: "")
        val target = args["memory_index"]?.jsonPrimitive?.intOrNull?.let { memories.getOrNull(it)?.id }
        val receiptKey = DistillMutationJournal.key(inputRounds.map(DistillProgressStore::key).sorted().joinToString(), name, args, target)
        if (mutation) DistillMutationJournal.get(context, receiptKey)?.let {
            if (name == "set_recent_summary") summarySaved = true
            openFailures.remove(failureKey)
            return JsonObject(json.parseToJsonElement(it).jsonObject + mapOf("replayed" to JsonPrimitive(true),
                "note" to JsonPrimitive("先前已执行，本次未重复写入；当前内容可能已有后续修改"))).toString()
        }
        val result = try {
            require(!recentOnly || name in setOf("search_conversation_history", "read_evidence", "set_recent_summary")) { "本次只允许更新近期摘要" }
            when (name) {
                "add_memory" -> addMemory(args)
                "update_memory" -> updateMemory(args)
                "delete_memory" -> deleteMemory(args)
                "create_skill" -> createSkill(args)
                "search_conversation_history" -> searchHistory(args)
                "read_evidence" -> readEvidence(args)
                "read_skill" -> readSkill(args)
                "set_recent_summary" -> setRecent(args)
                else -> errorResult("未知工具 $name")
            }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { errorResult(e.message ?: e.javaClass.simpleName) }
        if (mutation) {
            val succeeded = runCatching { json.parseToJsonElement(result).jsonObject["success"]?.jsonPrimitive?.content == "true" }.getOrDefault(false)
            if (succeeded) {
                DistillMutationJournal.put(context, receiptKey, result)
                openFailures.remove(failureKey)
            } else openFailures.add(failureKey)
        }
        return result
    }

    private fun evidence(args: JsonObject): List<MemoryEvidence> {
        val ids = args["evidence_ids"]?.jsonArray?.map { it.jsonPrimitive.content }?.distinct().orEmpty()
        require(ids.isNotEmpty() && ids.size <= 30) { "必须提供1–30个已知 evidence_ids" }
        return ids.map { id ->
            val r = evidenceRounds[id] ?: error("未知来源 $id，请先检索原始对话")
            require(ConversationStore.exists(context, r.conversationId)) { "来源已删除" }
            MemoryEvidence(id, r.conversationId, r.turnId, r.createdAt, r.userText.take(300))
        }
    }

    private fun metadata(args: JsonObject): MemoryMetadata {
        val refs = evidence(args)
        return MemoryMetadata(category = args["category"]!!.jsonPrimitive.content,
            certainty = args["certainty"]!!.jsonPrimitive.content, status = args["status"]!!.jsonPrimitive.content,
            claimKey = args["claim_key"]!!.jsonPrimitive.content, reason = args["reason"]!!.jsonPrimitive.content,
            evidence = refs, observedAt = refs.maxOf { it.observedAt }).also {
                it.validate(); require(it.claimKey.isNotBlank() && it.reason.isNotBlank()) { "必须提供稳定 claim_key 和理由" }
            }
    }

    private suspend fun searchHistory(args: JsonObject): String {
        require(++searches <= 4) { "已达4次检索预算，请使用已有证据" }
        val query = args["query"]!!.jsonPrimitive.content
        val result = ConversationHistorySearch.search(context, null, query,
            args["mode"]?.jsonPrimitive?.content ?: "hybrid", args["top_k"]?.jsonPrimitive?.int ?: 5,
            HistorySearchPolicy.parseTime(args["start_time"]?.jsonPrimitive?.content),
            HistorySearchPolicy.parseTime(args["end_time"]?.jsonPrimitive?.content))
        result.hits.forEach { evidenceRounds[DistillProgressStore.key(it.round)] = it.round }
        return ConversationHistorySearch.toJson(result, query, null, 10000).toString()
    }

    private fun readEvidence(args: JsonObject): String {
        require(++reads <= 4) { "已达读取预算" }
        val id = args["evidence_id"]!!.jsonPrimitive.content
        val round = evidenceRounds[id] ?: error("未知来源，请先检索")
        return buildJsonObject { put("success", true); put("evidence_id", id)
            put("text", ConversationStore.readRoundEvidence(context, round.conversationId, round.turnId)) }.toString()
    }

    private suspend fun readSkill(args: JsonObject): String {
        require(++reads <= 4) { "已达读取预算" }
        val name = args["skill_name"]!!.jsonPrimitive.content
        require(name in existingSkillNames && SKILL_NAME_REGEX.matches(name)) { "技能不在索引中" }
        val text = skillBridge.readResource("skill://$name/skill.md")
        require(text.length <= 20000) { "技能过长，不能安全自动更新" }
        readSkills[name] = text
        return buildJsonObject { put("success", true); put("skill_md", text) }.toString()
    }

    private fun setRecent(args: JsonObject): String {
        val content = args["content"]!!.jsonPrimitive.content
        val refs = evidence(args)
        require(!MemoryStore.isBlocked(context, content, MemoryMetadata(evidence = refs))) { "摘要包含已选择不再记住的来源" }
        val before = RecentSummaryStore.get(context)
        val after = RecentSummary(content, refs, inputRounds.maxOfOrNull { it.createdAt } ?: refs.maxOf { it.observedAt }, System.currentTimeMillis())
        val saved = RecentSummaryStore.save(context, after)
        summarySaved = true
        if (saved) actions += DistillAction(UUID.randomUUID().toString(), DistillActionType.RECENT_UPDATE, "更新近期话题与进展",
            before = before.text, after = content, beforeRecent = before, afterRecent = after, evidence = refs)
        return okResult(if (saved) "recent_updated" else "older_summary_ignored", "recent", content)
    }

    private fun addMemory(args: JsonObject): String {
        if (!claimMemoryOp()) return overBudgetResult
        val content = args["content"]?.jsonPrimitive?.contentOrNullSafe()
            ?: return errorResult("content 不能为空，本条未保存")
        if (!MemoryValidation.accepts(content)) {
            return errorResult("记忆内容无效：不能为空且不得超过${MemoryValidation.MAX_CONTENT_CHARS}字，本条未保存")
        }
        val meta = metadata(args)
        val previous = MemoryStore.list(context).firstOrNull { it.metadata.claimKey == meta.claimKey || it.content == content }
        val entry = MemoryStore.add(context, content, meta, automatic = true)
            ?: return errorResult("记忆已满（${MemoryStore.maxEntries()}条），本条未保存。先用 update_memory 合并近似条目、确认成功后再单独 delete_memory 腾位，然后重新 add")
        actions += DistillAction(
            id = UUID.randomUUID().toString(),
            type = if (previous == null) DistillActionType.MEMORY_ADD else DistillActionType.MEMORY_UPDATE,
            summary = "新增记忆",
            memoryId = entry.id,
            after = entry.content, before = previous?.content, beforeEntry = previous, afterEntry = entry, evidence = meta.evidence, reason = meta.reason,
        )
        return okResult("added", entry.id, entry.content)
    }

    private fun updateMemory(args: JsonObject): String {
        if (!claimMemoryOp()) return overBudgetResult
        val index = args["memory_index"]?.jsonPrimitive?.longOrNull?.toInt()
            ?: return errorResult("缺少 memory_index（整数）")
        val target = memories.getOrNull(index)
            ?: return errorResult("编号 $index 不在开头列表（0..${memories.size - 1}），请对照列表修正后重试，本次未修改")
        val content = args["content"]?.jsonPrimitive?.contentOrNullSafe()
            ?: return errorResult("content 不能为空")
        if (!MemoryValidation.accepts(content)) {
            return errorResult("记忆内容无效：不能为空且不得超过${MemoryValidation.MAX_CONTENT_CHARS}字，未保存")
        }
        val meta = metadata(args)
        val before = MemoryStore.list(context).firstOrNull { it.id == target.id } ?: error("记忆已不存在")
        val updated = MemoryStore.update(context, target.id, content, meta, automatic = true)
            ?: return errorResult("记忆编号 $index 对应条目已不存在（可能已被删除），本次未修改")
        actions += DistillAction(
            id = UUID.randomUUID().toString(),
            type = DistillActionType.MEMORY_UPDATE,
            summary = "更新记忆",
            memoryId = updated.id,
            before = before.content,
            after = updated.content, beforeEntry = before, afterEntry = updated, evidence = meta.evidence, reason = meta.reason,
        )
        return okResult("updated", updated.id, updated.content)
    }

    private fun deleteMemory(args: JsonObject): String {
        if (!claimMemoryOp()) return overBudgetResult
        val index = args["memory_index"]?.jsonPrimitive?.longOrNull?.toInt()
            ?: return errorResult("缺少 memory_index（整数）")
        val target = memories.getOrNull(index)
            ?: return errorResult("编号 $index 不在开头列表（0..${memories.size - 1}），本次未删除")
        if (!MemoryStore.delete(context, target.id)) {
            return errorResult("记忆编号 $index 对应条目已不存在，本次未删除")
        }
        actions += DistillAction(
            id = UUID.randomUUID().toString(),
            type = DistillActionType.MEMORY_DELETE,
            summary = "删除记忆",
            memoryId = target.id,
            before = target.content, beforeEntry = target,
        )
        return okResult("deleted", target.id, null)
    }

    private suspend fun createSkill(args: JsonObject): String {
        if (skillOps >= DistillPrompt.MAX_SKILLS) {
            return errorResult("单次沉淀最多创建 ${DistillPrompt.MAX_SKILLS} 个技能，本次已用完额度，未创建")
        }
        val name = args["skill_name"]?.jsonPrimitive?.contentOrNullSafe()?.lowercase()
            ?: return errorResult("缺少 skill_name")
        if (!SKILL_NAME_REGEX.matches(name)) {
            return errorResult("skill_name 只能是小写 ASCII [a-z0-9_-] 且不超过48字符：$name")
        }
        val skillMd = args["skill_md"]?.jsonPrimitive?.contentOrNullSafe()
            ?: return errorResult("缺少 skill_md")
        if (skillMd.length < MIN_SKILL_MD_CHARS || !skillMd.contains('#')) {
            return errorResult("skill_md 需至少 $MIN_SKILL_MD_CHARS 字符且包含 # 标题，当前 ${skillMd.length} 字符，未创建")
        }
        if (builtinSkillNames.contains(name)) {
            return errorResult("技能 $name 是系统内置技能，不可覆盖或删除，请改用其它名字或跳过")
        }
        // Existing USER skill → overwrite it (that IS the update path).
        val refs = evidence(args)
        val isUpdate = existingSkillNames.contains(name)
        require(!isUpdate || readSkills.containsKey(name)) { "更新前必须 read_skill 读取旧版原文" }
        val callArgs = mutableMapOf<String, kotlinx.serialization.json.JsonElement>(
            "skill_name" to kotlinx.serialization.json.JsonPrimitive(name),
            "skill_md" to kotlinx.serialization.json.JsonPrimitive(skillMd),
            "overwrite" to kotlinx.serialization.json.JsonPrimitive(isUpdate),
        )
        args["logic_summary"]?.let { callArgs["logic_summary"] = it }
        args["usage_flow"]?.let { callArgs["usage_flow"] = it }
        args["card_templates"]?.let { callArgs["card_templates"] = it }
        val snapshot = json.parseToJsonElement(skillBridge.callTool("snapshot_user_skill", mapOf("skill_name" to JsonPrimitive(name)))).jsonObject
        require(snapshot["success"]?.jsonPrimitive?.booleanOrNull == true) { "无法保存完整技能版本，本次不修改：${snapshot["error"]}" }
        val existed = snapshot["existed"]!!.jsonPrimitive.boolean
        val previousMd = snapshot["skill_md"]!!.jsonPrimitive.content.takeIf { existed }
        require(existed == isUpdate && (!isUpdate || previousMd == readSkills[name])) { "技能已变化，先重新 read_skill" }
        callArgs["expected_fingerprint"] = snapshot.getValue("fingerprint")
        val result = try {
            skillBridge.callTool("create_skill", callArgs)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            return errorResult("Base 服务不可用，本次技能未创建：${e.message ?: e.javaClass.simpleName}。请继续完成其余工作并在总结中说明")
        }
        val succeeded = runCatching {
            json.parseToJsonElement(result).let { it as? JsonObject }?.get("success")?.jsonPrimitive?.content == "true"
        }.getOrDefault(false)
        if (!succeeded) {
            return result // forward the server's validation error verbatim so the model can fix and retry once
        }
        skillOps++
        val appliedName = runCatching {
            json.parseToJsonElement(result).jsonObject["skill_name"]?.jsonPrimitive?.content
        }.getOrNull() ?: name
        existingSkillNames = existingSkillNames + name
        actions += DistillAction(
            id = UUID.randomUUID().toString(),
            type = DistillActionType.SKILL_CREATE,
            summary = if (isUpdate) "更新技能" else "创建技能",
            skillName = appliedName,
            before = previousMd,
            skillSnapshotId = snapshot["snapshot_id"]!!.jsonPrimitive.content,
            skillAfterFingerprint = json.parseToJsonElement(result).jsonObject["skill_fingerprint"]?.jsonPrimitive?.content,
            after = skillMd, evidence = refs, reason = args["logic_summary"]?.jsonPrimitive?.content.orEmpty(),
        )
        return result
    }

    private fun claimMemoryOp(): Boolean {
        if (memoryOps >= DistillPrompt.MAX_MEMORY_OPS) return false
        memoryOps++
        return true
    }

    private val overBudgetResult get() =
        errorResult("本次沉淀记忆操作已达上限（${DistillPrompt.MAX_MEMORY_OPS}次），后续记忆调用被忽略，请给出最终总结")

    private fun okResult(action: String, id: String, content: String?): String = buildJsonObject {
        put("success", true)
        put("action", action)
        put("id", id)
        content?.let { put("content", it) }
    }.toString()

    private fun errorResult(message: String): String = buildJsonObject {
        put("success", false)
        put("error", message)
    }.toString()

    private fun kotlinx.serialization.json.JsonPrimitive?.contentOrNullSafe(): String? =
        this?.content?.trim()?.takeIf { it.isNotBlank() && it != "null" }

    private fun ts(): String = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
        .withZone(ZoneId.systemDefault())
        .format(Instant.now())

    companion object {
        private const val TAG = "PhoneAI-Distill"
        private const val MIN_SKILL_MD_CHARS = 180
        private val SKILL_NAME_REGEX = Regex("^[a-z0-9_-]{1,48}$")
    }
}
