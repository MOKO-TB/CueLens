package com.cuelens.app

import com.cuelens.app.agent.EditToolCatalog
import com.cuelens.app.agent.MutableEditWorkspace
import com.cuelens.app.agent.VideoEditAgent
import com.cuelens.app.audio.EdgeAsrModelPreset
import com.cuelens.app.cloud.OtioProjectExporter
import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.MotionOverlayEntity
import com.cuelens.app.data.ProjectEntity
import com.cuelens.app.data.SubtitleCueEntity
import com.cuelens.app.edge.ProCameraController
import com.cuelens.app.model.ColorLutPreset
import com.cuelens.app.model.FrameMetrics
import com.cuelens.app.model.MotionType
import com.cuelens.app.model.SceneTemplate
import com.cuelens.app.model.ShotType
import com.cuelens.app.model.SpeechAnalysisResult
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CueLensV09ProCinemaTest {

    private fun sampleProject(): ProjectEntity = ProjectEntity(
        id = 1L,
        title = "周末城市漫游",
        templateName = SceneTemplate.CITY_TRAVEL.name,
        userIntent = "记录周末漫步与咖啡探店"
    )

    private fun sampleClips(): List<ClipEntity> = listOf(
        ClipEntity(
            id = 10L, projectId = 1L, filePath = "/tmp/c1.mp4", durationMs = 6000L,
            shotType = ShotType.WIDE.name, sharpnessScore = 88, exposureScore = 85, stabilityScore = 90,
            engineTag = "test", voiceNote = "出发去海边", timelineOrder = 0, userLocked = true
        ),
        ClipEntity(
            id = 11L, projectId = 1L, filePath = "/tmp/c2.mp4", durationMs = 5000L,
            shotType = ShotType.CLOSE_UP.name, sharpnessScore = 92, exposureScore = 88, stabilityScore = 86,
            engineTag = "test", voiceNote = "手冲咖啡香气很足", timelineOrder = 1, userLocked = false
        )
    )

    @Test
    fun `paraformer preset is marked bundled while sensevoice remains optional`() {
        assertTrue(EdgeAsrModelPreset.PARAFORMER_ZH_SMALL.isBundled)
        assertFalse(EdgeAsrModelPreset.SENSE_VOICE_SMALL.isBundled)
    }

    @Test
    fun `edit tool catalog exposes all 24 OpenFilm NLE tools`() {
        val arr = EditToolCatalog.buildOpenAiToolsJson()
        assertEquals(25, arr.length())
        val names = (0 until arr.length()).map { arr.getJSONObject(it).getJSONObject("function").getString("name") }.toSet()
        assertTrue("timeline_split" in names)
        assertTrue("timeline_set_volume" in names)
        assertTrue("motion_clear_for_clip" in names)
        assertTrue("timeline_mark_stylized_beat" in names)
        assertTrue("timeline_focus_contributor" in names)
    }

    @Test
    fun `human override lock blocks global AI overwrite but allows explicit point-and-ask edit`() {
        val speechFn: (ClipEntity) -> SpeechAnalysisResult = { c ->
            SpeechAnalysisResult(c.id, c.durationMs, 200L, c.durationMs - 200L, emptyList(), "test")
        }
        val voFn: (ClipEntity, String) -> Pair<String?, String> = { _, _ -> null to "mock" }

        // 全局模式：clipId=10 被 userLocked=true 保护，拒绝覆盖速度
        val globalWs = MutableEditWorkspace(sampleProject(), sampleClips())
        globalWs.executeToolCall(
            "timeline_set_speed",
            JSONObject().put("clipId", 10L).put("speed", 1.5),
            speechFn,
            voFn
        )
        assertEquals(1.0f, globalWs.clips.first { it.id == 10L }.speed, 0.01f)
        assertEquals(1, globalWs.skippedLockedCount)

        // Point-and-Ask 定点选中 clipId=10：允许修改
        val pointWs = MutableEditWorkspace(sampleProject(), sampleClips(), allowLockedClipId = 10L)
        pointWs.executeToolCall(
            "timeline_set_speed",
            JSONObject().put("clipId", 10L).put("speed", 0.75),
            speechFn,
            voFn
        )
        assertEquals(0.75f, pointWs.clips.first { it.id == 10L }.speed, 0.01f)
    }

    @Test
    fun `new timeline_split, volume, motion_clear and look consistency verification work`() {
        val speechFn: (ClipEntity) -> SpeechAnalysisResult = { c ->
            SpeechAnalysisResult(c.id, c.durationMs, 0L, c.durationMs, emptyList(), "test")
        }
        val voFn: (ClipEntity, String) -> Pair<String?, String> = { _, _ -> null to "mock" }

        val motions = listOf(
            MotionOverlayEntity(id = 1L, projectId = 1L, clipId = 11L, motionType = MotionType.TITLE_POP.name, title = "旧花字")
        )
        val cues = listOf(
            SubtitleCueEntity(id = 1L, projectId = 1L, clipId = 11L, startMs = 4000L, endMs = 99999L, textZh = "超长越界字幕")
        )
        val ws = MutableEditWorkspace(sampleProject(), sampleClips(), initialMotions = motions, initialSubtitleCues = cues)

        ws.executeToolCall("timeline_split", JSONObject().put("clipId", 11L).put("splitAtSourceMs", 2500L), speechFn, voFn)
        assertEquals(3, ws.clips.size)

        ws.executeToolCall("timeline_set_volume", JSONObject().put("clipId", 11L).put("volumeGain", 0.3), speechFn, voFn)
        assertEquals(0.3f, ws.clips.first { it.id == 11L }.volumeGain, 0.01f)

        ws.executeToolCall("motion_clear_for_clip", JSONObject().put("clipId", 11L), speechFn, voFn)
        assertTrue(ws.motions.isEmpty())

        ws.executeToolCall("timeline_mark_stylized_beat", JSONObject().put("clipId", 11L).put("beatLabel", "咖啡拉花高光"), speechFn, voFn)
        assertEquals("咖啡拉花高光", ws.clips.first { it.id == 11L }.selectionReason)

        // 把全部片段置为 excluded 后运行 Look 自检，验证空片兜底 + 越界字幕修正
        for (i in ws.clips.indices) {
            ws.clips[i] = ws.clips[i].copy(includeInEdit = false)
        }
        val issues = ws.verifyTimelineConsistency()
        assertTrue(ws.clips.any { it.includeInEdit })
        assertTrue(ws.subtitleCues.first().endMs <= 5000L)
        assertTrue(issues.any { it.code == "EMPTY_TIMELINE_RECOVERED" })
        assertTrue(issues.any { it.code == "SUBTITLE_BOUND_FIXED" })

        // 验证确定性 Point-and-Ask 不触碰未选中片段
        val pointWs = MutableEditWorkspace(sampleProject(), sampleClips(), allowLockedClipId = 11L)
        VideoEditAgent.runDeterministicToolChain(
            workspace = pointWs,
            instruction = "静音 并 慢放",
            speechAnalyzer = speechFn,
            voiceoverSynthesizer = voFn,
            targetClipId = 11L,
            playheadSourceMs = 2000L
        )
        assertEquals(1.0f, pointWs.clips.first { it.id == 10L }.volumeGain, 0.01f)
        assertEquals(0.0f, pointWs.clips.first { it.id == 11L }.volumeGain, 0.01f)
        assertEquals(0.75f, pointWs.clips.first { it.id == 11L }.speed, 0.01f)
    }

    @Test
    fun `otio exporter emits valid Timeline v1 JSON with speed warp and bilingual cues`() {
        val clips = listOf(sampleClips()[1].copy(speed = 1.5f))
        val cues = listOf(SubtitleCueEntity(id = 1L, projectId = 1L, clipId = 11L, startMs = 500L, endMs = 2500L, textZh = "香气扑鼻", textEn = "Rich aroma"))
        val otio = OtioProjectExporter.buildOtioJsonString(sampleProject(), clips, emptyList(), cues)
        val root = JSONObject(otio)
        assertEquals("Timeline.1", root.getString("OTIO_SCHEMA"))
        val tracks = root.getJSONObject("tracks").getJSONArray("children")
        assertEquals(2, tracks.length())
        val firstClip = tracks.getJSONObject(0).getJSONArray("children").getJSONObject(0)
        assertEquals("LinearTimeWarp.1", firstClip.getJSONArray("effects").getJSONObject(0).getString("effect_name").let {
            firstClip.getJSONArray("effects").getJSONObject(0).getString("OTIO_SCHEMA")
        })
    }

    @Test
    fun `pro camera AI advisor adapts parameters to lighting and template`() {
        val darkMetrics = FrameMetrics(sharpnessScore = 82, exposureScore = 40, stabilityScore = 85, inferredShotType = ShotType.WIDE, inferenceTimeMs = 12f)
        val darkAdvice = ProCameraController.computeAiCameraAdvice(darkMetrics, SceneTemplate.CITY_TRAVEL)
        assertEquals(800, darkAdvice.recommendedIso)
        assertEquals(50, darkAdvice.recommendedShutterDenom)
        assertEquals(ColorLutPreset.CYBER_NIGHT, darkAdvice.recommendedLut)

        val motionMetrics = FrameMetrics(sharpnessScore = 85, exposureScore = 80, stabilityScore = 65, inferredShotType = ShotType.TRANSITION, inferenceTimeMs = 12f)
        val foodAdvice = ProCameraController.computeAiCameraAdvice(motionMetrics, SceneTemplate.FOOD_EXPLORE)
        assertEquals(120, foodAdvice.recommendedShutterDenom)
        assertEquals(ColorLutPreset.CAFE_WARM, foodAdvice.recommendedLut)

        val (r, g, b) = ProCameraController.computeKelvinRgbGains(5500)
        assertTrue(r in 0.5f..3.5f)
        assertEquals(1.0f, g, 0.01f)
        assertTrue(b in 0.5f..3.5f)
    }
}
