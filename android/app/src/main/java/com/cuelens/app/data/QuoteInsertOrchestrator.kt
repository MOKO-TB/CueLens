package com.cuelens.app.data

import com.cuelens.app.history.TimelineStepExtras
import com.cuelens.app.model.ClipEditSnapshot
import com.cuelens.app.quote.QuoteCueRewrite
import com.cuelens.app.quote.QuoteInsertPlan
import com.cuelens.app.quote.QuotePictureAssociation
import com.cuelens.app.quote.QuotePictureEngine
import com.cuelens.app.quote.QuoteRejection
import kotlinx.coroutines.CancellationException

/** 任务卡 04 · 采用补充画面的原子结果。 */
internal sealed interface QuoteInsertOutcome {
    data class Applied(
        val plan: QuoteInsertPlan,
        val before: List<ClipEntity>,
        val after: List<ClipEntity>,
        val createdClips: List<ClipEntity>,
        val createdClipCues: List<SubtitleCueEntity>,
        val cueRewrite: QuoteCueRewrite?,
        val association: QuotePictureAssociation,
        val incrementMs: Long
    ) : QuoteInsertOutcome

    data class Rejected(val rejection: QuoteRejection) : QuoteInsertOutcome
    data class Failed(val reason: String) : QuoteInsertOutcome
}

/** 任务卡 04 · 撤销 / 重做 / 历史跳转的数据库结果（关联存储由仓库层在同一互斥锁内同步）。 */
internal sealed interface QuoteHistoryRestoreOutcome {
    data class Restored(
        val deletedClipIds: List<Long>,
        val recreatedClipIds: List<Long>,
        val cueClipIds: List<Long>,
        val savedAssociations: List<QuotePictureAssociation>,
        val removedAssociationIds: List<String>
    ) : QuoteHistoryRestoreOutcome

    data class Failed(val reason: String) : QuoteHistoryRestoreOutcome
}

/**
 * 任务卡 04 · 受保护的写入编排（纯 Kotlin，仅依赖 [EditCommitStore] 与 [QuotePictureEngine]，可 JVM 单测）。
 *
 * 1. [applyQuoteInsertAtomically]：一个数据库事务内完成「校验 → 句尾安全分割原话片段 → 新增候选裁剪引用 →
 *    字幕 / 脱敏 / 速度等保护 → 排序更新」；任一步失败整体回滚，时间线保持原样。
 * 2. [restoreHistoryState]：把一次历史步骤撤销 / 重做 / 跳转落到数据库：删除该撤销的新建片段（只删库记录，
 *    不触碰源文件）、按原 id 重建被重做的新建片段、恢复既有片段快照与字幕、最后返回应增删的 07 关联。
 */
internal object QuoteInsertOrchestrator {

    private sealed interface InsertTxOutcome {
        data class Applied(
            val plan: QuoteInsertPlan,
            val before: List<ClipEntity>,
            val after: List<ClipEntity>,
            val createdClips: List<ClipEntity>,
            val createdClipCues: List<SubtitleCueEntity>,
            val cueRewrite: QuoteCueRewrite?,
            val referenceId: Long
        ) : InsertTxOutcome

        data class Rejected(val rejection: QuoteRejection) : InsertTxOutcome
    }

