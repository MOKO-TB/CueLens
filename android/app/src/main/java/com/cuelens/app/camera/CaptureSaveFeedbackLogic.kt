package com.cuelens.app.camera

import com.cuelens.app.ui.components.NleTimelineFormat

/** 一次保存后的简短反馈状态（不可变，便于连续保存时替换并单测）。 */
data class CaptureSaveFeedbackState(
    val sequence: Int,
    val consecutive: Int,
    val lastDurationMs: Long,
    val savedAtMs: Long,
    val totalClips: Int
)

/**
 * 录制保存后的简短反馈逻辑（任务卡 03，纯 Kotlin，可 JVM 单测）。
 *
 * - 每次保存只显示一条短反馈（约 1.8 秒后自动消失），不写入持久的场记横幅；
 * - 连续保存（距上次保存不超过 [CONSECUTIVE_WINDOW_MS]）合并计数为「已连续保存 N 段 · 最新 X.Xs」，
 *   后一条直接替换前一条，不会堆叠多条提示；
 * - 时长采用与预览 / 标尺一致的 [NleTimelineFormat.formatSeconds]（0.1s 四舍五入）。
 */
object CaptureSaveFeedbackLogic {

    const val DISPLAY_MS: Long = 1800L
    const val CONSECUTIVE_WINDOW_MS: Long = 10_000L

    fun afterSave(
        previous: CaptureSaveFeedbackState?,
        nowMs: Long,
        durationMs: Long,
        totalClips: Int
    ): CaptureSaveFeedbackState {
        val consecutive = if (previous != null && nowMs >= previous.savedAtMs &&
            nowMs - previous.savedAtMs <= CONSECUTIVE_WINDOW_MS
        ) {
            previous.consecutive + 1
        } else {
            1
        }
        return CaptureSaveFeedbackState(
            sequence = (previous?.sequence ?: 0) + 1,
            consecutive = consecutive,
            lastDurationMs = durationMs.coerceAtLeast(0L),
            savedAtMs = nowMs,
            totalClips = totalClips.coerceAtLeast(0)
        )
    }

    fun isVisible(state: CaptureSaveFeedbackState?, nowMs: Long): Boolean =
        state != null && nowMs >= state.savedAtMs && nowMs - state.savedAtMs < DISPLAY_MS

    fun message(state: CaptureSaveFeedbackState): String {
        val duration = NleTimelineFormat.formatSeconds(state.lastDurationMs)
        return if (state.consecutive <= 1) {
            "已保存 · $duration"
        } else {
            "已连续保存 ${state.consecutive} 段 · 最新 $duration"
        }
    }

    fun accessibilityMessage(state: CaptureSaveFeedbackState): String =
        "${message(state)}，项目共 ${state.totalClips} 段素材"
}
