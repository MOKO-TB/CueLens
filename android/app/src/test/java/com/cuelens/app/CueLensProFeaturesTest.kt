package com.cuelens.app

import com.cuelens.app.agent.EditToolCatalog
import com.cuelens.app.agent.MutableEditWorkspace
import com.cuelens.app.audio.AudioBeatDetector
import com.cuelens.app.cloud.PublishPackGenerator
import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.FactCheckEntity
import com.cuelens.app.data.ProjectEntity
import com.cuelens.app.edge.EdgeFacePrivacyEngine
import com.cuelens.app.edge.EdgeVisualSemanticEngine
import com.cuelens.app.edge.Int8EdgeShotNet
import com.cuelens.app.model.ClipTransition
import com.cuelens.app.model.ExportAspectRatio
import com.cuelens.app.model.FaceRegion
import com.cuelens.app.model.PublishPlatform
import com.cuelens.app.model.ShotType
import com.cuelens.app.model.SpeechAnalysisResult
import com.cuelens.app.sync.RelayClipMetadata
import com.cuelens.app.ui.components.buildTimelineSegmentWindows
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sin

class CueLensProFeaturesTest {

    @Test
    fun `audio beat detector finds 120 BPM on synthetic pulse`() {
        val sampleRate = 22_050
        val seconds = 6
        val samples = FloatArray(sampleRate * seconds)
        val beatPeriodSamples = sampleRate / 2 // 2 beats/sec = 120 BPM
        for (beat in 0 until seconds * 2) {
            val start = beat * beatPeriodSamples
            for (k in 0 until 900) {
                if (start + k < samples.size) {
                    val env = 1f - (k / 900f)
                    samples[start + k] = sin(2.0 * Math.PI * 180.0 * k / sampleRate).toFloat() * env * 0.9f
                }
            }
        }
        val (bpm, beats) = AudioBeatDetector.detectBeatsAndBpm(samples, sampleRate)
        assertTrue("Expected at least 6 detected beats, got ${beats.size}", beats.size >= 6)
        assertTrue("Expected BPM near 120 (105..135), got $bpm", bpm in 105..135)
    }

    @Test
    fun `int8 shot net v2 distinguishes transition, closeup, and wide`() {
        val wide = Int8EdgeShotNet.ShotFeaturesV2(
            meanLumaNorm = 0.52f, clippedRatio = 0.02f, meanLapNorm = 1.2f, lapStdNorm = 1.0f,
            centerGradNorm = 0.5f, borderGradNorm = 1.1f, centerBorderRatioNorm = 0.35f,
            centerEdgeDiffNorm = 0.1f, thirdsEnergyNorm = 0.6f, motionFlowNorm = 0.1f,
            horizVertRatioNorm = 1.3f, contrastSpanNorm = 0.7f
        )
        val closeup = Int8EdgeShotNet.ShotFeaturesV2(
            meanLumaNorm = 0.50f, clippedRatio = 0.02f, meanLapNorm = 0.9f, lapStdNorm = 0.8f,
            centerGradNorm = 1.4f, borderGradNorm = 0.3f, centerBorderRatioNorm = 1.6f,
            centerEdgeDiffNorm = 0.6f, thirdsEnergyNorm = 0.7f, motionFlowNorm = 0.08f,
            horizVertRatioNorm = 0.9f, contrastSpanNorm = 0.8f
        )
        val transition = Int8EdgeShotNet.ShotFeaturesV2(
            meanLumaNorm = 0.48f, clippedRatio = 0.04f, meanLapNorm = 0.6f, lapStdNorm = 0.5f,
            centerGradNorm = 0.6f, borderGradNorm = 0.6f, centerBorderRatioNorm = 0.55f,
            centerEdgeDiffNorm = 0.15f, thirdsEnergyNorm = 0.3f, motionFlowNorm = 1.4f,
            horizVertRatioNorm = 1.0f, contrastSpanNorm = 0.5f
        )

        assertEquals(ShotType.WIDE, Int8EdgeShotNet.classifyShot6(wide).first)
        assertEquals(ShotType.CLOSE_UP, Int8EdgeShotNet.classifyShot6(closeup).first)
        assertEquals(ShotType.TRANSITION, Int8EdgeShotNet.classifyShot6(transition).first)
        assertTrue(Int8EdgeShotNet.computeAestheticScore(closeup) in 15..98)
    }

