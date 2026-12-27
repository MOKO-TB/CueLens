package com.cuelens.app.data

import android.content.Context
import android.os.Environment
import com.cuelens.app.prepublish.PrePublishCheckFormatter
import com.cuelens.app.prepublish.PrePublishCheckReport
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 「发布前合规总检」报告落盘：在应用外部私有目录 `Documents/CueLens/prepublish/` 下写入纯文本与 Markdown
 * 两份报告（与 AI 决策说明 / 创作回执导出同一目录体系，可经 FileProvider 分享）。
 * 文件不含任何本机路径或个人凭证。
 */
object PrePublishCheckFileExporter {
    const val EXPORT_DIR_NAME = "prepublish"
    const val MIME_TEXT = "text/plain"
    const val MIME_MARKDOWN = "text/markdown"

    data class ExportResult(
        val textPath: String,
        val markdownPath: String
    ) {
        val allPaths: List<String> get() = listOf(textPath, markdownPath)
    }

    fun exportAll(context: Context, report: PrePublishCheckReport): ExportResult {
        val baseDir = File(context.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS), "CueLens")
        val outDir = File(baseDir, EXPORT_DIR_NAME)
        if (!outDir.exists()) outDir.mkdirs()
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date(report.generatedAtMs))
        val txt = File(outDir, "cuelens_pre_publish_check_$stamp.txt")
        val md = File(outDir, "cuelens_pre_publish_check_$stamp.md")
        txt.writeText(PrePublishCheckFormatter.formatPlainText(report), Charsets.UTF_8)
        md.writeText(PrePublishCheckFormatter.formatMarkdown(report), Charsets.UTF_8)
        return ExportResult(textPath = txt.absolutePath, markdownPath = md.absolutePath)
    }
}
