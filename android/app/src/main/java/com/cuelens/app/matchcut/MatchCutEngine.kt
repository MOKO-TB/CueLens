package com.cuelens.app.matchcut

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * 幽灵叠影接镜核心引擎（纯 Kotlin 3×3 Sobel 边缘检测 + 加权质心对齐评估，零外部依赖）。
 */
object MatchCutEngine {
    const val ALIGNED_THRESHOLD = 78
    private const val DEFAULT_EDGE_THRESHOLD = 0.18f
    private const val SOBEL_MAX_NORM = 1020f // 4 * 255 approximate max single-axis response

    /**
     * 对 0..255 灰度亮度数组执行 3×3 Sobel 梯度提取，返回 0..1 的归一化边缘强度数组。
     */
    fun extractEdgeMask(
        grayLuma: IntArray,
        width: Int,
        height: Int,
        threshold: Float = DEFAULT_EDGE_THRESHOLD
    ): FloatArray {
        val total = width * height
        if (width < 3 || height < 3 || grayLuma.size < total) {
            return FloatArray(total.coerceAtLeast(0))
        }
        val out = FloatArray(total)
        val clampedThreshold = threshold.coerceIn(0.02f, 0.95f)
        for (y in 1 until height - 1) {
            val rowAbove = (y - 1) * width
            val rowMid = y * width
            val rowBelow = (y + 1) * width
            for (x in 1 until width - 1) {
                val p00 = grayLuma[rowAbove + x - 1].coerceIn(0, 255)
                val p01 = grayLuma[rowAbove + x].coerceIn(0, 255)
                val p02 = grayLuma[rowAbove + x + 1].coerceIn(0, 255)
                val p10 = grayLuma[rowMid + x - 1].coerceIn(0, 255)
                val p12 = grayLuma[rowMid + x + 1].coerceIn(0, 255)
                val p20 = grayLuma[rowBelow + x - 1].coerceIn(0, 255)
                val p21 = grayLuma[rowBelow + x].coerceIn(0, 255)
                val p22 = grayLuma[rowBelow + x + 1].coerceIn(0, 255)

                val gx = -p00 + p02 - 2 * p10 + 2 * p12 - p20 + p22
                val gy = -p00 - 2 * p01 - p02 + p20 + 2 * p21 + p22
                val mag = sqrt((gx * gx + gy * gy).toFloat()) / SOBEL_MAX_NORM
                val normalized = mag.coerceIn(0f, 1f)
                out[rowMid + x] = if (normalized >= clampedThreshold) {
                    ((normalized - clampedThreshold) / (1f - clampedThreshold)).coerceIn(0f, 1f)
                } else {
                    0f
                }
            }
        }
        return out
    }

    /**
     * 基于灰度图构建尾帧边缘轮廓模板与加权质心。
     */
    fun buildTemplate(
        clipId: Long,
        grayLuma: IntArray,
        width: Int,
        height: Int,
        label: String = "上一镜尾帧",
        edgeThreshold: Float = DEFAULT_EDGE_THRESHOLD
    ): MatchCutTemplate {
        val edgeMask = extractEdgeMask(grayLuma, width, height, edgeThreshold)
        var sumW = 0f
        var sumX = 0f
        var sumY = 0f
        var activeCount = 0
        val denomW = (width - 1).coerceAtLeast(1).toFloat()
        val denomH = (height - 1).coerceAtLeast(1).toFloat()

        for (y in 0 until height) {
            val rowOffset = y * width
            for (x in 0 until width) {
                val w = edgeMask[rowOffset + x]
                if (w > 0f) {
                    sumW += w
                    sumX += w * (x / denomW)
                    sumY += w * (y / denomH)
                    activeCount++
                }
            }
        }

        val cx = if (sumW > 0f) (sumX / sumW).coerceIn(0f, 1f) else 0.5f
        val cy = if (sumW > 0f) (sumY / sumW).coerceIn(0f, 1f) else 0.5f
        val coverage = if (edgeMask.isNotEmpty()) activeCount.toFloat() / edgeMask.size else 0f

        return MatchCutTemplate(
            clipId = clipId,
            width = width,
            height = height,
            edgeMask = edgeMask,
            centroidX = cx,
            centroidY = cy,
            coverageRatio = coverage.coerceIn(0f, 1f),
            label = label
        )
    }

