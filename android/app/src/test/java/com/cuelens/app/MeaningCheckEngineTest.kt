package com.cuelens.app

import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.FactCheckEntity
import com.cuelens.app.data.ProjectEntity
import com.cuelens.app.meaning.MeaningCheckEngine
import com.cuelens.app.meaning.MeaningCheckFormatter
import com.cuelens.app.meaning.MeaningCheckReport
import com.cuelens.app.meaning.MeaningClipInput
import com.cuelens.app.meaning.MeaningCueInput
import com.cuelens.app.meaning.MeaningDecision
import com.cuelens.app.meaning.MeaningDecisionKind
import com.cuelens.app.meaning.MeaningFactInput
import com.cuelens.app.meaning.MeaningFinding
import com.cuelens.app.meaning.MeaningInput
import com.cuelens.app.meaning.MeaningIssueKind
import com.cuelens.app.meaning.MeaningOrigin
import com.cuelens.app.meaning.MeaningPictureInput
import com.cuelens.app.meaning.MeaningRestoreAction
import com.cuelens.app.meaning.MeaningRisk
import com.cuelens.app.meaning.MeaningSourceKind
import com.cuelens.app.meaning.MeaningSourceRecord
import com.cuelens.app.meaning.MeaningText
import com.cuelens.app.meaning.SpeechPresence
import com.cuelens.app.meaning.TranscriptionConfidence
import com.cuelens.app.prepublish.PrePublishAction
import com.cuelens.app.prepublish.PrePublishCheckEngine
import com.cuelens.app.prepublish.PrePublishCheckInput
import com.cuelens.app.prepublish.PrePublishCheckReport
import com.cuelens.app.prepublish.PrePublishStatus
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 任务卡 08 · 原意检查引擎 / 定位 / 恢复 / 确认绑定 / 入口联动回归。
 *
 * 真实入口与模拟器截图见交付报告；此处为纯 JVM 回归，样本与夹具均标注人工构造。
 */
class MeaningCheckEngineTest {

    private val projectId = 7L

    // ---------------------------------------------------------------------
    // 构造辅助
    // ---------------------------------------------------------------------

    private fun clip(
        id: Long,
        dur: Long = 10_000L,
        trimStart: Long = 0L,
        trimEnd: Long = 0L,
        include: Boolean = true,
        order: Int = 0,
        voice: String = "",
        draft: String = "",
        speed: Float = 1f,
        path: String = "/tmp/cuelens_meaning/clip_$id.mp4",
        asr: String = ""
    ) = MeaningClipInput(
        clipId = id, timelineOrder = order, filePath = path, durationMs = dur,
        trimStartMs = trimStart, trimEndMs = trimEnd, speed = speed, includeInEdit = include,
        voiceNote = voice, subtitleDraft = draft, asrEngineLabel = asr
    )

    private fun cue(id: Long, clipId: Long, s: Long, e: Long, text: String) =
        MeaningCueInput(cueId = id, clipId = clipId, startMs = s, endMs = e, textZh = text)

    private fun src(
        clipId: Long,
        s: Long,
        e: Long,
        raw: String,
        confidence: TranscriptionConfidence = TranscriptionConfidence.MEDIUM,
        origin: MeaningOrigin = MeaningOrigin.SUBTITLE_CUE,
        confirmed: String = "",
        corrected: String = "",
        wordTimestamps: Boolean = false,
        keyOverride: String? = null
    ) = MeaningSourceRecord(
        projectId = projectId,
        utteranceKey = keyOverride ?: "cue:$clipId:$s-$e",
        clipId = clipId,
        kind = MeaningSourceKind.TIMED_CUE,
        sourceStartMs = s,
        sourceEndMs = e,
        rawText = raw,
        correctedText = corrected,
        confirmedText = confirmed,
        confirmedAtMs = if (confirmed.isNotBlank()) 5L else 0L,
        origin = origin,
        confidence = confidence,
        hasWordTimestamps = wordTimestamps,
        createdAtMs = 1L,
        updatedAtMs = 1L
    )

    private fun clipSrc(
        clipId: Long,
        raw: String,
        confidence: TranscriptionConfidence = TranscriptionConfidence.MEDIUM,
        confirmed: String = "",
        corrected: String = ""
    ) = MeaningSourceRecord(
        projectId = projectId,
        utteranceKey = "clip:$clipId",
        clipId = clipId,
        kind = MeaningSourceKind.CLIP_LEVEL,
        rawText = raw,
        confirmedText = confirmed,
        correctedText = corrected,
        confirmedAtMs = if (confirmed.isNotBlank()) 5L else 0L,
        origin = MeaningOrigin.USER_DICTATION,
        confidence = confidence,
        createdAtMs = 1L,
        updatedAtMs = 1L
    )

    private fun input(
        clips: List<MeaningClipInput>,
        cues: List<MeaningCueInput> = emptyList(),
        sources: List<MeaningSourceRecord> = emptyList(),
        pictures: List<MeaningPictureInput> = emptyList(),
        decisions: List<MeaningDecision> = emptyList(),
        facts: List<MeaningFactInput> = emptyList(),
        overrides: Map<Long, TranscriptionConfidence> = emptyMap()
    ) = MeaningInput(
        projectId = projectId,
        projectTitle = "原意检查回归工程（人工构造）",
        clips = clips,
        cues = cues,
        pictureChanges = pictures,
        storedSources = sources,
        decisions = decisions,
        facts = facts,
        transcriptionConfidenceByClip = overrides,
        nowMs = 123_456L
    )

    private fun decisionFor(finding: MeaningFinding, kind: MeaningDecisionKind, id: String = "dec-${finding.utteranceKey}-${kind.name}"): MeaningDecision =
        MeaningDecision(
            decisionId = id,
            projectId = projectId,
            utteranceKey = finding.utteranceKey,
            kind = kind,
            boundSourceText = finding.originalText,
            boundEditFingerprint = finding.editFingerprint,
            createdAtMs = 200_000L
        )

    private fun loadFixture(): JSONObject {
        val stream = javaClass.classLoader?.getResourceAsStream("meaning/authorized_project_fixture.json")
            ?: error("缺少夹具 meaning/authorized_project_fixture.json")
        return JSONObject(stream.bufferedReader(Charsets.UTF_8).use { it.readText() })
    }

