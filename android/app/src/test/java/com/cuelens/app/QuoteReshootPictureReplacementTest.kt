package com.cuelens.app

import com.cuelens.app.capture.CaptureJournalStore
import com.cuelens.app.capture.CaptureSessionEngine
import com.cuelens.app.capture.CaptureStage
import com.cuelens.app.cloud.ReadingLine
import com.cuelens.app.cloud.readingTimeline
import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.EditCommitOrchestrator
import com.cuelens.app.data.EditCommitOrchestrator.CaptureProbeResult
import com.cuelens.app.data.EditCommitOrchestrator.CaptureSaveOutcome
import com.cuelens.app.data.EditCommitOrchestrator.CaptureSaveRequest
import com.cuelens.app.data.EditCommitOrchestrator.ReshootApplyOutcome
import com.cuelens.app.data.InMemoryKeyValueStore
import com.cuelens.app.data.KeyValueStore
import com.cuelens.app.data.ProjectEntity
import com.cuelens.app.data.SubtitleCueEntity
import com.cuelens.app.data.resolvePictureReplacementHistoryTarget
import com.cuelens.app.history.TimelineStepExtras
import com.cuelens.app.model.ShotType
import com.cuelens.app.privacy.SensitiveRedactionRules
import com.cuelens.app.privacy.SensitiveScanInfo
import com.cuelens.app.quote.QuotePictureEngine
import com.cuelens.app.quote.QuoteReshootEngine
import com.cuelens.app.quote.QuoteReshootEngine.ReturnReason
import com.cuelens.app.quote.QuoteReshootEngine.ReturnStatus
import com.cuelens.app.quote.QuoteReshootPictureEngine
import com.cuelens.app.quote.QuoteReshootPictureEngine.ConfirmOutcome
import com.cuelens.app.replace.PictureFitMode
import com.cuelens.app.replace.PictureReplacementAssociation
import com.cuelens.app.replace.PictureReplacementEngine
import com.cuelens.app.replace.PictureReplacementSemantics
import com.cuelens.app.replace.PictureReplacementStore
import com.cuelens.app.replace.ReplacementIssueCode
import com.cuelens.app.replace.ReplacementStatus
import com.cuelens.app.reshoot.GuidedReshoot
import com.cuelens.app.reshoot.PendingReshootRecord
import com.cuelens.app.reshoot.PendingReshootStore
import com.cuelens.app.reshoot.ReshootRecoveryEngine
import com.cuelens.app.reshoot.ReshootRecoveryResult
import com.cuelens.app.reshoot.ReshootRecoveryStatus
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * R12 · 定向补拍只换画面（纯 JVM 回归）。
 *
 * 覆盖：从逐句看「我坐的这桌没看到插座」发起并记录工程 / 主片 / 字幕 ID / 原文本 / 源时间 →
 * 补拍返回后再次核对（字幕重建 / 文本改写 / 裁剪越界 / 工程变化需明确重选）→ 只换画面校验（补片过短 / 已有重叠 /
 * 变速 / 拆分无法映射 / 范围越界 / 同源 / 未扫描）给出原因与退路、绝不暗中改成插入 → 确认前零写入、
 * 确认只写一条关联且幂等、清理待办、补片保持未入剪、不改字幕 / 成片总时长 / 原声音量 → 取消 / 仅存素材 →
 * 进程重建与重启不重复应用 → 撤销 / 重做恢复原关联 → P03 插入路径独立保留。
 */
class QuoteReshootPictureReplacementTest {

    private val sentence = "我坐的这桌没看到插座"

    private fun clip(
        id: Long,
        projectId: Long = 1L,
        filePath: String = "/tmp/r12_clip_$id.mp4",
        durationMs: Long = 4_000L,
        timelineOrder: Int = (id - 1L).toInt(),
        includeInEdit: Boolean = true,
        userLocked: Boolean = false,
        trimStartMs: Long = 0L,
        trimEndMs: Long = 0L,
        speed: Float = 1f,
        volumeGain: Float = 1f,
        subtitleDraft: String = "",
        sensitiveScanJson: String = "",
        manualRedactRegionsJson: String = ""
    ): ClipEntity = ClipEntity(
        id = id,
        projectId = projectId,
        filePath = filePath,
        durationMs = durationMs,
        shotType = "MEDIUM",
        sharpnessScore = 80,
        exposureScore = 80,
        stabilityScore = 80,
        engineTag = "test",
        timelineOrder = timelineOrder,
        includeInEdit = includeInEdit,
        userLocked = userLocked,
        trimStartMs = trimStartMs,
        trimEndMs = trimEndMs,
        speed = speed,
        volumeGain = volumeGain,
        subtitleDraft = subtitleDraft,
        sensitiveScanJson = sensitiveScanJson,
        manualRedactRegionsJson = manualRedactRegionsJson
    )

    private fun cue(
        id: Long,
        clipId: Long,
        startMs: Long,
        endMs: Long,
        zh: String,
        projectId: Long = 1L
    ): SubtitleCueEntity = SubtitleCueEntity(
        id = id, projectId = projectId, clipId = clipId, startMs = startMs, endMs = endMs, textZh = zh
    )

    private data class Fixture(
        val project: ProjectEntity,
        val clips: List<ClipEntity>,
        val cues: List<SubtitleCueEntity>
    )

    /**
     * 构造样例：主片 = 片段 #2（8 秒，时间线全局 4–12 秒）；原句字幕 #22「我坐的这桌没看到插座」在源 3.0–5.0 秒
     * （成片 7.0–9.0 秒）；同一句相同文字还出现在 #21（源 0–2 秒）——按字幕 ID 绑定，不按文字猜。
     */
    private fun fixture(): Fixture {
        val project = ProjectEntity(
            id = 1L, title = "校园咖啡店（R12 构造样例）", templateName = "CUSTOM",
            userIntent = "R12 定向补拍只换画面", updatedAt = 10_001L
        )
        val clips = listOf(
            clip(1L, durationMs = 4_000L, timelineOrder = 0),
            clip(2L, durationMs = 8_000L, timelineOrder = 1),
            // #3 既在时间线上，也作为共存样例的已扫描补充片，避免导出前检查误报"脱敏未核实"。
            clip(3L, durationMs = 4_000L, timelineOrder = 2, sensitiveScanJson = validScanJson())
        )
        val cues = listOf(
            cue(21L, 2L, 0L, 2_000L, sentence),
            cue(22L, 2L, 3_000L, 5_000L, sentence),
            cue(31L, 1L, 0L, 2_000L, "片头空镜")
        )
        return Fixture(project, clips, cues)
    }

    private fun readingLineFor(f: Fixture, cueId: Long): ReadingLine =
        readingTimeline(f.clips, f.cues).first { line ->
            line.cueIndex != null && f.cues.filter {
                it.clipId == line.clipId && (it.textZh.isNotBlank() || it.textEn.isNotBlank())
            }.sortedBy { it.startMs }.getOrNull(line.cueIndex)?.id == cueId
        }

    private fun prefillFor(f: Fixture, cueId: Long = 22L): QuoteReshootEngine.Prefill {
        val prefill = QuoteReshootEngine.buildPrefill(1L, f.clips, f.cues, readingLineFor(f, cueId))
        assertNotNull(prefill)
        return prefill!!
    }

    private fun taskFor(
        prefill: QuoteReshootEngine.Prefill,
        candidateId: Long? = 20L,
        taskId: String = "reshoot-1-100"
    ): GuidedReshoot = GuidedReshoot(
        projectId = prefill.projectId,
        slotId = null,
        title = prefill.goal,
        shotType = null,
        guidance = prefill.guidance,
        previousId = 2L,
        nextId = 3L,
        replaceId = null,
        candidateId = candidateId,
        taskId = taskId,
        quote = prefill.context
    )

