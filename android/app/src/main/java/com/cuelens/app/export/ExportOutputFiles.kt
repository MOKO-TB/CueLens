package com.cuelens.app.export

import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.util.UUID

/**
 * S01 · 导出文件落盘与可读校验（Android 侧小工具，纯逻辑在 [ExportRecoveryLogic]）：
 *
 * 1. 合成只写入本次唯一的隐藏临时文件，**不直接写最终成片路径**；
 * 2. Transformer 完成后先校验临时文件可读（容器 / 视频轨 / 时长 / 画面尺寸 / 可解码一帧），
 *    校验通过才原子改名为唯一最终成片；校验失败则删除本次临时文件并报失败；
 * 3. 只删除本次创建的临时文件（文件名必须带 [ExportRecoveryLogic.TEMP_FILE_PREFIX]），
 *    不删除任何旧成片、未知文件或上次成功成片。
 */
object ExportOutputFiles {

    /** 在 [outDir] 中创建一个此前不存在的唯一临时输出文件（空文件由 Media3 写入）。 */
    @Synchronized
    fun createUniqueTempFile(outDir: File, aspectTag: String): File {
        if (!outDir.exists() && !outDir.mkdirs() && !outDir.isDirectory) {
            throw IOException("无法创建导出目录：${outDir.absolutePath}")
        }
        var attempt = 0
        while (true) {
            val nonce = UUID.randomUUID().toString().replace("-", "").take(12) + "_" + attempt
            val candidate = File(outDir, ExportRecoveryLogic.tempFileName(System.currentTimeMillis(), nonce, aspectTag))
            if (!candidate.exists()) return candidate
            attempt += 1
        }
    }

    /** 在 [outDir] 中生成不覆盖旧成片的唯一最终文件（尚未创建）。 */
    @Synchronized
    fun uniqueFinalFile(outDir: File, timestampMs: Long, aspectTag: String): File {
        var ts = timestampMs
        while (true) {
            val name = ExportRecoveryLogic.finalFileName(ts, aspectTag) { candidate ->
                File(outDir, candidate).exists()
            }
            val file = File(outDir, name)
            if (!file.exists()) return file
            ts += 1
        }
    }

    /**
     * 校验一个 MP4 是否可读。返回 null 表示通过，否则返回中文失败原因。
     * 不只检查文件大小：要求存在视频轨、时长 / 画面尺寸有效，并能解码出一帧。
     */
    fun verifyReadableMp4(file: File): String? {
        if (!file.exists() || !file.isFile) return "临时成片不存在"
        if (file.length() <= 0L) return "临时成片为空（0 字节）"

        var extractor: MediaExtractor? = null
        try {
            extractor = MediaExtractor()
            extractor.setDataSource(file.absolutePath)
            var videoTracks = 0
            for (i in 0 until extractor.trackCount) {
                val mime = runCatching {
                    extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME)
                }.getOrNull().orEmpty()
                if (mime.startsWith("video/")) videoTracks += 1
            }
            if (videoTracks <= 0) return "未发现可读视频轨"
        } catch (t: Throwable) {
            return "无法解析成片容器（${t.message ?: t.javaClass.simpleName}）"
        } finally {
            runCatching { extractor?.release() }
        }

