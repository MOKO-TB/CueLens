package com.cuelens.app.capture

import com.cuelens.app.data.KeyValueStore
import org.json.JSONObject

/**
 * 任务卡 01 · 录制票据与保存阶段（纯 Kotlin，可 JVM 单测）。
 *
 * 录制开始时立即记录「项目 + 分镜 + 本次补拍任务标识」到 [CaptureTicket]。后续保存只认票据上的项目：
 * 即使录制期间切换了项目、连续点按或后台回调迟到，也不会把素材写进当前打开的项目或产生重复片段。
 *
 * 保存阶段显式区分：
 * 1. [CaptureStage.RECORDING_STARTED]：已点录制，票据落盘；
 * 2. [CaptureStage.FILE_GENERATED]：CameraX / 合成器已产出文件（尚未入库）；
 * 3. [CaptureStage.PERSISTED]：已在单个数据库事务内入库（普通素材，可入剪）；
 * 4. [CaptureStage.PENDING_PREVIEW]：已入库但待用户确认（补拍候选，只存素材库，不进入主时间线）；
 * 5. [CaptureStage.USER_CONFIRMED]：用户确认插入/替换，主时间线已更新；
 * 6. [CaptureStage.KEPT_AS_ASSET]：用户选择「仅存素材」，时间线不变。
 */
data class CaptureTicket(
    val ticketId: String,
    val projectId: Long,
    val slotId: Long?,
    val reshootTaskId: String?,
    val startedAtMs: Long
)

internal enum class CaptureStage {
    RECORDING_STARTED,
    FILE_GENERATED,
    PERSISTED,
    PENDING_PREVIEW,
    USER_CONFIRMED,
    KEPT_AS_ASSET,
    FAILED;

    /** 是否已经完成数据库入库（含待预览 / 已确认 / 仅存素材）。 */
    val isPersisted: Boolean
        get() = this == PERSISTED || this == PENDING_PREVIEW || this == USER_CONFIRMED || this == KEPT_AS_ASSET
}

internal data class CaptureJournalEntry(
    val ticket: CaptureTicket,
    val stage: CaptureStage,
    val filePath: String = "",
    val clipId: Long? = null,
    val updatedAtMs: Long = 0L,
    val detail: String = ""
)

internal sealed interface CaptureSaveDecision {
    /** 同一票据 / 同一文件已入库：直接返回既有片段，不重复插入。 */
    data class AlreadyPersisted(
        val clipId: Long,
        val stage: CaptureStage,
        val belongsToActiveProject: Boolean
    ) : CaptureSaveDecision

    /** 尚未入库：按票据上的 projectId 走一次原子入库。 */
    data class Persist(val ownsActiveProject: Boolean) : CaptureSaveDecision
}

internal object CaptureSessionEngine {

    fun createTicket(
        projectId: Long,
        slotId: Long?,
        reshootTaskId: String?,
        nowMs: Long,
        sequence: Long
    ): CaptureTicket = CaptureTicket(
        ticketId = "cap-$nowMs-$sequence",
        projectId = projectId,
        slotId = slotId,
        reshootTaskId = reshootTaskId,
        startedAtMs = nowMs
    )

    /** 保存后阶段：补拍候选需要用户确认，因此先进入「待预览」，其余普通素材直接「已入库」。 */
    fun stageAfterPersist(holdForReview: Boolean): CaptureStage =
        if (holdForReview) CaptureStage.PENDING_PREVIEW else CaptureStage.PERSISTED

