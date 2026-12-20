package com.cuelens.app

import com.cuelens.app.data.ClipEntity
import com.cuelens.app.multicam.MulticamAlignEstimate
import com.cuelens.app.multicam.MulticamAlignmentSource
import com.cuelens.app.multicam.MulticamAlignmentStatus
import com.cuelens.app.multicam.MulticamAlignerConfig
import com.cuelens.app.multicam.MulticamAudioAligner
import com.cuelens.app.multicam.MulticamAudioExtractor
import com.cuelens.app.multicam.MulticamAutoInput
import com.cuelens.app.multicam.MulticamCamera
import com.cuelens.app.multicam.MulticamCameraPreference
import com.cuelens.app.multicam.MulticamCodec
import com.cuelens.app.multicam.MulticamCutPlanner
import com.cuelens.app.multicam.MulticamCutSegment
import com.cuelens.app.multicam.MulticamEngineInfo
import com.cuelens.app.multicam.MulticamPlannerCamera
import com.cuelens.app.multicam.MulticamPlannerConfig
import com.cuelens.app.multicam.MulticamProjectState
import com.cuelens.app.multicam.MulticamSegmentPin
import com.cuelens.app.multicam.buildCameraLabels
import com.cuelens.app.multicam.formatOffsetSeconds
import com.cuelens.app.multicam.formatSignedMs
import com.cuelens.app.multicam.formatTimelineTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

private const val SR = 16_000

/**
 * 多机位自动对齐（端侧音频对齐 · 启发式）JVM 单测：
 * 1. 合成波形（含环境声、语音式起伏与拍板声）经已知偏移切片后，验证互相关 / 拍板声配对 / 波形微调估算的偏移与置信度；
 * 2. 无关音频 / 静音 / 无音轨 / 过短音轨的诚实降级；
 * 3. 编解码容错、手动微调、恢复自动、更换基准、机位偏好与手动指定区间；
 * 4. 机位建议（滞回 / 最短停留 / 手动选择优先 / 优先与不参与 / 锁定保护 / 低置信度标注）与同步切换时间线改写。
 */
class MulticamAlignmentEngineTest {

    // ==================================================================
    // 合成波形生成工具
    // ==================================================================

    /**
     * 合成一段「同一场景」的主音频（浮点，-1..1）：缓慢起伏的环境噪声 + 带音节包络的谐波「人声式」短句 + 拍板声瞬态。
     * 同一 master 在不同起点的切片即对应不同机位在原场景中不同时间开始 / 结束录制。
     */
    private fun masterScene(durationMs: Int, seed: Long, clapTimesMs: List<Int>): FloatArray {
        val n = durationMs * SR / 1000
        val out = FloatArray(n)
        var state = seed * 6364136223846793005L + 1442695040888963407L
        fun nextNoise(): Float {
            state = state * 6364136223846793005L + 1442695040888963407L
            return ((state ushr 40).toInt() / 8388608f) - 1f
        }
        // 1) 环境声：低通噪声 + 缓慢起伏（0.2–0.45Hz）
        var lp1 = 0f
        var lp2 = 0f
        val modHz = 0.22f + 0.05f * ((seed % 5).toInt())
        for (i in 0 until n) {
            val t = i.toFloat() / SR
            val w = nextNoise()
            lp1 += 0.08f * (w - lp1)
            lp2 += 0.02f * (w - lp2)
            val mod = 0.5f + 0.5f * sin(2.0 * PI * modHz * t).toFloat()
            out[i] += (lp1 * 0.9f + lp2 * 1.6f) * 0.5f * (0.35f + 0.65f * mod)
        }
        // 2) 语音式短句：不同基频的谐波 + 4Hz 左右音节包络
        var t0 = 350
        var phrase = 0
        while (t0 < durationMs - 500) {
            val len = 900 + ((phrase * 137 + (seed.toInt() and 0x3ff) * 7) % 650)
            val f0 = 115f + ((phrase * 53 + (seed.toInt() and 0xff)) % 95)
            val s0 = t0 * SR / 1000
            val s1 = min(n, (t0 + len) * SR / 1000)
            for (i in s0 until s1) {
                val t = (i - s0).toFloat() / SR
                val env = (0.5f - 0.5f * cos(2f * PI.toFloat() * 4.1f * t)) * exp(-0.35f * t)
                val tone = sin(2.0 * PI * f0 * t).toFloat() * 0.55f + sin(2.0 * PI * f0 * 2.4 * t).toFloat() * 0.22f
                out[i] += tone * env * 0.32f
            }
            t0 += len + 380 + (phrase * 71) % 260
            phrase++
        }
        // 3) 拍板声：约 90ms 衰减的宽频瞬态 + 高频强调
        clapTimesMs.forEach { ct ->
            val start = ct * SR / 1000
            val len = 95 * SR / 1000
            var hp = 0f
            var prev = 0f
            for (i in 0 until len) {
                val pos = start + i
                if (pos >= n) break
                val t = i.toFloat() / SR
                val w = nextNoise()
                hp = 0.80f * (hp + w - prev)
                prev = w
                out[pos] += hp * exp(-t / 0.017f) * 0.95f
            }
        }
        return out
    }

    /** 把 master 的 [startMs, startMs + durMs) 切片按增益缩放并叠加独立麦克风底噪，量化为 16-bit PCM。 */
    private fun sliceToPcm(
        master: FloatArray,
        startMs: Int,
        durMs: Int,
        gain: Float = 1f,
        noiseSeed: Long = 1L,
        noiseAmp: Float = 0f
    ): ShortArray {
        val n = durMs * SR / 1000
        val s0 = startMs * SR / 1000
        var state = noiseSeed * 6364136223846793005L + 987654321L
        return ShortArray(n) { i ->
            var v = if (s0 + i < master.size) master[s0 + i] * gain else 0f
            if (noiseAmp > 0f) {
                state = state * 6364136223846793005L + 1442695040888963407L
                v += (((state ushr 40).toInt() / 8388608f) - 1f) * noiseAmp
            }
            (v * 32000f).roundToInt().coerceIn(-32768, 32767).toShort()
        }
    }

    private fun rms(samples: ShortArray): Float {
        if (samples.isEmpty()) return 0f
        var acc = 0.0
        for (s in samples) {
            val v = s / 32768.0
            acc += v * v
        }
        return sqrt(acc / samples.size).toFloat()
    }

    private fun silence(durationMs: Int): ShortArray = ShortArray(durationMs * SR / 1000)

    private fun sine(freqHz: Double, durationMs: Int, amp: Float = 0.4f): ShortArray {
        val n = durationMs * SR / 1000
        return ShortArray(n) { i -> (sin(2.0 * PI * freqHz * i / SR) * amp * 32767).roundToInt().toShort() }
    }

    private fun assertNear(expected: Long, actual: Long, toleranceMs: Long, label: String) {
        assertTrue("$label：期望 $expected ms（容差 ±$toleranceMs），实际 $actual ms", abs(expected - actual) <= toleranceMs)
    }

    // 主场景：20 秒，含 7 次拍板声
    private val clapTimes = listOf(2_500, 5_200, 8_100, 11_500, 14_200, 17_100, 18_600)
    private val master by lazy { masterScene(20_000, seed = 42L, clapTimesMs = clapTimes) }

    // ==================================================================
    // 1. 合成波形偏移验证（轴向正 / 负偏移、非 10ms 整倍数、增益差与独立底噪）
    // ==================================================================

    @Test
    fun align_positiveOffsetFromSyntheticWaveform_isRecoveredWithHighConfidence() {
        // 基准机位：master 3.0s–12.0s；候选机位：master 5.35s–12.35s → 候选晚 2350ms 开始（正偏移）
        val anchor = sliceToPcm(master, 3_000, 9_000, gain = 1.0f, noiseSeed = 11L, noiseAmp = 0.004f)
        val candidate = sliceToPcm(master, 5_350, 7_000, gain = 0.62f, noiseSeed = 91L, noiseAmp = 0.006f)
        val est = MulticamAudioAligner.alignPcm(anchor, candidate)

        assertTrue(est.valid)
        assertTrue(est.audioAvailable)
        assertNear(2_350L, est.offsetMs, 5L, "正偏移")
        assertTrue("置信度应偏高：${est.confidence}", est.confidence >= 0.70f)
        assertEquals(MulticamAlignmentStatus.ALIGNED, est.status)
        assertTrue("应检测到拍板声配对：${est.evidence}", est.clapMatched >= 2)
        assertTrue("拍板声应与包络一致：${est.evidence}", est.clapSupported)
        assertFalse(est.clapConflict)
        assertTrue("重叠约 6.65s：${est.overlapMs}", est.overlapMs in 6_500L..6_800L)
        assertTrue("峰值应较高：${est.peakScore}", est.peakScore >= 0.45f)
        assertTrue(est.evidence.contains("包络互相关"))
        assertTrue(est.evidence.contains("拍板声"))
    }

    @Test
    fun align_negativeOffsetFromSyntheticWaveform_isRecovered() {
        // 基准机位：master 3.0s–12.0s；候选机位：master 1.25s–10.25s → 候选举早 1750ms 开始（负偏移）
        val anchor = sliceToPcm(master, 3_000, 9_000, gain = 1.0f, noiseSeed = 21L, noiseAmp = 0.004f)
        val candidate = sliceToPcm(master, 1_250, 9_000, gain = 1.28f, noiseSeed = 22L, noiseAmp = 0.006f)
        val est = MulticamAudioAligner.alignPcm(anchor, candidate)

        assertTrue(est.valid)
        assertNear(-1_750L, est.offsetMs, 5L, "负偏移")
        assertTrue("置信度应偏高：${est.confidence}", est.confidence >= 0.70f)
        assertEquals(MulticamAlignmentStatus.ALIGNED, est.status)
        assertTrue("拍板声配对：${est.evidence}", est.clapMatched >= 2)
        assertTrue(est.clapSupported)
        assertTrue(est.evidence.contains("拍板声"))
    }

