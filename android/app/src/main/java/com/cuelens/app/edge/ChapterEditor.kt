package com.cuelens.app.edge

import com.cuelens.app.model.ChapterClipInput
import com.cuelens.app.model.ChapterSource
import com.cuelens.app.model.StoryChapter

/**
 * 章节编辑的纯 Kotlin 操作（重命名 / 合并 / 拆分 / 调整边界 / 规范化），无 Android 依赖，可 JVM 单测。
 *
 * 约定：一组章节始终是成片时间线 [0, totalMs) 的一个**划分**（按起点升序、首尾相接、无重叠无空洞），
 * 因此「调整边界」会同步移动相邻章节，「合并」即移除两章之间的边界，「拆分」即在章内插入一个边界。
 * 任何手动编辑都会把受影响章节的来源标为 [ChapterSource.MANUAL]。
 */
object ChapterEditor {

    /** 单章最短时长（毫秒）：低于此时长不允许拆分 / 调整。 */
    const val MIN_CHAPTER_MS = 800L

    fun rename(chapters: List<StoryChapter>, chapterId: String, title: String): List<StoryChapter> {
        val cleaned = ChapterPlannerEngine.clampTitle(title)
        if (cleaned.isEmpty()) return chapters
        return chapters.map {
            if (it.id == chapterId) it.copy(title = cleaned, source = ChapterSource.MANUAL, reason = "手动重命名") else it
        }
    }

    /**
     * 合并章节 [chapterId] 与其上一章（[withNext] = false）或下一章（true）。
     * 合并后区间取并集、片段取并集（按原顺序去重），标题保留较前一章；首章没有上一章、末章没有下一章时返回原列表。
     */
    fun merge(chapters: List<StoryChapter>, chapterId: String, withNext: Boolean): List<StoryChapter> {
        val sorted = chapters.sortedBy { it.startMs }
        val idx = sorted.indexOfFirst { it.id == chapterId }
        if (idx < 0) return chapters
        val otherIdx = if (withNext) idx + 1 else idx - 1
        if (otherIdx !in sorted.indices) return chapters
        val a = sorted[minOf(idx, otherIdx)]
        val b = sorted[maxOf(idx, otherIdx)]
        val merged = StoryChapter(
            id = "ch_u_${a.startMs}_${b.endMs}",
            title = a.title.ifBlank { b.title },
            startMs = a.startMs,
            endMs = b.endMs,
            clipIds = (a.clipIds + b.clipIds).distinct(),
            source = ChapterSource.MANUAL,
            reason = "手动合并「${a.title}」与「${b.title}」"
        )
        val result = sorted.toMutableList()
        result.removeAt(maxOf(idx, otherIdx))
        result.removeAt(minOf(idx, otherIdx))
        result.add(minOf(idx, otherIdx), merged)
        return result
    }

    /**
     * 在 [atMs] 处把章节 [chapterId] 拆成上下两章；拆分点需距离两端均不小于 [MIN_CHAPTER_MS]，否则返回原列表。
     * 跨越拆分点的片段同时属于两章（与时间线「分割片段」语义一致，章节边界不会改动成片画面）。
     */
    fun split(chapters: List<StoryChapter>, chapterId: String, atMs: Long): List<StoryChapter> {
        val sorted = chapters.sortedBy { it.startMs }
        val idx = sorted.indexOfFirst { it.id == chapterId }
        if (idx < 0) return sorted
        val target = sorted[idx]
        val at = atMs.coerceAtLeast(0L)
        if (at - target.startMs < MIN_CHAPTER_MS || target.endMs - at < MIN_CHAPTER_MS) return sorted
        val upper = target.copy(
            id = "ch_u_${target.startMs}_$at",
            endMs = at,
            source = ChapterSource.MANUAL,
            reason = "手动拆分（上）"
        )
        val lower = target.copy(
            id = "ch_u_${at}_${target.endMs}",
            startMs = at,
            source = ChapterSource.MANUAL,
            reason = "手动拆分（下）"
        )
        val result = sorted.toMutableList()
        result.removeAt(idx)
        result.add(idx, upper)
        result.add(idx + 1, lower)
        return result
    }

