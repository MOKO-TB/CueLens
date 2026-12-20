package com.cuelens.app.share

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * 分享回顾长图的端侧 Canvas / Bitmap 渲染器（无网络、无 Key 可用）。
 *
 * - 设计坐标系固定 1080×1920，按 [width] 等比缩放（预览可传 540 渲染 540×960 以降低内存占用）；
 * - 所有换行文本使用 [StaticLayout]（中文按字断行 + 超长省略），单行文本由 [ShareReviewLogic] 预算裁剪；
 * - 封面帧按目标尺寸做 2 的幂次降采样后再居中裁切绘制，绘制完成后立即回收临时封面位图；
 * - 三套模板（墨白杂志 / 暖调胶片 / 暗夜银幕）只改变视觉，不改变内容口径；演示数据在封面右上角与页脚均有显著标注。
 */
object ShareReviewRenderer {

    const val BASE_WIDTH = ShareReviewLogic.BASE_WIDTH
    const val BASE_HEIGHT = ShareReviewLogic.BASE_HEIGHT

    private const val OUTER = 64f
    private const val CONTENT_W = BASE_WIDTH - OUTER * 2f
    private const val COVER_BOTTOM = 584f
    private const val FOOTER_DIVIDER_Y = 1838f
    private const val FOOTER_BASELINE = 1878f
    private const val BRAND_PILL_TEXT = "CueLens 随拍场记"

    private data class Palette(
        val bg: Int,
        val ink: Int,
        val secondary: Int,
        val muted: Int,
        val accent: Int,
        val card: Int,
        val cardBorder: Int,
        val divider: Int,
        val success: Int,
        val demo: Int,
        val demoInk: Int,
        val badgeBg: Int,
        val badgeInk: Int,
        val fallbackTop: Int,
        val fallbackBottom: Int,
        val serifTitle: Boolean
    )

    private fun paletteFor(template: ReviewTemplate): Palette = when (template) {
        ReviewTemplate.MAGAZINE -> Palette(
            bg = 0xFFF6F3EC.toInt(),
            ink = 0xFF16181D.toInt(),
            secondary = 0xFF565B66.toInt(),
            muted = 0xFF838894.toInt(),
            accent = 0xFF2563EB.toInt(),
            card = 0xFFFFFFFF.toInt(),
            cardBorder = 0xFFE3DED2.toInt(),
            divider = 0xFFDAD4C7.toInt(),
            success = 0xFF1E8E5A.toInt(),
            demo = 0xFFE0532F.toInt(),
            demoInk = Color.WHITE,
            badgeBg = 0xB30E1117.toInt(),
            badgeInk = Color.WHITE,
            fallbackTop = 0xFF3B5BDB.toInt(),
            fallbackBottom = 0xFF101828.toInt(),
            serifTitle = false
        )

        ReviewTemplate.FILM -> Palette(
            bg = 0xFFF3E7D2.toInt(),
            ink = 0xFF2C2016.toInt(),
            secondary = 0xFF6B5745.toInt(),
            muted = 0xFF937E69.toInt(),
            accent = 0xFFC2602B.toInt(),
            card = 0xFFFFFBF3.toInt(),
            cardBorder = 0xFFE0CFB4.toInt(),
            divider = 0xFFD8C5A6.toInt(),
            success = 0xFF3E7C4F.toInt(),
            demo = 0xFFB3402A.toInt(),
            demoInk = Color.WHITE,
            badgeBg = 0xCC2C2016.toInt(),
            badgeInk = 0xFFFFFBF3.toInt(),
            fallbackTop = 0xFFD08A4E.toInt(),
            fallbackBottom = 0xFF3B2416.toInt(),
            serifTitle = true
        )

        ReviewTemplate.NIGHT -> Palette(
            bg = 0xFF0D1118.toInt(),
            ink = 0xFFF3F5F8.toInt(),
            secondary = 0xFFB6BDCB.toInt(),
            muted = 0xFF7E8798.toInt(),
            accent = 0xFF6D9BFF.toInt(),
            card = 0xFF161C27.toInt(),
            cardBorder = 0xFF2A3345.toInt(),
            divider = 0xFF262E3D.toInt(),
            success = 0xFF58C98B.toInt(),
            demo = 0xFFFF6B4A.toInt(),
            demoInk = 0xFF1A0E0A.toInt(),
            badgeBg = 0x99101620.toInt(),
            badgeInk = 0xFFF3F5F8.toInt(),
            fallbackTop = 0xFF22355C.toInt(),
            fallbackBottom = 0xFF070A0F.toInt(),
            serifTitle = false
        )
    }

