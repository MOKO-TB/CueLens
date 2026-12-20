package com.cuelens.app

import com.cuelens.app.export.BatchExportLogic
import com.cuelens.app.export.BatchExportLogic.BatchExportState
import com.cuelens.app.export.BatchExportLogic.BatchItemStatus
import com.cuelens.app.export.BatchExportLogic.BatchPhase
import com.cuelens.app.model.ExportAspectRatio
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 多画幅批量导出纯逻辑（[BatchExportLogic]）的 JVM 单元测试：
 * 覆盖 1:1 画幅选项、画幅勾选规范化、文件名画幅后缀（导出目录 / 相册）、
 * 顺序任务队列状态机（逐项进度、失败暂停、跳过 / 重试、重新排队、已完成文件不受影响）。
 */
class BatchExportLogicTest {

    // ---------------------------------------------------------------------
    // 画幅选项与命名
    // ---------------------------------------------------------------------

    @Test
    fun `square 1x1 aspect ratio exists with 1080 square size and enum fallback is unchanged`() {
        val square = ExportAspectRatio.SQUARE_1_1
        assertEquals(1080, square.width)
        assertEquals(1080, square.height)
        assertEquals(1f, square.ratio, 0.0001f)
        assertTrue(square.displayName.contains("1:1"))
        assertEquals(square, ExportAspectRatio.fromNameSafe("SQUARE_1_1"))
        assertEquals(ExportAspectRatio.ORIGINAL, ExportAspectRatio.fromNameSafe("UNKNOWN"))
        // 既有画幅规格保持不变
        assertEquals(1080, ExportAspectRatio.PORTRAIT_9_16.width)
        assertEquals(1920, ExportAspectRatio.PORTRAIT_9_16.height)
        assertEquals(1920, ExportAspectRatio.LANDSCAPE_16_9.width)
        assertEquals(1080, ExportAspectRatio.LANDSCAPE_16_9.height)
        assertEquals(1080, ExportAspectRatio.SOCIAL_3_4.width)
        assertEquals(1440, ExportAspectRatio.SOCIAL_3_4.height)
    }

    @Test
    fun `batch options exclude original and default selection is 16x9 9x16 and 1x1`() {
        assertEquals(
            listOf(
                ExportAspectRatio.LANDSCAPE_16_9,
                ExportAspectRatio.PORTRAIT_9_16,
                ExportAspectRatio.SQUARE_1_1,
                ExportAspectRatio.SOCIAL_3_4
            ),
            BatchExportLogic.BATCH_ASPECT_OPTIONS
        )
        assertFalse(ExportAspectRatio.ORIGINAL in BatchExportLogic.BATCH_ASPECT_OPTIONS)
        assertEquals(
            listOf(
                ExportAspectRatio.LANDSCAPE_16_9,
                ExportAspectRatio.PORTRAIT_9_16,
                ExportAspectRatio.SQUARE_1_1
            ),
            BatchExportLogic.DEFAULT_BATCH_SELECTION
        )
    }

    @Test
    fun `normalizeSelection dedupes removes original and follows canonical order`() {
        val normalized = BatchExportLogic.normalizeSelection(
            listOf(
                ExportAspectRatio.SOCIAL_3_4,
                ExportAspectRatio.PORTRAIT_9_16,
                ExportAspectRatio.ORIGINAL,
                ExportAspectRatio.SQUARE_1_1,
                ExportAspectRatio.LANDSCAPE_16_9,
                ExportAspectRatio.SQUARE_1_1
            )
        )
        assertEquals(
            listOf(
                ExportAspectRatio.LANDSCAPE_16_9,
                ExportAspectRatio.PORTRAIT_9_16,
                ExportAspectRatio.SQUARE_1_1,
                ExportAspectRatio.SOCIAL_3_4
            ),
            normalized
        )
        assertTrue(BatchExportLogic.normalizeSelection(emptyList()).isEmpty())
        assertTrue(BatchExportLogic.normalizeSelection(listOf(ExportAspectRatio.ORIGINAL)).isEmpty())
    }

