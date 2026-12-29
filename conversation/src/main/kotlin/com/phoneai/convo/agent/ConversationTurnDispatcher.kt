package com.phoneai.convo.agent

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap

/**
 * The single non-preemptive turn gate for each conversation.
 *
 * Jobs for different conversations may run concurrently. Jobs for the same
 * conversation wait in arrival order and never cancel the active turn.
 */
object ConversationTurnDispatcher {
    private val locks = ConcurrentHashMap<String, Mutex>()

    suspend fun <T> runTurn(conversationId: String, block: suspend () -> T): T =
        locks.getOrPut(conversationId) { Mutex() }.withLock { block() }

    fun forgetConversation(conversationId: String) {
        locks.remove(conversationId)
    }
}
