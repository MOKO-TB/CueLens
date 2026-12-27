package com.cuelens.app

import com.cuelens.app.animatic.AnimaticCountdownController
import com.cuelens.app.animatic.AnimaticCountdownPhase
import com.cuelens.app.animatic.AnimaticCountdownSettleReason
import com.cuelens.app.animatic.AnimaticCountdownStopReason
import com.cuelens.app.benchmark.TrialArm
import com.cuelens.app.benchmark.TrialBenchmarkCodec
import com.cuelens.app.benchmark.TrialBenchmarkRecord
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
import com.cuelens.app.data.ProjectEntity
import com.cuelens.app.data.ShotSlotEntity
import com.cuelens.app.data.SubtitleCueEntity
import com.cuelens.app.data.TimelineVersionEntity
import com.cuelens.app.export.ExportRecoveryLogic
import com.cuelens.app.meaning.MeaningDecision
import com.cuelens.app.meaning.MeaningDecisionKind
import com.cuelens.app.meaning.MeaningOrigin
import com.cuelens.app.meaning.MeaningProjectState
import com.cuelens.app.meaning.MeaningSemantics
import com.cuelens.app.meaning.MeaningSourceKind
import com.cuelens.app.meaning.MeaningSourceRecord
import com.cuelens.app.meaning.TranscriptionConfidence
import com.cuelens.app.model.ConfirmedTarget
import com.cuelens.app.model.ShotGoalProjectState
import com.cuelens.app.model.ShotType
import com.cuelens.app.quote.KeepShortPlannerInput
import com.cuelens.app.quote.KeepShortTarget
import com.cuelens.app.quote.QuoteKeepShortPlanner
import com.cuelens.app.quote.QuotePictureEngine
import com.cuelens.app.quote.QuoteReshootContext
import com.cuelens.app.replace.PictureReplacementSemantics
import com.cuelens.app.reshoot.ReshootInsertSlot
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * S06 · v0.21.0 候选冻结集成回归（在 S01 + S02 + S03 + S04 合入之后）：
 *
 * 1. 版本统一为 28 / 0.21.0（v0.20.0 为 27；D-01/D-02/D-03 修复后重新冻结统一递增为 29 / 0.21.1；
 *    P08 候选集成统一递增为 30 / 0.22.0；P08-r2 集成统一递增为 31 / 0.22.1，本测试版本断言随集成同步），
 *    compileSdk / targetSdk 35、minSdk 26、Room v19（零迁移）、
 *    `.cuelens.zip` `FORMAT_VERSION = 1` / `dbSchemaVersion = 19`、`editStateV1` 键集合不变；
 * 2. 共享入口合并后同时保留 S01 导出恢复 / 相册失败重试、S03 保留原话做短版、S04 收工倒计时、
 *    09 试看、10 试用记录（静态守卫，任一侧丢失即失败）；
 * 3. `editStateV1` 的 shotGoal / pendingReshoot（含 04 quote）/ pictureReplacements / meaningState 随包往返；
 *    08 旧人工确认（decisions）不随包往返，导入重映射后仍为空（旧确认不得自动变成新确认）；
 * 4. S03 会话态（选句 / 手动范围 / 听原声确认 / 草稿）只存内存、不写库 / 偏好 / 工程包；旧原意确认不迁移到草稿；
 * 5. S04 倒计时只在进程内内存控制器，不持久化、不进入工程包；重算只按结算事件更新；
 * 6. S01 导出恢复逻辑：唯一临时输出、可读校验后提交、兼容重试最多一次、相册失败原因回传；
 * 7. 10 匿名试用记录只落独立本机偏好、可逐条删除 / 一键清除并撤回同意，不进入工程包。
 */
class V0210IntegrationUpgradeTest {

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

    // ---------- 1. 版本、Room、工程包格式与依赖基线 ----------