    @Test
    fun `aspectFileTag maps every ratio to ascii file suffix`() {
        assertEquals("orig", BatchExportLogic.aspectFileTag(ExportAspectRatio.ORIGINAL))
        assertEquals("16x9", BatchExportLogic.aspectFileTag(ExportAspectRatio.LANDSCAPE_16_9))
        assertEquals("9x16", BatchExportLogic.aspectFileTag(ExportAspectRatio.PORTRAIT_9_16))
        assertEquals("1x1", BatchExportLogic.aspectFileTag(ExportAspectRatio.SQUARE_1_1))
        assertEquals("3x4", BatchExportLogic.aspectFileTag(ExportAspectRatio.SOCIAL_3_4))
    }

    @Test
    fun `buildExportFileName appends aspect tag only when present`() {
        assertEquals("cuelens_1000.mp4", BatchExportLogic.buildExportFileName(1000L))
        assertEquals("cuelens_1000.mp4", BatchExportLogic.buildExportFileName(1000L, ""))
        assertEquals("cuelens_1000_16x9.mp4", BatchExportLogic.buildExportFileName(1000L, "16x9"))
        assertEquals("cuelens_1000_9x16.mp4", BatchExportLogic.buildExportFileName(1000L, "_9x16_"))
        assertEquals("cuelens_1000_16x9.mp4", BatchExportLogic.buildExportFileName(1000L, "16 x 9"))
        assertEquals("cuelens_1000.mp4", BatchExportLogic.buildExportFileName(1000L, " / "))
    }

    @Test
    fun `buildGalleryVideoFileName keeps single export naming without tag and appends tag with it`() {
        assertEquals("街角咖啡探店_1000.mp4", BatchExportLogic.buildGalleryVideoFileName("街角咖啡探店", 1000L))
        assertEquals("街角咖啡探店_16x9_1000.mp4", BatchExportLogic.buildGalleryVideoFileName("街角咖啡探店", 1000L, "16x9"))
        assertEquals("街角咖啡探店_1x1_1000.mp4", BatchExportLogic.buildGalleryVideoFileName(" 街角咖啡探店 ", 1000L, "1x1"))
        assertEquals("CueLens_1000.mp4", BatchExportLogic.buildGalleryVideoFileName("   ", 1000L))
        assertEquals("a_b_c_9x16_1000.mp4", BatchExportLogic.buildGalleryVideoFileName("a/b:c", 1000L, "9x16"))

        val longTitle = "一二三四五六七八九十一二三四五六七八九十一二三四五六七八九十"
        val name = BatchExportLogic.buildGalleryVideoFileName(longTitle, 42L, "16x9")
        assertEquals(longTitle.take(24) + "_16x9_42.mp4", name)
    }

    @Test
    fun `safeTitle trims replaces reserved chars caps length and falls back`() {
        assertEquals("我的项目", BatchExportLogic.safeTitle("  我的项目  "))
        assertEquals("CueLens", BatchExportLogic.safeTitle(""))
        assertEquals("CueLens", BatchExportLogic.safeTitle("   "))
        assertEquals("a_b_c_d_e_f_g_h", BatchExportLogic.safeTitle("a\\b/c:d\"e<f>g|h"))
        assertEquals(24, BatchExportLogic.safeTitle("一二三四五六七八九十一二三四五六七八九十一二三四五六").length)
    }

    // ---------------------------------------------------------------------
    // 队列启动与进度
    // ---------------------------------------------------------------------

