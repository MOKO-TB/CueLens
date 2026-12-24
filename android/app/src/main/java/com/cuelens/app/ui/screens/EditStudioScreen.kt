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
import com.cuelens.app.data.TimelineVersionEntity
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
    val recipePresets: List<RecipePreset> = emptyList()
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
    val onChangeSharingScope: (SharingScope) -> Unit = {},
    val onOpenRightsReceipt: () -> Unit = {},
    val onOpenAiTransparency: () -> Unit = {},
    /** 打开「可验证创作回执 / 成片数据护照」（导出页与导出成功卡片均可进入）。 */
    val onOpenCreationReceipt: () -> Unit = {},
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
    val onOpenWordTranscript: (ClipEntity) -> Unit = {},
    val onDeleteMotionOverlay: (Long) -> Unit,
    val onDeleteSfxEvent: (Long) -> Unit,
    val onUpdateTrim: (Long, Long, Long) -> Unit,
    val onDeleteClip: (Long) -> Unit,
    val onUpdateFactCheck: (FactCheckEntity) -> Unit,
    /** 口述 vs 画面冲突的用户裁决：采用口述 / 采用画面 / 标为无法判断（裁决前不计为已核对）。 */
    val onAdjudicateFactCheck: (FactCheckEntity, FactVerdict) -> Unit = { _, _ -> },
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
    val onShareFile: (path: String, mimeType: String) -> Intent? = { _, _ -> null },
    val onCreateMediaIntent: (path: String, shareMode: Boolean) -> Intent?,
    val onOpenLanRelay: () -> Unit = {},
    /** 打开「多机位自动对齐」弹窗（端侧音频对齐 · 启发式）。 */
    val onOpenMulticam: () -> Unit = {},
    val onOpenGapReport: () -> Unit = {},
    val onShootGapSlot: (Long) -> Unit = {},
    val onCalibrateGapHint: (ShotType, Boolean) -> Unit = { _, _ -> },
    val onCorrectClipLabels: (Long, ShotType, QualityLabel) -> Unit = { _, _, _ -> },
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
    val onCoverSavedMessage: (String) -> Unit = {},
    val onGoCamera: () -> Unit
)

private class EditStudioSessionState {
    var editPrompt by mutableStateOf("")
    var editingClip by mutableStateOf<ClipEntity?>(null)
    var calibratingClip by mutableStateOf<ClipEntity?>(null)
    var editingFact by mutableStateOf<FactCheckEntity?>(null)
    // 口述 vs 画面冲突「回看原片」弹窗：当前裁决的事实 id 与正在回看的来源片段 id
    var reviewingFactId by mutableStateOf<Long?>(null)
    var reviewingClipId by mutableStateOf<Long?>(null)
    var expandedTrimClipId by mutableStateOf<Long?>(null)
    var burnOverlaysOnExport by mutableStateOf(true)
    var showUnverifiedGate by mutableStateOf(false)
    var stepsExpanded by mutableStateOf(true)
    var showPublishPack by mutableStateOf(false)
    var showShareReview by mutableStateOf(false)
    var showVersionCompare by mutableStateOf(false)
    var showTravelogueDialog by mutableStateOf(false)
    var showStoryDocDialog by mutableStateOf(false)
    var showCoverStudioDialog by mutableStateOf(false)

    // 导出前门禁：待同意的操作是否为批量导出 / 未核对事实确认后是否走批量导出
    var pendingPrivacyIsBatch by mutableStateOf(false)
    var pendingGateIsBatch by mutableStateOf(false)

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

private class EditStudioDerivedContext(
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
    val triggerBatchExportWithGate: () -> Unit
)

@Composable
fun EditStudioScreen(
    state: EditStudioUiState,
    actions: EditStudioActions
) {
    val context = LocalContext.current
    val session = remember { EditStudioSessionState() }

    // 跨页定位请求（缺口报告 / 项目页的导演笔记「定位片段」）：切到对应片段并让预览播放器跳到片段起点
    LaunchedEffect(state.storyArcLocate?.seq) {
        val request = state.storyArcLocate ?: return@LaunchedEffect
        actions.onSelectPreviewClip(request.clipId)
        session.seekSeq++
        session.seekRequest = session.seekSeq to request.globalStartMs
        actions.onConsumeStoryArcLocate()
    }

    val customBgmLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            actions.onImportCustomBgm(uri)
        }
    }

    // 端侧声音高光打点：进入剪辑台且总开关开启时，若当前时间线尚无任何分析 / 手动记录，则后台自动分析一次（离线、分块）
    LaunchedEffect(state.project?.id, state.vlmConfig.soundHighlightEnabled, state.soundHighlight.includedClipCount) {
        if (state.project != null && state.vlmConfig.soundHighlightEnabled && state.soundHighlight.includedClipCount > 0) {
            actions.onAutoAnalyzeSoundHighlights()
        }
    }

    // 端侧敏感信息脱敏：进入剪辑台且总开关开启时，对尚未扫描过的启用片段自动执行一次像素启发式扫描
    // （扫描记录持久化在片段 sensitiveScanJson 中：已扫描片段不会重复触发，用户删除的误报框不会自动加回）
    val sensitiveIncludedCount = state.clips.count { it.includeInEdit }
    LaunchedEffect(state.project?.id, state.vlmConfig.sensitiveRedactionEnabled, sensitiveIncludedCount) {
        if (state.project != null && state.vlmConfig.sensitiveRedactionEnabled && sensitiveIncludedCount > 0) {
            actions.onAutoAnalyzeSensitiveRegions()
        }
    }

    val project = state.project
    if (project == null) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(CueColors.BgCanvas)
                .padding(24.dp),
            contentAlignment = Alignment.Center
        ) {
            StudioCard(contentPadding = 22.dp) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("当前未选中项目", color = CueColors.InkPrimary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(modifier = Modifier.height(10.dp))
                    Button(
                        onClick = actions.onGoCamera,
                        colors = ButtonDefaults.buttonColors(containerColor = CueColors.InkPrimary)
                    ) { Text("返回随拍现场", color = CueColors.OnInkPrimary) }
                }
            }
        }
        return
    }

    val orderedClips = state.clips.sortedBy { it.timelineOrder }
    val includedCount = orderedClips.count { it.includeInEdit }
    val previewClip = orderedClips.firstOrNull { it.id == state.selectedPreviewClipId }
        ?: orderedClips.firstOrNull { it.includeInEdit }
        ?: orderedClips.firstOrNull()
    val activeStyle = NarrativeStyle.fromNameSafe(project.narrativeStyle)
    val activeBgm = BgmTrack.fromNameSafe(project.bgmTrack)
    val activeLut = ColorLutPreset.fromNameSafe(project.colorLut)
    val activeAspect = ExportAspectRatio.fromNameSafe(project.aspectRatio)
    val activeScope = SharingScope.fromNameSafe(project.sharingScope)
    val activeSubtitleStyle = SubtitleStylePreset.fromNameSafe(project.subtitleStyle)
    // 待核对口径：待裁决冲突恒需处理；已标为无法判断的裁决项不再阻塞导出门禁，但也不计为已核对。
    val pendingConflictCount = state.factChecks.count {
        FactConflictState.fromNameSafe(it.conflictState) == FactConflictState.PENDING
    }
    val unverifiedCount = state.factChecks.count {
        FactConflictEngine.needsReview(it.verified, FactConflictState.fromNameSafe(it.conflictState))
    }
    val motionsByClip = remember(state.motionOverlays) { state.motionOverlays.groupBy { it.clipId } }
    val sfxByClip = remember(state.sfxEvents) { state.sfxEvents.groupBy { it.clipId } }
    val cuesByClip = remember(state.subtitleCues) {
        state.subtitleCues.groupBy { it.clipId }.mapValues { (_, list) -> list.sortedBy { it.startMs } }
    }
    val rawRedactionsByClip = remember(state.clips) {
        state.clips.associate { it.id to ManualRedactionCodec.decode(it.manualRedactRegionsJson) }
    }
    // 预览实际生效的脱敏框：敏感信息总开关关闭时剔除自动敏感框，手动 / 模板框始终保留（与导出同一规则）
    val redactionsByClip = remember(rawRedactionsByClip, state.vlmConfig.sensitiveRedactionEnabled) {
        rawRedactionsByClip.mapValues { (_, list) ->
            SensitiveRedactionRules.regionsForRender(list, state.vlmConfig.sensitiveRedactionEnabled)
        }
    }

    val quickDirectives = remember {
        listOf(
            "口播精剪+双语字幕+动效音效",
            "去停顿+中英字幕",
            "加标题动效与弹出音效",
            "加AI配音并压到15秒卡点"
        )
    }

    fun launchSafeCustomBgmPicker() {
        if (PrivacyConsentStore.hasConsented(context, PrivacyAccessType.AUDIO_PICKER)) {
            customBgmLauncher.launch(arrayOf("audio/*"))
        } else {
            session.pendingPrivacyType = PrivacyAccessType.AUDIO_PICKER
        }
    }

    fun triggerExportWithGate() {
        if (includedCount <= 0 || state.exportStatus is ExportStatus.Running || state.batchExport.isActive) return
        if (!PrivacyConsentStore.hasConsented(context, PrivacyAccessType.GALLERY_EXPORT)) {
            session.pendingPrivacyIsBatch = false
            session.pendingPrivacyType = PrivacyAccessType.GALLERY_EXPORT
            return
        }
        if (unverifiedCount > 0 && activeScope.requireFactGate) {
            session.pendingGateIsBatch = false
            session.showUnverifiedGate = true
        } else {
            actions.onExportMp4(session.burnOverlaysOnExport)
        }
    }

    // 批量导出与单画幅导出共用同一套门禁：先隐私同意（相册写入），再按分享范围执行事实核对门禁
    fun triggerBatchExportWithGate() {
        if (includedCount <= 0 || state.exportStatus is ExportStatus.Running || state.batchExport.isActive) return
        val selected = BatchExportLogic.normalizeSelection(session.batchSelectedAspects)
        if (selected.isEmpty()) return
        if (!PrivacyConsentStore.hasConsented(context, PrivacyAccessType.GALLERY_EXPORT)) {
            session.pendingPrivacyIsBatch = true
            session.pendingPrivacyType = PrivacyAccessType.GALLERY_EXPORT
            return
        }
        if (unverifiedCount > 0 && activeScope.requireFactGate) {
            session.pendingGateIsBatch = true
            session.showUnverifiedGate = true
        } else {
            actions.onStartBatchExport(selected, session.burnOverlaysOnExport)
        }
    }

    session.pendingPrivacyType?.let { pType ->
        PrivacyAccessConsentDialog(
            type = pType,
            onAllow = {
                PrivacyConsentStore.recordConsent(context, pType)
                session.pendingPrivacyType = null
                when (pType) {
                    PrivacyAccessType.AUDIO_PICKER -> customBgmLauncher.launch(arrayOf("audio/*"))
                    PrivacyAccessType.GALLERY_EXPORT -> {
                        if (session.pendingPrivacyIsBatch) triggerBatchExportWithGate() else triggerExportWithGate()
                    }
                    else -> Unit
                }
            },
            onDeny = {
                session.pendingPrivacyType = null
                session.pendingPrivacyIsBatch = false
            }
        )
    }

    val derived = EditStudioDerivedContext(
        project = project,
        orderedClips = orderedClips,
        includedCount = includedCount,
        previewClip = previewClip,
        activeStyle = activeStyle,
        activeBgm = activeBgm,
        activeLut = activeLut,
        activeAspect = activeAspect,
        activeScope = activeScope,
        activeSubtitleStyle = activeSubtitleStyle,
        unverifiedCount = unverifiedCount,
        pendingConflictCount = pendingConflictCount,
        motionsByClip = motionsByClip,
        sfxByClip = sfxByClip,
        cuesByClip = cuesByClip,
        redactionsByClip = redactionsByClip,
        rawRedactionsByClip = rawRedactionsByClip,
        quickDirectives = quickDirectives,
        launchSafeCustomBgmPicker = ::launchSafeCustomBgmPicker,
        triggerExportWithGate = ::triggerExportWithGate,
        triggerBatchExportWithGate = ::triggerBatchExportWithGate
    )

    if (state.isTablet) {
        EditStudioTabletWorkspace(
            state = state,
            actions = actions,
            session = session,
            derived = derived
        )
    } else {
        EditStudioPhoneWorkspace(
            state = state,
            actions = actions,
            session = session,
            derived = derived
        )
    }

    EditStudioDialogs(
        state = state,
        actions = actions,
        session = session,
        derived = derived
    )
}

