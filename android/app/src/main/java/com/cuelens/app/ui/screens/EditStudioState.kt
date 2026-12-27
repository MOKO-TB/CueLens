package com.cuelens.app.ui.screens

import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.FactCheck
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.Category
import androidx.compose.material.icons.outlined.AutoFixHigh
import androidx.compose.material.icons.outlined.CastConnected
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ColorLens
import androidx.compose.material.icons.outlined.Compare
import androidx.compose.material.icons.outlined.ContentCut
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.MovieCreation
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.FileUpload
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.PrivacyTip
import androidx.compose.material.icons.outlined.RecordVoiceOver
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Subtitles
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.cuelens.app.audio.EdgeAsrModelManager
import com.cuelens.app.cloud.RightsReceiptBuilder
import com.cuelens.app.compare.VersionCompareLogic
import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.CueRepository
import com.cuelens.app.data.FactCheckEntity
import com.cuelens.app.data.MotionOverlayEntity
import com.cuelens.app.data.ProjectEntity
import com.cuelens.app.data.SfxEventEntity
import com.cuelens.app.data.SubtitleCueEntity
import com.cuelens.app.data.ShotSlotEntity
import com.cuelens.app.data.TelemetryRecordEntity
import com.cuelens.app.data.TimelineVersionEntity
import com.cuelens.app.journey.CreatorJourneyExtras
import com.cuelens.app.edge.ManualRedactionCodec
import com.cuelens.app.export.BatchExportLogic
import com.cuelens.app.export.BatchExportLogic.BatchExportState
import com.cuelens.app.export.BatchExportLogic.BatchItemStatus
import com.cuelens.app.fact.FactConflictEngine
import com.cuelens.app.fact.FactConflictState
import com.cuelens.app.fact.FactSourceTypes
import com.cuelens.app.fact.FactVerdict
import com.cuelens.app.model.AgentChatMessage
import com.cuelens.app.model.AgentToolStep
import com.cuelens.app.model.AudiencePreset
import com.cuelens.app.model.BgmTrack
import com.cuelens.app.model.ClipTransition
import com.cuelens.app.model.ColorLutPreset
import com.cuelens.app.model.CoverCandidate
import com.cuelens.app.model.CreativeFrameStyle
import com.cuelens.app.model.DirectorCutDiff
import com.cuelens.app.model.DirectorNote
import com.cuelens.app.model.ExportAspectRatio
import com.cuelens.app.model.ExportStatus
import com.cuelens.app.model.FactCategory
import com.cuelens.app.model.KenBurnsMode
import com.cuelens.app.model.ManualRedactionRegion
import com.cuelens.app.model.MotionType
import com.cuelens.app.model.NarrativeStyle
import com.cuelens.app.model.PublishCopyPack
import com.cuelens.app.model.PublishPlatform
import com.cuelens.app.model.PostShootGapReport
import com.cuelens.app.model.QualityLabel
import com.cuelens.app.model.RedactionEffect
import com.cuelens.app.model.SensitiveCategory
import com.cuelens.app.model.SfxType
import com.cuelens.app.model.SharingScope
import com.cuelens.app.model.ShotType
import com.cuelens.app.model.SubtitleStylePreset
import com.cuelens.app.model.StoryArcReport
import com.cuelens.app.model.StoryChapter
import com.cuelens.app.model.VlmConfig
import com.cuelens.app.edge.narrative.EdgeNarrativeDraft
import com.cuelens.app.privacy.SensitiveRedactionRules
import com.cuelens.app.share.ShareReviewInput
import com.cuelens.app.stance.StanceReport
import com.cuelens.app.stance.StanceVersionRole
import com.cuelens.app.stance.UserStance
import com.cuelens.app.stance.VersionBasisSource
import com.cuelens.app.highlight.SoundEventType
import com.cuelens.app.highlight.SoundHighlightEvent
import com.cuelens.app.highlight.formatEventTime
import com.cuelens.app.ui.ActiveChapters
import com.cuelens.app.ui.SoundHighlightUiState
import com.cuelens.app.ui.StoryArcLocateRequest
import com.cuelens.app.audio.AmbienceBedType
import com.cuelens.app.besttake.BestTakeEngine
import com.cuelens.app.besttake.BestTakeReport
import com.cuelens.app.branding.ExportBrandingConfig
import com.cuelens.app.history.HistorySummaryItem
import com.cuelens.app.actioncut.ActionCutEngine
import com.cuelens.app.caption.ContextCaptionEngine
import com.cuelens.app.jumpcut.JumpCutProjectSummary
import com.cuelens.app.pacing.PacingCurveEngine
import com.cuelens.app.pacing.PacingFixAction
import com.cuelens.app.preset.RecipePreset
import com.cuelens.app.qa.PrePublishQaEngine
import com.cuelens.app.reframe.ReframeMode
import com.cuelens.app.storydoc.AdaptiveBgmMood
import com.cuelens.app.storydoc.StoryDocPlan
import com.cuelens.app.ui.components.ActionCutCard
import com.cuelens.app.ui.components.BestTakeCard
import com.cuelens.app.ui.components.BrandingAndAmbienceCard
import com.cuelens.app.ui.components.ChapterListCard
import com.cuelens.app.ui.components.ContextCaptionCard
import com.cuelens.app.ui.components.CueLineIcons
import com.cuelens.app.ui.components.JumpCutCard
import com.cuelens.app.ui.components.PacingCurveCard
import com.cuelens.app.ui.components.PrePublishQaCard
import com.cuelens.app.ui.components.RecipePresetCard
import com.cuelens.app.ui.components.SmartReframeCard
import com.cuelens.app.ui.components.UndoRedoHistoryBar
import com.cuelens.app.ui.components.PerspectiveCoStoryCard
import com.cuelens.app.ui.components.StyleDnaCard
import com.cuelens.app.perspective.ContributorSummary
import com.cuelens.app.styledna.StyleDnaOverrides
import com.cuelens.app.styledna.StyleDnaProfile
import com.cuelens.app.travelogue.TravelogueEngineInfo
import com.cuelens.app.travelogue.TraveloguePlan
import com.cuelens.app.travelogue.TravelogueTheme
import com.cuelens.app.ui.components.SoundEventTag
import com.cuelens.app.ui.components.SoundHighlightCard
import com.cuelens.app.ui.components.DirectorNotesCard
import com.cuelens.app.ui.components.NleTimelineActions
import com.cuelens.app.ui.components.NleTimelineEditor
import com.cuelens.app.ui.components.NleTimelineState
import com.cuelens.app.ui.components.CueAlertDialog
import com.cuelens.app.ui.components.CueChoiceChips
import com.cuelens.app.ui.components.CueDialogTitle
import com.cuelens.app.ui.components.CueEmptyState
import com.cuelens.app.ui.components.CuePrimaryButton
import com.cuelens.app.ui.components.CueStatusBanner
import com.cuelens.app.ui.components.CueTag
import com.cuelens.app.ui.components.CueTextAction
import com.cuelens.app.ui.components.CueTextField
import com.cuelens.app.ui.components.CueTonalButton
import com.cuelens.app.ui.components.GapReportSummaryCard
import com.cuelens.app.ui.components.ManualRedactionToolbar
import com.cuelens.app.ui.components.PrivacyAccessConsentDialog
import com.cuelens.app.ui.components.PrivacyAccessType
import com.cuelens.app.ui.components.PrivacyConsentStore
import com.cuelens.app.ui.components.RedactionTimeScope
import com.cuelens.app.ui.components.SensitiveAutoRegionItem
import com.cuelens.app.ui.components.SensitiveRedactionCard
import com.cuelens.app.ui.components.StudioCard
import com.cuelens.app.ui.components.StudioPill
import com.cuelens.app.ui.components.VideoClipPreviewPlayer
import com.cuelens.app.ui.components.buildTimelineSegmentWindows
import com.cuelens.app.ui.theme.CueColors
import com.cuelens.app.ui.theme.CueDimens
import com.cuelens.app.ui.theme.CueStatus
import com.cuelens.app.ui.theme.CueTypography
import com.cuelens.app.util.VideoThumbnailBox
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.cuelens.app.factledger.CrossFactResolution
import com.cuelens.app.factledger.FactLedger
import com.cuelens.app.prepublish.PrePublishCheckReport
import com.cuelens.app.replace.SupplementScanUiState
import com.cuelens.app.releasepack.ReleasePackState
import com.cuelens.app.releasepack.ReleaseStepKind
import com.cuelens.app.refstyle.ReferenceStyleRecipe
import com.cuelens.app.refstyle.ReferenceStyleUiState
import java.io.File
import java.util.Locale

