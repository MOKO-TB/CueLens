package com.cuelens.app.highlight

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import com.cuelens.app.data.ClipEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.coroutines.coroutineContext
import kotlin.math.floor
import kotlin.math.min

/**
 * 端侧声音高光分析 Android 适配层（流式解码 + 分块特征提取，全程离线、零模型文件）：
 *
 * 1. 流式解码：WAV 直接按块读取 16-bit PCM；其他容器用 MediaExtractor + MediaCodec 逐输出缓冲解码，
 *    不把整段 PCM / 样本列表常驻内存（避免长视频解码的内存峰值）；
 * 2. 流式下混 + 最近邻重采样到 16kHz 单声道，按 8 秒一块喂入纯 Kotlin [AudioEventStreamAnalyzer]，
 *    每个解码缓冲 / 每个分块之间检查协程取消并让出调度；
 * 3. 分析结果与既有手工打点合并后返回（手工打点全部保留，仅替换自动识别结果）。
 *
 * 无法解码音轨 / 音轨过短的片段会如实标记 [ClipSoundHighlightState.audioAvailable] = false。
 */
object SoundHighlightAnalyzer {

    const val MAX_ANALYZE_DURATION_MS = 180_000L
    const val TARGET_SAMPLE_RATE = AudioEventDsp.DEFAULT_SAMPLE_RATE
    /** 单次重采样输出块大小（样本数，16kHz 下 0.512 秒），控制单块内存与协程让出粒度。 */
    const val CHUNK_SAMPLES = 8_192
    const val SHORT_AUDIO_ENGINE_LABEL = "音轨过短，未执行声音分析"

    /**
     * 分析单个片段并返回新的持久化状态（不直接写库，由调用方保存）。
     * 已有的手工打点全部保留，仅替换自动识别结果。
     */
    suspend fun analyzeClip(clip: ClipEntity): ClipSoundHighlightState {
        val existing = SoundHighlightCodec.decode(clip.audioHighlightsJson)
        val now = System.currentTimeMillis()
        val file = File(clip.filePath)
        if (!file.exists() || file.length() == 0L) {
            return existing.copy(
                engineLabel = SoundHighlightEngineInfo.NO_AUDIO_ENGINE_LABEL,
                analyzedAtMs = now,
                isAnalyzed = true,
                audioAvailable = false
            )
        }

        val analyzer = AudioEventStreamAnalyzer(TARGET_SAMPLE_RATE)
        val fedSamples = withContext(Dispatchers.IO) {
            runCatching { streamAudioInto(file, analyzer) }.getOrDefault(0)
        }
        if (fedSamples < AudioEventDsp.FRAME_SIZE) {
            return existing.copy(
                engineLabel = SHORT_AUDIO_ENGINE_LABEL,
                analyzedAtMs = now,
                isAnalyzed = true,
                audioAvailable = false
            )
        }

        // 帧特征已在流式解码过程中提取完毕；事件检测只遍历帧特征（内存占用与时长线性但很小：约每 10ms 一条特征）
        val (decodedEvents, engineLabel) = withContext(Dispatchers.Default) {
            coroutineContext.ensureActive()
            val durationLimit = clip.durationMs.takeIf { it > 0L }
            val detected = analyzer.finish(durationLimit)
            val label = if (clip.durationMs > MAX_ANALYZE_DURATION_MS) {
                "${SoundHighlightEngineInfo.ENGINE_LABEL}·仅前180秒"
            } else {
                SoundHighlightEngineInfo.ENGINE_LABEL
            }
            AudioEventDsp.toHighlightEvents(detected, durationLimit) to label
        }

        val merged = SoundHighlightCodec.mergeAutoAndManual(existing.events, decodedEvents)
        return existing.copy(
            events = merged,
            engineLabel = engineLabel,
            analyzedAtMs = now,
            isAnalyzed = true,
            audioAvailable = true
        )
    }

