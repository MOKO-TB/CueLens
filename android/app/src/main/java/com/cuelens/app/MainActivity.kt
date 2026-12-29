package com.cuelens.app

import android.content.Intent
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.content.pm.PackageInfoCompat
import androidx.lifecycle.ViewModelProvider
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesomeMotion
import androidx.compose.material.icons.outlined.MovieCreation
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.cuelens.app.capsule.TimeCapsuleEngine
import com.cuelens.app.cloud.RightsReceiptBuilder
import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.ExportReceiptStore
import com.cuelens.app.data.LocalDataClearAction
import com.cuelens.app.feedback.AnonymousContextBuilder
import com.cuelens.app.model.DirectorNote
import com.cuelens.app.model.ExportAspectRatio
import com.cuelens.app.model.ExportStatus
import com.cuelens.app.privacy.PrivacyDataFlowBuilder
import com.cuelens.app.model.QualityLabel
import com.cuelens.app.model.ShotType
import com.cuelens.app.receipt.CreationReceiptRequest
import com.cuelens.app.receipt.ReceiptToolVersion
import com.cuelens.app.transparency.AiTransparencyBuilder
import com.cuelens.app.audioquality.CaptureAudioQualityAction
import com.cuelens.app.ui.CueTab
import com.cuelens.app.ui.MainViewModel
import com.cuelens.app.ui.readCreatorJourneyExtras
import com.cuelens.app.ui.components.CaptureAudioQualityOverlay
import com.cuelens.app.ui.onCaptureAudioQualityAction
import com.cuelens.app.ui.scanSupplementClipForReplacement
import com.cuelens.app.ui.rescanSupplementClip
import com.cuelens.app.ui.cancelSupplementScan
import com.cuelens.app.ui.quoteKeepShortState
import com.cuelens.app.ui.openQuoteKeepShort
import com.cuelens.app.ui.closeQuoteKeepShort
import com.cuelens.app.ui.selectKeepShortQuote
import com.cuelens.app.ui.setKeepShortTarget
import com.cuelens.app.ui.setKeepShortManualRange
import com.cuelens.app.ui.setKeepShortManualRangeConfirmed
import com.cuelens.app.ui.setKeepShortListenConfirmed
import com.cuelens.app.ui.generateKeepShortDrafts
import com.cuelens.app.ui.previewKeepShortDraft
import com.cuelens.app.ui.stopKeepShortPreview
import com.cuelens.app.ui.saveKeepShortDraft
import com.cuelens.app.ui.restoreKeepShortBeforeSave
import com.cuelens.app.ui.dismissKeepShortMessage
import com.cuelens.app.ui.changeClipTarget
import com.cuelens.app.ui.confirmClipTarget
import com.cuelens.app.ui.openMeaningCheck
import com.cuelens.app.ui.keepMeaningCurrent
import com.cuelens.app.ui.authorizeMeaningRewrite
import com.cuelens.app.ui.acknowledgeMeaningPicture
import com.cuelens.app.ui.confirmMeaningSource
import com.cuelens.app.ui.applyMeaningRestore
import com.cuelens.app.ui.dismissMeaningMessage
import com.cuelens.app.ui.confirmPendingReuse
import com.cuelens.app.ui.confirmRemedyUseExisting
import com.cuelens.app.ui.correctClipProfile
import com.cuelens.app.ui.deferRemedyGap
import com.cuelens.app.ui.dismissPendingReuse
import com.cuelens.app.ui.dismissRemedyFeedback
import com.cuelens.app.ui.dropRemedyAssertion
import com.cuelens.app.ui.markRemedyPromptSeen
import com.cuelens.app.ui.removeClipAssociation
import com.cuelens.app.ui.resetRemedyDisposition
import com.cuelens.app.ui.saveRemedyOralNote
import com.cuelens.app.ui.setRemedyLeftScene
import com.cuelens.app.ui.shouldPromptRemedy
import com.cuelens.app.ui.startRemedyShoot
import com.cuelens.app.animatic.AnimaticMode
import com.cuelens.app.ui.cancelAnimaticSwap
import com.cuelens.app.ui.closeAnimaticPreview
import com.cuelens.app.ui.confirmAnimaticSwap
import com.cuelens.app.ui.consumeAnimaticReturn
import com.cuelens.app.ui.dismissAnimaticFeedback
import com.cuelens.app.ui.generateAnimaticDraft
import com.cuelens.app.ui.moveAnimaticItem
import com.cuelens.app.ui.openAnimaticPreview
import com.cuelens.app.ui.previewAnimaticSwap
import com.cuelens.app.ui.restoreAnimaticItem
import com.cuelens.app.ui.selectAnimaticItem
import com.cuelens.app.ui.setAnimaticBudget
import com.cuelens.app.ui.setAnimaticMode
import com.cuelens.app.ui.skipAnimaticItem
import com.cuelens.app.ui.startAnimaticShoot
import com.cuelens.app.ui.toggleAnimaticPin
import com.cuelens.app.ui.components.AnimaticStoryboardDialog
import com.cuelens.app.ui.screens.AnimaticPreviewDialog
import com.cuelens.app.ui.components.PrivacyAccessConsentDialog
import com.cuelens.app.ui.components.PrivacyAccessType
import com.cuelens.app.ui.components.PrivacyConsentStore
import com.cuelens.app.ui.components.StudioBottomBar
import com.cuelens.app.ui.components.StudioNavItem
import com.cuelens.app.ui.components.StudioNavigationRail
import androidx.activity.compose.BackHandler
import com.cuelens.app.ui.screens.QuoteKeepShortDialog
import com.cuelens.app.ui.screens.QuoteKeepShortDialogActions
import com.cuelens.app.ui.screens.QuotePictureDialog
import com.cuelens.app.ui.QuoteInsertStatus
import com.cuelens.app.ui.analyzeStableRangeOnDemand
import com.cuelens.app.ui.applyQuoteInsertDraft
import com.cuelens.app.ui.applyQuoteReshootPictureReplacement
import com.cuelens.app.ui.applyStableRangeToClip
import com.cuelens.app.ui.clearQuoteInsertStatus
import com.cuelens.app.ui.saveStableRangeLock
import com.cuelens.app.ui.stableRangeRecordFor
import com.cuelens.app.ui.noteQuoteKept
import com.cuelens.app.ui.removePictureReplacement
import com.cuelens.app.ui.reselectPictureReplacement
import com.cuelens.app.ui.dismissPictureReplacementMessage
import com.cuelens.app.ui.validatePictureReplacementDraft
import com.cuelens.app.ui.savePictureReplacementDraft
import com.cuelens.app.ui.screens.GuidedReshootDialog
import com.cuelens.app.ui.screens.QuoteReshootReturnDialog
import com.cuelens.app.ui.screens.LeaveRemedyDialog
import com.cuelens.app.ui.screens.CameraCueScreen
import com.cuelens.app.ui.screens.ClipLabelCalibrationDialog
import com.cuelens.app.ui.screens.AiTransparencyDialog
import com.cuelens.app.ui.screens.CreationReceiptDialog
import com.cuelens.app.ui.screens.CreatorJourneyInputs
import com.cuelens.app.ui.screens.EditStudioActions
import com.cuelens.app.ui.screens.EditStudioBackLogic
import com.cuelens.app.ui.screens.EditStudioScreen
import com.cuelens.app.ui.screens.EditStudioSessionState
import com.cuelens.app.ui.screens.EditStudioUiState
import com.cuelens.app.ui.screens.FeedbackPanelDialog
import com.cuelens.app.ui.screens.LanRelayDialog
import com.cuelens.app.ui.screens.MulticamAlignDialog
import com.cuelens.app.ui.screens.ProjectsScreen
import com.cuelens.app.ui.screens.DemoQuickStartHost
import com.cuelens.app.ui.screens.DemoQuickStartResumeAction
import com.cuelens.app.ui.openDemoQuickStart
import com.cuelens.app.ui.components.CueStatusBanner
import com.cuelens.app.ui.theme.CueStatus
import com.cuelens.app.ui.screens.PostShootGapReportDialog
import com.cuelens.app.ui.screens.PrivacyDataManagerDialog
import com.cuelens.app.ui.screens.RightsReceiptDialog
import com.cuelens.app.ui.screens.SemanticAlbumScreen
import com.cuelens.app.ui.screens.SettingsDialog
import com.cuelens.app.ui.screens.TelemetryDashboardDialog
import com.cuelens.app.ui.screens.TimeCapsuleDialog
import com.cuelens.app.ui.screens.WordTranscriptDialog
import com.cuelens.app.ui.theme.CueColors
import com.cuelens.app.ui.theme.CueLensTheme
import com.cuelens.app.ui.theme.isCueDarkTheme
import com.cuelens.app.widget.CueLensQuickWidgetProvider
import com.cuelens.app.widget.WidgetDeepLinkSpec
import com.cuelens.app.widget.WidgetDestination
import com.cuelens.app.widget.WidgetLaunchRequest
import com.cuelens.app.widget.WidgetPanel
import java.io.File

