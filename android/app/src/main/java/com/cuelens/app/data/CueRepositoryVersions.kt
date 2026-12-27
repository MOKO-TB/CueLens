package com.cuelens.app.data

import android.content.Context
import android.net.Uri
import com.cuelens.app.bundle.BundleImportResult
import com.cuelens.app.bundle.ProjectBundleCodec
import com.cuelens.app.bundle.ProjectBundleManager
import com.cuelens.app.bundle.ProjectBundleSnapshot
import com.cuelens.app.capsule.TimeCapsuleNaming
import com.cuelens.app.cloud.PhotoMotionClipRenderer
import com.cuelens.app.fact.FactConflictEngine
import com.cuelens.app.fact.FactConflictState
import com.cuelens.app.fact.FactInput
import com.cuelens.app.fact.FactRecord
import com.cuelens.app.fact.FactSourceTypes
import com.cuelens.app.highlight.SoundHighlightCodec
import com.cuelens.app.model.AudiencePreset
import com.cuelens.app.model.BgmTrack
import com.cuelens.app.model.ClipEditSnapshot
import com.cuelens.app.model.ClipTransition
import com.cuelens.app.model.ColorLutPreset
import com.cuelens.app.model.ExportAspectRatio
import com.cuelens.app.model.FactCategory
import com.cuelens.app.model.FactCheckDraft
import com.cuelens.app.model.FrameMetrics
import com.cuelens.app.model.KenBurnsMode
import com.cuelens.app.model.MotionType
import com.cuelens.app.model.NarrativeBeat
import com.cuelens.app.model.NarrativeStyle
import com.cuelens.app.model.SceneTemplate
import com.cuelens.app.model.SharingScope
import com.cuelens.app.model.ShotType
import com.cuelens.app.model.SubtitleStylePreset
import com.cuelens.app.model.ThemeMode
import com.cuelens.app.model.TimeCapsuleDraftEdit
import com.cuelens.app.model.QualityLabel
import com.cuelens.app.model.VlmConfig
import com.cuelens.app.stance.StanceVersionPlan
import com.cuelens.app.perspective.PerspectiveVersionPlan
import com.cuelens.app.stance.VersionBasisSource
import com.cuelens.app.stance.VersionBasisState
import com.cuelens.app.quote.KeepShortDraft
import com.cuelens.app.quote.QuoteKeepShortPlanner
import com.cuelens.app.quote.QuotePictureEngine
import com.cuelens.app.util.ThumbnailManager
import androidx.room.withTransaction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream


internal suspend fun CueRepository.createTimeCapsuleProjectImpl(edit: TimeCapsuleDraftEdit) : Long? {
        val resolved = edit.orderedClips.mapNotNull { meta ->
            dao.getClip(meta.clipId)?.let { source -> meta to source }
        }
        if (resolved.isEmpty()) return null
        val hasDemoClip = resolved.any { (meta, source) ->
            meta.isDemo ||
                source.engineTag.contains("演示数据") || source.engineTag.contains("程序生成演示素材") ||
                source.voiceNote.contains("演示数据") || source.visualTags.contains("演示数据") ||
                source.contributorTag.contains("演示数据")
        }
        val title = TimeCapsuleNaming.normalizeProjectTitle(edit.title, edit.title, hasDemoClip)
        val now = System.currentTimeMillis()
        val projectId = dao.insertProject(
            ProjectEntity(
                title = title,
                templateName = SceneTemplate.CUSTOM.name,
                userIntent = (if (hasDemoClip) "[演示数据] " else "") +
                    edit.themePrompt.ifBlank { "时间胶囊 · 回忆重温" },
                createdAt = now,
                updatedAt = now,
                lastPlanEngine = "时间胶囊 · 端侧离线聚合",
                narrativeStyle = edit.suggestedStyle.name,
                bgmTrack = edit.suggestedBgm.name,
                targetDurationSec = edit.targetDurationSec.coerceAtLeast(0),
                colorLut = edit.suggestedLut.name,
                blurPasserbyFaces = false,
                aspectRatio = ExportAspectRatio.ORIGINAL.name,
                sharingScope = SharingScope.PRIVATE.name,
                activeVersionName = "时间胶囊草稿",
                subtitleStyle = SubtitleStylePreset.CLASSIC_DARK.name,
                isDemoData = hasDemoClip
            )
        )
        val newClipIds = mutableListOf<Long>()
        resolved.forEachIndexed { index, (meta, source) ->
            val safeDuration = source.durationMs.coerceAtLeast(500L)
            val cloned = source.copy(
                id = 0L,
                projectId = projectId,
                slotId = null,
                timelineOrder = index,
                includeInEdit = true,
                selectionReason = "${TimeCapsuleNaming.SELECTION_REASON_PREFIX}${meta.reason}",
                trimStartMs = 0L,
                trimEndMs = safeDuration,
                durationMs = safeDuration,
                speed = 1f,
                transitionType = if (index == 0) ClipTransition.NONE.name else edit.suggestedTransition.name,
                volumeGain = 1f,
                brightness = 0f,
                contrast = 1f,
                saturation = 1f,
                vignette = 0f,
                rotationDeg = 0,
                mirrorHorizontal = false,
                scaleZoom = 1f,
                kenBurnsMode = KenBurnsMode.NONE.name,
                audioFadeInMs = 0L,
                audioFadeOutMs = 0L,
                voiceoverText = "",
                voiceoverPath = "",
                userLocked = false
            )
            newClipIds.add(dao.insertClip(cloned))
        }
        val firstClipId = newClipIds.firstOrNull()
        if (firstClipId != null) {
            val titleCard = edit.openingTitle.trim().ifBlank {
                TimeCapsuleNaming.defaultOpeningTitle(edit.kind, title, hasDemoClip)
            }
            val subtitleCard = edit.openingSubtitle.trim()
            dao.insertMotionOverlay(
                MotionOverlayEntity(
                    projectId = projectId,
                    clipId = firstClipId,
                    motionType = MotionType.TITLE_POP.name,
                    title = titleCard.take(TimeCapsuleNaming.TITLE_CARD_MAX_TITLE),
                    subtitle = subtitleCard.take(TimeCapsuleNaming.TITLE_CARD_MAX_SUBTITLE),
                    accentHex = TimeCapsuleNaming.accentHex(edit.kind),
                    startOffsetMs = 150L,
                    durationMs = 2200L
                )
            )
        }
        return projectId
    }


