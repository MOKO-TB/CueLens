package com.cuelens.app.prepublish

import com.cuelens.app.compare.VersionCompareLogic
import com.cuelens.app.data.ClipEntity
import com.cuelens.app.edge.ChapterCodec
import com.cuelens.app.edge.ManualRedactionCodec
import com.cuelens.app.fact.FactConflictEngine
import com.cuelens.app.fact.FactConflictState
import com.cuelens.app.model.BgmTrack
import com.cuelens.app.model.ExportAspectRatio
import com.cuelens.app.model.RedactionSource
import com.cuelens.app.model.SharingScope
import com.cuelens.app.transparency.AiTransparencyBuilder

/**
 * 「发布前合规总检」纯 Kotlin 规则引擎（无 Android 依赖，可 JVM 单测）。
 *
 * 口径说明（与既有链路保持一致，不新增门禁）：
 * - 事实核对：沿用 [FactConflictEngine.needsReview]（待裁决冲突恒需处理；无法判断不阻塞导出也不计为已核对）；
 * - AI 改编：沿用 [AiTransparencyBuilder.clipAdaptations] 的片段级改编判定；
 * - 脱敏：手动 / 模板 / 敏感自动框沿用 [ManualRedactionCodec] 解码；敏感自动框受总开关控制（与预览 / 导出同一规则）；
 * - 成片时长：沿用 [VersionCompareLogic.clipPlayDurationMs]（与保存版本 / 分享长图同一公式）；
 * - 字幕时间轴：字幕 cue 以原片时间为口径（与 VideoEditAgent Look 自检一致）；
 * - 平台预设：仅作软性提示，任何平台项都不会给出“不通过”以外的阻断语义，也不改变导出流程。
 */
object PrePublishCheckEngine {

    const val RULE_FACTS = "facts"
    const val RULE_CROSS_CLIP = "cross_clip"
    const val RULE_AI = "ai_declaration"
    const val RULE_REDACTION = "redaction"
    const val RULE_DEMO = "demo"
    const val RULE_SUBTITLE = "subtitle"
    const val RULE_TIMELINE = "timeline"
    const val RULE_PICTURE_REPLACEMENT = "picture_replacement"
    const val RULE_RIGHTS = "rights_source"
    const val RULE_RECEIPT = "receipt"
    const val RULE_PLATFORM = "platform"
    const val RULE_MEANING = "meaning"

    private const val NO_ADAPTATION = "无改编（保留原片）"

    fun evaluate(input: PrePublishCheckInput): PrePublishCheckReport {
        val project = input.project
        val scope = SharingScope.fromNameSafe(project?.sharingScope)
        val included = input.clips.filter { it.includeInEdit }
            .sortedWith(compareBy({ it.timelineOrder }, { it.id }))
        val totalMs = included.sumOf { VersionCompareLogic.clipPlayDurationMs(it) }

        val items = listOf(
            checkFacts(input, scope),
            checkCrossClip(input),
            checkAiDeclaration(input, scope, included),
            checkRedaction(input, scope, included),
            checkDemo(project, scope),
            checkSubtitles(input, included),
            checkTimeline(input, included, totalMs),
            checkPictureReplacement(input, included),
            checkRightsSource(input, project, included),
            checkReceipt(input),
            checkPlatform(input, project, included, totalMs),
            checkMeaning(input)
        )

        return PrePublishCheckReport(
            projectTitle = project?.title?.trim().orEmpty().ifEmpty { "未命名随拍" },
            isDemoData = project?.isDemoData == true,
            sharingScope = scope,
            platform = input.platform,
            generatedAtMs = input.generatedAtMs,
            items = items,
            totalDurationMs = totalMs,
            includedClipCount = included.size
        )
    }

    // ---------------------------------------------------------------------
    // 1) 未核对事实与待裁决冲突
    // ---------------------------------------------------------------------

