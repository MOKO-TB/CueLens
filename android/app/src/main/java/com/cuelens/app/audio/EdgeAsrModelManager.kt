package com.cuelens.app.audio

import android.content.Context
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

enum class EdgeAsrModelPreset(
    val displayName: String,
    val badgeText: String,
    val dirName: String,
    val approxSizeMb: Int,
    val isBundled: Boolean,
    val modelUrls: List<String>,
    val tokensUrls: List<String>
) {
    PARAFORMER_ZH_SMALL(
        displayName = "Paraformer-zh-small INT8",
        badgeText = "78MB · 安装包内置中英离线识别",
        dirName = "paraformer_zh_small_int8",
        approxSizeMb = 78,
        isBundled = true,
        modelUrls = listOf(
            "https://hf-mirror.com/csukuangfj/sherpa-onnx-paraformer-zh-small-2024-03-09/resolve/main/model.int8.onnx",
            "https://huggingface.co/csukuangfj/sherpa-onnx-paraformer-zh-small-2024-03-09/resolve/main/model.int8.onnx"
        ),
        tokensUrls = listOf(
            "https://hf-mirror.com/csukuangfj/sherpa-onnx-paraformer-zh-small-2024-03-09/resolve/main/tokens.txt",
            "https://huggingface.co/csukuangfj/sherpa-onnx-paraformer-zh-small-2024-03-09/resolve/main/tokens.txt"
        )
    ),
    SENSE_VOICE_SMALL(
        displayName = "SenseVoiceSmall INT8",
        badgeText = "228MB · 中英粤日韩旗舰（可选扩展）",
        dirName = "sense_voice_small_int8",
        approxSizeMb = 228,
        isBundled = false,
        modelUrls = listOf(
            "https://hf-mirror.com/csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17/resolve/main/model.int8.onnx",
            "https://huggingface.co/csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17/resolve/main/model.int8.onnx"
        ),
        tokensUrls = listOf(
            "https://hf-mirror.com/csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17/resolve/main/tokens.txt",
            "https://huggingface.co/csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17/resolve/main/tokens.txt"
        )
    )
}

data class InstalledEdgeAsrModel(
    val preset: EdgeAsrModelPreset,
    val modelFile: File,
    val tokensFile: File
)

data class EdgeAsrDownloadProgress(
    val preset: EdgeAsrModelPreset,
    val percent: Int,
    val downloadedMb: Float,
    val totalMb: Float,
    val stageLabel: String
)

/**
 * 端侧 Sherpa-ONNX INT8 离线语音识别模型管理器：
 * 默认内置 Paraformer-zh-small INT8（中英双语）到 APK assets，首次调用自动零流量解压就绪；
 * 同时保留 SenseVoiceSmall INT8 可选在线扩展下载。
 */
object EdgeAsrModelManager {

    private const val MODEL_FILE_NAME = "model.int8.onnx"
    private const val TOKENS_FILE_NAME = "tokens.txt"
    private const val MIN_VALID_MODEL_BYTES = 10_000_000L
    private const val MIN_VALID_TOKENS_BYTES = 100L
    private val extractLock = Any()

    fun modelDir(context: Context, preset: EdgeAsrModelPreset): File {
        return File(context.filesDir, "edge_asr/${preset.dirName}")
    }

    fun hasBundledAssets(context: Context, preset: EdgeAsrModelPreset): Boolean {
        if (!preset.isBundled) return false
        return runCatching {
            val entries = context.assets.list("edge_asr/${preset.dirName}")?.toSet() ?: emptySet()
            MODEL_FILE_NAME in entries && TOKENS_FILE_NAME in entries
        }.getOrDefault(false)
    }

    fun ensureBundledModelExtracted(
        context: Context,
        preset: EdgeAsrModelPreset = EdgeAsrModelPreset.PARAFORMER_ZH_SMALL
    ): Boolean {
        if (!preset.isBundled) return false
        val dir = modelDir(context, preset)
        val modelDest = File(dir, MODEL_FILE_NAME)
        val tokensDest = File(dir, TOKENS_FILE_NAME)
        if (modelDest.exists() &&
            modelDest.length() >= MIN_VALID_MODEL_BYTES &&
            tokensDest.exists() &&
            tokensDest.length() >= MIN_VALID_TOKENS_BYTES
        ) {
            return true
        }
        synchronized(extractLock) {
            if (modelDest.exists() &&
                modelDest.length() >= MIN_VALID_MODEL_BYTES &&
                tokensDest.exists() &&
                tokensDest.length() >= MIN_VALID_TOKENS_BYTES
            ) {
                return true
            }
            if (!hasBundledAssets(context, preset)) return false
            return runCatching {
                if (!dir.exists()) dir.mkdirs()
                copyAssetAtomically(
                    context = context,
                    assetPath = "edge_asr/${preset.dirName}/$TOKENS_FILE_NAME",
                    destFile = tokensDest,
                    minBytes = MIN_VALID_TOKENS_BYTES
                )
                copyAssetAtomically(
                    context = context,
                    assetPath = "edge_asr/${preset.dirName}/$MODEL_FILE_NAME",
                    destFile = modelDest,
                    minBytes = MIN_VALID_MODEL_BYTES
                )
                true
            }.getOrDefault(false)
        }
    }

