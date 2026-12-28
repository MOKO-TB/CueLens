package com.cuelens.app.ui

import com.cuelens.app.cloud.DemoFallbackPlanner
import com.cuelens.app.cloud.DemoProjectFactory
import com.cuelens.app.cloud.DemoProjectInstaller
import com.cuelens.app.cloud.DemoQuickStartMachine
import com.cuelens.app.cloud.DemoQuickStartState
import com.cuelens.app.cloud.DemoQuickStartStep
import com.cuelens.app.model.ExportStatus
import com.cuelens.app.privacy.SensitiveRedactionRules
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * R18 · 90 秒演示体验的 ViewModel 入口（首次使用 / 可恢复体验）。
 *
 * - 4 步轻量提示状态机与持久化在 [DemoQuickStartMachine] / [DemoQuickStartStore]（纯 JVM 可测）；
 * - 本文件只负责把状态机接到真实工程数据与现有能力（缺口清单、只换画面、导出、重置副本）；
 * - 引导本身不申请相机权限；相机授权仍由取景页既有流程负责，拒绝后可直接用示例画面完成替换。
 */
internal fun canPresentFirstDemo(
    demoId: Long,
    activeId: Long?,
    onHome: Boolean,
    hasUserProjects: Boolean,
    skipped: Boolean
): Boolean = !skipped && onHome && !hasUserProjects && (activeId == null || activeId == demoId)

internal fun MainViewModel.updateDemoQuickStart(
    transform: (DemoQuickStartState) -> DemoQuickStartState
): DemoQuickStartState {
    val next = transform(_demoQuickStart.value)
    _demoQuickStart.value = next
    demoQuickStartStore.save(next)
    return next
}

/** 首次启动自动提示：仅在从未开始过（或演示副本已更换）时开始；已完成 / 已收起时不重复打扰。 */
internal fun MainViewModel.startFirstLaunchDemoQuickStart(projectId: Long) {
    val current = _demoQuickStart.value
    if (current.started && current.demoProjectId == projectId) return
    val now = System.currentTimeMillis()
    updateDemoQuickStart { DemoQuickStartMachine.fresh(projectId, now) }
    _demoQuickStartNotice.value = null
}

/** 用户主动点击「一键体验 / 体验示例」：未开始则开始，进行中则重新打开，已完成则重新开始一轮。 */
internal fun MainViewModel.startOrResumeDemoQuickStart(projectId: Long, show: Boolean = true) {
    val now = System.currentTimeMillis()
    updateDemoQuickStart { state ->
        val base = if (!state.started || state.demoProjectId != projectId || state.finished) {
            DemoQuickStartMachine.fresh(projectId, now)
        } else {
            state
        }
        if (show) DemoQuickStartMachine.reopen(base) else base
    }
    _demoQuickStartNotice.value = null
}

/**
 * 打开 / 重新打开 4 步提示（首页入口或悬浮胶囊调用）。
 * 若当前演示工程已被删除，会先按「一键体验」规则复用或新建演示副本，再打开提示。
 */
fun MainViewModel.openDemoQuickStart() {
    if (_isInstallingDemo.value) return
    viewModelScope.launch {
        try {
            val current = _demoQuickStart.value
            val projectsNow = withContext(Dispatchers.IO) { repository.getAllProjectsOnce() }
            val referenced = current.demoProjectId?.let { id -> projectsNow.firstOrNull { it.id == id && it.isDemoData } }
            val currentDemo = projectsNow.firstOrNull { DemoProjectFactory.isCurrentDemoProject(it) }
            val targetId: Long = when {
                referenced != null -> referenced.id
                currentDemo != null -> currentDemo.id
                else -> withContext(Dispatchers.IO) { DemoProjectInstaller.install(getApplication()) }
            }
            if (_activeProjectId.value != targetId) {
                selectProject(targetId, CueTab.PROJECTS)
            }
            val now = System.currentTimeMillis()
            updateDemoQuickStart { state ->
                DemoQuickStartMachine.open(state, targetId, now)
            }
            _demoQuickStartNotice.value = null
        } catch (e: Exception) {
            _feedbackMessage.value = "演示数据未能载入：${e.message ?: "请稍后重试"}；临时文件已清理，可稍后重试。"
        }
    }
}

