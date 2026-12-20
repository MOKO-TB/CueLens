package com.cuelens.app.ui.components

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import com.cuelens.app.receipt.CreationReceipt
import com.cuelens.app.receipt.CreationReceiptFormatter

/**
 * 回执编号贴纸（1080×1080，端侧 Canvas 绘制，无网络 / 无外部字体 / 无二维码依赖）。
 *
 * 这是可选配套贴纸：以大字号展示「回执编号 + 内容摘要短码 + 项目与成片摘要 + MP4 元数据状态」，
 * 方便贴在视频封面 / 发布页；它不是二维码，完整 64 位摘要与核验方式以回执 JSON / 可打印 HTML 为准。
 */
object CreationReceiptStickerRenderer {

    const val BASE_SIZE = 1080

    private const val BG = 0xFFF4F1EA.toInt()
    private const val CARD = 0xFFFFFFFF.toInt()
    private const val INK = 0xFF111318.toInt()
    private const val SUB = 0xFF4B5160.toInt()
    private const val MUTED = 0xFF7A8191.toInt()
    private const val BLUE = 0xFF1D4ED8.toInt()
    private const val BLUE_SOFT = 0xFFEDF3FF.toInt()
    private const val GREEN = 0xFF166534.toInt()
    private const val GREEN_SOFT = 0xFFEAF7EE.toInt()
    private const val AMBER = 0xFF92400E.toInt()
    private const val AMBER_SOFT = 0xFFFDF4E3.toInt()

    fun render(receipt: CreationReceipt, size: Int = BASE_SIZE): Bitmap? {
        if (size <= 0) return null
        val bitmap = try {
            Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        } catch (_: Throwable) {
            return null
        }
        try {
            val canvas = Canvas(bitmap)
            val scale = size.toFloat() / BASE_SIZE
            canvas.scale(scale, scale)
            drawSticker(canvas, receipt)
            return bitmap
        } catch (_: Throwable) {
            bitmap.recycle()
            return null
        }
    }

    private fun drawSticker(canvas: Canvas, receipt: CreationReceipt) {
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        val sans = Typeface.create("sans-serif", Typeface.NORMAL)
        val sansBold = Typeface.create("sans-serif", Typeface.BOLD)
        val mono = Typeface.create(Typeface.MONOSPACE, Typeface.NORMAL)
        val monoBold = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)

        canvas.drawColor(BG)
        val card = RectF(44f, 44f, 1036f, 1036f)
        fill.color = CARD
        canvas.drawRoundRect(card, 44f, 44f, fill)
        stroke.color = INK
        stroke.strokeWidth = 4f
        canvas.drawRoundRect(card, 44f, 44f, stroke)

        // 顶部品牌色条
        fill.color = BLUE
        canvas.drawRoundRect(RectF(44f, 44f, 1036f, 66f), 44f, 44f, fill)
        fill.color = CARD
        canvas.drawRect(RectF(44f, 56f, 1036f, 70f), fill)

