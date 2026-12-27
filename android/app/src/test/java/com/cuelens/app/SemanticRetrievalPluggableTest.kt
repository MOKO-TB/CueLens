package com.cuelens.app

import com.cuelens.app.data.ClipEntity
import com.cuelens.app.edge.EdgeVisualSemanticEngine
import com.cuelens.app.edge.semantic.MobileClipAssetProbe
import com.cuelens.app.edge.semantic.MobileClipAssetState
import com.cuelens.app.edge.semantic.MobileClipManifest
import com.cuelens.app.edge.semantic.MobileClipModelRunner
import com.cuelens.app.edge.semantic.MobileClipSemanticBackend
import com.cuelens.app.edge.semantic.SemanticEmbeddingCache
import com.cuelens.app.edge.semantic.SemanticImageInput
import com.cuelens.app.edge.semantic.SemanticRetrievalService
import com.cuelens.app.edge.semantic.SemanticScoring
import com.cuelens.app.edge.semantic.SemanticVectorMath
import com.cuelens.app.edge.semantic.UnavailableMobileClipRunner
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import kotlin.math.abs

/**
 * 端侧 MobileCLIP 图文语义检索（可插拔后端 + 本地缓存 + 回退 + 打分/排序）的 JVM 单测。
 *
 * 真实模型输出来自 `edge_mobileclip/golden.json`（桌面 onnxruntime 对真实 MobileCLIP-S0 ONNX 模型计算：
 * 视觉 = 官方权重导出 FP32，文本 = 官方导出后动态 INT8 量化）。JVM 单测通过 [GoldenLookupRunner] 在模型边界
 * 按输入哈希返回真实输出，从而验证「真实分词 → 真实预处理 → 归一化 → 缓存 → 检索/找相似 → 回退」全链路。
 */
class SemanticRetrievalPluggableTest {

    private val fingerprintOf: (ClipEntity) -> String = { "fp_${it.id}" }

    private fun clip(
        id: Long,
        filePath: String = "/virtual/$id.png",
        durationMs: Long = 3000L,
        tags: String = "",
        voiceNote: String = "",
        subtitleDraft: String = "",
        locationHint: String = "",
        embedding24: FloatArray? = null,
        shotType: String = "WIDE"
    ): ClipEntity = ClipEntity(
        id = id,
        projectId = 1L,
        filePath = filePath,
        durationMs = durationMs,
        shotType = shotType,
        sharpnessScore = 80,
        exposureScore = 80,
        stabilityScore = 80,
        engineTag = "test",
        voiceNote = voiceNote,
        locationHint = locationHint,
        subtitleDraft = subtitleDraft,
        visualTags = tags,
        visualEmbedding = embedding24?.let { SemanticVectorMath.encodeCsv(it, 5) } ?: ""
    )

    private fun tempCache(name: String): SemanticEmbeddingCache {
        val dir = Files.createTempDirectory("semantic_$name").toFile()
        return SemanticEmbeddingCache(File(dir, "semantic_embeddings.tsv"))
    }

    private fun imageInputFor(img: JSONObject, byId: Map<String, JSONObject>): SemanticImageInput {
        val (pixels, w, h) = if (!img.isNull("file")) {
            val iw = img.getInt("width")
            val ih = img.getInt("height")
            Triple(MobileClipTestData.decodeRgb(img.getString("file"), iw, ih), iw, ih)
        } else {
            val base = byId.getValue(img.getString("baseId"))
            val bw = base.getInt("width")
            val bh = base.getInt("height")
            val bp = MobileClipTestData.decodeRgb(base.getString("file"), bw, bh)
            MobileClipTestData.augmentCenterCropFlip88(bp, bw, bh)
        }
        return SemanticImageInput(pixels, w, h)
    }

    private fun assertClose(expected: Float, actual: Float, eps: Float, message: String) {
        assertTrue("$message：期望 $expected，实际 $actual", abs(expected - actual) <= eps)
    }

    // ------------------------------------------------------------------
    // 1. 资产探测与清单
    // ------------------------------------------------------------------

    private fun manifestJson(
        vision: ByteArray,
        text: ByteArray,
        tokenizer: ByteArray,
        dimension: Int = 512,
        cosFloor: Double = 0.12,
        cosCeil: Double = 0.34,
        schema: Int = 1
    ): String {
        fun sha(b: ByteArray) = MobileClipAssetProbe.sha256Hex(b)
        return """
            {
              "schema": $schema,
              "modelFamily": "MobileCLIP-S0",
              "modelId": "test_model_v1",
              "displayName": "测试清单",
              "engineTag": "MobileCLIP-S0 · 测试",
              "fallbackTag": "Edge24D 低层视觉特征（MobileCLIP 未启用，回退）",
              "dimension": $dimension,
              "imageSize": 256,
              "contextLength": 77,
              "files": {
                "vision": {"file": "vision_fp32.onnx", "sha256": "${sha(vision)}", "bytes": ${vision.size}},
                "text": {"file": "text_int8.onnx", "sha256": "${sha(text)}", "bytes": ${text.size}},
                "tokenizer": {"file": "tokenizer.json", "sha256": "${sha(tokenizer)}", "bytes": ${tokenizer.size}}
              },
              "scoring": {"cosFloor": $cosFloor, "cosCeil": $cosCeil, "semanticWeight": 0.85},
              "license": "Apple AMLR",
              "usageRestriction": "仅限非商业科研/学术",
              "notes": "probe test"
            }
        """.trimIndent()
    }

