package com.cuelens.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cuelens.app.data.ClipEntity
import com.cuelens.app.model.SlotGapStatus
import com.cuelens.app.remedy.LeaveRemedyCopy
import com.cuelens.app.remedy.LeaveRemedyEngine
import com.cuelens.app.remedy.LeaveRemedyPlan
import com.cuelens.app.remedy.RemedyAction
import com.cuelens.app.remedy.RemedyCandidateOffer
import com.cuelens.app.remedy.RemedyEntry
import com.cuelens.app.remedy.RemedyEntryState
import com.cuelens.app.remedy.RemedyFactNote
import com.cuelens.app.remedy.RemedyMediaKind
import com.cuelens.app.remedy.RemedySubstitute
import com.cuelens.app.ui.PendingReusePrompt
import com.cuelens.app.ui.components.CueAlertDialog
import com.cuelens.app.ui.components.CueDialogTitle
import com.cuelens.app.ui.components.CuePrimaryButton
import com.cuelens.app.ui.components.CueStatusBanner
import com.cuelens.app.ui.components.CueTag
import com.cuelens.app.ui.components.CueTextAction
import com.cuelens.app.ui.components.CueTextField
import com.cuelens.app.ui.components.CueTonalButton
import com.cuelens.app.ui.components.VideoClipPreviewPlayer
import com.cuelens.app.ui.theme.CueColors
import com.cuelens.app.ui.theme.CueDimens
import com.cuelens.app.ui.theme.CueStatus
import com.cuelens.app.ui.theme.CueTypography

