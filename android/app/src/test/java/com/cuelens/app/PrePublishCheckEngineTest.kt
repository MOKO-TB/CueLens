package com.cuelens.app

import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.FactCheckEntity
import com.cuelens.app.data.ProjectEntity
import com.cuelens.app.data.SubtitleCueEntity
import com.cuelens.app.edge.ManualRedactionCodec
import com.cuelens.app.model.ExportAspectRatio
import com.cuelens.app.model.ManualRedactionRegion
import com.cuelens.app.model.RedactionSource
import com.cuelens.app.model.SharingScope
import com.cuelens.app.prepublish.PrePublishAction
import com.cuelens.app.prepublish.PrePublishCheckEngine
import com.cuelens.app.prepublish.PrePublishCheckFormatter
import com.cuelens.app.prepublish.PrePublishCheckInput
import com.cuelens.app.prepublish.PrePublishCheckReport
import com.cuelens.app.prepublish.PrePublishPlatform
import com.cuelens.app.prepublish.PrePublishStatus
import com.cuelens.app.receipt.LinkedExportInfo
import com.cuelens.app.receipt.Mp4MetadataEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.TimeZone

/**
 * 「发布前合规总检」纯 Kotlin 规则引擎（[PrePublishCheckEngine]）与报告文本化（[PrePublishCheckFormatter]）
 * 的 JVM 单元测试：覆盖各规则命中 / 未命中 / 空项目、总体结论聚合与 TXT / Markdown 导出口径。
 */
class PrePublishCheckEngineTest {

    private val utc: TimeZone = TimeZone.getTimeZone("UTC")
    private val generatedAt: Long = 1_766_000_000_000L

    // ---------------------------------------------------------------------
    // 测试数据构造
    // ---------------------------------------------------------------------

    private fun project(
        scope: SharingScope = SharingScope.PUBLIC,
        isDemo: Boolean = false,
        blur: Boolean = true,
        bgm: String = "CAFE_LOFI",
        customBgmPath: String = "",
        customBgmName: String = "",
        aspect: ExportAspectRatio = ExportAspectRatio.PORTRAIT_9_16,
        title: String = "测试随拍"
    ): ProjectEntity = ProjectEntity(
        id = 1L,
        title = title,
        templateName = "FOOD_EXPLORE",
        userIntent = "记录探店",
        sharingScope = scope.name,
        isDemoData = isDemo,
        blurPasserbyFaces = blur,
        bgmTrack = bgm,
        customBgmPath = customBgmPath,
        customBgmName = customBgmName,
        aspectRatio = aspect.name
    )

    private fun clip(
        id: Long,
        order: Int = id.toInt(),
        include: Boolean = true,
        durationMs: Long = 4_000L,
        trimStart: Long = 0L,
        trimEnd: Long = 0L,
        speed: Float = 1f,
        mediaSourceType: String = "CAMERA_VIDEO",
        isAiStylized: Boolean = false,
        subtitleEn: String = "",
        voiceoverText: String = "",
        redactJson: String = "",
        scanJson: String = "{\"scannedAt\":1}",
        engineTag: String = "TEST"
    ): ClipEntity = ClipEntity(
        id = id,
        projectId = 1L,
        filePath = "/tmp/cuelens_prepub_test_$id.mp4",
        durationMs = durationMs,
        shotType = "MEDIUM",
        sharpnessScore = 88,
        exposureScore = 86,
        stabilityScore = 90,
        engineTag = engineTag,
        timelineOrder = order,
        includeInEdit = include,
        selectionReason = "待叙事编排",
        subtitleEn = subtitleEn,
        voiceoverText = voiceoverText,
        trimStartMs = trimStart,
        trimEndMs = trimEnd,
        speed = speed,
        mediaSourceType = mediaSourceType,
        isAiStylized = isAiStylized,
        manualRedactRegionsJson = redactJson,
        sensitiveScanJson = scanJson
    )

    private fun fact(
        label: String = "店名",
        value: String = "示例小店",
        verified: Boolean = false,
        conflictState: String = "NONE",
        sourceClipId: Long? = 1L
    ): FactCheckEntity = FactCheckEntity(
        projectId = 1L,
        category = "PLACE",
        label = label,
        valueText = value,
        verified = verified,
        conflictState = conflictState,
        sourceClipId = sourceClipId
    )