    @Test
    fun `asset probe accepts valid manifest and rejects missing tampered or malformed assets`() {
        val vision = "VISION-BYTES".toByteArray()
        val text = "TEXT-BYTES".toByteArray()
        val tok = "TOKENIZER-BYTES".toByteArray()
        val manifest = manifestJson(vision, text, tok).toByteArray()
        val files = mapOf(
            "${MobileClipAssetProbe.ASSET_DIR}/manifest.json" to manifest,
            "${MobileClipAssetProbe.ASSET_DIR}/vision_fp32.onnx" to vision,
            "${MobileClipAssetProbe.ASSET_DIR}/text_int8.onnx" to text,
            "${MobileClipAssetProbe.ASSET_DIR}/tokenizer.json" to tok
        )
        val loader: (String) -> ByteArray? = { files[it] }
        val state = MobileClipAssetProbe.probe(loader)
        assertTrue("合法清单应就绪：${state.reason}", state is MobileClipAssetState.Ready)
        state as MobileClipAssetState.Ready
        assertEquals("test_model_v1", state.manifest.modelId)
        assertEquals(512, state.manifest.dimension)
        assertEquals(SemanticScoring(0.12f, 0.34f, 0.85f), state.manifest.scoring)
        assertEquals(tok.size, state.tokenizerBytes.size)

        // 缺少清单
        val missing = MobileClipAssetProbe.probe { null }
        assertTrue(missing is MobileClipAssetState.Missing)
        assertTrue(missing.reason!!.contains("未随包分发"))

        // 缺少模型文件
        val missingFile = MobileClipAssetProbe.probe { path -> files[path]?.takeIf { !it.contentEquals(text) } }
        assertTrue(missingFile is MobileClipAssetState.Invalid)
        assertTrue(missingFile.reason!!.contains("缺少模型文件") && missingFile.reason!!.contains("text_int8.onnx"))

        // 篡改文件（长度不变，SHA-256 不符）
        val tampered = MobileClipAssetProbe.probe { path ->
            if (path.endsWith("vision_fp32.onnx")) "VISION-BYTEX".toByteArray() else files[path]
        }
        assertTrue(tampered is MobileClipAssetState.Invalid)
        assertTrue(tampered.reason!!.contains("SHA-256 校验失败"))

        // 长度不符
        val wrongLen = MobileClipAssetProbe.probe { path ->
            if (path.endsWith("tokenizer.json")) "SHORT".toByteArray() else files[path]
        }
        assertTrue(wrongLen is MobileClipAssetState.Invalid && wrongLen.reason!!.contains("长度"))

        // 清单 JSON 损坏 / schema 不符 / 维度不符 / 校准区间非法
        assertTrue(MobileClipAssetProbe.probe { if (it.endsWith("manifest.json")) "{oops".toByteArray() else files[it] } is MobileClipAssetState.Invalid)
        val badSchema = MobileClipAssetProbe.probe { if (it.endsWith("manifest.json")) manifestJson(vision, text, tok, schema = 2).toByteArray() else files[it] }
        assertTrue(badSchema is MobileClipAssetState.Invalid && badSchema.reason!!.contains("schema"))
        val badDim = MobileClipAssetProbe.probe { if (it.endsWith("manifest.json")) manifestJson(vision, text, tok, dimension = 512 + 1).toByteArray() else files[it] }
        assertTrue(badDim is MobileClipAssetState.Invalid && badDim.reason!!.contains("规格"))
        val badCal = MobileClipAssetProbe.probe { if (it.endsWith("manifest.json")) manifestJson(vision, text, tok, cosFloor = 0.3, cosCeil = 0.2).toByteArray() else files[it] }
        assertTrue(badCal is MobileClipAssetState.Invalid && badCal.reason!!.contains("校准区间"))
    }

    @Test
    fun `production android manifest template is parseable and matches documented model hashes`() {
        val candidates = listOf(
            "../tools/mobileclip/android_assets/edge_mobileclip/manifest.json",
            "../../tools/mobileclip/android_assets/edge_mobileclip/manifest.json",
            "tools/mobileclip/android_assets/edge_mobileclip/manifest.json",
            "D:/bisai/tools/mobileclip/android_assets/edge_mobileclip/manifest.json"
        )
        val file = candidates.map { File(it) }.firstOrNull { it.isFile }
        assertNotNull("未找到端侧资产清单模板（候选路径：${candidates.joinToString()}）", file)
        val manifest = MobileClipManifest.parse(file!!.readText(Charsets.UTF_8))
        assertEquals(1, manifest.schema)
        assertEquals("MobileCLIP-S0", manifest.modelFamily)
        assertEquals(512, manifest.dimension)
        assertEquals(256, manifest.imageSize)
        assertEquals(77, manifest.contextLength)
        assertEquals(SemanticScoring(0.12f, 0.34f, 0.85f), manifest.scoring)
        assertEquals("vision_fp32.onnx", manifest.vision.file)
        assertEquals(45559645L, manifest.vision.bytes)
        assertEquals("833f13c0c1c2c8ca19b4b10f1ad4c6c8bacf84fbb945720662aec4cac256b022", manifest.vision.sha256)
        assertEquals("text_int8.onnx", manifest.text.file)
        assertEquals(42870947L, manifest.text.bytes)
        assertEquals("b311898b8530dcfb8ab1329e1debe909ef76d8f8fed9b2122b9664b9aac1659e", manifest.text.sha256)
        assertEquals("tokenizer.json", manifest.tokenizer.file)
        assertEquals(2224081L, manifest.tokenizer.bytes)
        assertEquals("72ed5c96db5729294468543e4bc75fce14ca63f58e37300290189ba1c1e52b85", manifest.tokenizer.sha256)
        assertTrue(manifest.license.contains("Research") || manifest.license.contains("AMLR"))
        assertTrue(manifest.usageRestriction.contains("非商业"))
        // 清单声明维度 512 → 后端产出须与黄金数据的 512 维一致
        assertEquals(512, MobileClipTestData.golden.getJSONObject("model").getInt("embedDim"))
    }