    @Test
    fun `start creates ordered queue with first item running and carries project settings`() {
        val state = BatchExportLogic.start(
            selected = listOf(ExportAspectRatio.SQUARE_1_1, ExportAspectRatio.LANDSCAPE_16_9),
            projectTitle = "项目A",
            burnSubtitlesAndBadge = false
        )
        assertNotNull(state)
        state!!
        assertEquals(BatchPhase.RUNNING, state.phase)
        assertTrue(state.isRunning)
        assertTrue(state.isActive)
        assertFalse(state.isFinished)
        assertEquals(0, state.activeIndex)
        assertEquals("项目A", state.projectTitle)
        assertFalse(state.burnSubtitlesAndBadge)
        assertEquals(
            listOf(ExportAspectRatio.LANDSCAPE_16_9, ExportAspectRatio.SQUARE_1_1),
            state.items.map { it.ratio }
        )
        assertEquals(listOf("16x9", "1x1"), state.items.map { it.fileTag })
        assertEquals(BatchItemStatus.RUNNING, state.items[0].status)
        assertEquals(1, state.items[0].attempts)
        assertEquals(0, state.items[0].progressPercent)
        assertEquals(BatchItemStatus.PENDING, state.items[1].status)
        assertEquals(0, state.items[1].attempts)
        assertEquals("正在导出第 1 / 2 个画幅", BatchExportLogic.summaryText(state))

        assertNull(BatchExportLogic.start(emptyList(), "项目A"))
        assertNull(BatchExportLogic.start(listOf(ExportAspectRatio.ORIGINAL), "项目A"))
    }

    @Test
    fun `updateProgress only affects the active running item and clamps percent`() {
        val state = BatchExportLogic.start(BatchExportLogic.DEFAULT_BATCH_SELECTION, "项目")!!
        // 非当前项忽略
        assertSame(state, BatchExportLogic.updateProgress(state, 1, 50))
        assertSame(state, BatchExportLogic.updateProgress(state, -1, 50))

        val running = BatchExportLogic.updateProgress(state, 0, 42)
        assertEquals(42, running.items[0].progressPercent)
        assertEquals(0, running.items[1].progressPercent)
        assertEquals(14, running.overallPercent)

        assertEquals(100, BatchExportLogic.updateProgress(state, 0, 150).items[0].progressPercent)
        assertEquals(0, BatchExportLogic.updateProgress(state, 0, -8).items[0].progressPercent)
        // 相同进度返回同一实例
        assertSame(running, BatchExportLogic.updateProgress(running, 0, 42))
    }

    @Test
    fun `onItemSuccess records output and advances to the next pending item`() {
        val state = BatchExportLogic.start(BatchExportLogic.DEFAULT_BATCH_SELECTION, "项目")!!
        val progressed = BatchExportLogic.updateProgress(state, 0, 40)
        val next = BatchExportLogic.onItemSuccess(
            state = progressed,
            index = 0,
            outputPath = "/movies/cuelens_1_16x9.mp4",
            galleryUri = "content://media/1",
            savedToGallery = true
        )
        assertEquals(BatchPhase.RUNNING, next.phase)
        assertEquals(1, next.activeIndex)
        val done = next.items[0]
        assertEquals(BatchItemStatus.SUCCESS, done.status)
        assertEquals(100, done.progressPercent)
        assertEquals("/movies/cuelens_1_16x9.mp4", done.outputPath)
        assertEquals("content://media/1", done.galleryUri)
        assertTrue(done.savedToGallery)
        val second = next.items[1]
        assertEquals(BatchItemStatus.RUNNING, second.status)
        assertEquals(0, second.progressPercent)
        assertEquals(1, second.attempts)
        assertEquals(BatchItemStatus.PENDING, next.items[2].status)
        assertEquals(33, next.overallPercent)
        assertEquals(2, next.activeStepNumber)
        assertEquals("正在导出第 2 / 3 个画幅", BatchExportLogic.summaryText(next))

        // 过期的（非当前索引）回调被忽略
        assertSame(next, BatchExportLogic.onItemSuccess(next, 0, "/movies/late.mp4"))
        assertSame(next, BatchExportLogic.onItemSuccess(next, 2, "/movies/wrong.mp4"))
    }

