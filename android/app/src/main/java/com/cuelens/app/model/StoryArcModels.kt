package com.cuelens.app.model

import com.cuelens.app.fact.FactConflictState
import com.cuelens.app.fact.FactSourceTypes

/**
 * 导演笔记 · 叙事结构（故事弧）诊断的纯数据模型（无 Android / Room / 网络依赖，可直接 JVM 单测）。
 *
 * 四幕：开场 → 铺垫 → 高潮 → 收尾。所有诊断均来自时间线片段的真实字段（时间、景别、口述 / 字幕文本、
 * 章节边界、事实核对状态、转场 / 配乐 / 音效计数），由 [com.cuelens.app.edge.StoryArcEngine] 以确定性
 * 启发式规则计算，不调用大模型、不分析画面像素，也不改动用户的时间线。
 */

/** 故事弧四幕（固定顺序）。 */
enum class StoryArcAct(val label: String, val roleHint: String) {
    OPENING("开场", "交代地点 / 主题，尽快给出继续看的理由"),
    BUILD("铺垫", "铺开信息与情绪，逐步加码"),
    CLIMAX("高潮", "全片情绪或信息密度最高点"),
    ENDING("收尾", "给出情绪落点、信息落点或余味");

    companion object {
        /** 固定展示顺序：开场 → 铺垫 → 高潮 → 收尾。 */
        val ORDER: List<StoryArcAct> = listOf(OPENING, BUILD, CLIMAX, ENDING)
    }
}

/** 结构评分档位（由总分决定，仅用于展示分级，不冒充模型判断）。 */
enum class ArcGrade(val label: String) {
    SOLID("结构扎实"),
    GOOD("基本成型"),
    FAIR("需要打磨"),
    LOOSE("结构松散");

    companion object {
        fun fromScore(score: Int): ArcGrade = when {
            score >= 85 -> SOLID
            score >= 70 -> GOOD
            score >= 55 -> FAIR
            else -> LOOSE
        }
    }
}

/** 建议优先级。 */
enum class NoteSeverity(val label: String, val rank: Int) {
    HIGH("优先处理", 0),
    MEDIUM("建议优化", 1),
    LOW("可选润色", 2)
}

/** 建议所属维度。 */
enum class DirectorNoteCategory(val label: String) {
    STRUCTURE("结构"),
    RHYTHM("节奏"),
    OPENING("开场"),
    CLIMAX("高潮"),
    ENDING("收尾"),
    SHOT("景别/互动"),
    EMOTION("情绪"),
    FACT("事实核对"),
    CHAPTER("章节"),
    TRANSITION("转场/节拍")
}

/**
 * 时间线上一段启用片段的纯输入（由 ViewModel 从 ClipEntity / 时间线窗口映射而来）。
 * [startMs] / [endMs] 为成片全局时间（已含裁剪与变速，与导出器和章节口径一致）。
 */
data class StoryArcClipInput(
    val clipId: Long,
    val orderIndex: Int,
    val shotType: ShotType,
    val slotId: Long? = null,
    val slotTitle: String = "",
    val startMs: Long,
    val endMs: Long,
    /** 口述场记原文。 */
    val voiceNote: String = "",
    /** 字幕文本（优先逐句字幕，其次字幕草稿）。 */
    val subtitleText: String = "",
    /** 入场是否带转场效果（叠化 / 闪白 / 黑场）。 */
    val entersWithTransition: Boolean = false,
    /** 是否为可用镜头（用于匹配未覆盖的缺口槽位，与拍后缺口报告口径一致）。 */
    val usable: Boolean = true
) {
    val durationMs: Long get() = (endMs - startMs).coerceAtLeast(0L)
}

/** 镜头槽位的纯输入（仅用于把补拍建议匹配到未覆盖的槽位）。 */
data class StoryArcSlotInput(
    val slotId: Long,
    val orderIndex: Int,
    val title: String,
    val shotType: ShotType,
    val guidance: String = ""
)

/** 事实核对条目的纯输入（保留 verified 与 conflictState，由引擎复用 FactConflictEngine 的有效核对口径）。 */
data class StoryArcFactInput(
    val category: FactCategory,
    val label: String,
    val valueText: String,
    val sourceClipId: Long? = null,
    val visualClipId: Long? = null,
    val sourceType: String = FactSourceTypes.VOICE,
    val verified: Boolean = false,
    val conflictState: FactConflictState = FactConflictState.NONE
)

