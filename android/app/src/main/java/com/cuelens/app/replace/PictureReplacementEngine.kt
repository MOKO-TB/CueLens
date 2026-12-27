package com.cuelens.app.replace

import com.cuelens.app.data.ClipEntity
import com.cuelens.app.edge.ManualRedactionCodec
import com.cuelens.app.model.ManualRedactionRegion
import com.cuelens.app.privacy.SensitiveRedactionRules
import com.cuelens.app.quote.QuotePictureEngine
import com.cuelens.app.quote.QuoteTimelineWindow

/**
 * 任务卡 07 · 「只换画面，保留原声」纯 Kotlin 规则 / 映射引擎（无 Android 依赖，可 JVM 单测）。
 *
 * 播放器（[com.cuelens.app.ui.components.VideoClipPreviewPlayer]）、导出器
 * （[com.cuelens.app.cloud.PictureReplacementExporter]）与发布前检查（[com.cuelens.app.prepublish.PrePublishCheckEngine]）
 * 都只通过 [resolveAll] 输出的 [ResolvedPictureReplacement] 获取同一份时间映射：
 * - 主片裁剪 / 移动 / 变速 / 拆分 / 撤销 / 重做后按最新片段列表重算，不缓存旧映射；
 * - 主片有效窗口不覆盖目标区间时，若同一源文件在时间线上被拆分为相邻引用（拆分），自动跟随到完整覆盖目标区间的另一半；
 * - 失效关联（主片被裁掉 / 跨拆分边界 / 补充片缺失 / 源范围被裁 / 源片太短 / 区间重叠）明确返回 INVALID 与中文原因，
 *   由界面提示「重选或移除」，导出与发布前检查统一拦截；
 * - 补充画面脱敏只读取补充片自己的 `manualRedactRegionsJson`（[ResolvedPictureReplacement.supplementRedactionRegions]），
 *   绝不套用主片遮罩；自动敏感信息未扫描 / 无有效帧时标记 [ResolvedPictureReplacement.redactionVerified] = false，
 *   由导出入口阻止危险导出并提示先扫描修复。
 */
object PictureReplacementEngine {

    fun newAssociationId(projectId: Long, mainClipId: Long, nowMs: Long): String =
        "replace-$projectId-$mainClipId-$nowMs"

    /** 源媒体有效窗口（与播放器 / 导出器 / 04 / 05 同口径）。 */
    fun effectiveWindow(clip: ClipEntity) = QuotePictureEngine.effectiveWindow(clip)

    /** 目标区间夹进主片当前有效窗口并保证至少 [PictureReplacementSemantics.MIN_TARGET_MS]；放不下返回 null。 */
    fun clampTargetRange(
        mainClip: ClipEntity,
        startMs: Long,
        endMs: Long,
        minTargetMs: Long = PictureReplacementSemantics.MIN_TARGET_MS
    ): Pair<Long, Long>? {
        val win = effectiveWindow(mainClip) ?: return null
        if (win.durationMs < minTargetMs) return null
        var s = startMs.coerceIn(win.startMs, win.endMs)
        var e = endMs.coerceIn(win.startMs, win.endMs)
        if (e < s) {
            val t = s
            s = e
            e = t
        }
        if (e - s < minTargetMs) {
            if (startMs != s || endMs != e) {
                e = (s + minTargetMs).coerceAtMost(win.endMs)
                if (e - s < minTargetMs) s = (e - minTargetMs).coerceAtLeast(win.startMs)
            }
            if (e - s < minTargetMs) {
                s = win.startMs
                e = (win.startMs + minTargetMs).coerceAtMost(win.endMs)
            }
        }
        return if (e - s >= minTargetMs) s to e else null
    }

