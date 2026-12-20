package com.cuelens.app.audio

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt

data class ExtractedAudioWav(
    val wavFile: File,
    val durationMs: Long,
    val sampleRate: Int,
    val rmsLevel: Float,
    val hasAudibleAudio: Boolean,
    val mono16kSamples: ShortArray = ShortArray(0)
)

/**
 * 从视频原片解码真实音轨（MediaExtractor + MediaCodec）并降采样为紧凑的 16kHz Mono 16-bit PCM WAV，
 * 以便直接上传至多模态音频接口或 Whisper ASR 逐句听写原话。
 */
object VideoAudioExtractor {

    const val TARGET_SAMPLE_RATE = 16_000
    private const val AUDIBLE_RMS_THRESHOLD = 120f

    fun extractClipAudioToWav(
        context: Context,
        filePath: String,
        trimStartMs: Long = 0L,
        trimEndMs: Long = 0L,
        maxDurationMs: Long = 120_000L
    ): ExtractedAudioWav? {
        val sourceFile = File(filePath)
        if (!sourceFile.exists() || sourceFile.length() == 0L) return null

        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(sourceFile.absolutePath)
            var audioTrackIdx = -1
            var audioFormat: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("audio/")) {
                    audioTrackIdx = i
                    audioFormat = fmt
                    break
                }
            }
            if (audioTrackIdx < 0 || audioFormat == null) return null

            extractor.selectTrack(audioTrackIdx)
            val mime = audioFormat.getString(MediaFormat.KEY_MIME).orEmpty()
            var sampleRate = audioFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE).coerceAtLeast(8_000)
            var channels = if (audioFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                audioFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
            } else {
                1
            }

            val safeStartMs = trimStartMs.coerceAtLeast(0L)
            val rawEndMs = if (trimEndMs > safeStartMs) trimEndMs else Long.MAX_VALUE / 2L
            val cappedEndMs = minOf(rawEndMs, safeStartMs + maxDurationMs.coerceAtLeast(1_000L))
            val startUs = safeStartMs * 1_000L
            val endUs = cappedEndMs * 1_000L

            if (safeStartMs > 0L) {
                extractor.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            }

            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(audioFormat, null, null, 0)
            codec.start()

            val maxInputShorts = ((maxDurationMs / 1000L) + 4L).toInt() * 48_000 * 2
            val collected = ShortListBuffer(initialCapacity = 65_536)
            val bufferInfo = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            var loopGuard = 0
            val maxIterations = 20_000

            while (!outputDone && loopGuard < maxIterations) {
                loopGuard++
                if (!inputDone) {
                    val inIdx = codec.dequeueInputBuffer(8_000L)
                    if (inIdx >= 0) {
                        val inBuf = codec.getInputBuffer(inIdx)
                        if (inBuf != null) {
                            val size = extractor.readSampleData(inBuf, 0)
                            val ptsUs = extractor.sampleTime
                            if (size < 0 || (ptsUs > endUs + 500_000L && endUs < Long.MAX_VALUE / 4L)) {
                                codec.queueInputBuffer(
                                    inIdx,
                                    0,
                                    0,
                                    0L,
                                    MediaCodec.BUFFER_FLAG_END_OF_STREAM
                                )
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
                        val ptsUs = bufferInfo.presentationTimeUs
                        if (outBuf != null && bufferInfo.size > 0 && ptsUs >= startUs - 50_000L && ptsUs <= endUs + 50_000L) {
                            outBuf.position(bufferInfo.offset)
                            outBuf.limit(bufferInfo.offset + bufferInfo.size)
                            val shortBuf = outBuf.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                            while (shortBuf.hasRemaining() && collected.size < maxInputShorts) {
                                collected.add(shortBuf.get())
                            }
                        }
                        codec.releaseOutputBuffer(outIdx, false)
                        if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            outputDone = true
                        } else if (ptsUs > endUs && endUs < Long.MAX_VALUE / 4L) {
                            outputDone = true
                        }
                    }
                }
            }

            if (collected.size == 0) return null

            val rawSamples = collected.toShortArray()
            val mono16k = resampleToMono16k(
                interleavedPcm = rawSamples,
                srcSampleRate = sampleRate,
                srcChannels = channels,
                targetSampleRate = TARGET_SAMPLE_RATE
            )
            if (mono16k.isEmpty()) return null

            val rms = computePcmRms(mono16k)
            val durationMs = ((mono16k.size * 1000L) / TARGET_SAMPLE_RATE).coerceAtLeast(1L)

            val outDir = File(context.cacheDir, "asr_wav").apply { if (!exists()) mkdirs() }
            val wavFile = File(outDir, "clip_${System.currentTimeMillis()}.wav")
            writeMonoPcmWav(mono16k, TARGET_SAMPLE_RATE, wavFile)

            return ExtractedAudioWav(
                wavFile = wavFile,
                durationMs = durationMs,
                sampleRate = TARGET_SAMPLE_RATE,
                rmsLevel = rms,
                hasAudibleAudio = rms >= AUDIBLE_RMS_THRESHOLD,
                mono16kSamples = mono16k
            )
        } catch (_: Exception) {
            return null
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
        }
    }

    /**
     * 纯 Kotlin 将多声道任意采样率 PCM 混音为单声道并线性插值重采样到目标采样率（默认 16kHz），可直接用于 JVM 单测。
     */
    fun resampleToMono16k(
        interleavedPcm: ShortArray,
        srcSampleRate: Int,
        srcChannels: Int,
        targetSampleRate: Int = TARGET_SAMPLE_RATE
    ): ShortArray {
        val safeChannels = srcChannels.coerceAtLeast(1)
        val safeSrcRate = srcSampleRate.coerceAtLeast(1)
        val safeTargetRate = targetSampleRate.coerceAtLeast(1)
        val frameCount = interleavedPcm.size / safeChannels
        if (frameCount <= 0) return ShortArray(0)

        val mono = FloatArray(frameCount)
        if (safeChannels == 1) {
            for (i in 0 until frameCount) {
                mono[i] = interleavedPcm[i].toFloat()
            }
        } else {
            for (i in 0 until frameCount) {
                var sum = 0f
                val base = i * safeChannels
                for (ch in 0 until safeChannels) {
                    sum += interleavedPcm[base + ch].toFloat()
                }
                mono[i] = sum / safeChannels
            }
        }

        if (safeSrcRate == safeTargetRate) {
            return ShortArray(frameCount) { idx ->
                mono[idx].toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
            }
        }

        val outLength = ((frameCount.toLong() * safeTargetRate) / safeSrcRate).toInt().coerceAtLeast(1)
        val ratio = safeSrcRate.toDouble() / safeTargetRate.toDouble()
        val out = ShortArray(outLength)
        for (i in 0 until outLength) {
            val srcPos = i * ratio
            val idx0 = srcPos.toInt().coerceIn(0, frameCount - 1)
            val idx1 = (idx0 + 1).coerceAtMost(frameCount - 1)
            val frac = (srcPos - idx0).toFloat()
            val sample = mono[idx0] + (mono[idx1] - mono[idx0]) * frac
            out[i] = sample.toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
        return out
    }

    /**
     * 纯 Kotlin 计算 16-bit PCM RMS 响度（可直接用于 JVM 单测）。
     */
    fun computePcmRms(samples: ShortArray): Float {
        if (samples.isEmpty()) return 0f
        var accSq = 0.0
        for (s in samples) {
            val d = s.toDouble()
            accSq += d * d
        }
        return sqrt(accSq / samples.size).toFloat()
    }

    /**
     * 纯 Kotlin 写入标准 44-byte RIFF/WAVE Mono 16-bit PCM WAV 文件。
     */
    fun writeMonoPcmWav(samples: ShortArray, sampleRate: Int, outFile: File) {
        outFile.parentFile?.let { if (!it.exists()) it.mkdirs() }
        val dataSize = samples.size * 2
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray(Charsets.US_ASCII))
            putInt(36 + dataSize)
            put("WAVE".toByteArray(Charsets.US_ASCII))
            put("fmt ".toByteArray(Charsets.US_ASCII))
            putInt(16)
            putShort(1)
            putShort(1)
            putInt(sampleRate)
            putInt(sampleRate * 2)
            putShort(2)
            putShort(16)
            put("data".toByteArray(Charsets.US_ASCII))
            putInt(dataSize)
        }.array()

        val pcmBuffer = ByteBuffer.allocate(dataSize).order(ByteOrder.LITTLE_ENDIAN)
        for (s in samples) {
            pcmBuffer.putShort(s)
        }
        FileOutputStream(outFile).use { fos ->
            fos.write(header)
            fos.write(pcmBuffer.array())
        }
    }

    private class ShortListBuffer(initialCapacity: Int = 4096) {
        private var data = ShortArray(initialCapacity.coerceAtLeast(256))
        var size: Int = 0
            private set

        fun add(value: Short) {
            if (size >= data.size) {
                val nextSize = (data.size * 2).coerceAtLeast(size + 1024)
                data = data.copyOf(nextSize)
            }
            data[size++] = value
        }

        fun toShortArray(): ShortArray = data.copyOf(size)
    }
}
