package com.cuelens.app.history

import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.SubtitleCueEntity
import com.cuelens.app.quote.QuoteCueRewrite
import com.cuelens.app.quote.QuotePictureAssociation
import com.cuelens.app.replace.PictureReplacementAssociation

/**
 * 任务卡 04 · 时间线撤销 / 重做步骤的附带载荷。
 *
 * 既有撤销只恢复「原本就存在的片段」的快照字段；本载荷让「新增片段」的步骤也能一次撤销 / 重做：
 * - [createdClips] / [createdClipCues]：该步骤新建的片段与字幕（撤销时删除、重做时按原 id 重建）；
 * - [cueRewrites]：既有片段被改写的字幕（撤销恢复 before、重做写回 after）；
 * - [quoteAssociations]：该步骤建立的原话↔候选关联（撤销移除、重做恢复，供 07 复用）。
 * - [pictureReplacementsBefore] / [pictureReplacementsAfter]：任务卡 07 的「只换画面，保留原声」关联在整个步骤前后的
 *   完整列表（新建 / 移除 / 返回原画面都按整组状态恢复，撤销与重做都能精确回到对应版本）。
 *
 * 既有调用方不传载荷（空）时，撤销 / 重做行为与之前完全一致。
 */
data class TimelineStepExtras(
    val createdClips: List<ClipEntity> = emptyList(),
    val createdClipCues: List<SubtitleCueEntity> = emptyList(),
    val cueRewrites: List<QuoteCueRewrite> = emptyList(),
    val quoteAssociations: List<QuotePictureAssociation> = emptyList(),
    val pictureReplacementsBefore: List<PictureReplacementAssociation> = emptyList(),
    val pictureReplacementsAfter: List<PictureReplacementAssociation> = emptyList()
) {
    fun isEmpty(): Boolean =
        createdClips.isEmpty() && createdClipCues.isEmpty() && cueRewrites.isEmpty() && quoteAssociations.isEmpty() &&
            pictureReplacementsBefore == pictureReplacementsAfter

    fun hasPictureReplacementState(): Boolean =
        pictureReplacementsBefore.isNotEmpty() || pictureReplacementsAfter.isNotEmpty()
}
