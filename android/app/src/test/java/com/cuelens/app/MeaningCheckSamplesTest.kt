package com.cuelens.app

import com.cuelens.app.meaning.MeaningCheckEngine
import com.cuelens.app.meaning.MeaningClipInput
import com.cuelens.app.meaning.MeaningCueInput
import com.cuelens.app.meaning.MeaningDecision
import com.cuelens.app.meaning.MeaningDecisionKind
import com.cuelens.app.meaning.MeaningInput
import com.cuelens.app.meaning.MeaningOrigin
import com.cuelens.app.meaning.MeaningRisk
import com.cuelens.app.meaning.MeaningRuleEngine
import com.cuelens.app.meaning.MeaningSourceKind
import com.cuelens.app.meaning.MeaningSourceRecord
import com.cuelens.app.meaning.TranscriptionConfidence
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 任务卡 08 · 标注样本集回归（24 对人工构造样本：12 对高风险 + 12 对合理精简）。
 *
 * - 高风险 12 对：规则必须命中（不得漏报），且至少命中预期规则之一并判为高风险；
 * - 合理精简 10 对（错别字 / 同义压缩 / 口癖精简 / 等价数值单位）：规则不得误报；
 * - 明确授权改写 2 对：规则本身会提示，但人工确认「明确授权改写」后引擎必须跳过且不再提示（反例）。
 *
 * 样本全部为**人工构造**（见 sample meta.constructed = true），用于可复现回归，不代表真实场景分布。
 */
class MeaningCheckSamplesTest {

    data class Sample(
        val id: String,
        val group: String,
        val original: String,
        val edited: String,
        val expectedKinds: List<String>,
        val expectedRisk: String,
        val note: String,
        val authorizedRewrite: Boolean
    )

