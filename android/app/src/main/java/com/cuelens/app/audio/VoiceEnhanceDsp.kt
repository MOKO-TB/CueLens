package com.cuelens.app.audio

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.tanh

/**
 * 端侧基础人声增强 / 降噪（纯 DSP，非 AI 模型；纯 Kotlin，无 Android 依赖，可直接 JVM 单测）。
 *
 * 处理链（单声道、零延迟、逐样本流式，适用于长音频分块处理）：
 * 1. 二阶高通滤波（默认 80Hz）：去除低频隆隆声、风声与手持震动噪声；
 * 2. 噪音底估计：按 5ms 帧跟踪能量——低于噪音底时快速回落，接近噪音底（≤ +9dB）时较快跟随稳态底噪，
 *    明显高于噪音底（疑似语音）时仅以约 2dB/s 缓慢上浮，避免把连续语音误当噪音底；
 * 3. 平滑增益门限（下扩展）：按帧信噪比映射增益（SNR ≥ 6dB 增益 1.0 不吃字；SNR ≤ 1dB 衰减至 -12dB；
 *    中间按 dB 线性过渡），开启快（约 4ms）、关闭慢（约 120ms）并带 80ms 保持，避免抽吸与尾音被切；
 * 4. 软限幅：超过 0.85 的峰值按 tanh 曲线压到 0.97 以内，且增益始终 ≤ 1.0，不产生削波 / 爆音、不放大底噪。
 *
 * 静音输入恒为静音（仅乘性增益，不注入任何噪声或抖动）。
 */
object VoiceEnhanceDsp {

    /** 界面与导出说明中统一使用的名称：明确标注为端侧规则 DSP，不宣称 AI 模型。 */
    const val DISPLAY_NAME = "端侧基础降噪(DSP)"

    /** 算法边界一句话说明（用于设置 / 导出面板与说明文档）。 */
    const val ALGORITHM_NOTE =
        "规则信号处理：高通滤波 + 噪音底估计 + 平滑增益门限（下扩展）+ 软限幅；不含 AI / 神经网络模型，全离线运行。"

    data class Params(
        /** 高通截止频率（Hz）；<= 0 表示关闭高通。 */
        val highPassHz: Float = 80f,
        /** 帧长（ms），帧长即增益更新的最小时延（零额外缓冲延迟）。 */
        val frameMs: Int = 5,
        /** 帧信噪比 ≤ 该值（dB）时衰减到 [maxAttenuationDb]。 */
        val closeSnrDb: Float = 1f,
        /** 帧信噪比 ≥ 该值（dB）时增益为 1.0（完整保留人声）。 */
        val openSnrDb: Float = 6f,
        /** 帧信噪比 > 该值（dB）视为语音帧，重置保持计时，避免尾音与弱辅音被过早压低。 */
        val speechHoldSnrDb: Float = 3f,
        /** 非语音段最大衰减量（dB，正数）。 */
        val maxAttenuationDb: Float = 12f,
        /** 增益打开（向 1.0 靠近）时间常数（ms），足够快以避免吃字。 */
        val attackMs: Float = 4f,
        /** 增益关闭（向衰减值靠近）时间常数（ms），足够慢以避免抽吸与尾音截断。 */
        val releaseMs: Float = 120f,
        /** 语音帧结束后保持当前增益的时间（ms）。 */
        val holdMs: Float = 80f,
        /** 噪音底初始先验（dBFS），约等于常见手机录音底噪。 */
        val initialNoiseFloorDb: Float = -40f,
        /** 帧能量不超过噪音底 + 该值（dB）时按稳态噪音快速跟随。 */
        val fastRiseDb: Float = 9f,
        /** 稳态噪音跟随时间常数（ms）。 */
        val fastRiseTauMs: Float = 160f,
        /** 疑似语音帧噪音底允许的最大上浮速率（dB/s），防止连续语音被误判为噪音。 */
        val slowRiseDbPerSec: Float = 2f,
        /** 帧能量低于噪音底时的回落时间常数（ms）。 */
        val fallTauMs: Float = 15f,
        /** 噪音底下限（dBFS）。 */
        val minNoiseFloorDb: Float = -75f,
        /** 软限幅起点（绝对值）。 */
        val limiterThreshold: Float = 0.85f,
        /** 软限幅上限（绝对值，< 1.0 保证 PCM16 绝不溢出 / 削波）。 */
        val limiterCeiling: Float = 0.97f
    )

    /**
     * 有状态流式处理器：逐样本处理，可在任意位置切块输入，结果与整段一次处理逐样本一致。
     * 非线程安全：每个音频通道 / 每条播放或导出链路各持有一个实例。
     */
    class StreamProcessor(sampleRate: Int, val params: Params = Params()) {
        private val sr: Int = sampleRate.coerceIn(8_000, 192_000)
        private val hop: Int = ((sr.toLong() * params.frameMs.coerceAtLeast(1)) / 1000L).toInt().coerceAtLeast(1)
        private val frameSec: Double = hop.toDouble() / sr.toDouble()

