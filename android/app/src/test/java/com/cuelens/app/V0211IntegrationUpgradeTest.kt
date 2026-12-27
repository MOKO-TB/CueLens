package com.cuelens.app

import com.cuelens.app.benchmark.TrialArm
import com.cuelens.app.benchmark.TrialBenchmarkDefaults
import com.cuelens.app.benchmark.TrialBenchmarkRecord
import com.cuelens.app.benchmark.TrialBenchmarkStore
import com.cuelens.app.benchmark.TrialErrorCategory
import com.cuelens.app.benchmark.TrialOrder
import com.cuelens.app.benchmark.TrialSampleSource
import com.cuelens.app.benchmark.TrialScenario
import com.cuelens.app.benchmark.TrialTaskType
import com.cuelens.app.bundle.ProjectBundleCodec
import com.cuelens.app.privacy.PrivacyDataFlowBuilder
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * S06 · v0.21.1 重新冻结回归（修复 S07 回传 D-01 / D-02 / D-03 后）：
 *
 * 1. 版本统一为 29 / 0.21.1（v0.20.0 为 27、v0.21.0 为 28；P08 候选集成统一递增为 30 / 0.22.0；
 *    P08-r2 集成统一递增为 31 / 0.22.1，本测试的版本断言随集成版本同步），compileSdk / targetSdk 35、minSdk 26、
 *    Room v19（零迁移）、工程包 `FORMAT_VERSION = 1` / `dbSchemaVersion = 19` 不变；
 * 2. **D-01（R-14）**：AndroidKeyStore AES-256-GCM 改用 Provider 生成的 IV（`cipher.init(ENCRYPT_MODE, key)` 后读取
 *    `cipher.iv`），不得再调用方自建 IV 加密（避免 `CALLER_NONCE_PROHIBITED` 退化明文）；密钥创建显式
 *    `setRandomizedEncryptionRequired(true)`；旧明文 `vlm_api_key` 仍自动迁移为 `ENC1:` 密文并删除明文，迁移失败保留明文并标记未加密；
 * 3. **D-02**：真人试用表单默认版本标签取当前安装包 `versionName`（本候选为 `0.22.1`），不再硬编码 `0.17.1-t10`；
 * 4. **D-03**：试用导出路径在界面/文档中如实说明为应用专属外部目录
 *    `Android/data/com.cuelens.app/files/Documents/CueLens/feedback/`（不是系统公共 Documents），并提示用「分享」另存 / adb pull；
 * 5. 试用记录同意门禁、逐条删除与撤回同意仍保持既有行为。
 */
class V0211IntegrationUpgradeTest {

    private fun repoFile(relative: String): File {
        val candidates = listOf(
            File(relative),
            File("app/$relative"),
            File(System.getProperty("user.dir") ?: ".", relative),
            File(System.getProperty("user.dir") ?: ".", "app/$relative")
        )
        return candidates.firstOrNull { it.isFile }
            ?: error("找不到文件 $relative（已尝试：${candidates.joinToString { it.absolutePath }}）")
    }

    private fun source(relative: String): String =
        repoFile("src/main/java/com/cuelens/app/$relative").readText(Charsets.UTF_8)

    private fun schema(): JSONObject =
        JSONObject(repoFile("schemas/com.cuelens.app.data.CueDatabase/19.json").readText(Charsets.UTF_8))

    // ---------- 1. 版本与固定基线 ----------

