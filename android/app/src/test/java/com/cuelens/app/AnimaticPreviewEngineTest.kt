package com.cuelens.app

import com.cuelens.app.animatic.AnimaticCopy
import com.cuelens.app.animatic.AnimaticItemKind
import com.cuelens.app.animatic.AnimaticPreviewEngine
import com.cuelens.app.animatic.AnimaticSession
import com.cuelens.app.animatic.AnimaticSwapPreview
import com.cuelens.app.camera.ManualRangeLock
import com.cuelens.app.camera.StableRangeApplied
import com.cuelens.app.camera.StableRangeRecord
import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.FactCheckEntity
import com.cuelens.app.data.ShotSlotEntity
import com.cuelens.app.edge.PostShootGapReportBuilder
import com.cuelens.app.edge.ShotGoalEngine
import com.cuelens.app.edge.ShotGoalInput
import com.cuelens.app.model.ConfirmedTarget
import com.cuelens.app.model.ShotGoalActionOutcome
import com.cuelens.app.model.ShotGoalProjectState
import com.cuelens.app.model.ShotType
import com.cuelens.app.model.SlotGapStatus
import com.cuelens.app.remedy.LeaveRemedyEngine
import com.cuelens.app.remedy.LeaveRemedyPlan
import com.cuelens.app.remedy.LeaveRemedyState
import com.cuelens.app.remedy.RemedyAction
import com.cuelens.app.remedy.RemedyEntryState
import com.cuelens.app.remedy.RemedyMediaKind
import com.cuelens.app.remedy.RemedyTransitions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 任务卡 09 · 用已拍素材试看，还剩 30 秒该拍什么（纯 JVM 验收）。
 *
 * 覆盖：五镜两缺的试看序列（分镜顺序 / 有效范围 / 待选 / 文字占位 / 实拍时长 / 缺口数 / 估计补拍时间）；
 * 三档 15/30/60 秒预算建议比较（预算越小不推荐超时组合）、公开估算依据、固定一项、改时间、预算不足建议直接剪辑；
 * 实拍一条后缺口数正确、同段素材不自动重复填满多镜；零素材 / 全完成 / 离线 / 已有锁定剪辑 / 已有剪辑稿比较；
 * 换片预览、跳过 / 恢复 / 重排；任务卡 05 有效区间进入试看与草稿；生成草稿只用已确认真实素材且占位永不写入。
 */
class AnimaticPreviewEngineTest {

    private val projectId = 1L

    // ------------------------------------------------------------------
    // 夹具
    // ------------------------------------------------------------------

    private fun slot(id: Long, order: Int, type: ShotType, title: String, guidance: String = "补拍指引$id") =
        ShotSlotEntity(
            id = id,
            projectId = projectId,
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
        filePath: String = "/tmp/animatic_$id.mp4",
        sharpness: Int = 88,
        exposure: Int = 85,
        stability: Int = 86,
        slotId: Long? = null,
        timelineOrder: Int = 0,
        capturedAt: Long = id * 1_000L,
        userLocked: Boolean = false
    ) = ClipEntity(
        id = id,
        projectId = projectId,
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
        mediaSourceType = mediaSourceType,
        userLocked = userLocked
    )

    private fun confirmed(clip: ClipEntity, slotId: Long, nowMs: Long = 1L) = ConfirmedTarget(
        id = "t-${clip.id}-$slotId",
        projectId = projectId,
        sourceKey = clip.filePath,
        startMs = 0L,
        endMs = clip.durationMs,
        slotId = slotId,
        confirmedAtMs = nowMs
    )

    private fun fact(id: Long, label: String, value: String, verified: Boolean = false, sourceClipId: Long? = null) =
        FactCheckEntity(
            id = id,
            projectId = projectId,
            category = "OTHER",
            label = label,
            valueText = value,
            verified = verified,
            sourceClipId = sourceClipId
        )

    private data class Fixture(
        val slots: List<ShotSlotEntity>,
        val clips: List<ClipEntity>,
        val facts: List<FactCheckEntity> = emptyList(),
        val targets: List<ConfirmedTarget> = emptyList()
    )

    /**
     * 五镜两缺（任务卡 09 验收场景）：
     * 门头远景（缺，已有本项目真实照片可替代）· 窗边中景（已确认实拍）· 拉花特写（已确认实拍）·
     * 插座特写（缺，无替代）· 现场评价（已确认实拍口述，但暂未入剪）。
     */
    private fun fiveShotTwoGap(): Fixture {
        val slots = listOf(
            slot(10L, 0, ShotType.WIDE, "门头与街道远景", "拍清楚店铺招牌与周边街道氛围（3~5 秒）"),
            slot(11L, 1, ShotType.MEDIUM, "窗边座位", "交代窗边自习座位与光线"),
            slot(12L, 2, ShotType.CLOSE_UP, "拉花特写", "靠近拍杯面拉花纹理"),
            slot(13L, 3, ShotType.CLOSE_UP, "插座特写", "拍清楚座位旁有没有插座"),
            slot(14L, 4, ShotType.TALKING, "现场评价", "说说这杯拿铁的味道、价格与推荐理由")
        )
        val window = clip(
            id = 100L, type = ShotType.MEDIUM, durationMs = 4_000L, trimEndMs = 4_000L, includeInEdit = true,
            voiceNote = "窗边挺适合自习，但我坐的那排没看到插座", filePath = "/tmp/fa_window.mp4",
            slotId = 11L, timelineOrder = 0
        )
        val latte = clip(
            id = 101L, type = ShotType.CLOSE_UP, durationMs = 4_000L, trimEndMs = 4_000L, includeInEdit = true,
            voiceNote = "这杯拿铁偏甜，回头再细说评价", filePath = "/tmp/fa_latte.mp4",
            slotId = 12L, timelineOrder = 1
        )
        val review = clip(
            id = 102L, type = ShotType.TALKING, durationMs = 5_000L, trimEndMs = 5_000L, includeInEdit = false,
            voiceNote = "这杯拿铁偏甜，回头再细说评价", filePath = "/tmp/fa_review.mp4",
            slotId = 14L, timelineOrder = 2
        )
        val photo = clip(
            id = 103L, type = ShotType.CLOSE_UP, mediaSourceType = "PHOTO_MOTION", durationMs = 3_500L,
            trimEndMs = 3_500L, includeInEdit = false, filePath = "/tmp/fa_storefront_photo.mp4",
            sharpness = 92, exposure = 90, stability = 96
        )
        val facts = listOf(
            fact(201L, "插座情况", "我坐的那排没看到插座", verified = false, sourceClipId = 100L),
            fact(203L, "口味评价", "拿铁偏甜，回头再细说评价", verified = false, sourceClipId = 102L)
        )
        val targets = listOf(confirmed(window, 11L, 1L), confirmed(latte, 12L, 2L), confirmed(review, 14L, 3L))
        return Fixture(slots, listOf(window, latte, review, photo), facts, targets)
    }

    /** 五镜两缺（两个缺口都无替代）：门头 / 窗边 / 拉花已确认，插座 8 秒、评价 10 秒。 */
    private fun fiveShotTwoHardGaps(): Fixture {
        val slots = listOf(
            slot(10L, 0, ShotType.WIDE, "门头与街道远景"),
            slot(11L, 1, ShotType.MEDIUM, "窗边座位"),
            slot(12L, 2, ShotType.CLOSE_UP, "拉花特写"),
            slot(13L, 3, ShotType.CLOSE_UP, "插座特写"),
            slot(14L, 4, ShotType.TALKING, "现场评价")
        )
        val door = clip(id = 100L, type = ShotType.WIDE, filePath = "/tmp/fh_door.mp4", slotId = 10L, timelineOrder = 0)
        val window = clip(id = 101L, type = ShotType.MEDIUM, filePath = "/tmp/fh_window.mp4", slotId = 11L, timelineOrder = 1)
        val latte = clip(id = 102L, type = ShotType.CLOSE_UP, filePath = "/tmp/fh_latte.mp4", slotId = 12L, timelineOrder = 2)
        val targets = listOf(confirmed(door, 10L, 1L), confirmed(window, 11L, 2L), confirmed(latte, 12L, 3L))
        return Fixture(slots, listOf(door, window, latte), emptyList(), targets)
    }

    private fun planOf(
        fixture: Fixture,
        state: LeaveRemedyState = LeaveRemedyState(projectId),
        pendingReshoot: com.cuelens.app.reshoot.PendingReshootRecord? = null,
        stableRecords: Map<String, StableRangeRecord> = emptyMap(),
        cues: List<com.cuelens.app.data.SubtitleCueEntity> = emptyList()
    ): LeaveRemedyPlan {
        val report = PostShootGapReportBuilder.build(
            projectId = projectId,
            projectTitle = "校园咖啡店",
            slots = fixture.slots,
            clips = fixture.clips,
            targets = fixture.targets,
            isDemoData = false
        )
        return LeaveRemedyEngine.build(
            LeaveRemedyEngine.Input(
                projectId = projectId,
                projectTitle = "校园咖啡店",
                report = report,
                slots = fixture.slots,
                clips = fixture.clips,
                facts = fixture.facts,
                state = state,
                pendingReshoot = pendingReshoot,
                stableRecords = stableRecords,
                subtitleCues = cues
            )
        )
    }

    private fun previewOf(
        fixture: Fixture,
        plan: LeaveRemedyPlan = planOf(fixture),
        session: AnimaticSession = AnimaticSession(projectId),
        stableRecords: Map<String, StableRangeRecord> = emptyMap(),
        cues: List<com.cuelens.app.data.SubtitleCueEntity> = emptyList()
    ) = AnimaticPreviewEngine.build(
        AnimaticPreviewEngine.Input(
            projectId = projectId,
            projectTitle = "校园咖啡店",
            isDemoData = false,
            plan = plan,
            slots = fixture.slots,
            clips = fixture.clips,
            session = session,
            stableRecords = stableRecords,
            subtitleCues = cues
        )
    )

