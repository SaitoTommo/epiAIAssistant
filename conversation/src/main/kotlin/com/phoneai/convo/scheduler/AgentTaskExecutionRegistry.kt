package com.phoneai.convo.scheduler

import java.util.concurrent.ConcurrentHashMap

object AgentTaskExecutionRegistry {
    private val cancelActions = ConcurrentHashMap<String, () -> Unit>()

    fun register(taskId: String, cancel: () -> Unit) {
        cancelActions[taskId] = cancel
    }

    fun unregister(taskId: String) {
        cancelActions.remove(taskId)
    }

    fun cancel(taskId: String) {
        cancelActions.remove(taskId)?.invoke()
    }
}
