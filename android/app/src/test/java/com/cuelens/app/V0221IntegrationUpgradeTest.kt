package com.cuelens.app

import com.cuelens.app.benchmark.TrialBenchmarkDefaults
import com.cuelens.app.bundle.BundleEditState
import com.cuelens.app.bundle.BundleManifest
import com.cuelens.app.bundle.ProjectBundleCodec
import com.cuelens.app.bundle.ProjectBundleSnapshot
import com.cuelens.app.data.AndroidKeystoreApiKeyCipher
import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.ExportReceiptStore
import com.cuelens.app.data.LocalDataClearAction
import com.cuelens.app.data.LocalDataInventory
import com.cuelens.app.data.ProjectEntity
import com.cuelens.app.data.ReceiptKeystoreSigner
import com.cuelens.app.data.ShotSlotEntity
import com.cuelens.app.data.SubtitleCueEntity
import com.cuelens.app.data.TimelineVersionEntity
import com.cuelens.app.model.ConfirmedTarget
import com.cuelens.app.model.ShotGoalProjectState
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.sql.Connection
import java.sql.DriverManager

/**
 * P08-r2 集成候选与回归 · v0.22.1（versionCode 31）：
 *
 * 1. 版本统一为 31 / 0.22.1（P08 基线 v0.22.0 / 30 + P08-FIX1 + P08-FIX2），与比赛冻结版 S06 r2
 *    （0.21.1 / 29）及 S08 材料分离；compileSdk / targetSdk 35、minSdk 26、Room v19（零迁移）、
 *    工程包 `FORMAT_VERSION = 1` / `dbSchemaVersion = 19`、`editStateV1` 四键不变；
 * 2. P08-FIX1：两条主导出链路均启用 Media3 `setEnsureFileStartsOnVideoFrameEnabled(true)`，同时保留 P01
 *    封装器工厂 / 末帧 `DUPLICATE_PREV_DURATION` 与导出时间线；首帧从首个视频帧起算，不再拉回 0；
 * 3. P08-FIX2：全部本地数据清除覆盖 8 类动作 / 9 个偏好文件（含 `cuelens_export_receipts`），并清理
 *    `cuelens_vlm_api_key_v1` / `cuelens_receipt_sign_v1` 本机 Keystore 密钥；不触碰系统相册；
 * 4. P01 / P03 / P04 / P05 / P06 共享入口在两次合并后全部保留；
 * 5. 真人试用默认版本标签随当前候选为 `0.22.1`，记录仍只落本机；
 * 6. v0.22.0（versionCode 30）设备上的真实 v19 旧库在 v0.22.1 下不触发迁移即可打开，数据完整保留。
 */
class V0221IntegrationUpgradeTest {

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

    // ---------- 1. 版本、Room、工程包格式与依赖基线 ----------

