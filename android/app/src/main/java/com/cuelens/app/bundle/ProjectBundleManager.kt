package com.cuelens.app.bundle

import android.content.Context
import android.net.Uri
import android.os.Environment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * `.cuelens.zip` 便携工程包本地导入导出管理器（SHA-256 完整性校验 + Zip Slip 路径防护）。
 */
object ProjectBundleManager {

    suspend fun exportBundle(
        context: Context,
        snapshot: ProjectBundleSnapshot,
        includeMedia: Boolean = true
    ): BundleExportResult = withContext(Dispatchers.IO) {
        val safeTitle = snapshot.project.title
            .replace(Regex("[^\\w\\u4e00-\\u9fa5-]"), "_")
            .take(28)
            .ifBlank { "project" }
        val exportDir = File(
            context.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS) ?: context.filesDir,
            "CueLens/bundles"
        ).apply { mkdirs() }
        val outFile = File(exportDir, "${safeTitle}_${System.currentTimeMillis()}.cuelens.zip")

        val dataBytes = ProjectBundleCodec.encodeSnapshot(snapshot).toByteArray(Charsets.UTF_8)
        val dataSha = ProjectBundleCodec.sha256Hex(dataBytes)
        var includedMedia = 0

        ZipOutputStream(FileOutputStream(outFile)).use { zos ->
            // Write data.json
            zos.putNextEntry(ZipEntry(ProjectBundleCodec.DATA_ENTRY))
            zos.write(dataBytes)
            zos.closeEntry()

            // Optional local media files (thumbnails, voiceovers, custom BGM, clips)
            if (includeMedia) {
                val writtenNames = mutableSetOf<String>()
                val candidates = buildList {
                    if (snapshot.project.customBgmPath.isNotBlank()) add(snapshot.project.customBgmPath)
                    snapshot.clips.forEach { c ->
                        if (c.filePath.isNotBlank()) add(c.filePath)
                        if (c.thumbnailPath.isNotBlank()) add(c.thumbnailPath)
                        if (c.voiceoverPath.isNotBlank()) add(c.voiceoverPath)
                    }
                }
                for (path in candidates) {
                    val file = File(path)
                    if (!file.exists() || !file.isFile || file.length() <= 0L) continue
                    val rel = ProjectBundleCodec.toRelativeMediaName(path)
                    val entryName = "${ProjectBundleCodec.MEDIA_PREFIX}$rel"
                    if (!ProjectBundleCodec.isSafeZipEntryPath(entryName) || !writtenNames.add(entryName)) continue
                    zos.putNextEntry(ZipEntry(entryName))
                    FileInputStream(file).use { fis -> fis.copyTo(zos) }
                    zos.closeEntry()
                    includedMedia++
                }
            }

            val manifest = BundleManifest(
                exportedAtMs = System.currentTimeMillis(),
                projectTitle = snapshot.project.title,
                dataSha256 = dataSha,
                counts = ProjectBundleCodec.buildCounts(snapshot),
                includedMediaCount = includedMedia
            )
            zos.putNextEntry(ZipEntry(ProjectBundleCodec.MANIFEST_ENTRY))
            zos.write(ProjectBundleCodec.encodeManifest(manifest).toByteArray(Charsets.UTF_8))
            zos.closeEntry()

            BundleExportResult(
                filePath = outFile.absolutePath,
                byteSize = outFile.length(),
                manifest = manifest
            )
        }.let { result ->
            result.copy(byteSize = outFile.length())
        }
    }

    data class VerifiedBundlePayload(
        val manifest: BundleManifest,
        val snapshot: ProjectBundleSnapshot,
        val extractedMediaByName: Map<String, File>
    )

    /**
     * 解包并校验 SHA-256 与 Zip Slip；校验失败抛出 IllegalArgumentException。
     */
    suspend fun readAndVerifyBundle(
        context: Context,
        bundleUri: Uri
    ): VerifiedBundlePayload = withContext(Dispatchers.IO) {
        val importDir = File(context.filesDir, "imported_bundles/bundle_${System.currentTimeMillis()}").apply { mkdirs() }
        var manifestJson: String? = null
        var dataBytes: ByteArray? = null
        val extractedMedia = mutableMapOf<String, File>()

        val stream = context.contentResolver.openInputStream(bundleUri)
            ?: throw IllegalArgumentException("无法打开工程包文件")

        stream.use { input ->
            ZipInputStream(input).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    val name = entry.name
                    if (!ProjectBundleCodec.isSafeZipEntryPath(name)) {
                        throw IllegalArgumentException("检测到不安全的压缩包路径：$name")
                    }
                    if (!entry.isDirectory) {
                        when {
                            name == ProjectBundleCodec.MANIFEST_ENTRY -> {
                                manifestJson = readBytesBounded(zis, 2 * 1024 * 1024).toString(Charsets.UTF_8)
                            }
                            name == ProjectBundleCodec.DATA_ENTRY -> {
                                dataBytes = readBytesBounded(zis, 16 * 1024 * 1024)
                            }
                            name.startsWith(ProjectBundleCodec.MEDIA_PREFIX) -> {
                                val relName = name.removePrefix(ProjectBundleCodec.MEDIA_PREFIX)
                                if (ProjectBundleCodec.isSafeZipEntryPath(relName)) {
                                    val target = File(importDir, relName)
                                    val canonicalParent = importDir.canonicalPath + File.separator
                                    if (!target.canonicalPath.startsWith(canonicalParent)) {
                                        throw IllegalArgumentException("阻止目录穿越：$relName")
                                    }
                                    target.parentFile?.mkdirs()
                                    FileOutputStream(target).use { fos -> zis.copyTo(fos) }
                                    extractedMedia[relName] = target
                                }
                            }
                        }
                    }
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }
        }

        val manifestRaw = manifestJson ?: throw IllegalArgumentException("工程包缺少 manifest.json")
        val dataRaw = dataBytes ?: throw IllegalArgumentException("工程包缺少 data.json")
        val manifest = ProjectBundleCodec.decodeManifest(manifestRaw)
        val actualSha = ProjectBundleCodec.sha256Hex(dataRaw)
        if (manifest.dataSha256.isBlank() || !manifest.dataSha256.equals(actualSha, ignoreCase = true)) {
            throw IllegalArgumentException("工程包 SHA-256 校验失败，文件可能已损坏或被篡改")
        }
        val snapshot = ProjectBundleCodec.decodeSnapshot(dataRaw.toString(Charsets.UTF_8))
        VerifiedBundlePayload(
            manifest = manifest,
            snapshot = snapshot,
            extractedMediaByName = extractedMedia
        )
    }

    private fun readBytesBounded(input: java.io.InputStream, maxBytes: Int): ByteArray {
        val bos = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0
        while (true) {
            val read = input.read(buf)
            if (read <= 0) break
            total += read
            if (total > maxBytes) {
                throw IllegalArgumentException("工程包元数据超出安全大小上限")
            }
            bos.write(buf, 0, read)
        }
        return bos.toByteArray()
    }
}
