package com.cuelens.app.multicam

import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 端侧多机位音频对齐算法参数（纯 Kotlin，无 Android 依赖，JVM 可直接单测）。
 *
 * 偏移口径：`offsetMs` = 候选机位原片 t=0 对应基准机位时间轴上的时刻（正数 = 候选机位晚于基准机位开始）。
 */
data class MulticamAlignerConfig(
    val sampleRate: Int = MulticamAudioAligner.TARGET_SAMPLE_RATE,
    val frameHopMs: Int = MulticamAudioAligner.FRAME_HOP_MS,
    /** 要求的最短有效重叠（毫秒）；短于 1.5s 的片段自动放宽为较短片段时长的 60%。 */
    val minOverlapMs: Long = MulticamEngineInfo.MIN_OVERLAP_MS,
    /** 只在该偏移范围内搜索（null = 搜索全部满足最短重叠的合法偏移）。 */
    val maxOffsetSearchMs: Long? = null,
    val slowEnvWeight: Double = 0.35,
    val onsetWeight: Double = 0.38,
    val highOnsetWeight: Double = 0.27,
    /** 拍板声检测：10ms 帧能量起点突升门限（dB）。 */
    val clapMinRiseDb: Float = 9f,
    /** 拍板声检测：高频带（>1.5kHz）能量突升门限（dB）。 */
    val clapMinHighRiseDb: Float = 8f,
    /** 拍板声检测：峰值相对 80–200ms 后尾部的回落（dB），用于排除持续语音 / 稳态噪声。 */
    val clapMinDecayDb: Float = 6f,
    val clapMinSpacingMs: Int = 120,
    val maxClaps: Int = 64,
    /** 拍板声配对投票的时间容差（毫秒）。 */
    val clapToleranceMs: Long = 35L,
    /** 是否启用局部波形互相关微调（需要保留 16kHz PCM）。 */
    val enableWaveformRefine: Boolean = true,
    val waveformSearchMs: Int = 25,
    val waveformWindowSamples: Int = 12_000,
    val waveformMinCorr: Float = 0.45f,
    /** 低于该整体 RMS（dBFS）视为静音 / 无可用音轨。 */
    val silenceRmsDbfs: Float = -60f,
    /** 置信度分档：≥ alignedThreshold 已对齐；≥ lowThreshold 置信度偏低；否则未找到可靠对齐。 */
    val alignedThreshold: Float = MulticamEngineInfo.MEDIUM_CONFIDENCE,
    val lowThreshold: Float = MulticamEngineInfo.LOW_CONFIDENCE
)

/** 检测到的拍板声 / 强瞬态（时间相对片段原片起点，毫秒，10ms 帧精度）。 */
data class MulticamClap(
    val timeMs: Long,
    val riseDb: Float,
    val highRiseDb: Float,
    val decayDb: Float
)

/**
 * 单片段音频特征（16kHz 单声道，10ms 帧）。
 * [slowEnv] 为 250ms 平滑对数能量包络；[onsetEnv] 为宽带起音包络；[highOnsetEnv] 为 >1.5kHz 高频起音包络。
 */
class MulticamFeatures internal constructor(
    val frameCount: Int,
    val frameHopMs: Int,
    val durationMs: Long,
    val rmsDbfs: Float,
    internal val slowEnv: FloatArray,
    internal val onsetEnv: FloatArray,
    internal val highOnsetEnv: FloatArray,
    val claps: List<MulticamClap>,
    internal val pcm16k: ShortArray?
) {
    val isSilent: Boolean get() = rmsDbfs < -60f
}

/** 两段音频的端侧对齐估计（启发式；[confidence] 为规则分，不是准确率）。 */
data class MulticamAlignEstimate(
    val valid: Boolean,
    val offsetMs: Long,
    val preciseOffsetMs: Double,
    val confidence: Float,
    val status: MulticamAlignmentStatus,
    val audioAvailable: Boolean,
    val peakScore: Float,
    val peakMargin: Float,
    val peakToSidelobe: Float,
    val overlapMs: Long,
    val clapMatched: Int,
    val clapTotal: Int,
    val clapSupported: Boolean,
    val clapConflict: Boolean,
    val waveformRefined: Boolean,
    val waveformCorr: Float,
    val reason: String,
    val evidence: String
)

/**
 * 端侧多机位音频对齐引擎（纯 Kotlin 启发式 DSP，无 AI 模型、无 Android 依赖）。
 *
 * 处理链路：
 * 1. 特征提取：16kHz 单声道 PCM → 10ms 帧对数能量（dBFS）与 >1.5kHz 高频带对数能量（一阶高通）；
 *    派生 250ms 慢包络（环境声 / 语音 / 音乐起伏）、宽带起音包络（半波整流的能量一阶差分，突出拍板声与音节起音）、
 *    高频起音包络（拍板 / 打击瞬态）；
 * 2. 包络互相关：对三路特征分别用基 2 FFT 计算全部合法偏移的「去均值归一化互相关（NCC）」，
 *    按权重 (0.35 / 0.38 / 0.27) 合成得分；合法偏移须满足最短重叠（默认 1.5s）；
 *    对峰值做抛物线插值得到亚帧偏移，并计算峰值、次峰间隔（margin）与峰值旁瓣比（PSR）；
 * 3. 拍板声配对：检测两段音频中的强瞬态（宽带 + 高频能量突升 ≥ 门限、且 80–200ms 内快速回落），
 *    对所有拍板时间差投票聚类，得到拍板声偏移估计与一致配对数；
 * 4. 融合：包络峰与拍板声估计一致（±80ms 内）时在拍板声附近取包络局部峰并提升置信度；
 *    包络与拍板声冲突时，若 ≥3 个拍板一致配对且一致率 ≥ 0.6 则以拍板声为准，否则保留包络估计并降低置信度；
 * 5. 局部波形微调：在粗偏移 ±25ms 内选重叠区能量最大的 0.75s 窗口做样本级归一化波形互相关，
 *    相关 ≥ 0.45 时采用样本级偏移（离线合成同源波形可精确到 1/16000 秒）；
 * 6. 置信度（0..1 规则分）：基础分 = 0.55×峰值项 + 0.20×次峰间隔项 + 0.15×旁瓣比项 + 0.10×重叠时长项，
 *    乘以区分度门控（0.45 + 0.55×（0.55×次峰间隔项 + 0.45×旁瓣比项）），避免「相关性尚可但无明显尖峰」的偶然对齐高分；
 *    拍板声一致时按一致性最高 +25% 提升、冲突时 ×0.80；波形微调成功时最高 +8%；
 *    ≥0.50 记为已对齐、0.30–0.50 置信度偏低、<0.30 未找到可靠对齐。
 */