    @Test
    fun align_nonFrameMultipleOffset_isRefinedByWaveformToMillisecondPrecision() {
        // 偏移 425ms（不是 10ms 帧的整倍数，且含 5ms 级细节：改为 1235ms 更严格）
        val anchor = sliceToPcm(master, 3_000, 9_000, gain = 1.0f, noiseSeed = 31L, noiseAmp = 0.003f)
        val candidate = sliceToPcm(master, 4_235, 8_000, gain = 0.8f, noiseSeed = 32L, noiseAmp = 0.005f)
        val est = MulticamAudioAligner.alignPcm(anchor, candidate)

        assertTrue(est.valid)
        assertNear(1_235L, est.offsetMs, 4L, "非整帧偏移")
        assertTrue("应启用局部波形微调：${est.evidence}", est.waveformRefined)
        assertTrue("波形相关应较高：${est.waveformCorr}", est.waveformCorr >= 0.6f)
        assertTrue("置信度：${est.confidence}", est.confidence >= 0.70f)
        assertEquals(MulticamAlignmentStatus.ALIGNED, est.status)
        assertTrue(est.evidence.contains("波形微调"))
    }

    @Test
    fun align_identicalPcmShiftedByFractionalFrame_recoversExactOffset() {
        // 完全同源（只做样点截取）的非周期合成旋律信号（随机音符时长 + 不同基频）：无周期歧义，验证波形互相关可达 1ms 级
        val durMs = 6_000
        val n = durMs * SR / 1000
        val total = n + 3_000 * SR / 1000
        val src = FloatArray(total)
        var pos = 0
        var state = 12345L
        val freqs = floatArrayOf(196f, 247f, 294f, 330f, 392f, 440f, 494f, 587f)
        while (pos < total) {
            state = state * 6364136223846793005L + 1442695040888963407L
            val durMsNote = 170 + ((state ushr 33).toInt() % 260)
            val f = freqs[((state ushr 50).toInt() and 7)]
            val len = durMsNote * SR / 1000
            for (i in 0 until len) {
                if (pos + i >= total) break
                val t = i.toFloat() / SR
                val env = 0.5f - 0.5f * cos(2f * PI.toFloat() * t / (durMsNote / 1000f))
                src[pos + i] = (sin(2.0 * PI * f * t).toFloat() * 0.55f + sin(2.0 * PI * f * 2.0 * t).toFloat() * 0.22f) * env * 0.6f
            }
            pos += len + 40 * SR / 1000
        }
        val anchor = ShortArray(n) { i -> (src[i] * 32000f).roundToInt().toShort() }
        val shiftMs = 1_070
        val off = shiftMs * SR / 1000
        val candidate = ShortArray(n) { i -> (src[i + off] * 32000f).roundToInt().toShort() }

        val est = MulticamAudioAligner.alignPcm(anchor, candidate)
        assertTrue(est.valid)
        assertNear(shiftMs.toLong(), est.offsetMs, 1L, "同源多音信号偏移")
        assertTrue(est.waveformRefined)
        assertEquals(MulticamAlignmentStatus.ALIGNED, est.status)
        assertTrue("纯音 / 多音信号无拍板声，应如实说明：${est.evidence}", est.clapMatched == 0 && est.evidence.contains("拍板声 0/0"))
    }

    @Test
    fun align_additiveNoiseAndGainDifference_stillRecoversOffset() {
        // 不同增益 + 较强独立底噪（约 12–15dB SNR），包络互相关仍应找回偏移
        val anchor = sliceToPcm(master, 4_000, 8_000, gain = 1.0f, noiseSeed = 71L, noiseAmp = 0.02f)
        val candidate = sliceToPcm(master, 6_650, 7_000, gain = 0.42f, noiseSeed = 72L, noiseAmp = 0.035f)
        val est = MulticamAudioAligner.alignPcm(anchor, candidate)

        assertTrue(est.valid)
        assertNear(2_650L, est.offsetMs, 15L, "含噪偏移")
        assertTrue("置信度：${est.confidence}", est.confidence >= 0.50f)
        assertTrue("状态：${est.status}", est.status == MulticamAlignmentStatus.ALIGNED || est.status == MulticamAlignmentStatus.LOW_CONFIDENCE)
    }

    @Test
    fun align_shortOverlapUnderTwoSeconds_isReportedAsLowConfidenceOrFailed() {
        // 两段 6s 片段仅重叠约 1.6s（接近最短重叠）：结果必须如实给出较低把握度，不能谎称高置信度
        val anchor = sliceToPcm(master, 2_000, 6_000, gain = 1f, noiseSeed = 5L, noiseAmp = 0.004f)
        val candidate = sliceToPcm(master, 6_400, 6_000, gain = 1f, noiseSeed = 6L, noiseAmp = 0.004f)
        val est = MulticamAudioAligner.alignPcm(anchor, candidate)

        assertTrue(est.valid)
        assertNear(4_400L, est.offsetMs, 20L, "短重叠偏移")
        assertTrue("重叠约 1.6s：${est.overlapMs}", est.overlapMs in 1_500L..1_700L)
        assertTrue("重叠过短不应给出高置信度：${est.confidence}", est.confidence < MulticamEngineInfo.HIGH_CONFIDENCE)
        assertTrue(est.confidence < 0.75f)
    }

    // ==================================================================
    // 2. 拍板声检测与配对
    // ==================================================================

    @Test
    fun clapDetection_locatesSharpTransientsAndIgnoresSteadySignals() {
        val durMs = 6_000
        val pcm = silence(durMs)
        val truth = listOf(900, 2_400, 4_150)
        truth.forEach { ct ->
            val start = ct * SR / 1000
            var hp = 0f
            var prev = 0f
            var s = ct.toLong() * 7919L + 13L
            for (i in 0 until 70 * SR / 1000) {
                val pos = start + i
                if (pos >= pcm.size) break
                s = s * 6364136223846793005L + 1442695040888963407L
                val w = ((s ushr 40).toInt() / 8388608f) - 1f
                hp = 0.8f * (hp + w - prev)
                prev = w
                val v = hp * exp(-(i.toFloat() / SR) / 0.016f) * 0.9f
                pcm[pos] = (v * 32000f).roundToInt().coerceIn(-32768, 32767).toShort()
            }
        }
        // 低幅环境底噪
        for (i in pcm.indices) {
            val bg = (sin(2.0 * PI * 180.0 * i / SR) * 0.02 + sin(2.0 * PI * 57.0 * i / SR + 1.0) * 0.015)
            pcm[i] = (pcm[i] + bg * 32767).roundToInt().coerceIn(-32768, 32767).toShort()
        }
        val claps = MulticamAudioAligner.extractFeatures(pcm, keepPcm = false).claps
        assertEquals("应检测到 3 次拍板声：$claps", 3, claps.size)
        truth.forEachIndexed { idx, t ->
            assertNear(t.toLong(), claps[idx].timeMs, 20L, "第 ${idx + 1} 次拍板声")
        }

        // 稳态正弦 / 缓慢起伏信号不应产生拍板声
        val steady = MulticamAudioAligner.extractFeatures(sine(440.0, 4_000), keepPcm = false)
        assertTrue("稳态纯音不应有拍板声：${steady.claps}", steady.claps.isEmpty())
        val slowEnv = ShortArray(4_000 * SR / 1000) { i ->
            val t = i.toFloat() / SR
            (sin(2.0 * PI * 220.0 * t) * (0.25f + 0.2f * sin(2.0 * PI * 0.6 * t).toFloat()) * 32000f).roundToInt().toShort()
        }
        val slowClaps = MulticamAudioAligner.extractFeatures(slowEnv, keepPcm = false).claps
        assertTrue("慢包络信号（非瞬态）不应有拍板声：${slowClaps}", slowClaps.isEmpty())
    }

    @Test
    fun `clap matching resolves offset from isolated claps over silent ambience`() {
        // 近似静音背景 + 3 次拍板声（真实开机拍板场景）：包络互相关很弱，靠拍板声配对仍能给出偏移
        val durMs = 12_000
        fun clapTrack(startMs: Int): ShortArray {
            val pcm = silence(durMs)
            // 极低幅底噪，避免被判为静音
            for (i in pcm.indices) {
                pcm[i] = (sin(2.0 * PI * 110.0 * i / SR) * 0.004 * 32767).roundToInt().toShort()
            }
            listOf(1_500, 4_200, 7_400, 10_000).forEachIndexed { k, tMaster ->
                val local = tMaster - startMs
                if (local < 60 || local > durMs - 120) return@forEachIndexed
                val start = local * SR / 1000
                var hp = 0f
                var prev = 0f
                var s = (k + 1).toLong() * 104729L + startMs
                for (i in 0 until 70 * SR / 1000) {
                    val pos = start + i
                    if (pos >= pcm.size) break
                    s = s * 6364136223846793005L + 1442695040888963407L
                    val w = ((s ushr 40).toInt() / 8388608f) - 1f
                    hp = 0.8f * (hp + w - prev)
                    prev = w
                    val v = hp * exp(-(i.toFloat() / SR) / 0.016f) * 0.85f
                    pcm[pos] = (pcm[pos] + v * 32000f).roundToInt().coerceIn(-32768, 32767).toShort()
                }
            }
            return pcm
        }
        // 基准机位从 t=0 开始；候选机位晚 3000ms 开始（只保留拍板声 4200/7400/10000 → 本地 1200/4400/7000）
        val anchor = clapTrack(0)
        val candidate = clapTrack(3_000)
        val est = MulticamAudioAligner.alignPcm(anchor, candidate)

        assertTrue(est.valid)
        assertNear(3_000L, est.offsetMs, 10L, "拍板声主导偏移")
        assertTrue("拍板声应一致配对：${est.evidence}", est.clapMatched >= 2)
        assertTrue(est.clapSupported)
        assertTrue("置信度：${est.confidence}", est.confidence >= 0.30f)
    }

