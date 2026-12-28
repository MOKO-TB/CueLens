package com.cuelens.app.cloud

import com.cuelens.app.data.KeyValueStore
import org.json.JSONArray
import org.json.JSONObject

/**
 * R18 · 90 秒演示体验的 4 步轻量任务提示（纯 Kotlin，无 Android 依赖，可 JVM 单测）。
 *
 * 每一步都可以跳过、返回；整个提示可随时收起（稍后再看）并从悬浮胶囊或首页入口重新打开；
 * 进度与用时保存在 cuelens_settings（键 [DemoQuickStartStore.KEY]），杀进程后仍可恢复。
 */
enum class DemoQuickStartStep(val order: Int, val title: String, val heading: String) {
    DEMO(0, "看示例", "窗边自习桌 · 演示工程"),
    GAP(1, "找缺口", "发现 1 个缺口：桌边插座特写"),
    FIX(2, "补拍或换画面", "补拍缺口，或用示例画面换画面"),
    EXPORT(3, "核对导出", "核对本次导出的成片");

    companion object {
        val ordered: List<DemoQuickStartStep> = entries.sortedBy { it.order }
        fun fromOrder(order: Int): DemoQuickStartStep = ordered.getOrElse(order) { DEMO }
        fun fromNameSafe(raw: String?): DemoQuickStartStep = entries.firstOrNull { it.name == raw } ?: DEMO
    }
}

data class DemoQuickStartState(
    val demoProjectId: Long? = null,
    val started: Boolean = false,
    val visible: Boolean = false,
    val step: DemoQuickStartStep = DemoQuickStartStep.DEMO,
    val skipped: Set<DemoQuickStartStep> = emptySet(),
    val completed: Set<DemoQuickStartStep> = emptySet(),
    val fallbackApplied: Boolean = false,
    val startedAtMs: Long = 0L,
    val completedAtMs: Long = 0L,
    val finished: Boolean = false
) {
    val totalSteps: Int get() = DemoQuickStartStep.ordered.size
    val progressText: String
        get() = if (finished) "已完成" else "第 ${step.order + 1}/$totalSteps 步 · ${step.title}"
    val elapsedMs: Long
        get() = if (startedAtMs > 0L && completedAtMs >= startedAtMs) completedAtMs - startedAtMs else 0L
    val hasProgress: Boolean get() = completed.isNotEmpty() || skipped.isNotEmpty() || step != DemoQuickStartStep.DEMO
}

object DemoQuickStartMachine {
    fun fresh(projectId: Long?, nowMs: Long): DemoQuickStartState = DemoQuickStartState(
        demoProjectId = projectId,
        started = true,
        visible = true,
        step = DemoQuickStartStep.DEMO,
        startedAtMs = nowMs
    )

    /** 打开提示：首次则开始计时；已完成则保持完成页，由用户选择「再体验一次」。 */
    fun open(state: DemoQuickStartState, projectId: Long?, nowMs: Long): DemoQuickStartState {
        if (!state.started || state.demoProjectId != projectId) return fresh(projectId, nowMs)
        return state.copy(visible = true)
    }

    fun next(state: DemoQuickStartState): DemoQuickStartState {
        if (state.finished || state.step == DemoQuickStartStep.EXPORT) return state
        return state.copy(step = DemoQuickStartStep.fromOrder(state.step.order + 1))
    }

    fun back(state: DemoQuickStartState): DemoQuickStartState {
        if (state.finished || state.step.order <= 0) return state
        return state.copy(step = DemoQuickStartStep.fromOrder(state.step.order - 1))
    }

    /** 跳过当前步：记入 skipped 并前进；最后一步跳过后直接完成。 */
    fun skip(state: DemoQuickStartState, nowMs: Long): DemoQuickStartState {
        if (state.finished) return state
        val skipped = state.skipped + state.step
        return if (state.step == DemoQuickStartStep.EXPORT) {
            state.copy(skipped = skipped, finished = true, completedAtMs = finishTime(state, nowMs))
        } else {
            state.copy(skipped = skipped, step = DemoQuickStartStep.fromOrder(state.step.order + 1))
        }
    }

    /** 标记某一步完成（幂等）；完成导出步或显式 finish 时记为完成并停止计时。 */
    fun complete(
        state: DemoQuickStartState,
        step: DemoQuickStartStep,
        nowMs: Long,
        advance: Boolean = true
    ): DemoQuickStartState {
        val completed = state.completed + step
        return when {
            step == DemoQuickStartStep.EXPORT ->
                state.copy(completed = completed, finished = true, completedAtMs = finishTime(state, nowMs))
            advance && state.step == step ->
                state.copy(completed = completed, step = DemoQuickStartStep.fromOrder(step.order + 1))
            else -> state.copy(completed = completed)
        }
    }

