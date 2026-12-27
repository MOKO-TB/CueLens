package com.cuelens.app.prepublish

import com.cuelens.app.edge.ChapterCodec
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * 「发布前合规总检」报告文本化（纯 Kotlin，无 Android 依赖，可 JVM 单测）：
 * 同一份报告可导出为纯文本 TXT 与 Markdown，内容口径与界面完全一致。
 */
object PrePublishCheckFormatter {

    fun formatGeneratedAt(ms: Long, timeZone: TimeZone = TimeZone.getDefault()): String {
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
        fmt.timeZone = timeZone
        return fmt.format(Date(ms))
    }

    private fun summaryLine(report: PrePublishCheckReport): String =
        "通过 ${report.passCount} · 提醒 ${report.warnCount} · 不通过 ${report.failCount}（共 ${report.items.size} 项）"

    private fun metaLines(report: PrePublishCheckReport, generatedAtLabel: String): List<String> = listOf(
        "项目：${report.projectTitle}${if (report.isDemoData) "（演示数据）" else ""}",
        "生成时间：$generatedAtLabel",
        "分享范围：${report.sharingScope.displayName}",
        "平台预设：${report.platform.displayName}（仅作提示）",
        "启用片段：${report.includedClipCount} 段 · 预计成片时长：${ChapterCodec.formatTimestamp(report.totalDurationMs)}",
        "总体结论：${report.overall.label} — ${report.headline}"
    )

    /** 纯文本版（TXT）。 */
    fun formatPlainText(report: PrePublishCheckReport, timeZone: TimeZone = TimeZone.getDefault()): String {
        val sb = StringBuilder()
        sb.appendLine("CueLens 发布前合规总检报告")
        sb.appendLine("========================================")
        metaLines(report, formatGeneratedAt(report.generatedAtMs, timeZone)).forEach { sb.appendLine(it) }
        sb.appendLine(summaryLine(report))
        sb.appendLine()
        report.items.forEachIndexed { idx, item ->
            sb.appendLine("${idx + 1}. [${item.status.label}] ${item.title}")
            sb.appendLine("   原因：${item.reason}")
            item.details.forEach { sb.appendLine("   - $it") }
            if (item.action != PrePublishAction.NONE) {
                sb.appendLine("   处理：${item.action.label}")
            }
            sb.appendLine()
        }
        sb.appendLine("----------------------------------------")
        sb.appendLine(PrePublishCheckReport.ADVISORY_NOTE)
        if (report.isDemoData) {
            sb.appendLine("演示数据 · 非真实拍摄，仅用于体验产品流程。")
        }
        return sb.toString()
    }

    /** Markdown 版。 */
    fun formatMarkdown(report: PrePublishCheckReport, timeZone: TimeZone = TimeZone.getDefault()): String {
        val sb = StringBuilder()
        sb.appendLine("# CueLens 发布前合规总检报告")
        sb.appendLine()
        metaLines(report, formatGeneratedAt(report.generatedAtMs, timeZone)).forEach { sb.appendLine("- $it") }
        sb.appendLine("- 汇总：${summaryLine(report)}")
        sb.appendLine()
        sb.appendLine("## 分项结论")
        sb.appendLine()
        report.items.forEachIndexed { idx, item ->
            val badge = when (item.status) {
                PrePublishStatus.PASS -> "✅ 通过"
                PrePublishStatus.WARN -> "⚠️ 提醒"
                PrePublishStatus.FAIL -> "❌ 不通过"
            }
            sb.appendLine("### ${idx + 1}. ${item.title} — $badge")
            sb.appendLine()
            sb.appendLine(item.reason)
            if (item.details.isNotEmpty()) {
                sb.appendLine()
                item.details.forEach { sb.appendLine("- $it") }
            }
            if (item.action != PrePublishAction.NONE) {
                sb.appendLine()
                sb.appendLine("**处理**：${item.action.label}")
            }
            sb.appendLine()
        }
        sb.appendLine("---")
        sb.appendLine()
        sb.appendLine("> ${PrePublishCheckReport.ADVISORY_NOTE}")
        if (report.isDemoData) {
            sb.appendLine(">")
            sb.appendLine("> 演示数据 · 非真实拍摄，仅用于体验产品流程。")
        }
        return sb.toString()
    }
}
