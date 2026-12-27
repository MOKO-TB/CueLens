package com.cuelens.app

import com.cuelens.app.data.ClipEntity
import com.cuelens.app.edge.ManualRedactionCodec
import com.cuelens.app.prepublish.PrePublishCheckEngine
import com.cuelens.app.prepublish.PrePublishCheckInput
import com.cuelens.app.prepublish.PrePublishPlatform
import com.cuelens.app.prepublish.PrePublishStatus
import com.cuelens.app.replace.PictureFitMode
import com.cuelens.app.replace.PictureReplacementAssociation
import com.cuelens.app.replace.PictureReplacementDraft
import com.cuelens.app.replace.PictureReplacementEngine
import com.cuelens.app.replace.PictureReplacementSemantics
import com.cuelens.app.replace.ReplacementIssueCode
import com.cuelens.app.replace.ReplacementStatus
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 任务卡 07 · 只换画面、保留原声：映射引擎 / 红action / 失效 / 发布前检查的 JVM 核心回归。
 * 与导出实测证据（evidence/export_primary_10s.mp4）对应同一引擎与同一时间口径。
 */
class PictureReplacementEngineTest {

    private val mainMask = """[{"id":"mainmask","l":0.75,"t":0.70,"r":0.95,"b":0.85,"e":"MOSAIC","s":0,"en":0}]"""
    private val suppMask = """[{"id":"suppmask","l":0.05,"t":0.05,"r":0.28,"b":0.25,"e":"MOSAIC","s":0,"en":0}]"""
    private val scanned = JSONObject()
        .put("ts", 1798287000000L).put("engine", "fixture").put("frames", 3)
        .put("found", 0).put("auto", 0).put("elapsed", 12L).put("noFrame", false).toString()
    private val noFrameScanned = JSONObject()
        .put("ts", 1798287000000L).put("engine", "fixture").put("frames", 0)
        .put("found", 0).put("auto", 0).put("elapsed", 12L).put("noFrame", true).toString()

    private fun clip(
        id: Long,
        path: String,
        durationMs: Long,
        trimStartMs: Long = 0L,
        trimEndMs: Long = 0L,
        speed: Float = 1f,
        includeInEdit: Boolean = true,
        order: Int = 0,
        projectId: Long = 1L,
        manualJson: String = "",
        scanJson: String = ""
    ): ClipEntity = ClipEntity(
        id = id,
        projectId = projectId,
        filePath = path,
        durationMs = durationMs,
        shotType = "MEDIUM",
        sharpnessScore = 80,
        exposureScore = 80,
        stabilityScore = 80,
        engineTag = "test",
        timelineOrder = order,
        includeInEdit = includeInEdit,
        trimStartMs = trimStartMs,
        trimEndMs = trimEndMs,
        speed = speed,
        manualRedactRegionsJson = manualJson,
        sensitiveScanJson = scanJson
    )

    private fun mainClip(trimStartMs: Long = 0L, trimEndMs: Long = 0L, speed: Float = 1f, order: Int = 0) =
        clip(1L, "/tmp/main_10s.mp4", 10_000L, trimStartMs, trimEndMs, speed, true, order, manualJson = mainMask, scanJson = scanned)

    private fun supplementClip(trimEndMs: Long = 0L, scanJson: String = scanned) =
        clip(2L, "/tmp/supplement_wide.mp4", 3_000L, 0L, trimEndMs, includeInEdit = false, order = 1, manualJson = suppMask, scanJson = scanJson)

    private fun assoc(
        id: String = "replace-1-1-1000",
        mainId: Long = 1L,
        targetStartMs: Long = 3_000L,
        targetEndMs: Long = 5_000L,
        suppId: Long = 2L,
        sourceStartMs: Long = 0L,
        sourceEndMs: Long = 3_000L,
        fit: PictureFitMode = PictureFitMode.FIT,
        projectId: Long = 1L
    ) = PictureReplacementAssociation(
        associationId = id, projectId = projectId, mainClipId = mainId,
        targetStartMs = targetStartMs, targetEndMs = targetEndMs,
        supplementClipId = suppId, sourceStartMs = sourceStartMs, sourceEndMs = sourceEndMs,
        fitMode = fit, createdAtMs = 1_000L, updatedAtMs = 1_000L
    )

