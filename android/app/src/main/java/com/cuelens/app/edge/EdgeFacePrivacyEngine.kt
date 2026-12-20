package com.cuelens.app.edge

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.PointF
import android.media.FaceDetector
import android.media.MediaMetadataRetriever
import com.cuelens.app.model.FaceRegion
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.math.abs
import kotlin.math.hypot

/**
 * 端侧路人人脸检测与自动隐私脱敏策略引擎（全程离线运行，不上传人脸数据）。
 *
 * 规则：
 * 1) 当同一时间窗检测到 >= 2 张人脸时，面积最大且靠近画面中央的主体视为“主讲人/主角”予以保留，
 *    其余尺寸较小或偏离中央的人脸标记为 `isPasserby = true`（路人自动高斯/马赛克脱敏）。
 * 2) 若仅出现 1 张人脸但位于画面边缘且尺寸很小（常见于背景远景路人入镜），同样标记为路人脱敏。
 */
object EdgeFacePrivacyEngine {

    private const val MAX_FACES_PER_FRAME = 5
    private const val SAMPLE_STEP_MS = 700L
    private const val MAX_SAMPLE_FRAMES = 16

    fun classifyPasserbyFaces(rawFaces: List<FaceRegion>): List<FaceRegion> {
        if (rawFaces.isEmpty()) return emptyList()
        val buckets = rawFaces.groupBy { it.timestampMs / 500L }
        val output = mutableListOf<FaceRegion>()

        buckets.values.forEach { frameFaces ->
            if (frameFaces.size == 1) {
                val single = frameFaces.first()
                val peripheralSmall = single.radiusNorm < 0.11f &&
                    (abs(single.centerXNorm - 0.5f) > 0.22f || abs(single.centerYNorm - 0.48f) > 0.28f)
                output.add(single.copy(isPasserby = peripheralSmall))
            } else {
                var mainIdx = 0
                var bestProminence = Float.NEGATIVE_INFINITY
                frameFaces.forEachIndexed { idx, f ->
                    val centerPenalty = abs(f.centerXNorm - 0.5f) * 0.7f + abs(f.centerYNorm - 0.45f) * 0.5f
                    val prominence = f.radiusNorm * 2.2f - centerPenalty + f.confidence * 0.2f
                    if (prominence > bestProminence) {
                        bestProminence = prominence
                        mainIdx = idx
                    }
                }
                frameFaces.forEachIndexed { idx, f ->
                    output.add(f.copy(isPasserby = idx != mainIdx))
                }
            }
        }
        return output.sortedBy { it.timestampMs }
    }