    // ------------------------------------------------------------------
    // 1. 五镜两缺：分镜顺序 / 真实有效范围 / 待选 / 文字占位 / 实拍时长 / 缺口数 / 估计补拍时间
    // ------------------------------------------------------------------

    @Test
    fun `acceptance five shot two gaps shows real footage placeholders res duration and estimated reshoot`() {
        val five = fiveShotTwoGap()
        val plan = planOf(five)
        val preview = previewOf(five, plan)

        assertEquals(2, plan.engineGapCount)
        assertEquals("门头 / 插座两个缺口；窗边、拉花、评价已确认", listOf(13L, 10L), plan.openEntries.map { it.slotId })
        assertEquals(listOf(10L, 11L, 12L, 13L, 14L), preview.items.map { it.slotId })
        assertEquals(listOf(1, 2, 3, 4, 5), preview.items.map { it.sequenceIndex })
        assertEquals(
            listOf(
                AnimaticItemKind.PLACEHOLDER, AnimaticItemKind.REAL, AnimaticItemKind.REAL,
                AnimaticItemKind.PLACEHOLDER, AnimaticItemKind.REAL
            ),
            preview.items.map { it.kind }
        )

        // 统计：实拍 3 镜 13.0 秒；缺口 2 处（均文字占位）；待选 0；估计补拍 8 + 9 = 17 秒。
        val stats = preview.stats
        assertEquals(5, stats.totalSlots)
        assertEquals(3, stats.realCount)
        assertEquals(13_000L, stats.realDurationMs)
        assertEquals(0, stats.candidateCount)
        assertEquals(2, stats.gapCount)
        assertEquals(2, stats.placeholderCount)
        assertEquals(2, stats.openGapCount)
        assertEquals(0, stats.pendingConfirmCount)
        assertEquals(17, stats.estimatedReshootSeconds)
        assertEquals("预计补拍约 17 秒（2 项）", stats.estimatedReshootLabel)
        assertFalse(stats.noConfirmedMaterial)
        assertFalse(stats.allComplete)
        assertTrue(stats.summaryLine.contains("试看序列 5 镜"))
        assertTrue(stats.summaryLine.contains("实拍 13.0 秒（3 镜）"))
        assertTrue(stats.summaryLine.contains("缺口 2 处"))
        assertTrue(stats.summaryLine.contains("预计补拍约 17 秒（2 项）"))

        // 已确认真实素材使用有效范围（05：当前裁剪区间）。
        val window = preview.items.first { it.slotId == 11L }
        assertEquals(AnimaticItemKind.REAL, window.kind)
        assertEquals(100L, window.clipId)
        assertEquals(0L, window.effectiveStartMs)
        assertEquals(4_000L, window.effectiveEndMs)
        assertEquals(4_000L, window.realDurationMs)
        assertEquals(LeaveRemedyEngine.RANGE_SOURCE_CURRENT_TRIM, window.rangeSourceLabel)
        assertTrue(window.inEdit)
        assertEquals(AnimaticCopy.REAL_LABEL, window.kindLabel)
        assertEquals("", window.placeholderText)
        assertEquals("中景", window.goalLabel)

        // 已确认但暂未入剪：仍是真实素材，不要求重拍，比较里标出差异。
        val review = preview.items.first { it.slotId == 14L }
        assertEquals(AnimaticItemKind.REAL, review.kind)
        assertEquals(102L, review.clipId)
        assertEquals(5_000L, review.realDurationMs)
        assertFalse(review.inEdit)

        // 缺口：明确文字占位（前缀统一），并给出预计拍摄时间与替代候选。
        val door = preview.items.first { it.slotId == 10L }
        assertEquals(AnimaticItemKind.PLACEHOLDER, door.kind)
        assertTrue(door.gapSlot)
        assertTrue(door.placeholderText.startsWith(AnimaticCopy.PLACEHOLDER_PREFIX))
        assertTrue(door.placeholderText.contains("门头与街道远景"))
        assertTrue(door.placeholderText.contains("仅文字占位"))
        assertTrue(door.placeholderText.contains("不写入草稿"))
        assertEquals(RemedyEntryState.OPEN.label, door.gapStateLabel)
        assertEquals(9, door.estimatedShootSeconds)
        assertEquals("预计拍摄约 9 秒", door.estimatedTimeLabel)
        assertTrue(door.canShoot)
        assertFalse(door.canConfirmCandidate)
        assertNull(door.clipId)
        assertNull(door.playbackClip)
        assertEquals(listOf(103L), door.swapOptions.map { it.clipId })
        val photoOption = door.swapOptions.single()
        assertEquals(RemedyMediaKind.PHOTO, photoOption.kind)
        assertEquals(LeaveRemedyCopyPhoto, photoOption.relationLabel)
        assertEquals(3_500L, photoOption.effectiveDurationMs)

        val socket = preview.items.first { it.slotId == 13L }
        assertEquals(AnimaticItemKind.PLACEHOLDER, socket.kind)
        assertTrue(socket.placeholderText.startsWith(AnimaticCopy.PLACEHOLDER_PREFIX))
        assertTrue(socket.placeholderText.contains("插座特写"))
        assertEquals(8, socket.estimatedShootSeconds)
        assertTrue(socket.swapOptions.isEmpty())

        // 与现有剪辑稿比较：剪辑稿 2 段 8.0 秒；差异指出已确认但未入剪的 1 镜。
        assertEquals(listOf(100L, 101L), preview.editItems.map { it.clipId })
        assertEquals(2, preview.editStats.count)
        assertEquals(8_000L, preview.editStats.totalDurationMs)
        assertEquals(2, preview.editStats.confirmedCount)
        assertEquals(0, preview.editStats.unconfirmedCount)
        assertEquals(0, preview.editStats.lockedCount)
        assertTrue(preview.compareLines.any { it.contains("已确认真实素材未入剪 1 镜") && it.contains("现场评价") })
        assertTrue(preview.compareLines.any { it.contains(AnimaticCopy.PLACEHOLDER_ISOLATION_NOTE) })
        assertTrue(preview.compareLines.any { it.contains("临时占位") && it.contains("不写入") })
        assertEquals(5, preview.items.size)
        assertTrue(preview.engineLabel.contains("离线"))
    }

    // ------------------------------------------------------------------
    // 2. 三档时间预算比较：预算越小不能推荐超时组合；公开估算依据
    // ------------------------------------------------------------------

    @Test
    fun `switching 15 30 60 budgets compares recommendations and never exceeds the budget`() {
        val five = fiveShotTwoGap()
        val plan = planOf(five)
        val b15 = AnimaticPreviewEngine.planBudget(plan, 15)
        val b30 = AnimaticPreviewEngine.planBudget(plan, 30)
        val b60 = AnimaticPreviewEngine.planBudget(plan, 60)

        // 每条建议都必须在预算内；预算越小越不能推荐超时组合。
        listOf(b15 to 15, b30 to 30, b60 to 60).forEach { (planBudget, budget) ->
            assertEquals(budget, planBudget.budgetSeconds)
            assertTrue(planBudget.suggestions.isNotEmpty())
            assertTrue(planBudget.suggestions.size in 1..2)
            assertTrue(planBudget.allSuggestionsWithinBudget)
            planBudget.suggestions.forEach { suggestion ->
                assertTrue(suggestion.fitsBudget)
                assertTrue("预算 $budget 不应出现超时组合 ${suggestion.totalShootSeconds}", suggestion.totalShootSeconds <= budget)
                assertEquals(budget - suggestion.totalShootSeconds, suggestion.remainingSeconds)
            }
        }

        // 15 秒：只拍插座 8 秒，门头用已有照片（0 秒）；没有预算把门头也拍成实拍（9 秒放不下 7 秒）。
        assertEquals(1, b15.recommendationCount)
        val p15 = b15.suggestions.single()
        assertEquals(listOf(13L), p15.shots.map { it.slotId })
        assertEquals(8, p15.totalShootSeconds)
        assertEquals(7, p15.remainingSeconds)
        assertEquals(listOf(103L), p15.substituteUses.map { it.clipId })
        assertEquals("门头与街道远景", p15.substituteUses.single().title)
        assertTrue(p15.unfit.isEmpty())
        assertFalse(p15.recommendDirectEdit)
        assertFalse(b15.budgetInsufficient)
        assertTrue(b15.suggestions.none { it.shots.any { shot -> shot.slotId == 10L } })

        // 30 秒：建议 1 同 15 秒；建议 2 预算有余（17 ≤ 30），把有照片替代的门头也补拍成实拍。
        assertEquals(2, b30.recommendationCount)
        val p30Primary = b30.suggestions[0]
        assertEquals("primary", p30Primary.id)
        assertEquals(listOf(13L), p30Primary.shots.map { it.slotId })
        assertEquals(listOf(103L), p30Primary.substituteUses.map { it.clipId })
        assertEquals(8, p30Primary.totalShootSeconds)
        val p30Upgrade = b30.suggestions[1]
        assertEquals("upgrade", p30Upgrade.id)
        assertEquals(listOf(13L, 10L), p30Upgrade.shots.map { it.slotId })
        assertEquals(17, p30Upgrade.totalShootSeconds)
        assertEquals(13, p30Upgrade.remainingSeconds)
        assertTrue(p30Upgrade.substituteUses.isEmpty())
        assertTrue(p30Upgrade.title.contains("建议 2"))
        assertTrue(p30Upgrade.fitsBudget)
        assertTrue(p30Upgrade.basisLines.any { it.contains("改用实拍") })
        // 预算越小不推荐超时组合：15 秒里不能出现门头实拍（9 秒）+ 插座（8 秒）的 17 秒组合。
        assertTrue(b15.suggestions.none { s -> s.totalShootSeconds > 15 || s.shots.any { it.slotId == 10L } })

        // 60 秒：与 30 秒同样的两条建议，但剩余时间更多（预算可容纳，不超时）。
        assertEquals(2, b60.recommendationCount)
        assertTrue(b60.allSuggestionsWithinBudget)
        assertTrue(b60.suggestions.all { it.totalShootSeconds <= 60 })
        assertTrue(b60.suggestions.any { it.totalShootSeconds == 17 && it.remainingSeconds == 43 })
        assertTrue(b60.summaryLine.contains("给出 2 条预算内建议"))

        // 公开估算依据：准备秒数 / 离场成本 / 替代 0 秒 / 合计不超预算。
        val basis = p15.basisLines.joinToString("\n")
        assertTrue(basis.contains("目标有效时长 3 秒 + 准备 5 秒 = 8 秒"))
        assertTrue(basis.contains("必需（完全缺失）"))
        assertTrue(basis.contains("离场后无法补拍（离场成本高）"))
        assertTrue(basis.contains("无可用替代"))
        assertTrue(basis.contains("0 秒不占补拍预算"))
        assertTrue(basis.contains("合计拍摄 8 秒 ≤ 预算 15 秒，余 7 秒"))
        assertTrue(b15.baseBasisLine.contains("5 秒准备"))
        assertTrue(b15.baseBasisLine.contains("同一素材只用于一个分镜"))
    }