    private fun checkFacts(input: PrePublishCheckInput, scope: SharingScope): PrePublishCheckItem {
        val facts = input.facts
        if (facts.isEmpty()) {
            return PrePublishCheckItem(
                id = RULE_FACTS,
                title = "事实核对与冲突裁决",
                status = PrePublishStatus.PASS,
                reason = "暂无事实核对项（发布文案将启用零编造纯画面描述模式）。"
            )
        }
        val states = facts.map { FactConflictState.fromNameSafe(it.conflictState) }
        val pendingCount = states.count { it == FactConflictState.PENDING }
        val undeterminedCount = states.count { it == FactConflictState.UNDETERMINED }
        val needsReviewCount = facts.zip(states).count { (f, s) -> FactConflictEngine.needsReview(f.verified, s) }
        val plainUnverifiedCount = (needsReviewCount - pendingCount).coerceAtLeast(0)
        val verifiedCount = facts.zip(states).count { (f, s) -> FactConflictEngine.isEffectivelyVerified(f.verified, s) }

        val details = buildList {
            add("已核对 $verifiedCount / ${facts.size} 项（无法判断不计为已核对）。")
            if (undeterminedCount > 0) {
                add("$undeterminedCount 项已裁决为「无法判断」：不阻塞导出，也不会写入发布文案与分享回顾。")
            }
            if (scope.requireFactGate && needsReviewCount > 0) {
                add("公开发布沿用既有事实门禁：导出前需确认或回去核对（本报告不改变该门禁）。")
            }
        }
        val firstTarget = facts.firstOrNull {
            FactConflictEngine.needsReview(it.verified, FactConflictState.fromNameSafe(it.conflictState))
        }

        return when {
            pendingCount > 0 && scope.requireFactGate -> PrePublishCheckItem(
                id = RULE_FACTS,
                title = "事实核对与冲突裁决",
                status = PrePublishStatus.FAIL,
                reason = "$pendingCount 项口述与画面冲突待裁决：公开发布门禁会持续拦截，请先回看原片并裁决。",
                details = details + if (plainUnverifiedCount > 0) listOf("另有 $plainUnverifiedCount 项普通待核对事实。") else emptyList(),
                action = PrePublishAction.FACT_CHECK,
                actionClipId = firstTarget?.sourceClipId
            )
            pendingCount > 0 -> PrePublishCheckItem(
                id = RULE_FACTS,
                title = "事实核对与冲突裁决",
                status = PrePublishStatus.WARN,
                reason = "$pendingCount 项口述与画面冲突待裁决（当前分享范围不强制拦截，仍建议先裁决）。",
                details = details,
                action = PrePublishAction.FACT_CHECK,
                actionClipId = firstTarget?.sourceClipId
            )
            plainUnverifiedCount > 0 -> PrePublishCheckItem(
                id = RULE_FACTS,
                title = "事实核对与冲突裁决",
                status = PrePublishStatus.WARN,
                reason = "$plainUnverifiedCount 项事实尚未核对：未核对项不会写入发布文案；公开发布导出前会要求确认。",
                details = details,
                action = PrePublishAction.FACT_CHECK,
                actionClipId = firstTarget?.sourceClipId
            )
            else -> PrePublishCheckItem(
                id = RULE_FACTS,
                title = "事实核对与冲突裁决",
                status = PrePublishStatus.PASS,
                reason = "全部事实已核对或已裁决（已核对 $verifiedCount / ${facts.size} 项）。",
                details = details
            )
        }
    }

    // ---------------------------------------------------------------------
    // 2) 跨片段一致性（事实账本：未裁决的跨片段疑似不一致，确定性规则比对）
    // ---------------------------------------------------------------------

    private fun checkCrossClip(input: PrePublishCheckInput): PrePublishCheckItem {
        if (input.crossClipConflicts.isNotEmpty()) {
            return PrePublishCheckItem(
                id = RULE_CROSS_CLIP,
                title = "跨片段一致性",
                status = PrePublishStatus.WARN,
                reason = "发现 ${input.crossClipConflicts.size} 项跨片段疑似不一致（待确认）：请在事实账本中回看双方原文并裁决" +
                    "（采信值 / 无法判断）；公开/发布导出会将其计入待核对。",
                details = input.crossClipConflicts,
                action = PrePublishAction.FACT_CHECK
            )
        }
        return PrePublishCheckItem(
            id = RULE_CROSS_CLIP,
            title = "跨片段一致性",
            status = PrePublishStatus.PASS,
            reason = "无待确认的跨片段不一致（事实账本对价格 / 店名 / 地点做确定性规则比对，不做语义纠错）。"
        )
    }

    // ---------------------------------------------------------------------
    // 3) AI 辅助声明与 AI 改编内容
    // ---------------------------------------------------------------------

