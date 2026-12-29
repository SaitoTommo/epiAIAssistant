package com.phoneai.convo.scheduler

import android.content.Context
import com.phoneai.convo.agent.ChatItem
import com.phoneai.convo.store.ConversationStore
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.time.ZoneId
import java.util.UUID

data class NewAgentTaskSpec(
    val conversationId: String,
    val messageToSelf: String,
    val creator: AgentTaskCreator,
    val at: String? = null,
    val afterSeconds: Long? = null,
    val timezone: String = ZoneId.systemDefault().id,
    val recurrence: RecurrenceRule = RecurrenceRule(timezone = ZoneId.systemDefault().id),
    val misfirePolicy: MisfirePolicy = MisfirePolicy.RUN_ONCE,
    val invalidDatePolicy: InvalidDatePolicy = InvalidDatePolicy.LAST_DAY,
    val overlapPolicy: OverlapPolicy = OverlapPolicy.SKIP,
    val sourceTurnId: String? = null,
    val sourceMessageId: String? = null,
    val sourceToolCallId: String? = null,
)

object AgentTaskManager {
    fun create(context: Context, spec: NewAgentTaskSpec): AgentTask {
        require(spec.conversationId.isNotBlank()) { "conversation_id is required" }
        require(spec.messageToSelf.isNotBlank()) { "message_to_self is required" }
        require(ConversationStore.exists(context, spec.conversationId)) {
            "所属会话不存在或尚未保存"
        }
        val now = System.currentTimeMillis()
        val first = RecurrenceCalculator.parseFirstRun(
            at = spec.at,
            afterSeconds = spec.afterSeconds,
            timezone = spec.timezone,
            nowMillis = now,
        )
        require(first > now) { "首次执行时间必须晚于当前时间" }
        validateRule(spec.recurrence)
        val task = AgentTask(
            id = UUID.randomUUID().toString(),
            conversationId = spec.conversationId,
            messageToSelf = spec.messageToSelf.trim(),
            creator = spec.creator,
            sourceTurnId = spec.sourceTurnId,
            sourceMessageId = spec.sourceMessageId,
            sourceToolCallId = spec.sourceToolCallId,
            createdAtMillis = now,
            toolReceivedAtMillis = now,
            firstScheduledAtMillis = first,
            nextRunAtMillis = first,
            recurrence = spec.recurrence.copy(timezone = spec.timezone),
            misfirePolicy = spec.misfirePolicy,
            invalidDatePolicy = spec.invalidDatePolicy,
            overlapPolicy = spec.overlapPolicy,
        )
        AgentTaskStore.put(context, task)
        try {
            AgentTaskScheduler.schedule(context, task)
        } catch (e: Exception) {
            AgentTaskStore.remove(context, task.id)
            throw e
        }
        return task
    }

    fun createFromTool(context: Context, args: JsonObject): AgentTask {
        val timezone = args.string("timezone")
            ?: args.string("_timezone")
            ?: ZoneId.systemDefault().id
        val recurrence = recurrenceFromArgs(args, timezone)
        return create(
            context,
            NewAgentTaskSpec(
                conversationId = args.requiredString("_conversation_id"),
                messageToSelf = args.requiredString("message_to_self"),
                creator = AgentTaskCreator.AGENT,
                at = args.string("at"),
                afterSeconds = args.long("after_seconds"),
                timezone = timezone,
                recurrence = recurrence,
                misfirePolicy = args.enumValue("misfire_policy", MisfirePolicy.RUN_ONCE),
                invalidDatePolicy = args.enumValue("invalid_date_policy", InvalidDatePolicy.LAST_DAY),
                overlapPolicy = args.enumValue("overlap_policy", OverlapPolicy.SKIP),
                sourceTurnId = args.string("_source_turn_id"),
                sourceMessageId = args.string("_source_message_id"),
                sourceToolCallId = args.string("_source_tool_call_id"),
            ),
        )
    }

