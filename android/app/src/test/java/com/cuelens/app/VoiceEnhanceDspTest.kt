package com.cuelens.app

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import com.cuelens.app.audio.VoiceEnhanceAudioProcessor
import com.cuelens.app.audio.VoiceEnhanceDsp
import com.cuelens.app.audio.VoiceEnhancePolicy
import com.cuelens.app.audio.VoiceEnhancePreviewCache
import com.cuelens.app.data.ClipEntity
import com.cuelens.app.model.ShotType
import com.cuelens.app.model.VlmConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Random
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * 端侧基础降噪(DSP) 的 JVM 单测：
 * 验证信噪比改善、不削波 / 不爆音、静音不产生噪声、不吃字、分块流式一致性，
 * 以及 Media3 AudioProcessor 适配层与适用范围策略。
 */
class VoiceEnhanceDspTest {

    // ---------- 合成信号与统计工具 ----------

    private fun rms(x: FloatArray, from: Int = 0, to: Int = x.size): Double {
        if (to <= from) return 0.0
        var sum = 0.0
        for (i in from until to) sum += x[i].toDouble() * x[i].toDouble()
        return sqrt(sum / (to - from).toDouble())
    }

    private fun rms(x: ShortArray, from: Int = 0, to: Int = x.size): Double {
        if (to <= from) return 0.0
        var sum = 0.0
        for (i in from until to) {
            val v = x[i] / 32768.0
            sum += v * v
        }
        return sqrt(sum / (to - from).toDouble())
    }

    private fun db(v: Double): Double = 20.0 * log10(max(v, 1e-12))

    private fun scaleToRms(x: FloatArray, targetRms: Double) {
        val cur = rms(x)
        if (cur <= 1e-12) return
        val k = (targetRms / cur).toFloat()
        for (i in x.indices) x[i] *= k
    }

    private fun whiteNoise(n: Int, targetRms: Double, seed: Long): FloatArray {
        val rnd = Random(seed)
        val out = FloatArray(n) { rnd.nextGaussian().toFloat() }
        scaleToRms(out, targetRms)
        return out
    }

    /** 语音近似信号：基频 160Hz 谐波叠加 + 3Hz 音节包络，模拟口播的起伏（非真实人声，仅用于单测）。 */
    private fun speechLike(n: Int, targetRms: Double, sr: Int): FloatArray {
        val out = FloatArray(n)
        for (i in 0 until n) {
            val t = i.toDouble() / sr
            val syllable = 0.55 + 0.45 * kotlin.math.sin(2.0 * Math.PI * 3.0 * t)
            val f0 = 160.0
            val v = 0.50 * kotlin.math.sin(2.0 * Math.PI * f0 * t) +
                0.30 * kotlin.math.sin(2.0 * Math.PI * 2.0 * f0 * t + 0.4) +
                0.15 * kotlin.math.sin(2.0 * Math.PI * 3.0 * f0 * t + 0.9) +
                0.05 * kotlin.math.sin(2.0 * Math.PI * 5.0 * f0 * t)
            out[i] = (v * syllable).toFloat()
        }
        scaleToRms(out, targetRms)
        return out
    }

    private data class BurstSignal(
        val mixed: FloatArray,
        val speech: FloatArray,
        val noise: FloatArray,
        val speechRanges: List<IntRange>,
        val noiseRanges: List<IntRange>
    )

