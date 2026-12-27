package com.cuelens.app

import com.cuelens.app.animatic.AnimaticCopy
import com.cuelens.app.benchmark.AbandonReason
import com.cuelens.app.benchmark.EditingExperience
import com.cuelens.app.benchmark.FinalFileStatus
import com.cuelens.app.benchmark.TrialArm
import com.cuelens.app.benchmark.TrialBenchmarkCodec
import com.cuelens.app.benchmark.TrialBenchmarkRecord
import com.cuelens.app.benchmark.TrialBenchmarkSnapshot
import com.cuelens.app.benchmark.TrialBenchmarkStore
import com.cuelens.app.benchmark.TrialErrorCategory
import com.cuelens.app.benchmark.TrialOrder
import com.cuelens.app.benchmark.TrialSampleSource
import com.cuelens.app.benchmark.TrialScenario
import com.cuelens.app.benchmark.TrialTaskType
import com.cuelens.app.bundle.BundleEditState
import com.cuelens.app.bundle.BundleManifest
import com.cuelens.app.bundle.BundlePendingReshoot
import com.cuelens.app.bundle.BundlePictureReplacement
import com.cuelens.app.bundle.ProjectBundleCodec
import com.cuelens.app.bundle.ProjectBundleSnapshot
import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.FactCheckEntity
import com.cuelens.app.data.InMemoryKeyValueStore
import com.cuelens.app.data.ProjectEntity
import com.cuelens.app.data.ShotGoalStore
import com.cuelens.app.data.ShotSlotEntity
import com.cuelens.app.data.SubtitleCueEntity
import com.cuelens.app.data.TimelineVersionEntity
import com.cuelens.app.data.TrialBenchmarkPreferences
import com.cuelens.app.meaning.MeaningDecision
import com.cuelens.app.meaning.MeaningDecisionKind
import com.cuelens.app.meaning.MeaningOrigin
import com.cuelens.app.meaning.MeaningProjectState
import com.cuelens.app.meaning.MeaningSemantics
import com.cuelens.app.meaning.MeaningSourceKind
import com.cuelens.app.meaning.MeaningSourceRecord
import com.cuelens.app.meaning.MeaningStore
import com.cuelens.app.meaning.TranscriptionConfidence
import com.cuelens.app.model.ConfirmedTarget
import com.cuelens.app.model.ShotGoalProjectState
import com.cuelens.app.model.ShotType
import com.cuelens.app.replace.PictureFitMode
import com.cuelens.app.replace.PictureReplacementAssociation
import com.cuelens.app.replace.PictureReplacementSemantics
import com.cuelens.app.replace.PictureReplacementStore
import com.cuelens.app.reshoot.PendingReshootRecord
import com.cuelens.app.reshoot.PendingReshootStore
import com.cuelens.app.reshoot.ReshootInsertSlot
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.sql.Connection
import java.sql.DriverManager

/**
 * 任务卡 11c（v0.20.0 最终集成发布）· 任务卡 09 / 10 合入后的集成回归：
 *
 * 1. 版本统一为 27 / 0.20.0（S06 候选冻结统一递增为 28 / 0.21.0；D-01/D-02/D-03 修复后重新冻结统一递增为
 *    29 / 0.21.1；P08 候选集成统一递增为 30 / 0.22.0；P08-r2 集成统一递增为 31 / 0.22.1，
 *    本测试的版本断言随集成版本同步）；
 *    Room 仍为 v19（零迁移），`.cuelens.zip` 保持 `FORMAT_VERSION = 1` / `dbSchemaVersion = 19`，
 *    不新增联网 / 定位依赖；09 试看占位只在内存，10 真人试用匿名记录只落独立本机偏好；
 * 2. v0.19.0 设备上的旧库 + 旧工程（字幕、手工场记、已确认事实、锁定片段、重复引用、遮罩、待补拍任务）叠加
 *    07 `picture_replacements_v1`、08 `meaning_check_v1`、09 生成草稿写出的时间线版本（草稿前旧版 / 试看草稿）
 *    与 10 `cuelens_trial_benchmark` 匿名试用记录后，杀进程重开仍完整保留，不触发 schema 迁移；
 * 3. 09 生成草稿只表现为既有 `timeline_versions` / `clips` 字段，随工程包往返并由旧客户端按既有字段读取；
 *    试看会话、占位文字与 10 匿名试用记录不进入工程包 / 工程导出；不泄漏绝对路径；
 * 4. v0.17.1 / v0.18.0 / v0.19.0 形态的旧包（editStateV1 逐步增加可选段）在 v0.20.0 均可导入；v0.20.0 包未新增
 *    editStateV1 键，旧客户端忽略未知键后仍可读取旧字段；
 * 5. 10 匿名试用记录默认关闭同意、未同意拒绝写入、清除同时撤回同意；记录内容不含原话 / 路径 / 设备标识，
 *    仅本机保存且不随项目工程包 / 工程数据快照导出；
 * 6. 共享入口（MainActivity / MainViewModel / CueRepository）同时保留 09 试看入口与 10 试用页签接入，
 *    占位文字常量不被导出器 / 发布前检查 / 工程包引用。
 */
class V0200IntegrationUpgradeTest {

    // ---------- 定位仓库内文件（Gradle 单测工作目录为 android/app） ----------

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

    // ---------- 1. 版本、Room 与共享入口基线 ----------

