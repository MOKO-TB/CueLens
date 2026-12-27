package com.cuelens.app.data

import androidx.room.withTransaction
import com.cuelens.app.animatic.AnimaticDraftApplyResult
import com.cuelens.app.animatic.AnimaticDraftPlan
import com.cuelens.app.animatic.AnimaticPreviewEngine
import com.cuelens.app.edge.ShotGoalEngine
import com.cuelens.app.edge.ShotGoalInput
import com.cuelens.app.model.AudiencePreset
import com.cuelens.app.model.ClipEditSnapshot
import com.cuelens.app.stance.VersionBasisSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.withLock

/**
 * 任务卡 09 · 「生成草稿」落盘（只由用户主动触发）。
 *
 * 严格边界：
 * - 只接受 [AnimaticDraftPlan.clips] 中「当前仍是已确认真实素材」的片段；占位文字 / 未确认候选 / 待确认补拍永不写入；
 * - 只改片段的 includeInEdit / timelineOrder / trimStartMs / trimEndMs（有效区间来自任务卡 05），
 *   不改原片文件、场记、字幕、配音、事实账本或分镜目标关联；
 * - 已有 `userLocked` 锁定片段时直接拒绝，不改时间线；
 * - 先保存旧时间线版本（「草稿前旧版」），再应用新草稿并保存新版本（「试看草稿」），同一事务，失败整体回滚。
 */