    /** 噪声 → 语音 → 噪声 → 语音 → 噪声 交替的 4 秒测试信号。 */
    private fun buildBursts(sr: Int, noiseRms: Double = 0.02, speechRms: Double = 0.14): BurstSignal {
        val n = sr * 4
        val noise = whiteNoise(n, noiseRms, seed = 42L + sr)
        val speech = speechLike(n, speechRms, sr)
        val mixed = FloatArray(n)
        val speechRanges = mutableListOf<IntRange>()
        val noiseRanges = mutableListOf<IntRange>()
        val plan = listOf(
            Triple(0.0, 0.6, false),
            Triple(0.6, 1.6, true),
            Triple(1.6, 2.2, false),
            Triple(2.2, 3.2, true),
            Triple(3.2, 4.0, false)
        )
        plan.forEach { (a, b, isSpeech) ->
            val from = (a * sr).toInt()
            val to = (b * sr).toInt().coerceAtMost(n)
            for (i in from until to) {
                mixed[i] = noise[i] + if (isSpeech) speech[i] else 0f
            }
            if (isSpeech) speechRanges += from until to else noiseRanges += from until to
        }
        return BurstSignal(mixed, speech, noise, speechRanges, noiseRanges)
    }

    private fun combinedRms(x: FloatArray, ranges: List<IntRange>, skipSamples: Int): Double {
        var sum = 0.0
        var count = 0
        for (r in ranges) {
            val from = (r.first + skipSamples).coerceAtMost(r.last + 1)
            for (i in from..r.last) {
                sum += x[i].toDouble() * x[i].toDouble()
                count++
            }
        }
        return if (count == 0) 0.0 else sqrt(sum / count.toDouble())
    }

    private fun combinedRms(x: ShortArray, ranges: List<IntRange>, skipSamples: Int): Double {
        var sum = 0.0
        var count = 0
        for (r in ranges) {
            val from = (r.first + skipSamples).coerceAtMost(r.last + 1)
            for (i in from..r.last) {
                val v = x[i] / 32768.0
                sum += v * v
                count++
            }
        }
        return if (count == 0) 0.0 else sqrt(sum / count.toDouble())
    }

    // ---------- 1. 名称与默认值（诚实标注为 DSP，默认关闭） ----------

    @Test
    fun `display name is explicitly dsp and feature is off by default`() {
        assertEquals("端侧基础降噪(DSP)", VoiceEnhanceDsp.DISPLAY_NAME)
        assertEquals(VoiceEnhanceDsp.DISPLAY_NAME, VoiceEnhancePolicy.DISPLAY_NAME)
        assertTrue(VoiceEnhanceDsp.ALGORITHM_NOTE.contains("不含 AI"))
        assertTrue(VoiceEnhanceDsp.ALGORITHM_NOTE.contains("离线"))
        assertFalse(VlmConfig().voiceEnhanceDspEnabled)
        assertTrue(VlmConfig(voiceEnhanceDspEnabled = true).voiceEnhanceDspEnabled)
    }

    // ---------- 2. 静音不产生噪声 ----------

    @Test
    fun `silence stays exactly silent in float and pcm16`() {
        val sr = 22_050
        val silenceFloat = FloatArray(sr)
        val outFloat = VoiceEnhanceDsp.process(silenceFloat, sr)
        assertEquals(silenceFloat.size, outFloat.size)
        assertTrue(outFloat.all { it == 0f })

        val silencePcm = ShortArray(sr)
        val outPcm = VoiceEnhanceDsp.processPcm16(silencePcm, sr)
        assertEquals(silencePcm.size, outPcm.size)
        assertTrue(outPcm.all { it.toInt() == 0 })

        // 流式分块处理静音同样保持严格 0
        val stream = VoiceEnhanceDsp.StreamProcessor(sr)
        val chunkOut = stream.process(FloatArray(777))
        assertTrue(chunkOut.all { it == 0f })
        assertTrue(stream.processSample(0f) == 0f)
    }

    // ---------- 3. 含噪人声：信噪比改善、不吃字、不削波 ----------

