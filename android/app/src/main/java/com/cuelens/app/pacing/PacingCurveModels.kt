package com.cuelens.app.pacing

/**
 * 波谷一键修复动作。
 */
enum class PacingFixAction(val label: String) {
    SPEED_UP_125("1.25x 提速"),
    TRIM_TAIL("裁短 20%"),
    JUMP_TO_CLIP("跳到该段")
}

/**
 * 节奏心电图单个时间采样点（全部字段归一化至 0f..1f）。
 */
data class PacingPoint(
    val timeMs: Long,
    val cutRateNorm: Float,
    val audioEnergyNorm: Float,
    val visualMotionNorm: Float,
    val compositeScore: Float
)

/**
 * 拖沓低谷段（节奏与能量持续偏低，可一键修复）。
 */
data class PacingValley(
    val id: Int,
    val clipId: Long,
    val clipTitle: String,
    val startMs: Long,
    val endMs: Long,
    val avgEnergy: Float,
    val suggestedAction: PacingFixAction,
    val reason: String,
    val isUserLocked: Boolean
)

/**
 * 节奏高潮点。
 */
data class PacingPeak(
    val clipId: Long,
    val atMs: Long,
    val peakScore: Float,
    val label: String
)

/**
 * 全片「节奏 × 情绪」分析报告（纯波形与时间线规则计算，非 AI 模型）。
 */
data class PacingCurveReport(
    val points: List<PacingPoint>,
    val valleys: List<PacingValley>,
    val peaks: List<PacingPeak>,
    val totalDurationMs: Long,
    val rhythmScore: Int,
    val summaryText: String
)