internal suspend fun CueRepository.generateAnimaticDraftImpl(
    projectId: Long,
    draft: AnimaticDraftPlan,
    nowMs: Long = System.currentTimeMillis()
): AnimaticDraftApplyResult {
    if (!draft.canGenerate) {
        val message = draft.blockedReason ?: "没有可写入草稿的已确认真实素材；原剪辑稿与版本保持不变。"
        return AnimaticDraftApplyResult.Rejected(reason = "NOT_GENERATABLE", message = message)
    }
    return try {
        editFenceMutex.withLock {
            CueDatabase.getInstance(appContext).withTransaction {
                val project = dao.getProject(projectId)
                    ?: return@withTransaction AnimaticDraftApplyResult.Rejected(
                        reason = "PROJECT_MISSING",
                        message = "项目已不存在，未生成草稿。"
                    )
                val currentClips = dao.getClipsForProject(projectId)
                if (currentClips.isEmpty()) {
                    return@withTransaction AnimaticDraftApplyResult.Rejected(
                        reason = "NO_CLIPS",
                        message = "当前项目没有可保留的时间线，未生成草稿。"
                    )
                }
                val lockedClips = currentClips.filter { it.userLocked }
                if (lockedClips.isNotEmpty()) {
                    return@withTransaction AnimaticDraftApplyResult.Rejected(
                        reason = "LOCKED_CLIPS",
                        message = "检测到 ${lockedClips.size} 个已锁定片段：为避免改动锁定的剪辑，未生成草稿；请先在剪辑台解锁后再试。原剪辑稿与版本保持不变。"
                    )
                }
                val existingById = currentClips.associateBy { it.id }
                val validDraftClips = draft.clips.filter { d ->
                    val c = existingById[d.clipId]
                    c != null && d.endMs > d.startMs
                }
                if (validDraftClips.isEmpty() || validDraftClips.size != draft.clips.size) {
                    return@withTransaction AnimaticDraftApplyResult.Rejected(
                        reason = "CLIPS_CHANGED",
                        message = "部分已确认真实素材已变化或不存在，请重新打开试看后再生成草稿；原剪辑稿与版本保持不变。"
                    )
                }
                // 重新核对：写入草稿的片段必须仍是统一引擎口径下的「已确认目标」素材（不用候选 / 占位顶替）。
                val goalPlan = ShotGoalEngine.evaluate(
                    ShotGoalInput(
                        projectId = projectId,
                        slots = dao.getSlots(projectId),
                        clips = currentClips,
                        state = shotGoalStore.get(projectId)
                    )
                )
                val confirmedIds = goalPlan.slots.filter { it.goalConfirmed }
                    .flatMap { it.confirmedClipIds }
                    .toSet()
                if (validDraftClips.any { it.clipId !in confirmedIds }) {
                    return@withTransaction AnimaticDraftApplyResult.Rejected(
                        reason = "NOT_CONFIRMED",
                        message = "试看计划中的素材状态已变化（不再是已确认真实素材），请重新打开试看后再生成草稿；原剪辑稿与版本保持不变。"
                    )
                }

                // 1) 保留旧版本：完整快照当前时间线（含所有片段与锁定状态所保护的内容）。
                val oldSnapshots = currentClips
                    .sortedWith(compareBy({ it.timelineOrder }, { it.id }))
                    .map { animaticSnapshotOf(it) }
                val oldName = draft.oldVersionName.take(20)
                val oldVersion = TimelineVersionEntity(
                    projectId = projectId,
                    name = oldName,
                    audiencePreset = AudiencePreset.PUBLIC_GUIDE.name,
                    narrativeStyle = project.narrativeStyle,
                    bgmTrack = project.bgmTrack,
                    colorLut = project.colorLut,
                    aspectRatio = project.aspectRatio,
                    totalDurationMs = animaticPlayDurationMs(currentClips),
                    snapshotsJson = CueRepository.encodeSnapshotsJson(oldSnapshots),
                    createdAt = nowMs,
                    basisSummary = "任务卡 09 · 生成草稿前保留的旧时间线（${currentClips.size} 段）",
                    basisSource = VersionBasisSource.LOCAL,
                    localBasisSummary = "任务卡 09 · 生成草稿前保留的旧时间线（${currentClips.size} 段）",
                    stanceRole = ""
                )
                val oldVersionId = dao.insertTimelineVersion(oldVersion)

                // 2) 应用草稿：只启用已确认真实素材（按试看顺序 + 05 有效区间裁剪），其余片段移出时间线但保留在素材库。
                val draftById = validDraftClips.associateBy { it.clipId }
                var hiddenOrder = validDraftClips.size
                val updatedClips = currentClips
                    .sortedWith(compareBy({ it.timelineOrder }, { it.id }))
                    .map { clip ->
                        val draftClip = draftById[clip.id]
                        if (draftClip != null) {
                            clip.copy(
                                timelineOrder = draftClip.orderIndex,
                                includeInEdit = true,
                                trimStartMs = draftClip.startMs,
                                trimEndMs = draftClip.endMs
                            )
                        } else {
                            clip.copy(
                                timelineOrder = hiddenOrder++,
                                includeInEdit = false
                            )
                        }
                    }
                dao.updateClips(updatedClips)
                dao.updateProject(
                    project.copy(
                        activeVersionName = draft.newVersionName.take(20),
                        updatedAt = nowMs
                    )
                )

                // 3) 保存新草稿版本（快照仅包含本次时间线状态；占位 / 候选未写入）。
                val newSnapshots = updatedClips
                    .sortedWith(compareBy({ it.timelineOrder }, { it.id }))
                    .map { animaticSnapshotOf(it) }
                val newName = draft.newVersionName.take(20)
                val validDurationMs = validDraftClips.sumOf { it.durationMs }
                val basis = buildString {
                    append("任务卡 09 · 只用已确认真实素材 ${validDraftClips.size} 条（有效合计 ${AnimaticPreviewEngine.formatSeconds(validDurationMs)} 秒）；")
                    append("未确认候选 ${draft.candidateCount} 项 / 缺口占位 ${draft.placeholderCount} 处 / 试看跳过 ${draft.skippedConfirmedTitles.size} 镜未写入；")
                    append("旧时间线已保留为版本「$oldName」")
                }
                val newVersion = TimelineVersionEntity(
                    projectId = projectId,
                    name = newName,
                    audiencePreset = AudiencePreset.PUBLIC_GUIDE.name,
                    narrativeStyle = project.narrativeStyle,
                    bgmTrack = project.bgmTrack,
                    colorLut = project.colorLut,
                    aspectRatio = project.aspectRatio,
                    totalDurationMs = animaticPlayDurationMs(updatedClips),
                    snapshotsJson = CueRepository.encodeSnapshotsJson(newSnapshots),
                    createdAt = nowMs + 1L,
                    basisSummary = basis,
                    basisSource = VersionBasisSource.LOCAL,
                    localBasisSummary = basis,
                    stanceRole = ""
                )
                val newVersionId = dao.insertTimelineVersion(newVersion)
                touchProject(projectId)

                AnimaticDraftApplyResult.Generated(
                    projectId = projectId,
                    oldVersionId = oldVersionId,
                    oldVersionName = oldName,
                    newVersionId = newVersionId,
                    newVersionName = newName,
                    includedClipIds = validDraftClips.map { it.clipId },
                    totalPlayDurationMs = animaticPlayDurationMs(updatedClips),
                    includedCount = validDraftClips.size,
                    excludedCount = updatedClips.count { !it.includeInEdit },
                    placeholderCount = draft.placeholderCount,
                    candidateCount = draft.candidateCount,
                    skippedCount = draft.skippedConfirmedTitles.size,
                    message = "已生成草稿「$newName」：只用 ${validDraftClips.size} 条已确认真实素材（有效合计 ${AnimaticPreviewEngine.formatSeconds(validDurationMs)} 秒），按试看顺序排列；占位 / 待选 / 待确认未写入。旧时间线已保存为版本「$oldName」，可随时切回。"
                )
            }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        AnimaticDraftApplyResult.Rejected(
            reason = "IO_FAILED",
            message = "生成草稿失败：原剪辑稿与版本保持不变（${e.message ?: "请稍后重试"}）。"
        )
    }
}

private fun animaticSnapshotOf(c: ClipEntity): ClipEditSnapshot = ClipEditSnapshot(
    clipId = c.id,
    timelineOrder = c.timelineOrder,
    includeInEdit = c.includeInEdit,
    trimStartMs = c.trimStartMs,
    trimEndMs = if (c.trimEndMs > 0L) c.trimEndMs else c.durationMs,
    selectionReason = c.selectionReason,
    subtitleDraft = c.subtitleDraft,
    subtitleEn = c.subtitleEn,
    voiceoverText = c.voiceoverText,
    voiceoverPath = c.voiceoverPath,
    speed = c.speed,
    transitionType = c.transitionType,
    volumeGain = c.volumeGain
)

private fun animaticPlayDurationMs(clips: List<ClipEntity>): Long =
    clips.filter { it.includeInEdit }.sumOf {
        val e = if (it.trimEndMs > 0L) it.trimEndMs else it.durationMs
        (((e - it.trimStartMs).coerceAtLeast(500L)) / it.speed.coerceIn(0.5f, 2.0f)).toLong().coerceAtLeast(300L)
    }