    fun list(context: Context, conversationId: String? = null): List<AgentTask> =
        AgentTaskStore.list(context)
            .asSequence()
            .filter { conversationId == null || it.conversationId == conversationId }
            .sortedWith(
                compareBy<AgentTask> {
                    when (it.status) {
                        AgentTaskStatus.SCHEDULED, AgentTaskStatus.RUNNING -> 0
                        AgentTaskStatus.PAUSED -> 1
                        else -> 2
                    }
                }.thenBy { it.nextRunAtMillis },
            )
            .toList()

    fun listPage(
        context: Context,
        page: Int,
        pageSize: Int = 20,
        conversationId: String? = null,
        status: AgentTaskStatus? = null,
        query: String = "",
    ): AgentTaskPage {
        val filtered = list(context, conversationId).filter {
            (status == null || it.status == status) &&
                (query.isBlank() || it.messageToSelf.contains(query, ignoreCase = true))
        }
        val safeSize = pageSize.coerceIn(1, 100)
        val safePage = page.coerceAtLeast(0)
        return AgentTaskPage(
            items = filtered.drop(safePage * safeSize).take(safeSize),
            page = safePage,
            pageSize = safeSize,
            total = filtered.size,
        )
    }

    fun update(context: Context, updated: AgentTask): AgentTask {
        val current = AgentTaskStore.get(context, updated.id) ?: error("任务不存在")
        require(current.conversationId == updated.conversationId) { "不能修改任务所属会话" }
        validateRule(updated.recurrence)
        AgentTaskScheduler.cancel(context, current.id)
        val normalized = updated.copy(
            status = if (updated.status == AgentTaskStatus.PAUSED) {
                AgentTaskStatus.PAUSED
            } else {
                AgentTaskStatus.SCHEDULED
            },
            lastError = null,
        )
        AgentTaskStore.put(context, normalized)
        if (normalized.status == AgentTaskStatus.SCHEDULED) {
            try {
                AgentTaskScheduler.schedule(context, normalized)
            } catch (e: Exception) {
                AgentTaskStore.put(context, current)
                runCatching {
                    if (current.status == AgentTaskStatus.SCHEDULED) {
                        AgentTaskScheduler.schedule(context, current)
                    }
                }
                throw e
            }
        }
        return normalized
    }

    fun updateFromTool(context: Context, args: JsonObject): AgentTask {
        val id = args.requiredString("task_id")
        val conversationId = args.requiredString("_conversation_id")
        val current = AgentTaskStore.get(context, id) ?: error("任务不存在")
        require(current.conversationId == conversationId) { "只能修改当前会话创建的任务" }
        val timezone = args.string("timezone") ?: current.recurrence.timezone
        val hasNewTime = args.string("at") != null || args.long("after_seconds") != null
        val nextRun = if (hasNewTime) {
            RecurrenceCalculator.parseFirstRun(
                args.string("at"),
                args.long("after_seconds"),
                timezone,
            )
        } else {
            current.nextRunAtMillis
        }
        val recurrenceKeys = setOf(
            "frequency",
            "interval",
            "interval_seconds",
            "by_weekday",
            "by_month_day",
            "by_month",
            "weekday_ordinal",
            "local_time",
            "count",
            "until",
        )
        val recurrence = if (args.keys.any { it in recurrenceKeys }) {
            recurrenceFromArgs(args, timezone)
        } else {
            current.recurrence.copy(timezone = timezone)
        }
        return update(
            context,
            current.copy(
                messageToSelf = args.string("message_to_self")?.trim()
                    ?.takeIf { it.isNotBlank() }
                    ?: current.messageToSelf,
                firstScheduledAtMillis = if (hasNewTime) nextRun else current.firstScheduledAtMillis,
                nextRunAtMillis = nextRun,
                recurrence = recurrence,
                misfirePolicy = args.enumValue("misfire_policy", current.misfirePolicy),
                invalidDatePolicy = args.enumValue("invalid_date_policy", current.invalidDatePolicy),
                overlapPolicy = args.enumValue("overlap_policy", current.overlapPolicy),
            ),
        )
    }

