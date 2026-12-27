package com.cuelens.app.edge

import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.ShotSlotEntity
import com.cuelens.app.model.ConfirmedPurpose
import com.cuelens.app.model.ConfirmedTarget
import com.cuelens.app.model.DismissedCandidate
import com.cuelens.app.model.FeedbackCalibrationStore
import com.cuelens.app.model.NarrativePurpose
import com.cuelens.app.model.PostShootGapReport
import com.cuelens.app.model.ShotGoalPlan
import com.cuelens.app.model.ShotGoalProjectState
import com.cuelens.app.model.ShotSize
import com.cuelens.app.model.ShotType
import com.cuelens.app.model.SlotGapReportItem
import com.cuelens.app.model.SlotGapStatus
import com.cuelens.app.model.SlotGoalState
import com.cuelens.app.model.SlotGoalStatus

/**
 * 拍后素材缺口报告：复用现场槽位与片段元数据，在端侧生成可执行补拍清单。
 *
 * 任务卡 02 起与缺口雷达、相机、语音、遥控、首页、收工检查共用 [ShotGoalEngine] 的同一份匹配与排序结果：
 * - 三态分开：「有素材」「目标已确认」「已入剪」；
 * - 仅靠景别/用途匹配的旧素材只作为候选（status 仍为 COVERED 兼容旧口径，但 goalConfirmed=false）；
 * - 景别不符但画质良好提示检查目标；画质偏低建议补拍，两种拒绝文案不同；
 * - 已确认但未入剪的镜头保留进度，不再被列为缺口。
 */
object PostShootGapReportBuilder {

    fun build(
        projectId: Long,
        projectTitle: String,
        slots: List<ShotSlotEntity>,
        clips: List<ClipEntity>,
        calibration: FeedbackCalibrationStore = FeedbackCalibrationStore(),
        isDemoData: Boolean = false,
        targets: List<ConfirmedTarget> = emptyList(),
        purposes: List<ConfirmedPurpose> = emptyList(),
        dismissed: List<DismissedCandidate> = emptyList()
    ): PostShootGapReport {
        val plan = ShotGoalEngine.evaluate(
            ShotGoalInput(
                projectId = projectId,
                slots = slots,
                clips = clips,
                state = ShotGoalProjectState(targets = targets, purposes = purposes, dismissed = dismissed),
                calibration = calibration
            )
        )
        return fromPlan(projectId, projectTitle, plan, calibration, isDemoData)
    }

    /** 直接由统一计划生成报告（ViewModel 与小组件共用，保证与相机雷达完全同源）。 */
    fun fromPlan(
        projectId: Long,
        projectTitle: String,
        plan: ShotGoalPlan,
        calibration: FeedbackCalibrationStore = FeedbackCalibrationStore(),
        isDemoData: Boolean = false
    ): PostShootGapReport {
        val items = plan.slots.map { state -> itemOf(state, plan) }.sortedWith(
            compareBy<SlotGapReportItem> { statusRank(it.status) }
                .thenBy { -calibration.hintWeight(it.shotType) }
                .thenBy { -calibration.correctionPenalty(it.shotType) }
                .thenBy { it.orderIndex }
                .thenBy { it.slotId }
        )

        val covered = items.count { it.status == SlotGapStatus.COVERED }
        val total = items.size.coerceAtLeast(1)
        val percent = if (items.isEmpty()) 0 else (covered * 100 / total)
        val confirmed = items.count { it.goalConfirmed }
        val inEdit = items.count { it.inEdit }
        val candidates = items.count { it.candidateOnly }
        val calibrated = calibration.snapshot().let {
            it.shotCorrections.isNotEmpty() || it.qualityCorrections.isNotEmpty() ||
                it.rejectedHintTypes.isNotEmpty() || it.usefulHintTypes.isNotEmpty()
        }
        val summary = if (items.isEmpty()) {
            "尚未生成镜头槽位，请先创建拍摄意图。"
        } else {
            "共 ${items.size} 个槽位：$covered 个有可用素材（目标已确认 $confirmed、已入剪 $inEdit、仅候选 $candidates），" +
                "${items.size - covered} 个建议补拍或寻找替代素材。"
        }
        return PostShootGapReport(
            projectId = projectId,
            projectTitle = projectTitle,
            isDemoData = isDemoData,
            totalSlots = items.size,
            coveredSlots = covered,
            completionPercent = percent,
            items = items,
            summary = summary,
            calibrationNote = if (calibrated) {
                "已按你的标签纠正与提示反馈调整清单顺序；统计仅保存在本机。"
            } else {
                "标签纠正与“有用/没用”反馈会调整后续清单顺序，统计仅保存在本机。"
            },
            confirmedSlots = confirmed,
            inEditSlots = inEdit,
            candidateSlots = candidates,
            optionalRetakeSlotId = plan.optionalRetakeSlotId,
            optionalRetakeTitle = plan.optionalRetakeSlotId?.let { id -> plan.slots.firstOrNull { it.slotId == id }?.title }
        )
    }

