package com.cuelens.app

import com.cuelens.app.camera.ManualRangeLock
import com.cuelens.app.camera.StableRangeApplied
import com.cuelens.app.camera.StableRangeRecord
import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.FactCheckEntity
import com.cuelens.app.data.ShotSlotEntity
import com.cuelens.app.edge.PostShootGapReportBuilder
import com.cuelens.app.edge.ShotGoalEngine
import com.cuelens.app.model.ConfirmedTarget
import com.cuelens.app.model.NarrativePurpose
import com.cuelens.app.model.PostShootGapReport
import com.cuelens.app.model.ShotGoal
import com.cuelens.app.model.ShotSize
import com.cuelens.app.model.ShotType
import com.cuelens.app.model.SlotGapStatus
import com.cuelens.app.remedy.GapAfterLeave
import com.cuelens.app.remedy.GapNecessity
import com.cuelens.app.remedy.GapSubstituteKind
import com.cuelens.app.remedy.LeaveRemedyCopy
import com.cuelens.app.remedy.LeaveRemedyEngine
import com.cuelens.app.remedy.LeaveRemedyPlan
import com.cuelens.app.remedy.LeaveRemedyState
import com.cuelens.app.remedy.RemedyAction
import com.cuelens.app.remedy.RemedyEntry
import com.cuelens.app.remedy.RemedyEntryState
import com.cuelens.app.remedy.RemedyMediaKind
import com.cuelens.app.remedy.RemedyTransitions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 任务卡 06 · 收工补救方案纯逻辑验收（JVM，不依赖 Android / 网络 / 定位）。
 *
 * 覆盖：五镜验收场景（缺门头 / 插座 / 评价；门头有可用照片、插座无替代、评价可后录）的排序、理由、预计时间、
 * 首屏最多两条与展开其余；四选一；候选试看确认关系；已确认未入剪不要求重拍；跳过 / 稍后 / 口述 / 删断言不算已拍；
 * 补拍待办仅在用户确认后消除缺口；去重指纹；纯导入项目；全部完成；跨项目与重启；05 有效区间参与有效时长。
 */
class LeaveRemedyEngineTest {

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
        filePath: String = "/tmp/test_$id.mp4",
        sharpness: Int = 88,
        exposure: Int = 85,
        stability: Int = 86,
        slotId: Long? = null,
        capturedAt: Long = id * 1_000L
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
        includeInEdit = includeInEdit,
        trimStartMs = trimStartMs,
        trimEndMs = trimEndMs,
        mediaSourceType = mediaSourceType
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

    private fun fact(
        id: Long,
        label: String,
        value: String,
        verified: Boolean = false,
        sourceClipId: Long? = null
    ) = FactCheckEntity(
        id = id,
        projectId = projectId,
        category = "OTHER",
        label = label,
        valueText = value,
        verified = verified,
        sourceClipId = sourceClipId
    )

    /** 五镜验收项目：门头（缺）、窗边（已确认）、拉花（已确认）、插座（缺）、评价（缺）。 */
    private data class FiveShot(
        val slots: List<ShotSlotEntity>,
        val clips: List<ClipEntity>,
        val facts: List<FactCheckEntity>,
        val targets: List<ConfirmedTarget>
    )

    private fun fiveShot(photoInEdit: Boolean = false, withPhoto: Boolean = true, withFacts: Boolean = true): FiveShot {
        val slots = listOf(
            slot(10L, 0, ShotType.WIDE, "门头与街道远景", "拍清楚店铺招牌与周边街道氛围（3~5 秒）"),
            slot(11L, 1, ShotType.MEDIUM, "窗边座位", "交代窗边自习座位与光线"),
            slot(12L, 2, ShotType.CLOSE_UP, "拉花特写", "靠近拍杯面拉花纹理"),
            slot(13L, 3, ShotType.CLOSE_UP, "插座特写", "拍清楚座位旁有没有插座"),
            slot(14L, 4, ShotType.TALKING, "现场评价", "说说这杯拿铁的味道、价格与推荐理由")
        )
        val window = clip(
            id = 100L, type = ShotType.MEDIUM, voiceNote = "窗边挺适合自习，但我坐的那排没看到插座"
        )
        val latte = clip(id = 101L, type = ShotType.CLOSE_UP, voiceNote = "这杯拿铁偏甜，回头再细说评价")
        val baseClips = listOf(window, latte)
        val photo = clip(
            id = 102L,
            type = ShotType.CLOSE_UP, // 相册导入照片默认动态运镜片段 3.5 秒、自动景别为特写
            mediaSourceType = "PHOTO_MOTION",
            durationMs = 3_500L,
            trimEndMs = 3_500L,
            includeInEdit = photoInEdit,
            filePath = "/tmp/storefront_photo_motion.mp4",
            sharpness = 92,
            exposure = 90,
            stability = 96
        )
        val clips = if (withPhoto) baseClips + photo else baseClips
        val facts = if (withFacts) listOf(
            fact(201L, "插座情况", "我坐的那排没看到插座", verified = false, sourceClipId = 100L),
            fact(202L, "店铺招牌", "校园咖啡店（已核对）", verified = true, sourceClipId = 100L),
            fact(203L, "口味评价", "拿铁偏甜，回头再细说评价", verified = false, sourceClipId = 101L)
        ) else emptyList()
        val targets = listOf(confirmed(window, 11L, 1L), confirmed(latte, 12L, 2L))
        return FiveShot(slots, clips, facts, targets)
    }

    private fun reportOf(
        slots: List<ShotSlotEntity>,
        clips: List<ClipEntity>,
        targets: List<ConfirmedTarget> = emptyList(),
        purposes: List<com.cuelens.app.model.ConfirmedPurpose> = emptyList(),
        title: String = "校园咖啡店"
    ): PostShootGapReport = PostShootGapReportBuilder.build(
        projectId = projectId,
        projectTitle = title,
        slots = slots,
        clips = clips,
        targets = targets,
        purposes = purposes
    )

