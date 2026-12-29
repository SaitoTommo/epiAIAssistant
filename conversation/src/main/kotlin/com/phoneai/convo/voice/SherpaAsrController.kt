package com.phoneai.convo.voice

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.k2fsa.sherpa.onnx.EndpointConfig
import com.k2fsa.sherpa.onnx.EndpointRule
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineRecognizer
import com.k2fsa.sherpa.onnx.OnlineRecognizerConfig
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.math.sqrt

/**
 * Disabled local ASR implementation retained as restoration reference only.
 * It is not wired into either UI and its model/native runtime is not packaged.
 * See conversation/ASR_RESTORE.md before re-enabling this class.
 */
class SherpaAsrController(
    context: Context,
    private val onPartial: (String) -> Unit,
    private val onFinal: (String) -> Unit,
    private val onError: (String) -> Unit,
    private val onRms: (Float) -> Unit = {},
) {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val sessionCounter = AtomicInteger(0)
    private val lock = Any()

    @Volatile
    private var running = false
    @Volatile
    private var stopping = false
    @Volatile
    private var canceled = false

    private var worker: Thread? = null
    private var audioRecord: AudioRecord? = null
    private var recognizer: OnlineRecognizer? = null
    private var lastRmsLogMs = 0L

    fun start(): Boolean {
        if (appContext.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            onError("麦克风权限未授予，无法语音输入")
            return false
        }
        if (running) return true

        val recorder = createAudioRecord() ?: run {
            onError("麦克风启动失败")
            return false
        }
        return try {
            recorder.startRecording()
            val state = recorder.recordingState
            if (state != AudioRecord.RECORDSTATE_RECORDING) {
                recorder.release()
                onError("麦克风没有进入录音状态")
                return false
            }

            val sessionId = sessionCounter.incrementAndGet()
            synchronized(lock) {
                audioRecord = recorder
                running = true
                stopping = false
                canceled = false
            }
            postRms(0f)
            worker = thread(
                start = true,
                isDaemon = true,
                name = "phoneai-sherpa-asr-$sessionId",
            ) {
                runRecognitionLoop(sessionId, recorder)
            }
            Log.i(TAG, "sherpa asr started session=$sessionId")
            true
        } catch (e: RuntimeException) {
            Log.e(TAG, "sherpa asr start failed", e)
            recorder.release()
            onError("语音识别启动失败: ${e.message ?: "unknown error"}")
            false
        }
    }

    fun stop() {
        if (!running) return
        stopping = true
        running = false
        Log.i(TAG, "sherpa asr stop requested session=${sessionCounter.get()}")
        try {
            audioRecord?.stop()
        } catch (e: RuntimeException) {
            Log.w(TAG, "sherpa asr stop AudioRecord failed", e)
        }
    }

    fun cancel() {
        canceled = true
        running = false
        Log.i(TAG, "sherpa asr cancel requested session=${sessionCounter.get()}")
        try {
            audioRecord?.stop()
        } catch (e: RuntimeException) {
            Log.w(TAG, "sherpa asr cancel AudioRecord failed", e)
        }
    }

    fun destroy() {
        cancel()
        synchronized(lock) {
            recognizer?.release()
            recognizer = null
        }
    }

    private fun runRecognitionLoop(sessionId: Int, recorder: AudioRecord) {
        val committed = mutableListOf<String>()
        var partial = ""
        var lastPublished = ""
        var stream: com.k2fsa.sherpa.onnx.OnlineStream? = null

        try {
            val localRecognizer = getOrCreateRecognizer()
            stream = localRecognizer.createStream()
            val buffer = ShortArray(SAMPLES_PER_READ)
            Log.i(TAG, "sherpa asr loop ready session=$sessionId model=$MODEL_DIR")

            while (running && sessionId == sessionCounter.get()) {
                val read = recorder.read(buffer, 0, buffer.size)
                if (read <= 0) {
                    Log.w(TAG, "sherpa asr read=$read session=$sessionId")
                    continue
                }

                postRms(calculateLevel(buffer, read))
                val samples = FloatArray(read) { i -> buffer[i] / 32768.0f }
                stream.acceptWaveform(samples, sampleRate = SAMPLE_RATE)
                decodeReady(localRecognizer, stream)

                val resultText = localRecognizer.getResult(stream).text.trim()
                if (resultText.isNotBlank()) partial = resultText
                val visible = joinSegments(committed, partial)
                if (visible.isNotBlank() && visible != lastPublished) {
                    lastPublished = visible
                    postPartial(visible)
                }

                if (localRecognizer.isEndpoint(stream)) {
                    if (resultText.isNotBlank()) {
                        committed.add(resultText)
                        partial = ""
                        lastPublished = joinSegments(committed, "")
                        postPartial(lastPublished)
                    }
                    localRecognizer.reset(stream)
                }
            }

            stream.inputFinished()
            decodeReady(localRecognizer, stream)
            val finalTail = localRecognizer.getResult(stream).text.trim().ifBlank { partial }
            val finalText = joinSegments(committed, finalTail)
            finishSession(finalText)
        } catch (e: Throwable) {
            Log.e(TAG, "sherpa asr loop failed session=$sessionId", e)
            if (!canceled) postError("本地语音识别失败: ${e.message ?: e.javaClass.simpleName}")
        } finally {
            stream?.release()
            releaseRecorder(recorder)
            synchronized(lock) {
                if (audioRecord === recorder) audioRecord = null
                running = false
                stopping = false
            }
            postRms(0f)
            Log.i(TAG, "sherpa asr loop finished session=$sessionId")
        }
    }

    private fun finishSession(text: String) {
        if (canceled) return
        if (text.isBlank()) {
            postError("没有识别到语音")
        } else {
            mainHandler.post { onFinal(text) }
        }
    }

    private fun getOrCreateRecognizer(): OnlineRecognizer =
        synchronized(lock) {
            recognizer ?: OnlineRecognizer(
                assetManager = appContext.assets,
                config = OnlineRecognizerConfig(
                    featConfig = FeatureConfig(sampleRate = SAMPLE_RATE, featureDim = 80),
                    modelConfig = OnlineModelConfig(
                        transducer = OnlineTransducerModelConfig(
                            encoder = "$MODEL_DIR/encoder.int8.onnx",
                            decoder = "$MODEL_DIR/decoder.onnx",
                            joiner = "$MODEL_DIR/joiner.int8.onnx",
                        ),
                        tokens = "$MODEL_DIR/tokens.txt",
                        numThreads = 2,
                        provider = "cpu",
                        modelType = "zipformer2",
                        modelingUnit = "bpe",
                        bpeVocab = "$MODEL_DIR/bpe.model",
                    ),
                    endpointConfig = EndpointConfig(
                        rule1 = EndpointRule(false, 2.4f, 0.0f),
                        rule2 = EndpointRule(true, 1.4f, 0.0f),
                        rule3 = EndpointRule(false, 0.0f, 20.0f),
                    ),
                    enableEndpoint = true,
                ),
            ).also {
                recognizer = it
                Log.i(TAG, "sherpa recognizer initialized model=$MODEL_DIR")
            }
        }

    private fun createAudioRecord(): AudioRecord? {
        val minBytes = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        if (minBytes <= 0) {
            Log.e(TAG, "AudioRecord min buffer invalid: $minBytes")
            return null
        }
        val bufferBytes = maxOf(minBytes * 2, SAMPLES_PER_READ * BYTES_PER_SAMPLE * 2)
        Log.i(TAG, "AudioRecord bufferBytes=$bufferBytes minBytes=$minBytes")
        return AudioRecord(
            MediaRecorder.AudioSource.MIC,
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            bufferBytes,
        )
    }

    private fun decodeReady(
        recognizer: OnlineRecognizer,
        stream: com.k2fsa.sherpa.onnx.OnlineStream,
    ) {
        while (recognizer.isReady(stream)) {
            recognizer.decode(stream)
        }
    }

    private fun calculateLevel(buffer: ShortArray, read: Int): Float {
        var sum = 0.0
        for (i in 0 until read) {
            val sample = buffer[i].toDouble()
            sum += sample * sample
        }
        val rms = sqrt(sum / read) / 32768.0
        val level = (rms * 8.5).toFloat().coerceIn(0f, 1f)
        val now = System.currentTimeMillis()
        if (now - lastRmsLogMs > 500L) {
            lastRmsLogMs = now
            Log.i(TAG, "sherpa asr rms raw=$rms level=$level")
        }
        return level
    }

    private fun joinSegments(committed: List<String>, partial: String): String =
        (committed + listOf(partial))
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .joinToString(" ")
            .replace(Regex("\\s+"), " ")
            .trim()

    private fun postPartial(text: String) {
        mainHandler.post { onPartial(text) }
    }

    private fun postError(text: String) {
        mainHandler.post { onError(text) }
    }

    private fun postRms(level: Float) {
        mainHandler.post { onRms(level.coerceIn(0f, 1f)) }
    }

    private fun releaseRecorder(recorder: AudioRecord) {
        try {
            if (recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                recorder.stop()
            }
        } catch (_: RuntimeException) {
        }
        recorder.release()
    }

    private companion object {
        private const val TAG = "PhoneAI-Convo"
        private const val MODEL_DIR =
            "sherpa-onnx-x-asr-480ms-streaming-zipformer-transducer-zh-en-int8-2026-06-05"
        private const val SAMPLE_RATE = 16000
        private const val SAMPLES_PER_READ = 1600
        private const val BYTES_PER_SAMPLE = 2
    }
}