    /**
     * 对本地视频按关键时间戳抽取 480px RGB_565 帧，运行双路端侧人脸检测（FaceDetector + 侧脸肤色聚类兜底），
     * 并执行时序轨迹线性插值与同伴人脸豁免。
     */
    fun detectFacesInVideo(
        filePath: String,
        trimStartMs: Long,
        trimEndMs: Long,
        exemptCenters: List<Pair<Float, Float>> = emptyList()
    ): Pair<List<FaceRegion>, Long> {
        val startNs = System.nanoTime()
        val file = File(filePath)
        if (!file.exists() || file.length() == 0L) return emptyList<FaceRegion>() to 0L

        val retriever = MediaMetadataRetriever()
        val rawRegions = mutableListOf<FaceRegion>()
        try {
            retriever.setDataSource(file.absolutePath)
            val totalDur = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: 4000L
            val safeStart = trimStartMs.coerceIn(0L, totalDur)
            val safeEnd = (if (trimEndMs > 0L) trimEndMs else totalDur).coerceIn(safeStart + 200L, totalDur)
            val span = (safeEnd - safeStart).coerceAtLeast(300L)

            val step = maxOf(SAMPLE_STEP_MS, span / MAX_SAMPLE_FRAMES)
            var tMs = safeStart
            var count = 0
            while (tMs <= safeEnd && count < MAX_SAMPLE_FRAMES) {
                count++
                val frame = retriever.getFrameAtTime(tMs * 1000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                if (frame != null) {
                    val targetW = ((minOf(480, frame.width) / 2) * 2).coerceAtLeast(64)
                    val targetH = ((frame.height * targetW / frame.width.coerceAtLeast(1)) / 2 * 2)
                        .coerceAtLeast(48)
                    val rgb565 = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.RGB_565)
                    Canvas(rgb565).drawBitmap(
                        frame,
                        android.graphics.Rect(0, 0, frame.width, frame.height),
                        android.graphics.Rect(0, 0, targetW, targetH),
                        null
                    )
                    frame.recycle()

                    val tsOffset = (tMs - safeStart).coerceAtLeast(0L)
                    val detected = Array<FaceDetector.Face?>(MAX_FACES_PER_FRAME) { null }
                    val numFound = FaceDetector(targetW, targetH, MAX_FACES_PER_FRAME).findFaces(rgb565, detected)
                    val midPoint = PointF()
                    val frameFaces = mutableListOf<FaceRegion>()
                    for (i in 0 until numFound) {
                        val face = detected[i] ?: continue
                        face.getMidPoint(midPoint)
                        val radiusPx = (face.eyesDistance() * 1.48f).coerceAtLeast(14f)
                        frameFaces.add(
                            FaceRegion(
                                centerXNorm = (midPoint.x / targetW).coerceIn(0.05f, 0.95f),
                                centerYNorm = (midPoint.y / targetH).coerceIn(0.05f, 0.95f),
                                radiusNorm = (radiusPx / targetW).coerceIn(0.04f, 0.35f),
                                confidence = face.confidence(),
                                timestampMs = tsOffset,
                                isPasserby = false
                            )
                        )
                    }
                    // 补充侧脸/背对半脸的 YCbCr 肤色聚类候选区（与正脸不重叠时才补充）
                    val skinFallback = detectPeripheralSkinHeads(rgb565, tsOffset, frameFaces)
                    rawRegions.addAll(frameFaces)
                    rawRegions.addAll(skinFallback)
                    rgb565.recycle()
                }
                tMs += step
            }
        } catch (_: Exception) {
            // 某些模拟器或特殊封装视频无关键帧时不阻塞导出
        } finally {
            runCatching { retriever.release() }
        }

        val classified = classifyPasserbyFaces(rawRegions)
        val tracked = interpolateFaceTracks(classified, stepMs = 240L)
        val finalFaces = applyCompanionExemptions(tracked, exemptCenters)
        val elapsedMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
        return finalFaces to elapsedMs
    }

    /**
     * 时序人脸轨迹插值平滑器：在相邻采样帧之间对同目标路人框做线性插值，让马赛克丝滑跟随移动路人。
     */
    fun interpolateFaceTracks(
        faces: List<FaceRegion>,
        stepMs: Long = 240L
    ): List<FaceRegion> {
        if (faces.size < 2 || stepMs <= 0L) return faces
        val sorted = faces.sortedBy { it.timestampMs }
        val byBucket = sorted.groupBy { it.timestampMs / 500L }.toSortedMap()
        val bucketKeys = byBucket.keys.toList()
        if (bucketKeys.size < 2) return sorted

        val output = sorted.toMutableList()
        for (i in 0 until bucketKeys.size - 1) {
            val prevGroup = byBucket[bucketKeys[i]].orEmpty()
            val nextGroup = byBucket[bucketKeys[i + 1]].orEmpty()
            prevGroup.forEach { a ->
                val match = nextGroup
                    .filter { it.isPasserby == a.isPasserby }
                    .minByOrNull { hypot(it.centerXNorm - a.centerXNorm, it.centerYNorm - a.centerYNorm) }
                    ?: return@forEach
                val dist = hypot(match.centerXNorm - a.centerXNorm, match.centerYNorm - a.centerYNorm)
                val dt = match.timestampMs - a.timestampMs
                if (dist < 0.28f && dt > stepMs && dt <= 1600L) {
                    var t = a.timestampMs + stepMs
                    while (t < match.timestampMs) {
                        val alpha = (t - a.timestampMs).toFloat() / dt.toFloat()
                        output.add(
                            FaceRegion(
                                centerXNorm = a.centerXNorm + (match.centerXNorm - a.centerXNorm) * alpha,
                                centerYNorm = a.centerYNorm + (match.centerYNorm - a.centerYNorm) * alpha,
                                radiusNorm = a.radiusNorm + (match.radiusNorm - a.radiusNorm) * alpha,
                                confidence = minOf(a.confidence, match.confidence),
                                timestampMs = t,
                                isPasserby = a.isPasserby
                            )
                        )
                        t += stepMs
                    }
                }
            }
        }
        return output.sortedBy { it.timestampMs }
    }

