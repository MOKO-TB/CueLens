package com.cuelens.app.audio

import android.content.Context
import com.cuelens.app.cloud.LocalTimelineExporter
import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.SfxEventEntity
import com.cuelens.app.model.BgmTrack
import com.cuelens.app.model.SfxType
import com.cuelens.app.model.ShotType
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt

/**
 * 端侧离线伴奏混音预渲染器：
 * 将 原创BGM（含口述/配音段自动 Audio Ducking 至 0.12f）+ 波形合成音效 + AI 配音 WAV
 * 一次性混合为单个 22050Hz 16-bit PCM WAV 音轨，供 Media3 Transformer 作为单一辅轨合成，
 * 避免安卓多硬件解码器并发崩溃并实现毫秒级精确声画对齐。
 * 可选：开启 [voiceEnhanceDspEnabled] 时，仅对配音 WAV（人声轨）应用端侧基础降噪(DSP) [VoiceEnhanceDsp]，
 * BGM 与合成音效保持原样；默认关闭，不影响原有行为。
 */
object AudioMixPreRenderer {

    private const val TARGET_RATE = EdgeSoundSynth.SAMPLE_RATE

    fun renderAuxMixWav(
        context: Context,
        clips: List<ClipEntity>,
        bgmTrack: BgmTrack,
        sfxEvents: List<SfxEventEntity>,
        customBgmPath: String = "",
        ambiencePath: String = "",
        ambienceGain: Float = 0.12f,
        voiceEnhanceDspEnabled: Boolean = false
    ): File? {
        val customFile = if (customBgmPath.isNotBlank()) File(customBgmPath) else null
        val hasCustomBgm = customFile != null && customFile.exists() && customFile.length() > 0L
        val ambienceFile = if (ambiencePath.isNotBlank()) File(ambiencePath) else null
        val hasAmbience = ambienceFile != null && ambienceFile.exists() && ambienceFile.length() > 0L
        val hasBgm = hasCustomBgm || bgmTrack != BgmTrack.NONE
        val hasSfx = sfxEvents.isNotEmpty()
        val hasVo = clips.any { it.voiceoverPath.isNotBlank() && File(it.voiceoverPath).exists() }
        if (!hasBgm && !hasAmbience && !hasSfx && !hasVo) {
            return null
        }

        // 计算每段裁剪与变速后的时间线起止点
        data class SegWindow(val clip: ClipEntity, val timelineStartMs: Long, val durMs: Long)

        var cursorMs = 0L
        val segments = clips.map { clip ->
            val endMs = if (clip.trimEndMs > 0L) clip.trimEndMs else clip.durationMs
            val safeStart = clip.trimStartMs.coerceIn(0L, (clip.durationMs - 500L).coerceAtLeast(0L))
            val safeEnd = endMs.coerceIn((safeStart + 500L).coerceAtMost(clip.durationMs), clip.durationMs)
            val srcDur = (safeEnd - safeStart).coerceAtLeast(500L)
            val speed = clip.speed.coerceIn(0.5f, 2.0f)
            val dur = (srcDur / speed).toLong().coerceAtLeast(300L)
            val seg = SegWindow(clip, cursorMs, dur)
            cursorMs += dur
            seg
        }

        val totalMs = cursorMs.coerceAtLeast(500L)
        val totalSamples = ((totalMs * TARGET_RATE) / 1000L).toInt().coerceAtLeast(1024)
        val mixBuffer = FloatArray(totalSamples)

        // 1) 混入原创 BGM 或自定义本地导入配乐（口述/配音段平滑压低至 0.12f，其余 0.42f）
        val bgmPcm = if (hasCustomBgm) {
            AudioBeatDetector.decodeAudioFileToMonoFloat(customFile!!, TARGET_RATE, maxDurationMs = totalMs + 10_000L)
        } else {
            val bgmResId = LocalTimelineExporter.resolveBgmResId(bgmTrack)
            if (bgmResId != null) readRawWavMonoSamples(context, bgmResId) else FloatArray(0)
        }
        if (bgmPcm.isNotEmpty()) {
            segments.forEach { seg ->
                val hasSpeech = seg.clip.voiceNote.isNotBlank() ||
                    seg.clip.shotType == ShotType.TALKING.name ||
                    seg.clip.voiceoverPath.isNotBlank()
                val baseGain = if (hasSpeech) 0.12f else 0.42f
                val startSample = ((seg.timelineStartMs * TARGET_RATE) / 1000L).toInt()
                val count = ((seg.durMs * TARGET_RATE) / 1000L).toInt().coerceAtLeast(1)
                val fadeInSamples = ((seg.clip.audioFadeInMs.coerceIn(0L, seg.durMs / 2L) * TARGET_RATE) / 1000L).toInt()
                val fadeOutSamples = ((seg.clip.audioFadeOutMs.coerceIn(0L, seg.durMs / 2L) * TARGET_RATE) / 1000L).toInt()
                for (k in 0 until count) {
                    val dst = startSample + k
                    if (dst >= totalSamples) break
                    var env = 1f
                    if (fadeInSamples > 0 && k < fadeInSamples) {
                        env *= (k.toFloat() / fadeInSamples.toFloat()).coerceIn(0.05f, 1f)
                    }
                    if (fadeOutSamples > 0 && k >= count - fadeOutSamples) {
                        val rem = (count - k).coerceAtLeast(0)
                        env *= (rem.toFloat() / fadeOutSamples.toFloat()).coerceIn(0.05f, 1f)
                    }
                    val srcVal = bgmPcm[dst % bgmPcm.size]
                    mixBuffer[dst] += srcVal * baseGain * env
                }
            }
        }

        // 1.5) 混入独立环境声床 WAV（与 BGM 并存三层混音，口述段柔和压低至 0.55x）
        if (hasAmbience) {
            val ambPcm = runCatching { readWavFileResampled(ambienceFile!!, TARGET_RATE) }.getOrNull() ?: FloatArray(0)
            if (ambPcm.isNotEmpty()) {
                val safeGain = ambienceGain.coerceIn(0.02f, 0.30f)
                segments.forEach { seg ->
                    val hasSpeech = seg.clip.voiceNote.isNotBlank() ||
                        seg.clip.shotType == ShotType.TALKING.name ||
                        seg.clip.voiceoverPath.isNotBlank()
                    val g = if (hasSpeech) safeGain * 0.55f else safeGain
                    val startSample = ((seg.timelineStartMs * TARGET_RATE) / 1000L).toInt()
                    val count = ((seg.durMs * TARGET_RATE) / 1000L).toInt().coerceAtLeast(1)
                    for (k in 0 until count) {
                        val dst = startSample + k
                        if (dst >= totalSamples) break
                        mixBuffer[dst] += ambPcm[dst % ambPcm.size] * g
                    }
                }
            }
        }

        // 2) 混入波形合成音效事件
        val segByClipId = segments.associateBy { it.clip.id }
        sfxEvents.forEach { ev ->
            val seg = segByClipId[ev.clipId] ?: return@forEach
            val sfxSamples = EdgeSoundSynth.synthesizeSamples(SfxType.fromNameSafe(ev.sfxType), TARGET_RATE)
            val offsetMs = ev.atOffsetMs.coerceIn(0L, (seg.durMs - 100L).coerceAtLeast(0L))
            val startSample = (((seg.timelineStartMs + offsetMs) * TARGET_RATE) / 1000L).toInt()
            val gain = ev.volume.coerceIn(0.1f, 1.0f)
            for (k in sfxSamples.indices) {
                val dst = startSample + k
                if (dst >= totalSamples) break
                mixBuffer[dst] += (sfxSamples[k] / 32768f) * gain
            }
        }

        // 3) 混入 AI 配音 WAV（TTS 或云端生成，自动重采样到 22050Hz）
        //    开启端侧基础降噪(DSP) 时仅对配音人声轨做高通 + 噪音底估计 + 平滑门限（原地处理，不额外占用整段内存）
        segments.forEach { seg ->
            val voPath = seg.clip.voiceoverPath
            if (voPath.isNotBlank()) {
                val voFile = File(voPath)
                if (voFile.exists()) {
                    val voSamples = readWavFileResampled(voFile, TARGET_RATE)
                    if (voiceEnhanceDspEnabled && voSamples.isNotEmpty()) {
                        VoiceEnhanceDsp.processInPlace(voSamples, TARGET_RATE)
                    }
                    val startSample = ((seg.timelineStartMs * TARGET_RATE) / 1000L).toInt()
                    val maxLen = ((seg.durMs * TARGET_RATE) / 1000L).toInt().coerceAtMost(voSamples.size)
                    for (k in 0 until maxLen) {
                        val dst = startSample + k
                        if (dst >= totalSamples) break
                        mixBuffer[dst] += voSamples[k] * 0.92f
                    }
                }
            }
        }

        // 软限幅防削波并写出单轨 WAV
        val outSamples = ShortArray(totalSamples)
        for (i in 0 until totalSamples) {
            val clamped = mixBuffer[i].coerceIn(-0.95f, 0.95f)
            outSamples[i] = (clamped * 32767f).roundToInt().toShort()
        }

        val dir = File(context.cacheDir, "aux_mix").apply { if (!exists()) mkdirs() }
        val outFile = File(dir, "mix_aux_${System.currentTimeMillis()}.wav")
        EdgeSoundSynth.writePcm16MonoWav(outFile, outSamples, TARGET_RATE)
        return outFile
    }