    private fun validScanJson(): String = SensitiveRedactionRules.encodeScanInfo(
        SensitiveScanInfo(scannedAtMs = 1_700_000_000_000L, engineLabel = "test", sampledFrames = 4, candidatesFound = 0, autoRegions = 0)
    )

    private fun noFrameScanJson(): String = SensitiveRedactionRules.encodeScanInfo(
        SensitiveScanInfo(scannedAtMs = 1_700_000_000_000L, engineLabel = "test", sampledFrames = 0, noFrame = true)
    )

    private fun candidateClip(
        id: Long = 20L,
        includeInEdit: Boolean = false,
        userLocked: Boolean = false,
        filePath: String = "/tmp/r12_reshoot_20.mp4",
        durationMs: Long = 4_000L,
        speed: Float = 1f,
        sensitiveScanJson: String = validScanJson(),
        manualRedactRegionsJson: String = """[{"id":"suppmask","l":0.05,"t":0.05,"r":0.28,"b":0.25,"e":"MOSAIC","s":0,"en":0}]"""
    ): ClipEntity = clip(
        id = id, filePath = filePath, durationMs = durationMs, timelineOrder = 3,
        includeInEdit = includeInEdit, userLocked = userLocked, speed = speed,
        sensitiveScanJson = sensitiveScanJson, manualRedactRegionsJson = manualRedactRegionsJson
    )

    private fun existingAssoc(
        id: String = "replace-1-1-1000",
        mainId: Long = 1L,
        targetStartMs: Long = 0L,
        targetEndMs: Long = 1_000L,
        suppId: Long = 3L,
        createdAtMs: Long = 500L
    ): PictureReplacementAssociation = PictureReplacementAssociation(
        associationId = id, projectId = 1L, mainClipId = mainId,
        targetStartMs = targetStartMs, targetEndMs = targetEndMs,
        supplementClipId = suppId, sourceStartMs = 0L, sourceEndMs = 1_000L,
        fitMode = PictureFitMode.FIT, createdAtMs = createdAtMs, updatedAtMs = createdAtMs
    )

    private fun plan(
        task: GuidedReshoot,
        clips: List<ClipEntity>,
        existing: List<PictureReplacementAssociation> = emptyList(),
        sourceStartMs: Long? = 0L,
        sourceEndMs: Long? = 4_000L,
        fileExists: (String) -> Boolean = { true },
        sensitiveRedactionEnabled: Boolean = true
    ): QuoteReshootPictureEngine.Plan = QuoteReshootPictureEngine.plan(
        task = task,
        clips = clips,
        existingAssociations = existing,
        sourceStartMs = sourceStartMs,
        sourceEndMs = sourceEndMs,
        nowMs = 5_000L,
        fileExists = fileExists,
        sensitiveRedactionEnabled = sensitiveRedactionEnabled
    )

    // ------------------------------------------------------------------
    // 1) 从逐句看出发：记录上下文；只换画面映射与展示内容
    // ------------------------------------------------------------------

    @Test
    fun planFromReadingSentenceMapsTargetKeepsOriginalAudioAndShowsAllSections() {
        val f = fixture()
        val prefill = prefillFor(f, 22L)
        val context = prefill.context
        // 入口记录：工程 / 主片 / 字幕 ID / 原文本 / 源时间（同一文字不同位置按字幕 ID 绑定）
        assertEquals(1L, prefill.projectId)
        assertEquals(2L, context.quoteClipId)
        assertEquals(22L, context.quoteCueId)
        assertEquals(sentence, context.quoteText)
        assertEquals(3_000L, context.quoteSourceStartMs)
        assertEquals(5_000L, context.quoteSourceEndMs)
        assertEquals("cue:22", context.quoteKey)
        val first = prefillFor(f, 21L).context
        assertEquals(21L, first.quoteCueId)
        assertEquals(0L, first.quoteSourceStartMs)
        assertEquals(2_000L, first.quoteSourceEndMs)

        val task = taskFor(prefill)
        val candidate = candidateClip()
        val clipsBefore = f.clips + candidate
        val plan = plan(task, clipsBefore)
        assertTrue("方案应通过校验：${plan.issues}", plan.canApply)
        assertTrue(plan.isReady)
        assertTrue(plan.issues.isEmpty())
        assertNull(plan.reason)
        assertEquals(2L, plan.mainClipId)
        assertEquals(20L, plan.candidateClipId)
        assertEquals(22L, plan.cueId)
        assertEquals(3_000L, plan.targetStartMs)
        assertEquals(5_000L, plan.targetEndMs)
        assertEquals(0L, plan.sourceStartMs)
        assertEquals(4_000L, plan.sourceEndMs)
        assertEquals(2_000L, plan.targetPlayMs)

        // 复用 07 校验与同一份映射：主片原声、字幕与成片总时长不变；补片以 1× 只取前 2 秒画面
        assertTrue(plan.validation!!.valid)
        val resolved = plan.resolved!!
        assertEquals(ReplacementStatus.VALID, resolved.status)
        assertTrue(resolved.redactionVerified)
        assertTrue(resolved.isExportable)
        assertEquals(4_000L + 3_000L, resolved.globalOutputStartMs)
        assertEquals(4_000L + 5_000L, resolved.globalOutputEndMs)
        assertEquals(2_000L, resolved.targetPlayMs)
        assertEquals(0L, resolved.effectiveSourceStartMs)
        assertEquals(2_000L, resolved.effectiveSourceEndMs)
        assertEquals(1f, resolved.mainSpeed, 0f)
        assertTrue(PictureReplacementEngine.exportBlockingIssues(listOf(resolved)).isEmpty())

        // 展示：原句 / 原声 / 静音补片 / 目标时段 / 素材适用范围
        val text = plan.summaryLines.joinToString("\n")
        assertTrue(text.contains("原句：「$sentence」"))
        assertTrue(text.contains("字幕 #22") && text.contains("主片 #2") && text.contains("0:03.0–0:05.0"))
        assertTrue(text.contains("原声：保留主片原声") && text.contains("成片总时长不变"))
        assertTrue(text.contains("静音补片：素材 #20") && text.contains("仍保持未入剪") && text.contains("采用源 0:00.0–0:04.0"))
        assertTrue(text.contains("实际使用 0:00.0–0:02.0"))
        assertTrue(text.contains("目标时段：") && text.contains("成片 0:07.0–0:09.0") && text.contains("2.0 秒画面") && text.contains("1.0×"))
        assertTrue(text.contains("素材适用范围：仅本人桌面") && text.contains("示意") && text.contains("扩大范围风险"))
        assertTrue(plan.fallbacks.any { it.contains("只写入一条换画面关联") && it.contains("可撤销一次") })

        // 入口 / 预检全程只读：片段与字幕列表、补片入剪状态均未变化
        assertEquals(clipsBefore, f.clips + candidate)
        assertFalse(candidate.includeInEdit)
        assertEquals(listOf(1L, 2L, 3L), clipsBefore.filter { it.includeInEdit }.map { it.id })
    }

    // ------------------------------------------------------------------
    // 2) 补片过短 / 范围越界 / 同源：原因 + 退路，确认零写入，绝不暗中改成插入
    // ------------------------------------------------------------------

