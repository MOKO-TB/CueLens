package com.cuelens.app

import com.cuelens.app.bundle.BundleEditState
import com.cuelens.app.bundle.BundleManifest
import com.cuelens.app.bundle.BundlePendingReshoot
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
import com.cuelens.app.model.ConfirmedPurpose
import com.cuelens.app.model.ConfirmedTarget
import com.cuelens.app.model.DismissedCandidate
import com.cuelens.app.model.NarrativePurpose
import com.cuelens.app.model.ShotGoalProjectState
import com.cuelens.app.model.ShotType
import com.cuelens.app.reshoot.PendingReshootRecord
import com.cuelens.app.reshoot.PendingReshootStore
import com.cuelens.app.reshoot.ReshootInsertSlot
import com.cuelens.app.reshoot.ReshootRecoveryEngine
import com.cuelens.app.reshoot.ReshootRecoveryResult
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
 * 任务卡 11（v0.17.1 集成）· 旧工程升级、Room v19 兼容与工程包往返回归。
 *
 * 覆盖：
 * 1. 导出的 Room v19 schema（android/app/schemas/.../19.json）与基线一致，任务卡 01–03 新增 DAO 查询
 *    只读既有列 / 表（零 schema 变更、零迁移），并直接从 CueDatabase.kt 源码提取这些查询的 SQL 在按
 *    真实 v19 schema 建出的旧库上执行，核对结果；
 * 2. 旧工程（字幕、手工场记、已确认事实、锁定片段、重复引用、遮罩、待补拍候选）在进程重启后数据完整；
 * 3. v0.17.0 旧工程包（无 editStateV1）可导入且 8 张表完整；v0.17.1 新包携带用户确认 / 待补拍任务，
 *    归一化为相对媒体名、导入时按新 ID 与新媒体路径重映射；重复导入互不串扰；媒体缺失安全降级；
 * 4. 导入后的待补拍任务可被恢复引擎找回并保持待确认，导入后的分镜确认在新工程生效。
 */
class V0171IntegrationUpgradeTest {

    // ---------- 定位仓库内文件（Gradle 单测工作目录为 android/app） ----------

