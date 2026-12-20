package com.cuelens.app

import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.ProjectEntity
import com.cuelens.app.edge.narrative.EdgeNarrativeClipInput
import com.cuelens.app.edge.narrative.EdgeNarrativeFact
import com.cuelens.app.edge.narrative.EdgeNarrativeGenerationRequest
import com.cuelens.app.edge.narrative.EdgeNarrativeGenerationResult
import com.cuelens.app.edge.narrative.EdgeNarrativeModelRunner
import com.cuelens.app.edge.narrative.EdgeNarrativeRequest
import com.cuelens.app.edge.narrative.InstalledEdgeNarrativeModel
import com.cuelens.app.model.BgmTrack
import com.cuelens.app.model.FactCategory
import com.cuelens.app.model.FactCheckDraft
import com.cuelens.app.model.NarrativeStyle
import com.cuelens.app.model.SpeechAnalysisResult
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** 端侧叙事规划单测公共工具：读取黄金资源、构造请求/实体、脚本化推理运行时。 */
object EdgeNarrativeTestSupport {

    fun resourceText(name: String): String {
        val stream = EdgeNarrativeTestSupport::class.java.classLoader?.getResourceAsStream("edge_narrative/$name")
            ?: error("缺少测试资源 edge_narrative/$name")
        return stream.use { it.readBytes().toString(Charsets.UTF_8) }
    }

    fun resourceJson(name: String): JSONObject = JSONObject(resourceText(name))

    data class GoldenCase(
        val caseId: String,
        val title: String,
        val userIntent: String,
        val style: NarrativeStyle,
        val bgm: BgmTrack,
        val bgmLabel: String,
        val targetDurationSec: Int,
        val editInstruction: String,
        val clips: List<EdgeNarrativeClipInput>,
        val facts: List<EdgeNarrativeFact>,
        val factDrafts: List<FactCheckDraft>,
        val excludedByInstruction: Set<Long>,
        val userPrompt: String,
        val rawClips: List<ClipEntity>,
        val project: ProjectEntity
    )

    fun loadPromptGolden(): JSONObject = resourceJson("prompts.json")

    fun loadCases(): List<GoldenCase> {
        val root = loadPromptGolden()
        val arr = root.getJSONArray("cases")
        val out = ArrayList<GoldenCase>()
        for (i in 0 until arr.length()) {
            val c = arr.getJSONObject(i)
            val style = NarrativeStyle.valueOf(c.getString("style"))
            val bgm = BgmTrack.valueOf(c.getString("bgm"))
            val target = c.optInt("targetDurationSec", 0)
            val clipsArr = c.getJSONArray("clips")
            val inputs = ArrayList<EdgeNarrativeClipInput>()
            val rawClips = ArrayList<ClipEntity>()
            val projectId = 100L + i
            for (j in 0 until clipsArr.length()) {
                val o = clipsArr.getJSONObject(j)
                val clipId = o.getLong("clipId")
                val order = o.getInt("order")
                inputs += EdgeNarrativeClipInput(
                    clipId = clipId,
                    order = order,
                    shotType = o.getString("shotType"),
                    durationMs = o.getLong("durationMs"),
                    qualityScore = o.getInt("qualityScore"),
                    lowQuality = o.getBoolean("lowQuality"),
                    voiceNote = o.getString("voiceNote"),
                    subtitleDraft = o.getString("subtitleDraft"),
                    locationHint = o.getString("locationHint")
                )
                rawClips += ClipEntity(
                    id = clipId,
                    projectId = projectId,
                    slotId = null,
                    filePath = "",
                    durationMs = o.getLong("durationMs"),
                    shotType = o.getString("shotType"),
                    sharpnessScore = o.getInt("sharpnessScore"),
                    exposureScore = o.getInt("exposureScore"),
                    stabilityScore = o.getInt("stabilityScore"),
                    engineTag = "测试素材",
                    voiceNote = o.getString("voiceNote"),
                    locationHint = o.getString("locationHint"),
                    capturedAt = 1_700_000_000_000L + order * 1_000L,
                    timelineOrder = order - 1,
                    includeInEdit = true,
                    selectionReason = "待叙事编排",
                    subtitleDraft = o.getString("subtitleDraft"),
                    trimStartMs = 0L,
                    trimEndMs = o.getLong("durationMs")
                )
            }
            val factsArr = c.getJSONArray("facts")
            val facts = ArrayList<EdgeNarrativeFact>()
            val factDrafts = ArrayList<FactCheckDraft>()
            for (j in 0 until factsArr.length()) {
                val f = factsArr.getJSONObject(j)
                val clipId = if (f.isNull("clipId")) null else f.getLong("clipId")
                facts += EdgeNarrativeFact(f.getString("categoryLabel"), f.getString("value"), clipId)
                factDrafts += FactCheckDraft(
                    category = FactCategory.valueOf(f.getString("category")),
                    label = f.getString("categoryLabel"),
                    extractedValue = f.getString("value"),
                    sourceClipId = clipId
                )
            }
            val excludedArr = c.optJSONArray("excludedByInstruction") ?: JSONArray()
            val excluded = (0 until excludedArr.length()).map { excludedArr.getLong(it) }.toSet()
            val project = ProjectEntity(
                id = projectId,
                title = c.getString("title"),
                templateName = "CUSTOM",
                userIntent = c.getString("userIntent"),
                lastPlanEngine = "尚未编排",
                narrativeStyle = style.name,
                bgmTrack = bgm.name,
                targetDurationSec = target
            )
            out += GoldenCase(
                caseId = c.getString("caseId"),
                title = c.getString("title"),
                userIntent = c.getString("userIntent"),
                style = style,
                bgm = bgm,
                bgmLabel = c.getString("bgmLabel"),
                targetDurationSec = target,
                editInstruction = c.getString("editInstruction"),
                clips = inputs,
                facts = facts,
                factDrafts = factDrafts,
                excludedByInstruction = excluded,
                userPrompt = c.getString("userPrompt"),
                rawClips = rawClips,
                project = project
            )
        }
        return out
    }

