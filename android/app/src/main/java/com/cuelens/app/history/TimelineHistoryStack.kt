package com.cuelens.app.history

/**
 * 时间线多步撤销 / 重做历史记录项。
 */
data class HistoryEntry<T>(
    val id: Long,
    val label: String,
    val before: T,
    val after: T,
    val timestampMs: Long
)

data class HistorySummaryItem(
    val id: Long,
    val index: Int,
    val label: String,
    val timestampMs: Long,
    val isCurrent: Boolean,
    val isFuture: Boolean
)

/**
 * 有界多步撤销/重做历史栈（纯 Kotlin，可 JVM 单测）。
 * `cursor` 指向当前已生效的最后一条操作下标；`-1` 表示位于所有操作之前。
 */
class TimelineHistoryStack<T>(
    private val maxEntries: Int = 20
) {
    private val items = mutableListOf<HistoryEntry<T>>()
    private var cursor = -1
    private var seq = 0L

    val canUndo: Boolean get() = cursor >= 0
    val canRedo: Boolean get() = cursor + 1 < items.size
    val undoCount: Int get() = (cursor + 1).coerceAtLeast(0)
    val redoCount: Int get() = (items.size - 1 - cursor).coerceAtLeast(0)
    val size: Int get() = items.size

    fun record(label: String, before: T, after: T, timestampMs: Long = System.currentTimeMillis()): HistoryEntry<T> {
        // 新操作截断 redo 分支
        while (items.size > cursor + 1) {
            items.removeAt(items.lastIndex)
        }
        val entry = HistoryEntry(
            id = ++seq,
            label = label.ifBlank { "编辑操作" },
            before = before,
            after = after,
            timestampMs = timestampMs
        )
        items += entry
        if (items.size > maxEntries.coerceAtLeast(1)) {
            items.removeAt(0)
        }
        cursor = items.lastIndex
        return entry
    }

    fun undo(): HistoryEntry<T>? {
        if (!canUndo) return null
        val entry = items[cursor]
        cursor -= 1
        return entry
    }

    fun redo(): HistoryEntry<T>? {
        if (!canRedo) return null
        cursor += 1
        return items[cursor]
    }

    /**
     * 跳转到指定下标操作完成后的状态（`-1` 表示最初状态）。
     */
    fun jumpTo(targetIndex: Int): T? {
        if (items.isEmpty()) return null
        val clamped = targetIndex.coerceIn(-1, items.lastIndex)
        if (clamped == cursor) return null
        val result = if (clamped < 0) {
            items.first().before
        } else {
            items[clamped].after
        }
        cursor = clamped
        return result
    }

    fun clear() {
        items.clear()
        cursor = -1
    }

    /** 任务卡 04：当前游标下仍生效的步骤（按记录顺序；撤销后不含被撤销步骤）。 */
    fun appliedEntries(): List<HistoryEntry<T>> = items.take((cursor + 1).coerceAtLeast(0))

    /** 任务卡 04：当前游标下已撤销 / 可重做的步骤（按记录顺序）。 */
    fun undoneEntries(): List<HistoryEntry<T>> = items.drop(cursor + 1)

    fun summaries(): List<HistorySummaryItem> {
        return items.mapIndexed { idx, entry ->
            HistorySummaryItem(
                id = entry.id,
                index = idx,
                label = entry.label,
                timestampMs = entry.timestampMs,
                isCurrent = idx == cursor,
                isFuture = idx > cursor
            )
        }.reversed()
    }
}
