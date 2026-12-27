package com.cuelens.app.ui

import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Environment
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.cuelens.app.agent.VideoEditAgent
import com.cuelens.app.audio.AdaptiveBgmSynth
import com.cuelens.app.audio.AmbienceBedSynth
import com.cuelens.app.audio.AmbienceBedType
import com.cuelens.app.audio.AudioBeatDetector
import com.cuelens.app.audio.AudioSpeechAnalyzer
import com.cuelens.app.autotag.VoiceAutoTagEngine
import com.cuelens.app.besttake.BestTakeEngine
import com.cuelens.app.shotlist.SharedShotListPlan
import com.cuelens.app.besttake.BestTakeReport
import com.cuelens.app.branding.ExportBrandingConfig
import com.cuelens.app.bundle.ProjectBundleManager
import com.cuelens.app.history.HistorySummaryItem
import com.cuelens.app.history.TimelineHistoryStack
import com.cuelens.app.jumpcut.JumpCutConfig
import com.cuelens.app.jumpcut.JumpCutEngine
import com.cuelens.app.jumpcut.JumpCutProjectSummary
import com.cuelens.app.preset.RecipePreset
import com.cuelens.app.preset.RecipePresetCodec
import com.cuelens.app.reframe.ReframeFocusSample
import com.cuelens.app.reframe.ReframeMode
import com.cuelens.app.reframe.SmartReframeEngine
import com.cuelens.app.stats.ShootingStatsEngine
import com.cuelens.app.stats.ShootingStatsReport
import com.cuelens.app.storydoc.AdaptiveBgmMood
import com.cuelens.app.storydoc.StoryDocEngine
import com.cuelens.app.storydoc.StoryDocPlan
import com.cuelens.app.audio.EdgeAsrModelManager
import com.cuelens.app.audio.EdgeOfflineAsrEngine
import com.cuelens.app.audio.VideoAudioExtractor
import com.cuelens.app.audio.VoiceCueManager
import com.cuelens.app.audio.WordTranscriptEngine
import com.cuelens.app.cloud.CreativeScriptGenerator
import com.cuelens.app.cloud.DemoProjectInstaller
import com.cuelens.app.cloud.GalleryMediaPublisher
import com.cuelens.app.cloud.LiveDirectorVlmClient
import com.cuelens.app.cloud.LocalTimelineExporter
import com.cuelens.app.cloud.NarrativePlannerClient
import com.cuelens.app.edge.narrative.EdgeNarrativeAndroid
import com.cuelens.app.edge.narrative.EdgeNarrativeDraft
import com.cuelens.app.cloud.OtioProjectExporter
import com.cuelens.app.cloud.PhotoMotionClipRenderer
import com.cuelens.app.cloud.RouteInterstitialRenderer
import com.cuelens.app.travelogue.TravelogueEngineInfo
import com.cuelens.app.travelogue.TraveloguePlan
import com.cuelens.app.travelogue.TraveloguePlanner
import com.cuelens.app.travelogue.TravelogueTheme
import com.cuelens.app.perspective.ContributorSummary
import com.cuelens.app.perspective.PerspectiveEngineInfo
import com.cuelens.app.perspective.PerspectivePlanner
import com.cuelens.app.cloud.PublishPackGenerator
import com.cuelens.app.cloud.SubtitleExporter
import com.cuelens.app.cloud.TelemetryCsvExporter
import com.cuelens.app.cloud.ChapterTitleClient
import com.cuelens.app.cloud.StanceVersionCloudClient
import com.cuelens.app.compare.VersionCompareLogic
import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.CueRepository
import com.cuelens.app.data.FeedbackPanelPreferences
import com.cuelens.app.data.FeedbackPanelFileExporter
import com.cuelens.app.data.AiTransparencyFileExporter
import com.cuelens.app.data.CreationReceiptFileExporter
import com.cuelens.app.data.ExportReceiptStore
import com.cuelens.app.data.FeedbackPreferences
import com.cuelens.app.data.StyleDnaPreferences
import com.cuelens.app.styledna.StyleDnaEngineInfo
import com.cuelens.app.styledna.StyleDnaObservation
import com.cuelens.app.styledna.StyleDnaOverrides
import com.cuelens.app.styledna.StyleDnaProfile
import com.cuelens.app.data.FactCheckEntity
import com.cuelens.app.data.LocalDataCategory
import com.cuelens.app.data.LocalDataInventory
import com.cuelens.app.data.LocalDataWipeResult
import com.cuelens.app.data.LocalDataWiper
import com.cuelens.app.storage.RecycleBinManager
import com.cuelens.app.storage.RecycledClipItem
import com.cuelens.app.storage.StorageHealthEngine
import com.cuelens.app.storage.StorageHealthReport
import com.cuelens.app.data.MotionOverlayEntity
import com.cuelens.app.data.ProjectEntity
import com.cuelens.app.data.SfxEventEntity
import com.cuelens.app.data.ShotSlotEntity
import com.cuelens.app.data.SubtitleCueEntity
import com.cuelens.app.data.TelemetryRecordEntity
import com.cuelens.app.data.TimelineVersionEntity
import com.cuelens.app.edge.EdgeFacePrivacyEngine
import com.cuelens.app.edge.EdgeSensitiveRegionEngine
import com.cuelens.app.edge.EdgeVisualSemanticEngine
import com.cuelens.app.edge.semantic.MobileClipKeyframeExtractor
import com.cuelens.app.edge.semantic.SemanticAlbumServices
import com.cuelens.app.edge.vision.EdgeVisionAndroidLoader
import com.cuelens.app.edge.ChapterCodec
import com.cuelens.app.edge.ChapterDecodeResult
import com.cuelens.app.edge.ChapterEditor
import com.cuelens.app.edge.ChapterPlannerEngine
import com.cuelens.app.edge.ManualRedactionCodec
import com.cuelens.app.edge.PostShootGapReportBuilder
import com.cuelens.app.edge.ShotGapEngine
import com.cuelens.app.edge.StoryArcEngine
import com.cuelens.app.export.BatchExportLogic
import com.cuelens.app.export.BatchExportLogic.BatchExportState
import com.cuelens.app.export.BatchExportLogic.BatchPhase
import com.cuelens.app.fact.FactConflictEngine
import com.cuelens.app.fact.FactConflictState
import com.cuelens.app.fact.FactRecord
import com.cuelens.app.fact.FactVerdict
import com.cuelens.app.feedback.AnonymousContextBuilder
import com.cuelens.app.feedback.ComparisonRecord
import com.cuelens.app.feedback.FeedbackInvitePolicy
import com.cuelens.app.feedback.FeedbackPanelSnapshot
import com.cuelens.app.feedback.FeedbackPanelStore
import com.cuelens.app.feedback.TrialFeedbackInput
import com.cuelens.app.highlight.SoundEventType
import com.cuelens.app.highlight.SoundHighlightAnalyzer
import com.cuelens.app.highlight.SoundHighlightCodec
import com.cuelens.app.highlight.SoundHighlightEvent
import com.cuelens.app.highlight.TimelineSoundHighlight
import com.cuelens.app.highlight.formatEventTime
import com.cuelens.app.multicam.MulticamAlignEstimate
import com.cuelens.app.multicam.MulticamAlignerConfig
import com.cuelens.app.multicam.MulticamAlignmentStatus
import com.cuelens.app.multicam.MulticamAudioAligner
import com.cuelens.app.multicam.MulticamAudioExtractor
import com.cuelens.app.multicam.MulticamAutoInput
import com.cuelens.app.multicam.MulticamCameraPreference
import com.cuelens.app.multicam.MulticamCodec
import com.cuelens.app.multicam.MulticamCutPlanner
import com.cuelens.app.multicam.MulticamEngineInfo
import com.cuelens.app.multicam.MulticamProjectState
import com.cuelens.app.multicam.MulticamSuggestionResult
import com.cuelens.app.multicam.buildCameraLabels
import com.cuelens.app.multicam.formatOffsetSeconds
import com.cuelens.app.multicam.formatTimelineTime
import com.cuelens.app.privacy.CloudDataFlowCatalog
import com.cuelens.app.privacy.PrivacyDataFlowBuilder
import com.cuelens.app.privacy.SensitiveRedactionRules
import com.cuelens.app.receipt.CreationReceipt
import com.cuelens.app.receipt.CreationReceiptBuilder
import com.cuelens.app.receipt.LinkedExportInfo
import com.cuelens.app.transparency.AiTransparencyBuilder
import com.cuelens.app.transparency.AiTransparencyReport
import com.cuelens.app.model.AgentChatMessage
import com.cuelens.app.model.AgentToolStep
import com.cuelens.app.model.AudiencePreset
import com.cuelens.app.model.BgmTrack
import com.cuelens.app.model.ChapterClipInput
import com.cuelens.app.model.ChapterPlan
import com.cuelens.app.model.ClipEditSnapshot
import com.cuelens.app.model.ClipTranscript
import com.cuelens.app.model.ClipTransition
import com.cuelens.app.model.ColorLutPreset
import com.cuelens.app.model.CoverCandidate
import com.cuelens.app.model.CreativeFrameStyle
import com.cuelens.app.model.DirectorCutDiff
import com.cuelens.app.model.DirectorNote
import com.cuelens.app.model.ExportAspectRatio
import com.cuelens.app.model.ExportStatus
import com.cuelens.app.model.FactCategory
import com.cuelens.app.model.FrameMetrics
import com.cuelens.app.model.GapRadarState
import com.cuelens.app.model.KenBurnsMode
import com.cuelens.app.model.LanRelayState
import com.cuelens.app.model.LiveDirectorHint
import com.cuelens.app.model.ManualRedactionRegion
import com.cuelens.app.model.MemoryCluster
import com.cuelens.app.model.MotionType
import com.cuelens.app.model.NarrativeStyle
import com.cuelens.app.model.PostShootGapReport
import com.cuelens.app.model.PublishCopyPack
import com.cuelens.app.model.QualityLabel
import com.cuelens.app.model.PublishPlatform
import com.cuelens.app.model.RedactionSource
import com.cuelens.app.model.SceneTemplate
import com.cuelens.app.model.SensitiveCategory
import com.cuelens.app.model.SfxType
import com.cuelens.app.model.SharingScope
import com.cuelens.app.model.ShotType
import com.cuelens.app.model.StoryArcClipInput
import com.cuelens.app.model.StoryArcFactInput
import com.cuelens.app.model.StoryArcInput
import com.cuelens.app.model.StoryArcReport
import com.cuelens.app.model.StoryArcSlotInput
import com.cuelens.app.model.StoryChapter
import com.cuelens.app.model.SubtitleStylePreset
import com.cuelens.app.model.TimeCapsuleDraftEdit
import com.cuelens.app.model.TimeCapsuleLaunchAction
import com.cuelens.app.model.TimelineDiagnosticIssue
import com.cuelens.app.model.VlmConfig
import com.cuelens.app.model.WordToken
import com.cuelens.app.stance.StanceExtractor
import com.cuelens.app.stance.StanceInputMapper
import com.cuelens.app.stance.StanceReport
import com.cuelens.app.stance.StanceVersionPlan
import com.cuelens.app.stance.StanceVersionPlanner
import com.cuelens.app.stance.StanceVersionRole
import com.cuelens.app.stance.VersionBasisSource
import com.cuelens.app.data.meaningDecisions
import com.cuelens.app.data.meaningSources
import com.cuelens.app.data.pictureReplacements
import com.cuelens.app.data.applyKeepShortVersionImpl
import com.cuelens.app.meaning.MeaningFactInput
import com.cuelens.app.quote.KeepShortCandidatePlan
import com.cuelens.app.quote.KeepShortDraftKind
import com.cuelens.app.quote.KeepShortPlannerInput
import com.cuelens.app.quote.KeepShortRecheckInput
import com.cuelens.app.quote.KeepShortTarget
import com.cuelens.app.quote.QuoteKeepShortPlanner
import com.cuelens.app.quote.QuoteKeepShortUiState
import com.cuelens.app.quote.QuotePictureEngine
import com.cuelens.app.sync.LanRelayController
import com.cuelens.app.sync.LanRelayTransport
import com.cuelens.app.sync.RelayClipMetadata
import com.cuelens.app.ui.components.PrivacyAccessType
import com.cuelens.app.ui.components.PrivacyConsentStore
import com.cuelens.app.ui.components.buildTimelineSegmentWindows
import com.cuelens.app.widget.CueLensWidgetUpdater
import com.cuelens.app.widget.WidgetSnapshotFactory
import com.cuelens.app.widget.WidgetSnapshotInput
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import kotlin.math.hypot


