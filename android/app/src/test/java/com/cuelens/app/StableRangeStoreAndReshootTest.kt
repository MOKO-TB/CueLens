package com.cuelens.app

import com.cuelens.app.camera.MotionIntent
import com.cuelens.app.camera.StableBasis
import com.cuelens.app.camera.StableRangeCandidate
import com.cuelens.app.camera.StableRangeEvidence
import com.cuelens.app.camera.StableRangeInsufficient
import com.cuelens.app.camera.StableRangeRecord
import com.cuelens.app.camera.StableRangeSemantics
import com.cuelens.app.camera.StableRangeSource
import com.cuelens.app.camera.StableRangeStore
import com.cuelens.app.capture.CaptureJournalStore
import com.cuelens.app.capture.CaptureStage
import com.cuelens.app.data.EditCommitOrchestrator
import com.cuelens.app.data.EditCommitOrchestrator.ReshootApplyOutcome
import com.cuelens.app.data.EditCommitOrchestrator.ReshootRejection
import com.cuelens.app.data.InMemoryKeyValueStore
import com.cuelens.app.model.ShotType
import com.cuelens.app.reshoot.GuidedReshoot
import com.cuelens.app.reshoot.PendingReshootRecord
import com.cuelens.app.reshoot.PendingReshootStore
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 任务卡 05 · 轻量元数据存储与补拍确认原子应用（纯 JVM）：
 * 证据 / 手动锁定 / 确认应用跨重启保留、旧记录淘汰、损坏容错；
 * 补拍确认传入推荐区间时只改候选裁剪字段、源文件字节不变，越界 / 过短区间拒绝且不改时间线。
 */
class StableRangeStoreAndReshootTest {

    private fun evidence(
        durationMs: Long = 6_000L,
        startMs: Long = 1_250L,
        endMs: Long = 5_000L,
        capturedAtMs: Long = 1_000L
    ): StableRangeEvidence = StableRangeEvidence(
        durationMs = durationMs,
        activeRecordingMs = durationMs,
        startDelayMs = 120L,
        calibrationScale = 1f,
        sampledFrames = 24,
        validSamples = 16,
        lowQualitySamples = 8,
        duplicateSamplesIgnored = 2,
        longGapsIgnored = 1,
        shotSwitches = 0,
        pauseCount = 0,
        candidates = listOf(
            StableRangeCandidate(
                startMs = startMs,
                endMs = endMs,
                validSamples = 16,
                steadySamples = 16,
                motionSamples = 0,
                basis = StableBasis.STEADY,
                dominantMotion = MotionIntent.STATIC,
                representativeFrameMs = (startMs + endMs) / 2L,
                avgSharpness = 80,
                avgExposure = 82,
                avgStability = 88,
                qualityScore = 88
            )
        ),
        representativeFrameMs = (startMs + endMs) / 2L,
        insufficient = StableRangeInsufficient.NONE,
        source = StableRangeSource.RECORDING,
        capturedAtMs = capturedAtMs
    )