    fun pause(context: Context, id: String): AgentTask {
        val current = AgentTaskStore.get(context, id) ?: error("任务不存在")
        AgentTaskScheduler.cancel(context, id)
        return AgentTaskStore.put(context, current.copy(status = AgentTaskStatus.PAUSED))
    }

    fun resume(context: Context, id: String): AgentTask {
        val current = AgentTaskStore.get(context, id) ?: error("任务不存在")
        val now = System.currentTimeMillis()
        val next = if (current.nextRunAtMillis > now) {
            current.nextRunAtMillis
        } else {
            RecurrenceCalculator.nextRun(current, now) ?: now + 1_000L
        }
        val resumed = current.copy(
            status = AgentTaskStatus.SCHEDULED,
            nextRunAtMillis = next,
            lastError = null,
        )
        AgentTaskStore.put(context, resumed)
        try {
            AgentTaskScheduler.schedule(context, resumed)
        } catch (e: Exception) {
            AgentTaskStore.put(context, current)
            throw e
        }
        return resumed
    }

    fun delete(context: Context, id: String): AgentTask? {
        AgentTaskExecutionRegistry.cancel(id)
        AgentTaskScheduler.cancel(context, id)
        return AgentTaskStore.remove(context, id)
    }

    fun previewConversationDeletion(context: Context, conversationId: String): AgentTaskDeletionImpact =
        AgentTaskDeletionImpact(list(context, conversationId))

    fun previewItemDeletion(context: Context, itemIds: Set<String>, turnIds: Set<String>, toolCallIds: Set<String>): AgentTaskDeletionImpact =
        AgentTaskDeletionImpact(
            AgentTaskStore.list(context).filter {
                it.sourceMessageId in itemIds ||
                    it.sourceTurnId in turnIds ||
                    it.sourceToolCallId in toolCallIds
            },
        )

    fun previewItemsDeletion(context: Context, items: List<ChatItem>): AgentTaskDeletionImpact {
        val anchors = anchors(items)
        val directTaskIds = items.filterIsInstance<ChatItem.ScheduledCallback>().map { it.taskId }.toSet()
        return AgentTaskDeletionImpact(
            AgentTaskStore.list(context).filter {
                it.id in directTaskIds ||
                    it.sourceMessageId in anchors.messageIds ||
                    it.sourceToolCallId in anchors.toolCallIds
            },
        )
    }

    fun deleteAllForConversation(context: Context, conversationId: String): List<AgentTask> =
        deleteMatching(context) { it.conversationId == conversationId }

    fun deleteForAnchors(
        context: Context,
        itemIds: Set<String>,
        turnIds: Set<String>,
        toolCallIds: Set<String>,
    ): List<AgentTask> = deleteMatching(context) {
        it.sourceMessageId in itemIds ||
            it.sourceTurnId in turnIds ||
            it.sourceToolCallId in toolCallIds
    }

    fun deleteForItems(context: Context, items: List<ChatItem>): List<AgentTask> {
        val anchors = anchors(items)
        val directTaskIds = items.filterIsInstance<ChatItem.ScheduledCallback>().map { it.taskId }.toSet()
        return deleteMatching(context) {
            it.id in directTaskIds ||
                it.sourceMessageId in anchors.messageIds ||
                it.sourceToolCallId in anchors.toolCallIds
        }
    }

    private fun deleteMatching(context: Context, predicate: (AgentTask) -> Boolean): List<AgentTask> {
        val removed = AgentTaskStore.removeWhere(context, predicate)
        removed.forEach {
            AgentTaskExecutionRegistry.cancel(it.id)
            AgentTaskScheduler.cancel(context, it.id)
        }
        return removed
    }

    private data class ItemAnchors(
        val messageIds: Set<String>,
        val turnIds: Set<String>,
        val toolCallIds: Set<String>,
    )