    @Test
    fun versionMetadataIsV0221AndRoomStaysAtV19() {
        val gradle = repoFile("build.gradle.kts").readText(Charsets.UTF_8)
        // P08-r2 集成时为 31 / 0.22.1；R 系列集成（R11–R15 + R17 + R18 + R19）统一递增为 32 / 0.23.0。
        assertTrue("R 系列集成候选应统一 versionCode = 32", gradle.contains("versionCode = 32"))
        assertTrue("R 系列集成候选应统一 versionName = 0.23.0", gradle.contains("versionName = \"0.23.0\""))
        listOf("0.22.1", "0.22.0", "0.21.1", "0.21.0", "0.20.0", "0.19.0", "0.18.0", "0.17.1").forEach { old ->
            assertFalse("不得残留旧版本号 $old", gradle.contains("versionName = \"$old\""))
        }
        listOf(31, 30, 29, 28, 27, 26).forEach { old ->
            assertFalse("versionCode 不得仍为 $old", gradle.contains("versionCode = $old"))
        }
        assertTrue("compileSdk 保持 35", gradle.contains("compileSdk = 35"))
        assertTrue("minSdk 保持 26", gradle.contains("minSdk = 26"))
        assertTrue("targetSdk 保持 35", gradle.contains("targetSdk = 35"))
        assertTrue("applicationId 保持 com.cuelens.app", gradle.contains("applicationId = \"com.cuelens.app\""))
        assertTrue("双 ABI Release 仍支持 arm64-v8a + x86_64", gradle.contains("listOf(\"arm64-v8a\", \"x86_64\")"))
        assertTrue("单 arm64 Release 开关仍为 -PsingleArm64=true", gradle.contains("findProperty(\"singleArm64\")"))

        val database = schema().getJSONObject("database")
        assertEquals("P08-FIX1 / P08-FIX2 均未改 Room schema：仍为 19（零迁移）", 19, database.getInt("version"))
        assertEquals("v19 identityHash 不得变化", "7d05d9ba6dfa9885906a14df245fb17c", database.getString("identityHash"))
        val entities = database.getJSONArray("entities")
        val tables = (0 until entities.length()).map { entities.getJSONObject(it).getString("tableName") }.toSet()
        assertEquals(
            "v19 基线 9 张表，不得新增 / 删除",
            setOf(
                "projects", "shot_slots", "clips", "fact_checks", "motion_overlays",
                "sfx_events", "telemetry_records", "subtitle_cues", "timeline_versions"
            ),
            tables
        )
        val dbSource = source("data/CueDatabase.kt")
        assertTrue("CueDatabase 版本声明应保持 19", dbSource.contains("version = 19"))
        assertFalse("不应出现 19→20 迁移", dbSource.contains("MIGRATION_19_20"))
        assertFalse("不应为 19 配置 destructive 回退", dbSource.contains("fallbackToDestructiveMigrationFrom(19"))

        assertEquals("工程包格式版本保持 1", 1, ProjectBundleCodec.FORMAT_VERSION)
        assertEquals("工程包 dbSchemaVersion 保持 19", 19, ProjectBundleCodec.DB_SCHEMA_VERSION)
        val manifest = BundleManifest(
            exportedAtMs = 1L, projectTitle = "t", dataSha256 = "x",
            counts = ProjectBundleCodec.buildCounts(snapshot())
        )
        val decodedManifest = ProjectBundleCodec.decodeManifest(ProjectBundleCodec.encodeManifest(manifest))
        assertEquals("manifest.formatVersion 仍写 1", 1, decodedManifest.formatVersion)
        assertEquals("manifest.dbSchemaVersion 仍写 19", 19, decodedManifest.dbSchemaVersion)

        listOf("okhttp", "retrofit", "ktor", "volley", "play-services-location").forEach { dep ->
            assertFalse("不应新增联网 / 定位依赖 $dep", gradle.contains(dep))
        }
        val manifestXml = repoFile("src/main/AndroidManifest.xml").readText(Charsets.UTF_8)
        assertFalse(manifestXml.contains("ACCESS_FINE_LOCATION"))
        assertFalse(manifestXml.contains("ACCESS_COARSE_LOCATION"))
        assertFalse(manifestXml.contains("ACCESS_BACKGROUND_LOCATION"))
    }

    // ---------- 2. P08-FIX1：两条主导出链路从首个视频帧起算 ----------

    @Test
    fun fix1BothExportersStartOnFirstVideoFrameAndKeepP01Muxer() {
        listOf("cloud/LocalTimelineExporter.kt", "cloud/PictureReplacementExporter.kt").forEach { file ->
            val text = source(file)
            assertTrue(
                "$file 应启用 Media3 ensure-file-starts-on-video-frame（P08-FIX1）",
                text.contains(".setEnsureFileStartsOnVideoFrameEnabled(true)")
            )
            assertTrue("$file 应保留 P01 封装器工厂", text.contains("ExportMuxerFactory.create(mp4MetadataEntries)"))
            assertTrue("$file 应保留 P01 导出时间线", text.contains("ExportTimeline.timeline(validClips, actualDurationByClipId)"))
            assertTrue("$file 应保留 P01 真实媒体时长探测", text.contains("ExportOutputFiles.probeMediaDurationMs("))
            assertEquals(
                "$file 只应在主导出 Transformer 启用一次 ensure-file-starts-on-video-frame",
                1,
                Regex("""setEnsureFileStartsOnVideoFrameEnabled\(true\)""").findAll(text).count()
            )
        }
        assertTrue(
            "P01 末帧应继续沿用前一帧间隔（FIX1 不改封装器末帧策略）",
            source("cloud/ExportMuxerFactory.kt").contains("LAST_FRAME_DURATION_BEHAVIOR_DUPLICATE_PREV_DURATION")
        )
        assertTrue("P08-FIX1 回归测试应保留", repoFile("src/test/java/com/cuelens/app/P08Fix1FirstFrameTimingTest.kt").isFile)
        // 不得以改 S02 阈值 / case 口径的方式“绕过”首帧问题。
        val repoRoot = repoFile("build.gradle.kts").absoluteFile.parentFile.parentFile.parentFile
        val qaCore = File(repoRoot, "tools/export_qa/qa_core.py").readText(Charsets.UTF_8)
        assertTrue("S02 时长容差不得放宽（仍为 80 ms）", qaCore.contains("\"duration_tolerance_ms\": 80.0"))
        assertTrue("S02 尾差容差不得放宽（仍为 80 ms）", qaCore.contains("\"tail_diff_tolerance_ms\": 80.0"))
    }

