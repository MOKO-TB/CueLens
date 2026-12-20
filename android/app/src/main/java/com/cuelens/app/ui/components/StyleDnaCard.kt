package com.cuelens.app.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.cuelens.app.model.ColorLutPreset
import com.cuelens.app.model.NarrativeStyle
import com.cuelens.app.styledna.PacePreference
import com.cuelens.app.styledna.StyleDnaEngineInfo
import com.cuelens.app.styledna.StyleDnaOverrides
import com.cuelens.app.styledna.StyleDnaProfile
import com.cuelens.app.ui.theme.CueColors
import com.cuelens.app.ui.theme.CueDimens
import com.cuelens.app.ui.theme.CueStatus
import com.cuelens.app.ui.theme.CueTypography

/**
 * 个人创作风格档案（Style DNA）卡片：
 * - 设置页与剪辑台（手机 / 平板）共用；
 * - 如实展示样本数、成熟度、5 维统计偏好与依据说明；
 * - 用户可随时关闭、开关自动应用、手动覆盖节奏 / 影调 / 风格 / 口述倾向，或一键清空。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun StyleDnaCard(
    profile: StyleDnaProfile,
    onUpdateOverrides: (StyleDnaOverrides) -> Unit,
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
    appliedBanner: String? = null,
    onApplyToProject: (() -> Unit)? = null,
    onRevertBanner: (() -> Unit)? = null,
    compact: Boolean = false
) {
    var expanded by remember { mutableStateOf(!compact) }
    val ov = profile.overrides
    val statusBadgeText = when {
        !ov.enabled -> "已关闭"
        profile.isMature -> "已激活 · ${profile.sampleCount} 样本"
        ov.hasAnyManualOverride() -> "手动覆盖生效"
        else -> "积累中 ${profile.sampleCount}/${StyleDnaEngineInfo.MIN_OBSERVATIONS_FOR_AUTO}"
    }
    val statusBadgeTone = when {
        !ov.enabled -> CueStatus.NEUTRAL
        profile.isMature || ov.hasAnyManualOverride() -> CueStatus.INFO
        else -> CueStatus.WARNING
    }

    StudioCard(
        modifier = modifier.fillMaxWidth(),
        cornerRadius = CueDimens.radiusLg,
        containerColor = if (compact) CueColors.CardSurface else CueColors.SurfaceMuted,
        contentPadding = 12.dp
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "个人风格 DNA",
                    fontSize = CueTypography.cardTitleSize,
                    lineHeight = CueTypography.cardTitleLine,
                    fontWeight = CueTypography.titleWeight,
                    color = CueColors.InkPrimary,
                    modifier = Modifier.weight(1f)
                )
                CueTag(text = statusBadgeText, status = statusBadgeTone)
            }

            Text(
                text = profile.summaryLine,
                fontSize = CueTypography.bodySize,
                lineHeight = CueTypography.bodyLine,
                color = if (ov.enabled) CueColors.InkPrimary else CueColors.InkSecondary
            )

            Text(
                text = StyleDnaEngineInfo.SHORT_NOTE,
                fontSize = CueTypography.noteSize,
                lineHeight = CueTypography.noteLine,
                color = CueColors.InkSecondary
            )

            if (!appliedBanner.isNullOrBlank()) {
                CueStatusBanner(
                    status = CueStatus.INFO,
                    message = appliedBanner
                )
                if (onRevertBanner != null) {
                    CueTextAction(
                        text = "恢复通用方案（撤销本次应用）",
                        onClick = onRevertBanner,
                        status = CueStatus.NEUTRAL
                    )
                }
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                profile.pace?.let {
                    CueTag(text = "节奏：${it.displayName}", status = CueStatus.NEUTRAL)
                }
                profile.preferredShotType?.let {
                    CueTag(text = "景别：${it.label}", status = CueStatus.NEUTRAL)
                }
                profile.preferredLut?.let {
                    CueTag(text = "影调：${it.displayName}", status = CueStatus.NEUTRAL)
                }
                profile.preferredNarrativeStyle?.let {
                    CueTag(text = "风格：${it.displayName}", status = CueStatus.NEUTRAL)
                }
                if (profile.sampleCount > 0 || ov.preferKeepVoice != null) {
                    CueTag(text = "口述保留：${profile.voiceRetainPercent}%", status = CueStatus.NEUTRAL)
                }
            }

            if (onApplyToProject != null) {
                CuePrimaryButton(
                    text = "按风格 DNA 微调当前项目",
                    onClick = onApplyToProject,
                    enabled = profile.canApplyToProject,
                    icon = Icons.Outlined.AutoAwesome,
                    modifier = Modifier.fillMaxWidth()
                )
            }

            CueTextAction(
                text = if (expanded) "收起统计依据与偏好覆盖" else "展开统计依据与偏好覆盖",
                onClick = { expanded = !expanded },
                status = CueStatus.INFO
            )

            if (expanded) {
                CueSwitchRow(
                    title = "启用个人风格 DNA",
                    subtitle = "仅在本机统计导出、切换版本与衍生操作，不上传云端",
                    checked = ov.enabled,
                    onCheckedChange = { onUpdateOverrides(ov.copy(enabled = it)) }
                )
                CueSwitchRow(
                    title = "离线编排自动参考风格 DNA",
                    subtitle = if (ov.enabled) {
                        "关闭后仅展示画像，需手动点击应用才会影响当前项目"
                    } else {
                        "请先启用上方个人风格 DNA 总开关"
                    },
                    checked = ov.autoApplyEnabled && ov.enabled,
                    onCheckedChange = { if (ov.enabled) onUpdateOverrides(ov.copy(autoApplyEnabled = it)) }
                )

                profile.evidenceLines.forEach { line ->
                    Text(
                        text = "• $line",
                        fontSize = CueTypography.noteSize,
                        lineHeight = CueTypography.noteLine,
                        color = CueColors.InkSecondary
                    )
                }

                Text(
                    text = "节奏手动覆盖（不选则按本机统计）",
                    fontSize = CueTypography.noteSize,
                    color = CueColors.InkSecondary
                )
                val paceOptions = listOf<PacePreference?>(null) + PacePreference.entries
                CueChoiceChips(
                    options = paceOptions,
                    selected = ov.paceOverride,
                    onSelect = { onUpdateOverrides(ov.copy(paceOverride = it)) },
                    label = { it?.displayName ?: "自动" },
                    columns = 4,
                    modifier = Modifier.fillMaxWidth()
                )

                Text(
                    text = "影调 LUT 手动覆盖",
                    fontSize = CueTypography.noteSize,
                    color = CueColors.InkSecondary
                )
                val lutOptions = listOf<ColorLutPreset?>(null) + ColorLutPreset.entries
                CueChoiceChips(
                    options = lutOptions,
                    selected = ov.lutOverride?.let { ColorLutPreset.fromNameSafe(it) },
                    onSelect = { onUpdateOverrides(ov.copy(lutOverride = it?.name)) },
                    label = { it?.displayName ?: "自动" },
                    columns = 3,
                    modifier = Modifier.fillMaxWidth()
                )

                Text(
                    text = "叙事风格手动覆盖",
                    fontSize = CueTypography.noteSize,
                    color = CueColors.InkSecondary
                )
                val styleOptions = listOf<NarrativeStyle?>(null) + NarrativeStyle.entries
                CueChoiceChips(
                    options = styleOptions,
                    selected = ov.styleOverride?.let { NarrativeStyle.fromNameSafe(it) },
                    onSelect = { onUpdateOverrides(ov.copy(styleOverride = it?.name)) },
                    label = { it?.displayName ?: "自动" },
                    columns = 4,
                    modifier = Modifier.fillMaxWidth()
                )

                Text(
                    text = "口述保留倾向覆盖",
                    fontSize = CueTypography.noteSize,
                    color = CueColors.InkSecondary
                )
                val voiceOptions = listOf<Boolean?>(null, true, false)
                CueChoiceChips(
                    options = voiceOptions,
                    selected = ov.preferKeepVoice,
                    onSelect = { onUpdateOverrides(ov.copy(preferKeepVoice = it)) },
                    label = {
                        when (it) {
                            null -> "自动"
                            true -> "优先保留口述"
                            false -> "精简少说"
                        }
                    },
                    columns = 3,
                    modifier = Modifier.fillMaxWidth()
                )

                CueSecondaryButton(
                    text = "清空风格 DNA 与覆盖偏好",
                    onClick = onClear,
                    icon = Icons.Outlined.DeleteOutline,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}