    private fun checkAiDeclaration(
        input: PrePublishCheckInput,
        scope: SharingScope,
        included: List<ClipEntity>
    ): PrePublishCheckItem {
        val cuesByClip = input.cues.groupBy { it.clipId }
        val motionsByClip = input.motions.groupBy { it.clipId }
        val sfxByClip = input.sfx.groupBy { it.clipId }
        val adaptedClips = included.filter { clip ->
            AiTransparencyBuilder.clipAdaptations(
                clip = clip,
                clipCues = cuesByClip[clip.id].orEmpty(),
                clipMotions = motionsByClip[clip.id].orEmpty(),
                clipSfx = sfxByClip[clip.id].orEmpty()
            ).any { it != NO_ADAPTATION }
        }
        val hasAi = adaptedClips.isNotEmpty()
        val details = buildList {
            if (hasAi) add("含 AI 改编内容的启用片段：${adaptedClips.size} / ${included.size} 段（字幕 / 配音 / 风格化 / 动效等，明细见「AI 决策说明」）。")
            add(
                if (input.hasValidKey) "已配置云端 Key：按需上传文本与低清帧，原片不离端。"
                else "无云端 Key：全流程端侧离线，原片与文本不上传。"
            )
        }
        val title = "AI 辅助声明"
        return when {
            !hasAi -> PrePublishCheckItem(
                id = RULE_AI,
                title = title,
                status = PrePublishStatus.PASS,
                reason = if (input.aiDisclosureEnabled) "未发现 AI 改编内容；声明开关保持开启。"
                else "未发现 AI 改编内容；声明开关关闭不影响发布。",
                details = details
            )
            input.aiDisclosureEnabled -> PrePublishCheckItem(
                id = RULE_AI,
                title = title,
                status = PrePublishStatus.PASS,
                reason = "AI 辅助声明已开启；${adaptedClips.size} 段含 AI 改编内容，将如实披露。",
                details = details
            )
            scope.forceAiDisclosure -> PrePublishCheckItem(
                id = RULE_AI,
                title = title,
                status = PrePublishStatus.FAIL,
                reason = "公开发布按既有策略要求 AI 辅助声明，当前声明开关关闭且成片含 AI 改编内容，请开启后再发布。",
                details = details,
                action = PrePublishAction.AI_DISCLOSURE
            )
            else -> PrePublishCheckItem(
                id = RULE_AI,
                title = title,
                status = PrePublishStatus.WARN,
                reason = "成片含 ${adaptedClips.size} 段 AI 改编内容但声明开关关闭，建议开启 AI 辅助声明。",
                details = details,
                action = PrePublishAction.AI_DISCLOSURE
            )
        }
    }

    // ---------------------------------------------------------------------
    // 4) 脱敏策略（分享范围 / 路人脱敏 / 手动 / 模板 / 敏感自动框）
    // ---------------------------------------------------------------------

    private fun checkRedaction(
        input: PrePublishCheckInput,
        scope: SharingScope,
        included: List<ClipEntity>
    ): PrePublishCheckItem {
        if (included.isEmpty()) {
            return PrePublishCheckItem(
                id = RULE_REDACTION,
                title = "脱敏策略",
                status = PrePublishStatus.PASS,
                reason = "空时间轴，无启用片段，暂无脱敏需求。"
            )
        }
        val regionsByClip = included.associate { it.id to ManualRedactionCodec.decode(it.manualRedactRegionsJson) }
        val allRegions = regionsByClip.values.flatten()
        val manualCount = allRegions.count { it.source == RedactionSource.MANUAL }
        val templateCount = allRegions.count { it.source == RedactionSource.TEMPLATE }
        val autoCount = allRegions.count { it.source == RedactionSource.SENSITIVE_AUTO }
        val effectiveAutoCount = if (input.sensitiveRedactionEnabled) autoCount else 0
        val blurOn = input.project?.blurPasserbyFaces == true
        val unscannedCount = included.count { it.sensitiveScanJson.isBlank() }

        val reason = buildString {
            append("分享范围：${scope.displayName} · 路人自动脱敏")
            append(if (blurOn) "已开启" else "未开启")
            append(" · 脱敏框：手动 $manualCount / 模板 $templateCount / 敏感自动 $autoCount")
            if (autoCount > 0) append("（生效 $effectiveAutoCount）")
        }
        val issues = buildList {
            if (scope.forceBlurPasserby && !blurOn) {
                add("「${scope.displayName}」按既有策略要求路人脱敏，当前项目开关关闭；导出按当前开关执行，建议开启。")
            }
            if (!input.sensitiveRedactionEnabled && autoCount > 0) {
                add("敏感信息脱敏总开关关闭：$autoCount 个自动敏感框不参与预览与导出（手动 / 模板框不受影响）。")
            }
            if (scope == SharingScope.PUBLIC && unscannedCount > 0) {
                add("$unscannedCount 段启用片段尚未扫描敏感信息（车牌 / 门牌 / 证件 / 屏幕通知），建议先扫描。")
            }
        }
        return PrePublishCheckItem(
            id = RULE_REDACTION,
            title = "脱敏策略",
            status = if (issues.isEmpty()) PrePublishStatus.PASS else PrePublishStatus.WARN,
            reason = reason,
            details = issues,
            action = if (issues.isEmpty()) PrePublishAction.NONE else PrePublishAction.REDACTION,
            actionClipId = included.firstOrNull()?.id
        )
    }

