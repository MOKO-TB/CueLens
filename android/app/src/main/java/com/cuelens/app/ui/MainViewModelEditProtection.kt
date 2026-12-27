package com.cuelens.app.ui

import androidx.lifecycle.viewModelScope
import com.cuelens.app.data.pictureReplacements
import com.cuelens.app.edge.EdgeSensitiveRegionEngine
import com.cuelens.app.edge.ManualRedactionCodec
import com.cuelens.app.history.TimelineStepExtras
import com.cuelens.app.privacy.SensitiveRedactionRules
import com.cuelens.app.quote.QuoteReshootEngine
import com.cuelens.app.quote.QuoteReshootPictureEngine
import com.cuelens.app.replace.PictureReplacementEngine
import com.cuelens.app.reshoot.GuidedReshoot
import com.cuelens.app.reshoot.ReshootRecoveryEngine
import com.cuelens.app.reshoot.ReshootRecoveryResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 任务卡 01 · 迟到听写建议与待预览补拍恢复（ViewModel 扩展）。
 * P03：由原句发起的补拍返回时，先核对同一工程 / 素材 / 字幕未被重新生成 / 原区间仍有效 / 脱敏已核实；
 * 只有全部通过才打开既有补拍预览弹窗，否则保留新拍素材并只交只读定位或引导重新选句。
 */

/** 从既有 SharedPreferences 读取当前项目的迟到听写建议；仅当项目仍是当前项目时更新 UI 状态。 */
internal fun MainViewModel.refreshPendingAutoSuggestions(projectId: Long) {
    val suggestions = repository.getPendingTranscriptionSuggestions(projectId)
    if (_activeProjectId.value == projectId) {
        _pendingAutoSuggestions.value = suggestions
    }
}

/**
 * P03：新拍候选入库后、返回核对前，先按现有端侧启发式补做一次敏感信息扫描（与进入剪辑台自动扫描同一口径，
 * 只扫描尚未扫描过的候选，不触碰时间线）。扫描失败 / 未能抽帧时保持「脱敏未核实」，由返回核对拦截插入。
 */
internal suspend fun MainViewModel.scanQuoteCandidateRedaction(clipId: Long) {
    if (!_vlmConfig.value.sensitiveRedactionEnabled) return
    val latest = repository.getClip(clipId) ?: return
    if (SensitiveRedactionRules.decodeScanInfo(latest.sensitiveScanJson)?.isScanned == true) return
    if (latest.filePath.isBlank() || !File(latest.filePath).isFile) return
    val endMs = if (latest.trimEndMs > 0L) latest.trimEndMs else latest.durationMs
    val result = withContext(Dispatchers.IO) {
        runCatching { EdgeSensitiveRegionEngine.scanClip(latest.filePath, latest.trimStartMs, endMs) }.getOrNull()
    } ?: return
    val existing = ManualRedactionCodec.decode(latest.manualRedactRegionsJson)
    val merged = SensitiveRedactionRules.mergeAutoScan(existing, result.detectedRegions)
    val autoRegions = SensitiveRedactionRules.autoSensitiveRegions(merged)
    val info = result.info.copy(autoRegions = autoRegions.size)
    runCatching {
        repository.updateClipSensitiveScan(
            clipId = latest.id,
            regionsJson = ManualRedactionCodec.encode(merged),
            scanJson = SensitiveRedactionRules.encodeScanInfo(info)
        )
    }
}

/**
 * P03：对一条携带原句上下文的补拍任务做返回核对（只读）。
 * 非原句补拍返回 null，沿用既有流程。
 */
internal suspend fun MainViewModel.evaluateQuoteReturnTask(task: GuidedReshoot): QuoteReshootEngine.ReturnDecision? {
    if (task.quote == null) return null
    val projectId = task.projectId
    task.candidateId?.let { scanQuoteCandidateRedaction(it) }
    val project = repository.getProject(projectId)
    val clips = repository.getClipsForProject(projectId)
    val cues = repository.getSubtitleCues(projectId)
    val activeProjectId = _activeProjectId.value
    val sensitiveEnabled = _vlmConfig.value.sensitiveRedactionEnabled
    return withContext(Dispatchers.IO) {
        QuoteReshootEngine.evaluateReturn(
            task = task,
            activeProjectId = activeProjectId,
            projectExists = project != null,
            clips = clips,
            cues = cues,
            candidateFileExists = { path ->
                runCatching { File(path).let { it.exists() && it.isFile } }.getOrDefault(false)
            },
            sensitiveRedactionEnabled = sensitiveEnabled
        )
    }
}

/**
 * 重进项目 / 进入剪辑台时尝试恢复待预览补拍：
 * - 读取持久化的 [com.cuelens.app.reshoot.PendingReshootRecord]，核对项目、候选片段、候选文件、锁定状态与原锚点；
 * - 原句补拍（P03）额外核对字幕未被重新生成、文本快照、原区间与脱敏：全部通过才打开既有预览弹窗；
 *   已变化时引导重新选句 / 仅交只读定位，保留新拍素材并清理待办；
 * - 非原句补拍保持原行为：恢复成功且当前处于剪辑台时直接弹出原有的补拍预览弹窗。
 */
