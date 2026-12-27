package com.cuelens.app.bundle

import com.cuelens.app.data.ClipEntity
import com.cuelens.app.meaning.MeaningProjectState
import com.cuelens.app.meaning.MeaningSemantics
import com.cuelens.app.model.ShotGoalCodec
import com.cuelens.app.model.ShotGoalProjectState
import com.cuelens.app.quote.QuoteReshootContext
import com.cuelens.app.replace.PictureFitMode
import com.cuelens.app.replace.PictureReplacementAssociation
import com.cuelens.app.replace.PictureReplacementSemantics
import com.cuelens.app.reshoot.PendingReshootRecord
import com.cuelens.app.reshoot.ReshootInsertSlot
import org.json.JSONObject

/**
 * v0.17.1（任务卡 11 集成）· 便携工程包可选扩展段 `editStateV1`。
 *
 * 任务卡 01/02 新增的「用户确认 / 待办」状态保存在本机既有 `cuelens_settings` SharedPreferences
 * （`shot_goal_project_<id>_v1`、`edit_protect_pending_reshoots_v1`），不改 Room schema。为了让旧工程
 * 导出工程包再导入后仍能保留这些用户成果，工程包新增**可选**顶层键 `editStateV1`：
 * - [shotGoal]：用户确认的分镜目标关联、叙事用途确认与已移除候选；`sourceKey` 在包内统一归一化为
 *   相对媒体文件名（不泄漏本机绝对路径）；
 * - [pendingReshoot]：待预览补拍任务（原位置锚点、候选片段、重新选定的插入位置），候选路径同样归一化。
 *
 * 兼容策略（FORMAT_VERSION 仍为 1，dbSchemaVersion 19，Room v19 零迁移）：
 * - v0.17.0 及以前导出的工程包没有 `editStateV1` 键 → 解码为 null；导入后 8 张表完整，旧自动关联退回候选，
 *   用户可重新确认，不报错；
 * - v0.17.0 客户端读取 v0.17.1 导出的包时按名取 8 张表字段、忽略未知键，仍可导入（确认/待办不随包过去）；
 * - v0.17.1 导入时按新 `projectId / slotId / clipId` 与解包后的新媒体路径重映射；媒体缺失或目标无效的记录
 *   安全丢弃，不产生指向错误素材或错误槽位的关联。
 */
data class BundleEditState(
    val shotGoal: ShotGoalProjectState? = null,
    val pendingReshoot: BundlePendingReshoot? = null,
    /** 任务卡 07：只换画面、保留原声的关联（可选；旧包没有该键 → 空列表，旧客户端忽略未知键）。 */
    val pictureReplacements: List<BundlePictureReplacement> = emptyList(),
    /**
     * 任务卡 08（v0.19.0 集成）：原意检查的可追溯原句记录（用户确认 / 修正过的原句、原始转写基线）。
     * 只携带 [MeaningProjectState.sources]（无文件路径、无设备信息）；人工确认（保留当前剪法 / 授权改写 /
     * 已核对新画面）绑定源工程的剪辑版本指纹，不随包迁移，导入后按新工程重新计算提示。
     * 旧包没有该键 → null；旧客户端忽略未知键。
     */
    val meaningState: MeaningProjectState? = null
) {
    fun isEmpty(): Boolean {
        val goalEmpty = shotGoal == null ||
            (shotGoal.targets.isEmpty() && shotGoal.purposes.isEmpty() && shotGoal.dismissed.isEmpty())
        val meaningEmpty = meaningState == null ||
            (meaningState.sources.isEmpty() && meaningState.decisions.isEmpty())
        return goalEmpty && pendingReshoot == null && pictureReplacements.isEmpty() && meaningEmpty
    }
}

/**
 * 任务卡 07 · 换画面关联的包内形态：主片 / 补充片文件路径归一化为相对媒体名（不泄漏本机绝对路径），
 * 片段 ID 仍为导出工程的原 ID，导入时按 clipIdMap 重映射；`associationId` 在导入时按新工程与新主片重新生成。
 * 旧客户端（v0.18.x 及以前）读取 `editStateV1` 时只识别 shotGoal / pendingReshoot，会忽略本段并仅恢复原画面；
 * 原声、时间线与 04 插入语义不受影响，但需在新版重新设置换画面（兼容限制，见交付报告）。
 */
data class BundlePictureReplacement(
    val associationId: String,
    val mainClipId: Long,
    val mainFilePathRel: String,
    val targetStartMs: Long,
    val targetEndMs: Long,
    val supplementClipId: Long,
    val supplementFilePathRel: String,
    val sourceStartMs: Long,
    val sourceEndMs: Long,
    val fitMode: String,
    val version: Int,
    val createdAtMs: Long,
    val updatedAtMs: Long
)

