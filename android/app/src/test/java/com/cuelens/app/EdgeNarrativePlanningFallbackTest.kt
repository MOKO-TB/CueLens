package com.cuelens.app

import com.cuelens.app.agent.MutableEditWorkspace
import com.cuelens.app.agent.VideoEditAgent
import com.cuelens.app.cloud.NarrativePlannerClient
import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.ProjectEntity
import com.cuelens.app.data.SubtitleCueEntity
import com.cuelens.app.edge.narrative.EdgeNarrativeClipInput
import com.cuelens.app.edge.narrative.EdgeNarrativeDraft
import com.cuelens.app.edge.narrative.EdgeNarrativeEngineSource
import com.cuelens.app.edge.narrative.EdgeNarrativeModelPreset
import com.cuelens.app.edge.narrative.EdgeNarrativeParseResult
import com.cuelens.app.edge.narrative.EdgeNarrativePlan
import com.cuelens.app.edge.narrative.EdgeNarrativePlanner
import com.cuelens.app.edge.narrative.EdgeNarrativePromptBuilder
import com.cuelens.app.edge.narrative.EdgeNarrativeProtocol
import com.cuelens.app.edge.narrative.EdgeNarrativeProvider
import com.cuelens.app.edge.narrative.EdgeNarrativeProviderInfo
import com.cuelens.app.edge.narrative.EdgeNarrativeProviderResult
import com.cuelens.app.edge.narrative.EdgeNarrativeRequest
import com.cuelens.app.edge.narrative.EdgeNarrativeRuleComposer
import com.cuelens.app.edge.narrative.EdgeSlmNarrativeProvider
import com.cuelens.app.edge.narrative.EdgeStoryboardItem
import com.cuelens.app.edge.narrative.EdgeSubtitleCopy
import com.cuelens.app.edge.narrative.UnavailableEdgeNarrativeRunner
import com.cuelens.app.model.BgmTrack
import com.cuelens.app.model.NarrativePlanResult
import com.cuelens.app.model.NarrativeStyle
import com.cuelens.app.model.ShotType
import com.cuelens.app.privacy.CloudDataFlowCatalog
import com.cuelens.app.privacy.CloudFlowStatus
import com.cuelens.app.transparency.AiEngineKind
import com.cuelens.app.transparency.AiTransparencyBuilder
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 端侧小模型离线叙事规划：可插拔提供器、规则回退、合并、应用到编辑工作台、透明度标注与桌面真实输出端到端单测。
 */
class EdgeNarrativePlanningFallbackTest {

    private val cases by lazy { EdgeNarrativeTestSupport.loadCases() }
    private val golden by lazy { EdgeNarrativeTestSupport.loadPromptGolden() }
    private val demoCase by lazy { cases.first { it.caseId == "demo_cafe_guide" } }
    private val campusCase by lazy { cases.first { it.caseId == "campus_diary" } }
    private val travelCase by lazy { cases.first { it.caseId == "travel_humor" } }

    private fun baselineFor(g: EdgeNarrativeTestSupport.GoldenCase): NarrativePlanResult =
        NarrativePlannerClient.buildOfflineRulePlan(
            project = g.project,
            clips = g.rawClips,
            editInstruction = g.editInstruction,
            style = g.style,
            bgmTrack = g.bgm,
            targetDurationSec = g.targetDurationSec,
            fallbackReason = "端侧规则离线编排",
            useSoundHighlights = false
        )

    private fun requestFor(g: EdgeNarrativeTestSupport.GoldenCase): EdgeNarrativeRequest =
        EdgeNarrativePlanner.buildRequest(
            project = g.project,
            clips = g.rawClips,
            editInstruction = g.editInstruction,
            style = g.style,
            bgmLabel = g.bgmLabel,
            targetDurationSec = g.targetDurationSec,
            facts = g.factDrafts
        )

    private fun providerWith(text: String?, enabled: Boolean = true, model: com.cuelens.app.edge.narrative.InstalledEdgeNarrativeModel? = EdgeNarrativeTestSupport.fakeModel()):
        Pair<EdgeSlmNarrativeProvider, EdgeNarrativeTestSupport.ScriptedRunner> {
        val runner = EdgeNarrativeTestSupport.ScriptedRunner(text)
        return EdgeSlmNarrativeProvider(runner, model, enabled) to runner
    }

    // ------------------------------------------------------------------
    // buildRequest
    // ------------------------------------------------------------------

