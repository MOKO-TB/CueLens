package com.cuelens.app.cloud

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.RectF
import android.graphics.Typeface
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BitmapOverlay
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.OverlaySettings
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import com.cuelens.app.travelogue.TravelogueEngineInfo
import com.cuelens.app.travelogue.TraveloguePlan
import com.cuelens.app.travelogue.TraveloguePlanner
import com.google.common.collect.ImmutableList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import kotlin.math.max
import kotlin.math.min

/**
 * 实景 × 手账定格 / 动态路线过场 · 端侧原生 Canvas + Media3 MP4 渲染器。
 *
 * 注意：
 * - 底图风格化直接复用 [PhotoMotionClipRenderer.applyCreativeStyle]；
 * - 动态过场 `BitmapOverlay` 严格遵守 Media3 纹理缓存防坑红线：为 8 个动画关键帧预先渲染独立 [Bitmap]，
 *   **不复用并原地重绘同一张位图**；
 * - 全程离线本地渲染，无网络、无生成式模型。
 */
object RouteInterstitialRenderer {

    /**
     * 每站预先执行 1 次底图风格化（复用 [PhotoMotionClipRenderer.applyCreativeStyle]），
     * 供 8 张动态关键帧共享，避免重复像素滤镜计算。
     */
    fun prepareStyledBackdrop(
        backdrop: Bitmap?,
        theme: com.cuelens.app.travelogue.TravelogueTheme,
        caption: String,
        width: Int,
        height: Int
    ): Bitmap? {
        if (backdrop == null || backdrop.isRecycled) return null
        val w = width.coerceIn(320, 1920)
        val h = height.coerceIn(320, 1920)
        val styled = PhotoMotionClipRenderer.applyCreativeStyle(
            source = backdrop,
            style = theme.frameStyle,
            caption = caption
        )
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val srcRatio = styled.width.toFloat() / styled.height.coerceAtLeast(1)
        val dstRatio = w.toFloat() / h.toFloat()
        val drawRect = if (srcRatio > dstRatio) {
            val sw = h * srcRatio
            val left = (w - sw) / 2f
            RectF(left, 0f, left + sw, h.toFloat())
        } else {
            val sh = w / srcRatio
            val top = (h - sh) / 2f
            RectF(0f, top, w.toFloat(), top + sh)
        }
        canvas.drawBitmap(styled, null, drawRect, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
        if (!styled.isRecycled) styled.recycle()
        return out
    }

    /** 按可用像素宽度截断文本并补省略号，防止竖屏卡片文字右溢出。 */
    private fun fitTextWithEllipsis(text: String, paint: Paint, maxWidth: Float): String {
        if (text.isEmpty() || maxWidth <= 0f) return ""
        if (paint.measureText(text) <= maxWidth) return text
        val ellipsis = "…"
        val targetWidth = (maxWidth - paint.measureText(ellipsis)).coerceAtLeast(0f)
        val count = paint.breakText(text, true, targetWidth, null)
        return if (count <= 0) ellipsis else text.substring(0, count).trimEnd() + ellipsis
    }

    fun renderStopFrameBitmap(
        backdrop: Bitmap?,
        plan: TraveloguePlan,
        stopIndex: Int,
        progress: Float,
        width: Int = 1280,
        height: Int = 720,
        preStyledBackdrop: Bitmap? = null
    ): Bitmap {
        val w = width.coerceIn(320, 1920)
        val h = height.coerceIn(320, 1920)
        val stop = plan.stops.getOrNull(stopIndex) ?: plan.stops.firstOrNull()
        val theme = plan.theme
        val anim = TraveloguePlanner.computeAnimFrame(progress)

        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)

        // 1) 优先使用每站预风格化底图，避免 8 帧重复计算像素滤镜
        if (preStyledBackdrop != null && !preStyledBackdrop.isRecycled) {
            canvas.drawBitmap(
                preStyledBackdrop,
                null,
                RectF(0f, 0f, w.toFloat(), h.toFloat()),
                Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
            )
        } else {
            val singleStyled = prepareStyledBackdrop(backdrop, theme, stop?.displayTitle.orEmpty(), w, h)
            if (singleStyled != null) {
                canvas.drawBitmap(singleStyled, 0f, 0f, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
                if (!singleStyled.isRecycled) singleStyled.recycle()
            } else {
                canvas.drawColor(theme.paperColorHex.toInt())
            }
        }

        // 2) 轻微暗角与纸质遮罩，提升手账信息可读性
        val veilPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(92, 18, 22, 28)
        }
        canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), veilPaint)

        val paperColor = theme.paperColorHex.toInt()
        val inkColor = theme.inkColorHex.toInt()
        val accentColor = theme.accentHex.toInt()
        val unit = min(w, h).toFloat()

        // 3) 右上角诚实标注（及演示数据标识）
        val tagPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(200, 20, 24, 32)
        }
        val tagText = if (plan.isDemoData) "端侧手账过场 · 演示数据" else "端侧手账过场 · 非生成式"
        val tagTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = (unit * 0.028f).coerceIn(16f, 26f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val tagW = tagTextPaint.measureText(tagText) + unit * 0.045f
        val tagH = unit * 0.056f
        val tagRect = RectF(w - tagW - unit * 0.04f, unit * 0.04f, w - unit * 0.04f, unit * 0.04f + tagH)
        canvas.drawRoundRect(tagRect, tagH / 2f, tagH / 2f, tagPaint)
        canvas.drawText(
            tagText,
            tagRect.left + (tagW - tagTextPaint.measureText(tagText)) / 2f,
            tagRect.centerY() + tagTextPaint.textSize * 0.36f,
            tagTextPaint
        )

        if (stop == null) return out

        // 4) 底部手账路线卡片底带
        val cardMarginX = w * 0.07f
        val cardH = max(h * 0.34f, unit * 0.36f)
        val slideOffset = anim.badgeSlideY * unit
        val cardBottom = h - h * 0.08f + slideOffset
        val cardTop = cardBottom - cardH
        val cardRect = RectF(cardMarginX, cardTop, w - cardMarginX, cardBottom)

        val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(72, 0, 0, 0)
        }
        canvas.drawRoundRect(
            RectF(cardRect.left + 4f, cardRect.top + 8f, cardRect.right + 4f, cardRect.bottom + 8f),
            unit * 0.036f,
            unit * 0.036f,
            shadowPaint
        )
        val cardBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(242, Color.red(paperColor), Color.green(paperColor), Color.blue(paperColor))
        }
        canvas.drawRoundRect(cardRect, unit * 0.036f, unit * 0.036f, cardBgPaint)
        val cardBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = (unit * 0.005f).coerceIn(2f, 5f)
            color = Color.argb(180, Color.red(inkColor), Color.green(inkColor), Color.blue(inkColor))
        }
        canvas.drawRoundRect(cardRect, unit * 0.036f, unit * 0.036f, cardBorderPaint)

        // 5) 动态虚线贝塞尔路线（上一站 → 当前站）
        if (plan.showRouteLine) {
            val routeY = cardTop + cardH * 0.25f
            val startX = cardRect.left + cardRect.width() * 0.12f
            val endX = cardRect.right - cardRect.width() * 0.12f
            val totalStops = plan.stops.size.coerceAtLeast(1)
            val prevX = if (stop.index <= 0) startX else startX + (endX - startX) * ((stop.index - 1).toFloat() / max(1, totalStops - 1))
            val curX = if (totalStops <= 1) (startX + endX) / 2f else startX + (endX - startX) * (stop.index.toFloat() / (totalStops - 1))

            // 底层浅灰虚线轨迹
            val bgTrackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = (unit * 0.006f).coerceIn(3f, 6f)
                color = Color.argb(70, Color.red(inkColor), Color.green(inkColor), Color.blue(inkColor))
                pathEffect = DashPathEffect(floatArrayOf(12f, 10f), 0f)
                strokeCap = Paint.Cap.ROUND
            }
            canvas.drawLine(startX, routeY, endX, routeY, bgTrackPaint)

            // 已走过的实色节点
            val nodeR = (unit * 0.016f).coerceIn(8f, 18f)
            for (i in 0 until totalStops) {
                val nx = if (totalStops <= 1) (startX + endX) / 2f else startX + (endX - startX) * (i.toFloat() / (totalStops - 1))
                val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = if (i < stop.index) accentColor else Color.argb(90, Color.red(inkColor), Color.green(inkColor), Color.blue(inkColor))
                }
                canvas.drawCircle(nx, routeY, if (i < stop.index) nodeR * 0.78f else nodeR * 0.56f, fill)
            }

            // 本段动态延展虚线
            if (stop.index > 0 && anim.trailFraction > 0.01f) {
                val arcPath = Path().apply {
                    moveTo(prevX, routeY)
                    quadTo((prevX + curX) / 2f, routeY - cardH * 0.16f, curX, routeY)
                }
                val pm = PathMeasure(arcPath, false)
                val seg = Path()
                pm.getSegment(0f, pm.length * anim.trailFraction, seg, true)
                val trailPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = (unit * 0.009f).coerceIn(4f, 9f)
                    color = accentColor
                    pathEffect = DashPathEffect(floatArrayOf(16f, 10f), 0f)
                    strokeCap = Paint.Cap.ROUND
                }
                canvas.drawPath(seg, trailPaint)
            }

            // 当前站图钉弹入
            val pinScale = if (stop.index == 0) anim.pinScale.coerceAtLeast(0.85f) else anim.pinScale
            if (pinScale > 0.05f) {
                val pinR = nodeR * 1.15f * pinScale
                val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.argb(65, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor))
                }
                canvas.drawCircle(curX, routeY, pinR * 1.75f, haloPaint)
                val pinPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accentColor }
                canvas.drawCircle(curX, routeY, pinR, pinPaint)
                val corePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
                canvas.drawCircle(curX, routeY, pinR * 0.44f, corePaint)
            }
        }

        // 6) 站号徽章 + 地点 / 章节标题
        val textLeft = cardRect.left + cardRect.width() * 0.06f
        val titleY = cardTop + cardH * 0.62f
        val badgeText = "第 ${stop.index + 1}/${plan.stops.size} 站"
        val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accentColor }
        val badgeTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = (unit * 0.032f).coerceIn(18f, 30f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val bw = badgeTextPaint.measureText(badgeText) + unit * 0.042f
        val bh = unit * 0.062f
        val badgeRect = RectF(textLeft, titleY - bh * 0.78f, textLeft + bw, titleY + bh * 0.22f)
        canvas.drawRoundRect(badgeRect, unit * 0.016f, unit * 0.016f, badgePaint)
        canvas.drawText(
            badgeText,
            badgeRect.left + (bw - badgeTextPaint.measureText(badgeText)) / 2f,
            badgeRect.centerY() + badgeTextPaint.textSize * 0.35f,
            badgeTextPaint
        )

        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = inkColor
            textSize = (unit * 0.062f).coerceIn(28f, 56f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val titleTextX = badgeRect.right + unit * 0.025f
        val titleMaxW = (cardRect.right - cardRect.width() * 0.05f - titleTextX).coerceAtLeast(unit * 0.1f)
        val titleText = fitTextWithEllipsis(stop.displayTitle.take(18), titlePaint, titleMaxW)
        canvas.drawText(titleText, titleTextX, titleY + titlePaint.textSize * 0.06f, titlePaint)

        // 7) 真实口述金句邮戳（可选；无口述不绘制）
        val contentMaxW = (cardRect.right - cardRect.width() * 0.05f - textLeft).coerceAtLeast(unit * 0.2f)
        val quote = stop.quoteSnippet.trim()
        if (plan.includeQuoteStamp && quote.isNotEmpty() && anim.stampAlpha > 0.05f) {
            val alpha = (anim.stampAlpha * 255f).toInt().coerceIn(0, 255)
            val qPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(alpha, Color.red(inkColor), Color.green(inkColor), Color.blue(inkColor))
                textSize = (unit * 0.038f).coerceIn(20f, 36f)
                typeface = Typeface.create(Typeface.SERIF, Typeface.ITALIC)
            }
            val quoteText = fitTextWithEllipsis("“$quote”", qPaint, contentMaxW)
            canvas.drawText(quoteText, textLeft, cardBottom - cardH * 0.14f, qPaint)
        } else {
            val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(175, Color.red(inkColor), Color.green(inkColor), Color.blue(inkColor))
                textSize = (unit * 0.030f).coerceIn(17f, 28f)
            }
            val subText = fitTextWithEllipsis(
                buildString {
                    append(theme.displayName)
                    if (stop.verifiedFactUsed) append(" · 已核对地点")
                },
                subPaint,
                contentMaxW
            )
            canvas.drawText(subText, textLeft, cardBottom - cardH * 0.14f, subPaint)
        }

        return out
    }

    /** 保存手账路线过场的终帧缩略图到应用私有目录，失败返回空串。 */
    suspend fun savePreviewThumbnail(
        context: Context,
        backdrop: Bitmap?,
        plan: TraveloguePlan,
        stopIndex: Int
    ): String = withContext(Dispatchers.IO) {
        runCatching {
            val appContext = context.applicationContext
            val isPortrait = backdrop != null && backdrop.height > backdrop.width
            val thumbW = if (isPortrait) 360 else 640
            val thumbH = if (isPortrait) 640 else 360
            val bmp = renderStopFrameBitmap(
                backdrop = backdrop,
                plan = plan,
                stopIndex = stopIndex,
                progress = 1.0f,
                width = thumbW,
                height = thumbH
            )
            val dir = File(appContext.filesDir, "thumbs").apply { if (!exists()) mkdirs() }
            val out = File(dir, "route_thumb_${System.currentTimeMillis()}_$stopIndex.jpg")
            FileOutputStream(out).use { fos -> bmp.compress(Bitmap.CompressFormat.JPEG, 86, fos) }
            if (!bmp.isRecycled) bmp.recycle()
            out.absolutePath
        }.getOrDefault("")
    }

    /**
     * 使用 Media3 Transformer 渲染单站 2.5s 动态手账路线过场 MP4。
     * 每站仅风格化 1 次底图，并预渲染 8 张独立 Bitmap，严禁原地复用修改同一张位图。
     */
    @OptIn(UnstableApi::class)
    suspend fun renderInterstitialMp4Suspend(
        context: Context,
        backdrop: Bitmap?,
        plan: TraveloguePlan,
        stopIndex: Int
    ): Result<File> {
        val appContext = context.applicationContext
        val isPortrait = backdrop != null && backdrop.height > backdrop.width
        val targetW = if (isPortrait) 720 else 1280
        val targetH = if (isPortrait) 1280 else 720
        val durMs = plan.interstitialDurationMs.coerceIn(
            TravelogueEngineInfo.MIN_DURATION_MS,
            TravelogueEngineInfo.MAX_DURATION_MS
        )

        val baseCanvasBmp = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888).apply {
            eraseColor(plan.theme.paperColorHex.toInt())
        }
        val jpgDir = File(appContext.cacheDir, "travelogue_src").apply { if (!exists()) mkdirs() }
        val baseJpg = File(jpgDir, "base_${System.currentTimeMillis()}_$stopIndex.jpg")
        withContext(Dispatchers.IO) {
            FileOutputStream(baseJpg).use { fos ->
                baseCanvasBmp.compress(Bitmap.CompressFormat.JPEG, 85, fos)
            }
        }
        baseCanvasBmp.recycle()

        // 仅执行 1 次底图风格化，随后预渲染 8 张独立关键帧位图
        val stop = plan.stops.getOrNull(stopIndex) ?: plan.stops.firstOrNull()
        val keyFrames = withContext(Dispatchers.Default) {
            val preStyled = prepareStyledBackdrop(
                backdrop = backdrop,
                theme = plan.theme,
                caption = stop?.displayTitle.orEmpty(),
                width = targetW,
                height = targetH
            )
            try {
                TraveloguePlanner.KEYFRAME_PROGRESSES.map { p ->
                    p to renderStopFrameBitmap(
                        backdrop = null,
                        plan = plan,
                        stopIndex = stopIndex,
                        progress = p,
                        width = targetW,
                        height = targetH,
                        preStyledBackdrop = preStyled
                    )
                }
            } finally {
                preStyled?.let { if (!it.isRecycled) it.recycle() }
            }
        }

        val outDir = File(appContext.filesDir, "clips").apply { if (!exists()) mkdirs() }
        val outMp4 = File(outDir, "route_interstitial_${System.currentTimeMillis()}_$stopIndex.mp4")
        if (outMp4.exists()) outMp4.delete()

        val deferred = CompletableDeferred<Result<File>>()

        fun cleanup() {
            runCatching { baseJpg.delete() }
            keyFrames.forEach { (_, bmp) -> runCatching { if (!bmp.isRecycled) bmp.recycle() } }
        }

        withContext(Dispatchers.Main) {
            try {
                val overlay = object : BitmapOverlay() {
                    override fun getBitmap(presentationTimeUs: Long): Bitmap {
                        val progress = (presentationTimeUs.toFloat() / (durMs * 1000f)).coerceIn(0f, 1f)
                        return keyFrames.lastOrNull { progress >= it.first }?.second ?: keyFrames.first().second
                    }

                    override fun getOverlaySettings(presentationTimeUs: Long): OverlaySettings {
                        return OverlaySettings.Builder()
                            .setBackgroundFrameAnchor(0f, 0f)
                            .setOverlayFrameAnchor(0f, 0f)
                            .build()
                    }
                }
                val mediaItem = MediaItem.Builder()
                    .setUri(Uri.fromFile(baseJpg))
                    .setMimeType("image/jpeg")
                    .setImageDurationMs(durMs)
                    .build()

                val edited = EditedMediaItem.Builder(mediaItem)
                    .setFrameRate(24)
                    .setDurationUs(durMs * 1000L)
                    .setEffects(Effects(emptyList(), listOf(OverlayEffect(ImmutableList.of(overlay)))))
                    .build()

                val transformer = Transformer.Builder(appContext)
                    .addListener(object : Transformer.Listener {
                        override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                            cleanup()
                            if (!deferred.isCompleted) deferred.complete(Result.success(outMp4))
                        }

                        override fun onError(
                            composition: Composition,
                            exportResult: ExportResult,
                            exportException: ExportException
                        ) {
                            cleanup()
                            runCatching { outMp4.delete() }
                            if (!deferred.isCompleted) deferred.complete(Result.failure(exportException))
                        }
                    })
                    .build()
                transformer.start(edited, outMp4.absolutePath)
            } catch (e: Exception) {
                cleanup()
                runCatching { outMp4.delete() }
                if (!deferred.isCompleted) deferred.complete(Result.failure(e))
            }
        }
        return deferred.await()
    }
}
