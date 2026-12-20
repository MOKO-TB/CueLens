package com.cuelens.app.command

import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** 端点切分得到的一句短口令音频（默认 16kHz 单声道 16-bit PCM，含句首预卷与句尾保护余量）。 */
class VoiceUtterance(
    val pcm16k: ShortArray,
    val speechMs: Int,
    val peakRms: Float,
    val sampleRate: Int = 16_000
) {
    val sampleCount: Int get() = pcm16k.size
    val durationMs: Int get() = ((pcm16k.size.toLong() * 1000L) / sampleRate.coerceAtLeast(1)).toInt()
}

/**
 * 纯 Kotlin 低功耗语音端点切分器（能量 VAD，可直接 JVM 单测）。
 *
 * 低功耗设计：音频流只做 20ms 帧的 RMS 能量统计与环形缓冲，**静音 / 普通背景声不触发任何 ASR 推理**；
 * 只有检测到“连续 2 帧超过自适应阈值 → 说话”，并且“尾部静音 ≥ 320ms 或说话已满 2.4 秒”时，
 * 才切出一句 16kHz 单声道短音频（≤ 约 2.4 秒）交给端侧离线 ASR 做一次短句识别。
 *
 * 规则：
 * - 自适应底噪：会话起始前 [calibrationFrames] 帧只校准底噪不检测；之后静音帧按 [noiseAdaptRate] 慢速跟踪底噪，
 *   底噪夹取在 [noiseFloorMin, noiseFloorMax]；语音门限 = max([minSpeechRms], 底噪 × [noiseMultiplier])。
 * - 句首预卷 [preRollMs]、句尾保护 [postRollMs]；有效语音帧不足 [minSpeechMs] 丢弃（如短促杂音）。
 * - 达到 [maxUtteranceMs] 的连续高能量段：若帧能量起伏很小（变异系数 < [steadyNoiseMaxCv]，类似风扇 / 风噪等稳态噪声），
 *   不上送 ASR，而是抬高底噪后丢弃；只有能量起伏明显（像连续说话）才切出。
 * - 每次切句（含丢弃）后进入 [refractoryMs] 不应期，避免同一句话尾音被重复切分。
 * - 支持任意分块长度流式调用 [feed]，跨分块结果与整段输入一致。
 */
