package com.cuelens.app.actioncut

/**
 * 估算的镜头主运动方向（基于运镜标签、景别规则与可选 SAD 帧差方向估计，非 AI 光流）。
 */
enum class MotionDirection(val label: String) {
    STATIC("静止"),
    PAN_HORIZONTAL("横摇/平移"),
    TILT_VERTICAL("俯仰/升降"),
    PUSH_PULL("推拉/跟拍"),
    ORBIT("环绕")
}

/**
 * 相邻两镜之间的动势衔接评估。
 */
data class ActionCutPair(
    val fromClipId: Long,
    val toClipId: Long,
    val fromLabel: String,
    val toLabel: String,
    val fromDirection: MotionDirection,
    val toDirection: MotionDirection,
    val continuityScore: Int,
    val isSmoothMatch: Boolean,
    val suggestedFromTrimEndMs: Long?,
    val suggestedToTrimStartMs: Long?,
    val canAutoTrimFrom: Boolean,
    val canAutoTrimTo: Boolean,
    val note: String
)

/**
 * 重排建议：将同向动势镜头相邻排列。
 */
data class ActionReorderSuggestion(
    val clipId: Long,
    val label: String,
    val direction: MotionDirection,
    val reason: String
)

/**
 * 动势顺剪全片分析报告（纯规则与运动代理，非 AI 模型）。
 */
data class ActionCutReport(
    val pairs: List<ActionCutPair>,
    val avgContinuityScore: Int,
    val reorderSuggestions: List<ActionReorderSuggestion>,
    val actionCutCandidateCount: Int,
    val summaryText: String
)
