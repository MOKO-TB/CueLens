package com.cuelens.app

import com.cuelens.app.cloud.NarrativePlannerClient
import com.cuelens.app.edge.narrative.EdgeNarrativeParseResult
import com.cuelens.app.edge.narrative.EdgeNarrativePlanner
import com.cuelens.app.edge.narrative.EdgeNarrativePromptBuilder
import com.cuelens.app.edge.narrative.EdgeNarrativeProtocol
import com.cuelens.app.edge.narrative.EdgeNarrativeValidationError
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 端侧小模型离线叙事规划 · 提示词/协议解析与校验单测（纯 Kotlin，JVM）。
 * 黄金资源 `edge_narrative/prompts.json` 与 `real_runs.json` 由 `tools/edge_narrative/export_android_golden.py`
 * 从桌面评测脚本（`prompt_spec.py` + `protocol_check.py` + llama.cpp 真实输出）导出。
 */
class EdgeNarrativeProtocolTest {

    private val golden by lazy { EdgeNarrativeTestSupport.loadPromptGolden() }
    private val cases by lazy { EdgeNarrativeTestSupport.loadCases() }
    private val demoRequest by lazy { EdgeNarrativeTestSupport.demoRequest() }

    private fun invalid(raw: String, req: com.cuelens.app.edge.narrative.EdgeNarrativeRequest = demoRequest): EdgeNarrativeValidationError {
        val res = EdgeNarrativeProtocol.parseAndValidate(raw, req)
        assertTrue("应校验失败但通过了：${raw.take(80)}", res is EdgeNarrativeParseResult.Invalid)
        return (res as EdgeNarrativeParseResult.Invalid).error
    }

    private fun valid(raw: String, req: com.cuelens.app.edge.narrative.EdgeNarrativeRequest = demoRequest) {
        val res = EdgeNarrativeProtocol.parseAndValidate(raw, req)
        assertTrue("应校验通过但失败：${(res as? EdgeNarrativeParseResult.Invalid)?.error}", res is EdgeNarrativeParseResult.Valid)
    }

    private fun demoJson(): JSONObject = JSONObject(EdgeNarrativeTestSupport.VALID_DEMO_OUTPUT)

    private fun JSONObject.storyboard(): JSONArray = getJSONArray("storyboard")
    private fun JSONArray.item(i: Int): JSONObject = getJSONObject(i)

    // ------------------------------------------------------------------
    // 提示词黄金一致性
    // ------------------------------------------------------------------

    @Test
    fun promptAndSchemaGoldenMatchPythonForAllCases() {
        assertEquals("edge-narrative-v1", EdgeNarrativePromptBuilder.PROMPT_VERSION)
        assertEquals("edge-narrative-v1", EdgeNarrativeProtocol.PROTOCOL_VERSION)
        assertEquals(golden.getString("promptVersion"), EdgeNarrativePromptBuilder.PROMPT_VERSION)
        assertEquals(golden.getString("protocolVersion"), EdgeNarrativePromptBuilder.PROTOCOL_VERSION)
        assertEquals(golden.getString("systemPrompt"), EdgeNarrativePromptBuilder.SYSTEM_PROMPT)
        assertTrue(
            "Kotlin JSON Schema 必须与桌面评测协议结构一致",
            JSONObject(EdgeNarrativePromptBuilder.JSON_SCHEMA).similar(golden.getJSONObject("jsonSchema"))
        )

        val goldenCases = cases
        assertEquals(3, goldenCases.size)
        goldenCases.forEach { g ->
            // 1) 直接按黄金字段构造请求 → 提示词逐字一致
            val direct = EdgeNarrativeTestSupport.request(
                clips = g.clips,
                facts = g.facts,
                excludedByInstruction = g.excludedByInstruction,
                style = g.style,
                targetDurationSec = g.targetDurationSec,
                editInstruction = g.editInstruction,
                title = g.title,
                userIntent = g.userIntent,
                bgmLabel = g.bgmLabel
            )
            assertEquals("提示词与 Python 评测脚本不一致（${g.caseId}）", g.userPrompt, EdgeNarrativePromptBuilder.buildUserPrompt(direct))

            // 2) 从 ProjectEntity / ClipEntity / FactCheckDraft 走真实 buildRequest → 提示词仍逐字一致
            val built = EdgeNarrativePlanner.buildRequest(
                project = g.project,
                clips = g.rawClips,
                editInstruction = g.editInstruction,
                style = g.style,
                bgmLabel = g.bgmLabel,
                targetDurationSec = g.targetDurationSec,
                facts = g.factDrafts
            )
            assertEquals(built.clips, g.clips)
            assertEquals(built.facts, g.facts)
            assertEquals(g.excludedByInstruction, built.excludedByInstruction)
            assertEquals(g.userPrompt, EdgeNarrativePromptBuilder.buildUserPrompt(built))

            val gen = EdgeNarrativePromptBuilder.buildGenerationRequest(built)
            assertEquals(EdgeNarrativePromptBuilder.SYSTEM_PROMPT, gen.systemPrompt)
            assertEquals(g.userPrompt, gen.userPrompt)
            assertEquals(EdgeNarrativePromptBuilder.MAX_GENERATION_TOKENS, gen.maxTokens)
            assertEquals(0f, gen.temperature, 0f)
            assertTrue(gen.jsonSchema!!.contains("\"voiceoverPoints\""))
        }
    }