    // ---------------------------------------------------------------------
    // 5) 演示数据标识
    // ---------------------------------------------------------------------

    private fun checkDemo(project: com.cuelens.app.data.ProjectEntity?, scope: SharingScope): PrePublishCheckItem {
        val title = "演示数据标识"
        if (project == null) {
            return PrePublishCheckItem(id = RULE_DEMO, title = title, status = PrePublishStatus.PASS, reason = "空项目，无演示数据标识需求。")
        }
        if (!project.isDemoData) {
            return PrePublishCheckItem(id = RULE_DEMO, title = title, status = PrePublishStatus.PASS, reason = "非演示工程（真实素材）。")
        }
        return if (scope == SharingScope.PUBLIC) {
            PrePublishCheckItem(
                id = RULE_DEMO,
                title = title,
                status = PrePublishStatus.WARN,
                reason = "演示工程已自动标注「演示数据」（徽标 / 页脚 / 回执）；公开发布建议改用真实素材或仅私密留档。",
                details = listOf("演示素材为程序生成，非真实拍摄；分享长图与成片回执均会显著标注。")
            )
        } else {
            PrePublishCheckItem(
                id = RULE_DEMO,
                title = title,
                status = PrePublishStatus.PASS,
                reason = "演示工程：徽标 / 页脚 / 回执均自动标注「演示数据」，当前分享范围（${scope.displayName}）合规。"
            )
        }
    }

    // ---------------------------------------------------------------------
    // 6) 字幕越界 / 重叠 / 倒挂
    // ---------------------------------------------------------------------

    private fun checkSubtitles(input: PrePublishCheckInput, included: List<ClipEntity>): PrePublishCheckItem {
        val title = "字幕时间轴"
        val includedIds = included.map { it.id }.toSet()
        val cuesByClip = input.cues.filter { it.clipId in includedIds }.groupBy { it.clipId }
        if (cuesByClip.isEmpty()) {
            return PrePublishCheckItem(
                id = RULE_SUBTITLE,
                title = title,
                status = PrePublishStatus.PASS,
                reason = "无逐句时间轴字幕（草稿字幕随片段烧录，不做时间轴校验）。"
            )
        }
        var outOfBounds = 0
        var inverted = 0
        var overlaps = 0
        var firstBadClipId: Long? = null
        val samples = mutableListOf<String>()
        val clipById = included.associateBy { it.id }

        cuesByClip.forEach { (clipId, cues) ->
            val clip = clipById[clipId] ?: return@forEach
            val sorted = cues.sortedWith(compareBy({ it.startMs }, { it.endMs }))
            sorted.forEach { cue ->
                val bad = cue.endMs <= cue.startMs ||
                    cue.startMs < 0L ||
                    (clip.durationMs > 0L && cue.endMs > clip.durationMs)
                if (bad) {
                    if (cue.endMs <= cue.startMs) inverted++ else outOfBounds++
                    if (firstBadClipId == null) firstBadClipId = clipId
                    if (samples.size < 3) {
                        samples += "片段 #${clip.timelineOrder + 1}「${cue.textZh.take(12)}」：${ChapterCodec.formatTimestamp(cue.startMs)}–${ChapterCodec.formatTimestamp(cue.endMs)}（原片 ${ChapterCodec.formatTimestamp(clip.durationMs)}）"
                    }
                }
            }
            for (i in 1 until sorted.size) {
                if (sorted[i].startMs < sorted[i - 1].endMs) {
                    overlaps++
                    if (firstBadClipId == null) firstBadClipId = clipId
                    if (samples.size < 3) {
                        samples += "片段 #${clip.timelineOrder + 1} 第 ${i} / ${i + 1} 句时间重叠（${ChapterCodec.formatTimestamp(sorted[i].startMs)} < ${ChapterCodec.formatTimestamp(sorted[i - 1].endMs)}）"
                    }
                }
            }
        }
        val totalIssues = outOfBounds + inverted + overlaps
        if (totalIssues == 0) {
            val cueCount = cuesByClip.values.sumOf { it.size }
            return PrePublishCheckItem(
                id = RULE_SUBTITLE,
                title = title,
                status = PrePublishStatus.PASS,
                reason = "$cueCount 条逐句字幕时间轴正常（无越界 / 重叠 / 倒挂）。"
            )
        }
        val parts = buildList {
            if (outOfBounds > 0) add("$outOfBounds 条越界")
            if (inverted > 0) add("$inverted 条起止倒挂")
            if (overlaps > 0) add("$overlaps 处重叠")
        }
        return PrePublishCheckItem(
            id = RULE_SUBTITLE,
            title = title,
            status = PrePublishStatus.WARN,
            reason = "字幕时间轴异常：${parts.joinToString("、")}（AI 精剪 Look 自检会自动校准，手动编辑后建议复查）。",
            details = samples,
            action = PrePublishAction.SUBTITLE,
            actionClipId = firstBadClipId
        )
    }