    /**
     * 入库前判定：优先看录制票据日志，其次看同一项目内是否已有相同文件路径的片段。
     * 两者任一命中都返回 [CaptureSaveDecision.AlreadyPersisted]，保证连续点按、重复 Finalize 回调、
     * 进程重启后补发回调都不会产生重复片段。
     */
    fun decideSave(
        entry: CaptureJournalEntry?,
        existingClipIdForFile: Long?,
        ticket: CaptureTicket,
        activeProjectId: Long?
    ): CaptureSaveDecision {
        val belongs = ticket.projectId == activeProjectId
        if (entry != null &&
            entry.ticket.ticketId == ticket.ticketId &&
            entry.clipId != null &&
            entry.stage.isPersisted
        ) {
            return CaptureSaveDecision.AlreadyPersisted(entry.clipId, entry.stage, belongs)
        }
        if (existingClipIdForFile != null) {
            return CaptureSaveDecision.AlreadyPersisted(
                clipId = existingClipIdForFile,
                stage = entry?.stage?.takeIf { it.isPersisted } ?: CaptureStage.PERSISTED,
                belongsToActiveProject = belongs
            )
        }
        return CaptureSaveDecision.Persist(belongs)
    }
}

/**
 * 录制票据 / 保存阶段日志的持久化（`cuelens_settings` 的 `edit_protect_capture_journal_v1` 键）。
 * 只保存轻量元数据，不保存媒体内容；默认保留最近 7 天、最多 80 条，避免无限增长。
 */
