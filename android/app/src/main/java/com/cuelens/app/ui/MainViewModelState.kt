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
import com.cuelens.app.replace.ResolvedPictureReplacement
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

internal data class MulticamSyncUndoSnapshot(
    val projectId: Long,
    val previousClips: List<ClipEntity>,
    val insertedClipIds: List<Long>
)

/** 一次多机位对齐中单段片段解码得到的 16kHz 单声道 PCM（仅内存，不落盘）。 */
internal class MulticamDecodedClip(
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
internal data class StoryArcCoreInputs(
    val project: ProjectEntity,
    val slots: List<ShotSlotEntity>,
    val clips: List<ClipEntity>,
    val facts: List<FactCheckEntity>,
    val cues: List<SubtitleCueEntity>
)

/** 桌面小组件快照的当前项目输入（纯映射）。 */
internal data class WidgetCoreInputs(
    val project: ProjectEntity?,
    val slots: List<ShotSlotEntity>,
    val clips: List<ClipEntity>,
    val facts: List<FactCheckEntity>,
    val subtitles: List<SubtitleCueEntity>
)

/** 桌面小组件快照的工程库 / 遥测 / 评测 / 外观配置输入（projects 为 null 表示数据库尚未返回，避免冷启动误写空快照）。 */
internal data class WidgetContextInputs(
    val projects: List<ProjectEntity>,
    val telemetry: List<TelemetryRecordEntity>,
    val feedback: FeedbackPanelSnapshot,
    val config: VlmConfig
)

/** 桌面小组件快照的章节与校准版本输入。 */
internal data class WidgetStoryInputs(
    val chapters: ActiveChapters,
    val calibrationRevision: Int
)

/**
 * 批量导出启动时冻结的同一时间线导出设置快照：
 * 与单画幅导出（[MainViewModel.exportTimelineMp4]）使用同一组参数，保证每个画幅口径一致；
 * 批次进行中修改工程设置不会影响已启动的批次。
 */
/** 时间胶囊草稿创建后的即时快照（用于直接触发导出，避免等待 Room Flow 重新发射）。 */
internal data class CapsuleCreationSnapshot(
    val projectId: Long,
    val project: ProjectEntity?,
    val clips: List<ClipEntity>,
    val motionOverlays: List<MotionOverlayEntity>
)

internal data class BatchExportSnapshot(
    val projectId: Long,
    val projectTitle: String,
    val clips: List<ClipEntity>,
    /** S01：启动批次时冻结的换画面映射，避免批次运行期间切项目 / 改工程后后续画幅用错映射。 */
    val pictureReplacements: List<ResolvedPictureReplacement>,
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

