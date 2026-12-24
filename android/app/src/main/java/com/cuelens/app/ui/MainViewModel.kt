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

enum class CueTab(val title: String) {
    PROJECTS("意图开拍"),
    CAMERA("现场随拍"),
    EDIT("叙事粗剪"),
    ALBUM("素材相册")
}

/** 剪辑台章节状态（已按当前时间线规范化）。 */
data class ActiveChapters(
    val chapters: List<StoryChapter> = emptyList(),
    val engineLabel: String = "",
    val isCloudRefined: Boolean = false,
    /** 章节引用的片段已不在当前时间线（删除 / 重新编排），建议重新生成。 */
    val isStale: Boolean = false,
    val isDemoData: Boolean = false
) {
    val sourceLabel: String
        get() = ChapterCodec.sourceSummary(chapters, engineLabel)
}

/**
 * 剪辑台「端侧声音高光打点」派生状态：由各片段 audioHighlightsJson 实时映射到成片全局时间。
 * [highlights] 含裁剪范围外的事件（withinTrim=false，仅清单展示）；时间线轨仅使用 [visibleTimelineHighlights]。
 */
data class SoundHighlightUiState(
    val enabled: Boolean = true,
    val highlights: List<TimelineSoundHighlight> = emptyList(),
    val includedClipCount: Int = 0,
    val analyzedClipCount: Int = 0,
    val noAudioClipCount: Int = 0,
    val isDemoData: Boolean = false
) {
    /** 时间线高光轨可见标记：总开关开启且落在片段裁剪窗口内。 */
    val visibleTimelineHighlights: List<TimelineSoundHighlight>
        get() = if (!enabled) emptyList() else highlights.filter { it.withinTrim }

    /** 当前生效（开关开启）的全部事件，用于摘要与清单。 */
    val activeEvents: List<SoundHighlightEvent>
        get() = if (!enabled) emptyList() else highlights.map { it.event }

    val summaryLine: String
        get() = if (!enabled) {
            "声音高光打点已关闭：时间线 / 片段不显示标记，且不纳入 AI 粗剪与高光推荐参考（已保存结果保留）"
        } else {
            SoundHighlightCodec.summaryLine(highlights.map { it.event })
        }

    val hasAnyData: Boolean get() = analyzedClipCount > 0 || highlights.isNotEmpty()
}

/**
 * 多机位自动对齐（端侧音频对齐 · 启发式）UI 状态：项目对齐结果、机位标签、当前启用片段与实时重算的机位建议。
 * 对齐结果持久化于 ProjectEntity.multicamAlignJson；机位建议由 [MulticamCutPlanner.suggest] 随对齐 / 偏好 / 手动指定实时重算。
 */
data class MulticamUiState(
    val state: MulticamProjectState = MulticamProjectState(),
    val cameraLabels: Map<Long, String> = emptyMap(),
    val includedClips: List<ClipEntity> = emptyList(),
    val suggestions: MulticamSuggestionResult = MulticamSuggestionResult(),
    val staleCameraCount: Int = 0,
    val isDemoData: Boolean = false,
    val canUndoMulticamSync: Boolean = false
) {
    val isAligned: Boolean get() = state.isAligned
    val clipCount: Int get() = includedClips.size
    val mainCameraClipCount: Int
        get() = includedClips.count { com.cuelens.app.multicam.isMainCameraTag(it.contributorTag) }
    val peerCameraClipCount: Int
        get() = includedClips.count { com.cuelens.app.multicam.isPeerCameraTag(it.contributorTag) }
    /** 既非主机位也非同行伙伴机位的来源（如演示数据）。 */
    val otherSourceClipCount: Int
        get() = (includedClips.size - mainCameraClipCount - peerCameraClipCount).coerceAtLeast(0)
    /** 片段来源分布文案：`主机位 a 段 · 同行伙伴机位 b 段[ · 其他来源 c 段]`。 */
    val clipBreakdown: String
        get() = buildString {
            append("主机位 $mainCameraClipCount 段 · 同行伙伴机位 $peerCameraClipCount 段")
            if (otherSourceClipCount > 0) append(" · 其他来源 $otherSourceClipCount 段")
        }
    val canAlign: Boolean get() = includedClips.size >= 2
    /** 机位列表展示顺序：先按对齐结果中的机位，再追加尚未对齐的启用片段。 */
    val alignedCameraCount: Int get() = state.cameras.count { cam -> includedClips.any { it.id == cam.clipId } }
    val unalignedClipCount: Int get() = (includedClips.size - alignedCameraCount).coerceAtLeast(0)
    /** 刚应用「同步切换到时间线」且可撤销：原参与机位片段已停用，当前启用片段为分段新片段。 */
    val syncCutApplied: Boolean get() = canUndoMulticamSync && staleCameraCount > 0
}

private data class MulticamSyncUndoSnapshot(
    val projectId: Long,
    val previousClips: List<ClipEntity>,
    val insertedClipIds: List<Long>
)

/** 一次多机位对齐中单段片段解码得到的 16kHz 单声道 PCM（仅内存，不落盘）。 */
private class MulticamDecodedClip(
    val clip: ClipEntity,
    val pcm: ShortArray?,
    val failureReason: String,
    val truncated: Boolean
)

/** 从导演笔记 / 缺口报告定位片段的一次性请求（由剪辑台消费后清空）。 */
data class StoryArcLocateRequest(
    val seq: Int,
    val clipId: Long,
    val globalStartMs: Long
)

/** 导演笔记诊断所需的项目级输入快照（纯映射，不含章节）。 */
private data class StoryArcCoreInputs(
    val project: ProjectEntity,
    val slots: List<ShotSlotEntity>,
    val clips: List<ClipEntity>,
    val facts: List<FactCheckEntity>,
    val cues: List<SubtitleCueEntity>
)

/** 桌面小组件快照的当前项目输入（纯映射）。 */
private data class WidgetCoreInputs(
    val project: ProjectEntity?,
    val slots: List<ShotSlotEntity>,
    val clips: List<ClipEntity>,
    val facts: List<FactCheckEntity>,
    val subtitles: List<SubtitleCueEntity>
)

/** 桌面小组件快照的工程库 / 遥测 / 评测 / 外观配置输入（projects 为 null 表示数据库尚未返回，避免冷启动误写空快照）。 */
private data class WidgetContextInputs(
    val projects: List<ProjectEntity>,
    val telemetry: List<TelemetryRecordEntity>,
    val feedback: FeedbackPanelSnapshot,
    val config: VlmConfig
)

/** 桌面小组件快照的章节与校准版本输入。 */
private data class WidgetStoryInputs(
    val chapters: ActiveChapters,
    val calibrationRevision: Int
)

/**
 * 批量导出启动时冻结的同一时间线导出设置快照：
 * 与单画幅导出（[MainViewModel.exportTimelineMp4]）使用同一组参数，保证每个画幅口径一致；
 * 批次进行中修改工程设置不会影响已启动的批次。
 */
/** 时间胶囊草稿创建后的即时快照（用于直接触发导出，避免等待 Room Flow 重新发射）。 */
private data class CapsuleCreationSnapshot(
    val projectId: Long,
    val project: ProjectEntity?,
    val clips: List<ClipEntity>,
    val motionOverlays: List<MotionOverlayEntity>
)

private data class BatchExportSnapshot(
    val projectId: Long,
    val projectTitle: String,
    val clips: List<ClipEntity>,
    val bgmTrack: BgmTrack,
    val customBgmPath: String,
    val colorLut: ColorLutPreset,
    val blurPasserbyFaces: Boolean,
    val motionOverlays: List<MotionOverlayEntity>,
    val sfxEvents: List<SfxEventEntity>,
    val subtitleCues: List<SubtitleCueEntity>,
    val subtitleStyle: SubtitleStylePreset,
    val aiDisclosureEnabled: Boolean,
    val voiceEnhanceDspEnabled: Boolean,
    val sensitiveRedactionEnabled: Boolean,
    val chapterCount: Int,
    val burnSubtitlesAndBadge: Boolean
)

