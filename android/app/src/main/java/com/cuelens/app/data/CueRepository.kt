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
import com.cuelens.app.util.ThumbnailManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream

/**
 * 本地业务仓库：管理项目、镜头槽位、片段、缩略图、事实核对与端云设置。
 */
class CueRepository(context: Context) {
    private val appContext = context.applicationContext
    private val dao = CueDatabase.getInstance(appContext).cueDao()
    private val prefs = appContext.getSharedPreferences("cuelens_settings", Context.MODE_PRIVATE)

    fun observeProjects(): Flow<List<ProjectEntity>> = dao.observeProjects()

    fun observeProject(projectId: Long): Flow<ProjectEntity?> = dao.observeProject(projectId)

    fun observeSlots(projectId: Long): Flow<List<ShotSlotEntity>> = dao.observeSlots(projectId)

    fun observeClipsForProject(projectId: Long): Flow<List<ClipEntity>> = dao.observeClipsForProject(projectId)

    fun observeAllClips(): Flow<List<ClipEntity>> = dao.observeAllClips()

    fun observeFactChecks(projectId: Long): Flow<List<FactCheckEntity>> = dao.observeFactChecks(projectId)

    fun observeMotionOverlays(projectId: Long): Flow<List<MotionOverlayEntity>> =
        dao.observeMotionOverlays(projectId)

    fun observeSfxEvents(projectId: Long): Flow<List<SfxEventEntity>> =
        dao.observeSfxEvents(projectId)

    fun observeTelemetryRecords(): Flow<List<TelemetryRecordEntity>> =
        dao.observeTelemetryRecords()

    suspend fun getTelemetryRecords(): List<TelemetryRecordEntity> =
        dao.getTelemetryRecords()

    suspend fun recordTelemetry(
        projectId: Long,
        taskType: String,
        engineLabel: String,
        rawVideoBytes: Long,
        cloudPayloadBytes: Long,
        edgeLatencyMs: Long,
        cloudLatencyMs: Long,
        toolStepsCount: Int,
        note: String = ""
    ) {
        dao.insertTelemetryRecord(
            TelemetryRecordEntity(
                projectId = projectId,
                timestampMs = System.currentTimeMillis(),
                taskType = taskType,
                engineLabel = engineLabel,
                rawVideoBytes = rawVideoBytes.coerceAtLeast(0L),
                cloudPayloadBytes = cloudPayloadBytes.coerceAtLeast(0L),
                edgeLatencyMs = edgeLatencyMs.coerceAtLeast(0L),
                cloudLatencyMs = cloudLatencyMs.coerceAtLeast(0L),
                toolStepsCount = toolStepsCount.coerceAtLeast(0),
                note = note
            )
        )
    }

    suspend fun clearTelemetryRecords() {
        dao.clearTelemetryRecords()
    }

    suspend fun getMotionOverlays(projectId: Long): List<MotionOverlayEntity> =
        dao.getMotionOverlays(projectId)

    suspend fun getSfxEvents(projectId: Long): List<SfxEventEntity> =
        dao.getSfxEvents(projectId)

    fun observeSubtitleCues(projectId: Long): Flow<List<SubtitleCueEntity>> =
        dao.observeSubtitleCues(projectId)

    suspend fun getSubtitleCues(projectId: Long): List<SubtitleCueEntity> =
        dao.getSubtitleCues(projectId)

    suspend fun replaceSubtitleCuesForProject(projectId: Long, cues: List<SubtitleCueEntity>) {
        dao.clearSubtitleCues(projectId)
        if (cues.isNotEmpty()) {
            dao.insertSubtitleCues(cues.map { it.copy(id = 0L, projectId = projectId) })
        }
        touchProject(projectId)
    }

    suspend fun replaceSubtitleCuesForClip(
        projectId: Long,
        clipId: Long,
        cues: List<SubtitleCueEntity>
    ) {
        dao.clearSubtitleCuesForClip(clipId)
        val sorted = cues.filter { it.textZh.isNotBlank() || it.textEn.isNotBlank() }
            .sortedBy { it.startMs }
        if (sorted.isNotEmpty()) {
            dao.insertSubtitleCues(sorted.map { it.copy(id = 0L, projectId = projectId, clipId = clipId) })
        }
        val firstCue = sorted.firstOrNull()
        dao.getClip(clipId)?.let { clip ->
            dao.updateClip(
                clip.copy(
                    subtitleDraft = firstCue?.textZh?.trim().orEmpty(),
                    subtitleEn = firstCue?.textEn?.trim().orEmpty()
                )
            )
        }
        touchProject(projectId)
    }

    suspend fun updateSubtitleCue(cue: SubtitleCueEntity) {
        dao.updateSubtitleCue(cue)
        touchProject(cue.projectId)
    }

    suspend fun deleteSubtitleCue(id: Long) {
        dao.deleteSubtitleCue(id)
    }

    suspend fun getProject(projectId: Long): ProjectEntity? = dao.getProject(projectId)

    suspend fun getClipsForProject(projectId: Long): List<ClipEntity> = dao.getClipsForProject(projectId)

    suspend fun createProject(
        title: String,
        template: SceneTemplate,
        customIntent: String
    ): Long {
        val now = System.currentTimeMillis()
        val intentText = customIntent.trim().ifEmpty { template.defaultIntent }
        val defaultStyle = when (template) {
            SceneTemplate.FOOD_EXPLORE -> NarrativeStyle.GUIDE
            SceneTemplate.CITY_TRAVEL -> NarrativeStyle.DIARY
            SceneTemplate.CAMPUS_EVENT -> NarrativeStyle.HUMOR
            SceneTemplate.CUSTOM -> NarrativeStyle.GUIDE
        }
        val projectId = dao.insertProject(
            ProjectEntity(
                title = title.trim().ifEmpty { "${template.displayName}随拍" },
                templateName = template.name,
                userIntent = intentText,
                createdAt = now,
                updatedAt = now,
                narrativeStyle = defaultStyle.name
            )
        )
        val slots = buildDefaultSlots(projectId, template)
        dao.insertSlots(slots)
        return projectId
    }

    suspend fun deleteProject(projectId: Long) {
        dao.deleteProject(projectId)
    }