internal fun MainViewModel.chapterInputsFrom(clips: List<ClipEntity>, slots: List<ShotSlotEntity>, cues: List<SubtitleCueEntity>, facts: List<FactCheckEntity>) : List<ChapterClipInput> {
        if (clips.isEmpty()) return emptyList()
        val windows = buildTimelineSegmentWindows(clips)
        val slotsById = slots.associateBy { it.id }
        val cuesByClip = cues.groupBy { it.clipId }
        val factsByClip = facts.filter { it.verified && it.sourceClipId != null }.groupBy { it.sourceClipId!! }
        return windows.mapIndexed { idx, w ->
            val clip = w.clip
            val cueText = cuesByClip[clip.id].orEmpty().sortedBy { it.startMs }
                .joinToString("，") { it.textZh.ifBlank { it.textEn } }
                .take(60)
            ChapterClipInput(
                clipId = clip.id,
                orderIndex = idx,
                shotType = ShotType.fromNameSafe(clip.userShotType ?: clip.shotType),
                slotTitle = clip.slotId?.let { slotsById[it]?.title }.orEmpty(),
                startMs = w.globalStartMs,
                endMs = w.globalEndMs,
                voiceNote = clip.voiceNote.trim(),
                subtitleText = cueText.ifBlank { clip.subtitleDraft.trim() },
                verifiedFactValues = factsByClip[clip.id].orEmpty().map { it.valueText.trim() }.filter { it.isNotEmpty() },
                entersWithTransition = ClipTransition.fromNameSafe(clip.transitionType) != ClipTransition.NONE
            )
        }
    }


internal suspend fun MainViewModel.persistChapters(chapters: List<StoryChapter>, engineLabel: String, isCloudRefined: Boolean) {
        val projectId = _activeProjectId.value ?: return
        repository.updateProjectChapters(projectId, ChapterCodec.encode(chapters, engineLabel, isCloudRefined))
    }


internal fun MainViewModel.generateChaptersImpl() {
        val project = activeProject.value ?: return
        val inputs = chapterInputsFrom(
            activeClips.value.filter { it.includeInEdit }.sortedBy { it.timelineOrder },
            activeSlots.value, activeSubtitleCues.value, activeFactChecks.value
        )
        if (inputs.isEmpty()) {
            _chapterMessage.value = "当前时间线没有启用的片段，无法切分章节"
            return
        }
        if (_isGeneratingChapters.value) return
        _isGeneratingChapters.value = true
        val style = NarrativeStyle.fromNameSafe(project.narrativeStyle)
        viewModelScope.launch {
            val plan = withContext(Dispatchers.Default) { ChapterPlannerEngine.plan(inputs, style, project.isDemoData) }
            persistChapters(plan.chapters, plan.engineLabel, plan.isCloudRefined)
            _chapterMessage.value = plan.summaryNote
            _isGeneratingChapters.value = false
        }
    }


internal fun MainViewModel.refineChapterTitlesWithCloudImpl() {
        val project = activeProject.value ?: return
        val config = _vlmConfig.value
        if (!config.hasValidKey) {
            _chapterMessage.value = "未配置云端 Key：小标题保持端侧规则生成，未上传任何数据（可在设置页配置 Key 后再试）"
            return
        }
        if (_isGeneratingChapters.value) return
        val current = activeChapters.value.chapters
        if (current.isEmpty()) {
            _chapterMessage.value = "请先点击「生成章节」，再进行云端标题优化"
            return
        }
        val inputs = chapterInputsFrom(
            activeClips.value.filter { it.includeInEdit }.sortedBy { it.timelineOrder },
            activeSlots.value, activeSubtitleCues.value, activeFactChecks.value
        )
        val projectId = project.id
        val engineLabel = activeChapters.value.engineLabel
        _isGeneratingChapters.value = true
        viewModelScope.launch {
            val startedAt = System.currentTimeMillis()
            val result = withContext(Dispatchers.IO) { ChapterTitleClient.requestRefinedTitles(current, inputs, config) }
            if (result != null) {
                val plan = ChapterTitleClient.applyCloudTitles(
                    ChapterPlan(current, engineLabel.ifBlank { ChapterPlannerEngine.ENGINE_LABEL }, false, ""),
                    result.titles, result.model
                )
                persistChapters(plan.chapters, plan.engineLabel, plan.isCloudRefined)
                _chapterMessage.value = plan.summaryNote
                repository.recordTelemetry(
                    projectId = projectId,
                    taskType = CloudDataFlowCatalog.TASK_CHAPTER_TITLE_CLOUD,
                    engineLabel = "云端章节标题优化 (${result.model})",
                    rawVideoBytes = 0L,
                    cloudPayloadBytes = result.payloadBytes,
                    edgeLatencyMs = 0L,
                    cloudLatencyMs = System.currentTimeMillis() - startedAt,
                    toolStepsCount = current.size,
                    note = "仅上传章节标题与口述 / 字幕文本"
                )
            } else {
                repository.recordTelemetry(
                    projectId = projectId,
                    taskType = CloudDataFlowCatalog.TASK_CHAPTER_TITLE_CLOUD,
                    engineLabel = "云端章节标题优化失败·回退端侧",
                    rawVideoBytes = 0L,
                    cloudPayloadBytes = 0L,
                    edgeLatencyMs = 0L,
                    cloudLatencyMs = System.currentTimeMillis() - startedAt,
                    toolStepsCount = 0,
                    note = "请求失败或返回格式不符，已回退端侧规则标题"
                )
                _chapterMessage.value = "云端标题优化失败（网络异常或返回格式不符），已回退端侧规则标题；章节边界未改动"
            }
            _isGeneratingChapters.value = false
        }
    }


