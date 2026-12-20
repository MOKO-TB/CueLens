package com.cuelens.app

import com.cuelens.app.edge.EdgeFrameAnalyzer
import com.cuelens.app.edge.onnx.OnnxMiniException
import com.cuelens.app.edge.onnx.OnnxMiniRuntime
import com.cuelens.app.edge.vision.EdgeVisionModelRouter
import com.cuelens.app.edge.vision.RgbTensorPreprocessor
import com.cuelens.app.model.FrameMetrics
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.util.Base64
import kotlin.math.abs

/**
 * 自研端侧景别/美学 ONNX 模型（纯 Kotlin 最小运行时 + 可插拔路由器 + 回退）的 JVM 单测。
 *
 * 黄金向量来自 `android/app/src/test/resources/edge_vision_golden.json`（由 Python onnxruntime 1.32 对同一批
 * INT8 ONNX 模型与 48×48 输入计算），用于验证 Kotlin 端解析、QDQ 算子执行与预处理同训练/导出实现一致。
 */
class EdgeVisionOnnxRuntimeTest {

    // ------------------------------------------------------------------
    // 公共读取工具
    // ------------------------------------------------------------------

    private fun assetsDir(): File {
        val candidates = listOf("src/main/assets", "app/src/main/assets", "../app/src/main/assets")
        return candidates.map { File(it) }.firstOrNull { File(it, "edge_vision/manifest.json").isFile }
            ?: error("找不到 app/src/main/assets（当前目录 ${File(".").absolutePath}）")
    }

    private fun realAssetLoader(): (String) -> ByteArray? {
        val base = assetsDir()
        return { path -> File(base, path).takeIf { it.isFile }?.readBytes() }
    }

    private fun golden(): JSONObject {
        val stream = javaClass.classLoader!!.getResourceAsStream("edge_vision_golden.json")
            ?: error("缺少测试资源 edge_vision_golden.json")
        return JSONObject(stream.use { it.readBytes().toString(Charsets.UTF_8) })
    }

    /** 48×48×3 uint8 RGB（base64）→ ARGB_8888 像素数组。 */
    private fun decodeGridToArgb(b64: String): IntArray {
        val bytes = Base64.getDecoder().decode(b64)
        assertEquals(RgbTensorPreprocessor.INPUT_SIZE * RgbTensorPreprocessor.INPUT_SIZE * 3, bytes.size)
        return IntArray(RgbTensorPreprocessor.INPUT_SIZE * RgbTensorPreprocessor.INPUT_SIZE) { i ->
            (0xFF shl 24) or
                ((bytes[i * 3].toInt() and 0xFF) shl 16) or
                ((bytes[i * 3 + 1].toInt() and 0xFF) shl 8) or
                (bytes[i * 3 + 2].toInt() and 0xFF)
        }
    }

    /** 与 Python `rgb_u8_to_chw` 相同：48×48 uint8 RGB 网格 → 3×48×48 float（/255）。 */
    private fun gridToChw(grid: IntArray): FloatArray {
        val plane = RgbTensorPreprocessor.INPUT_SIZE * RgbTensorPreprocessor.INPUT_SIZE
        val out = FloatArray(3 * plane)
        for (i in 0 until plane) {
            val c = grid[i]
            out[i] = ((c shr 16) and 0xFF) / 255f
            out[plane + i] = ((c shr 8) and 0xFF) / 255f
            out[2 * plane + i] = (c and 0xFF) / 255f
        }
        return out
    }

    // ------------------------------------------------------------------
    // 1. 真实资产可加载，来源/版本/校验字段完整
    // ------------------------------------------------------------------

