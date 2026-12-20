package com.cuelens.app

import com.cuelens.app.agent.MutableEditWorkspace
import com.cuelens.app.agent.VideoEditAgent
import com.cuelens.app.cloud.NarrativePlannerClient
import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.ProjectEntity
import com.cuelens.app.highlight.AudioEventDsp
import com.cuelens.app.highlight.AudioEventStreamAnalyzer
import com.cuelens.app.highlight.ClipSoundHighlightState
import com.cuelens.app.highlight.SoundEventSource
import com.cuelens.app.highlight.SoundEventType
import com.cuelens.app.highlight.SoundHighlightAnalyzer
import com.cuelens.app.highlight.SoundHighlightCodec
import com.cuelens.app.highlight.SoundHighlightEngineInfo
import com.cuelens.app.highlight.SoundHighlightEvent
import com.cuelens.app.model.BgmTrack
import com.cuelens.app.model.NarrativeStyle
import com.cuelens.app.model.SpeechAnalysisResult
import com.cuelens.app.model.VlmConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Random
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 端侧声音高光打点 JVM 单测（合成信号验证）：
 * 覆盖 5 类声音事件（笑声 / 掌声 / 欢呼 / 碰杯碗筷 / 环境突变）的检出、纯语音 / 稳态噪声 / 和弦不误报、
 * 分块流式一致性、JSON 容错编解码、手工增删 / 清除自动 / 合并、成片时间线映射与总开关、AI 参考摘要与导出文本。
 *
 * 说明：所有测试信号均为数学合成（非真实录音），阈值针对 16kHz 单声道合成口径校准；
 * 单测通过只代表规则实现与设计一致，不代表真实场景准确率。
 */
class SoundHighlightEngineTest {

    // ------------------------------------------------------------------
    // 合成信号工具（全部为数学合成，仅用于单测）
    // ------------------------------------------------------------------

    private val sr = 16_000

    private fun rms(x: FloatArray): Double {
        if (x.isEmpty()) return 0.0
        var s = 0.0
        for (v in x) s += v.toDouble() * v.toDouble()
        return sqrt(s / x.size)
    }

    private fun scale(x: FloatArray, level: Double): FloatArray {
        val cur = rms(x)
        if (cur <= 1e-12) return x
        val k = (level / cur).toFloat()
        for (i in x.indices) x[i] *= k
        return x
    }

    private fun whiteNoise(n: Int, level: Double, seed: Long): FloatArray {
        val rnd = Random(seed)
        val out = FloatArray(n) { rnd.nextGaussian().toFloat() }
        return scale(out, level)
    }

    private fun biquad(x: FloatArray, b0: Double, b1: Double, b2: Double, a1: Double, a2: Double): FloatArray {
        val out = FloatArray(x.size)
        var z1 = 0.0
        var z2 = 0.0
        for (i in x.indices) {
            val v = x[i].toDouble()
            val y = b0 * v + z1
            z1 = b1 * v - a1 * y + z2
            z2 = b2 * v - a2 * y
            out[i] = y.toFloat()
        }
        return out
    }

    private fun highPass(x: FloatArray, fc: Double): FloatArray {
        val w0 = 2.0 * PI * fc / sr
        val cosw = cos(w0)
        val alpha = sin(w0) / (2.0 * 0.7071)
        val a0 = 1.0 + alpha
        return biquad(x, (1 + cosw) / 2 / a0, -(1 + cosw) / a0, (1 + cosw) / 2 / a0, -2 * cosw / a0, (1 - alpha) / a0)
    }

    private fun lowPass(x: FloatArray, fc: Double): FloatArray {
        val w0 = 2.0 * PI * fc / sr
        val cosw = cos(w0)
        val alpha = sin(w0) / (2.0 * 0.7071)
        val a0 = 1.0 + alpha
        return biquad(x, (1 - cosw) / 2 / a0, (1 - cosw) / a0, (1 - cosw) / 2 / a0, -2 * cosw / a0, (1 - alpha) / a0)
    }

    private fun bandNoise(n: Int, lo: Double, hi: Double, level: Double, seed: Long): FloatArray {
        var x = highPass(whiteNoise(n, 0.25, seed), lo)
        x = lowPass(x, hi)
        return scale(x, level)
    }

    private fun speechLike(n: Int, level: Double = 0.14, f0: Double = 160.0, syllableHz: Double = 3.2): FloatArray {
        val out = FloatArray(n)
        for (i in 0 until n) {
            val t = i.toDouble() / sr
            val env = 0.55 + 0.45 * sin(2 * PI * syllableHz * t + 0.3)
            val v = 0.50 * sin(2 * PI * f0 * t) +
                0.30 * sin(2 * PI * 2 * f0 * t + 0.4) +
                0.15 * sin(2 * PI * 3 * f0 * t + 0.9) +
                0.05 * sin(2 * PI * 5 * f0 * t)
            out[i] = (v * env).toFloat()
        }
        return scale(out, level)
    }

    /** 带清辅音噪声段的语音近似（检验不被误判为笑声 / 掌声）。 */
    private fun speechWithConsonants(n: Int, level: Double = 0.14, f0: Double = 160.0, syllableHz: Double = 3.5, seed: Long = 2L): FloatArray {
        val out = FloatArray(n)
        val rnd = Random(seed)
        for (i in 0 until n) {
            val t = i.toDouble() / sr
            val env = 0.55 + 0.45 * sin(2 * PI * syllableHz * t + 0.3)
            val v = 0.50 * sin(2 * PI * f0 * t) + 0.30 * sin(2 * PI * 2 * f0 * t + 0.4) +
                0.15 * sin(2 * PI * 3 * f0 * t + 0.9) + 0.05 * sin(2 * PI * 5 * f0 * t) +
                0.04 * sin(2 * PI * 9 * f0 * t)
            out[i] = (v * env).toFloat()
        }
        val raw = FloatArray(n) { rnd.nextGaussian().toFloat() }
        val cons = highPass(lowPass(raw, 5500.0), 1800.0)
        val period = (0.36 * sr).toInt()
        val len = (0.055 * sr).toInt()
        var k = 0
        while (k * period + len < n) {
            val i0 = k * period + (0.14 * sr).toInt()
            for (j in 0 until len) {
                val w = 0.5 - 0.5 * cos(2 * PI * j / (len - 1))
                out[i0 + j] += (cons[i0 + j] * w * 0.42).toFloat()
            }
            k++
        }
        return scale(out, level)
    }

    /** 笑声近似：谐波「哈哈哈」脉冲 + 呼吸噪声，脉冲频率约 [rate] Hz。 */
    private fun laughLike(n: Int, level: Double = 0.22, rate: Double = 5.0, seed: Long = 3L, f0: Double = 240.0): FloatArray {
        val rnd = Random(seed)
        val period = 1.0 / rate
        val env = DoubleArray(n)
        var k = 0
        while (k * period + 0.16 < n.toDouble() / sr) {
            val start = k * period + 0.02 + (rnd.nextDouble() - 0.5) * 0.016
            val dur = 0.115 + (rnd.nextDouble() - 0.5) * 0.02
            val amp = 0.85 + 0.25 * rnd.nextDouble()
            val i0 = (start * sr).toInt()
            val i1 = min(n, i0 + (dur * sr).toInt())
            for (i in max(0, i0) until i1) {
                val tt = (i - i0).toDouble() / sr
                val e = min(1.0, tt / 0.012) * exp(-max(0.0, tt - 0.04) / 0.035)
                env[i] += e * amp
            }
            k++
        }
        val voice = DoubleArray(n)
        var phase = 0.0
        for (i in 0 until n) {
            val t = i.toDouble() / sr
            val f0t = f0 * (1.0 + 0.06 * sin(2 * PI * rate * t))
            phase += 2 * PI * f0t / sr
            voice[i] = 0.45 * sin(phase) + 0.28 * sin(2 * phase + 0.2) + 0.18 * sin(3 * phase + 0.7) + 0.09 * sin(4 * phase + 1.1)
        }
        val breath = bandNoise(n, 400.0, 4200.0, 0.6, seed + 11)
        val out = FloatArray(n) { i -> ((voice[i] * 0.62 + breath[i] * 0.75) * env[i]).toFloat() }
        return scale(out, level)
    }

