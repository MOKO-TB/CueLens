package com.cuelens.app

import com.cuelens.app.command.VoiceCommandTargetResolver
import com.cuelens.app.command.VoiceSlotOption
import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.InMemoryKeyValueStore
import com.cuelens.app.data.ShotGoalStore
import com.cuelens.app.data.ShotSlotEntity
import com.cuelens.app.edge.PostShootGapReportBuilder
import com.cuelens.app.edge.ShotGapEngine
import com.cuelens.app.edge.ShotGoalEngine
import com.cuelens.app.edge.ShotGoalInput
import com.cuelens.app.edge.ShotGoalMutation
import com.cuelens.app.model.ConfirmedTarget
import com.cuelens.app.model.FeedbackCalibrationStore
import com.cuelens.app.model.NarrativePurpose
import com.cuelens.app.model.NextShotBasis
import com.cuelens.app.model.QualityLabel
import com.cuelens.app.model.ShotClaimSource
import com.cuelens.app.model.ShotGoal
import com.cuelens.app.model.ShotGoalActionOutcome
import com.cuelens.app.model.ShotGoalCodec
import com.cuelens.app.model.ShotGoalPlan
import com.cuelens.app.model.ShotGoalProjectState
import com.cuelens.app.model.ShotGoalRejectReason
import com.cuelens.app.model.ShotSize
import com.cuelens.app.model.ShotType
import com.cuelens.app.model.SlotGapStatus
import com.cuelens.app.model.SlotGoalStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 任务卡 02 · 统一各入口下一镜判断的回归测试（纯 JVM）。
 *
 * 验收场景（校园咖啡店）：同一工程设置「菜单特写」「拉花特写」「环境中景」「现场评价」：
 * - 仅一段未绑定的拉花特写不能使两项同时完成；
 * - 给环境中景加文字备注仍保留观测景别（中景 + 口述）；
 * - 手工纠正、删除、导入、撤销、复制、分割、移出时间线后逐一核对各入口（雷达 / 清单 / 语音 / 遥控与耳机读取的同一份计划）的槽位 ID；
 * - 重叠时间段默认只支持一个目标，用户明确复用时标明；
 * - 未入剪但已确认的镜头保留进度；无缺口时明确进入可选补拍。
 */
class ShotGoalUnifiedTest {

    private fun slot(
        id: Long,
        order: Int,
        type: ShotType,
        title: String = "槽位$id",
        guidance: String = "引导$id",
        isCompleted: Boolean = false
    ) = ShotSlotEntity(
        id = id,
        projectId = 1L,
        orderIndex = order,
        title = title,
        shotType = type.name,
        guidance = guidance,
        isCompleted = isCompleted
    )

    private fun clip(
        id: Long,
        type: ShotType,
        slotId: Long? = null,
        filePath: String = "/tmp/src_$id.mp4",
        durationMs: Long = 4_000L,
        trimStartMs: Long = 0L,
        trimEndMs: Long = durationMs,
        includeInEdit: Boolean = true,
        timelineOrder: Int = id.toInt(),
        capturedAt: Long = 1_000L + id,
        voiceNote: String = "",
        sharpness: Int = 88,
        stability: Int = 86,
        exposure: Int = 85,
        userShotType: String? = null,
        userQualityLabel: String? = null,
        thumbnailPath: String = ""
    ) = ClipEntity(
        id = id,
        projectId = 1L,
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
        thumbnailPath = thumbnailPath,
        trimStartMs = trimStartMs,
        trimEndMs = trimEndMs,
        userShotType = userShotType,
        userQualityLabel = userQualityLabel
    )

    private fun evaluate(
        slots: List<ShotSlotEntity>,
        clips: List<ClipEntity>,
        state: ShotGoalProjectState = ShotGoalProjectState(),
        lockedSlotId: Long? = null,
        calibration: FeedbackCalibrationStore = FeedbackCalibrationStore()
    ): ShotGoalPlan = ShotGoalEngine.evaluate(
        ShotGoalInput(
            projectId = 1L,
            slots = slots,
            clips = clips,
            state = state,
            lockedSlotId = lockedSlotId,
            calibration = calibration
        )
    )

    private fun applyClipUpdate(clip: ClipEntity, mutation: ShotGoalMutation): ClipEntity {
        var updated = clip
        mutation.clipSlotIdUpdate?.let { (id, slotId) -> if (id == clip.id) updated = updated.copy(slotId = slotId) }
        mutation.clipUserShotTypeUpdate?.let { (id, type) -> if (id == clip.id) updated = updated.copy(userShotType = type) }
        return updated
    }

    private fun voiceOptions(plan: ShotGoalPlan): List<VoiceSlotOption> = plan.slots.map { state ->
        VoiceSlotOption(
            id = state.slotId,
            title = state.title,
            orderIndex = state.orderIndex,
            isCompleted = state.goalConfirmed,
            covered = state.covered,
            confirmed = state.goalConfirmed
        )
    }

    /** 各入口（雷达 / 清单 / 语音 / 耳机与遥控读取的 nextShot）必须给出同一个槽位 ID。 */
    private fun assertEntriesAgree(
        plan: ShotGoalPlan,
        report: com.cuelens.app.model.PostShootGapReport,
        expectedNextSlotId: Long?,
        expectedOptionalRetake: Boolean
    ) {
        val radar = ShotGapEngine.toGapRadarState(plan)
        assertEquals("雷达下一镜", expectedNextSlotId, radar.nextSuggestedSlotId)
        assertEquals("雷达可选补拍标记", expectedOptionalRetake, radar.nextShotIsOptionalRetake)
        assertEquals("计划下一镜", expectedNextSlotId, plan.nextSuggestedSlotId)
        assertEquals("计划可选补拍标记", expectedOptionalRetake, plan.nextShotIsOptionalRetake)
        if (!expectedOptionalRetake) {
            assertEquals("清单首条缺口", expectedNextSlotId, report.missingItems.firstOrNull()?.slotId)
        } else {
            assertTrue("无缺口时清单不应再有缺口", report.missingItems.isEmpty())
        }
        val resolved = VoiceCommandTargetResolver.resolveLockTarget(
            slots = voiceOptions(plan),
            lockedSlotId = null,
            unifiedNextSlotId = radar.nextSuggestedSlotId,
            unifiedNextIsOptionalRetake = radar.nextShotIsOptionalRetake,
            unifiedNextBasisLabel = radar.nextShotBasisLabel
        )
        assertEquals("语音下一镜", expectedNextSlotId, resolved?.slotId)
        if (expectedOptionalRetake) {
            assertTrue("语音依据应标明可选补拍：${resolved?.basis}", resolved!!.basis.contains("可选补拍"))
        }
        // 报告条目的三态与计划一致
        report.items.forEach { item ->
            val state = plan.slots.first { it.slotId == item.slotId }
            assertEquals(state.goalConfirmed, item.goalConfirmed)
            assertEquals(state.inEdit, item.inEdit)
            assertEquals(state.hasMaterial, item.hasMaterial)
        }
    }

    // ------------------------------------------------------------------
    // 1) 验收场景：菜单特写 / 拉花特写 / 环境中景 / 现场评价
    // ------------------------------------------------------------------

    private val cafeSlots = listOf(
        slot(10L, 0, ShotType.CLOSE_UP, "菜单特写"),
        slot(11L, 1, ShotType.CLOSE_UP, "拉花特写"),
        slot(12L, 2, ShotType.MEDIUM, "环境中景"),
        slot(13L, 3, ShotType.TALKING, "现场评价")
    )

