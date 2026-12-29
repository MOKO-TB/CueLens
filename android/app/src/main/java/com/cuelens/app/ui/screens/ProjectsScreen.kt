package com.cuelens.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenu
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AddPhotoAlternate
import androidx.compose.material.icons.outlined.Assessment
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.AutoStories
import androidx.compose.material.icons.outlined.CastConnected
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.FactCheck
import androidx.compose.material.icons.outlined.LocalCafe
import androidx.compose.material.icons.outlined.MovieCreation
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.PrivacyTip
import androidx.compose.material.icons.outlined.School
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import android.net.Uri
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import com.cuelens.app.model.ExportStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.ProjectEntity
import com.cuelens.app.data.ShotSlotEntity
import com.cuelens.app.model.PostShootGapReport
import com.cuelens.app.model.SceneTemplate
import com.cuelens.app.model.TimeCapsuleDraft
import com.cuelens.app.model.VlmConfig
import com.cuelens.app.ui.CueTab
import com.cuelens.app.ui.components.CueTextAction
import com.cuelens.app.ui.components.CueEmptyState
import com.cuelens.app.ui.components.CueLineIcons
import com.cuelens.app.ui.components.CuePrimaryButton
import com.cuelens.app.ui.components.CueSecondaryButton
import com.cuelens.app.ui.components.CueSectionHeader
import com.cuelens.app.ui.components.CueStatusBanner
import com.cuelens.app.ui.components.CueTag
import com.cuelens.app.ui.components.CueTextField
import com.cuelens.app.ui.components.CueTonalButton
import com.cuelens.app.ui.components.GapReportSummaryCard
import com.cuelens.app.shotlist.SharedShotListPlan
import com.cuelens.app.ui.components.ShootingStatsCard
import com.cuelens.app.ui.components.ShotListShareDialog
import com.cuelens.app.ui.components.ShotListShareEntryCard
import com.cuelens.app.ui.components.StorageHealthEntryCard
import com.cuelens.app.ui.components.StudioCard
import com.cuelens.app.stats.ShootingStatsEngine
import com.cuelens.app.stats.ShootingStatsReport
import com.cuelens.app.ui.components.StudioPill
import com.cuelens.app.ui.components.TimeCapsuleEntryCard
import com.cuelens.app.ui.theme.CueColors
import com.cuelens.app.ui.theme.CueDimens
import com.cuelens.app.ui.theme.CueStatus
import com.cuelens.app.ui.theme.CueTypography
import com.cuelens.app.util.VideoThumbnailBox
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProjectsScreen(
    projects: List<ProjectEntity>,
    allClips: List<ClipEntity>,
    activeProjectId: Long?,
    activeSlots: List<ShotSlotEntity>,
    vlmConfig: VlmConfig,
    isTablet: Boolean = false,
    onCreateProject: (title: String, template: SceneTemplate, intent: String) -> Unit,
    onSelectProject: (Long, CueTab) -> Unit,
    onDeleteProject: (Long) -> Unit,
    onOpenRelay: () -> Unit = {},
    onOpenTelemetry: () -> Unit = {},
    onOpenSettings: () -> Unit,
    onOpenStoryboard: () -> Unit = {},
    onGenerateCreativeScript: () -> Unit = {},
    onInstallDemo: () -> Unit = {},
    isInstallingDemo: Boolean = false,
    gapReport: PostShootGapReport? = null,
    onOpenGapReport: () -> Unit = {},
    onOpenAiTransparency: () -> Unit = {},
    onShootGapSlot: (Long) -> Unit = {},
    onCalibrateGapHint: (com.cuelens.app.model.ShotType, Boolean) -> Unit = { _, _ -> },
    feedbackMessage: String? = null,
    onDismissFeedback: () -> Unit = {},
    /** 时间胶囊 · 回忆重温：端侧自动聚合的回忆胶囊（用于入口卡数量与本地提醒文案）。 */
    timeCapsules: List<TimeCapsuleDraft> = emptyList(),
    onOpenTimeCapsule: () -> Unit = {},
    bundleMessage: String? = null,
    onExportProjectBundle: () -> Unit = {},
    onImportProjectBundle: (Uri) -> Unit = {},
    onDismissBundleMessage: () -> Unit = {},
    shootingStats: ShootingStatsReport = ShootingStatsEngine.compute(emptyList(), emptyList()),
    reclaimableBytes: Long = 0L,
    orphanCount: Int = 0,
    trashCount: Int = 0,
    onOpenStorageManager: () -> Unit = {},
    onImportSharedShotList: (SharedShotListPlan) -> Unit = {},
    lastWorkspace: CueTab? = null,
    hasUndoHistory: Boolean = false,
    exportStatus: ExportStatus = ExportStatus.Idle,
    blockedReplacements: Int = 0,
    pendingTake: Boolean = false,
    isImporting: Boolean = false,
    onImportVideos: (projectId: Long, uris: List<Uri>) -> Unit,
    demoEntry: (@Composable () -> Unit)? = null
) {
    var showProjectTools by rememberSaveable { mutableStateOf(false) }
    var showShotListShareDialog by remember { mutableStateOf(false) }
    val importBundleLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) onImportProjectBundle(uri)
    }
    var pendingTemplate by rememberSaveable { mutableStateOf<SceneTemplate?>(null) }
    var titleDraft by rememberSaveable { mutableStateOf("") }
    var intentDraft by rememberSaveable { mutableStateOf("") }

    val heroProject = projects.firstOrNull { it.id == activeProjectId } ?: projects.firstOrNull()
    val clipsByProject = remember(allClips) { allClips.groupBy { it.projectId } }

    val openTemplateSheet: (SceneTemplate) -> Unit = { tpl ->
        pendingTemplate = tpl
        titleDraft = "${tpl.displayName} · ${todayShort()}"
        intentDraft = tpl.defaultIntent
    }

    val active = heroProject?.takeIf { it.id == activeProjectId }
    val report = gapReport?.takeIf { it.projectId == active?.id }
    val clips = clipsByProject[heroProject?.id].orEmpty()
    val paths = remember(clips) { clips.map { it.filePath } }
    val missing by key(active?.id) {
        produceState(0, paths) {
            value = 0
            value = withContext(Dispatchers.IO) { unavailableFiles(paths) }
        }
    }
    val hint = active?.let { projectHint(it.id, report, exportStatus, blockedReplacements, missing, pendingTake) }
    var searchOpen by rememberSaveable { mutableStateOf(false) }
    var search by rememberSaveable { mutableStateOf("") }
    var focusSearchOnOpen by remember { mutableStateOf(false) }
    val searchFocusRequester = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    var deleteId by remember { mutableStateOf<Long?>(null) }
    var importTarget by rememberSaveable { mutableStateOf<Long?>(null) }
    var importMessage by remember { mutableStateOf<String?>(null) }
    val busy = exportStatus is ExportStatus.Running || isImporting
    val importVideos = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        val target = importTarget
        importTarget = null
        if (uris.isNotEmpty()) {
            when {
                target == null || target != active?.id ->
                    importMessage = "当前项目已变更，请重新选择导入素材。"
                busy -> importMessage = "项目正在导入或导出，请稍后重试。"
                else -> onImportVideos(target, uris)
            }
        }
    }
    // selectProject 会丢弃当前撤销历史，同时使正在导出的回调失效。
    var switchTarget by remember(active?.id) { mutableStateOf<Long?>(null) }
    val filtered = remember(projects, search) { projects.filter { projectMatches(it, search) } }
    val projectImport = active?.let { project ->
        {
            importMessage = null
            importTarget = project.id
            try {
                importVideos.launch(arrayOf("video/*"))
            } catch (_: android.content.ActivityNotFoundException) {
                importTarget = null
                importMessage = "系统文件选择器不可用。"
            }
        }
    }
    val importNotice: @Composable () -> Unit = {
        importMessage?.let { message ->
            CueStatusBanner(message = message, status = CueStatus.INFO,
                actionLabel = "知道了", onAction = { importMessage = null })
        }
    }
    val archive: LazyListScope.() -> Unit = {
        item(key = "archive_search") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                CueSectionHeader(title = "全部档案 (${projects.size})") {
                    if (projects.isNotEmpty() || searchOpen) {
                        IconButton(onClick = {
                            if (searchOpen) {
                                focusManager.clearFocus()
                                search = ""
                                focusSearchOnOpen = false
                            } else {
                                focusSearchOnOpen = true
                            }
                            searchOpen = !searchOpen
                        }) {
                            Icon(if (searchOpen) Icons.Outlined.Close else Icons.Outlined.Search,
                                if (searchOpen) "关闭搜索" else "搜索项目", tint = CueColors.InkSecondary)
                        }
                    }
                }
                if (searchOpen) {
                    CueTextField(search, { search = it }, Modifier.fillMaxWidth().focusRequester(searchFocusRequester),
                        label = "按项目名或主题搜索", singleLine = true)
                    LaunchedEffect(focusSearchOnOpen) {
                        if (focusSearchOnOpen) {
                            searchFocusRequester.requestFocus()
                            focusSearchOnOpen = false
                        }
                    }
                }
            }
        }
        if (projects.isEmpty()) item { EmptyProjectsNoticeCard() }
        else if (filtered.isEmpty()) item {
            CueEmptyState(
                title = "未找到匹配项目",
                icon = Icons.Outlined.Search,
                action = {
                    CueTextAction("清除搜索", onClick = {
                        search = ""
                        focusManager.clearFocus()
                    })
                }
            )
        }
        items(filtered, key = { it.id }) { project ->
            val pClips = clipsByProject[project.id].orEmpty()
            ProjectArchiveCard(
                project = project,
                clipsCount = pClips.size,
                coverPath = pClips.lastOrNull { it.thumbnailPath.isNotBlank() }?.thumbnailPath.orEmpty(),
                isCurrent = project.id == activeProjectId,
                onSelect = {
                    when (projectAction(active?.id, project.id, busy, hasUndoHistory)) {
                        HomeProjectAction.RESUME -> onSelectProject(project.id, primaryTab(lastWorkspace, pClips.size, hint))
                        HomeProjectAction.OPEN -> onSelectProject(project.id, primaryTab(null, pClips.size, null))
                        HomeProjectAction.CONFIRM_SWITCH, HomeProjectAction.BUSY -> switchTarget = project.id
                    }
                },
                onDelete = { deleteId = project.id }
            )
        }
    }

    if (isTablet) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(CueColors.BgCanvas)
                .statusBarsPadding()
                .padding(horizontal = CueDimens.pagePaddingTablet, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            ProjectsTopBar(
                vlmConfig = vlmConfig,
                onOpenRelay = onOpenRelay,
                onOpenTelemetry = onOpenTelemetry,
                onOpenSettings = onOpenSettings,
                onOpenPrivacy = onOpenStorageManager
            )
            feedbackMessage?.let { message ->
                ProjectFeedbackCard(message = message, onDismiss = onDismissFeedback)
            }
            importNotice()
            demoEntry?.invoke()

            Row(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(22.dp)
            ) {
                // 左栏：当前 Hero 项目 + 2x2 主题模板网格
                Column(
                    modifier = Modifier
                        .weight(1.05f)
                        .fillMaxHeight()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    heroProject?.let { hp ->
                        val hpClips = clipsByProject[hp.id].orEmpty()
                        HeroProjectCard(
                            project = hp,
                            clipsCount = hpClips.size,
                            latestThumb = hpClips.lastOrNull { it.thumbnailPath.isNotBlank() }?.thumbnailPath.orEmpty(),
                            isCurrentActive = hp.id == activeProjectId,
                            activeSlots = activeSlots,
                            onSelectProject = onSelectProject,
                            onImportMedia = projectImport,
                            importEnabled = !busy && importTarget == null,
                            isImporting = isImporting,
                            onOpenStoryboard = onOpenStoryboard,
                            onGenerateCreativeScript = onGenerateCreativeScript,
                            isDemo = hp.isDemoData,
                            hint = hint,
                            gapReport = if (hp.id == activeProjectId) gapReport else null,
                            onOpenGapReport = onOpenGapReport,
                            onOpenAiTransparency = onOpenAiTransparency,
                            onShootGapSlot = onShootGapSlot,
                            onCalibrateGapHint = onCalibrateGapHint
                        )
                    }
                    TimeCapsuleEntryCard(
                        capsules = timeCapsules,
                        onClick = onOpenTimeCapsule
                    )
                    DemoEntryCard(onInstallDemo = onInstallDemo, isInstalling = isInstallingDemo)
                    ProjectBundleEntryCard(
                        hasActiveProject = heroProject != null,
                        message = bundleMessage,
                        onExport = onExportProjectBundle,
                        onImport = { importBundleLauncher.launch(arrayOf("application/zip", "application/octet-stream", "*/*")) },
                        onDismissMessage = onDismissBundleMessage
                    )
                    ShootingStatsCard(report = shootingStats)
                    StorageHealthEntryCard(
                        reclaimableBytes = reclaimableBytes,
                        orphanCount = orphanCount,
                        trashCount = trashCount,
                        onOpen = onOpenStorageManager
                    )
                    ShotListShareEntryCard(
                        hasActiveProject = heroProject != null,
                        slotCount = activeSlots.size,
                        onOpen = { showShotListShareDialog = true }
                    )

                    CueSectionHeader(title = "选择主题 · 立即开拍")

                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        SceneTemplate.entries.chunked(2).forEach { rowItems ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                rowItems.forEach { tpl ->
                                    SceneTemplateCard(
                                        tpl = tpl,
                                        modifier = Modifier.weight(1f),
                                        onClick = { openTemplateSheet(tpl) }
                                    )
                                }
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                }

                // 右栏：全部随拍档案列表
                LazyColumn(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .imePadding(),
                    contentPadding = PaddingValues(bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    archive()
                }
            }
        }
    } else {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .background(CueColors.BgCanvas)
                .statusBarsPadding()
                .imePadding()
                .padding(horizontal = CueDimens.pagePaddingPhone),
            contentPadding = PaddingValues(top = 12.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            item {
                ProjectsTopBar(
                    vlmConfig = vlmConfig,
                    onOpenRelay = onOpenRelay,
                    onOpenTelemetry = onOpenTelemetry,
                    onOpenSettings = onOpenSettings,
                    onOpenPrivacy = onOpenStorageManager,
                    compact = true
                )
            }
            feedbackMessage?.let { message ->
                item { ProjectFeedbackCard(message = message, onDismiss = onDismissFeedback) }
            }
            if (importMessage != null) item { importNotice() }
            demoEntry?.let { entry -> item { entry() } }

            heroProject?.let { hp ->
                val hpClips = clipsByProject[hp.id].orEmpty()
                item {
                    HeroProjectCard(
                        project = hp,
                        clipsCount = hpClips.size,
                        latestThumb = hpClips.lastOrNull { it.thumbnailPath.isNotBlank() }?.thumbnailPath.orEmpty(),
                        isCurrentActive = hp.id == activeProjectId,
                        activeSlots = activeSlots,
                        onSelectProject = onSelectProject,
                        onImportMedia = projectImport,
                        importEnabled = !busy && importTarget == null,
                        isImporting = isImporting,
                        onOpenStoryboard = onOpenStoryboard,
                        onGenerateCreativeScript = onGenerateCreativeScript,
                        isDemo = hp.isDemoData,
                        hint = hint,
                        gapReport = if (hp.id == activeProjectId) gapReport else null,
                        onOpenGapReport = onOpenGapReport,
                        onOpenAiTransparency = onOpenAiTransparency,
                        onShootGapSlot = onShootGapSlot,
                        onCalibrateGapHint = onCalibrateGapHint,
                        compact = true
                    )
                }
            }

            item {
                Column {
                    CueSectionHeader(title = "选择主题 · 立即开拍")
                    Spacer(modifier = Modifier.height(10.dp))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        items(SceneTemplate.entries, key = { it.name }) { tpl ->
                            SceneTemplateCard(
                                tpl = tpl,
                                modifier = Modifier.width(182.dp),
                                onClick = { openTemplateSheet(tpl) }
                            )
                        }
                    }
                }
            }

            item {
                CueSecondaryButton(
                    text = if (showProjectTools) "收起项目工具" else "项目工具",
                    onClick = { showProjectTools = !showProjectTools },
                    modifier = Modifier.fillMaxWidth()
                )
            }
            if (showProjectTools || !bundleMessage.isNullOrBlank()) {
                item {
                    TimeCapsuleEntryCard(
                        capsules = timeCapsules,
                        onClick = onOpenTimeCapsule
                    )
                }

                item { DemoEntryCard(onInstallDemo = onInstallDemo, isInstalling = isInstallingDemo) }

                item {
                    ProjectBundleEntryCard(
                        hasActiveProject = heroProject != null,
                        message = bundleMessage,
                        onExport = onExportProjectBundle,
                        onImport = { importBundleLauncher.launch(arrayOf("application/zip", "application/octet-stream", "*/*")) },
                        onDismissMessage = onDismissBundleMessage
                    )
                }

                item { ShootingStatsCard(report = shootingStats) }
                item {
                    StorageHealthEntryCard(
                        reclaimableBytes = reclaimableBytes,
                        orphanCount = orphanCount,
                        trashCount = trashCount,
                        onOpen = onOpenStorageManager
                    )
                }
                item {
                    ShotListShareEntryCard(
                        hasActiveProject = heroProject != null,
                        slotCount = activeSlots.size,
                        onOpen = { showShotListShareDialog = true }
                    )
                }

            }

            archive()
        }
    }

    projects.firstOrNull { it.id == switchTarget }?.let { target ->
        AlertDialog(
            onDismissRequest = { switchTarget = null },
            title = { Text(if (busy) "当前项目正在处理素材" else "切换到「${target.title}」？") },
            text = { Text(if (busy) "请等导入或导出完成后再切换项目。"
                else "切换后会清空当前项目的撤销记录。确认继续吗？") },
            confirmButton = {
                CueTextAction(if (busy) "知道了" else "切换项目", onClick = {
                    switchTarget = null
                    if (!busy) onSelectProject(target.id, primaryTab(null, clipsByProject[target.id].orEmpty().size, null))
                })
            },
            dismissButton = {
                if (!busy) CueTextAction("取消", onClick = { switchTarget = null })
            }
        )
    }
    projects.firstOrNull { it.id == deleteId }?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteId = null },
            title = { Text("删除项目？") },
            text = { Text("确定删除「${target.title}」？该操作无法撤销。") },
            confirmButton = { CueSecondaryButton("确认删除", {
                deleteId = null
                onDeleteProject(target.id)
            }, destructive = true) },
            dismissButton = { CueTextAction("取消", onClick = { deleteId = null }) }
        )
    }

    pendingTemplate?.let { tpl ->
        NewProjectSheet(
            template = tpl,
            titleDraft = titleDraft,
            onTitleChange = { titleDraft = it },
            intentDraft = intentDraft,
            onIntentChange = { intentDraft = it },
            onCreate = {
                onCreateProject(titleDraft, tpl, intentDraft)
                pendingTemplate = null
            },
            onDismiss = { pendingTemplate = null }
        )
    }

    if (showShotListShareDialog) {
        ShotListShareDialog(
            activeProject = heroProject,
            activeSlots = activeSlots,
            onImportPlan = onImportSharedShotList,
            onDismiss = { showShotListShareDialog = false }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NewProjectSheet(
    template: SceneTemplate,
    titleDraft: String,
    onTitleChange: (String) -> Unit,
    intentDraft: String,
    onIntentChange: (String) -> Unit,
    onCreate: () -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = CueColors.CardSurface,
        contentColor = CueColors.InkPrimary
    ) {
        Box(
            modifier = Modifier.fillMaxWidth(),
            contentAlignment = Alignment.Center
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = 560.dp)
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "新建 · ${template.displayName}",
                    fontSize = CueTypography.dialogTitleSize,
                    lineHeight = CueTypography.dialogTitleLine,
                    fontWeight = CueTypography.titleWeight,
                    color = CueColors.InkPrimary
                )
                CueTextField(
                    value = titleDraft,
                    onValueChange = onTitleChange,
                    label = "项目名称",
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                CueTextField(
                    value = intentDraft,
                    onValueChange = onIntentChange,
                    label = "这次想表达什么个人故事或重点？",
                    minLines = 2,
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 18.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    CueSecondaryButton(
                        text = "取消",
                        onClick = onDismiss,
                        modifier = Modifier.weight(1f)
                    )
                    CuePrimaryButton(
                        text = "生成镜头清单并开拍",
                        onClick = onCreate,
                        modifier = Modifier.weight(2f)
                    )
                }
            }
        }
    }
}

