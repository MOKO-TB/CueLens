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
import java.io.File
import java.util.Locale

// Extracted verbatim from EditStudioScreen.kt for maintainability (zero behavior change).

@Composable
internal fun EditFactCheckCard(
    factChecks: List<FactCheckEntity>,
    unverifiedCount: Int,
    orderedClips: List<ClipEntity>,
    onUpdateFactCheck: (FactCheckEntity) -> Unit,
    onAdjudicateFact: (FactCheckEntity, FactVerdict) -> Unit,
    onReviewFactSource: (FactCheckEntity, Long?) -> Unit,
    onEditFact: (FactCheckEntity) -> Unit,
    crossPendingCount: Int = 0,
    onOpenLedger: () -> Unit = {}
) {
    val states = factChecks.associate { it.id to FactConflictState.fromNameSafe(it.conflictState) }
    val pendingConflictCount = factChecks.count { states[it.id] == FactConflictState.PENDING }
    val undeterminedCount = factChecks.count { states[it.id] == FactConflictState.UNDETERMINED }
    val voiceFacts = factChecks.filter { it.sourceType != FactSourceTypes.VISUAL_OCR }
    val visualOnlyFacts = factChecks.filter { it.sourceType == FactSourceTypes.VISUAL_OCR }
    val hasAnyVisualBasis = visualOnlyFacts.isNotEmpty() ||
        voiceFacts.any { (states[it.id] ?: FactConflictState.NONE).hasVisualBasis }
    val allConfirmed = factChecks.isNotEmpty() && unverifiedCount == 0 && pendingConflictCount == 0 && crossPendingCount == 0
    val fullyConfirmed = allConfirmed && undeterminedCount == 0
    val containerColor = when {
        pendingConflictCount > 0 -> CueColors.AccentCoralSoft
        fullyConfirmed -> CueColors.AccentEmeraldSoft
        else -> CueColors.AccentAmberSoft
    }
    val borderColor = when {
        pendingConflictCount > 0 -> CueColors.AccentCoral.copy(alpha = 0.45f)
        fullyConfirmed -> CueColors.AccentEmerald.copy(alpha = 0.4f)
        else -> CueColors.AccentAmber.copy(alpha = 0.35f)
    }
    val headerTint = when {
        pendingConflictCount > 0 -> CueColors.AccentCoral
        fullyConfirmed -> CueColors.AccentEmerald
        else -> CueColors.AccentAmber
    }
    val crossSuffix = if (crossPendingCount > 0) " · 跨片段疑似不一致 $crossPendingCount 项待确认" else ""
    val headerText = when {
        pendingConflictCount > 0 -> "事实核对卡（待核对 $unverifiedCount 项 · 口述与画面不一致 $pendingConflictCount 项待裁决$crossSuffix）"
        allConfirmed && undeterminedCount > 0 -> "事实核对已完成（$undeterminedCount 项无法判断，不计为已核对）"
        allConfirmed -> "事实核对已全部确认"
        else -> "事实核对卡（待核对 $unverifiedCount 项$crossSuffix）"
    }
    StudioCard(
        modifier = Modifier.fillMaxWidth(),
        cornerRadius = 20.dp,
        containerColor = containerColor,
        borderColor = borderColor,
        contentPadding = 16.dp
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = if (pendingConflictCount > 0) Icons.Outlined.WarningAmber else Icons.Outlined.VerifiedUser,
                contentDescription = null,
                tint = headerTint
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = headerText,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                color = CueColors.InkPrimary,
                modifier = Modifier.weight(1f)
            )
            CueTextAction(text = "事实账本", onClick = onOpenLedger, status = CueStatus.INFO)
        }
        Spacer(modifier = Modifier.height(6.dp))
        if (crossPendingCount > 0) {
            CueStatusBanner(
                title = "跨片段疑似不一致 · $crossPendingCount 项待确认",
                message = "同类事实在不同片段间出现价格/店名/地点矛盾（确定性规则比对，不做语义纠错）。未裁决前公开/发布导出计入待核对。",
                status = CueStatus.WARNING,
                actionLabel = "打开账本",
                onAction = onOpenLedger
            )
            Spacer(modifier = Modifier.height(4.dp))
        }
        if (factChecks.isEmpty()) {
            Text(
                text = "可用「AI 一键剪辑」从口述和字幕中提取价格、店名。请对照招牌、菜单等原画面核实。",
                fontSize = 12.sp,
                color = CueColors.InkSecondary
            )
        } else {
            if (voiceFacts.isNotEmpty() && !hasAnyVisualBasis) {
                CueStatusBanner(
                    title = "无画面核对依据",
                    message = "未获取到招牌/菜单 OCR 结果（离线、未配置云端模型或画面未识别到文字），当前仅能核对口述事实，无法判断口述与画面是否一致。",
                    status = CueStatus.NEUTRAL,
                    icon = Icons.Outlined.Info
                )
                Spacer(modifier = Modifier.height(4.dp))
            }
            voiceFacts.forEach { fact ->
                val state = states[fact.id] ?: FactConflictState.NONE
                if (state.isConflict) {
                    FactConflictBlock(
                        fact = fact,
                        state = state,
                        orderedClips = orderedClips,
                        onAdjudicate = onAdjudicateFact,
                        onReviewFactSource = onReviewFactSource
                    )
                } else {
                    FactSimpleFactRow(
                        fact = fact,
                        state = state,
                        orderedClips = orderedClips,
                        onUpdateFactCheck = onUpdateFactCheck,
                        onEditFact = onEditFact
                    )
                }
            }
            if (visualOnlyFacts.isNotEmpty()) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "画面识别（口述未提及，可单独核对）",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = CueColors.InkSecondary
                )
                visualOnlyFacts.forEach { fact ->
                    FactSimpleFactRow(
                        fact = fact,
                        state = FactConflictState.NONE,
                        orderedClips = orderedClips,
                        onUpdateFactCheck = onUpdateFactCheck,
                        onEditFact = onEditFact,
                        isVisualOcr = true
                    )
                }
            }
        }
    }
}