    // ------------------------------------------------------------------
    // 正常解析
    // ------------------------------------------------------------------

    @Test
    fun validOutputParsesIntoPlanAndTrimsComeFromDuration() {
        val res = EdgeNarrativeProtocol.parseAndValidate(EdgeNarrativeTestSupport.VALID_DEMO_OUTPUT, demoRequest)
        assertTrue(res is EdgeNarrativeParseResult.Valid)
        val plan = (res as EdgeNarrativeParseResult.Valid).plan
        assertEquals("街角咖啡探店：从环境、转场到口述，突出真实感受与价格。", plan.summary)
        assertEquals(listOf(1L, 2L, 3L, 4L, 5L), plan.storyboard.map { it.clipId })
        assertEquals(listOf(0, 1, 2, 3, 4), plan.storyboard.map { it.orderIndex })
        assertEquals(listOf("开场", "过渡", "环境", "细节", "口播"), plan.storyboard.map { it.role })
        assertTrue(plan.storyboard.all { it.included && it.source == "MODEL" })
        assertTrue(plan.storyboard.all { it.trimStartMs == 0L && it.trimEndMs == 4000L && it.durationMs == 4000L })
        assertEquals("", plan.storyboard[1].subtitle)
        assertEquals(listOf(1L, 3L, 4L, 5L), plan.subtitleCopy.map { it.clipId })
        assertTrue(plan.subtitleCopy.all { it.source == "MODEL_COPY" })
        assertEquals(listOf("门头低调的街角咖啡小店", "暖色灯光下座位很安静", "拿铁18元，奶泡细，窗边光线舒服"), plan.voiceoverPoints)
    }

    @Test
    fun jsonInsideCodeFencesIsAcceptedAndStringBracesDoNotBreakScanning() {
        val wrapped = "```json\n${EdgeNarrativeTestSupport.VALID_DEMO_OUTPUT}\n```"
        valid(wrapped)
        val obj = demoJson()
        obj.put("summary", "街角咖啡探店：用「{环境}」与口述串起探店过程。")
        obj.storyboard().item(0).put("purpose", "交代「{门头}」与街角环境")
        valid(obj.toString())
    }

    // ------------------------------------------------------------------
    // 抽取与结构错误码
    // ------------------------------------------------------------------

    @Test
    fun extractionRejectsNonJsonTruncationTrailingTextAndEmptyOutput() {
        assertEquals(EdgeNarrativeProtocol.ERR_EMPTY, invalid("   ").code)
        assertEquals(EdgeNarrativeProtocol.ERR_NO_JSON, invalid("好的，以下是方案：{\"summary\":\"xx\"}").code)
        assertEquals(EdgeNarrativeProtocol.ERR_UNTERMINATED, invalid(EdgeNarrativeTestSupport.VALID_DEMO_OUTPUT.dropLast(2)).code)
        assertEquals(EdgeNarrativeProtocol.ERR_TRAILING, invalid(EdgeNarrativeTestSupport.VALID_DEMO_OUTPUT + "\n以上是方案").code)
        assertEquals(EdgeNarrativeProtocol.ERR_NO_JSON, invalid("[\"not\",\"an\",\"object\"]").code)
        assertEquals(EdgeNarrativeProtocol.ERR_TOO_LONG, invalid("{" + " ".repeat(EdgeNarrativeProtocol.MAX_RAW_CHARS) + "}").code)
    }

