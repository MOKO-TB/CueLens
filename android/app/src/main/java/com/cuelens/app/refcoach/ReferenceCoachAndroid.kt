package com.cuelens.app.refcoach

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.net.Uri
import kotlin.math.roundToInt

/**
 * Android 侧参考大片解码与手绘草图光栅化辅助工具。
 */
object ReferenceCoachAndroid {

    fun loadBlueprintFromUri(context: Context, uri: Uri, maxSide: Int = 128): ReferenceShotBlueprint? {
        return runCatching {
            val resolver = context.contentResolver
            val rawBmp = resolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream)
            } ?: return null
            try {
                val scale = maxSide.toFloat() / maxOf(rawBmp.width, rawBmp.height).coerceAtLeast(1)
                val targetW = (rawBmp.width * scale).roundToInt().coerceAtLeast(16)
                val targetH = (rawBmp.height * scale).roundToInt().coerceAtLeast(16)
                val scaled = if (scale < 1f) {
                    Bitmap.createScaledBitmap(rawBmp, targetW, targetH, true)
                } else {
                    rawBmp
                }
                val w = scaled.width
                val h = scaled.height
                val pixels = IntArray(w * h)
                scaled.getPixels(pixels, 0, w, 0, 0, w, h)
                if (scaled !== rawBmp) scaled.recycle()
                ReferenceShotAnalyzer.analyzeRgbPixels(
                    argbPixels = pixels,
                    width = w,
                    height = h,
                    sourceKind = ReferenceSourceKind.GALLERY_PHOTO,
                    title = "相册参考图"
                )
            } finally {
                rawBmp.recycle()
            }
        }.getOrNull()
    }

    /**
     * 将归一化折线草图（每条折线为 0..1 坐标点列表）光栅化为 96×128 像素并提取线稿蓝图。
     */
    fun buildBlueprintFromSketch(
        strokes: List<List<Pair<Float, Float>>>,
        width: Int = 96,
        height: Int = 128
    ): ReferenceShotBlueprint {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.BLACK)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeWidth = 3.2f
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        strokes.forEach { stroke ->
            if (stroke.size >= 2) {
                val path = Path()
                path.moveTo(stroke.first().first * width, stroke.first().second * height)
                for (i in 1 until stroke.size) {
                    path.lineTo(stroke[i].first * width, stroke[i].second * height)
                }
                canvas.drawPath(path, paint)
            }
        }
        val pixels = IntArray(width * height)
        bmp.getPixels(pixels, 0, width, 0, 0, width, height)
        bmp.recycle()
        return ReferenceShotAnalyzer.analyzeRgbPixels(
            argbPixels = pixels,
            width = width,
            height = height,
            sourceKind = ReferenceSourceKind.HAND_SKETCH,
            title = "手绘分镜草图"
        )
    }

    /**
     * 将边缘强度掩膜转为青白色透明叠加 Bitmap，供取景器实时渲染。
     */
    fun renderEdgeOverlayBitmap(
        blueprint: ReferenceShotBlueprint,
        tintRgb: Int = 0x38BDF8
    ): Bitmap {
        val w = blueprint.width.coerceAtLeast(1)
        val h = blueprint.height.coerceAtLeast(1)
        val pixels = IntArray(w * h)
        val r = (tintRgb shr 16) and 0xFF
        val g = (tintRgb shr 8) and 0xFF
        val b = tintRgb and 0xFF
        val mask = blueprint.edgeMask
        for (i in pixels.indices) {
            val v = if (i < mask.size) mask[i].coerceIn(0f, 1f) else 0f
            val alpha = (v * 230f).roundToInt().coerceIn(0, 230)
            pixels[i] = (alpha shl 24) or (r shl 16) or (g shl 8) or b
        }
        return Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
    }
}
