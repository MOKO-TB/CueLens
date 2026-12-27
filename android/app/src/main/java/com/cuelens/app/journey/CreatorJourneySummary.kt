package com.cuelens.app.journey

import com.cuelens.app.compare.CreatorDecisionSummary

/**
 * R17 · 本地匿名展示样例（纯 Kotlin，可 JVM 单测；不联网、不读设备信息）。
 *
 * - 只有在用户点「生成匿名预览」时才由界面调用 [formatAnonymous]；汇总阶段不预生成；
 * - 默认排除：姓名 / 贡献者标签、工程名、版本名 / 槽位标题等自由文本、本机路径与文件名、拍摄定位、
 *   原始字幕 / 口述原文、事实原文、密钥与设备标识、缩略图 / 原始画面；
 * - 复用 [CreatorDecisionSummary.sanitize] 与 [CreatorDecisionSummary.sensitiveTokensFrom] 的脱敏规则，
 *   再对常见密钥样式做二次替换；
 * - 匿名样例明确声明「不是可验证创作回执、不含数字签名、不冒充签名原件」；旧工程 / 缺失环节保留「暂无记录」。
 */
object CreatorJourneySummary {

    const val TITLE = "CueLens 创作过程与成果展示 · 匿名展示样例（非签名回执）"

    const val DISCLOSURE =
        "声明：本文件由本机根据当前工程数据即时生成的匿名文本，不联网、不上传；它不是「可验证创作回执」，不含数字签名，也不冒充签名原件或回执 JSON；签名回执请以应用内「可验证创作回执」为准。"

    val EXCLUDED_ITEMS: List<String> = listOf(
        "姓名 / 贡献者标签 / 工程名 / 版本名 / 槽位标题等自由文本",
        "本机路径、文件名与素材原名（含 URI / Windows / UNC / Unix 路径）",
        "拍摄定位（locationHint）",
        "原始字幕 / 口述原文 / 成片句原文",
        "事实核对值原文与事实标签原文",
        "密钥（API Key / Token / Secret 等）与设备标识",
        "缩略图、原始画面、Base64 / data URI 与任何图片二进制"
    )

    private const val PLACEHOLDER_KEY = "（已脱敏密钥）"
    private const val PLACEHOLDER_IMAGE = "（已脱敏图片数据）"

    private val DATA_URI_IMAGE = Regex("(?i)data:image/[a-z0-9.+-]+;base64,[A-Za-z0-9+/=\\s]+")
    private val BEARER_TOKEN = Regex("(?i)\\bBearer\\s+[A-Za-z0-9._~+/=-]{8,}")
    private val API_KEY_ASSIGN = Regex(
        "(?i)(?:api[_-]?key|apikey|access[_-]?token|secret[_-]?key|client[_-]?secret|password|passwd|token|密钥|授权码)\\s*[:=：]\\s*[^\\s，。；、）)】」\"'<>]{4,}"
    )
    private val PREFIXED_KEY = Regex("\\b(?:sk-[A-Za-z0-9_-]{8,}|AIza[0-9A-Za-z_-]{16,}|ghp_[A-Za-z0-9]{16,}|AKIA[0-9A-Z]{12,})")

    // 敏感字段扫描（用于单测与交付物扫描；只报告命中类型与位置，不回显原文）
    private val SCAN_URI = Regex("(?i)(?:file|content|android\\.resource)://")
    private val SCAN_WINDOWS_PATH = Regex("[A-Za-z]:[\\\\/]")
    private val SCAN_UNC_PATH = Regex("\\\\\\\\[A-Za-z0-9_.-]+\\\\")
    private val SCAN_UNIX_PATH = Regex(
        "(?<![A-Za-z0-9_])/(?:storage|sdcard|data|mnt|system|tmp|var|home|Users|root|opt|etc|Android)/"
    )
    private val SCAN_DEVICE_TOKEN = Regex(
        "(?i)(?:android[_ ]?id|imei|meid|serial(?:[_ ]?no)?|mac[_ ]?address|build\\.(?:model|device|fingerprint)|设备型号|设备序列号)\\s*[:=：]?\\s*[^\\n，。；、）)】」\"']{3,}"
    )
    private val SCAN_IMAGE_DATA = Regex("(?i)data:image/|base64,")

