package com.cuelens.app.audio

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * 任务卡 07 · 导出端逐样本音量增益处理器。
 *
 * 背景（先测清现有行为再修，见交付报告 §音频增益）：
 * - 预览播放器（ExoPlayer）用 `exoPlayer.volume = clip.volumeGain.coerceIn(0f, 1f)` 应用片段增益；
 * - 既有导出器只把 `volumeGain <= 0.02` 当静音（removeAudio），其余增益**完全没有进入导出音频**（半音量导出仍是原音量）；
 * - 本处理器只在导出路径挂到片段原声序列上：`gain = clip.volumeGain.coerceIn(0f, 1f)`（与播放器同一夹取口径），
 *   逐样本乘以增益；`<= 0.02` 仍走既有静音分支（removeAudio），BGM / 旁白 / 音效等辅轨不受影响。
 */
@OptIn(UnstableApi::class)
class AudioGainProcessor(gain: Float = 1f) : BaseAudioProcessor() {

    @Volatile
    var gain: Float = gain.coerceIn(0f, 1f)
        private set

    fun setGain(newGain: Float) {
        gain = newGain.coerceIn(0f, 1f)
    }

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT && inputAudioFormat.encoding != C.ENCODING_PCM_FLOAT) {
            throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        }
        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining <= 0) return
        val out = replaceOutputBuffer(remaining)
        val g = gain.coerceIn(0f, 1f)
        if (g >= 0.9999f) {
            out.put(inputBuffer)
        } else {
            val src = inputBuffer.duplicate().order(ByteOrder.nativeOrder())
            val dst = out.order(ByteOrder.nativeOrder())
            if (inputAudioFormat.encoding == C.ENCODING_PCM_16BIT) {
                val count = remaining / 2
                val start = src.position()
                for (i in 0 until count) {
                    val sample = src.getShort(start + i * 2)
                    dst.putShort((sample * g).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort())
                }
            } else {
                val count = remaining / 4
                val start = src.position()
                for (i in 0 until count) {
                    val sample = src.getFloat(start + i * 4)
                    dst.putFloat(sample * g)
                }
            }
        }
        inputBuffer.position(inputBuffer.limit())
        out.flip()
    }

    override fun onReset() {
        // 保持当前增益设置，不因 reset 重置
    }

    companion object {
        /** 与预览播放器一致的增益夹取：0..1（>1 在播放器同样被夹到 1，导出保持同一听感，不额外削顶）。 */
        fun clampGainForPlayback(gain: Float): Float =
            if (gain.isFinite()) gain.coerceIn(0f, 1f) else 1f

        /** 纯函数：对有符号 16-bit PCM 采样乘以增益（饱和到 Short 范围），供 JVM 单测核对半音量等场景。 */
        fun applyGain16(samples: ShortArray, gain: Float): ShortArray {
            val g = clampGainForPlayback(gain)
            return ShortArray(samples.size) { i ->
                (samples[i] * g).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
            }
        }
    }
}
