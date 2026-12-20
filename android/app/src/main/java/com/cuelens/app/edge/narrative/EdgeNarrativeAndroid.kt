package com.cuelens.app.edge.narrative

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.cuelens.app.model.VlmConfig
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * Android 侧端侧叙事小模型装配入口：
 * - 模型仓库固定在应用私有目录 `filesDir/edge_narrative_models/`（随「隐私与数据管理 → 全部清除」一并删除）；
 * - 默认注入 [UnavailableEdgeNarrativeRunner]（当前构建未集成端侧 GGUF 推理运行时），
 *   因此无论是否下载/导入模型，[provider] 都会如实报告未启用并回退端侧规则；
 * - 未来接入真实推理运行时后，只需把自定义 [EdgeNarrativeModelRunner] 传入 [provider]（或替换 [runtimeRunner]），
 *   其余模型管理、提示词、协议校验、回退与界面标注均为现成链路。
 */
object EdgeNarrativeAndroid {

    fun store(context: Context): EdgeNarrativeModelStore =
        EdgeNarrativeModelStore(File(context.applicationContext.filesDir, EdgeNarrativeModelCatalog.MODEL_DIR_NAME))

    /** 端侧推理运行时注入点；当前构建如实返回不可用占位。 */
    fun runtimeRunner(): EdgeNarrativeModelRunner = UnavailableEdgeNarrativeRunner(EdgeNarrativeCapabilityProbe.RUNTIME_UNAVAILABLE_REASON)

    fun provider(
        context: Context,
        config: VlmConfig,
        runner: EdgeNarrativeModelRunner = runtimeRunner()
    ): EdgeNarrativeProvider {
        val ready = store(context).firstReadyModel()
        return EdgeSlmNarrativeProvider(
            runner = runner,
            model = ready,
            enabled = config.edgeNarrativeModelEnabled,
            providerId = "edge-slm-android"
        )
    }
}

data class EdgeNarrativeDownloadProgress(
    val preset: EdgeNarrativeModelPreset,
    val percent: Int,
    val downloadedMb: Float,
    val totalMb: Float,
    val stageLabel: String
)

/**
 * 端侧叙事小模型下载 / 导入 / 校验 / 删除的 Android 管理器：全部网络访问仅限用户主动点击后的 GET 下载，
 * 下载完成与导入完成都会强制做一次 SHA-256 校验，校验记录写入模型目录 manifest.json。
 */
object EdgeNarrativeModelManager {

    fun store(context: Context): EdgeNarrativeModelStore = EdgeNarrativeAndroid.store(context)

    fun status(context: Context, preset: EdgeNarrativeModelPreset, verifyHash: Boolean = false): EdgeNarrativeModelStatus =
        store(context).status(preset, verifyHash)

    fun verify(context: Context, preset: EdgeNarrativeModelPreset): EdgeNarrativeModelStatus =
        store(context).verify(preset)

    fun delete(context: Context, preset: EdgeNarrativeModelPreset): Boolean =
        store(context).deletePreset(preset)

    fun customStatus(context: Context): EdgeNarrativeCustomModel? = store(context).customStatus()

    fun deleteCustom(context: Context): Boolean = store(context).deleteCustom()

    fun downloadModel(
        context: Context,
        preset: EdgeNarrativeModelPreset,
        onProgress: (EdgeNarrativeDownloadProgress) -> Unit
    ): Result<InstalledEdgeNarrativeModel> {
        val store = store(context)
        val dest = store.presetFile(preset)
        dest.parentFile?.let { if (!it.exists()) it.mkdirs() }
        val errors = mutableListOf<String>()
        for (url in preset.downloadUrls) {
            onProgress(
                EdgeNarrativeDownloadProgress(
                    preset = preset,
                    percent = 0,
                    downloadedMb = 0f,
                    totalMb = preset.approxBytes / 1_048_576f,
                    stageLabel = "连接 ${URL(url).host}"
                )
            )
            val res = downloadSingle(url, store, preset, onProgress)
            if (res.isSuccess) {
                val committed = store.commitDownloadedPart(preset)
                if (committed.state == EdgeNarrativeModelState.READY) {
                    val installed = store.installedPreset(preset)
                    if (installed != null) {
                        onProgress(
                            EdgeNarrativeDownloadProgress(
                                preset = preset,
                                percent = 100,
                                downloadedMb = preset.approxBytes / 1_048_576f,
                                totalMb = preset.approxBytes / 1_048_576f,
                                stageLabel = "SHA-256 校验通过"
                            )
                        )
                        return Result.success(installed)
                    }
                }
                return Result.failure(IllegalStateException("模型校验失败：${committed.detail}"))
            }
            errors += "${URL(url).host}: ${res.exceptionOrNull()?.message ?: "下载失败"}"
        }
        store.partFile(preset).delete()
        return Result.failure(IllegalStateException(errors.joinToString("；").ifBlank { "模型下载失败" }))
    }

