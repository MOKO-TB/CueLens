package com.cuelens.app.edge

import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.ShotSlotEntity
import com.cuelens.app.model.FrameMetrics
import com.cuelens.app.model.FeedbackCalibrationStore
import com.cuelens.app.model.GapRadarState
import com.cuelens.app.model.QualityLabel
import com.cuelens.app.model.ShotType

/**
 * 缺口雷达状态机：根据目标槽位、已拍素材分布与实时画质计算下一步拍摄引导。
 */
object ShotGapEngine {

    fun evaluate(
        slots: List<ShotSlotEntity>,
        clips: List<ClipEntity>,
        liveMetrics: FrameMetrics? = null,
        calibration: FeedbackCalibrationStore = FeedbackCalibrationStore()
    ): GapRadarState {
        val total = slots.size.coerceAtLeast(1)
        val coveredSlotIds = slots.filter { isSlotCovered(it, clips) }.map { it.id }.toSet()
        val completed = coveredSlotIds.size
        val percent = ((completed.toFloat() / total) * 100f).toInt().coerceIn(0, 100)

        val missingSlots = slots.filter { it.id !in coveredSlotIds }
            .sortedWith(
                compareByDescending<ShotSlotEntity> { calibration.hintWeight(ShotType.fromNameSafe(it.shotType)) }
                    .thenByDescending { calibration.correctionPenalty(ShotType.fromNameSafe(it.shotType)) }
                    .thenBy { it.orderIndex }
            )
        val missingTypes = missingSlots.map { ShotType.fromNameSafe(it.shotType) }.distinct()

        val qualityAlert = buildQualityAlert(clips, liveMetrics)

        val recentWideCount = clips.takeLast(3).count { effectiveShotType(it) == ShotType.WIDE }
        val hasTalkingClip = clips.any { it.voiceNote.isNotBlank() || effectiveShotType(it) == ShotType.TALKING }

        val nextSlot = missingSlots.firstOrNull()
        val nextType = nextSlot?.let { ShotType.fromNameSafe(it.shotType) } ?: ShotType.CLOSE_UP
        val nextTitle = nextSlot?.title ?: "自由补充高光镜头"

        val message = when {
            clips.isEmpty() && nextSlot != null ->
                "开拍第一镜：建议先拍「${nextSlot.title}」(${nextType.label})，${nextSlot.guidance}"

            recentWideCount >= 2 && missingTypes.any { it == ShotType.CLOSE_UP || it == ShotType.TRANSITION } -> {
                val pivot = missingSlots.firstOrNull {
                    it.shotType == ShotType.CLOSE_UP.name || it.shotType == ShotType.TRANSITION.name
                } ?: nextSlot
                "已连拍多段远景，建议切换「${pivot?.title ?: "近景/转场"}」丰富故事层次"
            }

            !hasTalkingClip && clips.size >= 2 ->
                "已有 ${clips.size} 段画面，建议录一段 5 秒「现场口述」或点下方说场记保留真实感受"

            nextSlot != null ->
                "下一镜缺口：${nextSlot.title}（${nextType.label}）— ${nextSlot.guidance}"

            else ->
                "核心故事骨架已齐备（${clips.size} 段素材），可随时补充特写或进入工作台生成粗剪"
        }

        return GapRadarState(
            totalSlots = slots.size,
            completedSlots = completed,
            completionPercent = percent,
            nextSuggestedSlotTitle = nextTitle,
            nextSuggestedType = nextType,
            radarMessage = message,
            qualityAlert = qualityAlert,
            missingTypes = missingTypes
        )
    }

    private fun buildQualityAlert(
        clips: List<ClipEntity>,
        liveMetrics: FrameMetrics?
    ): String? {
        if (liveMetrics != null && liveMetrics.sharpnessScore > 0) {
            if (liveMetrics.stabilityScore < 42) {
                return "当前画面抖动明显（稳定性 ${liveMetrics.stabilityScore}），建议双手稳住手机"
            }
            if (liveMetrics.exposureScore < 35) {
                return "当前逆光或过暗（曝光 ${liveMetrics.exposureScore}），建议调整站位或点按对焦"
            }
            if (liveMetrics.sharpnessScore < 35) {
                return "画面细节偏模糊（清晰度 ${liveMetrics.sharpnessScore}），靠近主体重新对焦"
            }
        }
        val latest = clips.lastOrNull() ?: return null
        when (effectiveQuality(latest)) {
            QualityLabel.GOOD -> return null
            QualityLabel.NEEDS_RETAKE -> return "上一镜被标记为“建议补拍/谨慎使用”，建议顺手重拍一条"
            null -> Unit
        }
        if (latest.sharpnessScore < 38 || latest.stabilityScore < 42) {
            return "上一镜画质偏低（清晰 ${latest.sharpnessScore}/稳定 ${latest.stabilityScore}），建议顺手补拍一条"
        }
        return null
    }

    private fun effectiveShotType(clip: ClipEntity): ShotType =
        ShotType.fromNameSafe(clip.userShotType ?: clip.shotType)

    private fun effectiveQuality(clip: ClipEntity): QualityLabel? =
        QualityLabel.entries.firstOrNull { it.name == clip.userQualityLabel }

    private fun isUsable(clip: ClipEntity): Boolean = when (effectiveQuality(clip)) {
        QualityLabel.GOOD -> true
        QualityLabel.NEEDS_RETAKE -> false
        null -> clip.sharpnessScore >= 38 && clip.stabilityScore >= 42 && clip.exposureScore >= 35
    }

    /**
     * 判断槽位是否已被覆盖：优先看绑定到该槽位的素材；旧数据槽位未绑定时退化为同景别素材；
     * 用户纠正的景别与画质标签优先于自动推断值，纠正后不匹配的低质素材不再视为已覆盖。
     */
    private fun isSlotCovered(slot: com.cuelens.app.data.ShotSlotEntity, clips: List<ClipEntity>): Boolean {
        val slotType = ShotType.fromNameSafe(slot.shotType)
        val linked = clips.filter { it.slotId == slot.id }
        if (linked.isNotEmpty()) {
            return linked.any { isUsable(it) && effectiveShotType(it) == slotType }
        }
        val unlinkedSameType = clips.filter {
            it.slotId == null && isUsable(it) && effectiveShotType(it) == slotType
        }
        if (unlinkedSameType.isNotEmpty()) return true
        // 旧数据中该景别素材已被用户纠正为其他景别：不再沿用陈旧的 isCompleted 标记。
        val correctedAway = clips.any {
            it.slotId == null &&
                ShotType.fromNameSafe(it.shotType) == slotType &&
                effectiveShotType(it) != slotType
        }
        if (correctedAway) return false
        return slot.isCompleted
    }
}
