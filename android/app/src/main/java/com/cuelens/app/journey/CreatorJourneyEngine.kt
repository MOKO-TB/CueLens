package com.cuelens.app.journey

import com.cuelens.app.compare.CreatorDecisionLogic
import com.cuelens.app.compare.VersionCompareLogic
import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.FactCheckEntity
import com.cuelens.app.data.ProjectEntity
import com.cuelens.app.data.SubtitleCueEntity
import com.cuelens.app.fact.FactConflictState
import com.cuelens.app.fact.FactSourceTypes
import com.cuelens.app.meaning.MeaningCheckReport
import com.cuelens.app.meaning.MeaningDecisionKind
import com.cuelens.app.meaning.MeaningFinding
import com.cuelens.app.meaning.MeaningText
import com.cuelens.app.model.NarrativeStyle
import com.cuelens.app.model.ShotType
import com.cuelens.app.model.SlotGapReportItem
import com.cuelens.app.model.SlotGapStatus
import com.cuelens.app.quote.QuotePictureEngine
import com.cuelens.app.quote.QuoteTimelineWindow
import com.cuelens.app.replace.ReplacementStatus
import com.cuelens.app.replace.ResolvedPictureReplacement
import com.cuelens.app.stats.ShootingStatsEngine
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

/**
 * R17 · 创作过程与成果展示 · 纯 Kotlin 只读汇总引擎（无 Android 依赖，可 JVM 单测）。
 *
 * 只消费 [CreatorJourneyInput] 中已有的真实字段，按四类证据分开输出：
 * - 当前可观察状态（OBSERVED）：片段 / 事实 / 换画面 / 导出文件等的当前保存值；
 * - 确有时间戳的操作（TIMESTAMPED）：仅使用数据中真实存在的 timestamp（capturedAt / createdAt /
 *   firstExportedAt / telemetry.timestampMs / 历史步骤时间等），缺失即不生成或标「无时间戳」；
 * - AI / 规则引擎建议（AI_SUGGESTION）：引擎标签、遥测记录、原意检查提示、自动标签；
 * - 人工确认（HUMAN）：已核对事实、原意确认、锁定、人工校正、已确认的原话补充画面关联。
 *
 * 不修改任何数据；不推断缺失操作或操作人；不计算 / 不伪造「节省时长」；旧工程或缺失环节显示「暂无记录」。
 * 定位：只为当前仍有效且可播放的成片窗口生成 [JourneyLocator]；片段已删除 / 媒体缺失 / 未入剪时给出
 * [JourneyEntry.invalidReason]，由界面提示而不跳转。
 */
object CreatorJourneyEngine {

    private const val AUDIBLE_GAIN = 0.005f
    private const val FLOAT_EPS = 0.005f
    private const val TELEMETRY_LIMIT = 12
    private const val MEANING_FINDING_LIMIT = 16
    private const val CLIP_LEVEL_QUOTE_MAX = 120

    const val STAGE_INTENT_NO_RECORD = "暂无记录：工程未保存创作意图"
    const val STAGE_RESHOOT_NO_RECORD = "暂无记录：本句没有补拍 / 原话补画面记录（不推断）"
    const val STAGE_DECISION_NO_RECORD = "暂无记录：本句没有已记录的人工裁决或确认（不推断）"

    fun build(input: CreatorJourneyInput): CreatorJourneyReport = Builder(input).build()

    // ---------------------------------------------------------------------
    // 实现
    // ---------------------------------------------------------------------

    private class Builder(private val input: CreatorJourneyInput) {
        private val project: ProjectEntity? = input.project
        private val clips: List<ClipEntity> = input.clips
        private val clipById: Map<Long, ClipEntity> = clips.associateBy { it.id }
        private val cuesByClip: Map<Long, List<SubtitleCueEntity>> =
            input.cues.groupBy { it.clipId }

        /** 当前工程中「入剪 + 媒体文件存在」的成片可播放窗口（与版本对比预览 / 回听同一口径）。 */
        private val playableWindows: List<QuoteTimelineWindow> = QuotePictureEngine.timelineWindows(
            clips.filter { it.includeInEdit && mediaExists(it) }
        )
        private val windowByClip: Map<Long, QuoteTimelineWindow> = playableWindows.associateBy { it.clip.id }

        private val includedOrdered: List<ClipEntity> = clips.filter { it.includeInEdit }
            .sortedWith(compareBy({ it.timelineOrder }, { it.id }))
        private val allOrdered: List<ClipEntity> = clips.sortedWith(
            compareBy<ClipEntity>({ if (it.includeInEdit) 0 else 1 }, { it.timelineOrder }, { it.id })
        )

        private val totalPlayableMs: Long = playableWindows.lastOrNull()?.globalEndMs ?: 0L
        private val allIncludedPlayMs: Long = includedOrdered.sumOf { VersionCompareLogic.clipPlayDurationMs(it) }

        private val memo = LinkedHashMap<String, JourneyEntry>()

        fun build(): CreatorJourneyReport {
            val p = project ?: return CreatorJourneyReport(
                projectId = 0L,
                generatedAtMs = input.generatedAtMs,
                isDemoData = false,
                headline = "暂无记录：未找到当前工程，不生成任何创作过程推断。",
                quotes = emptyList(),
                defaultQuoteId = null,
                sections = listOf(
                    JourneySection(
                        key = "coverage",
                        title = "镜头覆盖与入剪",
                        entries = emptyList(),
                        notRecordedReason = "暂无记录：当前没有工程数据"
                    )
                ),
                gradeCounts = JourneyEvidenceGrade.entries.map { JourneyGradeCount(it, 0) },
                notes = baseNotes(),
                hasAnyEvidence = false
            )

            // 1) 原句清单 + 每句七阶段旅程
            val basicQuotes = buildBasicQuotes()
            val quotes = basicQuotes.map { quote ->
                quote.copy(stages = stagesFor(quote))
            }
            val defaultQuote = quotes.firstOrNull { it.status == JourneyQuoteStatus.IN_TIMELINE && it.timedCue }
                ?: quotes.firstOrNull { it.status == JourneyQuoteStatus.IN_TIMELINE }
                ?: quotes.firstOrNull()

            // 2) 全局分组（键名尽量与 R13 规范 key 对齐）
            val sections = listOfNotNull(
                sectionCoverage(),
                sectionIncluded(),
                sectionPictureReplacement(),
                sectionEdits(),
                sectionCompare(),
                sectionVerification(),
                sectionAiSuggestions(),
                sectionConfirmations(),
                sectionHistoryAndVersions(),
                sectionExport()
            )

            // 3) 证据计数：跨分组 / 各原句旅程按 id 去重，四类分开计数
            val allEntries = buildList {
                sections.forEach { addAll(it.entries) }
                quotes.forEach { q -> q.stages.forEach { addAll(it.entries) } }
            }.distinctBy { it.id }
            val gradeCounts = JourneyEvidenceGrade.entries.map { grade ->
                JourneyGradeCount(grade, allEntries.count { it.grade == grade })
            }

            val headline = buildHeadline(p, quotes, defaultQuote, gradeCounts)
            return CreatorJourneyReport(
                projectId = p.id,
                generatedAtMs = if (input.generatedAtMs > 0L) input.generatedAtMs else System.currentTimeMillis(),
                isDemoData = p.isDemoData,
                headline = headline,
                quotes = quotes,
                defaultQuoteId = defaultQuote?.id,
                sections = sections,
                gradeCounts = gradeCounts,
                notes = baseNotes(),
                hasAnyEvidence = allEntries.isNotEmpty()
            )
        }

        private fun baseNotes(): List<String> = listOf(
            "证据四类分开标注：当前可观察状态 / 确有时间戳的操作 / AI 或规则引擎建议 / 人工确认；没有任何记录时显示「暂无记录」，不倒推缺失操作。",
            "时间戳只取自数据中真实存在的字段（拍摄 capturedAt、工程创建 / 更新、首次导出、遥测、历史步骤、已保存版本、原话关联、补拍待办等）；没有时间字段的记录不补造时间。",
            "不计算、不伪造「节省时长」；原话补充画面只记录确认时写入的时长增量记录值，不做前后对比推算。",
            "不会把任何改动归因给 AI：版本快照与片段字段都没有记录操作来源（手动 / 自动），需要人工确认的记录单独标注。",
            "定位只对当前仍有效、已入剪且媒体存在的来源生成；片段已删除、媒体缺失或未入剪时给出失效提示而不跳转。",
            "本页为只读汇总，不改变签名回执格式；匿名展示样例单独生成，不是签名回执、不冒充签名原件。"
        )

        private fun buildHeadline(
            p: ProjectEntity,
            quotes: List<JourneyQuote>,
            defaultQuote: JourneyQuote?,
            gradeCounts: List<JourneyGradeCount>
        ): String {
            if (clips.isEmpty() && quotes.isEmpty()) {
                return "暂无记录：该工程还没有片段与原句（不推断创作过程）" + if (p.isDemoData) "；工程标记为演示数据" else ""
            }
            if (quotes.isEmpty()) {
                return "有 ${clips.size} 段素材，但还没有口述 / 字幕原句可追溯；以下仅列出工程现有可观察状态与记录。"
            }
            if (defaultQuote == null) {
                return "共 ${quotes.size} 条可追溯原句；未找到可沿原句展示的旅程。"
            }
            val recorded = defaultQuote.stages.count { it.recorded }
            val empty = defaultQuote.stages.size - recorded
            val parts = gradeCounts.filter { it.count > 0 }.joinToString(" · ") { "${it.grade.label} ${it.count}" }
            return "共 ${quotes.size} 条可追溯原句；沿「${excerpt(defaultQuote.text, 20)}」查看：${recorded} 个阶段有记录、${empty} 个阶段暂无记录" +
                if (parts.isNotBlank()) "（$parts）" else ""
        }

        // -----------------------------------------------------------------
        // 原句清单
        // -----------------------------------------------------------------

        private fun buildBasicQuotes(): List<JourneyQuote> {
            val out = mutableListOf<JourneyQuote>()
            var index = 0
            allOrdered.forEach { clip ->
                val window = QuotePictureEngine.effectiveWindow(clip)
                val clipCues = cuesByClip[clip.id].orEmpty()
                    .filter { it.textZh.isNotBlank() || it.textEn.isNotBlank() }
                    .sortedWith(compareBy({ it.startMs }, { it.endMs }, { it.id }))
                if (clipCues.isNotEmpty()) {
                    clipCues.forEach { cue ->
                        index += 1
                        out += buildCueQuote(index, clip, cue, window)
                    }
                } else {
                    val text = clipLevelText(clip)
                    if (text.isNotBlank()) {
                        index += 1
                        out += buildClipLevelQuote(index, clip, text, window)
                    }
                }
            }
            return out
        }

        private fun buildCueQuote(
            index: Int,
            clip: ClipEntity,
            cue: SubtitleCueEntity,
            window: com.cuelens.app.quote.SourceWindow?
        ): JourneyQuote {
            val mediaOk = mediaExists(clip)
            val cueStart = cue.startMs.coerceAtLeast(0L)
            val cueEnd = cue.endMs.coerceAtLeast(cueStart)
            val overlaps = window != null && cueEnd > window.startMs && cueStart < window.endMs
            val status = when {
                !clip.includeInEdit -> JourneyQuoteStatus.CLIP_EXCLUDED
                !mediaOk -> JourneyQuoteStatus.MEDIA_MISSING
                window == null -> JourneyQuoteStatus.MEDIA_MISSING
                !overlaps -> JourneyQuoteStatus.CUT_AWAY
                else -> JourneyQuoteStatus.IN_TIMELINE
            }
            val win = windowByClip[clip.id]
            val startGlobal = if (status == JourneyQuoteStatus.IN_TIMELINE && win != null && window != null) {
                win.sourceToGlobalMs(cueStart.coerceIn(window.startMs, window.endMs))
            } else null
            val endGlobal = if (status == JourneyQuoteStatus.IN_TIMELINE && win != null && window != null) {
                win.sourceToGlobalMs(cueEnd.coerceIn(window.startMs, window.endMs)).coerceAtLeast(startGlobal ?: 0L)
            } else null
            return JourneyQuote(
                id = "quote.cue:${cue.id}",
                quoteKey = "cue:${cue.id}",
                index = index,
                clipId = clip.id,
                cueId = cue.id,
                timedCue = true,
                text = MeaningText.clean(cue.textZh.ifBlank { cue.textEn }),
                sourceLabel = "逐句字幕 cue #${cue.id}（源 ${fmtMs(cueStart)}–${fmtMs(cueEnd)}）",
                sourceStartMs = cueStart,
                sourceEndMs = cueEnd,
                timelineClipIndex = win?.clipIndex ?: -1,
                timelineStartMs = startGlobal,
                timelineEndMs = endGlobal,
                status = status,
                mediaExists = mediaOk,
                stages = emptyList()
            )
        }

        private fun buildClipLevelQuote(
            index: Int,
            clip: ClipEntity,
            text: String,
            window: com.cuelens.app.quote.SourceWindow?
        ): JourneyQuote {
            val mediaOk = mediaExists(clip)
            val status = when {
                !clip.includeInEdit -> JourneyQuoteStatus.CLIP_EXCLUDED
                !mediaOk -> JourneyQuoteStatus.MEDIA_MISSING
                window == null -> JourneyQuoteStatus.MEDIA_MISSING
                else -> JourneyQuoteStatus.IN_TIMELINE
            }
            val win = windowByClip[clip.id]
            val inTimeline = status == JourneyQuoteStatus.IN_TIMELINE && win != null
            return JourneyQuote(
                id = "quote.clip:${clip.id}",
                quoteKey = "clip:${clip.id}",
                index = index,
                clipId = clip.id,
                cueId = null,
                timedCue = false,
                text = text,
                sourceLabel = "片段级场记 / 字幕稿（无逐句时间码）",
                sourceStartMs = window?.startMs,
                sourceEndMs = window?.endMs,
                timelineClipIndex = win?.clipIndex ?: -1,
                timelineStartMs = if (inTimeline) win?.globalStartMs else null,
                timelineEndMs = if (inTimeline) win?.globalEndMs else null,
                status = status,
                mediaExists = mediaOk,
                stages = emptyList()
            )
        }

        private fun clipLevelText(clip: ClipEntity): String {
            val note = clip.voiceNote.trim()
            val draft = clip.subtitleDraft.trim()
            val en = clip.subtitleEn.trim()
            val raw = draft.ifBlank { note }.ifBlank { en }
            return MeaningText.clean(raw).take(CLIP_LEVEL_QUOTE_MAX)
        }