    @Test
    fun realAssetsExposeVerifiedSourceAndVersion() {
        val router = EdgeVisionModelRouter.loadFromAssets(realAssetLoader())
        assertTrue("应启用自研 ONNX 后端：${router.statusDescription}", router.isOnnxActive)
        assertNull(router.fallbackReason)
        val manifest = router.manifest!!
        assertEquals(1, manifest.schema)
        assertEquals("1.0.0", manifest.modelVersion)
        assertEquals("EdgeONNX-CNN v1.0.0 (自研景别/美学·INT8·端侧)", manifest.engineTag)
        assertEquals(manifest.engineTag, router.engineTag)
        assertEquals("1.0.0", router.modelVersion)
        assertTrue(router.statusDescription.contains("已启用"))
        assertTrue(router.statusDescription.contains("1.0.0"))
        assertEquals(FrameMetrics.ENGINE_ONNX_CNN_PREFIX, "EdgeONNX-CNN")
        assertEquals(listOf(1, 3, 48, 48), manifest.inputShape)
        assertEquals(listOf("WIDE", "MEDIUM", "CLOSE_UP"), manifest.shotClasses)
        assertTrue(manifest.shotMetricSummary.contains("OOF"))
        assertTrue(manifest.aestheticsMetricSummary.contains("SROCC"))
        assertTrue(manifest.license.isNotBlank())
        assertTrue(manifest.usageRestriction.contains("非商业"))
        // 清单、模型文件均带 SHA-256 且与磁盘字节一致
        val loader = realAssetLoader()
        assertEquals(manifest.shot.sha256, EdgeVisionModelRouter.sha256Hex(loader("edge_vision/${manifest.shot.file}")!!))
        assertEquals(manifest.aesthetics.sha256, EdgeVisionModelRouter.sha256Hex(loader("edge_vision/${manifest.aesthetics.file}")!!))
        assertTrue(manifest.fallbackTag.contains(FrameMetrics.ENGINE_INT8_V2))
    }

    // ------------------------------------------------------------------
    // 2. RGB 预处理与 Python 参考实现一致
    // ------------------------------------------------------------------