    data class RealRun(
        val modelId: String,
        val modelDisplayName: String,
        val caseId: String,
        val mode: String,
        val rawOutput: String,
        val expectedValid: Boolean,
        val expectedErrorCode: String?,
        val expectedErrorMessage: String?,
        val wallLatencyMs: Double,
        val peakWorkingSetBytes: Long,
        val completionTokens: Int
    )

    fun loadRealRuns(): List<RealRun> {
        val root = resourceJson("real_runs.json")
        val arr = root.getJSONArray("runs")
        return (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            RealRun(
                modelId = o.getString("modelId"),
                modelDisplayName = o.getString("modelDisplayName"),
                caseId = o.getString("caseId"),
                mode = o.getString("mode"),
                rawOutput = o.getString("rawOutput"),
                expectedValid = o.getBoolean("expectedValid"),
                expectedErrorCode = if (o.isNull("expectedErrorCode")) null else o.getString("expectedErrorCode"),
                expectedErrorMessage = if (o.isNull("expectedErrorMessage")) null else o.getString("expectedErrorMessage"),
                wallLatencyMs = o.getDouble("wallLatencyMs"),
                peakWorkingSetBytes = o.getLong("peakWorkingSetBytes"),
                completionTokens = o.optInt("completionTokens", 0)
            )
        }
    }

    fun clip(
        clipId: Long,
        order: Int = clipId.toInt(),
        shotType: String = "MEDIUM",
        durationMs: Long = 4000L,
        qualityScore: Int = 84,
        lowQuality: Boolean = false,
        voiceNote: String = "",
        subtitleDraft: String = voiceNote,
        locationHint: String = ""
    ): EdgeNarrativeClipInput = EdgeNarrativeClipInput(
        clipId = clipId,
        order = order,
        shotType = shotType,
        durationMs = durationMs,
        qualityScore = qualityScore,
        lowQuality = lowQuality,
        voiceNote = voiceNote,
        subtitleDraft = subtitleDraft,
        locationHint = locationHint
    )

    fun request(
        clips: List<EdgeNarrativeClipInput>,
        facts: List<EdgeNarrativeFact> = emptyList(),
        excludedByInstruction: Set<Long> = emptySet(),
        style: NarrativeStyle = NarrativeStyle.GUIDE,
        targetDurationSec: Int = 20,
        editInstruction: String = "全套智能精剪与字幕包装",
        title: String = "街角咖啡探店",
        userIntent: String = "用 5 个镜头记录一次虚构的街角咖啡探店，体验离线编排、事实核对与导出。",
        bgmLabel: String = "探店 Lo-Fi"
    ): EdgeNarrativeRequest = EdgeNarrativeRequest(
        projectTitle = title,
        userIntent = userIntent,
        style = style,
        targetDurationSec = targetDurationSec,
        bgmLabel = bgmLabel,
        editInstruction = editInstruction,
        clips = clips,
        facts = facts,
        excludedByInstruction = excludedByInstruction
    )

