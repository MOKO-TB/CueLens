package com.cuelens.app.cloud

import com.cuelens.app.data.SubtitleCueEntity
import kotlin.math.roundToLong

/**
 * v0.17.1（任务卡 11 集成修复）· 导出叠层时间基换算（纯 Kotlin，可 JVM 单测）。
 *
 * Media3 Transformer 传给 `TextureOverlay.getBitmap / getOverlaySettings` 的 `presentationTimeUs` 是
 * **合成时间线上的全局时间**（片段起点 = 前面所有片段输出时长之和；`createProgressBarOverlay` 正是按
 * `clipGlobalStartMs + presentationTimeUs` 计算进度）。而字幕逐句时间轴、动效卡片、限时脱敏框、
 * 路人自动脱敏、转场与片头/片尾卡片都以**片段局部时间**（裁剪后的片段从 0 开始，叠加 `trimStartMs`
 * 换算回原片时间）为口径。
 *
 * 修复前这些叠层直接把全局 `presentationTimeUs` 当局部时间使用：第 2 段起逐句字幕、动效卡片、
 * 限时脱敏框、转场与片尾卡片全部错位或消失（v0.17.0 基线即存在，非 01–03 引入）。本对象统一换算：
 * `局部时间 = max(0, presentationTimeUs - clipGlobalStartMs × 1000)`。
 *
 * 说明：叠层位于 `SpeedChangeEffect` 之前，片段内 `presentationTimeUs` 以 1× 输入速度推进，因此
 * 无需再乘变速倍率；下一段的全局起点已按前序片段输出时长（含变速）累计。
 */
internal object OverlayTimebase {

    /** 全局 presentationTimeUs → 片段局部微秒（裁剪后片段从 0 起算）。 */
    fun clipLocalUs(presentationTimeUs: Long, clipGlobalStartMs: Long): Long =
        (presentationTimeUs - clipGlobalStartMs.coerceAtLeast(0L) * 1_000L).coerceAtLeast(0L)

    /**
     * 全局 presentationTimeUs → 原片时间毫秒（用于逐句字幕、限时脱敏框等按源媒体时间定义的叠层）。
     * [speed] 为 1× 输入时间推进速度；任务卡 07 的补充画面（替原主片目标时段）需要按主片当前速度把成片局部时间
     * 换算回主片源媒体时间，此时传主片速度；既有主片叠层保持默认 1×（叠层位于 SpeedChangeEffect 之前）。
     */
    fun sourceTimeMs(
        presentationTimeUs: Long,
        clipGlobalStartMs: Long,
        trimStartMs: Long,
        speed: Float = 1f
    ): Long {
        val safeSpeed = if (speed.isFinite()) speed.coerceIn(0.5f, 2.0f) else 1f
        val localUs = clipLocalUs(presentationTimeUs, clipGlobalStartMs)
        val sourceOffsetMs = if (safeSpeed == 1f) {
            localUs / 1_000L
        } else {
            (localUs.toDouble() / 1_000.0 * safeSpeed).roundToLong()
        }
        return trimStartMs.coerceAtLeast(0L) + sourceOffsetMs
    }

    /**
     * 返回当前生效的字幕句下标；最后一句包含结束时刻，其余句子左闭右开（与原实现一致）。
     * [cues] 需已按开始时间排序并过滤空句。
     */
    fun activeCueIndex(
        cues: List<SubtitleCueEntity>,
        trimStartMs: Long,
        clipGlobalStartMs: Long,
        presentationTimeUs: Long,
        speed: Float = 1f
    ): Int? {
        if (cues.isEmpty()) return null
        val clipTimeMs = sourceTimeMs(presentationTimeUs, clipGlobalStartMs, trimStartMs, speed)
        for (i in cues.indices) {
            val cue = cues[i]
            val inRange = if (i == cues.lastIndex) {
                clipTimeMs >= cue.startMs && clipTimeMs <= cue.endMs
            } else {
                clipTimeMs >= cue.startMs && clipTimeMs < cue.endMs
            }
            if (inRange) return i
        }
        return null
    }
}