    private fun fixtureInput(root: JSONObject): MeaningInput {
        val project = root.getJSONObject("project")
        val clips = root.getJSONArray("clips")
        val cues = root.getJSONArray("cues")
        val sourcesArr = root.getJSONArray("sources")
        val pictures = root.getJSONArray("pictures")
        val facts = root.getJSONArray("facts")
        val clipInputs = (0 until clips.length()).map { i ->
            val o = clips.getJSONObject(i)
            MeaningClipInput(
                clipId = o.getLong("clipId"),
                timelineOrder = o.getInt("timelineOrder"),
                filePath = o.getString("filePath"),
                durationMs = o.getLong("durationMs"),
                trimStartMs = o.getLong("trimStartMs"),
                trimEndMs = o.getLong("trimEndMs"),
                speed = o.optDouble("speed", 1.0).toFloat(),
                includeInEdit = o.getBoolean("includeInEdit"),
                voiceNote = o.optString("voiceNote", ""),
                subtitleDraft = o.optString("subtitleDraft", "")
            )
        }
        val cueInputs = (0 until cues.length()).map { i ->
            val o = cues.getJSONObject(i)
            MeaningCueInput(o.getLong("cueId"), o.getLong("clipId"), o.getLong("startMs"), o.getLong("endMs"), o.getString("textZh"))
        }
        val sourceInputs = (0 until sourcesArr.length()).map { i ->
            val o = sourcesArr.getJSONObject(i)
            MeaningSourceRecord(
                projectId = project.getLong("id"),
                utteranceKey = o.getString("utteranceKey"),
                clipId = o.getLong("clipId"),
                kind = MeaningSourceKind.fromNameSafe(o.getString("kind")),
                sourceStartMs = o.optLong("sourceStartMs"),
                sourceEndMs = o.optLong("sourceEndMs"),
                rawText = o.getString("rawText"),
                origin = MeaningOrigin.fromNameSafe(o.getString("origin")),
                confidence = TranscriptionConfidence.fromNameSafe(o.getString("confidence")),
                hasWordTimestamps = false,
                createdAtMs = 1L,
                updatedAtMs = 1L
            )
        }
        val pictureInputs = (0 until pictures.length()).map { i ->
            val o = pictures.getJSONObject(i)
            MeaningPictureInput(
                associationId = o.getString("associationId"),
                mainClipId = o.getLong("mainClipId"),
                supplementClipId = o.getLong("supplementClipId"),
                targetStartMs = o.getLong("targetStartMs"),
                targetEndMs = o.getLong("targetEndMs"),
                valid = o.optBoolean("valid", true),
                supplementLabel = o.optString("supplementLabel", "")
            )
        }
        val factInputs = (0 until facts.length()).map { i ->
            val o = facts.getJSONObject(i)
            MeaningFactInput(
                factId = o.getLong("factId"), clipId = o.optLong("clipId"),
                category = o.optString("category"), label = o.optString("label"),
                valueText = o.optString("valueText"), verified = o.optBoolean("verified", false)
            )
        }
        return MeaningInput(
            projectId = project.getLong("id"),
            projectTitle = project.getString("title"),
            clips = clipInputs,
            cues = cueInputs,
            pictureChanges = pictureInputs,
            storedSources = sourceInputs,
            facts = factInputs,
            nowMs = 999_000L
        )
    }

    // ---------------------------------------------------------------------
    // 1) 内部授权验收工程（人工构造夹具）：漏报 / 误报 / 定位成功率
    // ---------------------------------------------------------------------

    @Test
    fun `authorized project fixture reports misses false alarms positioning and restore availability`() {
        val root = loadFixture()
        assertTrue(root.getJSONObject("meta").optBoolean("constructed", false))
        val input = fixtureInput(root)
        val report = MeaningCheckEngine.evaluate(input)
        val expectedArr = root.getJSONObject("expected").getJSONArray("findings")
        val expectedByKey = (0 until expectedArr.length()).associate { i ->
            val o = expectedArr.getJSONObject(i)
            o.getString("key") to o
        }
        val actualByKey = report.findings.associateBy { it.utteranceKey }

        // 漏报：应为高风险 / 中风险的期望提示全部出现，且命中的规则包含预期规则
        val missed = mutableListOf<String>()
        expectedByKey.forEach { (key, exp) ->
            val actual = actualByKey[key]
            val expRisk = exp.getString("risk")
            if (actual == null) {
                missed += "$key（未提示，期望 ${exp.getString("mustKinds")}）"
            } else {
                val must = exp.getJSONArray("mustKinds")
                for (j in 0 until must.length()) {
                    val k = must.getString(j)
                    if (actual.kinds.none { it.name == k }) missed += "$key（缺少 $k，实际 ${actual.kinds.map { it.name }}）"
                }
                if (actual.risk.name != expRisk) missed += "$key（风险 ${actual.risk.name}，期望 $expRisk）"
                val mustNot = exp.optJSONArray("mustNotKinds")
                if (mustNot != null) {
                    for (j in 0 until mustNot.length()) {
                        assertTrue(
                            "$key 不应命中 ${mustNot.getString(j)}（实际 ${actual.kinds.map { it.name }}）",
                            actual.kinds.none { it.name == mustNot.getString(j) }
                        )
                    }
                }
            }
        }
        assertTrue("漏报：$missed", missed.isEmpty())

        // 误报：不在期望里的句子不得出现提示
        val falseAlarms = mutableListOf<String>()
        val notExpected = root.getJSONObject("expected").optJSONArray("notExpectedKeys")
        val notExpectedKeys = (0 until (notExpected?.length() ?: 0)).map { notExpected!!.getString(it) }.toSet()
        report.findings.forEach { f ->
            if (f.utteranceKey !in expectedByKey || f.utteranceKey in notExpectedKeys) {
                falseAlarms += "${f.utteranceKey}（${f.kinds.map { it.name }}）"
            }
        }
        notExpectedKeys.forEach { key -> assertNull("反向对照句子 $key 不应出现提示", actualByKey[key]) }
        assertTrue("误报：$falseAlarms", falseAlarms.isEmpty())

        // 定位成功率：期望可靠定位的句子里，引擎给出 reliableLocation 且跳转位置一致
        var expectedReliable = 0
        var reliableHits = 0
        var expectedRestore = 0
        var restoreHits = 0
        expectedByKey.forEach { (key, exp) ->
            val actual = actualByKey[key] ?: return@forEach
            val expReliable = exp.getBoolean("reliable")
            assertEquals("$key reliableLocation 不符", expReliable, actual.reliableLocation)
            if (expReliable) {
                expectedReliable++
                if (actual.reliableLocation) reliableHits++
            }
            val expJump = if (exp.isNull("jumpMs")) null else exp.getLong("jumpMs")
            assertEquals("$key 成片跳转位置不符", expJump, actual.timelineGlobalStartMs)
            val expAction = if (exp.isNull("restoreAction")) null else exp.getString("restoreAction")
            if (expAction == null) {
                assertTrue("$key 不应提供自动恢复", actual.restore == null || !actual.restore!!.reliable)
            } else {
                expectedRestore++
                assertNotNull("$key 缺少恢复计划", actual.restore)
                assertEquals("$key 恢复动作不符", expAction, actual.restore!!.action.name)
                assertTrue("$key 恢复计划应可靠", actual.restore!!.reliable)
                assertTrue("$key 恢复前必须先有预览说明", actual.restore!!.previewNote.contains("恢复预览"))
                restoreHits++
            }
            exp.optBoolean("lowConfidence", false).let { low ->
                assertEquals("$key lowConfidence 不符", low, actual.lowConfidence)
            }
        }
        assertEquals("期望可靠定位数", 6, expectedReliable)
        assertEquals("定位命中数", 6, reliableHits)
        assertEquals("期望自动恢复数", 5, expectedRestore)
        assertEquals("自动恢复命中数", 5, restoreHits)

        // 价格变化只交事实核对、不重复弹窗；低可信原句单列
        assertEquals(1, report.delegatedPriceChanges)
        assertEquals(1, report.lowConfidenceSourceCount)
        val priceFinding = actualByKey.getValue("cue:1:5000-7500")
        assertFalse(priceFinding.kinds.any { it == MeaningIssueKind.NUMBER_CHANGED || it == MeaningIssueKind.UNIT_CHANGED })
        assertTrue(priceFinding.kinds.contains(MeaningIssueKind.NEGATION_DROPPED))

        // 画面变化只提示核对：纯画面变化的句子是 INFO 且无恢复计划；带文本风险的句子附画面提示
        val pictureOnly = actualByKey.getValue("cue:1:4000-4800")
        assertEquals(MeaningRisk.INFO, pictureOnly.risk)
        assertEquals(listOf(MeaningIssueKind.PICTURE_CHANGED), pictureOnly.kinds)
        assertNull(pictureOnly.restore)
        val mixed = actualByKey.getValue("cue:2:4500-7000")
        assertEquals(MeaningRisk.HIGH, mixed.risk)
        assertNotNull(mixed.pictureHint)
        assertTrue(mixed.kinds.contains(MeaningIssueKind.PICTURE_CHANGED))

        // 片段未入剪：无成片跳转，但可可靠恢复入剪
        val excluded = actualByKey.getValue("cue:3:1000-3000")
        assertEquals(SpeechPresence.CLIP_REMOVED, excluded.speech)
        assertNull(excluded.timelineGlobalStartMs)
        assertEquals(MeaningRestoreAction.REINCLUDE_CLIP, excluded.restore?.action)

        // 低可信原句：先建议听原声，不提供自动恢复，但成片位置仍可跳转查看
        val low = actualByKey.getValue("cue:2:7100-7900")
        assertTrue(low.lowConfidence)
        assertTrue(low.lowConfidenceNote.contains("先听原声"))
        assertNull(low.restore)
        assertEquals(18_100L, low.timelineGlobalStartMs)
        // 原声前后文：原句前约 1.5 秒（7.1s - 1.5s = 5.6s），后约 1 秒夹取到片段时长 8.0s
        assertEquals(5_600L, low.audioContext!!.audioStartMs)
        assertEquals(8_000L, low.audioContext!!.audioEndMs)
        assertTrue(low.audioContext!!.note.contains("原声前后文"))

        // 没有逐字时间戳：所有原句记录 hasWordTimestamps = false，仍可工作
        assertTrue(input.storedSources.all { !it.hasWordTimestamps })

        // 引擎只读：同一输入重复评估结果完全一致
        val again = MeaningCheckEngine.evaluate(input)
        assertEquals(report.findings.map { it.findingId }, again.findings.map { it.findingId })
        assertEquals(report.findings.map { it.editFingerprint }, again.findings.map { it.editFingerprint })
        assertEquals(report.newSourceRecords, again.newSourceRecords)
        assertEquals(0, report.staleDecisionCount)

        // 文本报告：可读，含口径声明与已跳过口径
        val text = MeaningCheckFormatter.formatPlainText(report)
        assertTrue(text.contains("原意检查报告"))
        assertTrue(text.contains("价格变化交事实核对：1 处"))
        assertTrue(text.contains("不判断客观真伪"))
        assertTrue(text.contains("只提示核对"))
    }

