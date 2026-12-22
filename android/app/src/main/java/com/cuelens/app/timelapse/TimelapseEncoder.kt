package com.cuelens.app.timelapse

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import com.cuelens.app.cloud.DemoMuxerLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

/**
 * 定格动画 / 移动延时拍本地帧落盘与 MP4 编码器（复用 H.264 Surface MediaCodec + MediaMuxer，纯端侧）。
 */
object TimelapseEncoder {
    private const val BITRATE = 2_800_000
    private const val MAX_DIM = 1280

    suspend fun saveFrameJpeg(dir: File, index: Int, bitmap: Bitmap): File? = withContext(Dispatchers.IO) {
        if (bitmap.isRecycled) return@withContext null
        runCatching {
            dir.mkdirs()
            val out = File(dir, String.format("frame_%04d.jpg", index))
            FileOutputStream(out).use { fos ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, 88, fos)
            }
            out
        }.getOrNull()
    }

    fun clearFrames(dir: File) {
        runCatching {
            if (dir.exists()) dir.listFiles()?.forEach { it.delete() }
        }
    }

    /**
     * 将已抓取的 JPEG 帧序列编码为标准 H.264 MP4，返回 `(outputFile, durationMs)`。
     */
    suspend fun encodeFramesToMp4(
        frameFiles: List<File>,
        outFile: File,
        fps: Int
    ): Pair<File, Long>? = withContext(Dispatchers.IO) {
        val valid = frameFiles.filter { it.exists() && it.length() > 0L }
        if (valid.isEmpty()) return@withContext null

        val firstOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(valid.first().absolutePath, firstOpts)
        val rawW = firstOpts.outWidth.coerceAtLeast(320)
        val rawH = firstOpts.outHeight.coerceAtLeast(240)
        val scale = (MAX_DIM.toFloat() / maxOf(rawW, rawH)).coerceAtMost(1f)
        // H.264 编码要求宽高为偶数
        val width = (((rawW * scale).toInt() / 2) * 2).coerceAtLeast(320)
        val height = (((rawH * scale).toInt() / 2) * 2).coerceAtLeast(240)
        val safeFps = fps.coerceIn(4, 30)

        outFile.parentFile?.mkdirs()
        if (outFile.exists()) outFile.delete()

        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, BITRATE)
            setInteger(MediaFormat.KEY_FRAME_RATE, safeFps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        }
        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        val muxer = MediaMuxer(outFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var trackIndex = -1
        val lifecycle = DemoMuxerLifecycle()
        val info = MediaCodec.BufferInfo()
        val onTrack: (Int) -> Unit = { idx ->
            trackIndex = idx
            if (lifecycle.attachTrack(idx)) muxer.start()
        }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        val dstRect = Rect(0, 0, width, height)

        try {
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            val surface = codec.createInputSurface()
            codec.start()

            for (file in valid) {
                val bmp = BitmapFactory.decodeFile(file.absolutePath) ?: continue
                try {
                    val canvas = surface.lockCanvas(null)
                    canvas.drawColor(Color.BLACK)
                    canvas.drawBitmap(bmp, null, dstRect, paint)
                    surface.unlockCanvasAndPost(canvas)
                    drainEncoder(codec, muxer, info, trackIndex, onTrack, endOfStream = false)
                } finally {
                    if (!bmp.isRecycled) bmp.recycle()
                }
            }
            codec.signalEndOfInputStream()
            drainEncoder(codec, muxer, info, trackIndex, onTrack, endOfStream = true)
            val durMs = TimelapseCalculator.estimateOutputDurationMs(valid.size, safeFps).coerceAtLeast(1_000L)
            if (outFile.exists() && outFile.length() > 0L) outFile to durMs else null
        } catch (_: Throwable) {
            runCatching { outFile.delete() }
            null
        } finally {
            runCatching { codec.stop() }
            runCatching { codec.release() }
            if (lifecycle.isStarted) runCatching { muxer.stop() }
            runCatching { muxer.release() }
        }
    }

    private fun drainEncoder(
        codec: MediaCodec,
        muxer: MediaMuxer,
        bufferInfo: MediaCodec.BufferInfo,
        trackIndex: Int,
        onTrackStarted: (Int) -> Unit,
        endOfStream: Boolean
    ) {
        var currentTrack = trackIndex
        while (true) {
            val outIndex = codec.dequeueOutputBuffer(bufferInfo, if (endOfStream) 10_000L else 0L)
            when {
                outIndex == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                    if (!endOfStream) break
                }
                outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    if (currentTrack < 0) {
                        currentTrack = muxer.addTrack(codec.outputFormat)
                        onTrackStarted(currentTrack)
                    }
                }
                outIndex >= 0 -> {
                    val buf = codec.getOutputBuffer(outIndex)
                    if (buf != null && bufferInfo.size > 0 && currentTrack >= 0) {
                        if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                            buf.position(bufferInfo.offset)
                            buf.limit(bufferInfo.offset + bufferInfo.size)
                            muxer.writeSampleData(currentTrack, buf, bufferInfo)
                        }
                    }
                    codec.releaseOutputBuffer(outIndex, false)
                    if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break
                }
            }
        }
    }
}