        // 二阶高通（RBJ 双二阶，Q = 1/sqrt(2)）
        private val hpEnabled: Boolean = params.highPassHz > 0f
        private val b0: Float
        private val b1: Float
        private val b2: Float
        private val a1: Float
        private val a2: Float
        private var x1 = 0f
        private var x2 = 0f
        private var y1 = 0f
        private var y2 = 0f

        private val closeSnrDb: Float = params.closeSnrDb
        private val openSnrDb: Float = max(params.openSnrDb, params.closeSnrDb + 0.01f)
        private val speechHoldSnrDb: Float = params.speechHoldSnrDb
        private val maxAttenuationDb: Float = params.maxAttenuationDb.coerceAtLeast(0f)
        private val minGain: Float = 10.0.pow(-maxAttenuationDb / 20.0).toFloat()
        private val limiterThreshold: Float = params.limiterThreshold.coerceIn(0.01f, 0.99f)
        private val limiterCeiling: Float = params.limiterCeiling.coerceIn(limiterThreshold, 0.999f)
        private val limiterSpan: Float = (limiterCeiling - limiterThreshold).coerceAtLeast(1e-4f)

        private val fallAlpha: Float = alphaForTau(params.fallTauMs)
        private val fastRiseAlpha: Float = alphaForTau(params.fastRiseTauMs)
        private val attackAlpha: Float = alphaForTau(params.attackMs)
        private val releaseAlpha: Float = alphaForTau(params.releaseMs)
        private val slowRiseFactor: Float =
            10.0.pow((params.slowRiseDbPerSec.coerceAtLeast(0f) * frameSec) / 10.0).toFloat()
        private val holdFrames: Int = ((params.holdMs.coerceAtLeast(0f) / 1000.0) / frameSec).roundToInt().coerceAtLeast(0)
        private val initialFloor: Float = 10.0.pow(params.initialNoiseFloorDb.coerceIn(-120f, 0f) / 10.0).toFloat()
        private val minFloor: Float = 10.0.pow(params.minNoiseFloorDb.coerceIn(-140f, params.initialNoiseFloorDb.coerceAtMost(0f)) / 10.0).toFloat()

        private var noiseFloorPower: Float = initialFloor
        private var holdFramesLeft: Int = 0
        private var gainCurrent: Float = 1f
        private var gainNext: Float = 1f
        private var smoothedGain: Float = 1f
        private var frameSqSum: Double = 0.0
        private var framePos: Int = 0

        init {
            if (hpEnabled) {
                val cutoff = params.highPassHz.coerceIn(10f, sr * 0.45f).toDouble()
                val w0 = 2.0 * PI * cutoff / sr
                val cs = cos(w0)
                val sn = sin(w0)
                val alpha = sn / (2.0 * 0.7071067811865476)
                val a0 = 1.0 + alpha
                b0 = ((1.0 + cs) / 2.0 / a0).toFloat()
                b1 = (-(1.0 + cs) / a0).toFloat()
                b2 = ((1.0 + cs) / 2.0 / a0).toFloat()
                a1 = (-2.0 * cs / a0).toFloat()
                a2 = ((1.0 - alpha) / a0).toFloat()
            } else {
                b0 = 1f
                b1 = 0f
                b2 = 0f
                a1 = 0f
                a2 = 0f
            }
        }

        /** 重置全部滤波与估计状态（重新开始一段音频 / 切换片段 / Seek 时调用）。 */
        fun reset() {
            x1 = 0f
            x2 = 0f
            y1 = 0f
            y2 = 0f
            noiseFloorPower = initialFloor
            holdFramesLeft = 0
            gainCurrent = 1f
            gainNext = 1f
            smoothedGain = 1f
            frameSqSum = 0.0
            framePos = 0
        }

        /** 处理单个样本；输入 / 输出范围均为 [-1, 1]（浮点 PCM）。 */
        fun processSample(input: Float): Float {
            val raw = if (input.isFinite()) input else 0f
            // 1) 高通
            val x: Float = if (hpEnabled) {
                val filtered = b0 * raw + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2
                x2 = x1
                x1 = raw
                y2 = y1
                y1 = filtered
                filtered
            } else {
                raw
            }

            // 帧能量统计与当前帧内的增益线性过渡
            frameSqSum += x.toDouble() * x.toDouble()
            val frac = (framePos + 1).toFloat() / hop.toFloat()
            var gain = gainCurrent + (gainNext - gainCurrent) * frac
            if (gain > 1f) gain = 1f else if (gain < minGain) gain = minGain
            framePos++
            if (framePos >= hop) {
                framePos = 0
                onFrameEnd()
            }

            // 2) 增益（仅衰减，不放大）
            var y = x * gain
            // 3) 软限幅（高通瞬态过冲也压在上限内，杜绝削波 / 爆音）
            val az = abs(y)
            if (az > limiterThreshold) {
                val limited = if (az >= limiterCeiling) {
                    limiterCeiling
                } else {
                    val over = (az - limiterThreshold) / limiterSpan
                    limiterThreshold + limiterSpan * tanh(over)
                }
                y = if (y < 0f) -limited else limited
            }
            return y
        }