    /** 与 cases.py 的 demo_cafe_guide 一致的最小请求（5 段，最后一段有价格口述）。 */
    fun demoRequest(): EdgeNarrativeRequest = request(
        clips = listOf(
            clip(1, shotType = "WIDE", qualityScore = 88, locationHint = "虚构街角咖啡小店"),
            clip(2, shotType = "TRANSITION", qualityScore = 84),
            clip(3, shotType = "MEDIUM", qualityScore = 84, voiceNote = "桌面是暖色灯光，座位很安静。"),
            clip(4, shotType = "CLOSE_UP", qualityScore = 81, voiceNote = "咖啡拉花轮廓清楚，杯垫是米白色。"),
            clip(5, shotType = "TALKING", qualityScore = 79, voiceNote = "这杯拿铁18元，奶泡比较细，窗边光线很舒服。")
        ),
        facts = listOf(
            EdgeNarrativeFact("地点/店名", "虚构街角咖啡小店", 1),
            EdgeNarrativeFact("价格/花费", "18元", 5)
        )
    )

    /** 与 demo_cafe_guide 对应的合法模型输出（5 段、含 1 条空字幕与真实价格）。 */
    val VALID_DEMO_OUTPUT: String = """
        {
          "summary": "街角咖啡探店：从环境、转场到口述，突出真实感受与价格。",
          "storyboard": [
            {"clipId": 1, "included": true, "role": "开场", "shotType": "WIDE", "purpose": "交代街角咖啡小店环境", "subtitle": "街角这家咖啡小店门头很低调"},
            {"clipId": 2, "included": true, "role": "过渡", "shotType": "TRANSITION", "purpose": "衔接外景与室内桌面", "subtitle": ""},
            {"clipId": 3, "included": true, "role": "环境", "shotType": "MEDIUM", "purpose": "展示暖色灯光与安静座位", "subtitle": "桌面是暖色灯光，座位很安静"},
            {"clipId": 4, "included": true, "role": "细节", "shotType": "CLOSE_UP", "purpose": "特写拉花与杯垫细节", "subtitle": "咖啡拉花轮廓清楚，杯垫是米白色"},
            {"clipId": 5, "included": true, "role": "口播", "shotType": "TALKING", "purpose": "用真实口述收尾并交代价格", "subtitle": "这杯拿铁18元，奶泡比较细，窗边光线很舒服"}
          ],
          "voiceoverPoints": ["门头低调的街角咖啡小店", "暖色灯光下座位很安静", "拿铁18元，奶泡细，窗边光线舒服"]
        }
    """.trimIndent()

    fun fakeModel(
        modelId: String = "qwen2.5-0.5b-instruct-q4_k_m",
        displayName: String = "Qwen2.5-0.5B-Instruct · Q4_K_M（推荐）"
    ): InstalledEdgeNarrativeModel = InstalledEdgeNarrativeModel(
        modelId = modelId,
        displayName = displayName,
        preset = null,
        file = File("unused-in-jvm-test.gguf"),
        bytes = 491_400_032L,
        sha256 = "74a4da8c9fdbcd15bd1f6d01d621410d31c6fc00986f5eb687824e7b93d7a9db",
        isCustom = false,
        licenseName = "Apache-2.0"
    )

    class ScriptedRunner(
        private val text: String?,
        override val available: Boolean = true,
        override val unavailableReason: String? = null,
        private val error: String? = null,
        private val latencyMs: Long = 42L,
        private val failure: RuntimeException? = null
    ) : EdgeNarrativeModelRunner {
        override val runnerId: String = "scripted-test-runner"
        var calls: Int = 0
        var lastRequest: EdgeNarrativeGenerationRequest? = null

        override suspend fun generate(request: EdgeNarrativeGenerationRequest): EdgeNarrativeGenerationResult {
            calls++
            lastRequest = request
            failure?.let { throw it }
            return EdgeNarrativeGenerationResult(
                text = text,
                latencyMs = latencyMs,
                promptTokens = 100,
                completionTokens = 50,
                error = error
            )
        }
    }

    fun speechAnalyzer(): (ClipEntity) -> SpeechAnalysisResult = { c ->
        SpeechAnalysisResult(c.id, c.durationMs, 0L, c.durationMs, emptyList(), "测试语音窗")
    }

    fun noopVoiceover(): (ClipEntity, String) -> Pair<String?, String> = { _, _ -> null to "测试不合成" }
}
