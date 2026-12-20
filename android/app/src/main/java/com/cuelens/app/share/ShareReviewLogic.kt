package com.cuelens.app.share

import com.cuelens.app.compare.VersionCompareLogic
import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.FactCheckEntity
import com.cuelens.app.data.SubtitleCueEntity
import com.cuelens.app.edge.ChapterCodec
import com.cuelens.app.model.FactCategory
import com.cuelens.app.model.RightsAttributionReceipt
import com.cuelens.app.model.StoryChapter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * 分享回顾长图的模板样式（只影响视觉排版，不改变内容口径）。
 */
enum class ReviewTemplate(val displayName: String, val summary: String) {
    MAGAZINE("墨白杂志", "米白纸感 · 杂志编辑排版"),
    FILM("暖调胶片", "暖色相纸 · 拍立得相框与胶片齿孔"),
    NIGHT("暗夜银幕", "深色底高对比 · 银幕字幕感");

    companion object {
        fun fromNameSafe(raw: String?): ReviewTemplate =
            entries.firstOrNull { it.name == raw } ?: MAGAZINE
    }
}

/** 一条可引用的真实文本（现场口述场记或字幕，不含 AI 生成文案 / 配音稿）。 */
data class ShareReviewQuote(
    val kind: String,
    val text: String,
    val truncated: Boolean = false
) {
    companion object {
        const val KIND_VOICE = "口述"
        const val KIND_SUBTITLE = "字幕"
    }
}

/** 章节导览行：序号 + 起止时间戳 + 小标题。 */
data class ShareReviewChapterLine(
    val index: Int,
    val timeRange: String,
    val title: String,
    val sourceLabel: String = "",
    val truncated: Boolean = false
)

/** 已核对事实行（仅 verified 项）。 */
data class ShareReviewFactLine(
    val label: String,
    val value: String,
    val truncated: Boolean = false
)

/**
 * 分享回顾长图的纯数据输入（无 Android 依赖，便于 JVM 单测）。
 * 所有内容均来自本地真实字段：已核对事实、真实口述 / 字幕、章节快照与权益回执。
 */
data class ShareReviewInput(
    val projectTitle: String,
    val isDemoData: Boolean = false,
    val projectCreatedAtMs: Long = 0L,
    val clips: List<ClipEntity> = emptyList(),
    val facts: List<FactCheckEntity> = emptyList(),
    val chapters: List<StoryChapter> = emptyList(),
    val subtitleCues: List<SubtitleCueEntity> = emptyList(),
    val receipt: RightsAttributionReceipt? = null,
    val aiDisclosureEnabled: Boolean = true,
    val hasValidKey: Boolean = false
)

/**
 * 长图最终绘制文案（已按版面预算完成裁剪与省略，渲染器无需再做内容判断）。
 */
data class ReviewLayoutPlan(
    val template: ReviewTemplate,
    val title: String,
    val titleTruncated: Boolean,
    val isDemoData: Boolean,
    val demoBadge: String?,
    val demoNotice: String?,
    val shootDateLabel: String,
    val durationLabel: String,
    val metaLine: String,
    val clipCount: Int,
    val chapters: List<ShareReviewChapterLine>,
    val chaptersOverflow: Int,
    val chaptersTrailing: String,
    val quotes: List<ShareReviewQuote>,
    val verifiedFacts: List<ShareReviewFactLine>,
    val factsOverflow: Int,
    val factsSummary: String,
    val aiDisclosureText: String,
    val rightsText: String,
    val footerText: String,
    /** 是否存在任意截断 / 省略（界面据此提示用户）。 */
    val truncated: Boolean
)

/**
 * 「分享回顾长图」纯逻辑：内容口径、文本裁剪、版面计划与文件命名（无 Android 依赖，JVM 可测）。
 *
 * 诚实口径：
 * - 金句仅取现场口述场记（voiceNote）、字幕草稿（subtitleDraft）与逐句时间轴字幕（textZh）；
 *   不引用 AI 配音稿（voiceoverText）、AI 编造的发布文案或选镜理由；
 * - 事实仅展示 `verified == true` 且值非空的条目，未核对项绝不出现；
 * - 演示工程（isDemoData）固定输出「演示数据」徽标与声明；
 * - 章节时间戳与 `ChapterCodec` 口径一致，成片时长与 `VersionCompareLogic` 口径一致。
 */
