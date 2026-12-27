package com.cuelens.app

import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.FactCheckEntity
import com.cuelens.app.data.ProjectEntity
import com.cuelens.app.diagnosis.CloudAdviceState
import com.cuelens.app.diagnosis.DiagnosisActionKind
import com.cuelens.app.diagnosis.DiagnosisGroup
import com.cuelens.app.diagnosis.DiagnosisSource
import com.cuelens.app.diagnosis.FilmDiagnosisEngine
import com.cuelens.app.diagnosis.FilmDiagnosisInput
import com.cuelens.app.diagnosis.FilmDiagnosisReport
import com.cuelens.app.diagnosis.MediaFileCheck
import com.cuelens.app.meaning.MeaningCheckReport
import com.cuelens.app.meaning.MeaningFinding
import com.cuelens.app.meaning.MeaningIssueKind
import com.cuelens.app.meaning.MeaningRisk
import com.cuelens.app.meaning.MeaningSourceKind
import com.cuelens.app.model.DirectorNote
import com.cuelens.app.model.DirectorNoteCategory
import com.cuelens.app.model.ExportAspectRatio
import com.cuelens.app.model.NoteSeverity
import com.cuelens.app.model.SharingScope
import com.cuelens.app.model.StoryArcReport
import com.cuelens.app.prepublish.PrePublishPlatform
import com.cuelens.app.replace.PictureReplacementAssociation
import com.cuelens.app.replace.ReplacementIssue
import com.cuelens.app.replace.ReplacementIssueCode
import com.cuelens.app.replace.ReplacementStatus
import com.cuelens.app.replace.ResolvedPictureReplacement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * R13 ·「成片诊断」汇总引擎单测：
 * 覆盖无问题、只有建议、缺文件、未扫描、原意变化、多来源重复、未检测、工程切换、修改后刷新，
 * 以及空时间轴、换画面失效重选、规则 / 云端分开标识与稳定 ID。
 */
class FilmDiagnosisEngineTest {

    private val nowMs = 1_766_000_000_000L

    // ---------------------------------------------------------------------
    // 构造工具
    // ---------------------------------------------------------------------

    private fun project(
        id: Long = 1L,
        title: String = "测试随拍",
        scope: SharingScope = SharingScope.PUBLIC,
        blur: Boolean = true,
        aspect: ExportAspectRatio = ExportAspectRatio.PORTRAIT_9_16
    ): ProjectEntity = ProjectEntity(
        id = id,
        title = title,
        templateName = "FOOD_EXPLORE",
        userIntent = "记录探店",
        sharingScope = scope.name,
        isDemoData = false,
        blurPasserbyFaces = blur,
        bgmTrack = "CAFE_LOFI",
        aspectRatio = aspect.name
    )

    private fun clip(
        id: Long,
        projectId: Long = 1L,
        order: Int = id.toInt(),
        include: Boolean = true,
        durationMs: Long = 4_000L,
        trimStart: Long = 0L,
        trimEnd: Long = 0L,
        filePath: String = "/media/clip_$id.mp4",
        scanJson: String = "{\"scannedAt\":1}",
        volumeGain: Float = 1f,
        shotType: String = "MEDIUM",
        isAiStylized: Boolean = false,
        mediaSourceType: String = "CAMERA_VIDEO"
    ): ClipEntity = ClipEntity(
        id = id,
        projectId = projectId,
        filePath = filePath,
        durationMs = durationMs,
        shotType = shotType,
        sharpnessScore = 88,
        exposureScore = 86,
        stabilityScore = 90,
        engineTag = "TEST",
        timelineOrder = order,
        includeInEdit = include,
        trimStartMs = trimStart,
        trimEndMs = trimEnd,
        mediaSourceType = mediaSourceType,
        isAiStylized = isAiStylized,
        volumeGain = volumeGain,
        sensitiveScanJson = scanJson
    )

    private fun fact(
        projectId: Long = 1L,
        label: String = "店名",
        value: String = "示例小店",
        verified: Boolean = false,
        conflictState: String = "NONE",
        sourceClipId: Long? = 1L
    ): FactCheckEntity = FactCheckEntity(
        projectId = projectId,
        category = "PLACE",
        label = label,
        valueText = value,
        verified = verified,
        conflictState = conflictState,
        sourceClipId = sourceClipId
    )

    private fun meaningReport(
        projectId: Long = 1L,
        findings: List<MeaningFinding> = emptyList(),
        evaluated: Int = 1
    ): MeaningCheckReport = MeaningCheckReport(
        projectId = projectId,
        projectTitle = "测试随拍",
        generatedAtMs = nowMs,
        evaluatedUtteranceCount = evaluated,
        findings = findings,
        skippedFindings = emptyList(),
        newSourceRecords = emptyList(),
        staleDecisionCount = 0,
        delegatedPriceChanges = 0,
        lowConfidenceSourceCount = 0
    )