    @Test
    fun versionMetadataIsV0200AndRoomStaysAtV19() {
        val gradle = repoFile("build.gradle.kts").readText(Charsets.UTF_8)
        // v0.20.0 集成时为 27 / 0.20.0；S06 候选冻结（v0.21.0）统一递增为 28 / 0.21.0；
        // D-01/D-02/D-03 修复后重新冻结（v0.21.1）统一递增为 29 / 0.21.1；P08 候选集成（v0.22.0）统一递增为
        // 30 / 0.22.0；P08-r2 集成（FIX1 + FIX2）统一递增为 31 / 0.22.1；R 系列集成（R11–R15 + R17 + R18 + R19）
        // 统一递增为 32 / 0.23.0，本断言随集成版本同步，
        // 09 / 10 的 Room v19 零迁移 / 工程包格式 / 禁止联网依赖断言保持不变。
        assertTrue("v0.23.0 集成应统一 versionCode = 32（v0.20.0 为 27）", gradle.contains("versionCode = 32"))
        assertTrue("v0.23.0 集成应统一 versionName = 0.23.0", gradle.contains("versionName = \"0.23.0\""))
        assertFalse("versionCode 不得仍为 31", gradle.contains("versionCode = 31"))
        assertFalse("versionCode 不得仍为 30", gradle.contains("versionCode = 30"))
        assertFalse("versionCode 不得仍为 29", gradle.contains("versionCode = 29"))
        listOf("0.22.1", "0.22.0", "0.21.1", "0.21.0", "0.20.0", "0.19.0", "0.18.0", "0.17.1").forEach { old ->
            assertFalse("不得残留旧版本号 $old", gradle.contains("versionName = \"$old\""))
        }
        assertTrue("minSdk 保持 26", gradle.contains("minSdk = 26"))
        assertTrue("targetSdk 保持 35", gradle.contains("targetSdk = 35"))

        val database = schema().getJSONObject("database")
        assertEquals("任务卡 09 / 10 未改 Room schema：仍为 19（零迁移）", 19, database.getInt("version"))
        assertEquals("v19 identityHash 不得变化", "7d05d9ba6dfa9885906a14df245fb17c", database.getString("identityHash"))
        val entities = database.getJSONArray("entities")
        val tables = (0 until entities.length()).map { entities.getJSONObject(it).getString("tableName") }.toSet()
        assertEquals(
            "v19 基线 9 张表，不得新增 / 删除（09 草稿写既有 timeline_versions / clips，10 记录写独立本机偏好）",
            setOf(
                "projects", "shot_slots", "clips", "fact_checks", "motion_overlays",
                "sfx_events", "telemetry_records", "subtitle_cues", "timeline_versions"
            ),
            tables
        )
        val dbSource = source("data/CueDatabase.kt")
        assertTrue("CueDatabase 版本声明应保持 19", dbSource.contains("version = 19"))
        assertFalse("不应出现 19→20 迁移（09 / 10 零 schema 变更）", dbSource.contains("MIGRATION_19_20"))
        assertFalse("不应为 19 配置 destructive 回退", dbSource.contains("fallbackToDestructiveMigrationFrom(19"))

        assertEquals("工程包格式版本保持 1", 1, ProjectBundleCodec.FORMAT_VERSION)
        assertEquals("工程包 dbSchemaVersion 保持 19", 19, ProjectBundleCodec.DB_SCHEMA_VERSION)
        val manifest = BundleManifest(
            exportedAtMs = 1L, projectTitle = "t", dataSha256 = "x",
            counts = ProjectBundleCodec.buildCounts(snapshot(emptyList()))
        )
        assertEquals("v0.20.0 工程包 manifest.dbSchemaVersion 仍写 19", 19, manifest.dbSchemaVersion)

        // 不新增联网 / 定位依赖（保持离线主流程）。
        listOf("okhttp", "retrofit", "ktor", "volley", "play-services-location").forEach { dep ->
            assertFalse("不应新增联网 / 定位依赖 $dep", gradle.contains(dep))
        }
        val manifestXml = repoFile("src/main/AndroidManifest.xml").readText(Charsets.UTF_8)
        assertFalse(manifestXml.contains("ACCESS_FINE_LOCATION"))
        assertFalse(manifestXml.contains("ACCESS_COARSE_LOCATION"))
        assertFalse(manifestXml.contains("ACCESS_BACKGROUND_LOCATION"))

        // 07 / 08 新键与 10 独立偏好文件常量。
        assertEquals("picture_replacements_v1", PictureReplacementSemantics.KEY)
        assertEquals("meaning_check_v1", MeaningSemantics.KEY)
        assertEquals("cuelens_trial_benchmark", TrialBenchmarkPreferences.PREF_NAME)
        assertEquals("【临时占位", AnimaticCopy.PLACEHOLDER_PREFIX)
        assertEquals("草稿前旧版", AnimaticCopy.DRAFT_OLD_VERSION_NAME)
        assertEquals("试看草稿", AnimaticCopy.DRAFT_NEW_VERSION_NAME)

        // 09 / 10 模块自身不引入网络 / 定位调用。
        listOf(
            "animatic/AnimaticModels.kt", "animatic/AnimaticPreviewEngine.kt", "data/CueRepositoryAnimatic.kt",
            "ui/MainViewModelAnimatic.kt", "ui/screens/AnimaticPreviewDialog.kt",
            "benchmark/TrialBenchmarkModels.kt", "benchmark/TrialBenchmarkStore.kt", "benchmark/TrialBenchmarkCodec.kt",
            "benchmark/TrialBenchmarkAggregator.kt", "benchmark/TrialBenchmarkExporter.kt", "benchmark/TrialBenchmarkForm.kt",
            "data/TrialBenchmarkPreferences.kt", "data/TrialBenchmarkFileExporter.kt", "ui/screens/TrialBenchmarkTab.kt"
        ).forEach { file ->
            val text = source(file)
            listOf("HttpURLConnection", "java.net.Socket", "OkHttpClient", "Retrofit", "FusedLocationProvider").forEach { token ->
                assertFalse("$file 不应包含联网 / 定位调用 $token", text.contains(token))
            }
        }

        // 共享入口同时保留 09 试看与 10 试用页签接入（合并后不得丢失任一侧）。
        val activity = source("MainActivity.kt")
        assertTrue("MainActivity 应保留 09 试看弹窗渲染", activity.contains("AnimaticPreviewDialog("))
        assertTrue("MainActivity 应保留 09 返回事件收集", activity.contains("consumeAnimaticReturn()"))
        assertTrue("MainActivity 应保留 10 试用记录状态收集", activity.contains("vm.trialBenchmark.collectAsState()"))
        assertTrue("MainActivity 应保留 10 试用导出入口", activity.contains("onExportTrial = { vm.exportTrialBenchmark() }"))
        assertTrue("MainActivity 应保留 10 清除动作分支", activity.contains("LocalDataClearAction.TRIAL_BENCHMARK"))
        val viewModel = source("ui/MainViewModel.kt")
        assertTrue(viewModel.contains("val animaticPreview: StateFlow<AnimaticPreview?>"))
        assertTrue(viewModel.contains("val trialBenchmark: StateFlow<TrialBenchmarkSnapshot>"))
        assertTrue(viewModel.contains("fun addTrialBenchmarkRecord("))
        val feedback = source("ui/screens/FeedbackPanelDialog.kt")
        assertTrue("反馈面板应保留真人试用页签", feedback.contains("HUMAN_TRIAL"))
        assertTrue("反馈面板应保留试用录入回调", feedback.contains("onAddTrialRecord"))
        val inventory = source("data/LocalDataInventory.kt")
        assertTrue("隐私盘点应纳入 10 试用偏好文件", inventory.contains("\"cuelens_trial_benchmark\""))
        assertTrue("隐私盘点应提供 10 单独清除动作", inventory.contains("LocalDataClearAction.TRIAL_BENCHMARK"))
        val privacy = source("ui/MainViewModelPrivacyAndFeedback.kt")
        assertTrue("10 单独清除应撤回同意并清空记录", privacy.contains("store.clearAll()"))
        assertTrue("全部本地数据清除后应重新载入 10 试用状态", privacy.contains("trialBenchmarkPreferences.restore()"))
        val wiper = source("data/LocalDataWiper.kt")
        assertTrue("全部本地数据清除按盘点清单清空全部偏好（含 10 试用文件）", wiper.contains("LocalDataInventory.PREF_FILE_NAMES"))

        // 09 占位文字常量只存在于 animatic 模型；导出 / 发布前检查 / 工程包 / 仓库不引用。
        listOf(
            "cloud/LocalTimelineExporter.kt", "prepublish/PrePublishCheckEngine.kt",
            "bundle/ProjectBundleCodec.kt", "bundle/ProjectBundleEditState.kt",
            "data/CueRepositoryBundleAndConfig.kt", "data/CueRepository.kt"
        ).forEach { file ->
            val text = source(file)
            assertFalse("$file 不应引用试看占位常量", text.contains("PLACEHOLDER_PREFIX"))
            assertFalse("$file 不应引用试看文案对象", text.contains("AnimaticCopy"))
        }
        val repoAnimatic = source("data/CueRepositoryAnimatic.kt")
        assertFalse("生成草稿落盘不得写入占位文字", repoAnimatic.contains("placeholderText") || repoAnimatic.contains("PLACEHOLDER_PREFIX"))
        assertTrue("生成草稿只保存旧版 + 新草稿两个既有版本", repoAnimatic.contains("草稿前旧版") || repoAnimatic.contains("draft.oldVersionName"))
        assertTrue("生成草稿写入前再次用统一引擎核对已确认目标", repoAnimatic.contains("ShotGoalEngine.evaluate"))

        // 10 试用数据不进入工程包 / 工程数据快照 / 导出链路。
        listOf(
            "bundle/ProjectBundleCodec.kt", "bundle/ProjectBundleEditState.kt",
            "data/CueRepositoryBundleAndConfig.kt", "data/CueRepository.kt"
        ).forEach { file ->
            val text = source(file)
            listOf("trial_benchmark", "TrialBenchmark", "cuelens_trial_benchmark").forEach { token ->
                assertFalse("$file 不应携带 10 匿名试用记录（$token）", text.contains(token))
            }
        }
    }

