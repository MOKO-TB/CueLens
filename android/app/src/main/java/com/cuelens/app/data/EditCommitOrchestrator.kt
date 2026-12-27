package com.cuelens.app.data

import com.cuelens.app.capture.CaptureJournalStore
import com.cuelens.app.capture.CaptureSaveDecision
import com.cuelens.app.capture.CaptureSessionEngine
import com.cuelens.app.capture.CaptureStage
import com.cuelens.app.capture.CaptureTicket
import com.cuelens.app.cloud.NarrativePlannerClient
import com.cuelens.app.edit.AutoTranscriptionDecision
import com.cuelens.app.edit.BackgroundAnalysisToken
import com.cuelens.app.edit.LateWriteReason
import com.cuelens.app.edit.PendingSuggestionStore
import com.cuelens.app.edit.PendingTranscriptionSuggestion
import com.cuelens.app.edit.TranscriptionSuggestionCue
import com.cuelens.app.edit.UserEditFenceEngine
import com.cuelens.app.edit.UserEditFenceStore
import com.cuelens.app.edge.ShotGoalEngine
import com.cuelens.app.fact.FactManualGuardStore
import com.cuelens.app.fact.FactReconciliationEngine
import com.cuelens.app.factledger.FactLedgerEngine
import com.cuelens.app.model.FrameMetrics
import com.cuelens.app.model.ShotType
import com.cuelens.app.reshoot.GuidedReshoot
import com.cuelens.app.reshoot.PendingReshootRecord
import com.cuelens.app.reshoot.PendingReshootStore
import kotlinx.coroutines.CancellationException

/**
 * 任务卡 01 · 受保护的写入编排（纯 Kotlin，仅依赖 [EditCommitStore] 与各持久化日志）。
 *
 * 生产由 [CueRepository] 调用（Room 事务 + 既有 SharedPreferences），JVM 单测用内存 / SQLite 存储实现
 * [EditCommitStore] 直接驱动同一份编排代码，验证：
 * - 自动听写提交：校验项目 / 素材 / 任务代次 / 用户修改版本；迟到结果只落建议；字幕替换 + 摘要 + 事实重建同事务，
 *   任一步失败整体回滚；
 * - 录制保存：媒体探测（[CaptureProbeResult]）在事务外，片段入库 + 分镜完成 + 待预览补拍待办在同一事务内，
 *   失败可重试且不产生重复片段；
 * - 补拍放置：候选校验（存在 / 未锁定 / 未入剪）+ 位置校验 + 时间线更新在一个事务内，重复确认幂等。
 */
internal object EditCommitOrchestrator {

    // ------------------------------------------------------------------
    // 1) 自动听写提交
    // ------------------------------------------------------------------

    internal data class AutoTranscriptionPayload(
        val voiceText: String,
        val cues: List<TranscriptionSuggestionCue>
    )

    internal sealed interface AutoTranscriptionCommitOutcome {
        data class Applied(
            val clipId: Long,
            val voiceText: String,
            val cueCount: Int,
            val factRowCount: Int,
            val preservedVerified: Int = 0,
            val preservedAdjudicated: Int = 0,
            val guardsToDrop: List<Long> = emptyList()
        ) : AutoTranscriptionCommitOutcome

        data class Suggested(val suggestion: PendingTranscriptionSuggestion) : AutoTranscriptionCommitOutcome
        data class Dropped(val reason: LateWriteReason) : AutoTranscriptionCommitOutcome
        data class Failed(val reason: String) : AutoTranscriptionCommitOutcome
    }

    private sealed interface TxOutcome {
        data class Applied(
            val clipId: Long,
            val voiceText: String,
            val cueCount: Int,
            val factRowCount: Int,
            val preservedVerified: Int,
            val preservedAdjudicated: Int,
            val guardsToDrop: List<Long>
        ) : TxOutcome
        data class Suggested(val reason: LateWriteReason) : TxOutcome
        data class Dropped(val reason: LateWriteReason) : TxOutcome
    }