    private fun cue(clipId: Long, startMs: Long, endMs: Long, textZh: String = "字幕"): SubtitleCueEntity =
        SubtitleCueEntity(projectId = 1L, clipId = clipId, startMs = startMs, endMs = endMs, textZh = textZh)

    private fun region(source: RedactionSource): ManualRedactionRegion = ManualRedactionRegion(
        id = "r_${source.name}",
        leftNorm = 0.1f,
        topNorm = 0.1f,
        rightNorm = 0.4f,
        bottomNorm = 0.4f,
        source = source
    )

    private fun input(
        project: ProjectEntity? = project(),
        clips: List<ClipEntity> = listOf(clip(1L)),
        facts: List<FactCheckEntity> = emptyList(),
        cues: List<SubtitleCueEntity> = emptyList(),
        aiDisclosure: Boolean = true,
        sensitiveEnabled: Boolean = true,
        platform: PrePublishPlatform = PrePublishPlatform.GENERAL,
        exportedPath: String? = null,
        linked: LinkedExportInfo? = null,
        crossClip: List<String> = emptyList()
    ): PrePublishCheckInput = PrePublishCheckInput(
        project = project,
        clips = clips,
        facts = facts,
        cues = cues,
        aiDisclosureEnabled = aiDisclosure,
        sensitiveRedactionEnabled = sensitiveEnabled,
        platform = platform,
        exportedVideoPath = exportedPath,
        linkedExport = linked,
        crossClipConflicts = crossClip,
        generatedAtMs = generatedAt
    )

    private fun report(input: PrePublishCheckInput): PrePublishCheckReport = PrePublishCheckEngine.evaluate(input)

    private fun item(report: PrePublishCheckReport, id: String) =
        report.items.first { it.id == id }

    // ---------------------------------------------------------------------
    // 空项目 / 空时间轴
    // ---------------------------------------------------------------------

    @Test
    fun `empty project has no fail and only timeline warns`() {
        val r = report(input(project = null, clips = emptyList()))
        assertEquals(0, r.failCount)
        assertEquals(PrePublishStatus.WARN, item(r, PrePublishCheckEngine.RULE_TIMELINE).status)
        // 其余规则在空项目下均为通过
        r.items.filter { it.id != PrePublishCheckEngine.RULE_TIMELINE }
            .forEach { assertEquals("rule ${it.id} should pass on empty project", PrePublishStatus.PASS, it.status) }
        assertEquals(0, r.includedClipCount)
        assertEquals(0L, r.totalDurationMs)
    }

    @Test
    fun `empty timeline with project warns timeline and passes redaction`() {
        val r = report(input(clips = emptyList()))
        assertEquals(PrePublishStatus.WARN, item(r, PrePublishCheckEngine.RULE_TIMELINE).status)
        assertEquals(PrePublishStatus.PASS, item(r, PrePublishCheckEngine.RULE_REDACTION).status)
        assertEquals(PrePublishAction.TIMELINE, item(r, PrePublishCheckEngine.RULE_TIMELINE).action)
    }

    @Test
    fun `all excluded clips treated as empty timeline`() {
        val r = report(input(clips = listOf(clip(1L, include = false))))
        assertEquals(PrePublishStatus.WARN, item(r, PrePublishCheckEngine.RULE_TIMELINE).status)
        assertEquals(0, r.includedClipCount)
    }

    // ---------------------------------------------------------------------
    // 事实核对与冲突裁决
    // ---------------------------------------------------------------------

    @Test
    fun `no facts passes`() {
        val r = report(input(facts = emptyList()))
        assertEquals(PrePublishStatus.PASS, item(r, PrePublishCheckEngine.RULE_FACTS).status)
    }

    @Test
    fun `all verified facts pass`() {
        val r = report(input(facts = listOf(fact(verified = true), fact(label = "价格", value = "30", verified = true))))
        assertEquals(PrePublishStatus.PASS, item(r, PrePublishCheckEngine.RULE_FACTS).status)
    }

    @Test
    fun `unverified plain fact warns`() {
        val r = report(input(facts = listOf(fact(verified = false))))
        val it = item(r, PrePublishCheckEngine.RULE_FACTS)
        assertEquals(PrePublishStatus.WARN, it.status)
        assertEquals(PrePublishAction.FACT_CHECK, it.action)
    }