    @Test
    fun `tight budget skips low priority shots and insufficient budget suggests direct edit`() {
        val five = fiveShotTwoHardGaps()
        val plan = planOf(five)
        assertEquals(listOf(13L, 14L), plan.openEntries.map { it.slotId })

        // 15 秒：插座 8 秒放得下；评价后录 10 秒放不下剩余 7 秒（8 + 10 = 18 > 15 的组合绝不出现）。
        val b15 = AnimaticPreviewEngine.planBudget(plan, 15)
        assertEquals(1, b15.recommendationCount)
        val s15 = b15.suggestions.single()
        assertEquals(listOf(13L), s15.shots.map { it.slotId })
        assertEquals(8, s15.totalShootSeconds)
        assertEquals(1, s15.unfit.size)
        assertEquals(14L, s15.unfit.single().slotId)
        assertTrue(s15.unfit.single().reason.contains("预计后录约 10 秒"))
        assertTrue(s15.unfit.single().reason.contains("超过剩余 7 秒"))
        assertTrue(s15.fitsBudget)
        assertTrue(b15.suggestions.none { it.totalShootSeconds == 18 })

        // 30 / 60 秒：两条都排得下（8 + 10 = 18）。
        listOf(30, 60).forEach { budget ->
            val planBudget = AnimaticPreviewEngine.planBudget(plan, budget)
            assertEquals(1, planBudget.recommendationCount)
            val suggestion = planBudget.suggestions.single()
            assertEquals(listOf(13L, 14L), suggestion.shots.map { it.slotId })
            assertEquals(18, suggestion.totalShootSeconds)
            assertEquals(budget - 18, suggestion.remainingSeconds)
            assertTrue(suggestion.fitsBudget)
            assertTrue(suggestion.basisLines.any { it.contains("离场后可后录口述（离场成本低）") })
        }

        // 预算 7 秒：一条也放不下 → 不给建议，明确建议直接剪辑。
        val b7 = AnimaticPreviewEngine.planBudget(plan, 7)
        assertTrue(b7.suggestions.isEmpty())
        assertTrue(b7.recommendationCount == 0)
        assertTrue(b7.budgetInsufficient)
        assertTrue(b7.noSuggestionReason!!.contains("预算不足"))
        assertTrue(b7.noSuggestionReason!!.contains("最少一项补拍约 8 秒"))
        assertTrue(b7.noSuggestionReason!!.contains("直接剪辑"))
        assertTrue(b7.directEditAdvice.contains("直接剪辑"))
        assertTrue(b7.summaryLine.contains("预算不足"))

        // 刚好 8 秒：能放插座（8 ≤ 8），评价放不下（10 > 8 预算）。
        val b8 = AnimaticPreviewEngine.planBudget(plan, 8)
        val s8 = b8.suggestions.single()
        assertEquals(listOf(13L), s8.shots.map { it.slotId })
        assertEquals(8, s8.totalShootSeconds)
        assertEquals(0, s8.remainingSeconds)
    }

    @Test
    fun `pinning one item forces it into the suggestion and over budget pin is reported`() {
        val five = fiveShotTwoGap()
        val plan = planOf(five)

        // 固定门头（9 秒，有照片替代）：15 秒预算内必须包含门头；插座 8 秒放不下剩余 6 秒。
        val pinnedDoor = AnimaticPreviewEngine.planBudget(plan, 15, pinnedSlotId = 10L)
        assertEquals(10L, pinnedDoor.pinnedSlotId)
        assertEquals(1, pinnedDoor.recommendationCount)
        val doorShot = pinnedDoor.suggestions.single()
        assertEquals(listOf(10L), doorShot.shots.map { it.slotId })
        assertEquals(9, doorShot.totalShootSeconds)
        assertTrue(doorShot.shots.single().pinned)
        assertTrue(doorShot.substituteUses.isEmpty())
        assertTrue(doorShot.basisLines.any { it.contains("已固定「门头与街道远景」") })
        assertTrue(doorShot.unfit.any { it.slotId == 13L && it.reason.contains("超过剩余 6 秒") })
        assertTrue(pinnedDoor.allSuggestionsWithinBudget)

        // 固定插座：15 秒内拍插座 8 秒，门头仍用照片替代。
        val pinnedSocket = AnimaticPreviewEngine.planBudget(plan, 15, pinnedSlotId = 13L)
        assertEquals(listOf(13L), pinnedSocket.suggestions.single().shots.map { it.slotId })
        assertEquals(listOf(103L), pinnedSocket.suggestions.single().substituteUses.map { it.clipId })

        // 固定项自身超出预算：不推荐超时组合，提示改时间 / 取消固定 / 直接剪辑。
        val overBudget = AnimaticPreviewEngine.planBudget(plan, 5, pinnedSlotId = 10L)
        assertTrue(overBudget.suggestions.isEmpty())
        assertTrue(overBudget.budgetInsufficient)
        assertEquals(10L, overBudget.pinnedSlotId)
        assertTrue(overBudget.noSuggestionReason!!.contains("固定项「门头与街道远景」"))
        assertTrue(overBudget.noSuggestionReason!!.contains("超过还可拍 5 秒"))
        assertTrue(overBudget.noSuggestionReason!!.contains("直接剪辑"))

        // 固定一个不在待补拍缺口里的分镜：忽略固定并说明原因，建议照常按 06 排序。
        val ignored = AnimaticPreviewEngine.planBudget(plan, 30, pinnedSlotId = 11L)
        assertNotNull(ignored.pinNote)
        assertTrue(ignored.pinNote!!.contains("已忽略固定"))
        assertNull(ignored.pinnedSlotId)
        assertTrue(ignored.suggestions.first().shots.none { it.slotId == 11L })

        // 评价可后录：固定在 15 秒预算也按固定项纳入（10 秒），插座放不下。
        val hard = fiveShotTwoHardGaps()
        val hardPlan = planOf(hard)
        val pinnedReview = AnimaticPreviewEngine.planBudget(hardPlan, 15, pinnedSlotId = 14L)
        assertEquals(listOf(14L), pinnedReview.suggestions.single().shots.map { it.slotId })
        assertEquals(10, pinnedReview.suggestions.single().totalShootSeconds)
        assertTrue(pinnedReview.suggestions.single().unfit.any { it.slotId == 13L })
    }

    // ------------------------------------------------------------------
    // 3. 实拍一条后缺口数正确；同段素材不会自动重复填满多镜
    // ------------------------------------------------------------------

