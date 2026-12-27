package com.cuelens.app.reshoot

import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.KeyValueStore
import com.cuelens.app.model.ShotType
import com.cuelens.app.quote.QuoteReshootContext
import org.json.JSONObject

/**
 * 任务卡 01 · 待预览补拍的持久化与恢复（纯 Kotlin，可 JVM 单测）。
 *
 * 补拍候选片段以 `includeInEdit = false` 入库（只存素材库、不进入主时间线）。入库后立刻把「原位置锚点 +
 * 候选片段 + 任务标识」写入 [PendingReshootStore]；重进项目时由 [ReshootRecoveryEngine] 逐项核对：
 * - 项目 / 候选片段是否仍在项目内；
 * - 候选文件是否仍存在、候选是否被锁定或已被手动纳入时间线；
 * - 原位置锚点是否仍相邻；失效时仍恢复任务，但标记 [ReshootRecoveryResult.Restored.needsReposition]，
 *   由界面允许用户重新选择插入位置或仅存素材；
 * - 用户确认（插入 / 替换）或选择「仅存素材」后清理待办，重启不再重复插入。
 */
internal data class PendingReshootRecord(
    val projectId: Long,
    val taskId: String,
    val slotId: Long?,
    val title: String,
    val shotType: String?,
    val guidance: String,
    val previousId: Long?,
    val nextId: Long?,
    val replaceId: Long?,
    val insertSlot: ReshootInsertSlot?,
    val candidateClipId: Long,
    val candidateFilePath: String,
    val createdAtMs: Long,
    val updatedAtMs: Long = createdAtMs,
    /** 任务卡 04：由原话发起的补拍所携带的句子定位信息（旧待办为 null，兼容读取）。 */
    val quote: QuoteReshootContext? = null
) {
    fun toGuidedReshoot(): GuidedReshoot = GuidedReshoot(
        projectId = projectId,
        slotId = slotId,
        title = title,
        shotType = shotType?.let { ShotType.fromNameSafe(it) },
        guidance = guidance,
        previousId = previousId,
        nextId = nextId,
        replaceId = replaceId,
        candidateId = candidateClipId,
        taskId = taskId,
        insertSlot = insertSlot,
        quote = quote
    )

    companion object {
        fun from(
            task: GuidedReshoot,
            candidateClipId: Long,
            candidateFilePath: String,
            nowMs: Long
        ): PendingReshootRecord? {
            if (task.projectId <= 0L || candidateClipId <= 0L) return null
            val taskId = task.taskId.ifBlank { "reshoot-${task.projectId}-$candidateClipId" }
            return PendingReshootRecord(
                projectId = task.projectId,
                taskId = taskId,
                slotId = task.slotId,
                title = task.title,
                shotType = task.shotType?.name,
                guidance = task.guidance,
                previousId = task.previousId,
                nextId = task.nextId,
                replaceId = task.replaceId,
                insertSlot = task.insertSlot,
                candidateClipId = candidateClipId,
                candidateFilePath = candidateFilePath,
                createdAtMs = nowMs,
                updatedAtMs = nowMs,
                quote = task.quote
            )
        }
    }
}

internal enum class ReshootRecoveryStatus {
    RESTORED,
    PROJECT_MISSING,
    CANDIDATE_MISSING,
    CANDIDATE_LOCKED,
    CANDIDATE_ALREADY_INCLUDED,
    CANDIDATE_FILE_MISSING,

    /** R12：上次补拍已按「只换画面 · 保留原声」写入关联（进程重建后重进项目时不再重复应用 / 重复弹窗）。 */
    ALREADY_APPLIED_AS_PICTURE_REPLACEMENT
}

internal sealed interface ReshootRecoveryResult {
    val status: ReshootRecoveryStatus

    data class Restored(
        val task: GuidedReshoot,
        val needsReposition: Boolean,
        override val status: ReshootRecoveryStatus = ReshootRecoveryStatus.RESTORED
    ) : ReshootRecoveryResult

    data class Cleanup(
        override val status: ReshootRecoveryStatus,
        val message: String
    ) : ReshootRecoveryResult
}

internal object ReshootRecoveryEngine {