    /**
     * 时间胶囊 · 回忆重温：按用户确认后的草稿指令创建可编辑的回忆工程。
     *
     * - 复制所选源片段为新工程片段，**保留原始拍摄时间 capturedAt**（与相册跨项目复用的「改为当前时间」不同），
     *   因此后续「去年今日 / 同店二刷 / 旅行重温」等时间语义不会丢失；
     * - 重排 timelineOrder、写入逐片段入选依据 selectionReason，按建议设置叙事风格 / BGM / 调色 / 转场 / 目标时长；
     * - 在首段自动加入 TITLE_POP 片头标题卡（沿用既有 CanvasOverlayRenderer + 导出管线，进入剪辑台后可继续改/删）；
     * - 只要包含演示片段，工程 isDemoData=true，标题与创作意图保留「演示数据」标注；
     * - 不修改任何源素材 / 源工程，不联网。
     */
    suspend fun createTimeCapsuleProject(edit: TimeCapsuleDraftEdit): Long? {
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

    suspend fun updateProjectStyle(projectId: Long, style: NarrativeStyle) {
        val project = dao.getProject(projectId) ?: return
        dao.updateProject(
            project.copy(
                narrativeStyle = style.name,
                updatedAt = System.currentTimeMillis()
            )
        )
    }

    suspend fun updateProjectBgm(projectId: Long, bgmTrack: BgmTrack) {
        val project = dao.getProject(projectId) ?: return
        dao.updateProject(
            project.copy(
                bgmTrack = bgmTrack.name,
                updatedAt = System.currentTimeMillis()
            )
        )
    }

    suspend fun updateProjectTargetDuration(projectId: Long, targetSec: Int) {
        val project = dao.getProject(projectId) ?: return
        dao.updateProject(
            project.copy(
                targetDurationSec = targetSec.coerceAtLeast(0),
                updatedAt = System.currentTimeMillis()
            )
        )
    }

    suspend fun updateProjectColorLut(projectId: Long, lut: ColorLutPreset) {
        val project = dao.getProject(projectId) ?: return
        dao.updateProject(
            project.copy(
                colorLut = lut.name,
                updatedAt = System.currentTimeMillis()
            )
        )
    }

    suspend fun updateProjectBlurPasserby(projectId: Long, enabled: Boolean) {
        val project = dao.getProject(projectId) ?: return
        dao.updateProject(
            project.copy(
                blurPasserbyFaces = enabled,
                updatedAt = System.currentTimeMillis()
            )
        )
    }

    suspend fun updateProjectAspectRatio(projectId: Long, aspectRatio: ExportAspectRatio) {
        val project = dao.getProject(projectId) ?: return
        dao.updateProject(
            project.copy(
                aspectRatio = aspectRatio.name,
                updatedAt = System.currentTimeMillis()
            )
        )
    }

    suspend fun updateProjectCustomBgm(
        projectId: Long,
        path: String,
        name: String,
        bpm: Int,
        beatsJson: String
    ) {
        val project = dao.getProject(projectId) ?: return
        dao.updateProject(
            project.copy(
                customBgmPath = path,
                customBgmName = name,
                customBgmBpm = bpm,
                customBgmBeatsJson = beatsJson,
                updatedAt = System.currentTimeMillis()
            )
        )
    }

    suspend fun clearProjectCustomBgm(projectId: Long) {
        val project = dao.getProject(projectId) ?: return
        dao.updateProject(
            project.copy(
                customBgmPath = "",
                customBgmName = "",
                customBgmBpm = 0,
                customBgmBeatsJson = "",
                updatedAt = System.currentTimeMillis()
            )
        )
    }

    suspend fun getAllClipsOnce(): List<ClipEntity> = dao.getAllClipsOnce()

    suspend fun getAllProjectsOnce(): List<ProjectEntity> = dao.getAllProjectsOnce()

    suspend fun updateClipsBatch(clips: List<ClipEntity>) {
        if (clips.isNotEmpty()) {
            dao.updateClips(clips)
        }
    }

    suspend fun insertClipDirect(clip: ClipEntity): Long = dao.insertClip(clip)

    /**
     * 导出单个工程的完整 8 表快照（供 `.cuelens.zip` 便携工程包使用）。
     */
    suspend fun exportProjectDataSnapshot(projectId: Long): ProjectBundleSnapshot? {
        val project = dao.getProject(projectId) ?: return null
        return ProjectBundleSnapshot(
            project = project,
            slots = dao.getSlots(projectId),
            clips = dao.getClipsForProject(projectId),
            factChecks = dao.getFactChecks(projectId),
            motionOverlays = dao.getMotionOverlays(projectId),
            sfxEvents = dao.getSfxEvents(projectId),
            subtitleCues = dao.getSubtitleCues(projectId),
            timelineVersions = dao.getTimelineVersions(projectId)
        )
    }

    /**
     * 将校验通过的 `.cuelens.zip` 导入为全新独立工程，并完成全部外键重映射与媒体路径回填。
     */
    suspend fun importProjectFromBundle(
        payload: ProjectBundleManager.VerifiedBundlePayload
    ): BundleImportResult {
        val snap = payload.snapshot
        val now = System.currentTimeMillis()
        val mediaMap = payload.extractedMediaByName

        var restoredMedia = 0
        var missingMedia = 0
        fun resolveMediaPath(rel: String): String {
            if (rel.isBlank()) return ""
            val clean = ProjectBundleCodec.toRelativeMediaName(rel)
            val file = mediaMap[clean]
            return if (file != null && file.exists()) {
                restoredMedia++
                file.absolutePath
            } else {
                missingMedia++
                ""
            }
        }

        val newProjectId = dao.insertProject(
            snap.project.copy(
                id = 0L,
                title = "${snap.project.title} (导入)",
                customBgmPath = resolveMediaPath(snap.project.customBgmPath),
                createdAt = now,
                updatedAt = now,
                lastExportPath = null
            )
        )

        val slotIdMap = mutableMapOf<Long, Long>()
        for (slot in snap.slots) {
            val insertedId = dao.insertSlot(slot.copy(id = 0L, projectId = newProjectId))
            slotIdMap[slot.id] = insertedId
        }

        val clipIdMap = mutableMapOf<Long, Long>()
        for (clip in snap.clips) {
            val resolvedFile = resolveMediaPath(clip.filePath)
            val resolvedThumb = resolveMediaPath(clip.thumbnailPath)
            val resolvedVo = resolveMediaPath(clip.voiceoverPath)
            val insertedId = dao.insertClip(
                clip.copy(
                    id = 0L,
                    projectId = newProjectId,
                    slotId = clip.slotId?.let { slotIdMap[it] },
                    filePath = resolvedFile,
                    thumbnailPath = resolvedThumb,
                    voiceoverPath = resolvedVo
                )
            )
            clipIdMap[clip.id] = insertedId
        }

        val remapped = ProjectBundleCodec.remapIdsForImport(
            snapshot = snap,
            newProjectId = newProjectId,
            slotIdMap = slotIdMap,
            clipIdMap = clipIdMap
        )
        if (remapped.factChecks.isNotEmpty()) dao.insertFactChecks(remapped.factChecks)
        if (remapped.motionOverlays.isNotEmpty()) dao.insertMotionOverlays(remapped.motionOverlays)
        if (remapped.sfxEvents.isNotEmpty()) dao.insertSfxEvents(remapped.sfxEvents)
        if (remapped.subtitleCues.isNotEmpty()) dao.insertSubtitleCues(remapped.subtitleCues)
        remapped.timelineVersions.forEach { dao.insertTimelineVersion(it) }

        return BundleImportResult(
            newProjectId = newProjectId,
            projectTitle = "${snap.project.title} (导入)",
            counts = ProjectBundleCodec.buildCounts(remapped),
            restoredMediaCount = restoredMedia,
            missingMediaCount = missingMedia
        )
    }

    fun observeTimelineVersions(projectId: Long): Flow<List<TimelineVersionEntity>> =
        dao.observeTimelineVersions(projectId)

    suspend fun getTimelineVersions(projectId: Long): List<TimelineVersionEntity> =
        dao.getTimelineVersions(projectId)

    suspend fun updateProjectSharingScope(projectId: Long, scope: SharingScope) {
        val project = dao.getProject(projectId) ?: return
        val effectiveBlur = if (scope.forceBlurPasserby) true else if (scope == SharingScope.PRIVATE) false else project.blurPasserbyFaces
        dao.updateProject(
            project.copy(
                sharingScope = scope.name,
                blurPasserbyFaces = effectiveBlur,
                updatedAt = System.currentTimeMillis()
            )
        )
    }

    suspend fun saveTimelineVersion(
        projectId: Long,
        name: String,
        preset: AudiencePreset,
        basisSummary: String = "",
        basisSource: String = VersionBasisSource.LOCAL,
        localBasisSummary: String = "",
        stanceRole: String = ""
    ): Long {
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
                snapshotsJson = encodeSnapshotsJson(snapshots),
                basisSummary = basisSummary,
                basisSource = basisSource,
                localBasisSummary = localBasisSummary,
                stanceRole = stanceRole
            )
        )
        dao.updateProject(project.copy(activeVersionName = name.take(20), updatedAt = System.currentTimeMillis()))
        return id
    }

    /**
     * 口述立场多版本衍生：把规划好的片段级编辑（入选 / 顺序 / 裁剪 / 变速 / 转场 / 选段依据）与版本级字段
     * （叙事风格 / 配乐 / 调色 / 目标时长）写回当前时间线，并保存为带依据摘要的 TimelineVersion。
     * 不修改原片文件、口述场记、字幕草稿、配音文案与项目画幅 / 自定义配乐设置。
     */
    suspend fun applyStanceVersionPlan(projectId: Long, plan: StanceVersionPlan): Long {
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

    /**
     * 覆盖式保存某个立场衍生角色：先应用并保存新快照，再删除该角色旧版本（按 stanceRole 识别，不误删手动 / 其它版本）。
     */
    suspend fun replaceStanceVersion(projectId: Long, plan: StanceVersionPlan): Long {
        val oldIds = dao.getTimelineVersions(projectId)
            .filter { it.stanceRole == plan.role.name }
            .map { it.id }
        val newId = applyStanceVersionPlan(projectId, plan)
        if (newId == 0L) return 0L
        oldIds.forEach { if (it != newId) dao.deleteTimelineVersion(it) }
        return newId
    }

    /**
     * 同行多视角共创：覆盖式保存某个成员视角或双视角反差版本（按 stanceRole == roleKey 识别），
     * 零 Room 迁移，可直接复用既有 A/B 版本并排对比与回滚。
     */
    suspend fun replacePerspectiveVersion(projectId: Long, plan: PerspectiveVersionPlan): Long {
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

    /** 云端优化成功后更新版本依据文案与来源标注（同时保留端侧基线，供回退）；状态转换由纯逻辑 [VersionBasisState] 完成。 */
    suspend fun updateTimelineVersionBasis(
        versionId: Long,
        basisSummary: String,
        basisSource: String,
        localBasisSummary: String? = null
    ): Boolean {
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

    /** 回退到端侧规则依据文案：仅恢复依据文本与来源标注，版本快照与名称不变。无端侧基线时返回 false。 */
    suspend fun rollbackTimelineVersionBasis(versionId: Long): Boolean {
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

    suspend fun applyTimelineVersion(projectId: Long, version: TimelineVersionEntity) {
        val snapshots = decodeSnapshotsJson(version.snapshotsJson)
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

    /**
     * 版本对比「一键回滚」：把项目恢复到切换版本前的完整状态
     * （片段快照 + 项目级叙事风格 / BGM / 调色 LUT / 画幅 / 当前版本名），不改动版本快照表本身。
     */
    suspend fun rollbackTimelineVersion(
        projectId: Long,
        snapshots: List<ClipEditSnapshot>,
        narrativeStyle: String,
        bgmTrack: String,
        colorLut: String,
        aspectRatio: String,
        activeVersionName: String
    ) {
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

    suspend fun deleteTimelineVersion(versionId: Long) {
        dao.deleteTimelineVersion(versionId)
    }

    suspend fun saveGeneratedMediaClip(
        projectId: Long,
        filePath: String,
        durationMs: Long,
        shotType: ShotType,
        voiceNote: String,
        locationHint: String,
        mediaSourceType: String,
        isAiStylized: Boolean,
        insertAfterClipId: Long? = null
    ): Long {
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

    /**
     * 统一媒体导入：同时兼容系统相册视频与静态照片（照片自动转为 3.5s Ken Burns 动态片段）。
     */
    suspend fun importExternalMedia(projectId: Long, sourceUri: Uri): Long? {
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

    suspend fun getFactChecks(projectId: Long): List<FactCheckEntity> = dao.getFactChecks(projectId)

    suspend fun updateClipSpeed(clipId: Long, speed: Float) {
        val clip = dao.getClip(clipId) ?: return
        dao.updateClip(clip.copy(speed = speed.coerceIn(0.5f, 2.0f)))
        touchProject(clip.projectId)
    }

    suspend fun updateClipTransition(clipId: Long, transition: ClipTransition) {
        val clip = dao.getClip(clipId) ?: return
        dao.updateClip(clip.copy(transitionType = transition.name))
        touchProject(clip.projectId)
    }

    suspend fun updateClipVolume(clipId: Long, volumeGain: Float) {
        val clip = dao.getClip(clipId) ?: return
        dao.updateClip(clip.copy(volumeGain = volumeGain.coerceIn(0f, 1.5f)))
        touchProject(clip.projectId)
    }

    suspend fun updateClipVisualSemantics(clipId: Long, tagsCsv: String, embeddingCsv: String) {
        val clip = dao.getClip(clipId) ?: return
        dao.updateClip(clip.copy(visualTags = tagsCsv, visualEmbedding = embeddingCsv))
    }

    suspend fun updateClipWaveform(clipId: Long, waveformJson: String) {
        val clip = dao.getClip(clipId) ?: return
        dao.updateClip(clip.copy(waveformJson = waveformJson))
    }

    suspend fun updateClipBookmarks(clipId: Long, bookmarksJson: String) {
        val clip = dao.getClip(clipId) ?: return
        dao.updateClip(clip.copy(bookmarksJson = bookmarksJson))
        touchProject(clip.projectId)
    }

    suspend fun updateClipExemptFaces(clipId: Long, exemptJson: String) {
        val clip = dao.getClip(clipId) ?: return
        dao.updateClip(clip.copy(exemptFaceCentersJson = exemptJson))
        touchProject(clip.projectId)
    }

    /**
     * 覆盖保存片段上的脱敏框（手动绘制 / 模板补框 / 敏感自动框共用，JSON 由 [com.cuelens.app.edge.ManualRedactionCodec] 编解码）。
     * 传空列表即清除该片段全部手动脱敏框。
     */
    suspend fun updateClipManualRedactRegions(clipId: Long, regionsJson: String) {
        val clip = dao.getClip(clipId) ?: return
        dao.updateClip(clip.copy(manualRedactRegionsJson = regionsJson))
        touchProject(clip.projectId)
    }

    /**
     * 覆盖保存片段上的端侧声音高光打点 JSON（[com.cuelens.app.highlight.SoundHighlightCodec] 编解码）。
     * 传空状态编码即可清空该片段的自动与手动高光点。
     */
    suspend fun updateClipAudioHighlights(clipId: Long, highlightsJson: String) {
        val clip = dao.getClip(clipId) ?: return
        dao.updateClip(clip.copy(audioHighlightsJson = highlightsJson))
        touchProject(clip.projectId)
    }

    /**
     * 一次性保存端侧敏感信息扫描结果：脱敏框 JSON（手动 / 模板 / 敏感自动共用，
     * 见 [com.cuelens.app.edge.ManualRedactionCodec]）与扫描记录 JSON
     * （[com.cuelens.app.privacy.SensitiveRedactionRules.encodeScanInfo]）。
     * 放在同一次 `updateClip` 中，避免自动框与扫描状态短暂不一致。
     */
    suspend fun updateClipSensitiveScan(clipId: Long, regionsJson: String, scanJson: String) {
        val clip = dao.getClip(clipId) ?: return
        dao.updateClip(clip.copy(manualRedactRegionsJson = regionsJson, sensitiveScanJson = scanJson))
        touchProject(clip.projectId)
    }

    suspend fun getClip(clipId: Long): ClipEntity? = dao.getClip(clipId)

    /**
     * 在指定原片时间点把单个片段一分为二（保留同一原片引用，同步切分双语字幕/动效/音效）。
     */
    suspend fun splitClipAt(projectId: Long, clipId: Long, splitSourceMs: Long): Long? {
        val clip = dao.getClip(clipId) ?: return null
        val safeStart = clip.trimStartMs.coerceIn(0L, (clip.durationMs - 500L).coerceAtLeast(0L))
        val safeEnd = (if (clip.trimEndMs > 0L) clip.trimEndMs else clip.durationMs)
            .coerceIn((safeStart + 500L).coerceAtMost(clip.durationMs), clip.durationMs)
        if (safeEnd - safeStart < 1000L) return null
        val splitPoint = splitSourceMs.coerceIn(safeStart + 500L, safeEnd - 500L)

        val allClips = dao.getClipsForProject(projectId).sortedBy { it.timelineOrder }
        val targetOrder = clip.timelineOrder
        val shifted = allClips.filter { it.id != clipId && it.timelineOrder > targetOrder }
            .map { it.copy(timelineOrder = it.timelineOrder + 1) }
        if (shifted.isNotEmpty()) {
            dao.updateClips(shifted)
        }

        val allCues = dao.getSubtitleCues(projectId).filter { it.clipId == clipId }
        val leftCues = allCues.filter { it.startMs < splitPoint }.map { cue ->
            cue.copy(endMs = cue.endMs.coerceAtMost(splitPoint))
        }.filter { it.endMs > it.startMs }
        val rightCues = allCues.filter { it.endMs > splitPoint }.map { cue ->
            cue.copy(id = 0L, startMs = cue.startMs.coerceAtLeast(splitPoint))
        }.filter { it.endMs > it.startMs }

        val firstSubtitleZh = leftCues.firstOrNull()?.textZh ?: clip.subtitleDraft
        val firstSubtitleEn = leftCues.firstOrNull()?.textEn ?: clip.subtitleEn
        val secondSubtitleZh = rightCues.firstOrNull()?.textZh ?: if (leftCues.isEmpty()) clip.subtitleDraft else ""
        val secondSubtitleEn = rightCues.firstOrNull()?.textEn ?: if (leftCues.isEmpty()) clip.subtitleEn else ""
        // 端侧声音高光点按原片时间轴存储：以分割点归属分配到左右片段，不重复、不丢失
        val audioHighlightState = SoundHighlightCodec.decode(clip.audioHighlightsJson)
        val leftAudioHighlightsJson = if (audioHighlightState.events.isEmpty()) {
            clip.audioHighlightsJson
        } else {
            SoundHighlightCodec.encode(audioHighlightState.copy(events = audioHighlightState.events.filter { it.midpointMs < splitPoint }))
        }
        val rightAudioHighlightsJson = if (audioHighlightState.events.isEmpty()) {
            clip.audioHighlightsJson
        } else {
            SoundHighlightCodec.encode(audioHighlightState.copy(events = audioHighlightState.events.filter { it.midpointMs >= splitPoint }))
        }

        dao.updateClip(
            clip.copy(
                trimEndMs = splitPoint,
                subtitleDraft = firstSubtitleZh,
                subtitleEn = firstSubtitleEn,
                audioHighlightsJson = leftAudioHighlightsJson
            )
        )

        val rightClipId = dao.insertClip(
            clip.copy(
                id = 0L,
                timelineOrder = targetOrder + 1,
                trimStartMs = splitPoint,
                trimEndMs = safeEnd,
                subtitleDraft = secondSubtitleZh,
                subtitleEn = secondSubtitleEn,
                voiceoverText = "",
                voiceoverPath = "",
                transitionType = ClipTransition.NONE.name,
                selectionReason = "${clip.selectionReason} · 分割后半段",
                audioHighlightsJson = rightAudioHighlightsJson,
                // 后半段继承的自动敏感框只覆盖前半段的采样结果：清空扫描记录，进入剪辑台时会重新按后半段抽帧扫描
                sensitiveScanJson = ""
            )
        )

        dao.clearSubtitleCuesForClip(clipId)
        if (leftCues.isNotEmpty()) {
            dao.insertSubtitleCues(leftCues.map { it.copy(id = 0L, projectId = projectId, clipId = clipId) })
        }
        if (rightCues.isNotEmpty()) {
            dao.insertSubtitleCues(rightCues.map { it.copy(id = 0L, projectId = projectId, clipId = rightClipId) })
        }

        val leftDurMs = splitPoint - safeStart
        val clipMotions = dao.getMotionOverlays(projectId).filter { it.clipId == clipId }
        clipMotions.filter { it.startOffsetMs >= leftDurMs }.forEach { m ->
            dao.deleteMotionOverlay(m.id)
            dao.insertMotionOverlay(
                m.copy(
                    id = 0L,
                    clipId = rightClipId,
                    startOffsetMs = (m.startOffsetMs - leftDurMs).coerceAtLeast(0L)
                )
            )
        }
        val clipSfx = dao.getSfxEvents(projectId).filter { it.clipId == clipId }
        clipSfx.filter { it.atOffsetMs >= leftDurMs }.forEach { s ->
            dao.deleteSfxEvent(s.id)
            dao.insertSfxEvent(
                s.copy(
                    id = 0L,
                    clipId = rightClipId,
                    atOffsetMs = (s.atOffsetMs - leftDurMs).coerceAtLeast(0L)
                )
            )
        }

        touchProject(projectId)
        return rightClipId
    }

    suspend fun saveRelayedClip(
        projectId: Long,
        filePath: String,
        durationMs: Long,
        shotType: ShotType,
        sharpness: Int,
        exposure: Int,
        stability: Int,
        voiceNote: String
    ): Long {
        val metrics = FrameMetrics(
            sharpnessScore = sharpness.coerceIn(10, 100),
            exposureScore = exposure.coerceIn(10, 100),
            stabilityScore = stability.coerceIn(10, 100),
            inferredShotType = shotType,
            inferenceTimeMs = 1.0f,
            engineTag = "LAN-Relay + ${FrameMetrics.ENGINE_INT8_V2}"
        )
        return saveCapturedClip(
            projectId = projectId,
            filePath = filePath,
            durationMs = durationMs,
            metrics = metrics,
            voiceNote = voiceNote,
            locationHint = "局域网接力传回",
            lockedSlotId = null
        )
    }

    suspend fun restoreSnapshots(projectId: Long, snapshots: List<ClipEditSnapshot>) {
        if (snapshots.isEmpty()) return
        val existing = dao.getClipsForProject(projectId)
        val snapMap = snapshots.associateBy { it.clipId }
        val restored = existing.map { clip ->
            val snap = snapMap[clip.id]
            if (snap != null) {
                clip.copy(
                    timelineOrder = snap.timelineOrder,
                    includeInEdit = snap.includeInEdit,
                    trimStartMs = snap.trimStartMs,
                    trimEndMs = snap.trimEndMs,
                    selectionReason = snap.selectionReason,
                    subtitleDraft = snap.subtitleDraft,
                    subtitleEn = snap.subtitleEn,
                    voiceoverText = snap.voiceoverText,
                    voiceoverPath = snap.voiceoverPath,
                    speed = snap.speed,
                    transitionType = snap.transitionType,
                    volumeGain = snap.volumeGain
                )
            } else clip
        }
        dao.updateClips(restored)
        touchProject(projectId)
    }

    suspend fun saveCapturedClip(
        projectId: Long,
        filePath: String,
        durationMs: Long,
        metrics: FrameMetrics,
        voiceNote: String,
        locationHint: String = "",
        lockedSlotId: Long? = null,
        thumbnailPath: String = "",
        bookmarksJson: String = "",
        mediaSourceType: String = "CAMERA_VIDEO"
    ): Long {
        val existingClips = dao.getClipsForProject(projectId)
        val slots = dao.getSlots(projectId)

        val lockedSlot = lockedSlotId?.let { id -> slots.firstOrNull { it.id == id } }
        val effectiveShotType = when {
            lockedSlot != null -> ShotType.fromNameSafe(lockedSlot.shotType)
            voiceNote.isNotBlank() && metrics.inferredShotType == ShotType.MEDIUM -> ShotType.TALKING
            else -> metrics.inferredShotType
        }

        val matchedSlot = lockedSlot ?: findBestMatchingSlot(slots, effectiveShotType)
        if (matchedSlot != null && !metrics.isLowQuality) {
            dao.updateSlot(matchedSlot.copy(isCompleted = true))
        }

        val resolvedThumb = thumbnailPath.ifBlank {
            withContext(Dispatchers.IO) {
                ThumbnailManager.generateThumbnail(appContext, filePath).orEmpty()
            }
        }

        val safeDuration = durationMs.coerceAtLeast(1000L)
        val clipId = dao.insertClip(
            ClipEntity(
                projectId = projectId,
                slotId = matchedSlot?.id,
                filePath = filePath,
                durationMs = safeDuration,
                shotType = effectiveShotType.name,
                sharpnessScore = metrics.sharpnessScore,
                exposureScore = metrics.exposureScore,
                stabilityScore = metrics.stabilityScore,
                engineTag = metrics.engineTag,
                voiceNote = voiceNote.trim(),
                locationHint = locationHint.trim(),
                capturedAt = System.currentTimeMillis(),
                timelineOrder = existingClips.size,
                includeInEdit = !metrics.isLowQuality,
                selectionReason = if (metrics.isLowQuality) {
                    "端侧检测画质偏低，建议重拍或手动启用"
                } else {
                    "待叙事编排"
                },
                subtitleDraft = voiceNote.trim(),
                thumbnailPath = resolvedThumb,
                trimStartMs = 0L,
                trimEndMs = safeDuration,
                bookmarksJson = bookmarksJson,
                mediaSourceType = mediaSourceType
            )
        )

        touchProject(projectId)
        return clipId
    }

    /**
     * 从系统相册导入外部视频（如系统相机或跨设备传来的素材），自动计算端侧 CV 评分并生成缩略图。
     */
    suspend fun importExternalVideo(
        projectId: Long,
        sourceUri: Uri
    ): Long? = withContext(Dispatchers.IO) {
        val dir = File(appContext.filesDir, "clips").apply { if (!exists()) mkdirs() }
        val destFile = File(dir, "import_${System.currentTimeMillis()}_${(100..999).random()}.mp4")
        val copied = runCatching {
            appContext.contentResolver.openInputStream(sourceUri)?.use { input ->
                FileOutputStream(destFile).use { output ->
                    input.copyTo(output)
                }
            }
            destFile.exists() && destFile.length() > 0L
        }.getOrDefault(false)

        if (!copied) {
            destFile.delete()
            return@withContext null
        }

        val (durationMs, metrics) = ThumbnailManager.extractFrameMetricsFromVideo(destFile.absolutePath)
        val thumbPath = ThumbnailManager.generateThumbnail(appContext, destFile.absolutePath).orEmpty()

        saveCapturedClip(
            projectId = projectId,
            filePath = destFile.absolutePath,
            durationMs = durationMs,
            metrics = metrics,
            voiceNote = "",
            locationHint = "相册导入",
            lockedSlotId = null,
            thumbnailPath = thumbPath,
            mediaSourceType = "GALLERY_VIDEO"
        )
    }

    suspend fun updateClipVoiceNote(clipId: Long, voiceNote: String) {
        val clip = dao.getClip(clipId) ?: return
        val clean = voiceNote.trim()
        val updatedType = if (clean.isNotEmpty() && clip.shotType == ShotType.MEDIUM.name) {
            ShotType.TALKING.name
        } else {
            clip.shotType
        }
        dao.updateClip(
            clip.copy(
                voiceNote = clean,
                subtitleDraft = clip.subtitleDraft.ifBlank { clean },
                shotType = updatedType
            )
        )
        if (clean.isNotEmpty()) {
            val slots = dao.getSlots(clip.projectId)
            val talkingSlot = slots.firstOrNull { !it.isCompleted && it.shotType == ShotType.TALKING.name }
            if (talkingSlot != null) {
                dao.updateSlot(talkingSlot.copy(isCompleted = true))
            }
        }
        touchProject(clip.projectId)
    }

    suspend fun updateClipInclude(clipId: Long, included: Boolean) {
        val clip = dao.getClip(clipId) ?: return
        dao.updateClip(clip.copy(includeInEdit = included))
        touchProject(clip.projectId)
    }

    suspend fun updateClipSubtitle(clipId: Long, subtitle: String) {
        val clip = dao.getClip(clipId) ?: return
        dao.updateClip(clip.copy(subtitleDraft = subtitle.trim()))
        touchProject(clip.projectId)
    }

    suspend fun updateClipBilingualSubtitle(clipId: Long, zh: String, en: String) {
        val clip = dao.getClip(clipId) ?: return
        dao.updateClip(clip.copy(subtitleDraft = zh.trim(), subtitleEn = en.trim()))
        touchProject(clip.projectId)
    }

    suspend fun updateClipVoiceover(clipId: Long, text: String, wavPath: String) {
        val clip = dao.getClip(clipId) ?: return
        dao.updateClip(clip.copy(voiceoverText = text.trim(), voiceoverPath = wavPath))
        touchProject(clip.projectId)
    }

    suspend fun addMotionOverlay(overlay: MotionOverlayEntity): Long {
        val id = dao.insertMotionOverlay(overlay)
        touchProject(overlay.projectId)
        return id
    }

    suspend fun deleteMotionOverlay(id: Long) {
        dao.deleteMotionOverlay(id)
    }

    suspend fun clearMotionOverlays(projectId: Long) {
        dao.clearMotionOverlays(projectId)
    }

    suspend fun addSfxEvent(event: SfxEventEntity): Long {
        val id = dao.insertSfxEvent(event)
        touchProject(event.projectId)
        return id
    }

    suspend fun deleteSfxEvent(id: Long) {
        dao.deleteSfxEvent(id)
    }

    suspend fun clearSfxEvents(projectId: Long) {
        dao.clearSfxEvents(projectId)
    }

    suspend fun updateLastPlanEngine(projectId: Long, engineLabel: String) {
        val project = dao.getProject(projectId) ?: return
        dao.updateProject(project.copy(lastPlanEngine = engineLabel, updatedAt = System.currentTimeMillis()))
    }

    /**
     * 重建项目事实核对清单（口述事实 + 画面 OCR 事实），并执行口述 vs 画面归一化比对：
     * - 冲突的口述行标注 PENDING 并持久化双方原文 / 来源片段 / 判定原因，裁决前不计为已核对；
     * - 一致 / 需人工比对的口述行记录画面依据，对应画面行并入该行不再重复列出；
     * - 口述未提及的画面 OCR 事实保留为独立 VISUAL_OCR 行；
     * - 本次未带画面 OCR 结果（离线 / 无 Key / 识别失败）时，沿用库中仍有效片段上的既有 OCR 事实，
     *   避免后台听写刷新口述事实时把画面核对依据静默清空。
     */
    suspend fun replaceFactChecks(projectId: Long, facts: List<FactCheckDraft>) {
        val isDemoProject = dao.getProject(projectId)?.isDemoData == true
        val incomingVisuals = facts.filter { it.sourceType == FactSourceTypes.VISUAL_OCR }
        val carriedVisualDrafts = if (incomingVisuals.isEmpty()) {
            val clipIds = dao.getClipsForProject(projectId).map { it.id }.toSet()
            dao.getFactChecks(projectId)
                .filter {
                    it.sourceType == FactSourceTypes.VISUAL_OCR &&
                        (it.sourceClipId == null || it.sourceClipId in clipIds)
                }
                .map {
                    FactCheckDraft(
                        category = FactCategory.fromNameSafe(it.category),
                        label = it.label,
                        extractedValue = it.valueText,
                        sourceClipId = it.sourceClipId,
                        sourceType = it.sourceType
                    )
                }
        } else {
            emptyList()
        }
        val merged = (facts + carriedVisualDrafts).distinctBy {
            "${it.sourceType}:${it.category.name}:${it.extractedValue}"
        }
        val rows = FactConflictEngine.buildRows(
            voiceFacts = merged.filter { it.sourceType != FactSourceTypes.VISUAL_OCR }.map { it.toFactInput() },
            visualFacts = merged.filter { it.sourceType == FactSourceTypes.VISUAL_OCR }.map { it.toFactInput() }
        )
        dao.clearFactChecks(projectId)
        if (rows.isNotEmpty()) {
            dao.insertFactChecks(
                rows.map { row ->
                    // 演示工程重新离线编排后，新抽取的事实仍显式保留“演示数据”前缀。
                    val label = if (isDemoProject && !row.label.startsWith("演示数据")) {
                        "演示数据 · ${row.label}"
                    } else {
                        row.label
                    }
                    FactCheckEntity(
                        projectId = projectId,
                        category = row.category.name,
                        label = label,
                        valueText = row.valueText,
                        verified = false,
                        sourceClipId = row.sourceClipId,
                        sourceType = row.sourceType,
                        conflictState = row.conflictState.name,
                        conflictVoiceValue = row.conflictVoiceValue,
                        conflictVisualValue = row.conflictVisualValue,
                        conflictVisualClipId = row.conflictVisualClipId,
                        conflictReason = row.conflictReason
                    )
                }
            )
        }
    }

    suspend fun updateClipBatch(clips: List<ClipEntity>) {
        val existing = clips.filter { it.id > 0L }
        val newlySplit = clips.filter { it.id == 0L }
        if (existing.isNotEmpty()) {
            dao.updateClips(existing)
        }
        newlySplit.forEach { dao.insertClip(it) }
        clips.firstOrNull()?.let { touchProject(it.projectId) }
    }

    suspend fun updateClipTrim(clipId: Long, startMs: Long, endMs: Long) {
        val clip = dao.getClip(clipId) ?: return
        val safeStart = startMs.coerceIn(0L, (clip.durationMs - 500L).coerceAtLeast(0L))
        val safeEnd = endMs.coerceIn((safeStart + 500L).coerceAtMost(clip.durationMs), clip.durationMs)
        dao.updateClip(clip.copy(trimStartMs = safeStart, trimEndMs = safeEnd))
        touchProject(clip.projectId)
    }

    suspend fun autoTrimProjectClips(projectId: Long): Int {
        val clips = dao.getClipsForProject(projectId)
        val updated = mutableListOf<ClipEntity>()
        clips.forEach { clip ->
            if (clip.durationMs > 2200L) {
                updated.add(
                    clip.copy(
                        trimStartMs = 400L,
                        trimEndMs = clip.durationMs - 400L
                    )
                )
            }
        }
        if (updated.isNotEmpty()) {
            dao.updateClips(updated)
            touchProject(projectId)
        }
        return updated.size
    }

    suspend fun moveClipOrder(projectId: Long, clipId: Long, delta: Int) {
        val clips = dao.getClipsForProject(projectId).sortedBy { it.timelineOrder }.toMutableList()
        val idx = clips.indexOfFirst { it.id == clipId }
        val target = idx + delta
        if (idx < 0 || target !in clips.indices) return
        val item = clips.removeAt(idx)
        clips.add(target, item)
        val reindexed = clips.mapIndexed { index, c -> c.copy(timelineOrder = index) }
        dao.updateClips(reindexed)
        touchProject(projectId)
    }

    suspend fun importClipToProject(targetProjectId: Long, sourceClip: ClipEntity): Long {
        val existing = dao.getClipsForProject(targetProjectId)
        val newId = dao.insertClip(
            sourceClip.copy(
                id = 0L,
                projectId = targetProjectId,
                slotId = null,
                capturedAt = System.currentTimeMillis(),
                timelineOrder = existing.size,
                includeInEdit = true,
                selectionReason = "从素材相册跨项目复用"
            )
        )
        touchProject(targetProjectId)
        return newId
    }

    suspend fun deleteClip(clipId: Long) {
        val clip = dao.getClip(clipId)
        dao.deleteClip(clipId)
        if (clip != null) {
            touchProject(clip.projectId)
        }
    }

    /** 批量插入手账路线过场片段、删除旧过场并按规划顺序重排时间线（零 Room 迁移）。 */
    suspend fun replaceTravelogueInterstitials(
        projectId: Long,
        obsoleteIds: List<Long>,
        newClips: List<Pair<Int, ClipEntity>>,
        orderedSlots: List<Pair<Boolean, Long>>
    ) {
        obsoleteIds.forEach { dao.deleteClip(it) }
        val insertedByStopIndex = mutableMapOf<Long, ClipEntity>()
        newClips.forEach { (stopIdx, entity) ->
            val newId = dao.insertClip(entity)
            insertedByStopIndex[stopIdx.toLong()] = entity.copy(id = newId)
        }
        val currentMap = dao.getClipsForProject(projectId).associateBy { it.id }
        val reordered = mutableListOf<ClipEntity>()
        orderedSlots.forEach { (isInterstitial, refId) ->
            val clip = if (isInterstitial) insertedByStopIndex[refId] else currentMap[refId]
            if (clip != null) {
                reordered.add(clip.copy(timelineOrder = reordered.size))
            }
        }
        // 安全兜底：未在 orderedSlots 中的其余片段保留在末尾
        val usedIds = reordered.map { it.id }.toSet()
        currentMap.values.filter { it.id !in usedIds }.sortedBy { it.timelineOrder }.forEach {
            reordered.add(it.copy(timelineOrder = reordered.size))
        }
        dao.updateClips(reordered)
        touchProject(projectId)
    }

    /** 删除本项目下全部手账路线过场片段并重新连续编号。 */
    suspend fun removeAllTravelogueInterstitials(projectId: Long, mediaSourceType: String): Int {
        val all = dao.getClipsForProject(projectId)
        val targets = all.filter { it.mediaSourceType == mediaSourceType }
        if (targets.isEmpty()) return 0
        targets.forEach { dao.deleteClip(it.id) }
        val remaining = dao.getClipsForProject(projectId).sortedBy { it.timelineOrder }.mapIndexed { idx, c ->
            c.copy(timelineOrder = idx)
        }
        dao.updateClips(remaining)
        touchProject(projectId)
        return targets.size
    }

    suspend fun updateClipUserLocked(clipId: Long, locked: Boolean) {
        val clip = dao.getClip(clipId) ?: return
        dao.updateClip(clip.copy(userLocked = locked))
        touchProject(clip.projectId)
    }

    suspend fun updateClipColorAdjust(
        clipId: Long,
        brightness: Float,
        contrast: Float,
        saturation: Float,
        vignette: Float
    ) {
        val clip = dao.getClip(clipId) ?: return
        dao.updateClip(
            clip.copy(
                brightness = brightness.coerceIn(-0.4f, 0.4f),
                contrast = contrast.coerceIn(0.6f, 1.5f),
                saturation = saturation.coerceIn(0f, 1.6f),
                vignette = vignette.coerceIn(0f, 0.6f)
            )
        )
        touchProject(clip.projectId)
    }

    suspend fun updateClipTransform(
        clipId: Long,
        rotationDeg: Int,
        mirrorHorizontal: Boolean,
        scaleZoom: Float
    ) {
        val clip = dao.getClip(clipId) ?: return
        val normalizedRot = ((rotationDeg % 360) + 360) % 360
        dao.updateClip(
            clip.copy(
                rotationDeg = normalizedRot,
                mirrorHorizontal = mirrorHorizontal,
                scaleZoom = scaleZoom.coerceIn(0.8f, 2.2f)
            )
        )
        touchProject(clip.projectId)
    }

    suspend fun updateClipKenBurns(clipId: Long, mode: KenBurnsMode) {
        val clip = dao.getClip(clipId) ?: return
        dao.updateClip(clip.copy(kenBurnsMode = mode.name))
        touchProject(clip.projectId)
    }

    suspend fun updateClipAudioFades(clipId: Long, fadeInMs: Long, fadeOutMs: Long) {
        val clip = dao.getClip(clipId) ?: return
        dao.updateClip(
            clip.copy(
                audioFadeInMs = fadeInMs.coerceIn(0L, 3000L),
                audioFadeOutMs = fadeOutMs.coerceIn(0L, 3000L)
            )
        )
        touchProject(clip.projectId)
    }

    suspend fun duplicateClip(clipId: Long): Long? {
        val src = dao.getClip(clipId) ?: return null
        val all = dao.getClipsForProject(src.projectId).sortedBy { it.timelineOrder }.toMutableList()
        val idx = all.indexOfFirst { it.id == clipId }.coerceAtLeast(0)
        val newId = dao.insertClip(
            src.copy(
                id = 0L,
                timelineOrder = idx + 1,
                capturedAt = System.currentTimeMillis(),
                selectionReason = "复制片段副本"
            )
        )
        val refreshed = dao.getClipsForProject(src.projectId).sortedBy { it.timelineOrder }
        val reindexed = refreshed.mapIndexed { order, item -> item.copy(timelineOrder = order) }
        dao.updateClips(reindexed)
        touchProject(src.projectId)
        return newId
    }

    suspend fun resetClipEdits(clipId: Long) {
        val clip = dao.getClip(clipId) ?: return
        dao.updateClip(
            clip.copy(
                trimStartMs = 0L,
                trimEndMs = clip.durationMs,
                speed = 1f,
                transitionType = ClipTransition.NONE.name,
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
                selectionReason = "已恢复默认参数"
            )
        )
        touchProject(clip.projectId)
    }

    suspend fun autoSnapClipsToBgmBeats(projectId: Long): Int {
        val project = dao.getProject(projectId) ?: return 0
        val bgm = BgmTrack.fromNameSafe(project.bgmTrack)
        val beatMs = when {
            project.customBgmBpm in 45..210 -> (60_000L / project.customBgmBpm.toLong()).coerceIn(300L, 1200L)
            bgm.beatIntervalMs > 0L -> bgm.beatIntervalMs
            else -> 600L
        }
        val clips = dao.getClipsForProject(projectId).filter { it.includeInEdit && !it.userLocked }
        val updated = mutableListOf<ClipEntity>()
        clips.forEach { clip ->
            val maxDur = clip.durationMs.coerceAtLeast(1000L)
            val curEnd = if (clip.trimEndMs > 0L) clip.trimEndMs else maxDur
            val curSpan = (curEnd - clip.trimStartMs).coerceAtLeast(600L)
            val snappedBeats = ((curSpan / beatMs).coerceAtLeast(1L) * beatMs).coerceIn(600L, maxDur - clip.trimStartMs)
            val nextEnd = (clip.trimStartMs + snappedBeats).coerceIn((clip.trimStartMs + 500L).coerceAtMost(maxDur), maxDur)
            if (nextEnd != curEnd) {
                updated.add(clip.copy(trimEndMs = nextEnd, selectionReason = "BGM ${beatMs}ms 节拍自动对齐"))
            }
        }
        if (updated.isNotEmpty()) {
            dao.updateClips(updated)
            touchProject(projectId)
        }
        return updated.size
    }

    suspend fun updateProjectSubtitleStyle(projectId: Long, style: SubtitleStylePreset) {
        val project = dao.getProject(projectId) ?: return
        dao.updateProject(project.copy(subtitleStyle = style.name, updatedAt = System.currentTimeMillis()))
    }

    /** 保存自动章节与小标题（JSON，见 ChapterCodec）；传空串即清空章节。 */
    suspend fun updateProjectChapters(projectId: Long, chaptersJson: String) {
        val project = dao.getProject(projectId) ?: return
        dao.updateProject(project.copy(chaptersJson = chaptersJson, updatedAt = System.currentTimeMillis()))
    }

    /**
     * 保存项目级多机位对齐状态 JSON（[com.cuelens.app.multicam.MulticamCodec] 编解码）。
     * 传空串表示清除该项目的对齐结果。
     */
    suspend fun updateProjectMulticamAlign(projectId: Long, multicamJson: String) {
        val project = dao.getProject(projectId) ?: return
        dao.updateProject(
            project.copy(
                multicamAlignJson = multicamJson,
                updatedAt = System.currentTimeMillis()
            )
        )
    }

    /**
     * 应用多机位「同步切换」改写方案（纯逻辑由 [com.cuelens.app.multicam.MulticamCutPlanner.buildTimelineRewrite] 生成）：
     * 一次性更新既有片段（停用参与机位原行 / 顺延其它片段），插入各机位分段新行（id=0 → 新 id），
     * 并把来源片段的双语字幕复制到新分段（字幕按原片时间轴存储，可直接沿用）。
     * 返回新插入的片段 id 列表（顺序与 [rewrite.inserts] 一致）。
     */
    suspend fun applyMulticamSyncRewrite(
        projectId: Long,
        rewrite: com.cuelens.app.multicam.MulticamTimelineRewrite
    ): List<Long> {
        if (rewrite.updatedExisting.isNotEmpty()) {
            dao.updateClips(rewrite.updatedExisting)
        }
        val insertedIds = ArrayList<Long>(rewrite.inserts.size)
        val allCues = dao.getSubtitleCues(projectId)
        rewrite.inserts.forEach { ins ->
            val newId = dao.insertClip(ins.clip)
            insertedIds.add(newId)
            val srcCues = allCues.filter { it.clipId == ins.sourceClipId }
            if (srcCues.isNotEmpty()) {
                dao.insertSubtitleCues(srcCues.map { it.copy(id = 0L, clipId = newId) })
            }
        }
        touchProject(projectId)
        return insertedIds
    }

    /** 撤销多机位「同步切换」：删除插入的分段片段及其复制的字幕，并恢复应用前的全部片段快照。 */
    suspend fun undoMulticamSyncRewrite(
        projectId: Long,
        previousClips: List<ClipEntity>,
        insertedClipIds: List<Long>
    ) {
        insertedClipIds.forEach { id ->
            dao.clearSubtitleCuesForClip(id)
            dao.deleteClip(id)
        }
        if (previousClips.isNotEmpty()) {
            dao.updateClips(previousClips)
        }
        touchProject(projectId)
    }

    suspend fun updateClipContributorTag(clipId: Long, tag: String) {
        val clip = dao.getClip(clipId) ?: return
        dao.updateClip(clip.copy(contributorTag = tag.trim().ifBlank { "主机位" }))
        touchProject(clip.projectId)
    }

    suspend fun correctClipLabels(clipId: Long, shotType: ShotType, quality: QualityLabel) {
        val clip = dao.getClip(clipId) ?: return
        dao.updateClip(clip.copy(userShotType = shotType.name, userQualityLabel = quality.name))
        touchProject(clip.projectId)
    }

    suspend fun applyNarrativePlan(
        projectId: Long,
        beats: List<NarrativeBeat>,
        facts: List<FactCheckDraft>,
        engineLabel: String
    ) {
        val existing = dao.getClipsForProject(projectId)
        val beatMap = beats.associateBy { it.clipId }
        val updated = existing.mapIndexed { idx, clip ->
            val beat = beatMap[clip.id]
            if (beat != null) {
                val resolvedStart = beat.trimStartMs.coerceIn(0L, (clip.durationMs - 500L).coerceAtLeast(0L))
                val rawEnd = if (beat.trimEndMs > 0L) beat.trimEndMs else clip.durationMs
                val resolvedEnd = rawEnd.coerceIn((resolvedStart + 500L).coerceAtMost(clip.durationMs), clip.durationMs)
                clip.copy(
                    timelineOrder = beat.orderIndex,
                    includeInEdit = beat.included,
                    selectionReason = beat.reason,
                    subtitleDraft = beat.subtitleDraft,
                    trimStartMs = resolvedStart,
                    trimEndMs = resolvedEnd
                )
            } else {
                clip.copy(timelineOrder = beats.size + idx)
            }
        }
        dao.updateClips(updated)

        // 重新编排时保留用户已经核对/修订的事实，避免反馈与核对进度被清空。
        val existingFacts = dao.getFactChecks(projectId)
        val project = dao.getProject(projectId) ?: return
        val isDemoProject = project.isDemoData
        val retainedFacts = facts.map { draft ->
            val old = existingFacts.firstOrNull {
                it.category == draft.category.name && it.valueText == draft.extractedValue
            }
            val label = when {
                isDemoProject && old?.label?.startsWith("演示数据") == true -> old.label
                isDemoProject && !draft.label.startsWith("演示数据") -> "演示数据 · ${draft.label}"
                else -> draft.label
            }
            old?.copy(label = label, sourceClipId = draft.sourceClipId, sourceType = draft.sourceType)
                ?: FactCheckEntity(
                    projectId = projectId,
                    category = draft.category.name,
                    label = label,
                    valueText = draft.extractedValue,
                    verified = false,
                    sourceClipId = draft.sourceClipId,
                    sourceType = draft.sourceType
                )
        }
        dao.clearFactChecks(projectId)
        if (retainedFacts.isNotEmpty()) dao.insertFactChecks(retainedFacts)

        dao.updateProject(
            project.copy(
                updatedAt = System.currentTimeMillis(),
                lastPlanEngine = engineLabel
            )
        )
    }

    /**
     * 写回单条事实。冲突项只能通过显式裁决（采用口述 / 采用画面 / 标为无法判断）变更，
     * 待裁决冲突不得被直接勾选为已核对；无法判断始终保持未核对。
     */
    suspend fun updateFactCheck(fact: FactCheckEntity) {
        val existing = dao.getFactCheck(fact.id)
        val guarded = FactConflictEngine.guardUpdate(
            existing = existing?.toFactRecord(),
            incoming = fact.toFactRecord()
        )
        val safe = fact.copy(
            valueText = guarded.valueText,
            verified = guarded.verified,
            conflictState = guarded.conflictState.name,
            conflictVoiceValue = guarded.conflictVoiceValue,
            conflictVisualValue = guarded.conflictVisualValue,
            conflictVisualClipId = guarded.conflictVisualClipId,
            conflictReason = guarded.conflictReason
        )
        dao.updateFactCheck(safe)
        touchProject(safe.projectId)
    }

    suspend fun updateLastExportPath(projectId: Long, path: String) {
        val project = dao.getProject(projectId) ?: return
        val now = System.currentTimeMillis()
        dao.updateProject(
            project.copy(
                updatedAt = now,
                lastExportPath = path,
                firstExportedAt = if (project.firstExportedAt == 0L) now else project.firstExportedAt
            )
        )
    }

    companion object {
        fun encodeSnapshotsJson(snapshots: List<ClipEditSnapshot>): String {
            val arr = JSONArray()
            snapshots.forEach { s ->
                arr.put(
                    JSONObject()
                        .put("clipId", s.clipId)
                        .put("timelineOrder", s.timelineOrder)
                        .put("includeInEdit", s.includeInEdit)
                        .put("trimStartMs", s.trimStartMs)
                        .put("trimEndMs", s.trimEndMs)
                        .put("selectionReason", s.selectionReason)
                        .put("subtitleDraft", s.subtitleDraft)
                        .put("subtitleEn", s.subtitleEn)
                        .put("voiceoverText", s.voiceoverText)
                        .put("voiceoverPath", s.voiceoverPath)
                        .put("speed", s.speed.toDouble())
                        .put("transitionType", s.transitionType)
                        .put("volumeGain", s.volumeGain.toDouble())
                )
            }
            return arr.toString()
        }

        fun decodeSnapshotsJson(json: String): List<ClipEditSnapshot> {
            if (json.isBlank()) return emptyList()
            return runCatching {
                val arr = JSONArray(json)
                (0 until arr.length()).mapNotNull { i ->
                    val o = arr.optJSONObject(i) ?: return@mapNotNull null
                    ClipEditSnapshot(
                        clipId = o.optLong("clipId", -1L),
                        timelineOrder = o.optInt("timelineOrder", 0),
                        includeInEdit = o.optBoolean("includeInEdit", true),
                        trimStartMs = o.optLong("trimStartMs", 0L),
                        trimEndMs = o.optLong("trimEndMs", 0L),
                        selectionReason = o.optString("selectionReason", ""),
                        subtitleDraft = o.optString("subtitleDraft", ""),
                        subtitleEn = o.optString("subtitleEn", ""),
                        voiceoverText = o.optString("voiceoverText", ""),
                        voiceoverPath = o.optString("voiceoverPath", ""),
                        speed = o.optDouble("speed", 1.0).toFloat(),
                        transitionType = o.optString("transitionType", "NONE"),
                        volumeGain = o.optDouble("volumeGain", 1.0).toFloat()
                    )
                }.filter { it.clipId > 0L }
            }.getOrDefault(emptyList())
        }
    }

    suspend fun replaceProjectSlots(
        projectId: Long,
        specs: List<Triple<String, ShotType, String>>
    ) {
        if (specs.isEmpty()) return
        val existing = dao.getSlots(projectId)
        val completedTypes = existing.filter { it.isCompleted }.map { it.shotType }.toSet()
        dao.clearSlots(projectId)
        dao.insertSlots(
            specs.mapIndexed { index, (title, type, guidance) ->
                ShotSlotEntity(
                    projectId = projectId,
                    orderIndex = index,
                    title = title.take(18),
                    shotType = type.name,
                    guidance = guidance.take(60),
                    isCompleted = type.name in completedTypes
                )
            }
        )
        touchProject(projectId)
    }

    fun loadVlmConfig(): VlmConfig {
        val rawEnc = prefs.getString("vlm_api_key_enc", null)
        val rawPlain = prefs.getString("vlm_api_key", "") ?: ""
        val apiKey = when {
            !rawEnc.isNullOrEmpty() -> AndroidKeystoreApiKeyCipher.decrypt(rawEnc) ?: rawPlain
            rawPlain.isNotEmpty() -> {
                // 旧版明文自动尝试原地迁移为 Android Keystore AES-256-GCM 密文
                val migrated = AndroidKeystoreApiKeyCipher.encrypt(rawPlain)
                if (!migrated.isNullOrEmpty()) {
                    prefs.edit()
                        .putString("vlm_api_key_enc", migrated)
                        .putBoolean("vlm_api_key_encrypted_flag", true)
                        .remove("vlm_api_key")
                        .apply()
                }
                rawPlain
            }
            else -> ""
        }
        return VlmConfig(
            baseUrl = prefs.getString("vlm_base_url", "https://open.bigmodel.cn/api/paas/v4")
                ?: "https://open.bigmodel.cn/api/paas/v4",
            apiKey = apiKey,
            model = prefs.getString("vlm_model", "glm-4v-flash") ?: "glm-4v-flash",
            earphoneHintsEnabled = prefs.getBoolean("earphone_hints_enabled", false),
            aiDisclosureEnabled = prefs.getBoolean("ai_disclosure_enabled", true),
            themeMode = ThemeMode.fromNameSafe(prefs.getString("theme_mode", ThemeMode.SYSTEM.name)),
            aiLiveDirectorEnabled = prefs.getBoolean("ai_live_director_enabled", true),
            voiceEnhanceDspEnabled = prefs.getBoolean("voice_enhance_dsp_enabled", false),
            soundHighlightEnabled = prefs.getBoolean("sound_highlight_enabled", true),
            sensitiveRedactionEnabled = prefs.getBoolean("sensitive_redaction_enabled", true),
            voiceCommandEnabled = prefs.getBoolean("voice_command_enabled", true),
            edgeNarrativeModelEnabled = prefs.getBoolean("edge_narrative_model_enabled", true)
        )
    }

    fun saveVlmConfig(config: VlmConfig) {
        val trimmedKey = config.apiKey.trim()
        val editor = prefs.edit()
            .putString("vlm_base_url", config.baseUrl.trim())
            .putString("vlm_model", config.model.trim().ifEmpty { "glm-4v-flash" })
            .putBoolean("earphone_hints_enabled", config.earphoneHintsEnabled)
            .putBoolean("ai_disclosure_enabled", config.aiDisclosureEnabled)
            .putString("theme_mode", config.themeMode.name)
            .putBoolean("ai_live_director_enabled", config.aiLiveDirectorEnabled)
            .putBoolean("voice_enhance_dsp_enabled", config.voiceEnhanceDspEnabled)
            .putBoolean("sound_highlight_enabled", config.soundHighlightEnabled)
            .putBoolean("sensitive_redaction_enabled", config.sensitiveRedactionEnabled)
            .putBoolean("voice_command_enabled", config.voiceCommandEnabled)
            .putBoolean("edge_narrative_model_enabled", config.edgeNarrativeModelEnabled)
        if (trimmedKey.isEmpty()) {
            editor.remove("vlm_api_key_enc")
                .remove("vlm_api_key")
                .putBoolean("vlm_api_key_encrypted_flag", false)
        } else {
            val encrypted = AndroidKeystoreApiKeyCipher.encrypt(trimmedKey)
            if (!encrypted.isNullOrEmpty()) {
                editor.putString("vlm_api_key_enc", encrypted)
                    .putBoolean("vlm_api_key_encrypted_flag", true)
                    .remove("vlm_api_key")
            } else {
                // 设备 Keystore 不可用时安全降级并如实标记未加密
                editor.putString("vlm_api_key", trimmedKey)
                    .remove("vlm_api_key_enc")
                    .putBoolean("vlm_api_key_encrypted_flag", false)
            }
        }
        editor.apply()
    }

    /** 当前保存的 API Key 是否已通过 Android Keystore AES-256-GCM 加密。 */
    fun isApiKeyEncrypted(): Boolean =
        prefs.getBoolean("vlm_api_key_encrypted_flag", false) &&
            !prefs.getString("vlm_api_key_enc", null).isNullOrEmpty()

    private suspend fun touchProject(projectId: Long) {
        val project = dao.getProject(projectId) ?: return
        dao.updateProject(project.copy(updatedAt = System.currentTimeMillis()))
    }

    private fun findBestMatchingSlot(
        slots: List<ShotSlotEntity>,
        shotType: ShotType
    ): ShotSlotEntity? {
        return slots.firstOrNull { !it.isCompleted && it.shotType == shotType.name }
            ?: slots.firstOrNull { !it.isCompleted }
    }

    private fun buildDefaultSlots(projectId: Long, template: SceneTemplate): List<ShotSlotEntity> {
        val specs: List<Triple<String, ShotType, String>> = when (template) {
            SceneTemplate.FOOD_EXPLORE -> listOf(
                Triple("门头与街道远景", ShotType.WIDE, "拍清楚店铺招牌与周边街道氛围（3~5秒）"),
                Triple("推门/入座转场", ShotType.TRANSITION, "推门或举杯遮挡移开，做进店视觉转场"),
                Triple("店内环境与座位", ShotType.MEDIUM, "交代装修风格、灯光与桌边取景"),
                Triple("菜品/饮品特写", ShotType.CLOSE_UP, "靠近拍纹理、拉丝或气泡，注意防抖"),
                Triple("现场真实评价口述", ShotType.TALKING, "随口说说味道、价格与推荐理由（5秒即可）")
            )

            SceneTemplate.CITY_TRAVEL -> listOf(
                Triple("抵达地标全景", ShotType.WIDE, "横移或固定 4 秒展示目的地开阔场景"),
                Triple("街头行走转场", ShotType.TRANSITION, "低角度脚步或路牌切过画面做转场"),
                Triple("沿途人物与互动", ShotType.INTERACTION, "拍同伴指路、打卡或自然交流瞬间"),
                Triple("城市风物小细节", ShotType.CLOSE_UP, "招牌、门票、光影树叶等局部特写"),
                Triple("旅途此刻感受口述", ShotType.TALKING, "录一句当时最想记住的心情或小插曲")
            )

            SceneTemplate.CAMPUS_EVENT -> listOf(
                Triple("场地全景氛围", ShotType.WIDE, "交代活动现场规模、舞台或海报背景"),
                Triple("准备/幕后花絮", ShotType.MEDIUM, "中景记录道具准备、候场或签到过程"),
                Triple("高光时刻特写", ShotType.CLOSE_UP, "聚焦手部操作、舞台细节或作品亮点"),
                Triple("伙伴欢呼互动", ShotType.INTERACTION, "拍下现场观众反应或同伴击掌瞬间"),
                Triple("活动感想场记", ShotType.TALKING, "口述一句今天最大的收获或有趣细节")
            )

            SceneTemplate.CUSTOM -> listOf(
                Triple("开篇环境建立", ShotType.WIDE, "用远景交代你在哪里、发生了什么"),
                Triple("动作衔接转场", ShotType.TRANSITION, "拍一段自然位移镜头承接下文"),
                Triple("核心主体中景", ShotType.MEDIUM, "稳定记录主角或关键事件过程"),
                Triple("关键细节特写", ShotType.CLOSE_UP, "靠近捕捉质感、文字或情绪细节"),
                Triple("个人观点口述", ShotType.TALKING, "补充一句真实想法，防止后期千篇一律")
            )
        }

        return specs.mapIndexed { index, (title, type, guidance) ->
            ShotSlotEntity(
                projectId = projectId,
                orderIndex = index,
                title = title,
                shotType = type.name,
                guidance = guidance,
                isCompleted = false
            )
        }
    }
}

private fun FactCheckDraft.toFactInput(): FactInput = FactInput(
    category = category,
    value = extractedValue,
    sourceType = sourceType,
    sourceClipId = sourceClipId,
    label = label
)

private fun FactCheckEntity.toFactRecord(): FactRecord = FactRecord(
    valueText = valueText,
    verified = verified,
    conflictState = FactConflictState.fromNameSafe(conflictState),
    conflictVoiceValue = conflictVoiceValue,
    conflictVisualValue = conflictVisualValue,
    conflictVisualClipId = conflictVisualClipId,
    conflictReason = conflictReason
)
