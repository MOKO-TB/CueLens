package com.cuelens.app

import com.cuelens.app.agent.EditToolCatalog
import com.cuelens.app.agent.MutableEditWorkspace
import com.cuelens.app.model.SpeechAnalysisResult
import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.FactCheckEntity
import com.cuelens.app.data.ProjectEntity
import com.cuelens.app.fact.FactConflictState
import com.cuelens.app.model.FactCategory
import com.cuelens.app.model.ShotType
import com.cuelens.app.perspective.PerspectiveEngineInfo
import com.cuelens.app.perspective.PerspectiveMode
import com.cuelens.app.perspective.PerspectivePlanner
import com.cuelens.app.transparency.AiTransparencyBuilder
import com.cuelens.app.travelogue.TravelogueEngineInfo
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PerspectivePlannerTest {

    private fun clip(
        id: Long,
        order: Int,
        contributor: String,
        durationMs: Long = 5000L,
        sharpness: Int = 80,
        voiceNote: String = "",
        locked: Boolean = false,
        sourceType: String = "CAMERA_VIDEO"
    ) = ClipEntity(
        id = id,
        projectId = 1L,
        filePath = "clip_$id.mp4",
        durationMs = durationMs,
        trimStartMs = 0L,
        trimEndMs = durationMs,
        shotType = ShotType.MEDIUM.name,
        sharpnessScore = sharpness,
        exposureScore = 80,
        stabilityScore = 80,
        engineTag = "EdgeCV",
        voiceNote = voiceNote,
        timelineOrder = order,
        includeInEdit = true,
        contributorTag = contributor,
        userLocked = locked,
        mediaSourceType = sourceType
    )

    private fun fact(id: Long, value: String, verified: Boolean, state: FactConflictState = FactConflictState.NONE) =
        FactCheckEntity(
            id = id,
            projectId = 1L,
            category = FactCategory.PLACE.name,
            label = "地点",
            valueText = value,
            verified = verified,
            conflictState = state.name
        )

    @Test
    fun `single contributor returns empty plan with honest guidance`() {
        val clips = listOf(clip(1L, 0, "主机位"), clip(2L, 1, "主机位"))
        val set = PerspectivePlanner.planForProject("周末游", clips, emptyList())
        assertEquals(1, set.contributors.size)
        assertTrue(set.plans.isEmpty())
        assertNull(set.recommendedRoleKey)
        assertTrue(set.message.contains("至少 2 位成员"))
    }

    @Test
    fun `summarize excludes route interstitial clips`() {
        val clips = listOf(
            clip(1L, 0, "主机位"),
            clip(2L, 1, "同行伙伴"),
            clip(3L, 2, "手账过场", sourceType = TravelogueEngineInfo.MEDIA_SOURCE_TYPE)
        )
        val summaries = PerspectivePlanner.summarizeContributors(clips)
        assertEquals(2, summaries.size)
        assertTrue(summaries.none { it.tag == "手账过场" })
    }

    @Test
    fun `normalize tag handles blank and trims length`() {
        assertEquals("主机位", PerspectiveEngineInfo.normalizeTag("  "))
        assertEquals("主机位", PerspectiveEngineInfo.normalizeTag(null))
        assertEquals("同行伙伴", PerspectiveEngineInfo.normalizeTag(" 同行伙伴 "))
    }

    @Test
    fun `two contributors generate focus plans plus dual contrast plan`() {
        val clips = listOf(
            clip(1L, 0, "主机位", voiceNote = "风景很棒"),
            clip(2L, 1, "同行伙伴", voiceNote = "排队有点久", sharpness = 90),
            clip(3L, 2, "主机位"),
            clip(4L, 3, "同行伙伴", sharpness = 85)
        )
        val set = PerspectivePlanner.planForProject("双人探店", clips, emptyList())
        assertEquals(2, set.contributors.size)
        assertEquals(3, set.plans.size)
        assertTrue(set.plans.any { it.mode == PerspectiveMode.FOCUS_MEMBER && it.focusContributor == "主机位" })
        assertTrue(set.plans.any { it.mode == PerspectiveMode.FOCUS_MEMBER && it.focusContributor == "同行伙伴" })
        assertTrue(set.plans.any { it.mode == PerspectiveMode.DUAL_CONTRAST })
        assertNotNull(set.recommendedRoleKey)
    }

    @Test
    fun `focus plan keeps primary clips and interleaves companion broll`() {
        val clips = listOf(
            clip(1L, 0, "主机位", voiceNote = "主讲1"),
            clip(2L, 1, "同行伙伴", sharpness = 95),
            clip(3L, 2, "主机位", voiceNote = "主讲2")
        )
        val plan = PerspectivePlanner.planForProject("测试", clips, emptyList())
            .plans.first { it.focusContributor == "主机位" }
        val included = plan.decisions.filter { it.included }.sortedBy { it.timelineOrder }
        assertTrue(included.any { it.clipId == 1L && it.selectionReason.contains("主视角主线") })
        assertTrue(included.any { it.clipId == 2L && it.selectionReason.contains("空镜/反应补位") })
        assertTrue(included.any { it.clipId == 3L })
    }

    @Test
    fun `locked clip from non-focus contributor is strictly protected`() {
        val clips = listOf(
            clip(1L, 0, "主机位"),
            clip(2L, 1, "同行伙伴", sharpness = 95),
            clip(3L, 2, "同行伙伴", sharpness = 40, locked = true)
        )
        val plan = PerspectivePlanner.planForProject("锁定测试", clips, emptyList())
            .plans.first { it.focusContributor == "主机位" }
        val lockedDecision = plan.decisions.first { it.clipId == 3L }
        assertTrue(lockedDecision.included)
        assertTrue(lockedDecision.selectionReason.contains("用户锁定"))
    }

    @Test
    fun `dual contrast plan interleaves contributors when no multicam alignment`() {
        val clips = listOf(
            clip(1L, 0, "主机位"),
            clip(2L, 1, "主机位"),
            clip(3L, 2, "同行伙伴"),
            clip(4L, 3, "同行伙伴")
        )
        val contrast = PerspectivePlanner.planForProject("反差", clips, emptyList())
            .plans.first { it.mode == PerspectiveMode.DUAL_CONTRAST }
        val orderIds = contrast.decisions.sortedBy { it.timelineOrder }.map { it.clipId }
        assertEquals(listOf(1L, 3L, 2L, 4L), orderIds)
        assertTrue(contrast.basisSummary.contains("分桶交替"))
    }

    @Test
    fun `dual contrast plan uses multicam offsets when available`() {
        val clips = listOf(
            clip(1L, 0, "主机位"),
            clip(2L, 1, "同行伙伴")
        )
        val multicamJson = """{"v":1,"anchorClipId":1,"cameras":[{"clipId":1,"offsetMs":0},{"clipId":2,"offsetMs":-500}]}"""
        val contrast = PerspectivePlanner.planForProject("对齐", clips, emptyList(), multicamJson)
            .plans.first { it.mode == PerspectiveMode.DUAL_CONTRAST }
        val orderIds = contrast.decisions.sortedBy { it.timelineOrder }.map { it.clipId }
        assertEquals(listOf(2L, 1L), orderIds)
        assertTrue(contrast.basisSummary.contains("多机位音频对齐偏移"))
    }

    @Test
    fun `focus plan never cites unverified or pending conflict facts`() {
        val clips = listOf(clip(1L, 0, "主机位"), clip(2L, 1, "同行伙伴"))
        val facts = listOf(
            fact(1L, "未核对餐厅", verified = false),
            fact(2L, "冲突待裁决", verified = true, state = FactConflictState.PENDING)
        )
        val plan = PerspectivePlanner.planForProject("防幻觉", clips, facts).plans.first()
        assertFalse(plan.basisSummary.contains("未核对餐厅"))
        assertFalse(plan.basisSummary.contains("冲突待裁决"))
        assertTrue(plan.basisSummary.contains("不编造店名或价格"))
    }

    @Test
    fun `focus plan cites verified facts only`() {
        val clips = listOf(clip(1L, 0, "主机位"), clip(2L, 1, "同行伙伴"))
        val facts = listOf(
            fact(1L, "街角老面包店", verified = true, state = FactConflictState.CONSISTENT)
        )
        val plan = PerspectivePlanner.planForProject("事实", clips, facts).plans.first()
        assertTrue(plan.basisSummary.contains("街角老面包店"))
    }

    @Test
    fun `three contributors cap focus plans at three plus one contrast`() {
        val clips = listOf(
            clip(1L, 0, "A"),
            clip(2L, 1, "B"),
            clip(3L, 2, "C"),
            clip(4L, 3, "D")
        )
        val set = PerspectivePlanner.planForProject("四人行", clips, emptyList())
        assertEquals(4, set.contributors.size)
        assertEquals(PerspectiveEngineInfo.MAX_FOCUS_MEMBERS + 1, set.plans.size)
    }

    @Test
    fun `tool catalog exposes timeline_focus_contributor as 25th tool`() {
        val tools = EditToolCatalog.buildOpenAiToolsJson()
        assertEquals(25, tools.length())
        val names = (0 until tools.length()).map { tools.getJSONObject(it).getJSONObject("function").getString("name") }
        assertTrue("timeline_focus_contributor" in names)
    }

    @Test
    fun `workspace executes timeline_focus_contributor and protects locked clips`() {
        val project = ProjectEntity(id = 1L, title = "工具测试", templateName = "CUSTOM", userIntent = "测试")
        val clips = listOf(
            clip(10L, 0, "主机位"),
            clip(20L, 1, "同行伙伴", voiceNote = "吐槽"),
            clip(30L, 2, "主机位", locked = true)
        )
        val ws = MutableEditWorkspace(project, clips)
        val speechFn: (ClipEntity) -> SpeechAnalysisResult = {
            SpeechAnalysisResult(it.id, it.durationMs, 0L, it.durationMs, emptyList(), "test")
        }
        val voFn: (ClipEntity, String) -> Pair<String?, String> = { _, _ -> null to "" }

        ws.executeToolCall(
            "timeline_focus_contributor",
            JSONObject()
                .put("contributorTag", "同行伙伴")
                .put("includeCompanionBroll", false)
                .put("reason", "突出伙伴吐槽"),
            speechFn,
            voFn
        )
        assertEquals(20L, ws.clips.first().id)
        assertTrue(ws.clips.first { it.id == 20L }.includeInEdit)
        assertFalse(ws.clips.first { it.id == 10L }.includeInEdit)
        assertTrue(ws.clips.first { it.id == 30L }.includeInEdit)
    }

    @Test
    fun `planFocusToolAdjustment includes companion broll when enabled`() {
        val clips = listOf(
            clip(1L, 0, "主机位"),
            clip(2L, 1, "同行伙伴", sharpness = 95)
        )
        val decisions = PerspectivePlanner.planFocusToolAdjustment(clips, "主机位", includeCompanionBroll = true)
        assertTrue(decisions.first { it.clipId == 1L }.included)
        assertTrue(decisions.first { it.clipId == 2L }.included)
    }

    @Test
    fun `contributor summary captures voice count and sample quote`() {
        val clips = listOf(
            clip(1L, 0, "同行伙伴", durationMs = 4000L, voiceNote = "这里的咖啡很香"),
            clip(2L, 1, "同行伙伴", durationMs = 6000L, voiceNote = "")
        )
        val summary = PerspectivePlanner.summarizeContributors(clips).first()
        assertEquals("同行伙伴", summary.tag)
        assertEquals(2, summary.clipCount)
        assertEquals(1, summary.voiceNoteCount)
        assertEquals(10_000L, summary.totalDurationMs)
        assertEquals("这里的咖啡很香", summary.sampleQuote)
    }

    @Test
    fun `transparency builder maps perspective prefixes with non AI label`() {
        val focus = AiTransparencyBuilder.REASON_PREFIX_SOURCES.firstOrNull { it.first == PerspectiveEngineInfo.REASON_PREFIX }
        val contrast = AiTransparencyBuilder.REASON_PREFIX_SOURCES.firstOrNull { it.first == PerspectiveEngineInfo.CONTRAST_REASON_PREFIX }
        assertNotNull(focus)
        assertNotNull(contrast)
        assertTrue(focus!!.second.contains("非 AI 模型"))
        assertTrue(contrast!!.second.contains("非 AI 模型"))
        assertTrue(PerspectiveEngineInfo.ENGINE_LABEL.contains("非 AI 模型"))
    }
}