    @Test
    fun `acceptance - one unbound latte close-up cannot complete two close-up slots`() {
        val clips = listOf(
            clip(100L, ShotType.CLOSE_UP, filePath = "/tmp/latte.mp4", capturedAt = 1_100L),
            clip(101L, ShotType.MEDIUM, filePath = "/tmp/env.mp4", voiceNote = "窗边挺适合自习，但我坐的那排没看到插座", capturedAt = 1_200L)
        )
        val plan = evaluate(cafeSlots, clips)
        val byId = plan.slots.associateBy { it.slotId }

        // 未绑定拉花只成为「菜单特写」的候选（槽位顺序靠前），拉花特写仍然是缺口。
        assertEquals(SlotGoalStatus.CANDIDATE, byId.getValue(10L).status)
        assertTrue(byId.getValue(10L).candidateOnly)
        assertFalse("一段未绑定素材不得让两项同时完成", byId.getValue(11L).covered)
        assertEquals(SlotGoalStatus.MISSING, byId.getValue(11L).status)
        // 环境中景加文字备注仍保留观测景别为中景，并同时具备口述用途（自动推断、未确认）。
        assertEquals(SlotGoalStatus.CANDIDATE, byId.getValue(12L).status)
        assertTrue(byId.getValue(12L).goal.size == ShotSize.MEDIUM)
        assertEquals(SlotGoalStatus.MISSING, byId.getValue(13L).status)
        assertEquals(setOf(10L, 12L), plan.coveredSlotIds)
        assertEquals(emptySet<Long>(), plan.confirmedSlotIds)
        assertEquals(setOf(10L, 12L), plan.candidateSlotIds)
        assertEquals(listOf(11L, 13L), plan.missingSlotIds)
        assertEquals(11L, plan.nextSuggestedSlotId)
        assertEquals(NextShotBasis.GAP, plan.nextShot.basis)
        assertTrue(plan.radarMessage.contains("拉花特写"))

        val report = PostShootGapReportBuilder.fromPlan(1L, "校园咖啡店", plan)
        assertEntriesAgree(plan, report, expectedNextSlotId = 11L, expectedOptionalRetake = false)
        val menuItem = report.items.first { it.slotId == 10L }
        assertEquals(SlotGapStatus.COVERED, menuItem.status)
        assertFalse(menuItem.goalConfirmed)
        assertTrue(menuItem.candidateOnly)
        assertTrue("旧素材仅作候选，提示确认：${menuItem.advice}", menuItem.advice.contains("候选") && menuItem.advice.contains("确认"))
    }

    @Test
    fun `acceptance - manual correction retarget delete import and undo keep every entry on the same slot id`() {
        val latte = clip(100L, ShotType.CLOSE_UP, filePath = "/tmp/latte.mp4", capturedAt = 1_100L)
        val env = clip(101L, ShotType.MEDIUM, filePath = "/tmp/env.mp4", voiceNote = "窗边挺适合自习", capturedAt = 1_200L)
        var clips = listOf(latte, env)
        var state = ShotGoalProjectState()

        // 1) 换目标：把未绑定的拉花从「菜单特写」候选换到「拉花特写」（手工纠正目标）。
        val retarget = ShotGoalEngine.planChangeTarget(clips, cafeSlots, state, clipId = 100L, newSlotId = 11L, nowMs = 5_000L)
        assertTrue(retarget.outcome is ShotGoalActionOutcome.Confirmed)
        state = retarget.state
        clips = clips.map { applyClipUpdate(it, retarget) }
        var plan = evaluate(cafeSlots, clips, state)
        var report = PostShootGapReportBuilder.fromPlan(1L, "校园咖啡店", plan)
        assertEquals(setOf(11L), plan.confirmedSlotIds)
        assertEquals(setOf(11L), plan.inEditSlotIds)
        assertFalse("菜单特写不能因同一段拉花而完成", 10L in plan.coveredSlotIds)
        assertEquals(SlotGoalStatus.MISSING, plan.slots.first { it.slotId == 10L }.status)
        // 现场评价：中景 + 口述的素材在环境中景尚未确认时可作为口述候选；此处环境中景尚未占用候选（无确认），
        // 槽位顺序 12 在 13 前，因此环境中景先取得候选，现场评价仍是缺口。
        assertTrue(12L in plan.coveredSlotIds)
        assertFalse(13L in plan.coveredSlotIds)
        assertEquals(10L, plan.nextSuggestedSlotId)
        assertEntriesAgree(plan, report, expectedNextSlotId = 10L, expectedOptionalRetake = false)

        // 2) 确认环境中景（中景 + 口述素材），现场评价仍缺；下一步应指向现场评价。
        val confirmEnv = ShotGoalEngine.planConfirmTarget(clips, cafeSlots, state, clipId = 101L, slotId = 12L, nowMs = 5_100L)
        assertTrue(confirmEnv.outcome is ShotGoalActionOutcome.Confirmed)
        state = confirmEnv.state
        clips = clips.map { applyClipUpdate(it, confirmEnv) }
        plan = evaluate(cafeSlots, clips, state)
        report = PostShootGapReportBuilder.fromPlan(1L, "校园咖啡店", plan)
        assertEquals(setOf(11L, 12L), plan.confirmedSlotIds)
        assertEquals(setOf(11L, 12L), plan.inEditSlotIds)
        assertEquals(listOf(10L, 13L), plan.missingSlotIds)
        assertEntriesAgree(plan, report, expectedNextSlotId = 10L, expectedOptionalRetake = false)

        // 3) 同一段「中景 + 口述」素材用于现场评价：默认重叠需明确复用。
        val conflict = ShotGoalEngine.planConfirmTarget(clips, cafeSlots, state, clipId = 101L, slotId = 13L, nowMs = 5_200L)
        assertTrue(conflict.outcome is ShotGoalActionOutcome.NeedsExplicitReuse)
        val reuse = ShotGoalEngine.planConfirmTarget(clips, cafeSlots, state, clipId = 101L, slotId = 13L, allowReuse = true, nowMs = 5_300L)
        assertTrue(reuse.outcome is ShotGoalActionOutcome.Confirmed)
        assertTrue((reuse.outcome as ShotGoalActionOutcome.Confirmed).reused)
        state = reuse.state
        plan = evaluate(cafeSlots, clips, state)
        report = PostShootGapReportBuilder.fromPlan(1L, "校园咖啡店", plan)
        assertEquals(setOf(11L, 12L, 13L), plan.confirmedSlotIds)
        assertEquals(setOf(12L, 13L), plan.reusedSlotIds)
        assertTrue(plan.slots.first { it.slotId == 12L }.reuseClipIds.contains(101L))
        assertTrue(plan.slots.first { it.slotId == 13L }.reuseClipIds.contains(101L))
        val reuseItem = report.items.first { it.slotId == 13L }
        assertTrue("明确复用应在清单标明：${reuseItem.advice}", reuseItem.advice.contains("复用"))
        assertEquals(listOf(10L), plan.missingSlotIds)
        assertEntriesAgree(plan, report, expectedNextSlotId = 10L, expectedOptionalRetake = false)

        // 4) 导入一段新的菜单特写素材：未绑定时成为候选，确认后四个目标全部达成，进入可选补拍。
        val imported = clip(102L, ShotType.CLOSE_UP, filePath = "/tmp/import_menu.mp4", capturedAt = 1_300L, timelineOrder = 2)
        clips = clips + imported
        plan = evaluate(cafeSlots, clips, state)
        assertEquals(SlotGoalStatus.CANDIDATE, plan.slots.first { it.slotId == 10L }.status)
        val confirmMenu = ShotGoalEngine.planConfirmTarget(clips, cafeSlots, state, clipId = 102L, slotId = 10L, nowMs = 5_400L)
        assertTrue(confirmMenu.outcome is ShotGoalActionOutcome.Confirmed)
        state = confirmMenu.state
        clips = clips.map { applyClipUpdate(it, confirmMenu) }
        plan = evaluate(cafeSlots, clips, state)
        report = PostShootGapReportBuilder.fromPlan(1L, "校园咖啡店", plan)
        assertEquals(setOf(10L, 11L, 12L, 13L), plan.confirmedSlotIds)
        assertEquals(setOf(10L, 11L, 12L, 13L), plan.inEditSlotIds)
        assertTrue(plan.missingSlotIds.isEmpty())
        assertTrue(plan.nextShotIsOptionalRetake)
        assertTrue(plan.radarMessage.contains("已齐备") && plan.radarMessage.contains("可选补拍"))
        assertEntriesAgree(plan, report, expectedNextSlotId = plan.optionalRetakeSlotId, expectedOptionalRetake = true)

        // 5) 删除菜单特写素材（导入的片段）：目标重新成为缺口，其余入口立即一致指向菜单特写。
        clips = clips.filterNot { it.id == 102L }
        plan = evaluate(cafeSlots, clips, state)
        report = PostShootGapReportBuilder.fromPlan(1L, "校园咖啡店", plan)
        assertEquals(listOf(10L), plan.missingSlotIds)
        assertEntriesAgree(plan, report, expectedNextSlotId = 10L, expectedOptionalRetake = false)

        // 6) 撤销：删除前的片段恢复（同一来源 + 有效时间段），已确认目标自动恢复生效。
        clips = clips + imported
        plan = evaluate(cafeSlots, clips, state)
        report = PostShootGapReportBuilder.fromPlan(1L, "校园咖啡店", plan)
        assertTrue(plan.missingSlotIds.isEmpty())
        assertTrue(plan.nextShotIsOptionalRetake)
        assertEntriesAgree(plan, report, expectedNextSlotId = plan.optionalRetakeSlotId, expectedOptionalRetake = true)

        // 7) 手工纠正：把拉花特写片段的画质改成「建议补拍」后仍保留已确认进度，但清单标记低画质素材。
        clips = clips.map { if (it.id == 100L) it.copy(userQualityLabel = QualityLabel.NEEDS_RETAKE.name) else it }
        plan = evaluate(cafeSlots, clips, state)
        report = PostShootGapReportBuilder.fromPlan(1L, "校园咖啡店", plan)
        val latteState = plan.slots.first { it.slotId == 11L }
        assertTrue("已确认的目标不因后续画质标注而丢失进度", latteState.goalConfirmed)
        assertTrue(latteState.lowQualityClipIds.contains(100L))
        assertTrue(report.items.first { it.slotId == 11L }.lowQualityClipIds.contains(100L))
    }