    @Test
    fun `pending conflict under public fails`() {
        val r = report(input(project = project(scope = SharingScope.PUBLIC), facts = listOf(fact(conflictState = "PENDING"))))
        val it = item(r, PrePublishCheckEngine.RULE_FACTS)
        assertEquals(PrePublishStatus.FAIL, it.status)
        assertEquals(PrePublishAction.FACT_CHECK, it.action)
        assertEquals(PrePublishStatus.FAIL, r.overall)
    }

    @Test
    fun `pending conflict under private warns not fails`() {
        val r = report(input(project = project(scope = SharingScope.PRIVATE), facts = listOf(fact(conflictState = "PENDING"))))
        assertEquals(PrePublishStatus.WARN, item(r, PrePublishCheckEngine.RULE_FACTS).status)
    }

    @Test
    fun `undetermined conflict does not block`() {
        val r = report(input(facts = listOf(fact(conflictState = "UNDETERMINED", verified = false))))
        // 无法判断不阻塞导出（needsReview=false），且无其它待核对 → 通过
        assertEquals(PrePublishStatus.PASS, item(r, PrePublishCheckEngine.RULE_FACTS).status)
    }

    @Test
    fun `adopted conflict verified passes`() {
        val r = report(input(facts = listOf(fact(conflictState = "ADOPTED_VOICE", verified = true))))
        assertEquals(PrePublishStatus.PASS, item(r, PrePublishCheckEngine.RULE_FACTS).status)
    }

    // ---------------------------------------------------------------------
    // 跨片段一致性（预留）
    // ---------------------------------------------------------------------

    @Test
    fun `cross clip empty passes`() {
        val r = report(input(crossClip = emptyList()))
        assertEquals(PrePublishStatus.PASS, item(r, PrePublishCheckEngine.RULE_CROSS_CLIP).status)
    }

    @Test
    fun `cross clip conflicts warn`() {
        val r = report(input(crossClip = listOf("片段1与片段3价格不一致")))
        val it = item(r, PrePublishCheckEngine.RULE_CROSS_CLIP)
        assertEquals(PrePublishStatus.WARN, it.status)
        assertEquals(1, it.details.size)
    }

    // ---------------------------------------------------------------------
    // AI 辅助声明
    // ---------------------------------------------------------------------

    @Test
    fun `ai adaptation with disclosure on passes`() {
        val r = report(input(clips = listOf(clip(1L, voiceoverText = "AI 旁白")), aiDisclosure = true))
        assertEquals(PrePublishStatus.PASS, item(r, PrePublishCheckEngine.RULE_AI).status)
    }

    @Test
    fun `ai adaptation with disclosure off under public fails`() {
        val r = report(input(project = project(scope = SharingScope.PUBLIC), clips = listOf(clip(1L, voiceoverText = "AI 旁白")), aiDisclosure = false))
        val it = item(r, PrePublishCheckEngine.RULE_AI)
        assertEquals(PrePublishStatus.FAIL, it.status)
        assertEquals(PrePublishAction.AI_DISCLOSURE, it.action)
    }

    @Test
    fun `ai adaptation with disclosure off under private warns`() {
        val r = report(input(project = project(scope = SharingScope.PRIVATE), clips = listOf(clip(1L, voiceoverText = "AI 旁白")), aiDisclosure = false))
        assertEquals(PrePublishStatus.WARN, item(r, PrePublishCheckEngine.RULE_AI).status)
    }

    @Test
    fun `no ai adaptation passes regardless of disclosure`() {
        val rOn = report(input(clips = listOf(clip(1L)), aiDisclosure = true))
        val rOff = report(input(clips = listOf(clip(1L)), aiDisclosure = false))
        assertEquals(PrePublishStatus.PASS, item(rOn, PrePublishCheckEngine.RULE_AI).status)
        assertEquals(PrePublishStatus.PASS, item(rOff, PrePublishCheckEngine.RULE_AI).status)
    }

    @Test
    fun `stylized clip counts as ai adaptation`() {
        val r = report(input(clips = listOf(clip(1L, isAiStylized = true)), aiDisclosure = false, project = project(scope = SharingScope.PRIVATE)))
        assertEquals(PrePublishStatus.WARN, item(r, PrePublishCheckEngine.RULE_AI).status)
    }

    // ---------------------------------------------------------------------
    // 脱敏策略
    // ---------------------------------------------------------------------