internal fun MainViewModel.restorePendingReshootForProject(projectId: Long) {
    viewModelScope.launch {
        val record = repository.findPendingReshoot(projectId) ?: return@launch
        val project = repository.getProject(projectId)
        val clips = repository.getClipsForProject(projectId)
        val result = withContext(Dispatchers.IO) {
            ReshootRecoveryEngine.recover(
                record = record,
                projectExists = project != null,
                clips = clips,
                candidateFileExists = { path -> File(path).exists() },
                // R12：确认「只换画面 · 保留原声」后待办已清理；若进程在清理前退出，重进时只清理待办、不重复应用。
                appliedAsPictureReplacement = { task ->
                    QuoteReshootPictureEngine.findAppliedAssociation(task, repository.pictureReplacements(projectId)) != null
                }
            )
        }
        if (_activeProjectId.value != projectId) return@launch
        when (result) {
            is ReshootRecoveryResult.Restored -> {
                val task = result.task
                if (task.quote != null) {
                    if (_currentTab.value != CueTab.EDIT) return@launch
                    val decision = evaluateQuoteReturnTask(task) ?: return@launch
                    _quoteReturnDecision.value = decision
                    if (decision.isReady) {
                        val existing = _guidedReshoot.value
                        if (existing == null || existing.projectId != projectId) {
                            _guidedReshoot.value = task
                            _lockedSlotId.value = null
                        }
                    } else {
                        // 不能可靠恢复：保留新拍素材、清理待办，只交只读定位 / 重新选择。
                        repository.keepReshootAsAsset(task)
                        if (_guidedReshoot.value?.taskId == task.taskId) _guidedReshoot.value = null
                    }
                } else {
                    val existing = _guidedReshoot.value
                    if (existing == null || existing.projectId != projectId) {
                        if (_currentTab.value == CueTab.EDIT) {
                            _guidedReshoot.value = result.task
                            _lockedSlotId.value = null
                        }
                    }
                }
            }
            is ReshootRecoveryResult.Cleanup -> {
                repository.clearPendingReshoot(projectId, record.taskId)
                _feedbackMessage.value = result.message
            }
        }
    }
}

/**
 * R12：用户确认「只换画面 · 保留原声」（独立于 P03 的插入路径，不复用 `replace` 布尔值）。
 *
 * - 确认前再次做 P03 原句返回核对（同一工程 / 素材 / 字幕未重建 / 原区间有效 / 未锁定 / 脱敏已核实），
 *   不通过时按 P03 口径清理待办、保留新拍素材并只交只读定位或重选；
 * - 通过后复用 07「只换画面」校验与映射：只写**一条**换画面关联（确定性 ID，双击 / 重启不重复），清理待办；
 *   补片保持未入剪，不写片段 / 字幕 / 原声音量，成片总时长不变；
 * - 校验不通过（补片过短 / 已有重叠 / 变速或拆分无法映射 / 脱敏未核实等）时零写入、保留弹窗展示原因与退路，
 *   **不会暗中改成插入**；「插入片段」只能由用户另行主动点选；
 * - 成功时记录一次撤销步骤（只改换画面关联的整组前后状态），撤销 / 重做恢复原关联，不触碰时间线。
 */
