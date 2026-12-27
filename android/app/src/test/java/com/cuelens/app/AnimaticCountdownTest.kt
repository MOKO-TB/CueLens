package com.cuelens.app

import com.cuelens.app.animatic.AnimaticCountdownController
import com.cuelens.app.animatic.AnimaticCountdownEngine
import com.cuelens.app.animatic.AnimaticCountdownPhase
import com.cuelens.app.animatic.AnimaticCountdownSettleReason
import com.cuelens.app.animatic.AnimaticCountdownSnapshot
import com.cuelens.app.animatic.AnimaticCountdownStopReason
import com.cuelens.app.animatic.AnimaticItemKind
import com.cuelens.app.animatic.AnimaticNextStepKind
import com.cuelens.app.animatic.AnimaticPreview
import com.cuelens.app.animatic.AnimaticPreviewEngine
import com.cuelens.app.animatic.AnimaticSession
import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.FactCheckEntity
import com.cuelens.app.data.ShotSlotEntity
import com.cuelens.app.edge.PostShootGapReportBuilder
import com.cuelens.app.edge.ShotGoalEngine
import com.cuelens.app.model.ConfirmedTarget
import com.cuelens.app.model.ShotGoalActionOutcome
import com.cuelens.app.model.ShotGoalProjectState
import com.cuelens.app.model.ShotType
import com.cuelens.app.remedy.LeaveRemedyEngine
import com.cuelens.app.remedy.LeaveRemedyPlan
import com.cuelens.app.remedy.LeaveRemedyState
import com.cuelens.app.remedy.RemedyTransitions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * S04 · 收工倒计时（拍完一镜再算剩余时间）纯 JVM 验收。
 *
 * 覆盖：
 * - 未开始计时时静态 30 秒方案 / 固定项 / 补拍返回逻辑保持原样；
 * - 注入假单调时钟：30 秒消耗 19 秒剩 11 秒、暂停 5 秒不扣时、系统时间跳变、超时允许继续；
 * - 只在事件结算（开始 / 暂停 / 继续 / 补拍返回 / 跳过 / 恢复 / 点击重算 / 到达 0 秒 / 回到预演）时重算，
 *   两次结算之间不每秒改推荐；
 * - 固定项超预算、空素材、已确认槽位换片、重复返回、补拍取消不算完成；
 * - 切工程 / 进程重建明确停止或重置；原顺序与草稿不变；
 * - 读屏不每秒朗读（实时倒计时从读屏树隐藏且无 liveRegion），不新增持久化 / 录制钩子。
 */
class AnimaticCountdownTest {

    private val projectId = 1L

    // ------------------------------------------------------------------
    // 夹具（与任务卡 09 验收同源的纯构造数据）
    // ------------------------------------------------------------------

    private class FakeClock(var now: Long = 0L) {
        fun advance(ms: Long) {
            now += ms
        }
    }

    private fun slot(
        id: Long,
        order: Int,
        type: ShotType,
        title: String,
        guidance: String = "补拍指引$id",
        pid: Long = projectId
    ) = ShotSlotEntity(
        id = id,
        projectId = pid,
        orderIndex = order,
        title = title,
        shotType = type.name,
        guidance = guidance
    )

    private fun clip(
        id: Long,
        type: ShotType,
        mediaSourceType: String = "CAMERA_VIDEO",
        durationMs: Long = 4_000L,
        trimStartMs: Long = 0L,
        trimEndMs: Long = 0L,
        includeInEdit: Boolean = true,
        voiceNote: String = "",
        filePath: String = "/tmp/s04_$id.mp4",
        sharpness: Int = 88,
        exposure: Int = 85,
        stability: Int = 86,
        slotId: Long? = null,
        timelineOrder: Int = 0,
        capturedAt: Long = id * 1_000L,
        pid: Long = projectId
    ) = ClipEntity(
        id = id,
        projectId = pid,
        slotId = slotId,
        filePath = filePath,
        durationMs = durationMs,
        shotType = type.name,
        sharpnessScore = sharpness,
        exposureScore = exposure,
        stabilityScore = stability,
        engineTag = "test",
        voiceNote = voiceNote,
        capturedAt = capturedAt,
        timelineOrder = timelineOrder,
        includeInEdit = includeInEdit,
        trimStartMs = trimStartMs,
        trimEndMs = trimEndMs,
        mediaSourceType = mediaSourceType
    )

    private fun confirmed(clip: ClipEntity, slotId: Long, nowMs: Long = 1L, pid: Long = projectId) = ConfirmedTarget(
        id = "t-s04-${clip.id}-$slotId",
        projectId = pid,
        sourceKey = clip.filePath,
        startMs = 0L,
        endMs = clip.durationMs,
        slotId = slotId,
        confirmedAtMs = nowMs
    )

    private fun fact(id: Long, label: String, value: String, sourceClipId: Long? = null, pid: Long = projectId) =
        FactCheckEntity(
            id = id,
            projectId = pid,
            category = "OTHER",
            label = label,
            valueText = value,
            verified = false,
            sourceClipId = sourceClipId
        )

    private data class Fixture(
        val slots: List<ShotSlotEntity>,
        val clips: List<ClipEntity>,
        val facts: List<FactCheckEntity> = emptyList(),
        val targets: List<ConfirmedTarget> = emptyList()
    )

    /** 五镜两缺（门头有照片替代 103；插座无替代）：静态 30 秒给 2 条建议，消耗 19 秒后只剩建议 1。 */
    private fun fiveShotTwoGap(pid: Long = projectId): Fixture {
        val slots = listOf(
            slot(10L, 0, ShotType.WIDE, "门头与街道远景", pid = pid),
            slot(11L, 1, ShotType.MEDIUM, "窗边座位", pid = pid),
            slot(12L, 2, ShotType.CLOSE_UP, "拉花特写", pid = pid),
            slot(13L, 3, ShotType.CLOSE_UP, "插座特写", pid = pid),
            slot(14L, 4, ShotType.TALKING, "现场评价", pid = pid)
        )
        val window = clip(
            id = 100L, type = ShotType.MEDIUM, durationMs = 4_000L, trimEndMs = 4_000L, includeInEdit = true,
            voiceNote = "窗边挺适合自习，但我坐的那排没看到插座", filePath = "/tmp/fa_window.mp4",
            slotId = 11L, timelineOrder = 0, pid = pid
        )
        val latte = clip(
            id = 101L, type = ShotType.CLOSE_UP, durationMs = 4_000L, trimEndMs = 4_000L, includeInEdit = true,
            voiceNote = "这杯拿铁偏甜，回头再细说评价", filePath = "/tmp/fa_latte.mp4",
            slotId = 12L, timelineOrder = 1, pid = pid
        )
        val review = clip(
            id = 102L, type = ShotType.TALKING, durationMs = 5_000L, trimEndMs = 5_000L, includeInEdit = false,
            voiceNote = "这杯拿铁偏甜，回头再细说评价", filePath = "/tmp/fa_review.mp4",
            slotId = 14L, timelineOrder = 2, pid = pid
        )
        val photo = clip(
            id = 103L, type = ShotType.CLOSE_UP, mediaSourceType = "PHOTO_MOTION", durationMs = 3_500L,
            trimEndMs = 3_500L, includeInEdit = false, filePath = "/tmp/fa_storefront_photo.mp4",
            sharpness = 92, exposure = 90, stability = 96, pid = pid
        )
        val facts = listOf(
            fact(201L, "插座情况", "我坐的那排没看到插座", sourceClipId = 100L, pid = pid)
        )
        val targets = listOf(
            confirmed(window, 11L, 1L, pid), confirmed(latte, 12L, 2L, pid), confirmed(review, 14L, 3L, pid)
        )
        return Fixture(slots, listOf(window, latte, review, photo), facts, targets)
    }