    private fun draft(
        mainId: Long = 1L,
        targetStartMs: Long = 3_000L,
        targetEndMs: Long = 5_000L,
        suppId: Long = 2L,
        sourceStartMs: Long = 0L,
        sourceEndMs: Long = 3_000L,
        fit: PictureFitMode = PictureFitMode.FIT,
        projectId: Long = 1L
    ) = PictureReplacementDraft(
        projectId = projectId, mainClipId = mainId,
        targetStartMs = targetStartMs, targetEndMs = targetEndMs,
        supplementClipId = suppId, sourceStartMs = sourceStartMs, sourceEndMs = sourceEndMs, fitMode = fit
    )

    @Test
    fun acceptance_10sMainTarget3to5MapsExactlyAndOwnRedactionIsNeverCrossApplied() {
        val main = mainClip()
        val supp = supplementClip()
        val clips = listOf(main, supp)
        val r = PictureReplacementEngine.resolveAll(1L, clips, listOf(assoc())).single()

        assertEquals(ReplacementStatus.VALID, r.status)
        assertTrue(r.issues.isEmpty())
        assertTrue(r.redactionVerified)
        assertTrue(r.isExportable)
        assertEquals(1L, r.mainClipId)
        assertEquals(2L, r.supplementClipId)
        // 目标 3–5s（2s）在时间线全局 3–5s；成片总长不变；补充片静音 1× 只用前 2s 源
        assertEquals(3_000L, r.globalOutputStartMs)
        assertEquals(5_000L, r.globalOutputEndMs)
        assertEquals(2_000L, r.targetPlayMs)
        assertEquals(3_000L, r.targetOutputStartMs)
        assertEquals(5_000L, r.targetOutputEndMs)
        assertEquals(10_000L, r.mainGlobalEndMs)
        assertEquals(0L, r.effectiveSourceStartMs)
        assertEquals(2_000L, r.effectiveSourceEndMs)
        assertEquals(PictureFitMode.FIT, r.supplementFitMode)

        // 播放器 / 导出器 / 发布前检查共用的命中函数：边界按 [start,end) 左闭右开
        val list = listOf(r)
        assertNull(PictureReplacementEngine.activeAtGlobalMs(list, 2_999L))
        assertEquals(r.associationId, PictureReplacementEngine.activeAtGlobalMs(list, 3_000L)?.associationId)
        assertEquals(r.associationId, PictureReplacementEngine.activeAtGlobalMs(list, 4_999L)?.associationId)
        assertNull(PictureReplacementEngine.activeAtGlobalMs(list, 5_000L))

        // 补充画面只解码补充片自己的脱敏框；主片遮罩绝不进入 supplementRedactionRegions
        assertEquals(listOf("suppmask"), r.supplementRedactionRegions.map { it.id })
        val mainRegions = ManualRedactionCodec.decode(main.manualRedactRegionsJson)
        assertEquals(listOf("mainmask"), mainRegions.map { it.id })
        assertFalse(r.supplementRedactionRegions.any { it.id == "mainmask" })
    }