/**
 * 任务卡 06 · 收工前检查 / 补救方案弹窗（`MainActivity`「去剪辑」触发 + 首页 / 剪辑台拍摄清单主动打开）。
 *
 * - 首屏最多两条建议（[LeaveRemedyPlan.firstScreen]），可展开其余（[LeaveRemedyPlan.moreOpen]）；
 *   每条显示一句可核对的理由与预计拍摄时间；首条额外显示「为什么先做它」。
 * - 同一缺口四选一：现在补拍 / 用已有素材 / 稍后处理 / 本次跳过；关闭与直接剪辑始终在底部可达。
 * - 用已有素材：先选本项目真实照片 / 视频 / 录音 → 试看 → 确认与目标的关系（照片替代视频明确标注类型）。
 * - 已离开现场（用户主动触发）：优先用已有真实素材，或口述说明 / 删掉无法支撑的断言；不算已拍、保留待核对。
 * - 待确认补拍：先试看已录候选，确认后才消除缺口（未确认前仍显示为缺口）。
 * - 不采集定位、不联网；不在此处新增相机页面元素。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LeaveRemedyDialog(
    plan: LeaveRemedyPlan,
    feedbackMessage: String? = null,
    pendingReusePrompt: PendingReusePrompt? = null,
    onDismiss: () -> Unit,
    onGoEdit: () -> Unit,
    onStartShoot: (Long) -> Unit,
    onUseExisting: (Long, Long) -> Unit,
    onDefer: (Long, RemedyAction) -> Unit,
    onResetDisposition: (Long) -> Unit,
    onSaveOralNote: (Long, String) -> Unit,
    onDropAssertion: (Long, String, Set<Long>) -> Unit,
    onSetLeftScene: (Boolean) -> Unit,
    onConfirmPendingReuse: () -> Unit,
    onDismissPendingReuse: () -> Unit,
    /** 任务卡 09：从收工检查进入「用已拍素材试看 · 还剩 30 秒该拍什么」；为空时不显示入口（旧调用兼容）。 */
    onOpenAnimaticPreview: (() -> Unit)? = null
) {
    var expanded by rememberSaveable(plan.projectId) { mutableStateOf(false) }
    var panelSlotId by remember(plan.projectId) { mutableStateOf<Long?>(null) }
    var panelMode by remember(plan.projectId) { mutableStateOf(RemedyPanelMode.NONE) }
    var pickedCandidateId by remember(plan.projectId) { mutableStateOf<Long?>(null) }
    var oralDraft by remember(plan.projectId) { mutableStateOf("") }
    var assertionDraft by remember(plan.projectId) { mutableStateOf("") }
    var pickedFactIds by remember(plan.projectId) { mutableStateOf<Set<Long>>(emptySet()) }

    val allEntries = remember(plan.openEntries, plan.pendingEntries, plan.deferredEntries) {
        plan.openEntries + plan.pendingEntries + plan.deferredEntries
    }
    val panelTarget = panelSlotId?.let { sid ->
        allEntries.firstOrNull { it.slotId == sid }?.let { entry ->
            RemedyPanelTarget(
                slotId = entry.slotId,
                title = entry.title,
                substitutes = entry.substitutes,
                relatedAssertions = entry.relatedAssertions,
                relatedFactNotes = entry.relatedFactNotes
            )
        } ?: plan.candidateOffers.firstOrNull { it.slotId == sid }?.let { offer ->
            RemedyPanelTarget(
                slotId = offer.slotId,
                title = offer.title,
                substitutes = offer.substitutes,
                relatedAssertions = emptyList(),
                relatedFactNotes = emptyList()
            )
        }
    }
    LaunchedEffect(panelSlotId, panelMode, panelTarget) {
        if (panelMode != RemedyPanelMode.NONE && panelTarget == null) {
            panelSlotId = null
            panelMode = RemedyPanelMode.NONE
            pickedCandidateId = null
        }
        if (pickedCandidateId != null && panelTarget?.substitutes?.none { it.clipId == pickedCandidateId } == true) {
            pickedCandidateId = null
        }
    }
    // 已离开现场后不再提供「现在补拍」；若离开发生在面板打开期间，口腔 / 删断言仍可用。
    val openPanel: (Long, RemedyPanelMode) -> Unit = { slotId, mode ->
        panelSlotId = slotId
        panelMode = mode
        pickedCandidateId = null
        oralDraft = ""
        assertionDraft = ""
        pickedFactIds = emptySet()
    }

    CueAlertDialog(
        onDismissRequest = onDismiss,
        title = {
            CueDialogTitle(
                title = LeaveRemedyCopy.TITLE,
                subtitle = "${plan.projectTitle} · 已确认 ${plan.confirmedSlots}/${plan.totalSlots} · 已入剪 ${plan.inEditSlots} · 有素材 ${plan.coveredSlots}",
                icon = Icons.Outlined.Videocam,
                iconTint = if (plan.isDemoData) CueColors.AccentCoral else CueColors.AccentBlue
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 560.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (plan.isDemoData) {
                    CueStatusBanner(
                        message = "演示数据：以下为程序生成素材的示例补救方案，不代表真实拍摄。",
                        status = CueStatus.DEMO
                    )
                }
                Text(
                    text = plan.summaryLine,
                    fontSize = CueTypography.noteSize,
                    lineHeight = CueTypography.noteLine,
                    color = CueColors.InkPrimary
                )
                if (onOpenAnimaticPreview != null) {
                    // 任务卡 09：在收工检查内直接进入试看序列与「还剩 30 秒该拍什么」预算建议（同一份 06 计划，不另算）。
                    CueTonalButton(
                        text = "用已拍素材试看 · 还剩 30 秒该拍什么",
                        onClick = onOpenAnimaticPreview,
                        status = CueStatus.INFO
                    )
                }
                // 离场由用户主动触发：未离场时只显示按钮；离场后显示提示与撤销入口。
                if (plan.leftScene) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(CueDimens.radiusMd))
                            .background(CueColors.AccentAmberSoft)
                            .padding(CueDimens.spaceMd),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = LeaveRemedyCopy.AFTER_LEAVE_BANNER,
                            fontSize = CueTypography.noteSize,
                            lineHeight = CueTypography.noteLine,
                            color = CueColors.InkPrimary
                        )
                        CueTextAction(
                            text = LeaveRemedyCopy.UNDO_LEFT_SCENE_BUTTON,
                            onClick = { onSetLeftScene(false) },
                            status = CueStatus.NEUTRAL
                        )
                    }
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        CueTonalButton(
                            text = LeaveRemedyCopy.LEFT_SCENE_BUTTON,
                            onClick = { onSetLeftScene(true) },
                            status = CueStatus.WARNING
                        )
                        Text(
                            text = "仅由你主动标记；离线运行，不采集定位。",
                            fontSize = CueTypography.captionSize,
                            lineHeight = CueTypography.captionLine,
                            color = CueColors.InkSecondary,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
                feedbackMessage?.let { message ->
                    CueStatusBanner(message = message, status = CueStatus.SUCCESS)
                }
                pendingReusePrompt?.let { prompt ->
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(CueDimens.radiusMd))
                            .background(CueColors.AccentAmberSoft)
                            .padding(CueDimens.spaceMd),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = prompt.message,
                            fontSize = CueTypography.noteSize,
                            lineHeight = CueTypography.noteLine,
                            color = CueColors.InkPrimary
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            CueTonalButton(
                                text = "明确复用同一时间段",
                                onClick = onConfirmPendingReuse,
                                status = CueStatus.WARNING
                            )
                            CueTextAction(text = "取消", onClick = onDismissPendingReuse, status = CueStatus.NEUTRAL)
                        }
                    }
                }

                if (panelMode != RemedyPanelMode.NONE && panelTarget != null) {
                    when (panelMode) {
                        RemedyPanelMode.CANDIDATES -> CandidatePanel(
                            target = panelTarget,
                            leftScene = plan.leftScene,
                            pickedCandidateId = pickedCandidateId,
                            onPick = { pickedCandidateId = it },
                            onBack = { panelSlotId = null; panelMode = RemedyPanelMode.NONE; pickedCandidateId = null },
                            onConfirm = { clipId -> onUseExisting(panelTarget.slotId, clipId) },
                            onDefer = { action ->
                                onDefer(panelTarget.slotId, action)
                                panelSlotId = null
                                panelMode = RemedyPanelMode.NONE
                            },
                            onOpenOral = { openPanel(panelTarget.slotId, RemedyPanelMode.ORAL) },
                            onOpenDrop = { openPanel(panelTarget.slotId, RemedyPanelMode.DROP_ASSERTION) }
                        )
                        RemedyPanelMode.ORAL -> OralNotePanel(
                            target = panelTarget,
                            draft = oralDraft,
                            onDraftChange = { oralDraft = it },
                            onBack = { panelSlotId = null; panelMode = RemedyPanelMode.NONE },
                            onSave = { text ->
                                onSaveOralNote(panelTarget.slotId, text)
                                panelSlotId = null
                                panelMode = RemedyPanelMode.NONE
                            }
                        )
                        RemedyPanelMode.DROP_ASSERTION -> DropAssertionPanel(
                            target = panelTarget,
                            draft = assertionDraft,
                            pickedFactIds = pickedFactIds,
                            onDraftChange = { assertionDraft = it },
                            onToggleFact = { fact ->
                                pickedFactIds = if (fact.id in pickedFactIds) pickedFactIds - fact.id else pickedFactIds + fact.id
                                if (fact.value.isNotBlank() && assertionDraft.isBlank()) assertionDraft = fact.value
                            },
                            onBack = { panelSlotId = null; panelMode = RemedyPanelMode.NONE },
                            onConfirm = { text, facts ->
                                onDropAssertion(panelTarget.slotId, text, facts)
                                panelSlotId = null
                                panelMode = RemedyPanelMode.NONE
                            }
                        )
                        RemedyPanelMode.NONE -> Unit
                    }
                } else {
                    Text(
                        text = plan.orderingNote,
                        fontSize = CueTypography.captionSize,
                        lineHeight = CueTypography.captionLine,
                        color = CueColors.InkSecondary
                    )
                    if (plan.firstScreen.isEmpty() && plan.pendingEntries.isEmpty()) {
                        Text(
                            text = when {
                                plan.allComplete ->
                                    "全部完成：所有分镜目标均已由你确认，可直接剪辑（可选补拍不消除必需缺口）。"
                                plan.engineGapCount == 0 ->
                                    "必需目标均已有可用素材（旧素材候选不要求重拍，可在下方确认关系）；可直接剪辑。"
                                else ->
                                    "剩余 ${plan.engineGapCount} 项缺口均已暂缓 / 跳过 / 口述 / 删断言（均不算已拍，保留待核对）；可直接剪辑，稍后可在拍摄清单重新处理。"
                            },
                            fontSize = CueTypography.bodySize,
                            lineHeight = CueTypography.bodyLine,
                            color = CueColors.InkPrimary
                        )
                    }
                    if (plan.openEntries.isNotEmpty()) {
                        Text(
                            text = "建议先处理（共 ${plan.openEntries.size} 项，首屏最多 ${LeaveRemedyPlan.FIRST_SCREEN_LIMIT} 条）",
                            fontSize = CueTypography.sectionTitleSize,
                            lineHeight = CueTypography.sectionTitleLine,
                            fontWeight = CueTypography.emphasisWeight,
                            color = CueColors.InkPrimary
                        )
                        plan.firstScreen.forEachIndexed { index, entry ->
                            RemedyEntryCard(
                                entry = entry,
                                index = index,
                                isTop = index == 0,
                                leftScene = plan.leftScene,
                                onStartShoot = { onStartShoot(entry.slotId) },
                                onOpenCandidates = { openPanel(entry.slotId, RemedyPanelMode.CANDIDATES) },
                                onDefer = { action -> onDefer(entry.slotId, action) },
                                onOpenOral = { openPanel(entry.slotId, RemedyPanelMode.ORAL) },
                                onOpenDrop = { openPanel(entry.slotId, RemedyPanelMode.DROP_ASSERTION) }
                            )
                        }
                        if (plan.moreOpen.isNotEmpty()) {
                            CueTextAction(
                                text = if (expanded) "收起其余 ${plan.moreOpenCount} 项"
                                else "展开其余 ${plan.moreOpenCount} 项（${plan.moreOpen.joinToString("、") { it.title }}）",
                                onClick = { expanded = !expanded }
                            )
                            if (expanded) {
                                plan.moreOpen.forEachIndexed { offset, entry ->
                                    RemedyEntryCard(
                                        entry = entry,
                                        index = LeaveRemedyPlan.FIRST_SCREEN_LIMIT + offset,
                                        isTop = false,
                                        leftScene = plan.leftScene,
                                        onStartShoot = { onStartShoot(entry.slotId) },
                                        onOpenCandidates = { openPanel(entry.slotId, RemedyPanelMode.CANDIDATES) },
                                        onDefer = { action -> onDefer(entry.slotId, action) },
                                        onOpenOral = { openPanel(entry.slotId, RemedyPanelMode.ORAL) },
                                        onOpenDrop = { openPanel(entry.slotId, RemedyPanelMode.DROP_ASSERTION) }
                                    )
                                }
                            }
                        }
                    }

                    if (plan.pendingEntries.isNotEmpty()) {
                        Text(
                            text = "已录 / 已选 · 待你确认（${plan.pendingEntries.size} 项，确认前仍算缺口）",
                            fontSize = CueTypography.sectionTitleSize,
                            lineHeight = CueTypography.sectionTitleLine,
                            fontWeight = CueTypography.emphasisWeight,
                            color = CueColors.InkPrimary
                        )
                        plan.pendingEntries.forEach { entry ->
                            PendingConfirmCard(
                                entry = entry,
                                leftScene = plan.leftScene,
                                onConfirm = { clipId -> onUseExisting(entry.slotId, clipId) },
                                onRetake = { onStartShoot(entry.slotId) },
                                onUseAnother = { openPanel(entry.slotId, RemedyPanelMode.CANDIDATES) }
                            )
                        }
                    }

                    if (plan.deferredEntries.isNotEmpty()) {
                        Text(
                            text = "已暂缓 / 跳过 / 口述 / 删断言（${plan.deferredEntries.size} 项，均不算已拍）",
                            fontSize = CueTypography.sectionTitleSize,
                            lineHeight = CueTypography.sectionTitleLine,
                            fontWeight = CueTypography.emphasisWeight,
                            color = CueColors.InkPrimary
                        )
                        plan.deferredEntries.forEach { entry ->
                            DeferredEntryCard(
                                entry = entry,
                                leftScene = plan.leftScene,
                                onReset = { onResetDisposition(entry.slotId) },
                                onOpenCandidates = { openPanel(entry.slotId, RemedyPanelMode.CANDIDATES) },
                                onStartShoot = { onStartShoot(entry.slotId) }
                            )
                        }
                    }

                    if (plan.candidateOffers.isNotEmpty()) {
                        Text(
                            text = "已有候选 · 待确认（${plan.candidateOffers.size} 项，不要求重拍）",
                            fontSize = CueTypography.sectionTitleSize,
                            lineHeight = CueTypography.sectionTitleLine,
                            fontWeight = CueTypography.emphasisWeight,
                            color = CueColors.InkPrimary
                        )
                        plan.candidateOffers.forEach { offer ->
                            CandidateOfferCard(offer = offer, onOpen = { openPanel(offer.slotId, RemedyPanelMode.CANDIDATES) })
                        }
                    }

                    if (plan.resolved.isNotEmpty()) {
                        Text(
                            text = "已确认（${plan.resolved.size} 项）",
                            fontSize = CueTypography.sectionTitleSize,
                            lineHeight = CueTypography.sectionTitleLine,
                            fontWeight = CueTypography.emphasisWeight,
                            color = CueColors.InkPrimary
                        )
                        plan.resolved.forEach { item ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(CueDimens.radiusSm))
                                    .background(CueColors.SurfaceMuted)
                                    .padding(horizontal = 8.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = "✓ ${item.title}",
                                    fontSize = CueTypography.noteSize,
                                    lineHeight = CueTypography.noteLine,
                                    fontWeight = FontWeight.Medium,
                                    color = CueColors.InkPrimary
                                )
                                Text(
                                    text = item.summary,
                                    fontSize = CueTypography.captionSize,
                                    lineHeight = CueTypography.captionLine,
                                    color = CueColors.InkSecondary,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }

                    if (plan.unverifiedFacts.isNotEmpty()) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(CueDimens.radiusMd))
                                .background(CueColors.SurfaceSubtle)
                                .border(CueDimens.strokeHairline, CueColors.BorderHairline, RoundedCornerShape(CueDimens.radiusMd))
                                .padding(CueDimens.spaceSm),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                CueTag(text = "待核对 ${plan.unverifiedFacts.size}", status = CueStatus.WARNING)
                                Text(
                                    text = "缺少证据的内容保留待核对标识",
                                    fontSize = CueTypography.captionSize,
                                    lineHeight = CueTypography.captionLine,
                                    color = CueColors.InkSecondary
                                )
                            }
                            plan.unverifiedFacts.take(4).forEach { fact ->
                                Text(
                                    text = "· ${fact.label}：${fact.value.ifBlank { "（空）" }}",
                                    fontSize = CueTypography.captionSize,
                                    lineHeight = CueTypography.captionLine,
                                    color = CueColors.InkPrimary,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (plan.unverifiedFacts.size > 4) {
                                Text(
                                    text = "…另有 ${plan.unverifiedFacts.size - 4} 项待核对",
                                    fontSize = CueTypography.captionSize,
                                    lineHeight = CueTypography.captionLine,
                                    color = CueColors.InkSecondary
                                )
                            }
                        }
                    }

                    plan.optionalRetakeSlotId?.let { id ->
                        val title = plan.optionalRetakeTitle
                        if (title != null) {
                            val canStart = !plan.leftScene
                            CueTextAction(
                                text = if (canStart) "可选补拍 · $title（不消除必需缺口）" else "可选补拍 · $title（已离开现场）",
                                onClick = { onStartShoot(id) },
                                enabled = canStart
                            )
                        }
                    }
                }
                Text(
                    text = "离线规则 · 排序四项可核对；只有你确认关系 / 确认补拍候选后才消除缺口。",
                    fontSize = CueTypography.captionSize,
                    lineHeight = CueTypography.captionLine,
                    color = CueColors.InkMuted
                )
            }
        },
        confirmButton = { CuePrimaryButton(text = LeaveRemedyCopy.GO_EDIT_BUTTON, onClick = onGoEdit) },
        dismissButton = { CueTextAction(text = LeaveRemedyCopy.CLOSE_BUTTON, onClick = onDismiss, status = CueStatus.NEUTRAL) }
    )
}

