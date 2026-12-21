package com.cuelens.app.jumpcut

/**
 * 自动静音剪除 / 气口压缩配置（纯端侧 RMS 能量检测，非 AI 模型）。
 */
data class JumpCutConfig(
    val minSilenceMs: Long = 600L,
    val paddingMs: Long = 120L,
    val silenceRmsThreshold: Float = 420f,
    val minKeepSegmentMs: Long = 450L
)

/**
 * 保留的有效说话区间（毫秒，相对于原始素材）。
 */
data class KeepSegment(
    val startMs: Long,
    val endMs: Long
) {
    val durationMs: Long get() = (endMs - startMs).coerceAtLeast(0L)
}

/**
 * 单段素材的静音剪除预览计划。
 */
data class ClipJumpCutPlan(
    val clipId: Long,
    val originalDurationMs: Long,
    val keepSegments: List<KeepSegment>,
    val removedPauseCount: Int,
    val estimatedSavedMs: Long,
    val skippedLocked: Boolean = false,
    val reason: String = ""
) {
    val hasChanges: Boolean get() = !skippedLocked && removedPauseCount > 0 && estimatedSavedMs > 0L
}

data class JumpCutProjectSummary(
    val plans: List<ClipJumpCutPlan>,
    val affectedClipCount: Int,
    val lockedSkippedCount: Int,
    val totalSavedMs: Long,
    val totalRemovedPauses: Int
)