    // ------------------------------------------------------------------
    // 2. 分词 / 预处理 / 后端编码（真实模型输出）
    // ------------------------------------------------------------------

    @Test
    fun `backend encodes real images and texts to normalized vectors matching desktop onnx outputs`() {
        val golden = MobileClipTestData.golden
        val backend = MobileClipTestData.backend()
        val service = SemanticRetrievalService(backend, tempCache("encode"), fingerprintOf)
        assertTrue(service.isNeuralActive())
        val info = service.engineInfo()
        assertTrue(info.active && info.isNeuralSemantic)
        assertEquals(512, info.dimension)
        assertEquals("MobileCLIP-S0 · 测试", info.engineTag)
        assertEquals("mobileclip_s0_test_v1", info.modelId)
        assertNull(info.fallbackReason)
        assertFalse(info.statusText.contains("回退"))

        val images = MobileClipTestData.images(golden)
        val byId = images.associateBy { it.getString("id") }
        for (img in images) {
            val input = imageInputFor(img, byId)
            val vec = backend.embedImage(input)
            assertNotNull("图像 ${img.getString("id")} 应能编码", vec)
            assertEquals(512, vec!!.size)
            assertClose(1f, SemanticVectorMath.l2Norm(vec), 1e-5f, "归一化范数")
            val expected = MobileClipTestData.normalized(MobileClipTestData.floats(img.getJSONArray("rawEmbedding")))
            val cos = MobileClipTestData.cosine(vec, expected)
            assertTrue("图像 ${img.getString("id")} 嵌入余弦应≈1，实际 $cos", cos > 0.99999)
            for (i in 0 until 512) assertClose(expected[i], vec[i], 1e-5f, "${img.getString("id")}[$i]")
        }

        val texts = MobileClipTestData.texts(golden)
        for (t in texts) {
            val text = t.getString("text")
            val vec = backend.embedText(text)
            assertNotNull("文本「${text.take(24)}」应能编码", vec)
            val expected = MobileClipTestData.normalized(MobileClipTestData.floats(t.getJSONArray("rawEmbedding")))
            val cos = MobileClipTestData.cosine(vec!!, expected)
            assertTrue("文本「${text.take(24)}」嵌入余弦应≈1，实际 $cos", cos > 0.99999)
            for (i in 0 until 512) assertClose(expected[i], vec[i], 1e-5f, "text[$i]")
        }
        assertNull(backend.embedText(""))
        assertNull(backend.embedText("   \n\t "))
    }

    @Test
    fun `keyframe pooling averages normalized frame embeddings and ignores failures`() {
        val golden = MobileClipTestData.golden
        val images = MobileClipTestData.images(golden)
        val byId = images.associateBy { it.getString("id") }
        val backend = MobileClipTestData.backend()
        val parachute = images.first { it.getString("id") == "9_parachute" }
        val church = images.first { it.getString("id") == "4_church" }
        val pInput = imageInputFor(parachute, byId)
        val cInput = imageInputFor(church, byId)

        val single = backend.embedImage(pInput)!!
        val repeated = backend.embedKeyframes(listOf(pInput, pInput))!!
        for (i in 0 until 512) assertClose(single[i], repeated[i], 1e-6f, "重复帧池化应与单帧一致 [$i]")

        val mixed = backend.embedKeyframes(listOf(pInput, cInput))!!
        val expectedMixed = SemanticVectorMath.meanNormalized(
            listOf(
                MobileClipTestData.normalized(MobileClipTestData.floats(parachute.getJSONArray("rawEmbedding"))),
                MobileClipTestData.normalized(MobileClipTestData.floats(church.getJSONArray("rawEmbedding")))
            )
        )!!
        assertTrue(MobileClipTestData.cosine(mixed, expectedMixed) > 0.99999)

        assertNull(backend.embedKeyframes(emptyList()))

        // 单帧推理失败被忽略，剩余帧仍可池化
        val runner = MobileClipTestData.buildRunner(golden)
        val b2 = MobileClipTestData.backend(modelRunner = runner)
        val ok = b2.embedKeyframes(listOf(pInput, cInput))!!
        runner.failAll = true
        assertNull(b2.embedKeyframes(listOf(pInput, cInput)))
        runner.failAll = false
        assertNotNull(b2.embedKeyframes(listOf(pInput)))
        assertTrue(ok.isNotEmpty())
    }