    // ------------------------------------------------------------------
    // 2) 三态分开 + 保留未入剪但已确认的镜头进度
    // ------------------------------------------------------------------

    @Test
    fun `confirmed clip not in timeline keeps progress and is not reported as a gap`() {
        val slots = listOf(slot(10L, 0, ShotType.CLOSE_UP, "拉花特写"))
        val clip = clip(100L, ShotType.CLOSE_UP, includeInEdit = false, filePath = "/tmp/latte.mp4")
        val state = ShotGoalProjectState(
            targets = listOf(ConfirmedTarget("t-1", 1L, "/tmp/latte.mp4", 0L, 4_000L, 10L, confirmedAtMs = 1L))
        )
        val plan = evaluate(slots, listOf(clip), state)
        val st = plan.slots.single()
        assertEquals(SlotGoalStatus.CONFIRMED, st.status)
        assertTrue(st.hasMaterial)
        assertTrue(st.goalConfirmed)
        assertFalse("未入剪", st.inEdit)
        assertEquals(setOf(10L), plan.coveredSlotIds)
        assertEquals(setOf(10L), plan.confirmedSlotIds)
        assertTrue(plan.inEditSlotIds.isEmpty())
        assertTrue(plan.missingSlotIds.isEmpty())
        assertTrue(plan.nextShotIsOptionalRetake)
        assertTrue(plan.radarMessage.contains("可选补拍"))

        val report = PostShootGapReportBuilder.fromPlan(1L, "咖啡店", plan)
        val item = report.items.single()
        assertEquals(SlotGapStatus.COVERED, item.status)
        assertTrue(item.hasMaterial)
        assertTrue(item.goalConfirmed)
        assertFalse(item.inEdit)
        assertFalse(item.candidateOnly)
        assertTrue(report.missingItems.isEmpty())
        assertTrue("提示已保留进度：${item.advice}", item.advice.contains("保留") && item.advice.contains("未入剪"))
        assertEquals(1, report.confirmedSlots)
        assertEquals(0, report.inEditSlots)

        // 重新入剪后「已入剪」为 true。
        val included = clip.copy(includeInEdit = true)
        val plan2 = evaluate(slots, listOf(included), state)
        assertTrue(plan2.slots.single().inEdit)
        assertTrue(plan2.inEditSlotIds.contains(10L))
        val report2 = PostShootGapReportBuilder.fromPlan(1L, "咖啡店", plan2)
        assertTrue(report2.items.single().inEdit)
        assertTrue(report2.items.single().advice.contains("已入剪"))
        assertEquals(1, report2.inEditSlots)
    }

    @Test
    fun `three states are independent - candidate legacy confirmed and in-edit`() {
        val slots = listOf(
            slot(10L, 0, ShotType.CLOSE_UP, "候选"),
            slot(11L, 1, ShotType.CLOSE_UP, "已确认未入剪"),
            slot(12L, 2, ShotType.CLOSE_UP, "已确认已入剪")
        )
        val clips = listOf(
            clip(100L, ShotType.CLOSE_UP, filePath = "/tmp/c1.mp4"),
            clip(101L, ShotType.CLOSE_UP, slotId = 11L, includeInEdit = false, filePath = "/tmp/c2.mp4"),
            clip(102L, ShotType.CLOSE_UP, slotId = 12L, includeInEdit = true, filePath = "/tmp/c3.mp4")
        )
        val state = ShotGoalProjectState(
            targets = listOf(
                ConfirmedTarget("t-2", 1L, "/tmp/c2.mp4", 0L, 4_000L, 11L, confirmedAtMs = 2L),
                ConfirmedTarget("t-3", 1L, "/tmp/c3.mp4", 0L, 4_000L, 12L, confirmedAtMs = 3L)
            )
        )
        val plan = evaluate(slots, clips, state)
        val byId = plan.slots.associateBy { it.slotId }
        assertEquals(SlotGoalStatus.CANDIDATE, byId.getValue(10L).status)
        assertTrue(byId.getValue(10L).hasMaterial && !byId.getValue(10L).goalConfirmed && !byId.getValue(10L).inEdit)
        assertEquals(SlotGoalStatus.CONFIRMED, byId.getValue(11L).status)
        assertTrue(byId.getValue(11L).hasMaterial && byId.getValue(11L).goalConfirmed && !byId.getValue(11L).inEdit)
        assertEquals(SlotGoalStatus.CONFIRMED, byId.getValue(12L).status)
        assertTrue(byId.getValue(12L).hasMaterial && byId.getValue(12L).goalConfirmed && byId.getValue(12L).inEdit)
        assertEquals(setOf(10L, 11L, 12L), plan.coveredSlotIds)
        assertEquals(setOf(11L, 12L), plan.confirmedSlotIds)
        assertEquals(setOf(12L), plan.inEditSlotIds)
        assertEquals(setOf(10L), plan.candidateSlotIds)

        val report = PostShootGapReportBuilder.fromPlan(1L, "咖啡店", plan)
        val candidateItem = report.items.first { it.slotId == 10L }
        assertTrue(candidateItem.hasMaterial && !candidateItem.goalConfirmed && !candidateItem.inEdit)
        val notInEditItem = report.items.first { it.slotId == 11L }
        assertTrue(notInEditItem.hasMaterial && notInEditItem.goalConfirmed && !notInEditItem.inEdit)
        val inEditItem = report.items.first { it.slotId == 12L }
        assertTrue(inEditItem.hasMaterial && inEditItem.goalConfirmed && inEditItem.inEdit)
    }

    // ------------------------------------------------------------------
    // 3) 复制 / 分割 / 移出时间线 / 撤销：按来源与有效时间段重算
    // ------------------------------------------------------------------