    /**
     * 渲染分享回顾长图。
     *
     * @param width 输出宽度（默认 1080，高度按 9:16 等比计算；预览建议 540 以节省内存）
     * @return 渲染完成的位图；失败（如内存不足）返回 null，由调用方展示可读错误
     */
    fun render(plan: ReviewLayoutPlan, coverPath: String?, width: Int = BASE_WIDTH): Bitmap? {
        if (width <= 0) return null
        val scale = width.toFloat() / BASE_WIDTH
        val height = (BASE_HEIGHT * scale).roundToInt().coerceAtLeast(1)
        val bitmap = try {
            Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        } catch (_: Throwable) {
            return null
        }
        val cover = coverPath?.takeIf { it.isNotBlank() }?.let { decodeCover(it, width) }
        try {
            val canvas = Canvas(bitmap)
            canvas.scale(scale, scale)
            drawCard(canvas, plan, cover)
            return bitmap
        } catch (_: Throwable) {
            bitmap.recycle()
            return null
        } finally {
            cover?.let { if (!it.isRecycled) it.recycle() }
        }
    }

    /** 按目标显示宽度做 2 的幂次降采样，避免直接解码整张高分辨率封面导致内存峰值。 */
    private fun decodeCover(path: String, targetWidthPx: Int): Bitmap? {
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(path, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            var sample = 1
            val safeTarget = targetWidthPx.coerceAtLeast(1)
            while (bounds.outWidth / (sample * 2) >= safeTarget && bounds.outHeight / (sample * 2) >= safeTarget / 2) {
                sample *= 2
            }
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            BitmapFactory.decodeFile(path, opts)
        }.getOrNull()
    }

    // ---------------------------------------------------------------------
    // 主绘制
    // ---------------------------------------------------------------------

