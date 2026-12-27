package com.cuelens.app

import com.cuelens.app.bundle.BundleEditState
import com.cuelens.app.bundle.BundleManifest
import com.cuelens.app.bundle.BundlePendingReshoot
import com.cuelens.app.bundle.ProjectBundleCodec
import com.cuelens.app.bundle.ProjectBundleSnapshot
import com.cuelens.app.camera.MotionIntent
import com.cuelens.app.camera.StableBasis
import com.cuelens.app.camera.StableRangeCandidate
import com.cuelens.app.camera.StableRangeEvidence
import com.cuelens.app.camera.StableRangeInsufficient
import com.cuelens.app.camera.StableRangeSemantics
import com.cuelens.app.camera.StableRangeStore
import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.FactCheckEntity
import com.cuelens.app.data.InMemoryKeyValueStore
import com.cuelens.app.data.ProjectEntity
import com.cuelens.app.quote.QuoteAssociationStore
import com.cuelens.app.data.RemedyStore
import com.cuelens.app.data.ShotGoalStore
import com.cuelens.app.data.ShotSlotEntity
import com.cuelens.app.data.SubtitleCueEntity
import com.cuelens.app.data.TimelineVersionEntity
import com.cuelens.app.model.ConfirmedPurpose
import com.cuelens.app.model.ConfirmedTarget
import com.cuelens.app.model.DismissedCandidate
import com.cuelens.app.model.NarrativePurpose
import com.cuelens.app.model.ShotGoalProjectState
import com.cuelens.app.model.ShotType
import com.cuelens.app.quote.QuotePictureAssociation
import com.cuelens.app.quote.QuoteReshootContext
import com.cuelens.app.quote.QuoteSemantics
import com.cuelens.app.remedy.DroppedAssertion
import com.cuelens.app.remedy.GapRemedyRecord
import com.cuelens.app.remedy.LeaveRemedyState
import com.cuelens.app.remedy.PendingRemedyShoot
import com.cuelens.app.remedy.RemedyAction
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
 * 任务卡 11（v0.18.0 集成发布）· 旧工程升级、Room v19 兼容与工程包往返回归。
 *
 * 覆盖任务卡 04 / 05 / 06 合入后的集成风险点：
 * 1. 版本元数据在 v0.18.0 集成时为 25 / 0.18.0（v0.19.0 集成同步递增为 26 / 0.19.0，见 `V0190IntegrationUpgradeTest`）；
 *    Room 仍为 v19（无新表 / 列 / 迁移），工程包 `FORMAT_VERSION = 1` 不变；
 * 2. v0.17.1 设备上的旧库（真实 v19 schema）与 cuelens_settings 新键（编辑保护 / 分镜确认 / 04 关联 /
 *    05 稳定区间 / 06 补救状态）在升级重启后完整保留（不丢数据、不触发迁移）；
 * 3. 任务卡 06 新增 DAO 查询 `deleteUnverifiedFactChecks` 在真实 v19 旧库上只删「本项目 + 已勾选 + 未核对」事实；
 * 4. v0.17.1 旧工程包（待补拍任务无 `quote`）仍可导入；v0.18.0 新包携带 04 的 `quote` 句子定位并在导入时
 *    按新 ID 重映射；重复导入隔离；来源片段缺失时安全降级；
 * 5. 04 关联 / 05 稳定区间 / 06 补救状态只存本机（不随工程包），按项目隔离，导入新工程不覆盖既有本地状态。
 */
class V0180IntegrationUpgradeTest {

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
    fun versionMetadataIsV0180AndRoomStaysAtV19() {
        val gradle = repoFile("build.gradle.kts").readText(Charsets.UTF_8)
        // v0.18.0 集成时为 25 / 0.18.0；v0.19.0 集成（11b）统一递增为 26 / 0.19.0；v0.20.0 集成（11c）统一递增为
        // 27 / 0.20.0；S06 候选冻结（v0.21.0）统一递增为 28 / 0.21.0；D-01/D-02/D-03 修复后重新冻结
        // （v0.21.1）统一递增为 29 / 0.21.1；P08 候选集成（v0.22.0）统一递增为 30 / 0.22.0；
        // P08-r2 集成（FIX1 + FIX2）统一递增为 31 / 0.22.1；R 系列集成（R11–R15 + R17 + R18 + R19）
        // 统一递增为 32 / 0.23.0，本断言随集成版本同步，
        // 04–06 的 Room v19 基线 / 工程包格式 / 禁止联网依赖断言保持不变。
        assertTrue("v0.23.0 集成应统一 versionCode = 32", gradle.contains("versionCode = 32"))
        assertTrue("v0.23.0 集成应统一 versionName = 0.23.0", gradle.contains("versionName = \"0.23.0\""))
        assertFalse("不得残留旧版本号 0.22.1", gradle.contains("versionName = \"0.22.1\""))
        assertFalse("不得残留旧版本号 0.22.0", gradle.contains("versionName = \"0.22.0\""))
        assertFalse("不得残留旧版本号 0.21.1", gradle.contains("versionName = \"0.21.1\""))
        assertFalse("versionCode 不得仍为 31", gradle.contains("versionCode = 31"))
        assertFalse("versionCode 不得仍为 30", gradle.contains("versionCode = 30"))
        assertFalse("versionCode 不得仍为 29", gradle.contains("versionCode = 29"))
        assertFalse("不得残留旧版本号 0.17.1", gradle.contains("versionName = \"0.17.1\""))
        assertFalse("不得残留旧版本号 0.18.0", gradle.contains("versionName = \"0.18.0\""))
        assertFalse("不得残留旧版本号 0.19.0", gradle.contains("versionName = \"0.19.0\""))
        assertFalse("不得残留旧版本号 0.20.0", gradle.contains("versionName = \"0.20.0\""))
        assertFalse("不得残留旧版本号 0.21.0", gradle.contains("versionName = \"0.21.0\""))

        val database = schema().getJSONObject("database")
        assertEquals("任务卡 04–06 未改 Room schema：仍为 19（零迁移）", 19, database.getInt("version"))
        assertEquals("v19 identityHash 不得变化", "7d05d9ba6dfa9885906a14df245fb17c", database.getString("identityHash"))
        val entities = database.getJSONArray("entities")
        val tables = (0 until entities.length()).map { entities.getJSONObject(it).getString("tableName") }.toSet()
        assertEquals(
            "v19 基线 9 张表，不得新增 / 删除（04–06 的新状态全部落在 cuelens_settings 与既有片段列上）",
            setOf(
                "projects", "shot_slots", "clips", "fact_checks", "motion_overlays",
                "sfx_events", "telemetry_records", "subtitle_cues", "timeline_versions"
            ),
            tables
        )

        val dbSource = repoFile("src/main/java/com/cuelens/app/data/CueDatabase.kt").readText(Charsets.UTF_8)
        assertTrue("CueDatabase 版本声明应保持 19", dbSource.contains("version = 19"))
        assertFalse("不应出现 19→20 迁移（04–06 零 schema 变更）", dbSource.contains("MIGRATION_19_20"))
        assertFalse("不应为 19 配置 destructive 回退", dbSource.contains("fallbackToDestructiveMigrationFrom(19"))

        assertEquals("工程包格式版本保持 1", 1, ProjectBundleCodec.FORMAT_VERSION)
        val manifest = BundleManifest(exportedAtMs = 1L, projectTitle = "t", dataSha256 = "x", counts = ProjectBundleCodec.buildCounts(legacySnapshot()))
        assertEquals("v0.18.0 工程包 manifest.dbSchemaVersion 仍写 19", 19, manifest.dbSchemaVersion)
        // 不新增联网 / 定位依赖（保持离线主流程）。
        listOf("okhttp", "retrofit", "ktor", "volley", "play-services-location").forEach { dep ->
            assertFalse("不应新增联网 / 定位依赖 $dep", gradle.contains(dep))
        }
    }