    // ---------------------------------------------------------------------
    // 7) 时间轴异常（入出点 / 变速 / 空时间轴）
    // ---------------------------------------------------------------------

    private fun checkTimeline(input: PrePublishCheckInput, included: List<ClipEntity>, totalMs: Long): PrePublishCheckItem {
        val title = "时间轴与成片时长"
        if (included.isEmpty()) {
            return PrePublishCheckItem(
                id = RULE_TIMELINE,
                title = title,
                status = PrePublishStatus.WARN,
                reason = "时间轴为空：暂无启用片段，无法导出成片（导出按钮已按既有逻辑禁用）。",
                action = PrePublishAction.TIMELINE
            )
        }
        var anomalies = 0
        var firstBadClipId: Long? = null
        val samples = mutableListOf<String>()
        included.forEach { clip ->
            val problems = buildList {
                if (clip.trimStartMs < 0L) add("入点为负")
                if (clip.trimEndMs > 0L && clip.trimEndMs <= clip.trimStartMs) add("入出点倒挂")
                if (clip.durationMs > 0L && clip.trimEndMs > clip.durationMs) add("出点超出原片时长")
                if (clip.speed < VersionCompareLogic.SPEED_MIN || clip.speed > VersionCompareLogic.SPEED_MAX) {
                    add("变速 ${clip.speed}x 超出 ${VersionCompareLogic.SPEED_MIN}–${VersionCompareLogic.SPEED_MAX}x（导出将夹取）")
                }
            }
            if (problems.isNotEmpty()) {
                anomalies++
                if (firstBadClipId == null) firstBadClipId = clip.id
                if (samples.size < 3) samples += "片段 #${clip.timelineOrder + 1}：${problems.joinToString("、")}"
            }
        }
        val durationLabel = ChapterCodec.formatTimestamp(totalMs)
        if (anomalies > 0) {
            return PrePublishCheckItem(
                id = RULE_TIMELINE,
                title = title,
                status = PrePublishStatus.WARN,
                reason = "$anomalies 段片段入出点 / 变速异常（导出链路会按既有口径夹取，建议先手动修正）；预计成片时长 $durationLabel。",
                details = samples,
                action = PrePublishAction.TIMELINE,
                actionClipId = firstBadClipId
            )
        }
        return PrePublishCheckItem(
            id = RULE_TIMELINE,
            title = title,
            status = PrePublishStatus.PASS,
            reason = "${included.size} 段启用片段 · 预计成片时长 $durationLabel（与版本快照 / 分享长图同一口径）。"
        )
    }

    // ---------------------------------------------------------------------
    // 7.5) 任务卡 07：只换画面、保留原声（与播放器 / 导出器共用同一份映射）
    // ---------------------------------------------------------------------