private enum class RemedyPanelMode { NONE, CANDIDATES, ORAL, DROP_ASSERTION }

private data class RemedyPanelTarget(
    val slotId: Long,
    val title: String,
    val substitutes: List<RemedySubstitute>,
    val relatedAssertions: List<String>,
    val relatedFactNotes: List<RemedyFactNote>
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RemedyEntryCard(
    entry: RemedyEntry,
    index: Int,
    isTop: Boolean,
    leftScene: Boolean,
    onStartShoot: () -> Unit,
    onOpenCandidates: () -> Unit,
    onDefer: (RemedyAction) -> Unit,
    onOpenOral: () -> Unit,
    onOpenDrop: () -> Unit
) {
    val shape = RoundedCornerShape(CueDimens.radiusMd)
    val status = if (entry.engineStatus == SlotGapStatus.LOW_QUALITY) CueStatus.WARNING else CueStatus.INFO
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(if (isTop) CueColors.AccentBlueSoft else CueColors.SurfaceSubtle)
            .border(CueDimens.strokeHairline, if (isTop) CueColors.AccentBlue else CueColors.BorderHairline, shape)
            .padding(CueDimens.spaceMd),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = "${index + 1}. ${entry.title}（${entry.goal.shortLabel}）",
                fontSize = CueTypography.bodySize,
                lineHeight = CueTypography.bodyLine,
                fontWeight = CueTypography.emphasisWeight,
                color = CueColors.InkPrimary,
                modifier = Modifier.weight(1f)
            )
            if (isTop) CueTag(text = "首推", status = CueStatus.INFO)
            CueTag(
                text = if (entry.engineStatus == SlotGapStatus.LOW_QUALITY) "画质偏低 · 待处理" else "缺失 · 待处理",
                status = status
            )
        }
        Text(
            text = if (isTop) LeaveRemedyEngine.topReasonLine(entry) else entry.reasonLine,
            fontSize = CueTypography.noteSize,
            lineHeight = CueTypography.noteLine,
            color = CueColors.InkPrimary
        )
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            CueTag(text = entry.estimatedTimeLabel, status = CueStatus.NEUTRAL, showDot = false)
            CueTag(
                text = "替代：${entry.substitutes.size} 个候选",
                status = if (entry.substitutes.isEmpty()) CueStatus.NEUTRAL else CueStatus.SUCCESS,
                showDot = false
            )
        }
        if (entry.afterLeaveHint.isNotBlank()) {
            Text(
                text = entry.afterLeaveHint,
                fontSize = CueTypography.captionSize,
                lineHeight = CueTypography.captionLine,
                color = CueColors.InkPrimary
            )
        }
        if (entry.note.isNotBlank()) {
            Text(
                text = entry.note,
                fontSize = CueTypography.captionSize,
                lineHeight = CueTypography.captionLine,
                color = CueColors.InkSecondary
            )
        }
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalArrangement = Arrangement.spacedBy(0.dp)
        ) {
            if (leftScene) {
                CueTag(text = "已离开现场 · 不可补拍", status = CueStatus.WARNING, showDot = false)
            } else {
                CueTonalButton(
                    text = LeaveRemedyCopy.SHOOT_BUTTON,
                    onClick = onStartShoot,
                    status = CueStatus.INFO,
                    icon = Icons.Outlined.Videocam
                )
            }
            CueTonalButton(
                text = "${LeaveRemedyCopy.USE_EXISTING_BUTTON}（${entry.substitutes.size}）",
                onClick = onOpenCandidates,
                status = CueStatus.INFO
            )
            CueTextAction(text = LeaveRemedyCopy.LATER_BUTTON, onClick = { onDefer(RemedyAction.LATER) })
            CueTextAction(text = LeaveRemedyCopy.SKIP_BUTTON, onClick = { onDefer(RemedyAction.SKIP) }, status = CueStatus.NEUTRAL)
            if (leftScene) {
                CueTextAction(text = LeaveRemedyCopy.ORAL_BUTTON, onClick = onOpenOral, status = CueStatus.WARNING)
                CueTextAction(text = LeaveRemedyCopy.DROP_ASSERTION_BUTTON, onClick = onOpenDrop, status = CueStatus.ERROR)
            }
        }
    }
}

