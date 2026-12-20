package com.cuelens.app.audio

import android.content.Context
import com.cuelens.app.model.SfxType
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.sin

/**
 * 端侧波形合成无版权短音效器（移植自 DogSC SoundSynth.swift 思想）。
 * 无需联网下载版权音效库，零外部依赖即时生成 6 种常用剪辑提示音与转场音效。
 */
object EdgeSoundSynth {

    const val SAMPLE_RATE = 22050

    /**
     * 纯 Kotlin 合成 16-bit PCM 样本（可直接用于 JVM 单元测试）。
     */
    fun synthesizeSamples(type: SfxType, sampleRate: Int = SAMPLE_RATE): ShortArray {
        val totalSamples = ((sampleRate * type.durationMs) / 1000L).toInt().coerceAtLeast(256)
        val out = ShortArray(totalSamples)
        val durSec = totalSamples.toDouble() / sampleRate

        for (i in 0 until totalSamples) {
            val t = i.toDouble() / sampleRate
            val norm = t / durSec

            val v = when (type) {
                SfxType.WHOOSH -> {
                    // 滤波白噪声扫频 + 低频气流呼啸
                    val env = sin(PI * norm) * exp(-norm * 1.4)
                    val noise = pseudoNoise(i) * 0.45 + pseudoNoise((i / 2) + 17) * 0.35
                    val sweep = sin(2.0 * PI * (180.0 + 520.0 * sin(PI * norm)) * t)
                    (noise * 0.55 + sweep * 0.35) * env * 0.85
                }

                SfxType.POP -> {
                    // 快速升调正弦气泡音 (280Hz -> 920Hz)
                    val env = exp(-norm * 9.0) * (norm * 12.0).coerceAtMost(1.0)
                    val freq = 280.0 + 640.0 * norm
                    sin(2.0 * PI * freq * t) * env * 0.90
                }

                SfxType.DING -> {
                    // 清脆金属谐波提示音 (A5 + E6 + C#7)
                    val env = exp(-norm * 5.2) * (norm * 35.0).coerceAtMost(1.0)
                    val tone = 0.62 * sin(2.0 * PI * 880.0 * t) +
                        0.26 * sin(2.0 * PI * 1318.5 * t) +
                        0.12 * sin(2.0 * PI * 2217.5 * t)
                    tone * env * 0.85
                }

                SfxType.HIT -> {
                    // 标题重击：低频瞬态下降 + 短暂冲击噪声
                    val env = exp(-norm * 8.5)
                    val freq = 190.0 * exp(-norm * 4.5) + 46.0
                    val boom = sin(2.0 * PI * freq * t)
                    val snap = pseudoNoise(i) * exp(-norm * 24.0)
                    (boom * 0.78 + snap * 0.25) * env * 0.92
                }

                SfxType.SHIMMER -> {
                    // 闪亮高光泛音和弦
                    val env = sin(PI * norm) * exp(-norm * 2.2)
                    val chord = 0.35 * sin(2.0 * PI * 1046.5 * t) +
                        0.33 * sin(2.0 * PI * 1318.5 * t) +
                        0.32 * sin(2.0 * PI * 1568.0 * t)
                    chord * env * 0.80
                }

                SfxType.CLICK -> {
                    // 短促干脆机械按键声
                    val env = exp(-norm * 18.0)
                    val sig = sin(2.0 * PI * 1450.0 * t) * 0.65 + pseudoNoise(i) * 0.35
                    sig * env * 0.85
                }
            }

            val clamped = v.coerceIn(-0.95, 0.95)
            out[i] = (clamped * 32767.0).toInt().toShort()
        }
        return out
    }

    fun ensureSfxWavFile(context: Context, type: SfxType): File {
        val dir = File(context.filesDir, "sfx").apply { if (!exists()) mkdirs() }
        val file = File(dir, "sfx_${type.name.lowercase()}.wav")
        if (!file.exists() || file.length() <= 44L) {
            val samples = synthesizeSamples(type, SAMPLE_RATE)
            writePcm16MonoWav(file, samples, SAMPLE_RATE)
        }
        return file
    }

    fun writePcm16MonoWav(file: File, samples: ShortArray, sampleRate: Int = SAMPLE_RATE) {
        val dataSize = samples.size * 2
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray(Charsets.US_ASCII))
            putInt(36 + dataSize)
            put("WAVE".toByteArray(Charsets.US_ASCII))
            put("fmt ".toByteArray(Charsets.US_ASCII))
            putInt(16)          // PCM chunk size
            putShort(1)         // PCM format
            putShort(1)         // Mono
            putInt(sampleRate)
            putInt(sampleRate * 2)
            putShort(2)         // Block align
            putShort(16)        // Bits per sample
            put("data".toByteArray(Charsets.US_ASCII))
            putInt(dataSize)
        }.array()

        val pcmBytes = ByteBuffer.allocate(dataSize).order(ByteOrder.LITTLE_ENDIAN)
        samples.forEach { pcmBytes.putShort(it) }

        FileOutputStream(file).use { fos ->
            fos.write(header)
            fos.write(pcmBytes.array())
        }
    }

    private fun pseudoNoise(idx: Int): Double {
        val x = sin(idx * 12.9898) * 43758.5453
        return (x - floor(x)) * 2.0 - 1.0
    }
}