    @Test
    fun versionMetadataIsV0210AndRoomStaysAtV19() {
        val gradle = repoFile("build.gradle.kts").readText(Charsets.UTF_8)
        // v0.21.0 候选冻结为 28 / 0.21.0；D-01/D-02/D-03 修复后重新冻结（v0.21.1）统一递增为 29 / 0.21.1；
        // P08 候选集成（v0.22.0）统一递增为 30 / 0.22.0；P08-r2 集成（FIX1 + FIX2）统一递增为 31 / 0.22.1；
        // R 系列集成（R11–R15 + R17 + R18 + R19）统一递增为 32 / 0.23.0，本断言随集成版本同步。
        assertTrue("v0.23.0 候选集成应统一 versionCode = 32（v0.20.0 为 27 / v0.21.0 为 28 / v0.21.1 为 29 / v0.22.0 为 30 / v0.22.1 为 31）", gradle.contains("versionCode = 32"))
        assertTrue("v0.23.0 候选集成应统一 versionName = 0.23.0", gradle.contains("versionName = \"0.23.0\""))
        listOf("0.22.1", "0.22.0", "0.21.1", "0.21.0", "0.20.0", "0.19.0", "0.18.0", "0.17.1").forEach { old ->
            assertFalse("不得残留旧版本号 $old", gradle.contains("versionName = \"$old\""))
        }
        assertTrue("compileSdk 保持 35", gradle.contains("compileSdk = 35"))
        assertTrue("minSdk 保持 26", gradle.contains("minSdk = 26"))
        assertTrue("targetSdk 保持 35", gradle.contains("targetSdk = 35"))
        assertTrue("applicationId 保持 com.cuelens.app", gradle.contains("applicationId = \"com.cuelens.app\""))
        assertFalse("versionCode 不得仍为 27", gradle.contains("versionCode = 27"))
        assertFalse("versionCode 不得仍为 28", gradle.contains("versionCode = 28"))
        assertFalse("versionCode 不得仍为 30", gradle.contains("versionCode = 30"))
        assertFalse("versionCode 不得仍为 29", gradle.contains("versionCode = 29"))
        assertFalse("versionCode 不得仍为 31", gradle.contains("versionCode = 31"))

        val database = schema().getJSONObject("database")
        assertEquals("S01 / S03 / S04 均未改 Room schema：仍为 19（零迁移）", 19, database.getInt("version"))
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
            counts = ProjectBundleCodec.buildCounts(snapshot(emptyList()))
        )
        val manifestJson = ProjectBundleCodec.encodeManifest(manifest)
        val decodedManifest = ProjectBundleCodec.decodeManifest(manifestJson)
        assertEquals("manifest.formatVersion 仍写 1", 1, decodedManifest.formatVersion)
        assertEquals("manifest.dbSchemaVersion 仍写 19", 19, decodedManifest.dbSchemaVersion)