    @Test
    fun `onItemSuccess on last item finishes batch and preserves every output`() {
        var state = BatchExportLogic.start(
            listOf(ExportAspectRatio.LANDSCAPE_16_9, ExportAspectRatio.PORTRAIT_9_16),
            "项目"
        )!!
        state = BatchExportLogic.onItemSuccess(state, 0, "/out/16x9.mp4", "uri-16x9", true)
        state = BatchExportLogic.updateProgress(state, 1, 88)
        state = BatchExportLogic.onItemSuccess(state, 1, "/out/9x16.mp4", null, false)

        assertEquals(BatchPhase.FINISHED, state.phase)
        assertTrue(state.isFinished)
        assertEquals(-1, state.activeIndex)
        assertEquals(2, state.successCount)
        assertEquals(0, state.skippedCount)
        assertEquals(0, state.failedCount)
        assertEquals(100, state.overallPercent)
        assertEquals(2, state.activeStepNumber)
        assertEquals(listOf("/out/16x9.mp4", "/out/9x16.mp4"), state.items.map { it.outputPath })
        assertEquals(listOf(true, false), state.items.map { it.savedToGallery })
        assertEquals("已导出 2 个画幅", BatchExportLogic.summaryText(state))
        // 已结束批次不再接受进度 / 成功 / 失败回调
        assertSame(state, BatchExportLogic.updateProgress(state, 1, 99))
        assertSame(state, BatchExportLogic.onItemSuccess(state, 1, "/out/again.mp4"))
        assertSame(state, BatchExportLogic.onItemError(state, 1, "late error"))
    }

    // ---------------------------------------------------------------------
    // 失败：暂停、重试、跳过
    // ---------------------------------------------------------------------

    @Test
    fun `onItemError pauses awaiting decision and keeps completed outputs intact`() {
        var state = BatchExportLogic.start(BatchExportLogic.DEFAULT_BATCH_SELECTION, "项目")!!
        state = BatchExportLogic.onItemSuccess(state, 0, "/out/16x9.mp4", "uri-1", true)
        state = BatchExportLogic.updateProgress(state, 1, 37)
        val failed = BatchExportLogic.onItemError(state, 1, "codec error")

        assertEquals(BatchPhase.AWAITING_DECISION, failed.phase)
        assertTrue(failed.isAwaitingDecision)
        assertTrue(failed.isActive)
        assertEquals(1, failed.activeIndex)
        assertEquals(1, failed.failedIndex)
        assertEquals(2, failed.activeStepNumber)
        // 已完成画幅（16:9）的文件与状态不受后续失败影响
        assertEquals(BatchItemStatus.SUCCESS, failed.items[0].status)
        assertEquals("/out/16x9.mp4", failed.items[0].outputPath)
        assertEquals("uri-1", failed.items[0].galleryUri)
        assertTrue(failed.items[0].savedToGallery)
        // 失败项保留错误信息与失败前进度
        assertEquals(BatchItemStatus.FAILED, failed.items[1].status)
        assertEquals("codec error", failed.items[1].errorMessage)
        assertEquals(37, failed.items[1].progressPercent)
        assertEquals(BatchItemStatus.PENDING, failed.items[2].status)
        assertEquals(45, failed.overallPercent)
        assertEquals("第 2 / 3 个画幅导出失败", BatchExportLogic.summaryText(failed))

        // 空错误信息回退为「导出失败」；非当前索引 / 非运行态忽略
        assertSame(state, BatchExportLogic.onItemError(state, 2, "wrong index"))
        assertSame(failed, BatchExportLogic.onItemError(failed, 1, "double error"))
        val blankError = BatchExportLogic.onItemError(state, 1, "   ")
        assertEquals("导出失败", blankError.items[1].errorMessage)
    }

    @Test
    fun `retryFailed resets the failed item progress and increments attempts without touching others`() {
        var state = BatchExportLogic.start(BatchExportLogic.DEFAULT_BATCH_SELECTION, "项目")!!
        state = BatchExportLogic.onItemSuccess(state, 0, "/out/16x9.mp4", "uri-1", true)
        state = BatchExportLogic.updateProgress(state, 1, 37)
        state = BatchExportLogic.onItemError(state, 1, "codec error")

        // 非等待决策状态：忽略
        val runningState = BatchExportLogic.start(BatchExportLogic.DEFAULT_BATCH_SELECTION, "项目")!!
        assertSame(runningState, BatchExportLogic.retryFailed(runningState))

        val retried = BatchExportLogic.retryFailed(state)
        assertEquals(BatchPhase.RUNNING, retried.phase)
        assertEquals(1, retried.activeIndex)
        assertEquals(-1, retried.failedIndex)
        assertEquals(BatchItemStatus.RUNNING, retried.items[1].status)
        assertEquals(0, retried.items[1].progressPercent)
        assertEquals("", retried.items[1].errorMessage)
        assertEquals(2, retried.items[1].attempts)
        assertEquals(state.items[0], retried.items[0])
        assertEquals(state.items[2], retried.items[2])
        assertEquals("正在导出第 2 / 3 个画幅", BatchExportLogic.summaryText(retried))
    }

