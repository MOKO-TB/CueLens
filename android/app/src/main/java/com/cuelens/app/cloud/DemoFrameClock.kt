package com.cuelens.app.cloud

/**
 * 只给程序绘制的演示素材使用。Canvas 提交时间受线程调度影响，不能用作媒体时间。
 * 每个非空视频样本计一次，先乘再除避免逐帧截断累积误差。配置包与空 EOS 不计帧。
 */
internal class DemoFrameClock {
    private var written = 0

    fun nextTimeUs(): Long {
        check(written < FRAME_COUNT) { "演示视频出现多余帧" }
        return written++ * 1_000_000L / FPS
    }

    fun checkComplete() {
        check(written == FRAME_COUNT) { "演示视频帧数不足：$written / $FRAME_COUNT" }
    }

    companion object {
        const val FPS = 30
        const val FRAME_COUNT = (DemoProjectFactory.CLIP_DURATION_MS * FPS / 1000L).toInt()
    }
}