    @Test
    fun `noisy speech bursts improve snr without clipping or eating speech across sample rates`() {
        for (sr in listOf(16_000, 22_050, 44_100, 48_000)) {
            val sig = buildBursts(sr)
            val out = VoiceEnhanceDsp.process(sig.mixed, sr)
            assertEquals(sig.mixed.size, out.size)

            // 噪声段（跳过开头 180ms 的平滑释放）RMS 明显下降
            val noiseIn = combinedRms(sig.mixed, sig.noiseRanges, skipSamples = (0.18 * sr).toInt())
            val noiseOut = combinedRms(out, sig.noiseRanges, skipSamples = (0.18 * sr).toInt())
            val noiseReductionDb = db(noiseIn) - db(noiseOut)
            assertTrue("sr=$sr 噪声段衰减应 >= 6dB，实际 $noiseReductionDb", noiseReductionDb >= 6.0)

            // 语音段 RMS 基本保持不变（不吃字）
            val speechIn = combinedRms(sig.mixed, sig.speechRanges, skipSamples = (0.03 * sr).toInt())
            val speechOut = combinedRms(out, sig.speechRanges, skipSamples = (0.03 * sr).toInt())
            val speechChangeDb = db(speechOut) - db(speechIn)
            assertTrue("sr=$sr 语音段变化应保持在 ±1dB 内，实际 $speechChangeDb", abs(speechChangeDb) <= 1.0)

            // 整体信噪比（语音段 RMS / 噪声段 RMS）明显改善
            val snrIn = db(speechIn) - db(noiseIn)
            val snrOut = db(speechOut) - db(noiseOut)
            val improvement = snrOut - snrIn
            assertTrue("sr=$sr 信噪比改善应 >= 6dB，实际 $improvement", improvement >= 6.0)

            // 不削波、不爆音：输出峰值不超过软限幅上限，且没有 NaN / Inf
            val peak = out.maxOf { abs(it) }
            assertTrue("sr=$sr 峰值 $peak 超过软限幅上限", peak <= 0.9701f)
            assertTrue(out.all { it.isFinite() })

            // PCM16 路径：输出样本数一致，无满幅溢出（±32767 / -32768）
            val pcmIn = ShortArray(sig.mixed.size) { VoiceEnhanceDsp.floatToPcm16(sig.mixed[it]) }
            val pcmOut = VoiceEnhanceDsp.processPcm16(pcmIn, sr)
            assertEquals(pcmIn.size, pcmOut.size)
            assertTrue(pcmOut.all { abs(it.toInt()) < 32_000 })
            val pcmNoiseReduction = db(combinedRms(pcmIn, sig.noiseRanges, (0.18 * sr).toInt())) -
                db(combinedRms(pcmOut, sig.noiseRanges, (0.18 * sr).toInt()))
            assertTrue("sr=$sr PCM16 噪声段衰减应 >= 5dB，实际 $pcmNoiseReduction", pcmNoiseReduction >= 5.0)
        }
    }

    // ---------- 4. 纯稳态噪音：预热后明显衰减 ----------

    @Test
    fun `steady noise only is attenuated after adaptation`() {
        val sr = 22_050
        val n = sr * 3
        val noise = whiteNoise(n, 0.02, seed = 7L)
        val out = VoiceEnhanceDsp.process(noise, sr)
        val reductionEarly = db(rms(noise, 0, sr * 3 / 10)) - db(rms(out, 0, sr * 3 / 10))
        val reductionLate = db(rms(noise, sr * 2, sr * 3)) - db(rms(out, sr * 2, sr * 3))
        assertTrue("稳态噪音后段衰减应 >= 8dB，实际 $reductionLate", reductionLate >= 8.0)
        assertTrue("稳态噪音开头即应开始衰减（>= 0dB），实际 $reductionEarly", reductionEarly >= 0.0)
        assertTrue(out.maxOf { abs(it) } <= 0.9701f)
    }

    // ---------- 5. 开头即连续人声：不吃字（回归保护） ----------

    @Test
    fun `speech starting at time zero is not eaten`() {
        val sr = 22_050
        val n = sr * 3
        val noise = whiteNoise(n, 0.02, seed = 99L)
        val speech = speechLike(n, 0.14, sr)
        val mixed = FloatArray(n) { noise[it] + speech[it] }
        val out = VoiceEnhanceDsp.process(mixed, sr)
        val step = sr / 2
        var pos = 0
        while (pos + step <= n) {
            val changeDb = db(rms(out, pos, pos + step)) - db(rms(mixed, pos, pos + step))
            assertTrue("第 ${pos / step} 个 0.5s 片段人声变化应 >= -1.0dB，实际 $changeDb", changeDb >= -1.0)
            pos += step
        }
    }

