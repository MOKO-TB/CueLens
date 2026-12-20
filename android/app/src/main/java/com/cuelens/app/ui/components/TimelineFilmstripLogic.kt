package com.cuelens.app.ui.components

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * 时间线视频胶片条（filmstrip）纯逻辑层：
 * 采样时间点、帧数、缓存键与解码尺寸计算均为无 Android 依赖的纯函数，可直接在 JVM 单元测试中验证。
 *
 * 映射关系：片段第 i 个胶片格在「播放时间」上覆盖 `[i * p, (i + 1) * p)`（p = 片段播放时长 / 帧数），
 * 对应「素材时间」为 `sourceStart + i * p * speed`；因此裁剪（trim）、分割（split 后各自的 trim）、
 * 变速（speed 决定播放时长）与重排（各片段独立按自身 trim 采样）后映射均保持正确。
 */
object TimelineFilmstripLogic {
    const val MIN_FRAMES_PER_CLIP = 1
    const val MAX_FRAMES_PER_CLIP = 64
    const val MIN_FRAME_INTERVAL_MS = 120L

    private val imageExtensions = setOf("jpg", "jpeg", "png", "webp", "heic", "heif", "gif", "bmp")

    /** 素材路径是否可能包含可解码的视频画面（静态图片返回 false，由调用方回退到单张缩略图）。 */
    fun isVideoLikePath(path: String): Boolean {
        val name = path.substringAfterLast('/').lowercase(Locale.US)
        val dot = name.lastIndexOf('.')
        if (dot < 0 || dot == name.length - 1) return true
        return name.substring(dot + 1) !in imageExtensions
    }

    /** 目标帧间隔（毫秒）：由目标帧宽（dp）与时间轴比例（dp/秒）决定，并限制下限避免触发过多解码。 */
    fun frameIntervalMs(targetFrameWidthDp: Float, dpPerSecond: Float): Long {
        if (dpPerSecond <= 0f || targetFrameWidthDp <= 0f) return MIN_FRAME_INTERVAL_MS
        return (targetFrameWidthDp / dpPerSecond * 1000f).toLong().coerceAtLeast(MIN_FRAME_INTERVAL_MS)
    }

    /** 片段应显示的胶片帧数：按播放时长与目标帧间隔四舍五入，并夹在 [1, maxFrames]。 */
    fun frameCount(
        playbackDurationMs: Long,
        frameIntervalMs: Long,
        maxFrames: Int = MAX_FRAMES_PER_CLIP
    ): Int {
        if (frameIntervalMs <= 0L) return MIN_FRAMES_PER_CLIP
        val n = (playbackDurationMs.coerceAtLeast(1L).toFloat() / frameIntervalMs).roundToInt()
        return n.coerceIn(MIN_FRAMES_PER_CLIP, maxFrames.coerceAtLeast(MIN_FRAMES_PER_CLIP))
    }

    /** 每个胶片格中心对应的素材时间点（毫秒），严格落在 `[sourceStartMs, sourceEndMs - 1]` 内。 */
    fun sampleTimesMs(sourceStartMs: Long, sourceEndMs: Long, frameCount: Int): LongArray {
        val n = frameCount.coerceAtLeast(1)
        val start = sourceStartMs.coerceAtLeast(0L)
        val span = (sourceEndMs - start).coerceAtLeast(1L)
        return LongArray(n) { i -> start + ((2L * i + 1) * span) / (2L * n) }
    }

    fun cacheKey(
        videoPath: String,
        sourceStartMs: Long,
        sourceEndMs: Long,
        frameCount: Int,
        boxWidthPx: Int,
        boxHeightPx: Int
    ): String = "$videoPath|$sourceStartMs|$sourceEndMs|$frameCount|$boxWidthPx|$boxHeightPx"