    @Test
    fun `shooting one gap keeps gap count until confirmed then turns into real footage in place`() {
        val five = fiveShotTwoGap()
        val taskId = "remedy-1-13-123456"
        var state = RemedyTransitions.startShoot(LeaveRemedyState(projectId), taskId, 13L, "插座特写", 1_000L)
        val candidate = clip(
            id = 110L, type = ShotType.CLOSE_UP, durationMs = 3_200L, trimEndMs = 3_200L,
            includeInEdit = false, slotId = 13L, filePath = "/tmp/fa_reshoot_socket.mp4"
        )
        val clipsAfterRecord = five.clips + candidate
        state = RemedyTransitions.noteCandidate(state, taskId, 110L)
        val fixturePending = five.copy(clips = clipsAfterRecord)
        val planPending = planOf(fixturePending, state = state)
        val pendingPreview = previewOf(fixturePending, planPending, session = AnimaticSession(projectId, budgetSeconds = 30, activeSlotId = 13L))

        // 录到候选但未确认：插座仍以「待确认」文字占位，仍算缺口；取消不了、不写入实拍时长与草稿。
        assertEquals(2, pendingPreview.stats.gapCount)
        assertEquals(2, pendingPreview.stats.placeholderCount)
        assertEquals(1, pendingPreview.stats.pendingConfirmCount)
        assertEquals(3, pendingPreview.stats.realCount)
        assertEquals(13_000L, pendingPreview.stats.realDurationMs)
        assertEquals(9, pendingPreview.stats.estimatedReshootSeconds) // 只剩门头 9 秒；待确认不算需补拍
        val pendingItem = pendingPreview.items.first { it.slotId == 13L }
        assertEquals(AnimaticItemKind.PLACEHOLDER, pendingItem.kind)
        assertTrue(pendingItem.gapSlot)
        assertTrue(pendingItem.pendingConfirm)
        assertEquals(com.cuelens.app.remedy.LeaveRemedyCopy.PENDING_CONFIRM_LABEL, pendingItem.gapStateLabel)
        assertEquals(110L, pendingItem.pendingClipId)
        assertEquals(110L, pendingItem.candidateClipId)
        assertNotNull(pendingItem.pendingClip)
        assertEquals(0L, pendingItem.pendingClip!!.trimStartMs)
        assertEquals(3_200L, pendingItem.pendingClip!!.trimEndMs)
        assertEquals(3_200L, pendingItem.pendingEffectiveWindowOrZero())
        assertTrue(pendingItem.placeholderText.startsWith("${AnimaticCopy.PLACEHOLDER_PREFIX} · 待确认】"))
        assertTrue(pendingItem.placeholderText.contains("确认前仍算缺口"))
        assertTrue(pendingItem.canConfirmCandidate)
        assertFalse(pendingItem.canShoot)
        assertTrue(pendingPreview.draftPlan.clips.none { it.clipId == 110L })
        assertTrue(pendingPreview.draftPlan.excludedClipIds.contains(110L))

        // 用户确认（统一引擎确认目标 + 06 confirmShoot）：缺口 2 → 1，插座变为真实素材（未入剪），实拍时长 +3.2 秒。
        val confirmOutcome = ShotGoalEngine.planConfirmTarget(
            clips = clipsAfterRecord,
            slots = five.slots,
            state = ShotGoalProjectState(targets = five.targets),
            clipId = 110L,
            slotId = 13L,
            acceptMismatch = false,
            nowMs = 3_000L
        )
        assertTrue(confirmOutcome.outcome is ShotGoalActionOutcome.Confirmed)
        val targetsAfter = confirmOutcome.state.targets
        state = RemedyTransitions.confirmShoot(state, taskId, 110L, 3_000L)
        assertNull(state.pendingShoot)
        val fixtureConfirmed = five.copy(clips = clipsAfterRecord, targets = targetsAfter)
        val planConfirmed = planOf(fixtureConfirmed, state = state)
        val confirmedPreview = previewOf(fixtureConfirmed, planConfirmed, session = AnimaticSession(projectId, budgetSeconds = 30, activeSlotId = 13L))

        assertEquals(1, planConfirmed.engineGapCount)
        assertEquals(4, planConfirmed.confirmedSlots)
        assertEquals(1, confirmedPreview.stats.gapCount)
        assertEquals(1, confirmedPreview.stats.placeholderCount)
        assertEquals(0, confirmedPreview.stats.pendingConfirmCount)
        assertEquals(4, confirmedPreview.stats.realCount)
        assertEquals(16_200L, confirmedPreview.stats.realDurationMs)
        assertEquals(9, confirmedPreview.stats.estimatedReshootSeconds)
        val socket = confirmedPreview.items.first { it.slotId == 13L }
        assertEquals(AnimaticItemKind.REAL, socket.kind)
        assertEquals(110L, socket.clipId)
        assertEquals(3_200L, socket.realDurationMs)
        assertEquals(3_200L, socket.effectiveEndMs)
        assertFalse(socket.inEdit)
        assertFalse(socket.gapSlot)
        assertEquals("", socket.placeholderText)
        assertTrue(socket.canConfirmCandidate.not())
        // 确认后仍在同一位置（第 4 镜）且门头仍是唯一剩余缺口。
        assertEquals(4, socket.sequenceIndex)
        assertEquals(AnimaticItemKind.PLACEHOLDER, confirmedPreview.items.first { it.slotId == 10L }.kind)
        // 同段补拍素材只进入插座这一镜，不自动填满别的分镜。
        assertEquals(1, confirmedPreview.items.count { it.kind == AnimaticItemKind.REAL && it.clipId == 110L })
        assertEquals(listOf(13L), confirmedPreview.draftPlan.clips.filter { it.clipId == 110L }.map { it.slotId })
        assertTrue(confirmedPreview.draftPlan.clips.any { it.clipId == 110L })
    }

    @Test
    fun `same material never auto fills multiple shots`() {
        // 情形 A：一个未绑定素材只作为一个分镜的待选候选，不会同时成为第二镜的候选 / 真实素材。
        val slots = listOf(
            slot(10L, 0, ShotType.CLOSE_UP, "插座特写"),
            slot(11L, 1, ShotType.CLOSE_UP, "菜单特写")
        )
        val one = clip(id = 100L, type = ShotType.CLOSE_UP, includeInEdit = false, filePath = "/tmp/one_100.mp4")
        val fixture = Fixture(slots, listOf(one))
        val plan = planOf(fixture)
        val preview = previewOf(fixture, plan)
        assertEquals(listOf(10L), plan.candidateOffers.map { it.slotId })
        assertEquals(AnimaticItemKind.CANDIDATE, preview.items[0].kind)
        assertEquals(100L, preview.items[0].candidateClipId)
        assertEquals(AnimaticItemKind.PLACEHOLDER, preview.items[1].kind)
        assertTrue(preview.items[1].gapSlot)
        assertEquals(1, preview.stats.gapCount)
        assertEquals(1, preview.stats.candidateCount)
        assertEquals(0, preview.stats.realCount)
        assertEquals(0L, preview.stats.realDurationMs)
        // 第二镜的换片列表里也不能自动出现已作为第一镜候选的素材。
        assertTrue(preview.items[1].swapOptions.none { it.clipId == 100L })
        assertFalse(preview.items[1].canConfirmCandidate)

        // 情形 B：确认给第一镜后，片段只属于第一镜真实素材；第二镜仍为缺口、不自动重复填满。
        val targets = listOf(confirmed(one, 10L, 5L))
        val confirmedFixture = fixture.copy(targets = targets)
        val confirmedPlan = planOf(confirmedFixture)
        val confirmedPreview = previewOf(confirmedFixture, confirmedPlan)
        assertEquals(AnimaticItemKind.REAL, confirmedPreview.items[0].kind)
        assertEquals(100L, confirmedPreview.items[0].clipId)
        assertEquals(AnimaticItemKind.PLACEHOLDER, confirmedPreview.items[1].kind)
        assertEquals(1, confirmedPreview.stats.realCount)
        assertEquals(1, confirmedPreview.stats.gapCount)
        assertEquals(1, confirmedPreview.items.count { it.kind == AnimaticItemKind.REAL })
        assertTrue(confirmedPreview.items[1].swapOptions.none { it.clipId == 100L })
        assertEquals(listOf(10L), confirmedPreview.draftPlan.clips.map { it.slotId })

        // 情形 C：同一张真实照片可被两个远景缺口分别「试看」，但预算建议只把照片替代分配给一个分镜，
        // 另一个分镜不会因为同一张照片被自动填满（需要补拍或明确确认复用）。
        val wideSlots = listOf(slot(20L, 0, ShotType.WIDE, "门头远景"), slot(21L, 1, ShotType.WIDE, "街景远景"))
        val photo = clip(
            id = 200L, type = ShotType.CLOSE_UP, mediaSourceType = "PHOTO_MOTION", durationMs = 3_500L,
            trimEndMs = 3_500L, includeInEdit = false, filePath = "/tmp/one_photo.mp4", sharpness = 92, exposure = 90, stability = 96
        )
        val wideFixture = Fixture(wideSlots, listOf(photo))
        val widePlan = planOf(wideFixture)
        val widePreview = previewOf(wideFixture, widePlan)
        assertEquals(2, widePreview.stats.gapCount)
        assertEquals(0, widePreview.stats.realCount)
        assertEquals(2, widePreview.stats.placeholderCount)
        assertEquals(listOf(AnimaticItemKind.PLACEHOLDER, AnimaticItemKind.PLACEHOLDER), widePreview.items.map { it.kind })
        assertEquals(listOf(200L), widePreview.items[0].swapOptions.map { it.clipId })
        assertEquals(listOf(200L), widePreview.items[1].swapOptions.map { it.clipId })

        val wideBudget = AnimaticPreviewEngine.planBudget(widePlan, 30)
        val primary = wideBudget.suggestions.first()
        // 照片替代只分给一个分镜（0 秒）；另一个分镜作为补拍镜头，不自动用同一照片填满。
        assertEquals(listOf(200L), primary.substituteUses.map { it.clipId })
        assertEquals(1, primary.substituteUses.size)
        assertEquals(listOf(21L), primary.shots.map { it.slotId })
        assertTrue(primary.shots.none { it.slotId == 20L })
        assertEquals(9, primary.totalShootSeconds)
        assertTrue(widePreview.draftPlan.clips.isEmpty())
        assertFalse(widePreview.draftPlan.canGenerate)
    }

    // ------------------------------------------------------------------
    // 4. 零素材 / 全完成 / 已有锁定剪辑 / 已有剪辑稿比较 / 离场
    // ------------------------------------------------------------------

