package com.phoneai.convo.voice

import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.util.Locale

class TtsPlaybackController(
    context: Context,
    private val onMode: (VoiceMode) -> Unit,
    private val onComplete: () -> Unit,
) : TextToSpeech.OnInitListener {
    private val main = Handler(Looper.getMainLooper())
    private val tts = TextToSpeech(context.applicationContext, this)
    private var ready = false
    private var segments: List<String> = emptyList()
    private var index = 0
    private var rate = 1.0f
    private var paused = false

    var playbackMode by mutableStateOf(VoiceMode.Text)
        private set

    var activeText by mutableStateOf<String?>(null)
        private set

    var activeId by mutableStateOf<String?>(null)
        private set

    init {
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) = Unit
            override fun onError(utteranceId: String?) = finish()

            override fun onDone(utteranceId: String?) {
                main.post {
                    if (paused) return@post
                    index += 1
                    if (index < segments.size) speakCurrent()
                    else finish()
                }
            }
        })
    }

    override fun onInit(status: Int) {
        ready = status == TextToSpeech.SUCCESS
        Log.i(TAG, "TTS onInit: status=$status ready=$ready")
        if (ready) tts.language = Locale.getDefault()
    }

    fun speak(text: String, speechRate: Float, id: String? = null) {
        if (!ready || text.isBlank()) {
            Log.w(TAG, "TTS speak: skipped — ready=$ready textBlank=${text.isBlank()}")
            return
        }
        Log.i(TAG, "TTS speak: text='${text.take(80)}' rate=$speechRate")
        stop(clearMode = false)
        rate = speechRate.coerceIn(0.5f, 2.0f)
        segments = splitText(text)
        index = 0
        paused = false
        activeText = text
        activeId = id ?: text
        tts.setSpeechRate(rate)
        setMode(VoiceMode.Speaking)
        speakCurrent()
    }

    fun pause() {
        if (segments.isEmpty()) return
        paused = true
        tts.stop()
        setMode(VoiceMode.Paused)
    }

    fun resume() {
        if (!paused || segments.isEmpty()) return
        paused = false
        setMode(VoiceMode.Speaking)
        speakCurrent()
    }

    fun stop(clearMode: Boolean = true) {
        paused = false
        segments = emptyList()
        index = 0
        activeText = null
        activeId = null
        tts.stop()
        if (clearMode) setMode(VoiceMode.Text) else playbackMode = VoiceMode.Text
    }

    fun shutdown() {
        tts.stop()
        tts.shutdown()
    }

    private fun speakCurrent() {
        val text = segments.getOrNull(index) ?: return finish()
        val params = Bundle()
        tts.speak(text, TextToSpeech.QUEUE_FLUSH, params, "phoneai-tts-$index-${System.nanoTime()}")
    }

    private fun finish() {
        segments = emptyList()
        index = 0
        activeText = null
        activeId = null
        setMode(VoiceMode.Text)
        onComplete()
    }

    private fun setMode(mode: VoiceMode) {
        playbackMode = mode
        onMode(mode)
    }

    private fun splitText(text: String): List<String> =
        text.split(Regex("(?<=[。！？!?；;])\\s*|\\n+"))
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .ifEmpty { listOf(text.trim()) }

    companion object {
        private const val TAG = "PhoneAI-Convo"
    }
}