    private fun planOf(
        slots: List<ShotSlotEntity>,
        clips: List<ClipEntity>,
        facts: List<FactCheckEntity> = emptyList(),
        targets: List<ConfirmedTarget> = emptyList(),
        state: LeaveRemedyState = LeaveRemedyState(projectId),
        pendingReshoot: com.cuelens.app.reshoot.PendingReshootRecord? = null,
        stableRecords: Map<String, StableRangeRecord> = emptyMap(),
        cues: List<com.cuelens.app.data.SubtitleCueEntity> = emptyList(),
        title: String = "校园咖啡店"
    ): LeaveRemedyPlan {
        val report = reportOf(slots, clips, targets, title = title)
        return LeaveRemedyEngine.build(
            LeaveRemedyEngine.Input(
                projectId = projectId,
                projectTitle = title,
                report = report,
                slots = slots,
                clips = clips,
                facts = facts,
                state = state,
                pendingReshoot = pendingReshoot,
                stableRecords = stableRecords,
                subtitleCues = cues
            )
        )
    }

    private fun LeaveRemedyPlan.entry(slotId: Long): RemedyEntry =
        (openEntries + pendingEntries + deferredEntries).firstOrNull { it.slotId == slotId }
            ?: error("找不到槽位 $slotId 的补救项")

    // ------------------------------------------------------------------
    // 1. 五镜验收：排序 / 首屏最多两条 / 理由 / 预计时间 / 照片替代视频 / 已离开现场口径
    // ------------------------------------------------------------------

    @Test
    fun `acceptance five shot project ranks socket first then storefront photo then review`() {
        val five = fiveShot()
        val state = LeaveRemedyState(projectId)
        val plan = planOf(five.slots, five.clips, five.facts, five.targets, state)

        // 两个已确认槽位（窗边 / 拉花）不算缺口；门头 / 插座 / 评价为缺口。
        assertEquals(3, plan.engineGapCount)
        assertEquals(listOf(13L, 10L, 14L), plan.openEntries.map { it.slotId })
        // 首屏最多两条：插座、门头；评价可展开。
        assertEquals(listOf(13L, 10L), plan.firstScreen.map { it.slotId })
        assertEquals(listOf(14L), plan.moreOpen.map { it.slotId })
        assertEquals(1, plan.moreOpenCount)
        assertTrue(plan.needsAttention)
        assertFalse(plan.allComplete)

        // 第一建议：插座 —— 必需且离场后无法补拍、无可用替代、可用素材 0 秒。
        val socket = plan.firstScreen[0]
        assertEquals(GapNecessity.MISSING_ESSENTIAL, socket.necessity)
        assertEquals(GapAfterLeave.CANNOT_RESHOOT, socket.afterLeave)
        assertEquals(GapSubstituteKind.NONE, socket.substituteKind)
        assertEquals(0L, socket.usableDurationMs)
        assertTrue("插座不应把照片当替代：${socket.substitutes}", socket.substitutes.isEmpty())
        assertTrue(socket.reasonLine.contains("必需（完全缺失）"))
        assertTrue(socket.reasonLine.contains("离场后无法补拍"))
        assertTrue(socket.reasonLine.contains("无可用替代"))
        assertTrue(socket.reasonLine.contains("0.0 秒"))
        assertTrue(socket.reasonLine.contains("建议现在补拍"))
        assertEquals(8, socket.estimatedShootSeconds)
        assertEquals("预计拍摄约 8 秒", socket.estimatedTimeLabel)
        val topReason = LeaveRemedyEngine.topReasonLine(socket)
        assertTrue(topReason.startsWith("「插座特写」排第一："))
        assertTrue(topReason.contains("无可用替代"))

        // 第二建议：门头 —— 本项目有 1 张真实照片可替代（3.5 秒，明确照片替代视频）。
        val storefront = plan.firstScreen[1]
        assertEquals(GapSubstituteKind.PROJECT_PHOTO, storefront.substituteKind)
        assertEquals(3_500L, storefront.usableDurationMs)
        assertEquals(1, storefront.substitutes.size)
        val photo = storefront.substitutes.single()
        assertEquals(102L, photo.clipId)
        assertEquals(RemedyMediaKind.PHOTO, photo.kind)
        assertEquals(LeaveRemedyCopy.PHOTO_REPLACES_VIDEO, photo.relationLabel)
        assertTrue(photo.kindLabel.contains("照片"))
        assertTrue(photo.relationLabel.contains("非实拍视频"))
        assertTrue(photo.sourceLabel.contains("本项目真实照片"))
        assertTrue(storefront.reasonLine.contains("本项目有照片可替代"))
        assertTrue(storefront.reasonLine.contains("3.5 秒"))
        assertTrue(storefront.reasonLine.contains("优先用已有照片"))
        assertEquals(9, storefront.estimatedShootSeconds)

        // 展开项：评价 —— 可后录口述；已有原话与待核对事实被找出，但不冒充画面替代。
        val review = plan.moreOpen.single()
        assertEquals(GapSubstituteKind.ORAL_FALLBACK, review.substituteKind)
        assertEquals(GapAfterLeave.CAN_RECORD_LATER, review.afterLeave)
        assertEquals(0L, review.usableDurationMs)
        assertTrue(review.substitutes.isEmpty())
        assertTrue(review.reasonLine.contains("离场后可后录口述"))
        assertTrue(review.reasonLine.contains("可改口述说明或保留原话"))
        assertTrue(review.reasonLine.contains("可后录口述"))
        assertEquals(10, review.estimatedShootSeconds)
        assertEquals("预计后录约 10 秒", review.estimatedTimeLabel)
        assertTrue(review.relatedAssertions.any { it.contains("评价") })
        assertTrue(review.relatedFactNotes.any { it.id == 203L })

        // 插座的相关原话 / 待核对事实被找出，供离场后口述说明或删断言。
        assertTrue(socket.relatedAssertions.any { it.contains("插座") })
        assertTrue(socket.relatedFactNotes.any { it.id == 201L })
        assertTrue(socket.relatedAssertions.first().contains("窗边挺适合自习"))
        // 已核对事实不作为待核对；全局待核对仅 2 项，保留标识（当前无暂缓项）。
        assertEquals(listOf(201L, 203L), plan.unverifiedFacts.map { it.id })
        assertEquals(2, plan.pendingVerificationCount)

        // 确认：照片片段（自动景别特写）不会被引擎自动分给任何分镜，尤其不会顶替插座。
        val rawReport = reportOf(five.slots, five.clips, five.targets)
        assertEquals(SlotGapStatus.MISSING, rawReport.items.first { it.slotId == 13L }.status)
        assertTrue(rawReport.items.first { it.slotId == 13L }.clipIds.isEmpty())
        assertEquals(SlotGapStatus.MISSING, rawReport.items.first { it.slotId == 10L }.status)

        // 已确认的窗边 / 拉花不要求重拍。
        assertEquals(setOf(11L, 12L), plan.resolved.map { it.slotId }.toSet())
        assertTrue(plan.resolved.all { it.inEdit })
        assertTrue(plan.resolved.all { it.mediaKind == RemedyMediaKind.VIDEO })
    }

