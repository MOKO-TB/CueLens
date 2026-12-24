package com.cuelens.app.clapper

import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/**
 * 全屏数字场记板纯逻辑工具（时间码格式化、场记号生成与清脆打板脉冲 PCM 合成，零依赖）。
 */
object ClapperboardLogic {
    const val SAMPLE_RATE_HZ = 44100

    fun formatTimecode(epochMs: Long): String {
        val totalMs = epochMs.coerceAtLeast(0L)
        val totalSec = totalMs / 1000L
        val cs = (totalMs % 1000L) / 10L
        val sec = totalSec % 60L
        val min = (totalSec / 60L) % 60L
        val hour = (totalSec / 3600L) % 24L
        return "%02d:%02d:%02d.%02d".format(hour, min, sec, cs)
    }

    fun formatSlateCode(sceneIndex: Int, takeNumber: Int): String {
        val s = sceneIndex.coerceIn(1, 99)
        val t = takeNumber.coerceIn(1, 99)
        return "S%02d-T%02d".format(s, t)
    }

    fun formatNoteTag(sceneIndex: Int, takeNumber: Int): String {
        return "[场记板·${formatSlateCode(sceneIndex, takeNumber)}]"
    }

    /**
     * 合成一段约 120ms 的清脆打板声 16-bit mono PCM（用于多机位音画对齐）。
     */
    fun synthesizeClapPcm(durationMs: Int = 120): ShortArray {
        val totalSamples = (SAMPLE_RATE_HZ * durationMs / 1000).coerceAtLeast(1024)
        val out = ShortArray(totalSamples)
        var seed = 0x5A17C3E1
        for (i in 0 until totalSamples) {
            val t = i.toDouble() / SAMPLE_RATE_HZ
            // 快速线性起音 + 指数衰减，叠加高频木板瞬态与噪声敲击
            val env = if (i < 44) i / 44.0 else exp(-t * 48.0)
            seed = seed * 1664525 + 1013904223
            val noise = ((seed ushr 16) and 0xFFFF) / 32768.0 - 1.0
            val crack = sin(2.0 * PI * 1450.0 * t) * 0.55 +
                sin(2.0 * PI * 2820.0 * t) * 0.30 +
                noise * 0.45
            val sample = (crack * env * 28000.0).coerceIn(-32767.0, 32767.0)
            out[i] = sample.toInt().toShort()
        }
        return out
    }
}