fun MainViewModel.demoQuickStartNext() {
    val now = System.currentTimeMillis()
    updateDemoQuickStart { state ->
        if (state.finished) return@updateDemoQuickStart state
        // 主动点「下一步」视为完成当前步；跳过则走 demoQuickStartSkip 记入 skipped。
        DemoQuickStartMachine.complete(state, state.step, now, advance = true)
    }
    _demoQuickStartNotice.value = null
}

fun MainViewModel.demoQuickStartBack() {
    updateDemoQuickStart { DemoQuickStartMachine.back(it) }
    _demoQuickStartNotice.value = null
}

fun MainViewModel.demoQuickStartSkip() {
    val now = System.currentTimeMillis()
    updateDemoQuickStart { DemoQuickStartMachine.skip(it, now) }
    _demoQuickStartNotice.value = null
}

fun MainViewModel.demoQuickStartDismiss() {
    updateDemoQuickStart { DemoQuickStartMachine.dismiss(it) }
}

fun MainViewModel.demoQuickStartReopen() {
    updateDemoQuickStart { DemoQuickStartMachine.reopen(it) }
}

fun MainViewModel.demoQuickStartRestart() {
    val now = System.currentTimeMillis()
    updateDemoQuickStart { DemoQuickStartMachine.restart(it, now) }
    _demoQuickStartNotice.value = null
}

/** 去相机 / 剪辑台 / 从原话找画面之前收起提示，保留进度；完成后可由胶囊重新打开。 */
fun MainViewModel.demoQuickStartHideForAction() {
    updateDemoQuickStart { DemoQuickStartMachine.dismiss(it) }
}

fun MainViewModel.demoQuickStartComplete() {
    if (!_demoQuickStart.value.started) return
    val now = System.currentTimeMillis()
    updateDemoQuickStart { state ->
        // 若导出已完成但自动检测尚未勾选（例如导出发生在提示打开之前），在完成时补记第 4 步。
        val marked = if (state.step == DemoQuickStartStep.EXPORT && _exportStatus.value is ExportStatus.Success) {
            DemoQuickStartMachine.complete(state, DemoQuickStartStep.EXPORT, now, advance = false)
        } else {
            state
        }
        DemoQuickStartMachine.finish(marked, now).copy(visible = true)
    }
}

/** 导出页检测到演示工程导出成功：自动勾选第 4 步并完成计时（幂等）。 */
fun MainViewModel.completeDemoQuickStartExport(projectId: Long) {
    val state = _demoQuickStart.value
    if (!state.started || state.demoProjectId != projectId || state.finished) return
    val now = System.currentTimeMillis()
    updateDemoQuickStart { DemoQuickStartMachine.complete(it, DemoQuickStartStep.EXPORT, now, advance = false) }
}

/** 删除工程时若删掉的正是提示关联的演示工程：清除进度，避免悬浮胶囊指向不存在的工程。 */
internal fun MainViewModel.onDemoProjectDeleted(projectId: Long) {
    if (_demoQuickStart.value.demoProjectId != projectId) return
    updateDemoQuickStart { DemoQuickStartMachine.cleared() }
    _demoQuickStartNotice.value = null
}

/** 重置演示：默认新建独立演示副本；只有传 overwriteDemoId + confirmOverwrite=true 才覆盖带演示标识的旧演示。 */
fun MainViewModel.resetDemoProject(overwriteDemoId: Long? = null, confirmOverwrite: Boolean = false) {
    if (_isDemoResetting.value) return
    viewModelScope.launch {
        _isDemoResetting.value = true
        try {
            val outcome = withContext(Dispatchers.IO) {
                DemoProjectInstaller.reset(getApplication(), overwriteDemoId, confirmOverwrite)
            }
            when {
                outcome.needsConfirmProjectId != null -> {
                    _demoQuickStartNotice.value = "覆盖旧演示需要再次确认：未删除任何工程。"
                }
                outcome.createdProjectId != null -> {
                    val newId = outcome.createdProjectId
                    selectProject(newId, CueTab.PROJECTS)
                    val now = System.currentTimeMillis()
                    updateDemoQuickStart { DemoQuickStartMachine.forNewDemoProject(now, newId) }
                    val message = buildString {
                        append("已新建独立演示副本「${outcome.createdTitle}」")
                        outcome.replacedDemoProjectId?.let { append("，核对演示标识并确认后覆盖旧演示工程 #$it") }
                        outcome.refusedUserProjectId?.let {
                            append("；目标 #$it 不是演示工程（同名用户工程），已拒绝删除并原样保留")
                        }
                        append("。")
                    }
                    _demoQuickStartNotice.value = message
                    _planSummaryNote.value = message
                }
                else -> _demoQuickStartNotice.value = "未创建演示副本：没有可重置的目标。"
            }
        } catch (e: Exception) {
            val message = "演示副本创建失败：${e.message ?: "请稍后重试"}；旧演示与用户工程均未改动，本次临时文件已清理。"
            _demoQuickStartNotice.value = message
            _feedbackMessage.value = message
        } finally {
            _isDemoResetting.value = false
        }
    }
}