    // ---------- 2. v0.19.0 旧工程 + 07/08/09/10 状态重启后保留 ----------

    @Test
    fun v0190ProjectWithTask07And08StateAndAnimaticDraftSurvivesRestartWithoutMigration() {
        val dbFile = File.createTempFile("cuelens_v19_v0200_upgrade_", ".db").apply { deleteOnExit() }
        val disk = InMemoryKeyValueStore()
        // 第一次「进程」：v0.19.0 设备上的旧库（真实 v19 schema）+ 01/02 + 07/08 本机键 + 09 生成草稿写出的版本行。
        openV19Database(dbFile).use { conn -> seedLegacyProject(conn) }
        seedTask07And08State(disk)
        seedTask01And02State(disk)
        // 10 的匿名试用记录落在独立偏好文件 `cuelens_trial_benchmark`；这里用独立键模拟该文件内容。
        val trialBefore = seedTrialRecords()

        // 第二次「进程」：覆盖安装 v0.20.0 后重开同一数据库与同一份设置。
        openV19Database(dbFile).use { conn ->
            val version = conn.createStatement().use { st -> st.executeQuery("PRAGMA user_version").use { rs -> rs.next(); rs.getInt(1) } }
            assertEquals(19, version)
            val integrity = conn.createStatement().use { st -> st.executeQuery("PRAGMA integrity_check").use { rs -> rs.next(); rs.getString(1) } }
            assertEquals("ok", integrity)
            assertEquals("校园咖啡店（旧工程）", row(conn, "projects", 1L)["title"])
            assertEquals("09 草稿写出旧版 + 新草稿两行，既有版本表共 3 行", 3, countRows(conn, "timeline_versions"))
            val oldVersion = row(conn, "timeline_versions", 502L)
            assertEquals("草稿前旧版", oldVersion["name"])
            val newVersion = row(conn, "timeline_versions", 503L)
            assertEquals("试看草稿", newVersion["name"])
            assertTrue((newVersion["snapshotsJson"] as String).contains("\"clipId\":101"))
            // 草稿只改既有时间线字段：片段仍在、锁定 / 遮罩 / 速度 / 复制引用不变。
            assertEquals(5, countRows(conn, "clips"))
            assertEquals(1, row(conn, "clips", 101L)["userLocked"])
            assertEquals(LEGACY_MASK, row(conn, "clips", 101L)["manualRedactRegionsJson"])
            assertEquals(1.5, (row(conn, "clips", 102L)["speed"] as Number).toDouble(), 0.0001)
            assertEquals(1, row(conn, "clips", 103L)["includeInEdit"])
            assertEquals(0, row(conn, "clips", 104L)["includeInEdit"])
            // 试看占位 / 待选文字不得写入任何表。
            val dbDump = listOf("projects", "shot_slots", "clips", "fact_checks", "subtitle_cues", "timeline_versions")
                .joinToString("\n") { table -> dumpRows(conn, table) }
            assertFalse("占位文字不得进入数据库", dbDump.contains(AnimaticCopy.PLACEHOLDER_PREFIX))
            assertFalse("10 匿名试用记录不得进入数据库", dbDump.contains("S020") || dbDump.contains("P20"))
        }

        val reopened = disk.reopen()
        // 07 / 08 状态保留。
        val pictures = PictureReplacementStore(reopened).list(1L)
        assertEquals("任务卡 07：换画面关联应保留", 1, pictures.size)
        assertEquals(PictureFitMode.CROP, pictures.single().fitMode)
        val meaning = MeaningStore(reopened)
        assertEquals("任务卡 08：原句记录应保留", 3, meaning.sources(1L).size)
        assertEquals(1, meaning.decisions(1L).size)
        assertEquals(MeaningDecisionKind.KEEP_CURRENT, meaning.decisions(1L).single().kind)
        // 01 / 02 既有状态与 07 / 08 新键共存。
        assertEquals(1, ShotGoalStore(reopened).get(1L).targets.size)
        assertEquals("reshoot-task-9", PendingReshootStore(reopened).find(1L)!!.taskId)
        assertNotNull(reopened.getString("edit_protect_fences_v1"))

        // 10：匿名试用记录在独立偏好文件中按原样恢复（同意开关 + 记录 + 编号），且与工程设置互不覆盖。
        val restoredTrial = TrialBenchmarkCodec.decode(trialBefore)
        assertEquals(trialBefore, TrialBenchmarkCodec.encode(restoredTrial))
        assertEquals("真实用户记录 1 条 + 内部样本 1 条", 2, restoredTrial.records.size)
        assertTrue("同意开关随记录保存", restoredTrial.recordingConsent)
        assertFalse("原片分享同意默认关闭", restoredTrial.mediaSharingConsent)
        val store = TrialBenchmarkStore().apply { restore(restoredTrial) }
        val after = store.snapshot()
        assertEquals(2, after.records.size)
        assertEquals("S020", after.records.first { it.sampleSource == TrialSampleSource.REAL }.sessionCode)
        assertFalse("匿名记录不含原话 / 路径 / 设备标识", trialBefore.contains("只试了这杯") || trialBefore.contains("/data/user") || trialBefore.contains("com.cuelens.app"))
        // 撤回 / 清除同时清空记录与两个同意开关，不影响其它本机键。
        store.clearAll()
        assertFalse(store.snapshot().recordingConsent)
        assertFalse(store.snapshot().mediaSharingConsent)
        assertTrue(store.snapshot().records.isEmpty())
        assertEquals(1, ShotGoalStore(reopened).get(1L).targets.size)
    }

    // ---------- 3. 09 草稿时间线随工程包往返；会话 / 占位 / 10 记录不随包 ----------

