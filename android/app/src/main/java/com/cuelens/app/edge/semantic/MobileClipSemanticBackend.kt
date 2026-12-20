package com.cuelens.app.edge.semantic

import org.json.JSONObject
import java.security.MessageDigest

/** 清单中的单个资产文件（ONNX / 分词器）。 */
data class MobileClipAssetFile(
    val file: String,
    val sha256: String,
    val bytes: Long
)

/** `assets/edge_mobileclip/manifest.json` 的强类型视图。 */
data class MobileClipManifest(
    val schema: Int,
    val modelFamily: String,
    val modelId: String,
    val displayName: String,
    val engineTag: String,
    val fallbackTag: String,
    val dimension: Int,
    val imageSize: Int,
    val contextLength: Int,
    val vision: MobileClipAssetFile,
    val text: MobileClipAssetFile,
    val tokenizer: MobileClipAssetFile,
    val scoring: SemanticScoring,
    val license: String,
    val usageRestriction: String,
    val notes: String
) {
    companion object {
        fun parse(json: String): MobileClipManifest {
            val root = JSONObject(json.trimStart('\uFEFF'))
            val files = root.getJSONObject("files")
            fun asset(key: String): MobileClipAssetFile {
                val o = files.getJSONObject(key)
                return MobileClipAssetFile(o.getString("file"), o.getString("sha256"), o.getLong("bytes"))
            }
            val scoringObj = root.optJSONObject("scoring")
            val scoring = SemanticScoring(
                cosFloor = scoringObj?.optDouble("cosFloor", 0.12)?.toFloat() ?: 0.12f,
                cosCeil = scoringObj?.optDouble("cosCeil", 0.34)?.toFloat() ?: 0.34f,
                semanticWeight = scoringObj?.optDouble("semanticWeight", 0.85)?.toFloat() ?: 0.85f
            )
            return MobileClipManifest(
                schema = root.getInt("schema"),
                modelFamily = root.optString("modelFamily", "MobileCLIP-S0"),
                modelId = root.getString("modelId"),
                displayName = root.optString("displayName", "MobileCLIP-S0"),
                engineTag = root.getString("engineTag"),
                fallbackTag = root.optString("fallbackTag", DEFAULT_FALLBACK_TAG),
                dimension = root.optInt("dimension", 512),
                imageSize = root.optInt("imageSize", 256),
                contextLength = root.optInt("contextLength", 77),
                vision = asset("vision"),
                text = asset("text"),
                tokenizer = asset("tokenizer"),
                scoring = scoring,
                license = root.optString("license", ""),
                usageRestriction = root.optString("usageRestriction", ""),
                notes = root.optString("notes", "")
            )
        }

        const val DEFAULT_FALLBACK_TAG = "Edge24D 低层视觉特征（MobileCLIP 未启用，回退）"
    }
}

/** 资产探测结果：缺失 / 校验失败 / 就绪。 */
sealed class MobileClipAssetState {
    abstract val reason: String?
    data class Missing(override val reason: String) : MobileClipAssetState()
    data class Invalid(override val reason: String) : MobileClipAssetState()
    data class Ready(val manifest: MobileClipManifest, val tokenizerBytes: ByteArray) : MobileClipAssetState() {
        override val reason: String? = null
    }
}

/**
 * 可插拔 MobileCLIP 资产探测：校验清单、文件长度与 SHA-256。
 * 资产目录固定为 `assets/edge_mobileclip/`（本仓库默认不随 APK 分发权重，原因见交付说明）。
 */
object MobileClipAssetProbe {
    const val ASSET_DIR = "edge_mobileclip"
    const val MANIFEST_ASSET = "$ASSET_DIR/manifest.json"

    fun sha256Hex(bytes: ByteArray): String {
        val md = MessageDigest.getInstance("SHA-256").digest(bytes)
        val sb = StringBuilder(md.size * 2)
        for (b in md) sb.append(String.format("%02x", b.toInt() and 0xFF))
        return sb.toString()
    }

