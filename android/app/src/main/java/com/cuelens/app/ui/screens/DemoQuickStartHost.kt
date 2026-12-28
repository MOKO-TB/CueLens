package com.cuelens.app.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoStories
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.cuelens.app.cloud.DemoProjectFactory
import com.cuelens.app.cloud.DemoQuickStartState
import com.cuelens.app.cloud.DemoQuickStartStep
import com.cuelens.app.model.ExportStatus
import com.cuelens.app.model.PostShootGapReport
import com.cuelens.app.ui.CueTab
import com.cuelens.app.ui.MainViewModel
import com.cuelens.app.ui.applyDemoFallbackPictureReplacement
import com.cuelens.app.ui.completeDemoQuickStartExport
import com.cuelens.app.ui.components.CueAlertDialog
import com.cuelens.app.ui.components.CueDialogTitle
import com.cuelens.app.ui.components.CuePrimaryButton
import com.cuelens.app.ui.components.CueStatusBanner
import com.cuelens.app.ui.components.CueTag
import com.cuelens.app.ui.components.CueTextAction
import com.cuelens.app.ui.components.CueTonalButton
import com.cuelens.app.ui.components.StudioCard
import com.cuelens.app.ui.components.StudioPill
import com.cuelens.app.ui.demoQuickStartBack
import com.cuelens.app.ui.demoQuickStartComplete
import com.cuelens.app.ui.demoQuickStartDismiss
import com.cuelens.app.ui.demoQuickStartHideForAction
import com.cuelens.app.ui.demoQuickStartNext
import com.cuelens.app.ui.demoQuickStartRestart
import com.cuelens.app.ui.demoQuickStartSkip
import com.cuelens.app.ui.openDemoQuickStart
import com.cuelens.app.ui.resetDemoProject
import com.cuelens.app.ui.theme.CueColors
import com.cuelens.app.ui.theme.CueDimens
import com.cuelens.app.ui.theme.CueStatus
import com.cuelens.app.ui.theme.CueTypography

/**
 * R18 · 90 秒演示体验的独立宿主（首页入口由 R10 后续集成人接线，本卡不改 ProjectsScreen 主入口结构）。
 *
 * 集成点（见 deliverables/R18/README.md）：
 * 1. 在 MainActivity 的 CueLensRoot 中、现有弹窗区域之前调用一次 [DemoQuickStartHost]，传入
 *    `onOpenGapReport = { showGapReport = true }` 与 `onOpenQuotePicture = { clipId -> ... }`；
 * 2. 首页需要显式入口时，在 R10 的首页组件中放置 [DemoQuickStartEntryCard]，点击调用 `vm.openDemoQuickStart()`。
 *
 * 行为约定：
 * - 首次安装演示后自动打开第 1 步；每一步可跳过、返回；收起后底部悬浮胶囊可重新打开；
 * - 引导不申请相机权限；「去补拍」只进入既有取景页，由取景页按既有流程请求权限；
 *   拒绝权限时可直接点「用示例画面替换（免相机权限）」用已有演示素材完成只换画面；
 * - 重置默认新建独立演示副本；覆盖旧演示必须核对演示标识并再次确认，禁止按标题删除用户工程。
 */