    @Test
    fun redactionNotVerifiedStillPreviewsWithOwnMaskButBlocksExportAndPrepublish() {
        val main = mainClip()
        val suppNoScan = supplementClip(scanJson = "")
        val r = PictureReplacementEngine.resolveAll(1L, listOf(main, suppNoScan), listOf(assoc())).single()
        // 仅脱敏待补：映射仍 VALID（可预览并显示「待补扫描」），但不可导出
        assertEquals(ReplacementStatus.VALID, r.status)
        assertFalse(r.redactionVerified)
        assertFalse(r.isExportable)
        assertTrue(r.issues.any { it.code == ReplacementIssueCode.REDACTION_NOT_VERIFIED })
        assertNotNull(PictureReplacementEngine.activeAtGlobalMs(listOf(r), 3_500L))
        assertTrue(PictureReplacementEngine.exportBlockingIssues(listOf(r)).isNotEmpty())

        // 扫描无有效帧（noFrame=true）同样视为无法保证
        val noFrame = PictureReplacementEngine.resolveAll(1L, listOf(main, supplementClip(scanJson = noFrameScanned)), listOf(assoc())).single()
        assertFalse(noFrame.redactionVerified)
        assertTrue(PictureReplacementEngine.exportBlockingIssues(listOf(noFrame)).isNotEmpty())

        // 素材详情完成扫描（sensitiveScanJson 有效）后解除拦截
        val scannedSupp = supplementClip(scanJson = scanned)
        val ok = PictureReplacementEngine.resolveAll(1L, listOf(main, scannedSupp), listOf(assoc())).single()
        assertTrue(ok.redactionVerified)
        assertTrue(PictureReplacementEngine.exportBlockingIssues(listOf(ok)).isEmpty())
        // 关闭敏感信息自动脱敏时按既有策略仅应用补充片自身手动 / 模板框（不要求扫描）
        assertTrue(PictureReplacementEngine.redactionVerified(suppNoScan, sensitiveRedactionEnabled = false))

        // 发布前检查与导出共用同一份映射：脱敏未确认 → FAIL 且指向「去脱敏」；通过后 PASS
        val project = com.cuelens.app.data.ProjectEntity(id = 1L, title = "测试", templateName = "T", userIntent = "", sharingScope = "PRIVATE")
        val failReport = PrePublishCheckEngine.evaluate(
            PrePublishCheckInput(project = project, clips = listOf(main, suppNoScan), pictureReplacements = listOf(r))
        )
        val failItem = failReport.items.first { it.id == PrePublishCheckEngine.RULE_PICTURE_REPLACEMENT }
        assertEquals(PrePublishStatus.FAIL, failItem.status)
        assertEquals(com.cuelens.app.prepublish.PrePublishAction.REDACTION, failItem.action)
        assertEquals(2L, failItem.actionClipId)
        assertTrue(failItem.reason.contains("未能保证脱敏"))

        val passReport = PrePublishCheckEngine.evaluate(
            PrePublishCheckInput(project = project, clips = listOf(main, scannedSupp), pictureReplacements = listOf(ok))
        )
        val passItem = passReport.items.first { it.id == PrePublishCheckEngine.RULE_PICTURE_REPLACEMENT }
        assertEquals(PrePublishStatus.PASS, passItem.status)
        assertTrue(passItem.reason.contains("同一份时间映射"))
        assertTrue(passItem.details.any { it.contains("静音") && it.contains("0:03.0–0:05.0") })
    }

