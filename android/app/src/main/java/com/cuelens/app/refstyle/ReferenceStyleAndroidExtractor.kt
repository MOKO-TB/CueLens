package com.cuelens.app.refstyle

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.Base64
import com.cuelens.app.audio.AudioBeatDetector
import java.io.ByteArrayOutputStream
import java.nio.ByteOrder

/**
 * 参考片 Android 侧抽取器：直接从用户选中的 Uri 流式抽帧 / 解码音轨，
 * 全程仅在内存中计算统计量，不把参考片画面 / 音频拷贝进项目或素材库。
 *
 * 抽帧：MediaMetadataRetriever 均匀采样（≤ 240 帧，64×36 缩放）→ 纯 Kotlin 帧统计；
 * 音轨：MediaExtractor + MediaCodec 解码单声道 PCM → 复用 AudioBeatDetector 鼓点 / BPM 检测。
 */
object ReferenceStyleAndroidExtractor {

    private const val SAMPLE_W = 64
    private const val SAMPLE_H = 36
    private const val MAX_SAMPLES = 240
    private const val MAX_ANALYZE_MS = 180_000L
    private const val MIN_INTERVAL_MS = 250L
    private const val KEYFRAME_LONG_EDGE = 384

    data class Extraction(
        val durationMs: Long,
        val samples: List<RefFrameSample>,
        val audio: ReferenceAudioStats,
        /** 低带宽关键帧 JPEG Base64（仅供可选云端 VLM 分析，不落盘）。 */
        val keyframeJpegs: List<String>
    )

    /**
     * 解析参考片。任何一步失败都如实降级：抽帧失败返回空样本；无音轨 / 解码失败返回 hasAudio=false。
     * [onProgress] 在后台线程回调，用于界面进度提示。
     */
    fun extract(
        context: Context,
        uri: Uri,
        wantKeyframes: Boolean,
        onProgress: (String) -> Unit = {}
    ): Extraction {
        val retriever = MediaMetadataRetriever()
        val samples = mutableListOf<RefFrameSample>()
        var durationMs = 0L
        try {
            retriever.setDataSource(context, uri)
            durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()?.coerceIn(0L, MAX_ANALYZE_MS) ?: 0L
            if (durationMs <= 0L) return Extraction(0L, emptyList(), noAudio(), emptyList())

            val interval = (durationMs / MAX_SAMPLES).coerceAtLeast(MIN_INTERVAL_MS)
            val count = ((durationMs / interval).toInt()).coerceIn(2, MAX_SAMPLES)
            var prevLuma: FloatArray? = null
            for (i in 0 until count) {
                val timeMs = (i * interval + interval / 2).coerceAtMost(durationMs - 1)
                val frame = retriever.getFrameAtTime(timeMs * 1000L, MediaMetadataRetriever.OPTION_CLOSEST)
                    ?: continue
                val small = Bitmap.createScaledBitmap(frame, SAMPLE_W, SAMPLE_H, true)
                val pixels = IntArray(SAMPLE_W * SAMPLE_H)
                small.getPixels(pixels, 0, SAMPLE_W, 0, 0, SAMPLE_W, SAMPLE_H)
                if (small !== frame) small.recycle()
                frame.recycle()
                val (sample, luma) = ReferenceStyleAnalyzer.frameSampleFromPixels(timeMs, pixels, SAMPLE_W, SAMPLE_H, prevLuma)
                prevLuma = luma
                samples.add(sample)
                if (i % 24 == 0) onProgress("抽帧分析中… ${i + 1}/$count 帧（仅统计，不复制画面）")
            }

            val keyframes = if (wantKeyframes) extractKeyframes(retriever, durationMs) else emptyList()
            onProgress("音轨节拍分析中…")
            val audio = analyzeAudio(context, uri, durationMs)
            return Extraction(durationMs, samples, audio, keyframes)
        } catch (_: Exception) {
            return Extraction(durationMs, samples, noAudio(), emptyList())
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun noAudio() = ReferenceAudioStats(hasAudio = false, bpm = 0, beatsPerMinute = 0f, beatCount = 0)

    /** 3 张低带宽关键帧（20% / 50% / 80% 时刻，长边 384px JPEG）。 */
    private fun extractKeyframes(retriever: MediaMetadataRetriever, durationMs: Long): List<String> {
        val out = mutableListOf<String>()
        listOf(0.2f, 0.5f, 0.8f).forEach { ratio ->
            runCatching {
                val frame = retriever.getFrameAtTime((durationMs * ratio).toLong() * 1000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                    ?: return@forEach
                val scale = KEYFRAME_LONG_EDGE.toFloat() / maxOf(frame.width, frame.height).coerceAtLeast(1)
                val w = (frame.width * scale).toInt().coerceAtLeast(1)
                val h = (frame.height * scale).toInt().coerceAtLeast(1)
                val small = Bitmap.createScaledBitmap(frame, w, h, true)
                val bos = ByteArrayOutputStream()
                small.compress(Bitmap.CompressFormat.JPEG, 70, bos)
                if (small !== frame) small.recycle()
                frame.recycle()
                out.add(Base64.encodeToString(bos.toByteArray(), Base64.NO_WRAP))
            }
        }
        return out
    }

    /** 从 Uri 解码音轨并检测 BPM / 节拍密度（复用端侧 AudioBeatDetector 的纯 Kotlin 检测）。 */
    private fun analyzeAudio(context: Context, uri: Uri, durationMs: Long): ReferenceAudioStats {
        val mono = decodeUriAudioToMonoFloat(context, uri, targetRate = 22_050, maxDurationMs = durationMs)
        if (mono.isEmpty()) return noAudio()
        val (bpm, beats) = AudioBeatDetector.detectBeatsAndBpm(mono, 22_050)
        val density = if (durationMs > 0) beats.size * 60_000f / durationMs else 0f
        return ReferenceAudioStats(
            hasAudio = true,
            bpm = if (beats.size >= 3) bpm else 0,
            beatsPerMinute = density,
            beatCount = beats.size
        )
    }

    /**
     * MediaExtractor + MediaCodec 流式解码 Uri 音轨为单声道 Float PCM（仅内存，不落盘）。
     * 与 AudioBeatDetector.decodeAudioFileToMonoFloat 同一解码口径：
     * 必须在 INFO_OUTPUT_FORMAT_CHANGED 后读取真实采样率与声道数。
     */
    private fun decodeUriAudioToMonoFloat(
        context: Context,
        uri: Uri,
        targetRate: Int,
        maxDurationMs: Long
    ): FloatArray {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(context, uri, null)
            var audioIdx = -1
            var format: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("audio/")) {
                    audioIdx = i
                    format = fmt
                    break
                }
            }
            if (audioIdx < 0 || format == null) return FloatArray(0)
            extractor.selectTrack(audioIdx)
            val mime = format.getString(MediaFormat.KEY_MIME).orEmpty()
            var sampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE).coerceAtLeast(8_000)
            var channels = if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                format.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
            } else 1

            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(format, null, null, 0)
            codec.start()

