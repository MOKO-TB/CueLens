package com.cuelens.app.ui

import com.cuelens.app.data.pictureReplacements
import com.cuelens.app.data.meaningSources
import com.cuelens.app.data.meaningDecisions
import com.cuelens.app.replace.ClipSensitiveScanRequester
import com.cuelens.app.replace.PictureReplacementAssociation
import com.cuelens.app.replace.PictureReplacementEngine
import com.cuelens.app.replace.ResolvedPictureReplacement
import com.cuelens.app.replace.SupplementScanCoordinator
import com.cuelens.app.replace.SupplementScanUiState
import com.cuelens.app.meaning.MeaningCheckEngine
import com.cuelens.app.meaning.MeaningCheckReport
import com.cuelens.app.animatic.AnimaticPreview
import com.cuelens.app.remedy.LeaveRemedyPlan
import com.cuelens.app.reshoot.GuidedReshoot
import com.cuelens.app.reshoot.ReshootInsertSlot
import com.cuelens.app.reshoot.ReshootRecoveryEngine
import com.cuelens.app.reshoot.ReshootRecoveryResult
import com.cuelens.app.capture.CaptureTicket
import com.cuelens.app.data.EditCommitOrchestrator
import com.cuelens.app.data.clearRemedyCandidate
import com.cuelens.app.data.confirmRemedyShoot
import com.cuelens.app.data.getShotGoalState
import com.cuelens.app.data.noteRemedyCandidate
import com.cuelens.app.edit.PendingTranscriptionSuggestion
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
import com.cuelens.app.audioquality.AndroidCaptureAudioPcmReader
import com.cuelens.app.audioquality.CaptureAudioPcmSource
import com.cuelens.app.audioquality.CaptureAudioQualityCardState
import com.cuelens.app.audioquality.CaptureAudioQualityController
import com.cuelens.app.autotag.VoiceAutoTagEngine
import com.cuelens.app.besttake.BestTakeEngine
import com.cuelens.app.shotlist.SharedShotListPlan
import com.cuelens.app.besttake.BestTakeReport
import com.cuelens.app.branding.ExportBrandingConfig
import com.cuelens.app.bundle.ProjectBundleManager
import com.cuelens.app.history.HistorySummaryItem
import com.cuelens.app.history.TimelineHistoryStack
import com.cuelens.app.history.TimelineStepExtras
import com.cuelens.app.data.QuoteHistoryRestoreOutcome
import com.cuelens.app.data.QuoteInsertOutcome
import com.cuelens.app.data.restoreTimelineHistoryState
import com.cuelens.app.data.saveQuoteAssociation
import com.cuelens.app.data.saveStableRangeApplied
import com.cuelens.app.data.saveStableRangeEvidence
import com.cuelens.app.quote.QuoteCueRewrite
import com.cuelens.app.quote.QuoteInsertDraft
import com.cuelens.app.quote.QuotePictureAssociation
import com.cuelens.app.quote.QuotePictureEngine
import com.cuelens.app.quote.QuoteReshootContext
import com.cuelens.app.quote.QuoteReshootEngine
import java.util.Locale
import com.cuelens.app.jumpcut.JumpCutConfig
import com.cuelens.app.jumpcut.JumpCutEngine
import com.cuelens.app.jumpcut.JumpCutProjectSummary
import com.cuelens.app.preset.RecipePreset
import com.cuelens.app.preset.RecipePresetCodec
import com.cuelens.app.refstyle.ReferenceStyleAnalyzer
import com.cuelens.app.refstyle.ReferenceStyleAndroidExtractor
import com.cuelens.app.refstyle.ReferenceStyleRecipe
import com.cuelens.app.refstyle.ReferenceStyleUiState
import com.cuelens.app.refstyle.toRecipePreset
import com.cuelens.app.cloud.ReferenceStyleVlmClient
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
import com.cuelens.app.cloud.DemoQuickStartState
import com.cuelens.app.cloud.DemoQuickStartStore
import com.cuelens.app.cloud.GalleryMediaPublisher
import com.cuelens.app.data.SharedPreferencesKeyValueStore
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
import com.cuelens.app.data.TrialBenchmarkPreferences
import com.cuelens.app.data.TrialBenchmarkFileExporter
import com.cuelens.app.benchmark.TrialBenchmarkRecord
import com.cuelens.app.benchmark.TrialBenchmarkSnapshot
import com.cuelens.app.data.AiTransparencyFileExporter
import com.cuelens.app.data.CreationReceiptFileExporter
import com.cuelens.app.data.ReceiptKeystoreSigner
import com.cuelens.app.data.PrePublishCheckFileExporter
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
import com.cuelens.app.edge.ShotGoalEngine
import com.cuelens.app.edge.ShotGoalInput
import com.cuelens.app.edge.StoryArcEngine
import com.cuelens.app.export.BatchExportLogic
import com.cuelens.app.export.BatchExportLogic.BatchExportState
import com.cuelens.app.export.BatchExportLogic.BatchPhase
import com.cuelens.app.fact.FactConflictEngine
import com.cuelens.app.fact.FactConflictState
import com.cuelens.app.fact.FactRecord
import com.cuelens.app.fact.FactVerdict
import com.cuelens.app.factledger.CrossFactResolution
import com.cuelens.app.factledger.FactLedgerEngine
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
import com.cuelens.app.receipt.CreationReceiptRequest
import com.cuelens.app.receipt.LinkedExportInfo
import com.cuelens.app.receipt.ReceiptToolVersion
import com.cuelens.app.prepublish.PrePublishCheckEngine
import com.cuelens.app.prepublish.PrePublishCheckInput
import com.cuelens.app.prepublish.PrePublishCheckReport
import com.cuelens.app.prepublish.PrePublishPlatform
import com.cuelens.app.releasepack.ReleasePackFiles
import com.cuelens.app.releasepack.ReleasePackLogic
import com.cuelens.app.releasepack.ReleasePackPlanner
import com.cuelens.app.releasepack.ReleasePackState
import com.cuelens.app.releasepack.ReleasePhase
import com.cuelens.app.releasepack.ReleasePlatform
import com.cuelens.app.releasepack.ReleaseRequestParser
import com.cuelens.app.releasepack.ReleaseStepKind
import com.cuelens.app.releasepack.ReleaseStepStatus
import com.cuelens.app.share.ReviewTemplate
import com.cuelens.app.share.ShareReviewInput
import com.cuelens.app.share.ShareReviewLogic
import com.cuelens.app.cloud.RightsReceiptBuilder
import androidx.core.content.pm.PackageInfoCompat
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
import com.cuelens.app.model.NarrativePurpose
import com.cuelens.app.model.ShotGoalActionOutcome
import com.cuelens.app.model.ShotGoalPlan
import com.cuelens.app.model.ShotGoalProjectState
import com.cuelens.app.model.ShotSize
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
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.withTimeoutOrNull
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


/** R19：小组件快照写入前的合并窗口（毫秒）；冷启动 / 连续编辑的突发变更只落最后一次。 */
private const val WIDGET_SNAPSHOT_COALESCE_MS = 120L

@OptIn(ExperimentalCoroutinesApi::class)
class MainViewModel(application: Application) : AndroidViewModel(application), ClipSensitiveScanRequester {
    internal val repository = CueRepository(application)
    internal val feedbackPreferences = FeedbackPreferences(application)
    internal val calibration = feedbackPreferences.calibration()
    internal val styleDnaPreferences = StyleDnaPreferences(application)
    internal val _styleDnaProfile = MutableStateFlow(styleDnaPreferences.store().computeProfile())
    val styleDnaProfile: StateFlow<StyleDnaProfile> = _styleDnaProfile.asStateFlow()
    internal val _styleDnaAppliedBanner = MutableStateFlow<String?>(null)
    val styleDnaAppliedBanner: StateFlow<String?> = _styleDnaAppliedBanner.asStateFlow()

    // 手账路线过场（纯端侧 Canvas + Media3，非生成式模型）
    internal val _travelogueProgress = MutableStateFlow<String?>(null)
    val travelogueProgress: StateFlow<String?> = _travelogueProgress.asStateFlow()
    internal val _travelogueMessage = MutableStateFlow<String?>(null)
    val travelogueMessage: StateFlow<String?> = _travelogueMessage.asStateFlow()

    // 同行多视角共创（纯端侧规则编排，非 AI 模型）
    internal val _isDerivingPerspectives = MutableStateFlow(false)
    val isDerivingPerspectives: StateFlow<Boolean> = _isDerivingPerspectives.asStateFlow()
    internal val _perspectiveMessage = MutableStateFlow<String?>(null)
    val perspectiveMessage: StateFlow<String?> = _perspectiveMessage.asStateFlow()
    val voiceCueManager = VoiceCueManager(application)
    internal val lanRelayController = LanRelayController(application)

    internal val _currentTab = MutableStateFlow(CueTab.PROJECTS)
    val currentTab: StateFlow<CueTab> = _currentTab.asStateFlow()

    internal val _activeProjectId = MutableStateFlow<Long?>(null)
    val activeProjectId: StateFlow<Long?> = _activeProjectId.asStateFlow()

    internal val _lockedSlotId = MutableStateFlow<Long?>(null)
    val lockedSlotId: StateFlow<Long?> = _lockedSlotId.asStateFlow()

    internal val _selectedPreviewClipId = MutableStateFlow<Long?>(null)
    val selectedPreviewClipId: StateFlow<Long?> = _selectedPreviewClipId.asStateFlow()

    internal val _vlmConfig = MutableStateFlow(repository.loadVlmConfig())
    val vlmConfig: StateFlow<VlmConfig> = _vlmConfig.asStateFlow()

    private val _liveMetrics = MutableStateFlow(FrameMetrics.empty())
    val liveMetrics: StateFlow<FrameMetrics> = _liveMetrics.asStateFlow()

    internal val _lastCapturedClipId = MutableStateFlow<Long?>(null)
    val lastCapturedClipId: StateFlow<Long?> = _lastCapturedClipId.asStateFlow()

    internal val _isPlanning = MutableStateFlow(false)
    val isPlanning: StateFlow<Boolean> = _isPlanning.asStateFlow()

    private val _isImporting = MutableStateFlow(false)
    val isImporting: StateFlow<Boolean> = _isImporting.asStateFlow()

    internal val _planSummaryNote = MutableStateFlow<String?>(null)
    val planSummaryNote: StateFlow<String?> = _planSummaryNote.asStateFlow()

    /** 最近一次整片离线编排的端侧叙事草稿（分镜/口播要点/字幕文案 + 是否使用端侧小模型的诚实标注）。 */
    internal val _edgeNarrativeDraft = MutableStateFlow<EdgeNarrativeDraft?>(null)
    val edgeNarrativeDraft: StateFlow<EdgeNarrativeDraft?> = _edgeNarrativeDraft.asStateFlow()

    private val timelineHistory = TimelineHistoryStack<List<ClipEditSnapshot>>(maxEntries = 20)
    /** 任务卡 04：按历史条目 id 保存「新增片段 / 字幕改写 / 原话关联」附加载荷（既有步骤不传，行为不变）。 */
    private val historyStepExtras = mutableMapOf<Long, TimelineStepExtras>()

    private fun historyExtrasForCurrentCursor(): Pair<List<TimelineStepExtras>, List<TimelineStepExtras>> =
        timelineHistory.appliedEntries().mapNotNull { historyStepExtras[it.id] } to
            timelineHistory.undoneEntries().mapNotNull { historyStepExtras[it.id] }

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

    internal fun clearUndoHistory() {
        timelineHistory.clear()
        syncHistoryState()
    }

    // 版本切换检查点：记录最近一次切换 / 应用版本前的完整状态（片段快照 + 项目级版本字段），供对比视图「一键回滚」
    internal var lastVersionSwitchCheckpoint: VersionCompareLogic.VersionSwitchCheckpoint? = null
    internal val _canRollbackVersionSwitch = MutableStateFlow(false)
    val canRollbackVersionSwitch: StateFlow<Boolean> = _canRollbackVersionSwitch.asStateFlow()

    // 口述立场多版本衍生：生成中状态 / 操作提示 / 云端优化中的版本 id / 重新生成序号
    internal val _isDerivingStanceVersions = MutableStateFlow(false)
    val isDerivingStanceVersions: StateFlow<Boolean> = _isDerivingStanceVersions.asStateFlow()
    internal val _stanceVersionMessage = MutableStateFlow<String?>(null)
    val stanceVersionMessage: StateFlow<String?> = _stanceVersionMessage.asStateFlow()
    internal val _optimizingVersionId = MutableStateFlow<Long?>(null)
    val optimizingVersionId: StateFlow<Long?> = _optimizingVersionId.asStateFlow()
    internal var stanceDeriveSeed: Int = 0

    internal val _lastCutDiff = MutableStateFlow<DirectorCutDiff?>(null)
    val lastCutDiff: StateFlow<DirectorCutDiff?> = _lastCutDiff.asStateFlow()

    internal val _agentToolSteps = MutableStateFlow<List<AgentToolStep>>(emptyList())
    val agentToolSteps: StateFlow<List<AgentToolStep>> = _agentToolSteps.asStateFlow()

    internal val _agentChatMessages = MutableStateFlow<List<AgentChatMessage>>(emptyList())
    val agentChatMessages: StateFlow<List<AgentChatMessage>> = _agentChatMessages.asStateFlow()

    internal val _otioExportPath = MutableStateFlow<String?>(null)
    val otioExportPath: StateFlow<String?> = _otioExportPath.asStateFlow()

    internal val _exportStatus = MutableStateFlow<ExportStatus>(ExportStatus.Idle)
    val exportStatus: StateFlow<ExportStatus> = _exportStatus.asStateFlow()

    internal val _lanRelayState = MutableStateFlow(LanRelayState())
    val lanRelayState: StateFlow<LanRelayState> = _lanRelayState.asStateFlow()

    internal val _activeTranscript = MutableStateFlow<ClipTranscript?>(null)
    val activeTranscript: StateFlow<ClipTranscript?> = _activeTranscript.asStateFlow()

    internal val _isTranscribing = MutableStateFlow(false)
    val isTranscribing: StateFlow<Boolean> = _isTranscribing.asStateFlow()

    internal val _subtitleExportPath = MutableStateFlow<String?>(null)
    val subtitleExportPath: StateFlow<String?> = _subtitleExportPath.asStateFlow()

    internal val _telemetryCsvPath = MutableStateFlow<String?>(null)
    val telemetryCsvPath: StateFlow<String?> = _telemetryCsvPath.asStateFlow()

    internal val _benchmarkReport = MutableStateFlow<com.cuelens.app.benchmark.BenchmarkReport?>(null)
    val benchmarkReport: StateFlow<com.cuelens.app.benchmark.BenchmarkReport?> = _benchmarkReport.asStateFlow()

    internal val _isRunningBenchmark = MutableStateFlow(false)
    val isRunningBenchmark: StateFlow<Boolean> = _isRunningBenchmark.asStateFlow()

    internal val _benchmarkProgressText = MutableStateFlow("")
    val benchmarkProgressText: StateFlow<String> = _benchmarkProgressText.asStateFlow()

    internal val _benchmarkMdPath = MutableStateFlow<String?>(null)
    val benchmarkMdPath: StateFlow<String?> = _benchmarkMdPath.asStateFlow()

    // 体验反馈与评测面板：仅存本机、需用户同意；快照通过 StateFlow 发布给 UI
    internal val feedbackPanelPreferences = FeedbackPanelPreferences(application)
    internal val _feedbackPanel = MutableStateFlow(feedbackPanelPreferences.store().snapshot())
    val feedbackPanel: StateFlow<FeedbackPanelSnapshot> = _feedbackPanel.asStateFlow()
    internal val _feedbackExportFiles = MutableStateFlow<List<String>>(emptyList())
    val feedbackExportFiles: StateFlow<List<String>> = _feedbackExportFiles.asStateFlow()
    internal val _feedbackPanelMessage = MutableStateFlow<String?>(null)
    val feedbackPanelMessage: StateFlow<String?> = _feedbackPanelMessage.asStateFlow()

    // 真人试用匿名记录（任务卡 10）：默认关闭记录，需明确同意；仅存本机、可查看、可删除、可导出
    internal val trialBenchmarkPreferences = TrialBenchmarkPreferences(application)
    internal val _trialBenchmark = MutableStateFlow(trialBenchmarkPreferences.store().snapshot())
    val trialBenchmark: StateFlow<TrialBenchmarkSnapshot> = _trialBenchmark.asStateFlow()
    internal val _trialBenchmarkExportFiles = MutableStateFlow<List<String>>(emptyList())
    val trialBenchmarkExportFiles: StateFlow<List<String>> = _trialBenchmarkExportFiles.asStateFlow()
    internal val _trialBenchmarkMessage = MutableStateFlow<String?>(null)
    val trialBenchmarkMessage: StateFlow<String?> = _trialBenchmarkMessage.asStateFlow()

    // AI 决策说明：导出文件路径与提示（报告本身由 UI 从真实字段即时生成，不额外持久化）
    internal val _aiTransparencyExportFiles = MutableStateFlow<List<String>>(emptyList())
    val aiTransparencyExportFiles: StateFlow<List<String>> = _aiTransparencyExportFiles.asStateFlow()
    internal val _aiTransparencyMessage = MutableStateFlow<String?>(null)
    val aiTransparencyMessage: StateFlow<String?> = _aiTransparencyMessage.asStateFlow()

    // 可验证创作回执 / 成片数据护照：回执由 UI 从真实字段 + 本机文件哈希即时构建，这里只保存导出文件与提示
    internal val _creationReceiptExportFiles = MutableStateFlow<List<String>>(emptyList())
    val creationReceiptExportFiles: StateFlow<List<String>> = _creationReceiptExportFiles.asStateFlow()
    internal val _creationReceiptMessage = MutableStateFlow<String?>(null)
    val creationReceiptMessage: StateFlow<String?> = _creationReceiptMessage.asStateFlow()