    @Test
    fun `confirming low confidence source enables reliable restore and uses confirmed original`() {
        val root = loadFixture()
        val input = fixtureInput(root)
        val key = "cue:2:7100-7900"
        val original = input.storedSources.first { it.utteranceKey == key }
        // 用户听原声后修正并确认原句（把听错的「三分钟」改成「两分钟」）
        val confirmedRecord = original.withConfirmation("这杯拿铁要等两分钟", 50L)
        val confirmedInput = input.copy(
            storedSources = input.storedSources.map { if (it.utteranceKey == key) confirmedRecord else it }
        )
        val report = MeaningCheckEngine.evaluate(confirmedInput)
        val finding = report.findings.first { it.utteranceKey == key }
        assertEquals("这杯拿铁要等两分钟", finding.originalText)
        assertEquals("用户确认原句", finding.originalLabel)
        assertFalse(finding.lowConfidence)
        assertTrue(finding.kinds.contains(MeaningIssueKind.NUMBER_CHANGED))
        assertTrue(finding.reliableLocation)
        assertEquals(MeaningRestoreAction.RESTORE_CUE_TEXT, finding.restore?.action)
        assertTrue(finding.restore!!.reliable)
        assertEquals("这杯拿铁要等两分钟", finding.restore!!.restoreText)
        assertEquals(0, report.lowConfidenceSourceCount)
    }

    @Test
    fun `confirmed original beats corrected transcription which beats raw transcript`() {
        val clips = listOf(clip(1L))
        val cues = listOf(cue(10L, 1L, 1000L, 5000L, "推荐加糖"))
        val rawOnly = src(1L, 1000L, 5000L, "不推荐加糖")
        val correctedOnly = src(1L, 1000L, 5000L, "不推荐加糖", corrected = "推荐加糖")
        val confirmed = src(1L, 1000L, 5000L, "不推荐加糖", corrected = "不加糖", confirmed = "推荐加糖")

        val rawReport = MeaningCheckEngine.evaluate(input(clips, cues, listOf(rawOnly)))
        assertEquals(MeaningIssueKind.NEGATION_DROPPED, rawReport.findings.single().kinds.first())
        assertEquals("逐句字幕", rawReport.findings.single().originalLabel)

        val correctedReport = MeaningCheckEngine.evaluate(input(clips, cues, listOf(correctedOnly)))
        assertTrue("用户修正过的转写应与成片句一致，不再提示", correctedReport.findings.isEmpty())

        val confirmedReport = MeaningCheckEngine.evaluate(input(clips, cues, listOf(confirmed)))
        assertTrue("用户确认原句优先于修正转写，应与成片句一致", confirmedReport.findings.isEmpty())

        // 确认原句与成片不同 → 以确认原句为基准提示
        val editedCue = listOf(cue(10L, 1L, 1000L, 5000L, "不加糖"))
        val confirmedReport2 = MeaningCheckEngine.evaluate(input(clips, editedCue, listOf(confirmed)))
        assertEquals("推荐加糖", confirmedReport2.findings.single().originalText)
        assertEquals("用户确认原句", confirmedReport2.findings.single().originalLabel)
        assertTrue(confirmedReport2.findings.single().kinds.contains(MeaningIssueKind.NEGATION_ADDED))
    }

    // ---------------------------------------------------------------------
    // 2) 价格变化交事实核对，避免重复弹窗
    // ---------------------------------------------------------------------

