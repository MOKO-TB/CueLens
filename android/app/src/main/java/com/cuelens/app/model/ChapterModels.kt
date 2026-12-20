package com.cuelens.app.model

/**
 * 章节小标题的来源标注（与叙事编排的「数据诚实」口径一致，不冒充云端输出）。
 */
enum class ChapterSource(val label: String) {
    /** 端侧确定性规则离线生成（无 Key、离线或云端失败回退）。 */
    EDGE_RULE("端侧规则（离线）"),

    /** 配置 Key 时的云端标题优化；章节边界仍由端侧规则决定。 */
    CLOUD_REFINED("云端优化标题"),

    /** 用户重命名 / 合并 / 拆分 / 调整边界后的章节。 */
    MANUAL("手动编辑");

    companion object {
        fun fromNameSafe(raw: String?): ChapterSource = entries.firstOrNull { it.name == raw } ?: EDGE_RULE
    }
}

/**
 * 自动章节：时间线（启用片段按顺序拼接后的全局播放时间）上的一段区间 + 小标题。
 *
 * [startMs] / [endMs] 为成片全局毫秒（与 NLE 时间轴、字幕导出口径一致），[clipIds] 为章节覆盖的片段 id（按时间线顺序）。
 */
data class StoryChapter(
    val id: String,
    val title: String,
    val startMs: Long,
    val endMs: Long,
    val clipIds: List<Long> = emptyList(),
    val source: ChapterSource = ChapterSource.EDGE_RULE,
    /** 切分 / 标题依据说明（规则来源标注，用于界面与导出说明）。 */
    val reason: String = ""
) {
    val durationMs: Long get() = (endMs - startMs).coerceAtLeast(0L)
}

/** 一次章节生成的结果（含引擎标签与来源说明）。 */
data class ChapterPlan(
    val chapters: List<StoryChapter>,
    val engineLabel: String,
    val isCloudRefined: Boolean,
    val summaryNote: String
)

/**
 * 章节切分引擎的纯数据输入（与 Room / Android 解耦，便于 JVM 单测）。
 * 由 ViewModel 从 ClipEntity / ShotSlotEntity / SubtitleCueEntity 映射而来。
 */
data class ChapterClipInput(
    val clipId: Long,
    val orderIndex: Int,
    val shotType: ShotType,
    /** 关联镜头槽位标题（如「街角环境全景」），可为空。 */
    val slotTitle: String = "",
    /** 片段在成片时间线上的起止（已含裁剪与变速）。 */
    val startMs: Long,
    val endMs: Long,
    /** 口述场记原文。 */
    val voiceNote: String = "",
    /** 字幕文本（优先逐句字幕，其次草稿）。 */
    val subtitleText: String = "",
    /** 用户已勾选核对、且来源片段为本段的事实值（如「18元」）。 */
    val verifiedFactValues: List<String> = emptyList(),
    /** 本段入场是否带转场效果（叠化 / 闪白 / 黑场），作为弱切分信号。 */
    val entersWithTransition: Boolean = false
) {
    val durationMs: Long get() = (endMs - startMs).coerceAtLeast(0L)
}