    private fun finding(
        id: String = "f1",
        clipId: Long? = 1L,
        orderIndex: Int = 0,
        risk: MeaningRisk = MeaningRisk.HIGH,
        headline: String = "否定词被去掉，可能说反",
        explanation: String = "原句含「不」，成片句里没有否定词。",
        originalText: String = "这家店不便宜",
        editedText: String = "这家店便宜",
        sourceStartMs: Long? = 500L,
        sourceEndMs: Long? = 1_500L,
        timelineStartMs: Long? = 500L,
        timelineEndMs: Long? = 1_500L,
        reliableLocation: Boolean = true,
        locationNote: String = "按原句句级时间码定位（无逐字时间戳也可工作）。"
    ): MeaningFinding = MeaningFinding(
        findingId = id,
        projectId = 1L,
        utteranceKey = "clip:$clipId:cue:$id",
        clipId = clipId,
        clipOrderIndex = orderIndex,
        sourceKind = MeaningSourceKind.TIMED_CUE,
        sourceStartMs = sourceStartMs,
        sourceEndMs = sourceEndMs,
        originalText = originalText,
        originalLabel = "逐句字幕",
        rawTranscript = originalText,
        editedText = editedText,
        risk = risk,
        kinds = listOf(MeaningIssueKind.NEGATION_DROPPED),
        headline = headline,
        explanation = explanation,
        speechNote = "",
        reliableLocation = reliableLocation,
        locationNote = locationNote,
        timelineGlobalStartMs = timelineStartMs,
        timelineGlobalEndMs = timelineEndMs
    )

    private fun storyArc(vararg notes: DirectorNote): StoryArcReport = StoryArcReport(
        engineLabel = "导演笔记（测试）",
        disclaimer = "离线确定性启发式",
        notes = notes.toList()
    )

    private fun directorNote(
        id: String,
        category: DirectorNoteCategory = DirectorNoteCategory.RHYTHM,
        severity: NoteSeverity = NoteSeverity.MEDIUM,
        title: String = "开场偏长",
        evidence: String = "开场占比 40%",
        suggestion: String = "把开场压缩到 15 秒内",
        targetClipId: Long? = 1L,
        targetClipStartMs: Long? = 0L,
        canReshoot: Boolean = false
    ): DirectorNote = DirectorNote(
        id = id,
        severity = severity,
        category = category,
        title = title,
        evidence = evidence,
        suggestion = suggestion,
        targetClipId = targetClipId,
        targetClipStartMs = targetClipStartMs,
        targetClipLabel = targetClipId?.let { "第 ${it} 段" }.orEmpty(),
        canReshoot = canReshoot
    )

    private fun input(
        project: ProjectEntity? = project(),
        clips: List<ClipEntity> = listOf(clip(1L)),
        facts: List<FactCheckEntity> = emptyList(),
        aiDisclosure: Boolean = true,
        sensitiveEnabled: Boolean = true,
        platform: PrePublishPlatform = PrePublishPlatform.GENERAL,
        meaningReport: MeaningCheckReport? = meaningReport(),
        meaningChecked: Boolean = true,
        storyArcReport: StoryArcReport? = storyArc(),
        mediaFileCheck: MediaFileCheck? = null,
        cloudAdvice: CloudAdviceState = CloudAdviceState(checked = true),
        reframeModeName: String = "AUTO_SUBJECT",
        pictureReplacements: List<ResolvedPictureReplacement> = emptyList()
    ): FilmDiagnosisInput = FilmDiagnosisInput(
        project = project,
        clips = clips,
        facts = facts,
        aiDisclosureEnabled = aiDisclosure,
        sensitiveRedactionEnabled = sensitiveEnabled,
        platform = platform,
        pictureReplacements = pictureReplacements,
        meaningReport = meaningReport,
        meaningChecked = meaningChecked,
        storyArcReport = storyArcReport,
        reframeModeName = reframeModeName,
        mediaFileCheck = mediaFileCheck ?: MediaFileCheck.inspect(clips) { true },
        cloudAdvice = cloudAdvice,
        generatedAtMs = nowMs
    )

    private fun build(input: FilmDiagnosisInput): FilmDiagnosisReport = FilmDiagnosisEngine.build(input)

    private fun FilmDiagnosisReport.item(id: String) = items.firstOrNull { it.id == id }

    // ---------------------------------------------------------------------
    // 1) 无问题：全部已检查且无异常 → 三组皆空，不编造综合分
    // ---------------------------------------------------------------------

