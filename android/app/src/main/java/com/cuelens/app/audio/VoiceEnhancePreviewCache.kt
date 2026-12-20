package com.cuelens.app.audio

import android.content.Context
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * 预览 / 试听链路的端侧 DSP 缓存：
 * 对配音 WAV 应用 [VoiceEnhanceDsp] 后写入应用私有缓存目录，供预览播放器直接播放增强后的音频；
 * 同一源文件（路径 + 大小 + 修改时间）复用缓存，仅保留最近若干份，源文件不变时输出可复现。
 * 失败时返回 null，由调用方回退播放原文件（不阻断预览）。
 */
object VoiceEnhancePreviewCache {

    private const val CACHE_DIR = "voice_enhance_dsp"
    private const val MAX_CACHED_FILES = 8

    internal data class DecodedMono(val samples: FloatArray, val sampleRate: Int)

    fun enhancedWav(context: Context, sourcePath: String): File? {
        return runCatching {
            val src = File(sourcePath)
            if (!src.exists() || src.length() <= 44L) return null
            val dir = File(context.cacheDir, CACHE_DIR).apply { if (!exists()) mkdirs() }
            val key = "${src.absolutePath}|${src.length()}|${src.lastModified()}"
                .hashCode().toLong().and(0xFFFFFFFFL).toString(16)
            val out = File(dir, "vo_dsp_$key.wav")
            if (out.exists() && out.length() > 44L) return out

            val decoded = decodePcm16Mono(src.readBytes()) ?: return null
            val enhanced = VoiceEnhanceDsp.process(decoded.samples, decoded.sampleRate)
            val pcm16 = ShortArray(enhanced.size) { VoiceEnhanceDsp.floatToPcm16(enhanced[it]) }
            val tmp = File(dir, "${out.name}.tmp")
            EdgeSoundSynth.writePcm16MonoWav(tmp, pcm16, decoded.sampleRate)
            if (out.exists()) out.delete()
            if (!tmp.renameTo(out)) {
                tmp.copyTo(out, overwrite = true)
                tmp.delete()
            }
            prune(dir, keepName = out.name)
            out
        }.getOrNull()
    }

    /** 解析 16-bit PCM WAV（任意声道数，下混为单声道，保留原始采样率）；非 16-bit PCM 返回 null。 */
    internal fun decodePcm16Mono(bytes: ByteArray): DecodedMono? {
        if (bytes.size < 44) return null
        if (String(bytes, 0, 4, Charsets.US_ASCII) != "RIFF" || String(bytes, 8, 4, Charsets.US_ASCII) != "WAVE") return null
        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        var channels = 1
        var sampleRate = 0
        var bitsPerSample = 16
        var dataOffset = -1
        var dataLen = 0
        var pos = 12
        while (pos + 8 <= bytes.size) {
            val chunkId = String(bytes, pos, 4, Charsets.US_ASCII)
            val chunkSize = bb.getInt(pos + 4).coerceAtLeast(0)
            if (chunkId == "fmt " && pos + 24 <= bytes.size) {
                val audioFormat = bb.getShort(pos + 8).toInt() and 0xFFFF
                if (audioFormat != 1) return null
                channels = (bb.getShort(pos + 10).toInt() and 0xFFFF).coerceAtLeast(1)
                sampleRate = bb.getInt(pos + 12)
                bitsPerSample = (bb.getShort(pos + 22).toInt() and 0xFFFF).coerceAtLeast(8)
            } else if (chunkId == "data") {
                dataOffset = pos + 8
                dataLen = chunkSize.coerceAtMost(bytes.size - dataOffset)
                break
            }
            pos += 8 + chunkSize + (chunkSize and 1)
        }
        if (dataOffset < 0 || bitsPerSample != 16 || sampleRate < 8_000) return null
        val frameBytes = 2 * channels
        val frames = dataLen / frameBytes
        if (frames <= 0) return null
        val mono = FloatArray(frames)
        for (i in 0 until frames) {
            var sum = 0f
            val base = dataOffset + i * frameBytes
            for (c in 0 until channels) {
                sum += bb.getShort(base + c * 2) / 32768f
            }
            mono[i] = sum / channels
        }
        return DecodedMono(mono, sampleRate)
    }

    private fun prune(dir: File, keepName: String) {
        val files = dir.listFiles { f -> f.isFile && f.name.endsWith(".wav") }
            ?.sortedBy { it.lastModified() } ?: return
        if (files.size <= MAX_CACHED_FILES) return
        val excess = files.size - MAX_CACHED_FILES
        files.filter { it.name != keepName }.take(excess).forEach { runCatching { it.delete() } }
    }
}
