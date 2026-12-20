package com.cuelens.app.audio

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import com.cuelens.app.data.ClipEntity
import com.cuelens.app.model.PauseInterval
import com.cuelens.app.model.SpeechAnalysisResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteOrder
import kotlin.math.sqrt

/**
 * 端侧口播音频能量与停顿分析器（移植自 DogSC audio_analyze_edits 核心思路）。
 *
 * 使用 MediaExtractor + MediaCodec 解码本地视频音轨为 16-bit PCM，
 * 按 50ms 窗口计算 RMS 能量序列，定位静音气口停顿区间与有效说话起止范围。
 */
object AudioSpeechAnalyzer {

    private const val WINDOW_MS = 50L
    private const val DEFAULT_SILENCE_RMS = 420f
    private const val DEFAULT_MIN_PAUSE_MS = 400L

    suspend fun analyzeClip(clip: ClipEntity): SpeechAnalysisResult = withContext(Dispatchers.IO) {
        val file = File(clip.filePath)
        val totalDur = clip.durationMs.coerceAtLeast(1000L)
        if (!file.exists() || file.length() == 0L) {
            return@withContext SpeechAnalysisResult(
                clipId = clip.id,
                totalDurationMs = totalDur,
                speechStartMs = 0L,
                speechEndMs = totalDur,
                pauseGroups = emptyList(),
                analyzedByEngine = "文件不存在"
            )
        }

        val rmsSeries = runCatching { extractWindowRms(file.absolutePath, WINDOW_MS) }.getOrNull()
        if (rmsSeries.isNullOrEmpty()) {
            return@withContext SpeechAnalysisResult(
                clipId = clip.id,
                totalDurationMs = totalDur,
                speechStartMs = 0L,
                speechEndMs = totalDur,
                pauseGroups = emptyList(),
                analyzedByEngine = "无音轨或解码跳过"
            )
        }

        val pauses = detectSilencePauses(
            rmsLevels = rmsSeries,
            windowMs = WINDOW_MS,
            silenceThreshold = DEFAULT_SILENCE_RMS,
            minPauseMs = DEFAULT_MIN_PAUSE_MS
        )
        val (speechStart, speechEnd) = estimateSpeechBounds(
            rmsLevels = rmsSeries,
            windowMs = WINDOW_MS,
            silenceThreshold = DEFAULT_SILENCE_RMS,
            totalDurationMs = totalDur
        )

        SpeechAnalysisResult(
            clipId = clip.id,
            totalDurationMs = totalDur,
            speechStartMs = speechStart,
            speechEndMs = speechEnd,
            pauseGroups = pauses,
            analyzedByEngine = "EdgePCM-RMS (50ms窗)"
        )
    }

    /**
     * 纯 Kotlin 静音停顿检测（可用于 JVM 单元测试）。
     */
    fun detectSilencePauses(
        rmsLevels: List<Float>,
        windowMs: Long = WINDOW_MS,
        silenceThreshold: Float = DEFAULT_SILENCE_RMS,
        minPauseMs: Long = DEFAULT_MIN_PAUSE_MS
    ): List<PauseInterval> {
        if (rmsLevels.isEmpty() || windowMs <= 0L) return emptyList()
        val pauses = mutableListOf<PauseInterval>()
        var runStartIdx: Int? = null

        for (i in rmsLevels.indices) {
            val isSilent = rmsLevels[i] < silenceThreshold
            if (isSilent) {
                if (runStartIdx == null) runStartIdx = i
            } else {
                val sIdx = runStartIdx
                if (sIdx != null) {
                    val sMs = sIdx * windowMs
                    val eMs = i * windowMs
                    val dur = eMs - sMs
                    if (dur >= minPauseMs) {
                        pauses.add(PauseInterval(sMs, eMs, dur))
                    }
                    runStartIdx = null
                }
            }
        }
        val tailStart = runStartIdx
        if (tailStart != null) {
            val sMs = tailStart * windowMs
            val eMs = rmsLevels.size * windowMs
            val dur = eMs - sMs
            if (dur >= minPauseMs) {
                pauses.add(PauseInterval(sMs, eMs, dur))
            }
        }
        return pauses
    }

    /**
     * 纯 Kotlin 估算有效说话起止边界，预留 150ms 自然气口缓冲防止吞字。
     */
    fun estimateSpeechBounds(
        rmsLevels: List<Float>,
        windowMs: Long = WINDOW_MS,
        silenceThreshold: Float = DEFAULT_SILENCE_RMS,
        totalDurationMs: Long
    ): Pair<Long, Long> {
        val firstActive = rmsLevels.indexOfFirst { it >= silenceThreshold }
        val lastActive = rmsLevels.indexOfLast { it >= silenceThreshold }
        if (firstActive < 0 || lastActive < firstActive) {
            return 0L to totalDurationMs
        }
        val startMs = (firstActive * windowMs - 150L).coerceAtLeast(0L)
        val endMs = ((lastActive + 1) * windowMs + 200L).coerceAtMost(totalDurationMs)
        return if (endMs - startMs >= 600L) startMs to endMs else 0L to totalDurationMs
    }

    private fun extractWindowRms(filePath: String, windowMs: Long): List<Float> {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(filePath)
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
            if (audioTrackIdx < 0 || audioFormat == null) return emptyList()

            extractor.selectTrack(audioTrackIdx)
            val mime = audioFormat.getString(MediaFormat.KEY_MIME).orEmpty()
            val sampleRate = audioFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE).coerceAtLeast(8000)
            val channels = if (audioFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                audioFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
            } else 1

            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(audioFormat, null, null, 0)
            codec.start()

            val samplesPerWindow = ((sampleRate * windowMs) / 1000L).toInt().coerceAtLeast(64) * channels
            val rmsList = mutableListOf<Float>()
            var accSq = 0.0
            var accCount = 0

            val bufferInfo = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            val maxFramesToRead = 3000

            var loopGuard = 0
            while (!outputDone && loopGuard < maxFramesToRead) {
                loopGuard++
                if (!inputDone) {
                    val inIdx = codec.dequeueInputBuffer(8_000L)
                    if (inIdx >= 0) {
                        val inBuf = codec.getInputBuffer(inIdx)
                        if (inBuf != null) {
                            val size = extractor.readSampleData(inBuf, 0)
                            if (size < 0) {
                                codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                codec.queueInputBuffer(inIdx, 0, size, extractor.sampleTime, 0)
                                extractor.advance()
                            }
                        }
                    }
                }

                val outIdx = codec.dequeueOutputBuffer(bufferInfo, 8_000L)
                if (outIdx >= 0) {
                    val outBuf = codec.getOutputBuffer(outIdx)
                    if (outBuf != null && bufferInfo.size > 0) {
                        outBuf.position(bufferInfo.offset)
                        outBuf.limit(bufferInfo.offset + bufferInfo.size)
                        val shortBuf = outBuf.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                        while (shortBuf.hasRemaining()) {
                            val s = shortBuf.get().toDouble()
                            accSq += s * s
                            accCount++
                            if (accCount >= samplesPerWindow) {
                                rmsList.add(sqrt(accSq / accCount).toFloat())
                                accSq = 0.0
                                accCount = 0
                            }
                        }
                    }
                    codec.releaseOutputBuffer(outIdx, false)
                    if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                        outputDone = true
                    }
                }
            }
            if (accCount > 0) {
                rmsList.add(sqrt(accSq / accCount).toFloat())
            }
            return rmsList
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
        }
    }
}