    @Test
    fun `duplicate and timeline removal recompute in-edit by source and effective range`() {
        val slots = listOf(slot(10L, 0, ShotType.CLOSE_UP, "拉花特写"))
        val state = ShotGoalProjectState(
            targets = listOf(ConfirmedTarget("t-1", 1L, "/tmp/latte.mp4", 0L, 4_000L, 10L, confirmedAtMs = 1L))
        )
        val original = clip(100L, ShotType.CLOSE_UP, filePath = "/tmp/latte.mp4", timelineOrder = 0)
        // 复制片段：同一来源与有效时间段。
        val duplicate = original.copy(id = 101L, timelineOrder = 1, includeInEdit = false, capturedAt = 2_000L)

        var plan = evaluate(slots, listOf(original, duplicate), state)
        var st = plan.slots.single()
        assertTrue(st.goalConfirmed)
        assertTrue(st.inEdit)
        assertEquals(listOf(100L, 101L), st.confirmedClipIds)
        assertEquals(listOf(100L), st.inEditClipIds)

        // 移出原片（只留副本在时间线）：已确认进度保留，仍算已入剪（同一来源与时间段在时间线中）。
        plan = evaluate(slots, listOf(original.copy(includeInEdit = false), duplicate.copy(includeInEdit = true)), state)
        st = plan.slots.single()
        assertTrue(st.goalConfirmed)
        assertTrue(st.inEdit)
        assertEquals(listOf(101L), st.inEditClipIds)

        // 两段都移出时间线：保留「目标已确认」，但不再算已入剪。
        plan = evaluate(slots, listOf(original.copy(includeInEdit = false), duplicate.copy(includeInEdit = false)), state)
        st = plan.slots.single()
        assertTrue(st.goalConfirmed)
        assertFalse(st.inEdit)
        assertEquals(setOf(10L), plan.confirmedSlotIds)
        assertTrue(plan.inEditSlotIds.isEmpty())

        // 撤销（恢复原片入剪）：已入剪重新为 true，目标不丢。
        plan = evaluate(slots, listOf(original, duplicate), state)
        assertTrue(plan.slots.single().inEdit)
    }

    @Test
    fun `split recomputes owner and in-edit by effective range and retargeting split half needs explicit reuse`() {
        val slots = listOf(
            slot(10L, 0, ShotType.CLOSE_UP, "菜单特写"),
            slot(11L, 1, ShotType.CLOSE_UP, "拉花特写")
        )
        val state = ShotGoalProjectState(
            targets = listOf(ConfirmedTarget("t-1", 1L, "/tmp/latte.mp4", 0L, 4_000L, 10L, confirmedAtMs = 1L))
        )
        // 分割：左半 [0,1500) 右半 [1500,4000)，同一来源文件。
        val left = clip(100L, ShotType.CLOSE_UP, filePath = "/tmp/latte.mp4", trimStartMs = 0L, trimEndMs = 1_500L, timelineOrder = 0)
        val right = clip(101L, ShotType.CLOSE_UP, filePath = "/tmp/latte.mp4", trimStartMs = 1_500L, trimEndMs = 4_000L, timelineOrder = 1)

        var plan = evaluate(slots, listOf(left, right), state)
        var st = plan.slots.first { it.slotId == 10L }
        assertTrue(st.goalConfirmed)
        assertTrue(st.inEdit)
        assertEquals("归属取与确认区间重叠最多的片段", 101L, plan.resolvedTargets.first { it.target.slotId == 10L }.ownerClipId)
        assertEquals(listOf(101L, 100L), st.confirmedClipIds)
        assertEquals(setOf(100L, 101L), st.inEditClipIds.toSet())

        // 等分：归属平局时取时间线靠前的片段。
        val leftEven = left.copy(trimEndMs = 2_000L)
        val rightEven = right.copy(trimStartMs = 2_000L)
        plan = evaluate(slots, listOf(leftEven, rightEven), state)
        assertEquals(100L, plan.resolvedTargets.first { it.target.slotId == 10L }.ownerClipId)

        // 只把右半留在时间线（左半移出）：仍算已入剪；两半都移出则只保留已确认。
        plan = evaluate(slots, listOf(left.copy(includeInEdit = false), right), state)
        assertTrue(plan.slots.first { it.slotId == 10L }.inEdit)
        plan = evaluate(slots, listOf(left.copy(includeInEdit = false), right.copy(includeInEdit = false)), state)
        st = plan.slots.first { it.slotId == 10L }
        assertTrue(st.goalConfirmed)
        assertFalse(st.inEdit)

        // 把分割后的右半换到拉花特写：与菜单特写的已确认区间重叠，默认需明确复用。
        val conflict = ShotGoalEngine.planChangeTarget(listOf(left, right), slots, state, clipId = 101L, newSlotId = 11L, nowMs = 7_000L)
        assertTrue(conflict.outcome is ShotGoalActionOutcome.NeedsExplicitReuse)
        val reuse = ShotGoalEngine.planChangeTarget(listOf(left, right), slots, state, clipId = 101L, newSlotId = 11L, allowReuse = true, nowMs = 7_100L)
        assertTrue(reuse.outcome is ShotGoalActionOutcome.Confirmed)
        plan = evaluate(slots, listOf(left, right), reuse.state)
        assertEquals(setOf(10L, 11L), plan.confirmedSlotIds)
        assertEquals(setOf(10L, 11L), plan.reusedSlotIds)
        assertTrue(plan.slots.first { it.slotId == 11L }.reuseClipIds.contains(101L))

        // 裁剪到确认区间之外：关联失效（缺口重新打开）；撤销恢复裁剪后重新生效。
        val subRangeState = ShotGoalProjectState(
            targets = listOf(ConfirmedTarget("t-sub", 1L, "/tmp/latte.mp4", 1_000L, 3_000L, 10L, confirmedAtMs = 1L))
        )
        val trimmedAway = listOf(
            clip(100L, ShotType.CLOSE_UP, filePath = "/tmp/latte.mp4", trimStartMs = 0L, trimEndMs = 500L, timelineOrder = 0),
            clip(101L, ShotType.CLOSE_UP, filePath = "/tmp/latte.mp4", trimStartMs = 500L, trimEndMs = 900L, timelineOrder = 1)
        )
        plan = evaluate(slots, trimmedAway, subRangeState)
        val trimmedSlot = plan.slots.first { it.slotId == 10L }
        assertFalse("有效时间段不再与确认区间重叠时关联失效", trimmedSlot.goalConfirmed)
        // 关联失效后素材退回「未绑定候选」，不再计入「目标已确认」；两个特写槽位都只剩候选，没有任何已确认进度。
        assertEquals(SlotGoalStatus.CANDIDATE, trimmedSlot.status)
        assertTrue(trimmedSlot.candidateOnly)
        assertTrue(plan.confirmedSlotIds.isEmpty())
        assertTrue(plan.missingSlotIds.isEmpty())
        assertTrue(plan.slots.all { it.candidateOnly })
        plan = evaluate(slots, listOf(left, right), subRangeState)
        assertTrue("撤销恢复裁剪后关联重新生效", plan.slots.first { it.slotId == 10L }.goalConfirmed)
        assertTrue(plan.slots.first { it.slotId == 10L }.inEdit)
    }

    @Test
    fun `deleting every clip of a source makes the target inactive until undo restores it`() {
        val slots = listOf(slot(10L, 0, ShotType.CLOSE_UP, "拉花特写"))
        val state = ShotGoalProjectState(
            targets = listOf(ConfirmedTarget("t-1", 1L, "/tmp/latte.mp4", 0L, 4_000L, 10L, confirmedAtMs = 1L))
        )
        val clip = clip(100L, ShotType.CLOSE_UP, filePath = "/tmp/latte.mp4")
        val before = evaluate(slots, listOf(clip), state)
        assertTrue(before.slots.single().goalConfirmed)
        assertTrue(before.resolvedTargets.single().activeClipIds.isNotEmpty())

        val deleted = evaluate(slots, emptyList(), state)
        assertFalse(deleted.slots.single().goalConfirmed)
        assertEquals(SlotGoalStatus.MISSING, deleted.slots.single().status)
        assertEquals(listOf(10L), deleted.missingSlotIds)
        assertNull("关联记录保留但无片段时不生效", deleted.resolvedTargets.single().ownerClipId)

        // 撤销删除（片段恢复）：同一来源与有效时间段让确认自动重新生效。
        val restored = evaluate(slots, listOf(clip), state)
        assertTrue(restored.slots.single().goalConfirmed)
        assertTrue(restored.slots.single().inEdit)
    }

    // ------------------------------------------------------------------
    // 4) 确认 / 换目标 / 移除关联：错配与低画质不同文案、明确复用、移除候选
    // ------------------------------------------------------------------