    /** 兼容既有调用方（含尾随 lambda 形式）；不检查 R12 只换画面是否已生效。 */
    fun recover(
        record: PendingReshootRecord,
        projectExists: Boolean,
        clips: List<ClipEntity>,
        candidateFileExists: (String) -> Boolean
    ): ReshootRecoveryResult = recover(record, projectExists, clips, candidateFileExists) { false }

    /**
     * @param appliedAsPictureReplacement R12：该待办对应的补拍候选是否已按「只换画面 · 保留原声」生效；
     *   是则只清理待办，不重复弹窗 / 不重复应用。
     */
    fun recover(
        record: PendingReshootRecord,
        projectExists: Boolean,
        clips: List<ClipEntity>,
        candidateFileExists: (String) -> Boolean,
        appliedAsPictureReplacement: (GuidedReshoot) -> Boolean
    ): ReshootRecoveryResult {
        if (!projectExists) {
            return ReshootRecoveryResult.Cleanup(
                ReshootRecoveryStatus.PROJECT_MISSING,
                "原项目已不存在，待预览补拍任务已清理。"
            )
        }
        val candidate = clips.firstOrNull {
            it.id == record.candidateClipId && it.projectId == record.projectId
        }
        if (candidate == null) {
            return ReshootRecoveryResult.Cleanup(
                ReshootRecoveryStatus.CANDIDATE_MISSING,
                "上次待预览的补拍素材已不在项目中，待办已清理。"
            )
        }
        // R12：确认写入换画面后若进程在清理待办前退出，重进项目时只清理待办，不再重复弹窗 / 重复写关联。
        if (appliedAsPictureReplacement(record.toGuidedReshoot())) {
            return ReshootRecoveryResult.Cleanup(
                ReshootRecoveryStatus.ALREADY_APPLIED_AS_PICTURE_REPLACEMENT,
                "上次补拍已按「只换画面 · 保留原声」生效，待办已清理，不会重复应用；时间线、字幕与原声未改动。"
            )
        }
        if (candidate.userLocked) {
            return ReshootRecoveryResult.Cleanup(
                ReshootRecoveryStatus.CANDIDATE_LOCKED,
                "上次待预览的补拍素材已锁定，已按素材保留，不再自动进入时间线。"
            )
        }
        if (candidate.includeInEdit) {
            return ReshootRecoveryResult.Cleanup(
                ReshootRecoveryStatus.CANDIDATE_ALREADY_INCLUDED,
                "上次待预览的补拍素材已在时间线中，无需重复插入。"
            )
        }
        val path = candidate.filePath.ifBlank { record.candidateFilePath }
        if (path.isBlank() || !candidateFileExists(path)) {
            return ReshootRecoveryResult.Cleanup(
                ReshootRecoveryStatus.CANDIDATE_FILE_MISSING,
                "上次待预览的补拍文件已无法读取，待办已清理。"
            )
        }
        val task = record.toGuidedReshoot()
        return ReshootRecoveryResult.Restored(
            task = task,
            // 用户已重新选择落点时无需再提示重选；否则核对原锚点是否仍相邻。
            needsReposition = record.insertSlot == null && !task.originalPositionStillValid(clips)
        )
    }
}

/**
 * 待预览补拍任务的持久化（`cuelens_settings` 的 `edit_protect_pending_reshoots_v1` 键，按 projectId 存放）。
 * 每个项目最多保留一条待预览补拍：新任务替换旧任务，旧候选片段仍以素材形式保留在数据库中。
 */