    @Test
    fun storeKeepsEvidenceManualLockAndAppliedAcrossReopenAndClearsThem() {
        val kv = InMemoryKeyValueStore()
        val store = StableRangeStore(kv)
        val ev = evidence()
        val path = "/tmp/clip_05_store.mp4"

        val saved = store.saveEvidence(path, ev, nowMs = 100L)!!
        assertEquals(path, saved.filePath)
        assertEquals(ev, saved.evidence)
        assertNull(saved.manualLock)
        assertNull(saved.applied)
        // 模拟杀进程重进：同一份落盘内容由新 Store 读取
        val reopened = StableRangeStore(kv.reopen())
        assertEquals(ev, reopened.find(path)!!.evidence)

        // 手动锁定：合法区间写入；过短 / 越界不足 0.5 秒拒绝且不覆盖原锁定
        val locked = reopened.saveManualLock(path, 6_000L, 1_000L, 3_000L, nowMs = 200L, note = "测试锁定")!!
        assertEquals(1_000L, locked.manualLock!!.startMs)
        assertEquals(3_000L, locked.manualLock!!.endMs)
        assertEquals("测试锁定", locked.manualLock!!.note)
        assertNull(reopened.saveManualLock(path, 6_000L, 100L, 300L, nowMs = 210L))
        assertNull(reopened.saveManualLock(path, 6_000L, 5_900L, 9_999L, nowMs = 211L))
        assertEquals(1_000L, reopened.find(path)!!.manualLock!!.startMs) // 原锁定保留
        // 越界但范围足够长时夹到 [0, duration]
        val clamped = reopened.saveManualLock(path, 6_000L, -500L, 9_999L, nowMs = 220L)!!
        assertEquals(0L, clamped.manualLock!!.startMs)
        assertEquals(6_000L, clamped.manualLock!!.endMs)
        // 解除锁定（传 null）
        assertNull(reopened.saveManualLock(path, 6_000L, null, null, nowMs = 230L)!!.manualLock)

        // 用户确认应用记录：写入后可在重进时回显；传 null 清除（恢复整段）
        val appliedRecord = reopened.saveApplied(path, 6_000L, 750L to 5_500L, nowMs = 300L, lockedByUser = true, source = "MANUAL_LOCK")!!
        assertEquals(750L, appliedRecord.applied!!.startMs)
        assertEquals(5_500L, appliedRecord.applied!!.endMs)
        assertTrue(appliedRecord.applied!!.lockedByUser)
        assertEquals("MANUAL_LOCK", appliedRecord.applied!!.source)
        assertNull(reopened.saveApplied(path, 6_000L, 100L to 200L, nowMs = 310L))
        assertEquals(750L, reopened.find(path)!!.applied!!.startMs)
        assertNull(reopened.saveApplied(path, 6_000L, null, nowMs = 320L)!!.applied)

        // 只写轻量元数据：JSON 体积远小于一帧位图
        val raw = kv.reopen().getString(StableRangeSemantics.STORE_KEY)!!
        assertTrue("轻量元数据体积应很小，实际 ${raw.length}", raw.length < 1_500)

        // 删除记录
        reopened.remove(path)
        assertNull(reopened.find(path))
        assertNull(kv.reopen().getString(StableRangeSemantics.STORE_KEY))
    }

    @Test
    fun storePrunesOldestRecordsAndToleratesCorruptStorage() {
        val kv = InMemoryKeyValueStore()
        val store = StableRangeStore(kv)
        for (i in 0 until StableRangeSemantics.MAX_STORED_RECORDS + 12) {
            store.saveEvidence("/tmp/prune_$i.mp4", evidence(capturedAtMs = i.toLong()), nowMs = i.toLong())
        }
        assertEquals(StableRangeSemantics.MAX_STORED_RECORDS, store.all().size)
        assertNull("最旧记录应被淘汰", store.find("/tmp/prune_0.mp4"))
        assertNotNull("最新记录应保留", store.find("/tmp/prune_${StableRangeSemantics.MAX_STORED_RECORDS + 11}.mp4"))

        // 损坏的持久化内容不应崩溃，后续写入可自愈
        val brokenKv = InMemoryKeyValueStore(mapOf(StableRangeSemantics.STORE_KEY to "{not-json"))
        val brokenStore = StableRangeStore(brokenKv)
        assertNull(brokenStore.find("/tmp/any.mp4"))
        assertTrue(brokenStore.all().isEmpty())
        brokenStore.saveEvidence("/tmp/any.mp4", evidence(), nowMs = 5L)
        assertNotNull(brokenStore.find("/tmp/any.mp4"))

        // 损坏的单条记录
        val corruptEntry = StableRangeStore(InMemoryKeyValueStore(mapOf(
            StableRangeSemantics.STORE_KEY to org.json.JSONObject().put("/tmp/x.mp4", "{bad").toString()
        )))
        assertNull(corruptEntry.find("/tmp/x.mp4"))
    }

    private class Fixture(val candidateFile: File) {
        val store = InMemoryEditCommitStore()
        val kv = InMemoryKeyValueStore()
        val journal = CaptureJournalStore(kv)
        val pending = PendingReshootStore(kv)
        val stableStore = StableRangeStore(kv)
    }

    private fun task(candidateId: Long = 20L) = GuidedReshoot(
        projectId = 1L,
        slotId = null,
        title = "窗边稳定镜头",
        shotType = ShotType.MEDIUM,
        guidance = "补拍窗边座位",
        previousId = 10L,
        nextId = null,
        replaceId = null,
        candidateId = candidateId,
        taskId = "task-05"
    )

    private fun seed(f: Fixture, candidateTrimStart: Long = 0L, candidateTrimEnd: Long = 0L) {
        f.store.seedProject(testProject(1L))
        f.store.seedClip(testClip(10L, 1L, filePath = "/tmp/lead_10.mp4", timelineOrder = 0))
        f.store.seedClip(
            testClip(20L, 1L, filePath = f.candidateFile.absolutePath, durationMs = 6_000L, timelineOrder = 1, includeInEdit = false).copy(
                trimStartMs = candidateTrimStart,
                trimEndMs = candidateTrimEnd
            )
        )
        val t = task()
        PendingReshootRecord.from(t, candidateClipId = 20L, candidateFilePath = f.candidateFile.absolutePath, nowMs = 1_000L)?.let {
            f.pending.save(it)
        }
    }

