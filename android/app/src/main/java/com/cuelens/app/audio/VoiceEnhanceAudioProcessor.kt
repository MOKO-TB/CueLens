package com.cuelens.app.audio

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Media3 [AudioProcessor] 适配层：把纯 Kotlin 的 [VoiceEnhanceDsp] 接入
 * - 导出原声音轨（LocalTimelineExporter，每个含人声片段各持有一个实例）；
 * - 预览 / 试听（ExoPlayer 音频链，按当前片段是否含人声开关 [enabled]）。
 *
 * 特性：
 * - 零延迟：输入输出样本数逐一对应，不改变采样率 / 声道数 / 编码格式，不破坏声画同步；
 * - 1~2 声道逐声道独立处理（各自维护噪音底与增益状态），不混缩声道；
 * - [enabled] 关闭或遇到不支持格式时逐字节透传，原有行为完全不变；
 * - 瞬时内存仅与单次输入缓冲同大小（Media3 分块喂入），适合长视频。
 */
@OptIn(UnstableApi::class)
class VoiceEnhanceAudioProcessor(
    private val params: VoiceEnhanceDsp.Params = VoiceEnhanceDsp.Params(),
    enabled: Boolean = true
) : BaseAudioProcessor() {

    @Volatile
    var enabled: Boolean = enabled
        set(value) {
            if (field != value) {
                field = value
                pendingReset = true
            }
        }

    @Volatile
    private var pendingReset: Boolean = false

    /** 请求在下一次处理前重置噪音底 / 增益 / 滤波器状态（切换片段时调用；线程安全）。 */
    fun requestReset() {
        pendingReset = true
    }

    private var streamProcessors: Array<VoiceEnhanceDsp.StreamProcessor> = emptyArray()
    private var channelCount: Int = 0
    private var encoding: Int = C.ENCODING_INVALID
    private var sampleRate: Int = 0
    private var passThrough: Boolean = true

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        channelCount = inputAudioFormat.channelCount
        encoding = inputAudioFormat.encoding
        sampleRate = inputAudioFormat.sampleRate
        val supported = (encoding == C.ENCODING_PCM_16BIT || encoding == C.ENCODING_PCM_FLOAT) &&
            channelCount in 1..2 &&
            sampleRate >= 8_000
        passThrough = !supported
        streamProcessors = if (supported) {
            Array(channelCount) { VoiceEnhanceDsp.StreamProcessor(sampleRate, params) }
        } else {
            emptyArray()
        }
        return inputAudioFormat
    }

    override fun onFlush() {
        resetDsp()
    }

    override fun onReset() {
        streamProcessors = emptyArray()
        passThrough = true
    }

    private fun resetDsp() {
        streamProcessors.forEach { it.reset() }
        pendingReset = false
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val size = inputBuffer.remaining()
        if (size <= 0) return
        val output = replaceOutputBuffer(size)
        inputBuffer.order(ByteOrder.LITTLE_ENDIAN)
        output.order(ByteOrder.LITTLE_ENDIAN)

        if (passThrough || !enabled) {
            output.put(inputBuffer)
            output.flip()
            return
        }
        if (pendingReset) resetDsp()

        if (encoding == C.ENCODING_PCM_16BIT) {
            val frameBytes = 2 * channelCount
            while (inputBuffer.remaining() >= frameBytes) {
                for (c in 0 until channelCount) {
                    val x = VoiceEnhanceDsp.pcm16ToFloat(inputBuffer.short)
                    val y = streamProcessors[c].processSample(x)
                    output.putShort(VoiceEnhanceDsp.floatToPcm16(y))
                }
            }
        } else {
            val frameBytes = 4 * channelCount
            while (inputBuffer.remaining() >= frameBytes) {
                for (c in 0 until channelCount) {
                    val x = inputBuffer.float
                    val y = streamProcessors[c].processSample(if (x.isFinite()) x else 0f)
                    output.putFloat(y)
                }
            }
        }
        // 帧尾残余字节（理论上不会出现）原样拷贝，保证输出字节数恒等于输入字节数
        while (inputBuffer.hasRemaining()) {
            output.put(inputBuffer.get())
        }
        output.flip()
    }
}
