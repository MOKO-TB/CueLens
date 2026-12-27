package com.cuelens.app.ui.screens

import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.BackHandler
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
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.FactCheck
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.outlined.Menu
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
import com.cuelens.app.diagnosis.FilmDiagnosisEngine
import com.cuelens.app.prepublish.PrePublishPlatform
import com.cuelens.app.ui.components.CueLineIcons
import com.cuelens.app.ui.components.FilmDiagnosisCard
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
import com.cuelens.app.factledger.FactLedgerEngine
import java.io.File
import java.util.Locale

@Composable
fun EditStudioScreen(
    state: EditStudioUiState,
    actions: EditStudioActions,
    // 任务卡 03：会话由 MainActivity 按项目提升持有；切页 / 打开候选 / 返回剪辑后恢复播放头、选中片段、滚动位置与缩放
    session: EditStudioSessionState = remember { EditStudioSessionState() }
) {
    val context = LocalContext.current

    // 记录当前选中片段（用于从项目页「进入剪辑」后恢复；VM 的 selectProject 会清空选择）
    LaunchedEffect(state.project?.id, state.selectedPreviewClipId) {
        state.selectedPreviewClipId?.let { session.lastSelectedClipId = it }
    }

    // 返回剪辑台时恢复选中片段与播放头（播放器重建后从会话记录的成片时间继续），
    // 短暂忽略自动回传的活动片段 / 位置，避免覆盖用户此前选中的片段与播放头。
    LaunchedEffect(Unit) {
        val savedClipId = session.lastSelectedClipId
        if (state.selectedPreviewClipId == null && savedClipId != null && state.clips.any { it.id == savedClipId }) {
            actions.onSelectPreviewClip(savedClipId)
        }
        val savedPos = session.nleGlobalPosMs
        if (savedPos > 0L && session.nleTotalDurMs > 0L) {
            session.restoringPlayhead = true
            session.nleIsPlaying = false
            session.seekSeq += 1
            session.seekRequest = session.seekSeq to savedPos
            kotlinx.coroutines.delay(1200L)
            session.restoringPlayhead = false
        }
    }

    // 返回键先关当前面板：模板待放置 → 手动脱敏编辑 → 时间线微调面板 → 展开的裁剪卡片；全部关闭后才离开精剪
    val panelFlags = EditPanelFlags(
        redactionTemplate = session.templateCategory != null,
        redactionEdit = session.redactionEditMode,
        nleInspector = session.nleInspectorTool != null,
        trimCard = session.expandedTrimClipId != null
    )
    BackHandler(enabled = EditStudioBackLogic.nextPanel(panelFlags) != null) {
        when (EditStudioBackLogic.nextPanel(panelFlags)) {
            EditPanelLayer.REDACTION_TEMPLATE -> session.templateCategory = null
            EditPanelLayer.REDACTION_EDIT -> {
                session.redactionEditMode = false
                session.templateCategory = null
            }
            EditPanelLayer.NLE_INSPECTOR -> session.nleInspectorTool = null
            EditPanelLayer.TRIM_CARD -> session.expandedTrimClipId = null
            null -> Unit
        }
    }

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
    // 跨片段事实一致性账本：纯端侧确定性聚合与比对（复用事实核对归一化口径），裁决随项目持久化字段实时回挂。
    val factLedger = remember(state.factChecks, state.clips, project.factLedgerJson) {
        FactLedgerEngine.buildFromProject(project, state.factChecks, state.clips)
    }
    // 门禁待核对总数：既有事实行待核对 + 未裁决的跨片段疑似不一致（已裁决/无法判断不再阻塞，沿用既有口径）。
    val gatePendingCount = factLedger.gatePendingCount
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
        if (gatePendingCount > 0 && activeScope.requireFactGate) {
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
        if (gatePendingCount > 0 && activeScope.requireFactGate) {
            session.pendingGateIsBatch = true
            session.showUnverifiedGate = true
        } else {
            actions.onStartBatchExport(selected, session.burnOverlaysOnExport)
        }
    }

    // 一句话发布物料包确认：与单画幅 / 批量导出完全相同的门禁（隐私同意 → 事实核对），不绕过任何门禁
    fun triggerReleasePackWithGate() {
        if (includedCount <= 0 || state.exportStatus is ExportStatus.Running || state.batchExport.isActive) return
        if (state.releasePack.isRunning) return
        if (!PrivacyConsentStore.hasConsented(context, PrivacyAccessType.GALLERY_EXPORT)) {
            session.pendingPrivacyIsRelease = true
            session.pendingPrivacyType = PrivacyAccessType.GALLERY_EXPORT
            return
        }
        if (gatePendingCount > 0 && activeScope.requireFactGate) {
            session.pendingGateIsRelease = true
            session.showUnverifiedGate = true
        } else {
            actions.onConfirmReleasePack()
        }
    }

    // Only reveal a new phase once. Progress ticks must not pull the user back while editing.
    val phase = state.exportStatus.resultPhase()
    LaunchedEffect(project.id, phase) {
        val shouldReveal = phase == ExportPhase.RENDERING || phase == ExportPhase.FAILED ||
            phase == ExportPhase.GALLERY_FAILED
        if (shouldReveal) {
            if (state.isTablet) session.tabletInspectorTab = 2 else session.phoneBottomTab = 3
            val list = if (state.isTablet) session.tabletListState else session.phoneListState
            list.requestScrollToItem(0)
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
                        when {
                            session.pendingPrivacyIsRelease -> triggerReleasePackWithGate()
                            session.pendingPrivacyIsBatch -> triggerBatchExportWithGate()
                            else -> triggerExportWithGate()
                        }
                        session.pendingPrivacyIsBatch = false
                        session.pendingPrivacyIsRelease = false
                    }
                    else -> Unit
                }
            },
            onDeny = {
                session.pendingPrivacyType = null
                session.pendingPrivacyIsBatch = false
                session.pendingPrivacyIsRelease = false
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
        factLedger = factLedger,
        gatePendingCount = gatePendingCount,
        motionsByClip = motionsByClip,
        sfxByClip = sfxByClip,
        cuesByClip = cuesByClip,
        redactionsByClip = redactionsByClip,
        rawRedactionsByClip = rawRedactionsByClip,
        quickDirectives = quickDirectives,
        launchSafeCustomBgmPicker = ::launchSafeCustomBgmPicker,
        triggerExportWithGate = ::triggerExportWithGate,
        triggerBatchExportWithGate = ::triggerBatchExportWithGate,
        triggerReleasePackWithGate = ::triggerReleasePackWithGate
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
internal fun EditDirectorNotesSection(
    state: EditStudioUiState,
    actions: EditStudioActions,
    session: EditStudioSessionState,
    derived: EditStudioDerivedContext,
    crossPendingCount: Int
) {
    // R13：统一成片诊断入口（只读汇总阻断 / 建议 / 未检查；默认展开阻断，动作优先复用已有定位回调）
    val diagnosisInput = rememberFilmDiagnosisInput(
        state = state,
        derived = derived,
        platform = PrePublishPlatform.GENERAL,
        generatedAtMs = remember(derived.project.id) { System.currentTimeMillis() }
    )
    val diagnosisReport = remember(diagnosisInput) { FilmDiagnosisEngine.build(diagnosisInput) }
    FilmDiagnosisCard(
        report = diagnosisReport,
        onAction = { item ->
            performDiagnosisAction(item, state, actions, session, closeDialog = false)
        },
        onOpenAll = {
            actions.onResetPrePublishCheckOutputs()
            session.showPrePublishCheck = true
        }
    )
    Spacer(modifier = Modifier.height(8.dp))
    val report = state.storyArcReport
    if (report != null) {
        DirectorNotesCard(
            report = report,
            onLocateClip = { clipId, globalStartMs ->
                actions.onSelectPreviewClip(clipId)
                session.seekSeq++
                session.seekRequest = session.seekSeq to globalStartMs
            },
            onStartReshoot = actions.onStartStoryArcReshoot
        )
        Spacer(modifier = Modifier.height(8.dp))
    }
    // 跨片段事实一致性账本入口（导演笔记附近）：全片事实时间轴 + 前后矛盾提示与裁决
    StudioCard(
        modifier = Modifier.fillMaxWidth(),
        cornerRadius = 16.dp,
        containerColor = if (crossPendingCount > 0) CueColors.AccentAmberSoft else CueColors.SurfaceSubtle,
        borderColor = if (crossPendingCount > 0) CueColors.AccentAmber.copy(alpha = 0.35f) else CueColors.BorderHairline,
        contentPadding = 12.dp,
        onClick = { session.showFactLedger = true }
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = Icons.AutoMirrored.Outlined.FactCheck,
                contentDescription = null,
                tint = if (crossPendingCount > 0) CueColors.AccentAmber else CueColors.AccentBlue,
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "跨片段事实一致性账本",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    color = CueColors.InkPrimary
                )
                Text(
                    text = if (crossPendingCount > 0) {
                        "全片事实时间轴 · $crossPendingCount 项疑似不一致待确认（确定性规则，不做语义纠错）"
                    } else {
                        "全片事实时间轴 · 口述/字幕与画面 OCR 事实聚合（确定性规则，不做语义纠错）"
                    },
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                    color = CueColors.InkSecondary
                )
            }
            CueTextAction(text = "查看", onClick = { session.showFactLedger = true }, status = CueStatus.INFO)
        }
    }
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
internal fun EditMulticamPanel(
    state: EditStudioUiState,
    actions: EditStudioActions
) = EditMulticamSection(state = state, actions = actions)