    @Test
    fun `zero material shows all placeholders and blocks draft generation`() {
        val slots = listOf(
            slot(10L, 0, ShotType.WIDE, "门头与街道远景"),
            slot(11L, 1, ShotType.CLOSE_UP, "拉花特写"),
            slot(12L, 2, ShotType.TALKING, "现场评价")
        )
        val fixture = Fixture(slots, emptyList())
        val plan = planOf(fixture)
        val preview = previewOf(fixture, plan)

        assertEquals(3, preview.stats.gapCount)
        assertEquals(3, preview.stats.placeholderCount)
        assertEquals(0, preview.stats.realCount)
        assertEquals(0L, preview.stats.realDurationMs)
        assertEquals(0, preview.stats.candidateCount)
        assertTrue(preview.stats.noConfirmedMaterial)
        assertEquals(9 + 8 + 10, preview.stats.estimatedReshootSeconds)
        assertTrue(preview.items.all { it.kind == AnimaticItemKind.PLACEHOLDER })
        assertTrue(preview.items.all { it.gapSlot && it.placeholderText.startsWith(AnimaticCopy.PLACEHOLDER_PREFIX) })
        assertTrue(preview.items.all { it.clip == null && it.playbackClip == null && it.canConfirmCandidate.not() })
        assertTrue(preview.editItems.isEmpty())
        assertTrue(preview.compareLines.any { it.contains("零素材") && it.contains("现有剪辑稿为空") })

        // 零素材时不能生成草稿：没有已确认真实素材，原剪辑稿 / 版本保持不变。
        assertFalse(preview.draftPlan.canGenerate)
        assertTrue(preview.draftPlan.blockedReason!!.contains("没有已确认的真实素材"))
        assertTrue(preview.draftPlan.blockedReason!!.contains("原剪辑稿与版本保持不变"))
        assertTrue(preview.draftPlan.clips.isEmpty())

        // 零素材仍可给预算内补拍建议（15 秒放不下三条；30 秒/60 秒可以全排）。
        val b15 = AnimaticPreviewEngine.planBudget(plan, 15)
        val s15 = b15.suggestions.single()
        assertTrue(s15.totalShootSeconds <= 15)
        assertEquals(listOf(10L), s15.shots.map { it.slotId })
        assertTrue(s15.shots.none { it.slotId == 11L || it.slotId == 12L })
        val b30 = AnimaticPreviewEngine.planBudget(plan, 30)
        assertEquals(listOf(10L, 11L, 12L), b30.suggestions.single().shots.map { it.slotId })
        assertEquals(27, b30.suggestions.single().totalShootSeconds)
        assertTrue(b30.suggestions.single().fitsBudget)
        val b60 = AnimaticPreviewEngine.planBudget(plan, 60)
        assertTrue(b60.suggestions.single().totalShootSeconds == 27 && b60.suggestions.single().fitsBudget)
    }

    @Test
    fun `all complete shows no gaps and budget suggests direct edit while draft uses confirmed real clips only`() {
        val slots = listOf(
            slot(10L, 0, ShotType.WIDE, "门头与街道远景"),
            slot(11L, 1, ShotType.CLOSE_UP, "拉花特写"),
            slot(12L, 2, ShotType.TALKING, "现场评价")
        )
        val door = clip(id = 100L, type = ShotType.WIDE, durationMs = 4_000L, trimEndMs = 4_000L, slotId = 10L, timelineOrder = 0, filePath = "/tmp/done_door.mp4")
        val latte = clip(id = 101L, type = ShotType.CLOSE_UP, durationMs = 4_500L, trimEndMs = 4_500L, slotId = 11L, timelineOrder = 1, filePath = "/tmp/done_latte.mp4")
        val review = clip(
            id = 102L, type = ShotType.TALKING, durationMs = 5_000L, trimEndMs = 5_000L, slotId = 12L, timelineOrder = 2,
            voiceNote = "这杯拿铁偏甜，回头再细说评价", filePath = "/tmp/done_review.mp4"
        )
        val targets = listOf(confirmed(door, 10L, 1L), confirmed(latte, 11L, 2L), confirmed(review, 12L, 3L))
        val fixture = Fixture(slots, listOf(door, latte, review), emptyList(), targets)
        val plan = planOf(fixture)
        val preview = previewOf(fixture, plan)

        assertTrue(plan.allComplete)
        assertEquals(0, preview.stats.gapCount)
        assertEquals(0, preview.stats.placeholderCount)
        assertEquals(3, preview.stats.realCount)
        assertEquals(13_500L, preview.stats.realDurationMs)
        assertEquals(0, preview.stats.estimatedReshootSeconds)
        assertTrue(preview.stats.allComplete)
        assertTrue(preview.stats.summaryLine.contains("缺口 0 处"))
        assertTrue(preview.items.all { it.kind == AnimaticItemKind.REAL && it.inEdit && it.placeholderText.isEmpty() })
        assertEquals(0, preview.stats.candidateCount)
        assertTrue(preview.compareLines.any { it.contains("试看序列与剪辑稿的已确认真实素材一致") })

        // 无缺口 → 预算建议为空并明确建议直接剪辑（不推荐补拍）。
        listOf(15, 30, 60).forEach { budget ->
            val planBudget = AnimaticPreviewEngine.planBudget(plan, budget)
            assertTrue(planBudget.suggestions.isEmpty())
            assertTrue(planBudget.budgetInsufficient.not())
            assertTrue(planBudget.noSuggestionReason!!.contains("全部 3 个分镜目标已确认"))
            assertTrue(planBudget.noSuggestionReason!!.contains("建议直接剪辑"))
            assertTrue(planBudget.directEditAdvice.contains("直接剪辑"))
        }

        // 生成草稿：只收 3 条已确认真实素材，无占位 / 候选；canGenerate = true。
        assertTrue(preview.draftPlan.canGenerate)
        assertNull(preview.draftPlan.blockedReason)
        assertEquals(listOf(100L, 101L, 102L), preview.draftPlan.clips.map { it.clipId })
        assertEquals(listOf(0, 1, 2), preview.draftPlan.clips.map { it.orderIndex })
        assertEquals(13_500L, preview.draftPlan.realDurationMs)
        assertEquals(0, preview.draftPlan.placeholderCount)
        assertEquals(0, preview.draftPlan.candidateCount)
        assertTrue(preview.draftPlan.excludedClipIds.isEmpty())
        assertTrue(preview.draftPlan.clips.all { it.durationMs == it.endMs - it.startMs })
    }

    @Test
    fun `locked edit blocks draft generation and edit comparison reports locked clips`() {
        val five = fiveShotTwoGap()
        val lockedLatte = five.clips.first { it.id == 101L }.copy(userLocked = true)
        val fixture = five.copy(clips = five.clips.map { if (it.id == 101L) lockedLatte else it })
        val plan = planOf(fixture)
        val preview = previewOf(fixture, plan)

        // 试看与比较仍可用：锁定只保护剪辑不被草稿改动。
        assertEquals(3, preview.stats.realCount)
        assertEquals(2, preview.stats.gapCount)
        assertEquals(2, preview.editStats.count)
        assertEquals(1, preview.editStats.lockedCount)
        assertTrue(preview.editItems.first { it.clipId == 101L }.userLocked)
        assertTrue(preview.editItems.first { it.clipId == 101L }.note.contains("已锁定"))
        assertTrue(preview.editItems.first { it.clipId == 101L }.note.contains("保护锁定剪辑"))

        assertFalse(preview.draftPlan.canGenerate)
        assertEquals(listOf("拉花特写"), preview.draftPlan.lockedClipTitles)
        assertTrue(preview.draftPlan.blockedReason!!.contains("检测到 1 个已锁定片段"))
        assertTrue(preview.draftPlan.blockedReason!!.contains("拉花特写"))
        assertTrue(preview.draftPlan.blockedReason!!.contains("原剪辑稿与版本保持不变"))
        // 计划里仍然只列出已确认真实素材（不会把占位 / 候选混入）。
        assertEquals(setOf(100L, 101L, 102L), preview.draftPlan.clips.map { it.clipId }.toSet())
    }

    @Test
    fun `edit draft comparison lists unconfirmed material and confirmed not in edit`() {
        val five = fiveShotTwoGap()
        // 剪辑稿里额外放入一段未确认目标的真实素材（已经剪进时间线但没确认给任何分镜）。
        val stray = clip(
            id = 120L, type = ShotType.MEDIUM, includeInEdit = true, timelineOrder = 3,
            filePath = "/tmp/stray_120.mp4", voiceNote = "随手拍的菜单"
        )
        val fixture = five.copy(clips = five.clips + stray)
        val plan = planOf(fixture)
        val preview = previewOf(fixture, plan)

        assertEquals(listOf(100L, 101L, 120L), preview.editItems.map { it.clipId })
        assertEquals(3, preview.editStats.count)
        assertEquals(2, preview.editStats.confirmedCount)
        assertEquals(1, preview.editStats.unconfirmedCount)
        val strayItem = preview.editItems.first { it.clipId == 120L }
        assertFalse(strayItem.confirmedForSlot)
        assertTrue(strayItem.note.contains("未确认为分镜目标"))
        assertTrue(strayItem.title.contains("随手拍的菜单"))
        assertTrue(preview.compareLines.any { it.contains("已确认真实素材未入剪 1 镜") && it.contains("现场评价") })
        assertTrue(preview.compareLines.any { it.contains("剪辑稿含未确认真实素材 1 段") && it.contains("随手拍的菜单") })

        // 生成草稿只使用已确认真实素材：剪辑稿里未确认的 stray 被排除（旧版本完整保留，可随时切回）。
        assertTrue(preview.draftPlan.clips.none { it.clipId == 120L })
        assertTrue(preview.draftPlan.excludedClipIds.contains(120L))
        assertTrue(preview.draftPlan.summaryLine.contains("非本次已确认真实素材不进入草稿"))
    }