internal fun MainViewModel.renameChapterImpl(chapterId: String, title: String) {
        val current = activeChapters.value
        val next = ChapterEditor.rename(current.chapters, chapterId, title)
        if (next == current.chapters) return
        viewModelScope.launch {
            persistChapters(next, current.engineLabel, current.isCloudRefined)
            _chapterMessage.value = "已重命名章节（来源标注已改为「手动编辑」）"
        }
    }


internal fun MainViewModel.mergeChapterImpl(chapterId: String, withNext: Boolean) {
        val current = activeChapters.value
        val next = ChapterEditor.merge(current.chapters, chapterId, withNext)
        if (next == current.chapters) return
        viewModelScope.launch {
            persistChapters(next, current.engineLabel, current.isCloudRefined)
            _chapterMessage.value = "已合并章节，当前共 ${next.size} 章"
        }
    }


internal fun MainViewModel.splitChapterImpl(chapterId: String, atMs: Long) {
        val current = activeChapters.value
        val next = ChapterEditor.split(current.chapters, chapterId, atMs)
        if (next == current.chapters) {
            _chapterMessage.value = "拆分点距离章节两端太近（需各保留至少 ${ChapterEditor.MIN_CHAPTER_MS}ms），未拆分"
            return
        }
        viewModelScope.launch {
            persistChapters(next, current.engineLabel, current.isCloudRefined)
            _chapterMessage.value = "已拆分章节，当前共 ${next.size} 章"
        }
    }


internal fun MainViewModel.adjustChapterBoundaryImpl(chapterId: String, startMs: Long, endMs: Long) {
        val current = activeChapters.value
        val totalMs = windowsTotalMs(activeClips.value.filter { it.includeInEdit }.sortedBy { it.timelineOrder })
        val next = ChapterEditor.adjustBoundary(current.chapters, chapterId, startMs, endMs, totalMs)
        if (next == current.chapters) return
        viewModelScope.launch {
            val inputs = chapterInputsFrom(
                activeClips.value.filter { it.includeInEdit }.sortedBy { it.timelineOrder },
                activeSlots.value, activeSubtitleCues.value, activeFactChecks.value
            )
            persistChapters(ChapterEditor.reassignClips(next, inputs), current.engineLabel, current.isCloudRefined)
            _chapterMessage.value = "已调整章节边界（相邻章节同步衔接）"
        }
    }


internal fun MainViewModel.clearChaptersImpl() {
        viewModelScope.launch {
            persistChapters(emptyList(), "", false)
            _chapterMessage.value = "已清除章节（不影响成片画面）"
        }
    }


internal fun MainViewModel.exportChapterTimestampsImpl() {
        val project = activeProject.value ?: return
        val state = activeChapters.value
        if (state.chapters.isEmpty()) {
            _chapterMessage.value = "尚未生成章节，无法导出章节时间戳"
            return
        }
        val text = ChapterCodec.buildTimestampText(project.title, state.chapters, state.engineLabel, project.isDemoData)
        viewModelScope.launch(Dispatchers.IO) {
            val outDir = File(getApplication<Application>().getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS), "CueLens")
            if (!outDir.exists()) outDir.mkdirs()
            val safeName = project.title.replace(Regex("[^a-zA-Z0-9_\\-\\u4e00-\\u9fa5]"), "_").take(20).ifBlank { "cuelens" }
            val file = File(outDir, "cuelens_chapters_${safeName}_${System.currentTimeMillis()}.txt")
            file.writeText(text, Charsets.UTF_8)
            _chapterExportPath.value = file.absolutePath
        }
    }


internal fun MainViewModel.saveCurrentAsVersionImpl(name: String, preset: AudiencePreset) {
        val projectId = _activeProjectId.value ?: return
        viewModelScope.launch {
            repository.saveTimelineVersion(projectId, name.ifBlank { preset.displayName }, preset)
            _planSummaryNote.value = "已保存时间线版本「${name.ifBlank { preset.displayName }}」"
        }
    }


