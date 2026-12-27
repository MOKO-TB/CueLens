package com.cuelens.app

import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.ShotSlotEntity
import com.cuelens.app.edge.PostShootGapReportBuilder
import com.cuelens.app.edge.ShotGapEngine
import com.cuelens.app.edge.ShotGoalEngine
import com.cuelens.app.model.ConfirmedTarget
import com.cuelens.app.model.FeedbackCalibrationStore
import com.cuelens.app.model.QualityLabel
import com.cuelens.app.model.ShotType
import com.cuelens.app.model.SlotGapStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PostShootGapReportBuilderTest {

    private fun slot(id: Long, order: Int, type: ShotType, title: String = "槽位$id") = ShotSlotEntity(
        id = id,
        projectId = 1L,
        orderIndex = order,
        title = title,
        shotType = type.name,
        guidance = "补拍指引$id"
    )

    private fun clip(
        id: Long,
        slotId: Long?,
        type: ShotType,
        sharpness: Int = 88,
        userShotType: String? = null,
        userQualityLabel: String? = null
    ) = ClipEntity(
        id = id,
        projectId = 1L,
        slotId = slotId,
        filePath = "/tmp/test_$id.mp4",
        durationMs = 4_000L,
        shotType = type.name,
        sharpnessScore = sharpness,
        exposureScore = 85,
        stabilityScore = 86,
        engineTag = "test",
        userShotType = userShotType,
        userQualityLabel = userQualityLabel
    )

    @Test
    fun `report lists covered low quality and missing slots with actionable advice`() {
        val slots = listOf(slot(10L, 0, ShotType.WIDE), slot(11L, 1, ShotType.CLOSE_UP), slot(12L, 2, ShotType.TALKING))
        val clips = listOf(
            clip(100L, 10L, ShotType.WIDE),
            clip(101L, 11L, ShotType.CLOSE_UP, sharpness = 20)
        )
        val report = PostShootGapReportBuilder.build(1L, "测试项目", slots, clips)

        assertEquals(3, report.totalSlots)
        assertEquals(1, report.coveredSlots)
        assertEquals(33, report.completionPercent)
        assertEquals(
            SlotGapStatus.COVERED,
            report.items.first { it.slotId == 10L }.status
        )
        assertEquals(
            SlotGapStatus.LOW_QUALITY,
            report.items.first { it.slotId == 11L }.status
        )
        val talking = report.items.first { it.slotId == 12L }
        assertEquals(SlotGapStatus.MISSING, talking.status)
        assertTrue(talking.advice.contains("补录"))
        assertTrue(report.missingItems.all { it.slotId != 10L })
    }

    @Test
    fun `calibration reorders suggestions and radar next slot`() {
        val slots = listOf(slot(10L, 0, ShotType.WIDE), slot(11L, 1, ShotType.CLOSE_UP))
        val calibration = FeedbackCalibrationStore().apply {
            markHint(ShotType.WIDE, useful = false)
            markHint(ShotType.CLOSE_UP, useful = true)
        }
        val report = PostShootGapReportBuilder.build(1L, "测试项目", slots, emptyList(), calibration)
        assertEquals(11L, report.items.first().slotId)
        assertTrue(report.calibrationNote.contains("已按你的标签纠正"))

        val radar = ShotGapEngine.evaluate(slots, emptyList(), null, calibration)
        assertEquals("槽位11", radar.nextSuggestedSlotTitle)
    }

    @Test
    fun `user corrected labels override automatic type and quality`() {
        val slots = listOf(slot(10L, 0, ShotType.WIDE), slot(11L, 1, ShotType.CLOSE_UP))
        val clips = listOf(
            clip(100L, null, ShotType.WIDE, sharpness = 10, userShotType = ShotType.CLOSE_UP.name, userQualityLabel = QualityLabel.GOOD.name),
            clip(101L, 10L, ShotType.WIDE, sharpness = 95, userQualityLabel = QualityLabel.NEEDS_RETAKE.name)
        )
        val report = PostShootGapReportBuilder.build(1L, "测试项目", slots, clips)
        assertEquals(SlotGapStatus.COVERED, report.items.first { it.slotId == 11L }.status)
        assertEquals(SlotGapStatus.LOW_QUALITY, report.items.first { it.slotId == 10L }.status)
    }

    @Test
    fun `a loose clip only covers one same-type slot and stale completion is ignored`() {
        val slots = listOf(
            slot(10L, 0, ShotType.CLOSE_UP),
            slot(11L, 1, ShotType.CLOSE_UP).copy(isCompleted = true)
        )
        val clips = listOf(clip(100L, null, ShotType.CLOSE_UP).copy(includeInEdit = false))
        val report = PostShootGapReportBuilder.build(1L, "测试项目", slots, clips)
        val radar = ShotGapEngine.evaluate(slots, clips)
        assertEquals(1, report.coveredSlots)
        assertEquals(setOf(10L), radar.coveredSlotIds)
        assertEquals(11L, radar.nextSuggestedSlotId)
    }

    @Test
    fun `binding a different shot type does not complete the intended slot`() {
        val slots = listOf(slot(10L, 0, ShotType.CLOSE_UP).copy(isCompleted = true))
        val clips = listOf(clip(100L, 10L, ShotType.WIDE))
        val report = PostShootGapReportBuilder.build(1L, "测试项目", slots, clips)
        assertEquals(SlotGapStatus.LOW_QUALITY, report.items.single().status)
        assertEquals(emptySet<Long>(), ShotGapEngine.evaluate(slots, clips).coveredSlotIds)
    }

    // ------------------------------------------------------------------
    // 任务卡 02 · 三态分开 / 候选 / 错配与低画质 / 复用 / 按来源与有效时间段重算
    // ------------------------------------------------------------------

    private fun linkedTarget(
        clip: ClipEntity,
        slotId: Long,
        confirmedAtMs: Long = 1L,
        explicitReuse: Boolean = false
    ) = ConfirmedTarget(
        id = "t-${clip.id}-$slotId",
        projectId = clip.projectId,
        sourceKey = clip.filePath,
        startMs = clip.trimStartMs,
        endMs = if (clip.trimEndMs > 0L) clip.trimEndMs else clip.durationMs,
        slotId = slotId,
        explicitReuse = explicitReuse,
        confirmedAtMs = confirmedAtMs
    )

    @Test
    fun `legacy linked clip is only a candidate until user confirms`() {
        val slots = listOf(slot(10L, 0, ShotType.CLOSE_UP))
        val clips = listOf(clip(100L, 10L, ShotType.CLOSE_UP))
        val report = PostShootGapReportBuilder.build(1L, "测试项目", slots, clips)
        val item = report.items.single()
        assertEquals(SlotGapStatus.COVERED, item.status)
        assertTrue(item.hasMaterial)
        assertFalse("仅靠旧版自动关联不算目标已确认", item.goalConfirmed)
        assertFalse(item.inEdit)
        assertTrue(item.candidateOnly)
        assertEquals(listOf(100L), item.legacyLinkedClipIds)
        assertEquals(listOf(100L), item.candidateClipIds)
        assertTrue("应提示候选与确认：${item.advice}", item.advice.contains("候选") && item.advice.contains("确认"))
        assertEquals(0, report.confirmedSlots)
        assertEquals(1, report.candidateSlots)

        // 用户确认后：目标已确认 + 已入剪。
        val target = linkedTarget(clips.single(), 10L)
        val confirmed = PostShootGapReportBuilder.build(1L, "测试项目", slots, clips, targets = listOf(target))
        val confirmedItem = confirmed.items.single()
        assertEquals(SlotGapStatus.COVERED, confirmedItem.status)
        assertTrue(confirmedItem.goalConfirmed)
        assertTrue(confirmedItem.inEdit)
        assertFalse(confirmedItem.candidateOnly)
        assertEquals(listOf(100L), confirmedItem.confirmedClipIds)
        assertEquals(listOf(100L), confirmedItem.inEditClipIds)
        assertTrue(confirmedItem.advice.contains("已入剪"))
        assertEquals(1, confirmed.confirmedSlots)
        assertEquals(1, confirmed.inEditSlots)
        assertEquals(0, confirmed.candidateSlots)
    }

    @Test
    fun `confirmed but not in edit keeps progress and is not listed as a gap`() {
        val slots = listOf(slot(10L, 0, ShotType.CLOSE_UP), slot(11L, 1, ShotType.WIDE))
        val confirmedClip = clip(100L, 10L, ShotType.CLOSE_UP).copy(includeInEdit = false)
        val clips = listOf(confirmedClip)
        val targets = listOf(linkedTarget(confirmedClip, 10L))
        val report = PostShootGapReportBuilder.build(1L, "测试项目", slots, clips, targets = targets)
        val covered = report.items.first { it.slotId == 10L }
        assertEquals(SlotGapStatus.COVERED, covered.status)
        assertTrue(covered.goalConfirmed)
        assertFalse(covered.inEdit)
        assertTrue(covered.advice.contains("未入剪") && covered.advice.contains("保留"))
        assertEquals("未入剪但已确认的镜头不算缺口", listOf(11L), report.missingItems.map { it.slotId })
        val radar = ShotGapEngine.evaluate(slots, clips, null, targets = targets)
        assertEquals(11L, radar.nextSuggestedSlotId)
        assertEquals(setOf(10L), radar.confirmedSlotIds)
        assertTrue(radar.inEditSlotIds.isEmpty())
    }

    @Test
    fun `mismatch good and low quality get different advice and neither counts as covered`() {
        val slots = listOf(
            slot(10L, 0, ShotType.CLOSE_UP, "菜单特写"),
            slot(11L, 1, ShotType.CLOSE_UP, "拉花特写")
        )
        val clips = listOf(
            clip(100L, 10L, ShotType.WIDE, sharpness = 95),
            clip(101L, 11L, ShotType.CLOSE_UP, sharpness = 20)
        )
        val report = PostShootGapReportBuilder.build(1L, "测试项目", slots, clips)
        val mismatch = report.items.first { it.slotId == 10L }
        val low = report.items.first { it.slotId == 11L }
        assertEquals(SlotGapStatus.LOW_QUALITY, mismatch.status)
        assertEquals(listOf(100L), mismatch.mismatchGoodClipIds)
        assertTrue("错配但画质良好提示检查目标：${mismatch.advice}", mismatch.advice.contains("检查目标"))
        assertFalse("错配不应说成画质偏低：${mismatch.advice}", mismatch.advice.contains("画质偏低"))
        assertEquals(SlotGapStatus.LOW_QUALITY, low.status)
        assertEquals(listOf(101L), low.lowQualityClipIds)
        assertTrue("低画质提示画质偏低：${low.advice}", low.advice.contains("画质偏低"))
        assertNotEquals(mismatch.advice, low.advice)
        assertEquals(0, report.coveredSlots)
        assertEquals(listOf(10L, 11L), report.missingItems.map { it.slotId })
    }

    @Test
    fun `overlapping confirmed interval marks reuse and single loose clip only covers one slot`() {
        val slots = listOf(
            slot(10L, 0, ShotType.CLOSE_UP, "菜单特写"),
            slot(11L, 1, ShotType.CLOSE_UP, "拉花特写")
        )
        val loose = clip(100L, null, ShotType.CLOSE_UP)
        val single = PostShootGapReportBuilder.build(1L, "测试项目", slots, listOf(loose))
        assertEquals("一段未绑定素材至多覆盖一个槽位", 1, single.coveredSlots)
        assertEquals(listOf(10L), single.items.filter { it.status == SlotGapStatus.COVERED }.map { it.slotId })
        assertEquals(listOf(11L), single.missingItems.map { it.slotId })

        // 同一时间段确认给两个目标（明确复用）：两份清单都标明复用，且不能把一段素材算成两个已确认。
        val singleTarget = PostShootGapReportBuilder.build(
            1L, "测试项目", slots, listOf(loose),
            targets = listOf(linkedTarget(loose, 10L))
        )
        assertEquals(listOf(10L), singleTarget.items.filter { it.goalConfirmed }.map { it.slotId })
        assertEquals(listOf(11L), singleTarget.missingItems.map { it.slotId })

        val reuseTargets = listOf(
            linkedTarget(loose, 10L, confirmedAtMs = 1L, explicitReuse = true),
            linkedTarget(loose, 11L, confirmedAtMs = 2L, explicitReuse = true)
        )
        val reused = PostShootGapReportBuilder.build(1L, "测试项目", slots, listOf(loose), targets = reuseTargets)
        assertEquals(setOf(10L, 11L), reused.items.filter { it.goalConfirmed }.map { it.slotId }.toSet())
        assertTrue(reused.items.all { it.reuseClipIds.contains(100L) })
        assertTrue(reused.items.all { it.advice.contains("复用") })
        assertEquals(emptyList<Long>(), reused.missingItems.map { it.slotId })
    }

    @Test
    fun `duplicate split remove from timeline and undo recompute report states`() {
        val slots = listOf(slot(10L, 0, ShotType.CLOSE_UP, "拉花特写"))
        val original = clip(100L, null, ShotType.CLOSE_UP).copy(filePath = "/tmp/latte.mp4", includeInEdit = true, timelineOrder = 0)
        val target = linkedTarget(original, 10L)

        // 复制：同一来源与有效时间段，副本入剪也算该确认区间「已入剪」。
        val duplicate = original.copy(id = 101L, timelineOrder = 1, includeInEdit = false)
        val withDuplicate = PostShootGapReportBuilder.build(1L, "测试项目", slots, listOf(original, duplicate), targets = listOf(target))
        assertTrue(withDuplicate.items.single().goalConfirmed)
        assertTrue(withDuplicate.items.single().inEdit)
        assertEquals(1, withDuplicate.inEditSlots)

        // 原片移出时间线、副本入剪 → 仍算已入剪；两段都移出 → 保留目标已确认但不计入已入剪。
        val moved = PostShootGapReportBuilder.build(
            1L, "测试项目", slots,
            listOf(original.copy(includeInEdit = false), duplicate.copy(includeInEdit = true)),
            targets = listOf(target)
        )
        assertTrue(moved.items.single().inEdit)
        val allOut = PostShootGapReportBuilder.build(
            1L, "测试项目", slots,
            listOf(original.copy(includeInEdit = false), duplicate.copy(includeInEdit = false)),
            targets = listOf(target)
        )
        assertTrue(allOut.items.single().goalConfirmed)
        assertFalse(allOut.items.single().inEdit)
        assertEquals(0, allOut.inEditSlots)
        assertTrue(allOut.missingItems.isEmpty())

        // 分割：左 [0,1500) 右 [1500,4000) 仍覆盖确认区间 [0,4000)；撤销（恢复未分割的整段）后一致。
        val left = original.copy(trimStartMs = 0L, trimEndMs = 1_500L, timelineOrder = 0)
        val right = original.copy(id = 102L, trimStartMs = 1_500L, trimEndMs = 4_000L, timelineOrder = 1)
        val split = PostShootGapReportBuilder.build(1L, "测试项目", slots, listOf(left, right), targets = listOf(target))
        assertTrue(split.items.single().goalConfirmed)
        assertTrue(split.items.single().inEdit)
        assertEquals(setOf(100L, 102L), split.items.single().confirmedClipIds.toSet())
        val undo = PostShootGapReportBuilder.build(1L, "测试项目", slots, listOf(original), targets = listOf(target))
        assertEquals(split.items.single().goalConfirmed, undo.items.single().goalConfirmed)
        assertEquals(split.items.single().inEdit, undo.items.single().inEdit)
    }

    @Test
    fun `acceptance scenario - menu latte environment and review slots`() {
        val slots = listOf(
            slot(10L, 0, ShotType.CLOSE_UP, "菜单特写"),
            slot(11L, 1, ShotType.CLOSE_UP, "拉花特写"),
            slot(12L, 2, ShotType.MEDIUM, "环境中景"),
            slot(13L, 3, ShotType.TALKING, "现场评价")
        )
        val latte = clip(100L, null, ShotType.CLOSE_UP).copy(filePath = "/tmp/latte.mp4", timelineOrder = 0)
        val env = clip(101L, null, ShotType.MEDIUM).copy(
            filePath = "/tmp/env.mp4",
            voiceNote = "窗边挺适合自习，但我坐的那排没看到插座",
            timelineOrder = 1
        )
        val clips = listOf(latte, env)
        val report = PostShootGapReportBuilder.build(1L, "校园咖啡店", slots, clips)
        val byId = report.items.associateBy { it.slotId }
        // 仅一段未绑定的拉花不能使「菜单特写」「拉花特写」同时完成：只成为排序靠前槽位的候选。
        assertTrue(byId.getValue(10L).candidateOnly)
        assertFalse(byId.getValue(10L).goalConfirmed)
        assertEquals(SlotGapStatus.MISSING, byId.getValue(11L).status)
        // 环境中景加文字备注仍保留观测景别（中景），并具备口述用途；仅作候选。
        assertEquals(ShotType.MEDIUM, byId.getValue(12L).shotType)
        assertTrue(byId.getValue(12L).candidateOnly)
        assertEquals(SlotGapStatus.MISSING, byId.getValue(13L).status)
        assertEquals(2, report.coveredSlots)
        assertEquals(0, report.confirmedSlots)
        assertEquals(2, report.candidateSlots)
        assertEquals(listOf(11L, 13L), report.missingItems.map { it.slotId })
        assertTrue(report.items.all { it.advice.isNotBlank() })

        // 用户把拉花换目标到「拉花特写」并确认后，菜单特写重新成为缺口；所有入口的下一镜一致。
        val state = com.cuelens.app.model.ShotGoalProjectState()
        val retarget = ShotGoalEngine.planChangeTarget(clips, slots, state, clipId = 100L, newSlotId = 11L, nowMs = 10L)
        assertTrue(retarget.outcome is com.cuelens.app.model.ShotGoalActionOutcome.Confirmed)
        val updatedClips = clips.map { if (it.id == 100L) it.copy(slotId = 11L) else it }
        val confirmedReport = PostShootGapReportBuilder.build(
            1L, "校园咖啡店", slots, updatedClips, targets = retarget.state.targets
        )
        val confirmedById = confirmedReport.items.associateBy { it.slotId }
        assertTrue(confirmedById.getValue(11L).goalConfirmed && confirmedById.getValue(11L).inEdit)
        assertEquals(SlotGapStatus.MISSING, confirmedById.getValue(10L).status)
        assertFalse(confirmedById.getValue(10L).hasMaterial)
        assertEquals("菜单特写", confirmedReport.missingItems.first().title)
        val radar = ShotGapEngine.evaluate(slots, updatedClips, null, targets = retarget.state.targets)
        assertEquals(10L, radar.nextSuggestedSlotId)
        assertEquals(confirmedReport.missingItems.first().slotId, radar.nextSuggestedSlotId)
    }
}