    @Test
    fun versionMetadataIsV0211AndRoomStaysAtV19() {
        val gradle = repoFile("build.gradle.kts").readText(Charsets.UTF_8)
        // P08-r2 集成统一递增为 31 / 0.22.1；R 系列集成（R11–R15 + R17 + R18 + R19）统一递增为 32 / 0.23.0。
        assertTrue("v0.23.0 候选集成应统一 versionCode = 32（v0.21.0 为 28 / v0.21.1 为 29 / v0.22.0 为 30 / v0.22.1 为 31）", gradle.contains("versionCode = 32"))
        assertTrue("v0.23.0 候选集成应统一 versionName = 0.23.0", gradle.contains("versionName = \"0.23.0\""))
        listOf("0.22.1", "0.22.0", "0.21.1", "0.21.0", "0.20.0", "0.19.0", "0.18.0", "0.17.1").forEach { old ->
            assertFalse("不得残留旧版本号 $old", gradle.contains("versionName = \"$old\""))
        }
        assertFalse("versionCode 不得仍为 28", gradle.contains("versionCode = 28"))
        assertFalse("versionCode 不得仍为 30", gradle.contains("versionCode = 30"))
        assertFalse("versionCode 不得仍为 29", gradle.contains("versionCode = 29"))
        assertFalse("versionCode 不得仍为 31", gradle.contains("versionCode = 31"))
        assertTrue("compileSdk 保持 35", gradle.contains("compileSdk = 35"))
        assertTrue("minSdk 保持 26", gradle.contains("minSdk = 26"))
        assertTrue("targetSdk 保持 35", gradle.contains("targetSdk = 35"))
        assertTrue("applicationId 保持 com.cuelens.app", gradle.contains("applicationId = \"com.cuelens.app\""))

        val database = schema().getJSONObject("database")
        assertEquals("D-01/D-02/D-03 修复不改 Room schema：仍为 19（零迁移）", 19, database.getInt("version"))
        assertEquals("v19 identityHash 不得变化", "7d05d9ba6dfa9885906a14df245fb17c", database.getString("identityHash"))
        val entities = database.getJSONArray("entities")
        val tables = (0 until entities.length()).map { entities.getJSONObject(it).getString("tableName") }.toSet()
        assertEquals(
            setOf(
                "projects", "shot_slots", "clips", "fact_checks", "motion_overlays",
                "sfx_events", "telemetry_records", "subtitle_cues", "timeline_versions"
            ),
            tables
        )
        assertFalse("不应新增 19→20 迁移", source("data/CueDatabase.kt").contains("MIGRATION_19_20"))
        assertEquals("工程包格式保持 1", 1, ProjectBundleCodec.FORMAT_VERSION)
        assertEquals("工程包 dbSchemaVersion 保持 19", 19, ProjectBundleCodec.DB_SCHEMA_VERSION)

        listOf("okhttp", "retrofit", "ktor", "volley", "play-services-location").forEach { dep ->
            assertFalse("不应新增联网 / 定位依赖 $dep", gradle.contains(dep))
        }
        val manifest = repoFile("src/main/AndroidManifest.xml").readText(Charsets.UTF_8)
        assertFalse(manifest.contains("ACCESS_FINE_LOCATION"))
        assertFalse(manifest.contains("ACCESS_COARSE_LOCATION"))
    }

    // ---------- 2. D-01（R-14）：Keystore AES-256-GCM 使用 Provider IV ----------