data class EditStudioUiState(
    val project: ProjectEntity?,
    val clips: List<ClipEntity>,
    val selectedPreviewClipId: Long?,
    val factChecks: List<FactCheckEntity>,
    val motionOverlays: List<MotionOverlayEntity>,
    val sfxEvents: List<SfxEventEntity>,
    val subtitleCues: List<SubtitleCueEntity> = emptyList(),
    val timelineVersions: List<TimelineVersionEntity> = emptyList(),
    /** 最近一次切换/应用版本前存在可回滚检查点（版本对比弹窗「一键回滚」）。 */
    val canRollbackVersionSwitch: Boolean = false,
    /** 口述立场推断（离线确定性，随口述 / 字幕 / 事实核对实时重算）。 */
    val stanceReport: StanceReport? = null,
    val isDerivingStanceVersions: Boolean = false,
    /** 口述立场多版本衍生 / 云端优化 / 回退的操作提示。 */
    val stanceVersionMessage: String? = null,
    /** S03：保留原话做短版的会话态（选句 / 档位 / 内存草稿 / 保存状态；临时保护选择不持久化）。 */
    val quoteKeepShortState: com.cuelens.app.quote.QuoteKeepShortUiState = com.cuelens.app.quote.QuoteKeepShortUiState(),
    /** 正在云端优化的版本 id（仅该版本按钮显示进行中）。 */
    val optimizingVersionId: Long? = null,
    val agentToolSteps: List<AgentToolStep>,
    val agentChatMessages: List<AgentChatMessage> = emptyList(),
    val otioExportPath: String? = null,
    val vlmConfig: VlmConfig,
    val isPlanning: Boolean,
    val isCreatingCreativeClip: Boolean = false,
    val planSummaryNote: String?,
    /** 整片离线编排的端侧叙事草稿（分镜/叙事方案、口播要点、字幕文案 + 是否使用端侧小模型的诚实标注）。 */
    val edgeNarrativeDraft: EdgeNarrativeDraft? = null,
    val canUndo: Boolean,
    val lastCutDiff: DirectorCutDiff?,
    val exportStatus: ExportStatus,
    val subtitleExportPath: String? = null,
    val isTablet: Boolean = false,
    val previewRevision: Int = 0,
    val coverCandidates: List<CoverCandidate> = emptyList(),
    val publishCopyPack: PublishCopyPack? = null,
    val isGeneratingPublishPack: Boolean = false,
    val coverSavedMessage: String? = null,
    val slots: List<ShotSlotEntity> = emptyList(),
    val gapReport: PostShootGapReport? = null,
    val calibrationMessage: String? = null,
    /** 当前片段是否存在可撤销的手动脱敏操作（由 ViewModel 撤销栈提供）。 */
    val canUndoRedaction: Boolean = false,
    /** 自动章节与小标题（已按当前时间线规范化）。 */
    val chapters: ActiveChapters = ActiveChapters(),
    val isGeneratingChapters: Boolean = false,
    val chapterMessage: String? = null,
    val chapterExportPath: String? = null,
    /** 端侧声音高光打点（启发式 DSP）：片段 JSON 映射、分析进度 / 提示与导出路径。 */
    val soundHighlight: SoundHighlightUiState = SoundHighlightUiState(),
    val isAnalyzingSoundHighlights: Boolean = false,
    val soundHighlightProgress: Pair<Int, Int>? = null,
    val soundHighlightMessage: String? = null,
    val soundHighlightExportPath: String? = null,
    /** 端侧敏感信息启发式扫描（车牌 / 门牌地址 / 证件 / 手机屏幕通知）：分析中 / 进度 / 提示。 */
    val isAnalyzingSensitiveRegions: Boolean = false,
    val sensitiveScanProgress: Pair<Int, Int>? = null,
    val sensitiveScanMessage: String? = null,
    /** 分享回顾长图：候选封面加载中 / 保存相册后的提示。 */
    val isLoadingShareReviewCovers: Boolean = false,
    val shareReviewSavedMessage: String? = null,
    /** 多画幅批量导出状态（顺序任务队列：逐项进度 / 失败重试或跳过）。 */
    val batchExport: BatchExportState = BatchExportState(),
    /** 多机位同步切换刚应用到时间线且可撤销（原参与机位停用、启用片段为分段新片段）。 */
    val multicamSyncApplied: Boolean = false,
    /** 导演笔记 · 叙事结构（故事弧）诊断（离线确定性启发式，随当前时间线实时重算）。 */
    val storyArcReport: StoryArcReport? = null,
    /** 来自缺口报告 / 导演笔记的跨页定位请求（由本页消费并清空）。 */
    val storyArcLocate: StoryArcLocateRequest? = null,
    val isReshootReviewOpen: Boolean = false,
    val isQuotePictureOpen: Boolean = false,
    /** 任务卡 07：只换画面、保留原声的关联解析结果（与导出器 / 发布前检查共用同一份映射）。 */
    val pictureReplacements: List<com.cuelens.app.replace.ResolvedPictureReplacement> = emptyList(),
    val pictureReplacementMessage: String? = null,
    /** R11：补充素材按素材 ID 扫描的瞬时状态（进行中 / 刚完成 / 失败 / 取消；通过与否以素材扫描记录为准）。 */
    val supplementScans: Map<Long, SupplementScanUiState> = emptyMap(),
    /** 任务卡 08：只读的「原意检查」报告（版本对照与发布前检查共用同一份；提示不自动改写成片）。 */
    val meaningCheckReport: com.cuelens.app.meaning.MeaningCheckReport = com.cuelens.app.meaning.MeaningCheckReport.EMPTY,
    val meaningMessage: String? = null,
    /** 个人创作风格档案（Style DNA，纯本机统计，非 AI 模型）。 */
    val styleDnaProfile: StyleDnaProfile = StyleDnaProfile(),
    val styleDnaAppliedBanner: String? = null,
    /** 手账路线过场生成进度与提示（纯端侧 Canvas + Media3，非生成式模型）。 */
    val travelogueProgress: String? = null,
    val travelogueMessage: String? = null,
    /** 同行多视角共创（纯规则编排，非 AI 模型）。 */
    val contributors: List<ContributorSummary> = emptyList(),
    val isDerivingPerspectives: Boolean = false,
    val perspectiveMessage: String? = null,
    /** 连拍去重与最佳一条报告（纯规则 + 24维余弦相似度，非 AI 模型）。 */
    val bestTakeReport: BestTakeReport = BestTakeEngine.analyzeProject(emptyList()),
    val storyDocMessage: String? = null,
    val jumpCutSummary: JumpCutProjectSummary? = null,
    val isAnalyzingJumpCut: Boolean = false,
    val reframeMode: ReframeMode = ReframeMode.AUTO_SUBJECT,
    val reframeSummary: String = "",
    val canRedo: Boolean = false,
    val undoCount: Int = 0,
    val redoCount: Int = 0,
    val historySummaries: List<HistorySummaryItem> = emptyList(),
    val brandingConfig: ExportBrandingConfig = ExportBrandingConfig(),
    val activeAmbience: AmbienceBedType = AmbienceBedType.OFF,
    val recipePresets: List<RecipePreset> = emptyList(),
    /** 参考片风格临摹（仅统计风格参数，不复制参考片内容）。 */
    val referenceStyle: ReferenceStyleUiState = ReferenceStyleUiState(),
    /** 发布前合规总检：报告导出文件路径与提示（报告本身由规则引擎从真实字段即时生成）。 */
    val prePublishCheckExportFiles: List<String> = emptyList(),
    val prePublishCheckMessage: String? = null,
    /** 一句话发布物料包：解析 / 方案预览 / 依次产出 / 单步重试状态。 */
    val releasePack: ReleasePackState = ReleasePackState(),
    /** 任务卡 01：用户编辑/清空期间迟到的自动听写结果，仅作为可选建议展示。 */
    val pendingAutoSuggestions: List<com.cuelens.app.edit.PendingTranscriptionSuggestion> = emptyList(),
    /** 任务卡 02：统一引擎解析出的素材画像（实际景别 / 叙事用途 / 来源），供标签校准弹窗预选。 */
    val clipProfiles: Map<Long, com.cuelens.app.model.ClipShotProfile> = emptyMap(),
    /** P03：当前工程已有的待补拍任务 / 待预览补拍标题（静音读字幕来源详情用于提示「不覆盖」）。 */
    val pendingReshootTitle: String? = null,
    /** R17：遥测执行记录（只读；供「创作过程与成果展示」的 AI / 引擎建议分组）。 */
    val telemetryRecords: List<TelemetryRecordEntity> = emptyList(),
    /** R17：创作过程展示的只读补充证据（待预览补拍待办 / 原话↔补充画面关联，来自既有 SharedPreferences）。 */
    val journeyExtras: CreatorJourneyExtras = CreatorJourneyExtras()
)