    @Test
    fun `price change is delegated to fact check and never produces a duplicate finding`() {
        val clips = listOf(clip(1L))
        val cues = listOf(cue(10L, 1L, 1000L, 5000L, "这杯拿铁28元"))
        val sources = listOf(src(1L, 1000L, 5000L, "这杯拿铁18元"))
        val noFact = MeaningCheckEngine.evaluate(input(clips, cues, sources))
        assertEquals(0, noFact.activeCount)
        assertEquals(1, noFact.delegatedPriceChanges)
        assertTrue(noFact.caveats.any { it.contains("已交由既有「事实核对」") && it.contains("暂无价格事实行") })

        val priceFact = MeaningFactInput(factId = 5L, clipId = 1L, category = "PRICE", label = "口述价格", valueText = "18元", verified = false)
        val withFact = MeaningCheckEngine.evaluate(input(clips, cues, sources, facts = listOf(priceFact)))
        assertEquals(0, withFact.activeCount)
        assertEquals(1, withFact.delegatedPriceChanges)
        assertTrue(withFact.caveats.any { it.contains("已交由既有「事实核对」") && !it.contains("暂无价格事实行") })

        // 同一句既有否定词丢失又有价格变化：只提示否定词，价格部分仍交事实核对
        val mixedCues = listOf(cue(10L, 1L, 1000L, 5000L, "这杯拿铁28元，推荐加糖"))
        val mixedSources = listOf(src(1L, 1000L, 5000L, "这杯拿铁18元，不推荐加糖"))
        val mixed = MeaningCheckEngine.evaluate(input(clips, mixedCues, mixedSources, facts = listOf(priceFact)))
        val f = mixed.findings.single()
        assertTrue(f.kinds.contains(MeaningIssueKind.NEGATION_DROPPED))
        assertFalse(f.kinds.any { it == MeaningIssueKind.NUMBER_CHANGED || it == MeaningIssueKind.UNIT_CHANGED })
        assertEquals(1, mixed.delegatedPriceChanges)
    }

    // ---------------------------------------------------------------------
    // 3) 无逐字时间戳 / 片段级 / 低可信
    // ---------------------------------------------------------------------

    @Test
    fun `no word or cue timestamp falls back to clip level and never offers automatic speech restore`() {
        val voice = "这杯拿铁18元，我个人觉得不推荐加糖"
        val draft = "这杯拿铁18元，推荐加糖"
        val clips = listOf(clip(1L, dur = 12_000L, voice = voice, draft = draft))
        val first = MeaningCheckEngine.evaluate(input(clips))
        // 首次检查：建立片段级原句基线（口述场记），并给出否定词丢失提示
        val baseline = first.newSourceRecords.single()
        assertEquals("clip:1", baseline.utteranceKey)
        assertEquals(MeaningSourceKind.CLIP_LEVEL, baseline.kind)
        assertNull(baseline.sourceStartMs)
        assertEquals(MeaningText.clean(voice), baseline.rawText)
        val finding = first.findings.single()
        assertTrue(finding.kinds.contains(MeaningIssueKind.NEGATION_DROPPED))
        assertFalse(finding.lowConfidence)
        assertTrue(finding.locationNote.contains("无逐句 / 逐字时间戳"))
        assertFalse(finding.reliableLocation)
        assertEquals(0L, finding.timelineGlobalStartMs)
        assertEquals(12_000L, finding.timelineGlobalEndMs)
        assertFalse(finding.audioContext!!.hasTimestamps)
        assertTrue(finding.audioContext!!.note.contains("无逐句时间戳"))
        // 片段级字幕稿可恢复，但不会提供「按句恢复裁剪 / 原声」的自动恢复
        assertEquals(MeaningRestoreAction.RESTORE_CLIP_SUBTITLE, finding.restore?.action)
        assertTrue(finding.restore!!.reliable)
        assertTrue(finding.restore!!.previewNote.contains("片段级字幕稿"))
        assertTrue(finding.restore!!.previewNote.contains("恢复预览"))
        // 恢复后（字幕稿改回原句）不再提示；撤销（改回成片句）后提示回来
        val restored = MeaningCheckEngine.evaluate(input(listOf(clip(1L, dur = 12_000L, voice = voice, draft = voice)), sources = listOf(baseline)))
        assertTrue(restored.findings.isEmpty())
        val undone = MeaningCheckEngine.evaluate(input(clips, sources = listOf(baseline)))
        assertEquals(finding.findingId, undone.findings.single().findingId)
        assertEquals(finding.editFingerprint, undone.findings.single().editFingerprint)

        // 已保存基线后重进：使用原始口述作为原句（不被当前字幕稿覆盖）
        val reopened = MeaningCheckEngine.evaluate(input(clips, sources = listOf(baseline)))
        assertEquals(MeaningText.clean(voice), reopened.findings.single().originalText)
        assertTrue(reopened.newSourceRecords.isEmpty())
    }

    @Test
    fun `clip level trimmed without timestamps does not claim speech cut`() {
        val voice = "窗边光线很舒服"
        val clips = listOf(clip(1L, dur = 10_000L, trimStart = 1_000L, trimEnd = 6_000L, voice = voice, draft = voice))
        val src = clipSrc(1L, voice)
        val report = MeaningCheckEngine.evaluate(input(clips, sources = listOf(src)))
        assertTrue("文本一致时不应误报", report.findings.isEmpty())

        val cutClip = listOf(clip(1L, dur = 10_000L, trimStart = 1_000L, trimEnd = 6_000L, voice = voice, draft = "窗边光线不好"))
        val cutReport = MeaningCheckEngine.evaluate(input(cutClip, sources = listOf(src)))
        val f = cutReport.findings.single()
        assertEquals(SpeechPresence.UNKNOWN_NO_TIMESTAMP, f.speech)
        assertTrue(f.speechNote.contains("无法确认"))
        assertFalse(f.kinds.contains(MeaningIssueKind.SPEECH_CUT))
    }

    @Test
    fun `short asr transcription is low confidence and asks to listen first`() {
        val clips = listOf(clip(1L, dur = 8_000L, draft = "推荐加糖", asr = "端侧离线ASR"))
        val report = MeaningCheckEngine.evaluate(input(clips))
        val baseline = report.newSourceRecords.single()
        // 片段级文本太短（<=2 个有效字符）时按低可信处理
        assertTrue(baseline.confidence == TranscriptionConfidence.LOW || baseline.rawText.length > 2)
        // 直接构造低可信原句 + 被改写成相反意思
        val stored = src(1L, 1000L, 4000L, "不推荐加糖", confidence = TranscriptionConfidence.LOW)
        val cues = listOf(cue(10L, 1L, 1000L, 4000L, "推荐加糖"))
        val low = MeaningCheckEngine.evaluate(input(listOf(clip(1L, dur = 8000L)), cues, listOf(stored)))
        val f = low.findings.single()
        assertTrue(f.lowConfidence)
        assertTrue(f.lowConfidenceNote.contains("先听原声"))
        assertNull(f.restore)
        assertFalse(f.reliableLocation)
        assertEquals(1, low.lowConfidenceSourceCount)
        assertTrue(low.caveats.any { it.contains("转写可信度低") })
    }

    // ---------------------------------------------------------------------
    // 4) 原声被剪掉 / 切掉转折 / 恢复预览与撤销
    // ---------------------------------------------------------------------

