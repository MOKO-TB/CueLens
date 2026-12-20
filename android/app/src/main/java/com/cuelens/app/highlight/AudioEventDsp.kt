package com.cuelens.app.highlight

import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 端侧声音事件启发式 DSP 引擎（纯 Kotlin，无 Android 依赖，JVM 可直接单测）。
 *
 * 处理链路（全部为规则信号处理，不含 AI / 神经网络模型）：
 * 1. 流式分帧：16kHz 单声道、帧长 512（32ms）、帧移 160（10ms），任意块大小输入结果一致；
 * 2. 帧级特征：RMS 能量（dB）、过零率、频谱质心、频谱平坦度（150–6000Hz 几何/算术均值比）、
 *    高/中/低频能量占比、频谱峰值集中度（1–7.6kHz 最大谱峰占比）、谐波自相关（100–500Hz 归一化自相关峰）；
 * 3. 自适应门限：优先取能量 10 分位作底噪（对比度足够时），否则视为无明显底噪的均一信号；
 * 4. 事件检测：
 *    - 碰杯/碗筷：活跃帧中「高频占比 + 频谱峰值集中 + 谐波周期 + 快速衰减」的短促共鸣（连续多响合并）；
 *    - 掌声 / 笑声：能量包络脉冲计数、脉冲频率、脉冲突出度与调制深度 + 频谱/谐波特征区分；
 *    - 欢呼：持续高能量人群宽频声（多声部谐波 + 中等平坦度/过零率）；
 *    - 环境突变：持续 ≥0.8s 的背景声骤升（相对前 1.2s 基线）与随后骤降；
 * 5. 输出带规则分（0..1）、可解释标签与特征数值依据的事件列表，供界面、时间线打点与 AI 粗剪参考。
 *
 * 性能：O(n) 流式分帧，单帧特征计算固定开销（512 点 FFT + 65 个自相关滞后），
 * 片段 PCM 不进分析器常驻内存；调用方按 8 秒分块喂入并在块间让出协程即可。
 */
object AudioEventDsp {
    const val DEFAULT_SAMPLE_RATE = 16_000
    const val FRAME_SIZE = 512
    const val HOP_SIZE = 160
    const val FRAME_MS_AT_16K = 32.0
    const val HOP_MS_AT_16K = 10.0

    /**
     * 单帧特征。时间 [timeMs] 为帧起点（毫秒，浮点便于检测阶段计算）。
     */
    data class FrameFeature(
        val frameIndex: Int,
        val timeMs: Double,
        val db: Double,
        val zcr: Double,
        val centroidHz: Double,
        val flatness: Double,
        val hfRatio: Double,
        val midRatio: Double,
        val lowRatio: Double,
        val tonalPeak: Double,
        val harmony: Double
    )

    /**
     * 检测到的原始声音事件（尚未转为持久化模型）。
     */
    data class DetectedEvent(
        val type: SoundEventType,
        val startMs: Long,
        val endMs: Long,
        val score: Float,
        val tags: List<String>,
        val evidence: String
    )

    /** 将检测事件转为带稳定 id 的持久化模型。 */
    fun toHighlightEvents(detected: List<DetectedEvent>, clipDurationMs: Long? = null): List<SoundHighlightEvent> {
        val maxMs = clipDurationMs?.coerceAtLeast(0L)
        return detected.mapIndexed { idx, e ->
            val s = e.startMs.coerceAtLeast(0L).let { if (maxMs != null) it.coerceAtMost(maxMs) else it }
            val en = e.endMs.coerceAtLeast(s + 10L).let { if (maxMs != null) it.coerceAtMost(maxMs).coerceAtLeast(s) else it }
            SoundHighlightEvent(
                id = "auto-${idx + 1}-${e.type.name.lowercase(Locale.US)}-$s",
                type = e.type,
                startMs = s,
                endMs = en,
                confidence = e.score.coerceIn(0.05f, 0.99f),
                source = SoundEventSource.AUTO,
                tags = e.tags,
                evidence = e.evidence
            )
        }
    }

    /**
     * 一次性分析整段单声道 PCM（便捷入口，内部走流式分析器，与分块输入结果完全一致）。
     */
    fun analyze(
        samples: FloatArray,
        sampleRate: Int = DEFAULT_SAMPLE_RATE,
        clipDurationMs: Long? = null
    ): List<DetectedEvent> = AudioEventStreamAnalyzer(sampleRate).let { analyzer ->
        analyzer.accept(samples, 0, samples.size)
        analyzer.finish(clipDurationMs)
    }
}

/**
 * 流式声音事件分析器：任意分块顺序调用 [accept] 的结果与整段一次输入完全一致（逐帧处理，无跨块状态差异）。
 */