@Composable
private fun PendingConfirmCard(
    entry: RemedyEntry,
    leftScene: Boolean,
    onConfirm: (Long) -> Unit,
    onRetake: () -> Unit,
    onUseAnother: () -> Unit
) {
    val shape = RoundedCornerShape(CueDimens.radiusMd)
    val clipId = entry.pendingClipId
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(CueColors.SurfaceSubtle)
            .border(CueDimens.strokeHairline, CueColors.BorderHairline, shape)
            .padding(CueDimens.spaceMd),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = entry.title,
                fontSize = CueTypography.bodySize,
                lineHeight = CueTypography.bodyLine,
                fontWeight = CueTypography.emphasisWeight,
                color = CueColors.InkPrimary,
                modifier = Modifier.weight(1f)
            )
            CueTag(text = "待确认 · 未消除", status = CueStatus.WARNING)
        }
        Text(
            text = entry.note.ifBlank { "补拍 / 已选素材已入库；仅在你确认关系后才消除缺口。" },
            fontSize = CueTypography.captionSize,
            lineHeight = CueTypography.captionLine,
            color = CueColors.InkSecondary
        )
        Text(
            text = "试看已录 / 已选素材（${entry.estimatedTimeLabel}）",
            fontSize = CueTypography.captionSize,
            lineHeight = CueTypography.captionLine,
            color = CueColors.InkPrimary
        )
        ClipPreviewSlot(clip = entry.pendingClip ?: entry.substitutes.firstOrNull { it.clipId == entry.pendingClipId }?.clip)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            if (clipId != null) {
                CuePrimaryButton(
                    text = "${LeaveRemedyCopy.CONFIRM_CANDIDATE_BUTTON}「${entry.title.take(8)}」",
                    onClick = { onConfirm(clipId) }
                )
            }
            CueTextAction(text = "换一个已有素材", onClick = onUseAnother)
            if (!leftScene) {
                CueTextAction(text = "重新补拍", onClick = onRetake, status = CueStatus.NEUTRAL)
            }
        }
    }
}