internal fun MainViewModel.switchTimelineVersionImpl(version: TimelineVersionEntity) {
        val projectId = _activeProjectId.value ?: return
        val clips = activeClips.value
        val project = activeProject.value
        val beforeSnapshots = clips.map { c ->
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
        // 记录切换前的完整状态（片段快照 + 项目级叙事风格 / BGM / LUT / 画幅 / 版本名），供对比视图「一键回滚」
        if (project != null) {
            lastVersionSwitchCheckpoint = VersionCompareLogic.VersionSwitchCheckpoint(
                snapshots = beforeSnapshots,
                narrativeStyle = project.narrativeStyle,
                bgmTrack = project.bgmTrack,
                colorLut = project.colorLut,
                aspectRatio = project.aspectRatio,
                activeVersionName = project.activeVersionName
            )
            _canRollbackVersionSwitch.value = true
        }
        viewModelScope.launch {
            pushUndoSnapshots(beforeSnapshots, "切换时间线版本")
            repository.applyTimelineVersion(projectId, version)
            recordStyleDnaObservation(
                source = "VERSION_SWITCH",
                project = project,
                clips = clips,
                lutOverride = version.colorLut,
                styleOverride = version.narrativeStyle,
                stanceRoleName = version.stanceRole
            )
            _previewRevision.value = _previewRevision.value + 1
            _planSummaryNote.value = "已切换至版本「${version.name}」，可实时对比预览成品"
        }
    }


internal fun MainViewModel.rollbackLastVersionSwitchImpl() {
        val projectId = _activeProjectId.value ?: return
        val checkpoint = lastVersionSwitchCheckpoint ?: return
        lastVersionSwitchCheckpoint = null
        _canRollbackVersionSwitch.value = false
        viewModelScope.launch {
            repository.rollbackTimelineVersion(
                projectId = projectId,
                snapshots = checkpoint.snapshots,
                narrativeStyle = checkpoint.narrativeStyle,
                bgmTrack = checkpoint.bgmTrack,
                colorLut = checkpoint.colorLut,
                aspectRatio = checkpoint.aspectRatio,
                activeVersionName = checkpoint.activeVersionName
            )
            _previewRevision.value = _previewRevision.value + 1
            _planSummaryNote.value = "已回滚到切换版本前的时间线状态"
        }
    }


internal fun MainViewModel.generateAudienceVersionImpl(preset: AudiencePreset) {
        val project = activeProject.value ?: return
        val clips = activeClips.value
        if (clips.isEmpty()) {
            _planSummaryNote.value = "请先录制或导入至少一段素材"
            return
        }
        val beforeSnapshots = clips.map { c ->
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
        viewModelScope.launch {
            _isPlanning.value = true
            if (repository.getTimelineVersions(project.id).isEmpty()) {
                repository.saveTimelineVersion(project.id, "原主时间线", AudiencePreset.PUBLIC_GUIDE)
            }
            repository.updateProjectStyle(project.id, preset.style)
            repository.updateProjectTargetDuration(project.id, preset.targetSec)
            val refreshedProject = repository.getProject(project.id) ?: project
            val report = VideoEditAgent.runOneSentenceEdit(
                context = getApplication(),
                repository = repository,
                project = refreshedProject,
                clips = clips,
                userInstruction = preset.promptHint,
                config = _vlmConfig.value
            )
            repository.saveTimelineVersion(project.id, preset.displayName, preset)
            pushUndoSnapshots(beforeSnapshots, "AI 剪辑师编排")
            _agentToolSteps.value = report.toolSteps
            _lastCutDiff.value = report.diff
            _planSummaryNote.value = "已派生「${preset.displayName}」· ${report.summaryNote}"
            _previewRevision.value = _previewRevision.value + 1
            _isPlanning.value = false
        }
    }


internal fun MainViewModel.deriveStanceVersionsImpl() {
        val project = activeProject.value ?: return
        if (_isPlanning.value || _isDerivingStanceVersions.value) return
        if (_optimizingVersionId.value != null) {
            _stanceVersionMessage.value = "云端优化进行中，请稍候再衍生版本"
            return
        }
        val clips = activeClips.value
        if (clips.isEmpty()) {
            _stanceVersionMessage.value = "请先录制或导入至少一段素材，再自动衍生 3 个叙事版本"
            return
        }
        val facts = activeFactChecks.value
        val cues = activeSubtitleCues.value
        val beforeSnapshots = snapshotClipsForVersion(clips)
        val projectId = project.id
        _isDerivingStanceVersions.value = true
        viewModelScope.launch {
            try {
                val planSet = withContext(Dispatchers.Default) {
                    StanceVersionPlanner.plan(
                        StanceInputMapper.toPlannerInput(project.title, clips, facts, cues, seed = 0)
                    )
                }
                if (planSet.plans.isEmpty()) {
                    _stanceVersionMessage.value = "当前时间线没有可用片段，无法衍生版本"
                    return@launch
                }
                recordVersionCheckpoint(beforeSnapshots, project)
                withContext(Dispatchers.IO) {
                    if (repository.getTimelineVersions(projectId).isEmpty()) {
                        repository.saveTimelineVersion(projectId, "原主时间线", AudiencePreset.PUBLIC_GUIDE)
                    }
                    planSet.applyOrder().forEach { plan -> repository.replaceStanceVersion(projectId, plan) }
                }
                pushUndoSnapshots(beforeSnapshots)
                stanceDeriveSeed = 0
                recordStyleDnaObservation(
                    source = "STANCE_DERIVE",
                    project = project,
                    clips = clips,
                    stanceRoleName = planSet.recommendedPlan?.role?.name.orEmpty()
                )
                _previewRevision.value = _previewRevision.value + 1
                val names = planSet.plans.joinToString(" / ") { it.versionName }
                _planSummaryNote.value = planSet.summaryNote()
                _stanceVersionMessage.value = "已保存 ${planSet.plans.size} 个版本草稿：$names；" +
                    "推荐「${planSet.recommendedPlan?.versionName ?: "—"}」（${planSet.recommendedReason}）。可切换版本、A/B 对比或重新生成。"
            } catch (e: Exception) {
                _stanceVersionMessage.value = "衍生版本失败：${e.message ?: "请重试"}"
            } finally {
                _isDerivingStanceVersions.value = false
            }
        }
    }


internal fun MainViewModel.regenerateStanceVersionsImpl(role: StanceVersionRole?) {
        val project = activeProject.value ?: return
        if (_isPlanning.value || _isDerivingStanceVersions.value) return
        if (_optimizingVersionId.value != null) {
            _stanceVersionMessage.value = "云端优化进行中，请稍候再重新生成版本"
            return
        }
        val clips = activeClips.value
        if (clips.isEmpty()) {
            _stanceVersionMessage.value = "请先录制或导入至少一段素材，再重新生成版本"
            return
        }
        val facts = activeFactChecks.value
        val cues = activeSubtitleCues.value
        val beforeSnapshots = snapshotClipsForVersion(clips)
        val projectId = project.id
        val seed = stanceDeriveSeed + 1
        _isDerivingStanceVersions.value = true
        viewModelScope.launch {
            try {
                val planSet = withContext(Dispatchers.Default) {
                    StanceVersionPlanner.plan(
                        StanceInputMapper.toPlannerInput(project.title, clips, facts, cues, seed = seed)
                    )
                }
                val targets: List<StanceVersionPlan> = if (role == null) {
                    planSet.applyOrder()
                } else {
                    listOfNotNull(planSet.planOf(role))
                }
                if (targets.isEmpty()) {
                    _stanceVersionMessage.value = "当前时间线没有可用片段，无法重新生成版本"
                    return@launch
                }
                recordVersionCheckpoint(beforeSnapshots, project)
                withContext(Dispatchers.IO) {
                    if (role == null && repository.getTimelineVersions(projectId).isEmpty()) {
                        repository.saveTimelineVersion(projectId, "原主时间线", AudiencePreset.PUBLIC_GUIDE)
                    }
                    targets.forEach { plan -> repository.replaceStanceVersion(projectId, plan) }
                }
                pushUndoSnapshots(beforeSnapshots)
                stanceDeriveSeed = seed
                _previewRevision.value = _previewRevision.value + 1
                if (role == null) {
                    val names = planSet.plans.joinToString(" / ") { it.versionName }
                    _planSummaryNote.value = planSet.summaryNote()
                    _stanceVersionMessage.value = "已重新生成 3 个版本（第 ${seed + 1} 次生成）：$names；" +
                        "默认应用「${planSet.recommendedPlan?.versionName ?: "—"}」，旧草稿已按角色替换"
                } else {
                    val plan = targets.first()
                    _planSummaryNote.value = "已重新生成「${plan.versionName}」并应用为当前时间线（第 ${seed + 1} 次生成）"
                    _stanceVersionMessage.value = "已重新生成「${plan.versionName}」并应用（第 ${seed + 1} 次生成）：按生成序号轮换开场钩子 / 转场，依据摘要已同步更新"
                }
            } catch (e: Exception) {
                _stanceVersionMessage.value = "重新生成版本失败：${e.message ?: "请重试"}"
            } finally {
                _isDerivingStanceVersions.value = false
            }
        }
    }


internal fun MainViewModel.optimizeVersionBasisWithCloudImpl(version: TimelineVersionEntity) {
        val project = activeProject.value ?: return
        if (version.basisSummary.isBlank() || version.stanceRole.isBlank()) {
            _stanceVersionMessage.value = "该版本没有口述立场依据摘要：请先用「一键衍生 3 个版本」生成版本草稿，再做云端优化"
            return
        }
        if (_optimizingVersionId.value != null) {
            _stanceVersionMessage.value = "已有版本正在云端优化，请稍候"
            return
        }
        val config = _vlmConfig.value
        if (!config.hasValidKey) {
            _stanceVersionMessage.value = "未配置云端 Key：版本角度与依据保持端侧规则生成（离线），未上传任何数据；可在设置页配置 Key 后再试"
            return
        }
        val role = StanceVersionRole.fromNameSafe(version.stanceRole)
        val localBaseline = version.localBasisSummary.ifBlank { version.basisSummary }
        val projectId = project.id
        _optimizingVersionId.value = version.id
        _stanceVersionMessage.value = "正在云端优化「${version.name}」的角度与依据文案（仅上传文本）…"
        viewModelScope.launch {
            val startedAt = System.currentTimeMillis()
            val result = withContext(Dispatchers.IO) {
                StanceVersionCloudClient.requestOptimizedCopy(
                    projectTitle = project.title,
                    versionName = version.name,
                    roleLabel = role?.displayName ?: "口述立场版本",
                    localBasisText = localBaseline,
                    config = config
                )
            }
            if (result != null) {
                val stored = StanceVersionCloudClient.toStoredCloudSummary(result)
                val source = VersionBasisSource.cloud(result.model)
                val saved = withContext(Dispatchers.IO) {
                    val updated = repository.updateTimelineVersionBasis(version.id, stored, source, localBaseline)
                    repository.recordTelemetry(
                        projectId = projectId,
                        taskType = CloudDataFlowCatalog.TASK_STANCE_VERSION_CLOUD,
                        engineLabel = "多版本依据云端优化 (${result.model})",
                        rawVideoBytes = 0L,
                        cloudPayloadBytes = result.payloadBytes,
                        edgeLatencyMs = 0L,
                        cloudLatencyMs = System.currentTimeMillis() - startedAt,
                        toolStepsCount = 1,
                        note = "仅上传版本名、立场摘要与口述 / 事实文本"
                    )
                    updated
                }
                _stanceVersionMessage.value = if (saved) {
                    "已用云端模型（${result.model}）优化「${version.name}」的角度与依据文案；来源标注为「${VersionBasisSource.label(source)}」，可随时「回退端侧版」"
                } else {
                    "该版本已不存在（可能已被重新生成或删除），云端结果未写入"
                }
            } else {
                withContext(Dispatchers.IO) {
                    repository.recordTelemetry(
                        projectId = projectId,
                        taskType = CloudDataFlowCatalog.TASK_STANCE_VERSION_CLOUD,
                        engineLabel = "多版本依据云端优化失败·保持端侧",
                        rawVideoBytes = 0L,
                        cloudPayloadBytes = 0L,
                        edgeLatencyMs = 0L,
                        cloudLatencyMs = System.currentTimeMillis() - startedAt,
                        toolStepsCount = 0,
                        note = "请求失败或返回格式不符，未改动版本（仍为端侧规则文案）"
                    )
                }
                _stanceVersionMessage.value = "云端优化失败（网络异常或返回格式不符），已保持端侧规则文案，未改动版本内容与快照"
            }
            _optimizingVersionId.value = null
        }
    }


internal fun MainViewModel.rollbackVersionBasisToLocalImpl(version: TimelineVersionEntity) {
        if (_optimizingVersionId.value != null) {
            _stanceVersionMessage.value = "云端优化进行中，请稍候再回退"
            return
        }
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) { repository.rollbackTimelineVersionBasis(version.id) }
            _stanceVersionMessage.value = if (ok) {
                "已将「${version.name}」的角度与依据文案回退为端侧规则版（离线）；版本快照与片段编排未变"
            } else {
                "回退失败：该版本可能已被删除或没有端侧规则基线"
            }
        }
    }


