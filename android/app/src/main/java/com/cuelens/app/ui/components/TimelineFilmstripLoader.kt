package com.cuelens.app.ui.components

import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.os.Build
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.cuelens.app.data.ClipEntity
import com.cuelens.app.ui.theme.CueColors
import com.cuelens.app.util.VideoThumbnailBox
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import java.io.File
import kotlin.math.ceil

/**
 * 时间线胶片条异步加载器：MediaMetadataRetriever 从片段真实视频文件的 trim 区间逐帧取样，
 * 结果进入按字节计量的内存 LRU；同一片段的并发请求自动去重，最多同时解码 2 个片段，避免卡顿与 OOM。
 */
object TimelineFilmstripLoader {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private const val MAX_CACHE_BYTES = 32 * 1024 * 1024

    private val cache = FilmstripFrameCache<ImageBitmap>(
        scope = scope,
        maxSizeBytes = MAX_CACHE_BYTES,
        sizeOf = { it.asAndroidBitmap().allocationByteCount },
        maxConcurrentDecodes = 2,
        decodeStrip = ::decodeStrip
    )

    fun peek(request: FilmstripRequest): List<ImageBitmap>? = cache.peek(request.cacheKey)

    suspend fun load(request: FilmstripRequest): List<ImageBitmap> = cache.load(request)

    fun evictAll() = cache.evictAll()

    private fun decodeStrip(request: FilmstripRequest): List<ImageBitmap> {
        if (request.sampleTimesMs.isEmpty()) return emptyList()
        if (!File(request.videoPath).exists()) return emptyList()
        val retriever = MediaMetadataRetriever()
        val out = ArrayList<ImageBitmap>(request.sampleTimesMs.size)
        try {
            retriever.setDataSource(request.videoPath)
            val rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)
                ?.toIntOrNull() ?: 0
            var videoW = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            var videoH = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            if (rotation % 180 != 0) {
                val t = videoW
                videoW = videoH
                videoH = t
            }
            val (maxW, maxH) = TimelineFilmstripLogic.coverDecodeSize(
                videoW, videoH, request.boxWidthPx, request.boxHeightPx
            )
            request.sampleTimesMs.forEach { timeMs ->
                val frame = extractFrame(retriever, timeMs * 1000L, maxW, maxH) ?: return@forEach
                out.add(frame.asImageBitmap())
            }
        } catch (_: Exception) {
            // 文件损坏 / 编解码失败：返回已取到的部分帧，空则由界面回退到单张缩略图
        } finally {
            runCatching { retriever.release() }
        }
        return out
    }

    /** 先按精确时间取帧（OPTION_CLOSEST），失败则退回最近关键帧，尽量保证有画面。 */
    private fun extractFrame(
        retriever: MediaMetadataRetriever,
        timeUs: Long,
        maxW: Int,
        maxH: Int
    ): Bitmap? {
        val closest = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                retriever.getScaledFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST, maxW, maxH)
            } else {
                retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST)?.let { scaleCover(it, maxW, maxH) }
            }
        }.getOrNull()
        if (closest != null) return closest
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                retriever.getScaledFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, maxW, maxH)
            } else {
                retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                    ?.let { scaleCover(it, maxW, maxH) }
            }
        }.getOrNull()
    }

    private fun scaleCover(src: Bitmap, targetW: Int, targetH: Int): Bitmap {
        if (src.width <= targetW && src.height <= targetH) return src
        val scale = maxOf(targetW.toFloat() / src.width, targetH.toFloat() / src.height)
        val w = ceil(src.width * scale).toInt().coerceIn(1, src.width)
        val h = ceil(src.height * scale).toInt().coerceIn(1, src.height)
        val scaled = Bitmap.createScaledBitmap(src, w, h, true)
        if (scaled !== src) src.recycle()
        return scaled
    }
}

/**
 * 主视频轨单个片段的胶片条：按片段宽度自适应取帧数，异步加载并缓存；
 * 加载中/失败时以原单张缩略图占位，静态图片或无视频文件时直接回退缩略图。
 */
@Composable
fun FilmstripClipBox(
    clip: ClipEntity,
    sourceStartMs: Long,
    sourceEndMs: Long,
    playbackDurationMs: Long,
    dpPerSecond: Float,
    frameWidthDp: Dp,
    frameHeightDp: Dp,
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 8.dp
) {
    val isVideo = remember(clip.filePath) { TimelineFilmstripLogic.isVideoLikePath(clip.filePath) }
    if (!isVideo) {
        VideoThumbnailBox(thumbnailPath = clip.thumbnailPath, modifier = modifier, cornerRadius = cornerRadius)
        return
    }

    val density = LocalDensity.current
    val frameIntervalMs = remember(frameWidthDp, dpPerSecond) {
        TimelineFilmstripLogic.frameIntervalMs(frameWidthDp.value, dpPerSecond)
    }
    val frameCount = remember(playbackDurationMs, frameIntervalMs) {
        TimelineFilmstripLogic.frameCount(playbackDurationMs, frameIntervalMs)
    }
    val request = remember(clip.filePath, sourceStartMs, sourceEndMs, frameCount, frameWidthDp, frameHeightDp, density) {
        FilmstripRequest(
            videoPath = clip.filePath,
            sourceStartMs = sourceStartMs,
            sourceEndMs = sourceEndMs,
            sampleTimesMs = TimelineFilmstripLogic.sampleTimesMs(sourceStartMs, sourceEndMs, frameCount),
            boxWidthPx = with(density) { frameWidthDp.roundToPx() }.coerceAtLeast(1),
            boxHeightPx = with(density) { frameHeightDp.roundToPx() }.coerceAtLeast(1)
        )
    }

    var isLoading by remember(request.cacheKey) {
        mutableStateOf(TimelineFilmstripLoader.peek(request) == null)
    }
    val frames by produceState<List<ImageBitmap>>(
        initialValue = TimelineFilmstripLoader.peek(request) ?: emptyList(),
        key1 = request.cacheKey
    ) {
        isLoading = true
        value = TimelineFilmstripLoader.peek(request) ?: TimelineFilmstripLoader.load(request)
        isLoading = false
    }

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(cornerRadius))
            .background(CueColors.SurfaceMuted)
    ) {
        Crossfade(
            targetState = frames.isNotEmpty(),
            modifier = Modifier.fillMaxSize(),
            label = "filmstrip"
        ) { ready ->
            if (ready) {
                Row(modifier = Modifier.fillMaxSize()) {
                    frames.forEach { bmp ->
                        Image(
                            bitmap = bmp,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                        )
                    }
                }
            } else {
                VideoThumbnailBox(
                    thumbnailPath = clip.thumbnailPath,
                    modifier = Modifier.fillMaxSize(),
                    cornerRadius = cornerRadius
                )
            }
        }
        if (frames.size > 1) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val cellW = size.width / frames.size
                val stroke = 1.dp.toPx()
                for (i in 1 until frames.size) {
                    val x = cellW * i
                    drawLine(
                        color = Color(0x40000000),
                        start = Offset(x - stroke, 0f),
                        end = Offset(x - stroke, size.height),
                        strokeWidth = stroke
                    )
                }
            }
        }
        if (isLoading) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(3.dp)
                    .size(14.dp)
                    .clip(CircleShape)
                    .background(Color(0x66000000)),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(10.dp),
                    strokeWidth = 1.5.dp,
                    color = Color.White
                )
            }
        }
    }
}