class AudioEventStreamAnalyzer(
    val sampleRate: Int = AudioEventDsp.DEFAULT_SAMPLE_RATE
) {
    private val safeSampleRate = sampleRate.coerceAtLeast(8_000)
    private val frameMs = AudioEventDsp.FRAME_SIZE * 1000.0 / safeSampleRate
    private val hopMs = AudioEventDsp.HOP_SIZE * 1000.0 / safeSampleRate
    private val extractor = FrameFeatureExtractor(safeSampleRate, hopMs)
    private val window = FloatArray(AudioEventDsp.FRAME_SIZE)
    private var fill = 0
    private val frames = ArrayList<AudioEventDsp.FrameFeature>(512)
    /** 已完成特征提取的帧数。 */
    val frameCount: Int get() = frames.size

    /** 已喂入的样本总数。 */
    var acceptedSamples: Long = 0L
        private set

    /**
     * 喂入一段 PCM 样本。[samples] 为单声道浮点（建议归一化到 [-1, 1]）。
     */
    fun accept(samples: FloatArray, offset: Int = 0, length: Int = samples.size - offset) {
        if (length <= 0) return
        val end = (offset + length).coerceAtMost(samples.size)
        var i = offset.coerceAtLeast(0)
        while (i < end) {
            val take = min(AudioEventDsp.FRAME_SIZE - fill, end - i)
            System.arraycopy(samples, i, window, fill, take)
            fill += take
            i += take
            if (fill == AudioEventDsp.FRAME_SIZE) {
                frames.add(extractor.extract(window, frames.size))
                System.arraycopy(window, AudioEventDsp.HOP_SIZE, window, 0, AudioEventDsp.FRAME_SIZE - AudioEventDsp.HOP_SIZE)
                fill = AudioEventDsp.FRAME_SIZE - AudioEventDsp.HOP_SIZE
            }
        }
        acceptedSamples += (end - offset.coerceAtLeast(0)).coerceAtLeast(0)
    }

    /**
     * 结束输入并执行事件检测；[clipDurationMs] 非空时把所有事件裁剪到该片段时长内。
     */
    fun finish(clipDurationMs: Long? = null): List<AudioEventDsp.DetectedEvent> {
        if (frames.isEmpty()) return emptyList()
        val analyzedMs = ((frames.size - 1) * AudioEventDsp.HOP_SIZE + AudioEventDsp.FRAME_SIZE) * 1000.0 / safeSampleRate
        val limit = clipDurationMs?.coerceAtLeast(0L)?.toDouble() ?: analyzedMs
        return AudioEventDetector.detect(frames, hopMs, frameMs, safeSampleRate, limit)
    }
}

/**
 * 帧级特征提取器（Hann 窗 + 512 点基 2 FFT + 频带能量/平坦度/峰值集中度 + 降采样自相关）。
 * 复用内部缓冲，避免逐帧分配。
 */