    @Test
    fun animaticDraftTimelineRoundTripsInBundleWithoutSessionPlaceholderOrTrialData() {
        val draftVersions = listOf(
            TimelineVersionEntity(
                id = 502L, projectId = 1L, name = AnimaticCopy.DRAFT_OLD_VERSION_NAME, totalDurationMs = 20000L,
                snapshotsJson = "[]", basisSummary = "任务卡 09 · 生成草稿前保留的旧时间线（5 段）"
            ),
            TimelineVersionEntity(
                id = 503L, projectId = 1L, name = AnimaticCopy.DRAFT_NEW_VERSION_NAME, totalDurationMs = 16223L,
                snapshotsJson = "[{\"clipId\":101,\"timelineOrder\":0,\"includeInEdit\":true,\"trimStartMs\":0,\"trimEndMs\":6000}]",
                basisSummary = "任务卡 09 · 只用已确认真实素材 3 条（有效合计 11.0 秒）；未确认候选 0 项 / 缺口占位 2 处 / 试看跳过 0 镜未写入"
            )
        )
        val clips = legacyClips().map { clip ->
            when (clip.id) {
                101L -> clip.copy(includeInEdit = true, timelineOrder = 0, trimStartMs = 0L, trimEndMs = 6000L)
                103L -> clip.copy(includeInEdit = true, timelineOrder = 1, trimStartMs = 500L, trimEndMs = 4500L)
                104L -> clip.copy(includeInEdit = false, timelineOrder = 3)
                105L -> clip.copy(includeInEdit = true, timelineOrder = 2)
                else -> clip.copy(includeInEdit = false, timelineOrder = 4)
            }
        }
        val encoded = ProjectBundleCodec.encodeSnapshot(snapshot(clips = clips, editState = fullEditState(), extraVersions = draftVersions))
        val root = JSONObject(encoded)
        // 09 草稿是既有 timeline_versions 行：随包往返，不新增 09 / 10 专用键。
        assertEquals("草稿前旧版 + 试看草稿应随包", 3, root.getJSONArray("timelineVersions").length())
        val versionNames = root.getJSONArray("timelineVersions").let { arr ->
            (0 until arr.length()).map { arr.getJSONObject(it).getString("name") }
        }
        assertTrue(versionNames.contains(AnimaticCopy.DRAFT_OLD_VERSION_NAME))
        assertTrue(versionNames.contains(AnimaticCopy.DRAFT_NEW_VERSION_NAME))
        assertFalse("工程包不得出现试看会话 / 占位 / 试用记录", encoded.contains("animatic") || encoded.contains(AnimaticCopy.PLACEHOLDER_PREFIX) || encoded.contains("trial_benchmark"))
        assertFalse("不得泄漏本机绝对路径", encoded.contains("/data/user/0/"))
        assertFalse("不得泄漏应用私有目录", encoded.contains("com.cuelens.app/files"))
        val editJson = root.getJSONObject(ProjectBundleCodec.EDIT_STATE_ENTRY)
        val keys = editJson.keys().asSequence().toSet()
        assertEquals(
            "v0.20.0 未新增 editStateV1 键（仅 01/02/04/07/08 既有可选段）",
            setOf("shotGoal", "pendingReshoot", "pictureReplacements", "meaningState"),
            keys
        )

        val decoded = ProjectBundleCodec.decodeSnapshot(encoded)
        assertEquals(3, decoded.timelineVersions.size)
        assertEquals("试看草稿", decoded.timelineVersions[2].name)
        assertTrue("草稿快照内容随包", decoded.timelineVersions[2].snapshotsJson.contains("\"clipId\":101"))
        val draftClip = decoded.clips.first { it.id == 103L }
        assertEquals(500L, draftClip.trimStartMs)
        assertEquals(4500L, draftClip.trimEndMs)
        assertFalse("草稿外片段保持移出时间线", decoded.clips.first { it.id == 104L }.includeInEdit)

        // 导入到新工程：版本行与草稿字段按新 ID 重映射，旧工程（项目 1）不受影响。
        val slotMap = mapOf(201L to 901L, 202L to 902L, 203L to 903L, 204L to 904L)
        val clipMap = mapOf(101L to 9001L, 102L to 9002L, 103L to 9003L, 104L to 9004L, 105L to 9005L)
        val remapped = ProjectBundleCodec.remapIdsForImport(decoded, 9L, slotMap, clipMap)
        assertEquals(9L, remapped.project.id)
        assertEquals(3, remapped.timelineVersions.size)
        assertTrue("导入版本行按新工程重建 ID", remapped.timelineVersions.all { it.id == 0L && it.projectId == 9L })
        assertEquals(listOf("主时间线", AnimaticCopy.DRAFT_OLD_VERSION_NAME, AnimaticCopy.DRAFT_NEW_VERSION_NAME), remapped.timelineVersions.map { it.name })
        val importedDraft = remapped.clips.first { it.id == 9003L }
        assertEquals("草稿裁剪随片段迁移", 500L, importedDraft.trimStartMs)
        assertEquals(4500L, importedDraft.trimEndMs)
        assertFalse("草稿外片段导入后仍移出时间线", remapped.clips.first { it.id == 9004L }.includeInEdit)
        assertEquals("包内媒体只写相对文件名，不写本机绝对路径", "cafe_window.mp4", decoded.clips.first { it.id == 101L }.filePath)
        assertEquals("包内媒体只写相对文件名，不写本机绝对路径", "cafe_candidate.mp4", decoded.clips.first { it.id == 104L }.filePath)
        assertEquals(3, ProjectBundleCodec.buildCounts(decoded).timelineVersions)
    }

    // ---------- 4. v0.17.1 / v0.18.0 / v0.19.0 旧包导入 & 旧客户端读取 v0.20.0 包 ----------

