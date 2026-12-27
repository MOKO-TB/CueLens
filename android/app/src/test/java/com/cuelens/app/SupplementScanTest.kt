package com.cuelens.app

import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.ClipSensitiveScanSql
import com.cuelens.app.data.ProjectEntity
import com.cuelens.app.edge.ManualRedactionCodec
import com.cuelens.app.model.ManualRedactionRegion
import com.cuelens.app.model.RedactionEffect
import com.cuelens.app.model.RedactionSource
import com.cuelens.app.model.SensitiveCategory
import com.cuelens.app.prepublish.PrePublishAction
import com.cuelens.app.prepublish.PrePublishCheckEngine
import com.cuelens.app.prepublish.PrePublishCheckInput
import com.cuelens.app.prepublish.PrePublishStatus
import com.cuelens.app.privacy.SensitiveRedactionRules
import com.cuelens.app.privacy.SensitiveScanInfo
import com.cuelens.app.replace.PictureFitMode
import com.cuelens.app.replace.PictureReplacementAssociation
import com.cuelens.app.replace.PictureReplacementEngine
import com.cuelens.app.replace.ReplacementIssueCode
import com.cuelens.app.replace.ReplacementStatus
import com.cuelens.app.replace.SupplementClipScanner
import com.cuelens.app.replace.SupplementScanCoordinator
import com.cuelens.app.replace.SupplementScanOutcome
import com.cuelens.app.replace.SupplementScanPhase
import com.cuelens.app.replace.SupplementScanRules
import com.cuelens.app.replace.SupplementScanTarget
import com.cuelens.app.replace.SupplementScanUiState
import com.cuelens.app.replace.SupplementScanWriter
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.sql.DriverManager
import java.util.concurrent.atomic.AtomicInteger

/**
 * R11 · 补充素材一键隐私扫描（按素材 ID）回归：
 * 纯规则（工程 / 素材 / 文件 / 总开关 / 无有效帧）、并发合并、取消、切工程 / 删除 / 换源 / 裁剪变化的旧回调隔离、
 * 引擎失败重试、无有效帧不视为通过且不自动循环、手工框保留、两处共用一素材一起刷新、受保护 SQL 只改两列。
 */
class SupplementScanTest {

    // ------------------------------------------------------------------
    // 夹具
    // ------------------------------------------------------------------

    private fun clip(
        id: Long,
        projectId: Long = 1L,
        filePath: String,
        durationMs: Long = 5_000L,
        trimStartMs: Long = 0L,
        trimEndMs: Long = 0L,
        include: Boolean = false,
        order: Int = 0,
        scanJson: String = "",
        manualJson: String = "",
        exemptJson: String = """[{"x":0.1,"y":0.2}]"""
    ) = ClipEntity(
        id = id,
        projectId = projectId,
        filePath = filePath,
        durationMs = durationMs,
        shotType = "MEDIUM",
        sharpnessScore = 80,
        exposureScore = 80,
        stabilityScore = 80,
        engineTag = "test",
        timelineOrder = order,
        includeInEdit = include,
        selectionReason = "夹具 #$id",
        subtitleDraft = "字幕 #$id",
        trimStartMs = trimStartMs,
        trimEndMs = trimEndMs,
        speed = 1.25f,
        volumeGain = 0.5f,
        exemptFaceCentersJson = exemptJson,
        manualRedactRegionsJson = manualJson,
        sensitiveScanJson = scanJson
    )

    private fun assoc(
        id: String,
        mainClipId: Long,
        supplementClipId: Long,
        projectId: Long = 1L,
        targetStartMs: Long = 300L,
        targetEndMs: Long = 2_800L,
        sourceEndMs: Long = 5_000L
    ) = PictureReplacementAssociation(
        associationId = id,
        projectId = projectId,
        mainClipId = mainClipId,
        targetStartMs = targetStartMs,
        targetEndMs = targetEndMs,
        supplementClipId = supplementClipId,
        sourceStartMs = 0L,
        sourceEndMs = sourceEndMs,
        fitMode = PictureFitMode.FIT,
        createdAtMs = 1_000L,
        updatedAtMs = 1_000L
    )

    private fun manualBox(id: String = "manual_keep") = ManualRedactionRegion(
        id = id,
        leftNorm = 0.02f,
        topNorm = 0.02f,
        rightNorm = 0.10f,
        bottomNorm = 0.08f,
        effect = RedactionEffect.BLUR,
        source = RedactionSource.MANUAL,
        category = SensitiveCategory.LICENSE_PLATE,
        confidence = 1f,
        note = "人工手动框"
    )

    private fun templateBox(id: String = "tpl_keep") = ManualRedactionRegion(
        id = id,
        leftNorm = 0.70f,
        topNorm = 0.10f,
        rightNorm = 0.90f,
        bottomNorm = 0.30f,
        effect = RedactionEffect.MOSAIC,
        source = RedactionSource.TEMPLATE,
        category = SensitiveCategory.SCREEN_NOTIFICATION,
        confidence = 1f,
        note = "模板补框"
    )

    private fun autoPlate(id: String = "auto_plate") = ManualRedactionRegion(
        id = id,
        leftNorm = 0.25f,
        topNorm = 0.60f,
        rightNorm = 0.55f,
        bottomNorm = 0.78f,
        effect = RedactionEffect.MOSAIC,
        startMs = 0L,
        endMs = 0L,
        source = RedactionSource.SENSITIVE_AUTO,
        category = SensitiveCategory.LICENSE_PLATE,
        confidence = 0.82f,
        note = "蓝色车牌色块"
    )

    private fun outcome(
        detected: List<ManualRedactionRegion> = listOf(autoPlate()),
        frames: Int = 3,
        noFrame: Boolean = false
    ) = SupplementScanOutcome(
        detectedRegions = if (noFrame) emptyList() else detected,
        info = SensitiveScanInfo(
            scannedAtMs = 1_791_000_000_000L,
            engineLabel = "test-engine",
            sampledFrames = if (noFrame) 0 else frames,
            candidatesFound = if (noFrame) 0 else detected.size,
            autoRegions = if (noFrame) 0 else detected.size,
            elapsedMs = 12L,
            noFrame = noFrame
        )
    )

