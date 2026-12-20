package com.cuelens.app.edge.narrative

import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.Locale

/** 预设模型的本地状态（不做哈希校验的快速判定；需要哈希时调用 [EdgeNarrativeModelStore.verify]）。 */
enum class EdgeNarrativeModelState(val label: String) {
    NOT_INSTALLED("未下载"),
    READY("已就绪（SHA-256 已校验）"),
    NEEDS_VERIFY("文件存在 · 待校验"),
    CORRUPT("文件损坏 / 校验失败")
}

data class EdgeNarrativeModelStatus(
    val preset: EdgeNarrativeModelPreset,
    val state: EdgeNarrativeModelState,
    val file: File,
    val actualBytes: Long,
    val detail: String
)

enum class EdgeNarrativeCustomModelState(val label: String) {
    READY("已导入 · 已校验"),
    CORRUPT("导入记录损坏")
}

data class EdgeNarrativeCustomModel(
    val displayName: String,
    val originalName: String,
    val file: File,
    val bytes: Long,
    val sha256: String,
    val importedAt: Long,
    val state: EdgeNarrativeCustomModelState,
    val detail: String
)

/** 已通过校验、可供（未来接入的）推理运行时加载的端侧叙事模型。 */
data class InstalledEdgeNarrativeModel(
    val modelId: String,
    val displayName: String,
    val preset: EdgeNarrativeModelPreset?,
    val file: File,
    val bytes: Long,
    val sha256: String,
    val isCustom: Boolean,
    val licenseName: String
)

/**
 * 端侧叙事小模型的本地仓库（纯 Kotlin / java.io + org.json，可直接 JVM 单测）：
 * - 预设模型目录：`<root>/<preset.id>/<preset.fileName>`，同目录 `manifest.json` 记录大小与 SHA-256；
 * - 自定义导入目录：`<root>/custom/model.gguf` + `manifest.json`；
 * - 快速状态只看存在性 + 字节数 + 校验清单（避免每次编排都对 1GB 文件做哈希）；
 * - `verify()` 重新流式计算 SHA-256 并刷新清单；下载 / 导入在提交时都会强制做一次 SHA-256；
 * - 删除模型 = 递归删除目录；全部清除（LocalDataWiper 清理 filesDir 子项）时一并删除。
 */