            val maxSamples = ((maxDurationMs / 1000L) + 2L).toInt() * 48_000 * 2
            val pcmList = ArrayList<Short>(32_768)
            val bufferInfo = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            var guard = 0
            val maxUs = maxDurationMs * 1_000L
            while (!outputDone && guard < 24_000) {
                guard++
                if (!inputDone) {
                    val inIdx = codec.dequeueInputBuffer(8_000L)
                    if (inIdx >= 0) {
                        val inBuf = codec.getInputBuffer(inIdx)
                        if (inBuf != null) {
                            val size = extractor.readSampleData(inBuf, 0)
                            val ptsUs = extractor.sampleTime
                            if (size < 0 || ptsUs > maxUs) {
                                codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                codec.queueInputBuffer(inIdx, 0, size, ptsUs, 0)
                                extractor.advance()
                            }
                        }
                    }
                }
                val outIdx = codec.dequeueOutputBuffer(bufferInfo, 8_000L)
                when {
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val outFmt = codec.outputFormat
                        if (outFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                            sampleRate = outFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE).coerceAtLeast(8_000)
                        }
                        if (outFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                            channels = outFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
                        }
                    }
                    outIdx >= 0 -> {
                        val outBuf = codec.getOutputBuffer(outIdx)
                        if (outBuf != null && bufferInfo.size > 0) {
                            outBuf.position(bufferInfo.offset)
                            outBuf.limit(bufferInfo.offset + bufferInfo.size)
                            val sb = outBuf.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                            while (sb.hasRemaining() && pcmList.size < maxSamples) {
                                pcmList.add(sb.get())
                            }
                        }
                        codec.releaseOutputBuffer(outIdx, false)
                        if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            outputDone = true
                        }
                    }
                }
            }
            if (pcmList.isEmpty()) return FloatArray(0)
            val frameCount = pcmList.size / channels
            if (frameCount <= 0) return FloatArray(0)
            val mono = FloatArray(frameCount)
            for (i in 0 until frameCount) {
                var sum = 0f
                val base = i * channels
                for (c in 0 until channels) sum += pcmList[base + c] / 32768f
                mono[i] = sum / channels
            }
            if (sampleRate == targetRate) return mono
            val dstFrames = ((mono.size.toLong() * targetRate) / sampleRate).toInt().coerceAtLeast(1)
            val out = FloatArray(dstFrames)
            val ratio = mono.size.toFloat() / dstFrames
            for (i in 0 until dstFrames) {
                out[i] = mono[(i * ratio).toInt().coerceIn(0, mono.size - 1)]
            }
            return out
        } catch (_: Exception) {
            return FloatArray(0)
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
        }
    }
}