    fun finish(state: DemoQuickStartState, nowMs: Long): DemoQuickStartState =
        state.copy(finished = true, completedAtMs = finishTime(state, nowMs))

    /** 收起提示但保留进度（稍后再看 / 去操作），可由胶囊或入口重新打开。 */
    fun dismiss(state: DemoQuickStartState): DemoQuickStartState = state.copy(visible = false)

    fun reopen(state: DemoQuickStartState): DemoQuickStartState = state.copy(visible = true)

    fun restart(state: DemoQuickStartState, nowMs: Long): DemoQuickStartState = fresh(state.demoProjectId, nowMs)

    /** 切换到一个新的演示副本：为新副本重新开始一轮提示。 */
    fun forNewDemoProject(nowMs: Long, projectId: Long?): DemoQuickStartState = fresh(projectId, nowMs)

    /** 演示工程被删除：清除进度，避免悬浮胶囊指向不存在的工程。 */
    fun cleared(): DemoQuickStartState = DemoQuickStartState()

    private fun finishTime(state: DemoQuickStartState, nowMs: Long): Long =
        state.completedAtMs.takeIf { it > 0L } ?: nowMs
}

object DemoQuickStartCodec {
    fun encode(state: DemoQuickStartState): String = JSONObject()
        .put("demoProjectId", state.demoProjectId ?: -1L)
        .put("started", state.started)
        .put("visible", state.visible)
        .put("step", state.step.name)
        .put("skipped", JSONArray(state.skipped.map { it.name }.sorted()))
        .put("completed", JSONArray(state.completed.map { it.name }.sorted()))
        .put("fallbackApplied", state.fallbackApplied)
        .put("startedAtMs", state.startedAtMs)
        .put("completedAtMs", state.completedAtMs)
        .put("finished", state.finished)
        .toString()

    fun decode(raw: String?): DemoQuickStartState {
        if (raw.isNullOrBlank()) return DemoQuickStartState()
        return runCatching {
            val o = JSONObject(raw)
            val projectId = o.optLong("demoProjectId", -1L).takeIf { it > 0L }
            DemoQuickStartState(
                demoProjectId = projectId,
                started = o.optBoolean("started", false),
                visible = o.optBoolean("visible", false),
                step = DemoQuickStartStep.fromNameSafe(o.optString("step", DemoQuickStartStep.DEMO.name)),
                skipped = readSteps(o.optJSONArray("skipped")),
                completed = readSteps(o.optJSONArray("completed")),
                fallbackApplied = o.optBoolean("fallbackApplied", false),
                startedAtMs = o.optLong("startedAtMs", 0L).coerceAtLeast(0L),
                completedAtMs = o.optLong("completedAtMs", 0L).coerceAtLeast(0L),
                finished = o.optBoolean("finished", false)
            )
        }.getOrElse { DemoQuickStartState() }
    }

    private fun readSteps(array: JSONArray?): Set<DemoQuickStartStep> {
        if (array == null) return emptySet()
        val out = linkedSetOf<DemoQuickStartStep>()
        for (i in 0 until array.length()) {
            out += DemoQuickStartStep.fromNameSafe(array.optString(i))
        }
        return out
    }
}

/** 演示提示进度持久化：沿用既有 cuelens_settings（键 demo_quick_start_v1），不新增数据库表 / 列。 */
internal class DemoQuickStartStore(private val kv: KeyValueStore) {
    fun load(): DemoQuickStartState = DemoQuickStartCodec.decode(kv.getString(KEY))

    fun save(state: DemoQuickStartState) {
        if (!state.started) kv.remove(KEY) else kv.putString(KEY, DemoQuickStartCodec.encode(state))
    }

    // 跳过自动引导不能清空用户已完成的步骤，也不影响手动打开。
    fun skipAutoOpen() = kv.putString(SKIP_AUTO, "1")
    val skipAutomaticGuide: Boolean get() = kv.getString(SKIP_AUTO) == "1"

    fun clear() {
        kv.remove(KEY)
        kv.remove(SKIP_AUTO)
    }

    companion object {
        const val KEY = "demo_quick_start_v1"
        private const val SKIP_AUTO = "demo_quick_start_skip_auto"
    }
}