    @Test
    fun `redaction public blur on scanned passes`() {
        val r = report(input(project = project(scope = SharingScope.PUBLIC, blur = true)))
        assertEquals(PrePublishStatus.PASS, item(r, PrePublishCheckEngine.RULE_REDACTION).status)
    }

    @Test
    fun `redaction public blur off warns`() {
        val r = report(input(project = project(scope = SharingScope.PUBLIC, blur = false)))
        val it = item(r, PrePublishCheckEngine.RULE_REDACTION)
        assertEquals(PrePublishStatus.WARN, it.status)
        assertEquals(PrePublishAction.REDACTION, it.action)
    }

    @Test
    fun `redaction private blur off passes`() {
        val r = report(input(project = project(scope = SharingScope.PRIVATE, blur = false)))
        assertEquals(PrePublishStatus.PASS, item(r, PrePublishCheckEngine.RULE_REDACTION).status)
    }

    @Test
    fun `sensitive auto boxes disabled warns`() {
        val json = ManualRedactionCodec.encode(listOf(region(RedactionSource.SENSITIVE_AUTO)))
        val r = report(input(clips = listOf(clip(1L, redactJson = json)), sensitiveEnabled = false))
        val it = item(r, PrePublishCheckEngine.RULE_REDACTION)
        assertEquals(PrePublishStatus.WARN, it.status)
        assertTrue(it.details.any { d -> d.contains("总开关关闭") })
    }

    @Test
    fun `sensitive auto boxes enabled passes`() {
        val json = ManualRedactionCodec.encode(listOf(region(RedactionSource.SENSITIVE_AUTO)))
        val r = report(input(clips = listOf(clip(1L, redactJson = json)), sensitiveEnabled = true))
        assertEquals(PrePublishStatus.PASS, item(r, PrePublishCheckEngine.RULE_REDACTION).status)
    }

    @Test
    fun `unscanned clip under public warns`() {
        val r = report(input(clips = listOf(clip(1L, scanJson = ""))))
        val it = item(r, PrePublishCheckEngine.RULE_REDACTION)
        assertEquals(PrePublishStatus.WARN, it.status)
        assertTrue(it.details.any { d -> d.contains("尚未扫描") })
    }

    @Test
    fun `redaction box counts reported`() {
        val json = ManualRedactionCodec.encode(
            listOf(region(RedactionSource.MANUAL), region(RedactionSource.TEMPLATE), region(RedactionSource.SENSITIVE_AUTO))
        )
        val r = report(input(clips = listOf(clip(1L, redactJson = json))))
        val reason = item(r, PrePublishCheckEngine.RULE_REDACTION).reason
        assertTrue(reason.contains("手动 1"))
        assertTrue(reason.contains("模板 1"))
        assertTrue(reason.contains("敏感自动 1"))
    }

    // ---------------------------------------------------------------------
    // 演示数据标识
    // ---------------------------------------------------------------------

    @Test
    fun `non demo passes`() {
        val r = report(input(project = project(isDemo = false)))
        assertEquals(PrePublishStatus.PASS, item(r, PrePublishCheckEngine.RULE_DEMO).status)
    }

    @Test
    fun `demo under public warns`() {
        val r = report(input(project = project(isDemo = true, scope = SharingScope.PUBLIC)))
        assertEquals(PrePublishStatus.WARN, item(r, PrePublishCheckEngine.RULE_DEMO).status)
        assertTrue(r.isDemoData)
    }

    @Test
    fun `demo under private passes`() {
        val r = report(input(project = project(isDemo = true, scope = SharingScope.PRIVATE)))
        assertEquals(PrePublishStatus.PASS, item(r, PrePublishCheckEngine.RULE_DEMO).status)
    }

    // ---------------------------------------------------------------------
    // 字幕时间轴
    // ---------------------------------------------------------------------

    @Test
    fun `no cues passes`() {
        val r = report(input(cues = emptyList()))
        assertEquals(PrePublishStatus.PASS, item(r, PrePublishCheckEngine.RULE_SUBTITLE).status)
    }

    @Test
    fun `valid cues pass`() {
        val r = report(input(cues = listOf(cue(1L, 0L, 1500L), cue(1L, 1500L, 3000L))))
        assertEquals(PrePublishStatus.PASS, item(r, PrePublishCheckEngine.RULE_SUBTITLE).status)
    }

