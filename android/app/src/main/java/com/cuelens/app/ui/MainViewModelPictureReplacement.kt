package com.cuelens.app.ui

import com.cuelens.app.data.pictureReplacements
import com.cuelens.app.data.removePictureReplacement
import com.cuelens.app.data.savePictureReplacement
import com.cuelens.app.history.TimelineStepExtras
import com.cuelens.app.replace.PictureReplacementDraft
import com.cuelens.app.replace.PictureReplacementEngine
import com.cuelens.app.replace.PictureReplacementValidation
import com.cuelens.app.replace.ResolvedPictureReplacement
import java.io.File

/**
 * 任务卡 07 · ViewModel 入口：试放页「只换画面，保留原声」的校验 / 保存 / 移除 / 返回原画面。
 *
 * - 校验与保存同步完成（SharedPreferences 同步 commit，数据量极小）；校验失败不改任何状态；
 * - 保存 / 移除都写入一次撤销步骤（[TimelineStepExtras.pictureReplacementsBefore/After]），撤销与重做可精确恢复关联整组状态；
 * - 不修改片段裁剪 / 字幕 / 脱敏 / 源文件，也不增加成片时长。
 */
private fun MainViewModel.mediaReadable(path: String): Boolean {
    if (path.isBlank()) return false
    val f = File(path)
    return f.exists() && f.isFile && f.length() > 0L
}

/** 试放页实时校验（不改状态）；[existing] 由仓库读取当前关联。 */
fun MainViewModel.validatePictureReplacementDraft(draft: PictureReplacementDraft): PictureReplacementValidation {
    val projectId = _activeProjectId.value ?: return PictureReplacementValidation(
        valid = false,
        issues = listOf(com.cuelens.app.replace.ReplacementIssue(com.cuelens.app.replace.ReplacementIssueCode.PROJECT_MISSING, "当前未打开工程，无法换画面。"))
    )
    val existing = repository.pictureReplacements(projectId)
    return PictureReplacementEngine.validateDraft(
        draft = draft,
        clips = activeClips.value,
        existing = existing,
        fileExists = { mediaReadable(it) },
        sensitiveRedactionEnabled = _vlmConfig.value.sensitiveRedactionEnabled
    )
}

/**
 * 确认「只换画面，保留原声」：重新校验 → 保存关联 → 记录一次可撤销步骤 → 刷新共享映射。
 * 返回校验结果（[PictureReplacementValidation.valid] 为 false 时不会写入）。
 */
fun MainViewModel.savePictureReplacementDraft(draft: PictureReplacementDraft): PictureReplacementValidation {
    val projectId = _activeProjectId.value
    if (projectId == null || projectId != draft.projectId) {
        return PictureReplacementValidation(
            valid = false,
            issues = listOf(com.cuelens.app.replace.ReplacementIssue(com.cuelens.app.replace.ReplacementIssueCode.PROJECT_MISSING, "工程已切换，请重新打开试放页后再试。"))
        )
    }
    val before = repository.pictureReplacements(projectId)
    val clipsNow = activeClips.value
    val validation = PictureReplacementEngine.validateDraft(
        draft = draft,
        clips = clipsNow,
        existing = before,
        fileExists = { mediaReadable(it) },
        sensitiveRedactionEnabled = _vlmConfig.value.sensitiveRedactionEnabled
    )
    if (!validation.valid) {
        _pictureReplacementMessage.value = validation.issues.firstOrNull()?.message ?: "当前换画面草稿不能保存"
        return validation
    }
    val now = System.currentTimeMillis()
    val assoc = PictureReplacementEngine.associationFromDraft(
        draft = draft,
        nowMs = now,
        existingById = before.associateBy { it.associationId }
    )
    val after = before.filterNot { it.associationId == assoc.associationId } + assoc
    return try {
        repository.savePictureReplacement(assoc)
        val snapshots = snapshotClipsForVersion(clipsNow)
        pushUndoSnapshots(
            snapshots = snapshots,
            label = "只换画面（保留原声）",
            afterSnapshots = snapshots,
            extras = TimelineStepExtras(
                pictureReplacementsBefore = before,
                pictureReplacementsAfter = after
            )
        )
        bumpPictureReplacements()
        val mainClip = clipsNow.firstOrNull { it.id == draft.mainClipId }
        val targetPlay = validation.targetPlayMs
        val msg = "已保存「只换画面，保留原声」：主片片段 #${draft.mainClipId} 源 ${PictureReplacementEngine.fmt(draft.targetStartMs)}–${PictureReplacementEngine.fmt(draft.targetEndMs)}" +
            "（成片 ${PictureReplacementEngine.fmt(targetPlay)} 秒画面）换为补充画面并静音；主片原声、字幕与成片总时长不变，可一键返回原画面或撤销一次。"
        _pictureReplacementMessage.value = msg
        _planSummaryNote.value = msg
        validation
    } catch (e: Exception) {
        _pictureReplacementMessage.value = "保存换画面失败：${e.message ?: "未知错误"}（工程未改动）"
        PictureReplacementValidation(
            valid = false,
            issues = listOf(com.cuelens.app.replace.ReplacementIssue(com.cuelens.app.replace.ReplacementIssueCode.UNREADABLE, "保存换画面失败，请重试。"))
        )
    }
}