    // 发布前合规总检：报告由纯 Kotlin 规则引擎从真实字段即时生成，这里只保存导出文件与提示
    private val _prePublishCheckExportFiles = MutableStateFlow<List<String>>(emptyList())
    val prePublishCheckExportFiles: StateFlow<List<String>> = _prePublishCheckExportFiles.asStateFlow()
    private val _prePublishCheckMessage = MutableStateFlow<String?>(null)
    val prePublishCheckMessage: StateFlow<String?> = _prePublishCheckMessage.asStateFlow()

    internal val _liveDirectorHint = MutableStateFlow<LiveDirectorHint?>(null)
    val liveDirectorHint: StateFlow<LiveDirectorHint?> = _liveDirectorHint.asStateFlow()

    private val _isAnalyzingLiveScene = MutableStateFlow(false)
    val isAnalyzingLiveScene: StateFlow<Boolean> = _isAnalyzingLiveScene.asStateFlow()

    internal val _previewRevision = MutableStateFlow(0)
    val previewRevision: StateFlow<Int> = _previewRevision.asStateFlow()

    internal val _coverCandidates = MutableStateFlow<List<CoverCandidate>>(emptyList())
    val coverCandidates: StateFlow<List<CoverCandidate>> = _coverCandidates.asStateFlow()

    internal val _publishCopyPack = MutableStateFlow<PublishCopyPack?>(null)
    val publishCopyPack: StateFlow<PublishCopyPack?> = _publishCopyPack.asStateFlow()

    internal val _isGeneratingPublishPack = MutableStateFlow(false)
    val isGeneratingPublishPack: StateFlow<Boolean> = _isGeneratingPublishPack.asStateFlow()

    internal val _coverSavedMessage = MutableStateFlow<String?>(null)
    val coverSavedMessage: StateFlow<String?> = _coverSavedMessage.asStateFlow()

    // 分享回顾长图：候选封面按需抽帧 + 保存相册提示（长图本身由纯逻辑 + 端侧 Canvas 即时渲染）
    internal val _isLoadingShareReviewCovers = MutableStateFlow(false)
    val isLoadingShareReviewCovers: StateFlow<Boolean> = _isLoadingShareReviewCovers.asStateFlow()
    internal val _shareReviewSavedMessage = MutableStateFlow<String?>(null)
    val shareReviewSavedMessage: StateFlow<String?> = _shareReviewSavedMessage.asStateFlow()

    // 多画幅批量导出：顺序任务队列（逐项进度 / 失败跳过或重试 / 已完成文件不受影响）
    internal val _batchExport = MutableStateFlow(BatchExportState())
    val batchExport: StateFlow<BatchExportState> = _batchExport.asStateFlow()
    internal var batchExportSnapshot: BatchExportSnapshot? = null
    internal var batchRunToken: Int = 0
    /** S01：单画幅导出的运行令牌；新导出 / 切项目时递增，过期回调不得覆盖当前状态、路径或回执。 */
    internal var singleExportRunToken: Int = 0

    // 一句话发布物料包：解析 → 方案预览 → 确认（版本草稿）→ 依次产出（失败单步重试，不覆盖已完成项）
    private val _releasePack = MutableStateFlow(ReleasePackState())
    val releasePack: StateFlow<ReleasePackState> = _releasePack.asStateFlow()
    private var releaseRunToken: Int = 0
    private var releaseJob: Job? = null
    /** 本次发布包成片步骤的原始导出路径（供创作回执关联同一 MP4 回执编号）。 */
    private var releaseExportedVideoPath: String? = null

    internal val _isCreatingCreativeClip = MutableStateFlow(false)
    val isCreatingCreativeClip: StateFlow<Boolean> = _isCreatingCreativeClip.asStateFlow()

    internal val _calibrationRevision = MutableStateFlow(0)
    /** 任务卡 02：目标关联 / 用途确认 / 已移除候选变化时递增，驱动统一计划、雷达与缺口报告同步重算。 */
    internal val _shotGoalRevision = MutableStateFlow(0)
    /** 任务卡 06：收工补救状态（离场 / 四选一处置 / 口述 / 删断言 / 待确认补拍 / 去重指纹）变化时递增。 */
    internal val _remedyRevision = MutableStateFlow(0)
    /** 任务卡 06：补救弹窗内的即时反馈（不写入全局 feedbackMessage，避免弹窗外或取景页残留）。 */
    internal val _remedyFeedback = MutableStateFlow<String?>(null)
    val remedyFeedback: StateFlow<String?> = _remedyFeedback.asStateFlow()
    /** 「该时间段已确认给其它目标」提示：用户点「明确复用」后按 allowReuse 再次确认。 */
    internal val _pendingReusePrompt = MutableStateFlow<PendingReusePrompt?>(null)
    val pendingReusePrompt: StateFlow<PendingReusePrompt?> = _pendingReusePrompt.asStateFlow()
    /**
     * 任务卡 09：试看会话（仅内存临时状态：模式 / 可拍预算 / 固定项 / 试看跳过 / 重排 / 换片预览 / 返回位置），
     * 不写入数据库、偏好或时间线；显式「生成草稿」才落盘。
     */
    internal val _animaticSession = MutableStateFlow(com.cuelens.app.animatic.AnimaticSession(projectId = 0L))
    internal val _animaticFeedback = MutableStateFlow<String?>(null)
    val animaticFeedback: StateFlow<String?> = _animaticFeedback.asStateFlow()
    internal val _isGeneratingAnimaticDraft = MutableStateFlow(false)
    val isGeneratingAnimaticDraft: StateFlow<Boolean> = _isGeneratingAnimaticDraft.asStateFlow()
    internal val _animaticReturn = MutableStateFlow<com.cuelens.app.animatic.AnimaticReturnEvent?>(null)
    val animaticReturn: StateFlow<com.cuelens.app.animatic.AnimaticReturnEvent?> = _animaticReturn.asStateFlow()
    internal val _isInstallingDemo = MutableStateFlow(false)
    val isInstallingDemo: StateFlow<Boolean> = _isInstallingDemo.asStateFlow()
    // R18 · 90 秒演示体验：4 步轻量提示（可跳过 / 返回 / 重新打开）与重置 / 回退状态。
    internal val demoQuickStartStore = DemoQuickStartStore(SharedPreferencesKeyValueStore(repository.prefs))
    internal val _demoQuickStart = MutableStateFlow(demoQuickStartStore.load())
    val demoQuickStart: StateFlow<DemoQuickStartState> = _demoQuickStart.asStateFlow()
    internal val _demoQuickStartNotice = MutableStateFlow<String?>(null)
    val demoQuickStartNotice: StateFlow<String?> = _demoQuickStartNotice.asStateFlow()
    internal val _isDemoFallbackApplying = MutableStateFlow(false)
    val isDemoFallbackApplying: StateFlow<Boolean> = _isDemoFallbackApplying.asStateFlow()
    internal val _isDemoResetting = MutableStateFlow(false)
    val isDemoResetting: StateFlow<Boolean> = _isDemoResetting.asStateFlow()
    private val _isInstallingCapsuleDemo = MutableStateFlow(false)
    val isInstallingCapsuleDemo: StateFlow<Boolean> = _isInstallingCapsuleDemo.asStateFlow()
    internal val _isCreatingCapsuleDraft = MutableStateFlow(false)
    val isCreatingCapsuleDraft: StateFlow<Boolean> = _isCreatingCapsuleDraft.asStateFlow()
    internal val _feedbackMessage = MutableStateFlow<String?>(null)
    val feedbackMessage: StateFlow<String?> = _feedbackMessage.asStateFlow()