@Composable
fun DemoQuickStartHost(
    vm: MainViewModel,
    onOpenGapReport: () -> Unit = {},
    onOpenQuotePicture: (Long) -> Unit = {}
) {
    val context = LocalContext.current
    val guide by vm.demoQuickStart.collectAsState()
    val notice by vm.demoQuickStartNotice.collectAsState()
    val activeProject by vm.activeProject.collectAsState()
    val activeClips by vm.activeClips.collectAsState()
    val resolved by vm.activeResolvedPictureReplacements.collectAsState()
    val gapReport by vm.postShootGapReport.collectAsState()
    val exportStatus by vm.exportStatus.collectAsState()
    val currentTab by vm.currentTab.collectAsState()
    val isApplying by vm.isDemoFallbackApplying.collectAsState()
    val isResetting by vm.isDemoResetting.collectAsState()
    val preparing by vm.preparingFirstDemo.collectAsState()
    // 矮窗口中悬浮胶囊会挡住相册筛选；进度不变，回首页或恢复窗口高度即可继续。
    val compactAlbum = currentTab == CueTab.ALBUM && LocalConfiguration.current.screenHeightDp < 480

    var showResetMenu by remember { mutableStateOf(false) }
    var overwriteTarget by remember { mutableStateOf<Pair<Long, String>?>(null) }

    // 导出成功自动记为第 4 步完成（幂等）；失败 / 取消不自动推进，保留可重试。
    LaunchedEffect(exportStatus, activeProject?.id, activeProject?.isDemoData) {
        val project = activeProject
        if (exportStatus is ExportStatus.Success && project?.isDemoData == true) {
            vm.completeDemoQuickStartExport(project.id)
        }
    }
    // 由引导内「打开拍摄清单 → 去补拍」进入取景页时，自动收起提示（保留进度，胶囊可重新打开）。
    LaunchedEffect(currentTab) {
        if (currentTab == CueTab.CAMERA && vm.demoQuickStart.value.visible) {
            vm.demoQuickStartHideForAction()
        }
    }

    val quoteClip = activeClips.firstOrNull { DemoProjectFactory.isDemoQuoteClip(it) }
    val gapSlot = gapReport?.missingItems?.firstOrNull { it.title.contains("插座") }
        ?: gapReport?.missingItems?.firstOrNull()
    val applied = quoteClip != null && resolved.any { it.isExportable && it.mainClipId == quoteClip.id }
    val cameraGranted = remember(guide.visible, guide.step, currentTab) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
    }

    Box(modifier = Modifier.fillMaxSize()) {
        if (preparing && !guide.visible && currentTab == CueTab.PROJECTS) {
            CueStatusBanner(
                message = "正在本机准备示例，可先新建项目",
                status = CueStatus.INFO,
                modifier = Modifier.align(Alignment.BottomCenter)
                    .navigationBarsPadding().padding(horizontal = 12.dp).padding(bottom = 82.dp)
                    .widthIn(max = 520.dp),
                actionLabel = "跳过引导",
                onAction = vm::skipFirstDemoGuide
            )
        } else if (guide.started && !guide.visible && currentTab != CueTab.CAMERA && !compactAlbum) {
            StudioPill(
                onClick = { vm.openDemoQuickStart() },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(horizontal = 12.dp)
                    .padding(bottom = 82.dp)
                    .widthIn(max = 520.dp),
                containerColor = CueColors.AccentBlueSoft,
                borderColor = CueColors.AccentBlue.copy(alpha = 0.35f),
                cornerRadius = CueDimens.radiusXl,
                minTouchTarget = true,
                horizontalPadding = 16.dp,
                verticalPadding = 10.dp
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Outlined.AutoStories,
                        contentDescription = null,
                        tint = CueColors.AccentBlue,
                        modifier = Modifier.size(CueDimens.iconSizeSm)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (guide.finished) "演示体验 · 已完成（点此回看 / 重置）" else "继续体验 · ${guide.progressText}",
                        fontSize = CueTypography.captionSize,
                        lineHeight = CueTypography.captionLine,
                        fontWeight = CueTypography.emphasisWeight,
                        color = CueColors.InkPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }

    if (guide.started && guide.visible) {
        DemoQuickStartDialog(
            guide = guide,
            notice = notice,
            activeProjectId = activeProject?.id,
            activeProjectTitle = activeProject?.title,
            activeProjectIsDemo = activeProject?.isDemoData == true,
            gapReport = gapReport,
            gapSlotId = gapSlot?.slotId,
            quoteClipId = quoteClip?.id,
            applied = applied,
            exportStatus = exportStatus,
            cameraGranted = cameraGranted,
            isApplying = isApplying,
            isResetting = isResetting,
            onDismiss = { vm.demoQuickStartDismiss() },
            onNext = { vm.demoQuickStartNext() },
            onBack = { vm.demoQuickStartBack() },
            onSkip = { vm.demoQuickStartSkip() },
            onComplete = { vm.demoQuickStartComplete() },
            onRestart = { vm.demoQuickStartRestart() },
            onApplyFallback = { vm.applyDemoFallbackPictureReplacement() },
            onOpenGapReport = onOpenGapReport,
            onGoReshoot = { slotId ->
                vm.demoQuickStartHideForAction()
                vm.openGapSlotToShoot(slotId)
            },
            onOpenQuotePicture = { clipId ->
                vm.demoQuickStartHideForAction()
                vm.selectPreviewClip(clipId)
                onOpenQuotePicture(clipId)
            },
            onOpenExport = {
                vm.demoQuickStartHideForAction()
                vm.switchTab(CueTab.EDIT)
            },
            onOpenResetMenu = { showResetMenu = true },
            onRequestOverwrite = { id, title -> overwriteTarget = id to title },
            onOpenDemo = { vm.openDemoQuickStart() }
        )
    }

    if (showResetMenu) {
        DemoResetMenuDialog(
            activeProjectId = activeProject?.id,
            activeProjectTitle = activeProject?.title,
            activeProjectIsDemo = activeProject?.isDemoData == true,
            isResetting = isResetting,
            onNewCopy = {
                showResetMenu = false
                vm.resetDemoProject()
            },
            onOverwrite = { id, title ->
                showResetMenu = false
                overwriteTarget = id to title
            },
            onDismiss = { showResetMenu = false }
        )
    }

    overwriteTarget?.let { (id, title) ->
        DemoResetConfirmDialog(
            projectId = id,
            projectTitle = title,
            isResetting = isResetting,
            onConfirm = {
                overwriteTarget = null
                vm.resetDemoProject(overwriteDemoId = id, confirmOverwrite = true)
            },
            onDismiss = { overwriteTarget = null }
        )
    }
}

@Composable
private fun DemoQuickStartDialog(
    guide: DemoQuickStartState,
    notice: String?,
    activeProjectId: Long?,
    activeProjectTitle: String?,
    activeProjectIsDemo: Boolean,
    gapReport: PostShootGapReport?,
    gapSlotId: Long?,
    quoteClipId: Long?,
    applied: Boolean,
    exportStatus: ExportStatus,
    cameraGranted: Boolean,
    isApplying: Boolean,
    isResetting: Boolean,
    onDismiss: () -> Unit,
    onNext: () -> Unit,
    onBack: () -> Unit,
    onSkip: () -> Unit,
    onComplete: () -> Unit,
    onRestart: () -> Unit,
    onApplyFallback: () -> Unit,
    onOpenGapReport: () -> Unit,
    onGoReshoot: (Long) -> Unit,
    onOpenQuotePicture: (Long) -> Unit,
    onOpenExport: () -> Unit,
    onOpenResetMenu: () -> Unit,
    onRequestOverwrite: (Long, String) -> Unit,
    onOpenDemo: () -> Unit
) {
    val onGuideProject = guide.demoProjectId != null && guide.demoProjectId == activeProjectId && activeProjectIsDemo
    val step = guide.step
    val exportSuccess = exportStatus is ExportStatus.Success

    val confirmButton: @Composable () -> Unit = {
        when {
            guide.finished -> CuePrimaryButton(text = "再体验一次", onClick = onRestart)
            !onGuideProject -> CuePrimaryButton(text = "重新打开演示工程", onClick = onOpenDemo)
            step == DemoQuickStartStep.DEMO -> CuePrimaryButton(text = "下一步：找缺口", onClick = onNext)
            step == DemoQuickStartStep.GAP -> CuePrimaryButton(text = "下一步：补拍或换画面", onClick = onNext)
            step == DemoQuickStartStep.FIX -> CuePrimaryButton(
                text = if (applied) "下一步：核对导出" else "用示例画面替换（免相机权限）",
                onClick = { if (applied) onNext() else onApplyFallback() },
                loading = isApplying,
                enabled = !isApplying
            )
            step == DemoQuickStartStep.EXPORT -> CuePrimaryButton(
                text = when (exportStatus) {
                    is ExportStatus.Success -> "完成体验"
                    is ExportStatus.Failed -> "去核对导出页重试"
                    is ExportStatus.Running -> "去核对导出页查看"
                    ExportStatus.Idle -> "去剪辑台导出"
                },
                onClick = { if (exportSuccess) onComplete() else onOpenExport() },
                enabled = onGuideProject
            )
            else -> CuePrimaryButton(text = "下一步", onClick = onNext)
        }
    }

    val dismissButton: @Composable () -> Unit = {
        if (guide.finished) {
            CueTextAction(text = "关闭", onClick = onDismiss, status = CueStatus.NEUTRAL)
        } else {
            CueTextAction(text = "稍后再看", onClick = onDismiss, status = CueStatus.NEUTRAL)
        }
    }

    CueAlertDialog(
        onDismissRequest = onDismiss,
        title = {
            CueDialogTitle(
                title = if (guide.finished) "90 秒体验 · 已完成" else "90 秒体验 · 演示数据",
                subtitle = "${DemoProjectFactory.DEMO_VERSION_LABEL} · ${guide.progressText}",
                icon = Icons.Outlined.AutoStories,
                iconTint = CueColors.AccentBlue
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (!onGuideProject) {
                    CueStatusBanner(
                        message = "当前选中的不是本次体验关联的演示工程。请先打开 / 重新载入演示副本，再继续提示。",
                        status = CueStatus.WARNING
                    )
                }
                if (guide.finished) {
                    FinishedContent(
                        guide = guide,
                        notice = notice,
                        applied = applied,
                        exportStatus = exportStatus,
                        activeProjectIsDemo = activeProjectIsDemo,
                        activeProjectId = activeProjectId,
                        activeProjectTitle = activeProjectTitle,
                        isResetting = isResetting,
                        onOpenResetMenu = onOpenResetMenu,
                        onRequestOverwrite = onRequestOverwrite
                    )
                } else {
                    StepDots(current = step)
                    notice?.takeIf { it.isNotBlank() }?.let { message ->
                        CueStatusBanner(message = message, status = CueStatus.INFO)
                    }
                    when (step) {
                        DemoQuickStartStep.DEMO -> DemoStepContent(guide)
                        DemoQuickStartStep.GAP -> GapStepContent(
                            guide = guide,
                            gapReport = gapReport,
                            onOpenGapReport = onOpenGapReport
                        )
                        DemoQuickStartStep.FIX -> FixStepContent(
                            guide = guide,
                            applied = applied,
                            cameraGranted = cameraGranted,
                            isApplying = isApplying,
                            gapSlotId = gapSlotId,
                            quoteClipId = quoteClipId,
                            onGoReshoot = onGoReshoot,
                            onOpenQuotePicture = onOpenQuotePicture
                        )
                        DemoQuickStartStep.EXPORT -> ExportStepContent(
                            guide = guide,
                            exportStatus = exportStatus,
                            applied = applied
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        if (step.order > 0) {
                            CueTextAction(text = "上一步", onClick = onBack, status = CueStatus.NEUTRAL)
                        }
                        CueTextAction(text = "跳过本步", onClick = onSkip, status = CueStatus.NEUTRAL)
                        Spacer(modifier = Modifier.weight(1f))
                        CueTextAction(text = "重置演示", onClick = onOpenResetMenu, status = CueStatus.INFO)
                    }
                }
            }
        },
        confirmButton = confirmButton,
        dismissButton = dismissButton
    )
}

@Composable
private fun StepDots(current: DemoQuickStartStep) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        DemoQuickStartStep.ordered.forEach { item ->
            val selected = item == current
            Box(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 4.dp)
                    .clip(RoundedCornerShape(50))
                    .background(
                        when {
                            selected -> CueColors.AccentBlue
                            item.order < current.order -> CueColors.AccentBlue.copy(alpha = 0.45f)
                            else -> CueColors.SurfaceMuted
                        }
                    )
            )
        }
    }
    Text(
        text = DemoQuickStartStep.ordered.joinToString("  ·  ") { "${it.order + 1} ${it.title}" },
        fontSize = CueTypography.noteSize,
        lineHeight = CueTypography.noteLine,
        color = CueColors.InkSecondary
    )
}