    private fun downloadSingle(
        initialUrl: String,
        store: EdgeNarrativeModelStore,
        preset: EdgeNarrativeModelPreset,
        onProgress: (EdgeNarrativeDownloadProgress) -> Unit
    ): Result<File> {
        val part = store.partFile(preset)
        if (part.exists()) part.delete()
        part.parentFile?.let { if (!it.exists()) it.mkdirs() }
        var currentUrl = initialUrl
        var finalConn: HttpURLConnection? = null
        return try {
            for (hop in 0 until 6) {
                val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    instanceFollowRedirects = false
                    connectTimeout = 20_000
                    readTimeout = 60_000
                    setRequestProperty("User-Agent", "CueLens-Android/0.11")
                }
                val code = conn.responseCode
                if (code in listOf(301, 302, 303, 307, 308)) {
                    val location = conn.getHeaderField("Location").orEmpty()
                    conn.disconnect()
                    if (location.isBlank()) return Result.failure(IllegalStateException("HTTP $code 重定向缺少 Location"))
                    currentUrl = URL(URL(currentUrl), location).toString()
                    continue
                }
                finalConn = conn
                break
            }
            val conn = finalConn ?: return Result.failure(IllegalStateException("重定向超过最大跳数"))
            val code = conn.responseCode
            if (code !in 200..299) return Result.failure(IllegalStateException("HTTP $code"))
            val totalBytes = conn.contentLengthLong.takeIf { it > 0L } ?: preset.approxBytes
            val buffer = ByteArray(64 * 1024)
            var downloaded = 0L
            var lastNotifyMs = 0L
            BufferedInputStream(conn.inputStream).use { input ->
                FileOutputStream(part).use { output ->
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        output.write(buffer, 0, read)
                        downloaded += read
                        if (downloaded > preset.approxBytes + 1_048_576L) {
                            throw IllegalStateException("下载内容超过预期大小")
                        }
                        val now = System.currentTimeMillis()
                        if (now - lastNotifyMs >= 160L) {
                            lastNotifyMs = now
                            val pct = ((downloaded * 100L) / totalBytes.coerceAtLeast(1L)).toInt().coerceIn(0, 99)
                            onProgress(
                                EdgeNarrativeDownloadProgress(
                                    preset = preset,
                                    percent = pct,
                                    downloadedMb = downloaded / 1_048_576f,
                                    totalMb = totalBytes / 1_048_576f,
                                    stageLabel = "${preset.displayName} 权重"
                                )
                            )
                        }
                    }
                }
            }
            if (downloaded != preset.approxBytes) {
                part.delete()
                return Result.failure(IllegalStateException("下载不完整：$downloaded B / ${preset.approxBytes} B"))
            }
            Result.success(part)
        } catch (e: Exception) {
            part.delete()
            Result.failure(e)
        } finally {
            finalConn?.disconnect()
        }
    }

    /**
     * 从系统文件选择器导入本地 GGUF（0.5B–1.5B 级量化模型，约 0.2–2.2GB）：
     * 校验扩展名 / GGUF 魔数 / 体积后复制进应用私有目录并计算 SHA-256、写入导入清单。
     */
    fun importFromUri(
        context: Context,
        uri: Uri,
        displayName: String? = null
    ): Result<InstalledEdgeNarrativeModel> {
        val app = context.applicationContext
        val store = store(app)
        val originalName = queryDisplayName(app, uri) ?: "custom.gguf"
        EdgeNarrativeModelCatalog.validateCustomFileName(originalName)?.let { return Result.failure(IllegalArgumentException(it)) }
        return runCatching {
            val dir = store.customDir().apply { if (!exists()) mkdirs() }
            val part = File(dir, "import.part")
            if (part.exists()) part.delete()
            val resolver = app.contentResolver
            val total = resolver.openInputStream(uri)?.use { rawInput ->
                BufferedInputStream(rawInput).use { input ->
                    FileOutputStream(part).use { output ->
                        val buf = ByteArray(256 * 1024)
                        var written = 0L
                        var headerChecked = false
                        while (true) {
                            val n = input.read(buf)
                            if (n <= 0) break
                            if (!headerChecked) {
                                headerChecked = true
                                if (n < 4 || !EdgeNarrativeModelCatalog.hasGgufMagic(buf.copyOfRange(0, 4))) {
                                    throw IllegalArgumentException("文件头不是 GGUF 魔数，无法导入")
                                }
                            }
                            written += n
                            if (written > EdgeNarrativeModelCatalog.MAX_CUSTOM_BYTES) {
                                throw IllegalArgumentException("文件超过大小上限（${EdgeNarrativeModelCatalog.MAX_CUSTOM_BYTES / 1_048_576}MB）")
                            }
                            output.write(buf, 0, n)
                        }
                        written
                    }
                }
            } ?: throw IllegalArgumentException("无法读取所选文件")
            store.commitCustomPart(part, originalName, displayName).getOrThrow()
        }.onFailure {
            runCatching { File(store.customDir(), "import.part").delete() }
        }
    }

    private fun queryDisplayName(context: Context, uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) cursor.getString(idx) else null
            } else {
                null
            }
        }
    }.getOrNull()?.takeIf { it.isNotBlank() } ?: uri.lastPathSegment?.substringAfterLast('/')
}