    /** 掌声近似：周期拍手脉冲（3.5–12Hz）× 宽频噪声，脉冲间隔带随机抖动。 */
    private fun applauseLike(n: Int, level: Double = 0.20, rate: Double = 8.0, seed: Long = 4L, lo: Double = 400.0, hi: Double = 6000.0): FloatArray {
        val rnd = Random(seed)
        val env = DoubleArray(n)
        val period = 1.0 / rate
        var k = 0
        while (k * period < n.toDouble() / sr) {
            val start = k * period + (rnd.nextDouble() - 0.5) * 0.024
            val amp = 0.55 + 0.70 * rnd.nextDouble()
            val i0 = (start * sr).toInt()
            val len = (0.022 * sr).toInt()
            if (i0 >= 0 && i0 + len < n) {
                for (j in 0 until len) {
                    val tt = j.toDouble() / sr
                    env[i0 + j] += amp * min(1.0, tt / 0.0015) * exp(-tt / 0.006)
                }
            }
            k++
        }
        val noise = bandNoise(n, lo, hi, 1.0, seed + 5)
        val out = FloatArray(n) { i -> (noise[i] * env[i]).toFloat() }
        return scale(out, level)
    }

    /** 欢呼近似：8 个声部的谐波人声（带颤音与缓慢起伏）+ 少量宽频噪声。 */
    private fun cheerLike(n: Int, level: Double = 0.24, seed: Long = 5L, voices: Int = 8): FloatArray {
        val rnd = Random(seed)
        val out = DoubleArray(n)
        for (v in 0 until voices) {
            val f0 = 170.0 + 36.0 * v + (rnd.nextDouble() - 0.5) * 24.0
            val vibHz = 3.3 + 0.6 * v
            val ampHz = 0.8 + 0.27 * v
            val phase0 = v * 0.9
            val amp0 = v * 1.3 + rnd.nextDouble()
            var phase = 0.0
            val weights = doubleArrayOf(0.50, 0.32, 0.20, 0.10, 0.05)
            for (i in 0 until n) {
                val t = i.toDouble() / sr
                val vib = 1.0 + 0.025 * sin(2 * PI * vibHz * t + phase0)
                phase += 2 * PI * f0 * vib / sr
                val amp = 0.55 + 0.45 * sin(2 * PI * ampHz * t + v * 1.3 + rnd.nextDouble() * 0.0 + (amp0 - v * 1.3))
                var s = 0.0
                for (h in 1..5) s += weights[h - 1] * amp * sin(h * phase + v * 1.7 + h * 0.6)
                out[i] += s
            }
        }
        val voice = DoubleArray(n)
        // 归一化各声部总和到 RMS 1
        var sq = 0.0
        for (i in 0 until n) sq += out[i] * out[i]
        val vk = 1.0 / sqrt(sq / n + 1e-20)
        for (i in 0 until n) voice[i] = out[i] * vk
        val noise = bandNoise(n, 300.0, 5000.0, 1.0, seed + 7)
        val fade = (0.15 * sr).toInt()
        val res = FloatArray(n)
        for (i in 0 until n) {
            var g = 1.0
            if (i < fade) g = i.toDouble() / fade
            if (i >= n - fade) g = (n - 1 - i).toDouble() / fade
            res[i] = ((voice[i] * 0.82 + noise[i] * 0.28) * g).toFloat()
        }
        return scale(res, level)
    }

    /** 碰杯/碗筷近似：若干次高频非谐共鸣衰减正弦（默认 3 响）。 */
    private fun clinkLike(
        n: Int,
        level: Double = 0.28,
        hits: DoubleArray = doubleArrayOf(0.30, 0.62, 0.95),
        seed: Long = 6L,
        partials: DoubleArray = doubleArrayOf(2600.0, 4100.0, 5900.0),
        decay: Double = 0.045
    ): FloatArray {
        val rnd = Random(seed)
        val out = FloatArray(n)
        for ((hi, start) in hits.withIndex()) {
            val i0 = (start * sr).toInt()
            val len = min((0.32 * sr).toInt(), n - i0)
            if (len <= 0) continue
            val f1 = partials[0] + 180.0 * hi + (rnd.nextDouble() - 0.5) * 160.0
            val f2 = partials[1] + 250.0 * hi + (rnd.nextDouble() - 0.5) * 240.0
            val f3 = partials[2] + (rnd.nextDouble() - 0.5) * 300.0
            val amp = 0.8 + 0.3 * rnd.nextDouble()
            for (j in 0 until len) {
                val tt = j.toDouble() / sr
                val sig = 0.55 * sin(2 * PI * f1 * tt) + 0.30 * sin(2 * PI * f2 * tt + 0.5) + 0.15 * sin(2 * PI * f3 * tt + 1.1)
                val env = min(1.0, tt / 0.0008) * exp(-tt / decay)
                out[i0 + j] += (amp * sig * env).toFloat()
            }
        }
        return scale(out, level)
    }

    /** 把若干声音片段叠加到低电平底噪上（位置以秒计）。 */
    private fun place(totalSamples: Int, segments: List<Pair<Double, FloatArray>>, baseLevel: Double = 0.0025, seed: Long = 10L): FloatArray {
        val out = whiteNoise(totalSamples, baseLevel, seed)
        for ((startSec, sig) in segments) {
            val i0 = (startSec * sr).toInt()
            val i1 = min(totalSamples, i0 + sig.size)
            if (i0 < 0 || i0 >= totalSamples) continue
            for (i in i0 until i1) out[i] += sig[i - i0]
        }
        return out
    }

    private fun clip(
        id: Long = 1L,
        filePath: String = "/tmp/sound_clip_$id.mp4",
        durationMs: Long = 10_000L,
        trimStartMs: Long = 0L,
        trimEndMs: Long = 0L,
        speed: Float = 1f,
        includeInEdit: Boolean = true,
        timelineOrder: Int = 0,
        audioHighlightsJson: String = ""
    ): ClipEntity = ClipEntity(
        id = id,
        projectId = 1L,
        filePath = filePath,
        durationMs = durationMs,
        shotType = "MEDIUM",
        sharpnessScore = 80,
        exposureScore = 80,
        stabilityScore = 80,
        engineTag = "TEST",
        timelineOrder = timelineOrder,
        includeInEdit = includeInEdit,
        trimStartMs = trimStartMs,
        trimEndMs = trimEndMs,
        speed = speed,
        audioHighlightsJson = audioHighlightsJson
    )

    private fun types(events: List<AudioEventDsp.DetectedEvent>): List<SoundEventType> = events.map { it.type }

    // ------------------------------------------------------------------
    // 1. 常量与诚实标注
    // ------------------------------------------------------------------

    @Test
    fun engineNamingAndHonestDisclosure() {
        assertEquals("端侧声音高光打点", SoundHighlightEngineInfo.DISPLAY_NAME)
        assertEquals("端侧声音启发式", SoundHighlightEngineInfo.SHORT_NAME)
        assertTrue(SoundHighlightEngineInfo.ENGINE_LABEL.contains("端侧声音启发式"))
        assertTrue(SoundHighlightEngineInfo.ENGINE_LABEL.contains("非 AI 模型"))
        assertTrue(SoundHighlightEngineInfo.ALGORITHM_NOTE.contains("不含 AI"))
        assertTrue(SoundHighlightEngineInfo.ALGORITHM_NOTE.contains("离线"))
        assertTrue(SoundHighlightEngineInfo.ALGORITHM_NOTE.contains("可能误判或漏检"))
        assertTrue(SoundHighlightEngineInfo.SCORE_NOTE.contains("不代表准确率"))
        // 离线模型探测结论如实记录：仅有的离线模型为 ASR，不含声音事件模型
        assertTrue(SoundHighlightEngineInfo.MODEL_PROBE_NOTE.contains("Apache-2.0"))
        assertTrue(SoundHighlightEngineInfo.MODEL_PROBE_NOTE.contains("DSP 启发式"))
        // 5 类自动可识别事件 + 手动其他高光
        assertEquals(5, SoundEventType.entries.count { it.isAutoDetectable })
        assertEquals(6, SoundEventType.entries.size)
        assertEquals(SoundEventType.OTHER, SoundEventType.fromNameSafe("UNKNOWN"))
        // 总开关默认开启、可关闭
        assertTrue(VlmConfig().soundHighlightEnabled)
        assertFalse(VlmConfig().copy(soundHighlightEnabled = false).soundHighlightEnabled)
        // 其余既有默认值保持不变
        assertFalse(VlmConfig().voiceEnhanceDspEnabled)
    }