    private fun tempMedia(dir: File, name: String, bytes: Int = 64): File {
        val f = File(dir, name)
        f.writeBytes(ByteArray(bytes) { (it % 251).toByte() })
        return f
    }

    private fun scanJsonOf(clip: ClipEntity?): SensitiveScanInfo? =
        SensitiveRedactionRules.decodeScanInfo(clip?.sensitiveScanJson)

    private fun regionsOf(clip: ClipEntity?): List<ManualRedactionRegion> =
        ManualRedactionCodec.decode(clip?.manualRedactRegionsJson)

    /** 可控扫描器：第一次调用挂在 [release] 上，用于并发 / 取消 / 旧回调测试。 */
    private inner class GatedScanner(
        private val gatedCalls: Int = 1,
        private val outcomeProvider: (Int) -> SupplementScanOutcome = { outcome() },
        private val failures: Map<Int, Throwable> = emptyMap()
    ) : SupplementClipScanner {
        val calls = AtomicInteger(0)
        val started = CompletableDeferred<SupplementScanTarget>()
        val release = CompletableDeferred<Unit>()

        override suspend fun scan(target: SupplementScanTarget): SupplementScanOutcome {
            val n = calls.incrementAndGet()
            if (n == 1) started.complete(target)
            if (n <= gatedCalls) release.await()
            failures[n]?.let { throw it }
            return outcomeProvider(n)
        }
    }

    /** 内存素材库 + 与生产一致的受保护写入语义（按快照 / 期望脱敏框比对，不一致影响 0 行）。 */
    private class FakeClipStore(initial: List<ClipEntity>) {
        val clips: MutableMap<Long, ClipEntity> = initial.associateBy { it.id }.toMutableMap()
        val writeAttempts = AtomicInteger(0)
        val successfulWrites = AtomicInteger(0)
        var rejectWrites: Int = 0

        val load: suspend (Long) -> ClipEntity? = { id -> clips[id] }

        val writer = SupplementScanWriter { target, expectedRegionsJson, regionsJson, scanJson ->
            writeAttempts.incrementAndGet()
            if (rejectWrites > 0) {
                rejectWrites -= 1
                false
            } else {
                val latest = clips[target.clipId]
                if (latest == null || !target.matchesClip(latest) ||
                    latest.manualRedactRegionsJson != expectedRegionsJson
                ) {
                    false
                } else {
                    clips[target.clipId] = latest.copy(
                        manualRedactRegionsJson = regionsJson,
                        sensitiveScanJson = scanJson
                    )
                    successfulWrites.incrementAndGet()
                    true
                }
            }
        }
    }

    private fun coordinator(
        store: FakeClipStore,
        scanner: SupplementClipScanner,
        scope: CoroutineScope,
        states: MutableMap<Long, SupplementScanUiState?>,
        activeProject: () -> Long? = { 1L },
        enabled: () -> Boolean = { true }
    ) = SupplementScanCoordinator(
        scope = scope,
        activeProjectId = activeProject,
        sensitiveRedactionEnabled = enabled,
        loadClip = store.load,
        scanner = scanner,
        writer = store.writer,
        onState = { clipId, state -> states[clipId] = state },
        clock = { 9_999L }
    )

    private suspend fun awaitState(
        states: Map<Long, SupplementScanUiState?>,
        clipId: Long,
        timeoutMs: Long = 5_000L,
        predicate: (SupplementScanUiState?) -> Boolean
    ): SupplementScanUiState? = withTimeout(timeoutMs) {
        while (!predicate(states[clipId])) delay(5)
        states[clipId]
    }

    // ------------------------------------------------------------------
    // 1) 纯规则：工程 / 关联 / 素材 / 文件可读性 / 总开关 / 已完成 / 无有效帧
    // ------------------------------------------------------------------

