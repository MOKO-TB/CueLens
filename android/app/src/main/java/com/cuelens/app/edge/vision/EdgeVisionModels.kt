package com.cuelens.app.edge.vision

import com.cuelens.app.edge.onnx.OnnxMiniException
import com.cuelens.app.edge.onnx.OnnxMiniRuntime
import com.cuelens.app.model.FrameMetrics
import com.cuelens.app.model.ShotType
import org.json.JSONObject
import java.security.MessageDigest

/** 清单中的单个模型文件条目。 */
data class VisionModelEntry(
    val file: String,
    val sha256: String,
    val bytes: Long,
    val output: String
)

/** `assets/edge_vision/manifest.json` 的强类型视图（模型来源、版本、许可以及验证集指标）。 */
data class VisionManifest(
    val schema: Int,
    val modelFamily: String,
    val modelVersion: String,
    val displayName: String,
    val engineTag: String,
    val fallbackTag: String,
    val inputName: String,
    val inputShape: List<Int>,
    val shotClasses: List<String>,
    val shot: VisionModelEntry,
    val aesthetics: VisionModelEntry,
    val aestheticsScale: Int,
    val shotMetricSummary: String,
    val aestheticsMetricSummary: String,
    val license: String,
    val usageRestriction: String,
    val notes: String
) {
    val inputElements: Int get() = inputShape.fold(1) { acc, v -> acc * v }

    companion object {
        fun parse(json: String): VisionManifest {
            val root = JSONObject(json)
            val input = root.getJSONObject("input")
            val shapeArr = input.getJSONArray("shape")
            val shape = List(shapeArr.length()) { shapeArr.getInt(it) }
            val shotObj = root.getJSONObject("shot")
            val aesObj = root.getJSONObject("aesthetics")
            val shotMetrics = shotObj.optJSONObject("metrics")
            val aesMetrics = aesObj.optJSONObject("metrics")
            val classesArr = shotObj.getJSONArray("classes")
            val classes = List(classesArr.length()) { classesArr.getString(it) }
            val shotSummary = shotMetrics?.let {
                "5 折按影片分组交叉验证 OOF 准确率 ${fmtPct(it.optDouble("oofAccuracy", Double.NaN))}、" +
                    "宏平均 F1 ${fmtNum(it.optDouble("oofMacroF1", Double.NaN))}（n=${it.optInt("n", 0)}）"
            } ?: ""
            val aesSummary = aesMetrics?.let {
                "官方测试集 MAE ${fmtNum(it.optDouble("testMae", Double.NaN))}、" +
                    "SROCC ${fmtNum(it.optDouble("testSrocc", Double.NaN))}、" +
                    "PLCC ${fmtNum(it.optDouble("testPlcc", Double.NaN))}（n=${it.optInt("n", 0)}）"
            } ?: ""
            return VisionManifest(
                schema = root.optInt("schema", 1),
                modelFamily = root.getString("modelFamily"),
                modelVersion = root.getString("modelVersion"),
                displayName = root.getString("displayName"),
                engineTag = root.getString("engineTag"),
                fallbackTag = root.getString("fallbackTag"),
                inputName = input.getString("name"),
                inputShape = shape,
                shotClasses = classes,
                shot = VisionModelEntry(shotObj.getString("file"), shotObj.getString("sha256"), shotObj.getLong("bytes"), shotObj.getString("output")),
                aesthetics = VisionModelEntry(aesObj.getString("file"), aesObj.getString("sha256"), aesObj.getLong("bytes"), aesObj.getString("output")),
                aestheticsScale = aesObj.optInt("scale", 100),
                shotMetricSummary = shotSummary,
                aestheticsMetricSummary = aesSummary,
                license = root.optString("license", ""),
                usageRestriction = root.optString("usageRestriction", ""),
                notes = root.optString("notes", "")
            )
        }

        private fun fmtPct(v: Double): String = if (v.isNaN()) "—" else "${(v * 1000).toInt() / 10.0}%"
        private fun fmtNum(v: Double): String = if (v.isNaN()) "—" else ((v * 1000).toInt() / 1000.0).toString()
    }
}

data class ShotPrediction(
    val shotType: ShotType,
    val confidence: Float,
    val probabilities: FloatArray
)

data class AestheticPrediction(
    val score: Int,
    val score01: Float
)

data class VisionPrediction(
    val shot: ShotPrediction,
    val aesthetic: AestheticPrediction,
    val modelTag: String,
    val latencyMs: Float
)

/** 可插拔视觉模型后端接口：失败或未加载时由 [EdgeVisionModelRouter] 返回 null，上层走既有 EdgeINT8-MLP / 启发式。 */
interface EdgeVisionModelBackend {
    val engineTag: String
    val modelVersion: String
    val isOnnx: Boolean
    fun predict(chw: FloatArray): VisionPrediction
}