    /**
     * 补充片源区间夹进补充片当前有效窗口并保证至少 [minMs]；放不下返回 null。
     * 注意：补充片的源范围不是「目标覆盖长度」——目标覆盖长度由主片当前速度决定，见 [validateDraft]。
     */
    fun clampSourceRange(
        supplementClip: ClipEntity,
        startMs: Long,
        endMs: Long,
        minMs: Long = 200L
    ): Pair<Long, Long>? {
        val win = effectiveWindow(supplementClip) ?: return null
        if (win.durationMs < minMs) return null
        var s = startMs.coerceIn(win.startMs, win.endMs)
        var e = endMs.coerceIn(win.startMs, win.endMs)
        if (e < s) {
            val t = s
            s = e
            e = t
        }
        if (e - s < minMs) {
            if (startMs != s || endMs != e) {
                e = (s + minMs).coerceAtMost(win.endMs)
                if (e - s < minMs) s = (e - minMs).coerceAtLeast(win.startMs)
            }
            if (e - s < minMs) {
                s = win.startMs
                e = (win.startMs + minMs).coerceAtMost(win.endMs)
            }
        }
        return if (e - s >= minMs) s to e else null
    }

    /** 把目标区间在主片当前速度下的成片时长（ms）。 */
    fun targetPlayDurationMs(mainClip: ClipEntity, targetStartMs: Long, targetEndMs: Long): Long {
        val win = effectiveWindow(mainClip) ?: return 0L
        val speed = QuotePictureEngine.timelineWindows(listOf(mainClip)).firstOrNull()?.speed
            ?: mainClip.speed.coerceIn(0.5f, 2.0f)
        val a = targetStartMs.coerceIn(win.startMs, win.endMs)
        val b = targetEndMs.coerceIn(a, win.endMs)
        val outStart = ((a - win.startMs) / speed).toLong().coerceAtLeast(0L)
        val outEnd = ((b - win.startMs) / speed).toLong().coerceAtLeast(outStart)
        return (outEnd - outStart).coerceAtLeast(0L)
    }

    /**
     * 源片太短时的建议目标区间：把目标时段缩短为「从目标起点起、补充片所选源范围能覆盖的主片源长度」。
     * 例：主片 1×、补充片源范围 1.0s、目标 [3.0, 5.0) → 建议 [3.0, 4.0)。放不下返回 null。
     */
    fun suggestShortenedTarget(
        mainClip: ClipEntity,
        targetStartMs: Long,
        targetEndMs: Long,
        supplementSourceMs: Long
    ): Pair<Long, Long>? {
        if (supplementSourceMs <= 0L) return null
        val win = effectiveWindow(mainClip) ?: return null
        val speed = mainClip.speed.coerceIn(0.5f, 2.0f)
        val s = targetStartMs.coerceIn(win.startMs, win.endMs)
        val maxSpanSource = (supplementSourceMs * speed.toDouble()).toLong()
        val e = (s + maxSpanSource).coerceAtMost(targetEndMs.coerceAtMost(win.endMs))
        if (e - s < PictureReplacementSemantics.MIN_TARGET_MS) return null
        return s to e
    }