    /** 五镜两缺（两个缺口都无替代）：插座 8 秒、现场评价 10 秒（可后录）。 */
    private fun fiveShotTwoHardGaps(pid: Long = projectId): Fixture {
        val slots = listOf(
            slot(10L, 0, ShotType.WIDE, "门头与街道远景", pid = pid),
            slot(11L, 1, ShotType.MEDIUM, "窗边座位", pid = pid),
            slot(12L, 2, ShotType.CLOSE_UP, "拉花特写", pid = pid),
            slot(13L, 3, ShotType.CLOSE_UP, "插座特写", pid = pid),
            slot(14L, 4, ShotType.TALKING, "现场评价", pid = pid)
        )
        val door = clip(id = 100L, type = ShotType.WIDE, filePath = "/tmp/fh_door.mp4", slotId = 10L, timelineOrder = 0, pid = pid)
        val window = clip(id = 101L, type = ShotType.MEDIUM, filePath = "/tmp/fh_window.mp4", slotId = 11L, timelineOrder = 1, pid = pid)
        val latte = clip(id = 102L, type = ShotType.CLOSE_UP, filePath = "/tmp/fh_latte.mp4", slotId = 12L, timelineOrder = 2, pid = pid)
        val targets = listOf(confirmed(door, 10L, 1L, pid), confirmed(window, 11L, 2L, pid), confirmed(latte, 12L, 3L, pid))
        return Fixture(slots, listOf(door, window, latte), emptyList(), targets)
    }

    private fun planOf(
        fixture: Fixture,
        state: LeaveRemedyState = LeaveRemedyState(projectId),
        pid: Long = projectId
    ): LeaveRemedyPlan {
        val report = PostShootGapReportBuilder.build(
            projectId = pid,
            projectTitle = "校园咖啡店",
            slots = fixture.slots,
            clips = fixture.clips,
            targets = fixture.targets,
            isDemoData = false
        )
        return LeaveRemedyEngine.build(
            LeaveRemedyEngine.Input(
                projectId = pid,
                projectTitle = "校园咖啡店",
                report = report,
                slots = fixture.slots,
                clips = fixture.clips,
                facts = fixture.facts,
                state = state
            )
        )
    }

    private fun previewOf(
        fixture: Fixture,
        plan: LeaveRemedyPlan = planOf(fixture),
        session: AnimaticSession = AnimaticSession(projectId),
        countdown: AnimaticCountdownSnapshot = AnimaticCountdownEngine.idle(0L),
        nowMonoMs: Long = 0L,
        pid: Long = projectId
    ) = AnimaticPreviewEngine.build(
        AnimaticPreviewEngine.Input(
            projectId = pid,
            projectTitle = "校园咖啡店",
            isDemoData = false,
            plan = plan,
            slots = fixture.slots,
            clips = fixture.clips,
            session = session,
            countdown = countdown,
            nowMonoMs = nowMonoMs
        )
    )

    private fun previewAt(
        fixture: Fixture,
        plan: LeaveRemedyPlan,
        session: AnimaticSession,
        snapshot: AnimaticCountdownSnapshot,
        nowMonoMs: Long,
        pid: Long = projectId
    ): AnimaticPreview = previewOf(fixture, plan, session, snapshot, nowMonoMs, pid)

    // ------------------------------------------------------------------
    // 1. 静态方案保持原样
    // ------------------------------------------------------------------

    @Test
    fun `static 30s plan keeps both gaps before countdown starts`() {
        val hard = fiveShotTwoHardGaps()
        val plan = planOf(hard)
        val session = AnimaticSession(projectId, budgetSeconds = 30)
        val preview = previewOf(hard, plan, session)
        val countdown = preview.countdown

        assertEquals(AnimaticCountdownPhase.IDLE, countdown.phase)
        assertFalse(countdown.active)
        assertNull(countdown.timedPlan)
        assertNull(countdown.nextStep)
        assertEquals(30, countdown.budgetSeconds)
        assertTrue(countdown.statusLine.contains("计时未开始"))
        assertTrue(countdown.startNote.contains("静态模式"))
        assertTrue(countdown.noteLine.contains("进程重建后不会恢复"))
        assertNull(countdown.stoppedNotice)
        assertTrue(countdown.minimalChoices.isEmpty())

        // 静态方案与既有 planBudget 完全一致（未开始计时时行为不变）。
        assertEquals(AnimaticPreviewEngine.planBudget(plan, 30), preview.budgetPlan)
        val suggestion = preview.budgetPlan.suggestions.single()
        assertEquals(listOf(13L, 14L), suggestion.shots.map { it.slotId })
        assertEquals(18, suggestion.totalShootSeconds)
        assertEquals(12, suggestion.remainingSeconds)
        assertEquals(listOf(10L, 11L, 12L, 13L, 14L), preview.items.map { it.slotId })
        assertEquals(listOf(100L, 101L, 102L), preview.draftPlan.clips.map { it.clipId })
    }