    private fun anchors(items: List<ChatItem>): ItemAnchors {
        val messageIds = mutableSetOf<String>()
        val turnIds = mutableSetOf<String>()
        val toolCallIds = mutableSetOf<String>()
        items.forEach { item ->
            when (item) {
                is ChatItem.User -> {
                    messageIds += item.messageId
                    turnIds += item.turnId
                }
                is ChatItem.Tool -> {
                    messageIds += item.messageId
                    item.turnId?.let(turnIds::add)
                    item.toolCallId?.let(toolCallIds::add)
                }
                is ChatItem.ScheduledCallback -> {
                    messageIds += item.messageId
                    turnIds += item.turnId
                }
                else -> Unit
            }
        }
        return ItemAnchors(messageIds, turnIds, toolCallIds)
    }

    fun claimForExecution(context: Context, id: String, triggeredAt: Long): AgentTask? =
        AgentTaskStore.updateIf(
            context,
            id,
            predicate = { it.status == AgentTaskStatus.SCHEDULED },
        ) {
            it.copy(
                status = AgentTaskStatus.RUNNING,
                lastScheduledForMillis = it.nextRunAtMillis,
                lastTriggeredAtMillis = triggeredAt,
                lastError = null,
            )
        }

    fun completeExecution(context: Context, running: AgentTask): AgentTask {
        val completedAt = System.currentTimeMillis()
        val incremented = running.copy(
            runCount = running.runCount + 1,
            lastCompletedAtMillis = completedAt,
        )
        val next = RecurrenceCalculator.nextRun(
            incremented.copy(
                misfirePolicy = when (incremented.overlapPolicy) {
                    OverlapPolicy.SKIP -> MisfirePolicy.SKIP
                    OverlapPolicy.QUEUE_ONE -> MisfirePolicy.RUN_ONCE
                },
            ),
            completedAt,
        )
        val updated = if (next == null) {
            incremented.copy(status = AgentTaskStatus.COMPLETED)
        } else {
            incremented.copy(
                status = AgentTaskStatus.SCHEDULED,
                nextRunAtMillis = next,
            )
        }
        AgentTaskStore.put(context, updated)
        if (updated.status == AgentTaskStatus.SCHEDULED) {
            AgentTaskScheduler.schedule(context, updated)
        }
        return updated
    }

    fun failExecution(context: Context, running: AgentTask, error: Throwable): AgentTask =
        AgentTaskStore.put(
            context,
            running.copy(
                status = AgentTaskStatus.FAILED,
                lastCompletedAtMillis = System.currentTimeMillis(),
                lastError = error.message ?: error.javaClass.simpleName,
            ),
        )

    fun rescheduleAll(context: Context): Int {
        var count = 0
        list(context).forEach { task ->
            if (!ConversationStore.exists(context, task.conversationId)) {
                delete(context, task.id)
            } else if (task.status == AgentTaskStatus.SCHEDULED || task.status == AgentTaskStatus.RUNNING) {
                val now = System.currentTimeMillis()
                var recoverable = if (task.status == AgentTaskStatus.RUNNING) {
                    task.copy(
                        status = AgentTaskStatus.SCHEDULED,
                        nextRunAtMillis = maxOf(now + 1_000L, task.nextRunAtMillis),
                        lastError = "上次执行因进程终止而恢复",
                    )
                } else {
                    task
                }
                if (recoverable.nextRunAtMillis <= now) {
                    recoverable = when {
                        recoverable.recurrence.frequency == RecurrenceFrequency.ONCE &&
                            recoverable.misfirePolicy == MisfirePolicy.SKIP -> {
                            AgentTaskStore.put(
                                context,
                                recoverable.copy(status = AgentTaskStatus.COMPLETED),
                            )
                            return@forEach
                        }
                        recoverable.recurrence.frequency == RecurrenceFrequency.ONCE ->
                            recoverable.copy(nextRunAtMillis = now + 1_000L)
                        else -> {
                            val next = RecurrenceCalculator.nextRun(
                                recoverable.copy(
                                    lastScheduledForMillis = recoverable.nextRunAtMillis,
                                ),
                                now,
                            )
                            if (next == null) {
                                AgentTaskStore.put(
                                    context,
                                    recoverable.copy(status = AgentTaskStatus.COMPLETED),
                                )
                                return@forEach
                            }
                            recoverable.copy(nextRunAtMillis = next)
                        }
                    }
                }
                AgentTaskStore.put(context, recoverable)
                runCatching { AgentTaskScheduler.schedule(context, recoverable) }
                    .onSuccess { count++ }
            }
        }
        return count
    }