class MainActivity : ComponentActivity() {
    private var openProCameraFromWidget by mutableStateOf(false)
    private var widgetProCameraNonce by mutableIntStateOf(0)
    /** 需要等主界面数据就绪后再执行的组件请求（槽位补拍锁定、弹层类跳转）；消费后由 CueLensRoot 清空。 */
    private var pendingWidgetRequest by mutableStateOf<WidgetLaunchRequest?>(null)
    /** 仅当处于取景页且开启盲操时注册；返回 true 拦截音量键。 */
    private var cameraBlindKeyHandler: ((Int) -> Boolean)? = null

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if ((keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) &&
            event?.repeatCount == 0
        ) {
            val handled = cameraBlindKeyHandler?.invoke(keyCode) == true
            if (handled) return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT)
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
        }
        super.onCreate(savedInstanceState)
        com.cuelens.app.util.LocalCrashLogger.install(this)
        val vm = ViewModelProvider(this)[MainViewModel::class.java]
        // 仅在首次创建时消费启动 Intent；配置变更 / 进程重建恢复界面时不重复弹出缺口报告等弹层。
        if (savedInstanceState == null) {
            handleWidgetLaunchIntent(intent, vm)
        }

        setContent {
            val vlmConfig by vm.vlmConfig.collectAsState()
            val isDark = isCueDarkTheme(vlmConfig.themeMode)

            DisposableEffect(isDark) {
                enableEdgeToEdge(
                    statusBarStyle = if (isDark) {
                        SystemBarStyle.dark(Color.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                    },
                    navigationBarStyle = if (isDark) {
                        SystemBarStyle.dark(Color.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                    }
                )
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    window.isNavigationBarContrastEnforced = false
                }
                onDispose {}
            }

            CueLensTheme(themeMode = vlmConfig.themeMode) {
                CueLensRoot(
                    vm = vm,
                    initialProCameraMode = openProCameraFromWidget,
                    proCameraLaunchNonce = widgetProCameraNonce,
                    widgetRequest = pendingWidgetRequest,
                    onConsumeWidgetRequest = { pendingWidgetRequest = null },
                    onRegisterCameraKeyHandler = { handler -> cameraBlindKeyHandler = handler }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val vm = ViewModelProvider(this)[MainViewModel::class.java]
        handleWidgetLaunchIntent(intent, vm)
    }

    /**
     * 解析桌面小组件点击：优先 Deep Link（cuelens://widget/open?...），回退旧版 extra。
     * 页面类立即切 Tab；补拍槽位与弹层类交给 CueLensRoot 在数据就绪后消费。
     */
    private fun handleWidgetLaunchIntent(intent: Intent?, vm: MainViewModel) {
        if (intent == null) return
        val request = WidgetDeepLinkSpec.resolve(
            dataUri = intent.dataString,
            legacyTab = intent.getStringExtra(CueLensQuickWidgetProvider.EXTRA_LAUNCH_TAB),
            legacyOpenProCamera = intent.getBooleanExtra(CueLensQuickWidgetProvider.EXTRA_OPEN_PRO_CAMERA, false),
            extraTarget = intent.getStringExtra(WidgetDeepLinkSpec.EXTRA_DEEP_LINK_TARGET),
            extraSlotId = intent.getLongExtra(WidgetDeepLinkSpec.EXTRA_SHOOT_SLOT_ID, -1L).takeIf { it > 0L },
            extraPanel = intent.getStringExtra(WidgetDeepLinkSpec.EXTRA_WIDGET_PANEL),
            extraSource = intent.getStringExtra(WidgetDeepLinkSpec.EXTRA_WIDGET_SOURCE)
        ) ?: return
        val destination = request.destination
        val targetTab = destination.tabName?.let { name -> runCatching { CueTab.valueOf(name) }.getOrNull() }
        openProCameraFromWidget = destination == WidgetDestination.CAMERA_PRO
        if (openProCameraFromWidget) {
            widgetProCameraNonce += 1
        }
        when {
            destination == WidgetDestination.CAMERA_SLOT -> {
                if (targetTab != null) vm.switchTab(targetTab)
                pendingWidgetRequest = request
            }
            destination.panel != null -> {
                if (targetTab != null) vm.switchTab(targetTab)
                pendingWidgetRequest = request
            }
            targetTab != null -> {
                pendingWidgetRequest = null
                vm.switchTab(targetTab)
            }
        }
    }
}

@Composable
private fun CueLensRoot(
    vm: MainViewModel,
    initialProCameraMode: Boolean = false,
    proCameraLaunchNonce: Int = 0,
    widgetRequest: WidgetLaunchRequest? = null,
    onConsumeWidgetRequest: () -> Unit = {},
    onRegisterCameraKeyHandler: (((Int) -> Boolean)?) -> Unit = {}
) {
    val currentTab by vm.currentTab.collectAsState()
    val demoGuide by vm.demoQuickStart.collectAsState()
    val preparingDemo by vm.preparingFirstDemo.collectAsState()
    val canResumeDemo = demoGuide.started && !demoGuide.visible
    val openDemoGuide = { vm.openDemoQuickStart() }
    val projects by vm.projects.collectAsState()
    val activeProjectId by vm.activeProjectId.collectAsState()
    var lastWorkspace by rememberSaveable(activeProjectId) { mutableStateOf<CueTab?>(null) }
    LaunchedEffect(activeProjectId, currentTab) {
        if (currentTab == CueTab.CAMERA || currentTab == CueTab.EDIT) lastWorkspace = currentTab
    }
    val activeProject by vm.activeProject.collectAsState()
    val activeSlots by vm.activeSlots.collectAsState()
    val activeClips by vm.activeClips.collectAsState()
    val allClips by vm.allClips.collectAsState()
    val factChecks by vm.activeFactChecks.collectAsState()
    val motionOverlays by vm.activeMotionOverlays.collectAsState()
    val sfxEvents by vm.activeSfxEvents.collectAsState()
    val subtitleCues by vm.activeSubtitleCues.collectAsState()
    val activePictureReplacements by vm.activePictureReplacements.collectAsState()
    val activeResolvedPictureReplacements by vm.activeResolvedPictureReplacements.collectAsState()
    val pictureReplacementMessage by vm.pictureReplacementMessage.collectAsState()
    val supplementScanStates by vm.supplementScanStates.collectAsState()
    val meaningCheckReport by vm.activeMeaningCheck.collectAsState()
    val meaningMessage by vm.meaningMessage.collectAsState()
    val agentToolSteps by vm.agentToolSteps.collectAsState()
    val agentChatMessages by vm.agentChatMessages.collectAsState()
    val otioExportPath by vm.otioExportPath.collectAsState()
    val gapRadar by vm.gapRadarState.collectAsState()
    val liveMetrics by vm.liveMetrics.collectAsState()
    val lastCapturedClipId by vm.lastCapturedClipId.collectAsState()
    val captureAudioQualityCard by vm.captureAudioQualityCard.collectAsState()
    val lockedSlotId by vm.lockedSlotId.collectAsState()
    val selectedPreviewClipId by vm.selectedPreviewClipId.collectAsState()
    val vlmConfig by vm.vlmConfig.collectAsState()
    val isPlanning by vm.isPlanning.collectAsState()
    val isImporting by vm.isImporting.collectAsState()
    val planSummaryNote by vm.planSummaryNote.collectAsState()
    val edgeNarrativeDraft by vm.edgeNarrativeDraft.collectAsState()
    val canUndo by vm.canUndo.collectAsState()
    val lastCutDiff by vm.lastCutDiff.collectAsState()
    val exportStatus by vm.exportStatus.collectAsState()
    val telemetryRecords by vm.telemetryRecords.collectAsState()
    val lanRelayState by vm.lanRelayState.collectAsState()
    val activeTranscript by vm.activeTranscript.collectAsState()
    val isTranscribing by vm.isTranscribing.collectAsState()
    val subtitleExportPath by vm.subtitleExportPath.collectAsState()
    val telemetryCsvPath by vm.telemetryCsvPath.collectAsState()
    val benchmarkReport by vm.benchmarkReport.collectAsState()
    val isRunningBenchmark by vm.isRunningBenchmark.collectAsState()
    val benchmarkProgressText by vm.benchmarkProgressText.collectAsState()
    val benchmarkMdPath by vm.benchmarkMdPath.collectAsState()
    val liveDirectorHint by vm.liveDirectorHint.collectAsState()
    val isAnalyzingLiveScene by vm.isAnalyzingLiveScene.collectAsState()
    val previewRevision by vm.previewRevision.collectAsState()
    val coverCandidates by vm.coverCandidates.collectAsState()
    val publishCopyPack by vm.publishCopyPack.collectAsState()
    val isGeneratingPublishPack by vm.isGeneratingPublishPack.collectAsState()
    val coverSavedMessage by vm.coverSavedMessage.collectAsState()
    val isLoadingShareReviewCovers by vm.isLoadingShareReviewCovers.collectAsState()
    val shareReviewSavedMessage by vm.shareReviewSavedMessage.collectAsState()
    val batchExport by vm.batchExport.collectAsState()
    val isCreatingCreativeClip by vm.isCreatingCreativeClip.collectAsState()
    val activeTimelineVersions by vm.activeTimelineVersions.collectAsState()
    val canRollbackVersionSwitch by vm.canRollbackVersionSwitch.collectAsState()
    val stanceReport by vm.stanceReport.collectAsState()
    val isDerivingStanceVersions by vm.isDerivingStanceVersions.collectAsState()
    val stanceVersionMessage by vm.stanceVersionMessage.collectAsState()
    val optimizingVersionId by vm.optimizingVersionId.collectAsState()
    // S03：保留原话做短版（版本面板唯一入口；草稿只在内存，临时保护选择不持久化）
    val quoteKeepShortState by vm.quoteKeepShortState.collectAsState()
    val postShootGapReport by vm.postShootGapReport.collectAsState()
    val isInstallingDemo by vm.isInstallingDemo.collectAsState()
    val isInstallingCapsuleDemo by vm.isInstallingCapsuleDemo.collectAsState()
    val isCreatingCapsuleDraft by vm.isCreatingCapsuleDraft.collectAsState()
    val feedbackMessage by vm.feedbackMessage.collectAsState()
    val feedbackPanel by vm.feedbackPanel.collectAsState()
    val feedbackExportFiles by vm.feedbackExportFiles.collectAsState()
    val feedbackPanelMessage by vm.feedbackPanelMessage.collectAsState()
    val trialBenchmark by vm.trialBenchmark.collectAsState()
    val trialBenchmarkExportFiles by vm.trialBenchmarkExportFiles.collectAsState()
    val trialBenchmarkMessage by vm.trialBenchmarkMessage.collectAsState()
    val aiTransparencyExportFiles by vm.aiTransparencyExportFiles.collectAsState()
    val aiTransparencyMessage by vm.aiTransparencyMessage.collectAsState()
    val creationReceiptExportFiles by vm.creationReceiptExportFiles.collectAsState()
    val creationReceiptMessage by vm.creationReceiptMessage.collectAsState()
    val prePublishCheckExportFiles by vm.prePublishCheckExportFiles.collectAsState()
    val prePublishCheckMessage by vm.prePublishCheckMessage.collectAsState()
    val releasePack by vm.releasePack.collectAsState()
    val canUndoRedaction by vm.canUndoRedaction.collectAsState()
    val activeChapters by vm.activeChapters.collectAsState()
    val storyArcReport by vm.storyArcReport.collectAsState()
    val storyArcLocate by vm.storyArcLocate.collectAsState()
    val guidedReshoot by vm.guidedReshoot.collectAsState()
    val quoteReturnDecision by vm.quoteReturnDecision.collectAsState()
    val isPlacingReshoot by vm.isPlacingReshoot.collectAsState()
    val isSavingGuidedClip by vm.isSavingGuidedClip.collectAsState()
    val pendingAutoSuggestions by vm.pendingAutoSuggestions.collectAsState()
    // 任务卡 02：统一下一镜计划（与相机 / 清单 / 首页 / 收工检查同源）与「明确复用」提示。
    val shotGoalPlan by vm.shotGoalPlan.collectAsState()
    val pendingReusePrompt by vm.pendingReusePrompt.collectAsState()
    // 任务卡 06：收工补救方案（与缺口报告同源，自动复算）与弹窗内反馈；弹窗由用户点「去剪辑」或主动查看触发。
    val remedyPlan by vm.remedyPlan.collectAsState()
    val remedyFeedback by vm.remedyFeedback.collectAsState()
    // 任务卡 09：试看序列（由 remedyPlan 派生）+ 临时会话反馈 + 补拍确认后的返回事件。
    val animaticPreview by vm.animaticPreview.collectAsState()
    val animaticFeedback by vm.animaticFeedback.collectAsState()
    val isGeneratingAnimaticDraft by vm.isGeneratingAnimaticDraft.collectAsState()
    val animaticReturn by vm.animaticReturn.collectAsState()
    var calibratingClip by remember { mutableStateOf<ClipEntity?>(null) }
    var showRemedyDialog by remember(activeProjectId) { mutableStateOf(false) }
    var showAnimaticPreview by remember(activeProjectId) { mutableStateOf(false) }
    var quoteSourceId by remember(activeProjectId) { mutableStateOf<Long?>(null) }
    val quoteSource = activeClips.firstOrNull { it.id == quoteSourceId && currentTab == CueTab.EDIT }
    // 任务卡 04：从原话找画面 → 确认采用的状态（成功后面板自动关闭，被拒时留在弹窗显示原因）
    val quoteInsertStatus by vm.quoteInsertStatus.collectAsState()
    LaunchedEffect(quoteInsertStatus) {
        if (quoteInsertStatus is QuoteInsertStatus.Applied) {
            quoteSourceId = null
        }
    }
    // P03：原句补拍返回先核对；只有 READY（同工程 / 素材存在 / 字幕未重生成 / 原区间有效 / 脱敏已核实）才打开预览确认弹窗。
    val quoteReturnForActive = quoteReturnDecision?.takeIf { it.projectId == activeProjectId }
    val reshootReview = guidedReshoot?.takeIf {
        it.candidateId != null && currentTab == CueTab.EDIT &&
            (it.quote == null || quoteReturnForActive?.isReady == true)
    }
    val quoteReturnNotice = quoteReturnForActive?.takeIf {
        !it.isReady && currentTab == CueTab.EDIT && guidedReshoot?.candidateId == null
    }
    // 任务卡 03：精剪会话按项目提升持有（切页 / 打开候选 / 返回剪辑后恢复播放头、选中片段、滚动位置与缩放）；
    // 相册网格滚动位置同样提升到根作用域，反复切页不丢位置。
    val editSession = remember(activeProjectId) { EditStudioSessionState() }
    val albumGridState = rememberLazyGridState()
    BackHandler(enabled = guidedReshoot != null && currentTab == CueTab.CAMERA) {
        vm.closeReshoot()
    }
    // 剪辑台面板由 EditStudioScreen 内部返回键优先逐层关闭；无面板时返回键从精剪回到项目页（与顶栏「返回项目」一致）
    BackHandler(enabled = currentTab == CueTab.EDIT) {
        vm.switchTab(CueTab.PROJECTS)
    }
    val styleDnaProfile by vm.styleDnaProfile.collectAsState()
    val styleDnaAppliedBanner by vm.styleDnaAppliedBanner.collectAsState()
    val travelogueProgress by vm.travelogueProgress.collectAsState()
    val travelogueMessage by vm.travelogueMessage.collectAsState()
    val contributors by vm.contributorSummaries.collectAsState()
    val isDerivingPerspectives by vm.isDerivingPerspectives.collectAsState()
    val perspectiveMessage by vm.perspectiveMessage.collectAsState()
    val bestTakeReport by vm.bestTakeReport.collectAsState()
    val bundleMessage by vm.bundleMessage.collectAsState()
    val storyDocMessage by vm.storyDocMessage.collectAsState()
    val jumpCutSummary by vm.jumpCutSummary.collectAsState()
    val isAnalyzingJumpCut by vm.isAnalyzingJumpCut.collectAsState()
    val reframeMode by vm.reframeMode.collectAsState()
    val reframeSummary by vm.reframeSummary.collectAsState()
    val canRedo by vm.canRedo.collectAsState()
    val undoCount by vm.undoCount.collectAsState()
    val redoCount by vm.redoCount.collectAsState()
    val historySummaries by vm.historySummaries.collectAsState()
    val brandingConfig by vm.brandingConfig.collectAsState()
    val ambienceType by vm.ambienceType.collectAsState()
    val recipePresets by vm.recipePresets.collectAsState()
    val referenceStyle by vm.referenceStyle.collectAsState()
    val shootingStats by vm.shootingStats.collectAsState()
    val isGeneratingChapters by vm.isGeneratingChapters.collectAsState()
    val chapterMessage by vm.chapterMessage.collectAsState()
    val chapterExportPath by vm.chapterExportPath.collectAsState()
    val soundHighlightState by vm.soundHighlightState.collectAsState()
    val isAnalyzingSoundHighlights by vm.isAnalyzingSoundHighlights.collectAsState()
    val soundHighlightProgress by vm.soundHighlightProgress.collectAsState()
    val soundHighlightMessage by vm.soundHighlightMessage.collectAsState()
    val soundHighlightExportPath by vm.soundHighlightExportPath.collectAsState()
    val isAnalyzingSensitiveRegions by vm.isAnalyzingSensitiveRegions.collectAsState()
    val sensitiveScanProgress by vm.sensitiveScanProgress.collectAsState()
    val sensitiveScanMessage by vm.sensitiveScanMessage.collectAsState()
    val privacyDataMessage by vm.privacyDataMessage.collectAsState()
    val privacyDataRevision by vm.privacyDataRevision.collectAsState()
    val isWipingData by vm.isWipingData.collectAsState()
    val storageHealthReport by vm.storageHealthReport.collectAsState()
    val recycledClips by vm.recycledClips.collectAsState()
    val isCleaningStorage by vm.isCleaningStorage.collectAsState()

    LaunchedEffect(privacyDataRevision) {
        vm.refreshStorageHealthAndTrash()
    }
    val multicamState by vm.multicamState.collectAsState()
    val isAligningMulticam by vm.isAligningMulticam.collectAsState()
    val multicamProgress by vm.multicamProgress.collectAsState()
    val multicamMessage by vm.multicamMessage.collectAsState()

    val context = LocalContext.current
    var showSettings by remember { mutableStateOf(false) }
    var showTelemetry by remember { mutableStateOf(false) }
    var showLanRelay by remember { mutableStateOf(false) }
    var showMulticam by remember { mutableStateOf(false) }
    var showStoryboard by remember { mutableStateOf(false) }
    var showGapReport by remember { mutableStateOf(false) }
    var showRightsReceipt by remember { mutableStateOf(false) }
    var showAiTransparency by remember { mutableStateOf(false) }
    var showCreationReceipt by remember { mutableStateOf(false) }
    var creationReceiptOpenedAtMs by remember { mutableStateOf(0L) }
    var showFeedbackPanel by remember { mutableStateOf(false) }
    var showFeedbackConsentGate by remember { mutableStateOf(false) }
    var showFeedbackInvite by remember { mutableStateOf(false) }
    var showPrivacyDataManager by remember { mutableStateOf(false) }
    var showTimeCapsule by remember { mutableStateOf(false) }

    // 任务卡 09：从试看序列点缺口去补拍，确认后（预览插入 / 替换 / 确认已有关系 / 仅存素材）自动回到同一位置回看。
    LaunchedEffect(animaticReturn, activeProjectId) {
        val event = animaticReturn ?: return@LaunchedEffect
        if (event.projectId == activeProjectId && animaticPreview != null) {
            showStoryboard = false
            showGapReport = false
            showRemedyDialog = false
            showAnimaticPreview = true
        }
        vm.consumeAnimaticReturn()
    }

    // 时间胶囊：端侧自动聚合（只在本机计算，无 Key 离线可用；随 allClips / 项目列表变化自动重算）
    val demoProjectIds = remember(projects) {
        projects.filter { it.isDemoData }.map { it.id }.toSet()
    }
    val timeCapsules = remember(allClips, demoProjectIds) {
        TimeCapsuleEngine.generateCapsules(
            allClips = allClips,
            demoProjectIds = demoProjectIds
        )
    }
    val openTimeCapsule: () -> Unit = {
        vm.dismissFeedbackMessage()
        showTimeCapsule = true
    }

    // 入口：设置页 / 导出成功卡片 → 未同意时先走现有同意弹窗；已同意直接打开面板
    val openFeedbackPanel: () -> Unit = {
        showSettings = false
        if (PrivacyConsentStore.hasConsented(context, PrivacyAccessType.FEEDBACK_PANEL)) {
            showFeedbackPanel = true
        } else {
            showFeedbackConsentGate = true
        }
    }
    // 导出完成后的非强制邀请：已同意 / 已提交 / 已「不再提示」或多次稍后则不打扰
    LaunchedEffect(exportStatus) {
        if (exportStatus is ExportStatus.Success && vm.shouldInviteFeedbackAfterExport()) {
            showFeedbackInvite = true
        }
    }
    val receiptToolVersion = remember(context) {
        val pkg = runCatching { context.packageManager.getPackageInfo(context.packageName, 0) }.getOrNull()
        ReceiptToolVersion(
            appName = "CueLens 随拍场记",
            platform = "Android",
            versionName = pkg?.versionName ?: "unknown",
            versionCode = pkg?.let { PackageInfoCompat.getLongVersionCode(it).toInt() } ?: 0
        )
    }
    // 每次打开回执弹窗固定生成时刻并清空上一次导出列表；哈希与回执内容由弹窗在 IO 线程即时构建
    val openCreationReceipt: () -> Unit = {
        creationReceiptOpenedAtMs = System.currentTimeMillis()
        vm.resetCreationReceiptOutputs()
        showCreationReceipt = true
    }
    val openGapReport: () -> Unit = { showGapReport = true }
    // 缺口报告内「导演笔记」：定位片段 → 关闭弹窗并切到剪辑台跳到该片段；补拍 → 复用未覆盖槽位锁定或仅切到取景页提示
    val locateClipFromStoryArc: (Long, Long) -> Unit = { clipId, globalStartMs ->
        showGapReport = false
        vm.requestStoryArcLocate(clipId, globalStartMs)
    }
    val reshootFromStoryArc: (DirectorNote) -> Unit = { note ->
        showGapReport = false
        vm.startStoryArcReshoot(note)
    }
    val shootGapSlot: (Long) -> Unit = { slotId ->
        showGapReport = false
        vm.openGapSlotToShoot(slotId)
    }
    val calibrateGapHint: (ShotType, Boolean) -> Unit = { type, useful ->
        vm.markGapHintFeedback(type, useful)
    }
    val correctClip: (Long, ShotType, QualityLabel) -> Unit = { clipId, shotType, quality ->
        vm.correctClipLabels(clipId, shotType, quality)
    }
    val installDemo: () -> Unit = { vm.installDemoProject(openEditor = true) }

    LaunchedEffect(Unit) { vm.ensureFirstLaunchDemoIfNeeded() }

    // 桌面小组件请求消费：槽位补拍锁定等待当前项目槽位加载；弹层类跳转复用现有弹窗与反馈同意门禁。
    LaunchedEffect(widgetRequest, activeSlots, activeProject) {
        val request = widgetRequest ?: return@LaunchedEffect
        if (request.destination != WidgetDestination.CAMERA_SLOT) return@LaunchedEffect
        val slotId = request.slotIdOrNull
        if (slotId == null) {
            vm.switchTab(CueTab.CAMERA)
            onConsumeWidgetRequest()
            return@LaunchedEffect
        }
        if (activeSlots.any { it.id == slotId }) {
            vm.openGapSlotToShoot(slotId)
            onConsumeWidgetRequest()
        } else if (activeProject != null) {
            // 组件渲染后槽位已被删除或更换：退化为普通取景页，不锁定不存在的槽位。
            vm.switchTab(CueTab.CAMERA)
            onConsumeWidgetRequest()
        }
    }

    LaunchedEffect(widgetRequest, postShootGapReport, activeProject) {
        val request = widgetRequest ?: return@LaunchedEffect
        when (request.destination.panel) {
            WidgetPanel.TELEMETRY -> {
                showTelemetry = true
                onConsumeWidgetRequest()
            }
            WidgetPanel.FEEDBACK -> {
                openFeedbackPanel()
                onConsumeWidgetRequest()
            }
            WidgetPanel.GAP_REPORT -> {
                if (postShootGapReport != null) {
                    showGapReport = true
                    onConsumeWidgetRequest()
                }
            }
            WidgetPanel.CREATION_RECEIPT -> {
                if (activeProject != null) {
                    openCreationReceipt()
                    onConsumeWidgetRequest()
                }
            }
            null -> Unit
        }
    }

    var transcriptTargetClip by remember { mutableStateOf<ClipEntity?>(null) }
    var isTabletModeObserved by remember { mutableStateOf(false) }

    val navItems = remember {
        listOf(
            StudioNavItem(CueTab.PROJECTS, CueTab.PROJECTS.title, Icons.Outlined.AutoAwesomeMotion),
            StudioNavItem(CueTab.CAMERA, CueTab.CAMERA.title, Icons.Outlined.Videocam),
            StudioNavItem(CueTab.EDIT, CueTab.EDIT.title, Icons.Outlined.MovieCreation),
            StudioNavItem(CueTab.ALBUM, CueTab.ALBUM.title, Icons.Outlined.PhotoLibrary)
        )
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(CueColors.BgCanvas)
    ) {
        // 任务卡 03：横屏手机（宽度 ≥ 600dp 但高度较矮，例如 914×411dp）继续使用手机布局（剪辑台横屏左右分栏 /
        // 手机取景 HUD / 手机相册），不再误用平板三栏而把预览和时间线挤没；真正平板高度充足，仍走平板布局。
        val isTablet = maxWidth >= 600.dp && maxHeight >= 480.dp
        val isWideTablet = maxWidth >= 840.dp
        isTabletModeObserved = isTablet
        val pageContent: @Composable (Modifier) -> Unit = { slotModifier ->
            Box(modifier = slotModifier) {
                when (currentTab) {
                    CueTab.PROJECTS -> ProjectsScreen(
                        projects = projects,
                        allClips = allClips,
                        activeProjectId = activeProjectId,
                        activeSlots = activeSlots,
                        vlmConfig = vlmConfig,
                        isTablet = isTablet,
                        onCreateProject = { title, tpl, intent ->
                            vm.createAndOpenProject(title, tpl, intent)
                        },
                        onSelectProject = { pid, tab ->
                            if (pid == activeProjectId) vm.switchTab(tab) else vm.selectProject(pid, tab)
                        },
                        lastWorkspace = lastWorkspace,
                        hasUndoHistory = canUndo || canUndoRedaction,
                        exportStatus = exportStatus,
                        blockedReplacements = activeResolvedPictureReplacements.count {
                            it.association.projectId == activeProjectId && !it.isExportable
                        },
                        pendingTake = guidedReshoot?.let { it.projectId == activeProjectId && it.candidateId != null } == true,
                        isImporting = isImporting,
                        onImportVideos = { projectId, uris ->
                            vm.importVideosFromGallery(uris, navigateToEdit = true, expectedProjectId = projectId)
                        },
                        demoEntry = when {
                            preparingDemo && !demoGuide.visible -> ({
                                CueStatusBanner(
                                    message = "正在本机准备示例，可先新建项目",
                                    status = CueStatus.INFO,
                                    actionLabel = "跳过引导",
                                    onAction = vm::skipFirstDemoGuide
                                )
                            })
                            canResumeDemo -> ({
                                DemoQuickStartResumeAction(demoGuide, openDemoGuide)
                            })
                            else -> null
                        },
                        onDeleteProject = { pid -> vm.deleteProject(pid) },
                        onOpenRelay = { showLanRelay = true },
                        onOpenTelemetry = { showTelemetry = true },
                        onOpenSettings = { showSettings = true },
                        onOpenStoryboard = { showStoryboard = true },
                        onGenerateCreativeScript = { vm.applyCreativeScriptToProject() },
                        onInstallDemo = installDemo,
                        isInstallingDemo = isInstallingDemo,
                        gapReport = postShootGapReport,
                        onOpenGapReport = openGapReport,
                        onOpenAiTransparency = { showAiTransparency = true },
                        onShootGapSlot = shootGapSlot,
                        onCalibrateGapHint = calibrateGapHint,
                        feedbackMessage = feedbackMessage,
                        onDismissFeedback = { vm.dismissFeedbackMessage() },
                        timeCapsules = timeCapsules,
                        onOpenTimeCapsule = openTimeCapsule,
                        bundleMessage = bundleMessage,
                        onExportProjectBundle = { vm.exportActiveProjectBundle() },
                        onImportProjectBundle = { uri -> vm.importProjectBundle(uri) },
                        onDismissBundleMessage = { vm.dismissBundleMessage() },
                        shootingStats = shootingStats,
                        reclaimableBytes = storageHealthReport?.totalReclaimableBytes ?: 0L,
                        orphanCount = storageHealthReport?.orphans?.size ?: 0,
                        trashCount = recycledClips.size,
                        onOpenStorageManager = {
                            vm.refreshStorageHealthAndTrash()
                            showPrivacyDataManager = true
                        },
                        onImportSharedShotList = { plan -> vm.importSharedShotList(plan) }
                    )

                    CueTab.CAMERA -> CameraCueScreen(
                        project = activeProject,
                        slots = activeSlots,
                        clips = activeClips,
                        lockedSlotId = lockedSlotId,
                        gapRadar = gapRadar,
                        liveMetrics = liveMetrics,
                        lastCapturedClipId = lastCapturedClipId,
                        vlmConfig = vlmConfig,
                        isImporting = isImporting,
                        isTablet = isTablet,
                        liveDirectorHint = liveDirectorHint,
                        isAnalyzingLiveScene = isAnalyzingLiveScene,
                        voiceCueManager = vm.voiceCueManager,
                        onLockSlot = { sid -> vm.lockSlot(sid) },
                        onCalibrateGapHint = calibrateGapHint,
                        feedbackMessage = feedbackMessage,
                        onDismissFeedback = { vm.dismissFeedbackMessage() },
                        onLiveMetrics = { vm.updateLiveMetrics(it) },
                        onClipSaved = { ticket, path, dur, note, bm, metrics, stableEvidence, audioExpected ->
                            vm.saveRecordedClip(
                                ticket, path, dur, note,
                                bookmarksJson = bm,
                                captureMetrics = metrics,
                                stableEvidence = stableEvidence,
                                audioExpected = audioExpected
                            )
                        },
                        captureAudioQualityCard = captureAudioQualityCard,
                        onCaptureAudioQualityAction = { action, clipId ->
                            vm.onCaptureAudioQualityAction(action, clipId)
                        },
                        onBeginCapture = { vm.beginCaptureSession() },
                        onAttachVoiceNote = { cid, note -> vm.attachVoiceNoteToClip(cid, note) },
                        onImportFromGallery = { uris -> vm.importVideosFromGallery(uris, navigateToEdit = false) },
                        onToggleEarphoneHints = { enabled ->
                            vm.saveConfig(vlmConfig.copy(earphoneHintsEnabled = enabled))
                        },
                        onToggleLiveDirector = { enabled ->
                            vm.saveConfig(vlmConfig.copy(aiLiveDirectorEnabled = enabled))
                        },
                        onAnalyzeLiveFrame = { b64 -> vm.analyzeLiveCameraFrame(b64) },
                        onGoProjects = {
                            if (guidedReshoot != null) vm.closeReshoot() else vm.switchTab(CueTab.PROJECTS)
                        },
                        onGoEdit = {
                            // 任务卡 06：「去剪辑」由用户主动触发。仅有相机实拍视频（纯导入项目不弹）、
                            // 有实质缺口或待确认补拍、且当前实质性缺口指纹未提示过时才弹收工检查；
                            // 同项目同指纹直接进剪辑，缺口变化（完成 / 新增 / 替代出现 / 候选入库）后再提示一次。
                            val plan = remedyPlan
                            if (guidedReshoot == null && plan != null && vm.shouldPromptRemedy(plan)) {
                                vm.dismissRemedyFeedback()
                                vm.dismissPendingReuse()
                                vm.markRemedyPromptSeen(plan)
                                showRemedyDialog = true
                            } else {
                                vm.switchTab(CueTab.EDIT)
                            }
                        },
                        reshootTitle = guidedReshoot?.title,
                        isSavingGuidedClip = isSavingGuidedClip,
                        reshootStableTargetMs = when (guidedReshoot?.shotType) {
                            ShotType.WIDE, ShotType.MEDIUM, ShotType.CLOSE_UP -> 3_000L
                            ShotType.TALKING -> 5_000L
                            else -> null
                        },
                        reshootDetail = guidedReshoot?.let { task ->
                            // 任务卡 06：补拍详情带上分镜与任务标识（收起时底部仍只显示一条「补拍 · 标题」）。
                            listOfNotNull(
                                task.shotType?.label?.substringBefore('/'),
                                task.guidance.takeIf { it.isNotBlank() },
                                task.taskId.takeIf { it.isNotBlank() }?.let { "任务标识 $it" }
                            ).joinToString(" · ")
                        },
                        onOpenStoryboard = { showStoryboard = true },
                        initialProMode = initialProCameraMode,
                        proModeLaunchNonce = proCameraLaunchNonce,
                        voiceCommandEnabled = vlmConfig.voiceCommandEnabled,
                        onToggleVoiceCommand = { enabled ->
                            vm.saveConfig(vlmConfig.copy(voiceCommandEnabled = enabled))
                        },
                        onApplyColorLut = { lut -> vm.setColorLut(lut) },
                        onRegisterCameraKeyHandler = onRegisterCameraKeyHandler
                    )

                    CueTab.EDIT -> EditStudioScreen(
                        state = EditStudioUiState(
                            project = activeProject,
                            clips = activeClips,
                            selectedPreviewClipId = selectedPreviewClipId,
                            factChecks = factChecks,
                            motionOverlays = motionOverlays,
                            sfxEvents = sfxEvents,
                            subtitleCues = subtitleCues,
                            timelineVersions = activeTimelineVersions,
                            canRollbackVersionSwitch = canRollbackVersionSwitch,
                            stanceReport = stanceReport,
                            isDerivingStanceVersions = isDerivingStanceVersions,
                            stanceVersionMessage = stanceVersionMessage,
                            optimizingVersionId = optimizingVersionId,
                            quoteKeepShortState = quoteKeepShortState,
                            agentToolSteps = agentToolSteps,
                            agentChatMessages = agentChatMessages,
                            otioExportPath = otioExportPath,
                            vlmConfig = vlmConfig,
                            isPlanning = isPlanning,
                            isCreatingCreativeClip = isCreatingCreativeClip,
                            planSummaryNote = planSummaryNote,
                            edgeNarrativeDraft = edgeNarrativeDraft,
                            canUndo = canUndo,
                            lastCutDiff = lastCutDiff,
                            exportStatus = exportStatus,
                            subtitleExportPath = subtitleExportPath,
                            isTablet = isTablet,
                            previewRevision = previewRevision,
                            coverCandidates = coverCandidates,
                            publishCopyPack = publishCopyPack,
                            isGeneratingPublishPack = isGeneratingPublishPack,
                            coverSavedMessage = coverSavedMessage,
                            slots = activeSlots,
                            gapReport = postShootGapReport,
                            calibrationMessage = feedbackMessage,
                            canUndoRedaction = canUndoRedaction,
                            chapters = activeChapters,
                            isGeneratingChapters = isGeneratingChapters,
                            chapterMessage = chapterMessage,
                            chapterExportPath = chapterExportPath,
                            soundHighlight = soundHighlightState,
                            isAnalyzingSoundHighlights = isAnalyzingSoundHighlights,
                            soundHighlightProgress = soundHighlightProgress,
                            soundHighlightMessage = soundHighlightMessage,
                            soundHighlightExportPath = soundHighlightExportPath,
                            isAnalyzingSensitiveRegions = isAnalyzingSensitiveRegions,
                            multicamSyncApplied = multicamState.syncCutApplied,
                            sensitiveScanProgress = sensitiveScanProgress,
                            sensitiveScanMessage = sensitiveScanMessage,
                            isLoadingShareReviewCovers = isLoadingShareReviewCovers,
                            shareReviewSavedMessage = shareReviewSavedMessage,
                            batchExport = batchExport,
                            storyArcReport = storyArcReport,
                            storyArcLocate = storyArcLocate,
                            isReshootReviewOpen = reshootReview != null,
                            isQuotePictureOpen = quoteSource != null,
                            styleDnaProfile = styleDnaProfile,
                            styleDnaAppliedBanner = styleDnaAppliedBanner,
                            travelogueProgress = travelogueProgress,
                            travelogueMessage = travelogueMessage,
                            contributors = contributors,
                            isDerivingPerspectives = isDerivingPerspectives,
                            perspectiveMessage = perspectiveMessage,
                            bestTakeReport = bestTakeReport,
                            storyDocMessage = storyDocMessage,
                            jumpCutSummary = jumpCutSummary,
                            isAnalyzingJumpCut = isAnalyzingJumpCut,
                            reframeMode = reframeMode,
                            reframeSummary = reframeSummary,
                            canRedo = canRedo,
                            undoCount = undoCount,
                            redoCount = redoCount,
                            historySummaries = historySummaries,
                            brandingConfig = brandingConfig,
                            activeAmbience = ambienceType,
                            recipePresets = recipePresets,
                            referenceStyle = referenceStyle,
                            prePublishCheckExportFiles = prePublishCheckExportFiles,
                            prePublishCheckMessage = prePublishCheckMessage,
                            releasePack = releasePack,
                            pendingAutoSuggestions = pendingAutoSuggestions,
                            clipProfiles = shotGoalPlan.clipProfiles,
                            pictureReplacements = activeResolvedPictureReplacements,
                            pictureReplacementMessage = pictureReplacementMessage,
                            supplementScans = supplementScanStates,
                            meaningCheckReport = meaningCheckReport,
                            meaningMessage = meaningMessage,
                            pendingReshootTitle = if (activeProjectId != null) vm.pendingReshootConflict(activeProjectId) else null,
                            // R17：遥测与只读补充证据（待预览补拍待办 / 原话↔补充画面关联），供「创作过程与成果展示」使用
                            telemetryRecords = telemetryRecords,
                            journeyExtras = remember(
                                activeProject?.id,
                                activeProject?.updatedAt,
                                activeClips,
                                factChecks,
                                subtitleCues,
                                pictureReplacementMessage,
                                meaningCheckReport,
                                exportStatus
                            ) { vm.readCreatorJourneyExtras(activeProject) }
                        ),
                        actions = EditStudioActions(
                            onSelectPreviewClip = { cid -> vm.selectPreviewClip(cid) },
                            onChangeStyle = { style -> vm.setNarrativeStyle(style) },
                            onChangeBgm = { track -> vm.setBgmTrack(track) },
                            onChangeLut = { lut -> vm.setColorLut(lut) },
                            onChangeAspectRatio = { ratio -> vm.setAspectRatio(ratio) },
                            onImportCustomBgm = { uri -> vm.importCustomBgm(uri) },
                            onClearCustomBgm = { vm.clearCustomBgm() },
                            onChangeTargetDuration = { sec -> vm.setTargetDurationSec(sec) },
                            onUndoCut = { vm.undoLastDirectorCut() },
                            onDismissDiff = { vm.dismissCutDiff() },
                            onAutoTrimAll = { vm.autoTrimAllClips() },
                            onRunNarrativePlan = { instr -> vm.runOneSentenceAgentEdit(instr) },
                            onRunAgentEdit = { instr, targetId, playheadMs ->
                                vm.runOneSentenceAgentEdit(instr, targetId, playheadMs)
                            },
                            onToggleClipUserLock = { cid, locked -> vm.toggleClipUserLock(cid, locked) },
                            onUpdateClipColor = { cid, b, c, s, v -> vm.updateClipColorAdjust(cid, b, c, s, v) },
                            onUpdateClipTransform = { cid, rot, mir, zoom -> vm.updateClipTransform(cid, rot, mir, zoom) },
                            onUpdateClipKenBurns = { cid, mode -> vm.updateClipKenBurns(cid, mode) },
                            onUpdateClipAudioFades = { cid, fi, fo -> vm.updateClipAudioFades(cid, fi, fo) },
                            onDuplicateClip = { cid -> vm.duplicateClip(cid) },
                            onResetClipEdits = { cid -> vm.resetClipEdits(cid) },
                            onAutoBeatSnap = { vm.autoSnapToBgmBeats() },
                            onChangeSubtitleStyle = { st -> vm.setSubtitleStyle(st) },
                            onExportOtioProject = { includeChapters -> vm.exportOtioProject(includeChapters) },
                            onClearAgentChat = { vm.clearAgentChatHistory() },
                            onToggleInclude = { cid, inc -> vm.toggleClipIncluded(cid, inc) },
                            onMoveOrder = { cid, delta -> vm.moveClipOrder(cid, delta) },
                            onSplitClipAt = { cid, ms -> vm.splitClipAt(cid, ms) },
                            onUpdateClipSpeed = { cid, spd -> vm.updateClipSpeed(cid, spd) },
                            onUpdateClipTransition = { cid, tr -> vm.updateClipTransition(cid, tr) },
                            onUpdateClipVolume = { cid, vol -> vm.updateClipVolume(cid, vol) },
                            onAddMotionOverlay = { cid, mt, title -> vm.addManualMotionOverlay(cid, mt, title) },
                            onAddSfxEvent = { cid, sfx, offset -> vm.addManualSfxEvent(cid, sfx, offset) },
                            onCreateStylizedCard = { c, tMs, st -> vm.createCreativeFreezeFrameClip(c, tMs, st) },
                            onSwitchVersion = { v -> vm.switchTimelineVersion(v) },
                            onGenerateAudienceVersion = { p -> vm.generateAudienceVersion(p) },
                            onDeleteVersion = { vid -> vm.deleteTimelineVersion(vid) },
                            onRollbackVersionSwitch = { vm.rollbackLastVersionSwitch() },
                            onDeriveStanceVersions = { vm.deriveStanceVersions() },
                            onRegenerateAllStanceVersions = { vm.regenerateStanceVersions(null) },
                            onRegenerateStanceVersion = { role -> vm.regenerateStanceVersions(role) },
                            onOptimizeVersionWithCloud = { version -> vm.optimizeVersionBasisWithCloud(version) },
                            onRollbackVersionBasis = { version -> vm.rollbackVersionBasisToLocal(version) },
                            onOpenQuoteKeepShort = { vm.openQuoteKeepShort() },
                            onChangeSharingScope = { sc -> vm.setSharingScope(sc) },
                            onOpenRightsReceipt = { showRightsReceipt = true },
                            onOpenAiTransparency = { showAiTransparency = true },
                            onOpenCreationReceipt = openCreationReceipt,
                            onExportPrePublishCheck = { report -> vm.exportPrePublishCheck(report) },
                            onDismissPrePublishCheckMessage = { vm.dismissPrePublishCheckMessage() },
                            onResetPrePublishCheckOutputs = { vm.resetPrePublishCheckOutputs() },
                            onUpdateReleaseRequestText = { text -> vm.updateReleaseRequestText(text) },
                            onParseReleaseRequest = { text -> vm.parseReleaseRequest(text) },
                            onConfirmReleasePack = { vm.confirmReleasePack() },
                            onSetReleaseMakeZip = { enabled -> vm.setReleaseMakeZip(enabled) },
                            onSetReleaseUseCloudCopy = { enabled -> vm.setReleaseUseCloudCopy(enabled) },
                            onRetryReleaseStep = { kind -> vm.retryReleaseStep(kind) },
                            onSkipReleaseStep = { kind -> vm.skipReleaseStep(kind) },
                            onResetReleasePack = { vm.resetReleasePack() },
                            onDismissReleasePackMessage = { vm.dismissReleasePackMessage() },
                            onToggleFaceExempt = { cid, x, y -> vm.toggleClipFaceExempt(cid, x, y) },
                            onAddManualRedactionRegion = { cid, region -> vm.addManualRedactionRegion(cid, region) },
                            onRemoveManualRedactionRegion = { cid, regionId -> vm.removeManualRedactionRegion(cid, regionId) },
                            onUndoManualRedaction = { cid -> vm.undoManualRedaction(cid) },
                            onClearManualRedactionRegions = { cid -> vm.clearManualRedactionRegions(cid) },
                            onMergeManualRedactionRegions = { cid -> vm.mergeManualRedactionRegions(cid) },
                            onToggleSensitiveRedaction = { enabled ->
                                vm.saveConfig(vlmConfig.copy(sensitiveRedactionEnabled = enabled))
                                if (!enabled) vm.dismissSensitiveScanMessage()
                            },
                            onAutoAnalyzeSensitiveRegions = { vm.autoAnalyzeSensitiveRegionsIfNeeded() },
                            onAnalyzeSensitiveRegions = { vm.analyzeSensitiveRegions() },
                            onClearAutoSensitiveRegions = { vm.clearAutoSensitiveRegions() },
                            onDismissSensitiveScanMessage = { vm.dismissSensitiveScanMessage() },
                            onUpdateBilingualSubtitle = { cid, zh, en -> vm.updateClipBilingualSubtitle(cid, zh, en) },
                            onUpdateClipSubtitleCues = { cid, cues -> vm.updateSubtitleCuesForClip(cid, cues) },
                            onStartQuoteReshootFromReading = { line, goal -> vm.startQuoteReshootFromReading(line, goal) },
                            onOpenWordTranscript = { clip ->
                                transcriptTargetClip = clip
                                vm.loadWordTranscript(clip)
                            },
                            onDeleteMotionOverlay = { mid -> vm.deleteMotionOverlay(mid) },
                            onDeleteSfxEvent = { sid -> vm.deleteSfxEvent(sid) },
                            onUpdateTrim = { cid, s, e -> vm.updateClipTrim(cid, s, e) },
                            onDeleteClip = { cid -> vm.deleteClip(cid) },
                            onUpdateFactCheck = { fact -> vm.updateFactCheck(fact) },
                            onApplyAutoSuggestion = { cid -> vm.applyPendingAutoSuggestion(cid) },
                            onDismissAutoSuggestion = { cid -> vm.dismissPendingAutoSuggestion(cid) },
                            onAdjudicateFactCheck = { fact, verdict -> vm.adjudicateFactCheck(fact, verdict) },
                            onAdjudicateCrossFact = { key, resolution, adoptedValue ->
                                vm.adjudicateCrossFact(key, resolution, adoptedValue)
                            },
                            onResetCrossFactAdjudication = { key -> vm.resetCrossFactAdjudication(key) },
                            onToggleBlurPasserby = { enabled -> vm.setBlurPasserbyFaces(enabled) },
                            onToggleDisclosure = { enabled ->
                                vm.saveConfig(vlmConfig.copy(aiDisclosureEnabled = enabled))
                            },
                            onToggleVoiceEnhanceDsp = { enabled ->
                                vm.saveConfig(vlmConfig.copy(voiceEnhanceDspEnabled = enabled))
                            },
                            onExportMp4 = { burn -> vm.exportTimelineMp4(burnSubtitlesAndBadge = burn) },
                            onExportSubtitle = { fmt -> vm.exportSubtitleFile(fmt) },
                            onOpenPublishPack = { vm.openPublishPack() },
                            onGeneratePublishPack = { p -> vm.generatePublishPack(p) },
                            onSaveCoverBitmap = { bmp -> vm.saveCoverToGallery(bmp) },
                            onOpenShareReview = { vm.openShareReview() },
                            onSaveShareReviewBitmap = { bmp, prefix -> vm.saveShareReviewBitmap(bmp, prefix) },
                            onStartBatchExport = { ratios, burn -> vm.startBatchExport(ratios, burn) },
                            onSkipFailedBatchItem = { vm.skipFailedBatchItem() },
                            onRetryFailedBatchItem = { vm.retryFailedBatchItem() },
                            onRetryUnfinishedBatchItems = { vm.retryUnfinishedBatchItems() },
                            onDismissBatchExport = { vm.dismissBatchExport() },
                            onRetryGallerySave = { vm.retryGallerySave() },
                            onShareFile = { path, mime -> vm.createFileShareIntent(path, mime) },
                            onCreateMediaIntent = { path, share -> vm.createMediaIntent(path, share) },
                            onOpenLanRelay = { showLanRelay = true },
                            onOpenMulticam = { showMulticam = true },
                            onOpenGapReport = openGapReport,
                            onMatchQuote = {
                                vm.clearQuoteInsertStatus()
                                quoteSourceId = it
                            },
                            onShootGapSlot = shootGapSlot,
                            onCalibrateGapHint = calibrateGapHint,
                            onCorrectClipLabels = correctClip,
                            onCorrectClipProfile = { clipId, size, purposes, quality ->
                                vm.correctClipProfile(clipId, size, purposes, quality)
                            },
                            onOpenFeedbackPanel = openFeedbackPanel,
                            onGenerateChapters = { vm.generateChapters() },
                            onRefineChapterTitlesWithCloud = { vm.refineChapterTitlesWithCloud() },
                            onRenameChapter = { id, title -> vm.renameChapter(id, title) },
                            onMergeChapter = { id, withNext -> vm.mergeChapter(id, withNext) },
                            onSplitChapter = { id, atMs -> vm.splitChapter(id, atMs) },
                            onAdjustChapterBoundary = { id, s, e -> vm.adjustChapterBoundary(id, s, e) },
                            onClearChapters = { vm.clearChapters() },
                            onExportChapterTimestamps = { vm.exportChapterTimestamps() },
                            onDismissChapterMessage = { vm.dismissChapterMessage() },
                            onToggleSoundHighlight = { enabled ->
                                vm.saveConfig(vlmConfig.copy(soundHighlightEnabled = enabled))
                                if (!enabled) vm.dismissSoundHighlightMessage()
                            },
                            onAutoAnalyzeSoundHighlights = { vm.autoAnalyzeSoundHighlightsIfNeeded() },
                            onAnalyzeSoundHighlights = { vm.analyzeSoundHighlights() },
                            onAddManualSoundHighlight = { clipId, type, offset, duration, note ->
                                vm.addManualSoundHighlight(clipId, type, offset, duration, note)
                            },
                            onRemoveSoundHighlight = { clipId, eventId -> vm.removeSoundHighlight(clipId, eventId) },
                            onClearAutoSoundHighlights = { vm.clearAutoSoundHighlights() },
                            onExportSoundHighlightList = { vm.exportSoundHighlightList() },
                            onDismissSoundHighlightMessage = { vm.dismissSoundHighlightMessage() },
                            onStartStoryArcReshoot = { note -> vm.startStoryArcReshoot(note) },
                            onConsumeStoryArcLocate = { vm.consumeStoryArcLocate() },
                            onUpdateStyleDnaOverrides = { vm.updateStyleDnaOverrides(it) },
                            onClearStyleDna = { vm.clearStyleDna() },
                            onApplyStyleDnaToProject = { vm.applyStyleDnaToActiveProject() },
                            onRevertStyleDnaForProject = { vm.revertStyleDnaForActiveProject() },
                            onBuildTraveloguePlan = { theme, showLine, quote ->
                                vm.buildTraveloguePlan(theme, showLine, quote)
                            },
                            onGenerateTravelogue = { vm.generateAndInsertTravelogue(it) },
                            onRemoveTravelogue = { vm.removeTravelogueInterstitials() },
                            onDismissTravelogueMessage = { vm.dismissTravelogueMessage() },
                            onUpdateClipContributor = { cid, tag -> vm.updateClipContributorTag(cid, tag) },
                            onAssignAlternatingCompanionTags = { vm.assignAlternatingCompanionTags() },
                            onDerivePerspectives = { vm.derivePerspectiveVersions() },
                            onDismissPerspectiveMessage = { vm.dismissPerspectiveMessage() },
                            onPickBestTake = { cid, clipId -> vm.pickTakeInCluster(cid, clipId) },
                            onApplyBestTakeSlimming = { vm.applyBestTakeSlimming() },
                            onApplyStoryDocPlan = { plan -> vm.applyStoryDocPlan(plan) },
                            onGenerateAdaptiveBgm = { mood, dur -> vm.generateAdaptiveBgmForProject(mood, dur) },
                            onDismissStoryDocMessage = { vm.dismissStoryDocMessage() },
                            onRunJumpCut = { ms -> vm.runAutoJumpCut(ms) },
                            onSelectReframeMode = { mode -> vm.setReframeMode(mode) },
                            onRedoCut = { vm.redoLastDirectorCut() },
                            onJumpHistory = { idx -> vm.jumpToHistoryIndex(idx) },
                            onUpdateBranding = { cfg -> vm.updateBrandingConfig(cfg) },
                            onSelectAmbience = { t -> vm.selectAmbienceBed(t) },
                            onApplyRecipePreset = { p -> vm.applyRecipePreset(p) },
                            onSaveCurrentPreset = { vm.saveCurrentAsRecipePreset() },
                            onAnalyzeReferenceVideo = { uri, useCloud -> vm.analyzeReferenceVideo(uri, useCloud) },
                            onUpdateReferenceRecipe = { recipe -> vm.updateReferenceRecipe(recipe) },
                            onApplyReferenceStyle = { vm.applyReferenceStyleToProject() },
                            onSaveReferenceStylePreset = { name -> vm.saveReferenceStyleAsPreset(name) },
                            onDismissReferenceStyleMessage = { vm.dismissReferenceStyleMessage() },
                            onCoverSavedMessage = { msg -> vm.showStudioNotice(msg) },
                            onGoCamera = { vm.switchTab(CueTab.CAMERA) },
                            onRemovePictureReplacement = { associationId -> vm.removePictureReplacement(associationId) },
                            onReselectPictureReplacement = { associationId ->
                                val mainClipId = vm.reselectPictureReplacement(associationId)
                                if (mainClipId != null) {
                                    vm.clearQuoteInsertStatus()
                                    quoteSourceId = mainClipId
                                }
                            },
                            onDismissPictureReplacementMessage = { vm.dismissPictureReplacementMessage() },
                            onScanSupplementClip = { clipId -> vm.scanSupplementClipForReplacement(clipId) },
                            onRescanSupplementClip = { clipId -> vm.rescanSupplementClip(clipId) },
                            onCancelSupplementScan = { clipId -> vm.cancelSupplementScan(clipId) },
                            onOpenMeaningCheck = { vm.openMeaningCheck() },
                            onKeepMeaningCurrent = { finding -> vm.keepMeaningCurrent(finding) },
                            onAuthorizeMeaningRewrite = { finding -> vm.authorizeMeaningRewrite(finding) },
                            onAcknowledgeMeaningPicture = { finding -> vm.acknowledgeMeaningPicture(finding) },
                            onConfirmMeaningSource = { finding, text -> vm.confirmMeaningSource(finding, text) },
                            onApplyMeaningRestore = { finding -> vm.applyMeaningRestore(finding) },
                            onDismissMeaningMessage = { vm.dismissMeaningMessage() },
                            onGoProjects = { vm.switchTab(CueTab.PROJECTS) },
                            onGoAlbum = { vm.switchTab(CueTab.ALBUM) }
                        ),
                        session = editSession
                    )

                    CueTab.ALBUM -> SemanticAlbumScreen(
                        gridState = albumGridState,
                        activeProjectId = activeProjectId,
                        allClips = allClips,
                        allSubtitleCues = subtitleCues,
                        isImporting = isImporting,
                        isTablet = isTablet,
                        isWideTablet = isWideTablet,
                        voiceEnhanceDspEnabled = vlmConfig.voiceEnhanceDspEnabled,
                        onImportFromGallery = { uris -> vm.importVideosFromGallery(uris, navigateToEdit = false) },
                        onAttachVoiceNote = { cid, note -> vm.attachVoiceNoteToClip(cid, note) },
                        onImportClipToCurrentProject = { clip -> vm.importClipFromAlbum(clip) },
                        onCreateDiaryFromCluster = { cluster -> vm.createVideoDiaryFromCluster(cluster) },
                        onRebuildVisualIndex = { vm.rebuildVisualSemanticIndex() },
                        timeCapsules = timeCapsules,
                        onOpenTimeCapsule = openTimeCapsule,
                        factChecks = factChecks,
                        chapters = activeChapters.chapters,
                        timelineClips = activeClips,
                        projectTitle = activeProject?.title ?: "",
                        soundHighlightEnabled = vlmConfig.soundHighlightEnabled,
                        stableRecordLookup = { clip -> vm.stableRangeRecordFor(clip) },
                        onAnalyzeStableRange = { clip -> vm.analyzeStableRangeOnDemand(clip) },
                        onApplyStableRange = { clip, startMs, endMs, lockManual ->
                            vm.applyStableRangeToClip(clip.id, startMs, endMs, lockManual)
                        },
                        onSaveStableRangeLock = { clip, startMs, endMs ->
                            vm.saveStableRangeLock(clip.id, startMs, endMs)
                        }
                    )
                }
            }
        }

        val tabContent: @Composable (Modifier) -> Unit = { modifier ->
            if (currentTab == CueTab.EDIT || currentTab == CueTab.ALBUM) {
                Column(modifier) {
                    pageContent(Modifier.weight(1f).fillMaxWidth())
                    if (canResumeDemo) {
                        DemoQuickStartResumeAction(
                            guide = demoGuide,
                            onOpen = openDemoGuide,
                            modifier = Modifier.align(Alignment.CenterHorizontally)
                                .padding(horizontal = 12.dp, vertical = 4.dp)
                        )
                    }
                }
            } else {
                pageContent(modifier)
            }
        }

        // 任务卡 03：进入精剪默认收起全局导航（顶栏常显 返回项目 / 转相册 / 展开导航）；离开剪辑页自动恢复
        val hideGlobalNav = currentTab == CueTab.EDIT && editSession.focusNavCollapsed
        if (isTablet) {
            Row(modifier = Modifier.fillMaxSize()) {
                if (currentTab != CueTab.CAMERA && !EditStudioBackLogic.hideTabletRail(currentTab == CueTab.EDIT, hideGlobalNav)) {
                    StudioNavigationRail(
                        items = navItems,
                        selected = currentTab,
                        onSelect = { vm.switchTab(it) }
                    )
                }
                tabContent(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .then(if (currentTab != CueTab.CAMERA && hideGlobalNav) Modifier.navigationBarsPadding() else Modifier)
                )
            }
        } else {
            Column(modifier = Modifier.fillMaxSize()) {
                tabContent(
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .then(if (currentTab != CueTab.CAMERA && hideGlobalNav) Modifier.navigationBarsPadding() else Modifier)
                )
                if (currentTab != CueTab.CAMERA && !EditStudioBackLogic.hidePhoneBottomNav(currentTab == CueTab.EDIT, hideGlobalNav)) {
                    StudioBottomBar(
                        items = navItems,
                        selected = currentTab,
                        onSelect = { vm.switchTab(it) }
                    )
                }
            }
        }

        // 时间胶囊 · 回忆重温：全屏覆盖层（自动发现 → 预览/编辑 → 生成项目草稿 → 进入剪辑台或直接导出）
        if (showTimeCapsule) {
            TimeCapsuleDialog(
                allClips = allClips,
                capsules = timeCapsules,
                demoProjectIds = demoProjectIds,
                isInstallingCapsuleDemo = isInstallingCapsuleDemo,
                isCreatingDraft = isCreatingCapsuleDraft,
                message = feedbackMessage,
                onDismissMessage = { vm.dismissFeedbackMessage() },
                onInstallCapsuleDemo = { vm.installTimeCapsuleDemo() },
                onCreateCapsule = { edit, action ->
                    showTimeCapsule = false
                    vm.createTimeCapsuleDraftProject(edit, action)
                },
                onDismiss = { showTimeCapsule = false }
            )
        }

        // P05 收音质量提示：悬浮在非随拍页底部的非阻塞结果卡（不遮罩、不拦截其他操作；正常/过短不显示）。
        // 随拍页不挂浮层：避免遮挡取景器、录制键与底部参数台；分析在后台继续，结果保留到进入其他页签/剪辑台再显示。
        // 试听由卡片内轻量播放器播放原文件；保留 / 重拍 / 跳过 / 按空镜保留只改界面状态，不删片、不增益、不上传。
        if (currentTab != CueTab.CAMERA) {
            CaptureAudioQualityOverlay(
                state = captureAudioQualityCard,
                onKeep = { req -> vm.onCaptureAudioQualityAction(CaptureAudioQualityAction.KEEP, req.clipId) },
                onRetake = { req -> vm.onCaptureAudioQualityAction(CaptureAudioQualityAction.RETAKE, req.clipId) },
                onSkip = { req -> vm.onCaptureAudioQualityAction(CaptureAudioQualityAction.SKIP, req.clipId) },
                onMarkSilenceIntent = { req ->
                    vm.onCaptureAudioQualityAction(CaptureAudioQualityAction.MARK_SILENCE_INTENT, req.clipId)
                },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(horizontal = 12.dp)
                    .padding(bottom = if (isTablet) 16.dp else 76.dp)
                    .widthIn(max = 560.dp)
            )
        }

        // R18 首次自动打开引导弹窗；收起后的入口由页面布局提供。
        DemoQuickStartHost(
            vm = vm,
            onOpenGapReport = { showGapReport = true },
            onOpenQuotePicture = { clipId ->
                vm.clearQuoteInsertStatus()
                quoteSourceId = clipId
                vm.switchTab(CueTab.EDIT)
            }
        )
    }

    if (showSettings) {
        SettingsDialog(
            initialConfig = vlmConfig,
            onSave = { vm.saveConfig(it) },
            onDismiss = { showSettings = false },
            onOpenFeedbackPanel = openFeedbackPanel,
            onResetPrivacyConsents = { vm.resetFeedbackInviteFlags() },
            onOpenPrivacyDataManager = {
                showSettings = false
                showPrivacyDataManager = true
            },
            styleDnaProfile = styleDnaProfile,
            onUpdateStyleDnaOverrides = { vm.updateStyleDnaOverrides(it) },
            onClearStyleDna = { vm.clearStyleDna() }
        )
    }

    // 隐私与数据管理面板：本机数据类别 / 云端数据流摘要 / 局部与全部清除（数据来自真实存储扫描与遥测）
    if (showPrivacyDataManager) {
        val cloudSummary = remember(vlmConfig.hasValidKey, telemetryRecords, privacyDataRevision) {
            PrivacyDataFlowBuilder.build(
                hasApiKey = vlmConfig.hasValidKey,
                telemetry = telemetryRecords,
                apiKeyEncrypted = vm.isApiKeyEncrypted()
            )
        }
        PrivacyDataManagerDialog(
            cloudSummary = cloudSummary,
            isExporting = exportStatus is ExportStatus.Running,
            isWiping = isWipingData,
            message = privacyDataMessage,
            scanRevision = privacyDataRevision,
            sensitiveRedactionEnabled = vlmConfig.sensitiveRedactionEnabled,
            onToggleSensitiveRedaction = { enabled ->
                vm.saveConfig(vlmConfig.copy(sensitiveRedactionEnabled = enabled))
                if (!enabled) vm.dismissSensitiveScanMessage()
            },
            scanLocalData = { vm.scanLocalData() },
            onClear = { action ->
                when (action) {
                    LocalDataClearAction.FEEDBACK_CALIBRATION -> vm.clearFeedbackCalibration()
                    LocalDataClearAction.CONSENT_AUDIT -> vm.clearConsentAuditLog()
                    LocalDataClearAction.TELEMETRY -> vm.clearTelemetryRecords()
                    LocalDataClearAction.FEEDBACK_PANEL -> vm.clearFeedbackPanel()
                    LocalDataClearAction.TRIAL_BENCHMARK -> vm.clearTrialBenchmarkRecords()
                    LocalDataClearAction.STYLE_DNA -> vm.clearStyleDna()
                    LocalDataClearAction.API_KEY -> vm.clearApiKey()
                    LocalDataClearAction.EXPORT_RECEIPTS -> vm.clearExportReceipts()
                }
            },
            onWipeAll = { vm.wipeAllLocalData() },
            onDismissMessage = { vm.dismissPrivacyDataMessage() },
            onDismiss = { showPrivacyDataManager = false },
            storageHealthReport = storageHealthReport,
            recycledItems = recycledClips,
            isCleaningStorage = isCleaningStorage,
            onRescanHealth = { vm.refreshStorageHealthAndTrash() },
            onCleanOrphans = { vm.cleanOrphanFiles() },
            onRestoreClip = { item -> vm.restoreRecycledClip(item) },
            onDeleteRecycledPermanently = { item -> vm.deleteRecycledClipPermanently(item) },
            onEmptyTrash = { vm.emptyRecycleBin() }
        )
    }

    // 体验反馈与评测面板（仅存本机；只有同意后才会到达这里）
    if (showFeedbackPanel) {
        FeedbackPanelDialog(
            snapshot = feedbackPanel,
            message = feedbackPanelMessage,
            hasApiKey = vlmConfig.apiKey.isNotBlank(),
            liveDirectorCallCount = telemetryRecords.count { it.taskType == AnonymousContextBuilder.LIVE_DIRECTOR_TASK_TYPE },
            telemetryRecordCount = telemetryRecords.size,
            exportFiles = feedbackExportFiles,
            onSubmitFeedback = { vm.submitTrialFeedback(it) },
            onDeleteFeedback = { vm.deleteFeedback(it) },
            onSaveComparison = { vm.saveComparison(it) },
            onDeleteComparison = { vm.deleteComparison(it) },
            onExport = { vm.exportFeedbackPanel() },
            onClearAll = { vm.clearFeedbackPanel() },
            trialSnapshot = trialBenchmark,
            trialMessage = trialBenchmarkMessage,
            trialExportFiles = trialBenchmarkExportFiles,
            onSetTrialRecordingConsent = { vm.setTrialRecordingConsent(it) },
            onSetTrialMediaSharingConsent = { vm.setTrialMediaSharingConsent(it) },
            onAddTrialRecord = { vm.addTrialBenchmarkRecord(it) },
            onDeleteTrialRecord = { vm.deleteTrialBenchmarkRecord(it) },
            onClearTrialRecords = { vm.clearTrialBenchmarkRecords() },
            onExportTrial = { vm.exportTrialBenchmark() },
            onDismissTrialMessage = { vm.dismissTrialBenchmarkMessage() },
            onCreateShareIntent = { path, mime -> vm.createFileShareIntent(path, mime) },
            onDismissMessage = { vm.dismissFeedbackPanelMessage() },
            onDismiss = { showFeedbackPanel = false }
        )
    }

    // 设置页 / 导出卡片入口的同意门禁（复用现有同意机制；「暂不允许」只是本次不打开）
    if (showFeedbackConsentGate) {
        PrivacyAccessConsentDialog(
            type = PrivacyAccessType.FEEDBACK_PANEL,
            confirmText = "允许并打开面板",
            dismissText = "暂不允许",
            onAllow = {
                vm.consentFeedbackPanel()
                showFeedbackConsentGate = false
                showFeedbackPanel = true
            },
            onDeny = { showFeedbackConsentGate = false }
        )
    }

    // 导出完成后的非强制邀请：允许 → 打开面板；「不再提示」→ 静默；点外部 / 返回 → 稍后再说
    if (showFeedbackInvite) {
        PrivacyAccessConsentDialog(
            type = PrivacyAccessType.FEEDBACK_PANEL,
            confirmText = "参与并打开面板",
            dismissText = "不再提示",
            onAllow = {
                vm.consentFeedbackPanel()
                showFeedbackInvite = false
                showFeedbackPanel = true
            },
            onDeny = {
                vm.muteFeedbackInvite()
                showFeedbackInvite = false
            },
            onDismiss = {
                vm.softDismissFeedbackInvite()
                showFeedbackInvite = false
            }
        )
    }

    if (showTelemetry) {
        TelemetryDashboardDialog(
            records = telemetryRecords,
            projects = projects,
            allClips = allClips,
            exportedCsvPath = telemetryCsvPath,
            onExportCsv = { vm.exportTelemetryCsv() },
            onClearRecords = { vm.clearTelemetryRecords() },
            onCreateShareIntent = { path, mime -> vm.createFileShareIntent(path, mime) },
            onDismiss = { showTelemetry = false },
            benchmarkReport = benchmarkReport,
            isRunningBenchmark = isRunningBenchmark,
            benchmarkProgressText = benchmarkProgressText,
            benchmarkMdPath = benchmarkMdPath,
            onRunBenchmark = { vm.runDeviceBenchmark() },
            onExportBenchmarkMd = { vm.exportBenchmarkMarkdown() }
        )
    }

    // 多机位自动对齐（端侧音频对齐 · 启发式）：接力弹窗 / 项目页顶栏「机位」/ 剪辑台顶栏「机位」进入
    val openMulticamFromRelay: () -> Unit = {
        showLanRelay = false
        showMulticam = true
    }
    val multicamRelaySummary = if (multicamState.isAligned) {
        "当前启用片段 ${multicamState.clipCount} 段（${multicamState.clipBreakdown}）；已端侧对齐 ${multicamState.state.autoAlignedCount} 个机位：${multicamState.state.summaryLine()}"
    } else {
        "当前启用片段 ${multicamState.clipCount} 段（${multicamState.clipBreakdown}）；尚未做端侧音频对齐"
    }

    if (showLanRelay) {
        LanRelayDialog(
            state = lanRelayState,
            defaultAsReceiver = isTabletModeObserved,
            clipCount = activeClips.size,
            onStartReceiver = { vm.startLanReceiver() },
            onStartDiscovery = { vm.startLanDiscovery() },
            onStopRelay = { vm.stopLanRelay() },
            onPushClipsToHost = { host, port -> vm.pushActiveProjectToPeer(host, port) },
            onDismiss = { showLanRelay = false },
            multicamAligned = multicamState.state.autoAlignedCount > 0 || multicamState.state.manualAdjustedCount > 0,
            multicamSummary = multicamRelaySummary,
            onOpenMulticam = openMulticamFromRelay
        )
    }

    if (showMulticam) {
        MulticamAlignDialog(
            ui = multicamState,
            isAligning = isAligningMulticam,
            progress = multicamProgress,
            message = multicamMessage,
            onAlign = { vm.alignMulticam() },
            onAdjustOffset = { clipId, deltaMs -> vm.adjustMulticamOffset(clipId, deltaMs) },
            onSetOffset = { clipId, offsetMs -> vm.setMulticamOffset(clipId, offsetMs) },
            onResetOffset = { clipId -> vm.resetMulticamOffset(clipId) },
            onSetAnchor = { clipId -> vm.setMulticamAnchor(clipId) },
            onSetPreference = { clipId, preference -> vm.setMulticamPreference(clipId, preference) },
            onPinSegment = { startMs, endMs, clipId -> vm.setMulticamPin(startMs, endMs, clipId) },
            onClearPin = { startMs, endMs -> vm.clearMulticamPin(startMs, endMs) },
            onClearAllPins = { vm.clearAllMulticamPins() },
            onApplySyncCut = { vm.applyMulticamSyncCut() },
            onUndoMulticamSync = { vm.undoMulticamSyncCut() },
            onDismissMessage = { vm.dismissMulticamMessage() },
            onDismiss = { showMulticam = false },
            onOpenRelay = {
                showMulticam = false
                showLanRelay = true
            }
        )
    }

    // S03 · 保留原话做短版弹窗（版本面板唯一入口；复用选句 / 时间窗 / 版本 / 试听组件）
    val keepShortProject = activeProject
    if (keepShortProject != null && quoteKeepShortState.isOpen && quoteKeepShortState.projectId == keepShortProject.id) {
        QuoteKeepShortDialog(
            project = keepShortProject,
            clips = activeClips,
            subtitles = subtitleCues,
            state = quoteKeepShortState,
            sensitiveRedactionEnabled = vlmConfig.sensitiveRedactionEnabled,
            actions = QuoteKeepShortDialogActions(
                onSelectQuote = { key -> vm.selectKeepShortQuote(key) },
                onSetTarget = { target -> vm.setKeepShortTarget(target) },
                onManualRangeChange = { start, end -> vm.setKeepShortManualRange(start, end) },
                onManualRangeConfirmed = { confirmed -> vm.setKeepShortManualRangeConfirmed(confirmed) },
                onListenConfirmed = { confirmed -> vm.setKeepShortListenConfirmed(confirmed) },
                onGenerate = { vm.generateKeepShortDrafts() },
                onPreview = { kind -> vm.previewKeepShortDraft(kind) },
                onStopPreview = { vm.stopKeepShortPreview() },
                onSave = { kind -> vm.saveKeepShortDraft(kind) },
                onRestoreBeforeSave = { vm.restoreKeepShortBeforeSave() },
                onDismissMessage = { vm.dismissKeepShortMessage() },
                onClose = { vm.closeQuoteKeepShort() }
            )
        )
    }

    quoteSource?.let { source ->
        QuotePictureDialog(
            project = activeProject,
            source = source,
            clips = activeClips,
            subtitles = subtitleCues,
            facts = factChecks,
            chapters = activeChapters.chapters,
            applyStatus = quoteInsertStatus,
            onApply = { draft -> vm.applyQuoteInsertDraft(draft) },
            onKeepQuote = {
                quoteSourceId = null
                vm.noteQuoteKept()
            },
            onReshoot = { payload ->
                quoteSourceId = null
                vm.clearQuoteInsertStatus()
                vm.startQuoteReshootFromQuote(payload.context, payload.subject)
            },
            onClearStatus = { vm.clearQuoteInsertStatus() },
            onDismiss = {
                quoteSourceId = null
                vm.clearQuoteInsertStatus()
            },
            stableRecordLookup = { clip -> vm.stableRangeRecordFor(clip) },
            // 任务卡 07：试放页「只换画面，保留原声」——草稿校验 / 保存（不改时间线）、已有换画面列表与移除 / 返回原画面。
            existingPictureAssociations = activePictureReplacements,
            validatePictureReplacement = { draft -> vm.validatePictureReplacementDraft(draft) },
            onSavePictureReplacement = { draft -> vm.savePictureReplacementDraft(draft) },
            onRemovePictureReplacement = { associationId -> vm.removePictureReplacement(associationId) },
            pictureReplacementMessage = pictureReplacementMessage,
            onDismissPictureReplacementMessage = { vm.dismissPictureReplacementMessage() }
        )
    }

    reshootReview?.let { task ->
        GuidedReshootDialog(
            task = task,
            clips = activeClips,
            isSaving = isPlacingReshoot,
            onApply = { replace, rangeStartMs, rangeEndMs ->
                vm.applyReshoot(replace, rangeStartMs, rangeEndMs)
            },
            onRetry = vm::retryReshoot,
            onClose = vm::closeReshoot,
            onSelectInsertSlot = vm::selectReshootInsertSlot,
            subtitles = subtitleCues,
            stableRecordLookup = { clip -> vm.stableRangeRecordFor(clip) },
            redactionVerified = quoteReturnForActive?.redactionVerified ?: true,
            // R12：原句试听页的独立「只换画面 · 保留原声」选项（独立回调，不复用 P03 的 replace 布尔值）。
            existingPictureAssociations = activePictureReplacements,
            sensitiveRedactionEnabled = vlmConfig.sensitiveRedactionEnabled,
            aspectRatio = ExportAspectRatio.fromNameSafe(activeProject?.aspectRatio),
            onApplyPictureReplacement = { sourceStartMs, sourceEndMs ->
                vm.applyQuoteReshootPictureReplacement(sourceStartMs, sourceEndMs)
            }
        )
    }

    // P03：补拍返回不能可靠恢复（错工程 / 锁定 / 脱敏未核实 / 字幕重新生成 / 原区间失效）时的提示：
    // 不改时间线、不按相似文字绑定，只提供只读定位原句与保留新拍素材。
    quoteReturnNotice?.let { decision ->
        QuoteReshootReturnDialog(
            decision = decision,
            onLocate = vm::locateQuoteReturnTarget,
            onDismiss = vm::dismissQuoteReturnDecision
        )
    }

    // 任务卡 06 · 收工前检查 / 补救方案弹窗：由「去剪辑」主动触发，或从首页 / 剪辑台的拍摄清单主动打开。
    // 关闭（留在当前页）与直接剪辑始终可达；弹窗只读当前项目状态，不联网、不采集定位。
    val activeRemedyPlan = remedyPlan
    if (showRemedyDialog && activeRemedyPlan != null) {
        // 弹窗可见期间缺口若被确认 / 复算变化，同步记为已读指纹，避免关闭后再点「去剪辑」重复弹窗。
        LaunchedEffect(activeRemedyPlan.projectId, activeRemedyPlan.fingerprint) {
            vm.markRemedyPromptSeen(activeRemedyPlan)
        }
        LeaveRemedyDialog(
            plan = activeRemedyPlan,
            feedbackMessage = remedyFeedback,
            pendingReusePrompt = pendingReusePrompt,
            onDismiss = {
                showRemedyDialog = false
                vm.dismissRemedyFeedback()
                vm.dismissPendingReuse()
            },
            onGoEdit = {
                showRemedyDialog = false
                vm.dismissRemedyFeedback()
                vm.dismissPendingReuse()
                vm.switchTab(CueTab.EDIT)
            },
            onStartShoot = { slotId ->
                showRemedyDialog = false
                vm.dismissRemedyFeedback()
                vm.dismissPendingReuse()
                vm.startRemedyShoot(slotId)
            },
            onUseExisting = { slotId, clipId -> vm.confirmRemedyUseExisting(slotId, clipId) },
            onDefer = { slotId, action -> vm.deferRemedyGap(slotId, action) },
            onResetDisposition = { slotId -> vm.resetRemedyDisposition(slotId) },
            onSaveOralNote = { slotId, text -> vm.saveRemedyOralNote(slotId, text) },
            onDropAssertion = { slotId, text, factIds -> vm.dropRemedyAssertion(slotId, text, factIds) },
            onSetLeftScene = { left -> vm.setRemedyLeftScene(left) },
            onConfirmPendingReuse = {
                vm.dismissRemedyFeedback()
                vm.confirmPendingReuse()
            },
            onDismissPendingReuse = {
                vm.dismissPendingReuse()
                vm.dismissRemedyFeedback()
            },
            // 任务卡 09：收工检查入口 → 用已拍素材试看 + 还剩 30 秒该拍什么（复用同一份 remedyPlan，不另算）。
            onOpenAnimaticPreview = {
                showRemedyDialog = false
                vm.dismissRemedyFeedback()
                vm.dismissPendingReuse()
                vm.openAnimaticPreview()
                showAnimaticPreview = true
            }
        )
    }

    // 任务卡 09 · 试看序列弹窗（入口：分镜预演 / 收工检查；补拍确认后自动返回同一位置）。
    if (showAnimaticPreview && animaticPreview != null) {
        val activePreview = animaticPreview!!
        AnimaticPreviewDialog(
            preview = activePreview,
            feedbackMessage = animaticFeedback ?: remedyFeedback,
            pendingReusePrompt = pendingReusePrompt,
            isGeneratingDraft = isGeneratingAnimaticDraft,
            onDismiss = {
                showAnimaticPreview = false
                vm.closeAnimaticPreview()
            },
            onGoEdit = {
                showAnimaticPreview = false
                vm.closeAnimaticPreview()
                vm.switchTab(CueTab.EDIT)
            },
            onSetMode = { mode -> vm.setAnimaticMode(mode) },
            onSetBudget = { seconds -> vm.setAnimaticBudget(seconds) },
            onTogglePin = { slotId -> vm.toggleAnimaticPin(slotId) },
            onSelectItem = { slotId -> vm.selectAnimaticItem(slotId) },
            onSkipItem = { slotId -> vm.skipAnimaticItem(slotId) },
            onRestoreItem = { slotId -> vm.restoreAnimaticItem(slotId) },
            onMoveItem = { slotId, delta -> vm.moveAnimaticItem(slotId, delta) },
            onPickSwap = { slotId, clipId -> vm.previewAnimaticSwap(slotId, clipId) },
            onCancelSwap = { slotId -> vm.cancelAnimaticSwap(slotId) },
            onConfirmSwap = { slotId, clipId -> vm.confirmAnimaticSwap(slotId, clipId) },
            onStartShoot = { slotId ->
                val item = activePreview.items.firstOrNull { it.slotId == slotId }
                if (item?.canShoot == true) {
                    showAnimaticPreview = false
                    vm.startAnimaticShoot(slotId)
                }
            },
            onGenerateDraft = { vm.generateAnimaticDraft() },
            onConfirmPendingReuse = {
                vm.dismissAnimaticFeedback()
                vm.confirmPendingReuse()
            },
            onDismissPendingReuse = {
                vm.dismissPendingReuse()
                vm.dismissAnimaticFeedback()
            }
        )
    }

    if (showGapReport && postShootGapReport != null) {
        PostShootGapReportDialog(
            report = postShootGapReport!!,
            feedbackMessage = feedbackMessage,
            onShootSlot = shootGapSlot,
            onCalibrateHint = calibrateGapHint,
            onDismiss = { showGapReport = false },
            directorNotes = storyArcReport,
            onLocateStoryArcClip = locateClipFromStoryArc,
            onStartStoryArcReshoot = reshootFromStoryArc,
            clips = activeClips,
            onConfirmClip = { slotId, clipId, acceptMismatch ->
                vm.confirmClipTarget(slotId, clipId, acceptMismatch = acceptMismatch)
            },
            onChangeClipTarget = { clipId, newSlotId -> vm.changeClipTarget(clipId, newSlotId) },
            onRemoveClip = { slotId, clipId -> vm.removeClipAssociation(clipId, slotId) },
            onCalibrateClip = { clip -> calibratingClip = clip },
            pendingReuseMessage = pendingReusePrompt?.message,
            onConfirmReuse = { vm.confirmPendingReuse() },
            onDismissReuse = { vm.dismissPendingReuse() },
            // 任务卡 06：首页与剪辑台的「查看清单 / 拍摄清单」保留主动查看入口，由此进入收工补救方案。
            onOpenRemedy = {
                showGapReport = false
                vm.dismissRemedyFeedback()
                vm.dismissPendingReuse()
                showRemedyDialog = true
            }
        )
    }

    calibratingClip?.let { clip ->
        ClipLabelCalibrationDialog(
            clip = clip,
            profile = shotGoalPlan.clipProfiles[clip.id],
            onSave = { size, purposes, quality ->
                vm.correctClipProfile(clip.id, size, purposes, quality)
                calibratingClip = null
            },
            onDismiss = { calibratingClip = null }
        )
    }

    if (showStoryboard && activeProject != null) {
        AnimaticStoryboardDialog(
            projectTitle = activeProject!!.title,
            slots = activeSlots,
            clips = activeClips,
            onShootSlot = { slot ->
                showStoryboard = false
                vm.openSlotToShoot(slot)
            },
            onDismiss = { showStoryboard = false },
            slotStates = shotGoalPlan.slots,
            // 任务卡 09：分镜预演入口 → 用已拍素材试看 + 还剩 30 秒该拍什么。
            onOpenAnimaticPreview = {
                showStoryboard = false
                vm.dismissPendingReuse()
                vm.openAnimaticPreview()
                showAnimaticPreview = true
            }
        )
    }

    if (showRightsReceipt && activeProject != null) {
        val receipt = remember(
            activeProject,
            activeClips,
            factChecks,
            motionOverlays,
            sfxEvents,
            subtitleCues,
            vlmConfig.aiDisclosureEnabled
        ) {
            RightsReceiptBuilder.buildReceipt(
                project = activeProject!!,
                clips = activeClips,
                facts = factChecks,
                motions = motionOverlays,
                sfx = sfxEvents,
                cues = subtitleCues,
                aiDisclosureEnabled = vlmConfig.aiDisclosureEnabled
            )
        }
        RightsReceiptDialog(
            receipt = receipt,
            onDismiss = { showRightsReceipt = false }
        )
    }

    // AI 决策说明 / 透明度面板：报告由项目、片段、事实核对、动效、音效、字幕与遥测的真实字段即时生成
    if (showAiTransparency && activeProject != null) {
        val report = remember(
            activeProject,
            activeClips,
            factChecks,
            motionOverlays,
            sfxEvents,
            subtitleCues,
            telemetryRecords,
            vlmConfig
        ) {
            AiTransparencyBuilder.build(
                project = activeProject!!,
                clips = activeClips,
                facts = factChecks,
                motions = motionOverlays,
                sfx = sfxEvents,
                cues = subtitleCues,
                telemetry = telemetryRecords,
                hasValidKey = vlmConfig.hasValidKey,
                cloudModel = vlmConfig.model,
                aiDisclosureEnabled = vlmConfig.aiDisclosureEnabled
            )
        }
        AiTransparencyDialog(
            report = report,
            exportedFiles = aiTransparencyExportFiles,
            message = aiTransparencyMessage,
            onExportFiles = { vm.exportAiTransparency(report) },
            onCreateShareIntent = { path, mime -> vm.createFileShareIntent(path, mime) },
            onDismissMessage = { vm.dismissAiTransparencyMessage() },
            onDismiss = { showAiTransparency = false }
        )
    }

    // 可验证创作回执 / 成片数据护照：根据真实项目字段 + 本机文件 SHA-256 即时生成；导出成功后自动关联同一 MP4 回执编号
    if (showCreationReceipt && activeProject != null) {
        val project = activeProject!!
        val targetOutputPath = remember(exportStatus, project.lastExportPath) {
            val candidates = listOfNotNull((exportStatus as? ExportStatus.Success)?.outputPath, project.lastExportPath)
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .distinct()
            candidates.maxByOrNull { path -> runCatching { File(path).lastModified() }.getOrDefault(0L) }
                ?: candidates.firstOrNull()
        }
        val linkedExport = remember(targetOutputPath, project.id) {
            targetOutputPath?.let { ExportReceiptStore.find(context, it) }
        }
        // R17：创作过程与成果展示（只读输入；与签名回执分开构建，不改变回执请求 / 签名 / 格式）
        val journeyExtras = remember(
            project.id,
            project.updatedAt,
            activeClips,
            factChecks,
            subtitleCues,
            pictureReplacementMessage,
            meaningCheckReport,
            exportStatus,
            targetOutputPath
        ) { vm.readCreatorJourneyExtras(project) }
        val journeyInput = remember(
            project,
            activeClips,
            factChecks,
            subtitleCues,
            telemetryRecords,
            activeSlots,
            postShootGapReport,
            activeTimelineVersions,
            activeResolvedPictureReplacements,
            meaningCheckReport,
            historySummaries,
            undoCount,
            redoCount,
            canUndo,
            canRedo,
            canRollbackVersionSwitch,
            journeyExtras,
            targetOutputPath,
            linkedExport,
            creationReceiptOpenedAtMs
        ) {
            CreatorJourneyInputs.build(
                context = context,
                project = project,
                clips = activeClips,
                cues = subtitleCues,
                facts = factChecks,
                telemetry = telemetryRecords,
                slots = activeSlots,
                gapReport = postShootGapReport,
                versions = activeTimelineVersions,
                pictureReplacements = activeResolvedPictureReplacements,
                meaningReport = meaningCheckReport,
                historySummaries = historySummaries,
                undoCount = undoCount,
                redoCount = redoCount,
                canUndo = canUndo,
                canRedo = canRedo,
                canRollbackVersionSwitch = canRollbackVersionSwitch,
                extras = journeyExtras,
                exportedOutputPath = targetOutputPath,
                linkedExport = linkedExport,
                decisionReport = null,
                nowMs = creationReceiptOpenedAtMs.coerceAtLeast(1L)
            )
        }
        val receiptRequest = remember(
            project,
            activeClips,
            factChecks,
            motionOverlays,
            sfxEvents,
            subtitleCues,
            telemetryRecords,
            vlmConfig,
            activeChapters,
            receiptToolVersion,
            creationReceiptOpenedAtMs,
            targetOutputPath,
            linkedExport
        ) {
            CreationReceiptRequest(
                project = project,
                clips = activeClips,
                facts = factChecks,
                motions = motionOverlays,
                sfx = sfxEvents,
                cues = subtitleCues,
                telemetry = telemetryRecords,
                hasValidKey = vlmConfig.hasValidKey,
                cloudModel = vlmConfig.model,
                aiDisclosureEnabled = vlmConfig.aiDisclosureEnabled,
                chapters = activeChapters.chapters,
                chapterEngineLabel = activeChapters.engineLabel,
                chapterIsCloudRefined = activeChapters.isCloudRefined,
                tool = receiptToolVersion,
                generatedAtMs = creationReceiptOpenedAtMs.coerceAtLeast(1L),
                exportedVideoPath = targetOutputPath,
                linkedExport = linkedExport,
                voiceEnhanceDspEnabled = vlmConfig.voiceEnhanceDspEnabled
            )
        }
        CreationReceiptDialog(
            request = receiptRequest,
            exportedFiles = creationReceiptExportFiles,
            message = creationReceiptMessage,
            onExportFiles = { receipt -> vm.exportCreationReceipt(receipt) },
            onShareFile = { path, mime -> vm.createFileShareIntent(path, mime) },
            onSaveSticker = { bitmap, prefix -> vm.saveCreationReceiptSticker(bitmap, prefix) },
            onDismissMessage = { vm.dismissCreationReceiptMessage() },
            onDismiss = { showCreationReceipt = false },
            journeyInput = journeyInput,
            onJourneyLocate = { locator ->
                val clipId = locator.clipId
                if (activeClips.none { it.id == clipId }) {
                    false
                } else {
                    // 复用既有「导演笔记定位」通道：选中片段 + 请求剪辑台按成片全局毫秒定位 + 切到剪辑台
                    showCreationReceipt = false
                    vm.requestStoryArcLocate(clipId, locator.globalStartMs ?: 0L)
                    true
                }
            }
        )
    }

    transcriptTargetClip?.let { clip ->
        WordTranscriptDialog(
            clip = clip,
            transcript = activeTranscript,
            isLoading = isTranscribing,
            onApplyEdits = { c, tokens ->
                vm.applyWordTranscriptEdit(c, tokens)
                transcriptTargetClip = null
            },
            onDismiss = {
                vm.dismissWordTranscript()
                transcriptTargetClip = null
            }
        )
    }
}
