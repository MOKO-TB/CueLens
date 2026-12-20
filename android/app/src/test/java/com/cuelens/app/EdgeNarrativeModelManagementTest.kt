package com.cuelens.app

import com.cuelens.app.edge.narrative.EdgeNarrativeCapabilityProbe
import com.cuelens.app.edge.narrative.EdgeNarrativeCustomModelState
import com.cuelens.app.edge.narrative.EdgeNarrativeModelCatalog
import com.cuelens.app.edge.narrative.EdgeNarrativeModelPreset
import com.cuelens.app.edge.narrative.EdgeNarrativeModelState
import com.cuelens.app.edge.narrative.EdgeNarrativeModelStore
import com.cuelens.app.edge.narrative.EdgeNarrativePlanner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.RandomAccessFile
import java.nio.file.Files

/**
 * 端侧叙事小模型：模型目录 / 许可与可行性探测常量 / 本地仓库（导入、校验、篡改检测、删除）单测。
 */
class EdgeNarrativeModelManagementTest {

    private fun tempDir(prefix: String): File =
        Files.createTempDirectory(prefix).toFile().also { it.deleteOnExit() }

    private fun deleteRecursively(dir: File) {
        runCatching { dir.deleteRecursively() }
    }

    private fun writeBytes(file: File, bytes: ByteArray) {
        file.parentFile?.mkdirs()
        file.writeBytes(bytes)
    }

    private fun fakeGguf(size: Int, magic: String = "GGUF", fill: Byte = 0x5A): ByteArray {
        val bytes = ByteArray(size) { fill }
        magic.toByteArray(Charsets.US_ASCII).copyInto(bytes, 0)
        return bytes
    }

    // ------------------------------------------------------------------
    // 目录 / 许可 / 可行性探测
    // ------------------------------------------------------------------

    @Test
    fun catalogPresetsCoverQuantizedModelsWithLicensesAndVerifiableHashes() {
        val presets = EdgeNarrativeModelPreset.entries
        assertEquals(2, presets.size)
        assertEquals(listOf("qwen2.5-0.5b-instruct-q4_k_m", "qwen2.5-1.5b-instruct-q4_k_m"), presets.map { it.id })
        assertEquals(listOf(491_400_032L, 1_117_320_736L), presets.map { it.approxBytes })
        assertEquals(
            listOf(
                "74a4da8c9fdbcd15bd1f6d01d621410d31c6fc00986f5eb687824e7b93d7a9db",
                "6a1a2eb6d15622bf3c96857206351ba97e1af16c30d7a74ee38970e434e9407e"
            ),
            presets.map { it.sha256 }
        )
        presets.forEach { preset ->
            assertTrue("${preset.id} 许可应为 Apache-2.0", preset.licenseName == "Apache-2.0")
            assertTrue(preset.sha256.matches(Regex("[0-9a-f]{64}")))
            assertTrue(preset.fileName.endsWith(".gguf"))
            assertTrue(preset.licenseUrl.contains("Qwen/Qwen2.5-"))
            assertTrue(preset.quantization.contains("Q4_K_M"))
            assertTrue(preset.badgeText.contains("Apache-2.0"))
            assertTrue(preset.badgeText.contains("可用内存"))
            // 下载顺序：ModelScope 优先，其次 hf-mirror 与 huggingface.co
            assertEquals(3, preset.downloadUrls.size)
            assertTrue(preset.downloadUrls[0].startsWith("https://modelscope.cn/models/Qwen/Qwen2.5-"))
            assertTrue(preset.downloadUrls[1].startsWith("https://hf-mirror.com/Qwen/Qwen2.5-"))
            assertTrue(preset.downloadUrls[2].startsWith("https://huggingface.co/Qwen/Qwen2.5-"))
            assertTrue(preset.downloadUrls.all { it.endsWith(preset.fileName) })
            // 存储与内存提示自洽
            assertTrue(preset.minStorageMb >= preset.approxMb)
            assertTrue(preset.minFreeRamMb >= preset.approxMb)
            assertTrue(preset.minFreeRamMb in 1024..4096)
            assertTrue("实测提示必须注明是桌面端", preset.desktopMeasuredHint.contains("桌面") && preset.desktopMeasuredHint.contains("实测"))
            assertEquals(preset.sha256, EdgeNarrativeModelCatalog.byId(preset.id)?.sha256)
        }
        assertTrue(presets[0].minFreeRamMb < presets[1].minFreeRamMb)
        assertNull(EdgeNarrativeModelCatalog.byId("not-exist"))
    }

