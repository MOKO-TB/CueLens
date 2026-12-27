package com.cuelens.app

import com.cuelens.app.data.InMemoryKeyValueStore
import com.cuelens.app.data.RemedyStore
import com.cuelens.app.remedy.DroppedAssertion
import com.cuelens.app.remedy.GapRemedyRecord
import com.cuelens.app.remedy.LeaveRemedyCodec
import com.cuelens.app.remedy.LeaveRemedyCopy
import com.cuelens.app.remedy.LeaveRemedyPlan
import com.cuelens.app.remedy.LeaveRemedyState
import com.cuelens.app.remedy.PendingRemedyShoot
import com.cuelens.app.remedy.RemedyAction
import com.cuelens.app.remedy.RemedyEntryState
import com.cuelens.app.remedy.RemedyTransitions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.sql.DriverManager

/**
 * 任务卡 06 · 持久化 / 状态迁移 / 去重与静态约束回归（JVM）。
 *
 * 覆盖：跨项目隔离、重启恢复、损坏 JSON 容错、去重指纹；删断言 SQL 只删「本项目 + 待核对」事实行；
 * 不采集定位 / 不新增联网调用 / 不新增常驻相机卡片 / 不改全局版本号 / 关闭与直接剪辑始终可达。
 */
class LeaveRemedyStoreAndRegressionTest {

    // ------------------------------------------------------------------
    // 1. Store：按项目隔离 / 重启恢复 / 损坏容错 / 清理
    // ------------------------------------------------------------------

    @Test
    fun `store keeps per project state across restart and clears only the deleted project`() {
        val disk = InMemoryKeyValueStore()
        val store = RemedyStore(disk)
        val p1 = LeaveRemedyState(
            projectId = 1L,
            leftSceneAtMs = 11_000L,
            pendingShoot = PendingRemedyShoot("remedy-1-13-1", 13L, "插座特写", 12_000L, candidateClipId = 77L),
            records = listOf(
                GapRemedyRecord(13L, RemedyAction.ORAL_NOTE, note = "口述说明", updatedAtMs = 13_000L),
                GapRemedyRecord(10L, RemedyAction.USE_EXISTING, clipId = 102L, confirmedAtMs = 14_000L, updatedAtMs = 14_000L)
            ),
            droppedAssertions = listOf(DroppedAssertion(14L, "我坐的那排没看到插座", listOf(201L), 15_000L)),
            promptFingerprint = "remedy-v1#g:10:MISSING:PROJECT_PHOTO:0"
        )
        val p2 = LeaveRemedyState(
            projectId = 2L,
            records = listOf(GapRemedyRecord(20L, RemedyAction.SKIP, updatedAtMs = 1L))
        )
        store.save(1L, p1)
        store.save(2L, p2)
        assertTrue(disk.snapshot().keys.contains("shot_remedy_project_1_v1"))
        assertTrue(disk.snapshot().keys.contains("shot_remedy_project_2_v1"))

        // 模拟杀进程重启：同一份已落盘内容 + 新 Store 实例。
        val reopened = RemedyStore(disk.reopen())
        val r1 = reopened.get(1L)
        assertEquals(p1, r1)
        assertTrue(r1.leftScene)
        assertEquals("remedy-1-13-1", r1.pendingShoot?.taskId)
        assertEquals(77L, r1.pendingShoot?.candidateClipId)
        assertEquals(RemedyAction.ORAL_NOTE, r1.recordFor(13L)?.action)
        assertNull("未确认的口述不算确认", r1.recordFor(13L)?.confirmedAtMs)
        assertEquals(102L, r1.recordFor(10L)?.clipId)
        assertTrue(r1.recordFor(10L)!!.isConfirmed)
        assertEquals(listOf(201L), r1.droppedFor(14L)?.factIds)
        assertEquals(p1.promptFingerprint, r1.promptFingerprint)
        // 跨项目隔离：2 号项目只看到自己的跳过记录。
        val r2 = reopened.get(2L)
        assertEquals(listOf(RemedyAction.SKIP), r2.records.map { it.action })
        assertNull(r2.leftSceneAtMs)
        assertNull(r2.pendingShoot)
        assertNull(r2.promptFingerprint)
        assertTrue(reopened.get(3L).isEmpty())

        // 清理项目 1 不影响项目 2；空状态保存会移除键。
        reopened.clearProject(1L)
        assertNull(disk.snapshot()["shot_remedy_project_1_v1"])
        assertEquals(p2, reopened.get(2L))
        reopened.save(2L, LeaveRemedyState(2L))
        assertNull(disk.snapshot()["shot_remedy_project_2_v1"])
    }

