package com.cuelens.app

import com.cuelens.app.data.LocalDataClearAction
import com.cuelens.app.data.LocalDataInventory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * P08-FIX2：全部本地数据清除后清理 `cuelens_export_receipts` 残留。
 *
 * 回归契约：
 * 1. 隐私清除动作 8 类（既有 7 类 + 导出回执），每类都在 LocalDataInventory 声明并由 MainActivity 接线；
 * 2. `cuelens_export_receipts` 纳入 `LocalDataInventory.PREF_FILE_NAMES`（全部清除清单）与隐私盘点；
 * 3. 主源码中所有 SharedPreferences 文件名均被全部清除清单覆盖（静态扫描防再次遗漏）；
 * 4. ExportReceiptStore 提供同步清除 / 条数读取，单独清除回执时同步复位内存状态；
 * 5. 全部清除后复位由 cuelens_settings 派生的内存状态（包装 / 配方 / 环境声床）、创作回执状态与小组件快照；
 * 6. 全部清除只删除应用私有 / 应用专属外部目录，不触碰系统相册（MediaStore / 公共 Movies、Pictures）；
 * 7. 全部清除同时移除本机 Keystore 中的 API Key 与回执签名密钥（不残留本机密钥材料）。
 */
class P08Fix2PrivacyWipeTest {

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

    private fun repoDir(relative: String): File {
        val candidates = listOf(
            File(relative),
            File("app/$relative"),
            File(System.getProperty("user.dir") ?: ".", relative),
            File(System.getProperty("user.dir") ?: ".", "app/$relative")
        )
        return candidates.firstOrNull { it.isDirectory }
            ?: error("找不到目录 $relative（已尝试：${candidates.joinToString { it.absolutePath }}）")
    }

    private fun mainSources(): List<Pair<String, String>> {
        val root = repoDir("src/main/java/com/cuelens/app")
        return root.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .map { it.relativeTo(root).path to it.readText(Charsets.UTF_8) }
            .toList()
    }

    /** 去掉行注释与块注释，避免注释里的说明文字（如「MediaStore 管理」）被当作实际代码。 */
    private fun withoutComments(text: String): String =
        text.replace(Regex("""/\*.*?\*/""", RegexOption.DOT_MATCHES_ALL), "")
            .replace(Regex("""//[^\n]*"""), "")