    // ---------- 2. 任务卡 06 新增 DAO SQL 在真实 v19 旧库上执行 ----------

    @Test
    fun task06DeleteUnverifiedFactChecksSqlRunsOnLegacyV19Database() {
        val daoSource = repoFile("src/main/java/com/cuelens/app/data/CueDatabase.kt").readText(Charsets.UTF_8)
        val queries = Regex("""@Query\("([^"]+)"\)\s*suspend fun (\w+)""")
            .findAll(daoSource)
            .associate { it.groupValues[2] to it.groupValues[1] }
        val sql = queries["deleteUnverifiedFactChecks"]
        assertNotNull("CueDatabase.kt 缺少任务卡 06 的 deleteUnverifiedFactChecks 查询", sql)

        withLegacyDatabase { conn ->
            // 旧库原有 401/402/403（见 seedLegacyProject）；再追加形态不同的待核对事实：
            // 604 在项目 2、605 在项目 1 但未勾选。
            insertRow(conn, "fact_checks", mapOf("id" to 604L, "projectId" to 2L, "category" to "OTHER", "label" to "他项目断言", "valueText" to "保留", "verified" to 0, "sourceClipId" to 101L, "sourceType" to "VOICE"))
            insertRow(conn, "fact_checks", mapOf("id" to 605L, "projectId" to 1L, "category" to "OTHER", "label" to "未勾选断言", "valueText" to "保留", "verified" to 0, "sourceClipId" to 103L, "sourceType" to "VOICE"))

            // 勾选 401（已核对）/ 402（待核对）/ 403（已核对 MANUAL）/ 604（别的项目）：只应删除 402。
            assertEquals(1, bindNamed(conn, sql!!, mapOf("projectId" to 1L, "factIds" to listOf(401L, 402L, 403L, 604L))))
            assertNull("待核对的 402 应被删除", row(conn, "fact_checks", 402L)["id"])
            assertEquals("已核对事实不得被删除", 1, row(conn, "fact_checks", 401L)["verified"])
            assertEquals("人工修正的已核对事实不得被删除", "MANUAL", row(conn, "fact_checks", 403L)["sourceType"])
            assertEquals("其它项目的待核对事实不得被删除", 0, row(conn, "fact_checks", 604L)["verified"])
            assertEquals("未勾选的待核对事实不得被删除", 0, row(conn, "fact_checks", 605L)["verified"])
            // 再次执行同一集合（幂等）：已删 402 后影响 0 行。
            assertEquals(0, bindNamed(conn, sql, mapOf("projectId" to 1L, "factIds" to listOf(402L))))
            // 正确项目 + 未勾选 605：仅删 605。
            assertEquals(1, bindNamed(conn, sql, mapOf("projectId" to 1L, "factIds" to listOf(605L))))
            // 剩余：401（已核对）、403（已核对 MANUAL）、604（其它项目待核对）。
            assertEquals(3, countRows(conn, "fact_checks"))
            // 旧库其余表不受影响。
            assertEquals(5, countRows(conn, "clips"))
            assertEquals(3, countRows(conn, "subtitle_cues"))
        }
    }

    // ---------- 3. 旧工程 + 01–06 本机状态在升级重启后保留 ----------