        // -----------------------------------------------------------------
        // 七阶段旅程（沿所选原句）
        // -----------------------------------------------------------------

        private fun stagesFor(quote: JourneyQuote): List<JourneyStageBlock> {
            val clip = clipById[quote.clipId]
            val intent = intentEntries()
            val capture = if (clip != null) captureEntries(clip, quote) else emptyList()
            val selection = if (clip != null) selectionEntries(clip) else emptyList()
            val reshoot = reshootEntriesFor(quote, clip)
            val audio = if (clip != null) audioEntries(clip) else emptyList()
            val decision = decisionEntriesFor(quote, clip)
            val outcome = outcomeEntriesFor(quote, clip)

            return listOf(
                JourneyStageBlock(
                    stage = JourneyStage.INTENT,
                    entries = intent,
                    notRecordedReason = if (intent.isEmpty()) STAGE_INTENT_NO_RECORD else ""
                ),
                JourneyStageBlock(
                    stage = JourneyStage.CAPTURE,
                    entries = capture,
                    notRecordedReason = if (capture.isEmpty()) "暂无记录：没有拍摄入库时间或镜头来源信息" else ""
                ),
                JourneyStageBlock(
                    stage = JourneyStage.SELECTION,
                    entries = selection,
                    notRecordedReason = if (selection.isEmpty()) "暂无记录：没有选材 / 入剪状态信息" else ""
                ),
                JourneyStageBlock(
                    stage = JourneyStage.RESHOOT,
                    entries = reshoot,
                    notRecordedReason = if (reshoot.isEmpty()) STAGE_RESHOOT_NO_RECORD else ""
                ),
                JourneyStageBlock(
                    stage = JourneyStage.ORIGINAL_AUDIO,
                    entries = audio,
                    notRecordedReason = if (audio.isEmpty()) "暂无记录：没有原声音量信息" else ""
                ),
                JourneyStageBlock(
                    stage = JourneyStage.DECISION,
                    entries = decision,
                    notRecordedReason = if (decision.isEmpty()) STAGE_DECISION_NO_RECORD else ""
                ),
                JourneyStageBlock(
                    stage = JourneyStage.OUTCOME,
                    entries = outcome,
                    notRecordedReason = if (outcome.isEmpty()) "暂无记录：尚无导出或成片结果记录" else ""
                )
            )
        }

        // -----------------------------------------------------------------
        // 创作意图
        // -----------------------------------------------------------------

        private fun intentEntries(): List<JourneyEntry> {
            val p = project ?: return emptyList()
            val out = mutableListOf<JourneyEntry>()
            if (p.createdAt > 0L) {
                out += entry(
                    id = "intent.created",
                    stage = JourneyStage.INTENT,
                    grade = JourneyEvidenceGrade.TIMESTAMPED,
                    title = "工程创建（确有时间戳）",
                    detail = "工程创建于 ${fmtDateTime(p.createdAt)}；之后各阶段仅按数据中真实存在的记录汇总。",
                    evidence = "project.createdAt 时间戳；不据此推算各步骤耗时。",
                    timestampMs = p.createdAt,
                    timestampBasis = "project.createdAt",
                    anonDetail = "工程创建时间（UTC）${fmtDateTimeUtc(p.createdAt)}；之后各阶段仅按数据中真实存在的记录汇总，不据此推算各步骤耗时"
                )
            }
            if (p.userIntent.isNotBlank()) {
                out += entry(
                    id = "intent.text",
                    stage = JourneyStage.INTENT,
                    grade = JourneyEvidenceGrade.OBSERVED,
                    title = "创作意图（project.userIntent）",
                    detail = p.userIntent.trim(),
                    evidence = "project.userIntent 非空（${p.userIntent.trim().length} 字）",
                    anonTitle = "创作意图已记录（原文匿名）",
                    anonDetail = "project.userIntent 非空（${p.userIntent.trim().length} 字）；匿名样例不含意图原文"
                )
            }
            if (p.templateName.isNotBlank()) {
                out += entry(
                    id = "intent.template",
                    stage = JourneyStage.INTENT,
                    grade = JourneyEvidenceGrade.OBSERVED,
                    title = "模板 / 叙事风格",
                    detail = "模板：${p.templateName}；叙事风格：${narrativeLabel(p.narrativeStyle)}",
                    evidence = "project.templateName 非空 / project.narrativeStyle=${p.narrativeStyle}",
                    anonTitle = "模板 / 叙事风格已记录（取值匿名）",
                    anonDetail = "project.templateName 非空 / project.narrativeStyle=${p.narrativeStyle}"
                )
            }
            if (p.targetDurationSec > 0) {
                out += entry(
                    id = "intent.target",
                    stage = JourneyStage.INTENT,
                    grade = JourneyEvidenceGrade.OBSERVED,
                    title = "目标时长",
                    detail = "目标成片时长 ${p.targetDurationSec} 秒",
                    evidence = "project.targetDurationSec=${p.targetDurationSec}"
                )
            }
            if (isPlanEngineRecorded(p.lastPlanEngine)) {
                out += entry(
                    id = "intent.plan",
                    stage = JourneyStage.INTENT,
                    grade = JourneyEvidenceGrade.AI_SUGGESTION,
                    title = "最近一次编排引擎（历史标签）",
                    detail = "lastPlanEngine = ${p.lastPlanEngine.trim()}；这是工程上最近一次保存的引擎标签，没有逐次执行时间戳，不代表每一步都由 AI 完成或已被采纳。",
                    evidence = "project.lastPlanEngine 非空且非「尚未编排」；无时间戳字段",
                    anonTitle = "最近一次编排引擎标签已记录（标签原文匿名）",
                    anonDetail = "project.lastPlanEngine 非空且非「尚未编排」；无时间戳字段"
                )
            }
            if (p.updatedAt > 0L && p.updatedAt != p.createdAt) {
                out += entry(
                    id = "intent.updated",
                    stage = JourneyStage.INTENT,
                    grade = JourneyEvidenceGrade.TIMESTAMPED,
                    title = "工程最近一次保存（确有时间戳）",
                    detail = "project.updatedAt = ${fmtDateTime(p.updatedAt)}；只说明最近一次保存时刻，不代表某一步具体操作。",
                    evidence = "project.updatedAt 时间戳（不推断保存内容）",
                    timestampMs = p.updatedAt,
                    timestampBasis = "project.updatedAt",
                    anonDetail = "project.updatedAt（UTC）${fmtDateTimeUtc(p.updatedAt)}；只说明最近一次保存时刻，不代表某一步具体操作"
                )
            }
            return out
        }

        // -----------------------------------------------------------------
        // 拍摄
        // -----------------------------------------------------------------

        private fun captureEntries(clip: ClipEntity, quote: JourneyQuote): List<JourneyEntry> {
            val out = mutableListOf<JourneyEntry>()
            val loc = locatorForClip(clip)
            val invalid = invalidReasonForClip(clip)
            out += entry(
                id = "capture.clip.${clip.id}",
                stage = JourneyStage.CAPTURE,
                grade = if (clip.capturedAt > 0L) JourneyEvidenceGrade.TIMESTAMPED else JourneyEvidenceGrade.OBSERVED,
                title = if (clip.capturedAt > 0L) "拍摄 / 入库记录（确有时间戳）" else "拍摄 / 入库记录（无时间戳）",
                detail = buildString {
                    append("片段 #${clip.id} · 时长 ${fmtMs(clip.durationMs)} · 景别 ${shotLabel(clip.shotType)}")
                    append(" · 来源 ${mediaSourceLabel(clip.mediaSourceType)}")
                    clip.slotId?.let { append(" · 分镜槽位 #$it") }
                    append(" · 媒体文件${if (mediaExists(clip)) "存在" else "缺失"}")
                },
                evidence = "clip.capturedAt=${clip.capturedAt} / clip.durationMs=${clip.durationMs} / clip.shotType=${clip.shotType} / clip.mediaSourceType=${clip.mediaSourceType}",
                clipRef = clip.id,
                timestampMs = clip.capturedAt.takeIf { it > 0L },
                timestampBasis = "clip.capturedAt",
                locator = loc,
                invalidReason = invalid
            )
            // 原句来源
            out += entry(
                id = "quote.source.${quote.quoteKey}",
                stage = JourneyStage.CAPTURE,
                grade = JourneyEvidenceGrade.OBSERVED,
                title = "原句来源：${if (quote.timedCue) "逐句字幕时间码" else "片段级场记 / 字幕稿"}",
                detail = buildString {
                    append("「${quote.text}」；").append(quote.sourceLabel)
                    if (!quote.timedCue) append("；没有逐句时间码，只能定位到整段片段")
                },
                evidence = "quoteKey=${quote.quoteKey} / timedCue=${quote.timedCue}" +
                    (quote.cueId?.let { " / cueId=$it" } ?: " / clipId=${quote.clipId}") +
                    " / sourceStartMs=${quote.sourceStartMs ?: "无"} / sourceEndMs=${quote.sourceEndMs ?: "无"}",
                clipRef = clip.id,
                locator = quoteLocator(quote),
                invalidReason = quoteInvalidReason(quote),
                anonTitle = "原句来源：${if (quote.timedCue) "逐句字幕时间码" else "片段级场记 / 字幕稿"}（原文匿名）",
                anonDetail = "quoteKey 已生成 / timedCue=${quote.timedCue}" +
                    (quote.cueId?.let { " / cueId=$it" } ?: " / clipId=${quote.clipId}") +
                    " / sourceStartMs=${quote.sourceStartMs ?: "无"} / sourceEndMs=${quote.sourceEndMs ?: "无"}；原文匿名"
            )
            if (clip.engineTag.isNotBlank()) {
                out += autoTagEntry(clip)
            }
            if (clip.userShotType != null || clip.userQualityLabel != null) {
                out += humanCorrectionEntry(clip)
            }
            if (clip.locationHint.isNotBlank()) {
                out += entry(
                    id = "capture.location.${clip.id}",
                    stage = JourneyStage.CAPTURE,
                    grade = JourneyEvidenceGrade.OBSERVED,
                    title = "场记定位已记录（位置原文不展示）",
                    detail = "clip.locationHint 非空；为避免泄露拍摄地点，本页与匿名样例都不展示定位原文。",
                    evidence = "clip.locationHint 非空（内容不输出）",
                    clipRef = clip.id,
                    locator = loc,
                    invalidReason = invalid
                )
            }
            return out
        }

        private fun autoTagEntry(clip: ClipEntity): JourneyEntry = memo.getOrPut("capture.tag.${clip.id}") {
            entry(
                id = "capture.tag.${clip.id}",
                stage = JourneyStage.CAPTURE,
                grade = JourneyEvidenceGrade.AI_SUGGESTION,
                title = "自动标签 / 画质评分（引擎）",
                detail = "片段 #${clip.id} 引擎标签：${clip.engineTag}；景别 ${shotLabel(clip.shotType)}；清晰度 ${clip.sharpnessScore} / 曝光 ${clip.exposureScore} / 稳定性 ${clip.stabilityScore}；" +
                    if (clip.userShotType == null && clip.userQualityLabel == null) "未记录人工校正（不推断已采纳）" else "另有人工校正记录",
                evidence = "clip.engineTag 非空 / shotType=${clip.shotType} / sharpnessScore=${clip.sharpnessScore} / exposureScore=${clip.exposureScore} / stabilityScore=${clip.stabilityScore}",
                clipRef = clip.id,
                locator = locatorForClip(clip),
                invalidReason = invalidReasonForClip(clip),
                anonTitle = "自动标签 / 画质评分（引擎标签原文匿名）",
                anonDetail = "片段 #${clip.id} 引擎标签非空 / shotType=${clip.shotType} / 三项评分已记录；不推断是否采纳"
            )
        }

        private fun humanCorrectionEntry(clip: ClipEntity): JourneyEntry = memo.getOrPut("capture.correct.${clip.id}") {
            entry(
                id = "capture.correct.${clip.id}",
                stage = JourneyStage.CAPTURE,
                grade = JourneyEvidenceGrade.HUMAN,
                title = "人工校正景别 / 画质",
                detail = "片段 #${clip.id} 人工校正：景别 ${clip.userShotType ?: "未校正"}；画质 ${clip.userQualityLabel ?: "未校正"}（没有时间戳字段）。",
                evidence = "clip.userShotType=${clip.userShotType ?: "null"} / clip.userQualityLabel=${clip.userQualityLabel ?: "null"}（无时间戳字段）",
                clipRef = clip.id,
                locator = locatorForClip(clip),
                invalidReason = invalidReasonForClip(clip)
            )
        }

        // -----------------------------------------------------------------
        // 选材 / 入剪
        // -----------------------------------------------------------------

        private fun selectionEntries(clip: ClipEntity): List<JourneyEntry> {
            val out = mutableListOf<JourneyEntry>()
            val win = windowByClip[clip.id]
            val pos = includedOrdered.indexOfFirst { it.id == clip.id }
            val loc = locatorForClip(clip)
            val invalid = invalidReasonForClip(clip)
            val effective = QuotePictureEngine.effectiveWindow(clip)
            val rangeText = if (effective != null) "${fmtMs(effective.startMs)}–${fmtMs(effective.endMs)}" else "无法计算"
            out += entry(
                id = "selection.include.${clip.id}",
                stage = JourneyStage.SELECTION,
                grade = JourneyEvidenceGrade.OBSERVED,
                title = when {
                    !clip.includeInEdit -> "当前未入剪（includeInEdit=false）"
                    win == null -> "当前已入剪（媒体缺失，成片预览无法播放）"
                    else -> "当前已入剪（成片第 ${pos + 1} 段）"
                },
                detail = buildString {
                    append("片段 #${clip.id}；取用源 $rangeText（原片 ${fmtMs(clip.durationMs)}）；变速 ${fmtSpeed(clampSpeed(clip.speed))}")
                    if (win != null) {
                        append("；成片区间 ${fmtMs(win.globalStartMs)}–${fmtMs(win.globalEndMs)}（按当前裁剪 / 变速 / 顺序计算）")
                    }
                    append("；timelineOrder=${clip.timelineOrder}。只描述当前保存值，不推断何时入剪 / 是否由用户操作。")
                },
                evidence = "clip.includeInEdit=${clip.includeInEdit} / clip.trimStartMs=${clip.trimStartMs} / clip.trimEndMs=${clip.trimEndMs} / clip.speed=${fmtSpeed(clampSpeed(clip.speed))} / clip.timelineOrder=${clip.timelineOrder}",
                clipRef = clip.id,
                locator = loc,
                invalidReason = invalid
            )
            if (clip.selectionReason.isNotBlank() && clip.selectionReason.trim() != "待叙事编排") {
                out += entry(
                    id = "selection.reason.${clip.id}",
                    stage = JourneyStage.SELECTION,
                    grade = JourneyEvidenceGrade.OBSERVED,
                    title = "编排 / 选材理由（selectionReason）",
                    detail = "${clip.selectionReason.trim()}（片段字段未记录理由是手动填写还是引擎生成，也无时间戳，不归因给 AI）",
                    evidence = "clip.selectionReason 非空（未记录操作来源与时间）",
                    clipRef = clip.id,
                    locator = loc,
                    invalidReason = invalid,
                    anonTitle = "编排 / 选材理由已记录（原文匿名）",
                    anonDetail = "clip.selectionReason 非空；未记录操作来源与时间，不归因给 AI"
                )
            }
            if (clip.userLocked) {
                out += lockedEntry(clip)
            }
            return out
        }