    // ------------------------------------------------------------------
    // 2. 不误报：静音 / 稳态噪声 / 纯语音 / 和弦
    // ------------------------------------------------------------------

    @Test
    fun silenceAndSteadyNoiseProduceNoEvents() {
        assertTrue(AudioEventDsp.analyze(whiteNoise(2 * sr, 0.001, 24L), sr).isEmpty())
        assertTrue(AudioEventDsp.analyze(bandNoise(4 * sr, 100.0, 5000.0, 0.08, 23L), sr).isEmpty())
        assertTrue(AudioEventDsp.analyze(bandNoise(4 * sr, 2000.0, 7000.0, 0.05, 33L), sr).isEmpty())
        val rumble = lowPass(whiteNoise(4 * sr, 0.12, 34L), 250.0)
        assertTrue(AudioEventDsp.analyze(scale(rumble, 0.12), sr).isEmpty())
        // 持续和弦（音乐铺底）不触发
        val n = 4 * sr
        val chord = FloatArray(n) { i ->
            val t = i.toDouble() / sr
            (0.25 * (sin(2 * PI * 220.0 * t) + sin(2 * PI * 277.18 * t + 1.0) +
                sin(2 * PI * 329.63 * t + 2.0) + sin(2 * PI * 440.0 * t + 3.0))).toFloat()
        }
        assertTrue(AudioEventDsp.analyze(place(n, listOf(0.4 to scale(chord, 0.15)), seed = 31L), sr).isEmpty())
    }

    @Test
    fun speechLikeSignalsProduceNoFalseEvents() {
        val plain = place((3 * sr).toInt(), listOf(0.3 to speechLike(2 * sr, 0.14)))
        assertTrue(types(AudioEventDsp.analyze(plain, sr)).toString(), AudioEventDsp.analyze(plain, sr).isEmpty())

        val withConsonants = place((3.2 * sr).toInt(), listOf(0.3 to speechWithConsonants((2.2 * sr).toInt(), 0.14)))
        assertTrue(types(AudioEventDsp.analyze(withConsonants, sr)).toString(), AudioEventDsp.analyze(withConsonants, sr).isEmpty())

        val highPitch = place((2.6 * sr).toInt(), listOf(0.3 to speechLike((1.9 * sr).toInt(), 0.16, f0 = 210.0, syllableHz = 5.0)))
        assertTrue(types(AudioEventDsp.analyze(highPitch, sr)).toString(), AudioEventDsp.analyze(highPitch, sr).isEmpty())

        // 对话近似：两段不同基频的语音 + 停顿
        val convo = speechLike((0.8 * sr).toInt(), 0.13, 150.0, 4.0) +
            whiteNoise((0.35 * sr).toInt(), 0.002, 61L) +
            speechLike((0.9 * sr).toInt(), 0.13, 220.0, 3.5) +
            whiteNoise((0.45 * sr).toInt(), 0.002, 62L) +
            speechLike((0.7 * sr).toInt(), 0.13, 180.0, 4.2)
        val convoClip = place((4.2 * sr).toInt(), listOf(0.2 to convo))
        assertTrue(types(AudioEventDsp.analyze(convoClip, sr)).toString(), AudioEventDsp.analyze(convoClip, sr).isEmpty())
    }

    // ------------------------------------------------------------------
    // 3. 五类高光事件检出 + 可解释标签
    // ------------------------------------------------------------------

    @Test
    fun detectsLaughterWithExplainableTags() {
        val x = place((2.6 * sr).toInt(), listOf(0.3 to laughLike((1.8 * sr).toInt(), 0.22, rate = 5.0, seed = 3L)))
        val events = AudioEventDsp.analyze(x, sr)
        assertEquals(types(events).toString(), listOf(SoundEventType.LAUGHTER), types(events))
        val e = events.first()
        assertTrue("start=${e.startMs}", e.startMs in 200L..460L)
        assertTrue("end=${e.endMs}", e.endMs in 1750L..2350L)
        assertTrue("score=${e.score}", e.score in 0.5f..0.99f)
        assertTrue(e.tags.contains("脉冲笑腔"))
        assertTrue(e.tags.any { it.contains("Hz×") })
        assertTrue(e.evidence.contains("脉冲式笑腔"))
        assertTrue(e.evidence.contains("次/秒"))
        assertTrue(e.evidence.contains("频谱平坦度"))
        // 转持久化模型：稳定 id、AUTO 来源、保留依据
        val persisted = AudioEventDsp.toHighlightEvents(events, 2600L)
        assertEquals(1, persisted.size)
        assertTrue(persisted.first().id.startsWith("auto-1-laughter-"))
        assertEquals(SoundEventSource.AUTO, persisted.first().source)
        assertTrue(persisted.first().displayLine().contains("自动·启发式"))
    }

    @Test
    fun detectsLaughterAcrossRatesAndDurations() {
        for (rate in doubleArrayOf(3.6, 5.5, 8.0)) {
            val x = place((2.6 * sr).toInt(), listOf(0.3 to laughLike((1.8 * sr).toInt(), 0.20, rate = rate, seed = 9L + rate.toLong())))
            val events = AudioEventDsp.analyze(x, sr)
            assertEquals("rate=$rate -> ${types(events)}", listOf(SoundEventType.LAUGHTER), types(events))
        }
        // 约 1 秒的短笑声（4–5 个脉冲）
        val shortLaugh = place((1.8 * sr).toInt(), listOf(0.4 to laughLike((1.0 * sr).toInt(), 0.20, rate = 5.5, seed = 7L)))
        assertEquals(listOf(SoundEventType.LAUGHTER), types(AudioEventDsp.analyze(shortLaugh, sr)))
        // 约 2.4 秒长笑声
        val longLaugh = place((3.2 * sr).toInt(), listOf(0.4 to laughLike((2.4 * sr).toInt(), 0.20, rate = 5.0, seed = 8L)))
        assertEquals(listOf(SoundEventType.LAUGHTER), types(AudioEventDsp.analyze(longLaugh, sr)))
    }

    @Test
    fun detectsApplauseAcrossRates() {
        for (rate in doubleArrayOf(4.2, 5.5, 8.0, 10.5)) {
            val x = place((3.4 * sr).toInt(), listOf(0.3 to applauseLike((2.6 * sr).toInt(), 0.20, rate = rate, seed = 4L)))
            val events = AudioEventDsp.analyze(x, sr)
            assertEquals("rate=$rate -> ${types(events)}", listOf(SoundEventType.APPLAUSE), types(events))
            val e = events.first()
            assertTrue("rate=$rate start=${e.startMs}", e.startMs in 150L..520L)
            assertTrue("rate=$rate dur=${e.endMs - e.startMs}", e.endMs - e.startMs >= 1800L)
            assertTrue(e.tags.contains("周期拍手"))
            assertTrue(e.evidence.contains("周期性宽频拍手脉冲"))
            assertTrue(e.evidence.contains("次/秒"))
        }
        // 低带宽掌声（300–4000Hz）仍可识别
        val lowBand = place((3.4 * sr).toInt(), listOf(0.3 to applauseLike((2.6 * sr).toInt(), 0.20, rate = 8.0, seed = 4L, lo = 300.0, hi = 4000.0)))
        assertEquals(listOf(SoundEventType.APPLAUSE), types(AudioEventDsp.analyze(lowBand, sr)))
    }

