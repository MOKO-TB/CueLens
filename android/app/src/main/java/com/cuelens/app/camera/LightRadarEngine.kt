package com.cuelens.app.camera

import com.cuelens.app.model.FrameMetrics

/**
 * 光影黄金时段与现场布光雷达（纯 Kotlin 时间窗口 + 直方图启发式，非 GPS 天文台 / 非 AI 模型）。
 */
enum class LightPhase(val label: String) {
    BLUE_HOUR("蓝调时刻"),
    GOLDEN_HOUR("黄金时段"),
    SOFT_DAY("柔光窗"),
    MIDDAY_HARSH("顶光强反差"),
    NIGHT_LOW("弱光夜景")
}

data class LightRadarReport(
    val phase: LightPhase,
    val contrastScore: Int,
    val backlitRisk: Boolean,
    val standingAdvice: String,
    val windowNote: String
)

object LightRadarEngine {

    /**
     * 基于本地时钟小时与实时亮度直方图，输出保守诚实的光影时机与站位建议。
     * 注：未使用 GPS 日出日落星历，采用常见中纬度近似时段（诚实标注）。
     */
    fun evaluate(
        hourOfDay: Int,
        metrics: FrameMetrics
    ): LightRadarReport {
        val h = hourOfDay.coerceIn(0, 23)
        val phase = when (h) {
            5, 19 -> LightPhase.BLUE_HOUR
            6, 7, 16, 17, 18 -> LightPhase.GOLDEN_HOUR
            8, 9, 10, 15 -> LightPhase.SOFT_DAY
            11, 12, 13, 14 -> LightPhase.MIDDAY_HARSH
            else -> LightPhase.NIGHT_LOW
        }

        val stats = ExposureMonitorEngine.analyzeHistogram(metrics.lumaHistogram)
        val backlitRisk = stats.shadowClipRatio >= 0.22f && stats.highlightClipRatio >= 0.12f
        val contrastScore = ((stats.shadowClipRatio + stats.highlightClipRatio) * 140f)
            .toInt()
            .coerceIn(10, 100)

        val standingAdvice = when {
            backlitRisk -> "疑似大光比/逆光，建议侧身 45° 避开直射或点按主体锁曝光"
            stats.highlightClipRatio >= 0.16f -> "高光偏爆，可下拉 EV -0.7 或退入阴影区"
            stats.shadowClipRatio >= 0.35f -> "暗部偏闷，面向窗光/路灯方向补一点主光"
            phase == LightPhase.GOLDEN_HOUR -> "暖光立体感强，侧逆光拍轮廓和美食最出片"
            phase == LightPhase.BLUE_HOUR -> "天空与暖灯反差极佳，稳住机位拍远景/街景"
            phase == LightPhase.MIDDAY_HARSH -> "顶光容易眼窝发黑，优先找屋檐/树荫做柔光"
            phase == LightPhase.NIGHT_LOW -> "弱光建议靠稳固定位，锁定 30fps 防涂抹"
            else -> "光线温和均衡，正侧 45° 取景层次感最好"
        }

        val windowNote = when (phase) {
            LightPhase.GOLDEN_HOUR -> "当前处于近似黄金时段（约 06–08 / 16–19）"
            LightPhase.BLUE_HOUR -> "近似蓝调时刻（按本地时钟估算）"
            LightPhase.MIDDAY_HARSH -> "近似强光午间，下一黄金窗约 16:00 后"
            LightPhase.SOFT_DAY -> "近似柔光窗口，适合扫街与探店室内"
            LightPhase.NIGHT_LOW -> "夜景模式建议（按本地时钟估算）"
        }

        return LightRadarReport(
            phase = phase,
            contrastScore = contrastScore,
            backlitRisk = backlitRisk,
            standingAdvice = standingAdvice,
            windowNote = windowNote
        )
    }
}
