package com.cuelens.app

import com.cuelens.app.edge.semantic.MobileClipModelRunner
import com.cuelens.app.edge.semantic.MobileClipSemanticBackend
import com.cuelens.app.edge.semantic.MobileClipAssetProbe
import com.cuelens.app.edge.semantic.MobileClipAssetState
import com.cuelens.app.edge.semantic.MobileClipBpeTokenizer
import org.json.JSONArray
import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * MobileCLIP 语义检索 JVM 单测的公共夹具：读取真实黄金数据（`android/app/src/test/resources/edge_mobileclip/`），
 * 并提供按输入哈希查表返回真实 ONNX 模型原始输出的 [GoldenLookupRunner]。
 *
 * 黄金数据由 `tools/mobileclip/export_android_golden.py` 生成（桌面 onnxruntime 1.32 CPU 对真实
 * MobileCLIP-S0 ONNX 模型的输出），因此单测覆盖了「真实分词器 + 真实预处理 + 真实模型输出」的完整链路，
 * 仅端侧 ONNX 执行本身未在 Android 上运行（见交付说明）。
 */
class GoldenLookupRunner(
    private val visionByChwSha: Map<String, FloatArray>,
    private val textByIdsSha: Map<String, FloatArray>
) : MobileClipModelRunner {
    override val runnerId: String = "golden-lookup"
    override val available: Boolean = true
    override val unavailableReason: String? = null

    var visionCalls: Int = 0
    var textCalls: Int = 0
    var failAll: Boolean = false
    val seenTextQueries = ArrayList<String>()

    override fun runVision(chw: FloatArray): FloatArray? {
        visionCalls++
        if (failAll) return null
        if (chw.size != 3 * 256 * 256) return null
        val u8 = ByteArray(chw.size) { i -> Math.round(chw[i] * 255f).toByte() }
        return visionByChwSha[MobileClipTestData.sha256Hex(u8)]?.copyOf()
    }

    override fun runText(inputIds: IntArray): FloatArray? {
        textCalls++
        if (failAll) return null
        val bb = ByteBuffer.allocate(inputIds.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        for (id in inputIds) bb.putInt(id)
        return textByIdsSha[MobileClipTestData.sha256Hex(bb.array())]?.copyOf()
    }
}

object MobileClipTestData {
    const val RES_DIR = "edge_mobileclip"

    val golden: JSONObject by lazy {
        JSONObject(String(resourceBytes("$RES_DIR/golden.json"), Charsets.UTF_8))
    }

    val tokenizer: MobileClipBpeTokenizer by lazy {
        MobileClipBpeTokenizer.fromTokenizerJson(resourceBytes("$RES_DIR/tokenizer.json"))
    }

    val runner: GoldenLookupRunner by lazy { buildRunner(golden) }

    fun resourceBytes(path: String): ByteArray {
        val stream = MobileClipTestData::class.java.classLoader!!.getResourceAsStream(path)
            ?: error("缺少测试资源 $path（是否已运行 export_android_golden.py？）")
        return stream.use { it.readBytes() }
    }

    fun sha256Hex(bytes: ByteArray): String = MobileClipAssetProbe.sha256Hex(bytes)

    fun sha256Hex(text: String): String = sha256Hex(text.toByteArray(Charsets.UTF_8))

    fun images(g: JSONObject = golden): List<JSONObject> {
        val arr = g.getJSONArray("images")
        return List(arr.length()) { arr.getJSONObject(it) }
    }

    fun texts(g: JSONObject = golden): List<JSONObject> {
        val arr = g.getJSONArray("texts")
        return List(arr.length()) { arr.getJSONObject(it) }
    }

    fun floats(arr: JSONArray): FloatArray = FloatArray(arr.length()) { arr.getDouble(it).toFloat() }

    fun ints(arr: JSONArray): IntArray = IntArray(arr.length()) { arr.getInt(it) }

    fun encodePadded(text: String): IntArray = tokenizer.encodePadded(text, 77)

    fun idsSha256(ids: IntArray): String {
        val bb = ByteBuffer.allocate(ids.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        for (id in ids) bb.putInt(id)
        return sha256Hex(bb.array())
    }

    /**
     * 读取原始 RGB 字节资源（H×W×3，由 export_android_golden.py 写出的无损像素）→ ARGB_8888 像素数组
     * （与 Android Bitmap.getPixels 排布一致，alpha 固定为 0xFF）。测试运行在 JVM 上不依赖 javax.imageio。
     */
    fun decodeRgb(file: String, width: Int, height: Int): IntArray {
        val bytes = resourceBytes("$RES_DIR/$file")
        require(bytes.size == width * height * 3) { "$file 字节数 ${bytes.size} 与 ${width}x${height}x3 不符" }
        val pixels = IntArray(width * height)
        for (i in pixels.indices) {
            val r = bytes[i * 3].toInt() and 0xFF
            val g = bytes[i * 3 + 1].toInt() and 0xFF
            val b = bytes[i * 3 + 2].toInt() and 0xFF
            pixels[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
        return pixels
    }

    /** 对基础图应用「中心裁切 88% + 水平翻转」（与 export_android_golden.py 的 augment_rgb 一致）。 */
    fun augmentCenterCropFlip88(pixels: IntArray, w: Int, h: Int): Triple<IntArray, Int, Int> {
        val ch = Math.round(h * 0.88).toInt()
        val cw = Math.round(w * 0.88).toInt()
        val top = (h - ch) / 2
        val left = (w - cw) / 2
        val out = IntArray(ch * cw)
        for (y in 0 until ch) {
            for (x in 0 until cw) {
                out[y * cw + x] = pixels[(top + y) * w + (left + (cw - 1 - x))]
            }
        }
        return Triple(out, cw, ch)
    }

    fun rgbBytes(pixels: IntArray): ByteArray {
        val out = ByteArray(pixels.size * 3)
        for (i in pixels.indices) {
            val c = pixels[i]
            out[i * 3] = ((c shr 16) and 0xFF).toByte()
            out[i * 3 + 1] = ((c shr 8) and 0xFF).toByte()
            out[i * 3 + 2] = (c and 0xFF).toByte()
        }
        return out
    }

    fun chwU8(chw: FloatArray): ByteArray = ByteArray(chw.size) { i -> Math.round(chw[i] * 255f).toByte() }

    fun buildRunner(g: JSONObject): GoldenLookupRunner {
        val vision = HashMap<String, FloatArray>()
        for (img in images(g)) {
            vision[img.getString("preprocessSha256")] = floats(img.getJSONArray("rawEmbedding"))
        }
        val text = HashMap<String, FloatArray>()
        for (t in texts(g)) {
            text[t.getString("inputIdsSha256")] = floats(t.getJSONArray("rawEmbedding"))
        }
        return GoldenLookupRunner(vision, text)
    }

    /** 用真实分词器缓存构建 Ready 资产状态（模型文件由 GoldenLookupRunner 按输入哈希代替执行）。 */
    fun readyAssets(g: JSONObject = golden, tokenizerBytes: ByteArray = resourceBytes("$RES_DIR/tokenizer.json")): MobileClipAssetState.Ready {
        val manifestJson = """
            {
              "schema": 1,
              "modelFamily": "MobileCLIP-S0",
              "modelId": "mobileclip_s0_test_v1",
              "displayName": "MobileCLIP-S0 单元测试",
              "engineTag": "MobileCLIP-S0 · 测试",
              "fallbackTag": "Edge24D 低层视觉特征（MobileCLIP 未启用，回退）",
              "dimension": 512,
              "imageSize": 256,
              "contextLength": 77,
              "files": {
                "vision": {"file": "vision_fp32.onnx", "sha256": "${g.getJSONObject("model").getString("visionSha256")}", "bytes": 1},
                "text": {"file": "text_int8.onnx", "sha256": "${g.getJSONObject("model").getString("textSha256")}", "bytes": 1},
                "tokenizer": {"file": "tokenizer.json", "sha256": "${g.getJSONObject("model").getString("tokenizerSha256")}", "bytes": ${tokenizerBytes.size}}
              },
              "scoring": {"cosFloor": 0.12, "cosCeil": 0.34, "semanticWeight": 0.85},
              "license": "Apple AMLR（测试）",
              "usageRestriction": "仅限非商业科研/学术（测试）",
              "notes": "JVM 单测用清单"
            }
        """.trimIndent()
        val manifest = com.cuelens.app.edge.semantic.MobileClipManifest.parse(manifestJson)
        return MobileClipAssetState.Ready(manifest, tokenizerBytes)
    }

    fun backend(
        assetState: MobileClipAssetState = readyAssets(),
        modelRunner: MobileClipModelRunner = runner
    ): MobileClipSemanticBackend = MobileClipSemanticBackend(assetState, modelRunner)

    /** golden.json 中 512 维原始输出 → 归一化参考值（Float64 精度计算后转 Float）。 */
    fun normalized(raw: FloatArray): FloatArray {
        var sum = 0.0
        for (x in raw) sum += x.toDouble() * x.toDouble()
        val n = kotlin.math.sqrt(sum)
        return FloatArray(raw.size) { i -> (raw[i] / n).toFloat() }
    }

    fun cosine(a: FloatArray, b: FloatArray): Double {
        var dot = 0.0
        var na = 0.0
        var nb = 0.0
        for (i in a.indices) {
            dot += a[i].toDouble() * b[i].toDouble()
            na += a[i].toDouble() * a[i].toDouble()
            nb += b[i].toDouble() * b[i].toDouble()
        }
        return dot / (kotlin.math.sqrt(na) * kotlin.math.sqrt(nb))
    }
}
