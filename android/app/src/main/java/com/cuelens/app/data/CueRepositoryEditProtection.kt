package com.cuelens.app.data

import com.cuelens.app.capture.CaptureSessionEngine
import com.cuelens.app.capture.CaptureTicket
import com.cuelens.app.edit.BackgroundAnalysisToken
import com.cuelens.app.model.FrameMetrics
import com.cuelens.app.reshoot.GuidedReshoot
import com.cuelens.app.util.ThumbnailManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 任务卡 01 · 仓库层编辑保护实现（委托给纯逻辑编排 [EditCommitOrchestrator]）。
 * 事务与 DAO 由 [RoomEditCommitStore] 提供；本文件只负责加锁、构造请求与媒体探测。
 */

internal suspend fun CueRepository.beginBackgroundAnalysisImpl(projectId: Long, clipId: Long): BackgroundAnalysisToken =
    editFenceMutex.withLock {
        editFenceStore.beginAnalysisTask(projectId, clipId)
    }

internal suspend fun CueRepository.commitAutoTranscriptionImpl(
    token: BackgroundAnalysisToken,
    payload: EditCommitOrchestrator.AutoTranscriptionPayload,
    nowMs: Long
): EditCommitOrchestrator.AutoTranscriptionCommitOutcome = editFenceMutex.withLock {
    val outcome = EditCommitOrchestrator.commitAutoTranscription(
        store = editCommitStore,
        fence = editFenceStore,
        suggestions = pendingSuggestionStore,
        guardStore = factManualGuardStore,
        token = token,
        payload = payload,
        nowMs = nowMs
    )
    // 任务卡 08：自动听写真正写入字幕后，登记「原始转写」作为可追溯原句基线（不覆盖已有记录）。
    if (outcome is EditCommitOrchestrator.AutoTranscriptionCommitOutcome.Applied) {
        recordAutoTranscriptionMeaningBaselines(token.projectId, token.clipId, nowMs)
    }
    outcome
}

internal suspend fun CueRepository.applyPendingTranscriptionSuggestionImpl(
    projectId: Long,
    clipId: Long,
    nowMs: Long
): EditCommitOrchestrator.AutoTranscriptionCommitOutcome = editFenceMutex.withLock {
    val outcome = EditCommitOrchestrator.applyPendingSuggestion(
        store = editCommitStore,
        fence = editFenceStore,
        suggestions = pendingSuggestionStore,
        guardStore = factManualGuardStore,
        projectId = projectId,
        clipId = clipId,
        nowMs = nowMs
    )
    // 任务卡 08：用户显式采用迟到的自动听写建议后，同样登记原始转写基线（已有原句记录仍优先保留）。
    if (outcome is EditCommitOrchestrator.AutoTranscriptionCommitOutcome.Applied) {
        recordAutoTranscriptionMeaningBaselines(projectId, clipId, nowMs)
    }
    outcome
}

internal fun CueRepository.beginCaptureSessionImpl(
    projectId: Long,
    slotId: Long?,
    reshootTaskId: String?,
    nowMs: Long
): CaptureTicket? {
    if (projectId <= 0L) return null
    val sequence = captureSequenceNext()
    val ticket = CaptureSessionEngine.createTicket(
        projectId = projectId,
        slotId = slotId,
        reshootTaskId = reshootTaskId,
        nowMs = nowMs,
        sequence = sequence
    )
    captureJournalStore.recordTicket(ticket, nowMs)
    return ticket
}

private val captureSequence = java.util.concurrent.atomic.AtomicLong(0L)

private fun captureSequenceNext(): Long = captureSequence.incrementAndGet()

internal suspend fun CueRepository.saveCapturedClipFromTicketImpl(
    ticket: CaptureTicket,
    filePath: String,
    durationMs: Long,
    metrics: FrameMetrics,
    voiceNote: String,
    locationHint: String,
    bookmarksJson: String,
    pendingReshootTask: GuidedReshoot?,
    activeProjectIdAtSave: Long?,
    nowMs: Long
): EditCommitOrchestrator.CaptureSaveOutcome = captureSaveMutex.withLock {
    val request = EditCommitOrchestrator.CaptureSaveRequest(
        ticket = ticket,
        filePath = filePath,
        durationMs = durationMs,
        voiceNote = voiceNote,
        metrics = metrics,
        locationHint = locationHint,
        bookmarksJson = bookmarksJson,
        holdForReview = pendingReshootTask != null,
        pendingReshootTask = pendingReshootTask,
        goalState = shotGoalStore.get(ticket.projectId)
    )
    val outcome = EditCommitOrchestrator.saveCaptureAtomically(
        store = editCommitStore,
        journal = captureJournalStore,
        pendingReshoots = pendingReshootStore,
        request = request,
        activeProjectIdAtSave = activeProjectIdAtSave,
        nowMs = nowMs,
        probe = { probeCaptureForSave(filePath, thumbnailPath = "") }
    )
    // 任务卡 02 · 自动归位：用户在录制前明确锁定了槽位（票据 slotId 非空）且素材画质可用时，
    // 保存成功后把该素材（来源 + 整段有效时间）记为目标的用户确认关联；之后统一引擎按当前片段重算「已确认 / 已入剪」。
    // 任务卡 06：带补拍任务的候选先挂起待预览（pendingReshootTask != null / holdForReview），入库时不得自动归位，
    // 只有用户在预览里确认（applyReshootTaskImpl 的确认分支）后才消除对应缺口。
    if (outcome is EditCommitOrchestrator.CaptureSaveOutcome.Saved &&
        !outcome.duplicate &&
        ticket.slotId != null &&
        !metrics.isLowQuality &&
        pendingReshootTask == null
    ) {
        recordAutoConfirmedTargetForLockedSlot(
            projectId = ticket.projectId,
            slotId = ticket.slotId,
            filePath = filePath,
            durationMs = durationMs.coerceAtLeast(1000L),
            nowMs = nowMs
        )
    }
    return outcome
}