    // ---------- 6. 干净人声：基本保持原样，静音间隙严格为 0 ----------

    @Test
    fun `clean speech is preserved and leading digital silence stays exactly zero`() {
        val sr = 22_050
        val n = sr * 3
        val speech = speechLike(n, 0.14, sr)
        val mixed = FloatArray(n)
        for (i in (0.3 * sr).toInt() until (1.2 * sr).toInt()) mixed[i] = speech[i]
        for (i in (1.5 * sr).toInt() until (2.7 * sr).toInt()) mixed[i] = speech[i]
        val out = VoiceEnhanceDsp.process(mixed, sr)
        val changeDb = db(rms(out, (0.35 * sr).toInt(), (1.15 * sr).toInt())) -
            db(rms(mixed, (0.35 * sr).toInt(), (1.15 * sr).toInt()))
        assertTrue("干净人声变化应保持在 ±1dB 内，实际 $changeDb", abs(changeDb) <= 1.0)
        // 开头数字静音（滤波器初始状态为 0）：严格为 0，不产生任何噪声
        assertTrue(out.copyOfRange(0, (0.3 * sr).toInt()).all { it == 0f })
        // 人声结束后仅剩高通滤波器的自然衰减尾音，50ms 后已可忽略（< -80dBFS），不会持续产生噪声
        val tailPeak = out.copyOfRange((2.75 * sr).toInt(), n).maxOf { abs(it) }
        assertTrue("静音尾段峰值应可忽略，实际 $tailPeak", tailPeak < 1e-4f)
    }

    // ---------- 7. 近满幅大信号：软限幅防削波、PCM16 不溢出 ----------

    @Test
    fun `near full scale input is soft limited without clipping or pcm16 overflow`() {
        val sr = 22_050
        val n = sr * 2
        val noise = whiteNoise(n, 0.05, seed = 5L)
        val speech = speechLike(n, 0.7, sr)
        val hot = FloatArray(n) { (speech[it] + noise[it]).coerceIn(-1f, 1f) }
        // 故意构造满幅阶跃激励，让高通产生瞬态过冲
        for (i in sr until sr + 64) hot[i] = if (i % 2 == 0) 1f else -1f
        val out = VoiceEnhanceDsp.process(hot, sr)
        assertTrue(out.all { it.isFinite() })
        val peak = out.maxOf { abs(it) }
        assertTrue("满幅输入输出峰值应 <= 0.97，实际 $peak", peak <= 0.9701f)

        val pcmIn = ShortArray(n) { VoiceEnhanceDsp.floatToPcm16(hot[it]) }
        val pcmOut = VoiceEnhanceDsp.processPcm16(pcmIn, sr)
        assertTrue(pcmOut.all { it.toInt() != Short.MAX_VALUE.toInt() && it.toInt() != Short.MIN_VALUE.toInt() })
        val pcmPeak = pcmOut.maxOf { abs(it.toInt()) }
        assertTrue("PCM16 峰值应受软限幅约束（<= 31785），实际 $pcmPeak", pcmPeak <= 31_785)
    }

    // ---------- 8. 分块流式处理与整段处理逐样本一致（长音频分块） ----------

