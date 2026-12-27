package com.cuelens.app.replace

import com.cuelens.app.data.KeyValueStore
import org.json.JSONArray
import org.json.JSONObject

/**
 * 任务卡 07 · 「只换画面，保留原声」关联持久化。
 *
 * 沿用既有 `cuelens_settings` SharedPreferences（键 `picture_replacements_v1`，按项目 id 分组），
 * 不新增存储文件、不改 Room schema（保持 v19）。与 [com.cuelens.app.quote.QuoteAssociationStore] 同风格：
 * 每次写入即时 commit（KeyValueStore.commit 同步落盘）；损坏 JSON 安全降级为空。
 */
internal class PictureReplacementStore(
    private val store: KeyValueStore
) {
    @Synchronized
    fun save(association: PictureReplacementAssociation) {
        val root = readRoot()
        val key = association.projectId.toString()
        val array = root.optJSONArray(key) ?: JSONArray()
        val next = JSONArray()
        var replaced = false
        for (i in 0 until array.length()) {
            val existing = PictureReplacementAssociation.fromJson(array.optJSONObject(i))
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

    @Synchronized
    fun saveAll(associations: List<PictureReplacementAssociation>) {
        associations.groupBy { it.projectId }.forEach { (_, list) ->
            list.forEach { save(it) }
        }
    }

    @Synchronized
    fun list(projectId: Long): List<PictureReplacementAssociation> {
        val array = readRoot().optJSONArray(projectId.toString()) ?: return emptyList()
        val out = mutableListOf<PictureReplacementAssociation>()
        for (i in 0 until array.length()) {
            PictureReplacementAssociation.fromJson(array.optJSONObject(i))?.let { out += it }
        }
        return out.sortedWith(compareBy({ it.createdAtMs }, { it.associationId }))
    }

    @Synchronized
    fun all(): List<PictureReplacementAssociation> {
        val root = readRoot()
        val keys = root.keys()
        val out = mutableListOf<PictureReplacementAssociation>()
        while (keys.hasNext()) {
            val array = root.optJSONArray(keys.next()) ?: continue
            for (i in 0 until array.length()) {
                PictureReplacementAssociation.fromJson(array.optJSONObject(i))?.let { out += it }
            }
        }
        return out.sortedWith(compareBy({ it.createdAtMs }, { it.associationId }))
    }

    @Synchronized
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
                val assoc = PictureReplacementAssociation.fromJson(array.optJSONObject(i)) ?: continue
                if (assoc.associationId in ids) changed = true else next.put(assoc.toJson())
            }
            if (next.length() == 0) root.remove(key) else root.put(key, next)
        }
        if (changed) persist(root)
    }

    /** 被删片段若作为主片或补充画面被引用：对应关联失效，直接移除（只删关联记录，不动任何媒体文件）。 */
    @Synchronized
    fun removeForClip(projectId: Long, clipId: Long): Int {
        val root = readRoot()
        val key = projectId.toString()
        val array = root.optJSONArray(key) ?: return 0
        val next = JSONArray()
        var removed = 0
        for (i in 0 until array.length()) {
            val assoc = PictureReplacementAssociation.fromJson(array.optJSONObject(i)) ?: continue
            if (assoc.mainClipId == clipId || assoc.supplementClipId == clipId) {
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

    /** 原子替换某工程的整组关联（撤销 / 重做 / 工程包导入用）。 */
    @Synchronized
    fun replaceProject(projectId: Long, associations: List<PictureReplacementAssociation>) {
        val root = readRoot()
        val key = projectId.toString()
        if (associations.isEmpty()) {
            root.remove(key)
        } else {
            val next = JSONArray()
            associations.forEach { a -> next.put(a.copy(projectId = projectId).toJson()) }
            root.put(key, next)
        }
        persist(root)
    }

    @Synchronized
    fun clearProject(projectId: Long) {
        val root = readRoot()
        if (root.has(projectId.toString())) {
            root.remove(projectId.toString())
            persist(root)
        }
    }

    private fun readRoot(): JSONObject {
        val raw = store.getString(PictureReplacementSemantics.KEY)
        if (raw.isNullOrBlank()) return JSONObject()
        return runCatching { JSONObject(raw) }.getOrDefault(JSONObject())
    }

    private fun persist(root: JSONObject) {
        if (root.length() == 0) store.remove(PictureReplacementSemantics.KEY)
        else store.putString(PictureReplacementSemantics.KEY, root.toString())
    }
}