    @Test
    fun legacyV0171V0180V0190BundlesImportIntoV0200AndV0200BundleKeepsLegacyShape() {
        val goal = ShotGoalProjectState(
            targets = listOf(
                ConfirmedTarget(
                    id = "t1", projectId = 1L, sourceKey = LEGACY_WINDOW, startMs = 0L, endMs = 6000L,
                    slotId = 201L, confirmedAtMs = 10L
                )
            )
        )
        val pending = BundlePendingReshoot(
            taskId = "reshoot-task-9", slotId = 203L, title = "补拍插座", shotType = ShotType.MEDIUM.name,
            guidance = "拍插座", previousId = 101L, nextId = 103L, replaceId = null,
            insertSlot = ReshootInsertSlot.AfterClip(102L), candidateClipId = 104L,
            candidateFilePathRel = LEGACY_CANDIDATE, createdAtMs = 100L, updatedAtMs = 200L
        )
        val slotMap = mapOf(201L to 901L, 202L to 902L, 203L to 903L, 204L to 904L)
        val clipMap = mapOf(101L to 9001L, 102L to 9002L, 103L to 9003L, 104L to 9004L, 105L to 9005L)
        val resolved = mapOf(
            "cafe_window.mp4" to "/files/imported_bundles/bundle_old/cafe_window.mp4",
            "cafe_candidate.mp4" to "/files/imported_bundles/bundle_old/cafe_candidate.mp4"
        )

        // v0.17.1 形态：editStateV1 只有 shotGoal（无 pendingReshoot / pictureReplacements / meaningState）。
        val v0171 = ProjectBundleCodec.decodeSnapshot(ProjectBundleCodec.encodeSnapshot(snapshot(editState = BundleEditState(shotGoal = goal))))
        assertNull("v0.17.1 旧包无 pendingReshoot", v0171.editState!!.pendingReshoot)
        assertTrue(v0171.editState!!.pictureReplacements.isEmpty())
        assertNull(v0171.editState!!.meaningState)
        val remapped0171 = ProjectBundleCodec.remapEditStateForImport(v0171.editState, 9L, slotMap, clipMap, resolved)!!
        assertEquals(901L, remapped0171.shotGoal!!.targets.single().slotId)
        assertNull(remapped0171.pendingReshoot)

        // v0.18.0 形态：shotGoal + pendingReshoot。
        val v0180 = ProjectBundleCodec.decodeSnapshot(ProjectBundleCodec.encodeSnapshot(snapshot(editState = BundleEditState(shotGoal = goal, pendingReshoot = pending))))
        val remapped0180 = ProjectBundleCodec.remapEditStateForImport(v0180.editState, 9L, slotMap, clipMap, resolved)!!
        assertEquals(9004L, remapped0180.pendingReshoot!!.candidateClipId)
        assertTrue(remapped0180.pictureReplacements.isEmpty())
        assertNull(remapped0180.meaningState)

        // v0.19.0 形态：shotGoal + pendingReshoot + pictureReplacements + meaningState。
        val v0190 = ProjectBundleCodec.decodeSnapshot(ProjectBundleCodec.encodeSnapshot(snapshot(editState = fullEditState())))
        val remapped0190 = ProjectBundleCodec.remapEditStateForImport(v0190.editState, 9L, slotMap, clipMap, resolved)!!
        assertEquals(1, remapped0190.pictureReplacements.size)
        assertEquals("clipMap 含全部片段时三条原句均按新 ID 重映射", 3, remapped0190.meaningState!!.sources.size)
        assertEquals(9001L, remapped0190.meaningState!!.sources.first { it.utteranceKey == "cue:9001:0-2500" }.clipId)
        assertEquals(9005L, remapped0190.meaningState!!.sources.first { it.utteranceKey == "cue:9005:0-1000" }.clipId)

        // v0.20.0 新包：editStateV1 不新增键；旧客户端（v0.19.0）按名读取时只需忽略已知未知键即可还原旧字段。
        val encoded0200 = ProjectBundleCodec.encodeSnapshot(snapshot(editState = fullEditState(), extraVersions = listOf(
            TimelineVersionEntity(id = 502L, projectId = 1L, name = AnimaticCopy.DRAFT_OLD_VERSION_NAME, totalDurationMs = 20000L, snapshotsJson = "[]"),
            TimelineVersionEntity(id = 503L, projectId = 1L, name = AnimaticCopy.DRAFT_NEW_VERSION_NAME, totalDurationMs = 16223L, snapshotsJson = "[]")
        )))
        val editJson0200 = JSONObject(encoded0200).getJSONObject(ProjectBundleCodec.EDIT_STATE_ENTRY)
        assertEquals(setOf("shotGoal", "pendingReshoot", "pictureReplacements", "meaningState"), editJson0200.keys().asSequence().toSet())
        // 模拟旧客户端：只保留 v0.19.0 认识的四个键；旧字段解码结果一致，草稿版本是普通版本行照常可读。
        val legacyView = JSONObject(editJson0200.toString())
        val legacyDecoded = com.cuelens.app.bundle.BundleEditStateCodec.decode(legacyView)!!
        assertEquals(1, legacyDecoded.shotGoal!!.targets.size)
        assertEquals("reshoot-task-9", legacyDecoded.pendingReshoot!!.taskId)
        assertEquals(1, legacyDecoded.pictureReplacements.size)
        assertEquals(3, legacyDecoded.meaningState!!.sources.size)
        val root0200 = JSONObject(encoded0200)
        assertEquals("旧客户端按既有字段读取 3 个时间线版本（含 09 草稿）", 3, root0200.getJSONArray("timelineVersions").length())
        val counts0200 = ProjectBundleCodec.buildCounts(ProjectBundleCodec.decodeSnapshot(encoded0200))
        val counts0190 = ProjectBundleCodec.buildCounts(v0190)
        assertEquals(
            "除 09 草稿写入的 2 行既有版本外，其余表计数与 v0.19.0 包一致（10 不进入工程包）",
            counts0190.copy(timelineVersions = counts0190.timelineVersions + 2),
            counts0200
        )
    }

    // ---------- 5. 10 匿名试用：同意门禁、清除、纯本机 ----------

    @Test
    fun trialBenchmarkRequiresConsentAndStaysLocalOnly() {
        // 默认关闭同意：未同意时拒绝写入且不改存储。
        val store = TrialBenchmarkStore()
        val record = trialRecord(sampleSource = TrialSampleSource.INTERNAL, version = "0.20.0-internal", task = TrialTaskType.CONFIRM_AND_EXPORT)
        assertNull("未同意时不得保存匿名试用记录", store.addRecord(record))
        assertTrue(store.snapshot().records.isEmpty())
        assertFalse(store.snapshot().recordingConsent)
        assertFalse(store.snapshot().mediaSharingConsent)

        // 明确同意后才可写入；原片分享同意保持独立默认关闭。
        store.setRecordingConsent(true)
        val saved = store.addRecord(record)
        assertNotNull(saved)
        assertEquals(1, store.snapshot().records.size)
        assertFalse("原片 / 截图分享需单独同意", store.snapshot().mediaSharingConsent)

        // 撤回记录同意只停新增，已有记录保留可查看 / 删除。
        store.setRecordingConsent(false)
        assertNull("撤回同意后停止新增", store.addRecord(record.copy(sessionCode = "S021")))
        assertEquals(1, store.snapshot().records.size)
        assertTrue(store.deleteRecord(saved!!.id))
        assertTrue(store.snapshot().records.isEmpty())

        // 清除全部同时撤回两个同意开关；快照 JSON 不含原话 / 路径 / 设备标识。
        store.setRecordingConsent(true)
        store.setMediaSharingConsent(true)
        store.addRecord(record)
        val json = TrialBenchmarkCodec.encode(store.snapshot())
        assertFalse(json.contains("只试了这杯") || json.contains("/data/user") || json.contains("com.cuelens.app/files"))
        listOf("quote", "filePath", "location", "deviceId", "email", "phone", "name", "imei", "account").forEach { field ->
            assertFalse("匿名 JSON 不应含可识别字段 $field", json.contains("\"$field\""))
        }
        store.clearAll()
        assertFalse(store.snapshot().recordingConsent)
        assertFalse(store.snapshot().mediaSharingConsent)
        assertTrue(store.snapshot().records.isEmpty())

        // 空数据（无记录）的存储可安全编码 / 恢复；不产生任何虚构记录。
        val empty = TrialBenchmarkStore().snapshot()
        assertEquals(0, TrialBenchmarkCodec.decode(TrialBenchmarkCodec.encode(empty)).records.size)

        // 10 的导出 / 存储只在反馈面板与隐私管理接入；主流程（相机 / 剪辑 / 导出 / 发布前检查）不读取试用记录。
        listOf(
            "ui/screens/CameraCueScreen.kt", "ui/screens/EditStudioScreen.kt", "cloud/LocalTimelineExporter.kt",
            "prepublish/PrePublishCheckEngine.kt", "animatic/AnimaticPreviewEngine.kt"
        ).forEach { file ->
            val text = source(file)
            assertFalse("$file 不应依赖真人试用记录", text.contains("TrialBenchmark"))
        }
        val exporter = source("benchmark/TrialBenchmarkExporter.kt")
        assertTrue("无数据时报告应写「待实测」而不是编造百分比", exporter.contains("待实测"))
        assertTrue("试用导出复用反馈面板导出目录", source("data/TrialBenchmarkFileExporter.kt").contains("feedback"))
    }

