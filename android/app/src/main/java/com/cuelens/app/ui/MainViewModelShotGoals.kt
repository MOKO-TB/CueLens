package com.cuelens.app.ui

import androidx.lifecycle.viewModelScope
import com.cuelens.app.data.applyClipProfileCorrection
import com.cuelens.app.data.changeClipTarget
import com.cuelens.app.data.confirmClipTarget
import com.cuelens.app.data.confirmRemedyExisting
import com.cuelens.app.data.removeClipAssociation
import com.cuelens.app.data.setClipPurposeConfirmed
import com.cuelens.app.model.NarrativePurpose
import com.cuelens.app.model.QualityLabel
import com.cuelens.app.model.ShotGoalActionOutcome
import com.cuelens.app.model.ShotSize
import com.cuelens.app.model.ShotType
import kotlinx.coroutines.launch

/**
 * 任务卡 02 · 分镜目标确认 / 换目标 / 移除关联 / 用途确认 / 标签校准（ViewModel 扩展）。
 * 判定与文案全部来自 [com.cuelens.app.edge.ShotGoalEngine]，这里只负责调度、反馈与触发统一计划重算。
 */

/** 「该时间段已确认给其它目标」提示；用户点「明确复用」后按 allowReuse 再次确认。 */
data class PendingReusePrompt(
    val clipId: Long,
    val slotId: Long,
    val slotTitle: String,
    val conflictingSlotTitle: String,
    val message: String,
    val acceptMismatch: Boolean
)

/** 目标关联 / 用途确认变化后，统一计划、雷达、缺口报告与小组件同步重算。 */
internal fun MainViewModel.bumpShotGoals() {
    _shotGoalRevision.value += 1
    _calibrationRevision.value += 1
    // 任务卡 06：目标确认 / 移除 / 换目标后，收工补救方案与去重指纹同步复算。
    _remedyRevision.value += 1
}

fun MainViewModel.confirmClipTarget(
    slotId: Long,
    clipId: Long,
    allowReuse: Boolean = false,
    acceptMismatch: Boolean = false
) {
    viewModelScope.launch {
        val outcome = repository.confirmClipTarget(
            clipId = clipId,
            slotId = slotId,
            allowReuse = allowReuse,
            acceptMismatch = acceptMismatch
        )
        applyShotGoalOutcome(outcome, clipId, slotId, acceptMismatch)
    }
}

fun MainViewModel.changeClipTarget(
    clipId: Long,
    newSlotId: Long,
    allowReuse: Boolean = false,
    acceptMismatch: Boolean = false
) {
    viewModelScope.launch {
        val outcome = repository.changeClipTarget(
            clipId = clipId,
            newSlotId = newSlotId,
            allowReuse = allowReuse,
            acceptMismatch = acceptMismatch
        )
        applyShotGoalOutcome(outcome, clipId, newSlotId, acceptMismatch)
    }
}

fun MainViewModel.removeClipAssociation(clipId: Long, slotId: Long) {
    viewModelScope.launch {
        val outcome = repository.removeClipAssociation(clipId, slotId)
        applyShotGoalOutcome(outcome, clipId, slotId, acceptMismatch = false)
    }
}

fun MainViewModel.setClipPurposeConfirmed(clipId: Long, purpose: NarrativePurpose, confirmed: Boolean) {
    viewModelScope.launch {
        val outcome = repository.setClipPurposeConfirmed(clipId, purpose, confirmed)
        applyShotGoalOutcome(outcome, clipId, null, acceptMismatch = false)
    }
}

/** 用户确认「明确复用同一时间段」：按 allowReuse 重新执行刚才被拦下的确认。 */
fun MainViewModel.confirmPendingReuse() {
    val prompt = _pendingReusePrompt.value ?: return
    _pendingReusePrompt.value = null
    confirmClipTarget(
        slotId = prompt.slotId,
        clipId = prompt.clipId,
        allowReuse = true,
        acceptMismatch = prompt.acceptMismatch
    )
}

fun MainViewModel.dismissPendingReuse() {
    _pendingReusePrompt.value = null
}

/**
 * 片段标签校准：实际景别（可回到自动）+ 叙事用途（可多选：互动 / 转场 / 口述）+ 画质。
 * 中景确认口述后实际景别仍保留为中景（不再互相覆盖）。
 */
fun MainViewModel.correctClipProfile(
    clipId: Long,
    size: ShotSize?,
    purposes: Set<NarrativePurpose>,
    quality: QualityLabel
) {
    viewModelScope.launch {
        val clip = repository.getAllClipsOnce().firstOrNull { it.id == clipId } ?: return@launch
        val autoType = ShotType.fromNameSafe(clip.shotType)
        val correctedType = size?.legacyType
            ?: purposes.sortedBy { it.ordinal }.firstOrNull()?.legacyType
            ?: autoType
        calibration.correctShotType(autoType, correctedType)
        calibration.correctQuality(
            if (clip.sharpnessScore < 38 || clip.stabilityScore < 42 || clip.exposureScore < 35) {
                QualityLabel.NEEDS_RETAKE
            } else {
                QualityLabel.GOOD
            },
            quality
        )
        feedbackPreferences.persist()
        val message = repository.applyClipProfileCorrection(clipId, size, purposes, quality)
        _feedbackMessage.value = message
        bumpShotGoals()
    }
}

private fun MainViewModel.applyShotGoalOutcome(
    outcome: ShotGoalActionOutcome,
    clipId: Long,
    slotId: Long?,
    acceptMismatch: Boolean
) {
    when (outcome) {
        is ShotGoalActionOutcome.Confirmed -> {
            _pendingReusePrompt.value = null
            // 任务卡 06：任何用户确认入口（补救候选确认 / 缺口报告确认目标 / 明确复用）都记为补救确认，
            // 仅此才清除待确认补拍并在补救方案中显示「已确认」。
            repository.confirmRemedyExisting(
                projectId = outcome.target.projectId,
                slotId = outcome.target.slotId,
                clipId = clipId,
                nowMs = outcome.target.confirmedAtMs.takeIf { it > 0L } ?: System.currentTimeMillis()
            )
            _feedbackMessage.value = outcome.message
            bumpShotGoals()
        }
        is ShotGoalActionOutcome.Removed -> {
            _pendingReusePrompt.value = null
            _feedbackMessage.value = outcome.message
            bumpShotGoals()
        }
        is ShotGoalActionOutcome.PurposeUpdated -> {
            _feedbackMessage.value = outcome.message
            bumpShotGoals()
        }
        is ShotGoalActionOutcome.NeedsExplicitReuse -> {
            _pendingReusePrompt.value = if (slotId != null) {
                PendingReusePrompt(
                    clipId = clipId,
                    slotId = slotId,
                    slotTitle = outcome.slotTitle,
                    conflictingSlotTitle = outcome.conflictingSlotTitle,
                    message = outcome.message,
                    acceptMismatch = acceptMismatch
                )
            } else null
            _feedbackMessage.value = outcome.message
        }
        is ShotGoalActionOutcome.Rejected -> {
            // 拒绝错配与拒绝低画质使用不同文案（来自 ShotGoalEngine），不改变任何状态。
            _feedbackMessage.value = outcome.message
        }
    }
}
