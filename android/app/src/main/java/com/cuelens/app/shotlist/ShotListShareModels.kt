package com.cuelens.app.shotlist

/**
 * 离线拍单分享卡中的单个镜头槽位。
 */
data class SharedShotSlot(
    val title: String,
    val shotType: String,
    val guidance: String
)

/**
 * 同伴拍单离线分享结构（零联网，序列化为紧凑 Base64 短码）。
 */
data class SharedShotListPlan(
    val version: Int = 1,
    val title: String,
    val templateName: String,
    val userIntent: String,
    val slots: List<SharedShotSlot>
)