    @Test
    fun `codec tolerates corrupt and partial json and round trips every field`() {
        assertEquals(LeaveRemedyState(9L), LeaveRemedyCodec.decode(9L, null))
        assertEquals(LeaveRemedyState(9L), LeaveRemedyCodec.decode(9L, ""))
        assertEquals(LeaveRemedyState(9L), LeaveRemedyCodec.decode(9L, "{not-json"))
        assertEquals(LeaveRemedyState(9L), LeaveRemedyCodec.decode(9L, "{\"records\":[{\"slotId\":0}]}"))
        val state = LeaveRemedyState(
            projectId = 9L,
            leftSceneAtMs = 5L,
            pendingShoot = PendingRemedyShoot("t", 3L, "标题", 4L, null),
            records = listOf(GapRemedyRecord(3L, RemedyAction.DROP_ASSERTION, note = "断言", updatedAtMs = 6L)),
            droppedAssertions = listOf(DroppedAssertion(3L, "断言", listOf(1L, 2L), 6L)),
            promptFingerprint = "remedy-v1#none"
        )
        val decoded = LeaveRemedyCodec.decode(9L, LeaveRemedyCodec.encode(state))
        assertEquals(state, decoded)
        // 未知动作 / 缺失字段被忽略，不崩溃。
        val partial = LeaveRemedyCodec.decode(
            9L,
            "{\"v\":1,\"leftSceneAtMs\":null,\"records\":[{\"slotId\":3,\"action\":\"UNKNOWN\"},{\"slotId\":4,\"action\":\"SKIP\"}],\"promptFingerprint\":null}"
        )
        assertEquals(listOf(4L), partial.records.map { it.slotId })
        assertFalse(partial.leftScene)
        assertNull(partial.promptFingerprint)
    }

    // ------------------------------------------------------------------
    // 2. 状态迁移不变量：仅确认写入 confirmedAtMs；去重指纹
    // ------------------------------------------------------------------

    @Test
    fun `only confirmation transitions write confirmedAtMs`() {
        val base = LeaveRemedyState(1L)
        val started = RemedyTransitions.startShoot(base, "task-1", 13L, "插座特写", 100L)
        assertEquals("task-1", started.pendingShoot?.taskId)
        val noted = RemedyTransitions.noteCandidate(started, "task-1", 50L)
        assertEquals(50L, noted.pendingShoot?.candidateClipId)
        // 不同任务标识不写入候选（避免迟到回调串任务）。
        assertEquals(noted, RemedyTransitions.noteCandidate(noted, "other-task", 51L))

        val actions = listOf(RemedyAction.LATER, RemedyAction.SKIP, RemedyAction.ORAL_NOTE, RemedyAction.DROP_ASSERTION)
        actions.forEach { action ->
            val deferred = RemedyTransitions.defer(noted, 13L, action, "说明", 200L, factIds = listOf(1L))
            assertNull("$action 不得写入确认时间", deferred.recordFor(13L)?.confirmedAtMs)
            assertNull("$action 应结束待确认补拍但不算已拍", deferred.pendingShoot)
            assertEquals(action, deferred.recordFor(13L)?.action)
        }
        // 非确认动作不能伪装成确认动作。
        var rejected = false
        try {
            RemedyTransitions.defer(base, 13L, RemedyAction.SHOOT_NOW, nowMs = 1L)
        } catch (e: IllegalArgumentException) {
            rejected = true
        }
        assertTrue(rejected)

        val confirmedExisting = RemedyTransitions.confirmUseExisting(noted, 13L, 50L, nowMs = 300L)
        assertNull(confirmedExisting.pendingShoot)
        assertEquals(RemedyAction.USE_EXISTING, confirmedExisting.recordFor(13L)?.action)
        assertEquals(300L, confirmedExisting.recordFor(13L)?.confirmedAtMs)

        val confirmedShoot = RemedyTransitions.confirmShoot(noted, "task-1", 50L, 400L)
        assertNull(confirmedShoot.pendingShoot)
        assertEquals(RemedyAction.SHOOT_NOW, confirmedShoot.recordFor(13L)?.action)
        assertEquals(50L, confirmedShoot.recordFor(13L)?.clipId)
        assertEquals(400L, confirmedShoot.recordFor(13L)?.confirmedAtMs)
        // 任务标识不匹配的确认回调是空操作（迟到回调不会消除缺口）。
        assertEquals(noted, RemedyTransitions.confirmShoot(noted, "other-task", 50L, 400L))

        // 重新开始补拍会清掉旧的暂缓处置与删断言记录。
        val afterDrop = RemedyTransitions.defer(noted, 13L, RemedyAction.DROP_ASSERTION, "断言", 500L, factIds = listOf(9L))
        val restarted = RemedyTransitions.startShoot(afterDrop, "task-2", 13L, "插座特写", 600L)
        assertNull(restarted.recordFor(13L))
        assertNull(restarted.droppedFor(13L))
        assertEquals("task-2", restarted.pendingShoot?.taskId)
    }

