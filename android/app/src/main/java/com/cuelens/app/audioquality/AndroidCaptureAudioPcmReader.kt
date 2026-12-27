package com.cuelens.app.audioquality

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * P05 收音质量提示 · Android 侧音轨读取器。
 *
 * 只读打开录制完成且已关闭的素材文件，用 MediaExtractor + MediaCodec 解码音轨，保留原始声道数与采样率，
 * 最多读取前 [maxDurationMs] 毫秒的 16-bit 交错 PCM（默认 30 秒，显式截断并记录）。
 * - 不修改源文件，不写数据库 / 偏好，不联网，不上传；
 * - 无音轨返回 [AudioPcmReadResult.NoAudioTrack]，解码失败返回 [AudioPcmReadResult.Failed]，不抛出到调用方；
 * - 每轮解码循环检查 [isCancelled]，被取消立即释放解码器并返回 [AudioPcmReadResult.Cancelled]；
 * - 不占用 / 改变麦克风或口令监听。
 */
class AndroidCaptureAudioPcmReader : CaptureAudioPcmSource {

    override fun readBounded(
        filePath: String,
        maxDurationMs: Long,
        isCancelled: () -> Boolean
    ): AudioPcmReadResult {
        val sourceFile = File(filePath)
        if (!sourceFile.exists() || sourceFile.length() == 0L) {
            return AudioPcmReadResult.Failed("素材文件不存在或为空")
        }
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(sourceFile.absolutePath)
            var audioTrackIdx = -1
            var audioFormat: MediaFormat? = null
            var sourceDurationMs = 0L
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                if (fmt.containsKey(MediaFormat.KEY_DURATION)) {
                    val durationUs = runCatching { fmt.getLong(MediaFormat.KEY_DURATION) }.getOrDefault(0L)
                    val durationMs = (durationUs / 1000L).coerceAtLeast(0L)
                    if (durationMs > sourceDurationMs) sourceDurationMs = durationMs
                }
                val mime = fmt.getString(MediaFormat.KEY_MIME).orEmpty()
                if (audioTrackIdx < 0 && mime.startsWith("audio/")) {
                    audioTrackIdx = i
                    audioFormat = fmt
                }
            }
            if (audioTrackIdx < 0 || audioFormat == null) {
                return AudioPcmReadResult.NoAudioTrack(sourceDurationMs)
            }
            if (pcmEncodingOf(audioFormat)?.let { it != AudioFormat.ENCODING_PCM_16BIT } == true) {
                return AudioPcmReadResult.Failed("不支持的音轨 PCM 编码")
            }