class VoiceCommandSegmenter(
    val sampleRate: Int = 16_000,
    val frameMs: Int = 20,
    val maxUtteranceMs: Int = 2_400,
    val preRollMs: Int = 240,
    val postRollMs: Int = 120,
    val trailingSilenceMs: Int = 320,
    val refractoryMs: Int = 400,
    val minSpeechMs: Int = 140,
    val speechStartFrames: Int = 2,
    val minSpeechRms: Float = 320f,
    val noiseMultiplier: Float = 3.0f,
    val noiseFloorInit: Float = 80f,
    val noiseFloorMin: Float = 60f,
    val noiseFloorMax: Float = 1_200f,
    val noiseAdaptRate: Float = 0.08f,
    val calibrationFrames: Int = 3,
    val steadyNoiseMaxCv: Float = 0.35f,
    val steadyNoiseFloorFactor: Float = 0.60f
) {
    init {
        require(sampleRate > 0) { "sampleRate 必须为正数" }
        require(frameMs > 0) { "frameMs 必须为正数" }
        require(speechStartFrames >= 1) { "speechStartFrames 至少为 1" }
    }

    private val frameSamples = ((sampleRate.toLong() * frameMs) / 1000L).toInt().coerceAtLeast(32)
    private val preRollFrames = (preRollMs / frameMs).coerceAtLeast(0)
    private val preRollSamples = preRollFrames * frameSamples
    private val postRollFrames = (postRollMs / frameMs).coerceAtLeast(0)
    private val postRollSamples = postRollFrames * frameSamples
    private val maxUtteranceSamples =
        (((sampleRate.toLong() * maxUtteranceMs) / 1000L) / frameSamples).toInt().coerceAtLeast(1) * frameSamples
    private val trailingSilenceFrames = ((trailingSilenceMs + frameMs - 1) / frameMs).coerceAtLeast(1)
    private val refractoryFrames = (refractoryMs / frameMs).coerceAtLeast(0)
    private val minSpeechFramesNeeded = ((minSpeechMs + frameMs - 1) / frameMs).coerceAtLeast(1)
    private val calibrationFrameCount = calibrationFrames.coerceAtLeast(0)

    private val ringCapacity = (preRollFrames + speechStartFrames + 2).coerceAtLeast(1) * frameSamples
    private val ring = ShortArray(ringCapacity)
    private var ringWrite = 0
    private var ringCount = 0

    private val frameBuf = ShortArray(frameSamples)
    private var frameFill = 0

    private val uttBuf = ShortArray(maxUtteranceSamples + frameSamples + postRollSamples + frameSamples)
    private var uttLen = 0

    private var inSpeech = false
    private var candidateFrames = 0
    private var candidatePeakRms = 0f
    private var speechFrames = 0
    private var silenceRun = 0
    private var lastSpeechLen = 0
    private var peakRms = 0f
    private var refractoryLeft = 0
    private var warmupLeft = calibrationFrameCount

    private var rmsSum = 0.0
    private var rmsSqSum = 0.0
    private var rmsFrames = 0

    private var noiseFloor: Float = noiseFloorInit.coerceIn(noiseFloorMin, noiseFloorMax)

    /** 因“连续平稳高能量（疑似稳态噪声）”而丢弃的上送次数（供日志 / 单测观察，不参与业务判定）。 */
    var steadyNoiseRejects: Int = 0
        private set

    val currentNoiseFloor: Float get() = noiseFloor
    val currentThreshold: Float get() = max(minSpeechRms, noiseFloor * noiseMultiplier)
    val isInSpeech: Boolean get() = inSpeech

    /**
     * 流式喂入任意长度 PCM 块，返回本次调用新切出的完整短句（通常为空或 1 条）。
     */
    fun feed(samples: ShortArray, offset: Int = 0, length: Int = samples.size - offset): List<VoiceUtterance> {
        val out = ArrayList<VoiceUtterance>(1)
        val start = offset.coerceAtLeast(0)
        val end = (start + length.coerceAtLeast(0)).coerceAtMost(samples.size)
        var i = start
        while (i < end) {
            val take = min(frameSamples - frameFill, end - i)
            System.arraycopy(samples, i, frameBuf, frameFill, take)
            frameFill += take
            i += take
            if (frameFill == frameSamples) {
                frameFill = 0
                processFrame(frameBuf, out)
            }
        }
        return out
    }

    /** 清空全部会话状态（含底噪与校准），下次使用从零开始。 */
    fun reset() {
        ring.fill(0)
        ringWrite = 0
        ringCount = 0
        frameBuf.fill(0)
        frameFill = 0
        uttBuf.fill(0)
        uttLen = 0
        inSpeech = false
        candidateFrames = 0
        candidatePeakRms = 0f
        speechFrames = 0
        silenceRun = 0
        lastSpeechLen = 0
        peakRms = 0f
        refractoryLeft = 0
        warmupLeft = calibrationFrameCount
        noiseFloor = clampNoise(noiseFloorInit)
        rmsSum = 0.0
        rmsSqSum = 0.0
        rmsFrames = 0
        steadyNoiseRejects = 0
    }

    private fun processFrame(frame: ShortArray, out: MutableList<VoiceUtterance>) {
        val rms = computeRms(frame)
        pushRing(frame)

        if (warmupLeft > 0) {
            // 会话起始校准：前几帧直接作为底噪估计，不触发检测，避免把设备底噪 / 环境声当口令
            noiseFloor = if (warmupLeft == calibrationFrameCount) {
                clampNoise(rms)
            } else {
                clampNoise(max(noiseFloorMin, (noiseFloor + rms) * 0.5f))
            }
            warmupLeft--
            return
        }

        val threshold = currentThreshold
        if (refractoryLeft > 0) {
            refractoryLeft--
            if (rms < threshold) adaptNoise(rms)
            return
        }

        if (!inSpeech) {
            if (rms >= threshold) {
                candidateFrames++
                if (rms > candidatePeakRms) candidatePeakRms = rms
                if (candidateFrames >= speechStartFrames) beginUtterance()
            } else {
                candidateFrames = 0
                candidatePeakRms = 0f
                adaptNoise(rms)
            }
            return
        }

        appendUtterance(frame)
        rmsSum += rms
        rmsSqSum += rms.toDouble() * rms
        rmsFrames++
        if (rms > peakRms) peakRms = rms
        if (rms >= threshold) {
            speechFrames++
            silenceRun = 0
            lastSpeechLen = uttLen
        } else {
            silenceRun++
        }

        if (uttLen >= maxUtteranceSamples) {
            finishMaxLength(out)
        } else if (silenceRun >= trailingSilenceFrames) {
            finishBySilence(out)
        }
    }

    private fun beginUtterance() {
        inSpeech = true
        speechFrames = candidateFrames
        silenceRun = 0
        peakRms = candidatePeakRms
        val lead = min(ringCount, preRollSamples)
        copyRingTail(lead)
        lastSpeechLen = uttLen
        rmsSum = 0.0
        rmsSqSum = 0.0
        rmsFrames = 0
        candidateFrames = 0
        candidatePeakRms = 0f
    }

    private fun copyRingTail(count: Int) {
        if (count <= 0) {
            uttLen = 0
            return
        }
        var start = ringWrite - count
        if (start < 0) start += ringCapacity
        val first = min(count, ringCapacity - start)
        System.arraycopy(ring, start, uttBuf, 0, first)
        if (first < count) System.arraycopy(ring, 0, uttBuf, first, count - first)
        uttLen = count
    }

    private fun appendUtterance(frame: ShortArray) {
        if (uttLen + frameSamples <= uttBuf.size) {
            System.arraycopy(frame, 0, uttBuf, uttLen, frameSamples)
            uttLen += frameSamples
        }
    }

    private fun finishBySilence(out: MutableList<VoiceUtterance>) {
        val spokenFrames = speechFrames
        if (spokenFrames >= minSpeechFramesNeeded) {
            val endLen = min(uttLen, lastSpeechLen + postRollSamples)
                .coerceAtMost(maxUtteranceSamples)
                .coerceAtLeast(1)
            emit(out, endLen, spokenFrames * frameMs)
        }
        resetUtterance()
    }

    private fun finishMaxLength(out: MutableList<VoiceUtterance>) {
        val spokenFrames = speechFrames
        val mean = if (rmsFrames > 0) rmsSum / rmsFrames else 0.0
        val variance = if (rmsFrames > 0) (rmsSqSum / rmsFrames - mean * mean).coerceAtLeast(0.0) else 0.0
        val cv = if (mean > 1e-3) sqrt(variance) / mean else 0.0
        val steadyNoise = rmsFrames >= 4 && cv < steadyNoiseMaxCv && mean >= minSpeechRms
        if (steadyNoise) {
            // 连续平稳高能量（风扇 / 风噪 / 引擎等）：不像有起伏的语音，抬高底噪并丢弃，避免持续空跑 ASR
            steadyNoiseRejects++
            noiseFloor = clampNoise(max(noiseFloor, (mean * steadyNoiseFloorFactor).toFloat()))
        } else if (spokenFrames >= minSpeechFramesNeeded) {
            val endLen = min(uttLen, maxUtteranceSamples).coerceAtLeast(1)
            emit(out, endLen, spokenFrames * frameMs)
        }
        resetUtterance()
    }

    private fun emit(out: MutableList<VoiceUtterance>, len: Int, speechMs: Int) {
        out.add(
            VoiceUtterance(
                pcm16k = uttBuf.copyOf(len),
                speechMs = speechMs,
                peakRms = peakRms,
                sampleRate = sampleRate
            )
        )
    }

    private fun resetUtterance() {
        inSpeech = false
        candidateFrames = 0
        candidatePeakRms = 0f
        speechFrames = 0
        silenceRun = 0
        lastSpeechLen = 0
        peakRms = 0f
        uttLen = 0
        rmsSum = 0.0
        rmsSqSum = 0.0
        rmsFrames = 0
        refractoryLeft = refractoryFrames
    }

    private fun adaptNoise(rms: Float) {
        noiseFloor = clampNoise(noiseFloor + (rms - noiseFloor) * noiseAdaptRate)
    }

    private fun clampNoise(value: Float): Float = value.coerceIn(noiseFloorMin, noiseFloorMax)

    private fun computeRms(frame: ShortArray): Float {
        var sum = 0.0
        for (i in frame.indices) {
            val v = frame[i].toDouble()
            sum += v * v
        }
        return sqrt(sum / frame.size).toFloat()
    }

    private fun pushRing(frame: ShortArray) {
        val first = min(frameSamples, ringCapacity - ringWrite)
        System.arraycopy(frame, 0, ring, ringWrite, first)
        if (first < frameSamples) System.arraycopy(frame, first, ring, 0, frameSamples - first)
        ringWrite += frameSamples
        if (ringWrite >= ringCapacity) ringWrite -= ringCapacity
        ringCount = min(ringCapacity, ringCount + frameSamples)
    }
}