@Composable
private fun DemoStepContent(guide: DemoQuickStartState) {
    Text(
        text = "演示主线（程序生成的演示文本，不是真实用户原声）",
        fontSize = CueTypography.noteSize,
        lineHeight = CueTypography.noteLine,
        color = CueColors.InkSecondary
    )
    StudioCard(
        modifier = Modifier.fillMaxWidth(),
        cornerRadius = CueDimens.radiusLg,
        containerColor = CueColors.SurfaceMuted,
        borderColor = CueColors.BorderHairline,
        contentPadding = CueDimens.spaceMd
    ) {
        Text(
            text = "“${DemoProjectFactory.MAIN_QUOTE}”",
            fontSize = CueTypography.sectionTitleSize,
            lineHeight = CueTypography.sectionTitleLine,
            fontWeight = CueTypography.titleWeight,
            color = CueColors.InkPrimary
        )
        Spacer(modifier = Modifier.heightIn(min = 4.dp))
        Text(
            text = DemoProjectFactory.MAIN_QUOTE_SCOPE_NOTE,
            fontSize = CueTypography.captionSize,
            lineHeight = CueTypography.captionLine,
            fontWeight = CueTypography.emphasisWeight,
            color = CueColors.AccentCoralInk
        )
        Text(
            text = "5 段程序生成画面（无声）+ 1 个故意缺失的槽位「桌边插座特写」；另有 1 段「窗边自习桌中景」作为换画面候选。",
            fontSize = CueTypography.captionSize,
            lineHeight = CueTypography.captionLine,
            color = CueColors.InkSecondary
        )
    }
    CueStatusBanner(message = DemoProjectFactory.DEMO_SOURCE_NOTE, status = CueStatus.DEMO)
    Text(
        text = "${DemoProjectFactory.DEMO_VERSION_LABEL}。本演示只用于体验流程，不代表真实拍摄或比赛冻结版。",
        fontSize = CueTypography.noteSize,
        lineHeight = CueTypography.noteLine,
        color = CueColors.InkSecondary
    )
    if (guide.completed.contains(DemoQuickStartStep.DEMO)) {
        CueTag(text = "本步已完成", status = CueStatus.SUCCESS)
    }
}