object ShareReviewLogic {

    const val BASE_WIDTH = 1080
    const val BASE_HEIGHT = 1920

    // 版面文本预算（单位：半角字符宽度；1 个汉字 / 全角标点 = 2，1 个 ASCII = 1）
    const val MAX_TITLE_UNITS = 44
    const val MAX_CHAPTERS = 5
    const val MAX_CHAPTER_TITLE_UNITS = 30
    const val MAX_QUOTES = 3
    const val MAX_QUOTE_UNITS = 48
    const val MAX_FACTS = 4
    const val MAX_FACT_LABEL_UNITS = 22
    const val MAX_FACT_VALUE_UNITS = 40
    const val MAX_AI_UNITS = 140
    const val MAX_RIGHTS_UNITS = 140

    const val DEMO_BADGE = "演示数据"
    const val DEMO_NOTICE = "演示数据 · 非真实拍摄，仅用于体验产品流程"

    private const val ELLIPSIS = "…"
    private val DEMO_MARKER_REGEX =
        Regex("^\\s*(\\[演示数据]|【演示数据】|演示数据\\s*[·•:：\\-])\\s*")
    private val TRAILING_PUNCTUATION = "，,。.、；;：:！!？?（(【[《<\\-—·~～"

    // ---------------------------------------------------------------------
    // 文本度量与裁剪
    // ---------------------------------------------------------------------

    /** 压缩为单行空白：换行 / 制表 / 连续空白折叠为一个空格，去掉首尾空白。 */
    fun normalizeInline(raw: String): String =
        raw.replace('\u3000', ' ').replace(Regex("\\s+"), " ").trim()