    /** 试放页 / 草稿提交前的完整校验（不写库）；[existing] 为同项目已有换画面关联。 */
    fun validateDraft(
        draft: PictureReplacementDraft,
        clips: List<ClipEntity>,
        existing: List<PictureReplacementAssociation> = emptyList(),
        fileExists: (String) -> Boolean = { true },
        sensitiveRedactionEnabled: Boolean = true
    ): PictureReplacementValidation {
        val issues = mutableListOf<ReplacementIssue>()
        val mainClip = clips.firstOrNull { it.id == draft.mainClipId && it.projectId == draft.projectId }
        val suppClip = clips.firstOrNull { it.id == draft.supplementClipId && it.projectId == draft.projectId }
        if (mainClip == null) {
            issues += ReplacementIssue(ReplacementIssueCode.MAIN_CLIP_MISSING, "主片不存在或不属于当前工程，请移除后重选。")
            return PictureReplacementValidation(false, issues)
        }
        if (!mainClip.includeInEdit) {
            issues += ReplacementIssue(ReplacementIssueCode.MAIN_CLIP_NOT_INCLUDED, "主片未在时间线上启用；请先启用主片，或改用已入剪片段。")
        }
        if (!fileExists(mainClip.filePath)) {
            issues += ReplacementIssue(ReplacementIssueCode.MAIN_FILE_MISSING, "主片源文件缺失或为空，无法换画面；请恢复文件。")
        }
        val win = effectiveWindow(mainClip)
        if (win == null || win.durationMs <= 0L) {
            issues += ReplacementIssue(ReplacementIssueCode.TARGET_OUTSIDE_CLIP, "主片没有可用的有效画面范围。")
            return PictureReplacementValidation(false, issues)
        }
        val mainSpeed = mainClip.speed.coerceIn(0.5f, 2.0f)
        val targetOk = draft.targetStartMs >= win.startMs && draft.targetEndMs <= win.endMs &&
            draft.targetEndMs > draft.targetStartMs
        val targetOutStart = ((draft.targetStartMs.coerceIn(win.startMs, win.endMs) - win.startMs) / mainSpeed).toLong().coerceAtLeast(0L)
        val targetOutEnd = ((draft.targetEndMs.coerceIn(win.startMs, win.endMs) - win.startMs) / mainSpeed).toLong().coerceAtLeast(targetOutStart)
        val targetPlayMs = (targetOutEnd - targetOutStart).coerceAtLeast(0L)
        if (!targetOk) {
            val hint = "主片当前有效范围为 ${fmt(win.startMs)}–${fmt(win.endMs)}"
            issues += ReplacementIssue(ReplacementIssueCode.TARGET_OUTSIDE_CLIP, "目标时段超出主片有效范围（$hint）；请重新选择目标时段。")
        } else {
            if (draft.targetEndMs - draft.targetStartMs < PictureReplacementSemantics.MIN_TARGET_MS) {
                issues += ReplacementIssue(ReplacementIssueCode.TARGET_TOO_SHORT, "目标时段至少 0.5 秒，请拉长覆盖或改选区间。")
            }
            if (targetPlayMs < PictureReplacementSemantics.MIN_PLAY_MS) {
                issues += ReplacementIssue(ReplacementIssueCode.TARGET_TOO_SHORT, "目标时段在主片当前速度下不足 0.3 秒，请拉长覆盖或降低目标区间。")
            }
        }

        if (suppClip == null) {
            issues += ReplacementIssue(ReplacementIssueCode.SUPPLEMENT_MISSING, "补充画面素材不存在，请重选或移除。")
            return PictureReplacementValidation(false, issues, targetPlayMs, win.durationMs, targetOutStart, targetOutEnd)
        }
        if (suppClip.id == mainClip.id || (mainClip.filePath.isNotBlank() && suppClip.filePath == mainClip.filePath)) {
            issues += ReplacementIssue(ReplacementIssueCode.SUPPLEMENT_SAME_SOURCE, "补充画面不能与主片来自同一素材；请改选另一段画面。")
        }
        if (!fileExists(suppClip.filePath)) {
            issues += ReplacementIssue(ReplacementIssueCode.SUPPLEMENT_FILE_MISSING, "补充画面源文件缺失或为空，请重选或移除。")
        }
        val sWin = effectiveWindow(suppClip)
        val sourceOk = sWin != null && draft.sourceStartMs >= sWin.startMs && draft.sourceEndMs <= sWin.endMs &&
            draft.sourceEndMs > draft.sourceStartMs
        var effectiveSrcStart = draft.sourceStartMs.coerceAtLeast(0L)
        var effectiveSrcEnd = draft.sourceEndMs.coerceAtLeast(effectiveSrcStart)
        if (!sourceOk) {
            val hint = if (sWin != null) "补充片当前可用范围为 ${fmt(sWin.startMs)}–${fmt(sWin.endMs)}" else "补充片没有可用画面"
            issues += ReplacementIssue(ReplacementIssueCode.SUPPLEMENT_RANGE_INVALID, "补充片源范围超出当前可用范围（$hint）；请重新选择源范围或改选补充片。")
            effectiveSrcStart = sWin?.startMs ?: 0L
            effectiveSrcEnd = effectiveSrcStart
        } else {
            val selectedSrcMs = draft.sourceEndMs - draft.sourceStartMs
            val needPlayMs = targetPlayMs.coerceAtLeast(0L)
            if (selectedSrcMs < needPlayMs) {
                effectiveSrcEnd = draft.sourceEndMs
                issues += ReplacementIssue(
                    ReplacementIssueCode.SUPPLEMENT_TOO_SHORT,
                    "源片太短：目标时段需要 ${fmt(needPlayMs)} 画面，补充片所选范围仅 ${fmt(selectedSrcMs)}；请先缩短覆盖或改选补充片 / 拉长源范围。"
                )
            } else {
                effectiveSrcEnd = draft.sourceStartMs + needPlayMs
            }
        }

        // 同一主片（或同一源文件的拆分引用）内只允许互不重叠的目标区间
        if (targetOk) {
            val mainSourcePath = mainClip.filePath
            val conflicts = existing.filter { other ->
                other.projectId == draft.projectId &&
                    other.associationId != draft.excludeAssociationId &&
                    other.associationId != draft.existingAssociationId &&
                    other.targetStartMs < draft.targetEndMs && draft.targetStartMs < other.targetEndMs &&
                    (other.mainClipId == mainClip.id || isSameMainSource(other.mainClipId, mainSourcePath, clips))
            }
            if (conflicts.isNotEmpty()) {
                val c = conflicts.first()
                issues += ReplacementIssue(
                    ReplacementIssueCode.TARGET_OVERLAP,
                    "目标时段与已有换画面（${fmt(c.targetStartMs)}–${fmt(c.targetEndMs)}）重叠：首版同一主片内只允许互不重叠的区间，请调整目标时段或先移除已有换画面。"
                )
            }
        }

        return PictureReplacementValidation(
            valid = issues.isEmpty(),
            issues = issues,
            targetPlayMs = targetPlayMs,
            mainPlayMs = win.durationMs,
            targetOutputStartMs = targetOutStart,
            targetOutputEndMs = targetOutEnd,
            effectiveSourceStartMs = effectiveSrcStart,
            effectiveSourceEndMs = effectiveSrcEnd
        )
    }