internal class FrameFeatureExtractor(
    private val sampleRate: Int,
    private val hopMs: Double
) {
    private val n = AudioEventDsp.FRAME_SIZE
    private val halfN = n / 2
    private val bins = halfN + 1
    private val hann = FloatArray(n) { i -> (0.5 - 0.5 * cos(2.0 * PI * i / n)).toFloat() }
    private val re = FloatArray(n)
    private val im = FloatArray(n)
    private val power = DoubleArray(bins)
    private val freqHz = DoubleArray(bins) { k -> k.toDouble() * sampleRate / n }
    private val cosTable = FloatArray(halfN) { k -> cos(2.0 * PI * k / n).toFloat() }
    private val sinTable = FloatArray(halfN) { k -> sin(2.0 * PI * k / n).toFloat() }
    private val bitRev = IntArray(n) { i ->
        var x = i
        var r = 0
        var bits = 0
        while ((1 shl bits) < n) bits++
        while (bits > 0) {
            r = (r shl 1) or (x and 1)
            x = x shr 1
            bits--
        }
        r
    }
    private val centered = FloatArray(n)
    private val down = FloatArray(256)

    private fun binCeil(hz: Double): Int = kotlin.math.ceil(hz * n / sampleRate).toInt().coerceIn(1, bins - 1)
    private fun binFloor(hz: Double): Int = floor(hz * n / sampleRate).toInt().coerceIn(1, bins - 1)

    private val totalStart = binCeil(80.0)
    private val totalEnd = binFloor(7600.0)
    private val flatStart = binCeil(150.0)
    private val flatEnd = binFloor(6000.0)
    private val tonalStart = binCeil(1000.0)

    fun extract(frame: FloatArray, frameIndex: Int): AudioEventDsp.FrameFeature {
        // ---- 时域：RMS 能量（原始帧）与过零率（去直流后） ----
        var mean = 0.0
        for (i in 0 until n) mean += frame[i]
        mean /= n
        var sumSq = 0.0
        var signChanges = 0
        var prevNegative = false
        for (i in 0 until n) {
            val raw = frame[i].toDouble()
            sumSq += raw * raw
            val c = (raw - mean).toFloat()
            centered[i] = c
            val neg = c < 0f
            if (i > 0 && neg != prevNegative) signChanges++
            prevNegative = neg
        }
        val rms = sqrt(sumSq / n + 1e-20)
        val db = 20.0 * log10(rms + 1e-6)
        val zcr = signChanges.toDouble() / (n - 1)

        // ---- 频域：Hann 窗 + 512 点 FFT ----
        for (i in 0 until n) {
            val idx = bitRev[i]
            re[idx] = frame[i] * hann[i]
            im[idx] = 0f
        }
        var len = 2
        while (len <= n) {
            val half = len / 2
            val step = n / len
            var start = 0
            while (start < n) {
                var k = 0
                var j = 0
                while (j < half) {
                    val wr = cosTable[k]
                    val wi = -sinTable[k]
                    val a = start + j
                    val b = a + half
                    val xr = re[b] * wr - im[b] * wi
                    val xi = re[b] * wi + im[b] * wr
                    re[b] = re[a] - xr
                    im[b] = im[a] - xi
                    re[a] += xr
                    im[a] += xi
                    j++
                    k += step
                }
                start += len
            }
            len = len shl 1
        }
        for (k in 0 until bins) {
            val r = re[k].toDouble()
            val i = im[k].toDouble()
            power[k] = r * r + i * i
        }

        var total = 0.0
        var centroidNum = 0.0
        var hf = 0.0
        var mid = 0.0
        var low = 0.0
        var tonalMax = 0.0
        for (k in totalStart..totalEnd) {
            val f = freqHz[k]
            val p = power[k]
            total += p
            centroidNum += f * p
            if (f >= 2000.0) hf += p
            if (f >= 300.0 && f <= 3400.0) mid += p
            if (f < 300.0) low += p
            if (k >= tonalStart) {
                if (p > tonalMax) tonalMax = p
            }
        }
        total += 1e-20
        val centroid = centroidNum / total

        var sumLog = 0.0
        var sumP = 0.0
        var flatCount = 0
        for (k in flatStart..flatEnd) {
            val p = power[k] + 1e-12
            sumLog += ln(p)
            sumP += p
            flatCount++
        }
        val flatness = if (flatCount > 0) exp(sumLog / flatCount) / (sumP / flatCount) else 0.0

        // ---- 谐波自相关：2 倍降采样到 256 点（8kHz），在 16..80 滞后（100–500Hz）取归一化自相关峰 ----
        for (i in 0 until 256) {
            down[i] = 0.5f * (centered[2 * i] + centered[2 * i + 1])
        }
        var downMean = 0.0
        for (i in 0 until 256) downMean += down[i]
        downMean /= 256.0
        var r0 = 0.0
        for (i in 0 until 256) {
            val v = (down[i] - downMean).toDouble()
            down[i] = v.toFloat()
            r0 += v * v
        }
        var bestCorr = 0.0
        if (r0 > 1e-20) {
            for (lag in 16..80) {
                var s = 0.0
                val limit = 256 - lag
                var i = 0
                while (i < limit) {
                    s += down[i].toDouble() * down[i + lag].toDouble()
                    i++
                }
                val corr = (s / limit) * 256.0 / r0
                if (corr > bestCorr) bestCorr = corr
            }
        }
        return AudioEventDsp.FrameFeature(
            frameIndex = frameIndex,
            timeMs = frameIndex * hopMs,
            db = db,
            zcr = zcr,
            centroidHz = centroid,
            flatness = flatness,
            hfRatio = hf / total,
            midRatio = mid / total,
            lowRatio = low / total,
            tonalPeak = tonalMax / total,
            harmony = bestCorr.coerceIn(0.0, 1.1)
        )
    }
}

/**
 * 基于帧特征的规则检测与分类器（纯函数）。
 * 阈值与分类规则见各常量与 [classifyRegion]；所有输出均附带可解释特征依据。
 */
internal object AudioEventDetector {

    // 检测阈值（与 JVM 合成信号单测一起校准；均作用于 16kHz 特征口径）
    private const val GAP_TOLERANCE_FRAMES = 30          // 300ms 内的能量间隙视为同一事件（含慢速掌声）
    private const val MIN_CONTRAST_DB = 8.0             // 90 分位与 10 分位能量差 ≥ 8dB 才认为存在可分辨底噪
    private const val GATE_OFFSET_DB = 6.0              // 活跃门限 = 底噪 + 6dB
    private const val UNIFORM_GATE_BELOW_MEDIAN_DB = 3.0
    private const val CLINK_MIN_JUMP_DB = 6.0
    private const val CLINK_MERGE_GAP_MS = 350.0
    private const val MIN_PULSE_PROMINENCE_DB = 3.5
    private const val MIN_PEAK_DISTANCE_FRAMES = 5