/** 普通事实行：口述（无依据 / 与画面一致 / 需人工比对）或口述未提及的画面 OCR 事实，保留勾选与修正。 */
@Composable
internal fun FactSimpleFactRow(
    fact: FactCheckEntity,
    state: FactConflictState,
    orderedClips: List<ClipEntity>,
    onUpdateFactCheck: (FactCheckEntity) -> Unit,
    onEditFact: (FactCheckEntity) -> Unit,
    isVisualOcr: Boolean = fact.sourceType == FactSourceTypes.VISUAL_OCR
) {
    val verified = FactConflictEngine.isEffectivelyVerified(fact.verified, state)
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
            Checkbox(
                checked = verified,
                onCheckedChange = { onUpdateFactCheck(fact.copy(verified = it)) }
            )
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text(
                        text = "${FactCategory.fromNameSafe(fact.category).label} · ${fact.label}",
                        fontSize = 11.sp,
                        color = CueColors.InkSecondary
                    )
                    if (isVisualOcr) {
                        Text(
                            text = "画面招牌识别",
                            fontSize = 9.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = CueColors.AccentBlue
                        )
                    }
                    if (fact.sourceType == FactSourceTypes.MANUAL) {
                        Text(
                            text = "人工修正",
                            fontSize = 9.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = CueColors.AccentAmber
                        )
                    }
                }
                Text(
                    text = fact.valueText,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (verified) CueColors.AccentEmeraldInk else CueColors.AccentAmberInk
                )
                when {
                    isVisualOcr -> Unit
                    state == FactConflictState.CONSISTENT -> Text(
                        text = "与画面一致：画面 OCR「${fact.conflictVisualValue}」· ${factClipSourceLabel(fact.conflictVisualClipId, orderedClips)}",
                        fontSize = 11.sp,
                        lineHeight = 15.sp,
                        color = CueColors.AccentEmeraldInk
                    )
                    state == FactConflictState.UNSUPPORTED -> Text(
                        text = "需人工比对：画面 OCR「${fact.conflictVisualValue}」暂无法自动归一化比对（不自动判冲突）· ${factClipSourceLabel(fact.conflictVisualClipId, orderedClips)}",
                        fontSize = 11.sp,
                        lineHeight = 15.sp,
                        color = CueColors.AccentAmberInk
                    )
                    else -> Text(
                        text = "无画面核对依据（未识别到同类画面 OCR 事实）",
                        fontSize = 11.sp,
                        lineHeight = 15.sp,
                        color = CueColors.InkSecondary
                    )
                }
            }
        }
        TextButton(onClick = { onEditFact(fact) }) {
            Text("修正", color = CueColors.AccentBlue)
        }
    }
}