        /**
         * 处理任意长度分块：把 input[inputOffset, inputOffset + length) 处理后写入 output[0, length)。
         * 不保留跨块样本，零延迟。
         */
        fun process(
            input: FloatArray,
            inputOffset: Int = 0,
            length: Int = input.size - inputOffset,
            output: FloatArray = FloatArray(length)
        ): FloatArray {
            require(inputOffset >= 0 && length >= 0 && inputOffset + length <= input.size) { "input range out of bounds" }
            require(output.size >= length) { "output array too small" }
            for (i in 0 until length) {
                output[i] = processSample(input[inputOffset + i])
            }
            return output
        }

        private fun alphaForTau(tauMs: Float): Float {
            val tauSec = tauMs.coerceAtLeast(0.1f) / 1000.0
            return (1.0 - exp(-frameSec / tauSec)).toFloat().coerceIn(0f, 1f)
        }

        private fun onFrameEnd() {
            val fp = (frameSqSum / hop.toDouble()).toFloat()
            frameSqSum = 0.0

            // 噪音底估计：快落、稳态快随、疑似语音慢升
            val floorBefore = noiseFloorPower
            val nextFloor = if (fp < floorBefore) {
                floorBefore + (fp - floorBefore) * fallAlpha
            } else if (floorBefore <= 0f) {
                fp
            } else {
                val riseDb = 10.0 * log10((max(fp, 1e-15f) / floorBefore).toDouble())
                if (riseDb <= params.fastRiseDb) {
                    floorBefore + (fp - floorBefore) * fastRiseAlpha
                } else {
                    minOf(fp, floorBefore * slowRiseFactor)
                }
            }
            noiseFloorPower = nextFloor.coerceIn(minFloor, 1f)
            val floor = noiseFloorPower

            // 帧信噪比 → 目标增益（dB 线性过渡）
            val snrDb = 10.0 * log10((max(fp, 1e-15f) / floor).toDouble()).toFloat()
            val targetGain = when {
                snrDb >= openSnrDb -> 1f
                snrDb <= closeSnrDb -> minGain
                else -> {
                    val t = (snrDb - closeSnrDb) / (openSnrDb - closeSnrDb)
                    10.0.pow((-maxAttenuationDb * (1f - t)) / 20.0).toFloat()
                }
            }

            // 语音保持计数 + 非对称平滑（快开慢关）
            if (snrDb > speechHoldSnrDb) holdFramesLeft = holdFrames
            gainCurrent = gainNext
            when {
                targetGain > smoothedGain -> smoothedGain += (targetGain - smoothedGain) * attackAlpha
                holdFramesLeft > 0 -> holdFramesLeft--
                else -> smoothedGain += (targetGain - smoothedGain) * releaseAlpha
            }
            smoothedGain = smoothedGain.coerceIn(minGain, 1f)
            gainNext = smoothedGain
        }
    }

    /** 整段处理（内部创建一个 [StreamProcessor]），返回等长新数组。 */
    fun process(input: FloatArray, sampleRate: Int, params: Params = Params()): FloatArray {
        if (input.isEmpty()) return FloatArray(0)
        val processor = StreamProcessor(sampleRate, params)
        return processor.process(input, 0, input.size, FloatArray(input.size))
    }

    /** 原地整段处理，适合长音频（不额外分配整段缓冲）。 */
    fun processInPlace(samples: FloatArray, sampleRate: Int, params: Params = Params()) {
        if (samples.isEmpty()) return
        val processor = StreamProcessor(sampleRate, params)
        for (i in samples.indices) {
            samples[i] = processor.processSample(samples[i])
        }
    }

    /** 16-bit PCM 整段处理（测试与文件级处理便捷入口）。 */
    fun processPcm16(samples: ShortArray, sampleRate: Int, params: Params = Params()): ShortArray {
        if (samples.isEmpty()) return ShortArray(0)
        val processor = StreamProcessor(sampleRate, params)
        val out = ShortArray(samples.size)
        for (i in samples.indices) {
            out[i] = floatToPcm16(processor.processSample(pcm16ToFloat(samples[i])))
        }
        return out
    }

    fun pcm16ToFloat(sample: Short): Float = sample / 32768f

    fun floatToPcm16(value: Float): Short {
        if (value.isNaN()) return 0
        return (value.coerceIn(-1f, 1f) * 32767f).roundToInt().coerceIn(-32768, 32767).toShort()
    }
}
