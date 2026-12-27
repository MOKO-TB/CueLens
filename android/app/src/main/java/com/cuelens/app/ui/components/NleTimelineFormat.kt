package com.cuelens.app.ui.components

import java.util.Locale
import kotlin.math.floor

/**
 * 预览与标尺共用的时长 / 舍入规则（任务卡 03，纯 Kotlin，可 JVM 单测）。
 *
 * 统一口径：
 * - 所有时长统一按「十分之一秒四舍五入（half-up）」取整：`roundedTenths(ms) = (ms + 50) / 100`；
 * - 预览右上角「整片 4.4s」、时间线工具栏「00:00.0 / 00:04.4」、标尺末端刻度与刻度标签全部由同一
 *   [roundedTenths] 派生，避免出现预览 4.4s / 标尺 4.3s 的显示不一致；
 * - 空工程（0 段）时预览与标尺都展示 0.0s，不虚构时长；
 * - 进度条 / 播放头布局只在内部使用 [layoutTotalMs] 防除零，不进入任何面向用户的时长文案。
 */
object NleTimelineFormat {

    const val TENTH_MS: Long = 100L

    /** 毫秒 → 四舍五入后的十分之一秒数（非负）。 */
    fun roundedTenths(ms: Long): Long = (ms.coerceAtLeast(0L) + 50L) / TENTH_MS

    /** `mm:ss.d`（分钟不截断到 60 以内，超过 60 分钟继续累加分钟）。 */
    fun formatClock(ms: Long): String {
        val tenths = roundedTenths(ms)
        val minutes = tenths / 600L
        val seconds = (tenths / 10L) % 60L
        val tenth = tenths % 10L
        return String.format(Locale.US, "%02d:%02d.%d", minutes, seconds, tenth)
    }

    /** `4.4s`：与 [formatClock] 小数位完全同源。 */
    fun formatSeconds(ms: Long): String {
        val tenths = roundedTenths(ms)
        return String.format(Locale.US, "%d.%ds", tenths / 10L, tenths % 10L)
    }

    /** 常规宽度工具栏：`00:00.0 / 00:04.4`。 */
    fun formatClockLine(posMs: Long, totalMs: Long): String =
        "${formatClock(posMs)} / ${formatClock(totalMs)}"

    /** 短屏紧凑工具栏（两行）：当前时间。 */
    fun formatCompactCurrent(ms: Long): String = formatClock(ms)

    /** 短屏紧凑工具栏（两行）：`/ 总时长`，与上行同一舍入规则。 */
    fun formatCompactTotal(ms: Long): String = "/ ${formatClock(ms)}"

    /** 时间线有效总时长：与预览播放器 `buildTimelineSegmentWindows(...).lastOrNull()?.globalEndMs` 完全一致。 */
    fun sequenceTotalMs(segmentsLastGlobalEndMs: Long?): Long =
        (segmentsLastGlobalEndMs ?: 0L).coerceAtLeast(0L)

    /** 仅用于排版与除法的下限（空工程为 1ms），不得用于展示时长。 */
    fun layoutTotalMs(totalMs: Long): Long = totalMs.coerceAtLeast(1L)

    data class RulerTick(val fraction: Float, val label: String, val isMajor: Boolean, val isEnd: Boolean)

    /**
     * 标尺刻度文案：
     * - 整秒刻度按 [pxPerSecDp] 动态稀疏（1s → 2s → 5s → 10s → 15s → 30s → 60s），避免手机窄屏标签重叠；
     * - 末端始终有一个由 [formatSeconds] 生成的「总时长」刻度（与预览右上角「整片 X s」同一规则），
     *   距离末端太近的整秒标签会被让位，不会出现「4s」和「4.4s」叠在一起。
     */
    fun rulerTicks(
        totalMs: Long,
        pxPerSecDp: Float,
        minLabelSpacingDp: Float = 34f
    ): List<RulerTick> {
        val total = totalMs.coerceAtLeast(0L)
        if (total <= 0L) return emptyList()
        val pxPerSec = pxPerSecDp.coerceAtLeast(1f)
        val totalSec = total / 1000.0
        val endFraction = 1f
        val minGapFraction = (minLabelSpacingDp / (pxPerSec * totalSec.toFloat()).coerceAtLeast(1f))
            .coerceIn(0.0f, 0.45f)

        var labelStepSec = 1
        while ((labelStepSec * pxPerSec) < minLabelSpacingDp) {
            labelStepSec = when (labelStepSec) {
                1 -> 2
                2 -> 5
                5 -> 10
                10 -> 15
                15 -> 30
                else -> labelStepSec + 30
            }
        }

        val ticks = mutableListOf<RulerTick>()
        var s = 0
        var lastLabelFraction = -1f
        while (s * 1000L < total) {
            val fraction = (s * 1000.0 / total).toFloat()
            val hasRoom = fraction - lastLabelFraction >= minGapFraction &&
                endFraction - fraction >= minGapFraction
            if (hasRoom) {
                ticks += RulerTick(fraction = fraction, label = "${s}s", isMajor = s % 2 == 0, isEnd = false)
                lastLabelFraction = fraction
            }
            s += labelStepSec
        }
        ticks += RulerTick(fraction = endFraction, label = formatSeconds(total), isMajor = true, isEnd = true)
        return ticks
    }

    /** 整秒刻度线数量（Canvas 绘制用）：0..floor(total/1000)，末期另由 [rulerTicks] 的 isEnd 刻度标记。 */
    fun wholeSecondTickCount(totalMs: Long): Int = floor(totalMs.coerceAtLeast(0L) / 1000.0).toInt()
}