    private fun locate(relative: String): File {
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
        JSONObject(locate("schemas/com.cuelens.app.data.CueDatabase/19.json").readText(Charsets.UTF_8))

    // ---------- 1. Room v19 schema 与 DAO SQL 兼容 ----------

    @Test
    fun roomSchemaStaysAtV19AndCoversEveryNewDaoQuery() {
        val database = schema().getJSONObject("database")
        assertEquals("Room 版本必须保持 19（任务卡 01–03 未改 schema）", 19, database.getInt("version"))
        assertEquals("7d05d9ba6dfa9885906a14df245fb17c", database.getString("identityHash"))
        val entities = database.getJSONArray("entities")
        val tables = (0 until entities.length()).map { entities.getJSONObject(it).getString("tableName") }.toSet()
        assertEquals(
            "v19 基线 9 张表，不得新增 / 删除（01–03 的状态全部落在既有 SharedPreferences）",
            setOf(
                "projects", "shot_slots", "clips", "fact_checks", "motion_overlays",
                "sfx_events", "telemetry_records", "subtitle_cues", "timeline_versions"
            ),
            tables
        )
        fun columns(table: String): Set<String> {
            val entity = (0 until entities.length()).map { entities.getJSONObject(it) }
                .first { it.getString("tableName") == table }
            val fields = entity.getJSONArray("fields")
            return (0 until fields.length()).map { fields.getJSONObject(it).getString("columnName") }.toSet()
        }
        // 任务卡 01/02 新增 DAO 查询涉及的列必须全部已存在于 v19（否则旧库升级会抛 no such column）
        assertTrue(columns("clips").containsAll(listOf("projectId", "filePath", "waveformJson", "visualTags", "visualEmbedding")))
        assertTrue(columns("subtitle_cues").containsAll(listOf("projectId", "clipId", "startMs", "endMs", "textZh", "textEn")))
        assertTrue(columns("fact_checks").containsAll(listOf("projectId", "sourceClipId", "sourceType", "conflictState")))
        assertTrue(columns("projects").containsAll(listOf("factLedgerJson", "updatedAt")))
    }

    @Test
    fun productionDaoQueriesFromCueDatabaseRunAgainstLegacyV19Database() {
        val daoSource = locate("src/main/java/com/cuelens/app/data/CueDatabase.kt").readText(Charsets.UTF_8)
        val queries = Regex("""@Query\("([^"]+)"\)\s*suspend fun (\w+)""")
            .findAll(daoSource)
            .associate { it.groupValues[2] to it.groupValues[1] }
        val newQueryNames = listOf(
            "findClipIdByFilePath",
            "updateClipWaveformIfOwned",
            "updateClipVisualSemanticsIfOwned",
            "getSubtitleCuesForClip",
            "clearSubtitleCuesForClipInProject"
        )
        newQueryNames.forEach { assertTrue("CueDatabase.kt 缺少新增 DAO 查询 $it", queries.containsKey(it)) }

        withLegacyDatabase { conn ->
            // 1) 按文件路径查重：重复引用时返回最早入库的片段 id
            assertEquals(101L, queryLong(conn, queries.getValue("findClipIdByFilePath"), mapOf("projectId" to 1L, "filePath" to LEGACY_WINDOW)))
            assertNull(queryLong(conn, queries.getValue("findClipIdByFilePath"), mapOf("projectId" to 2L, "filePath" to LEGACY_WINDOW)))

            // 2) 后台波形 / 标签按列更新且校验归属：只改目标列，不触碰手改场记 / 字幕 / 裁剪
            assertEquals(1, bindNamed(conn, queries.getValue("updateClipWaveformIfOwned"), mapOf("projectId" to 1L, "clipId" to 101L, "waveformJson" to "[1,2,3]")))
            assertEquals(0, bindNamed(conn, queries.getValue("updateClipWaveformIfOwned"), mapOf("projectId" to 2L, "clipId" to 101L, "waveformJson" to "[9]")))
            assertEquals(1, bindNamed(conn, queries.getValue("updateClipVisualSemanticsIfOwned"), mapOf("projectId" to 1L, "clipId" to 103L, "tagsCsv" to "特写,咖啡", "embeddingCsv" to "0.1,0.2")))
            assertEquals(0, bindNamed(conn, queries.getValue("updateClipVisualSemanticsIfOwned"), mapOf("projectId" to 2L, "clipId" to 103L, "tagsCsv" to "错项目", "embeddingCsv" to "9")))
            val clip101 = row(conn, "clips", 101L)
            assertEquals("[1,2,3]", clip101["waveformJson"])
            assertEquals("窗边挺适合自习，但我坐的那排没看到插座", clip101["voiceNote"])
            assertEquals("窗边挺适合自习，但我坐的那排没看到插座", clip101["subtitleDraft"])
            assertEquals(1, clip101["userLocked"])
            assertEquals(LEGACY_MASK, clip101["manualRedactRegionsJson"])
            assertEquals("特写,咖啡", row(conn, "clips", 103L)["visualTags"])
            assertEquals("", row(conn, "clips", 103L)["waveformJson"])

            // 3) 按片段读取字幕（旧工程已有逐句字幕）
            val cueTexts = queryStrings(conn, queries.getValue("getSubtitleCuesForClip"), mapOf("clipId" to 101L), "textZh")
            assertEquals(listOf("窗边挺适合自习", "但我坐的那排没看到插座"), cueTexts)

            // 4) 按项目 + 片段清字幕：错误项目影响 0 行；正确项目只清该片段，重复引用的另一片段字幕保留
            assertEquals(0, bindNamed(conn, queries.getValue("clearSubtitleCuesForClipInProject"), mapOf("projectId" to 2L, "clipId" to 101L)))
            assertEquals(3, countRows(conn, "subtitle_cues"))
            assertEquals(2, bindNamed(conn, queries.getValue("clearSubtitleCuesForClipInProject"), mapOf("projectId" to 1L, "clipId" to 101L)))
            assertEquals(listOf("复制引用保留原声"), queryStrings(conn, queries.getValue("getSubtitleCuesForClip"), mapOf("clipId" to 102L), "textZh"))
            assertEquals(1, countRows(conn, "subtitle_cues"))
        }
    }

    @Test
    fun legacyV19ProjectSurvivesProcessRestartWithAllUserData() {
        val dbFile = File.createTempFile("cuelens_v19_legacy_", ".db").apply { deleteOnExit() }
        // 第一次「进程」：按真实 v19 schema 建库并写入 v0.17.0 形态的旧工程
        openV19Database(dbFile).use { conn -> seedLegacyProject(conn) }
        // 第二次「进程」：重新打开同一数据库文件（模拟升级安装 / 杀进程重启后 Room 打开旧库）
        openV19Database(dbFile).use { conn ->
            assertEquals(19, conn.createStatement().use { st -> st.executeQuery("PRAGMA user_version").use { rs -> rs.next(); rs.getInt(1) } })
            val project = row(conn, "projects", 1L)
            assertEquals("校园咖啡店（旧工程）", project["title"])
            assertEquals(1, project["blurPasserbyFaces"])
            val locked = row(conn, "clips", 101L)
            assertEquals(1, locked["userLocked"])
            assertEquals(LEGACY_MASK, locked["manualRedactRegionsJson"])
            assertEquals("窗边挺适合自习，但我坐的那排没看到插座", locked["voiceNote"])
            // 重复引用：同一源文件两行片段，均保留
            val dup = conn.prepareStatement("SELECT id FROM clips WHERE projectId = 1 AND filePath = ? ORDER BY id").use { ps ->
                ps.setString(1, LEGACY_WINDOW)
                ps.executeQuery().use { rs -> buildList { while (rs.next()) add(rs.getLong(1)) } }
            }
            assertEquals(listOf(101L, 102L), dup)
            // 遮罩、裁剪、锁定、时间线顺序
            val copy = row(conn, "clips", 102L)
            assertEquals(1, copy["includeInEdit"])
            assertEquals(1000L, (copy["trimStartMs"] as Number).toLong())
            assertEquals(4000L, (copy["trimEndMs"] as Number).toLong())
            // 待补拍候选未入剪，仍可按恢复引擎找回
            val candidate = row(conn, "clips", 104L)
            assertEquals(0, candidate["includeInEdit"])
            assertEquals(LEGACY_CANDIDATE, candidate["filePath"])
            // 已确认 / 待核对 / 人工修正事实
            assertEquals(1, row(conn, "fact_checks", 401L)["verified"])
            assertEquals("街角咖啡店", row(conn, "fact_checks", 401L)["valueText"])
            assertEquals(0, row(conn, "fact_checks", 402L)["verified"])
            assertEquals("MANUAL", row(conn, "fact_checks", 403L)["sourceType"])
            assertEquals(1, row(conn, "fact_checks", 403L)["verified"])
            // 字幕
            assertEquals(3, countRows(conn, "subtitle_cues"))
        }
    }

    // ---------- 2. 工程包往返与重复导入 ----------

    @Test
    fun legacyV0170BundleWithoutEditStateStillImportsAllEightTables() {
        val legacy = legacySnapshot() // editState = null，等同 v0.17.0 导出的包
        val encoded = ProjectBundleCodec.encodeSnapshot(legacy)
        assertFalse("旧包不应凭空出现 editStateV1", encoded.contains(ProjectBundleCodec.EDIT_STATE_ENTRY))
        assertFalse("编码结果不得泄漏本机绝对路径", encoded.contains("/data/user/0/"))
        val decoded = ProjectBundleCodec.decodeSnapshot(encoded)
        assertNull(decoded.editState)
        assertEquals("校园咖啡店（旧工程）", decoded.project.title)
        assertEquals(5, decoded.clips.size)
        assertEquals(3, decoded.subtitleCues.size)
        assertEquals(3, decoded.factChecks.size)
        assertEquals(4, decoded.slots.size)
        assertEquals(1, decoded.timelineVersions.size)
        val clip101 = decoded.clips.first { it.id == 101L }
        assertEquals("窗边挺适合自习，但我坐的那排没看到插座", clip101.voiceNote)
        assertTrue(clip101.userLocked)
        assertEquals(LEGACY_MASK, clip101.manualRedactRegionsJson)
        // 重复引用：两行片段仍指向同一个相对文件名
        assertEquals("cafe_window.mp4", clip101.filePath)
        assertEquals("cafe_window.mp4", decoded.clips.first { it.id == 102L }.filePath)
        assertTrue(decoded.factChecks.first { it.id == 401L }.verified)
        assertEquals("MANUAL", decoded.factChecks.first { it.id == 403L }.sourceType)
        // manifest：新默认 schema 19；旧 manifest（缺 dbSchemaVersion）仍按 18 读取
        val manifest = BundleManifest(exportedAtMs = 1L, projectTitle = "t", dataSha256 = "x", counts = ProjectBundleCodec.buildCounts(decoded))
        assertEquals(19, manifest.dbSchemaVersion)
        assertEquals(18, ProjectBundleCodec.decodeManifest("""{"formatVersion":1,"exportedAtMs":1,"projectTitle":"旧包","dataSha256":"x"}""").dbSchemaVersion)
        assertEquals(1, ProjectBundleCodec.FORMAT_VERSION)
    }

    @Test
    fun v0171BundleCarriesShotGoalsAndPendingReshootWithoutLeakingPaths() {
        val snapshot = legacySnapshot().copy(
            editState = BundleEditState(
                shotGoal = ShotGoalProjectState(
                    targets = listOf(
                        ConfirmedTarget(
                            id = "t1", projectId = 1L, sourceKey = LEGACY_WINDOW, startMs = 0L, endMs = 6000L,
                            slotId = 201L, explicitReuse = false, acceptedMismatch = false, confirmedAtMs = 10L
                        ),
                        ConfirmedTarget(
                            id = "t2", projectId = 1L, sourceKey = LEGACY_MENU, startMs = 0L, endMs = 5000L,
                            slotId = 202L, explicitReuse = true, acceptedMismatch = false, confirmedAtMs = 11L
                        )
                    ),
                    purposes = listOf(
                        ConfirmedPurpose(id = "p1", projectId = 1L, sourceKey = LEGACY_MENU, startMs = 0L, endMs = 5000L, purpose = NarrativePurpose.TALKING, confirmedAtMs = 12L)
                    ),
                    dismissed = listOf(DismissedCandidate(sourceKey = LEGACY_LEGACY_AUTO, startMs = 0L, endMs = 5000L, slotId = 202L))
                ),
                pendingReshoot = BundlePendingReshoot(
                    taskId = "reshoot-task-9", slotId = 203L, title = "补拍插座", shotType = ShotType.MEDIUM.name,
                    guidance = "拍插座", previousId = 101L, nextId = 103L, replaceId = null,
                    insertSlot = ReshootInsertSlot.AfterClip(102L), candidateClipId = 104L,
                    candidateFilePathRel = LEGACY_CANDIDATE, createdAtMs = 100L, updatedAtMs = 200L
                )
            )
        )
        val encoded = ProjectBundleCodec.encodeSnapshot(snapshot)
        assertTrue("v0.17.1 包应写入可选扩展段", encoded.contains(ProjectBundleCodec.EDIT_STATE_ENTRY))
        assertFalse("editState 中的 sourceKey / 候选路径也必须归一化，不得泄漏绝对路径", encoded.contains("/data/user/0/"))
        assertTrue(encoded.contains("cafe_window.mp4"))
        assertTrue(encoded.contains("cafe_menu.mp4"))
        assertTrue(encoded.contains("cafe_candidate.mp4"))

        val decoded = ProjectBundleCodec.decodeSnapshot(encoded)
        val state = decoded.editState!!
        assertEquals(2, state.shotGoal!!.targets.size)
        assertEquals("cafe_window.mp4", state.shotGoal!!.targets.first { it.id == "t1" }.sourceKey)
        assertEquals("cafe_menu.mp4", state.shotGoal!!.targets.first { it.id == "t2" }.sourceKey)
        assertTrue(state.shotGoal!!.targets.first { it.id == "t2" }.explicitReuse)
        assertEquals(NarrativePurpose.TALKING, state.shotGoal!!.purposes.single().purpose)
        assertEquals("cafe_auto.mp4", state.shotGoal!!.dismissed.single().sourceKey)
        val pending = state.pendingReshoot!!
        assertEquals("reshoot-task-9", pending.taskId)
        assertEquals(104L, pending.candidateClipId)
        assertEquals("cafe_candidate.mp4", pending.candidateFilePathRel)
        assertEquals(ReshootInsertSlot.AfterClip(102L), pending.insertSlot)

        // 旧客户端读取新包：忽略未知键后 8 张表仍可正常解码
        val root = JSONObject(encoded).apply { remove(ProjectBundleCodec.EDIT_STATE_ENTRY) }
        val oldClientView = ProjectBundleCodec.decodeSnapshot(root.toString())
        assertNull(oldClientView.editState)
        assertEquals(decoded.clips.size, oldClientView.clips.size)
        assertEquals(decoded.factChecks.size, oldClientView.factChecks.size)
        assertEquals(decoded.subtitleCues.size, oldClientView.subtitleCues.size)
    }

    @Test
    fun bundleImportRemapsEditStateAndDuplicateImportsStayIsolated() {
        val encoded = ProjectBundleCodec.encodeSnapshot(
            legacySnapshot().copy(
                editState = BundleEditState(
                    shotGoal = ShotGoalProjectState(
                        targets = listOf(
                            ConfirmedTarget(id = "t1", projectId = 1L, sourceKey = LEGACY_WINDOW, startMs = 0L, endMs = 6000L, slotId = 201L, confirmedAtMs = 10L)
                        ),
                        purposes = listOf(
                            ConfirmedPurpose(id = "p1", projectId = 1L, sourceKey = LEGACY_MENU, startMs = 0L, endMs = 5000L, purpose = NarrativePurpose.TALKING, confirmedAtMs = 12L)
                        ),
                        dismissed = listOf(DismissedCandidate(sourceKey = LEGACY_LEGACY_AUTO, startMs = 0L, endMs = 5000L, slotId = 202L))
                    ),
                    pendingReshoot = BundlePendingReshoot(
                        taskId = "reshoot-task-9", slotId = 203L, title = "补拍插座", shotType = ShotType.MEDIUM.name,
                        guidance = "拍插座", previousId = 101L, nextId = 103L, replaceId = 103L,
                        insertSlot = ReshootInsertSlot.AfterClip(102L), candidateClipId = 104L,
                        candidateFilePathRel = LEGACY_CANDIDATE, createdAtMs = 100L, updatedAtMs = 200L
                    )
                )
            )
        )
        val decoded = ProjectBundleCodec.decodeSnapshot(encoded)
        val kv = InMemoryKeyValueStore()
        val goalStore = ShotGoalStore(kv)
        val pendingStore = PendingReshootStore(kv)

        // 第一次导入：新 projectId=77，槽位 / 片段全部换新 ID，媒体解包到新目录
        val first = importInto(decoded, kv, newProjectId = 77L, slotBase = 7700L, clipBase = 7000L, bundleDir = "/files/imported_bundles/bundle_1")
        assertNotNull(first)
        val goal77 = ShotGoalStore(kv.reopen()).get(77L)
        assertEquals(1, goal77.targets.size)
        assertEquals(7701L, goal77.targets.single().slotId)
        assertEquals(77L, goal77.targets.single().projectId)
        assertEquals("/files/imported_bundles/bundle_1/cafe_window.mp4", goal77.targets.single().sourceKey)
        assertEquals("/files/imported_bundles/bundle_1/cafe_menu.mp4", goal77.purposes.single().sourceKey)
        assertEquals(7702L, goal77.dismissed.single().slotId)
        assertEquals("/files/imported_bundles/bundle_1/cafe_auto.mp4", goal77.dismissed.single().sourceKey)
        assertTrue("旧 projectId 不应被写入", ShotGoalStore(kv.reopen()).get(1L).targets.isEmpty())

        // 待补拍任务：ID 与路径重映射，重进后恢复引擎能找回且候选仍未入剪
        val pending77 = PendingReshootStore(kv.reopen()).find(77L)!!
        assertEquals(77L, pending77.projectId)
        assertEquals(7703L, pending77.slotId)
        assertEquals(7004L, pending77.candidateClipId)
        assertEquals(7001L, pending77.previousId)
        assertEquals(7003L, pending77.nextId)
        assertEquals(7003L, pending77.replaceId)
        assertEquals(ReshootInsertSlot.AfterClip(7002L), pending77.insertSlot)
        assertEquals("/files/imported_bundles/bundle_1/cafe_candidate.mp4", pending77.candidateFilePath)
        val clips77 = listOf(
            importedClip(7001L, 77L, "/files/imported_bundles/bundle_1/cafe_window.mp4", order = 0, include = true),
            importedClip(7002L, 77L, "/files/imported_bundles/bundle_1/cafe_window.mp4", order = 1, include = true),
            importedClip(7003L, 77L, "/files/imported_bundles/bundle_1/cafe_menu.mp4", order = 2, include = true),
            importedClip(7004L, 77L, "/files/imported_bundles/bundle_1/cafe_candidate.mp4", order = 3, include = false)
        )
        val recovered = ReshootRecoveryEngine.recover(
            record = pending77,
            projectExists = true,
            clips = clips77,
            candidateFileExists = { it == "/files/imported_bundles/bundle_1/cafe_candidate.mp4" }
        )
        assertTrue(recovered is ReshootRecoveryResult.Restored)
        recovered as ReshootRecoveryResult.Restored
        assertEquals(7004L, recovered.task.candidateId)
        assertFalse("已重新选定的插入位置仍有效，无需再次重选", recovered.needsReposition)
        // 未确认前候选仍未入剪：主时间线仍是 3 段
        assertEquals(3, clips77.count { it.includeInEdit })

        // 第二次导入同一工程包（重复导入）：新 projectId=78 / 另一解包目录，与 77 完全隔离
        importInto(decoded, kv, newProjectId = 78L, slotBase = 7800L, clipBase = 8000L, bundleDir = "/files/imported_bundles/bundle_2")
        val goal78 = ShotGoalStore(kv.reopen()).get(78L)
        assertEquals(7801L, goal78.targets.single().slotId)
        assertEquals("/files/imported_bundles/bundle_2/cafe_window.mp4", goal78.targets.single().sourceKey)
        val pending78 = PendingReshootStore(kv.reopen()).find(78L)!!
        assertEquals(8004L, pending78.candidateClipId)
        assertEquals("/files/imported_bundles/bundle_2/cafe_candidate.mp4", pending78.candidateFilePath)
        // 77 的状态原封不动
        assertEquals(goal77, ShotGoalStore(kv.reopen()).get(77L))
        assertEquals(pending77, PendingReshootStore(kv.reopen()).find(77L))
        assertEquals(listOf(77L, 78L), PendingReshootStore(kv.reopen()).all().map { it.projectId }.sorted())
    }

    @Test
    fun bundleImportDropsEditStateSafelyWhenMediaMissingOrSlotInvalid() {
        val decoded = ProjectBundleCodec.decodeSnapshot(
            ProjectBundleCodec.encodeSnapshot(
                legacySnapshot().copy(
                    editState = BundleEditState(
                        shotGoal = ShotGoalProjectState(
                            targets = listOf(
                                ConfirmedTarget(id = "keep", projectId = 1L, sourceKey = LEGACY_WINDOW, startMs = 0L, endMs = 6000L, slotId = 201L),
                                ConfirmedTarget(id = "missing-media", projectId = 1L, sourceKey = LEGACY_MENU, startMs = 0L, endMs = 5000L, slotId = 202L)
                            ),
                            purposes = listOf(
                                ConfirmedPurpose(id = "drop-missing-media", projectId = 1L, sourceKey = LEGACY_MENU, startMs = 0L, endMs = 5000L, purpose = NarrativePurpose.TALKING),
                                ConfirmedPurpose(id = "keep-purpose", projectId = 1L, sourceKey = LEGACY_WINDOW, startMs = 0L, endMs = 6000L, purpose = NarrativePurpose.TALKING)
                            ),
                            dismissed = listOf(DismissedCandidate(sourceKey = LEGACY_WINDOW, startMs = 0L, endMs = 6000L, slotId = 999L))
                        ),
                        pendingReshoot = BundlePendingReshoot(
                            taskId = "t", slotId = 203L, title = "补拍", shotType = null, guidance = "",
                            previousId = 101L, nextId = 103L, replaceId = null, insertSlot = null,
                            candidateClipId = 104L, candidateFilePathRel = LEGACY_CANDIDATE, createdAtMs = 1L, updatedAtMs = 1L
                        )
                    )
                )
            )
        )
        // 解包时 cafe_menu.mp4 与候选 cafe_candidate.mp4 缺失：只保留仍能解析的记录，不抛异常
        val remapped = ProjectBundleCodec.remapEditStateForImport(
            editState = decoded.editState,
            newProjectId = 9L,
            slotIdMap = mapOf(201L to 901L, 202L to 902L, 203L to 903L, 204L to 904L),
            clipIdMap = mapOf(101L to 9001L, 102L to 9002L, 103L to 9003L, 104L to 9004L, 105L to 9005L),
            resolvedPathByRelName = mapOf(
                "cafe_window.mp4" to "/files/imported_bundles/bundle_x/cafe_window.mp4",
                "cafe_auto.mp4" to "/files/imported_bundles/bundle_x/cafe_auto.mp4"
            )
        )!!
        assertEquals(listOf("keep"), remapped.shotGoal!!.targets.map { it.id })
        assertEquals(901L, remapped.shotGoal!!.targets.single().slotId)
        assertEquals("媒体缺失的用途确认应丢弃，仍可解析的保留", listOf("keep-purpose"), remapped.shotGoal!!.purposes.map { it.id })
        assertEquals("/files/imported_bundles/bundle_x/cafe_window.mp4", remapped.shotGoal!!.purposes.single().sourceKey)
        assertTrue("槽位不存在（999 未在映射中）的已移除候选应丢弃", remapped.shotGoal!!.dismissed.isEmpty())
        assertNull("候选媒体缺失时整条待补拍任务丢弃，避免指向不存在的文件", remapped.pendingReshoot)

        // 完全没有 editState 的旧包：remap 返回 null，不写任何状态
        assertNull(
            ProjectBundleCodec.remapEditStateForImport(
                editState = null, newProjectId = 9L, slotIdMap = emptyMap(), clipIdMap = emptyMap(), resolvedPathByRelName = emptyMap()
            )
        )
    }

    // ---------- 测试夹具 ----------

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

    private fun importInto(
        decoded: ProjectBundleSnapshot,
        kv: InMemoryKeyValueStore,
        newProjectId: Long,
        slotBase: Long,
        clipBase: Long,
        bundleDir: String
    ): String? {
        val slotIdMap = decoded.slots.mapIndexed { i, s -> s.id to slotBase + i + 1 }.toMap()
        val clipIdMap = decoded.clips.mapIndexed { i, c -> c.id to clipBase + i + 1 }.toMap()
        val resolved = decoded.clips.mapNotNull { c ->
            val rel = ProjectBundleCodec.toRelativeMediaName(c.filePath)
            if (rel.isBlank()) null else rel to "$bundleDir/$rel"
        }.toMap()
        val remapped = ProjectBundleCodec.remapEditStateForImport(
            editState = decoded.editState,
            newProjectId = newProjectId,
            slotIdMap = slotIdMap,
            clipIdMap = clipIdMap,
            resolvedPathByRelName = resolved
        )
        remapped?.shotGoal?.let { ShotGoalStore(kv).save(newProjectId, it) }
        remapped?.pendingReshoot?.let { PendingReshootStore(kv).save(it) }
        return decoded.editState?.let { "ok" }
    }

    private fun importedClip(id: Long, projectId: Long, path: String, order: Int, include: Boolean): ClipEntity =
        testClip(id, projectId, filePath = path, timelineOrder = order, includeInEdit = include)

    private fun withLegacyDatabase(block: (Connection) -> Unit) {
        val dbFile = File.createTempFile("cuelens_v19_dao_", ".db").apply { deleteOnExit() }
        openV19Database(dbFile).use { conn ->
            seedLegacyProject(conn)
            block(conn)
        }
    }

    /** 从导出的真实 v19 schema JSON 建库（含索引与 room_master_table 身份哈希），模拟 v0.17.0 设备上的旧库。 */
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

    private fun bindNamed(conn: Connection, sql: String, args: Map<String, Any?>): Int {
        val names = mutableListOf<String>()
        val positional = Regex(":(\\w+)").replace(sql) { m -> names += m.groupValues[1]; "?" }
        conn.prepareStatement(positional).use { ps ->
            names.forEachIndexed { i, n -> ps.setObject(i + 1, args[n] ?: error("缺少参数 $n")) }
            return ps.executeUpdate()
        }
    }

    private fun queryLong(conn: Connection, sql: String, args: Map<String, Any?>): Long? {
        val names = mutableListOf<String>()
        val positional = Regex(":(\\w+)").replace(sql) { m -> names += m.groupValues[1]; "?" }
        conn.prepareStatement(positional).use { ps ->
            names.forEachIndexed { i, n -> ps.setObject(i + 1, args[n] ?: error("缺少参数 $n")) }
            ps.executeQuery().use { rs -> return if (rs.next()) rs.getLong(1) else null }
        }
    }

    private fun queryStrings(conn: Connection, sql: String, args: Map<String, Any?>, column: String): List<String> {
        val names = mutableListOf<String>()
        val positional = Regex(":(\\w+)").replace(sql) { m -> names += m.groupValues[1]; "?" }
        conn.prepareStatement(positional).use { ps ->
            names.forEachIndexed { i, n -> ps.setObject(i + 1, args[n] ?: error("缺少参数 $n")) }
            ps.executeQuery().use { rs ->
                val out = mutableListOf<String>()
                while (rs.next()) out += rs.getString(column)
                return out
            }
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