        private fun lockedEntry(clip: ClipEntity): JourneyEntry = memo.getOrPut("selection.locked.${clip.id}") {
            entry(
                id = "selection.locked.${clip.id}",
                stage = JourneyStage.SELECTION,
                grade = JourneyEvidenceGrade.HUMAN,
                title = "用户已锁定片段（userLocked=true）",
                detail = "片段 #${clip.id} 已锁定：锁定后自动编排不会改动该片段（没有时间戳字段）。",
                evidence = "clip.userLocked=true（无时间戳字段）",
                clipRef = clip.id,
                locator = locatorForClip(clip),
                invalidReason = invalidReasonForClip(clip)
            )
        }

        // -----------------------------------------------------------------
        // 补拍 / 换画面 / 原话补充画面
        // -----------------------------------------------------------------

        private fun reshootEntriesFor(quote: JourneyQuote, clip: ClipEntity?): List<JourneyEntry> {
            val out = mutableListOf<JourneyEntry>()
            val pending = input.extras.pendingReshoot
            if (pending != null && pendingMatchesQuote(pending, quote)) {
                out += pendingReshootEntry(pending)
            }
            input.extras.quoteAssociations.filter { associationMatchesQuote(it, quote) }.forEach { assoc ->
                out += quoteAssociationEntry(assoc)
            }
            if (clip != null) {
                input.pictureReplacements.filter { pictureTargetsQuote(it, quote) }.forEach { resolved ->
                    out += pictureStatusEntry(resolved)
                    if (resolved.association.createdAtMs > 0L) out += pictureCreatedEntry(resolved)
                }
            }
            if (input.decisionReport != null && clip != null) {
                input.decisionReport.items
                    .filter { it.clipId == clip.id && it.category == CreatorDecisionLogic.DecisionCategory.PICTURE }
                    .forEach { out += compareEntry(it) }
            }
            return out.distinctBy { it.id }
        }

        private fun pendingMatchesQuote(pending: PendingReshootEvidence, quote: JourneyQuote): Boolean {
            val quoteKey = pending.quoteKey?.takeIf { it.isNotBlank() }
            if (quoteKey != null) return quoteKey == quote.quoteKey
            val sameClip = (pending.quoteClipId != null && pending.quoteClipId == quote.clipId) ||
                pending.replaceClipId == quote.clipId ||
                pending.anchorClipId == quote.clipId
            if (!sameClip) return false
            if (pending.quoteClipId == quote.clipId) {
                if (pending.quoteCueId != null && quote.cueId != null) return pending.quoteCueId == quote.cueId
                val ps = pending.quoteSourceStartMs
                val pe = pending.quoteSourceEndMs
                val qs = quote.sourceStartMs
                val qe = quote.sourceEndMs
                if (ps != null && pe != null && qs != null && qe != null) {
                    return ps == qs && pe == qe
                }
            }
            // 没有原句定位信息的旧待办：只说明目标 / 锚点指向本片段，不声称针对本句。
            return pending.quoteKey.isNullOrBlank() && pending.quoteClipId == null
        }

        private fun associationMatchesQuote(assoc: QuoteAssociationEvidence, quote: JourneyQuote): Boolean {
            if (assoc.quoteKey.isNotBlank() && assoc.quoteKey == quote.quoteKey) return true
            if (assoc.quoteClipId != quote.clipId) return false
            if (assoc.quoteCueId != null && quote.cueId != null) return assoc.quoteCueId == quote.cueId
            val asStart = assoc.quoteSourceStartMs
            val asEnd = assoc.quoteSourceEndMs
            val qs = quote.sourceStartMs
            val qe = quote.sourceEndMs
            return asStart != null && asEnd != null && qs != null && qe != null && asStart == qs && asEnd == qe
        }

        private fun pictureTargetsQuote(resolved: ResolvedPictureReplacement, quote: JourneyQuote): Boolean {
            val mainId = resolved.mainClip?.id ?: resolved.association.mainClipId
            if (mainId != quote.clipId) return false
            val qs = quote.sourceStartMs
            val qe = quote.sourceEndMs
            if (qs == null || qe == null) return true
            return resolved.targetStartMs < qe && resolved.targetEndMs > qs
        }

        private fun pendingReshootEntry(pending: PendingReshootEvidence): JourneyEntry = memo.getOrPut("reshoot.pending") {
            val candidate = pending.candidateClipId?.let { clipById[it] }
            val target = pending.replaceClipId?.let { clipById[it] }
            val anchor = pending.anchorClipId?.let { clipById[it] }
            val locatableClip = when {
                candidate != null && isLocatable(candidate) -> candidate
                target != null && isLocatable(target) -> target
                else -> null
            }
            val invalid = when {
                locatableClip != null -> null
                candidate == null && (pending.replaceClipId == null || target == null) ->
                    "补拍候选与目标片段均已不在当前工程（待办为旧记录），无法定位"
                candidate == null -> "补拍候选素材已不在当前工程（可能已删除），无法定位"
                !candidate.includeInEdit ->
                    "补拍候选尚未入剪，成片预览中无法定位（可在补拍确认页查看）"
                !mediaExists(candidate) -> "补拍候选媒体文件缺失，无法定位"
                else -> "补拍待办的目标片段当前未入剪 / 缺失，无法定位"
            }
            val statusText = when {
                candidate == null -> "补拍候选素材已不在当前工程"
                candidate.includeInEdit -> "补拍候选当前已在时间线中（待办记录仍存在）"
                else -> "已录补拍候选，尚未确认插入"
            }
            val targetLabel = when {
                pending.replaceClipId != null -> "替换目标片段 #${pending.replaceClipId}"
                pending.anchorKind != null -> "插入锚点 ${pending.anchorKind}" + (pending.anchorClipId?.let { "（片段 #$it）" } ?: "")
                else -> "原位置锚点"
            }
            val carriesQuote = !pending.quoteKey.isNullOrBlank() || pending.quoteClipId != null
            entry(
                id = "reshoot.pending",
                stage = JourneyStage.RESHOOT,
                grade = if (pending.createdAtMs > 0L) JourneyEvidenceGrade.TIMESTAMPED else JourneyEvidenceGrade.OBSERVED,
                title = "待确认补拍：$statusText",
                detail = buildString {
                    append("补拍任务「${pending.title.ifBlank { "（无标题）" }}」；候选片段 #${pending.candidateClipId ?: "未知"}；$targetLabel")
                    if (pending.slotId != null) append("；分镜槽位 #${pending.slotId}")
                    append("；").append(if (carriesQuote) "携带原句定位信息" else "未携带原句定位信息（只按目标 / 锚点关联到本片段）")
                    append("。候选只有经用户确认后才入剪，当前不计作成片。")
                },
                evidence = "pendingReshoot.createdAtMs=${pending.createdAtMs} / updatedAtMs=${pending.updatedAtMs} / candidateClipId=${pending.candidateClipId ?: "null"} / replaceClipId=${pending.replaceClipId ?: "null"} / carriesQuote=$carriesQuote",
                clipRef = candidate?.id ?: pending.replaceClipId,
                timestampMs = pending.createdAtMs.takeIf { it > 0L },
                timestampBasis = "pendingReshoot.createdAtMs",
                locator = locatableClip?.let { locatorForClip(it) },
                invalidReason = invalid,
                anonTitle = "待确认补拍：$statusText（标题与原句匿名）",
                anonDetail = "createdAtMs=${pending.createdAtMs} / candidateClipId=${pending.candidateClipId ?: "null"} / 携带原句定位=$carriesQuote"
            )
        }

        private fun quoteAssociationEntry(assoc: QuoteAssociationEvidence): JourneyEntry = memo.getOrPut("association.${assoc.associationId}") {
            val inserted = clipById[assoc.insertedClipId]
            val loc = inserted?.let { locatorForClip(it) }
            val invalid = when {
                inserted == null -> "新增片段已不在当前时间线（可能已删除或已撤销），无法定位"
                loc == null -> invalidReasonForClip(inserted)
                else -> null
            }
            entry(
                id = "association.${assoc.associationId}",
                stage = JourneyStage.RESHOOT,
                grade = JourneyEvidenceGrade.HUMAN,
                title = if (inserted == null) "原话匹配补充画面记录：插入片段已不在当前工程" else "已确认：原话匹配补充画面并插入时间线",
                detail = buildString {
                    append("原话「${excerpt(assoc.quoteText, 36)}」→ 新增片段 #${assoc.insertedClipId}")
                    if (assoc.candidateClipId > 0L) append("（候选来源片段 #${assoc.candidateClipId}）")
                    append("；确认时记录成片时长增加 ${fmtMs(assoc.durationIncrementMs)}（仅记录值，不推算节省时长）。")
                },
                evidence = "quoteAssociation.createdAtMs=${assoc.createdAtMs} / associationId=${assoc.associationId} / insertedClipId=${assoc.insertedClipId} / durationIncrementMs=${assoc.durationIncrementMs} / quoteKey=${assoc.quoteKey}",
                clipRef = inserted?.id ?: assoc.insertedClipId,
                timestampMs = assoc.createdAtMs.takeIf { it > 0L },
                timestampBasis = "quoteAssociation.createdAtMs",
                locator = loc,
                invalidReason = invalid,
                anonTitle = if (inserted == null) "原话匹配补充画面记录：插入片段已不在当前工程（原文匿名）" else "已确认：原话匹配补充画面并插入时间线（原文匿名）",
                anonDetail = "createdAtMs=${assoc.createdAtMs} / insertedClipId=${assoc.insertedClipId} / durationIncrementMs=${assoc.durationIncrementMs}；原话与关键词匿名"
            )
        }

        private fun pictureStatusEntry(resolved: ResolvedPictureReplacement): JourneyEntry =
            memo.getOrPut("picture.${resolved.associationId}") {
                val main = resolved.mainClip
                val mainIncluded = main?.includeInEdit == true
                val mainPlayable = main != null && isLocatable(main)
                val statusTitle = when {
                    resolved.status != ReplacementStatus.VALID -> "换画面已失效（需重选画面）"
                    !resolved.redactionVerified -> "换画面待补脱敏校验（导出入口会拦截）"
                    main == null -> "换画面失效：主片已不在当前工程"
                    !mainIncluded -> "换画面失效：主片当前未入剪"
                    else -> "换画面生效中（只换画面，保留主声）"
                }
                val loc = if (resolved.status == ReplacementStatus.VALID && mainPlayable) {
                    JourneyLocator(
                        clipId = main!!.id,
                        sourceStartMs = resolved.targetStartMs,
                        sourceEndMs = resolved.targetEndMs,
                        globalStartMs = resolved.globalOutputStartMs,
                        globalEndMs = resolved.globalOutputEndMs,
                        sideHint = "A",
                        label = "换画面 · 主片 #${main.id} · 成片 ${fmtMs(resolved.globalOutputStartMs)}–${fmtMs(resolved.globalOutputEndMs)}"
                    )
                } else null
                val invalid = when {
                    loc != null -> null
                    resolved.status != ReplacementStatus.VALID -> "换画面关联已失效，无法定位；请重选画面"
                    main == null -> "主片已不在当前工程，无法定位"
                    !mainIncluded -> "主片当前未入剪，无法在成片预览中定位该换画面"
                    else -> "主片媒体文件缺失，无法定位该换画面"
                }
                val issues = resolved.issues.joinToString("；") { it.message }
                entry(
                    id = "picture.${resolved.associationId}",
                    stage = JourneyStage.RESHOOT,
                    grade = JourneyEvidenceGrade.OBSERVED,
                    title = statusTitle,
                    detail = buildString {
                        append("主片 #${resolved.association.mainClipId} 源 ${fmtMs(resolved.targetStartMs)}–${fmtMs(resolved.targetEndMs)}")
                        append(" → 补充画面 #${resolved.association.supplementClipId}")
                        append("（有效源区间 ${fmtMs(resolved.effectiveSourceStartMs)}–${fmtMs(resolved.effectiveSourceEndMs)}，适配 ${resolved.supplementFitMode.label}）")
                        append("；成片全局区间 ${fmtMs(resolved.globalOutputStartMs)}–${fmtMs(resolved.globalOutputEndMs)}")
                        if (issues.isNotBlank()) append("；问题：$issues")
                        append("。换画面只替换画面，主片原声与字幕保留；补充画面默认静音。")
                    },
                    evidence = "pictureReplacement.status=${resolved.status.name} / redactionVerified=${resolved.redactionVerified} / mainClipId=${resolved.association.mainClipId} / supplementClipId=${resolved.association.supplementClipId} / targetStartMs=${resolved.targetStartMs} / targetEndMs=${resolved.targetEndMs} / globalOutputStartMs=${resolved.globalOutputStartMs} / globalOutputEndMs=${resolved.globalOutputEndMs}",
                    clipRef = main?.id ?: resolved.association.mainClipId,
                    locator = loc,
                    invalidReason = invalid,
                    anonTitle = statusTitle,
                    anonDetail = "主片 #${resolved.association.mainClipId} 源 ${fmtMs(resolved.targetStartMs)}–${fmtMs(resolved.targetEndMs)} → 补充画面 #${resolved.association.supplementClipId}（源内容与问题说明匿名）；成片全局区间 ${fmtMs(resolved.globalOutputStartMs)}–${fmtMs(resolved.globalOutputEndMs)}；只换画面、保留主片原声与字幕"
                )
            }

