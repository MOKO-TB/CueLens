package com.cuelens.app.data

import com.cuelens.app.replace.PictureReplacementAssociation
import com.cuelens.app.replace.PictureReplacementStore

/**
 * 任务卡 07 · 仓库层入口：换画面关联（`cuelens_settings → picture_replacements_v1`）。
 * 只读写关联元数据，不触碰任何媒体文件、不改 Room schema。
 */
internal fun CueRepository.pictureReplacements(projectId: Long): List<PictureReplacementAssociation> =
    pictureReplacementStore.list(projectId)

internal fun CueRepository.findPictureReplacement(associationId: String): PictureReplacementAssociation? =
    pictureReplacementStore.all().firstOrNull { it.associationId == associationId }

internal fun CueRepository.savePictureReplacement(association: PictureReplacementAssociation) {
    pictureReplacementStore.save(association)
}

internal fun CueRepository.removePictureReplacement(projectId: Long, associationId: String): Boolean {
    val before = pictureReplacementStore.list(projectId)
    val after = before.filterNot { it.associationId == associationId }
    if (after.size == before.size) return false
    pictureReplacementStore.replaceProject(projectId, after)
    return true
}

internal fun CueRepository.replacePictureReplacements(projectId: Long, associations: List<PictureReplacementAssociation>) {
    pictureReplacementStore.replaceProject(projectId, associations)
}

internal fun CueRepository.pictureReplacementStoreOrNull(): PictureReplacementStore? = pictureReplacementStore