    private fun drawCard(canvas: Canvas, plan: ReviewLayoutPlan, cover: Bitmap?) {
        val p = paletteFor(plan.template)
        canvas.drawColor(p.bg)
        when (plan.template) {
            ReviewTemplate.FILM -> drawFilmCover(canvas, plan, cover, p)
            ReviewTemplate.NIGHT -> drawFullBleedCover(canvas, plan, cover, p, blendToBg = true)
            ReviewTemplate.MAGAZINE -> drawFullBleedCover(canvas, plan, cover, p, blendToBg = false)
        }

        var y = COVER_BOTTOM

        // 先量出各分区高度，把富余留白均分到分区之间，避免内容较少时底部出现大块空白
        val titlePaint = textPaint(66f, p.ink, bold = true, serif = p.serifTitle)
        val titleLayout = layoutOf(plan.title, titlePaint, CONTENT_W.toInt(), maxLines = 2, lineMult = 1.12f)
        val cardPad = 20f
        val innerX = OUTER + 22f
        val innerW = (CONTENT_W - 44f).toInt()
        val aiLayout = layoutOf(plan.aiDisclosureText, textPaint(24f, p.secondary), innerW, maxLines = 2, lineMult = 1.24f)
        val rightsLayout = layoutOf(plan.rightsText, textPaint(24f, p.muted), innerW, maxLines = 2, lineMult = 1.24f)
        val headerH = 34f
        val cardH = cardPad + headerH + 6f + aiLayout.height + 8f + rightsLayout.height + cardPad

        val titleBlockH = titleLayout.height + 12f
        val metaBlockH = 46f
        val demoBlockH = if (plan.demoNotice != null) 40f else 0f
        val chaptersBlockH = 46f + (if (plan.chapters.isEmpty()) 46f else plan.chapters.size * 44f) + 12f
        val quotesBlockH = 46f + (if (plan.quotes.isEmpty()) 46f else plan.quotes.size * 46f) + 12f
        val factsBlockH = 46f + (if (plan.verifiedFacts.isEmpty()) 46f else plan.verifiedFacts.size * 42f) + 10f
        val naturalEnd = COVER_BOTTOM + titleBlockH + metaBlockH + demoBlockH + 10f +
            chaptersBlockH + quotesBlockH + factsBlockH + cardH
        val slack = (FOOTER_DIVIDER_Y - 26f - naturalEnd).coerceAtLeast(0f)
        val extraGap = slack / 4f

        // 1) 项目标题（最多 2 行，超长省略）
        canvas.drawStatic(titleLayout, OUTER, y)
        y += titleBlockH

        // 2) 拍摄日期 · 时长 · 镜头数
        canvas.drawText(plan.metaLine, OUTER, y + 32f, textPaint(30f, p.secondary))
        y += metaBlockH

        // 3) 演示数据声明（仅演示工程显示；封面右上角另有徽标）
        plan.demoNotice?.let { notice ->
            canvas.drawCircle(OUTER + 7f, y + 20f, 6f, fillPaint(p.demo))
            canvas.drawText(notice, OUTER + 24f, y + 29f, textPaint(26f, p.demo, bold = true))
            y += demoBlockH
        }
        y += 10f

        // 4) 章节导览
        drawSectionHeader(canvas, "章节导览", plan.chaptersTrailing, p, y)
        y += 46f
        if (plan.chapters.isEmpty()) {
            canvas.drawText("尚未生成章节（可在剪辑台「自动章节」中生成）", OUTER, y + 28f, textPaint(28f, p.muted))
            y += 46f
        } else {
            val idxPaint = textPaint(26f, p.accent, bold = true)
            val timePaint = textPaint(26f, p.secondary)
            val chapterTitlePaint = textPaint(31f, p.ink, bold = true)
            plan.chapters.forEach { ch ->
                canvas.drawText(String.format(Locale.US, "%02d", ch.index), OUTER, y + 31f, idxPaint)
                canvas.drawText(ch.timeRange, OUTER + 56f, y + 31f, timePaint)
                canvas.drawText(ch.title, OUTER + 344f, y + 31f, chapterTitlePaint)
                y += 44f
            }
        }
        y += 12f + extraGap

        // 5) 现场金句 / 字幕摘句（仅真实文本）
        drawSectionHeader(canvas, "现场金句", "口述 / 字幕真实文本", p, y)
        y += 46f
        if (plan.quotes.isEmpty()) {
            canvas.drawText("暂无可引用的口述或字幕文本", OUTER, y + 28f, textPaint(28f, p.muted))
            y += 46f
        } else {
            val barPaint = fillPaint(p.accent)
            val quotePaint = textPaint(30f, p.ink)
            val kindPaint = textPaint(24f, p.accent, bold = true)
            plan.quotes.forEach { quote ->
                canvas.drawRoundRect(RectF(OUTER, y + 6f, OUTER + 8f, y + 38f), 4f, 4f, barPaint)
                canvas.drawText(quote.text, OUTER + 26f, y + 32f, quotePaint)
                val kw = kindPaint.measureText(quote.kind)
                canvas.drawText(quote.kind, BASE_WIDTH - OUTER - kw, y + 31f, kindPaint)
                y += 46f
            }
        }
        y += 12f + extraGap

        // 6) 已核对事实（仅 verified 项）
        drawSectionHeader(canvas, "已核对事实", plan.factsSummary, p, y)
        y += 46f
        if (plan.verifiedFacts.isEmpty()) {
            canvas.drawText("暂无已核对事实（本图仅展示已核对项）", OUTER, y + 28f, textPaint(28f, p.muted))
            y += 46f
        } else {
            val checkPaint = strokePaint(p.success, 4.2f)
            val labelPaint = textPaint(26f, p.secondary)
            val valuePaint = textPaint(30f, p.ink, bold = true)
            plan.verifiedFacts.forEach { fact ->
                val cx = OUTER + 12f
                val cy = y + 21f
                val checkPath = Path().apply {
                    moveTo(cx - 10f, cy)
                    lineTo(cx - 3f, cy + 7f)
                    lineTo(cx + 11f, cy - 8f)
                }
                canvas.drawPath(checkPath, checkPaint)
                val labelX = OUTER + 38f
                canvas.drawText(fact.label, labelX, y + 30f, labelPaint)
                val valueX = labelX + labelPaint.measureText(fact.label) + 16f
                canvas.drawText(fact.value, valueX, y + 31f, valuePaint)
                y += 42f
            }
        }
        y += 10f + extraGap

        // 7) AI 辅助声明与权益说明卡片
        val cardRect = RectF(OUTER, y, BASE_WIDTH - OUTER, y + cardH)
        canvas.drawRoundRect(cardRect, 24f, 24f, fillPaint(p.card))
        canvas.drawRoundRect(cardRect, 24f, 24f, strokePaint(p.cardBorder, 1.5f))
        canvas.drawRoundRect(
            RectF(innerX, y + cardPad + 4f, innerX + 6f, y + cardPad + 26f),
            3f,
            3f,
            fillPaint(p.accent)
        )
        canvas.drawText("AI 辅助声明与权益说明", innerX + 16f, y + cardPad + 24f, textPaint(27f, p.ink, bold = true))
        var cardY = y + cardPad + headerH + 6f
        canvas.drawStatic(aiLayout, innerX, cardY)
        cardY += aiLayout.height + 8f
        canvas.drawStatic(rightsLayout, innerX, cardY)
        y += cardH + extraGap

        // 8) 页脚
        canvas.drawRect(OUTER, FOOTER_DIVIDER_Y, BASE_WIDTH - OUTER, FOOTER_DIVIDER_Y + 1.5f, fillPaint(p.divider))
        canvas.drawText(
            plan.footerText,
            OUTER,
            FOOTER_BASELINE,
            textPaint(24f, if (plan.isDemoData) p.demo else p.muted, bold = plan.isDemoData)
        )
        val tplPaint = textPaint(22f, p.muted)
        val tplText = "模板 · ${plan.template.displayName}"
        canvas.drawText(tplText, BASE_WIDTH - OUTER - tplPaint.measureText(tplText), FOOTER_BASELINE, tplPaint)
    }

