package com.cuelens.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * R19 性能与包体 · 首页 / 启动链路的小组件快照管线守卫。
 *
 * 实测（冷启动 5 次、每轮 5 次小组件快照同步）显示：`projects` 与 `widgetProjects` 各建一个 Room 观察者，
 * 且快照构建 / 偏好写入 / 5 类小组件刷新都在主线程，冷启动首帧后 0.65s 内连续执行 5 次（主线程约 43ms）。
 * 本测试锁定修复后的约束：
 * 1. 工程列表只保留 1 个 `repository.observeProjects()` 观察者，由 `projects` 与 `widgetProjects` 共享；
 * 2. 快照收集在 `Dispatchers.Default`，并以 120ms 合并窗口只落最后一次突发变更；
 * 3. 保留冷启动「Room 未返回前不写空快照」的保护（widgetProjects 初始为 null，combine 中跳过空工程）；
 * 4. 保留 P08-FIX2 的「全部本地数据清除后重置小组件」路径（syncWidgetSnapshot 内仍 persist + refreshAllWidgets）。
 */
class R19WidgetSnapshotPipelineTest {

    private fun source(relative: String): String {
        val candidates = listOf(
            File("src/main/java/com/cuelens/app/$relative"),
            File("app/src/main/java/com/cuelens/app/$relative"),
            File(System.getProperty("user.dir") ?: ".", "src/main/java/com/cuelens/app/$relative"),
            File(System.getProperty("user.dir") ?: ".", "app/src/main/java/com/cuelens/app/$relative")
        )
        val f = candidates.firstOrNull { it.isFile }
            ?: error("找不到源码 $relative（已尝试：${candidates.joinToString { it.absolutePath }}）")
        return f.readText(Charsets.UTF_8)
    }

    @Test
    fun singleProjectsObserverSharedByHomeAndWidgetSnapshot() {
        val vm = source("ui/MainViewModel.kt")
        assertEquals(
            "MainViewModel 只应保留一个 repository.observeProjects() 观察者（projects 与 widgetProjects 共享）",
            1,
            Regex("""repository\.observeProjects\(\)""").findAll(vm).count()
        )
        assertTrue("共享工程流应以 Eagerly + replay=1 启动", vm.contains("shareIn(viewModelScope, SharingStarted.Eagerly, replay = 1)"))
        assertTrue("projects 应由 sharedProjects 派生", Regex("""val projects: StateFlow<List<ProjectEntity>> = sharedProjects""").containsMatchIn(vm))
        assertTrue(
            "widgetProjects 应由 sharedProjects 派生并保留 null 初始值",
            Regex("""private val widgetProjects: StateFlow<List<ProjectEntity>\?> = sharedProjects""").containsMatchIn(vm)
        )
        assertTrue(
            "widgetProjects 仍以 null 为初值（Room 未返回前不写空快照）",
            Regex("""stateIn\(viewModelScope, SharingStarted\.Eagerly, null\)""").containsMatchIn(vm)
        )
    }

    @Test
    fun widgetSnapshotBuildAndSyncRunOffMainWithCoalescing() {
        val vm = source("ui/MainViewModel.kt")
        val block = vm.substringAfter("桌面小组件统一快照").substringBefore("fun installDemoProject")
        assertTrue("小组件快照收集应运行在 Dispatchers.Default", block.contains("viewModelScope.launch(Dispatchers.Default)"))
        assertTrue("小组件快照应使用 collectLatest 合并突发变更", block.contains(".collectLatest { snapshot ->"))
        assertTrue("写入前应有合并窗口 delay(WIDGET_SNAPSHOT_COALESCE_MS)", block.contains("delay(WIDGET_SNAPSHOT_COALESCE_MS)"))
        assertTrue("仍应调用 CueLensWidgetUpdater.syncWidgetSnapshot", block.contains("CueLensWidgetUpdater.syncWidgetSnapshot(getApplication(), snapshot)"))
        val m = Regex("""private const val WIDGET_SNAPSHOT_COALESCE_MS = (\d+)L""").find(vm)
        assertTrue("应定义 WIDGET_SNAPSHOT_COALESCE_MS 常量", m != null)
        val ms = m!!.groupValues[1].toInt()
        assertTrue("合并窗口应在 50–500ms 之间（实际 $ms）", ms in 50..500)
        assertTrue(
            "保留冷启动保护：当前项目为空但工程已返回时跳过写快照",
            vm.contains("if (core.project == null && context.projects.isNotEmpty()) return@combine null")
        )
        assertFalse("不得回退为在 Main 上启动小组件快照收集", Regex("""viewModelScope\.launch\s*\{\s*val coreFlow""").containsMatchIn(vm))
    }

    @Test
    fun widgetUpdaterStillPersistsAndRefreshesForWipeReset() {
        val updater = source("widget/CueLensWidgetUpdater.kt")
        assertTrue("syncWidgetSnapshot 仍须 persist 快照", updater.contains("persist(context, snapshot)"))
        assertTrue("syncWidgetSnapshot 仍须刷新全部小组件（P08-FIX2 清除后重置依赖）", updater.contains("refreshAllWidgets(context)"))
        assertTrue("清除全部本地数据后仍重置为空工程快照", updater.contains("fun resetAfterWipe(context: Context)"))
    }
}