    @Test
    fun keystoreApiKeyEncryptUsesProviderGeneratedIvAndKeepsLegacyMigration() {
        val cipherFile = source("data/ApiKeyCipher.kt")
        val keystoreBlock = cipherFile.substringAfter("object AndroidKeystoreApiKeyCipher")
        // Key 生成显式要求 Provider 生成随机 IV；不得改成允许调用方 IV 来绕过。
        assertTrue("AES/GCM Key 应显式 setRandomizedEncryptionRequired(true)", cipherFile.contains("setRandomizedEncryptionRequired(true)"))
        assertFalse("不得用 setRandomizedEncryptionRequired(false) 允许调用方自建 IV", cipherFile.contains("setRandomizedEncryptionRequired(false)"))
        // 加密路径：init(ENCRYPT_MODE, key) 不传 GCMParameterSpec → 读取 cipher.iv → 用 encodeWithIv 按 ENC1 格式封装。
        assertTrue("Keystore 加密应由 Provider 生成 IV（cipher.init(Cipher.ENCRYPT_MODE, key)）", keystoreBlock.contains("cipher.init(Cipher.ENCRYPT_MODE, key)"))
        assertTrue("Keystore 加密应读取 cipher.iv", keystoreBlock.contains("cipher.iv"))
        assertTrue("Keystore 加密应复用 ENC1 封装（encodeWithIv）", keystoreBlock.contains("AesGcmKeyCodec.encodeWithIv(iv, cipherBytes)"))
        assertFalse("Keystore 加密不得再调用调用方自建 IV 的 AesGcmKeyCodec.encrypt", keystoreBlock.contains("AesGcmKeyCodec.encrypt("))
        assertFalse("Keystore 加密不得传 GCMParameterSpec 实参（那是调用方传 IV 的写法）", keystoreBlock.contains("GCMParameterSpec("))
        assertFalse("Keystore 加密 init 不得带参数规范", keystoreBlock.contains("cipher.init(Cipher.ENCRYPT_MODE, key,"))
        assertTrue("Keystore 解密沿用 AesGcmKeyCodec.decrypt（从 ENC1 拆 IV 并 GCMParameterSpec 解密）", keystoreBlock.contains("AesGcmKeyCodec.decrypt(encoded, key)"))
        // 纯 Kotlin 编解码器仍保留 ENC1 格式，新增的 encodeWithIv 校验 12 字节 IV。
        assertTrue(cipherFile.contains("const val PREFIX = \"ENC1:\""))
        assertTrue(cipherFile.contains("fun encodeWithIv(iv: ByteArray, cipherBytes: ByteArray): String"))
        assertTrue(cipherFile.contains("require(iv.size == IV_LENGTH_BYTES)"))

        // 旧明文迁移 / 失败降级 / 加密状态判定。
        val repo = source("data/CueRepositoryBundleAndConfig.kt")
        assertTrue("旧明文应自动尝试迁移为密文", repo.contains("val migrated = AndroidKeystoreApiKeyCipher.encrypt(rawPlain)"))
        assertTrue("迁移成功应写 vlm_api_key_enc", repo.contains("putString(\"vlm_api_key_enc\", migrated)"))
        assertTrue("迁移成功应标记 encrypted_flag=true", repo.contains("putBoolean(\"vlm_api_key_encrypted_flag\", true)"))
        assertTrue("迁移成功才删除明文 vlm_api_key", repo.contains(".remove(\"vlm_api_key\")"))
        assertTrue("加密失败降级保留明文 Key（不丢用户 Key）", repo.contains("putString(\"vlm_api_key\", trimmedKey)"))
        assertTrue("降级应如实标记 encrypted_flag=false", repo.contains("putBoolean(\"vlm_api_key_encrypted_flag\", false)"))
        assertTrue("isApiKeyEncryptedImpl 应要求密文为 ENC1 格式", repo.contains("AesGcmKeyCodec.isEncryptedFormat(prefs.getString(\"vlm_api_key_enc\", null))"))
    }

    @Test
    fun privacyPanelReportsEncryptedOrDegradedStateHonestly() {
        val builder = source("privacy/PrivacyDataFlowBuilder.kt")
        assertTrue(builder.contains("已通过 Android Keystore（AES-256-GCM）加密保存"))
        assertTrue("降级文案应覆盖 Keystore 不可用或加密失败（不谎报设备一定无 Keystore）", builder.contains("当前设备 Keystore 不可用或加密失败，已降级以明文保存"))
        assertTrue(source("ui/screens/SettingsDialog.kt").contains("Android Keystore（AES-256-GCM）加密保存"))
        assertTrue(source("data/LocalDataInventory.kt").contains("Keystore AES-256-GCM 加密"))

        val encrypted = PrivacyDataFlowBuilder.build(hasApiKey = true, telemetry = emptyList(), apiKeyEncrypted = true)
        assertTrue(encrypted.apiKeyStorageNote.contains("Android Keystore"))
        assertTrue(encrypted.apiKeyStorageNote.contains("AES-256-GCM"))
        assertTrue(encrypted.apiKeyStorageNote.contains("SharedPreferences"))
        assertFalse(encrypted.apiKeyStorageNote.contains("降级以明文"))
        val degraded = PrivacyDataFlowBuilder.build(hasApiKey = true, telemetry = emptyList(), apiKeyEncrypted = false)
        assertTrue(degraded.apiKeyStorageNote.contains("降级以明文"))
        assertTrue(degraded.apiKeyStorageNote.contains("Keystore 不可用或加密失败"))
        val none = PrivacyDataFlowBuilder.build(hasApiKey = false, telemetry = emptyList(), apiKeyEncrypted = false)
        assertTrue(none.apiKeyStorageNote.contains("未配置"))
    }