/**
 * 口述 vs 画面不一致高亮块：展示双方原文与来源片段、冲突原因，并提供
 * 「回看原片 / 采用口述 / 采用画面 / 标为无法判断」；裁决前不计为已核对。
 */
@Composable
internal fun FactConflictBlock(
    fact: FactCheckEntity,
    state: FactConflictState,
    orderedClips: List<ClipEntity>,
    onAdjudicate: (FactCheckEntity, FactVerdict) -> Unit,
    onReviewFactSource: (FactCheckEntity, Long?) -> Unit
) {
    val pending = state == FactConflictState.PENDING
    val shape = RoundedCornerShape(CueDimens.radiusLg)
    val borderColor = when (state) {
        FactConflictState.PENDING -> CueColors.AccentCoralBorder
        FactConflictState.UNDETERMINED -> CueColors.AccentAmber.copy(alpha = 0.55f)
        else -> CueColors.AccentBlue.copy(alpha = 0.42f)
    }
    val headline = when (state) {
        FactConflictState.PENDING -> "口述与画面不一致 · 待裁决"
        FactConflictState.ADOPTED_VOICE -> "口述与画面不一致 · 已采用口述"
        FactConflictState.ADOPTED_VISUAL -> "口述与画面不一致 · 已采用画面"
        else -> "口述与画面不一致 · 已标为无法判断"
    }
    val currentVerdict = when (state) {
        FactConflictState.ADOPTED_VOICE -> FactVerdict.ADOPT_VOICE
        FactConflictState.ADOPTED_VISUAL -> FactVerdict.ADOPT_VISUAL
        FactConflictState.UNDETERMINED -> FactVerdict.UNDETERMINED
        else -> null
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp)
            .clip(shape)
            .background(CueColors.CardSurface)
            .border(
                width = if (pending) CueDimens.strokeEmphasis else CueDimens.strokeHairline,
                color = borderColor,
                shape = shape
            )
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(
                imageVector = Icons.Outlined.WarningAmber,
                contentDescription = null,
                tint = if (pending) CueColors.AccentCoral else CueColors.AccentAmber,
                modifier = Modifier.size(16.dp)
            )
            Text(
                text = headline,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                color = if (pending) CueColors.AccentCoralInk else CueColors.InkPrimary,
                modifier = Modifier.weight(1f)
            )
            CueTag(
                text = FactCategory.fromNameSafe(fact.category).label,
                status = CueStatus.NEUTRAL,
                showDot = false
            )
        }
        Text(
            text = fact.label.ifBlank { "口述事实" },
            fontSize = 11.sp,
            lineHeight = 15.sp,
            color = CueColors.InkSecondary
        )
        FactConflictEvidence(
            fact = fact,
            orderedClips = orderedClips,
            onReviewClip = { clipId -> onReviewFactSource(fact, clipId) }
        )
        if (fact.conflictReason.isNotBlank()) {
            Text(
                text = "判定原因：${fact.conflictReason}",
                fontSize = 11.sp,
                lineHeight = 15.sp,
                color = if (pending) CueColors.AccentCoralInk else CueColors.InkSecondary
            )
        }
        Text(
            text = when (state) {
                FactConflictState.PENDING ->
                    "裁决前该项不计为已核对，导出前事实门禁会持续拦截。请先回看原片，再采用口述、采用画面或标为无法判断。"
                FactConflictState.ADOPTED_VOICE ->
                    "已采用口述「${fact.valueText}」：计为已核对，成片与发布文案使用该值。"
                FactConflictState.ADOPTED_VISUAL ->
                    "已采用画面「${fact.valueText}」：计为已核对，口述事实已按画面原文修正。"
                else ->
                    "已标为无法判断：不计为已核对，也不会写入发布文案 / 分享回顾；可回看原片后重新裁决。"
            },
            fontSize = 11.sp,
            lineHeight = 15.sp,
            color = if (pending) CueColors.AccentCoralInk else CueColors.InkSecondary
        )
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            val reviewClipId = fact.sourceClipId ?: fact.conflictVisualClipId
            StudioPill(
                onClick = { onReviewFactSource(fact, reviewClipId) },
                enabled = reviewClipId != null,
                containerColor = CueColors.AccentBlueSoft,
                borderColor = CueColors.AccentBlue.copy(alpha = 0.32f),
                horizontalPadding = 10.dp,
                verticalPadding = 4.dp,
                minTouchTarget = true
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Outlined.PlayArrow,
                        contentDescription = null,
                        tint = if (reviewClipId != null) CueColors.AccentBlue else CueColors.InkMuted,
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(modifier = Modifier.width(3.dp))
                    Text(
                        text = "回看原片",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (reviewClipId != null) CueColors.AccentBlue else CueColors.InkMuted
                    )
                }
            }
            Text(
                text = if (reviewClipId != null) "先回看来源片段，再在下方裁决" else "来源片段已不在时间线，仅能按原文裁决",
                fontSize = 11.sp,
                lineHeight = 15.sp,
                color = CueColors.InkSecondary,
                modifier = Modifier.weight(1f)
            )
        }
        CueChoiceChips(
            options = FactVerdict.entries.toList(),
            selected = currentVerdict,
            onSelect = { verdict -> onAdjudicate(fact, verdict) },
            label = { it.label }
        )
    }
}