    // ---------- 测试夹具 ----------

    private fun trialRecord(
        sampleSource: TrialSampleSource,
        version: String,
        task: TrialTaskType,
        session: String = "S020",
        participant: String = "P20"
    ) = TrialBenchmarkRecord(
        id = 0L, sessionCode = session, participantCode = participant, sampleSource = sampleSource,
        arm = TrialArm.CURRENT, appVersion = version, scenario = TrialScenario.SCENE_A, order = TrialOrder.AB,
        taskType = task, editingExperience = EditingExperience.SOME, attemptOrdinal = 1,
        startedAtMs = 1_800_000_000_000L, durationMs = 42_000L, completed = true, helpCount = 0, undoCount = 1,
        abandonReason = AbandonReason.NONE, primaryError = TrialErrorCategory.NONE,
        finalFileStatus = if (task == TrialTaskType.CONFIRM_AND_EXPORT) FinalFileStatus.CREATED_PLAYABLE else FinalFileStatus.NOT_APPLICABLE
    )

    /** 模拟 `cuelens_trial_benchmark` 偏好文件内容：真实用户 1 条（未分享原片）+ 内部样本 1 条。 */
    private fun seedTrialRecords(): String {
        val store = TrialBenchmarkStore()
        store.setRecordingConsent(true)
        store.setMediaSharingConsent(false)
        store.addRecord(trialRecord(TrialSampleSource.REAL, "0.20.0", TrialTaskType.CONFIRM_AND_EXPORT))
        store.addRecord(trialRecord(TrialSampleSource.INTERNAL, "0.20.0-internal", TrialTaskType.COMPLETE_FIVE_SHOTS, session = "S020", participant = "P21"))
        return TrialBenchmarkCodec.encode(store.snapshot())
    }

    private fun source(
        key: String,
        clipId: Long,
        raw: String,
        confidence: TranscriptionConfidence = TranscriptionConfidence.MEDIUM,
        kind: MeaningSourceKind = MeaningSourceKind.TIMED_CUE,
        start: Long? = 0L,
        end: Long? = 2500L,
        confirmed: String = ""
    ) = MeaningSourceRecord(
        projectId = 1L, utteranceKey = key, clipId = clipId, kind = kind,
        sourceStartMs = start, sourceEndMs = end, rawText = raw,
        confirmedText = confirmed, confirmedAtMs = if (confirmed.isNotBlank()) 30L else 0L,
        origin = MeaningOrigin.AUTO_ASR, confidence = confidence,
        hasWordTimestamps = false, createdAtMs = 10L, updatedAtMs = if (confirmed.isNotBlank()) 30L else 10L
    )

    private fun task07Association() = PictureReplacementAssociation(
        associationId = "replace-1-101-1000", projectId = 1L, mainClipId = 101L,
        targetStartMs = 1000L, targetEndMs = 3000L, supplementClipId = 104L,
        sourceStartMs = 0L, sourceEndMs = 2000L, fitMode = PictureFitMode.CROP,
        version = PictureReplacementSemantics.VERSION, createdAtMs = 1000L, updatedAtMs = 1000L
    )

    private fun meaningSources() = listOf(
        source("cue:101:0-2500", 101L, "只试了这杯，不推荐加糖", confirmed = "只试了这杯，不推荐加糖"),
        source(
            "clip:102", 102L, "拿铁偏甜，回头再细说评价", confidence = TranscriptionConfidence.LOW,
            kind = MeaningSourceKind.CLIP_LEVEL, start = null, end = null
        ),
        source("cue:105:0-1000", 105L, "源片段已不存在的原句")
    )

    private fun task08Decision() = MeaningDecision(
        decisionId = "dec:1:KEEP_CURRENT:cue:101:0-2500", projectId = 1L, utteranceKey = "cue:101:0-2500",
        kind = MeaningDecisionKind.KEEP_CURRENT, boundSourceText = "只试了这杯，不推荐加糖",
        boundEditFingerprint = "fp-v0180", createdAtMs = 40L
    )

    private fun fullEditState(): BundleEditState = BundleEditState(
        shotGoal = ShotGoalProjectState(
            targets = listOf(
                ConfirmedTarget(
                    id = "t1", projectId = 1L, sourceKey = LEGACY_WINDOW, startMs = 0L, endMs = 6000L,
                    slotId = 201L, confirmedAtMs = 10L
                )
            )
        ),
        pendingReshoot = BundlePendingReshoot(
            taskId = "reshoot-task-9", slotId = 203L, title = "补拍插座", shotType = ShotType.MEDIUM.name,
            guidance = "拍插座", previousId = 101L, nextId = 103L, replaceId = null,
            insertSlot = ReshootInsertSlot.AfterClip(102L), candidateClipId = 104L,
            candidateFilePathRel = LEGACY_CANDIDATE, createdAtMs = 100L, updatedAtMs = 200L
        ),
        pictureReplacements = listOf(
            BundlePictureReplacement(
                associationId = "replace-1-101-1000", mainClipId = 101L, mainFilePathRel = LEGACY_WINDOW,
                targetStartMs = 1000L, targetEndMs = 3000L, supplementClipId = 104L,
                supplementFilePathRel = LEGACY_CANDIDATE, sourceStartMs = 0L, sourceEndMs = 2000L,
                fitMode = "CROP", version = PictureReplacementSemantics.VERSION,
                createdAtMs = 1000L, updatedAtMs = 1000L
            )
        ),
        meaningState = MeaningProjectState(projectId = 1L, sources = meaningSources(), decisions = listOf(task08Decision()))
    )

    private fun seedTask07And08State(kv: InMemoryKeyValueStore) {
        PictureReplacementStore(kv).save(task07Association())
        val meaning = MeaningStore(kv)
        assertEquals(3, meaning.saveBaselines(meaningSources()))
        assertNotNull(
            meaning.confirmSource(
                projectId = 1L, utteranceKey = "cue:101:0-2500", confirmedText = "只试了这杯，不推荐加糖",
                clipId = 101L, kind = MeaningSourceKind.TIMED_CUE, sourceStartMs = 0L, sourceEndMs = 2500L, nowMs = 30L
            )
        )
        meaning.saveDecision(task08Decision())
    }