    private fun readRawWavMonoSamples(context: Context, resId: Int): FloatArray {
        val bytes = context.resources.openRawResource(resId).use { it.readBytes() }
        return decodeWavBytesToMonoFloat(bytes, TARGET_RATE)
    }

    private fun readWavFileResampled(file: File, targetRate: Int): FloatArray {
        val bytes = FileInputStream(file).use { it.readBytes() }
        return decodeWavBytesToMonoFloat(bytes, targetRate)
    }

    private fun decodeWavBytesToMonoFloat(bytes: ByteArray, targetRate: Int): FloatArray {
        if (bytes.size < 44) return FloatArray(0)
        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        var channels = 1
        var srcRate = targetRate
        var bitsPerSample = 16
        var dataOffset = 44
        var dataLen = bytes.size - 44

        var pos = 12
        while (pos + 8 <= bytes.size) {
            val chunkId = String(bytes, pos, 4, Charsets.US_ASCII)
            val chunkSize = bb.getInt(pos + 4).coerceAtLeast(0)
            if (chunkId == "fmt " && pos + 24 <= bytes.size) {
                channels = bb.getShort(pos + 10).toInt().coerceAtLeast(1)
                srcRate = bb.getInt(pos + 12).coerceAtLeast(8000)
                bitsPerSample = bb.getShort(pos + 22).toInt().coerceAtLeast(8)
            } else if (chunkId == "data") {
                dataOffset = pos + 8
                dataLen = chunkSize.coerceAtMost(bytes.size - dataOffset)
                break
            }
            pos += 8 + chunkSize + (chunkSize and 1)
        }

        if (bitsPerSample != 16 || dataLen < 2) return FloatArray(0)
        val frameBytes = 2 * channels
        val srcFrames = dataLen / frameBytes
        if (srcFrames <= 0) return FloatArray(0)

        val mono = FloatArray(srcFrames)
        for (i in 0 until srcFrames) {
            var sum = 0f
            val base = dataOffset + i * frameBytes
            for (c in 0 until channels) {
                sum += bb.getShort(base + c * 2) / 32768f
            }
            mono[i] = sum / channels
        }

        if (srcRate == targetRate) return mono
        val dstFrames = ((srcFrames.toLong() * targetRate) / srcRate).toInt().coerceAtLeast(1)
        val resampled = FloatArray(dstFrames)
        val ratio = srcFrames.toFloat() / dstFrames
        for (i in 0 until dstFrames) {
            val srcIdx = (i * ratio).toInt().coerceIn(0, srcFrames - 1)
            resampled[i] = mono[srcIdx]
        }
        return resampled
    }
}
