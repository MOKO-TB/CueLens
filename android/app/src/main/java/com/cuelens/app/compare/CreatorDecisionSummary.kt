package com.cuelens.app.compare

/**
 * P06 · 创作者决定脱敏摘要（纯 Kotlin，可 JVM 单测；不联网、不读设备信息）。
 *
 * 只有在用户主动点击「导出脱敏摘要」时才由界面调用 [format] 生成；组合阶段不预生成。
 * 摘要只包含版本差异条目与口径说明，并做二次脱敏：
 * - 不含本机路径（Windows / UNC / Android / Unix / file / content URI）；
 * - 不含素材原名（按当前工程片段路径的文件名 / 去掉扩展名的词干替换）；
 * - 不含设备信息（摘要本身不采集任何设备字段，另对常见设备标识样式兜底）；
 * - 不含原始画面或人脸（只输出文本，不引用任何图片 / 缩略图 / Base64）。
 */
object CreatorDecisionSummary {

    private const val PLACEHOLDER_PATH = "（已脱敏路径）"
    private const val PLACEHOLDER_MATERIAL = "（已脱敏素材）"
    private const val PLACEHOLDER_DEVICE = "（已脱敏设备信息）"

    private val URI = Regex("(?i)(?:file|content|android\\.resource)://[^\\s，。；、）)】」\"'<>]+")
    private val WINDOWS_PATH = Regex("[A-Za-z]:[\\\\/][^\\s，。；、）)】」\"'<>]+")
    private val UNC_PATH = Regex("\\\\\\\\[^\\s，。；、）)】」\"'<>]+")
    private val UNIX_PATH = Regex(
        "(?<![A-Za-z0-9_])/(?:storage|sdcard|data|mnt|system|tmp|var|home|Users|root|opt|etc|Android)/[^\\s，。；、）)】」\"'<>]+"
    )
    private val DEVICE_TOKEN = Regex(
        "(?i)(?:android[_ ]?id|imei|meid|serial(?:[_ ]?no)?|mac[_ ]?address|build\\.(?:model|device|fingerprint)|设备型号|设备序列号)\\s*[:=：]?\\s*[^\\n，。；、）)】」\"']{3,}"
    )

    /**
     * 从片段来源收集需要替换的素材路径 / 文件名 / 词干。
     * 词干过短（< 4 字符）不加入，避免误伤正常文字。
     */
    fun sensitiveTokensFrom(sources: Collection<CreatorDecisionLogic.ClipSource>): List<String> {
        val out = LinkedHashSet<String>()
        sources.forEach { s ->
            val path = s.filePath.trim()
            if (path.isEmpty()) return@forEach
            out += path
            val normalized = path.replace('\\', '/')
            val base = normalized.substringAfterLast('/')
            if (base.isNotBlank()) {
                out += base
                val stem = base.substringBeforeLast('.')
                if (stem.length >= 4) out += stem
            }
        }
        return out.filter { it.trim().length >= 3 }.map { it.trim() }.sortedByDescending { it.length }
    }

    /** 生成脱敏摘要文本；每个条目带唯一追踪键与具体字段依据。 */
    fun format(
        report: CreatorDecisionLogic.CreatorDecisionReport,
        sensitiveTokens: List<String> = emptyList()
    ): String {
        val sb = StringBuilder()
        sb.appendLine("CueLens 版本差异脱敏摘要")
        sb.appendLine("生成方式：仅在用户主动导出时生成；仅文本，不含本机路径、素材原名、设备信息与原始画面 / 人脸。")
        sb.appendLine("版本 A：${report.leftName.ifBlank { "版本 A" }}")
        sb.appendLine("版本 B：${report.rightName.ifBlank { "版本 B" }}")
        sb.appendLine("结论：${report.summaryLine}")
        sb.appendLine(
            "概览：A 入剪 ${report.leftIncludedCount} 段（保留原声 ${report.leftOriginalAudioKeptCount} / 静音 ${report.leftMutedCount}）；" +
                "B 入剪 ${report.rightIncludedCount} 段（保留原声 ${report.rightOriginalAudioKeptCount} / 静音 ${report.rightMutedCount}）。" +
                "概览为版本快照计数，不单独作为变化条目。"
        )
        sb.appendLine()
        if (report.items.isEmpty()) {
            sb.appendLine("变化清单：无（未发现版本快照记录的差异）")
        } else {
            val preservedCount = report.items.count { it.traceKey.endsWith(".preserved") }
            val changedCount = report.items.size - preservedCount
            val header = if (preservedCount > 0) {
                "变化清单（共 ${report.items.size} 项：差异 $changedCount 项 + 被保留的转折 $preservedCount 项；每项附唯一追踪键与具体字段依据）："
            } else {
                "变化清单（共 ${report.items.size} 项；每项附唯一追踪键与具体字段依据）："
            }
            sb.appendLine(header)
            report.items.forEach { item ->
                sb.appendLine("${item.id} · [${item.category.label}] ${item.title}")
                sb.appendLine("   详情：${item.detail}")
                sb.appendLine("   依据：${item.evidence}")
                sb.appendLine(
                    "   追踪：${item.traceKey} · 定位：${item.primarySide} 侧 · ${item.materialDisplay}" +
                        " · 回听：${if (item.replayable) "可回听前后 3 秒" else "不可回听"}"
                )
            }
        }
        sb.appendLine()
        sb.appendLine("无法还原 / 未记录项：")
        report.notes.forEach { sb.appendLine("- $it") }
        sb.appendLine()
        sb.appendLine("说明：本摘要只列出上述可追溯条目；未记录的字段不臆造，也不把任何改动归因给 AI。")
        return sanitize(sb.toString(), sensitiveTokens)
    }

    /** 二次脱敏：路径、素材原名 / 文件名、常见设备标识样式统一替换。 */
    fun sanitize(raw: String, sensitiveTokens: List<String> = emptyList()): String {
        var out = raw
        out = URI.replace(out, PLACEHOLDER_PATH)
        out = WINDOWS_PATH.replace(out, PLACEHOLDER_PATH)
        out = UNC_PATH.replace(out, PLACEHOLDER_PATH)
        out = UNIX_PATH.replace(out, PLACEHOLDER_PATH)
        out = DEVICE_TOKEN.replace(out, PLACEHOLDER_DEVICE)
        sensitiveTokens.filter { it.length >= 3 }
            .sortedByDescending { it.length }
            .forEach { token ->
                out = Regex(Regex.escape(token), RegexOption.IGNORE_CASE).replace(out, PLACEHOLDER_MATERIAL)
            }
        return out
    }
}