    private fun isSameMainSource(clipId: Long, filePath: String, clips: List<ClipEntity>): Boolean {
        if (filePath.isBlank()) return false
        return clips.any { it.id == clipId && it.filePath == filePath }
    }

    /** 通过校验的草稿 → 关联记录（保留创建时间；编辑既有记录时沿用其 id 与 createdAt）。 */
    fun associationFromDraft(
        draft: PictureReplacementDraft,
        nowMs: Long = System.currentTimeMillis(),
        existingById: Map<String, PictureReplacementAssociation> = emptyMap()
    ): PictureReplacementAssociation {
        val old = draft.existingAssociationId?.let { existingById[it] }
        return PictureReplacementAssociation(
            associationId = old?.associationId ?: draft.existingAssociationId
                ?: newAssociationId(draft.projectId, draft.mainClipId, nowMs),
            projectId = draft.projectId,
            mainClipId = draft.mainClipId,
            targetStartMs = draft.targetStartMs,
            targetEndMs = draft.targetEndMs,
            supplementClipId = draft.supplementClipId,
            sourceStartMs = draft.sourceStartMs,
            sourceEndMs = draft.sourceEndMs,
            fitMode = draft.fitMode,
            version = PictureReplacementSemantics.VERSION,
            createdAtMs = old?.createdAtMs ?: nowMs,
            updatedAtMs = nowMs
        )
    }