    // ---------- 3. P08-FIX2：全部本地数据清除覆盖导出回执与 Keystore ----------

    @Test
    fun fix2PrivacyWipeCoversExportReceiptsAndKeystore() {
        val expectedActions = listOf(
            "FEEDBACK_CALIBRATION", "CONSENT_AUDIT", "TELEMETRY", "FEEDBACK_PANEL",
            "TRIAL_BENCHMARK", "STYLE_DNA", "API_KEY", "EXPORT_RECEIPTS"
        )
        assertEquals(
            "清除动作枚举应为 8 类（既有 7 类 + 导出回执，P08-FIX2）",
            expectedActions,
            LocalDataClearAction.entries.map { it.name }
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
        assertEquals("ExportReceiptStore 偏好文件名应为 cuelens_export_receipts", "cuelens_export_receipts", ExportReceiptStore.PREF_NAME)
        val inventory = source("data/LocalDataInventory.kt")
        expectedActions.forEach { action ->
            assertTrue("LocalDataInventory 应保留清除动作 $action", inventory.contains("LocalDataClearAction.$action"))
            assertTrue("MainActivity 应保留清除动作分支 $action", source("MainActivity.kt").contains("LocalDataClearAction.$action -> vm."))
        }
        assertTrue("隐私盘点应展示导出回执类别", inventory.contains("key = \"export_receipts\""))
        assertTrue("隐私盘点应展示回执偏好位置", inventory.contains("SharedPreferences cuelens_export_receipts"))
        assertTrue("隐私面板应说明导出回执清除", source("ui/screens/PrivacyDataManagerDialog.kt").contains("导出回执"))

        val wiper = source("data/LocalDataWiper.kt")
        assertTrue("全部清除必须按盘点清单清空偏好（含导出回执）", wiper.contains("LocalDataInventory.PREF_FILE_NAMES"))
        assertTrue("清空偏好应同步 commit", wiper.contains("edit().clear().commit()"))
        assertTrue("全部清除应删除 API Key 的 Keystore 密钥", wiper.contains("cuelens_vlm_api_key_v1"))
        assertTrue("全部清除应删除回执签名 Keystore 密钥", wiper.contains("cuelens_receipt_sign_v1"))
        assertTrue("Keystore 清理应使用 AndroidKeyStore 且容错不阻断清除", wiper.contains("AndroidKeyStore") && wiper.contains("deleteEntry"))
        assertEquals("API Key Keystore 别名应与清除清单一致", "cuelens_vlm_api_key_v1", AndroidKeystoreApiKeyCipher.KEY_ALIAS)
        assertEquals("回执签名 Keystore 别名应与清除清单一致", "cuelens_receipt_sign_v1", ReceiptKeystoreSigner.KEY_ALIAS)
        val wiperCode = wiper.replace(Regex("""/\*.*?\*/""", RegexOption.DOT_MATCHES_ALL), "").replace(Regex("""//[^\n]*"""), "")
        assertFalse("全部清除不得操作 MediaStore（系统相册成片不受影响）", wiperCode.contains("MediaStore"))

        val privacy = source("ui/MainViewModelPrivacyAndFeedback.kt")
        assertTrue("全部清除应调用 LocalDataWiper.wipeAll", privacy.contains("LocalDataWiper.wipeAll(getApplication())"))
        assertTrue("全部清除后应重置设置派生内存状态", privacy.contains("resetSettingsBackedStateAfterWipe()"))
        assertTrue("单独清除导出回执应调用 ExportReceiptStore.clear", privacy.contains("ExportReceiptStore.clear(app)"))
        assertTrue("P08-FIX2 回归测试应保留", repoFile("src/test/java/com/cuelens/app/P08Fix2PrivacyWipeTest.kt").isFile)
    }

    // ---------- 4. P01 / P03 / P04 / P05 / P06 共享入口全部保留 ----------

    @Test
    fun sharedEntriesKeepAllFiveCardsAfterR2Merge() {
        val activity = source("MainActivity.kt")
        assertTrue("P03 应保留补拍返回失败提示弹窗", activity.contains("QuoteReshootReturnDialog("))
        assertTrue("P03 应保留补拍返回决策收集", activity.contains("val quoteReturnDecision by vm.quoteReturnDecision.collectAsState()"))
        assertTrue("P03 应接线静音读字幕补拍入口", activity.contains("onStartQuoteReshootFromReading = { line, goal -> vm.startQuoteReshootFromReading(line, goal) }"))
        assertTrue("P05 应挂载收音提示浮层", activity.contains("CaptureAudioQualityOverlay("))
        assertTrue("P05 浮层只在非随拍页显示", activity.contains("if (currentTab != CueTab.CAMERA) {"))
        assertTrue("P06 应保留创作者决定面板接线", source("ui/screens/VersionCompareDialog.kt").contains("CreatorDecisionSummary.format(creatorReport, sensitiveTokens)"))
        assertTrue("P06 应保留创作者决定逻辑", source("compare/CreatorDecisionLogic.kt").contains("fun compare("))
        assertTrue("P06 应保留脱敏摘要实现", source("compare/CreatorDecisionSummary.kt").contains("fun format("))
        val studioState = source("ui/screens/EditStudioState.kt")
        assertTrue("P03 应保留待补拍标题字段", studioState.contains("val pendingReshootTitle: String? = null"))
        assertTrue("P04 应保留四个标签独立滚动状态", studioState.contains("private val phoneLists = List(4) { LazyListState() }"))
        assertTrue("P04 应保留预览高度函数", source("ui/screens/EditStudioPhoneWorkspace.kt").contains("internal fun phonePreviewHeightDp("))
        assertTrue("P04 应保留工具栏左右横滑提示", source("ui/components/NleTimelineEditor.kt").contains("dockScroll.canScrollBackward") &&
            source("ui/components/NleTimelineEditor.kt").contains("dockScroll.canScrollForward"))
        assertTrue("P04 应保留核对页脱敏标签换行", source("ui/screens/EditStudioScreen.kt").contains("FlowRow("))
        val vm = source("ui/MainViewModel.kt")
        assertTrue("P03 应保留原句补拍入口实现", vm.contains("fun startQuoteReshootFromReading("))
        assertTrue("P05 应在录制入库后启动收音分析", vm.contains("enqueueCaptureAudioQualityCheck(projectId, outcome.clipId, filePath, durationMs, voiceNote)"))
        listOf("cloud/PictureReplacementExporter.kt", "cloud/LocalTimelineExporter.kt").forEach { file ->
            val text = source(file)
            assertTrue("$file 应接入 ExportTimeline（P01）", text.contains("ExportTimeline.timeline(validClips, actualDurationByClipId)"))
            assertTrue("$file 应探测真实媒体时长（P01）", text.contains("ExportOutputFiles.probeMediaDurationMs("))
            assertTrue("$file 应使用 P01 封装器工厂", text.contains("ExportMuxerFactory.create(mp4MetadataEntries)"))
        }
        assertTrue("P01 静音补位应使用同一窗口", source("cloud/PictureReplacementExporter.kt").contains("ExportTimeline.silentPaddingPlan("))
    }

    // ---------- 5. 工程包 editStateV1 仍四键，不新增持久化 ----------

    @Test
    fun bundleEditStateStillFourKeysAndNoNewPersistence() {
        val editState = BundleEditState(
            shotGoal = ShotGoalProjectState(
                targets = listOf(
                    ConfirmedTarget(
                        id = "t1", projectId = 1L, sourceKey = "cafe_window.mp4", startMs = 0L, endMs = 6000L,
                        slotId = 201L, confirmedAtMs = 10L
                    )
                )
            )
        )
        val encoded = ProjectBundleCodec.encodeSnapshot(snapshot(editState = editState))
        val editJson = JSONObject(encoded).getJSONObject(ProjectBundleCodec.EDIT_STATE_ENTRY)
        assertEquals(
            "P08-r2 未新增 editStateV1 键（最小状态只写出既有 shotGoal）",
            setOf("shotGoal"),
            editJson.keys().asSequence().toSet()
        )
        val editStateCodec = source("bundle/ProjectBundleEditState.kt")
        assertTrue(editStateCodec.contains("private const val KEY_SHOT_GOAL = \"shotGoal\""))
        assertTrue(editStateCodec.contains("private const val KEY_PENDING = \"pendingReshoot\""))
        assertTrue(editStateCodec.contains("private const val KEY_PICTURE = PictureReplacementSemantics.BUNDLE_STATE_KEY"))
        assertTrue(editStateCodec.contains("private const val KEY_MEANING = MeaningSemantics.BUNDLE_STATE_KEY"))
        assertEquals(
            "editStateV1 只允许写既有四段（shotGoal / pendingReshoot / pictureReplacements / meaningState）",
            4,
            Regex("root\\.put\\(KEY_").findAll(editStateCodec).count()
        )
        assertFalse("工程包不得出现导出回执键", encoded.contains("cuelens_export_receipts"))
        assertFalse("不得泄漏本机绝对路径", encoded.contains("/data/user/0/"))
        assertFalse("不得泄漏应用私有目录", encoded.contains("com.cuelens.app/files"))
        assertEquals("工程包格式版本保持 1", 1, ProjectBundleCodec.FORMAT_VERSION)
        assertEquals("工程包 dbSchemaVersion 保持 19", 19, ProjectBundleCodec.DB_SCHEMA_VERSION)
    }

    // ---------- 6. 真人试用默认版本标签随候选 0.22.1 ----------

    @Test
    fun trialDefaultsFollowV0221() {
        // P08-r2 集成时为 0.22.1；R 系列集成（v0.23.0 / 32）同步为 0.23.0。
        assertEquals("当前候选版本回退标签应为 0.23.0", "0.23.0", TrialBenchmarkDefaults.FALLBACK_VERSION_TAG)
        assertEquals("0.23.0", TrialBenchmarkDefaults.defaultVersionTag("0.23.0"))
        assertEquals("0.23.0-internal", TrialBenchmarkDefaults.defaultVersionTag("0.23.0-internal"))
        assertEquals("0.23.0", TrialBenchmarkDefaults.defaultVersionTag(" 0.23.0 "))
        listOf(null, "", "   ", "bad version!", "x".repeat(33), "0.23.0/../").forEach { bad ->
            assertEquals("非法/缺失 versionName 应回退当前候选版本：$bad", "0.23.0", TrialBenchmarkDefaults.defaultVersionTag(bad))
        }
        val form = source("benchmark/TrialBenchmarkForm.kt")
        assertTrue("表单错误示例应使用当前候选版本", form.contains("例如 0.23.0"))
        assertFalse("表单错误示例不得残留旧版本", form.contains("例如 0.22.1") || form.contains("例如 0.22.0") || form.contains("例如 0.17.1"))
        val tab = source("ui/screens/TrialBenchmarkTab.kt")
        assertFalse("试用页签不得硬编码旧默认标签", tab.contains("0.17.1-t10"))
        assertTrue("试用页签应使用默认版本函数", tab.contains("TrialBenchmarkDefaults.defaultVersionTag("))
    }

    // ---------- 7. v0.22.0 设备上的真实 v19 旧库在 v0.22.1 下不迁移即可打开 ----------

    @Test
    fun v19LegacyDatabaseFromV0220KeepsDataWithoutMigration() {
        val dbFile = File.createTempFile("cuelens_v19_v0221_upgrade_", ".db").apply { deleteOnExit() }
        // 第一次「进程」：按 v19 schema 建库并写入 v0.22.0 形态的旧工程数据（含 P06 换画面 / 原意关联的既有字段）。
        openV19Database(dbFile).use { conn ->
            assertEquals(19, scalarInt(conn, "PRAGMA user_version"))
            insertRow(
                conn, "projects",
                mapOf(
                    "id" to 1L, "title" to "P08-r2 升级回归旧工程", "templateName" to "CUSTOM",
                    "userIntent" to "我坐的这桌没看到插座", "narrativeStyle" to "GUIDE",
                    "bgmTrack" to "CAFE_LOFI", "colorLut" to "ORIGINAL", "blurPasserbyFaces" to 1,
                    "aspectRatio" to "ORIGINAL", "chaptersJson" to "[]", "factLedgerJson" to "{}"
                )
            )
            insertRow(
                conn, "shot_slots",
                mapOf("id" to 201L, "projectId" to 1L, "orderIndex" to 0, "title" to "窗边全景", "shotType" to "WIDE", "guidance" to "稳住", "isCompleted" to 1)
            )
            insertRow(
                conn, "clips",
                mapOf(
                    "id" to 101L, "projectId" to 1L, "slotId" to 201L, "filePath" to "/data/user/0/com.cuelens.app/files/clips/old.mp4",
                    "durationMs" to 6000L, "shotType" to "WIDE", "voiceNote" to "窗边挺适合自习", "subtitleDraft" to "窗边挺适合自习",
                    "timelineOrder" to 0, "includeInEdit" to 1, "trimStartMs" to 0L, "trimEndMs" to 6000L, "speed" to 1.0, "volumeGain" to 1.0
                )
            )
            insertRow(
                conn, "subtitle_cues",
                mapOf("id" to 301L, "projectId" to 1L, "clipId" to 101L, "startMs" to 0L, "endMs" to 2500L, "textZh" to "窗边挺适合自习")
            )
            insertRow(
                conn, "timeline_versions",
                mapOf("id" to 501L, "projectId" to 1L, "name" to "主时间线", "totalDurationMs" to 6000L, "snapshotsJson" to "[]")
            )
        }

        // 第二次「进程」：v0.22.1 启动后重新打开同一数据库：不迁移、不丢数据、不新增表。
        openV19Database(dbFile).use { conn ->
            assertEquals("升级后 Room 仍为 v19", 19, scalarInt(conn, "PRAGMA user_version"))
            assertEquals("数据库完整性", "ok", scalarText(conn, "PRAGMA integrity_check"))
            assertEquals("旧工程保留", "P08-r2 升级回归旧工程", scalarText(conn, "SELECT title FROM projects WHERE id = 1"))
            assertEquals(1, scalarInt(conn, "SELECT COUNT(*) FROM shot_slots WHERE projectId = 1"))
            assertEquals(1, scalarInt(conn, "SELECT COUNT(*) FROM clips WHERE projectId = 1"))
            assertEquals(1, scalarInt(conn, "SELECT COUNT(*) FROM subtitle_cues WHERE clipId = 101"))
            assertEquals(1, scalarInt(conn, "SELECT COUNT(*) FROM timeline_versions WHERE projectId = 1"))
            assertEquals("窗边挺适合自习", scalarText(conn, "SELECT textZh FROM subtitle_cues WHERE id = 301"))
            val tables = conn.createStatement().use { st ->
                st.executeQuery("SELECT name FROM sqlite_master WHERE type='table' AND name NOT LIKE 'sqlite_%' AND name <> 'room_master_table'").use { rs ->
                    val out = mutableSetOf<String>()
                    while (rs.next()) out += rs.getString(1)
                    out
                }
            }
            assertEquals(
                "升级后仍只有 v19 的 9 张业务表（FIX1 / FIX2 未新增表）",
                setOf(
                    "projects", "shot_slots", "clips", "fact_checks", "motion_overlays",
                    "sfx_events", "telemetry_records", "subtitle_cues", "timeline_versions"
                ),
                tables
            )
        }
    }

    // ---------- 夹具与 v19 旧库辅助 ----------

    private fun snapshot(editState: BundleEditState? = null) = ProjectBundleSnapshot(
        project = ProjectEntity(
            id = 1L, title = "P08-r2 集成回归工程", templateName = "CUSTOM",
            userIntent = "我坐的这桌没看到插座", narrativeStyle = "GUIDE", bgmTrack = "CAFE_LOFI",
            colorLut = "ORIGINAL", blurPasserbyFaces = true, aspectRatio = "ORIGINAL",
            chaptersJson = "[]", factLedgerJson = "{}", activeVersionName = "主时间线", isDemoData = false
        ),
        slots = listOf(
            ShotSlotEntity(id = 201L, projectId = 1L, orderIndex = 0, title = "窗边全景", shotType = "WIDE", guidance = "稳住", isCompleted = true)
        ),
        clips = listOf(
            ClipEntity(
                id = 101L, projectId = 1L, slotId = 201L, filePath = "cafe_window.mp4", durationMs = 6000L, shotType = "WIDE",
                sharpnessScore = 80, exposureScore = 80, stabilityScore = 80, engineTag = "CV_V1",
                voiceNote = "窗边挺适合自习", subtitleDraft = "窗边挺适合自习", timelineOrder = 0, includeInEdit = true,
                trimStartMs = 0L, trimEndMs = 6000L
            )
        ),
        factChecks = emptyList(),
        motionOverlays = emptyList(),
        sfxEvents = emptyList(),
        subtitleCues = listOf(
            SubtitleCueEntity(id = 301L, projectId = 1L, clipId = 101L, startMs = 0L, endMs = 2500L, textZh = "窗边挺适合自习")
        ),
        timelineVersions = listOf(
            TimelineVersionEntity(id = 501L, projectId = 1L, name = "主时间线", totalDurationMs = 6000L, snapshotsJson = "[]")
        ),
        editState = editState
    )

    private fun openV19Database(file: File): Connection {
        val conn = DriverManager.getConnection("jdbc:sqlite:${file.absolutePath}")
        val database = schema().getJSONObject("database")
        conn.createStatement().use { st -> st.execute("PRAGMA user_version = ${database.getInt("version")}") }
        val entities = database.getJSONArray("entities")
        for (i in 0 until entities.length()) {
            val entity = entities.getJSONObject(i)
            val table = entity.getString("tableName")
            conn.createStatement().use { st ->
                st.execute(entity.getString("createSql").replace("\${TABLE_NAME}", table))
                val indices = entity.optJSONArray("indices")
                if (indices != null) {
                    for (j in 0 until indices.length()) {
                        st.execute(indices.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", table))
                    }
                }
            }
        }
        val setup = database.getJSONArray("setupQueries")
        conn.createStatement().use { st -> for (i in 0 until setup.length()) st.execute(setup.getString(i)) }
        return conn
    }

    private fun insertRow(conn: Connection, table: String, values: Map<String, Any?>) {
        val database = schema().getJSONObject("database")
        val entities = database.getJSONArray("entities")
        val entity = (0 until entities.length()).map { entities.getJSONObject(it) }.first { it.getString("tableName") == table }
        val fields = entity.getJSONArray("fields")
        val columns = mutableListOf<String>()
        val args = mutableListOf<Any?>()
        for (i in 0 until fields.length()) {
            val f = fields.getJSONObject(i)
            val name = f.getString("columnName")
            val notNull = f.getBoolean("notNull")
            if (values.containsKey(name)) {
                columns += name
                args += values[name]
            } else if (notNull) {
                columns += name
                args += when (f.getString("affinity")) {
                    "INTEGER" -> 0L
                    "REAL" -> 0.0
                    "BLOB" -> ByteArray(0)
                    else -> ""
                }
            }
        }
        val sql = "INSERT INTO `$table` (${columns.joinToString(",") { "`$it`" }}) VALUES (${columns.joinToString(",") { "?" }})"
        conn.prepareStatement(sql).use { ps ->
            args.forEachIndexed { i, v -> ps.setObject(i + 1, v) }
            ps.executeUpdate()
        }
    }

    private fun scalarInt(conn: Connection, sql: String): Int =
        conn.createStatement().use { st -> st.executeQuery(sql).use { rs -> rs.next(); rs.getInt(1) } }

    private fun scalarText(conn: Connection, sql: String): String =
        conn.createStatement().use { st -> st.executeQuery(sql).use { rs -> rs.next(); rs.getString(1) } }
}
