package com.cuelens.app.camera

import android.graphics.Bitmap
import android.graphics.Color
import android.media.MediaMetadataRetriever
import com.cuelens.app.edge.EdgeFrameAnalyzer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File

/** 历史素材按需分析失败（界面据此提示并继续允许整段试看 / 手动调整）。 */
internal class StableRangeAnalysisException(message: String) : Exception(message)

/**
 * 任务卡 05 · 历史素材按需稳定区间分析（端侧离线，不联网、不修改源文件）。
 *
 * - 复用约 250ms 采样节拍与长间断判定：对已有素材按 [planOnDemandSampling] 抽帧（≤50 秒严格 250ms，
 *   更长素材自适应放大步长且最多 200 帧），逐帧缩到 32×24 亮度网格后交给既有 [EdgeFrameAnalyzer.extractMetricsFromLuma]
 *   计算清晰度 / 曝光 / 稳定性，再喂给与录制完全相同的 [RecordingQualityTracker] 生成候选；
 * - 每帧只保留 32×24 亮度数组（768 字节）与上一帧，不长期持有整帧位图，位图用完立即回收；
 * - 可取消：每个采样点前后检查协程取消（取消后不写任何元数据，界面仍可用整段）；
 * - 失败（文件不可读 / 无法解码 / 无画面帧）抛出 [StableRangeAnalysisException]，不写半截证据。
 */
object StableRangeFrameAnalyzer {
    const val ON_DEMAND_ENGINE_TAG: String = "历史按需分析 · EdgeCV-Luma"

    suspend fun analyzeOnDemand(
        filePath: String,
        durationMs: Long,
        capturedAtMs: Long = System.currentTimeMillis()
    ): StableRangeEvidence = withContext(Dispatchers.IO) {
        val file = File(filePath)
        if (!file.exists() || !file.isFile || file.length() <= 0L) {
            throw StableRangeAnalysisException("源文件不可读，无法按需分析")
        }
        val retriever = MediaMetadataRetriever()
        try {
            try {
                retriever.setDataSource(filePath)
            } catch (e: Exception) {
                throw StableRangeAnalysisException("无法打开视频文件：${e.message ?: "格式不支持"}")
            }
            val effectiveDuration = resolveDurationMs(retriever, durationMs)
            if (effectiveDuration <= 0L) throw StableRangeAnalysisException("无法获取视频时长")
            val plan = planOnDemandSampling(effectiveDuration)
            if (plan.timesMs.isEmpty()) throw StableRangeAnalysisException("视频过短，无法采样")

            val tracker = RecordingQualityTracker(
                gapThresholdMs = plan.gapThresholdMs,
                samplePeriodMs = plan.stepMs,
                source = StableRangeSource.ON_DEMAND
            )
            tracker.markStart(0L, 0L)
            var previousLuma: ByteArray? = null
            var sampled = 0
            for (timeMs in plan.timesMs) {
                currentCoroutineContext().ensureActive()
                val frame = try {
                    retriever.getFrameAtTime(timeMs * 1000L, MediaMetadataRetriever.OPTION_CLOSEST)
                } catch (e: Exception) {
                    null
                } ?: continue
                currentCoroutineContext().ensureActive()
                val luma = try {
                    frameToLuma(frame)
                } finally {
                    runCatching { frame.recycle() }
                }
                val metrics = EdgeFrameAnalyzer.extractMetricsFromLuma(
                    lumaData = luma,
                    width = EDGE_W,
                    height = EDGE_H,
                    previousLuma = previousLuma
                )
                previousLuma = luma
                tracker.sample(
                    timeMs = timeMs,
                    frame = metrics.copy(inferenceTimeMs = 1f, engineTag = ON_DEMAND_ENGINE_TAG),
                    motion = MotionIntent.NONE
                )
                sampled += 1
            }
            if (sampled == 0) throw StableRangeAnalysisException("无法读取视频画面帧")
            tracker.finalize(
                stopTimeMs = effectiveDuration,
                actualDurationMs = effectiveDuration,
                capturedAtMs = capturedAtMs
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: StableRangeAnalysisException) {
            throw e
        } catch (e: Exception) {
            throw StableRangeAnalysisException(e.message ?: "按需分析失败")
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun resolveDurationMs(retriever: MediaMetadataRetriever, fallbackMs: Long): Long {
        if (fallbackMs > 0L) return fallbackMs
        val meta = runCatching {
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
        }.getOrNull()
        return meta ?: 0L
    }

    private const val EDGE_W = 32
    private const val EDGE_H = 24

    private fun frameToLuma(frame: Bitmap): ByteArray {
        val scaled = Bitmap.createScaledBitmap(frame, EDGE_W, EDGE_H, true)
        try {
            val pixels = IntArray(EDGE_W * EDGE_H)
            scaled.getPixels(pixels, 0, EDGE_W, 0, 0, EDGE_W, EDGE_H)
            val luma = ByteArray(EDGE_W * EDGE_H)
            for (i in pixels.indices) {
                val px = pixels[i]
                val y = (0.299f * Color.red(px) + 0.587f * Color.green(px) + 0.114f * Color.blue(px))
                    .toInt()
                    .coerceIn(0, 255)
                luma[i] = y.toByte()
            }
            return luma
        } finally {
            if (scaled !== frame) runCatching { scaled.recycle() }
        }
    }
}