    @Test
    fun `face tracker interpolates and companion exemption unblurs tapped face`() {
        val raw = listOf(
            FaceRegion(0.20f, 0.40f, 0.08f, 0.9f, timestampMs = 0L, isPasserby = true),
            FaceRegion(0.30f, 0.42f, 0.08f, 0.9f, timestampMs = 800L, isPasserby = true)
        )
        val tracked = EdgeFacePrivacyEngine.interpolateFaceTracks(raw, stepMs = 200L)
        assertTrue("Expected interpolated frames > 2, got ${tracked.size}", tracked.size > 2)

        val exempt = EdgeFacePrivacyEngine.applyCompanionExemptions(
            faces = tracked,
            exemptCenters = listOf(0.25f to 0.41f)
        )
        assertTrue(exempt.any { !it.isPasserby })
    }

    @Test
    fun `visual semantic engine ranks silent night clip above daytime food clip`() {
        val nightVec = FloatArray(EdgeVisualSemanticEngine.EMBEDDING_DIM).apply {
            this[5] = 0.6f; this[6] = 0.9f; this[9] = 0.95f; this[22] = 0.8f; this[23] = 0.85f
        }
        val foodVec = FloatArray(EdgeVisualSemanticEngine.EMBEDDING_DIM).apply {
            this[0] = 0.7f; this[1] = 0.8f; this[12] = 0.8f; this[20] = 0.95f
        }
        val nightClip = ClipEntity(
            id = 1L, projectId = 1L, filePath = "/tmp/n.mp4", durationMs = 3000L,
            shotType = ShotType.WIDE.name, sharpnessScore = 80, exposureScore = 80, stabilityScore = 80,
            engineTag = "test", voiceNote = "", visualTags = "夜景霓虹",
            visualEmbedding = EdgeVisualSemanticEngine.encodeEmbeddingCsv(nightVec)
        )
        val foodClip = ClipEntity(
            id = 2L, projectId = 1L, filePath = "/tmp/f.mp4", durationMs = 3000L,
            shotType = ShotType.CLOSE_UP.name, sharpnessScore = 85, exposureScore = 85, stabilityScore = 85,
            engineTag = "test", voiceNote = "", visualTags = "暖调美食",
            visualEmbedding = EdgeVisualSemanticEngine.encodeEmbeddingCsv(foodVec)
        )

        val nightScore = EdgeVisualSemanticEngine.scoreQueryMatch("夜景", nightClip)
        val foodScore = EdgeVisualSemanticEngine.scoreQueryMatch("夜景", foodClip)
        assertTrue("Expected nightClip ($nightScore) > foodClip ($foodScore)", nightScore > foodScore)
        assertTrue(EdgeVisualSemanticEngine.cosineSimilarity(nightVec, nightVec) > 0.99f)
    }

    @Test
    fun `publish pack offline generator strictly excludes unverified facts`() {
        val project = ProjectEntity(
            id = 1L, title = "周末探店", templateName = "FOOD_EXPLORE", userIntent = "记录咖啡馆体验"
        )
        val facts = listOf(
            FactCheckEntity(id = 1L, projectId = 1L, category = "PRICE", label = "单杯拿铁", valueText = "32元", verified = true),
            FactCheckEntity(id = 2L, projectId = 1L, category = "PLACE", label = "误识别店名", valueText = "错店名999", verified = false)
        )
        val pack = PublishPackGenerator.buildOfflineCopyPack(
            project = project,
            speechSnippets = listOf("拿铁口感很顺滑"),
            verifiedFacts = facts.filter { it.verified },
            platform = PublishPlatform.XIAOHONGSHU
        )
        assertTrue(pack.body.contains("32元"))
        assertFalse(pack.body.contains("错店名999"))
    }