    @Test
    fun `confirm rejects mismatch and low quality with different copy`() {
        val slots = listOf(slot(10L, 0, ShotType.CLOSE_UP, "拉花特写"))
        val wideGood = clip(100L, ShotType.WIDE, filePath = "/tmp/wide.mp4")
        val lowQuality = clip(101L, ShotType.CLOSE_UP, filePath = "/tmp/blur.mp4", sharpness = 20, stability = 30, exposure = 25)

        val mismatch = ShotGoalEngine.planConfirmTarget(listOf(wideGood, lowQuality), slots, ShotGoalProjectState(), clipId = 100L, slotId = 10L, nowMs = 1L)
        assertTrue(mismatch.outcome is ShotGoalActionOutcome.Rejected)
        val mismatchOutcome = mismatch.outcome as ShotGoalActionOutcome.Rejected
        assertEquals(ShotGoalRejectReason.MISMATCH, mismatchOutcome.reason)
        assertTrue("错配文案：${mismatchOutcome.message}", mismatchOutcome.message.contains("拒绝错配") && mismatchOutcome.message.contains("检查目标"))
        assertFalse(mismatchOutcome.message.contains("画质偏低"))
        assertTrue(mismatch.state.targets.isEmpty())

        val low = ShotGoalEngine.planConfirmTarget(listOf(wideGood, lowQuality), slots, ShotGoalProjectState(), clipId = 101L, slotId = 10L, nowMs = 2L)
        assertTrue(low.outcome is ShotGoalActionOutcome.Rejected)
        val lowOutcome = low.outcome as ShotGoalActionOutcome.Rejected
        assertEquals(ShotGoalRejectReason.LOW_QUALITY, lowOutcome.reason)
        assertTrue("低画质文案：${lowOutcome.message}", lowOutcome.message.contains("画质偏低") && lowOutcome.message.contains("建议补拍"))
        assertNotEquals("拒绝错配与拒绝低画质必须使用不同文案", mismatchOutcome.message, lowOutcome.message)
        assertTrue(low.state.targets.isEmpty())

        // 画质被用户纠正为「可用」后可确认（即使自动分偏低）。
        val promoted = lowQuality.copy(userQualityLabel = QualityLabel.GOOD.name)
        val ok = ShotGoalEngine.planConfirmTarget(listOf(promoted), slots, ShotGoalProjectState(), clipId = 101L, slotId = 10L, nowMs = 3L)
        assertTrue(ok.outcome is ShotGoalActionOutcome.Confirmed)

        // 错配但用户检查目标后明确接受：接受后计入已确认。
        val accepted = ShotGoalEngine.planConfirmTarget(listOf(wideGood), slots, ShotGoalProjectState(), clipId = 100L, slotId = 10L, acceptMismatch = true, nowMs = 4L)
        assertTrue(accepted.outcome is ShotGoalActionOutcome.Confirmed)
        val plan = evaluate(slots, listOf(wideGood), accepted.state)
        assertTrue(plan.slots.single().goalConfirmed)
        assertTrue(plan.slots.single().inEdit)
    }

    @Test
    fun `overlapping interval supports one target by default and marks explicit reuse`() {
        val slots = listOf(
            slot(10L, 0, ShotType.CLOSE_UP, "菜单特写"),
            slot(11L, 1, ShotType.CLOSE_UP, "拉花特写")
        )
        val clip = clip(100L, ShotType.CLOSE_UP, filePath = "/tmp/menu.mp4")
        val first = ShotGoalEngine.planConfirmTarget(listOf(clip), slots, ShotGoalProjectState(), clipId = 100L, slotId = 10L, nowMs = 1L)
        assertTrue(first.outcome is ShotGoalActionOutcome.Confirmed)
        assertFalse((first.outcome as ShotGoalActionOutcome.Confirmed).reused)

        val blocked = ShotGoalEngine.planConfirmTarget(listOf(clip), slots, first.state, clipId = 100L, slotId = 11L, nowMs = 2L)
        assertTrue(blocked.outcome is ShotGoalActionOutcome.NeedsExplicitReuse)
        val prompt = blocked.outcome as ShotGoalActionOutcome.NeedsExplicitReuse
        assertEquals(10L, prompt.conflictingSlotId)
        assertEquals("菜单特写", prompt.conflictingSlotTitle)
        assertTrue(prompt.message.contains("明确复用"))
        assertEquals("被拦下时不改动状态", first.state, blocked.state)

        val reused = ShotGoalEngine.planConfirmTarget(listOf(clip), slots, first.state, clipId = 100L, slotId = 11L, allowReuse = true, nowMs = 3L)
        assertTrue(reused.outcome is ShotGoalActionOutcome.Confirmed)
        assertTrue((reused.outcome as ShotGoalActionOutcome.Confirmed).reused)
        val plan = evaluate(slots, listOf(clip), reused.state)
        assertEquals(setOf(10L, 11L), plan.confirmedSlotIds)
        assertEquals(setOf(10L, 11L), plan.reusedSlotIds)
        val report = PostShootGapReportBuilder.fromPlan(1L, "咖啡店", plan)
        assertTrue(report.items.all { it.reuseClipIds.contains(100L) && it.advice.contains("复用") })

        // 重复确认同一目标幂等，不产生第二条关联。
        val again = ShotGoalEngine.planConfirmTarget(listOf(clip), slots, reused.state, clipId = 100L, slotId = 11L, nowMs = 4L)
        assertTrue(again.outcome is ShotGoalActionOutcome.Confirmed)
        assertEquals(reused.state.targets.size, again.state.targets.size)
    }

    @Test
    fun `remove association clears legacy link and suppresses auto candidate until reconfirmed`() {
        val slots = listOf(slot(10L, 0, ShotType.CLOSE_UP, "拉花特写"))
        val legacyLinked = clip(100L, ShotType.CLOSE_UP, slotId = 10L, filePath = "/tmp/latte.mp4")
        val before = evaluate(slots, listOf(legacyLinked))
        assertEquals(SlotGoalStatus.CANDIDATE, before.slots.single().status)
        assertTrue(before.slots.single().legacyLinkedClipIds.contains(100L))

        val removal = ShotGoalEngine.planRemoveAssociation(listOf(legacyLinked), slots, ShotGoalProjectState(), clipId = 100L, slotId = 10L)
        assertTrue(removal.outcome is ShotGoalActionOutcome.Removed)
        assertEquals(100L to null, removal.clipSlotIdUpdate)
        assertEquals(1, removal.state.dismissed.size)
        val unlinked = applyClipUpdate(legacyLinked, removal)

        val after = evaluate(slots, listOf(unlinked), removal.state)
        assertEquals(SlotGoalStatus.MISSING, after.slots.single().status)
        assertFalse(after.slots.single().hasMaterial)
        assertEquals(listOf(10L), after.missingSlotIds)

        // 重新确认：清除已移除候选标记并计入已确认。
        val confirm = ShotGoalEngine.planConfirmTarget(listOf(unlinked), slots, removal.state, clipId = 100L, slotId = 10L, nowMs = 9L)
        assertTrue(confirm.outcome is ShotGoalActionOutcome.Confirmed)
        assertTrue(confirm.state.dismissed.isEmpty())
        val reconfirmed = evaluate(slots, listOf(applyClipUpdate(unlinked, confirm)), confirm.state)
        assertEquals(SlotGoalStatus.CONFIRMED, reconfirmed.slots.single().status)
        assertTrue(reconfirmed.slots.single().inEdit)
    }

    @Test
    fun `removing a confirmed target drops progress and reopening keeps other targets intact`() {
        val slots = listOf(slot(10L, 0, ShotType.CLOSE_UP, "菜单特写"), slot(11L, 1, ShotType.CLOSE_UP, "拉花特写"))
        val clips = listOf(
            clip(100L, ShotType.CLOSE_UP, filePath = "/tmp/menu.mp4"),
            clip(101L, ShotType.CLOSE_UP, filePath = "/tmp/latte.mp4")
        )
        val state = ShotGoalProjectState(
            targets = listOf(
                ConfirmedTarget("t-1", 1L, "/tmp/menu.mp4", 0L, 4_000L, 10L, confirmedAtMs = 1L),
                ConfirmedTarget("t-2", 1L, "/tmp/latte.mp4", 0L, 4_000L, 11L, confirmedAtMs = 2L)
            )
        )
        val removal = ShotGoalEngine.planRemoveAssociation(clips, slots, state, clipId = 101L, slotId = 11L)
        assertTrue(removal.outcome is ShotGoalActionOutcome.Removed)
        val plan = evaluate(slots, clips, removal.state)
        assertTrue(plan.slots.first { it.slotId == 10L }.goalConfirmed)
        assertFalse(plan.slots.first { it.slotId == 11L }.goalConfirmed)
        assertEquals(listOf(11L), plan.missingSlotIds)
        assertEquals(11L, plan.nextSuggestedSlotId)
    }