class EditStudioActions(
    val onSelectPreviewClip: (Long?) -> Unit,
    val onChangeStyle: (NarrativeStyle) -> Unit,
    val onChangeBgm: (BgmTrack) -> Unit,
    val onChangeLut: (ColorLutPreset) -> Unit = {},
    val onChangeAspectRatio: (ExportAspectRatio) -> Unit = {},
    val onImportCustomBgm: (Uri) -> Unit = {},
    val onClearCustomBgm: () -> Unit = {},
    val onChangeTargetDuration: (Int) -> Unit,
    val onUndoCut: () -> Unit,
    val onDismissDiff: () -> Unit,
    val onAutoTrimAll: () -> Unit,
    val onRunNarrativePlan: (String) -> Unit,
    val onRunAgentEdit: (instruction: String, targetClipId: Long?, playheadSourceMs: Long?) -> Unit = { i, _, _ ->
        onRunNarrativePlan(i)
    },
    val onToggleClipUserLock: (clipId: Long, locked: Boolean) -> Unit = { _, _ -> },
    val onUpdateClipColor: (clipId: Long, brightness: Float, contrast: Float, saturation: Float, vignette: Float) -> Unit = { _, _, _, _, _ -> },
    val onUpdateClipTransform: (clipId: Long, rotationDeg: Int, mirrorH: Boolean, scaleZoom: Float) -> Unit = { _, _, _, _ -> },
    val onUpdateClipKenBurns: (clipId: Long, mode: KenBurnsMode) -> Unit = { _, _ -> },
    val onUpdateClipAudioFades: (clipId: Long, fadeInMs: Long, fadeOutMs: Long) -> Unit = { _, _, _ -> },
    val onDuplicateClip: (clipId: Long) -> Unit = {},
    val onResetClipEdits: (clipId: Long) -> Unit = {},
    val onAutoBeatSnap: () -> Unit = {},
    val onChangeSubtitleStyle: (SubtitleStylePreset) -> Unit = {},
    val onExportOtioProject: (includeChapters: Boolean) -> Unit = { _ -> },
    val onClearAgentChat: () -> Unit = {},
    val onToggleInclude: (Long, Boolean) -> Unit,
    val onMoveOrder: (Long, Int) -> Unit,
    val onSplitClipAt: (clipId: Long, splitSourceMs: Long) -> Unit = { _, _ -> },
    val onUpdateClipSpeed: (clipId: Long, speed: Float) -> Unit = { _, _ -> },
    val onUpdateClipTransition: (clipId: Long, transition: ClipTransition) -> Unit = { _, _ -> },
    val onUpdateClipVolume: (clipId: Long, volumeGain: Float) -> Unit = { _, _ -> },
    val onAddMotionOverlay: (clipId: Long, type: MotionType, title: String) -> Unit = { _, _, _ -> },
    val onAddSfxEvent: (clipId: Long, sfxType: SfxType, atOffsetMs: Long) -> Unit = { _, _, _ -> },
    val onCreateStylizedCard: (clip: ClipEntity, timeMs: Long, style: CreativeFrameStyle) -> Unit = { _, _, _ -> },
    val onSwitchVersion: (TimelineVersionEntity) -> Unit = {},
    val onGenerateAudienceVersion: (AudiencePreset) -> Unit = {},
    val onDeleteVersion: (Long) -> Unit = {},
    /** 版本对比弹窗「一键回滚」：恢复到最近一次切换版本前的完整状态。 */
    val onRollbackVersionSwitch: () -> Unit = {},
    /** 口述立场驱动：一键自动衍生 3 个叙事版本草稿（种草 / 吐槽 / 日记，端侧离线）。 */
    val onDeriveStanceVersions: () -> Unit = {},
    /** 按最新口述 / 字幕 / 事实重新生成全部 3 个版本（同名角色草稿被替换）。 */
    val onRegenerateAllStanceVersions: () -> Unit = {},
    /** 只重新生成并应用某一个角色版本。 */
    val onRegenerateStanceVersion: (StanceVersionRole) -> Unit = {},
    /** 可选云端优化某版本的角度与依据文案（需配置 Key；来源标注且可回退）。 */
    val onOptimizeVersionWithCloud: (TimelineVersionEntity) -> Unit = {},
    /** 将云端优化过的依据文案回退为端侧规则版。 */
    val onRollbackVersionBasis: (TimelineVersionEntity) -> Unit = {},
    /** S03：打开「保留原话做短版」弹窗（版本面板唯一入口）。 */
    val onOpenQuoteKeepShort: () -> Unit = {},
    val onChangeSharingScope: (SharingScope) -> Unit = {},
    val onOpenRightsReceipt: () -> Unit = {},
    val onOpenAiTransparency: () -> Unit = {},
    /** 打开「可验证创作回执 / 成片数据护照」（导出页与导出成功卡片均可进入）。 */
    val onOpenCreationReceipt: () -> Unit = {},
    /** 发布前合规总检：导出报告（TXT + Markdown）与关闭提示。 */
    val onExportPrePublishCheck: (PrePublishCheckReport) -> Unit = {},
    val onDismissPrePublishCheckMessage: () -> Unit = {},
    val onResetPrePublishCheckOutputs: () -> Unit = {},
    /** 一句话发布物料包：输入 / 解析 / 确认（门禁后）/ 单步重试 / 跳过 / 选项 / 重置。 */
    val onUpdateReleaseRequestText: (String) -> Unit = {},
    val onParseReleaseRequest: (String) -> Unit = {},
    val onConfirmReleasePack: () -> Unit = {},
    val onSetReleaseMakeZip: (Boolean) -> Unit = {},
    val onSetReleaseUseCloudCopy: (Boolean) -> Unit = {},
    val onRetryReleaseStep: (ReleaseStepKind) -> Unit = {},
    val onSkipReleaseStep: (ReleaseStepKind) -> Unit = {},
    val onResetReleasePack: () -> Unit = {},
    val onDismissReleasePackMessage: () -> Unit = {},
    val onToggleFaceExempt: (clipId: Long, xNorm: Float, yNorm: Float) -> Unit = { _, _, _ -> },
    val onAddManualRedactionRegion: (clipId: Long, region: ManualRedactionRegion) -> Unit = { _, _ -> },
    val onRemoveManualRedactionRegion: (clipId: Long, regionId: String) -> Unit = { _, _ -> },
    val onUndoManualRedaction: (clipId: Long) -> Unit = {},
    val onClearManualRedactionRegions: (clipId: Long) -> Unit = {},
    val onMergeManualRedactionRegions: (clipId: Long) -> Unit = {},
    /** 敏感信息脱敏总开关（与设置页 / 隐私面板同步）。 */
    val onToggleSensitiveRedaction: (Boolean) -> Unit = {},
    /** 进入剪辑台自动分析未扫描过的片段（每段仅自动一次）。 */
    val onAutoAnalyzeSensitiveRegions: () -> Unit = {},
    /** 显式扫描 / 重新扫描当前时间线（替换旧自动框、保留手动 / 模板框）。 */
    val onAnalyzeSensitiveRegions: () -> Unit = {},
    /** 清除全部自动敏感脱敏框（保留手动 / 模板框，可撤销）。 */
    val onClearAutoSensitiveRegions: () -> Unit = {},
    val onDismissSensitiveScanMessage: () -> Unit = {},
    val onUpdateBilingualSubtitle: (Long, String, String) -> Unit,
    val onUpdateClipSubtitleCues: (Long, List<SubtitleCueEntity>) -> Unit = { _, _ -> },
    /** P03：静音读字幕来源详情确认「补拍这一句」后创建补拍任务并进入取景（记录原句上下文）。 */
    val onStartQuoteReshootFromReading: (com.cuelens.app.cloud.ReadingLine, String) -> Unit = { _, _ -> },
    val onOpenWordTranscript: (ClipEntity) -> Unit = {},
    val onDeleteMotionOverlay: (Long) -> Unit,
    val onDeleteSfxEvent: (Long) -> Unit,
    val onUpdateTrim: (Long, Long, Long) -> Unit,
    val onDeleteClip: (Long) -> Unit,
    val onUpdateFactCheck: (FactCheckEntity) -> Unit,
    /** 任务卡 01：显式采用 / 忽略迟到的自动听写建议（未采用前不会覆盖手改内容）。 */
    val onApplyAutoSuggestion: (clipId: Long) -> Unit = {},
    val onDismissAutoSuggestion: (clipId: Long) -> Unit = {},
    /** 口述 vs 画面冲突的用户裁决：采用口述 / 采用画面 / 标为无法判断（裁决前不计为已核对）。 */
    val onAdjudicateFactCheck: (FactCheckEntity, FactVerdict) -> Unit = { _, _ -> },
    /** 跨片段疑似不一致的用户裁决：指定采信值（ADOPTED）或标为无法判断（只写项目级账本，不改事实核对行）。 */
    val onAdjudicateCrossFact: (issueKey: String, resolution: CrossFactResolution, adoptedValue: String) -> Unit = { _, _, _ -> },
    /** 撤销某条跨片段裁决（回到「疑似不一致 · 待确认」）。 */
    val onResetCrossFactAdjudication: (issueKey: String) -> Unit = {},
    val onToggleBlurPasserby: (Boolean) -> Unit = {},
    val onToggleDisclosure: (Boolean) -> Unit,
    /** 端侧基础降噪(DSP) 开关（人声/口述原声与配音，默认关闭）。 */
    val onToggleVoiceEnhanceDsp: (Boolean) -> Unit = {},
    val onExportMp4: (burnSubtitlesAndBadge: Boolean) -> Unit,
    val onExportSubtitle: (String) -> Unit = {},
    val onOpenPublishPack: () -> Unit = {},
    val onGeneratePublishPack: (PublishPlatform) -> Unit = {},
    val onSaveCoverBitmap: (Bitmap) -> Unit = {},
    /** 打开分享回顾长图前准备候选封面帧（无 Key 可用）。 */
    val onOpenShareReview: () -> Unit = {},
    /** 将分享回顾长图位图写入系统相册（Pictures/CueLens）。 */
    val onSaveShareReviewBitmap: (Bitmap, String) -> Unit = { _, _ -> },
    /** 多画幅批量导出：按勾选画幅顺序执行、失败重试 / 跳过 / 重试未完成项 / 收起结果。 */
    val onStartBatchExport: (List<ExportAspectRatio>, burnSubtitlesAndBadge: Boolean) -> Unit = { _, _ -> },
    val onSkipFailedBatchItem: () -> Unit = {},
    val onRetryFailedBatchItem: () -> Unit = {},
    val onRetryUnfinishedBatchItems: () -> Unit = {},
    val onDismissBatchExport: () -> Unit = {},
    /** S01：本地成片已通过校验，仅重试写入系统相册（不重新合成）。 */
    val onRetryGallerySave: () -> Unit = {},
    val onShareFile: (path: String, mimeType: String) -> Intent? = { _, _ -> null },
    val onCreateMediaIntent: (path: String, shareMode: Boolean) -> Intent?,
    val onOpenLanRelay: () -> Unit = {},
    /** 打开「多机位自动对齐」弹窗（端侧音频对齐 · 启发式）。 */
    val onOpenMulticam: () -> Unit = {},
    val onOpenGapReport: () -> Unit = {},
    val onMatchQuote: ((Long) -> Unit)? = null,
    val onShootGapSlot: (Long) -> Unit = {},
    val onCalibrateGapHint: (ShotType, Boolean) -> Unit = { _, _ -> },
    val onCorrectClipLabels: (Long, ShotType, QualityLabel) -> Unit = { _, _, _ -> },
    /** 任务卡 02：标签校准（实际景别可回到自动 + 叙事用途可多选 + 画质）。 */
    val onCorrectClipProfile: (Long, com.cuelens.app.model.ShotSize?, Set<com.cuelens.app.model.NarrativePurpose>, QualityLabel) -> Unit = { _, _, _, _ -> },
    val onOpenFeedbackPanel: () -> Unit = {},
    val onGenerateChapters: () -> Unit = {},
    val onRefineChapterTitlesWithCloud: () -> Unit = {},
    val onRenameChapter: (String, String) -> Unit = { _, _ -> },
    val onMergeChapter: (String, Boolean) -> Unit = { _, _ -> },
    val onSplitChapter: (String, Long) -> Unit = { _, _ -> },
    val onAdjustChapterBoundary: (String, Long, Long) -> Unit = { _, _, _ -> },
    val onClearChapters: () -> Unit = {},
    val onExportChapterTimestamps: () -> Unit = {},
    val onDismissChapterMessage: () -> Unit = {},
    /** 端侧声音高光打点（启发式 DSP）：总开关 / 自动分析 / 手动分析 / 手动增删 / 清除自动 / 导出 / 关闭提示。 */
    val onToggleSoundHighlight: (Boolean) -> Unit = {},
    val onAutoAnalyzeSoundHighlights: () -> Unit = {},
    val onAnalyzeSoundHighlights: () -> Unit = {},
    val onAddManualSoundHighlight: (clipId: Long, type: SoundEventType, offsetFromTrimStartMs: Long, durationMs: Long, note: String) -> Unit = { _, _, _, _, _ -> },
    val onRemoveSoundHighlight: (clipId: Long, eventId: String) -> Unit = { _, _ -> },
    val onClearAutoSoundHighlights: () -> Unit = {},
    val onExportSoundHighlightList: () -> Unit = {},
    val onDismissSoundHighlightMessage: () -> Unit = {},
    /** 导演笔记「去取景页补拍」：只切到取景页（有未覆盖槽位时锁定该槽位），不改动时间线。 */
    val onStartStoryArcReshoot: (DirectorNote) -> Unit = {},
    /** 剪辑台已消费跨页定位请求（清空，避免重组时重复跳转）。 */
    val onConsumeStoryArcLocate: () -> Unit = {},
    val onUpdateStyleDnaOverrides: (StyleDnaOverrides) -> Unit = {},
    val onClearStyleDna: () -> Unit = {},
    val onApplyStyleDnaToProject: () -> Unit = {},
    val onRevertStyleDnaForProject: () -> Unit = {},
    val onBuildTraveloguePlan: (TravelogueTheme, Boolean, Boolean) -> TraveloguePlan = { theme, showLine, quote ->
        TraveloguePlan(projectTitle = "", theme = theme, stops = emptyList(), showRouteLine = showLine, includeQuoteStamp = quote)
    },
    val onGenerateTravelogue: (TraveloguePlan) -> Unit = {},
    val onRemoveTravelogue: () -> Unit = {},
    val onDismissTravelogueMessage: () -> Unit = {},
    val onUpdateClipContributor: (Long, String) -> Unit = { _, _ -> },
    val onAssignAlternatingCompanionTags: () -> Unit = {},
    val onDerivePerspectives: () -> Unit = {},
    val onDismissPerspectiveMessage: () -> Unit = {},
    val onPickBestTake: (Int, Long) -> Unit = { _, _ -> },
    val onApplyBestTakeSlimming: () -> Unit = {},
    val onApplyStoryDocPlan: (StoryDocPlan) -> Unit = {},
    val onGenerateAdaptiveBgm: (AdaptiveBgmMood, Long) -> Unit = { _, _ -> },
    val onDismissStoryDocMessage: () -> Unit = {},
    val onRunJumpCut: (Long) -> Unit = {},
    val onSelectReframeMode: (ReframeMode) -> Unit = {},
    val onRedoCut: () -> Unit = {},
    val onJumpHistory: (Int) -> Unit = {},
    val onUpdateBranding: (ExportBrandingConfig) -> Unit = {},
    val onSelectAmbience: (AmbienceBedType) -> Unit = {},
    val onApplyRecipePreset: (RecipePreset) -> Unit = {},
    val onSaveCurrentPreset: () -> Unit = {},
    /** 参考片风格临摹：导入解析 / 编辑配方 / 应用（可回滚草稿）/ 另存预设 / 关闭提示。 */
    val onAnalyzeReferenceVideo: (Uri, Boolean) -> Unit = { _, _ -> },
    val onUpdateReferenceRecipe: (ReferenceStyleRecipe) -> Unit = {},
    val onApplyReferenceStyle: () -> Unit = {},
    val onSaveReferenceStylePreset: (String) -> Unit = {},
    val onDismissReferenceStyleMessage: () -> Unit = {},
    val onCoverSavedMessage: (String) -> Unit = {},
    val onGoCamera: () -> Unit,
    /** 任务卡 03：精剪顶栏常显的项目返回 / 转相册入口（全局导航收起后仍保持清晰路径）。 */
    val onGoProjects: () -> Unit = {},
    val onGoAlbum: () -> Unit = {},
    /** 任务卡 07：移除 / 一键返回原画面、失效关联重选（先移除并重新打开试放页）、关闭提示。 */
    val onRemovePictureReplacement: (String) -> Unit = {},
    val onReselectPictureReplacement: (String) -> Unit = {},
    val onDismissPictureReplacementMessage: () -> Unit = {},
    /** R11：换画面问题行「扫描该素材」（按补充素材 ID，先核对当前工程与关联仍引用该素材）。 */
    val onScanSupplementClip: (Long) -> Unit = {},
    /** R11：核对弹窗内显式「重新扫描」（覆盖已完成 / 无有效帧记录，仍核对工程 / 归属 / 文件 / 总开关）。 */
    val onRescanSupplementClip: (Long) -> Unit = {},
    /** R11：取消进行中的补充素材扫描（结果不写入）。 */
    val onCancelSupplementScan: (Long) -> Unit = {},
    /** 任务卡 08：打开原意检查（登记基线）/ 保留当前剪法 / 授权改写 / 核对新画面 / 确认修正原句 / 确认恢复 / 关闭提示。 */
    val onOpenMeaningCheck: () -> Unit = {},
    val onKeepMeaningCurrent: (com.cuelens.app.meaning.MeaningFinding) -> Unit = {},
    val onAuthorizeMeaningRewrite: (com.cuelens.app.meaning.MeaningFinding) -> Unit = {},
    val onAcknowledgeMeaningPicture: (com.cuelens.app.meaning.MeaningFinding) -> Unit = {},
    val onConfirmMeaningSource: (com.cuelens.app.meaning.MeaningFinding, String) -> Unit = { _, _ -> },
    val onApplyMeaningRestore: (com.cuelens.app.meaning.MeaningFinding) -> Unit = {},
    val onDismissMeaningMessage: () -> Unit = {}
)