    @Test
    fun rulesCheckProjectClipFileToggleAndNeverLoopOnMissingOrNoFrame() {
        val dir = Files.createTempDirectory("r11_rules").toFile()
        try {
            val readable = tempMedia(dir, "supp.mp4")
            val empty = File(dir, "empty.mp4").apply { writeBytes(ByteArray(0)) }
            val scanned = clip(6L, filePath = readable.absolutePath, scanJson = """{"ts":100,"engine":"t","frames":3,"found":0,"auto":0,"elapsed":5,"noFrame":false}""")
            val noFrame = clip(7L, filePath = readable.absolutePath, scanJson = """{"ts":100,"engine":"t","frames":0,"found":0,"auto":0,"elapsed":5,"noFrame":true}""")
            val unscanned = clip(8L, filePath = readable.absolutePath)
            val missing = clip(9L, filePath = File(dir, "nope.mp4").absolutePath)
            val emptyFile = clip(10L, filePath = empty.absolutePath)

            // 未扫描 + 文件可读 → 可扫描
            assertTrue(SupplementScanRules.readiness(1L, 1L, unscanned, true) is SupplementScanRules.Readiness.Ready)
            assertEquals(SupplementScanRules.Decision.Start, SupplementScanRules.decide(1L, 1L, unscanned, true))
            // 工程已切换 → 不启动、不读媒体
            val wrongProject = SupplementScanRules.readiness(2L, 1L, unscanned, true) as SupplementScanRules.Readiness.NotReady
            assertEquals(SupplementScanRules.NotReadyKind.PROJECT_MISMATCH, wrongProject.kind)
            assertTrue(SupplementScanRules.decide(2L, 1L, unscanned, true) is SupplementScanRules.Decision.Blocked)
            // 素材不存在 / 不属于工程 → 缺素材（重选 / 移除，不循环扫描）
            assertEquals(SupplementScanRules.NotReadyKind.MISSING_CLIP, (SupplementScanRules.readiness(1L, 1L, null, true) as SupplementScanRules.Readiness.NotReady).kind)
            assertEquals(SupplementScanRules.NotReadyKind.MISSING_CLIP, (SupplementScanRules.readiness(1L, 1L, unscanned.copy(projectId = 2L), true) as SupplementScanRules.Readiness.NotReady).kind)
            // 文件缺失 / 为空 → 不提供扫描入口
            assertEquals(SupplementScanRules.NotReadyKind.MISSING_FILE, (SupplementScanRules.readiness(1L, 1L, missing, true) as SupplementScanRules.Readiness.NotReady).kind)
            assertEquals(SupplementScanRules.NotReadyKind.MISSING_FILE, (SupplementScanRules.readiness(1L, 1L, emptyFile, true) as SupplementScanRules.Readiness.NotReady).kind)
            val missingDecision = SupplementScanRules.decide(1L, 1L, missing, true) as SupplementScanRules.Decision.Blocked
            assertTrue(missingDecision.missing)
            // 总开关关闭 → 不启动
            assertEquals(SupplementScanRules.NotReadyKind.DISABLED, (SupplementScanRules.readiness(1L, 1L, unscanned, false) as SupplementScanRules.Readiness.NotReady).kind)
            assertTrue(SupplementScanRules.decide(1L, 1L, unscanned, false) is SupplementScanRules.Decision.Blocked)
            // 已完成 → 不重复扫描（普通入口）
            assertEquals(SupplementScanRules.Decision.AlreadyVerified, SupplementScanRules.decide(1L, 1L, scanned, true))
            assertEquals(SupplementScanRules.Decision.AlreadyVerified, SupplementScanRules.decide(1L, 1L, scanned, true, force = false))
            // 显式「重新扫描」允许覆盖已完成 / 无有效帧记录，但仍要求工程 / 文件 / 总开关
            assertEquals(SupplementScanRules.Decision.Start, SupplementScanRules.decide(1L, 1L, scanned, true, force = true))
            // 无有效帧记录 → 普通入口不循环扫描，且绝不视为通过
            assertFalse(SupplementScanRules.isVerified(noFrame))
            assertTrue(SupplementScanRules.hasNoFrameRecord(noFrame))
            assertEquals(SupplementScanRules.Decision.NoFrameRecorded, SupplementScanRules.decide(1L, 1L, noFrame, true))
            assertEquals(SupplementScanRules.Decision.Start, SupplementScanRules.decide(1L, 1L, noFrame, true, force = true))
            assertEquals(SupplementScanRules.NotReadyKind.NO_FRAME_RECORDED, (SupplementScanRules.readiness(1L, 1L, noFrame, true) as SupplementScanRules.Readiness.NotReady).kind)
            // 已完成的有效扫描才算通过
            assertTrue(SupplementScanRules.isVerified(scanned))
            assertEquals(SupplementScanRules.NotReadyKind.ALREADY_VERIFIED, (SupplementScanRules.readiness(1L, 1L, scanned, true) as SupplementScanRules.Readiness.NotReady).kind)
            // 摘要：已完成 / 无有效帧分别如实描述
            assertTrue(SupplementScanRules.scanSummary(scanned, 6L)!!.contains("已扫描"))
            assertTrue(SupplementScanRules.scanSummary(noFrame, 7L)!!.contains("未抽到有效画面帧"))
        } finally {
            dir.deleteRecursively()
        }
    }

    // ------------------------------------------------------------------
    // 2) 并发合并 + 只写目标素材 + 两处共用同一素材一起刷新 + 关联 / 入剪数不变
    // ------------------------------------------------------------------

