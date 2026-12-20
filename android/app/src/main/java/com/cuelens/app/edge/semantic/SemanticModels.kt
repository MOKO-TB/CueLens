package com.cuelens.app.edge.semantic

/**
 * 端侧 MobileCLIP 类图文语义检索的公共模型（纯 Kotlin，不依赖 Android）。
 *
 * 设计要点（可插拔 + 回退）：
 * - [SemanticEngineBackend] 是语义编码后端接口（文本 → 向量、图像/关键帧 → 向量）；当前唯一实现为
 *   [MobileClipSemanticBackend]（需真实资产 + [MobileClipModelRunner]）；未来可替换为其他端侧模型。
 * - [MobileClipModelRunner] 是模型前向推理的可插拔边界：本构建不内置 ONNX Runtime，默认注入
 *   [UnavailableMobileClipRunner]，因此后端如实报告未启用；把等价推理实现（如 ONNX Runtime Android）
 *   注入后在清单/资产校验通过时即可启用，无需改动缓存、检索、打分与界面路由。
 * - 任何环节不可用（缺资产 / 校验失败 / 无运行时 / 分词器失败 / 推理异常）都回退到现有 24 维特征 +
 *   关键词/标签打分，并在 [SemanticEngineInfo.statusText] 如实说明原因，不伪造语义效果。
 */

/** 与 Android 解耦的图片输入：ARGB_8888 像素（0xFFRRGGBB）+ 宽高。 */
class SemanticImageInput(
    val argbPixels: IntArray,
    val width: Int,
    val height: Int
) {
    init {
        require(width > 0 && height > 0) { "非法图像尺寸 ${width}x$height" }
        require(argbPixels.size >= width * height) { "像素数组长度 ${argbPixels.size} 小于 ${width}x$height" }
    }
}

/**
 * 检索打分校准参数（由桌面端 100 张真实评测得到，模型相关，随清单下发）：
 * 匹配对余弦均值约 0.257（p10 约 0.204），最佳错误类均值约 0.148（p90 约 0.177、最大约 0.201），
 * 故取 floor=0.12、ceil=0.34 保留高分区分辨率；配合 semanticWeight=0.85 时，纯语义得分 ≥ 0.28 约等价于 cos ≥ 0.1925。
 */
data class SemanticScoring(
    val cosFloor: Float = 0.12f,
    val cosCeil: Float = 0.34f,
    val semanticWeight: Float = 0.85f
) {
    /** 把原始余弦映射到 0..1：cos <= floor → 0，cos >= ceil → 1。 */
    fun calibrate(cos: Float): Float {
        val span = (cosCeil - cosFloor).coerceAtLeast(1e-4f)
        return ((cos - cosFloor) / span).coerceIn(0f, 1f)
    }
}

/** 供界面/透明度面板如实展示的引擎状态。 */
data class SemanticEngineInfo(
    val engineTag: String,
    val displayName: String,
    val modelId: String,
    val dimension: Int,
    /** true 表示当前检索由 MobileCLIP 类神经语义向量驱动；false 表示回退到 24 维低层特征 + 关键词/标签。 */
    val isNeuralSemantic: Boolean,
    /** 当前实际生效的后端是否已启用。 */
    val active: Boolean,
    /** 面向用户的一句话状态（含回退原因）。 */
    val statusText: String,
    /** 未启用原因；启用时为 null。 */
    val fallbackReason: String?,
    val scoring: SemanticScoring = SemanticScoring()
)

/** 可插拔语义编码后端接口。 */
interface SemanticEngineBackend {
    val info: SemanticEngineInfo
    /** 文本 → L2 归一化向量；空查询、后端未启用或推理失败返回 null。 */
    fun embedText(query: String): FloatArray?
    /** 单张图像 → L2 归一化向量；失败返回 null。 */
    fun embedImage(image: SemanticImageInput): FloatArray?
    /** 视频关键帧集合 → 归一化均值池化向量；失败返回 null。 */
    fun embedKeyframes(frames: List<SemanticImageInput>): FloatArray?
}

/**
 * MobileCLIP-S0 模型前向推理边界（可插拔）：
 * - `runVision(chw)`：输入 3×256×256 NCHW float32（/255），输出 512 维原始 `image_embeds`（未归一化）；
 * - `runText(inputIds)`：输入长度 77 的 int 数组（BOS…EOS + pad 0），输出 512 维原始 `text_embeds`。
 * 实现应保证线程安全或自行加锁；返回 null 表示单次推理失败（上层按失败回退，不写入缓存）。
 */
interface MobileClipModelRunner {
    val runnerId: String
    val available: Boolean
    val unavailableReason: String?
    fun runVision(chw: FloatArray): FloatArray?
    fun runText(inputIds: IntArray): FloatArray?
}

/** 默认占位实现：当前构建未集成端侧 ONNX 推理运行时，如实报告不可用原因。 */
class UnavailableMobileClipRunner(private val reason: String) : MobileClipModelRunner {
    override val runnerId: String = "unavailable"
    override val available: Boolean = false
    override val unavailableReason: String = reason
    override fun runVision(chw: FloatArray): FloatArray? = null
    override fun runText(inputIds: IntArray): FloatArray? = null
}
