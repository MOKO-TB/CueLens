package com.cuelens.app.cloud

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.RectF
import android.graphics.Typeface
import androidx.annotation.OptIn
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BitmapOverlay
import androidx.media3.effect.OverlaySettings
import androidx.media3.effect.TextureOverlay
import com.cuelens.app.data.MotionOverlayEntity
import com.cuelens.app.data.SubtitleCueEntity
import com.cuelens.app.edge.ManualRedactionCodec
import com.cuelens.app.model.ClipTransition
import com.cuelens.app.model.FaceRegion
import com.cuelens.app.model.ManualRedactionRegion
import com.cuelens.app.model.MotionType
import com.cuelens.app.model.RedactionEffect
import com.cuelens.app.model.SubtitleStylePreset
import kotlin.math.abs
import kotlin.math.pow

/**
 * 原生 Canvas 矢量动效卡与双语字幕位图渲染器（替代高耗电离线 WebView，60fps 硬件烧录）。
 */
@OptIn(UnstableApi::class)
object CanvasOverlayRenderer {

    fun createBilingualSubtitleOverlay(
        zhText: String,
        enText: String,
        style: SubtitleStylePreset = SubtitleStylePreset.CLASSIC_DARK
    ): TextureOverlay? {
        val zh = zhText.trim()
        val en = enText.trim()
        if (zh.isEmpty() && en.isEmpty()) return null

        val bmp = drawSubtitleBitmap(zh, en, style)
        val settings = OverlaySettings.Builder()
            .setBackgroundFrameAnchor(0f, -0.76f)
            .setOverlayFrameAnchor(0f, 0f)
            .build()
        return BitmapOverlay.createStaticBitmapOverlay(bmp, settings)
    }

    /**
     * 按时间轴动态切换的多句中英双语字幕叠层：
     * 为每句预先渲染独立的 Bitmap，确保 Media3 Transformer 在句子切换时立即刷新 GPU 纹理。
     */
    fun createTimedBilingualSubtitlesOverlay(
        cues: List<SubtitleCueEntity>,
        trimStartMs: Long,
        style: SubtitleStylePreset = SubtitleStylePreset.CLASSIC_DARK,
        clipGlobalStartMs: Long = 0L,
        /** 任务卡 07：补充画面替主片目标时段时，局部成片时间按主片速度换算回主片源媒体时间；默认 1× 保持既有行为。 */
        speed: Float = 1f
    ): TextureOverlay? {
        val validCues = cues
            .filter { it.textZh.isNotBlank() || it.textEn.isNotBlank() }
            .sortedBy { it.startMs }
        if (validCues.isEmpty()) return null

        val rendered = validCues.map { cue ->
            cue to drawSubtitleBitmap(cue.textZh.trim(), cue.textEn.trim(), style)
        }
        val emptyBmp = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888)

        // v0.17.1 修复：presentationTimeUs 是合成时间线全局时间，先减去片段全局起点再按原片时间匹配逐句字幕。
        fun findMatch(presentationTimeUs: Long): Pair<SubtitleCueEntity, Bitmap>? {
            val index = OverlayTimebase.activeCueIndex(
                cues = validCues,
                trimStartMs = trimStartMs,
                clipGlobalStartMs = clipGlobalStartMs,
                presentationTimeUs = presentationTimeUs,
                speed = speed
            ) ?: return null
            return rendered[index]
        }