/** 顶栏：品牌 + 三个 36dp 视觉高度 / 48dp 触控热区的入口胶囊。 */
@Composable
private fun ProjectsTopBar(
    vlmConfig: VlmConfig,
    onOpenRelay: () -> Unit,
    onOpenTelemetry: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenPrivacy: () -> Unit,
    compact: Boolean = false
) {
    var showMenu by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "CueLens",
                fontSize = CueTypography.displayTitleSize,
                lineHeight = CueTypography.displayTitleLine,
                fontWeight = CueTypography.titleWeight,
                color = CueColors.InkPrimary,
                letterSpacing = (-0.5).sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = "随拍场记 · 现场导演与轻量剪辑",
                fontSize = CueTypography.captionSize,
                lineHeight = CueTypography.captionLine,
                color = CueColors.InkSecondary,
                maxLines = if (compact) 1 else 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (compact) {
            Box {
                IconButton(onClick = { showMenu = true }) {
                    Icon(Icons.Outlined.MoreVert, contentDescription = "项目更多操作", tint = CueColors.InkPrimary)
                }
                DropdownMenu(expanded = showMenu, onDismissRequest = { showMenu = false }) {
                    DropdownMenuItem(
                        text = { Text("拍剪接力") },
                        onClick = {
                            showMenu = false
                            onOpenRelay()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("端云与测试数据") },
                        onClick = {
                            showMenu = false
                            onOpenTelemetry()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("隐私与数据管理") },
                        leadingIcon = { Icon(Icons.Outlined.PrivacyTip, contentDescription = null) },
                        onClick = {
                            showMenu = false
                            onOpenPrivacy()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text(if (vlmConfig.hasValidKey) "设置 · 云端已连" else "设置 · 离线引擎") },
                        onClick = {
                            showMenu = false
                            onOpenSettings()
                        }
                    )
                }
            }
        } else Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TopBarPill(onClick = onOpenRelay, icon = Icons.Outlined.CastConnected, label = "接力", tint = CueColors.AccentBlue)
            TopBarPill(onClick = onOpenTelemetry, icon = Icons.Outlined.Assessment, label = "数据", tint = CueColors.InkPrimary)
            IconButton(onClick = onOpenPrivacy) {
                Icon(Icons.Outlined.PrivacyTip, contentDescription = "隐私与数据管理", tint = CueColors.InkPrimary)
            }
            StudioPill(
                onClick = onOpenSettings,
                containerColor = CueColors.CardSurface,
                borderColor = CueColors.BorderHairline,
                horizontalPadding = 11.dp,
                verticalPadding = 0.dp,
                cornerRadius = CueDimens.radiusMd,
                minHeight = CueDimens.pillHeight,
                minTouchTarget = true
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(
                                if (vlmConfig.hasValidKey) CueColors.AccentEmerald else CueColors.InkMuted
                            )
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (vlmConfig.hasValidKey) "云端已连" else "离线引擎",
                        fontSize = CueTypography.captionSize,
                        lineHeight = CueTypography.captionLine,
                        fontWeight = FontWeight.Medium,
                        color = CueColors.InkPrimary
                    )
                    Spacer(modifier = Modifier.width(5.dp))
                    Icon(
                        imageVector = Icons.Outlined.Settings,
                        contentDescription = "设置",
                        tint = CueColors.InkSecondary,
                        modifier = Modifier.size(CueDimens.iconSizeSm)
                    )
                }
            }
        }
    }
}

