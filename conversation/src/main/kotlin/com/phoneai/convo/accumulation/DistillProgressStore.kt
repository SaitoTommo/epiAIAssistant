package com.phoneai.convo.accumulation

import android.content.Context
import com.phoneai.convo.store.ConversationStore

/** Durable per-turn acknowledgements. Old time watermarks cannot prove which
 * truncated rounds were seen, so the first v2 pass deliberately replays them. */
object DistillProgressStore {
    fun key(round: ConversationStore.TextRound) = "${round.conversationId}:${round.turnId}"
    private fun prefs(context: Context) = context.getSharedPreferences("distill_progress_v2", Context.MODE_PRIVATE)

    @Synchronized fun pending(context: Context, recent: Boolean = false): List<ConversationStore.TextRound> {
        val done = prefs(context).getStringSet(if (recent) "recent_done" else "done", emptySet()).orEmpty()
        return DistillInputBuilder.selectRounds(ConversationStore.listTextRounds(context), 0, System.currentTimeMillis())
            .filter { key(it) !in done }
    }

    @Synchronized fun acknowledge(context: Context, rounds: List<ConversationStore.TextRound>, recent: Boolean = false) {
        val p = prefs(context); val field = if (recent) "recent_done" else "done"
        val done = p.getStringSet(field, emptySet()).orEmpty().toMutableSet()
        done.addAll(rounds.map(::key))
        check(p.edit().putStringSet(field, done).commit()) { "无法保存整理进度" }
    }

    @Synchronized fun reset(context: Context) { check(prefs(context).edit().clear().commit()); DistillMutationJournal.clear(context) }
}
