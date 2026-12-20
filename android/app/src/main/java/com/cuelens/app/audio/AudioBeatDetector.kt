package com.cuelens.app.audio

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import org.json.JSONArray
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * 端侧音频波形提取与鼓点/BPM 检测器（纯 Kotlin + MediaCodec 离线分析，零外部音频依赖）。
 */
object AudioBeatDetector {

    fun decodeAudioFileToMonoFloat(
        file: File,
        targetRate: Int = 22_050,
        maxDurationMs: Long = 180_000L
    ): FloatArray {
        if (!file.exists() || file.length() == 0L) return FloatArray(0)
        // 快速路径：标准 RIFF/WAV
        if (file.extension.equals("wav", ignoreCase = true)) {
            val wav = decodeWavFileToMonoFloat(file, targetRate, maxDurationMs)
            if (wav.isNotEmpty()) return wav
        }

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
                for (c in 0 until channels) {
                    sum += pcmList[base + c] / 32768f
                }
                mono[i] = sum / channels
            }
            return resampleMono(mono, sampleRate, targetRate)
        } catch (_: Exception) {
            return FloatArray(0)
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
        }
    }

    fun extractWaveformBars(file: File, barCount: Int = 40): List<Float> {
        val safeBars = barCount.coerceIn(8, 120)
        val mono = decodeAudioFileToMonoFloat(file, targetRate = 11_025, maxDurationMs = 90_000L)
        if (mono.size < safeBars) {
            return List(safeBars) { 0.14f }
        }
        val bucketSize = (mono.size / safeBars).coerceAtLeast(1)
        val raw = FloatArray(safeBars)
        var peak = 0.001f
        for (b in 0 until safeBars) {
            val start = b * bucketSize
            val end = minOf(mono.size, start + bucketSize)
            var sq = 0.0
            for (i in start until end) {
                val v = mono[i].toDouble()
                sq += v * v
            }
            val rms = sqrt(sq / (end - start).coerceAtLeast(1)).toFloat()
            raw[b] = rms
            if (rms > peak) peak = rms
        }
        return raw.map { v -> (v / peak).coerceIn(0.10f, 1.0f) }
    }

    /**
     * 基于短时能量通量 (Energy-Flux Onset Detection) 的纯 Kotlin 鼓点与 BPM 检测器。
     */
    fun detectBeatsAndBpm(samples: FloatArray, sampleRate: Int): Pair<Int, List<Long>> {
        if (samples.size < sampleRate / 2 || sampleRate <= 0) return 100 to emptyList()
        val hopSamples = (sampleRate * 0.023f).roundToInt().coerceAtLeast(64) // ~23ms
        val frameCount = samples.size / hopSamples
        if (frameCount < 8) return 100 to emptyList()

        val energies = FloatArray(frameCount)
        for (f in 0 until frameCount) {
            val base = f * hopSamples
            var sq = 0.0
            for (k in 0 until hopSamples) {
                val s = samples[base + k].toDouble()
                sq += s * s
            }
            energies[f] = sqrt(sq / hopSamples).toFloat()
        }

        val flux = FloatArray(frameCount)
        for (f in 1 until frameCount) {
            val diff = energies[f] - energies[f - 1]
            flux[f] = if (diff > 0f) diff else 0f
        }

        val beatsMs = mutableListOf<Long>()
        val halfWin = 10
        val minGapMs = 260L
        var lastBeatMs = -minGapMs
        for (f in 1 until frameCount - 1) {
            val wStart = maxOf(0, f - halfWin)
            val wEnd = minOf(frameCount - 1, f + halfWin)
            var sum = 0f
            for (j in wStart..wEnd) sum += flux[j]
            val localAvg = sum / (wEnd - wStart + 1)
            val threshold = maxOf(localAvg * 1.45f, 0.012f)
            val isPeak = flux[f] >= threshold && flux[f] >= flux[f - 1] && flux[f] > flux[f + 1]
            if (isPeak) {
                val tMs = (f.toLong() * hopSamples * 1000L) / sampleRate
                if (tMs - lastBeatMs >= minGapMs) {
                    beatsMs.add(tMs)
                    lastBeatMs = tMs
                }
            }
        }

        val bpm = if (beatsMs.size >= 3) {
            val intervals = ArrayList<Long>(beatsMs.size - 1)
            for (i in 1 until beatsMs.size) {
                val dt = beatsMs[i] - beatsMs[i - 1]
                if (dt in 330L..1200L) intervals.add(dt)
            }
            if (intervals.isNotEmpty()) {
                intervals.sort()
                val medianDt = intervals[intervals.size / 2].coerceAtLeast(330L)
                (60_000f / medianDt).roundToInt().coerceIn(60, 175)
            } else 100
        } else 100

        return bpm to beatsMs
    }

    fun encodeFloatListJson(values: List<Float>): String {
        val arr = JSONArray()
        values.forEach { arr.put((it * 100f).roundToInt() / 100f) }
        return arr.toString()
    }

    fun decodeFloatListJson(raw: String): List<Float> {
        if (raw.isBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            List(arr.length()) { i -> arr.optDouble(i, 0.15).toFloat().coerceIn(0.05f, 1f) }
        }.getOrDefault(emptyList())
    }

    fun encodeLongListJson(values: List<Long>): String {
        val arr = JSONArray()
        values.forEach { arr.put(it) }
        return arr.toString()
    }

    fun decodeLongListJson(raw: String): List<Long> {
        if (raw.isBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            List(arr.length()) { i -> arr.optLong(i, 0L) }
        }.getOrDefault(emptyList())
    }

    private fun decodeWavFileToMonoFloat(file: File, targetRate: Int, maxDurationMs: Long): FloatArray {
        val bytes = runCatching { FileInputStream(file).use { it.readBytes() } }.getOrNull() ?: return FloatArray(0)
        if (bytes.size < 44) return FloatArray(0)
        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        var channels = 1
        var srcRate = targetRate
        var bits = 16
        var dataOffset = 44
        var dataLen = bytes.size - 44

        var pos = 12
        while (pos + 8 <= bytes.size) {
            val id = String(bytes, pos, 4, Charsets.US_ASCII)
            val size = bb.getInt(pos + 4).coerceAtLeast(0)
            if (id == "fmt " && pos + 24 <= bytes.size) {
                channels = bb.getShort(pos + 10).toInt().coerceAtLeast(1)
                srcRate = bb.getInt(pos + 12).coerceAtLeast(8000)
                bits = bb.getShort(pos + 22).toInt().coerceAtLeast(8)
            } else if (id == "data") {
                dataOffset = pos + 8
                dataLen = size.coerceAtMost(bytes.size - dataOffset)
                break
            }
            pos += 8 + size + (size and 1)
        }
        if (bits != 16 || dataLen < 2) return FloatArray(0)
        val frameBytes = 2 * channels
        val maxFrames = ((maxDurationMs * srcRate) / 1000L).toInt().coerceAtLeast(1)
        val frames = minOf(dataLen / frameBytes, maxFrames)
        if (frames <= 0) return FloatArray(0)
        val mono = FloatArray(frames)
        for (i in 0 until frames) {
            var sum = 0f
            val base = dataOffset + i * frameBytes
            for (c in 0 until channels) {
                sum += bb.getShort(base + c * 2) / 32768f
            }
            mono[i] = sum / channels
        }
        return resampleMono(mono, srcRate, targetRate)
    }

    private fun resampleMono(mono: FloatArray, srcRate: Int, targetRate: Int): FloatArray {
        if (mono.isEmpty() || srcRate == targetRate) return mono
        val dstFrames = ((mono.size.toLong() * targetRate) / srcRate).toInt().coerceAtLeast(1)
        val out = FloatArray(dstFrames)
        val ratio = mono.size.toFloat() / dstFrames
        for (i in 0 until dstFrames) {
            val idx = (i * ratio).toInt().coerceIn(0, mono.size - 1)
            out[i] = mono[idx]
        }
        return out
    }
}