    @Test
    fun braceMismatchAndInvalidJsonAreRejected() {
        val truncated = EdgeNarrativeTestSupport.VALID_DEMO_OUTPUT.replaceFirst("\"voiceoverPoints\": [", "\"voiceoverPoints\": [")
            .let { it.substring(0, it.indexOf("\"voiceoverPoints\"")) }
        assertEquals(EdgeNarrativeProtocol.ERR_UNTERMINATED, invalid(truncated).code)
        val broken = EdgeNarrativeTestSupport.VALID_DEMO_OUTPUT.replaceFirst("\"summary\":", "\"summary\"")
        // 缺冒号后不再是合法 JSON；括号配对仍完整 → INVALID_JSON
        assertEquals(EdgeNarrativeProtocol.ERR_INVALID_JSON, invalid(broken).code)
    }

    @Test
    fun strictTypesAreEnforced() {
        val obj = demoJson()
        obj.storyboard().item(0).put("included", "true")
        assertEquals(EdgeNarrativeProtocol.ERR_ITEM, invalid(obj.toString()).code)

        val idStr = demoJson()
        idStr.storyboard().item(0).put("clipId", "1")
        assertEquals(EdgeNarrativeProtocol.ERR_ITEM, invalid(idStr.toString()).code)

        val idFloat = demoJson()
        idFloat.storyboard().item(0).put("clipId", 1.5)
        assertEquals(EdgeNarrativeProtocol.ERR_ITEM, invalid(idFloat.toString()).code)

        val summaryNum = demoJson()
        summaryNum.put("summary", 123456)
        assertEquals(EdgeNarrativeProtocol.ERR_SUMMARY, invalid(summaryNum.toString()).code)

        val missingSummary = demoJson()
        missingSummary.remove("summary")
        assertEquals(EdgeNarrativeProtocol.ERR_SUMMARY, invalid(missingSummary.toString()).code)

        val sbNotArray = demoJson()
        sbNotArray.put("storyboard", "oops")
        assertEquals(EdgeNarrativeProtocol.ERR_STORYBOARD, invalid(sbNotArray.toString()).code)

        val voNotArray = demoJson()
        voNotArray.put("voiceoverPoints", "要点一；要点二")
        assertEquals(EdgeNarrativeProtocol.ERR_VOICEOVER, invalid(voNotArray.toString()).code)

        val badShot = demoJson()
        badShot.storyboard().item(0).put("shotType", "AERIAL")
        assertEquals(EdgeNarrativeProtocol.ERR_SHOT_TYPE, invalid(badShot.toString()).code)

        val missingPurpose = demoJson()
        missingPurpose.storyboard().item(0).remove("purpose")
        assertEquals(EdgeNarrativeProtocol.ERR_ITEM, invalid(missingPurpose.toString()).code)
    }

    @Test
    fun coverageRequiresEveryInputClipExactlyOnce() {
        val missing = demoJson()
        missing.storyboard().remove(3)
        val errMissing = invalid(missing.toString())
        assertEquals(EdgeNarrativeProtocol.ERR_COVERAGE, errMissing.code)
        assertTrue(errMissing.message.contains("5 段素材"))

        val duplicate = demoJson()
        duplicate.storyboard().item(2).put("clipId", 1)
        assertEquals(EdgeNarrativeProtocol.ERR_ITEM, invalid(duplicate.toString()).code)

        val unknown = demoJson()
        unknown.storyboard().item(2).put("clipId", 99)
        assertEquals(EdgeNarrativeProtocol.ERR_ITEM, invalid(unknown.toString()).code)

        val extra = demoJson()
        extra.storyboard().put(JSONObject(extra.storyboard().item(0).toString()))
        val errExtra = invalid(extra.toString())
        assertEquals(EdgeNarrativeProtocol.ERR_COVERAGE, errExtra.code)
    }