@Composable
private fun GapStepContent(
    guide: DemoQuickStartState,
    gapReport: PostShootGapReport?,
    onOpenGapReport: () -> Unit
) {
    val missing = gapReport?.missingItems.orEmpty()
    val first = missing.firstOrNull { it.title.contains("插座") } ?: missing.firstOrNull()
    CueStatusBanner(
        message = when {
            first != null -> "发现 ${missing.size} 个缺口：${first.title}（${first.shotType.label}）"
            gapReport == null -> "正在计算演示缺口…"
            else -> "当前未检测到缺口（可能已补拍或更换了演示副本）。"
        },
        status = CueStatus.INFO
    )
    Text(
        text = first?.guidance ?: DemoProjectFactory.GAP_SLOT_GUIDANCE,
        fontSize = CueTypography.captionSize,
        lineHeight = CueTypography.captionLine,
        color = CueColors.InkPrimary
    )
    Text(
        text = "口述只提到「我坐的这桌没看到插座」，不要改写成「全店没有插座」；事实核对项已保留这一限定范围。",
        fontSize = CueTypography.captionSize,
        lineHeight = CueTypography.captionLine,
        color = CueColors.InkSecondary
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        CueTonalButton(
            text = "打开拍摄清单",
            onClick = onOpenGapReport,
            status = CueStatus.INFO,
            icon = Icons.Outlined.Videocam
        )
        if (guide.completed.contains(DemoQuickStartStep.GAP)) {
            CueTag(text = "本步已完成", status = CueStatus.SUCCESS)
        }
    }
    Text(
        text = "下一步可进入相机补拍；若不想授权相机，可直接用已有示例画面完成替换。",
        fontSize = CueTypography.noteSize,
        lineHeight = CueTypography.noteLine,
        color = CueColors.InkSecondary
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FixStepContent(
    guide: DemoQuickStartState,
    applied: Boolean,
    cameraGranted: Boolean,
    isApplying: Boolean,
    gapSlotId: Long?,
    quoteClipId: Long?,
    onGoReshoot: (Long) -> Unit,
    onOpenQuotePicture: (Long) -> Unit
) {
    Text(
        text = "主片：演示 · 现场口述（保留原声、字幕与成片时长）\n候选画面：${DemoProjectFactory.CANDIDATE_CLIP_LABEL}（已有示例素材，免相机权限）",
        fontSize = CueTypography.captionSize,
        lineHeight = CueTypography.captionLine,
        color = CueColors.InkPrimary
    )
    when {
        applied -> CueStatusBanner(
            message = "已用示例画面替换口述镜头画面（只换画面，保留原声）；可在剪辑台一键返回原画面或撤销一次。",
            status = CueStatus.SUCCESS
        )
        !cameraGranted -> CueStatusBanner(
            message = "相机权限未授权：不影响体验，直接用上方「用示例画面替换（免相机权限）」完成替换即可。",
            status = CueStatus.WARNING
        )
        else -> Text(
            text = "「去补拍」只进入既有取景页，由取景页按既有流程请求权限；本引导不申请相机权限。",
            fontSize = CueTypography.captionSize,
            lineHeight = CueTypography.captionLine,
            color = CueColors.InkSecondary
        )
    }
    if (isApplying) {
        Text(
            text = "正在扫描示例画面并保存换画面（只改画面，不动原片与字幕）…",
            fontSize = CueTypography.captionSize,
            lineHeight = CueTypography.captionLine,
            color = CueColors.AccentBlue
        )
    }
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        CueTonalButton(
            text = "去补拍缺口（进入相机）",
            onClick = { gapSlotId?.let(onGoReshoot) },
            enabled = gapSlotId != null && !isApplying,
            status = CueStatus.INFO,
            icon = Icons.Outlined.Videocam
        )
        CueTonalButton(
            text = "从原话找画面",
            onClick = { quoteClipId?.let(onOpenQuotePicture) },
            enabled = quoteClipId != null && !isApplying,
            status = CueStatus.INFO,
            icon = Icons.Outlined.Movie
        )
    }
    Text(
        text = if (guide.fallbackApplied || applied) {
            "换画面只替换画面，补充画面默认静音；演示素材本身无声，原声轨为空是演示数据的已知限制。"
        } else {
            "补拍会进入取景页；不补拍也可以跳过本步，口述仍保留「我坐的这桌」的限定范围。"
        },
        fontSize = CueTypography.noteSize,
        lineHeight = CueTypography.noteLine,
        color = CueColors.InkSecondary
    )
}

@Composable
private fun ExportStepContent(
    guide: DemoQuickStartState,
    exportStatus: ExportStatus,
    applied: Boolean
) {
    when (exportStatus) {
        is ExportStatus.Success -> {
            CueStatusBanner(
                message = "已导出成片：${exportStatus.outputPath.substringAfterLast('/')}",
                status = CueStatus.SUCCESS
            )
            Text(
                text = "相册：" + when {
                    exportStatus.savedToGallery -> "已写入系统相册 Movies/CueLens"
                    !exportStatus.galleryError.isNullOrBlank() -> "未写入（${exportStatus.galleryError}）；本地成片可播放"
                    else -> "未写入系统相册（本地成片可播放）"
                },
                fontSize = CueTypography.captionSize,
                lineHeight = CueTypography.captionLine,
                color = CueColors.InkSecondary
            )
            Text(
                text = "已核对：本次成片可回放，工程与旧成片保留；演示工程为私密留档，不触发事实门禁。",
                fontSize = CueTypography.captionSize,
                lineHeight = CueTypography.captionLine,
                color = CueColors.InkPrimary
            )
        }
        is ExportStatus.Failed -> {
            CueStatusBanner(
                message = "本次导出未完成：${exportStatus.message}；旧成片与工程已保留，未写入系统相册。",
                status = CueStatus.ERROR
            )
            Text(
                text = "去核对导出页可重试导出；失败不吞掉上次成功成片。",
                fontSize = CueTypography.captionSize,
                lineHeight = CueTypography.captionLine,
                color = CueColors.InkSecondary
            )
        }
        is ExportStatus.Running -> {
            CueStatusBanner(
                message = "正在导出：${exportStatus.progressPercent}%",
                status = CueStatus.INFO
            )
            Text(
                text = "导出完成后回到这里会自动记为完成；也可点「去核对导出页查看」。",
                fontSize = CueTypography.captionSize,
                lineHeight = CueTypography.captionLine,
                color = CueColors.InkSecondary
            )
        }
        ExportStatus.Idle -> {
            Text(
                text = "还没有导出本次演示。去剪辑台「核对导出」页，点顶部「导出」并同意写入相册即可；" +
                    "演示工程为私密留档，不触发事实门禁。",
                fontSize = CueTypography.captionSize,
                lineHeight = CueTypography.captionLine,
                color = CueColors.InkPrimary
            )
        }
    }
    Text(
        text = if (applied) "本次体验已使用示例画面替换口述镜头画面。" else "本次未补拍 / 未换画面：保留口述限定范围，不虚构插座画面。",
        fontSize = CueTypography.noteSize,
        lineHeight = CueTypography.noteLine,
        color = CueColors.InkSecondary
    )
    if (guide.completed.contains(DemoQuickStartStep.EXPORT)) {
        CueTag(text = "导出已核对", status = CueStatus.SUCCESS)
    }
}

@Composable
private fun FinishedContent(
    guide: DemoQuickStartState,
    notice: String?,
    applied: Boolean,
    exportStatus: ExportStatus,
    activeProjectIsDemo: Boolean,
    activeProjectId: Long?,
    activeProjectTitle: String?,
    isResetting: Boolean,
    onOpenResetMenu: () -> Unit,
    onRequestOverwrite: (Long, String) -> Unit
) {
    CueStatusBanner(
        message = buildString {
            append("已完成 90 秒演示体验")
            if (guide.elapsedMs > 0L) append("，用时约 ${(guide.elapsedMs + 500L) / 1000L} 秒")
            append("；完成 ${guide.completed.size}/${guide.totalSteps} 步")
            if (guide.skipped.isNotEmpty()) append("，跳过 ${guide.skipped.size} 步")
            append("。")
        },
        status = CueStatus.SUCCESS
    )
    notice?.takeIf { it.isNotBlank() }?.let { message ->
        CueStatusBanner(message = message, status = CueStatus.INFO)
    }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        DemoQuickStartStep.ordered.forEach { step ->
            val done = guide.completed.contains(step)
            val skipped = guide.skipped.contains(step)
            val label = when {
                done -> "✓ ${step.title}"
                skipped -> "· ${step.title}（已跳过）"
                else -> "· ${step.title}（未完成）"
            }
            Text(
                text = label,
                fontSize = CueTypography.captionSize,
                lineHeight = CueTypography.captionLine,
                fontWeight = if (done) CueTypography.emphasisWeight else FontWeight.Normal,
                color = if (done) CueColors.AccentEmeraldInk else CueColors.InkSecondary
            )
        }
    }
    Text(
        text = "缺口处理：" + when {
            applied -> "已用示例画面替换口述镜头画面（保留原声 / 字幕 / 时长）"
            guide.skipped.contains(DemoQuickStartStep.FIX) -> "已跳过补拍或换画面，保留口述限定范围"
            else -> "未补拍 / 未换画面，保留口述限定范围"
        },
        fontSize = CueTypography.captionSize,
        lineHeight = CueTypography.captionLine,
        color = CueColors.InkPrimary
    )
    Text(
        text = "导出：" + when (exportStatus) {
            is ExportStatus.Success -> "已导出并核对本次成片"
            else -> "未导出 / 已跳过（可重新体验）"
        },
        fontSize = CueTypography.captionSize,
        lineHeight = CueTypography.captionLine,
        color = CueColors.InkPrimary
    )
    CueStatusBanner(
        message = "重置优先新建独立演示副本；覆盖旧演示必须核对演示标识并确认，不会按标题删除同名用户工程。",
        status = CueStatus.DEMO
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        CueTonalButton(
            text = "新建演示副本重来",
            onClick = onOpenResetMenu,
            enabled = !isResetting,
            status = CueStatus.INFO,
            icon = Icons.Outlined.AutoStories
        )
        if (activeProjectIsDemo && activeProjectId != null) {
            CueTextAction(
                text = "覆盖旧演示副本…",
                onClick = { onRequestOverwrite(activeProjectId, activeProjectTitle ?: "演示工程 #$activeProjectId") },
                enabled = !isResetting,
                status = CueStatus.WARNING
            )
        }
    }
    if (isResetting) {
        Text(
            text = "正在创建独立演示副本…",
            fontSize = CueTypography.captionSize,
            lineHeight = CueTypography.captionLine,
            color = CueColors.AccentBlue
        )
    }
    Text(
        text = "也可以点「再体验一次」在同一演示副本上重走 4 步；需要重新生成缺口时请新建演示副本。",
        fontSize = CueTypography.noteSize,
        lineHeight = CueTypography.noteLine,
        color = CueColors.InkSecondary
    )
}

