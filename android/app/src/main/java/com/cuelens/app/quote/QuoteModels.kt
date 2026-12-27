package com.cuelens.app.quote

import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.SubtitleCueEntity
import com.cuelens.app.reshoot.ReshootInsertSlot
import com.cuelens.app.search.UnifiedSearchHit
import org.json.JSONObject

/**
 * 任务卡 04 · 选原话，找画面，直接试放（v0.18.0）的纯 Kotlin 数据模型（不依赖 Android，可 JVM 单测）。
 *
 * 首版语义固定为 [SEMANTICS_INSERT_AFTER_QUOTE]：
 * 「插在原话后，会增加时长」——在句尾安全分割原话片段并新增一条候选的裁剪引用；
 * 只换画面、保留原声属于任务卡 07，本卡不实现也不冒充。
 */
object QuoteSemantics {
    const val VERSION: Int = 1
    const val INSERT_AFTER_QUOTE: String = "INSERT_AFTER_QUOTE_ADDS_DURATION"
    const val LABEL: String = "首版语义：插在原话后，会增加时长（不改原声、不做换画面）"

    const val MIN_SPAN_MS: Long = 500L
    const val MIN_CLIP_PLAY_MS: Long = 300L
    const val PREVIEW_CONTEXT_MS: Long = 2_000L
    const val DEFAULT_MAX_RANGE_MS: Long = 5_000L
    const val MAX_CANDIDATES: Int = 3
    const val SEARCH_HIT_LIMIT: Int = 80
}

enum class QuoteLineKind { TIMED_CUE, CLIP_LEVEL }

enum class QuoteLineState {
    /** 句子（或片段级文本）落在当前时间线有效区间内。 */
    IN_TIMELINE,

    /** 字幕时间码在当前裁剪范围之外：这句原话已被剪掉。 */
    CUT_AWAY
}

/** 候选的匹配依据来源（只说明「可能相关」，不宣称命中或语义正确）。 */
enum class QuoteMatchSource(val label: String) {
    SUBTITLE("字幕"),
    VOICE_NOTE("场记"),
    TAG("标签"),
    VISUAL_ANALYSIS("画面分析");

    companion object {
        fun fromNameSafe(raw: String?): QuoteMatchSource? = entries.firstOrNull { it.name == raw }
    }
}

enum class QuotePreviewMode(val label: String) {
    /** 试放衔接：原话/前一段收尾约 2 秒 + 选中范围 + 后续约 2 秒。 */
    SEQUENCE("试放衔接"),
    /** 循环预览候选范围。 */
    LOOP_CANDIDATE("循环候选")
}

/**
 * 插入点。除 [SentenceEnd] 外都是已有剪切点，不修改任何片段即可插入。
 *
 * [SentenceEnd.sourceClipId] 为原话所在片段，[splitSourceMs] 为句尾在原片时间轴上的位置；
 * 确认时按该点安全分割原话片段为前后两段，再把候选引用插在两段之间。
 */
sealed interface QuoteInsertAnchor {
    data class SentenceEnd(val sourceClipId: Long, val splitSourceMs: Long) : QuoteInsertAnchor
    data class AfterClip(val clipId: Long) : QuoteInsertAnchor
    data object TimelineStart : QuoteInsertAnchor
    data object TimelineEnd : QuoteInsertAnchor

    fun kind(): String = when (this) {
        is SentenceEnd -> "SENTENCE_END"
        is AfterClip -> "AFTER_CLIP"
        TimelineStart -> "TIMELINE_START"
        TimelineEnd -> "TIMELINE_END"
    }

    fun anchorClipId(): Long? = when (this) {
        is SentenceEnd -> sourceClipId
        is AfterClip -> clipId
        TimelineStart, TimelineEnd -> null
    }

    fun splitMs(): Long? = (this as? SentenceEnd)?.splitSourceMs
}

data class QuoteAnchorOption(
    val anchor: QuoteInsertAnchor,
    val label: String,
    /** 句尾不可安全分割时，最靠近原话的已有剪切点（本段末尾）。 */
    val isNearestCut: Boolean = false,
    /** 完整句尾，可安全分割。 */
    val isSentenceEnd: Boolean = false
)