    @Test
    fun textBoundsAndPlaceholdersAreEnforced() {
        val rolePlaceholder = demoJson()
        rolePlaceholder.storyboard().item(0).put("role", "无")
        assertEquals(EdgeNarrativeProtocol.ERR_PLACEHOLDER, invalid(rolePlaceholder.toString()).code)

        val roleTooLong = demoJson()
        roleTooLong.storyboard().item(0).put("role", "非常非常长的角色")
        assertEquals(EdgeNarrativeProtocol.ERR_ITEM, invalid(roleTooLong.toString()).code)

        val purposeShort = demoJson()
        purposeShort.storyboard().item(0).put("purpose", "开场用")
        assertEquals(EdgeNarrativeProtocol.ERR_ITEM, invalid(purposeShort.toString()).code)

        val purposeLong = demoJson()
        purposeLong.storyboard().item(0).put("purpose", "交".repeat(33))
        assertEquals(EdgeNarrativeProtocol.ERR_ITEM, invalid(purposeLong.toString()).code)

        val subtitleNewline = demoJson()
        subtitleNewline.storyboard().item(2).put("subtitle", "桌面是暖色灯光\n座位很安静")
        assertEquals(EdgeNarrativeProtocol.ERR_ITEM, invalid(subtitleNewline.toString()).code)

        val subtitleDots = demoJson()
        subtitleDots.storyboard().item(2).put("subtitle", "一句话叙事思路")
        assertEquals(EdgeNarrativeProtocol.ERR_PLACEHOLDER, invalid(subtitleDots.toString()).code)
        // 过短的占位符（如「无」「...」）先触发长度规则
        val subtitleShortDots = demoJson()
        subtitleShortDots.storyboard().item(2).put("subtitle", "...")
        assertEquals(EdgeNarrativeProtocol.ERR_ITEM, invalid(subtitleShortDots.toString()).code)

        val summaryShort = demoJson()
        summaryShort.put("summary", "太短了吧")
        assertEquals(EdgeNarrativeProtocol.ERR_SUMMARY, invalid(summaryShort.toString()).code)

        val summaryLong = demoJson()
        summaryLong.put("summary", "这是一段超过六十字上限的摘要".repeat(5))
        assertEquals(EdgeNarrativeProtocol.ERR_SUMMARY, invalid(summaryLong.toString()).code)
    }

    @Test
    fun voiceoverPointRulesAreEnforced() {
        val one = demoJson()
        one.put("voiceoverPoints", JSONArray().put("只有一条口播要点"))
        assertEquals(EdgeNarrativeProtocol.ERR_VOICEOVER, invalid(one.toString()).code)

        val six = demoJson()
        six.put("voiceoverPoints", JSONArray(listOf("要点一", "要点二", "要点三", "要点四", "要点五", "要点六")))
        assertEquals(EdgeNarrativeProtocol.ERR_VOICEOVER, invalid(six.toString()).code)

        val dup = demoJson()
        dup.put("voiceoverPoints", JSONArray().put("门头低调的街角咖啡小店").put("门头低调的街角咖啡小店"))
        assertEquals(EdgeNarrativeProtocol.ERR_VOICEOVER, invalid(dup.toString()).code)

        val tooShort = demoJson()
        tooShort.put("voiceoverPoints", JSONArray().put("开场").put("暖色灯光下座位很安静"))
        assertEquals(EdgeNarrativeProtocol.ERR_VOICEOVER, invalid(tooShort.toString()).code)

        val tooLong = demoJson()
        tooLong.put("voiceoverPoints", JSONArray().put("字".repeat(33)).put("暖色灯光下座位很安静"))
        assertEquals(EdgeNarrativeProtocol.ERR_VOICEOVER, invalid(tooLong.toString()).code)

        val placeholder = demoJson()
        placeholder.put("voiceoverPoints", JSONArray().put("一句话叙事思路").put("暖色灯光下座位很安静"))
        assertEquals(EdgeNarrativeProtocol.ERR_PLACEHOLDER, invalid(placeholder.toString()).code)

        val tooShortPlaceholder = demoJson()
        tooShortPlaceholder.put("voiceoverPoints", JSONArray().put("无").put("暖色灯光下座位很安静"))
        assertEquals(EdgeNarrativeProtocol.ERR_VOICEOVER, invalid(tooShortPlaceholder.toString()).code)

        val missing = demoJson()
        missing.remove("voiceoverPoints")
        assertEquals(EdgeNarrativeProtocol.ERR_VOICEOVER, invalid(missing.toString()).code)
    }

    // ------------------------------------------------------------------
    // 保留 / 排除约束
    // ------------------------------------------------------------------

