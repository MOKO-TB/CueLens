package com.cuelens.app.multicam

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.yield
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.ShortBuffer
import kotlin.coroutines.coroutineContext
import kotlin.math.floor
import kotlin.math.min

enum class MulticamAudioError(val displayName: String) {
    NONE("成功"),
    FILE_MISSING("文件不存在或为空"),
    NO_AUDIO_TRACK("未检测到可解码音轨"),
    TOO_SHORT("音轨过短（不足 100ms）"),
    DECODE_FAILED("音频解码失败")
}

/** 解码后的 16kHz 单声道 PCM（仅供本次对齐在内存中使用，不落盘、不上传）。 */
data class MulticamDecodedAudio(
    val samples16k: ShortArray,
    val truncated: Boolean,
    val decoderLabel: String
) {
    val durationMs: Long get() = samples16k.size * 1000L / MulticamAudioAligner.TARGET_SAMPLE_RATE
}

data class MulticamAudioDecodeResult(
    val audio: MulticamDecodedAudio?,
    val error: MulticamAudioError,
    val message: String
) {
    val isSuccess: Boolean get() = audio != null
}

/**
 * 多机位对齐 Android 音频解码适配层（流式解码，全程离线）：
 * - WAV（RIFF，16-bit PCM）按 4096 帧块读取；其他容器用 MediaExtractor + MediaCodec 逐输出缓冲解码；
 * - 逐块下混为单声道并经流式线性插值重采样到 16kHz，直接收集为 ShortArray（最长前 180 秒，约 5.8MB），
 *   不在内存中保留原始高采样率 PCM；
 * - 解码循环每轮检查协程取消并定期让出调度。
 * 纯算法部分全部在 [MulticamAudioAligner] 中，便于 JVM 单测；本类只负责取 PCM。
 */
object MulticamAudioExtractor {

    private const val TARGET_RATE = MulticamAudioAligner.TARGET_SAMPLE_RATE
    const val MIN_DECODED_MS = 100L

    suspend fun extractMono16k(
        file: File,
        maxDurationMs: Long = MulticamEngineInfo.MAX_ANALYZE_DURATION_MS
    ): MulticamAudioDecodeResult {
        if (!file.exists() || file.length() == 0L) {
            return MulticamAudioDecodeResult(null, MulticamAudioError.FILE_MISSING, "文件不存在或为空：${file.name}")
        }
        if (file.extension.equals("wav", ignoreCase = true)) {
            val wav = runCatching { decodeWav(file, maxDurationMs) }.getOrNull()
            if (wav != null && wav.audio != null) return wav
            if (wav != null && wav.error == MulticamAudioError.TOO_SHORT) return wav
        }
        return try {
            decodeWithMediaCodec(file, maxDurationMs)
        } catch (e: Exception) {
            MulticamAudioDecodeResult(null, MulticamAudioError.DECODE_FAILED, "音频解码失败：${e.message ?: "未知错误"}")
        }
    }

    // ------------------------------------------------------------------
    // WAV（16-bit PCM）
    // ------------------------------------------------------------------