    // ------------------------------------------------------------------
    // 3. 以文搜画 / 同图不同文本排序 / 找相似（真实嵌入 + 校准打分）
    // ------------------------------------------------------------------

    @Test
    fun `text to image search on golden images matches desktop cosine ranking and threshold`() {
        val golden = MobileClipTestData.golden
        val images = MobileClipTestData.images(golden)
        val byId = images.associateBy { it.getString("id") }
        val texts = MobileClipTestData.texts(golden)
        val enTexts = texts.filter { it.getString("kind") == "en_prompt" }
        assertEquals(10, enTexts.size)

        val cache = tempCache("search_ranking")
        val backend = MobileClipTestData.backend()
        val service = SemanticRetrievalService(backend, cache, fingerprintOf)
        val clipList = images.mapIndexed { idx, img -> clip(idx + 1L) }
        for ((idx, img) in images.withIndex()) {
            assertTrue("索引 ${img.getString("id")} 失败", service.indexClip(clipList[idx], listOf(imageInputFor(img, byId))))
        }

        val scoring = SemanticScoring(0.12f, 0.34f, 0.85f)
        val imageVec = images.associate { it.getString("id") to MobileClipTestData.normalized(MobileClipTestData.floats(it.getJSONArray("rawEmbedding"))) }
        val textVec = enTexts.associate { it.getString("text") to MobileClipTestData.normalized(MobileClipTestData.floats(it.getJSONArray("rawEmbedding"))) }

        // 每个英文提示：逐片段 cosine / 得分与服务一致；按真实嵌入计算的期望结果与 search 完全一致
        for (t in enTexts) {
            val prompt = t.getString("text")
            val expectedScored = images.mapIndexed { idx, img ->
                val cos = MobileClipTestData.cosine(textVec.getValue(prompt), imageVec.getValue(img.getString("id")))
                val score = scoring.calibrate(cos.toFloat()) * scoring.semanticWeight
                (idx + 1L) to (cos to score)
            }
            val expectedIds = expectedScored.filter { it.second.second >= SemanticRetrievalService.SEARCH_MIN_SCORE }
                .sortedByDescending { it.second.second }
                .map { it.first }
            val actual = service.search(prompt, clipList)
            assertEquals("提示「$prompt」检索结果集合/排序应与桌面真实余弦一致", expectedIds, actual.map { it.first.id })
            for ((id, exp) in expectedScored) {
                val c = clipList.first { it.id == id }
                val cos = service.neuralCosine(prompt, c)!!
                assertClose(exp.first.toFloat(), cos, 2e-4f, "cosine[$prompt, clip=$id]")
                assertClose(exp.second, service.scoreQueryMatch(prompt, c), 2e-4f, "score[$prompt, clip=$id]")
                assertEquals("无关键词命中时只由语义项组成", 0f, service.keywordScore(prompt, c), 1e-6f)
            }
        }

        // 10 个类别提示各自 Top-1 命中正确类别（与黄金数据 expected.imageTop1 一致；只在 10 张基础图上验证）
        val baseClips = clipList.filter { it.id <= 10L }
        val expectedTop1 = golden.getJSONObject("expected").getJSONObject("imageTop1")
        for (img in images.filter { !it.isNull("file") }) {
            val id = img.getString("id")
            val classIdx = img.getInt("classIndex")
            assertEquals("黄金数据应保证 10/10 Top-1 正确", classIdx, expectedTop1.getJSONObject(id).getInt("top1ClassIndex"))
            val prompt = enTexts[classIdx].getString("text")
            val results = service.search(prompt, baseClips)
            assertEquals("提示「$prompt」Top-1 应为 $id", id, images[results.first().first.id.toInt() - 1].getString("id"))
            val trueClip = clipList[classIdx]
            assertTrue(service.scoreQueryMatch(prompt, trueClip) >= SemanticRetrievalService.SEARCH_MIN_SCORE)
            // 同类干扰提示全部低于阈值 → 不出现在结果中
            for (other in enTexts.filterIndexed { k, _ -> k != classIdx }) {
                val s = service.scoreQueryMatch(other.getString("text"), trueClip)
                assertTrue("非匹配提示「${other.getString("text")}」对 $id 不应过阈值，实际 $s", s < SemanticRetrievalService.SEARCH_MIN_SCORE)
            }
        }
    }