    @Test
    fun v0171ProjectAndAllSettingsKeysSurviveRestartWithoutMigration() {
        val dbFile = File.createTempFile("cuelens_v19_v0180_upgrade_", ".db").apply { deleteOnExit() }
        // 第一次「进程」：v0.17.1 设备上的旧库 + cuelens_settings（含 04/05/06 新键）。
        val disk = InMemoryKeyValueStore()
        openV19Database(dbFile).use { conn -> seedLegacyProject(conn) }
        seedSettings(disk)

        // 第二次「进程」：升级安装后重新打开同一数据库与同一份 SharedPreferences。
        openV19Database(dbFile).use { conn ->
            val version = conn.createStatement().use { st -> st.executeQuery("PRAGMA user_version").use { rs -> rs.next(); rs.getInt(1) } }
            assertEquals(19, version)
            val integrity = conn.createStatement().use { st -> st.executeQuery("PRAGMA integrity_check").use { rs -> rs.next(); rs.getString(1) } }
            assertEquals("ok", integrity)
            assertEquals("校园咖啡店（旧工程）", row(conn, "projects", 1L)["title"])
            assertEquals(5, countRows(conn, "clips"))
            assertEquals(3, countRows(conn, "subtitle_cues"))
            assertEquals(3, countRows(conn, "fact_checks"))
            assertEquals(1, row(conn, "clips", 101L)["userLocked"])
            assertEquals(LEGACY_MASK, row(conn, "clips", 101L)["manualRedactRegionsJson"])
            assertEquals(0, row(conn, "clips", 104L)["includeInEdit"])
        }

        val reopened = disk.reopen()
        val goal = ShotGoalStore(reopened).get(1L)
        assertEquals(1, goal.targets.size)
        assertEquals(201L, goal.targets.single().slotId)
        assertEquals(1, goal.purposes.size)
        assertEquals(1, goal.dismissed.size)

        val pending = PendingReshootStore(reopened).find(1L)
        assertNotNull("v0.17.1 待补拍任务不得丢失", pending)
        assertEquals("reshoot-task-9", pending!!.taskId)
        assertEquals(104L, pending.candidateClipId)
        assertEquals(ReshootInsertSlot.AfterClip(102L), pending.insertSlot)
        assertNotNull("任务卡 04：待补拍任务携带的句子定位信息应保留", pending.quote)
        assertEquals("窗边挺适合自习，但我坐的那排没看到插座", pending.quote!!.quoteText)
        assertEquals(101L, pending.quote!!.quoteClipId)

        val associations = QuoteAssociationStore(reopened).list(1L)
        assertEquals("任务卡 04：原话—候选关联应保留", 1, associations.size)
        assertEquals(106L, associations.single().insertedClipId)
        assertEquals(QuoteSemantics.INSERT_AFTER_QUOTE, associations.single().semantics)
        assertEquals(QuoteSemantics.VERSION, associations.single().semanticsVersion)
        assertTrue("任务卡 04：关联按项目隔离", QuoteAssociationStore(reopened).list(2L).isEmpty())

        val stable = StableRangeStore(reopened).find(LEGACY_CANDIDATE)
        assertNotNull("任务卡 05：稳定区间证据应保留", stable)
        assertEquals(4000L, stable!!.durationMs)
        assertEquals(1200L, stable.evidence!!.candidates.single().startMs)
        assertEquals(3600L, stable.evidence!!.candidates.single().endMs)

        val remedy = RemedyStore(reopened).get(1L)
        assertEquals("任务卡 06：已离开现场状态应保留", 1700000000000L, remedy.leftSceneAtMs ?: -1L)
        assertEquals("remedy-task-9", remedy.pendingShoot!!.taskId)
        assertEquals(104L, remedy.pendingShoot!!.candidateClipId)
        assertEquals(2, remedy.records.size)
        assertEquals(RemedyAction.USE_EXISTING, remedy.records.first { it.slotId == 203L }.action)
        assertEquals(1700000000001L, remedy.records.first { it.slotId == 203L }.confirmedAtMs ?: -1L)
        assertNull("未确认的跳过不得写入 confirmedAtMs", remedy.records.first { it.slotId == 204L }.confirmedAtMs)
        assertEquals(1, remedy.droppedAssertions.size)
        assertEquals(listOf(402L), remedy.droppedAssertions.single().factIds)
        assertEquals("remedy-v1#g:203:MISSING:NONE:104", remedy.promptFingerprint)
        assertTrue("任务卡 06：补救状态按项目隔离", RemedyStore(reopened).get(2L).isEmpty())

        // 既有 01/02 键未被 04–06 改写。
        assertNotNull(reopened.getString("edit_protect_fences_v1"))
        assertNotNull(reopened.getString("edit_protect_capture_journal_v1"))
    }

    // ---------- 4. v0.17.1 旧工程包（无 quote）仍可导入 ----------