            extractor.selectTrack(audioTrackIdx)
            val mime = audioFormat.getString(MediaFormat.KEY_MIME).orEmpty()
            var sampleRate = runCatching {
                audioFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            }.getOrDefault(48_000).coerceAtLeast(8_000)
            var channels = if (audioFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                runCatching { audioFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT) }.getOrDefault(1).coerceAtLeast(1)
            } else {
                1
            }

            val capMs = maxDurationMs.coerceAtLeast(1_000L)
            val endUs = capMs * 1000L

            val decoder = MediaCodec.createDecoderByType(mime)
            codec = decoder
            decoder.configure(audioFormat, null, null, 0)
            decoder.start()

            val collected = ShortListBuffer(initialCapacity = 65_536)
            val bufferInfo = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            var reachedCap = false
            var loopGuard = 0
            val maxIterations = 40_000

            while (!outputDone && loopGuard < maxIterations) {
                loopGuard++
                if (isCancelled()) return AudioPcmReadResult.Cancelled

                if (!inputDone) {
                    val inIdx = decoder.dequeueInputBuffer(8_000L)
                    if (inIdx >= 0) {
                        val inBuf = decoder.getInputBuffer(inIdx)
                        if (inBuf != null) {
                            val size = extractor.readSampleData(inBuf, 0)
                            val ptsUs = extractor.sampleTime
                            if (size < 0 || ptsUs > endUs) {
                                if (size >= 0 && ptsUs > endUs) reachedCap = true
                                decoder.queueInputBuffer(
                                    inIdx,
                                    0,
                                    0,
                                    0L,
                                    MediaCodec.BUFFER_FLAG_END_OF_STREAM
                                )
                                inputDone = true
                            } else {
                                decoder.queueInputBuffer(inIdx, 0, size, ptsUs, 0)
                                extractor.advance()
                            }
                        }
                    }
                }

                val outIdx = decoder.dequeueOutputBuffer(bufferInfo, 8_000L)
                when {
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val outFmt = decoder.outputFormat
                        if (outFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                            sampleRate = runCatching {
                                outFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                            }.getOrDefault(sampleRate).coerceAtLeast(8_000)
                        }
                        if (outFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                            channels = runCatching {
                                outFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                            }.getOrDefault(channels).coerceAtLeast(1)
                        }
                        if (pcmEncodingOf(outFmt)?.let { it != AudioFormat.ENCODING_PCM_16BIT } == true) {
                            return AudioPcmReadResult.Failed("不支持的音轨 PCM 编码")
                        }
                    }

                    outIdx >= 0 -> {
                        val outBuf = decoder.getOutputBuffer(outIdx)
                        val ptsUs = bufferInfo.presentationTimeUs
                        if (outBuf != null && bufferInfo.size > 0 && ptsUs <= endUs + 50_000L) {
                            outBuf.position(bufferInfo.offset)
                            outBuf.limit(bufferInfo.offset + bufferInfo.size)
                            val shortBuf = outBuf.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                            val capSamples = maxSamplesFor(capMs, sampleRate, channels)
                            while (shortBuf.hasRemaining() && collected.size < capSamples) {
                                collected.add(shortBuf.get())
                            }
                            if (collected.size >= capSamples && shortBuf.hasRemaining()) {
                                reachedCap = true
                            }
                        }
                        decoder.releaseOutputBuffer(outIdx, false)
                        if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            outputDone = true
                        } else if (ptsUs > endUs + 50_000L) {
                            reachedCap = true
                            outputDone = true
                        } else if (collected.size >= maxSamplesFor(capMs, sampleRate, channels)) {
                            reachedCap = true
                            outputDone = true
                        }
                    }
                }
            }
            if (isCancelled()) return AudioPcmReadResult.Cancelled
            if (collected.size == 0) {
                return AudioPcmReadResult.Failed(
                    if (loopGuard >= maxIterations) "音轨解码超时" else "未从音轨解码出采样"
                )
            }

            val safeChannels = channels.coerceAtLeast(1)
            val frameCount = collected.size / safeChannels
            if (frameCount <= 0) return AudioPcmReadResult.Failed("音轨采样不足一帧")
            val pcm = collected.toShortArray(limit = frameCount * safeChannels)
            return AudioPcmReadResult.Success(
                samples = pcm,
                sampleRateHz = sampleRate,
                channelCount = safeChannels,
                sourceDurationMs = sourceDurationMs,
                maxAnalyzedMs = capMs,
                truncated = reachedCap && (frameCount.toLong() * 1000L / sampleRate) >= capMs - 120L
            )
        } catch (e: Exception) {
            if (isCancelled()) return AudioPcmReadResult.Cancelled
            val reason = when (e) {
                is SecurityException -> "无权读取素材文件"
                is java.io.IOException -> "打开素材或音轨失败（${e.javaClass.simpleName}）"
                is android.media.MediaCodec.CodecException -> "音轨解码器异常（${e.errorCode}）"
                else -> "音轨读取异常（${e.javaClass.simpleName}）"
            }
            return AudioPcmReadResult.Failed(reason)
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
        }
    }

    private fun pcmEncodingOf(format: MediaFormat): Int? =
        if (format.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
            runCatching { format.getInteger(MediaFormat.KEY_PCM_ENCODING) }.getOrNull()
        } else {
            null
        }

    private fun maxSamplesFor(durationMs: Long, sampleRateHz: Int, channelCount: Int): Int {
        val frames = durationMs.coerceAtLeast(1_000L) * sampleRateHz.coerceAtLeast(8_000) / 1000L
        val samples = frames * channelCount.coerceAtLeast(1)
        return samples.coerceIn(1L, Int.MAX_VALUE.toLong()).toInt()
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

        fun toShortArray(limit: Int = size): ShortArray {
            val safeLimit = limit.coerceIn(0, size)
            return data.copyOf(safeLimit)
        }
    }
}
