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
import com.cuelens.app.bundle.BundleEditState
import com.cuelens.app.bundle.BundleManifest
import com.cuelens.app.bundle.ProjectBundleCodec
import com.cuelens.app.bundle.ProjectBundleSnapshot
import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.LocalDataClearAction
import com.cuelens.app.data.ProjectEntity
import com.cuelens.app.data.ShotSlotEntity
import com.cuelens.app.data.SubtitleCueEntity
import com.cuelens.app.data.TimelineVersionEntity
import com.cuelens.app.meaning.MeaningCheckEngine
import com.cuelens.app.meaning.MeaningClipInput
import com.cuelens.app.meaning.MeaningCueInput
import com.cuelens.app.meaning.MeaningDecision
import com.cuelens.app.meaning.MeaningDecisionKind
import com.cuelens.app.meaning.MeaningInput
import com.cuelens.app.meaning.MeaningOrigin
import com.cuelens.app.meaning.MeaningProjectState
import com.cuelens.app.meaning.MeaningSourceKind
import com.cuelens.app.meaning.MeaningSourceRecord
import com.cuelens.app.meaning.TranscriptionConfidence
import com.cuelens.app.model.ConfirmedTarget
import com.cuelens.app.model.ShotGoalProjectState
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
 * P08 候选版集成与回归 · v0.22.0（versionCode 30；P08-r2 集成候选升为 v0.22.1 / versionCode 31，本测试版本断言随集成同步）：
 *
 * 1. 版本统一为 31 / 0.22.1（P08 v0.22.0/30 集成 P01 导出修复 + P03 定向补拍 + P04 手机剪辑台 + P05 收音提示 +
 *    P06 版本差异），与比赛冻结版 S06 r2（0.21.1 / 29）及 S08 材料分离；compileSdk / targetSdk 35、minSdk 26、
 *    Room v19（零迁移）、工程包 `FORMAT_VERSION = 1` / `dbSchemaVersion = 19`、`editStateV1` 四键不变；
 * 2. 五张卡的共享入口在合并后同时保留（任一侧丢失即失败）：P01 导出时间线 / 封装器工厂 / 末帧读取、P03 定向补拍返回与
 *    静音读字幕入口、P04 手机剪辑台布局与滚动记忆、P05 收音提示浮层与钩子、P06 创作者决定面板与脱敏摘要；
 * 3. 五张卡均未新增持久化字段 / 表 / 偏好键 / 迁移：新功能源码不含 SharedPreferences / Room 写入令牌，
 *    工程包 editStateV1 仍只有 shotGoal / pendingReshoot / pictureReplacements / meaningState 四键；
 * 4. 旧原意确认绑定旧剪辑指纹：改剪后失效并重新提示；旧确认不随工程包往返、导入后不会变成新确认；
 * 5. 真人试用默认版本标签随当前候选为 `0.22.1`，记录仍只落本机、可删除 / 撤回 / 清除；
 * 6. 隐私盘点与清除动作覆盖全部本机数据类别（含 10 试用记录 / 风格 DNA / 反馈 / 遥测 / 审计 / 校准 / Key / 导出回执）；
 * 7. v0.21.1 / v0.22.0 设备上的真实 v19 旧库（工程 / 片段 / 字幕 / 版本）在 v0.22.1 下不触发迁移即可打开，数据完整保留。
 */