    @Test
    fun planBlocksShortSupplementWithReasonAndFallbacksAndConfirmWritesNothing() = runBlocking {
        val f = fixture()
        val task = taskFor(prefillFor(f))
        val candidate = candidateClip()
        val clips = f.clips + candidate
        // 目标 3.0–5.0（2 秒画面），补片只选 0–1 秒 → 补片过短
        val short = plan(task, clips, sourceStartMs = 0L, sourceEndMs = 1_000L)
        assertFalse(short.canApply)
        assertTrue(short.hasIssue(ReplacementIssueCode.SUPPLEMENT_TOO_SHORT))
        assertTrue(short.reason!!.contains("源片太短") && short.reason!!.contains("0:02.0"))
        val fallbackText = short.fallbacks.joinToString("\n")
        assertTrue(fallbackText.contains("整段") && fallbackText.contains("重新拍摄"))
        assertTrue(fallbackText.contains("改用「插入片段」") && fallbackText.contains("不会自动切换"))
        assertTrue(fallbackText.contains("仅存素材"))

        // 补片范围越界（超出可用 0–4 秒）
        val outOfRange = plan(task, clips, sourceStartMs = 2_000L, sourceEndMs = 5_000L)
        assertFalse(outOfRange.canApply)
        assertTrue(outOfRange.hasIssue(ReplacementIssueCode.SUPPLEMENT_RANGE_INVALID))
        assertTrue(outOfRange.fallbacks.any { it.contains("重新选择补片范围") })

        // 与主片同源（同一源文件）不允许只换画面
        val sameSource = candidateClip(filePath = "/tmp/r12_clip_2.mp4")
        val same = plan(task, f.clips + sameSource)
        assertFalse(same.canApply)
        assertTrue(same.hasIssue(ReplacementIssueCode.SUPPLEMENT_SAME_SOURCE))

        // 确认：任何失败都零写入（关联 0、待办仍在、候选仍未入剪、时间线 / 字幕不变）
        val flow = FlowFixture()
        seedFlow(flow, f)
        val captured = captureCandidate(flow, taskFor(prefillFor(f), candidateId = null, taskId = "reshoot-1-100"))
            as CaptureSaveOutcome.Saved
        markScanned(flow, captured.clipId)
        val reloaded = flow.pending.find(1L)!!.toGuidedReshoot()
        val pendingBefore = flow.pending.find(1L)!!
        val blocked = confirm(flow, reloaded, flow.store.getClips(1L), flow.store.getSubtitleCues(1L), sourceStartMs = 0L, sourceEndMs = 1_000L)
        assertTrue(blocked is ConfirmOutcome.Blocked)
        assertTrue((blocked as ConfirmOutcome.Blocked).plan!!.hasIssue(ReplacementIssueCode.SUPPLEMENT_TOO_SHORT))
        assertTrue(blocked.message.contains("源片太短"))
        assertTrue("校验失败不得写关联", flow.pictures.list(1L).isEmpty())
        assertEquals("校验失败不清待办（用户可调整 / 改选）", pendingBefore, flow.pending.find(1L))
        assertFalse(flow.store.getClip(20L)!!.includeInEdit)
        assertEquals(listOf(1L, 2L, 3L), flow.store.getClips(1L).filter { it.includeInEdit }.map { it.id })
    }

    // ------------------------------------------------------------------
    // 3) 已有重叠 / 非重叠共存：原因 + 退路；确认不覆盖已有换画面
    // ------------------------------------------------------------------

    @Test
    fun planBlocksOverlapAndConfirmKeepsExistingAssociation() = runBlocking {
        val f = fixture()
        val task = taskFor(prefillFor(f))
        val candidate = candidateClip()
        val clips = f.clips + candidate
        val overlapping = existingAssoc(id = "replace-1-2-400", mainId = 2L, targetStartMs = 4_000L, targetEndMs = 6_000L, suppId = 3L)
        val overlapPlan = plan(task, clips, existing = listOf(overlapping))
        assertFalse(overlapPlan.canApply)
        assertTrue(overlapPlan.hasIssue(ReplacementIssueCode.TARGET_OVERLAP))
        assertTrue(overlapPlan.reason!!.contains("重叠"))
        val fb = overlapPlan.fallbacks.joinToString("\n")
        assertTrue(fb.contains("移除或调整同一主片上重叠的已有换画面") && fb.contains("不会覆盖已有换画面"))
        assertTrue(fb.contains("改用「插入片段」") && fb.contains("仅存素材"))

        // 非重叠的已有换画面（同一主片 5.5–7.0 秒）可以共存，且确认后两条都在
        val nonOverlap = existingAssoc(id = "replace-1-2-550", mainId = 2L, targetStartMs = 5_500L, targetEndMs = 7_000L, suppId = 3L)
        val okPlan = plan(task, clips, existing = listOf(nonOverlap))
        assertTrue(okPlan.canApply)
        assertEquals(3_000L, okPlan.resolved!!.targetStartMs)
        assertEquals(5_000L, okPlan.resolved!!.targetEndMs)

        val flow = FlowFixture()
        seedFlow(flow, f)
        flow.pictures.save(nonOverlap)
        val captured = captureCandidate(flow, taskFor(prefillFor(f), candidateId = null, taskId = "reshoot-1-110")) as CaptureSaveOutcome.Saved
        markScanned(flow, captured.clipId)
        val taskNow = flow.pending.find(1L)!!.toGuidedReshoot()

        // 先尝试重叠确认 → Blocked，已有非重叠关联与重叠关联都不变
        val overlappingFlow = FlowFixture()
        seedFlow(overlappingFlow, f)
        overlappingFlow.pictures.save(overlapping)
        val captured2 = captureCandidate(overlappingFlow, taskFor(prefillFor(f), candidateId = null, taskId = "reshoot-1-111")) as CaptureSaveOutcome.Saved
        markScanned(overlappingFlow, captured2.clipId)
        val taskOverlap = overlappingFlow.pending.find(1L)!!.toGuidedReshoot()
        val blocked = confirm(overlappingFlow, taskOverlap, overlappingFlow.store.getClips(1L), overlappingFlow.store.getSubtitleCues(1L))
        assertTrue(blocked is ConfirmOutcome.Blocked)
        assertEquals(1, overlappingFlow.pictures.list(1L).size)
        assertEquals(overlapping, overlappingFlow.pictures.list(1L).single())
        assertNotNull(overlappingFlow.pending.find(1L))

        // 非重叠确认：成功写入第二条，已有换画面保持不变
        val applied = confirm(flow, taskNow, flow.store.getClips(1L), flow.store.getSubtitleCues(1L)) as ConfirmOutcome.Applied
        assertEquals(1, applied.before.size)
        assertEquals(listOf(nonOverlap, applied.association), flow.pictures.list(1L))
        assertEquals(nonOverlap, flow.pictures.list(1L).first())
        assertEquals("quote-reshoot-replace-1-20", applied.association.associationId)
    }

    // ------------------------------------------------------------------
    // 4) 变速 / 拆分无法映射：原因 + 退路；裁剪越界明确重选
    // ------------------------------------------------------------------

