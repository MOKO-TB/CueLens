package com.cuelens.app.reshoot

import com.cuelens.app.data.ClipEntity
import com.cuelens.app.model.ShotType
import com.cuelens.app.quote.QuoteReshootContext

/**
 * 用户在补拍恢复阶段「重新选择插入位置」时显式指定的落点（任务卡 01）。
 * 原时间线变化后 [GuidedReshoot.previousId]/[GuidedReshoot.nextId] 不再相邻时，用户仍可改用这里的锚点，
 * 或者选择「仅存素材」。替换方案仍只允许替换原有的未锁定目标片段。
 */
sealed interface ReshootInsertSlot {
    data object TimelineStart : ReshootInsertSlot
    data object TimelineEnd : ReshootInsertSlot
    data class AfterClip(val clipId: Long) : ReshootInsertSlot

    fun encode(): String = when (this) {
        TimelineStart -> "start"
        TimelineEnd -> "end"
        is AfterClip -> "after:$clipId"
    }

    companion object {
        fun decode(raw: String?): ReshootInsertSlot? = when {
            raw.isNullOrBlank() -> null
            raw == "start" -> TimelineStart
            raw == "end" -> TimelineEnd
            raw.startsWith("after:") -> raw.removePrefix("after:").toLongOrNull()?.takeIf { it > 0L }?.let(::AfterClip)
            else -> null
        }
    }
}

internal data class GuidedReshoot(
    val projectId: Long,
    val slotId: Long?,
    val title: String,
    val shotType: ShotType?,
    val guidance: String,
    val previousId: Long?,
    val nextId: Long?,
    val replaceId: Long?,
    val candidateId: Long? = null,
    /** 本次补拍任务标识：录制开始时写入录制票据，并随待预览任务一起持久化。 */
    val taskId: String = "",
    /** 原位置已失效时，用户重新选择的插入位置（仅用于插入方案；为 null 时使用原 previousId/nextId）。 */
    val insertSlot: ReshootInsertSlot? = null,
    /** 任务卡 04：由「从原话找画面 → 现场补拍」发起时携带的句子定位信息（随待办一起持久化与恢复）。 */
    val quote: QuoteReshootContext? = null
) {
    fun position(clips: List<ClipEntity>, replace: Boolean): Int? {
        val included = clips.filter { it.includeInEdit && it.id != candidateId }
        if (replace) {
            val i = included.indexOfFirst { it.id == replaceId && !it.userLocked }
            return i.takeIf { it >= 0 }
        }
        val manual = insertSlot
        if (manual != null) {
            return when (manual) {
                ReshootInsertSlot.TimelineStart -> 0
                ReshootInsertSlot.TimelineEnd -> included.size
                is ReshootInsertSlot.AfterClip -> {
                    val i = included.indexOfFirst { it.id == manual.clipId }
                    if (i < 0) null else i + 1
                }
            }
        }
        val i = if (previousId == null) 0 else included.indexOfFirst { it.id == previousId } + 1
        if (previousId != null && i == 0) return null
        return i.takeIf { included.getOrNull(i)?.id == nextId }
    }

    /** 原锚点（未重新选位置时）在当前时间线上是否仍然有效。 */
    fun originalPositionStillValid(clips: List<ClipEntity>): Boolean =
        copy(insertSlot = null).position(clips, replace = false) != null

    fun preview(clips: List<ClipEntity>, replace: Boolean): List<ClipEntity> {
        val candidate = clips.firstOrNull { it.id == candidateId }?.copy(includeInEdit = true)
            ?: return emptyList()
        val i = position(clips, replace) ?: return listOf(candidate)
        val included = clips.filter { it.includeInEdit && it.id != candidateId }
        return listOfNotNull(
            included.getOrNull(i - 1),
            candidate,
            included.getOrNull(i + if (replace) 1 else 0)
        ).mapIndexed { index, clip -> clip.copy(timelineOrder = index) }
    }
}
