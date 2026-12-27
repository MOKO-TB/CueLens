package com.cuelens.app

import com.cuelens.app.benchmark.TrialBenchmarkDefaults
import com.cuelens.app.bundle.BundleEditState
import com.cuelens.app.bundle.BundleManifest
import com.cuelens.app.bundle.ProjectBundleCodec
import com.cuelens.app.bundle.ProjectBundleSnapshot
import com.cuelens.app.cloud.DemoProjectFactory
import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.ProjectEntity
import com.cuelens.app.data.ShotSlotEntity
import com.cuelens.app.data.SubtitleCueEntity
import com.cuelens.app.data.TimelineVersionEntity
import com.cuelens.app.replace.ClipSensitiveScanRequester
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * R 系列集成候选与回归 · v0.23.0（versionCode 32）：
 *
 * 1. 从 9b71b657（P08-r2 候选 v0.22.1 / 31）另开 `work/cuelens-r-int`，按
 *    R11（补充素材一键隐私扫描）→ R12（定向补拍只换画面）→ R13（成片诊断）→ R14（现场拍摄质量助手）→
 *    R15（全局界面与无障碍）→ R17（创作过程与成果展示）→ R18（初次使用与可恢复体验）→ R19（小组件快照优化）
 *    顺序合并；统一升版为 32 / 0.23.0，与 P08-r2（0.22.1 / 31）及比赛冻结版 S06 r2（0.21.1 / 29）分离；
 * 2. Room 仍为 v19（零迁移）、`.cuelens.zip` 仍 `FORMAT_VERSION = 1` / `dbSchemaVersion = 19`、无新增依赖 / 权限；
 * 3. R11 提供的 `ClipSensitiveScanRequester.requestClipSensitiveScan(projectId, clipId)` 与 R12 原句补拍扫描写入
 *    使用同一端侧引擎与同一 `sensitiveScanJson` 口径，R12 未重复声明同名接口；
 * 4. R11 × R13 冲突已手工整合：发布前诊断「去脱敏补充素材」仍走 R11 补充素材脱敏核对弹窗，而不是时间线脱敏编辑；
 * 5. R11 / R12 / R13 / R14 / R15 / R17 / R18 / R19 入口与测试全部保留；R16 实验（未验证视觉后端 / 未合入产品代码）不在此候选。
 */
class V0230IntegrationUpgradeTest {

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

    private fun testSourcesDir(): File =
        listOf(
            File("src/test/java/com/cuelens/app"),
            File("app/src/test/java/com/cuelens/app"),
            File(System.getProperty("user.dir") ?: ".", "src/test/java/com/cuelens/app"),
            File(System.getProperty("user.dir") ?: ".", "app/src/test/java/com/cuelens/app")
        ).firstOrNull { it.isDirectory } ?: error("找不到测试源码目录")

    private fun schema(): JSONObject =
        JSONObject(repoFile("schemas/com.cuelens.app.data.CueDatabase/19.json").readText(Charsets.UTF_8))

    // ---------- 1. 版本、Room、工程包格式与依赖基线 ----------