/** 双方原文与来源片段（冲突块与「回看原片」弹窗共用）。 */
@Composable
internal fun FactConflictEvidence(
    fact: FactCheckEntity,
    orderedClips: List<ClipEntity>,
    onReviewClip: ((Long) -> Unit)? = null
) {
    val voiceValue = fact.conflictVoiceValue.ifBlank { fact.valueText }
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            CueTag(text = "口述原文", status = CueStatus.INFO, showDot = false)
            Text(
                text = voiceValue.ifBlank { "（空）" },
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                color = CueColors.InkPrimary,
                modifier = Modifier.weight(1f)
            )
        }
        Text(
            text = "来源片段：${factClipSourceLabel(fact.sourceClipId, orderedClips)}",
            fontSize = 11.sp,
            lineHeight = 15.sp,
            color = CueColors.InkSecondary
        )
        HorizontalDivider(
            thickness = 1.dp,
            color = CueColors.BorderHairline,
            modifier = Modifier.padding(vertical = 2.dp)
        )
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            CueTag(text = "画面原文", status = CueStatus.WARNING, showDot = false)
            Text(
                text = fact.conflictVisualValue.ifBlank { "（未记录）" },
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                color = CueColors.InkPrimary,
                modifier = Modifier.weight(1f)
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "来源片段：${factClipSourceLabel(fact.conflictVisualClipId, orderedClips)} · 关键帧画面 OCR",
                fontSize = 11.sp,
                lineHeight = 15.sp,
                color = CueColors.InkSecondary,
                modifier = Modifier.weight(1f)
            )
            val visualClipId = fact.conflictVisualClipId
            if (onReviewClip != null && visualClipId != null) {
                CueTextAction(
                    text = "看画面片段",
                    onClick = { onReviewClip(visualClipId) },
                    status = CueStatus.INFO
                )
            }
        }
    }
}

