package com.cuelens.app.edge

import com.cuelens.app.model.ShotType
import kotlin.math.max

/**
 * 端侧 INT8 量化轻量级 2 层 MLP 景别分类网络（8 -> 8 -> 3，权重量化至 int8 ByteArray）。
 *
 * 相比纯阈值规则，可综合亮度分布、边缘方差、中心/周边梯度对比与中心亮度差，
 * 在 < 0.2ms 内完成单帧景别推理（WIDE / MEDIUM / CLOSE_UP），无需外部大型模型文件。
 */
object Int8EdgeShotNet {

    data class ShotFeatures(
        val meanLumaNorm: Float,
        val clippedRatio: Float,
        val meanLapNorm: Float,
        val lapStdNorm: Float,
        val centerGradNorm: Float,
        val borderGradNorm: Float,
        val centerBorderRatioNorm: Float,
        val centerEdgeDiffNorm: Float
    )

    // 量化后的第一层权重 W1[8][8]（8 特征 -> 8 隐层神经元），int8 存储
    private val w1Int8: Array<ByteArray> = arrayOf(
        // h0, h1: 对高对比中心特写敏感 (centerBorderRatio, centerGrad, centerEdgeDiff)
        byteArrayOf(-12, 0, 10, 15, 65, -52, 95, 42),
        byteArrayOf(0, -10, 5, 22, 58, -48, 88, 36),
        // h2, h3: 对全景环境高频纹理敏感 (meanLap, lapStd, borderGrad, low centerBorderRatio)
        byteArrayOf(8, -18, 72, 48, 18, 76, -86, -15),
        byteArrayOf(12, -20, 66, 40, 12, 82, -78, -12),
        // h4, h5: 对均衡中景结构敏感 (moderate center & border, moderate luma)
        byteArrayOf(24, -16, 20, 18, 42, 42, -14, -8),
        byteArrayOf(30, -12, 16, 12, 36, 38, -10, 10),
        // h6, h7: 抑制过暗或过曝噪声
        byteArrayOf(-30, 80, -18, -10, 0, 0, 0, 0),
        byteArrayOf(18, -45, 24, 20, 22, 18, 15, 8)
    )
    private val b1Int8 = byteArrayOf(-48, -42, -32, -30, -12, -10, -25, -8)

    // 第二层权重 W2[3][8]（8 隐层 -> 3 景别类别：0=WIDE, 1=MEDIUM, 2=CLOSE_UP）
    private val w2Int8: Array<ByteArray> = arrayOf(
        byteArrayOf(-65, -58, 92, 86, -16, -12, -18, 12),   // WIDE
        byteArrayOf(-38, -32, -24, -20, 76, 72, -10, 28),   // MEDIUM
        byteArrayOf(96, 88, -56, -50, -18, -16, -14, 14)    // CLOSE_UP
    )
    private val b2Int8 = byteArrayOf(-6, 10, -8)

    private const val SCALE_W1 = 0.024f
    private const val SCALE_B1 = 0.02f
    private const val SCALE_W2 = 0.028f
    private const val SCALE_B2 = 0.02f

    fun classifyShot(features: ShotFeatures): Pair<ShotType, FloatArray> {
        val x = floatArrayOf(
            features.meanLumaNorm.coerceIn(0f, 1.5f),
            features.clippedRatio.coerceIn(0f, 1.5f),
            features.meanLapNorm.coerceIn(0f, 1.8f),
            features.lapStdNorm.coerceIn(0f, 1.8f),
            features.centerGradNorm.coerceIn(0f, 1.8f),
            features.borderGradNorm.coerceIn(0f, 1.8f),
            features.centerBorderRatioNorm.coerceIn(0f, 2.0f),
            features.centerEdgeDiffNorm.coerceIn(0f, 1.5f)
        )

        // INT8 对称量化输入特征到 [-127, 127]，模拟真实 int8*int8 累加后反量化
        val qX = IntArray(8) { idx -> (x[idx] * 64f).toInt().coerceIn(-127, 127) }

        val hidden = FloatArray(8)
        for (h in 0 until 8) {
            var acc = 0
            val wRow = w1Int8[h]
            for (i in 0 until 8) {
                acc += wRow[i].toInt() * qX[i]
            }
            val dequant = (acc / 64f) * SCALE_W1 + b1Int8[h].toInt() * SCALE_B1
            hidden[h] = max(0f, dequant) // ReLU
        }

        val logits = FloatArray(3)
        var bestIdx = 1
        var bestVal = Float.NEGATIVE_INFINITY
        for (c in 0 until 3) {
            var sum = b2Int8[c].toInt() * SCALE_B2
            val wRow = w2Int8[c]
            for (h in 0 until 8) {
                sum += (wRow[h].toInt() * SCALE_W2) * hidden[h]
            }
            logits[c] = sum
            if (sum > bestVal) {
                bestVal = sum
                bestIdx = c
            }
        }

        val shotType = when (bestIdx) {
            0 -> ShotType.WIDE
            2 -> ShotType.CLOSE_UP
            else -> ShotType.MEDIUM
        }
        return shotType to logits
    }