    private data class ClinkHit(
        val startFrame: Int,
        val endFrame: Int,
        val startMs: Double,
        val endMs: Double,
        val score: Double,
        val topTonal: Double,
        val jumpDb: Double,
        val meanCen: Double,
        val meanHf: Double,
        val meanHarm: Double,
        val meanZcr: Double,
        val hitCount: Int = 1
    )

    private class RegionInfo(
        val startMs: Double,
        val endMs: Double,
        val durMs: Double,
        val meanDb: Double,
        val peakDb: Double,
        val noiseDb: Double,
        val contrast: Double,
        val preDb: Double,
        val onsetJump: Double,
        val meanZcr: Double,
        val meanCen: Double,
        val meanFlat: Double,
        val meanHf: Double,
        val meanMid: Double,
        val meanLow: Double,
        val meanTonal: Double,
        val meanHarm: Double,
        val pulses: Int,
        val pulseRate: Double,
        val meanProm: Double,
        val modulationDepth: Double
    )

    private enum class RegionClass { APPLAUSE, LAUGHTER, CHEER, AMBIENCE }

    private class Classified(val type: RegionClass, val score: Double, val tags: List<String>, val evidence: String)

    private data class RawEvent(
        val type: SoundEventType,
        val startMs: Double,
        val endMs: Double,
        val score: Double,
        val tags: List<String>,
        val evidence: String
    )