    private fun drawSectionHeader(canvas: Canvas, title: String, trailing: String, p: Palette, y: Float) {
        canvas.drawRoundRect(RectF(OUTER, y + 8f, OUTER + 7f, y + 32f), 3.5f, 3.5f, fillPaint(p.accent))
        canvas.drawText(title, OUTER + 18f, y + 31f, textPaint(31f, p.ink, bold = true))
        if (trailing.isNotBlank()) {
            val tp = textPaint(24f, p.muted)
            val w = tp.measureText(trailing)
            canvas.drawText(trailing, BASE_WIDTH - OUTER - w, y + 30f, tp)
        }
    }

    // ---------------------------------------------------------------------
    // 封面与徽标
    // ---------------------------------------------------------------------

    private fun drawFullBleedCover(
        canvas: Canvas,
        plan: ReviewLayoutPlan,
        cover: Bitmap?,
        p: Palette,
        blendToBg: Boolean
    ) {
        val dst = RectF(0f, 0f, BASE_WIDTH.toFloat(), COVER_BOTTOM)
        drawCoverImage(canvas, cover, dst, 0f, p)
        // 顶部轻微压暗，保证状态栏区域与左上 / 右上徽标可读
        val topGrad = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, 0f, 150f,
                0x99000000.toInt(), Color.TRANSPARENT,
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, BASE_WIDTH.toFloat(), 150f, topGrad)
        if (blendToBg) {
            // 暗夜银幕：封面底部渐隐到页面背景，形成银幕过渡
            val bottomGrad = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(
                    0f, COVER_BOTTOM - 240f, 0f, COVER_BOTTOM,
                    Color.TRANSPARENT, p.bg,
                    Shader.TileMode.CLAMP
                )
            }
            canvas.drawRect(0f, COVER_BOTTOM - 240f, BASE_WIDTH.toFloat(), COVER_BOTTOM, bottomGrad)
        }
        // 品牌胶囊放在封面左下角，避免遮挡画面左上角的主体 / 既有角标；演示徽标固定右上角
        val brandTop = COVER_BOTTOM - 24f - pillHeight(p.badgeInk, 26f, 12f)
        drawBadges(canvas, plan, p, leftX = 52f, brandTop = brandTop, demoTop = 44f, rightEdge = BASE_WIDTH - 52f)
    }

    private fun drawFilmCover(canvas: Canvas, plan: ReviewLayoutPlan, cover: Bitmap?, p: Palette) {
        // 胶片齿孔（上、下两排）
        val holePaint = fillPaint(0xFFD6C09B.toInt())
        val holeCount = 12
        val holeW = 34f
        val holeH = 20f
        val step = (CONTENT_W - holeW) / (holeCount - 1)
        for (i in 0 until holeCount) {
            val x = OUTER + i * step
            canvas.drawRoundRect(RectF(x, 22f, x + holeW, 22f + holeH), 5f, 5f, holePaint)
            canvas.drawRoundRect(RectF(x, 550f, x + holeW, 550f + holeH), 5f, 5f, holePaint)
        }
        // 拍立得相框
        val frame = RectF(OUTER, 62f, BASE_WIDTH - OUTER, 536f)
        canvas.drawRoundRect(frame, 18f, 18f, fillPaint(0xFFFFFBF3.toInt()))
        canvas.drawRoundRect(frame, 18f, 18f, strokePaint(p.cardBorder, 1.5f))
        val photo = RectF(OUTER + 24f, 84f, BASE_WIDTH - OUTER - 24f, 484f)
        drawCoverImage(canvas, cover, photo, 8f, p)
        canvas.drawText("CueLens · 胶片随拍", OUTER + 34f, 518f, textPaint(24f, p.secondary, bold = true))
        val rightPaint = textPaint(20f, p.accent, bold = true, letterSpacing = 0.14f)
        val rightText = "SHARE REVIEW"
        canvas.drawText(rightText, BASE_WIDTH - OUTER - 34f - rightPaint.measureText(rightText), 517f, rightPaint)
        val brandTop = 484f - 18f - pillHeight(p.badgeInk, 26f, 12f)
        drawBadges(canvas, plan, p, leftX = OUTER + 44f, brandTop = brandTop, demoTop = 104f, rightEdge = BASE_WIDTH - OUTER - 44f)
    }

    private fun drawBadges(
        canvas: Canvas,
        plan: ReviewLayoutPlan,
        p: Palette,
        leftX: Float,
        brandTop: Float,
        demoTop: Float,
        rightEdge: Float
    ) {
        val brandPaint = textPaint(26f, p.badgeInk, bold = true)
        drawPill(canvas, BRAND_PILL_TEXT, leftX, brandTop, brandPaint, p.badgeBg, paddingH = 22f, paddingV = 12f)
        plan.demoBadge?.let { badge ->
            val dp = textPaint(26f, p.demoInk, bold = true)
            val w = dp.measureText(badge) + 22f * 2f
            drawPill(canvas, badge, rightEdge - w, demoTop, dp, p.demo, paddingH = 22f, paddingV = 12f)
        }
    }

    /** 胶囊高度：与 [drawPill] 保持同一口径（字号 / 粗体 / 色调只影响字体度量，不影响高度口径）。 */
    private fun pillHeight(color: Int, textSize: Float, paddingV: Float): Float {
        val fm = textPaint(textSize, color, bold = true).fontMetrics
        return (fm.descent - fm.ascent) + paddingV * 2f
    }

    private fun drawPill(
        canvas: Canvas,
        text: String,
        left: Float,
        top: Float,
        paint: TextPaint,
        bgColor: Int,
        paddingH: Float,
        paddingV: Float
    ) {
        val fm = paint.fontMetrics
        val w = paint.measureText(text) + paddingH * 2f
        val h = (fm.descent - fm.ascent) + paddingV * 2f
        canvas.drawRoundRect(RectF(left, top, left + w, top + h), h / 2f, h / 2f, fillPaint(bgColor))
        canvas.drawText(text, left + paddingH, top + paddingV - fm.ascent, paint)
    }

    private fun drawCoverImage(canvas: Canvas, cover: Bitmap?, dst: RectF, radius: Float, p: Palette) {
        if (cover != null && cover.width > 0 && cover.height > 0) {
            drawCenterCrop(canvas, cover, dst, radius)
            return
        }
        // 无候选封面 / 解码失败：品牌渐变占位
        canvas.save()
        if (radius > 0f) {
            canvas.clipPath(Path().apply { addRoundRect(dst, radius, radius, Path.Direction.CW) })
        } else {
            canvas.clipRect(dst)
        }
        val gradientPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                dst.left, dst.top, dst.right, dst.bottom,
                p.fallbackTop, p.fallbackBottom,
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(dst, gradientPaint)
        val cx = dst.centerX()
        val cy = dst.centerY()
        val brandPaint = textPaint(64f, Color.WHITE, bold = true, letterSpacing = 0.04f)
        val brandW = brandPaint.measureText("CueLens")
        canvas.drawText("CueLens", cx - brandW / 2f, cy + 6f, brandPaint)
        val subPaint = textPaint(28f, 0xCCFFFFFF.toInt())
        val sub = "随拍场记 · 拍摄回顾"
        canvas.drawText(sub, cx - subPaint.measureText(sub) / 2f, cy + 54f, subPaint)
        canvas.restore()
    }

    private fun drawCenterCrop(canvas: Canvas, bmp: Bitmap, dst: RectF, radius: Float) {
        val bw = bmp.width.toFloat()
        val bh = bmp.height.toFloat()
        val cropScale = max(dst.width() / bw, dst.height() / bh)
        val cropW = (dst.width() / cropScale).coerceAtMost(bw)
        val cropH = (dst.height() / cropScale).coerceAtMost(bh)
        val left = ((bw - cropW) / 2f).coerceAtLeast(0f)
        val top = ((bh - cropH) / 2f).coerceAtLeast(0f)
        val src = Rect(
            left.toInt(),
            top.toInt(),
            (left + cropW).toInt().coerceAtMost(bmp.width).coerceAtLeast(left.toInt() + 1),
            (top + cropH).toInt().coerceAtMost(bmp.height).coerceAtLeast(top.toInt() + 1)
        )
        canvas.save()
        if (radius > 0f) {
            canvas.clipPath(Path().apply { addRoundRect(dst, radius, radius, Path.Direction.CW) })
        } else {
            canvas.clipRect(dst)
        }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        canvas.drawBitmap(bmp, src, dst, paint)
        canvas.restore()
    }

    // ---------------------------------------------------------------------
    // 画笔与文本布局
    // ---------------------------------------------------------------------

    private fun fillPaint(color: Int): Paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color
        style = Paint.Style.FILL
    }

    private fun strokePaint(color: Int, width: Float): Paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color
        style = Paint.Style.STROKE
        strokeWidth = width
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private fun textPaint(
        size: Float,
        color: Int,
        bold: Boolean = false,
        serif: Boolean = false,
        letterSpacing: Float = 0f
    ): TextPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = size
        this.color = color
        typeface = Typeface.create(if (serif) "serif" else "sans-serif", if (bold) Typeface.BOLD else Typeface.NORMAL)
        this.letterSpacing = letterSpacing
    }

    private fun layoutOf(
        text: String,
        paint: TextPaint,
        width: Int,
        maxLines: Int,
        lineMult: Float
    ): StaticLayout {
        return StaticLayout.Builder.obtain(text, 0, text.length, paint, width.coerceAtLeast(1))
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setIncludePad(false)
            .setLineSpacing(0f, lineMult)
            .setMaxLines(maxLines)
            .setEllipsize(TextUtils.TruncateAt.END)
            .setBreakStrategy(Layout.BREAK_STRATEGY_HIGH_QUALITY)
            .setHyphenationFrequency(Layout.HYPHENATION_FREQUENCY_NONE)
            .build()
    }

    private fun Canvas.drawStatic(layout: StaticLayout, x: Float, y: Float) {
        save()
        translate(x, y)
        layout.draw(this)
        restore()
    }
}
