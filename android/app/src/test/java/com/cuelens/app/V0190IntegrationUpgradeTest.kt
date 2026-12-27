package com.cuelens.app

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
import com.cuelens.app.meaning.MeaningCheckEngine
import com.cuelens.app.meaning.MeaningClipInput
import com.cuelens.app.meaning.MeaningCueInput
import com.cuelens.app.meaning.MeaningDecision
import com.cuelens.app.meaning.MeaningDecisionKind
import com.cuelens.app.meaning.MeaningInput
import com.cuelens.app.meaning.MeaningIssueKind
import com.cuelens.app.meaning.MeaningOrigin
import com.cuelens.app.meaning.MeaningProjectState
import com.cuelens.app.meaning.MeaningRisk
import com.cuelens.app.meaning.MeaningSemantics
import com.cuelens.app.meaning.MeaningSourceKind
import com.cuelens.app.meaning.MeaningSourceRecord
import com.cuelens.app.meaning.MeaningStore
import com.cuelens.app.meaning.TranscriptionConfidence
import com.cuelens.app.model.ConfirmedTarget
import com.cuelens.app.model.ShotGoalProjectState
import com.cuelens.app.model.ShotType
import com.cuelens.app.quote.QuoteReshootContext
import com.cuelens.app.replace.PictureFitMode
import com.cuelens.app.replace.PictureReplacementAssociation
import com.cuelens.app.replace.PictureReplacementEngine
import com.cuelens.app.replace.PictureReplacementSemantics
import com.cuelens.app.replace.PictureReplacementStore
import com.cuelens.app.replace.ReplacementIssueCode
import com.cuelens.app.replace.ReplacementStatus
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
 * 任务卡 11b（v0.19.0 集成发布）· 任务卡 07 / 08 合入后的集成回归：
 *
 * 1. 版本统一为 26 / 0.19.0；Room 仍为 v19（零迁移），`.cuelens.zip` 保持 `FORMAT_VERSION = 1` / `dbSchemaVersion = 19`，
 *    不新增联网 / 定位依赖；
 * 2. v0.18.0 设备上的旧库 + 旧工程（字幕、手工场记、已确认事实、锁定片段、重复引用、遮罩、待补拍任务）叠加
 *    07 `picture_replacements_v1` 与 08 `meaning_check_v1` 后，杀进程重开仍完整保留，不触发 schema 迁移；
 * 3. 07 的 `editStateV1.pictureReplacements` 与 08 的 `editStateV1.meaningState` 随工程包往返：原句记录按新
 *    `projectId / clipId / utteranceKey` 重映射，人工确认（绑定源工程剪辑版本）不随包；不泄漏绝对路径；
 * 4. v0.18.0 旧包（无这两个新键）仍可导入；旧客户端只读取 `shotGoal / pendingReshoot`，未知键被忽略；
 * 5. 导入后的原句记录确实驱动 `MeaningCheckEngine`（用户确认原句优先、旧确认不产生过期计数）；
 * 6. 导入后的换画面关联若媒体缺失仍保留并显式失效（提示重选 / 移除），不静默丢弃或错指。
 */
class V0190IntegrationUpgradeTest {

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

    private fun schema(): JSONObject =
        JSONObject(repoFile("schemas/com.cuelens.app.data.CueDatabase/19.json").readText(Charsets.UTF_8))

    // ---------- 1. 版本与 Room 基线 ----------