    @Test
    fun `same image different text ranking cases match golden`() {
        val golden = MobileClipTestData.golden
        val images = MobileClipTestData.images(golden)
        val texts = MobileClipTestData.texts(golden)
        val byId = images.associateBy { it.getString("id") }
        val backend = MobileClipTestData.backend()
        val service = SemanticRetrievalService(backend, tempCache("ranking_cases"), fingerprintOf)
        val clipList = images.mapIndexed { idx, img -> clip(idx + 1L) }
        for ((idx, img) in images.withIndex()) {
            assertTrue(service.indexClip(clipList[idx], listOf(imageInputFor(img, byId))))
        }
        val cases = golden.getJSONObject("expected").getJSONArray("rankingCases")
        assertTrue("应至少包含 4 组同图不同文测例", cases.length() >= 4)
        val scoring = SemanticScoring(0.12f, 0.34f, 0.85f)
        val baseClips = clipList.filter { it.id <= 10L }
        for (ci in 0 until cases.length()) {
            val case = cases.getJSONObject(ci)
            val imageId = case.getString("imageId")
            val idx = images.indexOfFirst { it.getString("id") == imageId }
            assertTrue("找不到测例图片 $imageId", idx >= 0)
            val c = clipList[idx]
            val expectedOrder = case.getJSONArray("expectedOrderTextIndices")
            val scored = ArrayList<Pair<Int, Float>>()
            val candidates = case.getJSONArray("candidates")
            for (k in 0 until candidates.length()) {
                val cand = candidates.getJSONObject(k)
                val textIdx = cand.getInt("textIndex")
                val text = texts[textIdx].getString("text")
                val cos = service.neuralCosine(text, c)!!
                assertClose(cand.getDouble("cosine").toFloat(), cos, 2e-4f, "$imageId 对「$text」余弦")
                val score = service.scoreQueryMatch(text, c)
                assertClose(scoring.calibrate(cos) * scoring.semanticWeight, score, 2e-4f, "$imageId 对「$text」得分")
                scored.add(textIdx to score)
            }
            val sortedIds = scored.sortedByDescending { it.second }.map { it.first }
            val expectedIds = List(expectedOrder.length()) { expectedOrder.getInt(it) }
            assertEquals("测例 $imageId 的同图不同文排序应与黄金一致", expectedIds, sortedIds)
            // 第 1 名过阈值可被检索到；其后干扰文本均不过阈值
            val topText = texts[expectedIds.first()].getString("text")
            val topScore = scored.maxOf { it.second }
            assertTrue("$imageId 正确文本得分 $topScore 应 ≥ 0.28", topScore >= SemanticRetrievalService.SEARCH_MIN_SCORE)
            assertEquals(listOf(c.id), service.search(topText, baseClips).map { it.first.id })
            for (k in 1 until expectedIds.size) {
                val otherText = texts[expectedIds[k]].getString("text")
                assertTrue("$imageId 干扰文本「$otherText」不应过阈值", service.scoreQueryMatch(otherText, c) < SemanticRetrievalService.SEARCH_MIN_SCORE)
                assertTrue(service.search(otherText, listOf(c)).isEmpty())
            }
        }
    }

    @Test
    fun `cache persists across instances and reloaded service supports text search and similar clips`() {
        val golden = MobileClipTestData.golden
        val images = MobileClipTestData.images(golden)
        val byId = images.associateBy { it.getString("id") }
        val cacheFile = tempCache("persist").file
        val clipList = images.mapIndexed { idx, img -> clip(idx + 1L) }
        val idOf = { name: String -> clipList[images.indexOfFirst { it.getString("id") == name }].id }

        val service1 = SemanticRetrievalService(MobileClipTestData.backend(), SemanticEmbeddingCache(cacheFile), fingerprintOf)
        for ((idx, img) in images.withIndex()) {
            assertTrue(service1.indexClip(clipList[idx], listOf(imageInputFor(img, byId))))
        }
        assertTrue(cacheFile.isFile)

        // 模拟应用重启：新缓存实例 + 新后端/服务实例
        val reloadedCache = SemanticEmbeddingCache(cacheFile)
        val service2 = SemanticRetrievalService(MobileClipTestData.backend(), reloadedCache, fingerprintOf)
        assertEquals(12, reloadedCache.size())

        // 「降落伞」提示：增强视图余弦 0.2854 略高于原图 0.2840，故分别以 0.6389 / 0.6338 排在 1、2 位
        val parachuteResults = service2.search("a photo of a parachute", clipList)
        assertEquals(
            listOf(idOf("9_parachute_aug_crop_flip"), idOf("9_parachute")),
            parachuteResults.map { it.first.id }
        )
        assertTrue(parachuteResults[0].second > parachuteResults[1].second)
        // 「教堂」提示：原图 0.4362 排第 1，增强视图 0.3615 排第 2
        val churchResults = service2.search("a photo of a church", clipList)
        assertEquals(
            listOf(idOf("4_church"), idOf("4_church_aug_crop_flip")),
            churchResults.map { it.first.id }
        )
        assertEquals(idOf("5_french_horn"), service2.search("a photo of a French horn", clipList).first().first.id)
        assertTrue("无关查询（红跑车）应无结果过阈值", service2.search("a photo of a red sports car", clipList).isEmpty())

        // 找相似：增强视图（中心裁切 88% + 水平翻转）应排第一，且与锚点余弦 > 0.75
        val parachute = clipList.first { it.id == idOf("9_parachute") }
        val augParachute = clipList.first { it.id == idOf("9_parachute_aug_crop_flip") }
        val church = clipList.first { it.id == idOf("4_church") }
        val augChurch = clipList.first { it.id == idOf("4_church_aug_crop_flip") }
        val similarP = service2.similarClips(parachute, clipList)
        assertEquals(augParachute.id, similarP.first().first.id)
        assertTrue("增强视图与原图余弦应 > 0.75，实际 ${similarP.first().second}", similarP.first().second > 0.75f)
        assertTrue("相似结果不含锚点自身", similarP.none { it.first.id == parachute.id })
        assertEquals(clipList.size - 1, similarP.size)
        val similarC = service2.similarClips(church, clipList)
        assertEquals(augChurch.id, similarC.first().first.id)
        assertTrue(similarC.first().second > 0.75f)
        // 同一场景的增强视图余弦应高于异类图片的最大余弦
        val maxOtherP = similarP.filter { it.first.id != augParachute.id }.maxOf { it.second }
        assertTrue("同场景增强视图余弦应高于所有异类图片", similarP.first().second > maxOtherP)
        // 降序
        for (i in 1 until similarP.size) assertTrue(similarP[i - 1].second >= similarP[i].second)
        // 跨实例缓存结果一致
        assertEquals(parachuteResults.map { it.first.id }, service1.search("a photo of a parachute", clipList).map { it.first.id })
    }