    // ------------------------------------------------------------------
    // 5) 叙事用途确认：中景可同时有口述；旧六类枚举兼容读取与纠正
    // ------------------------------------------------------------------

    @Test
    fun `purpose confirmation keeps observed size and supports multiple purposes`() {
        val medium = clip(100L, ShotType.MEDIUM, filePath = "/tmp/env.mp4")
        val p1 = ShotGoalEngine.planSetPurpose(listOf(medium), ShotGoalProjectState(), clipId = 100L, purpose = NarrativePurpose.TALKING, confirmed = true, nowMs = 1L)
        assertTrue(p1.outcome is ShotGoalActionOutcome.PurposeUpdated)
        assertEquals(100L to "TALKING", p1.clipUserShotTypeUpdate)
        var updated = applyClipUpdate(medium, p1)
        var profile = ShotGoalEngine.profileOf(updated, p1.state.purposes)
        assertEquals("确认口述后实际景别仍是中景", ShotSize.MEDIUM, profile.observedSize)
        assertEquals(ShotClaimSource.AUTO_OBSERVED, profile.sizeSource)
        assertEquals(setOf(NarrativePurpose.TALKING), profile.confirmedPurposes())
        assertTrue(profile.hasPurpose(NarrativePurpose.TALKING))

        // 再确认互动：两个用途并存，实际景别不变。
        val p2 = ShotGoalEngine.planSetPurpose(listOf(updated), p1.state, clipId = 100L, purpose = NarrativePurpose.INTERACTION, confirmed = true, nowMs = 2L)
        assertEquals(100L to "INTERACTION", p2.clipUserShotTypeUpdate)
        updated = applyClipUpdate(updated, p2)
        profile = ShotGoalEngine.profileOf(updated, p2.state.purposes)
        assertEquals(ShotSize.MEDIUM, profile.observedSize)
        assertEquals(setOf(NarrativePurpose.TALKING, NarrativePurpose.INTERACTION), profile.confirmedPurposes())

        // 取消口述：保留互动与中景景别。
        val p3 = ShotGoalEngine.planSetPurpose(listOf(updated), p2.state, clipId = 100L, purpose = NarrativePurpose.TALKING, confirmed = false, nowMs = 3L)
        assertNull("旧展示字段不应误删其它用途", p3.clipUserShotTypeUpdate)
        profile = ShotGoalEngine.profileOf(updated, p3.state.purposes)
        assertEquals(ShotSize.MEDIUM, profile.observedSize)
        assertEquals(setOf(NarrativePurpose.INTERACTION), profile.confirmedPurposes())
        assertFalse(profile.hasPurpose(NarrativePurpose.TALKING))
    }

    @Test
    fun `legacy six enum values are read compatibly and can be corrected`() {
        // 旧 TALKING 素材：实际景别来源不清晰（null），口述用途来自旧枚举。
        val legacyTalking = clip(100L, ShotType.TALKING, filePath = "/tmp/old_talk.mp4")
        var profile = ShotGoalEngine.profileOf(legacyTalking)
        assertNull(profile.observedSize)
        assertEquals(ShotClaimSource.LEGACY_ENUM, profile.sizeSource)
        assertTrue(profile.purposes.any { it.purpose == NarrativePurpose.TALKING && it.source == ShotClaimSource.LEGACY_ENUM })
        assertEquals(emptySet<NarrativePurpose>(), profile.confirmedPurposes())

        // 旧 TALKING 素材可满足旧口述目标（作为候选），但不会满足景别目标。
        val slots = listOf(slot(10L, 0, ShotType.TALKING, "现场评价"), slot(11L, 1, ShotType.CLOSE_UP, "拉花特写"))
        val plan = evaluate(slots, listOf(legacyTalking))
        assertTrue(10L in plan.coveredSlotIds)
        assertTrue(plan.slots.first { it.slotId == 10L }.candidateOnly)
        assertFalse(11L in plan.coveredSlotIds)

        // 用户纠正：实际景别改为特写，并确认口述用途（旧枚举被纠正后不再作为自动用途）。
        val corrected = legacyTalking.copy(userShotType = ShotType.CLOSE_UP.name)
        val confirmPurpose = ShotGoalEngine.planSetPurpose(
            listOf(corrected),
            ShotGoalProjectState(),
            clipId = 100L,
            purpose = NarrativePurpose.TALKING,
            confirmed = true,
            nowMs = 5L
        )
        profile = ShotGoalEngine.profileOf(corrected, confirmPurpose.state.purposes)
        assertEquals(ShotSize.CLOSE_UP, profile.observedSize)
        assertEquals(ShotClaimSource.USER_CORRECTED, profile.sizeSource)
        assertEquals(setOf(NarrativePurpose.TALKING), profile.confirmedPurposes())
        // 纠正后画像同时满足特写目标与口述目标；但一段素材默认只作为其中一个槽位的候选（槽位顺序靠前的口述槽位）。
        assertTrue(ShotGoal.parseType(ShotType.CLOSE_UP.name).matches(profile))
        assertTrue(ShotGoal.parseType(ShotType.TALKING.name).matches(profile))
        val correctedPlan = evaluate(slots, listOf(corrected), confirmPurpose.state)
        assertEquals(setOf(10L), correctedPlan.coveredSlotIds)
        assertTrue(correctedPlan.slots.first { it.slotId == 10L }.candidateOnly)
        assertFalse(correctedPlan.slots.first { it.slotId == 11L }.covered)
    }

    @Test
    fun `medium clip with voice note matches medium goal and talking goal as candidate`() {
        val medium = clip(100L, ShotType.MEDIUM, filePath = "/tmp/env.mp4", voiceNote = "这排座位没看到插座")
        val profile = ShotGoalEngine.profileOf(medium)
        assertEquals(ShotSize.MEDIUM, profile.observedSize)
        assertEquals(ShotClaimSource.AUTO_OBSERVED, profile.sizeSource)
        assertTrue(profile.hasPurpose(NarrativePurpose.TALKING))
        assertTrue("场记推断的口述只是自动推断，不算用户确认", profile.confirmedPurposes().isEmpty())
        assertTrue(profile.label.contains("中景") && profile.label.contains("现场口述"))

        // 环境中景已有确认素材时，同一段中景 + 口述素材可作为现场评价的候选。
        val slots = listOf(
            slot(12L, 0, ShotType.MEDIUM, "环境中景"),
            slot(13L, 1, ShotType.TALKING, "现场评价")
        )
        val state = ShotGoalProjectState(
            targets = listOf(ConfirmedTarget("t-env", 1L, "/tmp/other_env.mp4", 0L, 4_000L, 12L, confirmedAtMs = 1L))
        )
        val clips = listOf(clip(99L, ShotType.MEDIUM, filePath = "/tmp/other_env.mp4"), medium)
        val plan = evaluate(slots, clips, state)
        assertTrue(plan.slots.first { it.slotId == 12L }.goalConfirmed)
        val talking = plan.slots.first { it.slotId == 13L }
        assertEquals(SlotGoalStatus.CANDIDATE, talking.status)
        assertTrue(talking.candidateClipIds.contains(100L))
        assertTrue(talking.goal.purpose == NarrativePurpose.TALKING && talking.goal.size == null)
    }

    // ------------------------------------------------------------------
    // 6) 锁定优先、已锁定时下一镜取下一个未完成目标、无缺口进入可选补拍
    // ------------------------------------------------------------------