/** 待预览补拍任务的包内形态：路径字段为相对媒体文件名，片段 / 槽位 ID 仍为导出工程的原 ID（导入时重映射）。 */
data class BundlePendingReshoot(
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
    val candidateFilePathRel: String,
    val createdAtMs: Long,
    val updatedAtMs: Long,
    /** 任务卡 04：由原话发起的补拍携带的句子定位信息（可选；旧包没有该键 → null）。 */
    val quote: QuoteReshootContext? = null
)

/** 导入时重映射后的结果（`sourceKey` / `candidateFilePath` 已替换为新工程的绝对路径）。 */
internal data class RemappedBundleEditState(
    val shotGoal: ShotGoalProjectState?,
    val pendingReshoot: PendingReshootRecord?,
    val pictureReplacements: List<PictureReplacementAssociation> = emptyList(),
    /** 任务卡 08：原句记录已按新 `projectId / clipId / utteranceKey` 重映射；人工确认不随包（decisions 为空）。 */
    val meaningState: MeaningProjectState? = null
)

/** 本地持久化记录 → 包内形态（尚未归一化路径；归一化在 [ProjectBundleCodec.encodeSnapshot] 中完成）。 */
internal fun PendingReshootRecord.toBundlePendingReshoot(): BundlePendingReshoot = BundlePendingReshoot(
    taskId = taskId,
    slotId = slotId,
    title = title,
    shotType = shotType,
    guidance = guidance,
    previousId = previousId,
    nextId = nextId,
    replaceId = replaceId,
    insertSlot = insertSlot,
    candidateClipId = candidateClipId,
    candidateFilePathRel = candidateFilePath,
    createdAtMs = createdAtMs,
    updatedAtMs = updatedAtMs,
    quote = quote
)

internal object BundleEditStateCodec {
    private const val KEY = "editStateV1"
    private const val KEY_SHOT_GOAL = "shotGoal"
    private const val KEY_PENDING = "pendingReshoot"
    private const val KEY_PICTURE = PictureReplacementSemantics.BUNDLE_STATE_KEY
    private const val KEY_MEANING = MeaningSemantics.BUNDLE_STATE_KEY

    /** 编码可选扩展段；若状态为空返回 null（不写该键，保持与旧包相同的 JSON 形态）。 */
    fun encodeNormalized(
        state: BundleEditState?,
        clips: List<ClipEntity>
    ): JSONObject? {
        if (state == null || state.isEmpty()) return null
        val root = JSONObject()
        val normalizedGoal = state.shotGoal?.let { normalizeShotGoal(it, clips) }
        if (normalizedGoal != null &&
            (normalizedGoal.targets.isNotEmpty() || normalizedGoal.purposes.isNotEmpty() || normalizedGoal.dismissed.isNotEmpty())
        ) {
            root.put(KEY_SHOT_GOAL, JSONObject(ShotGoalCodec.encode(normalizedGoal)))
        }
        val pending = state.pendingReshoot
        if (pending != null) {
            root.put(KEY_PENDING, encodePending(pending))
        }
        val replacements = state.pictureReplacements.mapNotNull { p ->
            val main = clips.firstOrNull { it.id == p.mainClipId } ?: return@mapNotNull null
            val supp = clips.firstOrNull { it.id == p.supplementClipId }
            JSONObject()
                .put("associationId", p.associationId)
                .put("mainClipId", p.mainClipId)
                .put("mainFilePath", ProjectBundleCodec.toRelativeMediaName(p.mainFilePathRel.ifBlank { main.filePath }))
                .put("targetStartMs", p.targetStartMs)
                .put("targetEndMs", p.targetEndMs)
                .put("supplementClipId", p.supplementClipId)
                .put("supplementFilePath", ProjectBundleCodec.toRelativeMediaName(p.supplementFilePathRel.ifBlank { supp?.filePath.orEmpty() }))
                .put("sourceStartMs", p.sourceStartMs)
                .put("sourceEndMs", p.sourceEndMs)
                .put("fitMode", p.fitMode)
                .put("version", p.version)
                .put("createdAtMs", p.createdAtMs)
                .put("updatedAtMs", p.updatedAtMs)
        }
        if (replacements.isNotEmpty()) {
            root.put(KEY_PICTURE, JSONObject().put("version", PictureReplacementSemantics.VERSION).put("associations", org.json.JSONArray(replacements)))
        }
        // 任务卡 08：只携带可追溯原句记录（原始 / 修正 / 确认原句），不携带绑定源工程剪辑版本的
        // 人工确认（decisions）；纯 JSON 无文件路径 / 设备信息。
        val meaningSources = state.meaningState?.sources.orEmpty()
        if (meaningSources.isNotEmpty()) {
            val meaning = MeaningProjectState(
                projectId = state.meaningState?.projectId ?: 0L,
                sources = meaningSources,
                decisions = emptyList()
            )
            root.put(KEY_MEANING, meaning.toJson())
        }
        return root.takeIf { it.length() > 0 }
    }