    @Test
    fun capabilityProbeHonestlyReportsRuntimeNotIntegratedWhileDesktopVerified() {
        assertFalse("当前构建不得声称已集成端侧推理运行时", EdgeNarrativeCapabilityProbe.RUNTIME_INTEGRATED)
        assertTrue(EdgeNarrativeCapabilityProbe.DESKTOP_RUNTIME_VERIFIED)
        val reason = EdgeNarrativeCapabilityProbe.RUNTIME_UNAVAILABLE_REASON
        assertTrue(reason.contains("未集成"))
        assertTrue(reason.contains("GGUF"))
        assertTrue(reason.contains("sherpa-onnx"))
        assertTrue(reason.contains("不新增需联网依赖"))
        val status = EdgeNarrativeCapabilityProbe.RUNTIME_STATUS_TEXT
        assertTrue(status.contains("未集成"))
        assertTrue(status.contains("桌面端"))
        assertTrue(status.contains("非手机实测"))
        assertTrue(status.contains("未使用端侧小模型"))
        assertTrue(EdgeNarrativeCapabilityProbe.FUTURE_INTEGRATION_NOTE.contains("EdgeNarrativeModelRunner"))
        assertTrue(EdgeNarrativeCapabilityProbe.DESKTOP_RUNTIME_LABEL.contains("llama.cpp"))

        val assessed = EdgeNarrativeCapabilityProbe.ASSESSED_MODELS
        assertTrue(assessed.any { it.name.contains("Qwen2.5-0.5B") && it.license == "Apache-2.0" && it.decision.contains("纳入预设") })
        assertTrue(assessed.any { it.name.contains("Qwen2.5-1.5B") && it.license == "Apache-2.0" && it.decision.contains("纳入预设") })
        assertTrue(assessed.any { it.name.contains("Qwen3-0.6B") && it.license == "Apache-2.0" && it.decision.contains("备选") })
        assertTrue(assessed.any { it.name.contains("SmolLM2") && it.decision.contains("不纳入") })
        assertTrue(assessed.any { it.name.contains("Llama-3.2-1B") && it.license.contains("Llama 3.2") && it.decision.contains("不纳入") })

        val evidence = EdgeNarrativeCapabilityProbe.ENVIRONMENT_EVIDENCE
        assertTrue(evidence.size >= 6)
        assertTrue(evidence.any { it.contains("Gradle 离线缓存") && it.contains("onnxruntime-android") })
        assertTrue(evidence.any { it.contains("NDK") })
        assertTrue(evidence.any { it.contains("模拟器") && it.contains("arm64") })

        // 默认提供器必须如实不可用并给出 RUNTIME_UNAVAILABLE
        val info = EdgeNarrativePlanner.defaultProvider.info
        assertFalse(info.available)
        assertFalse(info.runtimeAvailable)
        assertFalse(info.modelInstalled)
        assertEquals("RUNTIME_UNAVAILABLE", info.unavailableCode)
        assertTrue(info.unavailableReason.orEmpty().contains("未集成"))
        assertTrue(info.statusText.contains("未启用端侧小模型"))
        assertTrue(info.statusText.contains("回退"))
    }

