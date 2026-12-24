package com.cuelens.app.movement

import kotlin.math.abs
import kotlin.math.sqrt

/**
 * 运镜手感教练 & 恒速走廊引擎（纯 Kotlin 传感器信号处理，非 AI 模型）。
 *
 * - 实时平滑角速度曲线（最多保留 48 个采样点）。
 * - 根据三轴角速度主分量与线性加速度识别 静止 / 横摇 / 俯仰 / 推拉跟拍 / 环绕。
 * - 动态计算恒速走廊 [targetSpeed - tolerance, targetSpeed + tolerance] 与顿挫尖峰。
 */
class CameraMovementEngine(
    private val maxCurveSamples: Int = MAX_CURVE_SAMPLES
) {
    companion object {
        const val MAX_CURVE_SAMPLES = 48
        private const val JERK_DELTA_THRESHOLD = 0.24f
        private const val MIN_SUMMARY_SAMPLES = 8
        private const val MAX_CHART_SPEED = 0.90f

        /** 将归一化速度映射到 0f..1f 供 Canvas 绘制。 */
        fun normalizeForChart(speedRadPerSec: Float): Float {
            return (speedRadPerSec / MAX_CHART_SPEED).coerceIn(0f, 1f)
        }

        /** 将运镜摘要安全追加到片段备注中（不覆盖原备注，避免重复标签）。 */
        fun appendSummaryTag(baseNote: String, summary: MovementClipSummary?): String {
            if (summary == null || summary.sampleCount < MIN_SUMMARY_SAMPLES) return baseNote
            val cleaned = baseNote
                .replace(Regex("\\[运镜·[^\\]]+\\]"), "")
                .trim()
            return if (cleaned.isEmpty()) summary.summaryTag else "$cleaned ${summary.summaryTag}"
        }

        /** 根据单帧采样识别当前运镜类型。 */
        fun classifyMovement(
            yawAbs: Float,
            pitchAbs: Float,
            rollAbs: Float,
            linearAccelG: Float,
            accelOnly: Boolean
        ): MovementType {
            val omega = sqrt(yawAbs * yawAbs + pitchAbs * pitchAbs + rollAbs * rollAbs)
            if (accelOnly) {
                return when {
                    linearAccelG < 0.045f -> MovementType.STATIC
                    linearAccelG < 0.14f -> MovementType.PAN
                    else -> MovementType.DOLLY_WALK
                }
            }
            if (omega < 0.09f && linearAccelG < 0.055f) {
                return MovementType.STATIC
            }
            // 环绕：同时具备明显偏航角速度与横向移动加速度
            if (yawAbs >= 0.20f && linearAccelG >= 0.09f && yawAbs >= pitchAbs * 1.15f) {
                return MovementType.ORBIT
            }
            // 推拉/跟拍：加速度主导且旋转相对较小
            if (linearAccelG >= 0.095f && linearAccelG * 3.0f >= omega) {
                return MovementType.DOLLY_WALK
            }
            // 横摇 vs 俯仰
            return if (pitchAbs > yawAbs * 1.2f && pitchAbs >= 0.08f) {
                MovementType.TILT
            } else if (yawAbs >= 0.08f) {
                MovementType.PAN
            } else {
                MovementType.DOLLY_WALK
            }
        }
    }

    private val rawCurve = ArrayDeque<Float>()
    private val typeCounts = mutableMapOf<MovementType, Int>()
    private var smoothedSpeed = 0f
    private var prevSmoothedSpeed = 0f
    private var lastSampleTimeMs = 0L
    private var totalSamples = 0
    private var inCorridorCount = 0
    private var jerkCount = 0
    private var accelOnlySeen = false

    fun reset() {
        rawCurve.clear()
        typeCounts.clear()
        smoothedSpeed = 0f
        prevSmoothedSpeed = 0f
        lastSampleTimeMs = 0L
        totalSamples = 0
        inCorridorCount = 0
        jerkCount = 0
        accelOnlySeen = false
    }

    fun pushSample(sample: MovementSample): MovementCoachState {
        if (sample.estimatedFromAccelOnly) accelOnlySeen = true
        val rawSpeed = if (sample.estimatedFromAccelOnly) {
            (sample.linearAccelG * 2.2f).coerceIn(0f, 1.5f)
        } else {
            sample.angularSpeed.coerceIn(0f, 2.0f)
        }

        // 低通滤波减少传感器底噪抖动
        smoothedSpeed = if (totalSamples == 0) {
            rawSpeed
        } else {
            smoothedSpeed * 0.62f + rawSpeed * 0.38f
        }
        val deltaSpeed = if (totalSamples == 0) 0f else abs(smoothedSpeed - prevSmoothedSpeed)
        val dtSec = if (lastSampleTimeMs in 1 until sample.timeMs) {
            ((sample.timeMs - lastSampleTimeMs) / 1000f).coerceIn(0.02f, 0.5f)
        } else {
            0.08f
        }
        val jerkRate = deltaSpeed / dtSec * 0.08f
        val isJerky = totalSamples >= 2 && jerkRate >= JERK_DELTA_THRESHOLD

        val detected = classifyMovement(
            yawAbs = abs(sample.yawRate),
            pitchAbs = abs(sample.pitchRate),
            rollAbs = abs(sample.rollRate),
            linearAccelG = sample.linearAccelG,
            accelOnly = sample.estimatedFromAccelOnly
        )

        val cMin = (detected.targetSpeed - detected.tolerance).coerceAtLeast(0f)
        val cMax = detected.targetSpeed + detected.tolerance

        val status = when {
            isJerky -> CorridorStatus.JERKY
            detected == MovementType.STATIC && smoothedSpeed <= cMax -> CorridorStatus.SMOOTH_IN_CORRIDOR
            smoothedSpeed < cMin -> CorridorStatus.TOO_SLOW
            smoothedSpeed > cMax -> CorridorStatus.TOO_FAST
            else -> CorridorStatus.SMOOTH_IN_CORRIDOR
        }

        totalSamples++
        if (status == CorridorStatus.SMOOTH_IN_CORRIDOR) inCorridorCount++
        if (status == CorridorStatus.JERKY) jerkCount++
        typeCounts[detected] = (typeCounts[detected] ?: 0) + 1

        rawCurve.addLast(smoothedSpeed)
        while (rawCurve.size > maxCurveSamples) {
            rawCurve.removeFirst()
        }

        prevSmoothedSpeed = smoothedSpeed
        lastSampleTimeMs = sample.timeMs

        val score = computeSmoothnessScore()
        val hint = buildHint(detected, status, sample.estimatedFromAccelOnly)

        return MovementCoachState(
            detectedType = detected,
            currentSpeed = smoothedSpeed,
            corridorMin = cMin,
            corridorMax = cMax,
            status = status,
            smoothnessScore = score,
            speedCurve = rawCurve.toList(),
            hintText = hint,
            isJerkySpike = isJerky,
            estimatedFromAccelOnly = sample.estimatedFromAccelOnly
        )
    }

    fun buildSummary(): MovementClipSummary? {
        if (totalSamples < MIN_SUMMARY_SAMPLES) return null
        val nonStatic = typeCounts.filterKeys { it != MovementType.STATIC }
        val dominant = if (nonStatic.values.sum() >= totalSamples * 0.25f && nonStatic.isNotEmpty()) {
            nonStatic.maxByOrNull { it.value }?.key ?: MovementType.STATIC
        } else {
            typeCounts.maxByOrNull { it.value }?.key ?: MovementType.STATIC
        }
        val ratio = (inCorridorCount.toFloat() / totalSamples).coerceIn(0f, 1f)
        val score = computeSmoothnessScore()
        val tag = "[运镜·${dominant.label}·丝滑${score}]"
        return MovementClipSummary(
            dominantType = dominant,
            smoothnessScore = score,
            inCorridorRatio = ratio,
            sampleCount = totalSamples,
            summaryTag = tag
        )
    }

    private fun computeSmoothnessScore(): Int {
        if (totalSamples == 0) return 100
        val corridorRatio = inCorridorCount.toFloat() / totalSamples
        val jerkRatio = jerkCount.toFloat() / totalSamples
        val variancePenalty = computeRecentVariancePenalty()
        val raw = 100f * (0.65f * corridorRatio + 0.35f) - jerkRatio * 48f - variancePenalty * 22f
        return raw.toInt().coerceIn(0, 100)
    }

    private fun computeRecentVariancePenalty(): Float {
        if (rawCurve.size < 4) return 0f
        val mean = rawCurve.average().toFloat()
        val varSum = rawCurve.sumOf { ((it - mean) * (it - mean)).toDouble() }.toFloat() / rawCurve.size
        return (sqrt(varSum) / 0.35f).coerceIn(0f, 1f)
    }

    private fun buildHint(type: MovementType, status: CorridorStatus, accelOnly: Boolean): String {
        val base = when (status) {
            CorridorStatus.SMOOTH_IN_CORRIDOR -> when (type) {
                MovementType.STATIC -> "机位稳健，画面干净"
                else -> "${type.label}进入恒速走廊，继续保持"
            }
            CorridorStatus.TOO_FAST -> "${type.label}偏快，放慢手腕与步伐"
            CorridorStatus.TOO_SLOW -> "${type.label}偏慢，轻推保持连贯"
            CorridorStatus.JERKY -> "检测到顿挫，收肘贴身匀速移动"
        }
        return if (accelOnly) "$base（加速度估算）" else base
    }
}