    @Test
    fun `skipFailed marks skipped and starts the next pending ratio`() {
        var state = BatchExportLogic.start(BatchExportLogic.DEFAULT_BATCH_SELECTION, "项目")!!
        state = BatchExportLogic.onItemSuccess(state, 0, "/out/16x9.mp4", "uri-1", true)
        state = BatchExportLogic.updateProgress(state, 1, 20)
        state = BatchExportLogic.onItemError(state, 1, "解码失败")

        // 非等待决策状态：忽略
        val runningState = BatchExportLogic.start(BatchExportLogic.DEFAULT_BATCH_SELECTION, "项目")!!
        assertSame(runningState, BatchExportLogic.skipFailed(runningState))

        val skipped = BatchExportLogic.skipFailed(state)
        assertEquals(BatchPhase.RUNNING, skipped.phase)
        assertEquals(2, skipped.activeIndex)
        assertEquals(BatchItemStatus.SKIPPED, skipped.items[1].status)
        assertEquals("解码失败", skipped.items[1].errorMessage)
        assertEquals(BatchItemStatus.RUNNING, skipped.items[2].status)
        assertEquals(1, skipped.items[2].attempts)
        assertEquals(BatchItemStatus.SUCCESS, skipped.items[0].status)
        assertEquals("/out/16x9.mp4", skipped.items[0].outputPath)
        assertEquals(66, skipped.overallPercent)
        assertEquals(3, skipped.activeStepNumber)

        val finished = BatchExportLogic.onItemSuccess(skipped, 2, "/out/1x1.mp4", "uri-3", true)
        assertEquals(BatchPhase.FINISHED, finished.phase)
        assertEquals(2, finished.successCount)
        assertEquals(1, finished.skippedCount)
        assertEquals(0, finished.failedCount)
        assertTrue(finished.hasUnfinished)
        assertEquals(100, finished.overallPercent)
        assertEquals("已导出 2 个画幅 · 跳过 1 个", BatchExportLogic.summaryText(finished))
        assertEquals(
            listOf("/out/16x9.mp4", "", "/out/1x1.mp4"),
            finished.items.map { it.outputPath }
        )
    }

    @Test
    fun `skipFailed on the last failed item finishes with skipped count`() {
        var state = BatchExportLogic.start(
            listOf(ExportAspectRatio.LANDSCAPE_16_9, ExportAspectRatio.PORTRAIT_9_16),
            "项目"
        )!!
        state = BatchExportLogic.onItemSuccess(state, 0, "/out/16x9.mp4", "uri-1", true)
        state = BatchExportLogic.onItemError(state, 1, "编码器不可用")
        val finished = BatchExportLogic.skipFailed(state)
        assertEquals(BatchPhase.FINISHED, finished.phase)
        assertEquals(-1, finished.activeIndex)
        assertEquals(1, finished.successCount)
        assertEquals(1, finished.skippedCount)
        assertEquals(0, finished.pendingCount)
        assertEquals(100, finished.overallPercent)
        assertTrue(finished.hasUnfinished)
        assertEquals("已导出 1 个画幅 · 跳过 1 个", BatchExportLogic.summaryText(finished))
    }

    // ---------------------------------------------------------------------
    // 重新排队与完整链路
    // ---------------------------------------------------------------------