    @Test
    fun `confirming storefront photo resolves only that gap and keeps remaining states correct`() {
        val five = fiveShot(photoInEdit = false)
        val state0 = LeaveRemedyState(projectId)
        val before = planOf(five.slots, five.clips, five.facts, five.targets, state0)
        val fingerprintBefore = before.fingerprint

        // 用户在候选面板先试看照片，再确认与「门头」的关系（照片替代视频，acceptMismatch=true）。
        val outcome = ShotGoalEngine.planConfirmTarget(
            clips = five.clips,
            slots = five.slots,
            state = com.cuelens.app.model.ShotGoalProjectState(targets = five.targets),
            clipId = 102L,
            slotId = 10L,
            acceptMismatch = true,
            nowMs = 5_000L
        )
        assertTrue(outcome.outcome is com.cuelens.app.model.ShotGoalActionOutcome.Confirmed)
        val targets1 = outcome.state.targets
        val clips1 = five.clips.map { if (it.id == 102L) it.copy(slotId = 10L) else it }
        var remedyState = RemedyTransitions.confirmUseExisting(
            state = RemedyTransitions.startShoot(state0, "remedy-1-10-1", 10L, "门头与街道远景", 1_000L),
            slotId = 10L,
            clipId = 102L,
            nowMs = 5_000L
        )
        assertNull("确认后不再有待办", remedyState.pendingShoot)
        assertTrue(remedyState.recordFor(10L)!!.isConfirmed)

        val after = planOf(five.slots, clips1, five.facts, targets1, remedyState)
        // 门头已确认但未入剪 → 不要求重拍，明确标出照片替代视频；其余两项状态不变。
        val storefront = after.resolved.first { it.slotId == 10L }
        assertEquals(RemedyMediaKind.PHOTO, storefront.mediaKind)
        assertFalse(storefront.inEdit)
        assertTrue(storefront.confirmedViaRemedy)
        assertTrue(storefront.summary.contains("照片替代视频"))
        assertTrue(storefront.summary.contains("未入剪，不要求重拍"))
        assertTrue(after.resolved.none { it.slotId == 13L || it.slotId == 14L })

        assertEquals(listOf(13L, 14L), after.openEntries.map { it.slotId })
        assertEquals(listOf(13L, 14L), after.firstScreen.map { it.slotId })
        assertTrue(after.moreOpen.isEmpty())
        assertEquals(2, after.engineGapCount)
        assertEquals(3, after.confirmedSlots)
        assertEquals(2, after.inEditSlots) // 照片确认但未入剪，不计已入剪
        assertFalse("门头已确认，照片不再作为缺口替代", after.openEntries.any { it.slotId == 10L })
        assertEquals("插座特写", after.firstScreen.first().title)
        // 已确认后指纹变化（门头离开缺口集合），允许下一次「去剪辑」再提示一次。
        assertNotEquals(fingerprintBefore, after.fingerprint)
        assertTrue(LeaveRemedyEngine.shouldAutoPrompt(before, null))
        assertFalse(LeaveRemedyEngine.shouldAutoPrompt(before, before.fingerprint))
        assertTrue(LeaveRemedyEngine.shouldAutoPrompt(after, before.fingerprint))
        assertFalse(LeaveRemedyEngine.shouldAutoPrompt(after, after.fingerprint))
    }

    // ------------------------------------------------------------------
    // 2. 四项排序规则
    // ------------------------------------------------------------------

    @Test
    fun `ranking follows necessity then reshot-ability then substitute then effective duration`() {
        // 必需程度：完全缺失 > 画质偏低待改善。
        run {
            val slots = listOf(slot(10L, 0, ShotType.WIDE, "全景A"), slot(11L, 1, ShotType.WIDE, "全景B"))
            val low = clip(100L, ShotType.WIDE, sharpness = 20, slotId = 11L, filePath = "/tmp/low.mp4")
            val plan = planOf(slots, listOf(low))
            assertEquals(listOf(10L, 11L), plan.openEntries.map { it.slotId })
            assertEquals(GapNecessity.MISSING_ESSENTIAL, plan.openEntries[0].necessity)
            assertEquals(GapNecessity.LOW_QUALITY_IMPROVE, plan.openEntries[1].necessity)
            assertEquals(SlotGapStatus.LOW_QUALITY, plan.openEntries[1].engineStatus)
        }
        // 离场后能否补拍：离场后无法补拍（即使有照片可替代）仍排在可后录口述之前。
        run {
            val slots = listOf(slot(10L, 0, ShotType.WIDE, "门头"), slot(11L, 1, ShotType.TALKING, "评价"))
            val photo = clip(100L, ShotType.CLOSE_UP, mediaSourceType = "PHOTO_MOTION", durationMs = 3_500L, trimEndMs = 3_500L, filePath = "/tmp/p.mp4")
            val plan = planOf(slots, listOf(photo))
            assertEquals(listOf(10L, 11L), plan.openEntries.map { it.slotId })
            assertEquals(GapAfterLeave.CANNOT_RESHOOT, plan.openEntries[0].afterLeave)
            assertEquals(GapSubstituteKind.PROJECT_PHOTO, plan.openEntries[0].substituteKind)
            assertEquals(GapAfterLeave.CAN_RECORD_LATER, plan.openEntries[1].afterLeave)
            assertEquals(GapSubstituteKind.ORAL_FALLBACK, plan.openEntries[1].substituteKind)
        }
        // 有无可用替代：同为特写缺失，有自有视频候选（景别不符但画质良好）的排后，无替代的排前。
        run {
            val slots = listOf(slot(10L, 0, ShotType.CLOSE_UP, "菜单特写"), slot(11L, 1, ShotType.CLOSE_UP, "拉花特写"))
            val mismatch = clip(100L, ShotType.WIDE, slotId = 11L, filePath = "/tmp/wide_linked.mp4")
            val plan = planOf(slots, listOf(mismatch))
            assertEquals(listOf(10L, 11L), plan.openEntries.map { it.slotId })
            assertEquals(GapSubstituteKind.NONE, plan.openEntries[0].substituteKind)
            assertEquals(GapSubstituteKind.PROJECT_VIDEO, plan.openEntries[1].substituteKind)
            assertEquals(1, plan.openEntries[1].substitutes.size)
            assertTrue(plan.openEntries[1].substitutes.single().ownMaterial)
        }
        // 素材有效时长：同类型来源、同替代类型时，有效时长更短的排前（1.5 秒 < 4.0 秒）。
        run {
            val slots = listOf(slot(10L, 0, ShotType.CLOSE_UP, "细节A"), slot(11L, 1, ShotType.CLOSE_UP, "细节B"))
            val shortClip = clip(100L, ShotType.WIDE, slotId = 10L, durationMs = 4_000L, trimEndMs = 1_500L, filePath = "/tmp/short.mp4")
            val longClip = clip(101L, ShotType.WIDE, slotId = 11L, durationMs = 4_000L, trimEndMs = 4_000L, filePath = "/tmp/long.mp4")
            val plan = planOf(slots, listOf(longClip, shortClip))
            assertEquals(listOf(10L, 11L), plan.openEntries.map { it.slotId })
            assertEquals(1_500L, plan.openEntries[0].usableDurationMs)
            assertEquals(4_000L, plan.openEntries[1].usableDurationMs)
            assertTrue(plan.openEntries[0].reasonLine.contains("1.5 秒"))
        }
    }