    /** 加权宽度：ASCII 记 1，其余（汉字 / 全角标点 / emoji 等）按码点记 2。 */
    fun weightedUnits(text: String): Int {
        var units = 0
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            units += if (cp < 128) 1 else 2
            i += Character.charCount(cp)
        }
        return units
    }

    /**
     * 按加权宽度裁剪单行文本：放得下原样返回；否则截到预算内并追加「…」，
     * 不会截断代理对（emoji），并在省略前去掉悬空空白与末尾标点。
     */
    fun truncateToUnits(raw: String, maxUnits: Int, ellipsis: String = ELLIPSIS): String {
        if (maxUnits <= 0) return ""
        val text = normalizeInline(raw)
        if (text.isEmpty()) return ""
        if (weightedUnits(text) <= maxUnits) return text
        val ellUnits = weightedUnits(ellipsis)
        if (maxUnits < ellUnits) return ""
        if (maxUnits == ellUnits) return ellipsis
        val budget = maxUnits - ellUnits
        val sb = StringBuilder()
        var used = 0
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            val w = if (cp < 128) 1 else 2
            if (used + w > budget) break
            sb.appendCodePoint(cp)
            used += w
            i += Character.charCount(cp)
        }
        var cut = sb.toString().trimEnd()
        while (cut.isNotEmpty() && cut.last() in TRAILING_PUNCTUATION) {
            cut = cut.dropLast(1).trimEnd()
        }
        return if (cut.isEmpty()) ellipsis else cut + ellipsis
    }

    // ---------------------------------------------------------------------
    // 文件命名（相册前缀 / 分享缓存文件，均由 GalleryMediaPublisher 追加时间戳）
    // ---------------------------------------------------------------------

    /** 安全文件 token：保留汉字 / 字母 / 数字 / `-` / `_`，其余折叠为 `_`，超长截断。 */
    fun safeFileToken(raw: String, maxChars: Int = 16): String {
        val limit = maxChars.coerceAtLeast(1)
        val cleaned = raw.trim()
            .replace(Regex("[\\\\/:*?\"<>|\\s]+"), "_")
            .replace(Regex("[^\\p{IsHan}A-Za-z0-9_\\-]"), "_")
            .replace(Regex("_+"), "_")
            .trim('_', '-', '.')
            .take(limit)
            .trim('_', '-', '.')
        return cleaned.ifBlank { "cuelens" }
    }

    /** 系统相册图片文件名前缀（`GalleryMediaPublisher.publishImageToGallery` 追加 `_<ts>.jpg`）。 */
    fun buildGalleryImageNamePrefix(projectTitle: String, template: ReviewTemplate): String =
        "CueLens_Review_${safeFileToken(projectTitle, 14)}_${template.name}"

    /** 分享缓存目录中的 JPEG 文件名（已含时间戳，避免覆盖）。 */
    fun buildShareCacheFileName(projectTitle: String, template: ReviewTemplate, timestampMs: Long): String =
        "share_review_${safeFileToken(projectTitle, 14)}_${template.name}_${timestampMs}.jpg"

    // ---------------------------------------------------------------------
    // 内容提取
    // ---------------------------------------------------------------------

    /** 去掉演示数据前缀标记（演示标注由长图徽标与页脚单独承担）。 */
    fun cleanRealText(raw: String): String =
        normalizeInline(raw.replace(DEMO_MARKER_REGEX, ""))

    /**
     * 提取口述金句 / 字幕摘句：按时间线顺序遍历启用片段，优先逐句字幕，其次字幕草稿，最后口述场记；
     * 仅真实文本、按去标点后的内容去重并按 [maxUnits] 裁剪。
     */
    fun extractQuotes(
        clips: List<ClipEntity>,
        subtitleCues: List<SubtitleCueEntity> = emptyList(),
        maxCount: Int = MAX_QUOTES,
        maxUnits: Int = MAX_QUOTE_UNITS
    ): List<ShareReviewQuote> {
        if (maxCount <= 0) return emptyList()
        val included = clips.filter { it.includeInEdit }
            .sortedWith(compareBy({ it.timelineOrder }, { it.id }))
        if (included.isEmpty()) return emptyList()
        val cuesByClip = subtitleCues.groupBy { it.clipId }
        val seen = mutableSetOf<String>()
        val result = mutableListOf<ShareReviewQuote>()

        fun push(kind: String, raw: String) {
            if (result.size >= maxCount) return
            val cleaned = cleanRealText(raw)
            if (cleaned.isEmpty()) return
            val key = cleaned.replace(Regex("[\\s\\p{P}\\p{S}]+"), "").lowercase(Locale.ROOT)
            if (key.isEmpty() || !seen.add(key)) return
            val clipped = truncateToUnits(cleaned, maxUnits)
            if (clipped.isNotBlank()) {
                result += ShareReviewQuote(
                    kind = kind,
                    text = clipped,
                    truncated = clipped != cleaned
                )
            }
        }

        included.forEach { clip ->
            cuesByClip[clip.id].orEmpty().sortedWith(compareBy({ it.startMs }, { it.endMs })).forEach { cue ->
                if (result.size < maxCount) push(ShareReviewQuote.KIND_SUBTITLE, cue.textZh)
            }
            if (result.size < maxCount) push(ShareReviewQuote.KIND_SUBTITLE, clip.subtitleDraft)
            if (result.size < maxCount) push(ShareReviewQuote.KIND_VOICE, clip.voiceNote)
        }
        return result
    }

    /** 仅保留已核对（verified == true）且值非空的事实；按标签 + 值去重并裁剪。 */
    fun extractVerifiedFacts(
        facts: List<FactCheckEntity>,
        maxCount: Int = MAX_FACTS,
        maxLabelUnits: Int = MAX_FACT_LABEL_UNITS,
        maxValueUnits: Int = MAX_FACT_VALUE_UNITS
    ): List<ShareReviewFactLine> {
        if (maxCount <= 0) return emptyList()
        val seen = mutableSetOf<String>()
        val out = mutableListOf<ShareReviewFactLine>()
        for (fact in facts) {
            if (out.size >= maxCount) break
            if (!fact.verified) continue
            val rawValue = normalizeInline(fact.valueText)
            if (rawValue.isEmpty()) continue
            val rawLabel = normalizeInline(fact.label).ifEmpty {
                FactCategory.fromNameSafe(fact.category).label
            }
            val label = truncateToUnits(rawLabel, maxLabelUnits)
            val value = truncateToUnits(rawValue, maxValueUnits)
            val key = "$label|$value"
            if (!seen.add(key)) continue
            out += ShareReviewFactLine(
                label = label,
                value = value,
                truncated = label != rawLabel || value != rawValue
            )
        }
        return out
    }

    /** 章节导览行：按起点排序，最多 [maxCount] 章，小标题超长裁剪。 */
    fun extractChapters(
        chapters: List<StoryChapter>,
        maxCount: Int = MAX_CHAPTERS,
        maxTitleUnits: Int = MAX_CHAPTER_TITLE_UNITS
    ): List<ShareReviewChapterLine> {
        if (maxCount <= 0) return emptyList()
        return chapters.sortedWith(compareBy({ it.startMs }, { it.endMs }))
            .take(maxCount)
            .mapIndexed { idx, ch ->
                val rawTitle = normalizeInline(ch.title).ifEmpty { "未命名章节" }
                val title = truncateToUnits(rawTitle, maxTitleUnits)
                ShareReviewChapterLine(
                    index = idx + 1,
                    timeRange = "${ChapterCodec.formatTimestamp(ch.startMs)}–${ChapterCodec.formatTimestamp(ch.endMs)}",
                    title = title,
                    sourceLabel = ch.source.label,
                    truncated = title != rawTitle
                )
            }
    }

    /** 拍摄日期：优先取启用片段中最早的拍摄时间；无可用时间时退回项目创建时间。 */
    fun resolveShootTimestampMs(input: ShareReviewInput): Long {
        val earliestClip = input.clips
            .filter { it.includeInEdit }
            .map { it.capturedAt }
            .filter { it > 0L }
            .minOrNull()
        return earliestClip ?: input.projectCreatedAtMs
    }

    fun formatShootDate(timestampMs: Long, timeZone: TimeZone = TimeZone.getDefault()): String {
        if (timestampMs <= 0L) return "日期未知"
        val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        fmt.timeZone = timeZone
        return fmt.format(Date(timestampMs))
    }

    fun buildMetaLine(input: ShareReviewInput, timeZone: TimeZone = TimeZone.getDefault()): String {
        val included = input.clips.filter { it.includeInEdit }
        val dateLabel = formatShootDate(resolveShootTimestampMs(input), timeZone)
        val totalMs = included.sumOf { VersionCompareLogic.clipPlayDurationMs(it) }
        val durationLabel = ChapterCodec.formatTimestamp(totalMs)
        return "拍摄于 $dateLabel · 时长 $durationLabel · ${included.size} 段镜头"
    }

    /**
     * AI 辅助声明（如实披露端侧 AI 环节与云端口径；不依赖是否真正调用过云端模型）。
     */
    fun buildAiDisclosureText(aiDisclosureEnabled: Boolean, hasValidKey: Boolean, maxUnits: Int = MAX_AI_UNITS): String {
        val head = if (aiDisclosureEnabled) {
            "CueLens 端侧 AI 辅助选镜、字幕、动效与章节，文字与事实仅取自口述与已核对项。"
        } else {
            "成片未开启 AI 角标；本回顾图仍如实标注 AI 辅助环节与真实文本来源。"
        }
        val engine = if (hasValidKey) {
            "已配置云端 Key，按需上传文本与低清帧，原片不离端。"
        } else {
            "无云端 Key，全流程端侧离线，原片与文本不上传。"
        }
        return truncateToUnits("AI 辅助声明：$head$engine", maxUnits)
    }

    /**
     * 权益说明摘要：素材构成、配乐授权、分享范围、路人脱敏与事实核对进度（来自权益回执）。
     */
    fun buildRightsText(receipt: RightsAttributionReceipt?, maxUnits: Int = MAX_RIGHTS_UNITS): String {
        if (receipt == null) {
            return truncateToUnits(
                "权益说明：素材为本人拍摄或已获授权，配乐与 AI 改动详见成片回执。",
                maxUnits
            )
        }
        val assets = buildList {
            if (receipt.originalClipCount > 0) add("现场实拍 ${receipt.originalClipCount} 段")
            if (receipt.importedClipCount > 0) add("相册导入 ${receipt.importedClipCount} 段")
            if (receipt.photoMotionCount > 0) add("照片运镜 ${receipt.photoMotionCount} 段")
            if (receipt.aiStylizedCount > 0) add("风格化定格 ${receipt.aiStylizedCount} 段")
        }.ifEmpty { listOf("无启用素材") }
        val bgmShort = when {
            receipt.bgmLicenseNote.contains("外部导入") -> "外部导入配乐（请确认版权）"
            receipt.bgmLicenseNote.contains("内置原创") -> "内置原创无版权配乐"
            else -> "无背景音乐"
        }
        val text = buildString {
            append("权益说明：素材为本人拍摄或已授权（")
            append(assets.joinToString("、"))
            append("）；配乐：")
            append(bgmShort)
            append("；")
            append(receipt.sharingScope.displayName)
            append(" · 路人脱敏")
            append(if (receipt.passerbyBlurEnabled) "已开启" else "未开启")
            append(" · 事实核对 ")
            append(receipt.verifiedFactCount)
            append("/")
            append(receipt.totalFactCount)
            append(" 项。")
        }
        return truncateToUnits(text, maxUnits)
    }

    // ---------------------------------------------------------------------
    // 版面计划
    // ---------------------------------------------------------------------

    /**
     * 构建可直接交给渲染器的版面计划：[titleOverride] 非空时替换项目标题（弹窗内编辑标题即时预览）。
     */
    fun buildPlan(
        input: ShareReviewInput,
        template: ReviewTemplate = ReviewTemplate.MAGAZINE,
        timeZone: TimeZone = TimeZone.getDefault(),
        titleOverride: String? = null
    ): ReviewLayoutPlan {
        val included = input.clips.filter { it.includeInEdit }
            .sortedWith(compareBy({ it.timelineOrder }, { it.id }))
        val rawTitle = normalizeInline(titleOverride ?: input.projectTitle).ifEmpty { "未命名随拍" }
        val title = truncateToUnits(rawTitle, MAX_TITLE_UNITS)
        val titleTruncated = title != rawTitle

        val allChapters = input.chapters.sortedWith(compareBy({ it.startMs }, { it.endMs }))
        val chapters = extractChapters(allChapters)
        val chaptersOverflow = (allChapters.size - chapters.size).coerceAtLeast(0)
        val chaptersTrailing = when {
            allChapters.isEmpty() -> ""
            chaptersOverflow > 0 -> "共 ${allChapters.size} 章 · 展示前 ${chapters.size} 章"
            else -> "共 ${allChapters.size} 章"
        }

        val quotes = extractQuotes(input.clips, input.subtitleCues)

        val verifiedAll = input.facts.filter { it.verified && normalizeInline(it.valueText).isNotEmpty() }
        val verifiedFacts = extractVerifiedFacts(input.facts)
        val factsOverflow = (verifiedAll.size - verifiedFacts.size).coerceAtLeast(0)
        val factsSummary = when {
            input.facts.isEmpty() -> "暂无事实核对项"
            factsOverflow > 0 -> "已核对 ${verifiedAll.size} / ${input.facts.size} 项 · 展示前 ${verifiedFacts.size} 项"
            else -> "已核对 ${verifiedAll.size} / ${input.facts.size} 项"
        }

        val rawAi = buildAiDisclosureText(input.aiDisclosureEnabled, input.hasValidKey, Int.MAX_VALUE)
        val aiText = truncateToUnits(rawAi, MAX_AI_UNITS)
        val rawRights = buildRightsText(input.receipt, Int.MAX_VALUE)
        val rightsText = truncateToUnits(rawRights, MAX_RIGHTS_UNITS)

        val truncated = titleTruncated ||
            chapters.any { it.truncated } || chaptersOverflow > 0 ||
            quotes.any { it.truncated } ||
            verifiedFacts.any { it.truncated } || factsOverflow > 0 ||
            aiText != rawAi || rightsText != rawRights

        val demo = input.isDemoData
        return ReviewLayoutPlan(
            template = template,
            title = title,
            titleTruncated = titleTruncated,
            isDemoData = demo,
            demoBadge = if (demo) DEMO_BADGE else null,
            demoNotice = if (demo) DEMO_NOTICE else null,
            shootDateLabel = formatShootDate(resolveShootTimestampMs(input), timeZone),
            durationLabel = ChapterCodec.formatTimestamp(included.sumOf { VersionCompareLogic.clipPlayDurationMs(it) }),
            metaLine = buildMetaLine(input, timeZone),
            clipCount = included.size,
            chapters = chapters,
            chaptersOverflow = chaptersOverflow,
            chaptersTrailing = chaptersTrailing,
            quotes = quotes,
            verifiedFacts = verifiedFacts,
            factsOverflow = factsOverflow,
            factsSummary = factsSummary,
            aiDisclosureText = aiText,
            rightsText = rightsText,
            footerText = if (demo) {
                "演示数据 · 非真实拍摄 · CueLens 端侧生成"
            } else {
                "CueLens 随拍场记 · 端侧生成"
            },
            truncated = truncated
        )
    }
}
