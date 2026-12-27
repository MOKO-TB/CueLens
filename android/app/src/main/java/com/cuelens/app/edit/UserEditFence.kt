package com.cuelens.app.edit

import com.cuelens.app.data.KeyValueStore
import org.json.JSONObject

/**
 * 任务卡 01 · 用户编辑围栏（纯 Kotlin，无 Android / Room 依赖，可 JVM 单测）。
 *
 * 后台分析（波形、视觉标签、自动听写、事实重建）与用户手动编辑会交错执行。本文件只负责「听写提交前」的判定：
 * - 每个片段记录三类单调版本：[ClipRevisionState.voiceRevision]、[ClipRevisionState.subtitleRevision]
 *   与 [ClipRevisionState.taskGeneration]（同一片段的听写任务代次）；
 * - 用户手动修改 / 主动清空场记或字幕时递增对应版本；
 * - 自动听写开始时取一个 [BackgroundAnalysisToken] 快照；提交时再次读取当前状态并由 [UserEditFenceEngine] 判定：
 *   * 素材/项目不匹配或已删除，或已有更新的任务代次 → 丢弃（连建议都不保存）；
 *   * 用户已编辑或主动清空过场记/字幕 → 只作为可选建议（[AutoTranscriptionDecision.SuggestOnly]），绝不覆盖；
 *   * 版本未变 → 才允许原子写入。
 *
 * 波形、视觉标签等后台结果不走听写提交，而是在仓库层做「按列 + 校验 projectId/clipId」的条件 UPDATE，
 * 天然不会覆盖任何用户可编辑字段。
 */
internal data class ClipRevisionState(
    val voiceRevision: Long = 0L,
    val subtitleRevision: Long = 0L,
    val taskGeneration: Long = 0L,
    val voiceExplicitlyCleared: Boolean = false,
    val subtitleExplicitlyCleared: Boolean = false
)

data class BackgroundAnalysisToken(
    val projectId: Long,
    val clipId: Long,
    val taskGeneration: Long,
    val voiceRevisionAtStart: Long,
    val subtitleRevisionAtStart: Long
)

enum class LateWriteReason(val label: String) {
    PROJECT_MISSING("项目已不存在"),
    CLIP_MISSING("素材已删除或不属于该项目"),
    TASK_SUPERSEDED("已有更新的分析任务"),
    VOICE_CLEARED("场记已被主动清空"),
    SUBTITLE_CLEARED("字幕已被主动清空"),
    SUBTITLE_EDITED("字幕已被手动修改"),
    VOICE_EDITED("场记已被手动修改")
}

internal sealed interface AutoTranscriptionDecision {
    /** 用户未在听写期间改动场记/字幕，任务代次仍有效：允许原子写入。 */
    data object Apply : AutoTranscriptionDecision

    /** 用户已编辑或清空：迟到结果只能保存为可选建议，等待用户显式采用或忽略。 */
    data class SuggestOnly(val reason: LateWriteReason) : AutoTranscriptionDecision

    /** 任务已过期（素材/项目不存在或已有新任务）：直接丢弃。 */
    data class Drop(val reason: LateWriteReason) : AutoTranscriptionDecision
}

internal object UserEditFenceEngine {

    fun decide(
        token: BackgroundAnalysisToken,
        clipExists: Boolean,
        clipProjectId: Long?,
        current: ClipRevisionState
    ): AutoTranscriptionDecision {
        if (!clipExists || clipProjectId == null || clipProjectId != token.projectId) {
            return AutoTranscriptionDecision.Drop(LateWriteReason.CLIP_MISSING)
        }
        if (current.taskGeneration != token.taskGeneration) {
            return AutoTranscriptionDecision.Drop(LateWriteReason.TASK_SUPERSEDED)
        }
        if (current.voiceExplicitlyCleared) {
            return AutoTranscriptionDecision.SuggestOnly(LateWriteReason.VOICE_CLEARED)
        }
        if (current.subtitleExplicitlyCleared) {
            return AutoTranscriptionDecision.SuggestOnly(LateWriteReason.SUBTITLE_CLEARED)
        }
        if (current.subtitleRevision != token.subtitleRevisionAtStart) {
            return AutoTranscriptionDecision.SuggestOnly(LateWriteReason.SUBTITLE_EDITED)
        }
        if (current.voiceRevision != token.voiceRevisionAtStart) {
            return AutoTranscriptionDecision.SuggestOnly(LateWriteReason.VOICE_EDITED)
        }
        return AutoTranscriptionDecision.Apply
    }
}