    /**
     * 解码目标尺寸：按 ContentScale.Crop 的「覆盖」规则放大到能填满格子，但不超过源视频分辨率（不做无意义放大）。
     * 源分辨率未知时直接返回格子尺寸。
     */
    fun coverDecodeSize(
        videoWidth: Int,
        videoHeight: Int,
        boxWidthPx: Int,
        boxHeightPx: Int
    ): Pair<Int, Int> {
        val bw = boxWidthPx.coerceAtLeast(1)
        val bh = boxHeightPx.coerceAtLeast(1)
        if (videoWidth <= 0 || videoHeight <= 0) return bw to bh
        val scaleByHeight = bh.toFloat() / videoHeight >= bw.toFloat() / videoWidth
        val scale = if (scaleByHeight) bh.toFloat() / videoHeight else bw.toFloat() / videoWidth
        if (scale >= 1f) return videoWidth to videoHeight
        return if (scaleByHeight) {
            ceil(videoWidth * scale).toInt().coerceIn(bw, videoWidth) to bh
        } else {
            bw to ceil(videoHeight * scale).toInt().coerceIn(bh, videoHeight)
        }
    }
}

/** 一次胶片条解码请求（纯数据）。 */
data class FilmstripRequest(
    val videoPath: String,
    val sourceStartMs: Long,
    val sourceEndMs: Long,
    val sampleTimesMs: LongArray,
    val boxWidthPx: Int,
    val boxHeightPx: Int
) {
    val cacheKey: String
        get() = TimelineFilmstripLogic.cacheKey(
            videoPath, sourceStartMs, sourceEndMs, sampleTimesMs.size, boxWidthPx, boxHeightPx
        )
}

/**
 * 胶片帧内存缓存（LRU，按字节计量）+ 在途请求去重 + 并发解码限流。
 * 解码在 [scope] 内执行，与调用方协程解耦：界面滚走后解码仍会完成并写入缓存，下次直接命中。
 */
class FilmstripFrameCache<T>(
    private val scope: CoroutineScope,
    private val maxSizeBytes: Int,
    private val sizeOf: (T) -> Int,
    private val maxConcurrentDecodes: Int = 2,
    private val decodeStrip: suspend (FilmstripRequest) -> List<T>
) {
    private val lock = Any()
    private val entries = LinkedHashMap<String, List<T>>(16, 0.75f, true)
    private var usedBytes = 0
    private val inFlight = HashMap<String, Deferred<List<T>>>()
    private val semaphore = Semaphore(maxConcurrentDecodes.coerceAtLeast(1))

    fun peek(cacheKey: String): List<T>? = synchronized(lock) { entries[cacheKey] }

    fun usedBytes(): Int = synchronized(lock) { usedBytes }

    fun evictAll() = synchronized(lock) {
        entries.clear()
        usedBytes = 0
    }

    suspend fun load(request: FilmstripRequest): List<T> {
        val deferred = synchronized(lock) {
            entries[request.cacheKey]?.let { return it }
            inFlight[request.cacheKey] ?: scope.async { decodeAndStore(request) }.also {
                inFlight[request.cacheKey] = it
            }
        }
        return deferred.await()
    }

    private suspend fun decodeAndStore(request: FilmstripRequest): List<T> {
        val result = try {
            semaphore.withPermit { decodeStrip(request) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emptyList()
        }
        synchronized(lock) {
            inFlight.remove(request.cacheKey)
            putLocked(request.cacheKey, result)
        }
        return result
    }

    private fun putLocked(key: String, frames: List<T>) {
        entries.remove(key)?.let { usedBytes -= sizeOfLocked(it) }
        val bytes = sizeOfLocked(frames)
        if (bytes > maxSizeBytes) return
        entries[key] = frames
        usedBytes += bytes
        val iterator = entries.entries.iterator()
        while (usedBytes > maxSizeBytes && iterator.hasNext()) {
            val entry = iterator.next()
            usedBytes -= sizeOfLocked(entry.value)
            iterator.remove()
        }
    }

    private fun sizeOfLocked(frames: List<T>): Int = frames.sumOf { sizeOf(it).coerceAtLeast(0) }
}
