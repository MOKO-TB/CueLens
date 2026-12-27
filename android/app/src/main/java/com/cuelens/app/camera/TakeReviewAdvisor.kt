package com.cuelens.app.camera

import com.cuelens.app.audioquality.CaptureAudioQualityAssessment
import com.cuelens.app.audioquality.CaptureAudioQualityIssue
import com.cuelens.app.audioquality.CaptureAudioQualityStatus
import java.util.Locale

/**
 * R14 停录后回顾结论（纯数据）。
 *
 * [show] 为 true 时界面显示紧凑回顾卡（试听 / 保留 / 重拍 / 跳过，必要时「静音是有意的（空镜）」）；
 * 为 false 时保持安静，只保留既有保存反馈，避免每段都弹卡。
 */
data class TakeReview(
    val show: Boolean,
    val title: String,
    val visualLine: String,
    val audioLine: String,
    val audioDetail: String?,
    val canMarkSilenceIntent: Boolean,
    val deliberateSilence: Boolean,
    val audioNeedsAttention: Boolean,
    val visualNeedsAttention: Boolean,
    val offersAudition: Boolean = true,
    val offersKeep: Boolean = true,
    val offersRetake: Boolean = true
)

/**
 * R14 停录后回顾决策（纯 Kotlin，无 Android / 文件 / 数据库依赖）。
 *
 * 把「本次拍摄的画面质量摘要（[TakeQualitySummary]）」与「既有 P05 收音评估（[CaptureAudioQualityAssessment]）」
 * 合并成两行短结论：
 * - 画面：只报告本次拍摄确认过的问题（如「光线偏暗（提示 1 次）」）；用户已「本次静音 / 隐藏」时不追问；
 * - 收音：正常 / 偏小 / 长静音 / 接近满幅 / 无音轨 / 读取失败 / 静音意图分别给出短句；
 * - 尊重刻意静音：未开启麦克风的静音录制、场记写明空镜、或已按静音意图处理时，不再把「无音轨 / 静音 / 低电平」
 *   当成问题提示；削波（接近满幅）不因静音意图被掩盖；
 * - 只有存在需要看一眼的结论时才显示回顾卡；卡片动作只改界面状态，不删片、不增益、不上传。
 */
object TakeReviewAdvisor {