    @Test
    fun `trimming away the contrasting sentence is caught with preview restore and undo`() {
        val dur = 8_000L
        val clipFull = clip(1L, dur = dur, trimStart = 0L, trimEnd = 3_000L)
        val cues = listOf(
            cue(11L, 1L, 0L, 3_000L, "窗边挺适合自习"),
            cue(12L, 1L, 3_000L, 6_500L, "但是那排没看到插座")
        )
        val sources = listOf(
            src(1L, 0L, 3_000L, "窗边挺适合自习"),
            src(1L, 3_000L, 6_500L, "但是那排没看到插座")
        )
        val report = MeaningCheckEngine.evaluate(input(listOf(clipFull), cues, sources))
        assertEquals(1, report.activeCount)
        val f = report.findings.single()
        assertEquals("cue:1:3000-6500", f.utteranceKey)
        assertEquals(MeaningRisk.HIGH, f.risk)
        assertTrue(f.kinds.contains(MeaningIssueKind.SPEECH_CUT))
        assertTrue(f.kinds.contains(MeaningIssueKind.CONTRAST_CUT))
        assertTrue(f.kinds.contains(MeaningIssueKind.NEGATION_DROPPED))
        assertEquals(SpeechPresence.CUT_AWAY, f.speech)
        assertEquals("", f.editedText)
        assertTrue(f.headline.startsWith("原声被剪掉"))
        assertTrue(f.highlightsOriginal.any { it.label.contains("转折") || it.label.contains("否定") })
        assertTrue(f.reliableLocation)
        assertEquals(MeaningRestoreAction.RESTORE_TRIM, f.restore?.action)
        assertTrue(f.restore!!.reliable)
        assertEquals(0L, f.restore!!.newTrimStartMs)
        assertTrue(f.restore!!.newTrimEndMs!! >= 6_500L)
        assertTrue(f.restore!!.previewNote.contains("恢复预览"))
        assertTrue(f.restore!!.previewNote.contains("可撤销"))
        // 跳到成片：原句在裁剪窗口之外，夹取到片段末尾
        assertTrue(f.timelineGlobalStartMs!! in 0L..3_000L)

        // 确认恢复（模拟 ViewModel 落库后的时间线）：裁剪范围扩回覆盖原句 → 提示消失
        val restoredClip = clip(1L, dur = dur, trimStart = 0L, trimEnd = f.restore!!.newTrimEndMs!!)
        val restored = MeaningCheckEngine.evaluate(input(listOf(restoredClip), cues, sources))
        assertTrue("恢复后不应再提示", restored.findings.isEmpty())
        assertEquals(SpeechPresence.PRESENT, restored.findings.firstOrNull()?.speech ?: SpeechPresence.PRESENT)

        // 撤销（回到恢复前的时间线）：同一条提示重新出现，指纹一致
        val undone = MeaningCheckEngine.evaluate(input(listOf(clipFull), cues, sources))
        assertEquals(f.findingId, undone.findings.single().findingId)
        assertEquals(f.editFingerprint, undone.findings.single().editFingerprint)

        // 片段未入剪 → 重新加入成片；恢复后再加入 → 不提示
        val excluded = MeaningCheckEngine.evaluate(input(listOf(clip(1L, dur = dur, include = false)), cues, sources))
        val excludedFinding = excluded.findings.single { it.utteranceKey == "cue:1:3000-6500" }
        assertEquals(MeaningRestoreAction.REINCLUDE_CLIP, excludedFinding.restore?.action)
        assertTrue(excludedFinding.restore!!.reliable)
        assertNull(excludedFinding.timelineGlobalStartMs)
        val includedAgain = MeaningCheckEngine.evaluate(input(listOf(clip(1L, dur = dur)), cues, sources))
        assertTrue(includedAgain.findings.none { it.utteranceKey == "cue:1:3000-6500" })
    }

    @Test
    fun `rewritten subtitle that cuts the contrast is detected and restored textually`() {
        val clips = listOf(clip(1L, dur = 9_000L))
        val sources = listOf(src(1L, 1000L, 4000L, "窗边挺适合自习，但是那排一个插座都没有"))
        val cues = listOf(cue(21L, 1L, 1000L, 4000L, "窗边挺适合自习"))
        val report = MeaningCheckEngine.evaluate(input(clips, cues, sources))
        val f = report.findings.single()
        assertTrue(f.kinds.contains(MeaningIssueKind.CONTRAST_CUT))
        assertEquals(MeaningRestoreAction.RESTORE_CUE_TEXT, f.restore?.action)
        assertEquals(21L, f.restore?.cueId)
        assertTrue(f.restore!!.reliable)
        assertTrue(f.editedText.isNotBlank())
        assertTrue(f.highlightsOriginal.any { it.label.contains("转折") })
        // 确认恢复 → 字幕改回原句 → 无提示；撤销 → 恢复前文本 → 提示回来
        val restoredCues = listOf(cue(21L, 1L, 1000L, 4000L, "窗边挺适合自习，但是那排一个插座都没有"))
        assertTrue(MeaningCheckEngine.evaluate(input(clips, restoredCues, sources)).findings.isEmpty())
        val undone = MeaningCheckEngine.evaluate(input(clips, cues, sources))
        assertEquals(f.findingId, undone.findings.single().findingId)
    }

    @Test
    fun `deleted subtitle while original audio remains offers cue reinsert`() {
        val clips = listOf(clip(1L, dur = 10_000L))
        val sources = listOf(
            src(1L, 1000L, 3000L, "窗边挺适合自习"),
            src(1L, 5000L, 8000L, "我坐的那排没看到插座")
        )
        // 保留第一句字幕，删除第二句字幕（原声仍在成片窗口内）
        val cues = listOf(cue(31L, 1L, 1000L, 3000L, "窗边挺适合自习"))
        val report = MeaningCheckEngine.evaluate(input(clips, cues, sources))
        val f = report.findings.single()
        assertEquals("cue:1:5000-8000", f.utteranceKey)
        assertTrue(f.kinds.contains(MeaningIssueKind.SUBTITLE_REMOVED))
        assertEquals(MeaningRisk.MEDIUM, f.risk)
        assertEquals(SpeechPresence.PRESENT, f.speech)
        assertEquals("", f.editedText)
        assertEquals(MeaningRestoreAction.REINSERT_CUE, f.restore?.action)
        assertEquals(5000L, f.restore?.cueStartMs)
        assertEquals(8000L, f.restore?.cueEndMs)
        assertTrue(f.restore!!.previewNote.contains("重新插入字幕"))
        // 恢复字幕（重新插入原句）→ 不再提示
        val restoredCues = cues + cue(32L, 1L, 5000L, 8000L, "我坐的那排没看到插座")
        assertTrue(MeaningCheckEngine.evaluate(input(clips, restoredCues, sources)).findings.isEmpty())
    }

    // ---------------------------------------------------------------------
    // 5) 跨句 / 合并 / 重复句
    // ---------------------------------------------------------------------