    @Test
    fun versionMetadataIsV0190AndRoomStaysAtV19() {
        val gradle = repoFile("build.gradle.kts").readText(Charsets.UTF_8)
        // v0.19.0 集成时为 26 / 0.19.0；v0.20.0 集成（11c）统一递增为 27 / 0.20.0；S06 候选冻结（v0.21.0）
        // 统一递增为 28 / 0.21.0；D-01/D-02/D-03 修复后重新冻结（v0.21.1）统一递增为 29 / 0.21.1；
        // P08 候选集成（v0.22.0）统一递增为 30 / 0.22.0；P08-r2 集成（FIX1 + FIX2）统一递增为 31 / 0.22.1；
        // R 系列集成（R11–R15 + R17 + R18 + R19）统一递增为 32 / 0.23.0，本断言随集成版本同步。
        assertTrue("v0.23.0 集成应统一 versionCode = 32（v0.19.0 为 26）", gradle.contains("versionCode = 32"))
        assertTrue("v0.23.0 集成应统一 versionName = 0.23.0", gradle.contains("versionName = \"0.23.0\""))
        assertFalse("不得残留 v0.22.1 版本号", gradle.contains("versionName = \"0.22.1\""))
        assertFalse("不得残留 v0.22.0 版本号", gradle.contains("versionName = \"0.22.0\""))
        assertFalse("不得残留 v0.21.1 版本号", gradle.contains("versionName = \"0.21.1\""))
        assertFalse("versionCode 不得仍为 31", gradle.contains("versionCode = 31"))
        assertFalse("versionCode 不得仍为 30", gradle.contains("versionCode = 30"))
        assertFalse("versionCode 不得仍为 29", gradle.contains("versionCode = 29"))
        assertFalse("不得残留 v0.18.0 版本号", gradle.contains("versionName = \"0.18.0\""))
        assertFalse("不得残留 v0.17.1 版本号", gradle.contains("versionName = \"0.17.1\""))
        assertFalse("不得残留 v0.19.0 版本号", gradle.contains("versionName = \"0.19.0\""))
        assertFalse("不得残留 v0.20.0 版本号", gradle.contains("versionName = \"0.20.0\""))
        assertFalse("不得残留 v0.21.0 版本号", gradle.contains("versionName = \"0.21.0\""))
        assertTrue("minSdk 保持 26", gradle.contains("minSdk = 26"))
        assertTrue("targetSdk 保持 35", gradle.contains("targetSdk = 35"))

        val database = schema().getJSONObject("database")
        assertEquals("任务卡 07 / 08 未改 Room schema：仍为 19（零迁移）", 19, database.getInt("version"))
        assertEquals("v19 identityHash 不得变化", "7d05d9ba6dfa9885906a14df245fb17c", database.getString("identityHash"))
        val entities = database.getJSONArray("entities")
        val tables = (0 until entities.length()).map { entities.getJSONObject(it).getString("tableName") }.toSet()
        assertEquals(
            "v19 基线 9 张表，不得新增 / 删除（07 换画面与 08 原意检查状态均落在 cuelens_settings）",
            setOf(
                "projects", "shot_slots", "clips", "fact_checks", "motion_overlays",
                "sfx_events", "telemetry_records", "subtitle_cues", "timeline_versions"
            ),
            tables
        )

        val dbSource = repoFile("src/main/java/com/cuelens/app/data/CueDatabase.kt").readText(Charsets.UTF_8)
        assertTrue("CueDatabase 版本声明应保持 19", dbSource.contains("version = 19"))
        assertFalse("不应出现 19→20 迁移（07 / 08 零 schema 变更）", dbSource.contains("MIGRATION_19_20"))
        assertFalse("不应为 19 配置 destructive 回退", dbSource.contains("fallbackToDestructiveMigrationFrom(19"))

        assertEquals("工程包格式版本保持 1", 1, ProjectBundleCodec.FORMAT_VERSION)
        assertEquals("工程包 dbSchemaVersion 保持 19", 19, ProjectBundleCodec.DB_SCHEMA_VERSION)
        val manifest = BundleManifest(
            exportedAtMs = 1L, projectTitle = "t", dataSha256 = "x",
            counts = ProjectBundleCodec.buildCounts(snapshot(emptyList()))
        )
        assertEquals("v0.19.0 工程包 manifest.dbSchemaVersion 仍写 19", 19, manifest.dbSchemaVersion)

        // 不新增联网 / 定位依赖（保持离线主流程）。
        listOf("okhttp", "retrofit", "ktor", "volley", "play-services-location").forEach { dep ->
            assertFalse("不应新增联网 / 定位依赖 $dep", gradle.contains(dep))
        }
        // 07 / 08 的新存储键均为既有 cuelens_settings 内的 JSON 键（无新增 SharedPreferences 文件 / 表）。
        assertEquals("picture_replacements_v1", PictureReplacementSemantics.KEY)
        assertEquals("meaning_check_v1", MeaningSemantics.KEY)
        assertEquals("pictureReplacements", PictureReplacementSemantics.BUNDLE_STATE_KEY)
        assertEquals("meaningState", MeaningSemantics.BUNDLE_STATE_KEY)
    }

    // ---------- 2. v0.18.0 旧工程 + 07 / 08 本机状态升级重启后保留 ----------

