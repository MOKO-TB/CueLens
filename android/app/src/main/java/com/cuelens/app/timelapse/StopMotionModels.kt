package com.cuelens.app.timelapse

/**
 * 定格动画 / 移动延时拍控制器（纯 Kotlin 状态机，可 JVM 单测）。
 */
enum class CaptureTimelapseMode(val label: String, val defaultIntervalMs: Long, val targetFps: Int) {
    STOP_MOTION("定格动画", 0L, 8),
    HYPERLAPSE_1S("延时 1s/帧", 1_000L, 24),
    HYPERLAPSE_3S("延时 3s/帧", 3_000L, 24)
}

data class TimelapseSessionState(
    val active: Boolean = false,
    val mode: CaptureTimelapseMode = CaptureTimelapseMode.STOP_MOTION,
    val capturedFrames: Int = 0,
    val isEncoding: Boolean = false,
    val statusMessage: String = ""
) {
    val estimatedOutputSec: Float
        get() = capturedFrames.toFloat() / mode.targetFps.coerceAtLeast(1)
}

object TimelapseCalculator {
    fun estimateOutputDurationMs(frameCount: Int, fps: Int): Long {
        if (frameCount <= 0) return 0L
        return ((frameCount.toDouble() / fps.coerceAtLeast(1)) * 1000.0).toLong()
    }

    fun shouldCaptureNextFrame(
        mode: CaptureTimelapseMode,
        lastCaptureAtMs: Long,
        nowMs: Long
    ): Boolean {
        if (mode.defaultIntervalMs <= 0L) return false
        return nowMs - lastCaptureAtMs >= mode.defaultIntervalMs
    }
}