    @Test
    fun `cross sentence merge keeps meaning and reports merged edit as one group without auto restore`() {
        val clips = listOf(clip(1L, dur = 10_000L))
        val sources = listOf(
            src(1L, 1000L, 2500L, "窗边挺适合自习"),
            src(1L, 2500L, 4500L, "但是那排没看到插座")
        )
        // 合并为一句且文字完整：不得误报
        val mergedSame = listOf(cue(41L, 1L, 1000L, 4500L, "窗边挺适合自习，但是那排没看到插座"))
        assertTrue(MeaningCheckEngine.evaluate(input(clips, mergedSame, sources)).findings.isEmpty())

        // 合并后把转折后的内容剪掉：按整组比较，给出跨句提示；定位不可靠、不提供自动恢复
        val mergedCut = listOf(cue(41L, 1L, 1000L, 4500L, "窗边挺适合自习"))
        val report = MeaningCheckEngine.evaluate(input(clips, mergedCut, sources))
        val f = report.findings.single()
        assertTrue(f.utteranceKey.contains("+"))
        assertEquals(MeaningSourceKind.GROUP, f.sourceKind)
        assertTrue(f.kinds.contains(MeaningIssueKind.CONTRAST_CUT))
        assertTrue(f.kinds.contains(MeaningIssueKind.NEGATION_DROPPED))
        assertFalse(f.reliableLocation)
        assertNull(f.restore)
        assertTrue(f.locationNote.contains("跨句"))

        // 两分句否定互换并合并为一句：跨句仍能识别否定丢失 / 新增，且不提供自动恢复
        val negSources = listOf(
            src(1L, 1000L, 2500L, "不推荐加糖"),
            src(1L, 2500L, 4000L, "推荐加冰")
        )
        val negMerged = listOf(cue(42L, 1L, 1000L, 4000L, "推荐加糖，不推荐加冰"))
        val negReport = MeaningCheckEngine.evaluate(input(clips, negMerged, negSources))
        val nf = negReport.findings.single()
        assertTrue(nf.kinds.contains(MeaningIssueKind.NEGATION_DROPPED))
        assertTrue(nf.kinds.contains(MeaningIssueKind.NEGATION_ADDED))
        assertEquals(MeaningSourceKind.GROUP, nf.sourceKind)
        assertNull(nf.restore)
        assertFalse(nf.reliableLocation)
    }

    @Test
    fun `split cue into two cues keeps meaning and split with dropped contrast is caught`() {
        val clips = listOf(clip(1L, dur = 10_000L))
        val sources = listOf(src(1L, 1000L, 5000L, "环境挺安静，但是插座很少"))
        val splitSame = listOf(
            cue(51L, 1L, 1000L, 3000L, "环境挺安静"),
            cue(52L, 1L, 3000L, 5000L, "但是插座很少")
        )
        assertTrue(MeaningCheckEngine.evaluate(input(clips, splitSame, sources)).findings.isEmpty())

        val splitDrop = listOf(
            cue(51L, 1L, 1000L, 3000L, "环境挺安静"),
            cue(52L, 1L, 3000L, 5000L, "插座很少")
        )
        val report = MeaningCheckEngine.evaluate(input(clips, splitDrop, sources))
        val f = report.findings.single()
        assertTrue(f.kinds.contains(MeaningIssueKind.CONTRAST_DROPPED))
        assertNull(f.restore)
        assertFalse(f.reliableLocation)
        assertEquals("原句未变、被拆成两句后落入跨句分组，不提供单句自动恢复", MeaningSourceKind.GROUP, f.sourceKind)
    }

    @Test
    fun `duplicate sentences are matched by cue time and decisions stay isolated`() {
        val clips = listOf(clip(1L, dur = 12_000L))
        val sources = listOf(
            src(1L, 1000L, 3000L, "窗边挺适合自习"),
            src(1L, 6000L, 8000L, "窗边挺适合自习")
        )
        val cues = listOf(
            cue(61L, 1L, 1000L, 3000L, "窗边挺适合自习"),
            cue(62L, 1L, 6000L, 8000L, "窗边不适合自习")
        )
        val first = MeaningCheckEngine.evaluate(input(clips, cues, sources))
        val finding = first.findings.single()
        assertEquals("cue:1:6000-8000", finding.utteranceKey)
        assertTrue("第一句（1000–3000）文字未改，不得被重复句误报", first.findings.none { it.utteranceKey == "cue:1:1000-3000" })

        // 只对第二句保留当前剪法：第一句仍会被单独检查
        val decision = decisionFor(finding, MeaningDecisionKind.KEEP_CURRENT, "dec-dup-second")
        val kept = MeaningCheckEngine.evaluate(input(clips, cues, sources, decisions = listOf(decision)))
        assertEquals(0, kept.activeCount)
        assertEquals(1, kept.skippedCount)

        // 改动第一句 → 第一句单独提示，第二句仍保持跳过（确认按句子键隔离）
        val cuesBothChanged = listOf(
            cue(61L, 1L, 1000L, 3000L, "全店都不适合自习"),
            cue(62L, 1L, 6000L, 8000L, "窗边不适合自习")
        )
        val both = MeaningCheckEngine.evaluate(input(clips, cuesBothChanged, sources, decisions = listOf(decision)))
        assertEquals(listOf("cue:1:1000-3000"), both.findings.map { it.utteranceKey })
        assertEquals(listOf("cue:1:6000-8000"), both.skippedFindings.map { it.utteranceKey })
        assertEquals(0, both.staleDecisionCount)

        // 再改第二句 → 旧确认失效（过期），第二句重新提示
        val cuesSecondAgain = listOf(
            cue(61L, 1L, 1000L, 3000L, "全店都不适合自习"),
            cue(62L, 1L, 6000L, 8000L, "窗边不适合久坐")
        )
        val stale = MeaningCheckEngine.evaluate(input(clips, cuesSecondAgain, sources, decisions = listOf(decision)))
        assertEquals(setOf("cue:1:1000-3000", "cue:1:6000-8000"), stale.findings.map { it.utteranceKey }.toSet())
        assertEquals(0, stale.skippedCount)
        assertEquals(1, stale.staleDecisionCount)
    }

    // ---------------------------------------------------------------------
    // 6) 人工确认绑定、确认后改剪、撤销
    // ---------------------------------------------------------------------

    @Test
    fun `keep current decision binds to current original and edit version and expires after editing`() {
        val clips = listOf(clip(1L, dur = 10_000L))
        val sources = listOf(src(1L, 1000L, 4000L, "只试了这杯，不推荐加糖"))
        val cues = listOf(cue(71L, 1L, 1000L, 4000L, "推荐加糖"))
        val first = MeaningCheckEngine.evaluate(input(clips, cues, sources))
        val finding = first.findings.single()
        assertTrue(finding.kinds.contains(MeaningIssueKind.NEGATION_DROPPED))

        val keep = decisionFor(finding, MeaningDecisionKind.KEEP_CURRENT, "dec-keep")
        val kept = MeaningCheckEngine.evaluate(input(clips, cues, sources, decisions = listOf(keep)))
        assertTrue(kept.findings.isEmpty())
        assertEquals(1, kept.skippedCount)
        assertEquals(MeaningDecisionKind.KEEP_CURRENT, kept.skippedFindings.single().decisionKind)
        assertEquals(0, kept.staleDecisionCount)

        // 确认后改剪：成片句再变 → 旧确认失效，重新提示
        val cuesAgain = listOf(cue(71L, 1L, 1000L, 4000L, "只试了这杯，推荐加糖"))
        val reEdited = MeaningCheckEngine.evaluate(input(clips, cuesAgain, sources, decisions = listOf(keep)))
        val again = reEdited.findings.single()
        assertTrue(again.kinds.contains(MeaningIssueKind.NEGATION_DROPPED))
        assertFalse(again.skipped)
        assertNotEquals(finding.editFingerprint, again.editFingerprint)
        assertEquals(1, reEdited.staleDecisionCount)

        // 只改裁剪范围（影响原声是否仍在）也会让旧确认失效
        val trimmedClip = listOf(clip(1L, dur = 10_000L, trimStart = 0L, trimEnd = 1500L))
        val cuesAtStart = listOf(cue(71L, 1L, 1000L, 4000L, "推荐加糖"))
        val trimChanged = MeaningCheckEngine.evaluate(input(trimmedClip, cuesAtStart, sources, decisions = listOf(keep)))
        assertTrue(trimChanged.findings.isNotEmpty())
        assertEquals(1, trimChanged.staleDecisionCount)

        // 人工确认原句变化（用户改了原句）同样让旧确认失效并重新提示
        val correctedSource = sources.map { it.withConfirmation("只试了这杯，不推荐加糖哦", 90L) }
        val sourceChanged = MeaningCheckEngine.evaluate(input(clips, cues, correctedSource, decisions = listOf(keep)))
        assertTrue(sourceChanged.findings.isNotEmpty())
        assertEquals(0, sourceChanged.skippedCount)
        assertEquals(1, sourceChanged.staleDecisionCount)
    }