    @Test
    fun v0180ProjectWithTask07And08StateSurvivesRestartWithoutMigration() {
        val dbFile = File.createTempFile("cuelens_v19_v0190_upgrade_", ".db").apply { deleteOnExit() }
        val disk = InMemoryKeyValueStore()
        // 第一次「进程」：v0.18.0 设备上的旧库（真实 v19 schema）+ 01–06 既有设置 + 07 / 08 新键。
        openV19Database(dbFile).use { conn -> seedLegacyProject(conn) }
        seedTask07And08State(disk)
        seedTask01And02State(disk)

        // 第二次「进程」：覆盖安装 v0.19.0 后重开同一数据库与同一份 SharedPreferences。
        openV19Database(dbFile).use { conn ->
            val version = conn.createStatement().use { st -> st.executeQuery("PRAGMA user_version").use { rs -> rs.next(); rs.getInt(1) } }
            assertEquals(19, version)
            val integrity = conn.createStatement().use { st -> st.executeQuery("PRAGMA integrity_check").use { rs -> rs.next(); rs.getString(1) } }
            assertEquals("ok", integrity)
            assertEquals("校园咖啡店（旧工程）", row(conn, "projects", 1L)["title"])
            assertEquals(2, countRows(conn, "clips"))
            assertEquals(2, countRows(conn, "subtitle_cues"))
            assertEquals(1, row(conn, "clips", 101L)["userLocked"])
            assertEquals(LEGACY_MASK, row(conn, "clips", 101L)["manualRedactRegionsJson"])
            assertEquals(1.5, (row(conn, "clips", 102L)["speed"] as Number).toDouble(), 0.0001)
        }

        val reopened = disk.reopen()

        // 任务卡 07：换画面关联保留（含画幅模式 / 目标与源范围 / 版本），按项目隔离。
        val pictures = PictureReplacementStore(reopened).list(1L)
        assertEquals("任务卡 07：换画面关联应保留", 1, pictures.size)
        val assoc = pictures.single()
        assertEquals("replace-1-101-1000", assoc.associationId)
        assertEquals(101L, assoc.mainClipId)
        assertEquals(104L, assoc.supplementClipId)
        assertEquals(1000L, assoc.targetStartMs)
        assertEquals(3000L, assoc.targetEndMs)
        assertEquals(0L, assoc.sourceStartMs)
        assertEquals(2000L, assoc.sourceEndMs)
        assertEquals(PictureFitMode.CROP, assoc.fitMode)
        assertEquals(PictureReplacementSemantics.VERSION, assoc.version)
        assertTrue("任务卡 07：关联按项目隔离", PictureReplacementStore(reopened).list(2L).isEmpty())

        // 任务卡 08：原句记录（原始 / 确认原句）、人工确认保留；按项目隔离。
        val meaning = MeaningStore(reopened)
        val sources = meaning.sources(1L)
        assertEquals("任务卡 08：原句记录应保留（含源片段已不存在的原句）", 3, sources.size)
        assertNotNull("源片段已删除的原句记录仍保留用于提示", meaning.findSource(1L, "cue:105:0-1000"))
        val confirmed = meaning.findSource(1L, "cue:101:0-2500")
        assertNotNull("用户确认的原句不得丢失", confirmed)
        assertEquals("只试了这杯，不推荐加糖", confirmed!!.rawText)
        assertEquals("只试了这杯，不推荐加糖", confirmed.confirmedText)
        assertEquals("用户确认原句", confirmed.referenceLabel)
        assertEquals(TranscriptionConfidence.HIGH, confirmed.effectiveConfidence)
        val low = meaning.findSource(1L, "clip:102")
        assertNotNull(low)
        assertEquals("拿铁偏甜，回头再细说评价", low!!.rawText)
        assertEquals(TranscriptionConfidence.LOW, low.confidence)
        val decisions = meaning.decisions(1L)
        assertEquals("人工确认（保留当前剪法）应保留", 1, decisions.size)
        assertEquals(MeaningDecisionKind.KEEP_CURRENT, decisions.single().kind)
        assertEquals("cue:101:0-2500", decisions.single().utteranceKey)
        assertEquals("fp-v0180", decisions.single().boundEditFingerprint)
        assertTrue("任务卡 08：原意检查状态按项目隔离", meaning.sources(2L).isEmpty())
        assertTrue(meaning.decisions(2L).isEmpty())

        // 既有 01 / 02 状态与 07 / 08 新键共存，未被覆盖。
        assertNotNull(reopened.getString(PictureReplacementSemantics.KEY))
        assertNotNull(reopened.getString(MeaningSemantics.KEY))
        assertEquals(1, ShotGoalStore(reopened).get(1L).targets.size)
        assertEquals("reshoot-task-9", PendingReshootStore(reopened).find(1L)!!.taskId)
        assertNotNull(reopened.getString("edit_protect_fences_v1"))
    }

    // ---------- 3. 07 + 08 工程包往返、匿名化与导入重映射 ----------