    @Test
    fun buildRequestMapsClipFieldsHonoursOverridesAndCapsAtEightClips() {
        val project = ProjectEntity(
            id = 7L, title = "测试项目", templateName = "CUSTOM", userIntent = "记录一次测试", lastPlanEngine = "尚未编排",
            narrativeStyle = "DIARY", bgmTrack = "NONE", targetDurationSec = 30
        )
        // 故意乱序传入 10 段，验证按 timelineOrder 排序后截断为 8 段
        val clips = (1..10).map { idx ->
            ClipEntity(
                id = 100L + idx,
                projectId = 7L,
                filePath = "",
                durationMs = 3000L + idx,
                shotType = "WIDE",
                sharpnessScore = if (idx == 1) 20 else 80,
                exposureScore = if (idx == 1) 20 else 80,
                stabilityScore = if (idx == 1) 20 else 80,
                engineTag = "测试",
                voiceNote = if (idx == 9) "  第二段有真实口述。  " else "",
                subtitleDraft = if (idx == 9) "第二段字幕草稿" else "",
                locationHint = if (idx == 3) " 学校操场 " else "",
                capturedAt = 1_000L + idx,
                timelineOrder = 11 - idx, // idx=10 → order 1 ... idx=1 → order 10（将被截断）
                subtitleEn = "",
                userShotType = if (idx == 3) "CLOSE_UP" else null,
                userQualityLabel = when (idx) {
                    4 -> "NEEDS_RETAKE" // 分数高但用户标记需重拍 → lowQuality
                    1 -> "GOOD"         // 分数低但用户标记良好 → 非低质（但 idx=1 排序为 10，截断不进前 8）
                    else -> null
                }
            )
        }
        val facts = listOf(
            com.cuelens.app.model.FactCheckDraft(com.cuelens.app.model.FactCategory.PRICE, "口述提及价格", "18元", 108L),
            com.cuelens.app.model.FactCheckDraft(com.cuelens.app.model.FactCategory.PRICE, "重复价格", "18元", 109L),
            com.cuelens.app.model.FactCheckDraft(com.cuelens.app.model.FactCategory.PLACE, "拍摄地点提示", "学校操场", 107L)
        )
        val req = EdgeNarrativePlanner.buildRequest(
            project = project,
            clips = clips.reversed(), // 乱序传入
            editInstruction = "  压到15秒，去掉第2段  ",
            targetDurationSec = 30,
            facts = facts
        )
        assertEquals(8, req.clips.size)
        assertEquals(listOf(110L, 109L, 108L, 107L, 106L, 105L, 104L, 103L), req.clips.map { it.clipId })
        assertEquals((1..8).toList(), req.clips.map { it.order })
        assertEquals("压到15秒，去掉第2段", req.editInstruction)
        assertEquals(30, req.targetDurationSec)
        assertEquals("无配乐", req.bgmLabel)
        // 第 2 段（order=2 即 clipId=109）被指令排除
        assertEquals(setOf(109L), req.excludedByInstruction)
        // 排序：order = 11 - idx，因此 order 1 → idx 10 → clipId 110 … order 8 → idx 3 → clipId 103；idx 1、2 被截断。
        val byId = req.clips.associateBy { it.clipId }
        val normalClip = byId.getValue(106L) // idx=6，未标记用户标签，80 分非低质
        assertEquals(80, normalClip.qualityScore)
        assertFalse("80 分且未标记 NEEDS_RETAKE 不应低质", normalClip.lowQuality)
        val retake = byId.getValue(104L) // idx=4 → NEEDS_RETAKE
        assertTrue("用户标记 NEEDS_RETAKE 必须视为低质", retake.lowQuality)
        // order 3 → idx=8 → clipId 108：静默无口述（非低质）；order 8 → idx=3 → clipId 103 使用 userShotType=CLOSE_UP 且 locationHint 去空白
        val shotOverride = byId.getValue(103L)
        assertEquals("CLOSE_UP", shotOverride.shotType)
        assertEquals("学校操场", shotOverride.locationHint)
        assertEquals(80, shotOverride.qualityScore)
        // 口述去首尾空白
        val withVoice = byId.getValue(109L)
        assertEquals("第二段有真实口述。", withVoice.voiceNote)
        assertEquals("第二段字幕草稿", withVoice.subtitleDraft)
        // 事实：同分类同值去重，保留顺序
        assertEquals(listOf("价格/花费" to "18元", "地点/店名" to "学校操场"), req.facts.map { it.categoryLabel to it.value })
        assertEquals(listOf(108L, 107L), req.facts.map { it.clipId })

        // 用户标记 GOOD 覆盖低分阈值；默认按阈值判定
        val overrideClips = listOf(
            clips.first { it.id == 101L }.copy(timelineOrder = 0), // 低分但 GOOD
            clips.first { it.id == 105L }.copy(
                timelineOrder = 1, sharpnessScore = 30, exposureScore = 30, stabilityScore = 30, userQualityLabel = null
            ) // 阈值低质
        )
        val req2 = EdgeNarrativePlanner.buildRequest(project.copy(targetDurationSec = 0), overrideClips, "")
        assertFalse(req2.clips[0].lowQuality)
        assertEquals(20, req2.clips[0].qualityScore)
        assertTrue(req2.clips[1].lowQuality)
        assertEquals(30, req2.clips[1].qualityScore)
        assertTrue(req2.excludedByInstruction.isEmpty())
    }

    // ------------------------------------------------------------------
    // 规则回退组合
    // ------------------------------------------------------------------

    @Test
    fun ruleFallbackComposesStoryboardVoiceoverAndSubtitleCopyFromRealTexts() {
        val req = requestFor(demoCase)
        val baseline = baselineFor(demoCase)
        assertEquals(5, baseline.beats.count { it.included })

        val draft = EdgeNarrativeRuleComposer.compose(req, baseline, "RUNTIME_UNAVAILABLE", "当前离线构建未集成端侧 GGUF 文本生成运行时")
        assertFalse(draft.usedEdgeModel)
        assertEquals(EdgeNarrativeEngineSource.EDGE_RULE_FALLBACK, draft.engineSource)
        assertEquals(baseline.engineLabel, draft.engineLabel)
        assertEquals(baseline.engineLabel, draft.ruleEngineLabel)
        assertEquals(baseline.summaryNote, draft.ruleSummaryNote)
        assertEquals("RUNTIME_UNAVAILABLE", draft.fallbackCode)
        assertTrue(draft.fallbackReason!!.contains("未集成"))
        assertEquals("端侧规则（离线）· 未使用端侧模型", draft.enginePillText)
        assertTrue(draft.engineStatusText.contains("未调用/未采用端侧小模型"))
        assertTrue(draft.engineStatusText.contains("RUNTIME_UNAVAILABLE"))

        // 分镜与规则底稿逐项对应
        val plan = draft.plan
        assertEquals(baseline.beats.size, plan.storyboard.size)
        baseline.beats.forEachIndexed { idx, beat ->
            val item = plan.storyboard[idx]
            assertEquals(beat.clipId, item.clipId)
            assertEquals(idx, item.orderIndex)
            assertEquals(beat.included, item.included)
            assertEquals(beat.trimStartMs, item.trimStartMs)
            assertEquals(beat.trimEndMs, item.trimEndMs)
            assertEquals(beat.subtitleDraft, item.subtitle)
            assertEquals(beat.reason, item.purpose)
            assertEquals("RULE", item.source)
            assertEquals(demoCase.clips.first { it.clipId == beat.clipId }.durationMs, item.durationMs)
        }
        // 种草攻略规则排序：WIDE(1) → TRANSITION(2) → CLOSE_UP(4) → MEDIUM(3) → TALKING(5)
        assertEquals(listOf(1L, 2L, 4L, 3L, 5L), plan.storyboard.map { it.clipId })
        assertEquals("开场", plan.storyboard.first().role)
        assertEquals("过渡", plan.storyboard.first { it.clipId == 2L }.role)
        assertEquals("细节", plan.storyboard.first { it.clipId == 4L }.role)
        assertEquals("铺垫", plan.storyboard.first { it.clipId == 3L }.role)
        assertEquals("收尾", plan.storyboard.last().role)
        assertEquals(5L, plan.storyboard.last().clipId)

        // 字幕文案：只收录真实口述，无口述镜头（clip 1/2）不生成；顺序随分镜
        assertEquals(listOf(4L, 3L, 5L), plan.subtitleCopy.map { it.clipId })
        assertTrue(plan.subtitleCopy.all { it.source == "VOICE_NOTE" })
        assertEquals("咖啡拉花轮廓清楚，杯垫是米白色。", plan.subtitleCopy.first().text)

        // 口播要点：2–5 条、来自真实口述短句、不含语料外数字
        assertTrue(plan.voiceoverPoints.size in 2..5)
        assertTrue(plan.voiceoverPoints.any { it.contains("桌面是暖色灯光") })
        plan.voiceoverPoints.forEach { p ->
            Regex("\\d+(?:\\.\\d+)?").findAll(p).forEach { m ->
                assertTrue("回退口播要点不得出现语料外数字：$p", req.sourceCorpus.contains(m.value))
            }
        }

        // 回退时 NarrativePlanResult 与现有离线规则逐字段一致（同一个对象）
        assertSame(baseline, draft.toNarrativePlanResult(baseline))
        assertTrue(draft.facts == baseline.facts)
    }