    @Test
    fun `shooting time estimates follow target type`() {
        assertEquals(9, LeaveRemedyEngine.estimatedShootSeconds(ShotGoal.of(size = ShotSize.WIDE)))
        assertEquals(8, LeaveRemedyEngine.estimatedShootSeconds(ShotGoal.of(size = ShotSize.MEDIUM)))
        assertEquals(8, LeaveRemedyEngine.estimatedShootSeconds(ShotGoal.of(size = ShotSize.CLOSE_UP)))
        assertEquals(10, LeaveRemedyEngine.estimatedShootSeconds(ShotGoal.of(purpose = NarrativePurpose.TALKING)))
        assertEquals(8, LeaveRemedyEngine.estimatedShootSeconds(ShotGoal.of(purpose = NarrativePurpose.TRANSITION)))
        assertEquals(9, LeaveRemedyEngine.estimatedShootSeconds(ShotGoal.of(purpose = NarrativePurpose.INTERACTION)))
        assertEquals(
            "预计拍摄约 8 秒",
            LeaveRemedyEngine.estimatedTimeLabel(ShotGoal.of(size = ShotSize.CLOSE_UP), 8)
        )
        assertEquals(
            "预计后录约 10 秒",
            LeaveRemedyEngine.estimatedTimeLabel(ShotGoal.of(purpose = NarrativePurpose.TALKING), 10)
        )
    }

    // ------------------------------------------------------------------
    // 3. 四选一 + 已离开现场：跳过 / 稍后 / 口述 / 删断言都不算已拍
    // ------------------------------------------------------------------

    @Test
    fun `skip later oral note and dropped assertion never count as shot and keep pending verification`() {
        val five = fiveShot()
        val basePlan = planOf(five.slots, five.clips, five.facts, five.targets, LeaveRemedyState(projectId))
        val fp = basePlan.fingerprint
        val now = 10_000L

        // 本次跳过：缺口数、已确认数、指纹都不变；单纯跳过不算已拍。
        var state = RemedyTransitions.defer(LeaveRemedyState(projectId), 13L, RemedyAction.SKIP, nowMs = now)
        var plan = planOf(five.slots, five.clips, five.facts, five.targets, state)
        assertEquals(3, plan.engineGapCount)
        assertEquals(2, plan.confirmedSlots)
        assertEquals(0, plan.resolved.count { it.slotId == 13L })
        assertEquals(fp, plan.fingerprint)
        val skipped = plan.deferredEntries.single { it.slotId == 13L }
        assertEquals(RemedyEntryState.SKIPPED, skipped.state)
        assertEquals(LeaveRemedyCopy.SKIP_NOT_SHOT, skipped.stateLabel)
        assertEquals(listOf(10L, 14L), plan.openEntries.map { it.slotId })
        assertTrue(plan.deferredEntries.all { it.engineStatus != SlotGapStatus.COVERED })

        // 稍后处理：同样不算已拍。
        state = RemedyTransitions.defer(state, 10L, RemedyAction.LATER, nowMs = now + 1)
        plan = planOf(five.slots, five.clips, five.facts, five.targets, state)
        assertEquals(3, plan.engineGapCount)
        assertEquals(RemedyEntryState.LATER, plan.entry(10L).state)
        assertEquals(LeaveRemedyCopy.LATER_NOT_SHOT, plan.entry(10L).stateLabel)
        assertEquals(listOf(14L), plan.openEntries.map { it.slotId })
        assertEquals(fp, plan.fingerprint)
        assertTrue(plan.needsAttention)

        // 用户主动标记已离开现场 + 对评价保存口述说明：不算已拍，保留待核对标识。
        state = RemedyTransitions.setLeftScene(state, true, now + 2)
        state = RemedyTransitions.defer(state, 14L, RemedyAction.ORAL_NOTE, "拿铁偏甜，下次还会来（口述，无画面）", now + 3)
        plan = planOf(five.slots, five.clips, five.facts, five.targets, state)
        assertTrue(plan.leftScene)
        assertEquals(now + 2, plan.leftSceneAtMs)
        assertEquals(3, plan.engineGapCount)
        assertTrue(plan.openEntries.isEmpty())
        // 暂缓列表仍按同一四项排序：插座（无替代）→ 门头（照片可替代）→ 评价（口述说明）。
        assertEquals(listOf(13L, 10L, 14L), plan.deferredEntries.map { it.slotId })
        val oral = plan.entry(14L)
        assertEquals(RemedyEntryState.ORAL_PENDING, oral.state)
        assertEquals(LeaveRemedyCopy.ORAL_PENDING_LABEL, oral.stateLabel)
        assertTrue(oral.stateLabel.contains("待核对"))
        assertEquals("拿铁偏甜，下次还会来（口述，无画面）", oral.note)
        assertFalse(plan.needsAttention) // 三项均已暂缓：不再自动弹窗，仍可从首页/剪辑台主动查看
        assertFalse(plan.allComplete)
        assertTrue(plan.summaryLine.contains("已暂缓 3"))
        assertEquals(fp, plan.fingerprint)
        // 三项全部暂缓时仍列出未核对事实；口述后待核对数量不减。
        assertEquals(2, plan.unverifiedFacts.size)
        assertTrue(plan.pendingVerificationCount >= 3)

        // 离场后逐条：提示优先已有真实素材 / 口述说明或删断言。
        val deferredSocket = plan.entry(13L)
        assertTrue(deferredSocket.afterLeaveHint.contains("无可用替代"))
        assertTrue(deferredSocket.reasonLine.contains("已离开现场"))
        val deferredStorefront = plan.entry(10L)
        assertTrue(deferredStorefront.afterLeaveHint.contains("优先用本项目真实"))
        assertTrue(deferredStorefront.afterLeaveHint.contains("照片替代视频会明确标注类型"))

        // 撤销离场。
        state = RemedyTransitions.setLeftScene(state, false, now + 4)
        plan = planOf(five.slots, five.clips, five.facts, five.targets, state)
        assertFalse(plan.leftScene)
        assertNull(plan.leftSceneAtMs)

        // 重新处理：回到待处理并重新进入排序建议。
        state = RemedyTransitions.resetDisposition(state, 13L)
        plan = planOf(five.slots, five.clips, five.facts, five.targets, state)
        assertEquals(listOf(13L), plan.openEntries.map { it.slotId })
        assertEquals(listOf(10L, 14L), plan.deferredEntries.map { it.slotId })
    }

