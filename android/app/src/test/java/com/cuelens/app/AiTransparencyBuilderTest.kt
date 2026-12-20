package com.cuelens.app

import com.cuelens.app.cloud.DemoProjectFactory
import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.FactCheckEntity
import com.cuelens.app.data.MotionOverlayEntity
import com.cuelens.app.data.ProjectEntity
import com.cuelens.app.data.SfxEventEntity
import com.cuelens.app.data.SubtitleCueEntity
import com.cuelens.app.data.TelemetryRecordEntity
import com.cuelens.app.model.FrameMetrics
import com.cuelens.app.model.ShotType
import com.cuelens.app.transparency.AiEngineKind
import com.cuelens.app.transparency.AiTransparencyBuilder
import com.cuelens.app.transparency.DataFlowStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AiTransparencyBuilderTest {

    private fun project(
        lastPlanEngine: String = "尚未编排",
        isDemo: Boolean = false,
        bgm: String = "CAFE_LOFI",
        customBgm: String = ""
    ) = ProjectEntity(
        id = 7L,
        title = "周末探店",
        templateName = "FOOD_EXPLORE",
        userIntent = "记录小店体验",
        lastPlanEngine = lastPlanEngine,
        bgmTrack = bgm,
        customBgmPath = customBgm,
        customBgmName = "我的配乐",
        isDemoData = isDemo
    )

    private fun clip(
        id: Long,
        order: Int,
        type: ShotType = ShotType.WIDE,
        reason: String = "待叙事编排",
        engineTag: String = FrameMetrics.ENGINE_INT8_V2,
        included: Boolean = true,
        voiceNote: String = "",
        subtitleDraft: String = "",
        subtitleEn: String = "",
        voiceoverText: String = "",
        voiceoverPath: String = "",
        mediaSourceType: String = "CAMERA_VIDEO",
        isAiStylized: Boolean = false,
        speed: Float = 1f,
        transition: String = "NONE",
        trimStart: Long = 0L,
        trimEnd: Long = 4000L,
        sharpness: Int = 80
    ) = ClipEntity(
        id = id,
        projectId = 7L,
        filePath = "/tmp/private/clips/$id.mp4",
        durationMs = 4000L,
        shotType = type.name,
        sharpnessScore = sharpness,
        exposureScore = 75,
        stabilityScore = 70,
        engineTag = engineTag,
        voiceNote = voiceNote,
        subtitleDraft = subtitleDraft.ifBlank { voiceNote },
        subtitleEn = subtitleEn,
        voiceoverText = voiceoverText,
        voiceoverPath = voiceoverPath,
        timelineOrder = order,
        includeInEdit = included,
        selectionReason = reason,
        trimStartMs = trimStart,
        trimEndMs = trimEnd,
        mediaSourceType = mediaSourceType,
        isAiStylized = isAiStylized,
        speed = speed,
        transitionType = transition
    )

    private fun telemetry(taskType: String, bytes: Long, engine: String = "AI 视觉 Tool-Calling (glm-4v-flash)") =
        TelemetryRecordEntity(
            id = 0L,
            projectId = 7L,
            taskType = taskType,
            engineLabel = engine,
            rawVideoBytes = 10_000L,
            cloudPayloadBytes = bytes,
            edgeLatencyMs = 10L,
            cloudLatencyMs = 100L,
            toolStepsCount = 2
        )

    private fun flow(report: com.cuelens.app.transparency.AiTransparencyReport, kind: String) =
        report.dataFlowItems.first { it.kind == kind }

    @Test
    fun `without cloud key nothing leaves the device and summary says so`() {
        val clips = listOf(
            clip(1L, 0, reason = "[端侧曲线] 截取画质最高光片段 (0.0s~2.6s)"),
            clip(2L, 1, reason = "[端侧曲线] 清晰度/稳定性偏低自动剔除", included = false, sharpness = 20)
        )
        val report = AiTransparencyBuilder.build(
            project = project(),
            clips = clips,
            facts = emptyList(),
            motions = emptyList(),
            sfx = emptyList(),
            cues = emptyList(),
            hasValidKey = false,
            cloudModel = "glm-4v-flash",
            aiDisclosureEnabled = true
        )

        assertFalse(report.anyCloudUpload)
        assertTrue(report.cloudSummary.startsWith("未上传云端"))
        assertTrue(report.cloudSummary.contains("未配置云端 Key"))
        assertEquals("", report.cloudModelLabel)
        assertEquals(DataFlowStatus.NOT_SENT, flow(report, "关键帧拼图条").status)
        assertEquals(DataFlowStatus.NOT_SENT, flow(report, "口述文本与片段元数据").status)
        assertEquals(DataFlowStatus.NOT_SENT, flow(report, "视频音轨（音频回退）").status)
        assertEquals(DataFlowStatus.NOT_SENT, flow(report, "实时取景帧（AI 视觉导演）").status)
        assertEquals(DataFlowStatus.NOT_SENT, flow(report, "原片视频文件").status)
        assertTrue(report.clipItems.all { !it.touchedCloud })
        assertTrue(report.engineSummary.none { it == AiEngineKind.CLOUD_VLM.displayName })
    }

    @Test
    fun `cloud plan engine label infers upload and marks clip as cloud touched`() {
        val clips = listOf(
            clip(1L, 0, reason = "门头交代地点，保留开场"),
            clip(2L, 1, reason = "画面模糊，剪掉", included = false)
        )
        val report = AiTransparencyBuilder.build(
            project = project(lastPlanEngine = "云端 VLM 精剪 (glm-4v-flash)"),
            clips = clips,
            facts = emptyList(),
            motions = emptyList(),
            sfx = emptyList(),
            cues = emptyList(),
            hasValidKey = true,
            cloudModel = "glm-4v-flash",
            aiDisclosureEnabled = true
        )

        assertTrue(report.anyCloudUpload)
        assertTrue(report.cloudSummary.contains("曾有数据上传云端"))
        assertEquals(DataFlowStatus.INFERRED, flow(report, "关键帧拼图条").status)
        assertTrue(flow(report, "关键帧拼图条").evidence.contains("云端 VLM 精剪"))
        assertEquals(DataFlowStatus.NO_RECORD, flow(report, "实时取景帧（AI 视觉导演）").status)
        // 叙事精剪路径不做画面 OCR 抽取（仅 AI 剪辑师路径会调用），因此只能显示无记录
        assertEquals(DataFlowStatus.NO_RECORD, flow(report, "关键帧缩略图（画面 OCR）").status)
        val first = report.clipItems.first { it.clipId == 1L }
        assertTrue(first.touchedCloud)
        assertTrue(first.reasonSource.contains("AI 剪辑师工具调用"))
        assertTrue(first.reasonSource.contains("云端 VLM 精剪"))
        assertTrue(first.engines.contains(AiEngineKind.CLOUD_VLM.displayName))
        assertTrue(first.engines.contains(AiEngineKind.EDGE_INT8_MODEL.displayName))
        assertEquals("glm-4v-flash", report.cloudModelLabel)
    }

    @Test
    fun `telemetry bytes give definitive sent status and failed cloud is reported honestly`() {
        val base = AiTransparencyBuilder.build(
            project = project(lastPlanEngine = "AI 视觉 Tool-Calling (glm-4v-flash)"),
            clips = listOf(clip(1L, 0, reason = "保留开场")),
            facts = emptyList(),
            motions = emptyList(),
            sfx = emptyList(),
            cues = emptyList(),
            telemetry = listOf(
                telemetry(AiTransparencyBuilder.TASK_AI_VISION_AGENT, 80_000L),
                telemetry(AiTransparencyBuilder.TASK_LIVE_DIRECTOR, 4_096L, "AI 视觉导演 (glm-4v-flash)"),
                telemetry(AiTransparencyBuilder.TASK_LIVE_DIRECTOR, 0L, "AI 视觉导演 (glm-4v-flash)"),
                telemetry(AiTransparencyBuilder.TASK_AI_VISION_AGENT, 5_000L).copy(projectId = 99L)
            ),
            hasValidKey = true,
            cloudModel = "glm-4v-flash",
            aiDisclosureEnabled = false
        )
        val sheet = flow(base, "关键帧拼图条")
        assertEquals(DataFlowStatus.SENT, sheet.status)
        assertTrue(sheet.evidence.contains("1 次"))
        assertTrue(sheet.evidence.contains("78.1 KB"))
        val live = flow(base, "实时取景帧（AI 视觉导演）")
        assertEquals(DataFlowStatus.SENT, live.status)
        assertTrue(live.evidence.contains("1 次"))
        assertFalse(base.aiDisclosureEnabled)
        assertTrue(base.aiDisclosureLabel.contains("已关闭"))

        val failed = AiTransparencyBuilder.build(
            project = project(lastPlanEngine = "[云端异常已切本地 · HTTP 500]"),
            clips = listOf(clip(1L, 0, reason = "保留开场")),
            facts = emptyList(),
            motions = emptyList(),
            sfx = emptyList(),
            cues = emptyList(),
            hasValidKey = true,
            cloudModel = "glm-4v-flash",
            aiDisclosureEnabled = true
        )
        assertEquals(DataFlowStatus.FAILED, flow(failed, "关键帧拼图条").status)
        assertTrue(failed.anyCloudUpload)
        assertTrue(failed.cloudSummary.contains("曾有数据上传云端"))
    }

    @Test
    fun `edge offline ASR label means audio stayed on device while transcript text was sent`() {
        val cues = listOf(SubtitleCueEntity(id = 0L, projectId = 7L, clipId = 1L, startMs = 0L, endMs = 1200L, textZh = "好吃", textEn = "Tasty"))
        val report = AiTransparencyBuilder.build(
            project = project(lastPlanEngine = "端侧离线ASR (Paraformer-zh-small INT8) + glm-4v-flash 双语精译"),
            clips = listOf(clip(1L, 0, type = ShotType.TALKING, reason = "保护口述", voiceNote = "好吃")),
            facts = emptyList(),
            motions = emptyList(),
            sfx = emptyList(),
            cues = cues,
            hasValidKey = true,
            cloudModel = "glm-4v-flash",
            aiDisclosureEnabled = true
        )
        assertEquals(DataFlowStatus.NOT_SENT, flow(report, "视频音轨（音频回退）").status)
        assertEquals(DataFlowStatus.INFERRED, flow(report, "端侧听写文本").status)
        assertEquals(DataFlowStatus.INFERRED, flow(report, "关键帧拼图条").status)
        val engines = report.clipItems.first().engines
        assertTrue(engines.contains(AiEngineKind.EDGE_OFFLINE_ASR.displayName))
        assertTrue(engines.contains(AiEngineKind.CLOUD_VLM.displayName))
        assertTrue(report.clipItems.first().adaptations.any { it.contains("中英双语时间轴字幕（1 句）") })
    }

    @Test
    fun `uploaded audio tier labels are reported as audio leaving the device`() {
        val report = AiTransparencyBuilder.build(
            project = project(lastPlanEngine = "Whisper 语音识别 + glm-4v-flash 双语对齐"),
            clips = listOf(clip(1L, 0, reason = "保留开场")),
            facts = emptyList(),
            motions = emptyList(),
            sfx = emptyList(),
            cues = emptyList(),
            hasValidKey = true,
            cloudModel = "glm-4v-flash",
            aiDisclosureEnabled = true
        )
        val audio = flow(report, "视频音轨（音频回退）")
        assertEquals(DataFlowStatus.INFERRED, audio.status)
        assertTrue(audio.evidence.contains("Whisper"))
    }

    @Test
    fun `clip items carry reason source engines adaptations fact status and demo flag`() {
        val clips = listOf(
            clip(
                id = 1L,
                order = 0,
                type = ShotType.TALKING,
                reason = "[节拍卡点] 对齐100BPM高光窗 (0.0s~2.4s)",
                engineTag = FrameMetrics.ENGINE_CV_V1,
                voiceNote = "这家店人均三十",
                subtitleEn = "Average 30 yuan",
                voiceoverText = "旁白文案",
                voiceoverPath = "/tmp/vo.wav",
                isAiStylized = true,
                speed = 1.25f,
                transition = "FADE_BLACK",
                trimStart = 400L,
                trimEnd = 2800L
            ),
            clip(id = 2L, order = 1, reason = "端侧检测画质偏低，建议重拍或手动启用", included = false, sharpness = 20),
            clip(id = 3L, order = 2, reason = "演示数据 · 等待离线编排", engineTag = DemoProjectFactory.DEMO_ENGINE_TAG, mediaSourceType = "PHOTO_MOTION"),
            clip(id = 4L, order = 3, reason = "BGM 600ms 节拍自动对齐", mediaSourceType = "GALLERY_VIDEO")
        )
        val facts = listOf(
            FactCheckEntity(id = 0L, projectId = 7L, category = "PRICE", label = "口述提及价格", valueText = "30元", verified = true, sourceClipId = 1L),
            FactCheckEntity(id = 0L, projectId = 7L, category = "PLACE", label = "招牌", valueText = "某某咖啡", verified = false, sourceClipId = 1L, sourceType = "VISUAL_OCR"),
            FactCheckEntity(id = 0L, projectId = 7L, category = "PLACE", label = "拍摄地点提示", valueText = "地铁口", verified = false, sourceClipId = null)
        )
        val motions = listOf(MotionOverlayEntity(id = 0L, projectId = 7L, clipId = 1L, motionType = "PRICE_BADGE", title = "价格亮点标"))
        val sfx = listOf(SfxEventEntity(id = 0L, projectId = 7L, clipId = 1L, sfxType = "POP"))
        val cues = listOf(SubtitleCueEntity(id = 0L, projectId = 7L, clipId = 1L, startMs = 0L, endMs = 900L, textZh = "好吃", textEn = "Tasty"))

        val report = AiTransparencyBuilder.build(
            project = project(lastPlanEngine = "[端侧高光曲线+节拍引擎]", isDemo = true, bgm = "NONE"),
            clips = clips,
            facts = facts,
            motions = motions,
            sfx = sfx,
            cues = cues,
            hasValidKey = false,
            cloudModel = "",
            aiDisclosureEnabled = true
        )

        assertEquals(4, report.clipItems.size)
        assertEquals(3, report.includedCount)
        assertEquals(1, report.excludedCount)
        val first = report.clipItems.first()
        assertEquals("第 1 段 · 现场口述", first.title)
        assertEquals("入选", first.decisionLabel)
        assertEquals("离线规则编排 · BGM 节拍卡点", first.reasonSource)
        assertTrue(first.engines.contains(AiEngineKind.EDGE_CV_HEURISTIC.displayName))
        assertTrue(first.engines.contains(AiEngineKind.OFFLINE_RULE_ORCHESTRATION.displayName))
        assertFalse(first.touchedCloud)
        assertTrue(first.adaptations.contains("中英双语时间轴字幕（1 句）"))
        assertTrue(first.adaptations.contains("AI 旁白配音（已合成音频）"))
        assertTrue(first.adaptations.contains("AI 风格化定格画面（已标注改编属性）"))
        assertTrue(first.adaptations.contains("矢量动效卡：价格亮点标"))
        assertTrue(first.adaptations.contains("端侧波形合成短音效 ×1"))
        assertTrue(first.adaptations.contains("变速 1.25x"))
        assertTrue(first.adaptations.contains("转场：黑场渐显"))
        assertTrue(first.adaptations.any { it.startsWith("子段裁剪 0.4s–2.8s") })
        assertEquals("事实核对 1/2 已确认（1 条待核对）", first.factCheckLabel)
        assertTrue(first.isDemoData)
        assertEquals("现场实拍", first.materialSource)
        assertTrue(first.qualityLabel.contains("清晰度 80"))

        val second = report.clipItems[1]
        assertEquals("剪掉", second.decisionLabel)
        assertEquals("拍摄时端侧画质检测（启发式 CV）", second.reasonSource)
        assertEquals("无关联事实", second.factCheckLabel)
        assertEquals(listOf("无改编（保留原片）"), second.adaptations)

        val third = report.clipItems[2]
        assertTrue(third.engines.contains(AiEngineKind.DEMO_SYNTHETIC.displayName))
        assertEquals("演示数据（程序生成，非真实拍摄）", third.reasonSource)
        // 演示引擎标签优先于媒体类型：程序生成素材不能冒充照片运镜
        assertEquals("演示素材", third.materialSource)
        assertTrue(third.adaptations.contains("静态照片 Ken Burns 运镜（本地渲染）"))

        val fourth = report.clipItems[3]
        assertEquals("相册导入", fourth.materialSource)
        assertTrue(fourth.reasonSource.contains("端侧节拍工具"))

        assertTrue(report.isDemoData)
        assertTrue(report.materialSourceLabel.contains("现场实拍 2 段"))
        assertTrue(report.materialSourceLabel.contains("相册导入 1 段"))
        assertFalse(report.materialSourceLabel.contains("照片运镜"))
        assertTrue(report.materialSourceLabel.contains("演示素材 1 段"))
        assertTrue(report.factCheckSummary.contains("已确认 1 / 共 3 条"))
        assertTrue(report.factCheckSummary.contains("1 条来自画面识别"))
        assertEquals(DataFlowStatus.SENT, flow(report, "关键帧缩略图（画面 OCR）").status)
        assertTrue(report.aiAdaptationSummary.any { it.contains("AI 风格化定格画面（1 段）") })
        assertTrue(report.aiAdaptationSummary.any { it.contains("矢量动效卡（1 张）") })
    }

    @Test
    fun `custom and builtin bgm sources are described from project fields`() {
        val clips = listOf(clip(1L, 0))
        fun build(project: ProjectEntity) = AiTransparencyBuilder.build(
            project = project,
            clips = clips,
            facts = emptyList(),
            motions = emptyList(),
            sfx = emptyList(),
            cues = emptyList(),
            hasValidKey = false,
            cloudModel = "",
            aiDisclosureEnabled = true
        )
        val custom = build(project(customBgm = "/tmp/bgm.mp3"))
        assertTrue(custom.bgmSourceLabel.contains("外部导入配乐「我的配乐」"))
        val builtin = build(project())
        assertTrue(builtin.bgmSourceLabel.contains("内置原创无版权合成配乐「探店 Lo-Fi」"))
        val none = build(project(bgm = "NONE"))
        assertTrue(none.bgmSourceLabel.contains("未使用背景音乐"))
    }

    @Test
    fun `engine labels from the code base map to the documented kinds`() {
        assertEquals(listOf(AiEngineKind.EDGE_CV_HEURISTIC), AiTransparencyBuilder.classifyEngineLabel(FrameMetrics.ENGINE_CV_V1))
        assertEquals(listOf(AiEngineKind.EDGE_INT8_MODEL), AiTransparencyBuilder.classifyEngineLabel(FrameMetrics.ENGINE_INT8_V2))
        assertEquals(
            listOf(AiEngineKind.LAN_RELAY, AiEngineKind.EDGE_INT8_MODEL),
            AiTransparencyBuilder.classifyEngineLabel("LAN-Relay + ${FrameMetrics.ENGINE_INT8_V2}")
        )
        assertEquals(listOf(AiEngineKind.EDGE_CV_HEURISTIC), AiTransparencyBuilder.classifyEngineLabel("导入视频基线评估"))
        assertEquals(listOf(AiEngineKind.LOCAL_TOOLCHAIN), AiTransparencyBuilder.classifyEngineLabel("Media3-KenBurns"))
        assertEquals(listOf(AiEngineKind.DEMO_SYNTHETIC), AiTransparencyBuilder.classifyEngineLabel(DemoProjectFactory.DEMO_ENGINE_TAG))
        assertEquals(listOf(AiEngineKind.OFFLINE_RULE_ORCHESTRATION), AiTransparencyBuilder.classifyEngineLabel("[端侧高光曲线+节拍引擎]"))
        assertEquals(listOf(AiEngineKind.LOCAL_TOOLCHAIN), AiTransparencyBuilder.classifyEngineLabel("[端侧本地工具链]"))
        assertEquals(listOf(AiEngineKind.CLOUD_VLM), AiTransparencyBuilder.classifyEngineLabel("云端 VLM 精剪 (glm-4v-flash)"))
        assertEquals(
            listOf(AiEngineKind.EDGE_OFFLINE_ASR, AiEngineKind.CLOUD_VLM),
            AiTransparencyBuilder.classifyEngineLabel("端侧离线ASR (Paraformer-zh-small INT8) + glm-4v-flash 双语精译")
        )
        assertEquals(listOf(AiEngineKind.UNLABELED), AiTransparencyBuilder.classifyEngineLabel("尚未编排"))
        assertEquals(listOf(AiEngineKind.UNLABELED), AiTransparencyBuilder.classifyEngineLabel(""))
        assertTrue(AiTransparencyBuilder.isAgentEngineLabel("[端侧本地工具链]"))
        assertTrue(AiTransparencyBuilder.isAgentEngineLabel("AI 视觉看图精剪 (glm-4v-flash)"))
        assertFalse(AiTransparencyBuilder.isAgentEngineLabel("云端 VLM 精剪 (glm-4v-flash)"))
        assertFalse(AiTransparencyBuilder.isAgentEngineLabel("尚未编排"))
    }

    @Test
    fun `plain text and markdown exports mirror the report without leaking file paths`() {
        val clips = listOf(
            clip(1L, 0, reason = "[端侧精剪] 保护真实口述完整 (0.0s~4.0s)", voiceNote = "人均三十"),
            clip(2L, 1, reason = "画面模糊，剪掉", included = false)
        )
        val report = AiTransparencyBuilder.build(
            project = project(lastPlanEngine = "云端 VLM 精剪 (glm-4v-flash)"),
            clips = clips,
            facts = listOf(FactCheckEntity(id = 0L, projectId = 7L, category = "PRICE", label = "口述提及价格", valueText = "30元", verified = false, sourceClipId = 1L)),
            motions = emptyList(),
            sfx = emptyList(),
            cues = emptyList(),
            hasValidKey = true,
            cloudModel = "glm-4v-flash",
            aiDisclosureEnabled = true
        )
        val text = AiTransparencyBuilder.formatPlainText(report, generatedAtMs = 0L)
        val markdown = AiTransparencyBuilder.formatMarkdown(report, generatedAtMs = 0L)

        listOf(text, markdown).forEach { export ->
            assertTrue(export.contains("周末探店"))
            assertTrue(export.contains("云端 VLM 精剪 (glm-4v-flash)"))
            assertTrue(export.contains("第 1 段 · 远景/环境"))
            assertTrue(export.contains("[端侧精剪] 保护真实口述完整 (0.0s~4.0s)"))
            assertTrue(export.contains("画面模糊，剪掉"))
            assertTrue(export.contains("关键帧拼图条"))
            assertTrue(export.contains("已上传（按编排引擎记录）"))
            assertTrue(export.contains("事实核对：已确认 0 / 共 1 条"))
            assertTrue(export.contains("内置原创无版权合成配乐"))
            assertFalse(export.contains("/tmp/private"))
            assertFalse(export.contains(".mp4"))
        }
        assertTrue(text.contains("【CueLens 随拍场记 · AI 决策说明】"))
        assertTrue(text.contains("一、数据离开设备概况"))
        assertTrue(markdown.contains("# CueLens AI 决策说明 · 周末探店"))
        assertTrue(markdown.contains("| 数据类别 | 内容 | 触发条件 | 去向 | 本项目状态 | 依据 |"))
        assertTrue(markdown.contains("## 4. 片段级决策依据（入选 1 / 剪掉 1）"))
        // 时间戳只断言格式（yyyy-MM-dd HH:mm），不依赖运行机器时区
        assertTrue(Regex("""^\d{4}-\d{2}-\d{2} \d{2}:\d{2}$""").matches(AiTransparencyBuilder.formatTimestamp(0L)))
    }
}
