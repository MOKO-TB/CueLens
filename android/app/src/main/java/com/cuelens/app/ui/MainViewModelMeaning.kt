package com.cuelens.app.ui

import android.util.Log
import androidx.lifecycle.viewModelScope
import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.CueRepository
import com.cuelens.app.data.FactCheckEntity
import com.cuelens.app.data.ProjectEntity
import com.cuelens.app.data.SubtitleCueEntity
import com.cuelens.app.data.meaningConfirmSource
import com.cuelens.app.data.meaningDecisions
import com.cuelens.app.data.meaningRemoveDecision
import com.cuelens.app.data.meaningSaveBaselines
import com.cuelens.app.data.meaningSaveDecision
import com.cuelens.app.data.meaningSources
import com.cuelens.app.data.pictureReplacements
import com.cuelens.app.history.TimelineStepExtras
import com.cuelens.app.meaning.MeaningCheckEngine
import com.cuelens.app.meaning.MeaningCheckReport
import com.cuelens.app.meaning.MeaningClipInput
import com.cuelens.app.meaning.MeaningCueInput
import com.cuelens.app.meaning.MeaningDecision
import com.cuelens.app.meaning.MeaningDecisionKind
import com.cuelens.app.meaning.MeaningFactInput
import com.cuelens.app.meaning.MeaningFinding
import com.cuelens.app.meaning.MeaningInput
import com.cuelens.app.meaning.MeaningPictureInput
import com.cuelens.app.meaning.MeaningRestoreAction
import com.cuelens.app.meaning.MeaningSemantics
import com.cuelens.app.meaning.MeaningSourceKind
import com.cuelens.app.meaning.MeaningText
import com.cuelens.app.quote.QuoteCueRewrite
import com.cuelens.app.replace.PictureReplacementEngine
import com.cuelens.app.replace.ReplacementStatus
import com.cuelens.app.replace.ResolvedPictureReplacement
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * 任务卡 08 · 原意检查 ViewModel 层：
 * - 把工程真实字段映射为 [MeaningInput] 并调用只读的 [MeaningCheckEngine]；
 * - 登记原句基线、保存人工确认（绑定原句 + 剪辑版本指纹）、记录确认 / 修正原句；
 * - 用户明确确认「恢复原片段」时才改动时间线 / 字幕，改动前重新校验定位可靠性，改动后记录一次可撤销步骤。
 *
 * 注意：提示本身绝不自动改写成片，也不会因为出现提示而改动任何文本或时间线。
 */

internal fun MeaningClipInput.toMeaningClipInput(): MeaningClipInput = this

internal fun ClipEntity.toMeaningClipInput(): MeaningClipInput = MeaningClipInput(
    clipId = id,
    timelineOrder = timelineOrder,
    filePath = filePath,
    durationMs = durationMs,
    trimStartMs = trimStartMs,
    trimEndMs = trimEndMs,
    speed = speed,
    includeInEdit = includeInEdit,
    voiceNote = voiceNote,
    subtitleDraft = subtitleDraft,
    asrEngineLabel = ""
)

internal fun SubtitleCueEntity.toMeaningCueInput(): MeaningCueInput =
    MeaningCueInput(cueId = id, clipId = clipId, startMs = startMs, endMs = endMs, textZh = textZh)

internal fun FactCheckEntity.toMeaningFactInput(): MeaningFactInput = MeaningFactInput(
    factId = id,
    clipId = sourceClipId,
    category = category,
    label = label,
    valueText = valueText,
    verified = verified
)

internal fun resolvedPictureReplacementsToMeaning(resolved: List<ResolvedPictureReplacement>): List<MeaningPictureInput> =
    resolved.filter { it.status == ReplacementStatus.VALID }.map { r ->
        val label = r.supplementClip?.let { c ->
            MeaningText.clean(c.subtitleDraft).ifBlank { MeaningText.clean(c.voiceNote) }
                .ifBlank { c.filePath.substringAfterLast('/').substringAfterLast('\\') }
        }.orEmpty()
        MeaningPictureInput(
            associationId = r.associationId,
            mainClipId = r.mainClipId,
            supplementClipId = r.supplementClipId,
            targetStartMs = r.targetStartMs,
            targetEndMs = r.targetEndMs,
            valid = true,
            supplementLabel = label.take(16)
        )
    }

internal fun buildMeaningInput(
    project: ProjectEntity,
    clips: List<ClipEntity>,
    cues: List<SubtitleCueEntity>,
    facts: List<FactCheckEntity>,
    pictures: List<ResolvedPictureReplacement>,
    storedSources: List<com.cuelens.app.meaning.MeaningSourceRecord>,
    decisions: List<MeaningDecision>,
    nowMs: Long = System.currentTimeMillis()
): MeaningInput = MeaningInput(
    projectId = project.id,
    projectTitle = project.title,
    clips = clips.map { it.toMeaningClipInput() },
    cues = cues.map { it.toMeaningCueInput() },
    pictureChanges = resolvedPictureReplacementsToMeaning(pictures),
    storedSources = storedSources,
    decisions = decisions,
    facts = facts.map { it.toMeaningFactInput() },
    nowMs = nowMs
)