    @Test
    fun `locked slot takes priority and next shot picks next unfinished target`() {
        val slots = listOf(
            slot(10L, 0, ShotType.WIDE, "门头远景"),
            slot(11L, 1, ShotType.CLOSE_UP, "拉花特写"),
            slot(12L, 2, ShotType.TALKING, "现场评价")
        )
        val none = emptyList<ClipEntity>()
        val locked = evaluate(slots, none, lockedSlotId = 10L)
        assertEquals(10L, locked.lockedSlotId)
        assertEquals(10L, locked.currentSlotId)
        assertEquals(listOf(10L, 11L, 12L), locked.missingSlotIds)
        assertEquals("已锁定时下一镜取下一个未完成目标", 11L, locked.nextSuggestedSlotId)
        assertEquals(NextShotBasis.NEXT_UNFINISHED_AFTER_LOCK, locked.nextShot.basis)
        assertTrue(locked.nextShot.basisLabel.contains("已锁定「门头远景」"))
        assertFalse(locked.nextShotIsOptionalRetake)

        // 锁定槽位已覆盖且另有缺口：下一镜仍是未完成目标（而不是跳过或重复锁定）。
        val state = ShotGoalProjectState(
            targets = listOf(ConfirmedTarget("t-10", 1L, "/tmp/wide.mp4", 0L, 4_000L, 10L, confirmedAtMs = 1L))
        )
        val wide = clip(100L, ShotType.WIDE, filePath = "/tmp/wide.mp4")
        val plan = evaluate(slots, listOf(wide), state, lockedSlotId = 10L)
        assertEquals(10L, plan.currentSlotId)
        assertEquals(11L, plan.nextSuggestedSlotId)
        assertEquals(NextShotBasis.NEXT_UNFINISHED_AFTER_LOCK, plan.nextShot.basis)

        // 锁定的是唯一缺口：其余目标均已覆盖 → 下一镜明确进入可选补拍（排除当前锁定目标）。
        val talk = clip(101L, ShotType.TALKING, filePath = "/tmp/talk.mp4")
        val allButLocked = ShotGoalProjectState(
            targets = listOf(
                ConfirmedTarget("t-10", 1L, "/tmp/wide.mp4", 0L, 4_000L, 10L, confirmedAtMs = 1L),
                ConfirmedTarget("t-12", 1L, "/tmp/talk.mp4", 0L, 4_000L, 12L, confirmedAtMs = 2L)
            )
        )
        val onlyLockedGap = evaluate(slots, listOf(wide, talk), allButLocked, lockedSlotId = 11L)
        assertEquals(11L, onlyLockedGap.currentSlotId)
        assertEquals(listOf(11L), onlyLockedGap.missingSlotIds)
        assertTrue(onlyLockedGap.nextShotIsOptionalRetake)
        assertEquals("可选补拍槽位排除当前锁定目标", 10L, onlyLockedGap.nextSuggestedSlotId)
        assertTrue(onlyLockedGap.radarMessage.contains("已齐备") && onlyLockedGap.radarMessage.contains("可选补拍"))
        assertTrue(onlyLockedGap.nextShot.basisLabel.contains("已锁定「拉花特写」"))
    }

    @Test
    fun `no gap enters optional retake explicitly`() {
        val slots = listOf(slot(10L, 0, ShotType.WIDE, "门头远景"), slot(11L, 1, ShotType.CLOSE_UP, "拉花特写"))
        val clips = listOf(
            clip(100L, ShotType.WIDE, filePath = "/tmp/wide.mp4"),
            clip(101L, ShotType.CLOSE_UP, filePath = "/tmp/latte.mp4")
        )
        val state = ShotGoalProjectState(
            targets = listOf(
                ConfirmedTarget("t-10", 1L, "/tmp/wide.mp4", 0L, 4_000L, 10L, confirmedAtMs = 1L),
                ConfirmedTarget("t-11", 1L, "/tmp/latte.mp4", 0L, 4_000L, 11L, confirmedAtMs = 2L)
            )
        )
        val plan = evaluate(slots, clips, state)
        assertTrue(plan.allCovered)
        assertTrue(plan.missingSlotIds.isEmpty())
        assertTrue(plan.nextShotIsOptionalRetake)
        assertEquals(NextShotBasis.OPTIONAL_RETAKE, plan.nextShot.basis)
        assertEquals(10L, plan.nextSuggestedSlotId)
        assertEquals(10L, plan.optionalRetakeSlotId)
        assertTrue(plan.radarMessage.contains("已齐备"))
        assertTrue(plan.radarMessage.contains("可选补拍"))
        assertTrue(plan.radarMessage.contains("门头远景"))

        val radar = ShotGapEngine.evaluate(slots, clips, targets = state.targets)
        assertEquals(100, radar.completionPercent)
        assertTrue(radar.nextShotIsOptionalRetake)
        assertEquals(10L, radar.nextSuggestedSlotId)
        assertTrue(radar.nextShotBasisLabel.contains("可选补拍"))
        assertEquals(emptyList<Long>(), radar.missingSlotIdsOrEmpty())

        // 无槽位：不编造目标。
        val empty = evaluate(emptyList(), clips)
        assertEquals(NextShotBasis.NO_SLOTS, empty.nextShot.basis)
        assertNull(empty.nextShot.slotId)
        assertFalse(empty.nextShotIsOptionalRetake)
    }

    private fun com.cuelens.app.model.GapRadarState.missingSlotIdsOrEmpty(): List<Long> =
        slotStates.filter { !it.covered }.map { it.slotId }

    // ------------------------------------------------------------------
    // 7) 旧 isCompleted 过期 / 纠正标签后，各入口仍指向同一槽位
    // ------------------------------------------------------------------

    @Test
    fun `stale isCompleted flags are ignored by every entry`() {
        val slots = listOf(
            slot(10L, 0, ShotType.WIDE, "门头远景", isCompleted = false),
            slot(11L, 1, ShotType.CLOSE_UP, "拉花特写", isCompleted = true),
            slot(12L, 2, ShotType.TALKING, "现场评价", isCompleted = false)
        )
        val state = ShotGoalProjectState(
            targets = listOf(ConfirmedTarget("t-10", 1L, "/tmp/wide.mp4", 0L, 4_000L, 10L, confirmedAtMs = 1L))
        )
        val clips = listOf(clip(100L, ShotType.WIDE, filePath = "/tmp/wide.mp4"))
        val plan = evaluate(slots, clips, state)
        val report = PostShootGapReportBuilder.fromPlan(1L, "咖啡店", plan)
        // 10 已确认；11 旧 isCompleted=true 但没有任何素材 → 仍是缺口；12 同样缺口。
        assertEquals(listOf(11L, 12L), plan.missingSlotIds)
        assertEquals(11L, plan.nextSuggestedSlotId)
        assertEquals(SlotGapStatus.MISSING, report.items.first { it.slotId == 11L }.status)
        assertEntriesAgree(plan, report, expectedNextSlotId = 11L, expectedOptionalRetake = false)

        // 语音解析：取景页把统一计划的 covered / confirmed 映射为 VoiceSlotOption（旧 isCompleted 不再参与判断）。
        val options = voiceOptions(plan)
        val resolved = VoiceCommandTargetResolver.resolveLockTarget(
            slots = options,
            unifiedNextSlotId = plan.nextSuggestedSlotId,
            unifiedNextBasisLabel = plan.nextShot.basisLabel
        )!!
        assertEquals(11L, resolved.slotId)
        // 未传统一下一镜时的兜底同样按统一 covered（槽位 11 的旧 isCompleted=true 已被忽略）。
        val fallback = VoiceCommandTargetResolver.resolveLockTarget(slots = options)!!
        assertEquals(11L, fallback.slotId)
        assertTrue(fallback.basis.contains("未完成"))
        // 旧调用方只填 isCompleted（未传 covered）时仍保持原语义：跳过已完成，取第一个未完成。
        val legacyOptions = listOf(
            VoiceSlotOption(10L, "门头远景", 0, isCompleted = false),
            VoiceSlotOption(11L, "拉花特写", 1, isCompleted = true),
            VoiceSlotOption(12L, "现场评价", 2, isCompleted = false)
        )
        assertEquals(10L, VoiceCommandTargetResolver.resolveLockTarget(slots = legacyOptions)!!.slotId)
    }

