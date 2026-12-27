package com.cuelens.app.data

import androidx.room.withTransaction
import com.cuelens.app.reshoot.GuidedReshoot
import com.cuelens.app.reshoot.PendingReshootRecord
import com.cuelens.app.reshoot.PendingReshootStore
import com.cuelens.app.reshoot.ReshootInsertSlot
import com.cuelens.app.camera.StableRangeStore
import com.cuelens.app.capture.CaptureJournalStore
import com.cuelens.app.capture.CaptureTicket
import com.cuelens.app.edit.BackgroundAnalysisToken
import com.cuelens.app.edit.PendingSuggestionStore
import com.cuelens.app.edit.PendingTranscriptionSuggestion
import com.cuelens.app.edit.UserEditFenceStore
import com.cuelens.app.fact.FactManualGuardStore
import com.cuelens.app.fact.ManualFactGuard
import com.cuelens.app.factledger.FactLedgerEngine
import com.cuelens.app.quote.QuoteAssociationStore
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicLong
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
import com.cuelens.app.model.ShotGoalActionOutcome
import com.cuelens.app.model.ShotType
import com.cuelens.app.animatic.AnimaticDraftApplyResult
import com.cuelens.app.animatic.AnimaticDraftPlan
import com.cuelens.app.model.SubtitleStylePreset
import com.cuelens.app.model.ThemeMode
import com.cuelens.app.model.TimeCapsuleDraftEdit
import com.cuelens.app.model.QualityLabel
import com.cuelens.app.model.VlmConfig
import com.cuelens.app.stance.StanceVersionPlan
import com.cuelens.app.perspective.PerspectiveVersionPlan
import com.cuelens.app.stance.VersionBasisSource
import com.cuelens.app.stance.VersionBasisState
import com.cuelens.app.replace.PictureReplacementStore
import com.cuelens.app.meaning.MeaningStore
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
    internal val appContext = context.applicationContext
    internal val dao = CueDatabase.getInstance(appContext).cueDao()
    internal val prefs = appContext.getSharedPreferences("cuelens_settings", Context.MODE_PRIVATE)

    // 任务卡 01：编辑保护状态沿用既有 cuelens_settings（键前缀 edit_protect_），不新增存储文件、不改 Room schema。
    internal val keyValueStore: KeyValueStore = SharedPreferencesKeyValueStore(prefs)
    internal val editFenceStore = UserEditFenceStore(keyValueStore)
    internal val pendingSuggestionStore = PendingSuggestionStore(keyValueStore)
    internal val pendingReshootStore = PendingReshootStore(keyValueStore)
    internal val captureJournalStore = CaptureJournalStore(keyValueStore)
    internal val factManualGuardStore = FactManualGuardStore(keyValueStore)
    // 任务卡 02：分镜目标 / 用途确认 / 已移除候选沿用同一套 KeyValueStore（键前缀 shot_goal_）。
    internal val shotGoalStore = ShotGoalStore(keyValueStore)
    // 任务卡 04：原话↔已采用候选关联（键 quote_picture_associations_v1），交给 07 复用；沿用同一 KeyValueStore。
    internal val quoteAssociationStore = QuoteAssociationStore(keyValueStore)
    // 任务卡 05：稳定区间轻量元数据（键 stable_ranges_v1：候选核心 / 代表帧位置 / 手动锁定 / 确认应用），零 Room 迁移。
    internal val stableRangeStore = StableRangeStore(keyValueStore)
    // 任务卡 07：只换画面、保留原声的关联（键 picture_replacements_v1）；沿用同一 KeyValueStore，零 Room 迁移。
    internal val pictureReplacementStore = PictureReplacementStore(keyValueStore)
    // 任务卡 06：收工补救方案状态（键 shot_remedy_project_<id>_v1：离场 / 四选一处置 / 口述 / 删断言 / 补拍待办 / 去重指纹），零 Room 迁移。
    internal val remedyStore = RemedyStore(keyValueStore)
    // 任务卡 08：原意检查的原句记录与人工确认（键 meaning_check_v1）；沿用同一 KeyValueStore，零 Room 迁移。
    internal val meaningStore = MeaningStore(keyValueStore)
    internal val editCommitStore: EditCommitStore = RoomEditCommitStore(this)
    /** 串行化「用户编辑围栏递增 + 听写提交 + 事实重建」，避免校验与写入之间被并发编辑插入。 */
    internal val editFenceMutex = Mutex()
    /** 串行化同一进程内的录制保存，配合数据库按文件路径查重实现幂等入库。 */
    internal val captureSaveMutex = Mutex()
    internal val adHocTicketSequence = AtomicLong(0L)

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
        editFenceMutex.withLock {
            val clipIds = dao.getClipsForProject(projectId).map { it.id }
            clipIds.forEach { cid ->
                val cleared = cues.none { it.clipId == cid && (it.textZh.isNotBlank() || it.textEn.isNotBlank()) }
                editFenceStore.bumpSubtitleEdit(projectId, cid, cleared = cleared)
            }
            CueDatabase.getInstance(appContext).withTransaction {
                dao.clearSubtitleCues(projectId)
                if (cues.isNotEmpty()) {
                    dao.insertSubtitleCues(cues.map { it.copy(id = 0L, projectId = projectId) })
                }
                touchProject(projectId)
            }
        }
    }

    suspend fun replaceSubtitleCuesForClip(
        projectId: Long,
        clipId: Long,
        cues: List<SubtitleCueEntity>
    ) {
        editFenceMutex.withLock {
            val sorted = cues.filter { it.textZh.isNotBlank() || it.textEn.isNotBlank() }
                .sortedBy { it.startMs }
            editFenceStore.bumpSubtitleEdit(projectId, clipId, cleared = sorted.isEmpty())
            CueDatabase.getInstance(appContext).withTransaction {
                dao.clearSubtitleCuesForClipInProject(projectId, clipId)
                if (sorted.isNotEmpty()) {
                    dao.insertSubtitleCues(sorted.map { it.copy(id = 0L, projectId = projectId, clipId = clipId) })
                }
                val firstCue = sorted.firstOrNull()
                dao.getClip(clipId)?.takeIf { it.projectId == projectId }?.let { clip ->
                    dao.updateClip(
                        clip.copy(
                            subtitleDraft = firstCue?.textZh?.trim().orEmpty(),
                            subtitleEn = firstCue?.textEn?.trim().orEmpty()
                        )
                    )
                }
                touchProject(projectId)
            }
        }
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
        // 任务卡 01：项目删除后清理编辑保护状态，避免残留待办把素材/建议挂到已删除项目。
        editFenceStore.clearProject(projectId)
        pendingSuggestionStore.clearProject(projectId)
        pendingReshootStore.clearProject(projectId)
        captureJournalStore.removeProject(projectId)
        factManualGuardStore.clearProject(projectId)
        // 任务卡 02：清理该项目的目标关联 / 用途确认 / 已移除候选。
        shotGoalStore.clearProject(projectId)
        // 任务卡 04：清理该项目的原话↔候选关联（仅清本机键值，不触碰任何媒体文件）。
        quoteAssociationStore.clearProject(projectId)
        // 任务卡 07：清理该项目的换画面关联（仅清本机键值，不触碰任何媒体文件）。
        pictureReplacementStore.clearProject(projectId)
        // 任务卡 06：清理该项目的收工补救状态（离场 / 处置 / 口述 / 删断言 / 待确认补拍 / 去重指纹）。
        remedyStore.clearProject(projectId)
        // 任务卡 08：清理该项目的原句记录与人工确认（仅清本机键值，不触碰任何媒体文件）。
        meaningStore.clearProject(projectId)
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
    suspend fun createTimeCapsuleProject(edit: TimeCapsuleDraftEdit) : Long? =
        createTimeCapsuleProjectImpl(edit)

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
    suspend fun exportProjectDataSnapshot(projectId: Long) : ProjectBundleSnapshot? =
        exportProjectDataSnapshotImpl(projectId)

    /**
     * 将校验通过的 `.cuelens.zip` 导入为全新独立工程，并完成全部外键重映射与媒体路径回填。
     */
    suspend fun importProjectFromBundle(
        payload: ProjectBundleManager.VerifiedBundlePayload
    ) : BundleImportResult =
        importProjectFromBundleImpl(payload)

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
    ) : Long =
        saveTimelineVersionImpl(projectId, name, preset, basisSummary, basisSource, localBasisSummary, stanceRole)

    /**
     * 口述立场多版本衍生：把规划好的片段级编辑（入选 / 顺序 / 裁剪 / 变速 / 转场 / 选段依据）与版本级字段
     * （叙事风格 / 配乐 / 调色 / 目标时长）写回当前时间线，并保存为带依据摘要的 TimelineVersion。
     * 不修改原片文件、口述场记、字幕草稿、配音文案与项目画幅 / 自定义配乐设置。
     */
    suspend fun applyStanceVersionPlan(projectId: Long, plan: StanceVersionPlan) : Long =
        applyStanceVersionPlanImpl(projectId, plan)

    /**
     * 覆盖式保存某个立场衍生角色：先应用并保存新快照，再删除该角色旧版本（按 stanceRole 识别，不误删手动 / 其它版本）。
     */
    suspend fun replaceStanceVersion(projectId: Long, plan: StanceVersionPlan) : Long =
        replaceStanceVersionImpl(projectId, plan)

    /**
     * 同行多视角共创：覆盖式保存某个成员视角或双视角反差版本（按 stanceRole == roleKey 识别），
     * 零 Room 迁移，可直接复用既有 A/B 版本并排对比与回滚。
     */
    suspend fun replacePerspectiveVersion(projectId: Long, plan: PerspectiveVersionPlan) : Long =
        replacePerspectiveVersionImpl(projectId, plan)

    /** 云端优化成功后更新版本依据文案与来源标注（同时保留端侧基线，供回退）；状态转换由纯逻辑 [VersionBasisState] 完成。 */
    suspend fun updateTimelineVersionBasis(
        versionId: Long,
        basisSummary: String,
        basisSource: String,
        localBasisSummary: String? = null
    ) : Boolean =
        updateTimelineVersionBasisImpl(versionId, basisSummary, basisSource, localBasisSummary)

    /** 回退到端侧规则依据文案：仅恢复依据文本与来源标注，版本快照与名称不变。无端侧基线时返回 false。 */
    suspend fun rollbackTimelineVersionBasis(versionId: Long) : Boolean =
        rollbackTimelineVersionBasisImpl(versionId)

    suspend fun applyTimelineVersion(projectId: Long, version: TimelineVersionEntity) {
        applyTimelineVersionImpl(projectId, version)
    }

    /**
     * 任务卡 09 · 用户主动「生成草稿」：只用已确认真实素材写时间线（有效区间来自任务卡 05），
     * 旧时间线保存为版本「草稿前旧版」、新草稿保存为「试看草稿」，同一事务失败整体回滚；
     * 占位文字 / 未确认候选 / 待确认补拍永不写入；存在锁定片段时拒绝且不改动时间线。
     */
    suspend fun generateAnimaticDraft(projectId: Long, draft: AnimaticDraftPlan): AnimaticDraftApplyResult =
        generateAnimaticDraftImpl(projectId, draft)

    /** 任务卡 09 · 试看序列换片：把某分镜已确认的旧素材替换为新素材（统一引擎校验，成功才在同一事务写目标关联）。 */
    suspend fun replaceConfirmedClipForSlot(
        projectId: Long,
        slotId: Long,
        newClipId: Long,
        nowMs: Long = System.currentTimeMillis()
    ): ShotGoalActionOutcome = replaceConfirmedClipForSlotImpl(projectId, slotId, newClipId, nowMs)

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
        rollbackTimelineVersionImpl(projectId, snapshots, narrativeStyle, bgmTrack, colorLut, aspectRatio, activeVersionName)
    }

    suspend fun deleteTimelineVersion(versionId: Long) {
        deleteTimelineVersionImpl(versionId)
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
    ) : Long =
        saveGeneratedMediaClipImpl(projectId, filePath, durationMs, shotType, voiceNote, locationHint, mediaSourceType, isAiStylized, insertAfterClipId)

    /**
     * 统一媒体导入：同时兼容系统相册视频与静态照片（照片自动转为 3.5s Ken Burns 动态片段）。
     */
    suspend fun importExternalMedia(projectId: Long, sourceUri: Uri) : Long? =
        importExternalMediaImpl(projectId, sourceUri)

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

    /**
     * 任务卡 01：后台视觉标签按列更新，不再「读整行 → 改字段 → 写整行」。
     * 这样即使后台分析期间用户改了场记 / 字幕 / 裁剪，标签写入也不会把旧快照写回去。
     */
    suspend fun updateClipVisualSemantics(clipId: Long, tagsCsv: String, embeddingCsv: String) {
        dao.updateClipVisualSemanticsById(clipId, tagsCsv, embeddingCsv)
    }

    /** 任务卡 01：波形按列更新（同上，不触碰任何用户可编辑列）。 */
    suspend fun updateClipWaveform(clipId: Long, waveformJson: String) {
        dao.updateClipWaveformById(clipId, waveformJson)
    }

    /** 按列更新波形，并校验素材仍属于指定项目；返回是否命中（素材已删除 / 换项目时为 false）。 */
    suspend fun updateClipWaveformIfOwned(projectId: Long, clipId: Long, waveformJson: String): Boolean =
        dao.updateClipWaveformIfOwned(projectId, clipId, waveformJson) > 0

    /** 按列更新视觉标签与向量，并校验素材仍属于指定项目；返回是否命中。 */
    suspend fun updateClipVisualSemanticsIfOwned(
        projectId: Long,
        clipId: Long,
        tagsCsv: String,
        embeddingCsv: String
    ): Boolean = dao.updateClipVisualSemanticsIfOwned(projectId, clipId, tagsCsv, embeddingCsv) > 0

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

    /**
     * R11：补充素材按素材 ID 扫描的受保护写入。
     * 仅当素材仍属于 [projectId]、[filePath] / [trimStartMs] / [trimEndMs] / [durationMs] 未变且
     * 现有脱敏框仍为 [expectedRegionsJson] 时，原子更新脱敏框与扫描记录两列（不触碰 includeInEdit、
     * 时间线、豁免、字幕或换画面关联）。返回 false 表示素材在扫描期间已变化，旧结果不得落库。
     */
    suspend fun updateClipSensitiveScanIfUnchanged(
        clipId: Long,
        projectId: Long,
        filePath: String,
        trimStartMs: Long,
        trimEndMs: Long,
        durationMs: Long,
        expectedRegionsJson: String,
        regionsJson: String,
        scanJson: String
    ): Boolean {
        val changed = dao.updateClipSensitiveScanIfUnchanged(
            regionsJson = regionsJson,
            scanJson = scanJson,
            clipId = clipId,
            projectId = projectId,
            filePath = filePath,
            trimStartMs = trimStartMs,
            trimEndMs = trimEndMs,
            durationMs = durationMs,
            expectedRegionsJson = expectedRegionsJson
        )
        if (changed > 0) touchProject(projectId)
        return changed > 0
    }

    suspend fun getClip(clipId: Long): ClipEntity? = dao.getClip(clipId)

    /**
     * 在指定原片时间点把单个片段一分为二（保留同一原片引用，同步切分双语字幕/动效/音效）。
     */
    suspend fun splitClipAt(projectId: Long, clipId: Long, splitSourceMs: Long) : Long? =
        splitClipAtImpl(projectId, clipId, splitSourceMs)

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
        editFenceMutex.withLock {
            CueDatabase.getInstance(appContext).withTransaction {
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
                // 撤销/切版本/回滚若改动了字幕文本，同样视为用户行为，令在途自动听写降级为建议。
                restored.forEachIndexed { idx, clip ->
                    val old = existing[idx]
                    if (old.subtitleDraft != clip.subtitleDraft || old.subtitleEn != clip.subtitleEn) {
                        val cleared = clip.subtitleDraft.isBlank() && clip.subtitleEn.isBlank()
                        editFenceStore.bumpSubtitleEdit(projectId, clip.id, cleared = cleared)
                    }
                }
                dao.updateClips(restored)
                touchProject(projectId)
            }
        }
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
        mediaSourceType: String = "CAMERA_VIDEO",
        holdForReview: Boolean = false
    ) : Long =
        saveCapturedClipImpl(projectId, filePath, durationMs, metrics, voiceNote, locationHint, lockedSlotId, thumbnailPath, bookmarksJson, mediaSourceType, holdForReview)

    /**
     * 任务卡 01：受保护的补拍放置。候选校验（仍属于本项目 / 未锁定 / 未入剪）、位置校验与时间线更新
     * 在同一事务内完成；成功后清理待预览待办，重复确认幂等，失败不改时间线也不丢待办。
     */
    internal suspend fun applyReshootTask(
        task: GuidedReshoot,
        replace: Boolean,
        nowMs: Long = System.currentTimeMillis(),
        candidateRange: Pair<Long, Long>? = null,
        muteCandidate: Boolean = false
    ): EditCommitOrchestrator.ReshootApplyOutcome = applyReshootTaskImpl(task, replace, nowMs, candidateRange, muteCandidate)

    /** 兼容旧调用：仅返回放置前后的时间线快照。 */
    internal suspend fun placeReshoot(task: GuidedReshoot, replace: Boolean): Pair<List<ClipEntity>, List<ClipEntity>>? {
        val outcome = applyReshootTask(task, replace)
        return (outcome as? EditCommitOrchestrator.ReshootApplyOutcome.Applied)?.let { it.before to it.after }
    }

    // ------------------------------------------------------------------
    // 任务卡 01 · 后台分析围栏 / 迟到建议 / 录制票据 / 待预览补拍
    // ------------------------------------------------------------------

    internal suspend fun beginBackgroundAnalysis(projectId: Long, clipId: Long): BackgroundAnalysisToken =
        beginBackgroundAnalysisImpl(projectId, clipId)

    internal suspend fun commitAutoTranscription(
        token: BackgroundAnalysisToken,
        payload: EditCommitOrchestrator.AutoTranscriptionPayload,
        nowMs: Long = System.currentTimeMillis()
    ): EditCommitOrchestrator.AutoTranscriptionCommitOutcome =
        commitAutoTranscriptionImpl(token, payload, nowMs)

    internal suspend fun applyPendingTranscriptionSuggestion(
        projectId: Long,
        clipId: Long,
        nowMs: Long = System.currentTimeMillis()
    ): EditCommitOrchestrator.AutoTranscriptionCommitOutcome =
        applyPendingTranscriptionSuggestionImpl(projectId, clipId, nowMs)

    internal fun dismissPendingTranscriptionSuggestion(projectId: Long, clipId: Long): Boolean =
        pendingSuggestionStore.remove(projectId, clipId)

    internal fun getPendingTranscriptionSuggestions(projectId: Long): List<PendingTranscriptionSuggestion> =
        pendingSuggestionStore.list(projectId)

    internal suspend fun getSubtitleCuesForClip(clipId: Long): List<SubtitleCueEntity> =
        dao.getSubtitleCuesForClip(clipId)

    internal fun beginCaptureSession(
        projectId: Long,
        slotId: Long?,
        reshootTaskId: String?,
        nowMs: Long = System.currentTimeMillis()
    ): CaptureTicket? = beginCaptureSessionImpl(projectId, slotId, reshootTaskId, nowMs)

    internal suspend fun saveCapturedClipFromTicket(
        ticket: CaptureTicket,
        filePath: String,
        durationMs: Long,
        metrics: FrameMetrics,
        voiceNote: String,
        locationHint: String = "",
        bookmarksJson: String = "",
        pendingReshootTask: GuidedReshoot? = null,
        activeProjectIdAtSave: Long?,
        nowMs: Long = System.currentTimeMillis()
    ): EditCommitOrchestrator.CaptureSaveOutcome = saveCapturedClipFromTicketImpl(
        ticket, filePath, durationMs, metrics, voiceNote, locationHint, bookmarksJson,
        pendingReshootTask, activeProjectIdAtSave, nowMs
    )

    internal fun findPendingReshoot(projectId: Long): PendingReshootRecord? = pendingReshootStore.find(projectId)

    internal suspend fun updatePendingReshootInsertSlot(
        projectId: Long,
        taskId: String,
        slot: ReshootInsertSlot?,
        nowMs: Long = System.currentTimeMillis()
    ): PendingReshootRecord? = pendingReshootStore.updateInsertSlot(projectId, taskId, slot, nowMs)

    internal suspend fun clearPendingReshoot(projectId: Long, taskId: String): Boolean =
        clearPendingReshootImpl(projectId, taskId)

    internal suspend fun keepReshootAsAsset(task: GuidedReshoot, nowMs: Long = System.currentTimeMillis()) =
        keepReshootAsAssetImpl(task, nowMs)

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
        editFenceMutex.withLock {
            val clip = dao.getClip(clipId) ?: return
            val clean = voiceNote.trim()
            // 任务卡 01：人工改场记（含主动清空）先递增用户修改版本，在途自动听写提交时只能降级为建议。
            val nextSubtitleDraft = clip.subtitleDraft.ifBlank { clean }
            editFenceStore.bumpVoiceEdit(clip.projectId, clipId, cleared = clean.isEmpty())
            if (nextSubtitleDraft != clip.subtitleDraft) {
                editFenceStore.bumpSubtitleEdit(clip.projectId, clipId, cleared = false)
            }
            CueDatabase.getInstance(appContext).withTransaction {
                // 任务卡 02：场记只补充叙事用途（口述），不再把中景改写成 TALKING；口述目标由用户确认，
                // 不在写场记时自动勾选 / 完成任何分镜（旧 isCompleted 字段仅作兼容缓存，不参与判断）。
                dao.updateClip(
                    clip.copy(
                        voiceNote = clean,
                        subtitleDraft = nextSubtitleDraft
                    )
                )
                touchProject(clip.projectId)
            }
        }
    }

    suspend fun updateClipInclude(clipId: Long, included: Boolean) {
        val clip = dao.getClip(clipId) ?: return
        dao.updateClip(clip.copy(includeInEdit = included))
        touchProject(clip.projectId)
    }

    suspend fun updateClipSubtitle(clipId: Long, subtitle: String) {
        editFenceMutex.withLock {
            val clip = dao.getClip(clipId) ?: return
            val clean = subtitle.trim()
            editFenceStore.bumpSubtitleEdit(clip.projectId, clipId, cleared = clean.isEmpty())
            dao.updateClip(clip.copy(subtitleDraft = clean))
            touchProject(clip.projectId)
        }
    }

    suspend fun updateClipBilingualSubtitle(clipId: Long, zh: String, en: String) {
        editFenceMutex.withLock {
            val clip = dao.getClip(clipId) ?: return
            val cleanZh = zh.trim()
            val cleanEn = en.trim()
            editFenceStore.bumpSubtitleEdit(clip.projectId, clipId, cleared = cleanZh.isEmpty() && cleanEn.isEmpty())
            dao.updateClip(clip.copy(subtitleDraft = cleanZh, subtitleEn = cleanEn))
            touchProject(clip.projectId)
        }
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
        replaceFactChecksImpl(projectId, facts)
    }

    suspend fun updateClipBatch(clips: List<ClipEntity>) {
        editFenceMutex.withLock {
            CueDatabase.getInstance(appContext).withTransaction {
                val existing = clips.filter { it.id > 0L }
                val newlySplit = clips.filter { it.id == 0L }
                existing.forEach { incoming ->
                    val old = dao.getClip(incoming.id) ?: return@forEach
                    if (old.projectId != incoming.projectId) return@forEach
                    if (old.subtitleDraft != incoming.subtitleDraft || old.subtitleEn != incoming.subtitleEn) {
                        val cleared = incoming.subtitleDraft.isBlank() && incoming.subtitleEn.isBlank()
                        editFenceStore.bumpSubtitleEdit(incoming.projectId, incoming.id, cleared = cleared)
                    }
                    if (old.voiceNote != incoming.voiceNote) {
                        editFenceStore.bumpVoiceEdit(incoming.projectId, incoming.id, cleared = incoming.voiceNote.isBlank())
                    }
                }
                if (existing.isNotEmpty()) {
                    dao.updateClips(existing)
                }
                newlySplit.forEach { dao.insertClip(it) }
                clips.firstOrNull()?.let { touchProject(it.projectId) }
            }
        }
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
        var cleanupProjectId: Long? = null
        var droppedFactIds: List<Long> = emptyList()
        var remainingClipsForGoals: List<ClipEntity> = emptyList()
        var deletedFilePath: String? = null
        editFenceMutex.withLock {
            CueDatabase.getInstance(appContext).withTransaction {
                val clip = dao.getClip(clipId)
                dao.deleteClip(clipId)
                if (clip != null) {
                    deletedFilePath = clip.filePath
                    val projectId = clip.projectId
                    cleanupProjectId = projectId
                    val remainingClips = dao.getClipsForProject(projectId)
                    remainingClipsForGoals = remainingClips
                    val facts = dao.getFactChecks(projectId)
                    // 任务卡 01：删除来源片段时清理其自动事实（口述/画面 OCR），保留人工修正行与其它片段事实。
                    val kept = facts.filter { it.sourceType == FactSourceTypes.MANUAL || it.sourceClipId != clipId }
                    droppedFactIds = facts.filter { row -> kept.none { it.id == row.id } }.map { it.id }
                    if (kept.size != facts.size) {
                        dao.clearFactChecks(projectId)
                        if (kept.isNotEmpty()) dao.insertFactChecks(kept)
                    }
                    val project = dao.getProject(projectId)
                    val now = System.currentTimeMillis()
                    if (project != null) {
                        // 跨片段账本联动：仅保留仍成立的裁决；与被删片段的旧裁决自动失效。
                        val ledger = FactLedgerEngine.retainAdjudicationsFor(project.factLedgerJson, kept, remainingClips)
                        dao.updateProject(project.copy(factLedgerJson = ledger, updatedAt = now))
                    }
                }
            }
            cleanupProjectId?.let { pid ->
                editFenceStore.clearClip(pid, clipId)
                pendingSuggestionStore.removeForClip(pid, clipId)
                pendingReshootStore.removeForCandidateClip(pid, clipId)
                factManualGuardStore.removeIds(pid, droppedFactIds)
                // 任务卡 02：按来源清理已不存在素材的目标关联 / 用途确认 / 已移除候选（共享同一源文件的副本不受影响）。
                pruneShotGoalStateAfterDelete(pid, remainingClipsForGoals)
                // 任务卡 04：被删的是补充画面引用或原话来源时，对应原话↔候选关联失效；只删关联记录，不动共享源文件。
                quoteAssociationStore.removeForClip(pid, clipId)
                // 任务卡 07：被删片段作为主片或补充画面被引用时，对应换画面关联一并清理；只删关联记录，不动任何源文件。
                pictureReplacementStore.removeForClip(pid, clipId)
            }
        }
        // 任务卡 05：该源文件已没有任何片段引用时，清理其稳定区间轻量元数据（只删元数据，不动源文件）。
        val deletedPath = deletedFilePath
        if (!deletedPath.isNullOrBlank()) {
            val stillReferenced = runCatching { dao.getAllClipsOnce().any { it.filePath == deletedPath } }.getOrDefault(true)
            if (!stillReferenced) {
                runCatching { stableRangeStore.remove(deletedPath) }
            }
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
     * 保存跨片段事实一致性账本的用户裁决 JSON（[com.cuelens.app.factledger.FactLedgerCodec] 编解码）；
     * 传空串即清空全部跨片段裁决。只写项目级账本字段，不改写任何事实核对行。
     */
    suspend fun updateProjectFactLedger(projectId: Long, factLedgerJson: String) {
        val project = dao.getProject(projectId) ?: return
        dao.updateProject(project.copy(factLedgerJson = factLedgerJson, updatedAt = System.currentTimeMillis()))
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
        applyNarrativePlanImpl(projectId, beats, facts, engineLabel)
    }

    /**
     * 写回单条事实。冲突项只能通过显式裁决（采用口述 / 采用画面 / 标为无法判断）变更，
     * 待裁决冲突不得被直接勾选为已核对；无法判断始终保持未核对。
     */
    suspend fun updateFactCheck(fact: FactCheckEntity) {
        CueDatabase.getInstance(appContext).withTransaction {
            val existing = dao.getFactCheck(fact.id) ?: return@withTransaction
            val guarded = FactConflictEngine.guardUpdate(
                existing = existing.toFactRecord(),
                incoming = fact.toFactRecord()
            )
            val existingState = FactConflictState.fromNameSafe(existing.conflictState)
            val incomingState = FactConflictState.fromNameSafe(fact.conflictState)
            val textEdited = guarded.valueText.trim() != existing.valueText.trim()
            val isAdjudicationCall = existingState.isConflict && incomingState.isAdjudicated
            val markManual = textEdited && !isAdjudicationCall && existing.sourceType != FactSourceTypes.MANUAL
            var safe = fact.copy(
                valueText = guarded.valueText,
                verified = guarded.verified,
                conflictState = guarded.conflictState.name,
                conflictVoiceValue = guarded.conflictVoiceValue,
                conflictVisualValue = guarded.conflictVisualValue,
                conflictVisualClipId = guarded.conflictVisualClipId,
                conflictReason = guarded.conflictReason
            )
            if (markManual) {
                // 任务卡 01：用户改写事实文本 → 标记为人工修正并记录原始草稿守卫，后续自动抽取保留手改文本、不复活旧草稿。
                ManualFactGuard.fromExisting(existing)?.let { factManualGuardStore.save(it) }
                safe = safe.copy(
                    sourceType = FactSourceTypes.MANUAL,
                    conflictState = FactConflictState.NONE.name,
                    conflictVoiceValue = "",
                    conflictVisualValue = "",
                    conflictVisualClipId = null,
                    conflictReason = ""
                )
            }
            dao.updateFactCheck(safe)
            val project = dao.getProject(safe.projectId)
            if (project != null) {
                val rows = dao.getFactChecks(safe.projectId)
                val clips = dao.getClipsForProject(safe.projectId)
                // 跨片段账本联动：事实原文 / 来源变化后，只保留仍能对上现行冲突的裁决。
                val ledger = FactLedgerEngine.retainAdjudicationsFor(project.factLedgerJson, rows, clips)
                dao.updateProject(project.copy(factLedgerJson = ledger, updatedAt = System.currentTimeMillis()))
            }
        }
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
        // 任务卡 02：槽位重建后按「原顺序 + 目标类型」把用户已确认的目标关联迁移到新槽位 id。
        remapShotGoalStateAfterSlotReplace(projectId, existing, dao.getSlots(projectId))
        touchProject(projectId)
    }

    fun loadVlmConfig() : VlmConfig =
        loadVlmConfigImpl()

    fun saveVlmConfig(config: VlmConfig) {
        saveVlmConfigImpl(config)
    }

    /** 当前保存的 API Key 是否已通过 Android Keystore AES-256-GCM 加密。 */
    fun isApiKeyEncrypted() : Boolean =
        isApiKeyEncryptedImpl()
    internal suspend fun touchProject(projectId: Long) {
        val project = dao.getProject(projectId) ?: return
        dao.updateProject(project.copy(updatedAt = System.currentTimeMillis()))
    }

    internal fun findBestMatchingSlot(
        slots: List<ShotSlotEntity>,
        shotType: ShotType
    ): ShotSlotEntity? {
        return slots.firstOrNull { !it.isCompleted && it.shotType == shotType.name }
            ?: slots.firstOrNull { !it.isCompleted }
    }

}

internal fun FactCheckDraft.toFactInput(): FactInput = FactInput(
    category = category,
    value = extractedValue,
    sourceType = sourceType,
    sourceClipId = sourceClipId,
    label = label
)

internal fun FactCheckEntity.toFactRecord(): FactRecord = FactRecord(
    valueText = valueText,
    verified = verified,
    conflictState = FactConflictState.fromNameSafe(conflictState),
    conflictVoiceValue = conflictVoiceValue,
    conflictVisualValue = conflictVisualValue,
    conflictVisualClipId = conflictVisualClipId,
    conflictReason = conflictReason
)