    @Test
    fun `dropping unsupported assertion records text and fact ids but keeps gap open`() {
        val five = fiveShot()
        val state = RemedyTransitions.defer(
            state = RemedyTransitions.setLeftScene(LeaveRemedyState(projectId), true, 100L),
            slotId = 13L,
            action = RemedyAction.DROP_ASSERTION,
            note = "我坐的那排没看到插座",
            nowMs = 200L,
            factIds = listOf(201L)
        )
        // 模拟仓库层删除待核对事实行后的剩余事实（已核对 202 与评价待核对 203 保留）。
        val remainingFacts = five.facts.filterNot { it.id == 201L }
        val plan = planOf(five.slots, five.clips, remainingFacts, five.targets, state)
        assertEquals(3, plan.engineGapCount)
        val dropped = plan.entry(13L)
        assertEquals(RemedyEntryState.ASSERTION_DROPPED, dropped.state)
        assertEquals(LeaveRemedyCopy.ASSERTION_DROPPED_LABEL, dropped.stateLabel)
        assertEquals("我坐的那排没看到插座", dropped.note)
        assertTrue(plan.resolved.none { it.slotId == 13L })
        assertEquals(listOf(203L), plan.unverifiedFacts.map { it.id })
        assertEquals(listOf(201L), state.droppedFor(13L)?.factIds)
        // 撤销处置同时清掉删断言记录。
        val reset = RemedyTransitions.resetDisposition(state, 13L)
        assertNull(reset.droppedFor(13L))
        assertNull(reset.recordFor(13L))
        assertTrue(reset.records.none { it.slotId == 13L })
        assertTrue(reset.droppedAssertions.none { it.slotId == 13L })
    }

    // ------------------------------------------------------------------
    // 4. 补拍：带分镜与任务标识；返回自动复算；仅用户确认后消除缺口
    // ------------------------------------------------------------------

    @Test
    fun `pending reshoot keeps gap until user confirms and task identity is carried through`() {
        val five = fiveShot(photoInEdit = false)
        val taskId = "remedy-1-13-123456"
        var state = RemedyTransitions.startShoot(LeaveRemedyState(projectId), taskId, 13L, "插座特写", 1_000L)
        assertEquals(taskId, state.pendingShoot?.taskId)
        assertEquals(13L, state.pendingShoot?.slotId)

        // 尚未录到候选：仍是待处理，带任务标识提示，指纹不变。
        val beforeShoot = planOf(five.slots, five.clips, five.facts, five.targets, state)
        assertEquals(listOf(13L, 10L, 14L), beforeShoot.openEntries.map { it.slotId })
        assertTrue(beforeShoot.openEntries.first { it.slotId == 13L }.note.contains(taskId))
        assertTrue(beforeShoot.pendingEntries.isEmpty())
        val fp0 = beforeShoot.fingerprint

        // 录到候选（挂起待预览）：片段带 slotId=13、includeInEdit=false；挂起待预览不自动归位（任务卡 06 修正），
        // 引擎只把它当「候选待确认」，不消除缺口，也不计入目标已确认。
        val candidate = clip(
            id = 110L,
            type = ShotType.CLOSE_UP,
            durationMs = 3_200L,
            trimEndMs = 3_200L,
            includeInEdit = false,
            slotId = 13L,
            filePath = "/tmp/reshoot_candidate.mp4"
        )
        val clips1 = five.clips + candidate
        state = RemedyTransitions.noteCandidate(state, taskId, 110L)
        assertEquals(110L, state.pendingShoot?.candidateClipId)
        assertNull("候选入库不写入确认", state.recordFor(13L))
        val pendingPlan = planOf(five.slots, clips1, five.facts, five.targets, state)
        // 未确认前：引擎仍是 2 项必需缺口（门头 / 评价），插座单列为「待你确认」，不算已确认、不算已拍。
        assertEquals(2, pendingPlan.engineGapCount)
        assertEquals(listOf(10L, 14L), pendingPlan.openEntries.map { it.slotId })
        assertEquals(2, pendingPlan.confirmedSlots)
        assertTrue(pendingPlan.candidateOffers.isEmpty())
        val pending = pendingPlan.pendingEntries.single()
        assertEquals(13L, pending.slotId)
        assertEquals(RemedyEntryState.PENDING_CONFIRM, pending.state)
        assertEquals(LeaveRemedyCopy.PENDING_CONFIRM_LABEL, pending.stateLabel)
        assertEquals(110L, pending.pendingClipId)
        assertEquals(110L, pending.pendingClip?.id)
        assertEquals(taskId, pending.pendingTaskId)
        assertTrue(pending.note.contains(taskId))
        assertTrue(pendingPlan.resolved.none { it.slotId == 13L })
        assertTrue(pendingPlan.needsAttention)
        assertNotEquals(fp0, pendingPlan.fingerprint)
        assertEquals(listOf(10L, 14L), pendingPlan.firstScreen.map { it.slotId })
        assertTrue(pendingPlan.summaryLine.contains("另有 1 项已录 / 已选待你确认（确认前仍算缺口）"))

        // 用户确认（待确认卡片试看后确认关系，或预览弹窗插入时间线）后才写入目标关联并消除缺口。
        val confirmOutcome = ShotGoalEngine.planConfirmTarget(
            clips = clips1,
            slots = five.slots,
            state = com.cuelens.app.model.ShotGoalProjectState(targets = five.targets),
            clipId = 110L,
            slotId = 13L,
            acceptMismatch = false,
            nowMs = 3_000L
        )
        assertTrue(confirmOutcome.outcome is com.cuelens.app.model.ShotGoalActionOutcome.Confirmed)
        val targets1 = confirmOutcome.state.targets
        state = RemedyTransitions.confirmShoot(state, taskId, 110L, 3_000L)
        assertNull(state.pendingShoot)
        assertTrue(state.recordFor(13L)!!.isConfirmed)
        assertEquals(RemedyAction.SHOOT_NOW, state.recordFor(13L)!!.action)
        assertEquals(110L, state.recordFor(13L)!!.clipId)
        assertEquals(taskId, state.recordFor(13L)!!.taskId)
        val confirmedPlan = planOf(five.slots, clips1, five.facts, targets1, state)
        assertTrue(confirmedPlan.pendingEntries.isEmpty())
        val socket = confirmedPlan.resolved.single { it.slotId == 13L }
        assertEquals(RemedyMediaKind.VIDEO, socket.mediaKind)
        assertFalse(socket.inEdit)
        assertTrue(socket.confirmedViaRemedy)
        assertTrue(socket.summary.contains("未入剪，不要求重拍"))
        assertTrue(socket.summary.contains("本次补救确认"))
        assertEquals(listOf(10L, 14L), confirmedPlan.openEntries.map { it.slotId })
        assertEquals(listOf(10L, 14L), confirmedPlan.firstScreen.map { it.slotId })
        assertEquals(3, confirmedPlan.confirmedSlots)
    }