    @Test
    fun catalogCustomValidationHelpers() {
        assertNull(EdgeNarrativeModelCatalog.validateCustomFileName("qwen2.5-0.5b-instruct-q4_k_m.gguf"))
        assertNull(EdgeNarrativeModelCatalog.validateCustomFileName("MY_MODEL.GGUF"))
        assertTrue(EdgeNarrativeModelCatalog.validateCustomFileName("model.bin")!!.contains(".gguf"))
        assertTrue(EdgeNarrativeModelCatalog.validateCustomFileName("   ") != null)

        val min = EdgeNarrativeModelCatalog.MIN_CUSTOM_BYTES
        val max = EdgeNarrativeModelCatalog.MAX_CUSTOM_BYTES
        assertEquals(200L * 1024 * 1024, min)
        assertEquals(2200L * 1024 * 1024, max)
        assertTrue(EdgeNarrativeModelCatalog.validateCustomSize(min - 1)!!.contains("文件过小"))
        assertNull(EdgeNarrativeModelCatalog.validateCustomSize(min))
        assertNull(EdgeNarrativeModelCatalog.validateCustomSize(max))
        assertTrue(EdgeNarrativeModelCatalog.validateCustomSize(max + 1)!!.contains("文件过大"))

        assertTrue(EdgeNarrativeModelCatalog.hasGgufMagic("GGUF".toByteArray(Charsets.US_ASCII)))
        assertFalse(EdgeNarrativeModelCatalog.hasGgufMagic("GGML".toByteArray(Charsets.US_ASCII)))
        assertFalse(EdgeNarrativeModelCatalog.hasGgufMagic("GGU".toByteArray(Charsets.US_ASCII)))
        assertEquals("0.5", EdgeNarrativeModelCatalog.formatMb(512L * 1024L))
    }

    @Test
    fun sha256HelpersMatchKnownVectorAndAgreeBetweenFileAndBytes() {
        val abc = "abc".toByteArray(Charsets.US_ASCII)
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", EdgeNarrativeModelStore.sha256Hex(abc))
        val dir = tempDir("edge_narrative_sha_")
        try {
            val f = File(dir, "abc.bin").apply { writeBytes(abc) }
            assertEquals(EdgeNarrativeModelStore.sha256Hex(abc), EdgeNarrativeModelStore.sha256Hex(f))
            assertNull(EdgeNarrativeModelStore.sha256Hex(File(dir, "missing.bin")))
        } finally {
            deleteRecursively(dir)
        }
    }

    // ------------------------------------------------------------------
    // 自定义导入 / 篡改检测 / 删除（纯 Kotlin，缩小体积阈值）
    // ------------------------------------------------------------------

    @Test
    fun customImportValidatesExtensionSizeMagicAndWritesManifest() {
        val dir = tempDir("edge_narrative_import_")
        try {
            val store = EdgeNarrativeModelStore(File(dir, "models"), minCustomBytes = 64, maxCustomBytes = 1024)
            val srcDir = File(dir, "src").apply { mkdirs() }

            val wrongExt = File(srcDir, "model.bin").apply { writeBytes(fakeGguf(128)) }
            val r1 = store.importCustomFromFile(wrongExt)
            assertTrue(r1.isFailure)
            assertTrue(r1.exceptionOrNull()!!.message!!.contains(".gguf"))

            val missing = File(srcDir, "missing.gguf")
            assertTrue(store.importCustomFromFile(missing).isFailure)

            val tooSmall = File(srcDir, "small.gguf").apply { writeBytes(fakeGguf(32)) }
            assertTrue(store.importCustomFromFile(tooSmall).exceptionOrNull()!!.message!!.contains("文件过小"))

            val tooLarge = File(srcDir, "large.gguf").apply { writeBytes(fakeGguf(2048)) }
            assertTrue(store.importCustomFromFile(tooLarge).exceptionOrNull()!!.message!!.contains("文件过大"))

            val badMagic = File(srcDir, "bad.gguf").apply { writeBytes(fakeGguf(128, magic = "GGML")) }
            val rBad = store.importCustomFromFile(badMagic)
            assertTrue(rBad.isFailure)
            assertTrue(rBad.exceptionOrNull()!!.message!!.contains("GGUF 魔数"))
            assertNull("失败导入不得留下模型文件", store.customStatus())

            val goodBytes = fakeGguf(300)
            val good = File(srcDir, "qwen-test.gguf").apply { writeBytes(goodBytes) }
            val res = store.importCustomFromFile(good, originalName = "qwen-test.gguf", displayName = "我的测试模型")
            assertTrue(res.isSuccess)
            val installed = res.getOrThrow()
            assertEquals(EdgeNarrativeModelCatalog.CUSTOM_MODEL_ID, installed.modelId)
            assertEquals("我的测试模型", installed.displayName)
            assertTrue(installed.isCustom)
            assertNull(installed.preset)
            assertEquals(300L, installed.bytes)
            assertEquals(EdgeNarrativeModelStore.sha256Hex(goodBytes), installed.sha256)
            assertTrue(installed.licenseName.contains("自行确认") || installed.licenseName.contains("自行导入"))
            assertTrue(installed.file.exists())
            assertEquals(EdgeNarrativeModelCatalog.CUSTOM_STORED_FILE_NAME, installed.file.name)
            assertTrue("源文件应保留，导入是复制而非移动", good.exists())

            val status = store.customStatus()
            assertNotNull(status)
            assertEquals(EdgeNarrativeCustomModelState.READY, status!!.state)
            assertEquals("我的测试模型", status.displayName)
            assertEquals("qwen-test.gguf", status.originalName)
            assertEquals(300L, status.bytes)
            assertEquals(installed.sha256, status.sha256)

            val manifest = File(store.customDir(), EdgeNarrativeModelCatalog.MANIFEST_NAME)
            assertTrue(manifest.exists())
            val json = org.json.JSONObject(manifest.readText(Charsets.UTF_8))
            assertEquals("custom", json.getString("kind"))
            assertEquals(300L, json.getLong("bytes"))
            assertEquals(installed.sha256, json.getString("sha256"))
            assertEquals("qwen-test.gguf", json.getString("originalName"))
            assertEquals("我的测试模型", json.getString("displayName"))
            assertTrue(json.getLong("importedAt") > 0L)

            assertEquals(EdgeNarrativeModelCatalog.CUSTOM_MODEL_ID, store.firstReadyModel()?.modelId)
            assertTrue(store.totalBytes() >= 300L)

            // 默认显示名（未指定）回退为去扩展名的原文件名
            store.deleteCustom()
            val res2 = store.importCustomFromFile(good)
            assertEquals("qwen-test", res2.getOrThrow().displayName)

            // 直接提交非法临时文件同样被拒绝
            val part = File(store.customDir(), "import.part")
            writeBytes(part, fakeGguf(128, magic = "NOPE"))
            assertTrue(store.commitCustomPart(part, "x.gguf").isFailure)
            assertTrue(part.exists())
        } finally {
            deleteRecursively(dir)
        }
    }