    /**
     * 生成匿名展示样例文本。只输出 [report] 中已匿名化的标题 / 详情与字段级依据；
     * [sensitiveTokens] 由调用方通过 [CreatorDecisionSummary.sensitiveTokensFrom] 收集当前工程素材路径 / 文件名。
     */
    fun formatAnonymous(
        report: CreatorJourneyReport,
        sensitiveTokens: List<String> = emptyList(),
        quoteId: String? = null
    ): String {
        val sb = StringBuilder()
        sb.appendLine(TITLE)
        sb.appendLine(DISCLOSURE)
        sb.appendLine("默认排除：${EXCLUDED_ITEMS.joinToString("；")}。")
        sb.appendLine("脱敏规则：复用 CreatorDecisionSummary.sanitize（路径 / URI / 设备标识 / 素材文件名与词干替换），并额外替换常见密钥样式。")
        sb.appendLine()

        val quote = report.quotes.firstOrNull { it.id == quoteId }
            ?: report.quotes.firstOrNull { it.id == report.defaultQuoteId }
            ?: report.quotes.firstOrNull()

        sb.appendLine("概览")
        sb.appendLine("- 工程：匿名工程（工程名已排除，本地数据${if (report.isDemoData) "标记为演示数据" else "未标记为演示数据"}）")
        sb.appendLine("- 可追溯原句：${report.quotes.size} 条（原句原文匿名，不显示）")
        sb.appendLine(
            "- 证据计数：" + report.gradeCounts.joinToString(" · ") { "${it.grade.label} ${it.count} 项" }
        )
        sb.appendLine("- 结论：${anonymousHeadline(report, quote)}")
        sb.appendLine()

        if (quote == null) {
            sb.appendLine("原句旅程")
            sb.appendLine("- 暂无记录：该工程没有口述 / 字幕原句可追溯（不推断创作过程）。")
            sb.appendLine()
        } else {
            sb.appendLine("原句旅程（沿原句 #${quote.index}）")
            sb.appendLine(
                "- 原句 #${quote.index}：${if (quote.timedCue) "逐句字幕时间码" else "片段级场记 / 字幕稿（无逐句时间码）"}" +
                    "；当前状态：${quote.status.label}" +
                    (quote.timelineStartMs?.let { "；成片位置 ${CreatorJourneyEngine.fmtMs(it)}–${CreatorJourneyEngine.fmtMs(quote.timelineEndMs ?: it)}" } ?: "") +
                    "；源时间范围：" + (if (quote.sourceStartMs != null && quote.sourceEndMs != null) {
                        "${CreatorJourneyEngine.fmtMs(quote.sourceStartMs)}–${CreatorJourneyEngine.fmtMs(quote.sourceEndMs)}"
                    } else "片段级无逐句时间码") +
                    "（原文匿名）"
            )
            quote.stages.forEach { block ->
                sb.appendLine()
                sb.appendLine("▸ ${block.stage.label}（${block.entries.size} 条证据）")
                if (block.entries.isEmpty()) {
                    sb.appendLine("  - ${block.notRecordedReason.ifBlank { "暂无记录" }}")
                } else {
                    block.entries.forEach { e -> appendEntry(sb, e, "  ") }
                }
            }
            sb.appendLine()
        }

        sb.appendLine("证据分组（当前可观察状态 / 确有时间戳的操作 / AI 建议 / 人工确认分开标注）")
        report.sections.forEach { section ->
            sb.appendLine()
            sb.appendLine("【${section.title}】")
            if (section.entries.isEmpty()) {
                sb.appendLine("  - ${section.notRecordedReason.ifBlank { "暂无记录" }}")
            } else {
                section.entries.forEach { e -> appendEntry(sb, e, "  ") }
            }
        }
        sb.appendLine()

        sb.appendLine("口径说明")
        report.notes.forEach { sb.appendLine("- $it") }
        sb.appendLine("- 匿名样例不包含：${EXCLUDED_ITEMS.joinToString("；")}。")
        sb.appendLine("- 本匿名样例没有数字签名；如需可验证的签名回执，请在应用内使用「可验证创作回执」。")

        val raw = sb.toString()
        return sanitizeAnonymous(raw, sensitiveTokens)
    }

