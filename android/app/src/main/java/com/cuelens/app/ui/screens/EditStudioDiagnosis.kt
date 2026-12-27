package com.cuelens.app.ui.screens

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.cuelens.app.compare.VersionCompareLogic
import com.cuelens.app.data.ExportReceiptStore
import com.cuelens.app.diagnosis.CloudAdviceState
import com.cuelens.app.diagnosis.DiagnosisActionKind
import com.cuelens.app.diagnosis.DiagnosisItem
import com.cuelens.app.diagnosis.FilmDiagnosisEngine
import com.cuelens.app.diagnosis.FilmDiagnosisInput
import com.cuelens.app.diagnosis.MediaFileCheck
import com.cuelens.app.factledger.FactLedgerEngine
import com.cuelens.app.model.ExportStatus
import com.cuelens.app.prepublish.PrePublishPlatform
import java.io.File

/**
 * R13 ·「成片诊断」与剪辑台的接线：
 * - [rememberFilmDiagnosisInput] 把当前工程真实字段映射为 [FilmDiagnosisInput]（只读，不发起扫描 / 上传 / 云端分析）；
 * - [performDiagnosisAction] 执行诊断项动作，优先复用剪辑台已有回调（选片 / seek / 原意检查 / 事实账本 / 换画面重选 / 扫描素材 / 导出页签）；
 * - [diagnosisLocationLabel] 把片段号与成片 / 原片时间范围格式化为可读定位行。
 */

/** 只读探测源文件（与导出器 LocalTimelineExporter 的判定一致）。 */
internal fun mediaFileExistsForDiagnosis(path: String): Boolean = FilmDiagnosisEngine.isReadableMediaFile(path)

/**
 * 读取当前状态构造诊断输入。每次状态变化（片段 / 字幕 / 事实 / 原意报告 / 导演笔记 / 扫描记录等）都会重建，
 * 因此修复后重新打开或重组即可看到已解决项被移除；不包含任何写操作或网络请求。
 */
@Composable
internal fun rememberFilmDiagnosisInput(
    state: EditStudioUiState,
    derived: EditStudioDerivedContext,
    platform: PrePublishPlatform,
    generatedAtMs: Long
): FilmDiagnosisInput {
    val context = LocalContext.current
    val project = derived.project
    val targetOutputPath = remember(state.exportStatus, project.lastExportPath) {
        val candidates = listOfNotNull(
            (state.exportStatus as? ExportStatus.Success)?.outputPath,
            project.lastExportPath
        ).map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        candidates.maxByOrNull { path -> runCatching { File(path).lastModified() }.getOrDefault(0L) }
            ?: candidates.firstOrNull()
    }
    val linkedExport = remember(targetOutputPath, project.id) {
        targetOutputPath?.let { ExportReceiptStore.find(context, it) }
    }
    val mediaCheck = remember(state.clips) {
        MediaFileCheck.inspect(state.clips) { path -> mediaFileExistsForDiagnosis(path) }
    }
    val meaningReport = state.meaningCheckReport
    val meaningChecked = meaningReport.generatedAtMs > 0L && meaningReport.projectId == project.id
    return remember(
        project,
        state.clips,
        state.factChecks,
        state.subtitleCues,
        state.motionOverlays,
        state.sfxEvents,
        state.vlmConfig,
        targetOutputPath,
        linkedExport,
        derived.factLedger,
        state.pictureReplacements,
        meaningReport,
        meaningChecked,
        state.storyArcReport,
        state.reframeMode,
        mediaCheck,
        platform,
        generatedAtMs
    ) {
        FilmDiagnosisInput(
            project = project,
            clips = state.clips,
            facts = state.factChecks,
            cues = state.subtitleCues,
            motions = state.motionOverlays,
            sfx = state.sfxEvents,
            aiDisclosureEnabled = state.vlmConfig.aiDisclosureEnabled,
            sensitiveRedactionEnabled = state.vlmConfig.sensitiveRedactionEnabled,
            hasValidKey = state.vlmConfig.hasValidKey,
            platform = platform,
            exportedVideoPath = targetOutputPath,
            linkedExport = linkedExport,
            crossClipConflicts = FactLedgerEngine.pendingIssueDescriptions(derived.factLedger),
            pictureReplacements = state.pictureReplacements,
            meaningReport = meaningReport.takeIf { meaningChecked },
            meaningChecked = meaningChecked,
            storyArcReport = state.storyArcReport,
            reframeModeName = state.reframeMode.name,
            mediaFileCheck = mediaCheck,
            // 打开诊断页 / 卡片不会自动发起云端分析或上传媒体：云端建议始终如实标为「未运行」。
            cloudAdvice = CloudAdviceState(hasValidKey = state.vlmConfig.hasValidKey, checked = false),
            generatedAtMs = generatedAtMs
        )
    }
}

/**
 * 执行成片诊断动作：
 * - 仅做导航 / 打开既有面板 / 调用既有定位或扫描回调，不修改片段、时间线或媒体文件；
 * - 工程已切换（诊断项 projectId 与当前工程不一致）时直接忽略，避免对旧工程数据操作；
 * - 片段已不存在 / 未入剪等运行时变化时降级打开对应面板，不崩溃。
 */