    /**
     * 解析某工程的全部换画面关联（播放器 / 导出器 / 发布前检查共用）。
     *
     * @param fileExists 媒体可读性检测；JVM 单测可注入固定值
     */
    fun resolveAll(
        projectId: Long,
        clips: List<ClipEntity>,
        associations: List<PictureReplacementAssociation>,
        fileExists: (String) -> Boolean = { true },
        sensitiveRedactionEnabled: Boolean = true
    ): List<ResolvedPictureReplacement> {
        val mine = associations.filter { it.projectId == projectId }
        if (mine.isEmpty()) return emptyList()
        val windows = QuotePictureEngine.timelineWindows(clips)
        val windowsByClipId = windows.associateBy { it.clip.id }
        val initial = mine.map { assoc ->
            resolveOne(projectId, clips, windowsByClipId, assoc, fileExists, sensitiveRedactionEnabled)
        }

        // 同一主片（含拆分后的同源引用）目标区间重叠：双方都标为冲突失效，交给界面重选 / 移除。
        val overlapPairs = mutableListOf<Pair<Int, Int>>()
        for (i in initial.indices) {
            val a = initial[i]
            val m = a.mainClip ?: continue
            if (a.association.targetEndMs <= a.association.targetStartMs) continue
            for (j in i + 1 until initial.size) {
                val b = initial[j]
                val n = b.mainClip ?: continue
                val sameMain = a.association.mainClipId == b.association.mainClipId ||
                    (m.filePath.isNotBlank() && m.filePath == n.filePath)
                if (!sameMain) continue
                if (a.association.targetStartMs < b.association.targetEndMs &&
                    b.association.targetStartMs < a.association.targetEndMs
                ) {
                    overlapPairs += i to j
                }
            }
        }
        if (overlapPairs.isEmpty()) return initial
        val extraIssues = mutableMapOf<Int, MutableList<ReplacementIssue>>()
        overlapPairs.forEach { (i, j) ->
            val a = initial[i].association
            val b = initial[j].association
            extraIssues.getOrPut(i) { mutableListOf() }
                .add(ReplacementIssue(ReplacementIssueCode.TARGET_OVERLAP, "与另一条换画面（${fmt(b.targetStartMs)}–${fmt(b.targetEndMs)}）目标时段重叠：首版同一主片内只允许互不重叠的区间，请重选或移除其中一条。"))
            extraIssues.getOrPut(j) { mutableListOf() }
                .add(ReplacementIssue(ReplacementIssueCode.TARGET_OVERLAP, "与另一条换画面（${fmt(a.targetStartMs)}–${fmt(a.targetEndMs)}）目标时段重叠：首版同一主片内只允许互不重叠的区间，请重选或移除其中一条。"))
        }
        return initial.mapIndexed { idx, r ->
            val extra = extraIssues[idx] ?: return@mapIndexed r
            r.copy(
                status = ReplacementStatus.INVALID,
                issues = (r.issues + extra).distinctBy { it.code },
                redactionVerified = r.redactionVerified
            )
        }
    }