    @Test
    fun `mark prompt seen is idempotent and changes only when fingerprint changes`() {
        val state = LeaveRemedyState(1L)
        val seen = RemedyTransitions.markPromptSeen(state, "remedy-v1#g:13:MISSING:NONE:0")
        assertEquals("remedy-v1#g:13:MISSING:NONE:0", seen.promptFingerprint)
        assertEquals(seen, RemedyTransitions.markPromptSeen(seen, "remedy-v1#g:13:MISSING:NONE:0"))
        val changed = RemedyTransitions.markPromptSeen(seen, "remedy-v1#g:13:MISSING:PROJECT_PHOTO:0")
        assertEquals("remedy-v1#g:13:MISSING:PROJECT_PHOTO:0", changed.promptFingerprint)
    }

    // ------------------------------------------------------------------
    // 3. 删断言 SQL：只删本项目 + 待核对事实行
    // ------------------------------------------------------------------

    @Test
    fun `delete unverified fact sql only removes selected pending facts of the project`() {
        val daoSource = source("data/CueDatabase.kt")
        val match = Regex("""@Query\("(DELETE FROM fact_checks[^"]+)"\)\s*suspend fun deleteUnverifiedFactChecks""")
            .find(daoSource)
        assertNotNull("CueDatabase.kt 缺少 deleteUnverifiedFactChecks 查询", match)
        val sql = match!!.groupValues[1]
        assertTrue(sql.contains("projectId = :projectId"))
        assertTrue(sql.contains("verified = 0"))
        assertTrue(sql.contains("id IN (:factIds)"))

        DriverManager.getConnection("jdbc:sqlite::memory:").use { conn ->
            conn.createStatement().use { st ->
                st.executeUpdate("CREATE TABLE fact_checks (id INTEGER PRIMARY KEY, projectId INTEGER, label TEXT, valueText TEXT, verified INTEGER)")
                st.executeUpdate("INSERT INTO fact_checks VALUES (1, 1, '插座情况', '没看到插座', 0)")
                st.executeUpdate("INSERT INTO fact_checks VALUES (2, 1, '店铺招牌', '已核对', 1)")
                st.executeUpdate("INSERT INTO fact_checks VALUES (3, 2, '别的项目', '待核对', 0)")
                st.executeUpdate("INSERT INTO fact_checks VALUES (4, 1, '口味评价', '偏甜', 0)")
            }
            // 项目 1 只选 1（待核对）与 2（已核对）：只删 1；项目 2 的 3 不受影响；4 未选中保留。
            val boundSql = sql.replace(":projectId", "?").replace(":factIds", "?, ?")
            conn.prepareStatement(boundSql).use { ps ->
                ps.setLong(1, 1L)
                ps.setLong(2, 1L)
                ps.setLong(3, 2L)
                assertEquals(1, ps.executeUpdate())
            }
            fun remaining(): List<Long> = conn.createStatement().use { st ->
                st.executeQuery("SELECT id FROM fact_checks ORDER BY id").use { rs ->
                    buildList { while (rs.next()) add(rs.getLong(1)) }
                }
            }
            assertEquals(listOf(2L, 3L, 4L), remaining())
        }
    }

    // ------------------------------------------------------------------
    // 4. 静态约束：离线 / 不采集定位 / 无新相机卡片 / 版本号不变 / 入口与按钮可达
    // ------------------------------------------------------------------

