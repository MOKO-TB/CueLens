package com.cuelens.app.model

import java.time.LocalDate
import java.util.Locale

/**
 * 时间胶囊 · 回忆重温的聚合类型。
 *
 * 标签用于界面与草稿命名；具体「为什么入选」由 [com.cuelens.app.capsule.TimeCapsuleEngine] 输出到每个胶囊的
 * reasons / 片段 reason 中，便于在预览、剪辑台与 AI 决策说明里核对。
 */
enum class CapsuleKind(val label: String, val ruleHint: String) {
    ON_THIS_DAY("去年今日", "往年同月同日拍摄的素材（优先最近年份）"),
    SEMESTER_REVIEW("本学期回顾", "当前学期内的高画质与口述素材（至少 2 段）"),
    SAME_PLACE_REVISIT("同店二刷", "同一店名 / 地点在至少 2 个不同日期出现"),
    TRIP_REVISIT("旅行重温", "含旅行关键词或户外画面标签的片段在 72 小时内成组（行程不超过 10 天）"),
    THEME_CLUSTER("主题聚类", "复用 MemoryClusterEngine 自动主题聚类"),
    THEME_QUERY("主题日记", "复用 MemoryClusterEngine 自定义主题日记"),
    HIGHLIGHT_REEL("高画质精选", "无自动主题命中时，按画质与口述优先拾遗")
}

/** 学期：春季 2/1–7/31；秋季 9/1–次年 1/31（与 [com.cuelens.app.capsule.TimeCapsuleEngine.resolveSemester] 口径一致）。 */
enum class SemesterTerm(val label: String) {
    SPRING("春季"),
    AUTUMN("秋季")
}

/**
 * 一个学年学期窗口（闭区间）。
 *
 * @param academicYearStart 学年起始公历年（如秋季 2026-2027 学年为 2026；春季 2025-2026 学年为 2025）
 */
data class SemesterWindow(
    val academicYearStart: Int,
    val term: SemesterTerm,
    val startDate: LocalDate,
    val endDate: LocalDate
) {
    val academicYearEnd: Int get() = academicYearStart + 1

    /** 学年全称，如「2025-2026 学年秋季学期」。 */
    val fullLabel: String get() = "$academicYearStart-$academicYearEnd 学年${term.label}学期"

    /** 短标签：春季取结束年份，秋季取开始年份，如「2026 秋」。 */
    val shortLabel: String
        get() = "${if (term == SemesterTerm.AUTUMN) academicYearStart else academicYearEnd} ${term.label.substring(0, 1)}"

    /** 窗口日期范围，如「2026.09.01–2027.01.31」。 */
    val dateRangeLabel: String
        get() = String.format(
            Locale.US,
            "%d.%02d.%02d–%d.%02d.%02d",
            startDate.year, startDate.monthValue, startDate.dayOfMonth,
            endDate.year, endDate.monthValue, endDate.dayOfMonth
        )
}

/** 胶囊内单个片段的纯数据快照（不含文件路径，可在 JVM 单测中直接断言）。 */
data class CapsuleClip(
    val clipId: Long,
    val orderIndex: Int,
    val capturedAtMs: Long,
    val durationMs: Long,
    /** 该片段在胶囊中的角色，如「去年今日」「首访」「二刷」「旅途」「主题命中」。 */
    val roleLabel: String,
    /** 入选依据（写入草稿片段的 selectionReason）。 */
    val reason: String,
    val qualityScore: Int,
    val isHighQuality: Boolean,
    val hasVoiceNote: Boolean,
    /** 去标识后的口述线索摘要，空串表示无口述。 */
    val voiceExcerpt: String,
    /** 来源片段是否属于演示数据。 */
    val isDemo: Boolean
)

/**
 * 一条可直接预览 / 编辑 / 生成草稿的回忆胶囊。
 *
 * 所有字段均由端侧确定性规则从本机素材计算，无网络与云端字段。
 */
data class TimeCapsuleDraft(
    val id: String,
    val kind: CapsuleKind,
    val title: String,
    val subtitle: String,
    val themePrompt: String,
    val dateRangeLabel: String,
    /** 时段标签（如「去年今日」「2026 秋」）；主题类胶囊为空串。 */
    val periodLabel: String = "",
    val clips: List<CapsuleClip>,
    val reasons: List<String>,
    val isDemo: Boolean = false,
    val suggestedStyle: NarrativeStyle = NarrativeStyle.DIARY,
    val suggestedBgm: BgmTrack = BgmTrack.CITY_CHILL,
    val suggestedLut: ColorLutPreset = ColorLutPreset.FILM_DAILY,
    val suggestedTransition: ClipTransition = ClipTransition.CROSS_DISSOLVE,
    val suggestedTargetDurationSec: Int = 30,
    /** 片头标题卡默认主标题（≤14 字，与 CanvasOverlayRenderer 标题卡上限一致）。 */
    val openingTitleDefault: String = "",
    /** 片头标题卡默认副标题 / 回顾旁白（≤22 字）。 */
    val openingSubtitleDefault: String = "",
    val engineLabel: String = ""
) {
    val clipIds: List<Long> get() = clips.map { it.clipId }
    val totalDurationMs: Long get() = clips.sumOf { it.durationMs }
    val demoClipCount: Int get() = clips.count { it.isDemo }
    val hasDemoClip: Boolean get() = demoClipCount > 0
}

/**
 * 用户在预览/编辑后提交的最终草稿指令：可改标题、片头文案、片段取舍与顺序。
 */
data class TimeCapsuleDraftEdit(
    val capsuleId: String,
    val kind: CapsuleKind,
    /** 规范化后的工程标题（演示数据已自动保留「演示数据 · 」前缀）。 */
    val title: String,
    val openingTitle: String,
    val openingSubtitle: String,
    val themePrompt: String,
    val orderedClips: List<CapsuleClip>,
    val reasons: List<String>,
    val isDemo: Boolean,
    val suggestedStyle: NarrativeStyle,
    val suggestedBgm: BgmTrack,
    val suggestedLut: ColorLutPreset,
    val suggestedTransition: ClipTransition,
    val targetDurationSec: Int,
    val engineLabel: String
) {
    val orderedClipIds: List<Long> get() = orderedClips.map { it.clipId }
    val totalDurationMs: Long get() = orderedClips.sumOf { it.durationMs }
}

/** 生成草稿后的去向：仅保存 / 进入剪辑台 / 直接走既有离线导出管线。 */
enum class TimeCapsuleLaunchAction(val label: String) {
    SAVE_DRAFT("仅保存草稿"),
    OPEN_EDITOR("进入剪辑台编辑"),
    EXPORT_NOW("直接导出成片")
}

/** 应用内本地回忆提醒（不发送系统通知、不新增后台任务或依赖）。 */
data class CapsuleReminder(
    val title: String,
    val body: String,
    val capsuleCount: Int,
    val hasOnThisDay: Boolean,
    val includesDemoData: Boolean,
    /** 有「去年今日」时指向该胶囊；否则为空。 */
    val highlightCapsuleId: String? = null
)