    @Test
    fun `scenario evidence 30s static plan versus 19s consumed remaining 11s`() {
        val five = fiveShotTwoGap()
        val plan = planOf(five)
        val fake = FakeClock(0L)
        val controller = AnimaticCountdownController { fake.now }
        val staticPreview = previewOf(five, plan, AnimaticSession(projectId, budgetSeconds = 30), controller.state.value, fake.now)
        val staticPlan = staticPreview.budgetPlan
        val lines = ArrayList<String>()
        lines += "【S04 场景证据】预算 30 秒 · 五镜两缺（门头 9 秒 / 已有照片替代 0 秒；插座 8 秒 / 无替代；已确认：窗边、拉花、评价）"
        lines += "静态方案（未开始计时，budgetPlan）：${staticPlan.summaryLine}"
        staticPlan.suggestions.forEach { s ->
            lines += "  ${s.title} | ${s.summaryLine} | shots=${s.shots.joinToString { "${it.title}:${it.estimatedShootSeconds}s" }} | subs=${s.substituteUses.joinToString { "${it.title}<-素材#${it.clipId}(0s)" }} | unfit=${s.unfit.joinToString { it.title }}"
        }
        staticPlan.suggestions.flatMap { it.basisLines }.distinct().forEach { lines += "  估算依据: $it" }

        controller.start(projectId, 30)
        fake.advance(19_000L)
        val settled = controller.recalc(projectId)
        val timedPreview = previewAt(five, plan, AnimaticSession(projectId, budgetSeconds = 30), settled, fake.now)
        val view = timedPreview.countdown
        val timed = view.timedPlan!!
        lines += "开始计时 → 实际经过 19 秒（素材只录了 3.2 秒也不按 3.2 秒算）→ 点击重算：已用 ${view.settledElapsedMs} ms，剩余 ${view.settledRemainingSeconds} 秒（可拍 30 − 已用 19 = 剩余 11）"
        lines += "计时后方案（按剩余 11 秒重算）：${timed.summaryLine}"
        timed.suggestions.forEach { s ->
            lines += "  ${s.title} | ${s.summaryLine} | shots=${s.shots.joinToString { "${it.title}:${it.estimatedShootSeconds}s" }} | subs=${s.substituteUses.joinToString { "${it.title}<-素材#${it.clipId}(0s)" }} | unfit=${s.unfit.joinToString { it.title }}"
        }
        lines += view.nextStepSummary
        lines += "下一镜估算依据：${view.nextStep?.detail.orEmpty()}"
        view.minimalChoices.forEach { lines += "最小选择[${it.kind}]：${it.title} · ${it.detail}" }
        lines += "状态：${view.statusLine}"
        lines += "估算依据：${view.basisLine}"
        lines += "顺序：${timedPreview.items.joinToString(" → ") { "${it.sequenceIndex}.${it.title}(${it.kind.name})" }}"
        lines += "草稿：${timedPreview.draftPlan.summaryLine}"
        lines.forEach { println(it) }

        // 静态 30 秒：2 条建议（建议 2 为 17 秒：插座 8 + 门头实拍 9）。
        assertEquals(2, staticPlan.recommendationCount)
        assertEquals(17, staticPlan.suggestions[1].totalShootSeconds)
        // 消耗 19 秒后剩余 11 秒：只剩建议 1（插座 8 + 门头沿用照片 0 秒）；17 秒的建议 2 放不下。
        assertEquals(19_000L, settled.settledElapsedMs)
        assertEquals(11_000L, settled.settledRemainingMs)
        assertEquals(11, view.settledRemainingSeconds)
        assertEquals(1, timed.recommendationCount)
        assertEquals(11, timed.budgetSeconds)
        assertEquals(listOf(13L), timed.suggestions.single().shots.map { it.slotId })
        assertEquals(listOf(103L), timed.suggestions.single().substituteUses.map { it.clipId })
        assertEquals(8, timed.suggestions.single().totalShootSeconds)
        assertEquals(3, timed.suggestions.single().remainingSeconds)
        assertEquals(AnimaticNextStepKind.SHOOT, view.nextStep!!.kind)
        assertEquals(listOf(AnimaticNextStepKind.USE_EXISTING, AnimaticNextStepKind.KEEP_ORIGINAL, AnimaticNextStepKind.END), view.minimalChoices.map { it.kind })
        assertEquals(3, view.confirmedKeptCount)
        assertEquals(listOf(10L, 11L, 12L, 13L, 14L), timedPreview.items.map { it.slotId })
        assertEquals(listOf(100L, 101L, 102L), timedPreview.draftPlan.clips.map { it.clipId })
    }

    // ------------------------------------------------------------------
    // 2. 假时钟：30 秒消耗 19 秒剩 11 秒；只在结算时重算
    // ------------------------------------------------------------------

    @Test
    fun `fake clock 30s budget consumes 19s leaves 11s and only recommends what still fits`() {
        val hard = fiveShotTwoHardGaps()
        val plan = planOf(hard)
        val fake = FakeClock(1_000L)
        val controller = AnimaticCountdownController { fake.now }

        val started = controller.start(projectId, 30)
        assertEquals(AnimaticCountdownPhase.RUNNING, started.phase)
        assertEquals(30_000L, started.settledRemainingMs)
        assertEquals(30, started.settledRemainingSeconds)
        assertEquals(AnimaticCountdownSettleReason.START, started.lastSettleReason)
        val atStart = previewAt(hard, plan, AnimaticSession(projectId, budgetSeconds = 30), controller.state.value, fake.now).countdown
        assertEquals(AnimaticPreviewEngine.planBudget(plan, 30), atStart.timedPlan)
        assertEquals(listOf(13L, 14L), atStart.timedPlan!!.suggestions.single().shots.map { it.slotId })

        fake.advance(19_000L)
        // 未结算：实时已用 19 秒，但建议仍按上次结算的 30 秒，不会每秒换推荐。
        val beforeSettle = previewAt(hard, plan, AnimaticSession(projectId, budgetSeconds = 30), controller.state.value, fake.now).countdown
        assertEquals(0L, beforeSettle.settledElapsedMs)
        assertEquals(30, beforeSettle.timedPlan!!.budgetSeconds)
        assertEquals(19_000L, beforeSettle.liveElapsedMs)
        assertEquals(11_000L, beforeSettle.liveRemainingMs)

        // 点击重算（显式事件结算）。
        val settled = controller.recalc(projectId)
        assertEquals(11_000L, settled.settledRemainingMs)
        assertEquals(11, settled.settledRemainingSeconds)
        assertEquals(AnimaticCountdownSettleReason.RECALC, settled.lastSettleReason)
        val preview = previewOf(hard, plan, AnimaticSession(projectId, budgetSeconds = 30), controller.state.value, fake.now)
        val view = preview.countdown
        assertTrue(view.active)
        assertEquals(11, view.settledRemainingSeconds)
        assertEquals(0L, view.settledOvertimeMs)
        val timed = view.timedPlan!!
        assertEquals(11, timed.budgetSeconds)
        val suggestion = timed.suggestions.single()
        assertEquals(listOf(13L), suggestion.shots.map { it.slotId })
        assertEquals(8, suggestion.totalShootSeconds)
        assertEquals(3, suggestion.remainingSeconds)
        assertEquals(1, suggestion.unfit.size)
        assertEquals(14L, suggestion.unfit.single().slotId)
        assertTrue(suggestion.unfit.single().reason.contains("超过剩余 3 秒"))
        // 下一镜：插座特写 8 秒。
        assertEquals(AnimaticNextStepKind.SHOOT, view.nextStep!!.kind)
        assertEquals(13L, view.nextStep!!.slotId)
        assertEquals("插座特写", view.nextStep!!.title)
        assertEquals(8, view.nextStep!!.costSeconds)
        // 最小选择：沿用原画 / 结束（评价 10 秒放不进 11 秒；两个硬缺口都没有已有替代）。
        assertTrue(view.minimalChoices.any { it.kind == AnimaticNextStepKind.KEEP_ORIGINAL })
        assertTrue(view.minimalChoices.any { it.kind == AnimaticNextStepKind.END })
        assertTrue(view.minimalChoices.none { it.kind == AnimaticNextStepKind.USE_EXISTING })
        // 文案与估算依据。
        assertTrue(view.statusLine.contains("剩余 11 秒"))
        assertTrue(view.statusLine.contains("已用 19.0 秒"))
        assertTrue(view.basisLine.contains("可拍 30 秒"))
        assertTrue(view.basisLine.contains("已用 19.0 秒"))
        assertTrue(view.basisLine.contains("剩余 11 秒"))
        assertTrue(view.basisLine.contains("不会每秒改推荐"))
        // 原顺序 / 已确认项 / 草稿不变。
        assertEquals(listOf(10L, 11L, 12L, 13L, 14L), preview.items.map { it.slotId })
        assertEquals(listOf(100L, 101L, 102L), preview.draftPlan.clips.map { it.clipId })
        assertEquals(3, view.confirmedKeptCount)
        assertFalse(view.pinnedKept)
    }

