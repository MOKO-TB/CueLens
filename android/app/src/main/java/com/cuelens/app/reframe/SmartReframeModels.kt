package com.cuelens.app.reframe

/**
 * 竖屏智能构图跟随模式（纯端侧主体重心 / 人脸框平滑，非生成式模型）。
 */
enum class ReframeMode(val label: String) {
    AUTO_SUBJECT("主体跟随"),
    CENTER("居中"),
    LEFT_THIRD("左三分"),
    RIGHT_THIRD("右三分")
}

data class ReframeFocusSample(
    val timeMs: Long,
    val centerXNorm: Float,
    val confidence: Float = 1.0f
)

data class ClipReframePlan(
    val clipId: Long,
    val mode: ReframeMode,
    val averageCenterX: Float,
    val translateXNorm: Float,
    val smoothedTrack: List<ReframeFocusSample>,
    val summary: String
)
