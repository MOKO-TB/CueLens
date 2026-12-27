package com.cuelens.app.data

import androidx.room.withTransaction

/**
 * 任务卡 01 · 编辑保护相关写入的最小存储接口。
 *
 * 生产实现 [RoomEditCommitStore] 把每个方法映射到 Room DAO；事务由 `RoomDatabase.withTransaction` 提供
 * （失败自动回滚）。纯 JVM 单测可以用内存实现或真实 SQLite（sqlite-jdbc）实现同一接口，直接驱动
 * [EditCommitOrchestrator] 中的生产编排代码，验证「媒体探测在事务外」「关联写入原子」「数据库级失败回滚」。
 */
internal interface EditCommitStore {
    suspend fun <T> transaction(block: suspend () -> T): T

    suspend fun getProject(projectId: Long): ProjectEntity?
    suspend fun getClip(clipId: Long): ClipEntity?
    suspend fun getClips(projectId: Long): List<ClipEntity>
    suspend fun getSlots(projectId: Long): List<ShotSlotEntity>
    suspend fun getSubtitleCues(projectId: Long): List<SubtitleCueEntity>
    suspend fun getFactChecks(projectId: Long): List<FactCheckEntity>

    suspend fun insertClip(clip: ClipEntity): Long
    suspend fun updateClip(clip: ClipEntity)
    suspend fun updateClips(clips: List<ClipEntity>)
    suspend fun updateSlot(slot: ShotSlotEntity)

    /** 任务卡 04：撤销「新增片段」步骤时删除新建片段行（只删库记录，不触碰源文件；字幕另行清理）。 */
    suspend fun deleteClip(clipId: Long)

    /** 原子替换某片段的全部字幕时间轴（清空同一事务完成，失败回滚后旧字幕仍在）。 */
    suspend fun replaceSubtitleCuesForClip(projectId: Long, clipId: Long, cues: List<SubtitleCueEntity>)

    /** 原子替换项目全部事实核对行（保留既有行 id 时写回同 id）。 */
    suspend fun replaceFactChecks(projectId: Long, rows: List<FactCheckEntity>)

    suspend fun updateProjectLedgerAndTouch(projectId: Long, ledgerJson: String, nowMs: Long)
    suspend fun touchProject(projectId: Long, nowMs: Long)

    /** 同项目内按文件路径查重，防止重复 Finalize 回调 / 连续点按产生重复片段。 */
    suspend fun findClipIdByFilePath(projectId: Long, filePath: String): Long?

    /** 后台波形按列 + 校验归属更新；只改波形列，素材不存在 / 项目不匹配时返回 false。 */
    suspend fun updateClipWaveformIfOwned(projectId: Long, clipId: Long, waveformJson: String): Boolean

    /** 后台视觉标签按列 + 校验归属更新；只改标签与向量列，不触碰用户可编辑字段。 */
    suspend fun updateClipVisualSemanticsIfOwned(
        projectId: Long,
        clipId: Long,
        tagsCsv: String,
        embeddingCsv: String
    ): Boolean
}

internal class RoomEditCommitStore(
    private val repository: CueRepository
) : EditCommitStore {
    private val dao get() = repository.dao

    override suspend fun <T> transaction(block: suspend () -> T): T =
        CueDatabase.getInstance(repository.appContext).withTransaction(block)

    override suspend fun getProject(projectId: Long): ProjectEntity? = dao.getProject(projectId)

    override suspend fun getClip(clipId: Long): ClipEntity? = dao.getClip(clipId)

    override suspend fun getClips(projectId: Long): List<ClipEntity> = dao.getClipsForProject(projectId)

    override suspend fun getSlots(projectId: Long): List<ShotSlotEntity> = dao.getSlots(projectId)

    override suspend fun getSubtitleCues(projectId: Long): List<SubtitleCueEntity> = dao.getSubtitleCues(projectId)

    override suspend fun getFactChecks(projectId: Long): List<FactCheckEntity> = dao.getFactChecks(projectId)

    override suspend fun insertClip(clip: ClipEntity): Long = dao.insertClip(clip)

    override suspend fun updateClip(clip: ClipEntity) = dao.updateClip(clip)

    override suspend fun updateClips(clips: List<ClipEntity>) {
        if (clips.isNotEmpty()) dao.updateClips(clips)
    }

    override suspend fun updateSlot(slot: ShotSlotEntity) = dao.updateSlot(slot)

    override suspend fun deleteClip(clipId: Long) = dao.deleteClip(clipId)

    override suspend fun replaceSubtitleCuesForClip(projectId: Long, clipId: Long, cues: List<SubtitleCueEntity>) {
        dao.clearSubtitleCuesForClipInProject(projectId, clipId)
        val valid = cues.filter { it.textZh.isNotBlank() || it.textEn.isNotBlank() }
        if (valid.isNotEmpty()) {
            dao.insertSubtitleCues(valid.map { it.copy(id = 0L, projectId = projectId, clipId = clipId) })
        }
    }

    override suspend fun replaceFactChecks(projectId: Long, rows: List<FactCheckEntity>) {
        dao.clearFactChecks(projectId)
        if (rows.isNotEmpty()) {
            dao.insertFactChecks(rows.map { it.copy(projectId = projectId) })
        }
    }

    override suspend fun updateProjectLedgerAndTouch(projectId: Long, ledgerJson: String, nowMs: Long) {
        val project = dao.getProject(projectId) ?: return
        dao.updateProject(project.copy(factLedgerJson = ledgerJson, updatedAt = nowMs))
    }

    override suspend fun touchProject(projectId: Long, nowMs: Long) {
        val project = dao.getProject(projectId) ?: return
        dao.updateProject(project.copy(updatedAt = nowMs))
    }

    override suspend fun findClipIdByFilePath(projectId: Long, filePath: String): Long? =
        dao.findClipIdByFilePath(projectId, filePath)

    override suspend fun updateClipWaveformIfOwned(projectId: Long, clipId: Long, waveformJson: String): Boolean =
        dao.updateClipWaveformIfOwned(projectId, clipId, waveformJson) > 0

    override suspend fun updateClipVisualSemanticsIfOwned(
        projectId: Long,
        clipId: Long,
        tagsCsv: String,
        embeddingCsv: String
    ): Boolean = dao.updateClipVisualSemanticsIfOwned(projectId, clipId, tagsCsv, embeddingCsv) > 0
}