    @Test
    fun `chunked streaming processing matches single pass sample for sample`() {
        val sr = 22_050
        val sig = buildBursts(sr)
        val whole = VoiceEnhanceDsp.process(sig.mixed, sr)

        val stream = VoiceEnhanceDsp.StreamProcessor(sr)
        val chunkSizes = intArrayOf(1, 7, 64, 109, 110, 111, 333, 1024, 4096, 17, 2, 5000)
        val collected = ArrayList<Float>(sig.mixed.size)
        var cursor = 0
        var ci = 0
        while (cursor < sig.mixed.size) {
            val len = chunkSizes[ci % chunkSizes.size].coerceAtMost(sig.mixed.size - cursor)
            val outChunk = FloatArray(len)
            stream.process(sig.mixed, cursor, len, outChunk)
            for (v in outChunk) collected.add(v)
            cursor += len
            ci++
        }
        assertEquals(whole.size, collected.size)
        for (i in whole.indices) {
            assertEquals("样本 $i 不一致", whole[i], collected.get(i), 0f)
        }

        // 原地处理与整段处理一致
        val inPlace = sig.mixed.copyOf()
        VoiceEnhanceDsp.processInPlace(inPlace, sr)
        for (i in whole.indices) {
            assertEquals(whole[i], inPlace[i], 0f)
        }
    }

    // ---------- 9. 边界：空输入、参数极端值、静音后重置 ----------

    @Test
    fun `empty input and extreme parameters are handled safely`() {
        assertEquals(0, VoiceEnhanceDsp.process(FloatArray(0), 22_050).size)
        assertEquals(0, VoiceEnhanceDsp.processPcm16(ShortArray(0), 22_050).size)
        val empty = FloatArray(0)
        VoiceEnhanceDsp.processInPlace(empty, 22_050)
        assertEquals(0, empty.size)

        val sr = 8_000
        val n = sr
        val noise = whiteNoise(n, 0.02, seed = 11L)
        val speech = speechLike(n, 0.14, sr)
        val mixed = FloatArray(n) { noise[it] + speech[it] }

        val variants = listOf(
            VoiceEnhanceDsp.Params(highPassHz = 0f),
            VoiceEnhanceDsp.Params(frameMs = 1, holdMs = 0f, attackMs = 0.1f, releaseMs = 0.1f),
            VoiceEnhanceDsp.Params(frameMs = 40, maxAttenuationDb = 0f),
            VoiceEnhanceDsp.Params()
        )
        for (p in variants) {
            val out = VoiceEnhanceDsp.process(mixed, sr, p)
            assertEquals(n, out.size)
            assertTrue(out.all { it.isFinite() })
            assertTrue(out.maxOf { abs(it) } <= 0.9701f)
        }

        // reset 后处理同一段输入应得到完全相同的结果
        val stream = VoiceEnhanceDsp.StreamProcessor(22_050)
        val first = stream.process(mixed, 0, mixed.size)
        stream.reset()
        val second = stream.process(mixed, 0, mixed.size)
        for (i in first.indices) assertEquals(first[i], second[i], 0f)
    }

    // ---------- 10. Media3 AudioProcessor 适配层 ----------

    private fun interleavedPcm16(vararg channels: FloatArray): ByteBuffer {
        val frames = channels[0].size
        val bb = ByteBuffer.allocateDirect(frames * channels.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until frames) {
            for (c in channels.indices) {
                bb.putShort(VoiceEnhanceDsp.floatToPcm16(channels[c][i]))
            }
        }
        bb.flip()
        return bb
    }

    private fun drain(processor: VoiceEnhanceAudioProcessor): ByteArray {
        val out = processor.output
        if (!out.hasRemaining()) return ByteArray(0)
        val bytes = ByteArray(out.remaining())
        out.get(bytes)
        return bytes
    }