@Composable
private fun DemoResetMenuDialog(
    activeProjectId: Long?,
    activeProjectTitle: String?,
    activeProjectIsDemo: Boolean,
    isResetting: Boolean,
    onNewCopy: () -> Unit,
    onOverwrite: (Long, String) -> Unit,
    onDismiss: () -> Unit
) {
    CueAlertDialog(
        onDismissRequest = onDismiss,
        title = {
            CueDialogTitle(
                title = "重置演示数据",
                subtitle = "推荐新建独立副本；覆盖仅限带演示标识的工程并需再次确认",
                icon = Icons.Outlined.WarningAmber,
                iconTint = CueColors.AccentAmber
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "新建独立演示副本：保留现有演示与你的全部工程；新副本重新生成缺口与画面候选，随后打开第 1 步。",
                    fontSize = CueTypography.captionSize,
                    lineHeight = CueTypography.captionLine,
                    color = CueColors.InkPrimary
                )
                Text(
                    text = if (activeProjectIsDemo) {
                        "覆盖当前演示副本：仅当当前工程带「演示数据」标识时可用；会先新建副本，成功后再删除旧演示。"
                    } else {
                        "当前工程不是演示工程：不提供覆盖，避免误删用户工程。"
                    },
                    fontSize = CueTypography.captionSize,
                    lineHeight = CueTypography.captionLine,
                    color = CueColors.InkSecondary
                )
            }
        },
        confirmButton = {
            CuePrimaryButton(
                text = "新建独立演示副本",
                onClick = onNewCopy,
                loading = isResetting,
                enabled = !isResetting
            )
        },
        dismissButton = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (activeProjectIsDemo && activeProjectId != null) {
                    CueTextAction(
                        text = "覆盖当前演示副本…",
                        onClick = { onOverwrite(activeProjectId, activeProjectTitle ?: "演示工程 #$activeProjectId") },
                        enabled = !isResetting,
                        status = CueStatus.WARNING
                    )
                }
                CueTextAction(text = "取消", onClick = onDismiss, status = CueStatus.NEUTRAL)
            }
        }
    )
}

