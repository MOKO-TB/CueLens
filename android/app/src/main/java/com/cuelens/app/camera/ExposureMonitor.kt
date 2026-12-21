package com.cuelens.app.camera

import kotlin.math.roundToInt

/**
 * 伪色曝光区间映射（模拟电影监视器 IRE 分区，纯端侧亮度映射）。
 */
enum class FalseColorZone(val label: String, val argb: Int) {
    CRUSHED_BLACK("死黑 <10%", 0xCC1E3A8A.toInt()),
    SHADOW("暗部 10–28%", 0xBB0EA5E9.toInt()),
    MID_LOW("偏暗 28–48%", 0x7734D399.toInt()),
    SKIN_SAFE("肤色安全 48–72%", 0xAA22C55E.toInt()),
    HIGHLIGHT("高光 72–92%", 0xCCF59E0B.toInt()),
    CLIPPED_WHITE("过曝 >92%", 0xDDE11D48.toInt())
}

data class ExposureStats(
    val meanNorm: Float,
    val shadowClipRatio: Float,
    val highlightClipRatio: Float,
    val skinSafeRatio: Float,
    val advice: String
)

object ExposureMonitorEngine {
    /**
     * 将 0..255 亮度映射为电影监视器伪色色值。
     */
    fun classifyLuma(luma0to255: Int): FalseColorZone {
        val norm = (luma0to255.coerceIn(0, 255)) / 255f
        return when {
            norm < 0.10f -> FalseColorZone.CRUSHED_BLACK
            norm < 0.28f -> FalseColorZone.SHADOW
            norm < 0.48f -> FalseColorZone.MID_LOW
            norm <= 0.72f -> FalseColorZone.SKIN_SAFE
            norm <= 0.92f -> FalseColorZone.HIGHLIGHT
            else -> FalseColorZone.CLIPPED_WHITE
        }
    }

    /**
     * 基于归一化亮度直方图（16~64 bin）估算欠曝/过曝/肤色安全比例与简短建议。
     */
    fun analyzeHistogram(bins: List<Float>): ExposureStats {
        if (bins.isEmpty()) {
            return ExposureStats(0.5f, 0f, 0f, 0f, "等待画面采样")
        }
        val total = bins.sum().coerceAtLeast(1e-5f)
        var mean = 0f
        var shadows = 0f
        var highlights = 0f
        var skinSafe = 0f
        val n = bins.size
        for (i in bins.indices) {
            val p = (bins[i].coerceAtLeast(0f)) / total
            val pos = (i + 0.5f) / n
            mean += p * pos
            if (pos < 0.12f) shadows += p
            if (pos > 0.90f) highlights += p
            if (pos in 0.48f..0.72f) skinSafe += p
        }
        val advice = when {
            highlights > 0.14f -> "高光偏爆，可下拉 EV -0.7"
            shadows > 0.28f -> "暗部偏闷，可适当提亮或换光位"
            skinSafe >= 0.30f -> "曝光均衡，肤色落在安全区"
            else -> "整体曝光正常"
        }
        return ExposureStats(
            meanNorm = mean.coerceIn(0f, 1f),
            shadowClipRatio = shadows.coerceIn(0f, 1f),
            highlightClipRatio = highlights.coerceIn(0f, 1f),
            skinSafeRatio = skinSafe.coerceIn(0f, 1f),
            advice = advice
        )
    }

    fun formatPercent(ratio: Float): String = "${(ratio.coerceIn(0f, 1f) * 100f).roundToInt()}%"
}
