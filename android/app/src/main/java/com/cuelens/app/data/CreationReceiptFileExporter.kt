package com.cuelens.app.data

import android.content.Context
import android.os.Environment
import com.cuelens.app.receipt.CreationReceipt
import com.cuelens.app.receipt.CreationReceiptBuilder
import com.cuelens.app.receipt.CreationReceiptFormatter
import com.cuelens.app.receipt.CreationReceiptJson
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * 创作回执落盘：在应用外部私有目录 `Documents/CueLens/receipts/` 下写入四份内容一致的文件：
 * - `.json`：完整结构化回执 + 内容摘要哈希 + 核验规则（可供程序校验）；
 * - `.txt`：易读纯文本；
 * - `.md`：Markdown 易读版；
 * - `.html`：自包含可打印版（浏览器打开后「打印 → 另存为 PDF」即可得到 PDF，工程不直接生成 PDF）。
 *
 * 与遥测 / 透明度说明 / 反馈导出同一目录体系，可经现有 FileProvider 分享；文件不含本机绝对路径或个人凭证。
 */
object CreationReceiptFileExporter {

    const val EXPORT_DIR_NAME = "receipts"
    const val MIME_JSON = "application/json"
    const val MIME_TEXT = "text/plain"
    const val MIME_MARKDOWN = "text/markdown"
    const val MIME_HTML = "text/html"

    data class ExportResult(
        val receiptNo: String,
        val jsonPath: String,
        val textPath: String,
        val markdownPath: String,
        val htmlPath: String
    ) {
        val allPaths: List<String> get() = listOf(jsonPath, textPath, markdownPath, htmlPath)
    }

    fun mimeTypeFor(path: String): String = when {
        path.endsWith(".json", ignoreCase = true) -> MIME_JSON
        path.endsWith(".md", ignoreCase = true) -> MIME_MARKDOWN
        path.endsWith(".html", ignoreCase = true) -> MIME_HTML
        else -> MIME_TEXT
    }

    fun exportAll(context: Context, receipt: CreationReceipt): ExportResult {
        val baseDir = File(context.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS), "CueLens")
        val outDir = File(baseDir, EXPORT_DIR_NAME)
        if (!outDir.exists()) outDir.mkdirs()
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US)
            .apply { timeZone = TimeZone.getTimeZone("UTC") }
            .format(Date(receipt.generatedAtMs))
        val safeNo = receipt.receiptNo.replace(Regex("[^A-Za-z0-9_\\-]"), "_").ifBlank { "receipt" }
        val baseName = "cuelens_receipt_${safeNo}_$stamp"
        val json = File(outDir, "$baseName.json")
        val txt = File(outDir, "$baseName.txt")
        val md = File(outDir, "$baseName.md")
        val html = File(outDir, "$baseName.html")
        json.writeText(CreationReceiptJson.formatJson(receipt), Charsets.UTF_8)
        txt.writeText(CreationReceiptFormatter.formatPlainText(receipt), Charsets.UTF_8)
        md.writeText(CreationReceiptFormatter.formatMarkdown(receipt), Charsets.UTF_8)
        html.writeText(CreationReceiptFormatter.formatPrintableHtml(receipt), Charsets.UTF_8)
        return ExportResult(
            receiptNo = receipt.receiptNo,
            jsonPath = json.absolutePath,
            textPath = txt.absolutePath,
            markdownPath = md.absolutePath,
            htmlPath = html.absolutePath
        )
    }
}