internal fun MainViewModel.createCreativeFreezeFrameClipImpl(sourceClip: ClipEntity, timeMs: Long, style: CreativeFrameStyle, caption: String) {
        val projectId = _activeProjectId.value ?: return
        if (_isCreatingCreativeClip.value) return
        val app = getApplication<Application>()
        viewModelScope.launch {
            _isCreatingCreativeClip.value = true
            val frameBmp = withContext(Dispatchers.IO) {
                PhotoMotionClipRenderer.extractFrameAtMs(sourceClip.filePath, timeMs)
            }
            if (frameBmp == null) {
                _planSummaryNote.value = "未能从当前帧截取画面"
                _isCreatingCreativeClip.value = false
                return@launch
            }
            val captionText = caption.ifBlank {
                sourceClip.subtitleDraft.ifBlank { sourceClip.voiceNote }.take(16)
            }
            val res = PhotoMotionClipRenderer.renderPhotoToMotionMp4Suspend(
                context = app,
                sourceBitmap = frameBmp,
                style = style,
                durationMs = 3200L,
                caption = captionText
            )
            frameBmp.recycle()
            val mp4 = res.getOrNull()
            if (mp4 != null) {
                val isStylized = style != CreativeFrameStyle.ORIGINAL
                val newId = repository.saveGeneratedMediaClip(
                    projectId = projectId,
                    filePath = mp4.absolutePath,
                    durationMs = 3200L,
                    shotType = ShotType.TRANSITION,
                    voiceNote = captionText,
                    locationHint = style.displayName,
                    mediaSourceType = if (isStylized) "AI_STYLIZED" else "PHOTO_MOTION",
                    isAiStylized = isStylized,
                    insertAfterClipId = sourceClip.id
                )
                if (isStylized && !_vlmConfig.value.aiDisclosureEnabled) {
                    saveConfig(_vlmConfig.value.copy(aiDisclosureEnabled = true))
                }
                _selectedPreviewClipId.value = newId
                _previewRevision.value = _previewRevision.value + 1
                _planSummaryNote.value = "已插入 3.2s「${style.displayName}」创意动态定格卡"
                enrichClipInBackground(projectId, newId, mp4.absolutePath, 3200L, captionText)
            } else {
                _planSummaryNote.value = "创意定格渲染失败：${res.exceptionOrNull()?.message ?: "请重试"}"
            }
            _isCreatingCreativeClip.value = false
        }
    }


internal fun MainViewModel.createVideoDiaryFromClusterImpl(cluster: MemoryCluster) {
        viewModelScope.launch {
            val all = repository.getAllClipsOnce().associateBy { it.id }
            val chosen = cluster.clipIds.mapNotNull { all[it] }
            if (chosen.isEmpty()) return@launch
            val newProjectId = repository.createProject(
                title = cluster.title.take(24),
                template = SceneTemplate.CUSTOM,
                customIntent = cluster.themePrompt
            )
            chosen.forEach { clip ->
                repository.importClipToProject(newProjectId, clip)
            }
            _activeProjectId.value = newProjectId
            _selectedPreviewClipId.value = null
            _planSummaryNote.value = "已从记忆线索「${cluster.title}」生成可编辑影像日记 (${chosen.size} 段)"
            _currentTab.value = CueTab.EDIT
        }
    }


internal fun MainViewModel.createTimeCapsuleDraftProjectImpl(edit: TimeCapsuleDraftEdit, action: TimeCapsuleLaunchAction) {
        if (_isCreatingCapsuleDraft.value) return
        viewModelScope.launch {
            _isCreatingCapsuleDraft.value = true
            try {
                val snapshot = withContext(Dispatchers.IO) {
                    val projectId = repository.createTimeCapsuleProject(edit) ?: return@withContext null
                    CapsuleCreationSnapshot(
                        projectId = projectId,
                        project = repository.getProject(projectId),
                        clips = repository.getClipsForProject(projectId),
                        motionOverlays = repository.getMotionOverlays(projectId)
                    )
                }
                if (snapshot == null) {
                    _feedbackMessage.value = "生成时间胶囊草稿失败：所选素材可能已被删除，请返回重新选择。"
                    return@launch
                }
                // 与 selectProject 相同口径重置当前工程相关状态
                _activeProjectId.value = snapshot.projectId
                _lockedSlotId.value = null
                _selectedPreviewClipId.value = null
                _lastCapturedClipId.value = null
                _exportStatus.value = ExportStatus.Idle
                resetBatchExportIfIdle()
                _shareReviewSavedMessage.value = null
                _planSummaryNote.value = null
                clearUndoHistory()
                clearVersionSwitchCheckpoint()
                _lastCutDiff.value = null
                _agentToolSteps.value = emptyList()
                _agentChatMessages.value = emptyList()
                _otioExportPath.value = null
                _liveDirectorHint.value = null

                val title = snapshot.project?.title ?: edit.title
                val demoNote = if (edit.isDemo) "（含演示数据标注）" else ""
                // 清掉上一次操作（如载入演示素材）的全局提示，避免进入剪辑台后仍显示旧横幅
                _feedbackMessage.value = null
                when (action) {
                    TimeCapsuleLaunchAction.SAVE_DRAFT -> {
                        _currentTab.value = CueTab.PROJECTS
                        _feedbackMessage.value = "已保存时间胶囊草稿「$title」$demoNote：可在项目页选中后继续编辑或导出。"
                    }
                    TimeCapsuleLaunchAction.OPEN_EDITOR -> {
                        _currentTab.value = CueTab.EDIT
                        _planSummaryNote.value =
                            "时间胶囊草稿「$title」已生成$demoNote：已保留原始拍摄时间、片头标题卡与入选依据，可继续精修或导出。"
                    }
                    TimeCapsuleLaunchAction.EXPORT_NOW -> {
                        _currentTab.value = CueTab.EDIT
                        val createdProject = snapshot.project
                        if (_batchExport.value.isActive) {
                            _planSummaryNote.value = "时间胶囊草稿「$title」已生成；当前有批量导出正在进行，完成后请再点击导出。"
                        } else if (createdProject != null) {
                            _planSummaryNote.value = "时间胶囊草稿「$title」已生成$demoNote，正在复用既有 Media3 离线导出管线…"
                            startTimelineExport(
                                project = createdProject,
                                clips = snapshot.clips,
                                motionOverlays = snapshot.motionOverlays,
                                sfxEvents = emptyList(),
                                subtitleCues = emptyList(),
                                burnSubtitlesAndBadge = true
                            )
                        }
                    }
                }
            } catch (e: Exception) {
                _feedbackMessage.value = "生成时间胶囊草稿失败：${e.message ?: "请稍后重试"}"
            } finally {
                _isCreatingCapsuleDraft.value = false
            }
        }
    }


internal fun MainViewModel.recordStyleDnaObservation(source: String, project: ProjectEntity?, clips: List<ClipEntity>, lutOverride: String? = null, styleOverride: String? = null, stanceRoleName: String = "") {
        if (project == null) return
        val contentClips = clips.filter { it.mediaSourceType != "ROUTE_INTERSTITIAL" }
        val included = contentClips.filter { it.includeInEdit }
        if (included.isEmpty()) return
        val avgSec = included.map { c ->
            val end = if (c.trimEndMs > 0L) c.trimEndMs else c.durationMs
            ((end - c.trimStartMs).coerceAtLeast(400L) / c.speed.coerceAtLeast(0.25f)) / 1000f
        }.average().toFloat()
        val dominantShot = included
            .map { (it.userShotType?.takeIf { s -> s.isNotBlank() } ?: it.shotType) }
            .groupingBy { it }
            .eachCount()
            .maxByOrNull { it.value }
            ?.key ?: ShotType.MEDIUM.name
        val totalVoiceClips = contentClips.count { it.voiceNote.isNotBlank() || it.subtitleDraft.isNotBlank() }
        val keptVoiceClips = included.count { it.voiceNote.isNotBlank() || it.subtitleDraft.isNotBlank() }
        val voiceRatio = if (totalVoiceClips > 0) keptVoiceClips.toFloat() / totalVoiceClips.toFloat() else 0.5f

        synchronized(styleDnaPreferences) {
            styleDnaPreferences.store().recordObservation(
                StyleDnaObservation(
                    projectId = project.id,
                    timestampMs = System.currentTimeMillis(),
                    source = source,
                    avgClipDurationSec = avgSec,
                    dominantShotType = dominantShot,
                    lutName = lutOverride ?: project.colorLut,
                    narrativeStyleName = styleOverride ?: project.narrativeStyle,
                    stanceRoleName = stanceRoleName,
                    voiceRetainRatio = voiceRatio,
                    isDemoData = project.isDemoData
                )
            )
            styleDnaPreferences.persist()
            _styleDnaProfile.value = styleDnaPreferences.store().computeProfile()
        }
        _privacyDataRevision.value += 1
    }


internal fun MainViewModel.updateStyleDnaOverridesImpl(overrides: StyleDnaOverrides) {
        synchronized(styleDnaPreferences) {
            styleDnaPreferences.store().updateOverrides(overrides)
            styleDnaPreferences.persist()
            _styleDnaProfile.value = styleDnaPreferences.store().computeProfile()
        }
        if (!overrides.enabled) {
            _styleDnaAppliedBanner.value = null
        }
    }


internal fun MainViewModel.clearStyleDnaImpl() {
        synchronized(styleDnaPreferences) {
            styleDnaPreferences.clear()
            _styleDnaProfile.value = styleDnaPreferences.store().computeProfile()
        }
        _styleDnaAppliedBanner.value = null
        _privacyDataMessage.value = "已清除个人创作风格档案（Style DNA）与偏好覆盖"
        _privacyDataRevision.value += 1
    }


