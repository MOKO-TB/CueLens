package com.cuelens.app.matchcut

import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToInt

/**
 * 尾帧提取与叠影 Bitmap 渲染（端侧本地 MediaMetadataRetriever + Sobel 线稿，不联网）。
 */
data class MatchCutExtraction(
    val template: MatchCutTemplate,
    val sourceBitmap: Bitmap
)

object MatchCutAndroidExtractor {
    private const val MAX_SAMPLE_SIDE = 160

    suspend fun extractFromClip(
        filePath: String,
        durationMs: Long,
        clipId: Long,
        label: String = "上一镜尾帧"
    ): MatchCutExtraction? = withContext(Dispatchers.IO) {
        val file = File(filePath)
        if (!file.exists() || file.length() <= 0L) return@withContext null

        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(file.absolutePath)
            val targetMs = (durationMs - 150L).coerceAtLeast(0L)
            val rawFrame = retriever.getFrameAtTime(
                targetMs * 1000L,
                MediaMetadataRetriever.OPTION_CLOSEST_SYNC
            ) ?: retriever.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: return@withContext null

            val srcW = rawFrame.width.coerceAtLeast(1)
            val srcH = rawFrame.height.coerceAtLeast(1)
            val scale = MAX_SAMPLE_SIDE.toFloat() / maxOf(srcW, srcH).toFloat()
            val dstW = (srcW * scale).roundToInt().coerceAtLeast(16)
            val dstH = (srcH * scale).roundToInt().coerceAtLeast(16)

            val scaled = if (srcW == dstW && srcH == dstH) {
                rawFrame
            } else {
                Bitmap.createScaledBitmap(rawFrame, dstW, dstH, true).also {
                    if (rawFrame !== it) rawFrame.recycle()
                }
            }

            val pixels = IntArray(dstW * dstH)
            scaled.getPixels(pixels, 0, dstW, 0, 0, dstW, dstH)
            val luma = IntArray(pixels.size) { i ->
                val c = pixels[i]
                val r = (c shr 16) and 0xFF
                val g = (c shr 8) and 0xFF
                val b = c and 0xFF
                ((r * 299 + g * 587 + b * 114) / 1000).coerceIn(0, 255)
            }

            val template = MatchCutEngine.buildTemplate(
                clipId = clipId,
                grayLuma = luma,
                width = dstW,
                height = dstH,
                label = label
            )
            MatchCutExtraction(template = template, sourceBitmap = scaled)
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    /**
     * 根据当前叠影模式生成独立 ARGB_8888 叠加层 Bitmap（每次模式切换新建，避免并发复用脏写）。
     */
    fun renderOverlayBitmap(extraction: MatchCutExtraction, mode: MatchCutMode): Bitmap {
        val template = extraction.template
        val w = template.width
        val h = template.height
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val outPixels = IntArray(w * h)
        val baseRgb = mode.edgeColorArgb.toInt() and 0x00FFFFFF
        val mask = template.edgeMask

        when (mode) {
            MatchCutMode.SILHOUETTE_ONLY -> {
                for (i in mask.indices) {
                    val v = mask[i]
                    if (v > 0.04f) {
                        val a = (v * 235f * mode.overlayAlpha).roundToInt().coerceIn(0, 255)
                        outPixels[i] = (a shl 24) or baseRgb
                    }
                }
            }
            MatchCutMode.SOFT_GHOST -> {
                val srcPixels = IntArray(w * h)
                extraction.sourceBitmap.getPixels(srcPixels, 0, w, 0, 0, w, h)
                val alphaByte = (mode.overlayAlpha * 255f).roundToInt().coerceIn(0, 255)
                for (i in srcPixels.indices) {
                    outPixels[i] = (alphaByte shl 24) or (srcPixels[i] and 0x00FFFFFF)
                }
            }
            MatchCutMode.CROSS_FADE -> {
                val srcPixels = IntArray(w * h)
                extraction.sourceBitmap.getPixels(srcPixels, 0, w, 0, 0, w, h)
                val ghostAlpha = (0.34f * 255f).roundToInt()
                for (i in srcPixels.indices) {
                    val edge = mask[i]
                    outPixels[i] = if (edge > 0.08f) {
                        val a = (edge * 240f).roundToInt().coerceIn(110, 255)
                        (a shl 24) or baseRgb
                    } else {
                        (ghostAlpha shl 24) or (srcPixels[i] and 0x00FFFFFF)
                    }
                }
            }
        }
        out.setPixels(outPixels, 0, w, 0, 0, w, h)
        return out
    }
}
