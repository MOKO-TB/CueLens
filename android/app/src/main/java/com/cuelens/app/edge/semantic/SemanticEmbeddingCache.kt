package com.cuelens.app.edge.semantic

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** 缓存中的一条语义向量记录。 */
data class CachedSemanticEmbedding(
    val clipId: Long,
    val sourceKey: String,
    val modelId: String,
    val embedding: FloatArray,
    val updatedAt: Long
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is CachedSemanticEmbedding) return false
        return clipId == other.clipId && sourceKey == other.sourceKey && modelId == other.modelId &&
            updatedAt == other.updatedAt && embedding.contentEquals(other.embedding)
    }

    override fun hashCode(): Int {
        var r = clipId.hashCode()
        r = 31 * r + sourceKey.hashCode()
        r = 31 * r + modelId.hashCode()
        r = 31 * r + updatedAt.hashCode()
        r = 31 * r + embedding.contentHashCode()
        return r
    }
}

/**
 * 纯 Kotlin 的本地语义向量缓存（不依赖 Android / Room，JVM 单测可直接用临时文件验证）。
 *
 * - 键：`clipId`；命中要求 `sourceKey`（原片指纹：路径 + 大小 + 修改时间 + 模型版本）与 `modelId` 同时一致，
 *   原片被替换、或切换模型/版本后旧向量自动失效，不会误用。
 * - 文件：带版本头的 TSV（`#cuelens-semantic-cache\tv1`），每行 `clipId \t sourceKey \t modelId \t dim \t csv \t updatedAt`；
 *   首次访问懒加载，容忍损坏行（跳过并计数）；`flush()` 先写同目录 `.tmp` 再原子替换，写失败不破坏旧文件。
 * - 容量：超过 [maxEntries] 时按 `updatedAt` 淘汰最旧记录（同时间戳先淘汰小 clipId）。
 * - 线程安全：所有公开方法 `@Synchronized`；向量在存取时复制，避免外部修改缓存内部状态。
 */