    // ==================================================================
    // 3. 诚实降级：无关音频 / 静音 / 过短 / 无重叠
    // ==================================================================

    @Test
    fun align_unrelatedAudio_returnsLowConfidenceOrFailed() {
        val other = masterScene(20_000, seed = 777L, clapTimesMs = listOf(1_100, 3_900, 6_300, 9_200, 13_300))
        val anchor = sliceToPcm(master, 3_000, 9_000, gain = 1f, noiseSeed = 41L, noiseAmp = 0.004f)
        val unrelated = sliceToPcm(other, 3_000, 9_000, gain = 1f, noiseSeed = 42L, noiseAmp = 0.004f)
        val est = MulticamAudioAligner.alignPcm(anchor, unrelated)

        assertTrue("合法输入应返回估计对象（而非崩溃）", est.valid)
        // 合成无关音频虽可能因节律相似出现中等包络相关（约 0.40），但无明显尖峰（次峰间隔 / 旁瓣比很弱）：区分度门控后必须判为未对齐
        assertTrue("无关音频置信度应低于 0.30：${est.confidence}（${est.evidence}）", est.confidence < 0.30f)
        assertEquals("无关音频应判为未找到可靠对齐", MulticamAlignmentStatus.FAILED, est.status)
        assertTrue("无关音频不应出现明显峰：peak=${est.peakScore} margin=${est.peakMargin} psr=${est.peakToSidelobe}", est.peakMargin < 0.12f && est.peakToSidelobe < 4f)
        assertFalse(est.clapSupported)
    }

    @Test
    fun align_silentOrMissingAudio_reportsNoAudioWithoutFakeConfidence() {
        val scene = sliceToPcm(master, 3_000, 6_000)
        val silent = silence(6_000)
        val est1 = MulticamAudioAligner.alignPcm(scene, silent)
        assertFalse(est1.valid)
        assertEquals(MulticamAlignmentStatus.NO_AUDIO, est1.status)
        assertFalse(est1.audioAvailable)
        assertEquals(0f, est1.confidence, 0.0001f)
        assertTrue(est1.evidence.contains("静音"))

        val est2 = MulticamAudioAligner.alignPcm(silent, silent)
        assertFalse(est2.valid)
        assertEquals(MulticamAlignmentStatus.NO_AUDIO, est2.status)
        assertEquals(0f, est2.confidence, 0.0001f)
    }

    @Test
    fun align_tooShortAudio_reportsFailedGracefully() {
        val short = sine(440.0, 60)
        val scene = sliceToPcm(master, 3_000, 4_000)
        val est = MulticamAudioAligner.alignPcm(scene, short)
        assertFalse(est.valid)
        assertEquals(MulticamAlignmentStatus.FAILED, est.status)
        assertEquals(0f, est.confidence, 0.0001f)
        assertTrue(est.reason.contains("过短"))
    }

    @Test
    fun align_windowLongerThanShortClip_handlesContainmentOffset() {
        // 基准 4s 被完整包含在候选 14s 的中间（候选早 5s 开始）：验证合法偏移范围覆盖「包含」情形
        val anchor = sliceToPcm(master, 8_000, 4_000, gain = 1f, noiseSeed = 51L, noiseAmp = 0.003f)
        val candidate = sliceToPcm(master, 3_000, 14_000, gain = 0.9f, noiseSeed = 52L, noiseAmp = 0.003f)
        val est = MulticamAudioAligner.alignPcm(anchor, candidate)

        assertTrue(est.valid)
        assertNear(-5_000L, est.offsetMs, 10L, "候选包含基准（负偏移）")
        assertTrue("置信度：${est.confidence}", est.confidence >= 0.50f)
    }

    // ==================================================================
    // 4. 底层数值逻辑（FFT 互相关 / 重采样）
    // ==================================================================

    @Test
    fun normalizedCrossCorrelation_peaksAtTrueLag() {
        val rnd = java.util.Random(7L)
        val n = 64
        val a = FloatArray(n) { rnd.nextFloat() * 2f - 1f }
        // 候选 B 相对基准 A 晚 20 帧开始（B[i] = A[i + 20]）→ 按 A[t] ↔ B[t - lag] 口径，峰应在 lag = +20
        val b = FloatArray(n) { i -> if (i + 20 < n) a[i + 20] else 0f }
        val minLag = -20
        val maxLag = 30
        var nfft = 1
        while (nfft < 2 * n - 1) nfft = nfft shl 1
        val ncc = MulticamAudioAligner.normalizedCrossCorrelation(a, b, n, n, minLag, maxLag, nfft)
        var bestLag = minLag
        var bestVal = -2.0
        for (lag in minLag..maxLag) {
            val v = ncc[lag - minLag]
            if (v > bestVal) {
                bestVal = v
                bestLag = lag
            }
        }
        assertEquals("互相关峰应在 lag=20", 20, bestLag)
        assertTrue("峰值得分应接近 1：$bestVal", bestVal > 0.98)
    }

    @Test
    fun fft_roundTripRestoresSignal() {
        val n = 256
        val re = DoubleArray(n) { sin(it * 0.37) + cos(it * 0.11) * 0.5 }
        val im = DoubleArray(n)
        val original = re.copyOf()
        MulticamAudioAligner.fft(re, im, invert = false)
        MulticamAudioAligner.fft(re, im, invert = true)
        for (i in 0 until n) {
            assertEquals("FFT 往返实部 #$i", original[i], re[i], 1e-9)
            assertEquals("FFT 往返虚部 #$i", 0.0, im[i], 1e-9)
        }
    }

    @Test
    fun resampleMonoTo16k_keepsDurationAndFrequency() {
        val srcRate = 44_100
        val durMs = 500
        val src = ShortArray(srcRate * durMs / 1000) { i ->
            (sin(2.0 * PI * 440.0 * i / srcRate) * 0.5 * 32767).roundToInt().toShort()
        }
        val out = MulticamAudioAligner.resampleMonoTo16k(src, srcRate)
        assertEquals(8_000, out.size)
        // 统计过零次数估算频率约 440Hz（±3%）
        var zc = 0
        for (i in 1 until out.size) {
            if (out[i - 1] < 0 && out[i] >= 0) zc++
        }
        val estHz = zc * 1000.0 / durMs
        assertTrue("重采样后频率应约 440Hz，实际 $estHz", abs(estHz - 440.0) < 15.0)
        assertEquals(8_000, MulticamAudioAligner.resampleMonoTo16k(ShortArray(8_000), 16_000).size)
    }

    // ==================================================================
    // 4.5 解码适配层（WAV 路径：44.1kHz 立体声 → 流式下混 + 线性重采样 → 16kHz 单声道）
    // ==================================================================