    /**
     * 将实时构图主体中心（或画幅占比）与上一镜尾帧模板对比，给出对齐分与微调方向。
     */
    fun computeAlignment(
        template: MatchCutTemplate,
        currentSubjectCenterX: Float,
        currentSubjectCenterY: Float,
        currentCoverageRatio: Float? = null
    ): MatchCutAlignment {
        val dx = template.centroidX - currentSubjectCenterX.coerceIn(0f, 1f)
        val dy = template.centroidY - currentSubjectCenterY.coerceIn(0f, 1f)
        val dist = hypot(dx, dy)
        val posScore = (1f - (dist / 0.45f)).coerceIn(0f, 1f) * 100f
        val finalScore = if (currentCoverageRatio != null && template.coverageRatio > 0.01f) {
            val ratioDiff = abs(template.coverageRatio - currentCoverageRatio.coerceIn(0f, 1f))
            val covScore = (1f - (ratioDiff / 0.25f)).coerceIn(0f, 1f) * 100f
            (posScore * 0.80f + covScore * 0.20f).roundToInt().coerceIn(0, 100)
        } else {
            posScore.roundToInt().coerceIn(0, 100)
        }
        val isAligned = finalScore >= ALIGNED_THRESHOLD
        val guidance = buildGuidance(dx, dy, isAligned)
        return MatchCutAlignment(
            score = finalScore,
            dxNorm = dx,
            dyNorm = dy,
            isAligned = isAligned,
            guidanceText = guidance
        )
    }

    /**
     * 直接对比两张同尺寸边缘掩膜（加权质心 + 二值边缘 IoU 融合评分）。
     */
    fun computeAlignmentFromMasks(
        template: MatchCutTemplate,
        currentMask: FloatArray
    ): MatchCutAlignment {
        if (currentMask.size != template.edgeMask.size || template.width <= 0 || template.height <= 0) {
            return MatchCutAlignment(
                score = 0,
                dxNorm = 0f,
                dyNorm = 0f,
                isAligned = false,
                guidanceText = "等待同比例取景画面"
            )
        }
        var sumW = 0f
        var sumX = 0f
        var sumY = 0f
        var intersect = 0
        var union = 0
        val denomW = (template.width - 1).coerceAtLeast(1).toFloat()
        val denomH = (template.height - 1).coerceAtLeast(1).toFloat()

        for (y in 0 until template.height) {
            val rowOffset = y * template.width
            for (x in 0 until template.width) {
                val idx = rowOffset + x
                val tVal = template.edgeMask[idx]
                val cVal = currentMask[idx]
                val tOn = tVal > 0.05f
                val cOn = cVal > 0.05f
                if (tOn && cOn) intersect++
                if (tOn || cOn) union++
                if (cVal > 0f) {
                    sumW += cVal
                    sumX += cVal * (x / denomW)
                    sumY += cVal * (y / denomH)
                }
            }
        }
        val curCx = if (sumW > 0f) (sumX / sumW).coerceIn(0f, 1f) else 0.5f
        val curCy = if (sumW > 0f) (sumY / sumW).coerceIn(0f, 1f) else 0.5f
        val dx = template.centroidX - curCx
        val dy = template.centroidY - curCy
        val dist = hypot(dx, dy)
        val posScore = (1f - (dist / 0.45f)).coerceIn(0f, 1f) * 100f
        val iouScore = if (union > 0) (intersect.toFloat() / union) * 100f else 0f
        val score = (iouScore * 0.55f + posScore * 0.45f).roundToInt().coerceIn(0, 100)
        val isAligned = score >= ALIGNED_THRESHOLD
        return MatchCutAlignment(
            score = score,
            dxNorm = dx,
            dyNorm = dy,
            isAligned = isAligned,
            guidanceText = buildGuidance(dx, dy, isAligned)
        )
    }

    private fun buildGuidance(dx: Float, dy: Float, isAligned: Boolean): String {
        if (isAligned) return "已对齐，可按快门接镜"
        val horiz = when {
            dx > 0.07f -> "向右微移"
            dx < -0.07f -> "向左微移"
            else -> ""
        }
        val vert = when {
            dy > 0.07f -> "向下微压"
            dy < -0.07f -> "向上微抬"
            else -> ""
        }
        return when {
            horiz.isNotEmpty() && vert.isNotEmpty() -> "$horiz · $vert"
            horiz.isNotEmpty() -> horiz
            vert.isNotEmpty() -> vert
            else -> "接近重合，微调保持稳定"
        }
    }
}