    @Test
    fun draftValidationEnforcesNonOverlapSourceLengthSourceWindowAndSameSource() {
        val main = mainClip()
        val supp = supplementClip()
        val clips = listOf(main, supp, main.copy(id = 3L, filePath = "/tmp/other.mp4"))

        // 正常草稿
        assertTrue(PictureReplacementEngine.validateDraft(draft(), clips).valid)

        // 与已有 3–5s 重叠（首版同一主片内只允许互不重叠区间）
        val existing = listOf(assoc(id = "existing"))
        val overlap = PictureReplacementEngine.validateDraft(draft(targetStartMs = 4_000L, targetEndMs = 6_000L), clips, existing)
        assertFalse(overlap.valid)
        assertTrue(overlap.conflict)
        assertTrue(overlap.issues.any { it.code == ReplacementIssueCode.TARGET_OVERLAP && it.message.contains("互不重叠") })
        // 边界相接不算重叠
        val touching = PictureReplacementEngine.validateDraft(draft(targetStartMs = 5_000L, targetEndMs = 7_000L), clips, existing)
        assertTrue(touching.valid)

        // 目标过短
        val tooShort = PictureReplacementEngine.validateDraft(draft(targetStartMs = 3_000L, targetEndMs = 3_400L), clips)
        assertFalse(tooShort.valid)
        assertTrue(tooShort.issues.any { it.code == ReplacementIssueCode.TARGET_TOO_SHORT })

        // 目标越界
        val outside = PictureReplacementEngine.validateDraft(draft(targetStartMs = 9_000L, targetEndMs = 11_000L), clips)
        assertFalse(outside.valid)
        assertTrue(outside.issues.any { it.code == ReplacementIssueCode.TARGET_OUTSIDE_CLIP })

        // 源片太短：目标需要 2.0s，补充片只选 1.0s → 报源片太短 + 给出「缩短覆盖」建议 [3.0,4.0)
        val short = PictureReplacementEngine.validateDraft(draft(sourceEndMs = 1_000L), clips)
        assertFalse(short.valid)
        assertTrue(short.issues.any { it.code == ReplacementIssueCode.SUPPLEMENT_TOO_SHORT && it.message.contains("请先缩短覆盖或改选") })
        assertEquals(1_000L, short.shortfallMs)
        val suggested = PictureReplacementEngine.suggestShortenedTarget(main, 3_000L, 5_000L, 1_000L)!!
        assertEquals(3_000L to 4_000L, suggested)
        val shortened = PictureReplacementEngine.validateDraft(
            draft(targetStartMs = suggested.first, targetEndMs = suggested.second, sourceEndMs = 1_000L), clips
        )
        assertTrue(shortened.valid)

        // 源范围超出补充片有效窗口 / 与主片同源 / 补充片缺失
        val badRange = PictureReplacementEngine.validateDraft(draft(sourceEndMs = 3_500L), clips)
        assertTrue(badRange.issues.any { it.code == ReplacementIssueCode.SUPPLEMENT_RANGE_INVALID })
        val sameSource = PictureReplacementEngine.validateDraft(draft(suppId = 3L), listOf(main, supp, main.copy(id = 3L)))
        assertTrue(sameSource.issues.any { it.code == ReplacementIssueCode.SUPPLEMENT_SAME_SOURCE })
        val missingSupp = PictureReplacementEngine.validateDraft(draft(suppId = 9L), clips)
        assertTrue(missingSupp.issues.any { it.code == ReplacementIssueCode.SUPPLEMENT_MISSING })
        // 文件缺失
        val missingFile = PictureReplacementEngine.validateDraft(draft(), clips, fileExists = { it.endsWith("main_10s.mp4") })
        assertTrue(missingFile.issues.any { it.code == ReplacementIssueCode.SUPPLEMENT_FILE_MISSING })
    }