/** 试看已录候选：PendingConfirmCard 的回放预览槽（无候选数据时只给出文字）。 */
@Composable
private fun ClipPreviewSlot(clip: ClipEntity?) {
    if (clip == null) {
        Text(
            text = "（未找到可试看的候选片段；请重新补拍或用已有素材确认）",
            fontSize = CueTypography.captionSize,
            lineHeight = CueTypography.captionLine,
            color = CueColors.InkMuted
        )
        return
    }
    VideoClipPreviewPlayer(
        clip = clip,
        modifier = Modifier.fillMaxWidth().height(150.dp),
        playlistClips = listOf(clip),
        showSequenceToggle = false,
        defaultFullSequence = false,
        loopSingleClip = true,
        fillParentHeight = true,
        holdOriginalEnabled = false
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DeferredEntryCard(
    entry: RemedyEntry,
    leftScene: Boolean,
    onReset: () -> Unit,
    onOpenCandidates: () -> Unit,
    onStartShoot: () -> Unit
) {
    val shape = RoundedCornerShape(CueDimens.radiusMd)
    val status = when (entry.state) {
        RemedyEntryState.ORAL_PENDING, RemedyEntryState.ASSERTION_DROPPED -> CueStatus.WARNING
        RemedyEntryState.SKIPPED, RemedyEntryState.LATER -> CueStatus.NEUTRAL
        else -> CueStatus.INFO
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(CueColors.SurfaceMuted)
            .border(CueDimens.strokeHairline, CueColors.BorderHairline, shape)
            .padding(CueDimens.spaceSm),
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = entry.title,
                fontSize = CueTypography.noteSize,
                lineHeight = CueTypography.noteLine,
                fontWeight = CueTypography.emphasisWeight,
                color = CueColors.InkPrimary,
                modifier = Modifier.weight(1f)
            )
            CueTag(text = entry.stateLabel, status = status)
        }
        if (entry.note.isNotBlank()) {
            Text(
                text = entry.note,
                fontSize = CueTypography.captionSize,
                lineHeight = CueTypography.captionLine,
                color = CueColors.InkPrimary,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis
            )
        }
        Text(
            text = "仍算缺口 · ${entry.reasonLine}",
            fontSize = CueTypography.captionSize,
            lineHeight = CueTypography.captionLine,
            color = CueColors.InkSecondary,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(0.dp)) {
            CueTextAction(text = LeaveRemedyCopy.RESET_BUTTON, onClick = onReset, status = CueStatus.NEUTRAL)
            CueTextAction(
                text = "${LeaveRemedyCopy.USE_EXISTING_BUTTON}（${entry.substitutes.size}）",
                onClick = onOpenCandidates
            )
            if (!leftScene) {
                CueTextAction(text = LeaveRemedyCopy.SHOOT_BUTTON, onClick = onStartShoot)
            }
        }
    }
}