object MulticamAudioAligner {

    const val TARGET_SAMPLE_RATE = 16_000
    const val FRAME_HOP_MS = 10
    const val SAMPLES_PER_FRAME = TARGET_SAMPLE_RATE / 1000 * FRAME_HOP_MS // 160
    const val MIN_FRAMES = 8

    private const val DB_FLOOR = -90.0
    private const val HIGH_PASS_CUTOFF_HZ = 1_500.0
    private const val SLOW_ENV_HALF_WINDOW_FRAMES = 12 // 25 帧（250ms）居中滑动平均
    private const val PEAK_EXCLUSION_FRAMES = 30 // 300ms 次峰排除窗
    private const val CLAP_LOCAL_SEARCH_FRAMES = 12 // 拍板声附近 ±120ms 取包络局部峰
    private const val CLAP_ENVELOPE_AGREE_MS = 80.0

    // ------------------------------------------------------------------
    // 公开入口
    // ------------------------------------------------------------------

    /** 纯 Kotlin：单声道 PCM 线性插值重采样到 16kHz（可直接单测）。 */
    fun resampleMonoTo16k(samples: ShortArray, srcSampleRate: Int): ShortArray {
        if (samples.isEmpty()) return ShortArray(0)
        if (srcSampleRate <= 0 || srcSampleRate == TARGET_SAMPLE_RATE) return samples.copyOf()
        val outLength = ((samples.size.toLong() * TARGET_SAMPLE_RATE) / srcSampleRate).toInt().coerceAtLeast(1)
        val out = ShortArray(outLength)
        val ratio = srcSampleRate.toDouble() / TARGET_SAMPLE_RATE.toDouble()
        for (i in 0 until outLength) {
            val srcPos = i * ratio
            val i0 = srcPos.toInt().coerceIn(0, samples.size - 1)
            val i1 = (i0 + 1).coerceAtMost(samples.size - 1)
            val frac = (srcPos - i0).toFloat()
            val v = samples[i0] + (samples[i1] - samples[i0]) * frac
            out[i] = v.toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
        return out
    }

    /** 从 16kHz 单声道 PCM 提取对齐特征（10ms 帧）。 */
    fun extractFeatures(
        samples16k: ShortArray,
        keepPcm: Boolean = true,
        config: MulticamAlignerConfig = MulticamAlignerConfig()
    ): MulticamFeatures {
        val hopMs = config.frameHopMs
        val samplesPerFrame = TARGET_SAMPLE_RATE / 1000 * hopMs
        val n = samples16k.size
        val frameCount = n / samplesPerFrame
        val durationMs = (n * 1000L / TARGET_SAMPLE_RATE)
        if (frameCount <= 0) {
            return MulticamFeatures(
                frameCount = 0,
                frameHopMs = hopMs,
                durationMs = durationMs,
                rmsDbfs = -90f,
                slowEnv = FloatArray(0),
                onsetEnv = FloatArray(0),
                highOnsetEnv = FloatArray(0),
                claps = emptyList(),
                pcm16k = if (keepPcm) samples16k else null
            )
        }

        var totalSq = 0.0
        for (s in samples16k) {
            val x = s / 32768.0
            totalSq += x * x
        }
        val rmsDbfs = toDb(sqrt(totalSq / n.coerceAtLeast(1))).toFloat()

        val energyDb = FloatArray(frameCount)
        val highDb = FloatArray(frameCount)
        val aHigh = 1.0 - exp(-2.0 * PI * HIGH_PASS_CUTOFF_HZ / TARGET_SAMPLE_RATE.toDouble())
        var lp = 0.0
        var idx = 0
        for (f in 0 until frameCount) {
            var sumSq = 0.0
            var sumHighSq = 0.0
            for (k in 0 until samplesPerFrame) {
                val x = samples16k[idx++] / 32768.0
                lp += aHigh * (x - lp)
                val h = x - lp
                sumSq += x * x
                sumHighSq += h * h
            }
            energyDb[f] = toDb(sqrt(sumSq / samplesPerFrame)).toFloat()
            highDb[f] = toDb(sqrt(sumHighSq / samplesPerFrame)).toFloat()
        }

        // 慢包络：250ms 居中滑动平均（环境声 / 语音 / 音乐整体起伏）
        val slow = FloatArray(frameCount)
        val prefix = DoubleArray(frameCount + 1)
        for (f in 0 until frameCount) prefix[f + 1] = prefix[f] + energyDb[f]
        for (f in 0 until frameCount) {
            val lo = max(0, f - SLOW_ENV_HALF_WINDOW_FRAMES)
            val hi = min(frameCount - 1, f + SLOW_ENV_HALF_WINDOW_FRAMES)
            slow[f] = ((prefix[hi + 1] - prefix[lo]) / (hi - lo + 1)).toFloat()
        }

        // 起音包络：半波整流的能量一阶差分
        val onset = FloatArray(frameCount)
        val highOnset = FloatArray(frameCount)
        for (f in 1 until frameCount) {
            onset[f] = max(0f, energyDb[f] - energyDb[f - 1])
            highOnset[f] = max(0f, highDb[f] - highDb[f - 1])
        }

        val claps = detectClaps(energyDb, onset, highOnset, hopMs, config)
        return MulticamFeatures(
            frameCount = frameCount,
            frameHopMs = hopMs,
            durationMs = durationMs,
            rmsDbfs = rmsDbfs,
            slowEnv = slow,
            onsetEnv = onset,
            highOnsetEnv = highOnset,
            claps = claps,
            pcm16k = if (keepPcm) samples16k else null
        )
    }

    /** 便捷入口：直接对两段 16kHz 单声道 PCM 做端侧对齐估计。 */
    fun alignPcm(
        anchorPcm16k: ShortArray,
        candidatePcm16k: ShortArray,
        config: MulticamAlignerConfig = MulticamAlignerConfig()
    ): MulticamAlignEstimate {
        val a = extractFeatures(anchorPcm16k, keepPcm = config.enableWaveformRefine, config = config)
        val b = extractFeatures(candidatePcm16k, keepPcm = config.enableWaveformRefine, config = config)
        return align(a, b, config)
    }

    /** 对两段已提取特征做端侧对齐估计（基准特征可复用给多个候选机位）。 */
    fun align(
        anchor: MulticamFeatures,
        candidate: MulticamFeatures,
        config: MulticamAlignerConfig = MulticamAlignerConfig()
    ): MulticamAlignEstimate {
        val hopMs = config.frameHopMs
        val nA = anchor.frameCount
        val nB = candidate.frameCount
        if (nA < MIN_FRAMES || nB < MIN_FRAMES) {
            val reason = "音轨过短（不足 ${MIN_FRAMES * hopMs}ms），无法对齐"
            return invalidEstimate(MulticamAlignmentStatus.FAILED, audioAvailable = false, reason = reason)
        }
        if (anchor.rmsDbfs < config.silenceRmsDbfs || candidate.rmsDbfs < config.silenceRmsDbfs) {
            val silentSide = when {
                anchor.rmsDbfs < config.silenceRmsDbfs && candidate.rmsDbfs < config.silenceRmsDbfs -> "两段音频"
                anchor.rmsDbfs < config.silenceRmsDbfs -> "基准机位音频"
                else -> "候选机位音频"
            }
            val reason = String.format(
                Locale.US,
                "%s接近静音（RMS 低于 %.0f dBFS），无法用音频对齐",
                silentSide,
                config.silenceRmsDbfs
            )
            return invalidEstimate(MulticamAlignmentStatus.NO_AUDIO, audioAvailable = false, reason = reason)
        }

        val minOverlapFramesCfg = (config.minOverlapMs / hopMs).toInt().coerceAtLeast(1)
        val requiredOverlap = min(minOverlapFramesCfg, max(1, (min(nA, nB) * 3) / 5))
        var minLag = -(nB - requiredOverlap)
        var maxLag = nA - requiredOverlap
        config.maxOffsetSearchMs?.let { maxMs ->
            val maxFrames = (maxMs / hopMs).toInt().coerceAtLeast(0)
            minLag = max(minLag, -maxFrames)
            maxLag = min(maxLag, maxFrames)
        }
        if (minLag > maxLag) {
            val reason = "没有满足最短重叠 ${config.minOverlapMs}ms 的候选偏移"
            return invalidEstimate(MulticamAlignmentStatus.FAILED, audioAvailable = true, reason = reason)
        }

        val nfft = nextPow2(nA + nB - 1)
        val nccSlow = normalizedCrossCorrelation(anchor.slowEnv, candidate.slowEnv, nA, nB, minLag, maxLag, nfft)
        val nccOnset = normalizedCrossCorrelation(anchor.onsetEnv, candidate.onsetEnv, nA, nB, minLag, maxLag, nfft)
        val nccHigh = normalizedCrossCorrelation(anchor.highOnsetEnv, candidate.highOnsetEnv, nA, nB, minLag, maxLag, nfft)
        val lagCount = maxLag - minLag + 1
        val combined = DoubleArray(lagCount)
        val wSlow = config.slowEnvWeight
        val wOnset = config.onsetWeight
        val wHigh = config.highOnsetWeight
        for (i in 0 until lagCount) {
            combined[i] = wSlow * nccSlow[i] + wOnset * nccOnset[i] + wHigh * nccHigh[i]
        }
        val nccAtBest = Triple(nccSlow, nccOnset, nccHigh)

        // 1) 包络互相关全局峰
        var envIdx = 0
        for (i in 1 until lagCount) {
            val better = combined[i] > combined[envIdx] + 1e-12 ||
                (abs(combined[i] - combined[envIdx]) <= 1e-12 && abs(minLag + i) < abs(minLag + envIdx))
            if (better) envIdx = i
        }
        val envLagFrame = minLag + envIdx
        val envFracIdx = envIdx + parabolicDelta(combined, envIdx)
        val envOffsetMs = (minLag + envFracIdx) * hopMs
        val envPeak = combined[envIdx]

        // 2) 拍板声配对
        val anchorClaps = anchor.claps
        val candClaps = candidate.claps
        val clapMatch = matchClaps(anchorClaps, candClaps, config.clapToleranceMs)
        val clapTotal = max(anchorClaps.size, candClaps.size)

        var finalOffsetMs = envOffsetMs
        var finalIdx = envIdx
        var clapSupported = false
        var clapConflict = false
        var clapNote = ""
        if (clapMatch != null) {
            val clapFrame = (clapMatch.offsetMs / hopMs)
            val clapIdx = (clapFrame.roundToLong().toInt() - minLag).coerceIn(0, lagCount - 1)
            val lo = max(0, clapIdx - CLAP_LOCAL_SEARCH_FRAMES)
            val hi = min(lagCount - 1, clapIdx + CLAP_LOCAL_SEARCH_FRAMES)
            var localIdx = lo
            for (i in lo..hi) {
                if (combined[i] > combined[localIdx]) localIdx = i
                else if (combined[i] == combined[localIdx] && i == clapIdx) localIdx = i
            }
            val localFracIdx = localIdx + parabolicDelta(combined, localIdx)
            val localOffsetMs = (minLag + localFracIdx) * hopMs
            val localScore = combined[localIdx]
            val overlapAtClapMs = overlapMsAt(clapMatch.offsetMs, anchor.durationMs, candidate.durationMs)
            val clapInsideValidRange = overlapAtClapMs >= requiredOverlap * hopMs
            val nearClap = abs(localOffsetMs - clapMatch.offsetMs) <= CLAP_ENVELOPE_AGREE_MS && clapInsideValidRange
            val agreement = clapMatch.agreement

            when {
                nearClap && localScore >= max(0.30, 0.55 * envPeak) -> {
                    // 包络峰与拍板声一致：取拍板声附近的包络局部峰（比全局峰更贴近拍板声）
                    finalOffsetMs = localOffsetMs
                    finalIdx = localIdx
                    clapSupported = true
                    clapNote = String.format(
                        Locale.US,
                        "拍板声 %d/%d（配对一致，拍板声时间差中位数 %+.3fs，与包络峰相差 %.0fms）",
                        clapMatch.matchedCount,
                        clapTotal,
                        clapMatch.offsetMs / 1000.0,
                        abs(localOffsetMs - clapMatch.offsetMs)
                    )
                }
                clapMatch.matchedCount >= 3 && agreement >= 0.6f && clapInsideValidRange -> {
                    // 包络不明确但多个拍板声一致：以拍板声配对为准
                    finalOffsetMs = clapMatch.offsetMs
                    finalIdx = clapIdx
                    clapSupported = true
                    clapConflict = envPeak > localScore + 0.15
                    clapNote = String.format(
                        Locale.US,
                        "拍板声 %d/%d（%d 个拍板一致配对，包络峰 %s，以拍板声配对为准）",
                        clapMatch.matchedCount,
                        clapTotal,
                        clapMatch.matchedCount,
                        if (clapConflict) "位于其他位置、未采信" else "附近无明显峰"
                    )
                }
                else -> {
                    clapConflict = abs(envOffsetMs - clapMatch.offsetMs) > 200.0
                    clapNote = String.format(
                        Locale.US,
                        "拍板声 %d/%d（%s，未采信，保留包络互相关结果）",
                        clapMatch.matchedCount,
                        clapTotal,
                        if (clapConflict) "与包络互相关不一致" else "一致配对数不足"
                    )
                }
            }
        } else {
            clapNote = when {
                anchorClaps.isEmpty() && candClaps.isEmpty() -> "拍板声 0/0（两段均未检测到明显拍板声，仅依据环境 / 语音包络）"
                anchorClaps.isEmpty() || candClaps.isEmpty() -> String.format(
                    Locale.US,
                    "拍板声 0/%d（仅单侧检测到拍板声，不参与校验）",
                    clapTotal
                )
                else -> String.format(Locale.US, "拍板声 0/%d（未找到一致配对，不参与校验）", clapTotal)
            }
        }

        // 3) 指标（在最终偏移处）
        val peak = combined[finalIdx].coerceAtLeast(0.0)
        val exclusion = if (lagCount > 2 * PEAK_EXCLUSION_FRAMES + 4) PEAK_EXCLUSION_FRAMES else 2
        var second = 0.0
        var sumSide = 0.0
        var sumSideSq = 0.0
        var sideCount = 0
        for (i in 0 until lagCount) {
            if (abs(i - finalIdx) <= exclusion) continue
            val v = combined[i]
            if (v > second) second = v
            sumSide += v
            sumSideSq += v * v
            sideCount++
        }
        val margin = (peak - second).coerceAtLeast(0.0)
        var psr = 0.0
        if (sideCount >= 4) {
            val mean = sumSide / sideCount
            val variance = (sumSideSq / sideCount - mean * mean).coerceAtLeast(0.0)
            val std = sqrt(variance)
            if (std > 1e-6) psr = ((peak - mean) / std).coerceIn(0.0, 99.0)
        }

        var preciseOffsetMs = finalOffsetMs

        // 4) 局部波形互相关微调（样本级）
        var waveformRefined = false
        var waveformCorr = 0f
        var waveformNote = "波形微调未启用（未保留 PCM）"
        if (config.enableWaveformRefine) {
            val aPcm = anchor.pcm16k
            val bPcm = candidate.pcm16k
            if (aPcm != null && bPcm != null && aPcm.isNotEmpty() && bPcm.isNotEmpty()) {
                val refined = refineWithWaveform(aPcm, bPcm, preciseOffsetMs, config)
                if (refined != null && refined.corr >= config.waveformMinCorr) {
                    val deltaMs = refined.offsetMs - preciseOffsetMs
                    preciseOffsetMs = refined.offsetMs
                    waveformRefined = true
                    waveformCorr = refined.corr
                    waveformNote = String.format(
                        Locale.US,
                        "波形微调 %+.1fms（0.75s 窗口归一化波形相关 %.2f）",
                        deltaMs,
                        refined.corr
                    )
                } else {
                    waveformNote = String.format(
                        Locale.US,
                        "波形微调未采用（最佳归一化相关 %.2f < %.2f，保留包络估计）",
                        refined?.corr ?: 0f,
                        config.waveformMinCorr
                    )
                }
            } else {
                waveformNote = "波形微调跳过（缺少 16kHz PCM）"
            }
        }

        val offsetMs = preciseOffsetMs.roundToLong()
        val overlapMs = overlapMsAt(preciseOffsetMs, anchor.durationMs, candidate.durationMs)

        // 5) 置信度（启发式规则分，0..1）：
        //    基础分 = 0.55×峰值项 + 0.20×次峰间隔项 + 0.15×旁瓣比项 + 0.10×重叠时长项；
        //    再乘以「区分度门控」（0.45 + 0.55×区分度，区分度 = 0.55×次峰间隔项 + 0.45×旁瓣比项），
        //    使「相关性尚可但没有明显尖峰」的偶然对齐无法获得高置信度；
        //    拍板声一致时最高 +25%，冲突时 ×0.80；样本级波形微调成功时最高 +8%。
        val peakTerm = clamp01((peak - 0.15) / 0.55)
        val marginTerm = clamp01(margin / 0.15)
        val psrTerm = clamp01((psr - 2.5) / 5.0)
        val overlapTerm = clamp01((overlapMs - 1000.0) / 5000.0)
        val baseScore = 0.55 * peakTerm + 0.20 * marginTerm + 0.15 * psrTerm + 0.10 * overlapTerm
        val distinctiveness = 0.55 * marginTerm + 0.45 * psrTerm
        var confidence = (baseScore * (0.45 + 0.55 * distinctiveness)).toFloat()
        if (clapSupported && clapMatch != null) {
            val agree = clamp01(clapMatch.agreement.toDouble())
            val countFactor = if (clapMatch.matchedCount >= 2) 1.0 else 0.6
            val clapTerm = (0.35 + 0.65 * agree) * countFactor
            confidence += (1f - confidence) * 0.25f * clapTerm.toFloat()
        } else if (clapConflict) {
            confidence *= 0.80f
        }
        if (waveformRefined) {
            val corrTerm = clamp01(((waveformCorr - config.waveformMinCorr) / 0.40f).toDouble()).toFloat()
            confidence += (1f - confidence) * 0.08f * corrTerm
        }
        confidence = confidence.coerceIn(0f, 0.98f)

        val status = when {
            confidence >= config.alignedThreshold -> MulticamAlignmentStatus.ALIGNED
            confidence >= config.lowThreshold -> MulticamAlignmentStatus.LOW_CONFIDENCE
            else -> MulticamAlignmentStatus.FAILED
        }

        // 6) 可解释依据
        val (nSlow, nOnset, nHigh) = nccAtBest
        val peakSlow = nSlow[finalIdx]
        val peakOnset = nOnset[finalIdx]
        val peakHigh = nHigh[finalIdx]
        val evidence = buildString {
            append(
                String.format(
                    Locale.US,
                    "包络互相关：合成峰 %.2f（慢包络 %.2f / 起音 %.2f / 高频起音 %.2f，权重 %.2f/%.2f/%.2f）；次峰间隔 %.2f，峰值旁瓣比 %.1f；重叠 %.1fs；%s；%s",
                    peak,
                    peakSlow,
                    peakOnset,
                    peakHigh,
                    wSlow,
                    wOnset,
                    wHigh,
                    margin,
                    psr,
                    overlapMs / 1000.0,
                    clapNote,
                    waveformNote
                )
            )
            if (status == MulticamAlignmentStatus.FAILED) {
                append("；置信度低于 ${String.format(Locale.US, "%.2f", config.lowThreshold)}，未找到可靠对齐，请手动微调偏移")
            } else if (status == MulticamAlignmentStatus.LOW_CONFIDENCE) {
                append("；置信度偏低（< ${String.format(Locale.US, "%.2f", config.alignedThreshold)}），建议手动微调确认")
            }
        }

        return MulticamAlignEstimate(
            valid = true,
            offsetMs = offsetMs,
            preciseOffsetMs = preciseOffsetMs,
            confidence = confidence,
            status = status,
            audioAvailable = true,
            peakScore = peak.toFloat(),
            peakMargin = margin.toFloat(),
            peakToSidelobe = psr.toFloat(),
            overlapMs = overlapMs,
            clapMatched = clapMatch?.matchedCount ?: 0,
            clapTotal = clapTotal,
            clapSupported = clapSupported,
            clapConflict = clapConflict,
            waveformRefined = waveformRefined,
            waveformCorr = waveformCorr,
            reason = "",
            evidence = evidence
        )
    }

    // ------------------------------------------------------------------
    // 拍板声 / 强瞬态检测
    // ------------------------------------------------------------------

    internal fun detectClaps(
        energyDb: FloatArray,
        onsetEnv: FloatArray,
        highOnsetEnv: FloatArray,
        hopMs: Int,
        config: MulticamAlignerConfig = MulticamAlignerConfig()
    ): List<MulticamClap> {
        val n = energyDb.size
        if (n < 14) return emptyList()
        data class Candidate(val frame: Int, val rise: Float, val highRise: Float, val decay: Float)

        val candidates = ArrayList<Candidate>()
        val neighborhood = max(1, 40 / hopMs) // ±40ms 内取起音局部最大
        for (i in 1 until n) {
            val rise = onsetEnv[i]
            val highRise = highOnsetEnv[i]
            if (rise < config.clapMinRiseDb || highRise < config.clapMinHighRiseDb) continue
            var isLocalMax = true
            val lo = max(1, i - neighborhood)
            val hi = min(n - 1, i + neighborhood)
            for (j in lo..hi) {
                if (j != i && onsetEnv[j] > rise + 1e-4f) {
                    isLocalMax = false
                    break
                }
            }
            if (!isLocalMax) continue
            var peak = energyDb[i]
            val peakEnd = min(n - 1, i + max(1, 30 / hopMs))
            for (j in i..peakEnd) if (energyDb[j] > peak) peak = energyDb[j]
            val tailStart = i + 80 / hopMs
            val tailEnd = min(n - 1, i + 200 / hopMs)
            if (tailEnd - tailStart < 3) continue
            val tail = median(energyDb, tailStart, tailEnd)
            val decay = peak - tail
            if (decay < config.clapMinDecayDb) continue
            candidates.add(Candidate(i, rise, highRise, decay))
        }

        val accepted = ArrayList<MulticamClap>()
        val sorted = candidates.sortedWith(
            compareByDescending<Candidate> { it.rise + it.decay }.thenBy { it.frame }
        )
        for (c in sorted) {
            val tMs = c.frame.toLong() * hopMs
            if (accepted.none { abs(it.timeMs - tMs) < config.clapMinSpacingMs }) {
                accepted.add(
                    MulticamClap(
                        timeMs = tMs,
                        riseDb = c.rise,
                        highRiseDb = c.highRise,
                        decayDb = c.decay
                    )
                )
            }
            if (accepted.size >= config.maxClaps) break
        }
        return accepted.sortedBy { it.timeMs }
    }

    // ------------------------------------------------------------------
    // 拍板声配对
    // ------------------------------------------------------------------

    internal data class ClapMatchResult(
        val offsetMs: Double,
        val matchedCount: Int,
        val agreement: Float
    )

    /**
     * 拍板声时间差投票：对每对 (基准拍板 a, 候选拍板 b) 投票 `a.timeMs - b.timeMs`，
     * 取容差 ±[toleranceMs] 内票数最多的簇，再按与簇中位数接近程度做一对一配对，返回配对中位数偏移。
     */
    internal fun matchClaps(
        anchorClaps: List<MulticamClap>,
        candClaps: List<MulticamClap>,
        toleranceMs: Long = 35L
    ): ClapMatchResult? {
        if (anchorClaps.isEmpty() || candClaps.isEmpty()) return null
        data class Vote(val voteMs: Long, val ai: Int, val bi: Int)
        val votes = ArrayList<Vote>(anchorClaps.size * candClaps.size)
        for (ai in anchorClaps.indices) {
            for (bi in candClaps.indices) {
                votes.add(Vote(anchorClaps[ai].timeMs - candClaps[bi].timeMs, ai, bi))
            }
        }
        votes.sortWith(compareBy<Vote> { it.voteMs }.thenBy { it.ai }.thenBy { it.bi })

        var bestStart = 0
        var bestCount = 0
        var bestSpread = Long.MAX_VALUE
        var end = 0
        for (start in votes.indices) {
            if (end < start) end = start
            while (end < votes.size && votes[end].voteMs - votes[start].voteMs <= toleranceMs) end++
            val count = end - start
            val spread = votes[end - 1].voteMs - votes[start].voteMs
            if (count > bestCount || (count == bestCount && count > 0 && spread < bestSpread)) {
                bestCount = count
                bestStart = start
                bestSpread = spread
            }
        }
        if (bestCount <= 0) return null
        val cluster = votes.subList(bestStart, bestStart + bestCount)
        val clusterMedian = medianLong(cluster.map { it.voteMs })

        // 一对一配对：按与簇中位数的距离升序贪心
        val ordered = cluster.sortedWith(
            compareBy<Vote> { abs(it.voteMs - clusterMedian) }.thenBy { it.ai }.thenBy { it.bi }
        )
        val usedA = HashSet<Int>()
        val usedB = HashSet<Int>()
        val matched = ArrayList<Long>()
        for (v in ordered) {
            if (v.ai in usedA || v.bi in usedB) continue
            usedA.add(v.ai)
            usedB.add(v.bi)
            matched.add(v.voteMs)
        }
        if (matched.isEmpty()) return null
        val matchedSorted = matched.sorted()
        val offset = if (matchedSorted.size % 2 == 1) {
            matchedSorted[matchedSorted.size / 2].toDouble()
        } else {
            (matchedSorted[matchedSorted.size / 2 - 1] + matchedSorted[matchedSorted.size / 2]) / 2.0
        }
        val denom = min(anchorClaps.size, candClaps.size).coerceAtLeast(1)
        return ClapMatchResult(
            offsetMs = offset,
            matchedCount = matched.size,
            agreement = matched.size.toFloat() / denom.toFloat()
        )
    }

    // ------------------------------------------------------------------
    // 局部波形互相关微调
    // ------------------------------------------------------------------

    internal data class WaveformRefineResult(val offsetMs: Double, val corr: Float)

    /**
     * 在粗偏移 ±[MulticamAlignerConfig.waveformSearchMs] 内，取重叠区能量最大的窗口做去均值归一化波形互相关；
     * 返回相关最高处的样本级偏移。重叠不足 100ms 或 PCM 缺失时返回 null。
     */
    internal fun refineWithWaveform(
        anchorPcm16k: ShortArray,
        candidatePcm16k: ShortArray,
        coarseOffsetMs: Double,
        config: MulticamAlignerConfig
    ): WaveformRefineResult? {
        val nA = anchorPcm16k.size
        val nC = candidatePcm16k.size
        val sr = TARGET_SAMPLE_RATE.toDouble()
        val coarseSamples = coarseOffsetMs * sr / 1000.0
        val overlapAStart = max(0, floor(coarseSamples + 1e-6).toInt())
        val overlapAEnd = min(nA, floor(coarseSamples + nC).toInt())
        val overlapLen = overlapAEnd - overlapAStart
        if (overlapLen < 1600) return null
        val window = min(config.waveformWindowSamples, overlapLen)
        if (window < 800) return null

        // 候选窗口起点（以基准样本计）：枚举再取能量最大者，避免落在纯静音段
        val anchorPrefixSq = DoubleArray(nA + 1)
        for (i in 0 until nA) {
            val v = anchorPcm16k[i].toDouble()
            anchorPrefixSq[i + 1] = anchorPrefixSq[i] + v * v
        }
        var bestAStart = overlapAStart
        var bestEnergy = -1.0
        val step = max(1, window / 2)
        var pos = overlapAStart
        while (true) {
            val energy = anchorPrefixSq[pos + window] - anchorPrefixSq[pos]
            if (energy > bestEnergy) {
                bestEnergy = energy
                bestAStart = pos
            }
            if (pos + window >= overlapAEnd) break
            pos = min(pos + step, overlapAEnd - window)
        }
        if (bestEnergy <= 1e-6) return null

        val candPrefix = DoubleArray(nC + 1)
        val candPrefixSq = DoubleArray(nC + 1)
        for (i in 0 until nC) {
            val v = candidatePcm16k[i].toDouble()
            candPrefix[i + 1] = candPrefix[i] + v
            candPrefixSq[i + 1] = candPrefixSq[i] + v * v
        }
        val anchorPrefix = DoubleArray(nA + 1)
        for (i in 0 until nA) {
            anchorPrefix[i + 1] = anchorPrefix[i] + anchorPcm16k[i].toDouble()
        }
        val sumA = anchorPrefix[bestAStart + window] - anchorPrefix[bestAStart]
        val sumA2 = anchorPrefixSq[bestAStart + window] - anchorPrefixSq[bestAStart]
        val varA = sumA2 - sumA * sumA / window
        if (varA <= 1e-6) return null

        val searchSamples = (config.waveformSearchMs * TARGET_SAMPLE_RATE / 1000).coerceAtLeast(0)
        val baseB = (bestAStart - coarseSamples).roundToLong().toInt()
        var bestDelta = 0
        var bestCorr = -2.0
        for (delta in -searchSamples..searchSamples) {
            val bStart = baseB + delta
            if (bStart < 0 || bStart + window > nC) continue
            val sumB = candPrefix[bStart + window] - candPrefix[bStart]
            val sumB2 = candPrefixSq[bStart + window] - candPrefixSq[bStart]
            val varB = sumB2 - sumB * sumB / window
            if (varB <= 1e-6) continue
            var dot = 0.0
            var i = 0
            // 4 路展开降低循环开销
            while (i + 3 < window) {
                dot += anchorPcm16k[bestAStart + i] * candidatePcm16k[bStart + i] +
                    anchorPcm16k[bestAStart + i + 1] * candidatePcm16k[bStart + i + 1] +
                    anchorPcm16k[bestAStart + i + 2] * candidatePcm16k[bStart + i + 2] +
                    anchorPcm16k[bestAStart + i + 3] * candidatePcm16k[bStart + i + 3]
                i += 4
            }
            while (i < window) {
                dot += anchorPcm16k[bestAStart + i] * candidatePcm16k[bStart + i]
                i++
            }
            val cov = dot - sumA * sumB / window
            val corr = cov / sqrt(varA * varB)
            if (corr > bestCorr + 1e-9 || (abs(corr - bestCorr) <= 1e-9 && abs(delta) < abs(bestDelta))) {
                bestCorr = corr
                bestDelta = delta
            }
        }
        if (bestCorr < -1.0) return null
        val finalBStart = baseB + bestDelta
        val refinedOffsetMs = (bestAStart - finalBStart) * 1000.0 / sr
        return WaveformRefineResult(offsetMs = refinedOffsetMs, corr = bestCorr.coerceIn(-1.0, 1.0).toFloat())
    }

    // ------------------------------------------------------------------
    // 数值工具
    // ------------------------------------------------------------------

    private fun invalidEstimate(
        status: MulticamAlignmentStatus,
        audioAvailable: Boolean,
        reason: String
    ): MulticamAlignEstimate = MulticamAlignEstimate(
        valid = false,
        offsetMs = 0L,
        preciseOffsetMs = 0.0,
        confidence = 0f,
        status = status,
        audioAvailable = audioAvailable,
        peakScore = 0f,
        peakMargin = 0f,
        peakToSidelobe = 0f,
        overlapMs = 0L,
        clapMatched = 0,
        clapTotal = 0,
        clapSupported = false,
        clapConflict = false,
        waveformRefined = false,
        waveformCorr = 0f,
        reason = reason,
        evidence = reason
    )

    internal fun overlapMsAt(offsetMs: Double, anchorDurationMs: Long, candDurationMs: Long): Long {
        val start = max(0.0, offsetMs)
        val end = min(anchorDurationMs.toDouble(), offsetMs + candDurationMs.toDouble())
        return (end - start).coerceAtLeast(0.0).roundToLong()
    }

    private fun toDb(value: Double): Double {
        if (value <= 1e-5) return DB_FLOOR
        return max(DB_FLOOR, 20.0 * log10(value))
    }

    private fun clamp01(v: Double): Double = when {
        v.isNaN() -> 0.0
        v < 0.0 -> 0.0
        v > 1.0 -> 1.0
        else -> v
    }

    /** 抛物线插值：返回峰值相对整数索引的偏移量（-0.5..0.5）。 */
    internal fun parabolicDelta(values: DoubleArray, idx: Int): Double {
        if (idx <= 0 || idx >= values.size - 1) return 0.0
        val y0 = values[idx - 1]
        val y1 = values[idx]
        val y2 = values[idx + 1]
        val denom = y0 - 2.0 * y1 + y2
        if (abs(denom) < 1e-12) return 0.0
        return (0.5 * (y0 - y2) / denom).coerceIn(-0.5, 0.5)
    }

    private fun median(values: FloatArray, from: Int, toInclusive: Int): Float {
        val len = toInclusive - from + 1
        if (len <= 0) return DB_FLOOR.toFloat()
        val copy = FloatArray(len) { values[from + it] }
        copy.sort()
        return if (len % 2 == 1) copy[len / 2] else (copy[len / 2 - 1] + copy[len / 2]) / 2f
    }

    private fun medianLong(values: List<Long>): Long {
        val sorted = values.sorted()
        val n = sorted.size
        return if (n % 2 == 1) sorted[n / 2] else (sorted[n / 2 - 1] + sorted[n / 2]) / 2L
    }

    private fun nextPow2(v: Int): Int {
        var p = 1
        while (p < v) p = p shl 1
        return p
    }

    /**
     * 对两路特征做「去均值归一化互相关」：返回 lag ∈ [minLag, maxLag] 的 NCC 值（索引 = lag - minLag）。
     * 使用基 2 FFT 计算线性互相关，再用前缀和 O(1) 取每个 lag 重叠段的均值 / 方差。
     * lag 语义：A[t] 对应 B[t - lag]；首尾不重叠部分按 0 处理且不计入统计。
     */
    internal fun normalizedCrossCorrelation(
        a: FloatArray,
        b: FloatArray,
        nA: Int,
        nB: Int,
        minLag: Int,
        maxLag: Int,
        nfft: Int
    ): DoubleArray {
        val aRe = DoubleArray(nfft)
        val aIm = DoubleArray(nfft)
        val bRe = DoubleArray(nfft)
        val bIm = DoubleArray(nfft)
        for (i in 0 until nA) aRe[i] = a[i].toDouble()
        for (i in 0 until nB) bRe[i] = b[nB - 1 - i].toDouble()
        fft(aRe, aIm, invert = false)
        fft(bRe, bIm, invert = false)
        for (k in 0 until nfft) {
            val re = aRe[k] * bRe[k] - aIm[k] * bIm[k]
            val im = aRe[k] * bIm[k] + aIm[k] * bRe[k]
            aRe[k] = re
            aIm[k] = im
        }
        fft(aRe, aIm, invert = true)

        val pA = DoubleArray(nA + 1)
        val pA2 = DoubleArray(nA + 1)
        for (i in 0 until nA) {
            val v = a[i].toDouble()
            pA[i + 1] = pA[i] + v
            pA2[i + 1] = pA2[i] + v * v
        }
        val pB = DoubleArray(nB + 1)
        val pB2 = DoubleArray(nB + 1)
        for (i in 0 until nB) {
            val v = b[i].toDouble()
            pB[i + 1] = pB[i] + v
            pB2[i + 1] = pB2[i] + v * v
        }

        val out = DoubleArray(maxLag - minLag + 1)
        for (lag in minLag..maxLag) {
            val aS = max(0, lag)
            val aE = min(nA, nB + lag)
            val m = (aE - aS).toDouble()
            if (m < 1.0) continue
            val bS = aS - lag
            val bE = aE - lag
            val sA = pA[aE] - pA[aS]
            val sA2 = pA2[aE] - pA2[aS]
            val sB = pB[bE] - pB[bS]
            val sB2 = pB2[bE] - pB2[bS]
            val varA = sA2 - sA * sA / m
            val varB = sB2 - sB * sB / m
            if (varA <= 1e-9 * m || varB <= 1e-9 * m) continue
            val dot = aRe[lag + nB - 1]
            val cov = dot - sA * sB / m
            out[lag - minLag] = (cov / sqrt(varA * varB)).coerceIn(-1.0, 1.0)
        }
        return out
    }

    /** 原地基 2 迭代 FFT（长度须为 2 的幂）。 */
    internal fun fft(re: DoubleArray, im: DoubleArray, invert: Boolean) {
        val n = re.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j xor bit
            if (i < j) {
                val tr = re[i]; re[i] = re[j]; re[j] = tr
                val ti = im[i]; im[i] = im[j]; im[j] = ti
            }
        }
        var len = 2
        while (len <= n) {
            val ang = 2.0 * PI / len * (if (invert) 1.0 else -1.0)
            val wRe = cos(ang)
            val wIm = sin(ang)
            val half = len shr 1
            var i = 0
            while (i < n) {
                var curRe = 1.0
                var curIm = 0.0
                for (k in 0 until half) {
                    val uRe = re[i + k]
                    val uIm = im[i + k]
                    val vRe = re[i + k + half] * curRe - im[i + k + half] * curIm
                    val vIm = re[i + k + half] * curIm + im[i + k + half] * curRe
                    re[i + k] = uRe + vRe
                    im[i + k] = uIm + vIm
                    re[i + k + half] = uRe - vRe
                    im[i + k + half] = uIm - vIm
                    val nextRe = curRe * wRe - curIm * wIm
                    curIm = curRe * wIm + curIm * wRe
                    curRe = nextRe
                }
                i += len
            }
            len = len shl 1
        }
        if (invert) {
            val inv = 1.0 / n
            for (i in 0 until n) {
                re[i] *= inv
                im[i] *= inv
            }
        }
    }
}
