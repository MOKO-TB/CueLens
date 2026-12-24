package com.cuelens.app.movement

/**
 * 运镜类型（基于陀螺仪角速度 + 线性加速度的规则识别，非 AI 模型）。
 */
enum class MovementType(
    val label: String,
    val targetSpeed: Float,
    val tolerance: Float
) {
    STATIC("静止", 0.0f, 0.09f),
    PAN("横摇", 0.34f, 0.17f),
    TILT("俯仰", 0.25f, 0.13f),
    DOLLY_WALK("推拉/跟拍", 0.30f, 0.16f),
    ORBIT("环绕", 0.44f, 0.21f)
}

/**
 * 恒速走廊状态判定。
 */
enum class CorridorStatus(val label: String) {
    TOO_SLOW("偏慢"),
    SMOOTH_IN_CORRIDOR("恒速"),
    TOO_FAST("偏快"),
    JERKY("顿挫")
}

/**
 * 单次传感器采样帧（角速度单位 rad/s，线性加速度模长单位 g）。
 */
data class MovementSample(
    val timeMs: Long,
    val yawRate: Float,
    val pitchRate: Float,
    val rollRate: Float,
    val linearAccelG: Float,
    val estimatedFromAccelOnly: Boolean = false
) {
    val angularSpeed: Float
        get() = kotlin.math.sqrt(yawRate * yawRate + pitchRate * pitchRate + rollRate * rollRate)
}

/**
 * 实时运镜教练状态快照。
 */
data class MovementCoachState(
    val detectedType: MovementType = MovementType.STATIC,
    val currentSpeed: Float = 0f,
    val corridorMin: Float = 0f,
    val corridorMax: Float = 0.09f,
    val status: CorridorStatus = CorridorStatus.SMOOTH_IN_CORRIDOR,
    val smoothnessScore: Int = 100,
    val speedCurve: List<Float> = emptyList(),
    val hintText: String = "稳住机位，或缓慢横摇进入绿色走廊",
    val isJerkySpike: Boolean = false,
    val estimatedFromAccelOnly: Boolean = false
)

/**
 * 录制结束后的运镜摘要，用于写入片段备注标签（零 Room 迁移）。
 */
data class MovementClipSummary(
    val dominantType: MovementType,
    val smoothnessScore: Int,
    val inCorridorRatio: Float,
    val sampleCount: Int,
    val summaryTag: String
)