    @Test
    fun noIssues_reportsEmptyGroupsAndNoScore() {
        val report = build(input())
        assertTrue(report.items.toString(), report.items.isEmpty())
        assertEquals(0, report.blockingCount)
        assertEquals(0, report.advisoryCount)
        assertEquals(0, report.uncheckedCount)
        assertNull(report.overallGroup)
        assertEquals("已检查项未发现问题", report.headline)
        assertTrue(report.headline.contains("已检查"))
        assertEquals(1L, report.projectId)
        assertEquals("测试随拍", report.projectTitle)
        assertEquals(4_000L, report.totalDurationMs)
        assertEquals(1, report.includedClipCount)
    }

    // ---------------------------------------------------------------------
    // 2) 只有建议：平均音量偏低无法定位到单一片段 → 打开面板并说明原因
    // ---------------------------------------------------------------------

    @Test
    fun onlyAdvisory_lowAverageVolumeOpensPanelWithReason() {
        val report = build(input(clips = listOf(clip(1L, volumeGain = 0.1f))))
        assertEquals(0, report.blockingCount)
        assertEquals(0, report.uncheckedCount)
        assertEquals(1, report.advisoryCount)
        val item = report.item(FilmDiagnosisEngine.KEY_AUDIO_LEVEL)!!
        assertEquals(DiagnosisGroup.ADVISORY, item.group)
        assertEquals("建议", item.severityLabel)
        assertEquals(DiagnosisSource.EXPORT_QA_RULE, item.evidence.single().source)
        assertFalse(item.locationReliable)
        assertNull(item.clipId)
        assertEquals(DiagnosisActionKind.OPEN_BGM, item.action?.kind)
        assertTrue(item.locationNote.contains("无法定位到单一片段"))
        assertTrue(item.locationNote.contains("调色配乐"))
        assertTrue(report.headline.startsWith("未发现阻断项；有 1 条建议"))
    }

    // ---------------------------------------------------------------------
    // 3) 缺文件：启用片段源文件缺失 → 阻断，定位到该片段与时间范围
    // ---------------------------------------------------------------------

    @Test
    fun missingFile_isBlockingAndLocatesClipWithRange() {
        val clips = listOf(
            clip(1L, order = 0),
            clip(2L, order = 1, filePath = "/media/missing_2.mp4"),
            clip(3L, order = 2, include = false, filePath = "/media/missing_excluded_3.mp4")
        )
        val check = MediaFileCheck.inspect(clips) { it != "/media/missing_2.mp4" }
        assertEquals(setOf(2L), check.missingClipIds)
        assertEquals(2, check.checkedClipCount)

        val report = build(input(clips = clips, mediaFileCheck = check))
        assertEquals(1, report.blockingCount)
        assertEquals(0, report.advisoryCount)
        assertEquals(0, report.uncheckedCount)
        val item = report.item(FilmDiagnosisEngine.mediaMissingKey(2L))!!
        assertEquals(DiagnosisGroup.BLOCKING, item.group)
        assertEquals("阻断", item.severityLabel)
        assertEquals(1L, item.projectId)
        assertEquals(2L, item.clipId)
        assertEquals(2, item.clipNumber)
        assertEquals(4_000L, item.timelineStartMs)
        assertEquals(8_000L, item.timelineEndMs)
        assertTrue(item.locationReliable)
        assertEquals(DiagnosisActionKind.LOCATE_CLIP, item.action?.kind)
        assertEquals(2L, item.action?.clipId)
        assertEquals(4_000L, item.action?.timelineGlobalMs)
        assertTrue(item.reason.contains("missing_2.mp4"))
        assertFalse(item.reason.contains("/media/"))
        // 未入剪片段的缺失文件不应出现在成片诊断里
        assertNull(report.item(FilmDiagnosisEngine.mediaMissingKey(3L)))
        assertTrue(report.headline.startsWith("有 1 项会挡住导出"))
    }

    @Test
    fun blankFilePath_isAlsoBlocking() {
        val clips = listOf(clip(1L, filePath = "   "))
        val report = build(input(clips = clips))
        val item = report.item(FilmDiagnosisEngine.mediaMissingKey(1L))!!
        assertEquals(DiagnosisGroup.BLOCKING, item.group)
        assertTrue(item.reason.contains("未记录源文件路径"))
    }

    // ---------------------------------------------------------------------
    // 4) 未扫描：敏感扫描空白 → 未检查组（不是通过），多来源合并
    // ---------------------------------------------------------------------

