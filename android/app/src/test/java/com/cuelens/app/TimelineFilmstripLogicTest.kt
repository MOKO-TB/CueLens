package com.cuelens.app

import com.cuelens.app.data.ClipEntity
import com.cuelens.app.ui.components.FilmstripFrameCache
import com.cuelens.app.ui.components.FilmstripRequest
import com.cuelens.app.ui.components.TimelineFilmstripLogic
import com.cuelens.app.ui.components.buildTimelineSegmentWindows
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TimelineFilmstripLogicTest {

    private fun makeClip(
        id: Long,
        durationMs: Long,
        trimStartMs: Long = 0L,
        trimEndMs: Long = 0L,
        speed: Float = 1.0f,
        filePath: String = "/tmp/clip_$id.mp4"
    ): ClipEntity = ClipEntity(
        id = id,
        projectId = 1L,
        filePath = filePath,
        durationMs = durationMs,
        shotType = "MEDIUM",
        sharpnessScore = 80,
        exposureScore = 80,
        stabilityScore = 85,
        engineTag = "TEST",
        trimStartMs = trimStartMs,
        trimEndMs = trimEndMs,
        speed = speed
    )

    @Test
    fun isVideoLikePath_distinguishesVideoFromStaticImages() {
        assertTrue(TimelineFilmstripLogic.isVideoLikePath("/tmp/a.mp4"))
        assertTrue(TimelineFilmstripLogic.isVideoLikePath("/tmp/MOVIE.MOV"))
        assertTrue(TimelineFilmstripLogic.isVideoLikePath("/tmp/noext"))
        assertFalse(TimelineFilmstripLogic.isVideoLikePath("/tmp/photo.jpg"))
        assertFalse(TimelineFilmstripLogic.isVideoLikePath("/tmp/photo.PNG"))
        assertFalse(TimelineFilmstripLogic.isVideoLikePath("/tmp/card.webp"))
    }

    @Test
    fun frameIntervalMs_followsTimelineScaleAndClampsMinimum() {
        // 56dp 帧宽 @ 70.2dp/s（平板 1.35x）≈ 0.8s 一帧
        assertEquals(797L, TimelineFilmstripLogic.frameIntervalMs(56f, 70.2f))
        // 48dp @ 52dp/s（手机 1.0x）≈ 0.92s 一帧
        assertEquals(923L, TimelineFilmstripLogic.frameIntervalMs(48f, 52f))
        // 高倍放大时不会无限加密，限制最小间隔
        assertEquals(
            TimelineFilmstripLogic.MIN_FRAME_INTERVAL_MS,
            TimelineFilmstripLogic.frameIntervalMs(48f, 1000f)
        )
        assertEquals(
            TimelineFilmstripLogic.MIN_FRAME_INTERVAL_MS,
            TimelineFilmstripLogic.frameIntervalMs(48f, 0f)
        )
    }

    @Test
    fun frameCount_roundsToNearestAndClampsToOneOrMax() {
        assertEquals(6, TimelineFilmstripLogic.frameCount(5000L, 800L)) // 6.25 -> 6
        assertEquals(1, TimelineFilmstripLogic.frameCount(300L, 800L)) // 0.375 -> 1
        assertEquals(1, TimelineFilmstripLogic.frameCount(0L, 800L))
        assertEquals(4, TimelineFilmstripLogic.frameCount(60_000L, 1000L, maxFrames = 4))
        assertEquals(TimelineFilmstripLogic.MAX_FRAMES_PER_CLIP, TimelineFilmstripLogic.frameCount(600_000L, 500L))
    }

    @Test
    fun sampleTimesMs_areCellCentersInsideTrimRange() {
        // 1000~3000ms 两帧 → 格中心 1500 / 2500
        val times = TimelineFilmstripLogic.sampleTimesMs(1000L, 3000L, 2)
        assertEquals(listOf(1500L, 2500L), times.toList())

        val many = TimelineFilmstripLogic.sampleTimesMs(0L, 4000L, 8)
        assertEquals(8, many.size)
        assertEquals(listOf(250L, 750L, 1250L, 1750L, 2250L, 2750L, 3250L, 3750L), many.toList())

        // 边界：损坏的 trim（start == end）退化为 1ms 跨度，采样点全部落在 start；负数 start 夹到 0
        val degenerate = TimelineFilmstripLogic.sampleTimesMs(5000L, 5000L, 3)
        assertTrue(degenerate.all { it == 5000L })
        assertEquals(1, TimelineFilmstripLogic.sampleTimesMs(-5L, 10L, 1).size)
        assertTrue(TimelineFilmstripLogic.sampleTimesMs(-5L, 10L, 4).all { it in 0L..9L })
        val sorted = TimelineFilmstripLogic.sampleTimesMs(0L, 123_456L, 64)
        assertEquals(sorted.sorted().toList(), sorted.toList())
        assertTrue(sorted.all { it in 0L..123_455L })
    }

    @Test
    fun sampleTimesMs_mapTrimSpeedAndSplitCorrectlyThroughSegmentWindows() {
        // 变速 2x：素材 0~4000ms 在时间线上只占 2000ms；时间轴每 1000ms 一帧 → 2 帧，对应素材 1000 / 3000ms
        val fast = buildTimelineSegmentWindows(listOf(makeClip(1L, 6000L, 0L, 4000L, speed = 2.0f))).single()
        val fastCount = TimelineFilmstripLogic.frameCount(fast.playbackDurationMs, 1000L)
        assertEquals(2, fastCount)
        assertEquals(2000L, fast.playbackDurationMs)
        assertEquals(
            listOf(1000L, 3000L),
            TimelineFilmstripLogic.sampleTimesMs(fast.sourceStartMs, fast.sourceEndMs, fastCount).toList()
        )

        // 裁剪 1000~3000ms：帧只来自 trim 区间内
        val trimmed = buildTimelineSegmentWindows(listOf(makeClip(2L, 5000L, 1000L, 3000L))).single()
        val tTimes = TimelineFilmstripLogic.sampleTimesMs(trimmed.sourceStartMs, trimmed.sourceEndMs, 4)
        assertTrue(tTimes.all { it in 1000L..2999L })
        assertEquals(listOf(1250L, 1750L, 2250L, 2750L), tTimes.toList())

        // 分割：同一素材切成 0~2000 / 2000~4000 两段，各自的帧互不重叠且拼起来覆盖整段
        val split = buildTimelineSegmentWindows(
            listOf(makeClip(3L, 4000L, 0L, 2000L), makeClip(4L, 4000L, 2000L, 4000L))
        )
        val first = TimelineFilmstripLogic.sampleTimesMs(split[0].sourceStartMs, split[0].sourceEndMs, 2)
        val second = TimelineFilmstripLogic.sampleTimesMs(split[1].sourceStartMs, split[1].sourceEndMs, 2)
        assertTrue(first.all { it < 2000L })
        assertTrue(second.all { it >= 2000L })
        assertEquals(listOf(500L, 1500L), first.toList())
        assertEquals(listOf(2500L, 3500L), second.toList())

        // 重排：交换顺序后每段仍按自身 trim 取帧
        val reordered = buildTimelineSegmentWindows(
            listOf(makeClip(5L, 4000L, 2000L, 4000L), makeClip(6L, 4000L, 0L, 2000L))
        )
        assertEquals(2000L, reordered[0].sourceStartMs)
        assertEquals(0L, reordered[1].sourceStartMs)
        assertTrue(TimelineFilmstripLogic.sampleTimesMs(reordered[0].sourceStartMs, reordered[0].sourceEndMs, 2).all { it >= 2000L })
        assertTrue(TimelineFilmstripLogic.sampleTimesMs(reordered[1].sourceStartMs, reordered[1].sourceEndMs, 2).all { it < 2000L })
    }

    @Test
    fun coverDecodeSize_coversBoxWithoutExceedingSourceResolution() {
        // 16:9 横屏视频放入近似方形格子：按高度覆盖（高度 = 格高），宽度随之放大并裁掉两侧
        val (w, h) = TimelineFilmstripLogic.coverDecodeSize(1920, 1080, 112, 128)
        assertEquals(128, h)
        assertEquals(228, w)
        assertTrue(w <= 1920 && h <= 1080)
        // 竖屏视频放入横向格子：按宽度覆盖
        val (pw, ph) = TimelineFilmstripLogic.coverDecodeSize(1080, 1920, 112, 128)
        assertEquals(112, pw)
        assertEquals(200, ph)
        // 格子比视频大：不放大超过源分辨率
        val (sw, sh) = TimelineFilmstripLogic.coverDecodeSize(100, 50, 400, 400)
        assertEquals(100, sw)
        assertEquals(50, sh)
        // 源分辨率未知：直接使用格子尺寸
        assertEquals(300 to 200, TimelineFilmstripLogic.coverDecodeSize(0, 0, 300, 200))
    }

    @Test
    fun cacheKey_changesWithTrimCountAndBoxSize() {
        val base = TimelineFilmstripLogic.cacheKey("/tmp/a.mp4", 0L, 4000L, 4, 112, 128)
        assertEquals(base, TimelineFilmstripLogic.cacheKey("/tmp/a.mp4", 0L, 4000L, 4, 112, 128))
        assertNotEquals(base, TimelineFilmstripLogic.cacheKey("/tmp/a.mp4", 1000L, 4000L, 4, 112, 128))
        assertNotEquals(base, TimelineFilmstripLogic.cacheKey("/tmp/a.mp4", 0L, 4000L, 6, 112, 128))
        assertNotEquals(base, TimelineFilmstripLogic.cacheKey("/tmp/a.mp4", 0L, 4000L, 4, 224, 256))
        assertNotEquals(base, TimelineFilmstripLogic.cacheKey("/tmp/b.mp4", 0L, 4000L, 4, 112, 128))

        val request = FilmstripRequest("/tmp/a.mp4", 0L, 4000L, LongArray(4), 112, 128)
        assertEquals(base, request.cacheKey)
    }

    @Test
    fun frameCache_deduplicatesInFlightAndCachesResults() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            var decodeCalls = 0
            val gate = CompletableDeferred<Unit>()
            val cache = FilmstripFrameCache<String>(
                scope = scope,
                maxSizeBytes = 1024,
                sizeOf = { it.length },
                decodeStrip = { request ->
                    decodeCalls++
                    gate.await()
                    List(request.sampleTimesMs.size) { "f$it" }
                }
            )
            val request = FilmstripRequest("/tmp/a.mp4", 0L, 4000L, LongArray(3), 112, 128)
            assertEquals(null, cache.peek(request.cacheKey))

            // 两个并发请求同一片段：只解码一次
            val first = async { cache.load(request) }
            val second = async { cache.load(request) }
            gate.complete(Unit)
            assertEquals(listOf("f0", "f1", "f2"), first.await())
            assertEquals(listOf("f0", "f1", "f2"), second.await())
            assertEquals(1, decodeCalls)

            // 再次加载命中缓存，不再解码
            assertEquals(listOf("f0", "f1", "f2"), cache.load(request))
            assertEquals(1, decodeCalls)
            assertEquals(listOf("f0", "f1", "f2"), cache.peek(request.cacheKey))
            assertEquals(6, cache.usedBytes())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun frameCache_evictsLeastRecentlyUsedByByteSizeAndKeepsFailuresFromRetrying() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            var failedDecodes = 0
            val cache = FilmstripFrameCache<ByteArray>(
                scope = scope,
                maxSizeBytes = 45,
                sizeOf = { it.size },
                decodeStrip = { request ->
                    if (request.videoPath.endsWith("bad.mp4")) {
                        failedDecodes++
                        throw IllegalStateException("decode failed")
                    }
                    List(request.sampleTimesMs.size) { ByteArray(10) }
                }
            )
            fun req(name: String, frames: Int) =
                FilmstripRequest("/tmp/$name", 0L, 4000L, LongArray(frames), 112, 128)

            assertEquals(2, cache.load(req("a.mp4", 2)).size)
            assertEquals(2, cache.load(req("b.mp4", 2)).size)
            assertEquals(40, cache.usedBytes())
            // 访问 a 后再插入 c（10 字节）：超出 45 字节上限时淘汰最久未使用的 b，保留 a(20) + c(10)
            cache.peek(req("a.mp4", 2).cacheKey)
            assertEquals(1, cache.load(req("c.mp4", 1)).size)
            assertEquals(30, cache.usedBytes())
            assertTrue(cache.peek(req("b.mp4", 2).cacheKey) == null)
            assertTrue(cache.peek(req("a.mp4", 2).cacheKey) != null)
            assertTrue(cache.peek(req("c.mp4", 1).cacheKey) != null)

            // 解码失败：返回空列表并缓存，避免反复重试
            assertEquals(0, cache.load(req("bad.mp4", 2)).size)
            assertEquals(0, cache.load(req("bad.mp4", 2)).size)
            assertEquals(1, failedDecodes)

            cache.evictAll()
            assertEquals(0, cache.usedBytes())
            assertTrue(cache.peek(req("a.mp4", 2).cacheKey) == null)
        } finally {
            scope.cancel()
        }
    }
}
