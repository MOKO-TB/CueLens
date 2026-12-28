package com.cuelens.app

import com.cuelens.app.cloud.DemoQuickStartCodec
import com.cuelens.app.cloud.DemoQuickStartMachine
import com.cuelens.app.cloud.DemoQuickStartState
import com.cuelens.app.cloud.DemoQuickStartStep
import com.cuelens.app.cloud.DemoQuickStartStore
import com.cuelens.app.data.InMemoryKeyValueStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import com.cuelens.app.ui.canPresentFirstDemo

/**
 * R18 · 4 步轻量任务提示：跳过 / 返回 / 重新打开 / 重启恢复 / 完成计时。
 */
class DemoQuickStartTest {

    @Test
    fun `finishing background preparation only opens a still relevant guide`() {
        assertTrue(canPresentFirstDemo(4, null, true, false, false))
        assertTrue(canPresentFirstDemo(4, 4, true, false, false))
        assertFalse(canPresentFirstDemo(4, 7, true, false, false))
        assertFalse(canPresentFirstDemo(4, 4, false, false, false))
        assertFalse(canPresentFirstDemo(4, 4, true, true, false))
        assertFalse(canPresentFirstDemo(4, 4, true, false, true))
    }

    @Test
    fun `skip persists independently of guide progress and clear resets both`() {
        val kv = InMemoryKeyValueStore()
        val store = DemoQuickStartStore(kv)
        assertFalse(store.skipAutomaticGuide)
        val progress = DemoQuickStartMachine.fresh(4, 123L)
        store.save(progress)
        store.skipAutoOpen()
        val restored = DemoQuickStartStore(kv)
        assertTrue(restored.skipAutomaticGuide)
        assertEquals(progress, restored.load())
        restored.clear()
        assertFalse(store.skipAutomaticGuide)
        assertFalse(store.load().started)
    }

    @Test
    fun `steps can go next back skip dismiss and reopen without losing progress`() {
        val start = DemoQuickStartMachine.fresh(projectId = 42L, nowMs = 1_000L)
        assertTrue(start.started && start.visible && !start.finished)
        assertEquals(DemoQuickStartStep.DEMO, start.step)
        assertEquals("第 1/4 步 · 看示例", start.progressText)

        val gap = DemoQuickStartMachine.next(start)
        assertEquals(DemoQuickStartStep.GAP, gap.step)
        val back = DemoQuickStartMachine.back(gap)
        assertEquals(DemoQuickStartStep.DEMO, back.step)
        assertEquals(DemoQuickStartStep.DEMO, DemoQuickStartMachine.back(back).step) // 第一步返回保持不动

        // 跳过第 1 步 → 记入 skipped 并前进，可返回。
        val skipped = DemoQuickStartMachine.skip(start, nowMs = 2_000L)
        assertEquals(DemoQuickStartStep.GAP, skipped.step)
        assertTrue(DemoQuickStartStep.DEMO in skipped.skipped)
        assertEquals(DemoQuickStartStep.DEMO, DemoQuickStartMachine.back(skipped).step)

        // 收起（稍后再看）与重新打开：进度保留。
        val dismissed = DemoQuickStartMachine.dismiss(skipped)
        assertFalse(dismissed.visible)
        assertEquals(DemoQuickStartStep.GAP, dismissed.step)
        assertTrue(DemoQuickStartStep.DEMO in dismissed.skipped)
        val reopened = DemoQuickStartMachine.reopen(dismissed)
        assertTrue(reopened.visible)
        assertEquals(DemoQuickStartStep.GAP, reopened.step)

        // 打开已开始的同一工程：只恢复可见；换工程则重新开始。
        assertEquals(reopened, DemoQuickStartMachine.open(dismissed, 42L, 9_999L))
        val otherProject = DemoQuickStartMachine.open(dismissed, 77L, 9_999L)
        assertEquals(77L, otherProject.demoProjectId)
        assertEquals(DemoQuickStartStep.DEMO, otherProject.step)
        assertTrue(otherProject.skipped.isEmpty())
    }