/**
 * 原话条目：逐句字幕优先；某片段没有带时间码的字幕时，用场记 / 字幕草稿生成一条「片段级」。
 *
 * - 重复句不去重；[key]、[cueId]、[clipId]、源时间范围与文本全部保留；
 * - [timelineStartMs] / [timelineEndMs] 按当前裁剪、变速、排序实时换算；
 * - 修剪后落在有效范围外的句子保留在列表中但标记为 [QuoteLineState.CUT_AWAY]，不可按句尾分割。
 */
data class QuoteLine(
    val key: String,
    val kind: QuoteLineKind,
    val cueId: Long?,
    val clipId: Long,
    val sourceStartMs: Long?,
    val sourceEndMs: Long?,
    val timelineClipIndex: Int,
    val timelineStartMs: Long,
    val timelineEndMs: Long,
    val textZh: String,
    val textEn: String,
    val displayText: String,
    val state: QuoteLineState,
    val splitPossible: Boolean,
    val splitSourceMs: Long? = null,
    val clipEffectiveStartMs: Long = 0L,
    val clipEffectiveEndMs: Long = 0L
) {
    val isClipLevel: Boolean get() = kind == QuoteLineKind.CLIP_LEVEL
    val isCutAway: Boolean get() = state == QuoteLineState.CUT_AWAY
    val isInTimeline: Boolean get() = state == QuoteLineState.IN_TIMELINE

    /** 完整句尾锚点（可靠时）；否则 null，界面必须让用户选插入点。 */
    val defaultSentenceEndAnchor: QuoteInsertAnchor.SentenceEnd?
        get() = if (kind == QuoteLineKind.TIMED_CUE && splitPossible && splitSourceMs != null) {
            QuoteInsertAnchor.SentenceEnd(clipId, splitSourceMs)
        } else null

    /** 兼容别名：创建草稿时的默认锚点（不可靠句尾时为 null）。 */
    fun defaultAnchor(): QuoteInsertAnchor? = defaultSentenceEndAnchor

    /** 最靠近原话的已有剪切点：本段末尾。 */
    fun nearestCutAnchor(): QuoteInsertAnchor.AfterClip? = QuoteInsertAnchor.AfterClip(clipId)
}

/**
 * 一个候选素材（按片段聚合检索命中；同一源文件的多个引用只保留最优一项）。
 *
 * [usableStartMs]..[usableEndMs] 是候选片段当前有效裁剪窗口（「可用秒数」）；
 * 用户可把采用范围拖到窗口内的任意 >= 0.5 秒区间。
 */
data class QuoteCandidate(
    val key: String,
    val clipId: Long,
    val sourceKey: String,
    val manual: Boolean,
    val alreadyInEdit: Boolean,
    val timelineIndex: Int,
    val matchSources: List<QuoteMatchSource>,
    val matchedKeywords: List<String>,
    val basisLines: List<String>,
    val bestHit: UnifiedSearchHit?,
    val usableStartMs: Long,
    val usableEndMs: Long,
    val defaultRangeStartMs: Long,
    val defaultRangeEndMs: Long,
    val mediaReadable: Boolean,
    val relevanceNote: String
) {
    val usableDurationMs: Long get() = (usableEndMs - usableStartMs).coerceAtLeast(0L)

    /** 匹配依据来源文字，如「字幕 · 标签」。 */
    val matchSourceLabels: List<String> get() = matchSources.map { it.label }
}

/**
 * 采用草稿（默认只做草稿：可随意改候选、范围、插入点，时间线不变）。
 *
 * 携带生成草稿时的工程时间线指纹、相邻片段与所选句子的快照；
 * 确认时由 [QuotePictureEngine.validateDraft] 重新核对工程版本、原话、锁定、相邻片段、媒体可读性与有效范围。
 */