    @Test
    fun unscannedMedia_isUncheckedAndMergesQaAndPrePublishEvidence() {
        val clips = listOf(clip(1L, scanJson = ""))
        val report = build(input(clips = clips))
        assertEquals(0, report.blockingCount)
        assertEquals(0, report.advisoryCount)
        assertEquals(1, report.uncheckedCount)
        val item = report.item(FilmDiagnosisEngine.KEY_SENSITIVE_SCAN)!!
        assertEquals(DiagnosisGroup.UNCHECKED, item.group)
        assertEquals("未检查", item.severityLabel)
        val sources = item.sources.toSet()
        assertTrue("应含敏感扫描记录: $sources", DiagnosisSource.SENSITIVE_SCAN_RULE in sources)
        assertTrue("应含导出前质检: $sources", DiagnosisSource.EXPORT_QA_RULE in sources)
        assertTrue("公开发布时应含发布前总检: $sources", DiagnosisSource.PREPUBLISH_RULE in sources)
        assertEquals(3, item.evidence.size)
        assertTrue(item.evidence.any { it.originalStatus.contains("未运行") })
        assertEquals(DiagnosisActionKind.SCAN_MEDIA, item.action?.kind)
        assertEquals(1L, item.clipId)
        assertTrue(item.locationReliable)
        assertTrue(item.reason.contains("未扫描不等于通过"))
        assertTrue(report.headline.contains("还没检查"))
        assertTrue(report.headline.contains("未检查不代表通过"))
    }

    @Test
    fun unscannedMedia_withSwitchOff_asksToEnableSwitchFirst() {
        val report = build(input(clips = listOf(clip(1L, scanJson = "")), sensitiveEnabled = false))
        val scan = report.item(FilmDiagnosisEngine.KEY_SENSITIVE_SCAN)!!
        assertEquals(DiagnosisGroup.UNCHECKED, scan.group)
        assertEquals(DiagnosisActionKind.OPEN_REDACTION, scan.action?.kind)
        assertEquals("去开启脱敏", scan.action?.label)
        assertTrue(scan.reason.contains("总开关已关闭"))
        // 开关关闭本身也是建议项，与「未扫描」分开保留
        val switch = report.item(FilmDiagnosisEngine.KEY_SENSITIVE_SWITCH)!!
        assertEquals(DiagnosisGroup.ADVISORY, switch.group)
        assertEquals(DiagnosisActionKind.OPEN_REDACTION, switch.action?.kind)
        assertEquals(DiagnosisSource.EXPORT_QA_RULE, switch.evidence.single().source)
    }

    // ---------------------------------------------------------------------
    // 5) 原意变化：逐条 finding 定位到原句；不可靠时降级打开原意检查并说明
    // ---------------------------------------------------------------------

    @Test
    fun meaningChanges_mergePrePublishSummaryAndLocateReliableSentence() {
        val reliable = finding(
            id = "f1",
            risk = MeaningRisk.HIGH,
            headline = "否定词被去掉，可能说反",
            timelineStartMs = 1_200L,
            timelineEndMs = 2_000L
        )
        val unreliable = finding(
            id = "f2",
            risk = MeaningRisk.MEDIUM,
            headline = "跨句合并：无法可靠定位到单句",
            reliableLocation = false,
            locationNote = "跨句 / 多句合并：无法可靠定位到单句原声或字幕。"
        )
        val report = build(input(meaningReport = meaningReport(findings = listOf(reliable, unreliable))))
        assertEquals(0, report.blockingCount)
        assertEquals(0, report.uncheckedCount)
        assertEquals(2, report.advisoryCount)

        val first = report.item(FilmDiagnosisEngine.meaningFindingKey("f1"))!!
        assertEquals(DiagnosisGroup.ADVISORY, first.group)
        assertEquals("否定词被去掉，可能说反", first.title)
        assertEquals("高风险", first.riskLabel)
        assertTrue(first.locationReliable)
        assertEquals(1L, first.clipId)
        assertEquals(1_200L, first.timelineStartMs)
        assertEquals(2_000L, first.timelineEndMs)
        assertEquals(500L, first.sourceStartMs)
        assertEquals(1_500L, first.sourceEndMs)
        assertEquals(DiagnosisActionKind.LOCATE_ORIGINAL_SENTENCE, first.action?.kind)
        assertEquals("到原句", first.action?.label)
        assertEquals(1_200L, first.action?.timelineGlobalMs)
        // 发布前总检的 RULE_MEANING 汇总并入首条 finding，不单独成项
        assertEquals(
            setOf(DiagnosisSource.MEANING_RULE, DiagnosisSource.PREPUBLISH_RULE),
            first.sources.toSet()
        )
        assertNull(report.item(FilmDiagnosisEngine.KEY_MEANING))

        val second = report.item(FilmDiagnosisEngine.meaningFindingKey("f2"))!!
        assertFalse(second.locationReliable)
        assertEquals(DiagnosisActionKind.OPEN_MEANING, second.action?.kind)
        assertTrue(second.locationNote.contains("打开原意检查"))
        assertTrue(second.locationNote.contains("无法可靠定位"))
    }