    private fun checkPictureReplacement(
        input: PrePublishCheckInput,
        included: List<ClipEntity>
    ): PrePublishCheckItem {
        val title = "换画面（原声不断）"
        val list = input.pictureReplacements.filter { it.association.projectId == (input.project?.id ?: it.association.projectId) }
        if (list.isEmpty()) {
            return PrePublishCheckItem(
                id = RULE_PICTURE_REPLACEMENT,
                title = title,
                status = PrePublishStatus.PASS,
                reason = "未设置「只换画面，保留原声」；成片画面与声音均来自各片段自身。"
            )
        }
        val includedIds = included.map { it.id }.toSet()
        val invalid = list.filter { it.status != com.cuelens.app.replace.ReplacementStatus.VALID }
        // R11：只把「映射有效但脱敏未核实」计为待补脱敏；补充素材 / 文件缺失等映射失效交给 invalid 分支（重选 / 移除）。
        val redactionBlocked = list.filter {
            it.status == com.cuelens.app.replace.ReplacementStatus.VALID && it.redactionVerified.not()
        }
        val mainNotIncluded = list.filter { it.association.mainClipId !in includedIds && it.status == com.cuelens.app.replace.ReplacementStatus.VALID }
        val details = buildList {
            list.forEach { r ->
                add(com.cuelens.app.replace.PictureReplacementEngine.summaryLine(r))
                r.issues.forEach { issue -> add("  · ${issue.message}") }
            }
            if (mainNotIncluded.isNotEmpty()) {
                add("${mainNotIncluded.size} 条换画面的主片当前未入剪：成片中不会生效，请启用主片或移除关联。")
            }
        }
        val summary = "换画面 ${list.size} 条（生效 ${list.count { it.isExportable }} · 失效 ${invalid.size} · 待补脱敏 ${redactionBlocked.size}）；" +
            "补充片默认静音，主片原声与成片总时长不变。"
        return when {
            redactionBlocked.isNotEmpty() -> PrePublishCheckItem(
                id = RULE_PICTURE_REPLACEMENT,
                title = title,
                status = PrePublishStatus.FAIL,
                reason = "$summary 补充画面未能保证脱敏（未完成敏感信息扫描或无有效帧），导出入口已拦截本次危险导出；请在剪辑台换画面状态卡点「扫描该素材」（无有效帧时点「查看素材」重新扫描）原地扫描并人工核对，或移除该换画面。",
                details = details,
                action = PrePublishAction.REDACTION,
                actionClipId = redactionBlocked.firstOrNull()?.supplementClipId
            )
            invalid.isNotEmpty() -> PrePublishCheckItem(
                id = RULE_PICTURE_REPLACEMENT,
                title = title,
                status = PrePublishStatus.FAIL,
                reason = "$summary 存在失效 / 冲突的换画面关联，导出入口已拦截；请在剪辑台重选或移除对应关联。",
                details = details,
                action = PrePublishAction.TIMELINE,
                actionClipId = invalid.firstOrNull()?.mainClipId
            )
            mainNotIncluded.isNotEmpty() -> PrePublishCheckItem(
                id = RULE_PICTURE_REPLACEMENT,
                title = title,
                status = PrePublishStatus.WARN,
                reason = "$summary 有 ${mainNotIncluded.size} 条主片当前未入剪，成片中不生效。",
                details = details,
                action = PrePublishAction.TIMELINE,
                actionClipId = mainNotIncluded.firstOrNull()?.mainClipId
            )
            else -> PrePublishCheckItem(
                id = RULE_PICTURE_REPLACEMENT,
                title = title,
                status = PrePublishStatus.PASS,
                reason = "$summary 播放器、导出器与本检查使用同一份时间映射。",
                details = details,
                action = PrePublishAction.NONE
            )
        }
    }

    // ---------------------------------------------------------------------
    // 8) 配乐与素材来源 / 版权提示
    // ---------------------------------------------------------------------