/** 回看原片弹窗：播放未叠加字幕 / 动效 / 调色 / BGM 的原始片段，并可直接完成裁决。 */
@Composable
internal fun FactOriginalReviewDialog(
    fact: FactCheckEntity,
    orderedClips: List<ClipEntity>,
    activeClipId: Long?,
    onSwitchClip: (Long) -> Unit,
    onAdjudicate: (FactVerdict) -> Unit,
    onDismiss: () -> Unit
) {
    val state = FactConflictState.fromNameSafe(fact.conflictState)
    val visualClipId = fact.conflictVisualClipId
    val voiceClipId = fact.sourceClipId
    val sourceOptions = buildList {
        if (voiceClipId != null) add("口述来源片段" to voiceClipId)
        if (visualClipId != null && visualClipId != voiceClipId) add("画面来源片段" to visualClipId)
        if (isEmpty() && visualClipId != null) add("画面来源片段" to visualClipId)
    }
    val targetPair = sourceOptions.firstOrNull { it.second == activeClipId } ?: sourceOptions.firstOrNull()
    val resolvedClipId = targetPair?.second ?: activeClipId
    val targetIndex = orderedClips.indexOfFirst { it.id == resolvedClipId }
    val targetClip = orderedClips.getOrNull(targetIndex)
    val clipFileExists by androidx.compose.runtime.produceState(
        initialValue = false,
        key1 = targetClip?.id,
        key2 = targetClip?.filePath
    ) {
        val path = targetClip?.filePath.orEmpty()
        value = if (path.isBlank()) false else withContext(Dispatchers.IO) { File(path).exists() }
    }
    val playableClip = targetClip?.takeIf { clipFileExists }
    val currentVerdict = when (state) {
        FactConflictState.ADOPTED_VOICE -> FactVerdict.ADOPT_VOICE
        FactConflictState.ADOPTED_VISUAL -> FactVerdict.ADOPT_VISUAL
        FactConflictState.UNDETERMINED -> FactVerdict.UNDETERMINED
        else -> null
    }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp)
                .widthIn(max = 560.dp)
                .heightIn(max = 680.dp),
            shape = RoundedCornerShape(CueDimens.radiusXxl),
            color = CueColors.CardSurface
        ) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.FactCheck,
                        contentDescription = null,
                        tint = CueColors.AccentCoral,
                        modifier = Modifier.size(CueDimens.iconSizeMd)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "回看原片 · 核对事实",
                            fontSize = CueTypography.dialogTitleSize,
                            lineHeight = CueTypography.dialogTitleLine,
                            fontWeight = FontWeight.Bold,
                            color = CueColors.InkPrimary
                        )
                        Text(
                            text = "口述与画面不一致 · 裁决前不计为已核对",
                            fontSize = 11.sp,
                            lineHeight = 15.sp,
                            color = CueColors.AccentCoralInk
                        )
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Outlined.Close, contentDescription = "关闭", tint = CueColors.InkSecondary)
                    }
                }
                if (sourceOptions.size > 1) {
                    CueChoiceChips(
                        options = sourceOptions,
                        selected = targetPair,
                        onSelect = { pair -> onSwitchClip(pair.second) },
                        label = { it.first }
                    )
                }
                if (playableClip != null) {
                    val rawClip = playableClip.copy(
                        includeInEdit = true,
                        trimStartMs = 0L,
                        trimEndMs = playableClip.durationMs,
                        speed = 1f,
                        volumeGain = 1f,
                        transitionType = "NONE"
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(200.dp)
                            .clip(RoundedCornerShape(CueDimens.radiusLg))
                    ) {
                        VideoClipPreviewPlayer(
                            clip = rawClip,
                            playlistClips = listOf(rawClip),
                            modifier = Modifier.fillMaxSize(),
                            autoPlay = true,
                            bgmTrack = BgmTrack.NONE,
                            colorLut = ColorLutPreset.ORIGINAL,
                            aspectRatio = ExportAspectRatio.ORIGINAL,
                            blurPasserbyFaces = false,
                            aiDisclosureEnabled = false,
                            showSequenceToggle = false,
                            defaultFullSequence = false,
                            fillParentHeight = true,
                            holdOriginalEnabled = false
                        )
                    }
                    Text(
                        text = "正在回看第 ${targetIndex + 1} 段原片（${formatFactClock(playableClip.durationMs)}，不叠加字幕、动效、调色与 BGM）；可暂停后对照下方双方原文。",
                        fontSize = 11.sp,
                        lineHeight = 15.sp,
                        color = CueColors.InkSecondary
                    )
                } else {
                    CueStatusBanner(
                        title = "无法播放原片",
                        message = "来源片段原片文件不在本机（演示数据 / 已删除）或已不在时间线；仍可对照下方双方原文并裁决。",
                        status = CueStatus.NEUTRAL,
                        icon = Icons.Outlined.Info
                    )
                }
                FactConflictEvidence(fact = fact, orderedClips = orderedClips)
                if (fact.conflictReason.isNotBlank()) {
                    Text(
                        text = "判定原因：${fact.conflictReason}",
                        fontSize = 11.sp,
                        lineHeight = 15.sp,
                        color = CueColors.AccentCoralInk
                    )
                }
                Text(
                    text = "你的裁决（可随时改选；标为无法判断不会写入发布文案）",
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                    color = CueColors.InkSecondary
                )
                CueChoiceChips(
                    options = FactVerdict.entries.toList(),
                    selected = currentVerdict,
                    onSelect = onAdjudicate,
                    label = { it.label }
                )
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    CueTextAction(text = "关闭", onClick = onDismiss, status = CueStatus.NEUTRAL)
                }
            }
        }
    }
}

