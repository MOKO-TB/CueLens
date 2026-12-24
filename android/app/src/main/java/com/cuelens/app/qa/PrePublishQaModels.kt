package com.cuelens.app.qa

/**
 * 导出前质检状态灯级。
 */
enum class QaStatus(val label: String) {
    PASS("通过"),
    WARN("提示"),
    BLOCK("需修复")
}

/**
 * 单项导出前质检结果。
 */
data class PrePublishQaItem(
    val id: String,
    val title: String,
    val status: QaStatus,
    val detail: String,
    val actionLabel: String? = null,
    val targetClipId: Long? = null
)

/**
 * 导出前智能质检报告（纯 Kotlin 确定性规则体检，非 AI 模型）。
 */
data class PrePublishQaReport(
    val items: List<PrePublishQaItem>,
    val overallStatus: QaStatus,
    val passCount: Int,
    val warnCount: Int,
    val blockCount: Int,
    val summaryText: String
)
