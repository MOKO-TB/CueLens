package com.cuelens.app.edge.semantic

import com.cuelens.app.data.ClipEntity
import com.cuelens.app.edge.EdgeVisualSemanticEngine
import java.io.File
import java.util.Locale

/** 现有 24 维低层特征打分的可替换边界（默认直接委托 [EdgeVisualSemanticEngine]，保持旧行为逐字段一致）。 */
interface LegacySemanticScorer {
    fun scoreQueryMatch(query: String, clip: ClipEntity): Float
    fun embeddingOf(clip: ClipEntity): FloatArray
    fun cosine(a: FloatArray, b: FloatArray): Float
    fun shotFallbackSimilarity(anchor: ClipEntity, candidate: ClipEntity): Float
}

object DefaultLegacySemanticScorer : LegacySemanticScorer {
    override fun scoreQueryMatch(query: String, clip: ClipEntity): Float =
        EdgeVisualSemanticEngine.scoreQueryMatch(query, clip)

    override fun embeddingOf(clip: ClipEntity): FloatArray =
        EdgeVisualSemanticEngine.decodeEmbeddingCsv(clip.visualEmbedding)

    override fun cosine(a: FloatArray, b: FloatArray): Float =
        EdgeVisualSemanticEngine.cosineSimilarity(a, b)

    override fun shotFallbackSimilarity(anchor: ClipEntity, candidate: ClipEntity): Float =
        if (candidate.shotType == anchor.shotType) 0.5f else 0.1f
}

/**
 * 相册「以文搜画 / 找相似画面」的检索引擎（纯 Kotlin，不依赖 Android，可 JVM 单测）。
 *
 * 路由规则（可插拔 + 回退）：
 * 1. **MobileCLIP 模式**：后端已启用（资产校验通过 + 注入了可用 [MobileClipModelRunner]）且配置了缓存时：
 *    - 查询文本经后端编码为 512 维向量（小 LRU 缓存，避免重复分词/推理）；
 *    - 每个片段读取本地缓存中 `clipId + 指纹 + modelId` 均匹配的 512 维向量（未命中则**只用**关键词/标签字段分，
 *      不把 24 维向量混入 512 维空间）；
 *    - 得分 = 关键词/标签命中分（与旧引擎同权重：口述 0.90 / 字幕 0.75 / 视觉标签 0.80 / 地点 0.55）
 *      + 校准后的余弦 × semanticWeight；校准区间（cosFloor 0.12、cosCeil 0.34）来自桌面 100 张真实评测，
 *      随清单下发，避免把 MobileCLIP 原始余弦（匹配对约 0.26）硬套通用 CLIP 阈值；
 *    - 若查询编码失败（推理异常），本次查询整批透明回退旧引擎，不返回伪语义结果。
 * 2. **回退模式**（当前构建的默认状态）：与现有 `SemanticAlbumScreen` 逻辑完全一致——
 *    [search] = `EdgeVisualSemanticEngine.scoreQueryMatch` 且阈值 0.28；[similarClips] = 24 维余弦，
 *    向量缺失时按景别近似 0.5 / 0.1。
 */
