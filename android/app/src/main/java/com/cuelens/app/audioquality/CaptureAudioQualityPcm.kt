package com.cuelens.app.audioquality

/**
 * P05 收音质量提示 · PCM 读取接口与纯逻辑管线。
 *
 * 真正读取音轨的实现位于 Android 侧（[AndroidCaptureAudioPcmReader]，只读文件、有限长度、可取消）；
 * 这里的接口让 JVM 单测可以用构造的 PCM / 无轨 / 解析失败结果驱动同一套判断与取消流程。
 */
sealed class AudioPcmReadResult {
    /**
     * 成功读取到 16-bit 交错 PCM。
     *
     * @param samples 交错 PCM（多声道按帧交错）
     * @param sampleRateHz 输出采样率
     * @param channelCount 声道数
     * @param sourceDurationMs 容器/源时长（未知为 0）
     * @param maxAnalyzedMs 本次读取上限（毫秒）
     * @param truncated 是否因达到上限而只读取了前段
     */
    data class Success(
        val samples: ShortArray,
        val sampleRateHz: Int,
        val channelCount: Int,
        val sourceDurationMs: Long = 0L,
        val maxAnalyzedMs: Long = CaptureAudioQualityAnalyzer.DEFAULT_MAX_ANALYZED_MS,
        val truncated: Boolean = false
    ) : AudioPcmReadResult() {
        val frameCount: Int get() = if (channelCount > 0) samples.size / channelCount else 0
        val readableDurationMs: Long
            get() = if (sampleRateHz > 0) frameCount.toLong() * 1000L / sampleRateHz else 0L
    }

    /** 容器可解析，但没有任何音轨。 */
    data class NoAudioTrack(val sourceDurationMs: Long = 0L) : AudioPcmReadResult()

    /** 读取 / 解码 / 解析失败（原因仅作界面/日志提示，不含敏感路径）。 */
    data class Failed(val reason: String) : AudioPcmReadResult()

    /** 分析任务被取消（切项目、取消、新任务替换等），调用方必须丢弃结果。 */
    object Cancelled : AudioPcmReadResult()
}

fun interface CaptureAudioPcmSource {
    /**
     * 从素材中读取有限长度的音轨 PCM。
     *
     * @param filePath 录制完成后已关闭的视频文件路径
     * @param maxDurationMs 单次读取上限（毫秒）
     * @param isCancelled 协作取消检查：实现应在解码循环中定期检查并尽快返回 [AudioPcmReadResult.Cancelled]
     */
    fun readBounded(filePath: String, maxDurationMs: Long, isCancelled: () -> Boolean): AudioPcmReadResult
}

/**
 * 纯逻辑分析管线：读取（有限长度、可取消）→ 映射为结论。
 * 与 Android 侧 [CaptureAudioQualityController] 配合：返回 null 表示任务在读取途中或返回前被取消。
 */
object CaptureAudioQualityPipeline {

    fun analyze(
        source: CaptureAudioPcmSource,
        request: CaptureAudioQualityRequest,
        maxAnalyzedMs: Long = CaptureAudioQualityAnalyzer.DEFAULT_MAX_ANALYZED_MS,
        isCancelled: () -> Boolean = { false }
    ): CaptureAudioQualityAssessment? {
        if (isCancelled()) return null
        val read = try {
            source.readBounded(request.filePath, maxAnalyzedMs, isCancelled)
        } catch (e: Exception) {
            AudioPcmReadResult.Failed(e.message?.take(80)?.ifBlank { null } ?: "读取异常")
        }
        if (isCancelled() || read is AudioPcmReadResult.Cancelled) return null
        return when (read) {
            is AudioPcmReadResult.Success -> CaptureAudioQualityAnalyzer.evaluateSuccess(
                pcm = read.samples,
                sampleRateHz = read.sampleRateHz,
                channelCount = read.channelCount,
                sourceDurationMs = read.sourceDurationMs,
                truncated = read.truncated,
                silenceIntent = request.silenceIntent
            )
            is AudioPcmReadResult.NoAudioTrack -> CaptureAudioQualityAnalyzer.evaluateNoTrack(
                sourceDurationMs = read.sourceDurationMs,
                silenceIntent = request.silenceIntent
            )
            is AudioPcmReadResult.Failed -> CaptureAudioQualityAnalyzer.evaluateReadFailure(
                reason = read.reason,
                silenceIntent = request.silenceIntent
            )
            AudioPcmReadResult.Cancelled -> null
        }
    }
}
