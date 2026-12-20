package com.cuelens.app.audio

import android.content.Context
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineParaformerModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineSenseVoiceModelConfig
import com.k2fsa.sherpa.onnx.OfflineStream
import kotlin.math.sqrt

data class SpeechSegment(
    val startMs: Long,
    val endMs: Long,
    val startSample: Int,
    val endSample: Int
)

data class EdgeAsrRunResult(
    val cues: List<TranscribedBilingualCue>,
    val engineLabel: String,
    val preset: EdgeAsrModelPreset,
    val elapsedMs: Long
)

/** 端侧离线 ASR 短句识别结果（供取景页语音口令等低延迟短窗场景使用）。 */
data class ShortAsrResult(
    val text: String,
    val engineLabel: String,
    val preset: EdgeAsrModelPreset,
    val elapsedMs: Long
)

/**
 * 端侧离线语音识别引擎（Sherpa-ONNX ONNX Runtime + INT8 语音模型）：
 * - 按真实音频能量停顿切分说话区间，在手机/平板本地离线逐句识别出视频原话；
 * - 零音频流量外泄，不受任意云端代理是否支持语音输入限制；
 * - 切分算法与标签清洗为纯 Kotlin 实现，可直接用于 JVM 单元测试。
 */
object EdgeOfflineAsrEngine {

    private val lock = Any()
    private var cachedPreset: EdgeAsrModelPreset? = null
    private var cachedRecognizer: OfflineRecognizer? = null

    private val SPECIAL_TOKEN_REGEX = Regex("""<\|[^|>]+\|>""")
    private val MULTI_SPACE_REGEX = Regex("""\s{2,}""")

    fun transcribePcm16k(
        context: Context,
        pcm16k: ShortArray,
        clipStartOffsetMs: Long,
        clipDurationMs: Long
    ): EdgeAsrRunResult? {
        if (pcm16k.isEmpty()) return null
        val installed = EdgeAsrModelManager.getInstalledModel(
            context,
            EdgeAsrModelPreset.PARAFORMER_ZH_SMALL
        ) ?: return null

        val t0 = System.nanoTime()
        return try {
            // 与 transcribeShortUtterance 共用同一把识别器锁，避免并发调用同一个 native 识别器
            synchronized(lock) {
                val recognizer = getOrCreateRecognizer(installed) ?: return null
                val segments = splitPcmIntoSpeechSegments(pcm16k = pcm16k)
                if (segments.isEmpty()) return null

                val cues = mutableListOf<TranscribedBilingualCue>()
                val safeDur = clipDurationMs.coerceAtLeast(500L)

                for (seg in segments) {
                    val len = (seg.endSample - seg.startSample).coerceAtLeast(0)
                    if (len < 1_600) continue // < 100ms 过短噪声跳过
                    val floatSamples = FloatArray(len) { idx ->
                        (pcm16k[seg.startSample + idx] / 32768.0f).coerceIn(-1.0f, 1.0f)
                    }

                    var stream: OfflineStream? = null
                    val rawText = try {
                        stream = recognizer.createStream()
                        stream.acceptWaveform(floatSamples, VideoAudioExtractor.TARGET_SAMPLE_RATE)
                        recognizer.decode(stream)
                        recognizer.getResult(stream).text
                    } finally {
                        runCatching { stream?.release() }
                    }

                    val cleaned = cleanAsrText(rawText)
                    if (cleaned.isNotEmpty()) {
                        val sLocal = seg.startMs.coerceIn(0L, (safeDur - 300L).coerceAtLeast(0L))
                        val eLocal = seg.endMs.coerceIn((sLocal + 300L).coerceAtMost(safeDur), safeDur)
                        cues.add(
                            TranscribedBilingualCue(
                                startMs = clipStartOffsetMs + sLocal,
                                endMs = clipStartOffsetMs + eLocal,
                                textZh = cleaned,
                                textEn = ""
                            )
                        )
                    }
                }

                if (cues.isEmpty()) return null
                val elapsedMs = ((System.nanoTime() - t0) / 1_000_000L).coerceAtLeast(1L)
                EdgeAsrRunResult(
                    cues = cues,
                    engineLabel = "端侧离线ASR (${installed.preset.displayName})",
                    preset = installed.preset,
                    elapsedMs = elapsedMs
                )
            }
        } catch (_: UnsatisfiedLinkError) {
            null
        } catch (_: Throwable) {
            null
        }
    }

