package com.cuelens.app.data

import android.content.Context
import android.os.Environment
import com.cuelens.app.benchmark.TrialBenchmarkExporter
import com.cuelens.app.benchmark.TrialBenchmarkSnapshot
import java.io.File

/**
 * 匿名试用记录导出落盘：沿用现有体验反馈导出目录，实际为应用专属外部目录
 * `Android/data/com.cuelens.app/files/Documents/CueLens/feedback/`（由 `getExternalFilesDir(DIRECTORY_DOCUMENTS)/CueLens/feedback` 得到；
 * 不是系统公共 `Documents/CueLens/feedback/`，卸载应用会清除；界面提示用「分享」另存或 adb pull）。
 * 写入原始记录 CSV 与 Markdown 汇总报告（不写任何原话、原片或路径字段）。
 */
object TrialBenchmarkFileExporter {
    const val EXPORT_DIR_NAME = "feedback"

    data class ExportResult(
        val recordsCsvPath: String,
        val reportMarkdownPath: String
    ) {
        val allPaths: List<String> get() = listOf(recordsCsvPath, reportMarkdownPath)
    }

    fun exportAll(context: Context, snapshot: TrialBenchmarkSnapshot): ExportResult {
        val baseDir = File(context.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS), "CueLens")
        val outDir = File(baseDir, EXPORT_DIR_NAME)
        if (!outDir.exists()) outDir.mkdirs()
        val stamp = TrialBenchmarkExporter.formatDateTime(System.currentTimeMillis())
            .replace("-", "").replace(":", "").replace(" ", "_")
        val recordsCsv = File(outDir, "cuelens_trial_benchmark_$stamp.csv")
        val reportMd = File(outDir, "cuelens_trial_benchmark_report_$stamp.md")
        // CSV 带 BOM，便于 Excel 直接识别中文（与 FeedbackPanelFileExporter / TelemetryCsvExporter 一致）
        recordsCsv.writeText("\uFEFF" + TrialBenchmarkExporter.buildRecordsCsv(snapshot), Charsets.UTF_8)
        reportMd.writeText(
            TrialBenchmarkExporter.buildMarkdownReport(snapshot, System.currentTimeMillis()),
            Charsets.UTF_8
        )
        return ExportResult(
            recordsCsvPath = recordsCsv.absolutePath,
            reportMarkdownPath = reportMd.absolutePath
        )
    }
}