        private fun pictureCreatedEntry(resolved: ResolvedPictureReplacement): JourneyEntry =
            memo.getOrPut("picture.created.${resolved.associationId}") {
                val a = resolved.association
                entry(
                    id = "picture.created.${a.associationId}",
                    stage = JourneyStage.RESHOOT,
                    grade = JourneyEvidenceGrade.TIMESTAMPED,
                    title = "换画面关联记录时间（确有时间戳）",
                    detail = "换画面关联「主片 #${a.mainClipId} 源 ${fmtMs(a.targetStartMs)}–${fmtMs(a.targetEndMs)} → 补充片 #${a.supplementClipId}」记录于 ${fmtDateTime(a.createdAtMs)}" +
                        if (a.updatedAtMs > 0L && a.updatedAtMs != a.createdAtMs) "；最近更新 ${fmtDateTime(a.updatedAtMs)}" else "" +
                        "。只表示关联保存时刻，不推断操作人。",
                    evidence = "pictureReplacement.association.createdAtMs=${a.createdAtMs} / updatedAtMs=${a.updatedAtMs} / associationId=${a.associationId}",
                    clipRef = a.mainClipId,
                    timestampMs = a.createdAtMs,
                    timestampBasis = "pictureReplacement.association.createdAtMs",
                    anonTitle = "换画面关联记录时间（确有时间戳）",
                    anonDetail = "主片 #${a.mainClipId} 源 ${fmtMs(a.targetStartMs)}–${fmtMs(a.targetEndMs)} → 补充片 #${a.supplementClipId}；createdAtMs=${a.createdAtMs} / updatedAtMs=${a.updatedAtMs}；只表示关联保存时刻，不推断操作人"
                )
            }

        // -----------------------------------------------------------------
        // 保留原声
        // -----------------------------------------------------------------

        private fun audioEntries(clip: ClipEntity): List<JourneyEntry> {
            val out = mutableListOf<JourneyEntry>()
            val loc = locatorForClip(clip)
            val invalid = invalidReasonForClip(clip)
            val gain = clip.volumeGain
            val audible = gain > AUDIBLE_GAIN
            out += entry(
                id = "audio.volume.${clip.id}",
                stage = JourneyStage.ORIGINAL_AUDIO,
                grade = JourneyEvidenceGrade.OBSERVED,
                title = if (audible) "当前保留原声（volumeGain=${fmtGain(gain)}）" else "当前不保留原声（已静音，volumeGain=${fmtGain(gain)}）",
                detail = "片段 #${clip.id} 当前保存的音量增益 ${fmtGain(gain)}；${if (audible) "本句所在片段当前有声" else "本句所在片段当前静音"}。只描述当前保存值，不推断何时调整、不把调整归因给 AI。",
                evidence = "clip.volumeGain=${fmtGain(gain)}（阈值 > 0.005 视为保留原声）",
                clipRef = clip.id,
                locator = loc,
                invalidReason = invalid
            )
            if (clip.voiceoverPath.isNotBlank() || clip.voiceoverText.isNotBlank()) {
                out += entry(
                    id = "audio.voiceover.${clip.id}",
                    stage = JourneyStage.ORIGINAL_AUDIO,
                    grade = JourneyEvidenceGrade.OBSERVED,
                    title = "片段配置了配音轨记录（路径与原文不显示）",
                    detail = "voiceoverPath ${if (clip.voiceoverPath.isNotBlank()) "非空" else "为空"} / voiceoverText ${if (clip.voiceoverText.isNotBlank()) "非空" else "为空"}；主片原声是否保留以上一条 volumeGain 为准。",
                    evidence = "clip.voiceoverPath 非空=${clip.voiceoverPath.isNotBlank()} / clip.voiceoverText 非空=${clip.voiceoverText.isNotBlank()}（内容不输出）",
                    clipRef = clip.id,
                    locator = loc,
                    invalidReason = invalid
                )
            }
            input.pictureReplacements
                .filter { (it.mainClip?.id ?: it.association.mainClipId) == clip.id && it.status == ReplacementStatus.VALID && it.redactionVerified }
                .forEach { resolved ->
                    out += memo.getOrPut("audio.picture.${resolved.associationId}") {
                        entry(
                            id = "audio.picture.${resolved.associationId}",
                            stage = JourneyStage.ORIGINAL_AUDIO,
                            grade = JourneyEvidenceGrade.OBSERVED,
                            title = "换画面覆盖期间：只替换画面，主片原声与字幕保留",
                            detail = "主片 #${clip.id} 源 ${fmtMs(resolved.targetStartMs)}–${fmtMs(resolved.targetEndMs)} 的画面由补充片 #${resolved.association.supplementClipId} 替换；主片当前 volumeGain=${fmtGain(gain)}（${if (audible) "保留原声" else "静音"}），补充画面默认静音。",
                            evidence = "pictureReplacement ${resolved.associationId} status=VALID / semantics=REPLACE_PICTURE_KEEP_ORIGINAL_AUDIO / mainClip.volumeGain=${fmtGain(gain)}",
                            clipRef = clip.id,
                            locator = locatorForClip(clip),
                            invalidReason = invalidReasonForClip(clip)
                        )
                    }
                }
            return out
        }

        // -----------------------------------------------------------------
        // 用户决策
        // -----------------------------------------------------------------

        private fun decisionEntriesFor(quote: JourneyQuote, clip: ClipEntity?): List<JourneyEntry> {
            val out = mutableListOf<JourneyEntry>()
            if (clip != null) {
                input.facts.filter { it.sourceClipId == clip.id || it.conflictVisualClipId == clip.id }
                    .forEach { out += factEntry(it) }
                // 原意检查：本句相关提示 / 人工确认
                val report = validMeaningReport()
                if (report != null) {
                    report.findings.filter { it.clipId == clip.id }.forEach { out += meaningFindingEntry(it, report) }
                    report.skippedFindings.filter { it.clipId == clip.id && it.decisionKind != null }
                        .forEach { out += meaningDecisionEntry(it, report) }
                }
                input.decisionReport?.items
                    ?.filter { it.clipId == clip.id && it.category != CreatorDecisionLogic.DecisionCategory.PICTURE }
                    ?.forEach { out += compareEntry(it) }
            }
            return out.distinctBy { it.id }
        }

        private fun factEntry(fact: FactCheckEntity): JourneyEntry = memo.getOrPut("fact.${fact.id}") {
            val state = FactConflictState.fromNameSafe(fact.conflictState)
            val effectiveVerified = fact.verified && state != FactConflictState.PENDING && state != FactConflictState.UNDETERMINED
            val loc = fact.sourceClipId?.let { cid -> clipById[cid]?.let { locatorForClip(it) } }
            val invalid = when {
                loc != null -> null
                fact.sourceClipId == null -> null
                else -> "事实来源片段 #${fact.sourceClipId} " + (if (clipById[fact.sourceClipId] == null) "已不在当前工程（可能已删除）" else "当前未入剪 / 媒体缺失，无法定位")
            }
            val label = fact.label.ifBlank { fact.category }
            val source = factSourceLabel(fact.sourceType)
            when {
                effectiveVerified -> {
                    val adjudicated = state == FactConflictState.ADOPTED_VOICE || state == FactConflictState.ADOPTED_VISUAL
                    entry(
                        id = "fact.${fact.id}",
                        stage = JourneyStage.DECISION,
                        grade = JourneyEvidenceGrade.HUMAN,
                        title = if (adjudicated) "已裁决并核对事实（${state.label}）：$label" else "已核对事实：$label",
                        detail = "值：「${fact.valueText}」；来源：$source；画面核对：${state.label}" +
                            (if (fact.conflictReason.isNotBlank()) "（${fact.conflictReason}）" else "") +
                            "。事实行没有时间戳字段，确认时刻不可还原。",
                        evidence = "fact.id=${fact.id} / verified=${fact.verified} / conflictState=${state.name} / sourceType=${fact.sourceType}（无时间戳字段）",
                        clipRef = fact.sourceClipId,
                        locator = loc,
                        invalidReason = invalid,
                        anonTitle = "事实条目 #${fact.id} · 已人工核对 / 裁决（内容匿名）",
                        anonDetail = "fact.id=${fact.id} / verified=${fact.verified} / conflictState=${state.name} / sourceType=${fact.sourceType}；匿名不含事实原文"
                    )
                }
                state == FactConflictState.PENDING -> entry(
                    id = "fact.${fact.id}",
                    stage = JourneyStage.DECISION,
                    grade = JourneyEvidenceGrade.OBSERVED,
                    title = "待裁决冲突：$label（口述与画面不一致，裁决前不计已核对）",
                    detail = "口述：「${fact.conflictVoiceValue.ifBlank { fact.valueText }}」；画面：「${fact.conflictVisualValue}」；来源：$source" +
                        (if (fact.conflictReason.isNotBlank()) "；说明：${fact.conflictReason}" else "") +
                        "。事实行没有时间戳字段。",
                    evidence = "fact.id=${fact.id} / verified=${fact.verified} / conflictState=PENDING / sourceType=${fact.sourceType}",
                    clipRef = fact.sourceClipId,
                    locator = loc,
                    invalidReason = invalid,
                    anonTitle = "事实条目 #${fact.id} · 口述与画面待裁决（内容匿名）",
                    anonDetail = "fact.id=${fact.id} / verified=${fact.verified} / conflictState=PENDING / sourceType=${fact.sourceType}；匿名不含原文"
                )
                else -> entry(
                    id = "fact.${fact.id}",
                    stage = JourneyStage.DECISION,
                    grade = JourneyEvidenceGrade.OBSERVED,
                    title = when {
                        state == FactConflictState.UNDETERMINED -> "事实标注为无法判断（不计已核对）：$label"
                        fact.verified -> "事实待核对：$label（画面核对状态 ${state.label}）"
                        else -> "待核对事实：$label"
                    },
                    detail = "值：「${fact.valueText}」；来源：$source；画面核对：${state.label}；verified=${fact.verified}。事实行没有时间戳字段。",
                    evidence = "fact.id=${fact.id} / verified=${fact.verified} / conflictState=${state.name} / sourceType=${fact.sourceType}",
                    clipRef = fact.sourceClipId,
                    locator = loc,
                    invalidReason = invalid,
                    anonTitle = "事实条目 #${fact.id} · 待核对（内容匿名）",
                    anonDetail = "fact.id=${fact.id} / verified=${fact.verified} / conflictState=${state.name} / sourceType=${fact.sourceType}；匿名不含原文"
                )
            }
        }

        private fun validMeaningReport(): MeaningCheckReport? {
            val report = input.meaningReport ?: return null
            if (report.generatedAtMs <= 0L) return null
            val pid = project?.id ?: return null
            if (report.projectId != pid) return null
            return report
        }

        private fun meaningFindingEntry(finding: MeaningFinding, report: MeaningCheckReport): JourneyEntry =
            memo.getOrPut("meaning.finding.${finding.findingId}") {
                val clip = finding.clipId?.let { clipById[it] }
                val reliable = finding.reliableLocation && finding.canJumpToFilm && clip != null && isLocatable(clip)
                val loc = if (reliable) {
                    clip?.let {
                        locatorForClip(
                            it,
                            sourceStartMs = finding.sourceStartMs,
                            sourceEndMs = finding.sourceEndMs,
                            globalOverride = finding.timelineGlobalStartMs?.let { start ->
                                start to (finding.timelineGlobalEndMs ?: start)
                            }
                        )
                    }
                } else null
                val invalid = when {
                    loc != null -> null
                    finding.clipId == null -> "原意提示没有关联片段，请打开原意检查查看"
                    clip == null -> "关联片段已不在当前工程（可能已删除），请打开原意检查查看"
                    !reliable -> "定位不可靠：" + finding.locationNote.ifBlank { "缺少可靠逐句时间码或对应片段，请打开原意检查查看" }
                    else -> invalidReasonForClip(clip)
                }
                entry(
                    id = "meaning.finding.${finding.findingId}",
                    stage = JourneyStage.DECISION,
                    grade = JourneyEvidenceGrade.AI_SUGGESTION,
                    title = "原意提示（${finding.risk.label}）：${finding.headline}",
                    detail = buildString {
                        append(finding.explanation)
                        if (finding.speechNote.isNotBlank()) append("；").append(finding.speechNote)
                        append("；原句「${excerpt(finding.originalText, 36)}」→ 成片句「${excerpt(finding.editedText.ifBlank { "（无对应字幕）" }, 36)}」。只做规则提示，不判断真伪、不自动改写。")
                    },
                    evidence = "meaning.findingId=${finding.findingId} / risk=${finding.risk.name} / kinds=${finding.kinds.joinToString(",") { it.name }} / reliableLocation=${finding.reliableLocation} / canJumpToFilm=${finding.canJumpToFilm} / clipId=${finding.clipId ?: "null"}",
                    clipRef = finding.clipId,
                    locator = loc,
                    invalidReason = invalid,
                    anonTitle = "原意提示 #${finding.findingId} · ${finding.risk.label}（原句与说明匿名）",
                    anonDetail = "findingId=${finding.findingId} / risk=${finding.risk.name} / kinds=${finding.kinds.joinToString(",") { it.name }} / reliableLocation=${finding.reliableLocation}；匿名不含原句、成片句与说明"
                )
            }

        private fun meaningDecisionEntry(finding: MeaningFinding, report: MeaningCheckReport): JourneyEntry =
            memo.getOrPut("meaning.decision.${finding.findingId}") {
                val kind = finding.decisionKind ?: MeaningDecisionKind.KEEP_CURRENT
                val clip = finding.clipId?.let { clipById[it] }
                val loc = if (finding.reliableLocation && finding.canJumpToFilm && clip != null) locatorForClip(clip) else null
                val invalid = when {
                    loc != null -> null
                    finding.clipId == null -> "原意确认没有关联片段，无法定位"
                    clip == null -> "关联片段已不在当前工程（可能已删除），无法定位"
                    else -> "确认对应的原句定位不可靠，请打开原意检查查看"
                }
                entry(
                    id = "meaning.decision.${finding.findingId}",
                    stage = JourneyStage.DECISION,
                    grade = JourneyEvidenceGrade.HUMAN,
                    title = "人工确认（原意检查）：${kind.label}",
                    detail = "对应提示：${finding.headline}；绑定原句「${excerpt(finding.originalText, 36)}」与当时剪辑版本指纹。" +
                        "报告只提供确认类型、未提供确认时间戳；内容变化后旧确认可能失效（当前失效确认 ${report.staleDecisionCount} 条）。",
                    evidence = "meaningReport.skippedFindings / findingId=${finding.findingId} / decisionKind=${kind.name} / utteranceKey=${finding.utteranceKey}；报告未提供确认时间戳",
                    clipRef = finding.clipId,
                    locator = loc,
                    invalidReason = invalid,
                    anonTitle = "人工确认（原意检查）：${kind.label}（原句与说明匿名）",
                    anonDetail = "findingId=${finding.findingId} / decisionKind=${kind.name} / 无确认时间戳；匿名不含原句与提示原文"
                )
            }