    @Test
    fun fallbackWithSilentClipsProducesGenericPointsAndNoSubtitleCopy() {
        val req = EdgeNarrativeTestSupport.request(
            clips = listOf(
                EdgeNarrativeTestSupport.clip(1, order = 1, shotType = "WIDE", qualityScore = 90),
                EdgeNarrativeTestSupport.clip(2, order = 2, shotType = "CLOSE_UP", qualityScore = 30, lowQuality = true)
            ),
            editInstruction = "全套智能精剪与字幕包装"
        )
        val beat1 = com.cuelens.app.model.NarrativeBeat(1L, 0, "[端侧曲线] 截取画质最高光片段", "", true, 0L, 2600L)
        val beat2 = com.cuelens.app.model.NarrativeBeat(2L, 1, "[端侧曲线] 清晰度/稳定性偏低自动剔除", "", false, 0L, 2600L)
        val baseline = NarrativePlanResult(listOf(beat1, beat2), emptyList(), "[端侧高光曲线精剪]", true, "端侧规则离线编排（风格：种草攻略）")
        val draft = EdgeNarrativeRuleComposer.compose(req, baseline, "NO_MODEL", "尚未下载或导入端侧叙事模型")
        assertEquals(listOf("开场", "备用"), draft.plan.storyboard.map { it.role })
        assertTrue(draft.plan.subtitleCopy.isEmpty())
        assertTrue(draft.plan.storyboard.all { it.subtitle.isEmpty() })
        assertTrue(draft.plan.voiceoverPoints.size in 2..5)
        assertTrue(draft.plan.voiceoverPoints.any { it.contains("种草攻略") })
        assertTrue(draft.plan.voiceoverPoints.any { it.contains("补录") })
        assertTrue(draft.plan.voiceoverPoints.none { it.matches(Regex(".*\\d.*")) })
        // 单个无口述镜头也应补足到 2 条
        val singleReq = EdgeNarrativeTestSupport.request(clips = listOf(EdgeNarrativeTestSupport.clip(1, voiceNote = "")))
        val single = EdgeNarrativeRuleComposer.compose(
            singleReq,
            NarrativePlanResult(listOf(beat1), emptyList(), "[端侧高光曲线精剪]", true, "仅一段"),
            "RUNTIME_UNAVAILABLE",
            "未集成"
        )
        assertTrue(single.plan.voiceoverPoints.size >= 2)
        assertEquals(listOf("开场"), single.plan.storyboard.map { it.role })
    }

    // ------------------------------------------------------------------
    // 提供器状态与错误路径
    // ------------------------------------------------------------------

    @Test
    fun providerReportsDisabledNoModelAndRuntimeUnavailableStates() = runBlocking {
        val model = EdgeNarrativeTestSupport.fakeModel()

        val disabledRunner = EdgeNarrativeTestSupport.ScriptedRunner(EdgeNarrativeTestSupport.VALID_DEMO_OUTPUT)
        val disabled = EdgeSlmNarrativeProvider(disabledRunner, model, enabled = false)
        assertFalse(disabled.info.available)
        assertEquals("DISABLED", disabled.info.unavailableCode)
        assertTrue(disabled.info.unavailableReason!!.contains("已关闭"))
        assertTrue(disabled.info.statusText.contains("已关闭"))
        val disabledRes = disabled.plan(EdgeNarrativeTestSupport.demoRequest())
        assertTrue(disabledRes is EdgeNarrativeProviderResult.Failure)
        assertEquals("DISABLED", (disabledRes as EdgeNarrativeProviderResult.Failure).code)
        assertEquals("关闭时不得调用推理运行时", 0, disabledRunner.calls)

        val noModelRunner = EdgeNarrativeTestSupport.ScriptedRunner(EdgeNarrativeTestSupport.VALID_DEMO_OUTPUT)
        val noModel = EdgeSlmNarrativeProvider(noModelRunner, model = null, enabled = true)
        assertFalse(noModel.info.available)
        assertTrue(noModel.info.runtimeAvailable)
        assertEquals("NO_MODEL", noModel.info.unavailableCode)
        assertTrue(noModel.info.statusText.contains("尚未下载或导入"))
        val noModelRes = noModel.plan(EdgeNarrativeTestSupport.demoRequest())
        assertEquals("NO_MODEL", (noModelRes as EdgeNarrativeProviderResult.Failure).code)
        assertEquals(0, noModelRunner.calls)

        val unavailableRunner = EdgeNarrativeTestSupport.ScriptedRunner(
            text = EdgeNarrativeTestSupport.VALID_DEMO_OUTPUT, available = false, unavailableReason = "当前构建未集成端侧推理运行时"
        )
        val runtimeDownWithModel = EdgeSlmNarrativeProvider(unavailableRunner, model, enabled = true)
        assertFalse(runtimeDownWithModel.info.available)
        assertTrue(runtimeDownWithModel.info.modelInstalled)
        assertFalse(runtimeDownWithModel.info.runtimeAvailable)
        assertEquals("RUNTIME_UNAVAILABLE", runtimeDownWithModel.info.unavailableCode)
        assertEquals("当前构建未集成端侧推理运行时", runtimeDownWithModel.info.unavailableReason)
        val downRes = runtimeDownWithModel.plan(EdgeNarrativeTestSupport.demoRequest())
        assertEquals("RUNTIME_UNAVAILABLE", (downRes as EdgeNarrativeProviderResult.Failure).code)
        assertEquals(0, unavailableRunner.calls)

        val runtimeDownNoModel = EdgeSlmNarrativeProvider(unavailableRunner, model = null, enabled = true)
        assertEquals("RUNTIME_UNAVAILABLE", runtimeDownNoModel.info.unavailableCode)
        assertTrue(runtimeDownNoModel.info.unavailableReason!!.contains("未集成"))
        assertTrue(runtimeDownNoModel.info.unavailableReason!!.contains("尚未下载或导入"))

        val readyRunner = EdgeNarrativeTestSupport.ScriptedRunner(EdgeNarrativeTestSupport.VALID_DEMO_OUTPUT)
        val ready = EdgeSlmNarrativeProvider(readyRunner, model, enabled = true)
        assertTrue(ready.info.available)
        assertNull(ready.info.unavailableCode)
        assertNull(ready.info.unavailableReason)
        assertTrue(ready.info.statusText.contains("已就绪"))
        assertTrue(ready.info.statusText.contains(model.displayName))
        assertEquals(model.modelId, ready.info.modelId)
        assertTrue(EdgeNarrativePlanner.defaultProvider is EdgeSlmNarrativeProvider)
        assertFalse(EdgeNarrativePlanner.defaultProvider.info.available)
        assertTrue(EdgeNarrativePlanner.defaultProvider.info.unavailableReason!!.contains("未集成"))
    }