        var retriever: MediaMetadataRetriever? = null
        try {
            retriever = MediaMetadataRetriever()
            retriever.setDataSource(file.absolutePath)
            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: 0L
            val width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                ?.toIntOrNull() ?: 0
            val height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                ?.toIntOrNull() ?: 0
            if (durationMs <= 0L) return "成片时长无效"
            if (width <= 0 || height <= 0) return "成片画面尺寸无效"
            val probeFrame = retriever.getFrameAtTime(
                (durationMs / 2L).coerceAtLeast(1L) * 1000L,
                MediaMetadataRetriever.OPTION_CLOSEST_SYNC
            )
            if (probeFrame == null) return "无法解码成片画面帧"
            probeFrame.recycle()
        } catch (t: Throwable) {
            return "读取成片元数据失败（${t.message ?: t.javaClass.simpleName}）"
        } finally {
            runCatching { retriever?.release() }
        }
        return null
    }

    /**
     * 把已通过校验的临时文件提交为唯一最终成片（同目录 rename；失败时复制后校验再删临时文件）。
     * 最终路径再次校验可读；失败时只清理本次临时文件与本次尚未提交的最终文件，不触碰旧成片。
     */
    fun commitVerifiedTemp(temp: File, outDir: File, aspectTag: String): File {
        val finalFile = uniqueFinalFile(outDir, System.currentTimeMillis(), aspectTag)
        if (finalFile.exists()) throw IOException("最终成片路径已被占用：${finalFile.name}")
        if (!temp.renameTo(finalFile)) {
            // 同一目录 rename 通常成功；失败时退化为复制，复制完成并关闭后再校验 / 删除临时文件
            try {
                FileInputStream(temp).use { input ->
                    FileOutputStream(finalFile).use { out ->
                        input.copyTo(out, 64 * 1024)
                        out.flush()
                        runCatching { out.fd.sync() }
                    }
                }
            } catch (t: Throwable) {
                runCatching { finalFile.delete() }
                throw IOException("写入最终成片失败（${t.message ?: t.javaClass.simpleName}）", t)
            }
            runCatching { temp.delete() }
        }
        val verifyError = verifyReadableMp4(finalFile)
        if (verifyError != null) {
            runCatching { finalFile.delete() }
            runCatching { temp.delete() }
            throw IOException("最终成片校验失败：$verifyError")
        }
        return finalFile
    }

    /** 仅删除本次导出创建的临时文件（按唯一前缀识别），不删除任何旧成片 / 未知文件。 */
    fun deleteOwnedTemp(file: File?) {
        if (file == null) return
        if (!file.name.startsWith(ExportRecoveryLogic.TEMP_FILE_PREFIX)) return
        runCatching { if (file.exists()) file.delete() }
    }

    /**
     * S01：判断片段是否含可用音轨。
     *
     * 「只换画面、保留原声」导出器使用独立音频序列（整条时间线每个片段原声串成一条）。
     * 若某片段是无音轨素材（如仅视频的演示片段 / 录屏），音频序列会比视频序列短，
     * Media3 会在视频仍需继续解码时提前结束导出，触发 `Export error after export ended` /
     * 解码器 surface 被释放（obsolete surface）。此时必须为该片段补一段等长静音，保持音视频序列等长。
     */
    fun hasUsableAudioTrack(file: File): Boolean {
        if (!file.exists() || !file.isFile || file.length() <= 0L) return false
        var extractor: MediaExtractor? = null
        return try {
            extractor = MediaExtractor()
            extractor.setDataSource(file.absolutePath)
            var found = false
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("audio/")) {
                    // 有音轨但时长为 0 / 无有效采样同样视为无可用音频
                    val durationUs = runCatching { fmt.getLong(MediaFormat.KEY_DURATION) }.getOrDefault(0L)
                    if (durationUs > 0L) found = true
                }
            }
            found
        } catch (_: Throwable) {
            false
        } finally {
            runCatching { extractor?.release() }
        }
    }

    /**
     * P01：读取源媒体实际可播放时长（毫秒）。取音/视频轨 KEY_DURATION 最大值，
     * 读不到时回退 MediaMetadataRetriever 的 METADATA_KEY_DURATION；失败返回 null（调用方退回数据库名义时长）。
     *
     * 导出器用它在「数据库名义窗口」内收窄到真实媒体终点：既避免数据库偏大时补出多余尾部
     * （旧 S06 A 组静音补位 4178/4187 而素材实际 4128/4136），也避免数据库偏小时多播源尾部
     * （旧 S06 15 秒保护版相机片段 5131 而源容器 5197）。
     */
    fun probeMediaDurationMs(file: File): Long? {
        if (!file.exists() || !file.isFile || file.length() <= 0L) return null
        var bestUs = 0L
        var extractor: MediaExtractor? = null
        try {
            extractor = MediaExtractor()
            extractor.setDataSource(file.absolutePath)
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("video/") || mime.startsWith("audio/")) {
                    val durUs = runCatching { fmt.getLong(MediaFormat.KEY_DURATION) }.getOrDefault(0L)
                    if (durUs > bestUs) bestUs = durUs
                }
            }
        } catch (_: Throwable) {
            bestUs = 0L
        } finally {
            runCatching { extractor?.release() }
        }
        if (bestUs > 0L) return (bestUs + 500L) / 1000L
        var retriever: MediaMetadataRetriever? = null
        return try {
            retriever = MediaMetadataRetriever()
            retriever.setDataSource(file.absolutePath)
            val ms = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            if (ms > 0L) ms else null
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { retriever?.release() }
        }
    }

    /**
     * 生成本次导出专用的等长静音 WAV（48 kHz / 16-bit PCM 立体声），仅用于补位无音轨片段。
     * 文件带唯一临时前缀，结束后由 [deleteOwnedTemp] 只清理本次文件；不改变原片、不含任何外部音频。
     */
    @Synchronized
    fun createSilentWavFile(outDir: File, durationMs: Long, sampleRate: Int = 48_000, channels: Int = 2): File {
        if (!outDir.exists() && !outDir.mkdirs() && !outDir.isDirectory) {
            throw IOException("无法创建导出目录：${outDir.absolutePath}")
        }
        val safeDurationMs = durationMs.coerceAtLeast(1L)
        val samples = (safeDurationMs * sampleRate / 1000L).coerceAtLeast(1L)
        val dataSize = samples * channels * 2L
        val file = File(
            outDir,
            "${ExportRecoveryLogic.TEMP_FILE_PREFIX}${System.currentTimeMillis()}_" +
                "${UUID.randomUUID().toString().replace("-", "").take(12)}_silence.wav"
        )
        FileOutputStream(file).use { out ->
            fun le16(v: Int) {
                out.write(v and 0xFF)
                out.write((v ushr 8) and 0xFF)
            }
            fun le32(v: Long) {
                out.write((v and 0xFF).toInt())
                out.write(((v ushr 8) and 0xFF).toInt())
                out.write(((v ushr 16) and 0xFF).toInt())
                out.write(((v ushr 24) and 0xFF).toInt())
            }
            out.write("RIFF".toByteArray(Charsets.US_ASCII))
            le32(36L + dataSize)
            out.write("WAVE".toByteArray(Charsets.US_ASCII))
            out.write("fmt ".toByteArray(Charsets.US_ASCII))
            le32(16L)
            le16(1) // PCM
            le16(channels)
            le32(sampleRate.toLong())
            le32((sampleRate * channels * 2).toLong()) // byteRate
            le16(channels * 2) // blockAlign
            le16(16) // bitsPerSample
            out.write("data".toByteArray(Charsets.US_ASCII))
            le32(dataSize)
            val zeroChunk = ByteArray(64 * 1024)
            var remaining = dataSize
            while (remaining > 0L) {
                val n = minOf(remaining, zeroChunk.size.toLong()).toInt()
                out.write(zeroChunk, 0, n)
                remaining -= n
            }
            out.flush()
        }
        return file
    }
}