    @Test
    fun `pause for 5 seconds does not deduct time and resume continues accumulated elapsed`() {
        val hard = fiveShotTwoHardGaps()
        val plan = planOf(hard)
        val fake = FakeClock(1_000L)
        val controller = AnimaticCountdownController { fake.now }

        controller.start(projectId, 30)
        fake.advance(19_000L)
        val paused = controller.pause(projectId)
        assertEquals(AnimaticCountdownPhase.PAUSED, paused.phase)
        assertEquals(19_000L, paused.settledElapsedMs)
        assertEquals(11_000L, paused.settledRemainingMs)
        assertEquals(AnimaticCountdownSettleReason.PAUSE, paused.lastSettleReason)

        fake.advance(5_000L)
        // 暂停 5 秒不扣时：实时已用与结算已用都不变。
        assertEquals(19_000L, paused.activeElapsedMsAt(fake.now))
        assertEquals(11_000L, paused.liveRemainingMsAt(fake.now))
        assertEquals(0L, paused.overtimeMsAt(fake.now))
        val whilePaused = previewAt(hard, plan, AnimaticSession(projectId, budgetSeconds = 30), controller.state.value, fake.now).countdown
        assertEquals(AnimaticCountdownPhase.PAUSED, whilePaused.phase)
        assertEquals(11_000L, whilePaused.liveRemainingMs)
        assertEquals(11, whilePaused.timedPlan!!.budgetSeconds)
        val stillPaused = controller.recalc(projectId)
        assertEquals(19_000L, stillPaused.settledElapsedMs)
        assertEquals(11_000L, stillPaused.settledRemainingMs)

        val resumed = controller.resume(projectId)
        assertEquals(AnimaticCountdownPhase.RUNNING, resumed.phase)
        assertEquals(AnimaticCountdownSettleReason.RESUME, resumed.lastSettleReason)
        assertEquals(19_000L, resumed.settledElapsedMs)
        assertEquals(11_000L, resumed.settledRemainingMs)

        fake.advance(4_000L)
        val settled = controller.recalc(projectId)
        assertEquals(23_000L, settled.settledElapsedMs)
        assertEquals(7_000L, settled.settledRemainingMs)
        assertEquals(7, settled.settledRemainingSeconds)
        val view = previewAt(hard, plan, AnimaticSession(projectId, budgetSeconds = 30), settled, fake.now).countdown
        assertTrue(view.timedPlan!!.suggestions.isEmpty())
        assertTrue(view.timedPlan!!.budgetInsufficient)
        assertTrue(view.minimalChoices.any { it.kind == AnimaticNextStepKind.KEEP_ORIGINAL })
        assertTrue(view.minimalChoices.any { it.kind == AnimaticNextStepKind.END })
        assertTrue(view.nextStepSummary.contains("没有可补拍"))
    }

    @Test
    fun `system wall clock jumps do not affect monotonic countdown and regression adds no time`() {
        var wallClockMs = 1_800_000_000_000L
        val fake = FakeClock(5_000L)
        val controller = AnimaticCountdownController { fake.now }
        controller.start(projectId, 30)

        // 墙上时钟向后跳 1 小时，单调时钟只前进 10 秒。
        wallClockMs -= 3_600_000L
        fake.advance(10_000L)
        val hard = fiveShotTwoHardGaps()
        val plan = planOf(hard)
        val mid = previewAt(hard, plan, AnimaticSession(projectId, budgetSeconds = 30), controller.state.value, fake.now).countdown
        assertEquals(20_000L, mid.liveRemainingMs)

        // 墙上时钟再向前跳 3 小时，单调时钟再前进 9 秒：累计实际经过 19 秒。
        wallClockMs += 10_800_000L
        fake.advance(9_000L)
        val settled = controller.recalc(projectId)
        assertEquals(19_000L, settled.settledElapsedMs)
        assertEquals(11_000L, settled.settledRemainingMs)
        assertEquals(11, settled.settledRemainingSeconds)

        // 单调时钟若异常回退（now < 起算锚点），该段按 0 计：不额外扣时也不加时。
        val regressedAnchor = AnimaticCountdownSnapshot(
            projectId = projectId,
            phase = AnimaticCountdownPhase.RUNNING,
            budgetSeconds = 30,
            accumulatedActiveMs = 19_000L,
            runningSinceMonoMs = fake.now + 10_000L,
            settledElapsedMs = 19_000L,
            settledRemainingMs = 11_000L,
            settledAtMonoMs = fake.now,
            lastSettleReason = AnimaticCountdownSettleReason.RECALC,
            settleSequence = 3
        )
        val regressed = AnimaticCountdownEngine.settle(regressedAnchor, fake.now, AnimaticCountdownSettleReason.RECALC)
        assertEquals(19_000L, regressed.settledElapsedMs)
        assertEquals(11_000L, regressed.settledRemainingMs)
        assertEquals(19_000L, regressed.activeElapsedMsAt(fake.now))
        assertTrue(wallClockMs != 0L)
    }

    // ------------------------------------------------------------------
    // 3. 拍摄 / 补拍返回 / 取消 / 已确认槽位换片
    // ------------------------------------------------------------------

    @Test
    fun `reshoot return settles by actual elapsed time while clip duration is not treated as cost`() {
        val five = fiveShotTwoGap()
        val fake = FakeClock(10_000L)
        val controller = AnimaticCountdownController { fake.now }
        controller.start(projectId, 30)

        // 点「去补拍」：补救待办开始，会话等待返回；计时不暂停。
        val taskId = "remedy-1-13-123456"
        var state = RemedyTransitions.startShoot(LeaveRemedyState(projectId), taskId, 13L, "插座特写", fake.now)
        assertEquals(AnimaticCountdownPhase.RUNNING, controller.state.value.phase)

        // 真实经过 19 秒；素材只录了 3.2 秒。
        fake.advance(19_000L)
        val candidate = clip(
            id = 110L, type = ShotType.CLOSE_UP, durationMs = 3_200L, trimEndMs = 3_200L, includeInEdit = false,
            slotId = 13L, filePath = "/tmp/fa_reshoot_socket.mp4"
        )
        state = RemedyTransitions.noteCandidate(state, taskId, 110L)
        val confirm = ShotGoalEngine.planConfirmTarget(
            clips = five.clips + candidate,
            slots = five.slots,
            state = ShotGoalProjectState(targets = five.targets),
            clipId = 110L,
            slotId = 13L,
            acceptMismatch = false,
            nowMs = fake.now
        )
        assertTrue(confirm.outcome is ShotGoalActionOutcome.Confirmed)
        state = RemedyTransitions.confirmShoot(state, taskId, 110L, fake.now)
        val fixtureAfter = five.copy(clips = five.clips + candidate, targets = confirm.state.targets)
        val planAfter = planOf(fixtureAfter, state = state)

        // 补拍返回事件结算：按实际经过 19 秒 → 剩 11 秒（不是 30 − 3.2 = 26.8 秒）。
        val settled = controller.settle(projectId, AnimaticCountdownSettleReason.RESULT_RETURN)
        assertEquals(AnimaticCountdownSettleReason.RESULT_RETURN, settled.lastSettleReason)
        assertEquals(19_000L, settled.settledElapsedMs)
        assertEquals(11_000L, settled.settledRemainingMs)
        assertEquals(11, settled.settledRemainingSeconds)
        assertEquals(19_000L, settled.activeElapsedMsAt(fake.now))

        val preview = previewOf(
            fixtureAfter, planAfter,
            AnimaticSession(projectId, budgetSeconds = 30, activeSlotId = 13L, returnSlotId = 13L),
            settled, fake.now
        )
        assertEquals(1, preview.stats.gapCount) // 缺口 2 → 1：补拍确认只消掉插座
        val view = preview.countdown
        assertTrue(view.statusLine.contains("补拍返回"))
        val timed = view.timedPlan!!
        assertEquals(11, timed.budgetSeconds)
        // 剩 11 秒：建议 1 沿用门头照片（0 秒），建议 2 把门头也补拍成实拍（9 秒 ≤ 11 秒）。
        assertEquals(2, timed.recommendationCount)
        val primary = timed.suggestions[0]
        assertEquals(listOf(103L), primary.substituteUses.map { it.clipId })
        assertTrue(primary.shots.isEmpty())
        val upgrade = timed.suggestions[1]
        assertEquals(listOf(10L), upgrade.shots.map { it.slotId })
        assertEquals(9, upgrade.totalShootSeconds)
        assertTrue(upgrade.fitsBudget)
        assertTrue(view.minimalChoices.isEmpty())
        assertEquals(AnimaticNextStepKind.USE_EXISTING, view.nextStep!!.kind)
        assertEquals(103L, view.nextStep!!.clipId)
        // 插座原位变为实拍，草稿按试看顺序只用已确认素材。
        val socket = preview.items.first { it.slotId == 13L }
        assertEquals(AnimaticItemKind.REAL, socket.kind)
        assertEquals(110L, socket.clipId)
        assertEquals(4, preview.stats.realCount)
        assertEquals(listOf(100L, 101L, 110L, 102L), preview.draftPlan.clips.map { it.clipId })
        assertEquals(listOf(10L, 11L, 12L, 13L, 14L), preview.items.map { it.slotId })
    }