/** 导演笔记分析输入。 */
data class StoryArcInput(
    val clips: List<StoryArcClipInput> = emptyList(),
    val slots: List<StoryArcSlotInput> = emptyList(),
    val facts: List<StoryArcFactInput> = emptyList(),
    /** 当前规范化章节（可为空；≥3 章时用于锚定四幕边界，否则按时间比例与能量推断）。 */
    val chapters: List<StoryChapter> = emptyList(),
    /** 章节是否已过期（章节引用的片段与当前时间线不一致）。 */
    val chaptersStale: Boolean = false,
    val style: NarrativeStyle = NarrativeStyle.GUIDE,
    val hasBgm: Boolean = false,
    val bgmLabel: String = "",
    val sfxCount: Int = 0,
    val motionCount: Int = 0,
    val isDemoData: Boolean = false
)

/** 单幕诊断卡：时间范围、占比与可观测信号计数。 */
data class ActScorecard(
    val act: StoryArcAct,
    val startMs: Long,
    val endMs: Long,
    val durationMs: Long,
    val sharePercent: Int,
    val clipIds: List<Long> = emptyList(),
    /** 幕内片段在时间线中的序号（从 1 开始）。 */
    val clipNumbers: List<Int> = emptyList(),
    val clipCount: Int = 0,
    /** 幕内出现的景别（按出现顺序去重）。 */
    val shotTypes: List<ShotType> = emptyList(),
    val energy: Float = 0f,
    val emotionWordCount: Int = 0,
    val exclamationCount: Int = 0,
    val verifiedFactCount: Int = 0,
    val transitionCount: Int = 0,
    val hasSpeech: Boolean = false,
    /** 一行可读摘要（如「2 段 · 转场/中景 · 无口述 · 无已核对事实」）。 */
    val summary: String = ""
)

/** 评分明细项（总分 = 各项 earned 之和，max 之和恒为 100）。 */
data class ArcScoreItem(
    val key: String,
    val label: String,
    val earned: Int,
    val max: Int,
    val detail: String
)

/**
 * 一条导演笔记建议：问题标题 + 可观测依据 + 可执行建议 + 可选的定位片段与补拍 / 替换方案。
 * 引擎只给建议，从不修改时间线。
 */
data class DirectorNote(
    val id: String,
    val severity: NoteSeverity,
    val category: DirectorNoteCategory,
    val act: StoryArcAct? = null,
    val title: String,
    val evidence: String,
    val suggestion: String,
    /** 可定位的目标片段（id 与成片全局起点）。 */
    val targetClipId: Long? = null,
    val targetClipStartMs: Long? = null,
    /** 目标片段可读标签（如「第 4 段 · 特写/细节（00:12–00:16）」，不含文件路径）。 */
    val targetClipLabel: String = "",
    val relatedClipIds: List<Long> = emptyList(),
    /** 是否提供补拍 / 替换方案（打开后由用户决定是否去取景页补拍，不改动时间线）。 */
    val canReshoot: Boolean = false,
    val reshootShotType: ShotType? = null,
    val reshootTitle: String = "",
    val reshootHint: String = "",
    /** 匹配到的未覆盖缺口槽位；为空表示未匹配到对应缺口槽位（取景页可自选槽位补拍）。 */
    val slotId: Long? = null,
    val slotTitle: String = "",
    /** 不补拍时的替换 / 调整建议（如把某段前置、裁剪或后移）。 */
    val replaceHint: String = ""
) {
    val canLocate: Boolean get() = targetClipId != null
    val hasPlan: Boolean get() = canReshoot || replaceHint.isNotBlank()
}

/** 导演笔记 · 叙事结构诊断报告。 */
data class StoryArcReport(
    val engineLabel: String,
    /** 口径声明：确定性启发式，不冒充大模型。 */
    val disclaimer: String,
    val isHeuristic: Boolean = true,
    val isDemoData: Boolean = false,
    val totalDurationMs: Long = 0L,
    val clipCount: Int = 0,
    val score: Int = 0,
    val grade: ArcGrade = ArcGrade.LOOSE,
    val headline: String = "",
    val acts: List<ActScorecard> = emptyList(),
    val scoreItems: List<ArcScoreItem> = emptyList(),
    val notes: List<DirectorNote> = emptyList(),
    val highlights: List<String> = emptyList(),
    /** true 表示四幕边界由当前章节锚定；false 表示按时间比例与景别能量推断。 */
    val chaptersAnchored: Boolean = false,
    val chapterCount: Int = 0,
    val inferenceNote: String = ""
) {
    val highPriorityCount: Int get() = notes.count { it.severity == NoteSeverity.HIGH }

    fun actCard(act: StoryArcAct): ActScorecard? = acts.firstOrNull { it.act == act }
}