    @Test
    fun detectsCheeringIncludingFullClipCheer() {
        val placed = place((3.4 * sr).toInt(), listOf(0.3 to cheerLike((2.8 * sr).toInt(), 0.24, seed = 5L)))
        val events = AudioEventDsp.analyze(placed, sr)
        assertEquals(types(events).toString(), listOf(SoundEventType.CHEER), types(events))
        val e = events.first()
        assertTrue("start=${e.startMs}", e.startMs in 180L..520L)
        assertTrue("end=${e.endMs}", e.endMs in 2700L..3300L)
        assertTrue(e.tags.contains("持续人群声"))
        assertTrue(e.evidence.contains("持续人群宽频声"))
        assertTrue(e.evidence.contains("连续"))
        // 整段几乎都是欢呼（无明显底噪对比）：仍应识别
        val full = cheerLike(3 * sr, 0.20, seed = 8L)
        assertEquals(listOf(SoundEventType.CHEER), types(AudioEventDsp.analyze(full, sr)))
    }

    @Test
    fun detectsClinkAndMergesConsecutiveHits() {
        val triple = place((2 * sr).toInt(), listOf(0.4 to clinkLike((1.3 * sr).toInt(), 0.28)))
        val events = AudioEventDsp.analyze(triple, sr)
        assertEquals(types(events).toString(), listOf(SoundEventType.CLINK), types(events))
        val e = events.first()
        assertTrue("start=${e.startMs}", e.startMs in 580L..800L)
        assertTrue("end=${e.endMs}", e.endMs in 1450L..1800L)
        assertTrue(e.tags.any { it.contains("连续碰响") })
        assertTrue(e.evidence.contains("连续 3 次碰响"))
        assertTrue(e.evidence.contains("频谱峰值集中度"))
        // 较低共鸣频率（约 1.4–3.5kHz）的碰碗/敲击也能识别
        val low = place((2 * sr).toInt(), listOf(0.4 to clinkLike((1.3 * sr).toInt(), 0.26, partials = doubleArrayOf(1400.0, 2300.0, 3500.0))))
        val lowEvents = AudioEventDsp.analyze(low, sr)
        assertEquals(types(lowEvents).toString(), listOf(SoundEventType.CLINK), types(lowEvents))
        // 单次清响
        val single = place((1.6 * sr).toInt(), listOf(0.6 to clinkLike((0.4 * sr).toInt(), 0.26, hits = doubleArrayOf(0.0))))
        val singleEvents = AudioEventDsp.analyze(single, sr)
        assertEquals(listOf(SoundEventType.CLINK), types(singleEvents))
        assertTrue(singleEvents.first().tags.any { it.contains("单次清响") })
    }

    @Test
    fun detectsAmbienceRiseAndDrop() {
        val quiet = bandNoise(2 * sr, 100.0, 3000.0, 0.012, 21L)
        val loud = bandNoise(2 * sr, 100.0, 5000.0, 0.10, 22L)
        val rise = quiet + loud
        val riseEvents = AudioEventDsp.analyze(rise, sr)
        assertEquals(types(riseEvents).toString(), listOf(SoundEventType.AMBIENCE_SHIFT), types(riseEvents))
        val r = riseEvents.first()
        assertTrue("start=${r.startMs}", r.startMs in 1800L..2150L)
        assertTrue(r.tags.any { it.contains("抬升") })
        assertTrue(r.evidence.contains("背景环境突变"))
        assertTrue(r.evidence.contains("抬升"))

        val riseFall = quiet + loud + quiet
        val both = AudioEventDsp.analyze(riseFall, sr)
        assertEquals(types(both).toString(), listOf(SoundEventType.AMBIENCE_SHIFT, SoundEventType.AMBIENCE_SHIFT), types(both))
        assertTrue(both[0].tags.any { it.contains("抬升") })
        assertTrue(both[1].tags.any { it.contains("骤降") })
        assertTrue(both[1].startMs in 3900L..4200L)
        assertTrue(both[1].evidence.contains("背景声骤降"))

        // 低频轰鸣抬升
        val lowRumble = whiteNoise(2 * sr, 0.004, 53L) + scale(lowPass(whiteNoise(2 * sr, 0.12, 54L), 250.0), 0.10)
        val rumbleEvents = AudioEventDsp.analyze(lowRumble, sr)
        assertEquals(types(rumbleEvents).toString(), listOf(SoundEventType.AMBIENCE_SHIFT), types(rumbleEvents))
        assertTrue(rumbleEvents.first().tags.any { it.contains("低频轰鸣") })
    }

    @Test
    fun multiEventClipDetectsAllTypesInTimelineOrder() {
        // 16 秒：语音(不报) → 笑声 → 连续碰杯 → 掌声 → 欢呼 → 碰杯 → 安静→嘈杂环境突变
        val multi = place(
            18 * sr,
            listOf(
                0.5 to speechLike(2 * sr, 0.14),
                3.2 to laughLike((1.6 * sr).toInt(), 0.22, rate = 5.0, seed = 3L),
                5.4 to clinkLike((1.0 * sr).toInt(), 0.26, hits = doubleArrayOf(0.0, 0.34)),
                7.2 to applauseLike((2.2 * sr).toInt(), 0.20, rate = 8.0, seed = 4L),
                10.2 to cheerLike((2.0 * sr).toInt(), 0.22, seed = 5L),
                12.8 to clinkLike((0.4 * sr).toInt(), 0.26, hits = doubleArrayOf(0.0))
            )
        )
        // 末尾追加 1.8 秒与底噪同级的安静段 + 1.8 秒嘈杂段，形成环境突变
        val quiet = bandNoise((1.8 * sr).toInt(), 100.0, 3000.0, 0.0028, 42L)
        val loud = bandNoise((1.8 * sr).toInt(), 100.0, 5000.0, 0.10, 43L)
        val full = FloatArray(18 * sr + quiet.size + loud.size)
        System.arraycopy(multi, 0, full, 0, multi.size)
        System.arraycopy(quiet, 0, full, 18 * sr, quiet.size)
        System.arraycopy(loud, 0, full, 18 * sr + quiet.size, loud.size)

        val events = AudioEventDsp.analyze(full, sr)
        assertEquals(
            listOf(
                SoundEventType.LAUGHTER,
                SoundEventType.CLINK,
                SoundEventType.APPLAUSE,
                SoundEventType.CHEER,
                SoundEventType.CLINK,
                SoundEventType.AMBIENCE_SHIFT
            ),
            types(events)
        )
        // 各类事件的时间窗落在合成位置附近（±450ms），且互不覆盖语音段
        assertTrue(events[0].startMs in 3000L..3500L)
        assertTrue(events[0].endMs in 4500L..5100L)
        assertTrue(events[1].startMs in 5200L..5600L)
        assertTrue(events[2].startMs in 7000L..7500L)
        assertTrue(events[3].startMs in 10000L..10450L)
        assertTrue(events[4].startMs in 12650L..13050L)
        assertTrue("ambience start=${events[5].startMs}", events[5].startMs in 19600L..20450L)
        // 所有事件都带依据与标签，规则分在 0..1 内
        events.forEach { e ->
            assertTrue(e.evidence.length >= 16)
            assertTrue(e.tags.isNotEmpty())
            assertTrue(e.score in 0.05f..0.99f)
        }
        assertEquals(SoundEventType.entries.filter { it.isAutoDetectable }.toSet(), types(events).toSet())
    }

    // ------------------------------------------------------------------
    // 4. 流式分块一致性与边界安全
    // ------------------------------------------------------------------