    @Test
    fun legacyV0171BundleWithoutQuoteStillImportsAndRemaps() {
        val oldPending = BundlePendingReshoot(
            taskId = "reshoot-task-9", slotId = 203L, title = "补拍插座", shotType = ShotType.MEDIUM.name,
            guidance = "拍插座", previousId = 101L, nextId = 103L, replaceId = 103L,
            insertSlot = ReshootInsertSlot.AfterClip(102L), candidateClipId = 104L,
            candidateFilePathRel = LEGACY_CANDIDATE, createdAtMs = 100L, updatedAtMs = 200L
        )
        val encoded = ProjectBundleCodec.encodeSnapshot(legacySnapshot().copy(editState = BundleEditState(pendingReshoot = oldPending)))
        assertTrue("v0.17.1 工程包应写入 editStateV1", encoded.contains(ProjectBundleCodec.EDIT_STATE_ENTRY))
        assertFalse("不得泄漏本机绝对路径", encoded.contains("/data/user/0/"))
        // 旧包没有 04 的 quote 键（写为 null）：旧客户端 / 新客户端都可解码。
        val editStateJson = JSONObject(encoded).optJSONObject(ProjectBundleCodec.EDIT_STATE_ENTRY)
            ?: error("缺少 editStateV1；encoded=$encoded")
        val pendingJson = editStateJson.optJSONObject("pendingReshoot")
            ?: error("缺少 pendingReshoot；keys=${editStateJson.keys().asSequence().toList()}；editState=$editStateJson")
        assertTrue("旧包形态的 quote 为 null，不产生新字段语义", pendingJson.isNull("quote"))

        val decoded = ProjectBundleCodec.decodeSnapshot(encoded)
        assertNull("旧包待补拍任务没有句子定位 → quote = null", decoded.editState!!.pendingReshoot!!.quote)

        // 旧客户端读取：去掉未知键后 8 张表仍可导入。
        val root = JSONObject(encoded).apply { remove(ProjectBundleCodec.EDIT_STATE_ENTRY) }
        val oldClientView = ProjectBundleCodec.decodeSnapshot(root.toString())
        assertNull(oldClientView.editState)
        assertEquals(decoded.clips.size, oldClientView.clips.size)
        assertEquals(decoded.factChecks.size, oldClientView.factChecks.size)
        assertEquals(decoded.subtitleCues.size, oldClientView.subtitleCues.size)

        // 新客户端导入：quote 仍为 null，待补拍任务按新 ID / 新媒体路径重映射。
        val remapped = ProjectBundleCodec.remapEditStateForImport(
            editState = decoded.editState,
            newProjectId = 9L,
            slotIdMap = mapOf(201L to 901L, 202L to 902L, 203L to 903L, 204L to 904L),
            clipIdMap = mapOf(101L to 9001L, 102L to 9002L, 103L to 9003L, 104L to 9004L, 105L to 9005L),
            resolvedPathByRelName = mapOf("cafe_candidate.mp4" to "/files/imported_bundles/bundle_x/cafe_candidate.mp4")
        )!!
        val newPending = remapped.pendingReshoot!!
        assertEquals(9L, newPending.projectId)
        assertEquals(903L, newPending.slotId)
        assertEquals(9004L, newPending.candidateClipId)
        assertEquals(9003L, newPending.replaceId)
        assertEquals(ReshootInsertSlot.AfterClip(9002L), newPending.insertSlot)
        assertEquals("/files/imported_bundles/bundle_x/cafe_candidate.mp4", newPending.candidateFilePath)
        assertNull(newPending.quote)
    }

    // ---------- 5. v0.18.0 工程包携带 04 的 quote 并重映射 ----------

    @Test
    fun v0180BundleCarriesQuoteContextAndRemapsIdsSafely() {
        val quote = QuoteReshootContext(
            quoteKey = "cue:301", quoteClipId = 101L, quoteCueId = 301L, quoteKind = "TIMED_CUE",
            quoteSourceStartMs = 0L, quoteSourceEndMs = 2500L, quoteText = "窗边挺适合自习",
            quoteTimelineStartMs = 0L, quoteTimelineEndMs = 2500L, anchorKind = "SENTENCE_END",
            anchorClipId = 101L, splitSourceMs = 2500L, keywords = "窗边 自习", subject = "窗边 自习"
        )
        val pending = BundlePendingReshoot(
            taskId = "reshoot-quote-1", slotId = 203L, title = "补拍 · 窗边 自习", shotType = ShotType.CLOSE_UP.name,
            guidance = "拍窗边", previousId = 101L, nextId = 103L, replaceId = null,
            insertSlot = ReshootInsertSlot.AfterClip(101L), candidateClipId = 104L,
            candidateFilePathRel = LEGACY_CANDIDATE, createdAtMs = 100L, updatedAtMs = 200L, quote = quote
        )
        val encoded = ProjectBundleCodec.encodeSnapshot(legacySnapshot().copy(editState = BundleEditState(pendingReshoot = pending)))
        assertFalse("quote 内的路径 / 文本不得泄漏本机绝对路径", encoded.contains("/data/user/0/"))
        assertTrue("包内应携带 04 的句子定位信息", encoded.contains("窗边挺适合自习"))

        val decoded = ProjectBundleCodec.decodeSnapshot(encoded)
        val decodedQuote = decoded.editState!!.pendingReshoot!!.quote!!
        assertEquals("cue:301", decodedQuote.quoteKey)
        assertEquals("窗边挺适合自习", decodedQuote.quoteText)
        assertEquals(301L, decodedQuote.quoteCueId)
        assertEquals("SENTENCE_END", decodedQuote.anchorKind)
        assertEquals(2500L, decodedQuote.splitSourceMs)

        val slotMap = mapOf(201L to 901L, 202L to 902L, 203L to 903L, 204L to 904L)
        val clipMap = mapOf(101L to 9001L, 102L to 9002L, 103L to 9003L, 104L to 9004L, 105L to 9005L)
        val resolved = mapOf("cafe_candidate.mp4" to "/files/imported_bundles/bundle_x/cafe_candidate.mp4")

        // 正常导入：原话片段 101 → 9001；字幕 ID 已变 → 置空；句尾锚点改为「原话片段之后」，分割点置空。
        val remapped = ProjectBundleCodec.remapEditStateForImport(decoded.editState, 9L, slotMap, clipMap, resolved)!!
        val rq = remapped.pendingReshoot!!.quote!!
        assertEquals(9001L, rq.quoteClipId)
        assertNull("字幕 ID 会随导入重映射，旧 cueId 不得保留", rq.quoteCueId)
        assertEquals("AFTER_CLIP", rq.anchorKind)
        assertEquals(9001L, rq.anchorClipId)
        assertNull("分割点按旧源媒体时间，导入后必须由用户重新确认", rq.splitSourceMs)
        assertEquals("窗边挺适合自习", rq.quoteText)
        assertEquals("窗边 自习", rq.keywords)
        assertEquals("窗边 自习", rq.subject)
        assertEquals(9001L, (remapped.pendingReshoot!!.insertSlot as ReshootInsertSlot.AfterClip).clipId)
        assertEquals(9004L, remapped.pendingReshoot!!.candidateClipId)

        // 来源片段在导入映射中缺失：丢弃 quote 上下文，待补拍任务本身仍保留（不丢失待办）。
        val withoutSource = ProjectBundleCodec.remapEditStateForImport(
            decoded.editState, 9L, slotMap, clipMap - 101L, resolved
        )!!
        assertNull("来源片段缺失时安全丢弃句子定位", withoutSource.pendingReshoot!!.quote)
        assertEquals(9004L, withoutSource.pendingReshoot!!.candidateClipId)

        // 候选媒体缺失：整条待补拍任务丢弃（与 v0.17.1 口径一致）。
        val withoutCandidate = ProjectBundleCodec.remapEditStateForImport(decoded.editState, 9L, slotMap, clipMap, emptyMap())
        assertNull(withoutCandidate?.pendingReshoot)

        // 重复导入：同一包导入为两个新工程，待补拍与 quote 各自映射，互不串扰。
        val kv = InMemoryKeyValueStore()
        val pendingStore = PendingReshootStore(kv)
        PendingReshootStore(kv).save(ProjectBundleCodec.remapEditStateForImport(decoded.editState, 77L, slotMap, clipMap, resolved)!!.pendingReshoot!!)
        PendingReshootStore(kv).save(ProjectBundleCodec.remapEditStateForImport(decoded.editState, 78L, slotMap, clipMap, resolved)!!.pendingReshoot!!)
        val reopened = PendingReshootStore(kv.reopen())
        assertEquals(9001L, reopened.find(77L)!!.quote!!.quoteClipId)
        assertEquals(78L, reopened.find(78L)!!.projectId)
        assertEquals(9001L, reopened.find(78L)!!.quote!!.quoteClipId)
        assertEquals(listOf(77L, 78L), reopened.all().map { it.projectId }.sorted())
    }