    @Test
    fun concurrentRequestsMergeAndBothAssociationsSharingOneSupplementRefreshTogether() = runBlocking {
        val dir = Files.createTempDirectory("r11_merge").toFile()
        try {
            val mainPath = tempMedia(dir, "main.mp4").absolutePath
            val main2Path = tempMedia(dir, "main2.mp4").absolutePath
            val suppPath = tempMedia(dir, "supp.mp4").absolutePath
            val otherPath = tempMedia(dir, "other.mp4").absolutePath
            val main1 = clip(1L, filePath = mainPath, durationMs = 10_000L, include = true, order = 0)
            val main2 = clip(2L, filePath = main2Path, durationMs = 10_000L, include = true, order = 1)
            val supp6 = clip(
                6L, filePath = suppPath, durationMs = 5_000L, include = false, order = 9,
                manualJson = ManualRedactionCodec.encode(listOf(manualBox(), templateBox()))
            )
            val other7 = clip(7L, filePath = otherPath, durationMs = 3_000L, include = false, order = 2)
            val otherProject = clip(20L, projectId = 2L, filePath = suppPath, durationMs = 5_000L, include = false)
            val store = FakeClipStore(listOf(main1, main2, supp6, other7, otherProject))
            val associations = listOf(
                assoc("replace-1-1-1000", mainClipId = 1L, supplementClipId = 6L, targetStartMs = 300L, targetEndMs = 2_800L),
                assoc("replace-1-2-1000", mainClipId = 2L, supplementClipId = 6L, targetStartMs = 0L, targetEndMs = 1_500L)
            )
            // 扫描前：两条关联都 VALID 但脱敏未核实，导出门禁拦截两条
            val before = PictureReplacementEngine.resolveAll(1L, store.clips.values.toList(), associations, sensitiveRedactionEnabled = true)
            assertEquals(2, before.size)
            assertTrue(before.all { it.status == ReplacementStatus.VALID && !it.redactionVerified })
            assertEquals(2, PictureReplacementEngine.exportBlockingIssues(before).size)
            assertEquals(2, associations.size)
            assertEquals(2, store.clips.values.count { it.projectId == 1L && it.includeInEdit })

            val scanner = GatedScanner()
            val states = mutableMapOf<Long, SupplementScanUiState?>()
            val coordinator = coordinator(store, scanner, this, states)

            assertTrue(coordinator.request(1L, 6L))
            // 连续点击 / 并发请求：同一工程同一素材合并，不重复读媒体
            assertTrue(coordinator.request(1L, 6L))
            assertTrue(coordinator.request(1L, 6L, force = false))
            scanner.started.await()
            assertEquals(1, scanner.calls.get())
            assertEquals(SupplementScanPhase.Running::class, states[6L]?.phase?.let { it::class })
            scanner.release.complete(Unit)
            val done = awaitState(states, 6L) { it?.phase is SupplementScanPhase.Verified }
            assertNotNull(done)
            assertEquals(1, scanner.calls.get())
            assertEquals(1, store.successfulWrites.get())

            // 只更新目标素材 #6 的两列；手工 / 模板框保留，旧自动框被替换；其它字段与其它素材 / 工程不变
            val updated = store.clips[6L]!!
            val merged = regionsOf(updated)
            assertEquals(setOf("manual_keep", "tpl_keep"), merged.filterNot { it.isAutoSensitive }.map { it.id }.toSet())
            assertTrue(merged.any { it.isAutoSensitive && it.id == "auto_plate" })
            val info = scanJsonOf(updated)!!
            assertTrue(info.isScanned && !info.noFrame && info.sampledFrames == 3 && info.autoRegions == 1)
            assertEquals(supp6.copy(manualRedactRegionsJson = updated.manualRedactRegionsJson, sensitiveScanJson = updated.sensitiveScanJson), updated)
            assertFalse(updated.includeInEdit)
            assertEquals(9, updated.timelineOrder)
            assertEquals(supp6.exemptFaceCentersJson, updated.exemptFaceCentersJson)
            assertEquals(supp6.subtitleDraft, updated.subtitleDraft)
            assertEquals(supp6.speed, updated.speed, 0f)
            assertEquals(supp6.filePath, updated.filePath)
            assertEquals(other7, store.clips[7L])
            assertEquals(otherProject, store.clips[20L])

            // 两处共用同一素材一起刷新：关联数、入剪数不变，门禁解除
            val after = PictureReplacementEngine.resolveAll(1L, store.clips.values.toList(), associations, sensitiveRedactionEnabled = true)
            assertEquals(2, after.size)
            assertTrue(after.all { it.isExportable })
            assertTrue(after.all { it.supplementRedactionRegions.count { r -> r.isAutoSensitive } == 1 })
            assertTrue(PictureReplacementEngine.exportBlockingIssues(after).isEmpty())
            assertEquals(2, associations.size)
            assertEquals(2, store.clips.values.count { it.projectId == 1L && it.includeInEdit })

            // 已完成后再请求：不重复扫描、不重复写入（连续点击安全）
            assertTrue(coordinator.request(1L, 6L))
            awaitState(states, 6L) { it?.phase is SupplementScanPhase.Verified }
            assertEquals(1, scanner.calls.get())
            assertEquals(1, store.writeAttempts.get())

            // 发布前检查：扫描前 FAIL → 扫描后 PASS，文案指向原地扫描而不是不存在的素材详情入口
            val project = ProjectEntity(id = 1L, title = "测试", templateName = "T", userIntent = "", sharingScope = "PRIVATE")
            val preBefore = PrePublishCheckEngine.evaluate(
                PrePublishCheckInput(project = project, clips = listOf(main1, main2, supp6), pictureReplacements = before)
            ).items.first { it.id == PrePublishCheckEngine.RULE_PICTURE_REPLACEMENT }
            assertEquals(PrePublishStatus.FAIL, preBefore.status)
            assertTrue(preBefore.reason.contains("扫描该素材"))
            assertFalse(preBefore.reason.contains("素材详情"))
            val preAfter = PrePublishCheckEngine.evaluate(
                PrePublishCheckInput(project = project, clips = store.clips.values.filter { it.projectId == 1L }, pictureReplacements = after)
            ).items.first { it.id == PrePublishCheckEngine.RULE_PICTURE_REPLACEMENT }
            assertEquals(PrePublishStatus.PASS, preAfter.status)
            assertTrue(before.first().issues.any { it.code == ReplacementIssueCode.REDACTION_NOT_VERIFIED && it.message.contains("扫描该素材") })
        } finally {
            dir.deleteRecursively()
        }
    }

    // ------------------------------------------------------------------
    // 3) 取消：不写库，可重新发起
    // ------------------------------------------------------------------

