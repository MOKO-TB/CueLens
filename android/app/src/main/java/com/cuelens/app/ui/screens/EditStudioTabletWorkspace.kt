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
import com.cuelens.app.ui.components.PictureReplacementStatusCard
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
internal fun EditStudioTabletWorkspace(
    state: EditStudioUiState,
    actions: EditStudioActions,
    session: EditStudioSessionState,
    derived: EditStudioDerivedContext
) {
    val context = LocalContext.current
    val openMedia: (String, Boolean) -> Unit = { path, share ->
        actions.onCreateMediaIntent(path, share)?.let { intent ->
            runCatching {
                context.startActivity(if (share) Intent.createChooser(intent, "分享 CueLens 成片") else intent)
            }
        }
    }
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
            onOpenAiTransparency = actions.onOpenAiTransparency,
            onGoProjects = actions.onGoProjects,
            onGoAlbum = actions.onGoAlbum,
            navCollapsed = session.focusNavCollapsed,
            onToggleNav = { session.focusNavCollapsed = !session.focusNavCollapsed }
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
                        muted = session.showReadingCheck || session.showVersionCompare || state.isReshootReviewOpen ||
                            (state.quoteKeepShortState.isOpen && state.quoteKeepShortState.projectId == project.id),
                        suspendPlayback = session.showReadingCheck || session.showVersionCompare || state.isReshootReviewOpen ||
                            (state.quoteKeepShortState.isOpen && state.quoteKeepShortState.projectId == project.id),
                        voiceEnhanceDspEnabled = state.vlmConfig.voiceEnhanceDspEnabled,
                        sequenceFocusTick = session.readingFocusTick,
                        externalSeekRequest = session.seekRequest,
                        externalPlayPauseToggleTick = session.playPauseToggleTick,
                        onActiveClipChanged = { activeId ->
                            if (!session.restoringPlayhead) actions.onSelectPreviewClip(activeId)
                        },
                        onGlobalPositionChanged = { g, t, cid, local, playing ->
                            // 恢复播放头期间忽略重建播放器的初始 0 位置回传
                            if (!session.restoringPlayhead) {
                                session.nleGlobalPosMs = g
                                session.nleTotalDurMs = t
                                session.nleActiveClipId = cid
                                session.nleClipLocalSourceMs = local
                                session.nleIsPlaying = playing
                            }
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
                        onTemplatePlaced = { session.templateCategory = null },
                        pictureReplacements = state.pictureReplacements,
                        sensitiveRedactionEnabled = state.vlmConfig.sensitiveRedactionEnabled,
                        onReturnOriginalForReplacement = { associationId -> actions.onRemovePictureReplacement(associationId) }
                    )
                }

                if (state.pictureReplacements.isNotEmpty() || state.pictureReplacementMessage != null) {
                    PictureReplacementStatusCard(
                        replacements = state.pictureReplacements,
                        message = state.pictureReplacementMessage,
                        onRemove = actions.onRemovePictureReplacement,
                        onReselect = actions.onReselectPictureReplacement,
                        onReadSources = { session.showReadingCheck = true },
                        onDismissMessage = actions.onDismissPictureReplacementMessage,
                        activeProjectId = state.project?.id,
                        supplementScans = state.supplementScans,
                        sensitiveRedactionEnabled = state.vlmConfig.sensitiveRedactionEnabled,
                        onScanSupplement = actions.onScanSupplementClip,
                        onCancelSupplementScan = actions.onCancelSupplementScan,
                        onReviewSupplement = { clipId -> session.supplementReviewClipId = clipId }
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
                    state = session.tabletListState,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentPadding = PaddingValues(bottom = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (session.tabletInspectorTab == 2 && state.exportStatus != ExportStatus.Idle) {
                        item(key = "current_export_result") {
                            ExportResultCard(
                                exportStatus = state.exportStatus,
                                lastExportPath = project.lastExportPath,
                                onRetryExport = derived.triggerExportWithGate,
                                onRetryGallerySave = actions.onRetryGallerySave,
                                onReturnToEdit = { session.tabletInspectorTab = 0 },
                                onOpenMedia = openMedia,
                                onOpenCreationReceipt = actions.onOpenCreationReceipt,
                                onOpenPublishPack = {
                                    actions.onOpenPublishPack()
                                    session.showPublishPack = true
                                },
                                onOpenFeedback = actions.onOpenFeedbackPanel
                            )
                        }
                    }
                    if (state.pendingAutoSuggestions.isNotEmpty()) {
                        item {
                            PendingAutoSuggestionsCard(
                                suggestions = state.pendingAutoSuggestions,
                                orderedClips = orderedClips,
                                onApply = actions.onApplyAutoSuggestion,
                                onDismiss = actions.onDismissAutoSuggestion
                            )
                        }
                    }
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
                                EditDirectorNotesSection(
                                    state = state,
                                    actions = actions,
                                    session = session,
                                    derived = derived,
                                    crossPendingCount = derived.factLedger.pendingIssueCount
                                )
                            }
                            item {
                                EditMulticamPanel(state = state, actions = actions)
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
                                    text = "参考片风格临摹 · 导入参考片提取风格配方",
                                    onClick = { session.showReferenceStyleDialog = true },
                                    modifier = Modifier.fillMaxWidth()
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
                                EditSoundHighlightPanel(state = state, actions = actions, session = session)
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
                                    quoteKeepShortState = state.quoteKeepShortState,
                                    onOpenQuoteKeepShort = actions.onOpenQuoteKeepShort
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
                                    onEditFact = { session.editingFact = it },
                                    crossPendingCount = derived.factLedger.pendingIssueCount,
                                    onOpenLedger = { session.showFactLedger = true }
                                )
                            }
                            item {
                                EditExportDockCard(
                                    burnOverlaysOnExport = session.burnOverlaysOnExport,
                                    onToggleBurnOverlays = { session.burnOverlaysOnExport = it },
                                    onOpenReadingCheck = { session.showReadingCheck = true },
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
                                    onOpenReleasePack = { session.showReleasePack = true },
                                    onOpenPrePublishCheck = {
                                        actions.onResetPrePublishCheckOutputs()
                                        session.showPrePublishCheck = true
                                    },
                                    onShareSubtitle = { path ->
                                        val mime = if (path.endsWith(".ass")) "text/plain" else "application/x-subrip"
                                        actions.onShareFile(path, mime)?.let { intent ->
                                            runCatching { context.startActivity(Intent.createChooser(intent, "分享双语字幕文件")) }
                                        }
                                    },
                                    onOpenMedia = openMedia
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
                soundHighlights = state.soundHighlight.visibleTimelineHighlights,
                // 任务卡 03：缩放 / 微调面板 / 横向滚动位置随会话保持
                timelineScale = session.nleTimelineScale,
                inspectorToolName = session.nleInspectorTool,
                initialScrollX = session.nleScrollX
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
                onResetClipEdits = actions.onResetClipEdits,
                onTimelineScaleChange = { session.nleTimelineScale = it },
                onInspectorToolChange = { session.nleInspectorTool = it },
                onHorizontalScrollChange = { session.nleScrollX = it }
            )
        )
    }
}

