package com.cuelens.app.data

import android.content.Context
import android.os.Environment
import com.cuelens.app.feedback.FeedbackPanelExporter
import com.cuelens.app.feedback.FeedbackPanelSnapshot
import java.io.File

/**
 * 匿名导出落盘：在应用专属外部目录 `Android/data/com.cuelens.app/files/Documents/CueLens/feedback/`
 * （`getExternalFilesDir(DIRECTORY_DOCUMENTS)/CueLens/feedback`，不是系统公共 Documents；卸载应用会清除）
 * 写入试用反馈 CSV、对照评测 CSV 与 Markdown 汇总报告（与现有遥测 CSV 同一目录体系，可经 FileProvider 分享）。
 */
object FeedbackPanelFileExporter {
    const val EXPORT_DIR_NAME = "feedback"
    const val MIME_CSV = "text/csv"
    const val MIME_MARKDOWN = "text/markdown"

    data class ExportResult(
        val feedbackCsvPath: String,
        val comparisonCsvPath: String,
        val reportMarkdownPath: String
    ) {
        val allPaths: List<String> get() = listOf(feedbackCsvPath, comparisonCsvPath, reportMarkdownPath)
    }

    fun exportAll(context: Context, snapshot: FeedbackPanelSnapshot): ExportResult {
        val baseDir = File(context.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS), "CueLens")
        val outDir = File(baseDir, EXPORT_DIR_NAME)
        if (!outDir.exists()) outDir.mkdirs()
        val stamp = FeedbackPanelExporter.formatDateTime(System.currentTimeMillis())
            .replace("-", "").replace(":", "").replace(" ", "_")
        val feedbackCsv = File(outDir, "cuelens_trial_feedback_$stamp.csv")
        val comparisonCsv = File(outDir, "cuelens_comparison_$stamp.csv")
        val reportMd = File(outDir, "cuelens_feedback_report_$stamp.md")
        // CSV 带 BOM，便于 Excel 直接识别中文（与 TelemetryCsvExporter 一致）
        feedbackCsv.writeText("\uFEFF" + FeedbackPanelExporter.buildFeedbackCsv(snapshot.feedbacks), Charsets.UTF_8)
        comparisonCsv.writeText("\uFEFF" + FeedbackPanelExporter.buildComparisonCsv(snapshot.comparisons), Charsets.UTF_8)
        reportMd.writeText(FeedbackPanelExporter.buildMarkdownReport(snapshot, System.currentTimeMillis()), Charsets.UTF_8)
        return ExportResult(
            feedbackCsvPath = feedbackCsv.absolutePath,
            comparisonCsvPath = comparisonCsv.absolutePath,
            reportMarkdownPath = reportMd.absolutePath
        )
    }
}