    @Test
    fun cancelDuringScanWritesNothingAndAllowsRestart() = runBlocking {
        val dir = Files.createTempDirectory("r11_cancel").toFile()
        try {
            val mainPath = tempMedia(dir, "main.mp4").absolutePath
            val suppPath = tempMedia(dir, "supp.mp4").absolutePath
            val main = clip(1L, filePath = mainPath, durationMs = 10_000L, include = true)
            val supp = clip(6L, filePath = suppPath, durationMs = 5_000L, include = false)
            val store = FakeClipStore(listOf(main, supp))
            val scanner = GatedScanner(gatedCalls = 1)
            val states = mutableMapOf<Long, SupplementScanUiState?>()
            val coordinator = coordinator(store, scanner, this, states)

            assertTrue(coordinator.request(1L, 6L))
            scanner.started.await()
            coordinator.cancel(1L, 6L)
            assertTrue(states[6L]?.phase is SupplementScanPhase.Cancelled)
            scanner.release.complete(Unit)
            // 让被取消的协程有机会恢复执行
            repeat(5) { delay(5) }
            assertEquals(0, store.successfulWrites.get())
            assertEquals(0, store.writeAttempts.get())
            assertTrue(states[6L]?.phase is SupplementScanPhase.Cancelled)
            assertEquals(6L, store.clips[6L]!!.id)
            assertEquals("", store.clips[6L]!!.sensitiveScanJson)

            // 取消后可以重新发起，结果正常写入
            assertTrue(coordinator.request(1L, 6L))
            val done = awaitState(states, 6L) { it?.phase is SupplementScanPhase.Verified }
            assertNotNull(done)
            assertEquals(2, scanner.calls.get())
            assertEquals(1, store.successfulWrites.get())
            assertTrue(scanJsonOf(store.clips[6L])!!.isScanned)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun cancelForAnotherProjectDoesNotAffectRunningScan() = runBlocking {
        val dir = Files.createTempDirectory("r11_cancel_other").toFile()
        try {
            val mainPath = tempMedia(dir, "main.mp4").absolutePath
            val suppPath = tempMedia(dir, "supp.mp4").absolutePath
            val store = FakeClipStore(
                listOf(
                    clip(1L, filePath = mainPath, durationMs = 10_000L, include = true),
                    clip(6L, filePath = suppPath, durationMs = 5_000L, include = false)
                )
            )
            val scanner = GatedScanner()
            val states = mutableMapOf<Long, SupplementScanUiState?>()
            val coordinator = coordinator(store, scanner, this, states)
            assertTrue(coordinator.request(1L, 6L))
            scanner.started.await()
            // 跨工程取消（工程 2）不得影响工程 1 的扫描
            coordinator.cancel(2L, 6L)
            assertTrue(states[6L]?.isRunning == true)
            scanner.release.complete(Unit)
            val done = awaitState(states, 6L) { it?.phase is SupplementScanPhase.Verified }
            assertNotNull(done)
            assertEquals(1, store.successfulWrites.get())
            assertTrue(scanJsonOf(store.clips[6L])!!.isScanned)
        } finally {
            dir.deleteRecursively()
        }
    }

    // ------------------------------------------------------------------
    // 4) 切工程 / 删除 / 换源 / 裁剪变化 / 文件变化：旧回调不得写入新素材
    // ------------------------------------------------------------------

    @Test
    fun projectSwitchDuringScanDiscardsOldCallbackAndClearsState() = runBlocking {
        val dir = Files.createTempDirectory("r11_project").toFile()
        try {
            val mainPath = tempMedia(dir, "main.mp4").absolutePath
            val suppPath = tempMedia(dir, "supp.mp4").absolutePath
            val main = clip(1L, filePath = mainPath, durationMs = 10_000L, include = true)
            val supp = clip(6L, filePath = suppPath, durationMs = 5_000L, include = false)
            val store = FakeClipStore(listOf(main, supp))
            val scanner = GatedScanner()
            val states = mutableMapOf<Long, SupplementScanUiState?>()
            var activeProject: Long? = 1L
            val coordinator = coordinator(store, scanner, this, states, activeProject = { activeProject })

            assertTrue(coordinator.request(1L, 6L))
            scanner.started.await()
            // 切到工程 2
            activeProject = 2L
            coordinator.onProjectChanged(2L)
            assertNull(states[6L])
            scanner.release.complete(Unit)
            repeat(8) { delay(5) }
            assertEquals(0, store.writeAttempts.get())
            assertEquals("", store.clips[6L]!!.sensitiveScanJson)
            assertNull(states[6L])

            // 即使没有显式通知（只改了当前工程），旧回调也因工程不一致被丢弃
            activeProject = 1L
            coordinator.onProjectChanged(1L)
            val scanner2 = GatedScanner()
            val states2 = mutableMapOf<Long, SupplementScanUiState?>()
            val coordinator2 = coordinator(store, scanner2, this, states2, activeProject = { activeProject })
            assertTrue(coordinator2.request(1L, 6L))
            scanner2.started.await()
            activeProject = 2L
            scanner2.release.complete(Unit)
            awaitState(states2, 6L) { it == null }
            repeat(5) { delay(5) }
            assertEquals(0, store.writeAttempts.get())
            assertEquals("", store.clips[6L]!!.sensitiveScanJson)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun deletedOrChangedSourceTrimOrFileDuringScanIsNeverWritten() = runBlocking {
        val dir = Files.createTempDirectory("r11_stale").toFile()
        try {
            val mainPath = tempMedia(dir, "main.mp4").absolutePath
            data class Case(val name: String, val mutate: (FakeClipStore, File, ClipEntity) -> Unit, val expectRetryable: Boolean)

            val cases = listOf(
                Case("deleted", { store, _, _ -> store.clips.remove(6L) }, false),
                Case("sourceChanged", { store, dir, c ->
                    val newPath = tempMedia(dir, "supp_new.mp4").absolutePath
                    store.clips[6L] = c.copy(filePath = newPath)
                }, true),
                Case("trimChanged", { store, _, c -> store.clips[6L] = c.copy(trimStartMs = 500L) }, true),
                Case("trimEndChanged", { store, _, c -> store.clips[6L] = c.copy(trimEndMs = 4_000L) }, true),
                Case("durationChanged", { store, _, c -> store.clips[6L] = c.copy(durationMs = 6_000L) }, true),
                Case("fileReplacedInPlace", { _, dir, _ -> tempMedia(dir, "supp.mp4", bytes = 128) }, true)
            )
            cases.forEach { case ->
                val suppPath = tempMedia(dir, "supp.mp4", bytes = 64).absolutePath
                val main = clip(1L, filePath = mainPath, durationMs = 10_000L, include = true)
                val supp = clip(6L, filePath = suppPath, durationMs = 5_000L, include = false)
                val store = FakeClipStore(listOf(main, supp))
                val scanner = GatedScanner()
                val states = mutableMapOf<Long, SupplementScanUiState?>()
                val coordinator = coordinator(store, scanner, this, states)
                assertTrue(case.name, coordinator.request(1L, 6L))
                scanner.started.await()
                case.mutate(store, dir, supp)
                scanner.release.complete(Unit)
                val terminal = awaitState(states, 6L) { it != null && !it.isRunning }
                assertTrue("${case.name}: 应停在 Failed，实际 ${terminal?.phase}", terminal?.phase is SupplementScanPhase.Failed)
                val failed = terminal!!.phase as SupplementScanPhase.Failed
                assertEquals("${case.name}: retryable", case.expectRetryable, failed.retryable)
                assertEquals("${case.name}: 不应写入", 0, store.successfulWrites.get())
                assertEquals("${case.name}: 不应调用写入", 0, store.writeAttempts.get())
                if (case.name == "sourceChanged") {
                    assertEquals("", store.clips[6L]!!.sensitiveScanJson)
                }
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    // ------------------------------------------------------------------
    // 5) 引擎不可用 / 写入冲突：不写扫描记录，可重试
    // ------------------------------------------------------------------

    @Test
    fun engineFailureWritesNothingAndRetrySucceeds() = runBlocking {
        val dir = Files.createTempDirectory("r11_engine").toFile()
        try {
            val mainPath = tempMedia(dir, "main.mp4").absolutePath
            val suppPath = tempMedia(dir, "supp.mp4").absolutePath
            val main = clip(1L, filePath = mainPath, durationMs = 10_000L, include = true)
            val supp = clip(6L, filePath = suppPath, durationMs = 5_000L, include = false, manualJson = ManualRedactionCodec.encode(listOf(manualBox())))
            val store = FakeClipStore(listOf(main, supp))
            val scanner = GatedScanner(
                gatedCalls = 0,
                failures = mapOf(1 to IllegalStateException("MediaMetadataRetriever unavailable"))
            )
            val states = mutableMapOf<Long, SupplementScanUiState?>()
            val coordinator = coordinator(store, scanner, this, states)

            assertTrue(coordinator.request(1L, 6L))
            val failedState = awaitState(states, 6L) { it?.phase is SupplementScanPhase.Failed }
            val failed = failedState!!.phase as SupplementScanPhase.Failed
            assertTrue(failed.retryable)
            assertTrue(failed.message.contains("扫描引擎不可用"))
            assertTrue(failed.message.contains("MediaMetadataRetriever unavailable"))
            assertEquals(0, store.writeAttempts.get())
            assertEquals("", store.clips[6L]!!.sensitiveScanJson)
            // 未写入 → 换画面门禁仍拦截
            val resolved = PictureReplacementEngine.resolveAll(1L, store.clips.values.toList(), listOf(assoc("a", 1L, 6L)))
            assertFalse(resolved.single().redactionVerified)

            // 重试成功
            assertTrue(coordinator.request(1L, 6L))
            val ok = awaitState(states, 6L) { it?.phase is SupplementScanPhase.Verified }
            assertNotNull(ok)
            assertEquals(2, scanner.calls.get())
            assertEquals(1, store.successfulWrites.get())
            assertEquals(2, regionsOf(store.clips[6L]).size)
            assertTrue(PictureReplacementEngine.resolveAll(1L, store.clips.values.toList(), listOf(assoc("a", 1L, 6L))).single().isExportable)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun manualRegionsChangedDuringScanAreMergedOnRetryAndPersistentConflictFailsWithoutWrite() = runBlocking {
        val dir = Files.createTempDirectory("r11_conflict").toFile()
        try {
            val mainPath = tempMedia(dir, "main.mp4").absolutePath
            val suppPath = tempMedia(dir, "supp.mp4").absolutePath
            val main = clip(1L, filePath = mainPath, durationMs = 10_000L, include = true)
            val supp = clip(6L, filePath = suppPath, durationMs = 5_000L, include = false, manualJson = ManualRedactionCodec.encode(listOf(manualBox())))
            val store = FakeClipStore(listOf(main, supp))
            val scanner = GatedScanner()
            val states = mutableMapOf<Long, SupplementScanUiState?>()
            val coordinator = coordinator(store, scanner, this, states)

            assertTrue(coordinator.request(1L, 6L))
            scanner.started.await()
            // 扫描期间用户新增一个手动框；同时模拟第一次写入时恰好有并发修改（写入返回 false）
            val addedDuringScan = manualBox("manual_added_during_scan").copy(leftNorm = 0.40f, rightNorm = 0.52f)
            store.clips[6L] = store.clips[6L]!!.copy(
                manualRedactRegionsJson = ManualRedactionCodec.encode(listOf(manualBox(), addedDuringScan))
            )
            store.rejectWrites = 1
            scanner.release.complete(Unit)
            val ok = awaitState(states, 6L) { it?.phase is SupplementScanPhase.Verified }
            assertNotNull(ok)
            assertEquals(2, store.writeAttempts.get())
            assertEquals(1, store.successfulWrites.get())
            val ids = regionsOf(store.clips[6L]).map { it.id }.toSet()
            assertTrue("扫描期间新增的手动框不得丢失：$ids", ids.containsAll(setOf("manual_keep", "manual_added_during_scan", "auto_plate")))

            // 持续写入冲突（两次都 false）→ 不写扫描记录，可重试
            val store2 = FakeClipStore(listOf(main, supp.copy(manualRedactRegionsJson = ManualRedactionCodec.encode(listOf(manualBox())))))
            val scanner2 = GatedScanner(gatedCalls = 0)
            val states2 = mutableMapOf<Long, SupplementScanUiState?>()
            val coordinator2 = coordinator(store2, scanner2, this, states2)
            store2.rejectWrites = 2
            assertTrue(coordinator2.request(1L, 6L))
            val failedState = awaitState(states2, 6L) { it?.phase is SupplementScanPhase.Failed }
            val failed = failedState!!.phase as SupplementScanPhase.Failed
            assertTrue(failed.retryable)
            assertTrue(failed.message.contains("扫描结果未写入"))
            assertEquals(2, store2.writeAttempts.get())
            assertEquals(0, store2.successfulWrites.get())
            assertEquals("", store2.clips[6L]!!.sensitiveScanJson)
        } finally {
            dir.deleteRecursively()
        }
    }

    // ------------------------------------------------------------------
    // 6) 零有效帧：写 noFrame 记录但绝不视为通过，不自动循环，显式重新扫描才重试
    // ------------------------------------------------------------------

    @Test
    fun zeroValidFramesIsRecordedButNeverVerifiedAndDoesNotAutoLoop() = runBlocking {
        val dir = Files.createTempDirectory("r11_noframe").toFile()
        try {
            val mainPath = tempMedia(dir, "main.mp4").absolutePath
            val suppPath = tempMedia(dir, "supp.mp4").absolutePath
            val main = clip(1L, filePath = mainPath, durationMs = 10_000L, include = true)
            val supp = clip(
                6L, filePath = suppPath, durationMs = 5_000L, include = false,
                manualJson = ManualRedactionCodec.encode(listOf(manualBox(), autoPlate("old_auto")))
            )
            val store = FakeClipStore(listOf(main, supp))
            val scanner = GatedScanner(
                gatedCalls = 0,
                outcomeProvider = { n -> if (n == 1) outcome(noFrame = true) else outcome() }
            )
            val states = mutableMapOf<Long, SupplementScanUiState?>()
            val coordinator = coordinator(store, scanner, this, states)
            val associations = listOf(assoc("a", 1L, 6L, targetEndMs = 3_000L))

            assertTrue(coordinator.request(1L, 6L))
            val noFrameState = awaitState(states, 6L) { it?.phase is SupplementScanPhase.NoFrame }
            assertNotNull(noFrameState)
            val info = scanJsonOf(store.clips[6L])!!
            assertTrue(info.isScanned && info.noFrame && info.sampledFrames == 0)
            // 手动框保留；旧自动框被清掉；新自动框为空
            assertEquals(listOf("manual_keep"), regionsOf(store.clips[6L]).map { it.id })
            // 绝不视为通过：换画面门禁仍拦截
            val resolved = PictureReplacementEngine.resolveAll(1L, store.clips.values.toList(), associations)
            assertFalse(resolved.single().redactionVerified)
            assertTrue(resolved.single().status == ReplacementStatus.VALID)
            assertTrue(PictureReplacementEngine.exportBlockingIssues(resolved).isNotEmpty())

            // 普通入口不再循环扫描（无有效帧记录 → 不启动媒体读取）
            assertTrue(coordinator.request(1L, 6L))
            awaitState(states, 6L) { it?.phase is SupplementScanPhase.NoFrame }
            repeat(3) { delay(5) }
            assertEquals(1, scanner.calls.get())
            assertEquals(1, store.successfulWrites.get())

            // 显式「重新扫描」（force）才再次读取媒体；这次抽到有效帧 → 通过
            assertTrue(coordinator.request(1L, 6L, force = true))
            val verified = awaitState(states, 6L) { it?.phase is SupplementScanPhase.Verified }
            assertNotNull(verified)
            assertEquals(2, scanner.calls.get())
            assertEquals(2, store.successfulWrites.get())
            val info2 = scanJsonOf(store.clips[6L])!!
            assertTrue(info2.isScanned && !info2.noFrame && info2.sampledFrames == 3)
            assertTrue(PictureReplacementEngine.resolveAll(1L, store.clips.values.toList(), associations).single().isExportable)
        } finally {
            dir.deleteRecursively()
        }
    }

    // ------------------------------------------------------------------
    // 7) 缺文件 / 缺素材 / 总开关关闭：发起时只核对不读媒体，不写库
    // ------------------------------------------------------------------

    @Test
    fun missingFileOrDisabledToggleBlocksBeforeReadingMedia() = runBlocking {
        val dir = Files.createTempDirectory("r11_block").toFile()
        try {
            val mainPath = tempMedia(dir, "main.mp4").absolutePath
            val missingPath = File(dir, "gone.mp4").absolutePath
            val main = clip(1L, filePath = mainPath, durationMs = 10_000L, include = true)
            val missing = clip(6L, filePath = missingPath, durationMs = 5_000L, include = false)
            val store = FakeClipStore(listOf(main, missing))
            val scanner = GatedScanner(gatedCalls = 0)
            val states = mutableMapOf<Long, SupplementScanUiState?>()
            var enabled = true
            val coordinator = coordinator(store, scanner, this, states, enabled = { enabled })

            assertTrue(coordinator.request(1L, 6L))
            val blocked = awaitState(states, 6L) { it?.phase is SupplementScanPhase.Blocked }
            val phase = blocked!!.phase as SupplementScanPhase.Blocked
            assertTrue(phase.missing)
            assertTrue(phase.message.contains("源文件缺失"))
            assertEquals(0, scanner.calls.get())
            assertEquals(0, store.writeAttempts.get())
            assertEquals("", store.clips[6L]!!.sensitiveScanJson)

            // 总开关关闭：同步拒绝，不启动任务
            enabled = false
            states.clear()
            assertFalse(coordinator.request(1L, 6L))
            assertTrue(states[6L]?.phase is SupplementScanPhase.Blocked)
            assertEquals(0, scanner.calls.get())
            assertEquals(0, store.writeAttempts.get())
        } finally {
            dir.deleteRecursively()
        }
    }

    // ------------------------------------------------------------------
    // 8) 受保护 SQL：只改两列，任一守卫不匹配影响 0 行（真实 SQLite，与 Room 同一份 SQL 文本）
    // ------------------------------------------------------------------

    @Test
    fun guardedSqlOnlyUpdatesScanColumnsWhenAllGuardsMatch() {
        DriverManager.getConnection("jdbc:sqlite::memory:").use { conn ->
            conn.createStatement().use { st ->
                st.execute(
                    "CREATE TABLE clips (" +
                        "id INTEGER PRIMARY KEY, projectId INTEGER NOT NULL, filePath TEXT NOT NULL, " +
                        "durationMs INTEGER NOT NULL, trimStartMs INTEGER NOT NULL, trimEndMs INTEGER NOT NULL, " +
                        "includeInEdit INTEGER NOT NULL, timelineOrder INTEGER NOT NULL, exemptFaceCentersJson TEXT NOT NULL, " +
                        "manualRedactRegionsJson TEXT NOT NULL, sensitiveScanJson TEXT NOT NULL)"
                )
                st.execute(
                    "INSERT INTO clips VALUES (6, 1, '/tmp/supp.mp4', 5000, 0, 0, 0, 9, '[exempt]', '[manual]', '')"
                )
                st.execute(
                    "INSERT INTO clips VALUES (7, 1, '/tmp/other.mp4', 3000, 0, 0, 1, 1, '', '[keep]', '{\"ts\":1}')"
                )
            }
            fun run(
                expected: String = "[manual]",
                regions: String = "[merged]",
                scan: String = "{\"ts\":99}",
                clipId: Long = 6L,
                projectId: Long = 1L,
                filePath: String = "/tmp/supp.mp4",
                trimStart: Long = 0L,
                trimEnd: Long = 0L,
                duration: Long = 5_000L
            ): Int = conn.prepareStatement(ClipSensitiveScanSql.UPDATE_IF_UNCHANGED_POSITIONAL).use { ps ->
                ps.setString(1, regions)
                ps.setString(2, scan)
                ps.setLong(3, clipId)
                ps.setLong(4, projectId)
                ps.setString(5, filePath)
                ps.setLong(6, trimStart)
                ps.setLong(7, trimEnd)
                ps.setLong(8, duration)
                ps.setString(9, expected)
                ps.executeUpdate()
            }

            // 任一守卫不匹配 → 0 行
            assertEquals(0, run(expected = "[changed]"))
            assertEquals(0, run(projectId = 2L))
            assertEquals(0, run(filePath = "/tmp/other.mp4"))
            assertEquals(0, run(trimStart = 1L))
            assertEquals(0, run(trimEnd = 100L))
            assertEquals(0, run(duration = 4_000L))
            assertEquals(0, run(clipId = 7L))

            // 全部匹配 → 1 行；只改 manualRedactRegionsJson / sensitiveScanJson
            assertEquals(1, run())
            conn.createStatement().use { st ->
                st.executeQuery("SELECT * FROM clips WHERE id = 6").use { rs ->
                    assertTrue(rs.next())
                    assertEquals(1L, rs.getLong("projectId"))
                    assertEquals("/tmp/supp.mp4", rs.getString("filePath"))
                    assertEquals(5_000L, rs.getLong("durationMs"))
                    assertEquals(0L, rs.getLong("trimStartMs"))
                    assertEquals(0L, rs.getLong("trimEndMs"))
                    assertEquals(0, rs.getInt("includeInEdit"))
                    assertEquals(9, rs.getInt("timelineOrder"))
                    assertEquals("[exempt]", rs.getString("exemptFaceCentersJson"))
                    assertEquals("[merged]", rs.getString("manualRedactRegionsJson"))
                    assertEquals("{\"ts\":99}", rs.getString("sensitiveScanJson"))
                }
                // 其它素材完全未受影响
                st.executeQuery("SELECT * FROM clips WHERE id = 7").use { rs ->
                    assertTrue(rs.next())
                    assertEquals("[keep]", rs.getString("manualRedactRegionsJson"))
                    assertEquals("{\"ts\":1}", rs.getString("sensitiveScanJson"))
                }
            }
        }
    }

    // ------------------------------------------------------------------
    // 9) 缺文件：只报缺失（重选 / 移除），不再提示不存在的扫描入口；发布前检查归为失效而不是待补脱敏
    // ------------------------------------------------------------------

    @Test
    fun missingSupplementFileIsReportedAsMissingNotAsScanPrompt() {
        val dir = Files.createTempDirectory("r11_missing_issue").toFile()
        try {
            val mainPath = tempMedia(dir, "main.mp4").absolutePath
            val main = clip(1L, filePath = mainPath, durationMs = 10_000L, include = true)
            val supp = clip(6L, filePath = File(dir, "gone.mp4").absolutePath, durationMs = 5_000L, include = false)
            val resolved = PictureReplacementEngine.resolveAll(
                1L, listOf(main, supp), listOf(assoc("a", 1L, 6L)), fileExists = { File(it).exists() }
            ).single()
            assertEquals(ReplacementStatus.INVALID, resolved.status)
            assertTrue(resolved.issues.any { it.code == ReplacementIssueCode.SUPPLEMENT_FILE_MISSING })
            assertFalse(resolved.issues.any { it.code == ReplacementIssueCode.REDACTION_NOT_VERIFIED })
            assertFalse(resolved.isExportable)
            val project = ProjectEntity(id = 1L, title = "测试", templateName = "T", userIntent = "", sharingScope = "PRIVATE")
            val item = PrePublishCheckEngine.evaluate(
                PrePublishCheckInput(project = project, clips = listOf(main, supp), pictureReplacements = listOf(resolved))
            ).items.first { it.id == PrePublishCheckEngine.RULE_PICTURE_REPLACEMENT }
            assertEquals(PrePublishStatus.FAIL, item.status)
            assertEquals(PrePublishAction.TIMELINE, item.action)
            assertTrue(item.reason.contains("失效"))
            assertFalse(item.reason.contains("未能保证脱敏"))
            // 缺素材（补充片记录被删）同样只报缺失
            val noSupp = PictureReplacementEngine.resolveAll(
                1L, listOf(main), listOf(assoc("a", 1L, 6L)), fileExists = { File(it).exists() }
            ).single()
            assertTrue(noSupp.issues.any { it.code == ReplacementIssueCode.SUPPLEMENT_MISSING })
            assertFalse(noSupp.issues.any { it.code == ReplacementIssueCode.REDACTION_NOT_VERIFIED })
        } finally {
            dir.deleteRecursively()
        }
    }

    // ------------------------------------------------------------------
    // 10) 关联 ID 校验与目标快照匹配
    // ------------------------------------------------------------------

    @Test
    fun targetSnapshotDetectsEverySourceOrTrimChange() {
        val dir = Files.createTempDirectory("r11_target").toFile()
        try {
            val path = tempMedia(dir, "supp.mp4").absolutePath
            val clip = clip(6L, filePath = path, durationMs = 5_000L, trimStartMs = 100L, trimEndMs = 4_000L)
            val target = SupplementScanTarget.of(clip)
            assertTrue(target.matchesClip(clip))
            assertTrue(target.matchesFile())
            assertFalse(target.matchesClip(null))
            assertFalse(target.matchesClip(clip.copy(projectId = 2L)))
            assertFalse(target.matchesClip(clip.copy(filePath = path + ".other")))
            assertFalse(target.matchesClip(clip.copy(trimStartMs = 200L)))
            assertFalse(target.matchesClip(clip.copy(trimEndMs = 3_500L)))
            assertFalse(target.matchesClip(clip.copy(durationMs = 6_000L)))
            // trimEndMs=0 时扫描有效结束时间回退到 durationMs
            assertEquals(4_000L, target.scanEndMs)
            assertEquals(5_000L, SupplementScanTarget.of(clip.copy(trimEndMs = 0L)).scanEndMs)
            // 原地换源（同路径文件内容 / 大小变化）→ 文件快照不匹配
            tempMedia(dir, "supp.mp4", bytes = 128)
            assertFalse(target.matchesFile())
        } finally {
            dir.deleteRecursively()
        }
    }
}