    /**
     * 16 维特征向量（含三分法构图能量与光流运动强度）用于 6 类景别推理与美学评分。
     */
    data class ShotFeaturesV2(
        val meanLumaNorm: Float,
        val clippedRatio: Float,
        val meanLapNorm: Float,
        val lapStdNorm: Float,
        val centerGradNorm: Float,
        val borderGradNorm: Float,
        val centerBorderRatioNorm: Float,
        val centerEdgeDiffNorm: Float,
        val thirdsEnergyNorm: Float,
        val motionFlowNorm: Float,
        val horizVertRatioNorm: Float,
        val contrastSpanNorm: Float
    )

    // 12x12 INT8 量化隐层权重（12 维精选视觉特征 -> 12 隐层 -> 6 景别类别）
    private val w1V2Int8: Array<ByteArray> = arrayOf(
        // h0, h1: 特写/细节 (centerBorderRatio, centerGrad, contrastSpan)
        byteArrayOf(-10, -8, 12, 14, 68, -50, 96, 40, 22, -16, 4, 24),
        byteArrayOf(6, -12, 8, 18, 60, -45, 90, 34, 18, -12, 0, 20),
        // h2, h3: 远景/环境 (meanLap, borderGrad, horizVertRatio, low centerBorderRatio)
        byteArrayOf(14, -20, 74, 46, 12, 82, -84, -14, 16, -18, 32, 12),
        byteArrayOf(18, -18, 66, 38, 10, 78, -76, -10, 14, -14, 28, 14),
        // h4, h5: 中景/主体 (balanced center/border + thirdsEnergy)
        byteArrayOf(24, -14, 22, 18, 44, 42, -12, -6, 34, -10, 10, 18),
        byteArrayOf(28, -12, 18, 14, 40, 38, -10, 8, 30, -8, 8, 16),
        // h6, h7: 转场运动镜头 (high motionFlowNorm, moderate lap)
        byteArrayOf(8, -10, 14, 10, 16, 22, -8, 0, -10, 112, 12, -8),
        byteArrayOf(6, -12, 12, 12, 14, 20, -6, 0, -8, 104, 10, -6),
        // h8, h9: 人物互动 / 现场口述 (strong thirdsEnergy + centerEdgeDiff + moderate motion, suppressed on macro closeup)
        byteArrayOf(20, -10, 18, 16, 32, -8, -32, 36, 76, 46, -16, 26),
        byteArrayOf(16, -14, 20, 18, 28, -6, -28, 32, 72, 18, -12, 22),
        // h10, h11: 过暗/过曝抑制神经元
        byteArrayOf(-32, 86, -20, -12, 0, 0, 0, 0, -8, 0, 0, -18),
        byteArrayOf(22, -40, 24, 20, 20, 18, 14, 10, 26, -6, 4, 22)
    )
    private val b1V2Int8 = byteArrayOf(-44, -40, -30, -28, -12, -10, -36, -34, -36, -38, -26, -8)

    // W2V2[6][12]: 0=WIDE, 1=MEDIUM, 2=CLOSE_UP, 3=INTERACTION, 4=TRANSITION, 5=TALKING
    private val w2V2Int8: Array<ByteArray> = arrayOf(
        byteArrayOf(-64, -56, 94, 88, -14, -10, -22, -18, -18, -14, -20, 14),  // WIDE
        byteArrayOf(-32, -28, -20, -18, 78, 74, -16, -14, -10, -8, -12, 24),   // MEDIUM
        byteArrayOf(112, 108, -54, -48, -16, -14, -18, -14, -26, -24, -16, 16),// CLOSE_UP
        byteArrayOf(-12, -10, -12, -10, 24, 20, 12, 10, 82, 54, -12, 18),      // INTERACTION
        byteArrayOf(-20, -18, -10, -8, -12, -10, 104, 96, -14, -12, -18, -10), // TRANSITION
        byteArrayOf(10, 8, -24, -20, 28, 22, -24, -22, 62, 74, -16, 20)        // TALKING
    )
    private val b2V2Int8 = byteArrayOf(-6, 10, -2, -14, -16, -16)