    /**
     * 调整章节 [chapterId] 的起止边界：起点同时是上一章的终点，终点同时是下一章的起点（保持划分）。
     * 起点被夹在 [上一章起点 + MIN, 终点 - MIN]，终点被夹在 [起点 + MIN, 下一章终点 - MIN]；首章起点固定为 0，末章终点固定为 [totalMs]。
     */
    fun adjustBoundary(
        chapters: List<StoryChapter>,
        chapterId: String,
        startMs: Long,
        endMs: Long,
        totalMs: Long
    ): List<StoryChapter> {
        val sorted = chapters.sortedBy { it.startMs }.toMutableList()
        val idx = sorted.indexOfFirst { it.id == chapterId }
        if (idx < 0) return chapters
        val target = sorted[idx]
        val prevEnd = if (idx == 0) 0L else sorted[idx - 1].startMs
        val nextEnd = if (idx == sorted.lastIndex) totalMs else sorted[idx + 1].endMs
        val newStart = if (idx == 0) 0L else startMs.coerceIn(prevEnd + MIN_CHAPTER_MS, target.endMs - MIN_CHAPTER_MS)
        val newEnd = if (idx == sorted.lastIndex) totalMs else endMs.coerceIn(newStart + MIN_CHAPTER_MS, nextEnd - MIN_CHAPTER_MS)
        if (newStart == target.startMs && newEnd == target.endMs) return chapters
        val edited = target.copy(
            startMs = newStart,
            endMs = newEnd,
            source = ChapterSource.MANUAL,
            reason = "手动调整边界"
        )
        sorted[idx] = edited
        if (idx > 0) {
            sorted[idx - 1] = sorted[idx - 1].copy(
                endMs = newStart,
                source = ChapterSource.MANUAL,
                reason = "随手动调整边界同步更新终点"
            )
        }
        if (idx < sorted.lastIndex) {
            sorted[idx + 1] = sorted[idx + 1].copy(
                startMs = newEnd,
                source = ChapterSource.MANUAL,
                reason = "随手动调整边界同步更新起点"
            )
        }
        return sorted
    }

    /** 按片段在成片时间线上的区间，重新计算每章覆盖的片段 id（任何会改变时间线的编辑之后调用）。 */
    fun reassignClips(chapters: List<StoryChapter>, clips: List<ChapterClipInput>): List<StoryChapter> {
        if (clips.isEmpty()) return chapters
        return chapters.map { ch ->
            ch.copy(clipIds = clips.filter { it.startMs < ch.endMs && it.endMs > ch.startMs }.map { it.clipId })
        }
    }

    /**
     * 规范化：按起点排序、丢弃零长或越界章节、首章起点归零、末章终点对齐 [totalMs]，
     * 并修复相邻章节之间的重叠 / 空洞（后一章起点 = 前一章终点）。解码持久化数据或时间线变化后调用。
     */
    fun normalize(chapters: List<StoryChapter>, totalMs: Long): List<StoryChapter> {
        if (chapters.isEmpty() || totalMs <= 0L) return emptyList()
        val sorted = chapters
            .filter { it.endMs > it.startMs && it.startMs < totalMs }
            .sortedBy { it.startMs }
        if (sorted.isEmpty()) return emptyList()
        val result = mutableListOf<StoryChapter>()
        var cursor = 0L
        for (ch in sorted) {
            val start = if (result.isEmpty()) 0L else cursor
            val end = ch.endMs.coerceAtMost(totalMs)
            if (end <= start) continue
            result += ch.copy(startMs = start, endMs = end)
            cursor = end
        }
        if (result.isEmpty()) return emptyList()
        result[result.lastIndex] = result.last().copy(endMs = totalMs)
        return result
    }

    /** 章节引用的片段是否仍全部存在于当前时间线（否则提示「时间线已变化，建议重新生成」）。 */
    fun isStale(chapters: List<StoryChapter>, currentClipIds: Set<Long>): Boolean {
        if (chapters.isEmpty()) return false
        val referenced = chapters.flatMap { it.clipIds }.toSet()
        return referenced.isNotEmpty() && !currentClipIds.containsAll(referenced)
    }
}