class SemanticEmbeddingCache(
    val file: File,
    val maxEntries: Int = DEFAULT_MAX_ENTRIES
) {
    private val records = LinkedHashMap<Long, CachedSemanticEmbedding>()
    private var loaded = false
    private var dirty = false
    private var skippedLines = 0

    val isDirty: Boolean @Synchronized get() = dirty
    val skippedMalformedLines: Int @Synchronized get() { ensureLoaded(); return skippedLines }

    @Synchronized
    fun size(): Int {
        ensureLoaded()
        return records.size
    }

    /** 返回所有记录（按 clipId 升序副本）。 */
    @Synchronized
    fun snapshot(): List<CachedSemanticEmbedding> {
        ensureLoaded()
        return records.values.sortedBy { it.clipId }.map { it.copy(embedding = it.embedding.copyOf()) }
    }

    @Synchronized
    fun getRecord(clipId: Long): CachedSemanticEmbedding? {
        ensureLoaded()
        val r = records[clipId] ?: return null
        return r.copy(embedding = r.embedding.copyOf())
    }

    /** 仅当 sourceKey 与 modelId 均匹配时返回向量副本，否则 null。 */
    @Synchronized
    fun get(clipId: Long, sourceKey: String, modelId: String): FloatArray? {
        ensureLoaded()
        val r = records[clipId] ?: return null
        if (r.sourceKey != sourceKey || r.modelId != modelId) return null
        return r.embedding.copyOf()
    }

    /**
     * 写入/替换一条向量。向量必须有限且非零；sourceKey/modelId 不能为空白或包含制表符/换行。
     * @return 是否写入成功。
     */
    @Synchronized
    fun put(
        clipId: Long,
        sourceKey: String,
        modelId: String,
        embedding: FloatArray,
        updatedAt: Long = System.currentTimeMillis()
    ): Boolean {
        ensureLoaded()
        if (!SemanticVectorMath.isUsable(embedding)) return false
        if (!isValidKey(sourceKey) || !isValidKey(modelId)) return false
        records[clipId] = CachedSemanticEmbedding(clipId, sourceKey, modelId, embedding.copyOf(), updatedAt)
        dirty = true
        pruneLocked()
        return true
    }

    @Synchronized
    fun remove(clipId: Long): Boolean {
        ensureLoaded()
        val removed = records.remove(clipId) != null
        if (removed) dirty = true
        return removed
    }

    @Synchronized
    fun clear() {
        ensureLoaded()
        if (records.isNotEmpty()) {
            records.clear()
            dirty = true
        }
    }

    /**
     * 把当前内存状态原子写入磁盘（先写 `.tmp` 再替换）。无改动或没有父目录/文件时返回 false。
     */
    @Synchronized
    fun flush(): Boolean {
        ensureLoaded()
        if (!dirty) return false
        val parent = file.absoluteFile.parentFile
        if (parent != null && !parent.exists() && !parent.mkdirs()) return false
        val tmp = File(parent, file.name + ".tmp")
        try {
            tmp.bufferedWriter(Charsets.UTF_8).use { w ->
                w.write(HEADER)
                w.newLine()
                for (r in records.values.sortedBy { it.clipId }) {
                    w.write(r.clipId.toString())
                    w.write("\t")
                    w.write(r.sourceKey)
                    w.write("\t")
                    w.write(r.modelId)
                    w.write("\t")
                    w.write(r.embedding.size.toString())
                    w.write("\t")
                    w.write(SemanticVectorMath.encodeCsv(r.embedding))
                    w.write("\t")
                    w.write(r.updatedAt.toString())
                    w.newLine()
                }
            }
            try {
                Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            } catch (_: Exception) {
                Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
            dirty = false
            return true
        } catch (_: Exception) {
            runCatching { if (tmp.exists()) tmp.delete() }
            return false
        }
    }

    /** 强制从磁盘重新加载（丢弃内存未落盘改动）。 */
    @Synchronized
    fun reload(): Int {
        records.clear()
        loaded = false
        dirty = false
        ensureLoaded()
        return records.size
    }

    private fun ensureLoaded() {
        if (loaded) return
        loaded = true
        skippedLines = 0
        if (!file.isFile) return
        try {
            var headerOk = false
            file.bufferedReader(Charsets.UTF_8).use { reader ->
                var lineNo = 0
                while (true) {
                    val raw = reader.readLine() ?: break
                    lineNo++
                    val line = raw.trimEnd('\r')
                    if (line.isBlank()) continue
                    if (line.startsWith("#")) {
                        if (lineNo == 1 && line == HEADER) headerOk = true
                        continue
                    }
                    if (!headerOk) {
                        skippedLines++
                        continue
                    }
                    val parts = line.split('\t')
                    if (parts.size != 6) {
                        skippedLines++
                        continue
                    }
                    val clipId = parts[0].toLongOrNull()
                    val dim = parts[3].toIntOrNull()
                    val updatedAt = parts[5].toLongOrNull()
                    val vec = SemanticVectorMath.decodeCsv(parts[4], dim ?: -1)
                    if (clipId == null || dim == null || updatedAt == null || dim <= 0 || vec.isEmpty() ||
                        !SemanticVectorMath.isUsable(vec, dim) || !isValidKey(parts[1]) || !isValidKey(parts[2])
                    ) {
                        skippedLines++
                        continue
                    }
                    records[clipId] = CachedSemanticEmbedding(clipId, parts[1], parts[2], vec, updatedAt)
                }
            }
        } catch (_: Exception) {
            // 读取失败时保留已解析的部分（或空缓存），不抛异常阻断相册/搜索
        }
        pruneLocked()
    }

    private fun pruneLocked() {
        if (records.size <= maxEntries) return
        val sorted = records.values.sortedWith(compareBy<CachedSemanticEmbedding> { it.updatedAt }.thenBy { it.clipId })
        val removeCount = records.size - maxEntries
        for (i in 0 until removeCount) {
            records.remove(sorted[i].clipId)
            dirty = true
        }
    }

    companion object {
        const val HEADER = "#cuelens-semantic-cache\tv1"
        const val DEFAULT_MAX_ENTRIES = 4000

        fun isValidKey(key: String): Boolean =
            key.isNotBlank() && key.none { it == '\t' || it == '\n' || it == '\r' }
    }
}