    private fun loadSamples(): List<Sample> {
        val stream = javaClass.classLoader?.getResourceAsStream("meaning/labeled_samples.json")
            ?: error("缺少标注样本资源 meaning/labeled_samples.json")
        val text = stream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        val root = JSONObject(text)
        val meta = root.getJSONObject("meta")
        assertTrue("样本集必须注明人工构造", meta.optBoolean("constructed", false))
        assertEquals("人工构造", meta.optString("source"))
        val arr = root.getJSONArray("samples")
        val out = mutableListOf<Sample>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val kinds = mutableListOf<String>()
            val kArr = o.optJSONArray("expectedKinds")
            if (kArr != null) for (j in 0 until kArr.length()) kinds += kArr.getString(j)
            out += Sample(
                id = o.getString("id"),
                group = o.getString("group"),
                original = o.getString("original"),
                edited = o.getString("edited"),
                expectedKinds = kinds,
                expectedRisk = o.optString("expectedRisk", "NONE"),
                note = o.optString("note", ""),
                authorizedRewrite = o.optBoolean("authorizedRewrite", false)
            )
        }
        return out
    }

    /** 构造一对「已登记原句 + 当前字幕句」的最小工程输入（原片 10 秒，句级时间码 1–6 秒，无逐字时间戳）。 */
    private fun baseInput(sample: Sample): MeaningInput {
        val clip = MeaningClipInput(
            clipId = 1L, timelineOrder = 0, filePath = "/tmp/meaning_sample.mp4",
            durationMs = 10_000L, trimStartMs = 0L, trimEndMs = 10_000L, includeInEdit = true,
            voiceNote = "", subtitleDraft = sample.edited
        )
        val source = MeaningSourceRecord(
            projectId = 7L, utteranceKey = "cue:1:1000-6000", clipId = 1L, kind = MeaningSourceKind.TIMED_CUE,
            sourceStartMs = 1_000L, sourceEndMs = 6_000L, rawText = sample.original,
            origin = MeaningOrigin.SUBTITLE_CUE, confidence = TranscriptionConfidence.MEDIUM,
            hasWordTimestamps = false, createdAtMs = 1L, updatedAtMs = 1L
        )
        return MeaningInput(
            projectId = 7L,
            projectTitle = "任务卡08标注样本工程（人工构造）",
            clips = listOf(clip),
            cues = listOf(MeaningCueInput(cueId = 11L, clipId = 1L, startMs = 1_000L, endMs = 6_000L, textZh = sample.edited)),
            storedSources = listOf(source),
            nowMs = 10_000L
        )
    }

    private fun evaluateWithDecision(sample: Sample, kind: MeaningDecisionKind?): Pair<Int, Int> {
        val input = baseInput(sample)
        val first = MeaningCheckEngine.evaluate(input)
        if (kind == null) return first.activeCount to first.skippedCount
        val finding = first.findings.firstOrNull() ?: return first.activeCount to first.skippedCount
        val decision = MeaningDecision(
            decisionId = "dec-sample-${sample.id}",
            projectId = 7L,
            utteranceKey = finding.utteranceKey,
            kind = kind,
            boundSourceText = finding.originalText,
            boundEditFingerprint = finding.editFingerprint,
            createdAtMs = 20_000L
        )
        val second = MeaningCheckEngine.evaluate(input.copy(decisions = listOf(decision)))
        return second.activeCount to second.skippedCount
    }

    @Test
    fun `sample set is human constructed with 24 pairs split 12 high risk and 12 reasonable`() {
        val samples = loadSamples()
        assertEquals(24, samples.size)
        assertEquals(12, samples.count { it.group == "high_risk" })
        assertEquals(12, samples.count { it.group == "reasonable" })
        assertEquals(2, samples.count { it.authorizedRewrite })
        assertTrue(samples.map { it.id }.distinct().size == samples.size)
        // 任务卡两个示例必须原样在样本集中
        assertTrue(samples.any { it.original == "只试了这杯，不推荐加糖" && it.edited == "推荐加糖" })
        assertTrue(samples.any { it.original == "我坐的那排没看到插座" && it.edited == "全店都没插座" })
    }

    @Test
    fun `high risk samples are never missed and reasonable samples are not false alarmed`() {
        val samples = loadSamples()
        val high = samples.filter { it.group == "high_risk" }
        val reasonable = samples.filter { it.group == "reasonable" && !it.authorizedRewrite }

        val missed = mutableListOf<String>()
        val wrongRisk = mutableListOf<String>()
        high.forEach { s ->
            val outcome = MeaningRuleEngine.compare(s.original, s.edited)
            if (!outcome.hasFinding || outcome.kinds.none { it.name in s.expectedKinds }) {
                missed += "${s.id}（期望 ${s.expectedKinds}，实际 ${outcome.kinds.map { it.name }}）"
            } else if (outcome.risk != MeaningRisk.HIGH) {
                wrongRisk += "${s.id}（实际风险 ${outcome.risk}）"
            }
        }
        assertTrue("漏报：$missed", missed.isEmpty())
        assertTrue("高风险样本风险等级不符：$wrongRisk", wrongRisk.isEmpty())

        val falseAlarms = mutableListOf<String>()
        reasonable.forEach { s ->
            val outcome = MeaningRuleEngine.compare(s.original, s.edited)
            if (outcome.hasFinding) {
                falseAlarms += "${s.id}（误报 ${outcome.kinds.map { it.name }}：${outcome.explanations.joinToString(" | ")}）"
            }
        }
        assertTrue("误报：$falseAlarms", falseAlarms.isEmpty())

        // 报告口径：12 / 12 高风险命中（漏报 0），10 / 10 合理精简不误报（误报 0）
        assertEquals(12, high.size)
        assertEquals(10, reasonable.size)
    }

    @Test
    fun `high risk sample kinds include the expected explainable rules`() {
        val samples = loadSamples().filter { it.group == "high_risk" }
        samples.forEach { s ->
            val outcome = MeaningRuleEngine.compare(s.original, s.edited)
            s.expectedKinds.forEach { expected ->
                assertTrue(
                    "${s.id} 期望命中 $expected，实际 ${outcome.kinds.map { it.name }}",
                    outcome.kinds.any { it.name == expected }
                )
            }
            assertTrue("${s.id} 缺少可解释说明", outcome.explanations.isNotEmpty())
            assertTrue("${s.id} 缺少变化词高亮", outcome.highlightsOriginal.isNotEmpty() || outcome.highlightsEdited.isNotEmpty())
        }
    }

    @Test
    fun `authorized rewrite reasonable samples are skipped by explicit human decision`() {
        val samples = loadSamples().filter { it.authorizedRewrite }
        assertEquals(2, samples.size)
        samples.forEach { s ->
            // 规则层面本来会提示（否则这个反例没有意义）
            val rule = MeaningRuleEngine.compare(s.original, s.edited)
            assertTrue("${s.id} 作为授权改写反例，规则层面应有提示", rule.hasFinding)
            // 人工明确授权改写 → 引擎不再展示提示，计入已跳过
            val (active, skipped) = evaluateWithDecision(s, MeaningDecisionKind.AUTHORIZED_REWRITE)
            assertEquals("${s.id} 授权改写后仍有活动提示", 0, active)
            assertEquals("${s.id} 未计入已跳过", 1, skipped)
        }
    }

    @Test
    fun `authorized rewrite decision only binds current original and current edit version`() {
        val sample = loadSamples().first { it.id == "R11" }
        val input = baseInput(sample)
        val first = MeaningCheckEngine.evaluate(input)
        val finding = first.findings.single()
        val decision = MeaningDecision(
            decisionId = "dec-r11",
            projectId = 7L,
            utteranceKey = finding.utteranceKey,
            kind = MeaningDecisionKind.AUTHORIZED_REWRITE,
            boundSourceText = finding.originalText,
            boundEditFingerprint = finding.editFingerprint,
            createdAtMs = 20_000L
        )
        // 授权只对当前剪辑版本生效；改成另一版文案后重新出现提示，且旧确认计为过期
        val editedAgain = input.copy(
            cues = listOf(MeaningCueInput(cueId = 11L, clipId = 1L, startMs = 1_000L, endMs = 6_000L, textZh = "窗边适合自习，插座全店都没有"))
        )
        val second = MeaningCheckEngine.evaluate(editedAgain.copy(decisions = listOf(decision)))
        assertTrue("改动后应重新计算并提示", second.activeCount >= 1)
        assertEquals(0, second.skippedCount)
        assertEquals(1, second.staleDecisionCount)
    }
}
