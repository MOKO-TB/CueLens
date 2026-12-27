package com.cuelens.app.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.PrivacyTip
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.cuelens.app.model.ManualRedactionRegion
import com.cuelens.app.model.SensitiveCategory
import com.cuelens.app.privacy.SensitiveCapabilityProbe
import com.cuelens.app.privacy.SensitiveRedactionRules
import com.cuelens.app.ui.theme.CueColors
import com.cuelens.app.ui.theme.CueDimens
import com.cuelens.app.ui.theme.CueStatus
import com.cuelens.app.ui.theme.CueTypography
import java.util.Locale
import kotlin.math.roundToInt

/** 剪辑台「敏感信息脱敏」卡片中的一条自动脱敏框展示项（按片段 + 区域组织）。 */
data class SensitiveAutoRegionItem(
    val clipId: Long,
    val clipIndex: Int,
    val clipLabel: String,
    val region: ManualRedactionRegion
)

/** 敏感类别 → 统一语义状态色（卡片标签、片段标签共用）。 */
@Composable
fun sensitiveCategoryStatus(category: SensitiveCategory?): CueStatus = when (category) {
    SensitiveCategory.LICENSE_PLATE -> CueStatus.INFO
    SensitiveCategory.ADDRESS_TEXT -> CueStatus.WARNING
    SensitiveCategory.ID_DOCUMENT -> CueStatus.DEMO
    SensitiveCategory.SCREEN_NOTIFICATION -> CueStatus.SUCCESS
    null -> CueStatus.NEUTRAL
}