/** 读取仓库最新数据做一次即时评估（不受 StateFlow 懒加载 / 订阅延迟影响，用于恢复前校验与基线登记）。 */
internal suspend fun MainViewModel.computeMeaningReportNow(projectId: Long): MeaningCheckReport {
    val project = repository.getProject(projectId) ?: return MeaningCheckReport.EMPTY
    val clips = repository.getClipsForProject(projectId)
    val cues = repository.getSubtitleCues(projectId)
    val facts = runCatching { repository.getFactChecks(projectId) }.getOrDefault(emptyList())
    val pictures = PictureReplacementEngine.resolveAll(
        projectId = projectId,
        clips = clips,
        associations = repository.pictureReplacements(projectId),
        fileExists = { path ->
            path.isNotBlank() && java.io.File(path).let { it.exists() && it.isFile && it.length() > 0L }
        },
        sensitiveRedactionEnabled = _vlmConfig.value.sensitiveRedactionEnabled
    )
    val input = buildMeaningInput(
        project = project,
        clips = clips,
        cues = cues,
        facts = facts,
        pictures = pictures,
        storedSources = repository.meaningSources(projectId),
        decisions = repository.meaningDecisions(projectId)
    )
    return MeaningCheckEngine.evaluate(input)
}

/**
 * 登记原句基线：为尚未记录过的高频句子（逐句字幕 / 片段级口述或字幕稿）保存「当前文本 + 来源 + 可信度」。
 * 已有记录（尤其是用户确认 / 修正过的原句）永不被覆盖；由进入工程 / 打开原意检查时调用。
 */
internal suspend fun MainViewModel.seedMeaningBaselinesFor(projectId: Long) {
    if (projectId <= 0L) return
    val project = repository.getProject(projectId) ?: return
    val clips = repository.getClipsForProject(projectId)
    val cues = repository.getSubtitleCues(projectId)
    val input = MeaningInput(
        projectId = projectId,
        projectTitle = project.title,
        clips = clips.map { it.toMeaningClipInput() },
        cues = cues.map { it.toMeaningCueInput() },
        storedSources = repository.meaningSources(projectId),
        decisions = emptyList(),
        nowMs = System.currentTimeMillis()
    )
    val report = runCatching { MeaningCheckEngine.evaluate(input) }.getOrNull() ?: return
    val saved = runCatching { repository.meaningSaveBaselines(report.newSourceRecords) }.getOrDefault(0)
    if (saved > 0 && _activeProjectId.value == projectId) bumpMeaning()
}

internal fun MainViewModel.bumpMeaning() {
    _meaningRevision.value = _meaningRevision.value + 1
}

/** 打开原意检查前：先登记当前基线（这样之后改动才能被对比出来）并刷新一次评估。 */
fun MainViewModel.openMeaningCheck() {
    val projectId = _activeProjectId.value ?: return
    _meaningMessage.value = null
    viewModelScope.launch {
        seedMeaningBaselinesFor(projectId)
        bumpMeaning()
    }
}

private fun MainViewModel.meaningActiveProjectId(): Long? = _activeProjectId.value

/** 保留当前剪法（跳过本条提示）：绑定本次原句与剪辑版本，只对当前指纹生效。 */
fun MainViewModel.keepMeaningCurrent(finding: MeaningFinding) {
    val projectId = meaningActiveProjectId() ?: return
    if (finding.projectId != projectId) return
    saveMeaningDecision(finding, MeaningDecisionKind.KEEP_CURRENT)
    _meaningMessage.value = "已保留当前剪法：只对本次原句与当前剪辑版本生效；改动相关内容后会重新检查。"
}

/** 明确授权改写：仅在用户主动点击时记录，与「保留当前剪法」一样按本次原句 + 剪辑版本绑定。 */
fun MainViewModel.authorizeMeaningRewrite(finding: MeaningFinding) {
    val projectId = meaningActiveProjectId() ?: return
    if (finding.projectId != projectId) return
    saveMeaningDecision(finding, MeaningDecisionKind.AUTHORIZED_REWRITE)
    _meaningMessage.value = "已标记为明确授权改写：只对本次原句与当前剪辑版本生效；改动后重新检查。"
}