    @Test
    fun rgbPreprocessingMatchesPythonGolden() {
        val cases = golden().getJSONArray("preprocessCases")
        assertTrue(cases.length() >= 4)
        val plane = RgbTensorPreprocessor.INPUT_SIZE * RgbTensorPreprocessor.INPUT_SIZE
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            val w = c.getInt("width")
            val h = c.getInt("height")
            val src = Base64.getDecoder().decode(c.getString("srcRgbB64"))
            val expected = Base64.getDecoder().decode(c.getString("expectedGridB64"))
            assertEquals(w * h * 3, src.size)
            assertEquals(plane * 3, expected.size)
            val pixels = IntArray(w * h) { idx ->
                (0xFF shl 24) or
                    ((src[idx * 3].toInt() and 0xFF) shl 16) or
                    ((src[idx * 3 + 1].toInt() and 0xFF) shl 8) or
                    (src[idx * 3 + 2].toInt() and 0xFF)
            }
            val chw = RgbTensorPreprocessor.chwFromArgbPixels(pixels, w, h)
            assertEquals(3 * plane, chw.size)
            var maxDiff = 0f
            for (j in 0 until plane) {
                for (ch in 0 until 3) {
                    val exp = (expected[j * 3 + ch].toInt() and 0xFF) / 255f
                    maxDiff = maxOf(maxDiff, abs(chw[ch * plane + j] - exp))
                }
            }
            assertTrue("预处理样例 ${c.getString("name")} 最大误差 $maxDiff 超过 1e-6", maxDiff <= 1e-6f)
        }
    }

    // ------------------------------------------------------------------
    // 3. YUV_420_888 采样：步长/交错布局/旋转方向
    // ------------------------------------------------------------------

    @Test
    fun yuvSamplingHandlesStridesAndUniformColor() {
        val w = 16
        val h = 8
        val cw = (w + 1) / 2
        val chh = (h + 1) / 2
        val y = ByteArray(w * h) { 100.toByte() }
        // NV21 风格交错色度平面：pixelStride=2，奇数位是无效字节，必须被跳过
        val u = ByteArray(cw * chh * 2) { i -> if (i % 2 == 0) 150.toByte() else 99.toByte() }
        val v = ByteArray(cw * chh * 2) { i -> if (i % 2 == 0) 200.toByte() else 17.toByte() }
        val out = RgbTensorPreprocessor.sampleYuv420ToChw(
            ByteBuffer.wrap(y), ByteBuffer.wrap(u), ByteBuffer.wrap(v),
            yRowStride = w, yPixelStride = 1,
            uRowStride = cw * 2, uPixelStride = 2,
            vRowStride = cw * 2, vPixelStride = 2,
            width = w, height = h, rotationDegrees = 0
        )
        val plane = 48 * 48
        assertEquals(3 * plane, out.size)
        // BT.601：Y=100, Cb=22, Cr=72 → R=201, G=41, B=139
        val expR = 201f / 255f
        val expG = 41f / 255f
        val expB = 139f / 255f
        for (i in 0 until plane) {
            assertTrue("R[$i]=${out[i]}", abs(out[i] - expR) <= 0.6f / 255f)
            assertTrue("G[$i]=${out[plane + i]}", abs(out[plane + i] - expG) <= 0.6f / 255f)
            assertTrue("B[$i]=${out[2 * plane + i]}", abs(out[2 * plane + i] - expB) <= 0.6f / 255f)
        }
    }

    @Test
    fun yuvSamplingRotationMatchesDisplayOrientation() {
        val w = 16
        val h = 8
        val cw = (w + 1) / 2
        val chh = (h + 1) / 2
        // 源画面左半亮（Y=220）、右半暗（Y=30），色度中性 → RGB 灰度即亮度
        val y = ByteArray(w * h) { i ->
            val x = i % w
            (if (x < w / 2) 220 else 30).toByte()
        }
        val u = ByteArray(cw * chh) { 128.toByte() }
        val v = ByteArray(cw * chh) { 128.toByte() }
        val plane = 48 * 48
        fun sampleAt(out: FloatArray, ox: Int, oy: Int): Float = out[oy * 48 + ox]

        for (rot in listOf(0, 90, 180, 270)) {
            val out = RgbTensorPreprocessor.sampleYuv420ToChw(
                ByteBuffer.wrap(y), ByteBuffer.wrap(u), ByteBuffer.wrap(v),
                w, 1, cw, 1, cw, 1, w, h, rot
            )
            // 源左半（亮）在顺时针旋转后的显示位置：0°→左；90°→上；180°→右；270°→下
            val bright: Float
            val dark: Float
            when (rot) {
                0 -> {
                    bright = sampleAt(out, 6, 24); dark = sampleAt(out, 42, 24)
                }
                90 -> {
                    bright = sampleAt(out, 24, 6); dark = sampleAt(out, 24, 42)
                }
                180 -> {
                    bright = sampleAt(out, 42, 24); dark = sampleAt(out, 6, 24)
                }
                else -> {
                    bright = sampleAt(out, 24, 42); dark = sampleAt(out, 24, 6)
                }
            }
            assertTrue("rot=$rot 亮区应≈220/255，实际 $bright", abs(bright - 220f / 255f) < 0.02f)
            assertTrue("rot=$rot 暗区应≈30/255，实际 $dark", abs(dark - 30f / 255f) < 0.02f)
            // 每个输出像素三通道一致（色度中性）
            for (i in 0 until plane) {
                assertTrue(abs(out[i] - out[plane + i]) < 1e-5f)
                assertTrue(abs(out[i] - out[2 * plane + i]) < 1e-5f)
            }
        }
    }

    // ------------------------------------------------------------------
    // 4. 纯 Kotlin 最小 ONNX 运行时 vs onnxruntime 黄金输出
    // ------------------------------------------------------------------

    @Test
    fun int8OnnxOutputsMatchOnnxRuntimeGolden() {
        val loader = realAssetLoader()
        val shotRt = OnnxMiniRuntime.load(loader("edge_vision/shot_scale_int8.onnx")!!)
        val aesRt = OnnxMiniRuntime.load(loader("edge_vision/aesthetics_int8.onnx")!!)

        assertEquals("input", shotRt.info.inputName)
        assertEquals("input", aesRt.info.inputName)
        assertArrayEqualsInt(intArrayOf(1, 3, 48, 48), shotRt.info.inputShape)
        assertArrayEqualsInt(intArrayOf(1, 3, 48, 48), aesRt.info.inputShape)
        assertTrue(shotRt.info.opsetVersion in 13L..18L)
        assertTrue("应包含 INT8/UINT8 量化权重", shotRt.info.int8InitializerCount >= 6)
        assertTrue("应包含 QuantizeLinear 节点", shotRt.info.quantizeLinearCount >= 3)
        assertTrue(shotRt.info.opTypes.all { it in OnnxMiniRuntime.SUPPORTED_OPS })
        assertEquals(listOf("logits", "probs"), shotRt.info.outputNames)
        assertEquals(listOf("score01"), aesRt.info.outputNames)
        assertArrayEqualsInt(intArrayOf(1, 3), shotRt.info.outputShapes["probs"]!!)
        assertArrayEqualsInt(intArrayOf(1, 1), aesRt.info.outputShapes["score01"]!!)

        val g = golden()
        val tolerances = g.getJSONObject("tolerances")
        val tolProb = tolerances.getDouble("probAbs").toFloat()
        val tolLogit = tolerances.getDouble("logitsAbs").toFloat()
        val tolScore = tolerances.getDouble("score01Abs").toFloat()
        val cases = g.getJSONArray("modelCases")
        assertTrue("至少 4 个黄金样例", cases.length() >= 4)
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            val name = c.getString("name")
            val chw = gridToChw(decodeGridToArgb(c.getString("gridB64")))
            val shotOut = shotRt.run(chw)
            val probs = shotOut["probs"]!!
            val logits = shotOut["logits"]!!
            val expProbs = c.getJSONArray("expectedShotProbabilities")
            val expLogits = c.getJSONArray("expectedShotLogits")
            assertEquals(3, probs.size)
            var sum = 0f
            var best = 0
            for (k in 0 until 3) {
                sum += probs[k]
                assertTrue("$name probs[$k]=${probs[k]} vs ${expProbs.getDouble(k)}", abs(probs[k] - expProbs.getDouble(k).toFloat()) <= tolProb)
                assertTrue("$name logits[$k]=${logits[k]} vs ${expLogits.getDouble(k)}", abs(logits[k] - expLogits.getDouble(k).toFloat()) <= tolLogit)
                if (probs[k] > probs[best]) best = k
            }
            assertEquals("$name 概率和应为 1", 1f, sum, 1e-4f)
            assertEquals("$name 景别类别", c.getString("expectedShotClass"), listOf("WIDE", "MEDIUM", "CLOSE_UP")[best])

            val score01 = aesRt.run(chw)["score01"]!![0]
            assertTrue("$name score01=$score01 vs ${c.getDouble("expectedScore01")}", abs(score01 - c.getDouble("expectedScore01").toFloat()) <= tolScore)
            assertEquals("$name 美观分", c.getInt("expectedAestheticScore"), Math.round(score01 * 100f).coerceIn(0, 100))
        }
    }

    // ------------------------------------------------------------------
    // 5. 路由器端到端：48×48 网格经纯 Kotlin 预处理 → ONNX → 结果与黄金一致
    // ------------------------------------------------------------------

    @Test
    fun routerEndToEndMatchesGoldenAndHonestSourceTag() {
        val router = EdgeVisionModelRouter.loadFromAssets(realAssetLoader())
        assertTrue(router.isOnnxActive)
        val g = golden()
        val tolProb = g.getJSONObject("tolerances").getDouble("probAbs").toFloat()
        val cases = g.getJSONArray("modelCases")
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            val pixels = decodeGridToArgb(c.getString("gridB64"))
            // 走真实端侧入口：ARGB 像素 → 归一化 CHW
            val chw = RgbTensorPreprocessor.chwFromArgbPixels(pixels, 48, 48)
            val exp = gridToChw(pixels)
            for (k in chw.indices) assertTrue(abs(chw[k] - exp[k]) <= 1e-7f)
            val pred = router.predict(chw)
            assertNotNull("样例 ${c.getString("name")} 应有预测", pred)
            pred!!
            assertEquals(c.getString("expectedShotClass"), pred.shot.shotType.name)
            assertEquals(c.getInt("expectedAestheticScore"), pred.aesthetic.score)
            assertEquals(router.engineTag, pred.modelTag)
            assertTrue(pred.shot.confidence in 0f..1f)
            assertEquals(3, pred.shot.probabilities.size)
            val expProbs = c.getJSONArray("expectedShotProbabilities")
            for (k in 0 until 3) {
                assertTrue(abs(pred.shot.probabilities[k] - expProbs.getDouble(k).toFloat()) <= tolProb)
            }
            assertTrue(pred.latencyMs >= 0f)
            // 推理成功后路由器仍处于启用状态
            assertTrue(router.isOnnxActive)
            assertNull(router.lastInferenceError)
        }
    }

    // ------------------------------------------------------------------
    // 6. 回退：缺清单 / 缺模型 / 篡改字节 / 非法模型 → 如实回退标签与原因
    // ------------------------------------------------------------------

    @Test
    fun missingOrTamperedAssetsFallBackHonestly() {
        val base = realAssetLoader()
        val manifestPath = EdgeVisionModelRouter.MANIFEST_ASSET
        val shotPath = "edge_vision/shot_scale_int8.onnx"

        // 6.1 缺少清单 → 默认回退标签
        val noManifest = EdgeVisionModelRouter.loadFromAssets { path -> if (path == manifestPath) null else base(path) }
        assertFalse(noManifest.isOnnxActive)
        assertNull(noManifest.manifest)
        assertEquals(EdgeVisionModelRouter.DEFAULT_FALLBACK_TAG, noManifest.engineTag)
        assertTrue(noManifest.engineTag.contains(FrameMetrics.ENGINE_INT8_V2))
        assertTrue(noManifest.statusDescription.contains("缺少模型清单"))
        assertNull(noManifest.predict(FloatArray(RgbTensorPreprocessor.INPUT_ELEMENTS)))

        // 6.2 缺少模型文件 → 使用清单里的回退标签
        val noModel = EdgeVisionModelRouter.loadFromAssets { path -> if (path == shotPath) null else base(path) }
        assertFalse(noModel.isOnnxActive)
        assertEquals("EdgeINT8-MLP + FaceGuard（自研 ONNX 未启用，回退）", noModel.engineTag)
        assertTrue(noModel.fallbackReason!!.contains("缺少模型文件"))
        assertNull(noModel.predict(FloatArray(RgbTensorPreprocessor.INPUT_ELEMENTS)))

        // 6.3 模型字节被篡改（长度不变但内容变化）→ SHA-256 校验失败
        val tampered = EdgeVisionModelRouter.loadFromAssets { path ->
            val bytes = base(path)
            if (path == shotPath && bytes != null) {
                bytes.copyOf().also { it[it.size / 2] = (it[it.size / 2].toInt() xor 0x5A).toByte() }
            } else {
                bytes
            }
        }
        assertFalse(tampered.isOnnxActive)
        assertTrue(tampered.fallbackReason!!, tampered.fallbackReason!!.contains("SHA-256"))
        assertEquals("EdgeINT8-MLP + FaceGuard（自研 ONNX 未启用，回退）", tampered.engineTag)
        assertNull(tampered.predict(FloatArray(RgbTensorPreprocessor.INPUT_ELEMENTS)))

        // 6.4 模型文件与清单 SHA 一致但内容不是合法 ONNX → 加载失败并回退
        val garbage = ByteArray(64) { (it * 7 + 3).toByte() }
        val manifestObj = JSONObject(String(base(manifestPath)!!, Charsets.UTF_8))
        manifestObj.getJSONObject("shot").put("sha256", EdgeVisionModelRouter.sha256Hex(garbage))
        manifestObj.getJSONObject("shot").put("bytes", garbage.size)
        val badOnnx = EdgeVisionModelRouter.loadFromAssets { path ->
            when (path) {
                shotPath -> garbage
                manifestPath -> manifestObj.toString().toByteArray(Charsets.UTF_8)
                else -> base(path)
            }
        }
        assertFalse(badOnnx.isOnnxActive)
        assertTrue(badOnnx.fallbackReason!!, badOnnx.fallbackReason!!.startsWith("模型加载失败"))
        assertNull(badOnnx.predict(FloatArray(RgbTensorPreprocessor.INPUT_ELEMENTS)))
    }

    // ------------------------------------------------------------------
    // 7. 推理期非法输入 → 单次失败即停用 ONNX 并回落
    // ------------------------------------------------------------------

    @Test
    fun invalidInputDisablesOnnxAndFallsBack() {
        val router = EdgeVisionModelRouter.loadFromAssets(realAssetLoader())
        assertTrue(router.isOnnxActive)
        val tagBefore = router.engineTag
        assertTrue(tagBefore.startsWith("EdgeONNX-CNN"))
        assertNull(router.predict(FloatArray(7)))
        assertFalse(router.isOnnxActive)
        assertNotNull(router.fallbackReason)
        assertTrue(router.fallbackReason!!.contains("输入维度不符"))
        assertTrue(router.lastInferenceError!!.contains("输入维度不符"))
        assertEquals("EdgeINT8-MLP + FaceGuard（自研 ONNX 未启用，回退）", router.engineTag)
        assertTrue(router.statusDescription.contains("回退"))
        // 停用后即使输入合法也不再返回预测（保持确定性回退，不做半恢复）
        assertNull(router.predict(FloatArray(RgbTensorPreprocessor.INPUT_ELEMENTS)))
        assertEquals("", router.modelVersion)
    }

    // ------------------------------------------------------------------
    // 8. 最小运行时/解析器拒绝不支持的图与损坏数据
    // ------------------------------------------------------------------

    @Test
    fun miniRuntimeRejectsUnsupportedGraphsAndGarbage() {
        // 8.1 空数据 / 垃圾数据
        assertThrowsOnnx { OnnxMiniRuntime.load(ByteArray(0)) }
        assertThrowsOnnx { OnnxMiniRuntime.load(byteArrayOf(0x0F, 0x7F, 0x01, 0x02)) }
        // 8.2 旧 opset
        val oldOpset = MiniModelBuilder.model(opset = 9, opType = null)
        try {
            OnnxMiniRuntime.load(oldOpset)
            fail("opset 9 应被拒绝")
        } catch (e: OnnxMiniException) {
            assertTrue(e.message!!, e.message!!.contains("opset"))
        }
        // 8.3 不在算子白名单内的 MatMul
        val matmul = MiniModelBuilder.model(opset = 17, opType = "MatMul")
        try {
            OnnxMiniRuntime.load(matmul)
            fail("MatMul 应被拒绝")
        } catch (e: OnnxMiniException) {
            assertTrue(e.message!!, e.message!!.contains("不支持的算子"))
            assertTrue(e.message!!, e.message!!.contains("MatMul"))
        }
        // 8.4 解析器对无 graph 的模型抛出明确异常
        try {
            com.cuelens.app.edge.onnx.OnnxProtoParser.parse(MiniModelBuilder.model(opset = 17, opType = null, withGraph = false))
            fail("缺少 graph 应被拒绝")
        } catch (e: OnnxMiniException) {
            assertTrue(e.message!!, e.message!!.contains("graph"))
        }
    }

    // ------------------------------------------------------------------
    // 断言辅助
    // ------------------------------------------------------------------

    private fun assertThrowsOnnx(block: () -> Unit) {
        try {
            block()
            fail("应抛出 OnnxMiniException")
        } catch (_: OnnxMiniException) {
            // expected
        }
    }

    private fun assertArrayEqualsInt(expected: IntArray, actual: IntArray) {
        assertEquals(expected.toList(), actual.toList())
    }

    /** 仅用于单测的最小 ONNX protobuf 构造器（验证解析/白名单拒收路径）。 */
    private class Pb {
        private val out = ByteArrayOutputStream()
        fun varint(v: Long) {
            var x = v
            while (true) {
                if (x and 0x7FL.inv() == 0L) {
                    out.write(x.toInt())
                    return
                }
                out.write(((x and 0x7F) or 0x80).toInt())
                x = x ushr 7
            }
        }

        fun tag(field: Int, wire: Int) = varint(((field shl 3) or wire).toLong())
        fun int(field: Int, v: Long) {
            tag(field, 0)
            varint(v)
        }

        fun bytes(field: Int, b: ByteArray) {
            tag(field, 2)
            varint(b.size.toLong())
            out.write(b)
        }

        fun str(field: Int, s: String) = bytes(field, s.toByteArray(Charsets.UTF_8))
        fun msg(field: Int, child: Pb) = bytes(field, child.toByteArray())
        fun toByteArray(): ByteArray = out.toByteArray()
    }

    private object MiniModelBuilder {
        private fun tensorType(dims: IntArray): Pb {
            val shape = Pb()
            for (d in dims) {
                val dim = Pb()
                dim.int(1, d.toLong())
                shape.msg(1, dim)
            }
            val tt = Pb()
            tt.int(1, 1L) // FLOAT
            tt.msg(2, shape)
            val tp = Pb()
            tp.msg(1, tt)
            return tp
        }

        private fun valueInfo(name: String, dims: IntArray): Pb {
            val v = Pb()
            v.str(1, name)
            v.msg(2, tensorType(dims))
            return v
        }

        fun model(opset: Long, opType: String?, withGraph: Boolean = true): ByteArray {
            val m = Pb()
            m.int(1, 7L) // ir_version
            if (withGraph) {
                val g = Pb()
                if (opType != null) {
                    val node = Pb()
                    node.str(1, "input")
                    node.str(2, "out")
                    node.str(3, "n0")
                    node.str(4, opType)
                    g.msg(1, node)
                }
                g.str(2, "g")
                g.msg(11, valueInfo("input", intArrayOf(1, 3, 48, 48)))
                g.msg(12, valueInfo("out", intArrayOf(1, 3)))
                m.msg(7, g)
            }
            val opsetMsg = Pb()
            opsetMsg.int(2, opset)
            m.msg(8, opsetMsg)
            return m.toByteArray()
        }
    }
}
