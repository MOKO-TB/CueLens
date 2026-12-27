package com.cuelens.app.edit

import com.cuelens.app.data.KeyValueStore
import org.json.JSONArray
import org.json.JSONObject

/** 自动听写返回的一句字幕（与 ASR 输出一一对应，纯值对象）。 */
data class TranscriptionSuggestionCue(
    val startMs: Long,
    val endMs: Long,
    val textZh: String,
    val textEn: String = ""
)

/**
 * 迟到的自动听写结果：当用户在听写期间手动修改或清空了场记/字幕时，结果不会写回素材，
 * 而是作为「可选建议」持久化，等待用户显式采用或忽略。
 */
data class PendingTranscriptionSuggestion(
    val projectId: Long,
    val clipId: Long,
    val taskGeneration: Long,
    val voiceText: String,
    val cues: List<TranscriptionSuggestionCue>,
    val reason: LateWriteReason,
    val createdAtMs: Long
) {
    val reasonLabel: String get() = reason.label

    companion object {
        fun fromAsr(
            token: BackgroundAnalysisToken,
            voiceText: String,
            cues: List<TranscriptionSuggestionCue>,
            reason: LateWriteReason,
            createdAtMs: Long
        ): PendingTranscriptionSuggestion = PendingTranscriptionSuggestion(
            projectId = token.projectId,
            clipId = token.clipId,
            taskGeneration = token.taskGeneration,
            voiceText = voiceText.trim(),
            cues = cues,
            reason = reason,
            createdAtMs = createdAtMs
        )
    }
}

/**
 * 迟到建议的持久化（既有 `cuelens_settings` 的 `edit_protect_suggestions_v1` 键，JSON 对象：
 * `"<projectId>:<clipId>" -> suggestion`）。同一素材只保留最新一条建议；断开/重启后仍可看到。
 */
internal class PendingSuggestionStore(
    private val store: KeyValueStore
) {
    fun save(suggestion: PendingTranscriptionSuggestion) {
        val root = readRoot()
        root.put(
            key(suggestion.projectId, suggestion.clipId),
            JSONObject()
                .put("projectId", suggestion.projectId)
                .put("clipId", suggestion.clipId)
                .put("taskGeneration", suggestion.taskGeneration)
                .put("voiceText", suggestion.voiceText)
                .put("reason", suggestion.reason.name)
                .put("createdAtMs", suggestion.createdAtMs)
                .put(
                    "cues",
                    JSONArray().apply {
                        suggestion.cues.forEach { cue ->
                            put(
                                JSONObject()
                                    .put("startMs", cue.startMs)
                                    .put("endMs", cue.endMs)
                                    .put("textZh", cue.textZh)
                                    .put("textEn", cue.textEn)
                            )
                        }
                    }
                )
        )
        store.putString(KEY, root.toString())
    }

    fun list(projectId: Long): List<PendingTranscriptionSuggestion> {
        val root = readRoot()
        val out = mutableListOf<PendingTranscriptionSuggestion>()
        val keys = root.keys()
        while (keys.hasNext()) {
            val obj = root.optJSONObject(keys.next()) ?: continue
            if (obj.optLong("projectId", -1L) != projectId) continue
            parse(obj)?.let { out += it }
        }
        return out.sortedWith(compareBy({ it.createdAtMs }, { it.clipId }))
    }

    fun find(projectId: Long, clipId: Long): PendingTranscriptionSuggestion? {
        val obj = readRoot().optJSONObject(key(projectId, clipId)) ?: return null
        return parse(obj)
    }

    fun remove(projectId: Long, clipId: Long): Boolean {
        val root = readRoot()
        if (!root.has(key(projectId, clipId))) return false
        root.remove(key(projectId, clipId))
        persist(root)
        return true
    }

    /** 删除素材时清理迟到建议，避免已删素材仍显示建议。 */
    fun removeForClip(projectId: Long, clipId: Long) {
        remove(projectId, clipId)
    }

    fun clearProject(projectId: Long) {
        val root = readRoot()
        val keys = root.keys().asSequence().filter { k ->
            root.optJSONObject(k)?.optLong("projectId", -1L) == projectId
        }.toList()
        if (keys.isEmpty()) return
        keys.forEach { root.remove(it) }
        persist(root)
    }

    private fun parse(obj: JSONObject): PendingTranscriptionSuggestion? {
        val projectId = obj.optLong("projectId", -1L)
        val clipId = obj.optLong("clipId", -1L)
        if (projectId <= 0L || clipId <= 0L) return null
        val voiceText = obj.optString("voiceText", "").trim()
        val arr = obj.optJSONArray("cues") ?: JSONArray()
        val cues = (0 until arr.length()).mapNotNull { i ->
            val c = arr.optJSONObject(i) ?: return@mapNotNull null
            TranscriptionSuggestionCue(
                startMs = c.optLong("startMs", 0L),
                endMs = c.optLong("endMs", 0L),
                textZh = c.optString("textZh", ""),
                textEn = c.optString("textEn", "")
            )
        }.filter { it.textZh.isNotBlank() || it.textEn.isNotBlank() }
        if (voiceText.isEmpty() && cues.isEmpty()) return null
        return PendingTranscriptionSuggestion(
            projectId = projectId,
            clipId = clipId,
            taskGeneration = obj.optLong("taskGeneration", 0L),
            voiceText = voiceText,
            cues = cues,
            reason = runCatching { LateWriteReason.valueOf(obj.optString("reason", "")) }
                .getOrDefault(LateWriteReason.VOICE_EDITED),
            createdAtMs = obj.optLong("createdAtMs", 0L)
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

    private fun key(projectId: Long, clipId: Long): String = "$projectId:$clipId"

    companion object {
        const val KEY = "edit_protect_suggestions_v1"
    }
}