@Composable
private fun DemoResetConfirmDialog(
    projectId: Long,
    projectTitle: String,
    isResetting: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    CueAlertDialog(
        onDismissRequest = onDismiss,
        title = {
            CueDialogTitle(
                title = "确认覆盖旧演示副本？",
                subtitle = "只删除带演示标识的工程，不按标题删除",
                icon = Icons.Outlined.WarningAmber,
                iconTint = CueColors.AccentAmber
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                CueStatusBanner(
                    message = "目标：$projectTitle（工程 #$projectId，已核对 isDemoData=true 演示标识）",
                    status = CueStatus.WARNING
                )
                Text(
                    text = "将先新建一份独立演示副本；创建成功后才会删除上面这个旧演示工程。" +
                        "同名用户工程（isDemoData=false）不会被删除或覆盖；删除前还会再次核对演示标识。",
                    fontSize = CueTypography.captionSize,
                    lineHeight = CueTypography.captionLine,
                    color = CueColors.InkPrimary
                )
            }
        },
        confirmButton = {
            CuePrimaryButton(
                text = "确认覆盖（仅演示工程）",
                onClick = onConfirm,
                loading = isResetting,
                enabled = !isResetting
            )
        },
        dismissButton = {
            CueTextAction(text = "取消", onClick = onDismiss, status = CueStatus.NEUTRAL)
        }
    )
}