@Composable
private fun TopBarPill(
    onClick: () -> Unit,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    tint: Color
) {
    StudioPill(
        onClick = onClick,
        containerColor = CueColors.CardSurface,
        borderColor = CueColors.BorderHairline,
        horizontalPadding = 12.dp,
        verticalPadding = 0.dp,
        cornerRadius = CueDimens.radiusMd,
        minHeight = CueDimens.pillHeight,
        minTouchTarget = true
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = tint,
                modifier = Modifier.size(CueDimens.iconSizeSm)
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = label,
                fontSize = CueTypography.captionSize,
                lineHeight = CueTypography.captionLine,
                fontWeight = FontWeight.Medium,
                color = CueColors.InkPrimary
            )
        }
    }
}

@Composable
private fun HeroProjectCard(
    project: ProjectEntity,
    clipsCount: Int,
    latestThumb: String,
    isCurrentActive: Boolean,
    activeSlots: List<ShotSlotEntity>,
    onSelectProject: (Long, CueTab) -> Unit,
    onOpenStoryboard: () -> Unit = {},
    onGenerateCreativeScript: () -> Unit = {},
    isDemo: Boolean = false,
    gapReport: PostShootGapReport? = null,
    onOpenGapReport: () -> Unit = {},
    onOpenAiTransparency: () -> Unit = {},
    onShootGapSlot: (Long) -> Unit = {},
    onCalibrateGapHint: (com.cuelens.app.model.ShotType, Boolean) -> Unit = { _, _ -> },
    compact: Boolean = false,
    hint: HomeHint? = null,
    onImportMedia: (() -> Unit)? = null,
    importEnabled: Boolean = false,
    isImporting: Boolean = false
) {
    val completedSlots = gapReport?.coveredSlots ?: 0
    val totalSlots = if (isCurrentActive) activeSlots.size else 5
    var showDetails by rememberSaveable(project.id) { mutableStateOf(false) }
    val progress = if (totalSlots > 0) completedSlots.toFloat() / totalSlots else 0f

    StudioCard(
        cornerRadius = CueDimens.radiusXxl,
        contentPadding = 14.dp
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(if (compact) 2.4f else 16f / 9f)
                .clip(RoundedCornerShape(CueDimens.radiusLg))
        ) {
            VideoThumbnailBox(
                thumbnailPath = latestThumb,
                modifier = Modifier.fillMaxSize(),
                cornerRadius = CueDimens.radiusLg
            )
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(10.dp)
                    .clip(RoundedCornerShape(50))
                    .background(CueColors.HudSurface)
                    .padding(horizontal = 10.dp, vertical = 4.dp)
            ) {
                Text(
                    text = "$clipsCount 段素材",
                    fontSize = CueTypography.noteSize,
                    lineHeight = CueTypography.noteLine,
                    fontWeight = CueTypography.emphasisWeight,
                    color = CueColors.InkPrimary
                )
            }
        }

        Spacer(modifier = Modifier.height(14.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = project.title,
                fontSize = CueTypography.heroTitleSize,
                lineHeight = CueTypography.heroTitleLine,
                fontWeight = CueTypography.titleWeight,
                color = CueColors.InkPrimary,
                modifier = Modifier.weight(1f, fill = false)
            )
            if (isDemo) {
                Spacer(modifier = Modifier.width(8.dp))
                CueTag(text = "演示数据 · 非真实拍摄", status = CueStatus.DEMO)
            }
        }
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = project.userIntent,
            fontSize = CueTypography.captionSize,
            lineHeight = CueTypography.captionLine,
            color = CueColors.InkSecondary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )

        if (isCurrentActive && totalSlots > 0) {
            Spacer(modifier = Modifier.height(12.dp))
            LinearProgressIndicator(
                progress = { progress },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .clip(RoundedCornerShape(2.dp)),
                color = CueColors.InkPrimary,
                trackColor = CueColors.SurfaceMuted
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                // 任务卡 02：首页与相机 / 清单 / 收工检查同一份统一结果，三态分开显示。
                text = "镜头进度 $completedSlots/$totalSlots（目标已确认 ${gapReport?.confirmedSlots ?: 0} · 已入剪 ${gapReport?.inEditSlots ?: 0}）· ${project.lastPlanEngine}",
                fontSize = CueTypography.noteSize,
                lineHeight = CueTypography.noteLine,
                color = CueColors.InkSecondary
            )
        }

        Spacer(modifier = Modifier.height(14.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            CuePrimaryButton(
                text = "继续拍摄",
                onClick = { onSelectProject(project.id, CueTab.CAMERA) },
                modifier = Modifier.weight(1f),
                icon = Icons.Outlined.Videocam
            )
            CueSecondaryButton(
                text = "进入剪辑",
                onClick = { onSelectProject(project.id, CueTab.EDIT) },
                modifier = Modifier.weight(1f),
                icon = Icons.Outlined.Movie
            )
        }
        if (isCurrentActive && onImportMedia != null) {
            Spacer(modifier = Modifier.height(8.dp))
            CueSecondaryButton(
                text = if (isImporting) "正在导入素材…" else "导入素材",
                onClick = onImportMedia,
                modifier = Modifier.fillMaxWidth(),
                enabled = importEnabled,
                icon = Icons.Outlined.AddPhotoAlternate
            )
        }
        if (hint != null && hint.destination != HomeDestination.CHECKLIST) {
            val tab = if (hint.destination == HomeDestination.ALBUM) CueTab.ALBUM else CueTab.EDIT
            CueTextAction(hint.message, onClick = { onSelectProject(project.id, tab) })
        }
        if (compact && isCurrentActive) {
            CueTextAction(if (showDetails) "收起创作工具" else "创作工具", onClick = { showDetails = !showDetails })
        }
        if (isCurrentActive && (!compact || showDetails)) {
            Spacer(modifier = Modifier.height(10.dp))
            // AI 决策说明入口：透明度面板（片段依据 / 引擎标签 / AI 改编 / 数据流）
            CueTonalButton(
                text = "AI 决策说明：片段依据 / 引擎 / 数据流",
                onClick = onOpenAiTransparency,
                modifier = Modifier.fillMaxWidth(),
                status = CueStatus.INFO,
                icon = Icons.Outlined.FactCheck
            )
        }
        if (compact && isCurrentActive && gapReport != null) {
            when {
                gapReport.missingItems.isNotEmpty() ->
                    CueTextAction("还差 ${gapReport.missingItems.size} 镜 · 查看清单", onClick = onOpenGapReport)
                gapReport.candidateSlots > 0 ->
                    CueTextAction("有 ${gapReport.candidateSlots} 个旧素材候选待确认 · 查看清单", onClick = onOpenGapReport)
                else ->
                    CueTextAction("无必需缺口 · 可选补拍 / 查看清单", onClick = onOpenGapReport)
            }
        }
        if (!compact && isCurrentActive && gapReport != null) {
            Spacer(modifier = Modifier.height(10.dp))
            val firstGap = gapReport.missingItems.firstOrNull()
            GapReportSummaryCard(
                report = gapReport,
                title = "拍后素材缺口报告",
                openLabel = "查看清单",
                shootLabel = when {
                    firstGap != null -> "去补拍「${firstGap.title}」"
                    gapReport.candidateSlots > 0 -> "查看待确认候选"
                    else -> gapReport.optionalRetakeTitle?.let { "可选补拍「$it」" }
                },
                usefulLabel = "这条有用",
                uselessLabel = "没用",
                onOpenReport = onOpenGapReport,
                onShootFirstGap = {
                    val targetId = gapReport.missingItems.firstOrNull()?.slotId
                        ?: if (gapReport.candidateSlots > 0) null else gapReport.optionalRetakeSlotId
                    if (targetId != null) {
                        onShootGapSlot(targetId)
                    } else {
                        onOpenGapReport()
                    }
                },
                onCalibrateHint = onCalibrateGapHint
            )
        }
        if ((!compact || showDetails) && isCurrentActive && activeSlots.isNotEmpty()) {
            Spacer(modifier = Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CueTonalButton(
                    text = "分镜预演 (${activeSlots.size} 镜)",
                    onClick = onOpenStoryboard,
                    modifier = Modifier.weight(1f),
                    icon = CueLineIcons.Storyboard,
                    status = CueStatus.INFO
                )
                CueTonalButton(
                    text = "AI 创意脚本",
                    onClick = onGenerateCreativeScript,
                    modifier = Modifier.weight(1f),
                    icon = CueLineIcons.AiTune,
                    status = CueStatus.SUCCESS
                )
            }
        }
    }
}