        return object : BitmapOverlay() {
            override fun getBitmap(presentationTimeUs: Long): Bitmap {
                return findMatch(presentationTimeUs)?.second ?: emptyBmp
            }

            override fun getOverlaySettings(presentationTimeUs: Long): OverlaySettings {
                val visible = findMatch(presentationTimeUs) != null
                return OverlaySettings.Builder()
                    .setBackgroundFrameAnchor(0f, -0.76f)
                    .setOverlayFrameAnchor(0f, 0f)
                    .setAlphaScale(if (visible) 1f else 0f)
                    .build()
            }
        }
    }

    fun createAnimatedMotionCardOverlay(
        motion: MotionOverlayEntity,
        clipGlobalStartMs: Long = 0L
    ): TextureOverlay {
        val cardBmp = drawMotionCardBitmap(motion)
        val startUs = motion.startOffsetMs.coerceAtLeast(0L) * 1000L
        val endUs = (motion.startOffsetMs + motion.durationMs.coerceAtLeast(600L)) * 1000L

        return object : BitmapOverlay() {
            override fun getBitmap(presentationTimeUs: Long): Bitmap = cardBmp

            override fun getOverlaySettings(presentationTimeUs: Long): OverlaySettings {
                // v0.17.1 修复：动效起止偏移按片段局部时间计算。
                val localUs = OverlayTimebase.clipLocalUs(presentationTimeUs, clipGlobalStartMs)
                if (localUs < startUs || localUs > endUs) {
                    return OverlaySettings.Builder()
                        .setAlphaScale(0f)
                        .setScale(0.01f, 0.01f)
                        .build()
                }
                val enterUs = 260_000L
                val exitUs = 240_000L
                val elapsed = localUs - startUs
                val remain = endUs - localUs

                val enterProgress = (elapsed.toFloat() / enterUs).coerceIn(0f, 1f)
                val eased = 1f - (1f - enterProgress).pow(3)
                val exitProgress = (remain.toFloat() / exitUs).coerceIn(0f, 1f)

                val alpha = minOf(eased, exitProgress).coerceIn(0f, 1f)
                val scale = 0.86f + 0.14f * eased

                return OverlaySettings.Builder()
                    .setBackgroundFrameAnchor(0f, 0.56f)
                    .setOverlayFrameAnchor(0f, 0f)
                    .setAlphaScale(alpha)
                    .setScale(scale, scale)
                    .build()
            }
        }
    }

    /**
     * 路人人脸自动脱敏叠层：按时间戳匹配路人框，在全画幅透明 Canvas 上绘制磨砂像素马赛克椭圆。
     *
     * Media3 `BitmapOverlay` 以「位图像素 = 帧像素」的原生尺寸居中绘制（`OverlayMatrixProvider` 按
     * 纹理尺寸 / 背景尺寸缩放），因此这里通过 [FrameFitBitmapOverlay] 在 [androidx.media3.common.util.Size]
     * 回调时按真实帧宽高比重建位图并放大到整帧，保证归一化坐标在任意画幅（横屏 / 竖屏）下准确落位。
     */
    fun createPrivacyBlurOverlay(
        passerbyRegions: List<FaceRegion>,
        clipGlobalStartMs: Long = 0L
    ): TextureOverlay? {
        val activePasserby = passerbyRegions.filter { it.isPasserby }
        if (activePasserby.isEmpty()) return null

        val frostedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(232, 226, 232, 240)
            style = Paint.Style.FILL
        }
        val cellDarkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(200, 148, 163, 184)
            style = Paint.Style.FILL
        }
        val cellLightPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(215, 241, 245, 249)
            style = Paint.Style.FILL
        }

        return object : FrameFitBitmapOverlay() {
            private var lastBucket = -99L

            override fun onBitmapRebuilt() {
                lastBucket = -99L
            }

            // v0.17.1 修复：路人框时间戳以原片时间为口径，先换算为片段局部时间（第 2 段起不再漏脱敏）。
            override fun hasVisibleContent(presentationTimeUs: Long): Boolean {
                val localUs = OverlayTimebase.clipLocalUs(presentationTimeUs, clipGlobalStartMs)
                return activePasserby.any { abs(it.timestampMs * 1000L - localUs) <= 450_000L }
            }

            override fun drawFrame(canvas: Canvas, w: Int, h: Int, presentationTimeUs: Long) {
                val localUs = OverlayTimebase.clipLocalUs(presentationTimeUs, clipGlobalStartMs)
                val bucket = localUs / 350_000L
                if (bucket == lastBucket) return
                lastBucket = bucket

                canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
                val matches = activePasserby.filter {
                    abs(it.timestampMs * 1000L - localUs) <= 450_000L
                }
                matches.forEach { face ->
                    val cx = face.centerXNorm * w
                    val cy = face.centerYNorm * h
                    val r = (face.radiusNorm * w * 1.45f).coerceIn(22f, 96f)
                    val oval = RectF(cx - r * 0.88f, cy - r * 1.12f, cx + r * 0.88f, cy + r * 1.12f)
                    canvas.drawOval(oval, frostedPaint)
                    // 像素马赛克网格块增强脱敏观感
                    val cell = (r * 0.36f).coerceAtLeast(8f)
                    var gy = oval.top + cell * 0.4f
                    var row = 0
                    while (gy < oval.bottom - cell * 0.4f) {
                        var gx = oval.left + cell * 0.4f
                        var col = 0
                        while (gx < oval.right - cell * 0.4f) {
                            val paint = if ((row + col) % 2 == 0) cellDarkPaint else cellLightPaint
                            canvas.drawRect(gx, gy, gx + cell * 0.72f, gy + cell * 0.72f, paint)
                            gx += cell
                            col++
                        }
                        gy += cell
                        row++
                    }
                }
            }
        }
    }

    /**
     * 手动脱敏框叠层：在当前原片时间点生效的矩形区域上绘制不透明像素马赛克 / 磨砂模糊遮盖。
     *
     * 区域时间以原片时间为口径；v0.17.1 修复：叠层 presentationTimeUs 为合成时间线全局时间，
     * 先减去片段全局起点 [clipGlobalStartMs]，再加 [trimStartMs] 换算回原片时间（修复第 2 段起限时脱敏框漏遮罩）。
     * 该叠层应放在画面变换 / 画幅裁切效果之前，使脱敏框随旋转、镜像、缩放、运镜与裁切一同作用于内容。
     * 同一时刻生效区域集合不变时不重绘位图，避免纹理重复上传。
     */
    fun createManualRedactionOverlay(
        regions: List<ManualRedactionRegion>,
        trimStartMs: Long,
        clipGlobalStartMs: Long = 0L
    ): TextureOverlay? {
        if (regions.isEmpty()) return null
        val mosaicDark = Paint().apply { color = Color.rgb(96, 107, 128); style = Paint.Style.FILL }
        val mosaicLight = Paint().apply { color = Color.rgb(203, 210, 222); style = Paint.Style.FILL }
        val frosted = Paint().apply { color = Color.argb(238, 226, 232, 240); style = Paint.Style.FILL }
        val frostedStreak = Paint().apply { color = Color.argb(70, 255, 255, 255); style = Paint.Style.FILL }
        val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(120, 71, 85, 105); style = Paint.Style.STROKE; strokeWidth = 2f
        }

        return object : FrameFitBitmapOverlay() {
            private var lastKey = ""

            fun active(presentationTimeUs: Long): List<ManualRedactionRegion> {
                val sourceMs = OverlayTimebase.sourceTimeMs(presentationTimeUs, clipGlobalStartMs, trimStartMs)
                return ManualRedactionCodec.activeAt(regions, sourceMs)
            }

            override fun onBitmapRebuilt() {
                lastKey = ""
            }

            override fun hasVisibleContent(presentationTimeUs: Long): Boolean =
                active(presentationTimeUs).isNotEmpty()

            override fun drawFrame(canvas: Canvas, w: Int, h: Int, presentationTimeUs: Long) {
                val current = active(presentationTimeUs)
                val key = current.joinToString("|") { it.id }
                if (key == lastKey) return
                lastKey = key
                canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
                current.forEach { region ->
                    val left = region.leftNorm * w
                    val top = region.topNorm * h
                    val right = region.rightNorm * w
                    val bottom = region.bottomNorm * h
                    if (right - left < 1f || bottom - top < 1f) return@forEach
                    val rect = RectF(left, top, right, bottom)
                    when (region.effect) {
                        RedactionEffect.BLUR -> {
                            canvas.drawRect(rect, frosted)
                            // 磨砂玻璃斜向高光条纹，增强「模糊」观感（仍为不透明遮盖）
                            val cell = ((w + h) / 90f).coerceAtLeast(6f)
                            var x = rect.left - (rect.height())
                            while (x < rect.right) {
                                canvas.save()
                                canvas.clipRect(rect)
                                canvas.rotate(28f, x, rect.top)
                                canvas.drawRect(RectF(x, rect.top - rect.height(), x + cell * 0.55f, rect.bottom + rect.height()), frostedStreak)
                                canvas.restore()
                                x += cell * 2.2f
                            }
                            canvas.drawRect(rect, border)
                        }
                        RedactionEffect.MOSAIC -> {
                            canvas.drawRect(rect, mosaicLight)
                            val cell = ((w + h) / 64f).coerceAtLeast(8f)
                            var gy = rect.top
                            var row = 0
                            while (gy < rect.bottom) {
                                var gx = rect.left
                                var col = 0
                                while (gx < rect.right) {
                                    val paint = if ((row + col) % 2 == 0) mosaicDark else mosaicLight
                                    canvas.drawRect(
                                        RectF(gx, gy, minOf(gx + cell, rect.right), minOf(gy + cell, rect.bottom)),
                                        paint
                                    )
                                    gx += cell
                                    col++
                                }
                                gy += cell
                                row++
                            }
                        }
                    }
                }
            }
        }
    }

    /**
     * 片段入场/转场叠层（黑场渐显 / 闪白 / 柔光叠化）：
     * 复用静态 8x8 色块位图，仅通过 OverlaySettings.alphaScale 驱动动画，避免纹理重上传卡顿。
     */
    fun createTransitionOverlay(
        transition: ClipTransition,
        sourceClipDurMs: Long,
        speed: Float,
        clipGlobalStartMs: Long = 0L
    ): TextureOverlay? {
        if (transition == ClipTransition.NONE) return null
        val solidColor = if (transition == ClipTransition.FLASH_WHITE) Color.WHITE else Color.BLACK
        val bmp = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888).apply {
            eraseColor(solidColor)
        }
        val safeDurUs = (sourceClipDurMs.coerceAtLeast(500L)) * 1_000L
        val safeSpeed = speed.coerceIn(0.5f, 2.0f)
        val fadeUs = (transition.durationMs * safeSpeed * 1_000f).toLong()
            .coerceIn(120_000L, safeDurUs / 2L)

        return object : BitmapOverlay() {
            override fun getBitmap(presentationTimeUs: Long): Bitmap = bmp

            override fun getOverlaySettings(presentationTimeUs: Long): OverlaySettings {
                // v0.17.1 修复：转场渐显/渐隐按片段局部时间推进（第 2 段起不再直接跳到结束态）。
                val t = OverlayTimebase.clipLocalUs(presentationTimeUs, clipGlobalStartMs)
                val alpha = when (transition) {
                    ClipTransition.NONE -> 0f
                    ClipTransition.FADE_BLACK -> when {
                        t < fadeUs -> (1f - t.toFloat() / fadeUs).coerceIn(0f, 1f)
                        t > safeDurUs - fadeUs / 2L -> {
                            val p = (t - (safeDurUs - fadeUs / 2L)).toFloat() / (fadeUs / 2f).coerceAtLeast(1f)
                            (p * 0.85f).coerceIn(0f, 0.85f)
                        }
                        else -> 0f
                    }
                    ClipTransition.FLASH_WHITE -> {
                        if (t < fadeUs) ((1f - t.toFloat() / fadeUs) * 0.95f).coerceIn(0f, 0.95f) else 0f
                    }
                    ClipTransition.CROSS_DISSOLVE -> when {
                        t < fadeUs -> ((1f - t.toFloat() / fadeUs) * 0.65f).coerceIn(0f, 0.65f)
                        t > safeDurUs - fadeUs -> {
                            val p = (t - (safeDurUs - fadeUs)).toFloat() / fadeUs.coerceAtLeast(1L)
                            (p * 0.55f).coerceIn(0f, 0.55f)
                        }
                        else -> 0f
                    }
                }
                return OverlaySettings.Builder()
                    .setBackgroundFrameAnchor(0f, 0f)
                    .setOverlayFrameAnchor(0f, 0f)
                    .setScale(4.0f, 4.0f)
                    .setAlphaScale(alpha)
                    .build()
            }
        }
    }

    /**
     * 右上角 AI 辅助声明角标（「CueLens · AI辅助剪辑」）：
     * 按真实帧尺寸等比绘制小圆角角标，避免 Media3 TextOverlay 默认超大字号遮挡片头标题卡与字幕；
     * 位置固定在右上角安全边距内，任意画幅（横屏 / 竖屏 / 方形）均按比例缩放。
     */
    fun createAiDisclosureBadgeOverlay(): TextureOverlay = object : FrameFitBitmapOverlay() {
        private val text = "CueLens · AI辅助剪辑"

        override fun hasVisibleContent(presentationTimeUs: Long): Boolean = true

        override fun drawFrame(canvas: Canvas, w: Int, h: Int, presentationTimeUs: Long) {
            canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
            val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                textSize = minOf(h * 0.034f, w * 0.032f).coerceAtLeast(12f)
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            }
            val fm = textPaint.fontMetrics
            val textHeight = (fm.descent - fm.ascent).coerceAtLeast(1f)
            val padH = textPaint.textSize * 0.72f
            val padV = textPaint.textSize * 0.36f
            val boxWidth = textPaint.measureText(text) + padH * 2f
            val boxHeight = textHeight + padV * 2f
            val margin = h * 0.035f
            val right = w - margin
            val left = right - boxWidth
            val top = margin
            val bottom = top + boxHeight
            val radius = boxHeight / 2f
            val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(185, 17, 19, 24)
            }
            canvas.drawRoundRect(RectF(left, top, right, bottom), radius, radius, bgPaint)
            canvas.drawText(text, left + padH, top + padV - fm.ascent, textPaint)
        }
    }

    /**
     * 按真实帧尺寸自适应的全画幅 BitmapOverlay 基类。
     *
     * Media3 以「纹理原生像素尺寸」居中绘制叠层（`OverlayMatrixProvider` 的缩放因子 = 纹理尺寸 / 背景尺寸），
     * 固定 480×270 的位图只会覆盖帧中央一小块。这里在 [configure] 收到真实帧尺寸后按帧宽高比重建位图
     * （高度固定 540px，宽度随比例），并在 OverlaySettings 中按 `帧尺寸 / 位图尺寸` 放大到整帧，
     * 使归一化坐标在横屏 / 竖屏 / 方形等任意画幅下都精确落位。
     */
    private abstract class FrameFitBitmapOverlay : BitmapOverlay() {
        private var frameWidth = 0
        private var frameHeight = 0
        private var bitmapWidth = 960
        private var bitmapHeight = 540
        private var bitmap: Bitmap = Bitmap.createBitmap(bitmapWidth, bitmapHeight, Bitmap.Config.ARGB_8888)
        private var canvas: Canvas = Canvas(bitmap)
        private var lastDrawnUs = Long.MIN_VALUE
        private var contentDirty = true

        override fun configure(outputSize: Size) {
            super.configure(outputSize)
            frameWidth = outputSize.width
            frameHeight = outputSize.height
            val targetHeight = 540
            val aspect = if (frameHeight > 0 && frameWidth > 0) {
                frameWidth.toFloat() / frameHeight.toFloat()
            } else {
                16f / 9f
            }
            val targetWidth = (((targetHeight * aspect) / 2f).toInt().coerceAtLeast(2)) * 2
            if (abs(aspect - bitmapWidth.toFloat() / bitmapHeight.toFloat()) > 0.01f || targetWidth != bitmapWidth) {
                bitmapWidth = targetWidth
                bitmapHeight = targetHeight
                bitmap = Bitmap.createBitmap(bitmapWidth, bitmapHeight, Bitmap.Config.ARGB_8888)
                canvas = Canvas(bitmap)
                onBitmapRebuilt()
            }
            contentDirty = true
        }

        override fun getBitmap(presentationTimeUs: Long): Bitmap {
            if (contentDirty || presentationTimeUs != lastDrawnUs) {
                drawFrame(canvas, bitmap.width, bitmap.height, presentationTimeUs)
                lastDrawnUs = presentationTimeUs
                contentDirty = false
            }
            return bitmap
        }

        override fun getOverlaySettings(presentationTimeUs: Long): OverlaySettings {
            val builder = OverlaySettings.Builder()
                .setBackgroundFrameAnchor(0f, 0f)
                .setOverlayFrameAnchor(0f, 0f)
            if (frameWidth > 0 && frameHeight > 0 && bitmap.width > 0 && bitmap.height > 0) {
                builder.setScale(
                    frameWidth.toFloat() / bitmap.width.toFloat(),
                    frameHeight.toFloat() / bitmap.height.toFloat()
                )
            }
            builder.setAlphaScale(if (hasVisibleContent(presentationTimeUs)) 1f else 0f)
            return builder.build()
        }

        /** 位图因帧宽高比变化而重建后调用：子类可在此重置绘制缓存。 */
        protected open fun onBitmapRebuilt() {}

        /** 当前时刻是否存在需要显示的内容（控制 alphaScale）。 */
        protected abstract fun hasVisibleContent(presentationTimeUs: Long): Boolean

        /** 把当前时刻的内容绘制到透明位图上（坐标 = 归一化 × [w]/[h]）。 */
        protected abstract fun drawFrame(canvas: Canvas, w: Int, h: Int, presentationTimeUs: Long)
    }

    private const val SUBTITLE_BITMAP_WIDTH = 760

    // Single-language captions (including English alone) use the larger bold primary paint.
    private fun subtitlePaint(primary: Boolean) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = if (primary) 30f else 21f
        textAlign = Paint.Align.CENTER
        if (primary) typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }

    internal fun subtitleWidthCheck(): (ReadingLine) -> Boolean {
        val primary = subtitlePaint(true)
        val secondary = subtitlePaint(false)
        return { line ->
            val english = if (line.zh.isEmpty()) primary else secondary
            primary.measureText(BurnText.displayed(line.zh, BurnText.ZH_LIMIT)) > SUBTITLE_BITMAP_WIDTH ||
                english.measureText(BurnText.displayed(line.en, BurnText.EN_LIMIT)) > SUBTITLE_BITMAP_WIDTH
        }
    }

    internal fun drawSubtitleBitmap(
        zh: String,
        en: String,
        subtitleStyle: SubtitleStylePreset = SubtitleStylePreset.CLASSIC_DARK
    ): Bitmap {
        val width = SUBTITLE_BITMAP_WIDTH
        val hasBoth = zh.isNotEmpty() && en.isNotEmpty()
        val height = if (hasBoth) 114 else 68
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)

        val (bgArgb, zhArgb, enArgb) = when (subtitleStyle) {
            SubtitleStylePreset.CLASSIC_DARK -> Triple(
                Color.argb(195, 17, 19, 24),
                Color.WHITE,
                Color.argb(230, 214, 220, 232)
            )
            SubtitleStylePreset.CINEMA_YELLOW -> Triple(
                Color.argb(165, 12, 14, 18),
                Color.rgb(251, 191, 36),
                Color.argb(235, 248, 250, 252)
            )
            SubtitleStylePreset.MINIMAL_WHITE -> Triple(
                Color.argb(215, 255, 255, 255),
                Color.rgb(17, 24, 39),
                Color.rgb(75, 85, 99)
            )
            SubtitleStylePreset.VARIETY_STROKE -> Triple(
                Color.argb(180, 37, 99, 235),
                Color.WHITE,
                Color.rgb(224, 242, 254)
            )
        }
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = bgArgb
            style = Paint.Style.FILL
        }
        val zhPaint = subtitlePaint(primary = true).apply { color = zhArgb }
        val enPaint = subtitlePaint(primary = false).apply { color = enArgb }

        val zhShow = BurnText.displayed(zh, BurnText.ZH_LIMIT)
        val enShow = BurnText.displayed(en, BurnText.EN_LIMIT)

        val textWidth = maxOf(
            if (zhShow.isNotEmpty()) zhPaint.measureText(zhShow) else 0f,
            if (enShow.isNotEmpty()) enPaint.measureText(enShow) else 0f
        ).coerceIn(180f, width - 48f)

        val boxLeft = (width - textWidth) / 2f - 24f
        val boxRight = (width + textWidth) / 2f + 24f
        canvas.drawRoundRect(RectF(boxLeft, 6f, boxRight, height - 6f), 18f, 18f, bgPaint)

        if (hasBoth) {
            canvas.drawText(zhShow, width / 2f, 46f, zhPaint)
            canvas.drawText(enShow, width / 2f, 84f, enPaint)
        } else {
            val single = zhShow.ifEmpty { enShow }
            canvas.drawText(single, width / 2f, 44f, zhPaint)
        }
        return bmp
    }

    private fun drawMotionCardBitmap(motion: MotionOverlayEntity): Bitmap {
        val width = 560
        val height = 128
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)

        val accentColor = runCatching { Color.parseColor(motion.accentHex) }
            .getOrDefault(Color.rgb(37, 99, 235))

        val cardPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(242, 255, 255, 255)
            style = Paint.Style.FILL
        }
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(230, 232, 236)
            style = Paint.Style.STROKE
            strokeWidth = 3f
        }
        val pillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = accentColor
            style = Paint.Style.FILL
        }
        val badgeTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 18f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(17, 19, 24)
            textSize = 31f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(107, 114, 128)
            textSize = 21f
        }

        val rect = RectF(6f, 6f, width - 6f, height - 6f)
        canvas.drawRoundRect(rect, 28f, 28f, cardPaint)
        canvas.drawRoundRect(rect, 28f, 28f, borderPaint)

        // 左侧强调竖条
        canvas.drawRoundRect(RectF(20f, 24f, 28f, height - 24f), 4f, 4f, pillPaint)

        val badgeLabel = MotionType.fromNameSafe(motion.motionType).displayName
        val badgeW = badgeTextPaint.measureText(badgeLabel) + 26f
        canvas.drawRoundRect(RectF(44f, 20f, 44f + badgeW, 50f), 15f, 15f, pillPaint)
        canvas.drawText(badgeLabel, 57f, 41f, badgeTextPaint)

        val titleShow = if (motion.title.length > 14) motion.title.take(14) + "…" else motion.title
        canvas.drawText(titleShow, 44f, 86f, titlePaint)

        if (motion.subtitle.isNotBlank()) {
            val subShow = if (motion.subtitle.length > 22) motion.subtitle.take(22) + "…" else motion.subtitle
            canvas.drawText(subShow, 44f, 112f, subPaint)
        }

        return bmp
    }

    /**
     * 极简片头 / 片尾包装卡片叠加层（独立不可变 Bitmap + 平滑淡入淡出）。
     */
    fun createBrandingCardOverlay(
        title: String,
        metaLine: String,
        startOffsetMs: Long,
        durationMs: Long,
        clipGlobalStartMs: Long = 0L
    ): TextureOverlay? {
        val cleanTitle = title.trim()
        if (cleanTitle.isEmpty() || durationMs < 400L) return null
        val bmp = drawBrandingCardBitmap(cleanTitle, metaLine.trim())
        val startUs = startOffsetMs.coerceAtLeast(0L) * 1000L
        val endUs = (startOffsetMs + durationMs).coerceAtLeast(startOffsetMs + 400L) * 1000L
        val fadeUs = 280_000L

        return object : BitmapOverlay() {
            override fun getBitmap(presentationTimeUs: Long): Bitmap = bmp

            override fun getOverlaySettings(presentationTimeUs: Long): OverlaySettings {
                // v0.17.1 修复：片尾摘要卡按片段局部时间生效（多片段工程的片尾卡不再消失）。
                val localUs = OverlayTimebase.clipLocalUs(presentationTimeUs, clipGlobalStartMs)
                if (localUs < startUs || localUs > endUs) {
                    return OverlaySettings.Builder().setAlphaScale(0f).build()
                }
                val enter = ((localUs - startUs).toFloat() / fadeUs).coerceIn(0f, 1f)
                val exit = ((endUs - localUs).toFloat() / fadeUs).coerceIn(0f, 1f)
                return OverlaySettings.Builder()
                    .setBackgroundFrameAnchor(0f, 0f)
                    .setOverlayFrameAnchor(0f, 0f)
                    .setAlphaScale(minOf(enter, exit))
                    .build()
            }
        }
    }

    /**
     * 底部 2px 细线播放进度条叠加层（预渲染 16 档独立 Bitmap，避免纹理复用脏写）。
     */
    fun createProgressBarOverlay(
        clipGlobalStartMs: Long,
        clipDurationMs: Long,
        totalTimelineMs: Long
    ): TextureOverlay? {
        if (totalTimelineMs <= 0L || clipDurationMs <= 0L) return null
        val steps = 16
        val w = 720
        val h = 10
        val bitmaps = (0..steps).map { s ->
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            val trackPaint = Paint().apply { color = Color.argb(90, 255, 255, 255) }
            val fillPaint = Paint().apply { color = Color.argb(235, 96, 165, 250) }
            canvas.drawRect(0f, 3f, w.toFloat(), 7f, trackPaint)
            val frac = s.toFloat() / steps.toFloat()
            if (frac > 0f) {
                canvas.drawRect(0f, 2f, w * frac, 8f, fillPaint)
            }
            bmp
        }
        return object : BitmapOverlay() {
            private fun stepFor(presentationTimeUs: Long): Int {
                val globalMs = clipGlobalStartMs + presentationTimeUs / 1_000L
                val frac = (globalMs.toFloat() / totalTimelineMs.toFloat()).coerceIn(0f, 1f)
                return (frac * steps).toInt().coerceIn(0, steps)
            }

            override fun getBitmap(presentationTimeUs: Long): Bitmap = bitmaps[stepFor(presentationTimeUs)]

            override fun getOverlaySettings(presentationTimeUs: Long): OverlaySettings =
                OverlaySettings.Builder()
                    .setBackgroundFrameAnchor(0f, -0.96f)
                    .setOverlayFrameAnchor(0f, 0f)
                    .setAlphaScale(0.95f)
                    .build()
        }
    }

    private fun drawBrandingCardBitmap(title: String, meta: String): Bitmap {
        val w = 720
        val h = 210
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(215, 15, 23, 42) }
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2f
            color = Color.argb(120, 255, 255, 255)
        }
        val accentPaint = Paint().apply { color = Color.rgb(96, 165, 250) }
        canvas.drawRoundRect(RectF(10f, 10f, w - 10f, h - 10f), 26f, 26f, bgPaint)
        canvas.drawRoundRect(RectF(10f, 10f, w - 10f, h - 10f), 26f, 26f, borderPaint)
        canvas.drawRect(w / 2f - 28f, 44f, w / 2f + 28f, 49f, accentPaint)

        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 44f
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val titleShow = if (title.length > 16) title.take(16) + "…" else title
        canvas.drawText(titleShow, w / 2f, 114f, titlePaint)

        if (meta.isNotBlank()) {
            val metaPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(215, 203, 213, 225)
                textSize = 23f
                textAlign = Paint.Align.CENTER
            }
            val metaShow = if (meta.length > 28) meta.take(28) + "…" else meta
            canvas.drawText(metaShow, w / 2f, 158f, metaPaint)
        }
        return bmp
    }
}
