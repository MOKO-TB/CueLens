package com.cuelens.app.edge

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.media.MediaMetadataRetriever
import android.util.Base64
import com.cuelens.app.model.ClipTimeSample
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Locale
import kotlin.math.roundToInt

/**
 * 端侧视频时间轴高光分析与低带宽 2×3 时间码拼图条生成器。
 */
object VideoHighlightAnalyzer {

    /**
     * 在单段本地视频内均匀抽取 6~9 个时间点，计算清晰度/曝光/稳定性时序得分曲线。
     */
    fun analyzeClipTimeline(
        videoPath: String,
        totalDurationMs: Long
    ): List<ClipTimeSample> {
        val file = File(videoPath)
        if (!file.exists() || totalDurationMs <= 0L) return emptyList()

        val sampleCount = when {
            totalDurationMs <= 3000L -> 4
            totalDurationMs <= 10_000L -> 6
            else -> 8
        }

        val retriever = MediaMetadataRetriever()
        val samples = mutableListOf<ClipTimeSample>()
        var prevLuma: ByteArray? = null

        try {
            retriever.setDataSource(videoPath)
            val w = EdgeFrameAnalyzer.SAMPLE_W
            val h = EdgeFrameAnalyzer.SAMPLE_H

            for (i in 0 until sampleCount) {
                val ratio = (i + 0.5f) / sampleCount
                val timeMs = (totalDurationMs * ratio).toLong().coerceIn(0L, totalDurationMs)
                val frame = retriever.getFrameAtTime(timeMs * 1000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                    ?: continue
                val small = Bitmap.createScaledBitmap(frame, w, h, true)
                val luma = bitmapToLuma(small, w, h)
                if (small !== frame) small.recycle()
                frame.recycle()

                val metrics = EdgeFrameAnalyzer.extractMetricsFromLuma(
                    lumaData = luma,
                    width = w,
                    height = h,
                    previousLuma = prevLuma
                )
                prevLuma = luma
                samples.add(
                    ClipTimeSample(
                        timeMs = timeMs,
                        sharpness = metrics.sharpnessScore,
                        exposure = metrics.exposureScore,
                        stability = metrics.stabilityScore,
                        overallScore = metrics.overallScore
                    )
                )
            }
        } catch (_: Exception) {
            return emptyList()
        } finally {
            runCatching { retriever.release() }
        }

        return samples
    }

    /**
     * 纯 Kotlin 滑动高光窗口定位：根据端侧时序曲线选出平均质量最高、跳过起手/收手废帧的子区间。
     */
    fun findBestHighlightWindow(
        samples: List<ClipTimeSample>,
        totalDurationMs: Long,
        targetWindowMs: Long
    ): Pair<Long, Long> {
        val safeTotal = totalDurationMs.coerceAtLeast(1000L)
        val clampedWindow = targetWindowMs.coerceIn(1000L, safeTotal)
        if (samples.isEmpty() || clampedWindow >= safeTotal - 250L) {
            return 0L to safeTotal
        }

        val stepMs = (safeTotal.toFloat() / samples.size.coerceAtLeast(1)).coerceAtLeast(400f)
        val windowSamples = (clampedWindow / stepMs).roundToInt().coerceIn(1, samples.size)

        var bestStartIdx = 0
        var bestAvg = -1.0
        for (start in 0..(samples.size - windowSamples)) {
            var sum = 0.0
            for (k in start until (start + windowSamples)) {
                sum += samples[k].overallScore
            }
            val avg = sum / windowSamples
            if (avg > bestAvg) {
                bestAvg = avg
                bestStartIdx = start
            }
        }

        val anchorCenterMs = if (windowSamples == 1) {
            samples[bestStartIdx].timeMs
        } else {
            (samples[bestStartIdx].timeMs + samples[bestStartIdx + windowSamples - 1].timeMs) / 2L
        }

        var startMs = (anchorCenterMs - clampedWindow / 2L).coerceAtLeast(0L)
        var endMs = startMs + clampedWindow
        if (endMs > safeTotal) {
            endMs = safeTotal
            startMs = (safeTotal - clampedWindow).coerceAtLeast(0L)
        }
        return startMs to endMs
    }

    /**
     * 将目标时长吸附到最接近的节拍点（半拍或整拍），确保切换贴合鼓点。
     */
    fun snapDurationToBeat(
        rawMs: Long,
        beatIntervalMs: Long,
        maxDurationMs: Long
    ): Long {
        val safeMax = maxDurationMs.coerceAtLeast(1000L)
        if (beatIntervalMs <= 0L) {
            return rawMs.coerceIn(1000L, safeMax)
        }
        val halfBeat = (beatIntervalMs / 2L).coerceAtLeast(600L)
        val units = (rawMs.toFloat() / halfBeat).roundToInt().coerceAtLeast(2)
        var snapped = units * halfBeat
        if (snapped > safeMax) {
            val downUnits = (safeMax / halfBeat).toInt().coerceAtLeast(1)
            snapped = (downUnits * halfBeat).coerceAtLeast(1000L.coerceAtMost(safeMax))
        }
        return snapped.coerceIn(1000L.coerceAtMost(safeMax), safeMax)
    }

    /**
     * 生成 2×3 带秒数角标的低带宽拼图条 (600×360 JPEG Base64, ~40KB)，让云端 VLM 看清全片时间线。
     */
    fun buildContactSheetBase64(videoPath: String, totalDurationMs: Long): String? {
        val file = File(videoPath)
        if (!file.exists()) return null

        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(videoPath)
            val cols = 3
            val rows = 2
            val cellW = 200
            val cellH = 180
            val sheet = Bitmap.createBitmap(cols * cellW, rows * cellH, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(sheet)
            canvas.drawColor(Color.rgb(12, 14, 20))

            val bgPaint = Paint().apply {
                color = Color.argb(190, 10, 12, 18)
                style = Paint.Style.FILL
            }
            val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.rgb(245, 165, 36)
                textSize = 20f
                isFakeBoldText = true
            }

            val dur = totalDurationMs.coerceAtLeast(1000L)
            for (idx in 0 until 6) {
                val ratio = (idx + 0.5f) / 6f
                val tMs = (dur * ratio).toLong().coerceIn(0L, dur)
                val frame = retriever.getFrameAtTime(tMs * 1000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                val r = idx / cols
                val c = idx % cols
                val left = (c * cellW).toFloat()
                val top = (r * cellH).toFloat()

                if (frame != null) {
                    val scaled = Bitmap.createScaledBitmap(frame, cellW, cellH, true)
                    canvas.drawBitmap(scaled, left, top, null)
                    if (scaled !== frame) scaled.recycle()
                    frame.recycle()
                }
                canvas.drawRect(left + 6f, top + 6f, left + 78f, top + 34f, bgPaint)
                val label = String.format(Locale.US, "%.1fs", tMs / 1000f)
                canvas.drawText(label, left + 12f, top + 27f, textPaint)
            }

            val baos = ByteArrayOutputStream()
            sheet.compress(Bitmap.CompressFormat.JPEG, 68, baos)
            sheet.recycle()
            Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
        } catch (_: Exception) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun bitmapToLuma(bitmap: Bitmap, w: Int, h: Int): ByteArray {
        val luma = ByteArray(w * h)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val px = bitmap.getPixel(x, y)
                val yVal = (0.299f * Color.red(px) + 0.587f * Color.green(px) + 0.114f * Color.blue(px))
                    .toInt()
                    .coerceIn(0, 255)
                luma[y * w + x] = yVal.toByte()
            }
        }
        return luma
    }
}