        // 水印式大号编号底纹（极浅）
        val watermark = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0x0A111318
            typeface = monoBold
            textSize = 190f
            textAlign = Paint.Align.RIGHT
        }
        canvas.drawText("CL", 1008f, 330f, watermark)

        // 品牌与标题
        val brand = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = BLUE
            typeface = sansBold
            textSize = 25f
            letterSpacing = 0.06f
        }
        canvas.drawText("CUELENS 随拍场记 · 成片数据护照", 92f, 124f, brand)

        val title = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = INK
            typeface = sansBold
            textSize = 62f
        }
        canvas.drawText("可验证创作回执", 92f, 206f, title)

        val subtitle = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = SUB
            typeface = sans
            textSize = 25f
        }
        canvas.drawText("编号贴纸 · 文本编号（非二维码）", 94f, 250f, subtitle)

        // 分隔线
        fill.color = 0xFFE1DCD1.toInt()
        canvas.drawRect(RectF(92f, 280f, 988f, 283f), fill)

        // 回执编号
        val label = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = MUTED
            typeface = sansBold
            textSize = 24f
            letterSpacing = 0.04f
        }
        canvas.drawText("回执编号 / RECEIPT NO.", 92f, 334f, label)
        val noPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = INK
            typeface = monoBold
            textSize = 56f
        }
        val fittedNo = fitText(receipt.receiptNo, noPaint, 896f)
        canvas.drawText(fittedNo, 92f, 400f, noPaint)

        // 内容摘要短码
        canvas.drawText("内容摘要 SHA-256（前 16 位分组）", 92f, 454f, label)
        val hashGrouped = receipt.contentHash.take(16).uppercase().chunked(4).joinToString(" ")
        val hashPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = BLUE
            typeface = monoBold
            textSize = 38f
        }
        canvas.drawText(hashGrouped.ifBlank { "不可用" }, 92f, 512f, hashPaint)
        val hashNote = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = SUB
            typeface = sans
            textSize = 23f
        }
        canvas.drawText("完整 64 位哈希与核验步骤见回执 JSON / HTML", 92f, 552f, hashNote)

        // 项目与成片摘要
        fill.color = 0xFFF8F6F1.toInt()
        canvas.drawRoundRect(RectF(80f, 590f, 1000f, 800f), 24f, 24f, fill)
        stroke.color = 0xFFE1DCD1.toInt()
        stroke.strokeWidth = 2f
        canvas.drawRoundRect(RectF(80f, 590f, 1000f, 800f), 24f, 24f, stroke)

        val projectPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = INK
            typeface = sansBold
            textSize = 42f
        }
        canvas.drawText(fitText(receipt.project.title, projectPaint, 848f), 108f, 652f, projectPaint)

        val factPart = "事实 ${receipt.facts.verifiedCount}/${receipt.facts.totalCount}"
        val metaLine = "成片 ${CreationReceiptFormatter.formatClock(receipt.finalCut.durationMs)} · " +
            "源素材 ${receipt.sources.size} 段 · $factPart · 章节 ${receipt.chapters.items.size} 个"
        val metaPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = SUB
            typeface = sans
            textSize = 27f
        }
        canvas.drawText(fitText(metaLine, metaPaint, 848f), 108f, 704f, metaPaint)

        val aiText = "AI 辅助声明：" + receipt.aiParticipation.declaration.label
        val aiPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = INK
            typeface = sans
            textSize = 25f
        }
        canvas.drawText(fitText(aiText, aiPaint, 848f), 108f, 748f, aiPaint)
        if (receipt.project.isDemoData) {
            val demoPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = AMBER
                typeface = sansBold
                textSize = 24f
            }
            canvas.drawText("演示数据 · 非真实拍摄", 108f, 784f, demoPaint)
        } else {
            val sourceLine = "素材来源：" + receipt.materialSourceLabel
            val sourcePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = SUB
                typeface = sans
                textSize = 23f
            }
            canvas.drawText(fitText(sourceLine, sourcePaint, 848f), 108f, 784f, sourcePaint)
        }

        // MP4 元数据状态标签
        val embedded = receipt.mp4Metadata.embedded
        val badgeRect = RectF(92f, 832f, 620f, 890f)
        fill.color = if (embedded) GREEN_SOFT else AMBER_SOFT
        canvas.drawRoundRect(badgeRect, 29f, 29f, fill)
        val badgeText = if (embedded) "MP4 元数据：已写入回执编号 + AI 声明" else "MP4 元数据：未写入回执编号"
        val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (embedded) GREEN else AMBER
            typeface = sansBold
            textSize = 24f
        }
        canvas.drawText(fitText(badgeText, badgePaint, 480f), 118f, 869f, badgePaint)

        // 签发时间与来源说明
        val timePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = SUB
            typeface = sans
            textSize = 24f
        }
        canvas.drawText("生成时间：${CreationReceiptFormatter.formatUtcTimestamp(receipt.generatedAtMs)}", 92f, 940f, timePaint)

        val footer = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = MUTED
            typeface = sans
            textSize = 21f
        }
        val footerText = "端侧生成 · 编号 ${receipt.receiptNo} · 工具 ${receipt.tool.versionName} (${receipt.tool.versionCode})"
        canvas.drawText(fitText(footerText, footer, 896f), 92f, 978f, footer)
    }

    private fun fitText(raw: String, paint: Paint, maxWidth: Float): String {
        val text = raw.replace(Regex("\\s+"), " ").trim()
        if (text.isEmpty()) return ""
        if (paint.measureText(text) <= maxWidth) return text
        val ellipsis = "…"
        val ellipsisWidth = paint.measureText(ellipsis)
        var end = text.length
        while (end > 1 && paint.measureText(text.substring(0, end)) + ellipsisWidth > maxWidth) {
            end--
        }
        return text.substring(0, end).trimEnd() + ellipsis
    }
}