    @Test
    fun `media3 audio processor is zero latency passthrough when disabled and reduces noise when enabled`() {
        val sr = 22_050
        val sig = buildBursts(sr)
        val inputPcm = ShortArray(sig.mixed.size) { VoiceEnhanceDsp.floatToPcm16(sig.mixed[it]) }
        val format = AudioProcessor.AudioFormat(sr, 1, C.ENCODING_PCM_16BIT)

        // 关闭（默认开关关闭时的透传）：逐字节完全一致，且输出字节数 == 输入字节数
        val passThrough = VoiceEnhanceAudioProcessor(enabled = false)
        assertEquals(format, passThrough.configure(format))
        passThrough.flush()
        val passthroughOut = ShortArray(inputPcm.size)
        var inPos = 0
        var outPos = 0
        while (inPos < inputPcm.size) {
            val len = minOf(4096, inputPcm.size - inPos)
            val bb = ByteBuffer.allocateDirect(len * 2).order(ByteOrder.LITTLE_ENDIAN)
            for (i in 0 until len) bb.putShort(inputPcm[inPos + i])
            bb.flip()
            passThrough.queueInput(bb)
            val bytes = drain(passThrough)
            assertEquals("透传时输出字节数必须等于输入字节数", len * 2, bytes.size)
            val ob = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            for (i in 0 until len) passthroughOut[outPos + i] = ob.short
            inPos += len
            outPos += len
        }
        for (i in inputPcm.indices) {
            assertEquals("关闭时第 $i 个样本不应被改动", inputPcm[i], passthroughOut[i])
        }

        // 开启：分块喂入，输出样本数一致；噪声段衰减、语音段保持、无溢出
        val active = VoiceEnhanceAudioProcessor(enabled = true)
        active.configure(format)
        active.flush()
        val activeOut = ShortArray(inputPcm.size)
        inPos = 0
        outPos = 0
        while (inPos < inputPcm.size) {
            val len = minOf(4096, inputPcm.size - inPos)
            val bb = ByteBuffer.allocateDirect(len * 2).order(ByteOrder.LITTLE_ENDIAN)
            for (i in 0 until len) bb.putShort(inputPcm[inPos + i])
            bb.flip()
            active.queueInput(bb)
            val bytes = drain(active)
            assertEquals("处理时输出字节数必须等于输入字节数（零延迟）", len * 2, bytes.size)
            val ob = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            for (i in 0 until len) activeOut[outPos + i] = ob.short
            inPos += len
            outPos += len
        }
        val skip = (0.18 * sr).toInt()
        val noiseIn = combinedRms(inputPcm, sig.noiseRanges, skip)
        val noiseOut = combinedRms(activeOut, sig.noiseRanges, skip)
        assertTrue("AudioProcessor 噪声段衰减应 >= 5dB，实际 ${db(noiseIn) - db(noiseOut)}", db(noiseIn) - db(noiseOut) >= 5.0)
        val speechChange = db(combinedRms(activeOut, sig.speechRanges, (0.03 * sr).toInt())) -
            db(combinedRms(inputPcm, sig.speechRanges, (0.03 * sr).toInt()))
        assertTrue("AudioProcessor 语音段变化应保持在 ±1.5dB 内，实际 $speechChange", abs(speechChange) <= 1.5)
        assertTrue(activeOut.all { abs(it.toInt()) < 32_000 })

        // 运行中开关切换：关闭后立即逐字节透传
        active.enabled = false
        val probe = ByteBuffer.allocateDirect(800).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until 400) probe.putShort((i * 37 % 20000 - 10000).toShort())
        probe.flip()
        val probeCopy = ByteArray(800)
        probe.duplicate().get(probeCopy)
        active.queueInput(probe)
        val offBytes = drain(active)
        assertTrue("切换关闭后应逐字节透传", offBytes.contentEquals(probeCopy))
    }

    @Test
    fun `media3 audio processor handles stereo channels independently and float encoding`() {
        val sr = 44_100
        val n = sr * 2
        val noiseL = whiteNoise(n, 0.02, seed = 21L)
        val speechR = speechLike(n, 0.14, sr)
        val noiseR = whiteNoise(n, 0.02, seed = 22L)
        val right = FloatArray(n) { speechR[it] + noiseR[it] }
        val inputBuf = interleavedPcm16(noiseL, right)
        val totalFrames = n

        // 16-bit 立体声：左右声道独立降噪，声道数不变
        val p = VoiceEnhanceAudioProcessor(enabled = true)
        val fmt16 = AudioProcessor.AudioFormat(sr, 2, C.ENCODING_PCM_16BIT)
        p.configure(fmt16)
        p.flush()
        val leftOut = FloatArray(totalFrames)
        val rightOut = FloatArray(totalFrames)
        var frame = 0
        while (frame < totalFrames) {
            val frames = minOf(3000, totalFrames - frame)
            val sub = ByteBuffer.allocateDirect(frames * 4).order(ByteOrder.LITTLE_ENDIAN)
            for (i in 0 until frames) {
                sub.putShort(inputBuf.short)
                sub.putShort(inputBuf.short)
            }
            sub.flip()
            p.queueInput(sub)
            val bytes = drain(p)
            assertEquals("立体声输出字节数必须一致", frames * 4, bytes.size)
            val ob = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            for (i in 0 until frames) {
                leftOut[frame + i] = VoiceEnhanceDsp.pcm16ToFloat(ob.short)
                rightOut[frame + i] = VoiceEnhanceDsp.pcm16ToFloat(ob.short)
            }
            frame += frames
        }
        val lateFrom = (sr * 1.2).toInt()
        val leftReduction = db(rms(noiseL, lateFrom, n)) - db(rms(leftOut, lateFrom, n))
        assertTrue("左声道噪音应被衰减（>= 6dB），实际 $leftReduction", leftReduction >= 6.0)
        val rightChange = db(rms(rightOut, sr / 4, sr * 3 / 4)) - db(rms(right, sr / 4, sr * 3 / 4))
        assertTrue("右声道语音应保持（±1.5dB），实际 $rightChange", abs(rightChange) <= 1.5)

        // 32-bit float 编码：输出格式不变、样本数一致、无 NaN
        val pf = VoiceEnhanceAudioProcessor(enabled = true)
        val fmtFloat = AudioProcessor.AudioFormat(sr, 1, C.ENCODING_PCM_FLOAT)
        assertEquals(fmtFloat, pf.configure(fmtFloat))
        pf.flush()
        val fbIn = ByteBuffer.allocateDirect(n * 4).order(ByteOrder.LITTLE_ENDIAN)
        for (v in noiseL) fbIn.putFloat(v)
        fbIn.flip()
        pf.queueInput(fbIn)
        val fbBytes = drain(pf)
        assertEquals(n * 4, fbBytes.size)
        val fbOut = ByteBuffer.wrap(fbBytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
        var peak = 0f
        while (fbOut.hasRemaining()) {
            val v = fbOut.get()
            assertTrue(v.isFinite())
            peak = maxOf(peak, abs(v))
        }
        assertTrue(peak <= 0.9701f)
    }

    // ---------- 11. 适用范围策略：仅含人声/口述片段 ----------

    private fun clip(
        id: Long,
        shotType: ShotType,
        voiceNote: String = "",
        subtitleDraft: String = "",
        voiceoverPath: String = "",
        volumeGain: Float = 1f
    ) = ClipEntity(
        id = id,
        projectId = 1L,
        slotId = null,
        filePath = "/tmp/dsp_$id.mp4",
        durationMs = 4_000L,
        shotType = shotType.name,
        sharpnessScore = 80,
        exposureScore = 80,
        stabilityScore = 80,
        engineTag = "test",
        voiceNote = voiceNote,
        subtitleDraft = subtitleDraft,
        voiceoverPath = voiceoverPath,
        volumeGain = volumeGain
    )

    @Test
    fun `policy enables enhancement only for speech clips when switch is on`() {
        val talking = clip(1, ShotType.TALKING)
        val withNote = clip(2, ShotType.MEDIUM, voiceNote = "这家店 18 元")
        val withSubtitle = clip(3, ShotType.CLOSE_UP, subtitleDraft = "现烤出炉")
        val withVoiceover = clip(4, ShotType.WIDE, voiceoverPath = "/tmp/vo.wav")
        val scenery = clip(5, ShotType.WIDE)
        val mutedSpeech = clip(6, ShotType.TALKING, voiceNote = "口述", volumeGain = 0f)

        assertTrue(VoiceEnhancePolicy.clipHasSpeech(talking))
        assertTrue(VoiceEnhancePolicy.clipHasSpeech(withNote))
        assertTrue(VoiceEnhancePolicy.clipHasSpeech(withSubtitle))
        assertTrue(VoiceEnhancePolicy.clipHasSpeech(withVoiceover))
        assertFalse(VoiceEnhancePolicy.clipHasSpeech(scenery))

        assertTrue(VoiceEnhancePolicy.shouldEnhanceOriginalAudio(talking, switchOn = true))
        assertTrue(VoiceEnhancePolicy.shouldEnhanceOriginalAudio(withNote, switchOn = true))
        assertFalse("总开关关闭时不启用", VoiceEnhancePolicy.shouldEnhanceOriginalAudio(talking, switchOn = false))
        assertFalse("不含人声的空镜不启用", VoiceEnhancePolicy.shouldEnhanceOriginalAudio(scenery, switchOn = true))
        assertFalse("已静音片段不启用", VoiceEnhancePolicy.shouldEnhanceOriginalAudio(mutedSpeech, switchOn = true))
        assertFalse(VoiceEnhancePolicy.hasSpeech(" ", " ", ShotType.WIDE.name, ""))
    }

    // ---------- 12. 预览缓存 WAV 解析（16-bit PCM、任意声道下混、保留采样率） ----------

    private fun buildWav(samples: ShortArray, channels: Int, sampleRate: Int, bits: Int = 16): ByteArray {
        val dataSize = samples.size * 2
        val bb = ByteBuffer.allocate(44 + dataSize).order(ByteOrder.LITTLE_ENDIAN)
        bb.put("RIFF".toByteArray(Charsets.US_ASCII))
        bb.putInt(36 + dataSize)
        bb.put("WAVE".toByteArray(Charsets.US_ASCII))
        bb.put("fmt ".toByteArray(Charsets.US_ASCII))
        bb.putInt(16)
        bb.putShort(1)
        bb.putShort(channels.toShort())
        bb.putInt(sampleRate)
        bb.putInt(sampleRate * channels * 2)
        bb.putShort((channels * 2).toShort())
        bb.putShort(bits.toShort())
        bb.put("data".toByteArray(Charsets.US_ASCII))
        bb.putInt(dataSize)
        for (s in samples) bb.putShort(s)
        return bb.array()
    }

    @Test
    fun `preview cache wav decoder downmixes stereo and rejects non pcm16`() {
        val stereo = shortArrayOf(1000, 3000, -2000, 2000, 16384, -16384, 0, 0)
        val decoded = VoiceEnhancePreviewCache.decodePcm16Mono(buildWav(stereo, channels = 2, sampleRate = 44_100))
        assertNotNull(decoded)
        decoded!!
        assertEquals(44_100, decoded.sampleRate)
        assertEquals(4, decoded.samples.size)
        assertEquals(2000f / 32768f, decoded.samples[0], 1e-6f)
        assertEquals(0f, decoded.samples[1], 1e-6f)
        assertEquals(0f, decoded.samples[2], 1e-6f)
        assertEquals(0f, decoded.samples[3], 1e-6f)

        val mono = VoiceEnhancePreviewCache.decodePcm16Mono(buildWav(shortArrayOf(100, -100, 200), channels = 1, sampleRate = 22_050))
        assertNotNull(mono)
        assertEquals(22_050, mono!!.sampleRate)
        assertEquals(3, mono.samples.size)

        // 非 16-bit、损坏内容、过短内容返回 null（调用方回退原文件）
        assertNull(VoiceEnhancePreviewCache.decodePcm16Mono(buildWav(shortArrayOf(1, 2), channels = 1, sampleRate = 22_050, bits = 24)))
        assertNull(VoiceEnhancePreviewCache.decodePcm16Mono(ByteArray(10)))
        assertNull(VoiceEnhancePreviewCache.decodePcm16Mono(ByteArray(64) { 0x7F }))
    }
}