    @Test
    fun v0190BundleCarriesPictureReplacementsAndMeaningSourcesWithRemap() {
        val edit = fullEditState()
        val encoded = ProjectBundleCodec.encodeSnapshot(snapshot(clips = legacyClips(), editState = edit))
        val root = JSONObject(encoded)
        val editJson = root.getJSONObject(ProjectBundleCodec.EDIT_STATE_ENTRY)
        assertTrue("包内应携带 07 换画面段", editJson.has("pictureReplacements"))
        assertTrue("包内应携带 08 原句记录段", editJson.has("meaningState"))
        // 人工确认绑定源工程剪辑版本：不随包导出（decisions 为空）。
        assertEquals(
            "人工确认不随工程包迁移",
            0,
            editJson.getJSONObject("meaningState").getJSONArray("decisions").length()
        )
        assertFalse("不得泄漏本机绝对路径", encoded.contains("/data/user/0/"))
        assertFalse("不得泄漏应用私有目录", encoded.contains("com.cuelens.app/files"))
        assertFalse("不得携带人工确认类型 / 指纹", encoded.contains("KEEP_CURRENT") || encoded.contains("fp-v0180"))
        // 04 / 05 / 06 的本机状态仍不随包（与 v0.18.0 策略一致）。
        listOf("stable_ranges_v1", "shot_remedy_project_", "quote_picture_associations_v1", "edit_protect_", "shot_goal_project_").forEach { key ->
            assertFalse("工程包不得携带本机状态键 $key", encoded.contains(key))
        }
        // 原句内容随包（可追溯原句 / 确认原句）。
        assertTrue(encoded.contains("只试了这杯，不推荐加糖"))
        assertTrue(encoded.contains("拿铁偏甜，回头再细说评价"))

        val decoded = ProjectBundleCodec.decodeSnapshot(encoded)
        val decodedEdit = decoded.editState!!
        assertEquals(1, decodedEdit.pictureReplacements.size)
        assertEquals("cafe_window.mp4", decodedEdit.pictureReplacements.single().mainFilePathRel)
        assertEquals("cafe_candidate.mp4", decodedEdit.pictureReplacements.single().supplementFilePathRel)
        assertEquals("CROP", decodedEdit.pictureReplacements.single().fitMode)
        assertEquals(1000L, decodedEdit.pictureReplacements.single().targetStartMs)
        assertEquals(3000L, decodedEdit.pictureReplacements.single().targetEndMs)
        val decodedMeaning = decodedEdit.meaningState!!
        assertEquals(3, decodedMeaning.sources.size)
        assertTrue("解码后 decisions 仍为空", decodedMeaning.decisions.isEmpty())

        val slotMap = mapOf(201L to 901L, 202L to 902L, 203L to 903L, 204L to 904L)
        val clipMap = mapOf(101L to 9001L, 102L to 9002L, 103L to 9003L, 104L to 9004L) // 105 缺失 → 对应原句丢弃
        val resolved = mapOf(
            "cafe_window.mp4" to "/files/imported_bundles/bundle_x/cafe_window.mp4",
            "cafe_menu.mp4" to "/files/imported_bundles/bundle_x/cafe_menu.mp4",
            "cafe_candidate.mp4" to "/files/imported_bundles/bundle_x/cafe_candidate.mp4"
        )
        val remapped = ProjectBundleCodec.remapEditStateForImport(decodedEdit, 9L, slotMap, clipMap, resolved)!!

        // 07：按新工程 / 新片段 ID 重建，目标 / 源范围 / 画幅 / 版本保留。
        val pic = remapped.pictureReplacements.single()
        assertEquals(9L, pic.projectId)
        assertEquals(9001L, pic.mainClipId)
        assertEquals(9004L, pic.supplementClipId)
        assertEquals(1000L, pic.targetStartMs)
        assertEquals(3000L, pic.targetEndMs)
        assertEquals(0L, pic.sourceStartMs)
        assertEquals(2000L, pic.sourceEndMs)
        assertEquals(PictureFitMode.CROP, pic.fitMode)
        assertEquals(PictureReplacementSemantics.VERSION, pic.version)
        assertTrue("导入时按新工程与新主片重新生成关联 id", pic.associationId.startsWith("replace-9-9001-"))
        assertFalse("关联 id 不得沿用源工程 id", pic.associationId == "replace-1-101-1000")

        // 08：原句记录按新 clipId / utteranceKey 重映射；来源片段缺失（105）的记录丢弃；旧确认不迁移。
        val meaning = remapped.meaningState!!
        assertEquals(9L, meaning.projectId)
        assertEquals(2, meaning.sources.size)
        val cueSource = meaning.sources.first { it.utteranceKey == "cue:9001:0-2500" }
        assertEquals(9001L, cueSource.clipId)
        assertEquals(9L, cueSource.projectId)
        assertEquals("只试了这杯，不推荐加糖", cueSource.rawText)
        assertEquals("只试了这杯，不推荐加糖", cueSource.confirmedText)
        assertEquals("用户确认原句", cueSource.referenceLabel)
        val clipSource = meaning.sources.first { it.utteranceKey == "clip:9002" }
        assertEquals(9002L, clipSource.clipId)
        assertEquals("拿铁偏甜，回头再细说评价", clipSource.rawText)
        assertEquals(TranscriptionConfidence.LOW, clipSource.confidence)
        assertTrue("来源片段缺失的原句记录安全丢弃", meaning.sources.none { it.utteranceKey.contains("105") })
        assertTrue("人工确认不随包迁移", meaning.decisions.isEmpty())

        // 重映射后的新工程片段上解析 07 关联：目标 1000–3000ms 在主片 101（6000ms）内 → 成片 2000ms。
        val newClips = remappedClips(decoded, clipMap, resolved)
        val resolvedNoAuto = PictureReplacementEngine.resolveAll(
            9L, newClips, remapped.pictureReplacements, fileExists = { it.startsWith("/files/imported_bundles/") },
            sensitiveRedactionEnabled = false
        ).single()
        assertEquals(ReplacementStatus.VALID, resolvedNoAuto.status)
        assertEquals(9001L, resolvedNoAuto.mainClipId)
        assertEquals(9004L, resolvedNoAuto.supplementClipId)
        assertEquals(2000L, resolvedNoAuto.targetPlayMs)
        assertEquals(1000L, resolvedNoAuto.globalOutputStartMs)
        assertEquals(3000L, resolvedNoAuto.globalOutputEndMs)
        assertEquals(0L, resolvedNoAuto.effectiveSourceStartMs)
        assertEquals(2000L, resolvedNoAuto.effectiveSourceEndMs)
        assertEquals(PictureFitMode.CROP, resolvedNoAuto.supplementFitMode)

        // 默认开启敏感信息自动脱敏：补充片未扫描 → 映射仍 VALID 可预览，但不可导出（与任务卡 07 门禁一致）。
        val resolvedDefault = PictureReplacementEngine.resolveAll(
            9L, newClips, remapped.pictureReplacements, fileExists = { it.startsWith("/files/imported_bundles/") }
        ).single()
        assertEquals(ReplacementStatus.VALID, resolvedDefault.status)
        assertFalse("补充片未扫描脱敏 → 不可直接导出", resolvedDefault.redactionVerified)
        assertFalse(resolvedDefault.isExportable)
        assertTrue(resolvedDefault.issues.any { it.code == ReplacementIssueCode.REDACTION_NOT_VERIFIED })
        assertTrue(PictureReplacementEngine.exportBlockingIssues(listOf(resolvedDefault)).isNotEmpty())

        // 重复导入为不同新工程：各自重映射，互不串扰。
        val second = ProjectBundleCodec.remapEditStateForImport(decodedEdit, 10L, slotMap, clipMap, resolved)!!
        assertEquals(10L, second.pictureReplacements.single().projectId)
        assertEquals(9001L, second.pictureReplacements.single().mainClipId)
        assertEquals(10L, second.meaningState!!.projectId)
        assertEquals("cue:9001:0-2500", second.meaningState!!.sources.first { it.utteranceKey.startsWith("cue:") }.utteranceKey)
    }

