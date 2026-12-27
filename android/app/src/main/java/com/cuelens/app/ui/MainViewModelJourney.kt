package com.cuelens.app.ui

import com.cuelens.app.data.ProjectEntity
import com.cuelens.app.data.quoteAssociations
import com.cuelens.app.journey.CreatorJourneyExtras
import com.cuelens.app.journey.PendingReshootEvidence
import com.cuelens.app.journey.QuoteAssociationEvidence
import com.cuelens.app.quote.QuotePictureAssociation
import com.cuelens.app.reshoot.ReshootInsertSlot

/**
 * R17 · 创作过程展示的只读补充证据：读取既有 `cuelens_settings` 中已持久化的
 * 「待预览补拍待办」与「原话 ↔ 已采用补充画面关联」，不写入、不清理、不触发任何网络请求。
 * 读取失败时返回空（界面显示「暂无记录」）。
 */
internal fun MainViewModel.readCreatorJourneyExtras(project: ProjectEntity?): CreatorJourneyExtras {
    val projectId = project?.id ?: return CreatorJourneyExtras()
    val pending = runCatching { repository.findPendingReshoot(projectId) }.getOrNull()
    val associations = runCatching { repository.quoteAssociations(projectId) }.getOrNull().orEmpty()
    return CreatorJourneyExtras(
        pendingReshoot = pending?.let { record ->
            PendingReshootEvidence(
                taskId = record.taskId,
                title = record.title,
                slotId = record.slotId,
                replaceClipId = record.replaceId,
                candidateClipId = record.candidateClipId,
                previousClipId = record.previousId,
                nextClipId = record.nextId,
                anchorKind = record.insertSlot?.encode(),
                anchorClipId = (record.insertSlot as? ReshootInsertSlot.AfterClip)?.clipId,
                createdAtMs = record.createdAtMs,
                updatedAtMs = record.updatedAtMs,
                quoteKey = record.quote?.quoteKey,
                quoteClipId = record.quote?.quoteClipId,
                quoteCueId = record.quote?.quoteCueId,
                quoteSourceStartMs = record.quote?.quoteSourceStartMs,
                quoteSourceEndMs = record.quote?.quoteSourceEndMs,
                quoteText = record.quote?.quoteText.orEmpty()
            )
        },
        quoteAssociations = associations.map { it.toJourneyEvidence() }
    )
}

private fun QuotePictureAssociation.toJourneyEvidence(): QuoteAssociationEvidence = QuoteAssociationEvidence(
    associationId = associationId,
    quoteKey = quoteKey,
    quoteClipId = quoteClipId,
    quoteCueId = quoteCueId,
    quoteSourceStartMs = quoteSourceStartMs,
    quoteSourceEndMs = quoteSourceEndMs,
    quoteText = quoteDisplayText.ifBlank { quoteTextZh.ifBlank { quoteTextEn } },
    insertedClipId = insertedClipId,
    candidateClipId = candidateSourceClipId,
    insertedRangeStartMs = insertedRangeStartMs,
    insertedRangeEndMs = insertedRangeEndMs,
    durationIncrementMs = durationIncrementMs,
    createdAtMs = createdAtMs
)
