package com.cuelens.app.ui

import androidx.lifecycle.viewModelScope
import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.FactCheckEntity
import com.cuelens.app.data.ProjectEntity
import com.cuelens.app.data.ShotSlotEntity
import com.cuelens.app.data.SubtitleCueEntity
import com.cuelens.app.data.confirmClipTarget
import com.cuelens.app.data.confirmRemedyExisting
import com.cuelens.app.data.deferRemedyGap
import com.cuelens.app.data.dropRemedyAssertion
import com.cuelens.app.data.getRemedyState
import com.cuelens.app.data.markRemedyPromptSeen
import com.cuelens.app.data.resetRemedyDisposition
import com.cuelens.app.data.setRemedyLeftScene
import com.cuelens.app.data.startRemedyShoot
import com.cuelens.app.data.stableRangeRecordsByFilePath
import com.cuelens.app.model.PostShootGapReport
import com.cuelens.app.model.ShotGoalActionOutcome
import com.cuelens.app.remedy.LeaveRemedyEngine
import com.cuelens.app.remedy.LeaveRemedyPlan
import com.cuelens.app.remedy.RemedyAction
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * 任务卡 06 · 收工补救方案的 ViewModel 扩展。
 *
 * - 计划由 [buildRemedyPlanFlow] 与 02 的缺口报告 / 统一计划同源实时复算（返回取景后自动重算）；
 * - 「现在补拍」把分镜 + 任务标识写入补救待办并复用 01/04 的补拍任务（录制票据带同一任务标识）；
 *   录制候选先挂起待预览，只有用户确认（预览插入 / 确认关系）才消除缺口；
 * - 去重：按项目记录已提示的实质性缺口指纹，同指纹不反复弹出；首页 / 剪辑台仍可主动打开。
 */

private data class RemedyBaseInput(
    val project: ProjectEntity?,
    val slots: List<ShotSlotEntity>,
    val clips: List<ClipEntity>
)

private data class RemedyContextInput(
    val report: PostShootGapReport?,
    val facts: List<FactCheckEntity>,
    val cues: List<SubtitleCueEntity>
)