    @Test
    fun planDraftWithDefaultUnavailableProviderFallsBackWithRuntimeUnavailable() = runBlocking {
        val req = requestFor(demoCase)
        val baseline = baselineFor(demoCase)
        val draft = EdgeNarrativePlanner.planDraft(req, baseline, null)
        assertFalse(draft.usedEdgeModel)
        assertEquals("RUNTIME_UNAVAILABLE", draft.fallbackCode)
        assertTrue(draft.fallbackReason!!.contains("未集成"))
        assertTrue(draft.fallbackReason!!.contains("sherpa-onnx"))
        assertSame(baseline, draft.toNarrativePlanResult(baseline))
        assertEquals(EdgeNarrativeEngineSource.EDGE_RULE_FALLBACK, draft.engineSource)
        assertEquals(baseline.engineLabel, draft.engineLabel)
    }

    // ------------------------------------------------------------------
    // 成功路径：真实协议校验通过 + 与规则底稿合并
    // ------------------------------------------------------------------

    @Test
    fun validModelOutputIsMergedWithRuleWindowsAndMarkedAsEdgeModelUsed() = runBlocking {
        val req = requestFor(demoCase)
        val baseline = baselineFor(demoCase)
        val model = EdgeNarrativeTestSupport.fakeModel("qwen2.5-1.5b-instruct-q4_k_m", "Qwen2.5-1.5B-Instruct · Q4_K_M（表达更完整）")
        val runner = EdgeNarrativeTestSupport.ScriptedRunner(EdgeNarrativeTestSupport.VALID_DEMO_OUTPUT)
        val provider = EdgeSlmNarrativeProvider(runner, model, enabled = true)

        val draft = EdgeNarrativePlanner.planDraft(req, baseline, provider)
        assertTrue(draft.usedEdgeModel)
        assertEquals(EdgeNarrativeEngineSource.EDGE_SLM, draft.engineSource)
        assertNull(draft.fallbackReason)
        assertNull(draft.fallbackCode)
        assertEquals("Qwen2.5-1.5B-Instruct · Q4_K_M（表达更完整）", draft.modelDisplayName)
        assertEquals("qwen2.5-1.5b-instruct-q4_k_m", draft.modelId)
        assertTrue(draft.engineLabel.contains("Qwen2.5-1.5B-Instruct · Q4_K_M（表达更完整）"))
        assertEquals(42L, draft.latencyMs)
        assertEquals(EdgeNarrativePromptBuilder.PROMPT_VERSION, draft.promptVersion)
        assertEquals(EdgeNarrativeProtocol.PROTOCOL_VERSION, draft.protocolVersion)
        assertEquals("端侧小模型 · 已使用", draft.enginePillText)
        assertTrue(draft.engineStatusText.contains("引擎来源：端侧小模型"))
        assertTrue(draft.engineStatusText.contains("本机离线生成"))
        assertFalse(draft.engineStatusText.contains("未调用"))

        // 推理请求必须与提示词协议完全一致
        val expectedGen = EdgeNarrativePromptBuilder.buildGenerationRequest(req)
        assertEquals(expectedGen, runner.lastRequest)

        // 合并：叙事顺序/角色/文案来自模型，入出点窗口来自规则底稿
        val beatMap = baseline.beats.associateBy { it.clipId }
        assertEquals(listOf(1L, 2L, 3L, 4L, 5L), draft.plan.storyboard.map { it.clipId })
        draft.plan.storyboard.forEach { item ->
            val beat = beatMap.getValue(item.clipId)
            assertEquals("MODEL", item.source)
            assertEquals(beat.trimStartMs, item.trimStartMs)
            assertEquals(beat.trimEndMs, item.trimEndMs)
            assertEquals(beat.included, item.included)
        }
        assertEquals("街角咖啡探店：从环境、转场到口述，突出真实感受与价格。", draft.plan.summary)
        assertEquals(listOf(1L, 3L, 4L, 5L), draft.plan.subtitleCopy.map { it.clipId })
        assertEquals(EdgeNarrativeEngineSource.EDGE_SLM, draft.engineSource)
        assertEquals(baseline.facts, draft.facts)

        // 转为 NarrativePlanResult：分镜原因带 [端侧小模型] 前缀，引擎标签如实标注
        val result = draft.toNarrativePlanResult(baseline)
        assertTrue(result.isOfflineFallback)
        assertEquals(draft.engineLabel, result.engineLabel)
        assertEquals(baseline.facts, result.facts)
        assertEquals(baseline.targetDurationSec, result.targetDurationSec)
        assertEquals(baseline.beatSynced, result.beatSynced)
        assertTrue(result.summaryNote.contains("端侧小模型离线叙事规划"))
        assertTrue(result.summaryNote.contains("edge-narrative-v1"))
        assertTrue(result.summaryNote.contains(draft.plan.summary))
        assertEquals(5, result.beats.size)
        assertEquals("[端侧小模型] 开场：交代街角咖啡小店环境", result.beats[0].reason)
        assertEquals("", result.beats[1].subtitleDraft)
        assertEquals("这杯拿铁18元，奶泡比较细，窗边光线很舒服", result.beats[4].subtitleDraft)
        assertTrue(result.beats.all { it.included })
    }