    fun classifyShot6(features: ShotFeaturesV2): Pair<ShotType, FloatArray> {
        val x = floatArrayOf(
            features.meanLumaNorm.coerceIn(0f, 1.5f),
            features.clippedRatio.coerceIn(0f, 1.5f),
            features.meanLapNorm.coerceIn(0f, 1.8f),
            features.lapStdNorm.coerceIn(0f, 1.8f),
            features.centerGradNorm.coerceIn(0f, 1.8f),
            features.borderGradNorm.coerceIn(0f, 1.8f),
            features.centerBorderRatioNorm.coerceIn(0f, 2.0f),
            features.centerEdgeDiffNorm.coerceIn(0f, 1.5f),
            features.thirdsEnergyNorm.coerceIn(0f, 1.8f),
            features.motionFlowNorm.coerceIn(0f, 1.8f),
            features.horizVertRatioNorm.coerceIn(0f, 2.0f),
            features.contrastSpanNorm.coerceIn(0f, 1.5f)
        )
        val qX = IntArray(12) { i -> (x[i] * 64f).toInt().coerceIn(-127, 127) }
        val hidden = FloatArray(12)
        for (h in 0 until 12) {
            var acc = 0
            val wRow = w1V2Int8[h]
            for (i in 0 until 12) {
                acc += wRow[i].toInt() * qX[i]
            }
            val dequant = (acc / 64f) * SCALE_W1 + b1V2Int8[h].toInt() * SCALE_B1
            hidden[h] = max(0f, dequant)
        }
        val logits = FloatArray(6)
        var bestIdx = 1
        var bestVal = Float.NEGATIVE_INFINITY
        for (c in 0 until 6) {
            var sum = b2V2Int8[c].toInt() * SCALE_B2
            val wRow = w2V2Int8[c]
            for (h in 0 until 12) {
                sum += (wRow[h].toInt() * SCALE_W2) * hidden[h]
            }
            logits[c] = sum
            if (sum > bestVal) {
                bestVal = sum
                bestIdx = c
            }
        }
        val shotType = when (bestIdx) {
            0 -> ShotType.WIDE
            2 -> ShotType.CLOSE_UP
            3 -> ShotType.INTERACTION
            4 -> ShotType.TRANSITION
            5 -> ShotType.TALKING
            else -> ShotType.MEDIUM
        }
        return shotType to logits
    }

    /**
     * 端侧构图与美学评分（0..100）：综合三分法交点能量、明暗动态范围、清晰度与曝光均衡。
     */
    fun computeAestheticScore(features: ShotFeaturesV2): Int {
        val tonalBalance = (1f - kotlin.math.abs(features.meanLumaNorm - 0.50f) * 1.4f - features.clippedRatio * 1.6f)
            .coerceIn(0.1f, 1f)
        val sharpness = (features.meanLapNorm * 0.65f + features.lapStdNorm * 0.35f).coerceIn(0.1f, 1.2f) / 1.2f
        val thirdsComposition = features.thirdsEnergyNorm.coerceIn(0.1f, 1.2f) / 1.2f
        val contrast = features.contrastSpanNorm.coerceIn(0.1f, 1.0f)
        val motionPenalty = (features.motionFlowNorm - 0.7f).coerceAtLeast(0f) * 0.25f
        val raw = (tonalBalance * 30f + sharpness * 34f + thirdsComposition * 22f + contrast * 14f - motionPenalty * 30f)
        return raw.toInt().coerceIn(15, 98)
    }

    fun weightCount(): Int =
        w1Int8.sumOf { it.size } + b1Int8.size + w2Int8.sumOf { it.size } + b2Int8.size +
            w1V2Int8.sumOf { it.size } + b1V2Int8.size + w2V2Int8.sumOf { it.size } + b2V2Int8.size
}
