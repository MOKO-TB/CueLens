package com.cuelens.app.search

import com.cuelens.app.highlight.formatEventTime
import com.cuelens.app.model.FactCategory
import com.cuelens.app.model.ShotType
import com.cuelens.app.highlight.SoundEventType

/**
 * 多模态统一素材检索的数据模型（纯 Kotlin，不依赖 Android，可 JVM 单测）。
 *
 * 索引把工程内已有但分散的数据按「片段 + 时间点」统一组织：
 * 画面（24 维特征 / 标签 / 景别，MobileCLIP 可插拔）、口播字幕时间戳、口述场记、
 * 声音事件高光（端侧启发式规则分）、已核对事实（价格 / 店名 / 地点等）与章节标题。
 */
enum class SearchModality(val displayName: String, val shortLabel: String) {
    VISUAL("画面特征", "画"),
    SPEECH("口播字幕", "播"),
    VOICE_NOTE("口述场记", "述"),
    SOUND_EVENT("声音高光", "声"),
    FACT("事实核对", "实"),
    CHAPTER("章节", "章")
}

/** 查询中的时间范围约束（片段原片时间轴口径，与 trimStartMs / 高光点一致）。 */
sealed interface SearchTimeConstraint {
    data object None : SearchTimeConstraint

    /** 开头 / 前 N 毫秒。 */
    data class FromStart(val maxMs: Long) : SearchTimeConstraint

    /** 结尾 / 最后 N 毫秒（相对片段时长）。 */
    data class FromEnd(val maxMs: Long) : SearchTimeConstraint

    /** 绝对时间窗（如「00:10 到 00:30」）。 */
    data class Window(val startMs: Long, val endMs: Long) : SearchTimeConstraint

    fun describe(): String = when (this) {
        None -> "不限时间"
        is FromStart -> "开头 ${maxMs / 1000f}s 内"
        is FromEnd -> "结尾 ${maxMs / 1000f}s 内"
        is Window -> "${formatEventTime(startMs)}–${formatEventTime(endMs)}"
    }
}

/** 自然语言查询解析结果（意图 + 关键词 + 时间范围），全部由确定性规则得出，可解释。 */
data class ParsedSearchQuery(
    val raw: String,
    val keywords: List<String>,
    val soundTypes: Set<SoundEventType>,
    val shotTypes: Set<ShotType>,
    val factCategories: Set<FactCategory>,
    /** 「说到 / 提到 / 那句」等口播语句意图。 */
    val speechIntent: Boolean,
    /** 章节意图（含「高潮章节」）。 */
    val chapterIntent: Boolean,
    /** 「高潮 / 最热闹 / 最精彩」：章节按声音高光密度排序。 */
    val climaxIntent: Boolean,
    val timeConstraint: SearchTimeConstraint,
    val intentSummary: String
) {
    val isBlank: Boolean get() = raw.isBlank()

    /** 是否解析出至少一个结构化意图（事件 / 景别 / 事实 / 口播 / 章节）。 */
    val hasStructuredIntent: Boolean
        get() = soundTypes.isNotEmpty() || shotTypes.isNotEmpty() || factCategories.isNotEmpty() ||
            speechIntent || chapterIntent
}

/**
 * 一条带时间码的命中结果。
 *
 * @param clipId 来源片段 id；null 表示项目级命中（如无来源片段的事实），不可跳转播放。
 * @param startMs / endMs 片段原片毫秒时间码；null 表示整段片段 / 无精确时间戳（如口述场记、字幕草稿）。
 * @param score 跨模态融合得分（规则加权，仅用于排序，不是概率）。
 * @param evidence 可解释依据（命中模态的原始数据出处与数值）。
 * @param globalStartMs 章节命中时的成片全局起点（供展示成片时间码）。
 */
data class UnifiedSearchHit(
    val clipId: Long?,
    val modality: SearchModality,
    val startMs: Long?,
    val endMs: Long?,
    val score: Float,
    val title: String,
    val matchedText: String,
    val evidence: List<String>,
    val chapterId: String? = null,
    val globalStartMs: Long? = null
) {
    /** 「0:03.2–0:05.0」或「整段」。 */
    val timecodeLabel: String
        get() = when {
            startMs == null -> "整段"
            endMs != null && endMs > startMs -> "${formatEventTime(startMs)}–${formatEventTime(endMs)}"
            else -> formatEventTime(startMs)
        }

    val isLocatable: Boolean get() = clipId != null
}

/** 一次统一检索的完整结果（命中 + 解析意图 + 能力边界说明）。 */
data class UnifiedSearchResult(
    val query: ParsedSearchQuery,
    val hits: List<UnifiedSearchHit>,
    val capabilityNote: String,
    /** 参与打分的候选命中总数（截断前）。 */
    val totalCandidates: Int
)
