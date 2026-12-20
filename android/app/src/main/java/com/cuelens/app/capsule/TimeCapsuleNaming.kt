package com.cuelens.app.capsule

import com.cuelens.app.model.CapsuleKind
import com.cuelens.app.model.SemesterWindow
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

/**
 * 时间胶囊的纯 Kotlin 命名、片头文案与日期时长格式化逻辑（无 Android / Room / 网络依赖，可直接 JVM 单测）。
 *
 * 所有标题、片头卡文案与演示数据标注都由这里统一生成，保证「去年今日 / 本学期回顾 / 同店二刷 / 旅行重温」
 * 等命名口径一致；演示数据的工程标题与片头主标题一律保留「演示数据」前缀。
 */
object TimeCapsuleNaming {
    const val ENGINE_LABEL = "端侧时间胶囊规则 v1（离线）"
    const val AUTO_SOURCE_LABEL = "端侧自动聚合：拍摄时间 / 主题聚类 / 口述线索 / 高画质片段"

    /** 片头标题卡单行容量：与既有 CanvasOverlayRenderer 动效卡绘制上限保持一致。 */
    const val TITLE_CARD_MAX_TITLE = 14
    const val TITLE_CARD_MAX_SUBTITLE = 22

    /** 记忆工程标题上限（避免项目页与回执标题过长）。 */
    const val PROJECT_TITLE_MAX = 32

    const val DEMO_PREFIX = "演示数据 · "
    const val DEMO_MARKER = "[演示数据]"

    /** 时间胶囊生成的回忆工程中，片段 selectionReason 的统一前缀（用于二次聚合时识别并去重复制片段）。 */
    const val SELECTION_REASON_PREFIX = "时间胶囊 · "

    private val DEMO_STRIP_PREFIXES = listOf(
        "[演示数据]",
        "【演示数据】",
        "演示数据 · ",
        "演示数据·",
        "演示数据：",
        "演示数据:",
        "演示数据 "
    )

    private val WHITESPACE = Regex("\\s+")

    /**
     * 去掉开头的演示数据标记，返回干净文案；不会删除正文中自然出现的「演示数据」字样。
     */
    fun stripDemoMarkers(raw: String): String {
        var text = raw.trim()
        var changed = true
        while (changed) {
            changed = false
            for (prefix in DEMO_STRIP_PREFIXES) {
                if (text.startsWith(prefix)) {
                    text = text.removePrefix(prefix).trimStart()
                    changed = true
                }
            }
        }
        return text.trim()
    }

    /** 单行化文本；超过 [max] 个字符时截断并以省略号结尾。 */
    fun truncateWithEllipsis(raw: String, max: Int): String {
        val clean = raw.trim().replace(WHITESPACE, " ")
        if (max <= 0) return ""
        if (clean.length <= max) return clean
        if (max == 1) return clean.take(1)
        return clean.take(max - 1).trimEnd() + "…"
    }

    /**
     * 规范化工程标题：清理演示标记后取正文；若胶囊含演示片段，统一补上「演示数据 · 」前缀并保留长度上限。
     */
    fun normalizeProjectTitle(rawTitle: String, fallbackTitle: String, isDemo: Boolean): String {
        val fallbackClean = stripDemoMarkers(fallbackTitle)
        val clean = stripDemoMarkers(rawTitle).ifBlank { fallbackClean }.ifBlank { "时间胶囊回忆" }
        return if (isDemo) {
            val allowed = (PROJECT_TITLE_MAX - DEMO_PREFIX.length).coerceAtLeast(1)
            DEMO_PREFIX + truncateWithEllipsis(clean, allowed)
        } else {
            truncateWithEllipsis(clean, PROJECT_TITLE_MAX)
        }
    }

    /** 「去年今日 / 那年今日」命名。 */
    fun onThisDayTitle(date: LocalDate, yearsAgo: Int): String {
        return when {
            yearsAgo <= 1 -> "去年今日 · ${formatMonthDay(date)}"
            else -> "那年今日 · ${yearsAgo} 年前的今天"
        }
    }

    /** 「本学期回顾」命名（短标签如 2026 秋 / 2026 春）。 */
    fun semesterTitle(window: SemesterWindow): String = "本学期回顾 · ${window.shortLabel}"

    /**
     * 主题聚类标题：沿用 [com.cuelens.app.edge.MemoryClusterEngine] 的主题名，仅去掉末尾的「(N段)」计数后缀，
     * 片段数量由卡片元信息单独展示。
     */
    fun themeClusterTitle(rawTitle: String, fallbackTitle: String = "主题聚类"): String {
        val cleaned = rawTitle.trim()
            .replace(Regex("""\s*[（(]\s*\d+\s*段\s*[)）]\s*$"""), "")
            .trim()
        return cleaned.ifBlank { fallbackTitle }
    }

    /** 「同店二刷对比」命名，地点名过长时截断。 */
    fun revisitTitle(placeName: String): String {
        val clean = stripDemoMarkers(placeName).ifBlank { "常去小店" }
        return "同店二刷对比 · ${truncateWithEllipsis(clean, 12)}"
    }

