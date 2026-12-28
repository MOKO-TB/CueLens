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
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import com.cuelens.app.ui.components.CueSecondaryButton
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
import androidx.compose.material.icons.outlined.HealthAndSafety
import androidx.compose.material.icons.outlined.Inventory2
import java.io.File
import java.util.Locale

// Extracted verbatim from EditStudioScreen.kt for maintainability (zero behavior change).

@Composable
internal fun EditExportDockCard(
    burnOverlaysOnExport: Boolean,
    onToggleBurnOverlays: (Boolean) -> Unit,
    onOpenReadingCheck: () -> Unit,
    blurPasserbyFaces: Boolean,
    onToggleBlurPasserby: (Boolean) -> Unit,
    aiDisclosureEnabled: Boolean,
    onToggleDisclosure: (Boolean) -> Unit,
    voiceEnhanceDspEnabled: Boolean = false,
    onToggleVoiceEnhanceDsp: (Boolean) -> Unit = {},
    includedCount: Int,
    activeBgm: BgmTrack,
    activeLut: ColorLutPreset,
    activeAspect: ExportAspectRatio = ExportAspectRatio.ORIGINAL,
    activeScope: SharingScope = SharingScope.PUBLIC,
    onChangeAspectRatio: (ExportAspectRatio) -> Unit = {},
    onChangeSharingScope: (SharingScope) -> Unit = {},
    onOpenRightsReceipt: () -> Unit = {},
    onOpenAiTransparency: () -> Unit = {},
    onOpenCreationReceipt: () -> Unit = {},
    sfxCount: Int,
    motionCount: Int,
    exportStatus: ExportStatus,
    subtitleExportPath: String?,
    otioExportPath: String? = null,
    lastExportPath: String?,
    onTriggerExport: () -> Unit,
    batchExport: BatchExportState = BatchExportState(),
    batchSelectedAspects: List<ExportAspectRatio> = BatchExportLogic.DEFAULT_BATCH_SELECTION,
    onToggleBatchAspect: (ExportAspectRatio) -> Unit = {},
    onTriggerBatchExport: () -> Unit = {},
    onSkipFailedBatchItem: () -> Unit = {},
    onRetryFailedBatchItem: () -> Unit = {},
    onRetryUnfinishedBatchItems: () -> Unit = {},
    onDismissBatchExport: () -> Unit = {},
    onOpenShareReview: () -> Unit = {},
    onExportSubtitle: (String) -> Unit,
    onExportOtioProject: () -> Unit = {},
    chapterCount: Int = 0,
    includeChaptersInOtio: Boolean = true,
    onOpenReleasePack: () -> Unit = {},
    onOpenPrePublishCheck: () -> Unit = {},
    onShareSubtitle: (String) -> Unit,
    onOpenMedia: (path: String, shareMode: Boolean) -> Unit
) {
    StudioCard(cornerRadius = 20.dp, contentPadding = 16.dp) {
        Text("分享范围与隐私策略（自动同步路人脱敏与 AI 声明）", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = CueColors.InkPrimary)
        Spacer(modifier = Modifier.height(6.dp))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(SharingScope.entries, key = { it.name }) { scope ->
                val sel = scope == activeScope
                StudioPill(
                    onClick = { onChangeSharingScope(scope) },
                    containerColor = if (sel) CueColors.InkPrimary else CueColors.SurfaceMuted,
                    borderColor = if (sel) null else CueColors.BorderHairline,
                    horizontalPadding = 10.dp,
                    verticalPadding = 0.dp,
                    cornerRadius = CueDimens.radiusMd,
                    minHeight = 36.dp,
                    minTouchTarget = true
                ) {
                    Text(
                        text = scope.displayName,
                        fontSize = CueTypography.noteSize,
                        lineHeight = CueTypography.noteLine,
                        fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal,
                        color = if (sel) CueColors.OnInkPrimary else CueColors.InkPrimary
                    )
                }
            }
        }
        Spacer(modifier = Modifier.height(4.dp))
        Text(activeScope.summary, fontSize = CueTypography.noteSize, lineHeight = CueTypography.noteLine, color = CueColors.InkSecondary)
        Spacer(modifier = Modifier.height(10.dp))

        Text("目标发布画幅（同步写入系统相册 Movies/CueLens）", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = CueColors.InkPrimary)
        Spacer(modifier = Modifier.height(6.dp))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(ExportAspectRatio.entries, key = { it.name }) { ratio ->
                val sel = ratio == activeAspect
                StudioPill(
                    onClick = { onChangeAspectRatio(ratio) },
                    containerColor = if (sel) CueColors.InkPrimary else CueColors.SurfaceMuted,
                    horizontalPadding = 10.dp,
                    verticalPadding = 5.dp
                ) {
                    Text(
                        text = ratio.displayName,
                        fontSize = 11.sp,
                        fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (sel) CueColors.OnInkPrimary else CueColors.InkPrimary
                    )
                }
            }
        }
        Spacer(modifier = Modifier.height(10.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("烧录双语字幕、矢量动效与 AI 角标", fontSize = 13.sp, color = CueColors.InkPrimary, fontWeight = FontWeight.Medium)
                Text("将中英双行字幕与弹入标题/价格动效卡硬件写入成片", fontSize = 11.sp, color = CueColors.InkSecondary)
            }
            Switch(checked = burnOverlaysOnExport, onCheckedChange = onToggleBurnOverlays)
        }
        ReadingCheckEntry(burnOverlaysOnExport, onOpenReadingCheck)

        Spacer(modifier = Modifier.height(4.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("路人人脸自动隐私脱敏（端侧检测）", fontSize = 13.sp, color = CueColors.InkPrimary, fontWeight = FontWeight.Medium)
                Text("保留主讲人脸，自动马赛克旁观/边缘路人防侵权", fontSize = 11.sp, color = CueColors.InkSecondary)
            }
            Switch(checked = blurPasserbyFaces, onCheckedChange = onToggleBlurPasserby)
        }

        Spacer(modifier = Modifier.height(4.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("附带 AI 辅助制作声明", fontSize = 13.sp, color = CueColors.InkPrimary, fontWeight = FontWeight.Medium)
                Text("遵守素材与权益透明披露规范", fontSize = 11.sp, color = CueColors.InkSecondary)
            }
            Switch(checked = aiDisclosureEnabled, onCheckedChange = onToggleDisclosure)
        }

        Spacer(modifier = Modifier.height(4.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("端侧基础降噪(DSP)", fontSize = 13.sp, color = CueColors.InkPrimary, fontWeight = FontWeight.Medium)
                Text(
                    "人声/口述原声与配音：高通 + 噪音底估计 + 平滑门限（规则 DSP，非 AI 模型，离线；默认关闭）",
                    fontSize = 11.sp,
                    color = CueColors.InkSecondary
                )
            }
            Switch(checked = voiceEnhanceDspEnabled, onCheckedChange = onToggleVoiceEnhanceDsp)
        }

        Spacer(modifier = Modifier.height(10.dp))
        // 一句话发布物料包入口：解析 → 方案预览 → 确认后依次产出（沿用下方导出的全部门禁）
        CueTonalButton(
            text = "一句话发布物料包 · 成片 + 封面 + 长图 + 文案 + 章节 + 回执",
            onClick = onOpenReleasePack,
            status = CueStatus.INFO,
            icon = Icons.Outlined.Inventory2,
            compact = false,
            modifier = Modifier.fillMaxWidth()
        )

        Spacer(modifier = Modifier.height(10.dp))
        // 发布前合规总检入口：仅作提示与引导，不改变下方导出按钮的既有门禁（任务卡 07 换画面、任务卡 08 原意检查均已并入）
        CueTonalButton(
            text = "发布前合规总检（逐项体检与去处理）",
            onClick = onOpenPrePublishCheck,
            status = CueStatus.INFO,
            icon = Icons.Outlined.HealthAndSafety,
            compact = false,
            modifier = Modifier.fillMaxWidth()
        )

        Spacer(modifier = Modifier.height(10.dp))
        Button(
            onClick = onTriggerExport,
            enabled = includedCount > 0 && exportStatus !is ExportStatus.Running && !batchExport.isActive,
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(
                containerColor = CueColors.InkPrimary,
                contentColor = CueColors.OnInkPrimary
            )
        ) {
            val extras = buildList {
                if (activeLut != ColorLutPreset.ORIGINAL) add(activeLut.displayName)
                if (blurPasserbyFaces) add("人脸脱敏")
                if (voiceEnhanceDspEnabled) add("DSP降噪")
                if (activeBgm != BgmTrack.NONE) add(activeBgm.displayName)
                if (sfxCount > 0) add("${sfxCount}音效")
                if (motionCount > 0) add("${motionCount}动效")
            }
            val suffix = if (extras.isNotEmpty()) " · ${extras.joinToString("+")}" else ""
            Text("Media3 本地导出 MP4 ($includedCount 段$suffix)", fontWeight = FontWeight.SemiBold)
        }

        Spacer(modifier = Modifier.height(12.dp))
        BatchExportSection(
            includedCount = includedCount,
            exportStatus = exportStatus,
            batchExport = batchExport,
            selectedAspects = batchSelectedAspects,
            onToggleAspect = onToggleBatchAspect,
            onTriggerBatchExport = onTriggerBatchExport,
            onSkipFailed = onSkipFailedBatchItem,
            onRetryFailed = onRetryFailedBatchItem,
            onRetryUnfinished = onRetryUnfinishedBatchItems,
            onDismissResult = onDismissBatchExport,
            onOpenMedia = onOpenMedia
        )

        Spacer(modifier = Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = { onExportSubtitle("srt") },
                enabled = includedCount > 0,
                modifier = Modifier.weight(1f)
            ) {
                Text("导出 .SRT", fontSize = 11.sp, color = CueColors.InkPrimary, maxLines = 1, softWrap = false)
            }
            OutlinedButton(
                onClick = { onExportSubtitle("ass") },
                enabled = includedCount > 0,
                modifier = Modifier.weight(1f)
            ) {
                Text("导出 .ASS", fontSize = 11.sp, color = CueColors.InkPrimary, maxLines = 1, softWrap = false)
            }
            OutlinedButton(
                onClick = onExportOtioProject,
                enabled = includedCount > 0,
                modifier = Modifier.weight(1f)
            ) {
                Text("导出 .OTIO", fontSize = 11.sp, color = CueColors.AccentBlue, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
            }
        }
        if (chapterCount > 0) {
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = if (includeChaptersInOtio) {
                    "OTIO 工程将写入 $chapterCount 个章节标记（仅元数据，不改动成片画面；可在「自动章节与小标题」卡片中关闭）"
                } else {
                    "OTIO 工程不写入章节标记（可在「自动章节与小标题」卡片中开启）"
                },
                fontSize = 10.sp,
                lineHeight = 13.sp,
                color = CueColors.InkSecondary
            )
        }
        otioExportPath?.let { opath ->
            Spacer(modifier = Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "NLE 工程：${opath.substringAfterLast('/').substringAfterLast('\\')}",
                    fontSize = 10.sp,
                    color = CueColors.AccentBlue,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = { onShareSubtitle(opath) }) {
                    Text("分享 OTIO", fontSize = 10.sp, color = CueColors.AccentBlue, maxLines = 1, softWrap = false)
                }
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
        OutlinedButton(
            onClick = onOpenShareReview,
            enabled = includedCount > 0,
            modifier = Modifier.fillMaxWidth()
        ) {
            Icon(Icons.Outlined.PhotoLibrary, contentDescription = null, modifier = Modifier.size(15.dp), tint = CueColors.AccentBlue)
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                "分享回顾长图：封面 / 章节 / 金句 / 已核对事实（存相册或分享）",
                fontSize = 11.sp,
                color = CueColors.InkPrimary
            )
        }
        Spacer(modifier = Modifier.height(6.dp))
        OutlinedButton(
            onClick = onOpenRightsReceipt,
            modifier = Modifier.fillMaxWidth()
        ) {
            Icon(Icons.Outlined.VerifiedUser, contentDescription = null, modifier = Modifier.size(15.dp), tint = CueColors.AccentEmerald)
            Spacer(modifier = Modifier.width(6.dp))
            Text("查看素材权益、版权与 AI 透明披露单", fontSize = 11.sp, color = CueColors.InkPrimary)
        }
        Spacer(modifier = Modifier.height(6.dp))
        OutlinedButton(
            onClick = onOpenAiTransparency,
            modifier = Modifier.fillMaxWidth()
        ) {
            Icon(Icons.AutoMirrored.Outlined.FactCheck, contentDescription = null, modifier = Modifier.size(15.dp), tint = CueColors.AccentBlue)
            Spacer(modifier = Modifier.width(6.dp))
            Text("AI 决策说明：片段依据 / 引擎标签 / 数据流", fontSize = 11.sp, color = CueColors.InkPrimary)
        }
        Spacer(modifier = Modifier.height(6.dp))
        OutlinedButton(
            onClick = onOpenCreationReceipt,
            modifier = Modifier.fillMaxWidth()
        ) {
            Icon(Icons.Outlined.Description, contentDescription = null, modifier = Modifier.size(15.dp), tint = CueColors.AccentBlue)
            Spacer(modifier = Modifier.width(6.dp))
            Text("可验证创作回执 / 成片数据护照（SHA-256 · JSON）", fontSize = 11.sp, color = CueColors.InkPrimary)
        }
        subtitleExportPath?.let { path ->
            Spacer(modifier = Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "外挂字幕已就绪：${path.substringAfterLast('/')}",
                    fontSize = 11.sp,
                    color = CueColors.AccentEmerald,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = { onShareSubtitle(path) }) {
                    Text("分享字幕", fontSize = 11.sp, color = CueColors.AccentBlue)
                }
            }
        }

        if (exportStatus == ExportStatus.Idle && !lastExportPath.isNullOrBlank()) {
            CueTextAction("播放上次成片", onClick = { onOpenMedia(lastExportPath, false) })
        }
    }
}