internal fun MainViewModel.applyStyleDnaToActiveProjectImpl() {
        val project = activeProject.value ?: return
        val clips = activeClips.value
        if (clips.isEmpty()) return
        val modulation = synchronized(styleDnaPreferences) {
            styleDnaPreferences.store().computeModulation(requireAutoApply = false)
        }
        if (!modulation.applied) {
            _styleDnaAppliedBanner.value = modulation.explanationBanner
            return
        }
        val beforeSnapshots = snapshotClipsForVersion(clips)
        viewModelScope.launch {
            pushUndoSnapshots(beforeSnapshots)
            modulation.recommendedLut?.let { repository.updateProjectColorLut(project.id, it) }
            modulation.recommendedStyle?.let { repository.updateProjectStyle(project.id, it) }
            val targetMs = modulation.targetClipMs
            if (targetMs != null) {
                val updated = clips.map { c ->
                    if (!c.includeInEdit || c.userLocked || c.mediaSourceType == "ROUTE_INTERSTITIAL") {
                        c
                    } else {
                        val hasVoice = c.voiceNote.isNotBlank() && modulation.voiceWeightBonus > 0f
                        val keepLen = if (hasVoice) maxOf(targetMs, c.durationMs.coerceAtMost(6_000L)) else targetMs
                        val start = c.trimStartMs.coerceIn(0L, (c.durationMs - 500L).coerceAtLeast(0L))
                        val newEnd = (start + keepLen).coerceAtMost(c.durationMs).coerceAtLeast(minOf(c.durationMs, start + 500L))
                        c.copy(
                            trimEndMs = newEnd,
                            selectionReason = "${StyleDnaEngineInfo.REASON_PREFIX} ${c.selectionReason.removePrefix(StyleDnaEngineInfo.REASON_PREFIX).trim()}"
                        )
                    }
                }
                repository.updateClipBatch(updated)
            }
            _styleDnaAppliedBanner.value = modulation.explanationBanner
            _previewRevision.value = _previewRevision.value + 1
        }
    }


internal fun MainViewModel.revertStyleDnaForActiveProjectImpl() {
        undoLastDirectorCut()
        _styleDnaAppliedBanner.value = null
    }


internal fun MainViewModel.buildTraveloguePlanImpl(theme: TravelogueTheme, showRouteLine: Boolean, includeQuoteStamp: Boolean) : TraveloguePlan {
        val project = activeProject.value ?: ProjectEntity(
            title = "未选择项目",
            templateName = "通用",
            userIntent = ""
        )
        return TraveloguePlanner.buildPlan(
            project = project,
            clips = activeClips.value,
            facts = activeFactChecks.value,
            theme = theme,
            showRouteLine = showRouteLine,
            includeQuoteStamp = includeQuoteStamp
        )
    }


internal fun MainViewModel.generateAndInsertTravelogueImpl(plan: TraveloguePlan) {
        val project = activeProject.value ?: return
        if (!_travelogueProgress.value.isNullOrBlank()) return
        if (plan.stops.isEmpty()) {
            _travelogueMessage.value = "当前时间线没有可用主素材，无法生成手账过场"
            return
        }
        val existing = activeClips.value
        val beforeSnapshots = snapshotClipsForVersion(existing)
        val insertion = TraveloguePlanner.computeInsertionOrders(existing, plan.stops)

        viewModelScope.launch {
            _travelogueMessage.value = null
            val renderedPairs = mutableListOf<Pair<Int, ClipEntity>>()
            try {
                for ((i, stop) in plan.stops.withIndex()) {
                    _travelogueProgress.value = "正在端侧渲染手账过场 ${i + 1}/${plan.stops.size}：${stop.displayTitle}…"
                    val srcClip = existing.firstOrNull { it.id == stop.sourceClipId }
                    val backdrop = withContext(Dispatchers.IO) {
                        srcClip?.let { PhotoMotionClipRenderer.extractFrameAtMs(it.filePath, stop.sourceFrameTimeMs) }
                    }
                    val mp4Res = RouteInterstitialRenderer.renderInterstitialMp4Suspend(
                        context = getApplication(),
                        backdrop = backdrop,
                        plan = plan,
                        stopIndex = stop.index
                    )
                    val thumbPath = if (mp4Res.isSuccess) {
                        RouteInterstitialRenderer.savePreviewThumbnail(
                            context = getApplication(),
                            backdrop = backdrop,
                            plan = plan,
                            stopIndex = stop.index
                        )
                    } else ""
                    backdrop?.let { if (!it.isRecycled) it.recycle() }
                    val mp4File = mp4Res.getOrElse { err ->
                        _travelogueMessage.value = "第 ${i + 1} 站渲染失败：${err.message ?: "请重试"}"
                        return@launch
                    }
                    val entity = ClipEntity(
                        projectId = project.id,
                        slotId = null,
                        filePath = mp4File.absolutePath,
                        durationMs = plan.interstitialDurationMs,
                        trimStartMs = 0L,
                        trimEndMs = plan.interstitialDurationMs,
                        shotType = ShotType.TRANSITION.name,
                        sharpnessScore = 90,
                        exposureScore = 88,
                        stabilityScore = 95,
                        engineTag = TravelogueEngineInfo.ENGINE_LABEL,
                        voiceNote = "",
                        locationHint = stop.placeLabel,
                        timelineOrder = 0,
                        includeInEdit = true,
                        selectionReason = "${TravelogueEngineInfo.REASON_PREFIX} 第${i + 1}站 · ${stop.displayTitle}",
                        subtitleDraft = "",
                        subtitleEn = "",
                        thumbnailPath = thumbPath,
                        mediaSourceType = TravelogueEngineInfo.MEDIA_SOURCE_TYPE,
                        isAiStylized = true,
                        contributorTag = TravelogueEngineInfo.CONTRIBUTOR_TAG
                    )
                    renderedPairs.add(stop.index to entity)
                }

                pushUndoSnapshots(beforeSnapshots)
                withContext(Dispatchers.IO) {
                    repository.replaceTravelogueInterstitials(
                        projectId = project.id,
                        obsoleteIds = insertion.obsoleteInterstitialIds,
                        newClips = renderedPairs,
                        orderedSlots = insertion.orderedSlots
                    )
                }
                _previewRevision.value = _previewRevision.value + 1
                _travelogueMessage.value = "已生成并插入 ${renderedPairs.size} 段手账路线过场（${plan.theme.displayName} · 端侧非生成式）"
            } catch (e: Exception) {
                _travelogueMessage.value = "生成手账过场失败：${e.message ?: "未知错误"}"
            } finally {
                _travelogueProgress.value = null
            }
        }
    }


internal fun MainViewModel.removeTravelogueInterstitialsImpl() {
        val project = activeProject.value ?: return
        val beforeSnapshots = snapshotClipsForVersion(activeClips.value)
        viewModelScope.launch {
            val removed = withContext(Dispatchers.IO) {
                repository.removeAllTravelogueInterstitials(project.id, TravelogueEngineInfo.MEDIA_SOURCE_TYPE)
            }
            if (removed > 0) {
                pushUndoSnapshots(beforeSnapshots)
                _previewRevision.value = _previewRevision.value + 1
                _travelogueMessage.value = "已移除 $removed 段手账路线过场"
            } else {
                _travelogueMessage.value = "当前时间线没有手账路线过场"
            }
        }
    }


internal fun MainViewModel.updateClipContributorTagImpl(clipId: Long, tag: String) {
        val clean = PerspectiveEngineInfo.normalizeTag(tag)
        viewModelScope.launch(Dispatchers.IO) {
            repository.updateClipContributorTag(clipId, clean)
            _perspectiveMessage.value = "已将片段拍摄者更新为「$clean」"
        }
    }


internal fun MainViewModel.assignAlternatingCompanionTagsImpl() {
        val project = activeProject.value ?: return
        val mainClips = activeClips.value
            .filter { it.mediaSourceType != TravelogueEngineInfo.MEDIA_SOURCE_TYPE }
            .sortedWith(compareBy({ it.timelineOrder }, { it.capturedAt }, { it.id }))
        if (mainClips.size < 2) {
            _perspectiveMessage.value = "需要至少 2 段主素材才能分组"
            return
        }
        val beforeSnapshots = snapshotClipsForVersion(activeClips.value)
        viewModelScope.launch {
            pushUndoSnapshots(beforeSnapshots)
            withContext(Dispatchers.IO) {
                mainClips.forEachIndexed { idx, clip ->
                    val tag = if (idx % 2 == 0) "主机位" else "同行伙伴"
                    repository.updateClipContributorTag(clip.id, tag)
                }
            }
            _perspectiveMessage.value = "已将 ${mainClips.size} 段素材交替分配给「主机位 / 同行伙伴」，现在可一键衍生多视角版本"
        }
    }