        private fun compareEntry(item: CreatorDecisionLogic.DecisionItem): JourneyEntry =
            memo.getOrPut("compare.${item.traceKey}") {
                val loc = if (item.replayable && item.globalStartMs != null && item.replayClipId != null) {
                    JourneyLocator(
                        clipId = item.replayClipId,
                        sourceStartMs = item.sourceStartMs,
                        sourceEndMs = item.sourceEndMs,
                        globalStartMs = item.globalStartMs,
                        globalEndMs = item.globalEndMs,
                        sideHint = item.primarySide,
                        label = "版本 ${item.primarySide} · ${item.materialDisplay} · 成片 ${fmtMs(item.globalStartMs)}"
                    )
                } else null
                val invalid = when {
                    loc != null -> null
                    item.unrestorable -> "旧素材记录已不在工程中，无法还原与定位"
                    item.mediaMissing -> "媒体文件缺失，无法回听 / 定位"
                    else -> "该记录没有可定位的成片区间"
                }
                entry(
                    id = "compare.${item.traceKey}",
                    stage = JourneyStage.DECISION,
                    grade = JourneyEvidenceGrade.OBSERVED,
                    title = "版本对比记录（${item.category.label}）：${item.title}",
                    detail = "${item.detail}（版本快照未记录操作来源与时间，不归因给 AI。）",
                    evidence = "${item.evidence} · traceKey=${item.traceKey} · primarySide=${item.primarySide}",
                    clipRef = item.clipId,
                    locator = loc,
                    invalidReason = invalid,
                    anonTitle = "版本对比记录 · ${item.category.label}（标题与详情匿名）",
                    anonDetail = "traceKey=${item.traceKey} / severity=${item.severity.name} / primarySide=${item.primarySide} / replayable=${item.replayable} / unrestorable=${item.unrestorable} / mediaMissing=${item.mediaMissing}",
                    anonEvidence = "traceKey=${item.traceKey} / severity=${item.severity.name} / primarySide=${item.primarySide} / replayable=${item.replayable} / unrestorable=${item.unrestorable} / mediaMissing=${item.mediaMissing}（快照字段原文依据与字幕原文匿名）"
                )
            }

        // -----------------------------------------------------------------
        // 最终结果
        // -----------------------------------------------------------------

        private fun outcomeEntriesFor(quote: JourneyQuote, clip: ClipEntity?): List<JourneyEntry> {
            val out = mutableListOf<JourneyEntry>()
            out += outcomeQuoteEntry(quote, clip)
            out += outcomeEntries()
            return out.distinctBy { it.id }
        }

        private fun outcomeQuoteEntry(quote: JourneyQuote, clip: ClipEntity?): JourneyEntry =
            memo.getOrPut("outcome.quote.${quote.quoteKey}") {
                val loc = quoteLocator(quote)
                val invalid = quoteInvalidReason(quote)
                entry(
                    id = "outcome.quote.${quote.quoteKey}",
                    stage = JourneyStage.OUTCOME,
                    grade = JourneyEvidenceGrade.OBSERVED,
                    title = when (quote.status) {
                        JourneyQuoteStatus.IN_TIMELINE -> "本句当前在成片时间线内"
                        JourneyQuoteStatus.CUT_AWAY -> "本句当前被剪掉（时间码在取景窗口外）"
                        JourneyQuoteStatus.CLIP_EXCLUDED -> "本句所在片段当前未入剪"
                        JourneyQuoteStatus.MEDIA_MISSING -> "本句所在片段媒体缺失，当前无法成片播放"
                    },
                    detail = when (quote.status) {
                        JourneyQuoteStatus.IN_TIMELINE ->
                            "${quote.sourceLabel}；成片位置 ${fmtMs(quote.timelineStartMs ?: 0L)}–${fmtMs(quote.timelineEndMs ?: 0L)}（第 ${quote.timelineClipIndex + 1} 段）；" +
                                "当前成片预计总长 ${fmtMs(totalPlayableMs)}（按当前入剪 / 裁剪 / 变速计算，不代表导出文件时长）。"
                        JourneyQuoteStatus.CUT_AWAY -> "片段 #${quote.clipId} 仍在时间线内，但本句时间码（源 ${fmtMs(quote.sourceStartMs ?: 0L)}–${fmtMs(quote.sourceEndMs ?: 0L)}）落在当前取景窗口外。"
                        JourneyQuoteStatus.CLIP_EXCLUDED -> "片段 #${quote.clipId} 当前 includeInEdit=false，本句不进入当前成片。"
                        JourneyQuoteStatus.MEDIA_MISSING -> "片段 #${quote.clipId} 的媒体文件缺失，当前无法参与成片播放与导出。"
                    },
                    evidence = "quoteKey=${quote.quoteKey} / clipId=${quote.clipId} / status=${quote.status.name} / timelineStartMs=${quote.timelineStartMs ?: "无"} / timelineEndMs=${quote.timelineEndMs ?: "无"}",
                    clipRef = clip?.id ?: quote.clipId,
                    locator = loc,
                    invalidReason = invalid,
                    anonTitle = when (quote.status) {
                        JourneyQuoteStatus.IN_TIMELINE -> "本句当前在成片时间线内（原文匿名）"
                        JourneyQuoteStatus.CUT_AWAY -> "本句当前被剪掉（原文匿名）"
                        JourneyQuoteStatus.CLIP_EXCLUDED -> "本句所在片段当前未入剪（原文匿名）"
                        JourneyQuoteStatus.MEDIA_MISSING -> "本句所在片段媒体缺失（原文匿名）"
                    },
                    anonDetail = "原句 #${quote.index} / status=${quote.status.name} / 成片位置=${quote.timelineStartMs?.let { fmtMs(it) } ?: "无"} / 当前成片预计总长 ${fmtMs(totalPlayableMs)}"
                )
            }

        private fun outcomeEntries(): List<JourneyEntry> {
            val p = project ?: return emptyList()
            val out = mutableListOf<JourneyEntry>()
            val outPath = input.exportedOutputPath?.trim().orEmpty().ifEmpty { p.lastExportPath?.trim().orEmpty() }
            val exported = p.firstExportedAt > 0L || outPath.isNotEmpty()
            if (!exported) {
                out += entry(
                    id = "outcome.not_exported",
                    stage = JourneyStage.OUTCOME,
                    grade = JourneyEvidenceGrade.OBSERVED,
                    title = "尚未导出成片（暂无导出记录）",
                    detail = "工程没有首次导出时间与成片路径记录；有素材或时间线不等于已导出。",
                    evidence = "project.firstExportedAt=0 / project.lastExportPath 为空 / exportedOutputPath 为空"
                )
            }
            if (p.firstExportedAt > 0L) {
                out += entry(
                    id = "outcome.first_export",
                    stage = JourneyStage.OUTCOME,
                    grade = JourneyEvidenceGrade.TIMESTAMPED,
                    title = "首次导出成片（确有时间戳）",
                    detail = "首次导出时间 ${fmtDateTime(p.firstExportedAt)}；重复导出次数没有持久计数，无法还原导出过几次。",
                    evidence = "project.firstExportedAt 时间戳；无导出次数计数字段",
                    timestampMs = p.firstExportedAt,
                    timestampBasis = "project.firstExportedAt",
                    anonDetail = "首次导出时间（UTC）${fmtDateTimeUtc(p.firstExportedAt)}；重复导出次数没有持久计数，无法还原导出过几次"
                )
            }
            if (outPath.isNotEmpty()) {
                val exists = input.exportFileExists
                out += entry(
                    id = "outcome.file",
                    stage = JourneyStage.OUTCOME,
                    grade = JourneyEvidenceGrade.OBSERVED,
                    title = when (exists) {
                        true -> "最近成片文件仍存在（本机）"
                        false -> "最近成片文件已不在原路径（可能已移动 / 删除 / 被清理）"
                        null -> "最近成片文件存在性未检查"
                    },
                    detail = when (exists) {
                        true -> "成片文件大小 ${formatBytes(input.exportFileSizeBytes)}" +
                            (input.exportFileModifiedAtMs?.takeIf { it > 0L }?.let { "；最后修改 ${fmtDateTime(it)}" } ?: "") +
                            "。路径不输出；文件是否与当前时间线一致无法从时间戳推断。"
                        false -> "工程记录了最近成片路径，但该文件当前不在本机；不能据此断言成片已丢失（可能已移动到相册或其他目录），也不重新计算哈希。"
                        null -> "未执行成片文件存在性检查（路径不输出）。"
                    },
                    evidence = "exportOutputPath 非空 / exportFileExists=${exists ?: "未检查"} / sizeBytes=${input.exportFileSizeBytes ?: "未知"} / lastModifiedMs=${input.exportFileModifiedAtMs ?: "未知"}（路径不输出）",
                    invalidReason = if (exists == false) "成片文件已不在本机记录路径（可能已移动 / 删除 / 被清理），无法定位成片文件" else null,
                    anonTitle = when (exists) {
                        true -> "最近成片文件仍存在（本机）"
                        false -> "最近成片文件已不在原路径（可能已移动 / 删除 / 被清理）"
                        null -> "最近成片文件存在性未检查"
                    },
                    anonDetail = when (exists) {
                        true -> "成片文件存在；大小 ${formatBytes(input.exportFileSizeBytes)}" +
                            (input.exportFileModifiedAtMs?.takeIf { it > 0L }?.let { "；最后修改（UTC）${fmtDateTimeUtc(it)}" } ?: "") +
                            "；路径不输出，文件是否与当前时间线一致无法从时间戳推断"
                        false -> "工程记录了最近成片路径，但该文件当前不在本机；不能据此断言成片已丢失（可能已移动到相册或其他目录），也不重新计算哈希"
                        null -> "未执行成片文件存在性检查（路径不输出）"
                    }
                )
            }
            val receiptNo = input.linkedReceiptNo?.trim().orEmpty()
            if (receiptNo.isNotEmpty()) {
                val issued = input.linkedReceiptIssuedAtMs ?: 0L
                out += entry(
                    id = "outcome.receipt",
                    stage = JourneyStage.OUTCOME,
                    grade = if (issued > 0L) JourneyEvidenceGrade.TIMESTAMPED else JourneyEvidenceGrade.OBSERVED,
                    title = "成片已写入回执编号（MP4 元数据）",
                    detail = "该成片导出时记录了回执编号与签发时间" + (if (issued > 0L) " ${fmtDateTime(issued)}" else "（签发时间未知）") +
                        "；完整签名与验签请以「可验证创作回执」弹窗为准；匿名样例不显示完整编号，也不冒充签名原件。",
                    evidence = "linkedExport.receiptNo 非空 / linkedExport.issuedAtMs=$issued（编号原文不进入匿名输出）",
                    timestampMs = issued.takeIf { it > 0L },
                    timestampBasis = "linkedExport.issuedAtMs",
                    anonTitle = "成片已写入回执编号（编号匿名）",
                    anonDetail = "linkedExport.receiptNo 非空 / issuedAtMs=$issued；匿名不显示编号原文，签名状态以签名回执为准"
                )
            } else if (p.firstExportedAt > 0L || outPath.isNotEmpty()) {
                out += entry(
                    id = "outcome.receipt.missing",
                    stage = JourneyStage.OUTCOME,
                    grade = JourneyEvidenceGrade.OBSERVED,
                    title = "未找到该成片的导出回执记录",
                    detail = "旧版本导出或记录被清除时可能没有回执索引；可打开「可验证创作回执」按当前成片重新查看（签名状态如实标注）。",
                    evidence = "linkedExport 为空（ExportReceiptStore.find 未命中）"
                )
            }
            if (clips.isNotEmpty()) {
                out += entry(
                    id = "outcome.timeline",
                    stage = JourneyStage.OUTCOME,
                    grade = JourneyEvidenceGrade.OBSERVED,
                    title = "当前成片时间线（按当前入剪片段）",
                    detail = "入剪 ${includedOrdered.size} 段 / 共 ${clips.size} 段；按当前裁剪与变速计算，入剪片段合计 ${fmtMs(allIncludedPlayMs)}" +
                        (if (totalPlayableMs != allIncludedPlayMs) "，其中媒体存在、可播放的成片预计 ${fmtMs(totalPlayableMs)}（与版本对比预览同一口径）" else "（与版本对比预览同一口径）") +
                        "；未入剪 ${clips.size - includedOrdered.size} 段。",
                    evidence = "clips.includeInEdit / timelineOrder / trimStartMs / trimEndMs / speed（VersionCompareLogic.clipPlayDurationMs 口径）"
                )
            }
            return out.distinctBy { it.id }
        }

        // -----------------------------------------------------------------
        // 全局分组
        // -----------------------------------------------------------------

