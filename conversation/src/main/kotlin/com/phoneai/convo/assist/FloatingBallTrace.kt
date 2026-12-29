package com.phoneai.convo.assist

import android.util.Log
import com.phoneai.base.BaseEventLog

/** Keeps floating-ball diagnostics visible in both Logcat and Settings > Logs. */
object FloatingBallTrace {
    private const val TAG = "PhoneAI-FloatingBall"

    fun info(message: String) {
        val line = "[FLOATING_BALL] $message"
        BaseEventLog.add(line)
        Log.i(TAG, message)
    }

    fun warn(message: String, error: Throwable? = null) {
        val detail = error?.let {
            " | ${it::class.java.simpleName}: ${it.message ?: "(no message)"}"
        }.orEmpty()
        val line = "[FLOATING_BALL] $message$detail"
        BaseEventLog.add(line)
        if (error == null) Log.w(TAG, message) else Log.w(TAG, message, error)
    }
}
