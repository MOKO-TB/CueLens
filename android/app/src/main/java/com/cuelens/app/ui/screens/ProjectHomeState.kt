package com.cuelens.app.ui.screens

import com.cuelens.app.data.ProjectEntity
import com.cuelens.app.model.ExportStatus
import com.cuelens.app.model.PostShootGapReport
import com.cuelens.app.model.SceneTemplate
import com.cuelens.app.ui.CueTab
import java.io.File

internal enum class HomeProjectAction { RESUME, OPEN, CONFIRM_SWITCH, BUSY }

internal fun projectAction(
    activeId: Long?,
    targetId: Long,
    busy: Boolean,
    hasUndoHistory: Boolean
): HomeProjectAction = when {
    activeId == targetId -> HomeProjectAction.RESUME
    activeId == null -> HomeProjectAction.OPEN
    busy -> HomeProjectAction.BUSY
    hasUndoHistory -> HomeProjectAction.CONFIRM_SWITCH
    else -> HomeProjectAction.OPEN
}

internal enum class HomeDestination { EDIT, CHECKLIST, ALBUM }

internal data class HomeHint(val message: String, val destination: HomeDestination, val warning: Boolean = false)

internal fun projectHint(
    projectId: Long,
    report: PostShootGapReport?,
    export: ExportStatus,
    blocked: Int,
    missing: Int,
    pendingTake: Boolean
): HomeHint? {
    val shots = report?.takeIf { it.projectId == projectId && it.totalSlots > 0 }
    return when {
        export is ExportStatus.Running ->
            HomeHint("正在导出 ${export.progressPercent.coerceIn(0, 100)}% · 查看进度", HomeDestination.EDIT)
        export is ExportStatus.Failed ->
            HomeHint("上次导出失败 · 查看原因", HomeDestination.EDIT, true)
        export is ExportStatus.Success && export.galleryError != null ->
            HomeHint("成片已生成 · 相册写入失败", HomeDestination.EDIT, true)
        missing > 0 -> HomeHint("${missing} 段素材不可读 · 检查素材", HomeDestination.ALBUM, true)
        blocked > 0 -> HomeHint("${blocked} 处换画面影响导出 · 去核对", HomeDestination.EDIT, true)
        pendingTake -> HomeHint("补拍已保存 · 回到剪辑确认", HomeDestination.EDIT)
        shots == null -> null
        shots.missingItems.isNotEmpty() ->
            HomeHint("${shots.missingItems.size} 镜待完善 · 查看清单", HomeDestination.CHECKLIST)
        shots.candidateSlots > 0 ->
            HomeHint("${shots.candidateSlots} 镜待确认 · 查看清单", HomeDestination.CHECKLIST)
        else -> HomeHint("必要镜头已齐 · 查看清单", HomeDestination.CHECKLIST)
    }
}

internal fun primaryTab(lastTab: CueTab?, clipCount: Int, hint: HomeHint?): CueTab = when {
    hint?.destination == HomeDestination.EDIT -> CueTab.EDIT
    clipCount == 0 -> CueTab.CAMERA
    lastTab == CueTab.CAMERA -> CueTab.CAMERA
    else -> CueTab.EDIT
}

internal fun projectTemplate(name: String): SceneTemplate =
    SceneTemplate.entries.firstOrNull { it.name == name || it.displayName == name } ?: SceneTemplate.CUSTOM

internal fun projectMatches(project: ProjectEntity, query: String): Boolean {
    val word = query.trim()
    return word.isEmpty() || project.title.contains(word, ignoreCase = true) ||
        projectTemplate(project.templateName).displayName.contains(word, ignoreCase = true)
}

// Clips in this app are local copies. Do not probe arbitrary content providers on the home screen.
internal fun unavailableFiles(paths: List<String>): Int = paths.distinct().count { path ->
    path.isBlank() || (File(path).isAbsolute && runCatching {
        val file = File(path)
        !file.isFile || file.length() == 0L || !file.canRead()
    }.getOrDefault(true))
}