    // ------------------------------------------------------------------
    // 4. 指纹 / 模型版本失效、回退、诚实标注
    // ------------------------------------------------------------------

    @Test
    fun `fingerprint change invalidates cached vector and drops to keyword only`() {
        val golden = MobileClipTestData.golden
        val images = MobileClipTestData.images(golden)
        val byId = images.associateBy { it.getString("id") }
        val fpMap = hashMapOf(1L to "fp_v1")
        val cache = tempCache("fingerprint")
        val service = SemanticRetrievalService(MobileClipTestData.backend(), cache, { fpMap.getValue(it.id) })
        val c = clip(1L, tags = "教堂", voiceNote = "周末去教堂")
        val churchImg = images.first { it.getString("id") == "4_church" }
        assertTrue(service.indexClip(c, listOf(imageInputFor(churchImg, byId))))
        assertNotNull(service.cachedEmbedding(c))
        val prompt = "a photo of a church"
        val before = service.scoreQueryMatch(prompt, c)
        assertTrue("教堂图片 + 英文提示的语义得分应明显过阈值，实际 $before", before > 0.4f)

        // 原片指纹变化（文件被替换/修改）→ 旧向量失效，不能用旧语义分；仅保留关键词/标签命中
        fpMap[1L] = "fp_v2"
        assertNull(service.cachedEmbedding(c))
        assertNull(service.neuralCosine(prompt, c))
        assertEquals(0f, service.scoreQueryMatch(prompt, c), 1e-6f)
        assertEquals(service.keywordScore(prompt, c), service.scoreQueryMatch(prompt, c), 1e-6f)
        // 有标签命中时只返回关键词分，不叠加语义分
        assertTrue(service.keywordScore("教堂", c) > 0.8f)
        assertEquals(service.keywordScore("教堂", c), service.scoreQueryMatch("教堂", c), 1e-6f)
        assertTrue("新指纹下旧缓存不应出现在搜索结果", service.search(prompt, listOf(c)).isEmpty())

        // 重新索引后写入新指纹记录（同 clipId 覆盖，不增长）
        assertTrue(service.indexClip(c, listOf(imageInputFor(churchImg, byId))))
        assertNotNull(service.cachedEmbedding(c))
        assertEquals(1, cache.size())
        assertTrue(service.scoreQueryMatch(prompt, c) > 0.4f)
        assertNull("旧指纹记录已被覆盖", cache.get(1L, "fp_v1", service.engineInfo().modelId))
    }

    @Test
    fun `fallback without runner matches existing 24 dim engine exactly`() {
        val nightVec = FloatArray(EdgeVisualSemanticEngine.EMBEDDING_DIM)
        nightVec[5] = 0.6f; nightVec[6] = 0.9f; nightVec[9] = 0.95f; nightVec[22] = 0.8f; nightVec[23] = 0.85f
        val foodVec = FloatArray(EdgeVisualSemanticEngine.EMBEDDING_DIM)
        foodVec[0] = 0.7f; foodVec[1] = 0.8f; foodVec[12] = 0.8f; foodVec[20] = 0.95f
        val clips = listOf(
            clip(1L, tags = "夜景霓虹", embedding24 = nightVec, shotType = "WIDE"),
            clip(2L, tags = "暖调美食", voiceNote = "第一次登台前喝了杯咖啡", embedding24 = foodVec, shotType = "CLOSE_UP"),
            clip(3L, tags = "", subtitleDraft = "夜景转场", shotType = "MEDIUM"),
            clip(4L, tags = "", voiceNote = "", embedding24 = null, shotType = "WIDE")
        )
        val runner = UnavailableMobileClipRunner("未集成端侧推理运行时（测试）")
        val backend = MobileClipTestData.backend(modelRunner = runner)
        val service = SemanticRetrievalService(backend, tempCache("fallback"), fingerprintOf)
        val info = service.engineInfo()
        assertFalse(service.isNeuralActive())
        assertFalse(info.active)
        assertFalse(info.isNeuralSemantic)
        assertEquals(24, info.dimension)
        assertEquals(SemanticRetrievalService.LEGACY_MODEL_ID, info.modelId)
        assertEquals(MobileClipManifest.DEFAULT_FALLBACK_TAG, info.engineTag)
        assertTrue(info.statusText.contains("未集成端侧推理运行时（测试）") && info.statusText.contains("回退"))
        assertNull(service.queryEmbedding("夜景"))
        assertNull(service.cachedEmbedding(clips[0]))
        assertFalse(service.indexClip(clips[0], listOf()))
        assertNull(backend.embedText("夜景"))
        assertNull(backend.embedImage(SemanticImageInput(IntArray(4) { 0xFF000000.toInt() }, 2, 2)))

        for (q in listOf("夜景", "咖啡", "第一次登台", "转场", "日落", "a photo of a parachute", "")) {
            for (c in clips) {
                assertEquals("回退打分应与旧引擎逐项一致 [$q, ${c.id}]", EdgeVisualSemanticEngine.scoreQueryMatch(q, c), service.scoreQueryMatch(q, c), 0f)
            }
            val legacyExpected = if (q.isBlank()) clips.map { it to 1f } else clips.map { it to EdgeVisualSemanticEngine.scoreQueryMatch(q, it) }
                .filter { it.second >= 0.28f }.sortedByDescending { it.second }
            val actual = service.search(q, clips)
            assertEquals("回退检索排序应与旧逻辑一致 [$q]", legacyExpected.map { it.first.id }, actual.map { it.first.id })
            for (i in actual.indices) assertEquals(legacyExpected[i].second, actual[i].second, 0f)
        }

        // 找相似与旧逻辑逐项一致（含 24 维缺失时按景别 0.5 / 0.1）
        for (anchor in clips) {
            val anchorVec = EdgeVisualSemanticEngine.decodeEmbeddingCsv(anchor.visualEmbedding)
            val legacyExpected = clips.filter { it.id != anchor.id }
                .map { c ->
                    val vec = EdgeVisualSemanticEngine.decodeEmbeddingCsv(c.visualEmbedding)
                    val sim = if (anchorVec.isNotEmpty() && vec.isNotEmpty()) EdgeVisualSemanticEngine.cosineSimilarity(anchorVec, vec)
                    else if (c.shotType == anchor.shotType) 0.5f else 0.1f
                    c to sim
                }
                .sortedByDescending { it.second }
            val actual = service.similarClips(anchor, clips)
            assertEquals("回退找相似排序应与旧逻辑一致 [anchor=${anchor.id}]", legacyExpected.map { it.first.id }, actual.map { it.first.id })
            for (i in actual.indices) assertEquals(legacyExpected[i].second, actual[i].second, 0f)
        }
    }