    @Test
    fun speedMapsTargetPlayAndShortSupplementAfterSlowdownIsBlocked() {
        val f = fixture()
        val task = taskFor(prefillFor(f))
        // 主片 2×：目标源 3–5 秒 → 成片仅 1 秒画面，补片只用前 1 秒
        val fastClips = f.clips.map { if (it.id == 2L) it.copy(speed = 2f) else it } + candidateClip()
        val fastPlan = plan(task, fastClips)
        assertTrue("2× 方案应通过：${fastPlan.issues}", fastPlan.canApply)
        assertEquals(1_000L, fastPlan.targetPlayMs)
        val fastResolved = fastPlan.resolved!!
        assertEquals(4_000L + 1_500L, fastResolved.globalOutputStartMs)
        assertEquals(4_000L + 2_500L, fastResolved.globalOutputEndMs)
        assertEquals(1_000L, fastResolved.effectiveSourceEndMs)
        assertEquals(2f, fastResolved.mainSpeed, 0f)

        // 主片 0.5×：目标源 3–5 秒 → 成片需要 4 秒画面；补片只有 3 秒 → 无法映射（补片过短）
        val slowClips = f.clips.map { if (it.id == 2L) it.copy(speed = 0.5f) else it } + candidateClip(durationMs = 3_000L)
        val slowPlan = plan(task, slowClips, sourceStartMs = 0L, sourceEndMs = 3_000L)
        assertFalse(slowPlan.canApply)
        assertTrue(slowPlan.hasIssue(ReplacementIssueCode.SUPPLEMENT_TOO_SHORT))
        assertTrue(slowPlan.reason!!.contains("源片太短") && slowPlan.reason!!.contains("0:04.0"))
        val fb = slowPlan.fallbacks.joinToString("\n")
        assertTrue(fb.contains("整段") || fb.contains("拉长源范围"))
        assertTrue(fb.contains("改用「插入片段」") && fb.contains("仅存素材"))

        // 同素材补片 4.5 秒在 0.5× 下能覆盖目标 → 通过（映射为 4 秒画面）
        val slowOk = plan(task, f.clips.map { if (it.id == 2L) it.copy(speed = 0.5f) else it } + candidateClip(durationMs = 4_500L), sourceStartMs = 0L, sourceEndMs = 4_500L)
        assertTrue("0.5× 足够长的补片应通过：${slowOk.issues}", slowOk.canApply)
        assertEquals(4_000L, slowOk.targetPlayMs)
        assertEquals(4_000L, slowOk.resolved!!.effectiveSourceEndMs)
    }

    @Test
    fun splitBoundaryAndTrimmedOutQuoteAreBlockedWithReselectOrFallback() = runBlocking {
        val f = fixture()
        val task = taskFor(prefillFor(f))
        val candidate = candidateClip()
        // 主片拆分为 0–3.5 秒（片段 #2）与 4.0–8.0 秒（同源片段 #4）；目标 3.0–5.0 跨过拆分边界 → 无法映射
        val left = clip(2L, durationMs = 8_000L, trimStartMs = 0L, trimEndMs = 3_500L, timelineOrder = 1)
        val right = clip(4L, filePath = "/tmp/r12_clip_2.mp4", durationMs = 8_000L, trimStartMs = 4_000L, trimEndMs = 8_000L, timelineOrder = 2)
        val clip3After = f.clips[2].copy(timelineOrder = 3)
        val splitClips = listOf(f.clips[0], left, right, clip3After) + candidate
        val splitPlan = plan(task, splitClips)
        assertFalse(splitPlan.canApply)
        assertTrue(splitPlan.hasIssue(ReplacementIssueCode.TARGET_OUTSIDE_CLIP))
        assertTrue("应说明拆分边界：${splitPlan.reason}", splitPlan.reason!!.contains("拆分") || splitPlan.reason!!.contains("跨过拆分边界"))
        assertTrue(splitPlan.fallbacks.any { it.contains("重新选择原句") })
        assertTrue(splitPlan.fallbacks.any { it.contains("改用「插入片段」") && it.contains("仅存素材") })

        // 确认时先做原句复核：原句被裁剪窗口越界 → NEEDS_RESELECT + RANGE_INVALID，零写入
        val flow = FlowFixture()
        seedFlow(flow, f)
        val captured = captureCandidate(flow, taskFor(prefillFor(f), candidateId = null, taskId = "reshoot-1-120")) as CaptureSaveOutcome.Saved
        markScanned(flow, captured.clipId)
        val taskNow = flow.pending.find(1L)!!.toGuidedReshoot()
        val trimmedClips = splitClips.map { if (it.id == 20L) it.copy(sensitiveScanJson = validScanJson()) else it }
        val blocked = confirm(flow, taskNow, trimmedClips, f.cues)
        assertTrue(blocked is ConfirmOutcome.Blocked)
        val decision = (blocked as ConfirmOutcome.Blocked).returnDecision!!
        assertEquals(ReturnStatus.NEEDS_RESELECT, decision.status)
        assertEquals(ReturnReason.RANGE_INVALID, decision.reason)
        assertTrue(flow.pictures.list(1L).isEmpty())
        assertNotNull(flow.pending.find(1L))

        // 拆分后目标仍完整落在原主片（0–6.0 秒）内 → 可以映射，不误报
        val leftOk = clip(2L, durationMs = 8_000L, trimStartMs = 0L, trimEndMs = 6_000L, timelineOrder = 1)
        val rightOk = clip(4L, filePath = "/tmp/r12_clip_2.mp4", durationMs = 8_000L, trimStartMs = 6_000L, trimEndMs = 8_000L, timelineOrder = 2)
        val okPlan = plan(task, listOf(f.clips[0], leftOk, rightOk, clip3After) + candidate)
        assertTrue("目标仍在原主片内应通过：${okPlan.issues}", okPlan.canApply)
        assertEquals(3_000L, okPlan.resolved!!.targetStartMs)
        assertEquals(5_000L, okPlan.resolved!!.targetEndMs)
    }

    // ------------------------------------------------------------------
    // 5) 原句复核：字幕重建 / 文本改写 / 工程变化 → 明确重选，绝不按相似文字绑定
    // ------------------------------------------------------------------

    @Test
    fun subtitleRebuiltOrSameTextElsewhereNeedsReselectAndNeverWrites() = runBlocking {
        val f = fixture()
        val flow = FlowFixture()
        seedFlow(flow, f)
        val captured = captureCandidate(flow, taskFor(prefillFor(f), candidateId = null, taskId = "reshoot-1-130")) as CaptureSaveOutcome.Saved
        markScanned(flow, captured.clipId)
        val task = flow.pending.find(1L)!!.toGuidedReshoot()
        val clips = flow.store.getClips(1L)

        // 同一字幕 ID 文本被改写
        val rewritten = f.cues.map { if (it.id == 22L) it.copy(textZh = "我坐的这桌有插座") else it }
        val r1 = confirm(flow, task, clips, rewritten)
        assertTrue(r1 is ConfirmOutcome.Blocked)
        assertEquals(ReturnStatus.NEEDS_RESELECT, (r1 as ConfirmOutcome.Blocked).returnDecision!!.status)
        assertEquals(ReturnReason.SUBTITLE_REGENERATED, r1.returnDecision!!.reason)

        // 原字幕 ID 消失、别处出现相同文字 → 不按相似文字绑定
        val moved = f.cues.filter { it.id != 22L } + cue(23L, 2L, 5_500L, 7_000L, sentence)
        val r2 = confirm(flow, task, clips, moved)
        assertEquals(ReturnReason.SAME_TEXT_ELSEWHERE, (r2 as ConfirmOutcome.Blocked).returnDecision!!.reason)
        assertTrue(r2.message.contains("不会按相似文字"))

        // 字幕 ID 时间码变化 → 原区间失效
        val retimed = f.cues.map { if (it.id == 22L) it.copy(startMs = 2_500L, endMs = 4_500L) else it }
        val r3 = confirm(flow, task, clips, retimed)
        assertEquals(ReturnReason.RANGE_INVALID, (r3 as ConfirmOutcome.Blocked).returnDecision!!.reason)

        // 片段级原句后来生成了逐句字幕 → 快照失效，重选
        val clipLevelClips = f.clips.map { if (it.id == 2L) it.copy(subtitleDraft = sentence) else it }
        val clipLevelCues = f.cues.filter { it.clipId != 2L }
        val clipLevelLine = readingTimeline(clipLevelClips, clipLevelCues).first { it.clipId == 2L && it.cueIndex == null }
        val clipLevelTask = taskFor(QuoteReshootEngine.buildPrefill(1L, clipLevelClips, clipLevelCues, clipLevelLine)!!, candidateId = 20L, taskId = "reshoot-1-131")
        val timedNow = clipLevelCues + cue(24L, 2L, 1_000L, 2_000L, "新生成的一句")
        val r4 = confirm(flow, clipLevelTask, clipLevelClips + candidateClip(), timedNow)
        assertEquals(ReturnReason.SUBTITLE_REGENERATED, (r4 as ConfirmOutcome.Blocked).returnDecision!!.reason)

        // 以上全部不得写入关联、不得清理待办、不得改时间线
        assertTrue(flow.pictures.list(1L).isEmpty())
        assertNotNull(flow.pending.find(1L))
        assertEquals(listOf(1L, 2L, 3L), flow.store.getClips(1L).filter { it.includeInEdit }.map { it.id })
    }