    @Test
    fun `held for review candidate with legacy auto confirm still waits for explicit user confirmation`() {
        // 兼容旧数据 / 自动归位：即使引擎已把补拍候选记为已确认目标，只要补救待办尚未被用户确认，
        // 补救方案仍显示「待你确认」，不会抢先显示为已确认。
        val five = fiveShot()
        val taskId = "remedy-1-13-old"
        var state = RemedyTransitions.startShoot(LeaveRemedyState(projectId), taskId, 13L, "插座特写", 100L)
        val candidate = clip(id = 110L, type = ShotType.CLOSE_UP, includeInEdit = false, slotId = 13L, filePath = "/tmp/old_candidate.mp4")
        val targets = five.targets + confirmed(candidate, 13L, nowMs = 200L)
        state = RemedyTransitions.noteCandidate(state, taskId, 110L)
        val plan = planOf(five.slots, five.clips + candidate, five.facts, targets, state)
        assertTrue(plan.openEntries.none { it.slotId == 13L })
        assertEquals(13L, plan.pendingEntries.single().slotId)
        assertTrue(plan.resolved.none { it.slotId == 13L })
        assertTrue(plan.needsAttention)
        val confirmedState = RemedyTransitions.confirmShoot(state, taskId, 110L, 300L)
        val confirmedPlan = planOf(five.slots, five.clips + candidate, five.facts, targets, confirmedState)
        assertTrue(confirmedPlan.pendingEntries.isEmpty())
        assertTrue(confirmedPlan.resolved.any { it.slotId == 13L && it.confirmedViaRemedy && !it.inEdit })
    }

    @Test
    fun `retake clears stale candidate mapping and a deleted candidate falls back to open gap`() {
        val five = fiveShot()
        val taskId = "remedy-1-13-9"
        var state = RemedyTransitions.startShoot(LeaveRemedyState(projectId), taskId, 13L, "插座特写", 100L)
        state = RemedyTransitions.noteCandidate(state, taskId, 110L)
        state = RemedyTransitions.clearCandidate(state, taskId)
        assertNull(state.pendingShoot?.candidateClipId)
        assertEquals(taskId, state.pendingShoot?.taskId)
        val candidate = clip(id = 110L, type = ShotType.CLOSE_UP, includeInEdit = false, slotId = 13L, filePath = "/tmp/c.mp4")
        val stalePlan = planOf(five.slots, five.clips + candidate, five.facts, five.targets, state)
        // 候选映射已清除 → 不显示待确认；未确认的候选片段仍只算「候选待确认」，不算缺口已拍、不要求重拍。
        assertTrue(stalePlan.pendingEntries.isEmpty())
        assertEquals(listOf(10L, 14L), stalePlan.openEntries.map { it.slotId })
        assertEquals(listOf(13L), stalePlan.candidateOffers.map { it.slotId })
        assertTrue(stalePlan.resolved.none { it.slotId == 13L })
        assertTrue(stalePlan.candidateOffers.single().substitutes.any { it.clipId == 110L && it.ownMaterial })
    }

    // ------------------------------------------------------------------
    // 5. 已确认但暂未入剪不要求重拍；候选单列待确认；纯导入项目；全部完成
    // ------------------------------------------------------------------