    /**
     * 端侧离线 ASR 短句识别：供取景页「语音口令」等低延迟短窗场景复用同一个已缓存识别器。
     * 调用方已完成端点切分（能量门控 + 静音切句），这里把整段短音频直接作为一句送入识别器，
     * 不做二次切分与最短 700ms 过滤，避免单字 / 双字短口令（如“咔”“高光”）被当成过短噪声丢弃。
     * 与 [transcribePcm16k] 共用识别器锁，二者不会并发调用同一个 native 识别器；只读内存音频，不落盘、不联网。
     */
    fun transcribeShortUtterance(
        context: Context,
        pcm16k: ShortArray,
        minSamples: Int = 1_600
    ): ShortAsrResult? {
        if (pcm16k.size < minSamples) return null
        val installed = EdgeAsrModelManager.getInstalledModel(
            context,
            EdgeAsrModelPreset.PARAFORMER_ZH_SMALL
        ) ?: return null
        val t0 = System.nanoTime()
        return try {
            synchronized(lock) {
                val recognizer = getOrCreateRecognizer(installed) ?: return null
                val floatSamples = FloatArray(pcm16k.size) { idx ->
                    (pcm16k[idx] / 32768.0f).coerceIn(-1.0f, 1.0f)
                }
                var stream: OfflineStream? = null
                val rawText = try {
                    stream = recognizer.createStream()
                    stream.acceptWaveform(floatSamples, VideoAudioExtractor.TARGET_SAMPLE_RATE)
                    recognizer.decode(stream)
                    recognizer.getResult(stream).text
                } finally {
                    runCatching { stream?.release() }
                }
                val cleaned = cleanAsrText(rawText)
                if (cleaned.isEmpty()) return null
                val elapsedMs = ((System.nanoTime() - t0) / 1_000_000L).coerceAtLeast(1L)
                ShortAsrResult(
                    text = cleaned,
                    engineLabel = "端侧离线ASR (${installed.preset.displayName})",
                    preset = installed.preset,
                    elapsedMs = elapsedMs
                )
            }
        } catch (_: UnsatisfiedLinkError) {
            null
        } catch (_: Throwable) {
            null
        }
    }

    fun releaseRecognizer() {
        synchronized(lock) {
            runCatching { cachedRecognizer?.release() }
            cachedRecognizer = null
            cachedPreset = null
        }
    }

