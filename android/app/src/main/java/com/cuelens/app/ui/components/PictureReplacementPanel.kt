package com.cuelens.app.ui.components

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cuelens.app.replace.PictureReplacementEngine
import com.cuelens.app.replace.ReplacementIssueCode
import com.cuelens.app.replace.ReplacementStatus
import com.cuelens.app.replace.ResolvedPictureReplacement
import com.cuelens.app.replace.SupplementScanPhase
import com.cuelens.app.replace.SupplementScanRules
import com.cuelens.app.replace.SupplementScanUiState
import com.cuelens.app.ui.theme.CueColors
import com.cuelens.app.ui.theme.CueDimens

/**
 * 任务卡 07 · 剪辑台「只换画面，保留原声」状态条（手机 / 平板共用）：
 * - 生效中关联：显示目标时段 → 成片时段、补充片、画幅处理；提供「人工核对」「一键返回原画面」（移除关联，可撤销）；
 * - 失效 / 冲突关联（主片裁剪、拆分跨边界、补充片缺失、源范围被裁、源片太短、区间重叠、脱敏待补）：
 *   显式列出原因，提供「重选」（先移除再打开试放页）与「移除」；
 * - R11 补充素材一键隐私扫描：问题行显示补充片编号、失败原因与「扫描该素材」；扫描中显示进度与「取消」；
 *   失败可重试；无有效帧 / 缺文件 / 缺素材不提供循环扫描入口，改为重选 / 移除；扫描完成后回到本卡并提示重新走
 *   原导出 / 发布前检查（绝不自动导出），可打开「人工核对」查看抽帧画面与脱敏框并删除误报；
 * - 组内不改变预览 / 播放行为，只作提示与操作入口。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PictureReplacementStatusCard(
    replacements: List<ResolvedPictureReplacement>,
    message: String?,
    onRemove: (String) -> Unit,
    onReselect: (String) -> Unit,
    onDismissMessage: () -> Unit,
    onReadSources: () -> Unit,
    modifier: Modifier = Modifier,
    activeProjectId: Long? = null,
    supplementScans: Map<Long, SupplementScanUiState> = emptyMap(),
    sensitiveRedactionEnabled: Boolean = true,
    onScanSupplement: (Long) -> Unit = {},
    onCancelSupplementScan: (Long) -> Unit = {},
    onReviewSupplement: (Long) -> Unit = {}
) {
    if (replacements.isEmpty() && message.isNullOrBlank()) return
    var expanded by rememberSaveable { mutableStateOf(false) }
    val pending = replacements.count { !it.isExportable }
    val config = LocalConfiguration.current
    val compact = config.screenWidthDp < 300f * config.fontScale
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(CueDimens.radiusLg))
            .background(CueColors.SurfaceMuted)
            .border(CueDimens.strokeHairline, CueColors.BorderHairline, RoundedCornerShape(CueDimens.radiusLg))
            .padding(horizontal = 10.dp, vertical = 2.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = when {
                    pending > 0 -> "换画面 · $pending 条待处理"
                    replacements.isEmpty() -> "换画面"
                    compact -> "换画面 ×${replacements.size}"
                    else -> "保留原声 · ${replacements.size} 处换画面"
                },
                fontSize = 12.sp,
                lineHeight = 16.sp,
                fontWeight = FontWeight.SemiBold,
                color = CueColors.InkPrimary,
                modifier = Modifier.weight(1f)
            )
            if (replacements.isNotEmpty()) {
                TextButton(onClick = onReadSources) {
                    Text("逐句看", color = CueColors.AccentBlue, fontSize = 13.sp)
                }
                TextButton(onClick = { expanded = !expanded }) {
                    Text(if (expanded) "收起" else "明细", color = CueColors.InkPrimary, fontSize = 13.sp)
                }
            }
        }
        if (!message.isNullOrBlank()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(message, Modifier.weight(1f), color = CueColors.InkPrimary, fontSize = 12.sp, lineHeight = 17.sp)
                TextButton(onClick = onDismissMessage) {
                    Text("关闭提示", color = CueColors.AccentBlue, fontSize = 12.sp)
                }
            }
        }
        // Problems remain actionable even while successful replacements are folded away.
        replacements.filter { expanded || !it.isExportable }.forEach { r ->
            val invalid = r.status != ReplacementStatus.VALID
            val needScan = !invalid && !r.redactionVerified
            val clipId = r.supplementClipId
            val supp = r.supplementClip
            val activePid = activeProjectId ?: r.association.projectId
            val scanState = supplementScans[clipId]?.takeIf { it.projectId == r.association.projectId }
            val running = scanState?.isRunning == true
            val readiness = SupplementScanRules.readiness(
                activeProjectId = activePid,
                projectId = r.association.projectId,
                clip = supp,
                sensitiveRedactionEnabled = sensitiveRedactionEnabled
            )
            val canScanNow = readiness is SupplementScanRules.Readiness.Ready
            val missingMaterial = r.issues.any {
                it.code == ReplacementIssueCode.SUPPLEMENT_MISSING || it.code == ReplacementIssueCode.SUPPLEMENT_FILE_MISSING
            }
            val noFrameRecord = SupplementScanRules.hasNoFrameRecord(supp)
            val scanSummary = SupplementScanRules.scanSummary(supp, clipId)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(
                        when {
                            invalid -> CueColors.AccentCoralInk.copy(alpha = 0.08f)
                            needScan -> CueColors.AccentBlue.copy(alpha = 0.08f)
                            else -> CueColors.CardSurface
                        }
                    )
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Text(
                    text = PictureReplacementEngine.summaryLine(r),
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (invalid) CueColors.AccentCoralInk else CueColors.InkPrimary
                )
                if (invalid) {
                    r.issues.forEach { issue ->
                        Text(
                            text = "· ${issue.message}",
                            fontSize = 10.sp,
                            lineHeight = 14.sp,
                            color = CueColors.AccentCoralInk
                        )
                    }
                } else if (needScan) {
                    when {
                        running -> Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(12.dp),
                                strokeWidth = 1.6.dp,
                                color = CueColors.AccentBlue
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = "正在扫描补充片 #$clipId：端侧离线抽帧做像素启发式分析（不联网、不含 OCR），可取消…",
                                fontSize = 10.sp,
                                lineHeight = 14.sp,
                                color = CueColors.AccentBlue,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.weight(1f)
                            )
                        }
                        scanState?.phase is SupplementScanPhase.Failed -> Text(
                            text = "· 扫描失败：${(scanState.phase as SupplementScanPhase.Failed).message}",
                            fontSize = 10.sp,
                            lineHeight = 14.sp,
                            color = CueColors.AccentCoralInk
                        )
                        scanState?.phase is SupplementScanPhase.Blocked -> Text(
                            text = "· 无法扫描：${(scanState.phase as SupplementScanPhase.Blocked).message}",
                            fontSize = 10.sp,
                            lineHeight = 14.sp,
                            color = CueColors.AccentCoralInk
                        )
                        scanState?.phase is SupplementScanPhase.Cancelled -> Text(
                            text = "· 已取消扫描补充片 #$clipId，结果未写入；需要时可重新点「扫描该素材」。",
                            fontSize = 10.sp,
                            lineHeight = 14.sp,
                            color = CueColors.AccentBlue
                        )
                        missingMaterial -> Text(
                            text = "· 补充片 #$clipId 素材或源文件缺失，无法扫描；请重选补充素材或移除换画面。",
                            fontSize = 10.sp,
                            lineHeight = 14.sp,
                            color = CueColors.AccentCoralInk
                        )
                        noFrameRecord -> Text(
                            text = "· 补充片 #$clipId 上次扫描未抽到有效画面帧，不能视作已通过；请重选补充素材或移除换画面。",
                            fontSize = 10.sp,
                            lineHeight = 14.sp,
                            color = CueColors.AccentCoralInk
                        )
                        !sensitiveRedactionEnabled -> Text(
                            text = "· 敏感信息脱敏已关闭：开启后可原地扫描补充片 #$clipId；关闭期间不要求补充片扫描。",
                            fontSize = 10.sp,
                            lineHeight = 14.sp,
                            color = CueColors.AccentBlue
                        )
                        else -> Text(
                            text = "· 补充片 #$clipId 尚未完成敏感信息扫描：可以预览，但导出会被拦截。" +
                                "点「扫描该素材」原地扫描并人工核对，或移除换画面。",
                            fontSize = 10.sp,
                            lineHeight = 14.sp,
                            color = CueColors.AccentBlue
                        )
                    }
                } else {
                    scanSummary?.let { summary ->
                        Text(
                            text = summary,
                            fontSize = 10.sp,
                            lineHeight = 14.sp,
                            color = CueColors.InkSecondary
                        )
                    }
                }
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    if (invalid || noFrameRecord) {
                        Text(
                            text = "重选",
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            color = CueColors.AccentBlue,
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(CueColors.AccentBlueSoft)
                                .clickable { onReselect(r.association.associationId) }
                                .padding(horizontal = 9.dp, vertical = 4.dp)
                        )
                    }
                    if (needScan) {
                        when {
                            running -> RowChip(
                                text = "取消扫描",
                                color = CueColors.InkPrimary,
                                background = CueColors.SurfaceMuted,
                                onClick = { onCancelSupplementScan(clipId) }
                            )
                            canScanNow -> RowChip(
                                text = if (scanState?.phase is SupplementScanPhase.Failed || scanState?.phase is SupplementScanPhase.Blocked) "重试扫描" else "扫描该素材",
                                color = CueColors.AccentBlue,
                                background = CueColors.AccentBlueSoft,
                                onClick = { onScanSupplement(clipId) }
                            )
                            noFrameRecord -> RowChip(
                                text = "查看素材",
                                color = CueColors.InkPrimary,
                                background = CueColors.SurfaceMuted,
                                onClick = { onReviewSupplement(clipId) }
                            )
                        }
                    } else if (!invalid && supp != null) {
                        RowChip(
                            text = "人工核对",
                            color = CueColors.AccentBlue,
                            background = CueColors.AccentBlueSoft,
                            onClick = { onReviewSupplement(clipId) }
                        )
                    }
                    Text(
                        text = if (invalid) "移除" else "一键返回原画面",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = CueColors.AccentCoralInk,
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(CueColors.CardSurface)
                            .clickable { onRemove(r.association.associationId) }
                            .padding(horizontal = 9.dp, vertical = 4.dp)
                    )
                }
            }
        }
        if (expanded) Text(
            text = "补充片默认静音；主片原声、字幕与成片总时长不变；补充画面只使用自己的脱敏框。" +
                "「扫描该素材」只更新补充素材自己的脱敏框与扫描记录（保留手动 / 模板框、豁免、时间线与入剪状态），" +
                "不会自动导出；扫描后请回到本卡重新点「导出」或发布前检查。移除 / 返回原画面可撤销一次。" +
                "工程包会携带换画面关联；旧客户端（v0.18.x 及更早）无法还原该段，导入后只会恢复原画面与原声，需在新版本重新设置。",
            fontSize = 9.sp,
            lineHeight = 13.sp,
            color = CueColors.InkSecondary
        )
    }
}

/** 状态卡内的紧凑操作胶囊（与既有操作同尺寸，触控区由外层点击区域保证）。 */
@Composable
private fun RowChip(
    text: String,
    color: androidx.compose.ui.graphics.Color,
    background: androidx.compose.ui.graphics.Color,
    onClick: () -> Unit
) {
    Text(
        text = text,
        fontSize = 10.sp,
        fontWeight = FontWeight.Bold,
        color = color,
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(background)
            .clickable(onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 4.dp)
    )
}