    // ---------- 3. D-02：试用表单默认版本标签取当前冻结版本 ----------

    @Test
    fun trialFormDefaultVersionFollowsCurrentBuildNotOldDraftLabel() {
        // P08-r2 集成时回退标签同步为 0.22.1；R 系列集成（v0.23.0 / 32）同步为 0.23.0。
        assertEquals("当前候选版本回退标签应为 0.23.0", "0.23.0", TrialBenchmarkDefaults.FALLBACK_VERSION_TAG)
        assertEquals("0.23.0", TrialBenchmarkDefaults.defaultVersionTag("0.23.0"))
        assertEquals("0.23.0-internal", TrialBenchmarkDefaults.defaultVersionTag("0.23.0-internal"))
        assertEquals("0.23.0", TrialBenchmarkDefaults.defaultVersionTag(" 0.23.0 "))
        listOf(null, "", "   ", "bad version!", "x".repeat(33), "0.23.0/../").forEach { bad ->
            assertEquals("非法/缺失 versionName 应回退当前候选版本：$bad", "0.23.0", TrialBenchmarkDefaults.defaultVersionTag(bad))
        }
        assertTrue("默认版本标签必须满足表单版本标签正则", TrialBenchmarkRecord.VERSION_LABEL.matches(TrialBenchmarkDefaults.FALLBACK_VERSION_TAG))

        val tab = source("ui/screens/TrialBenchmarkTab.kt")
        assertFalse("表单不得再硬编码旧默认标签 0.17.1-t10", tab.contains("0.17.1-t10"))
        assertTrue("试用页签应使用 TrialBenchmarkDefaults.defaultVersionTag", tab.contains("TrialBenchmarkDefaults.defaultVersionTag("))
        assertTrue("默认版本应取当前安装包 versionName", tab.contains("context.packageManager.getPackageInfo(context.packageName"))
        assertTrue("表单初始草稿应使用默认版本", tab.contains("TrialBenchmarkFormDraft(appVersion = defaultAppVersion)"))
        assertTrue("版本标签占位符应随默认版本", tab.contains("placeholder = defaultAppVersion"))
        assertTrue("保存后表单应重置回默认版本", tab.contains("draft = TrialBenchmarkFormDraft(appVersion = defaultAppVersion)"))
        assertFalse("表单错误示例不得再用旧版本 0.17.1", source("benchmark/TrialBenchmarkForm.kt").contains("例如 0.17.1"))
        assertTrue("表单错误示例应使用当前版本", source("benchmark/TrialBenchmarkForm.kt").contains("例如 0.23.0"))
        assertFalse("表单错误示例不得残留旧版本 0.22.1", source("benchmark/TrialBenchmarkForm.kt").contains("例如 0.22.1"))
    }

    // ---------- 4. D-03：试用导出路径如实说明为应用专属外部目录 ----------

