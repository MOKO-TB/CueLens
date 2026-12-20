package com.cuelens.app.cloud

/**
 * 演示视频 MediaMuxer 生命周期守卫（纯 Kotlin，可单测）：
 * MediaMuxer.start() 只能调用一次，重复启动会抛出 IllegalStateException。
 */
internal class DemoMuxerLifecycle {
    private var started = false
    private var trackIndex = -1

    val currentTrackIndex: Int get() = trackIndex
    val isStarted: Boolean get() = started

    /** 注册首个输出轨道；仅首次调用返回 true，调用方据此启动 Muxer。 */
    fun attachTrack(index: Int): Boolean {
        if (started || index < 0) return false
        trackIndex = index
        started = true
        return true
    }
}
