package com.phoneai.convo.assist

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.service.voice.VoiceInteractionSession
import android.service.voice.VoiceInteractionService
import android.util.Log

class PhoneAiVoiceInteractionService : VoiceInteractionService() {
    override fun onReady() {
        super.onReady()
        activeService = this
        ScreenshotTrace.log(null, "SERVICE READY", "service=${System.identityHashCode(this)}")
        Log.i(TAG, "VoiceInteractionService ready service=${System.identityHashCode(this)}")
    }

    override fun onShutdown() {
        ScreenshotTrace.log(null, "SERVICE SHUTDOWN", "service=${System.identityHashCode(this)}")
        Log.i(TAG, "VoiceInteractionService shutdown service=${System.identityHashCode(this)}")
        if (activeService === this) activeService = null
        super.onShutdown()
    }

    companion object {
        private const val TAG = "PhoneAI-Convo"
        private var activeService: PhoneAiVoiceInteractionService? = null
        private val mainHandler = Handler(Looper.getMainLooper())

        fun isReady(): Boolean = activeService != null

        fun showFloatingSession(source: String = "launcher_shortcut", delayMillis: Long = 0L): Boolean {
            val service = activeService ?: run {
                ScreenshotTrace.log(null, "SHOW SESSION BLOCKED", "serviceReady=false source=$source delayMs=$delayMillis")
                Log.w(TAG, "showFloatingSession ignored; service not ready source=$source delay=$delayMillis")
                return false
            }
            ScreenshotTrace.log(null, "SHOW SESSION SCHEDULE", "source=$source delayMs=$delayMillis service=${System.identityHashCode(service)}")
            Log.i(TAG, "showFloatingSession schedule source=$source delay=$delayMillis service=${System.identityHashCode(service)}")
            val show = Runnable {
                try {
                    FloatingBallController.onSessionShowRequested(service)
                    ScreenshotTrace.log(null, "SHOW SESSION RUN", "source=$source flags=ASSIST|SCREENSHOT")
                    Log.i(TAG, "showSession run source=$source")
                    service.showSession(
                        Bundle().apply { putString("source", source) },
                        VoiceInteractionSession.SHOW_WITH_ASSIST or
                            VoiceInteractionSession.SHOW_WITH_SCREENSHOT,
                    )
                    ScreenshotTrace.log(null, "SHOW SESSION REQUESTED", "source=$source")
                    Log.i(TAG, "showSession requested source=$source")
                } catch (e: Exception) {
                    ScreenshotTrace.failure(null, "SHOW SESSION", e)
                    Log.w(TAG, "show floating session failed source=$source: ${e.message}", e)
                }
            }
            return try {
                if (delayMillis > 0L) {
                    mainHandler.postDelayed(show, delayMillis)
                } else {
                    show.run()
                    true
                }
            } catch (e: Exception) {
                ScreenshotTrace.failure(null, "SHOW SESSION SCHEDULE", e)
                Log.w(TAG, "schedule floating session failed source=$source: ${e.message}", e)
                false
            }
        }
    }
}
