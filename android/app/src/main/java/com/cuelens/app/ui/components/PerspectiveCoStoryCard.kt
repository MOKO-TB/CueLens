package com.cuelens.app.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.CompareArrows
import androidx.compose.material.icons.outlined.GroupAdd
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.cuelens.app.data.ClipEntity
import com.cuelens.app.perspective.ContributorSummary
import com.cuelens.app.perspective.PerspectiveEngineInfo
import com.cuelens.app.travelogue.TravelogueEngineInfo
import com.cuelens.app.ui.theme.CueColors
import com.cuelens.app.ui.theme.CueDimens
import com.cuelens.app.ui.theme.CueStatus
import com.cuelens.app.ui.theme.CueTypography

/**
 * 一旅多剪 · 同行多视角共创卡片（手机与平板共用）：
 * - 展示当前识别到的成员胶囊（片段数 / 时长 / 口述数）；
 * - 成员不足 2 人时诚实提示，并提供片段拍摄者分配与「快速分双机位组」按钮；
 * - 成员 ≥ 2 人时可一键衍生各成员主视角版 + 双视角反差版，并直接跳转 A/B 版本并排对比。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PerspectiveCoStoryCard(
    clips: List<ClipEntity>,
    contributors: List<ContributorSummary>,
    isDeriving: Boolean,
    message: String?,
    onUpdateClipContributor: (clipId: Long, tag: String) -> Unit,
    onAssignAlternatingTags: () -> Unit,
    onDerivePerspectives: () -> Unit,
    onOpenCompare: () -> Unit,
    onDismissMessage: () -> Unit,
    modifier: Modifier = Modifier
) {
    var showAssignList by remember { mutableStateOf(false) }
    val mainClips = clips.filter { it.mediaSourceType != TravelogueEngineInfo.MEDIA_SOURCE_TYPE }
        .sortedBy { it.timelineOrder }
    val readyForMulti = contributors.size >= 2

    StudioCard(
        modifier = modifier.fillMaxWidth(),
        cornerRadius = CueDimens.radiusLg,
        containerColor = CueColors.CardSurface,
        contentPadding = 12.dp
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "同行多视角共创（一旅多剪）",
                    fontSize = CueTypography.cardTitleSize,
                    lineHeight = CueTypography.cardTitleLine,
                    fontWeight = CueTypography.titleWeight,
                    color = CueColors.InkPrimary,
                    modifier = Modifier.weight(1f)
                )
                CueTag(
                    text = if (readyForMulti) "${contributors.size} 位成员" else "单机位",
                    status = if (readyForMulti) CueStatus.INFO else CueStatus.WARNING
                )
            }

            Text(
                text = PerspectiveEngineInfo.SHORT_NOTE,
                fontSize = CueTypography.noteSize,
                lineHeight = CueTypography.noteLine,
                color = CueColors.InkSecondary
            )

            if (!message.isNullOrBlank()) {
                CueStatusBanner(
                    status = if (readyForMulti) CueStatus.SUCCESS else CueStatus.INFO,
                    message = message
                )
                CueTextAction(
                    text = "收起提示",
                    onClick = onDismissMessage,
                    status = CueStatus.NEUTRAL
                )
            }

            if (contributors.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    contributors.forEach { c ->
                        val sec = "%.1fs".format(c.totalDurationMs / 1000f)
                        CueTag(
                            text = "${c.tag} · ${c.clipCount}段 / $sec" +
                                if (c.voiceNoteCount > 0) " / 口述${c.voiceNoteCount}" else "",
                            status = CueStatus.NEUTRAL
                        )
                    }
                }
            }

            if (!readyForMulti) {
                CueStatusBanner(
                    status = CueStatus.WARNING,
                    message = "当前仅识别到 ${contributors.size} 位拍摄成员，不会伪造伙伴视角。可先通过局域网「接力」收齐同行素材，或在下方为片段分配成员 / 一键分双机位组。"
                )
                if (mainClips.size >= 2) {
                    CueTonalButton(
                        text = "快速分组（主机位 / 同行伙伴交替）",
                        onClick = onAssignAlternatingTags,
                        icon = Icons.Outlined.GroupAdd,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            } else {
                CuePrimaryButton(
                    text = if (isDeriving) "正在生成视角版本…" else "一键衍生同行多视角版本（含反差版）",
                    onClick = onDerivePerspectives,
                    enabled = !isDeriving,
                    icon = Icons.Outlined.Groups,
                    modifier = Modifier.fillMaxWidth()
                )
                CueSecondaryButton(
                    text = "A/B 并排对比不同视角版本",
                    onClick = onOpenCompare,
                    icon = Icons.AutoMirrored.Outlined.CompareArrows,
                    modifier = Modifier.fillMaxWidth()
                )
            }

            if (mainClips.isNotEmpty()) {
                CueTextAction(
                    text = if (showAssignList) "收起片段拍摄者分配" else "展开片段拍摄者分配（${mainClips.size} 段）",
                    onClick = { showAssignList = !showAssignList },
                    status = CueStatus.INFO
                )
            }

            if (showAssignList) {
                mainClips.forEachIndexed { idx, clip ->
                    StudioCard(
                        modifier = Modifier.fillMaxWidth(),
                        cornerRadius = CueDimens.radiusMd,
                        containerColor = CueColors.SurfaceMuted,
                        contentPadding = 8.dp
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                text = "#${idx + 1} · 当前：${PerspectiveEngineInfo.normalizeTag(clip.contributorTag)}" +
                                    if (clip.voiceNote.isNotBlank()) " · “${clip.voiceNote.take(14)}”" else "",
                                fontSize = CueTypography.noteSize,
                                color = CueColors.InkPrimary
                            )
                            CueChoiceChips(
                                options = PerspectiveEngineInfo.DEFAULT_PRESET_TAGS,
                                selected = PerspectiveEngineInfo.normalizeTag(clip.contributorTag),
                                onSelect = { tag -> onUpdateClipContributor(clip.id, tag) },
                                label = { it },
                                columns = 4,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                }
            }
        }
    }
}
