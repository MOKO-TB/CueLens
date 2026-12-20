package com.cuelens.app.cloud

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.MatrixTransformation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import com.cuelens.app.model.CreativeFrameStyle
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 照片 + 视频混合创作与 AI 创意定格渲染器：
 * - 支持将相册静态照片或视频高光帧渲染为带有 Ken Burns 平滑推拉运镜的 3.5 秒高清 MP4 片段；
 * - 内置纯端侧「漫画手绘」「水彩游记」「拍立得定格」三种创意风格化算法（零网络依赖）。
 */
object PhotoMotionClipRenderer {

    fun extractFrameAtMs(filePath: String, timeMs: Long): Bitmap? {
        val f = File(filePath)
        if (!f.exists() || f.length() == 0L) return null
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(f.absolutePath)
            retriever.getFrameAtTime(timeMs.coerceAtLeast(0L) * 1000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
        } catch (_: Exception) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    fun decodeSampledBitmapFromUri(context: Context, uri: Uri, maxDim: Int = 1280): Bitmap? {
        return runCatching {
            val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, boundsOpts) }
            val w = boundsOpts.outWidth
            val h = boundsOpts.outHeight
            if (w <= 0 || h <= 0) return null
            var inSample = 1
            while (maxOf(w / inSample, h / inSample) > maxDim * 2) {
                inSample *= 2
            }
            val decodeOpts = BitmapFactory.Options().apply { inSampleSize = inSample }
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, decodeOpts) }
        }.getOrNull()
    }

    fun applyCreativeStyle(
        source: Bitmap,
        style: CreativeFrameStyle,
        caption: String = ""
    ): Bitmap {
        val isPortrait = source.height > source.width
        val targetW = if (isPortrait) 720 else 1280
        val targetH = if (isPortrait) 1280 else 720
        val base = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(base)
        canvas.drawColor(Color.rgb(18, 20, 26))

        val srcRatio = source.width.toFloat() / source.height.coerceAtLeast(1)
        val dstRatio = targetW.toFloat() / targetH.toFloat()
        val drawRect = if (srcRatio > dstRatio) {
            val scaledW = targetH * srcRatio
            val left = (targetW - scaledW) / 2f
            RectF(left, 0f, left + scaledW, targetH.toFloat())
        } else {
            val scaledH = targetW / srcRatio
            val top = (targetH - scaledH) / 2f
            RectF(0f, top, targetW.toFloat(), top + scaledH)
        }
        canvas.drawBitmap(source, null, drawRect, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))

        return when (style) {
            CreativeFrameStyle.ORIGINAL -> base
            CreativeFrameStyle.COMIC_INK -> stylizeComicInk(base)
            CreativeFrameStyle.WATERCOLOR -> stylizeWatercolor(base)
            CreativeFrameStyle.POLAROID_FILM -> stylizePolaroid(base, caption)
        }
    }

    private fun stylizeComicInk(bmp: Bitmap): Bitmap {
        val w = bmp.width
        val h = bmp.height
        val procW = 480
        val procH = ((h * procW) / w.coerceAtLeast(1)).coerceAtLeast(120)
        val small = Bitmap.createScaledBitmap(bmp, procW, procH, true)
        val pixels = IntArray(procW * procH)
        small.getPixels(pixels, 0, procW, 0, 0, procW, procH)

        val luma = IntArray(procW * procH)
        for (i in pixels.indices) {
            val c = pixels[i]
            val r = (c shr 16) and 0xFF
            val g = (c shr 8) and 0xFF
            val b = c and 0xFF
            luma[i] = (r * 30 + g * 59 + b * 11) / 100
        }

        val out = IntArray(procW * procH)
        for (y in 0 until procH) {
            for (x in 0 until procW) {
                val idx = y * procW + x
                val c = pixels[idx]
                // 5 阶色调量化 + 饱和提亮
                val r = ((((c shr 16) and 0xFF) / 51) * 51 + 24).coerceIn(0, 255)
                val g = ((((c shr 8) and 0xFF) / 51) * 51 + 24).coerceIn(0, 255)
                val b = (((c and 0xFF) / 51) * 51 + 24).coerceIn(0, 255)

                val edge = if (x in 1 until procW - 1 && y in 1 until procH - 1) {
                    val gx = abs(luma[idx + 1] - luma[idx - 1])
                    val gy = abs(luma[idx + procW] - luma[idx - procW])
                    gx + gy
                } else 0

                out[idx] = if (edge > 48) {
                    Color.rgb(24, 24, 30)
                } else {
                    Color.rgb(r, g, b)
                }
            }
        }
        small.setPixels(out, 0, procW, 0, 0, procW, procH)
        val result = Bitmap.createScaledBitmap(small, w, h, true)
        small.recycle()
        bmp.recycle()
        return result
    }

    private fun stylizeWatercolor(bmp: Bitmap): Bitmap {
        val w = bmp.width
        val h = bmp.height
        val procW = 360
        val procH = ((h * procW) / w.coerceAtLeast(1)).coerceAtLeast(90)
        val small = Bitmap.createScaledBitmap(bmp, procW, procH, true)
        val pixels = IntArray(procW * procH)
        small.getPixels(pixels, 0, procW, 0, 0, procW, procH)
        val smoothed = IntArray(procW * procH)

        // 3x3 柔和邻域晕染 + 暖纸质感
        for (y in 0 until procH) {
            for (x in 0 until procW) {
                var rSum = 0
                var gSum = 0
                var bSum = 0
                var cnt = 0
                for (dy in -1..1) {
                    val ny = (y + dy).coerceIn(0, procH - 1)
                    for (dx in -1..1) {
                        val nx = (x + dx).coerceIn(0, procW - 1)
                        val p = pixels[ny * procW + nx]
                        rSum += (p shr 16) and 0xFF
                        gSum += (p shr 8) and 0xFF
                        bSum += p and 0xFF
                        cnt++
                    }
                }
                val r = ((rSum / cnt) * 1.06f + 10f).roundToInt().coerceIn(0, 255)
                val g = ((gSum / cnt) * 1.03f + 8f).roundToInt().coerceIn(0, 255)
                val b = ((bSum / cnt) * 0.98f + 6f).roundToInt().coerceIn(0, 255)
                smoothed[y * procW + x] = Color.rgb(r, g, b)
            }
        }
        small.setPixels(smoothed, 0, procW, 0, 0, procW, procH)
        val result = Bitmap.createScaledBitmap(small, w, h, true)
        small.recycle()
        bmp.recycle()
        return result
    }

    private fun stylizePolaroid(bmp: Bitmap, caption: String): Bitmap {
        val w = bmp.width
        val h = bmp.height
        val framed = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(framed)
        canvas.drawColor(Color.rgb(248, 246, 240))

        val padX = w * 0.06f
        val padTop = h * 0.06f
        val padBottom = h * 0.18f
        val innerRect = RectF(padX, padTop, w - padX, h - padBottom)
        canvas.drawBitmap(bmp, null, innerRect, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))

        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(220, 215, 206)
            style = Paint.Style.STROKE
            strokeWidth = 3f
        }
        canvas.drawRect(innerRect, borderPaint)

        val text = caption.trim().ifBlank { "CueLens · 定格记忆" }.take(20)
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(38, 42, 52)
            textSize = (minOf(w, h) * 0.045f).coerceIn(24f, 44f)
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.SERIF, Typeface.ITALIC)
        }
        canvas.drawText(text, w / 2f, h - padBottom * 0.38f, textPaint)
        bmp.recycle()
        return framed
    }

    @OptIn(UnstableApi::class)
    suspend fun renderPhotoToMotionMp4Suspend(
        context: Context,
        sourceBitmap: Bitmap,
        style: CreativeFrameStyle,
        durationMs: Long = 3500L,
        caption: String = ""
    ): Result<File> {
        val appContext = context.applicationContext
        val styled = withContext(Dispatchers.Default) {
            applyCreativeStyle(sourceBitmap, style, caption)
        }
        val jpgDir = File(appContext.cacheDir, "photo_src").apply { if (!exists()) mkdirs() }
        val jpgFile = File(jpgDir, "styled_${System.currentTimeMillis()}.jpg")
        withContext(Dispatchers.IO) {
            FileOutputStream(jpgFile).use { fos ->
                styled.compress(Bitmap.CompressFormat.JPEG, 92, fos)
            }
        }
        styled.recycle()

        val outDir = File(appContext.filesDir, "clips").apply { if (!exists()) mkdirs() }
        val outMp4 = File(outDir, "photo_motion_${System.currentTimeMillis()}.mp4")
        if (outMp4.exists()) outMp4.delete()

        val deferred = CompletableDeferred<Result<File>>()
        val safeDurMs = durationMs.coerceIn(2000L, 6000L)

        withContext(Dispatchers.Main) {
            try {
                val kenBurns = MatrixTransformation { ptsUs ->
                    val progress = (ptsUs.toFloat() / (safeDurMs * 1000f)).coerceIn(0f, 1f)
                    val scale = 1.0f + 0.14f * progress
                    val tx = -0.03f + 0.06f * progress
                    Matrix().apply {
                        setScale(scale, scale)
                        postTranslate(tx, 0.02f * (1f - progress))
                    }
                }
                val mediaItem = MediaItem.Builder()
                    .setUri(Uri.fromFile(jpgFile))
                    .setMimeType("image/jpeg")
                    .setImageDurationMs(safeDurMs)
                    .build()

                val edited = EditedMediaItem.Builder(mediaItem)
                    .setFrameRate(30)
                    .setDurationUs(safeDurMs * 1000L)
                    .setEffects(Effects(emptyList(), listOf(kenBurns)))
                    .build()

                val transformer = Transformer.Builder(appContext)
                    .addListener(object : Transformer.Listener {
                        override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                            jpgFile.delete()
                            if (!deferred.isCompleted) {
                                deferred.complete(Result.success(outMp4))
                            }
                        }

                        override fun onError(
                            composition: Composition,
                            exportResult: ExportResult,
                            exportException: ExportException
                        ) {
                            jpgFile.delete()
                            outMp4.delete()
                            if (!deferred.isCompleted) {
                                deferred.complete(Result.failure(exportException))
                            }
                        }
                    })
                    .build()
                transformer.start(edited, outMp4.absolutePath)
            } catch (e: Exception) {
                jpgFile.delete()
                if (!deferred.isCompleted) {
                    deferred.complete(Result.failure(e))
                }
            }
        }
        return deferred.await()
    }
}