        // 不新增联网 / 定位依赖（保持离线主流程）。
        listOf("okhttp", "retrofit", "ktor", "volley", "play-services-location").forEach { dep ->
            assertFalse("不应新增联网 / 定位依赖 $dep", gradle.contains(dep))
        }
        val manifestXml = repoFile("src/main/AndroidManifest.xml").readText(Charsets.UTF_8)
        assertFalse(manifestXml.contains("ACCESS_FINE_LOCATION"))
        assertFalse(manifestXml.contains("ACCESS_COARSE_LOCATION"))
        assertFalse(manifestXml.contains("ACCESS_BACKGROUND_LOCATION"))
        assertEquals("picture_replacements_v1", PictureReplacementSemantics.KEY)
        assertEquals("meaning_check_v1", MeaningSemantics.KEY)
    }

    // ---------- 2. 合并后的共享入口：S01 / S03 / S04 / 09 / 10 全部保留 ----------

    @Test
    fun sharedEntriesKeepS01S03S04AndLegacyWiringAfterMerge() {
        val activity = source("MainActivity.kt")
        // S01：导出状态 / 相册失败重试 / 返回编辑。
        assertTrue("MainActivity 应保留导出状态收集", activity.contains("val exportStatus by vm.exportStatus.collectAsState()"))
        assertTrue("MainActivity 应把导出状态传入剪辑台", activity.contains("exportStatus = exportStatus"))
        assertTrue("MainActivity 应保留相册失败重试入口", activity.contains("onRetryGallerySave = { vm.retryGallerySave() }"))
        // S03：保留原话做短版弹窗与入口。
        assertTrue("MainActivity 应保留 S03 弹窗渲染", activity.contains("QuoteKeepShortDialog("))
        assertTrue("MainActivity 应保留 S03 入口回调", activity.contains("onOpenQuoteKeepShort = { vm.openQuoteKeepShort() }"))
        assertTrue("MainActivity 应收集 S03 会话态", activity.contains("val quoteKeepShortState by vm.quoteKeepShortState.collectAsState()"))
        // S04：倒计时复用 09 试看弹窗，不丢 09 渲染 / 返回事件。
        assertTrue("MainActivity 应保留 09 试看弹窗渲染", activity.contains("AnimaticPreviewDialog("))
        assertTrue("MainActivity 应保留 09 返回事件收集", activity.contains("consumeAnimaticReturn()"))
        // 10：试用记录状态 / 导出 / 清除分支。
        assertTrue("MainActivity 应保留 10 试用记录状态收集", activity.contains("vm.trialBenchmark.collectAsState()"))
        assertTrue("MainActivity 应保留 10 试用导出入口", activity.contains("onExportTrial = { vm.exportTrialBenchmark() }"))
        assertTrue("MainActivity 应保留 10 清除动作分支", activity.contains("LocalDataClearAction.TRIAL_BENCHMARK"))

        val viewModel = source("ui/MainViewModel.kt")
        assertTrue(viewModel.contains("val animaticPreview: StateFlow<AnimaticPreview?>"))
        assertTrue(viewModel.contains("val trialBenchmark: StateFlow<TrialBenchmarkSnapshot>"))
        assertTrue(viewModel.contains("fun addTrialBenchmarkRecord("))
        assertTrue("S01 单次导出守卫应保留", viewModel.contains("singleExportRunToken"))
        assertTrue("S01 相册重试入口应保留", viewModel.contains("fun retryGallerySave()"))
        val viewModelExport = source("ui/MainViewModelExportAndShare.kt")
        assertTrue("S01 相册重试实现应保留", viewModelExport.contains("internal fun MainViewModel.retryGallerySaveImpl()"))
        val viewModelCreative = source("ui/MainViewModelVersionsAndCreative.kt")
        assertTrue("S03 会话态应保留", viewModelCreative.contains("val MainViewModel.quoteKeepShortState: StateFlow<QuoteKeepShortUiState>"))
        assertTrue("S03 打开入口应保留", viewModelCreative.contains("fun MainViewModel.openQuoteKeepShort()"))
        assertTrue("S03 采用保存应保留", viewModelCreative.contains("fun MainViewModel.saveKeepShortDraft("))
        assertTrue("S03 还原到采用前应保留", viewModelCreative.contains("fun MainViewModel.restoreKeepShortBeforeSave()"))

        // 手机 / 平板工作区都传入 S01 导出状态与 S03 会话态。
        listOf("ui/screens/EditStudioPhoneWorkspace.kt", "ui/screens/EditStudioTabletWorkspace.kt").forEach { file ->
            val text = source(file)
            assertTrue("$file 应保留 S01 导出状态", text.contains("exportStatus = state.exportStatus"))
            assertTrue("$file 应保留 S01 相册重试回调", text.contains("onRetryGallerySave = actions.onRetryGallerySave"))
            assertTrue("$file 应保留 S03 会话态", text.contains("quoteKeepShortState = state.quoteKeepShortState"))
            assertTrue("$file 应保留 S03 入口回调", text.contains("onOpenQuoteKeepShort = actions.onOpenQuoteKeepShort"))
        }
        val studioState = source("ui/screens/EditStudioState.kt")
        assertTrue(studioState.contains("val quoteKeepShortState: com.cuelens.app.quote.QuoteKeepShortUiState"))
        assertTrue(studioState.contains("val exportStatus: ExportStatus"))
        assertTrue(studioState.contains("val onOpenQuoteKeepShort: () -> Unit"))
        assertTrue(studioState.contains("val onRetryGallerySave: () -> Unit"))

        // 各卡唯一入口仍在：S03 版本面板、S04 倒计时、S01 失败横幅。
        val versionPanel = source("ui/screens/EditStudioVersionPanel.kt")
        assertTrue("版本面板应保留 S03 独立入口", versionPanel.contains("QuoteKeepShortSection("))
        assertTrue("版本面板不得把 S03 入口接到立场 / 受众派生", !versionPanel.contains("deriveStanceVersionsImpl"))
        val animaticDialog = source("ui/screens/AnimaticPreviewDialog.kt")
        assertTrue("试看弹窗应保留 S04 倒计时入口", animaticDialog.contains("收工倒计时"))
        val exportUi = source("ui/screens/EditStudioExportAndStyle.kt")
        assertTrue("导出页应保留 S01 合成失败横幅", exportUi.contains("合成未完成"))
        assertTrue("导出页应保留 S01 相册失败横幅", exportUi.contains("本地成片已导出，但写入系统相册失败"))
        assertTrue("导出页应保留重试导出按钮", exportUi.contains("重试导出"))
        assertTrue("导出页应保留重试保存到相册按钮", exportUi.contains("重试保存到相册"))
        assertTrue("导出页应保留返回编辑按钮", exportUi.contains("返回编辑"))
    }

    // ---------- 3. editStateV1 往返：shotGoal / pendingReshoot(quote) / pictureReplacements / meaningState ----------

    @Test
    fun editStateRoundTripsAllFivePartsAndOldMeaningConfirmationsNeverBecomeNew() {
        val encoded = ProjectBundleCodec.encodeSnapshot(snapshot(editState = fullEditState()))
        val root = JSONObject(encoded)
        val editJson = root.getJSONObject(ProjectBundleCodec.EDIT_STATE_ENTRY)
        assertEquals(
            "v0.21.0 未新增 editStateV1 键（仍为 shotGoal / pendingReshoot / pictureReplacements / meaningState）",
            setOf("shotGoal", "pendingReshoot", "pictureReplacements", "meaningState"),
            editJson.keys().asSequence().toSet()
        )
        // pendingReshoot 携带 04 quote（原话定位）；shotGoal 的 sourceKey 归一化为相对媒体名。
        val quoteJson = editJson.getJSONObject("pendingReshoot").getJSONObject("quote")
        assertEquals("cue:301", quoteJson.getString("quoteKey"))
        assertEquals("窗边挺适合自习", quoteJson.getString("quoteText"))
        assertEquals("cafe_window.mp4", editJson.getJSONObject("shotGoal").getJSONArray("targets").getJSONObject(0).getString("sourceKey"))
        // 08 旧人工确认（绑定旧剪辑指纹）不随包：JSON 中不得出现 decisionId / decisions。
        val meaningJson = editJson.getJSONObject("meaningState")
        assertEquals("meaningState 包内 decisions 必须为空（旧人工确认不随包）", 0, meaningJson.getJSONArray("decisions").length())
        assertFalse("包内不得出现旧确认 ID", encoded.contains("dec:1:KEEP_CURRENT"))
        assertFalse("包内不得出现旧确认指纹", encoded.contains("fp-v0200-old"))
        assertFalse("不得泄漏本机绝对路径", encoded.contains("/data/user/0/"))
        assertFalse("不得泄漏应用私有目录", encoded.contains("com.cuelens.app/files"))

        val decoded = ProjectBundleCodec.decodeSnapshot(encoded)
        val edit = decoded.editState!!
        // shotGoal
        assertEquals("t1", edit.shotGoal!!.targets.single().id)
        assertEquals("cafe_window.mp4", edit.shotGoal!!.targets.single().sourceKey)
        assertEquals(0L, edit.shotGoal!!.targets.single().startMs)
        assertEquals(6000L, edit.shotGoal!!.targets.single().endMs)
        // pendingReshoot + quote
        val pending = edit.pendingReshoot!!
        assertEquals("reshoot-task-9", pending.taskId)
        assertEquals("cafe_candidate.mp4", pending.candidateFilePathRel)
        assertEquals(ReshootInsertSlot.AfterClip(102L), pending.insertSlot)
        val quote = pending.quote!!
        assertEquals("cue:301", quote.quoteKey)
        assertEquals(101L, quote.quoteClipId)
        assertEquals(301L, quote.quoteCueId)
        assertEquals("窗边挺适合自习", quote.quoteText)
        assertEquals("SENTENCE_END", quote.anchorKind)
        // pictureReplacements
        val picture = edit.pictureReplacements.single()
        assertEquals("replace-1-101-1000", picture.associationId)
        assertEquals(101L, picture.mainClipId)
        assertEquals("cafe_window.mp4", picture.mainFilePathRel)
        assertEquals("cafe_candidate.mp4", picture.supplementFilePathRel)
        assertEquals(1000L, picture.targetStartMs)
        assertEquals(3000L, picture.targetEndMs)
        assertEquals(1, picture.version)
        // meaningState：只带可追溯原句；旧确认不随包往返。
        assertEquals(3, edit.meaningState!!.sources.size)
        assertTrue("08 旧人工确认不得随包往返", edit.meaningState!!.decisions.isEmpty())
        assertEquals("只试了这杯，不推荐加糖", edit.meaningState!!.sources.first { it.utteranceKey == "cue:101:0-2500" }.confirmedText)

        // 导入重映射：五部分全部按新 ID 迁移；旧确认仍为空（不会自动变成新确认）。
        val slotMap = mapOf(201L to 901L, 202L to 902L, 203L to 903L, 204L to 904L)
        val clipMap = mapOf(101L to 9001L, 102L to 9002L, 103L to 9003L, 104L to 9004L, 105L to 9005L)
        val resolved = mapOf(
            "cafe_window.mp4" to "/files/imported_bundles/bundle_s06/cafe_window.mp4",
            "cafe_candidate.mp4" to "/files/imported_bundles/bundle_s06/cafe_candidate.mp4"
        )
        val remapped = ProjectBundleCodec.remapEditStateForImport(edit, 9L, slotMap, clipMap, resolved)!!
        assertEquals(901L, remapped.shotGoal!!.targets.single().slotId)
        assertEquals("/files/imported_bundles/bundle_s06/cafe_window.mp4", remapped.shotGoal!!.targets.single().sourceKey)
        assertEquals(9004L, remapped.pendingReshoot!!.candidateClipId)
        assertEquals(9001L, remapped.pendingReshoot!!.quote!!.quoteClipId)
        assertEquals("窗边挺适合自习", remapped.pendingReshoot!!.quote!!.quoteText)
        assertEquals("cue:301", remapped.pendingReshoot!!.quote!!.quoteKey)
        assertEquals(9L, remapped.pictureReplacements.single().projectId)
        assertEquals(9001L, remapped.pictureReplacements.single().mainClipId)
        assertEquals(9004L, remapped.pictureReplacements.single().supplementClipId)
        assertEquals(3, remapped.meaningState!!.sources.size)
        assertTrue("导入后旧确认不得变成新确认", remapped.meaningState!!.decisions.isEmpty())
        assertEquals(9L, remapped.meaningState!!.projectId)
        assertEquals(9001L, remapped.meaningState!!.sources.first { it.utteranceKey == "cue:9001:0-2500" }.clipId)
        assertEquals(9005L, remapped.meaningState!!.sources.first { it.utteranceKey == "cue:9005:0-1000" }.clipId)

        // 09 / 10 不进入工程包（S06 不改变该边界）。
        assertFalse(encoded.contains("trial_benchmark") || encoded.contains("TrialBenchmark"))
        assertFalse(encoded.contains("AnimaticCopy") || encoded.contains("【临时占位"))
    }

    // ---------- 4. S03 会话态只存内存；旧原意确认不迁移到草稿 ----------

    @Test
    fun keepShortSessionIsNotPersistedAndOldMeaningDecisionDoesNotMigrate() {
        // 会话态字段（选句 / 手动范围 / 听原声确认 / 草稿）不得进入工程包 / 数据库 / 偏好。
        listOf(
            "bundle/ProjectBundleCodec.kt", "bundle/ProjectBundleEditState.kt", "bundle/ProjectBundleModels.kt",
            "data/CueRepositoryBundleAndConfig.kt", "data/CueRepository.kt"
        ).forEach { file ->
            val text = source(file)
            listOf("QuoteKeepShort", "quoteKeepShort", "KeepShortUiState", "manualRangeConfirmed", "listenConfirmed", "selectedKey").forEach { token ->
                assertFalse("$file 不应携带 S03 会话态（$token）", text.contains(token))
            }
        }
        val repoVersions = source("data/CueRepositoryVersions.kt")
        assertTrue("S03 采用保存应走既有版本事务", repoVersions.contains("applyKeepShortVersionImpl"))
        assertTrue("S03 保存应写既有版本表", repoVersions.contains("saveTimelineVersionImpl"))
        listOf("getSharedPreferences", "putString", "manualRangeConfirmed", "listenConfirmed", "selectedKey").forEach { token ->
            assertFalse("CueRepositoryVersions 不应持久化 S03 临时保护选择（$token）", repoVersions.contains(token))
        }
        val viewModelCreative = source("ui/MainViewModelVersionsAndCreative.kt")
        listOf("getSharedPreferences", "putString", "SharedPreferences", "RoomDatabase").forEach { token ->
            assertFalse("S03 ViewModel 不应持久化会话态（$token）", viewModelCreative.contains(token))
        }
        val models = source("quote/QuoteKeepShortModels.kt")
        assertTrue("会话态应是内存数据类", models.contains("data class QuoteKeepShortUiState("))

        // 旧原意确认绑定旧剪辑指纹：普通版剪掉原句后仍给出提示，不被旧确认跳过；保护版保留原句。
        val c1 = clip(1, 15_000, order = 0)
        val c2 = clip(2, 20_000, order = 1)
        val cues = listOf(
            cue(1, 1, 1_000, 4_000, "开场白"),
            cue(2, 2, 8_000, 14_000, MAIN_QUOTE)
        )
        val oldDecision = MeaningDecision(
            decisionId = "dec:old-s06",
            projectId = PLANNER_PROJECT,
            utteranceKey = "cue:2:8000-14000",
            kind = MeaningDecisionKind.KEEP_CURRENT,
            boundSourceText = "窗边很适合自习，但我坐的这桌没看到插座",
            boundEditFingerprint = "old-edit-fingerprint-v0200",
            createdAtMs = 1L
        )
        val set = QuoteKeepShortPlanner.plan(plannerInput(listOf(c1, c2), cues, "cue:2", decisions = listOf(oldDecision)))
        val ordinary = requireNotNull(set.ordinary)
        assertTrue("旧确认不得迁移到普通短版草稿", ordinary.meaningItems.isNotEmpty())
        assertTrue(ordinary.meaningItems.any { it.kinds.any { k -> k.contains("转折后的内容被剪掉") } })
        assertFalse(ordinary.quotePreserved)
        assertTrue(requireNotNull(set.protected).quotePreserved)
    }

    // ---------- 5. S04 倒计时只在内存；不落盘、不进入工程包 ----------

    @Test
    fun countdownIsMemoryOnlyAndNeverEntersBundle() {
        listOf(
            "bundle/ProjectBundleCodec.kt", "bundle/ProjectBundleEditState.kt", "bundle/ProjectBundleModels.kt",
            "data/CueRepositoryBundleAndConfig.kt", "data/CueRepository.kt"
        ).forEach { file ->
            val text = source(file)
            listOf("AnimaticCountdown", "countdown", "Countdown").forEach { token ->
                assertFalse("$file 不应携带 S04 倒计时（$token）", text.contains(token))
            }
        }
        listOf(
            "animatic/AnimaticCountdownEngine.kt", "animatic/AnimaticCountdownController.kt",
            "ui/MainViewModelAnimatic.kt"
        ).forEach { file ->
            val text = source(file)
            listOf("SharedPreferences", "getSharedPreferences", "RoomDatabase", "@Dao", "@Insert", "@Update", "putString").forEach { token ->
                assertFalse("$file 不应持久化倒计时（$token）", text.contains(token))
            }
        }
        assertTrue("默认时钟应为单调毫秒", source("animatic/AnimaticCountdownController.kt").contains("System.nanoTime() / 1_000_000L"))
        val controllerSource = source("animatic/AnimaticCountdownController.kt")
        assertTrue("控制器只应持有内存 StateFlow", controllerSource.contains("MutableStateFlow(AnimaticCountdownEngine.idle(0L))"))

        // 行为：假时钟 30 秒预算，经过 19 秒点击重算 → 已用 19.0 秒 / 剩余 11 秒；切工程 → 已停止。
        var now = 1_000L
        val controller = AnimaticCountdownController { now }
        assertEquals(AnimaticCountdownPhase.IDLE, controller.state.value.phase)
        val started = controller.start(1L, 30)
        assertEquals(AnimaticCountdownPhase.RUNNING, started.phase)
        assertEquals(30_000L, started.budgetMs)
        assertEquals(AnimaticCountdownSettleReason.START, started.lastSettleReason)
        now += 19_000L
        val settled = controller.recalc(1L)
        assertEquals(19_000L, settled.settledElapsedMs)
        assertEquals(11_000L, settled.settledRemainingMs)
        assertEquals(11, settled.settledRemainingSeconds)
        assertEquals(AnimaticCountdownSettleReason.RECALC, settled.lastSettleReason)
        assertEquals(AnimaticCountdownPhase.RUNNING, settled.phase)
        // 再次经过时间但未结算：settled 值不变（只在事件结算时更新）。
        now += 5_000L
        assertEquals(11_000L, controller.state.value.settledRemainingMs)
        // 切工程：活动计时被归一为已停止（不可恢复）。
        val stopped = controller.syncProject(2L)
        assertEquals(AnimaticCountdownPhase.STOPPED, stopped.phase)
        assertEquals(AnimaticCountdownStopReason.PROJECT_SWITCHED, stopped.stopReason)
        // 重置 / 关闭后回到未开始静态状态。
        val restarted = controller.start(2L, 30)
        assertEquals(AnimaticCountdownPhase.RUNNING, restarted.phase)
        val cleared = controller.clear(2L)
        assertEquals(AnimaticCountdownPhase.IDLE, cleared.phase)
    }

    // ---------- 6. S01 导出恢复逻辑接入合并后的导出器 ----------

    @Test
    fun exportRecoveryIntegrationStaysWiredInMergedExporters() {
        val codecMessage = "Export error after export ended: MediaCodec Codec reported err 0xe/14 (Unknown error -14) " +
            "c2.goldfish.h264.decoder obsolete surface"
        assertTrue(ExportRecoveryLogic.isCodecSurfaceFailure(codecMessage))
        assertFalse(ExportRecoveryLogic.isCodecSurfaceFailure("源素材文件缺失或为空（片段 #39）"))
        assertTrue("首次失败允许一次兼容重试", ExportRecoveryLogic.shouldRetryWithCompatibility(codecMessage, 0))
        assertFalse("已用掉一次兼容重试后不得再重试", ExportRecoveryLogic.shouldRetryWithCompatibility(codecMessage, 1))
        assertFalse("非编解码器错误不重试", ExportRecoveryLogic.shouldRetryWithCompatibility("源素材文件缺失", 0))

        val tempA = ExportRecoveryLogic.tempFileName(1_700_000_000_000L, "a1", "16x9")
        val tempB = ExportRecoveryLogic.tempFileName(1_700_000_000_000L, "b2", "16x9")
        assertTrue(tempA.startsWith(ExportRecoveryLogic.TEMP_FILE_PREFIX))
        assertTrue(tempA.contains("16x9"))
        assertFalse("唯一临时输出名不得重复", tempA == tempB)
        val finalName = ExportRecoveryLogic.finalFileName(1_700_000_000_000L, "16x9") { it == "cuelens_1700000000000_16x9.mp4" }
        assertEquals("已存在同名成片时不得覆盖旧文件", "cuelens_1700000000000_16x9_2.mp4", finalName)

        listOf("cloud/PictureReplacementExporter.kt", "cloud/LocalTimelineExporter.kt").forEach { file ->
            val text = source(file)
            listOf(
                "ExportOutputFiles.createUniqueTempFile", "ExportOutputFiles.verifyReadableMp4",
                "ExportOutputFiles.commitVerifiedTemp", "ExportOutputFiles.deleteOwnedTemp"
            ).forEach { token ->
                assertTrue("$file 必须保留 S01 唯一临时输出 / 校验 / 提交 / 清理（$token）", text.contains(token))
            }
        }
        val replacement = source("cloud/PictureReplacementExporter.kt")
        assertTrue("无音轨片段应以等长静音 WAV 补齐", replacement.contains("ExportOutputFiles.createSilentWavFile"))
        assertTrue("被替换画面用的补充片应兼容重编码为 Baseline（无 B 帧）", replacement.contains("AVCProfileBaseline"))
        assertTrue("补充片自身脱敏框应在 Presentation 之前绘制", replacement.contains("supplementRedactionLayer") || replacement.contains("补充片"))
        val gallery = source("cloud/GalleryMediaPublisher.kt")
        assertTrue("相册发布应返回带原因的 GalleryPublishResult", gallery.contains("GalleryPublishResult"))
        assertTrue("相册发布应抽出可单测的 sink", gallery.contains("publishVideoWithSink"))
        assertTrue("相册失败只清理本次创建的条目", gallery.contains("consumeDebugForcedGalleryFailure"))
    }

    // ---------- 7. 10 匿名试用记录：独立本机、可删除 / 清除 ----------

    @Test
    fun trialRecordsStayLocalAndCanBeDeletedWithoutTouchingProjectState() {
        val store = TrialBenchmarkStore()
        val record = trialRecord("S060", "P60", "0.22.1")
        assertNull("未同意时不得保存匿名试用记录", store.addRecord(record))
        store.setRecordingConsent(true)
        val first = store.addRecord(record)
        val second = store.addRecord(trialRecord("S061", "P61", "0.22.1-internal").copy(sampleSource = TrialSampleSource.INTERNAL))
        assertNotNull(first)
        assertNotNull(second)
        assertEquals(2, store.snapshot().records.size)

        // 逐条删除只删指定测试记录，其余保留；撤回同意只停新增。
        assertTrue(store.deleteRecord(first!!.id))
        assertEquals(listOf("S061"), store.snapshot().records.map { it.sessionCode })
        assertTrue(store.snapshot().recordingConsent)
        store.setRecordingConsent(false)
        assertNull("撤回同意后停止新增", store.addRecord(trialRecord("S062", "P62", "0.22.1")))
        assertEquals(1, store.snapshot().records.size)

        // 一键清除：清空记录并撤回两个同意开关；快照 JSON 不含原话 / 路径 / 设备标识。
        store.setRecordingConsent(true)
        store.setMediaSharingConsent(true)
        store.addRecord(trialRecord("S063", "P63", "0.22.1"))
        val json = TrialBenchmarkCodec.encode(store.snapshot())
        assertFalse(json.contains("只试了这杯") || json.contains("/data/user") || json.contains("com.cuelens.app/files"))
        store.clearAll()
        assertTrue(store.snapshot().records.isEmpty())
        assertFalse(store.snapshot().recordingConsent)
        assertFalse(store.snapshot().mediaSharingConsent)

        val inventory = source("data/LocalDataInventory.kt")
        assertTrue("隐私盘点应纳入试用偏好文件", inventory.contains("\"cuelens_trial_benchmark\""))
        assertTrue("隐私盘点应提供试用记录单独清除动作", inventory.contains("LocalDataClearAction.TRIAL_BENCHMARK"))
    }

    // ---------- 测试夹具 ----------

    private fun trialRecord(session: String, participant: String, version: String) = TrialBenchmarkRecord(
        id = 0L, sessionCode = session, participantCode = participant, sampleSource = TrialSampleSource.REAL,
        arm = TrialArm.CURRENT, appVersion = version, scenario = TrialScenario.SCENE_A, order = TrialOrder.AB,
        taskType = TrialTaskType.CONFIRM_AND_EXPORT, editingExperience = com.cuelens.app.benchmark.EditingExperience.SOME,
        attemptOrdinal = 1, startedAtMs = 1_800_000_000_000L, durationMs = 42_000L, completed = true,
        helpCount = 0, undoCount = 1, abandonReason = com.cuelens.app.benchmark.AbandonReason.NONE,
        primaryError = TrialErrorCategory.NONE,
        finalFileStatus = com.cuelens.app.benchmark.FinalFileStatus.CREATED_PLAYABLE
    )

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
        boundEditFingerprint = "fp-v0200-old", createdAtMs = 40L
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
            candidateFilePathRel = LEGACY_CANDIDATE, createdAtMs = 100L, updatedAtMs = 200L,
            quote = QuoteReshootContext(
                quoteKey = "cue:301", quoteClipId = 101L, quoteCueId = 301L, quoteKind = "TIMED_CUE",
                quoteSourceStartMs = 0L, quoteSourceEndMs = 2500L, quoteText = "窗边挺适合自习",
                quoteTimelineStartMs = 0L, quoteTimelineEndMs = 2500L, anchorKind = "SENTENCE_END",
                anchorClipId = 101L, splitSourceMs = 2500L, keywords = "窗边 自习", subject = "窗边 自习"
            )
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

    // ---- S03 规划器最小夹具（与 QuoteKeepShortPlannerTest 同源，独立于其私有 helper） ----

    private fun clip(id: Long, durationMs: Long, order: Int) = ClipEntity(
        id = id, projectId = PLANNER_PROJECT, filePath = "clip$id.mp4", durationMs = durationMs, shotType = "MEDIUM",
        sharpnessScore = 80, exposureScore = 80, stabilityScore = 80, engineTag = "test",
        timelineOrder = order, includeInEdit = true, trimStartMs = 0L, trimEndMs = 0L, speed = 1f
    )

    private fun cue(id: Long, clipId: Long, start: Long, end: Long, text: String) =
        SubtitleCueEntity(id = id, projectId = PLANNER_PROJECT, clipId = clipId, startMs = start, endMs = end, textZh = text)

    private fun plannerInput(
        clips: List<ClipEntity>,
        cues: List<SubtitleCueEntity>,
        lineKey: String,
        target: KeepShortTarget = KeepShortTarget.S15,
        decisions: List<MeaningDecision> = emptyList()
    ): KeepShortPlannerInput {
        val lines = QuotePictureEngine.buildLines(clips, cues)
        val line = requireNotNull(lines.firstOrNull { it.key == lineKey }) { "missing line $lineKey" }
        val clip = clips.first { it.id == line.clipId }
        val binding = QuoteKeepShortPlanner.bindLine(
            projectId = PLANNER_PROJECT,
            line = line,
            sourceKey = clip.filePath,
            lowConfidence = QuoteKeepShortPlanner.isLowConfidence(PLANNER_PROJECT, line, emptyList()),
            occurrenceLabel = QuoteKeepShortPlanner.occurrenceLabels(lines)[line.key].orEmpty()
        )
        return KeepShortPlannerInput(
            projectId = PLANNER_PROJECT,
            projectTitle = "S06 集成测试工程",
            clips = clips,
            cues = cues,
            quote = binding,
            target = target,
            decisions = decisions,
            sensitiveRedactionEnabled = false,
            nowMs = 1_700_000_000_000L
        )
    }

    companion object {
        private const val PLANNER_PROJECT = 7L
        private const val MAIN_QUOTE = "窗边很适合自习，但我坐的这桌没看到插座"
        private const val LEGACY_DIR = "/data/user/0/com.cuelens.app/files/clips"
        private const val LEGACY_WINDOW = "$LEGACY_DIR/cafe_window.mp4"
        private const val LEGACY_MENU = "$LEGACY_DIR/cafe_menu.mp4"
        private const val LEGACY_CANDIDATE = "$LEGACY_DIR/cafe_candidate.mp4"
        private const val LEGACY_LEGACY_AUTO = "$LEGACY_DIR/cafe_auto.mp4"
        private const val LEGACY_MASK = "[{\"kind\":\"RECT\",\"left\":0.1,\"top\":0.2,\"right\":0.3,\"bottom\":0.4,\"startMs\":0,\"endMs\":3000}]"
    }
}
