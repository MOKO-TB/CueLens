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
import com.cuelens.app.quote.QuoteKeepShortUiState
import com.cuelens.app.quote.briefLine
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
internal fun TimelineVersionBar(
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
    onRollbackVersionBasis: (TimelineVersionEntity) -> Unit = {},
    /** S03：保留原话做短版（端侧确定性规则；草稿只在内存，采用才走版本事务）。 */
    quoteKeepShortState: QuoteKeepShortUiState = QuoteKeepShortUiState(),
    onOpenQuoteKeepShort: () -> Unit = {}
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
        Spacer(modifier = Modifier.height(8.dp))
        // S03：独立入口「保留原话做短版」（剪前保护一句必须保留的原话；唯一版本入口）
        QuoteKeepShortSection(
            state = quoteKeepShortState,
            isBusy = isPlanning || isDerivingStanceVersions || optimizingVersionId != null,
            onOpen = onOpenQuoteKeepShort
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
internal fun StanceVersionSection(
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
internal fun StanceVersionBasisCard(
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

/**
 * S03 · 「保留原话做短版」版本面板入口：只打开一个弹窗，不直接调用立场 / 受众版本派生（不会无副作用预览）。
 * 临时保护选择不持久化；已保存版本由既有版本列表切换 / 对比 / 删除。
 */
@Composable
internal fun QuoteKeepShortSection(
    state: QuoteKeepShortUiState,
    isBusy: Boolean,
    onOpen: () -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text(
                text = "保留原话做短版 · 剪前保护一句必须保留的原话",
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                color = CueColors.InkPrimary,
                modifier = Modifier.weight(1f)
            )
            CueTag(text = "端侧规则（非模型推理）", status = CueStatus.NEUTRAL, showDot = false)
        }
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = "选一句必须保留的带时间码原话，先试听普通短版与保护版（15 / 30 秒），再决定是否采用；草稿只在内存，不改原稿。",
            fontSize = 10.sp,
            lineHeight = 14.sp,
            color = CueColors.InkSecondary
        )
        Spacer(modifier = Modifier.height(6.dp))
        CuePrimaryButton(
            text = when {
                state.isGenerating -> "正在生成两版草稿…"
                state.savedVersionName != null -> "再次打开「保留原话做短版」（已保存：${state.savedVersionName}）"
                state.hasDrafts -> "打开「保留原话做短版」（已有内存草稿）"
                else -> "保留原话做短版（选一句必须保留的原话）"
            },
            onClick = onOpen,
            modifier = Modifier.fillMaxWidth(),
            enabled = !isBusy && !state.isGenerating && !state.isSaving,
            icon = Icons.Outlined.RecordVoiceOver,
            loading = state.isGenerating
        )
        val set = state.draftSet
        if (set != null) {
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = set.briefLine(),
                fontSize = 10.sp,
                lineHeight = 14.sp,
                color = CueColors.InkSecondary
            )
        } else if (state.savedVersionName != null) {
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "已保存版本「${state.savedVersionName}」；原句保护选择仅本次会话有效，不写入工程。",
                fontSize = 10.sp,
                lineHeight = 14.sp,
                color = CueColors.InkSecondary
            )
        }
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = "临时保护选择（原句 / 手动范围 / 听原声确认）仅本次会话有效；不覆盖原稿、不迁移旧原意确认。",
            fontSize = 10.sp,
            lineHeight = 14.sp,
            color = CueColors.InkMuted
        )
    }
}

internal fun stanceCueStatus(stance: UserStance): CueStatus = when (stance) {
    UserStance.RECOMMEND, UserStance.LEAN_RECOMMEND -> CueStatus.SUCCESS
    UserStance.MIXED -> CueStatus.WARNING
    UserStance.NEUTRAL -> CueStatus.NEUTRAL
    UserStance.LEAN_AVOID, UserStance.AVOID -> CueStatus.ERROR
}

internal fun fmtStanceWeight(value: Float): String = String.format(Locale.US, "%.1f", value)

