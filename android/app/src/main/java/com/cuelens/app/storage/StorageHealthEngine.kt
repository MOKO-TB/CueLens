package com.cuelens.app.storage

import java.io.File

/**
 * 本地存储体检引擎（纯 Kotlin + java.io.File，可直接在 JVM 单元测试中使用临时目录验证）。
 *
 * 安全原则：
 * - 绝不删除 `files/clips/`、`files/recycle_bin/`、`files/edge_asr/`、`files/demo_clips/`。
 * - 只把数据库无引用的缩略图、配音、旧环境声床与过期临时缓存标记为可清理孤儿文件。
 */
object StorageHealthEngine {
    const val DEFAULT_CACHE_MAX_AGE_MS = 24L * 60 * 60 * 1000L

    fun scanOrphans(
        filesDir: File,
        cacheDir: File,
        referencedPaths: Set<String>,
        activeAmbiencePath: String = "",
        keepTimelapseFrames: Boolean = false,
        nowMs: Long = System.currentTimeMillis(),
        cacheMaxAgeMs: Long = DEFAULT_CACHE_MAX_AGE_MS
    ): StorageHealthReport {
        val normalizedRefs = referencedPaths
            .filter { it.isNotBlank() }
            .map { normalizePath(it) }
            .toMutableSet()
        if (activeAmbiencePath.isNotBlank()) {
            normalizedRefs.add(normalizePath(activeAmbiencePath))
        }

        val orphans = mutableListOf<OrphanFileItem>()
        var scannedCount = 0

        fun checkDir(dir: File, category: OrphanCategory, requireAgeMs: Long = 0L) {
            if (!dir.exists() || !dir.isDirectory) return
            dir.walkTopDown()
                .filter { it.isFile }
                .forEach { file ->
                    scannedCount++
                    val norm = normalizePath(file.absolutePath)
                    if (norm in normalizedRefs) return@forEach
                    val ageMs = (nowMs - file.lastModified()).coerceAtLeast(0L)
                    if (requireAgeMs > 0L && ageMs < requireAgeMs) return@forEach
                    val ageDays = (ageMs / 86_400_000L).toInt()
                    orphans.add(
                        OrphanFileItem(
                            path = file.absolutePath,
                            name = file.name,
                            sizeBytes = file.length(),
                            category = category,
                            ageDays = ageDays
                        )
                    )
                }
        }

        checkDir(File(filesDir, "thumbs"), OrphanCategory.THUMBNAIL)
        checkDir(File(filesDir, "voiceover"), OrphanCategory.TEMP_AUDIO)
        checkDir(File(filesDir, "bgm"), OrphanCategory.TEMP_AUDIO, requireAgeMs = 10 * 60 * 1000L)
        if (!keepTimelapseFrames) {
            checkDir(File(filesDir, "timelapse"), OrphanCategory.TEMP_TIMELAPSE, requireAgeMs = 60 * 60 * 1000L)
        }
        checkDir(cacheDir, OrphanCategory.OLD_CACHE, requireAgeMs = cacheMaxAgeMs)

        val sorted = orphans.sortedByDescending { it.sizeBytes }
        val totalBytes = sorted.sumOf { it.sizeBytes }
        val healthLabel = when {
            sorted.isEmpty() -> "健康"
            totalBytes < 10L * 1024 * 1024 -> "良好"
            totalBytes < 80L * 1024 * 1024 -> "可瘦身"
            else -> "建议清理"
        }
        return StorageHealthReport(
            orphans = sorted,
            totalReclaimableBytes = totalBytes,
            scannedFilesCount = scannedCount,
            healthLabel = healthLabel
        )
    }

    /** 仅删除白名单内的孤儿文件（二次校验路径位于 filesDir 或 cacheDir 下，防止越界）。 */
    fun cleanOrphans(
        filesDir: File,
        cacheDir: File,
        items: List<OrphanFileItem>
    ): OrphanCleanupResult {
        val allowedRoots = listOf(
            normalizePath(File(filesDir, "thumbs").absolutePath),
            normalizePath(File(filesDir, "voiceover").absolutePath),
            normalizePath(File(filesDir, "bgm").absolutePath),
            normalizePath(File(filesDir, "timelapse").absolutePath),
            normalizePath(cacheDir.absolutePath)
        )
        var deleted = 0
        var freed = 0L
        items.forEach { item ->
            val file = File(item.path)
            if (!file.exists() || !file.isFile) return@forEach
            val norm = normalizePath(file.absolutePath)
            if (allowedRoots.none { norm.startsWith(it) }) return@forEach
            val len = file.length()
            if (runCatching { file.delete() }.getOrDefault(false)) {
                deleted++
                freed += len
            }
        }
        return OrphanCleanupResult(deletedCount = deleted, freedBytes = freed)
    }

    /** 过滤已过期的回收站条目，返回 (保留列表, 过期列表)。 */
    fun partitionExpired(
        items: List<RecycledClipItem>,
        nowMs: Long = System.currentTimeMillis()
    ): Pair<List<RecycledClipItem>, List<RecycledClipItem>> {
        val keep = mutableListOf<RecycledClipItem>()
        val expired = mutableListOf<RecycledClipItem>()
        items.forEach { item ->
            if (item.expiresAtMs <= nowMs) expired.add(item) else keep.add(item)
        }
        return keep to expired
    }

    private fun normalizePath(raw: String): String {
        return runCatching { File(raw).canonicalPath }.getOrElse { raw }
            .replace('\\', '/')
    }
}