    fun probe(loader: (String) -> ByteArray?): MobileClipAssetState {
        val manifestBytes = loader(MANIFEST_ASSET)
            ?: return MobileClipAssetState.Missing("未随包分发 MobileCLIP 模型资产（assets/$MANIFEST_ASSET 缺失）")
        val manifest = try {
            MobileClipManifest.parse(String(manifestBytes, Charsets.UTF_8))
        } catch (t: Throwable) {
            return MobileClipAssetState.Invalid("模型清单解析失败：${t.message ?: t.javaClass.simpleName}")
        }
        if (manifest.schema != 1) return MobileClipAssetState.Invalid("模型清单 schema=${manifest.schema} 不受支持")
        if (manifest.dimension != 512 || manifest.imageSize != MobileClipPreprocessor.INPUT_SIZE || manifest.contextLength != MobileClipBpeTokenizer.DEFAULT_CONTEXT_LENGTH) {
            return MobileClipAssetState.Invalid(
                "模型规格（dim=${manifest.dimension}, image=${manifest.imageSize}, ctx=${manifest.contextLength}）与端侧预处理/分词器（512 / 256 / 77）不一致"
            )
        }
        if (manifest.scoring.cosCeil <= manifest.scoring.cosFloor) {
            return MobileClipAssetState.Invalid("打分校准区间非法：floor=${manifest.scoring.cosFloor}, ceil=${manifest.scoring.cosCeil}")
        }
        var tokenizerBytes: ByteArray? = null
        for ((role, entry) in listOf("vision" to manifest.vision, "text" to manifest.text, "tokenizer" to manifest.tokenizer)) {
            val bytes = loader("$ASSET_DIR/${entry.file}")
                ?: return MobileClipAssetState.Invalid("缺少模型文件 assets/$ASSET_DIR/${entry.file}（$role）")
            if (entry.bytes > 0 && bytes.size.toLong() != entry.bytes) {
                return MobileClipAssetState.Invalid("模型文件 ${entry.file} 长度 ${bytes.size} 与清单 ${entry.bytes} 不符")
            }
            val digest = sha256Hex(bytes)
            if (entry.sha256.isBlank() || !digest.equals(entry.sha256, ignoreCase = true)) {
                return MobileClipAssetState.Invalid("模型文件 ${entry.file} SHA-256 校验失败（清单 ${entry.sha256.take(12)}…，实际 ${digest.take(12)}…）")
            }
            if (role == "tokenizer") tokenizerBytes = bytes
        }
        return MobileClipAssetState.Ready(manifest, tokenizerBytes!!)
    }
}

/**
 * MobileCLIP-S0 语义编码后端：资产校验通过且注入了可用 [MobileClipModelRunner] 时才启用；
 * 否则 [info] 如实标注“未启用”及原因，[embedText] / [embedImage] / [embedKeyframes] 返回 null。
 *
 * 真实链路：文本 → `MobileClipBpeTokenizer`（77 位 ids）→ `runner.runText` → L2 归一化；
 * 图像 → `MobileClipPreprocessor`（3×256×256 NCHW，/255）→ `runner.runVision` → L2 归一化；
 * 视频关键帧 → 逐帧归一化后均值池化再归一化。
 */