    @Test
    fun invalidModelOutputsFallbackWithStableErrorCodes() = runBlocking {
        val req = requestFor(demoCase)
        val baseline = baselineFor(demoCase)
        val fabricating = EdgeNarrativeTestSupport.VALID_DEMO_OUTPUT.replace("这杯拿铁18元，奶泡比较细，窗边光线很舒服", "这杯拿铁25元，奶泡比较细，窗边光线很舒服")
        val missingVo = org.json.JSONObject(EdgeNarrativeTestSupport.VALID_DEMO_OUTPUT).apply { remove("voiceoverPoints") }.toString()
        val truncated = EdgeNarrativeTestSupport.VALID_DEMO_OUTPUT.dropLast(30)
        val placeholder = EdgeNarrativeTestSupport.VALID_DEMO_OUTPUT.replace("\"subtitle\": \"桌面是暖色灯光，座位很安静\"", "\"subtitle\": \"一句话叙事思路\"")
        val badCoverage = org.json.JSONObject(EdgeNarrativeTestSupport.VALID_DEMO_OUTPUT).apply {
            getJSONArray("storyboard").getJSONObject(1).put("clipId", 1)
        }.toString()
        val variants = listOf(
            truncated to EdgeNarrativeProtocol.ERR_UNTERMINATED,
            missingVo to EdgeNarrativeProtocol.ERR_VOICEOVER,
            fabricating to EdgeNarrativeProtocol.ERR_FABRICATED_NUMBER,
            placeholder to EdgeNarrativeProtocol.ERR_PLACEHOLDER,
            badCoverage to EdgeNarrativeProtocol.ERR_ITEM,
            "好的：${EdgeNarrativeTestSupport.VALID_DEMO_OUTPUT}" to EdgeNarrativeProtocol.ERR_NO_JSON
        )
        variants.forEach { (raw, expectedCode) ->
            val provider = providerWith(raw).first
            val direct = provider.plan(req)
            assertTrue("直接调用提供器应返回 Failure：$expectedCode", direct is EdgeNarrativeProviderResult.Failure)
            assertEquals(expectedCode, (direct as EdgeNarrativeProviderResult.Failure).code)
            assertTrue(direct.reason.contains(expectedCode))

            val draft = EdgeNarrativePlanner.planDraft(req, baseline, provider)
            assertFalse("未通过校验必须回退（$expectedCode）", draft.usedEdgeModel)
            assertEquals(expectedCode, draft.fallbackCode)
            assertTrue(draft.fallbackReason!!.contains(expectedCode))
            assertSame(baseline, draft.toNarrativePlanResult(baseline))
            assertTrue(draft.plan.storyboard.all { it.source == "RULE" })
            assertEquals(baseline.beats.map { it.clipId }, draft.plan.storyboard.map { it.clipId })
            assertTrue(draft.engineStatusText.contains("未调用/未采用端侧小模型"))
        }
    }

    @Test
    fun runnerFailuresAndProviderExceptionsFallback() = runBlocking {
        val req = requestFor(demoCase)
        val baseline = baselineFor(demoCase)

        val nullTextRunner = EdgeNarrativeTestSupport.ScriptedRunner(null, error = "显存/内存不足")
        val r1 = EdgeNarrativePlanner.planDraft(req, baseline, EdgeSlmNarrativeProvider(nullTextRunner, EdgeNarrativeTestSupport.fakeModel()))
        assertFalse(r1.usedEdgeModel)
        assertEquals("GENERATION_FAILED", r1.fallbackCode)
        assertTrue(r1.fallbackReason!!.contains("显存/内存不足"))
        assertEquals(1, nullTextRunner.calls)

        val blankRunner = EdgeNarrativeTestSupport.ScriptedRunner("   \n  ")
        val r2 = EdgeNarrativePlanner.planDraft(req, baseline, EdgeSlmNarrativeProvider(blankRunner, EdgeNarrativeTestSupport.fakeModel()))
        assertEquals("GENERATION_FAILED", r2.fallbackCode)

        val throwingRunner = EdgeNarrativeTestSupport.ScriptedRunner(EdgeNarrativeTestSupport.VALID_DEMO_OUTPUT, failure = IllegalStateException("runner boom"))
        val r3 = EdgeNarrativePlanner.planDraft(req, baseline, EdgeSlmNarrativeProvider(throwingRunner, EdgeNarrativeTestSupport.fakeModel()))
        assertFalse(r3.usedEdgeModel)
        assertEquals("RUNNER_EXCEPTION", r3.fallbackCode)
        assertTrue(r3.fallbackReason!!.contains("runner boom"))

        val throwingProvider = object : EdgeNarrativeProvider {
            override val info: EdgeNarrativeProviderInfo = EdgeNarrativeProviderInfo(
                providerId = "boom", displayName = "boom", enabled = true, modelInstalled = true, runtimeAvailable = true,
                available = true, modelId = "m", modelDisplayName = "M", statusText = "ok"
            )
            override suspend fun plan(request: EdgeNarrativeRequest): EdgeNarrativeProviderResult = throw IllegalStateException("provider boom")
        }
        val r4 = EdgeNarrativePlanner.planDraft(req, baseline, throwingProvider)
        assertFalse(r4.usedEdgeModel)
        assertEquals("PROVIDER_EXCEPTION", r4.fallbackCode)
        assertTrue(r4.fallbackReason!!.contains("provider boom"))
    }

    @Test
    fun modelExcludedByRuleBaselineStaysExcludedAndNoIncludedBeatsFallsBack() = runBlocking {
        // campus_diary：clip 13 低质静默被规则底稿剔除；模型若把 13 标为保留，合并时仍须剔除
        val req = requestFor(campusCase)
        val baseline = baselineFor(campusCase)
        assertFalse("规则底稿应剔除低质静默 clip 13", baseline.beats.first { it.clipId == 13L }.included)
        val modelOutput = JSONObjectBuilder.campusModelIncludingLowQuality()
        val provider = providerWith(modelOutput).first
        val draft = EdgeNarrativePlanner.planDraft(req, baseline, provider)
        assertTrue(draft.usedEdgeModel)
        val merged13 = draft.plan.storyboard.first { it.clipId == 13L }
        assertFalse("规则底稿剔除的低质镜头在合并后必须保持剔除", merged13.included)
        assertTrue(draft.plan.subtitleCopy.none { it.clipId == 13L })
        assertTrue(draft.plan.storyboard.any { it.included })

        // 规则底稿全部剔除时（极端情况），即便模型输出合法也回退规则，避免产生空时间线
        val emptyBaseline = baseline.copy(beats = baseline.beats.map { it.copy(included = false) })
        val fallback = EdgeNarrativePlanner.planDraft(req, emptyBaseline, provider)
        assertFalse(fallback.usedEdgeModel)
        assertEquals("NO_INCLUDED_BEATS", fallback.fallbackCode)
        assertEquals(emptyBaseline, fallback.toNarrativePlanResult(emptyBaseline))
    }

    private object JSONObjectBuilder {
        /** campus_diary 合法模型输出（保留全部 4 段，clip 13 由规则底稿剔除）。 */
        fun campusModelIncludingLowQuality(): String = """
            {"summary":"社团招新演出情绪日记：从搭台、调音到正式开场的紧张与放松。",
             "storyboard":[
               {"clipId":11,"included":true,"role":"开场","shotType":"WIDE","purpose":"交代操场边刚搭好的舞台","subtitle":"操场边的舞台刚搭好，灯光还没亮"},
               {"clipId":12,"included":true,"role":"环境","shotType":"MEDIUM","purpose":"展示后排调音与试鼓点","subtitle":"大家在后排调音，鼓手一直试节拍"},
               {"clipId":13,"included":true,"role":"细节","shotType":"CLOSE_UP","purpose":"补充幕后准备的细节画面","subtitle":"幕后准备的一个细节画面"},
               {"clipId":14,"included":true,"role":"口播","shotType":"TALKING","purpose":"用真实口述收束情绪","subtitle":"正式开场那一刻有点紧张，但听到台下合唱就放松了"}
             ],
             "voiceoverPoints":["操场边的舞台刚搭好","大家在后排调音试节拍","正式开场紧张又放松"]}
        """.trimIndent()
    }