    @Test
    fun `left scene never recommends on site shooting and still keeps placeholders for audit`() {
        val five = fiveShotTwoGap()
        val state = RemedyTransitions.setLeftScene(LeaveRemedyState(projectId), true, 50_000L)
        val plan = planOf(five, state = state)
        val preview = previewOf(five, plan, session = AnimaticSession(projectId, budgetSeconds = 30, pinnedSlotId = 13L))

        assertTrue(preview.leftScene)
        assertTrue(preview.items.filter { it.gapSlot }.none { it.canShoot })
        assertTrue(preview.stats.estimatedReshootLabel.contains("已离场不推荐现场补拍") || preview.stats.estimatedReshootLabel.contains("不推荐现场补拍"))
        listOf(15, 30, 60).forEach { budget ->
            val planBudget = AnimaticPreviewEngine.planBudget(plan, budget, pinnedSlotId = 13L)
            assertTrue(planBudget.suggestions.isEmpty())
            assertTrue(planBudget.budgetInsufficient.not())
            assertTrue(planBudget.noSuggestionReason!!.contains("已离开现场"))
            assertTrue(planBudget.noSuggestionReason!!.contains("不推荐现场补拍"))
            assertTrue(planBudget.directEditAdvice.contains("建议直接剪辑"))
        }
        // 离场后缺口仍算缺口，仍保留占位与可用的已有真实素材（照片）试看。
        assertEquals(2, preview.stats.gapCount)
        assertEquals(2, preview.stats.placeholderCount)
        val door = preview.items.first { it.slotId == 10L }
        assertTrue(door.placeholderText.startsWith(AnimaticCopy.PLACEHOLDER_PREFIX))
        assertEquals(listOf(103L), door.swapOptions.map { it.clipId })
    }

    // ------------------------------------------------------------------
    // 5. 跳过 / 恢复 / 重排 / 换片预览 + 草案顺序
    // ------------------------------------------------------------------

    @Test
    fun `reorder skip restore and swap preview affect temp sequence and draft without touching timeline`() {
        val five = fiveShotTwoGap()
        val plan = planOf(five)
        val session = AnimaticSession(
            projectId = projectId,
            budgetSeconds = 15,
            pinnedSlotId = 13L,
            manualOrder = listOf(14L, 10L, 11L, 12L, 13L),
            skippedSlotIds = setOf(11L),
            swapPreview = mapOf(10L to 103L),
            activeSlotId = 13L
        )
        val preview = previewOf(five, plan, session = session)

        // 重排：试看序列按临时顺序；原始 fixture.clips 的 timelineOrder 未被改动（实际时间线未变）。
        assertEquals(listOf(14L, 10L, 11L, 12L, 13L), preview.items.map { it.slotId })
        assertEquals(listOf(1, 2, 3, 4, 5), preview.items.map { it.sequenceIndex })
        assertEquals(13L, preview.activeSlotId)
        assertEquals(listOf(100L to 0, 101L to 1), five.clips.filter { it.includeInEdit }.sortedWith(compareBy({ it.timelineOrder }, { it.id })).map { it.id to it.timelineOrder })
        assertEquals(0, five.clips.first { it.id == 103L }.timelineOrder)
        assertFalse(five.clips.first { it.id == 103L }.includeInEdit)

        // 跳过：窗边标 skipped；仍在项目统计里（跳过仅试看不展示），但不会写进草稿。
        val window = preview.items.first { it.slotId == 11L }
        assertTrue(window.skipped)
        assertTrue(window.kind == AnimaticItemKind.REAL)
        assertEquals(1, preview.stats.skippedCount)
        assertEquals(3, preview.stats.realCount)
        assertEquals(13_000L, preview.stats.realDurationMs)
        assertTrue(preview.stats.summaryLine.contains("试看跳过 1 镜"))

        // 换片预览（门头缺口选照片）：显示为待选，但缺口仍算缺口（gapSlot=true），不写入草稿。
        val door = preview.items.first { it.slotId == 10L }
        assertEquals(AnimaticItemKind.CANDIDATE, door.kind)
        assertTrue(door.gapSlot)
        assertTrue(door.swappedByUser)
        assertEquals(103L, door.candidateClipId)
        assertEquals(3_500L, door.candidateDurationMs)
        assertNotNull(door.swapPreview)
        assertEquals(false, door.swapPreview!!.replacesConfirmed)
        assertTrue(door.swapPreview!!.relationLabel.contains("照片替代视频"))
        assertEquals("", door.placeholderText)
        assertEquals(2, preview.stats.gapCount) // 门头仍是缺口（未确认），插座也是
        assertEquals(1, preview.stats.placeholderCount) // 只有插座仍以文字占位显示
        assertEquals(1, preview.stats.candidateCount)
        assertEquals(17, preview.stats.estimatedReshootSeconds) // 未确认换片不减少估计补拍
        assertFalse(door.canConfirmCandidate.not())

        // 草稿：只收当前顺序下未跳过的已确认真实素材；窗边被跳过、门头换片（待选）、插座占位都不写入。
        assertTrue(preview.draftPlan.canGenerate)
        // 具体顺序：序列 [14(真实102), 10(待选), 11(真实100,已跳过), 12(真实101), 13(占位)] → 草稿 [102, 101]。
        assertEquals(listOf(102L, 101L), preview.draftPlan.clips.map { it.clipId })
        assertEquals(listOf(0, 1), preview.draftPlan.clips.map { it.orderIndex })
        assertEquals(9_000L, preview.draftPlan.realDurationMs)
        assertEquals(listOf("窗边座位"), preview.draftPlan.skippedConfirmedTitles)
        assertEquals(1, preview.draftPlan.candidateCount)
        assertEquals(1, preview.draftPlan.placeholderCount)
        assertTrue(preview.draftPlan.clips.none { it.clipId == 100L || it.clipId == 103L })
        assertTrue(preview.draftPlan.excludedClipIds.contains(100L))
        assertTrue(preview.draftPlan.excludedClipIds.contains(103L))
        assertTrue(preview.draftPlan.summaryLine.contains("试看跳过 1 镜（窗边座位）"))
        assertTrue(preview.draftPlan.summaryLine.contains("旧时间线保存为版本「草稿前旧版」"))

        // 固定项：固定插座时预算建议必须纳入插座，15 秒内总时长 8 ≤ 15。
        assertEquals(13L, preview.session.pinnedSlotId)
        val budget = AnimaticPreviewEngine.planBudget(plan, 15, pinnedSlotId = 13L)
        assertEquals(listOf(13L), budget.suggestions.first().shots.map { it.slotId })
        assertTrue(budget.allSuggestionsWithinBudget)

        // 恢复窗边：skipped 清除；草稿重新包含窗边（顺序 [14, 11, 12] → clip [102, 100, 101]）。
        val restored = previewOf(five, plan, session = session.copy(skippedSlotIds = emptySet(), swapPreview = emptyMap()))
        assertTrue(restored.items.none { it.skipped })
        assertEquals(0, restored.stats.skippedCount)
        assertEquals(listOf(102L, 100L, 101L), restored.draftPlan.clips.map { it.clipId })
        assertTrue(restored.draftPlan.skippedConfirmedTitles.isEmpty())
        assertEquals(13_000L, restored.draftPlan.realDurationMs)
        assertTrue(restored.draftPlan.clips.none { it.clipId == 103L })

        // 纯函数重排：上移 / 下移 / 边界不变。
        val order = listOf(14L, 10L, 11L, 12L, 13L)
        assertEquals(listOf(14L, 11L, 10L, 12L, 13L), AnimaticPreviewEngine.moveSlot(order, 11L, -1))
        assertEquals(listOf(14L, 10L, 12L, 11L, 13L), AnimaticPreviewEngine.moveSlot(order, 11L, 1))
        assertEquals(order, AnimaticPreviewEngine.moveSlot(order, 14L, -1))
        assertEquals(order, AnimaticPreviewEngine.moveSlot(order, 13L, 1))
    }

    // ------------------------------------------------------------------
    // 6. 任务卡 05 有效区间驱动试看与草稿裁剪；换片确认前后
    // ------------------------------------------------------------------