    @Test
    fun `cancelled reshoot is not counted as done and countdown keeps running until next settle`() {
        val hard = fiveShotTwoHardGaps()
        val plan = planOf(hard)
        val fake = FakeClock(0L)
        val controller = AnimaticCountdownController { fake.now }
        controller.start(projectId, 30)

        // 开始补拍但用户放弃（未录到候选）：只清等待返回标记，不改补救计划、不暂停计时。
        val taskId = "remedy-1-13-999"
        val state = RemedyTransitions.startShoot(LeaveRemedyState(projectId), taskId, 13L, "插座特写", 0L)
        val planWhilePending = planOf(hard, state = state)
        fake.advance(12_000L)
        val running = controller.state.value
        assertEquals(AnimaticCountdownPhase.RUNNING, running.phase)
        assertEquals(12_000L, running.activeElapsedMsAt(fake.now))
        val previewCancelled = previewAt(
            hard, planWhilePending,
            AnimaticSession(projectId, budgetSeconds = 30), running, fake.now
        )
        assertEquals(2, previewCancelled.stats.gapCount)
        assertEquals(2, previewCancelled.stats.placeholderCount)
        assertEquals(0, previewCancelled.draftPlan.clips.count { it.slotId == 13L })
        assertEquals(listOf(100L, 101L, 102L), previewCancelled.draftPlan.clips.map { it.clipId })

        // 回预演：按实际经过时间结算 12 秒 → 剩 18 秒；两个缺口仍都是缺口，18 秒刚好排下 8 + 10。
        val settled = controller.settle(projectId, AnimaticCountdownSettleReason.OPEN_PREVIEW)
        assertEquals(12_000L, settled.settledElapsedMs)
        assertEquals(18_000L, settled.settledRemainingMs)
        assertEquals(18, settled.settledRemainingSeconds)
        val previewBack = previewAt(hard, plan, AnimaticSession(projectId, budgetSeconds = 30), settled, fake.now)
        assertEquals(2, previewBack.stats.gapCount)
        assertEquals(18, previewBack.countdown.timedPlan!!.budgetSeconds)
        assertEquals(listOf(13L, 14L), previewBack.countdown.timedPlan!!.suggestions.single().shots.map { it.slotId })
        assertTrue(previewBack.countdown.minimalChoices.isEmpty())
        assertEquals(listOf(100L, 101L, 102L), previewBack.draftPlan.clips.map { it.clipId })
    }

    @Test
    fun `confirmed slot swap keeps countdown settled time and only replaces confirmed material`() {
        val five = fiveShotTwoGap()
        val altWindow = clip(
            id = 105L, type = ShotType.MEDIUM, durationMs = 4_200L, trimEndMs = 4_200L, includeInEdit = false,
            voiceNote = "另一个窗边镜头", filePath = "/tmp/fa_alt_window.mp4"
        )
        val fixtureBefore = five.copy(clips = five.clips + altWindow)
        val planBefore = planOf(fixtureBefore)
        val fake = FakeClock(0L)
        val controller = AnimaticCountdownController { fake.now }
        controller.start(projectId, 30)
        fake.advance(19_000L)
        val settled = controller.recalc(projectId)

        // 换片预览（未确认）：计时剩余仍 11 秒，草稿仍用旧素材 100。
        val previewBefore = previewAt(
            fixtureBefore, planBefore,
            AnimaticSession(projectId, budgetSeconds = 30, swapPreview = mapOf(11L to 105L), activeSlotId = 11L),
            settled, fake.now
        )
        assertEquals(11, previewBefore.countdown.timedPlan!!.budgetSeconds)
        assertEquals(listOf(100L, 101L, 102L), previewBefore.draftPlan.clips.map { it.clipId })

        // 统一引擎确认换片。
        val replaced = ShotGoalEngine.planReplaceConfirmedForSlot(
            clips = fixtureBefore.clips, slots = five.slots, state = ShotGoalProjectState(targets = five.targets),
            slotId = 11L, newClipId = 105L, nowMs = fake.now
        )
        assertTrue(replaced.outcome is ShotGoalActionOutcome.Confirmed)
        // 换片确认后：105 成为窗边已确认素材；旧素材 100 仍挂在同一分镜但不再是已确认目标（不进入草稿）。
        val clipsAfter = fixtureBefore.clips.map {
            if (it.id == 105L) it.copy(slotId = 11L) else it
        }
        val fixtureAfter = Fixture(five.slots, clipsAfter, five.facts, replaced.state.targets)
        val planAfter = planOf(fixtureAfter)

        // 计时不因换片重置：剩余仍 11 秒；建议按 11 秒重算：下一镜插座 8 秒 + 沿用门头照片最小选择。
        val previewAfter = previewAt(
            fixtureAfter, planAfter,
            AnimaticSession(projectId, budgetSeconds = 30, activeSlotId = 11L), settled, fake.now
        )
        val view = previewAfter.countdown
        assertEquals(11_000L, view.settledRemainingMs)
        assertEquals(AnimaticCountdownSettleReason.RECALC, view.snapshot.lastSettleReason)
        assertEquals(11, view.timedPlan!!.budgetSeconds)
        assertEquals(AnimaticNextStepKind.SHOOT, view.nextStep!!.kind)
        assertEquals(13L, view.nextStep!!.slotId)
        assertTrue(view.minimalChoices.any { it.kind == AnimaticNextStepKind.USE_EXISTING && it.slotId == 10L && it.clipId == 103L })
        // 已确认槽位换片：草稿里窗边改为 105（4.2 秒），旧素材 100 不再进入；已确认 3 镜与 2 处缺口不变。
        val window = previewAfter.items.first { it.slotId == 11L }
        assertEquals(105L, window.clipId)
        assertEquals(4_200L, window.realDurationMs)
        assertEquals(3, previewAfter.stats.realCount)
        assertEquals(2, previewAfter.stats.gapCount)
        assertEquals(listOf(105L, 101L, 102L), previewAfter.draftPlan.clips.map { it.clipId })
        assertEquals(3, view.confirmedKeptCount)
    }