    // ------------------------------------------------------------------
    // 应用到编辑工作台
    // ------------------------------------------------------------------

    private fun workspaceRequestAndOutput(): Triple<EdgeNarrativeRequest, String, List<ClipEntity>> {
        val projectId = 55L
        val clips = listOf(
            ClipEntity(
                id = 10L, projectId = projectId, filePath = "", durationMs = 4000L, shotType = "WIDE",
                sharpnessScore = 30, exposureScore = 30, stabilityScore = 30, engineTag = "测试",
                voiceNote = "", locationHint = "", capturedAt = 1_000L, timelineOrder = 0, subtitleDraft = "", trimEndMs = 4000L
            ),
            ClipEntity(
                id = 11L, projectId = projectId, filePath = "", durationMs = 4000L, shotType = "MEDIUM",
                sharpnessScore = 84, exposureScore = 84, stabilityScore = 84, engineTag = "测试",
                voiceNote = "桌面是暖色灯光，座位很安静。", locationHint = "", capturedAt = 2_000L, timelineOrder = 1,
                subtitleDraft = "桌面是暖色灯光，座位很安静。", trimEndMs = 4000L
            ),
            ClipEntity(
                id = 12L, projectId = projectId, filePath = "", durationMs = 4000L, shotType = "TALKING",
                sharpnessScore = 80, exposureScore = 80, stabilityScore = 80, engineTag = "测试",
                voiceNote = "这杯拿铁18元，奶泡比较细，窗边光线很舒服。", locationHint = "", capturedAt = 3_000L, timelineOrder = 2,
                subtitleDraft = "这杯拿铁18元，奶泡比较细，窗边光线很舒服。", trimEndMs = 4000L
            )
        )
        val req = EdgeNarrativeTestSupport.request(
            clips = listOf(
                EdgeNarrativeTestSupport.clip(10, order = 1, shotType = "WIDE", qualityScore = 30, lowQuality = true, voiceNote = ""),
                EdgeNarrativeTestSupport.clip(11, order = 2, shotType = "MEDIUM", qualityScore = 84, voiceNote = "桌面是暖色灯光，座位很安静。"),
                EdgeNarrativeTestSupport.clip(12, order = 3, shotType = "TALKING", qualityScore = 80, voiceNote = "这杯拿铁18元，奶泡比较细，窗边光线很舒服。")
            )
        )
        val output = """
            {"summary":"街角咖啡探店：把口述放前面，突出真实感受与价格。",
             "storyboard":[
               {"clipId":12,"included":true,"role":"口播","shotType":"TALKING","purpose":"用真实口述开场并交代价格","subtitle":"这杯拿铁18元，奶泡比较细，窗边光线很舒服"},
               {"clipId":11,"included":true,"role":"环境","shotType":"MEDIUM","purpose":"补充暖色桌面与安静座位","subtitle":"桌面暖色灯光，座位很安静"},
               {"clipId":10,"included":false,"role":"备用","shotType":"WIDE","purpose":"本轮不保留","subtitle":""}
             ],
             "voiceoverPoints":["拿铁18元奶泡细","暖色灯光座位安静"]}
        """.trimIndent()
        return Triple(req, output, clips)
    }

    private fun projectForApply(): ProjectEntity = ProjectEntity(
        id = 55L, title = "街角咖啡探店", templateName = "CUSTOM",
        userIntent = "用 3 个镜头记录一次虚构的街角咖啡探店，体验离线编排、事实核对与导出。",
        lastPlanEngine = "尚未编排", narrativeStyle = "GUIDE", bgmTrack = "NONE", targetDurationSec = 20
    )

    @Test
    fun applyDraftToWorkspaceAppliesModelSubtitlesExclusionAndOrder() = runBlocking {
        val (req, output, clips) = workspaceRequestAndOutput()
        val project = projectForApply()
        val baseline = NarrativePlannerClient.buildOfflineRulePlan(
            project = project, clips = clips, editInstruction = "全套智能精剪与字幕包装",
            style = NarrativeStyle.GUIDE, bgmTrack = BgmTrack.NONE, targetDurationSec = 20,
            fallbackReason = "端侧规则离线编排", useSoundHighlights = false
        )
        assertFalse(baseline.beats.first { it.clipId == 10L }.included)
        assertTrue(baseline.beats.first { it.clipId == 11L }.included)
        val draft = EdgeNarrativePlanner.planDraft(req, baseline, providerWith(output).first)
        assertTrue(draft.usedEdgeModel)
        assertEquals(listOf(12L, 11L, 10L), draft.plan.storyboard.map { it.clipId })
        assertFalse(draft.plan.storyboard.first { it.clipId == 10L }.included)
        assertEquals(listOf(12L, 11L), draft.plan.subtitleCopy.map { it.clipId })

        val workspace = MutableEditWorkspace(project, clips)
        val applied = VideoEditAgent.applyEdgeNarrativeDraftToWorkspace(
            draft, workspace, EdgeNarrativeTestSupport.speechAnalyzer(), EdgeNarrativeTestSupport.noopVoiceover()
        )
        assertTrue("应实际执行字幕/排除/重排等工具步骤", applied >= 4)
        assertEquals(listOf(12L, 11L, 10L), workspace.clips.map { it.id })
        val removed = workspace.clips.first { it.id == 10L }
        assertFalse(removed.includeInEdit)
        assertTrue(removed.selectionReason.startsWith("[端侧小模型]"))
        val kept12 = workspace.clips.first { it.id == 12L }
        val kept11 = workspace.clips.first { it.id == 11L }
        assertTrue(kept12.includeInEdit && kept11.includeInEdit)
        assertEquals("这杯拿铁18元，奶泡比较细，窗边光线很舒服", kept12.subtitleDraft)
        assertEquals("桌面暖色灯光，座位很安静", kept11.subtitleDraft)
        assertTrue(workspace.steps.any { it.toolName == "subtitles_set_bilingual" && it.argsSummary.contains("clipId=11") })
        assertTrue(workspace.steps.any { it.toolName == "timeline_remove" && it.argsSummary.contains("clipId=10") })
        assertTrue(workspace.steps.any { it.toolName == "timeline_reorder" })

        // 回退草稿不触碰工作台
        val fallbackDraft = EdgeNarrativeRuleComposer.compose(req, baseline, "RUNTIME_UNAVAILABLE", "未集成")
        val ws2 = MutableEditWorkspace(project, clips)
        val appliedFallback = VideoEditAgent.applyEdgeNarrativeDraftToWorkspace(
            fallbackDraft, ws2, EdgeNarrativeTestSupport.speechAnalyzer(), EdgeNarrativeTestSupport.noopVoiceover()
        )
        assertEquals(0, appliedFallback)
        assertTrue(ws2.steps.isEmpty())
        assertEquals(listOf(10L, 11L, 12L), ws2.clips.map { it.id })
        assertTrue(ws2.clips.all { it.includeInEdit })
    }

