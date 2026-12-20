package com.cuelens.app

import com.cuelens.app.agent.EditToolCatalog
import com.cuelens.app.agent.MutableEditWorkspace
import com.cuelens.app.cloud.CreativeScriptGenerator
import com.cuelens.app.cloud.RightsReceiptBuilder
import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.ProjectEntity
import com.cuelens.app.edge.EdgeFrameAnalyzer
import com.cuelens.app.edge.ProCameraController
import com.cuelens.app.model.CinemaFrameGuide
import com.cuelens.app.model.KenBurnsMode
import com.cuelens.app.model.SceneTemplate
import com.cuelens.app.model.ShotType
import com.cuelens.app.model.SpeechAnalysisResult
import com.cuelens.app.model.SubtitleStylePreset
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CueLensV010StudioWidgetTest {

    private fun baseProject() = ProjectEntity(
        id = 1L,
        title = "西湖周末日记",
        templateName = SceneTemplate.CITY_TRAVEL.name,
        userIntent = "记录和朋友一起看日落的瞬间"
    )

    private fun baseClip(locked: Boolean = false) = ClipEntity(
        id = 20L,
        projectId = 1L,
        filePath = "/tmp/clip20.mp4",
        durationMs = 5000L,
        shotType = ShotType.MEDIUM.name,
        sharpnessScore = 88,
        exposureScore = 85,
        stabilityScore = 87,
        engineTag = "test",
        userLocked = locked
    )

    @Test
    fun `edit tool catalog exposes 24 NLE tools and new workspace transforms`() {
        val arr = EditToolCatalog.buildOpenAiToolsJson()
        assertEquals(25, arr.length())
        val names = (0 until arr.length()).map { arr.getJSONObject(it).getJSONObject("function").getString("name") }.toSet()
        assertTrue("timeline_duplicate" in names)
        assertTrue("timeline_adjust_color" in names)
        assertTrue("timeline_set_transform" in names)
        assertTrue("timeline_set_ken_burns" in names)
        assertTrue("timeline_focus_contributor" in names)

        val speechFn: (ClipEntity) -> SpeechAnalysisResult = { c ->
            SpeechAnalysisResult(c.id, c.durationMs, 0L, c.durationMs, emptyList(), "test")
        }
        val voFn: (ClipEntity, String) -> Pair<String?, String> = { _, _ -> null to "mock" }

        val ws = MutableEditWorkspace(baseProject(), listOf(baseClip(locked = false)))
        ws.executeToolCall(
            "timeline_adjust_color",
            JSONObject().put("clipId", 20L).put("brightness", 0.15).put("contrast", 1.2).put("saturation", 1.3).put("vignette", 0.25),
            speechFn,
            voFn
        )
        ws.executeToolCall(
            "timeline_set_transform",
            JSONObject().put("clipId", 20L).put("rotationDeg", 90).put("mirrorHorizontal", true).put("scaleZoom", 1.25),
            speechFn,
            voFn
        )
        ws.executeToolCall(
            "timeline_set_ken_burns",
            JSONObject().put("clipId", 20L).put("mode", KenBurnsMode.ZOOM_IN.name),
            speechFn,
            voFn
        )
        ws.executeToolCall("timeline_duplicate", JSONObject().put("clipId", 20L), speechFn, voFn)

        assertEquals(2, ws.clips.size)
        val first = ws.clips.first()
        assertEquals(0.15f, first.brightness, 0.01f)
        assertEquals(90, first.rotationDeg)
        assertTrue(first.mirrorHorizontal)
        assertEquals(KenBurnsMode.ZOOM_IN.name, first.kenBurnsMode)

        // 校验 locked 片段不会在全局工具中被复制或改色
        val lockedWs = MutableEditWorkspace(baseProject(), listOf(baseClip(locked = true)))
        lockedWs.executeToolCall("timeline_duplicate", JSONObject().put("clipId", 20L), speechFn, voFn)
        assertEquals(1, lockedWs.clips.size)
        assertEquals(1, lockedWs.skippedLockedCount)
    }

    @Test
    fun `frame analyzer computes 16-bin histogram and overexposure zebra ratio`() {
        val w = EdgeFrameAnalyzer.SAMPLE_W
        val h = EdgeFrameAnalyzer.SAMPLE_H
        val brightBytes = ByteArray(w * h) { 250.toByte() }
        val metrics = EdgeFrameAnalyzer.extractMetricsFromLuma(brightBytes, w, h)
        assertEquals(16, metrics.lumaHistogram.size)
        assertTrue(metrics.overexposedRatio > 0.9f)
        assertTrue(metrics.lumaHistogram[15] == 1.0f)

        val advice = ProCameraController.computeAiCameraAdvice(metrics, SceneTemplate.CITY_TRAVEL)
        assertEquals(-1, advice.recommendedEvIndex)
        assertTrue(advice.recommendedFps in listOf(30, 60))
    }

    @Test
    fun `creative script generator covers all templates and multi-cam receipt attributes peer clips`() {
        SceneTemplate.entries.forEach { tpl ->
            val beats = CreativeScriptGenerator.generateScript(tpl, "测试记录", "留下真实视角")
            assertEquals(5, beats.size)
            assertTrue(beats.all { it.title.isNotBlank() && it.spokenCue.isNotBlank() && it.cameraDirection.isNotBlank() })
        }

        val clips = listOf(
            baseClip().copy(id = 1L, contributorTag = "主机位"),
            baseClip().copy(id = 2L, contributorTag = "同行伙伴机位")
        )
        val receipt = RightsReceiptBuilder.buildReceipt(
            project = baseProject(),
            clips = clips,
            facts = emptyList(),
            motions = emptyList(),
            sfx = emptyList(),
            cues = emptyList(),
            aiDisclosureEnabled = true
        )
        assertTrue(receipt.aiModifications.any { it.contains("同行伙伴机位") })
        assertEquals(CinemaFrameGuide.SCOPE_239, CinemaFrameGuide.fromNameSafe("SCOPE_239"))
        assertEquals(SubtitleStylePreset.CINEMA_YELLOW, SubtitleStylePreset.fromNameSafe("CINEMA_YELLOW"))
    }
}
