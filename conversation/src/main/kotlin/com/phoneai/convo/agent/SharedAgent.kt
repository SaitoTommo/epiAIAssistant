package com.phoneai.convo.agent

import android.content.Context
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.phoneai.base.BaseEventLog
import com.phoneai.convo.llm.LlmClient
import com.phoneai.convo.mcp.BaseMcpSupport
import com.phoneai.convo.mcp.McpBridge
import com.phoneai.convo.store.ConversationStore
import com.phoneai.convo.scheduler.AgentTaskManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * Process-wide conversation registry shared by the main ChatScreen and the
 * VoiceInteractionSession floating panel.
 *
 * Each conversation owns its own Agent instance, so Agent.messages and
 * Agent.activeGeneration cannot bleed across history switches.
 */
object SharedAgent {
    private const val TAG = "PhoneAI-SharedAgent"
    private val tsFmt = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")

    private class ConversationSession(val conversationId: String) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        var agent: Agent? = null
        var connectionKey: String = ""
        var generationCounter: Int = 0
        var activeGeneration: Int? = null
        val reservedGenerations = mutableSetOf<Int>()
        val jobsByGeneration = mutableMapOf<Int, Job>()
        val retryIndexByGeneration = mutableMapOf<Int, Int>()
        var interruptedGeneration: Int? = null

