package com.cuelens.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cuelens.app.camera.CaptureSaveFeedbackLogic
import com.cuelens.app.camera.CaptureSaveFeedbackState
import com.cuelens.app.camera.ViewfinderCleanModeLogic
import com.cuelens.app.contextdirector.ContextDirectorState
import com.cuelens.app.data.ShotSlotEntity
import com.cuelens.app.model.GapRadarState
import com.cuelens.app.ui.components.CueAlertDialog
import com.cuelens.app.ui.components.CueDialogTitle
import com.cuelens.app.ui.components.CuePrimaryButton
import com.cuelens.app.ui.components.CueTextAction
import com.cuelens.app.ui.theme.CueColors
import java.util.Locale

private val CameraControlSurface = Color(0xD91A1E25)

@Composable
internal fun CameraPhoneTopBar(
    title: String,
    elapsedSeconds: Int?,
    highlights: Int,
    monitoring: Boolean,
    onBack: () -> Unit,
    onTools: () -> Unit,
    onMarkHighlight: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (elapsedSeconds == null) CameraOverlayButton(Icons.AutoMirrored.Outlined.ArrowBack, "返回", onBack)
        if (elapsedSeconds != null) Spacer(Modifier.size(48.dp))
        Box(Modifier.weight(1f)) {
            Surface(color = CameraControlSurface, contentColor = Color.White, shape = RoundedCornerShape(14.dp),
                modifier = Modifier.align(if (elapsedSeconds == null) Alignment.CenterStart else Alignment.Center)) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (elapsedSeconds != null) {
                        Box(Modifier.size(8.dp).background(Color(0xFFFF6C69), CircleShape))
                        val time = String.format(Locale.ROOT, "%02d:%02d", elapsedSeconds / 60, elapsedSeconds % 60)
                        Text("录制 $time", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                    } else {
                        Text(if (monitoring) "监看中" else title, fontSize = 13.sp,
                            fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
        if (elapsedSeconds != null) {
            CameraOverlayButton(Icons.Outlined.StarBorder,
                if (highlights == 0) "标高光" else "标高光，已记录 $highlights 个", onMarkHighlight)
        } else {
            CameraOverlayButton(Icons.Outlined.Tune, "拍摄工具", onTools)
        }
    }
}

@Composable
private fun CameraOverlayButton(icon: ImageVector, label: String, onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = Modifier.size(48.dp).background(CameraControlSurface, CircleShape)) {
        Icon(icon, contentDescription = label, tint = Color.White, modifier = Modifier.size(21.dp))
    }
}

/**
 * 取景器纯净模式顶部栏（任务卡 03）：
 * - 「退出纯净模式」按钮始终可见且触控热区 48dp，一键恢复网格 / 构图箭头 / 引导条；
 * - 录制中常显「录制 mm:ss」状态（红点 + 计时）；普通引导提示全部收起，重要错误由底部 Caption 常显。
 */
@Composable
internal fun CameraCleanModeBar(
    elapsedSeconds: Int?,
    onExit: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier
                .heightIn(min = 48.dp)
                .clip(RoundedCornerShape(50))
                .background(CameraControlSurface)
                .clickable(role = Role.Button, onClickLabel = ViewfinderCleanModeLogic.EXIT_LABEL, onClick = onExit)
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(
                imageVector = Icons.Outlined.Visibility,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(18.dp)
            )
            Text(
                text = ViewfinderCleanModeLogic.EXIT_LABEL,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = Color.White,
                maxLines = 1,
                softWrap = false
            )
        }
        if (elapsedSeconds != null) {
            val time = ViewfinderCleanModeLogic.formatElapsed(elapsedSeconds)
            Surface(
                color = CameraControlSurface,
                contentColor = Color.White,
                shape = RoundedCornerShape(14.dp)
            ) {
                Row(
                    modifier = Modifier
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                        .semantics(mergeDescendants = true) {
                            contentDescription = "正在录制，已录制 $time，可使用底部停止按钮结束"
                        },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(Modifier.size(8.dp).background(Color(0xFFFF6C69), CircleShape))
                    Text("录制 $time", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                }
            }
        }
    }
}

/** 录制保存后的简短反馈胶囊（约 1.8 秒自动消失，连续保存时合并为「已连续保存 N 段」）。 */
@Composable
internal fun CameraSaveFeedbackPill(
    state: CaptureSaveFeedbackState,
    modifier: Modifier = Modifier
) {
    val message = CaptureSaveFeedbackLogic.message(state)
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .background(CameraControlSurface)
            .border(1.dp, Color(0x5534D399), RoundedCornerShape(50))
            .padding(horizontal = 12.dp, vertical = 7.dp)
            .semantics(mergeDescendants = true) {
                contentDescription = CaptureSaveFeedbackLogic.accessibilityMessage(state)
            },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Icon(
            imageVector = Icons.Outlined.CheckCircle,
            contentDescription = null,
            tint = Color(0xFF34D399),
            modifier = Modifier.size(15.dp)
        )
        Text(
            text = message,
            color = Color.White,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1
        )
    }
}