    @Test
    fun versionMetadataIsV0230AndRoomStaysAtV19() {
        val gradle = repoFile("build.gradle.kts").readText(Charsets.UTF_8)
        // 起点 9b71b657 为 P08-r2 候选 31 / 0.22.1；R 系列集成统一递增为 32 / 0.23.0。
        assertTrue("R 系列集成候选应统一 versionCode = 32", gradle.contains("versionCode = 32"))
        assertTrue("R 系列集成候选应统一 versionName = 0.23.0", gradle.contains("versionName = \"0.23.0\""))
        assertEquals("只应有一处 versionCode 声明", 1, Regex("""\bversionCode\s*=\s*\d+""").findAll(gradle).count())
        assertEquals("只应有一处 versionName 声明", 1, Regex("""\bversionName\s*=\s*"[^"]+"""").findAll(gradle).count())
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
        assertFalse("Release 不得擅自启用 R8 / 压缩", gradle.contains("isMinifyEnabled = true"))

        val database = schema().getJSONObject("database")
        assertEquals("R11–R19 均未改 Room schema：仍为 19（零迁移）", 19, database.getInt("version"))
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

    // ---------- 2. 候选标识与演示标签随 v0.23.0 / 32 ----------

    @Test
    fun candidateIdentifiersAndDemoLabelsFollowV0230() {
        assertTrue(
            "演示版本标注应同步为 v0.23.0 / 32 并保留非比赛冻结版说明",
            DemoProjectFactory.DEMO_VERSION_LABEL.contains("v0.23.0 / 32") &&
                DemoProjectFactory.DEMO_VERSION_LABEL.contains("非比赛冻结版 v0.21.1")
        )
        assertFalse("演示版本标注不得残留 0.22.1 / 31", DemoProjectFactory.DEMO_VERSION_LABEL.contains("v0.22.1 / 31"))
        assertTrue(
            "R18 主线原句仍为「窗边很适合自习，但我坐的这桌没看到插座」",
            DemoProjectFactory.MAIN_QUOTE.contains("窗边很适合自习") && DemoProjectFactory.MAIN_QUOTE.contains("没看到插座")
        )
        val host = source("ui/screens/DemoQuickStartHost.kt")
        assertTrue("首次使用引导文案应同步为 v0.23.0 / 32", host.contains("当前演示版本 v0.23.0 / 32"))
        assertFalse("首次使用引导文案不得残留旧版本", host.contains("当前演示版本 v0.22.1 / 31"))
        assertTrue("首次使用引导仍为 4 步且标注演示数据", host.contains("4 步提示") && host.contains("演示数据"))

        assertEquals("真人试用回退版本标签应为 0.23.0", "0.23.0", TrialBenchmarkDefaults.FALLBACK_VERSION_TAG)
        assertEquals("0.23.0", TrialBenchmarkDefaults.defaultVersionTag("0.23.0"))
        assertEquals("0.23.0-internal", TrialBenchmarkDefaults.defaultVersionTag("0.23.0-internal"))
        assertEquals("0.23.0", TrialBenchmarkDefaults.defaultVersionTag("bad version!"))
        val form = source("benchmark/TrialBenchmarkForm.kt")
        assertTrue("表单错误示例应使用当前版本", form.contains("例如 0.23.0"))
        assertFalse("表单错误示例不得残留旧版本", form.contains("例如 0.22.1") || form.contains("例如 0.22.0") || form.contains("例如 0.17.1"))
    }

    // ---------- 3. R11 × R12 扫描接口与写入口径一致性 ----------

    @Test
    fun r11AndR12ScanContractStaysConsistent() {
        val models = source("replace/SupplementScanModels.kt")
        assertTrue("R11 应提供 fun interface ClipSensitiveScanRequester", models.contains("fun interface ClipSensitiveScanRequester"))
        assertTrue(
            "R11 接口签名应为 requestClipSensitiveScan(projectId, clipId): Boolean",
            models.contains("fun requestClipSensitiveScan(projectId: Long, clipId: Long): Boolean")
        )
        // 编译期契约：R12 可按同一接口调用（只向 R11 要按素材 ID 扫描）。
        val requester = ClipSensitiveScanRequester { projectId, clipId -> projectId == 1L && clipId == 6L }
        assertTrue(requester.requestClipSensitiveScan(1L, 6L))
        assertFalse(requester.requestClipSensitiveScan(2L, 6L))
        assertFalse(requester.requestClipSensitiveScan(1L, 7L))

        val vm = source("ui/MainViewModel.kt")
        assertTrue("MainViewModel 应实现 ClipSensitiveScanRequester", vm.contains("ClipSensitiveScanRequester"))
        assertTrue(
            "MainViewModel 应公开 override fun requestClipSensitiveScan(projectId, clipId)",
            vm.contains("override fun requestClipSensitiveScan(projectId: Long, clipId: Long): Boolean")
        )
        val supplementVm = source("ui/MainViewModelSupplementScan.kt")
        assertTrue(
            "R11 协调器写入应走受保护 SQL updateClipSensitiveScanIfUnchanged",
            supplementVm.contains("repository.updateClipSensitiveScanIfUnchanged(")
        )
        assertTrue(
            "R11 协调器应在后台执行并支持取消",
            source("replace/SupplementScanCoordinator.kt").contains("writeIfUnchanged(") &&
                source("replace/SupplementScanCoordinator.kt").contains("SensitiveRedactionRules.encodeScanInfo(info)")
        )
        val protection = source("ui/MainViewModelEditProtection.kt")
        assertTrue(
            "R12 原句补拍自动扫描应继续复用同一端侧引擎与扫描编码",
            protection.contains("EdgeSensitiveRegionEngine.scanClip(") &&
                protection.contains("SensitiveRedactionRules.encodeScanInfo(info)")
        )
        assertTrue(
            "R12 只换画面确认入口应独立保留且不复制 R11 接口声明",
            protection.contains("fun MainViewModel.applyQuoteReshootPictureReplacement(") &&
                !source("quote/QuoteReshootPictureEngine.kt").contains("interface ClipSensitiveScanRequester")
        )
        assertTrue(
            "R12 只换画面确认应继续走 PictureReplacementEngine.redactionVerified 门禁",
            source("quote/QuoteReshootPictureEngine.kt").contains("redactionVerified") &&
                source("replace/PictureReplacementEngine.kt").contains("fun redactionVerified(")
        )
    }

    // ---------- 4. R11–R19 功能入口全部保留 ----------

    @Test
    fun r11ThroughR19FeatureEntryPointsSurviveIntegration() {
        // R11
        val panel = source("ui/components/PictureReplacementPanel.kt")
        assertTrue("R11 换画面状态卡应保留「扫描该素材」入口", panel.contains("扫描该素材"))
        assertTrue("R11 人工核对弹窗应保留", source("ui/components/SupplementScanReviewDialog.kt").contains("fun SupplementScanReviewDialog"))
        assertTrue("R11 ViewModel 接线应保留", source("ui/MainViewModelSupplementScan.kt").contains("requestClipSensitiveScanImpl"))
        // R12
        val guided = source("ui/screens/GuidedReshootDialog.kt")
        assertTrue("R12 应保留「只换画面 · 保留原声」独立选项", guided.contains("只换画面 · 保留原声"))
        assertTrue("R12 应保留独立回调 onApplyPictureReplacement", guided.contains("onApplyPictureReplacement"))
        assertTrue("R12 P03 插入路径回调应保留", guided.contains("onApply: (replace: Boolean, rangeStartMs: Long?, rangeEndMs: Long?) -> Unit"))
        assertTrue("R12 仅存素材退路应保留", guided.contains("仅存素材"))
        // R13
        assertTrue("R13 成片诊断汇总引擎应保留", source("diagnosis/FilmDiagnosisEngine.kt").contains("object FilmDiagnosisEngine"))
        assertTrue("R13 成片诊断入口卡应保留", source("ui/components/FilmDiagnosisCard.kt").contains("fun FilmDiagnosisCard"))
        assertTrue("R13 统一诊断弹窗接线应保留", source("ui/screens/EditStudioDialogs.kt").contains("PrePublishCheckDialog("))
        // R14
        assertTrue("R14 现场质量助手应保留", source("camera/CaptureQualityAssistant.kt").contains("class CaptureQualityAssistant"))
        assertTrue("R14 停录回顾决策应保留", source("camera/TakeReviewAdvisor.kt").contains("object TakeReviewAdvisor"))
        val camera = source("ui/screens/CameraCueScreen.kt")
        assertTrue(
            "R14 随拍页提示胶囊与停录回顾卡应保留",
            camera.contains("CaptureQualityTipPill") && camera.contains("CaptureTakeReviewOverlay") && camera.contains("TakeReviewAdvisor.build")
        )
        assertTrue(
            "R14 停录回顾卡组件应保留",
            source("ui/components/CaptureAudioQualityCard.kt").contains("fun CaptureTakeReviewCard(") &&
                source("ui/components/CaptureAudioQualityCard.kt").contains("fun CaptureTakeReviewOverlay(")
        )
        // R15
        assertTrue("R15 相册作用域筛选应保留", source("ui/screens/AlbumFilters.kt").contains("fun AlbumScopeBar"))
        assertTrue("R15 导出阶段区分应保留", source("ui/screens/ExportPhase.kt").contains("resultPhase"))
        assertTrue("R15 导出结果卡应保留", source("ui/screens/EditStudioExportAndStyle.kt").contains("fun ExportResultCard"))
        // R17
        assertTrue("R17 创作旅程引擎应保留", source("journey/CreatorJourneyEngine.kt").contains("object CreatorJourneyEngine"))
        assertTrue("R17 匿名摘要应保留", source("journey/CreatorJourneySummary.kt").contains("CreatorJourneySummary"))
        assertTrue("R17 回执弹窗入口应保留", source("ui/screens/CreationReceiptDialog.kt").contains("journeyInput"))
        // R18
        assertTrue("R18 首次使用宿主应保留", source("ui/screens/DemoQuickStartHost.kt").contains("fun DemoQuickStartHost"))
        assertTrue("R18 独立首页入口组件应保留", source("ui/screens/DemoQuickStartHost.kt").contains("DemoQuickStartEntryCard"))
        assertTrue("R18 引导状态持久化键应保留", source("cloud/DemoQuickStartModels.kt").contains("demo_quick_start_v1"))
        // R19
        val vm = source("ui/MainViewModel.kt")
        assertTrue("R19 小组件快照合并窗口应保留", vm.contains("WIDGET_SNAPSHOT_COALESCE_MS = 120L"))
        assertTrue("R19 快照收集应移出主线程", vm.contains("viewModelScope.launch(Dispatchers.Default)"))
        assertTrue("R19 应使用 collectLatest 合并突发", vm.contains(".collectLatest { snapshot ->"))
        assertTrue("R19 应共享工程列表观察者", vm.contains("shareIn(viewModelScope, SharingStarted.Eagerly, replay = 1)"))
        assertEquals("R19 共享后 MainViewModel 只应有 1 个 repository.observeProjects() 观察者", 1, Regex("""repository\.observeProjects\(\)""").findAll(vm).count())

        // 合并后的 MainActivity 接线：R11 扫描、R12 只换画面、R17 旅程、R18 首次使用、R15 相册作用域。
        val activity = source("MainActivity.kt")
        listOf(
            "supplementScanStates" to "R11 补充素材扫描状态",
            "onApplyPictureReplacement" to "R12 只换画面回调",
            "journeyInput" to "R17 创作旅程输入",
            "DemoQuickStartHost" to "R18 首次使用宿主",
            "activeProjectId" to "R15 相册当前项目作用域"
        ).forEach { (token, label) ->
            assertTrue("MainActivity 应保留 $label 接线（$token）", activity.contains(token))
        }
    }

    // ---------- 5. R11 × R13 冲突整合：补充素材脱敏走 R11 核对弹窗 ----------

    @Test
    fun mergedDiagnosisRoutesSupplementRedactionToR11ReviewDialog() {
        val diagnosis = source("ui/screens/EditStudioDiagnosis.kt")
        assertTrue(
            "R13 诊断动作分发应识别换画面补充素材",
            diagnosis.contains("state.pictureReplacements.any { it.supplementClipId == c.id }")
        )
        assertTrue(
            "补充素材脱敏动作应打开 R11 核对弹窗（session.supplementReviewClipId）",
            diagnosis.contains("session.supplementReviewClipId = clip.id")
        )
        assertTrue(
            "非补充素材仍走既有时间线脱敏编辑",
            diagnosis.contains("session.redactionEditMode = true") && diagnosis.contains("session.templateCategory = null")
        )
        val engine = source("diagnosis/FilmDiagnosisEngine.kt")
        assertTrue("补充素材诊断文案应指向补充素材脱敏核对", engine.contains("已定位到补充画面片段并打开补充素材脱敏核对"))
        assertTrue("R13 应保留「去脱敏补充素材」动作", engine.contains("去脱敏补充素材"))
        val dialogs = source("ui/screens/EditStudioDialogs.kt")
        assertFalse("旧 navigateFromPrePublishCheck 应已由 R13 统一诊断动作取代", dialogs.contains("fun navigateFromPrePublishCheck("))
        assertTrue("诊断弹窗动作应调用统一 performDiagnosisAction", dialogs.contains("performDiagnosisAction(item, state, actions, session, closeDialog = true)"))
        assertTrue("R11 补充素材核对弹窗宿主应保留", dialogs.contains("SupplementScanReviewDialog("))
        assertTrue("R13 成片诊断输入构造应保留", dialogs.contains("rememberFilmDiagnosisInput("))
        assertTrue("R17 创作过程入口接线应保留", dialogs.contains("journeyInput = journeyInput"))
    }

    // ---------- 6. R16 实验未合入产品候选 ----------

    @Test
    fun r16ExperimentIsNotMergedIntoProductCandidate() {
        val cache = source("edge/semantic/SemanticEmbeddingCache.kt")
        assertFalse("R16 的语义缓存生命周期加固不应出现在产品候选", cache.contains("fun purgeIds("))
        val cacheFiles = testSourcesDir().listFiles().orEmpty().map { it.name }
        assertFalse("R16 实验测试 R16SemanticLifecycleTest 不应合入", cacheFiles.contains("R16SemanticLifecycleTest.kt"))
        assertFalse("R16 实验测试 R16VisualRetrievalExperimentTest 不应合入", cacheFiles.contains("R16VisualRetrievalExperimentTest.kt"))
        val root = repoFile("src/main/AndroidManifest.xml").readText(Charsets.UTF_8)
        assertFalse("不应合入未经许可的视觉模型 / 新原生库资产声明", root.contains("mobileclip") || root.contains("MobileCLIP"))
    }

    private fun snapshot(editState: BundleEditState? = null) = ProjectBundleSnapshot(
        project = ProjectEntity(
            id = 1L, title = "R 系列集成回归工程", templateName = "CUSTOM",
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
}