    private fun validateRule(rule: RecurrenceRule) {
        ZoneId.of(rule.timezone)
        require(rule.interval > 0) { "interval must be greater than 0" }
        if (rule.frequency == RecurrenceFrequency.INTERVAL) {
            require((rule.intervalSeconds ?: 0L) >= 15L) {
                "重复间隔至少为 15 秒"
            }
        }
        require(rule.byWeekday.all { it in 1..7 }) { "by_weekday must use 1..7" }
        require(rule.byMonth.all { it in 1..12 }) { "by_month must use 1..12" }
        require(rule.byMonthDay.all { it in -31..31 && it != 0 }) {
            "by_month_day must use -31..-1 or 1..31"
        }
        require(rule.weekdayOrdinal == null || rule.weekdayOrdinal in setOf(-1, 1, 2, 3, 4, 5)) {
            "weekday_ordinal must be -1 or 1..5"
        }
        rule.localTime?.let {
            java.time.LocalTime.parse(
                it,
                java.time.format.DateTimeFormatter.ofPattern("HH:mm[:ss]"),
            )
        }
    }

    private fun recurrenceFromArgs(args: JsonObject, timezone: String): RecurrenceRule {
        val frequency = args.enumValue("frequency", RecurrenceFrequency.ONCE)
        return RecurrenceRule(
            frequency = frequency,
            interval = args.int("interval") ?: 1,
            intervalSeconds = args.long("interval_seconds"),
            byWeekday = args.intList("by_weekday"),
            byMonthDay = args.intList("by_month_day"),
            byMonth = args.intList("by_month"),
            weekdayOrdinal = args.int("weekday_ordinal"),
            localTime = args.string("local_time"),
            timezone = timezone,
            count = args.int("count"),
            untilMillis = args.string("until")?.let {
                RecurrenceCalculator.parseFirstRun(it, null, timezone, 0L)
            },
        )
    }

    private fun JsonObject.requiredString(name: String): String =
        string(name)?.takeIf { it.isNotBlank() } ?: throw IllegalArgumentException("$name is required")

    private fun JsonObject.string(name: String): String? =
        get(name)?.jsonPrimitive?.contentOrNull

    private fun JsonObject.long(name: String): Long? =
        get(name)?.jsonPrimitive?.longOrNull

    private fun JsonObject.int(name: String): Int? =
        get(name)?.jsonPrimitive?.intOrNull

    private fun JsonObject.intList(name: String): List<Int> =
        (get(name) as? JsonArray)?.mapNotNull { it.intValue() }.orEmpty()

    private fun JsonElement.intValue(): Int? {
        val primitive = jsonPrimitive
        primitive.intOrNull?.let { return it }
        return when (primitive.contentOrNull?.uppercase()) {
            "MO" -> 1
            "TU" -> 2
            "WE" -> 3
            "TH" -> 4
            "FR" -> 5
            "SA" -> 6
            "SU" -> 7
            else -> null
        }
    }

    private inline fun <reified T : Enum<T>> JsonObject.enumValue(name: String, default: T): T =
        string(name)
            ?.let { raw -> enumValues<T>().firstOrNull { it.name.equals(raw, ignoreCase = true) } }
            ?: default
}
