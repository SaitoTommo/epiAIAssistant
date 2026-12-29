package com.phoneai.convo.voice

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log

/** Disabled system-ASR fallback retained for reference; see ASR_RESTORE.md. */
class AsrController(
    context: Context,
    private val onPartial: (String) -> Unit,
    private val onFinal: (String) -> Unit,
    private val onError: (String) -> Unit,
    private val onRms: (Float) -> Unit = {},
) {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var activeSessionId = 0
    private var listening = false
    private var stopping = false
    private var lastText = ""
    private var lastRmsLogMs = 0L

    fun start(): Boolean {
        val permission = appContext.checkSelfPermission(Manifest.permission.RECORD_AUDIO)
        val available = SpeechRecognizer.isRecognitionAvailable(appContext)
        val onDeviceAvailable = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            SpeechRecognizer.isOnDeviceRecognitionAvailable(appContext)
        Log.i(
            TAG,
            "asr start requested permissionGranted=${permission == PackageManager.PERMISSION_GRANTED} " +
                "available=$available onDeviceAvailable=$onDeviceAvailable sdk=${Build.VERSION.SDK_INT}"
        )
        logRecognizerServices()
        if (!available && !onDeviceAvailable) {
            onError("系统语音识别不可用")
            return false
        }

        releaseRecognizer()
        val sessionId = ++activeSessionId
        listening = true
        stopping = false
        lastText = ""
        onRms(0f)
        Log.i(TAG, "asr start session=$sessionId")

        val newRecognizer = createRecognizer(preferOnDevice = onDeviceAvailable)
        recognizer = newRecognizer
        newRecognizer.setRecognitionListener(listenerFor(sessionId))
        return try {
            Log.i(TAG, "asr startListening session=$sessionId intent=${recognizerIntent().extras?.keySet()?.joinToString()}")
            newRecognizer.startListening(recognizerIntent())
            true
        } catch (e: RuntimeException) {
            releaseRecognizer()
            onError("语音识别启动失败: ${e.message ?: "unknown error"}")
            false
        }
    }

    fun stop() {
        val current = recognizer ?: return
        if (!listening) return
        stopping = true
        Log.i(TAG, "asr stop session=$activeSessionId lastText='${lastText.take(80)}'")
        try {
            current.stopListening()
        } catch (_: RuntimeException) {
            finishWithFallback()
        }
        val sessionId = activeSessionId
        mainHandler.postDelayed({
            if (sessionId == activeSessionId && stopping) {
                finishWithFallback()
            }
        }, STOP_RELEASE_TIMEOUT_MS)
    }

    fun cancel() {
        Log.i(TAG, "asr cancel session=$activeSessionId lastText='${lastText.take(80)}'")
        try {
            recognizer?.cancel()
        } finally {
            releaseRecognizer()
        }
    }

    fun destroy() {
        releaseRecognizer()
    }

    private fun listenerFor(sessionId: Int): RecognitionListener =
        object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                Log.i(TAG, "asr ready session=$sessionId params=${params?.keySet()?.joinToString()}")
            }

            override fun onBeginningOfSpeech() {
                Log.i(TAG, "asr beginning session=$sessionId")
            }

            override fun onRmsChanged(rmsdB: Float) {
                if (!isCurrent(sessionId)) return
                val normalized = normalizeRms(rmsdB)
                val now = System.currentTimeMillis()
                if (now - lastRmsLogMs > 350L) {
                    lastRmsLogMs = now
                    Log.i(TAG, "asr rms session=$sessionId raw=$rmsdB normalized=$normalized")
                }
                onRms(normalized)
            }

            override fun onBufferReceived(buffer: ByteArray?) {
                Log.i(TAG, "asr buffer session=$sessionId bytes=${buffer?.size ?: 0}")
            }

            override fun onEndOfSpeech() {
                Log.i(TAG, "asr end session=$sessionId")
            }

            override fun onEvent(eventType: Int, params: Bundle?) = Unit

            override fun onPartialResults(partialResults: Bundle?) {
                if (!isCurrent(sessionId)) return
                partialResults?.bestText()?.takeIf { it.isNotBlank() }?.let {
                    lastText = it
                    Log.i(TAG, "asr partial session=$sessionId text=$it")
                    onPartial(it)
                }
            }

            override fun onResults(results: Bundle?) {
                if (!isCurrent(sessionId)) return
                val text = results?.bestText().orEmpty().ifBlank { lastText }.trim()
                Log.i(TAG, "asr final session=$sessionId text=$text")
                releaseRecognizer()
                if (text.isBlank()) onError("没有识别到语音")
                else onFinal(text)
            }

            override fun onError(error: Int) {
                if (!isCurrent(sessionId)) return
                val wasStopping = stopping
                val fallback = lastText.trim()
                Log.w(TAG, "asr error session=$sessionId stopping=$wasStopping code=$error text=${errorText(error)} fallback=$fallback")
                releaseRecognizer()
                if (wasStopping && fallback.isNotBlank()) {
                    onFinal(fallback)
                } else if (wasStopping) {
                    onError("没有识别到语音")
                } else {
                    onError("语音识别失败: ${errorText(error)}")
                }
            }
        }

    private fun recognizerIntent(): Intent =
        Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "zh-CN")
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "zh-CN")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, false)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 1200L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1200L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 900L)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, appContext.packageName)
        }

    private fun finishWithFallback() {
        val fallback = lastText.trim()
        Log.i(TAG, "asr finishWithFallback fallback='${fallback.take(80)}'")
        releaseRecognizer()
        if (fallback.isNotBlank()) onFinal(fallback)
        else onError("没有识别到语音")
    }

    private fun releaseRecognizer() {
        Log.i(TAG, "asr release activeSession=$activeSessionId listening=$listening stopping=$stopping lastText='${lastText.take(80)}'")
        mainHandler.removeCallbacksAndMessages(null)
        val oldRecognizer = recognizer
        recognizer = null
        listening = false
        stopping = false
        lastText = ""
        onRms(0f)
        try {
            oldRecognizer?.cancel()
        } catch (_: RuntimeException) {
        }
        oldRecognizer?.destroy()
    }

    private fun isCurrent(sessionId: Int): Boolean =
        sessionId == activeSessionId && recognizer != null

    private fun normalizeRms(rmsdB: Float): Float =
        ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)

    private fun logRecognizerServices() {
        val intent = Intent("android.speech.RecognitionService")
        val services = appContext.packageManager.queryIntentServices(intent, 0)
        Log.i(
            TAG,
            "asr services count=${services.size} " +
                services.joinToString { "${it.serviceInfo.packageName}/${it.serviceInfo.name}" }
        )
    }

    private fun createRecognizer(preferOnDevice: Boolean): SpeechRecognizer =
        if (preferOnDevice && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            Log.i(TAG, "asr createRecognizer mode=onDevice")
            SpeechRecognizer.createOnDeviceSpeechRecognizer(appContext)
        } else {
            Log.i(TAG, "asr createRecognizer mode=default")
            SpeechRecognizer.createSpeechRecognizer(appContext)
        }

    private fun Bundle.bestText(): String? =
        getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()

    private fun errorText(error: Int): String = when (error) {
        SpeechRecognizer.ERROR_AUDIO -> "录音错误"
        SpeechRecognizer.ERROR_CLIENT -> "客户端错误"
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "缺少麦克风权限"
        SpeechRecognizer.ERROR_NETWORK -> "网络错误"
        SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "网络超时"
        SpeechRecognizer.ERROR_NO_MATCH -> "没有识别到有效语音"
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "识别器忙"
        SpeechRecognizer.ERROR_SERVER -> "识别服务错误"
        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "没有检测到说话"
        else -> "错误码 $error"
    }

    private companion object {
        private const val TAG = "PhoneAI-Convo"
        private const val STOP_RELEASE_TIMEOUT_MS = 5000L
    }
}
