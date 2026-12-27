package com.cuelens.app.quote

import com.cuelens.app.data.KeyValueStore
import org.json.JSONArray
import org.json.JSONObject

/**
 * 任务卡 04 · 原话↔已采用候选关联的持久化（任务卡 07 复用的共享接口）。
 *
 * 沿用既有 `cuelens_settings` SharedPreferences（键 `quote_picture_associations_v1`），不新增存储文件、
 * 不改 Room schema（保持 v19）。按项目分组存放 JSON 数组；撤销 / 重做由历史步骤增删，删除引用 / 工程时由仓库层清理。
 */
internal class QuoteAssociationStore(
    private val store: KeyValueStore
) {
    fun save(association: QuotePictureAssociation) {
        val root = readRoot()
        val key = association.projectId.toString()
        val array = root.optJSONArray(key) ?: JSONArray()
        val next = JSONArray()
        var replaced = false
        for (i in 0 until array.length()) {
            val existing = QuotePictureAssociation.fromJson(array.optJSONObject(i))
            if (existing?.associationId == association.associationId) {
                next.put(association.toJson())
                replaced = true
            } else if (existing != null) {
                next.put(existing.toJson())
            }
        }
        if (!replaced) next.put(association.toJson())
        root.put(key, next)
        persist(root)
    }

    fun saveAll(associations: List<QuotePictureAssociation>) {
        associations.forEach(::save)
    }

    fun list(projectId: Long): List<QuotePictureAssociation> {
        val array = readRoot().optJSONArray(projectId.toString()) ?: return emptyList()
        val out = mutableListOf<QuotePictureAssociation>()
        for (i in 0 until array.length()) {
            QuotePictureAssociation.fromJson(array.optJSONObject(i))?.let { out += it }
        }
        return out.sortedBy { it.createdAtMs }
    }

    fun all(): List<QuotePictureAssociation> {
        val root = readRoot()
        val keys = root.keys()
        val out = mutableListOf<QuotePictureAssociation>()
        while (keys.hasNext()) {
            val array = root.optJSONArray(keys.next()) ?: continue
            for (i in 0 until array.length()) {
                QuotePictureAssociation.fromJson(array.optJSONObject(i))?.let { out += it }
            }
        }
        return out.sortedBy { it.createdAtMs }
    }

    fun findForInsertedClip(clipId: Long): QuotePictureAssociation? =
        all().firstOrNull { it.insertedClipId == clipId }

    fun findByQuote(projectId: Long, quoteKey: String): List<QuotePictureAssociation> =
        list(projectId).filter { it.quoteKey == quoteKey }

    fun removeByIds(associationIds: Collection<String>) {
        if (associationIds.isEmpty()) return
        val ids = associationIds.toSet()
        val root = readRoot()
        var changed = false
        val keys = root.keys().asSequence().toList()
        for (key in keys) {
            val array = root.optJSONArray(key) ?: continue
            val next = JSONArray()
            for (i in 0 until array.length()) {
                val assoc = QuotePictureAssociation.fromJson(array.optJSONObject(i)) ?: continue
                if (assoc.associationId in ids) changed = true else next.put(assoc.toJson())
            }
            if (next.length() == 0) root.remove(key) else root.put(key, next)
        }
        if (changed) persist(root)
    }

    /** 被删引用（补充画面本身，或原话来源片段）对应的关联一并失效；删除候选来源本身不删关联（补充画面仍是有效引用）。 */
    fun removeForClip(projectId: Long, clipId: Long): Int {
        val root = readRoot()
        val key = projectId.toString()
        val array = root.optJSONArray(key) ?: return 0
        val next = JSONArray()
        var removed = 0
        for (i in 0 until array.length()) {
            val assoc = QuotePictureAssociation.fromJson(array.optJSONObject(i)) ?: continue
            if (assoc.insertedClipId == clipId || assoc.quoteClipId == clipId) {
                removed += 1
            } else {
                next.put(assoc.toJson())
            }
        }
        if (removed > 0) {
            if (next.length() == 0) root.remove(key) else root.put(key, next)
            persist(root)
        }
        return removed
    }

    fun clearProject(projectId: Long) {
        val root = readRoot()
        if (root.has(projectId.toString())) {
            root.remove(projectId.toString())
            persist(root)
        }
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
        const val KEY = "quote_picture_associations_v1"
    }
}