    // ---------------------------------------------------------------------
    // 6) 多个来源重复：事实 / AI 披露被发布前总检、导出前质检、导演笔记同时报告 → 合并保留原始依据
    // ---------------------------------------------------------------------

    @Test
    fun duplicateSources_mergeFactsAndAiDisclosureWithAllEvidence() {
        val clips = listOf(clip(1L, isAiStylized = true))
        val facts = listOf(fact(conflictState = "PENDING", verified = false, sourceClipId = 1L))
        val notes = storyArc(
            directorNote(
                id = "facts_pending",
                category = DirectorNoteCategory.FACT,
                severity = NoteSeverity.HIGH,
                title = "还有 1 条事实待核对",
                evidence = "1 条事实尚未核对 / 未裁决",
                suggestion = "去核对导出页签逐条核对",
                targetClipId = null,
                targetClipStartMs = null
            )
        )
        val report = build(input(clips = clips, facts = facts, aiDisclosure = false, storyArcReport = notes))

        val factItem = report.item(FilmDiagnosisEngine.KEY_FACTS)!!
        assertEquals(DiagnosisGroup.BLOCKING, factItem.group)
        assertEquals(
            setOf(
                DiagnosisSource.PREPUBLISH_RULE,
                DiagnosisSource.EXPORT_QA_RULE,
                DiagnosisSource.DIRECTOR_NOTES
            ),
            factItem.sources.toSet()
        )
        assertEquals(3, factItem.evidence.size)
        assertEquals("不通过", factItem.evidence.first { it.source == DiagnosisSource.PREPUBLISH_RULE }.originalStatus)
        assertEquals("提示", factItem.evidence.first { it.source == DiagnosisSource.EXPORT_QA_RULE }.originalStatus)
        assertEquals("优先处理", factItem.evidence.first { it.source == DiagnosisSource.DIRECTOR_NOTES }.originalStatus)
        assertEquals("事实核对与冲突裁决", factItem.title)
        assertEquals(DiagnosisActionKind.OPEN_FACT_PANEL, factItem.action?.kind)
        assertEquals(1L, factItem.clipId)
        assertTrue(factItem.locationReliable)
        // 导演笔记的事实条目已并入 facts，不重复展示
        assertNull(report.item(FilmDiagnosisEngine.directorNoteKey("facts_pending")))

        // AI 声明关闭不符合公开发布策略（原判定「不通过」），但导出链路不会拦截 → 如实归入「建议」，不夸大为阻断导出。
        val aiItem = report.item(FilmDiagnosisEngine.KEY_AI_DISCLOSURE)!!
        assertEquals(DiagnosisGroup.ADVISORY, aiItem.group)
        assertEquals(
            setOf(DiagnosisSource.PREPUBLISH_RULE, DiagnosisSource.EXPORT_QA_RULE),
            aiItem.sources.toSet()
        )
        assertEquals(2, aiItem.evidence.size)
        assertEquals("不通过", aiItem.evidence.first { it.source == DiagnosisSource.PREPUBLISH_RULE }.originalStatus)
        assertTrue(aiItem.reason.contains("导出本身不会被拦截"))
        assertEquals(DiagnosisActionKind.OPEN_AI_DISCLOSURE, aiItem.action?.kind)
        assertFalse(aiItem.locationReliable)
        assertTrue(aiItem.locationNote.contains("AI 声明"))

        // 只保留合并后的两项，不重复计 5 条
        assertEquals(1, report.blockingCount)
        assertEquals(1, report.advisoryCount)
        assertEquals(0, report.uncheckedCount)
    }

    // ---------------------------------------------------------------------
    // 7) 未检测：原意未运行 / 文件未检查 / 导演笔记未生成 / 云端建议未运行 → 全部进「未检查」
    // ---------------------------------------------------------------------