    private suspend fun decodeWav(file: File, maxDurationMs: Long): MulticamAudioDecodeResult? {
        RandomAccessFile(file, "r").use { raf ->
            val len = raf.length()
            if (len < 44L) return null
            val head = ByteArray(12)
            raf.readFully(head)
            if (String(head, 0, 4, Charsets.US_ASCII) != "RIFF" || String(head, 8, 4, Charsets.US_ASCII) != "WAVE") return null
            var channels = 1
            var srcRate = 16_000
            var bits = 16
            var dataOffset = -1L
            var dataLen = 0L
            val chunkHead = ByteArray(8)
            while (raf.filePointer + 8 <= len) {
                raf.readFully(chunkHead)
                val id = String(chunkHead, 0, 4, Charsets.US_ASCII)
                val size = ByteBuffer.wrap(chunkHead, 4, 4).order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xFFFFFFFFL
                if (id == "fmt ") {
                    val fmt = ByteArray(min(size, 16L).toInt())
                    raf.readFully(fmt)
                    if (fmt.size >= 16) {
                        val bb = ByteBuffer.wrap(fmt).order(ByteOrder.LITTLE_ENDIAN)
                        val audioFormat = bb.getShort(0).toInt() and 0xFFFF
                        if (audioFormat != 1) return null // 非 PCM：交给 MediaExtractor
                        channels = (bb.getShort(2).toInt() and 0xFFFF).coerceAtLeast(1)
                        srcRate = bb.getInt(4).coerceAtLeast(8_000)
                        bits = (bb.getShort(14).toInt() and 0xFFFF).coerceAtLeast(8)
                    }
                    raf.seek(raf.filePointer + (size - fmt.size).coerceAtLeast(0L) + (size and 1L))
                } else if (id == "data") {
                    dataOffset = raf.filePointer
                    dataLen = size.coerceAtMost(len - dataOffset)
                    break
                } else {
                    raf.seek(raf.filePointer + size + (size and 1L))
                }
            }
            if (bits != 16 || dataOffset < 0L || dataLen < 2L) return null
            val frameBytes = 2 * channels
            val totalFrames = (dataLen / frameBytes).toInt()
            if (totalFrames <= 0) {
                return MulticamAudioDecodeResult(null, MulticamAudioError.TOO_SHORT, MulticamAudioError.TOO_SHORT.displayName)
            }
            val collector = Mono16kCollector(maxDurationMs)
            collector.updateFormat(srcRate, channels)
            raf.seek(dataOffset)
            val blockFrames = 4096
            val bytes = ByteArray(blockFrames * frameBytes)
            val mono = FloatArray(blockFrames)
            var remaining = totalFrames
            var blockIndex = 0
            while (remaining > 0 && !collector.limitReached) {
                coroutineContext.ensureActive()
                val frames = min(blockFrames, remaining)
                val want = frames * frameBytes
                var got = 0
                while (got < want) {
                    val r = raf.read(bytes, got, want - got)
                    if (r <= 0) break
                    got += r
                }
                val gotFrames = got / frameBytes
                if (gotFrames <= 0) break
                val bb = ByteBuffer.wrap(bytes, 0, gotFrames * frameBytes).order(ByteOrder.LITTLE_ENDIAN)
                for (f in 0 until gotFrames) {
                    var sum = 0f
                    for (c in 0 until channels) sum += bb.short / 32768f
                    mono[f] = sum / channels
                }
                collector.feedMono(mono, gotFrames)
                remaining -= gotFrames
                blockIndex++
                if (blockIndex % 8 == 0) yield()
            }
            return collector.buildResult("WAV 16-bit PCM")
        }
    }

    // ------------------------------------------------------------------
    // MediaExtractor + MediaCodec
    // ------------------------------------------------------------------

    private suspend fun decodeWithMediaCodec(file: File, maxDurationMs: Long): MulticamAudioDecodeResult {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(file.absolutePath)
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
            if (audioIdx < 0 || format == null) {
                return MulticamAudioDecodeResult(null, MulticamAudioError.NO_AUDIO_TRACK, "未检测到音轨（无声视频或文件不含音频流）")
            }
            extractor.selectTrack(audioIdx)
            val mime = format.getString(MediaFormat.KEY_MIME).orEmpty()
            var sampleRate = if (format.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                format.getInteger(MediaFormat.KEY_SAMPLE_RATE).coerceAtLeast(8_000)
            } else {
                16_000
            }
            var channels = if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                format.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
            } else {
                1
            }
            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(format, null, null, 0)
            codec.start()