@Composable
private fun ProjectFeedbackCard(message: String, onDismiss: () -> Unit) {
    CueStatusBanner(
        message = message,
        status = CueStatus.SUCCESS,
        actionLabel = "知道了",
        onAction = onDismiss
    )
}

/** 「一键体验 · 演示数据」入口：信息态浅蓝底卡片，整卡可点击（≥48dp），右侧为状态胶囊。 */
@Composable
private fun ProjectBundleEntryCard(
    hasActiveProject: Boolean,
    message: String?,
    onExport: () -> Unit,
    onImport: () -> Unit,
    onDismissMessage: () -> Unit
) {
    StudioCard(
        cornerRadius = 16.dp,
        containerColor = CueColors.CardSurface,
        borderColor = CueColors.BorderHairline,
        contentPadding = 12.dp
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "便携工程包 (.cuelens.zip)",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    color = CueColors.InkPrimary
                )
                CueTag(
                    text = "SHA-256 校验",
                    status = CueStatus.NEUTRAL,
                    showDot = false
                )
            }
            Text(
                text = "完整打包 8 张本地工程表与相对媒体资源，跨设备安全导入且防目录穿越。",
                fontSize = 11.sp,
                color = CueColors.InkSecondary
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CueTonalButton(
                    text = "导出当前工程",
                    onClick = onExport,
                    enabled = hasActiveProject,
                    modifier = Modifier.weight(1f)
                )
                CueSecondaryButton(
                    text = "导入工程包",
                    onClick = onImport,
                    modifier = Modifier.weight(1f)
                )
            }
            if (!message.isNullOrBlank()) {
                CueStatusBanner(
                    message = message,
                    status = if (message.contains("失败")) CueStatus.ERROR else CueStatus.INFO,
                    actionLabel = "知道了",
                    onAction = onDismissMessage
                )
            }
        }
    }
}