    private fun seedTask01And02State(kv: InMemoryKeyValueStore) {
        kv.putString("edit_protect_fences_v1", "{\"1\":3}")
        ShotGoalStore(kv).save(
            1L,
            ShotGoalProjectState(
                targets = listOf(
                    ConfirmedTarget(
                        id = "t1", projectId = 1L, sourceKey = LEGACY_WINDOW, startMs = 0L, endMs = 6000L,
                        slotId = 201L, confirmedAtMs = 10L
                    )
                )
            )
        )
        PendingReshootStore(kv).save(
            PendingReshootRecord(
                projectId = 1L, taskId = "reshoot-task-9", slotId = 203L, title = "补拍 · 窗边 自习",
                shotType = ShotType.MEDIUM.name, guidance = "拍插座", previousId = 101L, nextId = 103L,
                replaceId = null, insertSlot = ReshootInsertSlot.AfterClip(102L), candidateClipId = 104L,
                candidateFilePath = LEGACY_CANDIDATE, createdAtMs = 100L, updatedAtMs = 200L
            )
        )
    }

    private fun legacyClips(): List<ClipEntity> = listOf(
        ClipEntity(
            id = 101L, projectId = 1L, slotId = 201L, filePath = LEGACY_WINDOW, durationMs = 6000L, shotType = "WIDE",
            sharpnessScore = 82, exposureScore = 78, stabilityScore = 85, engineTag = "CV_V1",
            voiceNote = "只试了这杯，不推荐加糖", subtitleDraft = "只试了这杯，不推荐加糖",
            timelineOrder = 0, includeInEdit = true, selectionReason = "用户手工整理",
            trimStartMs = 0L, trimEndMs = 6000L, userLocked = true, manualRedactRegionsJson = LEGACY_MASK,
            sensitiveScanJson = "{\"hits\":0}", thumbnailPath = "/data/user/0/com.cuelens.app/files/thumbs/t_101.jpg"
        ),
        ClipEntity(
            id = 102L, projectId = 1L, slotId = 201L, filePath = LEGACY_WINDOW, durationMs = 6000L, shotType = "WIDE",
            sharpnessScore = 80, exposureScore = 80, stabilityScore = 80, engineTag = "CV_V1",
            voiceNote = "复制引用：保留原声", subtitleDraft = "复制引用保留原声", timelineOrder = 1,
            includeInEdit = true, selectionReason = "复制片段（重复引用同一源文件）",
            trimStartMs = 1000L, trimEndMs = 4000L, speed = 1.5f
        ),
        ClipEntity(
            id = 103L, projectId = 1L, slotId = 202L, filePath = LEGACY_MENU, durationMs = 5000L, shotType = "CLOSE_UP",
            sharpnessScore = 90, exposureScore = 84, stabilityScore = 88, engineTag = "CV_V1",
            voiceNote = "拿铁18元", subtitleDraft = "拿铁18元", timelineOrder = 2, includeInEdit = true,
            selectionReason = "用户手工整理", trimStartMs = 0L, trimEndMs = 5000L, visualTags = "特写,咖啡"
        ),
        ClipEntity(
            id = 104L, projectId = 1L, slotId = 203L, filePath = LEGACY_CANDIDATE, durationMs = 4000L, shotType = "MEDIUM",
            sharpnessScore = 75, exposureScore = 70, stabilityScore = 72, engineTag = "CV_V1",
            voiceNote = "补充画面（待预览）", timelineOrder = 3, includeInEdit = false,
            selectionReason = "补充画面候选", trimStartMs = 0L, trimEndMs = 4000L
        ),
        ClipEntity(
            id = 105L, projectId = 1L, slotId = 202L, filePath = LEGACY_LEGACY_AUTO, durationMs = 5000L, shotType = "CLOSE_UP",
            sharpnessScore = 70, exposureScore = 70, stabilityScore = 70, engineTag = "CV_V1",
            voiceNote = "", timelineOrder = 4, includeInEdit = true, selectionReason = "旧版自动关联",
            trimStartMs = 0L, trimEndMs = 5000L, userShotType = null
        )
    )

    private fun snapshot(
        clips: List<ClipEntity> = legacyClips(),
        editState: BundleEditState? = null,
        extraVersions: List<TimelineVersionEntity> = emptyList()
    ) = ProjectBundleSnapshot(
        project = ProjectEntity(
            id = 1L, title = "校园咖啡店（旧工程）", templateName = "CUSTOM",
            userIntent = "窗边挺适合自习，但我坐的那排没看到插座", narrativeStyle = "GUIDE", bgmTrack = "CAFE_LOFI",
            colorLut = "ORIGINAL", blurPasserbyFaces = true, aspectRatio = "ORIGINAL",
            chaptersJson = "[{\"title\":\"窗边\"}]", factLedgerJson = "{\"version\":1}",
            activeVersionName = "主时间线", isDemoData = false
        ),
        slots = listOf(
            ShotSlotEntity(id = 201L, projectId = 1L, orderIndex = 0, title = "窗边全景", shotType = "WIDE", guidance = "稳住", isCompleted = true),
            ShotSlotEntity(id = 202L, projectId = 1L, orderIndex = 1, title = "菜单特写", shotType = "CLOSE_UP", guidance = "特写", isCompleted = true),
            ShotSlotEntity(id = 203L, projectId = 1L, orderIndex = 2, title = "插座中景", shotType = "MEDIUM", guidance = "补拍", isCompleted = false),
            ShotSlotEntity(id = 204L, projectId = 1L, orderIndex = 3, title = "现场评价", shotType = "TALKING", guidance = "口述", isCompleted = false)
        ),
        clips = clips,
        factChecks = listOf(
            FactCheckEntity(id = 401L, projectId = 1L, category = "PLACE", label = "地点", valueText = "街角咖啡店", verified = true, sourceClipId = 101L, sourceType = "VOICE")
        ),
        motionOverlays = emptyList(),
        sfxEvents = emptyList(),
        subtitleCues = listOf(
            SubtitleCueEntity(id = 301L, projectId = 1L, clipId = 101L, startMs = 0L, endMs = 2500L, textZh = "只试了这杯，不推荐加糖"),
            SubtitleCueEntity(id = 302L, projectId = 1L, clipId = 102L, startMs = 1000L, endMs = 4000L, textZh = "拿铁偏甜，回头再细说评价")
        ),
        timelineVersions = listOf(
            TimelineVersionEntity(id = 501L, projectId = 1L, name = "主时间线", totalDurationMs = 20000L, snapshotsJson = "[]")
        ) + extraVersions,
        editState = editState
    )

    /** 从导出的真实 v19 schema JSON 建库（含索引与 room_master_table 身份哈希），模拟 v0.19.0 设备上的旧库。 */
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