    @Test
    fun `confirmed not in edit and candidate-only slots are never asked to reshoot`() {
        val slots = listOf(slot(10L, 0, ShotType.CLOSE_UP, "拉花特写"), slot(11L, 1, ShotType.WIDE, "门头远景"))
        val candidate = clip(100L, ShotType.CLOSE_UP, includeInEdit = false, filePath = "/tmp/latte.mp4")
        val confirmedNotInEdit = clip(101L, ShotType.WIDE, includeInEdit = false, filePath = "/tmp/door.mp4")
        val targets = listOf(confirmed(confirmedNotInEdit, 11L))
        val plan = planOf(slots, listOf(candidate, confirmedNotInEdit), emptyList(), targets)
        assertTrue(plan.openEntries.isEmpty())
        assertTrue(plan.pendingEntries.isEmpty())
        assertTrue(plan.engineGapCount == 0 || plan.openEntries.isEmpty())
        assertEquals(0, plan.engineGapCount)
        assertEquals(listOf(10L), plan.candidateOffers.map { it.slotId })
        val offer = plan.candidateOffers.single()
        assertEquals(1, offer.substitutes.size)
        assertEquals(100L, offer.substitutes.single().clipId)
        assertTrue(offer.substitutes.single().ownMaterial)
        assertTrue(offer.summary.contains("不要求重拍"))

        val resolved = plan.resolved.single()
        assertEquals(11L, resolved.slotId)
        assertFalse(resolved.inEdit)
        assertTrue(resolved.summary.contains("未入剪，不要求重拍"))
        assertFalse(plan.needsAttention)
        assertFalse(plan.allComplete) // 拉花仍只是候选待确认
        assertTrue(plan.summaryLine.contains("不要求重拍"))
    }

    @Test
    fun `import only project never auto prompts from go edit but keeps voluntary remedy view`() {
        val slots = listOf(slot(10L, 0, ShotType.WIDE, "门头"), slot(11L, 1, ShotType.TALKING, "现场评价"))
        // 相册导入的视频自动景别为特写：不会自动顶替远景「门头」，只作为可试看确认的真实视频替代。
        val importedVideo = clip(
            id = 100L, type = ShotType.CLOSE_UP, mediaSourceType = "GALLERY_VIDEO", includeInEdit = true,
            filePath = "/tmp/imported_door.mp4"
        )
        val plan = planOf(slots, listOf(importedVideo), emptyList(), emptyList())
        assertFalse("纯导入项目没有相机视频", plan.cameraVideoPresent)
        assertTrue(plan.needsAttention)
        assertFalse("纯导入项目「去剪辑」不自动弹窗", LeaveRemedyEngine.shouldAutoPrompt(plan, null))
        // 但首页 / 剪辑台主动查看时仍给出可执行方案。
        assertEquals(listOf(10L, 11L), plan.firstScreen.map { it.slotId })
        assertEquals(GapSubstituteKind.PROJECT_VIDEO, plan.openEntries.first().substituteKind)
        assertEquals(RemedyMediaKind.VIDEO, plan.openEntries.first().substitutes.single().kind)
        assertEquals(RemedyMediaKind.VIDEO, LeaveRemedyEngine.realKindOf(importedVideo))
        // AI 风格化 / 路线插页不算真实替代素材。
        val ai = clip(101L, ShotType.WIDE, mediaSourceType = "AI_STYLIZED", filePath = "/tmp/ai.mp4")
        val route = clip(102L, ShotType.WIDE, mediaSourceType = "ROUTE_INTERSTITIAL", filePath = "/tmp/route.mp4")
        assertNull(LeaveRemedyEngine.realKindOf(ai))
        assertNull(LeaveRemedyEngine.realKindOf(route))
    }

    @Test
    fun `all complete project shows complete with no gaps and no attention`() {
        val slots = listOf(slot(10L, 0, ShotType.WIDE, "门头"), slot(11L, 1, ShotType.CLOSE_UP, "拉花"), slot(12L, 2, ShotType.TALKING, "评价"))
        val door = clip(100L, ShotType.WIDE, includeInEdit = true, filePath = "/tmp/door.mp4")
        val latte = clip(101L, ShotType.CLOSE_UP, includeInEdit = true, filePath = "/tmp/latte.mp4")
        val review = clip(102L, ShotType.TALKING, includeInEdit = false, voiceNote = "偏甜，回头再细说评价", filePath = "/tmp/review.mp4")
        val targets = listOf(confirmed(door, 10L), confirmed(latte, 11L), confirmed(review, 12L, 2L))
        val plan = planOf(slots, listOf(door, latte, review), emptyList(), targets)
        assertTrue(plan.allComplete)
        assertFalse(plan.needsAttention)
        assertTrue(plan.openEntries.isEmpty() && plan.pendingEntries.isEmpty() && plan.deferredEntries.isEmpty())
        assertEquals(3, plan.resolved.size)
        assertTrue(plan.resolved.first { it.slotId == 12L }.summary.contains("未入剪，不要求重拍"))
        assertTrue(plan.summaryLine.contains("全部"))
        assertEquals("remedy-v1#none", plan.fingerprint)
        // 相机视频（含口述场记）按「视频」类型确认；纯文字原话才是口述类型。
        assertEquals(RemedyMediaKind.VIDEO, plan.resolved.first { it.slotId == 12L }.mediaKind)
    }

    // ------------------------------------------------------------------
    // 6. 05 有效区间参与「素材有效时长」；素材类型与照片规则
    // ------------------------------------------------------------------

