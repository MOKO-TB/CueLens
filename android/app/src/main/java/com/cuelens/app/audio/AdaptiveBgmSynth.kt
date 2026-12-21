package com.cuelens.app.audio

import com.cuelens.app.storydoc.AdaptiveBgmMood
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * 四幕式自适应程序配乐合成器（纯 Kotlin 16kHz 单声道 16-bit PCM WAV，免版权、零联网）。
 *
 * 四幕动态包络：
 * - Act 1 引入 (0%..18%): gain 0.35
 * - Act 2 铺垫 (18%..52%): gain 0.58
 * - Act 3 高潮 (52%..82%): gain 0.88 + 进入高潮前 0.8s 上升扫频过渡
 * - Act 4 收束 (82%..100%): gain 0.25 柔和淡出
 */
object AdaptiveBgmSynth {
    const val SAMPLE_RATE = 16_000
    const val MIN_DURATION_MS = 6_000L
    const val MAX_DURATION_MS = 180_000L
    private const val SWEEP_DURATION_SEC = 0.8

    data class ActGainProfile(
        val actIndex: Int,
        val label: String,
        val targetGain: Double
    )

    fun actGainAt(progress: Double): ActGainProfile {
        val p = progress.coerceIn(0.0, 1.0)
        return when {
            p < 0.18 -> ActGainProfile(1, "引入", 0.35)
            p < 0.52 -> ActGainProfile(2, "铺垫", 0.58)
            p < 0.82 -> ActGainProfile(3, "高潮", 0.88)
            else -> ActGainProfile(4, "收束", 0.25)
        }
    }

    /**
     * 合成 16-bit PCM 样本数组。
     */
    fun synthesizePcmSamples(durationMs: Long, mood: AdaptiveBgmMood): ShortArray {
        val clampedMs = durationMs.coerceIn(MIN_DURATION_MS, MAX_DURATION_MS)
        val totalSamples = ((clampedMs / 1000.0) * SAMPLE_RATE).roundToInt().coerceAtLeast(SAMPLE_RATE)
        val out = ShortArray(totalSamples)

        val beatSec = 60.0 / mood.bpm.toDouble()
        val barSec = beatSec * 4.0
        val climaxStartSec = (clampedMs / 1000.0) * 0.52
        // 简单和弦根音进行 (I - vi - IV - V 半音偏移)
        val chordRoots = intArrayOf(0, -3, -7, -5)
        val totalSec = totalSamples.toDouble() / SAMPLE_RATE

        for (i in 0 until totalSamples) {
            val t = i.toDouble() / SAMPLE_RATE
            val progress = t / totalSec
            val barIdx = (t / barSec).toInt()
            val semitoneShift = chordRoots[barIdx % chordRoots.size]
            val rootFreq = mood.baseFreqHz * Math.pow(2.0, semitoneShift / 12.0)

            val fifthFreq = rootFreq * 1.498307 // 十二平均律纯五度
            val thirdFreq = if (mood == AdaptiveBgmMood.DIARY) {
                rootFreq * 1.189207 // 小三度，更温和
            } else {
                rootFreq * 1.259921 // 大三度
            }

            // 平滑四幕包络
            var env = actGainAt(progress).targetGain
            if (t < 0.6) {
                env *= (t / 0.6)
            } else if (t > totalSec - 1.2) {
                env *= ((totalSec - t) / 1.2).coerceIn(0.0, 1.0)
            }

            // 温暖 pad 和弦
            val pad = 0.42 * sin(2.0 * PI * rootFreq * t) +
                0.22 * sin(2.0 * PI * thirdFreq * t) +
                0.18 * sin(2.0 * PI * fifthFreq * t)

            // 轻柔节拍脉冲（不抢口播）
            val beatPhase = t % beatSec
            val pulseEnv = exp(-beatPhase * 9.5)
            val pulseFreq = if (progress in 0.52..0.82) rootFreq * 2.0 else rootFreq
            val pulse = 0.22 * pulseEnv * sin(2.0 * PI * pulseFreq * t)

            // 高潮切入前 0.8s 轻量上行过渡扫频
            val distToClimax = climaxStartSec - t
            val sweep = if (distToClimax in 0.0..SWEEP_DURATION_SEC) {
                val u = 1.0 - (distToClimax / SWEEP_DURATION_SEC)
                val sweepFreq = rootFreq * (1.0 + u * 2.0)
                0.14 * u * sin(2.0 * PI * sweepFreq * t)
            } else {
                0.0
            }

            val sample = ((pad + pulse + sweep) * env * 0.52).coerceIn(-0.95, 0.95)
            out[i] = (sample * Short.MAX_VALUE).roundToInt().toShort()
        }
        return out
    }

    /**
     * 写入标准 16kHz 单声道 16-bit PCM WAV 文件。
     */
    fun writeWavFile(outputFile: File, durationMs: Long, mood: AdaptiveBgmMood): File {
        outputFile.parentFile?.mkdirs()
        val samples = synthesizePcmSamples(durationMs, mood)
        val dataBytes = samples.size * 2
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray(Charsets.US_ASCII))
            putInt(36 + dataBytes)
            put("WAVE".toByteArray(Charsets.US_ASCII))
            put("fmt ".toByteArray(Charsets.US_ASCII))
            putInt(16)                 // PCM chunk size
            putShort(1.toShort())      // PCM format
            putShort(1.toShort())      // Mono
            putInt(SAMPLE_RATE)
            putInt(SAMPLE_RATE * 2)    // Byte rate
            putShort(2.toShort())      // Block align
            putShort(16.toShort())     // Bits per sample
            put("data".toByteArray(Charsets.US_ASCII))
            putInt(dataBytes)
        }.array()

        val pcmBuf = ByteBuffer.allocate(dataBytes).order(ByteOrder.LITTLE_ENDIAN)
        for (s in samples) pcmBuf.putShort(s)

        FileOutputStream(outputFile).use { fos ->
            fos.write(header)
            fos.write(pcmBuf.array())
            fos.flush()
        }
        return outputFile
    }

    /**
     * 生成节拍时间戳 JSON 数组（与 customBgmBeatsJson 格式一致）。
     */
    fun buildBeatTimestampsJson(durationMs: Long, mood: AdaptiveBgmMood): String {
        val clampedMs = durationMs.coerceIn(MIN_DURATION_MS, MAX_DURATION_MS)
        val beatMs = (60_000.0 / mood.bpm).roundToInt().coerceAtLeast(250)
        val beats = mutableListOf<Long>()
        var t = 0L
        while (t < clampedMs) {
            beats += t
            t += beatMs
        }
        return beats.joinToString(prefix = "[", postfix = "]")
    }
}