    /**
     * 应用同伴豁免点：用户在预览画面点击某张人脸将其标为“同伴”后，导出与预览时不再对其打码。
     */
    fun applyCompanionExemptions(
        faces: List<FaceRegion>,
        exemptCenters: List<Pair<Float, Float>>,
        radiusThreshold: Float = 0.13f
    ): List<FaceRegion> {
        if (exemptCenters.isEmpty() || faces.isEmpty()) return faces
        return faces.map { face ->
            val exempted = exemptCenters.any { (ex, ey) ->
                hypot(face.centerXNorm - ex, face.centerYNorm - ey) <= radiusThreshold
            }
            if (exempted) face.copy(isPasserby = false) else face
        }
    }

    fun parseExemptCenters(json: String): List<Pair<Float, Float>> {
        if (json.isBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(json)
            (0 until arr.length()).mapNotNull { idx ->
                val obj = arr.optJSONObject(idx) ?: return@mapNotNull null
                val x = obj.optDouble("x", -1.0).toFloat()
                val y = obj.optDouble("y", -1.0).toFloat()
                if (x in 0f..1f && y in 0f..1f) x to y else null
            }
        }.getOrDefault(emptyList())
    }

    fun encodeExemptCenters(centers: List<Pair<Float, Float>>): String {
        val arr = JSONArray()
        centers.forEach { (x, y) ->
            arr.put(JSONObject().put("x", x.toDouble()).put("y", y.toDouble()))
        }
        return arr.toString()
    }

    private fun detectPeripheralSkinHeads(
        bitmap: Bitmap,
        timestampMs: Long,
        existingFaces: List<FaceRegion>
    ): List<FaceRegion> {
        val w = bitmap.width
        val h = bitmap.height
        val cols = 12
        val rows = 8
        val cellW = (w / cols).coerceAtLeast(1)
        val cellH = (h / rows).coerceAtLeast(1)
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)

        val candidates = mutableListOf<FaceRegion>()
        for (ry in 1 until rows - 2) {
            for (rx in 0 until cols) {
                var skinCount = 0
                var sampleCount = 0
                val y0 = ry * cellH
                val x0 = rx * cellW
                var py = y0
                while (py < y0 + cellH) {
                    var px = x0
                    while (px < x0 + cellW) {
                        val c = pixels[py * w + px]
                        val r = (c shr 16) and 0xFF
                        val g = (c shr 8) and 0xFF
                        val b = c and 0xFF
                        val cb = 128 - 0.168736f * r - 0.331264f * g + 0.5f * b
                        val cr = 128 + 0.5f * r - 0.418688f * g - 0.081312f * b
                        if (r > 70 && cb in 77f..127f && cr in 133f..173f) {
                            skinCount++
                        }
                        sampleCount++
                        px += 3
                    }
                    py += 3
                }
                val ratio = if (sampleCount > 0) skinCount.toFloat() / sampleCount else 0f
                val cx = (rx + 0.5f) / cols
                val cy = (ry + 0.5f) / rows
                val isPeripheral = abs(cx - 0.5f) > 0.24f
                val overlapsExisting = existingFaces.any { hypot(it.centerXNorm - cx, it.centerYNorm - cy) < 0.16f }
                if (isPeripheral && !overlapsExisting && ratio in 0.48f..0.88f) {
                    candidates.add(
                        FaceRegion(
                            centerXNorm = cx,
                            centerYNorm = cy,
                            radiusNorm = 0.065f,
                            confidence = ratio,
                            timestampMs = timestampMs,
                            isPasserby = true
                        )
                    )
                }
            }
        }
        return candidates.take(2)
    }
}