    private fun checkRightsSource(
        input: PrePublishCheckInput,
        project: com.cuelens.app.data.ProjectEntity?,
        included: List<ClipEntity>
    ): PrePublishCheckItem {
        val title = "配乐与素材来源 / 版权"
        val customBgm = project?.customBgmPath?.isNotBlank() == true
        val bgmTrack = BgmTrack.fromNameSafe(project?.bgmTrack)
        val bgmLabel = when {
            customBgm -> "外部导入配乐「${project?.customBgmName?.ifBlank { "未命名" } ?: "未命名"}」"
            bgmTrack == BgmTrack.NONE -> "无配乐"
            else -> "内置原创无版权配乐「${bgmTrack.displayName}」"
        }
        val cameraCount = included.count { it.mediaSourceType == "CAMERA_VIDEO" }
        val importedCount = included.count { it.mediaSourceType == "GALLERY_VIDEO" }
        val photoMotionCount = included.count { it.mediaSourceType == "PHOTO_MOTION" }
        val stylizedCount = included.count { it.isAiStylized || it.mediaSourceType == "AI_STYLIZED" }
        val routeCount = included.count { it.mediaSourceType == "ROUTE_INTERSTITIAL" }
        val lanCount = included.count { it.engineTag.startsWith("LAN-Relay") }

        val reason = buildString {
            append(bgmLabel)
            append(" · 素材：实拍 $cameraCount / 导入 $importedCount / 照片运镜 $photoMotionCount / 风格化 $stylizedCount")
            if (routeCount > 0) append(" / 路线过场 $routeCount")
        }
        val issues = buildList {
            if (customBgm) add("外部导入配乐：发布前请确认版权或已获授权（内置曲目均为端侧波形合成原创，无版权风险）。")
            if (importedCount > 0) add("相册导入 $importedCount 段：请确认素材为本人拍摄或已获授权。")
            if (lanCount > 0) add("局域网接力 $lanCount 段：素材来自受邀本地网络对端，请确认拍摄者知情同意。")
        }
        val action = when {
            customBgm -> PrePublishAction.BGM
            issues.isNotEmpty() -> PrePublishAction.MATERIAL
            else -> PrePublishAction.NONE
        }
        return PrePublishCheckItem(
            id = RULE_RIGHTS,
            title = title,
            status = if (issues.isEmpty()) PrePublishStatus.PASS else PrePublishStatus.WARN,
            reason = reason,
            details = issues,
            action = action
        )
    }

    // ---------------------------------------------------------------------
    // 9) 创作回执与 MP4 元数据写入状态
    // ---------------------------------------------------------------------

    private fun checkReceipt(input: PrePublishCheckInput): PrePublishCheckItem {
        val title = "创作回执与 MP4 元数据"
        val path = input.exportedVideoPath?.trim().orEmpty()
        if (path.isEmpty()) {
            return PrePublishCheckItem(
                id = RULE_RECEIPT,
                title = title,
                status = PrePublishStatus.PASS,
                reason = "尚未导出成片：创作回执可随时生成留档；导出时自动写入 MP4 元数据并关联同一回执编号。",
                action = PrePublishAction.RECEIPT
            )
        }
        val linked = input.linkedExport
        if (linked != null && linked.receiptNo.isNotBlank()) {
            return PrePublishCheckItem(
                id = RULE_RECEIPT,
                title = title,
                status = PrePublishStatus.PASS,
                reason = "成片已关联创作回执 ${linked.receiptNo}：MP4 元数据已写入 ${linked.metadataEntries.size} 项，可核验。",
                action = PrePublishAction.RECEIPT
            )
        }
        return PrePublishCheckItem(
            id = RULE_RECEIPT,
            title = title,
            status = PrePublishStatus.WARN,
            reason = "成片已导出，但未找到可核验的 MP4 元数据写入记录（旧版本导出或记录被清除）；可重新导出或生成创作回执留档。",
            action = PrePublishAction.RECEIPT
        )
    }

    // ---------------------------------------------------------------------
    // 11) 任务卡 08：剪完后检查是否改变了本意（只读规则提示，不阻断导出、不自动改写成片）
    // ---------------------------------------------------------------------