    @Test
    fun chunkedStreamingIsIdenticalToWholeSignalAnalysis() {
        val clipSamples = place(
            6 * sr,
            listOf(
                0.3 to speechLike((1.2 * sr).toInt(), 0.14),
                1.8 to laughLike((1.4 * sr).toInt(), 0.20, rate = 5.0, seed = 3L),
                3.6 to clinkLike((0.8 * sr).toInt(), 0.26, hits = doubleArrayOf(0.0, 0.32)),
                4.6 to bandNoise((1.0 * sr).toInt(), 100.0, 5000.0, 0.09, 44L)
            )
        )
        val whole = AudioEventDsp.analyze(clipSamples, sr, 6000L)
        assertTrue(whole.isNotEmpty())

        val chunkSizes = intArrayOf(1, 7, 63, 159, 160, 161, 511, 512, 513, 1024, 4096, 12_345)
        for (chunk in chunkSizes) {
            val analyzer = AudioEventStreamAnalyzer(sr)
            var offset = 0
            while (offset < clipSamples.size) {
                val len = min(chunk, clipSamples.size - offset)
                analyzer.accept(clipSamples, offset, len)
                offset += len
            }
            assertEquals("chunk=$chunk", whole, analyzer.finish(6000L))
        }
        // 不规则随机分块
        val rnd = Random(77L)
        val analyzer = AudioEventStreamAnalyzer(sr)
        var offset = 0
        while (offset < clipSamples.size) {
            val len = min(1 + rnd.nextInt(3000), clipSamples.size - offset)
            analyzer.accept(clipSamples, offset, len)
            offset += len
        }
        assertEquals(whole, analyzer.finish(6000L))
    }

    @Test
    fun emptyAndTooShortInputsAreSafe() {
        assertTrue(AudioEventDsp.analyze(FloatArray(0), sr).isEmpty())
        assertTrue(AudioEventDsp.analyze(FloatArray(100) { 0.2f }, sr).isEmpty())
        assertTrue(AudioEventDsp.analyze(FloatArray(AudioEventDsp.FRAME_SIZE - 1) { 0.2f }, sr).isEmpty())
        val silent = AudioEventDsp.analyze(FloatArray(AudioEventDsp.FRAME_SIZE * 30), sr)
        assertTrue(silent.isEmpty())
        val analyzer = AudioEventStreamAnalyzer(sr)
        analyzer.accept(FloatArray(0), 0, 0)
        analyzer.accept(FloatArray(100), -5, 0)
        assertTrue(analyzer.finish().isEmpty())
        // 极端采样率不会抛异常（内部下限 8000Hz）
        val lowRate = AudioEventStreamAnalyzer(1)
        lowRate.accept(FloatArray(2000) { 0.0f })
        assertTrue(lowRate.finish().isEmpty())
    }

    /** 写出一段 16-bit PCM WAV（把 16kHz 单声道样本按最近邻重采样到 [srcRate] 并复制到 [channels] 声道）。 */
    private fun writeWav(file: File, mono16k: FloatArray, srcRate: Int, channels: Int) {
        val srcFrames = mono16k.size
        val dstFrames = (srcFrames.toLong() * srcRate / sr).toInt()
        val dataBytes = dstFrames * channels * 2
        val bb = ByteBuffer.allocate(44 + dataBytes).order(ByteOrder.LITTLE_ENDIAN)
        bb.put("RIFF".toByteArray(Charsets.US_ASCII))
        bb.putInt(36 + dataBytes)
        bb.put("WAVE".toByteArray(Charsets.US_ASCII))
        bb.put("fmt ".toByteArray(Charsets.US_ASCII))
        bb.putInt(16)
        bb.putShort(1)
        bb.putShort(channels.toShort())
        bb.putInt(srcRate)
        bb.putInt(srcRate * channels * 2)
        bb.putShort((channels * 2).toShort())
        bb.putShort(16)
        bb.put("data".toByteArray(Charsets.US_ASCII))
        bb.putInt(dataBytes)
        val ratio = srcFrames.toDouble() / dstFrames
        for (i in 0 until dstFrames) {
            val v = mono16k[(i * ratio).toInt().coerceIn(0, srcFrames - 1)].coerceIn(-1f, 1f)
            val s = (v * 32767f).toInt().toShort()
            repeat(channels) { bb.putShort(s) }
        }
        file.writeBytes(bb.array())
    }

    @Test
    fun streamingAnalyzerReadsWavResamplesAndPreservesManualHighlights() = runBlocking {
        val tmp = File.createTempFile("cuelens_sound_", ".wav")
        try {
            val x = place((2.6 * sr).toInt(), listOf(0.3 to laughLike((1.8 * sr).toInt(), 0.22, rate = 5.0, seed = 3L)))
            writeWav(tmp, x, 16_000, 1)
            val existingJson = SoundHighlightCodec.encode(
                ClipSoundHighlightState(
                    events = listOf(sampleEvent("manual-keep", SoundEventType.OTHER, 300L, 600L, SoundEventSource.MANUAL, 1f)),
                    isAnalyzed = false
                )
            )
            // 16kHz 单声道 WAV：流式读取 + 帧特征 + 检测；保留既有手动打点
            val c = clip(id = 31L, filePath = tmp.absolutePath, durationMs = 2600L, audioHighlightsJson = existingJson)
            val state = SoundHighlightAnalyzer.analyzeClip(c)
            assertTrue(state.isAnalyzed)
            assertTrue(state.audioAvailable)
            assertEquals(SoundHighlightEngineInfo.ENGINE_LABEL, state.engineLabel)
            assertEquals(listOf(SoundEventType.LAUGHTER), state.autoEvents.map { it.type })
            assertTrue("start=${state.autoEvents.first().startMs}", state.autoEvents.first().startMs in 200L..460L)
            assertEquals(listOf("manual-keep"), state.manualEvents.map { it.id })
            assertEquals(2, state.events.size)

            // 44.1kHz 立体声 WAV：流式下混 + 最近邻重采样到 16kHz 后仍能识别同一笑声
            val tmpStereo = File.createTempFile("cuelens_sound_stereo_", ".wav")
            try {
                writeWav(tmpStereo, x, 44_100, 2)
                val st2 = SoundHighlightAnalyzer.analyzeClip(clip(id = 32L, filePath = tmpStereo.absolutePath, durationMs = 2600L))
                assertTrue(st2.audioAvailable)
                assertEquals(listOf(SoundEventType.LAUGHTER), st2.autoEvents.map { it.type })
                assertTrue("start=${st2.autoEvents.first().startMs}", st2.autoEvents.first().startMs in 200L..480L)
                assertTrue(st2.manualEvents.isEmpty())
            } finally {
                tmpStereo.delete()
            }

            // 文件不存在 / 音轨过短：如实标记 audioAvailable=false，不抛异常、不产生自动点
            val missing = SoundHighlightAnalyzer.analyzeClip(clip(id = 33L, filePath = tmp.absolutePath + ".missing"))
            assertTrue(missing.isAnalyzed)
            assertFalse(missing.audioAvailable)
            assertTrue(missing.autoEvents.isEmpty())
            assertEquals(SoundHighlightEngineInfo.NO_AUDIO_ENGINE_LABEL, missing.engineLabel)

            val shortFile = File.createTempFile("cuelens_sound_short_", ".wav")
            try {
                writeWav(shortFile, FloatArray(200) { 0.1f }, 16_000, 1)
                val stShort = SoundHighlightAnalyzer.analyzeClip(clip(id = 34L, filePath = shortFile.absolutePath, durationMs = 100L, audioHighlightsJson = existingJson))
                assertTrue(stShort.isAnalyzed)
                assertFalse(stShort.audioAvailable)
                assertTrue(stShort.autoEvents.isEmpty())
                // 过短音轨仍保留手工打点
                assertEquals(listOf("manual-keep"), stShort.manualEvents.map { it.id })
                assertEquals(SoundHighlightAnalyzer.SHORT_AUDIO_ENGINE_LABEL, stShort.engineLabel)
            } finally {
                shortFile.delete()
            }
        } finally {
            tmp.delete()
        }
    }

    @Test
    fun detectedEventsAreClampedToClipDuration() {
        val x = place((3 * sr).toInt(), listOf(0.3 to laughLike((2.0 * sr).toInt(), 0.22, rate = 5.0, seed = 3L)))
        val events = AudioEventDsp.analyze(x, sr, clipDurationMs = 1200L)
        assertEquals(1, events.size)
        val e = events.first()
        assertTrue(e.startMs >= 0L)
        assertTrue(e.endMs <= 1200L)
        assertTrue(e.endMs > e.startMs)
        val persisted = AudioEventDsp.toHighlightEvents(events, 1200L)
        assertEquals(1, persisted.size)
        assertTrue(persisted.first().endMs <= 1200L)
    }