    /**
     * @param live 本次拍摄的画面质量摘要；null 表示未采集到（保持未知，不推断）
     * @param audio P05 收音评估；null 表示仍在后台检查
     * @param durationMs 本段时长（仅用于说明，不参与判定）
     * @param deliberateSilence 本次录制是否为刻意静音（未开启麦克风 / 定格合成无音轨）
     * @param liveAssistantMuted 用户本次是否对质量助手选择了「本次静音 / 隐藏」
     */
    fun build(
        live: TakeQualitySummary?,
        audio: CaptureAudioQualityAssessment?,
        durationMs: Long,
        deliberateSilence: Boolean,
        liveAssistantMuted: Boolean = live?.muted == true
    ): TakeReview {
        val effectiveSilence = deliberateSilence || audio?.silenceIntent == true
        val quietOnlyReview = audio != null &&
            audio.status == CaptureAudioQualityStatus.REVIEW &&
            audio.issues.isNotEmpty() &&
            audio.issues.all { it == CaptureAudioQualityIssue.LOW_LEVEL || it == CaptureAudioQualityIssue.LONG_SILENCE }
        val downgradedToSilence = effectiveSilence && audio != null &&
            (audio.status == CaptureAudioQualityStatus.NO_TRACK || quietOnlyReview)
        // 定格 / 延时等无画面摘要的静音合成：没有实拍画面结论可回顾，不因「静音空镜」再弹卡打扰。
        val silentComposite = live == null && deliberateSilence && audio?.status == CaptureAudioQualityStatus.SILENT_INTENDED

        var audioNeedsAttention = false
        var canMarkSilence = false
        val audioLine: String
        when {
            audio == null -> audioLine = "收音：正在检查…"
            downgradedToSilence -> audioLine = "收音：静音录制，已按创作选择保留"
            silentComposite -> audioLine = "收音：静音合成，已按创作选择保留"
            audio.status == CaptureAudioQualityStatus.OK -> audioLine = "收音：正常"
            audio.status == CaptureAudioQualityStatus.SHORT_CLIP -> audioLine = "收音：片段较短，未做收音判断"
            audio.status == CaptureAudioQualityStatus.SILENT_INTENDED -> {
                audioLine = "收音：静音空镜，已按静音意图保留"
                audioNeedsAttention = true
            }
            audio.status == CaptureAudioQualityStatus.NO_TRACK -> {
                audioLine = "收音：未检测到音轨，可试听或重拍"
                audioNeedsAttention = true
                canMarkSilence = audio.canMarkSilenceIntent
            }
            audio.status == CaptureAudioQualityStatus.READ_FAILED -> {
                audioLine = "收音：读取失败，本次未判断；可试听确认"
                audioNeedsAttention = true
            }
            audio.status == CaptureAudioQualityStatus.REVIEW -> {
                val primary = audio.issues.maxByOrNull { issueRank(it) }
                audioLine = when (primary) {
                    CaptureAudioQualityIssue.NEAR_FULL_SCALE -> "收音：接近满幅，可能破音，建议重拍"
                    CaptureAudioQualityIssue.LONG_SILENCE -> "收音：有较长静音，建议试听确认"
                    CaptureAudioQualityIssue.LOW_LEVEL -> "收音：声音偏小，建议试听或靠近说话人重拍"
                    else -> "收音：需要复听确认"
                }
                audioNeedsAttention = true
                canMarkSilence = audio.canMarkSilenceIntent
            }
            else -> audioLine = "收音：需要复听确认"
        }

        val liveVisual = live?.visualConfirmedIssues.orEmpty()
        val topVisual = liveVisual.maxByOrNull { it.priority }
        val visualNeedsAttention = topVisual != null && !liveAssistantMuted
        val visualLine = when {
            live == null || live.sampledFrames == 0 -> "画面：未采集到足够指标"
            liveAssistantMuted && liveVisual.isNotEmpty() -> "画面：已按你的选择不再提示"
            topVisual != null -> {
                val shown = live.tipCounts[topVisual] ?: 0
                if (shown > 0) "画面：${topVisual.label}（提示 $shown 次）" else "画面：${topVisual.label}"
            }
            else -> "画面：未见明显问题"
        }

        val show = audioNeedsAttention || visualNeedsAttention
        val durationText = if (durationMs > 0L) {
            "（${String.format(Locale.US, "%.1f", durationMs.coerceAtLeast(0L) / 1000.0)} 秒）"
        } else {
            ""
        }
        return TakeReview(
            show = show,
            title = if (show) "本段已保存$durationText，可试听 / 保留 / 重拍" else "本段已保存$durationText",
            visualLine = visualLine,
            audioLine = audioLine,
            audioDetail = if (audioNeedsAttention) audio?.detail?.takeIf { it.isNotBlank() } else null,
            canMarkSilenceIntent = canMarkSilence && !downgradedToSilence,
            deliberateSilence = effectiveSilence,
            audioNeedsAttention = audioNeedsAttention,
            visualNeedsAttention = visualNeedsAttention
        )
    }

    /** 收音原因严重度：接近满幅 > 长静音 > 低电平。 */
    private fun issueRank(issue: CaptureAudioQualityIssue): Int = when (issue) {
        CaptureAudioQualityIssue.NEAR_FULL_SCALE -> 3
        CaptureAudioQualityIssue.LONG_SILENCE -> 2
        CaptureAudioQualityIssue.LOW_LEVEL -> 1
        else -> 0
    }
}
