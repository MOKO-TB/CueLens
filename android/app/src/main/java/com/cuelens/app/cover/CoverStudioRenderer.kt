package com.cuelens.app.cover

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.io.FileOutputStream

/**
 * 极简封面 Canvas 渲染与相册导出器（纯端侧，3 套克制排版）。
 */
object CoverStudioRenderer {

    fun renderCoverBitmap(sourceFrame: Bitmap?, spec: CoverSpec): Bitmap {
        val w = spec.aspect.widthPx
        val h = spec.aspect.heightPx
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)

        // 背景底色
        canvas.drawColor(Color.parseColor("#111318"))

        val photoArea = when (spec.style) {
            CoverLayoutStyle.MAGAZINE -> Rect(0, 0, w, (h * 0.72f).toInt())
            CoverLayoutStyle.GRADIENT_BOTTOM, CoverLayoutStyle.MINIMAL_TAG -> Rect(0, 0, w, h)
        }

        if (sourceFrame != null && !sourceFrame.isRecycled) {
            val crop = CoverSpecPlanner.computeCenterCropRect(
                sourceFrame.width,
                sourceFrame.height,
                photoArea.width(),
                photoArea.height()
            )
            val srcRect = Rect(crop[0], crop[1], crop[2], crop[3])
            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            canvas.drawBitmap(sourceFrame, srcRect, photoArea, paint)
        }

        val scale = w / 1080f
        when (spec.style) {
            CoverLayoutStyle.MAGAZINE -> drawMagazineStyle(canvas, w, h, photoArea.bottom, spec, scale)
            CoverLayoutStyle.GRADIENT_BOTTOM -> drawGradientBottomStyle(canvas, w, h, spec, scale)
            CoverLayoutStyle.MINIMAL_TAG -> drawMinimalTagStyle(canvas, w, h, spec, scale)
        }
        return out
    }

    private fun drawMagazineStyle(canvas: Canvas, w: Int, h: Int, photoBottom: Int, spec: CoverSpec, s: Float) {
        val cardPaint = Paint().apply { color = Color.parseColor("#FAF9F6") }
        canvas.drawRect(0f, photoBottom.toFloat(), w.toFloat(), h.toFloat(), cardPaint)

        val pad = 72f * s
        val tagPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#475569")
            textSize = 28f * s
            letterSpacing = 0.18f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        canvas.drawText(spec.tagText.uppercase(), pad, photoBottom + 78f * s, tagPaint)

        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#0F172A")
            textSize = 72f * s
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        canvas.drawText(trimToWidth(titlePaint, spec.title, w - pad * 2f), pad, photoBottom + 168f * s, titlePaint)

        if (spec.subtitle.isNotBlank()) {
            val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#64748B")
                textSize = 36f * s
            }
            canvas.drawText(trimToWidth(subPaint, spec.subtitle, w - pad * 2f), pad, photoBottom + 232f * s, subPaint)
        }
    }

    private fun drawGradientBottomStyle(canvas: Canvas, w: Int, h: Int, spec: CoverSpec, s: Float) {
        val gradPaint = Paint().apply {
            shader = LinearGradient(
                0f, h * 0.48f, 0f, h.toFloat(),
                intArrayOf(Color.TRANSPARENT, Color.argb(185, 10, 12, 18), Color.argb(235, 10, 12, 18)),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, h * 0.48f, w.toFloat(), h.toFloat(), gradPaint)

        val pad = 68f * s
        val lineY = h - 250f * s
        val accentPaint = Paint().apply { color = Color.parseColor("#60A5FA") }
        canvas.drawRect(pad, lineY, pad + 64f * s, lineY + 6f * s, accentPaint)

        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 78f * s
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        canvas.drawText(trimToWidth(titlePaint, spec.title, w - pad * 2f), pad, lineY + 96f * s, titlePaint)

        if (spec.subtitle.isNotBlank()) {
            val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(215, 226, 232, 240)
                textSize = 36f * s
            }
            canvas.drawText(trimToWidth(subPaint, spec.subtitle, w - pad * 2f), pad, lineY + 158f * s, subPaint)
        }
    }

    private fun drawMinimalTagStyle(canvas: Canvas, w: Int, h: Int, spec: CoverSpec, s: Float) {
        val pad = 64f * s
        val pillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(215, 255, 255, 255) }
        val tagPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#0F172A")
            textSize = 30f * s
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val tagW = tagPaint.measureText(spec.tagText) + 48f * s
        val topRect = RectF(pad, pad, pad + tagW, pad + 62f * s)
        canvas.drawRoundRect(topRect, 31f * s, 31f * s, pillPaint)
        canvas.drawText(spec.tagText, pad + 24f * s, pad + 41f * s, tagPaint)

        val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(210, 15, 23, 42) }
        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 62f * s
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val trimmed = trimToWidth(titlePaint, spec.title, w - pad * 2f - 48f * s)
        val boxW = titlePaint.measureText(trimmed) + 56f * s
        val boxTop = h - 220f * s
        canvas.drawRoundRect(RectF(pad, boxTop, pad + boxW, boxTop + 106f * s), 18f * s, 18f * s, barPaint)
        canvas.drawText(trimmed, pad + 28f * s, boxTop + 72f * s, titlePaint)
    }

    private fun trimToWidth(paint: Paint, text: String, maxWidth: Float): String {
        if (paint.measureText(text) <= maxWidth) return text
        var end = text.length
        while (end > 1 && paint.measureText(text.substring(0, end) + "…") > maxWidth) {
            end--
        }
        return text.substring(0, end) + "…"
    }

    fun saveCoverToGallery(context: Context, bitmap: Bitmap, fileNamePrefix: String = "CueLens_Cover"): String {
        val fileName = "${fileNamePrefix}_${System.currentTimeMillis()}.jpg"
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/CueLens")
            }
            val uri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("无法创建相册图片条目")
            context.contentResolver.openOutputStream(uri)?.use { out ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, 92, out)
            } ?: throw IllegalStateException("无法写入相册图片流")
            uri.toString()
        } else {
            val dir = File(context.getExternalFilesDir(Environment.DIRECTORY_PICTURES) ?: context.filesDir, "CueLens").apply { mkdirs() }
            val file = File(dir, fileName)
            FileOutputStream(file).use { out -> bitmap.compress(Bitmap.CompressFormat.JPEG, 92, out) }
            file.absolutePath
        }
    }
}