    @Test
    fun `requeueUnfinished returns null while active or when everything succeeded`() {
        val running = BatchExportLogic.start(BatchExportLogic.DEFAULT_BATCH_SELECTION, "项目")!!
        assertNull(BatchExportLogic.requeueUnfinished(running))

        var done = BatchExportLogic.start(listOf(ExportAspectRatio.LANDSCAPE_16_9), "项目")!!
        done = BatchExportLogic.onItemSuccess(done, 0, "/out/16x9.mp4")
        assertTrue(done.isFinished)
        assertFalse(done.hasUnfinished)
        assertNull(BatchExportLogic.requeueUnfinished(done))

        val awaiting = BatchExportLogic.onItemError(running, 0, "err")
        assertNull(BatchExportLogic.requeueUnfinished(awaiting))
    }

    @Test
    fun `requeueUnfinished restarts only skipped items and preserves succeeded outputs`() {
        var state = BatchExportLogic.start(BatchExportLogic.DEFAULT_BATCH_SELECTION, "项目")!!
        state = BatchExportLogic.onItemSuccess(state, 0, "/out/16x9.mp4", "uri-1", true)
        state = BatchExportLogic.onItemError(state, 1, "偶发失败")
        state = BatchExportLogic.skipFailed(state)
        state = BatchExportLogic.onItemSuccess(state, 2, "/out/1x1.mp4", "uri-3", true)
        assertTrue(state.isFinished)
        assertEquals(1, state.skippedCount)

        val requeued = BatchExportLogic.requeueUnfinished(state)
        assertNotNull(requeued)
        requeued!!
        assertEquals(BatchPhase.RUNNING, requeued.phase)
        assertEquals(1, requeued.activeIndex)
        assertEquals(2, requeued.activeStepNumber)
        // 已成功项原样保留
        assertEquals(state.items[0], requeued.items[0])
        assertEquals(state.items[2], requeued.items[2])
        // 被跳过项重新运行，尝试次数 +1，错误信息清空
        assertEquals(BatchItemStatus.RUNNING, requeued.items[1].status)
        assertEquals(0, requeued.items[1].progressPercent)
        assertEquals("", requeued.items[1].errorMessage)
        assertEquals(2, requeued.items[1].attempts)
        assertEquals(66, requeued.overallPercent)
        assertEquals("正在导出第 2 / 3 个画幅", BatchExportLogic.summaryText(requeued))

        val finished = BatchExportLogic.onItemSuccess(requeued, 1, "/out/9x16.mp4", "uri-2", true)
        assertTrue(finished.isFinished)
        assertEquals(3, finished.successCount)
        assertEquals(0, finished.skippedCount)
        assertFalse(finished.hasUnfinished)
        assertEquals(
            listOf("/out/16x9.mp4", "/out/9x16.mp4", "/out/1x1.mp4"),
            finished.items.map { it.outputPath }
        )
        assertEquals(
            listOf(BatchItemStatus.SUCCESS, BatchItemStatus.SUCCESS, BatchItemStatus.SUCCESS),
            finished.items.map { it.status }
        )
        assertEquals("已导出 3 个画幅", BatchExportLogic.summaryText(finished))
    }