    @Test
    fun customModelTamperDetectionAndDeletion() {
        val dir = tempDir("edge_narrative_tamper_")
        try {
            val store = EdgeNarrativeModelStore(File(dir, "models"), minCustomBytes = 64, maxCustomBytes = 1024)
            val good = File(dir, "ok.gguf").apply { writeBytes(fakeGguf(256)) }
            val installed = store.importCustomFromFile(good).getOrThrow()

            // 篡改：追加 1 字节导致大小与清单不符
            installed.file.appendBytes(byteArrayOf(1))
            val tampered = store.customStatus()!!
            assertEquals(EdgeNarrativeCustomModelState.CORRUPT, tampered.state)
            assertTrue(tampered.detail.contains("大小与导入清单不符"))
            assertNull(store.installedCustomModel())
            assertNull("损坏的导入模型不得被当作就绪模型", store.firstReadyModel())

            // 恢复原文件后删除清单 → CORRUPT（缺少导入清单）
            installed.file.writeBytes(fakeGguf(256))
            assertEquals(EdgeNarrativeCustomModelState.READY, store.customStatus()!!.state)
            assertTrue(File(store.customDir(), EdgeNarrativeModelCatalog.MANIFEST_NAME).delete())
            val noManifest = store.customStatus()!!
            assertEquals(EdgeNarrativeCustomModelState.CORRUPT, noManifest.state)
            assertTrue(noManifest.detail.contains("缺少导入清单"))
            assertNull(store.installedCustomModel())

            assertTrue(store.deleteCustom())
            assertNull(store.customStatus())
            assertFalse(store.customDir().exists())
            assertTrue(store.deleteCustom())
            assertEquals(0L, store.totalBytes())
        } finally {
            deleteRecursively(dir)
        }
    }

    // ------------------------------------------------------------------
    // 预设模型：缺文件 / 不完整下载 / 待校验 / 已校验 / 哈希不匹配 / 删除
    // ------------------------------------------------------------------