    // ---------- 6. 04/05/06 本机状态不随包、按项目隔离、导入不覆盖 ----------

    @Test
    fun localOnlyStatesStayOutOfBundleAndDoNotLeakAcrossProjectsOrImports() {
        // 先在本机准备项目 1 的 04/05/06 状态（v0.17.1 升级后的形态）。
        val disk = InMemoryKeyValueStore()
        seedSettings(disk)

        // 导出时不携带这些本机状态：包 JSON 不应出现它们的键名或内容。
        val encoded = ProjectBundleCodec.encodeSnapshot(
            legacySnapshot().copy(
                editState = BundleEditState(
                    shotGoal = ShotGoalProjectState(
                        targets = listOf(ConfirmedTarget(id = "t1", projectId = 1L, sourceKey = LEGACY_WINDOW, startMs = 0L, endMs = 6000L, slotId = 201L))
                    ),
                    pendingReshoot = null
                )
            )
        )
        listOf(
            "stable_ranges_v1", "shot_remedy_project_", "quote_picture_associations_v1",
            "edit_protect_", "shot_goal_project_"
        ).forEach { key ->
            assertFalse("工程包不得携带本机状态键 $key", encoded.contains(key))
        }
        assertFalse("工程包不得携带补救口述 / 删断言文本", encoded.contains("拿铁偏甜"))

        // 导入为项目 77：只写入 editStateV1 的 shotGoal / pendingReshoot，不触碰既有项目 1 的本机状态。
        val decoded = ProjectBundleCodec.decodeSnapshot(encoded)
        val slotMap = decoded.slots.mapIndexed { i, s -> s.id to 7700L + i + 1 }.toMap()
        val clipMap = decoded.clips.mapIndexed { i, c -> c.id to 7000L + i + 1 }.toMap()
        val resolved = decoded.clips.mapNotNull { c ->
            val rel = ProjectBundleCodec.toRelativeMediaName(c.filePath)
            if (rel.isBlank()) null else rel to "/files/imported_bundles/bundle_1/$rel"
        }.toMap()
        val remapped = ProjectBundleCodec.remapEditStateForImport(decoded.editState, 77L, slotMap, clipMap, resolved)!!
        remapped.shotGoal?.let { ShotGoalStore(disk).save(77L, it) }
        remapped.pendingReshoot?.let { PendingReshootStore(disk).save(it) }

        val reopened = disk.reopen()
        // 项目 1：本机状态原封不动。
        assertEquals(1, QuoteAssociationStore(reopened).list(1L).size)
        assertNotNull(StableRangeStore(reopened).find(LEGACY_CANDIDATE))
        assertEquals(1700000000000L, RemedyStore(reopened).get(1L).leftSceneAtMs ?: -1L)
        assertEquals("remedy-task-9", RemedyStore(reopened).get(1L).pendingShoot!!.taskId)
        // 项目 77：新导入工程没有旧项目的本机状态（降级为空；缺口由 02 / 06 引擎重新计算）。
        assertTrue(QuoteAssociationStore(reopened).list(77L).isEmpty())
        assertNull(StableRangeStore(reopened).find("/files/imported_bundles/bundle_1/cafe_candidate.mp4"))
        assertTrue(RemedyStore(reopened).get(77L).isEmpty())
        // 项目 77 的分镜确认已按新 ID 写入，且没有写入项目 1 的键。
        assertEquals(7701L, ShotGoalStore(reopened).get(77L).targets.single().slotId)
        assertEquals(201L, ShotGoalStore(reopened).get(1L).targets.single().slotId)
        // 项目 77 的 05 稳定区间 / 06 补救状态可独立写入与清除，不影响项目 1。
        val ev = stableEvidence()
        StableRangeStore(reopened).saveEvidence("/files/imported_bundles/bundle_1/cafe_candidate.mp4", ev, nowMs = 10L)
        RemedyStore(reopened).save(77L, LeaveRemedyState(77L, leftSceneAtMs = 5L, promptFingerprint = "remedy-v1#none"))
        RemedyStore(reopened).clearProject(77L)
        QuoteAssociationStore(reopened).clearProject(77L)
        assertTrue(RemedyStore(reopened).get(77L).isEmpty())
        assertEquals(1700000000000L, RemedyStore(reopened).get(1L).leftSceneAtMs ?: -1L)
        assertNotNull(StableRangeStore(reopened).find(LEGACY_CANDIDATE))
        assertEquals(1, QuoteAssociationStore(reopened).list(1L).size)
        // 05 的 160 条上限与 04 关联的清理互不影响；项目 1 关联在清除项目 77 后仍可读。
        assertEquals(1, QuoteAssociationStore(reopened).findByQuote(1L, "cue:301").size)
    }

