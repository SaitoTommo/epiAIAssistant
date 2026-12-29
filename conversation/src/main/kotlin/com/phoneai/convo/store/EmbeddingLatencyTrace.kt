package com.phoneai.convo.store

import android.content.Context
import android.util.Log
import com.phoneai.base.BaseEventLog
import com.phoneai.convo.BuildConfig
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/** Persistent diagnostics enabled only in the side-by-side embeddingTest APK. */
object EmbeddingLatencyTrace {
    private const val TAG = "PhoneAI-EmbedTest"
    private const val PREFS = "embedding_latency_test"
    private const val KEY_ENTRIES = "entries"
    private const val MAX_ENTRIES = 120
    private const val SEPARATOR = '\u001e'
    private val timestampFormat = DateTimeFormatter.ofPattern("MM-dd HH:mm:ss")
    private val lock = Any()

    fun record(context: Context, stage: String, durationMs: Long, detail: String = "") {
        if (!BuildConfig.EMBEDDING_LATENCY_TEST) return
        val cleanDetail = detail.replace('\n', ' ').replace(SEPARATOR, ' ').trim()
        val line = "${LocalDateTime.now().format(timestampFormat)} | $stage | ${durationMs}ms" +
            cleanDetail.takeIf { it.isNotBlank() }?.let { " | $it" }.orEmpty()
        synchronized(lock) {
            val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val entries = decode(prefs.getString(KEY_ENTRIES, "").orEmpty()).toMutableList()
            entries += line
            prefs.edit().putString(KEY_ENTRIES, entries.takeLast(MAX_ENTRIES).joinToString(SEPARATOR.toString())).apply()
        }
        BaseEventLog.add("[EMBED TEST] $stage ${durationMs}ms $cleanDetail")
        Log.i(TAG, "$stage ${durationMs}ms $cleanDetail")
    }

    fun snapshot(context: Context): List<String> = synchronized(lock) {
        val raw = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_ENTRIES, "").orEmpty()
        decode(raw).asReversed()
    }

    fun clear(context: Context) {
        synchronized(lock) {
            context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().remove(KEY_ENTRIES).apply()
        }
    }

    private fun decode(raw: String): List<String> =
        raw.split(SEPARATOR).filter { it.isNotBlank() }
}