    @Test
    fun presetIncompleteDownloadIsRejectedAndRemoved() {
        val dir = tempDir("edge_narrative_preset_")
        try {
            val store = EdgeNarrativeModelStore(File(dir, "models"))
            val preset = EdgeNarrativeModelPreset.QWEN25_05B_INSTRUCT_Q4_K_M
            assertEquals(EdgeNarrativeModelState.NOT_INSTALLED, store.status(preset).state)
            assertNull(store.installedPreset(preset))

            // 不完整 .part → commit 拒绝并删除临时文件
            val part = store.partFile(preset).apply { parentFile?.mkdirs(); writeBytes(ByteArray(128)) }
            assertTrue(part.exists())
            val res = store.commitDownloadedPart(preset)
            assertEquals(EdgeNarrativeModelState.CORRUPT, res.state)
            assertTrue(res.detail.contains("下载文件不完整"))
            assertFalse(part.exists())
            assertFalse(store.presetFile(preset).exists())
            assertEquals(EdgeNarrativeModelState.NOT_INSTALLED, store.status(preset).state)

            // 缺少 .part 时 commit 返回 NOT_INSTALLED
            assertEquals(EdgeNarrativeModelState.NOT_INSTALLED, store.commitDownloadedPart(preset).state)
            assertTrue(store.deletePreset(preset))
            assertNull(store.firstReadyModel())
        } finally {
            deleteRecursively(dir)
        }
    }

    @Test
    fun presetQuickStatusManifestAndHashVerificationFlow() {
        val dir = tempDir("edge_narrative_preset_flow_")
        try {
            val store = EdgeNarrativeModelStore(File(dir, "models"))
            val preset = EdgeNarrativeModelPreset.QWEN25_05B_INSTRUCT_Q4_K_M
            val file = store.presetFile(preset)
            file.parentFile?.mkdirs()
            // 稀疏文件：只占少量磁盘（NTFS 延迟分配），用来验证「大小正确但未校验 / 清单已校验 / 哈希不符」三条路径
            RandomAccessFile(file, "rw").use { it.setLength(preset.approxBytes) }

            // 1) 无清单 → NEEDS_VERIFY（快速状态不读整文件哈希）
            val s1 = store.status(preset)
            assertEquals(EdgeNarrativeModelState.NEEDS_VERIFY, s1.state)
            assertEquals(preset.approxBytes, s1.actualBytes)
            assertNull(store.installedPreset(preset))

            // 2) 清单记录与上游一致 → READY（无哈希的快速路径）
            val manifest = JSONObjectBuilder.presetManifest(preset).toString()
            store.manifestFile(preset).writeText(manifest, Charsets.UTF_8)
            val s2 = store.status(preset)
            assertEquals(EdgeNarrativeModelState.READY, s2.state)
            val installed = store.installedPreset(preset)
            assertNotNull(installed)
            assertEquals(preset.id, installed!!.modelId)
            assertEquals(preset.sha256, installed.sha256)
            assertEquals(preset.approxBytes, installed.bytes)
            assertEquals("Apache-2.0", installed.licenseName)
            assertFalse(installed.isCustom)
            assertEquals(preset.id, store.firstReadyModel()?.modelId)

            // 3) 清单被篡改（sha 不匹配）→ NEEDS_VERIFY
            store.manifestFile(preset).writeText(manifest.replace(preset.sha256.take(8), "00000000"), Charsets.UTF_8)
            assertEquals(EdgeNarrativeModelState.NEEDS_VERIFY, store.status(preset).state)

            // 4) 显式校验：全零文件哈希与上游不符 → CORRUPT
            val verified = store.verify(preset)
            assertEquals(EdgeNarrativeModelState.CORRUPT, verified.state)
            assertTrue(verified.detail.contains("SHA-256 不匹配"))

            // 5) 删除
            assertTrue(store.deletePreset(preset))
            assertFalse(store.presetDir(preset).exists())
            assertEquals(EdgeNarrativeModelState.NOT_INSTALLED, store.status(preset).state)
        } finally {
            deleteRecursively(dir)
        }
    }

    private object JSONObjectBuilder {
        fun presetManifest(preset: EdgeNarrativeModelPreset) = org.json.JSONObject()
            .put("schema", 1)
            .put("kind", "preset")
            .put("modelId", preset.id)
            .put("fileName", preset.fileName)
            .put("bytes", preset.approxBytes)
            .put("sha256", preset.sha256)
            .put("license", preset.licenseName)
            .put("verifiedAt", 1_700_000_000_000L)
    }
}
