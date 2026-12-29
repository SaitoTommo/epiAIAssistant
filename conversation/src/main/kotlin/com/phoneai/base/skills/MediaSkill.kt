package com.phoneai.base.skills

import android.content.Context
import android.media.AudioManager
import android.os.SystemClock
import android.view.KeyEvent
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

class MediaSkill(context: Context) {
    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(AudioManager::class.java)

    fun control(action: String, volumePercent: Int?, steps: Int): JsonObject {
        val normalized = action.lowercase()
        val ok = when (normalized) {
            "previous" -> dispatchMediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS)
            "next" -> dispatchMediaKey(KeyEvent.KEYCODE_MEDIA_NEXT)
            "pause" -> dispatchMediaKey(KeyEvent.KEYCODE_MEDIA_PAUSE)
            "play", "continue" -> dispatchMediaKey(KeyEvent.KEYCODE_MEDIA_PLAY)
            "play_pause", "toggle" -> dispatchMediaKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
            "volume_up" -> adjustVolume(AudioManager.ADJUST_RAISE, steps)
            "volume_down" -> adjustVolume(AudioManager.ADJUST_LOWER, steps)
            "set_volume" -> setVolume(volumePercent)
            else -> false
        }
        return buildJsonObject {
            put("success", ok)
            put("action", normalized)
            put("stream", "music")
            put("current_volume", audioManager.getStreamVolume(AudioManager.STREAM_MUSIC))
            put("max_volume", audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC))
            put("current_percent", currentMusicVolumePercent())
            put("visible_behavior", "Android may show the media/volume overlay depending on the target app and system settings.")
            put("invisible_behavior", "Media commands are dispatched through AudioManager as hardware media key events; volume uses STREAM_MUSIC.")
        }
    }

    private fun dispatchMediaKey(keyCode: Int): Boolean {
        return runCatching {
            val now = SystemClock.uptimeMillis()
            audioManager.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0))
            audioManager.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, keyCode, 0))
        }.isSuccess
    }

    private fun adjustVolume(direction: Int, requestedSteps: Int): Boolean {
        return runCatching {
            repeat(requestedSteps.coerceIn(1, 10)) {
                audioManager.adjustStreamVolume(
                    AudioManager.STREAM_MUSIC,
                    direction,
                    AudioManager.FLAG_SHOW_UI,
                )
            }
        }.isSuccess
    }

    private fun setVolume(percent: Int?): Boolean {
        val targetPercent = percent ?: return false
        val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val target = ((targetPercent.coerceIn(0, 100) / 100.0) * max).toInt().coerceIn(0, max)
        return runCatching {
            audioManager.setStreamVolume(
                AudioManager.STREAM_MUSIC,
                target,
                AudioManager.FLAG_SHOW_UI,
            )
        }.isSuccess
    }

    private fun currentMusicVolumePercent(): Int {
        val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val current = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
        return ((current * 100.0) / max).toInt().coerceIn(0, 100)
    }
}