    @Test
    fun `missing assets unavailable runner and broken tokenizer all report honest fallback reasons`() {
        // 1) 资产缺失，但 runner 可用：不调用 runner、如实标注未随包分发
        val runner = MobileClipTestData.buildRunner(MobileClipTestData.golden)
        val missingState = MobileClipAssetProbe.probe { null }
        val missingBackend = MobileClipSemanticBackend(missingState, runner)
        val missingService = SemanticRetrievalService(missingBackend, tempCache("missing"), fingerprintOf)
        assertFalse(missingBackend.isActive)
        assertFalse(missingService.isNeuralActive())
        val info = missingService.engineInfo()
        assertTrue(info.statusText.contains("未随包分发") && info.statusText.contains("回退"))
        assertEquals(MobileClipManifest.DEFAULT_FALLBACK_TAG, info.engineTag)
        assertNull(missingBackend.embedText("a photo of a church"))
        assertNull(missingBackend.embedImage(SemanticImageInput(IntArray(4) { 0xFF000000.toInt() }, 2, 2)))
        assertEquals(0, runner.visionCalls)
        assertEquals(0, runner.textCalls)
        val c = clip(1L, tags = "夜景霓虹")
        assertTrue(missingService.search("暗部点状高光", listOf(c)).isNotEmpty())

        // 2) 分词器损坏但 runner 可用 → 如实标注分词器解析失败并回退
        val badTokenizer = MobileClipSemanticBackend(
            MobileClipTestData.readyAssets(tokenizerBytes = "{broken".toByteArray()),
            MobileClipTestData.buildRunner(MobileClipTestData.golden)
        )
        assertFalse(badTokenizer.isActive)
        assertTrue(badTokenizer.unavailableReason!!.contains("分词器解析失败"))
        val badService = SemanticRetrievalService(badTokenizer, tempCache("badtok"), fingerprintOf)
        assertFalse(badService.isNeuralActive())
        assertTrue(badService.engineInfo().statusText.contains("分词器解析失败"))
        assertNull(badTokenizer.embedText("a photo of a church"))

        // 3) 后端为 null / 无缓存 → 也走回退并说明原因
        val noBackend = SemanticRetrievalService(null, tempCache("nobackend"), fingerprintOf)
        assertFalse(noBackend.isNeuralActive())
        assertTrue(noBackend.engineInfo().fallbackReason!!.contains("未配置"))
        val noCache = SemanticRetrievalService(MobileClipTestData.backend(), null, fingerprintOf)
        assertFalse(noCache.isNeuralActive())
        assertTrue(noCache.engineInfo().statusText.contains("缓存"))
        assertEquals(EdgeVisualSemanticEngine.scoreQueryMatch("夜景", c), noCache.scoreQueryMatch("夜景", c), 0f)
    }