    @Test
    fun notChecked_neverCountedAsPass_andCloudIsSeparated() {
        val report = build(
            input(
                meaningReport = null,
                meaningChecked = false,
                storyArcReport = null,
                mediaFileCheck = MediaFileCheck(checked = false),
                cloudAdvice = CloudAdviceState(hasValidKey = false, checked = false)
            )
        )
        assertEquals(0, report.blockingCount)
        assertEquals(0, report.advisoryCount)
        assertEquals(4, report.uncheckedCount)
        val ids = report.uncheckedItems.map { it.id }.toSet()
        assertEquals(
            setOf(
                FilmDiagnosisEngine.KEY_MEANING,
                FilmDiagnosisEngine.KEY_MEDIA_CHECK,
                FilmDiagnosisEngine.KEY_DIRECTOR_NOTES,
                FilmDiagnosisEngine.KEY_CLOUD_ADVICE
            ),
            ids
        )
        val meaning = report.item(FilmDiagnosisEngine.KEY_MEANING)!!
        assertEquals(DiagnosisSource.MEANING_RULE, meaning.evidence.single().source)
        assertEquals(DiagnosisActionKind.OPEN_MEANING, meaning.action?.kind)
        assertEquals("未运行", meaning.evidence.single().originalStatus)
        assertEquals("规则检测", meaning.sourceKindLabel)

        val media = report.item(FilmDiagnosisEngine.KEY_MEDIA_CHECK)!!
        assertEquals("未运行", media.evidence.single().originalStatus)
        assertEquals("规则检测", media.sourceKindLabel)

        val cloud = report.item(FilmDiagnosisEngine.KEY_CLOUD_ADVICE)!!
        assertEquals(DiagnosisSource.CLOUD_ADVICE, cloud.evidence.single().source)
        assertEquals("云端建议", cloud.sourceKindLabel)
        assertTrue(cloud.hasCloudSource)
        assertFalse(cloud.hasRuleSource)
        assertNull(cloud.action)
        assertTrue(cloud.reason.contains("未运行"))
        assertTrue(cloud.reason.contains("不会上传"))
        assertTrue(report.headline.contains("4 项还没检查"))
        assertTrue(report.items.none { it.group == DiagnosisGroup.ADVISORY || it.group == DiagnosisGroup.BLOCKING })
    }

    @Test
    fun cloudAdviceCheckedWithSummary_isAdvisoryAndLabelledCloud() {
        val report = build(
            input(cloudAdvice = CloudAdviceState(hasValidKey = true, checked = true, summary = "云端建议：开头可更紧凑"))
        )
        val cloud = report.item(FilmDiagnosisEngine.KEY_CLOUD_ADVICE)!!
        assertEquals(DiagnosisGroup.ADVISORY, cloud.group)
        assertEquals("云端建议", cloud.sourceKindLabel)
        assertEquals("云端建议", cloud.evidence.single().source.kindLabel)
        assertTrue(cloud.reason.contains("开头可更紧凑"))
    }

    // ---------------------------------------------------------------------
    // 8) 工程切换：不同工程的报告互不串数据；稳定 ID 可重复
    // ---------------------------------------------------------------------

    @Test
    fun projectSwitch_doesNotLeakItemsFromOtherProject() {
        val projectA = project(id = 1L, title = "工程 A")
        val projectB = project(id = 2L, title = "工程 B")
        val clipsA = listOf(clip(1L, projectId = 1L, filePath = "/media/a_missing.mp4"))
        val clipsB = listOf(clip(9L, projectId = 2L, filePath = "/media/b_ok.mp4"))

        val reportA = build(
            input(
                project = projectA,
                clips = clipsA,
                mediaFileCheck = MediaFileCheck.inspect(clipsA) { false }
            )
        )
        val reportB = build(
            input(
                project = projectB,
                clips = clipsB,
                mediaFileCheck = MediaFileCheck.inspect(clipsB) { true }
            )
        )

        assertEquals(1L, reportA.projectId)
        assertEquals(1, reportA.blockingCount)
        assertEquals(1L, reportA.items.single().projectId)
        assertEquals(FilmDiagnosisEngine.mediaMissingKey(1L), reportA.items.single().id)

        assertEquals(2L, reportB.projectId)
        assertEquals("工程 B", reportB.projectTitle)
        assertTrue(reportB.items.isEmpty())
        assertEquals(0, reportB.blockingCount)
        assertEquals(0, reportB.uncheckedCount)
    }