internal fun formatFactClock(ms: Long): String {
    val totalSec = ms.coerceAtLeast(0L) / 1000L
    return String.format(Locale.US, "%02d:%02d", totalSec / 60, totalSec % 60)
}

/** 事实来源片段的展示标签：第 N 段 + 裁剪区间；不暴露本机文件路径。 */
internal fun factClipSourceLabel(clipId: Long?, orderedClips: List<ClipEntity>): String {
    if (clipId == null) return "未记录来源片段"
    val idx = orderedClips.indexOfFirst { it.id == clipId }
    if (idx < 0) return "来源片段已不在时间线（可能已删除）"
    val clip = orderedClips[idx]
    val endMs = if (clip.trimEndMs > 0L) clip.trimEndMs else clip.durationMs
    return "第 ${idx + 1} 段（${formatFactClock(clip.trimStartMs)}–${formatFactClock(endMs)}）"
}

/**
 * 任务卡 01 · 迟到自动听写建议卡片：用户手改或清空场记/字幕后才返回的听写结果不会覆盖现有内容，
 * 而是显示在这里；用户点「采用建议」才写入并重建事实，点「忽略」则丢弃。断开重进后仍可见。
 */
@Composable
internal fun PendingAutoSuggestionsCard(
    suggestions: List<com.cuelens.app.edit.PendingTranscriptionSuggestion>,
    orderedClips: List<ClipEntity>,
    onApply: (Long) -> Unit,
    onDismiss: (Long) -> Unit
) {
    if (suggestions.isEmpty()) return
    StudioCard(
        modifier = Modifier.fillMaxWidth(),
        cornerRadius = 20.dp,
        containerColor = CueColors.AccentAmberSoft,
        borderColor = CueColors.AccentAmber.copy(alpha = 0.35f),
        contentPadding = 16.dp
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = Icons.Outlined.RecordVoiceOver,
                contentDescription = null,
                tint = CueColors.AccentAmber
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = "自动听写建议（未覆盖你的修改）",
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                color = CueColors.InkPrimary,
                modifier = Modifier.weight(1f)
            )
        }
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = "听写完成前你已手动修改或清空了场记/字幕，旧结果仅作为可选建议保留；只有点「采用建议」才会写入并重新核对事实。",
            fontSize = 11.sp,
            lineHeight = 15.sp,
            color = CueColors.InkSecondary
        )
        suggestions.forEach { suggestion ->
            val clip = orderedClips.firstOrNull { it.id == suggestion.clipId }
            val label = if (clip != null) {
                factClipSourceLabel(clip.id, orderedClips)
            } else {
                "素材 #${suggestion.clipId}"
            }
            Spacer(modifier = Modifier.height(8.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(CueColors.CardSurface)
                    .padding(10.dp)
            ) {
                Text(
                    text = "$label · ${suggestion.reasonLabel}",
                    fontSize = 11.sp,
                    color = CueColors.InkSecondary
                )
                if (suggestion.voiceText.isNotBlank()) {
                    Text(
                        text = suggestion.voiceText,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = CueColors.InkPrimary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                val currentHint = clip?.let { c ->
                    c.subtitleDraft.ifBlank { c.voiceNote }
                }.orEmpty().ifBlank { "（空）" }.take(28)
                Text(
                    text = "时间轴字幕 ${suggestion.cues.size} 句 · 当前内容：$currentHint",
                    fontSize = 11.sp,
                    color = CueColors.InkSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CueTextAction(
                        text = "忽略",
                        onClick = { onDismiss(suggestion.clipId) },
                        status = CueStatus.NEUTRAL
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    CueTextAction(
                        text = "采用建议",
                        onClick = { onApply(suggestion.clipId) },
                        status = CueStatus.INFO
                    )
                }
            }
        }
    }
}