    // ---------- 测试夹具 ----------

    private fun seedSettings(kv: InMemoryKeyValueStore) {
        // 任务卡 01/02 既有键（升级前已存在）。
        kv.putString("edit_protect_fences_v1", "{\"1\":3}")
        kv.putString("edit_protect_capture_journal_v1", "[]")
        ShotGoalStore(kv).save(
            1L,
            ShotGoalProjectState(
                targets = listOf(ConfirmedTarget(id = "t1", projectId = 1L, sourceKey = LEGACY_WINDOW, startMs = 0L, endMs = 6000L, slotId = 201L, confirmedAtMs = 10L)),
                purposes = listOf(ConfirmedPurpose(id = "p1", projectId = 1L, sourceKey = LEGACY_WINDOW, startMs = 0L, endMs = 6000L, purpose = NarrativePurpose.TALKING, confirmedAtMs = 12L)),
                dismissed = listOf(DismissedCandidate(sourceKey = LEGACY_MENU, startMs = 0L, endMs = 5000L, slotId = 202L))
            )
        )
        PendingReshootStore(kv).save(
            PendingReshootRecord(
                projectId = 1L, taskId = "reshoot-task-9", slotId = 203L, title = "补拍 · 窗边 自习", shotType = ShotType.MEDIUM.name,
                guidance = "拍插座", previousId = 101L, nextId = 103L, replaceId = null,
                insertSlot = ReshootInsertSlot.AfterClip(102L), candidateClipId = 104L,
                candidateFilePath = LEGACY_CANDIDATE, createdAtMs = 100L, updatedAtMs = 200L,
                quote = QuoteReshootContext(
                    quoteKey = "cue:301", quoteClipId = 101L, quoteCueId = 301L, quoteKind = "TIMED_CUE",
                    quoteSourceStartMs = 0L, quoteSourceEndMs = 2500L, quoteText = "窗边挺适合自习，但我坐的那排没看到插座",
                    quoteTimelineStartMs = 0L, quoteTimelineEndMs = 2500L, anchorKind = "SENTENCE_END",
                    anchorClipId = 101L, splitSourceMs = 2500L, keywords = "窗边 自习", subject = "窗边 自习"
                )
            )
        )
        QuoteAssociationStore(kv).save(
            QuotePictureAssociation(
                associationId = "q-1-106", projectId = 1L, insertedClipId = 106L, insertedRangeStartMs = 0L,
                insertedRangeEndMs = 4000L, insertedSpeed = 1f, durationIncrementMs = 4000L, quoteKey = "cue:301",
                quoteCueId = 301L, quoteClipId = 101L, quoteKind = "TIMED_CUE", quoteSourceStartMs = 0L,
                quoteSourceEndMs = 2500L, quoteTextZh = "窗边挺适合自习", quoteTextEn = "", quoteDisplayText = "窗边挺适合自习",
                quoteTimelineStartMs = 0L, quoteTimelineEndMs = 2500L, anchorKind = "SENTENCE_END", anchorClipId = 101L,
                splitSourceMs = 2500L, candidateSourceClipId = 101L, candidateFilePath = LEGACY_WINDOW,
                candidateRangeStartMs = 0L, candidateRangeEndMs = 4000L, candidateSpeed = 1f, matchSources = "VOICE_NOTE",
                queryKeywords = "窗边 自习", createdAtMs = 1700000000100L
            )
        )
        StableRangeStore(kv).saveEvidence(LEGACY_CANDIDATE, stableEvidence(), nowMs = 50L)
        RemedyStore(kv).save(
            1L,
            LeaveRemedyState(
                projectId = 1L, leftSceneAtMs = 1700000000000L,
                pendingShoot = PendingRemedyShoot(taskId = "remedy-task-9", slotId = 203L, title = "插座特写", startedAtMs = 100L, candidateClipId = 104L),
                records = listOf(
                    GapRemedyRecord(slotId = 203L, action = RemedyAction.USE_EXISTING, clipId = 104L, taskId = "remedy-task-9", confirmedAtMs = 1700000000001L, updatedAtMs = 1700000000001L),
                    GapRemedyRecord(slotId = 204L, action = RemedyAction.SKIP, updatedAtMs = 1700000000002L)
                ),
                droppedAssertions = listOf(DroppedAssertion(slotId = 204L, text = "这杯拿铁偏甜，回头再细说评价", factIds = listOf(402L), droppedAtMs = 1700000000003L)),
                promptFingerprint = "remedy-v1#g:203:MISSING:NONE:104"
            )
        )
    }