class MobileClipSemanticBackend(
    val assetState: MobileClipAssetState,
    val runner: MobileClipModelRunner,
    private val fallbackTagOverride: String? = null
) : SemanticEngineBackend {

    val manifest: MobileClipManifest? = (assetState as? MobileClipAssetState.Ready)?.manifest

    private val tokenizerLazy: Lazy<Result<MobileClipBpeTokenizer>> = lazy {
        val ready = assetState as? MobileClipAssetState.Ready
        if (ready == null) {
            Result.failure(IllegalStateException("资产未就绪"))
        } else {
            runCatching { MobileClipBpeTokenizer.fromTokenizerJson(ready.tokenizerBytes) }
        }
    }

    @Volatile
    private var lastInferenceError: String? = null

    val lastError: String? get() = lastInferenceError

    private val staticReason: String?
        get() = when (assetState) {
            is MobileClipAssetState.Missing -> assetState.reason
            is MobileClipAssetState.Invalid -> assetState.reason
            is MobileClipAssetState.Ready -> when {
                !runner.available -> runner.unavailableReason?.takeIf { it.isNotBlank() } ?: "未提供端侧推理运行时"
                else -> null
            }
        }

    /** 未启用原因（含分词器解析失败）；启用时为 null。 */
    val unavailableReason: String?
        get() {
            staticReason?.let { return it }
            val t = tokenizerLazy.value
            return t.exceptionOrNull()?.let { "分词器解析失败：${it.message ?: it.javaClass.simpleName}" }
        }

    val isActive: Boolean get() = unavailableReason == null

    override val info: SemanticEngineInfo
        get() {
            val m = manifest
            val reason = unavailableReason
            if (reason == null && m != null) {
                return SemanticEngineInfo(
                    engineTag = m.engineTag,
                    displayName = m.displayName,
                    modelId = m.modelId,
                    dimension = m.dimension,
                    isNeuralSemantic = true,
                    active = true,
                    statusText = "${m.displayName} 已启用：${m.dimension} 维图文联合嵌入（端侧推理，本机未实测真机耗时）",
                    fallbackReason = null,
                    scoring = m.scoring
                )
            }
            val tag = m?.fallbackTag?.takeIf { it.isNotBlank() } ?: fallbackTagOverride ?: MobileClipManifest.DEFAULT_FALLBACK_TAG
            return SemanticEngineInfo(
                engineTag = tag,
                displayName = "24 维端侧画面特征 + 关键词/标签（回退）",
                modelId = SemanticRetrievalService.LEGACY_MODEL_ID,
                dimension = 24,
                isNeuralSemantic = false,
                active = false,
                statusText = "MobileCLIP-S0 端侧语义模型未启用，已回退 24 维低层特征 + 关键词/标签：${reason ?: "原因未知"}",
                fallbackReason = reason ?: "原因未知",
                scoring = SemanticScoring()
            )
        }

    private fun tokenizerOrNull(): MobileClipBpeTokenizer? {
        val t = tokenizerLazy.value
        val e = t.exceptionOrNull()
        if (e != null) {
            lastInferenceError = "分词器解析失败：${e.message ?: e.javaClass.simpleName}"
            return null
        }
        return t.getOrNull()
    }

    override fun embedText(query: String): FloatArray? {
        if (!isActive) return null
        val m = manifest ?: return null
        val q = query.trim()
        if (q.isEmpty()) return null
        val tokenizer = tokenizerOrNull() ?: return null
        val ids = tokenizer.encodePadded(q, m.contextLength)
        val raw = runner.runText(ids)
        if (raw == null) {
            lastInferenceError = "文本编码推理失败或未返回结果"
            return null
        }
        val normalized = SemanticVectorMath.normalizeUsable(raw, m.dimension)
        if (normalized == null) {
            lastInferenceError = "文本嵌入不可用（维度 ${raw.size}，期望 ${m.dimension}）"
            return null
        }
        return normalized
    }

    override fun embedImage(image: SemanticImageInput): FloatArray? {
        if (!isActive) return null
        val m = manifest ?: return null
        val chw = try {
            MobileClipPreprocessor.toChw(image.argbPixels, image.width, image.height, m.imageSize)
        } catch (t: Throwable) {
            lastInferenceError = "图像预处理失败：${t.message ?: t.javaClass.simpleName}"
            return null
        }
        val raw = runner.runVision(chw)
        if (raw == null) {
            lastInferenceError = "图像编码推理失败或未返回结果"
            return null
        }
        val normalized = SemanticVectorMath.normalizeUsable(raw, m.dimension)
        if (normalized == null) {
            lastInferenceError = "图像嵌入不可用（维度 ${raw.size}，期望 ${m.dimension}）"
            return null
        }
        return normalized
    }

    override fun embedKeyframes(frames: List<SemanticImageInput>): FloatArray? {
        if (!isActive || frames.isEmpty()) return null
        val vectors = frames.mapNotNull { embedImage(it) }
        if (vectors.isEmpty()) return null
        val pooled = SemanticVectorMath.meanNormalized(vectors)
        if (pooled == null) lastInferenceError = "关键帧向量池化失败"
        return pooled
    }
}