    private fun itemOf(state: SlotGoalState, plan: ShotGoalPlan): SlotGapReportItem {
        val status = when (state.status) {
            SlotGoalStatus.CONFIRMED, SlotGoalStatus.CANDIDATE -> SlotGapStatus.COVERED
            SlotGoalStatus.LOW_QUALITY -> SlotGapStatus.LOW_QUALITY
            SlotGoalStatus.MISSING -> SlotGapStatus.MISSING
        }
        val clipIds = state.materialClipIds
        val usableIds = (state.confirmedClipIds + state.candidateClipIds).distinct()
        val goal = state.goal
        val reuseOthers = if (state.reuseClipIds.isNotEmpty()) {
            plan.slots
                .filter { it.slotId != state.slotId && it.reuseClipIds.any { id -> id in state.reuseClipIds } }
                .map { it.title }
        } else emptyList()
        val advice = when (status) {
            SlotGapStatus.COVERED -> when {
                !state.goalConfirmed -> ShotGoalCopy.candidateAdvice()
                state.reuseClipIds.isNotEmpty() -> ShotGoalCopy.confirmedReuseAdvice(reuseOthers)
                state.inEdit -> ShotGoalCopy.confirmedInEditAdvice()
                else -> ShotGoalCopy.confirmedNotInEditAdvice()
            }
            SlotGapStatus.LOW_QUALITY -> {
                if (state.mismatchGood) {
                    val labels = state.mismatchGoodClipIds.mapNotNull { plan.clipProfiles[it]?.label }
                    ShotGoalCopy.mismatchGoodAdvice(goal, labels)
                } else {
                    ShotGoalCopy.lowQualityAdvice(state.guidance)
                }
            }
            SlotGapStatus.MISSING -> missingAdvice(state)
        }
        return SlotGapReportItem(
            slotId = state.slotId,
            orderIndex = state.orderIndex,
            title = state.title,
            shotType = goal.legacy,
            guidance = state.guidance,
            clipCount = clipIds.size,
            usableClipCount = usableIds.size,
            clipIds = clipIds,
            status = status,
            advice = advice,
            goal = goal,
            hasMaterial = state.hasMaterial,
            goalConfirmed = state.goalConfirmed,
            inEdit = state.inEdit,
            candidateOnly = state.candidateOnly,
            confirmedClipIds = state.confirmedClipIds,
            inEditClipIds = state.inEditClipIds,
            candidateClipIds = state.candidateClipIds,
            legacyLinkedClipIds = state.legacyLinkedClipIds,
            mismatchGoodClipIds = state.mismatchGoodClipIds,
            lowQualityClipIds = state.lowQualityClipIds,
            reuseClipIds = state.reuseClipIds
        )
    }

    private fun statusRank(status: SlotGapStatus): Int = when (status) {
        SlotGapStatus.MISSING -> 0
        SlotGapStatus.LOW_QUALITY -> 1
        SlotGapStatus.COVERED -> 2
    }

    private fun missingAdvice(state: SlotGoalState): String {
        val goal = state.goal
        val guidance = state.guidance
        val purpose = goal.purpose
        val size = goal.size
        return when {
            purpose == NarrativePurpose.TALKING ->
                "补录 5 秒真实感受，可离线语音场记：$guidance。替代：保留已有口述字幕并避免虚构内容。"
            purpose == NarrativePurpose.INTERACTION ->
                "补拍自然交流或动作瞬间：$guidance。替代：保留真实口述，说明现场互动。"
            purpose == NarrativePurpose.TRANSITION ->
                "补拍推门、脚步或遮挡移开：$guidance。替代：剪辑台用硬切/叠化连接前后镜头。"
            size == ShotSize.WIDE ->
                "补拍 3~5 秒固定或缓慢横移全景：$guidance。替代：用一张同场景全景照片做动态镜头。"
            size == ShotSize.CLOSE_UP ->
                "靠近主体拍纹理/文字特写并点按对焦：$guidance。替代：使用画面清晰的风物细节空镜。"
            size == ShotSize.MEDIUM ->
                "补拍主体中景并保持 3 秒稳定：$guidance。替代：从现有较长镜头裁切主体段落。"
            goal.legacy == ShotType.TALKING ->
                "补录 5 秒真实感受，可离线语音场记：$guidance。替代：保留已有口述字幕并避免虚构内容。"
            goal.legacy == ShotType.TRANSITION ->
                "补拍推门、脚步或遮挡移开：$guidance。替代：剪辑台用硬切/叠化连接前后镜头。"
            goal.legacy == ShotType.INTERACTION ->
                "补拍自然交流或动作瞬间：$guidance。替代：保留真实口述，说明现场互动。"
            else -> "补拍 3~5 秒稳定镜头：$guidance。"
        }
    }
}