/** 已核对新画面（仅提示类）：只跳过画面提示；若同一句还有文本风险，仍会保留文本提示。 */
fun MainViewModel.acknowledgeMeaningPicture(finding: MeaningFinding) {
    val projectId = meaningActiveProjectId() ?: return
    if (finding.projectId != projectId) return
    saveMeaningDecision(finding, MeaningDecisionKind.ACKNOWLEDGED_PICTURE)
    _meaningMessage.value = "已核对新画面（仅提示，不再重复提醒）；换画面或剪辑改动后会重新提示。"
}

private fun MainViewModel.saveMeaningDecision(finding: MeaningFinding, kind: MeaningDecisionKind) {
    val projectId = finding.projectId
    // 同一句、同一类确认只保留最新一条；指纹绑定在记录里，内容变化后旧确认自动失效
    repository.meaningDecisions(projectId)
        .filter { it.utteranceKey == finding.utteranceKey && it.kind == kind }
        .forEach { repository.meaningRemoveDecision(it.decisionId) }
    if (kind != MeaningDecisionKind.ACKNOWLEDGED_PICTURE) {
        repository.meaningDecisions(projectId)
            .filter {
                it.utteranceKey == finding.utteranceKey &&
                    (it.kind == MeaningDecisionKind.KEEP_CURRENT || it.kind == MeaningDecisionKind.AUTHORIZED_REWRITE || it.kind == MeaningDecisionKind.ACKNOWLEDGED_PICTURE)
            }
            .forEach { repository.meaningRemoveDecision(it.decisionId) }
    }
    val decision = MeaningDecision(
        decisionId = "dec:$projectId:${kind.name}:${finding.utteranceKey}",
        projectId = projectId,
        utteranceKey = finding.utteranceKey,
        kind = kind,
        boundSourceText = finding.originalText,
        boundEditFingerprint = finding.editFingerprint,
        createdAtMs = System.currentTimeMillis(),
        note = if (kind == MeaningDecisionKind.AUTHORIZED_REWRITE) "用户明确授权改写" else ""
    )
    repository.meaningSaveDecision(decision)
    bumpMeaning()
}

/**
 * 确认 / 修正原句：用户在听原声后保存「我确认的原句」（可同时修正转写）。
 * 保存后可信度提升为高、比较基准切换到确认原句；低可信造成的「自动恢复不可用」随之解除。
 */
fun MainViewModel.confirmMeaningSource(finding: MeaningFinding, text: String) {
    val projectId = meaningActiveProjectId() ?: return
    if (finding.projectId != projectId) return
    val clean = text.trim()
    if (clean.isBlank()) {
        _meaningMessage.value = "原句不能为空，未保存。"
        return
    }
    val transcript = repository.meaningSources(projectId).firstOrNull { it.utteranceKey == finding.utteranceKey }
    val clipId = finding.clipId ?: transcript?.clipId
    if (clipId == null || clipId <= 0L || finding.utteranceKey.contains("+")) {
        _meaningMessage.value = "这条是跨句合并的提示，无法单独确认原句；请到字幕编辑中核对。"
        return
    }
    val kind = transcript?.kind ?: if (finding.sourceKind == MeaningSourceKind.CLIP_LEVEL) MeaningSourceKind.CLIP_LEVEL else MeaningSourceKind.TIMED_CUE
    val updated = repository.meaningConfirmSource(
        projectId = projectId,
        utteranceKey = finding.utteranceKey,
        confirmedText = clean,
        clipId = clipId,
        kind = kind,
        sourceStartMs = finding.sourceStartMs ?: transcript?.sourceStartMs,
        sourceEndMs = finding.sourceEndMs ?: transcript?.sourceEndMs,
        nowMs = System.currentTimeMillis()
    )
    if (updated == null) {
        _meaningMessage.value = "保存原句失败：找不到对应片段，未改动。"
        return
    }
    bumpMeaning()
    _meaningMessage.value = if (updated.correctedText.isNotBlank()) {
        "已保存你修正的原句并确认；后续按确认后的原句重新检查。"
    } else {
        "已确认原句；后续按确认后的原句重新检查。"
    }
}

fun MainViewModel.dismissMeaningMessage() {
    _meaningMessage.value = null
}

/**
 * 用户明确点击「确认恢复」：重新计算并校验该条仍存在、指纹一致、定位可靠后才改动；
 * 恢复前先由弹窗预览；恢复后记录一次可撤销步骤（含字幕改写 / 裁剪 / 入剪 / 字幕稿），撤销一次即可还原。
 */