    /** 扫描主源码中的 SharedPreferences 文件名：getSharedPreferences("x") 与 PREF_NAME / PREFS_NAME 常量。 */
    private fun sharedPreferencesNamesInMainSources(): Map<String, Set<String>> {
        val direct = Regex("""getSharedPreferences\(\s*"([^"]+)"""")
        val constDecl = Regex("""\b(?:PREF_NAME|PREFS_NAME)\s*=\s*"([^"]+)"""")
        val out = linkedMapOf<String, MutableSet<String>>()
        mainSources().forEach { (path, text) ->
            (direct.findAll(text) + constDecl.findAll(text)).forEach { match ->
                out.getOrPut(match.groupValues[1]) { mutableSetOf() }.add(path)
            }
        }
        return out
    }

    @Test
    fun privacyClearHasEightActionsIncludingExportReceipts() {
        val expected = listOf(
            "FEEDBACK_CALIBRATION", "CONSENT_AUDIT", "TELEMETRY", "FEEDBACK_PANEL",
            "TRIAL_BENCHMARK", "STYLE_DNA", "API_KEY", "EXPORT_RECEIPTS"
        )
        assertEquals(
            "隐私清除动作应为 8 类（既有 7 类 + 导出回执）",
            expected,
            LocalDataClearAction.entries.map { it.name }
        )
        val inventory = source("data/LocalDataInventory.kt")
        val activity = source("MainActivity.kt")
        expected.forEach { action ->
            assertTrue("LocalDataInventory 应声明清除动作 $action", inventory.contains("LocalDataClearAction.$action"))
            assertTrue("MainActivity 应接线清除动作 $action", activity.contains("LocalDataClearAction.$action -> vm."))
        }
        assertTrue("导出回执清除动作应有明确文案", inventory.contains("清除导出回执"))
    }

    @Test
    fun exportReceiptPrefIsInWipeListAndInventory() {
        assertEquals(
            "ExportReceiptStore 偏好文件名应为 cuelens_export_receipts",
            "cuelens_export_receipts",
            com.cuelens.app.data.ExportReceiptStore.PREF_NAME
        )
        assertTrue(
            "cuelens_export_receipts 必须在全部清除偏好清单中",
            "cuelens_export_receipts" in LocalDataInventory.PREF_FILE_NAMES
        )
        val expectedPrefs = setOf(
            "cuelens_settings", "cuelens_feedback", "cuelens_feedback_panel", "cuelens_trial_benchmark",
            "cuelens_style_dna", "cuelens_privacy_consent", "cuelens_widget_state", "cuelens_recycle_bin",
            "cuelens_export_receipts"
        )
        assertEquals(
            "全部清除偏好清单应覆盖 9 个本机偏好文件（既有 8 个 + 导出回执）",
            expectedPrefs,
            LocalDataInventory.PREF_FILE_NAMES.toSet()
        )
        val inventory = source("data/LocalDataInventory.kt")
        assertTrue("隐私盘点应展示导出回执类别", inventory.contains("key = \"export_receipts\""))
        assertTrue("隐私盘点应展示回执偏好位置", inventory.contains("SharedPreferences cuelens_export_receipts"))
        assertTrue("隐私盘点应提供导出回执清除动作", inventory.contains("clearAction = LocalDataClearAction.EXPORT_RECEIPTS"))
        val wiper = source("data/LocalDataWiper.kt")
        assertTrue("全部清除必须按盘点清单清空偏好（含导出回执）", wiper.contains("LocalDataInventory.PREF_FILE_NAMES"))
        assertTrue("清空偏好应同步 commit", wiper.contains("edit().clear().commit()"))
    }

    @Test
    fun everySharedPreferencesFileInMainSourcesIsCoveredByWipeList() {
        val discovered = sharedPreferencesNamesInMainSources()
        val covered = LocalDataInventory.PREF_FILE_NAMES.toSet()
        val missing = discovered.keys - covered
        assertTrue(
            "以下 SharedPreferences 文件未纳入全部清除清单：$missing（来源：${missing.associateWith { discovered[it] }}）",
            missing.isEmpty()
        )
        assertTrue(
            "主源码扫描应覆盖全部 9 个本机偏好文件，实际：${discovered.keys}",
            discovered.keys.containsAll(covered)
        )
        assertTrue("cuelens_export_receipts 应被扫描到", "cuelens_export_receipts" in discovered)
    }

    @Test
    fun exportReceiptStoreSupportsTargetedClearAndCount() {
        val store = source("data/ExportReceiptStore.kt")
        assertTrue(
            "ExportReceiptStore 应公开偏好文件名常量",
            store.contains("const val PREF_NAME = \"cuelens_export_receipts\"")
        )
        assertTrue(
            "ExportReceiptStore 应提供同步清除入口",
            Regex("""fun clear\(context: Context\)""").containsMatchIn(store) && store.contains(".edit().clear().commit()")
        )
        assertTrue(
            "ExportReceiptStore 应提供回执条数读取（供盘点）",
            Regex("""fun count\(context: Context\)""").containsMatchIn(store)
        )
        val privacy = source("ui/MainViewModelPrivacyAndFeedback.kt")
        assertTrue("应实现单独清除导出回执", privacy.contains("internal fun MainViewModel.clearExportReceiptsImpl()"))
        assertTrue("单独清除导出回执应调用 ExportReceiptStore.clear", privacy.contains("ExportReceiptStore.clear(app)"))
        assertTrue(
            "单独清除导出回执应清空内存中的回执导出状态",
            privacy.contains("_creationReceiptExportFiles.value = emptyList()") &&
                privacy.contains("_creationReceiptMessage.value = null")
        )
        assertTrue(
            "MainActivity 应接线导出回执清除动作",
            source("MainActivity.kt").contains("LocalDataClearAction.EXPORT_RECEIPTS -> vm.clearExportReceipts()")
        )
    }

    @Test
    fun wipeDisablesAutomaticDemoWithoutBlockingManualInstall() {
        val installer = source("cloud/DemoProjectInstaller.kt")
        val automatic = installer.substringAfter("suspend fun ensureFirstLaunchDemo")
            .substringBefore("suspend fun install(")
        val manual = installer.substringAfter("suspend fun install(").substringBefore("suspend fun reset(")
        assertTrue(automatic.contains("if (isAutomaticDemoDisabled(context)) return@withLock null"))
        assertFalse(manual.contains("isAutomaticDemoDisabled"))
        assertTrue(installer.contains("context.noBackupFilesDir"))
        assertTrue(source("data/LocalDataWiper.kt").contains("DemoProjectInstaller.withLocalDataWipe(app)"))
        assertTrue(source("ui/MainViewModelPrivacyAndFeedback.kt").contains("_demoQuickStart.value = DemoQuickStartState()"))
    }

    @Test
    fun wipeResetsInMemoryStateAndRefreshesWidgetSnapshot() {
        val privacy = source("ui/MainViewModelPrivacyAndFeedback.kt")
        assertTrue(
            "全部清除后应重置由 cuelens_settings 派生的内存状态（包装 / 配方 / 环境声床）",
            privacy.contains("resetSettingsBackedStateAfterWipe()")
        )
        val vm = source("ui/MainViewModel.kt")
        assertTrue("清除后应重新加载包装配置默认值", vm.contains("_brandingConfig.value = loadBrandingConfig()"))
        assertTrue("清除后应重新加载配方默认值（内置配方 + 空自定义）", vm.contains("_recipePresets.value = loadRecipePresets()"))
        assertTrue("清除后环境声床应回到关闭", vm.contains("_ambienceType.value = AmbienceBedType.OFF"))
        assertTrue("全部清除后应清空创作回执导出文件路径", privacy.contains("_creationReceiptExportFiles.value = emptyList()"))
        assertTrue("全部清除后应清空创作回执提示", privacy.contains("_creationReceiptMessage.value = null"))
        assertTrue("全部清除后应刷新小组件快照", privacy.contains("LocalDataWiper.refreshWidgetAfterWipe(getApplication())"))
        val wiper = source("data/LocalDataWiper.kt")
        assertTrue("刷新小组件应调用 resetAfterWipe", wiper.contains("CueLensWidgetUpdater.resetAfterWipe(context)"))
        val updater = source("widget/CueLensWidgetUpdater.kt")
        assertTrue(
            "resetAfterWipe 应持久化空快照并刷新全部小组件",
            updater.contains("WidgetHomeSnapshot.empty(System.currentTimeMillis())") &&
                updater.contains("persist(context, snapshot)") &&
                updater.contains("refreshAllWidgets(context)")
        )
    }

    @Test
    fun wipeKeepsSystemGalleryAndOnlyDeletesAppPrivateStorage() {
        val wiper = source("data/LocalDataWiper.kt")
        assertTrue("全部清除应删除应用私有 filesDir 子项", wiper.contains("deleteChildren(app.filesDir)"))
        assertTrue("全部清除应删除应用私有 cacheDir 子项", wiper.contains("deleteChildren(app.cacheDir)"))
        assertTrue(
            "全部清除应删除应用专属外部目录子项",
            wiper.contains("app.getExternalFilesDir(null)?.let { deleted += deleteChildren(it) }")
        )
        val wiperCode = withoutComments(wiper)
        assertFalse("全部清除不得操作 MediaStore（系统相册成片不受影响）", wiperCode.contains("MediaStore"))
        assertFalse(
            "全部清除不得删除公共 Movies / Pictures 目录",
            wiperCode.contains("getExternalStoragePublicDirectory") ||
                wiperCode.contains("Environment.DIRECTORY_MOVIES") ||
                wiperCode.contains("Environment.DIRECTORY_PICTURES")
        )
        assertTrue("应保留系统相册成片不受影响的说明", wiper.contains("系统相册"))
    }

    @Test
    fun wipeAlsoRemovesLocalKeystoreKeyMaterial() {
        assertEquals(
            "API Key Keystore 别名应与清除清单一致",
            "cuelens_vlm_api_key_v1",
            com.cuelens.app.data.AndroidKeystoreApiKeyCipher.KEY_ALIAS
        )
        assertEquals(
            "回执签名 Keystore 别名应与清除清单一致",
            "cuelens_receipt_sign_v1",
            com.cuelens.app.data.ReceiptKeystoreSigner.KEY_ALIAS
        )
        val wiper = source("data/LocalDataWiper.kt")
        assertTrue("全部清除应删除 API Key 的 Keystore 密钥", wiper.contains("cuelens_vlm_api_key_v1"))
        assertTrue("全部清除应删除回执签名 Keystore 密钥", wiper.contains("cuelens_receipt_sign_v1"))
        assertTrue("Keystore 清理应使用 AndroidKeyStore 且容错不阻断清除", wiper.contains("AndroidKeyStore") && wiper.contains("deleteEntry"))
        val inventory = source("data/LocalDataInventory.kt")
        assertTrue(
            "隐私盘点应说明全部清除会移除 Keystore 密钥",
            inventory.contains("Keystore") && inventory.contains("cuelens_vlm_api_key_v1") && inventory.contains("cuelens_receipt_sign_v1")
        )
    }
}