    private fun resolveOne(
        projectId: Long,
        clips: List<ClipEntity>,
        windowsByClipId: Map<Long, QuoteTimelineWindow>,
        assoc: PictureReplacementAssociation,
        fileExists: (String) -> Boolean,
        sensitiveRedactionEnabled: Boolean
    ): ResolvedPictureReplacement {
        val issues = mutableListOf<ReplacementIssue>()
        val originalMain = clips.firstOrNull { it.id == assoc.mainClipId && it.projectId == projectId }
        val supp = clips.firstOrNull { it.id == assoc.supplementClipId && it.projectId == projectId }
        if (originalMain == null) {
            return ResolvedPictureReplacement(
                association = assoc,
                status = ReplacementStatus.INVALID,
                issues = listOf(ReplacementIssue(ReplacementIssueCode.MAIN_CLIP_MISSING, "主片已不存在；该换画面已失效，请移除关联或从原话重新选择。")),
                supplementClip = supp,
                targetStartMs = assoc.targetStartMs,
                targetEndMs = assoc.targetEndMs,
                redactionVerified = redactionVerified(supp, sensitiveRedactionEnabled)
            )
        }
        if (!fileExists(originalMain.filePath)) {
            issues += ReplacementIssue(ReplacementIssueCode.MAIN_FILE_MISSING, "主片源文件缺失或为空；该换画面已失效，请恢复文件或移除关联。")
        }

        // 目标区间必须完整落在某个主片引用（原主片，或拆分后同源的另一半）的有效范围内
        var main = originalMain.takeIf { mainFullyCovers(it, assoc.targetStartMs, assoc.targetEndMs) }
        var followedSplit = false
        if (main == null) {
            val sibling = clips
                .filter { it.projectId == projectId && it.includeInEdit && it.id != originalMain.id && it.id != assoc.supplementClipId && it.filePath == originalMain.filePath }
                .filter { mainFullyCovers(it, assoc.targetStartMs, assoc.targetEndMs) }
                .sortedWith(compareBy({ it.timelineOrder }, { it.id }))
                .firstOrNull()
            if (sibling != null) {
                main = sibling
                followedSplit = true
            }
        }
        if (main == null) {
            val win = effectiveWindow(originalMain)
            val hint = if (win != null) "主片当前有效范围为 ${fmt(win.startMs)}–${fmt(win.endMs)}" else "主片无有效范围"
            val splitBoundary = clips.any { it.projectId == projectId && it.id != originalMain.id && it.id != assoc.supplementClipId && it.filePath == originalMain.filePath }
            val message = if (splitBoundary) {
                "主片拆分 / 裁剪后，目标时段 ${fmt(assoc.targetStartMs)}–${fmt(assoc.targetEndMs)} 跨过拆分边界或已不在任一主片引用内（$hint）；请重选目标或移除关联。"
            } else {
                "主片裁剪后目标时段 ${fmt(assoc.targetStartMs)}–${fmt(assoc.targetEndMs)} 已超出主片有效范围（$hint）；请重选目标或移除关联。"
            }
            issues += ReplacementIssue(ReplacementIssueCode.TARGET_OUTSIDE_CLIP, message)
            main = originalMain
        }
        val chosenMain = main
        if (!chosenMain.includeInEdit) {
            issues += ReplacementIssue(ReplacementIssueCode.MAIN_CLIP_NOT_INCLUDED, "主片未在时间线上启用；请先启用主片，或移除该换画面。")
        }
        val win = effectiveWindow(chosenMain)
        val timelineWin = windowsByClipId[chosenMain.id]
        if (win == null || timelineWin == null) {
            if (issues.none { it.code == ReplacementIssueCode.MAIN_CLIP_NOT_INCLUDED }) {
                issues += ReplacementIssue(ReplacementIssueCode.MAIN_CLIP_NOT_INCLUDED, "主片未在时间线上启用；请先启用主片，或移除该换画面。")
            }
            return ResolvedPictureReplacement(
                association = assoc,
                status = ReplacementStatus.INVALID,
                issues = issues.distinctBy { it.code },
                mainClip = chosenMain,
                supplementClip = supp,
                targetStartMs = assoc.targetStartMs,
                targetEndMs = assoc.targetEndMs,
                followedSplit = followedSplit,
                redactionVerified = redactionVerified(supp, sensitiveRedactionEnabled)
            )
        }

        val speed = timelineWin.speed
        val localStart = ((assoc.targetStartMs - win.startMs).coerceAtLeast(0L) / speed).toLong().coerceAtLeast(0L)
        val localEndRaw = ((assoc.targetEndMs - win.startMs).coerceAtLeast(0L) / speed).toLong().coerceAtLeast(localStart)
        val localEnd = localEndRaw.coerceAtMost(timelineWin.globalEndMs - timelineWin.globalStartMs)
        val targetPlay = (localEnd - localStart).coerceAtLeast(0L)
        if (targetPlay <= 0L && issues.none { it.code == ReplacementIssueCode.TARGET_OUTSIDE_CLIP }) {
            issues += ReplacementIssue(ReplacementIssueCode.TARGET_TOO_SHORT, "目标时段在主片当前速度下不足 0.3 秒，请重选目标或移除关联。")
        }
        if (assoc.targetEndMs - assoc.targetStartMs < PictureReplacementSemantics.MIN_TARGET_MS) {
            issues += ReplacementIssue(ReplacementIssueCode.TARGET_TOO_SHORT, "目标时段至少 0.5 秒，请重选目标或移除关联。")
        }

        if (supp == null) {
            issues += ReplacementIssue(ReplacementIssueCode.SUPPLEMENT_MISSING, "补充画面素材已不存在；该换画面已失效，请重选补充片或移除关联。")
        } else {
            if (supp.id == chosenMain.id || (chosenMain.filePath.isNotBlank() && supp.filePath == chosenMain.filePath)) {
                issues += ReplacementIssue(ReplacementIssueCode.SUPPLEMENT_SAME_SOURCE, "补充画面与主片来自同一素材，请改选另一段画面或移除关联。")
            }
            if (!fileExists(supp.filePath)) {
                issues += ReplacementIssue(ReplacementIssueCode.SUPPLEMENT_FILE_MISSING, "补充画面源文件缺失或为空，请恢复文件、重选补充片或移除关联。")
            }
            val sWin = effectiveWindow(supp)
            val inWindow = sWin != null && assoc.sourceStartMs >= sWin.startMs && assoc.sourceEndMs <= sWin.endMs &&
                assoc.sourceEndMs > assoc.sourceStartMs
            if (!inWindow) {
                val hint = if (sWin != null) "补充片当前可用范围为 ${fmt(sWin.startMs)}–${fmt(sWin.endMs)}" else "补充片无可用画面"
                issues += ReplacementIssue(ReplacementIssueCode.SUPPLEMENT_RANGE_INVALID, "补充片源范围 ${fmt(assoc.sourceStartMs)}–${fmt(assoc.sourceEndMs)} 已被裁剪或越界（$hint）；请重选源范围或移除关联。")
            } else if (assoc.sourceEndMs - assoc.sourceStartMs < targetPlay) {
                issues += ReplacementIssue(
                    ReplacementIssueCode.SUPPLEMENT_TOO_SHORT,
                    "源片太短：目标时段需要 ${fmt(targetPlay)} 画面，补充片所选范围仅 ${fmt(assoc.sourceEndMs - assoc.sourceStartMs)}；请缩短覆盖、重选补充片或移除关联。"
                )
            }
        }

        val effectiveSrcStart = assoc.sourceStartMs.coerceAtLeast(0L)
        val effectiveSrcEnd = if (targetPlay > 0L) (effectiveSrcStart + targetPlay).coerceAtMost(assoc.sourceEndMs.coerceAtLeast(effectiveSrcStart)) else effectiveSrcStart
        val supplementRedactions = ManualRedactionCodec.decode(supp?.manualRedactRegionsJson)
        val verified = redactionVerified(supp, sensitiveRedactionEnabled)
        // 补充素材不存在 / 源文件缺失时无法原地扫描：只报缺失原因（重选 / 移除），不再追加指向「扫描该素材」的脱敏问题。
        val supplementUnscannable = supp == null || !fileExists(supp.filePath)
        if (!verified && !supplementUnscannable) {
            val suppScan = SensitiveRedactionRules.decodeScanInfo(supp?.sensitiveScanJson)
            val suppNoFrame = suppScan != null && suppScan.isScanned && (suppScan.noFrame || suppScan.sampledFrames <= 0)
            val message = if (suppNoFrame) {
                "补充画面上次扫描未抽到有效画面帧（文件损坏或格式不支持），不能保证其自带脱敏完整；已阻止本次导出。" +
                    "请在换画面状态卡点「查看素材」核对，若已恢复 / 更换源文件可重新扫描，或重选 / 移除该换画面后再导出。"
            } else {
                "补充画面尚未完成敏感信息扫描（或无有效画面帧），无法保证其自带脱敏完整；已阻止本次导出。" +
                    "请在剪辑台换画面状态卡点「扫描该素材」原地扫描并人工核对，或移除该换画面后再导出。"
            }
            issues += ReplacementIssue(ReplacementIssueCode.REDACTION_NOT_VERIFIED, message)
        }
        val distinctIssues = issues.distinctBy { it.code }
        // 脱敏未确认与「映射失效」分开：仅脱敏待补时仍可预览（显示补充画面 + 自身脱敏框并提示待补扫描），
        // 但 redactionVerified=false → 导出入口与发布前检查一律拦截；其余失效原因才使映射整体失效。
        val mappingInvalid = distinctIssues.any { it.code != ReplacementIssueCode.REDACTION_NOT_VERIFIED }
        return ResolvedPictureReplacement(
            association = assoc,
            status = if (mappingInvalid) ReplacementStatus.INVALID else ReplacementStatus.VALID,
            issues = distinctIssues,
            mainClip = chosenMain,
            supplementClip = supp,
            targetStartMs = assoc.targetStartMs,
            targetEndMs = assoc.targetEndMs,
            targetPlayMs = targetPlay,
            targetOutputStartMs = localStart,
            targetOutputEndMs = localEnd,
            mainGlobalStartMs = timelineWin.globalStartMs,
            mainGlobalEndMs = timelineWin.globalEndMs,
            mainSpeed = speed,
            globalOutputStartMs = timelineWin.globalStartMs + localStart,
            globalOutputEndMs = timelineWin.globalStartMs + localEnd,
            effectiveSourceStartMs = effectiveSrcStart,
            effectiveSourceEndMs = effectiveSrcEnd,
            followedSplit = followedSplit,
            supplementRedactionRegions = supplementRedactions,
            redactionVerified = verified,
            supplementFitMode = assoc.fitMode
        )
    }