    @Test
    fun applyDraftRespectsUserLockAndExistingTimedCues() = runBlocking {
        val (req, output, clips) = workspaceRequestAndOutput()
        val project = projectForApply()
        val baseline = NarrativePlannerClient.buildOfflineRulePlan(
            project = project, clips = clips, editInstruction = "全套智能精剪与字幕包装",
            style = NarrativeStyle.GUIDE, bgmTrack = BgmTrack.NONE, targetDurationSec = 20,
            fallbackReason = "端侧规则离线编排", useSoundHighlights = false
        )
        val draft = EdgeNarrativePlanner.planDraft(req, baseline, providerWith(output).first)
        assertTrue(draft.usedEdgeModel)

        // 1) 用户锁定 clip 10：排除被工具链跳过（保持保留），其余字幕/重排照常
        val lockedClips = clips.map { if (it.id == 10L) it.copy(userLocked = true) else it }
        val wsLocked = MutableEditWorkspace(project, lockedClips)
        VideoEditAgent.applyEdgeNarrativeDraftToWorkspace(
            draft, wsLocked, EdgeNarrativeTestSupport.speechAnalyzer(), EdgeNarrativeTestSupport.noopVoiceover()
        )
        assertTrue("用户锁定片段不得被端侧小模型排除", wsLocked.clips.first { it.id == 10L }.includeInEdit)
        assertTrue(wsLocked.steps.any { it.toolName == "timeline_remove" && it.resultSummary.contains("保留用户锁定片段") })
        assertEquals(listOf(12L, 11L, 10L), wsLocked.clips.map { it.id })

        // 2) clip 11 已有逐句时间轴字幕：不得被模型单句字幕覆盖；clip 12 无时间轴字幕 → 写入模型字幕
        val timedCue = SubtitleCueEntity(
            id = 1L, projectId = project.id, clipId = 11L, startMs = 0L, endMs = 1800L,
            textZh = "真实听写原话一句", textEn = "real transcript"
        )
        val wsTimed = MutableEditWorkspace(project, clips, initialSubtitleCues = listOf(timedCue))
        VideoEditAgent.applyEdgeNarrativeDraftToWorkspace(
            draft, wsTimed, EdgeNarrativeTestSupport.speechAnalyzer(), EdgeNarrativeTestSupport.noopVoiceover()
        )
        assertEquals("已有时间轴字幕的片段不得被模型字幕覆盖", "桌面是暖色灯光，座位很安静。", wsTimed.clips.first { it.id == 11L }.subtitleDraft)
        assertEquals(listOf(timedCue), wsTimed.subtitleCues)
        assertEquals("这杯拿铁18元，奶泡比较细，窗边光线很舒服", wsTimed.clips.first { it.id == 12L }.subtitleDraft)
        assertFalse(wsTimed.steps.any { it.toolName == "subtitles_set_bilingual" && it.argsSummary.contains("clipId=11") })
        assertTrue(wsTimed.steps.any { it.toolName == "subtitles_set_bilingual" && it.argsSummary.contains("clipId=12") })
    }

    // ------------------------------------------------------------------
    // 与现有透明度 / 隐私面板衔接
    // ------------------------------------------------------------------

    @Test
    fun transparencyIntegrationClassifiesEdgeNarrativePlannerHonestly() {
        val slm = AiEngineKind.EDGE_NARRATIVE_SLM
        assertEquals("端侧小模型（离线叙事规划）", slm.displayName)
        assertFalse(slm.leavesDevice)

        assertEquals(
            listOf(AiEngineKind.EDGE_NARRATIVE_SLM, AiEngineKind.LOCAL_TOOLCHAIN),
            AiTransparencyBuilder.classifyEngineLabel("端侧小模型（Qwen2.5-0.5B-Instruct Q4_K_M）+ 端侧工具链")
        )
        assertEquals(
            listOf(AiEngineKind.EDGE_NARRATIVE_SLM),
            AiTransparencyBuilder.classifyEngineLabel("[端侧小模型] 开场：交代环境")
        )
        // 纯规则回退标签仍归为离线规则编排，不得冒充端侧小模型
        assertEquals(listOf(AiEngineKind.OFFLINE_RULE_ORCHESTRATION), AiTransparencyBuilder.classifyEngineLabel("[端侧高光曲线精剪]"))
        assertEquals(listOf(AiEngineKind.OFFLINE_RULE_ORCHESTRATION), AiTransparencyBuilder.classifyEngineLabel("[端侧高光曲线+节拍引擎]"))
        assertTrue(AiTransparencyBuilder.isAgentEngineLabel("端侧小模型（Qwen2.5-0.5B-Instruct Q4_K_M）+ 端侧工具链"))
        assertFalse(AiTransparencyBuilder.isAgentEngineLabel("[端侧高光曲线精剪]"))
        assertEquals(
            "端侧小模型离线叙事规划（端侧 GGUF，通过协议校验）",
            AiTransparencyBuilder.reasonSource("[端侧小模型] 开场：交代环境", "[端侧高光曲线精剪]")
        )

        val project = demoCase.project.copy(lastPlanEngine = "端侧小模型（Qwen2.5-0.5B-Instruct Q4_K_M）+ 端侧工具链")
        val clips = demoCase.rawClips.mapIndexed { idx, c ->
            if (idx == 0) c.copy(selectionReason = "[端侧小模型] 开场：交代街角咖啡小店环境") else c
        }
        val report = AiTransparencyBuilder.build(
            project = project,
            clips = clips,
            facts = emptyList(),
            motions = emptyList(),
            sfx = emptyList(),
            cues = emptyList(),
            telemetry = emptyList(),
            hasValidKey = false,
            cloudModel = "",
            aiDisclosureEnabled = true
        )
        val first = report.clipItems.first()
        assertEquals("端侧小模型离线叙事规划（端侧 GGUF，通过协议校验）", first.reasonSource)
        assertTrue(first.engines.contains(slm.displayName))
        assertFalse(first.touchedCloud)
        assertFalse(report.anyCloudUpload)
        assertTrue(report.cloudSummary.contains("未上传"))
        assertTrue(report.engineSummary.contains(slm.displayName))
        assertFalse(report.engineSummary.contains(AiEngineKind.CLOUD_VLM.displayName))

        // 隐私数据流目录：新增的端侧叙事小模型下载/导入仅下载、不上传素材
        val downloadItem = CloudDataFlowCatalog.items.first { it.operation.contains("端侧叙事小模型") }
        assertEquals(CloudFlowStatus.DOWNLOAD_ONLY, downloadItem.status)
        assertTrue(downloadItem.payload.contains("无"))
        assertTrue(downloadItem.localFallback.contains("回退端侧规则"))
        assertTrue(downloadItem.localFallback.contains("未集成"))
    }