    private fun seedLegacyProject(conn: Connection) {
        insertRow(
            conn, "projects",
            mapOf(
                "id" to 1L, "title" to "校园咖啡店（旧工程）", "templateName" to "CUSTOM",
                "userIntent" to "窗边挺适合自习，但我坐的那排没看到插座", "narrativeStyle" to "GUIDE",
                "bgmTrack" to "CAFE_LOFI", "colorLut" to "ORIGINAL", "blurPasserbyFaces" to 1,
                "aspectRatio" to "ORIGINAL", "chaptersJson" to "[{\"title\":\"窗边\"}]", "factLedgerJson" to "{\"version\":1}"
            )
        )
        listOf(Triple(201L, "窗边全景", "WIDE"), Triple(202L, "菜单特写", "CLOSE_UP")).forEachIndexed { index, (id, title, type) ->
            insertRow(
                conn, "shot_slots",
                mapOf("id" to id, "projectId" to 1L, "orderIndex" to index, "title" to title, "shotType" to type, "guidance" to "引导", "isCompleted" to 1)
            )
        }
        insertRow(
            conn, "clips",
            mapOf(
                "id" to 101L, "projectId" to 1L, "slotId" to 201L, "filePath" to LEGACY_WINDOW, "durationMs" to 6000L,
                "shotType" to "WIDE", "sharpnessScore" to 82, "exposureScore" to 78, "stabilityScore" to 85,
                "voiceNote" to "只试了这杯，不推荐加糖", "subtitleDraft" to "只试了这杯，不推荐加糖",
                "timelineOrder" to 0, "includeInEdit" to 1, "trimStartMs" to 0L, "trimEndMs" to 6000L,
                "speed" to 1.0, "volumeGain" to 1.0, "userLocked" to 1, "manualRedactRegionsJson" to LEGACY_MASK,
                "sensitiveScanJson" to "{\"hits\":0}", "waveformJson" to "[0.1,0.2]"
            )
        )
        insertRow(
            conn, "clips",
            mapOf(
                "id" to 102L, "projectId" to 1L, "slotId" to 201L, "filePath" to LEGACY_WINDOW, "durationMs" to 6000L,
                "shotType" to "WIDE", "voiceNote" to "复制引用：保留原声", "timelineOrder" to 1, "includeInEdit" to 1,
                "trimStartMs" to 1000L, "trimEndMs" to 4000L, "speed" to 1.5, "volumeGain" to 1.0
            )
        )
        insertRow(
            conn, "clips",
            mapOf(
                "id" to 103L, "projectId" to 1L, "slotId" to 202L, "filePath" to LEGACY_MENU, "durationMs" to 5000L,
                "shotType" to "CLOSE_UP", "voiceNote" to "拿铁18元", "timelineOrder" to 2, "includeInEdit" to 1,
                "trimStartMs" to 0L, "trimEndMs" to 5000L, "speed" to 1.0, "volumeGain" to 1.0
            )
        )
        insertRow(
            conn, "clips",
            mapOf(
                "id" to 104L, "projectId" to 1L, "slotId" to 203L, "filePath" to LEGACY_CANDIDATE, "durationMs" to 4000L,
                "shotType" to "MEDIUM", "voiceNote" to "补充画面（待预览）", "timelineOrder" to 3, "includeInEdit" to 0,
                "trimStartMs" to 0L, "trimEndMs" to 4000L, "speed" to 1.0, "volumeGain" to 1.0
            )
        )
        insertRow(
            conn, "clips",
            mapOf(
                "id" to 105L, "projectId" to 1L, "slotId" to 202L, "filePath" to LEGACY_LEGACY_AUTO, "durationMs" to 5000L,
                "shotType" to "CLOSE_UP", "voiceNote" to "", "timelineOrder" to 4, "includeInEdit" to 1,
                "trimStartMs" to 0L, "trimEndMs" to 5000L, "speed" to 1.0, "volumeGain" to 1.0
            )
        )
        insertRow(conn, "subtitle_cues", mapOf("id" to 301L, "projectId" to 1L, "clipId" to 101L, "startMs" to 0L, "endMs" to 2500L, "textZh" to "只试了这杯，不推荐加糖", "textEn" to ""))
        insertRow(conn, "subtitle_cues", mapOf("id" to 302L, "projectId" to 1L, "clipId" to 102L, "startMs" to 1000L, "endMs" to 4000L, "textZh" to "拿铁偏甜，回头再细说评价", "textEn" to ""))
        insertRow(conn, "fact_checks", mapOf("id" to 401L, "projectId" to 1L, "category" to "PLACE", "label" to "地点", "valueText" to "街角咖啡店", "verified" to 1, "sourceClipId" to 101L, "sourceType" to "VOICE"))
        insertRow(conn, "timeline_versions", mapOf("id" to 501L, "projectId" to 1L, "name" to "主时间线", "totalDurationMs" to 20000L, "snapshotsJson" to "[]"))
        // 09「生成草稿」写出的两行既有版本（草稿前旧版 / 试看草稿），不含占位文字。
        insertRow(
            conn, "timeline_versions",
            mapOf(
                "id" to 502L, "projectId" to 1L, "name" to AnimaticCopy.DRAFT_OLD_VERSION_NAME, "totalDurationMs" to 20000L,
                "snapshotsJson" to "[]", "basisSummary" to "任务卡 09 · 生成草稿前保留的旧时间线（5 段）", "basisSource" to "LOCAL"
            )
        )
        insertRow(
            conn, "timeline_versions",
            mapOf(
                "id" to 503L, "projectId" to 1L, "name" to AnimaticCopy.DRAFT_NEW_VERSION_NAME, "totalDurationMs" to 16223L,
                "snapshotsJson" to "[{\"clipId\":101,\"timelineOrder\":0,\"includeInEdit\":true,\"trimStartMs\":0,\"trimEndMs\":6000}]",
                "basisSummary" to "任务卡 09 · 只用已确认真实素材 3 条；未确认候选 0 项 / 缺口占位 2 处 / 试看跳过 0 镜未写入", "basisSource" to "LOCAL"
            )
        )
    }

    /** 按 schema JSON 的列定义生成 INSERT：未指定的 NOT NULL 列按亲和性填零值，未指定的可空列填 NULL。 */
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

    private fun row(conn: Connection, table: String, id: Long): Map<String, Any?> =
        conn.prepareStatement("SELECT * FROM `$table` WHERE id = ?").use { ps ->
            ps.setLong(1, id)
            ps.executeQuery().use { rs ->
                val meta = rs.metaData
                val out = LinkedHashMap<String, Any?>()
                if (rs.next()) {
                    for (i in 1..meta.columnCount) out[meta.getColumnName(i)] = rs.getObject(i)
                }
                out
            }
        }

    private fun dumpRows(conn: Connection, table: String): String =
        conn.createStatement().use { st ->
            st.executeQuery("SELECT * FROM `$table`").use { rs ->
                val meta = rs.metaData
                val sb = StringBuilder()
                while (rs.next()) {
                    for (i in 1..meta.columnCount) sb.append(meta.getColumnName(i)).append('=').append(rs.getObject(i)).append(';')
                    sb.append('\n')
                }
                sb.toString()
            }
        }

    private fun countRows(conn: Connection, table: String): Int =
        conn.createStatement().use { st -> st.executeQuery("SELECT COUNT(*) FROM `$table`").use { rs -> rs.next(); rs.getInt(1) } }

    companion object {
        private const val LEGACY_DIR = "/data/user/0/com.cuelens.app/files/clips"
        private const val LEGACY_WINDOW = "$LEGACY_DIR/cafe_window.mp4"
        private const val LEGACY_MENU = "$LEGACY_DIR/cafe_menu.mp4"
        private const val LEGACY_CANDIDATE = "$LEGACY_DIR/cafe_candidate.mp4"
        private const val LEGACY_LEGACY_AUTO = "$LEGACY_DIR/cafe_auto.mp4"
        private const val LEGACY_MASK = "[{\"kind\":\"RECT\",\"left\":0.1,\"top\":0.2,\"right\":0.3,\"bottom\":0.4,\"startMs\":0,\"endMs\":3000}]"
    }
}