data class QuoteInsertDraft(
    val projectId: Long,
    val quoteKey: String,
    val quoteClipId: Long,
    val quoteCueId: Long?,
    val quoteKind: QuoteLineKind,
    val quoteSourceStartMs: Long?,
    val quoteSourceEndMs: Long?,
    val quoteTextZh: String,
    val quoteTextEn: String,
    val quoteDisplayText: String,
    val quoteTimelineStartMs: Long?,
    val quoteTimelineEndMs: Long?,
    val anchor: QuoteInsertAnchor?,
    val candidateClipId: Long,
    val rangeStartMs: Long,
    val rangeEndMs: Long,
    val projectFingerprint: String,
    val previousIncludedClipId: Long?,
    val nextIncludedClipId: Long?,
    val keywords: List<String> = emptyList(),
    val matchSources: List<QuoteMatchSource> = emptyList(),
    val basisLines: List<String> = emptyList(),
    val manualCandidate: Boolean = false
)

data class QuoteCueRewrite(
    val clipId: Long,
    val before: List<SubtitleCueEntity>,
    val after: List<SubtitleCueEntity>
)

/** 校验失败原因（中文用户文案 + 稳定枚举名，便于测试与 07 复用）。 */
enum class QuoteRejection(val message: String) {
    PROJECT_MISSING("工程或原话已不存在，未改动时间线。"),
    PROJECT_SWITCHED("当前工程已切换，未改动时间线。"),
    QUOTE_CHANGED("原话内容或时间码已变化，请重新选择句子。"),
    SOURCE_LOCKED("原话所在片段已锁定，未改动时间线。"),
    QUOTE_CUT_AWAY("这句原话已被剪掉，无法在句尾插入；请另选插入点或先恢复片段范围。"),
    NEIGHBORS_CHANGED("相邻片段已变化，请重新确认插入位置。"),
    PROJECT_CHANGED("工程时间线已变化，请重新确认后再插入。"),
    ANCHOR_REQUIRED("没有可靠句尾：请先选择插入点。"),
    ANCHOR_CHANGED("所选插入点已失效，请重新选择。"),
    SENTENCE_END_UNSAFE("句尾离剪切点太近，无法安全分割；请改用最近剪切点或另选插入点。"),
    CANDIDATE_MISSING("候选素材已不在当前工程中，请重新选择。"),
    CANDIDATE_IS_SOURCE("候选与当前原话来自同一素材，不能作为补充画面；请重新选择。"),
    CANDIDATE_UNREADABLE("候选素材文件不可读或已丢失，请重新选择素材或现场补拍。"),
    RANGE_INVALID("候选范围无效（需至少 0.5 秒且在源素材时长内），请重新拖动两端调整。"),
    SOURCE_UNREADABLE("原话所在片段文件不可读或已丢失，未改动时间线。")
}

/** 校验通过后的完整插入计划（纯数据，供原子提交、试放预览与 07 关联共用）。 */
data class QuoteInsertPlan(
    val projectId: Long,
    val draft: QuoteInsertDraft,
    val anchor: QuoteInsertAnchor,
    /** 实际分割点（按句尾并做 ±数毫秒取整，使分割前后成片时长之和与原来完全相等）；未分割时为 null。 */
    val splitMs: Long?,
    /** 分割后原话前半段（与源片段同 id，已含新裁剪/字幕草稿/高光分配）；未分割时为 null。 */
    val sourceLeft: ClipEntity?,
    /** 分割后原话后半段（id=0，等待入库）；未分割时为 null。 */
    val sourceRight: ClipEntity?,
    val sourceRightCues: List<SubtitleCueEntity>,
    val sourceCuesBefore: List<SubtitleCueEntity>,
    val sourceCuesAfterLeft: List<SubtitleCueEntity>,
    val newReference: ClipEntity,
    val newReferenceCues: List<SubtitleCueEntity>,
    /** 所有需要写回的既有片段（顺序变化与分割前半段）。 */
    val existingUpdates: List<ClipEntity>,
    val beforeClips: List<ClipEntity>,
    val beforeDurationMs: Long,
    val afterDurationMs: Long,
    val incrementMs: Long,
    val newReferencePlayDurationMs: Long
)