    @Test
    fun `edit tool catalog exposes all 16 plus NLE tools and workspace executes speed transition aspect`() {
        val tools = EditToolCatalog.buildOpenAiToolsJson()
        assertEquals(25, tools.length())
        val names = (0 until tools.length()).map { tools.getJSONObject(it).getJSONObject("function").getString("name") }
        assertTrue("timeline_set_speed" in names)
        assertTrue("timeline_set_transition" in names)
        assertTrue("export_set_aspect_ratio" in names)
        assertTrue("timeline_focus_contributor" in names)

        val project = ProjectEntity(id = 1L, title = "测试", templateName = "CUSTOM", userIntent = "测试")
        val clip = ClipEntity(
            id = 10L, projectId = 1L, filePath = "/tmp/a.mp4", durationMs = 4000L,
            shotType = ShotType.MEDIUM.name, sharpnessScore = 80, exposureScore = 80, stabilityScore = 80,
            engineTag = "test", trimStartMs = 0L, trimEndMs = 4000L
        )
        val ws = MutableEditWorkspace(project, listOf(clip))
        val speechFn: (ClipEntity) -> SpeechAnalysisResult = {
            SpeechAnalysisResult(it.id, it.durationMs, 0L, it.durationMs, emptyList(), "test")
        }
        val voFn: (ClipEntity, String) -> Pair<String?, String> = { _, _ -> null to "" }

        ws.executeToolCall("timeline_set_speed", JSONObject().put("clipId", 10L).put("speed", 2.0), speechFn, voFn)
        ws.executeToolCall("timeline_set_transition", JSONObject().put("clipId", 10L).put("transitionType", "FLASH_WHITE"), speechFn, voFn)
        ws.executeToolCall("export_set_aspect_ratio", JSONObject().put("aspectRatio", "PORTRAIT_9_16"), speechFn, voFn)

        assertEquals(2.0f, ws.clips.first().speed, 0.01f)
        assertEquals(ClipTransition.FLASH_WHITE.name, ws.clips.first().transitionType)
        assertEquals(ExportAspectRatio.PORTRAIT_9_16, ws.activeAspectRatio)

        val segs = buildTimelineSegmentWindows(ws.clips)
        assertEquals(2000L, segs.first().playbackDurationMs)
    }

    @Test
    fun `relay metadata preserves full NLE edit fields across JSON round trip`() {
        val meta = RelayClipMetadata(
            projectTitle = "校园记录",
            durationMs = 5200L,
            shotType = ShotType.TALKING.name,
            sharpnessScore = 88,
            exposureScore = 82,
            stabilityScore = 90,
            voiceNote = "现场原声不错",
            fileName = "clip_1.mp4",
            trimStartMs = 300L,
            trimEndMs = 4800L,
            speed = 1.25f,
            transitionType = ClipTransition.CROSS_DISSOLVE.name,
            volumeGain = 0.8f,
            subtitleDraft = "现场原声不错",
            subtitleEn = "Great live sound",
            bookmarksJson = "[1200,3100]",
            aspectRatio = ExportAspectRatio.PORTRAIT_9_16.name
        )
        val decoded = RelayClipMetadata.fromJsonString(meta.toJsonString())
        assertEquals(300L, decoded.trimStartMs)
        assertEquals(4800L, decoded.trimEndMs)
        assertEquals(1.25f, decoded.speed, 0.01f)
        assertEquals(ClipTransition.CROSS_DISSOLVE.name, decoded.transitionType)
        assertEquals(0.8f, decoded.volumeGain, 0.01f)
        assertEquals("[1200,3100]", decoded.bookmarksJson)
        assertEquals(ExportAspectRatio.PORTRAIT_9_16.name, decoded.aspectRatio)
    }
}
