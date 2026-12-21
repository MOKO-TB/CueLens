package com.cuelens.app.jumpcut

import com.cuelens.app.data.ClipEntity
import com.cuelens.app.model.PauseInterval
import com.cuelens.app.travelogue.TravelogueEngineInfo

/**
 * 自动静音剪除 / 气口压缩核心引擎（纯 Kotlin，可 JVM 单测）。
 * 复用 `AudioSpeechAnalyzer` 产出的 50ms RMS 停顿区间，自动保护 `userLocked` 片段。
 */
object JumpCutEngine {
    const val REASON_PREFIX = "[气口压缩]"

    /**
     * 基于静音停顿区间计算保留的有效说话段落，前后预留缓冲防吞字。
     */
    fun computeKeepSegments(
        rangeStartMs: Long,
        rangeEndMs: Long,
        pauses: List<PauseInterval>,
        config: JumpCutConfig = JumpCutConfig()
    ): List<KeepSegment> {
        val safeStart = rangeStartMs.coerceAtLeast(0L)
        val safeEnd = rangeEndMs.coerceAtLeast(safeStart)
        if (safeEnd - safeStart <= config.minKeepSegmentMs) {
            return listOf(KeepSegment(safeStart, safeEnd))
        }
        val qualifying = pauses
            .filter { it.durationMs >= config.minSilenceMs }
            .sortedBy { it.startMs }
        if (qualifying.isEmpty()) {
            return listOf(KeepSegment(safeStart, safeEnd))
        }

        val cutIntervals = qualifying.mapNotNull { pause ->
            val cutStart = (pause.startMs + config.paddingMs).coerceIn(safeStart, safeEnd)
            val cutEnd = (pause.endMs - config.paddingMs).coerceIn(safeStart, safeEnd)
            if (cutEnd - cutStart >= 200L) cutStart to cutEnd else null
        }
        if (cutIntervals.isEmpty()) {
            return listOf(KeepSegment(safeStart, safeEnd))
        }

        val keeps = mutableListOf<KeepSegment>()
        var cursor = safeStart
        for ((cs, ce) in cutIntervals) {
            if (cs > cursor) {
                val seg = KeepSegment(cursor, cs)
                if (seg.durationMs >= config.minKeepSegmentMs) {
                    keeps += seg
                } else if (keeps.isNotEmpty() && seg.startMs - keeps.last().endMs <= config.paddingMs * 2) {
                    // 短碎片合并，避免过碎跳切
                    val prev = keeps.removeAt(keeps.lastIndex)
                    keeps += KeepSegment(prev.startMs, seg.endMs)
                }
            }
            if (ce > cursor) cursor = ce
        }
        if (safeEnd > cursor) {
            val tail = KeepSegment(cursor, safeEnd)
            if (tail.durationMs >= config.minKeepSegmentMs || keeps.isEmpty()) {
                keeps += tail
            }
        }
        return if (keeps.isEmpty()) listOf(KeepSegment(safeStart, safeEnd)) else keeps
    }

    /**
     * 生成单个片段的气口压缩计划；`userLocked` 与手账过场自动跳过。
     */
    fun planForClip(
        clip: ClipEntity,
        pauses: List<PauseInterval>,
        config: JumpCutConfig = JumpCutConfig()
    ): ClipJumpCutPlan {
        val trimStart = clip.trimStartMs.coerceAtLeast(0L)
        val trimEnd = if (clip.trimEndMs > trimStart) clip.trimEndMs else clip.durationMs.coerceAtLeast(trimStart)
        val origDur = (trimEnd - trimStart).coerceAtLeast(0L)

        if (clip.mediaSourceType == TravelogueEngineInfo.MEDIA_SOURCE_TYPE) {
            return ClipJumpCutPlan(clip.id, origDur, listOf(KeepSegment(trimStart, trimEnd)), 0, 0L, false, "过场片段不压缩")
        }
        if (clip.userLocked) {
            return ClipJumpCutPlan(clip.id, origDur, listOf(KeepSegment(trimStart, trimEnd)), 0, 0L, true, "已锁定保护")
        }

        val keeps = computeKeepSegments(trimStart, trimEnd, pauses, config)
        val keptMs = keeps.sumOf { it.durationMs }
        val savedMs = (origDur - keptMs).coerceAtLeast(0L)
        val qualifyingCount = pauses.count { p ->
            p.durationMs >= config.minSilenceMs && p.endMs > trimStart && p.startMs < trimEnd
        }
        val removedCount = if (savedMs >= 200L) qualifyingCount.coerceAtLeast(1) else 0
        return ClipJumpCutPlan(
            clipId = clip.id,
            originalDurationMs = origDur,
            keepSegments = keeps,
            removedPauseCount = removedCount,
            estimatedSavedMs = if (removedCount > 0) savedMs else 0L,
            skippedLocked = false,
            reason = if (removedCount > 0) "检出 $removedCount 处长停顿，可省 ${"%.1f".format(savedMs / 1000.0)}s" else "节奏紧凑，无需压缩"
        )
    }

    /**
     * 汇总全项目气口压缩收益。
     */
    fun summarize(plans: List<ClipJumpCutPlan>): JumpCutProjectSummary {
        return JumpCutProjectSummary(
            plans = plans,
            affectedClipCount = plans.count { it.hasChanges },
            lockedSkippedCount = plans.count { it.skippedLocked },
            totalSavedMs = plans.sumOf { if (it.hasChanges) it.estimatedSavedMs else 0L },
            totalRemovedPauses = plans.sumOf { if (it.hasChanges) it.removedPauseCount else 0 }
        )
    }

    /**
     * 将计划转换为需要更新的原片段与需要新增的分割片段（仅对多段有效区间的未锁定片段切分）。
     */
    fun buildAppliedClips(
        originalClips: List<ClipEntity>,
        plansByClipId: Map<Long, ClipJumpCutPlan>
    ): Pair<List<ClipEntity>, List<ClipEntity>> {
        val updates = mutableListOf<ClipEntity>()
        val inserts = mutableListOf<ClipEntity>()
        var nextOrder = 0
        val sorted = originalClips.sortedWith(compareBy({ it.timelineOrder }, { it.capturedAt }, { it.id }))

        for (clip in sorted) {
            val plan = plansByClipId[clip.id]
            if (plan == null || !plan.hasChanges || plan.keepSegments.isEmpty()) {
                updates += clip.copy(timelineOrder = nextOrder++)
                continue
            }
            val first = plan.keepSegments.first()
            updates += clip.copy(
                timelineOrder = nextOrder++,
                trimStartMs = first.startMs,
                trimEndMs = first.endMs,
                selectionReason = "$REASON_PREFIX 已跳过长停顿（共${plan.keepSegments.size}段）"
            )
            for (idx in 1 until plan.keepSegments.size) {
                val seg = plan.keepSegments[idx]
                inserts += clip.copy(
                    id = 0L,
                    timelineOrder = nextOrder++,
                    trimStartMs = seg.startMs,
                    trimEndMs = seg.endMs,
                    selectionReason = "$REASON_PREFIX 气口切分后段 #${idx + 1}"
                )
            }
        }
        return updates to inserts
    }
}
