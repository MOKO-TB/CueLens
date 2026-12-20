package com.cuelens.app.edge

import android.graphics.Bitmap
import android.graphics.Paint
import android.media.MediaMetadataRetriever
import com.cuelens.app.model.ManualRedactionRegion
import com.cuelens.app.privacy.RgbFrame
import com.cuelens.app.privacy.SensitiveCapabilityProbe
import com.cuelens.app.privacy.SensitiveRegionHeuristics
import com.cuelens.app.privacy.SensitiveScanInfo
import com.cuelens.app.privacy.TimedObservation
import java.io.File
import kotlin.math.max

/** 单段原片的端侧敏感信息启发式扫描结果（检测框 + 扫描记录；落库由 ViewModel 结合已有手动框合并完成）。 */
data class SensitiveScanResult(
    /** 本轮检测到的自动敏感脱敏框（`SENSITIVE_AUTO`，尚未与已有手动框合并）。 */
    val detectedRegions: List<ManualRedactionRegion>,
    /** 扫描记录（抽帧数、候选数、耗时、是否未能抽帧）。 */
    val info: SensitiveScanInfo,
    /** 跨帧有效观测总数（用于界面说明候选密度）。 */
    val observationCount: Int
)

/**
 * 端侧敏感信息启发式扫描引擎（全程离线、不上传任何画面帧、不接入 OCR 模型）：
 *
 * 1) 用 [MediaMetadataRetriever] 在片段裁剪区间内等间隔抽取至多 [SensitiveRegionHeuristics.MAX_SAMPLE_FRAMES] 帧；
 * 2) 等比缩放到约 [SensitiveRegionHeuristics.SAMPLE_FRAME_WIDTH]px 宽，转为 [RgbFrame]；
 * 3) 调用纯 Kotlin 启发式 [SensitiveRegionHeuristics.detect] 得到单帧候选；
 * 4) 调用 [SensitiveRegionHeuristics.aggregate] 跨帧聚合为带时间区间的自动脱敏框。
 *
 * 读取失败 / 无法解码的片段如实返回 `sampledFrames = 0, noFrame = true`，不产生任何候选。
 */
object EdgeSensitiveRegionEngine {

    private val scalePaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)

    fun scanClip(
        filePath: String,
        trimStartMs: Long,
        trimEndMs: Long,
        maxSamples: Int = SensitiveRegionHeuristics.MAX_SAMPLE_FRAMES
    ): SensitiveScanResult {
        val startedNs = System.nanoTime()
        val scannedAtMs = System.currentTimeMillis()
        val file = File(filePath)
        if (!file.exists() || file.length() == 0L) {
            return emptyResult(scannedAtMs, startedNs)
        }
        val retriever = MediaMetadataRetriever()
        val observations = mutableListOf<TimedObservation>()
        var sampledFrames = 0
        var observationTotal = 0
        var safeStart = trimStartMs.coerceAtLeast(0L)
        var safeEnd = safeStart
        var sampleStepMs = 0L
        try {
            retriever.setDataSource(file.absolutePath)
            val totalDur = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: 0L
            safeStart = trimStartMs.coerceIn(0L, max(0L, totalDur))
            val requestedEnd = if (trimEndMs > 0L) trimEndMs else totalDur
            safeEnd = when {
                totalDur > 0L -> requestedEnd.coerceIn(safeStart, totalDur).let { if (it <= safeStart) totalDur else it }
                requestedEnd > safeStart -> requestedEnd
                else -> safeStart + 2000L
            }
            val span = (safeEnd - safeStart).coerceAtLeast(1L)
            val count = maxSamples.coerceIn(1, SensitiveRegionHeuristics.MAX_SAMPLE_FRAMES)
            sampleStepMs = max(1L, span / count)

            for (i in 0 until count) {
                val offset = sampleStepMs * i + sampleStepMs / 2L
                val tMs = (safeStart + offset).coerceAtMost(safeEnd - 1L).coerceAtLeast(safeStart)
                val frame = runCatching {
                    retriever.getFrameAtTime(tMs * 1000L, MediaMetadataRetriever.OPTION_CLOSEST)
                }.getOrNull() ?: runCatching {
                    retriever.getFrameAtTime(tMs * 1000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                }.getOrNull() ?: continue
                val rgbFrame = runCatching { toRgbFrame(frame) }.getOrNull()
                frame.recycle()
                if (rgbFrame == null) continue
                sampledFrames++
                val detected = SensitiveRegionHeuristics.detect(rgbFrame)
                observationTotal += detected.size
                detected.forEach { obs ->
                    observations.add(TimedObservation(tMs, obs))
                }
            }
        } catch (_: Exception) {
            // 某些封装格式 / 模拟器无法解码画面时不阻塞编辑与导出，按「未能抽帧」如实记录
        } finally {
            runCatching { retriever.release() }
        }

        if (sampledFrames == 0) {
            return emptyResult(scannedAtMs, startedNs)
        }
        val regions = SensitiveRegionHeuristics.aggregate(
            observations = observations,
            clipStartMs = safeStart,
            clipEndMs = safeEnd,
            sampleStepMs = sampleStepMs
        )
        val elapsedMs = ((System.nanoTime() - startedNs) / 1_000_000L).coerceAtLeast(1L)
        val info = SensitiveScanInfo(
            scannedAtMs = scannedAtMs,
            engineLabel = SensitiveCapabilityProbe.ENGINE_LABEL,
            sampledFrames = sampledFrames,
            candidatesFound = observationTotal,
            autoRegions = regions.size,
            elapsedMs = elapsedMs,
            noFrame = false
        )
        return SensitiveScanResult(
            detectedRegions = regions,
            info = info,
            observationCount = observations.size
        )
    }

    private fun emptyResult(scannedAtMs: Long, startedNs: Long): SensitiveScanResult {
        val elapsedMs = ((System.nanoTime() - startedNs) / 1_000_000L).coerceAtLeast(1L)
        return SensitiveScanResult(
            detectedRegions = emptyList(),
            info = SensitiveScanInfo(
                scannedAtMs = scannedAtMs,
                engineLabel = SensitiveCapabilityProbe.ENGINE_LABEL,
                sampledFrames = 0,
                candidatesFound = 0,
                autoRegions = 0,
                elapsedMs = elapsedMs,
                noFrame = true
            ),
            observationCount = 0
        )
    }

    /** 把原片一帧等比缩放到约 320px 宽并转为纯 Kotlin [RgbFrame]（ARGB int 数组）。 */
    private fun toRgbFrame(source: Bitmap): RgbFrame? {
        val sw = source.width
        val sh = source.height
        if (sw <= 0 || sh <= 0) return null
        val targetW = minOf(SensitiveRegionHeuristics.SAMPLE_FRAME_WIDTH, sw).coerceAtLeast(16)
        val targetH = (sh.toFloat() * targetW / sw).toInt().coerceAtLeast(16)
        val scaled = if (targetW == sw && targetH == sh) {
            source
        } else {
            val dst = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
            val canvas = android.graphics.Canvas(dst)
            canvas.drawBitmap(
                source,
                android.graphics.Rect(0, 0, sw, sh),
                android.graphics.Rect(0, 0, targetW, targetH),
                scalePaint
            )
            dst
        }
        val pixels = IntArray(targetW * targetH)
        scaled.getPixels(pixels, 0, targetW, 0, 0, targetW, targetH)
        if (scaled !== source) scaled.recycle()
        return RgbFrame(targetW, targetH, pixels)
    }
}
