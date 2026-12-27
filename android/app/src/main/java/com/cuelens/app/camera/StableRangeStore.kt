package com.cuelens.app.camera

import com.cuelens.app.data.KeyValueStore
import org.json.JSONObject

/**
 * 任务卡 05 · 稳定区间轻量元数据持久化（沿用既有 `cuelens_settings` 键 `stable_ranges_v1`）。
 *
 * - 不新增存储文件、不改 Room schema（保持 v19，迁移编号由集成卡 11 统筹）；
 * - 只在录制 Finalize 后写入一次证据（帧循环内不写库），历史素材按需分析成功后同样写入一次；
 * - 按源文件路径聚合证据、手动锁定区间与最近一次用户确认应用记录；超过上限按更新时间淘汰最旧记录；
 * - 删除片段后由仓库层在无其他引用共用该文件时调用 [remove]，不会触碰任何媒体文件。
 */
internal class StableRangeStore(
    private val store: KeyValueStore
) {
    @Synchronized
    fun find(filePath: String): StableRangeRecord? {
        if (filePath.isBlank()) return null
        return StableRangeRecord.fromJson(readRoot().optJSONObject(filePath))
    }

    @Synchronized
    fun all(): List<StableRangeRecord> {
        val root = readRoot()
        val keys = root.keys()
        val out = mutableListOf<StableRangeRecord>()
        while (keys.hasNext()) {
            StableRangeRecord.fromJson(root.optJSONObject(keys.next()))?.let { out += it }
        }
        return out.sortedByDescending { it.updatedAtMs }
    }

    @Synchronized
    fun saveEvidence(filePath: String, evidence: StableRangeEvidence, nowMs: Long = System.currentTimeMillis()): StableRangeRecord? {
        if (filePath.isBlank() || evidence.durationMs <= 0L) return null
        val existing = find(filePath)
        val record = (existing ?: StableRangeRecord(filePath = filePath, durationMs = evidence.durationMs)).copy(
            filePath = filePath,
            durationMs = evidence.durationMs,
            evidence = evidence,
            updatedAtMs = nowMs
        )
        persistRecord(record)
        return record
    }

    /**
     * 保存 / 清除手动锁定区间（[startMs] 或 [endMs] 为 null 表示解除锁定）。
     * 锁定时夹在 `[0, durationMs]` 内并保证至少 0.5 秒；放不下返回 null。
     */
    @Synchronized
    fun saveManualLock(
        filePath: String,
        durationMs: Long,
        startMs: Long?,
        endMs: Long?,
        nowMs: Long = System.currentTimeMillis(),
        note: String = ""
    ): StableRangeRecord? {
        if (filePath.isBlank() || durationMs <= 0L) return null
        val existing = find(filePath) ?: StableRangeRecord(filePath = filePath, durationMs = durationMs)
        val lock = if (startMs == null || endMs == null) {
            null
        } else {
            val lo = startMs.coerceIn(0L, durationMs)
            val hi = endMs.coerceIn(0L, durationMs)
            if (hi - lo < StableRangeSemantics.MIN_RANGE_MS) return null
            val clamped = StableRangeTimeMath.clampRange(startMs, endMs, 0L, durationMs) ?: return null
            ManualRangeLock(clamped.first, clamped.second, nowMs, note)
        }
        val record = existing.copy(
            filePath = filePath,
            durationMs = durationMs,
            manualLock = lock,
            updatedAtMs = nowMs
        )
        persistRecord(record)
        return record
    }

    /** 记录用户确认应用的区间；[range] 为 null 表示恢复整段（清除已应用记录）。 */
    @Synchronized
    fun saveApplied(
        filePath: String,
        durationMs: Long,
        range: Pair<Long, Long>?,
        nowMs: Long = System.currentTimeMillis(),
        lockedByUser: Boolean = false,
        source: String = "RECOMMENDED"
    ): StableRangeRecord? {
        if (filePath.isBlank() || durationMs <= 0L) return null
        val existing = find(filePath) ?: StableRangeRecord(filePath = filePath, durationMs = durationMs)
        val applied = if (range == null) {
            null
        } else {
            val lo = range.first.coerceIn(0L, durationMs)
            val hi = range.second.coerceIn(0L, durationMs)
            if (hi - lo < StableRangeSemantics.MIN_RANGE_MS) return null
            val clamped = StableRangeTimeMath.clampRange(range.first, range.second, 0L, durationMs) ?: return null
            StableRangeApplied(clamped.first, clamped.second, nowMs, lockedByUser, source)
        }
        val record = existing.copy(
            filePath = filePath,
            durationMs = durationMs,
            applied = applied,
            updatedAtMs = nowMs
        )
        persistRecord(record)
        return record
    }

    @Synchronized
    fun remove(filePath: String) {
        if (filePath.isBlank()) return
        val root = readRoot()
        if (root.has(filePath)) {
            root.remove(filePath)
            persistRoot(root)
        }
    }

    @Synchronized
    fun clearAll() {
        store.remove(StableRangeSemantics.STORE_KEY)
    }

    private fun persistRecord(record: StableRangeRecord) {
        val root = readRoot()
        root.put(record.filePath, record.toJson())
        // 轻量元数据上限：按更新时间保留最新 MAX_STORED_RECORDS 条，避免历史记录无限增长。
        if (root.length() > StableRangeSemantics.MAX_STORED_RECORDS) {
            val entries = mutableListOf<Pair<String, Long>>()
            val keys = root.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val updated = root.optJSONObject(key)?.optLong("updatedAtMs", 0L) ?: 0L
                entries += key to updated
            }
            entries.sortedByDescending { it.second }
                .drop(StableRangeSemantics.MAX_STORED_RECORDS)
                .forEach { root.remove(it.first) }
        }
        persistRoot(root)
    }

    private fun readRoot(): JSONObject {
        val raw = store.getString(StableRangeSemantics.STORE_KEY)
        if (raw.isNullOrBlank()) return JSONObject()
        return runCatching { JSONObject(raw) }.getOrDefault(JSONObject())
    }

    private fun persistRoot(root: JSONObject) {
        if (root.length() == 0) store.remove(StableRangeSemantics.STORE_KEY) else store.putString(StableRangeSemantics.STORE_KEY, root.toString())
    }
}