    @Test
    fun `effective windows from task 05 drive preview and draft trims without modifying clips`() {
        val slots = listOf(
            slot(10L, 0, ShotType.WIDE, "门头与街道远景"),
            slot(11L, 1, ShotType.MEDIUM, "窗边座位"),
            slot(12L, 2, ShotType.CLOSE_UP, "拉花特写"),
            slot(13L, 3, ShotType.CLOSE_UP, "插座特写"),
            slot(14L, 4, ShotType.TALKING, "现场评价")
        )
        val window = clip(
            id = 100L, type = ShotType.MEDIUM, durationMs = 6_000L, trimStartMs = 1_000L, trimEndMs = 5_000L,
            includeInEdit = true, slotId = 11L, timelineOrder = 0, filePath = "/tmp/win_100.mp4"
        )
        val latte = clip(
            id = 101L, type = ShotType.CLOSE_UP, durationMs = 6_000L, trimStartMs = 500L, trimEndMs = 5_500L,
            includeInEdit = true, slotId = 12L, timelineOrder = 1, filePath = "/tmp/win_101.mp4"
        )
        val review = clip(
            id = 102L, type = ShotType.TALKING, durationMs = 5_000L, trimEndMs = 5_000L, includeInEdit = false,
            slotId = 14L, timelineOrder = 2, filePath = "/tmp/win_102.mp4", voiceNote = "拿铁偏甜"
        )
        val photo = clip(
            id = 103L, type = ShotType.CLOSE_UP, mediaSourceType = "PHOTO_MOTION", durationMs = 3_500L,
            trimEndMs = 3_500L, includeInEdit = false, filePath = "/tmp/win_photo.mp4", sharpness = 92, exposure = 90, stability = 96
        )
        val targets = listOf(confirmed(window, 11L, 1L), confirmed(latte, 12L, 2L), confirmed(review, 14L, 3L))
        val fixture = Fixture(slots, listOf(window, latte, review, photo), emptyList(), targets)
        val records = mapOf(
            window.filePath to StableRangeRecord(
                filePath = window.filePath, durationMs = 6_000L,
                manualLock = ManualRangeLock(startMs = 1_000L, endMs = 2_500L)
            ),
            latte.filePath to StableRangeRecord(
                filePath = latte.filePath, durationMs = 6_000L,
                applied = StableRangeApplied(startMs = 500L, endMs = 3_500L)
            )
        )
        val plan = planOf(fixture, stableRecords = records)
        val preview = previewOf(fixture, plan, stableRecords = records)

        // 手动锁定区间优先：窗边有效区间 [1000, 2500) = 1.5 秒。
        val windowItem = preview.items.first { it.slotId == 11L }
        assertEquals(1_000L, windowItem.effectiveStartMs)
        assertEquals(2_500L, windowItem.effectiveEndMs)
        assertEquals(1_500L, windowItem.realDurationMs)
        assertEquals(LeaveRemedyEngine.RANGE_SOURCE_MANUAL_LOCK, windowItem.rangeSourceLabel)
        // 已确认应用区间次之：拉花有效区间 [500, 3500) = 3.0 秒。
        val latteItem = preview.items.first { it.slotId == 12L }
        assertEquals(500L, latteItem.effectiveStartMs)
        assertEquals(3_500L, latteItem.effectiveEndMs)
        assertEquals(3_000L, latteItem.realDurationMs)
        assertEquals(LeaveRemedyEngine.RANGE_SOURCE_APPLIED, latteItem.rangeSourceLabel)
        // 评价无 05 记录 → 当前裁剪区间 5.0 秒。
        val reviewItem = preview.items.first { it.slotId == 14L }
        assertEquals(5_000L, reviewItem.realDurationMs)
        assertEquals(LeaveRemedyEngine.RANGE_SOURCE_CURRENT_TRIM, reviewItem.rangeSourceLabel)
        assertEquals(9_500L, preview.stats.realDurationMs)
        assertEquals(17, preview.stats.estimatedReshootSeconds)

        // 播放器使用的临时裁剪副本反映有效区间；原片段对象没有被引擎修改。
        assertEquals(1_000L, windowItem.playbackClip!!.trimStartMs)
        assertEquals(2_500L, windowItem.playbackClip!!.trimEndMs)
        assertEquals(1_000L, fixture.clips.first { it.id == 100L }.trimStartMs)
        assertEquals(5_000L, fixture.clips.first { it.id == 100L }.trimEndMs)
        assertEquals(500L, fixture.clips.first { it.id == 101L }.trimStartMs)

        // 草稿只用已确认真实素材，并沿用 05 有效区间作为裁剪（顺序 [11, 12, 14] → [100, 101, 102]）。
        assertEquals(listOf(100L, 101L, 102L), preview.draftPlan.clips.map { it.clipId })
        val d100 = preview.draftPlan.clips.first { it.clipId == 100L }
        assertEquals(1_000L, d100.startMs)
        assertEquals(2_500L, d100.endMs)
        assertEquals(1_500L, d100.durationMs)
        assertEquals(LeaveRemedyEngine.RANGE_SOURCE_MANUAL_LOCK, d100.rangeSourceLabel)
        val d101 = preview.draftPlan.clips.first { it.clipId == 101L }
        assertEquals(500L, d101.startMs)
        assertEquals(3_500L, d101.endMs)
        assertEquals(3_000L, d101.durationMs)
        val d102 = preview.draftPlan.clips.first { it.clipId == 102L }
        assertEquals(0L, d102.startMs)
        assertEquals(5_000L, d102.endMs)
        assertEquals(9_500L, preview.draftPlan.realDurationMs)
        assertTrue(preview.draftPlan.excludedClipIds.contains(103L))

        // 预算建议的替代照片也接受 05 有效区间（无记录时按当前裁剪 3.5 秒）；这里预算仍按 06 的估计秒数。
        val budget = AnimaticPreviewEngine.planBudget(plan, 15)
        assertEquals(103L, budget.suggestions.single().substituteUses.single().clipId)
        assertEquals(3_500L, budget.suggestions.single().substituteUses.single().effectiveDurationMs)
        assertEquals(8, budget.suggestions.single().totalShootSeconds)
    }

    @Test
    fun `swap preview on confirmed slot keeps old footage until confirmed and replace uses unified engine`() {
        val five = fiveShotTwoGap()
        val altWindow = clip(
            id = 105L, type = ShotType.MEDIUM, durationMs = 4_200L, trimEndMs = 4_200L, includeInEdit = false,
            voiceNote = "另一个窗边镜头", filePath = "/tmp/fa_alt_window.mp4"
        )
        val fixture = five.copy(clips = five.clips + altWindow)
        val plan = planOf(fixture)
        val session = AnimaticSession(projectId, swapPreview = mapOf(11L to 105L), activeSlotId = 11L)
        val preview = previewOf(fixture, plan, session = session)

        val window = preview.items.first { it.slotId == 11L }
        // 已确认槽位换片预览：在真正确认前仍显示旧真实素材（100），实拍时长 / 草稿都不变。
        assertEquals(AnimaticItemKind.REAL, window.kind)
        assertEquals(100L, window.clipId)
        assertEquals(4_000L, window.realDurationMs)
        assertNotNull(window.swapPreview)
        assertEquals(105L, window.swapPreview!!.clipId)
        assertTrue(window.swapPreview!!.replacesConfirmed)
        assertEquals(4_200L, window.swapPreview!!.durationMs)
        assertTrue(window.swapOptions.any { it.clipId == 105L })
        assertTrue(window.swapOptions.none { it.clipId == 100L })
        assertEquals(13_000L, preview.stats.realDurationMs)
        assertEquals(listOf(100L, 101L, 102L), preview.draftPlan.clips.map { it.clipId })

        // 统一引擎替换（换片确认）：旧目标移除、新目标写入，被拒时状态不变。
        val state = ShotGoalProjectState(targets = five.targets)
        val replaced = ShotGoalEngine.planReplaceConfirmedForSlot(
            clips = fixture.clips, slots = five.slots, state = state,
            slotId = 11L, newClipId = 105L, nowMs = 9_000L
        )
        assertTrue(replaced.outcome is ShotGoalActionOutcome.Confirmed)
        val targets2 = replaced.state.targets
        assertTrue(targets2.none { it.slotId == 11L && it.sourceKey == "/tmp/fa_window.mp4" })
        assertTrue(targets2.any { it.slotId == 11L && it.sourceKey == "/tmp/fa_alt_window.mp4" })
        assertEquals(3, targets2.size)

        // 确认后：窗边变为 105（4.2 秒），旧素材 100 不再出现在真实素材 / 草稿里。
        val clipsAfter = fixture.clips.map {
            when (it.id) {
                105L -> it.copy(slotId = 11L)
                100L -> it.copy(slotId = null)
                else -> it
            }
        }
        val fixtureAfter = Fixture(five.slots, clipsAfter, five.facts, targets2)
        val planAfter = planOf(fixtureAfter)
        val previewAfter = previewOf(fixtureAfter, planAfter)
        val newWindow = previewAfter.items.first { it.slotId == 11L }
        assertEquals(105L, newWindow.clipId)
        assertEquals(4_200L, newWindow.realDurationMs)
        assertNull(newWindow.swapPreview)
        assertEquals(3, previewAfter.stats.realCount)
        assertEquals(2, previewAfter.stats.gapCount)
        assertEquals(13_200L, previewAfter.stats.realDurationMs)
        assertEquals(listOf(105L, 101L, 102L), previewAfter.draftPlan.clips.map { it.clipId })
        assertTrue(previewAfter.draftPlan.excludedClipIds.contains(100L))
        assertEquals(1, previewAfter.items.count { it.kind == AnimaticItemKind.REAL && it.clipId == 105L })
        // 确认后即使会话里残留同一素材的换片预览，也不再显示「待确认换片」横幅。
        val stalePreview = previewOf(fixtureAfter, planAfter, session = AnimaticSession(projectId, swapPreview = mapOf(11L to 105L)))
        assertNull(stalePreview.items.first { it.slotId == 11L }.swapPreview)
        assertEquals(105L, stalePreview.items.first { it.slotId == 11L }.clipId)

        // 换片到已确认给其它分镜的素材：统一引擎要求「明确复用」，纯逻辑返回原状态（不丢旧目标，不自动复用）。
        val conflict = ShotGoalEngine.planReplaceConfirmedForSlot(
            clips = fixture.clips, slots = five.slots, state = state,
            slotId = 11L, newClipId = 101L, nowMs = 9_001L
        )
        assertTrue(conflict.outcome is ShotGoalActionOutcome.NeedsExplicitReuse)
        assertEquals(state.targets, conflict.state.targets)
        assertTrue(conflict.state.targets.any { it.slotId == 11L && it.sourceKey == "/tmp/fa_window.mp4" })

        // 换片到低画质素材：被统一引擎拒绝，状态不变。
        val low = clip(
            id = 106L, type = ShotType.MEDIUM, includeInEdit = false, filePath = "/tmp/fa_low.mp4",
            sharpness = 20, exposure = 20, stability = 20
        )
        val rejected = ShotGoalEngine.planReplaceConfirmedForSlot(
            clips = fixture.clips + low, slots = five.slots, state = state,
            slotId = 11L, newClipId = 106L, nowMs = 9_002L
        )
        assertTrue(rejected.outcome is ShotGoalActionOutcome.Rejected)
        assertEquals(state.targets, rejected.state.targets)
    }

    // ------------------------------------------------------------------
    // 7. 占位隔离 / 离线 / 版本不变（静态约束 + 不变量）
    // ------------------------------------------------------------------

