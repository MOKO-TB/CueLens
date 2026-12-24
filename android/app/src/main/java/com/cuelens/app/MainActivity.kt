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
import androidx.compose.runtime.setValue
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
import com.cuelens.app.model.ExportStatus
import com.cuelens.app.privacy.PrivacyDataFlowBuilder
import com.cuelens.app.model.QualityLabel
import com.cuelens.app.model.ShotType
import com.cuelens.app.receipt.CreationReceiptRequest
import com.cuelens.app.receipt.ReceiptToolVersion
import com.cuelens.app.transparency.AiTransparencyBuilder
import com.cuelens.app.ui.CueTab
import com.cuelens.app.ui.MainViewModel
import com.cuelens.app.ui.components.AnimaticStoryboardDialog
import com.cuelens.app.ui.components.PrivacyAccessConsentDialog
import com.cuelens.app.ui.components.PrivacyAccessType
import com.cuelens.app.ui.components.PrivacyConsentStore
import com.cuelens.app.ui.components.StudioBottomBar
import com.cuelens.app.ui.components.StudioNavItem
import com.cuelens.app.ui.components.StudioNavigationRail
import com.cuelens.app.ui.screens.CameraCueScreen
import com.cuelens.app.ui.screens.AiTransparencyDialog
import com.cuelens.app.ui.screens.CreationReceiptDialog
import com.cuelens.app.ui.screens.EditStudioActions
import com.cuelens.app.ui.screens.EditStudioScreen
import com.cuelens.app.ui.screens.EditStudioUiState
import com.cuelens.app.ui.screens.FeedbackPanelDialog
import com.cuelens.app.ui.screens.LanRelayDialog
import com.cuelens.app.ui.screens.MulticamAlignDialog
import com.cuelens.app.ui.screens.ProjectsScreen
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
    val projects by vm.projects.collectAsState()
    val activeProjectId by vm.activeProjectId.collectAsState()
    val activeProject by vm.activeProject.collectAsState()
    val activeSlots by vm.activeSlots.collectAsState()
    val activeClips by vm.activeClips.collectAsState()
    val allClips by vm.allClips.collectAsState()
    val factChecks by vm.activeFactChecks.collectAsState()
    val motionOverlays by vm.activeMotionOverlays.collectAsState()
    val sfxEvents by vm.activeSfxEvents.collectAsState()
    val subtitleCues by vm.activeSubtitleCues.collectAsState()
    val agentToolSteps by vm.agentToolSteps.collectAsState()
    val agentChatMessages by vm.agentChatMessages.collectAsState()
    val otioExportPath by vm.otioExportPath.collectAsState()
    val gapRadar by vm.gapRadarState.collectAsState()
    val liveMetrics by vm.liveMetrics.collectAsState()
    val lastCapturedClipId by vm.lastCapturedClipId.collectAsState()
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
    val postShootGapReport by vm.postShootGapReport.collectAsState()
    val isInstallingDemo by vm.isInstallingDemo.collectAsState()
    val isInstallingCapsuleDemo by vm.isInstallingCapsuleDemo.collectAsState()
    val isCreatingCapsuleDraft by vm.isCreatingCapsuleDraft.collectAsState()
    val feedbackMessage by vm.feedbackMessage.collectAsState()
    val feedbackPanel by vm.feedbackPanel.collectAsState()
    val feedbackExportFiles by vm.feedbackExportFiles.collectAsState()
    val feedbackPanelMessage by vm.feedbackPanelMessage.collectAsState()
    val aiTransparencyExportFiles by vm.aiTransparencyExportFiles.collectAsState()
    val aiTransparencyMessage by vm.aiTransparencyMessage.collectAsState()
    val creationReceiptExportFiles by vm.creationReceiptExportFiles.collectAsState()
    val creationReceiptMessage by vm.creationReceiptMessage.collectAsState()
    val canUndoRedaction by vm.canUndoRedaction.collectAsState()
    val activeChapters by vm.activeChapters.collectAsState()
    val storyArcReport by vm.storyArcReport.collectAsState()
    val storyArcLocate by vm.storyArcLocate.collectAsState()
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
        val isTablet = maxWidth >= 600.dp
        val isWideTablet = maxWidth >= 840.dp
        isTabletModeObserved = isTablet
        val tabContent: @Composable (Modifier) -> Unit = { slotModifier ->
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
                        onSelectProject = { pid, tab -> vm.selectProject(pid, tab) },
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
                        onClipSaved = { path, dur, note, bm -> vm.saveRecordedClip(path, dur, note, bookmarksJson = bm) },
                        onAttachVoiceNote = { cid, note -> vm.attachVoiceNoteToClip(cid, note) },
                        onImportFromGallery = { uris -> vm.importVideosFromGallery(uris, navigateToEdit = false) },
                        onToggleEarphoneHints = { enabled ->
                            vm.saveConfig(vlmConfig.copy(earphoneHintsEnabled = enabled))
                        },
                        onToggleLiveDirector = { enabled ->
                            vm.saveConfig(vlmConfig.copy(aiLiveDirectorEnabled = enabled))
                        },
                        onAnalyzeLiveFrame = { b64 -> vm.analyzeLiveCameraFrame(b64) },
                        onGoProjects = { vm.switchTab(CueTab.PROJECTS) },
                        onGoEdit = { vm.switchTab(CueTab.EDIT) },
                        onOpenStoryboard = { showStoryboard = true },
                        initialProMode = initialProCameraMode,
                        proModeLaunchNonce = proCameraLaunchNonce,
                        voiceCommandEnabled = vlmConfig.voiceCommandEnabled,
                        onToggleVoiceCommand = { enabled ->
                            vm.saveConfig(vlmConfig.copy(voiceCommandEnabled = enabled))
                        },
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
                            recipePresets = recipePresets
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
                            onChangeSharingScope = { sc -> vm.setSharingScope(sc) },
                            onOpenRightsReceipt = { showRightsReceipt = true },
                            onOpenAiTransparency = { showAiTransparency = true },
                            onOpenCreationReceipt = openCreationReceipt,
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
                            onOpenWordTranscript = { clip ->
                                transcriptTargetClip = clip
                                vm.loadWordTranscript(clip)
                            },
                            onDeleteMotionOverlay = { mid -> vm.deleteMotionOverlay(mid) },
                            onDeleteSfxEvent = { sid -> vm.deleteSfxEvent(sid) },
                            onUpdateTrim = { cid, s, e -> vm.updateClipTrim(cid, s, e) },
                            onDeleteClip = { cid -> vm.deleteClip(cid) },
                            onUpdateFactCheck = { fact -> vm.updateFactCheck(fact) },
                            onAdjudicateFactCheck = { fact, verdict -> vm.adjudicateFactCheck(fact, verdict) },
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
                            onShareFile = { path, mime -> vm.createFileShareIntent(path, mime) },
                            onCreateMediaIntent = { path, share -> vm.createMediaIntent(path, share) },
                            onOpenLanRelay = { showLanRelay = true },
                            onOpenMulticam = { showMulticam = true },
                            onOpenGapReport = openGapReport,
                            onShootGapSlot = shootGapSlot,
                            onCalibrateGapHint = calibrateGapHint,
                            onCorrectClipLabels = correctClip,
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
                            onCoverSavedMessage = { msg -> vm.showStudioNotice(msg) },
                            onGoCamera = { vm.switchTab(CueTab.CAMERA) }
                        )
                    )

                    CueTab.ALBUM -> SemanticAlbumScreen(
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
                        onOpenTimeCapsule = openTimeCapsule
                    )
                }
            }
        }

        if (isTablet) {
            Row(modifier = Modifier.fillMaxSize()) {
                if (currentTab != CueTab.CAMERA) {
                    StudioNavigationRail(
                        items = navItems,
                        selected = currentTab,
                        onSelect = { vm.switchTab(it) }
                    )
                }
                tabContent(Modifier.weight(1f).fillMaxHeight())
            }
        } else {
            Column(modifier = Modifier.fillMaxSize()) {
                tabContent(Modifier.weight(1f).fillMaxWidth())
                if (currentTab != CueTab.CAMERA) {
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
                    LocalDataClearAction.STYLE_DNA -> vm.clearStyleDna()
                    LocalDataClearAction.API_KEY -> vm.clearApiKey()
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
            onDismiss = { showTelemetry = false }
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

    if (showGapReport && postShootGapReport != null) {
        PostShootGapReportDialog(
            report = postShootGapReport!!,
            feedbackMessage = feedbackMessage,
            onShootSlot = shootGapSlot,
            onCalibrateHint = calibrateGapHint,
            onDismiss = { showGapReport = false },
            directorNotes = storyArcReport,
            onLocateStoryArcClip = locateClipFromStoryArc,
            onStartStoryArcReshoot = reshootFromStoryArc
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
            onDismiss = { showStoryboard = false }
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
            onDismiss = { showCreationReceipt = false }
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