    private fun checkMeaning(input: PrePublishCheckInput): PrePublishCheckItem {
        val title = "剪辑后原意检查（否定 / 转折 / 范围 / 数值单位）"
        val report = input.meaningReport
        if (report == null || report.evaluatedUtteranceCount == 0) {
            return PrePublishCheckItem(
                id = RULE_MEANING,
                title = title,
                status = PrePublishStatus.PASS,
                reason = "暂无可核对的口述 / 字幕原句（或尚未建立原句基线）；本项仅作提示，不阻断导出。"
            )
        }
        val details = buildList {
            report.sortedFindings().take(3).forEach { f ->
                add("[${f.risk.label}] ${f.headline}（原句：${f.originalText.take(24)} → 成片：${f.editedText.ifBlank { "（这句原声不在成片中）" }.take(24)}）")
            }
            if (report.activeCount > 3) add("… 另有 ${report.activeCount - 3} 条提示：打开「原意检查」按风险逐条查看。")
            if (report.skippedCount > 0) add("已由你保留当前剪法 / 授权改写 / 核对新画面 ${report.skippedCount} 条（仅对本次原句与剪辑版本生效，改动后重新检查）。")
            if (report.delegatedPriceChanges > 0) add("价格数值变化 ${report.delegatedPriceChanges} 处已交既有「事实核对」处理，本项不重复提示。")
            if (report.lowConfidenceSourceCount > 0) add("低可信转写原句 ${report.lowConfidenceSourceCount} 句：建议先听原声核对 / 确认原句。")
            if (report.staleDecisionCount > 0) add("有 ${report.staleDecisionCount} 条人工确认因原句或剪辑内容变化已失效，已按最新内容重新计算。")
        }
        val reason = when {
            report.hasRisk ->
                "共核对 ${report.evaluatedUtteranceCount} 句：发现 ${report.highRiskCount} 处高风险、${report.mediumRiskCount} 处中风险疑似改意" +
                    "（否定词 / 转折 / 范围限定 / 数值单位 / 原声被剪掉 / 字幕改写）。本项仅作提示，不阻断导出，也不会自动改写成片；" +
                    "请打开原意检查逐条听原声，选择恢复原片段（仅可靠定位、先预览、可撤销）或保留当前剪法。"
            report.hasAnyFinding ->
                "共核对 ${report.evaluatedUtteranceCount} 句：有 ${report.lowRiskCount + report.infoCount} 条低风险 / 仅提示（如新画面与原话对应待核对），" +
                    "建议打开原意检查确认是否要保留当前剪法；本项仅作提示，不阻断导出。"
            else -> "共核对 ${report.evaluatedUtteranceCount} 句：未发现否定 / 转折 / 范围 / 数值单位方面的疑似改意" +
                (if (report.skippedCount > 0) "（已由你跳过 / 授权改写 ${report.skippedCount} 条）" else "") +
                "；价格数值变化交事实核对处理，不重复提示。"
        }
        val firstFinding = report.findings.firstOrNull()
        return PrePublishCheckItem(
            id = RULE_MEANING,
            title = title,
            status = if (report.hasAnyFinding) PrePublishStatus.WARN else PrePublishStatus.PASS,
            reason = reason,
            details = details,
            action = if (report.hasAnyFinding) PrePublishAction.MEANING else PrePublishAction.NONE,
            actionClipId = firstFinding?.clipId
        )
    }

    // ---------------------------------------------------------------------
    // 10) 画幅 / 时长 / 平台规范（可选预设，仅作提示）
    // ---------------------------------------------------------------------

    private fun checkPlatform(
        input: PrePublishCheckInput,
        project: com.cuelens.app.data.ProjectEntity?,
        included: List<ClipEntity>,
        totalMs: Long
    ): PrePublishCheckItem {
        val title = "画幅 / 时长 / 平台规范"
        val platform = input.platform
        val aspect = ExportAspectRatio.fromNameSafe(project?.aspectRatio)
        val durationLabel = ChapterCodec.formatTimestamp(totalMs)
        val notes = mutableListOf<String>()
        var aspectMismatch = false

        if (platform.recommendedAspects.isNotEmpty() && included.isNotEmpty()) {
            if (aspect == ExportAspectRatio.ORIGINAL) {
                notes += "原画幅跟随源素材：发布「${platform.displayName}」前请确认符合其画幅建议（${platform.recommendedAspects.joinToString(" / ") { it.displayName }}）。"
                aspectMismatch = true
            } else if (aspect !in platform.recommendedAspects) {
                notes += "当前画幅「${aspect.displayName}」与「${platform.displayName}」建议画幅（${platform.recommendedAspects.joinToString(" / ") { it.displayName }}）不一致。"
                aspectMismatch = true
            }
        }
        if (platform.suggestedMaxDurationSec > 0 && totalMs > platform.suggestedMaxDurationSec * 1000L) {
            notes += "预计时长 $durationLabel 超过「${platform.displayName}」软性建议上限 ${platform.suggestedMaxDurationSec / 60} 分钟。"
        }
        val reason = "画幅 ${aspect.displayName} · 预计时长 $durationLabel · 平台预设：${platform.displayName}（${platform.hint}）。仅作提示，不阻断导出。"
        return PrePublishCheckItem(
            id = RULE_PLATFORM,
            title = title,
            status = if (notes.isEmpty()) PrePublishStatus.PASS else PrePublishStatus.WARN,
            reason = reason,
            details = notes,
            action = if (aspectMismatch) PrePublishAction.ASPECT else PrePublishAction.NONE
        )
    }
}