    @Test
    fun extractor_wavPathDownmixesStereoAndResamplesTo16kMono() = kotlinx.coroutines.runBlocking {
        val dir = kotlin.io.path.createTempDirectory("cuelens_multicam_wav").toFile()
        try {
            val srcRate = 44_100
            val durMs = 1_500
            val frames = srcRate * durMs / 1000
            val file = java.io.File(dir, "stereo_tone.wav")
            val dataBytes = frames * 4
            val header = java.nio.ByteBuffer.allocate(44).order(java.nio.ByteOrder.LITTLE_ENDIAN).apply {
                put("RIFF".toByteArray(Charsets.US_ASCII)); putInt(36 + dataBytes)
                put("WAVE".toByteArray(Charsets.US_ASCII))
                put("fmt ".toByteArray(Charsets.US_ASCII)); putInt(16); putShort(1); putShort(2) // PCM, 立体声
                putInt(srcRate); putInt(srcRate * 4); putShort(4); putShort(16)
                put("data".toByteArray(Charsets.US_ASCII)); putInt(dataBytes)
            }.array()
            val body = java.nio.ByteBuffer.allocate(dataBytes).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            for (i in 0 until frames) {
                val v = (sin(2.0 * PI * 440.0 * i / srcRate) * 0.35 * 32767).roundToInt().toShort()
                body.putShort(v) // 左声道
                body.putShort((v / 2).toInt().toShort()) // 右声道（幅度不同，下混后应约为 0.75 倍左声道）
            }
            java.io.FileOutputStream(file).use { it.write(header); it.write(body.array()) }

            val res = MulticamAudioExtractor.extractMono16k(file)
            assertTrue(res.message, res.isSuccess)
            val audio = res.audio!!
            assertFalse(audio.truncated)
            // 1500ms @16kHz ≈ 24000 样本（线性重采样首尾少 1–2 个样本）
            assertTrue("样本数应约 24000，实际 ${audio.samples16k.size}", abs(audio.samples16k.size - 24_000) <= 64)
            assertTrue("时长应约 1500ms，实际 ${audio.durationMs}", abs(audio.durationMs - 1_500L) <= 5L)
            // 下混 (L + R/2) / 2 = 0.75 × 0.35 振幅 → RMS ≈ 0.1857 → 约 -14.6 dBFS
            val rmsDb = 20.0 * kotlin.math.log10(rms(audio.samples16k).toDouble())
            assertTrue("下混 + 重采样后 RMS 应约 -14.6 dBFS，实际 $rmsDb", abs(rmsDb - (-14.6)) < 1.5)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun extractor_missingOrTooShortWavReportsHonestError() = kotlinx.coroutines.runBlocking {
        val dir = kotlin.io.path.createTempDirectory("cuelens_multicam_wav_bad").toFile()
        try {
            val missing = MulticamAudioExtractor.extractMono16k(java.io.File(dir, "nope.mp4"))
            assertFalse(missing.isSuccess)
            assertEquals(com.cuelens.app.multicam.MulticamAudioError.FILE_MISSING, missing.error)

            // 仅有 10ms 的 16-bit 单声道 WAV → TOO_SHORT（不会假装成功）
            val shortFile = java.io.File(dir, "short.wav")
            val frames = 441 // 10ms @44.1k，小于最小 100ms
            val dataBytes = frames * 2
            val header = java.nio.ByteBuffer.allocate(44).order(java.nio.ByteOrder.LITTLE_ENDIAN).apply {
                put("RIFF".toByteArray(Charsets.US_ASCII)); putInt(36 + dataBytes)
                put("WAVE".toByteArray(Charsets.US_ASCII))
                put("fmt ".toByteArray(Charsets.US_ASCII)); putInt(16); putShort(1); putShort(1)
                putInt(44_100); putInt(44_100 * 2); putShort(2); putShort(16)
                put("data".toByteArray(Charsets.US_ASCII)); putInt(dataBytes)
            }.array()
            java.io.FileOutputStream(shortFile).use { it.write(header); it.write(ByteArray(dataBytes)) }
            val short = MulticamAudioExtractor.extractMono16k(shortFile)
            assertFalse(short.isSuccess)
            assertEquals(com.cuelens.app.multicam.MulticamAudioError.TOO_SHORT, short.error)
        } finally {
            dir.deleteRecursively()
        }
    }

    // ==================================================================
    // 5. 编解码容错与状态操作
    // ==================================================================

    private fun sampleCamera(
        clipId: Long,
        tag: String = "同行伙伴机位",
        offsetMs: Long = 2_350L,
        confidence: Float = 0.82f,
        status: MulticamAlignmentStatus = MulticamAlignmentStatus.ALIGNED,
        source: MulticamAlignmentSource = MulticamAlignmentSource.AUTO,
        preference: MulticamCameraPreference = MulticamCameraPreference.AUTO
    ) = MulticamCamera(
        clipId = clipId,
        contributorTag = tag,
        offsetMs = offsetMs,
        confidence = confidence,
        status = status,
        source = source,
        autoOffsetMs = offsetMs,
        autoConfidence = confidence,
        audioAvailable = true,
        clipDurationMs = 8_000L,
        overlapMs = 6_650L,
        peakScore = 0.72f,
        peakMargin = 0.24f,
        peakToSidelobe = 7.3f,
        clapMatched = 2,
        clapTotal = 3,
        waveformRefined = true,
        evidence = "包络互相关：合成峰 0.72；拍板声 2/3",
        preference = preference
    )

    private fun sampleState() = MulticamProjectState(
        anchorClipId = 1L,
        alignedAtMs = 1_700_000_000_000L,
        engineLabel = MulticamEngineInfo.ENGINE_LABEL,
        cameras = listOf(
            MulticamCamera(
                clipId = 1L,
                contributorTag = "主机位",
                offsetMs = 0L,
                confidence = 1f,
                status = MulticamAlignmentStatus.ALIGNED,
                audioAvailable = true,
                clipDurationMs = 9_000L,
                evidence = "基准机位",
                preference = MulticamCameraPreference.AUTO
            ),
            sampleCamera(2L, preference = MulticamCameraPreference.PREFERRED),
            sampleCamera(3L, tag = "主机位", offsetMs = -1_250L, confidence = 0.44f, status = MulticamAlignmentStatus.LOW_CONFIDENCE)
        ),
        pins = listOf(MulticamSegmentPin(3_000L, 6_000L, 2L))
    )

    @Test
    fun codec_roundTripPreservesAllFields() {
        val state = sampleState()
        val decoded = MulticamCodec.decode(MulticamCodec.encode(state))
        assertEquals(state.anchorClipId, decoded.anchorClipId)
        assertEquals(state.alignedAtMs, decoded.alignedAtMs)
        assertEquals(state.engineLabel, decoded.engineLabel)
        assertEquals(state.cameras.size, decoded.cameras.size)
        assertEquals(state.cameras[1], decoded.cameras[1])
        assertEquals(state.cameras[2], decoded.cameras[2])
        assertEquals(state.pins, decoded.pins)
        assertTrue(decoded.isAligned)
        assertTrue(decoded.summaryLine().contains("基准：主机位"))
        assertTrue(decoded.summaryLine().contains("置信度偏低"))

        // 空 / 损坏 JSON 容错
        assertFalse(MulticamCodec.decode("").isAligned)
        assertFalse(MulticamCodec.decode("{not json").isAligned)
        assertFalse(MulticamCodec.decode("""{"v":1,"anchorClipId":99,"cameras":[{"clipId":1,"offsetMs":0}]}""").isAligned)
    }

    @Test
    fun codec_skipsInvalidCamerasAndPins() {
        val raw = """
            {
              "v": 1, "anchorClipId": 10, "alignedAt": 123,
              "cameras": [
                {"clipId": 10, "contributorTag": "主机位", "audioAvailable": true},
                {"clipId": 11, "offsetMs": 500, "autoOffsetMs": 500, "confidence": 0.8, "status": "ALIGNED"},
                {"clipId": 11, "offsetMs": 999},
                {"clipId": -3, "offsetMs": 100},
                {"clipId": 12, "offsetMs": 77, "confidence": 5.0, "status": "???"}
              ],
              "pins": [
                {"startMs": 100, "endMs": 200, "clipId": 11},
                {"startMs": 300, "endMs": 200, "clipId": 11},
                {"startMs": 0, "endMs": 100, "clipId": 404}
              ]
            }
        """.trimIndent()
        val state = MulticamCodec.decode(raw)
        assertEquals(listOf(10L, 11L, 12L), state.cameras.map { it.clipId })
        // 基准机位归一化：offset=0、confidence=1
        assertEquals(0L, state.camera(10L)!!.offsetMs)
        assertEquals(1f, state.camera(10L)!!.confidence, 0.0001f)
        // 重复 clipId 的第二条被跳过
        assertEquals(500L, state.camera(11L)!!.offsetMs)
        // 置信度越界夹取，非法枚举回退
        assertEquals(1f, state.camera(12L)!!.confidence, 0.0001f)
        assertEquals(MulticamAlignmentStatus.FAILED, state.camera(12L)!!.status)
        // 非法 pin 被过滤
        assertEquals(listOf(MulticamSegmentPin(100L, 200L, 11L)), state.pins)
    }

    @Test
    fun codec_mergeAutoAlignment_preservesManualOffsetAndPreferenceAndPins() {
        val existing = sampleState().let { st ->
            MulticamCodec.setOffset(st, 2L, 2_500L) // 手动微调 2 号机位
        }
        val inputs = listOf(
            MulticamAutoInput(1L, "主机位", 9_000L, estimate(offset = 0L, conf = 1f, audio = true)),
            MulticamAutoInput(2L, "同行伙伴机位", 8_000L, estimate(offset = 2_340L, conf = 0.77f, audio = true)),
            MulticamAutoInput(3L, "主机位", 7_000L, estimate(offset = -1_300L, conf = 0.55f, audio = true)),
            MulticamAutoInput(4L, "同行伙伴机位", 5_000L, null, decodeFailureReason = "未检测到音轨（无声视频）")
        )
        val merged = MulticamCodec.mergeAutoAlignment(existing, anchorClipId = 1L, alignedAtMs = 2_000L, inputs = inputs)

        assertEquals(4, merged.cameras.size)
        // 基准机位固定 offset=0 / conf=1
        val anchor = merged.camera(1L)!!
        assertEquals(0L, anchor.offsetMs)
        assertEquals(1f, anchor.confidence, 0.0001f)
        // 手动值保留，自动估算刷新
        val cam2 = merged.camera(2L)!!
        assertTrue(cam2.isManual)
        assertEquals(2_500L, cam2.offsetMs)
        assertEquals(2_340L, cam2.autoOffsetMs)
        assertEquals(0.77f, cam2.autoConfidence, 0.0001f)
        assertEquals(0.77f, cam2.confidence, 0.0001f)
        assertEquals(MulticamCameraPreference.PREFERRED, cam2.preference)
        assertTrue(cam2.evidence.contains("保留") || cam2.evidence.contains("未覆盖手动值"))
        // 非手动机位使用自动值
        val cam3 = merged.camera(3L)!!
        assertFalse(cam3.isManual)
        assertEquals(-1_300L, cam3.offsetMs)
        assertEquals(MulticamAlignmentStatus.ALIGNED, cam3.status)
        // 无音轨新机位诚实标记
        val cam4 = merged.camera(4L)!!
        assertEquals(MulticamAlignmentStatus.NO_AUDIO, cam4.status)
        assertFalse(cam4.audioAvailable)
        assertFalse(cam4.isUsableForSuggestion)
        assertTrue(cam4.failureReason.contains("未检测到音轨"))
        // 锚点未变：保留仍有效的 pins（2 号机位存在）
        assertEquals(listOf(MulticamSegmentPin(3_000L, 6_000L, 2L)), merged.pins)
        assertEquals(2_000L, merged.alignedAtMs)
        // 摘要：手动微调与同来源的失败 / 无音轨机位分别可读呈现
        val summary = merged.summaryLine()
        assertTrue(summary, summary.contains("基准：主机位"))
        assertTrue(summary, summary.contains("手动微调"))
        assertTrue(summary, summary.contains("同行伙伴机位 无可用音轨"))

        // 锚点变化：不保留手动值与旧 pins
        val merged2 = MulticamCodec.mergeAutoAlignment(
            existing = MulticamCodec.setOffset(existing, 2L, 2_500L),
            anchorClipId = 3L,
            alignedAtMs = 3_000L,
            inputs = inputs
        )
        assertEquals(3L, merged2.anchorClipId)
        assertFalse("锚点变化后旧手动偏移不再沿用", merged2.camera(2L)!!.isManual)
        assertEquals(2_340L, merged2.camera(2L)!!.offsetMs)
        assertTrue(merged2.pins.isEmpty())
    }

    private fun estimate(offset: Long, conf: Float, audio: Boolean, status: MulticamAlignmentStatus? = null) =
        MulticamAlignEstimate(
            valid = true,
            offsetMs = offset,
            preciseOffsetMs = offset.toDouble(),
            confidence = conf,
            status = status ?: when {
                conf >= 0.5f -> MulticamAlignmentStatus.ALIGNED
                conf >= 0.3f -> MulticamAlignmentStatus.LOW_CONFIDENCE
                else -> MulticamAlignmentStatus.FAILED
            },
            audioAvailable = audio,
            peakScore = 0.6f,
            peakMargin = 0.2f,
            peakToSidelobe = 6f,
            overlapMs = 5_000L,
            clapMatched = 0,
            clapTotal = 0,
            clapSupported = false,
            clapConflict = false,
            waveformRefined = false,
            waveformCorr = 0f,
            reason = "",
            evidence = "合成依据"
        )

    @Test
    fun codec_manualAdjustResetAndClamping() {
        val base = sampleState()
        // 基准机位不可微调
        assertEquals(base, MulticamCodec.adjustOffset(base, 1L, 100L))
        // ±10ms / ±100ms 步进
        val moved = MulticamCodec.adjustOffset(base, 2L, 100L)
        val cam = moved.camera(2L)!!
        assertTrue(cam.isManual)
        assertEquals(2_450L, cam.offsetMs)
        assertEquals(2_350L, cam.autoOffsetMs)
        val back = MulticamCodec.adjustOffset(moved, 2L, -150L)
        assertEquals(2_300L, back.camera(2L)!!.offsetMs)
        // 精确设置 + 越界夹取
        val clamped = MulticamCodec.setOffset(base, 2L, 9_999_999L)
        assertEquals(MulticamCodec.MAX_ABS_OFFSET_MS, clamped.camera(2L)!!.offsetMs)
        val clampedNeg = MulticamCodec.setOffset(base, 2L, -9_999_999L)
        assertEquals(-MulticamCodec.MAX_ABS_OFFSET_MS, clampedNeg.camera(2L)!!.offsetMs)
        // 恢复自动：回到 auto 值并清除手动来源
        val reset = MulticamCodec.resetOffset(moved, 2L)
        val r = reset.camera(2L)!!
        assertFalse(r.isManual)
        assertEquals(2_350L, r.offsetMs)
        assertEquals(0.82f, r.confidence, 0.0001f)
        // 对无音轨机位手动指定偏移后可用于建议；恢复自动后回到不可用
        val noAudio = MulticamCamera(
            clipId = 9L, contributorTag = "同行伙伴机位", offsetMs = 0L, confidence = 0f,
            status = MulticamAlignmentStatus.NO_AUDIO, audioAvailable = false, autoOffsetMs = 0L, autoConfidence = 0f
        )
        val st = MulticamProjectState(anchorClipId = 1L, alignedAtMs = 1L, cameras = listOf(base.cameras.first(), noAudio))
        assertFalse(noAudio.isUsableForSuggestion)
        val manual = MulticamCodec.setOffset(st, 9L, 4_200L)
        assertTrue(manual.camera(9L)!!.isUsableForSuggestion)
        assertEquals(4_200L, manual.camera(9L)!!.offsetMs)
        val resetNoAudio = MulticamCodec.resetOffset(manual, 9L)
        assertFalse(resetNoAudio.camera(9L)!!.isUsableForSuggestion)
    }

    @Test
    fun codec_reanchorShiftsOffsetsAutoOffsetsAndPins() {
        val base = sampleState()
        // 当前：1 基准(0)，2 号 +2350，3 号 -1250；切到 2 号为新基准（shift = 2350）
        val re = MulticamCodec.reanchor(base, 2L)
        assertEquals(2L, re.anchorClipId)
        val newAnchor = re.camera(2L)!!
        assertEquals(0L, newAnchor.offsetMs)
        assertEquals(0L, newAnchor.autoOffsetMs)
        assertEquals(1f, newAnchor.confidence, 0.0001f)
        assertEquals(MulticamAlignmentSource.AUTO, newAnchor.source)
        val oldAnchor = re.camera(1L)!!
        assertEquals(-2_350L, oldAnchor.offsetMs)
        assertEquals(-2_350L, oldAnchor.autoOffsetMs)
        assertFalse(oldAnchor.isManual)
        val cam3 = re.camera(3L)!!
        assertEquals(-3_600L, cam3.offsetMs)
        assertEquals(-3_600L, cam3.autoOffsetMs)
        assertEquals(listOf(MulticamSegmentPin(650L, 3_650L, 2L)), re.pins)
        // 再切回 1 号：偏移应恢复原值
        val back = MulticamCodec.reanchor(re, 1L)
        assertEquals(0L, back.camera(1L)!!.offsetMs)
        assertEquals(2_350L, back.camera(2L)!!.offsetMs)
        assertEquals(-1_250L, back.camera(3L)!!.offsetMs)
        // 未知机位 / 未对齐状态：保持不变
        assertEquals(base, MulticamCodec.reanchor(base, 404L))
        assertEquals(MulticamProjectState(), MulticamCodec.reanchor(MulticamProjectState(), 1L))
    }

    @Test
    fun codec_preferenceAndPinsRespectManualChoice() {
        val base = sampleState()
        val pref = MulticamCodec.setPreference(base, 2L, MulticamCameraPreference.DISABLED)
        assertEquals(MulticamCameraPreference.DISABLED, pref.camera(2L)!!.preference)
        assertEquals(base, MulticamCodec.setPreference(base, 404L, MulticamCameraPreference.PREFERRED))

        // 已有 pin [3000, 6000)→2；新增 [4500, 7500)→3：重叠部分以后者为准
        val pinned = MulticamCodec.setPin(base, 4_500L, 7_500L, 3L)
        assertEquals(
            listOf(
                MulticamSegmentPin(3_000L, 4_500L, 2L),
                MulticamSegmentPin(4_500L, 7_500L, 3L)
            ),
            pinned.pins
        )
        assertTrue(MulticamCodec.hasPinInRange(pinned, 4_000L, 5_000L))
        assertFalse(MulticamCodec.hasPinInRange(pinned, 7_500L, 8_000L))
        // 新 pin 完全覆盖旧 pin
        val covered = MulticamCodec.setPin(base, 1_000L, 9_000L, 3L)
        assertEquals(listOf(MulticamSegmentPin(1_000L, 9_000L, 3L)), covered.pins)
        // 无效 pin 忽略
        assertEquals(base, MulticamCodec.setPin(base, 5_000L, 5_000L, 2L))
        assertEquals(base, MulticamCodec.setPin(base, 5_000L, 6_000L, 404L))
        // 清除重叠范围：跨边界时保留两侧
        val cleared = MulticamCodec.clearPinRange(covered, 3_000L, 5_000L)
        assertEquals(
            listOf(MulticamSegmentPin(1_000L, 3_000L, 3L), MulticamSegmentPin(5_000L, 9_000L, 3L)),
            cleared.pins
        )
        assertTrue(MulticamCodec.clearAllPins(covered).pins.isEmpty())
        assertTrue(MulticamCodec.clearPinRange(base, 0L, 100L).pins.isNotEmpty())
    }

    @Test
    fun labelsAndFormatters_areStable() {
        val cams = listOf(
            MulticamCamera(clipId = 1L, contributorTag = "主机位"),
            MulticamCamera(clipId = 2L, contributorTag = "同行伙伴机位"),
            MulticamCamera(clipId = 3L, contributorTag = "主机位"),
            MulticamCamera(clipId = 4L, contributorTag = "  ")
        )
        val labels = buildCameraLabels(cams)
        assertEquals("主机位·A", labels[1L])
        assertEquals("同行伙伴机位", labels[2L])
        assertEquals("主机位·B", labels[3L])
        assertEquals("机位", labels[4L])
        assertEquals("+2.350s", formatOffsetSeconds(2_350L))
        assertEquals("-0.420s", formatOffsetSeconds(-420L))
        assertEquals("+0.000s", formatOffsetSeconds(0L))
        assertEquals("+100ms", formatSignedMs(100L))
        assertEquals("-10ms", formatSignedMs(-10L))
        assertEquals("0:03.2", formatTimelineTime(3_200L))
        assertEquals("-0:01.5", formatTimelineTime(-1_500L))
        assertEquals("1:02:03.0", formatTimelineTime(3_723_000L))
    }

    // ==================================================================
    // 6. 机位建议规划器
    // ==================================================================

    private fun cam(
        clipId: Long,
        offsetMs: Long,
        durationMs: Long = 10_000L,
        quality: Float = 80f,
        preference: MulticamCameraPreference = MulticamCameraPreference.AUTO,
        status: MulticamAlignmentStatus = MulticamAlignmentStatus.ALIGNED,
        source: MulticamAlignmentSource = MulticamAlignmentSource.AUTO,
        confidence: Float = 0.8f,
        label: String = "机位$clipId",
        trimStartMs: Long = 0L,
        trimEndMs: Long = 0L,
        userLocked: Boolean = false,
        audioAvailable: Boolean = true
    ) = MulticamPlannerCamera(
        clipId = clipId,
        label = label,
        contributorTag = "机位",
        cameraIndex = clipId.toInt(),
        offsetMs = offsetMs,
        clipDurationMs = durationMs,
        trimStartMs = trimStartMs,
        trimEndMs = trimEndMs,
        confidence = confidence,
        status = status,
        source = source,
        preference = preference,
        qualityScore = quality,
        userLocked = userLocked,
        audioAvailable = audioAvailable
    )

    @Test
    fun planner_switchesToHigherQualityCameraOnlyWhenMarginExceeded() {
        // 基准 A：0–12s，综合分 80 + 5（基准加成）= 85；B：+3s 起 10s，综合分 95 > 85 + 8 → 切到 B
        val a = cam(1L, 0L, durationMs = 12_000L, quality = 80f, label = "主机位A")
        val b = cam(2L, 3_000L, durationMs = 10_000L, quality = 95f, label = "伙伴机位B")
        val r = MulticamCutPlanner.suggest(listOf(a, b), anchorClipId = 1L)
        assertEquals(2, r.segments.size)
        assertEquals(1L, r.segments[0].clipId)
        assertEquals(0L, r.segments[0].startMs)
        assertEquals(3_000L, r.segments[0].endMs)
        assertEquals(0L, r.segments[0].sourceStartMs)
        assertEquals(3_000L, r.segments[0].sourceEndMs)
        assertEquals(2L, r.segments[1].clipId)
        assertEquals(3_000L, r.segments[1].startMs)
        // 节目时间轴以基准机位覆盖窗口 [0, 12s) 为准：B 多出的 12–13s 尾巴不强行切镜
        assertEquals(12_000L, r.segments[1].endMs)
        assertEquals(0L, r.programStartMs)
        assertEquals(12_000L, r.programEndMs)
        // 原片范围 = 全局时间 - 偏移
        assertEquals(0L, r.segments[1].sourceStartMs)
        assertEquals(9_000L, r.segments[1].sourceEndMs)
        assertEquals(1, r.switchCount)
        assertTrue(r.segments[1].reason.contains("综合分更高"))
        assertTrue(r.warnings.none { it.contains("锁定") })

        // B 的优势只有 7 分（未超过滞回 8 分），且与 A 同时结束：保持基准 A，不切换
        val bWeak = cam(2L, 3_000L, durationMs = 9_000L, quality = 92f, label = "伙伴机位B")
        val r2 = MulticamCutPlanner.suggest(listOf(a, bWeak), anchorClipId = 1L)
        assertEquals(1, r2.segments.size)
        assertEquals(1L, r2.segments[0].clipId)
        assertEquals(0L, r2.segments[0].startMs)
        assertEquals(12_000L, r2.segments[0].endMs)
        assertEquals(0, r2.switchCount)
    }

    @Test
    fun planner_absorbsShortAutomaticSwitchIntoNeighbour() {
        // B 仅覆盖 3.0–4.5s（1.5s < 最短停留 2.5s）且分数更高：自动切换应被吸收，整段保持 A
        val a = cam(1L, 0L, durationMs = 12_000L, quality = 80f)
        val b = cam(2L, 3_000L, durationMs = 1_500L, quality = 99f)
        val r = MulticamCutPlanner.suggest(listOf(a, b), anchorClipId = 1L)
        assertEquals(1, r.segments.size)
        assertEquals(1L, r.segments[0].clipId)
        assertEquals(0L, r.segments[0].startMs)
        assertEquals(12_000L, r.segments[0].endMs)
    }

    @Test
    fun planner_respectsManualPinOverAutoAndPreferredPreferences() {
        val a = cam(1L, 0L, durationMs = 12_000L, quality = 80f, label = "主机位A")
        val b = cam(2L, 0L, durationMs = 12_000L, quality = 95f, label = "伙伴机位B")
        // 无手动指定：B 全程分高 → [0,12000] B
        val auto = MulticamCutPlanner.suggest(listOf(a, b), anchorClipId = 1L)
        assertEquals(1, auto.segments.size)
        assertEquals(2L, auto.segments[0].clipId)

        // 手动指定 [3000, 6000) 用基准 A：即使 B 分数更高，也必须尊重手动选择
        val pinned = MulticamCutPlanner.suggest(
            listOf(a, b),
            anchorClipId = 1L,
            pins = listOf(MulticamSegmentPin(3_000L, 6_000L, 1L))
        )
        assertEquals(
            listOf(2L to 0L, 1L to 3_000L, 2L to 6_000L),
            pinned.segments.map { it.clipId to it.startMs }
        )
        assertEquals(listOf(3_000L, 6_000L, 12_000L), pinned.segments.map { it.endMs })
        val manualSeg = pinned.segments[1]
        assertTrue(manualSeg.isManualChoice)
        assertEquals("手动选择机位", manualSeg.reason)
        assertEquals(3_000L, manualSeg.sourceStartMs)
        assertEquals(6_000L, manualSeg.sourceEndMs)
        assertEquals(1, pinned.manualChoiceCount)
        assertTrue(pinned.warnings.any { it.contains("手动指定机位") })

        // 优先机位：B 分低但设为 PREFERRED → B 覆盖的时段始终优先
        val lowB = cam(2L, 2_000L, durationMs = 8_000L, quality = 40f, preference = MulticamCameraPreference.PREFERRED, label = "伙伴机位B")
        val preferred = MulticamCutPlanner.suggest(listOf(a, lowB), anchorClipId = 1L)
        assertEquals(
            listOf(1L to 0L, 2L to 2_000L, 1L to 10_000L),
            preferred.segments.map { it.clipId to it.startMs }
        )
        assertEquals(listOf(2_000L, 10_000L, 12_000L), preferred.segments.map { it.endMs })
        assertEquals(1, preferred.preferredChoiceCount)
        assertTrue(preferred.segments[1].isPreferred)
        assertFalse(preferred.segments[0].isPreferred)

        // 不参与：B 被禁用且非手动指定 → 不进入自动建议，B 的额外覆盖时段也不产生建议
        val disabledB = cam(2L, 3_000L, durationMs = 10_000L, quality = 99f, preference = MulticamCameraPreference.DISABLED)
        val disabled = MulticamCutPlanner.suggest(listOf(a, disabledB), anchorClipId = 1L)
        assertEquals(1, disabled.segments.size)
        assertEquals(1L, disabled.segments[0].clipId)
        assertEquals(0L, disabled.segments[0].startMs)
        assertEquals(12_000L, disabled.segments[0].endMs)
        assertTrue(disabled.warnings.any { it.contains("不参与") })
    }

    @Test
    fun planner_reportsGapsDisabledCamerasLowConfidenceAndLockedCameras() {
        // 基准 A 覆盖 0–12s 但被设为「不参与」；低置信度 B（+3s 起 6s，仅覆盖 3–9s）→ 0–3s 与 9–12s 为空档
        val a = cam(1L, 0L, durationMs = 12_000L, quality = 80f, label = "主机位A", preference = MulticamCameraPreference.DISABLED)
        val b = cam(2L, 3_000L, durationMs = 6_000L, quality = 90f, label = "伙伴机位B", status = MulticamAlignmentStatus.LOW_CONFIDENCE, confidence = 0.42f)
        val r = MulticamCutPlanner.suggest(listOf(a, b), anchorClipId = 1L)
        assertEquals(listOf(2L to 3_000L), r.segments.map { it.clipId to it.startMs })
        assertEquals(listOf(9_000L), r.segments.map { it.endMs })
        assertEquals(0L, r.programStartMs)
        assertEquals(12_000L, r.programEndMs)
        assertEquals(2, r.gaps.size)
        assertEquals(0L, r.gaps[0].startMs)
        assertEquals(3_000L, r.gaps[0].endMs)
        assertEquals(9_000L, r.gaps[1].startMs)
        assertEquals(12_000L, r.gaps[1].endMs)
        assertTrue(r.segments[0].isLowConfidence)
        assertTrue(r.segments[0].reason.contains("置信度偏低"))
        assertTrue(r.warnings.any { it.contains("空档") })
        assertTrue(r.warnings.any { it.contains("置信度偏低") })
        assertTrue(r.warnings.any { it.contains("不参与") })

        // 无音轨且未手动指定 → 不参与并提示
        val normalAnchor = cam(1L, 0L, durationMs = 12_000L, quality = 80f, label = "主机位A")
        val noAudio = cam(3L, 0L, durationMs = 10_000L, status = MulticamAlignmentStatus.NO_AUDIO, source = MulticamAlignmentSource.AUTO, confidence = 0f)
        val r2 = MulticamCutPlanner.suggest(listOf(normalAnchor, noAudio), anchorClipId = 1L)
        assertEquals(1, r2.segments.size)
        assertEquals(1L, r2.segments[0].clipId)
        assertEquals(12_000L, r2.segments[0].endMs)
        assertTrue(r2.warnings.any { it.contains("无可用音轨") && it.contains("未参与") })

        // 手动指定偏移的「无音轨」机位可参与（设为优先 → 其覆盖的 0–10s 采用它，10–12s 回到基准；不标低置信度）
        val manualNoAudio = noAudio.copy(source = MulticamAlignmentSource.MANUAL, offsetMs = 0L, preference = MulticamCameraPreference.PREFERRED)
        val r3 = MulticamCutPlanner.suggest(listOf(normalAnchor, manualNoAudio), anchorClipId = 1L)
        assertEquals(listOf(3L to 0L, 1L to 10_000L), r3.segments.map { it.clipId to it.startMs })
        assertTrue(r3.segments.none { it.isLowConfidence })

        // 用户锁定：标记且仅提示，不阻断生成建议（由同步切换入口阻止）
        val shortAnchor = cam(1L, 0L, durationMs = 5_000L, quality = 80f)
        val locked = cam(2L, 0L, durationMs = 6_000L, quality = 99f, userLocked = true)
        val r4 = MulticamCutPlanner.suggest(listOf(shortAnchor, locked), anchorClipId = 1L)
        assertTrue(r4.hasLockedCameras)
        assertTrue(r4.warnings.any { it.contains("锁定") })
        assertTrue(r4.segments.isNotEmpty())
        assertEquals(5_000L, r4.segments.last().endMs)

        // 全部不可用
        val empty = MulticamCutPlanner.suggest(
            listOf(cam(1L, 0L, status = MulticamAlignmentStatus.FAILED, source = MulticamAlignmentSource.AUTO)),
            anchorClipId = 1L
        )
        assertFalse(empty.isUsable)
        assertTrue(empty.warnings.isNotEmpty())
    }

    @Test
    fun planner_ignoresStalePinsAndClipsPinsToCameraCoverage() {
        val a = cam(1L, 0L, durationMs = 12_000L, quality = 80f, label = "A")
        val b = cam(2L, 0L, durationMs = 12_000L, quality = 95f, label = "B")
        // pin 引用了不存在的机位 → 忽略并提示
        val stale = MulticamCutPlanner.suggest(listOf(a, b), anchorClipId = 1L, pins = listOf(MulticamSegmentPin(1_000L, 2_000L, 404L)))
        assertEquals(1, stale.segments.size)
        assertEquals(2L, stale.segments[0].clipId)
        assertTrue(stale.warnings.any { it.contains("已失效") })

        // pin 超出机位覆盖：B（仅覆盖 6–10s）被指定 [0, 12s) → 仅 6–10s 生效，其余回退自动
        val c = cam(3L, 6_000L, durationMs = 4_000L, quality = 40f, label = "C")
        val clipped = MulticamCutPlanner.suggest(
            listOf(a, c),
            anchorClipId = 1L,
            pins = listOf(MulticamSegmentPin(0L, 12_000L, 3L))
        )
        assertEquals(
            listOf(1L to 0L, 3L to 6_000L, 1L to 10_000L),
            clipped.segments.map { it.clipId to it.startMs }
        )
        assertEquals(listOf(6_000L, 10_000L, 12_000L), clipped.segments.map { it.endMs })
        assertTrue(clipped.segments[1].isManualChoice)
        assertFalse(clipped.segments[0].isManualChoice)
    }

    @Test
    fun planner_excludesCameraWithoutUsableAudioAndSameSummaryGroupsDuplicates() {
        // B 状态为已对齐但音频不可用（无音轨且未手动指定偏移）→ 不参与机位建议
        val a = cam(1L, 0L, durationMs = 10_000L, quality = 80f, label = "主机位A")
        val b = cam(2L, 0L, durationMs = 10_000L, quality = 99f, label = "伙伴机位B", audioAvailable = false)
        val r = MulticamCutPlanner.suggest(listOf(a, b), anchorClipId = 1L)
        assertEquals(1, r.segments.size)
        assertEquals(1L, r.segments[0].clipId)
        assertEquals(10_000L, r.segments[0].endMs)
        assertTrue(r.warnings.any { it.contains("未参与") })

        // 同来源多段无音轨机位在摘要中合并计数
        val state = MulticamProjectState(
            anchorClipId = 1L,
            alignedAtMs = 1L,
            cameras = listOf(
                MulticamCamera(clipId = 1L, contributorTag = "主机位", status = MulticamAlignmentStatus.ALIGNED, audioAvailable = true),
                MulticamCamera(clipId = 2L, contributorTag = "演示数据", status = MulticamAlignmentStatus.NO_AUDIO, audioAvailable = false),
                MulticamCamera(clipId = 3L, contributorTag = "演示数据", status = MulticamAlignmentStatus.NO_AUDIO, audioAvailable = false),
                MulticamCamera(clipId = 4L, contributorTag = "演示数据", status = MulticamAlignmentStatus.FAILED, audioAvailable = true)
            )
        )
        assertEquals("基准：主机位；演示数据 ×2 无可用音轨；演示数据 未找到可靠对齐", state.summaryLine())
        // 投影时无音轨机位被排除（演示数据无声视频不会进入机位建议）
        val clips = listOf(
            baseClip(1L, order = 0, tag = "主机位"),
            baseClip(2L, order = 1, tag = "演示数据"),
            baseClip(3L, order = 2, tag = "演示数据")
        )
        val projected = MulticamCutPlanner.plannerCameras(state, clips)
        assertEquals(listOf(1L), projected.map { it.clipId })
    }

    @Test
    fun planner_fallsBackToEnabledUnionWhenAnchorCameraMissing() {
        val a = cam(1L, 0L, durationMs = 5_000L, quality = 80f, label = "A")
        val b = cam(2L, 6_000L, durationMs = 4_000L, quality = 80f, label = "B")
        val r = MulticamCutPlanner.suggest(listOf(a, b), anchorClipId = 999L)
        assertEquals(0L, r.programStartMs)
        assertEquals(10_000L, r.programEndMs)
        assertTrue(r.warnings.any { it.contains("基准机位不在可用机位中") })
        assertEquals(listOf(1L to 0L, 2L to 6_000L), r.segments.map { it.clipId to it.startMs })
        assertEquals(1, r.gaps.size)
        assertEquals(5_000L, r.gaps[0].startMs)
        assertEquals(6_000L, r.gaps[0].endMs)
    }

    @Test
    fun planner_usesTrimWindowAsCoverageAndSourceRange() {
        // B 偏移 +2000ms，但当前裁剪窗口为 1000–5000ms → 覆盖全局 3000–7000ms
        val a = cam(1L, 0L, durationMs = 10_000L, quality = 80f, label = "A")
        val b = cam(2L, 2_000L, durationMs = 8_000L, quality = 95f, label = "B", trimStartMs = 1_000L, trimEndMs = 5_000L)
        val r = MulticamCutPlanner.suggest(listOf(a, b), anchorClipId = 1L)
        assertEquals(listOf(1L to 0L, 2L to 3_000L, 1L to 7_000L), r.segments.map { it.clipId to it.startMs })
        assertEquals(listOf(3_000L, 7_000L, 10_000L), r.segments.map { it.endMs })
        assertEquals(1_000L, r.segments[1].sourceStartMs)
        assertEquals(5_000L, r.segments[1].sourceEndMs)
    }

    @Test
    fun planner_qualityScoreAndCameraProjection_matchFormulaAndSkipExcludedClips() {
        assertEquals(0.45f * 80 + 0.20f * 60 + 0.35f * 90, MulticamCutPlanner.qualityScore(80, 60, 90), 0.001f)
        val state = sampleState()
        val clips = listOf(
            baseClip(1L, order = 0, tag = "主机位", sharp = 80, exp = 80, stab = 80),
            baseClip(2L, order = 1, tag = "同行伙伴机位", sharp = 90, exp = 70, stab = 80, include = false),
            baseClip(3L, order = 2, tag = "主机位", sharp = 70, exp = 60, stab = 90, trimStart = 500L, trimEnd = 6_000L)
        )
        val projected = MulticamCutPlanner.plannerCameras(state, clips)
        // 2 号片段未启用（includeInEdit=false）→ 不参与规划
        assertEquals(listOf(1L, 3L), projected.map { it.clipId })
        assertEquals("主机位·A", projected[0].label)
        assertEquals("主机位·B", projected[1].label)
        assertEquals(80f, projected[0].qualityScore, 0.01f) // 0.45*80 + 0.20*80 + 0.35*80 = 80
        assertEquals(75.0f, projected[1].qualityScore, 0.01f) // 0.45*70 + 0.20*60 + 0.35*90 = 75.0
        assertEquals(500L, projected[1].trimWindowStartMs)
        assertEquals(6_000L, projected[1].trimWindowEndMs)
        assertEquals(-1_250L + 500L, projected[1].coverageStartMs)
        assertEquals(-1_250L + 6_000L, projected[1].coverageEndMs)
    }

    // ==================================================================
    // 7. 同步切换：时间线改写纯逻辑
    // ==================================================================

    private fun baseClip(
        id: Long,
        order: Int = 0,
        tag: String = "主机位",
        durationMs: Long = 10_000L,
        sharp: Int = 85,
        exp: Int = 80,
        stab: Int = 85,
        include: Boolean = true,
        trimStart: Long = 0L,
        trimEnd: Long = 0L,
        speed: Float = 1.0f,
        locked: Boolean = false,
        filePath: String = "/tmp/clip_$id.mp4"
    ) = ClipEntity(
        id = id,
        projectId = 1L,
        filePath = filePath,
        durationMs = durationMs,
        shotType = "WIDE",
        sharpnessScore = sharp,
        exposureScore = exp,
        stabilityScore = stab,
        engineTag = "test",
        timelineOrder = order,
        includeInEdit = include,
        trimStartMs = trimStart,
        trimEndMs = trimEnd,
        speed = speed,
        contributorTag = tag,
        userLocked = locked
    )

    @Test
    fun buildTimelineRewrite_replacesParticipatingClipsWithSegmentsAndPreservesOthers() {
        val otherBefore = baseClip(10L, order = 0, durationMs = 3_000L)
        val camA = baseClip(1L, order = 1, tag = "主机位", durationMs = 10_000L, speed = 1.5f, locked = false)
        val otherAfter = baseClip(11L, order = 2, durationMs = 4_000L)
        val camB = baseClip(2L, order = 3, tag = "同行伙伴机位", durationMs = 8_000L)
        val clips = listOf(otherBefore, camA, otherAfter, camB)
        val segments = listOf(
            MulticamCutSegment(0L, 3_000L, 1L, 1, "主机位", 0L, 3_000L, "开场默认基准机位"),
            MulticamCutSegment(3_000L, 7_500L, 2L, 2, "同行伙伴机位", 1_000L, 5_500L, "综合分更高"),
            MulticamCutSegment(7_500L, 10_000L, 1L, 1, "主机位", 7_500L, 10_000L, "综合分更高")
        )
        val rewrite = MulticamCutPlanner.buildTimelineRewrite(
            allClips = clips,
            segments = segments,
            participatingClipIds = setOf(1L, 2L),
            anchorClipId = 1L
        )
        assertNotNull(rewrite)
        rewrite!!
        assertEquals(3, rewrite.inserts.size)
        assertEquals(2, rewrite.deactivatedCount)
        assertEquals(2, rewrite.preservedOtherCount)

        // 新分段：id=0、顺序 1..3、1.0x、无转场、复制来源文件与画质、裁剪到原片范围
        val ins0 = rewrite.inserts[0]
        val ins1 = rewrite.inserts[1]
        val ins2 = rewrite.inserts[2]
        assertEquals(1L, ins0.sourceClipId)
        assertEquals(2L, ins1.sourceClipId)
        assertEquals(0L, ins0.clip.id)
        assertEquals(listOf(1, 2, 3), rewrite.inserts.map { it.clip.timelineOrder })
        assertTrue(rewrite.inserts.all { it.clip.includeInEdit && it.clip.speed == 1.0f && it.clip.transitionType == "NONE" })
        assertEquals(0L, ins0.clip.trimStartMs)
        assertEquals(3_000L, ins0.clip.trimEndMs)
        assertEquals("/tmp/clip_2.mp4", ins1.clip.filePath)
        assertEquals(1_000L, ins1.clip.trimStartMs)
        assertEquals(5_500L, ins1.clip.trimEndMs)
        assertEquals(7_500L, ins2.clip.trimStartMs)
        assertEquals(10_000L, ins2.clip.trimEndMs)
        assertTrue(ins1.clip.selectionReason.contains("多机位同步切换 · 第2段"))
        assertTrue(ins1.clip.selectionReason.contains("同行伙伴机位"))
        assertFalse(ins1.clip.userLocked)

        // 既有片段重排：otherBefore 0；参与机位原行 4、5（停用、顺序在分段之后）；otherAfter 6
        val byId = rewrite.updatedExisting.associateBy { it.id }
        assertEquals(4, rewrite.updatedExisting.size)
        assertEquals(0, byId.getValue(10L).timelineOrder)
        assertTrue(byId.getValue(10L).includeInEdit)
        val deactivatedA = byId.getValue(1L)
        val deactivatedB = byId.getValue(2L)
        assertFalse(deactivatedA.includeInEdit)
        assertFalse(deactivatedB.includeInEdit)
        assertEquals(listOf(4, 5), listOf(deactivatedA.timelineOrder, deactivatedB.timelineOrder).sorted())
        assertTrue(deactivatedA.selectionReason.contains("可撤销"))
        assertTrue(deactivatedA.selectionReason.contains("已由分段机位替代"))
        assertEquals(6, byId.getValue(11L).timelineOrder)
        assertTrue(byId.getValue(11L).includeInEdit)
    }

    @Test
    fun buildTimelineRewrite_returnsNullForEmptyOrMissingSegments() {
        val clips = listOf(baseClip(1L, order = 0), baseClip(2L, order = 1))
        assertNull(MulticamCutPlanner.buildTimelineRewrite(clips, emptyList(), setOf(1L, 2L), 1L))
        val missing = listOf(MulticamCutSegment(0L, 1_000L, 404L, 1, "X", 0L, 1_000L, "来源缺失"))
        assertNull(MulticamCutPlanner.buildTimelineRewrite(clips, missing, setOf(1L, 2L), 1L))
        // 分段过短（< 200ms）被跳过
        val tiny = listOf(MulticamCutSegment(0L, 150L, 1L, 1, "主机位", 0L, 150L, "过短"))
        assertNull(MulticamCutPlanner.buildTimelineRewrite(clips, tiny, setOf(1L, 2L), 1L))
    }

    @Test
    fun endToEnd_syntheticMulticam_alignThenSuggestAndRewrite() {
        // 端到端：两段合成多机位素材 → 对齐 → 写入对齐状态 → 生成建议 → 改写时间线
        val anchor = sliceToPcm(master, 3_000, 9_000, gain = 1.0f, noiseSeed = 101L, noiseAmp = 0.004f)
        val peer = sliceToPcm(master, 5_350, 7_000, gain = 0.6f, noiseSeed = 102L, noiseAmp = 0.005f)
        val estAnchor = estimate(offset = 0L, conf = 1f, audio = true)
        val estPeer = MulticamAudioAligner.alignPcm(anchor, peer)
        assertTrue(estPeer.valid)
        assertNear(2_350L, estPeer.offsetMs, 5L, "端到端对齐")

        val state = MulticamCodec.mergeAutoAlignment(
            existing = MulticamProjectState(),
            anchorClipId = 1L,
            alignedAtMs = 1L,
            inputs = listOf(
                MulticamAutoInput(1L, "主机位", 9_000L, estAnchor),
                MulticamAutoInput(2L, "同行伙伴机位", 7_000L, estPeer)
            )
        )
        val saved = MulticamCodec.decode(MulticamCodec.encode(state))
        assertEquals(MulticamAlignmentStatus.ALIGNED, saved.camera(2L)!!.status)

        val clips = listOf(
            baseClip(1L, order = 0, tag = "主机位", durationMs = 9_000L, sharp = 80, exp = 80, stab = 80),
            baseClip(2L, order = 1, tag = "同行伙伴机位", durationMs = 7_000L, sharp = 95, exp = 80, stab = 90)
        )
        val plannerCams = MulticamCutPlanner.plannerCameras(saved, clips)
        assertEquals(2, plannerCams.size)
        val suggestion = MulticamCutPlanner.suggest(plannerCams, saved.anchorClipId, saved.pins, MulticamPlannerConfig())
        assertTrue(suggestion.isUsable)
        // 机位 2（综合分 91.5）超过 机位 1（80 + 5 基准 + 8 滞回 = 93）? 91.5 < 93 → 保持主机位
        // 因此把机位 2 设为「优先」以验证优先机位在建议中生效
        val prefState = MulticamCodec.setPreference(saved, 2L, MulticamCameraPreference.PREFERRED)
        val prefCams = MulticamCutPlanner.plannerCameras(prefState, clips)
        val prefSuggestion = MulticamCutPlanner.suggest(prefCams, prefState.anchorClipId, prefState.pins)
        // 节目时间轴 = 基准机位窗口 [0, 9000]（主机位 9s）；机位 2 覆盖 2350–9350，设为优先后：
        // 0–2350 主机位，2350–9000 机位 2（原片 0–6650ms；机位 2 超出基准窗口的 350ms 尾巴不强行切镜）
        assertEquals(listOf(1L to 0L, 2L to 2_350L), prefSuggestion.segments.map { it.clipId to it.startMs })
        assertEquals(listOf(2_350L, 9_000L), prefSuggestion.segments.map { it.endMs })
        assertEquals(0L, prefSuggestion.segments[1].sourceStartMs)
        assertEquals(6_650L, prefSuggestion.segments[1].sourceEndMs)

        val rewrite = MulticamCutPlanner.buildTimelineRewrite(clips, prefSuggestion.segments, setOf(1L, 2L), prefState.anchorClipId)
        assertNotNull(rewrite)
        assertEquals(2, rewrite!!.inserts.size)
        assertEquals(0L, rewrite.inserts[1].clip.trimStartMs)
        assertEquals(6_650L, rewrite.inserts[1].clip.trimEndMs)
        assertEquals("同行伙伴机位", rewrite.inserts[1].clip.contributorTag)
    }
}
