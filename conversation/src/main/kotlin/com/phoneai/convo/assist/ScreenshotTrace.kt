package com.phoneai.convo.assist

import android.util.Log
import com.phoneai.base.BaseEventLog
import java.util.concurrent.atomic.AtomicLong

/** Diagnostics surfaced in Settings > 日志 for the floating screenshot flow. */
object ScreenshotTrace {
    private const val TAG = "PhoneAI-Screenshot"
    private val sequence = AtomicLong(0)

    fun newSession(): String =
        "session_${System.currentTimeMillis()}_${sequence.incrementAndGet()}".also {
            log(it, "SESSION CREATED")
        }

    fun begin(target: String, sessionId: String): String =
        "capture_${System.currentTimeMillis()}_${sequence.incrementAndGet()}".also {
            log(it, "BEGIN", "target=$target owner=$sessionId")
        }

    fun log(traceId: String?, step: String, detail: String = "") {
        val id = traceId ?: "no-trace"
        val suffix = detail.takeIf { it.isNotBlank() }?.let { " | $it" }.orEmpty()
        val message = "[SCREENSHOT][$id] $step$suffix"
        BaseEventLog.add(message)
        Log.i(TAG, message)
    }

    fun failure(traceId: String?, step: String, error: Throwable) {
        val causes = generateSequence(error) { it.cause }
            .take(4)
            .joinToString(" <- ") { "${it::class.java.simpleName}: ${it.message ?: "(no message)"}" }
        log(traceId, "$step FAILED", causes)
        Log.e(TAG, "[$traceId] $step failed", error)
    }
}