    @Test
    fun `placeholder text stays out of timeline facts completion draft and export code`() {
        val five = fiveShotTwoGap()
        val plan = planOf(five)
        val preview = previewOf(five, plan)
        val draft = preview.draftPlan
        val placeholderTexts = preview.items.filter { it.kind == AnimaticItemKind.PLACEHOLDER }.map { it.placeholderText }
        val guardText = preview.items.first { it.slotId == 10L }.placeholderText

        assertEquals(2, placeholderTexts.size)
        assertTrue(placeholderTexts.all { it.startsWith(AnimaticCopy.PLACEHOLDER_PREFIX) })
        assertTrue(guardText.contains("门头与街道远景"))

        // 占位文字只在试看模型 / 界面里：不在指纹、完成率、已确认 / 已入剪计数、草稿片段、事实或片段文本里。
        assertFalse(plan.fingerprint.contains(AnimaticCopy.PLACEHOLDER_PREFIX))
        assertFalse(plan.fingerprint.contains("占位"))
        assertEquals(3, plan.confirmedSlots)
        assertEquals(2, plan.inEditSlots)
        assertEquals(2, plan.engineGapCount)
        assertFalse(plan.summaryLine.contains(AnimaticCopy.PLACEHOLDER_PREFIX))
        assertEquals(3, preview.stats.realCount)
        assertEquals(2, preview.stats.gapCount)
        assertEquals(17, preview.stats.estimatedReshootSeconds)
        // 草稿摘要允许说明「缺口占位 N 处不写入」，但任何占位正文 / 前缀都不会成为草稿片段内容。
        assertTrue(draft.clips.none { clip ->
            placeholderTexts.any { clip.title.contains(it) || clip.mediaNote.contains(it) }
        })
        assertTrue(draft.clips.all { it.clipId in setOf(100L, 101L, 102L) })
        assertTrue(draft.clips.none { it.clipId == 103L })
        assertTrue(five.clips.none { clip ->
            listOf(clip.voiceNote, clip.subtitleDraft, clip.locationHint, clip.visualTags, clip.selectionReason)
                .any { field -> placeholderTexts.any { field.contains(it) } }
        })
        assertTrue(five.facts.none { fact ->
            listOf(fact.label, fact.valueText).any { field -> placeholderTexts.any { field.contains(it) } }
        })
        // 汇总计数与 06 计划保持一致（占位不改缺口数 / 完成率，只有确认才消除缺口）。
        assertEquals(plan.engineGapCount, preview.stats.gapCount)
        assertFalse(preview.stats.allComplete)

        // 静态扫描：占位文案常量只允许出现在 09 自己的模型文件；导出 / 素材库 / 事实账本 / 完成率相关代码不引用占位模型。
        val mainRoot = mainJavaRoot()
        val placeholderLiteralFiles = mainRoot.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .filter { it.readText(Charsets.UTF_8).contains("【临时占位") }
            .map { it.relativeTo(mainRoot).invariantSeparatorsPath }
            .toList()
        assertTrue(
            "只应有 09 模型文件包含占位前缀字面量：$placeholderLiteralFiles",
            placeholderLiteralFiles.isNotEmpty() &&
                placeholderLiteralFiles.all { it.startsWith("animatic/") || it == "ui/screens/AnimaticPreviewDialog.kt" }
        )
        listOf(
            "cloud/LocalTimelineExporter.kt",
            "cloud/OtioProjectExporter.kt",
            "cloud/SubtitleExporter.kt",
            "factledger/FactLedgerEngine.kt",
            "qa/PrePublishQaEngine.kt",
            "edge/PostShootGapReportBuilder.kt"
        ).forEach { rel ->
            val text = source(rel)
            assertFalse("$rel 不应引用试看占位模型", text.contains("AnimaticCopy") || text.contains("AnimaticPreview"))
            assertFalse("$rel 不应包含占位文字", text.contains("【临时占位"))
        }
        // 生成草稿的仓库实现：只更新片段裁剪 / 顺序 / 入剪与版本表，不插入片段 / 事实 / 字幕 / 动效。
        val repoAnimatic = source("data/CueRepositoryAnimatic.kt")
        assertTrue(repoAnimatic.contains("generateAnimaticDraftImpl"))
        assertTrue(repoAnimatic.contains("userLocked"))
        assertTrue(repoAnimatic.contains("confirmedClipIds"))
        listOf(
            "insertClip", "deleteUnverifiedFactChecks", "insertFactCheck", "fact_checks", "insertSubtitleCue",
            "insertMotionOverlay", "placeholderText", "AnimaticPreviewItem"
        ).forEach { token ->
            assertFalse("CueRepositoryAnimatic.kt 不应出现 $token", repoAnimatic.contains(token))
        }
    }

    @Test
    fun `task 09 stays offline uses no new dependencies and keeps version and room schema untouched`() {
        val files = listOf(
            "animatic/AnimaticModels.kt",
            "animatic/AnimaticPreviewEngine.kt",
            "ui/MainViewModelAnimatic.kt",
            "ui/screens/AnimaticPreviewDialog.kt",
            "data/CueRepositoryAnimatic.kt"
        )
        val offlineTokens = listOf(
            "http://", "https://", "okhttp", "HttpURLConnection", "java.net.URL", "java.net.Socket", "Socket(",
            "LocationManager", "getLastKnownLocation", "ACCESS_FINE_LOCATION", "ACCESS_COARSE_LOCATION"
        )
        files.forEach { rel ->
            val text = source(rel)
            offlineTokens.forEach { token ->
                assertFalse("$rel 不应包含 $token（任务卡 09 必须离线、不采集定位）", text.contains(token))
            }
        }
        val engine = source("animatic/AnimaticPreviewEngine.kt")
        assertTrue(engine.contains("离线"))
        // 引擎不读写数据库 / 偏好 / 文件：纯 Kotlin 规则（只有仓库层的显式「生成草稿 / 换片确认」才写库）。
        listOf("dao.", "CueDatabase", "SharedPreferences", "FileOutputStream", "System.currentTimeMillis").forEach { token ->
            assertFalse("AnimaticPreviewEngine 不应直接访问 $token", engine.contains(token))
        }
        assertTrue(engine.contains("planBudget"))
        assertTrue(engine.contains("buildDraft"))
        // 复用 06 的排序 / 估计 / 状态：09 引擎不重新实现 estimatedShootSeconds 公式。
        assertTrue(engine.contains("LeaveRemedyEngine.targetSeconds"))
        assertTrue(engine.contains("LeaveRemedyEngine.estimatedShootSeconds"))
        assertTrue(engine.contains("plan.openEntries"))
        val viewModelAnimatic = source("ui/MainViewModelAnimatic.kt")
        assertTrue(viewModelAnimatic.contains("buildAnimaticPreviewFlow"))
        assertTrue(viewModelAnimatic.contains("startRemedyShoot"))
        // 任务卡 09 交付时为 24 / 0.17.1；v0.20.0 集成发布（11c）由集成统一递增为 27 / 0.20.0；
        // S06 候选冻结（v0.21.0）统一递增为 28 / 0.21.0；D-01/D-02/D-03 修复后重新冻结（v0.21.1）统一递增为 29 / 0.21.1；
        // P08 候选集成（v0.22.0）统一递增为 30 / 0.22.0；P08-r2 集成（FIX1 + FIX2）统一递增为 31 / 0.22.1；
        // R 系列集成（R11–R15 + R17 + R18 + R19）统一递增为 32 / 0.23.0
        // （本断言随集成版本同步，Room 仍为 v19 零迁移，联网 / 定位依赖仍然禁止）。
        val gradle = repoFile("build.gradle.kts").readText(Charsets.UTF_8)
        assertTrue(gradle.contains("versionCode = 32"))
        assertTrue(gradle.contains("versionName = \"0.23.0\""))
        assertFalse(gradle.contains("versionCode = 31"))
        assertFalse(gradle.contains("versionName = \"0.22.1\""))
        val schema = repoFile("schemas/com.cuelens.app.data.CueDatabase/19.json").readText(Charsets.UTF_8)
        assertTrue(schema.contains("\"version\": 19"))
        listOf("okhttp", "retrofit", "ktor", "volley", "play-services-location").forEach { dep ->
            assertFalse("不应新增联网 / 定位依赖 $dep", gradle.contains(dep))
        }
        val manifest = repoFile("src/main/AndroidManifest.xml").readText(Charsets.UTF_8)
        assertFalse(manifest.contains("ACCESS_FINE_LOCATION"))
        assertFalse(manifest.contains("ACCESS_COARSE_LOCATION"))
        assertFalse(manifest.contains("ACCESS_BACKGROUND_LOCATION"))
    }

    // ------------------------------------------------------------------
    // 静态文件辅助
    // ------------------------------------------------------------------

    private fun mainJavaRoot(): File {
        val candidates = listOf(
            File("src/main/java/com/cuelens/app"),
            File("app/src/main/java/com/cuelens/app"),
            File("android/app/src/main/java/com/cuelens/app")
        )
        candidates.firstOrNull { it.isDirectory }?.let { return it }
        return generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "android/app/src/main/java/com/cuelens/app") }
            .firstOrNull { it.isDirectory }
            ?: error("找不到主源码目录")
    }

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

/** 测试断言用：待确认占位项的候选有效区间（放在 effectiveStart/End，仅用于播放器临时裁剪）。 */
private fun com.cuelens.app.animatic.AnimaticPreviewItem.pendingEffectiveWindowOrZero(): Long =
    if (effectiveEndMs > effectiveStartMs) effectiveEndMs - effectiveStartMs else 0L

/** 任务卡 09 文案常量（测试里简写，避免与 remedy 的 LeaveRemedyCopy 混淆）。 */
private const val LeaveRemedyCopyPhoto = "照片替代视频（静态照片动态运镜，非实拍视频）"