/** 自研 ONNX INT8 CNN 后端：同一 3×48×48 输入分别跑景别分类头与美学回归头。 */
class OnnxCnnVisionBackend(
    private val manifest: VisionManifest,
    private val shotSession: OnnxMiniRuntime,
    private val aestheticSession: OnnxMiniRuntime
) : EdgeVisionModelBackend {
    override val engineTag: String = manifest.engineTag
    override val modelVersion: String = manifest.modelVersion
    override val isOnnx: Boolean = true

    val shotModelInfo get() = shotSession.info
    val aestheticModelInfo get() = aestheticSession.info

    override fun predict(chw: FloatArray): VisionPrediction {
        val startNs = System.nanoTime()
        val shotOut = shotSession.run(chw)[manifest.shot.output]
            ?: throw OnnxMiniException("景别模型缺少输出 ${manifest.shot.output}")
        if (shotOut.size != manifest.shotClasses.size) {
            throw OnnxMiniException("景别输出维度 ${shotOut.size} 与类别数 ${manifest.shotClasses.size} 不符")
        }
        var best = 0
        for (i in shotOut.indices) if (shotOut[i] > shotOut[best]) best = i
        val shotType = when (manifest.shotClasses[best].uppercase()) {
            "WIDE" -> ShotType.WIDE
            "MEDIUM" -> ShotType.MEDIUM
            "CLOSE_UP" -> ShotType.CLOSE_UP
            else -> throw OnnxMiniException("未知景别类别 ${manifest.shotClasses[best]}")
        }
        val aesOut = aestheticSession.run(chw)[manifest.aesthetics.output]
            ?: throw OnnxMiniException("美学模型缺少输出 ${manifest.aesthetics.output}")
        if (aesOut.isEmpty()) throw OnnxMiniException("美学模型输出为空")
        val score01 = aesOut[0].coerceIn(0f, 1f)
        val score = Math.round(score01 * manifest.aestheticsScale).toInt().coerceIn(0, 100)
        val ms = (System.nanoTime() - startNs) / 1_000_000f
        return VisionPrediction(
            shot = ShotPrediction(shotType, shotOut[best].coerceIn(0f, 1f), shotOut.copyOf()),
            aesthetic = AestheticPrediction(score, score01),
            modelTag = engineTag,
            latencyMs = (ms * 10f).toInt() / 10f
        )
    }
}

/**
 * 可插拔视觉模型路由器：
 *  - 启动时校验清单、文件长度、SHA-256 与 ONNX 运行时白名单，全部通过才启用自研 ONNX 后端；
 *  - 任一环节失败（缺资源 / 校验不符 / 算子不支持 / 推理异常）立即停用 ONNX，并如实给出回退标签与原因；
 *  - [predict] 在 ONNX 未启用或单帧推理异常时返回 null，由调用方保持现有 EdgeINT8-MLP + 启发式结果。
 */