/**
 * 兼容旧入口（局域网接力 / 相册导入 / 旧调用方）：内部仍走同一套录制票据 + 原子入库流程。
 * 任何一步失败都会抛异常，调用方按原语义处理。
 */
internal suspend fun CueRepository.saveCapturedClipImpl(
    projectId: Long,
    filePath: String,
    durationMs: Long,
    metrics: FrameMetrics,
    voiceNote: String,
    locationHint: String,
    lockedSlotId: Long?,
    thumbnailPath: String,
    bookmarksJson: String,
    mediaSourceType: String,
    holdForReview: Boolean
): Long {
    val now = System.currentTimeMillis()
    val ticket = CaptureTicket(
        ticketId = "adhoc-$now-${adHocTicketSequence.incrementAndGet()}",
        projectId = projectId,
        slotId = lockedSlotId,
        reshootTaskId = null,
        startedAtMs = now
    )
    captureJournalStore.recordTicket(ticket, now)
    val outcome = captureSaveMutex.withLock {
        EditCommitOrchestrator.saveCaptureAtomically(
            store = editCommitStore,
            journal = captureJournalStore,
            pendingReshoots = pendingReshootStore,
            request = EditCommitOrchestrator.CaptureSaveRequest(
                ticket = ticket,
                filePath = filePath,
                durationMs = durationMs,
                voiceNote = voiceNote,
                metrics = metrics,
                locationHint = locationHint,
                bookmarksJson = bookmarksJson,
                mediaSourceType = mediaSourceType,
                holdForReview = holdForReview,
                goalState = shotGoalStore.get(projectId)
            ),
            activeProjectIdAtSave = projectId,
            nowMs = now,
            probe = { probeCaptureForSave(filePath, thumbnailPath) }
        )
    }
    return when (outcome) {
        is EditCommitOrchestrator.CaptureSaveOutcome.Saved -> {
            if (!outcome.duplicate && lockedSlotId != null && !metrics.isLowQuality) {
                recordAutoConfirmedTargetForLockedSlot(
                    projectId = projectId,
                    slotId = lockedSlotId,
                    filePath = filePath,
                    durationMs = durationMs.coerceAtLeast(1000L),
                    nowMs = now
                )
            }
            outcome.clipId
        }
        is EditCommitOrchestrator.CaptureSaveOutcome.Failed -> throw IllegalStateException(outcome.message)
    }
}

/**
 * 媒体探测：文件是否存在 / 可读、生成缩略图。由编排层在数据库事务之外调用，避免 IO 占用写事务；
 * 探测失败时数据库不会发生任何写入。
 */
internal suspend fun CueRepository.probeCaptureForSave(
    filePath: String,
    thumbnailPath: String
): EditCommitOrchestrator.CaptureProbeResult {
    val file = File(filePath)
    if (!file.exists() || file.length() <= 0L) {
        return EditCommitOrchestrator.CaptureProbeResult(fileExists = false)
    }
    val resolvedThumb = if (thumbnailPath.isNotBlank()) {
        thumbnailPath
    } else {
        withContext(Dispatchers.IO) {
            runCatching { ThumbnailManager.generateThumbnail(appContext, filePath).orEmpty() }.getOrDefault("")
        }
    }
    return EditCommitOrchestrator.CaptureProbeResult(fileExists = true, thumbnailPath = resolvedThumb)
}

internal suspend fun CueRepository.applyReshootTaskImpl(
    task: GuidedReshoot,
    replace: Boolean,
    nowMs: Long,
    candidateRange: Pair<Long, Long>? = null,
    muteCandidate: Boolean = false
): EditCommitOrchestrator.ReshootApplyOutcome = captureSaveMutex.withLock {
    val outcome = EditCommitOrchestrator.applyReshootAtomically(
        store = editCommitStore,
        pendingReshoots = pendingReshootStore,
        journal = captureJournalStore,
        task = task,
        replace = replace,
        nowMs = nowMs,
        candidateRange = candidateRange,
        muteCandidate = muteCandidate
    )
    // 任务卡 02 · 自动归位：用户确认把补拍候选放入时间线后，若它属于某个分镜目标，则补记为目标的已确认关联
    // （候选在入库时因画质 / 旧数据等原因尚未确认时也能在确认插入后生效；已有同来源同时间段关联时幂等）。
    if (outcome is EditCommitOrchestrator.ReshootApplyOutcome.Applied && task.slotId != null) {
        val candidate = outcome.after.firstOrNull { it.id == outcome.candidateClipId }
        if (candidate != null) {
            recordAutoConfirmedTargetForLockedSlot(
                projectId = task.projectId,
                slotId = task.slotId,
                filePath = candidate.filePath,
                durationMs = candidate.durationMs,
                nowMs = nowMs
            )
        }
    }
    outcome
}

internal suspend fun CueRepository.clearPendingReshootImpl(projectId: Long, taskId: String): Boolean =
    if (taskId.isBlank()) pendingReshootStore.remove(projectId) else pendingReshootStore.removeIfMatches(projectId, taskId)

internal suspend fun CueRepository.keepReshootAsAssetImpl(task: GuidedReshoot, nowMs: Long) {
    EditCommitOrchestrator.keepReshootAsAsset(
        pendingReshoots = pendingReshootStore,
        journal = captureJournalStore,
        task = task,
        nowMs = nowMs
    )
}