    @Test
    fun `out of bounds cue warns`() {
        val r = report(input(clips = listOf(clip(1L, durationMs = 4000L)), cues = listOf(cue(1L, 0L, 5000L))))
        val it = item(r, PrePublishCheckEngine.RULE_SUBTITLE)
        assertEquals(PrePublishStatus.WARN, it.status)
        assertEquals(PrePublishAction.SUBTITLE, it.action)
        assertEquals(1L, it.actionClipId)
    }

    @Test
    fun `inverted cue warns`() {
        val r = report(input(cues = listOf(cue(1L, 2000L, 1000L))))
        assertEquals(PrePublishStatus.WARN, item(r, PrePublishCheckEngine.RULE_SUBTITLE).status)
    }

    @Test
    fun `overlapping cues warn`() {
        val r = report(input(cues = listOf(cue(1L, 0L, 2000L), cue(1L, 1500L, 3000L))))
        val it = item(r, PrePublishCheckEngine.RULE_SUBTITLE)
        assertEquals(PrePublishStatus.WARN, it.status)
        assertTrue(it.reason.contains("重叠"))
    }

    @Test
    fun `cues on excluded clip ignored`() {
        val r = report(input(clips = listOf(clip(1L, include = false), clip(2L)), cues = listOf(cue(1L, 0L, 99999L))))
        assertEquals(PrePublishStatus.PASS, item(r, PrePublishCheckEngine.RULE_SUBTITLE).status)
    }

    // ---------------------------------------------------------------------
    // 时间轴异常
    // ---------------------------------------------------------------------

    @Test
    fun `valid timeline passes`() {
        val r = report(input(clips = listOf(clip(1L, durationMs = 4000L, trimEnd = 4000L))))
        assertEquals(PrePublishStatus.PASS, item(r, PrePublishCheckEngine.RULE_TIMELINE).status)
        assertTrue(r.totalDurationMs > 0L)
    }

    @Test
    fun `inverted trim warns`() {
        val r = report(input(clips = listOf(clip(1L, trimStart = 3000L, trimEnd = 1000L))))
        assertEquals(PrePublishStatus.WARN, item(r, PrePublishCheckEngine.RULE_TIMELINE).status)
    }

    @Test
    fun `trim end beyond duration warns`() {
        val r = report(input(clips = listOf(clip(1L, durationMs = 4000L, trimEnd = 9000L))))
        assertEquals(PrePublishStatus.WARN, item(r, PrePublishCheckEngine.RULE_TIMELINE).status)
    }

    @Test
    fun `speed out of range warns`() {
        val r = report(input(clips = listOf(clip(1L, speed = 5f))))
        assertEquals(PrePublishStatus.WARN, item(r, PrePublishCheckEngine.RULE_TIMELINE).status)
    }

    // ---------------------------------------------------------------------
    // 配乐与素材来源 / 版权
    // ---------------------------------------------------------------------

    @Test
    fun `builtin bgm camera only passes`() {
        val r = report(input(project = project(bgm = "CAFE_LOFI")))
        assertEquals(PrePublishStatus.PASS, item(r, PrePublishCheckEngine.RULE_RIGHTS).status)
    }

    @Test
    fun `no bgm passes`() {
        val r = report(input(project = project(bgm = "NONE")))
        val it = item(r, PrePublishCheckEngine.RULE_RIGHTS)
        assertEquals(PrePublishStatus.PASS, it.status)
        assertTrue(it.reason.contains("无配乐"))
    }

    @Test
    fun `custom bgm warns`() {
        val r = report(input(project = project(customBgmPath = "/tmp/bgm.mp3", customBgmName = "外部歌曲")))
        val it = item(r, PrePublishCheckEngine.RULE_RIGHTS)
        assertEquals(PrePublishStatus.WARN, it.status)
        assertEquals(PrePublishAction.BGM, it.action)
        assertTrue(it.reason.contains("外部导入配乐"))
    }

    @Test
    fun `imported material warns`() {
        val r = report(input(clips = listOf(clip(1L, mediaSourceType = "GALLERY_VIDEO"))))
        val it = item(r, PrePublishCheckEngine.RULE_RIGHTS)
        assertEquals(PrePublishStatus.WARN, it.status)
        assertTrue(it.details.any { d -> d.contains("相册导入") })
    }

    // ---------------------------------------------------------------------
    // 创作回执与 MP4 元数据
    // ---------------------------------------------------------------------