    @Test
    fun wrongProjectOrMissingProjectNeverWrites() = runBlocking {
        val f = fixture()
        val flow = FlowFixture()
        seedFlow(flow, f)
        val captured = captureCandidate(flow, taskFor(prefillFor(f), candidateId = null, taskId = "reshoot-1-140")) as CaptureSaveOutcome.Saved
        markScanned(flow, captured.clipId)
        val task = flow.pending.find(1L)!!.toGuidedReshoot()
        val clips = flow.store.getClips(1L)

        // 当前工程已切换到 #2：原工程关联 / 待办 / 时间线全部不改，提示切回原工程
        val wrong = confirm(flow, task, clips, f.cues, activeProjectId = 2L)
        assertTrue(wrong is ConfirmOutcome.Blocked)
        assertNull((wrong as ConfirmOutcome.Blocked).returnDecision)
        assertTrue(wrong.message.contains("当前工程不会被改动"))
        assertTrue(flow.pictures.list(1L).isEmpty())
        assertNotNull(flow.pending.find(1L))

        // 原工程已不存在 → CLEANUP / PROJECT_MISSING（由调用方清理待办并保留素材），不写关联
        val gone = confirm(flow, task, clips, f.cues, projectExists = false)
        assertEquals(ReturnStatus.CLEANUP, (gone as ConfirmOutcome.Blocked).returnDecision!!.status)
        assertEquals(ReturnReason.PROJECT_MISSING, gone.returnDecision!!.reason)
        assertTrue(flow.pictures.list(1L).isEmpty())

        // 原句片段锁定 → 只读定位，不写关联
        val locked = clips.map { if (it.id == 2L) it.copy(userLocked = true) else it }
        val lockedOutcome = confirm(flow, task, locked, f.cues)
        assertEquals(ReturnReason.SOURCE_LOCKED, (lockedOutcome as ConfirmOutcome.Blocked).returnDecision!!.reason)
        assertTrue(flow.pictures.list(1L).isEmpty())

        // 补片文件丢失 → 清理待办、保留素材，不写关联
        val noFile = confirm(flow, task, clips, f.cues, fileExists = { it != "/tmp/p03_reshoot_20.mp4" && it != "/tmp/r12_reshoot_20.mp4" })
        assertEquals(ReturnReason.CANDIDATE_FILE_MISSING, (noFile as ConfirmOutcome.Blocked).returnDecision!!.reason)
        assertTrue(flow.pictures.list(1L).isEmpty())
    }

    // ------------------------------------------------------------------
    // 6) 扫描门禁：未扫描 / 零有效帧 → 拦截；关闭总开关时按既有策略放行
    // ------------------------------------------------------------------

    @Test
    fun unscannedOrNoFrameSupplementKeepsScanGateUntilScannedOrDisabled() = runBlocking {
        val f = fixture()
        val task = taskFor(prefillFor(f))
        val unscanned = candidateClip(sensitiveScanJson = "")
        val planUnscanned = plan(task, f.clips + unscanned)
        assertFalse(planUnscanned.canApply)
        assertTrue(planUnscanned.hasIssue(ReplacementIssueCode.REDACTION_NOT_VERIFIED))
        assertFalse(planUnscanned.resolved!!.redactionVerified)
        assertTrue(planUnscanned.reason!!.contains("脱敏未核实"))
        assertTrue(planUnscanned.fallbacks.any { it.contains("敏感信息扫描") })
        assertTrue(planUnscanned.fallbacks.any { it.contains("仅存素材") && it.contains("重新拍摄") })

        val noFrame = candidateClip(sensitiveScanJson = noFrameScanJson())
        val planNoFrame = plan(task, f.clips + noFrame)
        assertFalse(planNoFrame.canApply)
        assertTrue(planNoFrame.hasIssue(ReplacementIssueCode.REDACTION_NOT_VERIFIED))

        // 确认：未扫描时被原句返回核对拦截（READ_ONLY / REDACTION_UNVERIFIED），零写入
        val flow = FlowFixture()
        seedFlow(flow, f)
        val captured = captureCandidate(flow, taskFor(prefillFor(f), candidateId = null, taskId = "reshoot-1-150")) as CaptureSaveOutcome.Saved
        val taskNow = flow.pending.find(1L)!!.toGuidedReshoot()
        val blocked = confirm(flow, taskNow, flow.store.getClips(1L), flow.store.getSubtitleCues(1L))
        assertTrue(blocked is ConfirmOutcome.Blocked)
        assertEquals(ReturnStatus.READ_ONLY, (blocked as ConfirmOutcome.Blocked).returnDecision!!.status)
        assertEquals(ReturnReason.REDACTION_UNVERIFIED, blocked.returnDecision!!.reason)
        assertFalse(blocked.returnDecision!!.redactionVerified)
        assertTrue(flow.pictures.list(1L).isEmpty())
        assertNotNull(flow.pending.find(1L))
        assertFalse(flow.store.getClip(captured.clipId)!!.includeInEdit)

        // 扫描完成（抽到有效帧）→ 通过；未扫描但关闭敏感信息自动脱敏 → 按既有策略放行
        markScanned(flow, captured.clipId)
        val scannedOk = confirm(flow, taskNow, flow.store.getClips(1L), flow.store.getSubtitleCues(1L))
        assertTrue(scannedOk is ConfirmOutcome.Applied)

        val flow2 = FlowFixture()
        seedFlow(flow2, f)
        captureCandidate(flow2, taskFor(prefillFor(f), candidateId = null, taskId = "reshoot-1-151"))
        val task2 = flow2.pending.find(1L)!!.toGuidedReshoot()
        val disabled = confirm(flow2, task2, flow2.store.getClips(1L), flow2.store.getSubtitleCues(1L), sensitiveRedactionEnabled = false)
        assertTrue("关闭脱敏总开关时按既有策略不拦截：$disabled", disabled is ConfirmOutcome.Applied)
    }

    // ------------------------------------------------------------------
    // 7) 确认只写一次关联 / 清理待办 / 补片未入剪 / 不改字幕 / 总时长 / 原声音量 / 撤销重做
    // ------------------------------------------------------------------