    private fun source(relative: String): String {
        val candidates = listOf(
            File("src/main/java/com/cuelens/app/$relative"),
            File("app/src/main/java/com/cuelens/app/$relative"),
            File("android/app/src/main/java/com/cuelens/app/$relative")
        )
        val file = candidates.firstOrNull { it.isFile }
            ?: generateSequence(File("").absoluteFile) { it.parentFile }
                .map { File(it, "app/src/main/java/com/cuelens/app/$relative") }
                .firstOrNull { it.isFile }
            ?: error("找不到源码文件：$relative")
        return file.readText(Charsets.UTF_8)
    }

    private fun repoFile(relative: String): File {
        val candidates = listOf(
            File(relative),
            File("app/$relative"),
            File("android/app/$relative"),
            File("../$relative")
        )
        return candidates.firstOrNull { it.isFile } ?: error("找不到文件：$relative")
    }

    @Test
    fun `remedy feature stays offline and never collects location`() {
        val files = listOf(
            "remedy/LeaveRemedyModels.kt",
            "remedy/LeaveRemedyEngine.kt",
            "data/RemedyStore.kt",
            "data/CueRepositoryRemedy.kt",
            "ui/MainViewModelRemedy.kt",
            "ui/screens/LeaveRemedyDialog.kt"
        )
        val forbidden = listOf(
            "android.location", "LocationManager", "getLastKnownLocation", "requestLocationUpdates",
            "ACCESS_FINE_LOCATION", "ACCESS_COARSE_LOCATION", "FusedLocationProvider",
            "http://", "https://", "okhttp", "HttpURLConnection", "java.net.URL", "java.net.Socket", "Socket("
        )
        files.forEach { rel ->
            val text = source(rel)
            forbidden.forEach { token ->
                assertFalse("$rel 不应包含 $token（收工补救必须离线、不采集定位）", text.contains(token))
            }
        }
        val manifest = repoFile("src/main/AndroidManifest.xml").readText(Charsets.UTF_8)
        assertFalse(manifest.contains("ACCESS_FINE_LOCATION"))
        assertFalse(manifest.contains("ACCESS_COARSE_LOCATION"))
        assertFalse(manifest.contains("ACCESS_BACKGROUND_LOCATION"))
        // 离场只由用户主动按钮触发：引擎不根据时间 / 定位自动判定离场。
        val engine = source("remedy/LeaveRemedyEngine.kt")
        assertFalse(engine.contains("System.currentTimeMillis()"))
    }

