package com.cuelens.app.data

import android.content.Context
import android.os.Environment
import com.cuelens.app.transparency.AiTransparencyBuilder
import com.cuelens.app.transparency.AiTransparencyReport
import java.io.File

/**
 * AI 决策说明落盘：在应用外部私有目录 `Documents/CueLens/transparency/` 下写入纯文本与 Markdown
 * 两份说明（与遥测 / 反馈导出同一目录体系，可经 FileProvider 分享）。文件不含任何本机路径或个人凭证。
 */
object AiTransparencyFileExporter {
    const val EXPORT_DIR_NAME = "transparency"
    const val MIME_TEXT = "text/plain"
    const val MIME_MARKDOWN = "text/markdown"

    data class ExportResult(
        val textPath: String,
        val markdownPath: String
    ) {
        val allPaths: List<String> get() = listOf(textPath, markdownPath)
    }

    fun exportAll(context: Context, report: AiTransparencyReport, generatedAtMs: Long = System.currentTimeMillis()): ExportResult {
        val baseDir = File(context.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS), "CueLens")
        val outDir = File(baseDir, EXPORT_DIR_NAME)
        if (!outDir.exists()) outDir.mkdirs()
        val stamp = AiTransparencyBuilder.formatTimestamp(generatedAtMs)
            .replace("-", "").replace(":", "").replace(" ", "_")
        val txt = File(outDir, "cuelens_ai_decisions_$stamp.txt")
        val md = File(outDir, "cuelens_ai_decisions_$stamp.md")
        txt.writeText(AiTransparencyBuilder.formatPlainText(report, generatedAtMs), Charsets.UTF_8)
        md.writeText(AiTransparencyBuilder.formatMarkdown(report, generatedAtMs), Charsets.UTF_8)
        return ExportResult(textPath = txt.absolutePath, markdownPath = md.absolutePath)
    }
}