    @Test
    fun confirmWritesAssociationOnceClearsPendingKeepsCandidateOutOfTimelineAndUndoRedoRestores() = runBlocking {
        val f = fixture()
        val flow = FlowFixture()
        seedFlow(flow, f)
        val existingA = existingAssoc(id = "replace-1-1-1000", mainId = 1L, targetStartMs = 0L, targetEndMs = 1_000L, suppId = 3L)
        flow.pictures.save(existingA)
        val taskForCapture = taskFor(prefillFor(f), candidateId = null, taskId = "reshoot-1-160")
        val saved = captureCandidate(flow, taskForCapture) as CaptureSaveOutcome.Saved
        markScanned(flow, saved.clipId)
        val task = flow.pending.find(1L)!!.toGuidedReshoot()
        val clipsBefore = flow.store.getClips(1L)
        val cuesBefore = flow.store.getSubtitleCues(1L)
        val durationBefore = QuotePictureEngine.totalPlayDurationMs(clipsBefore)
        val candidateBefore = clipsBefore.first { it.id == 20L }
        val mainBefore = clipsBefore.first { it.id == 2L }
        assertEquals(16_000L, durationBefore)
        assertFalse(candidateBefore.includeInEdit)
        assertEquals(1f, candidateBefore.volumeGain, 0f)
        assertEquals(1f, mainBefore.volumeGain, 0f)

        // 确认前：只读方案不写任何数据（关联仍只有已有 A，待办仍在，补片未入剪）
        val previewPlan = plan(task, clipsBefore, existing = flow.pictures.list(1L))
        assertTrue(previewPlan.canApply)
        assertEquals(listOf(existingA), flow.pictures.list(1L))
        assertEquals(clipsBefore, flow.store.getClips(1L))
        assertEquals(cuesBefore, flow.store.getSubtitleCues(1L))
        assertNotNull(flow.pending.find(1L))

        // 确认：只写 1 条关联（确定性 ID）、清理待办、补片保持未入剪
        val outcome = confirm(flow, task, flow.store.getClips(1L), flow.store.getSubtitleCues(1L)) as ConfirmOutcome.Applied
        val assoc = outcome.association
        assertEquals("quote-reshoot-replace-1-20", assoc.associationId)
        assertEquals(1L, assoc.projectId)
        assertEquals(2L, assoc.mainClipId)
        assertEquals(3_000L, assoc.targetStartMs)
        assertEquals(5_000L, assoc.targetEndMs)
        assertEquals(20L, assoc.supplementClipId)
        assertEquals(0L, assoc.sourceStartMs)
        assertEquals(4_000L, assoc.sourceEndMs)
        assertEquals(PictureFitMode.FIT, assoc.fitMode)
        assertEquals(PictureReplacementSemantics.VERSION, assoc.version)
        assertEquals(listOf(existingA, assoc), flow.pictures.list(1L))
        assertEquals(listOf(existingA), outcome.before)
        assertEquals(listOf(existingA, assoc), outcome.after)
        assertNull("确认后待办清理", flow.pending.find(1L))
        assertEquals(CaptureStage.KEPT_AS_ASSET, flow.journal.list().first { it.clipId == 20L }.stage)

        // 时间线 / 字幕 / 成片总时长 / 原声音量 / 补片入剪状态 / 脱敏框全部不变
        val clipsAfter = flow.store.getClips(1L)
        assertEquals(clipsBefore, clipsAfter)
        assertEquals(listOf(1L, 2L, 3L), clipsAfter.filter { it.includeInEdit }.map { it.id })
        val candidateAfter = clipsAfter.first { it.id == 20L }
        assertFalse("补片保持未入剪", candidateAfter.includeInEdit)
        assertEquals(1f, candidateAfter.volumeGain, 0f)
        assertEquals("不改原声音量", 1f, clipsAfter.first { it.id == 2L }.volumeGain, 0f)
        assertEquals(cuesBefore, flow.store.getSubtitleCues(1L))
        assertEquals(durationBefore, QuotePictureEngine.totalPlayDurationMs(clipsAfter))
        assertEquals(candidateBefore.manualRedactRegionsJson, candidateAfter.manualRedactRegionsJson)
        assertEquals(mainBefore.manualRedactRegionsJson, clipsAfter.first { it.id == 2L }.manualRedactRegionsJson)

        // 换后映射与导出前检查：与播放器 / 导出器同一份映射，可导出
        val resolvedAfter = PictureReplacementEngine.resolveAll(1L, clipsAfter, flow.pictures.list(1L))
        assertEquals(2, resolvedAfter.size)
        val newResolved = resolvedAfter.first { it.associationId == assoc.associationId }
        assertEquals(ReplacementStatus.VALID, newResolved.status)
        assertTrue(newResolved.isExportable)
        assertEquals(7_000L, newResolved.globalOutputStartMs)
        assertEquals(9_000L, newResolved.globalOutputEndMs)
        assertEquals(2_000L, newResolved.targetPlayMs)
        assertEquals(0L, newResolved.effectiveSourceStartMs)
        assertEquals(2_000L, newResolved.effectiveSourceEndMs)
        assertTrue(PictureReplacementEngine.exportBlockingIssues(resolvedAfter).isEmpty())
        assertEquals(assoc, newResolved.association)

        // 撤销：恢复确认前的原关联（已有 A 保留、新关联移除）；重做：恢复 [A, 新关联]
        val step = TimelineStepExtras(pictureReplacementsBefore = outcome.before, pictureReplacementsAfter = outcome.after)
        val undoState = resolvePictureReplacementHistoryTarget(appliedExtras = emptyList(), revertedExtras = listOf(step))
        assertEquals(listOf(existingA), undoState)
        flow.pictures.replaceProject(1L, undoState!!)
        assertEquals(listOf(existingA), flow.pictures.list(1L))
        assertEquals(clipsBefore, flow.store.getClips(1L))
        val redoState = resolvePictureReplacementHistoryTarget(appliedExtras = listOf(step), revertedExtras = emptyList())
        assertEquals(listOf(existingA, assoc), redoState)
        flow.pictures.replaceProject(1L, redoState!!)
        assertEquals(listOf(existingA, assoc), flow.pictures.list(1L))
        // 撤销后待办已清理，不会自动重放 / 重新写入
        assertNull(flow.pending.find(1L))
    }

    // ------------------------------------------------------------------
    // 8) 双击幂等 / 重启不重复应用 / 取消仅保留素材 / 保存失败可重试
    // ------------------------------------------------------------------

    @Test
    fun doubleConfirmIsIdempotentAndNeverWritesSecondAssociation() = runBlocking {
        val f = fixture()
        val flow = FlowFixture()
        seedFlow(flow, f)
        val captured = captureCandidate(flow, taskFor(prefillFor(f), candidateId = null, taskId = "reshoot-1-170")) as CaptureSaveOutcome.Saved
        markScanned(flow, captured.clipId)
        val task = flow.pending.find(1L)!!.toGuidedReshoot()
        val clips = flow.store.getClips(1L)
        val cues = flow.store.getSubtitleCues(1L)

        val first = confirm(flow, task, clips, cues)
        assertTrue(first is ConfirmOutcome.Applied)
        val firstApplied = first as ConfirmOutcome.Applied
        assertEquals(1, flow.pictures.list(1L).size)

        // 旧回调 / 双击第二次（读到已写入关联）→ AlreadyApplied，不重复写、不重复清理新待办
        val second = confirm(flow, task, clips, cues)
        assertTrue(second is ConfirmOutcome.AlreadyApplied)
        assertTrue((second as ConfirmOutcome.AlreadyApplied).message.contains("不重复写入"))
        assertEquals(1, flow.pictures.list(1L).size)
        assertEquals(firstApplied.association, flow.pictures.list(1L).single())

        // 即使带着确认前的旧关联快照（existing 为空）重放，确定性 ID 也只覆盖同一条，不产生第二条
        val staleReplay = confirm(flow, task, clips, cues, existing = emptyList())
        assertTrue(staleReplay is ConfirmOutcome.Applied)
        assertEquals(1, flow.pictures.list(1L).size)
        assertEquals(firstApplied.association, flow.pictures.list(1L).single())
        assertEquals(listOf(1L, 2L, 3L), flow.store.getClips(1L).filter { it.includeInEdit }.map { it.id })
    }