/** 试放衔接预览计划：前后各约 2 秒 + 选中范围。 */
data class QuotePreviewPlan(
    val beforeClip: ClipEntity?,
    val selectedClip: ClipEntity,
    val afterClip: ClipEntity?,
    val sequence: List<ClipEntity>,
    val beforePlayMs: Long,
    val selectedPlayMs: Long,
    val afterPlayMs: Long,
    val totalPlayMs: Long,
    val notes: List<String>
)

/** 待补拍流程携带的句子定位信息（随 GuidedReshoot / PendingReshootRecord 持久化）。 */
data class QuoteReshootContext(
    val quoteKey: String,
    val quoteClipId: Long,
    val quoteCueId: Long?,
    val quoteKind: String,
    val quoteSourceStartMs: Long?,
    val quoteSourceEndMs: Long?,
    val quoteText: String,
    val quoteTimelineStartMs: Long?,
    val quoteTimelineEndMs: Long?,
    val anchorKind: String?,
    val anchorClipId: Long?,
    val splitSourceMs: Long?,
    val keywords: String,
    val subject: String
) {
    fun toJson(): JSONObject = JSONObject()
        .put("quoteKey", quoteKey)
        .put("quoteClipId", quoteClipId)
        .put("quoteCueId", quoteCueId ?: JSONObject.NULL)
        .put("quoteKind", quoteKind)
        .put("quoteSourceStartMs", quoteSourceStartMs ?: JSONObject.NULL)
        .put("quoteSourceEndMs", quoteSourceEndMs ?: JSONObject.NULL)
        .put("quoteText", quoteText)
        .put("quoteTimelineStartMs", quoteTimelineStartMs ?: JSONObject.NULL)
        .put("quoteTimelineEndMs", quoteTimelineEndMs ?: JSONObject.NULL)
        .put("anchorKind", anchorKind ?: JSONObject.NULL)
        .put("anchorClipId", anchorClipId ?: JSONObject.NULL)
        .put("splitSourceMs", splitSourceMs ?: JSONObject.NULL)
        .put("keywords", keywords)
        .put("subject", subject)

    fun toReshootInsertSlot(): ReshootInsertSlot? = when (anchorKind) {
        "TIMELINE_START" -> ReshootInsertSlot.TimelineStart
        "TIMELINE_END" -> ReshootInsertSlot.TimelineEnd
        "AFTER_CLIP", "SENTENCE_END" -> anchorClipId?.let { ReshootInsertSlot.AfterClip(it) }
        else -> null
    }

    companion object {
        fun fromJson(obj: JSONObject?): QuoteReshootContext? {
            if (obj == null) return null
            val quoteKey = obj.optString("quoteKey", "")
            val quoteClipId = obj.optLong("quoteClipId", -1L)
            if (quoteClipId <= 0L) return null
            return QuoteReshootContext(
                quoteKey = quoteKey,
                quoteClipId = quoteClipId,
                quoteCueId = obj.optLongOrNull("quoteCueId"),
                quoteKind = obj.optString("quoteKind", QuoteLineKind.TIMED_CUE.name),
                quoteSourceStartMs = obj.optLongOrNull("quoteSourceStartMs"),
                quoteSourceEndMs = obj.optLongOrNull("quoteSourceEndMs"),
                quoteText = obj.optString("quoteText", ""),
                quoteTimelineStartMs = obj.optLongOrNull("quoteTimelineStartMs"),
                quoteTimelineEndMs = obj.optLongOrNull("quoteTimelineEndMs"),
                anchorKind = obj.optStringOrNull("anchorKind"),
                anchorClipId = obj.optLongOrNull("anchorClipId"),
                splitSourceMs = obj.optLongOrNull("splitSourceMs"),
                keywords = obj.optString("keywords", ""),
                subject = obj.optString("subject", "")
            )
        }

        private fun JSONObject.optLongOrNull(name: String): Long? =
            if (isNull(name)) null else optLong(name, 0L).takeIf { it >= 0L }

        private fun JSONObject.optStringOrNull(name: String): String? =
            if (isNull(name)) null else optString(name, "").ifBlank { null }
    }
}