    @Test
    fun `effective duration uses task 05 manual lock and applied range before raw trim window`() {
        val base = clip(id = 100L, type = ShotType.CLOSE_UP, durationMs = 6_000L, trimStartMs = 1_000L, trimEndMs = 5_000L, filePath = "/tmp/clip_a.mp4")
        assertEquals(4_000L, LeaveRemedyEngine.effectiveMaterialDurationMs(base, null, emptyList()))
        val locked = StableRangeRecord(
            filePath = base.filePath,
            durationMs = 6_000L,
            manualLock = ManualRangeLock(startMs = 1_000L, endMs = 2_500L)
        )
        assertEquals(1_500L, LeaveRemedyEngine.effectiveMaterialDurationMs(base, locked, emptyList()))
        val applied = StableRangeRecord(
            filePath = base.filePath,
            durationMs = 6_000L,
            applied = StableRangeApplied(startMs = 500L, endMs = 3_500L)
        )
        assertEquals(3_000L, LeaveRemedyEngine.effectiveMaterialDurationMs(base, applied, emptyList()))
        // 越界锁定夹回 [0, duration]；不足 0.5 秒忽略，退回原始有效窗口。
        val tiny = StableRangeRecord(
            filePath = base.filePath,
            durationMs = 6_000L,
            manualLock = ManualRangeLock(startMs = 9_000L, endMs = 9_200L)
        )
        assertEquals(4_000L, LeaveRemedyEngine.effectiveMaterialDurationMs(base, tiny, emptyList()))

        // 锁定的有效区间进入排序：同为特写缺口，锁定 1.5 秒的素材比 4.0 秒的排前。
        val slots = listOf(slot(10L, 0, ShotType.CLOSE_UP, "细节A"), slot(11L, 1, ShotType.CLOSE_UP, "细节B"))
        val a = clip(100L, ShotType.MEDIUM, slotId = 10L, durationMs = 6_000L, filePath = "/tmp/a.mp4")
        val b = clip(101L, ShotType.MEDIUM, slotId = 11L, durationMs = 6_000L, filePath = "/tmp/b.mp4")
        val records = mapOf(
            "/tmp/a.mp4" to StableRangeRecord("/tmp/a.mp4", 6_000L, applied = StableRangeApplied(0L, 4_000L)),
            "/tmp/b.mp4" to StableRangeRecord("/tmp/b.mp4", 6_000L, manualLock = ManualRangeLock(1_000L, 2_800L))
        )
        val plan = planOf(slots, listOf(a, b), emptyList(), emptyList(), stableRecords = records)
        assertEquals(listOf(11L, 10L), plan.openEntries.map { it.slotId })
        assertEquals(1_800L, plan.openEntries[0].usableDurationMs)
        assertEquals(4_000L, plan.openEntries[1].usableDurationMs)
    }

    @Test
    fun `photo only substitutes wide targets and photo is never auto assigned as close up candidate`() {
        val photo = clip(
            id = 100L, type = ShotType.CLOSE_UP, mediaSourceType = "PHOTO_MOTION", durationMs = 3_500L, trimEndMs = 3_500L,
            filePath = "/tmp/photo.mp4"
        )
        assertTrue(LeaveRemedyEngine.eligibleSubstitute(RemedyMediaKind.PHOTO, ShotGoal.of(size = ShotSize.WIDE), photo))
        assertFalse(LeaveRemedyEngine.eligibleSubstitute(RemedyMediaKind.PHOTO, ShotGoal.of(size = ShotSize.CLOSE_UP), photo))
        assertFalse(LeaveRemedyEngine.eligibleSubstitute(RemedyMediaKind.PHOTO, ShotGoal.of(purpose = NarrativePurpose.TALKING), photo))
        assertTrue(LeaveRemedyEngine.eligibleSubstitute(RemedyMediaKind.VIDEO, ShotGoal.of(size = ShotSize.CLOSE_UP), photo))
        assertFalse(LeaveRemedyEngine.eligibleSubstitute(RemedyMediaKind.VIDEO, ShotGoal.of(purpose = NarrativePurpose.TALKING), photo))
        val slots = listOf(slot(10L, 0, ShotType.CLOSE_UP, "插座特写"), slot(11L, 1, ShotType.WIDE, "门头远景"))
        val report = reportOf(slots, listOf(photo))
        // 关键回归：照片（自动景别特写）不得让「插座特写」显示候选覆盖，也不能让「门头远景」完成。
        assertEquals(SlotGapStatus.MISSING, report.items.first { it.slotId == 10L }.status)
        assertEquals(SlotGapStatus.MISSING, report.items.first { it.slotId == 11L }.status)
        val plan = planOf(slots, listOf(photo))
        val socket = plan.entry(10L)
        val door = plan.entry(11L)
        assertTrue(socket.substitutes.isEmpty())
        assertEquals(1, door.substitutes.size)
        assertEquals(RemedyMediaKind.PHOTO, door.substitutes.single().kind)
        assertEquals(LeaveRemedyCopy.PHOTO_REPLACES_VIDEO, door.substitutes.single().relationLabel)
        assertEquals(0L, socket.usableDurationMs)
        assertEquals(3_500L, door.usableDurationMs)
    }

    // ------------------------------------------------------------------
    // 7. 其余入口 / 展示字段完整性
    // ------------------------------------------------------------------

    @Test
    fun `plan exposes one checkable reason and every entry has all four action affordances data`() {
        val five = fiveShot()
        val plan = planOf(five.slots, five.clips, five.facts, five.targets, LeaveRemedyState(projectId))
        val all = plan.openEntries + plan.pendingEntries + plan.deferredEntries
        assertTrue(all.isNotEmpty())
        all.forEach { entry ->
            assertTrue("理由不能为空：${entry.title}", entry.reasonLine.isNotBlank())
            assertTrue("理由需包含四项排序事实：${entry.reasonLine}", entry.reasonLine.contains("；"))
            assertTrue(entry.estimatedShootSeconds >= 8)
            assertTrue(entry.estimatedTimeLabel.startsWith("预计"))
            assertNotNull(entry.necessity)
            assertNotNull(entry.afterLeave)
            assertNotNull(entry.substituteKind)
        }
        // 评估口径标注与离场默认值（离场由用户主动触发，初始为 false，无定位信息）。
        assertFalse(plan.leftScene)
        assertNull(plan.leftSceneAtMs)
        assertTrue(plan.engineLabel.contains("离线"))
        assertTrue(plan.engineLabel.contains("不采集定位"))
        assertTrue(plan.orderingNote.contains("必需程度"))
        assertTrue(plan.orderingNote.contains("离场后能否补拍"))
        assertTrue(plan.orderingNote.contains("有无可用替代"))
        assertTrue(plan.orderingNote.contains("素材有效时长"))
        // 可选补拍入口保留（全部完成时给出），由既有统一计划提供。
        val doneSlots = listOf(slot(20L, 0, ShotType.WIDE, "门头"), slot(21L, 1, ShotType.CLOSE_UP, "拉花"))
        val d1 = clip(120L, ShotType.WIDE, filePath = "/tmp/done_door.mp4")
        val d2 = clip(121L, ShotType.CLOSE_UP, filePath = "/tmp/done_latte.mp4")
        val donePlan = planOf(
            doneSlots,
            listOf(d1, d2),
            emptyList(),
            listOf(confirmed(d1, 20L), confirmed(d2, 21L, 2L))
        )
        assertTrue(donePlan.allComplete)
        assertNotNull(donePlan.optionalRetakeSlotId)
        assertNotNull(donePlan.optionalRetakeTitle)
    }
}
