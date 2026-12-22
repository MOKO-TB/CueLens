package com.cuelens.app.reframe

import kotlin.math.abs

/**
 * 竖屏智能构图跟随引擎（纯 Kotlin 阻尼平滑 + 安全裁切窗口夹取，零外部依赖）。
 */
object SmartReframeEngine {
    const val DEFAULT_SMOOTH_ALPHA = 0.28f
    const val DEFAULT_DEADBAND = 0.03f

    /**
     * 对主体横向重心序列执行死区阻尼 + 指数平滑，避免画面跟随抖动。
     */
    fun smoothFocusTrack(
        samples: List<ReframeFocusSample>,
        alpha: Float = DEFAULT_SMOOTH_ALPHA,
        deadband: Float = DEFAULT_DEADBAND
    ): List<ReframeFocusSample> {
        if (samples.isEmpty()) return emptyList()
        val ordered = samples.sortedBy { it.timeMs }
        val safeAlpha = alpha.coerceIn(0.05f, 1.0f)
        val out = ArrayList<ReframeFocusSample>(ordered.size)
        var current = ordered.first().centerXNorm.coerceIn(0f, 1f)
        out += ordered.first().copy(centerXNorm = current)

        for (i in 1 until ordered.size) {
            val s = ordered[i]
            val target = s.centerXNorm.coerceIn(0f, 1f)
            val delta = target - current
            if (abs(delta) > deadband && s.confidence >= 0.2f) {
                current = (current + delta * safeAlpha * s.confidence.coerceIn(0.2f, 1f)).coerceIn(0f, 1f)
            }
            out += s.copy(centerXNorm = current)
        }
        return out
    }

    /**
     * 计算横屏/宽屏素材裁切为目标画幅（如 9:16、3:4）时的安全水平平移量（OpenGL NDC，范围 -maxPan..+maxPan）。
     * 当目标画幅宽于或等于源画幅时返回 0（无水平裁切余量）。
     */
    fun computeMaxHorizontalPan(sourceAspect: Float, targetAspect: Float): Float {
        if (sourceAspect <= 0f || targetAspect <= 0f || sourceAspect <= targetAspect) return 0f
        val excessRatio = (sourceAspect / targetAspect) - 1f
        return (excessRatio / (sourceAspect / targetAspect)).coerceIn(0f, 0.72f)
    }

    fun computeTranslateXForCenter(
        centerXNorm: Float,
        sourceAspect: Float,
        targetAspect: Float
    ): Float {
        val maxPan = computeMaxHorizontalPan(sourceAspect, targetAspect)
        if (maxPan <= 0f) return 0f
        // centerXNorm < 0.5 -> 主体偏左 -> 画面向右平移(+)，反之向左(-)
        val desired = (0.5f - centerXNorm.coerceIn(0f, 1f)) * 2f * maxPan
        return desired.coerceIn(-maxPan, maxPan)
    }

    /**
     * 基于灰度图横向 Sobel 梯度能量估计主体水平重心（0..1，纯 Kotlin 可 JVM 单测）。
     * 画面平坦无明显边缘时回落到 0.5f。
     */
    fun computeSubjectCenterXFromLuma(grayLuma: IntArray, width: Int, height: Int): Float {
        if (width < 3 || height < 3 || grayLuma.size < width * height) return 0.5f
        var sumW = 0.0
        var sumX = 0.0
        val denom = (width - 1).coerceAtLeast(1).toDouble()
        for (y in 1 until height - 1) {
            val rowUp = (y - 1) * width
            val rowMid = y * width
            val rowDn = (y + 1) * width
            for (x in 1 until width - 1) {
                val p00 = grayLuma[rowUp + x - 1]
                val p02 = grayLuma[rowUp + x + 1]
                val p10 = grayLuma[rowMid + x - 1]
                val p12 = grayLuma[rowMid + x + 1]
                val p20 = grayLuma[rowDn + x - 1]
                val p22 = grayLuma[rowDn + x + 1]
                val gx = abs(-p00 + p02 - 2 * p10 + 2 * p12 - p20 + p22)
                if (gx > 28) {
                    val w = gx.toDouble()
                    sumW += w
                    sumX += w * (x / denom)
                }
            }
        }
        return if (sumW > 0.0) (sumX / sumW).toFloat().coerceIn(0f, 1f) else 0.5f
    }

    fun buildClipPlan(
        clipId: Long,
        samples: List<ReframeFocusSample>,
        mode: ReframeMode,
        sourceAspect: Float = 16f / 9f,
        targetAspect: Float = 9f / 16f
    ): ClipReframePlan {
        val smoothed = smoothFocusTrack(samples)
        val avgCenter = when (mode) {
            ReframeMode.CENTER -> 0.5f
            ReframeMode.LEFT_THIRD -> 0.33f
            ReframeMode.RIGHT_THIRD -> 0.67f
            ReframeMode.AUTO_SUBJECT -> {
                if (smoothed.isEmpty()) 0.5f else smoothed.map { it.centerXNorm }.average().toFloat().coerceIn(0f, 1f)
            }
        }
        val tx = computeTranslateXForCenter(avgCenter, sourceAspect, targetAspect)
        val pct = ((avgCenter - 0.5f) * 100f).toInt()
        val dir = when {
            pct < -3 -> "偏左 ${-pct}%"
            pct > 3 -> "偏右 $pct%"
            else -> "居中"
        }
        return ClipReframePlan(
            clipId = clipId,
            mode = mode,
            averageCenterX = avgCenter,
            translateXNorm = tx,
            smoothedTrack = smoothed,
            summary = "${mode.label} · 焦点$dir"
        )
    }
}
