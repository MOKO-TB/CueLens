package com.cuelens.app.edge

import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.ShotSlotEntity
import com.cuelens.app.model.ConfirmedPurpose
import com.cuelens.app.model.ConfirmedTarget
import com.cuelens.app.model.DismissedCandidate
import com.cuelens.app.model.FeedbackCalibrationStore
import com.cuelens.app.model.FrameMetrics
import com.cuelens.app.model.GapRadarState
import com.cuelens.app.model.ShotGoalPlan
import com.cuelens.app.model.ShotGoalProjectState
import com.cuelens.app.model.ShotType

/**
 * 缺口雷达状态机：根据目标槽位、已拍素材分布与实时画质计算下一步拍摄引导。
 *
 * 任务卡 02 起不再自行匹配：所有入口（手机、平板、耳机锁下一镜、语音、局域网遥控、自动归位、首页、收工检查）
 * 都读取 [ShotGoalEngine.evaluate] 的同一份匹配与排序结果，本对象只负责把计划映射为 [GapRadarState]。
 */
object ShotGapEngine {

    fun evaluate(
        slots: List<ShotSlotEntity>,
        clips: List<ClipEntity>,
        liveMetrics: FrameMetrics? = null,
        calibration: FeedbackCalibrationStore = FeedbackCalibrationStore(),
        targets: List<ConfirmedTarget> = emptyList(),
        purposes: List<ConfirmedPurpose> = emptyList(),
        dismissed: List<DismissedCandidate> = emptyList(),
        lockedSlotId: Long? = null,
        preferredRetakeShotType: ShotType? = null,
        projectId: Long? = null
    ): GapRadarState {
        val plan = ShotGoalEngine.evaluate(
            ShotGoalInput(
                projectId = projectId,
                slots = slots,
                clips = clips,
                state = ShotGoalProjectState(targets = targets, purposes = purposes, dismissed = dismissed),
                lockedSlotId = lockedSlotId,
                calibration = calibration,
                preferredRetakeShotType = preferredRetakeShotType,
                liveMetrics = liveMetrics
            )
        )
        return toGapRadarState(plan)
    }

    /** 把统一计划映射为雷达状态（无额外逻辑，保证各入口读到的字段完全一致）。 */
    fun toGapRadarState(plan: ShotGoalPlan): GapRadarState {
        val stateById = plan.slots.associateBy { it.slotId }
        return GapRadarState(
            totalSlots = plan.totalSlots,
            completedSlots = plan.completedSlots,
            completionPercent = plan.completionPercent,
            nextSuggestedSlotTitle = plan.nextSuggestedSlotTitle,
            nextSuggestedType = plan.nextSuggestedType,
            radarMessage = plan.radarMessage,
            qualityAlert = plan.qualityAlert,
            missingTypes = plan.missingSlotIds.mapNotNull { stateById[it]?.goal?.legacy }.distinct(),
            coveredSlotIds = plan.coveredSlotIds,
            nextSuggestedSlotId = plan.nextSuggestedSlotId,
            confirmedSlotIds = plan.confirmedSlotIds,
            inEditSlotIds = plan.inEditSlotIds,
            candidateSlotIds = plan.candidateSlotIds,
            lockedSlotId = plan.lockedSlotId,
            optionalRetakeSlotId = plan.optionalRetakeSlotId,
            nextShotIsOptionalRetake = plan.nextShotIsOptionalRetake,
            nextShotBasisLabel = plan.nextShot.basisLabel,
            slotStates = plan.slots
        )
    }
}