/**
 * 原话与已采用候选的关联（任务卡 07 复用的共享接口）。
 *
 * 使用 `cuelens_settings` 的 `quote_picture_associations_v1` 键持久化（不改 Room schema、不新增存储文件）；
 * 撤销 / 重做 / 删除引用时由历史步骤与仓库层维护。07 可通过 [QuoteAssociationStore.findForInsertedClip] 找到
 * 「哪句原话用了哪段补充画面」，复用 [quoteClipId]、[quoteTimelineStartMs]/[quoteTimelineEndMs] 与
 * [insertedClipId]/[insertedRangeStartMs]/[insertedRangeEndMs] 做按句切入 / 只换画面的映射。
 * 「只换画面、保留原声」由 07 实现，这里的 [semantics] 仅声明 04 的首版语义。
 */
data class QuotePictureAssociation(
    val associationId: String,
    val projectId: Long,
    val insertedClipId: Long,
    val insertedRangeStartMs: Long,
    val insertedRangeEndMs: Long,
    val insertedSpeed: Float,
    val durationIncrementMs: Long,
    val quoteKey: String,
    val quoteCueId: Long?,
    val quoteClipId: Long,
    val quoteKind: String,
    val quoteSourceStartMs: Long?,
    val quoteSourceEndMs: Long?,
    val quoteTextZh: String,
    val quoteTextEn: String,
    val quoteDisplayText: String,
    val quoteTimelineStartMs: Long?,
    val quoteTimelineEndMs: Long?,
    val anchorKind: String,
    val anchorClipId: Long?,
    val splitSourceMs: Long?,
    val candidateSourceClipId: Long,
    val candidateFilePath: String,
    val candidateRangeStartMs: Long,
    val candidateRangeEndMs: Long,
    val candidateSpeed: Float,
    val matchSources: String,
    val queryKeywords: String,
    val createdAtMs: Long,
    val semantics: String = QuoteSemantics.INSERT_AFTER_QUOTE,
    val semanticsVersion: Int = QuoteSemantics.VERSION
) {
    fun toJson(): JSONObject = JSONObject()
        .put("associationId", associationId)
        .put("projectId", projectId)
        .put("insertedClipId", insertedClipId)
        .put("insertedRangeStartMs", insertedRangeStartMs)
        .put("insertedRangeEndMs", insertedRangeEndMs)
        .put("insertedSpeed", insertedSpeed.toDouble())
        .put("durationIncrementMs", durationIncrementMs)
        .put("quoteKey", quoteKey)
        .put("quoteCueId", quoteCueId ?: JSONObject.NULL)
        .put("quoteClipId", quoteClipId)
        .put("quoteKind", quoteKind)
        .put("quoteSourceStartMs", quoteSourceStartMs ?: JSONObject.NULL)
        .put("quoteSourceEndMs", quoteSourceEndMs ?: JSONObject.NULL)
        .put("quoteTextZh", quoteTextZh)
        .put("quoteTextEn", quoteTextEn)
        .put("quoteDisplayText", quoteDisplayText)
        .put("quoteTimelineStartMs", quoteTimelineStartMs ?: JSONObject.NULL)
        .put("quoteTimelineEndMs", quoteTimelineEndMs ?: JSONObject.NULL)
        .put("anchorKind", anchorKind)
        .put("anchorClipId", anchorClipId ?: JSONObject.NULL)
        .put("splitSourceMs", splitSourceMs ?: JSONObject.NULL)
        .put("candidateSourceClipId", candidateSourceClipId)
        .put("candidateFilePath", candidateFilePath)
        .put("candidateRangeStartMs", candidateRangeStartMs)
        .put("candidateRangeEndMs", candidateRangeEndMs)
        .put("candidateSpeed", candidateSpeed.toDouble())
        .put("matchSources", matchSources)
        .put("queryKeywords", queryKeywords)
        .put("createdAtMs", createdAtMs)
        .put("semantics", semantics)
        .put("semanticsVersion", semanticsVersion)

    companion object {
        fun fromJson(obj: JSONObject?): QuotePictureAssociation? {
            if (obj == null) return null
            val associationId = obj.optString("associationId", "")
            val projectId = obj.optLong("projectId", -1L)
            val insertedClipId = obj.optLong("insertedClipId", -1L)
            if (associationId.isBlank() || projectId <= 0L || insertedClipId <= 0L) return null
            return QuotePictureAssociation(
                associationId = associationId,
                projectId = projectId,
                insertedClipId = insertedClipId,
                insertedRangeStartMs = obj.optLong("insertedRangeStartMs", 0L),
                insertedRangeEndMs = obj.optLong("insertedRangeEndMs", 0L),
                insertedSpeed = obj.optDouble("insertedSpeed", 1.0).toFloat(),
                durationIncrementMs = obj.optLong("durationIncrementMs", 0L),
                quoteKey = obj.optString("quoteKey", ""),
                quoteCueId = obj.optLongOrNull("quoteCueId"),
                quoteClipId = obj.optLong("quoteClipId", 0L),
                quoteKind = obj.optString("quoteKind", QuoteLineKind.TIMED_CUE.name),
                quoteSourceStartMs = obj.optLongOrNull("quoteSourceStartMs"),
                quoteSourceEndMs = obj.optLongOrNull("quoteSourceEndMs"),
                quoteTextZh = obj.optString("quoteTextZh", ""),
                quoteTextEn = obj.optString("quoteTextEn", ""),
                quoteDisplayText = obj.optString("quoteDisplayText", ""),
                quoteTimelineStartMs = obj.optLongOrNull("quoteTimelineStartMs"),
                quoteTimelineEndMs = obj.optLongOrNull("quoteTimelineEndMs"),
                anchorKind = obj.optString("anchorKind", QuoteInsertAnchor.AfterClip(0L).kind()),
                anchorClipId = obj.optLongOrNull("anchorClipId"),
                splitSourceMs = obj.optLongOrNull("splitSourceMs"),
                candidateSourceClipId = obj.optLong("candidateSourceClipId", 0L),
                candidateFilePath = obj.optString("candidateFilePath", ""),
                candidateRangeStartMs = obj.optLong("candidateRangeStartMs", 0L),
                candidateRangeEndMs = obj.optLong("candidateRangeEndMs", 0L),
                candidateSpeed = obj.optDouble("candidateSpeed", 1.0).toFloat(),
                matchSources = obj.optString("matchSources", ""),
                queryKeywords = obj.optString("queryKeywords", ""),
                createdAtMs = obj.optLong("createdAtMs", 0L),
                semantics = obj.optString("semantics", QuoteSemantics.INSERT_AFTER_QUOTE),
                semanticsVersion = obj.optInt("semanticsVersion", QuoteSemantics.VERSION)
            )
        }

        private fun JSONObject.optLongOrNull(name: String): Long? =
            if (isNull(name)) null else optLong(name, 0L).takeIf { it >= 0L }
    }
}

/** 检索会话：切换句子 / 编辑关键词时取消旧查询，迟到结果一律丢弃。 */
class QuoteSearchSession {
    private var generation: Long = 0L
    var query: String = ""
        private set
    var isSearching: Boolean = false
        private set

    fun begin(query: String): Long {
        generation += 1
        this.query = query.trim()
        isSearching = this.query.isNotBlank()
        return generation
    }

    fun cancelAndClear() {
        generation += 1
        query = ""
        isSearching = false
    }

    /** 仅当令牌与查询文本都对应当前请求时才接受结果；返回 false 表示旧结果已作废。 */
    fun accept(token: Long, query: String, @Suppress("UNUSED_PARAMETER") result: Any?): Boolean {
        if (token != generation || query.trim() != this.query) return false
        isSearching = false
        return true
    }

    fun fail(token: Long) {
        if (token == generation) isSearching = false
    }
}