    val activeTimelineVersions: StateFlow<List<TimelineVersionEntity>> = _activeProjectId
        .flatMapLatest { id -> if (id == null) flowOf(emptyList()) else repository.observeTimelineVersions(id) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val telemetryRecords: StateFlow<List<TelemetryRecordEntity>> = repository.observeTelemetryRecords()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    // R19：工程列表只保留一个 Room 观察者（`projects` 与桌面小组件快照共用同一份共享流），避免冷启动重复查询。
    private val sharedProjects = repository.observeProjects()
        .shareIn(viewModelScope, SharingStarted.Eagerly, replay = 1)
    val projects: StateFlow<List<ProjectEntity>> = sharedProjects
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

    // 任务卡 07：只换画面、保留原声的关联（cuelens_settings → picture_replacements_v1）与共享映射解析结果。
    // 解析同时依赖片段 / 项目 / 脱敏总开关与 revision：主片裁剪、移动、变速、拆分或撤销 / 重做后立即重算，不缓存旧映射。
    internal val _pictureReplacementRevision = MutableStateFlow(0)
    internal val _pictureReplacementMessage = MutableStateFlow<String?>(null)
    val pictureReplacementMessage: StateFlow<String?> = _pictureReplacementMessage.asStateFlow()
    internal fun bumpPictureReplacements() {
        _pictureReplacementRevision.value += 1
    }

    val activePictureReplacements: StateFlow<List<PictureReplacementAssociation>> = combine(
        _activeProjectId,
        _pictureReplacementRevision
    ) { id, _ ->
        if (id == null) emptyList() else repository.pictureReplacements(id)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val activeResolvedPictureReplacements: StateFlow<List<ResolvedPictureReplacement>> = combine(
        activeProject,
        activeClips,
        activePictureReplacements,
        _vlmConfig
    ) { project, clips, associations, cfg ->
        if (project == null) {
            emptyList()
        } else {
            PictureReplacementEngine.resolveAll(
                projectId = project.id,
                clips = clips,
                associations = associations,
                fileExists = { path ->
                    val f = File(path)
                    path.isNotBlank() && f.exists() && f.isFile && f.length() > 0L
                },
                sensitiveRedactionEnabled = cfg.sensitiveRedactionEnabled
            )
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    // R11：补充素材一键隐私扫描（按素材 ID；状态仅内存瞬时，通过与否始终以素材自身的扫描记录为准）。
    internal val _supplementScanStates = MutableStateFlow<Map<Long, SupplementScanUiState>>(emptyMap())
    val supplementScanStates: StateFlow<Map<Long, SupplementScanUiState>> = _supplementScanStates.asStateFlow()
    internal val supplementScanCoordinator: SupplementScanCoordinator by lazy { buildSupplementScanCoordinator() }

    /** R11 对 R12 的唯一交接接口：按工程 + 素材 ID 请求扫描（同一工程同一素材并发合并）。 */
    override fun requestClipSensitiveScan(projectId: Long, clipId: Long): Boolean =
        requestClipSensitiveScanImpl(projectId, clipId)

    // 任务卡 08：原意检查（纯只读规则引擎；提示不自动改写成片）。原句记录与人工确认保存在 cuelens_settings（meaning_check_v1）。
    internal val _meaningRevision = MutableStateFlow(0)
    internal val _meaningMessage = MutableStateFlow<String?>(null)
    val meaningMessage: StateFlow<String?> = _meaningMessage.asStateFlow()

    val activeMeaningCheck: StateFlow<MeaningCheckReport> = combine(
        _meaningRevision,
        activeProject,
        activeClips,
        activeSubtitleCues,
        activeResolvedPictureReplacements
    ) { _, project, clips, cues, pictures ->
        if (project == null) {
            MeaningCheckReport.EMPTY
        } else {
            val facts = runCatching { repository.getFactChecks(project.id) }.getOrDefault(emptyList())
            val input = buildMeaningInput(
                project = project,
                clips = clips,
                cues = cues,
                facts = facts,
                pictures = pictures,
                storedSources = repository.meaningSources(project.id),
                decisions = repository.meaningDecisions(project.id)
            )
            MeaningCheckEngine.evaluate(input)
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), MeaningCheckReport.EMPTY)

    /** 仅供桌面小组件快照使用：初始 null 表示 Room 尚未返回，防止冷启动时用空列表覆盖桌面上已有的真实快照。 */
    private val widgetProjects: StateFlow<List<ProjectEntity>?> = sharedProjects
        .map<List<ProjectEntity>, List<ProjectEntity>?> { it }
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

    internal val _isGeneratingChapters = MutableStateFlow(false)
    val isGeneratingChapters: StateFlow<Boolean> = _isGeneratingChapters.asStateFlow()

    internal val _chapterMessage = MutableStateFlow<String?>(null)
    val chapterMessage: StateFlow<String?> = _chapterMessage.asStateFlow()

    internal val _chapterExportPath = MutableStateFlow<String?>(null)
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

    internal fun windowsTotalMs(clips: List<ClipEntity>): Long =
        buildTimelineSegmentWindows(clips).lastOrNull()?.globalEndMs ?: 0L

    // ------------------------------------------------------------------
    // 端侧声音高光打点（启发式 DSP）：片段级 JSON 持久化；开关可关闭；进入剪辑台自动分析一次
    // ------------------------------------------------------------------

    // ------------------------------------------------------------------
    // P05 收音质量提示：独立纯逻辑控制器 + 非阻塞结果卡状态（不写数据库、不删片、不上传）
    // ------------------------------------------------------------------
    internal val _captureAudioQualityCard = MutableStateFlow<CaptureAudioQualityCardState>(CaptureAudioQualityCardState.Hidden)
    val captureAudioQualityCard: StateFlow<CaptureAudioQualityCardState> = _captureAudioQualityCard.asStateFlow()
    internal val captureAudioQualityController = CaptureAudioQualityController { state ->
        _captureAudioQualityCard.value = state
    }
    internal val captureAudioQualityPcmSource: CaptureAudioPcmSource = AndroidCaptureAudioPcmReader()
    // R14：本次录制是否刻意静音（未开启麦克风 / 定格合成无音轨）；入库后交给收音检查按静音意图处理，读取即移除。
    internal val deliberateSilentCaptureClipIds: MutableSet<Long> =
        java.util.concurrent.ConcurrentHashMap.newKeySet()

    internal val _isAnalyzingSoundHighlights = MutableStateFlow(false)
    val isAnalyzingSoundHighlights: StateFlow<Boolean> = _isAnalyzingSoundHighlights.asStateFlow()

    /** 分析进度（已完成片段数 to 总片段数）；未在分析时为 null。 */
    internal val _soundHighlightProgress = MutableStateFlow<Pair<Int, Int>?>(null)
    val soundHighlightProgress: StateFlow<Pair<Int, Int>?> = _soundHighlightProgress.asStateFlow()

    internal val _soundHighlightMessage = MutableStateFlow<String?>(null)
    val soundHighlightMessage: StateFlow<String?> = _soundHighlightMessage.asStateFlow()

    internal val _soundHighlightExportPath = MutableStateFlow<String?>(null)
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


    /** 手工添加声音高光点：起点相对片段裁剪起点（毫秒），超出范围自动夹取到当前裁剪窗口内。 */
    fun addManualSoundHighlight(
        clipId: Long,
        type: SoundEventType,
        offsetFromTrimStartMs: Long,
        durationMs: Long,
        note: String
    ) {
        addManualSoundHighlightImpl(clipId, type, offsetFromTrimStartMs, durationMs, note)
    }

    /** 手工删除任意声音高光点（自动 / 手动均可）。 */
    fun removeSoundHighlight(clipId: Long, eventId: String) {
        removeSoundHighlightImpl(clipId, eventId)
    }

    /** 仅清除自动识别的高光点，保留全部手动打点。 */
    fun clearAutoSoundHighlights() {
        clearAutoSoundHighlightsImpl()
    }

    fun dismissSoundHighlightMessage() {
        _soundHighlightMessage.value = null
    }

    /** 导出当前时间线的端侧声音高光清单（.txt，写到 Documents/CueLens，与章节时间戳导出同目录）。 */
    fun exportSoundHighlightList() {
        exportSoundHighlightListImpl()
    }

    // ------------------------------------------------------------------
    // 多机位自动对齐（端侧音频对齐 · 启发式）：持久化于 ProjectEntity.multicamAlignJson
    // ------------------------------------------------------------------

    internal val _isAligningMulticam = MutableStateFlow(false)
    val isAligningMulticam: StateFlow<Boolean> = _isAligningMulticam.asStateFlow()

    /** 对齐进度（已完成 to 总数；解码阶段与逐机位互相关阶段共用，未运行时为 null）。 */
    internal val _multicamProgress = MutableStateFlow<Pair<Int, Int>?>(null)
    val multicamProgress: StateFlow<Pair<Int, Int>?> = _multicamProgress.asStateFlow()

    internal val _multicamMessage = MutableStateFlow<String?>(null)
    val multicamMessage: StateFlow<String?> = _multicamMessage.asStateFlow()

    /** 对齐结果 / 手动操作 / 同步切换快照变化时自增，驱动 [multicamState] 重新计算。 */
    internal val _multicamRevision = MutableStateFlow(0)
    internal var multicamUndoSnapshot: MulticamSyncUndoSnapshot? = null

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
        alignMulticamImpl()
    }

    /** 以事务方式更新多机位对齐状态（手动微调 / 基准切换 / 机位偏好 / 手动指定机位）。 */

    fun adjustMulticamOffset(clipId: Long, deltaMs: Long) {
        adjustMulticamOffsetImpl(clipId, deltaMs)
    }

    /** 手动输入精确偏移（毫秒）。 */
    fun setMulticamOffset(clipId: Long, offsetMs: Long) {
        setMulticamOffsetImpl(clipId, offsetMs)
    }

    /** 恢复某机位的自动估算偏移。 */
    fun resetMulticamOffset(clipId: Long) {
        resetMulticamOffsetImpl(clipId)
    }

    /** 切换基准机位（所有偏移整体平移，不重新解码）。 */
    fun setMulticamAnchor(clipId: Long) {
        setMulticamAnchorImpl(clipId)
    }

    /** 设置机位在建议中的偏好（自动 / 优先 / 不参与）。 */
    fun setMulticamPreference(clipId: Long, preference: MulticamCameraPreference) {
        setMulticamPreferenceImpl(clipId, preference)
    }

    /** 手动指定某时间段的机位（尊重用户手动选择，优先于自动建议）。 */
    fun setMulticamPin(startMs: Long, endMs: Long, clipId: Long) {
        setMulticamPinImpl(startMs, endMs, clipId)
    }

    /** 清除与指定时间段重叠的手动指定机位，恢复自动建议。 */
    fun clearMulticamPin(startMs: Long, endMs: Long) {
        clearMulticamPinImpl(startMs, endMs)
    }

    fun clearAllMulticamPins() {
        clearAllMulticamPinsImpl()
    }

    /**
     * 同步切换到时间线：按当前机位建议（含手动指定机位）重建分段序列。
     * 尊重用户手动选择：存在用户锁定（userLocked）的参与机位时拒绝自动改写；应用前保存完整片段快照以支持撤销。
     */
    fun applyMulticamSyncCut() {
        applyMulticamSyncCutImpl()
    }

    /** 撤销最近一次「同步切换到时间线」，恢复应用前的全部片段与字幕。 */
    fun undoMulticamSyncCut() {
        undoMulticamSyncCutImpl()
    }

    /** 把当前工程映射为故事弧引擎的纯输入（成片起止与导出器 / 章节口径一致；不传任何文件路径）。 */

    /** 可用镜头口径与拍后缺口报告一致：用户标 GOOD 可用 / NEEDS_RETAKE 不可用，未标时按三项画质分判定。 */
    internal fun isClipUsableForStoryArc(clip: ClipEntity): Boolean = when (
        QualityLabel.entries.firstOrNull { it.name == clip.userQualityLabel }
    ) {
        QualityLabel.GOOD -> true
        QualityLabel.NEEDS_RETAKE -> false
        null -> clip.sharpnessScore >= 38 && clip.stabilityScore >= 42 && clip.exposureScore >= 35
    }

    /**
     * 任务卡 02 · 统一分镜目标计划：手机、平板、耳机锁下一镜、语音、局域网遥控、自动归位、首页与收工检查
     * 全部读取这一份匹配与排序结果（[ShotGoalEngine.evaluate]），不再各自检查 isCompleted 或重复匹配。
     */
    val shotGoalPlan: StateFlow<ShotGoalPlan> = combine(
        _activeProjectId,
        activeSlots,
        activeClips,
        _shotGoalRevision,
        _lockedSlotId
    ) { projectId, slots, clips, _, lockedSlotId ->
        val state = projectId?.let { repository.getShotGoalState(it) } ?: ShotGoalProjectState()
        ShotGoalEngine.evaluate(
            ShotGoalInput(
                projectId = projectId,
                slots = slots,
                clips = clips,
                state = state,
                lockedSlotId = lockedSlotId,
                calibration = calibration
            )
        )
    }.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5000),
        ShotGoalEngine.evaluate(ShotGoalInput(slots = emptyList(), clips = emptyList()))
    )

    val postShootGapReport: StateFlow<PostShootGapReport?> = combine(
        activeProject,
        shotGoalPlan,
        _calibrationRevision
    ) { project, plan, _ ->
        project?.let {
            PostShootGapReportBuilder.fromPlan(
                projectId = it.id,
                projectTitle = it.title,
                plan = plan,
                calibration = calibration,
                isDemoData = it.isDemoData
            )
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    /**
     * 任务卡 06 · 收工补救方案：与 [postShootGapReport] / [shotGoalPlan] 同源，随片段、事实、字幕、
     * 补救处置与待确认补拍自动复算（实现在 MainViewModelRemedy.kt；供收工检查弹窗、首页 / 剪辑台主动查看与 09 复用）。
     */
    val remedyPlan: StateFlow<LeaveRemedyPlan?> = buildRemedyPlanFlow()

    /**
     * 任务卡 09 · 试看序列：直接由 [remedyPlan]（含 02/05/06 结果）+ 当前槽位 / 片段 / 字幕 + 临时会话派生，
     * 不另算缺口 / 排序 / 有效时长；切换预算 / 固定 / 跳过 / 重排 / 换片预览后自动重算。
     */
    val animaticPreview: StateFlow<AnimaticPreview?> = buildAnimaticPreviewFlow()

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
        shotGoalPlan,
        activeClips,
        _liveMetrics
    ) { plan, clips, metrics ->
        // 与 shotGoalPlan / postShootGapReport 同一份计划；仅叠加实时帧画质告警（沿用 v0.17.0 口径）。
        val state = ShotGapEngine.toGapRadarState(
            plan.copy(qualityAlert = ShotGoalEngine.qualityAlert(clips, metrics))
        )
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
                    refreshPendingAutoSuggestions(list.first().id)
                }
            }
        }
        // S03：切换工程时关闭「保留原话做短版」并丢弃内存草稿（临时保护选择不持久化）。
        viewModelScope.launch {
            _activeProjectId.collect { id -> onActiveProjectChangedForKeepShort(id) }
        }
        // R11：切换工程时取消其它工程的补充素材扫描任务并清掉其瞬时状态，禁止旧回调写入新素材。
        viewModelScope.launch {
            _activeProjectId.collect { id -> onSupplementScanProjectChanged(id) }
        }
        // 桌面小组件统一快照：把当前项目、缺口、事实核对、章节/摘录、最近成片、遥测与评测摘要汇成一份 JSON，
        // 5 款小组件只读这一份快照；所有数据来自真实 Room / StateFlow，不联网、不编造。
        // R19：快照构建 / 偏好写入 / 小组件刷新全部移出主线程；冷启动与连续编辑的突发变更先合并 120ms 再只写最后一次，
        // 避免首页首帧后连续 5 次重建、写偏好与查询 5 类小组件（主线程约 40ms + 多次 IPC）。
        viewModelScope.launch(Dispatchers.Default) {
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
                val goalState = core.project?.let { repository.getShotGoalState(it.id) } ?: ShotGoalProjectState()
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
                        nowMs = System.currentTimeMillis(),
                        targets = goalState.targets,
                        purposes = goalState.purposes,
                        dismissed = goalState.dismissed
                    )
                )
            }.collectLatest { snapshot ->
                if (snapshot != null) {
                    delay(WIDGET_SNAPSHOT_COALESCE_MS)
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
                startOrResumeDemoQuickStart(projectId, show = true)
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

    private var firstDemoChecked = false
    private val _preparingFirstDemo = MutableStateFlow(false)
    val preparingFirstDemo: StateFlow<Boolean> = _preparingFirstDemo.asStateFlow()

    fun skipFirstDemoGuide() {
        if (!_preparingFirstDemo.value) return
        // 安装可能已开始写入数据库。保留后台安装结果，仅取消自动打开。
        demoQuickStartStore.skipAutoOpen()
        _preparingFirstDemo.value = false
    }

    fun ensureFirstLaunchDemoIfNeeded() {
        // Activity 重建可能再次进入 LaunchedEffect，一次会话只触发一次自动准备。
        if (firstDemoChecked) return
        firstDemoChecked = true
        if (_isInstallingDemo.value || projects.value.isNotEmpty() || demoQuickStartStore.skipAutomaticGuide) return
        _isInstallingDemo.value = true
        viewModelScope.launch {
            try {
                if (withContext(Dispatchers.IO) { DemoProjectInstaller.isAutomaticDemoDisabled(getApplication()) }) {
                    return@launch
                }
                // Room 的首次发射可能晚于首页。已有工程时不显示短暂的首次准备提示。
                val existing = withContext(Dispatchers.IO) { repository.getAllProjectsOnce() }
                if (existing.any { !it.isDemoData }) return@launch
                _preparingFirstDemo.value = existing.isEmpty()
                val projectId = withContext(Dispatchers.IO) {
                    DemoProjectInstaller.ensureFirstLaunchDemo(getApplication())
                } ?: return@launch
                val hasUsers = withContext(Dispatchers.IO) {
                    repository.getAllProjectsOnce().any { !it.isDemoData }
                }
                // 在最后一次挂起之后复核导航，不能抢走正在拍摄或刚创建的工程。
                if (canPresentFirstDemo(
                        projectId, _activeProjectId.value, _currentTab.value == CueTab.PROJECTS,
                        hasUsers, demoQuickStartStore.skipAutomaticGuide || _isWipingData.value
                    )
                ) {
                    _activeProjectId.value = projectId
                    startFirstLaunchDemoQuickStart(projectId)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                if (!demoQuickStartStore.skipAutomaticGuide) {
                    _feedbackMessage.value = "首次演示数据未能生成：${e.message ?: "请稍后重试"}；可在项目页点击「一键体验」重试。"
                }
            } finally {
                _preparingFirstDemo.value = false
                _isInstallingDemo.value = false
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
            bumpShotGoals()
            _feedbackMessage.value = "已保存标签纠正；后续缺口建议与补拍清单已按本机反馈校准。"
        }
    }

    fun markGapHintFeedback(shotType: ShotType, useful: Boolean) {
        calibration.markHint(shotType, useful)
        feedbackPreferences.persist()
        bumpShotGoals()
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
        val currentTask = _guidedReshoot.value
        if (tab != CueTab.CAMERA && _currentTab.value == CueTab.CAMERA && currentTask != null) {
            if (currentTask.candidateId == null) {
                // 离开取景页取消尚未拍摄的补拍任务；已入库待预览的候选保留，回到剪辑台继续确认。
                closeReshoot()
                if (tab == CueTab.EDIT) return
            }
        }
        _currentTab.value = tab
        if (tab == CueTab.EDIT) {
            _activeProjectId.value?.let { projectId ->
                restorePendingReshootForProject(projectId)
                // 任务卡 08：进入剪辑台时登记当前口述 / 字幕作为原句基线，之后改动才能对照出「本意是否被改」。
                viewModelScope.launch { seedMeaningBaselinesFor(projectId) }
            }
        }
    }

    /** 切换项目时清空已结束的批量导出结果；批次仍在进行时保留（继续按快照顺序导出）。 */
    internal fun resetBatchExportIfIdle() {
        if (!_batchExport.value.isActive) {
            _batchExport.value = BatchExportState()
            batchExportSnapshot = null
        }
    }

    fun selectProject(projectId: Long, targetTab: CueTab? = null) {
        _guidedReshoot.value = null
        _activeProjectId.value = projectId
        onCaptureAudioQualityProjectChanged(projectId)
        onActiveProjectChangedForKeepShort(projectId)
        _pendingAutoSuggestions.value = emptyList()
        _pendingReusePrompt.value = null
        // 任务卡 09：切项目后清空试看临时会话 / 反馈 / 返回事件，避免上一个项目的跳过 / 重排 / 换片串入。
        _animaticSession.value = com.cuelens.app.animatic.AnimaticSession(projectId = projectId)
        _animaticFeedback.value = null
        _animaticReturn.value = null
        _lockedSlotId.value = null
        _selectedPreviewClipId.value = null
        singleExportRunToken += 1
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
        // 任务卡 01：重进项目时载入迟到的听写建议；进入剪辑台时找回已入库的待预览补拍。
        refreshPendingAutoSuggestions(projectId)
        if (targetTab == CueTab.EDIT) {
            restorePendingReshootForProject(projectId)
        }
        // 任务卡 08：选中项目时登记当前口述 / 字幕为原句基线（不覆盖已确认 / 已修正的原句）。
        viewModelScope.launch { seedMeaningBaselinesFor(projectId) }
    }

    fun createAndOpenProject(
        title: String,
        template: SceneTemplate,
        customIntent: String
    ) {
        viewModelScope.launch {
            val newId = repository.createProject(title, template, customIntent)
            _activeProjectId.value = newId
            onCaptureAudioQualityProjectChanged(newId)
            _pendingAutoSuggestions.value = emptyList()
            _pendingReusePrompt.value = null
            _lockedSlotId.value = null
            _selectedPreviewClipId.value = null
            _lastCapturedClipId.value = null
            singleExportRunToken += 1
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
        // 任务卡 02：实时导演提示的「待拍槽位」也按统一计划口径（有可用素材 / 已确认）映射，不再读旧 isCompleted。
        val coveredIds = shotGoalPlan.value.coveredSlotIds
        val slotsSnapshot = activeSlots.value.map { it.copy(isCompleted = it.id in coveredIds) }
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
            onDemoProjectDeleted(projectId)
            if (_activeProjectId.value == projectId) {
                _activeProjectId.value = projects.value.firstOrNull { it.id != projectId }?.id
            }
            onCaptureAudioQualityProjectChanged(_activeProjectId.value)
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

    internal val redactionUndoStacks = mutableMapOf<Long, ArrayDeque<List<ManualRedactionRegion>>>()
    internal val _redactionUndoRevision = MutableStateFlow(0)

    /** 当前预览片段是否存在可撤销的手动脱敏操作（随选中片段切换自动重算）。 */
    val canUndoRedaction: StateFlow<Boolean> = combine(_selectedPreviewClipId, _redactionUndoRevision) { clipId, _ ->
        clipId != null && !redactionUndoStacks[clipId].isNullOrEmpty()
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)



    fun addManualRedactionRegion(clipId: Long, region: ManualRedactionRegion) {
        addManualRedactionRegionImpl(clipId, region)
    }

    fun removeManualRedactionRegion(clipId: Long, regionId: String) {
        removeManualRedactionRegionImpl(clipId, regionId)
    }

    fun clearManualRedactionRegions(clipId: Long) {
        clearManualRedactionRegionsImpl(clipId)
    }

    fun mergeManualRedactionRegions(clipId: Long) {
        mergeManualRedactionRegionsImpl(clipId)
    }

    fun undoManualRedaction(clipId: Long) {
        undoManualRedactionImpl(clipId)
    }

    // ------------------------------------------------------------------
    // 敏感信息脱敏扩展（车牌 / 门牌地址 / 证件 / 手机屏幕通知·聊天界面）：
    // 端侧像素启发式扫描 → 自动脱敏框（SENSITIVE_AUTO，与手动 / 模板框共用 manualRedactRegionsJson 与预览 / 导出链路）
    // ------------------------------------------------------------------

    internal val _isAnalyzingSensitiveRegions = MutableStateFlow(false)
    val isAnalyzingSensitiveRegions: StateFlow<Boolean> = _isAnalyzingSensitiveRegions.asStateFlow()

    internal val _sensitiveScanProgress = MutableStateFlow<Pair<Int, Int>?>(null)
    val sensitiveScanProgress: StateFlow<Pair<Int, Int>?> = _sensitiveScanProgress.asStateFlow()

    internal val _sensitiveScanMessage = MutableStateFlow<String?>(null)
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
        analyzeSensitiveRegionsImpl()
    }

    /** 清除所有片段的自动敏感脱敏框（保留手动 / 模板框），可逐片段撤销；保留扫描记录，不会自动加回。 */
    fun clearAutoSensitiveRegions() {
        clearAutoSensitiveRegionsImpl()
    }


    fun rebuildVisualSemanticIndex() {
        rebuildVisualSemanticIndexImpl()
    }

    // ------------------------------------------------------------------
    // 自动章节与小标题：端侧规则切分（离线）→ 可选云端标题优化（需 Key，失败回退）→ 重命名 / 合并 / 拆分 / 调边界 → 导出
    // ------------------------------------------------------------------

    /** 把当前启用片段映射为章节引擎输入（成片全局起止与导出器一致；槽位标题 / 字幕 / 已核对事实作为标题素材）。 */


    /** 端侧规则生成章节（离线，不上传任何数据）。 */
    fun generateChapters() {
        generateChaptersImpl()
    }

    /**
     * 云端优化标题（可选，需配置 Key 并主动触发）：只上传章节标题与口述 / 字幕文本，边界不变；失败回退端侧标题并如实提示。
     */
    fun refineChapterTitlesWithCloud() {
        refineChapterTitlesWithCloudImpl()
    }

    fun renameChapter(chapterId: String, title: String) {
        renameChapterImpl(chapterId, title)
    }

    fun mergeChapter(chapterId: String, withNext: Boolean) {
        mergeChapterImpl(chapterId, withNext)
    }

    fun splitChapter(chapterId: String, atMs: Long) {
        splitChapterImpl(chapterId, atMs)
    }

    fun adjustChapterBoundary(chapterId: String, startMs: Long, endMs: Long) {
        adjustChapterBoundaryImpl(chapterId, startMs, endMs)
    }

    fun clearChapters() {
        clearChaptersImpl()
    }

    fun dismissChapterMessage() {
        _chapterMessage.value = null
    }

    /** 导出「章节时间戳文本」（标题 + 起止时间 + 来源 / 切分依据）到 Documents/CueLens。 */
    fun exportChapterTimestamps() {
        exportChapterTimestampsImpl()
    }

    fun openPublishPack() {
        openPublishPackImpl()
    }

    fun generatePublishPack(platform: PublishPlatform) {
        generatePublishPackImpl(platform)
    }

    /**
     * 打开「分享回顾长图」前准备候选封面帧（复用发布文案包的封面候选；无 Key 可用，纯端侧抽帧）。
     * 候选列表已存在时不重复抽帧；长图内容与渲染均在弹窗内按真实字段即时构建。
     */
    fun openShareReview() {
        openShareReviewImpl()
    }

    /** 将分享回顾长图位图写入系统相册 Pictures/CueLens（复用 GalleryMediaPublisher；写入后回收位图）。 */
    fun saveShareReviewBitmap(bitmap: Bitmap, fileNamePrefix: String) {
        saveShareReviewBitmapImpl(bitmap, fileNamePrefix)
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

    internal val _guidedReshoot = MutableStateFlow<GuidedReshoot?>(null)
    internal val guidedReshoot = _guidedReshoot.asStateFlow()
    private val _isSavingGuidedClip = MutableStateFlow(false)
    internal val isSavingGuidedClip = _isSavingGuidedClip.asStateFlow()
    internal val _isPlacingReshoot = MutableStateFlow(false)
    internal val isPlacingReshoot = _isPlacingReshoot.asStateFlow()

    // P03：原句补拍返回核对结果（仅内存，不新增持久化字段）。READY 时沿用既有补拍预览弹窗；
    // 其余状态只提示重新选择 / 只读定位 / 保留新拍素材，不改时间线。
    internal val _quoteReturnDecision = MutableStateFlow<QuoteReshootEngine.ReturnDecision?>(null)
    val quoteReturnDecision: StateFlow<QuoteReshootEngine.ReturnDecision?> = _quoteReturnDecision.asStateFlow()

    // 任务卡 04：从原话找画面 → 采用补充画面的草稿提交状态（Idle / Applying / Applied / Rejected）
    internal val _quoteInsertStatus = MutableStateFlow<QuoteInsertStatus>(QuoteInsertStatus.Idle)
    val quoteInsertStatus: StateFlow<QuoteInsertStatus> = _quoteInsertStatus.asStateFlow()

    /** 任务卡 01：迟到的自动听写建议（用户编辑/清空期间返回的旧结果，只能由用户显式采用或忽略）。 */
    internal val _pendingAutoSuggestions = MutableStateFlow<List<PendingTranscriptionSuggestion>>(emptyList())
    val pendingAutoSuggestions: StateFlow<List<PendingTranscriptionSuggestion>> = _pendingAutoSuggestions.asStateFlow()

    fun openGapSlotToShoot(slotId: Long) {
        val slot = activeSlots.value.firstOrNull { it.id == slotId } ?: return
        if (_currentTab.value == CueTab.EDIT) {
            // 任务卡 02：替换目标取统一计划里「目标已确认且已入剪」的片段（而非仅看旧 slotId / isCompleted）。
            val planState = shotGoalPlan.value.slots.firstOrNull { it.slotId == slot.id }
            val confirmedInEdit = planState?.inEditClipIds.orEmpty()
                .mapNotNull { id -> activeClips.value.firstOrNull { it.id == id && !it.userLocked } }
                .firstOrNull()
            val replacement = confirmedInEdit ?: activeClips.value.firstOrNull {
                it.slotId == slot.id && it.includeInEdit && !it.userLocked
            }
            openGuidedReshoot(slot, replacement?.id)
        } else {
            openSlotToShoot(slot)
        }
    }

    /**
     * 任务卡 06：从收工补救方案点「现在补拍」时调用。把分镜（slotId）与同一任务标识交给补拍任务与录制票据，
     * 录制候选入库后先挂起待预览，回到剪辑台预览确认后才消除缺口（任务标识由补救待办记录）。
     */
    internal fun startRemedyReshoot(slot: ShotSlotEntity, taskId: String) {
        openGuidedReshoot(
            slot = slot,
            title = slot.title,
            guidance = slot.guidance,
            taskIdOverride = taskId
        )
    }

    private fun openGuidedReshoot(
        slot: ShotSlotEntity?,
        targetClipId: Long? = null,
        afterClipId: Long? = null,
        title: String = slot?.title.orEmpty(),
        shotType: ShotType? = slot?.let { ShotType.fromNameSafe(it.shotType) },
        guidance: String = slot?.guidance.orEmpty(),
        quote: QuoteReshootContext? = null,
        taskIdOverride: String? = null
    ) {
        val projectId = _activeProjectId.value ?: return
        val included = activeClips.value.filter { it.includeInEdit }
        val targetIndex = included.indexOfFirst { it.id == targetClipId }
        val slotOrderById = activeSlots.value.associate { it.id to it.orderIndex }
        val planStates = shotGoalPlan.value.slots
        val nextSlotIndex = if (slot == null) -1 else included.indexOfFirst { clip ->
            val order = slotOrderById[clip.slotId]
                ?: planStates.firstOrNull { clip.id in it.inEditClipIds || clip.id in it.confirmedClipIds }?.orderIndex
                ?: return@indexOfFirst false
            order > slot.orderIndex
        }
        val selectedIndex = included.indexOfFirst { it.id == (afterClipId ?: _selectedPreviewClipId.value) }
        val position = when {
            targetIndex >= 0 -> targetIndex
            nextSlotIndex >= 0 -> nextSlotIndex
            selectedIndex >= 0 -> selectedIndex + 1
            else -> included.size
        }
        _guidedReshoot.value = GuidedReshoot(
            projectId = projectId,
            slotId = slot?.id,
            title = title,
            shotType = shotType,
            guidance = guidance,
            previousId = included.getOrNull(position - 1)?.id,
            nextId = included.getOrNull(position)?.id,
            replaceId = included.getOrNull(targetIndex)?.takeUnless { it.userLocked }?.id,
            // 本次补拍任务标识：录制开始时进入录制票据，候选入库后随待预览待办一起持久化。
            taskId = taskIdOverride?.takeIf { it.isNotBlank() } ?: "reshoot-$projectId-${System.currentTimeMillis()}",
            quote = quote
        )
        _lockedSlotId.value = slot?.id
        _currentTab.value = CueTab.CAMERA
    }

    fun startQuoteReshoot(clipId: Long, subject: String) {
        val source = activeClips.value.firstOrNull { it.id == clipId && it.includeInEdit } ?: return
        val title = subject.trim().take(80).ifBlank { return }
        openGuidedReshoot(
            slot = null,
            afterClipId = source.id,
            title = title,
            guidance = "拍摄「$title」的补充画面，回到原话之后预览衔接。"
        )
    }

    /**
     * 任务卡 04：从「从原话找画面」未命中时发起现场补拍，把句子定位信息（片段 / 字幕 ID / 源时间范围 / 当前时间线位置 /
     * 锚点）带到补拍恢复流程；待预览补拍待办会随任务一起持久化并在重进项目时恢复。
     */
    fun startQuoteReshootFromQuote(context: QuoteReshootContext, subject: String) {
        val source = activeClips.value.firstOrNull { it.id == context.quoteClipId && it.includeInEdit } ?: return
        val title = subject.trim().take(80)
            .ifBlank { context.quoteText.trim().take(40) }
            .ifBlank { return }
        openGuidedReshoot(
            slot = null,
            afterClipId = source.id,
            title = title,
            guidance = "拍摄「${title}」的补充画面；回到原话「${context.quoteText.take(24)}」之后预览衔接，确认后才会写入时间线。",
            quote = context
        )
    }

    /** P03：当前工程是否已有待补拍任务 / 待预览补拍素材（有则先提示，不覆盖）。 */
    fun pendingReshootConflict(projectId: Long? = _activeProjectId.value): String? {
        if (projectId == null) return null
        return QuoteReshootEngine.pendingConflict(_guidedReshoot.value, repository.findPendingReshoot(projectId), projectId)
    }

    /**
     * P03：从 P02 静音读字幕来源详情选中一句话后，用户已在确认弹窗中确认目标文本才调用。
     * 记录工程 / 主片 / 字幕 ID / 文本快照 / 源区间（复用 [QuoteReshootContext]，不新增持久化字段），
     * 已有待补拍任务时只提示、不覆盖；确认前不改动时间线。
     */
    fun startQuoteReshootFromReading(readingLine: com.cuelens.app.cloud.ReadingLine, goal: String) {
        val projectId = _activeProjectId.value ?: return
        pendingReshootConflict(projectId)?.let { conflict ->
            _feedbackMessage.value = conflict
            return
        }
        val prefill = QuoteReshootEngine.buildPrefill(
            projectId = projectId,
            clips = activeClips.value,
            cues = activeSubtitleCues.value,
            readingLine = readingLine,
            goalInput = goal
        ) ?: run {
            _feedbackMessage.value = "时间线或字幕已变化，请重新选择句子后再补拍。"
            return
        }
        val source = activeClips.value.firstOrNull { it.id == prefill.context.quoteClipId && it.includeInEdit } ?: run {
            _feedbackMessage.value = "原句所在片段已不在时间线中，请重新选择句子。"
            return
        }
        if (source.userLocked) {
            _feedbackMessage.value = "原句所在片段已锁定，未创建补拍任务；请先解锁或另选句子。"
            return
        }
        _quoteReturnDecision.value = null
        openGuidedReshoot(
            slot = null,
            afterClipId = source.id,
            title = prefill.goal,
            guidance = prefill.guidance,
            quote = prefill.context
        )
    }

    /** P03：补拍返回不能可靠恢复时，仅对原句做只读定位（不改任何数据）。 */
    fun locateQuoteReturnTarget() {
        val decision = _quoteReturnDecision.value ?: return
        val locate = decision.locate ?: return
        if (locate.projectId != _activeProjectId.value) {
            _feedbackMessage.value = "原句位于另一个工程，请先切换到该工程再定位。"
            return
        }
        _quoteReturnDecision.value = null
        requestStoryArcLocate(locate.clipId, locate.globalStartMs)
    }

    /** P03：关闭「仅可只读定位 / 请重新选择」提示（新拍素材已按素材保留，不改时间线）。 */
    fun dismissQuoteReturnDecision() {
        _quoteReturnDecision.value = null
    }

    fun closeReshoot() {
        val task = _guidedReshoot.value ?: return
        if (_isPlacingReshoot.value) return
        _guidedReshoot.value = null
        _lockedSlotId.value = null
        _quoteReturnDecision.value = null
        val quoteLocate = task.quote?.let {
            QuoteReshootEngine.locateFor(task.projectId, activeClips.value, activeSubtitleCues.value, it)
        }
        if (task.candidateId != null) {
            // 「仅存素材」/ 关闭预览：候选片段保留在素材库（不入剪），清理待预览待办，重启不再重复恢复。
            viewModelScope.launch { repository.keepReshootAsAsset(task) }
            // 任务卡 09：从试看序列点缺口来补拍、选择「仅存素材」时回到同一位置回看（候选仍为待确认占位，不算已拍）。
            requestAnimaticReturnIfWaiting(task.projectId, task.slotId)
            if (task.quote != null) {
                _feedbackMessage.value = "已保留新拍素材，未插入时间线；原句与时间线未改动，可撤销。"
            }
        } else {
            clearAnimaticAwaitingReturn(task.projectId)
            if (task.quote != null) {
                _feedbackMessage.value = "已取消补拍：没有生成新素材，不算完成；原句与时间线未改动。"
            }
        }
        if (quoteLocate != null) {
            // 回到原句（只读定位）
            requestStoryArcLocate(quoteLocate.clipId, quoteLocate.globalStartMs)
        } else {
            seekToReshootAnchor(activeClips.value, task.nextId ?: task.previousId)
        }
    }

    fun retryReshoot() {
        val task = _guidedReshoot.value ?: return
        if (_isPlacingReshoot.value) return
        val previousCandidate = task.candidateId
        _quoteReturnDecision.value = null
        _guidedReshoot.value = task.copy(candidateId = null, insertSlot = null)
        _lockedSlotId.value = task.slotId
        _currentTab.value = CueTab.CAMERA
        if (previousCandidate != null) {
            // 旧候选仍作为素材保留，但不再作为待预览待办反复弹出。
            viewModelScope.launch {
                repository.keepReshootAsAsset(task)
                // 任务卡 06：重拍时清除旧候选映射；新候选入库前该分镜仍待补拍。
                repository.clearRemedyCandidate(task.projectId, task.taskId)
                _remedyRevision.value += 1
            }
        }
    }

    /** 原时间线变化后重新选择插入位置；立即持久化，断开重进仍保留该选择。 */
    fun selectReshootInsertSlot(slot: ReshootInsertSlot?) {
        val task = _guidedReshoot.value ?: return
        if (task.candidateId == null || _isPlacingReshoot.value) return
        _guidedReshoot.value = task.copy(insertSlot = slot)
        viewModelScope.launch {
            repository.updatePendingReshootInsertSlot(task.projectId, task.taskId, slot)
        }
    }

    /**
     * 任务卡 05：确认放置补拍候选。用户确认「推荐区间」时传入源媒体毫秒区间 `[rangeStartMs, rangeEndMs)`，
     * 在同一事务里写入候选的 trimStartMs / trimEndMs（整段传 null，保持完整素材）；只改数据库裁剪字段，不改源文件。
     */
    fun applyReshoot(replace: Boolean, rangeStartMs: Long? = null, rangeEndMs: Long? = null) {
        val task = _guidedReshoot.value ?: return
        if (_isPlacingReshoot.value) return
        // P03：错项目不改动当前工程；原句补拍只新增一次，不替换原片段。
        if (_activeProjectId.value != task.projectId) {
            _feedbackMessage.value = "这段补拍属于另一个工程，当前工程未改动；请切回原工程处理。"
            return
        }
        if (task.quote != null && replace) {
            _feedbackMessage.value = "回到原句只新增补拍画面，不替换原片段。"
            return
        }
        val candidateRange: Pair<Long, Long>? =
            if (rangeStartMs != null && rangeEndMs != null) rangeStartMs to rangeEndMs else null
        _isPlacingReshoot.value = true
        viewModelScope.launch {
            try {
                // P03：确认前再次核对同一工程 / 素材 / 字幕未被重新生成 / 原区间仍有效 / 脱敏已核实。
                if (task.quote != null) {
                    val decision = evaluateQuoteReturnTask(task)
                    if (decision != null && !decision.isReady) {
                        _quoteReturnDecision.value = decision
                        if (_guidedReshoot.value == task) _guidedReshoot.value = null
                        repository.keepReshootAsAsset(task)
                        _feedbackMessage.value = decision.message
                        return@launch
                    }
                }
                when (
                    val outcome = repository.applyReshootTask(
                        task = task,
                        replace = replace,
                        candidateRange = candidateRange,
                        muteCandidate = task.quote != null
                    )
                ) {
                    is EditCommitOrchestrator.ReshootApplyOutcome.Applied -> {
                        // 任务卡 05：记录用户确认应用的区间（仅轻量元数据；撤销/整段可在预览页再次调整）。
                        if (candidateRange != null) {
                            outcome.after.firstOrNull { it.id == outcome.candidateClipId }?.let { placed ->
                                runCatching {
                                    repository.saveStableRangeApplied(
                                        filePath = placed.filePath,
                                        durationMs = placed.durationMs,
                                        range = candidateRange,
                                        nowMs = System.currentTimeMillis(),
                                        lockedByUser = false,
                                        source = "RESHOOT_CONFIRM"
                                    )
                                }
                            }
                        }
                        // 任务卡 04：由原话发起的补拍确认后，补记「原话 ↔ 补拍候选」关联供 07 复用（不触碰时间线数据）。
                        // 只有插入方案才记为原话补充画面；替换方案保持原语义。
                        val quoteAssociation: QuotePictureAssociation? = if (!replace) {
                            task.quote?.let { quote ->
                                val candidate = outcome.after.firstOrNull { it.id == outcome.candidateClipId }
                                if (candidate == null) null else {
                                    val window = QuotePictureEngine.effectiveWindow(candidate)
                                    val beforeMs = QuotePictureEngine.totalPlayDurationMs(outcome.before)
                                    val afterMs = QuotePictureEngine.totalPlayDurationMs(outcome.after)
                                    QuotePictureEngine.buildReshootAssociation(
                                        context = quote,
                                        projectId = task.projectId,
                                        candidateClipId = outcome.candidateClipId,
                                        candidateRangeStartMs = window?.startMs ?: 0L,
                                        candidateRangeEndMs = window?.endMs ?: candidate.durationMs,
                                        candidateSpeed = candidate.speed,
                                        durationIncrementMs = (afterMs - beforeMs).coerceAtLeast(0L),
                                        candidateFilePath = candidate.filePath,
                                        nowMs = System.currentTimeMillis()
                                    )
                                }
                            }
                        } else {
                            null
                        }
                        if (quoteAssociation != null) {
                            runCatching { repository.saveQuoteAssociation(quoteAssociation) }
                        }
                        // 任务卡 06：用户确认补拍候选（插入 / 替换成功）后才在补救待办里记为已确认并消除缺口。
                        repository.confirmRemedyShoot(task.projectId, task.taskId, outcome.candidateClipId)
                        // 补拍候选入剪后统一计划重算：「目标已确认」保持，「已入剪」随 includeInEdit 更新。
                        bumpShotGoals()
                        // 任务卡 09：从试看序列点缺口去补拍、确认后回到同一位置回看变化（同一分镜 / 预算 / 重排会话保留）。
                        requestAnimaticReturnIfWaiting(task.projectId, task.slotId)
                        if (_activeProjectId.value == task.projectId) {
                            if (_guidedReshoot.value == task) {
                                _guidedReshoot.value = null
                                _quoteReturnDecision.value = null
                                pushUndoSnapshots(
                                    snapshotClipsForVersion(outcome.before),
                                    label = when {
                                        replace -> "替换为补拍镜头"
                                        task.quote != null -> "回到原句插入补拍画面"
                                        else -> "插入补拍镜头"
                                    },
                                    afterSnapshots = snapshotClipsForVersion(outcome.after),
                                    extras = quoteAssociation?.let { TimelineStepExtras(quoteAssociations = listOf(it)) }
                                )
                                if (task.quote != null) {
                                    val locate = QuoteReshootEngine.locateFor(
                                        task.projectId, outcome.after, activeSubtitleCues.value, task.quote
                                    )
                                    if (locate != null) requestStoryArcLocate(locate.clipId, locate.globalStartMs)
                                    else seekToReshootAnchor(outcome.after, outcome.candidateClipId)
                                } else {
                                    seekToReshootAnchor(outcome.after, outcome.candidateClipId)
                                }
                            }
                        } else {
                            _feedbackMessage.value = "补拍已放入录制时的项目时间线。"
                        }
                    }
                    is EditCommitOrchestrator.ReshootApplyOutcome.Rejected -> {
                        when (outcome.rejection) {
                            EditCommitOrchestrator.ReshootRejection.POSITION_CHANGED -> {
                                // 保留弹窗：清除可能已失效的重新选位，让用户重新选择落点或仅存素材。
                                _guidedReshoot.value = task.copy(insertSlot = null)
                                _feedbackMessage.value = outcome.rejection.message
                            }
                            EditCommitOrchestrator.ReshootRejection.RANGE_INVALID -> {
                                // 保留弹窗与候选：用户重新选择推荐区间或改用整段即可，时间线未改动。
                                _feedbackMessage.value = outcome.rejection.message
                            }
                            EditCommitOrchestrator.ReshootRejection.ALREADY_INCLUDED -> {
                                if (_guidedReshoot.value == task) _guidedReshoot.value = null
                                _feedbackMessage.value = outcome.rejection.message
                                seekToReshootAnchor(activeClips.value, task.candidateId ?: task.nextId ?: task.previousId)
                            }
                            EditCommitOrchestrator.ReshootRejection.CANDIDATE_MISSING,
                            EditCommitOrchestrator.ReshootRejection.CANDIDATE_LOCKED,
                            EditCommitOrchestrator.ReshootRejection.PROJECT_MISSING -> {
                                if (_guidedReshoot.value == task) _guidedReshoot.value = null
                                _feedbackMessage.value = outcome.rejection.message
                                seekToReshootAnchor(activeClips.value, task.nextId ?: task.previousId)
                            }
                        }
                    }
                    is EditCommitOrchestrator.ReshootApplyOutcome.Failed -> {
                        // 事务已回滚、待预览待办仍在：保留弹窗以便重试。
                        _feedbackMessage.value = "暂时无法放入时间线，补拍素材已保存。"
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _feedbackMessage.value = "暂时无法放入时间线，补拍素材已保存。"
            } finally {
                _isPlacingReshoot.value = false
            }
        }
    }

    // ------------------------------------------------------------------
    // 任务卡 01 · 录制票据 / 迟到听写建议 / 待预览补拍恢复
    // ------------------------------------------------------------------

    /**
     * 录制开始时由取景页调用：记录「项目 + 分镜 + 本次补拍任务标识」到录制票据并落盘。
     * 保存阶段只认票据上的 projectId，切换项目或后台回调迟到都不会写错归属。
     */
    fun beginCaptureSession(): CaptureTicket? {
        val projectId = _activeProjectId.value ?: return null
        val task = _guidedReshoot.value?.takeIf { it.projectId == projectId && it.candidateId == null }
        val slotId = task?.slotId ?: _lockedSlotId.value
        return repository.beginCaptureSession(projectId, slotId, task?.taskId)
    }

    fun applyPendingAutoSuggestion(clipId: Long) {
        val projectId = _activeProjectId.value ?: return
        viewModelScope.launch {
            val outcome = repository.applyPendingTranscriptionSuggestion(projectId, clipId)
            refreshPendingAutoSuggestions(projectId)
            _feedbackMessage.value = when (outcome) {
                is EditCommitOrchestrator.AutoTranscriptionCommitOutcome.Applied ->
                    "已采用听写建议并重新核对事实。"
                is EditCommitOrchestrator.AutoTranscriptionCommitOutcome.Suggested ->
                    "建议已保留。"
                is EditCommitOrchestrator.AutoTranscriptionCommitOutcome.Dropped ->
                    "素材或建议已不存在，已忽略。"
                is EditCommitOrchestrator.AutoTranscriptionCommitOutcome.Failed ->
                    "暂时无法写入建议，请稍后重试。"
            }
        }
    }

    fun dismissPendingAutoSuggestion(clipId: Long) {
        val projectId = _activeProjectId.value ?: return
        repository.dismissPendingTranscriptionSuggestion(projectId, clipId)
        refreshPendingAutoSuggestions(projectId)
    }

    private fun seekToReshootAnchor(clips: List<ClipEntity>, clipId: Long?) {
        val window = buildTimelineSegmentWindows(clips.filter { it.includeInEdit })
            .firstOrNull { it.clip.id == clipId }
        if (window == null) {
            _currentTab.value = CueTab.EDIT
        } else {
            requestStoryArcLocate(window.clip.id, window.globalStartMs)
        }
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
     * 导演笔记把拍摄目标和关联片段交给补拍流程，由用户在返回剪辑后确认。
     */
    fun startStoryArcReshoot(note: DirectorNote) {
        val slot = activeSlots.value.firstOrNull { it.id == note.slotId }
        openGuidedReshoot(
            slot = slot,
            targetClipId = note.targetClipId,
            title = slot?.title ?: note.reshootTitle.ifBlank { note.title },
            shotType = slot?.let { ShotType.fromNameSafe(it.shotType) } ?: note.reshootShotType,
            guidance = slot?.guidance ?: note.reshootHint.ifBlank { note.suggestion }
        )
    }

    fun saveCurrentAsVersion(name: String, preset: AudiencePreset = AudiencePreset.PUBLIC_GUIDE) {
        saveCurrentAsVersionImpl(name, preset)
    }

    fun switchTimelineVersion(version: TimelineVersionEntity) {
        switchTimelineVersionImpl(version)
    }

    /**
     * 版本对比「一键回滚」：恢复到最近一次切换 / 应用版本前的完整状态
     * （片段排序 / 入选 / 裁剪 / 字幕草稿 / 配音 / 变速 / 转场 / 音量 + 叙事风格 / BGM / LUT / 画幅 / 当前版本名）。
     */
    fun rollbackLastVersionSwitch() {
        rollbackLastVersionSwitchImpl()
    }

    internal fun clearVersionSwitchCheckpoint() {
        lastVersionSwitchCheckpoint = null
        _canRollbackVersionSwitch.value = false
    }

    fun deleteTimelineVersion(versionId: Long) {
        viewModelScope.launch { repository.deleteTimelineVersion(versionId) }
    }

    fun generateAudienceVersion(preset: AudiencePreset) {
        generateAudienceVersionImpl(preset)
    }

    // ------------------------------------------------------------------
    // 口述立场驱动的多版本自动衍生（种草 / 吐槽 / 日记）
    // 端侧离线规则：抽取口述 / 字幕 / 事实核对中的评价词 → 推断真实立场 → 规划 3 个版本并保存为 TimelineVersion；
    // 复用现有版本切换、A/B 对比、撤销与回滚；可选云端优化仅改写角度与依据文案并标注来源，可一键回退端侧版。
    // ------------------------------------------------------------------

    internal fun snapshotClipsForVersion(clips: List<ClipEntity>): List<ClipEditSnapshot> =
        clips.sortedWith(compareBy({ it.timelineOrder }, { it.id })).map { VersionCompareLogic.clipToSnapshot(it) }

    internal fun recordVersionCheckpoint(snapshots: List<ClipEditSnapshot>, project: ProjectEntity) {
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

    internal fun pushUndoSnapshots(
        snapshots: List<ClipEditSnapshot>,
        label: String = "剪辑调整",
        afterSnapshots: List<ClipEditSnapshot>? = null,
        extras: TimelineStepExtras? = null
    ) {
        val after = afterSnapshots ?: snapshotClipsForVersion(activeClips.value)
        val entry = timelineHistory.record(label = label, before = snapshots, after = after)
        if (extras != null && !extras.isEmpty()) historyStepExtras[entry.id] = extras
        syncHistoryState()
    }

    /**
     * 一键自动衍生 3 个叙事版本草稿（种草攻略 / 真实吐槽 / 治愈日记，版本名与编排按数据调整）：
     * - 首次衍生时若还没有任何版本，先保存「原主时间线」；
     * - 每个版本写入其片段编排 + 叙事风格 / 配乐 / 调色 / 目标时长，并保存为带依据摘要的 TimelineVersion；
     * - 推荐版本最后保存并成为当前时间线，可随时切换、A/B 对比、重新生成或一键回滚 / 撤销。
     */
    fun deriveStanceVersions() {
        deriveStanceVersionsImpl()
    }

    /**
     * 重新生成立场衍生版本（按最新口述 / 字幕 / 事实重算，同名角色草稿被覆盖，不产生重复版本）：
     * - [role] 为 null：重新生成全部 3 个版本，推荐版本最后保存并成为当前时间线；
     * - 指定 [role]：只重新生成并应用该角色版本（如只换「真实吐槽版」的开场钩子与节奏）。
     */
    fun regenerateStanceVersions(role: StanceVersionRole? = null) {
        regenerateStanceVersionsImpl(role)
    }

    /**
     * 可选云端优化（需配置 Key 并主动触发）：只上传项目标题、版本名与端侧规则依据摘要（纯文本，不含画面 / 原片 / 路径），
     * 仅改写该版本的角度标题与依据说明；成功则来源标注为「云端优化（模型）」并保留端侧基线，失败保持端侧文案并如实提示。
     */
    fun optimizeVersionBasisWithCloud(version: TimelineVersionEntity) {
        optimizeVersionBasisWithCloudImpl(version)
    }

    /** 云端优化回退：把依据文案恢复为端侧规则基线（版本名称、快照与来源标注一并恢复为离线口径）。 */
    fun rollbackVersionBasisToLocal(version: TimelineVersionEntity) {
        rollbackVersionBasisToLocalImpl(version)
    }

    fun createCreativeFreezeFrameClip(
        sourceClip: ClipEntity,
        timeMs: Long,
        style: CreativeFrameStyle,
        caption: String = ""
    ) {
        createCreativeFreezeFrameClipImpl(sourceClip, timeMs, style, caption)
    }

    fun createVideoDiaryFromCluster(cluster: MemoryCluster) {
        createVideoDiaryFromClusterImpl(cluster)
    }

    /**
     * 时间胶囊 · 从预览/编辑后的草稿创建回忆工程：
     * - [TimeCapsuleLaunchAction.SAVE_DRAFT]：只保存到项目页并提示；
     * - [TimeCapsuleLaunchAction.OPEN_EDITOR]：保存后直接进入剪辑台继续精修；
     * - [TimeCapsuleLaunchAction.EXPORT_NOW]：保存后立即复用既有 [startTimelineExport]（Media3 离线导出）导出成片。
     */
    fun createTimeCapsuleDraftProject(edit: TimeCapsuleDraftEdit, action: TimeCapsuleLaunchAction) {
        createTimeCapsuleDraftProjectImpl(edit, action)
    }

    fun saveCoverToGallery(bitmap: Bitmap) {
        saveCoverToGalleryImpl(bitmap)
    }

    fun loadWordTranscript(clip: ClipEntity) {
        loadWordTranscriptImpl(clip)
    }

    fun dismissWordTranscript() {
        _activeTranscript.value = null
    }

    fun applyWordTranscriptEdit(clip: ClipEntity, updatedTokens: List<WordToken>) {
        applyWordTranscriptEditImpl(clip, updatedTokens)
    }

    fun exportSubtitleFile(format: String) {
        exportSubtitleFileImpl(format)
    }

    fun exportTelemetryCsv() {
        exportTelemetryCsvImpl()
    }

    fun clearTelemetryRecords() {
        clearTelemetryRecordsImpl()
    }

    fun runDeviceBenchmark() {
        runDeviceBenchmarkImpl()
    }

    fun exportBenchmarkMarkdown() {
        exportBenchmarkMarkdownImpl()
    }

    // ------------------------------------------------------------------
    // 隐私与数据管理：本机数据盘点、局部清除与全部清除
    // ------------------------------------------------------------------

    internal val _privacyDataMessage = MutableStateFlow<String?>(null)
    val privacyDataMessage: StateFlow<String?> = _privacyDataMessage.asStateFlow()

    /** 每次清除后自增，驱动面板重新扫描本机存储。 */
    internal val _privacyDataRevision = MutableStateFlow(0)
    val privacyDataRevision: StateFlow<Int> = _privacyDataRevision.asStateFlow()

    internal val _isWipingData = MutableStateFlow(false)
    val isWipingData: StateFlow<Boolean> = _isWipingData.asStateFlow()

    internal val _storageHealthReport = MutableStateFlow<StorageHealthReport?>(null)
    val storageHealthReport: StateFlow<StorageHealthReport?> = _storageHealthReport.asStateFlow()

    internal val _recycledClips = MutableStateFlow<List<RecycledClipItem>>(emptyList())
    val recycledClips: StateFlow<List<RecycledClipItem>> = _recycledClips.asStateFlow()

    internal val _isCleaningStorage = MutableStateFlow(false)
    val isCleaningStorage: StateFlow<Boolean> = _isCleaningStorage.asStateFlow()

    fun refreshStorageHealthAndTrash() {
        refreshStorageHealthAndTrashImpl()
    }

    fun cleanOrphanFiles() {
        cleanOrphanFilesImpl()
    }

    fun restoreRecycledClip(item: RecycledClipItem) {
        restoreRecycledClipImpl(item)
    }

    fun deleteRecycledClipPermanently(item: RecycledClipItem) {
        deleteRecycledClipPermanentlyImpl(item)
    }

    fun emptyRecycleBin() {
        emptyRecycleBinImpl()
    }

    suspend fun scanLocalData(): List<LocalDataCategory> =
        LocalDataInventory.scan(getApplication(), hasApiKey = _vlmConfig.value.hasValidKey)

    fun dismissPrivacyDataMessage() {
        _privacyDataMessage.value = null
    }

    fun clearFeedbackCalibration() {
        clearFeedbackCalibrationImpl()
    }

    // ------------------------------------------------------------------
    // 个人创作风格档案（Style DNA，纯本机统计，非 AI 模型，不上传）
    // ------------------------------------------------------------------


    fun updateStyleDnaOverrides(overrides: StyleDnaOverrides) {
        updateStyleDnaOverridesImpl(overrides)
    }

    fun clearStyleDna() {
        clearStyleDnaImpl()
    }

    fun applyStyleDnaToActiveProject() {
        applyStyleDnaToActiveProjectImpl()
    }

    fun revertStyleDnaForActiveProject() {
        revertStyleDnaForActiveProjectImpl()
    }

    // ------------------------------------------------------------------
    // 实景 × 手账定格 / 动态路线过场（纯端侧 Canvas + Media3，非生成式模型）
    // ------------------------------------------------------------------

    fun buildTraveloguePlan(
        theme: TravelogueTheme,
        showRouteLine: Boolean,
        includeQuoteStamp: Boolean
    ) : TraveloguePlan =
        buildTraveloguePlanImpl(theme, showRouteLine, includeQuoteStamp)

    fun dismissTravelogueMessage() {
        _travelogueMessage.value = null
    }

    fun generateAndInsertTravelogue(plan: TraveloguePlan) {
        generateAndInsertTravelogueImpl(plan)
    }

    fun removeTravelogueInterstitials() {
        removeTravelogueInterstitialsImpl()
    }

    // ------------------------------------------------------------------
    // 一旅多剪 · 同行多视角共创（纯端侧规则编排，零 Room 迁移）
    // ------------------------------------------------------------------

    fun dismissPerspectiveMessage() {
        _perspectiveMessage.value = null
    }

    fun updateClipContributorTag(clipId: Long, tag: String) {
        updateClipContributorTagImpl(clipId, tag)
    }

    fun assignAlternatingCompanionTags() {
        assignAlternatingCompanionTagsImpl()
    }

    fun derivePerspectiveVersions() {
        derivePerspectiveVersionsImpl()
    }

    fun clearConsentAuditLog() {
        clearConsentAuditLogImpl()
    }

    fun clearApiKey() {
        clearApiKeyImpl()
    }

    fun isApiKeyEncrypted(): Boolean = repository.isApiKeyEncrypted()

    /**
     * 全部本地数据清除：Room 全表 + 全部 SharedPreferences + 应用私有 / 外部私有 / 缓存目录，
     * 随后重置内存状态（当前项目、配置、反馈、聊天、导出状态等）。
     */
    fun wipeAllLocalData() {
        wipeAllLocalDataImpl()
    }

    /** 单独清除本机成片导出回执索引（不影响已导出的成片与系统相册）。 */
    fun clearExportReceipts() {
        clearExportReceiptsImpl()
    }

    // ------------------------------------------------------------------
    // 体验反馈与评测面板（仅存本机、需同意、匿名导出）
    // ------------------------------------------------------------------

    internal val app: Application get() = getApplication()

    private fun feedbackConsented(): Boolean =
        PrivacyConsentStore.hasConsented(app, PrivacyAccessType.FEEDBACK_PANEL)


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
    internal fun recordExportOutcome(success: Boolean, startedAtMs: Long) {
        if (!feedbackConsented()) return
        mutateFeedbackPanel { it.recordExportOutcome(success, System.currentTimeMillis() - startedAtMs) }
    }

    fun submitTrialFeedback(input: TrialFeedbackInput) {
        submitTrialFeedbackImpl(input)
    }

    fun deleteFeedback(id: Long) {
        deleteFeedbackImpl(id)
    }

    /** 新建（id == 0）或更新一条对照评测记录。 */
    fun saveComparison(record: ComparisonRecord) {
        saveComparisonImpl(record)
    }

    fun deleteComparison(id: Long) {
        deleteComparisonImpl(id)
    }

    /** 导出匿名 CSV（反馈 + 对照）与 Markdown 汇总报告到应用外部私有目录。 */
    fun exportFeedbackPanel() {
        exportFeedbackPanelImpl()
    }

    fun clearFeedbackPanel() {
        clearFeedbackPanelImpl()
    }

    fun dismissFeedbackPanelMessage() {
        _feedbackPanelMessage.value = null
    }

    // ------------------------------------------------------------------
    // 真人试用匿名记录（任务卡 10）：需明确同意、仅存本机、可查看可删除；拒绝不影响创作
    // ------------------------------------------------------------------

    fun setTrialRecordingConsent(allowed: Boolean) {
        setTrialRecordingConsentImpl(allowed)
    }

    fun setTrialMediaSharingConsent(allowed: Boolean) {
        setTrialMediaSharingConsentImpl(allowed)
    }

    fun addTrialBenchmarkRecord(record: TrialBenchmarkRecord) {
        addTrialBenchmarkRecordImpl(record)
    }

    fun deleteTrialBenchmarkRecord(id: Long) {
        deleteTrialBenchmarkRecordImpl(id)
    }

    fun clearTrialBenchmarkRecords() {
        clearTrialBenchmarkRecordsImpl()
    }

    fun exportTrialBenchmark() {
        exportTrialBenchmarkImpl()
    }

    fun dismissTrialBenchmarkMessage() {
        _trialBenchmarkMessage.value = null
    }

    /** 将 AI 决策说明导出为纯文本 + Markdown（应用外部私有目录 Documents/CueLens/transparency/）。 */
    fun exportAiTransparency(report: AiTransparencyReport) {
        exportAiTransparencyImpl(report)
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

    /** 将「发布前合规总检」报告导出为纯文本 + Markdown（Documents/CueLens/prepublish/）。 */
    fun exportPrePublishCheck(report: PrePublishCheckReport) {
        viewModelScope.launch(Dispatchers.IO) {
            val result = runCatching { PrePublishCheckFileExporter.exportAll(app, report) }
            result.onSuccess { files ->
                _prePublishCheckExportFiles.value = files.allPaths
                _prePublishCheckMessage.value = "已导出发布前体检报告（TXT + Markdown），可分享留档"
            }.onFailure { e ->
                _prePublishCheckMessage.value = "导出失败：${e.message ?: "未知错误"}"
            }
        }
    }

    fun dismissPrePublishCheckMessage() {
        _prePublishCheckMessage.value = null
    }

    /** 打开新的发布前体检会话前清空上一次的导出文件与提示。 */
    fun resetPrePublishCheckOutputs() {
        _prePublishCheckExportFiles.value = emptyList()
        _prePublishCheckMessage.value = null
    }

    /** 将创作回执导出为 JSON + 易读 TXT + Markdown + 可打印 HTML（Documents/CueLens/receipts/）。 */
    fun exportCreationReceipt(receipt: CreationReceipt) {
        exportCreationReceiptImpl(receipt)
    }

    /** 将回执编号贴纸写入系统相册 Pictures/CueLens（复用 GalleryMediaPublisher；写入后回收位图）。 */
    fun saveCreationReceiptSticker(bitmap: Bitmap, fileNamePrefix: String) {
        saveCreationReceiptStickerImpl(bitmap, fileNamePrefix)
    }

    /**
     * 导出前生成「成片 → 回执编号 + MP4 metadata 键值」：
     * 回执编号 + AI 辅助声明写入导出 MP4 的 mdta 元数据；导出成功后由调用方按成片路径记入 ExportReceiptStore，
     * 之后从导出页生成的创作回执会沿用同一编号并展示实际写入的键值。
     */

    fun startLanReceiver() {
        startLanReceiverImpl()
    }

    fun startLanDiscovery() {
        startLanDiscoveryImpl()
    }

    fun stopLanRelay() {
        stopLanRelayImpl()
    }

    fun pushActiveProjectToPeer(host: String, port: Int) {
        pushActiveProjectToPeerImpl(host, port)
    }

    fun createFileShareIntent(filePath: String, mimeType: String) : Intent? =
        createFileShareIntentImpl(filePath, mimeType)

    fun dismissCutDiff() {
        _lastCutDiff.value = null
    }

    fun undoLastDirectorCut() {
        val projectId = _activeProjectId.value ?: return
        val entry = timelineHistory.undo() ?: return
        syncHistoryState()
        val (applied, reverted) = historyExtrasForCurrentCursor()
        viewModelScope.launch {
            val outcome = repository.restoreTimelineHistoryState(projectId, entry.before, applied, reverted)
            if (outcome is QuoteHistoryRestoreOutcome.Failed) {
                // 落库失败：游标退回，保持可再次撤销，时间线未被改动。
                timelineHistory.redo()
                syncHistoryState()
                _planSummaryNote.value = "撤销失败：${outcome.reason}"
                return@launch
            }
            _lastCutDiff.value = null
            bumpShotGoals()
            bumpPictureReplacements()
            _planSummaryNote.value = "已撤销「${entry.label}」，恢复上一步时间线"
        }
    }

    fun redoLastDirectorCut() {
        val projectId = _activeProjectId.value ?: return
        val entry = timelineHistory.redo() ?: return
        syncHistoryState()
        val (applied, reverted) = historyExtrasForCurrentCursor()
        viewModelScope.launch {
            val outcome = repository.restoreTimelineHistoryState(projectId, entry.after, applied, reverted)
            if (outcome is QuoteHistoryRestoreOutcome.Failed) {
                timelineHistory.undo()
                syncHistoryState()
                _planSummaryNote.value = "重做失败：${outcome.reason}"
                return@launch
            }
            bumpShotGoals()
            bumpPictureReplacements()
            _planSummaryNote.value = "已重做「${entry.label}」"
        }
    }

    fun jumpToHistoryIndex(targetIndex: Int) {
        val projectId = _activeProjectId.value ?: return
        val snapshots = timelineHistory.jumpTo(targetIndex) ?: return
        syncHistoryState()
        val (applied, reverted) = historyExtrasForCurrentCursor()
        viewModelScope.launch {
            val outcome = repository.restoreTimelineHistoryState(projectId, snapshots, applied, reverted)
            if (outcome is QuoteHistoryRestoreOutcome.Failed) {
                _planSummaryNote.value = "历史跳转失败：${outcome.reason}"
                return@launch
            }
            bumpShotGoals()
            bumpPictureReplacements()
            _planSummaryNote.value = if (targetIndex < 0) "已回到本轮最初状态" else "已跳转到历史步骤 #${targetIndex + 1}"
        }
    }

    fun updateLiveMetrics(metrics: FrameMetrics) {
        _liveMetrics.value = metrics
    }

    /**
     * 任务卡 01：按录制开始时生成的票据保存素材。
     * - 目标项目 / 分镜 / 补拍任务全部取自 [ticket]，不读取“当前打开的项目”决定归属；
     * - 重复回调（同一票据 / 同一文件）返回 duplicate=true，不重复入库、不重复触发 UI 跳转与后台分析；
     * - 保存失败只提示，不产生半条记录；补拍候选入库后只进素材库并写入待预览待办。
     */
    fun saveRecordedClip(
        ticket: CaptureTicket?,
        filePath: String,
        durationMs: Long,
        voiceNote: String,
        locationHint: String = "",
        bookmarksJson: String = "",
        captureMetrics: FrameMetrics? = null,
        stableEvidence: com.cuelens.app.camera.StableRangeEvidence? = null,
        audioExpected: Boolean = true
    ) {
        val resolvedTicket = ticket ?: beginCaptureSession() ?: return
        val projectId = resolvedTicket.projectId
        val snapshot = captureMetrics ?: _liveMetrics.value
        val task = _guidedReshoot.value?.takeIf {
            it.projectId == projectId &&
                it.candidateId == null &&
                (resolvedTicket.reshootTaskId == null || it.taskId == resolvedTicket.reshootTaskId)
        }
        val ownsReshoot = task != null
        if (ownsReshoot) _isSavingGuidedClip.value = true
        viewModelScope.launch {
            val outcome = try {
                repository.saveCapturedClipFromTicket(
                    ticket = resolvedTicket,
                    filePath = filePath,
                    durationMs = durationMs,
                    metrics = snapshot,
                    voiceNote = voiceNote,
                    locationHint = locationHint,
                    bookmarksJson = bookmarksJson,
                    pendingReshootTask = task,
                    activeProjectIdAtSave = _activeProjectId.value
                )
            } catch (e: CancellationException) {
                if (ownsReshoot) _isSavingGuidedClip.value = false
                throw e
            } catch (e: Exception) {
                if (ownsReshoot) _isSavingGuidedClip.value = false
                _feedbackMessage.value = "素材暂时无法写入工程，请检查剩余空间。"
                return@launch
            }
            when (outcome) {
                is EditCommitOrchestrator.CaptureSaveOutcome.Failed -> {
                    if (ownsReshoot) _isSavingGuidedClip.value = false
                    _feedbackMessage.value = outcome.message
                    return@launch
                }
                is EditCommitOrchestrator.CaptureSaveOutcome.Saved -> {
                    if (ownsReshoot) _isSavingGuidedClip.value = false
                    // 同一票据 / 同一文件的重复回调直接返回，不重复打开预览或再次入队后台分析。
                    if (outcome.duplicate) return@launch
                    // 任务卡 05：录制结束时生成的稳定区间轻量证据只在此写入一次（帧循环不写数据库 / 偏好）。
                    if (stableEvidence != null) {
                        runCatching { repository.saveStableRangeEvidence(filePath, stableEvidence) }
                    }
                    if (_activeProjectId.value == projectId) {
                        _lastCapturedClipId.value = outcome.clipId
                        _selectedPreviewClipId.value = outcome.clipId
                        _lockedSlotId.value = null
                        val current = _guidedReshoot.value
                        if (task != null && current != null && current.taskId == task.taskId && current.candidateId == null) {
                            val updated = task.copy(candidateId = outcome.clipId)
                            _guidedReshoot.value = updated
                            if (task.quote != null) {
                                // P03：补拍返回先核对同一工程 / 素材 / 字幕未被重新生成 / 原区间仍有效 / 脱敏已核实。
                                val decision = evaluateQuoteReturnTask(updated)
                                _quoteReturnDecision.value = decision
                                if (decision != null && !decision.isReady) {
                                    // 不能可靠恢复：保留新拍素材、清理待办，只交只读定位 / 重新选择。
                                    repository.keepReshootAsAsset(updated)
                                    if (_guidedReshoot.value?.taskId == updated.taskId) _guidedReshoot.value = null
                                }
                            }
                            // 任务卡 06：记录「该分镜补拍候选已入库」，仍待用户确认，不消除缺口。
                            repository.noteRemedyCandidate(projectId, task.taskId, outcome.clipId)
                            _remedyRevision.value += 1
                            val quoteLocate = if (task.quote != null) {
                                _quoteReturnDecision.value?.locate
                                    ?: QuoteReshootEngine.locateFor(projectId, activeClips.value, activeSubtitleCues.value, task.quote)
                            } else null
                            if (quoteLocate != null) {
                                // 回到原句（只读定位），等待用户在新旧画面对照中确认。
                                requestStoryArcLocate(quoteLocate.clipId, quoteLocate.globalStartMs)
                            } else {
                                seekToReshootAnchor(activeClips.value, task.nextId ?: task.previousId)
                            }
                        }
                    } else if (ownsReshoot) {
                        // 补拍候选已入库并写入待预览待办，但当前打开的是别的项目：不弹预览，重进原项目可找回。
                        _feedbackMessage.value = "补拍候选已保存到录制时的项目，可在对应项目预览。"
                    } else {
                        // 录制期间切到别的项目：素材仍写在录制开始时的项目，不污染当前项目选中态/时间线。
                        _feedbackMessage.value = "素材已保存到录制开始时的项目，可在对应项目继续编辑。"
                    }
                    // 任务卡 02 · 自动归位：锁定槽位时拍下的可用素材已在仓库层记为目标的已确认关联，
                    // 这里触发统一计划重算，取景 HUD / 下一镜 / 首页 / 收工检查立即读到新的「已确认 / 已入剪」。
                    bumpShotGoals()
                    enrichClipInBackground(projectId, outcome.clipId, filePath, durationMs, voiceNote)
                    // P05 收音质量提示：文件已关闭并入库后在后台读取有限长度 PCM；不阻塞保存与预览，不删片/不增益/不上传。
                    // R14：刻意静音（未开启麦克风 / 定格合成无音轨）的片段按静音意图保留，不当作收音问题提示。
                    if (!audioExpected) deliberateSilentCaptureClipIds.add(outcome.clipId)
                    enqueueCaptureAudioQualityCheck(projectId, outcome.clipId, filePath, durationMs, voiceNote)
                }
            }
        }
    }

    fun importVideosFromGallery(
        uris: List<Uri>,
        navigateToEdit: Boolean = false,
        expectedProjectId: Long? = null
    ) {
        if (uris.isEmpty() || _isImporting.value || _isWipingData.value) return
        if (expectedProjectId != null && (
                _activeProjectId.value != expectedProjectId || _exportStatus.value is ExportStatus.Running
            )
        ) {
            _feedbackMessage.value = "当前项目已变更或正在导出，请重新选择导入素材。"
            return
        }
        val selectedProjectId = _activeProjectId.value
        _isImporting.value = true
        viewModelScope.launch {
            try {
                var targetId = selectedProjectId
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
                if (lastId != null && _activeProjectId.value == targetId) {
                    _lastCapturedClipId.value = lastId
                    _selectedPreviewClipId.value = lastId
                    if (navigateToEdit) {
                        _currentTab.value = CueTab.EDIT
                    }
                }
            } finally {
                _isImporting.value = false
            }
        }
    }

    /**
     * 拍后/导入后台静默管线（P0-1 + P1-3）：
     * 1) 提取 1D 音频波形条供 NLE 音轨可视化；
     * 2) 计算 24 维视觉语义向量与画面标签（支持无声空镜以文搜画）；
     * 3) 若端侧 Sherpa-ONNX 模型已就绪且尚无口述场记，自动后台听写原话填入 voiceNote 与双语时间轴字幕。
     */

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
        exportOtioProjectImpl(includeChapters)
    }

    fun runOneSentenceAgentEdit(
        instruction: String,
        targetClipId: Long? = null,
        playheadSourceMs: Long? = null
    ) {
        runOneSentenceAgentEditImpl(instruction, targetClipId, playheadSourceMs)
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
        onCaptureAudioQualityClipDeleted(clipId)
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
            val activePid = _activeProjectId.value
            if (activePid != null && target?.projectId == activePid) {
                refreshPendingAutoSuggestions(activePid)
            }
            val pendingReview = _guidedReshoot.value
            if (pendingReview != null && pendingReview.candidateId == clipId) {
                _guidedReshoot.value = null
                _feedbackMessage.value = "补拍候选素材已移入回收站，待预览任务已清理。"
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
        runNarrativePlanImpl(editInstruction)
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

    // ------------------------------------------------------------------
    // 跨片段事实一致性账本：裁决持久化于 ProjectEntity.factLedgerJson（按内容稳定键关联），
    // 只写项目级账本字段，不改写任何事实核对行，也不改变原 FactConflictEngine 行为。
    // ------------------------------------------------------------------

    /** 跨片段疑似不一致的用户裁决：指定采信值（ADOPTED）或标为无法判断（UNDETERMINED）。 */
    fun adjudicateCrossFact(issueKey: String, resolution: CrossFactResolution, adoptedValue: String = "") {
        val project = activeProject.value ?: return
        if (resolution == CrossFactResolution.PENDING) return
        viewModelScope.launch {
            val json = FactLedgerEngine.adjudicate(project.factLedgerJson, issueKey, resolution, adoptedValue)
            repository.updateProjectFactLedger(project.id, json)
        }
    }

    /** 撤销某条跨片段裁决（回到「疑似不一致 · 待确认」，重新计入公开/发布导出门禁待核对）。 */
    fun resetCrossFactAdjudication(issueKey: String) {
        val project = activeProject.value ?: return
        viewModelScope.launch {
            val json = FactLedgerEngine.resetAdjudication(project.factLedgerJson, issueKey)
            repository.updateProjectFactLedger(project.id, json)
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
        startBatchExportImpl(selectedRatios, burnSubtitlesAndBadge)
    }

    /** 当前失败画幅「跳过并继续」：标记为已跳过并启动下一个待导出画幅。 */
    fun skipFailedBatchItem() {
        skipFailedBatchItemImpl()
    }

    /** 当前失败画幅「重试本画幅」：进度清零后重新调用导出器，已完成画幅保持不变。 */
    fun retryFailedBatchItem() {
        retryFailedBatchItemImpl()
    }

    /** 批次结束后把跳过 / 失败的画幅重新排队重试（已成功画幅与其文件不动）。 */
    fun retryUnfinishedBatchItems() {
        retryUnfinishedBatchItemsImpl()
    }

    /** 收起批量导出结果（仅非运行 / 非待决策状态可清空）。 */
    fun dismissBatchExport() {
        if (_batchExport.value.isActive) return
        batchRunToken += 1
        batchExportSnapshot = null
        _batchExport.value = BatchExportState()
    }


    fun exportTimelineMp4(burnSubtitlesAndBadge: Boolean = true) {
        exportTimelineMp4Impl(burnSubtitlesAndBadge)
    }

    /** S01：本地成片已存在且通过校验，仅重试写入系统相册（不重新合成、不覆盖成片）。 */
    fun retryGallerySave() {
        retryGallerySaveImpl()
    }

    /**
     * 既有 Media3 离线导出管线的统一入口：单画幅导出（[exportTimelineMp4]）与时间胶囊「直接导出成片」共用，
     * 仅数据来源不同（当前工程 Flow 快照 / 新建回忆工程的即时查询快照）。
     */

    // ------------------------------------------------------------------
    // 一句话发布物料包：自然语言解析 → 方案与变更预览 → 确认后依次产出
    // 成片 / 封面 / 长图 / 文案 + 章节 / 创作回执 → manifest 清单（可选 zip）。
    // 全流程端侧离线（可选云端仅用于文案润色并标注来源 / 回退）；
    // 导出沿用既有隐私同意 / 事实核对门禁；不自动上传到任何平台。
    // ------------------------------------------------------------------

    fun updateReleaseRequestText(text: String) {
        if (_releasePack.value.isRunning) return
        _releasePack.value = _releasePack.value.copy(requestText = text)
    }

    /** 解析一句发布需求并生成方案与变更预览（不改动任何时间线数据）。 */
    fun parseReleaseRequest(text: String) {
        val project = activeProject.value ?: return
        if (_releasePack.value.isRunning) return
        val trimmed = text.trim()
        if (trimmed.isEmpty()) {
            _releasePack.value = _releasePack.value.copy(message = "请先输入一句发布需求，例如「做一版 30 秒竖屏、活泼点、发小红书」")
            return
        }
        val spec = ReleaseRequestParser.parse(trimmed)
        val clips = activeClips.value
        val included = clips.filter { it.includeInEdit }
        val currentMs = included.sumOf { VersionCompareLogic.clipPlayDurationMs(it) }
        val plan = ReleasePackPlanner.plan(
            spec = spec,
            projectTitle = project.title,
            currentStyle = NarrativeStyle.fromNameSafe(project.narrativeStyle),
            currentAspect = ExportAspectRatio.fromNameSafe(project.aspectRatio),
            currentTargetSec = project.targetDurationSec,
            currentDurationMs = currentMs,
            includedClipCount = included.size
        )
        val cfg = _vlmConfig.value
        val report = PrePublishCheckEngine.evaluate(
            PrePublishCheckInput(
                project = project,
                clips = clips,
                facts = activeFactChecks.value,
                cues = activeSubtitleCues.value,
                motions = activeMotionOverlays.value,
                sfx = activeSfxEvents.value,
                aiDisclosureEnabled = cfg.aiDisclosureEnabled,
                sensitiveRedactionEnabled = cfg.sensitiveRedactionEnabled,
                hasValidKey = cfg.hasValidKey,
                platform = when (spec.platform) {
                    ReleasePlatform.GENERAL -> PrePublishPlatform.GENERAL
                    ReleasePlatform.XIAOHONGSHU -> PrePublishPlatform.XIAOHONGSHU
                    ReleasePlatform.BILIBILI -> PrePublishPlatform.BILIBILI
                    ReleasePlatform.DOUYIN -> PrePublishPlatform.DOUYIN
                },
                crossClipConflicts = FactLedgerEngine.pendingIssueDescriptions(
                    FactLedgerEngine.buildFromProject(project, activeFactChecks.value, clips)
                ),
                pictureReplacements = currentResolvedPictureReplacements()
            )
        )
        _releasePack.value = _releasePack.value.copy(
            phase = ReleasePhase.PREVIEW,
            requestText = trimmed,
            spec = spec,
            plan = plan,
            steps = emptyList(),
            activeKind = null,
            prePublishHeadline = report.headline,
            prePublishOverall = report.overall,
            useCloudCopy = _releasePack.value.useCloudCopy && cfg.hasValidKey,
            message = null
        )
    }

    fun setReleaseMakeZip(enabled: Boolean) {
        if (_releasePack.value.isRunning) return
        _releasePack.value = _releasePack.value.copy(makeZip = enabled)
    }

    fun setReleaseUseCloudCopy(enabled: Boolean) {
        if (_releasePack.value.isRunning) return
        if (enabled && !_vlmConfig.value.hasValidKey) {
            _releasePack.value = _releasePack.value.copy(message = "未配置云端 Key：文案保持端侧离线生成，不上传任何数据")
            return
        }
        _releasePack.value = _releasePack.value.copy(useCloudCopy = enabled, message = null)
    }

    /**
     * 用户确认方案后执行（UI 已先走与导出一致的隐私同意 / 事实核对门禁）：
     * 1) 记录回滚检查点并在无版本时保存「原主时间线」；
     * 2) 应用风格 / 时长 / 画幅，强制离线运行既有端侧剪辑代理；
     * 3) 把编排结果保存为版本草稿，再依次产出发布包各产物。
     */
    fun confirmReleasePack() {
        val st = _releasePack.value
        val plan = st.plan ?: return
        val spec = plan.spec
        val project = activeProject.value ?: return
        if (st.isRunning) return
        if (activeClips.value.none { it.includeInEdit }) {
            _releasePack.value = st.copy(message = "当前时间线没有启用的片段，请先保留至少一段素材")
            return
        }
        if (_exportStatus.value is ExportStatus.Running || _batchExport.value.isActive) {
            _releasePack.value = st.copy(message = "正在导出成片，请等待当前导出结束后再确认发布包")
            return
        }
        if (!PrivacyConsentStore.hasConsented(getApplication(), PrivacyAccessType.GALLERY_EXPORT)) {
            _releasePack.value = st.copy(message = "请先在导出入口同意「写入系统相册」隐私授权（发布包成片沿用同一门禁）")
            return
        }
        releaseRunToken += 1
        val token = releaseRunToken
        releaseExportedVideoPath = null
        _releasePack.value = st.copy(isPreparing = true, message = null)
        releaseJob = viewModelScope.launch {
            try {
                val before = snapshotClipsForVersion(activeClips.value)
                recordVersionCheckpoint(before, project)
                if (repository.getTimelineVersions(project.id).isEmpty()) {
                    repository.saveTimelineVersion(project.id, "原主时间线", AudiencePreset.PUBLIC_GUIDE)
                }
                repository.updateProjectStyle(project.id, spec.style)
                repository.updateProjectTargetDuration(project.id, spec.targetDurationSec)
                repository.updateProjectAspectRatio(project.id, spec.aspect)
                val refreshed = repository.getProject(project.id) ?: project
                val report = VideoEditAgent.runOneSentenceEdit(
                    context = getApplication(),
                    repository = repository,
                    project = refreshed,
                    clips = activeClips.value,
                    userInstruction = plan.editInstruction,
                    // 发布包编排强制端侧离线：即使配置了云端 Key 也不上传（云端仅可选用于文案润色）
                    config = _vlmConfig.value.copy(apiKey = "", baseUrl = "")
                )
                repository.saveTimelineVersion(
                    project.id,
                    plan.draftVersionName,
                    AudiencePreset.PUBLIC_GUIDE,
                    basisSummary = report.summaryNote
                )
                pushUndoSnapshots(before, "一句话发布包编排")
                _previewRevision.value = _previewRevision.value + 1
                if (token != releaseRunToken) return@launch
                val dir = withContext(Dispatchers.IO) {
                    ReleasePackFiles.createPackDir(getApplication(), project.title, System.currentTimeMillis())
                }
                _releasePack.value = ReleasePackLogic.start(
                    plan = plan,
                    folderPath = dir.absolutePath,
                    makeZip = st.makeZip,
                    useCloudCopy = st.useCloudCopy,
                    previous = _releasePack.value
                )
                runReleaseSteps(token)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (token == releaseRunToken) {
                    _releasePack.value = _releasePack.value.copy(
                        isPreparing = false,
                        phase = ReleasePhase.PAUSED,
                        message = "发布包编排失败：${e.message ?: "未知错误"}（原时间线已保存为版本草稿，可回滚）"
                    )
                }
            }
        }
    }

    /** 单步重试失败 / 已跳过的产物（已完成项与其文件保持不变）。 */
    fun retryReleaseStep(kind: ReleaseStepKind) {
        val next = ReleasePackLogic.retry(_releasePack.value, kind) ?: return
        releaseRunToken += 1
        val token = releaseRunToken
        _releasePack.value = next
        releaseJob = viewModelScope.launch { runReleaseSteps(token) }
    }

    /** 跳过当前失败步骤并继续后续待产出项。 */
    fun skipReleaseStep(kind: ReleaseStepKind) {
        val next = ReleasePackLogic.skip(_releasePack.value, kind) ?: return
        releaseRunToken += 1
        val token = releaseRunToken
        _releasePack.value = next
        releaseJob = viewModelScope.launch { runReleaseSteps(token) }
    }

    fun dismissReleasePackMessage() {
        _releasePack.value = _releasePack.value.copy(message = null)
    }

    /** 回到输入阶段重新发起（已生成的产物文件保留在磁盘，不删除）。 */
    fun resetReleasePack() {
        if (_releasePack.value.isRunning) return
        releaseRunToken += 1
        releaseJob?.cancel()
        val old = _releasePack.value
        _releasePack.value = ReleasePackState(requestText = old.requestText, makeZip = old.makeZip)
    }

    private suspend fun runReleaseSteps(token: Int) {
        while (token == releaseRunToken) {
            val st = _releasePack.value
            val kind = st.activeKind ?: break
            val item = st.steps.firstOrNull { it.kind == kind } ?: break
            if (item.status != ReleaseStepStatus.RUNNING) break
            val outcome = withContext(Dispatchers.IO) { runCatching { executeReleaseStep(kind) } }
            if (token != releaseRunToken) return
            outcome.onSuccess { (path, detail) ->
                _releasePack.value = ReleasePackLogic.onSuccess(_releasePack.value, kind, path, detail)
            }.onFailure { e ->
                if (e is CancellationException) throw e
                _releasePack.value = ReleasePackLogic.onError(_releasePack.value, kind, e.message ?: "生成失败")
                return
            }
        }
    }

    /** 执行单个产物步骤，返回（产物路径, 说明）；失败抛异常由状态机记为 FAILED。 */
    private suspend fun executeReleaseStep(kind: ReleaseStepKind): Pair<String, String> {
        val st = _releasePack.value
        val spec = st.spec ?: throw IllegalStateException("缺少需求解析结果")
        val plan = st.plan ?: throw IllegalStateException("缺少执行计划")
        val project = activeProject.value ?: throw IllegalStateException("当前未选中项目")
        val app = getApplication<Application>()
        val dir = File(st.folderPath)
        val clips = repository.getClipsForProject(project.id)
        val included = clips.filter { it.includeInEdit }.sortedBy { it.timelineOrder }
        if (included.isEmpty()) throw IllegalStateException("当前时间线没有启用的片段")
        val facts = repository.getFactChecks(project.id)
        val cues = repository.getSubtitleCues(project.id)
        val motions = repository.getMotionOverlays(project.id)
        val sfx = repository.getSfxEvents(project.id)
        val cfg = _vlmConfig.value
        val aspectTag = BatchExportLogic.aspectFileTag(spec.aspect)

        return when (kind) {
            ReleaseStepKind.VIDEO -> {
                _exportStatus.value = ExportStatus.Idle
                startTimelineExport(project, clips, motions, sfx, cues, burnSubtitlesAndBadge = true)
                val progressJob = viewModelScope.launch {
                    _exportStatus.collect { s ->
                        if (s is ExportStatus.Running) {
                            _releasePack.value = ReleasePackLogic.updateProgress(_releasePack.value, ReleaseStepKind.VIDEO, s.progressPercent)
                        }
                    }
                }
                val status = try {
                    withTimeoutOrNull(15 * 60_000L) {
                        _exportStatus.first { it is ExportStatus.Success || it is ExportStatus.Failed }
                    }
                } finally {
                    progressJob.cancel()
                }
                when (status) {
                    is ExportStatus.Success -> {
                        releaseExportedVideoPath = status.outputPath
                        val dst = File(dir, ReleasePackLogic.videoFileName(aspectTag))
                        if (!ReleasePackFiles.copyFile(File(status.outputPath), dst)) {
                            throw IllegalStateException("成片复制到发布包文件夹失败")
                        }
                        dst.absolutePath to "Media3 导出 · ${spec.aspect.displayName} · 原文件 ${File(status.outputPath).name}"
                    }
                    is ExportStatus.Failed -> throw IllegalStateException(status.message)
                    else -> throw IllegalStateException("成片导出超时或已取消")
                }
            }

            ReleaseStepKind.COVER -> {
                val out = File(dir, ReleasePackLogic.coverFileName(aspectTag))
                val ok = ReleasePackFiles.saveCover(
                    context = app,
                    clips = included,
                    title = project.title,
                    subtitle = spec.tone.coverSubtitle,
                    aspect = spec.aspect,
                    outFile = out
                )
                if (!ok) throw IllegalStateException("封面生成失败（无可用候选帧或渲染失败）")
                out.absolutePath to "CoverStudio 排版 · ${spec.aspect.displayName} · 语气「${spec.tone.displayName}」"
            }

            ReleaseStepKind.REVIEW -> {
                val rights = RightsReceiptBuilder.buildReceipt(
                    project = project,
                    clips = clips,
                    facts = facts,
                    motions = motions,
                    sfx = sfx,
                    cues = cues,
                    aiDisclosureEnabled = cfg.aiDisclosureEnabled
                )
                val input = ShareReviewInput(
                    projectTitle = project.title,
                    isDemoData = project.isDemoData,
                    projectCreatedAtMs = project.createdAt,
                    clips = clips,
                    facts = facts,
                    chapters = activeChapters.value.chapters,
                    subtitleCues = cues,
                    receipt = rights,
                    aiDisclosureEnabled = cfg.aiDisclosureEnabled,
                    hasValidKey = cfg.hasValidKey
                )
                val layout = ShareReviewLogic.buildPlan(input, ReviewTemplate.MAGAZINE)
                val coverPath = st.steps.firstOrNull {
                    it.kind == ReleaseStepKind.COVER && it.status == ReleaseStepStatus.SUCCESS
                }?.outputPath
                val out = File(dir, ReleasePackLogic.REVIEW_FILE_NAME)
                if (!ReleasePackFiles.saveReview(layout, coverPath, out)) {
                    throw IllegalStateException("分享回顾长图渲染失败")
                }
                out.absolutePath to "模板「${layout.template.displayName}」· 1080×1920 · 仅真实口述 / 字幕与已核对事实"
            }

            ReleaseStepKind.COPY -> {
                var chapters = activeChapters.value.chapters
                var engineLabel = activeChapters.value.engineLabel
                if (chapters.isEmpty()) {
                    val inputs = chapterInputsFrom(included, activeSlots.value, cues, facts)
                    if (inputs.isNotEmpty()) {
                        val chapterPlan = ChapterPlannerEngine.plan(inputs, spec.style, project.isDemoData)
                        persistChapters(chapterPlan.chapters, chapterPlan.engineLabel, chapterPlan.isCloudRefined)
                        chapters = chapterPlan.chapters
                        engineLabel = chapterPlan.engineLabel
                    }
                }
                val verified = facts.filter { it.verified }
                val snippets = included
                    .mapNotNull { it.subtitleDraft.ifBlank { it.voiceNote }.trim().takeIf(String::isNotEmpty) }
                    .take(5)
                val offlineConfig = cfg.copy(apiKey = "", baseUrl = "")
                val copyPlatform = spec.platform.copyPlatform
                val offlinePack = if (copyPlatform != null) {
                    PublishPackGenerator.generateCopyPack(project, clips, facts, copyPlatform, offlineConfig, chapters)
                } else {
                    PublishPackGenerator.withChapters(
                        ReleasePackLogic.composeGeneralCopy(
                            projectTitle = project.title,
                            userIntent = project.userIntent,
                            speechSnippets = snippets,
                            verifiedFactLines = verified.map { "${it.label}: ${it.valueText}" },
                            tone = spec.tone
                        ),
                        chapters
                    )
                }
                var pack = offlinePack
                var sourceLabel = "端侧离线规则（无上传）"
                if (st.useCloudCopy && cfg.hasValidKey && copyPlatform != null) {
                    val cloudPack = PublishPackGenerator.generateCopyPack(project, clips, facts, copyPlatform, cfg, chapters)
                    if (cloudPack != offlinePack) {
                        pack = cloudPack
                        sourceLabel = "云端润色（${cfg.model} · 仅上传文本，失败自动回退端侧）"
                    } else {
                        sourceLabel = "云端不可用或返回相同内容，已回退端侧离线"
                    }
                } else if (st.useCloudCopy && copyPlatform == null) {
                    sourceLabel = "端侧离线规则（通用平台不使用云端模板）"
                }
                if (copyPlatform != null && spec.tone.openingLine.isNotEmpty()) {
                    pack = pack.copy(body = spec.tone.openingLine + "\n\n" + pack.body)
                }
                val copyFile = File(dir, ReleasePackLogic.COPY_FILE_NAME)
                copyFile.writeText(ReleasePackLogic.formatCopyFile(pack, spec.platform.displayName, spec.tone, sourceLabel))
                val chaptersFile = File(dir, ReleasePackLogic.CHAPTERS_FILE_NAME)
                chaptersFile.writeText(ChapterCodec.buildTimestampText(project.title, chapters, engineLabel, project.isDemoData))
                _releasePack.value = _releasePack.value.copy(copySourceLabel = sourceLabel, copyPack = pack)
                copyFile.absolutePath to "${spec.platform.displayName} · ${chapters.size} 章 · $sourceLabel"
            }

            ReleaseStepKind.RECEIPT -> {
                val exportedPath = releaseExportedVideoPath
                val linked = exportedPath?.let { ExportReceiptStore.find(app, it) }
                val request = CreationReceiptRequest(
                    project = project,
                    clips = clips,
                    facts = facts,
                    motions = motions,
                    sfx = sfx,
                    cues = cues,
                    telemetry = repository.getTelemetryRecords(),
                    hasValidKey = cfg.hasValidKey,
                    cloudModel = cfg.model,
                    aiDisclosureEnabled = cfg.aiDisclosureEnabled,
                    chapters = activeChapters.value.chapters,
                    chapterEngineLabel = activeChapters.value.engineLabel,
                    chapterIsCloudRefined = activeChapters.value.isCloudRefined,
                    tool = releaseReceiptToolVersion(),
                    exportedVideoPath = exportedPath,
                    linkedExport = linked,
                    voiceEnhanceDspEnabled = cfg.voiceEnhanceDspEnabled
                )
                // 与回执弹窗同一签名链路：Keystore ECDSA P-256 签名，不可用时如实降级为未签名
                val receipt = CreationReceiptBuilder.assemble(request, signer = ReceiptKeystoreSigner.signer())
                val files = ReleasePackFiles.writeReceiptFiles(receipt, dir)
                files.first().absolutePath to "回执 ${receipt.receiptNo} · JSON / TXT / MD / 可打印 HTML"
            }

            ReleaseStepKind.BUNDLE -> {
                val manifestFile = File(dir, ReleasePackLogic.MANIFEST_FILE_NAME)
                val stepsForManifest = st.steps.map { step ->
                    if (step.kind == ReleaseStepKind.BUNDLE) {
                        step.copy(status = ReleaseStepStatus.SUCCESS, outputPath = manifestFile.absolutePath)
                    } else {
                        step
                    }
                }
                val manifest = ReleasePackLogic.Manifest(
                    projectTitle = project.title,
                    createdAtMs = System.currentTimeMillis(),
                    requestText = spec.rawText,
                    platformLabel = spec.platform.displayName,
                    toneLabel = spec.tone.displayName,
                    styleLabel = spec.style.displayName,
                    aspectLabel = spec.aspect.displayName,
                    targetDurationSec = spec.targetDurationSec,
                    copySourceLabel = st.copySourceLabel,
                    draftVersionName = plan.draftVersionName,
                    items = ReleasePackLogic.manifestItemsFromSteps(stepsForManifest) { path ->
                        val digest = CreationReceiptBuilder.digestFile(path)
                        digest.sha256 to digest.sizeBytes
                    }
                )
                manifestFile.writeText(ReleasePackLogic.encodeManifest(manifest))
                var zipPath = ""
                if (st.makeZip) {
                    val zipFile = File(dir.parentFile, ReleasePackLogic.zipFileName(dir.name))
                    if (ReleasePackFiles.zipPackDir(dir, zipFile)) zipPath = zipFile.absolutePath
                }
                _releasePack.value = _releasePack.value.copy(manifestPath = manifestFile.absolutePath, zipPath = zipPath)
                manifestFile.absolutePath to if (zipPath.isNotEmpty()) "manifest.json + 同名 zip" else "manifest.json（未勾选 zip 或打包失败）"
            }
        }
    }

    private fun releaseReceiptToolVersion(): ReceiptToolVersion {
        val app = getApplication<Application>()
        val pkg = runCatching { app.packageManager.getPackageInfo(app.packageName, 0) }.getOrNull()
        return ReceiptToolVersion(
            versionName = pkg?.versionName ?: "unknown",
            versionCode = pkg?.let { PackageInfoCompat.getLongVersionCode(it).toInt() } ?: 0
        )
    }

    fun createMediaIntent(filePath: String, shareMode: Boolean) : Intent? =
        createMediaIntentImpl(filePath, shareMode)

    override fun onCleared() {
        super.onCleared()
        cancelCaptureAudioQualityOnCleared()
        voiceCueManager.release()
        lanRelayController.release()
    }

    // ------------------------------------------------------------------
    // Wave 2 日常高频刚需：
    // 4) 连拍聚类与「最佳一条」瘦身
    // 5) 故事稿重排 (J/L-Cut) + 四幕自适应程序配乐 (WAV)
    // 6) `.cuelens.zip` 便携工程包导入导出
    // ------------------------------------------------------------------

    internal val _bestTakeCustomPicks = MutableStateFlow<Map<Int, Long>>(emptyMap())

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

    internal val _bundleMessage = MutableStateFlow<String?>(null)
    val bundleMessage: StateFlow<String?> = _bundleMessage.asStateFlow()

    internal val _lastBundlePath = MutableStateFlow<String?>(null)
    val lastBundlePath: StateFlow<String?> = _lastBundlePath.asStateFlow()

    internal val _storyDocMessage = MutableStateFlow<String?>(null)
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
        applyBestTakeSlimmingImpl()
    }

    fun applyStoryDocPlan(plan: StoryDocPlan) {
        applyStoryDocPlanImpl(plan)
    }

    fun generateAdaptiveBgmForProject(mood: AdaptiveBgmMood, durationMs: Long) {
        generateAdaptiveBgmForProjectImpl(mood, durationMs)
    }

    // ------------------------------------------------------------------
    // Wave 1 (新批): 自动静音剪除 / 竖屏智能构图跟随
    // ------------------------------------------------------------------
    internal val _jumpCutSummary = MutableStateFlow<JumpCutProjectSummary?>(null)
    val jumpCutSummary: StateFlow<JumpCutProjectSummary?> = _jumpCutSummary.asStateFlow()

    internal val _isAnalyzingJumpCut = MutableStateFlow(false)
    val isAnalyzingJumpCut: StateFlow<Boolean> = _isAnalyzingJumpCut.asStateFlow()

    internal val _reframeMode = MutableStateFlow(ReframeMode.AUTO_SUBJECT)
    val reframeMode: StateFlow<ReframeMode> = _reframeMode.asStateFlow()

    internal val _reframeSummary = MutableStateFlow("导出 9:16 / 3:4 时按主体重心平滑平移裁切窗口，防止切掉人物。")
    val reframeSummary: StateFlow<String> = _reframeSummary.asStateFlow()

    fun setReframeMode(mode: ReframeMode) {
        setReframeModeImpl(mode)
    }

    fun runAutoJumpCut(minSilenceMs: Long = 600L) {
        runAutoJumpCutImpl(minSilenceMs)
    }

    // ------------------------------------------------------------------
    // Wave 2 (新批): 极简包装 / 环境声床；Wave 4 (新批): 剪辑配方预设 / 创作成长统计
    // ------------------------------------------------------------------
    internal val extraPrefs by lazy {
        getApplication<Application>().getSharedPreferences("cuelens_settings", android.content.Context.MODE_PRIVATE)
    }

    internal val _brandingConfig = MutableStateFlow(loadBrandingConfig())
    val brandingConfig: StateFlow<ExportBrandingConfig> = _brandingConfig.asStateFlow()

    internal val _ambienceType = MutableStateFlow(AmbienceBedType.OFF)
    val ambienceType: StateFlow<AmbienceBedType> = _ambienceType.asStateFlow()

    internal val _recipePresets = MutableStateFlow(loadRecipePresets())
    val recipePresets: StateFlow<List<RecipePreset>> = _recipePresets.asStateFlow()

    val shootingStats: StateFlow<ShootingStatsReport> = combine(projects, allClips) { p, c ->
        ShootingStatsEngine.compute(p, c)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), ShootingStatsEngine.compute(emptyList(), emptyList()))

    private fun loadBrandingConfig(): ExportBrandingConfig = ExportBrandingConfig(
        introCardEnabled = extraPrefs.getBoolean("branding_intro", false),
        outroCardEnabled = extraPrefs.getBoolean("branding_outro", false),
        progressBarEnabled = extraPrefs.getBoolean("branding_progress", true)
    )

    /** 全部本地数据清除后，把缓存在内存中的 cuelens_settings 派生状态（包装开关、自定义配方、环境声床）恢复默认。 */
    internal fun resetSettingsBackedStateAfterWipe() {
        _brandingConfig.value = loadBrandingConfig()
        _recipePresets.value = loadRecipePresets()
        _ambienceType.value = AmbienceBedType.OFF
    }

    fun updateBrandingConfig(config: ExportBrandingConfig) {
        _brandingConfig.value = config
        extraPrefs.edit()
            .putBoolean("branding_intro", config.introCardEnabled)
            .putBoolean("branding_outro", config.outroCardEnabled)
            .putBoolean("branding_progress", config.progressBarEnabled)
            .apply()
    }

    internal fun activeAmbiencePath(projectId: Long): String =
        extraPrefs.getString("ambience_path_$projectId", "").orEmpty()

    private fun loadAmbienceTypeForProject(projectId: Long): AmbienceBedType {
        val raw = extraPrefs.getString("ambience_type_$projectId", AmbienceBedType.OFF.name).orEmpty()
        return runCatching { AmbienceBedType.valueOf(raw) }.getOrDefault(AmbienceBedType.OFF)
    }

    fun selectAmbienceBed(type: AmbienceBedType) {
        selectAmbienceBedImpl(type)
    }

    private fun loadRecipePresets(): List<RecipePreset> {
        val raw = extraPrefs.getString("recipe_presets_json", "").orEmpty()
        val custom = RecipePresetCodec.decodeList(raw)
        return RecipePresetCodec.BUILT_IN + custom
    }

    fun saveCurrentAsRecipePreset() {
        saveCurrentAsRecipePresetImpl()
    }

    fun applyRecipePreset(preset: RecipePreset) {
        applyRecipePresetImpl(preset)
    }

    // ------------------------------------------------------------------
    // 参考片风格临摹（Reference Style Transfer）
    // 仅提取参考片统计风格参数（节奏 / 颜色 / 运动 / 节拍），不复制参考片画面 / 音频进项目；
    // 应用时生成「风格临摹草稿」TimelineVersion + 撤销快照 + 版本回滚检查点，不破坏原时间线。
    // ------------------------------------------------------------------

    private val _referenceStyle = MutableStateFlow(ReferenceStyleUiState())
    val referenceStyle: StateFlow<ReferenceStyleUiState> = _referenceStyle.asStateFlow()

    /** 导入参考片并解析（端侧启发式；[useCloud] 且已配置 Key 时可选云端 VLM 补充风格标签，失败回退端侧）。 */
    fun analyzeReferenceVideo(uri: Uri, useCloud: Boolean) {
        if (_referenceStyle.value.isAnalyzing) return
        val app = getApplication<Application>()
        val cfg = _vlmConfig.value
        val projectId = _activeProjectId.value
        _referenceStyle.value = ReferenceStyleUiState(isAnalyzing = true, progressText = "正在读取参考片…")
        viewModelScope.launch {
            try {
                val extraction = withContext(Dispatchers.IO) {
                    ReferenceStyleAndroidExtractor.extract(
                        context = app,
                        uri = uri,
                        wantKeyframes = useCloud && cfg.hasValidKey
                    ) { p ->
                        _referenceStyle.value = _referenceStyle.value.copy(progressText = p)
                    }
                }
                if (extraction.samples.size < 2) {
                    _referenceStyle.value = ReferenceStyleUiState(
                        message = "未能从参考片读取视频帧（格式不支持或文件损坏），请换一段本地视频重试"
                    )
                    return@launch
                }
                var report = withContext(Dispatchers.Default) {
                    ReferenceStyleAnalyzer.buildReport(extraction.durationMs, extraction.samples, extraction.audio)
                }
                if (useCloud && cfg.hasValidKey && extraction.keyframeJpegs.isNotEmpty()) {
                    _referenceStyle.value = _referenceStyle.value.copy(progressText = "云端 VLM 分析关键帧风格中…")
                    val t0 = System.nanoTime()
                    val cloud = ReferenceStyleVlmClient.analyzeStyleKeyframes(extraction.keyframeJpegs, cfg)
                    val latencyMs = ((System.nanoTime() - t0) / 1_000_000L).coerceAtLeast(1L)
                    if (cloud != null && cloud.first.isNotEmpty()) {
                        report = ReferenceStyleAnalyzer.applyCloudTags(report, cloud.first, cfg.model.trim())
                        if (projectId != null && cloud.second > 0L) {
                            repository.recordTelemetry(
                                projectId = projectId,
                                taskType = "REFERENCE_STYLE_VLM",
                                engineLabel = "云端 VLM (${cfg.model.trim()})",
                                rawVideoBytes = 0L,
                                cloudPayloadBytes = cloud.second,
                                edgeLatencyMs = 0L,
                                cloudLatencyMs = latencyMs,
                                toolStepsCount = 1,
                                note = "参考片风格标签"
                            )
                        }
                    } else {
                        report = ReferenceStyleAnalyzer.noteCloudFallback(report, "请求失败或未返回有效标签")
                    }
                } else if (useCloud && !cfg.hasValidKey) {
                    report = ReferenceStyleAnalyzer.noteCloudFallback(report, "未配置 API Key")
                }
                _referenceStyle.value = ReferenceStyleUiState(
                    report = report,
                    message = "参考片解析完成：仅提取统计风格参数，未复制参考片内容"
                )
            } catch (e: Exception) {
                _referenceStyle.value = ReferenceStyleUiState(message = "参考片解析失败：${e.message ?: "请重试"}")
            }
        }
    }

    /** 用户手动调整映射参数（配方保持可编辑；依据中标注已手动调整）。 */
    fun updateReferenceRecipe(recipe: ReferenceStyleRecipe) {
        val report = _referenceStyle.value.report ?: return
        val marker = "用户已手动调整映射参数（以当前选择为准）"
        val basis = if (report.basisLines.contains(marker)) report.basisLines else report.basisLines + marker
        _referenceStyle.value = _referenceStyle.value.copy(report = report.copy(recipe = recipe, basisLines = basis))
    }

    /**
     * 应用到当前项目：项目级 LUT / 字幕风格 / BGM / 目标时长 + 未锁定入选片段的转场倾向；
     * 先保存「原主时间线」版本与回滚检查点，应用后保存「风格临摹草稿」版本并压入撤销栈。
     * 不改动素材文件、不无声替换用户素材、尊重 userLocked 片段。
     */
    fun applyReferenceStyleToProject() {
        val project = activeProject.value ?: run {
            _referenceStyle.value = _referenceStyle.value.copy(message = "请先选择一个项目再应用风格配方")
            return
        }
        val report = _referenceStyle.value.report ?: return
        val clips = activeClips.value
        val included = clips.filter { it.includeInEdit }
        if (included.isEmpty()) {
            _referenceStyle.value = _referenceStyle.value.copy(message = "当前时间线没有入选片段，请先导入素材再应用风格配方")
            return
        }
        val recipe = report.recipe
        val before = snapshotClipsForVersion(clips)
        val byId = clips.associateBy { it.id }
        val after = before.map { s ->
            val c = byId[s.clipId]
            if (c != null && c.includeInEdit && !c.userLocked) s.copy(transitionType = recipe.transition) else s
        }
        recordVersionCheckpoint(before, project)
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    if (repository.getTimelineVersions(project.id).isEmpty()) {
                        repository.saveTimelineVersion(project.id, "原主时间线", AudiencePreset.PUBLIC_GUIDE)
                    }
                    runCatching { ColorLutPreset.valueOf(recipe.colorLut) }.getOrNull()
                        ?.let { repository.updateProjectColorLut(project.id, it) }
                    runCatching { SubtitleStylePreset.valueOf(recipe.subtitleStyle) }.getOrNull()
                        ?.let { repository.updateProjectSubtitleStyle(project.id, it) }
                    runCatching { BgmTrack.valueOf(recipe.bgmTrack) }.getOrNull()
                        ?.let { repository.updateProjectBgm(project.id, it) }
                    val targetSec = ((recipe.suggestedShotMs * included.size) / 1000L).toInt().coerceIn(5, 300)
                    repository.updateProjectTargetDuration(project.id, targetSec)
                    val transitionUpdates = included
                        .filter { !it.userLocked && it.transitionType != recipe.transition }
                        .map { it.copy(transitionType = recipe.transition) }
                    if (transitionUpdates.isNotEmpty()) repository.updateClipsBatch(transitionUpdates)
                    val basis = report.basisLines.joinToString("；")
                    val cloudUsed = recipe.tagSource.startsWith("云端")
                    repository.saveTimelineVersion(
                        projectId = project.id,
                        name = "风格临摹草稿",
                        preset = AudiencePreset.PUBLIC_GUIDE,
                        basisSummary = basis.take(400),
                        basisSource = if (cloudUsed) VersionBasisSource.cloud(_vlmConfig.value.model.trim()) else VersionBasisSource.LOCAL,
                        localBasisSummary = basis.take(400)
                    )
                }
                pushUndoSnapshots(before, "参考片风格临摹", after)
                _previewRevision.value += 1
                _referenceStyle.value = _referenceStyle.value.copy(
                    message = "已应用「风格临摹草稿」：LUT / 字幕 / BGM / 目标时长与未锁定片段转场；原时间线已存为版本，可在版本对比一键回滚或撤销"
                )
            } catch (e: Exception) {
                _referenceStyle.value = _referenceStyle.value.copy(message = "应用风格配方失败：${e.message ?: "请重试"}")
            }
        }
    }

    /** 另存为配方预设（复用 RecipePreset 体系，全局保存，可在其它项目剪辑台一键套用）。 */
    fun saveReferenceStyleAsPreset(name: String) {
        val report = _referenceStyle.value.report ?: return
        val presetName = name.trim().ifBlank { "参考临摹配方" }.take(12)
        val preset = report.recipe.toRecipePreset(id = "user_ref_${System.currentTimeMillis()}", name = presetName)
        val customOnly = _recipePresets.value.filter { !it.id.startsWith("builtin_") } + preset
        extraPrefs.edit().putString("recipe_presets_json", RecipePresetCodec.encodeList(customOnly)).apply()
        _recipePresets.value = RecipePresetCodec.BUILT_IN + customOnly
        _referenceStyle.value = _referenceStyle.value.copy(
            message = "已另存配方预设「$presetName」，可在任意项目的剪辑台「剪辑配方预设」中一键套用"
        )
    }

    fun dismissReferenceStyleMessage() {
        _referenceStyle.value = _referenceStyle.value.copy(message = null)
    }

    fun exportActiveProjectBundle() {
        exportActiveProjectBundleImpl()
    }

    fun importProjectBundle(uri: Uri) {
        importProjectBundleImpl(uri)
    }
}
