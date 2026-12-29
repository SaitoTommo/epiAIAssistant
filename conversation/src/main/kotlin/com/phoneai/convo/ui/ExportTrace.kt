package com.phoneai.convo.ui

import android.util.Log
import com.phoneai.base.BaseEventLog
import java.util.concurrent.atomic.AtomicLong

/**
 * User-visible diagnostics for card/conversation export. Every entry is also
 * sent to logcat, but BaseEventLog is the source shown in Settings > 日志.
 */
object ExportTrace {
    private const val TAG = "PhoneAI-Export"
    private val sequence = AtomicLong(0)

    fun begin(operation: String): String {
        val id = "${operation}_${System.currentTimeMillis()}_${sequence.incrementAndGet()}"
        log(id, "BEGIN")
        return id
    }

    fun log(traceId: String, step: String, detail: String = "") {
        val suffix = detail.takeIf { it.isNotBlank() }?.let { " | $it" }.orEmpty()
        val message = "[EXPORT][$traceId] $step$suffix"
        BaseEventLog.add(message)
        Log.i(TAG, message)
    }

    fun failure(traceId: String, step: String, error: Throwable) {
        val causes = generateSequence(error) { it.cause }
            .take(4)
            .joinToString(" <- ") { cause ->
                "${cause::class.java.simpleName}: ${cause.message ?: "(no message)"}"
            }
        val frames = error.stackTrace
            .take(6)
            .joinToString(" <- ") { "${it.className.substringAfterLast('.')}.${it.methodName}:${it.lineNumber}" }
        log(traceId, "$step FAILED", "$causes | frames=$frames")
        Log.e(TAG, "[$traceId] $step failed", error)
    }
}