    @Test
    fun `not exported passes`() {
        val r = report(input(exportedPath = null))
        assertEquals(PrePublishStatus.PASS, item(r, PrePublishCheckEngine.RULE_RECEIPT).status)
    }

    @Test
    fun `exported with linked receipt passes`() {
        val linked = LinkedExportInfo(
            receiptNo = "CL-TEST-001",
            issuedAtMs = generatedAt,
            metadataEntries = listOf(Mp4MetadataEntry("key", "value"))
        )
        val r = report(input(exportedPath = "/tmp/out.mp4", linked = linked))
        val it = item(r, PrePublishCheckEngine.RULE_RECEIPT)
        assertEquals(PrePublishStatus.PASS, it.status)
        assertTrue(it.reason.contains("CL-TEST-001"))
    }

    @Test
    fun `exported without linked receipt warns`() {
        val r = report(input(exportedPath = "/tmp/out.mp4", linked = null))
        val it = item(r, PrePublishCheckEngine.RULE_RECEIPT)
        assertEquals(PrePublishStatus.WARN, it.status)
        assertEquals(PrePublishAction.RECEIPT, it.action)
    }

    // ---------------------------------------------------------------------
    // 画幅 / 时长 / 平台规范（仅提示）
    // ---------------------------------------------------------------------

    @Test
    fun `general platform passes`() {
        val r = report(input(platform = PrePublishPlatform.GENERAL))
        assertEquals(PrePublishStatus.PASS, item(r, PrePublishCheckEngine.RULE_PLATFORM).status)
    }

    @Test
    fun `xiaohongshu matching aspect passes`() {
        val r = report(input(project = project(aspect = ExportAspectRatio.SOCIAL_3_4), platform = PrePublishPlatform.XIAOHONGSHU))
        assertEquals(PrePublishStatus.PASS, item(r, PrePublishCheckEngine.RULE_PLATFORM).status)
    }

    @Test
    fun `xiaohongshu mismatched aspect warns not fails`() {
        val r = report(input(project = project(aspect = ExportAspectRatio.LANDSCAPE_16_9), platform = PrePublishPlatform.XIAOHONGSHU))
        val it = item(r, PrePublishCheckEngine.RULE_PLATFORM)
        assertEquals(PrePublishStatus.WARN, it.status)
        assertEquals(PrePublishAction.ASPECT, it.action)
    }

    @Test
    fun `xiaohongshu original aspect warns`() {
        val r = report(input(project = project(aspect = ExportAspectRatio.ORIGINAL), platform = PrePublishPlatform.XIAOHONGSHU))
        assertEquals(PrePublishStatus.WARN, item(r, PrePublishCheckEngine.RULE_PLATFORM).status)
    }

    @Test
    fun `xiaohongshu long duration warns`() {
        // 单段 400s（> 300s 建议上限）
        val r = report(input(clips = listOf(clip(1L, durationMs = 400_000L, trimEnd = 400_000L)), platform = PrePublishPlatform.XIAOHONGSHU))
        val it = item(r, PrePublishCheckEngine.RULE_PLATFORM)
        assertEquals(PrePublishStatus.WARN, it.status)
        assertTrue(it.details.any { d -> d.contains("超过") })
    }

    @Test
    fun `bilibili landscape passes`() {
        val r = report(input(project = project(aspect = ExportAspectRatio.LANDSCAPE_16_9), platform = PrePublishPlatform.BILIBILI))
        assertEquals(PrePublishStatus.PASS, item(r, PrePublishCheckEngine.RULE_PLATFORM).status)
    }

    @Test
    fun `douyin portrait passes`() {
        val r = report(input(project = project(aspect = ExportAspectRatio.PORTRAIT_9_16), platform = PrePublishPlatform.DOUYIN))
        assertEquals(PrePublishStatus.PASS, item(r, PrePublishCheckEngine.RULE_PLATFORM).status)
    }

    @Test
    fun `platform rule never fails`() {
        // 即便所有平台都不匹配，平台项也只给提醒，绝不阻断
        PrePublishPlatform.entries.forEach { p ->
            val r = report(input(project = project(aspect = ExportAspectRatio.SQUARE_1_1), platform = p))
            assertFalse("platform $p should never FAIL", item(r, PrePublishCheckEngine.RULE_PLATFORM).status == PrePublishStatus.FAIL)
        }
    }

    // ---------------------------------------------------------------------
    // 报告聚合
    // ---------------------------------------------------------------------