class V0220IntegrationUpgradeTest {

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
    fun versionMetadataIsV0220AndRoomStaysAtV19() {
        val gradle = repoFile("build.gradle.kts").readText(Charsets.UTF_8)
        // P08-r2 集成候选为 31 / 0.22.1；R 系列集成（R11–R15 + R17 + R18 + R19）统一递增为 32 / 0.23.0。
        assertTrue("R 系列集成候选应统一 versionCode = 32", gradle.contains("versionCode = 32"))
        assertTrue("R 系列集成候选应统一 versionName = 0.23.0", gradle.contains("versionName = \"0.23.0\""))
        listOf("0.22.1", "0.22.0", "0.21.1", "0.21.0", "0.20.0", "0.19.0", "0.18.0", "0.17.1").forEach { old ->
            assertFalse("不得残留旧版本号 $old", gradle.contains("versionName = \"$old\""))
        }
        assertFalse("versionCode 不得仍为 31", gradle.contains("versionCode = 31"))
        assertFalse("versionCode 不得仍为 30", gradle.contains("versionCode = 30"))
        assertFalse("versionCode 不得仍为 29", gradle.contains("versionCode = 29"))
        assertTrue("compileSdk 保持 35", gradle.contains("compileSdk = 35"))
        assertTrue("minSdk 保持 26", gradle.contains("minSdk = 26"))
        assertTrue("targetSdk 保持 35", gradle.contains("targetSdk = 35"))
        assertTrue("applicationId 保持 com.cuelens.app", gradle.contains("applicationId = \"com.cuelens.app\""))
        assertTrue("双 ABI Release 仍支持 arm64-v8a + x86_64", gradle.contains("listOf(\"arm64-v8a\", \"x86_64\")"))
        assertTrue("单 arm64 Release 开关仍为 -PsingleArm64=true", gradle.contains("findProperty(\"singleArm64\")"))

        val database = schema().getJSONObject("database")
        assertEquals("P01 / P03 / P04 / P05 / P06 均未改 Room schema：仍为 19（零迁移）", 19, database.getInt("version"))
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

    // ---------- 2. 合并后的共享入口：五张卡全部保留 ----------

    @Test
    fun sharedEntriesKeepAllFiveCardsAfterMerge() {
        val activity = source("MainActivity.kt")
        // 既有 S01 / S03 / S04 / 10 入口不丢。
        assertTrue(activity.contains("val exportStatus by vm.exportStatus.collectAsState()"))
        assertTrue(activity.contains("QuoteKeepShortDialog("))
        assertTrue(activity.contains("AnimaticPreviewDialog("))
        assertTrue(activity.contains("LocalDataClearAction.TRIAL_BENCHMARK"))
        // P03：原句补拍返回提示与静音读字幕接线。
        assertTrue("P03 应保留补拍返回失败提示弹窗", activity.contains("QuoteReshootReturnDialog("))
        assertTrue("P03 应收集补拍返回决策", activity.contains("val quoteReturnDecision by vm.quoteReturnDecision.collectAsState()"))
        assertTrue("P03 应传递待补拍冲突标题", activity.contains("pendingReshootTitle ="))
        assertTrue("P03 应接线静音读字幕补拍入口", activity.contains("onStartQuoteReshootFromReading = { line, goal -> vm.startQuoteReshootFromReading(line, goal) }"))
        // P05：非随拍页收音提示浮层。
        assertTrue("P05 应收集收音提示卡片状态", activity.contains("val captureAudioQualityCard by vm.captureAudioQualityCard.collectAsState()"))
        assertTrue("P05 应挂载收音提示浮层", activity.contains("CaptureAudioQualityOverlay("))
        assertTrue("P05 浮层只在非随拍页显示", activity.contains("if (currentTab != CueTab.CAMERA) {"))

        val viewModel = source("ui/MainViewModel.kt")
        assertTrue("P03 应保留原句补拍入口实现", viewModel.contains("fun startQuoteReshootFromReading("))
        assertTrue("P03 应保留待补拍冲突检查", viewModel.contains("fun pendingReshootConflict("))
        assertTrue("P03 应保留补拍返回核对", viewModel.contains("evaluateQuoteReturnTask("))
        assertTrue("P05 应在录制入库后启动收音分析", viewModel.contains("enqueueCaptureAudioQualityCheck(projectId, outcome.clipId, filePath, durationMs, voiceNote)"))
        assertTrue("P05 应在切项目时终止旧分析", viewModel.contains("onCaptureAudioQualityProjectChanged(projectId)"))
        assertTrue("P05 应在切项目时终止旧分析（新建工程）", viewModel.contains("onCaptureAudioQualityProjectChanged(newId)"))
        assertTrue("P05 应在删除片段时取消对应任务", viewModel.contains("onCaptureAudioQualityClipDeleted(clipId)"))
        assertTrue("P05 应在 onCleared 取消任务", viewModel.contains("cancelCaptureAudioQualityOnCleared()"))

        val dialogs = source("ui/screens/EditStudioDialogs.kt")
        assertTrue("P03 应把待补拍标题传入静音读字幕", dialogs.contains("pendingReshootTitle = state.pendingReshootTitle"))
        assertTrue("P03 应把补拍回调传入静音读字幕", dialogs.contains("onReshoot = { line, goal ->"))
        assertTrue("P06 应把当前换画面传入版本对比", dialogs.contains("currentPictureReplacements = state.pictureReplacements"))
        assertTrue("P06 应保留创作者决定面板接线", source("ui/screens/VersionCompareDialog.kt").contains("CreatorDecisionSummary.format(creatorReport, sensitiveTokens)"))
        assertTrue("P06 应保留创作者决定逻辑", source("compare/CreatorDecisionLogic.kt").contains("fun compare("))
        assertTrue("P06 应保留脱敏摘要实现", source("compare/CreatorDecisionSummary.kt").contains("fun format("))

        val studioState = source("ui/screens/EditStudioState.kt")
        assertTrue("P03 应保留待补拍标题字段", studioState.contains("val pendingReshootTitle: String? = null"))
        assertTrue("P03 应保留静音读字幕补拍回调", studioState.contains("val onStartQuoteReshootFromReading:"))
        assertTrue("P04 应保留四个标签独立滚动状态", studioState.contains("private val phoneLists = List(4) { LazyListState() }"))
        assertTrue("P04 phoneListState 应按当前标签取列表", studioState.contains("val phoneListState: LazyListState get() = phoneLists[phoneBottomTab]"))

        // P04：手机剪辑台布局、监视器叠层、工具栏横滑提示与核对页换行。
        val phoneWorkspace = source("ui/screens/EditStudioPhoneWorkspace.kt")
        assertTrue("P04 应保留预览高度函数", phoneWorkspace.contains("internal fun phonePreviewHeightDp("))
        assertTrue("P04 应在软键盘弹出时收起监视器", phoneWorkspace.contains("WindowInsets.isImeVisible"))
        assertTrue("P04 手机顶栏应保留更多菜单", source("ui/screens/EditStudioPhoneHeader.kt").contains("更多"))
        val monitor = source("ui/components/VideoClipPreviewPlayer.kt")
        assertTrue("P04 应保留监视器叠层纯逻辑", monitor.contains("PreviewMonitorLayout.autoCollapseApplies("))
        assertTrue("P04 应保留预览叠层模型", source("ui/components/PreviewMonitorLayout.kt").contains("enum class MonitorChrome"))
        assertTrue("P04 应保留工具栏左右横滑提示", source("ui/components/NleTimelineEditor.kt").contains("dockScroll.canScrollBackward") &&
            source("ui/components/NleTimelineEditor.kt").contains("dockScroll.canScrollForward"))
        assertTrue("P04 应保留核对页脱敏标签换行", source("ui/screens/EditStudioScreen.kt").contains("FlowRow("))

        // P01：导出时间线、封装器工厂与末帧读取修正。
        listOf("cloud/PictureReplacementExporter.kt", "cloud/LocalTimelineExporter.kt").forEach { file ->
            val text = source(file)
            assertTrue("$file 应接入 ExportTimeline", text.contains("ExportTimeline.timeline(validClips, actualDurationByClipId)"))
            assertTrue("$file 应探测真实媒体时长", text.contains("ExportOutputFiles.probeMediaDurationMs("))
            assertTrue("$file 应使用 P01 封装器工厂", text.contains("ExportMuxerFactory.create(mp4MetadataEntries)"))
        }
        assertTrue("P01 静音补位应使用同一窗口", source("cloud/PictureReplacementExporter.kt").contains("ExportTimeline.silentPaddingPlan("))
        assertTrue("P01 末帧应沿用前一帧间隔", source("cloud/ExportMuxerFactory.kt").contains("LAST_FRAME_DURATION_BEHAVIOR_DUPLICATE_PREV_DURATION"))
        // Gradle 单测工作目录为 android/app；从 build.gradle.kts 反推仓库根定位 tools/export_qa/qa_core.py。
        val repoRoot = repoFile("build.gradle.kts").absoluteFile.parentFile.parentFile.parentFile
        val qaCoreText = File(repoRoot, "tools/export_qa/qa_core.py").readText(Charsets.UTF_8)
        assertTrue("P01 检查器应读取真实 duration_time", qaCoreText.contains("duration_time"))
        assertTrue("P01 检查器应输出 last_frame_duration_ms", qaCoreText.contains("last_frame_duration_ms"))
        assertTrue("P01 不得放宽 80 ms 时长容差", qaCoreText.contains("\"duration_tolerance_ms\": 80.0"))
        assertTrue("P01 不得放宽 80 ms 尾差容差", qaCoreText.contains("\"tail_diff_tolerance_ms\": 80.0"))
    }

    // ---------- 3. 五张卡均未新增持久化 / 迁移，工程包格式不变 ----------

    @Test
    fun newCardsAddNoPersistenceAndKeepBundleFormat() {
        // 新功能源码不得直接读写 SharedPreferences / Room / 版本表。
        val newFeatureSources = listOf(
            "quote/QuoteReshootEngine.kt",
            "ui/screens/QuoteReshootDialogs.kt",
            "ui/components/PreviewMonitorLayout.kt",
            "compare/CreatorDecisionLogic.kt",
            "compare/CreatorDecisionSummary.kt",
            "ui/screens/VersionCompareCreatorPanel.kt",
            "ui/MainViewModelCaptureAudioQuality.kt",
            "ui/components/CaptureAudioQualityCard.kt",
            "audioquality/CaptureAudioQualityModels.kt",
            "audioquality/CaptureAudioQualityAnalyzer.kt",
            "audioquality/CaptureAudioQualityPcm.kt",
            "audioquality/CaptureAudioQualitySession.kt",
            "audioquality/AndroidCaptureAudioPcmReader.kt"
        )
        val forbidden = listOf(
            "getSharedPreferences", "putString", "putBoolean", "putLong", "putInt",
            "@Insert", "@Update", "@Delete", "@Dao", "RoomDatabase", "CueDatabase",
            "saveTimelineVersionImpl", "applyKeepShortVersionImpl"
        )
        newFeatureSources.forEach { file ->
            val text = source(file)
            forbidden.forEach { token ->
                assertFalse("P08 新功能 $file 不得直接持久化（$token）", text.contains(token))
            }
        }

        // 工程包 editStateV1 仍只有四个键；新功能不新增持久化段。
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
        val root = JSONObject(encoded)
        val editJson = root.getJSONObject(ProjectBundleCodec.EDIT_STATE_ENTRY)
        assertEquals(
            "P08 未新增 editStateV1 键（最小状态只写出既有 shotGoal，不带任何新卡字段）",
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
        listOf("captureAudioQuality", "CaptureAudioQuality", "creatorDecision", "CreatorDecision", "phoneListState", "quoteReshoot").forEach { token ->
            assertFalse("editStateV1 不得新增 P08 字段 $token", editStateCodec.contains(token))
        }
        assertFalse("工程包不得出现 P05 收音提示状态", encoded.contains("captureAudioQuality") || encoded.contains("CaptureAudioQuality"))
        assertFalse("工程包不得出现 P06 创作者决定导出文本", encoded.contains("creatorDecision") || encoded.contains("CreatorDecision"))
        assertFalse("工程包不得出现 P04 布局 / 滚动状态", encoded.contains("phoneListState") || encoded.contains("phoneLists"))
        assertFalse("不得泄漏本机绝对路径", encoded.contains("/data/user/0/"))
        assertFalse("不得泄漏应用私有目录", encoded.contains("com.cuelens.app/files"))

        // Room 仍为 19：schema 未变，不出现 19→20 迁移。
        val database = schema().getJSONObject("database")
        assertEquals(19, database.getInt("version"))
        assertEquals("7d05d9ba6dfa9885906a14df245fb17c", database.getString("identityHash"))
        assertFalse(source("data/CueDatabase.kt").contains("MIGRATION_19_20"))
        assertEquals(1, ProjectBundleCodec.FORMAT_VERSION)
        assertEquals(19, ProjectBundleCodec.DB_SCHEMA_VERSION)
    }

    // ---------- 4. 旧原意确认失效 / 不随包迁移 ----------

    @Test
    fun oldMeaningConfirmationExpiresOnEditAndNeverEntersBundle() {
        val projectId = 9L
        val clips = listOf(
            MeaningClipInput(
                clipId = 1L, timelineOrder = 0, filePath = "clip1.mp4", durationMs = 10_000L,
                trimStartMs = 0L, trimEndMs = 10_000L, voiceNote = "只试了这杯，不推荐加糖", subtitleDraft = "只试了这杯，不推荐加糖"
            )
        )
        val cues = listOf(MeaningCueInput(cueId = 71L, clipId = 1L, startMs = 1000L, endMs = 4000L, textZh = "推荐加糖"))
        val sources = listOf(
            MeaningSourceRecord(
                projectId = projectId, utteranceKey = "cue:1:1000-4000", clipId = 1L, kind = MeaningSourceKind.TIMED_CUE,
                sourceStartMs = 1000L, sourceEndMs = 4000L, rawText = "只试了这杯，不推荐加糖",
                confirmedText = "只试了这杯，不推荐加糖", confirmedAtMs = 10L, origin = MeaningOrigin.SUBTITLE_CUE,
                confidence = TranscriptionConfidence.MEDIUM, hasWordTimestamps = false, createdAtMs = 10L, updatedAtMs = 10L
            )
        )
        fun evaluate(decisions: List<MeaningDecision> = emptyList(), cueList: List<MeaningCueInput> = cues) = MeaningCheckEngine.evaluate(
            MeaningInput(
                projectId = projectId, projectTitle = "P08 旧确认失效回归", clips = clips, cues = cueList,
                storedSources = sources, decisions = decisions, nowMs = 123_456L
            )
        )

        val first = evaluate()
        val finding = first.findings.single()
        val keep = MeaningDecision(
            decisionId = "dec-old-v0211", projectId = projectId, utteranceKey = finding.utteranceKey,
            kind = MeaningDecisionKind.KEEP_CURRENT, boundSourceText = finding.originalText,
            boundEditFingerprint = finding.editFingerprint, createdAtMs = 200_000L
        )
        val kept = evaluate(listOf(keep))
        assertTrue("绑定当前剪辑指纹的确认应跳过提示", kept.findings.isEmpty())
        assertEquals(1, kept.skippedCount)
        assertEquals(0, kept.staleDecisionCount)

        // 改剪（字幕变化）→ 旧确认失效并重新提示。
        val editedCues = listOf(cues.single().copy(textZh = "只试了这杯，推荐加糖"))
        val stale = evaluate(listOf(keep), editedCues)
        assertTrue("改剪后应重新提示", stale.findings.isNotEmpty())
        assertEquals("旧确认应计为过期", 1, stale.staleDecisionCount)
        assertEquals(0, stale.skippedCount)

        // 旧确认不随工程包往返，导入后不会自动变成新确认。
        val meaningState = MeaningProjectState(projectId = 1L, sources = sources.map { it.copy(projectId = 1L) }, decisions = listOf(keep.copy(projectId = 1L)))
        val encoded = ProjectBundleCodec.encodeSnapshot(snapshot(editState = BundleEditState(meaningState = meaningState)))
        val meaningJson = JSONObject(encoded).getJSONObject(ProjectBundleCodec.EDIT_STATE_ENTRY).getJSONObject("meaningState")
        assertEquals("meaningState 包内 decisions 必须为空（旧人工确认不随包）", 0, meaningJson.getJSONArray("decisions").length())
        assertFalse("包内不得出现旧确认 ID", encoded.contains("dec-old-v0211"))
        assertFalse("包内不得出现旧确认指纹", encoded.contains(finding.editFingerprint))
        val decoded = ProjectBundleCodec.decodeSnapshot(encoded)
        assertTrue("解码后旧确认仍为空", decoded.editState!!.meaningState!!.decisions.isEmpty())
        assertEquals(1, decoded.editState!!.meaningState!!.sources.size)
    }

    // ---------- 5. 真人试用默认版本标签随候选 0.22.1，记录只落本机 ----------

    @Test
    fun trialDefaultsFollowV0220AndRecordsStayLocal() {
        // P08-r2 集成时为 0.22.1；R 系列集成（v0.23.0 / 32）同步为 0.23.0。
        assertEquals("当前候选版本回退标签应为 0.23.0", "0.23.0", TrialBenchmarkDefaults.FALLBACK_VERSION_TAG)
        assertEquals("0.23.0", TrialBenchmarkDefaults.defaultVersionTag("0.23.0"))
        assertEquals("0.23.0-internal", TrialBenchmarkDefaults.defaultVersionTag("0.23.0-internal"))
        assertEquals("0.23.0", TrialBenchmarkDefaults.defaultVersionTag(" 0.23.0 "))
        listOf(null, "", "   ", "bad version!", "x".repeat(33), "0.23.0/../").forEach { bad ->
            assertEquals("非法/缺失 versionName 应回退当前候选版本：$bad", "0.23.0", TrialBenchmarkDefaults.defaultVersionTag(bad))
        }
        assertTrue("表单错误示例应使用当前候选版本", source("benchmark/TrialBenchmarkForm.kt").contains("例如 0.23.0"))
        assertTrue("表单错误示例不得残留旧版本", !source("benchmark/TrialBenchmarkForm.kt").contains("例如 0.17.1"))
        val trialTab = source("ui/screens/TrialBenchmarkTab.kt")
        assertFalse("试用页签不得硬编码旧默认标签", trialTab.contains("0.17.1-t10"))
        assertTrue("试用页签应使用默认版本函数", trialTab.contains("TrialBenchmarkDefaults.defaultVersionTag("))

        val store = TrialBenchmarkStore()
        assertNull("未同意不得保存", store.addRecord(trialRecord("S0801", "P08", "0.22.1")))
        store.setRecordingConsent(true)
        val a = store.addRecord(trialRecord("S0801", "P08", "0.22.1"))
        val b = store.addRecord(trialRecord("S0802", "P09", "0.22.1-internal").copy(sampleSource = TrialSampleSource.INTERNAL))
        assertNotNull(a)
        assertNotNull(b)
        assertEquals(2, store.snapshot().records.size)
        assertTrue(store.deleteRecord(a!!.id))
        assertEquals(listOf("S0802"), store.snapshot().records.map { it.sessionCode })
        store.setRecordingConsent(false)
        assertNull("撤回同意后停止新增", store.addRecord(trialRecord("S0803", "P10", "0.22.1")))
        store.setRecordingConsent(true)
        store.setMediaSharingConsent(true)
        store.addRecord(trialRecord("S0804", "P11", "0.22.1"))
        store.clearAll()
        assertTrue(store.snapshot().records.isEmpty())
        assertFalse(store.snapshot().recordingConsent)
        assertFalse(store.snapshot().mediaSharingConsent)
    }

    // ---------- 6. 隐私清除覆盖全部本机数据类别 ----------

    @Test
    fun privacyClearCoversAllLocalDataClasses() {
        val inventory = source("data/LocalDataInventory.kt")
        val expectedActions = listOf(
            "FEEDBACK_CALIBRATION", "CONSENT_AUDIT", "TELEMETRY", "FEEDBACK_PANEL",
            "TRIAL_BENCHMARK", "STYLE_DNA", "API_KEY", "EXPORT_RECEIPTS"
        )
        assertEquals("清除动作枚举应为 8 类（既有 7 类 + 导出回执，P08-FIX2）", expectedActions, LocalDataClearAction.entries.map { it.name })
        expectedActions.forEach { action ->
            assertTrue("LocalDataInventory 应保留清除动作 $action", inventory.contains("LocalDataClearAction.$action"))
            assertTrue("MainActivity 应保留清除动作分支 $action", source("MainActivity.kt").contains("LocalDataClearAction.$action -> vm."))
        }
        listOf(
            "cuelens_settings", "cuelens_feedback", "cuelens_feedback_panel", "cuelens_trial_benchmark",
            "cuelens_style_dna", "cuelens_privacy_consent", "cuelens_widget_state", "cuelens_recycle_bin",
            "cuelens_export_receipts"
        ).forEach { pref ->
            assertTrue("隐私盘点应覆盖偏好文件 $pref", inventory.contains("\"$pref\""))
        }
        val privacy = source("ui/MainViewModelPrivacyAndFeedback.kt")
        assertTrue("全部清除应调用 LocalDataWiper.wipeAll", privacy.contains("LocalDataWiper.wipeAll(getApplication())"))
        assertTrue("全部清除后应重新载入试用状态", privacy.contains("trialBenchmarkPreferences.restore()"))
        assertTrue("全部清除后应重新载入反馈面板状态", privacy.contains("feedbackPanelPreferences.restore()"))
        assertTrue("全部清除应清空 Key / 配置并如实提示", privacy.contains("_vlmConfig.value = repository.loadVlmConfig()") && privacy.contains("已清除全部本地数据"))
        assertTrue("单独清除试用记录应调用 store.clearAll()", privacy.contains("store.clearAll()"))
        assertTrue("隐私面板应如实说明 Keystore 加密/降级状态", source("privacy/PrivacyDataFlowBuilder.kt").contains("降级以明文"))
        assertTrue("本地数据盘点应包含 Keystore 加密说明", inventory.contains("Keystore AES-256-GCM 加密"))
    }

    // ---------- 7. v0.21.1 / v0.22.0 设备上的真实 v19 旧库在 v0.22.1 下不迁移即可打开 ----------

    @Test
    fun v19LegacyDatabaseFromV0211KeepsDataWithoutMigration() {
        val dbFile = File.createTempFile("cuelens_v19_v0220_upgrade_", ".db").apply { deleteOnExit() }
        // 第一次「进程」：按 v19 schema 建库并写入 v0.21.1 形态的旧工程数据。
        openV19Database(dbFile).use { conn ->
            assertEquals(19, scalarInt(conn, "PRAGMA user_version"))
            insertRow(
                conn, "projects",
                mapOf(
                    "id" to 1L, "title" to "P08 升级回归旧工程", "templateName" to "CUSTOM",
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
            assertEquals("旧工程保留", "P08 升级回归旧工程", scalarText(conn, "SELECT title FROM projects WHERE id = 1"))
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
                "升级后仍只有 v19 的 9 张业务表（新卡未新增表）",
                setOf(
                    "projects", "shot_slots", "clips", "fact_checks", "motion_overlays",
                    "sfx_events", "telemetry_records", "subtitle_cues", "timeline_versions"
                ),
                tables
            )
        }
    }

    // ---------- 夹具与 v19 旧库辅助 ----------

    private fun trialRecord(session: String, participant: String, version: String) = TrialBenchmarkRecord(
        id = 0L, sessionCode = session, participantCode = participant, sampleSource = TrialSampleSource.REAL,
        arm = TrialArm.CURRENT, appVersion = version, scenario = TrialScenario.SCENE_A, order = TrialOrder.AB,
        taskType = TrialTaskType.CONFIRM_AND_EXPORT, editingExperience = com.cuelens.app.benchmark.EditingExperience.SOME,
        attemptOrdinal = 1, startedAtMs = 1_800_000_000_000L, durationMs = 42_000L, completed = true,
        helpCount = 0, undoCount = 1, abandonReason = com.cuelens.app.benchmark.AbandonReason.NONE,
        primaryError = TrialErrorCategory.NONE,
        finalFileStatus = com.cuelens.app.benchmark.FinalFileStatus.CREATED_PLAYABLE
    )

    private fun snapshot(editState: BundleEditState? = null) = ProjectBundleSnapshot(
        project = ProjectEntity(
            id = 1L, title = "P08 候选回归工程", templateName = "CUSTOM",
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