    /** 返回实际喂入分析器的 16kHz 单声道样本数；0 表示无音轨 / 解码失败 / 过短。 */
    private suspend fun streamAudioInto(file: File, analyzer: AudioEventStreamAnalyzer): Int {
        if (file.extension.equals("wav", ignoreCase = true)) {
            val wavFed = runCatching { streamWavInto(file, analyzer) }.getOrNull()
            if (wavFed != null && wavFed > 0) return wavFed
        }
        return streamContainerInto(file, analyzer)
    }

    /**
     * 流式下混 + 最近邻重采样器：按源采样率/声道数把 PCM 转为 16kHz 单声道，并分块喂入分析器。
     * 对齐 AudioBeatDetector.resampleMono 的最近邻口径，但不需要一次性持有整段 PCM。
     */
    private class PcmStreamResampler(
        private val targetRate: Int,
        private val analyzer: AudioEventStreamAnalyzer,
        maxDurationMs: Long
    ) {
        private val outBuf = FloatArray(CHUNK_SAMPLES)
        private var outCount = 0
        private var sourceRate = targetRate
        private var channels = 1
        private var step = 1.0
        private var pos = 0.0
        private val maxOutputSamples: Long = (maxDurationMs.coerceAtLeast(1L) * targetRate) / 1000L

        var fedSamples: Int = 0
            private set

        fun updateFormat(sampleRate: Int, channelCount: Int) {
            val safeRate = sampleRate.coerceAtLeast(8_000)
            val safeCh = channelCount.coerceAtLeast(1)
            if (safeRate != sourceRate || safeCh != channels) {
                sourceRate = safeRate
                channels = safeCh
                step = sourceRate.toDouble() / targetRate
                pos = 0.0
            }
        }

        private fun totalProduced(): Long = fedSamples.toLong() + outCount.toLong()

        fun reachedLimit(): Boolean = totalProduced() >= maxOutputSamples

        fun feedShorts(buffer: java.nio.ShortBuffer) {
            val frameScratch = FloatArray(4096)
            while (buffer.hasRemaining() && !reachedLimit()) {
                val frames = min(4096, buffer.remaining() / channels)
                if (frames <= 0) break
                for (f in 0 until frames) {
                    var sum = 0f
                    for (c in 0 until channels) sum += buffer.get() / 32768f
                    frameScratch[f] = sum / channels
                }
                resample(frameScratch, frames)
            }
        }

        fun feedFloats(samples: FloatArray, frames: Int) {
            // 已按声道下混好的单声道浮点块（WAV 路径）；采样率/步长已由 updateFormat 设定
            resample(samples, frames)
        }

        private fun resample(chunk: FloatArray, frames: Int) {
            if (frames <= 0 || reachedLimit()) return
            while (pos < frames && totalProduced() < maxOutputSamples) {
                val idx = floor(pos).toInt().coerceIn(0, frames - 1)
                outBuf[outCount++] = chunk[idx]
                if (outCount == outBuf.size) flush()
                pos += step
            }
            pos -= frames
            if (pos < 0.0) pos = 0.0
        }

        private fun flush() {
            if (outCount > 0) {
                analyzer.accept(outBuf, 0, outCount)
                fedSamples += outCount
                outCount = 0
            }
        }

        fun finish() {
            flush()
        }
    }