    fun decode(obj: JSONObject?): BundleEditState? {
        if (obj == null) return null
        val goal = obj.optJSONObject(KEY_SHOT_GOAL)?.let { ShotGoalCodec.decode(it.toString()) }
            ?.takeIf { it.targets.isNotEmpty() || it.purposes.isNotEmpty() || it.dismissed.isNotEmpty() }
        val pending = obj.optJSONObject(KEY_PENDING)?.let(::decodePending)
        val picture = decodePictureReplacements(obj.optJSONObject(KEY_PICTURE))
        val meaning = obj.optJSONObject(KEY_MEANING)?.let { MeaningProjectState.fromJson(it) }
            ?.takeIf { it.sources.isNotEmpty() || it.decisions.isNotEmpty() }
        return BundleEditState(shotGoal = goal, pendingReshoot = pending, pictureReplacements = picture, meaningState = meaning)
            .takeIf { !it.isEmpty() }
    }

    /** 原句记录随包时按新 `projectId / clipId / utteranceKey` 重映射；来源片段缺失或键无法解析的记录安全丢弃。 */
    internal fun remapMeaningState(
        state: MeaningProjectState?,
        newProjectId: Long,
        clipIdMap: Map<Long, Long>
    ): MeaningProjectState? {
        if (state == null) return null
        val sources = state.sources.mapNotNull { src ->
            val newClipId = clipIdMap[src.clipId] ?: return@mapNotNull null
            val newKey = remapMeaningUtteranceKey(src.utteranceKey, clipIdMap) ?: return@mapNotNull null
            val keyClipIds = meaningKeyClipIds(newKey)
            // 键里的片段 ID 必须与记录自身的片段一致，避免把原句挂到错误片段上。
            if (keyClipIds.isEmpty() || keyClipIds.any { it != newClipId }) return@mapNotNull null
            src.copy(projectId = newProjectId, clipId = newClipId, utteranceKey = newKey)
        }
        if (sources.isEmpty()) return null
        // 人工确认绑定源工程的剪辑版本指纹（含 projectId / 旧片段 ID / 换画面关联 ID），导入后必然失效：
        // 不迁移旧确认，由新工程重新检查提示，避免把旧版本的「跳过 / 授权改写」误套到导入工程。
        return MeaningProjectState(projectId = newProjectId, sources = sources, decisions = emptyList())
    }

    private fun remapMeaningUtteranceKey(key: String, clipIdMap: Map<Long, Long>): String? {
        val parts = key.split("+")
        if (parts.isEmpty() || parts.any { it.isBlank() }) return null
        val mapped = parts.map { part ->
            when {
                part.startsWith("cue:") -> {
                    val rest = part.removePrefix("cue:")
                    val sep = rest.indexOf(':')
                    if (sep <= 0) return null
                    val oldId = rest.substring(0, sep).toLongOrNull() ?: return null
                    val newId = clipIdMap[oldId] ?: return null
                    "cue:$newId${rest.substring(sep)}"
                }
                part.startsWith("clip:") -> {
                    val oldId = part.removePrefix("clip:").toLongOrNull() ?: return null
                    val newId = clipIdMap[oldId] ?: return null
                    "clip:$newId"
                }
                else -> return null
            }
        }
        return mapped.joinToString("+")
    }

    private fun meaningKeyClipIds(key: String): List<Long> = key.split("+").mapNotNull { part ->
        when {
            part.startsWith("cue:") -> part.removePrefix("cue:").substringBefore(':').toLongOrNull()
            part.startsWith("clip:") -> part.removePrefix("clip:").toLongOrNull()
            else -> null
        }
    }