@Composable
private fun EditStudioTabletWorkspace(
    state: EditStudioUiState,
    actions: EditStudioActions,
    session: EditStudioSessionState,
    derived: EditStudioDerivedContext
) {
    val context = LocalContext.current
    val project = derived.project
    val orderedClips = derived.orderedClips
    val previewClip = derived.previewClip

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(CueColors.BgCanvas)
            .statusBarsPadding()
            .padding(horizontal = 20.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        EditStudioTopBar(
            projectTitle = project.title,
            includedCount = derived.includedCount,
            onOpenLanRelay = actions.onOpenLanRelay,
            onGoCamera = actions.onGoCamera,
            onTriggerExport = derived.triggerExportWithGate,
            onOpenAiTransparency = actions.onOpenAiTransparency
        )

        Row(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Column(
                modifier = Modifier
                    .weight(1.45f)
                    .fillMaxHeight(),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    VideoClipPreviewPlayer(
                        clip = previewClip,
                        playlistClips = orderedClips,
                        motionOverlays = state.motionOverlays,
                        subtitleCues = state.subtitleCues,
                        sfxEvents = state.sfxEvents,
                        bgmTrack = derived.activeBgm,
                        customBgmPath = project.customBgmPath,
                        colorLut = derived.activeLut,
                        aspectRatio = derived.activeAspect,
                        blurPasserbyFaces = project.blurPasserbyFaces,
                        aiDisclosureEnabled = state.vlmConfig.aiDisclosureEnabled,
                        showSequenceToggle = true,
                        defaultFullSequence = true,
                        fillParentHeight = true,
                        subtitleStyle = derived.activeSubtitleStyle,
                        previewRevision = state.previewRevision,
                        // 打开版本 A/B 对比弹窗时挂起并静音主监视器，保证同一时刻只有对比视图内的选定一侧有声
                        muted = session.showVersionCompare,
                        suspendPlayback = session.showVersionCompare,
                        voiceEnhanceDspEnabled = state.vlmConfig.voiceEnhanceDspEnabled,
                        externalSeekRequest = session.seekRequest,
                        externalPlayPauseToggleTick = session.playPauseToggleTick,
                        onActiveClipChanged = { activeId -> actions.onSelectPreviewClip(activeId) },
                        onGlobalPositionChanged = { g, t, cid, local, playing ->
                            session.nleGlobalPosMs = g
                            session.nleTotalDurMs = t
                            session.nleActiveClipId = cid
                            session.nleClipLocalSourceMs = local
                            session.nleIsPlaying = playing
                        },
                        onToggleFaceExempt = actions.onToggleFaceExempt,
                        manualRedactionsByClip = derived.redactionsByClip,
                        redactionEditMode = session.redactionEditMode,
                        redactionEffect = session.redactionEffect,
                        redactionRange = if (session.redactionTimeScope == RedactionTimeScope.RANGE) {
                            session.redactionRangeMs
                        } else {
                            0L to 0L
                        },
                        onAddManualRedactionRegion = actions.onAddManualRedactionRegion,
                        onRemoveManualRedactionRegion = actions.onRemoveManualRedactionRegion,
                        templateCategory = if (session.redactionEditMode) session.templateCategory else null,
                        onTemplatePlaced = { session.templateCategory = null }
                    )
                }

                ManualRedactionEditSection(state = state, actions = actions, session = session, derived = derived)

                if (state.isCreatingCreativeClip) {
                    StudioPill(onClick = {}, containerColor = CueColors.TintLavenderSoft, horizontalPadding = 12.dp, verticalPadding = 4.dp) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(CueLineIcons.AiTune, contentDescription = null, tint = Color(0xFF7C3AED), modifier = Modifier.size(13.dp))
                            Spacer(Modifier.width(5.dp))
                            Text("正在端侧渲染风格化动态定格卡...", fontSize = 11.sp, color = Color(0xFF7C3AED), fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(CueColors.SurfaceMuted)
                        .padding(3.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    listOf("AI 助手", "版本/调色", "核对/导出").forEachIndexed { idx, tabTitle ->
                        val selected = session.tabletInspectorTab == idx
                        StudioPill(
                            onClick = { session.tabletInspectorTab = idx },
                            modifier = Modifier
                                .weight(1f)
                                .height(34.dp),
                            containerColor = if (selected) CueColors.CardSurface else Color.Transparent,
                            horizontalPadding = 8.dp,
                            verticalPadding = 0.dp,
                            cornerRadius = 9.dp
                        ) {
                            Text(
                                text = tabTitle,
                                fontSize = 11.sp,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                color = if (selected) CueColors.InkPrimary else CueColors.InkSecondary,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                }

                LazyColumn(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentPadding = PaddingValues(bottom = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    when (session.tabletInspectorTab) {
                        0 -> {
                            item {
                                OpenFilmCompactAiCard(
                                    editPrompt = session.editPrompt,
                                    onEditPromptChange = { session.editPrompt = it },
                                    quickDirectives = derived.quickDirectives,
                                    vlmConfig = state.vlmConfig,
                                    selectedClip = previewClip,
                                    targetPointClipOnly = session.targetPointClipOnly,
                                    onTogglePointClipOnly = { session.targetPointClipOnly = it },
                                    chatMessages = state.agentChatMessages,
                                    canUndo = state.canUndo,
                                    clipsNotEmpty = state.clips.isNotEmpty(),
                                    isPlanning = state.isPlanning,
                                    planSummaryNote = state.planSummaryNote,
                                    edgeNarrativeDraft = state.edgeNarrativeDraft,
                                    onUndoCut = actions.onUndoCut,
                                    onAutoTrimAll = actions.onAutoTrimAll,
                                    onClearChat = actions.onClearAgentChat,
                                    onRunEdit = {
                                        val tid = if (session.targetPointClipOnly) previewClip?.id else null
                                        val ph = if (session.targetPointClipOnly) session.nleClipLocalSourceMs else null
                                        actions.onRunAgentEdit(session.editPrompt, tid, ph)
                                    }
                                )
                            }
                            if (state.agentToolSteps.isNotEmpty()) {
                                item {
                                    EditToolStepsCard(
                                        steps = state.agentToolSteps,
                                        expanded = session.stepsExpanded,
                                        onToggleExpand = { session.stepsExpanded = !session.stepsExpanded }
                                    )
                                }
                            }
                            state.lastCutDiff?.let { diff ->
                                item {
                                    EditCutDiffCard(
                                        diff = diff,
                                        canUndo = state.canUndo,
                                        onUndoCut = actions.onUndoCut,
                                        onDismissDiff = actions.onDismissDiff
                                    )
                                }
                            }
                        }

                        1 -> {
                            state.calibrationMessage?.let { message ->
                                item { EditCalibrationMessageCard(message) }
                            }
                            state.gapReport?.let { report ->
                                item {
                                    EditGapReportCard(
                                        report = report,
                                        onOpenReport = actions.onOpenGapReport,
                                        onShootFirstGap = {
                                            report.missingItems.firstOrNull()?.let { actions.onShootGapSlot(it.slotId) }
                                        },
                                        onCalibrateHint = actions.onCalibrateGapHint
                                    )
                                }
                            }
                            item {
                                EditSensitiveRedactionSection(state = state, actions = actions, session = session, derived = derived)
                            }
                            item {
                                EditDirectorNotesSection(state = state, actions = actions, session = session)
                            }
                            item {
                                EditMulticamSection(state = state, actions = actions)
                            }
                            item {
                                BestTakeCard(
                                    report = state.bestTakeReport,
                                    onApplySlimming = actions.onApplyBestTakeSlimming,
                                    onPickTake = actions.onPickBestTake
                                )
                            }
                            item {
                                UndoRedoHistoryBar(
                                    canUndo = state.canUndo,
                                    canRedo = state.canRedo,
                                    undoCount = state.undoCount,
                                    redoCount = state.redoCount,
                                    entries = state.historySummaries,
                                    onUndo = actions.onUndoCut,
                                    onRedo = actions.onRedoCut,
                                    onJumpToIndex = actions.onJumpHistory
                                )
                            }
                            item {
                                JumpCutCard(
                                    summary = state.jumpCutSummary,
                                    isAnalyzing = state.isAnalyzingJumpCut,
                                    onAnalyzeAndApply = actions.onRunJumpCut
                                )
                            }
                            item {
                                SmartReframeCard(
                                    activeMode = state.reframeMode,
                                    summaryText = state.reframeSummary,
                                    onSelectMode = actions.onSelectReframeMode
                                )
                            }
                            item {
                                val pacingReport = remember(state.clips) { PacingCurveEngine.analyze(state.clips) }
                                PacingCurveCard(
                                    report = pacingReport,
                                    onJumpToClip = { cid -> actions.onSelectPreviewClip(cid) },
                                    onApplyFix = { valley ->
                                        actions.onSelectPreviewClip(valley.clipId)
                                        val target = state.clips.firstOrNull { it.id == valley.clipId } ?: return@PacingCurveCard
                                        when (valley.suggestedAction) {
                                            PacingFixAction.SPEED_UP_125 -> if (!target.userLocked) {
                                                actions.onUpdateClipSpeed(target.id, 1.25f)
                                            }
                                            PacingFixAction.TRIM_TAIL -> if (!target.userLocked) {
                                                val rawEnd = if (target.trimEndMs > target.trimStartMs) target.trimEndMs else target.durationMs
                                                val newSpan = ((rawEnd - target.trimStartMs) * 0.80f).toLong().coerceAtLeast(1500L)
                                                val newEnd = (target.trimStartMs + newSpan).coerceAtMost(target.durationMs)
                                                actions.onUpdateTrim(target.id, target.trimStartMs, newEnd)
                                            }
                                            PacingFixAction.JUMP_TO_CLIP -> Unit
                                        }
                                    }
                                )
                            }
                            item {
                                val captionCandidates = remember(state.factChecks, state.clips) {
                                    ContextCaptionEngine.extractCandidates(state.factChecks, state.clips, maxCount = 3)
                                }
                                ContextCaptionCard(
                                    candidates = captionCandidates,
                                    onInsertOverlay = { cand ->
                                        actions.onAddMotionOverlay(
                                            cand.clipId,
                                            MotionType.QUOTE_CARD,
                                            "${cand.titleZh} · ${cand.subtitleEn}"
                                        )
                                    }
                                )
                            }
                            item {
                                val actionCutReport = remember(state.clips) { ActionCutEngine.analyze(state.clips) }
                                ActionCutCard(
                                    report = actionCutReport,
                                    onJumpToClip = { cid -> actions.onSelectPreviewClip(cid) },
                                    onApplyPairCut = { pair ->
                                        val byId = state.clips.associateBy { it.id }
                                        pair.suggestedFromTrimEndMs?.let { newEnd ->
                                            byId[pair.fromClipId]?.let { c -> actions.onUpdateTrim(c.id, c.trimStartMs, newEnd) }
                                        }
                                        pair.suggestedToTrimStartMs?.let { newStart ->
                                            byId[pair.toClipId]?.let { c ->
                                                val end = if (c.trimEndMs > c.trimStartMs) c.trimEndMs else c.durationMs
                                                actions.onUpdateTrim(c.id, newStart, end)
                                            }
                                        }
                                    },
                                    onApplyAllCuts = { pairs ->
                                        val byId = state.clips.associateBy { it.id }
                                        pairs.forEach { pair ->
                                            pair.suggestedFromTrimEndMs?.let { newEnd ->
                                                byId[pair.fromClipId]?.let { c -> actions.onUpdateTrim(c.id, c.trimStartMs, newEnd) }
                                            }
                                            pair.suggestedToTrimStartMs?.let { newStart ->
                                                byId[pair.toClipId]?.let { c ->
                                                    val end = if (c.trimEndMs > c.trimStartMs) c.trimEndMs else c.durationMs
                                                    actions.onUpdateTrim(c.id, newStart, end)
                                                }
                                            }
                                        }
                                    }
                                )
                            }
                            item {
                                val qaReport = remember(
                                    state.project,
                                    state.clips,
                                    state.factChecks,
                                    state.vlmConfig.sensitiveRedactionEnabled,
                                    state.vlmConfig.aiDisclosureEnabled,
                                    state.reframeMode
                                ) {
                                    PrePublishQaEngine.evaluate(
                                        project = state.project,
                                        clips = state.clips,
                                        facts = state.factChecks,
                                        sensitiveRedactionEnabled = state.vlmConfig.sensitiveRedactionEnabled,
                                        aiDisclosureEnabled = state.vlmConfig.aiDisclosureEnabled,
                                        reframeModeName = state.reframeMode.name
                                    )
                                }
                                PrePublishQaCard(
                                    report = qaReport,
                                    onJumpToClip = { cid -> actions.onSelectPreviewClip(cid) }
                                )
                            }
                            item {
                                BrandingAndAmbienceCard(
                                    brandingConfig = state.brandingConfig,
                                    activeAmbience = state.activeAmbience,
                                    onUpdateBranding = actions.onUpdateBranding,
                                    onSelectAmbience = actions.onSelectAmbience,
                                    onOpenCoverStudio = { session.showCoverStudioDialog = true }
                                )
                            }
                            item {
                                RecipePresetCard(
                                    presets = state.recipePresets,
                                    onApplyPreset = actions.onApplyRecipePreset,
                                    onSaveCurrentAsPreset = actions.onSaveCurrentPreset
                                )
                            }
                            item {
                                CueTonalButton(
                                    text = "故事稿重排 · J/L-Cut 与四幕配乐",
                                    onClick = { session.showStoryDocDialog = true },
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                            if (!state.storyDocMessage.isNullOrBlank()) {
                                item {
                                    CueStatusBanner(
                                        message = state.storyDocMessage,
                                        status = CueStatus.INFO,
                                        actionLabel = "知道了",
                                        onAction = actions.onDismissStoryDocMessage
                                    )
                                }
                            }
                            item {
                                PerspectiveCoStoryCard(
                                    clips = state.clips,
                                    contributors = state.contributors,
                                    isDeriving = state.isDerivingPerspectives,
                                    message = state.perspectiveMessage,
                                    onUpdateClipContributor = actions.onUpdateClipContributor,
                                    onAssignAlternatingTags = actions.onAssignAlternatingCompanionTags,
                                    onDerivePerspectives = actions.onDerivePerspectives,
                                    onOpenCompare = { session.showVersionCompare = true },
                                    onDismissMessage = actions.onDismissPerspectiveMessage
                                )
                            }
                            item {
                                EditSoundHighlightSection(state = state, actions = actions, session = session)
                            }
                            item {
                                EditChapterSection(state = state, actions = actions, session = session)
                            }
                            item {
                                StyleDnaCard(
                                    profile = state.styleDnaProfile,
                                    appliedBanner = state.styleDnaAppliedBanner,
                                    onUpdateOverrides = actions.onUpdateStyleDnaOverrides,
                                    onClear = actions.onClearStyleDna,
                                    onApplyToProject = actions.onApplyStyleDnaToProject,
                                    onRevertBanner = actions.onRevertStyleDnaForProject,
                                    compact = true
                                )
                            }
                            item {
                                TimelineVersionBar(
                                    activeVersionName = project.activeVersionName,
                                    versions = state.timelineVersions,
                                    isPlanning = state.isPlanning,
                                    onSwitchVersion = actions.onSwitchVersion,
                                    onGenerateAudienceVersion = actions.onGenerateAudienceVersion,
                                    onDeleteVersion = actions.onDeleteVersion,
                                    onOpenCompare = { session.showVersionCompare = true }
                                )
                            }
                            item {
                                StyleBgmLutCard(
                                    activeStyle = derived.activeStyle,
                                    activeBgm = derived.activeBgm,
                                    customBgmName = project.customBgmName,
                                    customBgmBpm = project.customBgmBpm,
                                    activeLut = derived.activeLut,
                                    activeSubtitleStyle = derived.activeSubtitleStyle,
                                    targetDurationSec = project.targetDurationSec,
                                    onChangeStyle = actions.onChangeStyle,
                                    onChangeTargetDuration = actions.onChangeTargetDuration,
                                    onChangeBgm = actions.onChangeBgm,
                                    onPickCustomBgm = derived.launchSafeCustomBgmPicker,
                                    onClearCustomBgm = actions.onClearCustomBgm,
                                    onChangeLut = actions.onChangeLut,
                                    onChangeSubtitleStyle = actions.onChangeSubtitleStyle
                                )
                            }
                            item {
                                Text(
                                    text = "片段详情列表 (${derived.includedCount}/${orderedClips.size})",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = CueColors.InkPrimary
                                )
                            }
                            if (orderedClips.isEmpty()) {
                                item { EditEmptyClipsCard(onGoCamera = actions.onGoCamera) }
                            } else {
                                itemsIndexed(orderedClips, key = { _, c -> c.id }) { index, clip ->
                                    EditTimelineClipCard(
                                        index = index,
                                        totalCount = orderedClips.size,
                                        clip = clip,
                                        isPreviewing = previewClip?.id == clip.id,
                                        clipMotions = derived.motionsByClip[clip.id].orEmpty(),
                                        clipSfx = derived.sfxByClip[clip.id].orEmpty(),
                                        clipCues = derived.cuesByClip[clip.id].orEmpty(),
                                        clipSoundHighlights = state.soundHighlight.visibleTimelineHighlights
                                            .filter { it.clipId == clip.id }.map { it.event },
                                        manualRegionCount = derived.redactionsByClip[clip.id]?.size ?: 0,
                                        isTrimExpanded = session.expandedTrimClipId == clip.id,
                                        onSelectPreview = { actions.onSelectPreviewClip(clip.id) },
                                        onToggleInclude = { inc -> actions.onToggleInclude(clip.id, inc) },
                                        onDeleteMotionOverlay = actions.onDeleteMotionOverlay,
                                        onDeleteSfxEvent = actions.onDeleteSfxEvent,
                                        onToggleTrimExpand = {
                                            session.expandedTrimClipId = if (session.expandedTrimClipId == clip.id) null else clip.id
                                        },
                                        onMoveOrder = { delta -> actions.onMoveOrder(clip.id, delta) },
                                        onOpenWordTranscript = { actions.onOpenWordTranscript(clip) },
                                        onEditSubtitle = { session.editingClip = clip },
                                        onCalibrateLabels = { session.calibratingClip = clip },
                                        onDeleteClip = { actions.onDeleteClip(clip.id) },
                                        onManualRedaction = {
                                            actions.onSelectPreviewClip(clip.id)
                                            session.redactionEditMode = true
                                        },
                                        onUpdateTrim = { s, e -> actions.onUpdateTrim(clip.id, s, e) }
                                    )
                                }
                            }
                        }

                        else -> {
                            item {
                                EditFactCheckCard(
                                    factChecks = state.factChecks,
                                    unverifiedCount = derived.unverifiedCount,
                                    orderedClips = orderedClips,
                                    onUpdateFactCheck = actions.onUpdateFactCheck,
                                    onAdjudicateFact = actions.onAdjudicateFactCheck,
                                    onReviewFactSource = { fact, requestedClipId ->
                                        session.reviewingFactId = fact.id
                                        session.reviewingClipId = requestedClipId ?: fact.sourceClipId ?: fact.conflictVisualClipId
                                    },
                                    onEditFact = { session.editingFact = it }
                                )
                            }
                            item {
                                EditExportDockCard(
                                    burnOverlaysOnExport = session.burnOverlaysOnExport,
                                    onToggleBurnOverlays = { session.burnOverlaysOnExport = it },
                                    blurPasserbyFaces = project.blurPasserbyFaces,
                                    onToggleBlurPasserby = actions.onToggleBlurPasserby,
                                    aiDisclosureEnabled = state.vlmConfig.aiDisclosureEnabled,
                                    onToggleDisclosure = actions.onToggleDisclosure,
                                    voiceEnhanceDspEnabled = state.vlmConfig.voiceEnhanceDspEnabled,
                                    onToggleVoiceEnhanceDsp = actions.onToggleVoiceEnhanceDsp,
                                    includedCount = derived.includedCount,
                                    activeBgm = derived.activeBgm,
                                    activeLut = derived.activeLut,
                                    activeAspect = derived.activeAspect,
                                    activeScope = derived.activeScope,
                                    onChangeAspectRatio = actions.onChangeAspectRatio,
                                    onChangeSharingScope = actions.onChangeSharingScope,
                                    onOpenRightsReceipt = actions.onOpenRightsReceipt,
                                    onOpenAiTransparency = actions.onOpenAiTransparency,
                                    onOpenCreationReceipt = actions.onOpenCreationReceipt,
                                    sfxCount = state.sfxEvents.size,
                                    motionCount = state.motionOverlays.size,
                                    exportStatus = state.exportStatus,
                                    subtitleExportPath = state.subtitleExportPath,
                                    otioExportPath = state.otioExportPath,
                                    lastExportPath = project.lastExportPath,
                                    onTriggerExport = derived.triggerExportWithGate,
                                    batchExport = state.batchExport,
                                    batchSelectedAspects = session.batchSelectedAspects,
                                    onToggleBatchAspect = { ratio ->
                                        if (ratio in session.batchSelectedAspects) {
                                            session.batchSelectedAspects.remove(ratio)
                                        } else {
                                            session.batchSelectedAspects.add(ratio)
                                        }
                                    },
                                    onTriggerBatchExport = derived.triggerBatchExportWithGate,
                                    onSkipFailedBatchItem = actions.onSkipFailedBatchItem,
                                    onRetryFailedBatchItem = actions.onRetryFailedBatchItem,
                                    onRetryUnfinishedBatchItems = actions.onRetryUnfinishedBatchItems,
                                    onDismissBatchExport = actions.onDismissBatchExport,
                                    onOpenShareReview = {
                                        actions.onOpenShareReview()
                                        session.showShareReview = true
                                    },
                                    onExportSubtitle = actions.onExportSubtitle,
                                    onExportOtioProject = { actions.onExportOtioProject(session.includeChaptersInOtio) },
                                    chapterCount = state.chapters.chapters.size,
                                    includeChaptersInOtio = session.includeChaptersInOtio,
                                    onOpenPublishPack = {
                                        actions.onOpenPublishPack()
                                        session.showPublishPack = true
                                    },
                                    onOpenFeedback = actions.onOpenFeedbackPanel,
                                    onShareSubtitle = { path ->
                                        val mime = if (path.endsWith(".ass")) "text/plain" else "application/x-subrip"
                                        actions.onShareFile(path, mime)?.let { intent ->
                                            runCatching { context.startActivity(Intent.createChooser(intent, "分享双语字幕文件")) }
                                        }
                                    },
                                    onOpenMedia = { path, share ->
                                        actions.onCreateMediaIntent(path, share)?.let { intent ->
                                            runCatching {
                                                if (share) {
                                                    context.startActivity(Intent.createChooser(intent, "分享 CueLens 成片"))
                                                } else {
                                                    context.startActivity(intent)
                                                }
                                            }
                                        }
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }

        NleTimelineEditor(
            state = NleTimelineState(
                clips = orderedClips,
                selectedClipId = previewClip?.id,
                subtitleCues = state.subtitleCues,
                motionOverlays = state.motionOverlays,
                sfxEvents = state.sfxEvents,
                bgmTrack = derived.activeBgm,
                customBgmName = project.customBgmName,
                customBgmBpm = project.customBgmBpm,
                customBgmBeatsJson = project.customBgmBeatsJson,
                aspectRatio = derived.activeAspect,
                globalPosMs = session.nleGlobalPosMs,
                totalDurationMs = session.nleTotalDurMs,
                activeClipId = session.nleActiveClipId,
                clipLocalSourceMs = session.nleClipLocalSourceMs,
                isPlaying = session.nleIsPlaying,
                canUndo = state.canUndo,
                isExpandedLayout = true,
                chapters = state.chapters.chapters,
                soundHighlights = state.soundHighlight.visibleTimelineHighlights
            ),
            actions = NleTimelineActions(
                onTogglePlayPause = { session.playPauseToggleTick++ },
                onSeekGlobalMs = { targetMs ->
                    session.seekSeq++
                    session.seekRequest = session.seekSeq to targetMs
                },
                onSelectClip = { cid -> actions.onSelectPreviewClip(cid) },
                onUndo = actions.onUndoCut,
                onSplitClipAt = actions.onSplitClipAt,
                onUpdateTrim = actions.onUpdateTrim,
                onUpdateSpeed = actions.onUpdateClipSpeed,
                onUpdateVolume = actions.onUpdateClipVolume,
                onUpdateTransition = actions.onUpdateClipTransition,
                onChangeAspectRatio = actions.onChangeAspectRatio,
                onMoveOrder = actions.onMoveOrder,
                onToggleInclude = actions.onToggleInclude,
                onDeleteClip = actions.onDeleteClip,
                onEditSubtitle = { c -> session.editingClip = c },
                onOpenWordTranscript = actions.onOpenWordTranscript,
                onAddMotionOverlay = actions.onAddMotionOverlay,
                onAddSfxEvent = actions.onAddSfxEvent,
                onCreateStylizedCard = actions.onCreateStylizedCard,
                onDeleteMotionOverlay = actions.onDeleteMotionOverlay,
                onDeleteSfxEvent = actions.onDeleteSfxEvent,
                onToggleUserLock = actions.onToggleClipUserLock,
                onUpdateColorAdjust = actions.onUpdateClipColor,
                onUpdateTransform = actions.onUpdateClipTransform,
                onUpdateKenBurns = actions.onUpdateClipKenBurns,
                onUpdateAudioFades = actions.onUpdateClipAudioFades,
                onDuplicateClip = actions.onDuplicateClip,
                onFreezeFrameAt = { clip, timeMs -> actions.onCreateStylizedCard(clip, timeMs, CreativeFrameStyle.ORIGINAL) },
                onAutoBeatSnap = actions.onAutoBeatSnap,
                onResetClipEdits = actions.onResetClipEdits
            )
        )
    }
}

@Composable
private fun EditStudioPhoneWorkspace(
    state: EditStudioUiState,
    actions: EditStudioActions,
    session: EditStudioSessionState,
    derived: EditStudioDerivedContext
) {
    val context = LocalContext.current
    val project = derived.project
    val orderedClips = derived.orderedClips
    val previewClip = derived.previewClip

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(CueColors.BgCanvas)
            .statusBarsPadding()
    ) {
        Column(
            modifier = Modifier
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            EditStudioTopBar(
                projectTitle = project.title,
                includedCount = derived.includedCount,
                onOpenLanRelay = actions.onOpenLanRelay,
                onGoCamera = actions.onGoCamera,
                onTriggerExport = derived.triggerExportWithGate,
                onOpenAiTransparency = actions.onOpenAiTransparency,
                transparencyLabel = "说明"
            )

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(216.dp)
            ) {
                VideoClipPreviewPlayer(
                    clip = previewClip,
                    playlistClips = orderedClips,
                    motionOverlays = state.motionOverlays,
                    subtitleCues = state.subtitleCues,
                    sfxEvents = state.sfxEvents,
                    bgmTrack = derived.activeBgm,
                    customBgmPath = project.customBgmPath,
                    colorLut = derived.activeLut,
                    aspectRatio = derived.activeAspect,
                    blurPasserbyFaces = project.blurPasserbyFaces,
                    aiDisclosureEnabled = state.vlmConfig.aiDisclosureEnabled,
                    showSequenceToggle = true,
                    defaultFullSequence = true,
                    fillParentHeight = true,
                    subtitleStyle = derived.activeSubtitleStyle,
                    previewRevision = state.previewRevision,
                    // 打开版本 A/B 对比弹窗时挂起并静音主监视器，保证同一时刻只有对比视图内的选定一侧有声
                    muted = session.showVersionCompare,
                    suspendPlayback = session.showVersionCompare,
                    voiceEnhanceDspEnabled = state.vlmConfig.voiceEnhanceDspEnabled,
                    externalSeekRequest = session.seekRequest,
                    externalPlayPauseToggleTick = session.playPauseToggleTick,
                    onActiveClipChanged = { activeId -> actions.onSelectPreviewClip(activeId) },
                    onGlobalPositionChanged = { g, t, cid, local, playing ->
                        session.nleGlobalPosMs = g
                        session.nleTotalDurMs = t
                        session.nleActiveClipId = cid
                        session.nleClipLocalSourceMs = local
                        session.nleIsPlaying = playing
                    },
                    onToggleFaceExempt = actions.onToggleFaceExempt,
                    manualRedactionsByClip = derived.redactionsByClip,
                    redactionEditMode = session.redactionEditMode,
                    redactionEffect = session.redactionEffect,
                    redactionRange = if (session.redactionTimeScope == RedactionTimeScope.RANGE) {
                        session.redactionRangeMs
                    } else {
                        0L to 0L
                    },
                    onAddManualRedactionRegion = actions.onAddManualRedactionRegion,
                    onRemoveManualRedactionRegion = actions.onRemoveManualRedactionRegion,
                    templateCategory = if (session.redactionEditMode) session.templateCategory else null,
                    onTemplatePlaced = { session.templateCategory = null }
                )
            }

            ManualRedactionEditSection(state = state, actions = actions, session = session, derived = derived)

            if (state.isCreatingCreativeClip) {
                StudioPill(onClick = {}, containerColor = CueColors.TintLavenderSoft, horizontalPadding = 12.dp, verticalPadding = 5.dp) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(CueLineIcons.AiTune, contentDescription = null, tint = Color(0xFF7C3AED), modifier = Modifier.size(13.dp))
                        Spacer(Modifier.width(5.dp))
                        Text("正在端侧渲染风格化动态定格卡...", fontSize = 11.sp, color = Color(0xFF7C3AED), fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }

        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            contentPadding = PaddingValues(top = 4.dp, bottom = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            when (session.phoneBottomTab) {
                0 -> {
                    state.calibrationMessage?.let { message ->
                        item { EditCalibrationMessageCard(message) }
                    }
                    state.gapReport?.let { report ->
                        item {
                            EditGapReportCard(
                                report = report,
                                onOpenReport = actions.onOpenGapReport,
                                onShootFirstGap = {
                                    report.missingItems.firstOrNull()?.let { actions.onShootGapSlot(it.slotId) }
                                },
                                onCalibrateHint = actions.onCalibrateGapHint
                            )
                        }
                    }
                    item {
                        EditSensitiveRedactionSection(state = state, actions = actions, session = session, derived = derived)
                    }
                    item {
                        EditDirectorNotesSection(state = state, actions = actions, session = session)
                    }
                    item {
                        NleTimelineEditor(
                            state = NleTimelineState(
                                clips = orderedClips,
                                selectedClipId = previewClip?.id,
                                subtitleCues = state.subtitleCues,
                                motionOverlays = state.motionOverlays,
                                sfxEvents = state.sfxEvents,
                                bgmTrack = derived.activeBgm,
                                customBgmName = project.customBgmName,
                                customBgmBpm = project.customBgmBpm,
                                customBgmBeatsJson = project.customBgmBeatsJson,
                                aspectRatio = derived.activeAspect,
                                globalPosMs = session.nleGlobalPosMs,
                                totalDurationMs = session.nleTotalDurMs,
                                activeClipId = session.nleActiveClipId,
                                clipLocalSourceMs = session.nleClipLocalSourceMs,
                                isPlaying = session.nleIsPlaying,
                                canUndo = state.canUndo,
                                isExpandedLayout = true,
                                chapters = state.chapters.chapters,
                                soundHighlights = state.soundHighlight.visibleTimelineHighlights
                            ),
                            actions = NleTimelineActions(
                                onTogglePlayPause = { session.playPauseToggleTick++ },
                                onSeekGlobalMs = { targetMs ->
                                    session.seekSeq++
                                    session.seekRequest = session.seekSeq to targetMs
                                },
                                onSelectClip = { cid -> actions.onSelectPreviewClip(cid) },
                                onUndo = actions.onUndoCut,
                                onSplitClipAt = actions.onSplitClipAt,
                                onUpdateTrim = actions.onUpdateTrim,
                                onUpdateSpeed = actions.onUpdateClipSpeed,
                                onUpdateVolume = actions.onUpdateClipVolume,
                                onUpdateTransition = actions.onUpdateClipTransition,
                                onChangeAspectRatio = actions.onChangeAspectRatio,
                                onMoveOrder = actions.onMoveOrder,
                                onToggleInclude = actions.onToggleInclude,
                                onDeleteClip = actions.onDeleteClip,
                                onEditSubtitle = { c -> session.editingClip = c },
                                onOpenWordTranscript = actions.onOpenWordTranscript,
                                onAddMotionOverlay = actions.onAddMotionOverlay,
                                onAddSfxEvent = actions.onAddSfxEvent,
                                onCreateStylizedCard = actions.onCreateStylizedCard,
                                onDeleteMotionOverlay = actions.onDeleteMotionOverlay,
                                onDeleteSfxEvent = actions.onDeleteSfxEvent,
                                onToggleUserLock = actions.onToggleClipUserLock,
                                onUpdateColorAdjust = actions.onUpdateClipColor,
                                onUpdateTransform = actions.onUpdateClipTransform,
                                onUpdateKenBurns = actions.onUpdateClipKenBurns,
                                onUpdateAudioFades = actions.onUpdateClipAudioFades,
                                onDuplicateClip = actions.onDuplicateClip,
                                onFreezeFrameAt = { clip, timeMs -> actions.onCreateStylizedCard(clip, timeMs, CreativeFrameStyle.ORIGINAL) },
                                onAutoBeatSnap = actions.onAutoBeatSnap,
                                onResetClipEdits = actions.onResetClipEdits
                            )
                        )
                    }
                    item {
                        EditMulticamSection(state = state, actions = actions)
                    }
                    item {
                        BestTakeCard(
                            report = state.bestTakeReport,
                            onApplySlimming = actions.onApplyBestTakeSlimming,
                            onPickTake = actions.onPickBestTake
                        )
                    }
                    item {
                        UndoRedoHistoryBar(
                            canUndo = state.canUndo,
                            canRedo = state.canRedo,
                            undoCount = state.undoCount,
                            redoCount = state.redoCount,
                            entries = state.historySummaries,
                            onUndo = actions.onUndoCut,
                            onRedo = actions.onRedoCut,
                            onJumpToIndex = actions.onJumpHistory
                        )
                    }
                    item {
                        JumpCutCard(
                            summary = state.jumpCutSummary,
                            isAnalyzing = state.isAnalyzingJumpCut,
                            onAnalyzeAndApply = actions.onRunJumpCut
                        )
                    }
                    item {
                        SmartReframeCard(
                            activeMode = state.reframeMode,
                            summaryText = state.reframeSummary,
                            onSelectMode = actions.onSelectReframeMode
                        )
                    }
                    item {
                        val pacingReport = remember(state.clips) { PacingCurveEngine.analyze(state.clips) }
                        PacingCurveCard(
                            report = pacingReport,
                            onJumpToClip = { cid -> actions.onSelectPreviewClip(cid) },
                            onApplyFix = { valley ->
                                actions.onSelectPreviewClip(valley.clipId)
                                val target = state.clips.firstOrNull { it.id == valley.clipId } ?: return@PacingCurveCard
                                when (valley.suggestedAction) {
                                    PacingFixAction.SPEED_UP_125 -> if (!target.userLocked) {
                                        actions.onUpdateClipSpeed(target.id, 1.25f)
                                    }
                                    PacingFixAction.TRIM_TAIL -> if (!target.userLocked) {
                                        val rawEnd = if (target.trimEndMs > target.trimStartMs) target.trimEndMs else target.durationMs
                                        val newSpan = ((rawEnd - target.trimStartMs) * 0.80f).toLong().coerceAtLeast(1500L)
                                        val newEnd = (target.trimStartMs + newSpan).coerceAtMost(target.durationMs)
                                        actions.onUpdateTrim(target.id, target.trimStartMs, newEnd)
                                    }
                                    PacingFixAction.JUMP_TO_CLIP -> Unit
                                }
                            }
                        )
                    }
                    item {
                        val captionCandidates = remember(state.factChecks, state.clips) {
                            ContextCaptionEngine.extractCandidates(state.factChecks, state.clips, maxCount = 3)
                        }
                        ContextCaptionCard(
                            candidates = captionCandidates,
                            onInsertOverlay = { cand ->
                                actions.onAddMotionOverlay(
                                    cand.clipId,
                                    MotionType.QUOTE_CARD,
                                    "${cand.titleZh} · ${cand.subtitleEn}"
                                )
                            }
                        )
                    }
                    item {
                        val actionCutReport = remember(state.clips) { ActionCutEngine.analyze(state.clips) }
                        ActionCutCard(
                            report = actionCutReport,
                            onJumpToClip = { cid -> actions.onSelectPreviewClip(cid) },
                            onApplyPairCut = { pair ->
                                val byId = state.clips.associateBy { it.id }
                                pair.suggestedFromTrimEndMs?.let { newEnd ->
                                    byId[pair.fromClipId]?.let { c -> actions.onUpdateTrim(c.id, c.trimStartMs, newEnd) }
                                }
                                pair.suggestedToTrimStartMs?.let { newStart ->
                                    byId[pair.toClipId]?.let { c ->
                                        val end = if (c.trimEndMs > c.trimStartMs) c.trimEndMs else c.durationMs
                                        actions.onUpdateTrim(c.id, newStart, end)
                                    }
                                }
                            },
                            onApplyAllCuts = { pairs ->
                                val byId = state.clips.associateBy { it.id }
                                pairs.forEach { pair ->
                                    pair.suggestedFromTrimEndMs?.let { newEnd ->
                                        byId[pair.fromClipId]?.let { c -> actions.onUpdateTrim(c.id, c.trimStartMs, newEnd) }
                                    }
                                    pair.suggestedToTrimStartMs?.let { newStart ->
                                        byId[pair.toClipId]?.let { c ->
                                            val end = if (c.trimEndMs > c.trimStartMs) c.trimEndMs else c.durationMs
                                            actions.onUpdateTrim(c.id, newStart, end)
                                        }
                                    }
                                }
                            }
                        )
                    }
                    item {
                        val qaReport = remember(
                            state.project,
                            state.clips,
                            state.factChecks,
                            state.vlmConfig.sensitiveRedactionEnabled,
                            state.vlmConfig.aiDisclosureEnabled,
                            state.reframeMode
                        ) {
                            PrePublishQaEngine.evaluate(
                                project = state.project,
                                clips = state.clips,
                                facts = state.factChecks,
                                sensitiveRedactionEnabled = state.vlmConfig.sensitiveRedactionEnabled,
                                aiDisclosureEnabled = state.vlmConfig.aiDisclosureEnabled,
                                reframeModeName = state.reframeMode.name
                            )
                        }
                        PrePublishQaCard(
                            report = qaReport,
                            onJumpToClip = { cid -> actions.onSelectPreviewClip(cid) }
                        )
                    }
                    item {
                        BrandingAndAmbienceCard(
                            brandingConfig = state.brandingConfig,
                            activeAmbience = state.activeAmbience,
                            onUpdateBranding = actions.onUpdateBranding,
                            onSelectAmbience = actions.onSelectAmbience,
                            onOpenCoverStudio = { session.showCoverStudioDialog = true }
                        )
                    }
                    item {
                        RecipePresetCard(
                            presets = state.recipePresets,
                            onApplyPreset = actions.onApplyRecipePreset,
                            onSaveCurrentAsPreset = actions.onSaveCurrentPreset
                        )
                    }
                    item {
                        CueTonalButton(
                            text = "故事稿重排 · J/L-Cut 与四幕配乐",
                            onClick = { session.showStoryDocDialog = true },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    if (!state.storyDocMessage.isNullOrBlank()) {
                        item {
                            CueStatusBanner(
                                message = state.storyDocMessage,
                                status = CueStatus.INFO,
                                actionLabel = "知道了",
                                onAction = actions.onDismissStoryDocMessage
                            )
                        }
                    }
                    item {
                        PerspectiveCoStoryCard(
                            clips = state.clips,
                            contributors = state.contributors,
                            isDeriving = state.isDerivingPerspectives,
                            message = state.perspectiveMessage,
                            onUpdateClipContributor = actions.onUpdateClipContributor,
                            onAssignAlternatingTags = actions.onAssignAlternatingCompanionTags,
                            onDerivePerspectives = actions.onDerivePerspectives,
                            onOpenCompare = { session.showVersionCompare = true },
                            onDismissMessage = actions.onDismissPerspectiveMessage
                        )
                    }
                    item {
                        EditSoundHighlightSection(state = state, actions = actions, session = session)
                    }
                    item {
                        EditChapterSection(state = state, actions = actions, session = session)
                    }
                    item {
                        StyleDnaCard(
                            profile = state.styleDnaProfile,
                            appliedBanner = state.styleDnaAppliedBanner,
                            onUpdateOverrides = actions.onUpdateStyleDnaOverrides,
                            onClear = actions.onClearStyleDna,
                            onApplyToProject = actions.onApplyStyleDnaToProject,
                            onRevertBanner = actions.onRevertStyleDnaForProject,
                            compact = true
                        )
                    }
                    item {
                        TimelineVersionBar(
                            activeVersionName = project.activeVersionName,
                            versions = state.timelineVersions,
                            isPlanning = state.isPlanning,
                            onSwitchVersion = actions.onSwitchVersion,
                            onGenerateAudienceVersion = actions.onGenerateAudienceVersion,
                            onDeleteVersion = actions.onDeleteVersion,
                            onOpenCompare = { session.showVersionCompare = true },
                            stanceReport = state.stanceReport,
                            isDerivingStanceVersions = state.isDerivingStanceVersions,
                            stanceVersionMessage = state.stanceVersionMessage,
                            optimizingVersionId = state.optimizingVersionId,
                            hasCloudKey = state.vlmConfig.hasValidKey,
                            onDeriveStanceVersions = actions.onDeriveStanceVersions,
                            onRegenerateAllStanceVersions = actions.onRegenerateAllStanceVersions,
                            onRegenerateStanceVersion = actions.onRegenerateStanceVersion,
                            onOptimizeVersionWithCloud = actions.onOptimizeVersionWithCloud,
                            onRollbackVersionBasis = actions.onRollbackVersionBasis
                        )
                    }
                    item {
                        Text(
                            text = "时间线片段 (${derived.includedCount}/${orderedClips.size})",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = CueColors.InkPrimary
                        )
                    }
                    if (orderedClips.isEmpty()) {
                        item { EditEmptyClipsCard(onGoCamera = actions.onGoCamera) }
                    } else {
                        itemsIndexed(orderedClips, key = { _, c -> c.id }) { index, clip ->
                            EditTimelineClipCard(
                                index = index,
                                totalCount = orderedClips.size,
                                clip = clip,
                                isPreviewing = previewClip?.id == clip.id,
                                clipMotions = derived.motionsByClip[clip.id].orEmpty(),
                                clipSfx = derived.sfxByClip[clip.id].orEmpty(),
                                clipCues = derived.cuesByClip[clip.id].orEmpty(),
                                clipSoundHighlights = state.soundHighlight.visibleTimelineHighlights
                                    .filter { it.clipId == clip.id }.map { it.event },
                                manualRegionCount = derived.redactionsByClip[clip.id]?.size ?: 0,
                                isTrimExpanded = session.expandedTrimClipId == clip.id,
                                onSelectPreview = { actions.onSelectPreviewClip(clip.id) },
                                onToggleInclude = { inc -> actions.onToggleInclude(clip.id, inc) },
                                onDeleteMotionOverlay = actions.onDeleteMotionOverlay,
                                onDeleteSfxEvent = actions.onDeleteSfxEvent,
                                onToggleTrimExpand = {
                                    session.expandedTrimClipId = if (session.expandedTrimClipId == clip.id) null else clip.id
                                },
                                onMoveOrder = { delta -> actions.onMoveOrder(clip.id, delta) },
                                onOpenWordTranscript = { actions.onOpenWordTranscript(clip) },
                                onEditSubtitle = { session.editingClip = clip },
                                onCalibrateLabels = { session.calibratingClip = clip },
                                onDeleteClip = { actions.onDeleteClip(clip.id) },
                                onManualRedaction = {
                                    actions.onSelectPreviewClip(clip.id)
                                    session.redactionEditMode = true
                                },
                                onUpdateTrim = { s, e -> actions.onUpdateTrim(clip.id, s, e) }
                            )
                        }
                    }
                }

                1 -> {
                    item {
                        OpenFilmCompactAiCard(
                            editPrompt = session.editPrompt,
                            onEditPromptChange = { session.editPrompt = it },
                            quickDirectives = derived.quickDirectives,
                            vlmConfig = state.vlmConfig,
                            selectedClip = previewClip,
                            targetPointClipOnly = session.targetPointClipOnly,
                            onTogglePointClipOnly = { session.targetPointClipOnly = it },
                            chatMessages = state.agentChatMessages,
                            canUndo = state.canUndo,
                            clipsNotEmpty = state.clips.isNotEmpty(),
                            isPlanning = state.isPlanning,
                            planSummaryNote = state.planSummaryNote,
                            edgeNarrativeDraft = state.edgeNarrativeDraft,
                            onUndoCut = actions.onUndoCut,
                            onAutoTrimAll = actions.onAutoTrimAll,
                            onClearChat = actions.onClearAgentChat,
                            onRunEdit = {
                                val tid = if (session.targetPointClipOnly) previewClip?.id else null
                                val ph = if (session.targetPointClipOnly) session.nleClipLocalSourceMs else null
                                actions.onRunAgentEdit(session.editPrompt, tid, ph)
                            }
                        )
                    }
                    if (state.agentToolSteps.isNotEmpty()) {
                        item {
                            EditToolStepsCard(
                                steps = state.agentToolSteps,
                                expanded = session.stepsExpanded,
                                onToggleExpand = { session.stepsExpanded = !session.stepsExpanded }
                            )
                        }
                    }
                    state.lastCutDiff?.let { diff ->
                        item {
                            EditCutDiffCard(
                                diff = diff,
                                canUndo = state.canUndo,
                                onUndoCut = actions.onUndoCut,
                                onDismissDiff = actions.onDismissDiff
                            )
                        }
                    }
                }

                2 -> {
                    item {
                        StyleBgmLutCard(
                            activeStyle = derived.activeStyle,
                            activeBgm = derived.activeBgm,
                            customBgmName = project.customBgmName,
                            customBgmBpm = project.customBgmBpm,
                            activeLut = derived.activeLut,
                            activeSubtitleStyle = derived.activeSubtitleStyle,
                            targetDurationSec = project.targetDurationSec,
                            onChangeStyle = actions.onChangeStyle,
                            onChangeTargetDuration = actions.onChangeTargetDuration,
                            onChangeBgm = actions.onChangeBgm,
                            onPickCustomBgm = derived.launchSafeCustomBgmPicker,
                            onClearCustomBgm = actions.onClearCustomBgm,
                            onChangeLut = actions.onChangeLut,
                            onChangeSubtitleStyle = actions.onChangeSubtitleStyle
                        )
                    }
                }

                else -> {
                    item {
                        EditFactCheckCard(
                            factChecks = state.factChecks,
                            unverifiedCount = derived.unverifiedCount,
                            orderedClips = orderedClips,
                            onUpdateFactCheck = actions.onUpdateFactCheck,
                            onAdjudicateFact = actions.onAdjudicateFactCheck,
                            onReviewFactSource = { fact, requestedClipId ->
                                session.reviewingFactId = fact.id
                                session.reviewingClipId = requestedClipId ?: fact.sourceClipId ?: fact.conflictVisualClipId
                            },
                            onEditFact = { session.editingFact = it }
                        )
                    }
                    item {
                        EditExportDockCard(
                            burnOverlaysOnExport = session.burnOverlaysOnExport,
                            onToggleBurnOverlays = { session.burnOverlaysOnExport = it },
                            blurPasserbyFaces = project.blurPasserbyFaces,
                            onToggleBlurPasserby = actions.onToggleBlurPasserby,
                            aiDisclosureEnabled = state.vlmConfig.aiDisclosureEnabled,
                            onToggleDisclosure = actions.onToggleDisclosure,
                            voiceEnhanceDspEnabled = state.vlmConfig.voiceEnhanceDspEnabled,
                            onToggleVoiceEnhanceDsp = actions.onToggleVoiceEnhanceDsp,
                            includedCount = derived.includedCount,
                            activeBgm = derived.activeBgm,
                            activeLut = derived.activeLut,
                            activeAspect = derived.activeAspect,
                            activeScope = derived.activeScope,
                            onChangeAspectRatio = actions.onChangeAspectRatio,
                            onChangeSharingScope = actions.onChangeSharingScope,
                            onOpenRightsReceipt = actions.onOpenRightsReceipt,
                            onOpenAiTransparency = actions.onOpenAiTransparency,
                            onOpenCreationReceipt = actions.onOpenCreationReceipt,
                            sfxCount = state.sfxEvents.size,
                            motionCount = state.motionOverlays.size,
                            exportStatus = state.exportStatus,
                            subtitleExportPath = state.subtitleExportPath,
                            otioExportPath = state.otioExportPath,
                            lastExportPath = project.lastExportPath,
                            onTriggerExport = derived.triggerExportWithGate,
                            batchExport = state.batchExport,
                            batchSelectedAspects = session.batchSelectedAspects,
                            onToggleBatchAspect = { ratio ->
                                if (ratio in session.batchSelectedAspects) {
                                    session.batchSelectedAspects.remove(ratio)
                                } else {
                                    session.batchSelectedAspects.add(ratio)
                                }
                            },
                            onTriggerBatchExport = derived.triggerBatchExportWithGate,
                            onSkipFailedBatchItem = actions.onSkipFailedBatchItem,
                            onRetryFailedBatchItem = actions.onRetryFailedBatchItem,
                            onRetryUnfinishedBatchItems = actions.onRetryUnfinishedBatchItems,
                            onDismissBatchExport = actions.onDismissBatchExport,
                            onOpenShareReview = {
                                actions.onOpenShareReview()
                                session.showShareReview = true
                            },
                            onExportSubtitle = actions.onExportSubtitle,
                            onExportOtioProject = { actions.onExportOtioProject(session.includeChaptersInOtio) },
                            chapterCount = state.chapters.chapters.size,
                            includeChaptersInOtio = session.includeChaptersInOtio,
                            onOpenPublishPack = {
                                actions.onOpenPublishPack()
                                session.showPublishPack = true
                            },
                            onOpenFeedback = actions.onOpenFeedbackPanel,
                            onShareSubtitle = { path ->
                                val mime = if (path.endsWith(".ass")) "text/plain" else "application/x-subrip"
                                actions.onShareFile(path, mime)?.let { intent ->
                                    runCatching { context.startActivity(Intent.createChooser(intent, "分享双语字幕文件")) }
                                }
                            },
                            onOpenMedia = { path, share ->
                                actions.onCreateMediaIntent(path, share)?.let { intent ->
                                    runCatching {
                                        if (share) {
                                            context.startActivity(Intent.createChooser(intent, "分享 CueLens 成片"))
                                        } else {
                                            context.startActivity(intent)
                                        }
                                    }
                                }
                            }
                        )
                    }
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(CueColors.CardSurface)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            listOf("多轨剪辑", "AI 助手", "调色/配乐", "核对/导出").forEachIndexed { idx, label ->
                val sel = session.phoneBottomTab == idx
                StudioPill(
                    onClick = { session.phoneBottomTab = idx },
                    modifier = Modifier
                        .weight(1f)
                        .height(36.dp),
                    containerColor = if (sel) CueColors.InkPrimary else CueColors.SurfaceMuted,
                    horizontalPadding = 6.dp,
                    verticalPadding = 0.dp,
                    cornerRadius = 10.dp
                ) {
                    Text(
                        text = label,
                        fontSize = 11.sp,
                        fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium,
                        color = if (sel) CueColors.OnInkPrimary else CueColors.InkPrimary,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }
    }
}

/**
 * 导演笔记 · 叙事结构诊断卡片：手机与平板布局共用。
 * 「定位片段 / 点击某幕」复用章节的跳转方式（选中片段 + 预览播放器外部 seek 请求）；
 * 「去取景页补拍」只切到取景页（有未覆盖槽位时锁定该槽位），不会自动改动时间线。
 */
@Composable
private fun EditDirectorNotesSection(
    state: EditStudioUiState,
    actions: EditStudioActions,
    session: EditStudioSessionState
) {
    val report = state.storyArcReport ?: return
    DirectorNotesCard(
        report = report,
        onLocateClip = { clipId, globalStartMs ->
            actions.onSelectPreviewClip(clipId)
            session.seekSeq++
            session.seekRequest = session.seekSeq to globalStartMs
        },
        onStartReshoot = actions.onStartStoryArcReshoot
    )
}

/**
 * 多机位自动对齐入口卡（手机 / 平板共用）：展示当前项目对齐状态与机位建议摘要，点击打开对齐弹窗。
 * 与「接力」弹窗内的入口卡、剪辑台所在的多轨剪辑区共用同一弹窗；不占用顶栏空间。
 */
@Composable
private fun EditMulticamSection(
    state: EditStudioUiState,
    actions: EditStudioActions
) {
    val project = state.project ?: return
    val included = state.clips
        .filter { it.includeInEdit && it.mediaSourceType != TravelogueEngineInfo.MEDIA_SOURCE_TYPE }
        .sortedBy { it.timelineOrder }
    MulticamEditEntryCard(
        project = project,
        includedClips = included,
        onOpenMulticam = actions.onOpenMulticam,
        syncApplied = state.multicamSyncApplied
    )
}

/**
 * 端侧声音高光打点卡片：手机与平板布局共用；点击「定位」跳到成片对应位置（复用预览播放器的外部 seek 请求）。
 */
@Composable
private fun EditSoundHighlightSection(
    state: EditStudioUiState,
    actions: EditStudioActions,
    session: EditStudioSessionState
) {
    val includedClips = state.clips.filter { it.includeInEdit }.sortedBy { it.timelineOrder }
    SoundHighlightCard(
        enabled = state.soundHighlight.enabled,
        highlights = state.soundHighlight.highlights,
        includedClips = includedClips,
        includedClipCount = state.soundHighlight.includedClipCount,
        analyzedClipCount = state.soundHighlight.analyzedClipCount,
        noAudioClipCount = state.soundHighlight.noAudioClipCount,
        isDemoData = state.soundHighlight.isDemoData,
        isAnalyzing = state.isAnalyzingSoundHighlights,
        progress = state.soundHighlightProgress,
        message = state.soundHighlightMessage,
        exportPath = state.soundHighlightExportPath,
        preferredClipId = state.selectedPreviewClipId,
        onToggleEnabled = actions.onToggleSoundHighlight,
        onAnalyze = actions.onAnalyzeSoundHighlights,
        onAddManual = actions.onAddManualSoundHighlight,
        onRemoveEvent = actions.onRemoveSoundHighlight,
        onClearAuto = actions.onClearAutoSoundHighlights,
        onExportList = actions.onExportSoundHighlightList,
        onJumpTo = { item ->
            actions.onSelectPreviewClip(item.clipId)
            if (item.withinTrim) {
                session.seekSeq++
                session.seekRequest = session.seekSeq to item.globalStartMs
            }
        },
        onDismissMessage = actions.onDismissSoundHighlightMessage
    )
}

/**
 * 自动章节与小标题卡片：手机与平板布局共用；点击章节即跳到该章起点（复用预览播放器的外部 seek 请求）。
 */
@Composable
private fun EditChapterSection(
    state: EditStudioUiState,
    actions: EditStudioActions,
    session: EditStudioSessionState
) {
    val context = LocalContext.current
    ChapterListCard(
        chapters = state.chapters.chapters,
        engineLabel = state.chapters.engineLabel,
        isCloudRefined = state.chapters.isCloudRefined,
        isStale = state.chapters.isStale,
        isDemoData = state.chapters.isDemoData,
        isGenerating = state.isGeneratingChapters,
        generatingHint = if (state.vlmConfig.hasValidKey && state.chapters.chapters.isNotEmpty()) {
            "正在请求云端优化小标题（失败将回退端侧标题）..."
        } else {
            "正在按片段顺序、景别与口述场记切分章节..."
        },
        message = state.chapterMessage,
        hasCloudKey = state.vlmConfig.hasValidKey,
        cloudModel = state.vlmConfig.model,
        includeInOtio = session.includeChaptersInOtio,
        onToggleIncludeInOtio = { session.includeChaptersInOtio = it },
        onGenerate = actions.onGenerateChapters,
        onRefineWithCloud = actions.onRefineChapterTitlesWithCloud,
        onJumpTo = { ch ->
            ch.clipIds.firstOrNull()?.let { actions.onSelectPreviewClip(it) }
            session.seekSeq++
            session.seekRequest = session.seekSeq to ch.startMs
        },
        onRename = actions.onRenameChapter,
        onMerge = actions.onMergeChapter,
        onSplit = actions.onSplitChapter,
        onAdjustBoundary = actions.onAdjustChapterBoundary,
        onClear = actions.onClearChapters,
        onExportTimestamps = actions.onExportChapterTimestamps,
        exportPath = state.chapterExportPath,
        onShareExport = { path ->
            actions.onShareFile(path, "text/plain")?.let { intent ->
                runCatching { context.startActivity(Intent.createChooser(intent, "分享章节时间戳文本")) }
            }
        },
        onDismissMessage = actions.onDismissChapterMessage
    )
    Spacer(modifier = Modifier.height(6.dp))
    val existingTravelogueCount = state.clips.count { it.mediaSourceType == TravelogueEngineInfo.MEDIA_SOURCE_TYPE }
    CueTonalButton(
        text = if (existingTravelogueCount > 0) {
            "手账路线过场（已插入 $existingTravelogueCount 段）"
        } else {
            "生成手账路线过场（动画游记）"
        },
        onClick = { session.showTravelogueDialog = true },
        modifier = Modifier.fillMaxWidth()
    )
}

/**
 * 手动脱敏编辑区：预览画面下方的「进入 / 退出编辑」胶囊 + 编辑模式工具栏（样式、时间范围、撤销 / 合并 / 清除）
 * + 四类敏感信息模板补框（车牌 / 门牌地址 / 证件 / 屏幕通知）。手机与平板布局共用，保证两套布局操作路径一致。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ManualRedactionEditSection(
    state: EditStudioUiState,
    actions: EditStudioActions,
    session: EditStudioSessionState,
    derived: EditStudioDerivedContext
) {
    val clip = derived.previewClip
    val clipIndex = derived.orderedClips.indexOfFirst { it.id == clip?.id }.let { if (it < 0) 0 else it }
    val clipEndMs = clip?.let { c -> if (c.trimEndMs > 0L) c.trimEndMs else c.durationMs } ?: 0L
    val clipStartMs = clip?.trimStartMs ?: 0L
    val rangeBoundsSec = (clipStartMs / 1000f).coerceAtLeast(0f)..((clipEndMs / 1000f).coerceAtLeast(clipStartMs / 1000f + 0.3f))

    // 切换片段或切换为「指定区间」时，把新建框区间初始化为当前片段的裁剪范围
    LaunchedEffect(clip?.id, session.redactionTimeScope, clipStartMs, clipEndMs) {
        if (session.redactionTimeScope == RedactionTimeScope.RANGE) {
            val (s, e) = session.redactionRangeMs
            if (clip == null || e <= s || s < clipStartMs || e > clipEndMs) {
                session.redactionRangeMs = clipStartMs to clipEndMs
            }
        }
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        StudioPill(
            onClick = {
                session.redactionEditMode = !session.redactionEditMode
                // 退出编辑模式时取消待放置的模板，避免下次进入误放
                if (!session.redactionEditMode) session.templateCategory = null
            },
            containerColor = if (session.redactionEditMode) CueColors.TintLavenderSoft else CueColors.SurfaceMuted,
            borderColor = if (session.redactionEditMode) CueColors.AccentViolet.copy(alpha = 0.4f) else CueColors.BorderHairline,
            horizontalPadding = 10.dp,
            verticalPadding = 4.dp,
            minHeight = CueDimens.buttonHeightCompact,
            minTouchTarget = true
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Outlined.PrivacyTip,
                    contentDescription = null,
                    tint = CueColors.AccentViolet,
                    modifier = Modifier.size(CueDimens.iconSizeSm)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = if (session.redactionEditMode) "退出脱敏编辑" else "手动脱敏：打码 / 模板补框",
                    fontSize = CueTypography.captionSize,
                    lineHeight = CueTypography.captionLine,
                    fontWeight = CueTypography.emphasisWeight,
                    color = CueColors.AccentViolet
                )
            }
        }
        val totalRegions = derived.redactionsByClip.values.sumOf { it.size }
        val autoTotal = derived.rawRedactionsByClip.values.sumOf { list -> list.count { it.isAutoSensitive } }
        if (totalRegions > 0 || autoTotal > 0) {
            CueTag(
                text = buildString {
                    append("全片脱敏框 $totalRegions 个")
                    if (autoTotal > 0) {
                        append(if (state.vlmConfig.sensitiveRedactionEnabled) " · 敏感自动 $autoTotal" else " · 自动 $autoTotal 已停用")
                    }
                },
                status = CueStatus.INFO
            )
        }
    }

    if (session.redactionEditMode) {
        Spacer(modifier = Modifier.height(6.dp))
        val rangeSec = (session.redactionRangeMs.first / 1000f)..(session.redactionRangeMs.second / 1000f)
        ManualRedactionToolbar(
            clipLabel = clip?.let { "#${clipIndex + 1} ${ShotType.fromNameSafe(clip.userShotType ?: clip.shotType).label}" },
            regionCount = clip?.let { derived.redactionsByClip[it.id]?.size ?: 0 } ?: 0,
            canUndo = state.canUndoRedaction,
            effect = session.redactionEffect,
            onEffectChange = { session.redactionEffect = it },
            timeScope = session.redactionTimeScope,
            onTimeScopeChange = { session.redactionTimeScope = it },
            rangeSeconds = rangeSec,
            rangeBoundsSeconds = rangeBoundsSec,
            onRangeChange = { next ->
                session.redactionRangeMs = (next.start * 1000f).toLong() to (next.endInclusive * 1000f).toLong()
            },
            onUndo = { clip?.let { actions.onUndoManualRedaction(it.id) } },
            onClearAll = { clip?.let { actions.onClearManualRedactionRegions(it.id) } },
            onMergeOverlapping = { clip?.let { actions.onMergeManualRedactionRegions(it.id) } },
            onDone = {
                session.redactionEditMode = false
                session.templateCategory = null
            }
        )
        Spacer(modifier = Modifier.height(6.dp))
        // 四类敏感信息模板补框（单行横向滚动，控制手机端编辑模式的纵向占用）：
        // 点选类别 → 在预览画面点按目标位置放置（保持真实像素宽高比）；再点一次取消
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "模板补框",
                    fontSize = CueTypography.noteSize,
                    lineHeight = CueTypography.noteLine,
                    fontWeight = FontWeight.SemiBold,
                    color = CueColors.InkSecondary
                )
                Spacer(modifier = Modifier.width(6.dp))
                LazyRow(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(SensitiveCategory.entries, key = { it.name }) { category ->
                        val selected = session.templateCategory == category
                        StudioPill(
                            onClick = { session.templateCategory = if (selected) null else category },
                            containerColor = if (selected) CueColors.AccentBlueSoft else CueColors.SurfaceMuted,
                            borderColor = if (selected) CueColors.AccentBlue.copy(alpha = 0.45f) else CueColors.BorderHairline,
                            horizontalPadding = 10.dp,
                            verticalPadding = 4.dp,
                            minHeight = CueDimens.buttonHeightCompact,
                            minTouchTarget = true
                        ) {
                            Text(
                                text = "${category.shortLabel}模板",
                                fontSize = CueTypography.captionSize,
                                lineHeight = CueTypography.captionLine,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                color = if (selected) CueColors.AccentBlue else CueColors.InkPrimary,
                                maxLines = 1
                            )
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(2.dp))
            val armed = session.templateCategory
            Text(
                text = if (armed != null) {
                    "已选「${armed.shortLabel}」模板（像素宽高比≈${String.format(Locale.US, "%.2f", armed.templateAspect)}:1）：点按预览画面放置，再点一次取消；${armed.templateHint}。"
                } else {
                    "漏检时：点选类别 → 在预览画面点按放置；点按已有框（含自动框）可删除。"
                },
                fontSize = CueTypography.noteSize,
                lineHeight = CueTypography.noteLine,
                color = if (armed != null) CueColors.AccentBlue else CueColors.InkSecondary,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/**
 * 敏感信息脱敏卡片（车牌 / 门牌地址 / 证件 / 手机屏幕通知）：手机与平板布局共用。
 * 自动敏感框清单来自片段 JSON（rawRedactionsByClip，不受预览过滤影响）；「定位」跳到对应片段并进入脱敏编辑模式。
 */
@Composable
private fun EditSensitiveRedactionSection(
    state: EditStudioUiState,
    actions: EditStudioActions,
    session: EditStudioSessionState,
    derived: EditStudioDerivedContext
) {
    val included = state.clips.filter { it.includeInEdit }.sortedBy { it.timelineOrder }
    val clipById = remember(included) { included.associateBy { it.id } }
    val segments = remember(included) { buildTimelineSegmentWindows(included) }
    val autoItems = remember(included, derived.rawRedactionsByClip) {
        val list = mutableListOf<SensitiveAutoRegionItem>()
        included.forEachIndexed { idx, clip ->
            derived.rawRedactionsByClip[clip.id].orEmpty().filter { it.isAutoSensitive }.forEach { region ->
                list.add(
                    SensitiveAutoRegionItem(
                        clipId = clip.id,
                        clipIndex = idx + 1,
                        clipLabel = ShotType.fromNameSafe(clip.userShotType ?: clip.shotType).label,
                        region = region
                    )
                )
            }
        }
        list
    }
    val scanInfos = remember(included) {
        included.associate { it.id to SensitiveRedactionRules.decodeScanInfo(it.sensitiveScanJson) }
    }
    val analyzedCount = scanInfos.values.count { it?.isScanned == true }
    val noFrameCount = scanInfos.values.count { it?.isScanned == true && it.sampledFrames <= 0 }
    val manualCount = included.sumOf { clip ->
        derived.rawRedactionsByClip[clip.id].orEmpty().count { !it.isAutoSensitive }
    }
    SensitiveRedactionCard(
        enabled = state.vlmConfig.sensitiveRedactionEnabled,
        autoRegions = autoItems,
        manualRegionsCount = manualCount,
        includedClipCount = included.size,
        analyzedClipCount = analyzedCount,
        noFrameClipCount = noFrameCount,
        isAnalyzing = state.isAnalyzingSensitiveRegions,
        progress = state.sensitiveScanProgress,
        message = state.sensitiveScanMessage,
        isDemoData = derived.project.isDemoData,
        onToggleEnabled = actions.onToggleSensitiveRedaction,
        onAnalyze = actions.onAnalyzeSensitiveRegions,
        onClearAuto = actions.onClearAutoSensitiveRegions,
        onEnterManualEdit = {
            session.redactionEditMode = true
            session.templateCategory = null
        },
        onLocate = { item ->
            val clip = clipById[item.clipId]
            actions.onSelectPreviewClip(item.clipId)
            session.redactionEditMode = true
            session.templateCategory = null
            val seg = segments.firstOrNull { it.clip.id == item.clipId }
            if (clip != null && seg != null) {
                val region = item.region
                val startSourceMs = if (region.isWholeClip) {
                    seg.sourceStartMs
                } else {
                    region.startMs.coerceIn(seg.sourceStartMs, seg.sourceEndMs)
                }
                val offsetPlayMs = ((startSourceMs - seg.sourceStartMs).coerceAtLeast(0L) / seg.speed.coerceAtLeast(0.1f)).toLong()
                val targetGlobalMs = (seg.globalStartMs + offsetPlayMs)
                    .coerceIn(seg.globalStartMs, (seg.globalEndMs - 1L).coerceAtLeast(seg.globalStartMs))
                session.seekSeq++
                session.seekRequest = session.seekSeq to targetGlobalMs
            }
        },
        onRemove = { clipId, regionId -> actions.onRemoveManualRedactionRegion(clipId, regionId) },
        onDismissMessage = actions.onDismissSensitiveScanMessage
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EditStudioDialogs(
    state: EditStudioUiState,
    actions: EditStudioActions,
    session: EditStudioSessionState,
    derived: EditStudioDerivedContext
) {
    session.calibratingClip?.let { clip ->
        ClipLabelCalibrationDialog(
            clip = clip,
            onSave = { shotType, quality ->
                actions.onCorrectClipLabels(clip.id, shotType, quality)
                session.calibratingClip = null
            },
            onDismiss = { session.calibratingClip = null }
        )
    }
    if (session.showUnverifiedGate) {
        CueAlertDialog(
            onDismissRequest = { session.showUnverifiedGate = false },
            title = { CueDialogTitle(title = "尚有 ${derived.unverifiedCount} 项事实未核对", icon = Icons.AutoMirrored.Outlined.FactCheck, iconTint = CueColors.AccentAmber) },
            text = {
                val conflictNote = if (derived.pendingConflictCount > 0) {
                    "\n其中 ${derived.pendingConflictCount} 项「口述与画面不一致」尚未裁决（裁决前不计为已核对）；"
                } else {
                    ""
                }
                Text(
                    if (session.pendingGateIsBatch) {
                        "检测到口述中包含价格/店名信息尚未勾选确认。${conflictNote}是否直接批量导出所选画幅（${BatchExportLogic.normalizeSelection(session.batchSelectedAspects).size} 个），还是返回核对以防口误或识别误差？"
                    } else {
                        "检测到口述中包含价格/店名信息尚未勾选确认。${conflictNote}是否直接导出，还是返回核对以防口误或识别误差？"
                    },
                    fontSize = CueTypography.bodySize,
                    lineHeight = CueTypography.bodyLine,
                    color = CueColors.InkSecondary
                )
            },
            confirmButton = {
                CuePrimaryButton(
                    text = if (session.pendingGateIsBatch) "确认直接批量导出" else "确认直接导出",
                    onClick = {
                        session.showUnverifiedGate = false
                        if (session.pendingGateIsBatch) {
                            val selected = BatchExportLogic.normalizeSelection(session.batchSelectedAspects)
                            if (selected.isNotEmpty()) {
                                actions.onStartBatchExport(selected, session.burnOverlaysOnExport)
                            }
                        } else {
                            actions.onExportMp4(session.burnOverlaysOnExport)
                        }
                    }
                )
            },
            dismissButton = {
                CueTextAction(text = "回去核对", onClick = { session.showUnverifiedGate = false }, status = CueStatus.NEUTRAL)
            }
        )
    }

    session.editingClip?.let { target ->
        val existingCues = derived.cuesByClip[target.id].orEmpty()
        if (existingCues.isNotEmpty()) {
            val editableCues = remember(target.id, existingCues) {
                mutableStateListOf<SubtitleCueEntity>().apply { addAll(existingCues) }
            }
            CueAlertDialog(
                onDismissRequest = { session.editingClip = null },
                title = {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CueDialogTitle(title = "时间轴双语字幕 (${editableCues.size} 句)", modifier = Modifier.weight(1f))
                        CueTextAction(
                            text = "+ 新增",
                            onClick = {
                                val lastEnd = editableCues.lastOrNull()?.endMs ?: target.trimStartMs
                                val maxEnd = if (target.trimEndMs > 0L) target.trimEndMs else target.durationMs
                                val newStart = lastEnd.coerceAtMost((maxEnd - 600L).coerceAtLeast(0L))
                                val newEnd = (newStart + 1500L).coerceAtMost(maxEnd)
                                editableCues.add(
                                    SubtitleCueEntity(
                                        projectId = target.projectId,
                                        clipId = target.id,
                                        startMs = newStart,
                                        endMs = newEnd.coerceAtLeast(newStart + 400L),
                                        textZh = "新字幕句",
                                        textEn = ""
                                    )
                                )
                            },
                            status = CueStatus.INFO
                        )
                    }
                },
                text = {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 380.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        editableCues.forEachIndexed { idx, cue ->
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(CueDimens.radiusMd))
                                    .background(CueColors.SurfaceSubtle)
                                    .border(CueDimens.strokeHairline, CueColors.BorderHairline, RoundedCornerShape(CueDimens.radiusMd))
                                    .padding(CueDimens.spaceMd),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = String.format(
                                        Locale.US,
                                        "#%d  %.1fs ~ %.1fs",
                                        idx + 1,
                                        cue.startMs / 1000f,
                                        cue.endMs / 1000f
                                    ),
                                    fontSize = CueTypography.noteSize,
                                    lineHeight = CueTypography.noteLine,
                                    fontWeight = CueTypography.emphasisWeight,
                                    color = CueColors.AccentBlue
                                )
                                // 微调按钮：11sp 文字 + 32dp 视觉高度 + 48dp 触控热区，窄屏自动换行
                                FlowRow(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    verticalArrangement = Arrangement.spacedBy(0.dp)
                                ) {
                                    SubtitleAdjustChip(
                                        label = "-0.1s",
                                        status = CueStatus.NEUTRAL,
                                        onClick = {
                                            val ns = (cue.startMs - 100L).coerceAtLeast(0L)
                                            editableCues[idx] = cue.copy(startMs = ns)
                                        }
                                    )
                                    SubtitleAdjustChip(
                                        label = "+0.1s",
                                        status = CueStatus.NEUTRAL,
                                        onClick = {
                                            val ne = cue.endMs + 100L
                                            editableCues[idx] = cue.copy(endMs = ne)
                                        }
                                    )
                                    if (idx > 0) {
                                        SubtitleAdjustChip(
                                            label = "合并前句",
                                            status = CueStatus.INFO,
                                            onClick = {
                                                val prev = editableCues[idx - 1]
                                                editableCues[idx - 1] = prev.copy(
                                                    endMs = maxOf(prev.endMs, cue.endMs),
                                                    textZh = "${prev.textZh.trim()} ${cue.textZh.trim()}".trim(),
                                                    textEn = "${prev.textEn.trim()} ${cue.textEn.trim()}".trim()
                                                )
                                                editableCues.removeAt(idx)
                                            }
                                        )
                                    }
                                    if (cue.endMs - cue.startMs >= 1000L) {
                                        SubtitleAdjustChip(
                                            label = "拆分",
                                            status = CueStatus.SUCCESS,
                                            onClick = {
                                                val midMs = (cue.startMs + cue.endMs) / 2L
                                                val zhMid = (cue.textZh.length / 2).coerceAtLeast(1)
                                                val zhL = if (cue.textZh.length > 2) cue.textZh.take(zhMid) else cue.textZh
                                                val zhR = if (cue.textZh.length > 2) cue.textZh.drop(zhMid) else cue.textZh
                                                editableCues[idx] = cue.copy(endMs = midMs, textZh = zhL)
                                                editableCues.add(
                                                    idx + 1,
                                                    cue.copy(id = 0L, startMs = midMs, textZh = zhR, textEn = "")
                                                )
                                            }
                                        )
                                    }
                                    if (editableCues.size > 1) {
                                        SubtitleAdjustChip(
                                            label = "删",
                                            status = CueStatus.ERROR,
                                            onClick = { editableCues.removeAt(idx) }
                                        )
                                    }
                                }
                                CueTextField(
                                    value = cue.textZh,
                                    onValueChange = { next -> editableCues[idx] = cue.copy(textZh = next) },
                                    label = "中文",
                                    modifier = Modifier.fillMaxWidth()
                                )
                                CueTextField(
                                    value = cue.textEn,
                                    onValueChange = { next -> editableCues[idx] = cue.copy(textEn = next) },
                                    label = "English",
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        }
                    }
                },
                confirmButton = {
                    CuePrimaryButton(
                        text = "保存全部",
                        onClick = {
                            actions.onUpdateClipSubtitleCues(target.id, editableCues.toList())
                            session.editingClip = null
                        }
                    )
                },
                dismissButton = {
                    CueTextAction(text = "取消", onClick = { session.editingClip = null }, status = CueStatus.NEUTRAL)
                }
            )
        } else {
            var zhDraft by remember(target.id) { mutableStateOf(target.subtitleDraft) }
            var enDraft by remember(target.id) { mutableStateOf(target.subtitleEn) }
            CueAlertDialog(
                onDismissRequest = { session.editingClip = null },
                title = { CueDialogTitle(title = "修改双语字幕", icon = Icons.Outlined.Subtitles, iconTint = CueColors.AccentBlue) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        CueTextField(
                            value = zhDraft,
                            onValueChange = { zhDraft = it },
                            label = "中文主字幕",
                            modifier = Modifier.fillMaxWidth()
                        )
                        CueTextField(
                            value = enDraft,
                            onValueChange = { enDraft = it },
                            label = "英文双语字幕（可选）",
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                },
                confirmButton = {
                    CuePrimaryButton(
                        text = "保存",
                        onClick = {
                            actions.onUpdateBilingualSubtitle(target.id, zhDraft, enDraft)
                            session.editingClip = null
                        }
                    )
                },
                dismissButton = {
                    CueTextAction(text = "取消", onClick = { session.editingClip = null }, status = CueStatus.NEUTRAL)
                }
            )
        }
    }

    if (session.showVersionCompare) {
        val compareOptions = remember(
            state.clips,
            state.subtitleCues,
            state.timelineVersions,
            derived.project.bgmTrack,
            derived.project.colorLut,
            derived.project.aspectRatio,
            derived.project.narrativeStyle,
            derived.project.customBgmPath,
            derived.project.customBgmName,
            derived.project.updatedAt
        ) {
            VersionCompareLogic.buildCompareOptions(
                project = derived.project,
                currentClips = state.clips,
                currentSubtitleCues = state.subtitleCues,
                versions = state.timelineVersions,
                decodeSnapshots = CueRepository::decodeSnapshotsJson
            )
        }
        VersionCompareDialog(
            isTablet = state.isTablet,
            projectTitle = derived.project.title,
            projectFirstExportedAtMs = derived.project.firstExportedAt,
            activeVersionName = derived.project.activeVersionName,
            options = compareOptions,
            motionOverlays = state.motionOverlays,
            sfxEvents = state.sfxEvents,
            manualRedactionsByClip = derived.redactionsByClip,
            blurPasserbyFaces = derived.project.blurPasserbyFaces,
            aiDisclosureEnabled = state.vlmConfig.aiDisclosureEnabled,
            subtitleStyle = derived.activeSubtitleStyle,
            voiceEnhanceDspEnabled = state.vlmConfig.voiceEnhanceDspEnabled,
            canApplyVersion = !state.isPlanning,
            canRollbackVersionSwitch = state.canRollbackVersionSwitch,
            onSwitchVersion = actions.onSwitchVersion,
            onRollbackVersionSwitch = actions.onRollbackVersionSwitch,
            onDismiss = { session.showVersionCompare = false }
        )
    }

    if (session.showPublishPack) {
        PublishPackDialog(
            projectTitle = derived.project.title,
            candidates = state.coverCandidates,
            copyPack = state.publishCopyPack,
            isGenerating = state.isGeneratingPublishPack,
            coverSavedMessage = state.coverSavedMessage,
            onSelectPlatformAndGenerate = actions.onGeneratePublishPack,
            onSaveCoverBitmap = actions.onSaveCoverBitmap,
            onOpenShareReview = {
                actions.onOpenShareReview()
                session.showPublishPack = false
                session.showShareReview = true
            },
            onDismiss = { session.showPublishPack = false }
        )
    }

    if (session.showShareReview) {
        val reviewInput = remember(
            derived.project.id,
            derived.project.title,
            derived.project.isDemoData,
            derived.project.createdAt,
            derived.project.sharingScope,
            derived.project.bgmTrack,
            derived.project.customBgmPath,
            derived.project.customBgmName,
            derived.project.blurPasserbyFaces,
            derived.project.colorLut,
            state.clips,
            state.factChecks,
            state.chapters,
            state.subtitleCues,
            state.motionOverlays,
            state.sfxEvents,
            state.vlmConfig.aiDisclosureEnabled,
            state.vlmConfig.hasValidKey
        ) {
            ShareReviewInput(
                projectTitle = derived.project.title,
                isDemoData = derived.project.isDemoData,
                projectCreatedAtMs = derived.project.createdAt,
                clips = state.clips,
                facts = state.factChecks,
                chapters = state.chapters.chapters,
                subtitleCues = state.subtitleCues,
                receipt = RightsReceiptBuilder.buildReceipt(
                    project = derived.project,
                    clips = state.clips,
                    facts = state.factChecks,
                    motions = state.motionOverlays,
                    sfx = state.sfxEvents,
                    cues = state.subtitleCues,
                    aiDisclosureEnabled = state.vlmConfig.aiDisclosureEnabled
                ),
                aiDisclosureEnabled = state.vlmConfig.aiDisclosureEnabled,
                hasValidKey = state.vlmConfig.hasValidKey
            )
        }
        ShareReviewDialog(
            baseInput = reviewInput,
            coverCandidates = state.coverCandidates,
            isLoadingCovers = state.isLoadingShareReviewCovers,
            savedMessage = state.shareReviewSavedMessage,
            onSaveBitmap = { bmp, prefix -> actions.onSaveShareReviewBitmap(bmp, prefix) },
            onShareFile = actions.onShareFile,
            onDismiss = { session.showShareReview = false }
        )
    }

    if (session.showTravelogueDialog) {
        TravelogueDialog(
            clips = state.clips,
            existingInterstitialCount = state.clips.count { it.mediaSourceType == TravelogueEngineInfo.MEDIA_SOURCE_TYPE },
            progressText = state.travelogueProgress,
            resultMessage = state.travelogueMessage,
            buildPlan = actions.onBuildTraveloguePlan,
            onGenerateAndInsert = actions.onGenerateTravelogue,
            onRemoveExisting = actions.onRemoveTravelogue,
            onDismissMessage = actions.onDismissTravelogueMessage,
            onDismiss = { session.showTravelogueDialog = false }
        )
    }

    if (session.showStoryDocDialog) {
        StoryDocDialog(
            clips = state.clips,
            onApplyStoryDoc = actions.onApplyStoryDocPlan,
            onGenerateAdaptiveBgm = actions.onGenerateAdaptiveBgm,
            onDismiss = { session.showStoryDocDialog = false }
        )
    }

    if (session.showCoverStudioDialog) {
        CoverStudioDialog(
            initialTitle = state.project?.title.orEmpty(),
            initialSubtitle = state.project?.userIntent.orEmpty(),
            clips = state.clips,
            onSaved = actions.onCoverSavedMessage,
            onDismiss = { session.showCoverStudioDialog = false }
        )
    }

    session.editingFact?.let { target ->
        var valueDraft by remember(target.id) { mutableStateOf(target.valueText) }
        AlertDialog(
            onDismissRequest = { session.editingFact = null },
            containerColor = CueColors.CardSurface,
            titleContentColor = CueColors.InkPrimary,
            title = { Text("核对并修正：${target.label}") },
            text = {
                OutlinedTextField(
                    value = valueDraft,
                    onValueChange = { valueDraft = it },
                    label = { Text("准确信息") },
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        actions.onUpdateFactCheck(target.copy(valueText = valueDraft.trim(), verified = true))
                        session.editingFact = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = CueColors.InkPrimary)
                ) { Text("确认无误", color = CueColors.OnInkPrimary) }
            },
            dismissButton = {
                TextButton(onClick = { session.editingFact = null }) {
                    Text("取消", color = CueColors.InkSecondary)
                }
            }
        )
    }

    // 口述 vs 画面冲突「回看原片」：原始片段回看 + 双方原文与来源 + 同一弹窗内直接裁决
    session.reviewingFactId?.let { factId ->
        val reviewFact = state.factChecks.firstOrNull { it.id == factId }
        if (reviewFact != null) {
            FactOriginalReviewDialog(
                fact = reviewFact,
                orderedClips = derived.orderedClips,
                activeClipId = session.reviewingClipId,
                onSwitchClip = { clipId -> session.reviewingClipId = clipId },
                onAdjudicate = { verdict -> actions.onAdjudicateFactCheck(reviewFact, verdict) },
                onDismiss = {
                    session.reviewingFactId = null
                    session.reviewingClipId = null
                }
            )
        }
    }
}

@Composable
private fun EditStudioTopBar(
    projectTitle: String,
    includedCount: Int,
    onOpenLanRelay: () -> Unit,
    onGoCamera: () -> Unit,
    onTriggerExport: () -> Unit,
    onOpenAiTransparency: () -> Unit = {},
    transparencyLabel: String = "AI 决策说明"
) {
    // AI 决策说明入口：透明度面板（片段依据 / 引擎标签 / 数据流）
    val transparencyPill: @Composable () -> Unit = {
        StudioPill(
            onClick = onOpenAiTransparency,
            containerColor = CueColors.AccentBlueSoft,
            borderColor = CueColors.AccentBlue.copy(alpha = 0.3f),
            horizontalPadding = 10.dp,
            verticalPadding = 7.dp
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.AutoMirrored.Outlined.FactCheck,
                    contentDescription = "AI 决策说明",
                    tint = CueColors.AccentBlue,
                    modifier = Modifier.size(14.dp)
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(transparencyLabel, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = CueColors.AccentBlue)
            }
        }
    }
    val relayPill: @Composable () -> Unit = {
        StudioPill(
            onClick = onOpenLanRelay,
            containerColor = CueColors.CardSurface,
            borderColor = CueColors.BorderHairline,
            horizontalPadding = 10.dp,
            verticalPadding = 7.dp
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Outlined.CastConnected,
                    contentDescription = "拍剪接力",
                    tint = CueColors.AccentBlue,
                    modifier = Modifier.size(14.dp)
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text("接力", fontSize = 12.sp, fontWeight = FontWeight.Medium, color = CueColors.InkPrimary)
            }
        }
    }
    val shootPill: @Composable () -> Unit = {
        StudioPill(
            onClick = onGoCamera,
            containerColor = CueColors.CardSurface,
            borderColor = CueColors.BorderHairline,
            horizontalPadding = 11.dp,
            verticalPadding = 7.dp
        ) {
            Text("+ 补拍", fontSize = 12.sp, fontWeight = FontWeight.Medium, color = CueColors.InkPrimary)
        }
    }
    val exportPill: @Composable () -> Unit = {
        StudioPill(
            onClick = onTriggerExport,
            containerColor = if (includedCount > 0) CueColors.InkPrimary else CueColors.SurfaceMuted,
            horizontalPadding = 12.dp,
            verticalPadding = 7.dp
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Outlined.FileUpload,
                    contentDescription = "导出",
                    tint = if (includedCount > 0) CueColors.OnInkPrimary else CueColors.InkMuted,
                    modifier = Modifier.size(14.dp)
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = "导出",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (includedCount > 0) CueColors.OnInkPrimary else CueColors.InkMuted
                )
            }
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        if (maxWidth < 420.dp) {
            // 手机竖屏：标题与「导出」同行，副标题单行省略，其余入口另起一行，
            // 避免 4 个入口挤压标题变成「演示数据…」且副标题逐字折成 4 行。
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = projectTitle,
                            fontSize = 19.sp,
                            fontWeight = FontWeight.Bold,
                            color = CueColors.InkPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "AI 工具调用剪辑师 · 口播删词 / 双语 / 动效 / LUT",
                            fontSize = 11.sp,
                            color = CueColors.InkSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    exportPill()
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    transparencyPill()
                    relayPill()
                    shootPill()
                }
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = projectTitle,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                        color = CueColors.InkPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "AI 工具调用剪辑师 · 口播删词/双语/动效/LUT",
                        fontSize = 11.sp,
                        color = CueColors.InkSecondary
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    transparencyPill()
                    relayPill()
                    shootPill()
                    exportPill()
                }
            }
        }
    }
}

@Composable
private fun EditToolStepsCard(
    steps: List<AgentToolStep>,
    expanded: Boolean,
    onToggleExpand: () -> Unit
) {
    StudioCard(
        cornerRadius = 18.dp,
        containerColor = CueColors.SurfaceSubtle,
        contentPadding = 14.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { onToggleExpand() },
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "AI 工具调用轨迹 (${steps.size} 步)",
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                color = CueColors.InkPrimary
            )
            Icon(
                imageVector = if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                contentDescription = null,
                tint = CueColors.InkSecondary,
                modifier = Modifier.size(18.dp)
            )
        }
        AnimatedVisibility(visible = expanded) {
            Column(
                modifier = Modifier.padding(top = 8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                steps.forEach { step ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = if (step.success) "✓" else "!",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (step.success) CueColors.AccentEmerald else CueColors.AccentCoral
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "${step.toolName} → ${step.resultSummary}",
                            fontSize = 11.sp,
                            color = CueColors.InkSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

/** 字幕微调小按钮：11sp 文字、32dp 视觉高度、48dp 触控热区。 */
@Composable
private fun SubtitleAdjustChip(
    label: String,
    status: CueStatus,
    onClick: () -> Unit
) {
    StudioPill(
        onClick = onClick,
        containerColor = status.container,
        borderColor = status.border,
        horizontalPadding = 10.dp,
        verticalPadding = 0.dp,
        cornerRadius = CueDimens.radiusSm,
        minHeight = 32.dp,
        minTouchTarget = true
    ) {
        Text(
            text = label,
            fontSize = CueTypography.noteSize,
            lineHeight = CueTypography.noteLine,
            fontWeight = CueTypography.emphasisWeight,
            color = status.content
        )
    }
}

@Composable
private fun EditCalibrationMessageCard(message: String) {
    CueStatusBanner(message = message, status = CueStatus.SUCCESS)
}

@Composable
private fun EditGapReportCard(
    report: PostShootGapReport,
    onOpenReport: () -> Unit,
    onShootFirstGap: () -> Unit,
    onCalibrateHint: (ShotType, Boolean) -> Unit
) {
    GapReportSummaryCard(
        report = report,
        title = "拍后素材缺口报告 + 补拍清单",
        openLabel = "查看完整清单",
        shootLabel = "去补拍首条缺口",
        usefulLabel = "有用",
        uselessLabel = "没用",
        onOpenReport = onOpenReport,
        onShootFirstGap = onShootFirstGap,
        onCalibrateHint = onCalibrateHint,
        demoNotice = if (report.isDemoData) "演示数据报告：由程序生成素材计算，不代表真实拍摄。" else null
    )
}

@Composable
private fun ClipLabelCalibrationDialog(
    clip: ClipEntity,
    onSave: (ShotType, QualityLabel) -> Unit,
    onDismiss: () -> Unit
) {
    var selectedShot by remember(clip.id) {
        mutableStateOf(ShotType.fromNameSafe(clip.userShotType ?: clip.shotType))
    }
    var selectedQuality by remember(clip.id) {
        mutableStateOf(
            QualityLabel.entries.firstOrNull { it.name == clip.userQualityLabel }
                ?: if (clip.sharpnessScore < 38 || clip.stabilityScore < 42 || clip.exposureScore < 35)
                    QualityLabel.NEEDS_RETAKE else QualityLabel.GOOD
        )
    }
    CueAlertDialog(
        onDismissRequest = onDismiss,
        title = {
            CueDialogTitle(
                title = "校准片段标签",
                subtitle = "自动标签：${ShotType.fromNameSafe(clip.shotType).label}。你的纠正只保存在本机，并用于缺口报告与后续建议排序。",
                icon = Icons.Outlined.Category,
                iconTint = CueColors.AccentEmerald
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "景别",
                    fontSize = CueTypography.bodySize,
                    lineHeight = CueTypography.bodyLine,
                    fontWeight = CueTypography.emphasisWeight,
                    color = CueColors.InkPrimary
                )
                CueChoiceChips(
                    options = ShotType.entries,
                    selected = selectedShot,
                    onSelect = { selectedShot = it },
                    label = { it.label },
                    columns = 3,
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    text = "画质",
                    fontSize = CueTypography.bodySize,
                    lineHeight = CueTypography.bodyLine,
                    fontWeight = CueTypography.emphasisWeight,
                    color = CueColors.InkPrimary
                )
                CueChoiceChips(
                    options = QualityLabel.entries,
                    selected = selectedQuality,
                    onSelect = { selectedQuality = it },
                    label = { it.displayName },
                    columns = QualityLabel.entries.size,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            CuePrimaryButton(text = "保存校准", onClick = { onSave(selectedShot, selectedQuality) })
        },
        dismissButton = {
            CueTextAction(text = "取消", onClick = onDismiss, status = CueStatus.NEUTRAL)
        }
    )
}

@Composable
private fun EditCutDiffCard(
    diff: DirectorCutDiff,
    canUndo: Boolean,
    onUndoCut: () -> Unit,
    onDismissDiff: () -> Unit
) {
    StudioCard(
        modifier = Modifier.fillMaxWidth(),
        cornerRadius = 18.dp,
        containerColor = CueColors.AccentBlueSoft,
        borderColor = CueColors.AccentBlue.copy(alpha = 0.35f),
        contentPadding = 14.dp
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = String.format(
                    Locale.US,
                    "本次变动：%.1fs → %.1fs",
                    diff.beforeDurationMs / 1000f,
                    diff.afterDurationMs / 1000f
                ),
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                color = CueColors.AccentBlue
            )
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (canUndo) {
                    TextButton(onClick = onUndoCut) {
                        Text("撤销", fontSize = 12.sp, color = CueColors.AccentCoral)
                    }
                }
                TextButton(onClick = onDismissDiff) {
                    Text("收起", fontSize = 12.sp, color = CueColors.InkSecondary)
                }
            }
        }
        diff.highlights.forEach { line ->
            Text("• $line", fontSize = 12.sp, color = CueColors.InkPrimary)
        }
    }
}

@Composable
private fun EditEmptyClipsCard(onGoCamera: () -> Unit) {
    StudioCard(cornerRadius = CueDimens.radiusXl, contentPadding = 0.dp) {
        CueEmptyState(
            title = "暂无素材，去现场随拍或从相册导入",
            icon = Icons.Outlined.MovieCreation,
            action = {
                CuePrimaryButton(text = "打开随拍取景器", onClick = onGoCamera)
            }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EditTimelineClipCard(
    index: Int,
    totalCount: Int,
    clip: ClipEntity,
    isPreviewing: Boolean,
    clipMotions: List<MotionOverlayEntity>,
    clipSfx: List<SfxEventEntity>,
    clipCues: List<SubtitleCueEntity> = emptyList(),
    /** 落在当前片段裁剪窗口内的端侧声音高光点（总开关关闭时为空）。 */
    clipSoundHighlights: List<SoundHighlightEvent> = emptyList(),
    manualRegionCount: Int = 0,
    isTrimExpanded: Boolean,
    onSelectPreview: () -> Unit,
    onToggleInclude: (Boolean) -> Unit,
    onDeleteMotionOverlay: (Long) -> Unit,
    onDeleteSfxEvent: (Long) -> Unit,
    onToggleTrimExpand: () -> Unit,
    onMoveOrder: (Int) -> Unit,
    onOpenWordTranscript: () -> Unit,
    onEditSubtitle: () -> Unit,
    onCalibrateLabels: () -> Unit,
    onDeleteClip: () -> Unit,
    onManualRedaction: () -> Unit = {},
    onUpdateTrim: (Long, Long) -> Unit
) {
    val effectiveShotType = ShotType.fromNameSafe(clip.userShotType ?: clip.shotType)
    val shotLabel = effectiveShotType.label
    val correctedQuality = QualityLabel.entries.firstOrNull { it.name == clip.userQualityLabel }
    val lowQuality = when (correctedQuality) {
        QualityLabel.NEEDS_RETAKE -> true
        QualityLabel.GOOD -> false
        null -> clip.sharpnessScore < 38 || clip.stabilityScore < 42 || clip.exposureScore < 35
    }
    val qualityDotColor = if (lowQuality) CueColors.AccentCoral else CueColors.AccentEmerald
    val endMs = if (clip.trimEndMs > 0L) clip.trimEndMs else clip.durationMs
    val trimmedSec = ((endMs - clip.trimStartMs).coerceAtLeast(500L)) / 1000f

    StudioCard(
        cornerRadius = 18.dp,
        contentPadding = 12.dp,
        borderColor = if (isPreviewing) CueColors.InkPrimary else CueColors.BorderHairline,
        borderWidth = if (isPreviewing) 1.5.dp else 1.dp,
        onClick = onSelectPreview
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Checkbox(
                checked = clip.includeInEdit,
                onCheckedChange = onToggleInclude
            )
            VideoThumbnailBox(
                thumbnailPath = clip.thumbnailPath,
                modifier = Modifier.size(width = 88.dp, height = 54.dp),
                cornerRadius = 12.dp
            )
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(qualityDotColor)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "#${index + 1} $shotLabel",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (clip.includeInEdit) CueColors.InkPrimary else CueColors.InkMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Text(
                    text = String.format(
                        Locale.US,
                        "截取 %.1fs (%.1fs~%.1fs) · 清晰%d · 稳%d",
                        trimmedSec,
                        clip.trimStartMs / 1000f,
                        endMs / 1000f,
                        clip.sharpnessScore,
                        clip.stabilityScore
                    ),
                    fontSize = 11.sp,
                    color = CueColors.InkSecondary
                )
                Text(
                    text = clip.selectionReason,
                    fontSize = 11.sp,
                    color = CueColors.AccentBlue,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (clip.userShotType != null || clip.userQualityLabel != null) {
                    Spacer(modifier = Modifier.height(4.dp))
                    CueTag(
                        text = "已人工校准 · ${correctedQuality?.displayName ?: "画质沿用自动判断"}",
                        status = CueStatus.SUCCESS
                    )
                }
            }
        }

        if (clip.voiceNote.isNotBlank()) {
            Spacer(modifier = Modifier.height(6.dp))
            Text("场记：${clip.voiceNote}", fontSize = 12.sp, color = CueColors.InkPrimary)
        }
        if (clipCues.isNotEmpty()) {
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "时间轴双语字幕 (${clipCues.size} 句)",
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                color = CueColors.AccentBlue
            )
            clipCues.take(2).forEach { cue ->
                val enLine = if (cue.textEn.isNotBlank()) " / ${cue.textEn}" else ""
                Text(
                    text = String.format(
                        Locale.US,
                        "%.1fs~%.1fs  %s%s",
                        cue.startMs / 1000f,
                        cue.endMs / 1000f,
                        cue.textZh,
                        enLine
                    ),
                    fontSize = 11.sp,
                    color = CueColors.InkSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (clipCues.size > 2) {
                Text(
                    text = "… 点击右下角铅笔查看/编辑全部 ${clipCues.size} 句",
                    fontSize = CueTypography.noteSize,
                    lineHeight = CueTypography.noteLine,
                    color = CueColors.InkSecondary
                )
            }
        } else if (clip.subtitleDraft.isNotBlank() || clip.subtitleEn.isNotBlank()) {
            Spacer(modifier = Modifier.height(3.dp))
            Text(
                text = "字幕：${clip.subtitleDraft}${if (clip.subtitleEn.isNotBlank()) "\nEN：${clip.subtitleEn}" else ""}",
                fontSize = 11.sp,
                color = CueColors.InkSecondary
            )
        }

        if (clipMotions.isNotEmpty() || clipSfx.isNotEmpty() || clip.voiceoverText.isNotBlank() || manualRegionCount > 0 || clipSoundHighlights.isNotEmpty()) {
            Spacer(modifier = Modifier.height(6.dp))
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(clipSoundHighlights, key = { "sh_${it.id}" }) { ev ->
                    SoundEventTag(
                        type = ev.type,
                        text = "${ev.type.displayName} ${formatEventTime(ev.startMs)}"
                    )
                }
                if (manualRegionCount > 0) {
                    item(key = "mr_${clip.id}") {
                        StudioPill(
                            onClick = onManualRedaction,
                            containerColor = CueColors.TintLavenderSoft,
                            horizontalPadding = 8.dp,
                            verticalPadding = 4.dp
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Outlined.PrivacyTip, contentDescription = null, tint = CueColors.AccentViolet, modifier = Modifier.size(11.dp))
                                Spacer(modifier = Modifier.width(3.dp))
                                Text(
                                    text = "脱敏 ×$manualRegionCount",
                                    fontSize = CueTypography.tagSize,
                                    lineHeight = CueTypography.tagLine,
                                    fontWeight = FontWeight.Medium,
                                    color = CueColors.AccentViolet
                                )
                            }
                        }
                    }
                }
                items(clipMotions, key = { "m_${it.id}" }) { m ->
                    StudioPill(
                        onClick = { onDeleteMotionOverlay(m.id) },
                        containerColor = CueColors.AccentBlueSoft,
                        horizontalPadding = 8.dp,
                        verticalPadding = 4.dp
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "${MotionType.fromNameSafe(m.motionType).displayName}: ${m.title}",
                                fontSize = 10.sp,
                                color = CueColors.AccentBlue,
                                fontWeight = FontWeight.Medium
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Icon(Icons.Outlined.Close, contentDescription = "移除动效", tint = CueColors.AccentBlue, modifier = Modifier.size(11.dp))
                        }
                    }
                }
                items(clipSfx, key = { "s_${it.id}" }) { s ->
                    StudioPill(
                        onClick = { onDeleteSfxEvent(s.id) },
                        containerColor = CueColors.TintMintSoft,
                        horizontalPadding = 8.dp,
                        verticalPadding = 4.dp
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Outlined.GraphicEq, contentDescription = null, tint = CueColors.AccentEmerald, modifier = Modifier.size(11.dp))
                            Spacer(modifier = Modifier.width(3.dp))
                            Text(
                                text = SfxType.fromNameSafe(s.sfxType).displayName,
                                fontSize = 10.sp,
                                color = CueColors.AccentEmerald,
                                fontWeight = FontWeight.Medium
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Icon(Icons.Outlined.Close, contentDescription = "移除音效", tint = CueColors.AccentEmerald, modifier = Modifier.size(11.dp))
                        }
                    }
                }
                if (clip.voiceoverText.isNotBlank()) {
                    item(key = "vo_${clip.id}") {
                        StudioPill(
                            onClick = {},
                            containerColor = CueColors.TintLavenderSoft,
                            horizontalPadding = 8.dp,
                            verticalPadding = 4.dp
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Outlined.RecordVoiceOver, contentDescription = null, tint = CueColors.AccentViolet, modifier = Modifier.size(11.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = "AI配音：${clip.voiceoverText.take(10)}",
                                    fontSize = CueTypography.tagSize,
                                    lineHeight = CueTypography.tagLine,
                                    fontWeight = FontWeight.Medium,
                                    color = CueColors.AccentViolet
                                )
                            }
                        }
                    }
                }
            }
        }

        // 操作行使用 FlowRow：7 个 48dp 图标按钮在窄屏自动换行，不再被右侧裁切
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            verticalArrangement = Arrangement.spacedBy(0.dp)
        ) {
            IconButton(onClick = onOpenWordTranscript) {
                Icon(Icons.Outlined.Subtitles, contentDescription = "口播删词", tint = CueColors.InkPrimary)
            }
            IconButton(onClick = onToggleTrimExpand) {
                Icon(Icons.Outlined.Tune, contentDescription = "微调入出点", tint = CueColors.AccentBlue)
            }
            IconButton(onClick = { onMoveOrder(-1) }, enabled = index > 0) {
                Icon(Icons.Outlined.ArrowUpward, contentDescription = "上移", tint = CueColors.InkPrimary)
            }
            IconButton(onClick = { onMoveOrder(1) }, enabled = index < totalCount - 1) {
                Icon(Icons.Outlined.ArrowDownward, contentDescription = "下移", tint = CueColors.InkPrimary)
            }
            IconButton(onClick = onEditSubtitle) {
                Icon(Icons.Outlined.Edit, contentDescription = "改双语字幕", tint = CueColors.InkPrimary)
            }
            IconButton(onClick = onCalibrateLabels) {
                Icon(Icons.Outlined.Category, contentDescription = "校准景别与画质标签", tint = CueColors.AccentEmerald)
            }
            IconButton(onClick = onManualRedaction) {
                Icon(Icons.Outlined.PrivacyTip, contentDescription = "脱敏编辑：手动打码、模板补框或查看敏感自动框", tint = CueColors.AccentViolet)
            }
            IconButton(onClick = onDeleteClip) {
                Icon(Icons.Outlined.DeleteOutline, contentDescription = "删除", tint = CueColors.InkSecondary)
            }
        }

        AnimatedVisibility(visible = isTrimExpanded && clip.durationMs > 1000L) {
            val maxDur = clip.durationMs.toFloat().coerceAtLeast(1000f)
            val curEnd = (if (clip.trimEndMs > 0L) clip.trimEndMs else clip.durationMs)
                .toFloat()
                .coerceIn(500f, maxDur)
            val curStart = clip.trimStartMs.toFloat().coerceIn(0f, (curEnd - 500f).coerceAtLeast(0f))
            var sliderRange by remember(clip.id, clip.trimStartMs, clip.trimEndMs) {
                mutableStateOf(curStart..curEnd)
            }
            Column(modifier = Modifier.padding(top = 4.dp)) {
                Text(
                    text = String.format(
                        Locale.US,
                        "手动微调区间：%.1fs ~ %.1fs (原片 %.1fs)",
                        sliderRange.start / 1000f,
                        sliderRange.endInclusive / 1000f,
                        maxDur / 1000f
                    ),
                    fontSize = 11.sp,
                    color = CueColors.AccentBlue,
                    fontWeight = FontWeight.Medium
                )
                RangeSlider(
                    value = sliderRange,
                    onValueChange = { next ->
                        if (next.endInclusive - next.start >= 500f) {
                            sliderRange = next
                        }
                    },
                    valueRange = 0f..maxDur,
                    onValueChangeFinished = {
                        onUpdateTrim(
                            sliderRange.start.toLong(),
                            sliderRange.endInclusive.toLong()
                        )
                    }
                )
            }
        }
    }
}

@Composable
private fun TimelineVersionBar(
    activeVersionName: String,
    versions: List<TimelineVersionEntity>,
    isPlanning: Boolean,
    onSwitchVersion: (TimelineVersionEntity) -> Unit,
    onGenerateAudienceVersion: (AudiencePreset) -> Unit,
    onDeleteVersion: (Long) -> Unit,
    onOpenCompare: () -> Unit = {},
    stanceReport: StanceReport? = null,
    isDerivingStanceVersions: Boolean = false,
    stanceVersionMessage: String? = null,
    optimizingVersionId: Long? = null,
    hasCloudKey: Boolean = false,
    onDeriveStanceVersions: () -> Unit = {},
    onRegenerateAllStanceVersions: () -> Unit = {},
    onRegenerateStanceVersion: (StanceVersionRole) -> Unit = {},
    onOptimizeVersionWithCloud: (TimelineVersionEntity) -> Unit = {},
    onRollbackVersionBasis: (TimelineVersionEntity) -> Unit = {}
) {
    StudioCard(cornerRadius = 18.dp, contentPadding = 12.dp) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "一材多剪 · 多视角版本对比（当前：$activeVersionName）",
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                color = CueColors.InkPrimary,
                modifier = Modifier.weight(1f)
            )
            Spacer(modifier = Modifier.width(6.dp))
            // 版本 A/B 对比入口：并排预览两版本 + 差异摘要 + 一键切回/回滚
            val compareReady = versions.isNotEmpty()
            StudioPill(
                onClick = { if (compareReady) onOpenCompare() },
                enabled = compareReady,
                containerColor = if (compareReady) CueColors.AccentBlueSoft else CueColors.SurfaceMuted,
                borderColor = if (compareReady) CueColors.AccentBlue.copy(alpha = 0.35f) else null,
                horizontalPadding = 9.dp,
                verticalPadding = 4.dp,
                minTouchTarget = true
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Outlined.Compare,
                        contentDescription = null,
                        tint = if (compareReady) CueColors.AccentBlue else CueColors.InkSecondary,
                        modifier = Modifier.size(13.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = "A/B 对比",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (compareReady) CueColors.AccentBlue else CueColors.InkSecondary,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }
        if (versions.isEmpty()) {
            Spacer(modifier = Modifier.height(3.dp))
            Text(
                text = "先派生任一视角版本，即可打开 A/B 并排对比、查看差异摘要并一键切回或回滚。",
                fontSize = 10.sp,
                lineHeight = 14.sp,
                color = CueColors.InkSecondary
            )
        }
        Spacer(modifier = Modifier.height(8.dp))
        HorizontalDivider(color = CueColors.BorderHairline)
        Spacer(modifier = Modifier.height(8.dp))
        // 新增：口述立场驱动的多版本自动衍生（种草 / 吐槽 / 日记）
        StanceVersionSection(
            stanceReport = stanceReport,
            versions = versions,
            activeVersionName = activeVersionName,
            isPlanning = isPlanning,
            isDerivingStanceVersions = isDerivingStanceVersions,
            stanceVersionMessage = stanceVersionMessage,
            optimizingVersionId = optimizingVersionId,
            hasCloudKey = hasCloudKey,
            onSwitchVersion = onSwitchVersion,
            onDeriveStanceVersions = onDeriveStanceVersions,
            onRegenerateAllStanceVersions = onRegenerateAllStanceVersions,
            onRegenerateStanceVersion = onRegenerateStanceVersion,
            onOptimizeVersionWithCloud = onOptimizeVersionWithCloud,
            onRollbackVersionBasis = onRollbackVersionBasis
        )
        Spacer(modifier = Modifier.height(8.dp))
        HorizontalDivider(color = CueColors.BorderHairline)
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = "既有 · 一材多剪（按分享对象 / 叙事视角派生）",
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
            color = CueColors.InkPrimary
        )
        Spacer(modifier = Modifier.height(6.dp))
        if (versions.isNotEmpty()) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(versions, key = { it.id }) { ver ->
                    val isCurrent = ver.name == activeVersionName
                    StudioPill(
                        onClick = { onSwitchVersion(ver) },
                        containerColor = if (isCurrent) CueColors.InkPrimary else CueColors.SurfaceMuted,
                        horizontalPadding = 10.dp,
                        verticalPadding = 5.dp
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = String.format(
                                    Locale.US,
                                    "%s · %.0fs%s",
                                    ver.name,
                                    ver.totalDurationMs / 1000f,
                                    if (ver.stanceRole.isNotBlank()) " · 立场衍生" else ""
                                ),
                                fontSize = 10.sp,
                                fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Normal,
                                color = if (isCurrent) CueColors.OnInkPrimary else CueColors.InkPrimary
                            )
                            if (!isCurrent) {
                                Spacer(modifier = Modifier.width(5.dp))
                                Icon(
                                    Icons.Outlined.Close,
                                    contentDescription = "删除版本",
                                    tint = CueColors.InkMuted,
                                    modifier = Modifier
                                        .size(11.dp)
                                        .clickable { onDeleteVersion(ver.id) }
                                )
                            }
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(6.dp))
        }
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(AudiencePreset.entries, key = { it.name }) { preset ->
                StudioPill(
                    onClick = { if (!isPlanning && !isDerivingStanceVersions) onGenerateAudienceVersion(preset) },
                    containerColor = CueColors.AccentBlueSoft,
                    horizontalPadding = 9.dp,
                    verticalPadding = 4.dp
                ) {
                    Text(
                        text = "+ 派生「${preset.displayName}」",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = CueColors.AccentBlue
                    )
                }
            }
        }
    }
}

/**
 * 口述立场卡片：展示推断的真实立场、正负权重、评价词依据与事实核对情况，
 * 提供「一键衍生 3 个版本」与「重新生成」，并逐版本展示依据摘要、来源标注与切换 / 云端优化 / 回退操作。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StanceVersionSection(
    stanceReport: StanceReport?,
    versions: List<TimelineVersionEntity>,
    activeVersionName: String,
    isPlanning: Boolean,
    isDerivingStanceVersions: Boolean,
    stanceVersionMessage: String?,
    optimizingVersionId: Long?,
    hasCloudKey: Boolean,
    onSwitchVersion: (TimelineVersionEntity) -> Unit,
    onDeriveStanceVersions: () -> Unit,
    onRegenerateAllStanceVersions: () -> Unit,
    onRegenerateStanceVersion: (StanceVersionRole) -> Unit,
    onOptimizeVersionWithCloud: (TimelineVersionEntity) -> Unit,
    onRollbackVersionBasis: (TimelineVersionEntity) -> Unit
) {
    var showEvidence by remember { mutableStateOf(false) }
    val stanceVersions = versions.filter { it.stanceRole.isNotBlank() }
    val roleOrder = StanceVersionRole.entries.map { it.name }
    val orderedStanceVersions = stanceVersions.sortedWith(
        compareBy<TimelineVersionEntity> {
            val idx = roleOrder.indexOf(it.stanceRole)
            if (idx < 0) 99 else idx
        }.thenByDescending { it.createdAt }
    )
    val busy = isPlanning || isDerivingStanceVersions || optimizingVersionId != null

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text(
                text = "口述立场驱动 · 多版本自动衍生",
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                color = CueColors.InkPrimary,
                modifier = Modifier.weight(1f)
            )
            CueTag(text = "端侧规则（离线）", status = CueStatus.NEUTRAL, showDot = false)
        }
        Spacer(modifier = Modifier.height(4.dp))
        if (stanceReport == null) {
            Text(
                text = "暂无可分析的片段口述 / 字幕 / 事实核对；录制或导入素材后将自动推断立场。",
                fontSize = 10.sp,
                lineHeight = 14.sp,
                color = CueColors.InkSecondary
            )
        } else {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                CueTag(text = "真实立场：${stanceReport.stance.label}", status = stanceCueStatus(stanceReport.stance))
                CueTag(text = "置信 ${stanceReport.confidence}%", status = CueStatus.NEUTRAL, showDot = false)
                CueTag(
                    text = "正向 ${fmtStanceWeight(stanceReport.positiveWeight)} / 负向 ${fmtStanceWeight(stanceReport.negativeWeight)}",
                    status = when {
                        stanceReport.negativeWeight > stanceReport.positiveWeight -> CueStatus.ERROR
                        stanceReport.positiveWeight > 0f -> CueStatus.SUCCESS
                        else -> CueStatus.NEUTRAL
                    },
                    showDot = false
                )
            }
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = stanceReport.stanceLine,
                fontSize = 10.sp,
                lineHeight = 15.sp,
                color = CueColors.InkPrimary
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = stanceReport.summaryLine,
                fontSize = 10.sp,
                lineHeight = 14.sp,
                color = CueColors.InkSecondary
            )
            stanceReport.gaps.forEach { gap ->
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "· $gap",
                    fontSize = 10.sp,
                    lineHeight = 14.sp,
                    color = CueColors.InkMuted
                )
            }
            if (stanceReport.evidences.isNotEmpty()) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    CueTextAction(
                        text = if (showEvidence) "收起评价词依据（${stanceReport.evidences.size} 条）"
                        else "查看评价词依据（${stanceReport.evidences.size} 条）",
                        onClick = { showEvidence = !showEvidence },
                        status = CueStatus.NEUTRAL
                    )
                    Spacer(modifier = Modifier.weight(1f))
                    Text(
                        text = "已核对事实 ${stanceReport.verifiedFactCount} / ${stanceReport.factSupports.size} 条",
                        fontSize = 10.sp,
                        color = CueColors.InkSecondary
                    )
                }
                if (showEvidence) {
                    val orderByClip = stanceReport.clipImpressions.associate { it.clipId to it.orderIndex }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(CueColors.SurfaceMuted)
                            .padding(8.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        stanceReport.evidences.take(12).forEach { ev ->
                            val clipNo = ev.clipId?.let { orderByClip[it] }?.let { it + 1 }
                            val prefix = if (clipNo != null) "第 $clipNo 段 · " else ""
                            Text(
                                text = "· $prefix${ev.display()}",
                                fontSize = 10.sp,
                                lineHeight = 14.sp,
                                color = CueColors.InkPrimary
                            )
                        }
                        if (stanceReport.evidences.size > 12) {
                            Text(
                                text = "· … 其余 ${stanceReport.evidences.size - 12} 条按片段归入各版本依据摘要",
                                fontSize = 10.sp,
                                lineHeight = 14.sp,
                                color = CueColors.InkSecondary
                            )
                        }
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(6.dp))
        CuePrimaryButton(
            text = if (isDerivingStanceVersions) "正在按口述立场衍生 3 个版本…" else "一键衍生 3 个版本（种草 / 吐槽 / 日记）",
            onClick = onDeriveStanceVersions,
            modifier = Modifier.fillMaxWidth(),
            enabled = !busy && stanceReport != null,
            icon = Icons.Outlined.AutoFixHigh,
            loading = isDerivingStanceVersions
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = "端侧离线规则：从口述场记 / 字幕 / 事实核对抽取评价词并推断真实立场，自动规划 3 个版本草稿并保存为时间线版本" +
                "（版本名与编排随数据调整，首次衍生会先保存「原主时间线」）；不改写口述 / 字幕原文。",
            fontSize = 10.sp,
            lineHeight = 14.sp,
            color = CueColors.InkSecondary
        )
        if (stanceVersions.isNotEmpty()) {
            CueTextAction(
                text = "重新生成 3 个版本（按角色覆盖同名草稿）",
                onClick = onRegenerateAllStanceVersions,
                enabled = !busy,
                status = CueStatus.INFO
            )
        }
        stanceVersionMessage?.let { message ->
            Spacer(modifier = Modifier.height(4.dp))
            CueStatusBanner(message = message, status = CueStatus.INFO)
        }
        if (orderedStanceVersions.isNotEmpty()) {
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "版本依据摘要（${orderedStanceVersions.size} 个立场衍生版本；可切换、重新生成、云端优化或回退端侧版）",
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold,
                color = CueColors.InkPrimary
            )
            Spacer(modifier = Modifier.height(4.dp))
            orderedStanceVersions.forEach { ver ->
                StanceVersionBasisCard(
                    version = ver,
                    isCurrent = ver.name == activeVersionName,
                    isBusy = busy,
                    isOptimizing = optimizingVersionId == ver.id,
                    hasCloudKey = hasCloudKey,
                    onSwitchVersion = onSwitchVersion,
                    onRegenerateStanceVersion = onRegenerateStanceVersion,
                    onOptimizeVersionWithCloud = onOptimizeVersionWithCloud,
                    onRollbackVersionBasis = onRollbackVersionBasis
                )
                Spacer(modifier = Modifier.height(6.dp))
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StanceVersionBasisCard(
    version: TimelineVersionEntity,
    isCurrent: Boolean,
    isBusy: Boolean,
    isOptimizing: Boolean,
    hasCloudKey: Boolean,
    onSwitchVersion: (TimelineVersionEntity) -> Unit,
    onRegenerateStanceVersion: (StanceVersionRole) -> Unit,
    onOptimizeVersionWithCloud: (TimelineVersionEntity) -> Unit,
    onRollbackVersionBasis: (TimelineVersionEntity) -> Unit
) {
    var expanded by remember(version.id) { mutableStateOf(false) }
    val role = StanceVersionRole.fromNameSafe(version.stanceRole)
    val style = NarrativeStyle.fromNameSafe(version.narrativeStyle)
    val presetLabel = AudiencePreset.entries.firstOrNull { it.name == version.audiencePreset }?.displayName ?: "自定义"
    val isCloud = VersionBasisSource.isCloud(version.basisSource)
    val lines = remember(version.id, version.basisSummary) {
        version.basisSummary.lines().map { it.trimEnd() }.filter { it.isNotBlank() }
    }
    val collapsedCount = 5
    val cardShape = RoundedCornerShape(12.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(cardShape)
            .background(if (isCurrent) CueColors.AccentBlueSoft.copy(alpha = 0.45f) else CueColors.SurfaceMuted)
            .border(
                1.dp,
                if (isCurrent) CueColors.AccentBlue.copy(alpha = 0.30f) else CueColors.BorderHairline,
                cardShape
            )
            .padding(10.dp)
    ) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            CueTag(text = version.name, status = if (isCurrent) CueStatus.SUCCESS else CueStatus.NEUTRAL)
            CueTag(
                text = "${role?.displayName ?: "立场版本"} · ${style.displayName} · " +
                    String.format(Locale.US, "%.0fs", version.totalDurationMs / 1000f),
                status = CueStatus.NEUTRAL,
                showDot = false
            )
            CueTag(
                text = VersionBasisSource.label(version.basisSource),
                status = if (isCloud) CueStatus.INFO else CueStatus.NEUTRAL,
                showDot = false
            )
        }
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = "预设：$presetLabel · 配乐：${BgmTrack.fromNameSafe(version.bgmTrack).displayName} · " +
                "调色：${ColorLutPreset.fromNameSafe(version.colorLut).displayName}",
            fontSize = 10.sp,
            lineHeight = 14.sp,
            color = CueColors.InkSecondary
        )
        if (lines.isNotEmpty()) {
            Spacer(modifier = Modifier.height(4.dp))
            val shown = if (expanded) lines else lines.take(collapsedCount)
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                shown.forEach { line ->
                    val isHeader = line.startsWith("【") && line.endsWith("】")
                    Text(
                        text = line,
                        fontSize = 10.sp,
                        lineHeight = 15.sp,
                        fontWeight = if (isHeader) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (isHeader) CueColors.InkPrimary else CueColors.InkSecondary
                    )
                }
            }
            if (lines.size > collapsedCount) {
                CueTextAction(
                    text = if (expanded) "收起依据摘要" else "展开全部依据（${lines.size} 行）",
                    onClick = { expanded = !expanded },
                    status = CueStatus.INFO
                )
            }
        } else {
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "该版本暂无依据摘要（旧版或手动保存的版本）。",
                fontSize = 10.sp,
                lineHeight = 14.sp,
                color = CueColors.InkSecondary
            )
        }
        Spacer(modifier = Modifier.height(4.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            CueTonalButton(
                text = if (isCurrent) "当前应用版本" else "切到此版本",
                onClick = { onSwitchVersion(version) },
                enabled = !isCurrent && !isBusy,
                status = if (isCurrent) CueStatus.SUCCESS else CueStatus.INFO
            )
            if (role != null) {
                CueTonalButton(
                    text = "重新生成本版",
                    onClick = { onRegenerateStanceVersion(role) },
                    enabled = !isBusy,
                    status = CueStatus.NEUTRAL
                )
            }
            CueTonalButton(
                text = when {
                    isOptimizing -> "云端优化中…"
                    hasCloudKey -> "云端优化文案"
                    else -> "云端优化（需 Key）"
                },
                onClick = { onOptimizeVersionWithCloud(version) },
                enabled = !isBusy,
                status = CueStatus.INFO
            )
            if (isCloud) {
                CueTonalButton(
                    text = "回退端侧版",
                    onClick = { onRollbackVersionBasis(version) },
                    enabled = !isBusy,
                    status = CueStatus.WARNING
                )
            }
        }
        if (isOptimizing) {
            Spacer(modifier = Modifier.height(3.dp))
            Text(
                text = "正在云端优化角度与依据文案（仅上传版本名与端侧依据文本，不改动版本快照）…",
                fontSize = 10.sp,
                lineHeight = 14.sp,
                color = CueColors.AccentBlue
            )
        }
    }
}

private fun stanceCueStatus(stance: UserStance): CueStatus = when (stance) {
    UserStance.RECOMMEND, UserStance.LEAN_RECOMMEND -> CueStatus.SUCCESS
    UserStance.MIXED -> CueStatus.WARNING
    UserStance.NEUTRAL -> CueStatus.NEUTRAL
    UserStance.LEAN_AVOID, UserStance.AVOID -> CueStatus.ERROR
}

private fun fmtStanceWeight(value: Float): String = String.format(Locale.US, "%.1f", value)

