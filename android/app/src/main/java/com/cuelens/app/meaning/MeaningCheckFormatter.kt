package com.cuelens.app.meaning

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * 任务卡 08 · 原意检查报告纯文本化（纯 Kotlin，可 JVM 单测；不依赖 Android，不联网）。
 * 与界面口径一致：仅列出提示与依据，不宣称客观真伪，不执行任何改写。
 */
internal object MeaningCheckFormatter {

    fun formatGeneratedAt(ms: Long, timeZone: TimeZone = TimeZone.getDefault()): String {
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
        fmt.timeZone = timeZone
        return fmt.format(Date(ms))
    }

    fun formatPlainText(report: MeaningCheckReport, timeZone: TimeZone = TimeZone.getDefault(), maxFindings: Int = 20): String {
        val sb = StringBuilder()
        sb.appendLine("CueLens 原意检查报告 · ${MeaningSemantics.LABEL}")
        sb.appendLine("========================================")
        sb.appendLine("项目：${report.projectTitle.ifBlank { "未命名随拍" }}")
        sb.appendLine("生成时间：${formatGeneratedAt(report.generatedAtMs, timeZone)}")
        sb.appendLine("核对句数：${report.evaluatedUtteranceCount} · 当前提示：${report.activeCount}（高风险 ${report.highRiskCount} / 中风险 ${report.mediumRiskCount} / 低风险 ${report.lowRiskCount} / 仅提示 ${report.infoCount}）· 已跳过 ${report.skippedCount}")
        sb.appendLine("结论：${report.headline}")
        sb.appendLine("价格变化交事实核对：${report.delegatedPriceChanges} 处 · 过期人工确认：${report.staleDecisionCount} 条 · 低可信转写原句：${report.lowConfidenceSourceCount} 句")
        sb.appendLine()
        report.sortedFindings().take(maxFindings).forEachIndexed { idx, f ->
            sb.appendLine("${idx + 1}. [${f.risk.label}] ${f.headline}")
            sb.appendLine("   原句（${f.originalLabel}）：${f.originalText}")
            sb.appendLine("   成片句：${f.editedText.ifBlank { "（成片中无这句字幕 / 原声被剪掉）" }}")
            sb.appendLine("   命中规则：${f.kinds.joinToString("、") { it.label }}")
            sb.appendLine("   原声：${f.speech.label} — ${f.speechNote}")
            if (f.pictureHint != null) sb.appendLine("   画面：${f.pictureHint.label}（仅提示核对）")
            sb.appendLine("   定位：${if (f.reliableLocation) "可靠" else "不可靠"} — ${f.locationNote}")
            if (f.restore != null && f.restore.reliable) {
                sb.appendLine("   可恢复（需预览并确认，可撤销）：${f.restore.previewNote}")
            } else {
                sb.appendLine("   自动恢复：不提供（仅手动核对 / 听原声）")
            }
            f.explanation.lines().forEach { line -> if (line.isNotBlank()) sb.appendLine("   · $line") }
            sb.appendLine()
        }
        if (report.findings.size > maxFindings) {
            sb.appendLine("… 另有 ${report.findings.size - maxFindings} 条提示未列出（界面可按风险展开）。")
            sb.appendLine()
        }
        if (report.skippedFindings.isNotEmpty()) {
            sb.appendLine("已由用户跳过 / 授权改写（不再打扰，改动后自动重算）：")
            report.skippedFindings.forEach { f ->
                sb.appendLine("- [${f.decisionKind?.label ?: "已跳过"}] ${f.headline}（原句：${f.originalText.take(28)}）")
            }
            sb.appendLine()
        }
        sb.appendLine("口径与边界：")
        report.caveats.forEach { sb.appendLine("- $it") }
        sb.appendLine("- ${MeaningSemantics.DISCLAIMER}")
        sb.appendLine("- 规则判断、用户确认与真实素材分别标识；本报告不是真伪鉴定，也不代表用户已确认。")
        return sb.toString()
    }
}
