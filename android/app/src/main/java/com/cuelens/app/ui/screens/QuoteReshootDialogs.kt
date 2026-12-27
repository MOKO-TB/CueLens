package com.cuelens.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cuelens.app.highlight.formatEventTime
import com.cuelens.app.quote.QuoteReshootEngine
import com.cuelens.app.ui.components.CueAlertDialog
import com.cuelens.app.ui.components.CueDialogTitle
import com.cuelens.app.ui.components.CuePrimaryButton
import com.cuelens.app.ui.components.CueTextAction
import com.cuelens.app.ui.components.CueTextField
import com.cuelens.app.ui.theme.CueColors
import com.cuelens.app.ui.theme.CueStatus

/**
 * P03 · 从一句话发起定向补拍前的确认弹窗：
 * 预填目标（可修改），展示将记录的工程 / 主片 / 字幕 ID / 文本快照 / 源区间，以及「示意 / 范围 / 扩大范围风险」。
 * 用户点「确认并去补拍」后才创建任务；已有待补拍任务时只提示、不覆盖；取消不写任何数据。
 */
@Composable
internal fun QuoteReshootConfirmDialog(
    prefill: QuoteReshootEngine.Prefill,
    pendingConflict: String?,
    onConfirm: (goal: String) -> Unit,
    onDismiss: () -> Unit
) {
    var goal by remember(prefill) { mutableStateOf(prefill.goal) }
    val context = prefill.context
    val rangeLabel = if (context.quoteSourceStartMs != null && context.quoteSourceEndMs != null) {
        "${formatEventTime(context.quoteSourceStartMs)}–${formatEventTime(context.quoteSourceEndMs)}"
    } else {
        "整段（无逐句时间码）"
    }
    val timelineLabel = if (context.quoteTimelineStartMs != null && context.quoteTimelineEndMs != null) {
        "${formatEventTime(context.quoteTimelineStartMs)}–${formatEventTime(context.quoteTimelineEndMs)}"
    } else {
        "当前片段区间"
    }
    CueAlertDialog(
        onDismissRequest = onDismiss,
        title = {
            CueDialogTitle(
                title = "补拍这一句",
                subtitle = "确认后才创建补拍任务并进入取景；取消不改动工程"
            )
        },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("目标（可修改，作为取景器补拍标题与说明）",
                    color = CueColors.InkSecondary, fontSize = 12.sp, lineHeight = 17.sp)
                CueTextField(
                    value = goal,
                    onValueChange = { goal = it.take(80) },
                    label = "补拍目标",
                    modifier = Modifier.fillMaxWidth(),
                    enabled = pendingConflict == null
                )
                Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                        .background(CueColors.SurfaceSubtle).padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Text("将记录：工程 #${prefill.projectId} · 主片 #${context.quoteClipId} · " +
                        (if (context.quoteCueId != null) "字幕 #${context.quoteCueId}" else "片段级（无逐句时间码）"),
                        color = CueColors.InkPrimary, fontSize = 12.sp, lineHeight = 17.sp)
                    Text("源区间 $rangeLabel · 时间线 $timelineLabel",
                        color = CueColors.InkPrimary, fontSize = 12.sp, lineHeight = 17.sp)
                    Text("文本快照：「${context.quoteText}」",
                        color = CueColors.InkPrimary, fontSize = 12.sp, lineHeight = 17.sp)
                }
                Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                        .background(CueColors.AccentBlueSoft).padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Text("示意：${prefill.scope.illustrativeNote}",
                        color = CueColors.InkPrimary, fontSize = 12.sp, lineHeight = 17.sp)
                    Text("范围：${prefill.scope.scopeLabel}",
                        color = CueColors.InkPrimary, fontSize = 12.sp, lineHeight = 17.sp, fontWeight = FontWeight.SemiBold)
                    Text(prefill.scope.rangeRisk,
                        color = CueColors.AccentAmberInk, fontSize = 12.sp, lineHeight = 17.sp)
                }
                if (pendingConflict != null) {
                    Text(pendingConflict,
                        color = CueColors.AccentAmberInk, fontSize = 13.sp, lineHeight = 19.sp, fontWeight = FontWeight.SemiBold)
                    Text("不会覆盖已有待办：请先完成或取消已有补拍任务，再回到这里发起新的补拍。",
                        color = CueColors.InkSecondary, fontSize = 12.sp, lineHeight = 17.sp)
                } else {
                    Text("确认后进入取景；拍到的新素材先存素材库，回到原句对照并确认前不会改动时间线。",
                        color = CueColors.InkSecondary, fontSize = 12.sp, lineHeight = 17.sp)
                }
            }
        },
        confirmButton = {
            CuePrimaryButton(
                text = "确认并去补拍",
                onClick = { onConfirm(goal.trim()) },
                enabled = goal.isNotBlank() && pendingConflict == null
            )
        },
        dismissButton = {
            CueTextAction("取消", onClick = onDismiss, status = CueStatus.NEUTRAL)
        }
    )
}

/**
 * P03 · 补拍返回不能可靠恢复时的提示：不自动替换、不按相似文字绑定；只提供只读定位原句与保留新拍素材。
 */
@Composable
internal fun QuoteReshootReturnDialog(
    decision: QuoteReshootEngine.ReturnDecision,
    onLocate: () -> Unit,
    onDismiss: () -> Unit
) {
    val needsReselect = decision.status == QuoteReshootEngine.ReturnStatus.NEEDS_RESELECT
    CueAlertDialog(
        onDismissRequest = onDismiss,
        title = {
            CueDialogTitle(
                title = if (needsReselect) "补拍返回：请重新选择原句" else "补拍返回：仅可只读定位",
                subtitle = "原工程时间线未改动；新拍素材保留在素材库"
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(decision.message, color = CueColors.InkPrimary, fontSize = 13.sp, lineHeight = 19.sp)
                decision.locate?.let { locate ->
                    Column(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                            .background(CueColors.SurfaceSubtle).padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Text("原句（只读）：${locate.text.take(30)}",
                            color = CueColors.InkPrimary, fontSize = 12.sp, lineHeight = 17.sp)
                        Text("主片 #${locate.clipId} · 成片 ${formatEventTime(locate.globalStartMs)} 起",
                            color = CueColors.InkSecondary, fontSize = 12.sp, lineHeight = 17.sp)
                    }
                }
                if (needsReselect) {
                    Text("不会按相似文字强行绑定；可只读定位原句后重新选择句子，再发起补拍。",
                        color = CueColors.AccentAmberInk, fontSize = 12.sp, lineHeight = 17.sp)
                }
                if (decision.locate == null) {
                    Text("原句已无法可靠定位，仅可保留新拍素材；时间线未改动。",
                        color = CueColors.AccentAmberInk, fontSize = 12.sp, lineHeight = 17.sp)
                }
                Text("新拍候选：${decision.candidate?.let { "素材 #${it.id}" } ?: "无"}；仅存素材不会进入时间线，也不会消除任何缺口。",
                    color = CueColors.InkSecondary, fontSize = 12.sp, lineHeight = 17.sp)
            }
        },
        confirmButton = {
            if (decision.locate != null) {
                CuePrimaryButton("只读定位原句", onClick = onLocate)
            } else {
                CuePrimaryButton("保留新拍素材", onClick = onDismiss)
            }
        },
        dismissButton = if (decision.locate != null) {
            { CueTextAction("仅存素材", onClick = onDismiss, status = CueStatus.NEUTRAL) }
        } else {
            null
        }
    )
}