    // ------------------------------------------------------------------
    // 5. 编解码、手工增删、清除自动与合并
    // ------------------------------------------------------------------

    private fun sampleEvent(
        id: String,
        type: SoundEventType = SoundEventType.LAUGHTER,
        startMs: Long = 1000L,
        endMs: Long = 2200L,
        source: SoundEventSource = SoundEventSource.AUTO,
        confidence: Float = 0.82f
    ) = SoundHighlightEvent(
        id = id,
        type = type,
        startMs = startMs,
        endMs = endMs,
        confidence = confidence,
        source = source,
        tags = listOf("标签A", "标签B"),
        evidence = "依据说明",
        note = if (source == SoundEventSource.MANUAL) "现场很嗨" else ""
    )

    @Test
    fun codecRoundTripAndFaultTolerance() {
        val state = ClipSoundHighlightState(
            events = listOf(
                sampleEvent("auto-1-laughter-1000"),
                SoundHighlightEvent(
                    id = "manual-1-1", type = SoundEventType.OTHER, startMs = 500L, endMs = 900L,
                    confidence = 1f, source = SoundEventSource.MANUAL, tags = listOf("手动打点"),
                    evidence = "手动添加", note = "碰杯声"
                )
            ),
            engineLabel = SoundHighlightEngineInfo.ENGINE_LABEL,
            analyzedAtMs = 123456L,
            isAnalyzed = true,
            audioAvailable = true
        )
        val raw = SoundHighlightCodec.encode(state)
        val decoded = SoundHighlightCodec.decode(raw)
        assertEquals(2, decoded.events.size)
        assertEquals(SoundEventType.OTHER, decoded.events[0].type)
        assertEquals(SoundEventType.LAUGHTER, decoded.events[1].type)
        assertEquals(SoundEventSource.MANUAL, decoded.events[0].source)
        assertEquals("碰杯声", decoded.events[0].note)
        assertEquals(listOf("标签A", "标签B"), decoded.events[1].tags)
        assertEquals(SoundHighlightEngineInfo.ENGINE_LABEL, decoded.engineLabel)
        assertEquals(123456L, decoded.analyzedAtMs)
        assertTrue(decoded.isAnalyzed)
        assertTrue(decoded.audioAvailable)

        // 空串 / 乱码 → 空状态
        assertTrue(SoundHighlightCodec.decode(null).events.isEmpty())
        assertTrue(SoundHighlightCodec.decode("   ").events.isEmpty())
        assertTrue(SoundHighlightCodec.decode("{not json").events.isEmpty())
        assertFalse(SoundHighlightCodec.decode("{}").isAnalyzed)
        // 单条非法跳过，合法条目保留
        val partial = """
            {"v":1,"isAnalyzed":true,"audioAvailable":false,"engineLabel":"x","events":[
              {"id":"ok-1","type":"CLINK","startMs":100,"endMs":300,"confidence":0.7,"source":"AUTO","tags":["a"],"evidence":"e"},
              {"id":"","type":"LAUGHTER","startMs":100,"endMs":300},
              {"id":"bad-range","type":"LAUGHTER","startMs":500,"endMs":400},
              {"id":"ok-1","type":"APPLAUSE","startMs":10,"endMs":20},
              {"id":"neg","type":"CHEER","startMs":-5,"endMs":20},
              {"id":"ok-2","type":"UNKNOWN","startMs":50,"endMs":60,"confidence":9,"source":"MANUAL"}
            ]}
        """.trimIndent()
        val d = SoundHighlightCodec.decode(partial)
        assertEquals(2, d.events.size)
        assertEquals("ok-2", d.events[0].id)
        assertEquals(SoundEventType.OTHER, d.events[0].type)
        assertEquals(1f, d.events[0].confidence, 0.001f)
        assertEquals("ok-1", d.events[1].id)
        assertEquals(SoundEventType.CLINK, d.events[1].type)
        assertTrue(d.isAnalyzed)
        assertFalse(d.audioAvailable)
    }

    @Test
    fun manualAddDeleteClearAutoAndMergePreserveManual() {
        val c = clip(id = 5L, durationMs = 10_000L, trimStartMs = 1000L, trimEndMs = 7000L)
        val range = SoundHighlightCodec.trimRangeMs(c)
        assertEquals(1000L, range.first)
        assertEquals(7000L, range.last)
        assertEquals(5800L, SoundHighlightCodec.manualMaxOffsetMs(c))

        // 相对裁剪起点的偏移：1.5s 处、时长 1.2s → 原片 2500..3700ms
        val manual1 = SoundHighlightCodec.buildManualEvent(c, SoundEventType.CLINK, 1500L, 1200L, "  碰杯瞬间  ", nowMs = 1000L, sequence = 1)
        assertEquals(2500L, manual1.startMs)
        assertEquals(3700L, manual1.endMs)
        assertEquals(SoundEventSource.MANUAL, manual1.source)
        assertEquals("碰杯瞬间", manual1.note)
        assertEquals("manual-1000-1", manual1.id)
        assertTrue(manual1.tags.contains("手动打点"))
        // 越界夹取：负偏移 → 裁剪起点；超长时长 → 裁剪终点
        val clampedStart = SoundHighlightCodec.buildManualEvent(c, SoundEventType.OTHER, -500L, 500L, "", 2000L, 2)
        assertEquals(1000L, clampedStart.startMs)
        assertEquals(1500L, clampedStart.endMs)
        val clampedEnd = SoundHighlightCodec.buildManualEvent(c, SoundEventType.LAUGHTER, 99_999L, 99_999L, "", 3000L, 3)
        assertEquals(6800L, clampedEnd.startMs)
        assertEquals(7000L, clampedEnd.endMs)
        // 极短时长下限 200ms
        val shortDur = SoundHighlightCodec.buildManualEvent(c, SoundEventType.OTHER, 0L, 10L, "", 4000L, 4)
        assertEquals(200L, shortDur.durationMs)

        // 已有自动结果 + 手动新增
        val auto1 = sampleEvent("auto-1-laughter-1200", SoundEventType.LAUGHTER, 1200L, 2400L)
        val auto2 = sampleEvent("auto-2-applause-4000", SoundEventType.APPLAUSE, 4000L, 6000L)
        var state = ClipSoundHighlightState(events = listOf(auto1, auto2), engineLabel = "e", analyzedAtMs = 1L, isAnalyzed = true)
        state = SoundHighlightCodec.addManual(state, manual1)
        assertEquals(3, state.events.size)
        assertEquals(1, state.manualEvents.size)
        // 删除自动点
        state = SoundHighlightCodec.removeEvent(state, auto1.id)
        assertEquals(listOf(auto2.id, manual1.id), state.events.map { it.id }.sorted())
        // 删除不存在的 id 不变
        val same = SoundHighlightCodec.removeEvent(state, "missing")
        assertEquals(state, same)
        // 仅清除自动点，保留手动
        val cleared = SoundHighlightCodec.clearAuto(state)
        assertEquals(listOf(manual1.id), cleared.events.map { it.id })
        assertTrue(cleared.isAnalyzed)
        // 重新分析：保留手动 + 用新自动结果替换旧自动
        val newAuto = sampleEvent("auto-1-cheer-2000", SoundEventType.CHEER, 2000L, 3500L)
        val merged = SoundHighlightCodec.mergeAutoAndManual(cleared.events, listOf(newAuto))
        assertEquals(setOf(manual1.id, newAuto.id), merged.map { it.id }.toSet())
        assertEquals(2, merged.size)
        assertTrue(merged.zipWithNext().all { (a, b) -> a.startMs <= b.startMs })
        // 合并时若手动 id 与新自动 id 冲突，以新自动为准且不重复
        val conflictManual = manual1.copy(id = newAuto.id)
        val merged2 = SoundHighlightCodec.mergeAutoAndManual(listOf(conflictManual), listOf(newAuto))
        assertEquals(1, merged2.size)
        assertTrue(merged2.first().isAuto)
    }