    fun detect(
        features: List<AudioEventDsp.FrameFeature>,
        hopMs: Double,
        frameMs: Double,
        sampleRate: Int,
        limitMs: Double
    ): List<AudioEventDsp.DetectedEvent> {
        val n = features.size
        if (n == 0) return emptyList()
        val db = DoubleArray(n) { features[it].db }
        val sortedDb = db.sortedArray()
        val p10 = percentile(sortedDb, 0.10)
        val p50 = percentile(sortedDb, 0.50)
        val p90 = percentile(sortedDb, 0.90)
        val contrast = p90 - p10
        val noiseDb: Double
        val gate: Double
        if (contrast >= MIN_CONTRAST_DB) {
            noiseDb = p10
            gate = p10 + GATE_OFFSET_DB
        } else {
            noiseDb = p50
            gate = p50 - UNIFORM_GATE_BELOW_MEDIAN_DB
        }
        val active = BooleanArray(n) { db[it] >= gate }
        val env = DoubleArray(n) { i ->
            val prev = db[if (i > 0) i - 1 else 0]
            val next = db[if (i < n - 1) i + 1 else n - 1]
            0.25 * prev + 0.5 * db[i] + 0.25 * next
        }
        val rawEvents = ArrayList<RawEvent>()

        // ---------- 第一遍：碰杯/碗筷（高频共鸣短响，连续多响合并） ----------
        val excluded = BooleanArray(n)
        val clinkHits = ArrayList<ClinkHit>()
        var f = 0
        while (f < n) {
            val ff = features[f]
            val isCand = active[f] && ff.hfRatio >= 0.20 && ff.centroidHz >= 900.0 &&
                ff.tonalPeak >= 0.24 && ff.flatness <= 0.22 && ff.harmony >= 0.40
            if (!isCand) {
                f++
                continue
            }
            var s = f
            var last = f
            f++
            while (f < n) {
                val nf = features[f]
                val cand = active[f] && nf.hfRatio >= 0.20 && nf.centroidHz >= 900.0 &&
                    nf.tonalPeak >= 0.24 && nf.flatness <= 0.22 && nf.harmony >= 0.40
                if (!cand) break
                last = f
                f++
            }
            val durMs = (last - s) * hopMs + frameMs
            if (durMs < 30.0 || durMs > 700.0) continue
            var peakDb = -120.0
            for (k in s..last) if (db[k] > peakDb) peakDb = db[k]
            val tonalList = DoubleArray(last - s + 1) { features[s + it].tonalPeak }.sortedArray()
            val topCount = min(3, tonalList.size)
            var topTonal = 0.0
            for (k in tonalList.size - topCount until tonalList.size) topTonal += tonalList[k]
            topTonal /= topCount
            val preLo = max(0, s - 12)
            val preDb = if (s - preLo >= 5) median(db, preLo, s) else noiseDb
            val jump = peakDb - preDb
            if (jump < CLINK_MIN_JUMP_DB) continue
            var sumHf = 0.0
            var sumCen = 0.0
            var sumHarm = 0.0
            var sumZcr = 0.0
            for (k in s..last) {
                val kf = features[k]
                sumHf += kf.hfRatio
                sumCen += kf.centroidHz
                sumHarm += kf.harmony
                sumZcr += kf.zcr
            }
            val cnt = (last - s + 1).toDouble()
            val meanHf = sumHf / cnt
            val meanCen = sumCen / cnt
            val meanHarm = sumHarm / cnt
            val meanZcr = sumZcr / cnt
            if (meanHf < 0.20 || meanCen < 900.0) continue
            val score = 0.40 * ramp(topTonal, 0.24, 0.55) +
                0.25 * ramp(meanHf, 0.22, 0.85) +
                0.20 * ramp(jump, 6.0, 24.0) +
                0.15 * ramp(meanHarm, 0.45, 0.9)
            clinkHits.add(
                ClinkHit(
                    startFrame = s, endFrame = last,
                    startMs = s * hopMs, endMs = last * hopMs + frameMs,
                    score = score, topTonal = topTonal, jumpDb = jump, meanCen = meanCen,
                    meanHf = meanHf, meanHarm = meanHarm, meanZcr = meanZcr
                )
            )
            for (k in s..last) excluded[k] = true
        }
        // 合并 350ms 内的连续碰响
        val merged = ArrayList<ClinkHit>()
        for (h in clinkHits) {
            val prev = merged.lastOrNull()
            if (prev != null && h.startMs - prev.endMs <= CLINK_MERGE_GAP_MS) {
                merged[merged.size - 1] = ClinkHit(
                    startFrame = prev.startFrame, endFrame = h.endFrame,
                    startMs = prev.startMs, endMs = max(prev.endMs, h.endMs),
                    score = max(prev.score, h.score), topTonal = max(prev.topTonal, h.topTonal),
                    jumpDb = max(prev.jumpDb, h.jumpDb), meanCen = max(prev.meanCen, h.meanCen),
                    meanHf = max(prev.meanHf, h.meanHf), meanHarm = max(prev.meanHarm, h.meanHarm),
                    meanZcr = max(prev.meanZcr, h.meanZcr), hitCount = prev.hitCount + h.hitCount
                )
            } else {
                merged.add(h)
            }
        }
        // 写入标签与依据：350ms 内的多次碰响已合并为同一事件并记录次数
        for (h in merged) {
            val burstCount = h.hitCount
            val durSec = (h.endMs - h.startMs) / 1000.0
            val tags = if (burstCount > 1) {
                listOf("高频共鸣短响", "连续碰响（碗筷/多次碰杯）")
            } else {
                listOf("高频共鸣短响", "单次清响（碰杯/敲击）")
            }
            val evidence = String.format(
                Locale.US,
                "高频共鸣短响：%s，时长 %.2f 秒；频谱峰值集中度 %.2f，高频能量占比 %.0f%%，过零率 %.2f，谐波自相关 %.2f，较前段基线 +%.0f dB",
                if (burstCount > 1) "连续 $burstCount 次碰响（碗筷/多次碰杯）" else "单次清响（碰杯/敲击）",
                durSec, h.topTonal, h.meanHf * 100.0, h.meanZcr, h.meanHarm, h.jumpDb
            )
            rawEvents.add(RawEvent(SoundEventType.CLINK, h.startMs, h.endMs, h.score, tags, evidence))
        }

        // ---------- 第二遍：区域分割 + 掌声 / 笑声 / 欢呼 / 环境突变 ----------
        val groups = ArrayList<IntArray>() // 每个区域存 [startFrame, lastFrame]
        var groupStart = -1
        var groupLast = -1
        var groupCount = 0
        for (i in 0 until n) {
            if (!active[i] || excluded[i]) continue
            if (groupStart >= 0 && i - groupLast <= GAP_TOLERANCE_FRAMES) {
                groupLast = i
                groupCount++
            } else {
                if (groupStart >= 0) groups.add(intArrayOf(groupStart, groupLast, groupCount))
                groupStart = i
                groupLast = i
                groupCount = 1
            }
        }
        if (groupStart >= 0) groups.add(intArrayOf(groupStart, groupLast, groupCount))

        for (g in groups) {
            val start = g[0]
            val last = g[1]
            if (g[2] < 3 && (last - start) < 5) continue
            val startMs = start * hopMs
            val endMs = last * hopMs + frameMs
            val durMs = endMs - startMs
            if (durMs < 90.0) continue

            // 区域统计（仅活跃且非碰响帧，最多 400 帧等距采样以防极端长区域 O(n) 统计过重）
            val activeIdx = ArrayList<Int>(last - start + 1)
            for (k in start..last) if (active[k] && !excluded[k]) activeIdx.add(k)
            if (activeIdx.isEmpty()) continue
            val stride = max(1, activeIdx.size / 400)
            var cnt = 0.0
            var sumDb = 0.0
            var sumZcr = 0.0
            var sumCen = 0.0
            var sumFlat = 0.0
            var sumHf = 0.0
            var sumMid = 0.0
            var sumLow = 0.0
            var sumTonal = 0.0
            var sumHarm = 0.0
            var k = 0
            while (k < activeIdx.size) {
                val feat = features[activeIdx[k]]
                sumDb += feat.db
                sumZcr += feat.zcr
                sumCen += feat.centroidHz
                sumFlat += feat.flatness
                sumHf += feat.hfRatio
                sumMid += feat.midRatio
                sumLow += feat.lowRatio
                sumTonal += feat.tonalPeak
                sumHarm += feat.harmony
                cnt += 1.0
                k += stride
            }
            val peakDb = (start..last).maxOf { db[it] }
            val meanDb = sumDb / cnt
            val meanZcr = sumZcr / cnt
            val meanCen = sumCen / cnt
            val meanFlat = sumFlat / cnt
            val meanHf = sumHf / cnt
            val meanMid = sumMid / cnt
            val meanLow = sumLow / cnt
            val meanTonal = sumTonal / cnt
            val meanHarm = sumHarm / cnt

            val hasPre = start >= 80
            val pre = if (hasPre) db.copyOfRange(max(0, start - 120), start) else DoubleArray(0)
            val preDb = if (hasPre && pre.size >= 30) median(pre) else noiseDb
            val onsetJump = if (hasPre) peakDb - preDb else 0.0

            // 能量包络脉冲峰：±40ms 局部最大、突出度 ≥3.5dB、峰间至少 50ms
            val cand = ArrayList<IntArray>() // [frame, prom*1000]
            val candProm = ArrayList<Double>()
            for (fi in max(1, start)..min(n - 2, last)) {
                if (env[fi] < gate + 1.0) continue
                if (env[fi] < env[fi - 1] || env[fi] < env[fi + 1]) continue
                var isMax = true
                for (j in max(0, fi - 4)..min(n - 1, fi + 4)) {
                    if (env[j] > env[fi] + 1e-9) {
                        isMax = false
                        break
                    }
                }
                if (!isMax) continue
                var valley = Double.MAX_VALUE
                for (j in max(0, fi - 14)..min(n - 1, fi + 14)) if (env[j] < valley) valley = env[j]
                val prom = env[fi] - valley
                if (prom < MIN_PULSE_PROMINENCE_DB) continue
                cand.add(intArrayOf(fi))
                candProm.add(prom)
            }
            val order = cand.indices.sortedWith(compareByDescending<Int> { env[cand[it][0]] }.thenBy { cand[it][0] })
            val chosenFrames = ArrayList<Int>()
            val chosenProm = ArrayList<Double>()
            for (idx in order) {
                val fi = cand[idx][0]
                if (chosenFrames.all { kotlin.math.abs(it - fi) >= MIN_PEAK_DISTANCE_FRAMES }) {
                    chosenFrames.add(fi)
                    chosenProm.add(candProm[idx])
                }
            }
            chosenFrames.sort()
            val pulses = chosenFrames.size
            var pulseRate = 0.0
            var meanProm = 0.0
            if (pulses >= 2) {
                val spanMs = (chosenFrames.last() - chosenFrames.first()) * hopMs
                pulseRate = if (spanMs > 50.0) (pulses - 1) / (spanMs / 1000.0) else 0.0
                meanProm = chosenProm.average()
            }
            val activeEnv = activeIdx.map { env[it] }.sorted()
            val modulationDepth = percentile(activeEnv.toDoubleArray(), 0.90) - percentile(activeEnv.toDoubleArray(), 0.10)

            val info = RegionInfo(
                startMs = startMs, endMs = endMs, durMs = durMs, meanDb = meanDb, peakDb = peakDb,
                noiseDb = noiseDb, contrast = contrast, preDb = preDb, onsetJump = onsetJump,
                meanZcr = meanZcr, meanCen = meanCen, meanFlat = meanFlat, meanHf = meanHf,
                meanMid = meanMid, meanLow = meanLow, meanTonal = meanTonal, meanHarm = meanHarm, pulses = pulses,
                pulseRate = pulseRate, meanProm = meanProm, modulationDepth = modulationDepth
            )
            val classified = classifyRegion(info) ?: continue
            rawEvents.add(
                RawEvent(
                    type = when (classified.type) {
                        RegionClass.APPLAUSE -> SoundEventType.APPLAUSE
                        RegionClass.LAUGHTER -> SoundEventType.LAUGHTER
                        RegionClass.CHEER -> SoundEventType.CHEER
                        RegionClass.AMBIENCE -> SoundEventType.AMBIENCE_SHIFT
                    },
                    startMs = info.startMs, endMs = info.endMs, score = classified.score,
                    tags = classified.tags, evidence = classified.evidence
                )
            )
            // 环境突变（抬升）之后的骤降回落
            if (classified.type == RegionClass.AMBIENCE) {
                val postLo = last + 10
                val postHi = min(n, last + 120)
                if (postHi - postLo >= 80) {
                    val post = db.copyOfRange(postLo, postHi)
                    val postMed = median(post)
                    val dropDb = meanDb - postMed
                    if (postMed <= meanDb - 8.0) {
                        val dropScore = 0.45 * ramp(dropDb, 8.0, 20.0) +
                            0.30 * ramp((postHi - postLo) * hopMs / 1000.0, 0.8, 1.2) + 0.25
                        rawEvents.add(
                            RawEvent(
                                type = SoundEventType.AMBIENCE_SHIFT,
                                startMs = info.endMs,
                                endMs = min(limitMs, info.endMs + 800.0).coerceAtLeast(info.endMs + 100.0),
                                score = dropScore,
                                tags = listOf("背景声骤降", String.format(Locale.US, "-%.0fdB", dropDb)),
                                evidence = String.format(
                                    Locale.US,
                                    "背景声骤降：较前段平均回落 %.0f dB（持续至少 0.8 秒）；环境由嘈杂转为安静",
                                    dropDb
                                )
                            )
                        )
                    }
                }
            }
        }

        // 排序、裁剪到 [0, limitMs] 并转为整型毫秒
        rawEvents.sortWith(compareBy<RawEvent> { it.startMs }.thenBy { it.type.ordinal })
        val out = ArrayList<AudioEventDsp.DetectedEvent>(rawEvents.size)
        for (e in rawEvents) {
            val s = e.startMs.coerceIn(0.0, limitMs)
            val en = e.endMs.coerceIn(0.0, limitMs)
            if (en - s < 40.0) continue
            out.add(
                AudioEventDsp.DetectedEvent(
                    type = e.type,
                    startMs = s.roundToLong(),
                    endMs = en.roundToLong(),
                    score = e.score.coerceIn(0.05, 0.99).toFloat(),
                    tags = e.tags,
                    evidence = e.evidence
                )
            )
        }
        return out
    }