    @Test
    fun `full three aspect scenario retry then skip then requeue keeps successful files untouched`() {
        var state = BatchExportLogic.start(BatchExportLogic.DEFAULT_BATCH_SELECTION, "街角咖啡探店")!!
        assertEquals(listOf("16x9", "9x16", "1x1"), state.items.map { it.fileTag })

        // 1) 16:9 成功
        state = BatchExportLogic.updateProgress(state, 0, 10)
        state = BatchExportLogic.updateProgress(state, 0, 60)
        state = BatchExportLogic.onItemSuccess(state, 0, "/Movies/CueLens/cuelens_100_16x9.mp4", "uri-16x9", true)
        val firstSuccess = state.items[0]

        // 2) 9:16 失败 → 重试 → 再失败 → 跳过
        state = BatchExportLogic.updateProgress(state, 1, 20)
        state = BatchExportLogic.onItemError(state, 1, "模拟失败 1")
        assertEquals(firstSuccess, state.items[0])
        state = BatchExportLogic.retryFailed(state)
        assertEquals(2, state.items[1].attempts)
        assertEquals(0, state.items[1].progressPercent)
        state = BatchExportLogic.updateProgress(state, 1, 15)
        state = BatchExportLogic.onItemError(state, 1, "模拟失败 2")
        assertEquals(1, state.activeIndex)
        assertEquals(1, state.failedIndex)
        state = BatchExportLogic.skipFailed(state)
        assertEquals(BatchPhase.RUNNING, state.phase)
        assertEquals(2, state.activeIndex)
        assertEquals(BatchItemStatus.SKIPPED, state.items[1].status)
        assertEquals(firstSuccess, state.items[0])

        // 3) 1:1 成功 → 批次结束
        state = BatchExportLogic.updateProgress(state, 2, 75)
        state = BatchExportLogic.onItemSuccess(state, 2, "/Movies/CueLens/cuelens_300_1x1.mp4", "uri-1x1", true)
        val thirdSuccess = state.items[2]
        assertTrue(state.isFinished)
        assertEquals(2, state.successCount)
        assertEquals(1, state.skippedCount)
        assertEquals(firstSuccess, state.items[0])
        assertEquals(thirdSuccess, state.items[2])
        assertTrue(state.hasUnfinished)

        // 4) 重试未完成画幅：仅 9:16 重新排队，成功项输出不变
        state = BatchExportLogic.requeueUnfinished(state)!!
        assertEquals(1, state.activeIndex)
        assertEquals(firstSuccess, state.items[0])
        assertEquals(thirdSuccess, state.items[2])
        assertEquals(3, state.items[1].attempts)
        state = BatchExportLogic.updateProgress(state, 1, 50)
        state = BatchExportLogic.onItemSuccess(state, 1, "/Movies/CueLens/cuelens_200_9x16.mp4", "uri-9x16", true)
        assertTrue(state.isFinished)
        assertEquals(3, state.successCount)
        assertEquals(0, state.skippedCount)
        assertFalse(state.hasUnfinished)
        assertEquals(firstSuccess, state.items[0])
        assertEquals(thirdSuccess, state.items[2])
        assertEquals(
            listOf(
                "/Movies/CueLens/cuelens_100_16x9.mp4",
                "/Movies/CueLens/cuelens_200_9x16.mp4",
                "/Movies/CueLens/cuelens_300_1x1.mp4"
            ),
            state.items.map { it.outputPath }
        )
        assertEquals("已导出 3 个画幅", BatchExportLogic.summaryText(state))
    }

    @Test
    fun `overall percent and active step number track progress across skip`() {
        var state = BatchExportLogic.start(BatchExportLogic.DEFAULT_BATCH_SELECTION, "项目")!!
        assertEquals(0, state.overallPercent)
        assertEquals(1, state.activeStepNumber)

        state = BatchExportLogic.updateProgress(state, 0, 60)
        assertEquals(20, state.overallPercent)

        state = BatchExportLogic.onItemSuccess(state, 0, "/out/1.mp4")
        assertEquals(33, state.overallPercent)
        assertEquals(2, state.activeStepNumber)

        state = BatchExportLogic.updateProgress(state, 1, 30)
        assertEquals(43, state.overallPercent)

        state = BatchExportLogic.onItemError(state, 1, "err")
        assertEquals(43, state.overallPercent)
        assertEquals(2, state.activeStepNumber)

        state = BatchExportLogic.skipFailed(state)
        assertEquals(66, state.overallPercent)
        assertEquals(3, state.activeStepNumber)

        state = BatchExportLogic.onItemSuccess(state, 2, "/out/3.mp4")
        assertEquals(100, state.overallPercent)
        assertEquals(3, state.activeStepNumber)
    }

    @Test
    fun `summary text is empty for idle state`() {
        val idle = BatchExportState()
        assertEquals(BatchPhase.IDLE, idle.phase)
        assertFalse(idle.isActive)
        assertFalse(idle.isFinished)
        assertEquals("", BatchExportLogic.summaryText(idle))
        assertEquals(0, idle.overallPercent)
        assertEquals(0, idle.activeStepNumber)
        assertNull(idle.activeItem)
        assertEquals(-1, idle.failedIndex)
    }
}