    private fun mainFullyCovers(clip: ClipEntity, startMs: Long, endMs: Long): Boolean {
        val win = effectiveWindow(clip) ?: return false
        return startMs >= win.startMs && endMs <= win.endMs && endMs > startMs
    }

    /**
     * 脱敏可保证条件：开启敏感信息自动脱敏时，补充片必须已有「扫描成功且抽到有效帧」的记录；
     * 关闭自动脱敏时按既有策略仅应用补充片自身的手动 / 模板框（与主片既有行为一致）。
     */
    fun redactionVerified(supplementClip: ClipEntity?, sensitiveRedactionEnabled: Boolean): Boolean {
        if (supplementClip == null) return false
        if (!sensitiveRedactionEnabled) return true
        val info = SensitiveRedactionRules.decodeScanInfo(supplementClip.sensitiveScanJson) ?: return false
        return info.isScanned && !info.noFrame && info.sampledFrames > 0
    }

    /** 补充画面实际渲染用的脱敏框（补充片自身；按敏感信息总开关过滤自动框）。 */
    fun supplementRenderRegions(
        resolved: ResolvedPictureReplacement,
        sensitiveRedactionEnabled: Boolean
    ): List<ManualRedactionRegion> = SensitiveRedactionRules.regionsForRender(
        resolved.supplementRedactionRegions,
        autoSensitiveEnabled = sensitiveRedactionEnabled
    )