    @Test
    fun `no new persistent camera card and existing home edit entries stay`() {
        val cameraFiles = listOf(
            "ui/screens/CameraCueScreen.kt",
            "ui/screens/CameraPhoneHud.kt",
            "ui/screens/CameraCueHud.kt",
            "ui/screens/CameraCueControls.kt",
            "ui/screens/CameraCueOverlays.kt"
        )
        cameraFiles.forEach { rel ->
            val text = source(rel)
            assertFalse("$rel 不应新增收工补救常驻卡片", text.contains("LeaveRemedy"))
            assertFalse("$rel 不应新增收工补救常驻卡片", text.contains("补救方案"))
            assertFalse("$rel 不应新增收工补救常驻卡片", text.contains("收工前检查"))
        }
        // 首页 / 剪辑台保留主动查看入口：清单按钮 + 缺口报告内进入补救方案。
        assertTrue(source("ui/screens/ProjectsScreen.kt").contains("查看清单"))
        assertTrue(source("ui/screens/EditStudioPhoneHeader.kt").contains("拍摄清单"))
        assertTrue(source("ui/screens/PostShootGapReportDialog.kt").contains("onOpenRemedy"))
        assertTrue(source("ui/screens/PostShootGapReportDialog.kt").contains("收工补救方案"))
        // 主入口：只有用户点「去剪辑」且存在相机视频 / 实质缺口 / 指纹未提示时才自动弹出。
        val main = source("MainActivity.kt")
        assertTrue(main.contains("vm.shouldPromptRemedy(plan)"))
        assertTrue(main.contains("LeaveRemedyDialog("))
        assertTrue(main.contains("showRemedyDialog = true"))
        // 关闭与直接剪辑始终在弹窗按钮位（不随展开 / 面板切换隐藏）。
        val dialog = source("ui/screens/LeaveRemedyDialog.kt")
        assertTrue(dialog.contains("confirmButton = { CuePrimaryButton(text = LeaveRemedyCopy.GO_EDIT_BUTTON, onClick = onGoEdit) }"))
        assertTrue(dialog.contains("dismissButton = { CueTextAction(text = LeaveRemedyCopy.CLOSE_BUTTON, onClick = onDismiss"))
        assertEquals("直接剪辑", LeaveRemedyCopy.GO_EDIT_BUTTON)
        assertEquals("关闭", LeaveRemedyCopy.CLOSE_BUTTON)
        // 首屏最多两条由同一常量控制。
        assertEquals(2, LeaveRemedyPlan.FIRST_SCREEN_LIMIT)
        val engine = source("remedy/LeaveRemedyEngine.kt")
        assertTrue(engine.contains("openEntries.take(LeaveRemedyPlan.FIRST_SCREEN_LIMIT)"))
        assertTrue(engine.contains("openEntries.drop(LeaveRemedyPlan.FIRST_SCREEN_LIMIT)"))
        // 四选一 + 离场后两种替代的文案齐全。
        assertEquals("现在补拍", LeaveRemedyCopy.SHOOT_BUTTON)
        assertEquals("用已有素材", LeaveRemedyCopy.USE_EXISTING_BUTTON)
        assertEquals("稍后处理", LeaveRemedyCopy.LATER_BUTTON)
        assertEquals("本次跳过", LeaveRemedyCopy.SKIP_BUTTON)
        assertEquals("口述说明", LeaveRemedyCopy.ORAL_BUTTON)
        assertEquals("删掉无法支撑的断言", LeaveRemedyCopy.DROP_ASSERTION_BUTTON)
        assertTrue(RemedyAction.entries.containsAll(listOf(
            RemedyAction.SHOOT_NOW, RemedyAction.USE_EXISTING, RemedyAction.LATER, RemedyAction.SKIP,
            RemedyAction.ORAL_NOTE, RemedyAction.DROP_ASSERTION
        )))
        assertEquals(LeaveRemedyCopy.SKIP_NOT_SHOT, RemedyEntryState.SKIPPED.label)
        assertTrue(RemedyEntryState.SKIPPED.label.contains("不算已拍"))
        assertTrue(LeaveRemedyCopy.ORAL_PENDING_LABEL.contains("待核对"))
        assertTrue(LeaveRemedyCopy.ASSERTION_DROPPED_LABEL.contains("待核对"))
    }

    @Test
    fun `global version and room schema are untouched by task 06`() {
        val gradle = repoFile("build.gradle.kts").readText(Charsets.UTF_8)
        // 任务卡 06 交付时为 24 / 0.17.1；任务卡 11 集成发布 v0.18.0 时由集成统一递增为 25 / 0.18.0，
        // v0.19.0 集成发布（11b）再统一递增为 26 / 0.19.0，v0.20.0 集成发布（11c）再统一递增为 27 / 0.20.0，
        // S06 候选冻结（v0.21.0）统一递增为 28 / 0.21.0；D-01/D-02/D-03 修复后重新冻结（v0.21.1）统一递增为 29 / 0.21.1；
        // P08 候选集成（v0.22.0）统一递增为 30 / 0.22.0；P08-r2 集成（FIX1 + FIX2）统一递增为 31 / 0.22.1；
        // R 系列集成（R11–R15 + R17 + R18 + R19）统一递增为 32 / 0.23.0
        // （本断言随集成版本同步，Room 仍为 v19 零迁移，联网 / 定位依赖仍然禁止）。
        assertTrue(gradle.contains("versionCode = 32"))
        assertTrue(gradle.contains("versionName = \"0.23.0\""))
        assertFalse(gradle.contains("versionCode = 31"))
        assertFalse(gradle.contains("versionName = \"0.22.1\""))
        val schema = repoFile("schemas/com.cuelens.app.data.CueDatabase/19.json").readText(Charsets.UTF_8)
        assertTrue(schema.contains("\"version\": 19"))
        // 任务卡 06 未新增依赖（不新增联网库）。
        val deps = repoFile("build.gradle.kts").readText(Charsets.UTF_8)
        listOf("okhttp", "retrofit", "ktor", "volley", "play-services-location").forEach { dep ->
            assertFalse("不应新增联网 / 定位依赖 $dep", deps.contains(dep))
        }
    }
}
