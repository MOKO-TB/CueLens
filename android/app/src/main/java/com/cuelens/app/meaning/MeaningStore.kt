package com.cuelens.app.meaning

import com.cuelens.app.data.KeyValueStore
import org.json.JSONArray
import org.json.JSONObject

/**
 * 任务卡 08 · 原句记录与人工确认的持久化（沿用既有 `cuelens_settings` SharedPreferences 的 `meaning_check_v1` 键）。
 *
 * - 不新增数据库表、不改 Room schema（保持 v19）；纯 JVM 单测用 [com.cuelens.app.data.InMemoryKeyValueStore] 验证往返与重进恢复；
 * - 原句记录按项目分组保存：`{ "sources": { "<projectId>": [...] }, "decisions": { "<projectId>": [...] } }`；
 * - 删除片段时**保留**该片段已记录的原句（这样剪掉 / 删除片段后仍能提示「原片段已不存在」），仅删除项目或显式清理时移除；
 * - [exportProjectState] / [importProjectState] 是给任务卡 11 的工程包迁移接口（纯 JSON，可随工程包往返）。
 */
internal class MeaningStore(
    private val store: KeyValueStore
) {
    fun sources(projectId: Long): List<MeaningSourceRecord> {
        val array = readRoot().optJSONObject(SOURCES)?.optJSONArray(projectId.toString()) ?: return emptyList()
        val out = mutableListOf<MeaningSourceRecord>()
        for (i in 0 until array.length()) {
            MeaningSourceRecord.fromJson(array.optJSONObject(i))?.let { out += it.copy(projectId = projectId) }
        }
        return out.sortedWith(compareBy({ it.createdAtMs }, { it.utteranceKey }))
    }

    fun findSource(projectId: Long, utteranceKey: String): MeaningSourceRecord? =
        sources(projectId).firstOrNull { it.utteranceKey == utteranceKey }

    fun saveSource(record: MeaningSourceRecord) {
        val root = readRoot()
        val sources = root.optJSONObject(SOURCES) ?: JSONObject().also { root.put(SOURCES, it) }
        val array = sources.optJSONArray(record.projectId.toString()) ?: JSONArray()
        val next = JSONArray()
        var replaced = false
        for (i in 0 until array.length()) {
            val existing = MeaningSourceRecord.fromJson(array.optJSONObject(i))
            if (existing?.utteranceKey == record.utteranceKey) {
                next.put(record.toJson())
                replaced = true
            } else if (existing != null) {
                next.put(existing.toJson())
            }
        }
        if (!replaced) next.put(record.toJson())
        sources.put(record.projectId.toString(), next)
        persist(root)
    }

    /** 批量写入缺失的原句基线：已存在同 key 的记录绝不覆盖（保护用户确认 / 修正过的原句）。 */
    fun saveBaselines(records: List<MeaningSourceRecord>): Int {
        if (records.isEmpty()) return 0
        val existing = records.map { it.projectId }.distinct().associateWith { pid -> sources(pid).map { it.utteranceKey }.toSet() }
        var saved = 0
        records.forEach { rec ->
            if (rec.utteranceKey !in existing[rec.projectId].orEmpty()) {
                saveSource(rec)
                saved++
            }
        }
        return saved
    }

    /** 用户确认原句 / 修正转写：更新对应原句记录（缺失时以给定内容新建）。 */
    fun confirmSource(
        projectId: Long,
        utteranceKey: String,
        confirmedText: String,
        clipId: Long = 0L,
        kind: MeaningSourceKind = MeaningSourceKind.CLIP_LEVEL,
        sourceStartMs: Long? = null,
        sourceEndMs: Long? = null,
        nowMs: Long = System.currentTimeMillis()
    ): MeaningSourceRecord? {
        val existing = findSource(projectId, utteranceKey)
        val base = existing ?: MeaningSourceRecord(
            projectId = projectId,
            utteranceKey = utteranceKey,
            clipId = clipId,
            kind = kind,
            sourceStartMs = sourceStartMs,
            sourceEndMs = sourceEndMs,
            rawText = confirmedText.trim(),
            origin = MeaningOrigin.FIRST_SEEN_AT_CHECK,
            createdAtMs = nowMs
        )
        if (projectId <= 0L || base.clipId <= 0L) return null
        val updated = base.withConfirmation(confirmedText, nowMs)
        saveSource(updated)
        return updated
    }

    fun decisions(projectId: Long): List<MeaningDecision> {
        val array = readRoot().optJSONObject(DECISIONS)?.optJSONArray(projectId.toString()) ?: return emptyList()
        val out = mutableListOf<MeaningDecision>()
        for (i in 0 until array.length()) {
            MeaningDecision.fromJson(array.optJSONObject(i))?.let { out += it.copy(projectId = projectId) }
        }
        return out.sortedBy { it.createdAtMs }
    }

    fun saveDecision(decision: MeaningDecision) {
        if (decision.projectId <= 0L) return
        val root = readRoot()
        val decisions = root.optJSONObject(DECISIONS) ?: JSONObject().also { root.put(DECISIONS, it) }
        val array = decisions.optJSONArray(decision.projectId.toString()) ?: JSONArray()
        val next = JSONArray()
        var replaced = false
        for (i in 0 until array.length()) {
            val existing = MeaningDecision.fromJson(array.optJSONObject(i))
            if (existing?.decisionId == decision.decisionId) {
                next.put(decision.toJson())
                replaced = true
            } else if (existing != null) {
                next.put(existing.toJson())
            }
        }
        if (!replaced) next.put(decision.toJson())
        decisions.put(decision.projectId.toString(), next)
        persist(root)
    }

    fun removeDecision(decisionId: String): Boolean {
        val root = readRoot()
        val decisions = root.optJSONObject(DECISIONS) ?: return false
        var changed = false
        val keys = decisions.keys().asSequence().toList()
        for (key in keys) {
            val array = decisions.optJSONArray(key) ?: continue
            val next = JSONArray()
            for (i in 0 until array.length()) {
                val d = MeaningDecision.fromJson(array.optJSONObject(i))
                if (d?.decisionId == decisionId) changed = true else if (d != null) next.put(d.toJson())
            }
            if (next.length() == 0) decisions.remove(key) else decisions.put(key, next)
        }
        if (changed) persist(root)
        return changed
    }

    /** 删除某条人工确认（不删原句）：仅移除指定 utteranceKey 的决定，供「撤销跳过」或撤销步骤使用。 */
    fun removeDecisionsForUtterance(projectId: Long, utteranceKey: String): Int {
        val root = readRoot()
        val decisions = root.optJSONObject(DECISIONS) ?: return 0
        val array = decisions.optJSONArray(projectId.toString()) ?: return 0
        val next = JSONArray()
        var removed = 0
        for (i in 0 until array.length()) {
            val d = MeaningDecision.fromJson(array.optJSONObject(i)) ?: continue
            if (d.utteranceKey == utteranceKey) removed++ else next.put(d.toJson())
        }
        if (removed > 0) {
            if (next.length() == 0) decisions.remove(projectId.toString()) else decisions.put(projectId.toString(), next)
            persist(root)
        }
        return removed
    }

    /** 项目删除 / 清除数据时调用：清空该项目的原句记录与人工确认。 */
    fun clearProject(projectId: Long) {
        val root = readRoot()
        var changed = false
        root.optJSONObject(SOURCES)?.let { if (it.has(projectId.toString())) { it.remove(projectId.toString()); changed = true } }
        root.optJSONObject(DECISIONS)?.let { if (it.has(projectId.toString())) { it.remove(projectId.toString()); changed = true } }
        if (changed) persist(root)
    }

    fun removeForClip(projectId: Long, clipId: Long): Int {
        val root = readRoot()
        val sources = root.optJSONObject(SOURCES) ?: return 0
        val array = sources.optJSONArray(projectId.toString()) ?: return 0
        val next = JSONArray()
        var removed = 0
        val removedKeys = mutableSetOf<String>()
        for (i in 0 until array.length()) {
            val rec = MeaningSourceRecord.fromJson(array.optJSONObject(i)) ?: continue
            if (rec.clipId == clipId) {
                removed++
                removedKeys += rec.utteranceKey
            } else {
                next.put(rec.toJson())
            }
        }
        if (removed > 0) {
            if (next.length() == 0) sources.remove(projectId.toString()) else sources.put(projectId.toString(), next)
            val decisions = root.optJSONObject(DECISIONS)
            val dArray = decisions?.optJSONArray(projectId.toString())
            if (decisions != null && dArray != null) {
                val dNext = JSONArray()
                for (i in 0 until dArray.length()) {
                    val d = MeaningDecision.fromJson(dArray.optJSONObject(i)) ?: continue
                    val keys = d.utteranceKey.split("+")
                    if (keys.any { it in removedKeys }) continue
                    dNext.put(d.toJson())
                }
                if (dNext.length() == 0) decisions.remove(projectId.toString()) else decisions.put(projectId.toString(), dNext)
            }
            persist(root)
        }
        return removed
    }

    /** 给任务卡 11 的工程包 / 迁移接口：导出整项目原意检查状态。 */
    fun exportProjectState(projectId: Long): MeaningProjectState =
        MeaningProjectState(projectId = projectId, sources = sources(projectId), decisions = decisions(projectId))

    /** 给任务卡 11 的工程包导入 / 旧工程迁移接口：整体替换该项目状态（不做跨项目合并）。 */
    fun importProjectState(state: MeaningProjectState) {
        if (state.projectId <= 0L) return
        val root = readRoot()
        val sources = root.optJSONObject(SOURCES) ?: JSONObject().also { root.put(SOURCES, it) }
        if (state.sources.isEmpty()) {
            sources.remove(state.projectId.toString())
        } else {
            sources.put(state.projectId.toString(), JSONArray().also { arr ->
                state.sources.forEach { arr.put(it.copy(projectId = state.projectId).toJson()) }
            })
        }
        val decisions = root.optJSONObject(DECISIONS) ?: JSONObject().also { root.put(DECISIONS, it) }
        if (state.decisions.isEmpty()) {
            decisions.remove(state.projectId.toString())
        } else {
            decisions.put(state.projectId.toString(), JSONArray().also { arr ->
                state.decisions.forEach { arr.put(it.copy(projectId = state.projectId).toJson()) }
            })
        }
        persist(root)
    }

    private fun readRoot(): JSONObject {
        val raw = store.getString(KEY)
        if (raw.isNullOrBlank()) return JSONObject()
        return runCatching { JSONObject(raw) }.getOrDefault(JSONObject())
    }

    private fun persist(root: JSONObject) {
        val sources = root.optJSONObject(SOURCES)
        val decisions = root.optJSONObject(DECISIONS)
        val empty = (sources == null || sources.length() == 0) && (decisions == null || decisions.length() == 0)
        if (empty) store.remove(KEY) else store.putString(KEY, root.toString())
    }

    companion object {
        const val KEY = MeaningSemantics.KEY
        private const val SOURCES = "sources"
        private const val DECISIONS = "decisions"
    }
}