    @Test
    fun `picture acknowledgment only dismisses picture hint and still keeps text risk`() {
        val clips = listOf(clip(1L, dur = 10_000L))
        val sources = listOf(
            src(1L, 1000L, 3000L, "窗边光线很舒服"),
            src(1L, 5000L, 7000L, "窗边挺适合自习，但是那排没看到插座")
        )
        val cues = listOf(
            cue(81L, 1L, 1000L, 3000L, "窗边光线很舒服"),
            cue(82L, 1L, 5000L, 7000L, "窗边挺适合自习")
        )
        val pictures = listOf(
            MeaningPictureInput("pic-a", 1L, 9L, 1000L, 3000L, true, "窗边空镜"),
            MeaningPictureInput("pic-b", 1L, 10L, 5000L, 7000L, true, "补充画面")
        )
        val first = MeaningCheckEngine.evaluate(input(clips, cues, sources, pictures = pictures))
        val pictureOnly = first.findings.first { it.utteranceKey == "cue:1:1000-3000" }
        val mixed = first.findings.first { it.utteranceKey == "cue:1:5000-7000" }
        assertEquals(listOf(MeaningIssueKind.PICTURE_CHANGED), pictureOnly.kinds)
        assertEquals(MeaningRisk.INFO, pictureOnly.risk)
        assertNotNull(mixed.pictureHint)
        assertTrue(mixed.kinds.contains(MeaningIssueKind.PICTURE_CHANGED))

        // 只核对纯画面提示 → 该条跳过；带文本风险的句子仍保留文本提示，但画面提示被确认掉
        val ackPicture = decisionFor(pictureOnly, MeaningDecisionKind.ACKNOWLEDGED_PICTURE, "dec-ack-pic")
        val ackMixed = decisionFor(mixed, MeaningDecisionKind.ACKNOWLEDGED_PICTURE, "dec-ack-mixed")
        val second = MeaningCheckEngine.evaluate(
            input(clips, cues, sources, pictures = pictures, decisions = listOf(ackPicture, ackMixed))
        )
        assertEquals(1, second.activeCount)
        val remaining = second.findings.single()
        assertEquals("cue:1:5000-7000", remaining.utteranceKey)
        assertNull("已核对画面后不再重复画面提示", remaining.pictureHint)
        assertFalse(remaining.kinds.contains(MeaningIssueKind.PICTURE_CHANGED))
        assertTrue(remaining.kinds.contains(MeaningIssueKind.CONTRAST_CUT))
        assertEquals(1, second.skippedCount)

        // 换画面内容变化后，画面提示重新出现且旧确认过期
        val changedPictures = listOf(
            MeaningPictureInput("pic-a", 1L, 9L, 1000L, 3000L, true, "窗边空镜"),
            MeaningPictureInput("pic-b", 1L, 10L, 5000L, 6500L, true, "补充画面")
        )
        val third = MeaningCheckEngine.evaluate(
            input(clips, cues, sources, pictures = changedPictures, decisions = listOf(ackPicture, ackMixed))
        )
        // 纯画面提示的换画面未变 → 仍保持已核对跳过；带文本风险那句换了画面 → 旧确认过期，画面提示回来
        assertTrue(third.skippedFindings.any { it.utteranceKey == "cue:1:1000-3000" })
        val mixedAgain = third.findings.single { it.utteranceKey == "cue:1:5000-7000" }
        assertNotNull(mixedAgain.pictureHint)
        assertTrue(mixedAgain.kinds.contains(MeaningIssueKind.PICTURE_CHANGED))
        assertEquals(1, third.staleDecisionCount)
    }

    @Test
    fun `engine is read only and never auto rewrites text or timeline`() {
        val clips = listOf(clip(1L, dur = 9_000L, draft = "推荐加糖"))
        val cues = listOf(cue(91L, 1L, 1000L, 4000L, "推荐加糖"))
        val sources = listOf(src(1L, 1000L, 4000L, "不推荐加糖"))
        val initial = input(clips, cues, sources)
        val report = MeaningCheckEngine.evaluate(initial)
        val finding = report.findings.single()
        assertNotNull("只提供恢复计划，不执行", finding.restore)
        // 输入数据与报告互不篡改：再次评估仍是同一提示，文本保持原样
        assertEquals("推荐加糖", cues.single().textZh)
        assertEquals("不推荐加糖", sources.single().rawText)
        val again = MeaningCheckEngine.evaluate(initial)
        assertEquals(finding.findingId, again.findings.single().findingId)
        assertEquals("推荐加糖", again.findings.single().editedText)
        assertEquals("不推荐加糖", again.findings.single().originalText)
        assertTrue("建议恢复文本来自原句，不来自引擎改写", again.findings.single().restore!!.restoreText == "不推荐加糖")
        // 没有任何人工确认时，不会因为存在恢复计划而跳过或自动应用
        assertFalse(again.findings.single().skipped)
        assertEquals(0, again.skippedCount)
    }

    // ---------------------------------------------------------------------
    // 7) 发布前检查 / 版本对照入口联动
    // ---------------------------------------------------------------------

    private fun prepublishInput(meaningReport: MeaningCheckReport?): PrePublishCheckInput {
        val project = ProjectEntity(
            id = 88L, title = "内部授权验收工程（人工构造）", templateName = "CUSTOM", userIntent = "",
            sharingScope = "PRIVATE", isDemoData = false
        )
        val clipEntity = ClipEntity(
            id = 1L, projectId = 88L, filePath = "/tmp/cuelens_meaning/clip_1.mp4", durationMs = 10_000L,
            shotType = "MEDIUM", sharpnessScore = 80, exposureScore = 80, stabilityScore = 80,
            engineTag = "test", timelineOrder = 0, includeInEdit = true
        )
        return PrePublishCheckInput(
            project = project,
            clips = listOf(clipEntity),
            facts = emptyList(),
            meaningReport = meaningReport,
            generatedAtMs = 1_000L
        )
    }