/**
 * 编辑围栏的持久化：存放在既有 `cuelens_settings` SharedPreferences 的 `edit_protect_fences_v1` 键。
 * 键为 `"<projectId>:<clipId>"`，值为版本状态 JSON。写入由仓库层 `editFenceMutex` 串行化。
 */
internal class UserEditFenceStore(
    private val store: KeyValueStore
) {
    fun state(projectId: Long, clipId: Long): ClipRevisionState {
        val root = readRoot()
        val obj = root.optJSONObject(key(projectId, clipId)) ?: return ClipRevisionState()
        return ClipRevisionState(
            voiceRevision = obj.optLong("voiceRevision", 0L),
            subtitleRevision = obj.optLong("subtitleRevision", 0L),
            taskGeneration = obj.optLong("taskGeneration", 0L),
            voiceExplicitlyCleared = obj.optBoolean("voiceExplicitlyCleared", false),
            subtitleExplicitlyCleared = obj.optBoolean("subtitleExplicitlyCleared", false)
        )
    }

    /** 开始一次后台分析：递增任务代次并记录当前的用户修改版本快照。 */
    fun beginAnalysisTask(projectId: Long, clipId: Long): BackgroundAnalysisToken {
        val current = state(projectId, clipId)
        val next = current.copy(taskGeneration = current.taskGeneration + 1L)
        writeState(projectId, clipId, next)
        return BackgroundAnalysisToken(
            projectId = projectId,
            clipId = clipId,
            taskGeneration = next.taskGeneration,
            voiceRevisionAtStart = next.voiceRevision,
            subtitleRevisionAtStart = next.subtitleRevision
        )
    }

    fun bumpVoiceEdit(projectId: Long, clipId: Long, cleared: Boolean): ClipRevisionState {
        val current = state(projectId, clipId)
        val next = current.copy(
            voiceRevision = current.voiceRevision + 1L,
            voiceExplicitlyCleared = cleared
        )
        writeState(projectId, clipId, next)
        return next
    }

    fun bumpSubtitleEdit(projectId: Long, clipId: Long, cleared: Boolean): ClipRevisionState {
        val current = state(projectId, clipId)
        val next = current.copy(
            subtitleRevision = current.subtitleRevision + 1L,
            subtitleExplicitlyCleared = cleared
        )
        writeState(projectId, clipId, next)
        return next
    }

    /** 素材删除 / 移出项目后清理围栏，避免残留状态污染后续判断。 */
    fun clearClip(projectId: Long, clipId: Long) {
        val root = readRoot()
        if (root.has(key(projectId, clipId))) {
            root.remove(key(projectId, clipId))
            persist(root)
        }
    }

    fun clearProject(projectId: Long) {
        val root = readRoot()
        val prefix = "$projectId:"
        val keys = root.keys().asSequence().filter { it.startsWith(prefix) }.toList()
        if (keys.isEmpty()) return
        keys.forEach { root.remove(it) }
        persist(root)
    }

    private fun readRoot(): JSONObject {
        val raw = store.getString(KEY)
        if (raw.isNullOrBlank()) return JSONObject()
        return runCatching { JSONObject(raw) }.getOrDefault(JSONObject())
    }

    private fun writeState(projectId: Long, clipId: Long, state: ClipRevisionState) {
        val root = readRoot()
        root.put(
            key(projectId, clipId),
            JSONObject()
                .put("voiceRevision", state.voiceRevision)
                .put("subtitleRevision", state.subtitleRevision)
                .put("taskGeneration", state.taskGeneration)
                .put("voiceExplicitlyCleared", state.voiceExplicitlyCleared)
                .put("subtitleExplicitlyCleared", state.subtitleExplicitlyCleared)
        )
        persist(root)
    }

    private fun persist(root: JSONObject) {
        if (root.length() == 0) store.remove(KEY) else store.putString(KEY, root.toString())
    }

    private fun key(projectId: Long, clipId: Long): String = "$projectId:$clipId"

    companion object {
        const val KEY = "edit_protect_fences_v1"
    }
}
