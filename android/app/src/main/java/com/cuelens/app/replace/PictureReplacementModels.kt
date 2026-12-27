package com.cuelens.app.replace

import com.cuelens.app.data.ClipEntity
import com.cuelens.app.model.ManualRedactionRegion
import org.json.JSONObject

/**
 * 任务卡 07 · 「只换画面，保留原声」纯数据模型（无 Android 依赖，可 JVM 单测）。
 *
 * 语义版本 [PictureReplacementSemantics.VERSION] = 1：
 * - 主片（原话所在片段）保留原声与全部字幕 / 叠层；成片总时长不变；
 * - 主片源媒体区间 [targetStartMs, targetEndMs) 的画面被补充片画面替换；
 * - 补充片默认静音（本版本固定静音，不混入补充片原声，避免双声）；
 * - 补充片按其自身源媒体区间 [sourceStartMs, sourceEndMs) 以 1× 播放，实际使用长度 = 目标时段在主片当前速度下的成片时长；
 * - 补充画面应用补充片自己的脱敏框（绝不套用主片遮罩）；
 * - 首版只允许同一主片内互不重叠的目标区间。
 */
object PictureReplacementSemantics {
    const val VERSION: Int = 1
    const val KEY: String = "picture_replacements_v1"
    const val LABEL: String = "只换画面，保留原声（成片时长不变；补充片默认静音）"
    const val SEMANTICS: String = "REPLACE_PICTURE_KEEP_ORIGINAL_AUDIO"
    const val MIN_TARGET_MS: Long = 500L
    const val MIN_PLAY_MS: Long = 300L
    const val BUNDLE_STATE_KEY: String = "pictureReplacements"
}

/** 不同方向 / 比例时的补充画面画幅处理。 */
enum class PictureFitMode(val code: String, val label: String, val hint: String) {
    FIT("FIT", "等比适配（留边）", "完整显示补充画面，空白处留黑边；不裁切内容"),
    CROP("CROP", "等比铺满（裁切）", "填满主片画幅，超出部分居中裁掉");

    companion object {
        fun fromCodeSafe(raw: String?): PictureFitMode =
            entries.firstOrNull { it.code == raw || it.name == raw } ?: FIT
    }
}

/** 「只换画面，保留原声」关联（持久化在 cuelens_settings → picture_replacements_v1）。 */
data class PictureReplacementAssociation(
    val associationId: String,
    val projectId: Long,
    val mainClipId: Long,
    /** 主片源媒体目标区间 [targetStartMs, targetEndMs)；按主片当前裁剪 / 变速 / 拆分实时重算。 */
    val targetStartMs: Long,
    val targetEndMs: Long,
    val supplementClipId: Long,
    /** 补充片源媒体采用区间 [sourceStartMs, sourceEndMs)（实际使用前 targetPlayMs，多余部分不进入成片）。 */
    val sourceStartMs: Long,
    val sourceEndMs: Long,
    val fitMode: PictureFitMode = PictureFitMode.FIT,
    val version: Int = PictureReplacementSemantics.VERSION,
    val createdAtMs: Long = 0L,
    val updatedAtMs: Long = 0L
) {
    val targetDurationMs: Long get() = (targetEndMs - targetStartMs).coerceAtLeast(0L)
    val sourceDurationMs: Long get() = (sourceEndMs - sourceStartMs).coerceAtLeast(0L)

    fun toJson(): JSONObject = JSONObject()
        .put("associationId", associationId)
        .put("projectId", projectId)
        .put("mainClipId", mainClipId)
        .put("targetStartMs", targetStartMs)
        .put("targetEndMs", targetEndMs)
        .put("supplementClipId", supplementClipId)
        .put("sourceStartMs", sourceStartMs)
        .put("sourceEndMs", sourceEndMs)
        .put("fitMode", fitMode.code)
        .put("version", version)
        .put("createdAtMs", createdAtMs)
        .put("updatedAtMs", updatedAtMs)
        .put("semantics", PictureReplacementSemantics.SEMANTICS)

    companion object {
        fun fromJson(o: JSONObject?): PictureReplacementAssociation? {
            if (o == null) return null
            val id = o.optString("associationId", "").ifBlank { return null }
            val projectId = o.optLong("projectId", -1L)
            val mainClipId = o.optLong("mainClipId", -1L)
            val supplementClipId = o.optLong("supplementClipId", -1L)
            if (projectId <= 0L || mainClipId <= 0L || supplementClipId <= 0L) return null
            return PictureReplacementAssociation(
                associationId = id,
                projectId = projectId,
                mainClipId = mainClipId,
                targetStartMs = o.optLong("targetStartMs", 0L).coerceAtLeast(0L),
                targetEndMs = o.optLong("targetEndMs", 0L).coerceAtLeast(0L),
                supplementClipId = supplementClipId,
                sourceStartMs = o.optLong("sourceStartMs", 0L).coerceAtLeast(0L),
                sourceEndMs = o.optLong("sourceEndMs", 0L).coerceAtLeast(0L),
                fitMode = PictureFitMode.fromCodeSafe(o.optString("fitMode", "FIT")),
                version = o.optInt("version", PictureReplacementSemantics.VERSION),
                createdAtMs = o.optLong("createdAtMs", 0L),
                updatedAtMs = o.optLong("updatedAtMs", 0L)
            )
        }
    }
}