    private fun anonymousHeadline(report: CreatorJourneyReport, quote: JourneyQuote?): String {
        if (quote == null) return "暂无记录：该工程还没有可追溯原句（不推断创作过程）"
        val recorded = quote.stages.count { it.recorded }
        val empty = quote.stages.size - recorded
        return "沿原句 #${quote.index} 查看：${recorded} 个阶段有记录、${empty} 个阶段暂无记录；各部分按证据类型分开标注，不臆造时间戳与操作来源"
    }

    private fun appendEntry(sb: StringBuilder, e: JourneyEntry, indent: String) {
        val title = e.anonTitle ?: e.title
        val detail = e.anonDetail ?: e.detail
        sb.appendLine("$indent- [${e.grade.label}] $title")
        if (detail.isNotBlank()) sb.appendLine("$indent  说明：$detail")
        sb.appendLine(
            "$indent  依据：${e.anonEvidence ?: e.evidence}" +
                when {
                    e.timestampMs != null -> " · 时间：${CreatorJourneyEngine.fmtDateTimeUtc(e.timestampMs)}（${e.timestampBasis}）"
                    else -> " · 无时间戳"
                } +
                when {
                    e.locator != null -> " · 定位：可定位（${e.locator.label}）"
                    !e.invalidReason.isNullOrBlank() -> " · 来源提示：${e.invalidReason}"
                    else -> ""
                }
        )
    }

    /** 二次脱敏：复用 [CreatorDecisionSummary.sanitize]，并替换密钥样式与图片数据。 */
    fun sanitizeAnonymous(raw: String, sensitiveTokens: List<String> = emptyList()): String {
        var out = DATA_URI_IMAGE.replace(raw, PLACEHOLDER_IMAGE)
        out = BEARER_TOKEN.replace(out, PLACEHOLDER_KEY)
        out = API_KEY_ASSIGN.replace(out, PLACEHOLDER_KEY)
        out = PREFIXED_KEY.replace(out, PLACEHOLDER_KEY)
        out = CreatorDecisionSummary.sanitize(out, sensitiveTokens)
        return out
    }

    /** 敏感字段扫描：返回命中类型（含位置），不返回命中的原文。空列表表示未发现已知敏感样式。 */
    fun sensitiveFieldScan(text: String): List<String> {
        val findings = mutableListOf<String>()
        fun scan(name: String, regex: Regex) {
            var count = 0
            var first = -1
            regex.findAll(text).forEach { m ->
                if (first < 0) first = m.range.first
                count += 1
            }
            if (count > 0) findings += "$name ×$count（首次出现位置 $first）"
        }
        scan("本机 / 内容 URI", SCAN_URI)
        scan("Windows 路径", SCAN_WINDOWS_PATH)
        scan("UNC 路径", SCAN_UNC_PATH)
        scan("Unix / Android 绝对路径", SCAN_UNIX_PATH)
        scan("设备标识样式", SCAN_DEVICE_TOKEN)
        val keyRegexes = listOf(BEARER_TOKEN, API_KEY_ASSIGN, PREFIXED_KEY)
        val keyCount = keyRegexes.sumOf { r -> r.findAll(text).count() }
        if (keyCount > 0) {
            val first = keyRegexes.mapNotNull { r -> r.find(text)?.range?.first }.minOrNull() ?: -1
            findings += "密钥样式（Bearer / key 赋值 / 前缀密钥）×$keyCount（首次出现位置 $first）"
        }
        scan("图片 / Base64 数据", SCAN_IMAGE_DATA)
        return findings
    }
}
