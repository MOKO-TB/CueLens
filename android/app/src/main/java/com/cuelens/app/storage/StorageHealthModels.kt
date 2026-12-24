package com.cuelens.app.storage

/**
 * 孤儿缓存分类（均仅扫描应用私有目录，绝不触碰系统相册或活跃工程原片）。
 */
enum class OrphanCategory(val label: String) {
    THUMBNAIL("未引用缩略图"),
    TEMP_AUDIO("旧配音/环境音"),
    OLD_CACHE("过期临时缓存"),
    TEMP_TIMELAPSE("残留延时帧")
}

/**
 * 单个可安全清理的孤儿文件记录。
 */
data class OrphanFileItem(
    val path: String,
    val name: String,
    val sizeBytes: Long,
    val category: OrphanCategory,
    val ageDays: Int
)

/**
 * 存储体检扫描报告。
 */
data class StorageHealthReport(
    val orphans: List<OrphanFileItem>,
    val totalReclaimableBytes: Long,
    val scannedFilesCount: Int,
    val healthLabel: String
)

/**
 * 清理执行结果。
 */
data class OrphanCleanupResult(
    val deletedCount: Int,
    val freedBytes: Long
)

/**
 * 本地 30 天安全回收站条目（零 Room 迁移，完整 ClipEntity 快照存入 JSON）。
 */
data class RecycledClipItem(
    val id: String,
    val originalProjectId: Long,
    val projectTitle: String,
    val displayLabel: String,
    val originalFilePath: String,
    val recycledFilePath: String,
    val durationMs: Long,
    val deletedAtMs: Long,
    val expiresAtMs: Long,
    val serializedClipJson: String
) {
    fun daysRemaining(nowMs: Long = System.currentTimeMillis()): Int {
        val remainMs = (expiresAtMs - nowMs).coerceAtLeast(0L)
        return ((remainMs + 86_400_000L - 1L) / 86_400_000L).toInt().coerceIn(0, 30)
    }
}