internal class CaptureJournalStore(
    private val store: KeyValueStore
) {
    fun get(ticketId: String): CaptureJournalEntry? {
        val obj = readRoot().optJSONObject(ticketId) ?: return null
        return parse(obj)
    }

    fun list(): List<CaptureJournalEntry> {
        val root = readRoot()
        val out = mutableListOf<CaptureJournalEntry>()
        val keys = root.keys()
        while (keys.hasNext()) {
            root.optJSONObject(keys.next())?.let(::parse)?.let { out += it }
        }
        return out.sortedByDescending { it.updatedAtMs }
    }

    fun put(entry: CaptureJournalEntry) {
        val root = readRoot()
        root.put(
            entry.ticket.ticketId,
            JSONObject()
                .put("ticketId", entry.ticket.ticketId)
                .put("projectId", entry.ticket.projectId)
                .put("slotId", entry.ticket.slotId ?: JSONObject.NULL)
                .put("reshootTaskId", entry.ticket.reshootTaskId ?: JSONObject.NULL)
                .put("startedAtMs", entry.ticket.startedAtMs)
                .put("stage", entry.stage.name)
                .put("filePath", entry.filePath)
                .put("clipId", entry.clipId ?: JSONObject.NULL)
                .put("updatedAtMs", entry.updatedAtMs)
                .put("detail", entry.detail)
        )
        persist(root)
    }

    fun recordTicket(ticket: CaptureTicket, nowMs: Long) {
        put(
            CaptureJournalEntry(
                ticket = ticket,
                stage = CaptureStage.RECORDING_STARTED,
                updatedAtMs = nowMs
            )
        )
        prune(nowMs)
    }

    fun markFileGenerated(ticket: CaptureTicket, filePath: String, nowMs: Long, detail: String = ""): CaptureJournalEntry {
        val current = get(ticket.ticketId)
        val entry = CaptureJournalEntry(
            ticket = ticket,
            stage = if (current?.stage?.isPersisted == true) current.stage else CaptureStage.FILE_GENERATED,
            filePath = filePath,
            clipId = current?.clipId ?: null,
            updatedAtMs = nowMs,
            detail = detail
        )
        put(entry)
        return entry
    }

    fun markPersisted(
        ticket: CaptureTicket,
        clipId: Long,
        filePath: String,
        stage: CaptureStage,
        nowMs: Long
    ): CaptureJournalEntry {
        val entry = CaptureJournalEntry(
            ticket = ticket,
            stage = stage,
            filePath = filePath,
            clipId = clipId,
            updatedAtMs = nowMs
        )
        put(entry)
        return entry
    }

    fun markStage(ticket: CaptureTicket, stage: CaptureStage, nowMs: Long, clipId: Long? = null): CaptureJournalEntry? {
        val current = get(ticket.ticketId) ?: return null
        if (current.clipId == null) return null
        if (clipId != null && current.clipId != clipId) return null
        val entry = current.copy(stage = stage, updatedAtMs = nowMs)
        put(entry)
        return entry
    }

    fun markStageForClip(projectId: Long, clipId: Long, stage: CaptureStage, nowMs: Long) {
        val hit = list().firstOrNull {
            it.ticket.projectId == projectId && it.clipId == clipId && it.stage.isPersisted
        } ?: return
        if (hit.stage == stage) return
        put(hit.copy(stage = stage, updatedAtMs = nowMs))
    }

    fun removeProject(projectId: Long) {
        val root = readRoot()
        val keys = root.keys().asSequence().filter { k ->
            root.optJSONObject(k)?.optLong("projectId", -1L) == projectId
        }.toList()
        if (keys.isEmpty()) return
        keys.forEach { root.remove(it) }
        persist(root)
    }

    /** 清理过期日志：保留最近 [maxAgeMs] 内的记录，且最多保留最近 [maxEntries] 条。 */
    fun prune(nowMs: Long, maxAgeMs: Long = DEFAULT_MAX_AGE_MS, maxEntries: Int = DEFAULT_MAX_ENTRIES) {
        val root = readRoot()
        if (root.length() == 0) return
        val entries = mutableListOf<Pair<String, JSONObject>>()
        val keys = root.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            root.optJSONObject(k)?.let { entries += k to it }
        }
        val sorted = entries.sortedByDescending { it.second.optLong("updatedAtMs", 0L) }
        val keep = sorted.asSequence()
            .filterIndexed { index, (_, obj) -> index < maxEntries && nowMs - obj.optLong("updatedAtMs", 0L) <= maxAgeMs }
            .map { it.first }
            .toSet()
        val drop = entries.map { it.first }.filter { it !in keep }
        if (drop.isNotEmpty()) {
            drop.forEach { root.remove(it) }
            persist(root)
        }
    }

    private fun parse(obj: JSONObject): CaptureJournalEntry? {
        val ticketId = obj.optString("ticketId", "")
        val projectId = obj.optLong("projectId", -1L)
        if (ticketId.isEmpty() || projectId <= 0L) return null
        val slotId = if (obj.isNull("slotId")) null else obj.optLong("slotId", 0L).takeIf { it > 0L }
        val reshootTaskId = if (obj.isNull("reshootTaskId")) null else obj.optString("reshootTaskId", "").ifBlank { null }
        val clipId = if (obj.isNull("clipId")) null else obj.optLong("clipId", 0L).takeIf { it > 0L }
        val stage = runCatching { CaptureStage.valueOf(obj.optString("stage", "")) }
            .getOrDefault(CaptureStage.RECORDING_STARTED)
        return CaptureJournalEntry(
            ticket = CaptureTicket(
                ticketId = ticketId,
                projectId = projectId,
                slotId = slotId,
                reshootTaskId = reshootTaskId,
                startedAtMs = obj.optLong("startedAtMs", 0L)
            ),
            stage = stage,
            filePath = obj.optString("filePath", ""),
            clipId = clipId,
            updatedAtMs = obj.optLong("updatedAtMs", 0L),
            detail = obj.optString("detail", "")
        )
    }

    private fun readRoot(): JSONObject {
        val raw = store.getString(KEY)
        if (raw.isNullOrBlank()) return JSONObject()
        return runCatching { JSONObject(raw) }.getOrDefault(JSONObject())
    }

    private fun persist(root: JSONObject) {
        if (root.length() == 0) store.remove(KEY) else store.putString(KEY, root.toString())
    }

    companion object {
        const val KEY = "edit_protect_capture_journal_v1"
        const val DEFAULT_MAX_AGE_MS = 7L * 24L * 60L * 60L * 1000L
        const val DEFAULT_MAX_ENTRIES = 80
    }
}