    suspend fun applyQuoteInsertAtomically(
        store: EditCommitStore,
        draft: com.cuelens.app.quote.QuoteInsertDraft,
        nowMs: Long,
        fileReadable: (String) -> Boolean
    ): QuoteInsertOutcome {
        val tx: InsertTxOutcome = try {
            store.transaction {
                val project = store.getProject(draft.projectId)
                val clips = store.getClips(draft.projectId)
                val cues = store.getSubtitleCues(draft.projectId)
                val validation = QuotePictureEngine.validateDraft(
                    draft = draft,
                    requestedProjectId = draft.projectId,
                    project = project,
                    allClips = clips,
                    allCues = cues,
                    fileReadable = fileReadable
                )
                if (validation is QuotePictureEngine.QuoteValidation.Invalid) {
                    return@transaction InsertTxOutcome.Rejected(validation.rejection)
                }
                val plan = (validation as QuotePictureEngine.QuoteValidation.Valid).plan
                val before = clips.sortedWith(compareBy({ it.timelineOrder }, { it.id }))

                // 1) 既有片段：排序变化 + 句尾分割后的原话前半段
                if (plan.existingUpdates.isNotEmpty()) store.updateClips(plan.existingUpdates)

                // 2) 分割后半段 + 新增裁剪引用（顺序：原话前半段 → 新增引用 → 原话后半段）
                var rightId: Long? = null
                plan.sourceRight?.let { right ->
                    val newRightId = store.insertClip(right)
                    rightId = newRightId
                    store.replaceSubtitleCuesForClip(
                        projectId = draft.projectId,
                        clipId = newRightId,
                        cues = plan.sourceRightCues.map { it.copy(id = 0L, projectId = draft.projectId, clipId = newRightId) }
                    )
                }
                val referenceId = store.insertClip(plan.newReference)
                store.replaceSubtitleCuesForClip(
                    projectId = draft.projectId,
                    clipId = referenceId,
                    cues = plan.newReferenceCues.map { it.copy(id = 0L, projectId = draft.projectId, clipId = referenceId) }
                )

                // 3) 原话片段字幕按分割点重排（左半段留在原片段，右半段随新片段）
                if (plan.splitMs != null) {
                    store.replaceSubtitleCuesForClip(
                        projectId = draft.projectId,
                        clipId = draft.quoteClipId,
                        cues = plan.sourceCuesAfterLeft.map {
                            it.copy(id = 0L, projectId = draft.projectId, clipId = draft.quoteClipId)
                        }
                    )
                }
                store.touchProject(draft.projectId, nowMs)

                val after = store.getClips(draft.projectId).sortedWith(compareBy({ it.timelineOrder }, { it.id }))
                val createdIds = listOfNotNull(rightId, referenceId)
                val createdClips = createdIds.mapNotNull { id -> after.firstOrNull { it.id == id } }
                val allCuesAfter = store.getSubtitleCues(draft.projectId)
                val createdClipCues = allCuesAfter.filter { it.clipId in createdIds }
                val cueRewrite = if (plan.splitMs != null) {
                    QuoteCueRewrite(
                        clipId = draft.quoteClipId,
                        before = plan.sourceCuesBefore,
                        after = allCuesAfter.filter { it.clipId == draft.quoteClipId }
                    )
                } else {
                    null
                }
                InsertTxOutcome.Applied(
                    plan = plan,
                    before = before,
                    after = after,
                    createdClips = createdClips,
                    createdClipCues = createdClipCues,
                    cueRewrite = cueRewrite,
                    referenceId = referenceId
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return QuoteInsertOutcome.Failed(e.message ?: "quote_insert_tx_failed")
        }
        return when (tx) {
            is InsertTxOutcome.Rejected -> QuoteInsertOutcome.Rejected(tx.rejection)
            is InsertTxOutcome.Applied -> QuoteInsertOutcome.Applied(
                plan = tx.plan,
                before = tx.before,
                after = tx.after,
                createdClips = tx.createdClips,
                createdClipCues = tx.createdClipCues,
                cueRewrite = tx.cueRewrite,
                association = QuotePictureEngine.buildAssociation(tx.plan, tx.referenceId, nowMs),
                incrementMs = tx.plan.incrementMs
            )
        }
    }

    // ------------------------------------------------------------------
    // 撤销 / 重做 / 历史跳转
    // ------------------------------------------------------------------

    private sealed interface RestoreTxOutcome {
        data object NoProject : RestoreTxOutcome
        data class Done(
            val deletedClipIds: List<Long>,
            val recreatedClipIds: List<Long>,
            val cueClipIds: List<Long>,
            val savedAssociations: List<QuotePictureAssociation>,
            val removedAssociationIds: List<String>
        ) : RestoreTxOutcome
    }

    /**
     * @param snapshots 目标历史状态（撤销取 before、重做取 after、跳转取目标状态）
     * @param appliedExtras 目标状态下仍生效步骤的附带载荷（按记录顺序）
     * @param revertedExtras 目标状态下已撤销步骤的附带载荷（按记录顺序）
     */
    suspend fun restoreHistoryState(
        store: EditCommitStore,
        projectId: Long,
        snapshots: List<ClipEditSnapshot>,
        appliedExtras: List<TimelineStepExtras>,
        revertedExtras: List<TimelineStepExtras>,
        nowMs: Long
    ): QuoteHistoryRestoreOutcome {
        val tx: RestoreTxOutcome = try {
            store.transaction {
                if (store.getProject(projectId) == null) return@transaction RestoreTxOutcome.NoProject

                // 1) 目标状态下应存在 / 不应存在的「历史新建片段」
                val keepCreated = LinkedHashMap<Long, Pair<ClipEntity, List<SubtitleCueEntity>>>()
                appliedExtras.forEach { extras ->
                    extras.createdClips.forEach { clip ->
                        keepCreated[clip.id] = clip to extras.createdClipCues.filter { it.clipId == clip.id }
                    }
                }
                val removeIds = revertedExtras.flatMap { it.createdClips }.map { it.id }
                    .filter { it !in keepCreated.keys }.distinct()

                val existingBefore = store.getClips(projectId)
                val existingIds = existingBefore.map { it.id }.toSet()
                val deleted = mutableListOf<Long>()
                removeIds.forEach { id ->
                    if (id in existingIds) {
                        // 只删库记录与字幕，不触碰任何媒体文件（共享源文件由引用关系保护）
                        store.replaceSubtitleCuesForClip(projectId, id, emptyList())
                        store.deleteClip(id)
                        deleted += id
                    }
                }

                // 2) 重做：按原 id 重建缺失的新建片段与字幕
                val currentBefore = store.getClips(projectId)
                val presentIds = currentBefore.map { it.id }.toMutableSet()
                val recreated = mutableListOf<Long>()
                keepCreated.values.forEach { (clip, cues) ->
                    if (clip.id !in presentIds) {
                        store.insertClip(clip.copy(projectId = projectId))
                        store.replaceSubtitleCuesForClip(
                            projectId = projectId,
                            clipId = clip.id,
                            cues = cues.map { it.copy(id = 0L, projectId = projectId, clipId = clip.id) }
                        )
                        presentIds += clip.id
                        recreated += clip.id
                    }
                }

                // 3) 既有片段快照字段恢复（与原 restoreSnapshots 同一口径）
                val current = store.getClips(projectId)
                val snapMap = snapshots.associateBy { it.clipId }
                val restored = current.map { clip ->
                    val snap = snapMap[clip.id]
                    if (snap == null) {
                        clip
                    } else {
                        clip.copy(
                            timelineOrder = snap.timelineOrder,
                            includeInEdit = snap.includeInEdit,
                            trimStartMs = snap.trimStartMs,
                            trimEndMs = snap.trimEndMs,
                            selectionReason = snap.selectionReason,
                            subtitleDraft = snap.subtitleDraft,
                            subtitleEn = snap.subtitleEn,
                            voiceoverText = snap.voiceoverText,
                            voiceoverPath = snap.voiceoverPath,
                            speed = snap.speed,
                            transitionType = snap.transitionType,
                            volumeGain = snap.volumeGain
                        )
                    }
                }
                val updates = restored.filterIndexed { index, clip -> clip != current[index] }
                if (updates.isNotEmpty()) store.updateClips(updates)

                // 4) 被历史步骤改写的既有片段字幕：已生效步骤取最后 after，否则取最早 reverted before
                val appliedRewrites = LinkedHashMap<Long, QuoteCueRewrite>()
                appliedExtras.forEach { extras -> extras.cueRewrites.forEach { appliedRewrites[it.clipId] = it } }
                val revertedRewrites = LinkedHashMap<Long, QuoteCueRewrite>()
                revertedExtras.forEach { extras ->
                    extras.cueRewrites.forEach { if (it.clipId !in revertedRewrites) revertedRewrites[it.clipId] = it }
                }
                val cueTargets = LinkedHashMap<Long, List<SubtitleCueEntity>>()
                appliedRewrites.forEach { (clipId, rewrite) -> cueTargets[clipId] = rewrite.after }
                revertedRewrites.forEach { (clipId, rewrite) -> if (clipId !in cueTargets) cueTargets[clipId] = rewrite.before }

                val existingCuesByClip = store.getSubtitleCues(projectId).groupBy { it.clipId }
                val cueChanged = mutableListOf<Long>()
                cueTargets.forEach { (clipId, target) ->
                    if (clipId !in presentIds) return@forEach
                    val normalizedTarget = target
                        .filter { it.textZh.isNotBlank() || it.textEn.isNotBlank() }
                        .map { it.copy(id = 0L, projectId = projectId, clipId = clipId) }
                    if (!sameCueContent(existingCuesByClip[clipId].orEmpty(), normalizedTarget)) {
                        store.replaceSubtitleCuesForClip(projectId, clipId, normalizedTarget)
                        cueChanged += clipId
                    }
                }

                if (deleted.isNotEmpty() || recreated.isNotEmpty() || updates.isNotEmpty() || cueChanged.isNotEmpty()) {
                    store.touchProject(projectId, nowMs)
                }

                // 5) 原话↔候选关联：生效步骤保存，被撤销步骤移除
                val saved = LinkedHashMap<String, QuotePictureAssociation>()
                appliedExtras.forEach { extras -> extras.quoteAssociations.forEach { saved[it.associationId] = it } }
                val revertedIds = LinkedHashSet<String>()
                revertedExtras.forEach { extras -> extras.quoteAssociations.forEach { revertedIds += it.associationId } }
                revertedIds.removeAll(saved.keys)

                RestoreTxOutcome.Done(
                    deletedClipIds = deleted,
                    recreatedClipIds = recreated,
                    cueClipIds = cueChanged,
                    savedAssociations = saved.values.toList(),
                    removedAssociationIds = revertedIds.toList()
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return QuoteHistoryRestoreOutcome.Failed(e.message ?: "quote_history_restore_failed")
        }
        return when (tx) {
            RestoreTxOutcome.NoProject -> QuoteHistoryRestoreOutcome.Restored(
                deletedClipIds = emptyList(),
                recreatedClipIds = emptyList(),
                cueClipIds = emptyList(),
                savedAssociations = emptyList(),
                removedAssociationIds = emptyList()
            )
            is RestoreTxOutcome.Done -> QuoteHistoryRestoreOutcome.Restored(
                deletedClipIds = tx.deletedClipIds,
                recreatedClipIds = tx.recreatedClipIds,
                cueClipIds = tx.cueClipIds,
                savedAssociations = tx.savedAssociations,
                removedAssociationIds = tx.removedAssociationIds
            )
        }
    }

    private fun sameCueContent(a: List<SubtitleCueEntity>, b: List<SubtitleCueEntity>): Boolean {
        if (a.size != b.size) return false
        val sa = a.sortedWith(compareBy({ it.startMs }, { it.endMs }, { it.textZh }, { it.textEn }))
        val sb = b.sortedWith(compareBy({ it.startMs }, { it.endMs }, { it.textZh }, { it.textEn }))
        return sa.indices.all { i ->
            sa[i].startMs == sb[i].startMs && sa[i].endMs == sb[i].endMs &&
                sa[i].textZh == sb[i].textZh && sa[i].textEn == sb[i].textEn
        }
    }
}