class SemanticRetrievalService(
    private val mobileClipBackend: SemanticEngineBackend? = null,
    private val cache: SemanticEmbeddingCache? = null,
    private val fingerprintOf: (ClipEntity) -> String = { clipFingerprint(it) },
    private val legacy: LegacySemanticScorer = DefaultLegacySemanticScorer
) {
    private val queryCache = object : LinkedHashMap<String, FloatArray>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, FloatArray>?): Boolean = size > QUERY_CACHE_SIZE
    }

    /** 当前生效引擎信息：后端未启用或未配置缓存时如实返回回退标签、原因与 24 维规格。 */
    fun engineInfo(): SemanticEngineInfo {
        val backend = mobileClipBackend ?: return fallbackInfo("未配置 MobileCLIP 语义后端")
        val info = backend.info
        if (!info.active) return info
        if (cache == null) return fallbackInfo("未配置本地语义向量缓存")
        return info
    }

    fun isNeuralActive(): Boolean {
        val info = engineInfo()
        return info.active && info.isNeuralSemantic
    }

    fun clearQueryCache() {
        synchronized(queryCache) { queryCache.clear() }
    }

    /**
     * 为片段计算并缓存 MobileCLIP 向量（视频取多关键帧均值池化）。仅在后端启用时生效；
     * 回退模式下返回 false，调用方继续使用现有 24 维索引，不改变相册/搜索行为。
     */
    fun indexClip(clip: ClipEntity, frames: List<SemanticImageInput>): Boolean {
        val info = engineInfo()
        val backend = mobileClipBackend
        val c = cache
        if (!info.active || backend == null || c == null) return false
        if (frames.isEmpty()) return false
        val embedding = backend.embedKeyframes(frames) ?: return false
        val key = fingerprintOf(clip)
        if (!c.put(clip.id, key, info.modelId, embedding)) return false
        c.flush()
        return true
    }

    /** 读取片段当前有效的 MobileCLIP 缓存向量（指纹或模型版本不匹配时返回 null）。 */
    fun cachedEmbedding(clip: ClipEntity): FloatArray? {
        if (!isNeuralActive()) return null
        val c = cache ?: return null
        val info = engineMeta()
        val vec = c.get(clip.id, fingerprintOf(clip), info.second) ?: return null
        return if (SemanticVectorMath.isUsable(vec, info.first)) vec else null
    }

    private fun engineMeta(): Pair<Int, String> {
        val info = engineInfo()
        return info.dimension to info.modelId
    }

    /** 通用关键词/标签子串命中分（权重与旧引擎一致，不含 24 维原型向量分）。 */
    fun keywordScore(query: String, clip: ClipEntity): Float {
        val q = query.trim().lowercase(Locale.ROOT)
        if (q.isEmpty()) return 0f
        var score = 0f
        if (clip.voiceNote.lowercase(Locale.ROOT).contains(q)) score += 0.90f
        if (clip.subtitleDraft.lowercase(Locale.ROOT).contains(q)) score += 0.75f
        if (EdgeVisualSemanticEngine.normalizedVisualTags(clip.visualTags).any { it.lowercase(Locale.ROOT).contains(q) }) score += 0.80f
        if (clip.locationHint.lowercase(Locale.ROOT).contains(q)) score += 0.55f
        return score
    }

    /** 查询文本 → 归一化 MobileCLIP 向量（带 LRU 缓存）；后端不可用、空查询或推理失败返回 null。 */
    fun queryEmbedding(query: String): FloatArray? {
        if (!isNeuralActive()) return null
        val q = query.trim()
        if (q.isEmpty()) return null
        synchronized(queryCache) { queryCache[q]?.let { return it.copyOf() } }
        val vec = mobileClipBackend?.embedText(q) ?: return null
        synchronized(queryCache) { queryCache[q] = vec }
        return vec.copyOf()
    }

    /** 仅 MobileCLIP 模式且查询与片段向量均可用时返回原始余弦；否则 null（不伪造）。 */
    fun neuralCosine(query: String, clip: ClipEntity): Float? {
        val qv = queryEmbedding(query) ?: return null
        val cv = cachedEmbedding(clip) ?: return null
        return SemanticVectorMath.cosineSimilarity(qv, cv)
    }

    /**
     * 综合打分（语义/关键词融合）。空查询返回 1f（与旧引擎一致）。
     * 回退模式完全委托 [LegacySemanticScorer.scoreQueryMatch]。
     */
    fun scoreQueryMatch(query: String, clip: ClipEntity): Float {
        val q = query.trim()
        if (q.isEmpty()) return 1f
        val info = engineInfo()
        if (!info.active) return legacy.scoreQueryMatch(query, clip)
        val qv = queryEmbedding(q) ?: return legacy.scoreQueryMatch(query, clip)
        val kw = keywordScore(q, clip)
        val cv = cachedEmbedding(clip) ?: return kw
        val cos = SemanticVectorMath.cosineSimilarity(qv, cv)
        return kw + info.scoring.calibrate(cos) * info.scoring.semanticWeight
    }

    /**
     * 以文搜画：返回按得分降序排列且得分不低于 [minScore] 的片段（同分保持输入顺序）。
     * 空查询返回全部片段（得分 1f），与现有相册页行为一致。
     */
    fun search(
        query: String,
        clips: List<ClipEntity>,
        minScore: Float = SEARCH_MIN_SCORE
    ): List<Pair<ClipEntity, Float>> {
        val q = query.trim()
        if (q.isEmpty()) return clips.map { it to 1f }
        val info = engineInfo()
        if (!info.active) return legacySearch(query, clips, minScore)
        // 查询编码失败时整批透明回退旧引擎
        queryEmbedding(q) ?: return legacySearch(query, clips, minScore)
        return clips.map { it to scoreQueryMatch(query, it) }
            .filter { it.second >= minScore }
            .sortedByDescending { it.second }
    }

    private fun legacySearch(query: String, clips: List<ClipEntity>, minScore: Float): List<Pair<ClipEntity, Float>> =
        clips.map { it to legacy.scoreQueryMatch(query, it) }
            .filter { it.second >= minScore }
            .sortedByDescending { it.second }

    /**
     * 找相似画面：排除锚点片段，按相似度降序返回全部候选。
     * 回退模式 = 现有 24 维余弦（向量缺失时按景别 0.5 / 0.1）；MobileCLIP 模式 = 两者均有缓存向量时用 512 维余弦，
     * 否则候选回退 24 维余弦/景别近似（明确区分来源，不混算向量）。
     */
    fun similarClips(anchor: ClipEntity, clips: List<ClipEntity>): List<Pair<ClipEntity, Float>> {
        val info = engineInfo()
        val anchorNeural = if (info.active) cachedEmbedding(anchor) else null
        if (info.active && anchorNeural != null) {
            return clips.filter { it.id != anchor.id }
                .map { c ->
                    val cv = cachedEmbedding(c)
                    val sim = if (cv != null) {
                        SemanticVectorMath.cosineSimilarity(anchorNeural, cv)
                    } else {
                        legacySimilarity(anchor, c)
                    }
                    c to sim
                }
                .sortedByDescending { it.second }
        }
        return clips.filter { it.id != anchor.id }
            .map { c -> c to legacySimilarity(anchor, c) }
            .sortedByDescending { it.second }
    }

    private fun legacySimilarity(anchor: ClipEntity, candidate: ClipEntity): Float {
        val anchorVec = legacy.embeddingOf(anchor)
        val vec = legacy.embeddingOf(candidate)
        return if (anchorVec.isNotEmpty() && vec.isNotEmpty()) {
            legacy.cosine(anchorVec, vec)
        } else {
            legacy.shotFallbackSimilarity(anchor, candidate)
        }
    }

    private fun fallbackInfo(reason: String): SemanticEngineInfo = SemanticEngineInfo(
        engineTag = MobileClipManifest.DEFAULT_FALLBACK_TAG,
        displayName = "24 维端侧画面特征 + 关键词/标签（回退）",
        modelId = LEGACY_MODEL_ID,
        dimension = 24,
        isNeuralSemantic = false,
        active = false,
        statusText = "MobileCLIP-S0 端侧语义模型未启用，已回退 24 维低层特征 + 关键词/标签：$reason",
        fallbackReason = reason,
        scoring = SemanticScoring()
    )

    companion object {
        const val LEGACY_MODEL_ID = "legacy24_v1"
        const val SEARCH_MIN_SCORE = 0.28f
        private const val QUERY_CACHE_SIZE = 32

        /** 片段缓存指纹：原片存在时取「路径 + 字节数 + 修改时间 + 时长」的 SHA-256 前 24 位；文件缺失时退化为元数据指纹。 */
        fun clipFingerprint(clip: ClipEntity): String {
            val f = File(clip.filePath)
            val exists = f.isFile
            val raw = if (exists) {
                "${clip.filePath}|${f.length()}|${f.lastModified()}|${clip.durationMs}"
            } else {
                "missing|${clip.filePath}|${clip.durationMs}"
            }
            val hash = MobileClipAssetProbe.sha256Hex(raw.toByteArray(Charsets.UTF_8)).take(24)
            return "$hash|" + if (exists) "f" else "m"
        }
    }
}