        private fun sectionCoverage(): JourneySection {
            val entries = mutableListOf<JourneyEntry>()
            val p = project
            if (clips.isNotEmpty() && p != null) {
                val stats = ShootingStatsEngine.compute(listOf(p), clips)
                val topShots = stats.topShotTypes.joinToString("、") { "${shotLabel(it.shotType)} ${it.count} 段（${(it.ratio * 100).toInt()}%）" }
                entries += entry(
                    id = "coverage.stats",
                    stage = JourneyStage.SELECTION,
                    grade = JourneyEvidenceGrade.OBSERVED,
                    title = "镜头入剪概览（复用 ShootingStatsEngine）",
                    detail = "入剪 ${stats.includedClips} / 总 ${stats.totalClips} 段（入剪率 ${stats.keepRatePercent}%）；素材总时长 ${fmtMs((stats.totalFootageMinutes * 60_000f).toLong())}" +
                        if (topShots.isNotBlank()) "；主要景别：$topShots" else "",
                    evidence = "ShootingStatsEngine.compute：totalClips=${stats.totalClips} / includedClips=${stats.includedClips} / keepRatePercent=${stats.keepRatePercent} / totalFootageMinutes=${stats.totalFootageMinutes}"
                )
            }
            val gap = input.gapReport
            if (gap != null) {
                entries += entry(
                    id = "coverage.slots.summary",
                    stage = JourneyStage.SELECTION,
                    grade = JourneyEvidenceGrade.OBSERVED,
                    title = "镜头槽位覆盖（来自拍后缺口报告）",
                    detail = "槽位 ${gap.totalSlots} 个：已有可用素材 ${gap.coveredSlots}（${gap.completionPercent}%）；目标已确认 ${gap.confirmedSlots}；已入剪 ${gap.inEditSlots}；仅候选 ${gap.candidateSlots}。报告未带生成时间戳；入剪 / 候选以当前片段字段为准。",
                    evidence = "gapReport.totalSlots=${gap.totalSlots} / coveredSlots=${gap.coveredSlots} / completionPercent=${gap.completionPercent} / confirmedSlots=${gap.confirmedSlots} / inEditSlots=${gap.inEditSlots} / candidateSlots=${gap.candidateSlots}",
                    anonTitle = "镜头槽位覆盖（来自拍后缺口报告；标题匿名）",
                    anonDetail = "totalSlots=${gap.totalSlots} / coveredSlots=${gap.coveredSlots} / completionPercent=${gap.completionPercent} / confirmedSlots=${gap.confirmedSlots} / inEditSlots=${gap.inEditSlots} / candidateSlots=${gap.candidateSlots}"
                )
                gap.items.forEach { item -> entries += slotGapEntry(item) }
                return JourneySection(
                    key = "coverage",
                    title = "镜头覆盖与入剪",
                    entries = entries.distinctBy { it.id },
                    summary = "缺口报告 ${gap.totalSlots} 槽位 · 已覆盖 ${gap.coveredSlots} · 已入剪 ${gap.inEditSlots}"
                )
            }
            if (input.slots.isNotEmpty()) {
                val done = input.slots.count { it.isCompleted }
                entries += entry(
                    id = "coverage.slots.summary",
                    stage = JourneyStage.SELECTION,
                    grade = JourneyEvidenceGrade.OBSERVED,
                    title = "分镜槽位完成情况",
                    detail = "槽位 ${input.slots.size} 个，已完成 $done 个（slot.isCompleted）；尚未生成拍后缺口报告，不推断缺失原因。",
                    evidence = "slots.size=${input.slots.size} / isCompleted=true 计数=$done",
                    anonTitle = "分镜槽位完成情况（标题匿名）",
                    anonDetail = "slots.size=${input.slots.size} / isCompleted=true 计数=$done"
                )
                input.slots.sortedWith(compareBy({ it.orderIndex }, { it.id })).forEach { slot ->
                    val linked = clips.filter { it.slotId == slot.id }.sortedWith(compareBy({ it.timelineOrder }, { it.id }))
                    val locatable = linked.firstOrNull { isLocatable(it) }
                    entries += entry(
                        id = "coverage.slot.${slot.id}",
                        stage = JourneyStage.SELECTION,
                        grade = JourneyEvidenceGrade.OBSERVED,
                        title = "槽位 ${slot.orderIndex + 1}：${slot.title} · ${if (slot.isCompleted) "已完成" else "未完成"}",
                        detail = "景别 ${shotLabel(slot.shotType)}；指引：${slot.guidance}；关联片段 ${linked.size} 段。",
                        evidence = "slot.id=${slot.id} / orderIndex=${slot.orderIndex} / shotType=${slot.shotType} / isCompleted=${slot.isCompleted}",
                        clipRef = linked.firstOrNull()?.id,
                        locator = locatable?.let { locatorForClip(it) },
                        invalidReason = if (locatable == null) {
                            if (linked.isEmpty()) "该槽位当前没有关联片段，无法定位" else "该槽位关联片段当前未入剪或媒体缺失，无法在成片预览中定位"
                        } else null,
                        anonTitle = "槽位 #${slot.orderIndex + 1} · ${if (slot.isCompleted) "已完成" else "未完成"}（标题、景别与指引匿名）",
                        anonDetail = "slot.id=${slot.id} / shotType=${slot.shotType} / isCompleted=${slot.isCompleted} / 关联片段 ${linked.size} 段；标题与指引匿名"
                    )
                }
                return JourneySection(
                    key = "coverage",
                    title = "镜头覆盖与入剪",
                    entries = entries.distinctBy { it.id },
                    summary = "分镜槽位 ${input.slots.size} 个 · 已完成 $done 个"
                )
            }
            if (entries.isEmpty()) {
                return JourneySection(
                    key = "coverage",
                    title = "镜头覆盖与入剪",
                    entries = emptyList(),
                    notRecordedReason = "暂无记录：尚未生成分镜槽位或拍后缺口报告（不推断镜头覆盖）"
                )
            }
            return JourneySection(key = "coverage", title = "镜头覆盖与入剪", entries = entries.distinctBy { it.id })
        }

        private fun slotGapEntry(item: SlotGapReportItem): JourneyEntry = memo.getOrPut("coverage.slot.${item.slotId}") {
            val stateLabel = when {
                item.inEdit -> "已入剪"
                item.goalConfirmed -> "目标已确认（尚未入剪）"
                item.candidateOnly -> "仅候选素材待确认"
                item.status == SlotGapStatus.LOW_QUALITY -> "有镜头但画质偏低"
                item.hasMaterial -> "有素材"
                else -> "缺失"
            }
            val candidateIds = (item.inEditClipIds + item.confirmedClipIds + item.clipIds).distinct()
            val locatableClip = candidateIds.asSequence().mapNotNull { clipById[it] }.firstOrNull { isLocatable(it) }
            val invalid = when {
                locatableClip != null -> null
                item.clipIds.isEmpty() -> "该槽位当前没有素材片段，无法定位"
                else -> "该槽位素材当前未入剪或媒体缺失，成片预览中无法定位"
            }
            entry(
                id = "coverage.slot.${item.slotId}",
                stage = JourneyStage.SELECTION,
                grade = JourneyEvidenceGrade.OBSERVED,
                title = "槽位 ${item.orderIndex + 1}：${item.title} · $stateLabel",
                detail = buildString {
                    append("景别 ${shotLabel(item.shotType.name)}；缺口状态 ${item.status.displayName}；")
                    append("入剪 ${item.inEditClipIds.size} / 目标已确认 ${item.confirmedClipIds.size} / 候选 ${item.candidateClipIds.size} / 关联 ${item.clipIds.size}。")
                    if (item.advice.isNotBlank()) append("建议：${item.advice}")
                },
                evidence = "slotId=${item.slotId} / orderIndex=${item.orderIndex} / status=${item.status.name} / hasMaterial=${item.hasMaterial} / goalConfirmed=${item.goalConfirmed} / inEdit=${item.inEdit} / candidateOnly=${item.candidateOnly} / counts(inEdit=${item.inEditClipIds.size}, confirmed=${item.confirmedClipIds.size}, candidate=${item.candidateClipIds.size})",
                clipRef = candidateIds.firstOrNull(),
                locator = locatableClip?.let { locatorForClip(it) },
                invalidReason = invalid,
                anonTitle = "槽位 #${item.orderIndex + 1} · $stateLabel（标题、建议与片段 ID 匿名）",
                anonDetail = "slotId=${item.slotId} / status=${item.status.name} / hasMaterial=${item.hasMaterial} / goalConfirmed=${item.goalConfirmed} / inEdit=${item.inEdit} / candidateOnly=${item.candidateOnly}"
            )
        }

        private fun sectionIncluded(): JourneySection {
            if (allOrdered.isEmpty()) {
                return JourneySection(
                    key = "included",
                    title = "入剪清单（按片段时间线顺序）",
                    entries = emptyList(),
                    notRecordedReason = "暂无记录：工程还没有片段"
                )
            }
            val entries = allOrdered.mapNotNull { clip ->
                // 复用选材条目的同 id 证据（避免与「选材」阶段重复计数）
                selectionEntries(clip).firstOrNull { it.id == "selection.include.${clip.id}" }
            }
            val included = allOrdered.count { it.includeInEdit }
            return JourneySection(
                key = "included",
                title = "入剪清单（按片段时间线顺序）",
                entries = entries,
                summary = "入剪 $included / 共 ${allOrdered.size} 段"
            )
        }

        private fun sectionPictureReplacement(): JourneySection {
            if (input.pictureReplacements.isEmpty()) {
                return JourneySection(
                    key = "picture_replacement",
                    title = "换画面（只换画面、保留原声）",
                    entries = emptyList(),
                    notRecordedReason = "暂无记录：当前没有换画面关联（已保存版本快照不保存换画面，历史版本是否有换画面无法还原）"
                )
            }
            val entries = mutableListOf<JourneyEntry>()
            input.pictureReplacements
                .sortedWith(compareBy({ it.association.createdAtMs }, { it.associationId }))
                .forEach { resolved ->
                    entries += pictureStatusEntry(resolved)
                    if (resolved.association.createdAtMs > 0L) entries += pictureCreatedEntry(resolved)
                }
            val valid = input.pictureReplacements.count { it.status == ReplacementStatus.VALID && it.redactionVerified }
            val invalid = input.pictureReplacements.size - valid
            return JourneySection(
                key = "picture_replacement",
                title = "换画面（只换画面、保留原声）",
                entries = entries.distinctBy { it.id },
                summary = "共 ${input.pictureReplacements.size} 处 · 生效 $valid · 失效 / 待校验 $invalid"
            )
        }

        private fun sectionEdits(): JourneySection {
            if (clips.isEmpty()) {
                return JourneySection(
                    key = "edits",
                    title = "用户修改（当前保存值，操作来源未记录）",
                    entries = emptyList(),
                    notRecordedReason = "暂无记录：工程还没有片段"
                )
            }
            val entries = mutableListOf<JourneyEntry>()
            clips.sortedWith(compareBy({ it.timelineOrder }, { it.id })).forEach { clip ->
                val loc = locatorForClip(clip)
                val invalid = invalidReasonForClip(clip)
                val effective = QuotePictureEngine.effectiveWindow(clip)
                val trimChanged = clip.trimStartMs > 0L || (clip.trimEndMs > 0L && clip.durationMs > 0L && clip.trimEndMs < clip.durationMs)
                if (trimChanged) {
                    entries += entry(
                        id = "edit.trim.${clip.id}",
                        stage = JourneyStage.SELECTION,
                        grade = JourneyEvidenceGrade.OBSERVED,
                        title = "取用区间已裁剪（当前保存值）",
                        detail = "片段 #${clip.id} 取用源 ${if (effective != null) "${fmtMs(effective.startMs)}–${fmtMs(effective.endMs)}" else "无法计算"}（原片 ${fmtMs(clip.durationMs)}）；未记录修改时间与来源。",
                        evidence = "clip.trimStartMs=${clip.trimStartMs} / clip.trimEndMs=${clip.trimEndMs} / clip.durationMs=${clip.durationMs}",
                        clipRef = clip.id,
                        locator = loc,
                        invalidReason = invalid
                    )
                }
                if (abs(clampSpeed(clip.speed) - 1f) > FLOAT_EPS) {
                    entries += entry(
                        id = "edit.speed.${clip.id}",
                        stage = JourneyStage.SELECTION,
                        grade = JourneyEvidenceGrade.OBSERVED,
                        title = "变速：${fmtSpeed(clampSpeed(clip.speed))}（当前保存值）",
                        detail = "片段 #${clip.id} 当前 speed=${fmtSpeed(clampSpeed(clip.speed))}（有效范围 0.50x–2.00x）；未记录修改时间与来源。",
                        evidence = "clip.speed=${fmtSpeed(clampSpeed(clip.speed))}",
                        clipRef = clip.id,
                        locator = loc,
                        invalidReason = invalid
                    )
                }
                if (abs(clip.volumeGain - 1f) > FLOAT_EPS) {
                    entries += audioEntries(clip).firstOrNull { it.id == "audio.volume.${clip.id}" } ?: entry(
                        id = "audio.volume.${clip.id}",
                        stage = JourneyStage.ORIGINAL_AUDIO,
                        grade = JourneyEvidenceGrade.OBSERVED,
                        title = "原声音量已调整（当前保存值）",
                        detail = "片段 #${clip.id} volumeGain=${fmtGain(clip.volumeGain)}；未记录修改时间与来源。",
                        evidence = "clip.volumeGain=${fmtGain(clip.volumeGain)}",
                        clipRef = clip.id,
                        locator = loc,
                        invalidReason = invalid
                    )
                }
                if (clip.transitionType.isNotBlank() && clip.transitionType != "NONE") {
                    entries += entry(
                        id = "edit.transition.${clip.id}",
                        stage = JourneyStage.SELECTION,
                        grade = JourneyEvidenceGrade.OBSERVED,
                        title = "转场：${clip.transitionType}（当前保存值）",
                        detail = "片段 #${clip.id} 当前 transitionType=${clip.transitionType}；未记录修改时间与来源。",
                        evidence = "clip.transitionType=${clip.transitionType}",
                        clipRef = clip.id,
                        locator = loc,
                        invalidReason = invalid
                    )
                }
                val zhLen = MeaningText.clean(clip.subtitleDraft).length
                val enLen = MeaningText.clean(clip.subtitleEn).length
                if (zhLen > 0 || enLen > 0) {
                    val noteClean = MeaningText.clean(clip.voiceNote)
                    val draftClean = MeaningText.clean(clip.subtitleDraft)
                    val sameAsNote = when {
                        noteClean.isBlank() || draftClean.isBlank() -> null
                        noteClean == draftClean -> true
                        else -> false
                    }
                    entries += entry(
                        id = "edit.subtitle.${clip.id}",
                        stage = JourneyStage.SELECTION,
                        grade = JourneyEvidenceGrade.OBSERVED,
                        title = "字幕稿已保存（当前保存值）",
                        detail = "片段 #${clip.id} 中文字幕稿 ${zhLen} 字 / 英文 ${enLen} 字" +
                            when (sameAsNote) {
                                true -> "；与场记口述一致"
                                false -> "；与场记口述不同（当前保存内容，未记录是手动改写还是自动听写）"
                                null -> ""
                            } + "；未记录修改时间与来源。",
                        evidence = "clip.subtitleDraft 长度=$zhLen / clip.subtitleEn 长度=$enLen / 与 voiceNote 一致=${sameAsNote ?: "无法比较"}（原文不进入 evidence）",
                        clipRef = clip.id,
                        locator = loc,
                        invalidReason = invalid,
                        anonTitle = "字幕稿已保存（原文匿名）",
                        anonDetail = "中文字幕稿 $zhLen 字 / 英文 $enLen 字 / 与场记口述一致=${sameAsNote ?: "无法比较"}；原文匿名"
                    )
                }
                val clipCues = cuesByClip[clip.id].orEmpty().filter { it.textZh.isNotBlank() || it.textEn.isNotBlank() }
                if (clipCues.isNotEmpty()) {
                    val sortedCues = clipCues.sortedWith(compareBy({ it.startMs }, { it.endMs }, { it.id }))
                    val first = sortedCues.first()
                    val invalidCues = sortedCues.count { it.startMs < 0L || it.endMs <= it.startMs || it.endMs > clip.durationMs }
                    entries += entry(
                        id = "edit.cues.${clip.id}",
                        stage = JourneyStage.SELECTION,
                        grade = JourneyEvidenceGrade.OBSERVED,
                        title = "逐句字幕时间轴：${sortedCues.size} 条" + if (invalidCues > 0) "（$invalidCues 条时间码越界 / 倒挂）" else "",
                        detail = "片段 #${clip.id} 逐句字幕 ${sortedCues.size} 条（cue 时间码为源媒体时间）；未记录编辑时间与来源。",
                        evidence = "cues.count=${sortedCues.size} / invalidTiming=$invalidCues / cueIds=${sortedCues.joinToString(",") { it.id.toString() }}",
                        clipRef = clip.id,
                        locator = locatorForClip(clip, sourceStartMs = first.startMs, sourceEndMs = first.endMs),
                        invalidReason = invalid
                    )
                }
                val visualAdjusted = abs(clip.brightness) > FLOAT_EPS || abs(clip.contrast - 1f) > FLOAT_EPS ||
                    abs(clip.saturation - 1f) > FLOAT_EPS || abs(clip.vignette) > FLOAT_EPS ||
                    clip.rotationDeg != 0 || clip.mirrorHorizontal || abs(clip.scaleZoom - 1f) > FLOAT_EPS ||
                    (clip.kenBurnsMode.isNotBlank() && clip.kenBurnsMode != "NONE") ||
                    clip.audioFadeInMs > 0L || clip.audioFadeOutMs > 0L
                if (visualAdjusted) {
                    entries += entry(
                        id = "edit.visual.${clip.id}",
                        stage = JourneyStage.SELECTION,
                        grade = JourneyEvidenceGrade.OBSERVED,
                        title = "画面 / 音频附加调整（当前保存值）",
                        detail = "片段 #${clip.id}：亮度 ${clip.brightness} / 对比度 ${clip.contrast} / 饱和度 ${clip.saturation} / 暗角 ${clip.vignette} / 旋转 ${clip.rotationDeg}° / 镜像 ${clip.mirrorHorizontal} / 缩放 ${clip.scaleZoom} / 运镜 ${clip.kenBurnsMode} / 淡入 ${clip.audioFadeInMs}ms / 淡出 ${clip.audioFadeOutMs}ms；未记录修改时间与来源。",
                        evidence = "clip.brightness / contrast / saturation / vignette / rotationDeg / mirrorHorizontal / scaleZoom / kenBurnsMode / audioFadeInMs / audioFadeOutMs",
                        clipRef = clip.id,
                        locator = loc,
                        invalidReason = invalid
                    )
                }
                if (clip.userLocked) entries += lockedEntry(clip)
            }
            if (entries.isEmpty()) {
                return JourneySection(
                    key = "edits",
                    title = "用户修改（当前保存值，操作来源未记录）",
                    entries = emptyList(),
                    notRecordedReason = "暂无记录：当前片段均为默认参数，未观察到非默认保存值（不推断是否发生过修改）"
                )
            }
            return JourneySection(
                key = "edits",
                title = "用户修改（当前保存值，操作来源未记录）",
                entries = entries.distinctBy { it.id },
                summary = "只描述当前保存值；不推断操作来源、操作人或修改时间"
            )
        }