internal fun MainViewModel.buildRemedyPlanFlow(): StateFlow<LeaveRemedyPlan?> {
    val base = combine(activeProject, activeSlots, activeClips) { project, slots, clips ->
        RemedyBaseInput(project, slots, clips)
    }
    val context = combine(postShootGapReport, activeFactChecks, activeSubtitleCues, _remedyRevision) { report, facts, cues, _ ->
        RemedyContextInput(report, facts, cues)
    }
    return combine(base, context) { b, c ->
        val project = b.project
        val report = c.report
        if (project == null || report == null) {
            null
        } else {
            LeaveRemedyEngine.build(
                LeaveRemedyEngine.Input(
                    projectId = project.id,
                    projectTitle = project.title,
                    report = report,
                    slots = b.slots,
                    clips = b.clips,
                    facts = c.facts,
                    state = repository.getRemedyState(project.id),
                    pendingReshoot = repository.findPendingReshoot(project.id),
                    stableRecords = repository.stableRangeRecordsByFilePath(),
                    subtitleCues = c.cues
                )
            )
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)
}

/** 是否应在用户点「去剪辑」时自动弹出收工检查：需有相机视频（纯导入项目不弹）+ 有实质缺口/待确认 + 指纹未提示过。 */
fun MainViewModel.shouldPromptRemedy(plan: LeaveRemedyPlan?): Boolean {
    val p = plan ?: return false
    return LeaveRemedyEngine.shouldAutoPrompt(p, repository.getRemedyState(p.projectId).promptFingerprint)
}

/** 弹窗打开 / 展示期间记录已读的实质性缺口指纹；缺口在弹窗内被确认消除后也不重复弹窗。 */
fun MainViewModel.markRemedyPromptSeen(plan: LeaveRemedyPlan?) {
    val p = plan ?: return
    if (repository.markRemedyPromptSeen(p.projectId, p.fingerprint)) {
        _remedyRevision.value += 1
    }
}

fun MainViewModel.dismissRemedyFeedback() {
    _remedyFeedback.value = null
}

/**
 * 「现在补拍」：记录分镜 + 任务标识到补救待办，再复用补拍任务流程进入取景器。
 * 录制开始时任务标识进入录制票据；候选入库后记录在待办上并挂起待预览；只有用户确认后才消除缺口。
 */
fun MainViewModel.startRemedyShoot(slotId: Long) {
    val projectId = _activeProjectId.value ?: return
    val slot = activeSlots.value.firstOrNull { it.id == slotId } ?: return
    if (isPlacingReshoot.value) return
    val taskId = "remedy-$projectId-$slotId-${System.currentTimeMillis()}"
    repository.startRemedyShoot(projectId, taskId, slotId, slot.title)
    _remedyRevision.value += 1
    _remedyFeedback.value = null
    startRemedyReshoot(slot, taskId)
}

/**
 * 「用已有素材」：用户已试看候选并确认它与目标的关系后调用。
 * 以 acceptMismatch=true 走统一确认入口（用户已明确确认关系，例如照片替代视频 / 景别不符但画质良好）；
 * 与其它分镜时间段重叠时返回「明确复用」提示，由用户再确认；低画质仍被统一引擎拒绝。
 */
fun MainViewModel.confirmRemedyUseExisting(slotId: Long, clipId: Long) {
    val projectId = _activeProjectId.value ?: return
    viewModelScope.launch {
        val outcome = repository.confirmClipTarget(
            clipId = clipId,
            slotId = slotId,
            allowReuse = false,
            acceptMismatch = true
        )
        when (outcome) {
            is ShotGoalActionOutcome.Confirmed -> {
                repository.confirmRemedyExisting(
                    projectId = projectId,
                    slotId = slotId,
                    clipId = clipId,
                    nowMs = outcome.target.confirmedAtMs.takeIf { it > 0L } ?: System.currentTimeMillis(),
                    // 从补救方案的「用已有素材 → 试看 → 确认关系」进入：即使此前没有补救记录也写入确认，
                    // 这样「已确认」列表会标注「本次补救确认」，照片替代视频等类型也有据可查。
                    force = true
                )
                _pendingReusePrompt.value = null
                _remedyFeedback.value = "已确认关系：素材用于「${outcome.slotTitle}」。${outcome.message}"
                bumpShotGoals()
                // 任务卡 09：试看序列里的换片预览已确认成真，清除该槽位残留的换片预览，避免继续显示「待确认」。
                val sessionNow = _animaticSession.value
                if (sessionNow.projectId == projectId && sessionNow.swapPreview[slotId] == clipId) {
                    _animaticSession.value = sessionNow.copy(
                        swapPreview = sessionNow.swapPreview - slotId,
                        activeSlotId = slotId
                    )
                }
                // 任务卡 09：等待中的试看会话在用户确认关系后回到同一位置回看变化（非试看来源时为空操作）。
                requestAnimaticReturnIfWaiting(projectId, slotId)
            }
            is ShotGoalActionOutcome.NeedsExplicitReuse -> {
                _pendingReusePrompt.value = PendingReusePrompt(
                    clipId = clipId,
                    slotId = slotId,
                    slotTitle = outcome.slotTitle,
                    conflictingSlotTitle = outcome.conflictingSlotTitle,
                    message = outcome.message,
                    acceptMismatch = true
                )
                _remedyFeedback.value = outcome.message
            }
            is ShotGoalActionOutcome.Rejected -> {
                _remedyFeedback.value = outcome.message
            }
            is ShotGoalActionOutcome.PurposeUpdated,
            is ShotGoalActionOutcome.Removed -> Unit
        }
    }
}

/** 四选一中的「稍后处理」「本次跳过」：只记处置，不算已拍，引擎缺口保持不变。 */
fun MainViewModel.deferRemedyGap(slotId: Long, action: RemedyAction) {
    val projectId = _activeProjectId.value ?: return
    if (!action.isDeferred) return
    repository.deferRemedyGap(projectId, slotId, action)
    _pendingReusePrompt.value = null
    _remedyFeedback.value = when (action) {
        RemedyAction.LATER -> "已记为稍后处理（未拍）：该分镜仍算缺口，不算已拍。"
        RemedyAction.SKIP -> "已记为本次跳过（不算已拍）：该分镜仍算缺口。"
        else -> "已记录处置。"
    }
    _remedyRevision.value += 1
}

/** 离场后「口述说明」：只记录口述文字（非画面证据），保留待核对标识，不算已拍。 */
fun MainViewModel.saveRemedyOralNote(slotId: Long, text: String) {
    val projectId = _activeProjectId.value ?: return
    val clean = text.trim()
    if (clean.isEmpty()) {
        _remedyFeedback.value = "请先写下或选择一句口述说明。"
        return
    }
    repository.deferRemedyGap(projectId, slotId, RemedyAction.ORAL_NOTE, clean)
    _remedyFeedback.value = "已记录口述说明（非画面证据 · 待核对）：该分镜仍缺画面，不算已拍。"
    _remedyRevision.value += 1
}

/** 离场后「删掉无法支撑的断言」：只删用户选中的待核对事实行并记录断言原文；仍缺画面，不算已拍。 */
fun MainViewModel.dropRemedyAssertion(slotId: Long, text: String, factIds: Set<Long>) {
    val projectId = _activeProjectId.value ?: return
    val clean = text.trim()
    if (clean.isEmpty() && factIds.isEmpty()) {
        _remedyFeedback.value = "请选择或填写要删去的断言。"
        return
    }
    viewModelScope.launch {
        repository.dropRemedyAssertion(projectId, slotId, clean, factIds)
        _remedyFeedback.value = if (factIds.isEmpty()) {
            "已记下删去无法支撑的断言「${clean.take(18)}」；该分镜仍缺画面，不算已拍，保留待核对。"
        } else {
            "已删去 ${factIds.size} 条无法支撑的待核对断言并记下原文；该分镜仍缺画面，不算已拍。"
        }
        _remedyRevision.value += 1
    }
}

/** 撤销某槽位的暂缓 / 跳过 / 口述 / 删断言记录，回到待处理。 */
fun MainViewModel.resetRemedyDisposition(slotId: Long) {
    val projectId = _activeProjectId.value ?: return
    repository.resetRemedyDisposition(projectId, slotId)
    _remedyFeedback.value = "已恢复为待处理；请重新选择补拍 / 用已有素材 / 稍后处理 / 本次跳过。"
    _remedyRevision.value += 1
}

/** 用户主动标记 / 撤销「已离开现场」（离场只由此按钮触发，不自动判断、不采集定位）。 */
fun MainViewModel.setRemedyLeftScene(left: Boolean) {
    val projectId = _activeProjectId.value ?: return
    repository.setRemedyLeftScene(projectId, left)
    _pendingReusePrompt.value = null
    _remedyFeedback.value = if (left) {
        "已标记「已离开现场」：优先找本项目真实照片 / 视频 / 录音；口述说明、删断言、跳过都不算已拍。"
    } else {
        "已撤销「已离开现场」：可重新现场补拍。"
    }
    _remedyRevision.value += 1
}
