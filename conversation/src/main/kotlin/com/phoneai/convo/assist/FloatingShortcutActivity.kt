package com.phoneai.convo.assist

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import android.widget.Toast

class FloatingShortcutActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Log.i(TAG, "onCreate taskId=$taskId isTaskRoot=$isTaskRoot referrer=$referrer intent=${intent.toShortcutLog()}")
        if (PhoneAiVoiceInteractionService.isReady()) {
            val restoreScheduled = ForegroundAppTracker.restorePreviousAppThenShowAssist(
                context = this,
                reason = "floating-shortcut",
                source = "launcher_shortcut_restore_wait",
            )
            Log.i(
                TAG,
                "assistant service ready; restoreScheduled=$restoreScheduled",
            )
            if (!restoreScheduled) {
                PhoneAiVoiceInteractionService.showFloatingSession(
                    source = "launcher_shortcut_after_return",
                    delayMillis = FALLBACK_SHOW_DELAY_MS,
                )
            }
            finishAndRemoveTask()
            overridePendingTransition(0, 0)
            return
        }
        Log.w(TAG, "assistant service not ready; opening voice settings")
        Toast.makeText(
            this,
            "请先把 Epi AI Assistant 设为默认数字助理，然后再使用悬浮窗快捷方式",
            Toast.LENGTH_LONG,
        ).show()
        try {
            startActivity(Intent(Settings.ACTION_VOICE_INPUT_SETTINGS))
        } catch (_: Exception) {
            startActivity(Intent(Settings.ACTION_SETTINGS))
        }
        finish()
        overridePendingTransition(0, 0)
    }

    override fun onStart() {
        super.onStart()
        Log.i(TAG, "onStart taskId=$taskId")
    }

    override fun onResume() {
        super.onResume()
        Log.i(TAG, "onResume taskId=$taskId")
    }

    override fun onPause() {
        Log.i(TAG, "onPause taskId=$taskId")
        super.onPause()
    }

    override fun onStop() {
        Log.i(TAG, "onStop taskId=$taskId")
        super.onStop()
    }

    override fun onDestroy() {
        Log.i(TAG, "onDestroy taskId=$taskId finishing=$isFinishing changingConfigurations=$isChangingConfigurations")
        super.onDestroy()
    }

    private fun Intent?.toShortcutLog(): String {
        if (this == null) return "null"
        return "action=$action component=$component package=${getPackage()} flags=0x${flags.toString(16)} " +
            "categories=$categories data=$data"
    }

    companion object {
        private const val TAG = "PhoneAI-Shortcut"
        private const val FALLBACK_SHOW_DELAY_MS = 450L
    }
}