/** 剪辑台会话状态：由 MainActivity 按项目提升持有，切页（项目 / 取景 / 相册）后返回仍可恢复播放头、选中片段、滚动位置与缩放。 */
class EditStudioSessionState {
    var editPrompt by mutableStateOf("")
    var editingClip by mutableStateOf<ClipEntity?>(null)
    var calibratingClip by mutableStateOf<ClipEntity?>(null)
    var editingFact by mutableStateOf<FactCheckEntity?>(null)
    // 口述 vs 画面冲突「回看原片」弹窗：当前裁决的事实 id 与正在回看的来源片段 id
    var reviewingFactId by mutableStateOf<Long?>(null)
    var reviewingClipId by mutableStateOf<Long?>(null)
    var expandedTrimClipId by mutableStateOf<Long?>(null)
    var readingFocusTick by mutableIntStateOf(0)
    var showReadingCheck by mutableStateOf(false)
    var readingCueIndex by mutableStateOf<Int?>(null)
    var burnOverlaysOnExport by mutableStateOf(true)
    var showUnverifiedGate by mutableStateOf(false)
    var stepsExpanded by mutableStateOf(true)
    var showPublishPack by mutableStateOf(false)
    var showShareReview by mutableStateOf(false)
    var showPrePublishCheck by mutableStateOf(false)
    var showFactLedger by mutableStateOf(false)
    var showReleasePack by mutableStateOf(false)
    var showVersionCompare by mutableStateOf(false)
    /** 任务卡 08：原意检查弹窗（入口：版本对照 / 发布前检查）。 */
    var showMeaningCheck by mutableStateOf(false)
    /** R11：补充素材脱敏核对弹窗（按素材 ID；切工程 / 素材删除时自动关闭）。 */
    var supplementReviewClipId by mutableStateOf<Long?>(null)
    var showTravelogueDialog by mutableStateOf(false)
    var showStoryDocDialog by mutableStateOf(false)
    var showCoverStudioDialog by mutableStateOf(false)
    var showReferenceStyleDialog by mutableStateOf(false)