    @Test
    fun `report has all twelve rules`() {
        val r = report(input())
        // 任务卡 07 新增「换画面（原声不断）」、任务卡 08 新增「剪辑后原意检查」；其余 10 项保持既有顺序与口径
        assertEquals(12, r.items.size)
        val ids = r.items.map { it.id }.toSet()
        assertTrue(ids.containsAll(listOf(
            PrePublishCheckEngine.RULE_FACTS, PrePublishCheckEngine.RULE_CROSS_CLIP,
            PrePublishCheckEngine.RULE_AI, PrePublishCheckEngine.RULE_REDACTION,
            PrePublishCheckEngine.RULE_DEMO, PrePublishCheckEngine.RULE_SUBTITLE,
            PrePublishCheckEngine.RULE_TIMELINE, PrePublishCheckEngine.RULE_PICTURE_REPLACEMENT,
            PrePublishCheckEngine.RULE_RIGHTS, PrePublishCheckEngine.RULE_RECEIPT,
            PrePublishCheckEngine.RULE_PLATFORM, PrePublishCheckEngine.RULE_MEANING
        )))
        // 新增项排在既有 11 项之后；未传原意报告时按「暂无可核对文本」通过，不改变任何门禁
        assertEquals(PrePublishCheckEngine.RULE_MEANING, r.items.last().id)
        assertEquals(PrePublishStatus.PASS, r.items.last().status)
    }

    @Test
    fun `overall reflects worst item`() {
        val clean = report(input(facts = listOf(fact(verified = true))))
        assertEquals(PrePublishStatus.PASS, clean.overall)
        val withFail = report(input(facts = listOf(fact(conflictState = "PENDING"))))
        assertEquals(PrePublishStatus.FAIL, withFail.overall)
        assertEquals(1, withFail.failCount)
    }

    @Test
    fun `clean project headline passes`() {
        val r = report(input(facts = listOf(fact(verified = true))))
        assertEquals(PrePublishStatus.PASS, r.overall)
        assertTrue(r.headline.contains("全部"))
        assertEquals(r.items.size, r.passCount)
    }

    // ---------------------------------------------------------------------
    // 报告文本化（TXT / Markdown）
    // ---------------------------------------------------------------------

    @Test
    fun `plain text contains titles statuses and disclaimer`() {
        val r = report(input(facts = listOf(fact(conflictState = "PENDING"))))
        val txt = PrePublishCheckFormatter.formatPlainText(r, utc)
        assertTrue(txt.contains("CueLens 发布前合规总检报告"))
        assertTrue(txt.contains("[不通过]"))
        assertTrue(txt.contains("事实核对与冲突裁决"))
        assertTrue(txt.contains(PrePublishCheckReport.ADVISORY_NOTE))
        assertTrue(txt.contains("去核对事实"))
    }

    @Test
    fun `markdown contains badges and disclaimer`() {
        val r = report(input(facts = listOf(fact(conflictState = "PENDING"))))
        val md = PrePublishCheckFormatter.formatMarkdown(r, utc)
        assertTrue(md.contains("# CueLens 发布前合规总检报告"))
        assertTrue(md.contains("❌ 不通过"))
        assertTrue(md.contains("✅ 通过"))
        assertTrue(md.contains(PrePublishCheckReport.ADVISORY_NOTE))
    }

    @Test
    fun `demo note appended in exports`() {
        val r = report(input(project = project(isDemo = true, scope = SharingScope.PRIVATE)))
        val txt = PrePublishCheckFormatter.formatPlainText(r, utc)
        val md = PrePublishCheckFormatter.formatMarkdown(r, utc)
        assertTrue(txt.contains("演示数据"))
        assertTrue(md.contains("演示数据"))
    }

    @Test
    fun `formatter handles empty project report`() {
        val r = report(input(project = null, clips = emptyList()))
        val txt = PrePublishCheckFormatter.formatPlainText(r, utc)
        val md = PrePublishCheckFormatter.formatMarkdown(r, utc)
        assertNotNull(txt)
        assertNotNull(md)
        assertTrue(txt.contains("未命名随拍"))
        assertTrue(md.contains("未命名随拍"))
    }

    @Test
    fun `generated timestamp formatted deterministically in utc`() {
        val label = PrePublishCheckFormatter.formatGeneratedAt(generatedAt, utc)
        assertTrue(label.matches(Regex("\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2}")))
    }
}