fun MainViewModel.applyMeaningRestore(finding: MeaningFinding) {
    val projectId = meaningActiveProjectId() ?: return
    if (finding.projectId != projectId) {
        _meaningMessage.value = "当前工程已切换，未改动时间线。"
        return
    }
    viewModelScope.launch {
        try {
            val fresh = computeMeaningReportNow(projectId)
            val current = fresh.findings.firstOrNull {
                it.findingId == finding.findingId && it.editFingerprint == finding.editFingerprint
            }
            val spec = current?.restore
            if (current == null || spec == null || !spec.reliable || current.skipped) {
                _meaningMessage.value = "当前剪辑或确认状态已变化，该恢复已不可用：未改动时间线，请重新查看原意检查。"
                return@launch
            }
            val clipsNow = repository.getClipsForProject(projectId)
            val clip = clipsNow.firstOrNull { it.id == spec.clipId }
            if (clip == null) {
                _meaningMessage.value = "原片段已不存在，未改动时间线。"
                return@launch
            }
            val beforeSnapshots = snapshotClipsForVersion(clipsNow)
            var cueRewrite: QuoteCueRewrite? = null
            var appliedLabel = spec.action.label
            when (spec.action) {
                MeaningRestoreAction.REINCLUDE_CLIP -> {
                    repository.updateClipInclude(clip.id, true)
                }
                MeaningRestoreAction.RESTORE_TRIM -> {
                    val newStart = spec.newTrimStartMs ?: clip.trimStartMs
                    val newEnd = spec.newTrimEndMs ?: clip.durationMs
                    val validRange = newStart >= 0L && newEnd > newStart &&
                        (clip.durationMs <= 0L || newEnd <= clip.durationMs) &&
                        (spec.cueStartMs == null || newStart <= spec.cueStartMs) &&
                        (spec.cueEndMs == null || newEnd >= spec.cueEndMs)
                    if (!validRange) {
                        _meaningMessage.value = "恢复范围校验失败（裁剪范围无法覆盖原句），未改动时间线。"
                        return@launch
                    }
                    repository.updateClipTrim(clip.id, newStart, newEnd)
                }
                MeaningRestoreAction.RESTORE_CUE_TEXT, MeaningRestoreAction.REINSERT_CUE -> {
                    val beforeCues = repository.getSubtitleCuesForClip(clip.id)
                    val afterCues: List<SubtitleCueEntity>
                    if (spec.action == MeaningRestoreAction.RESTORE_CUE_TEXT) {
                        val cueId = spec.cueId
                        if (beforeCues.none { it.id == cueId }) {
                            _meaningMessage.value = "对应字幕句已变化或不存在，未改动字幕；请重新查看原意检查。"
                            return@launch
                        }
                        afterCues = beforeCues.map { cue ->
                            if (cue.id == cueId) cue.copy(textZh = spec.restoreText) else cue
                        }
                    } else {
                        if (beforeCues.any { cue -> cue.startMs == spec.cueStartMs && cue.endMs == spec.cueEndMs && MeaningText.clean(cue.textZh) == MeaningText.clean(spec.restoreText) }) {
                            _meaningMessage.value = "原句字幕已经存在，无需重复恢复。"
                            return@launch
                        }
                        afterCues = beforeCues + SubtitleCueEntity(
                            projectId = projectId,
                            clipId = clip.id,
                            startMs = spec.cueStartMs ?: 0L,
                            endMs = spec.cueEndMs ?: 0L,
                            textZh = spec.restoreText
                        )
                    }
                    repository.replaceSubtitleCuesForClip(projectId, clip.id, afterCues)
                    cueRewrite = QuoteCueRewrite(clipId = clip.id, before = beforeCues, after = afterCues)
                }
                MeaningRestoreAction.RESTORE_CLIP_SUBTITLE -> {
                    repository.updateClipSubtitle(clip.id, spec.restoreText)
                }
            }
            val afterClips = repository.getClipsForProject(projectId)
            pushUndoSnapshots(
                snapshots = beforeSnapshots,
                label = "恢复原句片段（原意检查）",
                afterSnapshots = snapshotClipsForVersion(afterClips),
                extras = cueRewrite?.let { TimelineStepExtras(cueRewrites = listOf(it)) }
            )
            bumpMeaning()
            val afterCueNote = if (cueRewrite != null) "已按原句恢复字幕并刷新字幕时间轴；" else ""
            _meaningMessage.value = "已恢复原片段（$appliedLabel）：${afterCueNote}原句重新回到成片，可撤销一次恢复原状。"
            _planSummaryNote.value = _meaningMessage.value
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("MeaningCheck", "restore failed", e)
            _meaningMessage.value = "恢复失败：${e.message ?: "未知错误"}（时间线未改动，请重试）。"
        }
    }
}

/** 撤销一次「原意检查恢复」后，原句相关提示会按恢复后的时间线重新计算（见 undoLastDirectorCut 的通用撤销）。 */
internal fun CueRepository.meaningHasAny(projectId: Long): Boolean =
    meaningSources(projectId).isNotEmpty() || meaningDecisions(projectId).isNotEmpty()
