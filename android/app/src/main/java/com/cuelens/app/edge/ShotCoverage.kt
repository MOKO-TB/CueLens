package com.cuelens.app.edge

import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.ShotSlotEntity
import com.cuelens.app.model.ShotType

/**
 * 兼容层：旧代码 / 旧测试读取的槽位覆盖口径。
 * 任务卡 02 起实际匹配全部委托给 [ShotGoalEngine]（同一份匹配与排序结果），不再单独维护一套 isCompleted 判断。
 */
internal object ShotCoverage {
    data class Match(val clips: List<ClipEntity>, val usable: List<ClipEntity>, val inferred: Boolean)

    fun shotType(clip: ClipEntity): ShotType = ShotGoalEngine.legacyTypeOf(clip)

    fun isUsable(clip: ClipEntity): Boolean = ShotGoalEngine.isUsable(clip)

    fun match(slots: List<ShotSlotEntity>, clips: List<ClipEntity>): Map<Long, Match> {
        if (slots.isEmpty()) return emptyMap()
        val plan = ShotGoalEngine.evaluate(ShotGoalInput(slots = slots, clips = clips))
        val byId = clips.associateBy { it.id }
        val stateBySlot = plan.slots.associateBy { it.slotId }
        return slots.associate { slot ->
            val state = stateBySlot[slot.id]
            if (state == null) {
                slot.id to Match(emptyList(), emptyList(), inferred = false)
            } else {
                val material = state.materialClipIds.mapNotNull { byId[it] }
                val usable = (state.confirmedClipIds + state.candidateClipIds)
                    .distinct()
                    .mapNotNull { byId[it] }
                    .filter { isUsable(it) }
                slot.id to Match(material, usable, inferred = state.candidateOnly)
            }
        }
    }
}