internal suspend fun CueRepository.saveTimelineVersionImpl(projectId: Long, name: String, preset: AudiencePreset, basisSummary: String, basisSource: String, localBasisSummary: String, stanceRole: String) : Long {
        val project = dao.getProject(projectId) ?: return 0L
        val clips = dao.getClipsForProject(projectId).sortedBy { it.timelineOrder }
        val snapshots = clips.map { c ->
            ClipEditSnapshot(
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
        }
        val totalMs = clips.filter { it.includeInEdit }.sumOf {
            val e = if (it.trimEndMs > 0L) it.trimEndMs else it.durationMs
            (((e - it.trimStartMs).coerceAtLeast(500L)) / it.speed.coerceIn(0.5f, 2.0f)).toLong().coerceAtLeast(300L)
        }
        val id = dao.insertTimelineVersion(
            TimelineVersionEntity(
                projectId = projectId,
                name = name.take(20),
                audiencePreset = preset.name,
                narrativeStyle = project.narrativeStyle,
                bgmTrack = project.bgmTrack,
                colorLut = project.colorLut,
                aspectRatio = project.aspectRatio,
                totalDurationMs = totalMs,
                snapshotsJson = CueRepository.encodeSnapshotsJson(snapshots),
                basisSummary = basisSummary,
                basisSource = basisSource,
                localBasisSummary = localBasisSummary,
                stanceRole = stanceRole
            )
        )
        dao.updateProject(project.copy(activeVersionName = name.take(20), updatedAt = System.currentTimeMillis()))
        return id
    }


internal suspend fun CueRepository.applyStanceVersionPlanImpl(projectId: Long, plan: StanceVersionPlan) : Long {
        val project = dao.getProject(projectId) ?: return 0L
        val existing = dao.getClipsForProject(projectId)
        val byId = existing.associateBy { it.id }
        val updates = mutableListOf<ClipEntity>()
        for (edit in plan.clips) {
            val c = byId[edit.clipId] ?: continue
            updates += c.copy(
                timelineOrder = edit.timelineOrder,
                includeInEdit = edit.includeInEdit,
                trimStartMs = edit.trimStartMs,
                trimEndMs = edit.trimEndMs,
                speed = edit.speed,
                transitionType = edit.transitionType,
                volumeGain = edit.volumeGain,
                selectionReason = edit.selectionReason
            )
        }
        if (updates.isNotEmpty()) {
            dao.updateClips(updates)
        }
        dao.updateProject(
            project.copy(
                narrativeStyle = plan.narrativeStyle.name,
                bgmTrack = plan.bgmTrack.name,
                colorLut = plan.colorLut.name,
                targetDurationSec = plan.targetDurationSec.coerceAtLeast(0),
                updatedAt = System.currentTimeMillis()
            )
        )
        val basisText = plan.basisText
        return saveTimelineVersion(
            projectId = projectId,
            name = plan.versionName,
            preset = plan.preset,
            basisSummary = basisText,
            basisSource = VersionBasisSource.LOCAL,
            localBasisSummary = basisText,
            stanceRole = plan.role.name
        )
    }


internal suspend fun CueRepository.replaceStanceVersionImpl(projectId: Long, plan: StanceVersionPlan) : Long {
        val oldIds = dao.getTimelineVersions(projectId)
            .filter { it.stanceRole == plan.role.name }
            .map { it.id }
        val newId = applyStanceVersionPlan(projectId, plan)
        if (newId == 0L) return 0L
        oldIds.forEach { if (it != newId) dao.deleteTimelineVersion(it) }
        return newId
    }


internal suspend fun CueRepository.replacePerspectiveVersionImpl(projectId: Long, plan: PerspectiveVersionPlan) : Long {
        val project = dao.getProject(projectId) ?: return 0L
        val existing = dao.getClipsForProject(projectId)
        val byId = existing.associateBy { it.id }
        val updates = mutableListOf<ClipEntity>()
        for (d in plan.decisions) {
            val c = byId[d.clipId] ?: continue
            updates += c.copy(
                timelineOrder = d.timelineOrder,
                includeInEdit = d.included,
                trimStartMs = d.trimStartMs,
                trimEndMs = d.trimEndMs,
                speed = d.speed,
                transitionType = d.transition,
                selectionReason = d.selectionReason
            )
        }
        if (updates.isNotEmpty()) {
            dao.updateClips(updates)
        }
        dao.updateProject(
            project.copy(
                narrativeStyle = plan.narrativeStyle.name,
                bgmTrack = plan.bgmTrack.name,
                colorLut = plan.colorLut.name,
                updatedAt = System.currentTimeMillis()
            )
        )
        val oldIds = dao.getTimelineVersions(projectId)
            .filter { it.stanceRole == plan.roleKey }
            .map { it.id }
        val newId = saveTimelineVersion(
            projectId = projectId,
            name = plan.versionName,
            preset = AudiencePreset.PUBLIC_GUIDE,
            basisSummary = plan.basisSummary,
            basisSource = VersionBasisSource.LOCAL,
            localBasisSummary = plan.basisSummary,
            stanceRole = plan.roleKey
        )
        if (newId == 0L) return 0L
        oldIds.forEach { if (it != newId) dao.deleteTimelineVersion(it) }
        return newId
    }


internal suspend fun CueRepository.updateTimelineVersionBasisImpl(versionId: Long, basisSummary: String, basisSource: String, localBasisSummary: String?) : Boolean {
        val version = dao.getTimelineVersion(versionId) ?: return false
        val next = VersionBasisState(
            basisSummary = version.basisSummary,
            basisSource = version.basisSource,
            localBasisSummary = version.localBasisSummary
        ).applyCloud(basisSummary, basisSource, localBasisSummary)
        dao.updateTimelineVersion(
            version.copy(
                basisSummary = next.basisSummary,
                basisSource = next.basisSource,
                localBasisSummary = next.localBasisSummary
            )
        )
        return true
    }


internal suspend fun CueRepository.rollbackTimelineVersionBasisImpl(versionId: Long) : Boolean {
        val version = dao.getTimelineVersion(versionId) ?: return false
        val next = VersionBasisState(
            basisSummary = version.basisSummary,
            basisSource = version.basisSource,
            localBasisSummary = version.localBasisSummary
        ).rollbackToLocal() ?: return false
        dao.updateTimelineVersion(
            version.copy(
                basisSummary = next.basisSummary,
                basisSource = next.basisSource
            )
        )
        return true
    }


internal suspend fun CueRepository.applyTimelineVersionImpl(projectId: Long, version: TimelineVersionEntity) {
        val snapshots = CueRepository.decodeSnapshotsJson(version.snapshotsJson)
        restoreSnapshots(projectId, snapshots)
        val project = dao.getProject(projectId) ?: return
        dao.updateProject(
            project.copy(
                narrativeStyle = version.narrativeStyle,
                bgmTrack = version.bgmTrack,
                colorLut = version.colorLut,
                aspectRatio = version.aspectRatio,
                activeVersionName = version.name,
                updatedAt = System.currentTimeMillis()
            )
        )
    }


internal suspend fun CueRepository.rollbackTimelineVersionImpl(projectId: Long, snapshots: List<ClipEditSnapshot>, narrativeStyle: String, bgmTrack: String, colorLut: String, aspectRatio: String, activeVersionName: String) {
        restoreSnapshots(projectId, snapshots)
        val project = dao.getProject(projectId) ?: return
        dao.updateProject(
            project.copy(
                narrativeStyle = narrativeStyle,
                bgmTrack = bgmTrack,
                colorLut = colorLut,
                aspectRatio = aspectRatio,
                activeVersionName = activeVersionName,
                updatedAt = System.currentTimeMillis()
            )
        )
    }


internal suspend fun CueRepository.deleteTimelineVersionImpl(versionId: Long) {
        dao.deleteTimelineVersion(versionId)
    }


/**
 * S03 · 采用「保留原话做短版」草稿：走既有版本事务（一次 Room 事务内复核 + 改片段 + 存版本 + 清旧同名草稿）。
 *
 * 保护措施：
 * - 写入前重新读取数据库，复核草稿生成时的**时间线 / 锁定 / 原句 / 脱敏**指纹；任何一项变化都拒绝保存且不改动任何数据；
 * - 不覆盖原稿：首次保存前若还没有任何版本，先把当前时间线存为「原主时间线」；本次只新增版本并更新片段裁剪 / 入剪 / 顺序；
 * - 不改片段速度 / 音量 / 脱敏框 / 锁定状态；不写入临时保护选择（手动范围 / 听原声确认仅本次会话有效）；
 * - 旧版原意确认（meaning_check_v1）不迁移、不改写；
 * - 只替换同一档位、由本功能保存的旧草稿（依据摘要带固定前缀），不删除用户手动保存的同名版本。
 */
data class KeepShortSaveOutcome(
    val ok: Boolean,
    val versionId: Long = 0L,
    val versionName: String = "",
    val message: String = "",
    val createdBaselineVersion: Boolean = false,
    val replacedVersionIds: List<Long> = emptyList(),
    val savedOriginalVersionName: String = ""
)

internal suspend fun CueRepository.applyKeepShortVersionImpl(
    projectId: Long,
    draft: KeepShortDraft,
    sensitiveRedactionEnabled: Boolean
): KeepShortSaveOutcome {
    if (projectId <= 0L || draft.projectId != projectId) {
        return KeepShortSaveOutcome(false, message = "当前工程已切换，未保存任何改动。")
    }
    if (!draft.canSave) {
        val why = draft.blockingIssues.joinToString("；") { it.message }.ifBlank { "草稿不可用" }
        return KeepShortSaveOutcome(false, message = "草稿存在阻断问题，未保存：$why")
    }
    val versionName = QuoteKeepShortPlanner.versionName(draft.kind, draft.target)
    val tx = CueDatabase.getInstance(appContext).withTransaction {
        val project = dao.getProject(projectId)
            ?: return@withTransaction KeepShortSaveOutcome(false, message = "工程已不存在，未保存任何改动。")
        val freshClips = dao.getClipsForProject(projectId)
        val freshCues = dao.getSubtitleCues(projectId)
        // 1) 事务内复核：时间线 / 锁定 / 原句 / 脱敏（任何变化都拒绝写入）
        val reasons = mutableListOf<String>()
        if (QuoteKeepShortPlanner.timelineFingerprint(freshClips, freshCues) != draft.timelineFingerprint) {
            reasons += "时间线 / 裁剪 / 变速 / 字幕已变化"
        }
        if (QuoteKeepShortPlanner.lockFingerprint(freshClips) != draft.lockFingerprint) {
            reasons += "片段锁定状态已变化"
        }
        if (QuoteKeepShortPlanner.quoteFingerprint(draft.quoteBinding, freshClips, freshCues) != draft.quoteFingerprint) {
            reasons += "原句文本、时间码或所在片段已变化"
        }
        if (QuoteKeepShortPlanner.redactionFingerprint(freshClips, project.blurPasserbyFaces, sensitiveRedactionEnabled) != draft.redactionFingerprint) {
            reasons += "脱敏区域或脱敏设置已变化"
        }
        if (reasons.isNotEmpty()) {
            return@withTransaction KeepShortSaveOutcome(
                false,
                message = "保存前复核未通过（${reasons.joinToString("；")}）：请重新生成草稿后再采用，未改动时间线。"
            )
        }

        // 2) 首次保存前保留原稿为「原主时间线」（只存版本，不改当前片段）
        val existingVersions = dao.getTimelineVersions(projectId)
        var createdBaseline = false
        if (existingVersions.isEmpty()) {
            val baselineId = saveTimelineVersionImpl(
                projectId = projectId,
                name = "原主时间线",
                preset = AudiencePreset.PUBLIC_GUIDE,
                basisSummary = "",
                basisSource = VersionBasisSource.LOCAL,
                localBasisSummary = "",
                stanceRole = ""
            )
            createdBaseline = baselineId != 0L
        }

        // 3) 只更新片段编排字段（保留速度 / 音量 / 脱敏框 / 锁定 / 字幕草稿等原字段）
        val draftById = draft.clips.associateBy { it.id }
        val updates = freshClips.mapNotNull { fresh ->
            val d = draftById[fresh.id] ?: return@mapNotNull null
            val next = fresh.copy(
                timelineOrder = d.timelineOrder,
                includeInEdit = d.includeInEdit,
                trimStartMs = d.trimStartMs,
                trimEndMs = d.trimEndMs,
                selectionReason = d.selectionReason
            )
            if (next == fresh) null else next
        }
        if (updates.isNotEmpty()) dao.updateClips(updates)

        // 4) 走既有版本保存（快照从数据库当前片段读取；项目级叙事风格 / 配乐 / 调色 / 画幅 / 目标时长均不改），
        //    并清理同档位旧的本功能草稿
        val basis = QuoteKeepShortPlanner.basisSummary(draft)
        val newVersionId = saveTimelineVersionImpl(
            projectId = projectId,
            name = versionName,
            preset = AudiencePreset.PUBLIC_GUIDE,
            basisSummary = basis,
            basisSource = VersionBasisSource.LOCAL,
            localBasisSummary = basis,
            stanceRole = ""
        )
        if (newVersionId == 0L) {
            return@withTransaction KeepShortSaveOutcome(false, message = "保存版本失败，时间线改动已在事务内回滚。")
        }
        val oldSameDraftIds = existingVersions.filter {
            it.name == versionName && it.basisSummary.startsWith(QuoteKeepShortPlanner.BASIS_PREFIX)
        }.map { it.id }
        oldSameDraftIds.forEach { if (it != newVersionId) dao.deleteTimelineVersion(it) }

        KeepShortSaveOutcome(
            ok = true,
            versionId = newVersionId,
            versionName = versionName,
            message = "已保存版本「$versionName」（${draft.kind.label}，预计 ${QuotePictureEngine.formatSeconds(draft.totalPlayMs)} 秒）；原稿未改动，可撤销一次。",
            createdBaselineVersion = createdBaseline,
            replacedVersionIds = oldSameDraftIds.filter { it != newVersionId },
            savedOriginalVersionName = if (createdBaseline) "原主时间线" else ""
        )
    }
    return tx
}


internal suspend fun CueRepository.saveGeneratedMediaClipImpl(projectId: Long, filePath: String, durationMs: Long, shotType: ShotType, voiceNote: String, locationHint: String, mediaSourceType: String, isAiStylized: Boolean, insertAfterClipId: Long?) : Long {
        val existing = dao.getClipsForProject(projectId).sortedBy { it.timelineOrder }
        val anchorIdx = insertAfterClipId?.let { aid -> existing.indexOfFirst { it.id == aid } } ?: -1
        val targetOrder = if (anchorIdx >= 0) anchorIdx + 1 else existing.size
        if (anchorIdx >= 0) {
            val shifted = existing.drop(anchorIdx + 1).map { it.copy(timelineOrder = it.timelineOrder + 1) }
            if (shifted.isNotEmpty()) dao.updateClips(shifted)
        }
        val thumbPath = withContext(Dispatchers.IO) {
            ThumbnailManager.generateThumbnail(appContext, filePath).orEmpty()
        }
        val safeDur = durationMs.coerceAtLeast(1000L)
        val id = dao.insertClip(
            ClipEntity(
                projectId = projectId,
                slotId = null,
                filePath = filePath,
                durationMs = safeDur,
                shotType = shotType.name,
                sharpnessScore = 90,
                exposureScore = 88,
                stabilityScore = 96,
                engineTag = if (isAiStylized) "Media3-StylizedCard" else "Media3-KenBurns",
                voiceNote = voiceNote.trim(),
                locationHint = locationHint.trim(),
                timelineOrder = targetOrder,
                includeInEdit = true,
                selectionReason = if (isAiStylized) "AI 风格化定格创意卡片" else "照片 Ken Burns 动态运镜",
                subtitleDraft = voiceNote.trim(),
                thumbnailPath = thumbPath,
                trimStartMs = 0L,
                trimEndMs = safeDur,
                mediaSourceType = mediaSourceType,
                isAiStylized = isAiStylized
            )
        )
        touchProject(projectId)
        return id
    }


internal suspend fun CueRepository.importExternalMediaImpl(projectId: Long, sourceUri: Uri) : Long? {
        val mime = appContext.contentResolver.getType(sourceUri).orEmpty()
        if (mime.startsWith("image/")) {
            val bmp = withContext(Dispatchers.IO) {
                PhotoMotionClipRenderer.decodeSampledBitmapFromUri(appContext, sourceUri)
            } ?: return null
            val renderRes = PhotoMotionClipRenderer.renderPhotoToMotionMp4Suspend(
                context = appContext,
                sourceBitmap = bmp,
                style = com.cuelens.app.model.CreativeFrameStyle.ORIGINAL,
                durationMs = 3500L
            )
            bmp.recycle()
            val mp4 = renderRes.getOrNull() ?: return null
            return saveGeneratedMediaClip(
                projectId = projectId,
                filePath = mp4.absolutePath,
                durationMs = 3500L,
                shotType = ShotType.CLOSE_UP,
                voiceNote = "",
                locationHint = "照片动态运镜",
                mediaSourceType = "PHOTO_MOTION",
                isAiStylized = false
            )
        }
        return importExternalVideo(projectId, sourceUri)
    }