    @Test
    fun reshootConfirmWithRecommendedRangeOnlyTrimsCandidateAndNeverTouchesSourceFile() = runBlocking {
        val tmpDir = File(System.getProperty("java.io.tmpdir"), "cuelens_stable_range_test_${System.nanoTime()}").apply { mkdirs() }
        try {
            val candidateFile = File(tmpDir, "reshoot_candidate.mp4").apply { writeBytes(ByteArray(4_096) { (it * 7 + 3).toByte() }) }
            val originalBytes = candidateFile.readBytes()
            val f = Fixture(candidateFile)
            seed(f)

            val outcome = EditCommitOrchestrator.applyReshootAtomically(
                store = f.store,
                pendingReshoots = f.pending,
                journal = f.journal,
                task = task(),
                replace = false,
                nowMs = 4_000L,
                candidateRange = 750L to 5_500L
            )
            assertTrue(outcome is ReshootApplyOutcome.Applied)
            val applied = outcome as ReshootApplyOutcome.Applied
            val placed = f.store.getClip(20L)!!
            assertTrue(placed.includeInEdit)
            assertEquals(750L, placed.trimStartMs)
            assertEquals(5_500L, placed.trimEndMs)
            assertEquals(listOf(10L, 20L), f.store.getClips(1L).filter { it.includeInEdit }.sortedBy { it.timelineOrder }.map { it.id })
            assertEquals(listOf(10L, 20L), applied.after.filter { it.includeInEdit }.map { it.id })
            assertNull("确认后待办清理", f.pending.find(1L))
            // 源文件字节完全不变：推荐区间只写入片段裁剪字段
            assertArrayEquals(originalBytes, candidateFile.readBytes())
            assertTrue(candidateFile.exists())
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun reshootWholeChoiceKeepsExistingTrimAndInvalidRangeIsRejectedAtomically() = runBlocking {
        val tmpDir = File(System.getProperty("java.io.tmpdir"), "cuelens_stable_range_test_${System.nanoTime()}").apply { mkdirs() }
        try {
            val candidateFile = File(tmpDir, "whole_candidate.mp4").apply { writeBytes(ByteArray(64) { it.toByte() }) }
            val f = Fixture(candidateFile)
            seed(f, candidateTrimStart = 100L, candidateTrimEnd = 5_900L)

            // 越界区间：end > duration → 拒绝且不改时间线 / 待办保留
            val outOfBounds = EditCommitOrchestrator.applyReshootAtomically(
                store = f.store, pendingReshoots = f.pending, journal = f.journal,
                task = task(), replace = false, nowMs = 4_000L, candidateRange = 750L to 6_001L
            )
            assertTrue(outOfBounds is ReshootApplyOutcome.Rejected)
            assertEquals(ReshootRejection.RANGE_INVALID, (outOfBounds as ReshootApplyOutcome.Rejected).rejection)
            assertFalse(f.store.getClip(20L)!!.includeInEdit)
            assertEquals(100L, f.store.getClip(20L)!!.trimStartMs)
            assertNotNull("区间失效不应清理待办，弹窗可重选", f.pending.find(1L))

            // 过短区间（<0.5s）同样拒绝
            val tooShort = EditCommitOrchestrator.applyReshootAtomically(
                store = f.store, pendingReshoots = f.pending, journal = f.journal,
                task = task(), replace = false, nowMs = 4_100L, candidateRange = 1_000L to 1_200L
            )
            assertEquals(ReshootRejection.RANGE_INVALID, (tooShort as ReshootApplyOutcome.Rejected).rejection)
            assertFalse(f.store.getClip(20L)!!.includeInEdit)
            assertNotNull(f.pending.find(1L))

            // 选整段（candidateRange = null）：保留候选原裁剪，不覆盖为 0–6000
            val whole = EditCommitOrchestrator.applyReshootAtomically(
                store = f.store, pendingReshoots = f.pending, journal = f.journal,
                task = task(), replace = false, nowMs = 4_200L, candidateRange = null
            )
            assertTrue(whole is ReshootApplyOutcome.Applied)
            val placed = f.store.getClip(20L)!!
            assertTrue(placed.includeInEdit)
            assertEquals(100L, placed.trimStartMs)
            assertEquals(5_900L, placed.trimEndMs)
            assertNull(f.pending.find(1L))
        } finally {
            tmpDir.deleteRecursively()
        }
    }
}