internal fun performDiagnosisAction(
    item: DiagnosisItem,
    state: EditStudioUiState,
    actions: EditStudioActions,
    session: EditStudioSessionState,
    closeDialog: Boolean
) {
    val currentProjectId = state.project?.id
    if (item.projectId != null && currentProjectId != null && item.projectId != currentProjectId) return
    if (closeDialog) session.showPrePublishCheck = false
    val action = item.action ?: return
    if (action.kind == DiagnosisActionKind.NONE) return

    val factExportTab = if (state.isTablet) 2 else 3
    val timelineTab = if (state.isTablet) 1 else 0
    val bgmTab = if (state.isTablet) 1 else 2
    fun goTab(tab: Int) {
        if (state.isTablet) session.tabletInspectorTab = tab else session.phoneBottomTab = tab
    }
    val included = state.clips.filter { it.includeInEdit }.sortedWith(compareBy({ it.timelineOrder }, { it.id }))
    fun clipGlobalStart(clipId: Long): Long? {
        var cursor = 0L
        included.forEach { clip ->
            if (clip.id == clipId) return cursor
            cursor += VersionCompareLogic.clipPlayDurationMs(clip)
        }
        return null
    }
    fun selectClip(clipId: Long?): Boolean {
        val id = clipId ?: return false
        if (state.clips.none { it.id == id }) return false
        actions.onSelectPreviewClip(id)
        return true
    }
    fun seek(globalMs: Long) {
        session.seekSeq++
        session.seekRequest = session.seekSeq to globalMs.coerceAtLeast(0L)
    }

    when (action.kind) {
        DiagnosisActionKind.LOCATE_CLIP, DiagnosisActionKind.LOCATE_ORIGINAL_SENTENCE -> {
            val clipId = action.clipId
            val globalMs = action.timelineGlobalMs ?: clipId?.let { clipGlobalStart(it) }
            if (clipId != null && globalMs != null && included.any { it.id == clipId }) {
                actions.onSelectPreviewClip(clipId)
                seek(globalMs)
            } else {
                // 片段已删除 / 已切出时间线：降级打开时间线面板并尽量选中片段。
                selectClip(clipId)
                goTab(timelineTab)
            }
        }
        DiagnosisActionKind.OPEN_MEANING -> {
            actions.onOpenMeaningCheck()
            session.showMeaningCheck = true
        }
        DiagnosisActionKind.OPEN_FACT_LEDGER -> {
            goTab(factExportTab)
            session.showFactLedger = true
        }
        DiagnosisActionKind.OPEN_FACT_PANEL -> {
            selectClip(action.clipId)
            goTab(factExportTab)
        }
        DiagnosisActionKind.OPEN_AI_DISCLOSURE -> actions.onOpenAiTransparency()
        DiagnosisActionKind.OPEN_REDACTION -> {
            val clip = state.clips.firstOrNull { it.id == action.clipId }
                ?: state.clips.firstOrNull { it.includeInEdit }
            // R11 × R13：换画面补充素材（可能未入剪）→ 打开补充素材脱敏核对 / 原地扫描弹窗，而不是跳到时间线脱敏编辑。
            val supplement = clip?.let { c -> state.pictureReplacements.any { it.supplementClipId == c.id } } == true
            if (supplement && clip != null) {
                session.supplementReviewClipId = clip.id
            } else {
                if (clip != null) actions.onSelectPreviewClip(clip.id)
                session.redactionEditMode = true
                session.templateCategory = null
            }
        }
        DiagnosisActionKind.OPEN_SUBTITLE -> {
            val clip = state.clips.firstOrNull { it.id == action.clipId }
            if (clip != null) {
                session.editingClip = clip
            } else {
                selectClip(action.clipId)
                goTab(timelineTab)
            }
        }
        DiagnosisActionKind.OPEN_TIMELINE -> {
            selectClip(action.clipId)
            goTab(timelineTab)
        }
        DiagnosisActionKind.OPEN_BGM -> {
            selectClip(action.clipId)
            goTab(bgmTab)
        }
        DiagnosisActionKind.OPEN_RIGHTS_RECEIPT -> actions.onOpenRightsReceipt()
        DiagnosisActionKind.OPEN_CREATION_RECEIPT -> actions.onOpenCreationReceipt()
        DiagnosisActionKind.OPEN_PUBLISH_CONDITIONS -> goTab(factExportTab)
        DiagnosisActionKind.SCAN_MEDIA -> {
            selectClip(action.clipId)
            goTab(timelineTab)
            actions.onAnalyzeSensitiveRegions()
        }
        DiagnosisActionKind.RESELECT_PICTURE -> {
            val associationId = action.associationId
            if (associationId != null) {
                selectClip(action.clipId)
                actions.onReselectPictureReplacement(associationId)
            } else {
                selectClip(action.clipId)
                goTab(timelineTab)
            }
        }
        DiagnosisActionKind.OPEN_DIRECTOR_PANEL -> {
            selectClip(action.clipId)
            goTab(timelineTab)
        }
        DiagnosisActionKind.NONE -> Unit
    }
}