    /** 某全局成片时刻是否处于有效换画面区间；命中返回该映射（预览播放器 / 导出器 / 检查共用）。 */
    fun activeAtGlobalMs(
        resolved: List<ResolvedPictureReplacement>,
        globalMs: Long,
        includeRedactionBlocked: Boolean = true
    ): ResolvedPictureReplacement? {
        return resolved.firstOrNull { r ->
            r.status == ReplacementStatus.VALID &&
                (includeRedactionBlocked || r.redactionVerified) &&
                globalMs >= r.globalOutputStartMs && globalMs < r.globalOutputEndMs
        }
    }

    /** 需要阻止导出的问题汇总（失效关联 + 脱敏无法保证）。返回空列表表示可安全导出。 */
    fun exportBlockingIssues(resolved: List<ResolvedPictureReplacement>): List<String> {
        if (resolved.isEmpty()) return emptyList()
        val out = mutableListOf<String>()
        resolved.forEach { r ->
            r.issues.forEach { issue ->
                val prefix = if (r.mainClip != null) "片段「${r.mainClip.selectionReason.ifBlank { "主片段 #${r.mainClip.id}" }}」换画面：" else "换画面："
                out += prefix + issue.message
            }
        }
        return out
    }

    /** 当前关联的整体摘要（界面 / 发布前检查 / 证据共用）。 */
    fun summaryLine(r: ResolvedPictureReplacement): String {
        val main = r.mainClip
        val supp = r.supplementClip
        val statusLabel = when {
            r.status != ReplacementStatus.VALID -> "已失效"
            !r.redactionVerified -> "待补脱敏扫描"
            else -> "生效中"
        }
        val fit = r.supplementFitMode.label
        return buildString {
            append("换画面[$statusLabel] ")
            append(if (main != null) "主片#${main.id}" else "主片#${r.association.mainClipId}")
            append(" 源 ${fmt(r.targetStartMs)}–${fmt(r.targetEndMs)}")
            append(" → 成片 ${fmt(r.globalOutputStartMs)}–${fmt(r.globalOutputEndMs)}")
            append("（${fmt(r.targetPlayMs)} 秒画面）")
            append("；补充片#${r.supplementClipId}").append(if (supp == null) "（缺失）" else " 源 ${fmt(r.effectiveSourceStartMs)}–${fmt(r.effectiveSourceEndMs)}（静音）")
            append("；画幅：$fit")
            if (r.followedSplit) append("；已跟随拆分后的主片引用")
        }
    }

    fun fmt(ms: Long): String = QuotePictureEngine.formatSourceMs(ms.coerceAtLeast(0L))
}