        private fun sectionCompare(): JourneySection {
            val report = input.decisionReport
                ?: return JourneySection(
                    key = "compare",
                    title = "版本对比记录（只读快照差异）",
                    entries = emptyList(),
                    notRecordedReason = "暂无记录：未提供版本对比记录（从版本对比页打开可查看当前 A/B 两版差异）"
                )
            if (report.items.isEmpty()) {
                return JourneySection(
                    key = "compare",
                    title = "版本对比记录（只读快照差异）",
                    entries = emptyList(),
                    summary = report.summaryLine,
                    notRecordedReason = "暂无记录：两版快照未发现差异（换画面、逐句字幕时间轴等未保存字段无法还原，不据此断言两版成片完全相同）"
                )
            }
            val entries = report.items.map { compareEntry(it) }
            return JourneySection(
                key = "compare",
                title = "版本对比记录（只读快照差异）",
                entries = entries.distinctBy { it.id },
                summary = "A「${report.leftName}」→ B「${report.rightName}」：${report.summaryLine}"
            )
        }

        private fun sectionVerification(): JourneySection {
            val entries = mutableListOf<JourneyEntry>()
            // 事实（事实行本身是核对记录）
            input.facts.forEach { entries += factEntry(it) }
            // 原意检查
            val report = validMeaningReport()
            if (report == null) {
                entries += entry(
                    id = "meaning.not_run",
                    stage = JourneyStage.DECISION,
                    grade = JourneyEvidenceGrade.OBSERVED,
                    title = "原意检查：尚未运行（未检查，不写成通过）",
                    detail = "当前没有该工程有效的原意检查报告；这不代表原意没有变化，也不代表已通过。",
                    evidence = "meaningReport 缺失 / generatedAtMs<=0 / projectId 不匹配"
                )
            } else {
                entries += entry(
                    id = "meaning.run",
                    stage = JourneyStage.DECISION,
                    grade = JourneyEvidenceGrade.TIMESTAMPED,
                    title = "原意检查已运行（规则引擎，只读）",
                    detail = "核对 ${report.evaluatedUtteranceCount} 句；待核对 ${report.findings.size} 条（高风险 ${report.highRiskCount} / 中风险 ${report.mediumRiskCount} / 低风险 ${report.lowRiskCount} / 仅提示 ${report.infoCount}）；已人工确认 ${report.skippedCount} 条；失效确认 ${report.staleDecisionCount} 条。",
                    evidence = "meaningReport.generatedAtMs=${report.generatedAtMs} / projectId=${report.projectId} / evaluatedUtteranceCount=${report.evaluatedUtteranceCount} / findings=${report.findings.size} / skippedFindings=${report.skippedFindings.size}",
                    timestampMs = report.generatedAtMs,
                    timestampBasis = "meaningReport.generatedAtMs"
                )
                val sorted = report.sortedFindings()
                sorted.take(MEANING_FINDING_LIMIT).forEach { entries += meaningFindingEntry(it, report) }
                if (sorted.size > MEANING_FINDING_LIMIT) {
                    entries += entry(
                        id = "meaning.findings.truncated",
                        stage = JourneyStage.DECISION,
                        grade = JourneyEvidenceGrade.OBSERVED,
                        title = "另有 ${sorted.size - MEANING_FINDING_LIMIT} 条原意提示未在此逐条展开",
                        detail = "本页最多逐条展示 $MEANING_FINDING_LIMIT 条原意提示；完整列表请打开原意检查。",
                        evidence = "meaningReport.findings.size=${sorted.size} > 展示上限 $MEANING_FINDING_LIMIT",
                        anonTitle = "另有原意提示未逐条展开（数量见 evidence）",
                        anonDetail = "findings=${sorted.size} / 展示上限=$MEANING_FINDING_LIMIT"
                    )
                }
                report.skippedFindings.filter { it.decisionKind != null }.forEach { entries += meaningDecisionEntry(it, report) }
            }
            if (entries.isEmpty()) {
                return JourneySection(
                    key = "verification",
                    title = "核对与原意检查",
                    entries = emptyList(),
                    notRecordedReason = "暂无记录：没有事实核对条目，原意检查也尚未运行（未检查不写成通过）"
                )
            }
            val verified = input.facts.count { isEffectivelyVerified(it) }
            val pending = input.facts.count { FactConflictState.fromNameSafe(it.conflictState) == FactConflictState.PENDING }
            val summary = "事实已核对 $verified / 共 ${input.facts.size} 项（待裁决冲突 $pending）" +
                if (report != null) " · 原意检查已运行：待核对 ${report.findings.size} 条 / 已确认 ${report.skippedCount} 条" else " · 原意检查尚未运行"
            return JourneySection(
                key = "verification",
                title = "核对与原意检查",
                entries = entries.distinctBy { it.id },
                summary = summary
            )
        }

        private fun sectionAiSuggestions(): JourneySection {
            val entries = mutableListOf<JourneyEntry>()
            val p = project
            if (p != null && isPlanEngineRecorded(p.lastPlanEngine)) {
                intentEntries().firstOrNull { it.id == "intent.plan" }?.let { entries += it }
            }
            clips.sortedWith(compareBy({ it.timelineOrder }, { it.id }))
                .filter { it.engineTag.isNotBlank() }
                .forEach { entries += autoTagEntry(it) }
            input.telemetry.sortedWith(compareByDescending<com.cuelens.app.data.TelemetryRecordEntity> { it.timestampMs }.thenByDescending { it.id })
                .take(TELEMETRY_LIMIT)
                .forEach { t ->
                    entries += entry(
                        id = "telemetry.${t.id}",
                        stage = JourneyStage.CAPTURE,
                        grade = JourneyEvidenceGrade.AI_SUGGESTION,
                        title = "引擎执行记录：${t.taskType.ifBlank { "未分类任务" }} · ${t.engineLabel.ifBlank { "未标注引擎" }}",
                        detail = "端侧耗时 ${t.edgeLatencyMs} ms / 云端耗时 ${t.cloudLatencyMs} ms；原始视频 ${t.rawVideoBytes} B / 上云 ${t.cloudPayloadBytes} B；工具步数 ${t.toolStepsCount}；记录时间 ${fmtDateTime(t.timestampMs)}。仅说明引擎执行过，不推断建议是否被采纳，也不采集 note 原文。",
                        evidence = "telemetry.id=${t.id} / timestampMs=${t.timestampMs} / taskType=${t.taskType} / engineLabel=${t.engineLabel} / edgeLatencyMs=${t.edgeLatencyMs} / cloudLatencyMs=${t.cloudLatencyMs} / cloudPayloadBytes=${t.cloudPayloadBytes} / toolStepsCount=${t.toolStepsCount}",
                        timestampMs = t.timestampMs.takeIf { it > 0L },
                        timestampBasis = "telemetry.timestampMs",
                        anonTitle = "引擎执行记录（任务与引擎标签匿名）",
                        anonDetail = "telemetry.id=${t.id} / timestampMs=${t.timestampMs} / edgeLatencyMs=${t.edgeLatencyMs} / cloudLatencyMs=${t.cloudLatencyMs} / cloudPayloadBytes=${t.cloudPayloadBytes} / toolStepsCount=${t.toolStepsCount}",
                        anonEvidence = "telemetry.id=${t.id} / timestampMs=${t.timestampMs} / edgeLatencyMs=${t.edgeLatencyMs} / cloudLatencyMs=${t.cloudLatencyMs} / cloudPayloadBytes=${t.cloudPayloadBytes} / toolStepsCount=${t.toolStepsCount}（任务与引擎标签原文匿名）"
                    )
                }
            if (entries.isEmpty()) {
                return JourneySection(
                    key = "ai_suggestions",
                    title = "AI / 引擎建议与执行记录",
                    entries = emptyList(),
                    notRecordedReason = "暂无记录：没有编排引擎标签、自动标签或遥测执行记录（不推断 AI 参与）"
                )
            }
            return JourneySection(
                key = "ai_suggestions",
                title = "AI / 引擎建议与执行记录",
                entries = entries.distinctBy { it.id },
                summary = "引擎标签、自动标签与遥测记录单独列示；不据此推断建议已被采纳"
            )
        }

        private fun sectionConfirmations(): JourneySection {
            val entries = mutableListOf<JourneyEntry>()
            input.facts.filter { isEffectivelyVerified(it) || isAdjudicated(it) }.forEach { entries += factEntry(it) }
            validMeaningReport()?.skippedFindings?.filter { it.decisionKind != null }?.forEach { entries += meaningDecisionEntry(it, validMeaningReport()!!) }
            clips.sortedWith(compareBy({ it.timelineOrder }, { it.id })).forEach { clip ->
                if (clip.userLocked) entries += lockedEntry(clip)
                if (clip.userShotType != null || clip.userQualityLabel != null) entries += humanCorrectionEntry(clip)
            }
            input.extras.quoteAssociations.forEach { entries += quoteAssociationEntry(it) }
            if (entries.isEmpty()) {
                return JourneySection(
                    key = "confirmations",
                    title = "人工确认记录",
                    entries = emptyList(),
                    notRecordedReason = "暂无记录：没有已记录的人工确认（未核对 / 未确认不写成已通过）"
                )
            }
            return JourneySection(
                key = "confirmations",
                title = "人工确认记录",
                entries = entries.distinctBy { it.id },
                summary = "只列有记录的人工确认；有时间字段的显示时间，没有时间字段的不补造时间"
            )
        }