    /** 「旅行重温」命名：优先目的地，其次出行年月。 */
    fun tripTitle(destination: String, startDate: LocalDate): String {
        val clean = stripDemoMarkers(destination)
        return if (clean.isNotBlank()) {
            "旅行重温 · ${truncateWithEllipsis(clean, 12)}"
        } else {
            "旅行重温 · ${startDate.year}年${startDate.monthValue}月"
        }
    }

    /**
     * 片头标题卡主标题默认值。
     *
     * 含演示片段时强制以「演示数据 · 类型」开头，避免导出后被误认为真实回忆；其余情况使用胶囊标题或类型名。
     */
    fun defaultOpeningTitle(kind: CapsuleKind, title: String, isDemo: Boolean): String {
        if (isDemo) {
            return truncateWithEllipsis("$DEMO_PREFIX${kind.label}", TITLE_CARD_MAX_TITLE)
        }
        val clean = stripDemoMarkers(title).ifBlank { kind.label }
        return truncateWithEllipsis(clean, TITLE_CARD_MAX_TITLE)
    }

    /** 片头标题卡副标题（回顾旁白）默认值，保证不超过标题卡上限。 */
    fun defaultOpeningSubtitle(
        kind: CapsuleKind,
        dateRangeLabel: String,
        clipCount: Int,
        totalDurationMs: Long,
        visitCount: Int = 0
    ): String {
        val range = dateRangeLabel.ifBlank { "珍贵片段" }
        val raw = when (kind) {
            CapsuleKind.ON_THIS_DAY -> "同一时刻的回忆 · $clipCount 段"
            CapsuleKind.SEMESTER_REVIEW -> "$range · $clipCount 段精选"
            CapsuleKind.SAME_PLACE_REVISIT -> "首访到二刷 · 共 ${visitCount.coerceAtLeast(2)} 次到访"
            CapsuleKind.TRIP_REVISIT -> "$range · $clipCount 段 ${formatDuration(totalDurationMs)}"
            CapsuleKind.THEME_CLUSTER -> "口述线索与高画质精选 · $clipCount 段"
            CapsuleKind.THEME_QUERY -> "主题日记 · 口述与画面线索聚合"
            CapsuleKind.HIGHLIGHT_REEL -> "高画质片段优先 · $clipCount 段"
        }
        return truncateWithEllipsis(raw, TITLE_CARD_MAX_SUBTITLE)
    }

    /** 片头动效卡的强调色（与 CueColors 语义色一致）。 */
    fun accentHex(kind: CapsuleKind): String = when (kind) {
        CapsuleKind.ON_THIS_DAY -> "#D97706"
        CapsuleKind.SEMESTER_REVIEW -> "#2563EB"
        CapsuleKind.SAME_PLACE_REVISIT -> "#E11D48"
        CapsuleKind.TRIP_REVISIT -> "#059669"
        CapsuleKind.THEME_CLUSTER -> "#7C3AED"
        CapsuleKind.THEME_QUERY -> "#2563EB"
        CapsuleKind.HIGHLIGHT_REEL -> "#6B7280"
    }

    fun formatMonthDay(date: LocalDate): String = "${date.monthValue}月${date.dayOfMonth}日"

    fun formatDate(date: LocalDate): String =
        String.format(Locale.US, "%d.%02d.%02d", date.year, date.monthValue, date.dayOfMonth)

    fun formatDate(epochMs: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        formatDate(Instant.ofEpochMilli(epochMs).atZone(zone).toLocalDate())

    /** 紧凑日期范围：同日「2026.12.20」；同年「2026.09.01–12.20」；跨年「2025.12.20–2026.01.05」。 */
    fun formatDateRangeLabel(dates: List<LocalDate>): String {
        val sorted = dates.distinct().sorted()
        if (sorted.isEmpty()) return ""
        val first = sorted.first()
        val last = sorted.last()
        if (first == last) return formatDate(first)
        return if (first.year == last.year) {
            val endPart = String.format(Locale.US, "%02d.%02d", last.monthValue, last.dayOfMonth)
            "${formatDate(first)}–$endPart"
        } else {
            "${formatDate(first)}–${formatDate(last)}"
        }
    }

    /** 优雅时长：0 秒 / 45 秒 / 1 分 / 1 分 20 秒。 */
    fun formatDuration(ms: Long): String {
        val safe = ms.coerceAtLeast(0L)
        if (safe == 0L) return "0秒"
        val totalSec = (safe + 500L) / 1000L
        if (totalSec <= 0L) return "1秒"
        if (totalSec < 60L) return "${totalSec}秒"
        val minutes = totalSec / 60L
        val seconds = totalSec % 60L
        return if (seconds == 0L) "${minutes}分" else "${minutes}分${seconds}秒"
    }

    /** 口述线索摘要：去掉演示标记、合并空白并限制长度。 */
    fun cleanVoiceExcerpt(voiceNote: String, maxLength: Int = 28): String {
        val clean = stripDemoMarkers(voiceNote).replace(WHITESPACE, " ").trim()
        if (clean.isEmpty()) return ""
        return truncateWithEllipsis(clean, maxLength)
    }
}