    // ---------- 4. v0.18.0 旧包（无新键）兼容 & 旧客户端忽略未知键 ----------

    @Test
    fun legacyV0180BundleWithoutNewKeysStillImportsAndNewKeysAreIgnoredByLegacyDecoder() {
        // v0.18.0 形态：editStateV1 只有 shotGoal / pendingReshoot（无 pictureReplacements / meaningState）。
        val oldEdit = BundleEditState(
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
            )
        )
        val oldEncoded = ProjectBundleCodec.encodeSnapshot(snapshot(editState = oldEdit))
        val oldEditJson = JSONObject(oldEncoded).getJSONObject(ProjectBundleCodec.EDIT_STATE_ENTRY)
        assertFalse("v0.18.0 旧包形态不写 pictureReplacements", oldEditJson.has("pictureReplacements"))
        assertFalse("v0.18.0 旧包形态不写 meaningState", oldEditJson.has("meaningState"))
        val oldDecoded = ProjectBundleCodec.decodeSnapshot(oldEncoded).editState!!
        assertTrue(oldDecoded.pictureReplacements.isEmpty())
        assertNull(oldDecoded.meaningState)
        assertEquals("t1", oldDecoded.shotGoal!!.targets.single().id)
        assertEquals("reshoot-task-9", oldDecoded.pendingReshoot!!.taskId)