    @Test
    fun stableIds_areDeterministicAcrossRebuilds() {
        val clips = listOf(
            clip(1L, order = 0, scanJson = ""),
            clip(2L, order = 1, filePath = "/media/missing.mp4")
        )
        val facts = listOf(fact(conflictState = "PENDING", sourceClipId = 2L))
        val meaning = meaningReport(
            findings = listOf(finding(id = "f1", clipId = 2L, timelineStartMs = 4_000L, timelineEndMs = 5_000L))
        )
        val notes = storyArc(directorNote(id = "opening_long", targetClipId = 2L, targetClipStartMs = 4_000L))
        val first = build(
            input(
                clips = clips,
                facts = facts,
                meaningReport = meaning,
                storyArcReport = notes,
                mediaFileCheck = MediaFileCheck.inspect(clips) { it != "/media/missing.mp4" }
            )
        )
        val second = build(
            input(
                clips = clips,
                facts = facts,
                meaningReport = meaning,
                storyArcReport = notes,
                mediaFileCheck = MediaFileCheck.inspect(clips) { it != "/media/missing.mp4" }
            )
        )
        assertEquals(first.items.map { it.id }, second.items.map { it.id })
        assertEquals(
            setOf(
                FilmDiagnosisEngine.mediaMissingKey(2L),
                FilmDiagnosisEngine.KEY_FACTS,
                FilmDiagnosisEngine.KEY_SENSITIVE_SCAN,
                FilmDiagnosisEngine.meaningFindingKey("f1"),
                FilmDiagnosisEngine.directorNoteKey("opening_long")
            ),
            first.items.map { it.id }.toSet()
        )
        // 顺序稳定：阻断 → 未检查 → 建议
        val groups = first.items.map { it.group }
        assertEquals(groups.sortedBy { order(it) }, groups)
    }

    private fun order(group: DiagnosisGroup): Int = when (group) {
        DiagnosisGroup.BLOCKING -> 0
        DiagnosisGroup.UNCHECKED -> 1
        DiagnosisGroup.ADVISORY -> 2
    }

    // ---------------------------------------------------------------------
    // 9) 修改后刷新：已解决项移除，剩余项按最新状态重算
    // ---------------------------------------------------------------------

    @Test
    fun afterFix_resolvedItemsDisappearAndRemainingRecounts() {
        val clipsBefore = listOf(
            clip(1L, order = 0, scanJson = ""),
            clip(2L, order = 1, filePath = "/media/missing_2.mp4")
        )
        val meaningBefore = meaningReport(findings = listOf(finding(id = "f1", clipId = 2L, timelineStartMs = 4_000L, timelineEndMs = 5_000L)))
        val before = build(
            input(
                clips = clipsBefore,
                meaningReport = meaningBefore,
                mediaFileCheck = MediaFileCheck.inspect(clipsBefore) { it != "/media/missing_2.mp4" }
            )
        )
        assertEquals(1, before.blockingCount)
        assertEquals(1, before.uncheckedCount)
        assertEquals(1, before.advisoryCount)
        assertNotNull(before.item(FilmDiagnosisEngine.mediaMissingKey(2L)))

        // 修复 1：文件恢复 → 阻断项消失；扫描仍未做、原意仍提示
        val clipsFixedFile = listOf(
            clip(1L, order = 0, scanJson = ""),
            clip(2L, order = 1, filePath = "/media/restored_2.mp4")
        )
        val afterFile = build(
            input(
                clips = clipsFixedFile,
                meaningReport = meaningBefore,
                mediaFileCheck = MediaFileCheck.inspect(clipsFixedFile) { true }
            )
        )
        assertEquals(0, afterFile.blockingCount)
        assertNull(afterFile.item(FilmDiagnosisEngine.mediaMissingKey(2L)))
        assertEquals(1, afterFile.uncheckedCount)
        assertEquals(1, afterFile.advisoryCount)

        // 修复 2：扫描完成 + 原意确认跳过 → 只剩建议项清零，全部解决
        val clipsFixedAll = listOf(
            clip(1L, order = 0, scanJson = "{\"scannedAt\":2}"),
            clip(2L, order = 1, filePath = "/media/restored_2.mp4")
        )
        val afterAll = build(
            input(
                clips = clipsFixedAll,
                meaningReport = meaningReport(findings = emptyList()),
                mediaFileCheck = MediaFileCheck.inspect(clipsFixedAll) { true }
            )
        )
        assertTrue(afterAll.items.toString(), afterAll.items.isEmpty())
        assertEquals(0, afterAll.blockingCount)
        assertEquals(0, afterAll.advisoryCount)
        assertEquals(0, afterAll.uncheckedCount)
        assertEquals("已检查项未发现问题", afterAll.headline)
    }

    // ---------------------------------------------------------------------
    // 10) 空时间轴：两个检测都报 → 合并为 1 条阻断，不重复计入音量建议
    // ---------------------------------------------------------------------

