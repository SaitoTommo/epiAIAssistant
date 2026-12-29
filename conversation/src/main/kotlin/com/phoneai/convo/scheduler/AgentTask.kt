package com.phoneai.convo.scheduler

import kotlinx.serialization.Serializable

@Serializable
enum class AgentTaskStatus {
    SCHEDULED,
    RUNNING,
    PAUSED,
    COMPLETED,
    FAILED,
}

@Serializable
enum class AgentTaskCreator {
    AGENT,
    USER,
}

@Serializable
enum class RecurrenceFrequency {
    ONCE,
    INTERVAL,
    DAILY,
    WEEKLY,
    MONTHLY,
    YEARLY,
}

@Serializable
enum class MisfirePolicy {
    SKIP,
    RUN_ONCE,
}

@Serializable
enum class InvalidDatePolicy {
    SKIP,
    LAST_DAY,
}

@Serializable
enum class OverlapPolicy {
    SKIP,
    QUEUE_ONE,
}

@Serializable
data class RecurrenceRule(
    val frequency: RecurrenceFrequency = RecurrenceFrequency.ONCE,
    val interval: Int = 1,
    val intervalSeconds: Long? = null,
    /** ISO weekday values: Monday=1 .. Sunday=7. */
    val byWeekday: List<Int> = emptyList(),
    /** Positive values count from month start; negative values count from month end. */
    val byMonthDay: List<Int> = emptyList(),
    val byMonth: List<Int> = emptyList(),
    val weekdayOrdinal: Int? = null,
    val localTime: String? = null,
    val timezone: String,
    val count: Int? = null,
    val untilMillis: Long? = null,
)

@Serializable
data class AgentTask(
    val id: String,
    val conversationId: String,
    val messageToSelf: String,
    val creator: AgentTaskCreator,
    val sourceTurnId: String? = null,
    val sourceMessageId: String? = null,
    val sourceToolCallId: String? = null,
    val createdAtMillis: Long,
    val toolReceivedAtMillis: Long,
    val firstScheduledAtMillis: Long,
    val nextRunAtMillis: Long,
    val recurrence: RecurrenceRule,
    val misfirePolicy: MisfirePolicy = MisfirePolicy.RUN_ONCE,
    val invalidDatePolicy: InvalidDatePolicy = InvalidDatePolicy.LAST_DAY,
    val overlapPolicy: OverlapPolicy = OverlapPolicy.SKIP,
    val status: AgentTaskStatus = AgentTaskStatus.SCHEDULED,
    val runCount: Int = 0,
    val lastScheduledForMillis: Long? = null,
    val lastTriggeredAtMillis: Long? = null,
    val lastCompletedAtMillis: Long? = null,
    val lastError: String? = null,
)

data class AgentTaskPage(
    val items: List<AgentTask>,
    val page: Int,
    val pageSize: Int,
    val total: Int,
) {
    val pageCount: Int
        get() = if (total == 0) 1 else (total + pageSize - 1) / pageSize
}

data class AgentTaskDeletionImpact(
    val tasks: List<AgentTask>,
) {
    val totalCount: Int get() = tasks.size
    val runningCount: Int get() = tasks.count { it.status == AgentTaskStatus.RUNNING }
    val activeCount: Int
        get() = tasks.count {
            it.status == AgentTaskStatus.SCHEDULED ||
                it.status == AgentTaskStatus.RUNNING ||
                it.status == AgentTaskStatus.PAUSED
        }
}