    // ------------------------------------------------------------------
    // 真实桌面输出端到端：提示词 → 模型原文 → 协议校验 → 合并 / 回退
    // ------------------------------------------------------------------

    @Test
    fun realDesktopRunsEndToEndThroughPlannerWithHonestFallback() = runBlocking {
        val runs = EdgeNarrativeTestSupport.loadRealRuns()
        val caseMap = cases.associateBy { it.caseId }
        var validCount = 0
        var fallbackCount = 0
        val validByModelMode = mutableMapOf<String, Int>()
        runs.forEach { run ->
            val g = caseMap.getValue(run.caseId)
            val req = requestFor(g)
            val baseline = baselineFor(g)
            // 提示词必须与桌面评测时实际使用的完全一致
            assertEquals(g.userPrompt, EdgeNarrativePromptBuilder.buildUserPrompt(req))
            assertEquals(run.expectedValid, EdgeNarrativeProtocol.parseAndValidate(run.rawOutput, req) is EdgeNarrativeParseResult.Valid)

            val runner = EdgeNarrativeTestSupport.ScriptedRunner(run.rawOutput, latencyMs = run.wallLatencyMs.toLong())
            val model = EdgeNarrativeTestSupport.fakeModel(run.modelId, run.modelDisplayName)
            val provider = EdgeSlmNarrativeProvider(runner, model, enabled = true)
            val draft = EdgeNarrativePlanner.planDraft(req, baseline, provider)
            assertEquals("模型应被真实调用一次：${run.modelId}/${run.caseId}/${run.mode}", 1, runner.calls)
            assertEquals("桌面评测提示词应与端侧一致", EdgeNarrativePromptBuilder.buildUserPrompt(req), runner.lastRequest!!.userPrompt)

            if (run.expectedValid) {
                validCount++
                validByModelMode.merge("${run.modelId}__${run.mode}", 1, Int::plus)
                assertTrue("通过校验的真实输出应标记为使用了端侧小模型", draft.usedEdgeModel)
                assertNull(draft.fallbackCode)
                assertEquals(EdgeNarrativeEngineSource.EDGE_SLM, draft.engineSource)
                assertEquals(run.modelDisplayName, draft.modelDisplayName)
                assertEquals(run.wallLatencyMs.toLong(), draft.latencyMs)
                assertEquals("端侧小模型 · 已使用", draft.enginePillText)
                // 合并后仍覆盖全部输入片段，且保留镜头 = 模型保留 && 规则底稿保留
                assertEquals(req.clips.map { it.clipId }.toSet(), draft.plan.storyboard.map { it.clipId }.toSet())
                val beatMap = baseline.beats.associateBy { it.clipId }
                draft.plan.storyboard.forEach { item ->
                    val beat = beatMap[item.clipId]
                    if (beat != null) {
                        assertEquals(beat.included, item.included)
                        assertEquals(beat.trimStartMs, item.trimStartMs)
                        assertEquals(beat.trimEndMs, item.trimEndMs)
                    }
                    assertTrue(item.trimStartMs in 0..item.trimEndMs)
                    assertTrue(item.trimEndMs <= item.durationMs)
                }
                assertTrue(draft.plan.storyboard.any { it.included })
                val includedIds = draft.plan.storyboard.filter { it.included }.map { it.clipId }.toSet()
                assertTrue(draft.plan.subtitleCopy.all { it.clipId in includedIds && it.text.isNotBlank() })
                assertTrue(draft.plan.subtitleCopy.all { it.source == "MODEL_COPY" })
                assertTrue(draft.plan.voiceoverPoints.size in 2..5)
                val asResult = draft.toNarrativePlanResult(baseline)
                assertEquals(draft.engineLabel, asResult.engineLabel)
                assertEquals(baseline.facts, asResult.facts)
                assertTrue(asResult.beats.all { it.reason.startsWith("[端侧小模型]") })
            } else {
                fallbackCount++
                assertFalse("未通过校验的真实输出必须回退规则", draft.usedEdgeModel)
                assertEquals(
                    "回退原因码必须与协议一致：${run.modelId}/${run.caseId}/${run.mode}",
                    run.expectedErrorCode, draft.fallbackCode
                )
                assertTrue(draft.fallbackReason!!.contains(run.expectedErrorCode!!))
                assertSame(baseline, draft.toNarrativePlanResult(baseline))
                assertEquals(EdgeNarrativeEngineSource.EDGE_RULE_FALLBACK, draft.engineSource)
                assertEquals(baseline.engineLabel, draft.engineLabel)
                assertTrue(draft.plan.storyboard.all { it.source == "RULE" })
                assertEquals(baseline.beats.map { it.clipId }, draft.plan.storyboard.map { it.clipId })
                assertEquals(baseline.beats.map { it.included }, draft.plan.storyboard.map { it.included })
            }
        }
        assertEquals(12, validCount + fallbackCount)
        // 黄金事实：1.5B 的 6 条真实输出（raw 3 + JSON Schema 3）全部通过严格协议；
        // 0.5B 的 6 条全部未通过（摘要照抄信息行、口播点重复、景别写中文标签、role 写英文枚举）并回退规则。
        assertEquals(6, validCount)
        assertEquals(6, fallbackCount)
        assertEquals(3, validByModelMode["qwen2.5-1.5b-instruct-q4_k_m__json_schema"])
        assertEquals(3, validByModelMode["qwen2.5-1.5b-instruct-q4_k_m__raw"])
        assertNull(validByModelMode["qwen2.5-0.5b-instruct-q4_k_m__json_schema"])
        assertNull(validByModelMode["qwen2.5-0.5b-instruct-q4_k_m__raw"])
    }

    @Test
    fun presetModelIdsUsedByRealRunsExistInCatalog() {
        // 真实输出测试中的 modelId 必须与目录 id 对齐（保证界面与下载管理口径一致）
        val catalogIds = EdgeNarrativeModelPreset.entries.map { it.id }.toSet()
        val runIds = EdgeNarrativeTestSupport.loadRealRuns().map { it.modelId }.toSet()
        assertEquals(catalogIds, runIds)
        assertNotNull(golden.optJSONArray("cases"))
    }
}
