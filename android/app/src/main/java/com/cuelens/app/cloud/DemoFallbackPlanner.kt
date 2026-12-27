package com.cuelens.app.cloud

import com.cuelens.app.data.ClipEntity
import com.cuelens.app.replace.PictureFitMode
import com.cuelens.app.replace.PictureReplacementDraft
import com.cuelens.app.replace.PictureReplacementEngine

/**
 * R18 · 演示「拒绝相机权限时用已有示例完成替换」的纯逻辑规划：
 * 把带主线原句的口述片段作为主片（保留原声 / 字幕 / 成片时长），
 * 把带候选标签的「窗边自习桌中景」作为补充画面（静音），生成一份「只换画面，保留原声」草稿。
 *
 * 只规划草稿，不写库；保存前仍由现有 [PictureReplacementEngine.validateDraft] 与脱敏扫描门禁校验。
 */
object DemoFallbackPlanner {
    data class Plan(
        val mainClipId: Long,
        val supplementClipId: Long,
        val targetStartMs: Long,
        val targetEndMs: Long,
        val sourceStartMs: Long,
        val sourceEndMs: Long
    )

    fun plan(clips: List<ClipEntity>): Plan? {
        val main = clips.firstOrNull { DemoProjectFactory.isDemoQuoteClip(it) && it.includeInEdit } ?: return null
        val supplement = clips.firstOrNull {
            it.id != main.id && it.includeInEdit && DemoProjectFactory.isDemoPictureCandidate(it)
        } ?: return null
        val mainWindow = PictureReplacementEngine.effectiveWindow(main) ?: return null
        val supplementWindow = PictureReplacementEngine.effectiveWindow(supplement) ?: return null
        val targetPlayMs = (mainWindow.durationMs / main.speed.coerceIn(0.5f, 2.0f)).toLong()
        if (targetPlayMs <= 0L) return null
        val sourceEnd = minOf(supplementWindow.endMs, supplementWindow.startMs + targetPlayMs)
        if (sourceEnd - supplementWindow.startMs < targetPlayMs) return null
        return Plan(
            mainClipId = main.id,
            supplementClipId = supplement.id,
            targetStartMs = mainWindow.startMs,
            targetEndMs = mainWindow.endMs,
            sourceStartMs = supplementWindow.startMs,
            sourceEndMs = sourceEnd
        )
    }

    fun draft(projectId: Long, clips: List<ClipEntity>): PictureReplacementDraft? {
        val p = plan(clips) ?: return null
        return PictureReplacementDraft(
            projectId = projectId,
            mainClipId = p.mainClipId,
            targetStartMs = p.targetStartMs,
            targetEndMs = p.targetEndMs,
            supplementClipId = p.supplementClipId,
            sourceStartMs = p.sourceStartMs,
            sourceEndMs = p.sourceEndMs,
            fitMode = PictureFitMode.FIT
        )
    }
}
