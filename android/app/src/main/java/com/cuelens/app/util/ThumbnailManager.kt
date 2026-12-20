package com.cuelens.app.util

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.media.MediaMetadataRetriever
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.cuelens.app.edge.EdgeFrameAnalyzer
import com.cuelens.app.model.FrameMetrics
import com.cuelens.app.ui.theme.CueColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

/**
 * 本地视频缩略图生成、内存缓存与导入视频端侧 CV 评分工具。
 */
object ThumbnailManager {
    private val bitmapCache = LruCache<String, ImageBitmap>(48)

    fun generateThumbnail(context: Context, videoPath: String): String? {
        val videoFile = File(videoPath)
        if (!videoFile.exists()) return null

        val thumbsDir = File(context.filesDir, "thumbs").apply { if (!exists()) mkdirs() }
        val thumbFile = File(thumbsDir, "thumb_${videoFile.nameWithoutExtension}.jpg")

        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(videoPath)
            val raw = retriever.getFrameAtTime(300_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: retriever.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: return null

            val targetW = 480
            val targetH = ((raw.height.toFloat() / raw.width.coerceAtLeast(1)) * targetW)
                .toInt()
                .coerceAtLeast(270)
            val scaled = Bitmap.createScaledBitmap(raw, targetW, targetH, true)
            FileOutputStream(thumbFile).use { fos ->
                scaled.compress(Bitmap.CompressFormat.JPEG, 82, fos)
            }
            if (scaled !== raw) scaled.recycle()
            raw.recycle()
            thumbFile.absolutePath
        } catch (_: Exception) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    /**
     * 为从系统相册导入的外部视频读取真实时长与抽帧端侧 CV 评分。
     */
    fun extractFrameMetricsFromVideo(videoPath: String): Pair<Long, FrameMetrics> {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(videoPath)
            val durMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()
                ?.coerceAtLeast(1000L) ?: 3000L
            val frame = retriever.getFrameAtTime(
                (durMs * 500L).coerceAtMost(1_500_000L),
                MediaMetadataRetriever.OPTION_CLOSEST_SYNC
            )
            if (frame == null) {
                return durMs to FrameMetrics(
                    sharpnessScore = 72,
                    exposureScore = 74,
                    stabilityScore = 78,
                    inferredShotType = com.cuelens.app.model.ShotType.MEDIUM,
                    inferenceTimeMs = 0f,
                    engineTag = "导入视频基线评估"
                )
            }
            val w = EdgeFrameAnalyzer.SAMPLE_W
            val h = EdgeFrameAnalyzer.SAMPLE_H
            val small = Bitmap.createScaledBitmap(frame, w, h, true)
            val luma = ByteArray(w * h)
            for (y in 0 until h) {
                for (x in 0 until w) {
                    val px = small.getPixel(x, y)
                    val yVal = (0.299f * Color.red(px) + 0.587f * Color.green(px) + 0.114f * Color.blue(px))
                        .toInt()
                        .coerceIn(0, 255)
                    luma[y * w + x] = yVal.toByte()
                }
            }
            if (small !== frame) small.recycle()
            frame.recycle()

            val startNs = System.nanoTime()
            val metrics = EdgeFrameAnalyzer.extractMetricsFromLuma(
                lumaData = luma,
                width = w,
                height = h,
                previousLuma = null,
                engineTag = FrameMetrics.ENGINE_CV_V1
            )
            val elapsedMs = ((System.nanoTime() - startNs) / 1_000_000f)
            durMs to metrics.copy(inferenceTimeMs = elapsedMs)
        } catch (_: Exception) {
            3000L to FrameMetrics.empty()
        } finally {
            runCatching { retriever.release() }
        }
    }

    suspend fun loadThumbnailBitmap(path: String): ImageBitmap? {
        if (path.isBlank()) return null
        bitmapCache.get(path)?.let { return it }
        return withContext(Dispatchers.IO) {
            val file = File(path)
            if (!file.exists()) return@withContext null
            val bmp = BitmapFactory.decodeFile(path)?.asImageBitmap() ?: return@withContext null
            bitmapCache.put(path, bmp)
            bmp
        }
    }
}

@Composable
fun VideoThumbnailBox(
    thumbnailPath: String,
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 16.dp
) {
    val imageBitmap by produceState<ImageBitmap?>(initialValue = null, key1 = thumbnailPath) {
        value = ThumbnailManager.loadThumbnailBitmap(thumbnailPath)
    }

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(cornerRadius))
            .background(CueColors.SurfaceMuted),
        contentAlignment = Alignment.Center
    ) {
        val bmp = imageBitmap
        if (bmp != null) {
            Image(
                bitmap = bmp,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Icon(
                imageVector = Icons.Outlined.Movie,
                contentDescription = null,
                tint = CueColors.InkMuted,
                modifier = Modifier.size(28.dp)
            )
        }
    }
}