    @Test
    fun inclusionAndExclusionRulesAreEnforced() {
        val none = demoJson()
        for (i in 0 until none.storyboard().length()) none.storyboard().item(i).put("included", false)
        assertEquals(EdgeNarrativeProtocol.ERR_NONE_INCLUDED, invalid(none.toString()).code)

        // demo 请求里没有低质静默镜头，也没有指令排除项 → 任何排除都非法
        val excludeNormal = demoJson()
        excludeNormal.storyboard().item(2).put("included", false)
        val err = invalid(excludeNormal.toString())
        assertEquals(EdgeNarrativeProtocol.ERR_EXCLUSION, err.code)
        assertTrue(err.message.contains("不能排除"))

        // 含 1 个低质且无口述镜头（clip 3）的请求：允许排除它，也允许保留它
        val reqWithLow = EdgeNarrativeTestSupport.request(
            clips = listOf(
                EdgeNarrativeTestSupport.clip(1, shotType = "WIDE", qualityScore = 88),
                EdgeNarrativeTestSupport.clip(2, shotType = "MEDIUM", qualityScore = 84),
                EdgeNarrativeTestSupport.clip(3, shotType = "CLOSE_UP", qualityScore = 35, lowQuality = true),
                EdgeNarrativeTestSupport.clip(4, shotType = "TALKING", qualityScore = 82, voiceNote = "开场有点紧张，但听到合唱就放松了。")
            ),
            title = "社团招新演出",
            userIntent = "记录校园音乐社团招新演出的高光与幕后准备，做成情绪日记。",
            style = com.cuelens.app.model.NarrativeStyle.DIARY,
            targetDurationSec = 0,
            editInstruction = "全套智能精剪与字幕包装",
            bgmLabel = "城市 Chill"
        )
        val lowExcluded = lowQualityJson(excluded = true)
        val ok = EdgeNarrativeProtocol.parseAndValidate(lowExcluded, reqWithLow)
        assertTrue("低质且无口述镜头应允许排除：${(ok as? EdgeNarrativeParseResult.Invalid)?.error}", ok is EdgeNarrativeParseResult.Valid)
        val plan = (ok as EdgeNarrativeParseResult.Valid).plan
        assertFalse(plan.storyboard.first { it.clipId == 3L }.included)
        assertEquals("备用", plan.storyboard.first { it.clipId == 3L }.role)
        assertEquals("本轮不保留", plan.storyboard.first { it.clipId == 3L }.purpose)
        assertEquals("", plan.storyboard.first { it.clipId == 3L }.subtitle)

        val lowIncluded = lowQualityJson(excluded = false)
        assertTrue(EdgeNarrativeProtocol.parseAndValidate(lowIncluded, reqWithLow) is EdgeNarrativeParseResult.Valid)

        // 指令要求「去掉第 2 段」时允许排除该段（即使画质正常）
        val reqInstruction = EdgeNarrativeTestSupport.request(
            clips = listOf(
                EdgeNarrativeTestSupport.clip(21, shotType = "WIDE", qualityScore = 86, voiceNote = "周末的古镇人山人海，刚进门就被挤着往前走。", locationHint = "青石古镇"),
                EdgeNarrativeTestSupport.clip(22, shotType = "TRANSITION", qualityScore = 82),
                EdgeNarrativeTestSupport.clip(23, shotType = "CLOSE_UP", qualityScore = 80, voiceNote = "这碗糖水12元，料给得很足，甜度刚刚好。")
            ),
            facts = listOf(
                com.cuelens.app.edge.narrative.EdgeNarrativeFact("地点/店名", "青石古镇", 21),
                com.cuelens.app.edge.narrative.EdgeNarrativeFact("价格/花费", "12元", 23)
            ),
            excludedByInstruction = setOf(22L),
            style = com.cuelens.app.model.NarrativeStyle.HUMOR,
            targetDurationSec = 15,
            editInstruction = "压到15秒，保留口播吐槽，去掉第2段",
            title = "周末古镇暴走",
            userIntent = "用吐槽口吻记录周末古镇一日游，突出人多和意外惊喜。",
            bgmLabel = "校园 Upbeat"
        )
        val instrExcluded = JSONObject(
            """
            {"summary":"周末古镇暴走：人多但糖水12元很值，下次工作日再来。",
             "storyboard":[
               {"clipId":21,"included":true,"role":"开场","shotType":"WIDE","purpose":"展示古镇人山人海的开场","subtitle":"周末的古镇人山人海"},
               {"clipId":22,"included":false,"role":"无","shotType":"TRANSITION","purpose":"无","subtitle":"无"},
               {"clipId":23,"included":true,"role":"细节","shotType":"CLOSE_UP","purpose":"展示糖水价格和口感","subtitle":"这碗糖水12元，料给得很足"}
             ],
             "voiceoverPoints":["周末古镇人山人海","糖水12元料足甜度刚好"]}
            """.trimIndent()
        )
        val instrRes = EdgeNarrativeProtocol.parseAndValidate(instrExcluded.toString(), reqInstruction)
        assertTrue("指令排除应被允许：${(instrRes as? EdgeNarrativeParseResult.Invalid)?.error}", instrRes is EdgeNarrativeParseResult.Valid)
        val instrPlan = (instrRes as EdgeNarrativeParseResult.Valid).plan
        assertEquals(listOf(21L, 23L), instrPlan.subtitleCopy.map { it.clipId })
        val excludedItem = instrPlan.storyboard.first { it.clipId == 22L }
        assertEquals("备用", excludedItem.role)
        assertEquals("本轮不保留", excludedItem.purpose)
        assertEquals("", excludedItem.subtitle)

        // 无指令时排除正常镜头仍非法
        val reqNoInstruction = reqInstruction.copy(editInstruction = "全套智能精剪与字幕包装", excludedByInstruction = emptySet())
        assertEquals(EdgeNarrativeProtocol.ERR_EXCLUSION, invalid(instrExcluded.toString(), reqNoInstruction).code)

        // 排除 2 个镜头（超过至多 1 个）非法
        val twoExcluded = JSONObject(instrExcluded.toString())
        twoExcluded.storyboard().item(0).put("included", false)
        val errTwo = invalid(twoExcluded.toString(), reqInstruction)
        assertEquals(EdgeNarrativeProtocol.ERR_EXCLUSION, errTwo.code)
        assertTrue(errTwo.message.contains("最多排除"))
    }