@Composable
private fun DemoEntryCard(onInstallDemo: () -> Unit, isInstalling: Boolean) {
    StudioCard(
        modifier = Modifier.fillMaxWidth(),
        cornerRadius = CueDimens.radiusXl,
        containerColor = CueColors.AccentBlueSoft,
        borderColor = CueColors.AccentBlue.copy(alpha = 0.3f),
        contentPadding = CueDimens.spaceLg,
        onClick = onInstallDemo
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.heightIn(min = CueDimens.touchTarget)
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(CueColors.AccentBlue.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Outlined.AutoStories,
                    contentDescription = null,
                    tint = CueColors.AccentBlue,
                    modifier = Modifier.size(CueDimens.iconSizeMd)
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "一键体验 · 演示数据",
                    fontSize = CueTypography.sectionTitleSize,
                    lineHeight = CueTypography.sectionTitleLine,
                    fontWeight = CueTypography.titleWeight,
                    color = CueColors.InkPrimary
                )
                Text(
                    text = "载入程序生成的 5 段素材、口述场记与事实核对项；无需 API Key，可走通离线编排→核对→导出。",
                    fontSize = CueTypography.captionSize,
                    lineHeight = CueTypography.captionLine,
                    color = CueColors.InkSecondary
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            if (isInstalling) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = CueColors.AccentBlue
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "载入中",
                        fontSize = CueTypography.captionSize,
                        lineHeight = CueTypography.captionLine,
                        fontWeight = CueTypography.emphasisWeight,
                        color = CueColors.AccentBlue
                    )
                }
            } else {
                Box(
                    modifier = Modifier
                        .heightIn(min = 32.dp)
                        .clip(RoundedCornerShape(CueDimens.radiusMd))
                        .background(CueColors.InkPrimary)
                        .padding(horizontal = 14.dp, vertical = 6.dp)
                ) {
                    Text(
                        text = "载入",
                        fontSize = CueTypography.captionSize,
                        lineHeight = CueTypography.captionLine,
                        fontWeight = CueTypography.emphasisWeight,
                        color = CueColors.OnInkPrimary
                    )
                }
            }
        }
    }
}