    @Test
    fun mainTrimMoveSpeedAndSplitRecomputeMappingOrInvalidateExplicitly() {
        val main = mainClip()
        val supp = supplementClip()
        val assoc = assoc()

        // 移动（前面插入另一个已入剪片段）：目标全局位置随主片起点平移，源区间不变
        val before = clip(9L, "/tmp/before.mp4", 4_000L, order = 0)
        val shifted = PictureReplacementEngine.resolveAll(1L, listOf(before, main.copy(timelineOrder = 1), supp), listOf(assoc)).single()
        assertEquals(ReplacementStatus.VALID, shifted.status)
        assertEquals(4_000L, shifted.mainGlobalStartMs)
        assertEquals(7_000L, shifted.globalOutputStartMs)
        assertEquals(9_000L, shifted.globalOutputEndMs)

        // 主片变速 1.25×：总长 10s → 8.0s；目标 3–5s → 成片 2.4–4.0s（1.6s 画面）；补充片只用前 1.6s 源
        val fast = PictureReplacementEngine.resolveAll(1L, listOf(mainClip(speed = 1.25f), supp), listOf(assoc)).single()
        assertEquals(ReplacementStatus.VALID, fast.status)
        assertEquals(8_000L, fast.mainGlobalEndMs)
        assertEquals(2_400L, fast.globalOutputStartMs)
        assertEquals(4_000L, fast.globalOutputEndMs)
        assertEquals(1_600L, fast.targetPlayMs)
        assertEquals(0L, fast.effectiveSourceStartMs)
        assertEquals(1_600L, fast.effectiveSourceEndMs)
        // 主片 2× 时目标成片 1.0s（仍 ≥0.3s），映射成立
        val fast2 = PictureReplacementEngine.resolveAll(1L, listOf(mainClip(speed = 2f), supp), listOf(assoc)).single()
        assertEquals(ReplacementStatus.VALID, fast2.status)
        assertEquals(1_500L, fast2.globalOutputStartMs)
        assertEquals(2_500L, fast2.globalOutputEndMs)
        assertEquals(1_000L, fast2.targetPlayMs)

        // 主片裁剪到 [0,4.0s]：目标 3–5s 已越界 → 显式失效（不静默改成 3–4s 或忽略）
        val trimmedOut = PictureReplacementEngine.resolveAll(1L, listOf(mainClip(trimEndMs = 4_000L), supp), listOf(assoc)).single()
        assertEquals(ReplacementStatus.INVALID, trimmedOut.status)
        assertTrue(trimmedOut.issues.any { it.code == ReplacementIssueCode.TARGET_OUTSIDE_CLIP && it.message.contains("裁剪") })
        assertFalse(trimmedOut.isExportable)
        assertTrue(PictureReplacementEngine.exportBlockingIssues(listOf(trimmedOut)).isNotEmpty())
        // 裁剪到 [1.0s,10.0s]：目标完整保留，映射起点按新有效窗口重算为 2–4s
        val trimmedIn = PictureReplacementEngine.resolveAll(1L, listOf(mainClip(trimStartMs = 1_000L), supp), listOf(assoc)).single()
        assertEquals(ReplacementStatus.VALID, trimmedIn.status)
        assertEquals(2_000L, trimmedIn.globalOutputStartMs)
        assertEquals(4_000L, trimmedIn.globalOutputEndMs)

        // 拆分：在 2.0s 拆开 → 左 [0,2.0s]、右 [2.0s,10.0s]；目标 3–5s 完整落在右半段 → 自动跟随
        val left = mainClip(trimEndMs = 2_000L, order = 0)
        val right = clip(5L, "/tmp/main_10s.mp4", 10_000L, trimStartMs = 2_000L, trimEndMs = 10_000L, order = 1, manualJson = mainMask)
        val followed = PictureReplacementEngine.resolveAll(1L, listOf(left, right, supp), listOf(assoc)).single()
        assertEquals(ReplacementStatus.VALID, followed.status)
        assertTrue(followed.followedSplit)
        assertEquals(5L, followed.mainClipId)
        assertEquals(3_000L, followed.globalOutputStartMs)
        assertEquals(5_000L, followed.globalOutputEndMs)
        assertEquals(2_000L, followed.effectiveSourceEndMs)

        // 拆分：在 4.0s 拆开 → 目标 3–5s 跨拆分边界 → 显式失效，提示重选 / 移除
        val left2 = mainClip(trimEndMs = 4_000L, order = 0)
        val right2 = clip(5L, "/tmp/main_10s.mp4", 10_000L, trimStartMs = 4_000L, trimEndMs = 10_000L, order = 1, manualJson = mainMask)
        val crossing = PictureReplacementEngine.resolveAll(1L, listOf(left2, right2, supp), listOf(assoc)).single()
        assertEquals(ReplacementStatus.INVALID, crossing.status)
        assertTrue(crossing.issues.any { it.code == ReplacementIssueCode.TARGET_OUTSIDE_CLIP && it.message.contains("拆分") })
    }

