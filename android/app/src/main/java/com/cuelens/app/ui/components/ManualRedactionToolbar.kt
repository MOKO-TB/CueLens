package com.cuelens.app.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.outlined.CallMerge
import androidx.compose.material.icons.outlined.CleaningServices
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.cuelens.app.model.RedactionEffect
import com.cuelens.app.ui.theme.CueColors
import com.cuelens.app.ui.theme.CueDimens
import com.cuelens.app.ui.theme.CueStatus
import com.cuelens.app.ui.theme.CueTypography
import java.util.Locale

/** 新建脱敏框的时间作用范围。 */
enum class RedactionTimeScope(val label: String, val hint: String) {
    WHOLE("整段片段", "框在片段全程生效"),
    RANGE("指定时间区间", "仅在原片指定秒数区间内生效，用于短暂入镜的敏感信息")
}

/**
 * 剪辑台「手动脱敏编辑」工具栏：选择遮盖样式与时间范围，撤销 / 清除 / 合并，完成后退出编辑模式。
 * 沿用 CueComponents（CueChoiceChips / CueTonalButton / CueTextAction / CueTag / StudioCard）。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ManualRedactionToolbar(
    clipLabel: String?,
    regionCount: Int,
    canUndo: Boolean,
    effect: RedactionEffect,
    onEffectChange: (RedactionEffect) -> Unit,
    timeScope: RedactionTimeScope,
    onTimeScopeChange: (RedactionTimeScope) -> Unit,
    rangeSeconds: ClosedFloatingPointRange<Float>,
    rangeBoundsSeconds: ClosedFloatingPointRange<Float>,
    onRangeChange: (ClosedFloatingPointRange<Float>) -> Unit,
    onUndo: () -> Unit,
    onClearAll: () -> Unit,
    onMergeOverlapping: () -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier
) {
    StudioCard(
        modifier = modifier.fillMaxWidth(),
        cornerRadius = CueDimens.radiusLg,
        containerColor = CueColors.SurfaceMuted,
        borderColor = CueColors.AccentViolet.copy(alpha = 0.35f),
        contentPadding = CueDimens.spaceMd
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "手动脱敏编辑",
                    fontSize = CueTypography.cardTitleSize,
                    lineHeight = CueTypography.cardTitleLine,
                    fontWeight = CueTypography.titleWeight,
                    color = CueColors.InkPrimary
                )
                Text(
                    text = clipLabel?.let { "$it · 在上方画面拖拽绘制矩形框；点击已有框可删除" }
                        ?: "请先在下方片段列表选择一段素材",
                    fontSize = CueTypography.noteSize,
                    lineHeight = CueTypography.noteLine,
                    color = CueColors.InkSecondary
                )
            }
            Spacer(modifier = Modifier.width(CueDimens.spaceSm))
            CueTag(text = "已画 $regionCount 框", status = CueStatus.INFO)
            Spacer(modifier = Modifier.width(CueDimens.spaceSm))
            CueTonalButton(
                text = "完成",
                onClick = onDone,
                status = CueStatus.SUCCESS,
                icon = Icons.Outlined.Check
            )
        }

        Spacer(modifier = Modifier.height(CueDimens.spaceSm))

        Text(
            text = "遮盖样式",
            fontSize = CueTypography.captionSize,
            lineHeight = CueTypography.captionLine,
            fontWeight = CueTypography.emphasisWeight,
            color = CueColors.InkSecondary
        )
        Spacer(modifier = Modifier.height(CueDimens.spaceXs))
        CueChoiceChips(
            options = RedactionEffect.entries,
            selected = effect,
            onSelect = onEffectChange,
            label = { "${it.displayName} · ${it.description}" },
            modifier = Modifier.fillMaxWidth()
        )

        Spacer(modifier = Modifier.height(CueDimens.spaceSm))

        Text(
            text = "生效时间",
            fontSize = CueTypography.captionSize,
            lineHeight = CueTypography.captionLine,
            fontWeight = CueTypography.emphasisWeight,
            color = CueColors.InkSecondary
        )
        Spacer(modifier = Modifier.height(CueDimens.spaceXs))
        CueChoiceChips(
            options = RedactionTimeScope.entries,
            selected = timeScope,
            onSelect = onTimeScopeChange,
            label = { it.label },
            modifier = Modifier.fillMaxWidth()
        )
        if (timeScope == RedactionTimeScope.RANGE) {
            Spacer(modifier = Modifier.height(CueDimens.spaceXs))
            Text(
                text = String.format(
                    Locale.US,
                    "新区间：%.1fs ~ %.1fs（原片时间，可拖动调整）",
                    rangeSeconds.start,
                    rangeSeconds.endInclusive
                ),
                fontSize = CueTypography.noteSize,
                lineHeight = CueTypography.noteLine,
                color = CueColors.AccentViolet
            )
            RangeSlider(
                value = rangeSeconds,
                onValueChange = { next ->
                    if (next.endInclusive - next.start >= 0.2f) onRangeChange(next)
                },
                valueRange = rangeBoundsSeconds
            )
        }

        Spacer(modifier = Modifier.height(CueDimens.spaceXs))
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(CueDimens.spaceXs),
            verticalArrangement = Arrangement.spacedBy(0.dp)
        ) {
            CueTonalButton(
                text = "撤销上一步",
                onClick = onUndo,
                status = CueStatus.NEUTRAL,
                icon = Icons.AutoMirrored.Outlined.Undo,
                enabled = canUndo
            )
            CueTonalButton(
                text = "合并重叠框",
                onClick = onMergeOverlapping,
                status = CueStatus.INFO,
                icon = Icons.Outlined.CallMerge,
                enabled = regionCount > 1
            )
            CueTonalButton(
                text = "清除全部",
                onClick = onClearAll,
                status = CueStatus.ERROR,
                icon = Icons.Outlined.CleaningServices,
                enabled = regionCount > 0
            )
        }
        Spacer(modifier = Modifier.height(CueDimens.spaceXs))
        Text(
            text = "手动框、模板框与敏感信息自动框（车牌 / 门牌地址 / 证件 / 屏幕通知）共用同一链路，并与自动路人脱敏并存，预览与本地导出均生效；时间区间按原片时间计算，分割 / 复制片段后仍然有效。点按画面中已有框（含自动框）可删除，误报直接删、漏检用下方模板或手绘补框。",
            fontSize = CueTypography.noteSize,
            lineHeight = CueTypography.noteLine,
            color = CueColors.InkSecondary
        )
    }
}