    private fun decodePictureReplacements(obj: JSONObject?): List<BundlePictureReplacement> {
        if (obj == null) return emptyList()
        val arr = obj.optJSONArray("associations") ?: return emptyList()
        val out = mutableListOf<BundlePictureReplacement>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optString("associationId", "").ifBlank { "replace-bundle-$i-$i" }
            val mainId = o.optLong("mainClipId", -1L)
            val suppId = o.optLong("supplementClipId", -1L)
            if (mainId <= 0L || suppId <= 0L) continue
            out += BundlePictureReplacement(
                associationId = id,
                mainClipId = mainId,
                mainFilePathRel = o.optString("mainFilePath", ""),
                targetStartMs = o.optLong("targetStartMs", 0L).coerceAtLeast(0L),
                targetEndMs = o.optLong("targetEndMs", 0L).coerceAtLeast(0L),
                supplementClipId = suppId,
                supplementFilePathRel = o.optString("supplementFilePath", ""),
                sourceStartMs = o.optLong("sourceStartMs", 0L).coerceAtLeast(0L),
                sourceEndMs = o.optLong("sourceEndMs", 0L).coerceAtLeast(0L),
                fitMode = o.optString("fitMode", "FIT"),
                version = o.optInt("version", PictureReplacementSemantics.VERSION),
                createdAtMs = o.optLong("createdAtMs", 0L),
                updatedAtMs = o.optLong("updatedAtMs", 0L)
            )
        }
        return out
    }

    /**
     * 包内 `sourceKey` 归一化为相对媒体文件名：
     * - 与某片段 `filePath` 完全相同 → 该片段相对名；
     * - `clip:<id>` 兜底键 → 对应片段的相对名；
     * - 其它（已是相对名或来源片段已删除）→ 仅保留文件名部分；空串丢弃。
     */
    fun normalizeSourceKey(raw: String, clips: List<ClipEntity>): String? {
        val key = raw.trim()
        if (key.isEmpty()) return null
        val direct = clips.firstOrNull { it.filePath.trim() == key }
        if (direct != null) {
            return ProjectBundleCodec.toRelativeMediaName(direct.filePath).takeIf { it.isNotBlank() }
        }
        if (key.startsWith("clip:")) {
            val id = key.removePrefix("clip:").toLongOrNull() ?: return null
            val clip = clips.firstOrNull { it.id == id } ?: return null
            return ProjectBundleCodec.toRelativeMediaName(clip.filePath).takeIf { it.isNotBlank() }
        }
        return ProjectBundleCodec.toRelativeMediaName(key).takeIf { it.isNotBlank() }
    }

    private fun normalizeShotGoal(state: ShotGoalProjectState, clips: List<ClipEntity>): ShotGoalProjectState {
        fun key(raw: String): String? = normalizeSourceKey(raw, clips)
        return ShotGoalProjectState(
            targets = state.targets.mapNotNull { t ->
                val k = key(t.sourceKey) ?: return@mapNotNull null
                t.copy(sourceKey = k)
            },
            purposes = state.purposes.mapNotNull { p ->
                val k = key(p.sourceKey) ?: return@mapNotNull null
                p.copy(sourceKey = k)
            },
            dismissed = state.dismissed.mapNotNull { d ->
                val k = key(d.sourceKey) ?: return@mapNotNull null
                d.copy(sourceKey = k)
            }
        )
    }

    private fun encodePending(p: BundlePendingReshoot): JSONObject = JSONObject()
        .put("taskId", p.taskId)
        .put("slotId", p.slotId ?: JSONObject.NULL)
        .put("title", p.title)
        .put("shotType", p.shotType ?: JSONObject.NULL)
        .put("guidance", p.guidance)
        .put("previousId", p.previousId ?: JSONObject.NULL)
        .put("nextId", p.nextId ?: JSONObject.NULL)
        .put("replaceId", p.replaceId ?: JSONObject.NULL)
        .put("insertSlot", p.insertSlot?.encode() ?: JSONObject.NULL)
        .put("candidateClipId", p.candidateClipId)
        .put("candidateFilePath", ProjectBundleCodec.toRelativeMediaName(p.candidateFilePathRel))
        .put("createdAtMs", p.createdAtMs)
        .put("updatedAtMs", p.updatedAtMs)
        .put("quote", p.quote?.toJson() ?: JSONObject.NULL)

    private fun decodePending(o: JSONObject): BundlePendingReshoot? {
        val candidateClipId = o.optLong("candidateClipId", -1L)
        if (candidateClipId <= 0L) return null
        return BundlePendingReshoot(
            taskId = o.optString("taskId", ""),
            slotId = o.optLongOrNull("slotId"),
            title = o.optString("title", ""),
            shotType = o.optStringOrNull("shotType"),
            guidance = o.optString("guidance", ""),
            previousId = o.optLongOrNull("previousId"),
            nextId = o.optLongOrNull("nextId"),
            replaceId = o.optLongOrNull("replaceId"),
            insertSlot = ReshootInsertSlot.decode(o.optStringOrNull("insertSlot")),
            candidateClipId = candidateClipId,
            candidateFilePathRel = ProjectBundleCodec.toRelativeMediaName(o.optString("candidateFilePath", "")),
            createdAtMs = o.optLong("createdAtMs", 0L),
            updatedAtMs = o.optLong("updatedAtMs", 0L),
            quote = QuoteReshootContext.fromJson(o.optJSONObject("quote"))
        )
    }

    private fun JSONObject.optLongOrNull(name: String): Long? =
        if (isNull(name)) null else optLong(name, 0L).takeIf { it > 0L }

    private fun JSONObject.optStringOrNull(name: String): String? =
        if (isNull(name)) null else optString(name, "").ifBlank { null }
}
