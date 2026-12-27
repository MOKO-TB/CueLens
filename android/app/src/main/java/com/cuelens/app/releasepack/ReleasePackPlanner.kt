package com.cuelens.app.releasepack

import com.cuelens.app.model.ExportAspectRatio
import com.cuelens.app.model.NarrativeStyle

/**
 * 「一句话发布物料包」方案与变更预览生成（纯 Kotlin，JVM 可测）。
 *
 * 只生成预览与编排指令，不改动任何时间线数据；确认后才由 Android 层：
 * 1) 保存当前时间线为版本草稿（可回滚）；2) 应用风格 / 时长 / 画幅并离线编排；
 * 3) 依次产出成片 / 封面 / 长图 / 文案 / 回执并汇总清单。
 */

/** 发布包产物步骤类型（顺序即执行顺序）。 */
enum class ReleaseStepKind(val displayName: String, val fileLabel: String) {
    VIDEO("成片导出", "成片"),
    COVER("封面（CoverStudio）", "封面"),
    REVIEW("分享回顾长图", "长图"),
    COPY("发布文案 + 章节时间戳", "文案"),
    RECEIPT("创作回执", "回执"),
    BUNDLE("清单 manifest 与打包", "清单")
}

/** 一项变更预览：before → after（changed=false 表示保持原值）。 */
data class ReleaseChangePreview(
    val label: String,
    val before: String,
    val after: String,
    val changed: Boolean
)

/** 发布包执行计划。 */
data class ReleasePackPlan(
    val spec: ReleaseRequestSpec,
    val draftVersionName: String,
    val changes: List<ReleaseChangePreview>,
    val steps: List<ReleaseStepKind>,
    /** 交给既有端侧离线剪辑代理的一句话编排指令（强制离线执行）。 */
    val editInstruction: String,
    val notes: List<String>
)

object ReleasePackPlanner {

    /** 版本名长度上限（与 CueRepository.saveTimelineVersion 的 take(20) 一致）。 */
    const val VERSION_NAME_MAX = 20

    fun plan(
        spec: ReleaseRequestSpec,
        projectTitle: String,
        currentStyle: NarrativeStyle,
        currentAspect: ExportAspectRatio,
        currentTargetSec: Int,
        currentDurationMs: Long,
        includedClipCount: Int,
        @Suppress("UNUSED_PARAMETER") nowMs: Long = 0L
    ): ReleasePackPlan {
        val beforeDurationLabel = if (currentDurationMs > 0L) formatSec(currentDurationMs) else "未知"
        val changes = listOf(
            ReleaseChangePreview(
                label = "目标时长",
                before = if (currentTargetSec > 0) "${currentTargetSec} 秒" else "未设置",
                after = "${spec.targetDurationSec} 秒",
                changed = currentTargetSec != spec.targetDurationSec
            ),
            ReleaseChangePreview(
                label = "节奏风格",
                before = currentStyle.displayName,
                after = spec.style.displayName,
                changed = currentStyle != spec.style
            ),
            ReleaseChangePreview(
                label = "导出画幅",
                before = currentAspect.displayName,
                after = spec.aspect.displayName,
                changed = currentAspect != spec.aspect
            ),
            ReleaseChangePreview(
                label = "当前成片时长",
                before = beforeDurationLabel,
                after = "约 ${spec.targetDurationSec} 秒（以实际导出为准）",
                changed = true
            )
        )
        val toneHint = when (spec.tone) {
            ReleaseTone.LIVELY -> "节奏轻快高能"
            ReleaseTone.CALM -> "节奏舒缓沉浸"
            ReleaseTone.PRO -> "信息密度高、突出真实要点"
            ReleaseTone.NATURAL -> "节奏自然"
        }
        val instruction = buildString {
            append("按「${spec.style.displayName}」风格精剪，压到 ${spec.targetDurationSec} 秒")
            append("，$toneHint")
            append("，保留真实口播与字幕，不编造任何事实")
        }
        val draftName = "发布包·${spec.platform.displayName}·${spec.targetDurationSec}s".take(VERSION_NAME_MAX)
        val notes = buildList {
            add("确认后先把当前时间线保存为版本草稿「$draftName」，再应用变更；原时间线可在版本对比中一键回滚。")
            if (includedClipCount <= 0) add("当前时间线没有启用的片段，请先保留至少一段素材。")
            addAll(spec.defaultNotes)
            add("全流程端侧离线执行；不自动上传到任何平台，发布动作由你手动完成。")
            add("导出沿用既有隐私同意、事实核对门禁与发布前合规总检口径。")
        }
        return ReleasePackPlan(
            spec = spec,
            draftVersionName = draftName,
            changes = changes,
            steps = ReleaseStepKind.entries.toList(),
            editInstruction = instruction,
            notes = notes
        )
    }

    private fun formatSec(ms: Long): String {
        val totalSec = (ms + 500L) / 1000L
        return if (totalSec >= 60) "${totalSec / 60} 分 ${totalSec % 60} 秒" else "$totalSec 秒"
    }
}