    private fun classifyRegion(c: RegionInfo): Classified? {
        // 1) 掌声：密集周期宽频脉冲
        if (c.durMs >= 700.0 && c.pulses >= 5 && c.pulseRate in 3.2..12.5 &&
            c.meanFlat >= 0.30 && c.meanHarm <= 0.28 && c.meanZcr >= 0.20 &&
            c.meanCen >= 1800.0 && c.meanHf >= 0.40 && c.meanTonal <= 0.12 &&
            c.meanProm >= MIN_PULSE_PROMINENCE_DB
        ) {
            val score = 0.30 * ramp(c.pulseRate, 3.2, 5.5) * (1.0 - ramp(c.pulseRate, 10.5, 13.0)) +
                0.25 * ramp(c.meanFlat, 0.30, 0.60) +
                0.20 * (1.0 - ramp(c.meanHarm, 0.10, 0.28)) +
                0.15 * ramp(c.durMs / 1000.0, 0.7, 1.6) +
                0.10 * ramp(c.pulses.toDouble(), 5.0, 12.0)
            return Classified(
                type = RegionClass.APPLAUSE,
                score = score,
                tags = listOf("周期拍手", String.format(Locale.US, "约%.1fHz×%d", c.pulseRate, c.pulses)),
                evidence = String.format(
                    Locale.US,
                    "周期性宽频拍手脉冲：约 %.1f 次/秒 × %d 个脉冲（时长 %.1f 秒）；频谱平坦度 %.2f，过零率 %.2f，谐波自相关 %.2f（低，偏噪声），高频能量占比 %.0f%%",
                    c.pulseRate, c.pulses, c.durMs / 1000.0, c.meanFlat, c.meanZcr, c.meanHarm, c.meanHf * 100.0
                )
            )
        }
        // 2) 笑声：脉冲式笑腔（谐波 + 呼吸噪声 + 明显包络起伏）
        if (c.durMs in 450.0..4200.0 && c.pulses >= 3 && c.pulseRate in 3.2..9.0 &&
            c.meanProm >= 4.0 && c.meanHarm >= 0.22 && c.meanFlat in 0.05..0.42 &&
            c.meanZcr >= 0.05 && c.meanCen >= 400.0 && c.meanHf >= 0.05 && c.meanTonal <= 0.15
        ) {
            val score = 0.30 * ramp(c.pulses.toDouble(), 3.0, 7.0) +
                0.20 * ramp(c.meanProm, 4.0, 9.0) +
                0.20 * ramp(c.meanHarm, 0.22, 0.50) +
                0.15 * ramp(c.meanFlat, 0.05, 0.20) +
                0.15 * ramp(c.modulationDepth, 5.0, 12.0)
            return Classified(
                type = RegionClass.LAUGHTER,
                score = score,
                tags = listOf("脉冲笑腔", String.format(Locale.US, "约%.1fHz×%d", c.pulseRate, c.pulses)),
                evidence = String.format(
                    Locale.US,
                    "脉冲式笑腔：约 %.1f 次/秒 × %d 个脉冲，包络起伏 %.0f dB；谐波自相关 %.2f，频谱平坦度 %.2f，过零率 %.2f，高频能量占比 %.0f%%",
                    c.pulseRate, c.pulses, c.modulationDepth, c.meanHarm, c.meanFlat, c.meanZcr, c.meanHf * 100.0
                )
            )
        }
        // 3) 欢呼：持续人群宽频声（多声部谐波 + 中等平坦度/过零率）
        val loudEnough = (c.contrast >= MIN_CONTRAST_DB && c.meanDb >= c.noiseDb + 8.0) ||
            (c.contrast < MIN_CONTRAST_DB && c.meanDb >= -42.0)
        if (c.durMs >= 900.0 && c.meanHarm >= 0.25 && c.meanFlat in 0.04..0.28 &&
            c.meanZcr in 0.06..0.26 && c.meanCen >= 350.0 && c.meanHf >= 0.03 &&
            c.meanTonal <= 0.10 && c.pulses <= 6 && loudEnough
        ) {
            val score = 0.30 * ramp(c.durMs / 1000.0, 0.9, 2.0) +
                0.25 * ramp(c.meanFlat, 0.04, 0.15) +
                0.20 * ramp(c.meanHarm, 0.25, 0.45) +
                0.15 * ramp(c.meanZcr, 0.06, 0.16) +
                0.10 * ramp(c.meanCen, 350.0, 700.0)
            return Classified(
                type = RegionClass.CHEER,
                score = score,
                tags = listOf("持续人群声", String.format(Locale.US, "%.1f秒", c.durMs / 1000.0)),
                evidence = String.format(
                    Locale.US,
                    "持续人群宽频声：连续 %.1f 秒（平均 %.0f dBFS，较底噪 %+.0f dB）；频谱平坦度 %.2f，过零率 %.2f，谐波自相关 %.2f（多声部），中频能量占比 %.0f%%",
                    c.durMs / 1000.0, c.meanDb, c.meanDb - c.noiseDb, c.meanFlat, c.meanZcr, c.meanHarm, c.meanMid * 100.0
                )
            )
        }
        // 4) 环境突变：持续背景声抬升（噪声底 / 低频轰鸣等非语音背景）
        val noiseLike = c.meanFlat >= 0.28 || c.meanHarm <= 0.24 || c.meanZcr >= 0.20
        val rumbleLike = c.meanLow >= 0.55 && c.meanHarm <= 0.65
        if (c.durMs >= 800.0 && c.onsetJump >= 6.0 && c.meanTonal <= 0.10 &&
            c.meanDb - c.preDb >= 5.0 && (noiseLike || rumbleLike)
        ) {
            val score = 0.45 * ramp(c.onsetJump, 6.0, 20.0) +
                0.30 * ramp(c.durMs / 1000.0, 0.8, 2.5) +
                0.25 * ramp(c.meanFlat + c.meanZcr, 0.3, 0.8)
            val riseDb = c.meanDb - c.preDb
            val tag = if (rumbleLike && !noiseLike) "低频轰鸣抬升" else "噪声底抬升"
            return Classified(
                type = RegionClass.AMBIENCE,
                score = score,
                tags = listOf(tag, String.format(Locale.US, "+%.0fdB", riseDb)),
                evidence = String.format(
                    Locale.US,
                    "背景环境突变：较前 1.2 秒基线抬升 %.0f dB，持续 %.1f 秒；频谱平坦度 %.2f，过零率 %.2f，低频能量占比 %.0f%%",
                    riseDb, c.durMs / 1000.0, c.meanFlat, c.meanZcr, c.meanLow * 100.0
                )
            )
        }
        return null
    }

    // ---------- 统计工具 ----------

    private fun percentile(sorted: DoubleArray, p: Double): Double {
        if (sorted.isEmpty()) return -120.0
        val k = (sorted.size - 1) * p
        val lo = floor(k).toInt()
        val hi = min(sorted.size - 1, lo + 1)
        return sorted[lo] + (sorted[hi] - sorted[lo]) * (k - lo)
    }

    private fun median(values: DoubleArray, from: Int = 0, to: Int = values.size): Double {
        if (to <= from) return -120.0
        val copy = values.copyOfRange(from, to)
        copy.sort()
        val mid = copy.size / 2
        return if (copy.size % 2 == 0) (copy[mid - 1] + copy[mid]) / 2.0 else copy[mid]
    }

    private fun ramp(value: Double, lo: Double, hi: Double): Double =
        if (hi <= lo) 0.0 else ((value - lo) / (hi - lo)).coerceIn(0.0, 1.0)
}