    @Test
    fun analysisStateFlagsAndEmptyManualOps() {
        val c1 = clip(id = 1L)
        val c2 = clip(id = 2L, audioHighlightsJson = SoundHighlightCodec.encode(ClipSoundHighlightState(isAnalyzed = true, audioAvailable = false)))
        assertFalse(SoundHighlightCodec.hasAnyAnalysis(listOf(c1)))
        assertTrue(SoundHighlightCodec.hasAnyAnalysis(listOf(c1, c2)))
        // 仅手动打点（未分析）也计为已有内容
        val manualOnly = clip(
            id = 3L,
            audioHighlightsJson = SoundHighlightCodec.encode(
                ClipSoundHighlightState(events = listOf(sampleEvent("manual-x", source = SoundEventSource.MANUAL, confidence = 1f)))
            )
        )
        assertTrue(SoundHighlightCodec.hasAnyAnalysis(listOf(manualOnly)))
        // 没有自动点时 clearAuto 返回原对象
        val empty = ClipSoundHighlightState(events = listOf(sampleEvent("manual-y", source = SoundEventSource.MANUAL, confidence = 1f)))
        assertSameState(empty, SoundHighlightCodec.clearAuto(empty))
        // 空状态编码后可解码
        val decodedEmpty = SoundHighlightCodec.decode(SoundHighlightCodec.encode(ClipSoundHighlightState()))
        assertTrue(decodedEmpty.events.isEmpty())
        assertFalse(decodedEmpty.isAnalyzed)
    }

    private fun assertSameState(a: ClipSoundHighlightState, b: ClipSoundHighlightState) {
        assertEquals(a, b)
        assertTrue(a === b)
    }

    // ------------------------------------------------------------------
    // 5.1 供 AI 粗剪参考：离线粗剪规划与本地工具链围绕声音高光取窗，并受总开关控制
    // ------------------------------------------------------------------

    private fun demoProject(): ProjectEntity = ProjectEntity(
        id = 1L,
        title = "声音高光粗剪测试",
        templateName = "CUSTOM",
        userIntent = "测试端侧声音高光参考",
        bgmTrack = "NONE"
    )

    @Test
    fun offlineNarrativePlannerUsesSoundHighlightAnchorAndHonorsToggle() {
        val project = demoProject()
        val applauseJson = SoundHighlightCodec.encode(
            ClipSoundHighlightState(
                events = listOf(sampleEvent("auto-1-applause-5000", SoundEventType.APPLAUSE, 5000L, 6400L, confidence = 0.90f)),
                isAnalyzed = true
            )
        )
        val clip = clip(id = 11L, durationMs = 8000L, audioHighlightsJson = applauseJson)

        // 无口述镜头：GUIDE 节奏下每段预算 2600ms，围绕掌声（中点 5700ms）取窗 → 4400..7000
        val plan = NarrativePlannerClient.buildOfflineRulePlan(
            project = project,
            clips = listOf(clip),
            editInstruction = "",
            style = NarrativeStyle.GUIDE,
            bgmTrack = BgmTrack.NONE,
            targetDurationSec = 0
        )
        val beat = plan.beats.single()
        assertEquals(4400L, beat.trimStartMs)
        assertEquals(7000L, beat.trimEndMs)
        assertTrue(beat.reason.contains("声音高光·启发式"))
        assertTrue(beat.reason.contains("掌声"))

        // 总开关关闭：不参考声音高光（无画质采样时回退为整段保留）
        val planOff = NarrativePlannerClient.buildOfflineRulePlan(
            project = project,
            clips = listOf(clip),
            editInstruction = "",
            style = NarrativeStyle.GUIDE,
            bgmTrack = BgmTrack.NONE,
            targetDurationSec = 0,
            useSoundHighlights = false
        )
        val beatOff = planOff.beats.single()
        assertEquals(0L, beatOff.trimStartMs)
        assertEquals(8000L, beatOff.trimEndMs)
        assertFalse(beatOff.reason.contains("声音高光"))

        // 有口述场记的镜头：仍优先保护口播完整，不被声音高光替换
        val talkingClip = clip.copy(id = 12L, voiceNote = "这家店真的很好吃")
        val planTalking = NarrativePlannerClient.buildOfflineRulePlan(
            project = project,
            clips = listOf(talkingClip),
            editInstruction = "",
            style = NarrativeStyle.GUIDE,
            bgmTrack = BgmTrack.NONE,
            targetDurationSec = 0
        )
        val beatTalking = planTalking.beats.single()
        assertTrue(beatTalking.reason.contains("保护真实口述完整"))
        assertEquals(0L, beatTalking.trimStartMs)
    }

    @Test
    fun offlineAgentToolChainUsesSoundHighlightAnchorAndHonorsToggle() {
        val project = demoProject()
        val clinkJson = SoundHighlightCodec.encode(
            ClipSoundHighlightState(
                events = listOf(sampleEvent("auto-1-clink-5000", SoundEventType.CLINK, 5000L, 5600L, confidence = 0.80f)),
                isAnalyzed = true
            )
        )
        val clip = clip(id = 21L, durationMs = 8000L, audioHighlightsJson = clinkJson)
        val speech: (ClipEntity) -> SpeechAnalysisResult = { c ->
            SpeechAnalysisResult(c.id, c.durationMs, 0L, c.durationMs, emptyList(), "TEST")
        }
        val vo: (ClipEntity, String) -> Pair<String?, String> = { _, _ -> "PENDING" to "x" }

        val ws = MutableEditWorkspace(project, listOf(clip))
        VideoEditAgent.runDeterministicToolChain(
            workspace = ws,
            instruction = "一键精剪",
            speechAnalyzer = speech,
            voiceoverSynthesizer = vo
        )
        val cut = ws.clips.first()
        // 碰杯中点 5300ms，默认取窗 3200ms → 3700..6900，reason 写入声音高光依据
        assertEquals(3700L, cut.trimStartMs)
        assertEquals(6900L, cut.trimEndMs)
        assertTrue(cut.selectionReason.contains("声音高光"))
        assertTrue(cut.selectionReason.contains("碰杯/碗筷"))
        assertTrue(ws.steps.any { it.toolName == "timeline_cut" && it.resultSummary.contains("声音高光") })

        // 关闭总开关：不参考声音高光，回退为裁除首尾 300ms 废帧
        val wsOff = MutableEditWorkspace(project, listOf(clip))
        VideoEditAgent.runDeterministicToolChain(
            workspace = wsOff,
            instruction = "一键精剪",
            speechAnalyzer = speech,
            voiceoverSynthesizer = vo,
            soundHighlightsEnabled = false
        )
        val cutOff = wsOff.clips.first()
        assertEquals(300L, cutOff.trimStartMs)
        assertEquals(7700L, cutOff.trimEndMs)
        assertFalse(cutOff.selectionReason.contains("声音高光"))

        // 有口述场记时仍保护口播、不按声音高光取窗
        val wsTalk = MutableEditWorkspace(project, listOf(clip.copy(id = 22L, voiceNote = "干杯！")))
        VideoEditAgent.runDeterministicToolChain(
            workspace = wsTalk,
            instruction = "一键精剪",
            speechAnalyzer = speech,
            voiceoverSynthesizer = vo
        )
        // 口述镜头不按声音高光取窗（此处语音窗覆盖整段，回退为裁除首尾 300ms 废帧）
        assertEquals(300L, wsTalk.clips.first().trimStartMs)
        assertEquals(7700L, wsTalk.clips.first().trimEndMs)
        assertFalse(wsTalk.clips.first().selectionReason.contains("声音高光"))
    }

    // ------------------------------------------------------------------
    // 6. 成片时间线映射、开关、摘要、AI 参考与导出文本
    // ------------------------------------------------------------------

