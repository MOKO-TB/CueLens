package com.cuelens.app.command

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import com.cuelens.app.audio.EdgeOfflineAsrEngine
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.max

/** 语音口令监听器上报给取景页的事件（均在主线程回调）。 */
sealed interface VoiceCommandListenerEvent {
    /** 采集已成功启动（用于清除错误提示并确认本机共享采集可用）。 */
    data class CaptureStarted(val mode: VoiceCommandCaptureMode) : VoiceCommandListenerEvent

    /** 采集失败（初始化 / 启动 / 读取错误）；[mode] 为失败时所在模式。 */
    data class CaptureFailed(val message: String, val mode: VoiceCommandCaptureMode) : VoiceCommandListenerEvent

    /** 端侧离线 ASR 产出一句文本并完成口令判定。 */
    data class Recognized(
        val rawText: String,
        val engineLabel: String,
        val decision: VoiceCommandDecision,
        val captureMode: VoiceCommandCaptureMode
    ) : VoiceCommandListenerEvent
}

/**
 * 取景页「语音口令」端侧监听器（Android 适配层，纯逻辑在 [VoiceCommandSegmenter] / [VoiceCommandRuntime] / [VoiceCommandMatcher]）：
 *
 * - 采集：16kHz 单声道 16-bit PCM（低采样率短窗），[MediaRecorder.AudioSource.MIC]，20ms 帧送入端点切分器；
 *   仅当端点切分器切出一句完整短口令时才调用内置端侧离线 ASR [EdgeOfflineAsrEngine.transcribeShortUtterance]，
 *   静音与普通背景声不触发推理（低功耗）；同一时刻只允许一句在识别（跳过识别期间的语音，避免排队堆积）。
 * - 模式：STANDBY（待机独占麦克风）/ SHARED_RECORDING（录像中与 CameraX 同应用共享麦克风）。
 *   由取景页按 [VoiceCommandMicPolicy] 仲裁后调用 [applyCaptureMode] 驱动，本类不自行决定何时占用麦克风。
 * - 模式切换 / [suspendCapture] 会先把采集代数 +1、停止 AudioRecord 并等待读线程退出释放，
 *   旧代数的识别结果一律丢弃，确保“说场记 / 录像启动”等更高优先级链路拿到干净的麦克风。
 * - 识别来源如实上报：[VoiceCommandListenerEvent.Recognized.engineLabel] 为端侧离线引擎标注，
 *   [VoiceCommandDecision.source] 固定为 [VoiceCommandSource.EDGE_ASR_SHORT_WINDOW]。
 */