@Composable
internal fun ExportResultCard(
    exportStatus: ExportStatus,
    lastExportPath: String?,
    onRetryExport: () -> Unit,
    onRetryGallerySave: () -> Unit,
    onReturnToEdit: () -> Unit,
    onOpenMedia: (String, Boolean) -> Unit,
    onOpenCreationReceipt: () -> Unit,
    onOpenPublishPack: () -> Unit,
    onOpenFeedback: () -> Unit
) {
    if (exportStatus == ExportStatus.Idle) return
    val phase = exportStatus.resultPhase()
    val tone = when (phase) {
        ExportPhase.FAILED -> CueColors.AccentCoralInk
        ExportPhase.GALLERY_FAILED -> CueColors.AccentAmberInk
        ExportPhase.SAVED, ExportPhase.LOCAL -> CueColors.AccentEmeraldInk
        else -> CueColors.AccentBlue
    }
    val symbol = when (phase) {
        ExportPhase.FAILED, ExportPhase.GALLERY_FAILED -> Icons.Outlined.WarningAmber
        ExportPhase.SAVED, ExportPhase.LOCAL -> Icons.Outlined.CheckCircle
        else -> Icons.Outlined.MovieCreation
    }
    StudioCard(cornerRadius = 24.dp, contentPadding = 14.dp, borderColor = tone.copy(alpha = .32f)) {
        Row(Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(34.dp).clip(CircleShape).background(tone.copy(alpha = .12f)),
                contentAlignment = Alignment.Center) {
                Icon(symbol, null, Modifier.size(20.dp), tint = tone)
            }
            Spacer(Modifier.width(9.dp))
            // 只播报阶段变化。进度条仍可按需查询，避免百分比每次更新都打断读屏。
            Text(phase.title, Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite }, color = CueColors.InkPrimary,
                fontWeight = FontWeight.Bold, fontSize = 16.sp, lineHeight = 22.sp)
            if (exportStatus is ExportStatus.Running) {
                Text("${exportStatus.progressPercent.coerceIn(0, 100)}%",
                    modifier = Modifier.clearAndSetSemantics {}, color = tone, fontWeight = FontWeight.Bold)
            }
        }
        Spacer(Modifier.height(8.dp))
        when (exportStatus) {
            is ExportStatus.Running -> {
                LinearProgressIndicator(
                    progress = { exportStatus.progressPercent.coerceIn(0, 100) / 100f },
                    modifier = Modifier.fillMaxWidth().height(5.dp).clip(CircleShape),
                    color = CueColors.AccentBlue, trackColor = CueColors.SurfaceMuted
                )
                Spacer(Modifier.height(8.dp))
                ResultNote("正在本地合成画面和声音，请等待导出完成。")
            }
            is ExportStatus.Success -> {
                val galleryEntry = exportStatus.galleryUri
                when (phase) {
                    ExportPhase.SAVED -> ResultNote("已导出并保存至系统相册（Movies/CueLens）")
                    ExportPhase.GALLERY_FAILED -> {
                        ResultNote("本地成片已导出，但写入系统相册失败；本地成片已通过校验，可播放 / 分享，相册中没有本次条目。可重试保存，无需重新合成。")
                        ResultNote(exportStatus.galleryError.orEmpty(), warning = true)
                    }
                    ExportPhase.RETRYING -> {
                        LinearProgressIndicator(Modifier.fillMaxWidth(), color = CueColors.AccentBlue)
                        ResultNote("正在重试写入系统相册，仍可播放本地成片。")
                    }
                    else -> ResultNote("本地成片已生成，可播放或分享；尚未确认保存到系统相册。")
                }
                if (phase == ExportPhase.GALLERY_FAILED || phase == ExportPhase.RETRYING) {
                    Spacer(Modifier.height(8.dp))
                    CuePrimaryButton("重试保存到相册", onRetryGallerySave, Modifier.fillMaxWidth(),
                        enabled = !exportStatus.galleryRetryInFlight, loading = exportStatus.galleryRetryInFlight)
                    CueTextAction("返回编辑", onClick = onReturnToEdit, modifier = Modifier.fillMaxWidth())
                }
                Spacer(Modifier.height(6.dp))
                ExportActionPair(
                    "播放成片", { onOpenMedia(exportStatus.outputPath, false) },
                    "分享", { onOpenMedia(exportStatus.outputPath, true) }
                )
                var expanded by remember(exportStatus.outputPath) { mutableStateOf(false) }
                CueTextAction(if (expanded) "收起文件与发布工具" else "文件与发布工具",
                    onClick = { expanded = !expanded }, modifier = Modifier.fillMaxWidth())
                if (expanded) {
                    ResultNote(when {
                        !exportStatus.savedToGallery -> "相册条目：尚未确认写入"
                        galleryEntry.isNullOrBlank() -> "相册条目：已写入系统相册 Movies/CueLens"
                        galleryEntry.startsWith("content://") -> "相册条目：$galleryEntry"
                        else -> "相册文件：$galleryEntry"
                    })
                    ResultNote("本地工作副本：${exportStatus.outputPath}")
                    if (phase == ExportPhase.GALLERY_FAILED) ResultNote("本地成片已通过校验")
                    if (exportStatus.aiDisclosed) ResultNote("含 AI 辅助声明")
                    CueTextAction("查看创作回执", onClick = onOpenCreationReceipt, modifier = Modifier.fillMaxWidth())
                    CueTextAction("生成封面和发布文案", onClick = onOpenPublishPack, modifier = Modifier.fillMaxWidth())
                    CueTextAction("记录体验反馈（匿名）", onClick = onOpenFeedback, modifier = Modifier.fillMaxWidth())
                }
            }
            is ExportStatus.Failed -> {
                ResultNote("合成未完成：本次没有生成新成片，也没有写入系统相册；工程与上次成功成片已保留。")
                ResultNote(exportStatus.message, warning = true)
                Spacer(Modifier.height(8.dp))
                ExportActionPair("重试导出", onRetryExport, "返回编辑", onReturnToEdit)
                lastExportPath?.takeIf { it.isNotBlank() }?.let { prev ->
                    CueTextAction("上次成功成片仍保留 · 播放", onClick = { onOpenMedia(prev, false) },
                        modifier = Modifier.fillMaxWidth())
                }
            }
            ExportStatus.Idle -> Unit
        }
    }
}