/** 新建草稿（试放页「只换画面，保留原声」确认前不写库）。 */
data class PictureReplacementDraft(
    val projectId: Long,
    val mainClipId: Long,
    val targetStartMs: Long,
    val targetEndMs: Long,
    val supplementClipId: Long,
    val sourceStartMs: Long,
    val sourceEndMs: Long,
    val fitMode: PictureFitMode = PictureFitMode.FIT,
    /** 编辑既有无效关联时可排除自身做重叠检查（首版暂未开放界面编辑，保留给后续）。 */
    val excludeAssociationId: String? = null,
    val existingAssociationId: String? = null
)

enum class ReplacementIssueCode {
    PROJECT_MISSING,
    MAIN_CLIP_MISSING,
    MAIN_CLIP_NOT_INCLUDED,
    MAIN_FILE_MISSING,
    TARGET_OUTSIDE_CLIP,
    TARGET_TOO_SHORT,
    TARGET_OVERLAP,
    SUPPLEMENT_MISSING,
    SUPPLEMENT_FILE_MISSING,
    SUPPLEMENT_SAME_SOURCE,
    SUPPLEMENT_RANGE_INVALID,
    SUPPLEMENT_TOO_SHORT,
    SUPPLEMENT_OVERLAP,
    REDACTION_NOT_VERIFIED,
    UNREADABLE
}

data class ReplacementIssue(
    val code: ReplacementIssueCode,
    val message: String
)

enum class ReplacementStatus { VALID, INVALID }

/** 解析结果：播放器、导出器、发布前检查共用同一份映射（由 [PictureReplacementEngine.resolveAll] 生成）。 */
data class ResolvedPictureReplacement(
    val association: PictureReplacementAssociation,
    val status: ReplacementStatus,
    val issues: List<ReplacementIssue> = emptyList(),
    val mainClip: ClipEntity? = null,
    val supplementClip: ClipEntity? = null,
    /** 实际生效的目标源媒体区间（= association 目标区间，须完整落在 mainClip 有效窗口内）。 */
    val targetStartMs: Long = 0L,
    val targetEndMs: Long = 0L,
    /** 目标时段在主片当前速度下的成片时长（= 补充片实际使用长度，补充片以 1× 播放）。 */
    val targetPlayMs: Long = 0L,
    /** 目标时段在「主片片段内」的成片相对区间 [targetOutputStartMs, targetOutputEndMs)。 */
    val targetOutputStartMs: Long = 0L,
    val targetOutputEndMs: Long = 0L,
    /** 主片在整条时间线上的成片全局区间（来自共享时间线窗口）。 */
    val mainGlobalStartMs: Long = 0L,
    val mainGlobalEndMs: Long = 0L,
    val mainSpeed: Float = 1f,
    /** 替换在整条时间线上的成片全局区间 [globalOutputStartMs, globalOutputEndMs)。 */
    val globalOutputStartMs: Long = 0L,
    val globalOutputEndMs: Long = 0L,
    /** 补充片实际使用的源区间（从 sourceStart 起 targetPlayMs 长，不超出所选源范围）。 */
    val effectiveSourceStartMs: Long = 0L,
    val effectiveSourceEndMs: Long = 0L,
    /** 主片被拆分后自动跟随到同一源文件的另一半片段（mainClip 即跟随后的片段）。 */
    val followedSplit: Boolean = false,
    /** 补充画面自身脱敏框（按补充片 own JSON 解码；需再按敏感信息总开关过滤后渲染）。 */
    val supplementRedactionRegions: List<ManualRedactionRegion> = emptyList(),
    val redactionVerified: Boolean = true,
    val supplementFitMode: PictureFitMode = PictureFitMode.FIT
) {
    val isExportable: Boolean get() = status == ReplacementStatus.VALID && redactionVerified
    val associationId: String get() = association.associationId
    val mainClipId: Long get() = mainClip?.id ?: association.mainClipId
    val supplementClipId: Long get() = supplementClip?.id ?: association.supplementClipId

    /** 播放器已裁去补充片起点，seek 使用选区内的时间，脱敏框仍用原素材时间。 */
    fun playbackOffsetMs(globalMs: Long): Long {
        val span = (effectiveSourceEndMs - effectiveSourceStartMs).coerceAtLeast(1L)
        return (globalMs.coerceAtLeast(globalOutputStartMs) - globalOutputStartMs).coerceAtMost(span - 1)
    }

    fun supplementSourceMs(globalMs: Long): Long = effectiveSourceStartMs + playbackOffsetMs(globalMs)
}

/** 草稿校验结果。 */
data class PictureReplacementValidation(
    val valid: Boolean,
    val issues: List<ReplacementIssue> = emptyList(),
    val targetPlayMs: Long = 0L,
    val mainPlayMs: Long = 0L,
    val targetOutputStartMs: Long = 0L,
    val targetOutputEndMs: Long = 0L,
    val effectiveSourceStartMs: Long = 0L,
    val effectiveSourceEndMs: Long = 0L
) {
    val conflict: Boolean get() = issues.any { it.code == ReplacementIssueCode.TARGET_OVERLAP || it.code == ReplacementIssueCode.SUPPLEMENT_OVERLAP }
    val shortfallMs: Long get() = (targetPlayMs - (effectiveSourceEndMs - effectiveSourceStartMs).coerceAtLeast(0L)).coerceAtLeast(0L)
}