    @Test
    fun cancelKeepAssetStaysWithoutAssociationAndRecoveryAfterConfirmNeverReapplies() = runBlocking {
        val f = fixture()
        val flow = FlowFixture()
        seedFlow(flow, f)
        val taskForCapture = taskFor(prefillFor(f), candidateId = null, taskId = "reshoot-1-180")
        val captured = captureCandidate(flow, taskForCapture) as CaptureSaveOutcome.Saved
        markScanned(flow, captured.clipId)
        val task = flow.pending.find(1L)!!.toGuidedReshoot()

        // 「仅存素材」（取消 / 关闭预览，或切到只换画面后点仅存素材）：清理待办、候选保留为素材、不写关联
        EditCommitOrchestrator.keepReshootAsAsset(flow.pending, flow.journal, task, nowMs = 3_000L)
        assertNull(flow.pending.find(1L))
        assertNotNull(flow.store.getClip(20L))
        assertFalse(flow.store.getClip(20L)!!.includeInEdit)
        assertTrue(flow.pictures.list(1L).isEmpty())
        assertEquals(CaptureStage.KEPT_AS_ASSET, flow.journal.list().first { it.clipId == 20L }.stage)
        assertEquals(listOf(1L, 2L, 3L), flow.store.getClips(1L).filter { it.includeInEdit }.map { it.id })

        // 重进项目：待办已清理，不会再次弹窗 / 写入
        flow.reopen()
        assertNull(flow.pending.find(1L))
        assertTrue(flow.pictures.list(1L).isEmpty())

        // 模拟「确认写入关联后、清理待办前进程退出」：恢复时识别已生效 → 只清理待办，不重复弹窗 / 不重复写
        val flow2 = FlowFixture()
        seedFlow(flow2, f)
        val captured2 = captureCandidate(flow2, taskFor(prefillFor(f), candidateId = null, taskId = "reshoot-1-181")) as CaptureSaveOutcome.Saved
        markScanned(flow2, captured2.clipId)
        val task2 = flow2.pending.find(1L)!!.toGuidedReshoot()
        val pendingSnapshot = flow2.pending.find(1L)!!
        val applied = confirm(flow2, task2, flow2.store.getClips(1L), flow2.store.getSubtitleCues(1L)) as ConfirmOutcome.Applied
        flow2.pending.save(pendingSnapshot) // 模拟待办清理未落盘（仍残留）
        flow2.reopen()
        assertEquals(1, flow2.pictures.list(1L).size)
        val recovered = ReshootRecoveryEngine.recover(
            record = flow2.pending.find(1L)!!,
            projectExists = true,
            clips = flow2.store.getClips(1L),
            candidateFileExists = { true },
            appliedAsPictureReplacement = { t ->
                QuoteReshootPictureEngine.findAppliedAssociation(t, flow2.pictures.list(1L)) != null
            }
        )
        assertTrue(recovered is ReshootRecoveryResult.Cleanup)
        assertEquals(ReshootRecoveryStatus.ALREADY_APPLIED_AS_PICTURE_REPLACEMENT, (recovered as ReshootRecoveryResult.Cleanup).status)
        assertTrue(recovered.message.contains("不会重复应用"))
        // 调用方清理待办后，再重进不会恢复、不会重复应用；关联仍只有 1 条
        flow2.pending.removeIfMatches(1L, task2.taskId)
        flow2.reopen()
        assertNull(flow2.pending.find(1L))
        assertEquals(1, flow2.pictures.list(1L).size)
        assertEquals(applied.association, flow2.pictures.list(1L).single())
        assertEquals(listOf(1L, 2L, 3L), flow2.store.getClips(1L).filter { it.includeInEdit }.map { it.id })
    }

    @Test
    fun processRecreationBeforeConfirmRestoresTaskAndConfirmSucceedsOnce() = runBlocking {
        val f = fixture()
        val flow = FlowFixture()
        seedFlow(flow, f)
        val saved = captureCandidate(flow, taskFor(prefillFor(f), candidateId = null, taskId = "reshoot-1-190")) as CaptureSaveOutcome.Saved
        markScanned(flow, saved.clipId)

        // 杀进程重建：待办 / 关联存储都从同一份落盘 KV 重新读取
        flow.reopen()
        val reloaded = flow.pending.find(1L)!!
        assertEquals(prefillFor(f).context, reloaded.quote)
        assertTrue(flow.pictures.list(1L).isEmpty())
        val recovered = ReshootRecoveryEngine.recover(
            record = reloaded,
            projectExists = true,
            clips = flow.store.getClips(1L),
            candidateFileExists = { true },
            appliedAsPictureReplacement = { t ->
                QuoteReshootPictureEngine.findAppliedAssociation(t, flow.pictures.list(1L)) != null
            }
        ) as ReshootRecoveryResult.Restored
        val decision = QuoteReshootEngine.evaluateReturn(
            task = recovered.task,
            activeProjectId = 1L,
            projectExists = true,
            clips = flow.store.getClips(1L),
            cues = flow.store.getSubtitleCues(1L),
            candidateFileExists = { true },
            sensitiveRedactionEnabled = true
        )
        assertEquals(ReturnStatus.READY, decision.status)
        assertTrue(decision.redactionVerified)

        // 重建后确认：只写一次关联并清理待办
        val outcome = confirm(flow, recovered.task, flow.store.getClips(1L), flow.store.getSubtitleCues(1L)) as ConfirmOutcome.Applied
        assertEquals("quote-reshoot-replace-1-20", outcome.association.associationId)
        assertNull(flow.pending.find(1L))
        flow.reopen()
        assertNull(flow.pending.find(1L))
        assertEquals(1, flow.pictures.list(1L).size)
        assertEquals(outcome.association, flow.pictures.list(1L).single())
        assertFalse(flow.store.getClip(20L)!!.includeInEdit)
    }

    @Test
    fun saveFailureLeavesPendingAndNoAssociationThenRetrySucceeds() = runBlocking {
        val f = fixture()
        val flow = FlowFixture()
        seedFlow(flow, f)
        val captured = captureCandidate(flow, taskFor(prefillFor(f), candidateId = null, taskId = "reshoot-1-200")) as CaptureSaveOutcome.Saved
        markScanned(flow, captured.clipId)
        val task = flow.pending.find(1L)!!.toGuidedReshoot()
        val clips = flow.store.getClips(1L)
        val cues = flow.store.getSubtitleCues(1L)

        val failingKv = object : KeyValueStore by flow.kv {
            override fun putString(key: String, value: String) {
                if (key == PictureReplacementSemantics.KEY) throw IllegalStateException("disk full")
                flow.kv.putString(key, value)
            }
        }
        val failed = confirm(flow, task, clips, cues, existing = emptyList(), pictureStore = PictureReplacementStore(failingKv))
        assertTrue(failed is ConfirmOutcome.Failed)
        assertTrue((failed as ConfirmOutcome.Failed).message.contains("disk full"))
        assertTrue(flow.pictures.list(1L).isEmpty())
        assertNotNull("写入失败不得清理待办", flow.pending.find(1L))
        assertEquals(clips, flow.store.getClips(1L))

        // 重试成功：只写一条、清理待办
        val retried = confirm(flow, task, clips, cues, existing = emptyList())
        assertTrue(retried is ConfirmOutcome.Applied)
        assertEquals(1, flow.pictures.list(1L).size)
        assertNull(flow.pending.find(1L))
    }