    private fun lowQualityJson(excluded: Boolean): String = JSONObject(
        """
        {"summary":"社团招新演出情绪日记：从搭台、调音到正式开场的紧张与放松。",
         "storyboard":[
           {"clipId":1,"included":true,"role":"开场","shotType":"WIDE","purpose":"交代操场边刚搭好的舞台","subtitle":"操场边的舞台刚搭好，灯光还没亮"},
           {"clipId":2,"included":true,"role":"环境","shotType":"MEDIUM","purpose":"展示后排调音与试鼓点","subtitle":"大家在后排调音，鼓手一直试节拍"},
           {"clipId":3,"included":${!excluded},"role":"${if (excluded) "无" else "细节"}","shotType":"CLOSE_UP","purpose":"${if (excluded) "无" else "补充幕后准备的细节画面"}","subtitle":"${if (excluded) "无" else "幕后准备的一个细节画面"}"},
           {"clipId":4,"included":true,"role":"口播","shotType":"TALKING","purpose":"用真实口述收束情绪","subtitle":"正式开场那一刻有点紧张，但听到台下合唱就放松了"}
         ],
         "voiceoverPoints":["操场边的舞台刚搭好","大家在后排调音试节拍","正式开场紧张又放松"]}
        """.trimIndent()
    ).toString()

    // ------------------------------------------------------------------
    // 反编造
    // ------------------------------------------------------------------

    @Test
    fun fabricatedNumbersAreRejectedAcrossAllGeneratedTexts() {
        val subtitlePrice = demoJson()
        subtitlePrice.storyboard().item(4).put("subtitle", "这杯拿铁25元，奶泡比较细，窗边光线很舒服")
        val errSub = invalid(subtitlePrice.toString())
        assertEquals(EdgeNarrativeProtocol.ERR_FABRICATED_NUMBER, errSub.code)
        assertTrue(errSub.message.contains("25"))

        val pointPrice = demoJson()
        pointPrice.put("voiceoverPoints", JSONArray().put("拿铁25元，奶泡细腻").put("暖色灯光下座位很安静"))
        assertEquals(EdgeNarrativeProtocol.ERR_FABRICATED_NUMBER, invalid(pointPrice.toString()).code)

        val summaryCount = demoJson()
        summaryCount.put("summary", "用30元预算喝到街角咖啡，体验离线叙事。")
        assertEquals(EdgeNarrativeProtocol.ERR_FABRICATED_NUMBER, invalid(summaryCount.toString()).code)

        val purposePrice = demoJson()
        purposePrice.storyboard().item(4).put("purpose", "收尾并强调30元预算很值")
        assertEquals(EdgeNarrativeProtocol.ERR_FABRICATED_NUMBER, invalid(purposePrice.toString()).code)

        // 输入中出现过的数字（18 元 / 5 个镜头 / 20 秒 / 4000ms）可以使用
        val allowed = demoJson()
        allowed.put("summary", "街角咖啡探店：20秒内用5个镜头讲清环境与18元拿铁。")
        allowed.storyboard().item(4).put("purpose", "用真实口述收尾并交代18元价格")
        valid(allowed.toString())
    }