    @Test
    fun invalidAssociationsAndOverlapsAreExplicitAndBlockExport() {
        val main = mainClip()
        val supp = supplementClip()

        // 补充片被裁到 1.5s：已保存源范围 0–3.0s 越界 → 失效
        val suppTrimmed = PictureReplacementEngine.resolveAll(1L, listOf(main, supplementClip(trimEndMs = 1_500L)), listOf(assoc())).single()
        assertEquals(ReplacementStatus.INVALID, suppTrimmed.status)
        assertTrue(suppTrimmed.issues.any { it.code == ReplacementIssueCode.SUPPLEMENT_RANGE_INVALID && it.message.contains("重选源范围或移除") })

        // 补充片源范围仅 1.0s 但目标成片需 2.0s → 源片太短
        val suppShort = PictureReplacementEngine.resolveAll(1L, listOf(main, supp), listOf(assoc(sourceEndMs = 1_000L))).single()
        assertEquals(ReplacementStatus.INVALID, suppShort.status)
        assertTrue(suppShort.issues.any { it.code == ReplacementIssueCode.SUPPLEMENT_TOO_SHORT && it.message.contains("缩短覆盖") })

        // 补充片缺失 / 文件缺失
        val missingSupp = PictureReplacementEngine.resolveAll(1L, listOf(main), listOf(assoc())).single()
        assertEquals(ReplacementStatus.INVALID, missingSupp.status)
        assertTrue(missingSupp.issues.any { it.code == ReplacementIssueCode.SUPPLEMENT_MISSING })
        val missingFile = PictureReplacementEngine.resolveAll(1L, listOf(main, supp), listOf(assoc()), fileExists = { it.endsWith("main_10s.mp4") }).single()
        assertEquals(ReplacementStatus.INVALID, missingFile.status)
        assertTrue(missingFile.issues.any { it.code == ReplacementIssueCode.SUPPLEMENT_FILE_MISSING })

        // 同一主片两条重叠关联（例如旧数据 / 工程包）：双方都标冲突失效
        val overlapping = PictureReplacementEngine.resolveAll(
            1L, listOf(main, supp),
            listOf(assoc(id = "a", targetStartMs = 3_000L, targetEndMs = 5_000L), assoc(id = "b", targetStartMs = 4_000L, targetEndMs = 6_000L))
        )
        assertEquals(2, overlapping.size)
        assertTrue(overlapping.all { it.status == ReplacementStatus.INVALID })
        assertTrue(overlapping.all { r -> r.issues.any { it.code == ReplacementIssueCode.TARGET_OVERLAP } })
        assertTrue(PictureReplacementEngine.exportBlockingIssues(overlapping).size >= 2)

        // 主片未入剪 → 失效
        val mainOff = main.copy(includeInEdit = false)
        val off = PictureReplacementEngine.resolveAll(1L, listOf(mainOff, supp), listOf(assoc())).single()
        assertEquals(ReplacementStatus.INVALID, off.status)
        assertTrue(off.issues.any { it.code == ReplacementIssueCode.MAIN_CLIP_NOT_INCLUDED || it.code == ReplacementIssueCode.TARGET_OUTSIDE_CLIP })
    }

    @Test
    fun associationsJsonRoundTripsAndSemanticsVersionIsStable() {
        val original = assoc(fit = PictureFitMode.CROP)
        val json = original.toJson()
        assertEquals(PictureReplacementSemantics.SEMANTICS, json.getString("semantics"))
        assertEquals(PictureReplacementSemantics.VERSION, json.getInt("version"))
        assertEquals(original, PictureReplacementAssociation.fromJson(json))
        // 损坏 / 缺字段条目安全返回 null
        assertNull(PictureReplacementAssociation.fromJson(JSONObject().put("associationId", "")))
        assertNull(PictureReplacementAssociation.fromJson(JSONObject().put("associationId", "x")))
        assertEquals(PictureFitMode.FIT, PictureFitMode.fromCodeSafe("unknown"))
    }
}