    // ------------------------------------------------------------------
    // 4. 固定项超预算 / 空素材 / 重复返回 / 重置 / 超时 / 事件重算
    // ------------------------------------------------------------------

    @Test
    fun `pinned item over remaining budget stays pinned and shows minimal choices instead of overrunning`() {
        val five = fiveShotTwoGap() // 门头 9 秒（有照片替代 103）、插座 8 秒
        val plan = planOf(five)
        val fake = FakeClock(0L)
        val controller = AnimaticCountdownController { fake.now }
        controller.start(projectId, 30)
        fake.advance(25_000L) // 剩 5 秒
        val settled = controller.recalc(projectId)
        assertEquals(5_000L, settled.settledRemainingMs)

        val session = AnimaticSession(projectId, budgetSeconds = 30, pinnedSlotId = 10L)
        val preview = previewAt(five, plan, session, settled, fake.now)
        val view = preview.countdown
        // 固定项保留（不被静默取消），且不推荐 9 秒 > 5 秒的超时组合。
        assertEquals(10L, preview.session.pinnedSlotId)
        assertEquals(10L, view.timedPlan!!.pinnedSlotId)
        assertTrue(view.timedPlan!!.suggestions.isEmpty())
        assertTrue(view.timedPlan!!.budgetInsufficient)
        assertTrue(view.pinnedKept)
        assertTrue(view.pinnedOverBudget)
        assertTrue(view.timedPlan!!.noSuggestionReason!!.contains("固定项「门头与街道远景」"))
        assertTrue(view.timedPlan!!.noSuggestionReason!!.contains("超过还可拍 5 秒"))
        // 剩余不足：最小选择包含沿用已有照片（需先取消固定）、沿用原画、结束。
        assertTrue(view.minimalChoices.map { it.kind }.containsAll(listOf(
            AnimaticNextStepKind.USE_EXISTING, AnimaticNextStepKind.KEEP_ORIGINAL, AnimaticNextStepKind.END
        )))
        val useExisting = view.minimalChoices.first { it.kind == AnimaticNextStepKind.USE_EXISTING }
        assertEquals(10L, useExisting.slotId)
        assertEquals(103L, useExisting.clipId)
        assertTrue(useExisting.detail.contains("取消固定"))
        assertEquals(listOf(10L, 11L, 12L, 13L, 14L), preview.items.map { it.slotId })
        assertEquals(3, view.confirmedKeptCount)

        // 取消固定后仍剩 5 秒：补拍放不下，但可沿用照片（0 秒）。
        val unpinned = previewAt(five, plan, session.copy(pinnedSlotId = null), settled, fake.now).countdown
        val unpinnedPlan = unpinned.timedPlan!!
        assertNull(unpinnedPlan.pinnedSlotId)
        assertFalse(unpinned.pinnedKept)
        assertEquals(listOf(103L), unpinnedPlan.suggestions.single().substituteUses.map { it.clipId })
        assertTrue(unpinnedPlan.suggestions.single().shots.isEmpty())
    }

    @Test
    fun `empty material project keeps countdown honest with no clip count and minimal choices`() {
        val slots = listOf(
            slot(10L, 0, ShotType.WIDE, "门头与街道远景"),
            slot(11L, 1, ShotType.CLOSE_UP, "拉花特写"),
            slot(12L, 2, ShotType.TALKING, "现场评价")
        )
        val empty = Fixture(slots, emptyList())
        val plan = planOf(empty)
        val fake = FakeClock(0L)
        val controller = AnimaticCountdownController { fake.now }
        controller.start(projectId, 30)
        fake.advance(19_000L)
        val settled = controller.recalc(projectId)

        val preview = previewAt(empty, plan, AnimaticSession(projectId, budgetSeconds = 30), settled, fake.now)
        val view = preview.countdown
        assertEquals(11, view.settledRemainingSeconds)
        assertEquals(0, view.confirmedKeptCount)
        val timed = view.timedPlan!!
        // 11 秒：按 06 排序先放门头 9 秒（余 2 秒），拉花 8 秒、评价 10 秒都放不下。
        assertEquals(listOf(10L), timed.suggestions.single().shots.map { it.slotId })
        assertEquals(9, timed.suggestions.single().totalShootSeconds)
        assertEquals(2, timed.suggestions.single().unfit.size)
        assertEquals(AnimaticNextStepKind.SHOOT, view.nextStep!!.kind)
        assertEquals(10L, view.nextStep!!.slotId)
        assertTrue(view.minimalChoices.any { it.kind == AnimaticNextStepKind.KEEP_ORIGINAL })
        assertTrue(view.minimalChoices.any { it.kind == AnimaticNextStepKind.END })
        assertFalse(preview.draftPlan.canGenerate)
        assertTrue(preview.draftPlan.blockedReason!!.contains("没有已确认的真实素材"))

        // 零槽位零素材：没有可补拍项，计时仍工作，直接剪辑建议不变。
        val none = Fixture(emptyList(), emptyList())
        val nonePlan = planOf(none)
        val nonePreview = previewAt(none, nonePlan, AnimaticSession(projectId, budgetSeconds = 30), settled, fake.now)
        assertEquals(11, nonePreview.countdown.settledRemainingSeconds)
        assertTrue(nonePreview.countdown.timedPlan!!.suggestions.isEmpty())
        assertTrue(nonePreview.countdown.timedPlan!!.noSuggestionReason!!.contains("尚未生成分镜槽位"))
        assertTrue(nonePreview.countdown.minimalChoices.isEmpty())
        assertFalse(nonePreview.draftPlan.canGenerate)
        assertEquals(0, nonePreview.countdown.confirmedKeptCount)
    }

    @Test
    fun `repeated return settles are idempotent and mismatch project actions are ignored`() {
        val fake = FakeClock(0L)
        val controller = AnimaticCountdownController { fake.now }
        controller.start(projectId, 30)
        fake.advance(19_000L)
        val first = controller.settle(projectId, AnimaticCountdownSettleReason.RESULT_RETURN)
        val second = controller.settle(projectId, AnimaticCountdownSettleReason.RESULT_RETURN)
        assertEquals(first.settledRemainingMs, second.settledRemainingMs)
        assertEquals(11_000L, second.settledRemainingMs)
        assertEquals(19_000L, second.settledElapsedMs)
        assertEquals(first.settleSequence + 1, second.settleSequence)
        // 未开始 / 已停止态的 settle 不产生变化（重复返回不会重置或重复计时）。
        val idle = AnimaticCountdownEngine.idle(projectId)
        assertEquals(idle, AnimaticCountdownEngine.settle(idle, fake.now, AnimaticCountdownSettleReason.RESULT_RETURN))
        val stopped = AnimaticCountdownEngine.normalizeForProject(first, 2L, fake.now)
        assertEquals(stopped, AnimaticCountdownEngine.settle(stopped, fake.now + 3_000L, AnimaticCountdownSettleReason.RECALC))
        // 来自其它工程的暂停 / 重算请求被忽略。
        controller.pause(projectId = 99L)
        controller.recalc(projectId = 99L)
        assertEquals(AnimaticCountdownPhase.RUNNING, controller.state.value.phase)
        assertEquals(second, controller.state.value)
    }

