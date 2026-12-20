package com.cuelens.app.audio

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlin.math.max

/** 现场短语音 PCM 采集，仅保存在内存，识别完成即释放，不生成永久录音文件。 */
class ShortVoiceRecorder {
    @Volatile
    private var recording = false
    @Volatile
    private var generation = 0L
    private var worker: Thread? = null

    @SuppressLint("MissingPermission")
    fun start(
        maxDurationMs: Long = 12_000L,
        onPcm: (ShortArray) -> Unit,
        onError: (String) -> Unit
    ) {
        if (recording) return
        val session = ++generation
        val minBuffer = max(
            AudioRecord.getMinBufferSize(
                VideoAudioExtractor.TARGET_SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ),
            4_096
        )
        val record = try {
            AudioRecord(
                MediaRecorder.AudioSource.MIC,
                VideoAudioExtractor.TARGET_SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                minBuffer
            )
        } catch (e: Exception) {
            onError("麦克风初始化失败：${e.message ?: "请检查权限或手动输入场记"}")
            return
        }
        if (record.state != AudioRecord.STATE_INITIALIZED) {
            record.release()
            onError("麦克风初始化失败，请检查权限或手动输入场记")
            return
        }
        recording = true
        worker = Thread {
            var error: String? = null
            try {
                record.startRecording()
                val output = ShortArray(VideoAudioExtractor.TARGET_SAMPLE_RATE * (maxDurationMs / 1000L).toInt())
                var offset = 0
                val buf = ShortArray(minOf(minBuffer, 4096))
                val deadline = System.nanoTime() + maxDurationMs * 1_000_000L
                while (generation == session && recording && offset < output.size && System.nanoTime() < deadline) {
                    val read = record.read(buf, 0, minOf(buf.size, output.size - offset))
                    if (read > 0) {
                        System.arraycopy(buf, 0, output, offset, read)
                        offset += read
                    } else if (read < 0) {
                        error = "麦克风读取失败（$read），请手动输入场记"
                        break
                    }
                }
                if (error == null && generation == session) {
                    if (offset < VideoAudioExtractor.TARGET_SAMPLE_RATE / 2) {
                        error = "录音过短，请靠近麦克风说一句完整感受，或手动输入"
                    } else {
                        onPcm(output.copyOf(offset))
                    }
                }
            } catch (e: Exception) {
                error = "录音失败：${e.message ?: "请手动输入场记"}"
            } finally {
                if (generation == session) recording = false
                runCatching { if (record.recordingState == AudioRecord.RECORDSTATE_RECORDING) record.stop() }
                runCatching { record.release() }
                if (generation == session) error?.let { onError(it) }
            }
        }.also {
            it.isDaemon = true
            it.start()
        }
    }

    fun stop() {
        recording = false
        generation++
    }

    fun release() {
        stop()
        worker?.interrupt()
        worker = null
    }
}