class VoiceCommandListener(
    context: Context,
    private val onEvent: (VoiceCommandListenerEvent) -> Unit
) {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val lock = Any()
    private val runtimeLock = Any()
    private val runtime = VoiceCommandRuntime()
    private val decodeExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "cuelens-voice-command-asr").apply { isDaemon = true }
    }
    private val decodeBusy = AtomicBoolean(false)

    @Volatile private var generation = 0L
    @Volatile private var activeMode: VoiceCommandCaptureMode? = null
    @Volatile private var activeRecord: AudioRecord? = null
    @Volatile private var released = false
    private var worker: Thread? = null

    /** 更新口令配置（关键词 / 阈值 / 防抖）；不重启采集。 */
    fun updateConfig(newConfig: VoiceCommandConfig) {
        val sanitized = newConfig.sanitized()
        synchronized(runtimeLock) { runtime.updateConfig(sanitized) }
    }

    /**
     * 立即停止采集并等待读线程退出释放 AudioRecord。
     * 用于录像起录 / 停录前、开始「说场记」前，确保高优先级音频链路先拿到麦克风。
     */
    fun suspendCapture() {
        synchronized(lock) {
            if (released) return
            stopInternalLocked()
        }
    }

    /**
     * 应用最新仲裁结果：null 表示暂停并释放麦克风；STANDBY / SHARED_RECORDING 表示按对应模式采集。
     * 幂等：已在目标模式且读线程存活时不重复启动。
     */
    fun applyCaptureMode(mode: VoiceCommandCaptureMode?) {
        synchronized(lock) {
            if (released) return
            if (mode == activeMode) {
                val current = worker
                if (mode == null || (current != null && current.isAlive)) return
            }
            stopInternalLocked()
            if (mode != null) startInternalLocked(mode)
        }
    }

    /** 释放全部资源（离开取景页 / ViewModel 销毁时调用）；不释放共享的离线 ASR 识别器。 */
    fun release() {
        synchronized(lock) {
            if (released) return
            released = true
            stopInternalLocked()
        }
        runCatching { decodeExecutor.shutdownNow() }
    }

    // ------------------------------------------------------------------
    // 内部实现
    // ------------------------------------------------------------------

    private fun startInternalLocked(mode: VoiceCommandCaptureMode) {
        val gen = ++generation
        activeMode = mode
        val thread = Thread({ captureLoop(gen, mode) }, "cuelens-voice-command-capture").apply {
            isDaemon = true
        }
        worker = thread
        thread.start()
    }

    private fun stopInternalLocked() {
        generation++
        val currentWorker = worker
        worker = null
        activeMode = null
        val record = activeRecord
        if (record != null) {
            runCatching {
                if (record.recordingState == AudioRecord.RECORDSTATE_RECORDING) record.stop()
            }
        }
        if (currentWorker != null && currentWorker !== Thread.currentThread()) {
            runCatching { currentWorker.join(STOP_JOIN_TIMEOUT_MS) }
        }
    }

    @SuppressLint("MissingPermission")
    private fun captureLoop(gen: Long, mode: VoiceCommandCaptureMode) {
        var record: AudioRecord? = null
        var failure: String? = null
        try {
            val minBuffer = AudioRecord.getMinBufferSize(
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            )
            if (minBuffer <= 0) {
                failure = "语音口令采集初始化失败（设备不支持 16kHz 单声道录音）"
                return
            }
            val rec = AudioRecord(
                MediaRecorder.AudioSource.MIC,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                max(minBuffer, FRAME_SAMPLES * 2 * 4)
            )
            record = rec
            if (rec.state != AudioRecord.STATE_INITIALIZED) {
                failure = "语音口令采集初始化失败（麦克风不可用或被占用）"
                return
            }
            activeRecord = rec
            try {
                rec.startRecording()
            } catch (e: Exception) {
                failure = "语音口令采集启动失败：${e.message ?: "麦克风被占用"}"
                return
            }
            if (rec.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                failure = "语音口令采集未进入录音状态（麦克风可能被占用）"
                return
            }
            if (gen != generation) return
            Log.i(TAG, "capture started mode=$mode gen=$gen")
            postEvent(VoiceCommandListenerEvent.CaptureStarted(mode))

            val segmenter = VoiceCommandSegmenter(sampleRate = SAMPLE_RATE, frameMs = FRAME_MS)
            val buffer = ShortArray(FRAME_SAMPLES)
            while (gen == generation) {
                val read = rec.read(buffer, 0, buffer.size)
                if (read < 0) {
                    failure = "语音口令采集读取失败（$read）"
                    break
                }
                if (read == 0) continue
                val utterances = segmenter.feed(buffer, 0, read)
                for (utterance in utterances) {
                    if (gen != generation) break
                    Log.i(
                        TAG,
                        "utterance speechMs=${utterance.speechMs} peakRms=${utterance.peakRms} " +
                            "samples=${utterance.sampleCount} durationMs=${utterance.durationMs} mode=$mode"
                    )
                    submitDecode(utterance, mode, gen)
                }
            }
        } catch (e: Exception) {
            failure = "语音口令采集异常：${e.message ?: "未知错误"}"
        } finally {
            runCatching {
                if (record?.recordingState == AudioRecord.RECORDSTATE_RECORDING) record?.stop()
            }
            runCatching { record?.release() }
            if (activeRecord === record) activeRecord = null
            if (!released && gen == generation) {
                // 未被主动停止（代数未变）却退出：属于采集失败，复位状态并如实通知取景页
                activeMode = null
                worker = null
                val message = failure ?: "语音口令采集意外停止"
                Log.w(TAG, "capture failed mode=$mode: $message")
                postEvent(VoiceCommandListenerEvent.CaptureFailed(message, mode))
            } else {
                Log.i(TAG, "capture stopped mode=$mode gen=$gen")
            }
        }
    }

    private fun submitDecode(utterance: VoiceUtterance, mode: VoiceCommandCaptureMode, gen: Long) {
        if (!decodeBusy.compareAndSet(false, true)) {
            Log.i(TAG, "skip utterance: previous ASR still busy")
            return
        }
        try {
            decodeExecutor.execute {
                try {
                    if (released || gen != generation) return@execute
                    val asr = EdgeOfflineAsrEngine.transcribeShortUtterance(appContext, utterance.pcm16k)
                    if (asr == null) {
                        Log.i(TAG, "short ASR returned no text (dropped or failed)")
                        return@execute
                    }
                    if (released || gen != generation) return@execute
                    val nowMs = SystemClock.elapsedRealtime()
                    val isRecording = mode == VoiceCommandCaptureMode.SHARED_RECORDING
                    val decision = synchronized(runtimeLock) {
                        runtime.onRecognized(asr.text, nowMs, isRecording)
                    }
                    Log.i(
                        TAG,
                        "asr text=\"${asr.text}\" engine=${asr.engineLabel} asrElapsed=${asr.elapsedMs}ms " +
                            "outcome=${decision.outcome} action=${decision.match?.action} " +
                            "confidence=${decision.match?.confidence} reason=${decision.reason}"
                    )
                    if (released || gen != generation) return@execute
                    postEvent(
                        VoiceCommandListenerEvent.Recognized(
                            rawText = asr.text,
                            engineLabel = asr.engineLabel,
                            decision = decision,
                            captureMode = mode
                        )
                    )
                } catch (t: Throwable) {
                    Log.w(TAG, "decode error: ${t.message}")
                } finally {
                    decodeBusy.set(false)
                }
            }
        } catch (e: Exception) {
            decodeBusy.set(false)
            Log.w(TAG, "decode rejected: ${e.message}")
        }
    }

    private fun postEvent(event: VoiceCommandListenerEvent) {
        mainHandler.post {
            if (!released) onEvent(event)
        }
    }

    companion object {
        private const val TAG = "CueLensVoiceCmd"
        private const val SAMPLE_RATE = 16_000
        private const val FRAME_MS = 20
        private const val FRAME_SAMPLES = SAMPLE_RATE * FRAME_MS / 1000
        private const val STOP_JOIN_TIMEOUT_MS = 600L
    }
}