    @Test
    fun `reset returns to static mode with original budget suggestions and order`() {
        val five = fiveShotTwoGap()
        val plan = planOf(five)
        val fake = FakeClock(0L)
        val controller = AnimaticCountdownController { fake.now }
        controller.start(projectId, 30)
        fake.advance(19_000L)
        controller.recalc(projectId)
        assertEquals(11, controller.state.value.settledRemainingSeconds)

        val reset = controller.reset(projectId)
        assertEquals(AnimaticCountdownPhase.IDLE, reset.phase)
        assertEquals(0L, reset.settledElapsedMs)
        assertEquals(0L, reset.settledRemainingMs)
        assertFalse(reset.isActive)
        val preview = previewAt(five, plan, AnimaticSession(projectId, budgetSeconds = 30), reset, fake.now)
        assertFalse(preview.countdown.active)
        assertNull(preview.countdown.timedPlan)
        assertEquals(AnimaticPreviewEngine.planBudget(plan, 30), preview.budgetPlan)
        assertEquals(2, preview.budgetPlan.recommendationCount)

        // 重置后再次开始：从 0 计时（不累加旧已用时间）。
        val restarted = controller.start(projectId, 30)
        assertEquals(AnimaticCountdownPhase.RUNNING, restarted.phase)
        assertEquals(0L, restarted.settledElapsedMs)
        assertEquals(30_000L, restarted.settledRemainingMs)
        assertEquals(AnimaticCountdownSettleReason.START, restarted.lastSettleReason)
        assertEquals(reset.settleSequence + 1, restarted.settleSequence)
    }

    @Test
    fun `overtime keeps counting allows continuing and settles to zero with minimal choices`() {
        val hard = fiveShotTwoHardGaps()
        val plan = planOf(hard)
        val fake = FakeClock(0L)
        val controller = AnimaticCountdownController { fake.now }
        controller.start(projectId, 30)
        fake.advance(32_000L)
        val settled = controller.settle(projectId, AnimaticCountdownSettleReason.RECALC)

        assertEquals(AnimaticCountdownPhase.RUNNING, settled.phase) // 超时不会自动停止 / 打断
        assertEquals(32_000L, settled.settledElapsedMs)
        assertEquals(0L, settled.settledRemainingMs)
        assertEquals(0, settled.settledRemainingSeconds)
        assertEquals(2_000L, settled.settledOvertimeMs)
        assertEquals(30_000L, settled.budgetMs)

        val preview = previewAt(hard, plan, AnimaticSession(projectId, budgetSeconds = 30), settled, fake.now)
        val view = preview.countdown
        assertTrue(view.active)
        assertEquals(2_000L, view.settledOvertimeMs)
        assertEquals(0, view.timedPlan!!.budgetSeconds)
        assertTrue(view.timedPlan!!.suggestions.isEmpty())
        assertTrue(view.timedPlan!!.budgetInsufficient)
        assertTrue(view.timedPlan!!.noSuggestionReason!!.contains("还可拍 0 秒"))
        assertTrue(view.statusLine.contains("超出 2.0 秒"))
        assertTrue(view.statusLine.contains("可继续"))
        assertTrue(view.noteLine.contains("不会自动停止计时或打断拍摄"))
        assertTrue(view.minimalChoices.any { it.kind == AnimaticNextStepKind.KEEP_ORIGINAL })
        assertTrue(view.minimalChoices.any { it.kind == AnimaticNextStepKind.END })

        // 超时后继续走时：仍为 RUNNING，实时超时增长，不会自动重置或弹走。
        fake.advance(8_000L)
        assertEquals(AnimaticCountdownPhase.RUNNING, controller.state.value.phase)
        assertEquals(10_000L, controller.state.value.overtimeMsAt(fake.now))
        val again = controller.recalc(projectId)
        assertEquals(0, again.settledRemainingSeconds)
        assertEquals(10_000L, again.settledOvertimeMs)
        assertTrue(again.settleSequence > settled.settleSequence)
        // 超时不清除已确认素材 / 草稿能力。
        assertEquals(listOf(100L, 101L, 102L), preview.draftPlan.clips.map { it.clipId })
        assertTrue(preview.draftPlan.canGenerate)
    }

    @Test
    fun `skip restore recalc events recompute remaining and time between events never changes recommendation`() {
        val hard = fiveShotTwoHardGaps()
        val plan = planOf(hard)
        val fake = FakeClock(0L)
        val controller = AnimaticCountdownController { fake.now }
        controller.start(projectId, 30)

        fake.advance(10_000L)
        val skipped = controller.settle(projectId, AnimaticCountdownSettleReason.SKIP)
        assertEquals(20_000L, skipped.settledRemainingMs)
        assertEquals(AnimaticCountdownSettleReason.SKIP, skipped.lastSettleReason)

        fake.advance(3_000L)
        // 没有事件：实时剩余 17 秒，但建议仍按上次结算的 20 秒。
        val between = previewAt(
            hard, plan,
            AnimaticSession(projectId, budgetSeconds = 30, skippedSlotIds = setOf(12L)),
            skipped, fake.now
        ).countdown
        assertEquals(20, between.timedPlan!!.budgetSeconds)
        assertEquals(17_000L, between.liveRemainingMs)

        val restored = controller.settle(projectId, AnimaticCountdownSettleReason.RESTORE)
        assertEquals(17_000L, restored.settledRemainingMs)
        assertEquals(17, restored.settledRemainingSeconds)
        assertEquals(AnimaticCountdownSettleReason.RESTORE, restored.lastSettleReason)

        fake.advance(1_000L)
        val recalculated = controller.recalc(projectId)
        assertEquals(16_000L, recalculated.settledRemainingMs)
        assertEquals(AnimaticCountdownSettleReason.RECALC, recalculated.lastSettleReason)
        val view = previewAt(hard, plan, AnimaticSession(projectId, budgetSeconds = 30), recalculated, fake.now).countdown
        // 16 秒：插座 8 + 评价 10 = 18 > 16，只能排插座 8（余 8，评价 10 放不下）。
        assertEquals(listOf(13L), view.timedPlan!!.suggestions.single().shots.map { it.slotId })
        assertEquals(8, view.timedPlan!!.suggestions.single().totalShootSeconds)
        assertTrue(view.minimalChoices.any { it.kind == AnimaticNextStepKind.KEEP_ORIGINAL })
        assertTrue(view.minimalChoices.any { it.kind == AnimaticNextStepKind.END })
        // 试看跳过不改变原顺序 / 缺口 / 已确认素材。
        assertEquals(listOf(10L, 11L, 12L, 13L, 14L), view.let { previewAt(hard, plan, AnimaticSession(projectId, budgetSeconds = 30), recalculated, fake.now) }.items.map { it.slotId })
    }