    // ------------------------------------------------------------------
    // 9) P03 插入路径独立保留；片段级原句映射
    // ------------------------------------------------------------------

    @Test
    fun p03InsertPathStaysIndependentAndNeverWritesPictureAssociation() = runBlocking {
        val f = fixture()
        val flow = FlowFixture()
        seedFlow(flow, f)
        val captured = captureCandidate(flow, taskFor(prefillFor(f), candidateId = null, taskId = "reshoot-1-210")) as CaptureSaveOutcome.Saved
        markScanned(flow, captured.clipId)
        val task = flow.pending.find(1L)!!.toGuidedReshoot()
        // P03 原路径：replace=false 插入 → 候选入剪、体积静音、写 quote 关联；不产生任何换画面关联
        val applied = EditCommitOrchestrator.applyReshootAtomically(
            store = flow.store,
            pendingReshoots = flow.pending,
            journal = flow.journal,
            task = task,
            replace = false,
            nowMs = 3_000L,
            muteCandidate = true
        ) as ReshootApplyOutcome.Applied
        assertEquals(listOf(1L, 2L, 20L, 3L), applied.after.filter { it.includeInEdit }.map { it.id })
        assertTrue(flow.store.getClip(20L)!!.includeInEdit)
        assertEquals("P03 补片静音", 0f, flow.store.getClip(20L)!!.volumeGain, 0f)
        assertNull(flow.pending.find(1L))
        assertTrue("P03 插入路径不得写换画面关联", flow.pictures.list(1L).isEmpty())
    }

    @Test
    fun clipLevelQuoteMapsWholeMainWindowAndShortSupplementIsBlocked() {
        val f = fixture()
        val clipLevelClips = f.clips.map { if (it.id == 2L) it.copy(subtitleDraft = sentence) else it }
        val clipLevelCues = f.cues.filter { it.clipId != 2L }
        val line = readingTimeline(clipLevelClips, clipLevelCues).first { it.clipId == 2L && it.cueIndex == null }
        val prefill = QuoteReshootEngine.buildPrefill(1L, clipLevelClips, clipLevelCues, line)!!
        val task = taskFor(prefill)
        // 片段级原句（无逐句时间码）：目标取主片当前有效窗口整段 0–8 秒；4 秒补片不够 → 明确拦截
        val short = plan(task, clipLevelClips + candidateClip())
        assertFalse(short.canApply)
        assertEquals(0L, short.targetStartMs)
        assertEquals(8_000L, short.targetEndMs)
        assertTrue(short.hasIssue(ReplacementIssueCode.SUPPLEMENT_TOO_SHORT))
        // 补片 9 秒 → 整段覆盖主片 8 秒画面
        val longCandidate = candidateClip(durationMs = 9_000L)
        val ok = plan(task, clipLevelClips + longCandidate, sourceStartMs = 0L, sourceEndMs = 9_000L)
        assertTrue("片段级整段应有足够补片：${ok.issues}", ok.canApply)
        assertEquals(0L, ok.targetStartMs)
        assertEquals(8_000L, ok.targetEndMs)
        assertEquals(8_000L, ok.targetPlayMs)
        assertEquals(4_000L, ok.resolved!!.mainGlobalStartMs)
        assertEquals(12_000L, ok.resolved!!.mainGlobalEndMs)
        assertEquals(4_000L, ok.resolved!!.globalOutputStartMs)
        assertEquals(12_000L, ok.resolved!!.globalOutputEndMs)
        assertEquals(8_000L, ok.resolved!!.effectiveSourceEndMs)
    }

    // ------------------------------------------------------------------
    // Flow helpers（与 P03 回归同一套录入 / 入库 / 扫描模拟）
    // ------------------------------------------------------------------

    private class FlowFixture {
        val store = InMemoryEditCommitStore()
        var kv = InMemoryKeyValueStore()
        var journal = CaptureJournalStore(kv)
        var pending = PendingReshootStore(kv)
        var pictures = PictureReplacementStore(kv)

        fun reopen() {
            val next = kv.reopen()
            kv = next
            journal = CaptureJournalStore(next)
            pending = PendingReshootStore(next)
            pictures = PictureReplacementStore(next)
        }
    }

    private fun seedFlow(flow: FlowFixture, f: Fixture) {
        flow.store.seedProject(f.project)
        f.clips.forEach { flow.store.seedClip(it) }
        flow.store.seedCues(f.cues)
        flow.store.reserveClipIdsUpTo(19L)
    }

    private suspend fun captureCandidate(
        flow: FlowFixture,
        task: GuidedReshoot,
        ticketSeq: Long = 1L,
        filePath: String = "/tmp/p03_reshoot_20.mp4"
    ): CaptureSaveOutcome {
        val ticket = CaptureSessionEngine.createTicket(task.projectId, task.slotId, task.taskId, 1_000L, ticketSeq)
        flow.journal.recordTicket(ticket, 1_000L)
        return EditCommitOrchestrator.saveCaptureAtomically(
            store = flow.store,
            journal = flow.journal,
            pendingReshoots = flow.pending,
            request = CaptureSaveRequest(
                ticket = ticket,
                filePath = filePath,
                durationMs = 4_000L,
                voiceNote = "补拍：$sentence",
                metrics = testMetrics(ShotType.CLOSE_UP),
                pendingReshootTask = task
            ),
            activeProjectIdAtSave = task.projectId,
            nowMs = 2_000L,
            probe = { CaptureProbeResult(fileExists = true, thumbnailPath = "/tmp/p03_thumb.jpg") }
        )
    }

    private suspend fun markScanned(flow: FlowFixture, clipId: Long) {
        val clip = flow.store.getClip(clipId)!!
        flow.store.updateClip(clip.copy(sensitiveScanJson = validScanJson()))
    }

    private fun confirm(
        flow: FlowFixture,
        task: GuidedReshoot,
        clips: List<ClipEntity>,
        cues: List<SubtitleCueEntity>,
        sourceStartMs: Long? = 0L,
        sourceEndMs: Long? = 4_000L,
        activeProjectId: Long? = task.projectId,
        projectExists: Boolean = true,
        existing: List<PictureReplacementAssociation> = flow.pictures.list(task.projectId),
        fileExists: (String) -> Boolean = { true },
        sensitiveRedactionEnabled: Boolean = true,
        nowMs: Long = 5_000L,
        pendingStore: PendingReshootStore = flow.pending,
        pictureStore: PictureReplacementStore = flow.pictures,
        journal: CaptureJournalStore? = flow.journal
    ): ConfirmOutcome = QuoteReshootPictureEngine.confirm(
        task = task,
        activeProjectId = activeProjectId,
        projectExists = projectExists,
        clips = clips,
        cues = cues,
        sourceStartMs = sourceStartMs,
        sourceEndMs = sourceEndMs,
        existing = existing,
        pendingStore = pendingStore,
        pictureStore = pictureStore,
        journal = journal,
        candidateFileExists = fileExists,
        sensitiveRedactionEnabled = sensitiveRedactionEnabled,
        nowMs = nowMs
    )
}