@Composable
private fun CandidateOfferCard(offer: RemedyCandidateOffer, onOpen: () -> Unit) {
    val shape = RoundedCornerShape(CueDimens.radiusSm)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(CueColors.SurfaceSubtle)
            .border(CueDimens.strokeHairline, CueColors.BorderHairline, shape)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = "${offer.title}（${offer.goalLabel}）",
                fontSize = CueTypography.noteSize,
                lineHeight = CueTypography.noteLine,
                fontWeight = FontWeight.Medium,
                color = CueColors.InkPrimary
            )
            Text(
                text = offer.summary,
                fontSize = CueTypography.captionSize,
                lineHeight = CueTypography.captionLine,
                color = CueColors.InkSecondary
            )
        }
        CueTonalButton(
            text = "${LeaveRemedyCopy.USE_EXISTING_BUTTON}（${offer.substitutes.size}）",
            onClick = onOpen,
            status = CueStatus.INFO
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CandidatePanel( // FlowRow 用于窄屏自动换行的操作区

    target: RemedyPanelTarget,
    leftScene: Boolean,
    pickedCandidateId: Long?,
    onPick: (Long?) -> Unit,
    onBack: () -> Unit,
    onConfirm: (Long) -> Unit,
    onDefer: (RemedyAction) -> Unit,
    onOpenOral: () -> Unit,
    onOpenDrop: () -> Unit
) {
    CueTextAction(text = "← 返回补救方案", onClick = onBack, status = CueStatus.NEUTRAL)
    Text(
        text = "${LeaveRemedyCopy.USE_EXISTING_BUTTON} · ${target.title}",
        fontSize = CueTypography.sectionTitleSize,
        lineHeight = CueTypography.sectionTitleLine,
        fontWeight = CueTypography.emphasisWeight,
        color = CueColors.InkPrimary
    )
    Text(
        text = "先试看，再确认它与「${target.title}」的关系。只列本项目真实照片 / 视频 / 录音；不会拿无关素材冒充已拍。",
        fontSize = CueTypography.captionSize,
        lineHeight = CueTypography.captionLine,
        color = CueColors.InkSecondary
    )
    if (target.substitutes.isEmpty()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(CueDimens.radiusMd))
                .background(CueColors.SurfaceSubtle)
                .padding(CueDimens.spaceMd),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = "本项目暂无适合「${target.title}」的真实照片 / 视频 / 录音可替代（照片只用于远景 / 环境类分镜；已确认给其它分镜的素材不会自动算作本项替代）。",
                fontSize = CueTypography.noteSize,
                lineHeight = CueTypography.noteLine,
                color = CueColors.InkPrimary
            )
            if (leftScene) {
                Text(
                    text = "已离开现场：可改口述说明或删掉无法支撑的断言；两者都不算已拍，保留待核对。",
                    fontSize = CueTypography.captionSize,
                    lineHeight = CueTypography.captionLine,
                    color = CueColors.InkSecondary
                )
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(0.dp)) {
            CueTextAction(text = LeaveRemedyCopy.LATER_BUTTON, onClick = { onDefer(RemedyAction.LATER) })
            CueTextAction(text = LeaveRemedyCopy.SKIP_BUTTON, onClick = { onDefer(RemedyAction.SKIP) }, status = CueStatus.NEUTRAL)
            if (leftScene) {
                CueTextAction(text = LeaveRemedyCopy.ORAL_BUTTON, onClick = onOpenOral, status = CueStatus.WARNING)
                CueTextAction(text = LeaveRemedyCopy.DROP_ASSERTION_BUTTON, onClick = onOpenDrop, status = CueStatus.ERROR)
            }
        }
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        target.substitutes.forEachIndexed { index, sub ->
            val selected = sub.clipId == pickedCandidateId
            val shape = RoundedCornerShape(CueDimens.radiusSm)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(shape)
                    .background(if (selected) CueColors.AccentBlueSoft else CueColors.SurfaceSubtle)
                    .border(CueDimens.strokeHairline, if (selected) CueColors.AccentBlue else CueColors.BorderHairline, shape)
                    .clickable { onPick(sub.clipId) }
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "${index + 1}. ${sub.kindLabel}",
                        fontSize = CueTypography.noteSize,
                        lineHeight = CueTypography.noteLine,
                        fontWeight = FontWeight.Medium,
                        color = CueColors.InkPrimary,
                        modifier = Modifier.weight(1f)
                    )
                    if (selected) CueTag(text = "已选 · 下方试看", status = CueStatus.INFO)
                    else CueTextAction(text = "试看", onClick = { onPick(sub.clipId) })
                }
                Text(
                    text = sub.sourceLabel,
                    fontSize = CueTypography.captionSize,
                    lineHeight = CueTypography.captionLine,
                    color = CueColors.InkSecondary
                )
                Text(
                    text = "${sub.relationLabel} · 有效 ${LeaveRemedyEngine.formatSeconds(sub.effectiveDurationMs)} 秒",
                    fontSize = CueTypography.captionSize,
                    lineHeight = CueTypography.captionLine,
                    color = CueColors.InkPrimary
                )
            }
        }
    }
    val picked = target.substitutes.firstOrNull { it.clipId == pickedCandidateId }
    if (picked == null) {
        Text(
            text = "先点选一项候选试看（循环播放），再确认关系；未确认前缺口不变。",
            fontSize = CueTypography.captionSize,
            lineHeight = CueTypography.captionLine,
            color = CueColors.InkSecondary
        )
    } else {
        val shape = RoundedCornerShape(CueDimens.radiusMd)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(CueColors.SurfaceSubtle)
                .border(CueDimens.strokeHairline, CueColors.BorderHairline, shape)
                .padding(CueDimens.spaceMd),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = "试看：${picked.kindLabel} · ${picked.sourceLabel}",
                fontSize = CueTypography.noteSize,
                lineHeight = CueTypography.noteLine,
                fontWeight = FontWeight.Medium,
                color = CueColors.InkPrimary
            )
            VideoClipPreviewPlayer(
                clip = picked.clip,
                modifier = Modifier.fillMaxWidth().height(160.dp),
                playlistClips = listOf(picked.clip),
                showSequenceToggle = false,
                defaultFullSequence = false,
                loopSingleClip = true,
                fillParentHeight = true,
                holdOriginalEnabled = false
            )
            Text(
                text = "${picked.relationLabel} · 有效 ${LeaveRemedyEngine.formatSeconds(picked.effectiveDurationMs)} 秒",
                fontSize = CueTypography.captionSize,
                lineHeight = CueTypography.captionLine,
                color = CueColors.InkPrimary
            )
            if (picked.kind == RemedyMediaKind.PHOTO) {
                Text(
                    text = "类型说明：${LeaveRemedyCopy.PHOTO_REPLACES_VIDEO}。确认后会按「照片」类型记录，不会说成实拍视频。",
                    fontSize = CueTypography.captionSize,
                    lineHeight = CueTypography.captionLine,
                    color = CueColors.InkSecondary
                )
            }
            Text(
                text = "确认关系：把该素材登记为分镜「${target.title}」的已确认素材（只登记关联，不改原文件、不删除其它关联）。",
                fontSize = CueTypography.captionSize,
                lineHeight = CueTypography.captionLine,
                color = CueColors.InkSecondary
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(0.dp)) {
                CuePrimaryButton(
                    text = "${LeaveRemedyCopy.CONFIRM_CANDIDATE_BUTTON}「${target.title.take(10)}」",
                    onClick = { onConfirm(picked.clipId) }
                )
                CueTextAction(text = "换一个", onClick = { onPick(null) }, status = CueStatus.NEUTRAL)
            }
        }
    }
}