    @Test
    fun `skipping the last step finishes and completing export records elapsed time`() {
        var state = DemoQuickStartMachine.fresh(projectId = 1L, nowMs = 10_000L)
        state = DemoQuickStartMachine.skip(state, 11_000L) // DEMO
        state = DemoQuickStartMachine.skip(state, 12_000L) // GAP
        state = DemoQuickStartMachine.skip(state, 13_000L) // FIX
        assertEquals(DemoQuickStartStep.EXPORT, state.step)
        assertFalse(state.finished)
        state = DemoQuickStartMachine.skip(state, 14_000L) // EXPORT
        assertTrue(state.finished)
        assertEquals(4_000L, state.elapsedMs)
        assertEquals(setOf(DemoQuickStartStep.DEMO, DemoQuickStartStep.GAP, DemoQuickStartStep.FIX, DemoQuickStartStep.EXPORT), state.skipped)
        assertEquals("已完成", state.progressText)

        // 完成第 3 步自动前进到第 4 步；完成第 4 步结束并计时；重复完成幂等。
        var done = DemoQuickStartMachine.fresh(projectId = 1L, nowMs = 20_000L)
        done = DemoQuickStartMachine.next(DemoQuickStartMachine.next(done))
        assertEquals(DemoQuickStartStep.FIX, done.step)
        done = DemoQuickStartMachine.complete(done, DemoQuickStartStep.FIX, nowMs = 23_000L, advance = true)
        assertEquals(DemoQuickStartStep.EXPORT, done.step)
        assertTrue(DemoQuickStartStep.FIX in done.completed)
        done = DemoQuickStartMachine.complete(done, DemoQuickStartStep.EXPORT, nowMs = 30_000L, advance = false)
        assertTrue(done.finished)
        assertEquals(10_000L, done.elapsedMs)
        val again = DemoQuickStartMachine.complete(done, DemoQuickStartStep.EXPORT, nowMs = 40_000L, advance = false)
        assertEquals(done, again)
        // 导出完成后返回 / 跳过不改变完成状态。
        assertEquals(done.step, DemoQuickStartMachine.back(done).step)
    }

    @Test
    fun `restart resets progress and new demo copy starts a fresh run`() {
        var state = DemoQuickStartMachine.fresh(projectId = 5L, nowMs = 1_000L)
        state = DemoQuickStartMachine.skip(state, 2_000L)
        state = DemoQuickStartMachine.complete(state, DemoQuickStartStep.GAP, 3_000L, advance = true)
        state = DemoQuickStartMachine.finish(state, 4_000L)
        val restarted = DemoQuickStartMachine.restart(state, nowMs = 50_000L)
        assertEquals(5L, restarted.demoProjectId)
        assertEquals(DemoQuickStartStep.DEMO, restarted.step)
        assertTrue(restarted.skipped.isEmpty() && restarted.completed.isEmpty())
        assertFalse(restarted.finished)
        assertTrue(restarted.visible)
        assertEquals(50_000L, restarted.startedAtMs)

        val newCopy = DemoQuickStartMachine.forNewDemoProject(nowMs = 60_000L, projectId = 6L)
        assertEquals(6L, newCopy.demoProjectId)
        assertEquals(DemoQuickStartStep.DEMO, newCopy.step)
        assertTrue(newCopy.visible && newCopy.started && !newCopy.finished)
        val cleared = DemoQuickStartMachine.cleared()
        assertFalse(cleared.started)
        assertFalse(cleared.visible)
        assertEquals(null, cleared.demoProjectId)
    }

    @Test
    fun `codec and store survive process restart and tolerate corrupted data`() {
        val kv = InMemoryKeyValueStore()
        val store = DemoQuickStartStore(kv)
        assertEquals(DemoQuickStartState(), store.load())

        var state = DemoQuickStartMachine.fresh(projectId = 9L, nowMs = 1_700_000_000_000L)
        state = DemoQuickStartMachine.skip(state, 1_700_000_001_000L)
        state = DemoQuickStartMachine.complete(state, DemoQuickStartStep.GAP, 1_700_000_002_000L, advance = true)
        state = state.copy(fallbackApplied = true, visible = false)
        store.save(state)

        // 杀进程后重进：新 store 读取同一份已落盘内容。
        val reopened = DemoQuickStartStore(kv.reopen()).load()
        assertEquals(state, reopened)
        assertEquals("FIX", DemoQuickStartCodec.decode(DemoQuickStartCodec.encode(state)).step.name)

        // 未开始状态不落盘；清除后恢复默认。
        store.save(DemoQuickStartState())
        assertTrue(kv.snapshot().isEmpty())
        store.save(state)
        store.clear()
        assertEquals(DemoQuickStartState(), store.load())

        // 损坏 JSON / 未知步骤安全降级。
        val corrupt = DemoQuickStartStore(InMemoryKeyValueStore(mapOf(DemoQuickStartStore.KEY to "{not-json")))
        assertEquals(DemoQuickStartState(), corrupt.load())
        val unknown = DemoQuickStartCodec.decode("""{"started":true,"step":"UNKNOWN_STEP","skipped":["NOPE"],"completed":["EXPORT"]}""")
        assertTrue(unknown.started)
        assertEquals(DemoQuickStartStep.DEMO, unknown.step)
        assertEquals(setOf(DemoQuickStartStep.DEMO), unknown.skipped)
        assertEquals(setOf(DemoQuickStartStep.EXPORT), unknown.completed)
    }
}