    private fun stableEvidence(): StableRangeEvidence = StableRangeEvidence(
        durationMs = 4000L, activeRecordingMs = 4000L, startDelayMs = 120L, calibrationScale = 1f,
        sampledFrames = 16, validSamples = 12, lowQualitySamples = 4, duplicateSamplesIgnored = 0,
        longGapsIgnored = 0, shotSwitches = 0, pauseCount = 0,
        candidates = listOf(
            StableRangeCandidate(
                startMs = 1200L, endMs = 3600L, validSamples = 10, steadySamples = 10, motionSamples = 0,
                basis = StableBasis.STEADY, dominantMotion = MotionIntent.STATIC, representativeFrameMs = 2400L,
                avgSharpness = 80, avgExposure = 82, avgStability = 88, qualityScore = 88
            )
        ),
        representativeFrameMs = 2400L, insufficient = StableRangeInsufficient.NONE, capturedAtMs = 40L
    )

    private fun legacySnapshot(): ProjectBundleSnapshot = ProjectBundleSnapshot(
        project = ProjectEntity(
            id = 1L, title = "校园咖啡店（旧工程）", templateName = "CUSTOM", userIntent = "窗边挺适合自习，但我坐的那排没看到插座",
            narrativeStyle = "GUIDE", bgmTrack = "CAFE_LOFI", colorLut = "ORIGINAL", blurPasserbyFaces = true,
            aspectRatio = "ORIGINAL", chaptersJson = "[{\"title\":\"窗边\"}]", factLedgerJson = "{\"version\":1}",
            activeVersionName = "主时间线", isDemoData = false
        ),
        slots = listOf(
            ShotSlotEntity(id = 201L, projectId = 1L, orderIndex = 0, title = "窗边全景", shotType = "WIDE", guidance = "稳住", isCompleted = true),
            ShotSlotEntity(id = 202L, projectId = 1L, orderIndex = 1, title = "菜单特写", shotType = "CLOSE_UP", guidance = "特写", isCompleted = true),
            ShotSlotEntity(id = 203L, projectId = 1L, orderIndex = 2, title = "插座中景", shotType = "MEDIUM", guidance = "补拍", isCompleted = false),
            ShotSlotEntity(id = 204L, projectId = 1L, orderIndex = 3, title = "现场评价", shotType = "TALKING", guidance = "口述", isCompleted = false)
        ),
        clips = listOf(
            ClipEntity(
                id = 101L, projectId = 1L, slotId = 201L, filePath = LEGACY_WINDOW, durationMs = 6000L, shotType = "WIDE",
                sharpnessScore = 82, exposureScore = 78, stabilityScore = 85, engineTag = "CV_V1",
                voiceNote = "窗边挺适合自习，但我坐的那排没看到插座", subtitleDraft = "窗边挺适合自习，但我坐的那排没看到插座",
                subtitleEn = "Window seats are great for studying", timelineOrder = 0, includeInEdit = true,
                selectionReason = "用户手工整理", trimStartMs = 0L, trimEndMs = 6000L, userLocked = true,
                manualRedactRegionsJson = LEGACY_MASK, waveformJson = "[0.1,0.2]", sensitiveScanJson = "{\"hits\":0}",
                thumbnailPath = "/data/user/0/com.cuelens.app/files/thumbs/t_101.jpg"
            ),
            ClipEntity(
                id = 102L, projectId = 1L, slotId = 201L, filePath = LEGACY_WINDOW, durationMs = 6000L, shotType = "WIDE",
                sharpnessScore = 80, exposureScore = 80, stabilityScore = 80, engineTag = "CV_V1",
                voiceNote = "复制引用：保留原声", subtitleDraft = "复制引用保留原声", timelineOrder = 1, includeInEdit = true,
                selectionReason = "复制片段（重复引用同一源文件）", trimStartMs = 1000L, trimEndMs = 4000L, userLocked = false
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
                voiceNote = "补拍候选（待预览）", timelineOrder = 3, includeInEdit = false,
                selectionReason = "待预览补拍候选", trimStartMs = 0L, trimEndMs = 4000L
            ),
            ClipEntity(
                id = 105L, projectId = 1L, slotId = 202L, filePath = LEGACY_LEGACY_AUTO, durationMs = 5000L, shotType = "CLOSE_UP",
                sharpnessScore = 70, exposureScore = 70, stabilityScore = 70, engineTag = "CV_V1",
                voiceNote = "", timelineOrder = 4, includeInEdit = true, selectionReason = "旧版自动关联",
                trimStartMs = 0L, trimEndMs = 5000L, userShotType = null
            )
        ),
        factChecks = listOf(
            FactCheckEntity(id = 401L, projectId = 1L, category = "PLACE", label = "地点", valueText = "街角咖啡店", verified = true, sourceClipId = 101L, sourceType = "VOICE"),
            FactCheckEntity(id = 402L, projectId = 1L, category = "PRICE", label = "价格", valueText = "18元", verified = false, sourceClipId = 103L, sourceType = "VOICE"),
            FactCheckEntity(id = 403L, projectId = 1L, category = "PRICE", label = "价格", valueText = "拿铁18元/杯", verified = true, sourceClipId = 103L, sourceType = "MANUAL")
        ),
        motionOverlays = emptyList(),
        sfxEvents = emptyList(),
        subtitleCues = listOf(
            SubtitleCueEntity(id = 301L, projectId = 1L, clipId = 101L, startMs = 0L, endMs = 2500L, textZh = "窗边挺适合自习"),
            SubtitleCueEntity(id = 302L, projectId = 1L, clipId = 101L, startMs = 2600L, endMs = 6000L, textZh = "但我坐的那排没看到插座"),
            SubtitleCueEntity(id = 303L, projectId = 1L, clipId = 102L, startMs = 1000L, endMs = 4000L, textZh = "复制引用保留原声")
        ),
        timelineVersions = listOf(
            TimelineVersionEntity(id = 501L, projectId = 1L, name = "主时间线", totalDurationMs = 20000L, snapshotsJson = "[]")
        )
    )