    @Test
    fun `project switch and process recreation stop or reset countdown explicitly`() {
        val fake = FakeClock(0L)
        val controller = AnimaticCountdownController { fake.now }
        controller.start(projectId, 30)
        fake.advance(12_000L)

        // 切工程：不把旧计时带入新工程，也不允许切回来恢复；保留已用时长供说明，但计时停止。
        val switched = AnimaticCountdownEngine.normalizeForProject(controller.state.value, 2L, fake.now)
        assertEquals(AnimaticCountdownPhase.STOPPED, switched.phase)
        assertEquals(2L, switched.projectId)
        assertEquals(AnimaticCountdownStopReason.PROJECT_SWITCHED, switched.stopReason)
        assertEquals(12_000L, switched.settledElapsedMs)
        assertEquals(18_000L, switched.settledRemainingMs)
        assertFalse(switched.isActive)
        // 幂等：同工程 STOPPED 不会被当成可恢复。
        assertEquals(switched, AnimaticCountdownEngine.normalizeForProject(switched, 2L, fake.now + 5_000L))

        // 新工程的预览：明确已停止，不显示按耗时的建议，静态方案照旧。
        val fixture2 = fiveShotTwoHardGaps(pid = 2L)
        val plan2 = planOf(fixture2, pid = 2L)
        val stoppedPreview = previewAt(fixture2, plan2, AnimaticSession(2L, budgetSeconds = 30), switched, fake.now, pid = 2L)
        val view = stoppedPreview.countdown
        assertFalse(view.active)
        assertNull(view.timedPlan)
        assertEquals(AnimaticCountdownPhase.STOPPED, view.phase)
        assertNotNull(view.stoppedNotice)
        assertTrue(view.stoppedNotice!!.contains("已停止"))
        assertTrue(view.stoppedNotice!!.contains("切换工程"))
        assertTrue(view.statusLine.contains("已停止"))
        assertEquals(AnimaticPreviewEngine.planBudget(plan2, 30), stoppedPreview.budgetPlan)

        // 新工程里重新开始计时才离开已停止态。
        val restarted = AnimaticCountdownEngine.start(switched, 2L, 15, fake.now)
        assertEquals(AnimaticCountdownPhase.RUNNING, restarted.phase)
        assertEquals(15, restarted.budgetSeconds)
        assertEquals(AnimaticCountdownSettleReason.START, restarted.lastSettleReason)

        // 进程重建：控制器不持久化 → 全新控制器为未开始静态模式，并明确提示不会恢复。
        val recreated = AnimaticCountdownController { fake.now }
        assertEquals(AnimaticCountdownPhase.IDLE, recreated.state.value.phase)
        assertFalse(recreated.state.value.isActive)
        val hard = fiveShotTwoHardGaps()
        val plan = planOf(hard)
        val recreatedView = previewAt(hard, plan, AnimaticSession(projectId, budgetSeconds = 30), recreated.state.value, fake.now).countdown
        assertEquals(AnimaticCountdownPhase.IDLE, recreatedView.phase)
        assertNull(recreatedView.timedPlan)
        assertTrue(recreatedView.noteLine.contains("进程重建后不会恢复"))
        assertTrue(recreatedView.startNote.contains("静态模式"))
        assertEquals(AnimaticPreviewEngine.planBudget(plan, 30), AnimaticPreviewEngine.planBudget(plan, recreatedView.budgetSeconds))
    }

    // ------------------------------------------------------------------
    // 5. 读屏 / 持久化 / 录制生命周期的静态边界
    // ------------------------------------------------------------------

    @Test
    fun `countdown ticker is hidden from per second screen reader announcements and adds no persistence or recording hooks`() {
        val dialog = source("ui/screens/AnimaticPreviewDialog.kt")
        // 每秒变化的实时倒计时只在独立小组件里，并从读屏树隐藏；不设置 liveRegion。
        assertTrue(dialog.contains("LiveCountdownLine"))
        assertTrue(dialog.contains("clearAndSetSemantics"))
        assertFalse(dialog.contains("liveRegion"))
        assertFalse(dialog.contains("LiveRegionMode"))
        assertFalse(dialog.contains("semantics { liveRegion"))
        // 结算后的剩余 / 下一镜 / 估算依据只在事件结算时变化，可被读屏按焦点读取。
        assertTrue(dialog.contains("onCountdownRecalc"))
        assertTrue(dialog.contains("点击重算"))
        assertTrue(dialog.contains("nextStepSummary"))
        assertTrue(dialog.contains("basisLine"))

        // 倒计时引擎 / 控制器 / VM：不写数据库 / 偏好 / 文件，不新增网络 / 定位，不碰录制与相机 / 后台服务。
        listOf(
            "animatic/AnimaticCountdownEngine.kt",
            "animatic/AnimaticCountdownController.kt",
            "ui/MainViewModelAnimatic.kt"
        ).forEach { rel ->
            val text = source(rel)
            listOf(
                "SharedPreferences", "CueDatabase", "dao.", "FileOutputStream", "FileWriter", "MediaRecorder",
                "CameraX", "androidx.camera", "startService", "startForeground", "Service("
            ).forEach { token ->
                assertFalse("$rel 不应包含 $token", text.contains(token))
            }
            listOf("http://", "https://", "okhttp", "Socket(", "LocationManager").forEach { token ->
                assertFalse("$rel 不应包含 $token", text.contains(token))
            }
        }
        // 单调时钟：引擎只接受注入时间（不含 System.* / currentTimeMillis / nanoTime）；控制器默认只取 System.nanoTime。
        val engine = source("animatic/AnimaticCountdownEngine.kt")
        listOf("currentTimeMillis", "nanoTime", "System.", "delay(").forEach { token ->
            assertFalse("倒计时引擎不应包含 $token（只接受注入的单调时间，不逐秒循环）", engine.contains(token))
        }
        val controller = source("animatic/AnimaticCountdownController.kt")
        assertTrue(controller.contains("System.nanoTime() / 1_000_000L"))
        assertFalse(controller.contains("currentTimeMillis"))
        val vm = source("ui/MainViewModelAnimatic.kt")
        assertTrue(vm.contains("AnimaticCountdown"))
        // 倒计时只通过控制器取单调时间；VM 中仅保留既有换片确认时间戳回退（与本卡无关，未新增计时读取）。
        assertEquals(1, Regex("currentTimeMillis").findAll(vm).count())
        assertFalse(vm.contains("SharedPreferences"))

        // 全局版本 / Room schema 不变（与任务卡 09 静态断言同口径）；S06 候选冻结统一递增为 28 / 0.21.0；
        // D-01/D-02/D-03 修复后重新冻结（v0.21.1）统一递增为 29 / 0.21.1；
        // P08 候选集成（P01 + P03 + P04 + P05 + P06）统一递增为 30 / 0.22.0；
        // P08-r2 集成（FIX1 + FIX2）统一递增为 31 / 0.22.1；R 系列集成（R11–R15 + R17 + R18 + R19）统一递增为
        // 32 / 0.23.0（本断言随集成版本同步）。
        val gradle = repoFile("build.gradle.kts").readText(Charsets.UTF_8)
        assertTrue(gradle.contains("versionCode = 32"))
        assertTrue(gradle.contains("versionName = \"0.23.0\""))
        assertFalse(gradle.contains("versionCode = 31"))
        assertFalse(gradle.contains("versionName = \"0.22.1\""))
        val schema = repoFile("schemas/com.cuelens.app.data.CueDatabase/19.json").readText(Charsets.UTF_8)
        assertTrue(schema.contains("\"version\": 19"))
    }

    // ------------------------------------------------------------------
    // 静态文件辅助
    // ------------------------------------------------------------------

    private fun source(relative: String): String {
        val candidates = listOf(
            File("src/main/java/com/cuelens/app/$relative"),
            File("app/src/main/java/com/cuelens/app/$relative"),
            File("android/app/src/main/java/com/cuelens/app/$relative")
        )
        val file = candidates.firstOrNull { it.isFile }
            ?: generateSequence(File("").absoluteFile) { it.parentFile }
                .map { File(it, "android/app/src/main/java/com/cuelens/app/$relative") }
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
}