    // 导出前门禁：待同意的操作是否为批量导出 / 未核对事实确认后是否走批量导出
    var pendingPrivacyIsBatch by mutableStateOf(false)
    var pendingGateIsBatch by mutableStateOf(false)
    // 一句话发布物料包：与导出共用同一套隐私同意 / 事实核对门禁
    var pendingPrivacyIsRelease by mutableStateOf(false)
    var pendingGateIsRelease by mutableStateOf(false)

    // 批量导出画幅勾选（默认 16:9 / 9:16 / 1:1；复用 ExportAspectRatio 选项）
    val batchSelectedAspects = mutableStateListOf<ExportAspectRatio>().apply {
        addAll(BatchExportLogic.DEFAULT_BATCH_SELECTION)
    }

    var nleGlobalPosMs by mutableLongStateOf(0L)
    var nleTotalDurMs by mutableLongStateOf(0L)
    var nleActiveClipId by mutableStateOf<Long?>(null)
    var nleClipLocalSourceMs by mutableLongStateOf(0L)
    var nleIsPlaying by mutableStateOf(false)
    var seekRequest by mutableStateOf<Pair<Int, Long>?>(null)
    var seekSeq by mutableIntStateOf(0)
    var playPauseToggleTick by mutableIntStateOf(0)

    // 任务卡 03：精剪专注模式（默认收起全局导航，顶栏保留「项目 / 转相册 / 展开导航」）；
    // 时间线缩放、微调面板与横向滚动位置随会话保持，切页 / 打开候选 / 返回剪辑后原样恢复。
    var focusNavCollapsed by mutableStateOf(true)
    var nleTimelineScale by mutableFloatStateOf(1.0f)
    var nleInspectorTool by mutableStateOf<String?>(null)
    /** 非 Compose 状态字段：仅在回到剪辑台重建时间线时读取一次作为初始滚动偏移，避免滚动时触发整页重组。 */
    var nleScrollX: Int = 0
    /** 回到剪辑台恢复播放头期间，忽略播放器自动回传的活动片段 / 位置（保留会话中的播放头与选中片段）。 */
    var restoringPlayhead: Boolean = false
    /** 最近一次选中的片段 id；从项目页「进入剪辑」会清空 VM 选择，回到剪辑台时据此恢复选中片段。 */
    var lastSelectedClipId: Long? = null
    /** 手机 / 平板列表滚动位置（随会话保持，不随切页销毁）。 */
    private val phoneLists = List(4) { LazyListState() }
    val phoneListState: LazyListState get() = phoneLists[phoneBottomTab]
    val tabletListState: LazyListState = LazyListState()

