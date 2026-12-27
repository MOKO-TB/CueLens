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
    val advice: String,
    /** 直方图是否包含有效亮度样本；false 时曝光按未知处理（R14：无信号保持未知）。 */
    val hasSignal: Boolean = true
)

/**
 * 曝光分级（R14 现场拍摄质量助手复用既有直方图结果，不新增相机 / 麦克风采集）。
 *
 * 阈值与 [LightRadarEngine] 的逆光 / 高光判定保持一致：
 * - 逆光：暗部占比 ≥ 22% 且高光占比 ≥ 12%（暗部与高光同时偏高）；
 * - 光线偏暗：平均亮度 ≤ 32% 或暗部占比 ≥ 30%；
 * - 高光过曝：高光占比 ≥ 16% 或平均亮度 ≥ 80%；
 * - 其余为正常；直方图为空 / 全零时为 [UNKNOWN]。
 */
enum class ExposureCondition(val label: String) {
    UNKNOWN("未知"),
    BALANCED("正常"),
    TOO_DARK("光线偏暗"),
    BACKLIT("逆光"),
    OVEREXPOSED("高光过曝")
}

object ExposureMonitorEngine {
    /** 逆光判定阈值（与 LightRadarEngine.backlitRisk 一致）。 */
    const val BACKLIT_SHADOW_RATIO = 0.22f
    const val BACKLIT_HIGHLIGHT_RATIO = 0.12f

    /** 光线偏暗判定阈值（按归一化亮度 0..1）。 */
    const val DARK_MEAN_NORM = 0.32f
    const val DARK_SHADOW_RATIO = 0.30f

    /** 高光过曝判定阈值。 */
    const val OVEREXPOSED_HIGHLIGHT_RATIO = 0.16f
    const val OVEREXPOSED_MEAN_NORM = 0.80f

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
        if (bins.isEmpty() || bins.none { it > 0f }) {
            return ExposureStats(0.5f, 0f, 0f, 0f, "等待画面采样", hasSignal = false)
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
            advice = advice,
            hasSignal = true
        )
    }

    /**
     * 把既有直方图统计归为四类可操作曝光状态；无有效亮度样本时返回 [ExposureCondition.UNKNOWN]。
     *
     * 判定顺序：逆光（暗部 + 高光同时偏高）→ 光线偏暗 → 高光过曝 → 正常。
     * 边界为闭区间（`>=` / `<=`），便于用合成直方图做阈值边缘测试。
     */
    fun classifyCondition(stats: ExposureStats): ExposureCondition {
        if (!stats.hasSignal) return ExposureCondition.UNKNOWN
        val shadow = stats.shadowClipRatio.coerceIn(0f, 1f)
        val highlight = stats.highlightClipRatio.coerceIn(0f, 1f)
        val mean = stats.meanNorm.coerceIn(0f, 1f)
        return when {
            shadow >= BACKLIT_SHADOW_RATIO && highlight >= BACKLIT_HIGHLIGHT_RATIO -> ExposureCondition.BACKLIT
            mean <= DARK_MEAN_NORM || shadow >= DARK_SHADOW_RATIO -> ExposureCondition.TOO_DARK
            highlight >= OVEREXPOSED_HIGHLIGHT_RATIO || mean >= OVEREXPOSED_MEAN_NORM -> ExposureCondition.OVEREXPOSED
            else -> ExposureCondition.BALANCED
        }
    }

    fun formatPercent(ratio: Float): String = "${(ratio.coerceIn(0f, 1f) * 100f).roundToInt()}%"
}
