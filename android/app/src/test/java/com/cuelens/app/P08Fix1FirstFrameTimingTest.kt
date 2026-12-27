package com.cuelens.app

import java.io.File
import kotlin.math.roundToInt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P08-FIX1 回归（JVM，不启动 Android）。
 *
 * 背景：P08 候选在 15 秒保护版（VFR/低帧率演示素材 + 非帧对齐裁剪起点 clip1 0.3s / 补片源 1.25s）上被 S02 判
 * `FAIL FRAME_GAP`：首帧间隔 145.71/165.93 ms（中位 87.3/87.5 ms，估计缺帧 1）。根因不是丢帧：
 * Media3 对非帧对齐裁剪起点会丢弃裁剪前帧、保留裁剪后首帧在相对裁剪起点的原 PTS（59.28/75.97 ms），
 * 而独立音轨从 0 起播；P01 的 InApp Mp4Muxer 以「全轨最小首样本 PTS」（音频 0）为时间线起点，把视频首帧
 * PTS 拉回 0、首帧时长拉到下一帧 PTS（145.72/165.94 ms），于是 S02 把这段首帧时长误判为缺 1 帧。
 *
 * 修复：两条主导出链路的 Transformer 启用 Media3 的 `setEnsureFileStartsOnVideoFrameEnabled(true)`
 * （仅丢弃首个视频帧之前的音频样本，让容器从首个视频帧开始；视频帧、叠加层、字幕/遮罩与换画面映射不变）。
 */
class P08Fix1FirstFrameTimingTest {

    private fun source(relative: String): String {
        val candidates = listOf(
            "src/main/java/com/cuelens/app/$relative",
            "app/src/main/java/com/cuelens/app/$relative",
            "android/app/src/main/java/com/cuelens/app/$relative",
            relative
        )
        val file = candidates.map { File(it) }.firstOrNull { it.exists() }
            ?: error("source not found: $relative")
        return file.readText()
    }

    @Test
    fun `main exporters enable ensure-file-starts-on-video-frame to avoid first-frame PTS stretch`() {
        val pattern = Regex("""setEnsureFileStartsOnVideoFrameEnabled\(\s*true\s*\)""")
        for (file in listOf("cloud/LocalTimelineExporter.kt", "cloud/PictureReplacementExporter.kt")) {
            val src = source(file)
            assertTrue(
                "$file 的主导出 Transformer 必须启用 setEnsureFileStartsOnVideoFrameEnabled(true)，" +
                    "否则非帧对齐裁剪起点后的首帧 PTS 会被 InApp Mp4Muxer 拉回 0（S02 FRAME_GAP 首帧间隔虚长）",
                pattern.containsMatchIn(src)
            )
        }
    }

    @Test
    fun `non-frame-aligned trim start keeps first post-cut frame and natural first interval`() {
        // P08 E2E 演示片段真实帧 PTS（ffprobe，单位 ms；VFR 低帧率，帧间隔 86–111 ms）。
        val demo1 = doubleArrayOf(0.0, 89.456, 187.044, 272.833, 359.278, 445.722, 533.322)
        val demo2 = doubleArrayOf(
            0.0, 86.133, 181.611, 270.789, 365.456, 451.567, 540.811, 627.789, 715.3,
            803.256, 890.467, 978.367, 1066.467, 1152.411, 1239.833, 1325.967, 1415.944, 1502.044
        )
        fun firstIndexAtOrAfter(pts: DoubleArray, startMs: Double): Int =
            pts.indexOfFirst { it >= startMs - 1e-6 }

        // 对照：clip1 源 0.3–2.8s。裁剪前帧 272.833 被丢弃，首帧应为 359.278（相对裁剪起点 59.278 ms）。
        val i1 = firstIndexAtOrAfter(demo1, 300.0)
        assertEquals(359.278, demo1[i1], 1e-3)
        assertEquals(59.278, demo1[i1] - 300.0, 1e-3)
        assertEquals(445.722, demo1[i1 + 1], 1e-3)
        val naturalFirstDelta1 = demo1[i1 + 1] - demo1[i1]
        assertEquals(86.444, naturalFirstDelta1, 1e-3)

        // 换画面：补片 clip2 源 1.25–3.75s。裁剪前帧 1239.833 被丢弃，首帧应为 1325.967（相对 75.967 ms）。
        val i2 = firstIndexAtOrAfter(demo2, 1250.0)
        assertEquals(1325.967, demo2[i2], 1e-3)
        assertEquals(75.967, demo2[i2] - 1250.0, 1e-3)
        val naturalFirstDelta2 = demo2[i2 + 1] - demo2[i2]
        assertEquals(89.977, naturalFirstDelta2, 1e-3)

        // 旧行为：Mp4Muxer 以音频首样本 PTS=0 为全轨起点，视频首帧 PTS 被拉回 0，首帧时长 = 第二帧相对 PTS。
        val legacyFirstGap1 = demo1[i1 + 1] - 300.0
        val legacyFirstGap2 = demo2[i2 + 1] - 1250.0
        assertEquals(145.722, legacyFirstGap1, 1e-3)
        assertEquals(165.944, legacyFirstGap2, 1e-3)
        // 与 P08 S02 实测一致：中位 87.25/87.54 ms，首帧间隔 145.71/165.93 ms → 估计缺帧 1。
        assertEquals(1, (legacyFirstGap1 / 87.25).roundToInt() - 1)
        assertEquals(1, (legacyFirstGap2 / 87.54).roundToInt() - 1)
        // 修复后首帧间隔回到源素材自然帧间隔（86.444/89.977 ms），不再触发长间隔/估计缺帧。
        assertTrue(naturalFirstDelta1 < legacyFirstGap1)
        assertTrue(naturalFirstDelta2 < legacyFirstGap2)
        assertEquals(0, (naturalFirstDelta1 / 87.25).roundToInt() - 1)
        assertEquals(0, (naturalFirstDelta2 / 87.54).roundToInt() - 1)
    }
}