    @Test
    fun `calibration reorders the unified next shot and every entry follows`() {
        val slots = listOf(
            slot(10L, 0, ShotType.WIDE, "门头远景"),
            slot(11L, 1, ShotType.CLOSE_UP, "拉花特写")
        )
        val calibration = FeedbackCalibrationStore().apply {
            markHint(ShotType.WIDE, useful = false)
            markHint(ShotType.CLOSE_UP, useful = true)
        }
        val plan = evaluate(slots, emptyList(), calibration = calibration)
        assertEquals(11L, plan.nextSuggestedSlotId)
        val radar = ShotGapEngine.evaluate(slots, emptyList(), calibration = calibration)
        assertEquals(11L, radar.nextSuggestedSlotId)
        val report = PostShootGapReportBuilder.build(1L, "咖啡店", slots, emptyList(), calibration)
        assertEquals(11L, report.missingItems.first().slotId)
        val resolved = VoiceCommandTargetResolver.resolveLockTarget(
            slots = voiceOptions(plan),
            unifiedNextSlotId = radar.nextSuggestedSlotId,
            unifiedNextBasisLabel = radar.nextShotBasisLabel
        )!!
        assertEquals(11L, resolved.slotId)
    }

    // ------------------------------------------------------------------
    // 8) 持久化与编解码（沿用既有 SharedPreferences KeyValueStore）
    // ------------------------------------------------------------------

    @Test
    fun `shot goal store round trips targets purposes and dismissed across reopen`() {
        val kv = InMemoryKeyValueStore()
        val store = ShotGoalStore(kv)
        val state = ShotGoalProjectState(
            targets = listOf(
                ConfirmedTarget("t-1", 1L, "/tmp/a.mp4", 0L, 4_000L, 10L, explicitReuse = true, acceptedMismatch = true, confirmedAtMs = 11L)
            ),
            purposes = listOf(
                com.cuelens.app.model.ConfirmedPurpose("p-1", 1L, "/tmp/a.mp4", 0L, 4_000L, NarrativePurpose.TALKING, confirmedAtMs = 12L)
            ),
            dismissed = listOf(com.cuelens.app.model.DismissedCandidate("/tmp/b.mp4", 0L, 4_000L, 11L))
        )
        store.save(1L, state)
        val reopened = ShotGoalStore(kv.reopen())
        assertEquals(state, reopened.get(1L))
        // 项目隔离
        assertEquals(ShotGoalProjectState(), reopened.get(2L))
        // 清空空状态即删除键
        reopened.save(1L, ShotGoalProjectState())
        assertNull(kv.reopen().getString("shot_goal_project_1_v1"))
        // 损坏 JSON 安全降级为空状态
        val corrupt = InMemoryKeyValueStore(mapOf("shot_goal_project_3_v1" to "{not-json"))
        assertEquals(ShotGoalProjectState(), ShotGoalStore(corrupt).get(3L))
        // 解码拒绝无效区间 / 无效槽位
        val invalid = ShotGoalCodec.decode(
            """{"v":1,"targets":[{"id":"t-x","projectId":1,"sourceKey":"/tmp/x.mp4","startMs":4000,"endMs":1000,"slotId":10}],"purposes":[],"dismissed":[]}"""
        )
        assertTrue(invalid.targets.isEmpty())
    }

    @Test
    fun `auto confirm after locked slot recording is idempotent and survives reopen`() {
        val slots = listOf(slot(10L, 0, ShotType.CLOSE_UP, "拉花特写"))
        val kv = InMemoryKeyValueStore()
        val store = ShotGoalStore(kv)
        val first = ShotGoalEngine.planAutoConfirmLockedSlot(
            state = store.get(1L),
            projectId = 1L,
            slotId = 10L,
            filePath = "/tmp/capture_locked.mp4",
            durationMs = 5_000L,
            nowMs = 1_000L
        )
        assertTrue(first.outcome is ShotGoalActionOutcome.Confirmed)
        store.save(1L, first.state)
        // 重复回调 / 再次保存同一文件：幂等，不产生第二条关联。
        val second = ShotGoalEngine.planAutoConfirmLockedSlot(
            state = ShotGoalStore(kv.reopen()).get(1L),
            projectId = 1L,
            slotId = 10L,
            filePath = "/tmp/capture_locked.mp4",
            durationMs = 5_000L,
            nowMs = 2_000L
        )
        assertTrue(second.outcome is ShotGoalActionOutcome.Confirmed)
        assertEquals(1, second.state.targets.size)
        // 断开重进：关联仍在；入库片段（含 includeInEdit=false 的待预览补拍）按来源与时间段自动生效。
        val reopened = ShotGoalStore(kv.reopen()).get(1L)
        val pendingPreview = clip(200L, ShotType.CLOSE_UP, filePath = "/tmp/capture_locked.mp4", includeInEdit = false, durationMs = 5_000L, trimEndMs = 5_000L)
        val plan = evaluate(slots, listOf(pendingPreview), reopened)
        assertTrue("未入剪但已确认的补拍候选保留进度", plan.slots.single().goalConfirmed)
        assertFalse(plan.slots.single().inEdit)
        assertEquals(setOf(10L), plan.confirmedSlotIds)
        assertTrue(plan.inEditSlotIds.isEmpty())
    }

    @Test
    fun `shot goal model separates size purpose and goal labels`() {
        val sizeGoal = ShotGoal.parseType(ShotType.CLOSE_UP.name)
        assertEquals(ShotSize.CLOSE_UP, sizeGoal.size)
        assertNull(sizeGoal.purpose)
        assertTrue(sizeGoal.isSizeOnly)
        assertEquals("特写", sizeGoal.shortLabel)

        val purposeGoal = ShotGoal.parseType(ShotType.TALKING.name)
        assertNull(purposeGoal.size)
        assertEquals(NarrativePurpose.TALKING, purposeGoal.purpose)
        assertTrue(purposeGoal.isPurposeOnly)

        val composite = ShotGoal.of(size = ShotSize.MEDIUM, purpose = NarrativePurpose.TALKING)
        assertTrue(composite.isComposite)
        assertEquals(ShotType.MEDIUM, composite.legacy)
        assertTrue(composite.label.contains("中景") && composite.label.contains("现场口述"))

        val mediumWithVoice = clip(100L, ShotType.MEDIUM, voiceNote = "说一句")
        val profile = ShotGoalEngine.profileOf(mediumWithVoice)
        assertTrue("复合目标要求同时满足中景与口述", composite.matches(profile))
        assertTrue(sizeGoal.matches(profile) == false)
        val closeProfile = ShotGoalEngine.profileOf(clip(101L, ShotType.CLOSE_UP))
        assertFalse("只有中景的素材不满足中景 + 口述复合目标", composite.matches(closeProfile))
    }

    @Test
    fun `medium clip saved with voice keeps observed size and free-save picks matching goal slot`() {
        val newProfile = ShotGoalEngine.profileOfNewClip(ShotType.MEDIUM, voiceNote = "环境安静，适合自习")
        assertEquals(ShotSize.MEDIUM, newProfile.observedSize)
        assertTrue(newProfile.hasPurpose(NarrativePurpose.TALKING))
        assertTrue(newProfile.confirmedPurposes().isEmpty())

        val slots = listOf(
            slot(10L, 0, ShotType.WIDE, "门头远景"),
            slot(11L, 1, ShotType.CLOSE_UP, "拉花特写"),
            slot(12L, 2, ShotType.MEDIUM, "环境中景"),
            slot(13L, 3, ShotType.TALKING, "现场评价")
        )
        val existing = listOf(
            clip(100L, ShotType.WIDE, slotId = 10L, filePath = "/tmp/w.mp4"),
            clip(101L, ShotType.CLOSE_UP, slotId = 11L, filePath = "/tmp/c.mp4")
        )
        // 未锁定录制：优先补最靠前的匹配缺口（环境中景），不会误挂到门头远景 / 拉花特写。
        val matched = ShotGoalEngine.matchFreeClipToSlot(slots, existing, newProfile)
        assertEquals(12L, matched?.id)
        // 没有同目标槽位时不强行挂到无关槽位。
        assertNull(ShotGoalEngine.matchFreeClipToSlot(slots.take(2), existing, newProfile))
    }
}