internal fun MainViewModel.derivePerspectiveVersionsImpl() {
        val project = activeProject.value ?: return
        if (_isDerivingPerspectives.value || _isPlanning.value) return
        val clips = activeClips.value
        val facts = activeFactChecks.value
        val beforeSnapshots = snapshotClipsForVersion(clips)
        _isDerivingPerspectives.value = true
        viewModelScope.launch {
            try {
                val planSet = withContext(Dispatchers.Default) {
                    PerspectivePlanner.planForProject(
                        projectTitle = project.title,
                        clips = clips,
                        facts = facts,
                        multicamAlignJson = project.multicamAlignJson
                    )
                }
                if (planSet.plans.isEmpty()) {
                    _perspectiveMessage.value = planSet.message
                    return@launch
                }
                recordVersionCheckpoint(beforeSnapshots, project)
                withContext(Dispatchers.IO) {
                    if (repository.getTimelineVersions(project.id).isEmpty()) {
                        repository.saveTimelineVersion(project.id, "原主时间线", AudiencePreset.PUBLIC_GUIDE)
                    }
                    // 逆序保存使推荐的首个主视角版成为当前激活时间线
                    planSet.plans.asReversed().forEach { plan ->
                        repository.replacePerspectiveVersion(project.id, plan)
                    }
                }
                pushUndoSnapshots(beforeSnapshots)
                recordStyleDnaObservation(
                    source = "PERSPECTIVE_DERIVE",
                    project = project,
                    clips = clips,
                    stanceRoleName = planSet.recommendedRoleKey.orEmpty()
                )
                _previewRevision.value = _previewRevision.value + 1
                _perspectiveMessage.value = planSet.message
            } catch (e: Exception) {
                _perspectiveMessage.value = "生成同行多视角版本失败：${e.message ?: "请重试"}"
            } finally {
                _isDerivingPerspectives.value = false
            }
        }
    }



// ==================================================================
// S03 · 「保留原话做短版」（主创新）
// 端侧确定性规则：选一句用户确认的带时间码原话 → 生成普通短版 / 保护版内存草稿 → 两版试听 → 采用 / 还原。
// 只接版本面板一个入口；草稿只在内存，采用时才走既有版本事务保存（可撤销）；临时保护选择不持久化。
// ==================================================================

internal val _quoteKeepShortState = MutableStateFlow(QuoteKeepShortUiState())
private val quoteKeepShortStateFlow: StateFlow<QuoteKeepShortUiState> = _quoteKeepShortState.asStateFlow()
val MainViewModel.quoteKeepShortState: StateFlow<QuoteKeepShortUiState> get() = quoteKeepShortStateFlow

/** 切换工程时关闭并丢弃「保留原话做短版」的内存草稿与临时保护选择（不写入工程）。 */
internal fun MainViewModel.onActiveProjectChangedForKeepShort(projectId: Long?) {
    val st = _quoteKeepShortState.value
    if (st.projectId != null && st.projectId != projectId) {
        _quoteKeepShortState.value = QuoteKeepShortUiState()
    }
}

private fun keepShortFileExists(): (String) -> Boolean = { path ->
    path.isNotBlank() && File(path).let { it.exists() && it.isFile && it.length() > 0L }
}

/** 打开「保留原话做短版」弹窗：复用现有选句列表（逐句字幕优先、片段级单列、重复句按位置保留）。 */
fun MainViewModel.openQuoteKeepShort() {
    val projectId = _activeProjectId.value ?: return
    val clips = activeClips.value
    val cues = activeSubtitleCues.value
    val prev = _quoteKeepShortState.value.takeIf { it.projectId == projectId }
    if (clips.isEmpty()) {
        _quoteKeepShortState.value = QuoteKeepShortUiState(
            projectId = projectId,
            isOpen = true,
            message = "请先录制或导入至少一段素材，再选择必须保留的原话。"
        )
        return
    }
    val stored = repository.meaningSources(projectId)
    val options = QuoteKeepShortPlanner.buildOptions(projectId, clips, cues, stored, keepShortFileExists())
    val selected = options.firstOrNull { it.key == prev?.selectedKey } ?: options.firstOrNull()
    val sameSelection = selected != null && selected.key == prev?.selectedKey
    _quoteKeepShortState.value = (prev ?: QuoteKeepShortUiState()).copy(
        projectId = projectId,
        isOpen = true,
        options = options,
        selectedKey = selected?.key,
        selected = selected,
        manualRangeStartMs = if (sameSelection) prev?.manualRangeStartMs else selected?.sourceStartMs,
        manualRangeEndMs = if (sameSelection) prev?.manualRangeEndMs else selected?.sourceEndMs,
        manualRangeConfirmed = if (sameSelection) prev?.manualRangeConfirmed == true else false,
        listenConfirmed = if (sameSelection) prev?.listenConfirmed == true else false,
        message = if (options.isEmpty()) "当前时间线没有带文本的字幕或口述场记：请先添加字幕 / 口述后再试。" else null
    )
}

/** 关闭弹窗：丢弃内存草稿与临时保护选择；已保存的版本与时间线不受影响。 */
fun MainViewModel.closeQuoteKeepShort() {
    val st = _quoteKeepShortState.value
    _quoteKeepShortState.value = QuoteKeepShortUiState(projectId = st.projectId)
}

fun MainViewModel.selectKeepShortQuote(key: String) {
    val st = _quoteKeepShortState.value
    if (st.isGenerating || st.isSaving) return
    val opt = st.options.firstOrNull { it.key == key } ?: return
    if (opt.key == st.selectedKey) return
    _quoteKeepShortState.value = st.copy(
        selectedKey = opt.key,
        selected = opt,
        manualRangeStartMs = opt.sourceStartMs,
        manualRangeEndMs = opt.sourceEndMs,
        manualRangeConfirmed = false,
        listenConfirmed = false,
        draftSet = null,
        previewKind = null,
        savedVersionName = null,
        savedKind = null,
        canRestoreAfterSave = false,
        message = null
    )
}

fun MainViewModel.setKeepShortTarget(target: KeepShortTarget) {
    val st = _quoteKeepShortState.value
    if (st.isGenerating || st.isSaving || st.target == target) return
    _quoteKeepShortState.value = st.copy(target = target, draftSet = null, previewKind = null, message = null)
}

fun MainViewModel.setKeepShortManualRange(startMs: Long?, endMs: Long?) {
    val st = _quoteKeepShortState.value
    if (st.isGenerating || st.isSaving) return
    _quoteKeepShortState.value = st.copy(
        manualRangeStartMs = startMs,
        manualRangeEndMs = endMs,
        manualRangeConfirmed = false,
        draftSet = null,
        previewKind = null,
        message = null
    )
}

fun MainViewModel.setKeepShortManualRangeConfirmed(confirmed: Boolean) {
    val st = _quoteKeepShortState.value
    if (st.isGenerating || st.isSaving) return
    _quoteKeepShortState.value = st.copy(
        manualRangeConfirmed = confirmed,
        draftSet = null,
        previewKind = null,
        message = if (confirmed) "已确认手动范围（仅本次会话有效，不写入工程）；请重新生成草稿。" else null
    )
}

fun MainViewModel.setKeepShortListenConfirmed(confirmed: Boolean) {
    val st = _quoteKeepShortState.value
    if (st.isGenerating || st.isSaving) return
    _quoteKeepShortState.value = st.copy(
        listenConfirmed = confirmed,
        draftSet = null,
        previewKind = null,
        message = if (confirmed) "已听原声确认（仅本次会话有效，不写入工程）；请重新生成草稿。" else null
    )
}

private suspend fun MainViewModel.buildKeepShortCandidatePlans(projectId: Long): List<KeepShortCandidatePlan> {
    val versions = runCatching { repository.getTimelineVersions(projectId) }.getOrDefault(emptyList())
    val out = mutableListOf<KeepShortCandidatePlan>()
    versions
        .filter { !it.basisSummary.startsWith(QuoteKeepShortPlanner.BASIS_PREFIX) }
        .sortedByDescending { it.createdAt }
        .forEach { v ->
            val snaps = runCatching { CueRepository.decodeSnapshotsJson(v.snapshotsJson) }.getOrDefault(emptyList())
            snaps.filter { it.includeInEdit && it.trimEndMs > it.trimStartMs }
                .sortedBy { it.timelineOrder }
                .forEach { s ->
                    out += KeepShortCandidatePlan(
                        sourceLabel = "已有版本「${v.name}」",
                        clipId = s.clipId,
                        sourceStartMs = s.trimStartMs,
                        sourceEndMs = s.trimEndMs
                    )
                }
        }
    return out
}