/**
 * 拒绝相机权限 / 不想补拍时的可恢复路径：用已有示例候选画面替换口述主片画面（只换画面，保留原声）。
 *
 * - 先按现有端侧启发式扫描补充片（与进入剪辑台自动扫描同一口径），未扫描成功不保存，避免导出时才被门禁拦住；
 * - 通过现有 [savePictureReplacementDraft] 校验 / 保存 / 记录一次可撤销步骤；
 * - 不修改原片、字幕、裁剪与成片时长；保存后第 3 步自动完成并前进到第 4 步「核对导出」。
 */
fun MainViewModel.applyDemoFallbackPictureReplacement() {
    if (_isDemoFallbackApplying.value) return
    viewModelScope.launch {
        _isDemoFallbackApplying.value = true
        try {
            val project = activeProject.value ?: run {
                _demoQuickStartNotice.value = "当前未选中工程，无法使用示例画面替换。"
                return@launch
            }
            if (!project.isDemoData) {
                _demoQuickStartNotice.value = "当前工程不是演示工程，不会用示例画面替换真实项目。"
                return@launch
            }
            val clips = activeClips.value
            val draft = DemoFallbackPlanner.draft(project.id, clips) ?: run {
                _demoQuickStartNotice.value = "未找到口述主片或示例候选画面，请重置演示副本后重试。"
                return@launch
            }
            if (_vlmConfig.value.sensitiveRedactionEnabled) {
                withContext(Dispatchers.IO) { scanQuoteCandidateRedaction(draft.supplementClipId) }
                val freshSupplement = repository.getClip(draft.supplementClipId)
                val info = SensitiveRedactionRules.decodeScanInfo(freshSupplement?.sensitiveScanJson)
                if (info?.isScanned != true || info.noFrame || info.sampledFrames <= 0) {
                    _demoQuickStartNotice.value =
                        "示例画面尚未完成脱敏扫描（${info?.engineLabel ?: "无结果"}）；本次未保存换画面，请稍后重试或到剪辑台扫描。"
                    return@launch
                }
            }
            val result = savePictureReplacementDraft(draft)
            if (!result.valid) {
                _demoQuickStartNotice.value =
                    "换画面未保存：${result.issues.firstOrNull()?.message ?: "校验未通过"}；原片与工程未改动。"
                return@launch
            }
            val resolved = currentResolvedPictureReplacements().firstOrNull {
                it.association.projectId == project.id && it.mainClipId == draft.mainClipId
            }
            if (resolved != null && !resolved.isExportable) {
                _demoQuickStartNotice.value =
                    "已保存换画面，但补充画面未通过脱敏校验：${resolved.issues.firstOrNull()?.message ?: "导出前需完成扫描"}。"
                return@launch
            }
            val now = System.currentTimeMillis()
            updateDemoQuickStart { state ->
                if (state.demoProjectId != project.id) return@updateDemoQuickStart state
                val marked = state.copy(fallbackApplied = true)
                val completed = DemoQuickStartMachine.complete(marked, DemoQuickStartStep.FIX, now, advance = true)
                if (completed.step == DemoQuickStartStep.EXPORT) completed
                else DemoQuickStartMachine.complete(marked, DemoQuickStartStep.FIX, now, advance = false)
            }
            _demoQuickStartNotice.value =
                "已用示例画面「${DemoProjectFactory.CANDIDATE_CLIP_LABEL.removePrefix("演示 · ")}」替换口述镜头画面：" +
                    "主片原声、字幕与成片时长不变；可在剪辑台一键返回原画面或撤销一次。"
        } catch (e: Exception) {
            _demoQuickStartNotice.value = "换画面失败：${e.message ?: "请稍后重试"}；原片与工程未改动。"
        } finally {
            _isDemoFallbackApplying.value = false
        }
    }
}
