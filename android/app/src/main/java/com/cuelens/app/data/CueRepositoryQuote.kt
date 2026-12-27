package com.cuelens.app.data

import com.cuelens.app.history.TimelineStepExtras
import com.cuelens.app.model.ClipEditSnapshot
import com.cuelens.app.quote.QuoteInsertDraft
import com.cuelens.app.quote.QuotePictureAssociation
import kotlinx.coroutines.sync.withLock
import java.io.File

/**
 * 任务卡 04 · 仓库层入口：受保护的采用、撤销 / 重做 / 历史跳转、以及交给 07 复用的关联查询。
 * 事务与校验逻辑在 [QuoteInsertOrchestrator] / [QuotePictureEngine]（纯 Kotlin，可 JVM 单测）。
 */

/** 原子采用一条原话补充画面；成功后才写入 07 关联并递增原话片段的字幕编辑围栏。 */
internal suspend fun CueRepository.applyQuoteInsert(
    draft: QuoteInsertDraft,
    nowMs: Long = System.currentTimeMillis()
): QuoteInsertOutcome = editFenceMutex.withLock {
    val outcome = QuoteInsertOrchestrator.applyQuoteInsertAtomically(
        store = editCommitStore,
        draft = draft,
        nowMs = nowMs,
        fileReadable = { path ->
            val file = File(path)
            file.exists() && file.isFile && file.length() > 0L
        }
    )
    if (outcome is QuoteInsertOutcome.Applied) {
        quoteAssociationStore.save(outcome.association)
        outcome.cueRewrite?.let { rewrite ->
            val leftHasCue = rewrite.after.any { it.textZh.isNotBlank() || it.textEn.isNotBlank() }
            editFenceStore.bumpSubtitleEdit(draft.projectId, rewrite.clipId, cleared = !leftHasCue)
        }
    }
    outcome
}

/**
 * 撤销 / 重做 / 历史跳转的统一落库入口：
 * - [snapshots] 目标历史状态；[appliedExtras] 仍生效步骤的附带载荷；[revertedExtras] 已撤销步骤的附带载荷；
 * - 同一 [editFenceMutex] 内完成：数据库事务（删除 / 重建新建片段、恢复快照、恢复字幕）→ 字幕编辑围栏 → 关联存储同步。
 * - 只操作数据库记录与键值，不删除任何媒体文件（共享源文件保持安全）。
 */
internal suspend fun CueRepository.restoreTimelineHistoryState(
    projectId: Long,
    snapshots: List<ClipEditSnapshot>,
    appliedExtras: List<TimelineStepExtras>,
    revertedExtras: List<TimelineStepExtras>,
    nowMs: Long = System.currentTimeMillis()
): QuoteHistoryRestoreOutcome = editFenceMutex.withLock {
    val beforeClips = dao.getClipsForProject(projectId)
    val outcome = QuoteInsertOrchestrator.restoreHistoryState(
        store = editCommitStore,
        projectId = projectId,
        snapshots = snapshots,
        appliedExtras = appliedExtras,
        revertedExtras = revertedExtras,
        nowMs = nowMs
    )
    if (outcome is QuoteHistoryRestoreOutcome.Restored) {
        val afterById = dao.getClipsForProject(projectId).associateBy { it.id }
        // 与既有 restoreSnapshots 一致：撤销 / 重做若改动了字幕草稿，同样视为用户编辑，令在途自动听写降级为建议。
        beforeClips.forEach { old ->
            val now = afterById[old.id] ?: return@forEach
            if (old.subtitleDraft != now.subtitleDraft || old.subtitleEn != now.subtitleEn) {
                editFenceStore.bumpSubtitleEdit(
                    projectId = projectId,
                    clipId = old.id,
                    cleared = now.subtitleDraft.isBlank() && now.subtitleEn.isBlank()
                )
            }
        }
        if (outcome.removedAssociationIds.isNotEmpty()) {
            quoteAssociationStore.removeByIds(outcome.removedAssociationIds)
        }
        outcome.deletedClipIds.forEach { deletedId -> quoteAssociationStore.removeForClip(projectId, deletedId) }
        if (outcome.savedAssociations.isNotEmpty()) {
            quoteAssociationStore.saveAll(outcome.savedAssociations)
        }
        // 任务卡 07：换画面关联随撤销 / 重做 / 历史跳转恢复到目标步骤对应的整组状态。
        val pictureTarget = resolvePictureReplacementHistoryTarget(appliedExtras, revertedExtras)
        if (pictureTarget != null) {
            pictureReplacementStore.replaceProject(projectId, pictureTarget)
        }
    }
    outcome
}

/**
 * 任务卡 07：根据生效步骤 / 被撤销步骤的载荷，计算历史目标状态下该项目应有的换画面关联列表。
 * 返回 null 表示本批步骤完全不涉及换画面（不改动现有存储）。
 */
internal fun resolvePictureReplacementHistoryTarget(
    appliedExtras: List<TimelineStepExtras>,
    revertedExtras: List<TimelineStepExtras>
): List<com.cuelens.app.replace.PictureReplacementAssociation>? {
    val appliedPicture = appliedExtras.filter { it.hasPictureReplacementState() }
    if (appliedPicture.isNotEmpty()) return appliedPicture.last().pictureReplacementsAfter
    val revertedPicture = revertedExtras.filter { it.hasPictureReplacementState() }
    if (revertedPicture.isNotEmpty()) return revertedPicture.first().pictureReplacementsBefore
    return null
}

/** 任务卡 07 复用：某项目全部「原话 ↔ 补充画面」关联（按建立时间顺序）。 */
internal fun CueRepository.quoteAssociations(projectId: Long): List<QuotePictureAssociation> =
    quoteAssociationStore.list(projectId)

/** 任务卡 07 复用：某条已入剪片段若是原话补充画面，返回对应关联。 */
internal fun CueRepository.findQuoteAssociationForClip(clipId: Long): QuotePictureAssociation? =
    quoteAssociationStore.findForInsertedClip(clipId)

/** 补拍返回并确认插入后补记关联（不触碰时间线数据）。 */
internal suspend fun CueRepository.saveQuoteAssociation(association: QuotePictureAssociation) {
    quoteAssociationStore.save(association)
}
