package com.cuelens.app.camera

/**
 * 社媒 9:16 竖屏 UI 遮挡安全区预设（归一化比例近似值，仅用于取景参考，非各平台官方规范）。
 */
enum class SocialSafeZone(
    val shortLabel: String,
    val displayName: String,
    val topReservedFrac: Float,
    val bottomReservedFrac: Float,
    val rightRailWidthFrac: Float,
    val rightRailTopFrac: Float,
    val rightRailBottomFrac: Float
) {
    OFF("安全区", "关闭", 0f, 0f, 0f, 0f, 0f),
    XIAOHONGSHU("小红书", "小红书竖屏参考", 0.11f, 0.21f, 0.15f, 0.45f, 0.80f),
    DOUYIN("抖音", "抖音竖屏参考", 0.10f, 0.24f, 0.16f, 0.40f, 0.82f),
    CHANNELS("视频号", "视频号竖屏参考", 0.11f, 0.20f, 0.14f, 0.46f, 0.81f);

    fun next(): SocialSafeZone {
        val all = entries
        return all[(ordinal + 1) % all.size]
    }
}
