package com.cuelens.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.style.TextOverflow
import com.cuelens.app.camera.StableRangeMode
import com.cuelens.app.camera.StableRangeRecord
import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.SubtitleCueEntity
import com.cuelens.app.highlight.formatEventTime
import com.cuelens.app.model.ClipTransition
import com.cuelens.app.model.ExportAspectRatio
import com.cuelens.app.model.PostShootGapReport
import com.cuelens.app.quote.QuotePictureEngine
import com.cuelens.app.quote.QuoteReshootEngine
import com.cuelens.app.quote.QuoteReshootPictureEngine
import com.cuelens.app.quote.replacementPreview
import com.cuelens.app.replace.PictureReplacementAssociation
import com.cuelens.app.replace.ReplacementIssueCode
import com.cuelens.app.reshoot.GuidedReshoot
import com.cuelens.app.reshoot.ReshootInsertSlot
import com.cuelens.app.ui.components.CueAlertDialog
import com.cuelens.app.ui.components.CueChoiceChips
import com.cuelens.app.ui.components.CueDialogTitle
import com.cuelens.app.ui.components.CuePrimaryButton
import com.cuelens.app.ui.components.CueSecondaryButton
import com.cuelens.app.ui.components.CueTextAction
import com.cuelens.app.ui.components.StableRangeControlPanel
import com.cuelens.app.ui.components.VideoClipPreviewPlayer
import com.cuelens.app.ui.components.rememberStableRangePreviewState
import com.cuelens.app.ui.theme.CueColors
import java.io.File