    private fun copyAssetAtomically(
        context: Context,
        assetPath: String,
        destFile: File,
        minBytes: Long
    ) {
        val partFile = File(destFile.parentFile, "${destFile.name}.part")
        if (partFile.exists()) partFile.delete()
        context.assets.open(assetPath).use { input ->
            FileOutputStream(partFile).use { output ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    output.write(buf, 0, n)
                }
            }
        }
        if (partFile.length() < minBytes) {
            partFile.delete()
            throw IllegalStateException("Bundled asset incomplete: $assetPath")
        }
        if (destFile.exists()) destFile.delete()
        if (!partFile.renameTo(destFile)) {
            partFile.copyTo(destFile, overwrite = true)
            partFile.delete()
        }
    }

    fun isModelAvailableFast(
        context: Context,
        preset: EdgeAsrModelPreset = EdgeAsrModelPreset.PARAFORMER_ZH_SMALL
    ): Boolean {
        val dir = modelDir(context, preset)
        val modelFile = File(dir, MODEL_FILE_NAME)
        val tokensFile = File(dir, TOKENS_FILE_NAME)
        val readyOnDisk = modelFile.exists() &&
            modelFile.length() >= MIN_VALID_MODEL_BYTES &&
            tokensFile.exists() &&
            tokensFile.length() >= MIN_VALID_TOKENS_BYTES
        if (readyOnDisk) return true
        return hasBundledAssets(context, preset)
    }

    fun isAnyModelAvailableFast(context: Context): Boolean {
        return EdgeAsrModelPreset.entries.any { isModelAvailableFast(context, it) }
    }

    fun isModelInstalled(context: Context, preset: EdgeAsrModelPreset): Boolean {
        val dir = modelDir(context, preset)
        val modelFile = File(dir, MODEL_FILE_NAME)
        val tokensFile = File(dir, TOKENS_FILE_NAME)
        val readyOnDisk = modelFile.exists() &&
            modelFile.length() >= MIN_VALID_MODEL_BYTES &&
            tokensFile.exists() &&
            tokensFile.length() >= MIN_VALID_TOKENS_BYTES
        if (readyOnDisk) return true
        return if (preset.isBundled) ensureBundledModelExtracted(context, preset) else false
    }

    fun getInstalledModel(
        context: Context,
        preferred: EdgeAsrModelPreset? = null
    ): InstalledEdgeAsrModel? {
        ensureBundledModelExtracted(context, EdgeAsrModelPreset.PARAFORMER_ZH_SMALL)
        val order = buildList {
            if (preferred != null) add(preferred)
            if (EdgeAsrModelPreset.SENSE_VOICE_SMALL != preferred) add(EdgeAsrModelPreset.SENSE_VOICE_SMALL)
            if (EdgeAsrModelPreset.PARAFORMER_ZH_SMALL != preferred) add(EdgeAsrModelPreset.PARAFORMER_ZH_SMALL)
        }
        for (preset in order) {
            if (isModelInstalled(context, preset)) {
                val dir = modelDir(context, preset)
                return InstalledEdgeAsrModel(
                    preset = preset,
                    modelFile = File(dir, MODEL_FILE_NAME),
                    tokensFile = File(dir, TOKENS_FILE_NAME)
                )
            }
        }
        return null
    }

    fun deleteModel(context: Context, preset: EdgeAsrModelPreset): Boolean {
        val dir = modelDir(context, preset)
        return if (dir.exists()) dir.deleteRecursively() else true
    }

    fun downloadModel(
        context: Context,
        preset: EdgeAsrModelPreset,
        onProgress: (EdgeAsrDownloadProgress) -> Unit
    ): Result<InstalledEdgeAsrModel> {
        val dir = modelDir(context, preset).apply { if (!exists()) mkdirs() }
        val tokensDest = File(dir, TOKENS_FILE_NAME)
        val modelDest = File(dir, MODEL_FILE_NAME)

        onProgress(
            EdgeAsrDownloadProgress(
                preset = preset,
                percent = 0,
                downloadedMb = 0f,
                totalMb = preset.approxSizeMb.toFloat(),
                stageLabel = "词表 tokens.txt"
            )
        )

        val tokensRes = downloadWithFallback(
            urls = preset.tokensUrls,
            destFile = tokensDest,
            minExpectedBytes = MIN_VALID_TOKENS_BYTES
        ) { downloaded, total ->
            val pct = if (total > 0L) ((downloaded * 4L) / total).toInt().coerceIn(0, 4) else 1
            onProgress(
                EdgeAsrDownloadProgress(
                    preset = preset,
                    percent = pct,
                    downloadedMb = downloaded / (1024f * 1024f),
                    totalMb = preset.approxSizeMb.toFloat(),
                    stageLabel = "词表 tokens.txt"
                )
            )
        }
        if (tokensRes.isFailure) {
            return Result.failure(tokensRes.exceptionOrNull() ?: IllegalStateException("词表下载失败"))
        }

        val modelRes = downloadWithFallback(
            urls = preset.modelUrls,
            destFile = modelDest,
            minExpectedBytes = MIN_VALID_MODEL_BYTES
        ) { downloaded, total ->
            val effectiveTotal = if (total > 0L) total else preset.approxSizeMb.toLong() * 1024L * 1024L
            val pct = (5 + ((downloaded * 95L) / effectiveTotal.coerceAtLeast(1L))).toInt().coerceIn(5, 99)
            onProgress(
                EdgeAsrDownloadProgress(
                    preset = preset,
                    percent = pct,
                    downloadedMb = downloaded / (1024f * 1024f),
                    totalMb = effectiveTotal / (1024f * 1024f),
                    stageLabel = "${preset.displayName} 权重"
                )
            )
        }
        if (modelRes.isFailure) {
            return Result.failure(modelRes.exceptionOrNull() ?: IllegalStateException("模型权重下载失败"))
        }

        onProgress(
            EdgeAsrDownloadProgress(
                preset = preset,
                percent = 100,
                downloadedMb = modelDest.length() / (1024f * 1024f),
                totalMb = modelDest.length() / (1024f * 1024f),
                stageLabel = "校验完成"
            )
        )
        return Result.success(
            InstalledEdgeAsrModel(
                preset = preset,
                modelFile = modelDest,
                tokensFile = tokensDest
            )
        )
    }

    private fun downloadWithFallback(
        urls: List<String>,
        destFile: File,
        minExpectedBytes: Long,
        onBytes: (downloaded: Long, total: Long) -> Unit
    ): Result<File> {
        val errors = mutableListOf<String>()
        for (url in urls) {
            val res = downloadSingleFollowingRedirects(url, destFile, minExpectedBytes, onBytes)
            if (res.isSuccess) return res
            errors.add("${URL(url).host}: ${res.exceptionOrNull()?.message ?: "未知错误"}")
        }
        return Result.failure(IllegalStateException(errors.joinToString("；")))
    }

    private fun downloadSingleFollowingRedirects(
        initialUrl: String,
        destFile: File,
        minExpectedBytes: Long,
        onBytes: (downloaded: Long, total: Long) -> Unit
    ): Result<File> {
        destFile.parentFile?.let { if (!it.exists()) it.mkdirs() }
        val partFile = File(destFile.parentFile, "${destFile.name}.part")
        if (partFile.exists()) partFile.delete()

        var currentUrl = initialUrl
        var finalConn: HttpURLConnection? = null
        return try {
            for (hop in 0 until 6) {
                val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    instanceFollowRedirects = false
                    connectTimeout = 20_000
                    readTimeout = 60_000
                    setRequestProperty("User-Agent", "CueLens-Android/0.6.5")
                }
                val code = conn.responseCode
                if (code in listOf(301, 302, 303, 307, 308)) {
                    val location = conn.getHeaderField("Location").orEmpty()
                    conn.disconnect()
                    if (location.isBlank()) {
                        return Result.failure(IllegalStateException("HTTP $code 重定向缺少 Location"))
                    }
                    currentUrl = URL(URL(currentUrl), location).toString()
                    continue
                }
                finalConn = conn
                break
            }

            val conn = finalConn ?: return Result.failure(IllegalStateException("重定向超过最大跳数"))
            val code = conn.responseCode
            if (code !in 200..299) {
                return Result.failure(IllegalStateException("HTTP $code"))
            }

            val totalBytes = conn.contentLengthLong
            val buffer = ByteArray(32 * 1024)
            var downloaded = 0L
            var lastNotifyMs = 0L

            BufferedInputStream(conn.inputStream).use { input ->
                FileOutputStream(partFile).use { output ->
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        output.write(buffer, 0, read)
                        downloaded += read
                        val now = System.currentTimeMillis()
                        if (now - lastNotifyMs >= 160L || (totalBytes > 0 && downloaded >= totalBytes)) {
                            lastNotifyMs = now
                            onBytes(downloaded, totalBytes)
                        }
                    }
                }
            }

            if (downloaded < minExpectedBytes) {
                partFile.delete()
                return Result.failure(IllegalStateException("文件不完整(${downloaded}B < ${minExpectedBytes}B)"))
            }
            if (destFile.exists()) destFile.delete()
            if (!partFile.renameTo(destFile)) {
                partFile.copyTo(destFile, overwrite = true)
                partFile.delete()
            }
            Result.success(destFile)
        } catch (e: Exception) {
            partFile.delete()
            Result.failure(e)
        } finally {
            finalConn?.disconnect()
        }
    }
}