@Composable
internal fun CameraPhoneCaption(
    text: String,
    modifier: Modifier = Modifier,
    expanded: Boolean = false,
    onClick: (() -> Unit)? = null
) {
    Row(
        modifier = modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(CameraControlSurface)
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
            .heightIn(min = if (onClick != null) 48.dp else 36.dp)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(text, color = Color.White, fontSize = 13.sp, lineHeight = 17.sp, maxLines = if (expanded) 2 else 1,
            overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        if (onClick != null) {
            Icon(Icons.Outlined.ExpandLess, null, tint = Color.White, modifier = Modifier.size(18.dp))
        }
    }
}

internal data class CameraToolAction(val label: String, val state: String, val onClick: () -> Unit)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CameraPhoneToolSheet(
    actions: List<CameraToolAction>,
    onDismiss: () -> Unit,
    reference: (@Composable () -> Unit)? = null,
    details: @Composable () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var showDetails by remember { mutableStateOf(false) }
    ModalBottomSheet(
        onDismissRequest = onDismiss, sheetState = sheetState,
        containerColor = CueColors.CardSurface, contentColor = CueColors.InkPrimary
    ) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 18.dp, end = 18.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("拍摄工具", fontSize = 23.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                IconButton(onClick = onDismiss) { Icon(Icons.Outlined.Close, "关闭拍摄工具") }
            }
            reference?.invoke()
            actions.chunked(2).forEach { pair ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    pair.forEach { action ->
                        Surface(onClick = action.onClick, color = CueColors.SurfaceMuted,
                            shape = RoundedCornerShape(12.dp), modifier = Modifier.weight(1f)) {
                            Column(Modifier.heightIn(min = 60.dp).padding(horizontal = 12.dp, vertical = 8.dp)) {
                                Text(action.label, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = CueColors.InkPrimary)
                                Text(action.state, fontSize = 12.sp, color = CueColors.InkSecondary, maxLines = 1,
                                    overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                }
            }
            Surface(onClick = { showDetails = !showDetails }, color = CueColors.SurfaceMuted,
                shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                Row(Modifier.heightIn(min = 48.dp).padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text("更多设置", fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    Icon(if (showDetails) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, null)
                }
            }
            if (showDetails) details()
        }
    }
}

internal data class CameraShotSuggestion(
    val radar: GapRadarState,
    val director: ContextDirectorState?,
    val slot: ShotSlotEntity?,
    val isRetake: Boolean,
    val framingHint: String?
)

@Composable
internal fun CameraNextShotDialog(
    radar: GapRadarState,
    director: ContextDirectorState?,
    recommendation: String?,
    isRetake: Boolean,
    framingHint: String?,
    canUseRecommendation: Boolean,
    onFeedback: ((Boolean) -> Unit)?,
    onUseRecommendation: () -> Unit,
    onStoryboard: () -> Unit,
    onDismiss: () -> Unit,
    basisLabel: String? = null
) {
    val progress = "有素材 " + radar.completedSlots + " / " + radar.totalSlots +
        " · 目标已确认 " + radar.confirmedSlotIds.size + " · 已入剪 " + radar.inEditSlotIds.size
    var feedbackRecorded by remember(recommendation) { mutableStateOf(false) }
    val resolvedBasis = basisLabel?.takeIf { it.isNotBlank() }
        ?: radar.nextShotBasisLabel.takeIf { it.isNotBlank() }
        ?: if (isRetake) "无必需缺口，进入可选补拍" else "分镜计划中还缺少这个镜头"
    CueAlertDialog(
        onDismissRequest = onDismiss,
        title = { CueDialogTitle("下一镜", subtitle = progress) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    when {
                        recommendation != null && isRetake -> "可选补拍 · $recommendation"
                        recommendation != null -> "下一镜 · $recommendation"
                        radar.totalSlots == 0 -> "从分镜选择要拍的镜头，或继续自由拍摄"
                        else -> "无必需缺口，已进入可选补拍"
                    },
                    color = CueColors.InkPrimary, fontWeight = FontWeight.SemiBold
                )
                framingHint?.let {
                    Text("取景 · $it", color = CueColors.InkSecondary, fontSize = 13.sp)
                }
                if (director != null) {
                    val contextTip = if (isRetake) "现场提示 · " + director.phase.defaultActionHint else director.suggestionText
                    Text(contextTip, color = CueColors.InkPrimary)
                    Text("依据 · " + director.evidenceChips.joinToString(" · ").ifBlank { "现场画面与镜头进度" },
                        color = CueColors.InkSecondary, fontSize = 13.sp)
                    Text("端侧情境规则", color = CueColors.InkSecondary, fontSize = 12.sp)
                }
                if (recommendation != null || radar.totalSlots > 0) {
                    Text("依据 · $resolvedBasis", color = CueColors.InkSecondary, fontSize = 13.sp)
                }
                if (onFeedback != null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(if (feedbackRecorded) "已记录反馈" else "这条建议有帮助吗？",
                            color = CueColors.InkSecondary, fontSize = 12.sp, modifier = Modifier.weight(1f))
                        if (!feedbackRecorded) {
                            CueTextAction("有用", onClick = {
                                feedbackRecorded = true
                                onFeedback(true)
                            })
                            CueTextAction("没用", onClick = {
                                feedbackRecorded = true
                                onFeedback(false)
                            })
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (canUseRecommendation) {
                CuePrimaryButton(if (isRetake) "设为补拍镜头" else "设为当前镜头", onClick = onUseRecommendation)
            } else {
                CuePrimaryButton("返回取景", onClick = onDismiss)
            }
        },
        dismissButton = { CueTextAction("查看分镜", onClick = onStoryboard) }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CameraPhoneAdvancedSwitches(
    liveDirector: Boolean,
    earphoneHints: Boolean,
    matchCut: Boolean,
    onToggleLiveDirector: () -> Unit,
    onToggleEarphoneHints: () -> Unit,
    onToggleMatchCut: () -> Unit
) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(selected = liveDirector, onClick = onToggleLiveDirector, label = { Text("实时看图") })
        FilterChip(selected = earphoneHints, onClick = onToggleEarphoneHints, label = { Text("耳机提示") })
        FilterChip(selected = matchCut, onClick = onToggleMatchCut, label = { Text("接镜叠影") })
    }
}

@Composable
internal fun CameraPhoneReferenceControls(
    score: Int,
    opacity: Float,
    onOpacityChange: (Float) -> Unit,
    onClear: () -> Unit
) {
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("参考贴合 $score%", color = CueColors.InkPrimary, modifier = Modifier.weight(1f))
            CueTextAction("关闭线稿", onClick = onClear)
        }
        Text("线稿透明度", color = CueColors.InkSecondary, fontSize = 12.sp)
        Slider(value = opacity, onValueChange = onOpacityChange, valueRange = 0.2f..0.85f)
    }
}