@Composable
private fun ResultNote(message: String, warning: Boolean = false) {
    Text(message, fontSize = 13.sp, lineHeight = 19.sp,
        color = if (warning) CueColors.AccentCoralInk else CueColors.InkSecondary)
}

@Composable
private fun ExportActionPair(
    primary: String, onPrimary: () -> Unit, secondary: String, onSecondary: () -> Unit
) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (maxWidth.value < 218 * LocalConfiguration.current.fontScale) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                CuePrimaryButton(primary, onPrimary, Modifier.fillMaxWidth())
                CueSecondaryButton(secondary, onSecondary, Modifier.fillMaxWidth())
            }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                CuePrimaryButton(primary, onPrimary, Modifier.weight(1f))
                CueSecondaryButton(secondary, onSecondary, Modifier.weight(1f))
            }
        }
    }
}

@Composable
internal fun OpenFilmCompactAiCard(
    editPrompt: String,
    onEditPromptChange: (String) -> Unit,
    quickDirectives: List<String>,
    vlmConfig: VlmConfig,
    selectedClip: ClipEntity?,
    targetPointClipOnly: Boolean,
    onTogglePointClipOnly: (Boolean) -> Unit,
    chatMessages: List<AgentChatMessage>,
    canUndo: Boolean,
    clipsNotEmpty: Boolean,
    isPlanning: Boolean,
    planSummaryNote: String?,
    edgeNarrativeDraft: EdgeNarrativeDraft? = null,
    onUndoCut: () -> Unit,
    onAutoTrimAll: () -> Unit,
    onClearChat: () -> Unit,
    onRunEdit: () -> Unit
) {
    val localCtx = LocalContext.current
    var edgeAsrReady by remember(vlmConfig, localCtx) {
        mutableStateOf(EdgeAsrModelManager.isAnyModelAvailableFast(localCtx))
    }
    LaunchedEffect(localCtx) {
        withContext(Dispatchers.IO) {
            EdgeAsrModelManager.ensureBundledModelExtracted(localCtx)
            edgeAsrReady = EdgeAsrModelManager.isAnyModelAvailableFast(localCtx)
        }
    }
    StudioCard(cornerRadius = 18.dp, contentPadding = 12.dp) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = if (vlmConfig.hasValidKey) "OpenFilm AI 助手" else "端侧 AI 剪辑师",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = CueColors.InkPrimary,
                    maxLines = 1,
                    softWrap = false
                )
                if (edgeAsrReady) {
                    StudioPill(
                        onClick = {},
                        containerColor = CueColors.TintMintSoft,
                        horizontalPadding = 6.dp,
                        verticalPadding = 2.dp,
                        cornerRadius = 6.dp
                    ) {
                        Text("离线听写就绪", fontSize = 9.sp, color = CueColors.AccentEmerald, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                if (chatMessages.isNotEmpty()) {
                    StudioPill(
                        onClick = onClearChat,
                        containerColor = CueColors.SurfaceMuted,
                        horizontalPadding = 7.dp,
                        verticalPadding = 3.dp,
                        cornerRadius = 8.dp
                    ) {
                        Text("清对话", fontSize = 10.sp, color = CueColors.InkSecondary, maxLines = 1, softWrap = false)
                    }
                }
                if (canUndo) {
                    StudioPill(
                        onClick = onUndoCut,
                        containerColor = CueColors.AccentCoralSoft,
                        borderColor = CueColors.AccentCoralBorder,
                        horizontalPadding = 8.dp,
                        verticalPadding = 3.dp,
                        cornerRadius = 8.dp
                    ) {
                        Text("撤销", fontSize = 10.sp, color = CueColors.AccentCoral, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(6.dp))
        // Point-and-Ask 作用域选择器
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            StudioPill(
                onClick = { onTogglePointClipOnly(false) },
                modifier = Modifier.weight(1f),
                containerColor = if (!targetPointClipOnly) CueColors.InkPrimary else CueColors.SurfaceMuted,
                horizontalPadding = 8.dp,
                verticalPadding = 0.dp,
                cornerRadius = CueDimens.radiusSm,
                minHeight = 36.dp,
                minTouchTarget = true
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = CueLineIcons.FullTimeline,
                        contentDescription = null,
                        tint = if (!targetPointClipOnly) CueColors.OnInkPrimary else CueColors.InkSecondary,
                        modifier = Modifier.size(13.dp)
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = "全片编排",
                        fontSize = CueTypography.noteSize,
                        lineHeight = CueTypography.noteLine,
                        fontWeight = if (!targetPointClipOnly) FontWeight.Bold else FontWeight.Normal,
                        color = if (!targetPointClipOnly) CueColors.OnInkPrimary else CueColors.InkSecondary,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
            val clipLabel = selectedClip?.let { "#${it.timelineOrder + 1}" } ?: "未选"
            StudioPill(
                onClick = { if (selectedClip != null) onTogglePointClipOnly(true) },
                modifier = Modifier.weight(1f),
                containerColor = if (targetPointClipOnly) CueColors.AccentBlue else CueColors.SurfaceMuted,
                horizontalPadding = 8.dp,
                verticalPadding = 0.dp,
                cornerRadius = CueDimens.radiusSm,
                minHeight = 36.dp,
                minTouchTarget = true
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = CueLineIcons.TargetClip,
                        contentDescription = null,
                        tint = if (targetPointClipOnly) CueColors.OnInkPrimary else CueColors.InkSecondary,
                        modifier = Modifier.size(13.dp)
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = "仅改片段 $clipLabel",
                        fontSize = CueTypography.noteSize,
                        lineHeight = CueTypography.noteLine,
                        fontWeight = if (targetPointClipOnly) FontWeight.Bold else FontWeight.Normal,
                        color = if (targetPointClipOnly) CueColors.OnInkPrimary else CueColors.InkSecondary,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }

        // OpenFilm 多轮追问对话流（只显示最近 3 条以保持紧凑）
        if (chatMessages.isNotEmpty()) {
            Spacer(modifier = Modifier.height(6.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(CueColors.SurfaceMuted)
                    .padding(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                chatMessages.takeLast(3).forEach { msg ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = if (msg.isUser) Arrangement.End else Arrangement.Start
                    ) {
                        Column(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (msg.isUser) CueColors.AccentBlueSoft else CueColors.CardSurface)
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                        ) {
                            Text(
                                text = (if (msg.isUser) "你：" else "AI：") + msg.text,
                                fontSize = 10.sp,
                                color = CueColors.InkPrimary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (!msg.isUser && msg.diagnosticNote.isNotBlank()) {
                                Text(
                                    text = "Look 自检：${msg.diagnosticNote}",
                                    fontSize = 9.sp,
                                    color = CueColors.AccentEmerald,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(8.dp))
        OutlinedTextField(
            value = editPrompt,
            onValueChange = onEditPromptChange,
            label = { Text("输入剪辑指令（支持分段精修/配音/双语）", fontSize = 11.sp) },
            placeholder = { Text("例：把这段慢放0.75x并加叠化转场", fontSize = 11.sp) },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true
        )
        Spacer(modifier = Modifier.height(6.dp))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(quickDirectives, key = { it }) { chipText ->
                StudioPill(
                    onClick = { onEditPromptChange(chipText) },
                    containerColor = CueColors.AccentBlueSoft,
                    horizontalPadding = 8.dp,
                    verticalPadding = 4.dp,
                    cornerRadius = 8.dp
                ) {
                    Text(chipText, fontSize = 10.sp, color = CueColors.AccentBlue, maxLines = 1, softWrap = false)
                }
            }
        }

        Spacer(modifier = Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StudioPill(
                onClick = { if (clipsNotEmpty) onAutoTrimAll() },
                modifier = Modifier.weight(1f),
                containerColor = CueColors.CardSurface,
                borderColor = CueColors.BorderHairline,
                horizontalPadding = 10.dp,
                verticalPadding = 0.dp,
                cornerRadius = CueDimens.radiusMd,
                minHeight = 44.dp,
                minTouchTarget = true
            ) {
                Text("去首尾废帧", fontSize = CueTypography.captionSize, lineHeight = CueTypography.captionLine, color = CueColors.InkPrimary, fontWeight = CueTypography.emphasisWeight, maxLines = 1, softWrap = false)
            }
            StudioPill(
                onClick = { if (!isPlanning && clipsNotEmpty) onRunEdit() },
                modifier = Modifier.weight(1.45f),
                containerColor = if (!isPlanning && clipsNotEmpty) CueColors.AccentBlue else CueColors.SurfaceMuted,
                horizontalPadding = 10.dp,
                verticalPadding = 0.dp,
                cornerRadius = CueDimens.radiusMd,
                minHeight = 44.dp,
                minTouchTarget = true,
                enabled = !isPlanning && clipsNotEmpty
            ) {
                if (isPlanning) {
                    Text("AI 编排中...", fontSize = CueTypography.captionSize, lineHeight = CueTypography.captionLine, color = CueColors.OnInkPrimary, fontWeight = CueTypography.emphasisWeight, maxLines = 1, softWrap = false)
                } else {
                    Text(
                        text = if (targetPointClipOnly) "定点精修当前片段" else "执行 AI 一键剪辑",
                        fontSize = CueTypography.captionSize,
                        lineHeight = CueTypography.captionLine,
                        color = CueColors.OnInkPrimary,
                        fontWeight = CueTypography.emphasisWeight,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }

        planSummaryNote?.let { note ->
            Spacer(modifier = Modifier.height(6.dp))
            Text(text = note, fontSize = 10.sp, color = CueColors.AccentBlue, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }

        edgeNarrativeDraft?.let { draft ->
            Spacer(modifier = Modifier.height(8.dp))
            EdgeNarrativeDraftCard(draft = draft)
        }
    }
}

/**
 * 端侧离线叙事方案卡片（AI 助手卡内）：
 * 如实标注引擎来源与是否使用端侧小模型（当前构建未集成端侧推理运行时 → 始终为「未使用端侧模型 · 规则回退」并给出原因），
 * 展示叙事方案、分镜、口播要点与字幕文案；沿用 CueColors / CueTypography / CueTag / CueStatus。
 */
@Composable
internal fun EdgeNarrativeDraftCard(draft: EdgeNarrativeDraft) {
    val plan = draft.plan
    val accent = if (draft.usedEdgeModel) CueColors.AccentEmerald else CueColors.AccentBlue
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(CueColors.SurfaceSubtle)
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "端侧离线叙事方案（分镜 · 口播要点 · 字幕文案）",
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                color = CueColors.InkPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Spacer(modifier = Modifier.width(6.dp))
            CueTag(
                text = draft.enginePillText,
                status = if (draft.usedEdgeModel) CueStatus.SUCCESS else CueStatus.NEUTRAL
            )
        }
        Text(
            text = draft.engineStatusText,
            fontSize = 9.sp,
            lineHeight = 13.sp,
            color = if (draft.usedEdgeModel) CueColors.AccentEmerald else CueColors.InkSecondary
        )
        Text(
            text = "叙事方案：${plan.summary}",
            fontSize = 10.sp,
            lineHeight = 14.sp,
            color = CueColors.InkPrimary,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis
        )
        if (plan.storyboard.isNotEmpty()) {
            Text(
                text = "分镜（保留 ${draft.includedCount} / 共 ${plan.storyboard.size} 段）",
                fontSize = 9.sp,
                fontWeight = FontWeight.SemiBold,
                color = accent
            )
            plan.storyboard.forEach { item ->
                val decision = if (item.included) "保留" else "备用"
                val subtitlePart = if (item.subtitle.isNotBlank()) "｜字幕：${item.subtitle}" else ""
                Text(
                    text = "${item.orderIndex + 1}. 片段#${item.clipId} · ${item.role} · ${item.shotType.label} · $decision｜${item.purpose}$subtitlePart",
                    fontSize = 9.sp,
                    lineHeight = 13.sp,
                    color = if (item.included) CueColors.InkPrimary else CueColors.InkSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        if (plan.voiceoverPoints.isNotEmpty()) {
            Text(
                text = "口播要点",
                fontSize = 9.sp,
                fontWeight = FontWeight.SemiBold,
                color = accent
            )
            plan.voiceoverPoints.forEachIndexed { idx, point ->
                Text(
                    text = "${idx + 1}. $point",
                    fontSize = 9.sp,
                    lineHeight = 13.sp,
                    color = CueColors.InkPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        Text(
            text = "字幕文案",
            fontSize = 9.sp,
            fontWeight = FontWeight.SemiBold,
            color = accent
        )
        if (plan.subtitleCopy.isEmpty()) {
            Text(
                text = "无真实口述 / 字幕草稿，不生成字幕文案（不编造）",
                fontSize = 9.sp,
                lineHeight = 13.sp,
                color = CueColors.InkSecondary
            )
        } else {
            plan.subtitleCopy.forEach { copy ->
                val sourceLabel = when (copy.source) {
                    "MODEL_COPY" -> "端侧小模型改写"
                    "VOICE_NOTE" -> "真实口述"
                    else -> "字幕草稿"
                }
                Text(
                    text = "片段#${copy.clipId}：${copy.text}（$sourceLabel）",
                    fontSize = 9.sp,
                    lineHeight = 13.sp,
                    color = CueColors.InkPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        Text(
            text = "协议 ${draft.protocolVersion} · 提示词 ${draft.promptVersion}" +
                if (draft.usedEdgeModel) " · 模型 ${draft.modelDisplayName.ifBlank { draft.modelId }}（${draft.latencyMs}ms）"
                else " · 规则底稿 ${draft.ruleEngineLabel} · 未调用/未采用端侧小模型",
            fontSize = 8.sp,
            lineHeight = 11.sp,
            color = CueColors.InkSecondary
        )
    }
}

@Composable
internal fun StyleBgmLutCard(
    activeStyle: NarrativeStyle,
    activeBgm: BgmTrack,
    customBgmName: String,
    customBgmBpm: Int,
    activeLut: ColorLutPreset,
    activeSubtitleStyle: SubtitleStylePreset = SubtitleStylePreset.CLASSIC_DARK,
    targetDurationSec: Int,
    onChangeStyle: (NarrativeStyle) -> Unit,
    onChangeTargetDuration: (Int) -> Unit,
    onChangeBgm: (BgmTrack) -> Unit,
    onPickCustomBgm: () -> Unit,
    onClearCustomBgm: () -> Unit,
    onChangeLut: (ColorLutPreset) -> Unit,
    onChangeSubtitleStyle: (SubtitleStylePreset) -> Unit = {}
) {
    StudioCard(cornerRadius = 18.dp, contentPadding = 12.dp) {
        Text("叙事节奏与目标成片时长", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = CueColors.InkSecondary)
        Spacer(modifier = Modifier.height(6.dp))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(NarrativeStyle.entries, key = { it.name }) { style ->
                val selected = style == activeStyle
                StudioPill(
                    onClick = { onChangeStyle(style) },
                    containerColor = if (selected) CueColors.InkPrimary else CueColors.SurfaceMuted,
                    horizontalPadding = 10.dp,
                    verticalPadding = 5.dp,
                    cornerRadius = 8.dp
                ) {
                    Text(
                        text = style.displayName,
                        fontSize = 10.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (selected) CueColors.OnInkPrimary else CueColors.InkPrimary,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
            items(listOf(0 to "自动", 15 to "15s", 30 to "30s"), key = { it.first }) { (sec, label) ->
                val selected = targetDurationSec == sec
                StudioPill(
                    onClick = { onChangeTargetDuration(sec) },
                    containerColor = if (selected) CueColors.AccentBlueSoft else CueColors.SurfaceMuted,
                    borderColor = if (selected) CueColors.AccentBlue else null,
                    horizontalPadding = 10.dp,
                    verticalPadding = 5.dp,
                    cornerRadius = 8.dp
                ) {
                    Text(
                        text = label,
                        fontSize = 10.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (selected) CueColors.AccentBlue else CueColors.InkSecondary,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))
        Text("原创配乐（口述自动降音 / 支持本地 BPM 测拍）", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = CueColors.InkSecondary)
        Spacer(modifier = Modifier.height(6.dp))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            item {
                if (customBgmName.isNotBlank()) {
                    StudioPill(
                        onClick = onClearCustomBgm,
                        containerColor = CueColors.AccentEmeraldSoft,
                        borderColor = CueColors.AccentEmerald,
                        horizontalPadding = 10.dp,
                        verticalPadding = 5.dp,
                        cornerRadius = 8.dp
                    ) {
                        Text("$customBgmName (${customBgmBpm}BPM) ✕", fontSize = 10.sp, color = CueColors.AccentEmerald, maxLines = 1, softWrap = false)
                    }
                } else {
                    StudioPill(
                        onClick = onPickCustomBgm,
                        containerColor = CueColors.AccentBlueSoft,
                        horizontalPadding = 10.dp,
                        verticalPadding = 5.dp,
                        cornerRadius = 8.dp
                    ) {
                        Text("+ 本地配乐", fontSize = 10.sp, color = CueColors.AccentBlue, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
                    }
                }
            }
            items(BgmTrack.entries, key = { it.name }) { track ->
                val selected = customBgmName.isBlank() && track == activeBgm
                val label = if (track.bpm > 0) "${track.displayName} ${track.bpm}BPM" else track.displayName
                StudioPill(
                    onClick = {
                        if (customBgmName.isNotBlank()) onClearCustomBgm()
                        onChangeBgm(track)
                    },
                    containerColor = if (selected) CueColors.InkPrimary else CueColors.SurfaceMuted,
                    horizontalPadding = 10.dp,
                    verticalPadding = 5.dp,
                    cornerRadius = 8.dp
                ) {
                    Text(
                        text = label,
                        fontSize = 10.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (selected) CueColors.OnInkPrimary else CueColors.InkPrimary,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))
        Text("Media3 GPU 3D LUT 电影调色", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = CueColors.InkSecondary)
        Spacer(modifier = Modifier.height(6.dp))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(ColorLutPreset.entries, key = { it.name }) { lut ->
                val selected = lut == activeLut
                StudioPill(
                    onClick = { onChangeLut(lut) },
                    containerColor = if (selected) CueColors.InkPrimary else CueColors.SurfaceMuted,
                    borderColor = if (selected) null else CueColors.BorderHairline,
                    horizontalPadding = 10.dp,
                    verticalPadding = 0.dp,
                    cornerRadius = CueDimens.radiusMd,
                    minHeight = 36.dp,
                    minTouchTarget = true
                ) {
                    Text(
                        text = lut.displayName,
                        fontSize = CueTypography.noteSize,
                        lineHeight = CueTypography.noteLine,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (selected) CueColors.OnInkPrimary else CueColors.InkPrimary,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))
        Text("双语字幕渲染风格（实时同步导出）", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = CueColors.InkSecondary)
        Spacer(modifier = Modifier.height(6.dp))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(SubtitleStylePreset.entries, key = { it.name }) { st ->
                val selected = st == activeSubtitleStyle
                StudioPill(
                    onClick = { onChangeSubtitleStyle(st) },
                    containerColor = if (selected) CueColors.InkPrimary else CueColors.SurfaceMuted,
                    horizontalPadding = 10.dp,
                    verticalPadding = 5.dp,
                    cornerRadius = 8.dp
                ) {
                    Text(
                        text = st.displayName,
                        fontSize = 10.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (selected) CueColors.OnInkPrimary else CueColors.InkPrimary,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }
    }
}

/**
 * 「多画幅批量导出」区块（导出 / 核对页）：
 * - 勾选 16:9 / 9:16 / 1:1 / 3:4（沿用 ExportAspectRatio 选项，默认前三个）；
 * - 与单画幅导出共用同一套隐私同意与事实核对门禁、同一组导出设置；
 * - 逐项展示进度 / 成功路径 / 错误信息；失败时暂停等待「重试本画幅 / 跳过并继续」，已完成文件不受影响。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun BatchExportSection(
    includedCount: Int,
    exportStatus: ExportStatus,
    batchExport: BatchExportState,
    selectedAspects: List<ExportAspectRatio>,
    onToggleAspect: (ExportAspectRatio) -> Unit,
    onTriggerBatchExport: () -> Unit,
    onSkipFailed: () -> Unit,
    onRetryFailed: () -> Unit,
    onRetryUnfinished: () -> Unit,
    onDismissResult: () -> Unit,
    onOpenMedia: (path: String, shareMode: Boolean) -> Unit
) {
    val active = batchExport.isActive
    val singleRunning = exportStatus is ExportStatus.Running
    // 回归：selectedAspects 是 SnapshotStateList（实例引用不变），remember(selectedAspects) 不会随勾选内容变化重算，
    // 曾导致勾选 ✓ 与「导出所选画幅（N 个）」计数停留在初始值、与实际导出集合不同步。
    // 这里直接由当前内容派生：读取快照列表内容即订阅其变更，勾选 / 取消后本区域会重组。
    val selectedSet = selectedAspects.toSet()
    val normalizedCount = BatchExportLogic.normalizeSelection(selectedAspects).size

    Text(
        "批量导出多画幅（同一时间线 · 顺序执行）",
        fontSize = 13.sp,
        fontWeight = FontWeight.SemiBold,
        color = CueColors.InkPrimary
    )
    Spacer(modifier = Modifier.height(4.dp))
    Text(
        "勾选画幅后依次导出多个 MP4，文件名带画幅后缀（_16x9 / _9x16 / _1x1 / _3x4）；沿用上方当前全部导出设置与事实门禁，单个画幅失败不破坏已完成文件。",
        fontSize = 11.sp,
        lineHeight = 15.sp,
        color = CueColors.InkSecondary
    )
    Spacer(modifier = Modifier.height(6.dp))
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(0.dp)
    ) {
        BatchExportLogic.BATCH_ASPECT_OPTIONS.forEach { ratio ->
            val sel = ratio in selectedSet
            val enabled = !active && !singleRunning
            StudioPill(
                onClick = { if (enabled) onToggleAspect(ratio) },
                enabled = enabled,
                containerColor = if (sel) CueColors.InkPrimary else CueColors.SurfaceMuted,
                borderColor = if (sel) null else CueColors.BorderHairline,
                horizontalPadding = 10.dp,
                verticalPadding = 0.dp,
                cornerRadius = CueDimens.radiusMd,
                minHeight = 36.dp,
                minTouchTarget = true
            ) {
                Text(
                    text = (if (sel) "✓ " else "") + ratio.displayName,
                    fontSize = CueTypography.noteSize,
                    lineHeight = CueTypography.noteLine,
                    fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal,
                    color = if (sel) CueColors.OnInkPrimary else CueColors.InkPrimary,
                    maxLines = 1
                )
            }
        }
    }
    Spacer(modifier = Modifier.height(6.dp))
    OutlinedButton(
        onClick = onTriggerBatchExport,
        enabled = includedCount > 0 && !singleRunning && !active && normalizedCount > 0,
        modifier = Modifier.fillMaxWidth()
    ) {
        Icon(Icons.Outlined.MovieCreation, contentDescription = null, modifier = Modifier.size(15.dp), tint = CueColors.AccentBlue)
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = when {
                batchExport.isAwaitingDecision -> "批量导出待处理：请选择重试或跳过"
                batchExport.isRunning -> "批量导出进行中…"
                else -> "批量导出所选画幅（$normalizedCount 个 · 顺序执行）"
            },
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            color = CueColors.InkPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
    if (normalizedCount == 0 && !active) {
        Spacer(modifier = Modifier.height(4.dp))
        Text("请至少勾选一个画幅", fontSize = 11.sp, color = CueColors.AccentAmberInk)
    }

    if (batchExport.items.isNotEmpty()) {
        Spacer(modifier = Modifier.height(8.dp))
        StudioCard(
            modifier = Modifier.fillMaxWidth(),
            containerColor = CueColors.SurfaceSubtle,
            cornerRadius = CueDimens.radiusLg,
            contentPadding = CueDimens.spaceMd
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "批量导出进度 · ${batchExport.projectTitle.ifBlank { "当前项目" }}",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = CueColors.InkPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = BatchExportLogic.summaryText(batchExport).ifBlank { "准备中" },
                        fontSize = 11.sp,
                        lineHeight = 15.sp,
                        color = when {
                            batchExport.isAwaitingDecision -> CueColors.AccentCoralInk
                            batchExport.isFinished && batchExport.hasUnfinished -> CueColors.AccentAmberInk
                            batchExport.isFinished -> CueColors.AccentEmeraldInk
                            else -> CueColors.InkSecondary
                        }
                    )
                }
                if (batchExport.isActive) {
                    Text(
                        text = "${batchExport.overallPercent}%",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = CueColors.AccentBlue
                    )
                }
            }
            if (batchExport.isActive) {
                Spacer(modifier = Modifier.height(6.dp))
                LinearProgressIndicator(
                    progress = { batchExport.overallPercent / 100f },
                    modifier = Modifier.fillMaxWidth(),
                    color = CueColors.AccentBlue,
                    trackColor = CueColors.SurfaceMuted
                )
            }
            Spacer(modifier = Modifier.height(6.dp))
            batchExport.items.forEachIndexed { idx, item ->
                val isCurrentFailed = batchExport.isAwaitingDecision && idx == batchExport.failedIndex
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "${idx + 1}. ${item.ratio.displayName}",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = CueColors.InkPrimary,
                            modifier = Modifier.weight(1f)
                        )
                        val (statusText, statusColor) = when (item.status) {
                            BatchItemStatus.PENDING -> "等待中" to CueColors.InkSecondary
                            BatchItemStatus.RUNNING -> "导出中 ${item.progressPercent}%" to CueColors.AccentBlue
                            BatchItemStatus.SUCCESS -> when {
                                item.savedToGallery -> "已完成 · 已存相册" to CueColors.AccentEmeraldInk
                                item.galleryError.isNotBlank() -> "已完成 · 本地可用 · 相册保存失败" to CueColors.AccentAmberInk
                                else -> "已完成 · 已写入导出目录" to CueColors.AccentEmeraldInk
                            }
                            BatchItemStatus.FAILED -> "导出失败" to CueColors.AccentCoralInk
                            BatchItemStatus.SKIPPED -> "已跳过" to CueColors.AccentAmberInk
                        }
                        Text(statusText, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = statusColor)
                    }
                    Text(
                        text = "文件名后缀 _${item.fileTag} · 尝试 ${item.attempts} 次",
                        fontSize = 10.sp,
                        lineHeight = 13.sp,
                        color = CueColors.InkSecondary
                    )
                    if (item.status == BatchItemStatus.RUNNING) {
                        Spacer(modifier = Modifier.height(4.dp))
                        LinearProgressIndicator(
                            progress = { item.progressPercent.coerceIn(0, 100) / 100f },
                            modifier = Modifier.fillMaxWidth(),
                            color = CueColors.AccentBlue,
                            trackColor = CueColors.SurfaceMuted
                        )
                    }
                    if (item.status == BatchItemStatus.SUCCESS && item.outputPath.isNotBlank()) {
                        Text(
                            text = item.outputPath.substringAfterLast('/').substringAfterLast('\\'),
                            fontSize = 11.sp,
                            lineHeight = 15.sp,
                            color = CueColors.InkSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            TextButton(onClick = { onOpenMedia(item.outputPath, false) }) {
                                Text("播放", fontSize = 11.sp, color = CueColors.AccentBlue)
                            }
                            TextButton(onClick = { onOpenMedia(item.outputPath, true) }) {
                                Text("分享", fontSize = 11.sp, color = CueColors.AccentBlue)
                            }
                        }
                    }
                    if (item.status == BatchItemStatus.SUCCESS && !item.savedToGallery && item.galleryError.isNotBlank()) {
                        Text(
                            text = "本地成片已通过校验，可播放 / 分享；但写入系统相册失败：${item.galleryError}（相册未留下本次条目）",
                            fontSize = 11.sp,
                            lineHeight = 15.sp,
                            color = CueColors.AccentAmberInk
                        )
                    }
                    if (item.status == BatchItemStatus.FAILED) {
                        Text(
                            text = item.errorMessage.ifBlank { "导出失败" },
                            fontSize = 11.sp,
                            lineHeight = 15.sp,
                            color = CueColors.AccentCoralInk
                        )
                    }
                    if (item.status == BatchItemStatus.SKIPPED) {
                        Text(
                            text = "已跳过，不生成该画幅文件；其他画幅已导出的文件保持不变。",
                            fontSize = 11.sp,
                            lineHeight = 15.sp,
                            color = CueColors.InkSecondary
                        )
                    }
                    if (isCurrentFailed) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            CueTonalButton(text = "重试本画幅", onClick = onRetryFailed, status = CueStatus.INFO)
                            CueTonalButton(text = "跳过并继续", onClick = onSkipFailed, status = CueStatus.WARNING)
                        }
                    }
                }
            }
            if (batchExport.isAwaitingDecision) {
                Spacer(modifier = Modifier.height(4.dp))
                CueStatusBanner(
                    message = "画幅「${batchExport.activeItem?.ratio?.displayName.orEmpty()}」导出失败：已完成画幅的文件保持不变；可重试本画幅，或跳过并继续其余画幅。",
                    status = CueStatus.ERROR
                )
            }
            if (batchExport.isFinished) {
                Spacer(modifier = Modifier.height(4.dp))
                val unfinished = batchExport.hasUnfinished
                val galleryFailedCount = batchExport.items.count {
                    it.status == BatchItemStatus.SUCCESS && !it.savedToGallery && it.galleryError.isNotBlank()
                }
                CueStatusBanner(
                    message = BatchExportLogic.summaryText(batchExport) + when {
                        unfinished ->
                            "；跳过的画幅未生成文件，可点「重试未完成画幅」重新排队（已完成画幅不会重新导出或覆盖）。"
                        galleryFailedCount > 0 ->
                            "；本地成片均已写入导出目录并可播放 / 分享，其中 $galleryFailedCount 个未写入系统相册 Movies/CueLens（见上方原因），未留下待发布项。"
                        else ->
                            "；全部画幅已写入导出目录并同步系统相册（Movies/CueLens），文件名均带画幅后缀。"
                    },
                    status = if (unfinished || galleryFailedCount > 0) CueStatus.WARNING else CueStatus.SUCCESS
                )
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (unfinished) {
                        CueTonalButton(text = "重试未完成画幅", onClick = onRetryUnfinished, status = CueStatus.INFO)
                    }
                    CueTextAction(text = "收起结果", onClick = onDismissResult, status = CueStatus.NEUTRAL)
                }
            }
        }
    }
}