        fun close() {
            agent?.abortInFlight()
            jobsByGeneration.values.forEach { it.cancel() }
            jobsByGeneration.clear()
            reservedGenerations.clear()
            activeGeneration = null
            retryIndexByGeneration.clear()
            interruptedGeneration = null
            scope.cancel()
        }
    }

    /** Agent for the currently visible conversation. */
    var agent: Agent? = null
        private set

    var bridge: McpBridge? = null
        private set

    private var llm: LlmClient? = null
    private var maxToolIterations: Int = 12
    private var configuredKey: String = ""
    private val retiredBridges = mutableListOf<McpBridge>()
    var configurationWarning by mutableStateOf<String?>(null)
        private set

    private fun connectionKey(context: Context): String {
        val settings = com.phoneai.convo.llm.AppSettings(context)
        val raw = kotlinx.serialization.json.Json.encodeToString(com.phoneai.convo.llm.ModelProfile.serializer(), settings.currentProfile()) +
            settings.mcpServers.toString() + settings.activeMemoryMode + com.phoneai.convo.config.ConfigurationService(context).plugins().toString()
        return java.security.MessageDigest.getInstance("SHA-256").digest(raw.toByteArray()).joinToString("") { "%02x".format(it) }
    }

    private val sessionsByConversation = mutableMapOf<String, ConversationSession>()

    /** Currently active conversation ID. */
    var currentId by mutableStateOf(ConversationStore.newId())

    /** Index after the current turn's User item where an interrupted retry should truncate. */
    var interruptedGenerationRetryIndex by mutableStateOf<Int?>(null)
        private set
    private val interruptedRetryIndexes = mutableMapOf<String, Int>()

    /** Shared visible conversation items. */
    val items = mutableStateListOf<ChatItem>()

    /** Persisted card presentation for the visible conversation. */
    var activeCardBatchId by mutableStateOf<String?>(null)
        private set
    /** Latest visible batch is tracked independently for each card placement. */
    val activeCardBatchIds = mutableStateMapOf<String, String>()
    /** At most one card is expanded per batch; batches/placements can coexist. */
    val expandedCardIds = mutableStateListOf<String>()

    /** Cards closed in the active presentation; deletion remains a separate Card flag. */
    private val temporarilyHiddenCardIds = mutableStateListOf<String>()

    /** Title shown in drawer and top bar. */
    var currentTitle by mutableStateOf(defaultTitle())
        private set

    /** Timestamp when current conversation was created. */
    var currentCreatedAt: Long = System.currentTimeMillis()

    /** Whether the current visible conversation has unsaved changes. */
    private var dirty = false

    /** IDs of conversations currently generating. */
    val generatingConvIds = mutableStateListOf<String>()

    /** True while the current visible conversation has an in-flight request. */
    var isGenerating by mutableStateOf(false)
        private set

    fun isGenerating(convId: String): Boolean = generatingConvIds.contains(convId)

    private fun sessionFor(convId: String): ConversationSession =
        sessionsByConversation.getOrPut(convId) { ConversationSession(convId) }

    suspend fun configure(
        context: Context,
        bridge: McpBridge,
        llm: LlmClient,
        maxToolIterations: Int,
        onProgress: (String) -> Unit = {},
    ): Agent {
        this.bridge = bridge
        this.llm = llm
        configuredKey = connectionKey(context)
        this.maxToolIterations = maxToolIterations
        val currentAgent = ensureAgent(context, currentId, onProgress)
        agent = currentAgent
        return currentAgent
    }

    suspend fun ensureAgent(
        context: Context,
        convId: String = currentId,
        onProgress: (String) -> Unit = {},
    ): Agent {
        val session = sessionFor(convId)
        val desiredKey = connectionKey(context)
        session.agent?.takeIf { session.connectionKey == desiredKey }?.let {
            onProgress("已复用当前对话初始化结果")
            if (convId == currentId) agent = it
            return it
        }

        // Resolve once at a whole-turn boundary. Existing agents retain their
        // old clients until their turn completes, including tool continuations.
        if (configuredKey != desiredKey) {
            val settings = com.phoneai.convo.llm.AppSettings(context)
            val candidate = McpBridge(settings.mcpServers, context)
            try {
                BaseMcpSupport.connectWithWake(context, candidate)
                bridge?.let { retiredBridges.add(it) }
                bridge = candidate
                configurationWarning = null
            } catch (cancelled: CancellationException) {
                candidate.close()
                throw cancelled
            } catch (_: Exception) {
                candidate.close()
                configurationWarning = "MCP 新配置未连接成功，暂保留原有工具连接；本地配置工具仍可使用。"
                BaseEventLog.add(configurationWarning!!)
            }
            llm = LlmClient.fromSettings(context)
            maxToolIterations = settings.maxToolIterations
            configuredKey = desiredKey
        }
        val activeBridge = bridge ?: error("MCP bridge is not connected")
        val activeLlm = llm ?: error("LLM client is not connected")
        val history = if (convId == currentId) {
            items.toList()
        } else {
            ConversationStore.loadConversation(context, convId)
        }
        onProgress("正在创建对话 Agent…")
        val newAgent = Agent(context.applicationContext, convId, activeBridge, activeLlm, maxToolIterations)
        newAgent.init(onProgress)
        newAgent.rebuildHistory(history)
        session.agent = newAgent
        session.connectionKey = desiredKey
        if (convId == currentId) agent = newAgent
        return newAgent
    }

    /** Reconnects to the configured LLM before every user/tool generation. */
    suspend fun reconnectLlmForRequest(onProgress: (String) -> Unit = {}) {
        val activeLlm = llm ?: error("LLM client is not connected")
        onProgress("正在重新连接 LLM 服务…")
        BaseEventLog.add("LLM 请求前：重新建立连接并检查服务")
        try {
            activeLlm.reconnectAndCheckAvailable()
            onProgress("LLM 服务连接正常")
            BaseEventLog.add("LLM 请求前连接检查成功")
        } catch (e: Exception) {
            BaseEventLog.add("LLM 请求前连接检查失败：${e.message?.take(180) ?: e.javaClass.simpleName}")
            throw e
        }
    }

    fun finishCredentialCard(context: Context, cardId: String, message: String) {
        val index = items.indexOfFirst { it is ChatItem.Card && it.id == cardId }
        if (index >= 0) {
            val card = items[index] as ChatItem.Card
            val receipt = card.copy(html = "<section data-card-title=\"接入凭据\">${android.text.TextUtils.htmlEncode(message)}</section>")
            items[index] = receipt
            markDirty(receipt)
            saveIfConnected(context)
        }
    }

    fun disconnect() {
        sessionsByConversation.values.forEach { it.close() }
        sessionsByConversation.clear()
        generatingConvIds.clear()
        interruptedRetryIndexes.clear()
        interruptedGenerationRetryIndex = null
        agent = null
        val stale = retiredBridges.toList()
        retiredBridges.clear()
        CoroutineScope(Dispatchers.IO).launch { stale.forEach { it.close() } }
        bridge = null
        llm = null
        isGenerating = false
    }

    fun updateRuntimeSettings(maxToolIterations: Int) {
        this.maxToolIterations = maxToolIterations.coerceIn(1, 50)
        sessionsByConversation.values.mapNotNull { it.agent }
            .forEach { it.updateMaxToolIterations(this.maxToolIterations) }
    }

    fun startNew() {
        val previousId = currentId
        saveCurrentIfDirty(null)
        items.clear()
        currentId = ConversationStore.newId()
        currentTitle = defaultTitle()
        currentCreatedAt = System.currentTimeMillis()
        dirty = false
        interruptedRetryIndexes.remove(previousId)
        interruptedGenerationRetryIndex = null
        agent = null
        activeCardBatchId = null
        activeCardBatchIds.clear()
        expandedCardIds.clear()
        temporarilyHiddenCardIds.clear()
        syncGeneratingState()
    }

    fun startMemoryCompression(context: Context): String {
        check(bridge != null && llm != null) { "请先连接模型服务" }
        saveIfConnected(context)
        val id = ConversationStore.newId()
        val createdAt = System.currentTimeMillis()
        ConversationStore.saveConversation(context, id, "长期记忆整理", createdAt, emptyList())
        switchTo(context, id)
        currentCreatedAt = createdAt
        val generation = beginGeneration(id)
        launchGeneration(context, id, generation, phase = "长期记忆整理") { activeAgent, onItem ->
            activeAgent.run(
                "请在这个会话中展示并执行长期记忆整理的全过程。先 list_memories，展示整理前条目数和总字数；" +
                    "列明哪些条目可合并、哪些需要保留，并展示精简后的内容。用 update_memory 或 add_memory 保存新内容，" +
                    "收到写入成功结果后，再单独调用 delete_memory 删除已被新内容完整覆盖的冗余条目，不要提前删除。" +
                    "可以分多轮处理，逐批说明操作及结果；目标是更少条目和更少总字数，每条不超过100字符。" +
                    "保留稳定偏好、事实和约束，不新增推测，不强行挤成一条；失败时说明并修正。" +
                    "完成后再次 list_memories，展示最终记忆和实际条目数、总字数变化。" +
                    "如果无法无损精简，说明原因，保留原记忆。",
                onItem,
            )
        }
        return id
    }

    /** Call before sending an LLM request. Returns this conversation's generation. */
    fun beginGeneration(convId: String = currentId): Int {
        val session = sessionFor(convId)
        clearInterruptedGenerationRetry(convId)
        val nextGeneration = session.generationCounter + 1
        session.generationCounter = nextGeneration
        session.reservedGenerations.add(nextGeneration)
        if (!generatingConvIds.contains(convId)) {
            generatingConvIds.add(convId)
        }
        syncGeneratingState()
        return nextGeneration
    }

    fun isRequestActive(convId: String, reqGeneration: Int): Boolean =
        sessionsByConversation[convId]?.let {
            it.activeGeneration == reqGeneration || reqGeneration in it.reservedGenerations
        } == true

    fun endGeneration(convId: String, reqGeneration: Int? = null) {
        val session = sessionsByConversation[convId]
        if (session != null) {
            if (reqGeneration != null) {
                session.reservedGenerations.remove(reqGeneration)
                if (session.activeGeneration == reqGeneration) session.activeGeneration = null
                session.jobsByGeneration.remove(reqGeneration)
            } else {
                session.reservedGenerations.clear()
                session.activeGeneration = null
                session.jobsByGeneration.clear()
            }
            updateGeneratingMembership(convId, session)
        }
        syncGeneratingState()
    }

    fun stopGeneration(convId: String = currentId) {
        val session = sessionFor(convId)
        val generation = session.activeGeneration
            ?: session.reservedGenerations.maxOrNull()
            ?: session.jobsByGeneration.keys.maxOrNull()
        if (generation != null) {
            BaseEventLog.add("生成停止：conversation=${convId.take(12)} generation=$generation；正在取消 LLM 请求或工具调用")
            session.interruptedGeneration = generation
            val retryIndex = session.retryIndexByGeneration[generation]
                ?: if (convId == currentId) {
                    items.indexOfLast { it is ChatItem.User }
                        .takeIf { it >= 0 }
                        ?.plus(1)
                } else {
                    null
                }
            if (retryIndex != null) {
                interruptedRetryIndexes[convId] = retryIndex
                if (convId == currentId) interruptedGenerationRetryIndex = retryIndex
            }
            val jobs = session.jobsByGeneration.values.toList()
            session.agent?.abortInFlight()
            // A visible stop applies to the whole pending chain for this
            // conversation. Invalidate routing and UI state synchronously;
            // cancelled network/MCP work cannot append late results afterward.
            session.activeGeneration = null
            session.reservedGenerations.clear()
            session.jobsByGeneration.clear()
            jobs.forEach { it.cancel() }
        }
        updateGeneratingMembership(convId, session)
        syncGeneratingState()
    }

    fun cancelGeneration(convId: String, generation: Int) {
        val session = sessionsByConversation[convId] ?: return
        if (session.activeGeneration == generation) {
            session.agent?.abortInFlight()
        }
        session.jobsByGeneration[generation]?.cancel()
        session.reservedGenerations.remove(generation)
        updateGeneratingMembership(convId, session)
        syncGeneratingState()
    }

    private fun defaultTitle(): String {
        val now = java.time.LocalDateTime.now()
        return "${now.format(java.time.format.DateTimeFormatter.ofPattern("HH:mm"))} ${now.format(java.time.format.DateTimeFormatter.ofPattern("MM-dd"))}"
    }

    fun switchTo(context: Context, convId: String) {
        saveCurrentIfDirty(context)
        items.clear()
        val loaded = ConversationStore.loadConversation(context, convId)
        items.addAll(loaded)
        temporarilyHiddenCardIds.clear()
        restoreCardDisplayState(context, convId, loaded)
        currentId = convId
        interruptedGenerationRetryIndex = interruptedRetryIndexes[convId]
        agent = sessionsByConversation[convId]?.agent
        currentTitle = ConversationStore.listConversations(context)
            .find { it.id == convId }?.title ?: defaultTitle()
        dirty = false
        syncGeneratingState()
    }

    fun removeVisibleItemAt(context: Context, index: Int) {
        if (index !in items.indices) return
        val removed = items[index]
        AgentTaskManager.deleteForItems(context, listOf(removed))
        items.removeAt(index)
        if (removed is ChatItem.Tool && removed.name in CARD_TOOL_NAMES && removed.toolCallId != null) {
            items.removeAll { it is ChatItem.Card && it.sourceToolCallId == removed.toolCallId }
        }
        reconcileCardDisplayState()
        dirty = true
        sessionsByConversation[currentId]?.agent?.rebuildHistory(items.toList())
        saveIfConnected(context)
    }

    fun dismissVisibleCard(context: Context, card: ChatItem.Card) {
        if (!temporarilyHiddenCardIds.contains(card.id)) temporarilyHiddenCardIds.add(card.id)
        dirty = true
        saveIfConnected(context)
    }

    /** Deletes only the attachment resource. Conversation messages and their
     * ordering timestamp remain unchanged; future reads return not found. */
    suspend fun deleteAttachment(context: Context, globalAttachmentId: String): Long? {
        val parts = globalAttachmentId.split(":", limit = 2)
        if (parts.size != 2) return null
        return withContext(Dispatchers.IO) {
            ConversationStore.deleteAttachment(context, globalAttachmentId, currentId)
        }
    }

    private fun hideAllVisibleCards() {
        val visibleIds = items.filterIsInstance<ChatItem.Card>()
            .filter {
                (it.placement == "inline" ||
                    activeCardBatchIds[it.placement] == it.batchId ||
                    (activeCardBatchIds.isEmpty() && it.batchId == activeCardBatchId)) &&
                    !it.deleted &&
                    it.id !in temporarilyHiddenCardIds
            }
            .mapTo(mutableSetOf()) { it.id }
        if (visibleIds.isEmpty()) return
        temporarilyHiddenCardIds.addAll(visibleIds)
        dirty = true
    }

    fun deleteVisibleCard(context: Context, card: ChatItem.Card) {
        updateCard(card.id) { it.copy(deleted = true) }
        temporarilyHiddenCardIds.remove(card.id)
        expandedCardIds.remove(card.id)
        reconcileCardDisplayState()
        dirty = true
        saveIfConnected(context)
    }

    fun showCardBatch(context: Context, selectedCard: ChatItem.Card) {
        updateCard(selectedCard.id) { it.copy(deleted = false) }
        val restored = cardById(selectedCard.id) ?: return
        val batchCards = items.filterIsInstance<ChatItem.Card>()
            .filter {
                it.placement == restored.placement &&
                    it.batchId == restored.batchId &&
                    !it.deleted
            }
        if (restored.placement != "inline") {
            activeCardBatchIds[restored.placement] = restored.batchId
            // Fixed placements show only their latest selected batch. Inline
            // batches are additive and remain at their original stream anchor.
            temporarilyHiddenCardIds.addAll(
                items.filterIsInstance<ChatItem.Card>()
                    .filter { it.placement == restored.placement && it.batchId != restored.batchId && !it.deleted }
                    .map { it.id },
            )
        }
        activeCardBatchId = restored.batchId
        val batchIds = batchCards.mapTo(mutableSetOf()) { it.id }
        temporarilyHiddenCardIds.removeAll(batchIds)
        expandedCardIds.removeAll(batchIds)
        expandedCardIds.add(selectedCard.id)
        dirty = true
        saveIfConnected(context)
    }

    fun expandCard(context: Context, cardId: String) {
        val card = cardById(cardId) ?: return
        if (card.deleted ||
            (activeCardBatchIds[card.placement] ?: activeCardBatchId) != card.batchId
        ) return
        // Only one card is expanded inside a batch. Different inline batches
        // and different placements keep their own expanded card concurrently.
        val batchIds = items.filterIsInstance<ChatItem.Card>()
            .filter { it.placement == card.placement && it.batchId == card.batchId }
            .mapTo(mutableSetOf()) { it.id }
        expandedCardIds.removeAll(batchIds)
        expandedCardIds.add(cardId)
        dirty = true
        saveIfConnected(context)
    }

    fun collapseCard(context: Context, cardId: String) {
        if (expandedCardIds.remove(cardId)) {
            dirty = true
            saveIfConnected(context)
        }
    }

    fun collapseAllCards(context: Context) {
        if (activeCardBatchId == null && activeCardBatchIds.isEmpty()) return
        expandedCardIds.clear()
        dirty = true
        saveIfConnected(context)
    }

    fun cardForTool(toolCallId: String?): ChatItem.Card? =
        toolCallId?.let { id -> items.filterIsInstance<ChatItem.Card>().lastOrNull { it.sourceToolCallId == id } }

    fun activeCards(placement: String): List<ChatItem.Card> = items
        .filterIsInstance<ChatItem.Card>()
        .filter {
            (placement == "inline" ||
                activeCardBatchIds[placement] == it.batchId ||
                (activeCardBatchIds.isEmpty() && it.batchId == activeCardBatchId)) &&
                it.placement == placement &&
                !it.deleted &&
                it.id !in temporarilyHiddenCardIds
        }

    fun truncateVisibleConversationBefore(context: Context, index: Int): Boolean {
        if (index !in 0..items.size) return false
        AgentTaskManager.deleteForItems(context, items.drop(index))
        while (items.size > index) {
            items.removeAt(items.lastIndex)
        }
        reconcileCardDisplayState()
        dirty = true
        sessionsByConversation[currentId]?.agent?.rebuildHistory(items.toList())
        saveIfConnected(context)
        return true
    }

    fun clearInterruptedGenerationRetry(convId: String = currentId) {
        interruptedRetryIndexes.remove(convId)
        sessionsByConversation[convId]?.interruptedGeneration = null
        if (convId == currentId) interruptedGenerationRetryIndex = null
    }

    fun rebuildVisibleAgentHistory() {
        sessionsByConversation[currentId]?.agent?.rebuildHistory(items.toList())
    }

    fun branchVisibleConversationAt(context: Context, index: Int): String? {
        if (index !in items.indices) return null
        saveCurrentIfDirty(context)
        val sourceId = currentId
        val branchItems = items.take(index + 1)
        val branchId = ConversationStore.newId()
        val branchTitle = "${currentTitle.take(32)} 分支"
        val branchCreatedAt = System.currentTimeMillis()
        ConversationStore.saveConversationBranch(
            context = context,
            sourceConvId = sourceId,
            newConvId = branchId,
            title = branchTitle,
            createdAt = branchCreatedAt,
            items = branchItems,
        )
        items.clear()
        items.addAll(branchItems)
        currentId = branchId
        currentTitle = branchTitle
        currentCreatedAt = branchCreatedAt
        dirty = true
        agent = null
        temporarilyHiddenCardIds.clear()
        val latestCard = branchItems.filterIsInstance<ChatItem.Card>().lastOrNull { !it.deleted }
        activeCardBatchId = latestCard?.batchId
        activeCardBatchIds.clear()
        branchItems.filterIsInstance<ChatItem.Card>()
            .filter { !it.deleted }
            .groupBy { it.placement }
            .forEach { (placement, cards) -> activeCardBatchIds[placement] = cards.last().batchId }
        expandedCardIds.clear()
        branchItems.filterIsInstance<ChatItem.Card>()
            .filter { !it.deleted }
            .groupBy { it.placement }
            .forEach { (placement, cards) ->
                val visibleBatchIds = if (placement == "inline") {
                    cards.map { it.batchId }.toSet()
                } else {
                    setOf(cards.last().batchId)
                }
                cards.filter { it.batchId in visibleBatchIds }
                    .groupBy { it.batchId }
                    .values
                    .mapNotNull { it.lastOrNull()?.id }
                    .forEach { expandedCardIds.add(it) }
            }
        saveIfConnected(context)
        syncGeneratingState()
        return branchId
    }

    fun saveIfConnected(context: Context) {
        if (!dirty) return
        ConversationStore.saveConversation(
            context = context,
            convId = currentId,
            title = currentTitle,
            createdAt = currentCreatedAt,
            items = items.toList(),
            cardDisplayState = ConversationStore.CardDisplayState(
                activeBatchId = activeCardBatchId,
                activeBatchIds = activeCardBatchIds.toMap(),
                expandedCardIds = expandedCardIds.toSet(),
                wasSaved = true,
                hiddenCardIds = temporarilyHiddenCardIds.toSet(),
            ),
        )
        dirty = false
    }

    fun markDirty(item: ChatItem) {
        dirty = true
        if (currentTitle.contains(":") && currentTitle.length < 20 && item is ChatItem.User) {
            currentTitle = item.text.take(40)
        }
    }

    private fun saveCurrentIfDirty(context: Context?) {
        if (!dirty) return
        context?.let { saveIfConnected(it) }
    }

    fun routeItem(item: ChatItem, reqGeneration: Int, convId: String, context: Context? = null) {
        if (!isRequestActive(convId, reqGeneration)) {
            return
        }

        val session = sessionsByConversation[convId]
        if (item is ChatItem.User && session != null) {
            val retryIndex = if (convId == currentId) items.size + 1 else null
            if (retryIndex != null) {
                session.retryIndexByGeneration[reqGeneration] = retryIndex
                if (session.interruptedGeneration == reqGeneration) {
                    interruptedRetryIndexes[convId] = retryIndex
                    interruptedGenerationRetryIndex = retryIndex
                }
            }
        }

        if (convId != currentId) {
            if (item is ChatItem.ShortTermMemory) return
            context?.let {
                if (item is ChatItem.Tool && item.name == "hide_all_cards") {
                    ConversationStore.hideAllVisibleCards(it, convId)
                }
                ConversationStore.appendMessages(it, convId, listOf(item))
            }
            return
        }

        if (item is ChatItem.Tool && item.name == "hide_all_cards") {
            hideAllVisibleCards()
        }
        if (item is ChatItem.User || item is ChatItem.ShortTermMemory) {
            items.removeAll { it is ChatItem.ShortTermMemory }
        }
        items.add(item)
        if (item is ChatItem.Card) {
            activeCardBatchIds[item.placement] = item.batchId
            activeCardBatchId = item.batchId
            if (!item.deleted) {
                expandedCardIds.removeAll(
                    items.filterIsInstance<ChatItem.Card>()
                        .filter { it.placement == item.placement && it.batchId == item.batchId }
                        .map { it.id },
                )
                expandedCardIds.add(item.id)
            }
        }
        if (item !is ChatItem.ShortTermMemory) markDirty(item)
    }

    fun appendExternalItem(context: Context, convId: String, item: ChatItem) {
        if (convId == currentId) {
            items.add(item)
            if (item is ChatItem.Card) {
                activeCardBatchIds[item.placement] = item.batchId
                activeCardBatchId = item.batchId
                if (!item.deleted) {
                    expandedCardIds.removeAll(
                        items.filterIsInstance<ChatItem.Card>()
                            .filter { it.placement == item.placement && it.batchId == item.batchId }
                            .map { it.id },
                    )
                    expandedCardIds.add(item.id)
                }
            }
            markDirty(item)
            saveIfConnected(context)
        } else {
            ConversationStore.appendMessages(context, convId, listOf(item))
        }
        sessionsByConversation[convId]?.agent?.let { activeAgent ->
            val history = if (convId == currentId) {
                items.toList()
            } else {
                ConversationStore.loadConversation(context, convId)
            }
            activeAgent.rebuildHistory(history)
        }
    }

    fun launchGeneration(
        context: Context,
        convId: String,
        reqGeneration: Int,
        phase: String = "请求",
        onProgress: (String) -> Unit = {},
        block: suspend (Agent, (ChatItem) -> Unit) -> Unit,
    ): Job {
        val appContext = context.applicationContext
        val session = sessionFor(convId)
        session.retryIndexByGeneration.remove(reqGeneration)
        session.interruptedGeneration = null
        val job = session.scope.launch {
            ConversationTurnDispatcher.runTurn(convId) {
                if (reqGeneration !in session.reservedGenerations) return@runTurn
                session.reservedGenerations.remove(reqGeneration)
                session.activeGeneration = reqGeneration
                updateGeneratingMembership(convId, session)
                syncGeneratingState()
                val guarded: (ChatItem) -> Unit = { item ->
                    routeItem(item, reqGeneration, convId, appContext)
                    if (convId == currentId) {
                        saveIfConnected(appContext)
                    }
                }

                try {
                    val activeAgent = ensureAgent(appContext, convId)
                    if (session.activeGeneration != reqGeneration) return@runTurn
                    block(activeAgent, guarded)
                    if (convId == currentId) {
                        saveIfConnected(appContext)
                    }
                    com.phoneai.convo.accumulation.DailyDistillScheduler.checkSoon(appContext)
                } catch (cancelled: CancellationException) {
                    Log.i(TAG, "generation cancelled conv=$convId gen=$reqGeneration phase=$phase")
                    BaseEventLog.add("生成已取消：conversation=${convId.take(12)} generation=$reqGeneration phase=$phase")
                    throw cancelled
                } catch (e: Exception) {
                    Log.e(TAG, "generation failed conv=$convId gen=$reqGeneration phase=$phase: ${e.message}", e)
                    val err = ChatItem.Err(BaseMcpSupport.explainError(e, phase), nowTs())
                    routeItem(err, reqGeneration, convId, appContext)
                    if (convId == currentId) {
                        saveIfConnected(appContext)
                    }
                } finally {
                    if (session.activeGeneration == reqGeneration) {
                        session.activeGeneration = null
                    }
                }
            }
        }
        session.jobsByGeneration[reqGeneration] = job
        job.invokeOnCompletion {
            session.jobsByGeneration.remove(reqGeneration)
            session.reservedGenerations.remove(reqGeneration)
            session.retryIndexByGeneration.remove(reqGeneration)
            if (session.interruptedGeneration == reqGeneration) session.interruptedGeneration = null
            if (session.activeGeneration == reqGeneration) session.activeGeneration = null
            updateGeneratingMembership(convId, session)
            syncGeneratingState()
        }
        return job
    }

    fun removeConversationSession(convId: String) {
        sessionsByConversation.remove(convId)?.close()
        generatingConvIds.remove(convId)
        ConversationTurnDispatcher.forgetConversation(convId)
        syncGeneratingState()
    }

    fun clear() {
        items.clear()
        disconnect()
        currentId = ConversationStore.newId()
        currentTitle = defaultTitle()
        currentCreatedAt = System.currentTimeMillis()
        dirty = false
        activeCardBatchId = null
        activeCardBatchIds.clear()
        expandedCardIds.clear()
        temporarilyHiddenCardIds.clear()
    }

    private fun restoreCardDisplayState(context: Context, convId: String, loaded: List<ChatItem>) {
        activeCardBatchId = null
        activeCardBatchIds.clear()
        expandedCardIds.clear()
        val saved = ConversationStore.loadCardDisplayState(context, convId)
        val cards = loaded.filterIsInstance<ChatItem.Card>()
        val savedBatchExists = saved.activeBatchId != null && cards.any {
            it.batchId == saved.activeBatchId && !it.deleted
        }
        if (saved.wasSaved) {
            temporarilyHiddenCardIds.addAll(saved.hiddenCardIds.filter { hiddenId ->
                cards.any { it.id == hiddenId }
            })
            activeCardBatchId = saved.activeBatchId.takeIf { savedBatchExists }
            activeCardBatchIds.putAll(
                saved.activeBatchIds.filter { (placement, batchId) ->
                    cards.any { it.placement == placement && it.batchId == batchId && !it.deleted }
                },
            )
            if (activeCardBatchId == null) activeCardBatchId = activeCardBatchIds.values.lastOrNull()
            if (activeCardBatchIds.isEmpty() && savedBatchExists) {
                cards.filter { it.batchId == saved.activeBatchId && !it.deleted }
                    .map { it.placement }
                    .distinct()
                    .forEach { placement -> activeCardBatchIds[placement] = saved.activeBatchId!! }
            }
            cards.filter { card ->
                card.id in saved.expandedCardIds &&
                    !card.deleted &&
                    (card.placement == "inline" ||
                        activeCardBatchIds[card.placement] == card.batchId ||
                        (activeCardBatchIds.isEmpty() && card.batchId == activeCardBatchId))
            }
                .groupBy { it.placement to it.batchId }
                .values
                .mapNotNull { it.lastOrNull()?.id }
                .forEach { expandedCardIds.add(it) }
        } else {
            val latest = cards.lastOrNull { !it.deleted }
            activeCardBatchId = latest?.batchId
            cards.filter { !it.deleted }
                .groupBy { it.placement }
                .forEach { (placement, placementCards) ->
                    val batchId = placementCards.last().batchId
                    activeCardBatchIds[placement] = batchId
                    expandedCardIds.add(
                        placementCards.last { it.batchId == batchId }.id,
                    )
                }
        }
    }

    private fun cardById(cardId: String): ChatItem.Card? =
        items.filterIsInstance<ChatItem.Card>().firstOrNull { it.id == cardId }

    private fun updateCard(cardId: String, transform: (ChatItem.Card) -> ChatItem.Card) {
        val index = items.indexOfFirst { it is ChatItem.Card && it.id == cardId }
        if (index >= 0) items[index] = transform(items[index] as ChatItem.Card)
    }

    private fun reconcileCardDisplayState() {
        val cards = items.filterIsInstance<ChatItem.Card>()
        val validPlacements = activeCardBatchIds.filter { (placement, batchId) ->
            cards.any { it.placement == placement && it.batchId == batchId && !it.deleted }
        }
        activeCardBatchIds.clear()
        activeCardBatchIds.putAll(validPlacements)
        activeCardBatchId = activeCardBatchIds.values.lastOrNull()
            ?: cards.lastOrNull { !it.deleted }?.batchId
        val knownIds = cards.mapTo(mutableSetOf()) { it.id }
        expandedCardIds.removeAll { it !in knownIds }
        temporarilyHiddenCardIds.removeAll { it !in knownIds }
    }

    private fun syncGeneratingState() {
        isGenerating = isGenerating(currentId)
    }

    private fun updateGeneratingMembership(convId: String, session: ConversationSession) {
        val active = session.activeGeneration != null ||
            session.reservedGenerations.isNotEmpty() ||
            session.jobsByGeneration.isNotEmpty()
        if (active && !generatingConvIds.contains(convId)) {
            generatingConvIds.add(convId)
        } else if (!active) {
            generatingConvIds.remove(convId)
        }
    }

    fun isTerminalGenerationItem(item: ChatItem): Boolean =
        item is ChatItem.Err || (item is ChatItem.Assistant && item.isComplete)

    private fun nowTs(): String = LocalDateTime.now().format(tsFmt)

    private val CARD_TOOL_NAMES = setOf("show_card", "show_template_card")
}