@Composable
internal fun GuidedReshootDialog(
    task: GuidedReshoot,
    clips: List<ClipEntity>,
    isSaving: Boolean,
    /** 任务卡 05：用户确认时附带所选源媒体毫秒区间 `[rangeStartMs, rangeEndMs)`；整段为 null。 */
    onApply: (replace: Boolean, rangeStartMs: Long?, rangeEndMs: Long?) -> Unit,
    onRetry: () -> Unit,
    onClose: () -> Unit,
    onSelectInsertSlot: (ReshootInsertSlot?) -> Unit = {},
    /** 任务卡 05：候选片段的带时间码字幕（口述连续性选择依据）与稳定区间轻量证据读取。 */
    subtitles: List<SubtitleCueEntity> = emptyList(),
    stableRecordLookup: (ClipEntity) -> StableRangeRecord? = { null },
    /** P03：返回核对给出的新拍素材脱敏核实状态（false 时在弹窗内明确提示，不宣称已核实）。 */
    redactionVerified: Boolean = true,
    /** R12：同一工程已有的换画面关联（只读校验重叠 / 幂等；确认前不写）。 */
    existingPictureAssociations: List<PictureReplacementAssociation> = emptyList(),
    /** R12：敏感信息自动脱敏总开关（与换画面 / 导出同一门禁口径）。 */
    sensitiveRedactionEnabled: Boolean = true,
    /** R12：只换画面预览使用的成片画幅。 */
    aspectRatio: ExportAspectRatio = ExportAspectRatio.ORIGINAL,
    /**
     * R12：独立的「只换画面 · 保留原声」确认回调（不经过 P03 的 `replace` 布尔值，不改变插入路径语义）。
     * 传入补片当前选中的源范围 `[sourceStartMs, sourceEndMs)`。
     */
    onApplyPictureReplacement: (sourceStartMs: Long, sourceEndMs: Long) -> Unit = { _, _ -> }
) {
    val quote = task.quote
    var replace by remember(task.candidateId, quote) { mutableStateOf(false) }
    var pictureMode by remember(task.candidateId, quote) { mutableStateOf(false) }
    var showSlotPicker by remember(task.candidateId, task.insertSlot) { mutableStateOf(false) }
    val canUseOriginal = remember(task, clips) { task.originalPositionStillValid(clips) }
    val replacePosition = task.position(clips, replace = true)
    val insertionPosition = task.position(clips, replace = false)
    val canReplace = replacePosition != null && quote == null
    val useReplacement = replace && canReplace
    val position = if (useReplacement) replacePosition else insertionPosition
    val preview = remember(task, clips, useReplacement) { task.preview(clips, useReplacement) }
    val candidate = preview.firstOrNull { it.id == task.candidateId }
    val candidateRecord = remember(candidate?.id, candidate?.filePath, candidate?.durationMs) {
        candidate?.let(stableRecordLookup)
    }
    val candidateCues = remember(candidate?.id, subtitles) {
        candidate?.let { c -> subtitles.filter { it.clipId == c.id && it.projectId == c.projectId } }.orEmpty()
    }
    // 任务卡 05：先接补拍确认页 ——「整段 / 推荐区间」切换、循环试看、时长差与原因、手动调整；确认后才写入时间线。
    val rangeState = if (candidate != null) {
        rememberStableRangePreviewState(
            clip = candidate,
            record = candidateRecord,
            cues = candidateCues,
            initialMode = StableRangeMode.RECOMMENDED,
            wholeSource = false,
            ignoreTrim = false
        )
    } else {
        null
    }
    val includedForPicker = remember(clips, task.candidateId) {
        clips.filter { it.includeInEdit && it.id != task.candidateId }
    }
    val quoteScope = remember(quote?.quoteText) { quote?.let { QuoteReshootEngine.analyzeScope(it.quoteText) } }
    val quoteClip = remember(quote?.quoteClipId, clips) { quote?.let { q -> clips.firstOrNull { it.id == q.quoteClipId } } }
    // R12：只换画面仅用于回到原句（quote != null）且有已入库候选；普通补拍保持 P03 之前的插入 / 替换行为不变。
    val pictureModeActive = quote != null && pictureMode && candidate != null
    val rangeSelection = rangeState?.selection
    val picturePlan = if (quote != null && candidate != null && rangeSelection != null) {
        remember(
            task, clips, existingPictureAssociations, quote, candidate.id,
            rangeSelection.startMs, rangeSelection.endMs, sensitiveRedactionEnabled
        ) {
            QuoteReshootPictureEngine.plan(
                task = task,
                clips = clips,
                existingAssociations = existingPictureAssociations,
                sourceStartMs = rangeSelection.startMs,
                sourceEndMs = rangeSelection.endMs,
                nowMs = 0L,
                fileExists = { path -> path.isNotBlank() && runCatching { File(path).let { it.exists() && it.isFile } }.getOrDefault(false) },
                sensitiveRedactionEnabled = sensitiveRedactionEnabled
            )
        }
    } else {
        null
    }
    // R12：复用 07 既有试放（主片目标前后各 1 秒 + 补片仅画面静音 + 原声继续）；临时片段 / 关联绝不写回工程。
    val pictureDraft = picturePlan?.draft
    val pictureSelected = if (rangeState != null && candidate != null) rangeState.previewClip(candidate) else null
    val picturePreview = if (
        pictureModeActive && picturePlan?.canApply == true && pictureDraft != null && quoteClip != null &&
        candidate != null && pictureSelected != null
    ) {
        remember(
            pictureDraft, quoteClip.id, quoteClip.trimStartMs, quoteClip.trimEndMs, quoteClip.speed,
            candidate.id, pictureSelected.trimStartMs, pictureSelected.trimEndMs, candidate.durationMs
        ) {
            replacementPreview(
                main = quoteClip,
                supplement = candidate.copy(
                    trimStartMs = pictureSelected.trimStartMs,
                    trimEndMs = pictureSelected.trimEndMs,
                    includeInEdit = false
                ),
                draft = pictureDraft
            )
        }
    } else {
        null
    }
    val originalPreviewClip = remember(quoteClip, quote?.quoteSourceStartMs, quote?.quoteSourceEndMs) {
        if (quote == null || quoteClip == null) null else {
            val window = QuotePictureEngine.effectiveWindow(quoteClip)
            val duration = quoteClip.durationMs.coerceAtLeast(300L)
            val start = (quote.quoteSourceStartMs ?: window?.startMs ?: 0L)
                .coerceIn(0L, (duration - 300L).coerceAtLeast(0L))
            val end = (quote.quoteSourceEndMs ?: window?.endMs ?: duration)
                .coerceIn(start + 300L, duration)
            quoteClip.copy(
                trimStartMs = start,
                trimEndMs = end,
                includeInEdit = true,
                transitionType = ClipTransition.NONE.name,
                volumeGain = 1f
            )
        }
    }
    CueAlertDialog(
        onDismissRequest = { if (!isSaving) onClose() },
        title = { CueDialogTitle("预览补拍", subtitle = task.title) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                when {
                    pictureModeActive -> Text("只换画面 · 保留原声：只替换原句目标时段的画面（补片静音），主片原声与时间线不变；确认前不写关联。")
                    useReplacement -> if (preview.size > 1) Text("预览新镜头与相邻片段的衔接。")
                    position == null -> Text("原剪辑位置已变化。可以重新选择插入位置，或仅保留素材（稍后从素材相册选用）。")
                    task.insertSlot != null -> Text("已重新选择插入位置；确认后主时间线才会变动，候选素材在确认前只存于素材库。")
                    preview.size > 1 -> Text("预览新镜头与相邻片段的衔接。")
                }
                // 任务卡 06：补拍任务带上分镜与任务标识；候选先挂起待预览，仅确认后才写入时间线并消除对应缺口。
                if (quote == null && (task.taskId.isNotBlank() || task.title.isNotBlank())) {
                    Text(
                        text = "补拍任务标识：${task.taskId.ifBlank { "（旧任务无标识）" }} · 分镜：${task.title.ifBlank { "未指定" }}。" +
                            "候选在确认前只存于素材库；确认后才写入时间线并消除对应缺口，选择「仅存素材」不算已拍。",
                        fontSize = 11.sp,
                        lineHeight = 15.sp,
                        color = CueColors.InkSecondary
                    )
                }
                // P03：回到原句 —— 记录的原句上下文、范围 / 示意 / 扩大范围风险，以及新旧画面对照。
                if (quote != null) {
                    val kindLabel = if (quote.quoteCueId != null) "字幕 #${quote.quoteCueId}" else "片段级"
                    val sourceStart = quote.quoteSourceStartMs?.let { formatEventTime(it) } ?: "—"
                    val sourceEnd = quote.quoteSourceEndMs?.let { formatEventTime(it) } ?: "—"
                    Text(
                        text = "回到原句：「${quote.quoteText.take(28)}」（$kindLabel · 主片 #${quote.quoteClipId} · 源 $sourceStart–$sourceEnd）",
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = CueColors.InkPrimary
                    )
                    quoteScope?.let { scope ->
                        Text(
                            text = "示意：${scope.illustrativeNote}\n范围：${scope.scopeLabel}\n${scope.rangeRisk}",
                            fontSize = 11.sp,
                            lineHeight = 15.sp,
                            color = CueColors.AccentAmberInk
                        )
                    }
                    Text(
                        text = if (pictureModeActive) {
                            "只换画面 · 保留原声：确认前不会改动时间线、不写关联；确认后只写入一条换画面关联（主片原声、字幕与成片总时长不变，补片保持未入剪、只用自身脱敏框），可撤销一次。取消或仅存素材会保留新拍素材并回到原句。"
                        } else {
                            "确认前不会改动时间线；确认后只新增一次，补片静音（不混入新拍原声），可撤销。取消或仅存素材会保留新拍素材并回到原句。"
                        },
                        fontSize = 11.sp,
                        lineHeight = 15.sp,
                        color = CueColors.InkSecondary
                    )
                    if (originalPreviewClip != null && candidate != null) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text("原句画面（原声）", fontSize = 11.sp, color = CueColors.InkSecondary)
                                key(originalPreviewClip.id, originalPreviewClip.trimStartMs, originalPreviewClip.trimEndMs) {
                                    VideoClipPreviewPlayer(
                                        clip = originalPreviewClip,
                                        modifier = Modifier.fillMaxWidth().height(110.dp),
                                        loopSingleClip = false,
                                        fillParentHeight = true,
                                        holdOriginalEnabled = false
                                    )
                                }
                            }
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(if (pictureModeActive) "静音补片（仅画面 · 未入剪）" else "新拍画面（静音 · 仅示意）", fontSize = 11.sp, color = CueColors.InkSecondary)
                                key(candidate.id, candidate.trimStartMs, candidate.trimEndMs) {
                                    VideoClipPreviewPlayer(
                                        clip = candidate.copy(includeInEdit = true, volumeGain = 0f),
                                        modifier = Modifier.fillMaxWidth().height(110.dp),
                                        loopSingleClip = false,
                                        fillParentHeight = true,
                                        holdOriginalEnabled = false,
                                        muted = true
                                    )
                                }
                            }
                        }
                    }
                    if (!redactionVerified) {
                        Text(
                            text = "脱敏未核实：新拍素材尚未完成敏感信息扫描，未宣称已脱敏；确认前请先在剪辑台核对。",
                            fontSize = 11.sp,
                            lineHeight = 15.sp,
                            color = CueColors.AccentCoralInk
                        )
                    }
                    // R12：原句试听页的独立第三选项；默认仍是「插入片段」，点选后切换为「只换画面 · 保留原声」。
                    if (candidate != null) {
                        CueChoiceChips(
                            options = listOf(false, true),
                            selected = pictureMode,
                            onSelect = { next ->
                                if (!isSaving && next != pictureMode) {
                                    pictureMode = next
                                    showSlotPicker = false
                                }
                            },
                            label = { if (it) QuoteReshootPictureEngine.ACTION_LABEL else QuoteReshootPictureEngine.INSERT_LABEL },
                            columns = 2
                        )
                    }
                }
                if (candidate != null && rangeState != null) {
                    val previewCandidate = rangeState.previewClip(candidate)
                    val previewForPlayer = remember(preview, previewCandidate, quote) {
                        preview.map { clip ->
                            if (clip.id != candidate.id) clip else if (quote != null) {
                                // P03：试放中新拍补片静音，原句所在片段仍播原声。
                                previewCandidate.copy(volumeGain = 0f)
                            } else previewCandidate
                        }
                    }
                    if (pictureModeActive) {
                        // R12：只换画面校验结果与预览（复用 07 校验 / 映射 / 试放）。不通过时给出原因与退路，绝不暗中改成插入。
                        val plan = picturePlan
                        if (plan != null) {
                            plan.summaryLines.forEach { line ->
                                Text(line, fontSize = 11.sp, lineHeight = 15.sp, color = CueColors.InkPrimary)
                            }
                            if (plan.alreadyApplied) {
                                Text(plan.reason ?: "已按只换画面生效，不重复写入。", fontSize = 11.sp, lineHeight = 15.sp,
                                    fontWeight = FontWeight.SemiBold, color = CueColors.AccentEmerald)
                            } else if (plan.canApply) {
                                Text(
                                    text = "只换画面校验通过：目标时段在主片有效范围内且与已有换画面不重叠；补片范围够长；" +
                                        "确认后只写一条关联，补片仍保持未入剪，主片原声、字幕与成片总时长不变。",
                                    fontSize = 11.sp, lineHeight = 15.sp, color = CueColors.AccentEmerald
                                )
                            } else {
                                plan.issues.forEach { issue ->
                                    Text("· ${issue.message}", fontSize = 11.sp, lineHeight = 15.sp, color = CueColors.AccentCoralInk)
                                }
                                if (plan.reason != null && plan.issues.isEmpty()) {
                                    Text("· ${plan.reason}", fontSize = 11.sp, lineHeight = 15.sp, color = CueColors.AccentCoralInk)
                                }
                                if (plan.hasIssue(ReplacementIssueCode.SUPPLEMENT_TOO_SHORT)) {
                                    CueSecondaryButton(
                                        text = "补片改用「整段」（先看能否覆盖目标时段）",
                                        onClick = { rangeState.selectMode(StableRangeMode.WHOLE) },
                                        compact = true,
                                        enabled = !isSaving
                                    )
                                }
                                Text("退路（不会自动切换）：", fontSize = 11.sp, lineHeight = 15.sp, fontWeight = FontWeight.SemiBold, color = CueColors.InkPrimary)
                                plan.fallbacks.forEach { fallback ->
                                    Text("· $fallback", fontSize = 10.sp, lineHeight = 14.sp, color = CueColors.InkSecondary)
                                }
                            }
                            val previewMapping = picturePreview
                            if (plan.canApply && previewMapping?.mainClip != null) {
                                key(
                                    previewMapping.associationId, previewMapping.mainClip.trimStartMs,
                                    previewMapping.mainClip.trimEndMs, previewMapping.effectiveSourceStartMs,
                                    previewMapping.effectiveSourceEndMs
                                ) {
                                    VideoClipPreviewPlayer(
                                        clip = previewMapping.mainClip,
                                        playlistClips = listOf(previewMapping.mainClip),
                                        subtitleCues = subtitles.filter {
                                            it.clipId == previewMapping.mainClipId && it.projectId == task.projectId
                                        },
                                        pictureReplacements = listOf(previewMapping),
                                        sensitiveRedactionEnabled = sensitiveRedactionEnabled,
                                        aspectRatio = aspectRatio,
                                        modifier = Modifier.fillMaxWidth().height(154.dp),
                                        compactReplacementPreview = true,
                                        defaultFullSequence = true,
                                        holdOriginalEnabled = false,
                                        fillParentHeight = true
                                    )
                                }
                                Text(
                                    text = "试放（只换画面 · 保留原声）：为便于对照，仅试放目标时段前后各约 1 秒的主片原声；进入目标时段时叠加静音补片画面。" +
                                        "试放片段与关联只留在弹窗内，确认前不写回工程。",
                                    fontSize = 11.sp, lineHeight = 15.sp, color = CueColors.InkSecondary
                                )
                            } else {
                                Text(
                                    text = "当前无法试放只换画面" + (plan.reason?.let { "：$it" } ?: "") +
                                        "；上方「原句画面（原声）」与「静音补片」可对照查看，调整补片范围或改选退路后再试。",
                                    fontSize = 11.sp, lineHeight = 15.sp, color = CueColors.AccentCoralInk
                                )
                            }
                            Text(
                                text = "补片范围（用于只换画面，静音 1×）：可切换「整段 / 推荐区间」、循环试看并查看时长差与原因；推荐不会自动应用，也不会覆盖源文件。",
                                fontSize = 11.sp,
                                lineHeight = 15.sp,
                                color = CueColors.InkSecondary
                            )
                        }
                    } else {
                        if (quote == null) {
                            Text(
                                text = "任务卡 05 · 稳定区间（源媒体毫秒 [起点, 终点)，已按录制起点与实际文件时长校准）：" +
                                    "可切换「整段 / 推荐区间」、循环试看并查看时长差与原因；证据不足时可手动调整。" +
                                    "推荐不会自动应用，也不会覆盖源文件。",
                                fontSize = 11.sp,
                                lineHeight = 15.sp,
                                color = CueColors.InkSecondary
                            )
                        } else {
                            Text(
                                text = "试放（新拍补片静音）：可切换「整段 / 推荐区间」、循环试看并查看时长差与原因；推荐不会自动应用，也不会覆盖源文件。",
                                fontSize = 11.sp,
                                lineHeight = 15.sp,
                                color = CueColors.InkSecondary
                            )
                        }
                        key(useReplacement, previewCandidate.trimStartMs, previewCandidate.trimEndMs, rangeState.loopPreview) {
                            VideoClipPreviewPlayer(
                                clip = previewCandidate,
                                modifier = Modifier.fillMaxWidth().height(154.dp),
                                playlistClips = previewForPlayer,
                                showSequenceToggle = preview.size > 1,
                                defaultFullSequence = preview.size > 1,
                                loopSingleClip = rangeState.loopPreview,
                                fillParentHeight = true,
                                holdOriginalEnabled = false
                            )
                        }
                    }
                    StableRangeControlPanel(
                        state = rangeState,
                        showLoopToggle = true,
                        showManualAdjust = true,
                        showApplyButton = false,
                        maxReasons = 5,
                        footerHint = when {
                            pictureModeActive -> "确认下方「确认只换画面（保留原声）」后才会写入一条换画面关联（按所选「${rangeState.selection.mode.label}」从补片取画面，静音 1×；补片仍保持未入剪）；只改关联记录，不覆盖源文件、不改时间线。"
                            useReplacement -> "确认下方「确认替换」后才会按所选「${rangeState.selection.mode.label}」" +
                                "写入候选裁剪（只改裁剪记录，不覆盖源文件）；选择「整段」则保留完整素材。"
                            else -> "确认下方「插入时间线」后才会按所选「${rangeState.selection.mode.label}」" +
                                "写入候选裁剪（只改裁剪记录，不覆盖源文件）；选择「整段」则保留完整素材。"
                        }
                    )
                }
                if (!pictureModeActive && !useReplacement && (!canUseOriginal || task.insertSlot != null)) {
                    CueTextAction(
                        text = if (showSlotPicker) "收起位置选择" else if (task.insertSlot == null) "重新选择插入位置" else "更改插入位置",
                        onClick = { showSlotPicker = !showSlotPicker },
                        enabled = !isSaving
                    )
                    if (showSlotPicker) {
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            if (canUseOriginal && task.insertSlot != null) {
                                CueTextAction(
                                    text = "恢复原位置",
                                    onClick = {
                                        showSlotPicker = false
                                        onSelectInsertSlot(null)
                                    },
                                    enabled = !isSaving
                                )
                            }
                            val startSelected = task.insertSlot == ReshootInsertSlot.TimelineStart
                            CueTextAction(
                                text = if (startSelected) "✓ 片头" else "片头",
                                onClick = {
                                    showSlotPicker = false
                                    onSelectInsertSlot(ReshootInsertSlot.TimelineStart)
                                },
                                enabled = !isSaving
                            )
                            includedForPicker.forEachIndexed { index, clip ->
                                val selected = task.insertSlot == ReshootInsertSlot.AfterClip(clip.id)
                                val shortLabel = clip.voiceNote.ifBlank { clip.subtitleDraft }.trim().take(8).ifBlank { "片段" }
                                CueTextAction(
                                    text = (if (selected) "✓ " else "") + "第 ${index + 1} 段后（$shortLabel）",
                                    onClick = {
                                        showSlotPicker = false
                                        onSelectInsertSlot(ReshootInsertSlot.AfterClip(clip.id))
                                    },
                                    enabled = !isSaving
                                )
                            }
                            val endSelected = task.insertSlot == ReshootInsertSlot.TimelineEnd
                            CueTextAction(
                                text = if (endSelected) "✓ 片尾" else "片尾",
                                onClick = {
                                    showSlotPicker = false
                                    onSelectInsertSlot(ReshootInsertSlot.TimelineEnd)
                                },
                                enabled = !isSaving
                            )
                        }
                    }
                }
                if (canReplace) {
                    CueSecondaryButton(
                        if (useReplacement) "预览插入方案" else "预览替换方案",
                        onClick = { replace = !replace },
                        enabled = !isSaving
                    )
                }
                CueTextAction("重新拍摄", onClick = onRetry, enabled = !isSaving)
            }
        },
        confirmButton = {
            CuePrimaryButton(
                if (pictureModeActive) "确认只换画面（保留原声）"
                else if (useReplacement) "确认替换"
                else if (quote != null) "确认插入（只新增一次）"
                else "插入时间线",
                onClick = {
                    if (pictureModeActive && quote != null && rangeState != null) {
                        // R12：独立回调，不经过 P03 的 replace 布尔值；确认前只读校验。
                        val selected = rangeState.selection
                        onApplyPictureReplacement(selected.startMs, selected.endMs)
                    } else {
                        val range = rangeState?.trimToApply()
                        onApply(useReplacement, range?.first, range?.second)
                    }
                },
                enabled = if (pictureModeActive) {
                    candidate != null && picturePlan?.canApply == true && !isSaving
                } else {
                    candidate != null && position != null && !isSaving
                }
            )
        },
        dismissButton = {
            CueTextAction(
                if (quote != null) "仅存素材（保留新拍）" else "仅存素材",
                onClick = onClose,
                enabled = !isSaving
            )
        }
    )
}
