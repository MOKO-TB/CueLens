package com.cuelens.app.prepublish

import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.FactCheckEntity
import com.cuelens.app.data.MotionOverlayEntity
import com.cuelens.app.data.ProjectEntity
import com.cuelens.app.data.SfxEventEntity
import com.cuelens.app.data.SubtitleCueEntity
import com.cuelens.app.model.ExportAspectRatio
import com.cuelens.app.model.SharingScope
import com.cuelens.app.receipt.LinkedExportInfo
import com.cuelens.app.replace.ResolvedPictureReplacement

/**
 * 「发布前合规总检」纯 Kotlin 数据模型（无 Android 依赖，可 JVM 单测）。
 *
 * 定位：把分散在导出 / 发布 / 分享链路中的校验口径统一为一份“发布前体检”报告。
 * 报告**仅作提示与引导**，不改变既有强制门禁与导出流程；可选项与既有策略冲突时以既有策略为准。
 */

/** 单项体检结论：通过 / 提醒 / 不通过。 */
enum class PrePublishStatus(val label: String, val symbol: String) {
    PASS("通过", "✓"),
    WARN("提醒", "!"),
    FAIL("不通过", "✗")
}

/** 「去处理」跳转目标（由剪辑台消费：切页签 / 打开对应编辑弹窗 / 打开既有回执弹窗）。 */
enum class PrePublishAction(val label: String) {
    FACT_CHECK("去核对事实"),
    AI_DISCLOSURE("去 AI 声明设置"),
    REDACTION("去脱敏"),
    SUBTITLE("去字幕编辑"),
    TIMELINE("去时间轴"),
    BGM("去配乐设置"),
    MATERIAL("去权益回执"),
    RECEIPT("去创作回执"),
    ASPECT("去画幅设置"),
    MEANING("去查看原意检查"),
    NONE("")
}

/**
 * 可选平台预设（仅作提示，不阻断导出）：建议画幅与时长上限均为软性建议，
 * 与既有分享范围策略冲突时以既有策略为准。
 */
enum class PrePublishPlatform(
    val displayName: String,
    val recommendedAspects: List<ExportAspectRatio>,
    /** 建议时长上限（秒）；0 表示无时长建议。 */
    val suggestedMaxDurationSec: Int,
    val hint: String
) {
    GENERAL("通用", emptyList(), 0, "不限画幅与时长，按目标平台自行把握"),
    XIAOHONGSHU(
        "小红书",
        listOf(ExportAspectRatio.SOCIAL_3_4, ExportAspectRatio.PORTRAIT_9_16, ExportAspectRatio.SQUARE_1_1),
        300,
        "建议 3:4 / 9:16 竖版或 1:1 方形；视频笔记建议不超过 5 分钟（软性建议）"
    ),
    BILIBILI(
        "B站",
        listOf(ExportAspectRatio.LANDSCAPE_16_9),
        0,
        "建议 16:9 横屏；时长无软性上限建议"
    ),
    DOUYIN(
        "抖音",
        listOf(ExportAspectRatio.PORTRAIT_9_16),
        0,
        "建议 9:16 竖屏；时长以平台最新规范为准（软性建议）"
    );

    companion object {
        fun fromNameSafe(raw: String?): PrePublishPlatform =
            entries.firstOrNull { it.name == raw } ?: GENERAL
    }
}

/**
 * 体检输入：全部来自本地真实持久化字段与既有纯逻辑层口径，不含任何推断性编造内容。
 *
 * @param project 当前项目；null 表示空项目（各规则按“无内容”口径给出结论）。
 * @param exportedVideoPath 最近一次成片路径（导出状态或项目 lastExportPath）；空表示尚未导出。
 * @param linkedExport 该成片导出时写入 MP4 元数据的回执记录（[com.cuelens.app.data.ExportReceiptStore] 反查）。
 * @param crossClipConflicts 未裁决的跨片段疑似不一致描述列表（由 [com.cuelens.app.factledger.FactLedgerEngine.pendingIssueDescriptions]
 * 从事实账本生成；已裁决（采信 / 无法判断）的条目不再列入）。
 */
data class PrePublishCheckInput(
    val project: ProjectEntity?,
    val clips: List<ClipEntity> = emptyList(),
    val facts: List<FactCheckEntity> = emptyList(),
    val cues: List<SubtitleCueEntity> = emptyList(),
    val motions: List<MotionOverlayEntity> = emptyList(),
    val sfx: List<SfxEventEntity> = emptyList(),
    val aiDisclosureEnabled: Boolean = true,
    val sensitiveRedactionEnabled: Boolean = true,
    val hasValidKey: Boolean = false,
    val platform: PrePublishPlatform = PrePublishPlatform.GENERAL,
    val exportedVideoPath: String? = null,
    val linkedExport: LinkedExportInfo? = null,
    val crossClipConflicts: List<String> = emptyList(),
    /** 任务卡 07：与播放器 / 导出器共用同一份换画面映射（[com.cuelens.app.replace.PictureReplacementEngine.resolveAll] 的输出）。 */
    val pictureReplacements: List<ResolvedPictureReplacement> = emptyList(),
    /**
     * 任务卡 08：只读的「剪辑后原意检查」报告（[com.cuelens.app.meaning.MeaningCheckEngine.evaluate] 的输出）。
     * 仅作提示，不改变任何导出门禁；null 表示尚未计算（按「暂无可核对文本」通过）。
     */
    val meaningReport: com.cuelens.app.meaning.MeaningCheckReport? = null,
    val generatedAtMs: Long = System.currentTimeMillis()
)

/** 单项体检结果：结论 + 原因说明 + 明细 + 「去处理」跳转。 */
data class PrePublishCheckItem(
    val id: String,
    val title: String,
    val status: PrePublishStatus,
    val reason: String,
    val details: List<String> = emptyList(),
    val action: PrePublishAction = PrePublishAction.NONE,
    /** 跳转目标片段（字幕编辑 / 脱敏定位用）；null 表示只切页签或打开弹窗。 */
    val actionClipId: Long? = null
)

/** 完整体检报告。 */
data class PrePublishCheckReport(
    val projectTitle: String,
    val isDemoData: Boolean,
    val sharingScope: SharingScope,
    val platform: PrePublishPlatform,
    val generatedAtMs: Long,
    val items: List<PrePublishCheckItem>,
    val totalDurationMs: Long,
    val includedClipCount: Int
) {
    val passCount: Int get() = items.count { it.status == PrePublishStatus.PASS }
    val warnCount: Int get() = items.count { it.status == PrePublishStatus.WARN }
    val failCount: Int get() = items.count { it.status == PrePublishStatus.FAIL }

    /** 总体结论取各项最严重状态。 */
    val overall: PrePublishStatus
        get() = when {
            failCount > 0 -> PrePublishStatus.FAIL
            warnCount > 0 -> PrePublishStatus.WARN
            else -> PrePublishStatus.PASS
        }

    val headline: String
        get() = when (overall) {
            PrePublishStatus.FAIL -> "存在 $failCount 项不通过、$warnCount 项提醒，建议处理后再发布"
            PrePublishStatus.WARN -> "有 $warnCount 项提醒，可按需处理后发布"
            PrePublishStatus.PASS -> "全部 ${items.size} 项通过，可放心导出发布"
        }

    companion object {
        /** 报告固定免责声明：提示与引导定位，不改变既有门禁。 */
        const val ADVISORY_NOTE =
            "本报告仅作提示与引导，不改变既有导出门禁与分享策略；可选项与既有策略冲突时以既有策略为准。"
    }
}