@Composable
private fun SceneTemplateCard(
    tpl: SceneTemplate,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val (badgeBg, iconTint, iconVec) = when (tpl) {
        SceneTemplate.FOOD_EXPLORE -> Triple(CueColors.TintPeachSoft, Color(0xFFE11D48), Icons.Outlined.LocalCafe)
        SceneTemplate.CITY_TRAVEL -> Triple(CueColors.TintSkySoft, Color(0xFF0284C7), Icons.Outlined.Explore)
        SceneTemplate.CAMPUS_EVENT -> Triple(CueColors.TintLavenderSoft, CueColors.AccentViolet, Icons.Outlined.School)
        SceneTemplate.CUSTOM -> Triple(CueColors.TintMintSoft, Color(0xFF059669), Icons.Outlined.AutoAwesome)
    }
    StudioCard(
        modifier = modifier,
        cornerRadius = CueDimens.radiusXl,
        contentPadding = 14.dp,
        onClick = onClick
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(CircleShape)
                .background(badgeBg),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = iconVec,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(18.dp)
            )
        }
        Spacer(modifier = Modifier.height(10.dp))
        Text(
            text = tpl.displayName,
            fontSize = CueTypography.sectionTitleSize,
            lineHeight = CueTypography.sectionTitleLine,
            fontWeight = CueTypography.titleWeight,
            color = CueColors.InkPrimary
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = tpl.subtitle,
            fontSize = CueTypography.captionSize,
            lineHeight = CueTypography.captionLine,
            color = CueColors.InkSecondary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun EmptyProjectsNoticeCard() {
    StudioCard(cornerRadius = CueDimens.radiusXl, contentPadding = 0.dp) {
        CueEmptyState(
            title = "点击主题卡片开始第一段随拍",
            body = "原片仅存本机 · 云端仅传低带宽摘要",
            icon = Icons.Outlined.MovieCreation
        )
    }
}

@Composable
private fun ProjectArchiveCard(
    project: ProjectEntity,
    clipsCount: Int,
    coverPath: String,
    isCurrent: Boolean,
    onSelect: () -> Unit,
    onDelete: () -> Unit
) {
    StudioCard(
        cornerRadius = CueDimens.radiusXl,
        contentPadding = 12.dp,
        borderColor = if (isCurrent) CueColors.InkPrimary else CueColors.BorderHairline,
        borderWidth = if (isCurrent) CueDimens.strokeEmphasis else CueDimens.strokeHairline,
        onClick = onSelect
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            VideoThumbnailBox(
                thumbnailPath = coverPath,
                modifier = Modifier.size(width = 86.dp, height = 56.dp),
                cornerRadius = CueDimens.radiusMd
            )
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = project.title,
                    fontSize = CueTypography.sectionTitleSize,
                    lineHeight = CueTypography.sectionTitleLine,
                    fontWeight = CueTypography.emphasisWeight,
                    color = CueColors.InkPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "$clipsCount 段素材 · ${project.lastPlanEngine}",
                    fontSize = CueTypography.noteSize,
                    lineHeight = CueTypography.noteLine,
                    color = CueColors.AccentBlue
                )
                Text(
                    text = project.userIntent,
                    fontSize = CueTypography.noteSize,
                    lineHeight = CueTypography.noteLine,
                    color = CueColors.InkSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            IconButton(onClick = onDelete) {
                Icon(
                    Icons.Outlined.DeleteOutline,
                    contentDescription = "删除项目 ${project.title}",
                    tint = CueColors.InkSecondary
                )
            }
        }
    }
}

private val shortDateFormatter = object : ThreadLocal<SimpleDateFormat>() {
    override fun initialValue(): SimpleDateFormat = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault())
}

private fun todayShort(): String = shortDateFormatter.get()!!.format(Date())