        // 新客户端导入旧包：只恢复 01 / 02 / 04 状态；07 / 08 状态为空（按新工程重新计算，不报错）。
        val slotMap = mapOf(201L to 901L, 202L to 902L, 203L to 903L, 204L to 904L)
        val clipMap = mapOf(101L to 9001L, 102L to 9002L, 103L to 9003L, 104L to 9004L, 105L to 9005L)
        val resolved = mapOf(
            "cafe_window.mp4" to "/files/imported_bundles/bundle_old/cafe_window.mp4",
            "cafe_candidate.mp4" to "/files/imported_bundles/bundle_old/cafe_candidate.mp4"
        )
        val remapped = ProjectBundleCodec.remapEditStateForImport(oldDecoded, 9L, slotMap, clipMap, resolved)!!
        assertTrue(remapped.pictureReplacements.isEmpty())
        assertNull(remapped.meaningState)
        assertEquals(901L, remapped.shotGoal!!.targets.single().slotId)
        assertEquals(9004L, remapped.pendingReshoot!!.candidateClipId)
        assertEquals(9001L, remapped.pendingReshoot!!.quote!!.quoteClipId)

        // 新包（含 07 / 08 键）对旧客户端：editStateV1 仍保留旧客户端认识的 shotGoal / pendingReshoot 字段，
        // 新增键只是额外 JSON 键；旧客户端只按名读取已知字段（模拟：去掉新键后仍可解码出相同的旧字段）。
        val newEncoded = ProjectBundleCodec.encodeSnapshot(snapshot(editState = fullEditState().copy(shotGoal = oldEdit.shotGoal, pendingReshoot = oldEdit.pendingReshoot)))
        val newEditJson = JSONObject(newEncoded).getJSONObject(ProjectBundleCodec.EDIT_STATE_ENTRY)
        assertTrue(newEditJson.has("pictureReplacements"))
        assertTrue(newEditJson.has("meaningState"))
        val legacyView = JSONObject(newEditJson.toString()).apply {
            remove("pictureReplacements")
            remove("meaningState")
        }
        val legacyDecoded = com.cuelens.app.bundle.BundleEditStateCodec.decode(legacyView)!!
        assertEquals("旧字段 shotGoal 不受新键影响", 1, legacyDecoded.shotGoal!!.targets.size)
        assertEquals("旧字段 pendingReshoot 不受新键影响", "reshoot-task-9", legacyDecoded.pendingReshoot!!.taskId)
        assertTrue(legacyDecoded.pictureReplacements.isEmpty())
        assertNull(legacyDecoded.meaningState)
        // 旧客户端会忽略的两个新键确实只含新增语义，不改写 8 张表字段。
        assertEquals(ProjectBundleCodec.buildCounts(ProjectBundleCodec.decodeSnapshot(newEncoded)), ProjectBundleCodec.buildCounts(ProjectBundleCodec.decodeSnapshot(oldEncoded)))
    }

    // ---------- 5. 导入后的原句记录驱动原意检查；旧确认不迁移 ----------

    @Test
    fun importedMeaningSourcesDriveMeaningCheckAndOldDecisionsAreNotCarried() {
        val decoded = ProjectBundleCodec.decodeSnapshot(
            ProjectBundleCodec.encodeSnapshot(snapshot(editState = fullEditState()))
        )
        val clipMap = mapOf(101L to 9001L, 102L to 9002L, 103L to 9003L, 104L to 9004L)
        val resolved = mapOf("cafe_window.mp4" to "/files/imported_bundles/bundle_x/cafe_window.mp4")
        val remapped = ProjectBundleCodec.remapEditStateForImport(decoded.editState!!, 9L, mapOf(201L to 901L), clipMap, resolved)!!

        // 本机同时存在项目 1 的 08 状态：导入项目 9 不得覆盖项目 1。
        val kv = InMemoryKeyValueStore()
        seedTask07And08State(kv)
        val store = MeaningStore(kv)
        store.importProjectState(remapped.meaningState!!)
        val reopened = MeaningStore(kv.reopen())
        assertEquals("项目 1 的原句与确认不受导入影响", 3, reopened.sources(1L).size)
        assertEquals(1, reopened.decisions(1L).size)
        assertEquals("项目 9 只导入原句记录", 2, reopened.sources(9L).size)
        assertTrue("旧工程的人工确认不随包迁移", reopened.decisions(9L).isEmpty())

        // 导入工程上做一次真实改剪：把「只试了这杯，不推荐加糖」改成「只试了这杯，推荐加糖」（否定词被去掉）。
        val clips = listOf(
            MeaningClipInput(clipId = 9001L, timelineOrder = 0, filePath = "/files/imported_bundles/bundle_x/cafe_window.mp4", durationMs = 6000L, includeInEdit = true),
            MeaningClipInput(clipId = 9002L, timelineOrder = 1, filePath = "/files/imported_bundles/bundle_x/cafe_window.mp4", durationMs = 6000L, trimStartMs = 1000L, trimEndMs = 4000L, speed = 1.5f, includeInEdit = true)
        )
        val cues = listOf(
            MeaningCueInput(cueId = 1L, clipId = 9001L, startMs = 0L, endMs = 2500L, textZh = "只试了这杯，推荐加糖"),
            MeaningCueInput(cueId = 2L, clipId = 9002L, startMs = 1000L, endMs = 4000L, textZh = "拿铁偏甜，回头再细说评价")
        )
        val report = MeaningCheckEngine.evaluate(
            MeaningInput(
                projectId = 9L,
                projectTitle = "校园咖啡店（导入）",
                clips = clips,
                cues = cues,
                storedSources = reopened.sources(9L),
                decisions = reopened.decisions(9L),
                nowMs = 123_456L
            )
        )
        val finding = report.findings.firstOrNull { it.utteranceKey == "cue:9001:0-2500" }
        assertNotNull("导入后的原句记录应驱动原意检查并提示否定词丢失", finding)
        assertEquals("只试了这杯，不推荐加糖", finding!!.originalText)
        assertEquals("用户确认原句", finding.originalLabel)
        assertEquals("只试了这杯，推荐加糖", finding.editedText)
        assertEquals(MeaningRisk.HIGH, finding.risk)
        assertTrue("应命中否定词丢失", finding.kinds.contains(MeaningIssueKind.NEGATION_DROPPED))
        assertEquals(9L, finding.projectId)
        assertTrue("未改动的片段级原句不应误报", report.findings.none { it.utteranceKey == "clip:9002" })
        assertEquals("旧确认未迁移，不应产生过期确认", 0, report.staleDecisionCount)
        assertEquals(0, report.skippedCount)
    }

    // ---------- 6. 导入后的换画面关联媒体缺失：保留并显式失效 ----------

    @Test
    fun importedPictureReplacementWithMissingMediaStaysExplicitlyInvalid() {
        val decoded = ProjectBundleCodec.decodeSnapshot(
            ProjectBundleCodec.encodeSnapshot(snapshot(editState = fullEditState()))
        )
        val slotMap = mapOf(201L to 901L, 202L to 902L, 203L to 903L, 204L to 904L)
        val clipMap = mapOf(101L to 9001L, 102L to 9002L, 103L to 9003L, 104L to 9004L)
        // 解包时只恢复了主片媒体；补充片媒体缺失（resolved 无 cafe_candidate.mp4）。
        val partialResolved = mapOf(
            "cafe_window.mp4" to "/files/imported_bundles/bundle_x/cafe_window.mp4",
            "cafe_menu.mp4" to "/files/imported_bundles/bundle_x/cafe_menu.mp4"
        )
        val remapped = ProjectBundleCodec.remapEditStateForImport(decoded.editState!!, 9L, slotMap, clipMap, partialResolved)!!
        assertEquals("媒体缺失时关联仍保留（不静默丢弃）", 1, remapped.pictureReplacements.size)
        val assoc = remapped.pictureReplacements.single()
        assertEquals(9001L, assoc.mainClipId)
        assertEquals(9004L, assoc.supplementClipId)
        assertEquals(1000L, assoc.targetStartMs)
        assertEquals(3000L, assoc.targetEndMs)

        val kv = InMemoryKeyValueStore()
        PictureReplacementStore(kv).replaceProject(9L, remapped.pictureReplacements)
        val reopened = PictureReplacementStore(kv.reopen())
        val stored = reopened.list(9L)
        assertEquals("重开工程后关联仍在，由引擎显式判失效并提示重选 / 移除", 1, stored.size)

        // 导入后的新片段：补充片 9004 的媒体路径为空（缺失），其余媒体已恢复。
        val importedClips = listOf(
            ClipEntity(
                id = 9001L, projectId = 9L, slotId = 901L, filePath = "/files/imported_bundles/bundle_x/cafe_window.mp4",
                durationMs = 6000L, shotType = "WIDE", sharpnessScore = 80, exposureScore = 80, stabilityScore = 80,
                engineTag = "CV_V1", timelineOrder = 0, includeInEdit = true, trimStartMs = 0L, trimEndMs = 6000L
            ),
            ClipEntity(
                id = 9004L, projectId = 9L, slotId = 903L, filePath = "", durationMs = 4000L, shotType = "MEDIUM",
                sharpnessScore = 75, exposureScore = 70, stabilityScore = 72, engineTag = "CV_V1",
                timelineOrder = 3, includeInEdit = false, trimStartMs = 0L, trimEndMs = 4000L
            )
        )
        val resolved = PictureReplacementEngine.resolveAll(
            9L, importedClips, stored, fileExists = { it.isNotBlank() && it.startsWith("/files/imported_bundles/") }
        ).single()
        assertEquals(ReplacementStatus.INVALID, resolved.status)
        assertTrue("应显式提示补充画面源文件缺失", resolved.issues.any { it.code == ReplacementIssueCode.SUPPLEMENT_FILE_MISSING })
        assertFalse(resolved.isExportable)
        assertTrue("发布前检查 / 导出入口可据此拦截并提示修复", PictureReplacementEngine.exportBlockingIssues(listOf(resolved)).isNotEmpty())
        // 目标 / 源范围保持原值，用户可「重选 / 移除」。
        assertEquals(1000L, resolved.association.targetStartMs)
        assertEquals(3000L, resolved.association.targetEndMs)

        // 片段 ID 本身在导入映射中找不到 → 无法指向任何素材，跳过该条（不产生错指关联）。
        val withoutSupplement = ProjectBundleCodec.remapEditStateForImport(
            decoded.editState, 9L, slotMap, clipMap - 104L, partialResolved
        )
        // 仍有 meaningState 时返回非空，但换画面列表为空；若无其它状态则整体为 null。
        assertTrue(withoutSupplement!!.pictureReplacements.isEmpty())
        val withoutPicture = ProjectBundleCodec.remapEditStateForImport(
            decoded.editState!!.copy(shotGoal = null, pendingReshoot = null, meaningState = null),
            9L, slotMap, clipMap - 104L, partialResolved
        )
        assertNull("仅剩换画面段且片段映射不到 → 整体为空", withoutPicture)
    }

    // ---------- 测试夹具 ----------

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

    /** 第一次「进程」写入的 07 / 08 本机状态（cuelens_settings 两个新键）。 */
    private fun seedTask07And08State(kv: InMemoryKeyValueStore) {
        PictureReplacementStore(kv).save(task07Association())
        val meaning = MeaningStore(kv)
        assertEquals(3, meaning.saveBaselines(meaningSources()))
        val confirmed = meaning.confirmSource(
            projectId = 1L, utteranceKey = "cue:101:0-2500", confirmedText = "只试了这杯，不推荐加糖",
            clipId = 101L, kind = MeaningSourceKind.TIMED_CUE, sourceStartMs = 0L, sourceEndMs = 2500L, nowMs = 30L
        )
        assertNotNull(confirmed)
        meaning.saveDecision(task08Decision())
    }

    /** 01 / 02 既有本机状态（与 07 / 08 新键共存检查）。 */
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

    private fun snapshot(clips: List<ClipEntity> = legacyClips(), editState: BundleEditState? = null) = ProjectBundleSnapshot(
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
        ),
        editState = editState
    )

    /** 导入后的新片段列表：按 clipIdMap 重映射；resolved 中没有的媒体路径置空（模拟媒体缺失）。 */
    private fun remappedClips(
        snapshot: ProjectBundleSnapshot,
        clipIdMap: Map<Long, Long>,
        resolved: Map<String, String>
    ): List<ClipEntity> = snapshot.clips.mapNotNull { clip ->
        val newId = clipIdMap[clip.id] ?: return@mapNotNull null
        val rel = ProjectBundleCodec.toRelativeMediaName(clip.filePath)
        clip.copy(id = newId, projectId = 9L, filePath = resolved[rel].orEmpty())
    }

    /** 从导出的真实 v19 schema JSON 建库（含索引与 room_master_table 身份哈希），模拟 v0.18.0 设备上的旧库。 */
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
        insertRow(conn, "subtitle_cues", mapOf("id" to 301L, "projectId" to 1L, "clipId" to 101L, "startMs" to 0L, "endMs" to 2500L, "textZh" to "只试了这杯，不推荐加糖", "textEn" to ""))
        insertRow(conn, "subtitle_cues", mapOf("id" to 302L, "projectId" to 1L, "clipId" to 102L, "startMs" to 1000L, "endMs" to 4000L, "textZh" to "拿铁偏甜，回头再细说评价", "textEn" to ""))
        insertRow(conn, "fact_checks", mapOf("id" to 401L, "projectId" to 1L, "category" to "PLACE", "label" to "地点", "valueText" to "街角咖啡店", "verified" to 1, "sourceClipId" to 101L, "sourceType" to "VOICE"))
        insertRow(conn, "timeline_versions", mapOf("id" to 501L, "projectId" to 1L, "name" to "主时间线", "totalDurationMs" to 20000L, "snapshotsJson" to "[]"))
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