/**
 * 「敏感信息脱敏（端侧启发式）」卡片（手机 / 平板共用，沿用 StudioCard + CueComponents）：
 * - 诚实标注：纯 Kotlin 像素启发式、离线、无 OCR / 文本检测模型（离线探测与许可备注完整展示）；
 * - 总开关（与设置页 / 隐私面板同步）：关闭后自动敏感框不参与预览与导出，手动 / 模板框保留；
 * - 扫描 / 重新扫描当前时间线、清除自动框（保留手动 / 模板框，可撤销）；
 * - 自动框清单：类别、片段、时间范围、置信度、特征依据，可定位与逐条删除；
 * - 四类手动框模板引导（车牌 / 门牌地址 / 证件 / 手机屏幕通知），点选后在预览画面点按放置。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SensitiveRedactionCard(
    enabled: Boolean,
    autoRegions: List<SensitiveAutoRegionItem>,
    manualRegionsCount: Int,
    includedClipCount: Int,
    analyzedClipCount: Int,
    noFrameClipCount: Int,
    isAnalyzing: Boolean,
    progress: Pair<Int, Int>?,
    message: String?,
    isDemoData: Boolean,
    onToggleEnabled: (Boolean) -> Unit,
    onAnalyze: () -> Unit,
    onClearAuto: () -> Unit,
    onEnterManualEdit: () -> Unit,
    onLocate: (SensitiveAutoRegionItem) -> Unit,
    onRemove: (clipId: Long, regionId: String) -> Unit,
    onDismissMessage: () -> Unit,
    modifier: Modifier = Modifier
) {
    StudioCard(modifier = modifier.fillMaxWidth(), cornerRadius = CueDimens.radiusXl, contentPadding = CueDimens.spaceMd) {
        Row(verticalAlignment = Alignment.Top) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = SensitiveCapabilityProbe.DISPLAY_NAME,
                    fontSize = CueTypography.cardTitleSize,
                    lineHeight = CueTypography.cardTitleLine,
                    fontWeight = CueTypography.titleWeight,
                    color = CueColors.InkPrimary
                )
                Text(
                    text = SensitiveCapabilityProbe.SHORT_TAGLINE,
                    fontSize = CueTypography.noteSize,
                    lineHeight = CueTypography.noteLine,
                    color = CueColors.InkSecondary
                )
            }
            Spacer(modifier = Modifier.width(CueDimens.spaceSm))
            CueTag(text = "启发式", status = CueStatus.INFO, showDot = false)
            Spacer(modifier = Modifier.width(CueDimens.spaceXs))
            CueTag(text = "无 OCR 模型", status = CueStatus.NEUTRAL, showDot = false)
            if (isDemoData) {
                Spacer(modifier = Modifier.width(CueDimens.spaceXs))
                CueTag(text = "演示数据", status = CueStatus.DEMO)
            }
        }
        Spacer(modifier = Modifier.height(CueDimens.spaceXs))
        Text(
            text = "在自动路人脱敏与手动打码框之外，按颜色 / 矩形几何 / 边缘密度 / 文本行周期等像素特征，识别疑似 车牌、门牌 / 地址文本、证件、手机屏幕通知 / 聊天界面，" +
                "自动生成马赛克脱敏框并进入现有预览与导出链路（与手动框共用增删、合并、撤销与时间区间）。" +
                "启发式读不出具体文字，可能误报或漏检，请逐条人工核对：误报可删除，漏检请用模板框或手绘框补打。",
            fontSize = CueTypography.noteSize,
            lineHeight = CueTypography.noteLine,
            color = CueColors.InkSecondary
        )

        Spacer(modifier = Modifier.height(CueDimens.spaceXs))
        CueSwitchRow(
            title = "启用敏感信息脱敏",
            subtitle = "关闭后预览与导出均忽略自动生成的敏感脱敏框；已保存结果与手动 / 模板框保留，重新开启即恢复。开关与「设置 → 隐私脱敏」「隐私与数据管理」同步。",
            checked = enabled,
            onCheckedChange = onToggleEnabled
        )

        message?.let { msg ->
            Spacer(modifier = Modifier.height(CueDimens.spaceSm))
            CueStatusBanner(
                message = msg,
                status = when {
                    msg.contains("未能") || msg.contains("未发现") || msg.contains("没有") || msg.contains("已关闭") -> CueStatus.WARNING
                    msg.startsWith("已") -> CueStatus.SUCCESS
                    else -> CueStatus.INFO
                },
                actionLabel = "知道了",
                onAction = onDismissMessage
            )
        }

        if (!enabled) {
            Spacer(modifier = Modifier.height(CueDimens.spaceSm))
            CueStatusBanner(
                message = "敏感信息脱敏已关闭：已保存的 ${autoRegions.size} 个自动敏感框不参与预览与导出，也不会自动扫描；手动绘制 / 模板框（${manualRegionsCount} 个）不受影响。重新开启后将恢复已保存的自动框并对未扫描片段补扫。",
                status = CueStatus.NEUTRAL
            )
            return@StudioCard
        }

        Spacer(modifier = Modifier.height(CueDimens.spaceSm))
        if (isAnalyzing) {
            val done = progress?.first ?: 0
            val total = (progress?.second ?: includedClipCount).coerceAtLeast(1)
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(
                    modifier = Modifier.size(CueDimens.iconSizeSm),
                    strokeWidth = 2.dp,
                    color = CueColors.AccentBlue
                )
                Spacer(modifier = Modifier.width(CueDimens.spaceSm))
                Text(
                    text = "正在端侧扫描第 ${(done + 1).coerceAtMost(total)}/$total 段（等间隔抽帧约 ${com.cuelens.app.privacy.SensitiveRegionHeuristics.SAMPLE_FRAME_WIDTH}px 做像素启发式分析，不联网、不调用 OCR 模型）…",
                    fontSize = CueTypography.captionSize,
                    lineHeight = CueTypography.captionLine,
                    color = CueColors.AccentBlue,
                    fontWeight = FontWeight.Medium
                )
            }
        } else {
            val counts = SensitiveRedactionRules.countByCategory(autoRegions.map { it.region })
            Text(
                text = buildString {
                    append("已扫描 $analyzedClipCount/$includedClipCount 段启用片段")
                    if (noFrameClipCount > 0) append(" · $noFrameClipCount 段未能抽帧")
                    append(" · 自动敏感脱敏框 ${autoRegions.size} 个（${SensitiveRedactionRules.formatCounts(counts)}）")
                    append(" · 手动 / 模板框 $manualRegionsCount 个")
                },
                fontSize = CueTypography.captionSize,
                lineHeight = CueTypography.captionLine,
                color = CueColors.InkPrimary,
                fontWeight = FontWeight.Medium
            )
            Spacer(modifier = Modifier.height(CueDimens.spaceXs))
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(CueDimens.spaceXs + 2.dp),
                verticalArrangement = Arrangement.spacedBy(CueDimens.spaceXs)
            ) {
                if (analyzedClipCount == 0) {
                    CuePrimaryButton(
                        text = "扫描当前时间线（端侧离线）",
                        onClick = onAnalyze,
                        icon = Icons.Outlined.Search,
                        enabled = includedClipCount > 0
                    )
                } else {
                    CueTonalButton(
                        text = "重新扫描",
                        onClick = onAnalyze,
                        status = CueStatus.INFO,
                        icon = Icons.Outlined.Search,
                        enabled = includedClipCount > 0
                    )
                }
                if (autoRegions.isNotEmpty()) {
                    CueTonalButton(
                        text = "清除自动框（保留手动）",
                        onClick = onClearAuto,
                        status = CueStatus.WARNING,
                        icon = Icons.Outlined.DeleteSweep
                    )
                }
                if (includedClipCount > 0) {
                    CueTonalButton(
                        text = "手动脱敏 / 模板补框",
                        onClick = onEnterManualEdit,
                        status = CueStatus.INFO,
                        icon = Icons.Outlined.PrivacyTip
                    )
                }
            }
        }

        if (autoRegions.isNotEmpty()) {
            Spacer(modifier = Modifier.height(CueDimens.spaceSm))
            Text(
                text = "自动敏感脱敏框清单（${autoRegions.size} 个，点击「定位」跳到对应片段并进入脱敏编辑；「删除」仅移除该框，可撤销）",
                fontSize = CueTypography.captionSize,
                lineHeight = CueTypography.captionLine,
                fontWeight = FontWeight.SemiBold,
                color = CueColors.InkPrimary
            )
            Spacer(modifier = Modifier.height(CueDimens.spaceXs))
            autoRegions.take(30).forEach { item ->
                SensitiveRegionRow(
                    item = item,
                    onLocate = { onLocate(item) },
                    onRemove = { onRemove(item.clipId, item.region.id) }
                )
                Spacer(modifier = Modifier.height(CueDimens.spaceXs))
            }
            if (autoRegions.size > 30) {
                Text(
                    text = "仅显示前 30 个自动脱敏框（共 ${autoRegions.size} 个）；其余可在预览中切到对应片段点按删除，或用「清除自动框」统一清除。",
                    fontSize = CueTypography.noteSize,
                    lineHeight = CueTypography.noteLine,
                    color = CueColors.InkSecondary
                )
            }
        } else if (!isAnalyzing && analyzedClipCount > 0) {
            Spacer(modifier = Modifier.height(CueDimens.spaceSm))
            Text(
                text = "未发现可信的敏感区域候选。若画面确有车牌、门牌 / 地址文本、证件或手机屏幕通知 / 聊天记录，请点「手动脱敏 / 模板补框」，在预览中选择模板后点按放置，或直接手绘矩形。",
                fontSize = CueTypography.noteSize,
                lineHeight = CueTypography.noteLine,
                color = CueColors.InkSecondary
            )
        }

        val details = rememberSaveable { mutableStateOf(false) }
        Text(
            text = "离线检测不识别文字，可能漏检或误报。请回看画面，必要时手动补框。",
            fontSize = CueTypography.noteSize,
            lineHeight = CueTypography.noteLine,
            color = CueColors.InkPrimary
        )
        CueTextAction(
            text = if (details.value) "收起说明" else "查看补框方法与检测限制",
            onClick = { details.value = !details.value }
        )
        if (details.value) {
            // 手动框模板引导（四类）
            Spacer(modifier = Modifier.height(CueDimens.spaceSm))
            Text(
                text = "手动框模板引导（漏检时使用：进入手动脱敏编辑 → 点选类别 → 在预览画面点按目标位置放置）",
                fontSize = CueTypography.captionSize,
                lineHeight = CueTypography.captionLine,
                fontWeight = FontWeight.SemiBold,
                color = CueColors.InkPrimary
            )
            Spacer(modifier = Modifier.height(CueDimens.spaceXs))
            SensitiveCategory.entries.forEach { category ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 2.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    Text(
                        text = "${category.displayName}　",
                        fontSize = CueTypography.noteSize,
                        lineHeight = CueTypography.noteLine,
                        fontWeight = FontWeight.SemiBold,
                        color = sensitiveCategoryStatus(category).content
                    )
                    Text(
                        text = category.templateHint,
                        fontSize = CueTypography.noteSize,
                        lineHeight = CueTypography.noteLine,
                        color = CueColors.InkSecondary,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            // 如实标注：引擎、离线 OCR 探测结论、许可与能力边界
            Spacer(modifier = Modifier.height(CueDimens.spaceXs))
            Text(
                text = "引擎：${SensitiveCapabilityProbe.ENGINE_LABEL}。${SensitiveCapabilityProbe.MODEL_PROBE_NOTE}",
                fontSize = CueTypography.noteSize,
                lineHeight = CueTypography.noteLine,
                color = CueColors.InkSecondary
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = SensitiveCapabilityProbe.BOUNDARY_NOTE,
                fontSize = CueTypography.noteSize,
                lineHeight = CueTypography.noteLine,
                color = CueColors.InkSecondary
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = SensitiveCapabilityProbe.LICENSE_NOTE,
                fontSize = CueTypography.noteSize,
                lineHeight = CueTypography.noteLine,
                color = CueColors.InkSecondary
            )
        }
    }
}

@Composable
private fun SensitiveRegionRow(
    item: SensitiveAutoRegionItem,
    onLocate: () -> Unit,
    onRemove: () -> Unit
) {
    val region = item.region
    val category = region.category
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            CueTag(
                text = category?.shortLabel ?: "敏感",
                status = sensitiveCategoryStatus(category),
                showDot = false
            )
            Spacer(modifier = Modifier.width(CueDimens.spaceSm))
            Text(
                text = "片段 #${item.clipIndex} · ${item.clipLabel} · ${region.timeLabel()} · 置信度 ${(region.confidence.coerceIn(0f, 1f) * 100f).roundToInt()}%",
                fontSize = CueTypography.captionSize,
                lineHeight = CueTypography.captionLine,
                fontWeight = FontWeight.Medium,
                color = CueColors.InkPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = region.note.ifBlank { "启发式候选" } + " · " + String.format(Locale.US, "框 %.2f,%.2f–%.2f,%.2f", region.leftNorm, region.topNorm, region.rightNorm, region.bottomNorm),
                fontSize = CueTypography.noteSize,
                lineHeight = CueTypography.noteLine,
                color = CueColors.InkSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            CueTextAction(text = "定位", onClick = onLocate, status = CueStatus.INFO)
            CueTextAction(text = "删除", onClick = onRemove, status = CueStatus.ERROR)
        }
    }
}