@OptIn(ExperimentalCoroutinesApi::class)
class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val repository = CueRepository(application)
    private val feedbackPreferences = FeedbackPreferences(application)
    private val calibration = feedbackPreferences.calibration()
    private val styleDnaPreferences = StyleDnaPreferences(application)
    private val _styleDnaProfile = MutableStateFlow(styleDnaPreferences.store().computeProfile())
    val styleDnaProfile: StateFlow<StyleDnaProfile> = _styleDnaProfile.asStateFlow()
    private val _styleDnaAppliedBanner = MutableStateFlow<String?>(null)
    val styleDnaAppliedBanner: StateFlow<String?> = _styleDnaAppliedBanner.asStateFlow()

    // 手账路线过场（纯端侧 Canvas + Media3，非生成式模型）
    private val _travelogueProgress = MutableStateFlow<String?>(null)
    val travelogueProgress: StateFlow<String?> = _travelogueProgress.asStateFlow()
    private val _travelogueMessage = MutableStateFlow<String?>(null)
    val travelogueMessage: StateFlow<String?> = _travelogueMessage.asStateFlow()

    // 同行多视角共创（纯端侧规则编排，非 AI 模型）
    private val _isDerivingPerspectives = MutableStateFlow(false)
    val isDerivingPerspectives: StateFlow<Boolean> = _isDerivingPerspectives.asStateFlow()
    private val _perspectiveMessage = MutableStateFlow<String?>(null)
    val perspectiveMessage: StateFlow<String?> = _perspectiveMessage.asStateFlow()
    val voiceCueManager = VoiceCueManager(application)
    private val lanRelayController = LanRelayController(application)

    private val _currentTab = MutableStateFlow(CueTab.PROJECTS)
    val currentTab: StateFlow<CueTab> = _currentTab.asStateFlow()

    private val _activeProjectId = MutableStateFlow<Long?>(null)
    val activeProjectId: StateFlow<Long?> = _activeProjectId.asStateFlow()

    private val _lockedSlotId = MutableStateFlow<Long?>(null)
    val lockedSlotId: StateFlow<Long?> = _lockedSlotId.asStateFlow()

    private val _selectedPreviewClipId = MutableStateFlow<Long?>(null)
    val selectedPreviewClipId: StateFlow<Long?> = _selectedPreviewClipId.asStateFlow()

    private val _vlmConfig = MutableStateFlow(repository.loadVlmConfig())
    val vlmConfig: StateFlow<VlmConfig> = _vlmConfig.asStateFlow()

    private val _liveMetrics = MutableStateFlow(FrameMetrics.empty())
    val liveMetrics: StateFlow<FrameMetrics> = _liveMetrics.asStateFlow()

    private val _lastCapturedClipId = MutableStateFlow<Long?>(null)
    val lastCapturedClipId: StateFlow<Long?> = _lastCapturedClipId.asStateFlow()

    private val _isPlanning = MutableStateFlow(false)
    val isPlanning: StateFlow<Boolean> = _isPlanning.asStateFlow()

    private val _isImporting = MutableStateFlow(false)
    val isImporting: StateFlow<Boolean> = _isImporting.asStateFlow()

    private val _planSummaryNote = MutableStateFlow<String?>(null)
    val planSummaryNote: StateFlow<String?> = _planSummaryNote.asStateFlow()

    /** 最近一次整片离线编排的端侧叙事草稿（分镜/口播要点/字幕文案 + 是否使用端侧小模型的诚实标注）。 */
    private val _edgeNarrativeDraft = MutableStateFlow<EdgeNarrativeDraft?>(null)
    val edgeNarrativeDraft: StateFlow<EdgeNarrativeDraft?> = _edgeNarrativeDraft.asStateFlow()

    private val timelineHistory = TimelineHistoryStack<List<ClipEditSnapshot>>(maxEntries = 20)
    private val _canUndo = MutableStateFlow(false)
    val canUndo: StateFlow<Boolean> = _canUndo.asStateFlow()
    private val _canRedo = MutableStateFlow(false)
    val canRedo: StateFlow<Boolean> = _canRedo.asStateFlow()
    private val _undoCount = MutableStateFlow(0)
    val undoCount: StateFlow<Int> = _undoCount.asStateFlow()
    private val _redoCount = MutableStateFlow(0)
    val redoCount: StateFlow<Int> = _redoCount.asStateFlow()
    private val _historySummaries = MutableStateFlow<List<HistorySummaryItem>>(emptyList())
    val historySummaries: StateFlow<List<HistorySummaryItem>> = _historySummaries.asStateFlow()

    private fun syncHistoryState() {
        _canUndo.value = timelineHistory.canUndo
        _canRedo.value = timelineHistory.canRedo
        _undoCount.value = timelineHistory.undoCount
        _redoCount.value = timelineHistory.redoCount
        _historySummaries.value = timelineHistory.summaries()
    }

    private fun clearUndoHistory() {
        timelineHistory.clear()
        syncHistoryState()
    }

    // 版本切换检查点：记录最近一次切换 / 应用版本前的完整状态（片段快照 + 项目级版本字段），供对比视图「一键回滚」
    private var lastVersionSwitchCheckpoint: VersionCompareLogic.VersionSwitchCheckpoint? = null
    private val _canRollbackVersionSwitch = MutableStateFlow(false)
    val canRollbackVersionSwitch: StateFlow<Boolean> = _canRollbackVersionSwitch.asStateFlow()

    // 口述立场多版本衍生：生成中状态 / 操作提示 / 云端优化中的版本 id / 重新生成序号
    private val _isDerivingStanceVersions = MutableStateFlow(false)
    val isDerivingStanceVersions: StateFlow<Boolean> = _isDerivingStanceVersions.asStateFlow()
    private val _stanceVersionMessage = MutableStateFlow<String?>(null)
    val stanceVersionMessage: StateFlow<String?> = _stanceVersionMessage.asStateFlow()
    private val _optimizingVersionId = MutableStateFlow<Long?>(null)
    val optimizingVersionId: StateFlow<Long?> = _optimizingVersionId.asStateFlow()
    private var stanceDeriveSeed: Int = 0

    private val _lastCutDiff = MutableStateFlow<DirectorCutDiff?>(null)
    val lastCutDiff: StateFlow<DirectorCutDiff?> = _lastCutDiff.asStateFlow()

    private val _agentToolSteps = MutableStateFlow<List<AgentToolStep>>(emptyList())
    val agentToolSteps: StateFlow<List<AgentToolStep>> = _agentToolSteps.asStateFlow()

    private val _agentChatMessages = MutableStateFlow<List<AgentChatMessage>>(emptyList())
    val agentChatMessages: StateFlow<List<AgentChatMessage>> = _agentChatMessages.asStateFlow()

    private val _otioExportPath = MutableStateFlow<String?>(null)
    val otioExportPath: StateFlow<String?> = _otioExportPath.asStateFlow()

    private val _exportStatus = MutableStateFlow<ExportStatus>(ExportStatus.Idle)
    val exportStatus: StateFlow<ExportStatus> = _exportStatus.asStateFlow()

    private val _lanRelayState = MutableStateFlow(LanRelayState())
    val lanRelayState: StateFlow<LanRelayState> = _lanRelayState.asStateFlow()

    private val _activeTranscript = MutableStateFlow<ClipTranscript?>(null)
    val activeTranscript: StateFlow<ClipTranscript?> = _activeTranscript.asStateFlow()

    private val _isTranscribing = MutableStateFlow(false)
    val isTranscribing: StateFlow<Boolean> = _isTranscribing.asStateFlow()

    private val _subtitleExportPath = MutableStateFlow<String?>(null)
    val subtitleExportPath: StateFlow<String?> = _subtitleExportPath.asStateFlow()

    private val _telemetryCsvPath = MutableStateFlow<String?>(null)
    val telemetryCsvPath: StateFlow<String?> = _telemetryCsvPath.asStateFlow()

    // 体验反馈与评测面板：仅存本机、需用户同意；快照通过 StateFlow 发布给 UI
    private val feedbackPanelPreferences = FeedbackPanelPreferences(application)
    private val _feedbackPanel = MutableStateFlow(feedbackPanelPreferences.store().snapshot())
    val feedbackPanel: StateFlow<FeedbackPanelSnapshot> = _feedbackPanel.asStateFlow()
    private val _feedbackExportFiles = MutableStateFlow<List<String>>(emptyList())
    val feedbackExportFiles: StateFlow<List<String>> = _feedbackExportFiles.asStateFlow()
    private val _feedbackPanelMessage = MutableStateFlow<String?>(null)
    val feedbackPanelMessage: StateFlow<String?> = _feedbackPanelMessage.asStateFlow()

    // AI 决策说明：导出文件路径与提示（报告本身由 UI 从真实字段即时生成，不额外持久化）
    private val _aiTransparencyExportFiles = MutableStateFlow<List<String>>(emptyList())
    val aiTransparencyExportFiles: StateFlow<List<String>> = _aiTransparencyExportFiles.asStateFlow()
    private val _aiTransparencyMessage = MutableStateFlow<String?>(null)
    val aiTransparencyMessage: StateFlow<String?> = _aiTransparencyMessage.asStateFlow()

    // 可验证创作回执 / 成片数据护照：回执由 UI 从真实字段 + 本机文件哈希即时构建，这里只保存导出文件与提示
    private val _creationReceiptExportFiles = MutableStateFlow<List<String>>(emptyList())
    val creationReceiptExportFiles: StateFlow<List<String>> = _creationReceiptExportFiles.asStateFlow()
    private val _creationReceiptMessage = MutableStateFlow<String?>(null)
    val creationReceiptMessage: StateFlow<String?> = _creationReceiptMessage.asStateFlow()

    private val _liveDirectorHint = MutableStateFlow<LiveDirectorHint?>(null)
    val liveDirectorHint: StateFlow<LiveDirectorHint?> = _liveDirectorHint.asStateFlow()

    private val _isAnalyzingLiveScene = MutableStateFlow(false)
    val isAnalyzingLiveScene: StateFlow<Boolean> = _isAnalyzingLiveScene.asStateFlow()

    private val _previewRevision = MutableStateFlow(0)
    val previewRevision: StateFlow<Int> = _previewRevision.asStateFlow()

    private val _coverCandidates = MutableStateFlow<List<CoverCandidate>>(emptyList())
    val coverCandidates: StateFlow<List<CoverCandidate>> = _coverCandidates.asStateFlow()

    private val _publishCopyPack = MutableStateFlow<PublishCopyPack?>(null)
    val publishCopyPack: StateFlow<PublishCopyPack?> = _publishCopyPack.asStateFlow()

    private val _isGeneratingPublishPack = MutableStateFlow(false)
    val isGeneratingPublishPack: StateFlow<Boolean> = _isGeneratingPublishPack.asStateFlow()

    private val _coverSavedMessage = MutableStateFlow<String?>(null)
    val coverSavedMessage: StateFlow<String?> = _coverSavedMessage.asStateFlow()

    // 分享回顾长图：候选封面按需抽帧 + 保存相册提示（长图本身由纯逻辑 + 端侧 Canvas 即时渲染）
    private val _isLoadingShareReviewCovers = MutableStateFlow(false)
    val isLoadingShareReviewCovers: StateFlow<Boolean> = _isLoadingShareReviewCovers.asStateFlow()
    private val _shareReviewSavedMessage = MutableStateFlow<String?>(null)
    val shareReviewSavedMessage: StateFlow<String?> = _shareReviewSavedMessage.asStateFlow()

    // 多画幅批量导出：顺序任务队列（逐项进度 / 失败跳过或重试 / 已完成文件不受影响）
    private val _batchExport = MutableStateFlow(BatchExportState())
    val batchExport: StateFlow<BatchExportState> = _batchExport.asStateFlow()
    private var batchExportSnapshot: BatchExportSnapshot? = null
    private var batchRunToken: Int = 0

    private val _isCreatingCreativeClip = MutableStateFlow(false)
    val isCreatingCreativeClip: StateFlow<Boolean> = _isCreatingCreativeClip.asStateFlow()

    private val _calibrationRevision = MutableStateFlow(0)
    private val _isInstallingDemo = MutableStateFlow(false)
    val isInstallingDemo: StateFlow<Boolean> = _isInstallingDemo.asStateFlow()
    private val _isInstallingCapsuleDemo = MutableStateFlow(false)
    val isInstallingCapsuleDemo: StateFlow<Boolean> = _isInstallingCapsuleDemo.asStateFlow()
    private val _isCreatingCapsuleDraft = MutableStateFlow(false)
    val isCreatingCapsuleDraft: StateFlow<Boolean> = _isCreatingCapsuleDraft.asStateFlow()
    private val _feedbackMessage = MutableStateFlow<String?>(null)
    val feedbackMessage: StateFlow<String?> = _feedbackMessage.asStateFlow()

    val activeTimelineVersions: StateFlow<List<TimelineVersionEntity>> = _activeProjectId
        .flatMapLatest { id -> if (id == null) flowOf(emptyList()) else repository.observeTimelineVersions(id) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val telemetryRecords: StateFlow<List<TelemetryRecordEntity>> = repository.observeTelemetryRecords()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val projects: StateFlow<List<ProjectEntity>> = repository.observeProjects()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val allClips: StateFlow<List<ClipEntity>> = repository.observeAllClips()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val activeProject: StateFlow<ProjectEntity?> = _activeProjectId
        .flatMapLatest { id -> if (id == null) flowOf(null) else repository.observeProject(id) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    val activeSlots: StateFlow<List<ShotSlotEntity>> = _activeProjectId
        .flatMapLatest { id -> if (id == null) flowOf(emptyList()) else repository.observeSlots(id) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val activeClips: StateFlow<List<ClipEntity>> = _activeProjectId
        .flatMapLatest { id -> if (id == null) flowOf(emptyList()) else repository.observeClipsForProject(id) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val contributorSummaries: StateFlow<List<ContributorSummary>> = activeClips
        .map { PerspectivePlanner.summarizeContributors(it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val activeFactChecks: StateFlow<List<FactCheckEntity>> = _activeProjectId
        .flatMapLatest { id -> if (id == null) flowOf(emptyList()) else repository.observeFactChecks(id) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val activeMotionOverlays: StateFlow<List<MotionOverlayEntity>> = _activeProjectId
        .flatMapLatest { id -> if (id == null) flowOf(emptyList()) else repository.observeMotionOverlays(id) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val activeSfxEvents: StateFlow<List<SfxEventEntity>> = _activeProjectId
        .flatMapLatest { id -> if (id == null) flowOf(emptyList()) else repository.observeSfxEvents(id) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val activeSubtitleCues: StateFlow<List<SubtitleCueEntity>> = _activeProjectId
        .flatMapLatest { id -> if (id == null) flowOf(emptyList()) else repository.observeSubtitleCues(id) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    /** 仅供桌面小组件快照使用：初始 null 表示 Room 尚未返回，防止冷启动时用空列表覆盖桌面上已有的真实快照。 */
    private val widgetProjects: StateFlow<List<ProjectEntity>?> = repository.observeProjects()
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    // ------------------------------------------------------------------
    // 口述立场推断：仅依据当前项目的片段口述场记 / 字幕 / 事实核对文本离线确定性计算（不联网、不改时间线）
    // ------------------------------------------------------------------

    val stanceReport: StateFlow<StanceReport?> = combine(
        activeProject,
        activeClips,
        activeFactChecks,
        activeSubtitleCues
    ) { project, clips, facts, cues ->
        if (project == null) {
            null
        } else {
            StanceExtractor.extract(StanceInputMapper.toStanceInput(clips, facts, cues))
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    // ------------------------------------------------------------------
    // 自动章节与小标题：持久化于 ProjectEntity.chaptersJson，内存中按当前时间线规范化
    // （首尾对齐成片总时长、片段归属按当前片段重算；时间线变化后不自动改写持久化数据，只提示重新生成）
    // ------------------------------------------------------------------

    private val _isGeneratingChapters = MutableStateFlow(false)
    val isGeneratingChapters: StateFlow<Boolean> = _isGeneratingChapters.asStateFlow()

    private val _chapterMessage = MutableStateFlow<String?>(null)
    val chapterMessage: StateFlow<String?> = _chapterMessage.asStateFlow()

    private val _chapterExportPath = MutableStateFlow<String?>(null)
    val chapterExportPath: StateFlow<String?> = _chapterExportPath.asStateFlow()

    /** 当前章节（含引擎标注）；chaptersStale 表示章节引用的片段已不在时间线中，建议重新生成。 */
    val activeChapters: StateFlow<ActiveChapters> = combine(activeProject, activeClips) { project, clips ->
        val decoded = ChapterCodec.decode(project?.chaptersJson)
        val included = clips.filter { it.includeInEdit }.sortedBy { it.timelineOrder }
        val totalMs = windowsTotalMs(included)
        val normalized = ChapterEditor.normalize(decoded.chapters, totalMs.coerceAtLeast(1L))
        val currentIds = included.map { it.id }.toSet()
        ActiveChapters(
            chapters = if (totalMs > 0L && normalized.isNotEmpty()) {
                ChapterEditor.reassignClips(normalized, chapterInputsFrom(included, emptyList(), emptyList(), emptyList()))
            } else {
                emptyList()
            },
            engineLabel = decoded.engineLabel,
            isCloudRefined = decoded.isCloudRefined,
            isStale = ChapterEditor.isStale(normalized, currentIds),
            isDemoData = project?.isDemoData == true
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), ActiveChapters())

    private fun windowsTotalMs(clips: List<ClipEntity>): Long =
        buildTimelineSegmentWindows(clips).lastOrNull()?.globalEndMs ?: 0L

    // ------------------------------------------------------------------
    // 端侧声音高光打点（启发式 DSP）：片段级 JSON 持久化；开关可关闭；进入剪辑台自动分析一次
    // ------------------------------------------------------------------

    private val _isAnalyzingSoundHighlights = MutableStateFlow(false)
    val isAnalyzingSoundHighlights: StateFlow<Boolean> = _isAnalyzingSoundHighlights.asStateFlow()

    /** 分析进度（已完成片段数 to 总片段数）；未在分析时为 null。 */
    private val _soundHighlightProgress = MutableStateFlow<Pair<Int, Int>?>(null)
    val soundHighlightProgress: StateFlow<Pair<Int, Int>?> = _soundHighlightProgress.asStateFlow()

    private val _soundHighlightMessage = MutableStateFlow<String?>(null)
    val soundHighlightMessage: StateFlow<String?> = _soundHighlightMessage.asStateFlow()

    private val _soundHighlightExportPath = MutableStateFlow<String?>(null)
    val soundHighlightExportPath: StateFlow<String?> = _soundHighlightExportPath.asStateFlow()

    val soundHighlightState: StateFlow<SoundHighlightUiState> = combine(activeClips, _vlmConfig, activeProject) { clips, cfg, project ->
        val included = clips.filter { it.includeInEdit }.sortedBy { it.timelineOrder }
        val highlights = SoundHighlightCodec.mapToTimeline(included, enabled = cfg.soundHighlightEnabled)
        var analyzed = 0
        var noAudio = 0
        included.forEach { c ->
            val st = SoundHighlightCodec.decode(c.audioHighlightsJson)
            if (st.isAnalyzed) analyzed++
            if (st.isAnalyzed && !st.audioAvailable) noAudio++
        }
        SoundHighlightUiState(
            enabled = cfg.soundHighlightEnabled,
            highlights = highlights,
            includedClipCount = included.size,
            analyzedClipCount = analyzed,
            noAudioClipCount = noAudio,
            isDemoData = project?.isDemoData == true
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), SoundHighlightUiState())

    /**
     * 进入剪辑台且总开关开启时调用：仅对「尚未执行过端侧声音分析」的启用片段在后台自动分析（离线、分块）。
     * 已分析过（isAnalyzed=true，含分析结果为 0 个或音轨不可用）的片段不会重复分析；新增片段会在下次触发时自动补齐。
     * 手动「重新分析」则会对全部启用片段重建自动打点（保留手动打点）。
     */
    fun autoAnalyzeSoundHighlightsIfNeeded() {
        if (!_vlmConfig.value.soundHighlightEnabled) return
        if (_isAnalyzingSoundHighlights.value) return
        val included = activeClips.value.filter { it.includeInEdit }.sortedBy { it.timelineOrder }
        if (included.isEmpty()) return
        val pending = included.filter { !SoundHighlightCodec.decode(it.audioHighlightsJson).isAnalyzed }
        if (pending.isEmpty()) return
        launchSoundHighlightAnalysis(pending, autoTriggered = true)
    }

    /** 手动触发「分析 / 重新分析」：保留手动打点，重建自动高光点（端侧离线）。 */
    fun analyzeSoundHighlights() {
        if (_isAnalyzingSoundHighlights.value) return
        if (!_vlmConfig.value.soundHighlightEnabled) {
            _soundHighlightMessage.value = "声音高光打点开关已关闭：请先开启开关再分析"
            return
        }
        val included = activeClips.value
            .filter { it.includeInEdit && it.mediaSourceType != TravelogueEngineInfo.MEDIA_SOURCE_TYPE }
            .sortedBy { it.timelineOrder }
        if (included.isEmpty()) {
            _soundHighlightMessage.value = "当前时间线没有启用的片段，无法进行声音分析"
            return
        }
        launchSoundHighlightAnalysis(included, autoTriggered = false)
    }

    private fun launchSoundHighlightAnalysis(clipsSnapshot: List<ClipEntity>, autoTriggered: Boolean) {
        _isAnalyzingSoundHighlights.value = true
        _soundHighlightMessage.value = if (autoTriggered) {
            "正在后台自动分析 ${clipsSnapshot.size} 段尚未分析的声音（端侧离线，分块处理）…"
        } else null
        _soundHighlightExportPath.value = null
        _soundHighlightProgress.value = 0 to clipsSnapshot.size
        viewModelScope.launch {
            val startedAt = System.currentTimeMillis()
            var autoTotal = 0
            var noAudioCount = 0
            var manualKept = 0
            try {
                clipsSnapshot.forEachIndexed { idx, clip ->
                    _soundHighlightProgress.value = idx to clipsSnapshot.size
                    val latest = repository.getClip(clip.id) ?: clip
                    val state = SoundHighlightAnalyzer.analyzeClip(latest)
                    repository.updateClipAudioHighlights(latest.id, SoundHighlightCodec.encode(state))
                    if (state.audioAvailable) {
                        autoTotal += state.autoEvents.size
                    } else {
                        noAudioCount++
                    }
                    manualKept += state.manualEvents.size
                    _soundHighlightProgress.value = idx + 1 to clipsSnapshot.size
                }
                val elapsed = (System.currentTimeMillis() - startedAt).coerceAtLeast(1L)
                val manualNote = if (manualKept > 0) "，保留手动打点 $manualKept 个" else ""
                _soundHighlightMessage.value = when {
                    noAudioCount == clipsSnapshot.size ->
                        "未检测到可解码音轨（共 ${clipsSnapshot.size} 段，耗时 $elapsed ms）：未生成自动高光点$manualNote，可手动添加"
                    noAudioCount > 0 ->
                        "已分析 ${clipsSnapshot.size} 段（其中 $noAudioCount 段无可用音轨，耗时 $elapsed ms）：新识别 $autoTotal 个高光点$manualNote；规则分仅为启发式把握度，非准确率"
                    else ->
                        "已端侧离线分析 ${clipsSnapshot.size} 段（耗时 $elapsed ms）：新识别 $autoTotal 个声音高光点$manualNote；规则分仅为启发式把握度，非准确率"
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _soundHighlightMessage.value = "声音高光分析失败：${e.message ?: "未知错误"}"
            } finally {
                _isAnalyzingSoundHighlights.value = false
                _soundHighlightProgress.value = null
            }
        }
    }

    /** 手工添加声音高光点：起点相对片段裁剪起点（毫秒），超出范围自动夹取到当前裁剪窗口内。 */
    fun addManualSoundHighlight(
        clipId: Long,
        type: SoundEventType,
        offsetFromTrimStartMs: Long,
        durationMs: Long,
        note: String
    ) {
        if (_isAnalyzingSoundHighlights.value) {
            _soundHighlightMessage.value = "正在分析声音高光，请稍候再手动添加"
            return
        }
        viewModelScope.launch {
            val clip = repository.getClip(clipId) ?: return@launch
            val state = SoundHighlightCodec.decode(clip.audioHighlightsJson)
            val now = System.currentTimeMillis()
            val seq = state.manualEvents.size + 1
            val event = SoundHighlightCodec.buildManualEvent(clip, type, offsetFromTrimStartMs, durationMs, note, now, seq)
            val next = SoundHighlightCodec.addManual(state, event)
            repository.updateClipAudioHighlights(clipId, SoundHighlightCodec.encode(next))
            _soundHighlightExportPath.value = null
            _soundHighlightMessage.value =
                "已手动添加「${type.displayName}」高光点（原片 ${formatEventTime(event.startMs)}–${formatEventTime(event.endMs)}）"
        }
    }

    /** 手工删除任意声音高光点（自动 / 手动均可）。 */
    fun removeSoundHighlight(clipId: Long, eventId: String) {
        if (_isAnalyzingSoundHighlights.value) {
            _soundHighlightMessage.value = "正在分析声音高光，请稍候再编辑"
            return
        }
        viewModelScope.launch {
            val clip = repository.getClip(clipId) ?: return@launch
            val state = SoundHighlightCodec.decode(clip.audioHighlightsJson)
            val target = state.events.firstOrNull { it.id == eventId } ?: return@launch
            val next = SoundHighlightCodec.removeEvent(state, eventId)
            repository.updateClipAudioHighlights(clipId, SoundHighlightCodec.encode(next))
            _soundHighlightExportPath.value = null
            _soundHighlightMessage.value =
                "已删除高光点「${target.type.displayName}」（${formatEventTime(target.startMs)}–${formatEventTime(target.endMs)}）"
        }
    }

    /** 仅清除自动识别的高光点，保留全部手动打点。 */
    fun clearAutoSoundHighlights() {
        if (_isAnalyzingSoundHighlights.value) return
        val included = activeClips.value.filter { it.includeInEdit }.sortedBy { it.timelineOrder }
        viewModelScope.launch {
            var removed = 0
            included.forEach { c ->
                val latest = repository.getClip(c.id) ?: return@forEach
                val state = SoundHighlightCodec.decode(latest.audioHighlightsJson)
                val next = SoundHighlightCodec.clearAuto(state)
                if (next != state) {
                    removed += state.autoEvents.size
                    repository.updateClipAudioHighlights(latest.id, SoundHighlightCodec.encode(next))
                }
            }
            _soundHighlightExportPath.value = null
            _soundHighlightMessage.value = if (removed > 0) {
                "已清除 $removed 个自动识别的高光点（保留手动打点；可点「重新分析」重建）"
            } else {
                "当前没有自动识别的高光点可清除"
            }
        }
    }

    fun dismissSoundHighlightMessage() {
        _soundHighlightMessage.value = null
    }

    /** 导出当前时间线的端侧声音高光清单（.txt，写到 Documents/CueLens，与章节时间戳导出同目录）。 */
    fun exportSoundHighlightList() {
        val project = activeProject.value ?: return
        val cfg = _vlmConfig.value
        val included = activeClips.value.filter { it.includeInEdit }.sortedBy { it.timelineOrder }
        val timeline = SoundHighlightCodec.mapToTimeline(included, enabled = true)
        if (timeline.none { it.withinTrim }) {
            _soundHighlightMessage.value = "尚无可导出的生效高光点：请先执行端侧分析或手动添加"
            return
        }
        val text = SoundHighlightCodec.buildExportText(
            projectTitle = project.title,
            timeline = timeline,
            enabled = cfg.soundHighlightEnabled,
            isDemoData = project.isDemoData
        )
        viewModelScope.launch(Dispatchers.IO) {
            val outDir = File(getApplication<Application>().getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS), "CueLens")
            if (!outDir.exists()) outDir.mkdirs()
            val safeName = project.title.replace(Regex("[^a-zA-Z0-9_\\-\\u4e00-\\u9fa5]"), "_").take(20).ifBlank { "cuelens" }
            val file = File(outDir, "cuelens_sound_highlights_${safeName}_${System.currentTimeMillis()}.txt")
            file.writeText(text, Charsets.UTF_8)
            _soundHighlightExportPath.value = file.absolutePath
            _soundHighlightMessage.value = "已导出声音高光清单（${timeline.count { it.withinTrim }} 个生效高光点）"
        }
    }

    // ------------------------------------------------------------------
    // 多机位自动对齐（端侧音频对齐 · 启发式）：持久化于 ProjectEntity.multicamAlignJson
    // ------------------------------------------------------------------

    private val _isAligningMulticam = MutableStateFlow(false)
    val isAligningMulticam: StateFlow<Boolean> = _isAligningMulticam.asStateFlow()

    /** 对齐进度（已完成 to 总数；解码阶段与逐机位互相关阶段共用，未运行时为 null）。 */
    private val _multicamProgress = MutableStateFlow<Pair<Int, Int>?>(null)
    val multicamProgress: StateFlow<Pair<Int, Int>?> = _multicamProgress.asStateFlow()

    private val _multicamMessage = MutableStateFlow<String?>(null)
    val multicamMessage: StateFlow<String?> = _multicamMessage.asStateFlow()

    /** 对齐结果 / 手动操作 / 同步切换快照变化时自增，驱动 [multicamState] 重新计算。 */
    private val _multicamRevision = MutableStateFlow(0)
    private var multicamUndoSnapshot: MulticamSyncUndoSnapshot? = null

    val multicamState: StateFlow<MulticamUiState> = combine(activeProject, activeClips, _multicamRevision) { project, clips, _ ->
        val state = MulticamCodec.decodeFromProject(project)
        val included = clips.filter { it.includeInEdit }.sortedBy { it.timelineOrder }
        val includedIds = included.map { it.id }.toSet()
        val labels = buildCameraLabels(state.cameras)
        val plannerCameras = if (state.isAligned) MulticamCutPlanner.plannerCameras(state, clips) else emptyList()
        val suggestions = if (state.isAligned && plannerCameras.isNotEmpty()) {
            MulticamCutPlanner.suggest(plannerCameras, state.anchorClipId, state.pins)
        } else {
            MulticamSuggestionResult()
        }
        MulticamUiState(
            state = state,
            cameraLabels = labels,
            includedClips = included,
            suggestions = suggestions,
            staleCameraCount = if (state.isAligned) state.cameras.count { it.clipId !in includedIds } else 0,
            isDemoData = project?.isDemoData == true,
            canUndoMulticamSync = project != null && multicamUndoSnapshot?.projectId == project.id
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), MulticamUiState())

    fun dismissMulticamMessage() {
        _multicamMessage.value = null
    }

    /**
     * 一键对齐：对当前时间线全部「已启用」片段做端侧音频对齐（16kHz 单声道解码 → 包络互相关 + 拍板声配对 + 局部波形微调）。
     * - 基准机位：优先沿用上次基准（仍启用且音轨可用），否则取首个有可用音轨的主机位 / 任意机位；
     * - 自动估算刷新全部机位的 autoOffsetMs / autoConfidence / 证据；用户手动微调过的采用偏移保持不变（尊重手动选择）；
     * - 音频只在内存中处理，不上传、不落盘；结果保存到 ProjectEntity.multicamAlignJson 并记录端侧遥测。
     */
    fun alignMulticam() {
        if (_isAligningMulticam.value) return
        val projectId = _activeProjectId.value
        if (projectId == null) {
            _multicamMessage.value = "请先选择项目"
            return
        }
        val included = activeClips.value.filter { it.includeInEdit }.sortedBy { it.timelineOrder }
        if (included.size < 2) {
            _multicamMessage.value = "多机位对齐至少需要 2 段已启用片段（当前 ${included.size} 段）；可先用「接力」把同行伙伴机位素材传回本机"
            return
        }
        val existing = MulticamCodec.decode(activeProject.value?.multicamAlignJson)
        _isAligningMulticam.value = true
        _multicamMessage.value = null
        _multicamProgress.value = 0 to included.size
        viewModelScope.launch {
            val startedAt = System.currentTimeMillis()
            var rawBytes = 0L
            try {
                // 1) 逐段解码 16kHz 单声道 PCM（IO 线程；仅内存）
                val decoded = ArrayList<MulticamDecodedClip>(included.size)
                included.forEachIndexed { idx, clip ->
                    _multicamProgress.value = idx to included.size
                    val file = File(clip.filePath)
                    rawBytes += withContext(Dispatchers.IO) { runCatching { file.length() }.getOrDefault(0L) }
                    val res = withContext(Dispatchers.IO) { MulticamAudioExtractor.extractMono16k(file) }
                    decoded.add(
                        MulticamDecodedClip(
                            clip = clip,
                            pcm = res.audio?.samples16k,
                            failureReason = if (res.isSuccess) "" else res.message,
                            truncated = res.audio?.truncated == true
                        )
                    )
                    _multicamProgress.value = (idx + 1) to included.size
                }
                val truncatedAny = decoded.any { it.truncated }

                // 2) 选择基准机位
                val audioClips = decoded.filter { it.pcm != null }
                val previousAnchorId = existing.anchorClipId.takeIf { id -> decoded.any { it.clip.id == id } }
                val anchor = decoded.firstOrNull { it.clip.id == previousAnchorId && it.pcm != null }
                    ?: audioClips.firstOrNull { it.clip.contributorTag.trim() == MulticamEngineInfo.MAIN_CAMERA_TAG }
                    ?: audioClips.firstOrNull()
                    ?: decoded.first()
                val anchorTag = anchor.clip.contributorTag.trim().ifBlank { MulticamEngineInfo.MAIN_CAMERA_TAG }
                val anchorLabel = buildCameraLabels(
                    decoded.map { c ->
                        com.cuelens.app.multicam.MulticamCamera(clipId = c.clip.id, contributorTag = c.clip.contributorTag)
                    }
                )[anchor.clip.id] ?: anchorTag

                // 3) 逐机位对齐（CPU 密集 → Dispatchers.Default）
                val alignedAtMs = System.currentTimeMillis()
                val inputs = withContext(Dispatchers.Default) {
                    val config = MulticamAlignerConfig()
                    val anchorFeatures = anchor.pcm?.let {
                        MulticamAudioAligner.extractFeatures(it, keepPcm = config.enableWaveformRefine, config = config)
                    }
                    val result = ArrayList<MulticamAutoInput>(decoded.size)
                    decoded.forEachIndexed { idx, d ->
                        _multicamProgress.value = idx to decoded.size
                        val estimate: MulticamAlignEstimate? = when {
                            d.clip.id == anchor.clip.id -> MulticamAlignEstimate(
                                valid = true,
                                offsetMs = 0L,
                                preciseOffsetMs = 0.0,
                                confidence = 1f,
                                status = MulticamAlignmentStatus.ALIGNED,
                                audioAvailable = d.pcm != null,
                                peakScore = 1f,
                                peakMargin = 0f,
                                peakToSidelobe = 0f,
                                overlapMs = 0L,
                                clapMatched = 0,
                                clapTotal = 0,
                                clapSupported = false,
                                clapConflict = false,
                                waveformRefined = false,
                                waveformCorr = 0f,
                                reason = if (d.pcm == null) d.failureReason else "",
                                evidence = ""
                            )
                            d.pcm == null -> null
                            anchorFeatures == null -> null
                            else -> {
                                val candFeatures = MulticamAudioAligner.extractFeatures(
                                    d.pcm,
                                    keepPcm = config.enableWaveformRefine,
                                    config = config
                                )
                                MulticamAudioAligner.align(anchorFeatures, candFeatures, config)
                            }
                        }
                        val failure = when {
                            d.pcm == null -> d.failureReason
                            d.clip.id != anchor.clip.id && anchorFeatures == null ->
                                "基准机位「$anchorLabel」无可用音轨，无法计算互相关；可改选含音轨的机位为基准，或手动输入偏移"
                            else -> ""
                        }
                        result.add(
                            MulticamAutoInput(
                                clipId = d.clip.id,
                                contributorTag = d.clip.contributorTag,
                                clipDurationMs = d.clip.durationMs,
                                estimate = estimate,
                                decodeFailureReason = failure
                            )
                        )
                        _multicamProgress.value = (idx + 1) to decoded.size
                    }
                    result
                }

                // 4) 合并自动结果（保留手动微调采用值与机位偏好）并持久化
                val next = MulticamCodec.mergeAutoAlignment(
                    existing = existing,
                    anchorClipId = anchor.clip.id,
                    alignedAtMs = alignedAtMs,
                    inputs = inputs,
                    engineLabel = MulticamEngineInfo.ENGINE_LABEL
                )
                repository.updateProjectMulticamAlign(projectId, MulticamCodec.encode(next))
                multicamUndoSnapshot = null
                _multicamRevision.value = _multicamRevision.value + 1

                val elapsed = (System.currentTimeMillis() - startedAt).coerceAtLeast(1L)
                runCatching {
                    repository.recordTelemetry(
                        projectId = projectId,
                        taskType = MulticamEngineInfo.TELEMETRY_TASK_ALIGN,
                        engineLabel = MulticamEngineInfo.TELEMETRY_ENGINE,
                        rawVideoBytes = rawBytes,
                        cloudPayloadBytes = 0L,
                        edgeLatencyMs = elapsed,
                        cloudLatencyMs = 0L,
                        toolStepsCount = inputs.size,
                        note = "端侧音频对齐 ${inputs.size} 个机位（基准 $anchorLabel）：已对齐 ${next.autoAlignedCount}，置信度偏低 ${next.lowConfidenceCount}，不可用 ${next.unavailableCount}"
                    )
                }
                val truncatedNote = if (truncatedAny) "；含超过 180 秒的片段，仅分析前 180 秒" else ""
                val manualKept = next.manualAdjustedCount
                val manualNote = if (manualKept > 0) "；保留 $manualKept 个手动微调值" else ""
                _multicamMessage.value = if (next.autoAlignedCount == 0) {
                    "已完成端侧音频检测（共 ${inputs.size} 段，耗时 $elapsed ms$truncatedNote）：未检测到可解码音轨或未找到可靠对齐，未生成自动偏移$manualNote。" +
                        "${next.summaryLine()}。可手动输入偏移，或换用含音轨的素材后重试。"
                } else {
                    "已端侧对齐 ${next.autoAlignedCount} 个机位（共 ${inputs.size} 段，含基准「$anchorLabel」，耗时 $elapsed ms$truncatedNote）：" +
                        "${next.summaryLine()}$manualNote。置信度为启发式规则分，不是准确率；低置信度或失败时可手动微调偏移确认。"
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _multicamMessage.value = "多机位音频对齐失败：${e.message ?: "未知错误"}"
            } finally {
                _isAligningMulticam.value = false
                _multicamProgress.value = null
            }
        }
    }

    /** 以事务方式更新多机位对齐状态（手动微调 / 基准切换 / 机位偏好 / 手动指定机位）。 */
    private fun updateMulticamState(
        transform: (MulticamProjectState) -> MulticamProjectState,
        message: (before: MulticamProjectState, after: MulticamProjectState) -> String? = { _, _ -> null }
    ) {
        if (_isAligningMulticam.value) {
            _multicamMessage.value = "正在对齐音频，请稍候再调整"
            return
        }
        val projectId = _activeProjectId.value ?: return
        viewModelScope.launch {
            val project = repository.getProject(projectId) ?: return@launch
            val before = MulticamCodec.decode(project.multicamAlignJson)
            val after = transform(before)
            if (after == before) return@launch
            repository.updateProjectMulticamAlign(projectId, MulticamCodec.encode(after))
            message(before, after)?.let { _multicamMessage.value = it }
        }
    }

    private fun camLabel(state: MulticamProjectState, clipId: Long): String =
        buildCameraLabels(state.cameras)[clipId] ?: state.camera(clipId)?.contributorTag ?: "机位"

    /** 手动微调偏移（±10ms / ±100ms / ±500ms 步进），保留自动估算值供对照。 */
    fun adjustMulticamOffset(clipId: Long, deltaMs: Long) {
        if (deltaMs == 0L) return
        updateMulticamState(
            transform = { MulticamCodec.adjustOffset(it, clipId, deltaMs) },
            message = { _, after ->
                val cam = after.camera(clipId) ?: return@updateMulticamState null
                "已将「${camLabel(after, clipId)}」偏移手动微调为 ${formatOffsetSeconds(cam.offsetMs)}" +
                    "（自动估算 ${formatOffsetSeconds(cam.autoOffsetMs)}；手动值在下次一键对齐时保留）"
            }
        )
    }

    /** 手动输入精确偏移（毫秒）。 */
    fun setMulticamOffset(clipId: Long, offsetMs: Long) {
        updateMulticamState(
            transform = { MulticamCodec.setOffset(it, clipId, offsetMs) },
            message = { _, after ->
                val cam = after.camera(clipId) ?: return@updateMulticamState null
                "已将「${camLabel(after, clipId)}」偏移设为 ${formatOffsetSeconds(cam.offsetMs)}（${cam.offsetMs} ms，手动微调）"
            }
        )
    }

    /** 恢复某机位的自动估算偏移。 */
    fun resetMulticamOffset(clipId: Long) {
        updateMulticamState(
            transform = { MulticamCodec.resetOffset(it, clipId) },
            message = { _, after ->
                val cam = after.camera(clipId) ?: return@updateMulticamState null
                "已将「${camLabel(after, clipId)}」恢复为自动估算偏移 ${formatOffsetSeconds(cam.offsetMs)}" +
                    "（置信度 ${MulticamEngineInfo.confidenceText(cam.confidence)}）"
            }
        )
    }

    /** 切换基准机位（所有偏移整体平移，不重新解码）。 */
    fun setMulticamAnchor(clipId: Long) {
        updateMulticamState(
            transform = { MulticamCodec.reanchor(it, clipId) },
            message = { before, after ->
                if (after.anchorClipId != clipId) return@updateMulticamState null
                val oldLabel = camLabel(before, before.anchorClipId)
                "已将基准机位由「$oldLabel」切换为「${camLabel(after, clipId)}」，全部机位偏移与机位建议已整体平移重算"
            }
        )
    }

    /** 设置机位在建议中的偏好（自动 / 优先 / 不参与）。 */
    fun setMulticamPreference(clipId: Long, preference: MulticamCameraPreference) {
        updateMulticamState(
            transform = { MulticamCodec.setPreference(it, clipId, preference) },
            message = { _, after ->
                val cam = after.camera(clipId) ?: return@updateMulticamState null
                "机位「${camLabel(after, clipId)}」在机位建议中已设为「${preference.displayName}」：${preference.hint}"
            }
        )
    }

    /** 手动指定某时间段的机位（尊重用户手动选择，优先于自动建议）。 */
    fun setMulticamPin(startMs: Long, endMs: Long, clipId: Long) {
        updateMulticamState(
            transform = { MulticamCodec.setPin(it, startMs, endMs, clipId) },
            message = { _, after ->
                "已将 ${formatTimelineTime(startMs)}–${formatTimelineTime(endMs)} 手动指定为「${camLabel(after, clipId)}」（手动选择优先于自动建议）"
            }
        )
    }

    /** 清除与指定时间段重叠的手动指定机位，恢复自动建议。 */
    fun clearMulticamPin(startMs: Long, endMs: Long) {
        updateMulticamState(
            transform = { MulticamCodec.clearPinRange(it, startMs, endMs) },
            message = { _, _ ->
                "已恢复 ${formatTimelineTime(startMs)}–${formatTimelineTime(endMs)} 的自动机位建议"
            }
        )
    }

    fun clearAllMulticamPins() {
        updateMulticamState(
            transform = { MulticamCodec.clearAllPins(it) },
            message = { before, _ -> if (before.pins.isNotEmpty()) "已清除全部 ${before.pins.size} 处手动指定机位，恢复自动机位建议" else null }
        )
    }

    /**
     * 同步切换到时间线：按当前机位建议（含手动指定机位）重建分段序列。
     * 尊重用户手动选择：存在用户锁定（userLocked）的参与机位时拒绝自动改写；应用前保存完整片段快照以支持撤销。
     */
    fun applyMulticamSyncCut() {
        if (_isAligningMulticam.value) {
            _multicamMessage.value = "正在对齐音频，请稍候再同步切换"
            return
        }
        val projectId = _activeProjectId.value ?: return
        val clipsSnapshot = activeClips.value
        val project = activeProject.value ?: return
        val state = MulticamCodec.decode(project.multicamAlignJson)
        if (!state.isAligned) {
            _multicamMessage.value = "尚未对齐：请先点「一键对齐」生成机位偏移"
            return
        }
        val plannerCameras = MulticamCutPlanner.plannerCameras(state, clipsSnapshot)
        val suggestions = MulticamCutPlanner.suggest(plannerCameras, state.anchorClipId, state.pins)
        if (!suggestions.isUsable) {
            _multicamMessage.value = "当前没有可应用的机位建议：${suggestions.warnings.firstOrNull() ?: "请检查对齐结果与机位偏好"}"
            return
        }
        if (suggestions.hasLockedCameras) {
            _multicamMessage.value = "存在用户锁定的机位片段：为尊重手动选择，未自动改写时间线；请先在时间线解锁对应片段再同步切换"
            return
        }
        val participating = state.cameras.map { it.clipId }.toSet()
        val rewrite = MulticamCutPlanner.buildTimelineRewrite(clipsSnapshot, suggestions.segments, participating, state.anchorClipId)
        if (rewrite == null) {
            _multicamMessage.value = "无法生成同步切换方案：机位建议为空或分段过短（< 200ms）"
            return
        }
        viewModelScope.launch {
            try {
                val inserted = repository.applyMulticamSyncRewrite(projectId, rewrite)
                multicamUndoSnapshot = MulticamSyncUndoSnapshot(projectId, clipsSnapshot, inserted)
                _multicamRevision.value = _multicamRevision.value + 1
                inserted.firstOrNull()?.let { _selectedPreviewClipId.value = it }
                runCatching {
                    repository.recordTelemetry(
                        projectId = projectId,
                        taskType = MulticamEngineInfo.TELEMETRY_TASK_SYNC,
                        engineLabel = MulticamEngineInfo.TELEMETRY_ENGINE,
                        rawVideoBytes = 0L,
                        cloudPayloadBytes = 0L,
                        edgeLatencyMs = 0L,
                        cloudLatencyMs = 0L,
                        toolStepsCount = rewrite.inserts.size,
                        note = "按机位建议同步切换 ${suggestions.segments.size} 段（${suggestions.switchCount} 次切换）：停用原机位 ${rewrite.deactivatedCount} 段，顺延其它片段 ${rewrite.preservedOtherCount} 段"
                    )
                }
                val otherNote = if (rewrite.preservedOtherCount > 0) "；其余 ${rewrite.preservedOtherCount} 段非多机位片段已顺延到多机位序列之后" else ""
                _multicamMessage.value = "已按机位建议同步切换时间线：${suggestions.segments.size} 段、${suggestions.switchCount} 次机位切换，原机位片段已停用并保留（可撤销）$otherNote。" +
                    "分段按 1.0x 原速、无转场重建，请预览确认；手动指定机位 ${suggestions.manualChoiceCount} 处已保留。"
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _multicamMessage.value = "同步切换失败：${e.message ?: "未知错误"}"
            }
        }
    }

    /** 撤销最近一次「同步切换到时间线」，恢复应用前的全部片段与字幕。 */
    fun undoMulticamSyncCut() {
        val snap = multicamUndoSnapshot ?: return
        if (snap.projectId != _activeProjectId.value) {
            multicamUndoSnapshot = null
            _multicamRevision.value = _multicamRevision.value + 1
            _multicamMessage.value = "同步切换撤销记录属于其他项目，已失效"
            return
        }
        multicamUndoSnapshot = null
        viewModelScope.launch {
            try {
                repository.undoMulticamSyncRewrite(snap.projectId, snap.previousClips, snap.insertedClipIds)
                _selectedPreviewClipId.value = snap.previousClips.firstOrNull { it.includeInEdit }?.id
                _multicamMessage.value = "已撤销多机位同步切换，恢复应用前的时间线（${snap.previousClips.count { it.includeInEdit }} 段启用片段）"
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _multicamMessage.value = "撤销同步切换失败：${e.message ?: "未知错误"}"
            } finally {
                _multicamRevision.value = _multicamRevision.value + 1
            }
        }
    }

    /** 把当前工程映射为故事弧引擎的纯输入（成片起止与导出器 / 章节口径一致；不传任何文件路径）。 */
    private fun storyArcInputFrom(
        project: ProjectEntity,
        clips: List<ClipEntity>,
        slots: List<ShotSlotEntity>,
        facts: List<FactCheckEntity>,
        cues: List<SubtitleCueEntity>,
        chapters: List<StoryChapter>,
        chaptersStale: Boolean,
        motionCount: Int,
        sfxCount: Int
    ): StoryArcInput {
        val included = clips.filter { it.includeInEdit }.sortedBy { it.timelineOrder }
        val windows = buildTimelineSegmentWindows(included)
        val slotsById = slots.associateBy { it.id }
        val cuesByClip = cues.groupBy { it.clipId }
        val clipInputs = windows.mapIndexed { idx, w ->
            val clip = w.clip
            val cueText = cuesByClip[clip.id].orEmpty().sortedBy { it.startMs }
                .joinToString("，") { it.textZh.ifBlank { it.textEn } }
                .trim()
            StoryArcClipInput(
                clipId = clip.id,
                orderIndex = idx,
                shotType = ShotType.fromNameSafe(clip.userShotType ?: clip.shotType),
                slotId = clip.slotId,
                slotTitle = clip.slotId?.let { slotsById[it]?.title }.orEmpty(),
                startMs = w.globalStartMs,
                endMs = w.globalEndMs,
                voiceNote = clip.voiceNote.trim(),
                subtitleText = cueText.ifBlank { clip.subtitleDraft.trim() },
                entersWithTransition = ClipTransition.fromNameSafe(clip.transitionType) != ClipTransition.NONE,
                usable = isClipUsableForStoryArc(clip)
            )
        }
        val slotInputs = slots.sortedBy { it.orderIndex }.map { slot ->
            StoryArcSlotInput(
                slotId = slot.id,
                orderIndex = slot.orderIndex,
                title = slot.title,
                shotType = ShotType.fromNameSafe(slot.shotType),
                guidance = slot.guidance
            )
        }
        val factInputs = facts.map { f ->
            StoryArcFactInput(
                category = FactCategory.fromNameSafe(f.category),
                label = f.label,
                valueText = f.valueText,
                sourceClipId = f.sourceClipId,
                visualClipId = f.conflictVisualClipId,
                sourceType = f.sourceType,
                verified = f.verified,
                conflictState = FactConflictState.fromNameSafe(f.conflictState)
            )
        }
        val bgmTrack = BgmTrack.fromNameSafe(project.bgmTrack)
        val hasCustomBgm = project.customBgmPath.isNotBlank()
        val hasBgm = bgmTrack != BgmTrack.NONE || hasCustomBgm
        val bgmLabel = when {
            hasCustomBgm -> project.customBgmName.ifBlank { "自定义配乐" }
            bgmTrack != BgmTrack.NONE -> bgmTrack.displayName
            else -> ""
        }
        return StoryArcInput(
            clips = clipInputs,
            slots = slotInputs,
            facts = factInputs,
            chapters = chapters,
            chaptersStale = chaptersStale,
            style = NarrativeStyle.fromNameSafe(project.narrativeStyle),
            hasBgm = hasBgm,
            bgmLabel = bgmLabel,
            sfxCount = sfxCount,
            motionCount = motionCount,
            isDemoData = project.isDemoData
        )
    }

    /** 可用镜头口径与拍后缺口报告一致：用户标 GOOD 可用 / NEEDS_RETAKE 不可用，未标时按三项画质分判定。 */
    private fun isClipUsableForStoryArc(clip: ClipEntity): Boolean = when (
        QualityLabel.entries.firstOrNull { it.name == clip.userQualityLabel }
    ) {
        QualityLabel.GOOD -> true
        QualityLabel.NEEDS_RETAKE -> false
        null -> clip.sharpnessScore >= 38 && clip.stabilityScore >= 42 && clip.exposureScore >= 35
    }

    val postShootGapReport: StateFlow<PostShootGapReport?> = combine(
        activeProject,
        activeSlots,
        activeClips,
        _calibrationRevision
    ) { project, slots, clips, _ ->
        project?.let {
            PostShootGapReportBuilder.build(
                projectId = it.id,
                projectTitle = it.title,
                slots = slots,
                clips = clips,
                calibration = calibration,
                isDemoData = it.isDemoData
            )
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    // ------------------------------------------------------------------
    // 导演笔记 · 叙事结构（故事弧）诊断：纯端侧确定性启发式，随启用片段 / 槽位 / 口述字幕 / 事实 / 章节实时重算；
    // 不调用大模型、不联网、不改动时间线（只输出评分与可定位 / 可补拍的建议）
    // ------------------------------------------------------------------

    private val storyArcCoreInputs = combine(
        activeProject,
        activeSlots,
        activeClips,
        activeFactChecks,
        activeSubtitleCues
    ) { project, slots, clips, facts, cues ->
        if (project == null) null else StoryArcCoreInputs(project, slots, clips, facts, cues)
    }

    private val storyArcMediaCounts = combine(activeMotionOverlays, activeSfxEvents) { motions, sfx ->
        motions.size to sfx.size
    }

    val storyArcReport: StateFlow<StoryArcReport?> = combine(
        storyArcCoreInputs,
        storyArcMediaCounts,
        activeChapters
    ) { core, media, chapters ->
        core?.let {
            StoryArcEngine.analyze(
                storyArcInputFrom(
                    project = it.project,
                    clips = it.clips,
                    slots = it.slots,
                    facts = it.facts,
                    cues = it.cues,
                    chapters = chapters.chapters,
                    chaptersStale = chapters.isStale,
                    motionCount = media.first,
                    sfxCount = media.second
                )
            )
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    private val _storyArcLocate = MutableStateFlow<StoryArcLocateRequest?>(null)
    val storyArcLocate: StateFlow<StoryArcLocateRequest?> = _storyArcLocate.asStateFlow()
    private var storyArcLocateSeq: Int = 0

    val gapRadarState: StateFlow<GapRadarState> = combine(
        activeSlots,
        activeClips,
        _liveMetrics,
        _calibrationRevision
    ) { slots, clips, metrics, _ ->
        val state = ShotGapEngine.evaluate(slots, clips, metrics, calibration)
        if (_currentTab.value == CueTab.CAMERA) {
            voiceCueManager.speakHintThrottled(
                state.qualityAlert ?: state.radarMessage,
                _vlmConfig.value.earphoneHintsEnabled
            )
        }
        state
    }.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5000),
        ShotGapEngine.evaluate(emptyList(), emptyList(), null)
    )

    init {
        viewModelScope.launch {
            projects.collect { list ->
                if (_activeProjectId.value == null && list.isNotEmpty()) {
                    _activeProjectId.value = list.first().id
                }
            }
        }
        // 桌面小组件统一快照：把当前项目、缺口、事实核对、章节/摘录、最近成片、遥测与评测摘要汇成一份 JSON，
        // 5 款小组件只读这一份快照；所有数据来自真实 Room / StateFlow，不联网、不编造。
        viewModelScope.launch {
            val coreFlow = combine(
                activeProject,
                activeSlots,
                activeClips,
                activeFactChecks,
                activeSubtitleCues
            ) { project, slots, clips, facts, subtitles ->
                WidgetCoreInputs(project, slots, clips, facts, subtitles)
            }
            val contextFlow = combine(
                widgetProjects,
                telemetryRecords,
                feedbackPanel,
                _vlmConfig
            ) { loadedProjects, telemetry, feedback, config ->
                if (loadedProjects == null) {
                    null
                } else {
                    WidgetContextInputs(loadedProjects, telemetry, feedback, config)
                }
            }
            val storyFlow = combine(activeChapters, _calibrationRevision) { chapters, _ ->
                WidgetStoryInputs(chapters, _calibrationRevision.value)
            }
            combine(coreFlow, contextFlow, storyFlow) { core, context, story ->
                if (context == null) return@combine null
                // 数据库已返回工程但当前项目仍在切换：等 activeProject 就绪后再写入，避免冷启动误写空快照。
                if (core.project == null && context.projects.isNotEmpty()) return@combine null
                val includedClips = core.clips.filter { it.includeInEdit }.sortedBy { it.timelineOrder }
                WidgetSnapshotFactory.build(
                    WidgetSnapshotInput(
                        project = core.project,
                        slots = core.slots,
                        clips = core.clips,
                        facts = core.facts,
                        subtitles = core.subtitles,
                        chapters = story.chapters.chapters,
                        chaptersStale = story.chapters.isStale,
                        chapterSourceLabel = story.chapters.sourceLabel,
                        timelineDurationMs = windowsTotalMs(includedClips),
                        allProjects = context.projects,
                        telemetry = context.telemetry,
                        feedback = context.feedback,
                        appThemeMode = context.config.themeMode,
                        hasApiKey = context.config.hasValidKey,
                        calibration = calibration,
                        nowMs = System.currentTimeMillis()
                    )
                )
            }.collect { snapshot ->
                if (snapshot != null) {
                    CueLensWidgetUpdater.syncWidgetSnapshot(getApplication(), snapshot)
                }
            }
        }
    }

    fun installDemoProject(openEditor: Boolean = true) {
        if (_isInstallingDemo.value) return
        viewModelScope.launch {
            _isInstallingDemo.value = true
            try {
                val projectId = withContext(Dispatchers.IO) { DemoProjectInstaller.install(getApplication()) }
                selectProject(projectId, if (openEditor) CueTab.EDIT else CueTab.PROJECTS)
                _planSummaryNote.value = "演示数据已载入：可点击「离线编排」→ 核对事实 → 导出，无需 API Key。"
            } catch (e: Exception) {
                _feedbackMessage.value = "演示数据生成失败：${e.message ?: "请稍后重试"}；你仍可新建真实项目。"
            } finally {
                _isInstallingDemo.value = false
            }
        }
    }

    /**
     * 时间胶囊面板的「载入演示时间胶囊素材」：复用已生成演示视频，新增 1 个明确标注「演示数据」的历史素材工程，
     * 让用户无 Key 离线体验 去年今日 / 本学期回顾 / 同店二刷 / 旅行重温。仅在用户主动点击时调用。
     */
    fun installTimeCapsuleDemo() {
        if (_isInstallingCapsuleDemo.value) return
        viewModelScope.launch {
            _isInstallingCapsuleDemo.value = true
            try {
                withContext(Dispatchers.IO) {
                    DemoProjectInstaller.installTimeCapsuleDemo(getApplication())
                }
                _feedbackMessage.value =
                    "已载入演示时间胶囊素材（程序生成 · 非真实拍摄）：可体验去年今日 / 本学期回顾 / 同店二刷 / 旅行重温。"
            } catch (e: Exception) {
                _feedbackMessage.value = "演示时间胶囊素材生成失败：${e.message ?: "请稍后重试"}"
            } finally {
                _isInstallingCapsuleDemo.value = false
            }
        }
    }

    fun ensureFirstLaunchDemoIfNeeded() {
        viewModelScope.launch {
            if (projects.value.isEmpty()) {
                _isInstallingDemo.value = true
                try {
                    val projectId = withContext(Dispatchers.IO) {
                        DemoProjectInstaller.ensureFirstLaunchDemo(getApplication())
                    }
                    if (projectId != null) {
                        _activeProjectId.value = projectId
                        _currentTab.value = CueTab.PROJECTS
                    }
                } catch (e: Exception) {
                    _feedbackMessage.value = "首次演示数据未能生成，可在项目页点击「一键体验」重试。"
                } finally {
                    _isInstallingDemo.value = false
                }
            }
        }
    }

    fun correctClipLabels(clipId: Long, shotType: ShotType, quality: QualityLabel) {
        viewModelScope.launch {
            val clip = repository.getAllClipsOnce().firstOrNull { it.id == clipId } ?: return@launch
            calibration.correctShotType(ShotType.fromNameSafe(clip.shotType), shotType)
            calibration.correctQuality(
                if (clip.sharpnessScore < 38 || clip.stabilityScore < 42 || clip.exposureScore < 35)
                    QualityLabel.NEEDS_RETAKE else QualityLabel.GOOD,
                quality
            )
            feedbackPreferences.persist()
            repository.correctClipLabels(clipId, shotType, quality)
            _calibrationRevision.value += 1
            _feedbackMessage.value = "已保存标签纠正；后续缺口建议与补拍清单已按本机反馈校准。"
        }
    }

    fun markGapHintFeedback(shotType: ShotType, useful: Boolean) {
        calibration.markHint(shotType, useful)
        feedbackPreferences.persist()
        _calibrationRevision.value += 1
        _feedbackMessage.value = if (useful) {
            "已记录“有用”，此类缺口提示将优先推荐。"
        } else {
            "已记录“没用”，此类缺口提示将降低推荐权重。"
        }
    }

    fun dismissFeedbackMessage() {
        _feedbackMessage.value = null
    }

    fun switchTab(tab: CueTab) {
        _currentTab.value = tab
    }

    /** 切换项目时清空已结束的批量导出结果；批次仍在进行时保留（继续按快照顺序导出）。 */
    private fun resetBatchExportIfIdle() {
        if (!_batchExport.value.isActive) {
            _batchExport.value = BatchExportState()
            batchExportSnapshot = null
        }
    }

    fun selectProject(projectId: Long, targetTab: CueTab? = null) {
        _activeProjectId.value = projectId
        _lockedSlotId.value = null
        _selectedPreviewClipId.value = null
        _exportStatus.value = ExportStatus.Idle
        resetBatchExportIfIdle()
        _shareReviewSavedMessage.value = null
        _planSummaryNote.value = null
        _edgeNarrativeDraft.value = null
        clearUndoHistory()
        clearVersionSwitchCheckpoint()
        _lastCutDiff.value = null
        _agentToolSteps.value = emptyList()
        _agentChatMessages.value = emptyList()
        _otioExportPath.value = null
        _liveDirectorHint.value = null
        _ambienceType.value = loadAmbienceTypeForProject(projectId)
        if (targetTab != null) {
            _currentTab.value = targetTab
        }
    }

    fun createAndOpenProject(
        title: String,
        template: SceneTemplate,
        customIntent: String
    ) {
        viewModelScope.launch {
            val newId = repository.createProject(title, template, customIntent)
            _activeProjectId.value = newId
            _lockedSlotId.value = null
            _selectedPreviewClipId.value = null
            _lastCapturedClipId.value = null
            _exportStatus.value = ExportStatus.Idle
            resetBatchExportIfIdle()
            _shareReviewSavedMessage.value = null
            _planSummaryNote.value = null
            _edgeNarrativeDraft.value = null
            clearUndoHistory()
            clearVersionSwitchCheckpoint()
            _lastCutDiff.value = null
            _liveDirectorHint.value = null
            _currentTab.value = CueTab.CAMERA

            val cfg = _vlmConfig.value
            if (cfg.hasValidKey) {
                val aiSlots = LiveDirectorVlmClient.generateAiShotSlots(
                    title = title,
                    intent = customIntent.ifBlank { template.defaultIntent },
                    config = cfg
                )
                if (!aiSlots.isNullOrEmpty()) {
                    repository.replaceProjectSlots(newId, aiSlots)
                }
            }
        }
    }

    fun analyzeLiveCameraFrame(jpegBase64: String) {
        val project = activeProject.value ?: return
        if (_isAnalyzingLiveScene.value) return
        val slotsSnapshot = activeSlots.value
        val metricsSnapshot = _liveMetrics.value
        val cfg = _vlmConfig.value

        viewModelScope.launch {
            _isAnalyzingLiveScene.value = true
            val t0 = System.nanoTime()
            val (hint, sentBytes) = LiveDirectorVlmClient.analyzeLiveFrame(
                jpegBase64 = jpegBase64,
                project = project,
                slots = slotsSnapshot,
                metrics = metricsSnapshot,
                config = cfg
            )
            val latencyMs = ((System.nanoTime() - t0) / 1_000_000L).coerceAtLeast(1L)
            _liveDirectorHint.value = hint
            if (cfg.earphoneHintsEnabled && !hint.isError) {
                voiceCueManager.speakHintThrottled("${hint.liveTip}。${hint.nextAction}", true)
            }
            if (cfg.hasValidKey && sentBytes > 0L) {
                repository.recordTelemetry(
                    projectId = project.id,
                    taskType = "LIVE_DIRECTOR_VLM",
                    engineLabel = hint.engineLabel,
                    rawVideoBytes = 0L,
                    cloudPayloadBytes = sentBytes,
                    edgeLatencyMs = metricsSnapshot.inferenceTimeMs.toLong(),
                    cloudLatencyMs = latencyMs,
                    toolStepsCount = 1,
                    note = hint.sceneSeen.take(28)
                )
            }
            _isAnalyzingLiveScene.value = false
        }
    }

    fun deleteProject(projectId: Long) {
        viewModelScope.launch {
            repository.deleteProject(projectId)
            if (_activeProjectId.value == projectId) {
                _activeProjectId.value = projects.value.firstOrNull { it.id != projectId }?.id
            }
        }
    }

    fun lockSlot(slotId: Long?) {
        _lockedSlotId.value = if (_lockedSlotId.value == slotId) null else slotId
    }

    fun selectPreviewClip(clipId: Long?) {
        _selectedPreviewClipId.value = clipId
    }

    fun setNarrativeStyle(style: NarrativeStyle) {
        val projectId = _activeProjectId.value ?: return
        viewModelScope.launch {
            repository.updateProjectStyle(projectId, style)
        }
    }

    fun setBgmTrack(track: BgmTrack) {
        val projectId = _activeProjectId.value ?: return
        viewModelScope.launch {
            repository.updateProjectBgm(projectId, track)
        }
    }

    fun setTargetDurationSec(sec: Int) {
        val projectId = _activeProjectId.value ?: return
        viewModelScope.launch {
            repository.updateProjectTargetDuration(projectId, sec)
        }
    }

    fun setColorLut(lut: ColorLutPreset) {
        val projectId = _activeProjectId.value ?: return
        viewModelScope.launch {
            repository.updateProjectColorLut(projectId, lut)
        }
    }

    fun setBlurPasserbyFaces(enabled: Boolean) {
        val projectId = _activeProjectId.value ?: return
        viewModelScope.launch {
            repository.updateProjectBlurPasserby(projectId, enabled)
        }
    }

    fun setAspectRatio(aspectRatio: ExportAspectRatio) {
        val projectId = _activeProjectId.value ?: return
        viewModelScope.launch {
            repository.updateProjectAspectRatio(projectId, aspectRatio)
        }
    }

    fun importCustomBgm(uri: Uri) {
        val projectId = _activeProjectId.value ?: return
        val app = getApplication<Application>()
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                val dir = File(app.filesDir, "custom_bgm").apply { if (!exists()) mkdirs() }
                val dest = File(dir, "bgm_${System.currentTimeMillis()}.audio")
                val copied = runCatching {
                    app.contentResolver.openInputStream(uri)?.use { input ->
                        FileOutputStream(dest).use { out -> input.copyTo(out) }
                    }
                    dest.exists() && dest.length() > 0L
                }.getOrDefault(false)
                if (!copied) {
                    dest.delete()
                    return@withContext null
                }
                val samples = AudioBeatDetector.decodeAudioFileToMonoFloat(dest, targetRate = 22_050, maxDurationMs = 120_000L)
                val (bpm, beats) = AudioBeatDetector.detectBeatsAndBpm(samples, 22_050)
                Triple(dest.absolutePath, bpm, AudioBeatDetector.encodeLongListJson(beats))
            }
            if (result != null) {
                val displayName = uri.lastPathSegment?.substringAfterLast('/')?.take(14) ?: "自定义配乐"
                repository.updateProjectCustomBgm(
                    projectId = projectId,
                    path = result.first,
                    name = displayName,
                    bpm = result.second,
                    beatsJson = result.third
                )
                _planSummaryNote.value = "已导入本地配乐（端侧鼓点检测：${result.second} BPM）"
            }
        }
    }

    fun clearCustomBgm() {
        val projectId = _activeProjectId.value ?: return
        viewModelScope.launch {
            repository.clearProjectCustomBgm(projectId)
        }
    }

    fun splitClipAt(clipId: Long, splitSourceMs: Long) {
        val projectId = _activeProjectId.value ?: return
        viewModelScope.launch {
            val rightId = repository.splitClipAt(projectId, clipId, splitSourceMs)
            if (rightId != null) {
                _selectedPreviewClipId.value = rightId
                _planSummaryNote.value = "已将片段按播放头一分为二"
            }
        }
    }

    fun updateClipSpeed(clipId: Long, speed: Float) {
        viewModelScope.launch { repository.updateClipSpeed(clipId, speed) }
    }

    fun updateClipTransition(clipId: Long, transition: ClipTransition) {
        viewModelScope.launch { repository.updateClipTransition(clipId, transition) }
    }

    fun updateClipVolume(clipId: Long, volumeGain: Float) {
        viewModelScope.launch { repository.updateClipVolume(clipId, volumeGain) }
    }

    fun addManualMotionOverlay(clipId: Long, motionType: MotionType, title: String) {
        val projectId = _activeProjectId.value ?: return
        viewModelScope.launch {
            repository.addMotionOverlay(
                MotionOverlayEntity(
                    projectId = projectId,
                    clipId = clipId,
                    motionType = motionType.name,
                    title = title.take(14),
                    subtitle = "NLE 手动贴纸",
                    accentHex = "#2563EB",
                    startOffsetMs = 150L,
                    durationMs = 2200L
                )
            )
        }
    }

    fun addManualSfxEvent(clipId: Long, sfxType: SfxType, atOffsetMs: Long) {
        val projectId = _activeProjectId.value ?: return
        viewModelScope.launch {
            repository.addSfxEvent(
                SfxEventEntity(
                    projectId = projectId,
                    clipId = clipId,
                    sfxType = sfxType.name,
                    atOffsetMs = atOffsetMs.coerceAtLeast(0L)
                )
            )
        }
    }

    fun toggleClipFaceExempt(clipId: Long, xNorm: Float, yNorm: Float) {
        val clip = activeClips.value.firstOrNull { it.id == clipId } ?: return
        viewModelScope.launch {
            val existing = EdgeFacePrivacyEngine.parseExemptCenters(clip.exemptFaceCentersJson).toMutableList()
            val nearIdx = existing.indexOfFirst { (ex, ey) -> hypot(ex - xNorm, ey - yNorm) <= 0.13f }
            if (nearIdx >= 0) {
                existing.removeAt(nearIdx)
                _planSummaryNote.value = "已取消该人脸的同伴豁免"
            } else {
                existing.add(xNorm to yNorm)
                _planSummaryNote.value = "已将该人脸标记为「同伴」，预览与导出不再打码"
            }
            repository.updateClipExemptFaces(clipId, EdgeFacePrivacyEngine.encodeExemptCenters(existing))
        }
    }

    // ------------------------------------------------------------------
    // 手动脱敏框：增删 / 合并 / 清除 / 撤销（按片段维护撤销栈，数据持久化到 ClipEntity）
    // ------------------------------------------------------------------

    private val redactionUndoStacks = mutableMapOf<Long, ArrayDeque<List<ManualRedactionRegion>>>()
    private val _redactionUndoRevision = MutableStateFlow(0)

    /** 当前预览片段是否存在可撤销的手动脱敏操作（随选中片段切换自动重算）。 */
    val canUndoRedaction: StateFlow<Boolean> = combine(_selectedPreviewClipId, _redactionUndoRevision) { clipId, _ ->
        clipId != null && !redactionUndoStacks[clipId].isNullOrEmpty()
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    private fun pushRedactionUndo(clipId: Long, before: List<ManualRedactionRegion>) {
        val stack = redactionUndoStacks.getOrPut(clipId) { ArrayDeque() }
        stack.addLast(before)
        while (stack.size > 30) stack.removeFirst()
        _redactionUndoRevision.value += 1
    }

    private fun mutateRedaction(
        clipId: Long,
        message: ((before: Int, after: Int) -> String?)? = null,
        transform: (List<ManualRedactionRegion>) -> List<ManualRedactionRegion>
    ) {
        viewModelScope.launch {
            val clip = repository.getClip(clipId) ?: return@launch
            val before = ManualRedactionCodec.decode(clip.manualRedactRegionsJson)
            val after = transform(before)
            if (after == before) {
                message?.invoke(before.size, after.size)?.let { _feedbackMessage.value = it }
                return@launch
            }
            pushRedactionUndo(clipId, before)
            repository.updateClipManualRedactRegions(clipId, ManualRedactionCodec.encode(after))
            message?.invoke(before.size, after.size)?.let { _feedbackMessage.value = it }
        }
    }

    fun addManualRedactionRegion(clipId: Long, region: ManualRedactionRegion) {
        mutateRedaction(clipId, message = { _, after ->
            val kind = if (region.source == RedactionSource.TEMPLATE) "模板补框" else "手动脱敏框"
            "已添加$kind（${region.originLabel()} · ${region.effect.displayName} · ${region.timeLabel()}），当前片段共 $after 个；预览与导出均生效"
        }) { list -> list + ManualRedactionCodec.normalize(region) }
    }

    fun removeManualRedactionRegion(clipId: Long, regionId: String) {
        mutateRedaction(clipId, message = { _, after ->
            "已删除脱敏框，当前片段剩余 $after 个（误删可用「撤销上一步」恢复）"
        }) { list ->
            list.filterNot { it.id == regionId }
        }
    }

    fun clearManualRedactionRegions(clipId: Long) {
        mutateRedaction(clipId, message = { before, _ ->
            if (before > 0) "已清除该片段 $before 个脱敏框（含自动敏感框，可撤销；需要时点「重新扫描」）" else null
        }) { emptyList() }
    }

    fun mergeManualRedactionRegions(clipId: Long) {
        mutateRedaction(clipId, message = { before, after ->
            when {
                before == after -> "没有可合并的重叠脱敏框"
                else -> "已合并重叠脱敏框：$before → $after 个"
            }
        }) { list -> ManualRedactionCodec.mergeOverlapping(list) }
    }

    fun undoManualRedaction(clipId: Long) {
        viewModelScope.launch {
            val stack = redactionUndoStacks[clipId] ?: return@launch
            val previous = stack.removeLastOrNull() ?: return@launch
            repository.updateClipManualRedactRegions(clipId, ManualRedactionCodec.encode(previous))
            _redactionUndoRevision.value += 1
            _feedbackMessage.value = "已撤销上一步脱敏操作，当前片段共 ${previous.size} 个框"
        }
    }

    // ------------------------------------------------------------------
    // 敏感信息脱敏扩展（车牌 / 门牌地址 / 证件 / 手机屏幕通知·聊天界面）：
    // 端侧像素启发式扫描 → 自动脱敏框（SENSITIVE_AUTO，与手动 / 模板框共用 manualRedactRegionsJson 与预览 / 导出链路）
    // ------------------------------------------------------------------

    private val _isAnalyzingSensitiveRegions = MutableStateFlow(false)
    val isAnalyzingSensitiveRegions: StateFlow<Boolean> = _isAnalyzingSensitiveRegions.asStateFlow()

    private val _sensitiveScanProgress = MutableStateFlow<Pair<Int, Int>?>(null)
    val sensitiveScanProgress: StateFlow<Pair<Int, Int>?> = _sensitiveScanProgress.asStateFlow()

    private val _sensitiveScanMessage = MutableStateFlow<String?>(null)
    val sensitiveScanMessage: StateFlow<String?> = _sensitiveScanMessage.asStateFlow()

    fun dismissSensitiveScanMessage() {
        _sensitiveScanMessage.value = null
    }

    /**
     * 进入剪辑台时的自动分析：仅对「开关开启、已启用、原片存在且尚未扫描过」的片段执行一次；
     * 扫描记录保存在 ClipEntity.sensitiveScanJson 中，用户删除误报框后不会在再次进入时被重新加回。
     */
    fun autoAnalyzeSensitiveRegionsIfNeeded() {
        if (!_vlmConfig.value.sensitiveRedactionEnabled) return
        if (_isAnalyzingSensitiveRegions.value) return
        val included = activeClips.value
            .filter { it.includeInEdit && it.mediaSourceType != TravelogueEngineInfo.MEDIA_SOURCE_TYPE }
            .sortedBy { it.timelineOrder }
        val pending = included.filter { clip ->
            val file = File(clip.filePath)
            file.exists() && file.length() > 0L &&
                SensitiveRedactionRules.decodeScanInfo(clip.sensitiveScanJson)?.isScanned != true
        }
        if (pending.isEmpty()) return
        launchSensitiveScan(pending, autoTriggered = true)
    }

    /** 显式「扫描 / 重新扫描」当前时间线全部启用片段：重扫会替换旧自动框并保留手动 / 模板框（可撤销）。 */
    fun analyzeSensitiveRegions() {
        if (_isAnalyzingSensitiveRegions.value) return
        if (!_vlmConfig.value.sensitiveRedactionEnabled) {
            _sensitiveScanMessage.value = "敏感信息脱敏已关闭：请先在设置 / 隐私面板或「敏感信息脱敏」卡片中开启后再扫描"
            return
        }
        val included = activeClips.value
            .filter { it.includeInEdit && it.mediaSourceType != TravelogueEngineInfo.MEDIA_SOURCE_TYPE }
            .sortedBy { it.timelineOrder }
        if (included.isEmpty()) {
            _sensitiveScanMessage.value = "当前时间线没有启用的片段可供扫描"
            return
        }
        launchSensitiveScan(included, autoTriggered = false)
    }

    /** 清除所有片段的自动敏感脱敏框（保留手动 / 模板框），可逐片段撤销；保留扫描记录，不会自动加回。 */
    fun clearAutoSensitiveRegions() {
        if (_isAnalyzingSensitiveRegions.value) {
            _sensitiveScanMessage.value = "正在扫描中，请等待扫描完成后再清除自动框"
            return
        }
        viewModelScope.launch {
            val included = activeClips.value.filter { it.includeInEdit }.sortedBy { it.timelineOrder }
            var removed = 0
            var affectedClips = 0
            included.forEach { snapshot ->
                val clip = repository.getClip(snapshot.id) ?: return@forEach
                val existing = ManualRedactionCodec.decode(clip.manualRedactRegionsJson)
                val autoCount = existing.count { it.isAutoSensitive }
                if (autoCount == 0) return@forEach
                val next = existing.filterNot { it.isAutoSensitive }
                pushRedactionUndo(clip.id, existing)
                repository.updateClipSensitiveScan(
                    clipId = clip.id,
                    regionsJson = ManualRedactionCodec.encode(next),
                    scanJson = clip.sensitiveScanJson
                )
                removed += autoCount
                affectedClips++
            }
            _sensitiveScanMessage.value = if (removed > 0) {
                "已清除 $affectedClips 段素材上的 $removed 个自动敏感脱敏框（手动 / 模板框保留，可撤销）；扫描记录保留，不会自动加回，需要时可点「重新扫描」"
            } else {
                "当前没有自动敏感脱敏框可清除"
            }
        }
    }

    private fun launchSensitiveScan(clipsSnapshot: List<ClipEntity>, autoTriggered: Boolean) {
        if (clipsSnapshot.isEmpty()) return
        _isAnalyzingSensitiveRegions.value = true
        _sensitiveScanMessage.value = null
        _sensitiveScanProgress.value = 0 to clipsSnapshot.size
        viewModelScope.launch {
            var scannedClips = 0
            var noFrameClips = 0
            var autoTotal = 0
            var manualKeptTotal = 0
            val categoryCounts = LinkedHashMap<SensitiveCategory, Int>()
            SensitiveCategory.entries.forEach { categoryCounts[it] = 0 }
            try {
                clipsSnapshot.forEachIndexed { idx, snapshot ->
                    _sensitiveScanProgress.value = idx to clipsSnapshot.size
                    val latest = repository.getClip(snapshot.id) ?: return@forEachIndexed
                    val endMs = if (latest.trimEndMs > 0L) latest.trimEndMs else latest.durationMs
                    val result = withContext(Dispatchers.IO) {
                        EdgeSensitiveRegionEngine.scanClip(
                            filePath = latest.filePath,
                            trimStartMs = latest.trimStartMs,
                            trimEndMs = endMs
                        )
                    }
                    val existing = ManualRedactionCodec.decode(latest.manualRedactRegionsJson)
                    val merged = SensitiveRedactionRules.mergeAutoScan(existing, result.detectedRegions)
                    val autoRegions = SensitiveRedactionRules.autoSensitiveRegions(merged)
                    // 显式重扫才压入撤销栈（自动首扫不改动任何已有用户区域）
                    if (!autoTriggered && merged != existing) {
                        pushRedactionUndo(latest.id, existing)
                    }
                    val info = result.info.copy(autoRegions = autoRegions.size)
                    repository.updateClipSensitiveScan(
                        clipId = latest.id,
                        regionsJson = ManualRedactionCodec.encode(merged),
                        scanJson = SensitiveRedactionRules.encodeScanInfo(info)
                    )
                    scannedClips++
                    if (result.info.noFrame) noFrameClips++
                    autoTotal += autoRegions.size
                    manualKeptTotal += merged.size - autoRegions.size
                    autoRegions.forEach { region ->
                        region.category?.let { cat -> categoryCounts[cat] = (categoryCounts[cat] ?: 0) + 1 }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // 单段失败已在引擎内按「未能抽帧」处理；此处兜底，不阻塞后续片段与导出
            } finally {
                _isAnalyzingSensitiveRegions.value = false
                _sensitiveScanProgress.value = null
            }
            if (scannedClips == 0) {
                _sensitiveScanMessage.value = "未能扫描任何片段（原片不存在或已被移除）"
                return@launch
            }
            val countsText = SensitiveRedactionRules.formatCounts(categoryCounts)
            val noFrameNote = if (noFrameClips > 0) "；$noFrameClips 段未能抽取画面帧（已跳过）" else ""
            val keptNote = if (manualKeptTotal > 0) "；手动 / 模板框 $manualKeptTotal 个保持不变" else ""
            _sensitiveScanMessage.value = when {
                autoTriggered && autoTotal > 0 ->
                    "已自动扫描 $scannedClips 段素材：生成 $autoTotal 个敏感脱敏框（$countsText），已进入预览与导出；" +
                        "结果来自像素启发式、不含 OCR，请人工核对（误报可在预览编辑中点按删除或在本卡片列表中删除）$keptNote$noFrameNote"
                autoTriggered ->
                    "已自动扫描 $scannedClips 段素材：未发现可信的敏感区域候选$noFrameNote。若画面确有车牌 / 门牌地址 / 证件 / 手机屏幕通知，" +
                        "可用四类手动框模板或手绘框补打（点为预览中的「手动脱敏」）$keptNote"
                autoTotal > 0 ->
                    "已重新扫描 $scannedClips 段素材：自动敏感脱敏框 $autoTotal 个（$countsText），已进入预览与导出，请人工核对，误报可删除$keptNote$noFrameNote"
                else ->
                    "已重新扫描 $scannedClips 段素材：未发现可信的敏感区域候选$noFrameNote。可用四类手动框模板或手绘框补打$keptNote"
            }
            // 通知预览播放器刷新（重置片段状态 / 重新绘制脱敏层）
            _previewRevision.value += 1
        }
    }

    fun rebuildVisualSemanticIndex() {
        viewModelScope.launch(Dispatchers.IO) {
            val app = getApplication<Application>()
            val visionRouter = EdgeVisionAndroidLoader.from(app)
            // 现有 24 维低层特征索引始终保留（回退与旧展示都依赖它）；MobileCLIP 仅在可插拔后端真正启用时追加
            val semanticService = SemanticAlbumServices.service(app)
            val neuralActive = semanticService.isNeuralActive()
            val all = repository.getAllClipsOnce()
            var updated = 0
            var neuralIndexed = 0
            all.forEach { clip ->
                if (clip.visualEmbedding.isBlank() && File(clip.filePath).exists()) {
                    val profile = EdgeVisualSemanticEngine.analyzeClipVisuals(clip.filePath, clip.durationMs, visionRouter)
                    if (profile != null) {
                        repository.updateClipVisualSemantics(
                            clipId = clip.id,
                            tagsCsv = profile.tags.joinToString(","),
                            embeddingCsv = EdgeVisualSemanticEngine.encodeEmbeddingCsv(profile.embedding)
                        )
                        updated++
                    }
                }
                if (neuralActive && semanticService.cachedEmbedding(clip) == null &&
                    MobileClipKeyframeExtractor.indexClipIfActive(semanticService, clip)
                ) {
                    neuralIndexed++
                }
            }
            if (updated > 0 || neuralIndexed > 0) {
                _planSummaryNote.value = when {
                    !neuralActive -> "已完成 $updated 段素材的 24 维视觉语义索引"
                    neuralIndexed > 0 -> "已完成 $updated 段素材的 24 维视觉语义索引；MobileCLIP 语义向量已缓存 $neuralIndexed 段"
                    else -> "已完成 $updated 段素材的 24 维视觉语义索引；MobileCLIP 向量均已缓存"
                }
            }
        }
    }

    // ------------------------------------------------------------------
    // 自动章节与小标题：端侧规则切分（离线）→ 可选云端标题优化（需 Key，失败回退）→ 重命名 / 合并 / 拆分 / 调边界 → 导出
    // ------------------------------------------------------------------

    /** 把当前启用片段映射为章节引擎输入（成片全局起止与导出器一致；槽位标题 / 字幕 / 已核对事实作为标题素材）。 */
    private fun chapterInputsFrom(
        clips: List<ClipEntity>,
        slots: List<ShotSlotEntity>,
        cues: List<SubtitleCueEntity>,
        facts: List<FactCheckEntity>
    ): List<ChapterClipInput> {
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

    private suspend fun persistChapters(chapters: List<StoryChapter>, engineLabel: String, isCloudRefined: Boolean) {
        val projectId = _activeProjectId.value ?: return
        repository.updateProjectChapters(projectId, ChapterCodec.encode(chapters, engineLabel, isCloudRefined))
    }

    /** 端侧规则生成章节（离线，不上传任何数据）。 */
    fun generateChapters() {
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

    /**
     * 云端优化标题（可选，需配置 Key 并主动触发）：只上传章节标题与口述 / 字幕文本，边界不变；失败回退端侧标题并如实提示。
     */
    fun refineChapterTitlesWithCloud() {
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

    fun renameChapter(chapterId: String, title: String) {
        val current = activeChapters.value
        val next = ChapterEditor.rename(current.chapters, chapterId, title)
        if (next == current.chapters) return
        viewModelScope.launch {
            persistChapters(next, current.engineLabel, current.isCloudRefined)
            _chapterMessage.value = "已重命名章节（来源标注已改为「手动编辑」）"
        }
    }

    fun mergeChapter(chapterId: String, withNext: Boolean) {
        val current = activeChapters.value
        val next = ChapterEditor.merge(current.chapters, chapterId, withNext)
        if (next == current.chapters) return
        viewModelScope.launch {
            persistChapters(next, current.engineLabel, current.isCloudRefined)
            _chapterMessage.value = "已合并章节，当前共 ${next.size} 章"
        }
    }

    fun splitChapter(chapterId: String, atMs: Long) {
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

    fun adjustChapterBoundary(chapterId: String, startMs: Long, endMs: Long) {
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

    fun clearChapters() {
        viewModelScope.launch {
            persistChapters(emptyList(), "", false)
            _chapterMessage.value = "已清除章节（不影响成片画面）"
        }
    }

    fun dismissChapterMessage() {
        _chapterMessage.value = null
    }

    /** 导出「章节时间戳文本」（标题 + 起止时间 + 来源 / 切分依据）到 Documents/CueLens。 */
    fun exportChapterTimestamps() {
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

    fun openPublishPack() {
        val project = activeProject.value ?: return
        val clips = activeClips.value
        val chapters = activeChapters.value.chapters
        val app = getApplication<Application>()
        _coverSavedMessage.value = null
        viewModelScope.launch {
            _isGeneratingPublishPack.value = true
            val cands = withContext(Dispatchers.IO) {
                PublishPackGenerator.extractCoverCandidates(app, clips, maxCount = 3)
            }
            _coverCandidates.value = cands
            val facts = repository.getFactChecks(project.id)
            val pack = PublishPackGenerator.generateCopyPack(
                project = project,
                clips = clips,
                allFacts = facts,
                platform = PublishPlatform.XIAOHONGSHU,
                config = _vlmConfig.value,
                chapters = chapters
            )
            _publishCopyPack.value = pack
            _isGeneratingPublishPack.value = false
        }
    }

    fun generatePublishPack(platform: PublishPlatform) {
        val project = activeProject.value ?: return
        val clips = activeClips.value
        val chapters = activeChapters.value.chapters
        viewModelScope.launch {
            _isGeneratingPublishPack.value = true
            val facts = repository.getFactChecks(project.id)
            val pack = PublishPackGenerator.generateCopyPack(
                project = project,
                clips = clips,
                allFacts = facts,
                platform = platform,
                config = _vlmConfig.value,
                chapters = chapters
            )
            _publishCopyPack.value = pack
            _isGeneratingPublishPack.value = false
        }
    }

    /**
     * 打开「分享回顾长图」前准备候选封面帧（复用发布文案包的封面候选；无 Key 可用，纯端侧抽帧）。
     * 候选列表已存在时不重复抽帧；长图内容与渲染均在弹窗内按真实字段即时构建。
     */
    fun openShareReview() {
        val app = getApplication<Application>()
        _shareReviewSavedMessage.value = null
        if (_coverCandidates.value.isNotEmpty() || _isLoadingShareReviewCovers.value) return
        val clips = activeClips.value
        viewModelScope.launch {
            _isLoadingShareReviewCovers.value = true
            val cands = withContext(Dispatchers.IO) {
                runCatching { PublishPackGenerator.extractCoverCandidates(app, clips, maxCount = 3) }.getOrDefault(emptyList())
            }
            _coverCandidates.value = cands
            _isLoadingShareReviewCovers.value = false
        }
    }

    /** 将分享回顾长图位图写入系统相册 Pictures/CueLens（复用 GalleryMediaPublisher；写入后回收位图）。 */
    fun saveShareReviewBitmap(bitmap: Bitmap, fileNamePrefix: String) {
        val app = getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) {
            val prefix = fileNamePrefix.ifBlank { "CueLens_Review" }
            val (saved, _) = runCatching {
                GalleryMediaPublisher.publishImageToGallery(app, bitmap, prefix)
            }.getOrDefault(false to null)
            runCatching { if (!bitmap.isRecycled) bitmap.recycle() }
            _shareReviewSavedMessage.value = if (saved) {
                "已保存至系统相册 Pictures/CueLens（1080×1920 JPG）"
            } else {
                "保存分享回顾长图失败，请检查存储权限后重试"
            }
        }
    }

    fun dismissShareReviewSavedMessage() {
        _shareReviewSavedMessage.value = null
    }

    fun setSharingScope(scope: SharingScope) {
        val projectId = _activeProjectId.value ?: return
        viewModelScope.launch {
            repository.updateProjectSharingScope(projectId, scope)
            if (scope.forceAiDisclosure && !_vlmConfig.value.aiDisclosureEnabled) {
                saveConfig(_vlmConfig.value.copy(aiDisclosureEnabled = true))
            }
        }
    }

    fun openSlotToShoot(slot: ShotSlotEntity) {
        _lockedSlotId.value = slot.id
        _currentTab.value = CueTab.CAMERA
    }

    fun openGapSlotToShoot(slotId: Long) {
        val slot = activeSlots.value.firstOrNull { it.id == slotId } ?: return
        openSlotToShoot(slot)
        _feedbackMessage.value = "已锁定补拍槽位「${slot.title}」，拍完自动归位。"
    }

    /** 导演笔记「定位片段」：切到剪辑台并请求预览播放器跳到该片段起点（不修改任何片段数据）。 */
    fun requestStoryArcLocate(clipId: Long, globalStartMs: Long) {
        _selectedPreviewClipId.value = clipId
        storyArcLocateSeq += 1
        _storyArcLocate.value = StoryArcLocateRequest(
            seq = storyArcLocateSeq,
            clipId = clipId,
            globalStartMs = globalStartMs.coerceAtLeast(0L)
        )
        _currentTab.value = CueTab.EDIT
    }

    /** 剪辑台消费定位请求后清空，避免重组时重复跳转。 */
    fun consumeStoryArcLocate() {
        _storyArcLocate.value = null
    }

    /**
     * 导演笔记「去取景页补拍」：匹配到未覆盖的缺口槽位时复用缺口报告的锁定槽位补拍（拍完自动归位）；
     * 未匹配到槽位时只切到取景页并显示建议提示，不锁定 / 不新建槽位，也不改动时间线。
     */
    fun startStoryArcReshoot(note: DirectorNote) {
        val slot = note.slotId?.let { sid -> activeSlots.value.firstOrNull { it.id == sid } }
        if (slot != null) {
            openGapSlotToShoot(slot.id)
            return
        }
        _lockedSlotId.value = null
        _currentTab.value = CueTab.CAMERA
        val shot = note.reshootShotType?.label?.substringBefore('/') ?: "补拍"
        val title = note.reshootTitle.removePrefix("补拍").ifBlank { "${shot}镜头" }
        _feedbackMessage.value = "导演笔记：建议补拍「$title」（未改动时间线，可在取景页自选槽位补拍）"
    }

    fun saveCurrentAsVersion(name: String, preset: AudiencePreset = AudiencePreset.PUBLIC_GUIDE) {
        val projectId = _activeProjectId.value ?: return
        viewModelScope.launch {
            repository.saveTimelineVersion(projectId, name.ifBlank { preset.displayName }, preset)
            _planSummaryNote.value = "已保存时间线版本「${name.ifBlank { preset.displayName }}」"
        }
    }

    fun switchTimelineVersion(version: TimelineVersionEntity) {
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

    /**
     * 版本对比「一键回滚」：恢复到最近一次切换 / 应用版本前的完整状态
     * （片段排序 / 入选 / 裁剪 / 字幕草稿 / 配音 / 变速 / 转场 / 音量 + 叙事风格 / BGM / LUT / 画幅 / 当前版本名）。
     */
    fun rollbackLastVersionSwitch() {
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

    private fun clearVersionSwitchCheckpoint() {
        lastVersionSwitchCheckpoint = null
        _canRollbackVersionSwitch.value = false
    }

    fun deleteTimelineVersion(versionId: Long) {
        viewModelScope.launch { repository.deleteTimelineVersion(versionId) }
    }

    fun generateAudienceVersion(preset: AudiencePreset) {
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

    // ------------------------------------------------------------------
    // 口述立场驱动的多版本自动衍生（种草 / 吐槽 / 日记）
    // 端侧离线规则：抽取口述 / 字幕 / 事实核对中的评价词 → 推断真实立场 → 规划 3 个版本并保存为 TimelineVersion；
    // 复用现有版本切换、A/B 对比、撤销与回滚；可选云端优化仅改写角度与依据文案并标注来源，可一键回退端侧版。
    // ------------------------------------------------------------------

    private fun snapshotClipsForVersion(clips: List<ClipEntity>): List<ClipEditSnapshot> =
        clips.sortedWith(compareBy({ it.timelineOrder }, { it.id })).map { VersionCompareLogic.clipToSnapshot(it) }

    private fun recordVersionCheckpoint(snapshots: List<ClipEditSnapshot>, project: ProjectEntity) {
        lastVersionSwitchCheckpoint = VersionCompareLogic.VersionSwitchCheckpoint(
            snapshots = snapshots,
            narrativeStyle = project.narrativeStyle,
            bgmTrack = project.bgmTrack,
            colorLut = project.colorLut,
            aspectRatio = project.aspectRatio,
            activeVersionName = project.activeVersionName
        )
        _canRollbackVersionSwitch.value = true
    }

    private fun pushUndoSnapshots(
        snapshots: List<ClipEditSnapshot>,
        label: String = "剪辑调整",
        afterSnapshots: List<ClipEditSnapshot>? = null
    ) {
        val after = afterSnapshots ?: snapshotClipsForVersion(activeClips.value)
        timelineHistory.record(label = label, before = snapshots, after = after)
        syncHistoryState()
    }

    /**
     * 一键自动衍生 3 个叙事版本草稿（种草攻略 / 真实吐槽 / 治愈日记，版本名与编排按数据调整）：
     * - 首次衍生时若还没有任何版本，先保存「原主时间线」；
     * - 每个版本写入其片段编排 + 叙事风格 / 配乐 / 调色 / 目标时长，并保存为带依据摘要的 TimelineVersion；
     * - 推荐版本最后保存并成为当前时间线，可随时切换、A/B 对比、重新生成或一键回滚 / 撤销。
     */
    fun deriveStanceVersions() {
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

    /**
     * 重新生成立场衍生版本（按最新口述 / 字幕 / 事实重算，同名角色草稿被覆盖，不产生重复版本）：
     * - [role] 为 null：重新生成全部 3 个版本，推荐版本最后保存并成为当前时间线；
     * - 指定 [role]：只重新生成并应用该角色版本（如只换「真实吐槽版」的开场钩子与节奏）。
     */
    fun regenerateStanceVersions(role: StanceVersionRole? = null) {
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

    /**
     * 可选云端优化（需配置 Key 并主动触发）：只上传项目标题、版本名与端侧规则依据摘要（纯文本，不含画面 / 原片 / 路径），
     * 仅改写该版本的角度标题与依据说明；成功则来源标注为「云端优化（模型）」并保留端侧基线，失败保持端侧文案并如实提示。
     */
    fun optimizeVersionBasisWithCloud(version: TimelineVersionEntity) {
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

    /** 云端优化回退：把依据文案恢复为端侧规则基线（版本名称、快照与来源标注一并恢复为离线口径）。 */
    fun rollbackVersionBasisToLocal(version: TimelineVersionEntity) {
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

    fun createCreativeFreezeFrameClip(
        sourceClip: ClipEntity,
        timeMs: Long,
        style: CreativeFrameStyle,
        caption: String = ""
    ) {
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

    fun createVideoDiaryFromCluster(cluster: MemoryCluster) {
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

    /**
     * 时间胶囊 · 从预览/编辑后的草稿创建回忆工程：
     * - [TimeCapsuleLaunchAction.SAVE_DRAFT]：只保存到项目页并提示；
     * - [TimeCapsuleLaunchAction.OPEN_EDITOR]：保存后直接进入剪辑台继续精修；
     * - [TimeCapsuleLaunchAction.EXPORT_NOW]：保存后立即复用既有 [startTimelineExport]（Media3 离线导出）导出成片。
     */
    fun createTimeCapsuleDraftProject(edit: TimeCapsuleDraftEdit, action: TimeCapsuleLaunchAction) {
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

    fun saveCoverToGallery(bitmap: Bitmap) {
        val app = getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) {
            val (saved, _) = GalleryMediaPublisher.publishImageToGallery(app, bitmap, "CueLens_Cover")
            _coverSavedMessage.value = if (saved) "已保存至系统相册 Pictures/CueLens" else "保存封面失败，请检查存储权限"
        }
    }

    fun loadWordTranscript(clip: ClipEntity) {
        viewModelScope.launch {
            _isTranscribing.value = true
            val transcript = WordTranscriptEngine.transcribeClip(clip, _vlmConfig.value)
            _activeTranscript.value = transcript
            _isTranscribing.value = false
        }
    }

    fun dismissWordTranscript() {
        _activeTranscript.value = null
    }

    fun applyWordTranscriptEdit(clip: ClipEntity, updatedTokens: List<WordToken>) {
        viewModelScope.launch {
            val (cleanedText, newTrimRange) = WordTranscriptEngine.applyTokenDeletions(
                tokens = updatedTokens,
                clipDurationMs = clip.durationMs
            )
            if (cleanedText.isNotBlank()) {
                repository.updateClipBilingualSubtitle(clip.id, cleanedText, clip.subtitleEn)
            }
            if (newTrimRange != null) {
                repository.updateClipTrim(clip.id, newTrimRange.first, newTrimRange.second)
            }
            val deletedCount = updatedTokens.count { it.deleted }
            _planSummaryNote.value = if (deletedCount > 0) {
                "口播删词完成：已移除 $deletedCount 个词并更新字幕与入出点"
            } else {
                "已更新口播字幕文稿"
            }
            _activeTranscript.value = null
        }
    }

    fun exportSubtitleFile(format: String) {
        val project = activeProject.value ?: return
        val clips = activeClips.value.filter { it.includeInEdit }.sortedBy { it.timelineOrder }
        if (clips.isEmpty()) {
            _planSummaryNote.value = "请先保留至少一段已启用片段后再导出字幕"
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            val outFile = SubtitleExporter.exportSubtitleFile(
                context = getApplication(),
                projectTitle = project.title,
                clips = clips,
                format = format,
                subtitleCues = activeSubtitleCues.value
            )
            _subtitleExportPath.value = outFile.absolutePath
        }
    }

    fun exportTelemetryCsv() {
        viewModelScope.launch(Dispatchers.IO) {
            val list = repository.getTelemetryRecords()
            val file = TelemetryCsvExporter.exportCsv(getApplication(), list)
            _telemetryCsvPath.value = file.absolutePath
        }
    }

    fun clearTelemetryRecords() {
        viewModelScope.launch {
            repository.clearTelemetryRecords()
            _telemetryCsvPath.value = null
            _privacyDataMessage.value = "已清除本机端云遥测记录"
            _privacyDataRevision.value += 1
        }
    }

    // ------------------------------------------------------------------
    // 隐私与数据管理：本机数据盘点、局部清除与全部清除
    // ------------------------------------------------------------------

    private val _privacyDataMessage = MutableStateFlow<String?>(null)
    val privacyDataMessage: StateFlow<String?> = _privacyDataMessage.asStateFlow()

    /** 每次清除后自增，驱动面板重新扫描本机存储。 */
    private val _privacyDataRevision = MutableStateFlow(0)
    val privacyDataRevision: StateFlow<Int> = _privacyDataRevision.asStateFlow()

    private val _isWipingData = MutableStateFlow(false)
    val isWipingData: StateFlow<Boolean> = _isWipingData.asStateFlow()

    private val _storageHealthReport = MutableStateFlow<StorageHealthReport?>(null)
    val storageHealthReport: StateFlow<StorageHealthReport?> = _storageHealthReport.asStateFlow()

    private val _recycledClips = MutableStateFlow<List<RecycledClipItem>>(emptyList())
    val recycledClips: StateFlow<List<RecycledClipItem>> = _recycledClips.asStateFlow()

    private val _isCleaningStorage = MutableStateFlow(false)
    val isCleaningStorage: StateFlow<Boolean> = _isCleaningStorage.asStateFlow()

    fun refreshStorageHealthAndTrash() {
        viewModelScope.launch(Dispatchers.IO) {
            val app = getApplication<Application>()
            val trash = RecycleBinManager.loadItems(app)
            _recycledClips.value = trash

            val allProjectsList = repository.getAllProjectsOnce()
            val allClipsList = repository.getAllClipsOnce()
            val refs = buildSet<String> {
                allClipsList.forEach { clip ->
                    if (clip.thumbnailPath.isNotBlank()) add(clip.thumbnailPath)
                    if (clip.voiceoverPath.isNotBlank()) add(clip.voiceoverPath)
                    if (clip.filePath.isNotBlank()) add(clip.filePath)
                }
                allProjectsList.forEach { proj ->
                    if (proj.customBgmPath.isNotBlank()) add(proj.customBgmPath)
                    val ambPath = activeAmbiencePath(proj.id)
                    if (ambPath.isNotBlank()) add(ambPath)
                }
            }
            val report = StorageHealthEngine.scanOrphans(
                filesDir = app.filesDir,
                cacheDir = app.cacheDir,
                referencedPaths = refs,
                activeAmbiencePath = _activeProjectId.value?.let { activeAmbiencePath(it) }.orEmpty(),
                keepTimelapseFrames = false
            )
            _storageHealthReport.value = report
        }
    }

    fun cleanOrphanFiles() {
        val current = _storageHealthReport.value ?: return
        if (current.orphans.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            _isCleaningStorage.value = true
            try {
                val app = getApplication<Application>()
                val res = StorageHealthEngine.cleanOrphans(app.filesDir, app.cacheDir, current.orphans)
                _privacyDataMessage.value =
                    "已安全清理 ${res.deletedCount} 个孤儿文件，释放约 ${PrivacyDataFlowBuilder.formatBytes(res.freedBytes)}。"
                _privacyDataRevision.value += 1
                refreshStorageHealthAndTrash()
            } finally {
                _isCleaningStorage.value = false
            }
        }
    }

    fun restoreRecycledClip(item: RecycledClipItem) {
        viewModelScope.launch(Dispatchers.IO) {
            val app = getApplication<Application>()
            val projectExists = repository.getProject(item.originalProjectId) != null
            val targetProjectId = when {
                projectExists -> item.originalProjectId
                _activeProjectId.value != null -> _activeProjectId.value!!
                else -> repository.getAllProjectsOnce().firstOrNull()?.id
            }
            if (targetProjectId == null) {
                _privacyDataMessage.value = "请先创建一个项目后再恢复该片段。"
                return@launch
            }
            val restored = RecycleBinManager.restoreClipEntity(app, item, targetProjectId)
            if (restored != null) {
                val newId = repository.insertClipDirect(restored)
                _selectedPreviewClipId.value = newId
                _privacyDataMessage.value = "已恢复片段「${item.displayLabel}」。"
                _privacyDataRevision.value += 1
                refreshStorageHealthAndTrash()
            } else {
                _privacyDataMessage.value = "恢复失败：回收站快照已损坏。"
            }
        }
    }

    fun deleteRecycledClipPermanently(item: RecycledClipItem) {
        viewModelScope.launch(Dispatchers.IO) {
            RecycleBinManager.permanentlyDelete(getApplication(), item.id)
            _privacyDataMessage.value = "已彻底销毁「${item.displayLabel}」。"
            _privacyDataRevision.value += 1
            refreshStorageHealthAndTrash()
        }
    }

    fun emptyRecycleBin() {
        viewModelScope.launch(Dispatchers.IO) {
            val count = RecycleBinManager.emptyTrash(getApplication())
            _privacyDataMessage.value = "已清空回收站，彻底移除 $count 条记录。"
            _privacyDataRevision.value += 1
            refreshStorageHealthAndTrash()
        }
    }

    suspend fun scanLocalData(): List<LocalDataCategory> =
        LocalDataInventory.scan(getApplication(), hasApiKey = _vlmConfig.value.hasValidKey)

    fun dismissPrivacyDataMessage() {
        _privacyDataMessage.value = null
    }

    fun clearFeedbackCalibration() {
        viewModelScope.launch {
            // 同时清空内存中的校准存储与 SharedPreferences，避免下次 persist 又写回
            synchronized(feedbackPreferences) { feedbackPreferences.clear() }
            _calibrationRevision.value += 1
            _privacyDataMessage.value = "已清除反馈校准数据（景别 / 画质纠正与提示反馈）"
            _privacyDataRevision.value += 1
        }
    }

    // ------------------------------------------------------------------
    // 个人创作风格档案（Style DNA，纯本机统计，非 AI 模型，不上传）
    // ------------------------------------------------------------------

    private fun recordStyleDnaObservation(
        source: String,
        project: ProjectEntity?,
        clips: List<ClipEntity>,
        lutOverride: String? = null,
        styleOverride: String? = null,
        stanceRoleName: String = ""
    ) {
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

    fun updateStyleDnaOverrides(overrides: StyleDnaOverrides) {
        synchronized(styleDnaPreferences) {
            styleDnaPreferences.store().updateOverrides(overrides)
            styleDnaPreferences.persist()
            _styleDnaProfile.value = styleDnaPreferences.store().computeProfile()
        }
        if (!overrides.enabled) {
            _styleDnaAppliedBanner.value = null
        }
    }

    fun clearStyleDna() {
        synchronized(styleDnaPreferences) {
            styleDnaPreferences.clear()
            _styleDnaProfile.value = styleDnaPreferences.store().computeProfile()
        }
        _styleDnaAppliedBanner.value = null
        _privacyDataMessage.value = "已清除个人创作风格档案（Style DNA）与偏好覆盖"
        _privacyDataRevision.value += 1
    }

    fun applyStyleDnaToActiveProject() {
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

    fun revertStyleDnaForActiveProject() {
        undoLastDirectorCut()
        _styleDnaAppliedBanner.value = null
    }

    // ------------------------------------------------------------------
    // 实景 × 手账定格 / 动态路线过场（纯端侧 Canvas + Media3，非生成式模型）
    // ------------------------------------------------------------------

    fun buildTraveloguePlan(
        theme: TravelogueTheme,
        showRouteLine: Boolean,
        includeQuoteStamp: Boolean
    ): TraveloguePlan {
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

    fun dismissTravelogueMessage() {
        _travelogueMessage.value = null
    }

    fun generateAndInsertTravelogue(plan: TraveloguePlan) {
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

    fun removeTravelogueInterstitials() {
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

    // ------------------------------------------------------------------
    // 一旅多剪 · 同行多视角共创（纯端侧规则编排，零 Room 迁移）
    // ------------------------------------------------------------------

    fun dismissPerspectiveMessage() {
        _perspectiveMessage.value = null
    }

    fun updateClipContributorTag(clipId: Long, tag: String) {
        val clean = PerspectiveEngineInfo.normalizeTag(tag)
        viewModelScope.launch(Dispatchers.IO) {
            repository.updateClipContributorTag(clipId, clean)
            _perspectiveMessage.value = "已将片段拍摄者更新为「$clean」"
        }
    }

    fun assignAlternatingCompanionTags() {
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

    fun derivePerspectiveVersions() {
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

    fun clearConsentAuditLog() {
        PrivacyConsentStore.resetAllConsents(app)
        resetFeedbackInviteFlags()
        _privacyDataMessage.value = "已清除隐私授权审计日志；相关访问下次使用前会重新弹出说明"
        _privacyDataRevision.value += 1
    }

    fun clearApiKey() {
        val current = _vlmConfig.value
        if (!current.hasValidKey) return
        saveConfig(current.copy(apiKey = ""))
        _privacyDataMessage.value = "已清除本机保存的 API Key，云端路径全部关闭"
        _privacyDataRevision.value += 1
    }

    fun isApiKeyEncrypted(): Boolean = repository.isApiKeyEncrypted()

    /**
     * 全部本地数据清除：Room 全表 + 全部 SharedPreferences + 应用私有 / 外部私有 / 缓存目录，
     * 随后重置内存状态（当前项目、配置、反馈、聊天、导出状态等）。
     */
    fun wipeAllLocalData() {
        if (_isWipingData.value) return
        viewModelScope.launch {
            _isWipingData.value = true
            try {
                val result: LocalDataWipeResult = LocalDataWiper.wipeAll(getApplication())
                // 内存态复位：配置（Key 已清空）、反馈面板、校准存储、当前项目与剪辑会话
                _vlmConfig.value = repository.loadVlmConfig()
                synchronized(feedbackPreferences) { feedbackPreferences.clear() }
                synchronized(styleDnaPreferences) { styleDnaPreferences.clear() }
                _styleDnaProfile.value = styleDnaPreferences.store().computeProfile()
                _styleDnaAppliedBanner.value = null
                feedbackPanelPreferences.restore()
                _feedbackPanel.value = feedbackPanelPreferences.store().snapshot()
                _feedbackExportFiles.value = emptyList()
                _aiTransparencyExportFiles.value = emptyList()
                redactionUndoStacks.clear()
                _redactionUndoRevision.value += 1
                clearUndoHistory()
                clearVersionSwitchCheckpoint()
                _agentChatMessages.value = emptyList()
                _agentToolSteps.value = emptyList()
                _lastCutDiff.value = null
                _planSummaryNote.value = null
                _edgeNarrativeDraft.value = null
                _otioExportPath.value = null
                _subtitleExportPath.value = null
                _telemetryCsvPath.value = null
                _chapterExportPath.value = null
                _chapterMessage.value = null
                _activeTranscript.value = null
                _activeProjectId.value = null
                _selectedPreviewClipId.value = null
                _lockedSlotId.value = null
                _currentTab.value = CueTab.PROJECTS
                _exportStatus.value = ExportStatus.Idle
                _storageHealthReport.value = null
                _recycledClips.value = emptyList()
                LocalDataWiper.refreshWidgetAfterWipe(getApplication())
                _privacyDataMessage.value =
                    "已清除全部本地数据：${result.prefsCleared.size} 组偏好设置、${result.filesDeleted} 项文件/目录，释放约 " +
                        PrivacyDataFlowBuilder.formatBytes(result.bytesFreed) +
                        "；项目与片段元数据已清空。系统相册中已导出的成片不受影响。"
                _privacyDataRevision.value += 1
            } catch (e: Exception) {
                _privacyDataMessage.value = "清除本地数据失败：${e.message ?: "未知错误"}，请重试"
            } finally {
                _isWipingData.value = false
            }
        }
    }

    // ------------------------------------------------------------------
    // 体验反馈与评测面板（仅存本机、需同意、匿名导出）
    // ------------------------------------------------------------------

    private val app: Application get() = getApplication()

    private fun feedbackConsented(): Boolean =
        PrivacyConsentStore.hasConsented(app, PrivacyAccessType.FEEDBACK_PANEL)

    private fun mutateFeedbackPanel(block: (FeedbackPanelStore) -> Unit) {
        val store = feedbackPanelPreferences.store()
        block(store)
        feedbackPanelPreferences.persist()
        _feedbackPanel.value = store.snapshot()
    }

    /** 用户在同意弹窗中允许后调用：记录同意（复用现有同意机制）。 */
    fun consentFeedbackPanel() {
        PrivacyConsentStore.recordConsent(app, PrivacyAccessType.FEEDBACK_PANEL)
    }

    /** 导出完成后是否应该弹出非强制邀请（已同意 / 已提交 / 已静默则不打扰）。 */
    fun shouldInviteFeedbackAfterExport(): Boolean {
        val snap = _feedbackPanel.value
        return FeedbackInvitePolicy.shouldInviteAfterExport(
            hasConsented = feedbackConsented(),
            inviteMuted = snap.inviteMuted,
            feedbackCount = snap.feedbacks.size,
            softDismissCount = snap.inviteSoftDismissCount
        )
    }

    fun muteFeedbackInvite() = mutateFeedbackPanel { it.muteInvite() }

    fun softDismissFeedbackInvite() = mutateFeedbackPanel { it.softDismissInvite() }

    fun resetFeedbackInviteFlags() = mutateFeedbackPanel { it.resetInviteFlags() }

    /** 导出结束后记录成功 / 失败与耗时；仅在用户同意后统计。 */
    private fun recordExportOutcome(success: Boolean, startedAtMs: Long) {
        if (!feedbackConsented()) return
        mutateFeedbackPanel { it.recordExportOutcome(success, System.currentTimeMillis() - startedAtMs) }
    }

    fun submitTrialFeedback(input: TrialFeedbackInput) {
        viewModelScope.launch(Dispatchers.IO) {
            val snap = feedbackPanelPreferences.store().snapshot()
            val context = AnonymousContextBuilder.build(
                deviceModel = Build.MODEL ?: "",
                androidVersion = Build.VERSION.RELEASE ?: "",
                appVersionName = runCatching { app.packageManager.getPackageInfo(app.packageName, 0).versionName ?: "" }
                    .getOrDefault(""),
                hasApiKey = _vlmConfig.value.apiKey.isNotBlank(),
                exportSuccessCount = snap.exportSuccessCount,
                exportFailCount = snap.exportFailCount,
                exportDurationSamplesMs = snap.exportDurationSamplesMs,
                telemetryRecords = repository.getTelemetryRecords()
            )
            synchronized(feedbackPanelPreferences) {
                val store = feedbackPanelPreferences.store()
                val added = store.addFeedback(input, context)
                if (added != null) feedbackPanelPreferences.persist()
                _feedbackPanel.value = store.snapshot()
                _feedbackPanelMessage.value = if (added != null) "已收录反馈 #${added.id}（仅存本机，共 ${store.snapshot().feedbacks.size} 条）" else "提交失败：请先选择整体满意度（1–5 星）"
            }
        }
    }

    fun deleteFeedback(id: Long) {
        mutateFeedbackPanel { if (it.deleteFeedback(id)) _feedbackPanelMessage.value = "已删除反馈 #$id" }
    }

    /** 新建（id == 0）或更新一条对照评测记录。 */
    fun saveComparison(record: ComparisonRecord) {
        var ok = false
        mutateFeedbackPanel {
            ok = if (record.id == 0L) {
                it.addComparison(record.scene, record.cueLens, record.baseline) != null
            } else {
                it.updateComparison(record)
            }
        }
        _feedbackPanelMessage.value = if (ok) {
            if (record.id == 0L) "已新增对照记录（共 ${_feedbackPanel.value.comparisons.size} 条）" else "已更新对照记录 #${record.id}"
        } else {
            "保存失败：请检查素材数 ≥ 废片数、耗时 ≥ 0、评分 1–5"
        }
    }

    fun deleteComparison(id: Long) {
        mutateFeedbackPanel { if (it.deleteComparison(id)) _feedbackPanelMessage.value = "已删除对照记录 #$id" }
    }

    /** 导出匿名 CSV（反馈 + 对照）与 Markdown 汇总报告到应用外部私有目录。 */
    fun exportFeedbackPanel() {
        viewModelScope.launch(Dispatchers.IO) {
            val result = runCatching {
                FeedbackPanelFileExporter.exportAll(app, feedbackPanelPreferences.store().snapshot())
            }
            result.onSuccess { files ->
                _feedbackExportFiles.value = files.allPaths
                _feedbackPanelMessage.value = "已导出 3 个匿名文件（CSV ×2 + Markdown 报告），可在「汇总与导出」中分享"
            }.onFailure { e ->
                _feedbackPanelMessage.value = "导出失败：${e.message ?: "未知错误"}"
            }
        }
    }

    fun clearFeedbackPanel() {
        mutateFeedbackPanel { it.clearAllData() }
        _feedbackExportFiles.value = emptyList()
        _feedbackPanelMessage.value = "已清除全部反馈与对照评测数据（本机）"
        _privacyDataRevision.value += 1
    }

    fun dismissFeedbackPanelMessage() {
        _feedbackPanelMessage.value = null
    }

    /** 将 AI 决策说明导出为纯文本 + Markdown（应用外部私有目录 Documents/CueLens/transparency/）。 */
    fun exportAiTransparency(report: AiTransparencyReport) {
        viewModelScope.launch(Dispatchers.IO) {
            val result = runCatching { AiTransparencyFileExporter.exportAll(app, report) }
            result.onSuccess { files ->
                _aiTransparencyExportFiles.value = files.allPaths
                _aiTransparencyMessage.value = "已导出 AI 决策说明（TXT + Markdown），可在「导出说明」页签分享"
            }.onFailure { e ->
                _aiTransparencyMessage.value = "导出失败：${e.message ?: "未知错误"}"
            }
        }
    }

    fun dismissAiTransparencyMessage() {
        _aiTransparencyMessage.value = null
    }

    /** 打开新的创作回执会话前清空上一次的导出文件与提示，避免把旧回执文件误认为当前回执的导出结果。 */
    fun resetCreationReceiptOutputs() {
        _creationReceiptExportFiles.value = emptyList()
        _creationReceiptMessage.value = null
    }

    fun dismissCreationReceiptMessage() {
        _creationReceiptMessage.value = null
    }

    /** 将创作回执导出为 JSON + 易读 TXT + Markdown + 可打印 HTML（Documents/CueLens/receipts/）。 */
    fun exportCreationReceipt(receipt: CreationReceipt) {
        viewModelScope.launch(Dispatchers.IO) {
            val result = runCatching { CreationReceiptFileExporter.exportAll(app, receipt) }
            result.onSuccess { files ->
                _creationReceiptExportFiles.value = files.allPaths
                _creationReceiptMessage.value = "已导出创作回执 ${receipt.receiptNo}（JSON + TXT + Markdown + 可打印 HTML），可在「导出与核验」页签分享"
            }.onFailure { e ->
                _creationReceiptMessage.value = "导出创作回执失败：${e.message ?: "未知错误"}"
            }
        }
    }

    /** 将回执编号贴纸写入系统相册 Pictures/CueLens（复用 GalleryMediaPublisher；写入后回收位图）。 */
    fun saveCreationReceiptSticker(bitmap: Bitmap, fileNamePrefix: String) {
        val app = getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) {
            val prefix = fileNamePrefix.ifBlank { "CueLens_Receipt" }
            val (saved, _) = runCatching {
                GalleryMediaPublisher.publishImageToGallery(app, bitmap, prefix)
            }.getOrDefault(false to null)
            runCatching { if (!bitmap.isRecycled) bitmap.recycle() }
            _creationReceiptMessage.value = if (saved) {
                "已保存回执编号贴纸至系统相册 Pictures/CueLens（1080×1080 JPG · 文本编号贴纸，非二维码）"
            } else {
                "保存回执编号贴纸失败，请检查存储权限后重试"
            }
        }
    }

    /**
     * 导出前生成「成片 → 回执编号 + MP4 metadata 键值」：
     * 回执编号 + AI 辅助声明写入导出 MP4 的 mdta 元数据；导出成功后由调用方按成片路径记入 ExportReceiptStore，
     * 之后从导出页生成的创作回执会沿用同一编号并展示实际写入的键值。
     */
    private fun prepareExportLinkedReceipt(
        project: ProjectEntity,
        exportedClips: List<ClipEntity>,
        issuedAtMs: Long,
        variantLabel: String
    ): LinkedExportInfo {
        val receiptNo = CreationReceiptBuilder.issueReceiptNo(project, exportedClips, issuedAtMs, variantLabel)
        val config = _vlmConfig.value
        val report = AiTransparencyBuilder.build(
            project = project,
            clips = activeClips.value,
            facts = activeFactChecks.value,
            motions = activeMotionOverlays.value,
            sfx = activeSfxEvents.value,
            cues = activeSubtitleCues.value,
            telemetry = telemetryRecords.value,
            hasValidKey = config.hasValidKey,
            cloudModel = config.model,
            aiDisclosureEnabled = config.aiDisclosureEnabled
        )
        val entries = CreationReceiptBuilder.buildMp4MetadataEntries(receiptNo, config.aiDisclosureEnabled, report)
        return LinkedExportInfo(receiptNo = receiptNo, issuedAtMs = issuedAtMs, metadataEntries = entries)
    }

    fun startLanReceiver() {
        val app = getApplication<Application>()
        val destDir = File(app.filesDir, "clips")
        lanRelayController.startReceiver(
            destDir = destDir,
            onClipReceived = { meta, file, elapsedMs ->
                viewModelScope.launch {
                    var targetId = _activeProjectId.value
                    if (targetId == null) {
                        targetId = repository.createProject(
                            title = meta.projectTitle.ifBlank { "平板接力粗剪" },
                            template = SceneTemplate.CUSTOM,
                            customIntent = meta.userIntent.ifBlank { "手机随拍后通过局域网直传至平板精剪" }
                        )
                        _activeProjectId.value = targetId
                    }
                    repository.updateProjectAspectRatio(targetId, ExportAspectRatio.fromNameSafe(meta.aspectRatio))
                    repository.updateProjectColorLut(targetId, ColorLutPreset.fromNameSafe(meta.colorLut))
                    repository.updateProjectBgm(targetId, BgmTrack.fromNameSafe(meta.bgmTrack))
                    repository.updateProjectStyle(targetId, NarrativeStyle.fromNameSafe(meta.narrativeStyle))
                    val clipId = repository.saveRelayedClip(
                        projectId = targetId,
                        filePath = file.absolutePath,
                        durationMs = meta.durationMs,
                        shotType = ShotType.fromNameSafe(meta.shotType),
                        sharpness = meta.sharpnessScore,
                        exposure = meta.exposureScore,
                        stability = meta.stabilityScore,
                        voiceNote = meta.voiceNote
                    )
                    repository.updateClipContributorTag(clipId, "同行伙伴机位")
                    if (meta.trimEndMs > meta.trimStartMs) {
                        repository.updateClipTrim(clipId, meta.trimStartMs, meta.trimEndMs)
                    }
                    if (meta.speed != 1.0f) {
                        repository.updateClipSpeed(clipId, meta.speed)
                    }
                    if (meta.transitionType != "NONE") {
                        repository.updateClipTransition(clipId, ClipTransition.fromNameSafe(meta.transitionType))
                    }
                    if (meta.volumeGain != 1.0f) {
                        repository.updateClipVolume(clipId, meta.volumeGain)
                    }
                    if (meta.subtitleDraft.isNotBlank() || meta.subtitleEn.isNotBlank()) {
                        repository.updateClipBilingualSubtitle(clipId, meta.subtitleDraft, meta.subtitleEn)
                    }
                    if (meta.bookmarksJson.isNotBlank()) {
                        repository.updateClipBookmarks(clipId, meta.bookmarksJson)
                    }
                    if (meta.subtitleCuesJson.isNotBlank()) {
                        val cues = runCatching {
                            val arr = JSONArray(meta.subtitleCuesJson)
                            (0 until arr.length()).mapNotNull { i ->
                                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                                SubtitleCueEntity(
                                    projectId = targetId,
                                    clipId = clipId,
                                    startMs = o.optLong("startMs", 0L),
                                    endMs = o.optLong("endMs", 1500L),
                                    textZh = o.optString("textZh", ""),
                                    textEn = o.optString("textEn", "")
                                )
                            }
                        }.getOrDefault(emptyList())
                        if (cues.isNotEmpty()) {
                            repository.replaceSubtitleCuesForClip(targetId, clipId, cues)
                        }
                    }
                    enrichClipInBackground(targetId, clipId, file.absolutePath, meta.durationMs, meta.voiceNote)
                    _selectedPreviewClipId.value = clipId
                    val speedMbps = ((file.length() * 8.0 / 1_000_000.0) / (elapsedMs.coerceAtLeast(1L) / 1000.0)).toFloat()
                    repository.recordTelemetry(
                        projectId = targetId,
                        taskType = "LAN_RELAY_RX",
                        engineLabel = "NSD+HTTP LAN Direct",
                        rawVideoBytes = file.length(),
                        cloudPayloadBytes = 0L,
                        edgeLatencyMs = elapsedMs,
                        cloudLatencyMs = 0L,
                        toolStepsCount = 1,
                        note = "接收 ${meta.fileName} (${file.length() / 1024}KB)"
                    )
                    _lanRelayState.value = _lanRelayState.value.copy(
                        statusMessage = "已接收手机素材「${meta.fileName}」并自动入库（标记为同行伙伴机位），可切到平板剪辑台查看，或在「多机位自动对齐」中做端侧音频对齐",
                        lastTransferSpeedMbps = speedMbps
                    )
                }
            },
            onStarted = { ip, port ->
                _lanRelayState.value = _lanRelayState.value.copy(
                    isReceiving = true,
                    localAddress = "$ip:$port",
                    statusMessage = "平板接收服务已就绪：$ip:$port（已广播 _cuelens._tcp.）"
                )
            },
            onError = { msg ->
                _lanRelayState.value = _lanRelayState.value.copy(
                    isReceiving = false,
                    statusMessage = "启动接收服务异常：$msg"
                )
            }
        )
    }

    fun startLanDiscovery() {
        _lanRelayState.value = _lanRelayState.value.copy(
            statusMessage = "正在搜索同一 Wi-Fi 下的 CueLens 设备..."
        )
        lanRelayController.startDiscovery { peers ->
            _lanRelayState.value = _lanRelayState.value.copy(
                discoveredPeers = peers,
                statusMessage = if (peers.isEmpty()) "暂未发现广播端，也可直接输入平板 IP:端口" else "发现 ${peers.size} 台设备"
            )
        }
    }

    fun stopLanRelay() {
        lanRelayController.release()
        _lanRelayState.value = LanRelayState(statusMessage = "已关闭局域网拍剪接力")
    }

    fun pushActiveProjectToPeer(host: String, port: Int) {
        val clips = activeClips.value
        val project = activeProject.value
        val projectTitle = project?.title ?: "随拍接力"
        val pid = _activeProjectId.value ?: 0L
        val allCues = activeSubtitleCues.value.groupBy { it.clipId }
        if (clips.isEmpty()) {
            _lanRelayState.value = _lanRelayState.value.copy(statusMessage = "当前项目暂无可推送的视频片段")
            return
        }
        viewModelScope.launch {
            _lanRelayState.value = _lanRelayState.value.copy(statusMessage = "正在推流 ${clips.size} 段原片与工程元数据到 $host:$port ...")
            var okCount = 0
            var totalBytes = 0L
            var totalMs = 0L
            var lastMsg = ""
            var lastSpeed = 0f

            withContext(Dispatchers.IO) {
                clips.forEach { clip ->
                    val f = File(clip.filePath)
                    if (f.exists() && f.length() > 0L) {
                        val cuesArr = JSONArray().apply {
                            allCues[clip.id].orEmpty().forEach { cue ->
                                put(
                                    JSONObject()
                                        .put("startMs", cue.startMs)
                                        .put("endMs", cue.endMs)
                                        .put("textZh", cue.textZh)
                                        .put("textEn", cue.textEn)
                                )
                            }
                        }
                        val meta = RelayClipMetadata(
                            projectTitle = projectTitle,
                            durationMs = clip.durationMs,
                            shotType = clip.shotType,
                            sharpnessScore = clip.sharpnessScore,
                            exposureScore = clip.exposureScore,
                            stabilityScore = clip.stabilityScore,
                            voiceNote = clip.voiceNote,
                            fileName = f.name,
                            trimStartMs = clip.trimStartMs,
                            trimEndMs = clip.trimEndMs,
                            speed = clip.speed,
                            transitionType = clip.transitionType,
                            volumeGain = clip.volumeGain,
                            subtitleDraft = clip.subtitleDraft,
                            subtitleEn = clip.subtitleEn,
                            visualTags = clip.visualTags,
                            bookmarksJson = clip.bookmarksJson,
                            subtitleCuesJson = cuesArr.toString(),
                            aspectRatio = project?.aspectRatio ?: "ORIGINAL",
                            colorLut = project?.colorLut ?: "ORIGINAL",
                            bgmTrack = project?.bgmTrack ?: "CAFE_LOFI",
                            narrativeStyle = project?.narrativeStyle ?: "GUIDE",
                            userIntent = project?.userIntent.orEmpty()
                        )
                        val res = LanRelayTransport.sendClipToHost(host, port, f, meta)
                        lastMsg = res.message
                        if (res.success) {
                            okCount++
                            totalBytes += res.bytesSent
                            totalMs += res.elapsedMs
                            lastSpeed = res.speedMbps
                        }
                    }
                }
            }
            if (okCount > 0) {
                repository.recordTelemetry(
                    projectId = pid,
                    taskType = "LAN_RELAY_TX",
                    engineLabel = "NSD+HTTP LAN Direct",
                    rawVideoBytes = totalBytes,
                    cloudPayloadBytes = 0L,
                    edgeLatencyMs = totalMs,
                    cloudLatencyMs = 0L,
                    toolStepsCount = okCount,
                    note = "推流 $okCount 段原片至 $host:$port"
                )
            }
            _lanRelayState.value = _lanRelayState.value.copy(
                statusMessage = if (okCount > 0) "已直传 $okCount 段原片到平板（$lastMsg）" else lastMsg.ifBlank { "推送失败，请确认平板接收端地址" },
                lastTransferSpeedMbps = lastSpeed
            )
        }
    }

    fun createFileShareIntent(filePath: String, mimeType: String): Intent? {
        val file = File(filePath)
        if (!file.exists()) return null
        val context = getApplication<Application>()
        val uri = FileProvider.getUriForFile(context, "com.cuelens.app.fileprovider", file)
        return Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    fun dismissCutDiff() {
        _lastCutDiff.value = null
    }

    fun undoLastDirectorCut() {
        val projectId = _activeProjectId.value ?: return
        val entry = timelineHistory.undo() ?: return
        syncHistoryState()
        viewModelScope.launch {
            repository.restoreSnapshots(projectId, entry.before)
            _lastCutDiff.value = null
            _planSummaryNote.value = "已撤销「${entry.label}」，恢复上一步时间线"
        }
    }

    fun redoLastDirectorCut() {
        val projectId = _activeProjectId.value ?: return
        val entry = timelineHistory.redo() ?: return
        syncHistoryState()
        viewModelScope.launch {
            repository.restoreSnapshots(projectId, entry.after)
            _planSummaryNote.value = "已重做「${entry.label}」"
        }
    }

    fun jumpToHistoryIndex(targetIndex: Int) {
        val projectId = _activeProjectId.value ?: return
        val snapshots = timelineHistory.jumpTo(targetIndex) ?: return
        syncHistoryState()
        viewModelScope.launch {
            repository.restoreSnapshots(projectId, snapshots)
            _planSummaryNote.value = if (targetIndex < 0) "已回到本轮最初状态" else "已跳转到历史步骤 #${targetIndex + 1}"
        }
    }

    fun updateLiveMetrics(metrics: FrameMetrics) {
        _liveMetrics.value = metrics
    }

    fun saveRecordedClip(
        filePath: String,
        durationMs: Long,
        voiceNote: String,
        locationHint: String = "",
        bookmarksJson: String = ""
    ) {
        val projectId = _activeProjectId.value ?: return
        val snapshot = _liveMetrics.value
        val locked = _lockedSlotId.value
        viewModelScope.launch {
            val clipId = repository.saveCapturedClip(
                projectId = projectId,
                filePath = filePath,
                durationMs = durationMs,
                metrics = snapshot,
                voiceNote = voiceNote,
                locationHint = locationHint,
                lockedSlotId = locked,
                bookmarksJson = bookmarksJson
            )
            _lastCapturedClipId.value = clipId
            _selectedPreviewClipId.value = clipId
            _lockedSlotId.value = null
            enrichClipInBackground(projectId, clipId, filePath, durationMs, voiceNote)
        }
    }

    fun importVideosFromGallery(uris: List<Uri>, navigateToEdit: Boolean = false) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            _isImporting.value = true
            var targetId = _activeProjectId.value
            if (targetId == null) {
                targetId = repository.createProject(
                    title = "相册导入随拍",
                    template = SceneTemplate.CUSTOM,
                    customIntent = "将已有视频素材梳理为个人叙事短片"
                )
                _activeProjectId.value = targetId
            }
            var lastId: Long? = null
            uris.forEach { uri ->
                val cid = repository.importExternalMedia(targetId, uri)
                if (cid != null) {
                    lastId = cid
                    val imported = repository.getClipsForProject(targetId).firstOrNull { it.id == cid }
                    if (imported != null) {
                        enrichClipInBackground(targetId, cid, imported.filePath, imported.durationMs, imported.voiceNote)
                    }
                }
            }
            if (lastId != null) {
                _lastCapturedClipId.value = lastId
                _selectedPreviewClipId.value = lastId
                if (navigateToEdit) {
                    _currentTab.value = CueTab.EDIT
                }
            }
            _isImporting.value = false
        }
    }

    /**
     * 拍后/导入后台静默管线（P0-1 + P1-3）：
     * 1) 提取 1D 音频波形条供 NLE 音轨可视化；
     * 2) 计算 24 维视觉语义向量与画面标签（支持无声空镜以文搜画）；
     * 3) 若端侧 Sherpa-ONNX 模型已就绪且尚无口述场记，自动后台听写原话填入 voiceNote 与双语时间轴字幕。
     */
    private fun enrichClipInBackground(
        projectId: Long,
        clipId: Long,
        filePath: String,
        durationMs: Long,
        initialVoiceNote: String
    ) {
        val app = getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) {
            val file = File(filePath)
            if (!file.exists()) return@launch

            val bars = AudioBeatDetector.extractWaveformBars(file, barCount = 32)
            repository.updateClipWaveform(clipId, AudioBeatDetector.encodeFloatListJson(bars))

            if (projectId == 0L) return@launch
            val profile = EdgeVisualSemanticEngine.analyzeClipVisuals(filePath, durationMs, EdgeVisionAndroidLoader.from(app))
            if (profile != null) {
                repository.updateClipVisualSemantics(
                    clipId = clipId,
                    tagsCsv = profile.tags.joinToString(","),
                    embeddingCsv = EdgeVisualSemanticEngine.encodeEmbeddingCsv(profile.embedding)
                )
            }
            // 可插拔 MobileCLIP 语义索引：仅当后端启用（资产校验通过且注入了端侧推理运行时）时抽关键帧并缓存 512 维向量；
            // 当前构建默认未启用（回退 24 维特征），此分支不执行、不产生额外耗时
            runCatching {
                val semanticService = SemanticAlbumServices.service(app)
                if (semanticService.isNeuralActive()) {
                    val stub = ClipEntity(
                        id = clipId,
                        projectId = projectId,
                        filePath = filePath,
                        durationMs = durationMs,
                        shotType = "",
                        sharpnessScore = 0,
                        exposureScore = 0,
                        stabilityScore = 0,
                        engineTag = ""
                    )
                    MobileClipKeyframeExtractor.indexClipIfActive(semanticService, stub)
                }
            }

            if (initialVoiceNote.isBlank() && EdgeAsrModelManager.getInstalledModel(app) != null) {
                val extracted = VideoAudioExtractor.extractClipAudioToWav(app, filePath, 0L, durationMs)
                if (extracted != null && extracted.hasAudibleAudio) {
                    val asrRes = EdgeOfflineAsrEngine.transcribePcm16k(
                        context = app,
                        pcm16k = extracted.mono16kSamples,
                        clipStartOffsetMs = 0L,
                        clipDurationMs = durationMs
                    )
                    if (asrRes != null && asrRes.cues.isNotEmpty()) {
                        val fullText = asrRes.cues.joinToString("，") { it.textZh.trim() }.trim()
                        if (fullText.isNotEmpty()) {
                            repository.updateClipVoiceNote(clipId, fullText)
                            val cues = asrRes.cues.map { seg ->
                                SubtitleCueEntity(
                                    projectId = projectId,
                                    clipId = clipId,
                                    startMs = seg.startMs,
                                    endMs = seg.endMs,
                                    textZh = seg.textZh,
                                    textEn = seg.textEn
                                )
                            }
                            repository.replaceSubtitleCuesForClip(projectId, clipId, cues)
                            val allClips = repository.getClipsForProject(projectId)
                            val facts = NarrativePlannerClient.extractFactsFromNotes(allClips)
                            if (facts.isNotEmpty()) {
                                repository.replaceFactChecks(projectId, facts)
                            }
                        }
                    }
                    runCatching { extracted.wavFile.delete() }
                }
            }
        }
    }

    fun attachVoiceNoteToClip(clipId: Long, voiceNote: String) {
        viewModelScope.launch {
            val parsed = VoiceAutoTagEngine.parse(voiceNote)
            repository.updateClipVoiceNote(clipId, parsed.formattedNote)
            if (parsed.lockSuggested) {
                repository.updateClipUserLocked(clipId, true)
                _planSummaryNote.value = "已自动打标（${parsed.summaryLabel}）并锁定保留"
            } else if (parsed.excludeSuggested) {
                repository.updateClipInclude(clipId, false)
                _planSummaryNote.value = "已自动打标（${parsed.summaryLabel}）并暂移出入剪"
            } else if (parsed.summaryLabel.isNotBlank()) {
                _planSummaryNote.value = "已自动打标：${parsed.summaryLabel}"
            }
        }
    }

    fun toggleClipIncluded(clipId: Long, included: Boolean) {
        viewModelScope.launch {
            repository.updateClipInclude(clipId, included)
        }
    }

    fun moveClipOrder(clipId: Long, delta: Int) {
        val projectId = _activeProjectId.value ?: return
        viewModelScope.launch {
            repository.moveClipOrder(projectId, clipId, delta)
        }
    }

    fun updateClipSubtitle(clipId: Long, subtitle: String) {
        viewModelScope.launch {
            repository.updateClipSubtitle(clipId, subtitle)
        }
    }

    fun updateClipBilingualSubtitle(clipId: Long, zh: String, en: String) {
        viewModelScope.launch {
            repository.updateClipBilingualSubtitle(clipId, zh, en)
        }
    }

    fun updateSubtitleCuesForClip(clipId: Long, cues: List<SubtitleCueEntity>) {
        val projectId = _activeProjectId.value ?: return
        viewModelScope.launch {
            repository.replaceSubtitleCuesForClip(projectId, clipId, cues)
        }
    }

    fun deleteMotionOverlay(overlayId: Long) {
        viewModelScope.launch {
            repository.deleteMotionOverlay(overlayId)
        }
    }

    fun deleteSfxEvent(eventId: Long) {
        viewModelScope.launch {
            repository.deleteSfxEvent(eventId)
        }
    }

    fun clearAgentChatHistory() {
        _agentChatMessages.value = emptyList()
    }

    fun toggleClipUserLock(clipId: Long, locked: Boolean) {
        viewModelScope.launch {
            repository.updateClipUserLocked(clipId, locked)
            _planSummaryNote.value = if (locked) {
                "已锁定该片段：全片 AI 编排将跳过覆盖，保留你的人工精修"
            } else {
                "已解除该片段锁定"
            }
        }
    }

    fun updateClipColorAdjust(clipId: Long, brightness: Float, contrast: Float, saturation: Float, vignette: Float) {
        viewModelScope.launch {
            repository.updateClipColorAdjust(clipId, brightness, contrast, saturation, vignette)
            _previewRevision.value = _previewRevision.value + 1
        }
    }

    fun updateClipTransform(clipId: Long, rotationDeg: Int, mirrorHorizontal: Boolean, scaleZoom: Float) {
        viewModelScope.launch {
            repository.updateClipTransform(clipId, rotationDeg, mirrorHorizontal, scaleZoom)
            _previewRevision.value = _previewRevision.value + 1
        }
    }

    fun updateClipKenBurns(clipId: Long, mode: KenBurnsMode) {
        viewModelScope.launch {
            repository.updateClipKenBurns(clipId, mode)
            _previewRevision.value = _previewRevision.value + 1
        }
    }

    fun updateClipAudioFades(clipId: Long, fadeInMs: Long, fadeOutMs: Long) {
        viewModelScope.launch {
            repository.updateClipAudioFades(clipId, fadeInMs, fadeOutMs)
        }
    }

    fun duplicateClip(clipId: Long) {
        viewModelScope.launch {
            val newId = repository.duplicateClip(clipId)
            if (newId != null) {
                _selectedPreviewClipId.value = newId
                _previewRevision.value = _previewRevision.value + 1
                _planSummaryNote.value = "已在时间轴中生成片段副本"
            }
        }
    }

    fun resetClipEdits(clipId: Long) {
        viewModelScope.launch {
            repository.resetClipEdits(clipId)
            _previewRevision.value = _previewRevision.value + 1
            _planSummaryNote.value = "已将该片段恢复为原片默认参数"
        }
    }

    fun autoSnapToBgmBeats() {
        val pid = _activeProjectId.value ?: return
        viewModelScope.launch {
            val count = repository.autoSnapClipsToBgmBeats(pid)
            _previewRevision.value = _previewRevision.value + 1
            _planSummaryNote.value = if (count > 0) {
                "已将 $count 段未锁定镜头自动对齐至当前配乐节拍"
            } else {
                "当前片段已贴合节拍网格或被用户锁定"
            }
        }
    }

    fun setSubtitleStyle(style: SubtitleStylePreset) {
        val pid = _activeProjectId.value ?: return
        viewModelScope.launch {
            repository.updateProjectSubtitleStyle(pid, style)
        }
    }

    fun applyCreativeScriptToProject() {
        val proj = activeProject.value ?: return
        val tpl = SceneTemplate.entries.firstOrNull { it.name == proj.templateName } ?: SceneTemplate.CUSTOM
        val beats = CreativeScriptGenerator.generateScript(tpl, proj.title, proj.userIntent)
        val specs = beats.map { b -> Triple(b.title, b.shotType, "${b.spokenCue}（${b.cameraDirection}）") }
        viewModelScope.launch {
            repository.replaceProjectSlots(proj.id, specs)
            _planSummaryNote.value = "已为「${proj.title}」生成 5 镜故事创意脚本并同步至相机提词条"
        }
    }

    fun importSharedShotList(plan: SharedShotListPlan) {
        viewModelScope.launch {
            val tpl = SceneTemplate.entries.firstOrNull { it.name == plan.templateName } ?: SceneTemplate.CUSTOM
            val projectId = repository.createProject(
                title = plan.title,
                template = tpl,
                customIntent = plan.userIntent
            )
            val specs = plan.slots.map { s ->
                Triple(s.title, ShotType.fromNameSafe(s.shotType), s.guidance)
            }
            repository.replaceProjectSlots(projectId, specs)
            _activeProjectId.value = projectId
            _currentTab.value = CueTab.CAMERA
            _planSummaryNote.value = "已导入同伴拍单「${plan.title}」（${specs.size} 镜），可直接开拍"
        }
    }

    fun exportOtioProject(includeChapters: Boolean = true) {
        val project = activeProject.value ?: return
        val clips = activeClips.value
        val motions = activeMotionOverlays.value
        val subtitleCues = activeSubtitleCues.value
        val chapters = if (includeChapters) activeChapters.value.chapters else emptyList()
        viewModelScope.launch(Dispatchers.IO) {
            val file = OtioProjectExporter.exportToFile(
                context = getApplication(),
                project = project,
                clips = clips,
                motions = motions,
                subtitleCues = subtitleCues,
                chapters = chapters
            )
            _otioExportPath.value = file.absolutePath
            _planSummaryNote.value = "已导出 OpenTimelineIO 工程文件：${file.name}（兼容 DaVinci / Premiere / Final Cut" +
                if (chapters.isNotEmpty()) "，含 ${chapters.size} 个章节标记）" else "）"
        }
    }

    fun runOneSentenceAgentEdit(
        instruction: String,
        targetClipId: Long? = null,
        playheadSourceMs: Long? = null
    ) {
        val project = activeProject.value ?: return
        val clips = activeClips.value
        if (clips.isEmpty()) {
            _planSummaryNote.value = "请先录制或导入至少一段视频素材"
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

        val cleanPrompt = instruction.ifBlank { "全套智能精剪与字幕包装" }
        val userMsg = AgentChatMessage(
            id = System.nanoTime(),
            isUser = true,
            text = cleanPrompt,
            targetClipId = targetClipId
        )
        val priorHistory = _agentChatMessages.value
        _agentChatMessages.value = (priorHistory + userMsg).takeLast(12)

        viewModelScope.launch {
            _isPlanning.value = true
            val report = VideoEditAgent.runOneSentenceEdit(
                context = getApplication(),
                repository = repository,
                project = project,
                clips = clips,
                userInstruction = instruction,
                config = _vlmConfig.value,
                targetClipId = targetClipId,
                playheadSourceMs = playheadSourceMs,
                chatHistory = priorHistory,
                edgeProvider = EdgeNarrativeAndroid.provider(getApplication(), _vlmConfig.value)
            )
            pushUndoSnapshots(beforeSnapshots, "AI 剪辑师编排")
            _agentToolSteps.value = report.toolSteps
            val diagNote = report.diagnostics.joinToString("；") { it.message }
            val aiMsg = AgentChatMessage(
                id = System.nanoTime(),
                isUser = false,
                text = report.summaryNote.ifBlank { "已完成编排" },
                targetClipId = targetClipId,
                toolCallsSummary = report.toolSteps
                    .filter { it.toolName != "timeline_get" }
                    .takeLast(4)
                    .map { "${it.toolName}: ${it.resultSummary}" },
                diagnosticNote = diagNote
            )
            _agentChatMessages.value = (_agentChatMessages.value + aiMsg).takeLast(12)
            _lastCutDiff.value = report.diff
            _edgeNarrativeDraft.value = report.edgeNarrative
            _planSummaryNote.value = "${report.engineLabel} · ${report.summaryNote}"
            _previewRevision.value = _previewRevision.value + 1
            _isPlanning.value = false
        }
    }

    fun updateClipTrim(clipId: Long, startMs: Long, endMs: Long) {
        viewModelScope.launch {
            repository.updateClipTrim(clipId, startMs, endMs)
        }
    }

    fun autoTrimAllClips() {
        val projectId = _activeProjectId.value ?: return
        viewModelScope.launch {
            val count = repository.autoTrimProjectClips(projectId)
            _planSummaryNote.value = if (count > 0) {
                "已为 $count 段素材自动去除首尾各 0.4s 起手/收手废帧"
            } else {
                "当前片段时长较短（≤2.2s），保持完整区间"
            }
        }
    }

    fun deleteClip(clipId: Long) {
        viewModelScope.launch {
            val target = repository.getClip(clipId)
            if (target != null) {
                val allClipsNow = repository.getAllClipsOnce()
                val shared = allClipsNow.any { it.id != target.id && it.filePath == target.filePath && target.filePath.isNotBlank() }
                val projectTitle = repository.getProject(target.projectId)?.title.orEmpty()
                withContext(Dispatchers.IO) {
                    RecycleBinManager.moveClipToTrash(
                        context = getApplication(),
                        clip = target,
                        projectTitle = projectTitle,
                        sharedByOtherClip = shared
                    )
                }
                _planSummaryNote.value = "已移入安全回收站（30 天内可在「存储体检与回收站」恢复）"
                _privacyDataRevision.value += 1
            }
            repository.deleteClip(clipId)
            if (_selectedPreviewClipId.value == clipId) {
                _selectedPreviewClipId.value = null
            }
            refreshStorageHealthAndTrash()
        }
    }

    fun importClipFromAlbum(sourceClip: ClipEntity) {
        viewModelScope.launch {
            var targetId = _activeProjectId.value
            if (targetId == null) {
                targetId = repository.createProject(
                    title = "相册灵感混剪",
                    template = SceneTemplate.CUSTOM,
                    customIntent = "整理过往素材生成个人回顾短片"
                )
                _activeProjectId.value = targetId
            }
            val newId = repository.importClipToProject(targetId, sourceClip)
            _selectedPreviewClipId.value = newId
            _currentTab.value = CueTab.EDIT
        }
    }

    fun runNarrativePlan(editInstruction: String) {
        val project = activeProject.value ?: return
        val clips = activeClips.value
        if (clips.isEmpty()) {
            _planSummaryNote.value = "请先录制或导入至少一段视频素材"
            return
        }
        val style = NarrativeStyle.fromNameSafe(project.narrativeStyle)
        val bgmTrack = BgmTrack.fromNameSafe(project.bgmTrack)

        val beforeSnapshots = clips.map { c ->
            ClipEditSnapshot(
                clipId = c.id,
                timelineOrder = c.timelineOrder,
                includeInEdit = c.includeInEdit,
                trimStartMs = c.trimStartMs,
                trimEndMs = if (c.trimEndMs > 0L) c.trimEndMs else c.durationMs,
                selectionReason = c.selectionReason,
                subtitleDraft = c.subtitleDraft
            )
        }
        val beforeDurationMs = clips.filter { it.includeInEdit }.sumOf {
            val e = if (it.trimEndMs > 0L) it.trimEndMs else it.durationMs
            (e - it.trimStartMs).coerceAtLeast(500L)
        }

        viewModelScope.launch {
            _isPlanning.value = true
            val (result, edgeDraft) = NarrativePlannerClient.planNarrativeDetailed(
                project = project,
                clips = clips,
                editInstruction = editInstruction,
                config = _vlmConfig.value,
                style = style,
                bgmTrack = bgmTrack,
                targetDurationSec = project.targetDurationSec,
                edgeProvider = EdgeNarrativeAndroid.provider(getApplication(), _vlmConfig.value)
            )
            _edgeNarrativeDraft.value = edgeDraft
            pushUndoSnapshots(beforeSnapshots, "叙事编排")

            repository.applyNarrativePlan(
                projectId = project.id,
                beats = result.beats,
                facts = result.facts,
                engineLabel = result.engineLabel
            )

            val snapMap = beforeSnapshots.associateBy { it.clipId }
            val afterDurationMs = result.beats.filter { it.included }.sumOf {
                (it.trimEndMs - it.trimStartMs).coerceAtLeast(500L)
            }
            val trimmedCount = result.beats.count { b ->
                val old = snapMap[b.clipId]
                old != null && (old.trimStartMs != b.trimStartMs || old.trimEndMs != b.trimEndMs)
            }
            val excludedCount = result.beats.count { !it.included }
            val highlights = buildList {
                if (trimmedCount > 0) add("精细重切了 $trimmedCount 段高光入出点")
                if (excludedCount > 0) add("剔除/留备 $excludedCount 段低质或冗余镜头")
                if (result.beatSynced) add("已对齐 ${result.bgmLabel} 节拍点")
            }

            _lastCutDiff.value = DirectorCutDiff(
                beforeDurationMs = beforeDurationMs,
                afterDurationMs = afterDurationMs,
                trimmedCount = trimmedCount,
                excludedCount = excludedCount,
                beatSynced = result.beatSynced,
                bgmLabel = result.bgmLabel,
                engineLabel = result.engineLabel,
                highlights = highlights
            )
            val dnaMod = synchronized(styleDnaPreferences) {
                styleDnaPreferences.store().computeModulation(requireAutoApply = true)
            }
            if (dnaMod.applied) {
                dnaMod.recommendedLut?.let { repository.updateProjectColorLut(project.id, it) }
                _styleDnaAppliedBanner.value = dnaMod.explanationBanner
            }
            _planSummaryNote.value = "${result.engineLabel} · ${result.summaryNote}" +
                if (dnaMod.applied) " · ${dnaMod.explanationBanner}" else ""
            _previewRevision.value = _previewRevision.value + 1
            _isPlanning.value = false
        }
    }

    fun updateFactCheck(fact: FactCheckEntity) {
        viewModelScope.launch {
            repository.updateFactCheck(fact)
        }
    }

    /**
     * 口述 vs 画面冲突的用户裁决：采用口述 / 采用画面 / 标为无法判断。
     * 仓库层写回时还有 [FactConflictEngine.guardUpdate] 兜底，待裁决冲突无法被直接勾选。
     */
    fun adjudicateFactCheck(fact: FactCheckEntity, verdict: FactVerdict) {
        viewModelScope.launch {
            val decided = FactConflictEngine.adjudicate(
                record = FactRecord(
                    valueText = fact.valueText,
                    verified = fact.verified,
                    conflictState = FactConflictState.fromNameSafe(fact.conflictState),
                    conflictVoiceValue = fact.conflictVoiceValue,
                    conflictVisualValue = fact.conflictVisualValue,
                    conflictVisualClipId = fact.conflictVisualClipId,
                    conflictReason = fact.conflictReason
                ),
                verdict = verdict
            )
            repository.updateFactCheck(
                fact.copy(
                    valueText = decided.valueText,
                    verified = decided.verified,
                    conflictState = decided.conflictState.name
                )
            )
        }
    }

    fun saveConfig(config: VlmConfig) {
        repository.saveVlmConfig(config)
        _vlmConfig.value = config
    }

    // ------------------------------------------------------------------
    // 多画幅批量导出：顺序执行（16:9 / 9:16 / 1:1 等），逐项进度、失败跳过或重试
    // ------------------------------------------------------------------

    /**
     * 启动多画幅批量导出：冻结当前时间线的全部导出设置（与单画幅导出完全同参），
     * 按 [BatchExportLogic] 规范化后的画幅顺序依次调用 [LocalTimelineExporter.exportClips]。
     * 事实门禁与隐私同意由导出页在调用前统一把关（与单画幅导出共用同一扇门）。
     */
    fun startBatchExport(selectedRatios: Collection<ExportAspectRatio>, burnSubtitlesAndBadge: Boolean = true) {
        if (_batchExport.value.isActive || _exportStatus.value is ExportStatus.Running) return
        val project = activeProject.value ?: return
        val selectedClips = activeClips.value
            .filter { it.includeInEdit }
            .sortedBy { it.timelineOrder }
        if (selectedClips.isEmpty()) return
        val state = BatchExportLogic.start(selectedRatios, project.title, burnSubtitlesAndBadge) ?: return
        batchExportSnapshot = BatchExportSnapshot(
            projectId = project.id,
            projectTitle = project.title,
            clips = selectedClips,
            bgmTrack = BgmTrack.fromNameSafe(project.bgmTrack),
            customBgmPath = project.customBgmPath,
            colorLut = ColorLutPreset.fromNameSafe(project.colorLut),
            blurPasserbyFaces = project.blurPasserbyFaces,
            motionOverlays = activeMotionOverlays.value,
            sfxEvents = activeSfxEvents.value,
            subtitleCues = activeSubtitleCues.value,
            subtitleStyle = SubtitleStylePreset.fromNameSafe(project.subtitleStyle),
            aiDisclosureEnabled = _vlmConfig.value.aiDisclosureEnabled,
            voiceEnhanceDspEnabled = _vlmConfig.value.voiceEnhanceDspEnabled,
            sensitiveRedactionEnabled = _vlmConfig.value.sensitiveRedactionEnabled,
            chapterCount = activeChapters.value.chapters.size,
            burnSubtitlesAndBadge = burnSubtitlesAndBadge
        )
        batchRunToken += 1
        _batchExport.value = state
        runBatchExportItem(state.activeIndex, batchRunToken)
    }

    /** 当前失败画幅「跳过并继续」：标记为已跳过并启动下一个待导出画幅。 */
    fun skipFailedBatchItem() {
        val current = _batchExport.value
        if (!current.isAwaitingDecision) return
        val next = BatchExportLogic.skipFailed(current)
        if (next === current) return
        _batchExport.value = next
        if (next.phase == BatchPhase.RUNNING) {
            runBatchExportItem(next.activeIndex, batchRunToken)
        }
    }

    /** 当前失败画幅「重试本画幅」：进度清零后重新调用导出器，已完成画幅保持不变。 */
    fun retryFailedBatchItem() {
        val current = _batchExport.value
        if (!current.isAwaitingDecision) return
        val next = BatchExportLogic.retryFailed(current)
        if (next === current) return
        _batchExport.value = next
        runBatchExportItem(next.activeIndex, batchRunToken)
    }

    /** 批次结束后把跳过 / 失败的画幅重新排队重试（已成功画幅与其文件不动）。 */
    fun retryUnfinishedBatchItems() {
        if (batchExportSnapshot == null) return
        val current = _batchExport.value
        val next = BatchExportLogic.requeueUnfinished(current) ?: return
        batchRunToken += 1
        _batchExport.value = next
        runBatchExportItem(next.activeIndex, batchRunToken)
    }

    /** 收起批量导出结果（仅非运行 / 非待决策状态可清空）。 */
    fun dismissBatchExport() {
        if (_batchExport.value.isActive) return
        batchRunToken += 1
        batchExportSnapshot = null
        _batchExport.value = BatchExportState()
    }

    private fun runBatchExportItem(index: Int, token: Int) {
        val snap = batchExportSnapshot ?: return
        val state = _batchExport.value
        val item = state.items.getOrNull(index) ?: return
        if (index != state.activeIndex) return
        val ratio = item.ratio
        val tag = BatchExportLogic.aspectFileTag(ratio)
        val burn = snap.burnSubtitlesAndBadge
        val exportStartedAt = System.currentTimeMillis()
        val linkedReceipt = activeProject.value?.let { project ->
            prepareExportLinkedReceipt(project, snap.clips, exportStartedAt, "BATCH_${tag}")
        }
        LocalTimelineExporter.exportClips(
            context = getApplication(),
            clips = snap.clips,
            bgmTrack = snap.bgmTrack,
            customBgmPath = snap.customBgmPath,
            colorLut = snap.colorLut,
            aspectRatio = ratio,
            ambiencePath = activeAmbiencePath(snap.projectId),
            ambienceGain = _ambienceType.value.defaultGain.takeIf { it > 0f } ?: 0.10f,
            reframeMode = _reframeMode.value,
            brandingConfig = _brandingConfig.value,
            blurPasserbyFaces = snap.blurPasserbyFaces,
            motionOverlays = snap.motionOverlays,
            sfxEvents = snap.sfxEvents,
            subtitleCues = snap.subtitleCues,
            subtitleStyle = snap.subtitleStyle,
            aiDisclosureEnabled = snap.aiDisclosureEnabled,
            burnSubtitlesAndBadge = burn,
            projectTitle = snap.projectTitle,
            voiceEnhanceDspEnabled = snap.voiceEnhanceDspEnabled,
            sensitiveRedactionEnabled = snap.sensitiveRedactionEnabled,
            outputAspectTag = tag,
            mp4MetadataEntries = linkedReceipt?.metadataEntries?.map { it.key to it.value }.orEmpty(),
            onTelemetry = { rawBytes, edgeMs, blurCount ->
                viewModelScope.launch {
                    repository.recordTelemetry(
                        projectId = snap.projectId,
                        taskType = "MEDIA3_EXPORT",
                        engineLabel = "Media3+${snap.colorLut.name}+${ratio.name}${if (snap.blurPasserbyFaces) "+FaceGuard($blurCount)" else ""}",
                        rawVideoBytes = rawBytes,
                        cloudPayloadBytes = 0L,
                        edgeLatencyMs = edgeMs,
                        cloudLatencyMs = 0L,
                        toolStepsCount = snap.clips.size,
                        note = "批量导出成片 [${ratio.displayName} · $tag] (burn=$burn, chapters=${snap.chapterCount})"
                    )
                }
            },
            onProgress = { pct ->
                if (token == batchRunToken) {
                    _batchExport.value = BatchExportLogic.updateProgress(_batchExport.value, index, pct)
                }
            },
            onSuccess = { path, galleryUri, savedToGallery ->
                if (token != batchRunToken) return@exportClips
                linkedReceipt?.let { ExportReceiptStore.remember(getApplication<Application>(), path, it) }
                recordExportOutcome(success = true, startedAtMs = exportStartedAt)
                viewModelScope.launch {
                    repository.updateLastExportPath(snap.projectId, path)
                }
                val next = BatchExportLogic.onItemSuccess(
                    state = _batchExport.value,
                    index = index,
                    outputPath = path,
                    galleryUri = galleryUri,
                    savedToGallery = savedToGallery
                )
                if (next === _batchExport.value) return@exportClips
                _batchExport.value = next
                if (next.phase == BatchPhase.RUNNING) {
                    runBatchExportItem(next.activeIndex, token)
                }
            },
            onError = { err ->
                if (token != batchRunToken) return@exportClips
                recordExportOutcome(success = false, startedAtMs = exportStartedAt)
                _batchExport.value = BatchExportLogic.onItemError(_batchExport.value, index, err)
            }
        )
    }

    fun exportTimelineMp4(burnSubtitlesAndBadge: Boolean = true) {
        if (_batchExport.value.isActive) return
        val project = activeProject.value ?: return
        startTimelineExport(
            project = project,
            clips = activeClips.value,
            motionOverlays = activeMotionOverlays.value,
            sfxEvents = activeSfxEvents.value,
            subtitleCues = activeSubtitleCues.value,
            burnSubtitlesAndBadge = burnSubtitlesAndBadge
        )
    }

    /**
     * 既有 Media3 离线导出管线的统一入口：单画幅导出（[exportTimelineMp4]）与时间胶囊「直接导出成片」共用，
     * 仅数据来源不同（当前工程 Flow 快照 / 新建回忆工程的即时查询快照）。
     */
    private fun startTimelineExport(
        project: ProjectEntity,
        clips: List<ClipEntity>,
        motionOverlays: List<MotionOverlayEntity>,
        sfxEvents: List<SfxEventEntity>,
        subtitleCues: List<SubtitleCueEntity>,
        burnSubtitlesAndBadge: Boolean = true
    ) {
        val projectId = project.id
        val bgmTrack = BgmTrack.fromNameSafe(project.bgmTrack)
        val colorLut = ColorLutPreset.fromNameSafe(project.colorLut)
        val subtitleStyle = SubtitleStylePreset.fromNameSafe(project.subtitleStyle)
        val aspectRatio = ExportAspectRatio.fromNameSafe(project.aspectRatio)
        val blurPasserby = project.blurPasserbyFaces
        val selectedClips = clips
            .filter { it.includeInEdit }
            .sortedBy { it.timelineOrder }

        if (selectedClips.isEmpty()) {
            _exportStatus.value = ExportStatus.Failed("当前时间线没有启用的片段，请至少保留一段素材")
            return
        }

        _exportStatus.value = ExportStatus.Running(5)
        val exportStartedAt = System.currentTimeMillis()
        val linkedReceipt = prepareExportLinkedReceipt(
            project = project,
            exportedClips = selectedClips,
            issuedAtMs = exportStartedAt,
            variantLabel = "SINGLE_${aspectRatio.name}"
        )
        LocalTimelineExporter.exportClips(
            context = getApplication(),
            clips = selectedClips,
            bgmTrack = bgmTrack,
            customBgmPath = project.customBgmPath,
            colorLut = colorLut,
            aspectRatio = aspectRatio,
            ambiencePath = activeAmbiencePath(projectId),
            ambienceGain = _ambienceType.value.defaultGain.takeIf { it > 0f } ?: 0.10f,
            reframeMode = _reframeMode.value,
            brandingConfig = _brandingConfig.value,
            blurPasserbyFaces = blurPasserby,
            motionOverlays = motionOverlays,
            sfxEvents = sfxEvents,
            subtitleCues = subtitleCues,
            subtitleStyle = subtitleStyle,
            aiDisclosureEnabled = _vlmConfig.value.aiDisclosureEnabled,
            burnSubtitlesAndBadge = burnSubtitlesAndBadge,
            projectTitle = project.title,
            voiceEnhanceDspEnabled = _vlmConfig.value.voiceEnhanceDspEnabled,
            sensitiveRedactionEnabled = _vlmConfig.value.sensitiveRedactionEnabled,
            mp4MetadataEntries = linkedReceipt.metadataEntries.map { it.key to it.value },
            onTelemetry = { rawBytes, edgeMs, blurCount ->
                viewModelScope.launch {
                    repository.recordTelemetry(
                        projectId = projectId,
                        taskType = "MEDIA3_EXPORT",
                        engineLabel = "Media3+${colorLut.name}+${aspectRatio.name}${if (blurPasserby) "+FaceGuard($blurCount)" else ""}",
                        rawVideoBytes = rawBytes,
                        cloudPayloadBytes = 0L,
                        edgeLatencyMs = edgeMs,
                        cloudLatencyMs = 0L,
                        toolStepsCount = selectedClips.size,
                        note = "导出成片 ($burnSubtitlesAndBadge)"
                    )
                }
            },
            onProgress = { pct ->
                _exportStatus.value = ExportStatus.Running(pct)
            },
            onSuccess = { path, galleryUri, savedToGallery ->
                // 先记录本次成片写入 MP4 的回执编号与元数据，保证导出成功后可立即生成同编号回执
                ExportReceiptStore.remember(getApplication<Application>(), path, linkedReceipt)
                viewModelScope.launch {
                    repository.updateLastExportPath(projectId, path)
                }
                recordExportOutcome(success = true, startedAtMs = exportStartedAt)
                recordStyleDnaObservation(
                    source = "EXPORT",
                    project = activeProject.value ?: project,
                    clips = activeClips.value
                )
                _exportStatus.value = ExportStatus.Success(
                    outputPath = path,
                    aiDisclosed = _vlmConfig.value.aiDisclosureEnabled,
                    galleryUri = galleryUri,
                    savedToGallery = savedToGallery
                )
            },
            onError = { err ->
                recordExportOutcome(success = false, startedAtMs = exportStartedAt)
                _exportStatus.value = ExportStatus.Failed(err)
            }
        )
    }

    fun createMediaIntent(filePath: String, shareMode: Boolean): Intent? {
        val file = File(filePath)
        if (!file.exists()) return null
        val context = getApplication<Application>()
        val uri = FileProvider.getUriForFile(
            context,
            "com.cuelens.app.fileprovider",
            file
        )
        return if (shareMode) {
            Intent(Intent.ACTION_SEND).apply {
                type = "video/mp4"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        } else {
            Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "video/mp4")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        voiceCueManager.release()
        lanRelayController.release()
    }

    // ------------------------------------------------------------------
    // Wave 2 日常高频刚需：
    // 4) 连拍聚类与「最佳一条」瘦身
    // 5) 故事稿重排 (J/L-Cut) + 四幕自适应程序配乐 (WAV)
    // 6) `.cuelens.zip` 便携工程包导入导出
    // ------------------------------------------------------------------

    private val _bestTakeCustomPicks = MutableStateFlow<Map<Int, Long>>(emptyMap())

    val bestTakeReport: StateFlow<BestTakeReport> = combine(activeClips, _bestTakeCustomPicks) { clips, picks ->
        val raw = BestTakeEngine.analyzeProject(clips)
        if (picks.isEmpty()) {
            raw
        } else {
            val updatedClusters = raw.clusters.map { cluster ->
                val customId = picks[cluster.clusterId]
                    ?.takeIf { id -> cluster.items.any { it.clipId == id } }
                    ?: return@map cluster
                val items = cluster.items.map { it.copy(isRecommended = it.clipId == customId) }
                cluster.copy(recommendedClipId = customId, items = items)
            }
            val redundantCount = updatedClusters.sumOf { c -> c.items.count { !it.isRecommended && !it.userLocked } }
            raw.copy(clusters = updatedClusters, redundantClipCount = redundantCount)
        }
    }.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5000),
        BestTakeEngine.analyzeProject(emptyList())
    )

    private val _bundleMessage = MutableStateFlow<String?>(null)
    val bundleMessage: StateFlow<String?> = _bundleMessage.asStateFlow()

    private val _lastBundlePath = MutableStateFlow<String?>(null)
    val lastBundlePath: StateFlow<String?> = _lastBundlePath.asStateFlow()

    private val _storyDocMessage = MutableStateFlow<String?>(null)
    val storyDocMessage: StateFlow<String?> = _storyDocMessage.asStateFlow()

    fun dismissBundleMessage() {
        _bundleMessage.value = null
    }

    fun dismissStoryDocMessage() {
        _storyDocMessage.value = null
    }

    fun showStudioNotice(message: String) {
        _storyDocMessage.value = message
    }

    fun pickTakeInCluster(clusterId: Int, clipId: Long) {
        val next = _bestTakeCustomPicks.value.toMutableMap()
        next[clusterId] = clipId
        _bestTakeCustomPicks.value = next
    }

    fun applyBestTakeSlimming() {
        val clips = activeClips.value
        if (clips.isEmpty()) return
        val before = snapshotClipsForVersion(clips)
        val report = BestTakeEngine.analyzeProject(clips)
        val slim = BestTakeEngine.computeSlimSelection(report, clips, _bestTakeCustomPicks.value)
        if (slim.excludeClipIds.isEmpty()) {
            _storyDocMessage.value = "当前没有可瘦身的重复镜头"
            return
        }
        val updated = BestTakeEngine.applySlimmingToClips(clips, slim)
        viewModelScope.launch {
            withContext(Dispatchers.IO) { repository.updateClipsBatch(updated) }
            pushUndoSnapshots(before)
            _bestTakeCustomPicks.value = emptyMap()
            _previewRevision.value += 1
            val lockNote = if (slim.protectedLockedClipIds.isNotEmpty()) {
                "，已保护 ${slim.protectedLockedClipIds.size} 条锁定镜头"
            } else {
                ""
            }
            _storyDocMessage.value = "已瘦身隐藏 ${slim.excludeClipIds.size} 条重复镜头$lockNote（可撤销）"
        }
    }

    fun applyStoryDocPlan(plan: StoryDocPlan) {
        val clips = activeClips.value
        if (clips.isEmpty()) return
        val before = snapshotClipsForVersion(clips)
        val result = StoryDocEngine.applyJlCutFlow(plan, clips)
        viewModelScope.launch {
            withContext(Dispatchers.IO) { repository.updateClipsBatch(result.updatedClips) }
            pushUndoSnapshots(before)
            _previewRevision.value += 1
            _storyDocMessage.value = result.summary
        }
    }

    fun generateAdaptiveBgmForProject(mood: AdaptiveBgmMood, durationMs: Long) {
        val project = activeProject.value ?: return
        val app = getApplication<Application>()
        viewModelScope.launch {
            try {
                val safeDuration = durationMs.coerceIn(AdaptiveBgmSynth.MIN_DURATION_MS, AdaptiveBgmSynth.MAX_DURATION_MS)
                val outDir = File(app.filesDir, "bgm").apply { mkdirs() }
                val outFile = File(outDir, "adaptive_bgm_${mood.name.lowercase()}_${System.currentTimeMillis()}.wav")
                val beatsJson = withContext(Dispatchers.Default) {
                    AdaptiveBgmSynth.writeWavFile(outFile, safeDuration, mood)
                    AdaptiveBgmSynth.buildBeatTimestampsJson(safeDuration, mood)
                }
                withContext(Dispatchers.IO) {
                    repository.updateProjectCustomBgm(
                        projectId = project.id,
                        path = outFile.absolutePath,
                        name = "四幕自适应·${mood.label} (${mood.bpm}BPM)",
                        bpm = mood.bpm,
                        beatsJson = beatsJson
                    )
                }
                _storyDocMessage.value = "已合成并绑定四幕免版权配乐：${mood.label}（${mood.bpm}BPM，${safeDuration / 1000}s）"
            } catch (e: Exception) {
                _storyDocMessage.value = "合成四幕配乐失败：${e.message ?: "请重试"}"
            }
        }
    }

    // ------------------------------------------------------------------
    // Wave 1 (新批): 自动静音剪除 / 竖屏智能构图跟随
    // ------------------------------------------------------------------
    private val _jumpCutSummary = MutableStateFlow<JumpCutProjectSummary?>(null)
    val jumpCutSummary: StateFlow<JumpCutProjectSummary?> = _jumpCutSummary.asStateFlow()

    private val _isAnalyzingJumpCut = MutableStateFlow(false)
    val isAnalyzingJumpCut: StateFlow<Boolean> = _isAnalyzingJumpCut.asStateFlow()

    private val _reframeMode = MutableStateFlow(ReframeMode.AUTO_SUBJECT)
    val reframeMode: StateFlow<ReframeMode> = _reframeMode.asStateFlow()

    private val _reframeSummary = MutableStateFlow("导出 9:16 / 3:4 时按主体重心平滑平移裁切窗口，防止切掉人物。")
    val reframeSummary: StateFlow<String> = _reframeSummary.asStateFlow()

    fun setReframeMode(mode: ReframeMode) {
        _reframeMode.value = mode
        val clip = activeClips.value.firstOrNull { it.id == _selectedPreviewClipId.value }
            ?: activeClips.value.firstOrNull()
        val samples = if (clip != null && clip.exemptFaceCentersJson.isNotBlank()) {
            EdgeFacePrivacyEngine.parseExemptCenters(clip.exemptFaceCentersJson).mapIndexed { i, pt ->
                ReframeFocusSample(timeMs = i * 500L, centerXNorm = pt.first, confidence = 0.9f)
            }
        } else {
            listOf(ReframeFocusSample(0L, 0.5f, 0.6f))
        }
        val plan = SmartReframeEngine.buildClipPlan(
            clipId = clip?.id ?: 0L,
            samples = samples,
            mode = mode
        )
        _reframeSummary.value = "${plan.summary}（导出 9:16 / 3:4 时自动生效，纯端侧无生成）"
    }

    fun runAutoJumpCut(minSilenceMs: Long = 600L) {
        val projectId = _activeProjectId.value ?: return
        val clips = activeClips.value.filter { it.includeInEdit }
        if (clips.isEmpty() || _isAnalyzingJumpCut.value) return
        val before = snapshotClipsForVersion(activeClips.value)
        _isAnalyzingJumpCut.value = true
        viewModelScope.launch {
            try {
                val cfg = JumpCutConfig(minSilenceMs = minSilenceMs, paddingMs = 120L)
                val plans = withContext(Dispatchers.IO) {
                    clips.map { c ->
                        val analysis = AudioSpeechAnalyzer.analyzeClip(c)
                        JumpCutEngine.planForClip(c, analysis.pauseGroups, cfg)
                    }
                }
                val summary = JumpCutEngine.summarize(plans)
                _jumpCutSummary.value = summary
                if (summary.affectedClipCount > 0) {
                    val (updates, inserts) = JumpCutEngine.buildAppliedClips(
                        originalClips = activeClips.value,
                        plansByClipId = plans.associateBy { it.clipId }
                    )
                    withContext(Dispatchers.IO) {
                        repository.updateClipsBatch(updates)
                        inserts.forEach { repository.insertClipDirect(it) }
                    }
                    val after = snapshotClipsForVersion(updates + inserts)
                    pushUndoSnapshots(before, "气口压缩(${summary.totalRemovedPauses}处)", after)
                    _previewRevision.value += 1
                    _storyDocMessage.value = "气口压缩完成：跳过 ${summary.totalRemovedPauses} 处停顿，约省 ${"%.1f".format(summary.totalSavedMs / 1000.0)}s（支持撤销）"
                } else {
                    _storyDocMessage.value = "未发现超过 ${minSilenceMs}ms 的可压缩停顿"
                }
            } catch (e: Exception) {
                _storyDocMessage.value = "静音气口分析失败：${e.message ?: "请重试"}"
            } finally {
                _isAnalyzingJumpCut.value = false
            }
        }
    }

    // ------------------------------------------------------------------
    // Wave 2 (新批): 极简包装 / 环境声床；Wave 4 (新批): 剪辑配方预设 / 创作成长统计
    // ------------------------------------------------------------------
    private val extraPrefs by lazy {
        getApplication<Application>().getSharedPreferences("cuelens_settings", android.content.Context.MODE_PRIVATE)
    }

    private val _brandingConfig = MutableStateFlow(loadBrandingConfig())
    val brandingConfig: StateFlow<ExportBrandingConfig> = _brandingConfig.asStateFlow()

    private val _ambienceType = MutableStateFlow(AmbienceBedType.OFF)
    val ambienceType: StateFlow<AmbienceBedType> = _ambienceType.asStateFlow()

    private val _recipePresets = MutableStateFlow(loadRecipePresets())
    val recipePresets: StateFlow<List<RecipePreset>> = _recipePresets.asStateFlow()

    val shootingStats: StateFlow<ShootingStatsReport> = combine(projects, allClips) { p, c ->
        ShootingStatsEngine.compute(p, c)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), ShootingStatsEngine.compute(emptyList(), emptyList()))

    private fun loadBrandingConfig(): ExportBrandingConfig = ExportBrandingConfig(
        introCardEnabled = extraPrefs.getBoolean("branding_intro", false),
        outroCardEnabled = extraPrefs.getBoolean("branding_outro", false),
        progressBarEnabled = extraPrefs.getBoolean("branding_progress", true)
    )

    fun updateBrandingConfig(config: ExportBrandingConfig) {
        _brandingConfig.value = config
        extraPrefs.edit()
            .putBoolean("branding_intro", config.introCardEnabled)
            .putBoolean("branding_outro", config.outroCardEnabled)
            .putBoolean("branding_progress", config.progressBarEnabled)
            .apply()
    }

    private fun activeAmbiencePath(projectId: Long): String =
        extraPrefs.getString("ambience_path_$projectId", "").orEmpty()

    private fun loadAmbienceTypeForProject(projectId: Long): AmbienceBedType {
        val raw = extraPrefs.getString("ambience_type_$projectId", AmbienceBedType.OFF.name).orEmpty()
        return runCatching { AmbienceBedType.valueOf(raw) }.getOrDefault(AmbienceBedType.OFF)
    }

    fun selectAmbienceBed(type: AmbienceBedType) {
        _ambienceType.value = type
        val project = activeProject.value ?: return
        if (type == AmbienceBedType.OFF) {
            extraPrefs.edit()
                .remove("ambience_path_${project.id}")
                .putString("ambience_type_${project.id}", type.name)
                .apply()
            _storyDocMessage.value = "已关闭独立环境声床（不影响原有 BGM）"
            return
        }
        val app = getApplication<Application>()
        viewModelScope.launch {
            try {
                val durMs = activeClips.value.filter { it.includeInEdit }.sumOf { it.durationMs }.coerceIn(6_000L, 180_000L)
                val outDir = File(app.filesDir, "bgm").apply { mkdirs() }
                val outFile = File(outDir, "ambience_${type.name.lowercase()}_${System.currentTimeMillis()}.wav")
                withContext(Dispatchers.Default) { AmbienceBedSynth.writeWavFile(outFile, durMs, type) }
                extraPrefs.edit()
                    .putString("ambience_path_${project.id}", outFile.absolutePath)
                    .putString("ambience_type_${project.id}", type.name)
                    .apply()
                _storyDocMessage.value = "已绑定独立环境声床：${type.label}（导出时与 BGM、人声三层混音）"
            } catch (e: Exception) {
                _storyDocMessage.value = "合成环境声床失败：${e.message ?: "请重试"}"
            }
        }
    }

    private fun loadRecipePresets(): List<RecipePreset> {
        val raw = extraPrefs.getString("recipe_presets_json", "").orEmpty()
        val custom = RecipePresetCodec.decodeList(raw)
        return RecipePresetCodec.BUILT_IN + custom
    }

    fun saveCurrentAsRecipePreset() {
        val project = activeProject.value ?: return
        val newPreset = RecipePreset(
            id = "user_${System.currentTimeMillis()}",
            name = "${project.title.take(6)}配方",
            colorLut = project.colorLut,
            subtitleStyle = project.subtitleStyle,
            bgmTrack = project.bgmTrack,
            aspectRatio = project.aspectRatio,
            ambienceType = _ambienceType.value.name,
            progressBarEnabled = _brandingConfig.value.progressBarEnabled
        )
        val customOnly = _recipePresets.value.filter { !it.id.startsWith("builtin_") } + newPreset
        extraPrefs.edit().putString("recipe_presets_json", RecipePresetCodec.encodeList(customOnly)).apply()
        _recipePresets.value = RecipePresetCodec.BUILT_IN + customOnly
        _storyDocMessage.value = "已保存剪辑配方「${newPreset.name}」"
    }

    fun applyRecipePreset(preset: RecipePreset) {
        val projectId = _activeProjectId.value ?: return
        viewModelScope.launch {
            runCatching { ColorLutPreset.valueOf(preset.colorLut) }.getOrNull()?.let { repository.updateProjectColorLut(projectId, it) }
            runCatching { SubtitleStylePreset.valueOf(preset.subtitleStyle) }.getOrNull()?.let { repository.updateProjectSubtitleStyle(projectId, it) }
            runCatching { BgmTrack.valueOf(preset.bgmTrack) }.getOrNull()?.let { repository.updateProjectBgm(projectId, it) }
            runCatching { ExportAspectRatio.valueOf(preset.aspectRatio) }.getOrNull()?.let { repository.updateProjectAspectRatio(projectId, it) }
            runCatching { AmbienceBedType.valueOf(preset.ambienceType) }.getOrNull()?.let { ambType ->
                selectAmbienceBed(ambType)
            }
            updateBrandingConfig(_brandingConfig.value.copy(progressBarEnabled = preset.progressBarEnabled))
            _previewRevision.value += 1
            _storyDocMessage.value = "已套用剪辑配方「${preset.name}」"
        }
    }

    fun exportActiveProjectBundle() {
        val project = activeProject.value ?: run {
            _bundleMessage.value = "请先选择一个工程再导出工程包"
            return
        }
        val app = getApplication<Application>()
        viewModelScope.launch {
            try {
                _bundleMessage.value = "正在打包「${project.title}」…"
                val snapshot = withContext(Dispatchers.IO) {
                    repository.exportProjectDataSnapshot(project.id)?.copy(
                        recipePresets = _recipePresets.value.filter { !it.id.startsWith("builtin_") }
                    )
                } ?: throw IllegalStateException("工程数据不存在")
                val result = ProjectBundleManager.exportBundle(app, snapshot, includeMedia = true)
                _lastBundlePath.value = result.filePath
                val mb = result.byteSize / (1024.0 * 1024.0)
                _bundleMessage.value = "已导出工程包（${"%.2f".format(mb)} MB · ${result.manifest.counts.clips} 镜 · 含 SHA-256 校验）：${File(result.filePath).name}"
            } catch (e: Exception) {
                _bundleMessage.value = "导出工程包失败：${e.message ?: "请重试"}"
            }
        }
    }

    fun importProjectBundle(uri: Uri) {
        val app = getApplication<Application>()
        viewModelScope.launch {
            try {
                _bundleMessage.value = "正在校验并导入工程包…"
                val verified = ProjectBundleManager.readAndVerifyBundle(app, uri)
                if (verified.snapshot.recipePresets.isNotEmpty()) {
                    val existing = _recipePresets.value.filter { !it.id.startsWith("builtin_") }
                    val merged = (existing + verified.snapshot.recipePresets).distinctBy { it.id }
                    extraPrefs.edit().putString("recipe_presets_json", RecipePresetCodec.encodeList(merged)).apply()
                    _recipePresets.value = RecipePresetCodec.BUILT_IN + merged
                }
                val result = withContext(Dispatchers.IO) { repository.importProjectFromBundle(verified) }
                selectProject(result.newProjectId, CueTab.PROJECTS)
                val missingHint = if (result.missingMediaCount > 0) "（${result.missingMediaCount} 个媒体文件未在包内）" else ""
                _bundleMessage.value = "已导入「${result.projectTitle}」：${result.counts.clips} 条素材 · 已恢复 ${result.restoredMediaCount} 个媒体$missingHint"
            } catch (e: Exception) {
                _bundleMessage.value = "导入工程包失败：${e.message ?: "文件损坏或格式不匹配"}"
            }
        }
    }
}