internal class PendingReshootStore(
    private val store: KeyValueStore
) {
    fun save(record: PendingReshootRecord) {
        val root = readRoot()
        root.put(record.projectId.toString(), encode(record))
        persist(root)
    }

    fun find(projectId: Long): PendingReshootRecord? {
        val obj = readRoot().optJSONObject(projectId.toString()) ?: return null
        return decode(obj)?.takeIf { it.projectId == projectId }
    }

    fun all(): List<PendingReshootRecord> {
        val root = readRoot()
        val keys = root.keys()
        val out = mutableListOf<PendingReshootRecord>()
        while (keys.hasNext()) {
            root.optJSONObject(keys.next())?.let(::decode)?.let { out += it }
        }
        return out.sortedBy { it.createdAtMs }
    }

    /** 仅当待办仍是同一任务时清理，避免旧任务的回调误删新任务。 */
    fun removeIfMatches(projectId: Long, taskId: String): Boolean {
        val current = find(projectId) ?: return false
        if (current.taskId != taskId) return false
        return remove(projectId)
    }

    fun remove(projectId: Long): Boolean {
        val root = readRoot()
        if (!root.has(projectId.toString())) return false
        root.remove(projectId.toString())
        persist(root)
        return true
    }

    /** 用户在恢复弹窗里重新选择插入位置后持久化，断开重进仍保留该选择。 */
    fun updateInsertSlot(
        projectId: Long,
        taskId: String,
        slot: ReshootInsertSlot?,
        nowMs: Long = System.currentTimeMillis()
    ): PendingReshootRecord? {
        val current = find(projectId) ?: return null
        if (current.taskId != taskId) return null
        val next = current.copy(insertSlot = slot, updatedAtMs = nowMs)
        save(next)
        return next
    }

    fun removeForCandidateClip(projectId: Long, clipId: Long): Boolean {
        val current = find(projectId) ?: return false
        if (current.candidateClipId != clipId) return false
        return remove(projectId)
    }

    fun clearProject(projectId: Long) {
        remove(projectId)
    }

    private fun encode(record: PendingReshootRecord): JSONObject = JSONObject()
        .put("projectId", record.projectId)
        .put("taskId", record.taskId)
        .put("slotId", record.slotId ?: JSONObject.NULL)
        .put("title", record.title)
        .put("shotType", record.shotType ?: JSONObject.NULL)
        .put("guidance", record.guidance)
        .put("previousId", record.previousId ?: JSONObject.NULL)
        .put("nextId", record.nextId ?: JSONObject.NULL)
        .put("replaceId", record.replaceId ?: JSONObject.NULL)
        .put("insertSlot", record.insertSlot?.encode() ?: JSONObject.NULL)
        .put("candidateClipId", record.candidateClipId)
        .put("candidateFilePath", record.candidateFilePath)
        .put("createdAtMs", record.createdAtMs)
        .put("updatedAtMs", record.updatedAtMs)
        .put("quote", record.quote?.toJson() ?: JSONObject.NULL)

    private fun decode(obj: JSONObject): PendingReshootRecord? {
        val projectId = obj.optLong("projectId", -1L)
        val candidateClipId = obj.optLong("candidateClipId", -1L)
        if (projectId <= 0L || candidateClipId <= 0L) return null
        return PendingReshootRecord(
            projectId = projectId,
            taskId = obj.optString("taskId", ""),
            slotId = obj.optLongOrNull("slotId"),
            title = obj.optString("title", ""),
            shotType = obj.optStringOrNull("shotType"),
            guidance = obj.optString("guidance", ""),
            previousId = obj.optLongOrNull("previousId"),
            nextId = obj.optLongOrNull("nextId"),
            replaceId = obj.optLongOrNull("replaceId"),
            insertSlot = ReshootInsertSlot.decode(obj.optStringOrNull("insertSlot")),
            candidateClipId = candidateClipId,
            candidateFilePath = obj.optString("candidateFilePath", ""),
            createdAtMs = obj.optLong("createdAtMs", 0L),
            updatedAtMs = obj.optLong("updatedAtMs", 0L),
            quote = QuoteReshootContext.fromJson(obj.optJSONObject("quote"))
        )
    }

    private fun JSONObject.optLongOrNull(name: String): Long? =
        if (isNull(name)) null else optLong(name, 0L).takeIf { it > 0L }

    private fun JSONObject.optStringOrNull(name: String): String? =
        if (isNull(name)) null else optString(name, "").ifBlank { null }

    private fun readRoot(): JSONObject {
        val raw = store.getString(KEY)
        if (raw.isNullOrBlank()) return JSONObject()
        return runCatching { JSONObject(raw) }.getOrDefault(JSONObject())
    }

    private fun persist(root: JSONObject) {
        if (root.length() == 0) store.remove(KEY) else store.putString(KEY, root.toString())
    }

    companion object {
        const val KEY = "edit_protect_pending_reshoots_v1"
    }
}