    @Test
    fun trialExportPathIsDisclosedAsAppSpecificExternalDirectory() {
        val exporter = source("data/TrialBenchmarkFileExporter.kt")
        assertTrue(exporter.contains("context.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS)"))
        assertTrue(exporter.contains("const val EXPORT_DIR_NAME = \"feedback\""))
        assertTrue(exporter.contains("Android/data/com.cuelens.app/files/Documents/CueLens/feedback/"))
        assertTrue("导出器注释应说明不是系统公共 Documents", exporter.contains("不是系统公共"))
        val feedbackExporter = source("data/FeedbackPanelFileExporter.kt")
        assertTrue(feedbackExporter.contains("Android/data/com.cuelens.app/files/Documents/CueLens/feedback/"))
        assertTrue(feedbackExporter.contains("不是系统公共 Documents"))

        val tab = source("ui/screens/TrialBenchmarkTab.kt")
        assertTrue("界面应写明实际落盘目录", tab.contains("落盘位置：应用专属外部目录 Android/data/com.cuelens.app/files/Documents/CueLens/feedback/"))
        assertTrue("界面应明确不在系统公共 Documents", tab.contains("不在系统公共 Documents 下"))
        assertTrue("界面应提示卸载清除", tab.contains("卸载应用会清除该目录"))
        assertTrue("界面应提示用分享另存或 adb pull", tab.contains("「分享」另存") && tab.contains("adb pull"))
        assertTrue("导出文件列表应显示实际目录", tab.contains("实际目录："))

        val vm = source("ui/MainViewModelPrivacyAndFeedback.kt")
        assertTrue("导出完成消息应包含应用专属外部目录实际路径", vm.contains("位于应用专属外部目录 \$exportDir"))
        assertTrue("导出完成消息应说明不是系统公共 Documents", vm.contains("不是系统公共 Documents"))
        assertTrue("导出完成消息应提示分享另存", vm.contains("「分享」另存"))
        assertTrue(
            "数据盘点应注明应用专属外部目录与非公共路径",
            source("data/LocalDataInventory.kt").contains("应用专属外部目录 Android/data/com.cuelens.app/files/{Movies/CueLens · Documents/CueLens · exports}（非公共 Documents/Movies）")
        )
    }

    // ---------- 5. 试用记录同意门禁 / 逐条删除 / 撤回仍保持 ----------

    @Test
    fun trialStoreConsentDeleteAndWithdrawStillWork() {
        val store = TrialBenchmarkStore()
        assertNull("未同意不得保存", store.addRecord(trialRecord("S0701", "P07", "0.22.1")))
        store.setRecordingConsent(true)
        val a = store.addRecord(trialRecord("S0701", "P07", "0.22.1"))
        val b = store.addRecord(trialRecord("S0702", "P08", "0.22.1-internal").copy(sampleSource = TrialSampleSource.INTERNAL))
        assertNotNull(a)
        assertNotNull(b)
        assertEquals(2, store.snapshot().records.size)
        assertTrue(store.deleteRecord(a!!.id))
        assertEquals(listOf("S0702"), store.snapshot().records.map { it.sessionCode })
        store.setRecordingConsent(false)
        assertNull("撤回同意后停止新增", store.addRecord(trialRecord("S0703", "P09", "0.22.1")))
        assertEquals(1, store.snapshot().records.size)
        store.setRecordingConsent(true)
        store.setMediaSharingConsent(true)
        store.addRecord(trialRecord("S0704", "P10", "0.22.1"))
        store.clearAll()
        assertTrue(store.snapshot().records.isEmpty())
        assertFalse(store.snapshot().recordingConsent)
        assertFalse(store.snapshot().mediaSharingConsent)
    }

    private fun trialRecord(session: String, participant: String, version: String) = TrialBenchmarkRecord(
        id = 0L, sessionCode = session, participantCode = participant, sampleSource = TrialSampleSource.REAL,
        arm = TrialArm.CURRENT, appVersion = version, scenario = TrialScenario.SCENE_A, order = TrialOrder.AB,
        taskType = TrialTaskType.CONFIRM_AND_EXPORT, editingExperience = com.cuelens.app.benchmark.EditingExperience.SOME,
        attemptOrdinal = 1, startedAtMs = 1_800_000_000_000L, durationMs = 42_000L, completed = true,
        helpCount = 0, undoCount = 1, abandonReason = com.cuelens.app.benchmark.AbandonReason.NONE,
        primaryError = TrialErrorCategory.NONE,
        finalFileStatus = com.cuelens.app.benchmark.FinalFileStatus.CREATED_PLAYABLE
    )
}