@Composable
private fun OralNotePanel(
    target: RemedyPanelTarget,
    draft: String,
    onDraftChange: (String) -> Unit,
    onBack: () -> Unit,
    onSave: (String) -> Unit
) {
    CueTextAction(text = "← 返回补救方案", onClick = onBack, status = CueStatus.NEUTRAL)
    Text(
        text = "${LeaveRemedyCopy.ORAL_BUTTON} · ${target.title}",
        fontSize = CueTypography.sectionTitleSize,
        lineHeight = CueTypography.sectionTitleLine,
        fontWeight = CueTypography.emphasisWeight,
        color = CueColors.InkPrimary
    )
    Text(
        text = "用口述说明代替缺失画面：只记录你的说明文字，不生成画面、不算已拍；内容保留「待核对」标识，可在稍后真正补录 / 补拍后再确认。",
        fontSize = CueTypography.captionSize,
        lineHeight = CueTypography.captionLine,
        color = CueColors.InkSecondary
    )
    if (target.relatedAssertions.isNotEmpty()) {
        Text(
            text = "点选本项目真实原话作为口述说明（非画面证据）：",
            fontSize = CueTypography.captionSize,
            lineHeight = CueTypography.captionLine,
            color = CueColors.InkPrimary
        )
        Column(verticalArrangement = Arrangement.spacedBy(0.dp)) {
            target.relatedAssertions.forEach { sentence ->
                CueTextAction(text = "「${sentence.take(26)}」", onClick = { onDraftChange(sentence) })
            }
        }
    }
    CueTextField(
        value = draft,
        onValueChange = onDraftChange,
        modifier = Modifier.fillMaxWidth(),
        label = "口述说明文字",
        placeholder = "例如：我坐的那排没看到插座，所以没有拍到插座画面",
        minLines = 2,
        maxLines = 4
    )
    CuePrimaryButton(
        text = "保存口述说明（待核对 · 不算已拍）",
        onClick = { onSave(draft) },
        enabled = draft.isNotBlank()
    )
}

