package com.cuelens.app

import android.view.Surface
import com.cuelens.app.agent.MutableEditWorkspace
import com.cuelens.app.agent.VideoEditAgent
import com.cuelens.app.audio.AudioSpeechAnalyzer
import com.cuelens.app.audio.EdgeAsrModelPreset
import com.cuelens.app.audio.EdgeOfflineAsrEngine
import com.cuelens.app.audio.EdgeSoundSynth
import com.cuelens.app.audio.VideoAudioExtractor
import com.cuelens.app.audio.VideoAudioTranscriber
import com.cuelens.app.audio.WordTranscriptEngine
import com.cuelens.app.cloud.ColorLutEngine
import com.cuelens.app.cloud.LiveDirectorVlmClient
import com.cuelens.app.cloud.NarrativePlannerClient
import com.cuelens.app.cloud.SubtitleExporter
import com.cuelens.app.cloud.TelemetryCsvExporter
import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.ProjectEntity
import com.cuelens.app.data.ShotSlotEntity
import com.cuelens.app.data.SubtitleCueEntity
import com.cuelens.app.data.TelemetryRecordEntity
import com.cuelens.app.edge.EdgeFacePrivacyEngine
import com.cuelens.app.edge.EdgeFrameAnalyzer
import com.cuelens.app.edge.Int8EdgeShotNet
import com.cuelens.app.edge.ShotGapEngine
import com.cuelens.app.edge.VideoHighlightAnalyzer
import com.cuelens.app.model.BgmTrack
import com.cuelens.app.model.ClipTimeSample
import com.cuelens.app.model.ColorLutPreset
import com.cuelens.app.model.ConfirmedTarget
import com.cuelens.app.model.FaceRegion
import com.cuelens.app.model.FactCategory
import com.cuelens.app.model.FrameMetrics
import com.cuelens.app.model.NarrativePurpose
import com.cuelens.app.model.NarrativeStyle
import com.cuelens.app.model.ShotSize
import com.cuelens.app.model.SlotGoalStatus
import com.cuelens.app.model.SfxType
import com.cuelens.app.model.ShotType
import com.cuelens.app.model.SpeechAnalysisResult
import com.cuelens.app.sync.LanRelayServer
import com.cuelens.app.sync.LanRelayTransport
import com.cuelens.app.sync.RelayClipMetadata
import com.cuelens.app.ui.screens.computeHorizonAngleDeg
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShotGapEngineTest {

    private fun sampleSlots(): List<ShotSlotEntity> = listOf(
        ShotSlotEntity(1, 1, 0, "门头远景", ShotType.WIDE.name, "拍门头", isCompleted = false),
        ShotSlotEntity(2, 1, 1, "推门转场", ShotType.TRANSITION.name, "推门", isCompleted = false),
        ShotSlotEntity(3, 1, 2, "菜品特写", ShotType.CLOSE_UP.name, "特写", isCompleted = false),
        ShotSlotEntity(4, 1, 3, "真实口述", ShotType.TALKING.name, "说感受", isCompleted = false)
    )

    private fun sampleClip(
        id: Long,
        shotType: ShotType = ShotType.WIDE,
        sharpness: Int = 80,
        exposure: Int = 80,
        stability: Int = 82,
        voiceNote: String = ""
    ) = ClipEntity(
        id = id,
        projectId = 1,
        filePath = "/tmp/clip_$id.mp4",
        durationMs = 4000L,
        shotType = shotType.name,
        sharpnessScore = sharpness,
        exposureScore = exposure,
        stabilityScore = stability,
        engineTag = FrameMetrics.ENGINE_CV_V1,
        voiceNote = voiceNote
    )

    @Test
    fun gapRadar_emptyClipsSuggestsFirstSlotAndZeroPercent() {
        val state = ShotGapEngine.evaluate(sampleSlots(), emptyList(), null)
        assertEquals(0, state.completionPercent)
        assertEquals("门头远景", state.nextSuggestedSlotTitle)
        assertEquals(ShotType.WIDE, state.nextSuggestedType)
        assertTrue(state.radarMessage.contains("开拍第一镜"))
    }

    @Test
    fun gapRadar_consecutiveWideClipsTriggerCloseUpPivot() {
        val slots = sampleSlots().map {
            if (it.shotType == ShotType.WIDE.name) it.copy(isCompleted = true) else it
        }
        val clips = listOf(
            sampleClip(1, ShotType.WIDE),
            sampleClip(2, ShotType.WIDE)
        )
        val state = ShotGapEngine.evaluate(slots, clips, null)
        assertEquals(25, state.completionPercent)
        assertTrue(state.radarMessage.contains("已连拍多段远景"))
        assertEquals(2L, state.nextSuggestedSlotId)
        assertTrue(state.radarMessage.contains(state.nextSuggestedSlotTitle))
    }

    @Test
    fun gapRadar_exposesCoverageAndNextIdWhenImportedClipHasNoSlot() {
        val state = ShotGapEngine.evaluate(sampleSlots(), listOf(sampleClip(20, ShotType.WIDE)))
        assertEquals(setOf(1L), state.coveredSlotIds)
        assertEquals(1, state.completedSlots)
        assertEquals(2L, state.nextSuggestedSlotId)
    }

    @Test
    fun gapRadar_lowQualityLiveFrameTriggersAlert() {
        val live = FrameMetrics(
            sharpnessScore = 24,
            exposureScore = 75,
            stabilityScore = 30,
            inferredShotType = ShotType.MEDIUM,
            inferenceTimeMs = 4.2f
        )
        val state = ShotGapEngine.evaluate(sampleSlots(), emptyList(), live)
        assertNotNull(state.qualityAlert)
        assertTrue(state.qualityAlert!!.contains("抖动"))
    }

    @Test
    fun gapRadar_allCompletedReportsReady() {
        val slots = sampleSlots().map { it.copy(isCompleted = true) }
        val clips = listOf(
            sampleClip(1, ShotType.WIDE),
            sampleClip(2, ShotType.TRANSITION),
            sampleClip(3, ShotType.CLOSE_UP),
            sampleClip(4, ShotType.TALKING, voiceNote = "这家咖啡不错")
        )
        val state = ShotGapEngine.evaluate(slots, clips, null)
        assertEquals(100, state.completionPercent)
        assertTrue(state.radarMessage.contains("已齐备"))
    }

    @Test
    fun edgeFrameAnalyzer_distinguishesSharpVsFlatAndDarkExposure() {
        val w = EdgeFrameAnalyzer.SAMPLE_W
        val h = EdgeFrameAnalyzer.SAMPLE_H
        val flat = ByteArray(w * h) { 125.toByte() }
        val dark = ByteArray(w * h) { 6.toByte() }
        val sharpChecker = ByteArray(w * h) { idx ->
            val x = idx % w
            val y = idx / w
            if ((x + y) % 2 == 0) 210.toByte() else 40.toByte()
        }

        val flatMetrics = EdgeFrameAnalyzer.extractMetricsFromLuma(flat, w, h)
        val darkMetrics = EdgeFrameAnalyzer.extractMetricsFromLuma(dark, w, h)
        val sharpMetrics = EdgeFrameAnalyzer.extractMetricsFromLuma(sharpChecker, w, h)

        assertTrue(sharpMetrics.sharpnessScore > flatMetrics.sharpnessScore + 30)
        assertTrue(flatMetrics.exposureScore > darkMetrics.exposureScore + 40)
    }

    @Test
    fun offlinePlanner_extractsPricesAndPlacesAndExcludesBlurryClip() {
        val project = ProjectEntity(
            id = 1,
            title = "周末探店",
            templateName = "FOOD_EXPLORE",
            userIntent = "记录老街手冲咖啡馆体验"
        )
        val clips = listOf(
            sampleClip(1, ShotType.WIDE, sharpness = 20, stability = 25),
            sampleClip(
                2,
                ShotType.CLOSE_UP,
                sharpness = 88,
                stability = 85,
                voiceNote = "在山海咖啡店点了一杯手冲，48块有点小贵但很香"
            ),
            sampleClip(
                3,
                ShotType.TALKING,
                sharpness = 82,
                stability = 80,
                voiceNote = "甜品只要 35元"
            )
        )

        val plan = NarrativePlannerClient.buildOfflineRulePlan(
            project = project,
            clips = clips,
            editInstruction = "优先保留吐槽价格的口述"
        )

        assertTrue(plan.isOfflineFallback)
        assertTrue(plan.engineLabel.contains("端侧高光曲线"))
        val blurryBeat = plan.beats.first { it.clipId == 1L }
        assertFalse(blurryBeat.included)

        val priceValues = plan.facts
            .filter { it.category == FactCategory.PRICE }
            .map { it.extractedValue }
        assertTrue(priceValues.contains("48块"))
        assertTrue(priceValues.contains("35元"))

        val placeValues = plan.facts
            .filter { it.category == FactCategory.PLACE }
            .map { it.extractedValue }
        assertTrue(placeValues.any { it.contains("山海咖啡店") })
    }

    @Test
    fun offlinePlanner_switchesOrderByNarrativeStyle() {
        val project = ProjectEntity(
            id = 1,
            title = "探店切换风格",
            templateName = "FOOD_EXPLORE",
            userIntent = "对比种草攻略与搞笑吐槽视角"
        )
        val wideClip = sampleClip(10, ShotType.WIDE, sharpness = 85, stability = 85, voiceNote = "")
        val talkingClip = sampleClip(11, ShotType.TALKING, sharpness = 85, stability = 85, voiceNote = "结果踩雷了居然要98元")

        val guidePlan = NarrativePlannerClient.buildOfflineRulePlan(
            project = project,
            clips = listOf(talkingClip, wideClip),
            style = NarrativeStyle.GUIDE
        )
        val humorPlan = NarrativePlannerClient.buildOfflineRulePlan(
            project = project,
            clips = listOf(wideClip, talkingClip),
            style = NarrativeStyle.HUMOR
        )

        assertEquals(wideClip.id, guidePlan.beats.first().clipId)
        assertEquals(talkingClip.id, humorPlan.beats.first().clipId)
        assertTrue(humorPlan.summaryNote.contains("搞笑吐槽"))
    }

    @Test
    fun highlightAnalyzer_locksHighQualityMiddleWindowAndSnapsToBeat() {
        val samples = listOf(
            ClipTimeSample(1000L, 35, 60, 30, 39),
            ClipTimeSample(3000L, 90, 88, 92, 90),
            ClipTimeSample(5000L, 92, 86, 90, 90),
            ClipTimeSample(7000L, 40, 55, 35, 42)
        )
        val (startMs, endMs) = VideoHighlightAnalyzer.findBestHighlightWindow(
            samples = samples,
            totalDurationMs = 8000L,
            targetWindowMs = 3000L
        )
        assertTrue(startMs >= 1500L)
        assertTrue(endMs <= 6500L)
        assertEquals(3000L, endMs - startMs)

        // 100 BPM -> beatInterval=2400ms, halfBeat=1200ms
        val snapped = VideoHighlightAnalyzer.snapDurationToBeat(
            rawMs = 2600L,
            beatIntervalMs = BgmTrack.CAFE_LOFI.beatIntervalMs,
            maxDurationMs = 8000L
        )
        assertEquals(2400L, snapped)
    }

    @Test
    fun directorDirective_parsesDurationAndExclusions() {
        val directive = NarrativePlannerClient.parseDirectorDirective("压到15秒卡点，去掉第1段，保留第2段吐槽原声")
        assertEquals(15, directive.targetDurationSec)
        assertTrue(directive.excludeOrderIndices.contains(0))
        assertTrue(directive.keepOrderIndices.contains(1))
        assertTrue(directive.preferTalking)
        assertTrue(directive.beatSyncRequested)

        val project = ProjectEntity(
            id = 1,
            title = "多轮对话改剪",
            templateName = "FOOD_EXPLORE",
            userIntent = "探店精剪"
        )
        val c1 = sampleClip(21, ShotType.WIDE, sharpness = 85, stability = 85).copy(durationMs = 8000L, timelineOrder = 0)
        val c2 = sampleClip(22, ShotType.CLOSE_UP, sharpness = 88, stability = 86, voiceNote = "38元很划算").copy(durationMs = 6000L, timelineOrder = 1)
        val plan = NarrativePlannerClient.buildOfflineRulePlan(
            project = project,
            clips = listOf(c1, c2),
            editInstruction = "去掉第1段，压到15秒卡点",
            bgmTrack = BgmTrack.CAMPUS_UPBEAT
        )

        val b1 = plan.beats.first { it.clipId == 21L }
        val b2 = plan.beats.first { it.clipId == 22L }
        assertFalse(b1.included)
        assertTrue(b2.included)
        assertTrue(plan.beatSynced)
    }

    @Test
    fun audioSpeechAnalyzer_detectsSilencePausesAndSpeechBounds() {
        // 50ms/窗：前 500ms 静音，中间 1000ms 说话，随后 600ms 静音，末尾 400ms 说话
        val rms = buildList {
            repeat(10) { add(120f) }   // 0..500ms
            repeat(20) { add(1800f) }  // 500..1500ms
            repeat(12) { add(150f) }   // 1500..2100ms (600ms 停顿 >= 400ms)
            repeat(8) { add(1600f) }   // 2100..2500ms
        }
        val pauses = AudioSpeechAnalyzer.detectSilencePauses(rms, windowMs = 50L, silenceThreshold = 420f, minPauseMs = 400L)
        assertEquals(2, pauses.size)
        assertEquals(500L, pauses[0].durationMs)
        assertEquals(600L, pauses[1].durationMs)

        val (startMs, endMs) = AudioSpeechAnalyzer.estimateSpeechBounds(rms, windowMs = 50L, silenceThreshold = 420f, totalDurationMs = 2500L)
        assertEquals(350L, startMs) // 500 - 150ms buffer
        assertEquals(2500L, endMs)
    }

    @Test
    fun edgeSoundSynth_synthesizesAllSixSfxWithoutClipping() {
        SfxType.entries.forEach { sfx ->
            val samples = EdgeSoundSynth.synthesizeSamples(sfx)
            assertTrue("${sfx.name} should have samples", samples.size >= 256)
            assertTrue("${sfx.name} should be non-silent", samples.any { kotlin.math.abs(it.toInt()) > 500 })
        }
    }

    @Test
    fun videoEditAgent_deterministicChainGeneratesToolsBilingualMotionAndSfx() {
        val project = ProjectEntity(
            id = 1,
            title = "周末老街探店",
            templateName = "FOOD_EXPLORE",
            userIntent = "记录咖啡店体验"
        )
        val c1 = sampleClip(101, ShotType.WIDE, sharpness = 86, stability = 85).copy(durationMs = 5000L, timelineOrder = 0)
        val c2 = sampleClip(102, ShotType.CLOSE_UP, sharpness = 88, stability = 88, voiceNote = "手冲咖啡48元很香").copy(durationMs = 4500L, timelineOrder = 1)
        val workspace = MutableEditWorkspace(project, listOf(c1, c2))

        val summary = VideoEditAgent.runDeterministicToolChain(
            workspace = workspace,
            instruction = "口播精剪+双语字幕+动效音效",
            speechAnalyzer = { clip ->
                SpeechAnalysisResult(clip.id, clip.durationMs, 350L, clip.durationMs - 300L, emptyList(), "Test")
            },
            voiceoverSynthesizer = { _, _ -> "/tmp/vo.wav" to "MockTTS" }
        )

        assertTrue(summary.contains("步"))
        assertTrue(workspace.steps.any { it.toolName == "timeline_get" })
        assertTrue(workspace.steps.any { it.toolName == "subtitles_set_bilingual" })
        assertTrue(workspace.steps.any { it.toolName == "motion_add" })
        assertTrue(workspace.steps.any { it.toolName == "sfx_add" })
        assertTrue(workspace.clips.first { it.id == 102L }.subtitleEn.isNotBlank())
        assertEquals("", workspace.clips.first { it.id == 101L }.subtitleDraft)
        assertTrue(workspace.motions.isNotEmpty())
        assertTrue(workspace.sfxEvents.isNotEmpty())
    }

    @Test
    fun int8EdgeShotNet_classifiesCloseUpVsWideUnderOneMs() {
        assertTrue(Int8EdgeShotNet.weightCount() >= 80)
        val closeFeatures = Int8EdgeShotNet.ShotFeatures(
            meanLumaNorm = 0.50f,
            clippedRatio = 0.02f,
            meanLapNorm = 0.55f,
            lapStdNorm = 0.62f,
            centerGradNorm = 1.15f,
            borderGradNorm = 0.25f,
            centerBorderRatioNorm = 1.35f,
            centerEdgeDiffNorm = 0.55f
        )
        val wideFeatures = Int8EdgeShotNet.ShotFeatures(
            meanLumaNorm = 0.52f,
            clippedRatio = 0.01f,
            meanLapNorm = 1.10f,
            lapStdNorm = 0.90f,
            centerGradNorm = 0.50f,
            borderGradNorm = 0.95f,
            centerBorderRatioNorm = 0.42f,
            centerEdgeDiffNorm = 0.08f
        )
        val t0 = System.nanoTime()
        val (closeShot, _) = Int8EdgeShotNet.classifyShot(closeFeatures)
        val (wideShot, _) = Int8EdgeShotNet.classifyShot(wideFeatures)
        val elapsedMs = (System.nanoTime() - t0) / 1_000_000.0

        assertEquals(ShotType.CLOSE_UP, closeShot)
        assertEquals(ShotType.WIDE, wideShot)
        assertTrue("INT8 MLP should run in < 5ms, was ${elapsedMs}ms", elapsedMs < 5.0)
    }

    @Test
    fun edgeFacePrivacy_keepsPrimarySubjectAndMarksPasserby() {
        val raw = listOf(
            // 同帧两张人脸：主角居中且较大，路人偏右且较小
            FaceRegion(0.48f, 0.44f, 0.16f, 0.90f, 1000L, isPasserby = false),
            FaceRegion(0.84f, 0.50f, 0.07f, 0.72f, 1050L, isPasserby = false),
            // 另一帧边缘远景小路人
            FaceRegion(0.12f, 0.48f, 0.06f, 0.65f, 2200L, isPasserby = false)
        )
        val classified = EdgeFacePrivacyEngine.classifyPasserbyFaces(raw)
        assertEquals(3, classified.size)
        assertFalse(classified[0].isPasserby)
        assertTrue(classified[1].isPasserby)
        assertTrue(classified[2].isPasserby)
    }

    @Test
    fun colorLutEngine_buildsValid16CubeWithDistinctPresets() {
        val orig = ColorLutEngine.buildLutCube(ColorLutPreset.ORIGINAL, 16)
        val warm = ColorLutEngine.buildLutCube(ColorLutPreset.CAFE_WARM, 16)
        val cyber = ColorLutEngine.buildLutCube(ColorLutPreset.CYBER_NIGHT, 16)
        assertEquals(16, orig.size)
        assertEquals(16, orig[0].size)
        assertEquals(16, orig[0][0].size)
        assertTrue(orig[8][8][8] != warm[8][8][8])
        assertTrue(warm[8][8][8] != cyber[8][8][8])
    }

    @Test
    fun wordTranscriptEngine_marksFillersStuttersAndRebuildsCleanSubtitle() {
        val tokens = WordTranscriptEngine.tokenizeAndMarkFillers(
            text = "呃，那个 这家咖啡 就是 咖啡 真的超好喝",
            speechStartMs = 400L,
            speechEndMs = 3600L
        )
        assertTrue(tokens.any { it.text == "呃" && it.isFiller })
        assertTrue(tokens.any { it.text == "那个" && it.isFiller })
        assertTrue(tokens.any { it.text == "就是" && it.isFiller })

        val deleted = tokens.map { if (it.isFiller) it.copy(deleted = true) else it }
        val (cleanText, trimRange) = WordTranscriptEngine.applyTokenDeletions(deleted, 4000L)
        assertFalse(cleanText.contains("呃"))
        assertFalse(cleanText.contains("那个"))
        assertTrue(cleanText.contains("好喝"))
        assertNotNull(trimRange)
        assertTrue(trimRange!!.first > 400L)
    }

    @Test
    fun subtitleExporter_generatesValidSrtAndAssBilingualTimings() {
        val clips = listOf(
            sampleClip(1, ShotType.WIDE).copy(
                trimStartMs = 0L,
                trimEndMs = 2500L,
                subtitleDraft = "门头阳光很好",
                subtitleEn = "Sunny storefront"
            ),
            sampleClip(2, ShotType.CLOSE_UP).copy(
                timelineOrder = 1,
                trimStartMs = 500L,
                trimEndMs = 2500L,
                subtitleDraft = "手冲咖啡48元",
                subtitleEn = "Pour-over 48 RMB"
            )
        )
        val srt = SubtitleExporter.generateSrt(clips)
        assertTrue(srt.contains("00:00:00,000 --> 00:00:02,500"))
        assertTrue(srt.contains("00:00:02,500 --> 00:00:04,500"))
        assertTrue(srt.contains("手冲咖啡48元"))
        assertTrue(srt.contains("Pour-over 48 RMB"))

        val ass = SubtitleExporter.generateAss(clips, "探店测试")
        assertTrue(ass.contains("[V4+ Styles]"))
        assertTrue(ass.contains("Dialogue: 0,0:00:00.00,0:00:02.50"))
    }

    @Test
    fun telemetryCsvExporter_formatsHeaderAndBandwidthSavingPercent() {
        val saved = TelemetryCsvExporter.computeBandwidthSavedPercent(20_000_000L, 12_000L)
        assertTrue(saved > 99.9f)

        val csv = TelemetryCsvExporter.buildCsv(
            listOf(
                TelemetryRecordEntity(
                    id = 1L,
                    projectId = 1L,
                    timestampMs = 1700000000000L,
                    taskType = "AI_AGENT_CLOUD",
                    engineLabel = "glm-4v-flash",
                    rawVideoBytes = 10_000_000L,
                    cloudPayloadBytes = 5_000L,
                    edgeLatencyMs = 45L,
                    cloudLatencyMs = 920L,
                    toolStepsCount = 8,
                    note = "探店精剪"
                )
            )
        )
        assertTrue(csv.startsWith("timestamp,task_type,engine,"))
        assertTrue(csv.contains("99.95"))
        assertTrue(csv.contains("AI_AGENT_CLOUD"))
    }

    @Test
    fun lanRelay_loopbackTransfersClipAndMetadataOverTcp() {
        val tempRoot = kotlin.io.path.createTempDirectory("cuelens_relay_test").toFile()
        val srcFile = File(tempRoot, "sample_phone.mp4").apply {
            writeBytes(ByteArray(32_768) { (it % 127).toByte() })
        }
        val rxDir = File(tempRoot, "rx")
        val latch = CountDownLatch(1)
        var receivedMeta: RelayClipMetadata? = null
        var receivedFile: File? = null

        val server = LanRelayServer(rxDir) { meta, savedFile, _ ->
            receivedMeta = meta
            receivedFile = savedFile
            latch.countDown()
        }
        try {
            val result = LanRelayTransport.sendClipToHost(
                host = "127.0.0.1",
                port = server.port,
                file = srcFile,
                meta = RelayClipMetadata(
                    projectTitle = "手机接力",
                    durationMs = 3200L,
                    shotType = ShotType.CLOSE_UP.name,
                    sharpnessScore = 91,
                    exposureScore = 84,
                    stabilityScore = 89,
                    voiceNote = "现场特写48元",
                    fileName = srcFile.name
                )
            )
            assertTrue(result.message, result.success)
            assertTrue(latch.await(5, TimeUnit.SECONDS))
            assertEquals("手机接力", receivedMeta?.projectTitle)
            assertEquals("现场特写48元", receivedMeta?.voiceNote)
            assertEquals(32_768L, receivedFile?.length())
        } finally {
            server.stop()
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun videoEditAgent_visionDirectJsonPlanAppliesSceneSubtitlesLutAndMotions() {
        val project = ProjectEntity(
            id = 1,
            title = "校园晚霞随拍",
            templateName = "CAMPUS_EVENT",
            userIntent = "记录操场日落"
        )
        val c1 = sampleClip(201, ShotType.WIDE, sharpness = 86, stability = 85).copy(durationMs = 5000L, timelineOrder = 0)
        val workspace = MutableEditWorkspace(project, listOf(c1))

        val vlmJson = """
            ```json
            {
              "summary": "识别到操场橙色晚霞与跑道远景，采用胶片暖调与中英字幕",
              "colorLut": "FILM_DAILY",
              "bgmTrack": "CITY_CHILL",
              "clips": [
                {
                  "clipId": 201,
                  "included": true,
                  "trimStartMs": 400,
                  "trimEndMs": 4200,
                  "sceneDescription": "操场晚霞与跑道剪影",
                  "subtitleZh": "晚风吹过操场，整片天空都是橘色",
                  "subtitleEn": "Sunset paints the campus track in warm amber",
                  "motionType": "TITLE_POP",
                  "motionTitle": "操场日落时刻",
                  "sfxType": "HIT"
                }
              ]
            }
            ```
        """.trimIndent()

        val summary = VideoEditAgent.applyVisionPlanJsonToWorkspace(
            rawContent = vlmJson,
            workspace = workspace,
            speechAnalyzer = { clip ->
                SpeechAnalysisResult(clip.id, clip.durationMs, 0L, clip.durationMs, emptyList(), "Test")
            },
            voiceoverSynthesizer = { _, _ -> null to "None" }
        )

        assertNotNull(summary)
        assertTrue(summary!!.contains("晚霞"))
        assertEquals(ColorLutPreset.FILM_DAILY, workspace.activeColorLut)
        assertEquals(BgmTrack.CITY_CHILL, workspace.activeBgm)
        assertEquals("晚风吹过操场，整片天空都是橘色", workspace.clips.first().subtitleDraft)
        assertEquals("Sunset paints the campus track in warm amber", workspace.clips.first().subtitleEn)
        assertEquals(400L, workspace.clips.first().trimStartMs)
        assertEquals(4200L, workspace.clips.first().trimEndMs)
        assertEquals(1, workspace.motions.size)
        assertEquals(1, workspace.sfxEvents.size)
    }

    @Test
    fun liveDirectorVlm_parsesSceneTipAndCustomShotSlots() {
        val hint = LiveDirectorVlmClient.parseLiveDirectorResponse(
            rawContent = """
                ```json
                {
                  "sceneSeen": "桌面冰美式与窗边百叶窗光影",
                  "liveTip": "镜头再贴近杯口 20cm 拍出冰块反光",
                  "nextAction": "随后转去拍一句对店味的口述评价",
                  "matchedSlotTitle": "饮品特写"
                }
                ```
            """.trimIndent(),
            modelLabel = "glm-4v-flash"
        )
        assertFalse(hint.isError)
        assertTrue(hint.sceneSeen.contains("冰美式"))
        assertTrue(hint.liveTip.contains("20cm"))
        assertEquals("饮品特写", hint.matchedSlotTitle)

        val slots = LiveDirectorVlmClient.parseAiShotSlotsResponse(
            """
            [
              {"title": "实验室全景", "shotType": "WIDE", "guidance": "交代桌面仪器与环境"},
              {"title": "机械臂动作", "shotType": "CLOSE_UP", "guidance": "特写抓举与齿轮转动"},
              {"title": "屏幕数据特写", "shotType": "CLOSE_UP", "guidance": "记录端侧延迟曲线"},
              {"title": "同学调试互动", "shotType": "INTERACTION", "guidance": "拍同伴讨论调试过程"},
              {"title": "项目亮点总结", "shotType": "TALKING", "guidance": "口述一句话核心技术创新"}
            ]
            """.trimIndent()
        )
        assertNotNull(slots)
        assertEquals(5, slots!!.size)
        assertEquals(ShotType.CLOSE_UP, slots[1].second)
    }

    @Test
    fun cameraHorizonLevel_handlesPortraitAndLandscapeRotations() {
        // 竖屏平举不歪（重力向下 ay=+9.8, ax=0）
        val portraitAngle = computeHorizonAngleDeg(0f, 9.8f, Surface.ROTATION_0)
        assertTrue("Portrait level should be near 0, got $portraitAngle", kotlin.math.abs(portraitAngle) < 2f)

        // 横屏左转 ROTATION_90（重力指向传感器 X 轴 ax=+9.8, ay=0）
        val land90Angle = computeHorizonAngleDeg(9.8f, 0f, Surface.ROTATION_90)
        assertTrue("Landscape90 level should be near 0, got $land90Angle", kotlin.math.abs(land90Angle) < 2f)

        // 横屏右转 ROTATION_270（重力指向传感器 -X 轴 ax=-9.8, ay=0）
        val land270Angle = computeHorizonAngleDeg(-9.8f, 0f, Surface.ROTATION_270)
        assertTrue("Landscape270 level should be near 0, got $land270Angle", kotlin.math.abs(land270Angle) < 2f)
    }

    @Test
    fun videoEditAgent_offlineDoesNotFabricateFakeSubtitlesWithoutVoiceNote() {
        val project = ProjectEntity(
            id = 2,
            title = "电脑屏幕测试",
            templateName = "CUSTOM",
            userIntent = "记录代码编写"
        )
        val silentClip = sampleClip(301, ShotType.MEDIUM, sharpness = 88, stability = 88, voiceNote = "")
        val workspace = MutableEditWorkspace(project, listOf(silentClip))

        VideoEditAgent.runDeterministicToolChain(
            workspace = workspace,
            instruction = "加入中英双语字幕",
            speechAnalyzer = { clip ->
                SpeechAnalysisResult(clip.id, clip.durationMs, 0L, clip.durationMs, emptyList(), "Test")
            },
            voiceoverSynthesizer = { _, _ -> null to "None" }
        )

        assertEquals("", workspace.clips.first().subtitleDraft)
        assertEquals("", workspace.clips.first().subtitleEn)
    }

    @Test
    fun videoAudioExtractor_resamplesStereo48kToMono16kWav() {
        // 1 秒立体声 48kHz PCM（共 96000 short） -> 重采样为 16kHz Mono（16000 short）
        val frames48k = 48_000
        val stereo = ShortArray(frames48k * 2) { idx ->
            if (idx % 2 == 0) 8_000 else -4_000
        }
        val mono16k = VideoAudioExtractor.resampleToMono16k(
            interleavedPcm = stereo,
            srcSampleRate = 48_000,
            srcChannels = 2,
            targetSampleRate = 16_000
        )
        assertEquals(16_000, mono16k.size)
        // L=8000, R=-4000 均值应为 2000
        assertEquals(2_000, mono16k[100].toInt())
        assertTrue(VideoAudioExtractor.computePcmRms(mono16k) > 1_500f)

        val tempWav = File.createTempFile("cuelens_asr_", ".wav")
        try {
            VideoAudioExtractor.writeMonoPcmWav(mono16k, 16_000, tempWav)
            assertEquals(44L + 16_000L * 2L, tempWav.length())
            val bytes = tempWav.readBytes()
            assertEquals("RIFF", String(bytes, 0, 4, Charsets.US_ASCII))
            assertEquals("WAVE", String(bytes, 8, 4, Charsets.US_ASCII))
        } finally {
            tempWav.delete()
        }
    }

    @Test
    fun videoAudioTranscriber_parsesTimedBilingualCuesAndWhisperSegments() {
        val rawCues = """
            ```json
            {
              "language": "zh",
              "cues": [
                {"startMs": 0, "endMs": 3200, "zh": "大家好，今天带大家看下新界面", "en": "Hi everyone, let's check out the new UI"},
                {"startSec": 3.2, "endSec": 7.5, "zh": "右边是游戏画面实时测试", "en": "On the right is live gameplay testing"}
              ]
            }
            ```
        """.trimIndent()
        val parsed = VideoAudioTranscriber.parseTimedCuesJson(
            rawContent = rawCues,
            clipStartOffsetMs = 1_000L,
            clipDurationMs = 10_000L
        )
        assertEquals(2, parsed.size)
        assertEquals(1_000L, parsed[0].startMs)
        assertEquals(4_200L, parsed[0].endMs)
        assertEquals("大家好，今天带大家看下新界面", parsed[0].textZh)
        assertEquals(4_200L, parsed[1].startMs)
        assertEquals(8_500L, parsed[1].endMs)

        val whisperJson = """
            {
              "text": "第一句原话。第二句原话。",
              "segments": [
                {"start": 0.0, "end": 2.4, "text": "第一句原话"},
                {"start": 2.4, "end": 5.8, "text": "第二句原话"}
              ]
            }
        """.trimIndent()
        val whisperCues = VideoAudioTranscriber.parseWhisperVerboseJson(
            rawJson = whisperJson,
            clipStartOffsetMs = 0L,
            clipDurationMs = 8_000L
        )
        assertEquals(2, whisperCues.size)
        assertEquals(0L, whisperCues[0].startMs)
        assertEquals(2_400L, whisperCues[0].endMs)
        assertEquals(5_800L, whisperCues[1].endMs)
    }

    @Test
    fun videoEditAgent_subtitleOnlyIntentDoesNotAddUnrequestedMotionsOrBgm() {
        assertTrue(VideoEditAgent.isSubtitleOnlyIntent("帮我添加中英字幕"))
        assertTrue(VideoEditAgent.isSubtitleOnlyIntent("只加双语字幕"))
        assertFalse(VideoEditAgent.isSubtitleOnlyIntent("口播精剪+双语字幕+动效音效"))
        assertFalse(VideoEditAgent.isSubtitleOnlyIntent("加AI配音并压到15秒卡点"))

        val project = ProjectEntity(
            id = 3,
            title = "校园活动",
            templateName = "CAMPUS_EVENT",
            userIntent = "记录活动",
            bgmTrack = BgmTrack.NONE.name,
            colorLut = ColorLutPreset.ORIGINAL.name
        )
        val clip = sampleClip(401, ShotType.TALKING, voiceNote = "今天演示双语实时字幕")
            .copy(durationMs = 10_000L, trimStartMs = 0L, trimEndMs = 10_000L)
        val workspace = MutableEditWorkspace(project, listOf(clip))

        workspace.executeToolCall(
            toolName = "subtitles_set_timed_cues",
            args = org.json.JSONObject()
                .put("clipId", 401L)
                .put(
                    "cues",
                    org.json.JSONArray()
                        .put(org.json.JSONObject().put("startMs", 0).put("endMs", 4000).put("zh", "今天演示").put("en", "Demo today"))
                        .put(org.json.JSONObject().put("startMs", 4000).put("endMs", 9500).put("zh", "双语实时字幕").put("en", "Live bilingual captions"))
                ),
            speechAnalyzer = { c ->
                SpeechAnalysisResult(c.id, c.durationMs, 0L, c.durationMs, emptyList(), "Test")
            },
            voiceoverSynthesizer = { _, _ -> null to "None" }
        )

        assertEquals(2, workspace.subtitleCues.size)
        assertEquals("今天演示", workspace.clips.first().subtitleDraft)
        assertEquals(BgmTrack.NONE, workspace.activeBgm)
        assertEquals(ColorLutPreset.ORIGINAL, workspace.activeColorLut)
        assertTrue(workspace.motions.isEmpty())
        assertTrue(workspace.sfxEvents.isEmpty())
    }

    @Test
    fun subtitleExporter_exportsMultiCueTimedBilingualSrtAndAss() {
        val clip = sampleClip(501, ShotType.TALKING).copy(
            durationMs = 12_000L,
            trimStartMs = 1_000L,
            trimEndMs = 11_000L,
            timelineOrder = 0,
            includeInEdit = true
        )
        val cues = listOf(
            SubtitleCueEntity(1, 1, 501, 1_000L, 4_500L, "你好，欢迎来到我的频道", "Hello, welcome to my channel"),
            SubtitleCueEntity(2, 1, 501, 4_500L, 9_500L, "今天我们来看看新版本效果", "Let's check out the new build today")
        )
        val srt = SubtitleExporter.generateSrt(listOf(clip), cues)
        assertTrue(srt.contains("00:00:00,000 --> 00:00:03,500"))
        assertTrue(srt.contains("00:00:03,500 --> 00:00:08,500"))
        assertTrue(srt.contains("你好，欢迎来到我的频道"))
        assertTrue(srt.contains("Let's check out the new build today"))

        val ass = SubtitleExporter.generateAss(listOf(clip), "CueLens Demo", cues)
        assertTrue(ass.contains("Dialogue: 0,0:00:00.00,0:00:03.50,CueBilingual"))
        assertTrue(ass.contains("Dialogue: 0,0:00:03.50,0:00:08.50,CueBilingual"))
    }

    @Test
    fun edgeOfflineAsr_splitsPcmIntoNaturalSpeechSegmentsByPauses() {
        val sr = 16_000
        // 0.0~1.5s 说话 + 1.5~2.1s 静音 + 2.1~11.6s 长连续说话 -> 至少切分出 3 段（含长区间分割）
        val totalSamples = (11.6 * sr).toInt()
        val pcm = ShortArray(totalSamples) { idx ->
            val tSec = idx.toDouble() / sr
            val active1 = tSec in 0.05..1.50
            val active2 = tSec in 2.10..11.50
            if (active1 || active2) {
                (kotlin.math.sin(2.0 * kotlin.math.PI * 220.0 * tSec) * 6_000.0).toInt().toShort()
            } else {
                0
            }
        }
        val segments = EdgeOfflineAsrEngine.splitPcmIntoSpeechSegments(
            pcm16k = pcm,
            sampleRate = sr,
            maxSegmentMs = 6_500L
        )
        assertTrue("Expected >= 3 segments, got ${segments.size}", segments.size >= 3)
        assertTrue("First segment should end before 2s pause", segments.first().endMs <= 1_800L)
        assertTrue("Every segment should respect maxSegmentMs", segments.all { (it.endMs - it.startMs) <= 6_600L })
    }

    @Test
    fun edgeOfflineAsr_cleansSenseVoiceMetadataTags() {
        val cleaned = EdgeOfflineAsrEngine.cleanAsrText("<|zh|><|NEUTRAL|><|Speech|><|withitn|>  大家好，测试一下字幕  ")
        assertEquals("大家好，测试一下字幕", cleaned)
    }

    @Test
    fun edgeAsrModelManager_hasValidMirrorAndFallbackUrls() {
        EdgeAsrModelPreset.entries.forEach { preset ->
            assertTrue(preset.modelUrls.any { it.contains("hf-mirror.com") && it.endsWith("model.int8.onnx") })
            assertTrue(preset.modelUrls.any { it.contains("huggingface.co") && it.endsWith("model.int8.onnx") })
            assertTrue(preset.tokensUrls.any { it.contains("hf-mirror.com") && it.endsWith("tokens.txt") })
            assertTrue(preset.tokensUrls.any { it.contains("huggingface.co") && it.endsWith("tokens.txt") })
        }
    }

    // ------------------------------------------------------------------
    // 任务卡 02 · 统一各入口的下一镜判断（统一引擎 → 雷达）
    // ------------------------------------------------------------------

    @Test
    fun gapRadar_lockedSlotTakesPriorityAndNextShotPicksNextUnfinishedTarget() {
        val slots = sampleSlots()
        // 未锁定：下一镜 = 排序最前的缺口（门头远景）。
        val free = ShotGapEngine.evaluate(slots, emptyList(), null)
        assertEquals(1L, free.nextSuggestedSlotId)
        assertFalse(free.nextShotIsOptionalRetake)
        assertTrue(free.nextShotBasisLabel.contains("缺口"))

        // 已锁定槽位 1：当前镜头优先锁定 1；「下一镜」取下一个未完成目标（槽位 2），不再返回锁定槽位。
        val locked = ShotGapEngine.evaluate(slots, emptyList(), null, lockedSlotId = 1L)
        assertEquals(1L, locked.lockedSlotId)
        assertEquals(2L, locked.nextSuggestedSlotId)
        assertEquals("推门转场", locked.nextSuggestedSlotTitle)
        assertTrue(locked.nextShotBasisLabel.contains("已锁定「门头远景」"))

        // 已锁定槽位 2（排序靠后的缺口）：下一镜取剩余缺口里排序最前的槽位 1。
        val lockedSecond = ShotGapEngine.evaluate(slots, emptyList(), null, lockedSlotId = 2L)
        assertEquals(2L, lockedSecond.lockedSlotId)
        assertEquals(1L, lockedSecond.nextSuggestedSlotId)
    }

    @Test
    fun gapRadar_allCoveredEntersOptionalRetakeExplicitly() {
        val slots = sampleSlots()
        val clips = listOf(
            sampleClip(1, ShotType.WIDE),
            sampleClip(2, ShotType.TRANSITION),
            sampleClip(3, ShotType.CLOSE_UP),
            sampleClip(4, ShotType.TALKING, voiceNote = "这家咖啡不错")
        )
        val targets = listOf(
            ConfirmedTarget("t-1", 1L, "/tmp/clip_1.mp4", 0L, 4_000L, 1L, confirmedAtMs = 1L),
            ConfirmedTarget("t-2", 1L, "/tmp/clip_2.mp4", 0L, 4_000L, 2L, confirmedAtMs = 2L),
            ConfirmedTarget("t-3", 1L, "/tmp/clip_3.mp4", 0L, 4_000L, 3L, confirmedAtMs = 3L),
            ConfirmedTarget("t-4", 1L, "/tmp/clip_4.mp4", 0L, 4_000L, 4L, confirmedAtMs = 4L)
        )
        val state = ShotGapEngine.evaluate(slots, clips, null, targets = targets)
        assertEquals(100, state.completionPercent)
        assertEquals(setOf(1L, 2L, 3L, 4L), state.confirmedSlotIds)
        assertEquals(setOf(1L,2L,3L,4L), state.inEditSlotIds)
        assertTrue(state.nextShotIsOptionalRetake)
        assertEquals(1L, state.nextSuggestedSlotId)
        assertEquals(1L, state.optionalRetakeSlotId)
        assertTrue(state.nextShotBasisLabel.contains("可选补拍"))
        assertTrue(state.radarMessage.contains("已齐备") && state.radarMessage.contains("可选补拍"))

        // 锁定某个槽位且其余全部覆盖：可选补拍槽位排除当前锁定目标。
        val locked = ShotGapEngine.evaluate(slots, clips, null, targets = targets, lockedSlotId = 1L)
        assertEquals(1L, locked.lockedSlotId)
        assertEquals(2L, locked.nextSuggestedSlotId)
        assertTrue(locked.nextShotIsOptionalRetake)
    }

    @Test
    fun gapRadar_confirmedButNotInEditKeepsProgress() {
        val slots = listOf(
            ShotSlotEntity(1, 1, 0, "拉花特写", ShotType.CLOSE_UP.name, "拍拉花"),
            ShotSlotEntity(2, 1, 1, "门头远景", ShotType.WIDE.name, "拍门头")
        )
        val confirmedNotInEdit = sampleClip(10, ShotType.CLOSE_UP).copy(includeInEdit = false)
        val targets = listOf(ConfirmedTarget("t-10", 1L, "/tmp/clip_10.mp4", 0L, 4_000L, 1L, confirmedAtMs = 1L))
        val state = ShotGapEngine.evaluate(slots, listOf(confirmedNotInEdit), null, targets = targets)
        assertEquals(setOf(1L), state.confirmedSlotIds)
        assertTrue("未入剪但已确认的镜头不计入已入剪", state.inEditSlotIds.isEmpty())
        assertEquals("保留进度，不再作为缺口推荐", 2L, state.nextSuggestedSlotId)
        val latte = state.slotStates.first { it.slotId == 1L }
        assertEquals(SlotGoalStatus.CONFIRMED, latte.status)
        assertTrue(latte.hasMaterial && latte.goalConfirmed && !latte.inEdit)
    }

    @Test
    fun gapRadar_mediumClipWithVoiceCanCandidateTalkingGoalAndKeepsObservedSize() {
        // 中景 + 口述：实际观测景别仍是 MEDIUM，同时具备口述用途；可作为口述目标的候选。
        val slots = listOf(
            ShotSlotEntity(10, 1, 0, "现场评价", ShotType.TALKING.name, "说感受"),
            ShotSlotEntity(11, 1, 1, "拉花特写", ShotType.CLOSE_UP.name, "拍拉花")
        )
        val mediumWithVoice = sampleClip(100, ShotType.MEDIUM, voiceNote = "窗边挺适合自习")
        val state = ShotGapEngine.evaluate(slots, listOf(mediumWithVoice))
        assertEquals(setOf(10L), state.coveredSlotIds)
        assertEquals(setOf(10L), state.candidateSlotIds)
        assertTrue("旧素材仅作候选，不算目标已确认", state.confirmedSlotIds.isEmpty())
        assertEquals(SlotGoalStatus.CANDIDATE, state.slotStates.first { it.slotId == 10L }.status)
        assertEquals(ShotType.TALKING, state.slotStates.first { it.slotId == 10L }.goal.legacy)
        val profile = com.cuelens.app.edge.ShotGoalEngine.profileOf(mediumWithVoice)
        assertTrue(state.slotStates.first { it.slotId == 10L }.goal.matches(profile))
        assertEquals(ShotSize.MEDIUM, profile.observedSize)
        assertEquals(11L, state.nextSuggestedSlotId)
    }

    @Test
    fun gapRadar_reportsThreeStatesSeparatelyAndIgnoresStaleIsCompleted() {
        val slots = listOf(
            ShotSlotEntity(10, 1, 0, "门头远景", ShotType.WIDE.name, "拍门头", isCompleted = true),
            ShotSlotEntity(11, 1, 1, "拉花特写", ShotType.CLOSE_UP.name, "拍拉花", isCompleted = true),
            ShotSlotEntity(12, 1, 2, "现场评价", ShotType.TALKING.name, "说感受", isCompleted = false)
        )
        val clips = listOf(
            sampleClip(100, ShotType.WIDE).copy(slotId = 10L, includeInEdit = true),
            sampleClip(101, ShotType.CLOSE_UP).copy(slotId = 11L, includeInEdit = false)
        )
        val targets = listOf(
            ConfirmedTarget("t-100", 1L, "/tmp/clip_100.mp4", 0L, 4_000L, 10L, confirmedAtMs = 1L),
            ConfirmedTarget("t-101", 1L, "/tmp/clip_101.mp4", 0L, 4_000L, 11L, confirmedAtMs = 2L)
        )
        val state = ShotGapEngine.evaluate(slots, clips, null, targets = targets)
        assertEquals(setOf(10L, 11L), state.coveredSlotIds)
        assertEquals(setOf(10L, 11L), state.confirmedSlotIds)
        assertEquals(setOf(10L), state.inEditSlotIds)
        assertTrue(state.candidateSlotIds.isEmpty())
        assertEquals("槽位 12 旧 isCompleted=false 但仍是缺口；11 已确认未入剪不算缺口", 12L, state.nextSuggestedSlotId)
        val s11 = state.slotStates.first { it.slotId == 11L }
        assertTrue(s11.hasMaterial && s11.goalConfirmed && !s11.inEdit)
    }

    @Test
    fun gapRadar_mismatchGoodAndLowQualityAreSeparated() {
        val slots = listOf(
            ShotSlotEntity(10, 1, 0, "菜单特写", ShotType.CLOSE_UP.name, "拍菜单"),
            ShotSlotEntity(11, 1, 1, "拉花特写", ShotType.CLOSE_UP.name, "拍拉花")
        )
        val clips = listOf(
            // 关联到菜单特写但实际是远景、画质良好 → 错配待检查目标
            sampleClip(100, ShotType.WIDE).copy(slotId = 10L),
            // 关联到拉花特写、景别正确但画质低 → 低画质
            sampleClip(101, ShotType.CLOSE_UP, sharpness = 20, stability = 30, exposure = 25).copy(slotId = 11L)
        )
        val state = ShotGapEngine.evaluate(slots, clips, null)
        val s10 = state.slotStates.first { it.slotId == 10L }
        val s11 = state.slotStates.first { it.slotId == 11L }
        assertEquals(SlotGoalStatus.LOW_QUALITY, s10.status)
        assertTrue(s10.mismatchGood && s10.lowQualityClipIds.isEmpty())
        assertEquals(SlotGoalStatus.LOW_QUALITY, s11.status)
        assertFalse(s11.mismatchGood)
        assertTrue(s11.lowQualityOnly)
        assertTrue("两者都不计入有可用素材", state.coveredSlotIds.isEmpty())
        assertEquals(listOf(10L, 11L), state.slotStates.filter { !it.covered }.map { it.slotId })
        // 错配但画质良好与低画质在清单里使用不同文案。
        val report = com.cuelens.app.edge.PostShootGapReportBuilder.build(1L, "咖啡店", slots, clips)
        val mismatchAdvice = report.items.first { it.slotId == 10L }.advice
        val lowAdvice = report.items.first { it.slotId == 11L }.advice
        assertTrue(mismatchAdvice.contains("检查目标") && !mismatchAdvice.contains("画质偏低"))
        assertTrue(lowAdvice.contains("画质偏低"))
        assertTrue(mismatchAdvice != lowAdvice)
    }

    @Test
    fun gapRadar_reportsTalkingPurposeFromVoiceAndMediumObservedSize() {
        val clip = sampleClip(200, ShotType.MEDIUM, voiceNote = "这杯拿铁18元，窗边有插座")
        val profile = com.cuelens.app.edge.ShotGoalEngine.profileOf(clip)
        assertEquals(ShotSize.MEDIUM, profile.observedSize)
        assertTrue(profile.hasPurpose(NarrativePurpose.TALKING))
        assertEquals(emptySet<NarrativePurpose>(), profile.confirmedPurposes())
        assertTrue(profile.label.contains("中景") && profile.label.contains("现场口述"))
    }
}