/** 移除 / 一键返回原画面：只删关联记录并记录一次可撤销步骤，不改片段、不改媒体文件。 */
fun MainViewModel.removePictureReplacement(associationId: String, label: String = "返回原画面（移除换画面）"): Boolean {
    val projectId = _activeProjectId.value ?: return false
    val before = repository.pictureReplacements(projectId)
    val removed = before.firstOrNull { it.associationId == associationId } ?: return false
    val after = before.filterNot { it.associationId == associationId }
    return try {
        repository.removePictureReplacement(projectId, associationId)
        val snapshots = snapshotClipsForVersion(activeClips.value)
        pushUndoSnapshots(
            snapshots = snapshots,
            label = label,
            afterSnapshots = snapshots,
            extras = TimelineStepExtras(
                pictureReplacementsBefore = before,
                pictureReplacementsAfter = after
            )
        )
        bumpPictureReplacements()
        val msg = "$label：已恢复为原片画面（原声与字幕不变）；关联已移除，可撤销一次恢复。"
        _pictureReplacementMessage.value = msg
        _planSummaryNote.value = msg
        true
    } catch (e: Exception) {
        _pictureReplacementMessage.value = "移除换画面失败：${e.message ?: "未知错误"}"
        false
    }
}

/** 「失效关联：重选」：先移除失效关联（保留在撤销步骤里），返回主片 id 供界面重新打开「从原话找画面」试放页。 */
fun MainViewModel.reselectPictureReplacement(associationId: String): Long? {
    val projectId = _activeProjectId.value ?: return null
    val assoc = repository.pictureReplacements(projectId).firstOrNull { it.associationId == associationId } ?: return null
    removePictureReplacement(associationId, label = "重选换画面（先移除失效关联）")
    return assoc.mainClipId
}

/** 导出 / 发布前检查共用的即时解析（不依赖懒加载 StateFlow 是否已订阅）。 */
internal fun MainViewModel.currentResolvedPictureReplacements(): List<ResolvedPictureReplacement> {
    val project = activeProject.value ?: return emptyList()
    return PictureReplacementEngine.resolveAll(
        projectId = project.id,
        clips = activeClips.value,
        associations = repository.pictureReplacements(project.id),
        fileExists = { mediaReadable(it) },
        sensitiveRedactionEnabled = _vlmConfig.value.sensitiveRedactionEnabled
    )
}

/** 导出前统一门禁：返回阻止导出的中文原因（空列表 = 可以导出）。 */
internal fun MainViewModel.pictureReplacementExportBlockers(): List<String> =
    PictureReplacementEngine.exportBlockingIssues(currentResolvedPictureReplacements())

fun MainViewModel.dismissPictureReplacementMessage() {
    _pictureReplacementMessage.value = null
}