    @Test
    fun timelineMappingRespectsTrimSpeedAndToggle() {
        // 片段 1：原片 10s，裁剪 1s..5s，1.0x → 成片 0..4000ms
        // 片段 2：原片 8s，裁剪 0..4s，2.0x → 成片 4000..6000ms
        val clip1Events = listOf(
            sampleEvent("auto-1-laughter-2000", SoundEventType.LAUGHTER, 2000L, 3000L),
            sampleEvent("manual-outside", SoundEventType.OTHER, 5500L, 6000L, SoundEventSource.MANUAL, 1f),
            sampleEvent("manual-partial", SoundEventType.CLINK, 800L, 1500L, SoundEventSource.MANUAL, 1f)
        )
        val clip2Events = listOf(sampleEvent("auto-1-cheer-1000", SoundEventType.CHEER, 1000L, 2000L))
        val c1 = clip(id = 1L, durationMs = 10_000L, trimStartMs = 1000L, trimEndMs = 5000L, timelineOrder = 0, audioHighlightsJson = SoundHighlightCodec.encode(ClipSoundHighlightState(events = clip1Events, isAnalyzed = true)))
        val c2 = clip(id = 2L, durationMs = 8000L, trimStartMs = 0L, trimEndMs = 4000L, speed = 2f, timelineOrder = 1, audioHighlightsJson = SoundHighlightCodec.encode(ClipSoundHighlightState(events = clip2Events, isAnalyzed = true)))
        val c3Excluded = clip(id = 3L, durationMs = 8000L, includeInEdit = false, timelineOrder = 2, audioHighlightsJson = SoundHighlightCodec.encode(ClipSoundHighlightState(events = listOf(sampleEvent("auto-1-applause-100", SoundEventType.APPLAUSE, 100L, 900L)), isAnalyzed = true)))

        val mapped = SoundHighlightCodec.mapToTimeline(listOf(c1, c3Excluded, c2), enabled = true)
        assertEquals(4, mapped.size)
        // 按片段顺序、片段内起点排序
        assertEquals(listOf("manual-partial", "auto-1-laughter-2000", "manual-outside", "auto-1-cheer-1000"), mapped.map { it.event.id })
        // 部分重叠事件：裁剪到裁剪窗口 1000..1500 → 成片 0..500，仍显示
        val partial = mapped[0]
        assertTrue(partial.withinTrim)
        assertEquals(0L, partial.globalStartMs)
        assertEquals(500L, partial.globalEndMs)
        assertEquals(1, partial.clipIndex)
        // 完整事件：2000..3000 → 成片 1000..2000
        val laugh = mapped[1]
        assertTrue(laugh.withinTrim)
        assertEquals(1000L, laugh.globalStartMs)
        assertEquals(2000L, laugh.globalEndMs)
        // 裁剪范围外事件：不显示标记，边界取片段末尾 4000ms
        val outside = mapped[2]
        assertFalse(outside.withinTrim)
        assertEquals(4000L, outside.globalStartMs)
        assertEquals(4000L, outside.globalEndMs)
        // 倍速片段：源 1000..2000ms 在 2.0x 下 → 成片 4000+500..4000+1000
        val cheer = mapped[3]
        assertTrue(cheer.withinTrim)
        assertEquals(2, cheer.clipIndex)
        assertEquals(4500L, cheer.globalStartMs)
        assertEquals(5000L, cheer.globalEndMs)
        assertTrue(cheer.key.startsWith("2:"))

        // 总开关关闭 → 不映射任何标记
        assertTrue(SoundHighlightCodec.mapToTimeline(listOf(c1, c2), enabled = false).isEmpty())
        // 无高光 / 空列表
        assertTrue(SoundHighlightCodec.mapToTimeline(emptyList(), enabled = true).isEmpty())
        assertTrue(SoundHighlightCodec.mapToTimeline(listOf(clip(id = 9L)), enabled = true).isEmpty())
    }

    @Test
    fun summaryCountsAndAiReferenceHonorHonestScoringAndToggle() {
        val laugh = sampleEvent("auto-1-laughter-1200", SoundEventType.LAUGHTER, 1200L, 2500L, confidence = 0.86f)
        val clink = sampleEvent("auto-2-clink-5000", SoundEventType.CLINK, 5000L, 5400L, confidence = 0.70f)
        val ambience = sampleEvent("auto-3-ambience-7000", SoundEventType.AMBIENCE_SHIFT, 7000L, 8800L, confidence = 0.90f)
        val manual = SoundHighlightEvent(
            id = "manual-1-1", type = SoundEventType.OTHER, startMs = 3000L, endMs = 3600L,
            confidence = 1f, source = SoundEventSource.MANUAL, tags = listOf("手动打点"), evidence = "手动添加", note = "朋友干杯"
        )
        val events = listOf(laugh, clink, ambience, manual)
        val counts = SoundHighlightCodec.countByType(events)
        assertEquals(1, counts[SoundEventType.LAUGHTER])
        assertEquals(1, counts[SoundEventType.CLINK])
        assertEquals(1, counts[SoundEventType.AMBIENCE_SHIFT])
        assertEquals(1, counts[SoundEventType.OTHER])
        assertEquals(0, counts[SoundEventType.CHEER] ?: 0)
        val summary = SoundHighlightCodec.summaryLine(events)
        assertTrue(summary.contains("共 4 个高光点（自动 3 / 手动 1）"))
        assertTrue(summary.contains("笑声 1"))
        assertTrue(summary.contains("碰杯/碗筷 1"))
        assertEquals("暂无高光点", SoundHighlightCodec.summaryLine(emptyList()))

        val c = clip(
            id = 7L, durationMs = 10_000L,
            audioHighlightsJson = SoundHighlightCodec.encode(ClipSoundHighlightState(events = events, isAnalyzed = true))
        )
        // 粗剪锚点：笑声（权重 1.0 × 0.86 × 时长系数）优先于环境突变（0.6）与碰杯
        val anchor = SoundHighlightCodec.primaryHighlightForCut(c, enabled = true)
        assertNotNull(anchor)
        assertEquals(SoundEventType.LAUGHTER, anchor!!.type)
        assertNull(SoundHighlightCodec.primaryHighlightForCut(c, enabled = false))

        val ref = SoundHighlightCodec.buildAiReference(c, enabled = true)
        assertTrue(ref.startsWith("声音高光(端侧启发式，非准确率): "))
        assertTrue(ref.contains("笑声 1200–2500ms(规则分0.86"))
        assertTrue(ref.contains("备注:朋友干杯"))
        assertTrue(ref.contains("环境突变"))
        assertEquals("", SoundHighlightCodec.buildAiReference(c, enabled = false))
        assertEquals("", SoundHighlightCodec.buildAiReference(clip(id = 8L), enabled = true))

        // 裁剪范围外的自动高光不作为锚点；窗口内无高光 → null
        val trimmed = c.copy(trimStartMs = 6000L, trimEndMs = 9000L)
        val trimmedAnchor = SoundHighlightCodec.primaryHighlightForCut(trimmed, enabled = true)
        assertEquals(SoundEventType.AMBIENCE_SHIFT, trimmedAnchor?.type)
        val noOverlap = c.copy(trimStartMs = 9200L, trimEndMs = 9800L)
        assertNull(SoundHighlightCodec.primaryHighlightForCut(noOverlap, enabled = true))

        // 导出文本
        val timeline = SoundHighlightCodec.mapToTimeline(listOf(c), enabled = true)
        val text = SoundHighlightCodec.buildExportText("周末聚会", timeline, enabled = true, isDemoData = false)
        assertTrue(text.contains("项目：周末聚会"))
        assertTrue(text.contains(SoundHighlightEngineInfo.ENGINE_LABEL))
        assertTrue(text.contains("不含 AI"))
        assertTrue(text.contains("[笑声]"))
        assertTrue(text.contains("规则分 0.86（非准确率）  自动·启发式"))
        assertTrue(text.contains("备注：朋友干杯"))
        // 手动打点行只标注一次「手动打点」，不重复出现「手动  手动」
        assertTrue(text.lines().any { it.contains("[其他高光]") && it.contains("手动打点") && !it.contains("手动  手动") })
        val textOff = SoundHighlightCodec.buildExportText("周末聚会", timeline, enabled = false, isDemoData = true)
        assertTrue(textOff.contains("开关已关闭"))
        assertTrue(textOff.contains("（演示数据）"))
    }
}