/** 生成普通版 + 保护版内存草稿（不写库、不改时间线；失败 / 阻断时给出具体原因与可行选择）。 */
fun MainViewModel.generateKeepShortDrafts() {
    val st = _quoteKeepShortState.value
    val projectId = st.projectId ?: return
    if (st.isGenerating || st.isSaving) return
    if (_activeProjectId.value != projectId) {
        _quoteKeepShortState.value = QuoteKeepShortUiState()
        return
    }
    val opt = st.selected
    if (opt == null) {
        _quoteKeepShortState.value = st.copy(message = "请先选择一句必须保留的原话。")
        return
    }
    val project = activeProject.value ?: return
    val clips = activeClips.value
    val cues = activeSubtitleCues.value
    val facts = activeFactChecks.value
    val line = QuotePictureEngine.buildLines(clips, cues).firstOrNull { it.key == opt.key }
    if (line == null) {
        val refreshed = QuoteKeepShortPlanner.buildOptions(
            projectId, clips, cues, repository.meaningSources(projectId), keepShortFileExists()
        )
        _quoteKeepShortState.value = st.copy(
            options = refreshed,
            selectedKey = null,
            selected = null,
            draftSet = null,
            previewKind = null,
            message = "这句原话已不在当前时间线（可能被编辑 / 删除）：请重新选择原句。"
        )
        return
    }
    val quote = QuoteKeepShortPlanner.bindLine(
        projectId = projectId,
        line = line,
        sourceKey = opt.sourceKey,
        lowConfidence = opt.lowConfidence,
        occurrenceLabel = opt.occurrenceLabel
    )
    _quoteKeepShortState.value = st.copy(isGenerating = true, draftSet = null, previewKind = null, message = "正在按端侧规则规划两版草稿（不改时间线）…")
    viewModelScope.launch {
        try {
            val plans = withContext(Dispatchers.IO) { buildKeepShortCandidatePlans(projectId) }
            val associations = withContext(Dispatchers.IO) { repository.pictureReplacements(projectId) }
            val storedSources = withContext(Dispatchers.IO) { repository.meaningSources(projectId) }
            val decisions = withContext(Dispatchers.IO) { repository.meaningDecisions(projectId) }
            val sensitive = _vlmConfig.value.sensitiveRedactionEnabled
            val input = KeepShortPlannerInput(
                projectId = projectId,
                projectTitle = project.title,
                clips = clips,
                cues = cues,
                quote = quote,
                target = st.target,
                manualRange = st.manualRange,
                manualRangeConfirmed = st.manualRangeConfirmed,
                listenConfirmed = st.listenConfirmed,
                pictureReplacements = associations,
                candidatePlans = plans,
                storedSources = storedSources,
                decisions = decisions,
                facts = facts.map { f ->
                    MeaningFactInput(
                        factId = f.id,
                        clipId = f.sourceClipId,
                        category = f.category,
                        label = f.label,
                        valueText = f.valueText,
                        verified = f.verified
                    )
                },
                sensitiveRedactionEnabled = sensitive,
                blurPasserbyFaces = project.blurPasserbyFaces,
                fileExists = keepShortFileExists(),
                nowMs = System.currentTimeMillis()
            )
            val set = withContext(Dispatchers.Default) { QuoteKeepShortPlanner.plan(input) }
            if (_activeProjectId.value != projectId) return@launch
            val cur = _quoteKeepShortState.value
            if (cur.projectId != projectId) return@launch
            _quoteKeepShortState.value = cur.copy(
                isGenerating = false,
                draftSet = set,
                previewKind = when {
                    set.protected != null -> KeepShortDraftKind.PROTECTED
                    set.ordinary != null -> KeepShortDraftKind.ORDINARY
                    else -> null
                },
                previewNonce = cur.previewNonce + 1,
                message = set.summary
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val cur = _quoteKeepShortState.value
            if (cur.projectId == projectId) {
                _quoteKeepShortState.value = cur.copy(
                    isGenerating = false,
                    message = "生成草稿失败：${e.message ?: "请重试"}（时间线未改动）"
                )
            }
        }
    }
}

/** 两版试听切换（只播放内存草稿；主监视器在弹窗打开期间静音挂起）。 */
fun MainViewModel.previewKeepShortDraft(kind: KeepShortDraftKind) {
    val st = _quoteKeepShortState.value
    val set = st.draftSet ?: return
    if (set.draftOf(kind) == null) return
    _quoteKeepShortState.value = st.copy(previewKind = kind, previewNonce = st.previewNonce + 1)
}

fun MainViewModel.stopKeepShortPreview() {
    val st = _quoteKeepShortState.value
    _quoteKeepShortState.value = st.copy(previewKind = null, previewNonce = st.previewNonce + 1)
}

/**
 * 采用某版草稿并保存为版本：确认前重新读取数据库复核时间线 / 锁定 / 原句 / 脱敏，全部一致才在既有版本事务内写入；
 * 记录一次可撤销步骤与版本切换检查点（可撤销 / 一键还原），不覆盖原稿、不迁移旧原意确认。
 */
fun MainViewModel.saveKeepShortDraft(kind: KeepShortDraftKind) {
    val st = _quoteKeepShortState.value
    val projectId = st.projectId ?: return
    if (st.isGenerating || st.isSaving) return
    if (_activeProjectId.value != projectId) {
        _quoteKeepShortState.value = QuoteKeepShortUiState()
        return
    }
    val set = st.draftSet
    if (set == null) {
        _quoteKeepShortState.value = st.copy(message = "请先生成两版草稿。")
        return
    }
    val draft = set.draftOf(kind)
    if (draft == null) {
        _quoteKeepShortState.value = st.copy(message = "该版本没有可用草稿：请查看上方具体原因与可行选择。")
        return
    }
    if (!draft.canSave) {
        _quoteKeepShortState.value = st.copy(message = draft.blockingIssues.joinToString("；") { it.message })
        return
    }
    _quoteKeepShortState.value = st.copy(isSaving = true, message = "正在复核当前时间线、锁定、原句与脱敏状态…")
    viewModelScope.launch {
        try {
            val project = withContext(Dispatchers.IO) { repository.getProject(projectId) }
            if (project == null || _activeProjectId.value != projectId) {
                _quoteKeepShortState.value = QuoteKeepShortUiState(projectId = _activeProjectId.value)
                return@launch
            }
            val freshClips = withContext(Dispatchers.IO) { repository.getClipsForProject(projectId) }
            val freshCues = withContext(Dispatchers.IO) { repository.getSubtitleCues(projectId) }
            val sensitive = _vlmConfig.value.sensitiveRedactionEnabled
            val recheck = QuoteKeepShortPlanner.recheck(
                set,
                KeepShortRecheckInput(
                    projectId = projectId,
                    clips = freshClips,
                    cues = freshCues,
                    blurPasserbyFaces = project.blurPasserbyFaces,
                    sensitiveRedactionEnabled = sensitive
                )
            )
            if (recheck.isNotEmpty()) {
                val cur = _quoteKeepShortState.value
                if (cur.projectId == projectId) {
                    _quoteKeepShortState.value = cur.copy(
                        isSaving = false,
                        draftSet = null,
                        previewKind = null,
                        previewNonce = cur.previewNonce + 1,
                        message = "确认前复核未通过：" + recheck.joinToString("；") { it.message } + " 已清空旧草稿，请重新生成后再采用。"
                    )
                }
                return@launch
            }
            val beforeSnapshots = snapshotClipsForVersion(freshClips)
            recordVersionCheckpoint(beforeSnapshots, project)
            val outcome = withContext(Dispatchers.IO) {
                repository.applyKeepShortVersionImpl(projectId, draft, sensitive)
            }
            if (!outcome.ok) {
                clearVersionSwitchCheckpoint()
                val cur = _quoteKeepShortState.value
                if (cur.projectId == projectId) {
                    _quoteKeepShortState.value = cur.copy(
                        isSaving = false,
                        message = outcome.message.ifBlank { "保存失败：时间线未改动，请重试。" }
                    )
                }
                return@launch
            }
            val afterClips = withContext(Dispatchers.IO) { repository.getClipsForProject(projectId) }
            pushUndoSnapshots(
                snapshots = beforeSnapshots,
                label = "保留原话做短版（${draft.kind.label} · ${draft.target.label}）",
                afterSnapshots = snapshotClipsForVersion(afterClips)
            )
            _previewRevision.value = _previewRevision.value + 1
            bumpMeaning()
            _planSummaryNote.value = outcome.message
            val cur = _quoteKeepShortState.value
            if (cur.projectId == projectId) {
                _quoteKeepShortState.value = cur.copy(
                    isSaving = false,
                    draftSet = null,
                    previewKind = null,
                    previewNonce = cur.previewNonce + 1,
                    savedVersionName = outcome.versionName,
                    savedKind = draft.kind,
                    canRestoreAfterSave = true,
                    savedAtMs = System.currentTimeMillis(),
                    message = outcome.message +
                        (if (outcome.createdBaselineVersion) " 首次保存前已把原稿另存为「${outcome.savedOriginalVersionName}」。" else "") +
                        " 原句保护选择（手动范围 / 听原声确认）仅本次会话有效，未写入工程。"
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val cur = _quoteKeepShortState.value
            if (cur.projectId == projectId) {
                _quoteKeepShortState.value = cur.copy(
                    isSaving = false,
                    message = "保存失败：${e.message ?: "请重试"}（时间线未改动）"
                )
            }
        }
    }
}

/** 采用后一键还原到采用前的时间线（保存的版本草稿仍留在版本列表，可切换或删除）。 */
fun MainViewModel.restoreKeepShortBeforeSave() {
    val st = _quoteKeepShortState.value
    if (!st.canRestoreAfterSave || st.isSaving) return
    rollbackLastVersionSwitchImpl()
    _quoteKeepShortState.value = st.copy(
        canRestoreAfterSave = false,
        message = "已还原到采用前的时间线（保存的版本草稿仍保留在版本列表中，可切换或删除）；临时保护选择未写入工程。"
    )
}

fun MainViewModel.dismissKeepShortMessage() {
    val st = _quoteKeepShortState.value
    _quoteKeepShortState.value = st.copy(message = null)
}