class EdgeNarrativeModelStore(
    private val rootDir: File,
    /** 自定义导入体积下限/上限（默认取目录常量 200MB–2200MB；单测可缩小以便用小文件验证导入流程）。 */
    private val minCustomBytes: Long = EdgeNarrativeModelCatalog.MIN_CUSTOM_BYTES,
    private val maxCustomBytes: Long = EdgeNarrativeModelCatalog.MAX_CUSTOM_BYTES
) {

    fun presetDir(preset: EdgeNarrativeModelPreset): File = File(rootDir, preset.id)
    fun presetFile(preset: EdgeNarrativeModelPreset): File = File(presetDir(preset), preset.fileName)
    fun partFile(preset: EdgeNarrativeModelPreset): File = File(presetDir(preset), "${preset.fileName}.part")
    fun manifestFile(preset: EdgeNarrativeModelPreset): File = File(presetDir(preset), EdgeNarrativeModelCatalog.MANIFEST_NAME)

    // ------------------------------------------------------------------
    // 预设模型：状态 / 校验 / 提交 / 删除
    // ------------------------------------------------------------------

    fun status(preset: EdgeNarrativeModelPreset, verifyHash: Boolean = false): EdgeNarrativeModelStatus {
        val file = presetFile(preset)
        if (!file.exists()) {
            return EdgeNarrativeModelStatus(preset, EdgeNarrativeModelState.NOT_INSTALLED, file, 0L, "尚未下载或导入")
        }
        val actual = file.length()
        if (actual != preset.approxBytes) {
            return EdgeNarrativeModelStatus(
                preset, EdgeNarrativeModelState.CORRUPT, file, actual,
                "文件大小不符：实际 $actual B，期望 ${preset.approxBytes} B（${preset.approxMb}MB）"
            )
        }
        if (verifyHash) return verify(preset)
        val manifest = readJson(manifestFile(preset))
        val sha = manifest?.optString("sha256", "").orEmpty()
        val bytes = manifest?.optLong("bytes", -1L) ?: -1L
        val fileName = manifest?.optString("fileName", "").orEmpty()
        val kind = manifest?.optString("kind", "").orEmpty()
        return if (manifest != null && kind == "preset" && sha == preset.sha256 && bytes == actual && fileName == preset.fileName) {
            EdgeNarrativeModelStatus(preset, EdgeNarrativeModelState.READY, file, actual, "已就绪（SHA-256 与大小匹配上游校验值）")
        } else {
            EdgeNarrativeModelStatus(
                preset, EdgeNarrativeModelState.NEEDS_VERIFY, file, actual,
                "文件存在且大小正确，但缺少校验记录或记录不匹配，请点击「校验」重新计算 SHA-256"
            )
        }
    }

    /** 重新计算 SHA-256；通过则写入/刷新校验清单，不通过标记 [EdgeNarrativeModelState.CORRUPT]。 */
    fun verify(preset: EdgeNarrativeModelPreset): EdgeNarrativeModelStatus {
        val file = presetFile(preset)
        if (!file.exists()) {
            return EdgeNarrativeModelStatus(preset, EdgeNarrativeModelState.NOT_INSTALLED, file, 0L, "尚未下载或导入")
        }
        val actual = file.length()
        if (actual != preset.approxBytes) {
            return EdgeNarrativeModelStatus(
                preset, EdgeNarrativeModelState.CORRUPT, file, actual,
                "文件大小不符：实际 $actual B，期望 ${preset.approxBytes} B（${preset.approxMb}MB）"
            )
        }
        val sha = sha256Hex(file) ?: return EdgeNarrativeModelStatus(
            preset, EdgeNarrativeModelState.CORRUPT, file, actual, "读取文件失败，无法校验 SHA-256"
        )
        if (!sha.equals(preset.sha256, ignoreCase = true)) {
            return EdgeNarrativeModelStatus(
                preset, EdgeNarrativeModelState.CORRUPT, file, actual,
                "SHA-256 不匹配：实际 ${sha.take(16)}…，期望 ${preset.sha256.take(16)}…（文件可能损坏或被替换）"
            )
        }
        runCatching {
            val dir = presetDir(preset).apply { if (!exists()) mkdirs() }
            val manifest = JSONObject()
                .put("schema", 1)
                .put("kind", "preset")
                .put("modelId", preset.id)
                .put("fileName", preset.fileName)
                .put("bytes", actual)
                .put("sha256", preset.sha256)
                .put("license", preset.licenseName)
                .put("verifiedAt", System.currentTimeMillis())
            writeJsonAtomic(File(dir, EdgeNarrativeModelCatalog.MANIFEST_NAME), manifest)
        }
        return EdgeNarrativeModelStatus(preset, EdgeNarrativeModelState.READY, file, actual, "已就绪（SHA-256 与大小匹配上游校验值）")
    }

    /** 提交已下载完成的 `.part` 文件：移动到正式文件并强制校验大小与 SHA-256。 */
    fun commitDownloadedPart(preset: EdgeNarrativeModelPreset): EdgeNarrativeModelStatus {
        val part = partFile(preset)
        val target = presetFile(preset)
        if (!part.exists()) {
            return EdgeNarrativeModelStatus(preset, EdgeNarrativeModelState.NOT_INSTALLED, target, 0L, "未找到下载临时文件")
        }
        val partLen = part.length()
        if (partLen != preset.approxBytes) {
            part.delete()
            return EdgeNarrativeModelStatus(
                preset, EdgeNarrativeModelState.CORRUPT, target, 0L,
                "下载文件不完整：实际 $partLen B，期望 ${preset.approxBytes} B（已删除临时文件）"
            )
        }
        moveReplacing(part, target)
        return verify(preset)
    }

    fun deletePreset(preset: EdgeNarrativeModelPreset): Boolean {
        val dir = presetDir(preset)
        return if (!dir.exists()) true else runCatching { dir.deleteRecursively() && !dir.exists() }.getOrDefault(false)
    }

    fun installedPreset(preset: EdgeNarrativeModelPreset): InstalledEdgeNarrativeModel? {
        if (status(preset).state != EdgeNarrativeModelState.READY) return null
        return InstalledEdgeNarrativeModel(
            modelId = preset.id,
            displayName = preset.displayName,
            preset = preset,
            file = presetFile(preset),
            bytes = preset.approxBytes,
            sha256 = preset.sha256,
            isCustom = false,
            licenseName = preset.licenseName
        )
    }

    // ------------------------------------------------------------------
    // 自定义导入（0.5B–1.5B 级 GGUF）
    // ------------------------------------------------------------------

    fun customDir(): File = File(rootDir, EdgeNarrativeModelCatalog.CUSTOM_DIR_NAME)
    fun customStoredFile(): File = File(customDir(), EdgeNarrativeModelCatalog.CUSTOM_STORED_FILE_NAME)
    fun customPartFile(): File = File(customDir(), "import.part")
    fun customManifestFile(): File = File(customDir(), EdgeNarrativeModelCatalog.MANIFEST_NAME)

    /** 导入前的统一校验（扩展名 + 体积 + GGUF 魔数）；返回 null 表示通过。 */
    fun validateCustomCandidate(fileName: String, file: File): String? {
        EdgeNarrativeModelCatalog.validateCustomFileName(fileName)?.let { return it }
        if (!file.exists() || !file.isFile) return "选择的文件不存在或不可读"
        validateCustomSize(file.length())?.let { return it }
        val magic = readMagic(file) ?: return "无法读取文件头"
        if (!EdgeNarrativeModelCatalog.hasGgufMagic(magic)) return "文件头不是 GGUF 魔数（可能不是 GGUF 模型或已损坏）"
        return null
    }

    private fun validateCustomSize(bytes: Long): String? {
        if (bytes < minCustomBytes) {
            return "文件过小（${EdgeNarrativeModelCatalog.formatMb(bytes)}MB）：需为 0.5B–1.5B 级 GGUF 量化模型（至少 ${minCustomBytes / (1024 * 1024)}MB）"
        }
        if (bytes > maxCustomBytes) {
            return "文件过大（${EdgeNarrativeModelCatalog.formatMb(bytes)}MB）：仅支持 0.5B–1.5B 级量化模型（不超过 ${maxCustomBytes / (1024 * 1024)}MB）"
        }
        return null
    }

    /** 从本地文件导入自定义 GGUF（先复制为 `.part`，再提交校验）。 */
    fun importCustomFromFile(
        source: File,
        originalName: String = source.name,
        displayName: String? = null
    ): Result<InstalledEdgeNarrativeModel> {
        validateCustomCandidate(originalName, source)?.let { return Result.failure(IllegalArgumentException(it)) }
        return runCatching {
            val dir = customDir().apply { if (!exists()) mkdirs() }
            val part = File(dir, "import.part")
            if (part.exists()) part.delete()
            source.inputStream().use { input ->
                FileOutputStream(part).use { output ->
                    val buf = ByteArray(256 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        output.write(buf, 0, n)
                    }
                }
            }
            commitCustomPart(part, originalName, displayName).getOrThrow()
        }
    }

    /**
     * 提交自定义导入的 `.part` 文件（下载/复制完成后调用）：校验 GGUF 魔数、体积、计算 SHA-256，写入清单。
     */
    fun commitCustomPart(
        part: File,
        originalName: String,
        displayName: String? = null
    ): Result<InstalledEdgeNarrativeModel> {
        if (!part.exists()) return Result.failure(IllegalArgumentException("未找到导入临时文件"))
        val cleanOriginal = sanitizeName(originalName).ifEmpty { "custom.gguf" }
        EdgeNarrativeModelCatalog.validateCustomFileName(cleanOriginal)?.let { return Result.failure(IllegalArgumentException(it)) }
        val bytes = part.length()
        validateCustomSize(bytes)?.let { return Result.failure(IllegalArgumentException(it)) }
        val magic = readMagic(part) ?: return Result.failure(IllegalArgumentException("无法读取导入文件头"))
        if (!EdgeNarrativeModelCatalog.hasGgufMagic(magic)) {
            return Result.failure(IllegalArgumentException("文件头不是 GGUF 魔数，无法导入"))
        }
        val sha = sha256Hex(part) ?: return Result.failure(IllegalStateException("计算 SHA-256 失败"))
        val dir = customDir().apply { if (!exists()) mkdirs() }
        val target = customStoredFile()
        moveReplacing(part, target)
        val shown = sanitizeName(displayName.orEmpty()).ifEmpty { cleanOriginal.removeSuffix(".gguf").ifEmpty { "自定义 GGUF 模型" } }.take(40)
        val now = System.currentTimeMillis()
        val manifest = JSONObject()
            .put("schema", 1)
            .put("kind", "custom")
            .put("displayName", shown)
            .put("originalName", cleanOriginal)
            .put("storedName", EdgeNarrativeModelCatalog.CUSTOM_STORED_FILE_NAME)
            .put("bytes", bytes)
            .put("sha256", sha)
            .put("importedAt", now)
        writeJsonAtomic(customManifestFile(), manifest)
        return Result.success(
            InstalledEdgeNarrativeModel(
                modelId = EdgeNarrativeModelCatalog.CUSTOM_MODEL_ID,
                displayName = shown,
                preset = null,
                file = target,
                bytes = bytes,
                sha256 = sha,
                isCustom = true,
                licenseName = "由用户自行导入（许可由模型来源决定）"
            )
        )
    }

    fun customStatus(): EdgeNarrativeCustomModel? {
        val manifest = readJson(customManifestFile())
        val stored = customStoredFile()
        if (manifest == null) {
            return if (stored.exists()) {
                EdgeNarrativeCustomModel(
                    displayName = "自定义 GGUF 模型",
                    originalName = "",
                    file = stored,
                    bytes = stored.length(),
                    sha256 = "",
                    importedAt = 0L,
                    state = EdgeNarrativeCustomModelState.CORRUPT,
                    detail = "缺少导入清单，请删除后重新导入"
                )
            } else {
                null
            }
        }
        val shown = manifest.optString("displayName", "自定义 GGUF 模型").ifBlank { "自定义 GGUF 模型" }
        val original = manifest.optString("originalName", "")
        val bytes = manifest.optLong("bytes", -1L)
        val sha = manifest.optString("sha256", "")
        val importedAt = manifest.optLong("importedAt", 0L)
        if (!stored.exists()) {
            return EdgeNarrativeCustomModel(shown, original, stored, 0L, sha, importedAt, EdgeNarrativeCustomModelState.CORRUPT, "模型文件缺失，请删除记录后重新导入")
        }
        if (stored.length() != bytes || sha.length != 64) {
            return EdgeNarrativeCustomModel(shown, original, stored, stored.length(), sha, importedAt, EdgeNarrativeCustomModelState.CORRUPT, "文件大小与导入清单不符，请删除后重新导入")
        }
        return EdgeNarrativeCustomModel(shown, original, stored, bytes, sha, importedAt, EdgeNarrativeCustomModelState.READY, "已导入并校验（SHA-256 ${sha.take(16)}…）")
    }

    fun installedCustomModel(): InstalledEdgeNarrativeModel? {
        val c = customStatus() ?: return null
        if (c.state != EdgeNarrativeCustomModelState.READY) return null
        return InstalledEdgeNarrativeModel(
            modelId = EdgeNarrativeModelCatalog.CUSTOM_MODEL_ID,
            displayName = c.displayName,
            preset = null,
            file = c.file,
            bytes = c.bytes,
            sha256 = c.sha256,
            isCustom = true,
            licenseName = "由用户自行导入（许可由模型来源决定）"
        )
    }

    fun deleteCustom(): Boolean {
        val dir = customDir()
        return if (!dir.exists()) true else runCatching { dir.deleteRecursively() && !dir.exists() }.getOrDefault(false)
    }

    // ------------------------------------------------------------------
    // 汇总
    // ------------------------------------------------------------------

    fun listStatuses(verifyHash: Boolean = false): List<EdgeNarrativeModelStatus> =
        EdgeNarrativeModelPreset.entries.map { status(it, verifyHash) }

    /** 优先返回已校验通过的 0.5B 预设，其次 1.5B，最后自定义导入。 */
    fun firstReadyModel(): InstalledEdgeNarrativeModel? {
        EdgeNarrativeModelPreset.entries.forEach { preset ->
            installedPreset(preset)?.let { return it }
        }
        return installedCustomModel()
    }

    fun totalBytes(): Long {
        if (!rootDir.exists()) return 0L
        var total = 0L
        rootDir.walkTopDown().forEach { f -> if (f.isFile) total += f.length() }
        return total
    }

    companion object {
        private fun sanitizeName(raw: String): String =
            raw.trim().replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_").take(80)

        private fun readMagic(file: File): ByteArray? = runCatching {
            FileInputStream(file).use { input ->
                val buf = ByteArray(4)
                var read = 0
                while (read < 4) {
                    val n = input.read(buf, read, 4 - read)
                    if (n <= 0) break
                    read += n
                }
                if (read < 4) null else buf
            }
        }.getOrNull()

        fun sha256Hex(bytes: ByteArray): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
            return digest.joinToString("") { String.format(Locale.US, "%02x", it) }
        }

        fun sha256Hex(file: File): String? = runCatching {
            val digest = MessageDigest.getInstance("SHA-256")
            FileInputStream(file).use { input ->
                val buf = ByteArray(1024 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    digest.update(buf, 0, n)
                }
            }
            digest.digest().joinToString("") { String.format(Locale.US, "%02x", it) }
        }.getOrNull()

        private fun readJson(file: File): JSONObject? = runCatching {
            if (!file.exists()) null else JSONObject(file.readText(Charsets.UTF_8))
        }.getOrNull()

        private fun writeJsonAtomic(target: File, json: JSONObject) {
            target.parentFile?.let { if (!it.exists()) it.mkdirs() }
            val tmp = File(target.parentFile, "${target.name}.tmp")
            tmp.writeText(json.toString(), Charsets.UTF_8)
            moveReplacing(tmp, target)
        }

        private fun moveReplacing(source: File, target: File) {
            target.parentFile?.let { if (!it.exists()) it.mkdirs() }
            if (target.exists()) target.delete()
            val moved = runCatching {
                java.nio.file.Files.move(
                    source.toPath(), target.toPath(),
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                    java.nio.file.StandardCopyOption.ATOMIC_MOVE
                )
                true
            }.getOrDefault(false)
            if (!moved) {
                runCatching {
                    java.nio.file.Files.move(
                        source.toPath(), target.toPath(),
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING
                    )
                }.getOrElse {
                    source.copyTo(target, overwrite = true)
                    source.delete()
                }
            }
        }
    }
}