fun MainViewModel.applyQuoteReshootPictureReplacement(sourceStartMs: Long?, sourceEndMs: Long?) {
    val task = _guidedReshoot.value ?: return
    if (_isPlacingReshoot.value) return
    if (task.quote == null || task.candidateId == null) {
        _feedbackMessage.value = "只有回到原句且候选已入库的补拍才能选择「${QuoteReshootPictureEngine.ACTION_LABEL}」。"
        return
    }
    if (_activeProjectId.value != task.projectId) {
        _feedbackMessage.value = "这段补拍属于另一个工程，当前工程未改动；请切回原工程处理。"
        return
    }
    // 双击幂等：同步置位，第二次点击 / 双击直接返回；纯写入编排另有「已生效则不重复写」兜底。
    _isPlacingReshoot.value = true
    viewModelScope.launch {
        try {
            // 1) 与 P03 相同的原句返回复核；变化时由既有只读定位 / 重选提示处理，不写关联。
            if (_activeProjectId.value != task.projectId) {
                _feedbackMessage.value = "这段补拍属于另一个工程，当前工程未改动；请切回原工程处理。"
                return@launch
            }
            val decision = evaluateQuoteReturnTask(task)
            if (decision != null && !decision.isReady) {
                _quoteReturnDecision.value = decision
                if (_guidedReshoot.value == task) _guidedReshoot.value = null
                repository.keepReshootAsAsset(task)
                _feedbackMessage.value = decision.message
                return@launch
            }
            val sensitiveEnabled = _vlmConfig.value.sensitiveRedactionEnabled
            val projectId = task.projectId
            val nowMs = System.currentTimeMillis()
            val result = withContext(Dispatchers.IO) {
                QuoteReshootPictureEngine.confirm(
                    task = task,
                    activeProjectId = _activeProjectId.value,
                    projectExists = repository.getProject(projectId) != null,
                    clips = repository.getClipsForProject(projectId),
                    cues = repository.getSubtitleCues(projectId),
                    sourceStartMs = sourceStartMs,
                    sourceEndMs = sourceEndMs,
                    existing = repository.pictureReplacements(projectId),
                    pendingStore = repository.pendingReshootStore,
                    pictureStore = repository.pictureReplacementStore,
                    journal = repository.captureJournalStore,
                    candidateFileExists = { path ->
                        runCatching { File(path).let { it.exists() && it.isFile && it.length() > 0L } }.getOrDefault(false)
                    },
                    sensitiveRedactionEnabled = sensitiveEnabled,
                    nowMs = nowMs
                )
            }
            when (result) {
                is QuoteReshootPictureEngine.ConfirmOutcome.Applied -> {
                    val msg = appliedPictureReplacementMessage(result.association, result.plan.resolved?.globalOutputStartMs, result.plan.resolved?.globalOutputEndMs)
                    if (_activeProjectId.value == task.projectId && _guidedReshoot.value == task) {
                        val snapshots = snapshotClipsForVersion(activeClips.value)
                        _guidedReshoot.value = null
                        _quoteReturnDecision.value = null
                        // 只把换画面关联的整组前后状态纳入撤销步骤；时间线 / 字幕 / 原声音量未变化。
                        pushUndoSnapshots(
                            snapshots = snapshots,
                            label = "回到原句只换画面（保留原声）",
                            afterSnapshots = snapshots,
                            extras = TimelineStepExtras(
                                pictureReplacementsBefore = result.before,
                                pictureReplacementsAfter = result.after
                            )
                        )
                        bumpPictureReplacements()
                        task.quote?.let { quote ->
                            val locate = QuoteReshootEngine.locateFor(task.projectId, activeClips.value, activeSubtitleCues.value, quote)
                            if (locate != null) requestStoryArcLocate(locate.clipId, locate.globalStartMs)
                        }
                        _feedbackMessage.value = msg
                        _planSummaryNote.value = msg
                        _pictureReplacementMessage.value = msg
                    } else {
                        bumpPictureReplacements()
                        _feedbackMessage.value = "已按「${QuoteReshootPictureEngine.ACTION_LABEL}」写入录制时的工程：补片保持未入剪，时间线未改动。"
                    }
                }
                is QuoteReshootPictureEngine.ConfirmOutcome.AlreadyApplied -> {
                    if (_guidedReshoot.value == task) {
                        _guidedReshoot.value = null
                        _quoteReturnDecision.value = null
                    }
                    bumpPictureReplacements()
                    _feedbackMessage.value = result.message
                    _planSummaryNote.value = result.message
                }
                is QuoteReshootPictureEngine.ConfirmOutcome.Blocked -> {
                    val decisionNow = result.returnDecision
                    if (decisionNow != null && !decisionNow.isReady) {
                        // 原句 / 工程 / 字幕 / 区间 / 脱敏 / 候选状态已变化：沿用 P03 处理并保留新拍素材，不写关联。
                        _quoteReturnDecision.value = decisionNow
                        if (_guidedReshoot.value == task) _guidedReshoot.value = null
                        repository.keepReshootAsAsset(task)
                        _feedbackMessage.value = result.message
                    } else {
                        // 只换画面校验未通过：零写入，保留弹窗让用户调整补片范围或改选插入 / 仅存素材（不暗中改成插入）。
                        _feedbackMessage.value = result.message
                    }
                }
                is QuoteReshootPictureEngine.ConfirmOutcome.Failed -> {
                    // 写入失败：时间线、原关联与待办均保持不变，弹窗可重试。
                    _feedbackMessage.value = "保存「${QuoteReshootPictureEngine.ACTION_LABEL}」失败：${result.message}（时间线与原关联未改动）"
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _feedbackMessage.value = "保存「${QuoteReshootPictureEngine.ACTION_LABEL}」失败：${e.message ?: "未知错误"}（时间线与原关联未改动）"
        } finally {
            _isPlacingReshoot.value = false
        }
    }
}

private fun appliedPictureReplacementMessage(
    association: com.cuelens.app.replace.PictureReplacementAssociation,
    globalStartMs: Long?,
    globalEndMs: Long?
): String {
    val fmt = PictureReplacementEngine::fmt
    val global = if (globalStartMs != null && globalEndMs != null) {
        "（成片 ${fmt(globalStartMs)}–${fmt(globalEndMs)}）"
    } else {
        ""
    }
    return "已按「${QuoteReshootPictureEngine.ACTION_LABEL}」生效：主片 #${association.mainClipId} 源 " +
        "${fmt(association.targetStartMs)}–${fmt(association.targetEndMs)} 换为补片 #${association.supplementClipId} 画面$global（静音）；" +
        "补片保持未入剪；主片原声、字幕与成片总时长不变。可在剪辑台「换画面」卡一键返回原画面，或撤销一次恢复原关联。"
}