    @Test
    fun emptyTimeline_mergesPrePublishAndQaIntoOneBlockingItem() {
        val report = build(input(clips = emptyList()))
        assertEquals(1, report.blockingCount)
        assertEquals(0, report.advisoryCount)
        assertEquals(0, report.uncheckedCount)
        val item = report.item(FilmDiagnosisEngine.KEY_TIMELINE_EMPTY)!!
        assertEquals(DiagnosisGroup.BLOCKING, item.group)
        assertEquals(
            setOf(DiagnosisSource.PREPUBLISH_RULE, DiagnosisSource.EXPORT_QA_RULE),
            item.sources.toSet()
        )
        assertEquals(2, item.evidence.size)
        assertEquals(DiagnosisActionKind.OPEN_TIMELINE, item.action?.kind)
        assertFalse(item.locationReliable)
        assertTrue(item.locationNote.contains("时间线为空"))
        assertNull(report.item(FilmDiagnosisEngine.KEY_AUDIO_LEVEL))
    }

    // ---------------------------------------------------------------------
    // 11) 换画面失效：阻断 + 复用「重选画面」回调所需 associationId
    // ---------------------------------------------------------------------

    @Test
    fun invalidPictureReplacement_isBlockingWithReselectAction() {
        val main = clip(1L, order = 0)
        val association = PictureReplacementAssociation(
            associationId = "assoc-1",
            projectId = 1L,
            mainClipId = 1L,
            targetStartMs = 500L,
            targetEndMs = 1_500L,
            supplementClipId = 99L,
            sourceStartMs = 0L,
            sourceEndMs = 1_000L
        )
        val resolved = ResolvedPictureReplacement(
            association = association,
            status = ReplacementStatus.INVALID,
            issues = listOf(ReplacementIssue(ReplacementIssueCode.SUPPLEMENT_MISSING, "补充画面片段不存在")),
            mainClip = main,
            supplementClip = null
        )
        val report = build(input(clips = listOf(main), pictureReplacements = listOf(resolved)))
        val item = report.item(FilmDiagnosisEngine.KEY_PICTURE_REPLACEMENT)!!
        assertEquals(DiagnosisGroup.BLOCKING, item.group)
        assertEquals(DiagnosisActionKind.RESELECT_PICTURE, item.action?.kind)
        assertEquals("重选画面", item.action?.label)
        assertEquals("assoc-1", item.action?.associationId)
        assertEquals(1L, item.clipId)
        assertTrue(item.locationReliable)
        assertTrue(item.reason.contains("导出入口已拦截"))
    }

    // ---------------------------------------------------------------------
    // 12) 导演笔记：可定位 / 不可定位（打开面板并说明）
    // ---------------------------------------------------------------------

    @Test
    fun directorNotes_locateWhenClipKnown_elseOpenPanelWithReason() {
        val notes = storyArc(
            directorNote(
                id = "opening_long",
                severity = NoteSeverity.HIGH,
                title = "开场偏长",
                targetClipId = 2L,
                targetClipStartMs = 4_000L
            ),
            directorNote(
                id = "ending_missing",
                category = DirectorNoteCategory.STRUCTURE,
                title = "收尾缺失",
                targetClipId = null,
                targetClipStartMs = null
            )
        )
        val clips = listOf(clip(1L, order = 0), clip(2L, order = 1))
        val report = build(input(clips = clips, storyArcReport = notes))
        val locate = report.item(FilmDiagnosisEngine.directorNoteKey("opening_long"))!!
        assertEquals(DiagnosisGroup.ADVISORY, locate.group)
        assertEquals("优先处理", locate.riskLabel)
        assertEquals(DiagnosisActionKind.LOCATE_CLIP, locate.action?.kind)
        assertEquals(2L, locate.action?.clipId)
        assertEquals(4_000L, locate.action?.timelineGlobalMs)
        assertTrue(locate.locationReliable)

        val panel = report.item(FilmDiagnosisEngine.directorNoteKey("ending_missing"))!!
        assertFalse(panel.locationReliable)
        assertEquals(DiagnosisActionKind.OPEN_DIRECTOR_PANEL, panel.action?.kind)
        assertTrue(panel.locationNote.contains("导演笔记"))
    }

    // ---------------------------------------------------------------------
    // 13) 长文案不截断（由 UI 负责换行展示；模型保留完整文本）
    // ---------------------------------------------------------------------

    @Test
    fun longText_isPreservedInModelWithoutTruncation() {
        val longReason = "这是一段很长的原因说明，用于验证成片诊断不会在汇总模型里截断长文案。".repeat(8)
        val longTitle = "很长的问题标题".repeat(10)
        val report = build(
            input(
                meaningReport = meaningReport(
                    findings = listOf(
                        finding(
                            id = "long",
                            headline = longTitle,
                            explanation = longReason,
                            timelineStartMs = 0L,
                            timelineEndMs = 4_000L
                        )
                    )
                )
            )
        )
        val item = report.item(FilmDiagnosisEngine.meaningFindingKey("long"))!!
        assertEquals(longTitle, item.title)
        assertTrue(item.reason.contains(longReason))
    }
}
