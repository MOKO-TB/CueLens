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
import com.cuelens.app.cloud.splitReadingCue
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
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
import androidx.compose.material3.FilterChip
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
import com.cuelens.app.ui.components.SupplementScanReviewDialog
import com.cuelens.app.ui.components.VideoClipPreviewPlayer
import com.cuelens.app.ui.components.buildTimelineSegmentWindows
import com.cuelens.app.ui.theme.CueColors
import com.cuelens.app.ui.theme.CueDimens
import com.cuelens.app.ui.theme.CueStatus
import com.cuelens.app.ui.theme.CueTypography
import com.cuelens.app.util.VideoThumbnailBox
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.cuelens.app.prepublish.PrePublishPlatform
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun EditStudioDialogs(
    state: EditStudioUiState,
    actions: EditStudioActions,
    session: EditStudioSessionState,
    derived: EditStudioDerivedContext
) {
    session.calibratingClip?.let { clip ->
        ClipLabelCalibrationDialog(
            clip = clip,
            profile = state.clipProfiles[clip.id],
            onSave = { size, purposes, quality ->
                actions.onCorrectClipProfile(clip.id, size, purposes, quality)
                session.calibratingClip = null
            },
            onDismiss = { session.calibratingClip = null }
        )
    }
    if (session.showUnverifiedGate) {
        CueAlertDialog(
            onDismissRequest = {
                session.showUnverifiedGate = false
                session.pendingGateIsRelease = false
            },
            title = { CueDialogTitle(title = "尚有 ${derived.gatePendingCount} 项事实未核对", icon = Icons.AutoMirrored.Outlined.FactCheck, iconTint = CueColors.AccentAmber) },
            text = {
                val conflictNote = if (derived.pendingConflictCount > 0) {
                    "\n其中 ${derived.pendingConflictCount} 项「口述与画面不一致」尚未裁决（裁决前不计为已核对）；"
                } else {
                    ""
                }
                val crossNote = if (derived.factLedger.pendingIssueCount > 0) {
                    "\n其中 ${derived.factLedger.pendingIssueCount} 项为跨片段「疑似不一致 · 待确认」（可在事实账本中回看双方原文并裁决）；"
                } else {
                    ""
                }
                Text(
                    when {
                        session.pendingGateIsRelease ->
                            "检测到口述中包含价格/店名信息尚未勾选确认。${conflictNote}${crossNote}是否直接生成发布物料包（成片沿用当前导出设置），还是返回核对以防口误或识别误差？"
                        session.pendingGateIsBatch ->
                            "检测到口述中包含价格/店名信息尚未勾选确认。${conflictNote}${crossNote}是否直接批量导出所选画幅（${BatchExportLogic.normalizeSelection(session.batchSelectedAspects).size} 个），还是返回核对以防口误或识别误差？"
                        else ->
                            "检测到口述中包含价格/店名信息尚未勾选确认。${conflictNote}${crossNote}是否直接导出，还是返回核对以防口误或识别误差？"
                    },
                    fontSize = CueTypography.bodySize,
                    lineHeight = CueTypography.bodyLine,
                    color = CueColors.InkSecondary
                )
            },
            confirmButton = {
                CuePrimaryButton(
                    text = when {
                        session.pendingGateIsRelease -> "确认直接生成发布包"
                        session.pendingGateIsBatch -> "确认直接批量导出"
                        else -> "确认直接导出"
                    },
                    onClick = {
                        session.showUnverifiedGate = false
                        when {
                            session.pendingGateIsRelease -> {
                                session.pendingGateIsRelease = false
                                actions.onConfirmReleasePack()
                            }
                            session.pendingGateIsBatch -> {
                                val selected = BatchExportLogic.normalizeSelection(session.batchSelectedAspects)
                                if (selected.isNotEmpty()) {
                                    actions.onStartBatchExport(selected, session.burnOverlaysOnExport)
                                }
                            }
                            else -> actions.onExportMp4(session.burnOverlaysOnExport)
                        }
                    }
                )
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (derived.factLedger.pendingIssueCount > 0) {
                        CueTextAction(
                            text = "事实账本",
                            onClick = {
                                session.showUnverifiedGate = false
                                session.pendingGateIsRelease = false
                                session.showReleasePack = false
                                session.showFactLedger = true
                            },
                            status = CueStatus.INFO
                        )
                    }
                    CueTextAction(
                        text = "回去核对",
                        onClick = {
                            session.showUnverifiedGate = false
                            session.pendingGateIsRelease = false
                            session.showReleasePack = false
                            if (state.isTablet) session.tabletInspectorTab = 2 else session.phoneBottomTab = 3
                        },
                        status = CueStatus.NEUTRAL
                    )
                }
            }
        )
    }

    if (session.showReadingCheck) {
        SubtitleReadingDialog(
            editing = session.editingClip != null,
            clips = derived.orderedClips,
            cues = state.subtitleCues,
            replacements = state.pictureReplacements,
            style = derived.activeSubtitleStyle,
            burn = session.burnOverlaysOnExport,
            onLocate = { clipId, globalMs ->
                actions.onSelectPreviewClip(clipId)
                session.readingFocusTick++
                session.seekSeq++
                session.seekRequest = session.seekSeq to globalMs
                session.showReadingCheck = false
                session.readingCueIndex = null
            },
            onEdit = { line ->
                session.readingCueIndex = line.cueIndex
                session.editingClip = derived.orderedClips.firstOrNull { it.id == line.clipId }
            },
            onDismiss = {
                session.showReadingCheck = false
                session.readingCueIndex = null
            },
            pendingReshootTitle = state.pendingReshootTitle,
            onReshoot = { line, goal ->
                session.showReadingCheck = false
                session.readingCueIndex = null
                actions.onStartQuoteReshootFromReading(line, goal)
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
                    val initialIndex = if (session.showReadingCheck) session.readingCueIndex ?: 0 else 0
                    LazyColumn(
                        state = rememberLazyListState(initialFirstVisibleItemIndex = initialIndex.coerceIn(0, existingCues.lastIndex)),
                        modifier = Modifier.fillMaxWidth().heightIn(max = 380.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        itemsIndexed(editableCues) { idx, cue ->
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
                                    remember(cue) { splitReadingCue(cue) }?.let { (left, right) ->
                                        SubtitleAdjustChip(
                                            label = "拆分",
                                            status = CueStatus.SUCCESS,
                                            onClick = {
                                                editableCues[idx] = left
                                                editableCues.add(idx + 1, right)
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
                                BurnLengthHint(cue.textZh, cue.textEn, session.burnOverlaysOnExport)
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
                        BurnLengthHint(zhDraft, enDraft, session.burnOverlaysOnExport)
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
        // R17：创作过程与成果展示（只读输入；工程切换 / 版本切换由弹窗内 remember 随数据刷新）
        val journeyContext = LocalContext.current
        val journeyExportedPath = (state.exportStatus as? ExportStatus.Success)?.outputPath
        val journeyInput = remember(
            derived.project,
            state.clips,
            state.subtitleCues,
            state.factChecks,
            state.telemetryRecords,
            state.slots,
            state.gapReport,
            state.timelineVersions,
            state.pictureReplacements,
            state.meaningCheckReport,
            state.historySummaries,
            state.undoCount,
            state.redoCount,
            state.canUndo,
            state.canRedo,
            state.canRollbackVersionSwitch,
            state.journeyExtras,
            journeyExportedPath
        ) {
            CreatorJourneyInputs.build(
                context = journeyContext,
                project = derived.project,
                clips = state.clips,
                cues = state.subtitleCues,
                facts = state.factChecks,
                telemetry = state.telemetryRecords,
                slots = state.slots,
                gapReport = state.gapReport,
                versions = state.timelineVersions,
                pictureReplacements = state.pictureReplacements,
                meaningReport = state.meaningCheckReport,
                historySummaries = state.historySummaries,
                undoCount = state.undoCount,
                redoCount = state.redoCount,
                canUndo = state.canUndo,
                canRedo = state.canRedo,
                canRollbackVersionSwitch = state.canRollbackVersionSwitch,
                extras = state.journeyExtras,
                exportedOutputPath = journeyExportedPath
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
            meaningReport = state.meaningCheckReport,
            onOpenMeaningCheck = {
                actions.onOpenMeaningCheck()
                session.showVersionCompare = false
                session.showMeaningCheck = true
            },
            currentPictureReplacements = state.pictureReplacements,
            onDismiss = { session.showVersionCompare = false },
            journeyInput = journeyInput
        )
    }

    if (session.showMeaningCheck) {
        // 打开时登记当前口述 / 字幕基线（只对尚未记录过的句子；不覆盖用户确认 / 修正过的原句）
        LaunchedEffect(Unit) { actions.onOpenMeaningCheck() }
        MeaningCheckDialog(
            report = state.meaningCheckReport,
            message = state.meaningMessage,
            onDismissMessage = actions.onDismissMeaningMessage,
            onJumpToFilm = { clipId, globalMs ->
                actions.onSelectPreviewClip(clipId)
                session.seekSeq++
                session.seekRequest = session.seekSeq to globalMs
                session.showMeaningCheck = false
            },
            onEditClipSubtitle = { clipId ->
                state.clips.firstOrNull { it.id == clipId }?.let { session.editingClip = it }
                session.showMeaningCheck = false
            },
            onApplyRestore = actions.onApplyMeaningRestore,
            onKeepCurrent = actions.onKeepMeaningCurrent,
            onAuthorizeRewrite = actions.onAuthorizeMeaningRewrite,
            onAcknowledgePicture = actions.onAcknowledgeMeaningPicture,
            onConfirmSource = actions.onConfirmMeaningSource,
            onDismiss = { session.showMeaningCheck = false }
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
            onOpenPrePublishCheck = {
                session.showPublishPack = false
                actions.onResetPrePublishCheckOutputs()
                session.showPrePublishCheck = true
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
            onOpenPrePublishCheck = {
                session.showShareReview = false
                actions.onResetPrePublishCheckOutputs()
                session.showPrePublishCheck = true
            },
            onDismiss = { session.showShareReview = false }
        )
    }

    if (session.showPrePublishCheck) {
        // R13：统一成片诊断（阻断 / 建议 / 未检查）弹窗；输入按当前状态实时构造，修复后重开 / 重组即刷新。
        val openedAtMs = remember { System.currentTimeMillis() }
        val diagnosisInput = rememberFilmDiagnosisInput(
            state = state,
            derived = derived,
            platform = PrePublishPlatform.GENERAL,
            generatedAtMs = openedAtMs
        )
        PrePublishCheckDialog(
            diagnosisInput = diagnosisInput,
            exportFiles = state.prePublishCheckExportFiles,
            message = state.prePublishCheckMessage,
            onExportFiles = actions.onExportPrePublishCheck,
            onShareFile = actions.onShareFile,
            onAction = { item ->
                performDiagnosisAction(item, state, actions, session, closeDialog = true)
            },
            onDismissMessage = actions.onDismissPrePublishCheckMessage,
            onDismiss = { session.showPrePublishCheck = false }
        )
    }

    if (session.showFactLedger) {
        FactLedgerDialog(
            ledger = derived.factLedger,
            onAdjudicate = actions.onAdjudicateCrossFact,
            onResetAdjudication = actions.onResetCrossFactAdjudication,
            onLocateClip = { clipId ->
                actions.onSelectPreviewClip(clipId)
                val included = derived.orderedClips.filter { it.includeInEdit }
                val globalStartMs = included.takeWhile { it.id != clipId }
                    .sumOf { VersionCompareLogic.clipPlayDurationMs(it) }
                session.seekSeq++
                session.seekRequest = session.seekSeq to globalStartMs
            },
            onDismiss = { session.showFactLedger = false }
        )
    }

    if (session.showReleasePack) {
        ReleasePackDialog(
            state = state.releasePack,
            hasCloudKey = state.vlmConfig.hasValidKey,
            onUpdateText = actions.onUpdateReleaseRequestText,
            onParse = actions.onParseReleaseRequest,
            onConfirm = derived.triggerReleasePackWithGate,
            onSetMakeZip = actions.onSetReleaseMakeZip,
            onSetUseCloudCopy = actions.onSetReleaseUseCloudCopy,
            onRetryStep = actions.onRetryReleaseStep,
            onSkipStep = actions.onSkipReleaseStep,
            onReset = actions.onResetReleasePack,
            onDismissMessage = actions.onDismissReleasePackMessage,
            onDismiss = { session.showReleasePack = false }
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

    if (session.showReferenceStyleDialog) {
        ReferenceStyleDialog(
            uiState = state.referenceStyle,
            hasCloudKey = state.vlmConfig.hasValidKey,
            onAnalyze = actions.onAnalyzeReferenceVideo,
            onUpdateRecipe = actions.onUpdateReferenceRecipe,
            onApplyToProject = actions.onApplyReferenceStyle,
            onSaveAsPreset = actions.onSaveReferenceStylePreset,
            onDismissMessage = actions.onDismissReferenceStyleMessage,
            onDismiss = { session.showReferenceStyleDialog = false }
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

    // R11：补充素材脱敏核对 / 原地扫描弹窗（按素材 ID；素材删除或切工程后自动关闭，不把旧状态显示到新素材）。
    val reviewClipId = session.supplementReviewClipId
    if (reviewClipId != null) {
        val reviewClip = state.clips.firstOrNull { it.id == reviewClipId }
        if (reviewClip == null) {
            LaunchedEffect(reviewClipId) { session.supplementReviewClipId = null }
        } else {
            SupplementScanReviewDialog(
                clip = reviewClip,
                projectId = state.project?.id ?: reviewClip.projectId,
                scanState = state.supplementScans[reviewClipId],
                sensitiveRedactionEnabled = state.vlmConfig.sensitiveRedactionEnabled,
                onScan = { force ->
                    if (force) actions.onRescanSupplementClip(reviewClipId) else actions.onScanSupplementClip(reviewClipId)
                },
                onCancelScan = { actions.onCancelSupplementScan(reviewClipId) },
                onRemoveRegion = { regionId -> actions.onRemoveManualRedactionRegion(reviewClipId, regionId) },
                onDismiss = { session.supplementReviewClipId = null }
            )
        }
    }
}


/** 实际景别选项（null = 未确定 / 按自动）。 */
private data class SizeCalibrationOption(val size: com.cuelens.app.model.ShotSize?, val label: String)

private val SIZE_CALIBRATION_OPTIONS = listOf(
    SizeCalibrationOption(com.cuelens.app.model.ShotSize.WIDE, "远景/环境"),
    SizeCalibrationOption(com.cuelens.app.model.ShotSize.MEDIUM, "中景/主体"),
    SizeCalibrationOption(com.cuelens.app.model.ShotSize.CLOSE_UP, "特写/细节"),
    SizeCalibrationOption(null, "未确定（按自动）")
)

/**
 * 任务卡 02 · 标签校准：实际景别、叙事用途、画质分开设置。
 * 中景可以同时确认「现场口述」等用途，保存后实际观测景别不会被改写；
 * 六类旧枚举兼容读取，旧值来源不清晰（如旧 TALKING 没有可靠景别）时可在此纠正。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ClipLabelCalibrationDialog(
    clip: ClipEntity,
    profile: com.cuelens.app.model.ClipShotProfile? = null,
    onSave: (com.cuelens.app.model.ShotSize?, Set<com.cuelens.app.model.NarrativePurpose>, QualityLabel) -> Unit,
    onDismiss: () -> Unit
) {
    val resolvedProfile = remember(clip.id, profile, clip.shotType, clip.userShotType, clip.voiceNote) {
        profile ?: com.cuelens.app.edge.ShotGoalEngine.profileOf(clip)
    }
    var selectedSize by remember(clip.id, resolvedProfile) {
        mutableStateOf(resolvedProfile.observedSize)
    }
    var selectedPurposes by remember(clip.id, resolvedProfile) {
        mutableStateOf(resolvedProfile.confirmedPurposes())
    }
    var selectedQuality by remember(clip.id) {
        mutableStateOf(
            QualityLabel.entries.firstOrNull { it.name == clip.userQualityLabel }
                ?: if (clip.sharpnessScore < 38 || clip.stabilityScore < 42 || clip.exposureScore < 35)
                    QualityLabel.NEEDS_RETAKE else QualityLabel.GOOD
        )
    }
    val autoInferred = resolvedProfile.purposes.filter { !it.isUserConfirmed }
    CueAlertDialog(
        onDismissRequest = onDismiss,
        title = {
            CueDialogTitle(
                title = "校准片段标签",
                subtitle = "当前画像：${resolvedProfile.label}。景别与叙事用途分开保存，可同时具备（如「中景 + 口述」）；你的纠正只保存在本机，并用于缺口报告与下一镜排序。",
                icon = Icons.Outlined.Category,
                iconTint = CueColors.AccentEmerald
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "实际景别（画面远近）",
                    fontSize = CueTypography.bodySize,
                    lineHeight = CueTypography.bodyLine,
                    fontWeight = CueTypography.emphasisWeight,
                    color = CueColors.InkPrimary
                )
                CueChoiceChips(
                    options = SIZE_CALIBRATION_OPTIONS,
                    selected = SIZE_CALIBRATION_OPTIONS.firstOrNull { it.size == selectedSize },
                    onSelect = { selectedSize = it.size },
                    label = { it.label },
                    columns = 2,
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    text = "叙事用途（可多选，不改变实际景别）",
                    fontSize = CueTypography.bodySize,
                    lineHeight = CueTypography.bodyLine,
                    fontWeight = CueTypography.emphasisWeight,
                    color = CueColors.InkPrimary
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    com.cuelens.app.model.NarrativePurpose.entries.forEach { purpose ->
                        FilterChip(
                            selected = purpose in selectedPurposes,
                            onClick = {
                                selectedPurposes = if (purpose in selectedPurposes) {
                                    selectedPurposes - purpose
                                } else {
                                    selectedPurposes + purpose
                                }
                            },
                            label = { Text(purpose.label) }
                        )
                    }
                }
                if (autoInferred.isNotEmpty()) {
                    Text(
                        text = "自动推断（未确认）：" + autoInferred.joinToString("、") { "${it.purpose.label}（${it.source.label}）" } +
                            "。勾选后作为你的确认；不勾选则仅作为候选线索。",
                        fontSize = CueTypography.captionSize,
                        lineHeight = CueTypography.captionLine,
                        color = CueColors.InkSecondary
                    )
                }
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
            CuePrimaryButton(
                text = "保存校准",
                onClick = { onSave(selectedSize, selectedPurposes, selectedQuality) }
            )
        },
        dismissButton = {
            CueTextAction(text = "取消", onClick = onDismiss, status = CueStatus.NEUTRAL)
        }
    )
}

