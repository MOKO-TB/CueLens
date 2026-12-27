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

@Composable
internal fun EditToolStepsCard(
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
internal fun SubtitleAdjustChip(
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
internal fun EditCalibrationMessageCard(message: String) {
    CueStatusBanner(message = message, status = CueStatus.SUCCESS)
}

@Composable
internal fun EditGapReportCard(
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
internal fun EditCutDiffCard(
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
internal fun EditEmptyClipsCard(onGoCamera: () -> Unit) {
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
internal fun EditTimelineClipCard(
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