    /**
     * 提交自动听写结果。调用方（仓库层）必须持有编辑互斥锁，保证围栏读取与写入之间没有并发用户编辑。
     */
    suspend fun commitAutoTranscription(
        store: EditCommitStore,
        fence: UserEditFenceStore,
        suggestions: PendingSuggestionStore,
        guardStore: FactManualGuardStore,
        token: BackgroundAnalysisToken,
        payload: AutoTranscriptionPayload,
        nowMs: Long
    ): AutoTranscriptionCommitOutcome {
        val cleanVoice = payload.voiceText.trim()
        val cues = normalizeCues(payload.cues)
        if (cleanVoice.isEmpty() && cues.isEmpty()) {
            return AutoTranscriptionCommitOutcome.Dropped(LateWriteReason.CLIP_MISSING)
        }
        val txOutcome: TxOutcome = try {
            store.transaction {
                val clip = store.getClip(token.clipId)
                val clippedExists = clip != null && clip.projectId == token.projectId
                val project = if (clippedExists) store.getProject(token.projectId) else null
                if (project == null) {
                    return@transaction TxOutcome.Dropped(
                        if (clippedExists) LateWriteReason.PROJECT_MISSING else LateWriteReason.CLIP_MISSING
                    )
                }
                val decision = UserEditFenceEngine.decide(
                    token = token,
                    clipExists = true,
                    clipProjectId = clip?.projectId,
                    current = fence.state(token.projectId, token.clipId)
                )
                when (decision) {
                    is AutoTranscriptionDecision.Drop -> TxOutcome.Dropped(decision.reason)
                    is AutoTranscriptionDecision.SuggestOnly -> TxOutcome.Suggested(decision.reason)
                    AutoTranscriptionDecision.Apply -> {
                        val applied = applyTranscriptionLocked(
                            store = store,
                            guardStore = guardStore,
                            projectId = token.projectId,
                            clip = clip!!,
                            isDemoProject = project.isDemoData,
                            voiceText = cleanVoice,
                            cues = cues,
                            nowMs = nowMs
                        )
                        applied
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return AutoTranscriptionCommitOutcome.Failed(e.message ?: "auto_transcription_tx_failed")
        }

        return when (txOutcome) {
            is TxOutcome.Applied -> {
                if (txOutcome.guardsToDrop.isNotEmpty()) {
                    guardStore.removeIds(token.projectId, txOutcome.guardsToDrop)
                }
                AutoTranscriptionCommitOutcome.Applied(
                    clipId = txOutcome.clipId,
                    voiceText = txOutcome.voiceText,
                    cueCount = txOutcome.cueCount,
                    factRowCount = txOutcome.factRowCount,
                    preservedVerified = txOutcome.preservedVerified,
                    preservedAdjudicated = txOutcome.preservedAdjudicated,
                    guardsToDrop = txOutcome.guardsToDrop
                )
            }
            is TxOutcome.Suggested -> {
                val suggestion = PendingTranscriptionSuggestion.fromAsr(
                    token = token,
                    voiceText = cleanVoice,
                    cues = cues,
                    reason = txOutcome.reason,
                    createdAtMs = nowMs
                )
                suggestions.save(suggestion)
                AutoTranscriptionCommitOutcome.Suggested(suggestion)
            }
            is TxOutcome.Dropped -> AutoTranscriptionCommitOutcome.Dropped(txOutcome.reason)
        }
    }

    /**
     * 用户显式点击「采用建议」：把迟到结果写回素材并重建事实。
     * 用户主动点击视为授权覆盖；先递增用户修改版本，使其它在途后台任务自动降级为建议。
     */
    suspend fun applyPendingSuggestion(
        store: EditCommitStore,
        fence: UserEditFenceStore,
        suggestions: PendingSuggestionStore,
        guardStore: FactManualGuardStore,
        projectId: Long,
        clipId: Long,
        nowMs: Long
    ): AutoTranscriptionCommitOutcome {
        val suggestion = suggestions.find(projectId, clipId)
            ?: return AutoTranscriptionCommitOutcome.Failed("suggestion_missing")
        val cues = normalizeCues(suggestion.cues)
        val cleanVoice = suggestion.voiceText.trim()
        fence.bumpVoiceEdit(projectId, clipId, cleared = false)
        fence.bumpSubtitleEdit(projectId, clipId, cleared = false)
        val txOutcome: TxOutcome = try {
            store.transaction {
                val clip = store.getClip(clipId)
                if (clip == null || clip.projectId != projectId) {
                    return@transaction TxOutcome.Dropped(LateWriteReason.CLIP_MISSING)
                }
                val project = store.getProject(projectId)
                    ?: return@transaction TxOutcome.Dropped(LateWriteReason.PROJECT_MISSING)
                applyTranscriptionLocked(
                    store = store,
                    guardStore = guardStore,
                    projectId = projectId,
                    clip = clip,
                    isDemoProject = project.isDemoData,
                    voiceText = cleanVoice,
                    cues = cues,
                    nowMs = nowMs
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return AutoTranscriptionCommitOutcome.Failed(e.message ?: "apply_suggestion_tx_failed")
        }
        return when (txOutcome) {
            is TxOutcome.Applied -> {
                if (txOutcome.guardsToDrop.isNotEmpty()) {
                    guardStore.removeIds(projectId, txOutcome.guardsToDrop)
                }
                suggestions.remove(projectId, clipId)
                AutoTranscriptionCommitOutcome.Applied(
                    clipId = txOutcome.clipId,
                    voiceText = txOutcome.voiceText,
                    cueCount = txOutcome.cueCount,
                    factRowCount = txOutcome.factRowCount,
                    preservedVerified = txOutcome.preservedVerified,
                    preservedAdjudicated = txOutcome.preservedAdjudicated,
                    guardsToDrop = txOutcome.guardsToDrop
                )
            }
            is TxOutcome.Dropped -> {
                // 素材/项目已不存在：建议作废。
                suggestions.remove(projectId, clipId)
                AutoTranscriptionCommitOutcome.Dropped(txOutcome.reason)
            }
            is TxOutcome.Suggested -> AutoTranscriptionCommitOutcome.Failed("unexpected_suggestion_state")
        }
    }

    private fun normalizeCues(cues: List<TranscriptionSuggestionCue>): List<TranscriptionSuggestionCue> =
        cues.filter { it.textZh.isNotBlank() || it.textEn.isNotBlank() }
            .sortedBy { it.startMs }

    /**
     * 在事务内写回场记 + 字幕时间轴 + 重建事实 + 更新跨片段账本。
     *
     * 任务卡 02：场记只补充叙事用途（口述，自动推断，待用户确认），不再把 MEDIUM 的实际观测景别改写成 TALKING
     * （「中景可同时有口述」）。`shot_slots.isCompleted` 仍按旧口径勾选第一个未完成的口述分镜，仅作为兼容缓存，
     * 所有下一镜判断（雷达 / 清单 / 耳机 / 遥控 / 语音 / 首页 / 收工检查）统一读取 [com.cuelens.app.edge.ShotGoalEngine]。
     */
    private suspend fun applyTranscriptionLocked(
        store: EditCommitStore,
        guardStore: FactManualGuardStore,
        projectId: Long,
        clip: ClipEntity,
        isDemoProject: Boolean,
        voiceText: String,
        cues: List<TranscriptionSuggestionCue>,
        nowMs: Long
    ): TxOutcome {
        val first = cues.firstOrNull()
        val subtitleZh = first?.textZh?.trim().orEmpty().ifBlank { voiceText }
        val subtitleEn = first?.textEn?.trim().orEmpty()
        store.updateClip(
            clip.copy(
                voiceNote = voiceText,
                subtitleDraft = subtitleZh,
                subtitleEn = subtitleEn
            )
        )
        store.replaceSubtitleCuesForClip(
            projectId = projectId,
            clipId = clip.id,
            cues = cues.map {
                SubtitleCueEntity(
                    projectId = projectId,
                    clipId = clip.id,
                    startMs = it.startMs.coerceAtLeast(0L),
                    endMs = it.endMs.coerceAtLeast(it.startMs.coerceAtLeast(0L)),
                    textZh = it.textZh.trim(),
                    textEn = it.textEn.trim()
                )
            }
        )
        if (voiceText.isNotEmpty()) {
            val slots = store.getSlots(projectId)
            val talkingSlot = slots.firstOrNull { !it.isCompleted && it.shotType == ShotType.TALKING.name }
            if (talkingSlot != null) {
                store.updateSlot(talkingSlot.copy(isCompleted = true))
            }
        }
        val clips = store.getClips(projectId)
        val allCues = store.getSubtitleCues(projectId)
        val existingFacts = store.getFactChecks(projectId)
        val guards = guardStore.list(projectId)
        val drafts = NarrativePlannerClient.extractFactsFromNotes(clips, allCues)
        // 只把本次听写的片段视为「权威范围」：其它片段的既有事实（含演示数据 / 画面 OCR / 其他类别）
        // 原样保留，不被本次自动抽取结果误删；同一片段内的旧自动事实按证据重新匹配（18→28 会重置待核对）。
        val reconciled = FactReconciliationEngine.reconcile(
            projectId = projectId,
            existing = existingFacts,
            drafts = drafts,
            clipIds = clips.map { it.id }.toSet(),
            manualGuards = guards,
            isDemoProject = isDemoProject,
            scopeClipIds = setOf(clip.id)
        )
        store.replaceFactChecks(projectId, reconciled.rows)
        val projectNow = store.getProject(projectId)
        val ledger = FactLedgerEngine.retainAdjudicationsFor(
            projectJson = projectNow?.factLedgerJson.orEmpty(),
            rows = reconciled.rows,
            clips = clips
        )
        store.updateProjectLedgerAndTouch(projectId, ledger, nowMs)
        return TxOutcome.Applied(
            clipId = clip.id,
            voiceText = voiceText,
            cueCount = cues.size,
            factRowCount = reconciled.rows.size,
            preservedVerified = reconciled.preservedVerified,
            preservedAdjudicated = reconciled.preservedAdjudicated,
            guardsToDrop = reconciled.guardsToDrop
        )
    }

    // ------------------------------------------------------------------
    // 2) 录制保存：探测在事务外，入库 + 分镜 + 待预览待办同一事务
    // ------------------------------------------------------------------

    internal data class CaptureProbeResult(
        val fileExists: Boolean,
        val thumbnailPath: String = ""
    )

    internal data class CaptureSaveRequest(
        val ticket: CaptureTicket,
        val filePath: String,
        val durationMs: Long,
        val voiceNote: String,
        val metrics: FrameMetrics,
        val locationHint: String = "",
        val bookmarksJson: String = "",
        val mediaSourceType: String = "CAMERA_VIDEO",
        /** 非 null 表示这是补拍候选：入库后写入待预览补拍待办，重进项目可恢复。 */
        val pendingReshootTask: GuidedReshoot? = null,
        /** true 时入库后只进素材库（includeInEdit=false）并标记为待预览。 */
        val holdForReview: Boolean = false,
        /** 任务卡 02：项目当前的目标关联 / 用途确认 / 已移除候选，用于未锁定录制的候选槽位匹配。 */
        val goalState: com.cuelens.app.model.ShotGoalProjectState = com.cuelens.app.model.ShotGoalProjectState()
    ) {
        val shouldHoldForReview: Boolean get() = holdForReview || pendingReshootTask != null
    }

    internal sealed interface CaptureSaveOutcome {
        data class Saved(
            val clipId: Long,
            val projectId: Long,
            val stage: CaptureStage,
            val duplicate: Boolean,
            val belongsToActiveProject: Boolean
        ) : CaptureSaveOutcome

        data class Failed(val reason: String, val message: String) : CaptureSaveOutcome
    }

    suspend fun saveCaptureAtomically(
        store: EditCommitStore,
        journal: CaptureJournalStore,
        pendingReshoots: PendingReshootStore,
        request: CaptureSaveRequest,
        activeProjectIdAtSave: Long?,
        nowMs: Long,
        probe: suspend () -> CaptureProbeResult
    ): CaptureSaveOutcome {
        val ticket = request.ticket
        // 快速去重：同一票据已入库，直接返回既有片段（不再做媒体探测，也不重复入库）。
        val existingEntry = journal.get(ticket.ticketId)
        if (existingEntry != null && existingEntry.clipId != null && existingEntry.stage.isPersisted) {
            return CaptureSaveOutcome.Saved(
                clipId = existingEntry.clipId,
                projectId = ticket.projectId,
                stage = existingEntry.stage,
                duplicate = true,
                belongsToActiveProject = ticket.projectId == activeProjectIdAtSave
            )
        }

        // 阶段 2：文件已生成（落盘日志）。
        journal.markFileGenerated(ticket, request.filePath, nowMs)

        // 媒体探测（文件存在性、缩略图生成）必须在数据库事务之外完成，避免长 IO 占用写事务。
        val probed = try {
            probe()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return CaptureSaveOutcome.Failed("probe_failed", "素材文件校验失败，未写入工程。")
        }
        if (!probed.fileExists || request.durationMs <= 0L) {
            return CaptureSaveOutcome.Failed("file_missing", "素材文件不存在或无法读取，未写入工程。")
        }

        val txOutcome: CaptureSaveOutcome = try {
            store.transaction {
                val project = store.getProject(ticket.projectId)
                    ?: return@transaction CaptureSaveOutcome.Failed("project_missing", "原项目已不存在，素材未写入。")
                val existingClipId = store.findClipIdByFilePath(ticket.projectId, request.filePath)
                when (val decision = CaptureSessionEngine.decideSave(
                    entry = journal.get(ticket.ticketId),
                    existingClipIdForFile = existingClipId,
                    ticket = ticket,
                    activeProjectId = activeProjectIdAtSave
                )) {
                    is CaptureSaveDecision.AlreadyPersisted -> CaptureSaveOutcome.Saved(
                        clipId = decision.clipId,
                        projectId = ticket.projectId,
                        stage = decision.stage,
                        duplicate = true,
                        belongsToActiveProject = decision.belongsToActiveProject
                    )
                    is CaptureSaveDecision.Persist -> {
                        val holdForReview = request.shouldHoldForReview
                        val voiceNote = request.voiceNote.trim()
                        val metrics = request.metrics
                        // 任务卡 02：录制时推断的景别就是实际观测景别；场记只作为「口述」叙事用途（自动推断），
                        // 不再把中景改写成 TALKING。用户锁定槽位时由仓库层在保存成功后自动归位为已确认目标。
                        val effectiveShotType = metrics.inferredShotType
                        val clips = store.getClips(ticket.projectId)
                        val slots = store.getSlots(ticket.projectId)
                        val lockedSlot = ticket.slotId?.let { id -> slots.firstOrNull { it.id == id } }
                        val newProfile = ShotGoalEngine.profileOfNewClip(effectiveShotType, voiceNote)
                        val matchedSlot = lockedSlot ?: ShotGoalEngine.matchFreeClipToSlot(
                            slots = slots,
                            clips = clips,
                            newClipProfile = newProfile,
                            state = request.goalState
                        )
                        val goalMatched = matchedSlot != null &&
                            ShotGoalEngine.goalOf(matchedSlot).matches(newProfile)
                        if (matchedSlot != null && goalMatched && !metrics.isLowQuality) {
                            // 兼容缓存：所有入口已改为读取统一引擎结果，isCompleted 不再参与下一镜判断。
                            store.updateSlot(matchedSlot.copy(isCompleted = true))
                        }
                        val safeDuration = request.durationMs.coerceAtLeast(1000L)
                        val stage = CaptureSessionEngine.stageAfterPersist(holdForReview)
                        val clipId = store.insertClip(
                            ClipEntity(
                                projectId = ticket.projectId,
                                slotId = matchedSlot?.id,
                                filePath = request.filePath,
                                durationMs = safeDuration,
                                shotType = effectiveShotType.name,
                                sharpnessScore = metrics.sharpnessScore,
                                exposureScore = metrics.exposureScore,
                                stabilityScore = metrics.stabilityScore,
                                engineTag = metrics.engineTag,
                                voiceNote = voiceNote,
                                locationHint = request.locationHint.trim(),
                                capturedAt = nowMs,
                                timelineOrder = (clips.maxOfOrNull { it.timelineOrder } ?: -1) + 1,
                                includeInEdit = !holdForReview && !metrics.isLowQuality,
                                selectionReason = if (metrics.isLowQuality) {
                                    "端侧检测画质偏低，建议重拍或手动启用"
                                } else {
                                    "待叙事编排"
                                },
                                subtitleDraft = voiceNote,
                                thumbnailPath = probed.thumbnailPath,
                                trimStartMs = 0L,
                                trimEndMs = safeDuration,
                                bookmarksJson = request.bookmarksJson,
                                mediaSourceType = request.mediaSourceType
                            )
                        )
                        store.touchProject(ticket.projectId, nowMs)
                        CaptureSaveOutcome.Saved(
                            clipId = clipId,
                            projectId = ticket.projectId,
                            stage = stage,
                            duplicate = false,
                            belongsToActiveProject = decision.ownsActiveProject
                        )
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // 事务失败：数据库回滚，票据日志仍停留在 FILE_GENERATED，重试不会产生重复片段。
            return CaptureSaveOutcome.Failed("db_write_failed", "素材暂时无法写入工程，请检查剩余空间。")
        }

        if (txOutcome is CaptureSaveOutcome.Saved) {
            if (txOutcome.duplicate) {
                val entry = journal.get(ticket.ticketId)
                if (entry == null || entry.clipId != txOutcome.clipId) {
                    journal.markPersisted(
                        ticket = ticket,
                        clipId = txOutcome.clipId,
                        filePath = request.filePath,
                        stage = txOutcome.stage,
                        nowMs = nowMs
                    )
                }
            } else {
                journal.markPersisted(
                    ticket = ticket,
                    clipId = txOutcome.clipId,
                    filePath = request.filePath,
                    stage = txOutcome.stage,
                    nowMs = nowMs
                )
                val pendingTask = request.pendingReshootTask
                if (pendingTask != null && txOutcome.stage == CaptureStage.PENDING_PREVIEW) {
                    val taskWithId = if (ticket.reshootTaskId != null) {
                        pendingTask.copy(taskId = ticket.reshootTaskId)
                    } else {
                        pendingTask
                    }
                    PendingReshootRecord.from(
                        task = taskWithId,
                        candidateClipId = txOutcome.clipId,
                        candidateFilePath = request.filePath,
                        nowMs = nowMs
                    )?.let { pendingReshoots.save(it) }
                }
            }
        }
        return txOutcome
    }

    // ------------------------------------------------------------------
    // 3) 补拍放置：一次确认只改一次时间线
    // ------------------------------------------------------------------

    internal enum class ReshootRejection(val message: String) {
        PROJECT_MISSING("项目已不存在，补拍素材已保留。"),
        CANDIDATE_MISSING("补拍素材已不在项目中。"),
        CANDIDATE_LOCKED("补拍素材已锁定，未改动时间线。"),
        ALREADY_INCLUDED("补拍素材已在时间线中，无需重复插入。"),
        POSITION_CHANGED("原剪辑位置已变化，请重新选择插入位置或仅存素材。"),
        RANGE_INVALID("所选推荐区间已失效（越界或不足 0.5 秒），请重新选择区间或使用整段。")
    }

    internal sealed interface ReshootApplyOutcome {
        data class Applied(
            val before: List<ClipEntity>,
            val after: List<ClipEntity>,
            val replace: Boolean,
            val candidateClipId: Long
        ) : ReshootApplyOutcome

        data class Rejected(val rejection: ReshootRejection) : ReshootApplyOutcome
        data class Failed(val reason: String) : ReshootApplyOutcome
    }

    private sealed interface ReshootTxOutcome {
        data class Applied(val before: List<ClipEntity>, val after: List<ClipEntity>) : ReshootTxOutcome
        data class Rejected(val rejection: ReshootRejection) : ReshootTxOutcome
    }

    /**
     * @param candidateRange 任务卡 05：用户确认采用的源媒体毫秒区间 `[startMs, endMs)`；为 null 时保持候选原有裁剪（整段）。
     *        区间必须落在 `[0, candidate.durationMs]` 且不少于 0.5 秒，否则拒绝且不改时间线；只写片段裁剪字段，不触碰源文件。
     * @param muteCandidate P03：回到原句插入的补拍画面静音（不混入新拍原声），仅改候选片段的音量字段，不触碰源文件。
     */
    suspend fun applyReshootAtomically(
        store: EditCommitStore,
        pendingReshoots: PendingReshootStore,
        journal: CaptureJournalStore,
        task: GuidedReshoot,
        replace: Boolean,
        nowMs: Long,
        candidateRange: Pair<Long, Long>? = null,
        muteCandidate: Boolean = false
    ): ReshootApplyOutcome {
        val candidateId = task.candidateId
            ?: return ReshootApplyOutcome.Rejected(ReshootRejection.CANDIDATE_MISSING)
        val txOutcome: ReshootTxOutcome = try {
            store.transaction {
                val project = store.getProject(task.projectId)
                    ?: return@transaction ReshootTxOutcome.Rejected(ReshootRejection.PROJECT_MISSING)
                val before = store.getClips(project.id)
                val candidate = before.firstOrNull { it.id == candidateId && it.projectId == project.id }
                    ?: return@transaction ReshootTxOutcome.Rejected(ReshootRejection.CANDIDATE_MISSING)
                if (candidate.userLocked) {
                    return@transaction ReshootTxOutcome.Rejected(ReshootRejection.CANDIDATE_LOCKED)
                }
                if (candidate.includeInEdit) {
                    return@transaction ReshootTxOutcome.Rejected(ReshootRejection.ALREADY_INCLUDED)
                }
                val position = task.position(before, replace)
                    ?: return@transaction ReshootTxOutcome.Rejected(ReshootRejection.POSITION_CHANGED)
                val rangedCandidate = if (candidateRange != null) {
                    val start = candidateRange.first
                    val end = candidateRange.second
                    val safeDur = candidate.durationMs
                    if (safeDur < 500L || start < 0L || end > safeDur || end - start < 500L) {
                        return@transaction ReshootTxOutcome.Rejected(ReshootRejection.RANGE_INVALID)
                    }
                    candidate.copy(trimStartMs = start, trimEndMs = end)
                } else {
                    candidate
                }
                val resolvedCandidate = if (muteCandidate) rangedCandidate.copy(volumeGain = 0f) else rangedCandidate
                val included = before.filter { it.includeInEdit }
                val anchor = included.getOrNull(position)
                val others = before.filter { it.id != candidate.id }.toMutableList()
                val absoluteIndex = if (anchor == null) others.size else others.indexOfFirst { it.id == anchor.id }
                if (replace && anchor != null) {
                    others[absoluteIndex] = anchor.copy(includeInEdit = false)
                }
                others.add(absoluteIndex, resolvedCandidate.copy(includeInEdit = true))
                val after = others.mapIndexed { index, clip -> clip.copy(timelineOrder = index) }
                val beforeById = before.associateBy { it.id }
                after.forEach { clip ->
                    val old = beforeById.getValue(clip.id)
                    if (old.includeInEdit != clip.includeInEdit || old.timelineOrder != clip.timelineOrder ||
                        old.trimStartMs != clip.trimStartMs || old.trimEndMs != clip.trimEndMs ||
                        old.volumeGain != clip.volumeGain
                    ) {
                        store.updateClip(clip)
                    }
                }
                store.touchProject(project.id, nowMs)
                ReshootTxOutcome.Applied(before, after)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return ReshootApplyOutcome.Failed(e.message ?: "reshoot_tx_failed")
        }

        return when (txOutcome) {
            is ReshootTxOutcome.Applied -> {
                clearPending(pendingReshoots, task)
                journal.markStageForClip(task.projectId, candidateId, CaptureStage.USER_CONFIRMED, nowMs)
                ReshootApplyOutcome.Applied(txOutcome.before, txOutcome.after, replace, candidateId)
            }
            is ReshootTxOutcome.Rejected -> {
                when (txOutcome.rejection) {
                    ReshootRejection.ALREADY_INCLUDED -> {
                        clearPending(pendingReshoots, task)
                        journal.markStageForClip(task.projectId, candidateId, CaptureStage.USER_CONFIRMED, nowMs)
                    }
                    ReshootRejection.CANDIDATE_MISSING,
                    ReshootRejection.PROJECT_MISSING -> clearPending(pendingReshoots, task)
                    ReshootRejection.CANDIDATE_LOCKED -> {
                        clearPending(pendingReshoots, task)
                        journal.markStageForClip(task.projectId, candidateId, CaptureStage.KEPT_AS_ASSET, nowMs)
                    }
                    ReshootRejection.POSITION_CHANGED,
                    ReshootRejection.RANGE_INVALID -> Unit
                }
                ReshootApplyOutcome.Rejected(txOutcome.rejection)
            }
        }
    }

    /** 「仅存素材」或关闭预览：候选片段保留在素材库（includeInEdit=false），清理待办。 */
    fun keepReshootAsAsset(pendingReshoots: PendingReshootStore, journal: CaptureJournalStore, task: GuidedReshoot, nowMs: Long) {
        clearPending(pendingReshoots, task)
        val candidateId = task.candidateId ?: return
        journal.markStageForClip(task.projectId, candidateId, CaptureStage.KEPT_AS_ASSET, nowMs)
    }

    private fun clearPending(pendingReshoots: PendingReshootStore, task: GuidedReshoot) {
        if (task.taskId.isBlank()) {
            pendingReshoots.remove(task.projectId)
        } else {
            pendingReshoots.removeIfMatches(task.projectId, task.taskId)
        }
    }
}