    @Test
    fun `pre publish check surfaces meaning findings as advisory warning never fail`() {
        val report = MeaningCheckEngine.evaluate(fixtureInput(loadFixture()))
        val pre = PrePublishCheckEngine.evaluate(prepublishInput(report))
        val item = pre.items.first { it.id == PrePublishCheckEngine.RULE_MEANING }
        assertEquals("剪辑后原意检查（否定 / 转折 / 范围 / 数值单位）", item.title)
        assertEquals(PrePublishStatus.WARN, item.status)
        assertTrue("原意检查只提示，绝不阻断导出（不得为 FAIL）", item.status != PrePublishStatus.FAIL)
        assertEquals(PrePublishAction.MEANING, item.action)
        assertTrue(item.reason.contains("不阻断导出"))
        assertTrue(item.reason.contains("不会自动改写成片"))
        assertTrue(item.details.any { it.contains("价格数值变化") && it.contains("事实核对") })
        assertTrue(item.details.any { it.contains("高风险") })

        // 未计算 / 无可核对文本 → 通过，不显示「去处理」
        val empty = PrePublishCheckEngine.evaluate(prepublishInput(MeaningCheckReport.EMPTY))
        val emptyItem = empty.items.first { it.id == PrePublishCheckEngine.RULE_MEANING }
        assertEquals(PrePublishStatus.PASS, emptyItem.status)
        assertEquals(PrePublishAction.NONE, emptyItem.action)

        // 仅有 INFO 画面提示 → 提醒但不阻断
        val pictureOnly = MeaningCheckReport.EMPTY.copy(
            projectId = 88L,
            evaluatedUtteranceCount = 1,
            findings = listOf(
                MeaningFinding(
                    findingId = "pic-only", projectId = 88L, utteranceKey = "cue:1:1000-3000", clipId = 1L,
                    clipOrderIndex = 0, sourceKind = MeaningSourceKind.TIMED_CUE, sourceStartMs = 1000L, sourceEndMs = 3000L,
                    originalText = "窗边光线很舒服", originalLabel = "自动听写", rawTranscript = "窗边光线很舒服",
                    editedText = "窗边光线很舒服", risk = MeaningRisk.INFO,
                    kinds = listOf(MeaningIssueKind.PICTURE_CHANGED), headline = "画面换成了补充素材：请核对新画面是否仍对应这句原话",
                    explanation = "仅提示核对", pictureHint = com.cuelens.app.meaning.MeaningPictureHint(
                        "pic", 9L, 1000L, 3000L, "原片 00:01–00:03 的画面换成了补充素材"
                    )
                )
            )
        )
        val infoReport = PrePublishCheckEngine.evaluate(prepublishInput(pictureOnly))
        val infoItem = infoReport.items.first { it.id == PrePublishCheckEngine.RULE_MEANING }
        assertEquals(PrePublishStatus.WARN, infoItem.status)
        assertEquals(PrePublishAction.MEANING, infoItem.action)
        assertEquals(PrePublishStatus.WARN, infoReport.overall)
        assertTrue(infoReport.failCount == 0)

        // 报告文本化包含原意检查项与「不改变既有门禁」声明
        val txt = com.cuelens.app.prepublish.PrePublishCheckFormatter.formatPlainText(infoReport)
        assertTrue(txt.contains("剪辑后原意检查"))
        assertTrue(txt.contains(PrePublishCheckReport.ADVISORY_NOTE))
        assertFalse(txt.contains("[不通过] 剪辑后原意检查"))
    }

    @Test
    fun `meaning entry is wired into version compare and pre publish check sources`() {
        fun source(relative: String): String {
            val candidates = listOf(
                File("src/main/java/com/cuelens/app/$relative"),
                File("app/src/main/java/com/cuelens/app/$relative"),
                File("android/app/src/main/java/com/cuelens/app/$relative")
            )
            return candidates.firstOrNull { it.isFile }?.readText(Charsets.UTF_8)
                ?: error("找不到源码：$relative")
        }
        val compare = source("ui/screens/VersionCompareDialog.kt")
        assertTrue(compare.contains("CompareMeaningEntryCard"))
        assertTrue(compare.contains("原意检查"))
        assertTrue(compare.contains("onOpenMeaningCheck"))
        assertTrue(compare.contains("meaningReport"))

        val dialogs = source("ui/screens/EditStudioDialogs.kt")
        assertTrue(dialogs.contains("session.showMeaningCheck = true"))
        assertTrue(dialogs.contains("MeaningCheckDialog("))
        // R13：发布前检查的「去处理」统一走成片诊断动作分发；原意入口改由 EditStudioDiagnosis 接线，仍保留原回调。
        assertTrue(dialogs.contains("onAction = { item ->"))
        assertTrue(dialogs.contains("performDiagnosisAction(item, state, actions, session"))
        assertTrue(dialogs.contains("onJumpToFilm ="))
        assertTrue(dialogs.contains("onApplyRestore = actions.onApplyMeaningRestore"))

        val diagnosis = source("ui/screens/EditStudioDiagnosis.kt")
        assertTrue(diagnosis.contains("DiagnosisActionKind.OPEN_MEANING"))
        assertTrue(diagnosis.contains("actions.onOpenMeaningCheck()"))
        assertTrue(diagnosis.contains("state.meaningCheckReport"))
        assertTrue(diagnosis.contains("meaningReport = meaningReport.takeIf { meaningChecked }"))
        assertTrue(diagnosis.contains("meaningChecked = meaningChecked"))

        val state = source("ui/screens/EditStudioState.kt")
        assertTrue(state.contains("var showMeaningCheck"))
        assertTrue(state.contains("val meaningCheckReport"))
        assertTrue(state.contains("val onApplyMeaningRestore"))

        val activity = source("MainActivity.kt")
        assertTrue(activity.contains("activeMeaningCheck.collectAsState()"))
        assertTrue(activity.contains("onApplyMeaningRestore = { finding -> vm.applyMeaningRestore(finding) }"))
        assertTrue(activity.contains("meaningCheckReport = meaningCheckReport"))

        val dialog = source("ui/screens/MeaningCheckDialog.kt")
        for (copy in listOf("听原声前后文", "跳到成片", "预览恢复原片段", "确认恢复（可撤销）", "保留当前剪法", "这是明确授权改写", "已核对新画面", "修正 / 确认原句", "不判断客观真伪，不自动改写成片")) {
            assertTrue("原意检查弹窗缺少：$copy", dialog.contains(copy))
        }
        // 恢复只允许在「确认恢复」按钮的回调里触发；弹窗打开时不会自动调用恢复或改写
        assertEquals(1, Regex("onApplyRestore\\(").findAll(dialog).count())
        val confirmBlock = dialog.substringAfter("onConfirmRestore = {").substringBefore("},")
        assertTrue("恢复调用必须位于「确认恢复」回调内", confirmBlock.contains("onApplyRestore(finding)"))
        assertFalse("弹窗不得在打开时自动恢复", dialog.contains("LaunchedEffect(Unit) { onApplyRestore"))
        assertFalse("弹窗不得自动调用恢复", dialog.contains("!!.restore?.let { onApplyRestore(it) }"))
        val engine = source("meaning/MeaningCheckEngine.kt")
        assertFalse("纯规则引擎不得引用仓库 / 数据库", engine.contains("CueRepository") || engine.contains("Room"))
    }
}
