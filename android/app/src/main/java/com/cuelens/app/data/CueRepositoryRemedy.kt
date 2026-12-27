package com.cuelens.app.data

import com.cuelens.app.camera.StableRangeRecord
import com.cuelens.app.remedy.LeaveRemedyState
import com.cuelens.app.remedy.RemedyAction
import com.cuelens.app.remedy.RemedyTransitions

/**
 * 任务卡 06 · 仓库层的收工补救操作：只读写既有 `cuelens_settings` 的 `shot_remedy_project_<id>_v1` 键，
 * 纯规则全部在 [RemedyTransitions] / [com.cuelens.app.remedy.LeaveRemedyEngine] 中（可 JVM 单测）。
 *
 * 不变量：只有用户确认（确认补拍候选 / 确认已有素材关系）会写入 `confirmedAtMs`；
 * 稍后处理、本次跳过、口述说明、删掉无法支撑的断言都不算已拍，引擎缺口保持不变。
 */

internal fun CueRepository.getRemedyState(projectId: Long): LeaveRemedyState = remedyStore.get(projectId)

/** 读取当前全部稳定区间记录（任务卡 05 的有效区间），按源文件路径索引，供补救引擎计算素材有效时长。 */
internal fun CueRepository.stableRangeRecordsByFilePath(): Map<String, StableRangeRecord> =
    stableRangeStore.all().associateBy { it.filePath }

private fun CueRepository.updateRemedy(
    projectId: Long,
    transform: (LeaveRemedyState) -> LeaveRemedyState
): LeaveRemedyState {
    val current = remedyStore.get(projectId)
    val next = transform(current)
    if (next != current) remedyStore.save(projectId, next)
    return next
}

/** 记录已提示的实质性缺口指纹；返回是否发生变化（用于「同项目同指纹不反复弹窗」）。 */
internal fun CueRepository.markRemedyPromptSeen(
    projectId: Long,
    fingerprint: String
): Boolean {
    val current = remedyStore.get(projectId)
    if (current.promptFingerprint == fingerprint) return false
    remedyStore.save(projectId, RemedyTransitions.markPromptSeen(current, fingerprint))
    return true
}

internal fun CueRepository.isRemedyPromptSeen(projectId: Long, fingerprint: String): Boolean =
    remedyStore.get(projectId).promptFingerprint == fingerprint

/** 用户主动点击「我已离开现场」/「撤销已离开现场」。 */
internal fun CueRepository.setRemedyLeftScene(
    projectId: Long,
    left: Boolean,
    nowMs: Long = System.currentTimeMillis()
): LeaveRemedyState = updateRemedy(projectId) { RemedyTransitions.setLeftScene(it, left, nowMs) }

/** 用户点「现在补拍」：记录分镜 + 任务标识的待办（录制票据同时带上同一任务标识）。 */
internal fun CueRepository.startRemedyShoot(
    projectId: Long,
    taskId: String,
    slotId: Long,
    title: String,
    nowMs: Long = System.currentTimeMillis()
): LeaveRemedyState = updateRemedy(projectId) {
    RemedyTransitions.startShoot(it, taskId, slotId, title, nowMs)
}

/** 补拍候选入库后记录候选片段（仍待用户确认，不消除缺口）。 */
internal fun CueRepository.noteRemedyCandidate(
    projectId: Long,
    taskId: String,
    clipId: Long
): LeaveRemedyState = updateRemedy(projectId) { RemedyTransitions.noteCandidate(it, taskId, clipId) }

/** 重新拍摄时清掉旧候选映射（旧候选仍保留为素材）。 */
internal fun CueRepository.clearRemedyCandidate(
    projectId: Long,
    taskId: String
): LeaveRemedyState = updateRemedy(projectId) { RemedyTransitions.clearCandidate(it, taskId) }

/** 用户确认补拍候选（预览插入 / 替换成功）后才消除缺口。 */
internal fun CueRepository.confirmRemedyShoot(
    projectId: Long,
    taskId: String,
    clipId: Long,
    nowMs: Long = System.currentTimeMillis()
): LeaveRemedyState = updateRemedy(projectId) { RemedyTransitions.confirmShoot(it, taskId, clipId, nowMs) }

/**
 * 用户确认「用已有素材」与目标的关系（含在缺口报告里确认目标、明确复用后确认等所有确认入口）。
 * 仅当该槽位存在补救待办 / 处置 / 删断言记录时才写入确认，避免给无补救记录的项目平白写偏好键。
 */
internal fun CueRepository.confirmRemedyExisting(
    projectId: Long,
    slotId: Long,
    clipId: Long,
    nowMs: Long = System.currentTimeMillis(),
    force: Boolean = false
): LeaveRemedyState = updateRemedy(projectId) { current ->
    val relevant = force ||
        current.pendingShoot?.slotId == slotId ||
        current.recordFor(slotId) != null ||
        current.droppedAssertions.any { it.slotId == slotId }
    if (!relevant) current else RemedyTransitions.confirmUseExisting(current, slotId, clipId, nowMs = nowMs)
}

/** 非确认类处置：稍后处理 / 本次跳过 / 口述说明（都不算已拍）。 */
internal fun CueRepository.deferRemedyGap(
    projectId: Long,
    slotId: Long,
    action: RemedyAction,
    note: String = "",
    nowMs: Long = System.currentTimeMillis()
): LeaveRemedyState = updateRemedy(projectId) { RemedyTransitions.defer(it, slotId, action, note, nowMs) }

/**
 * 删掉无法支撑的断言：只删除用户明确选中的**待核对**事实行（`verified = 0` 且属于本项目），
 * 并在补救状态里记录断言原文；仍缺画面，不算已拍。无事实行被删时也记录断言原文。
 */
internal suspend fun CueRepository.dropRemedyAssertion(
    projectId: Long,
    slotId: Long,
    text: String,
    factIds: Set<Long>,
    nowMs: Long = System.currentTimeMillis()
): LeaveRemedyState {
    val clean = factIds.filter { it > 0L }.distinct()
    if (clean.isNotEmpty()) {
        dao.deleteUnverifiedFactChecks(projectId, clean)
    }
    return updateRemedy(projectId) {
        RemedyTransitions.defer(it, slotId, RemedyAction.DROP_ASSERTION, text, nowMs, factIds = clean)
    }
}

/** 撤销某槽位的暂缓 / 跳过 / 口述 / 删断言记录，回到待处理。 */
internal fun CueRepository.resetRemedyDisposition(
    projectId: Long,
    slotId: Long
): LeaveRemedyState = updateRemedy(projectId) { RemedyTransitions.resetDisposition(it, slotId) }
