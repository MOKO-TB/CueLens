package com.cuelens.app.audioquality

import java.util.Locale

/**
 * P05 收音质量提示 · 纯数据模型（无 Android 依赖，JVM 单测可直接使用）。
 *
 * 设计边界：
 * - 只做「提示」：任何状态都不等于拍摄失败，也不会触发删片、音量增益或上传；
 * - 音轨缺失（[CaptureAudioQualityStatus.NO_TRACK]）、读取/解析失败（[CaptureAudioQualityStatus.READ_FAILED]）、
 *   静音意图（[CaptureAudioQualityStatus.SILENT_INTENDED]）分开建模；
 * - 真正的信号统计口径（低电平 / 长静音 / 接近满幅）由 [CaptureAudioQualityAnalyzer] 产出并附在 [metrics]。
 */
enum class CaptureAudioQualityStatus {
    /** 正常对话或环境声：不弹结果卡。 */
    OK,

    /** 建议复听（电平偏低 / 长静音 / 接近满幅削波风险）：仅提示，不判失败。 */
    REVIEW,

    /** 安静空镜等静音意图：分别标记，不作为收音问题。 */
    SILENT_INTENDED,

    /** 容器里没有音轨（未授权麦克风、设备静音或无声合成等）。 */
    NO_TRACK,

    /** 音轨读取或解析失败：无法判断，不归咎素材本身。 */
    READ_FAILED,

    /** 片段太短（不足 1 秒）：不做收音判断，不打扰。 */
    SHORT_CLIP
}

/** 收音提示原因。界面按 [label] 展示，不暴露内部阈值。 */
enum class CaptureAudioQualityIssue(val label: String) {
    LOW_LEVEL("整体电平偏低"),
    LONG_SILENCE("存在较长静音"),
    NEAR_FULL_SCALE("接近满幅采样（削波风险）"),
    NO_AUDIO_TRACK("未检测到音轨"),
    READ_FAILED("音轨解析失败"),
    SHORT_CLIP("片段过短"),
    SILENCE_INTENDED("按静音意图保留")
}

/**
 * 音轨元信息：声道、采样率、可读取时长；超过单次读取上限时记录 [truncated]。
 */
data class CaptureAudioTrackInfo(
    val sampleRateHz: Int,
    val channelCount: Int,
    val readableDurationMs: Long,
    val sourceDurationMs: Long = 0L,
    val truncated: Boolean = false
) {
    /** 结果卡上的一行音轨说明（声道 / 采样率 / 可读取时长 / 是否截取）。 */
    fun summaryText(): String {
        if (sampleRateHz <= 0 || channelCount <= 0) return "未检测到可读取音轨"
        val channelText = when (channelCount) {
            1 -> "单声道"
            2 -> "双声道"
            else -> "${channelCount} 声道"
        }
        val rateText = if (sampleRateHz % 1000 == 0) "${sampleRateHz / 1000} kHz" else "${sampleRateHz} Hz"
        val base = "$channelText · $rateText · 可读取 ${formatSeconds(readableDurationMs)} 秒"
        if (!truncated) return base
        val sourceNote = if (sourceDurationMs > readableDurationMs) {
            "源 ${formatSeconds(sourceDurationMs)} 秒，"
        } else {
            ""
        }
        return "$base（${sourceNote}仅分析前 ${formatSeconds(readableDurationMs)} 秒上限）"
    }
}

/** 建议复听区间：时间与原因都由纯逻辑给出，界面只负责展示与点击定位。 */
data class CaptureAudioReviewRange(
    val startMs: Long,
    val endMs: Long,
    val issue: CaptureAudioQualityIssue,
    val label: String
)

/** 连续窗口的聚合统计（不保留 PCM 副本，仅保留汇总与区间）。 */
data class CaptureAudioQualityMetrics(
    val analyzedDurationMs: Long,
    val windowMs: Int,
    val windowCount: Int,
    val meanRmsDbfs: Double,
    val peakDbfs: Double,
    /** 低电平窗口（RMS < -45 dBFS，含静音窗口）时长占比。 */
    val lowLevelWindowRatio: Double,
    /** 静音窗口（RMS < -55 dBFS）时长占比。 */
    val silenceWindowRatio: Double,
    /** 接近满幅采样（|s| ≥ 0.98 满幅）占全部已分析采样的比例。 */
    val nearFullSampleRatio: Double,
    val longestSilenceMs: Long,
    val clippedWindowCount: Int,
    val clippedSampleCount: Long,
    val totalSampleCount: Long
)

/** 一次收音检查的完整结论。纯数据，不含文件路径 / 项目 / 片段标识。 */
data class CaptureAudioQualityAssessment(
    val status: CaptureAudioQualityStatus,
    val issues: List<CaptureAudioQualityIssue>,
    val track: CaptureAudioTrackInfo?,
    val metrics: CaptureAudioQualityMetrics?,
    val reviewRanges: List<CaptureAudioReviewRange>,
    val headline: String,
    val detail: String,
    val suggestion: String,
    val silenceIntent: Boolean,
    val failureReason: String? = null
) {
    /** 只有需要用户看一眼的结论才显示非阻塞结果卡；正常与过短不打扰。 */
    val shouldShowCard: Boolean
        get() = status == CaptureAudioQualityStatus.REVIEW ||
            status == CaptureAudioQualityStatus.SILENT_INTENDED ||
            status == CaptureAudioQualityStatus.NO_TRACK ||
            status == CaptureAudioQualityStatus.READ_FAILED

    /** 结果卡始终提供「重拍」，但任何情况下都不会自动删片。 */
    val offersRetake: Boolean
        get() = shouldShowCard

    /** 是否允许用户一键声明「这是静音空镜」（仅静音/低电平或无轨，削波不因静音意图被忽略）。 */
    val canMarkSilenceIntent: Boolean
        get() = status == CaptureAudioQualityStatus.NO_TRACK ||
            (status == CaptureAudioQualityStatus.REVIEW &&
                issues.any { it == CaptureAudioQualityIssue.LOW_LEVEL || it == CaptureAudioQualityIssue.LONG_SILENCE } &&
                issues.none { it == CaptureAudioQualityIssue.NEAR_FULL_SCALE })

    /** 收音提示永不判定拍摄失败。 */
    val isFailure: Boolean get() = false
}

/**
 * 场记文本里的静音意图线索（启发式，仅作初始参数）：
 * 只识别明确的「空镜 / 无声素材 / 不要声音 / 不需要声音」等说法，不把普通「安静」当作静音意图。
 * 即使自动线索未命中，用户仍可在结果卡上点「按空镜保留」重新解释。
 */
object CaptureAudioQualitySignals {
    private val silenceIntentHints = listOf("空镜", "不要声音", "不需要声音", "无声素材")

    fun hasSilenceIntentHint(voiceNote: String): Boolean =
        voiceNote.isNotBlank() && silenceIntentHints.any { voiceNote.contains(it) }
}

internal fun formatSeconds(ms: Long): String =
    String.format(Locale.US, "%.1f", ms.coerceAtLeast(0L) / 1000.0)

internal fun formatDbfs(value: Double): String = String.format(Locale.US, "%.1f", value)

internal fun formatPercent(ratio: Double, decimals: Int = 0): String =
    String.format(Locale.US, "%.${decimals}f%%", ratio.coerceIn(0.0, 1.0) * 100.0)