    /** 读取 16-bit PCM WAV（RIFF），按块流式送入分析器；不支持的格式返回 -1 交由 MediaExtractor 兜底。 */
    private suspend fun streamWavInto(file: File, analyzer: AudioEventStreamAnalyzer): Int {
        RandomAccessFile(file, "r").use { raf ->
            val len = raf.length()
            if (len < 44L) return -1
            val head = ByteArray(12)
            raf.readFully(head)
            if (String(head, 0, 4, Charsets.US_ASCII) != "RIFF" || String(head, 8, 4, Charsets.US_ASCII) != "WAVE") return -1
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
                        if (audioFormat != 1) return -1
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
            if (bits != 16 || dataOffset < 0L || dataLen < 2L) return -1
            val frameBytes = 2 * channels
            val totalFrames = (dataLen / frameBytes).toInt()
            if (totalFrames <= 0) return 0
            val resampler = PcmStreamResampler(TARGET_SAMPLE_RATE, analyzer, MAX_ANALYZE_DURATION_MS)
            resampler.updateFormat(srcRate, channels)
            raf.seek(dataOffset)
            val blockFrames = 4096
            val bytes = ByteArray(blockFrames * frameBytes)
            val mono = FloatArray(blockFrames)
            var remainingFrames = totalFrames
            var blockIndex = 0
            while (remainingFrames > 0 && !resampler.reachedLimit()) {
                coroutineContext.ensureActive()
                val frames = min(blockFrames, remainingFrames)
                val wantBytes = frames * frameBytes
                var readTotal = 0
                while (readTotal < wantBytes) {
                    val r = raf.read(bytes, readTotal, wantBytes - readTotal)
                    if (r <= 0) break
                    readTotal += r
                }
                val gotFrames = readTotal / frameBytes
                if (gotFrames <= 0) break
                val bb = ByteBuffer.wrap(bytes, 0, gotFrames * frameBytes).order(ByteOrder.LITTLE_ENDIAN)
                for (f in 0 until gotFrames) {
                    var sum = 0f
                    for (c in 0 until channels) sum += bb.getShort() / 32768f
                    mono[f] = sum / channels
                }
                resampler.feedFloats(mono, gotFrames)
                remainingFrames -= gotFrames
                blockIndex++
                if (blockIndex % 8 == 0) kotlinx.coroutines.yield()
            }
            resampler.finish()
            return resampler.fedSamples
        }
    }

    /**
     * MediaExtractor + MediaCodec 流式解码：逐输出缓冲下混 / 重采样并喂入分析器，不累积整段 PCM。
     * 返回喂入分析器的样本数；无音轨或解码异常返回 0。
     */
    private suspend fun streamContainerInto(file: File, analyzer: AudioEventStreamAnalyzer): Int {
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
            if (audioIdx < 0 || format == null) return 0
            extractor.selectTrack(audioIdx)

            val mime = format.getString(MediaFormat.KEY_MIME).orEmpty()
            var sampleRate = if (format.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                format.getInteger(MediaFormat.KEY_SAMPLE_RATE).coerceAtLeast(8_000)
            } else 16_000
            var channels = if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                format.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
            } else 1

            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(format, null, null, 0)
            codec.start()

            val resampler = PcmStreamResampler(TARGET_SAMPLE_RATE, analyzer, MAX_ANALYZE_DURATION_MS)
            resampler.updateFormat(sampleRate, channels)
            val bufferInfo = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            var guard = 0
            val maxUs = MAX_ANALYZE_DURATION_MS * 1_000L

            while (!outputDone && guard < 400_000) {
                guard++
                coroutineContext.ensureActive()
                if (!inputDone) {
                    val inIdx = codec.dequeueInputBuffer(8_000L)
                    if (inIdx >= 0) {
                        val inBuf = codec.getInputBuffer(inIdx)
                        if (inBuf != null) {
                            val size = extractor.readSampleData(inBuf, 0)
                            val ptsUs = extractor.sampleTime
                            if (size < 0 || ptsUs > maxUs || resampler.reachedLimit()) {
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
                        resampler.updateFormat(sampleRate, channels)
                    }
                    outIdx >= 0 -> {
                        val outBuf = codec.getOutputBuffer(outIdx)
                        if (outBuf != null && bufferInfo.size > 0) {
                            outBuf.position(bufferInfo.offset)
                            outBuf.limit(bufferInfo.offset + bufferInfo.size)
                            resampler.feedShorts(outBuf.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer())
                        }
                        codec.releaseOutputBuffer(outIdx, false)
                        if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            outputDone = true
                        }
                    }
                }
            }
            resampler.finish()
            return resampler.fedSamples
        } catch (_: Exception) {
            return 0
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
        }
    }
}