/**
 * 独立首页入口组件（供 R10 后续集成人放置到首页 / 项目工具区；本卡不修改 ProjectsScreen 主入口结构）。
 * 使用方式：`DemoQuickStartEntryCard(state = demoQuickStart, isInstalling = isInstallingDemo, onOpen = { vm.openDemoQuickStart() })`
 */
@Composable
fun DemoQuickStartEntryCard(
    state: DemoQuickStartState,
    isInstalling: Boolean,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier
) {
    StudioCard(
        modifier = modifier.fillMaxWidth(),
        cornerRadius = CueDimens.radiusXl,
        containerColor = CueColors.AccentBlueSoft,
        borderColor = CueColors.AccentBlue.copy(alpha = 0.3f),
        contentPadding = CueDimens.spaceLg,
        onClick = onOpen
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
                    text = "90 秒体验 · 演示数据",
                    fontSize = CueTypography.sectionTitleSize,
                    lineHeight = CueTypography.sectionTitleLine,
                    fontWeight = CueTypography.titleWeight,
                    color = CueColors.InkPrimary
                )
                Text(
                    text = "4 步提示：找缺口 → 补拍或用示例换画面 → 核对导出；免联网、不抢相机权限。当前演示版本 v0.23.0 / 32（开发版）。",
                    fontSize = CueTypography.captionSize,
                    lineHeight = CueTypography.captionLine,
                    color = CueColors.InkSecondary
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (state.started && !state.finished) {
                    Icon(
                        imageVector = Icons.Outlined.CheckCircle,
                        contentDescription = null,
                        tint = CueColors.AccentBlue,
                        modifier = Modifier.size(CueDimens.iconSizeSm)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                }
                Text(
                    text = when {
                        isInstalling -> "准备中"
                        state.finished -> "回看"
                        state.started -> "继续"
                        else -> "开始"
                    },
                    fontSize = CueTypography.captionSize,
                    lineHeight = CueTypography.captionLine,
                    fontWeight = CueTypography.emphasisWeight,
                    color = CueColors.AccentBlue
                )
            }
        }
    }
}