    private fun getOrCreateRecognizer(installed: InstalledEdgeAsrModel): OfflineRecognizer? {
        synchronized(lock) {
            if (cachedRecognizer != null && cachedPreset == installed.preset) {
                return cachedRecognizer
            }
            runCatching { cachedRecognizer?.release() }
            cachedRecognizer = null
            cachedPreset = null

            val threads = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)
            val modelConfig = when (installed.preset) {
                EdgeAsrModelPreset.PARAFORMER_ZH_SMALL -> OfflineModelConfig(
                    paraformer = OfflineParaformerModelConfig(
                        model = installed.modelFile.absolutePath
                    ),
                    tokens = installed.tokensFile.absolutePath,
                    numThreads = threads,
                    debug = false,
                    provider = "cpu"
                )

                EdgeAsrModelPreset.SENSE_VOICE_SMALL -> OfflineModelConfig(
                    senseVoice = OfflineSenseVoiceModelConfig(
                        model = installed.modelFile.absolutePath,
                        language = "",
                        useInverseTextNormalization = true
                    ),
                    tokens = installed.tokensFile.absolutePath,
                    numThreads = threads,
                    debug = false,
                    provider = "cpu"
                )
            }

            val recConfig = OfflineRecognizerConfig(modelConfig = modelConfig)
            val recognizer = OfflineRecognizer(assetManager = null, config = recConfig)
            cachedRecognizer = recognizer
            cachedPreset = installed.preset
            return recognizer
        }
    }

    /**
     * 纯 Kotlin 基于 50ms RMS 停顿能量曲线切分自然说话句子区间（兼顾超长连续口播切分），可直接用于 JVM 单测。
     */
    fun splitPcmIntoSpeechSegments(
        pcm16k: ShortArray,
        sampleRate: Int = 16_000,
        windowMs: Long = 50L,
        silenceRms: Float = 260f,
        minPauseMs: Long = 350L,
        minSegmentMs: Long = 700L,
        maxSegmentMs: Long = 6_500L
    ): List<SpeechSegment> {
        if (pcm16k.isEmpty() || sampleRate <= 0 || windowMs <= 0L) return emptyList()
        val totalDurationMs = ((pcm16k.size.toLong() * 1000L) / sampleRate).coerceAtLeast(1L)
        val samplesPerWindow = ((sampleRate * windowMs) / 1000L).toInt().coerceAtLeast(64)

        val rmsSeries = mutableListOf<Float>()
        var offset = 0
        while (offset < pcm16k.size) {
            val end = (offset + samplesPerWindow).coerceAtMost(pcm16k.size)
            var accSq = 0.0
            for (i in offset until end) {
                val v = pcm16k[i].toDouble()
                accSq += v * v
            }
            val count = (end - offset).coerceAtLeast(1)
            rmsSeries.add(sqrt(accSq / count).toFloat())
            offset = end
        }
        if (rmsSeries.isEmpty()) return emptyList()

        val minPauseWindows = (minPauseMs / windowMs).toInt().coerceAtLeast(1)
        val rawRegions = mutableListOf<Pair<Long, Long>>()
        var activeStartWin = -1
        var silentRun = 0
        var lastSpeechWin = -1

        for (i in rmsSeries.indices) {
            if (rmsSeries[i] >= silenceRms) {
                if (activeStartWin < 0) activeStartWin = i
                lastSpeechWin = i
                silentRun = 0
            } else if (activeStartWin >= 0) {
                silentRun++
                if (silentRun >= minPauseWindows) {
                    val sMs = (activeStartWin * windowMs - 120L).coerceAtLeast(0L)
                    val eMs = ((lastSpeechWin + 1) * windowMs + 120L).coerceAtMost(totalDurationMs)
                    if (eMs - sMs >= minSegmentMs) {
                        rawRegions.add(sMs to eMs)
                    }
                    activeStartWin = -1
                    silentRun = 0
                    lastSpeechWin = -1
                }
            }
        }
        if (activeStartWin >= 0 && lastSpeechWin >= activeStartWin) {
            val sMs = (activeStartWin * windowMs - 120L).coerceAtLeast(0L)
            val eMs = ((lastSpeechWin + 1) * windowMs + 120L).coerceAtMost(totalDurationMs)
            if (eMs - sMs >= minSegmentMs) {
                rawRegions.add(sMs to eMs)
            }
        }

        // 若整段音轨都有能量但未触发停顿切分，回落为整段再由下方 maxSegmentMs 均分
        if (rawRegions.isEmpty()) {
            val overallRms = VideoAudioExtractor.computePcmRms(pcm16k)
            if (overallRms >= 120f && totalDurationMs >= minSegmentMs) {
                rawRegions.add(0L to totalDurationMs)
            } else {
                return emptyList()
            }
        }

        // 将超过 maxSegmentMs 的长说话区间，在 [55%, 100%] 窗口内找能量最低谷切分成合适长度
        val finalSegments = mutableListOf<SpeechSegment>()
        for ((regStart, regEnd) in rawRegions) {
            var curStart = regStart
            while (curStart < regEnd) {
                val remain = regEnd - curStart
                if (remain <= maxSegmentMs) {
                    if (remain >= minSegmentMs || finalSegments.isEmpty()) {
                        finalSegments.add(toSampleSegment(curStart, regEnd, sampleRate, pcm16k.size))
                    }
                    break
                }
                val searchStartMs = curStart + (maxSegmentMs * 55L) / 100L
                val searchEndMs = (curStart + maxSegmentMs).coerceAtMost(regEnd)
                val wFrom = (searchStartMs / windowMs).toInt().coerceIn(0, rmsSeries.lastIndex)
                val wTo = (searchEndMs / windowMs).toInt().coerceIn(wFrom, rmsSeries.lastIndex)
                var bestWin = wTo
                var minRms = Float.MAX_VALUE
                for (w in wFrom..wTo) {
                    if (rmsSeries[w] < minRms) {
                        minRms = rmsSeries[w]
                        bestWin = w
                    }
                }
                val splitMs = ((bestWin + 1) * windowMs).coerceIn(curStart + minSegmentMs, regEnd)
                finalSegments.add(toSampleSegment(curStart, splitMs, sampleRate, pcm16k.size))
                curStart = splitMs
            }
        }

        return finalSegments
    }

    private fun toSampleSegment(
        startMs: Long,
        endMs: Long,
        sampleRate: Int,
        totalSamples: Int
    ): SpeechSegment {
        val sIdx = ((startMs * sampleRate) / 1000L).toInt().coerceIn(0, totalSamples)
        val eIdx = ((endMs * sampleRate) / 1000L).toInt().coerceIn(sIdx, totalSamples)
        return SpeechSegment(
            startMs = startMs,
            endMs = endMs,
            startSample = sIdx,
            endSample = eIdx
        )
    }

    /**
     * 清洗 SenseVoice/Whisper 特殊控制标签（如 <|zh|><|NEUTRAL|><|Speech|><|withitn|>）并规整空格。
     */
    fun cleanAsrText(raw: String): String {
        val stripped = SPECIAL_TOKEN_REGEX.replace(raw, " ")
        return MULTI_SPACE_REGEX.replace(stripped, " ").trim()
    }
}
