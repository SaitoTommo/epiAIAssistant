package com.phoneai.convo.accumulation

import com.phoneai.convo.store.ConversationStore
import com.phoneai.convo.store.ConversationStore.TextRound

/** Pure selection + trimming of the distillation input so the cost per run is
 *  bounded regardless of how much the user chatted. JVM-testable, no Context. */
object DistillInputBuilder {
    const val MAX_ROUNDS = 16
    const val USER_CAP = 400
    const val ASSISTANT_CAP = 600
    const val TOTAL_CHAR_BUDGET = 9_000

    /** Rounds created after [afterCursor] and strictly before [runStart];
     *  system process conversations are never fed back into distillation. */
    fun selectRounds(rounds: List<TextRound>, afterCursor: Long, runStart: Long): List<TextRound> {
        val sorted = rounds.asSequence()
            .filter { !ConversationStore.isSystemConversation(it.conversationTitle) }
            .filter { it.createdAt > afterCursor && it.createdAt < runStart }
            .sortedBy { it.createdAt }
            .toList()
        return sorted.distinctBy { "${it.conversationId}:${it.turnId}" }
    }

    /** One compact "[title] 用户:…\n助手:…" block; long sides collapse whitespace and truncate. */
    fun trimRound(round: TextRound): String {
        val user = flatten(round.userText, USER_CAP)
        val assistant = flatten(round.assistantText, ASSISTANT_CAP)
        return "[${round.conversationTitle.take(30).ifBlank { "会话" }} | ${round.conversationId}:${round.turnId} | ${java.time.Instant.ofEpochMilli(round.createdAt)}] 用户：$user\n助手：$assistant"
    }

    /** Keeps the OLDEST unprocessed rounds while the total stays within budget and preserves chronological order; the caller acknowledges only these IDs. */
    fun buildRoundsBlock(selected: List<TextRound>, budget: Int = TOTAL_CHAR_BUDGET): Pair<String, Int> {
        val kept = ArrayList<String>()
        var used = 0
        for (round in selected.take(MAX_ROUNDS)) {
            val block = trimRound(round)
            if (kept.isNotEmpty() && used + block.length + 2 > budget) break
            kept += block
            used += block.length + 2
        }
        return kept.joinToString("\n\n") to kept.size
    }

    private fun flatten(text: String, cap: Int): String {
        val oneLine = text.replace(Regex("\\s+"), " ").trim()
        return if (oneLine.length <= cap) oneLine else oneLine.take(cap) + "…"
    }
}