        private fun sectionHistoryAndVersions(): JourneySection {
            val entries = mutableListOf<JourneyEntry>()
            val hasHistory = input.historySummaries.isNotEmpty() || input.undoCount > 0 || input.redoCount > 0
            val p = project
            if (hasHistory) {
                entries += entry(
                    id = "history.state",
                    stage = JourneyStage.SELECTION,
                    grade = JourneyEvidenceGrade.OBSERVED,
                    title = "时间线撤销栈（本次会话内存）",
                    detail = "可撤销 ${input.undoCount.coerceAtLeast(0)} 步 / 可重做 ${input.redoCount.coerceAtLeast(0)} 步（canUndo=${input.canUndo} / canRedo=${input.canRedo}）；撤销栈不落盘，重开应用后不保留。",
                    evidence = "undoCount=${input.undoCount} / redoCount=${input.redoCount} / canUndo=${input.canUndo} / canRedo=${input.canRedo}（内存状态，无时间戳）"
                )
                input.historySummaries.sortedWith(compareBy({ it.index }, { it.id })).forEach { h ->
                    entries += entry(
                        id = "history.${h.id}",
                        stage = JourneyStage.SELECTION,
                        grade = if (h.timestampMs > 0L) JourneyEvidenceGrade.TIMESTAMPED else JourneyEvidenceGrade.OBSERVED,
                        title = "时间线历史：${h.label.ifBlank { "编辑操作" }}",
                        detail = when {
                            h.isCurrent -> "当前所处步骤（可撤销至此前状态）"
                            h.isFuture -> "已撤销，可重做"
                            else -> "已生效步骤"
                        } + if (h.timestampMs > 0L) "；操作时间 ${fmtDateTime(h.timestampMs)}（仅表示撤销栈内的操作时刻，不推断操作内容细节）。" else "；无时间戳。",
                        evidence = "historySummaries.id=${h.id} / index=${h.index} / timestampMs=${h.timestampMs} / isCurrent=${h.isCurrent} / isFuture=${h.isFuture}（仅本次会话内存）",
                        timestampMs = h.timestampMs.takeIf { it > 0L },
                        timestampBasis = "historySummaries.timestampMs",
                        anonTitle = "时间线历史步骤 #${h.index}（标签匿名）",
                        anonDetail = "index=${h.index} / timestampMs=${h.timestampMs} / isCurrent=${h.isCurrent} / isFuture=${h.isFuture}；仅本次会话内存"
                    )
                }
            }
            val versions = input.versions.sortedWith(compareBy({ it.createdAt }, { it.id }))
            if (p != null && (versions.isNotEmpty() || input.canRollbackVersionSwitch || hasHistory)) {
                entries += entry(
                    id = "version.state",
                    stage = JourneyStage.OUTCOME,
                    grade = JourneyEvidenceGrade.OBSERVED,
                    title = "当前应用版本与回滚可用性",
                    detail = "当前应用版本：${p.activeVersionName.ifBlank { "未命名" }}；可回滚到切换前：${if (input.canRollbackVersionSwitch) "是（界面状态）" else "否或不可用"}。版本切换 / 回滚本身不写持久时间戳，只有已保存版本有快照保存时间。",
                    evidence = "project.activeVersionName 非空 / canRollbackVersionSwitch=${input.canRollbackVersionSwitch}",
                    anonTitle = "当前应用版本与回滚可用性（版本名匿名）",
                    anonDetail = "project.activeVersionName 非空 / canRollbackVersionSwitch=${input.canRollbackVersionSwitch}；版本切换 / 回滚无持久时间戳"
                )
            }
            versions.forEachIndexed { index, v ->
                entries += entry(
                    id = "version.${v.id}",
                    stage = JourneyStage.OUTCOME,
                    grade = if (v.createdAt > 0L) JourneyEvidenceGrade.TIMESTAMPED else JourneyEvidenceGrade.OBSERVED,
                    title = "已保存版本 #${index + 1}：${v.name}" + if (v.createdAt > 0L) "（快照保存，确有时间戳）" else "（无时间戳）",
                    detail = (if (v.createdAt > 0L) "快照保存于 ${fmtDateTime(v.createdAt)}；" else "") +
                        "依据来源 ${v.basisSource.ifBlank { "未标注" }}" +
                        (if (v.basisSummary.isNotBlank()) "；含依据摘要（应用内查看，匿名不含原文）" else "") +
                        "；仅已保存版本的快照字段可用于版本对比。",
                    evidence = "timelineVersion.id=${v.id} / createdAt=${v.createdAt} / basisSource=${v.basisSource} / snapshotsJson 非空=${v.snapshotsJson.isNotBlank()}",
                    timestampMs = v.createdAt.takeIf { it > 0L },
                    timestampBasis = "timelineVersion.createdAt",
                    anonTitle = "已保存版本 #${index + 1}（版本名与依据匿名）" + if (v.createdAt > 0L) "（确有时间戳）" else "",
                    anonDetail = "timelineVersion.id=${v.id} / createdAt=${v.createdAt} / 快照已保存=${v.snapshotsJson.isNotBlank()}；版本名、依据来源与依据原文匿名",
                    anonEvidence = "timelineVersion.id=${v.id} / createdAt=${v.createdAt} / 快照已保存=${v.snapshotsJson.isNotBlank()}（版本名、依据来源与依据原文匿名）"
                )
            }
            if (entries.isEmpty()) {
                return JourneySection(
                    key = "history_and_versions",
                    title = "撤销 / 重做与版本切换",
                    entries = emptyList(),
                    notRecordedReason = "暂无记录：本次会话没有撤销 / 重做历史，也没有已保存时间线版本（撤销栈仅保存在内存中，重开应用后不保留）"
                )
            }
            return JourneySection(
                key = "history_and_versions",
                title = "撤销 / 重做与版本切换",
                entries = entries.distinctBy { it.id },
                summary = "已保存版本 ${versions.size} 个" + if (hasHistory) " · 撤销栈 ${input.undoCount} / 重做 ${input.redoCount}" else " · 本次会话无撤销历史"
            )
        }

        private fun sectionExport(): JourneySection {
            val entries = outcomeEntries()
            val p = project
            if (entries.isEmpty()) {
                return JourneySection(
                    key = "export",
                    title = "导出状态与成片回执",
                    entries = emptyList(),
                    notRecordedReason = "暂无记录：没有导出或成片结果记录"
                )
            }
            val outPath = input.exportedOutputPath?.trim().orEmpty().ifEmpty { p?.lastExportPath?.trim().orEmpty() }
            val summary = when {
                p == null -> "暂无记录"
                p.firstExportedAt > 0L || outPath.isNotEmpty() ->
                    "已导出：首次导出 ${fmtDateTime(p.firstExportedAt)}；最近成片文件" +
                        when (input.exportFileExists) { true -> "存在"; false -> "已不在原路径"; null -> "存在性未检查" } +
                        "；重复导出次数无持久计数。"
                else -> "尚未导出成片（暂无导出记录）"
            }
            return JourneySection(
                key = "export",
                title = "导出状态与成片回执",
                entries = entries,
                summary = summary
            )
        }

        // -----------------------------------------------------------------
        // 定位辅助
        // -----------------------------------------------------------------

        private fun mediaExists(clip: ClipEntity): Boolean =
            clip.filePath.isNotBlank() && runCatching { input.mediaExists(clip.filePath) }.getOrDefault(false)

        private fun isLocatable(clip: ClipEntity): Boolean =
            clip.includeInEdit && mediaExists(clip) && windowByClip.containsKey(clip.id)

        private fun invalidReasonForClip(clip: ClipEntity): String? = when {
            !clip.includeInEdit -> "片段 #${clip.id} 当前未入剪，成片预览中无法定位"
            !mediaExists(clip) -> "片段 #${clip.id} 媒体文件缺失，无法在成片预览中定位"
            !windowByClip.containsKey(clip.id) -> "片段 #${clip.id} 缺少可用的成片窗口，无法定位"
            else -> null
        }

        private fun locatorForClip(
            clip: ClipEntity,
            sourceStartMs: Long? = null,
            sourceEndMs: Long? = null,
            globalOverride: Pair<Long, Long>? = null,
            sideHint: String = "A"
        ): JourneyLocator? {
            if (invalidReasonForClip(clip) != null) return null
            val win = windowByClip[clip.id] ?: return null
            val globalStart = globalOverride?.first ?: sourceStartMs?.let { win.sourceToGlobalMs(it) } ?: win.globalStartMs
            val globalEnd = globalOverride?.second ?: sourceEndMs?.let { win.sourceToGlobalMs(it) } ?: win.globalEndMs
            val label = buildString {
                append("片段 #${clip.id} · 成片 ${fmtMs(globalStart)}–${fmtMs(globalEnd.coerceAtLeast(globalStart))}")
                append("（第 ${win.clipIndex + 1} 段，${fmtMs(win.globalStartMs)}–${fmtMs(win.globalEndMs)}）")
            }
            return JourneyLocator(
                clipId = clip.id,
                sourceStartMs = sourceStartMs,
                sourceEndMs = sourceEndMs,
                globalStartMs = globalStart,
                globalEndMs = globalEnd.coerceAtLeast(globalStart),
                sideHint = sideHint,
                label = label
            )
        }

        private fun quoteLocator(quote: JourneyQuote): JourneyLocator? {
            if (quote.status != JourneyQuoteStatus.IN_TIMELINE) return null
            val clip = clipById[quote.clipId] ?: return null
            if (invalidReasonForClip(clip) != null) return null
            val win = windowByClip[clip.id] ?: return null
            val sourceStart = quote.sourceStartMs
            val sourceEnd = quote.sourceEndMs
            val globalStart = quote.timelineStartMs ?: win.globalStartMs
            val globalEnd = quote.timelineEndMs ?: win.globalEndMs
            return JourneyLocator(
                clipId = clip.id,
                sourceStartMs = sourceStart,
                sourceEndMs = sourceEnd,
                globalStartMs = globalStart,
                globalEndMs = globalEnd.coerceAtLeast(globalStart),
                sideHint = "A",
                label = "本句 · 片段 #${clip.id} · 成片 ${fmtMs(globalStart)}–${fmtMs(globalEnd.coerceAtLeast(globalStart))}"
            )
        }

        private fun quoteInvalidReason(quote: JourneyQuote): String? {
            return when (quote.status) {
                JourneyQuoteStatus.IN_TIMELINE -> {
                    val clip = clipById[quote.clipId] ?: return "片段已不在当前工程"
                    invalidReasonForClip(clip)
                }
                JourneyQuoteStatus.CUT_AWAY -> "本句已被剪掉：时间码落在片段取景窗口外，成片预览中无法定位"
                JourneyQuoteStatus.CLIP_EXCLUDED -> "所在片段当前未入剪，成片预览中无法定位"
                JourneyQuoteStatus.MEDIA_MISSING -> "所在片段媒体文件缺失，无法在成片预览中定位"
            }
        }

        // -----------------------------------------------------------------
        // 小工具
        // -----------------------------------------------------------------

        private fun entry(
            id: String,
            stage: JourneyStage,
            grade: JourneyEvidenceGrade,
            title: String,
            detail: String,
            evidence: String,
            clipRef: Long? = null,
            timestampMs: Long? = null,
            timestampBasis: String = "",
            locator: JourneyLocator? = null,
            invalidReason: String? = null,
            anonTitle: String? = null,
            anonDetail: String? = null,
            anonEvidence: String? = null
        ): JourneyEntry {
            val ts = timestampMs?.takeIf { it > 0L }
            return JourneyEntry(
                id = id,
                stage = stage,
                grade = grade,
                title = title,
                detail = detail,
                evidence = evidence,
                clipRef = clipRef,
                timestampMs = ts,
                timestampBasis = if (ts != null) timestampBasis else "",
                locator = locator,
                invalidReason = if (locator == null) invalidReason else null,
                anonTitle = anonTitle,
                anonDetail = anonDetail,
                anonEvidence = anonEvidence
            )
        }

        private fun isEffectivelyVerified(fact: FactCheckEntity): Boolean {
            val state = FactConflictState.fromNameSafe(fact.conflictState)
            return fact.verified && state != FactConflictState.PENDING && state != FactConflictState.UNDETERMINED
        }

        private fun isAdjudicated(fact: FactCheckEntity): Boolean {
            val state = FactConflictState.fromNameSafe(fact.conflictState)
            return state == FactConflictState.ADOPTED_VOICE || state == FactConflictState.ADOPTED_VISUAL
        }
    }

    // ---------------------------------------------------------------------
    // 静态工具（供界面与测试复用）
    // ---------------------------------------------------------------------

    private fun isPlanEngineRecorded(raw: String?): Boolean {
        val t = raw?.trim().orEmpty()
        return t.isNotEmpty() && t != "尚未编排"
    }

    private fun clampSpeed(speed: Float): Float = speed.coerceIn(0.5f, 2.0f)

    private fun shotLabel(raw: String?): String {
        val safe = raw?.trim().orEmpty()
        if (safe.isEmpty()) return "未标注"
        val type = ShotType.entries.firstOrNull { it.name == safe }
        return if (type != null) type.label else safe
    }

    private fun narrativeLabel(raw: String?): String {
        val safe = raw?.trim().orEmpty()
        if (safe.isEmpty()) return "未标注"
        val style = NarrativeStyle.entries.firstOrNull { it.name == safe }
        return if (style != null) "${style.displayName}（$safe）" else safe
    }

    private fun mediaSourceLabel(raw: String?): String {
        val safe = raw?.trim().orEmpty()
        return when (safe) {
            "", "CAMERA_VIDEO" -> if (safe.isEmpty()) "未标注" else "相机拍摄"
            "ALBUM_IMPORT", "ALBUM", "GALLERY_IMPORT" -> "相册导入"
            "LAN_RELAY", "RELAY" -> "局域网接力"
            else -> safe
        }
    }

    private fun factSourceLabel(raw: String?): String = when (raw?.trim().orEmpty()) {
        FactSourceTypes.VOICE -> "口述"
        FactSourceTypes.VISUAL_OCR -> "画面 OCR"
        FactSourceTypes.MANUAL -> "人工录入 / 修正"
        "" -> "未标注"
        else -> raw?.trim().orEmpty()
    }

    private fun excerpt(text: String, max: Int): String {
        val flat = text.replace(Regex("\\s+"), " ").trim()
        return if (flat.length <= max) flat else flat.take(max) + "…"
    }

    fun fmtMs(ms: Long): String = CreatorDecisionLogic.fmtMs(ms)

    fun fmtSpeed(speed: Float): String = String.format(Locale.US, "%.2fx", speed)

    private fun fmtGain(gain: Float): String = String.format(Locale.US, "%.2fx", gain)

    fun fmtDateTime(ms: Long): String {
        if (ms <= 0L) return "未知"
        return runCatching { SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(ms)) }.getOrDefault("未知")
    }

    fun fmtDateTimeUtc(ms: Long): String {
        if (ms <= 0L) return "未知"
        return runCatching {
            SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).apply {
                timeZone = java.util.TimeZone.getTimeZone("UTC")
            }.format(Date(ms)) + " UTC"
        }.getOrDefault("未知")
    }

    private fun formatBytes(bytes: Long?): String {
        if (bytes == null || bytes < 0L) return "未知"
        if (bytes < 1024L) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024.0) return String.format(Locale.US, "%.1f KB", kb)
        val mb = kb / 1024.0
        if (mb < 1024.0) return String.format(Locale.US, "%.1f MB", mb)
        return String.format(Locale.US, "%.2f GB", mb / 1024.0)
    }
}