    private fun withLegacyDatabase(block: (Connection) -> Unit) {
        val dbFile = File.createTempFile("cuelens_v19_v0180_dao_", ".db").apply { deleteOnExit() }
        openV19Database(dbFile).use { conn ->
            seedLegacyProject(conn)
            block(conn)
        }
    }

    /** 从导出的真实 v19 schema JSON 建库（含索引与 room_master_table 身份哈希），模拟 v0.17.1 设备上的旧库。 */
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
        listOf(
            Triple(201L, "窗边全景", "WIDE"), Triple(202L, "菜单特写", "CLOSE_UP"),
            Triple(203L, "插座中景", "MEDIUM"), Triple(204L, "现场评价", "TALKING")
        ).forEachIndexed { index, (id, title, type) ->
            insertRow(
                conn, "shot_slots",
                mapOf("id" to id, "projectId" to 1L, "orderIndex" to index, "title" to title, "shotType" to type, "guidance" to "引导", "isCompleted" to if (index < 2) 1 else 0)
            )
        }
        insertRow(
            conn, "clips",
            mapOf(
                "id" to 101L, "projectId" to 1L, "slotId" to 201L, "filePath" to LEGACY_WINDOW, "durationMs" to 6000L,
                "shotType" to "WIDE", "sharpnessScore" to 82, "exposureScore" to 78, "stabilityScore" to 85,
                "voiceNote" to "窗边挺适合自习，但我坐的那排没看到插座", "subtitleDraft" to "窗边挺适合自习，但我坐的那排没看到插座",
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
                "trimStartMs" to 1000L, "trimEndMs" to 4000L, "speed" to 1.0, "volumeGain" to 1.0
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
                "shotType" to "MEDIUM", "voiceNote" to "补拍候选（待预览）", "timelineOrder" to 3, "includeInEdit" to 0,
                "trimStartMs" to 0L, "trimEndMs" to 4000L, "speed" to 1.0, "volumeGain" to 1.0
            )
        )
        insertRow(
            conn, "clips",
            mapOf(
                "id" to 105L, "projectId" to 1L, "slotId" to 202L, "filePath" to LEGACY_LEGACY_AUTO, "durationMs" to 5000L,
                "shotType" to "CLOSE_UP", "timelineOrder" to 4, "includeInEdit" to 1, "trimStartMs" to 0L,
                "trimEndMs" to 5000L, "speed" to 1.0, "volumeGain" to 1.0
            )
        )
        listOf(
            Triple(301L, 101L, 0L to 2500L), Triple(302L, 101L, 2600L to 6000L), Triple(303L, 102L, 1000L to 4000L)
        ).forEachIndexed { index, (id, clipId, range) ->
            insertRow(
                conn, "subtitle_cues",
                mapOf(
                    "id" to id, "projectId" to 1L, "clipId" to clipId, "startMs" to range.first, "endMs" to range.second,
                    "textZh" to listOf("窗边挺适合自习", "但我坐的那排没看到插座", "复制引用保留原声")[index], "textEn" to ""
                )
            )
        }
        insertRow(conn, "fact_checks", mapOf("id" to 401L, "projectId" to 1L, "category" to "PLACE", "label" to "地点", "valueText" to "街角咖啡店", "verified" to 1, "sourceClipId" to 101L, "sourceType" to "VOICE"))
        insertRow(conn, "fact_checks", mapOf("id" to 402L, "projectId" to 1L, "category" to "PRICE", "label" to "价格", "valueText" to "18元", "verified" to 0, "sourceClipId" to 103L, "sourceType" to "VOICE"))
        insertRow(conn, "fact_checks", mapOf("id" to 403L, "projectId" to 1L, "category" to "PRICE", "label" to "价格", "valueText" to "拿铁18元/杯", "verified" to 1, "sourceClipId" to 103L, "sourceType" to "MANUAL"))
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

    /** 按 Room 的命名参数展开规则绑定：集合参数（IN (:ids)）展开为多个占位符并逐个绑定。 */
    private fun bindNamed(conn: Connection, sql: String, args: Map<String, Any?>): Int {
        val bound = mutableListOf<Any?>()
        val positional = Regex(":(\\w+)").replace(sql) { m ->
            when (val v = args[m.groupValues[1]] ?: error("缺少参数 ${m.groupValues[1]}")) {
                is Collection<*> -> {
                    bound.addAll(v)
                    v.joinToString(",") { "?" }
                }
                else -> {
                    bound.add(v)
                    "?"
                }
            }
        }
        conn.prepareStatement(positional).use { ps ->
            bound.forEachIndexed { i, v -> ps.setObject(i + 1, v) }
            return ps.executeUpdate()
        }
    }

    companion object {
        private const val LEGACY_DIR = "/data/user/0/com.cuelens.app/files/clips"
        private const val LEGACY_WINDOW = "$LEGACY_DIR/cafe_window.mp4"
        private const val LEGACY_MENU = "$LEGACY_DIR/cafe_menu.mp4"
        private const val LEGACY_CANDIDATE = "$LEGACY_DIR/cafe_candidate.mp4"
        private const val LEGACY_LEGACY_AUTO = "$LEGACY_DIR/cafe_auto.mp4"
        private const val LEGACY_MASK = "[{\"kind\":\"RECT\",\"left\":0.1,\"top\":0.2,\"right\":0.3,\"bottom\":0.4,\"startMs\":0,\"endMs\":3000}]"
    }
}