    @Test
    fun `query inference failure or invalid output transparently falls back to legacy for that query`() {
        val golden = MobileClipTestData.golden
        val images = MobileClipTestData.images(golden)
        val byId = images.associateBy { it.getString("id") }
        val runner = MobileClipTestData.buildRunner(golden)
        val service = SemanticRetrievalService(MobileClipTestData.backend(modelRunner = runner), tempCache("qfail"), fingerprintOf)
        val clipList = images.mapIndexed { idx, img -> clip(idx + 1L) }
        for ((idx, img) in images.withIndex()) assertTrue(service.indexClip(clipList[idx], listOf(imageInputFor(img, byId))))

        val nightEmbedding = FloatArray(24).also { it[5] = 0.6f; it[6] = 0.9f; it[9] = 0.95f; it[22] = 0.8f; it[23] = 0.85f }
        val keywordClip = clip(99L, voiceNote = "夜景 霓虹 街头", embedding24 = nightEmbedding, shotType = "WIDE")
        assertTrue(service.search("a photo of a parachute", clipList).isNotEmpty())

        // 推理失败：查询编码返回 null → 该次搜索整批回退旧引擎（关键词/24 维原型），不崩溃、不保留半启用
        runner.failAll = true
        service.clearQueryCache()
        assertNull(service.queryEmbedding("a photo of a parachute"))
        val fallbackResult = service.search("夜景", clipList + keywordClip)
        val expectedLegacy = (clipList + keywordClip).map { it to EdgeVisualSemanticEngine.scoreQueryMatch("夜景", it) }
            .filter { it.second >= 0.28f }.sortedByDescending { it.second }
        assertEquals(expectedLegacy.map { it.first.id }, fallbackResult.map { it.first.id })
        for (i in fallbackResult.indices) assertEquals(expectedLegacy[i].second, fallbackResult[i].second, 0f)
        assertTrue("引擎状态仍为已启用（失败仅影响当次查询）", service.isNeuralActive())
        assertTrue(service.engineInfo().active)

        // 恢复后查询缓存重新生效（「降落伞」提示下增强视图余弦 0.2854 略高于原图 0.2840 → 增强视图排第 1）
        runner.failAll = false
        assertEquals(
            listOf(
                clipList[images.indexOfFirst { it.getString("id") == "9_parachute_aug_crop_flip" }].id,
                clipList[images.indexOfFirst { it.getString("id") == "9_parachute" }].id
            ),
            service.search("a photo of a parachute", clipList).map { it.first.id }
        )

        // 推理返回错误维度：视为不可用，不得写入缓存
        val wrongDimRunner = object : MobileClipModelRunner {
            override val runnerId: String = "wrong-dim"
            override val available: Boolean = true
            override val unavailableReason: String? = null
            override fun runVision(chw: FloatArray): FloatArray = FloatArray(8) { 1f }
            override fun runText(inputIds: IntArray): FloatArray = FloatArray(8) { 1f }
        }
        val badBackend = MobileClipTestData.backend(modelRunner = wrongDimRunner)
        assertNull(badBackend.embedText("a photo of a church"))
        assertTrue(badBackend.lastError!!.contains("维度"))
        val badCache = tempCache("wrongdim")
        val badService = SemanticRetrievalService(badBackend, badCache, fingerprintOf)
        assertNull(badService.queryEmbedding("a photo of a church"))
        assertEquals(0, badCache.size())
    }

    @Test
    fun `model runner hook sanity and default constants are consistent`() {
        // 公开常量与黄金校准参数、桌面默认回退标签一致
        val goldenScoring = MobileClipTestData.golden.getJSONObject("calibration")
        assertEquals(goldenScoring.getDouble("cosFloor").toFloat(), SemanticScoring().cosFloor, 0f)
        assertEquals(goldenScoring.getDouble("cosCeil").toFloat(), SemanticScoring().cosCeil, 0f)
        assertEquals(goldenScoring.getDouble("semanticWeight").toFloat(), SemanticScoring().semanticWeight, 0f)
        assertEquals(0.28f, SemanticRetrievalService.SEARCH_MIN_SCORE, 0f)
        assertEquals(24, EdgeVisualSemanticEngine.EMBEDDING_DIM)
        assertEquals("legacy24_v1", SemanticRetrievalService.LEGACY_MODEL_ID)
        assertEquals(
            "Edge24D 低层视觉特征（MobileCLIP 未启用，回退）",
            MobileClipManifest.DEFAULT_FALLBACK_TAG
        )
        // fingerprint：文件不存在时使用元数据指纹，结果稳定且含 24 位十六进制哈希
        val c = clip(5L, filePath = "/definitely/not/exist/video.mp4", durationMs = 4200L)
        val fp1 = SemanticRetrievalService.clipFingerprint(c)
        val fp2 = SemanticRetrievalService.clipFingerprint(c.copy())
        assertEquals(fp1, fp2)
        assertTrue(fp1.matches(Regex("[0-9a-f]{24}\\|m")))
        assertFalse(fp1 == SemanticRetrievalService.clipFingerprint(c.copy(durationMs = 4300L)))
        // 真实临时文件：内容/大小/修改时间变化 → 指纹变化
        val tmp = Files.createTempFile("clip_fp", ".mp4").toFile()
        try {
            tmp.writeBytes(ByteArray(10) { 1 })
            val fc1 = SemanticRetrievalService.clipFingerprint(c.copy(filePath = tmp.absolutePath, durationMs = 1000L))
            tmp.writeBytes(ByteArray(11) { 1 })
            val fc2 = SemanticRetrievalService.clipFingerprint(c.copy(filePath = tmp.absolutePath, durationMs = 1000L))
            assertTrue(fc1.endsWith("|f"))
            assertTrue("文件大小变化应改变指纹", fc1 != fc2)
        } finally {
            tmp.delete()
        }
    }
}