class EdgeVisionModelRouter private constructor(
    val manifest: VisionManifest?,
    private val onnxBackend: OnnxCnnVisionBackend?,
    fallbackReason: String?
) {
    @Volatile
    private var disabledReason: String? = fallbackReason

    @Volatile
    private var lastError: String? = null

    val isOnnxActive: Boolean get() = onnxBackend != null && disabledReason == null

    /** 模型来源与版本标签：ONNX 可用时为自研模型版本；否则为如实标注的回退标签。 */
    val engineTag: String
        get() = if (isOnnxActive) {
            onnxBackend!!.engineTag
        } else {
            manifest?.fallbackTag ?: DEFAULT_FALLBACK_TAG
        }

    val modelVersion: String get() = if (isOnnxActive) onnxBackend!!.modelVersion else ""

    /** 当前状态说明（供设置/透明度/日志使用）。 */
    val statusDescription: String
        get() = if (isOnnxActive) {
            "自研 ONNX 模型 v${onnxBackend!!.modelVersion} 已启用（${manifest?.displayName.orEmpty()}）"
        } else {
            "未启用自研 ONNX 模型，已回退现有 EdgeINT8-MLP / 启发式：${disabledReason ?: "原因未知"}"
        }

    val fallbackReason: String? get() = if (isOnnxActive) null else disabledReason
    val lastInferenceError: String? get() = lastError

    fun predict(chw: FloatArray): VisionPrediction? {
        val backend = onnxBackend ?: return null
        if (disabledReason != null) return null
        val manifest = manifest ?: return null
        if (chw.size != manifest.inputElements) {
            disable("输入维度不符：期望 ${manifest.inputElements}，实际 ${chw.size}")
            return null
        }
        return try {
            backend.predict(chw)
        } catch (t: Throwable) {
            lastError = t.message ?: t.javaClass.simpleName
            disable("ONNX 推理失败：${t.message ?: t.javaClass.simpleName}")
            null
        }
    }

    private fun disable(reason: String) {
        lastError = reason
        disabledReason = reason
    }

    companion object {
        const val ASSET_DIR = "edge_vision"
        const val MANIFEST_ASSET = "$ASSET_DIR/manifest.json"
        val DEFAULT_FALLBACK_TAG: String = FrameMetrics.ENGINE_INT8_V2 + "（自研 ONNX 未启用，回退）"

        /** 构造一个始终回退的路由器（用于测试或明确禁用 ONNX 的场景）。 */
        fun fallback(reason: String, manifest: VisionManifest? = null): EdgeVisionModelRouter =
            EdgeVisionModelRouter(manifest, null, reason)

        /**
         * 从资源加载器（Android 为 AssetManager，JVM 单测为本地资源目录）加载并校验自研 ONNX 后端。
         * 任何异常都不会向上抛出，而是返回带原因的回退路由器。
         */
        fun loadFromAssets(assetLoader: (String) -> ByteArray?): EdgeVisionModelRouter {
            var manifest: VisionManifest? = null
            return try {
                val manifestBytes = assetLoader(MANIFEST_ASSET)
                    ?: return fallback("缺少模型清单 assets/$MANIFEST_ASSET")
                manifest = VisionManifest.parse(String(manifestBytes, Charsets.UTF_8))
                val m = manifest
                if (m.schema != 1) return fallback("模型清单 schema=${m.schema} 不受支持", m)
                if (m.inputShape.size != 4 || m.inputShape[0] != 1 || m.inputShape[2] != RgbTensorPreprocessor.INPUT_SIZE || m.inputShape[3] != RgbTensorPreprocessor.INPUT_SIZE) {
                    return fallback("模型输入规格 ${m.inputShape} 与端侧预处理（1x3x48x48）不一致", m)
                }
                val shotBytes = loadVerified(assetLoader, m.shot, m)
                val shotRuntime = OnnxMiniRuntime.load(shotBytes)
                if (shotRuntime.info.inputName != m.inputName || !shotRuntime.info.inputShape.contentEquals(m.inputShape.toIntArray())) {
                    return fallback("景别模型输入规格与清单不一致", m)
                }
                if (m.shot.output !in shotRuntime.info.outputNames) {
                    return fallback("景别模型缺少清单声明的输出 ${m.shot.output}（实际 ${shotRuntime.info.outputNames}）", m)
                }
                val aesBytes = loadVerified(assetLoader, m.aesthetics, m)
                val aesRuntime = OnnxMiniRuntime.load(aesBytes)
                if (aesRuntime.info.inputName != m.inputName || !aesRuntime.info.inputShape.contentEquals(m.inputShape.toIntArray())) {
                    return fallback("美学模型输入规格与清单不一致", m)
                }
                if (m.aesthetics.output !in aesRuntime.info.outputNames) {
                    return fallback("美学模型缺少清单声明的输出 ${m.aesthetics.output}（实际 ${aesRuntime.info.outputNames}）", m)
                }
                EdgeVisionModelRouter(m, OnnxCnnVisionBackend(m, shotRuntime, aesRuntime), null)
            } catch (t: Throwable) {
                fallback("模型加载失败：${t.message ?: t.javaClass.simpleName}", manifest)
            }
        }

        private fun loadVerified(assetLoader: (String) -> ByteArray?, entry: VisionModelEntry, manifest: VisionManifest): ByteArray {
            val path = "$ASSET_DIR/${entry.file}"
            val bytes = assetLoader(path) ?: throw OnnxMiniException("缺少模型文件 assets/$path")
            if (entry.bytes > 0 && bytes.size.toLong() != entry.bytes) {
                throw OnnxMiniException("模型文件 $path 长度 ${bytes.size} 与清单 ${entry.bytes} 不符")
            }
            val digest = sha256Hex(bytes)
            if (entry.sha256.isBlank() || !digest.equals(entry.sha256, ignoreCase = true)) {
                throw OnnxMiniException("模型文件 $path SHA-256 校验失败（清单 ${entry.sha256.take(12)}…，实际 ${digest.take(12)}…）")
            }
            return bytes
        }

        fun sha256Hex(bytes: ByteArray): String {
            val md = MessageDigest.getInstance("SHA-256").digest(bytes)
            val sb = StringBuilder(md.size * 2)
            for (b in md) sb.append(String.format("%02x", b.toInt() and 0xFF))
            return sb.toString()
        }
    }
}