    var targetPointClipOnly by mutableStateOf(false)
    var tabletInspectorTab by mutableIntStateOf(0)
    var phoneBottomTab by mutableIntStateOf(0)
    var pendingPrivacyType by mutableStateOf<PrivacyAccessType?>(null)

    // 手动脱敏编辑会话：编辑模式开关、新建框样式与时间范围（原片毫秒）
    var redactionEditMode by mutableStateOf(false)
    var redactionEffect by mutableStateOf(RedactionEffect.MOSAIC)
    var redactionTimeScope by mutableStateOf(RedactionTimeScope.WHOLE)
    var redactionRangeMs by mutableStateOf(0L to 0L)
    // 待放置的敏感类别模板（车牌 / 门牌地址 / 证件 / 屏幕通知）：点选后在预览画面点按空白处放置
    var templateCategory by mutableStateOf<SensitiveCategory?>(null)

    // 章节卡：导出 .OTIO 时是否写入章节标记（仅工程元数据，不改动成片画面）
    var includeChaptersInOtio by mutableStateOf(true)
}

internal class EditStudioDerivedContext(
    val project: ProjectEntity,
    val orderedClips: List<ClipEntity>,
    val includedCount: Int,
    val previewClip: ClipEntity?,
    val activeStyle: NarrativeStyle,
    val activeBgm: BgmTrack,
    val activeLut: ColorLutPreset,
    val activeAspect: ExportAspectRatio,
    val activeScope: SharingScope,
    val activeSubtitleStyle: SubtitleStylePreset,
    val unverifiedCount: Int,
    /** 口述与画面不一致、尚未裁决的冲突项数（裁决前恒计入待核对）。 */
    val pendingConflictCount: Int,
    /** 跨片段事实一致性账本（全片事实时间轴 + 跨片段疑似不一致与裁决状态）。 */
    val factLedger: FactLedger,
    /** 公开/发布导出门禁待核对总数 = 事实行待核对 + 未裁决跨片段疑似不一致（沿用既有门禁口径）。 */
    val gatePendingCount: Int,
    val motionsByClip: Map<Long, List<MotionOverlayEntity>>,
    val sfxByClip: Map<Long, List<SfxEventEntity>>,
    val cuesByClip: Map<Long, List<SubtitleCueEntity>>,
    /** 预览实际渲染的脱敏框（敏感信息总开关关闭时已剔除自动敏感框）。 */
    val redactionsByClip: Map<Long, List<ManualRedactionRegion>>,
    /** 片段 JSON 中的全部脱敏框（含被总开关停用的自动敏感框），供卡片统计与清单展示。 */
    val rawRedactionsByClip: Map<Long, List<ManualRedactionRegion>>,
    val quickDirectives: List<String>,
    val launchSafeCustomBgmPicker: () -> Unit,
    val triggerExportWithGate: () -> Unit,
    val triggerBatchExportWithGate: () -> Unit,
    val triggerReleasePackWithGate: () -> Unit
)