@Composable
internal fun EditSoundHighlightPanel(
    state: EditStudioUiState,
    actions: EditStudioActions,
    session: EditStudioSessionState
) = EditSoundHighlightSection(state = state, actions = actions, session = session)

@Composable
internal fun EditChapterSection(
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
internal fun ManualRedactionEditSection(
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

    // P04：窄屏 / 大字号下「手动脱敏」入口与全片脱敏统计标签放不下一行时换行显示，隐私状态不被裁切。
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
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
            // 与 48dp 高的脱敏入口按钮居中对齐（换到第二行时同样保持可读）
            Box(modifier = Modifier.heightIn(min = 48.dp), contentAlignment = Alignment.CenterStart) {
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
internal fun EditSensitiveRedactionSection(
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
internal fun EditStudioTopBar(
    projectTitle: String,
    includedCount: Int,
    onOpenLanRelay: () -> Unit,
    onGoCamera: () -> Unit,
    onTriggerExport: () -> Unit,
    onOpenAiTransparency: () -> Unit = {},
    transparencyLabel: String = "AI 决策说明",
    /** 任务卡 03：精剪收起全局导航后仍保留清晰的项目返回 / 转相册 / 展开导航入口（平板与横屏使用）。 */
    onGoProjects: () -> Unit = {},
    onGoAlbum: () -> Unit = {},
    navCollapsed: Boolean = false,
    onToggleNav: (() -> Unit)? = null
) {
    val navBackPill: @Composable () -> Unit = {
        StudioPill(
            onClick = onGoProjects,
            containerColor = CueColors.SurfaceMuted,
            horizontalPadding = 10.dp,
            verticalPadding = 6.dp,
            minTouchTarget = true
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.AutoMirrored.Outlined.ArrowBack,
                    contentDescription = null,
                    tint = CueColors.InkSecondary,
                    modifier = Modifier.size(14.dp)
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text("返回项目", fontSize = 12.sp, fontWeight = FontWeight.Medium, color = CueColors.InkPrimary, maxLines = 1, softWrap = false)
            }
        }
    }
    val albumPill: @Composable () -> Unit = {
        StudioPill(
            onClick = onGoAlbum,
            containerColor = CueColors.SurfaceMuted,
            horizontalPadding = 10.dp,
            verticalPadding = 6.dp,
            minTouchTarget = true
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Outlined.PhotoLibrary,
                    contentDescription = null,
                    tint = CueColors.AccentBlue,
                    modifier = Modifier.size(14.dp)
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text("转相册", fontSize = 12.sp, fontWeight = FontWeight.Medium, color = CueColors.InkPrimary, maxLines = 1, softWrap = false)
            }
        }
    }
    val navTogglePill: (@Composable () -> Unit)? = onToggleNav?.let { toggle -> {
        StudioPill(
            onClick = toggle,
            containerColor = if (navCollapsed) CueColors.AccentBlueSoft else CueColors.SurfaceMuted,
            borderColor = if (navCollapsed) CueColors.AccentBlue.copy(alpha = 0.30f) else null,
            horizontalPadding = 10.dp,
            verticalPadding = 6.dp,
            minTouchTarget = true
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Outlined.Menu,
                    contentDescription = null,
                    tint = if (navCollapsed) CueColors.AccentBlue else CueColors.InkSecondary,
                    modifier = Modifier.size(14.dp)
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = if (navCollapsed) "展开导航" else "收起导航",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = if (navCollapsed) CueColors.AccentBlue else CueColors.InkPrimary,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }
    } }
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
        val topBarMaxWidth = maxWidth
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
                    navBackPill()
                    albumPill()
                    navTogglePill?.invoke()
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
                // 入口按宽度折行（最多约占 64% 宽度），避免收起侧栏后标题被过多入口挤压
                FlowRow(
                    modifier = Modifier.widthIn(max = topBarMaxWidth * 0.64f),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    navBackPill()
                    albumPill()
                    navTogglePill?.invoke()
                    transparencyPill()
                    relayPill()
                    shootPill()
                    exportPill()
                }
            }
        }
    }
}