            val collector = Mono16kCollector(maxDurationMs)
            collector.updateFormat(sampleRate, channels)
            val bufferInfo = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            var guard = 0
            val maxUs = maxDurationMs * 1_000L
            while (!outputDone && guard < 400_000) {
                guard++
                coroutineContext.ensureActive()
                if (guard % 64 == 0) yield()
                if (!inputDone) {
                    val inIdx = codec.dequeueInputBuffer(8_000L)
                    if (inIdx >= 0) {
                        val inBuf = codec.getInputBuffer(inIdx)
                        if (inBuf != null) {
                            val size = extractor.readSampleData(inBuf, 0)
                            val ptsUs = extractor.sampleTime
                            if (size < 0 || ptsUs > maxUs || collector.limitReached) {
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
                        collector.updateFormat(sampleRate, channels)
                    }
                    outIdx >= 0 -> {
                        val outBuf = codec.getOutputBuffer(outIdx)
                        if (outBuf != null && bufferInfo.size > 0) {
                            outBuf.position(bufferInfo.offset)
                            outBuf.limit(bufferInfo.offset + bufferInfo.size)
                            collector.feedInterleaved(outBuf.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer())
                        }
                        codec.releaseOutputBuffer(outIdx, false)
                        if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            outputDone = true
                        }
                    }
                }
            }
            val label = "MediaCodec ${mime.substringAfter('/').uppercase()}"
            return collector.buildResult(label)
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
        }
    }

    // ------------------------------------------------------------------
    // 流式下混 + 线性插值重采样到 16kHz + 收集
    // ------------------------------------------------------------------

    private class Mono16kCollector(maxDurationMs: Long) {
        private val maxSamples: Int = ((maxDurationMs.coerceAtLeast(1L) * TARGET_RATE) / 1000L)
            .coerceAtMost(Int.MAX_VALUE.toLong() - 16L).toInt()
        private var data = ShortArray(min(maxSamples, TARGET_RATE * 20))
        private var size = 0
        var limitReached: Boolean = false
            private set

        private var channels = 1
        private var step = 1.0
        private var blockStart = 0L
        private var nextOut = 0L
        private var monoScratch = FloatArray(4096)

        fun updateFormat(sampleRate: Int, channelCount: Int) {
            val safeRate = sampleRate.coerceAtLeast(8_000)
            val safeCh = channelCount.coerceAtLeast(1)
            if (safeCh != channels || safeRate.toDouble() / TARGET_RATE != step) {
                channels = safeCh
                step = safeRate.toDouble() / TARGET_RATE.toDouble()
                // 格式变化（通常发生在首个输出缓冲之前）：在新格式流上从 0 重新对齐
                blockStart = 0L
                nextOut = 0L
            }
        }

        fun feedInterleaved(shorts: ShortBuffer) {
            val ch = channels
            val frames = shorts.remaining() / ch
            if (frames <= 0) return
            if (monoScratch.size < frames) monoScratch = FloatArray(frames)
            for (f in 0 until frames) {
                var sum = 0f
                for (c in 0 until ch) sum += shorts.get() / 32768f
                monoScratch[f] = sum / ch
            }
            feedMono(monoScratch, frames)
        }

        fun feedMono(mono: FloatArray, frames: Int) {
            if (frames <= 0 || limitReached) return
            val blockEnd = blockStart + frames
            while (true) {
                val srcPos = nextOut * step
                val i0 = floor(srcPos).toLong()
                if (i0 + 1 >= blockEnd) break
                if (i0 < blockStart) {
                    nextOut++
                    continue
                }
                val frac = (srcPos - i0).toFloat()
                val a = mono[(i0 - blockStart).toInt()]
                val b = mono[(i0 - blockStart + 1).toInt()]
                val v = a + (b - a) * frac
                append((v * 32768f).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort())
                nextOut++
                if (size >= maxSamples) {
                    limitReached = true
                    break
                }
            }
            blockStart = blockEnd
        }

        private fun append(s: Short) {
            if (size >= data.size) {
                val nextCap = min(maxSamples.toLong(), (data.size.toLong() * 2L).coerceAtLeast(size + 16_000L)).toInt()
                if (nextCap <= size) {
                    limitReached = true
                    return
                }
                data = data.copyOf(nextCap)
            }
            data[size++] = s
        }

        fun buildResult(decoderLabel: String): MulticamAudioDecodeResult {
            val minSamples = (MIN_DECODED_MS * TARGET_RATE / 1000L).toInt()
            if (size < minSamples) {
                return MulticamAudioDecodeResult(
                    null,
                    MulticamAudioError.TOO_SHORT,
                    "音轨过短（解码得到 ${size * 1000L / TARGET_RATE}ms，至少需要 ${MIN_DECODED_MS}ms）"
                )
            }
            return MulticamAudioDecodeResult(
                MulticamDecodedAudio(
                    samples16k = data.copyOf(size),
                    truncated = limitReached,
                    decoderLabel = decoderLabel
                ),
                MulticamAudioError.NONE,
                "已解码 ${size * 1000L / TARGET_RATE}ms（16kHz 单声道，$decoderLabel${if (limitReached) "，仅前 180 秒" else ""}）"
            )
        }
    }
}
