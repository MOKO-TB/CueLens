package com.cuelens.app.model

/**
 * 敏感信息类别（纯 Kotlin 枚举，无 Android 依赖）。
 *
 * 每种类别携带「手动框模板」的几何参数，供 [com.cuelens.app.privacy.SensitiveRedactionRules] 在
 * 任意画幅下按真实像素宽高比生成模板框：
 * - [templateAspect]：模板物理宽高比（宽 / 高，像素口径）；
 * - [templateLongSideFrac]：模板较长边占画面短边的比例（横屏视频以画面高为短边，竖屏以画面宽为短边）。
 */
enum class SensitiveCategory(
    val displayName: String,
    val shortLabel: String,
    val templateAspect: Float,
    val templateLongSideFrac: Float,
    val templateHint: String
) {
    LICENSE_PLATE(
        displayName = "车牌",
        shortLabel = "车牌",
        templateAspect = 3.14f,
        templateLongSideFrac = 0.46f,
        templateHint = "宽高比约 3.1:1 的横向小矩形：蓝底白字、绿底黑字（新能源）或黄底黑字（大车），框住整块车牌"
    ),
    ADDRESS_TEXT(
        displayName = "门牌 / 地址文本",
        shortLabel = "门牌地址",
        templateAspect = 2.4f,
        templateLongSideFrac = 0.56f,
        templateHint = "宽高比约 2.4:1 的横向条带：门牌号、路牌或招牌上的地址行，约 1~2 行文字"
    ),
    ID_DOCUMENT(
        displayName = "证件（身份证 / 证件卡）",
        shortLabel = "证件",
        templateAspect = 1.585f,
        templateLongSideFrac = 0.60f,
        templateHint = "宽高比约 1.58:1（身份证 / 银行卡）或 1.41:1（A4 纸）的卡片：务必同时框住文字与人像头像"
    ),
    SCREEN_NOTIFICATION(
        displayName = "手机屏幕通知 / 聊天界面",
        shortLabel = "屏幕通知",
        templateAspect = 0.50f,
        templateLongSideFrac = 0.64f,
        templateHint = "竖向 1:2 的手机屏幕矩形（横屏视频里约 0.18 宽 × 0.64 高）：聊天记录、通知横幅、弹窗验证码；横屏聊天界面请直接手绘框"
    );

    companion object {
        fun fromNameSafe(raw: String?): SensitiveCategory? = entries.firstOrNull { it.name == raw }
    }
}
