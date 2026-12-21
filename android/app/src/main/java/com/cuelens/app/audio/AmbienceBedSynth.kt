package com.cuelens.app.audio

import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

/**
 * 程序化环境声床类型（纯 Kotlin 滤波粉红/棕噪合成，免版权、零联网、零体积膨胀）。
 */
enum class AmbienceBedType(
    val label: String,
    val defaultGain: Float
) {
    OFF("关闭底噪", 0f),
    WARM_CAFE("暖室内氛围", 0.10f),
    SOFT_WIND("微风轻拂", 0.11f),
    CITY_AMBIENCE("城市远声", 0.09f),
    LIGHT_RAIN("细雨绵绵", 0.12f)
}

/**
 * 纯 Kotlin 16kHz 单声道 16-bit PCM WAV 环境声床合成器。
 */
object AmbienceBedSynth {
    const val SAMPLE_RATE = 16_000
    const val MIN_DURATION_MS = 6_000L
    const val MAX_DURATION_MS = 180_000L

    fun recommendForTemplate(templateName: String): AmbienceBedType = when (templateName.uppercase()) {
        "FOOD_EXPLORE", "CAFE" -> AmbienceBedType.WARM_CAFE
        "CITY_TRAVEL", "STREET" -> AmbienceBedType.CITY_AMBIENCE
        "CAMPUS_EVENT", "OUTDOOR" -> AmbienceBedType.SOFT_WIND
        else -> AmbienceBedType.SOFT_WIND
    }

    fun synthesizePcm(
        durationMs: Long,
        type: AmbienceBedType,
        seed: Int = 2026
    ): ShortArray {
        if (type == AmbienceBedType.OFF) return ShortArray(0)
        val clampedMs = durationMs.coerceIn(MIN_DURATION_MS, MAX_DURATION_MS)
        val total = ((clampedMs / 1000.0) * SAMPLE_RATE).toInt().coerceAtLeast(SAMPLE_RATE)
        val out = ShortArray(total)
        val rng = Random(seed)

        // 简易一阶/二阶低通 & Paul Kellet 近似粉红噪状态
        var b0 = 0.0
        var b1 = 0.0
        var b2 = 0.0
        var brown = 0.0

        val fadeSamples = (SAMPLE_RATE * 0.8).toInt().coerceAtMost(total / 4)
        for (i in 0 until total) {
            val white = rng.nextDouble(-1.0, 1.0)
            b0 = 0.99765 * b0 + white * 0.0990460
            b1 = 0.96300 * b1 + white * 0.2965164
            b2 = 0.57000 * b2 + white * 1.0526913
            val pink = (b0 + b1 + b2 + white * 0.1848) * 0.18
            brown = (brown + 0.02 * white) / 1.02

            val t = i.toDouble() / SAMPLE_RATE
            val raw = when (type) {
                AmbienceBedType.WARM_CAFE -> (pink * 0.6 + brown * 1.1)
                AmbienceBedType.SOFT_WIND -> {
                    val mod = 0.55 + 0.45 * sin(2.0 * PI * 0.18 * t)
                    (brown * 1.6 + pink * 0.25) * mod
                }
                AmbienceBedType.CITY_AMBIENCE -> brown * 1.8 + pink * 0.15
                AmbienceBedType.LIGHT_RAIN -> pink * 0.85 + white * 0.12
                AmbienceBedType.OFF -> 0.0
            }

            val env = when {
                i < fadeSamples -> i.toDouble() / fadeSamples.coerceAtLeast(1)
                i > total - fadeSamples -> (total - i).toDouble() / fadeSamples.coerceAtLeast(1)
                else -> 1.0
            }.coerceIn(0.0, 1.0)

            val scaled = (raw * env * type.defaultGain * 2.2).coerceIn(-0.85, 0.85)
            out[i] = (scaled * Short.MAX_VALUE).toInt().toShort()
        }
        return out
    }

    fun writeWavFile(outputFile: File, durationMs: Long, type: AmbienceBedType, seed: Int = 2026): File {
        outputFile.parentFile?.mkdirs()
        val samples = synthesizePcm(durationMs, type, seed)
        val dataBytes = samples.size * 2
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray(Charsets.US_ASCII))
            putInt(36 + dataBytes)
            put("WAVE".toByteArray(Charsets.US_ASCII))
            put("fmt ".toByteArray(Charsets.US_ASCII))
            putInt(16)
            putShort(1.toShort())
            putShort(1.toShort())
            putInt(SAMPLE_RATE)
            putInt(SAMPLE_RATE * 2)
            putShort(2.toShort())
            putShort(16.toShort())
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
}