    // ------------------------------------------------------------------
    // 真实模型输出黄金对拍（桌面 llama.cpp 跑的 12 条原始输出）
    // ------------------------------------------------------------------

    @Test
    fun realDesktopModelOutputsMatchProtocolMirrorAndFallbackExpectations() {
        val runs = EdgeNarrativeTestSupport.loadRealRuns()
        assertEquals(12, runs.size)
        assertEquals(3, runs.map { it.caseId }.distinct().size)
        assertEquals(2, runs.map { it.modelId }.distinct().size)
        val caseMap = cases.associateBy { it.caseId }
        runs.forEach { run ->
            val g = caseMap.getValue(run.caseId)
            val req = EdgeNarrativeTestSupport.request(
                clips = g.clips,
                facts = g.facts,
                excludedByInstruction = g.excludedByInstruction,
                style = g.style,
                targetDurationSec = g.targetDurationSec,
                editInstruction = g.editInstruction,
                title = g.title,
                userIntent = g.userIntent,
                bgmLabel = g.bgmLabel
            )
            val res = EdgeNarrativeProtocol.parseAndValidate(run.rawOutput, req)
            assertEquals(
                "协议判定与 Python 镜像不一致：${run.modelId}/${run.caseId}/${run.mode}",
                run.expectedValid,
                res is EdgeNarrativeParseResult.Valid
            )
            if (!run.expectedValid) {
                val err = (res as EdgeNarrativeParseResult.Invalid).error
                assertEquals("错误码与镜像不一致：${run.modelId}/${run.caseId}/${run.mode}", run.expectedErrorCode, err.code)
                assertNotNull(err.message)
                assertTrue(err.message.isNotBlank())
            } else {
                val plan = (res as EdgeNarrativeParseResult.Valid).plan
                val expectedIds = g.clips.map { it.clipId }.toSet()
                assertEquals(expectedIds, plan.storyboard.map { it.clipId }.toSet())
                assertTrue(plan.storyboard.any { it.included })
                assertTrue(plan.subtitleCopy.none { it.text.isBlank() })
                assertTrue(plan.voiceoverPoints.size in 2..5)
            }
        }
    }

    @Test
    fun goldenCaseBaselineUsesOnlyRealSourceTextAndNeverFabricates() {
        // 用真实黄金样例验证规则底稿的 fallback 组合（这里只断言纯文本事实，不依赖 Android）
        cases.forEach { g ->
            val baseline = NarrativePlannerClient.buildOfflineRulePlan(
                project = g.project,
                clips = g.rawClips,
                editInstruction = g.editInstruction,
                style = g.style,
                bgmTrack = g.bgm,
                targetDurationSec = g.targetDurationSec,
                fallbackReason = "端侧规则离线编排",
                useSoundHighlights = false
            )
            assertEquals(g.clips.size, baseline.beats.size)
            assertTrue(baseline.beats.any { it.included })
            // 规则底稿不修改片段原数据：字幕草稿全部来自真实口述/字幕草稿
            baseline.beats.forEach { b ->
                val clip = g.clips.first { it.clipId == b.clipId }
                val allowed = listOf(clip.voiceNote.trim(), clip.subtitleDraft.trim(), "").filter { it.isNotEmpty() }.ifEmpty { listOf("") }
                assertTrue(
                    "规则底稿字幕不得凭空生成（${g.caseId}/${b.clipId}）：${b.subtitleDraft}",
                    b.subtitleDraft in allowed
                )
            }
            assertNull(baseline.facts.firstOrNull { it.extractedValue.isBlank() })
        }
    }
}
