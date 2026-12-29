package com.phoneai.convo.accumulation

import android.content.Context
import kotlinx.serialization.json.*
import java.security.MessageDigest

/** Successful mutations survive partial-run retries. Stable target IDs replace
 * the prompt-local index before hashing; failed operations are never cached. */
object DistillMutationJournal {
    fun key(batch: String, name: String, args: JsonObject, targetId: String?): String {
        val normalized = args.toMutableMap()
        normalized.remove("memory_index")
        targetId?.let { normalized["target_id"] = JsonPrimitive(it) }
        fun canonical(e: JsonElement): String = when (e) {
            is JsonObject -> e.keys.sorted().joinToString(",", "{", "}") { "${JsonPrimitive(it)}:${canonical(e.getValue(it))}" }
            is JsonArray -> e.joinToString(",", "[", "]") { canonical(it) }
            else -> e.toString()
        }
        return MessageDigest.getInstance("SHA-256").digest("$batch:$name:${canonical(JsonObject(normalized))}".toByteArray())
            .joinToString("") { "%02x".format(it) }
    }
    private fun prefs(c: Context) = c.getSharedPreferences("distill_mutation_journal", Context.MODE_PRIVATE)
    fun get(c: Context, key: String): String? = prefs(c).getString(key, null)
    fun put(c: Context, key: String, result: String) { check(prefs(c).edit().putString(key, result).commit()) { "保存操作回执失败" } }
    fun clear(c: Context) { check(prefs(c).edit().clear().commit()) }
}