@Composable
private fun DropAssertionPanel(
    target: RemedyPanelTarget,
    draft: String,
    pickedFactIds: Set<Long>,
    onDraftChange: (String) -> Unit,
    onToggleFact: (RemedyFactNote) -> Unit,
    onBack: () -> Unit,
    onConfirm: (String, Set<Long>) -> Unit
) {
    CueTextAction(text = "← 返回补救方案", onClick = onBack, status = CueStatus.NEUTRAL)
    Text(
        text = "${LeaveRemedyCopy.DROP_ASSERTION_BUTTON} · ${target.title}",
        fontSize = CueTypography.sectionTitleSize,
        lineHeight = CueTypography.sectionTitleLine,
        fontWeight = CueTypography.emphasisWeight,
        color = CueColors.InkPrimary
    )
    Text(
        text = "只删除你勾选的「待核对」事实行并记下断言原文；不改写原片、场记和字幕。该分镜仍缺画面，不算已拍，其余缺证据内容继续保留「待核对」。",
        fontSize = CueTypography.captionSize,
        lineHeight = CueTypography.captionLine,
        color = CueColors.InkSecondary
    )
    if (target.relatedAssertions.isNotEmpty()) {
        Text(
            text = "相关原话 / 断言（点选填入，删断言不改原片原声）：",
            fontSize = CueTypography.captionSize,
            lineHeight = CueTypography.captionLine,
            color = CueColors.InkPrimary
        )
        Column(verticalArrangement = Arrangement.spacedBy(0.dp)) {
            target.relatedAssertions.forEach { sentence ->
                CueTextAction(text = "「${sentence.take(26)}」", onClick = { onDraftChange(sentence) })
            }
        }
    }
    if (target.relatedFactNotes.isNotEmpty()) {
        Text(
            text = "相关待核对事实（勾选后会删除对应事实行，已核对事实不受影响）：",
            fontSize = CueTypography.captionSize,
            lineHeight = CueTypography.captionLine,
            color = CueColors.InkPrimary
        )
        Column(verticalArrangement = Arrangement.spacedBy(0.dp)) {
            target.relatedFactNotes.forEach { fact ->
                Row(
                    modifier = Modifier.fillMaxWidth().clickable { onToggleFact(fact) },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Checkbox(checked = fact.id in pickedFactIds, onCheckedChange = { onToggleFact(fact) })
                    Text(
                        text = "${fact.label}：${fact.value}",
                        fontSize = CueTypography.captionSize,
                        lineHeight = CueTypography.captionLine,
                        color = CueColors.InkPrimary,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    } else {
        Text(
            text = "未找到与本分镜文字直接相关的待核对事实；仍可填写要删去的断言原文并记入补救记录。",
            fontSize = CueTypography.captionSize,
            lineHeight = CueTypography.captionLine,
            color = CueColors.InkSecondary
        )
    }
    CueTextField(
        value = draft,
        onValueChange = onDraftChange,
        modifier = Modifier.fillMaxWidth(),
        label = "要删去的断言原文",
        placeholder = "例如：但我坐的那排没看到插座",
        minLines = 2,
        maxLines = 3
    )
    CuePrimaryButton(
        text = "确认删去断言（仍不算已拍 · 保留待核对）",
        onClick = { onConfirm(draft, pickedFactIds) },
        enabled = draft.isNotBlank() || pickedFactIds.isNotEmpty()
    )
}
