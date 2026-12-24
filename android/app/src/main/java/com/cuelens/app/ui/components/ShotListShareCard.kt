package com.cuelens.app.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cuelens.app.data.ProjectEntity
import com.cuelens.app.data.ShotSlotEntity
import com.cuelens.app.model.ShotType
import com.cuelens.app.shotlist.SharedShotListPlan
import com.cuelens.app.shotlist.ShotListShareCodec
import com.cuelens.app.ui.theme.CueColors
import com.cuelens.app.ui.theme.CueDimens
import com.cuelens.app.ui.theme.CueStatus
import com.cuelens.app.ui.theme.CueTypography

/**
 * 档案页紧凑入口卡片：同伴拍单离线分享卡（复制短码 / 粘贴导入）。
 */
@Composable
fun ShotListShareEntryCard(
    hasActiveProject: Boolean,
    slotCount: Int,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier
) {
    StudioCard(
        modifier = modifier
            .fillMaxWidth()
            .clickable { onOpen() },
        cornerRadius = 16.dp,
        containerColor = CueColors.CardSurface,
        borderColor = CueColors.BorderHairline,
        contentPadding = 12.dp
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                Icon(
                    imageVector = CueLineIcons.ShareCard,
                    contentDescription = null,
                    tint = CueColors.AccentBlue,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "同伴拍单分享卡",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = CueColors.InkPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = if (hasActiveProject && slotCount > 0) {
                            "导出当前 $slotCount 镜打卡短码，或粘贴同伴拍单协同合拍"
                        } else {
                            "粘贴同伴离线短码，一键同步同一份拍摄打卡表"
                        },
                        fontSize = 11.sp,
                        color = CueColors.InkSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            CueTag(text = "离线短码", status = CueStatus.INFO, showDot = false)
        }
    }
}

/**
 * 同伴拍单离线分享弹窗（极简海报预览 + 一键复制短码 + 粘贴导入）。
 */
@Composable
fun ShotListShareDialog(
    activeProject: ProjectEntity?,
    activeSlots: List<ShotSlotEntity>,
    onImportPlan: (SharedShotListPlan) -> Unit,
    onDismiss: () -> Unit
) {
    val clipboard = LocalClipboardManager.current
    val currentPlan = remember(activeProject, activeSlots) {
        if (activeProject != null && activeSlots.isNotEmpty()) {
            ShotListShareCodec.fromProject(activeProject, activeSlots)
        } else {
            null
        }
    }
    val shareCode = remember(currentPlan) {
        currentPlan?.let { ShotListShareCodec.encode(it) }.orEmpty()
    }
    var copyFeedback by remember { mutableStateOf<String?>(null) }
    var importText by remember { mutableStateOf("") }
    val decodedResult = remember(importText) {
        if (importText.isBlank()) null else ShotListShareCodec.decode(importText)
    }

    CueAlertDialog(
        onDismissRequest = onDismiss,
        title = {
            CueDialogTitle(
                title = "同伴拍单离线分享卡",
                subtitle = "零联网短码互传：复制几百字节即可同步标题、意图与全部镜头打卡槽位"
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 500.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(CueDimens.spaceMd)
            ) {
                if (currentPlan != null) {
                    CueSectionHeader(title = "分享当前拍单")
                    // 极简海报式预览卡片
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color(0xFF0F172A))
                            .padding(14.dp)
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "CUELENS SHOT LIST",
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color(0xFF93C5FD)
                                )
                                Text(
                                    text = "${currentPlan.slots.size} 镜 · ${shareCode.length} 字符",
                                    fontSize = 9.sp,
                                    color = Color(0xFFCBD5E1)
                                )
                            }
                            Text(
                                text = currentPlan.title,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color.White,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (currentPlan.userIntent.isNotBlank()) {
                                Text(
                                    text = currentPlan.userIntent,
                                    fontSize = 10.sp,
                                    color = Color(0xFFE2E8F0),
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Canvas(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(6.dp)
                            ) {
                                drawRoundRect(
                                    color = Color(0xFF334155),
                                    topLeft = Offset.Zero,
                                    size = size,
                                    cornerRadius = CornerRadius(6f, 6f)
                                )
                                val count = currentPlan.slots.size.coerceAtLeast(1)
                                val gap = 4f
                                val segW = ((size.width - gap * (count - 1)) / count).coerceAtLeast(4f)
                                for (i in 0 until count) {
                                    drawRoundRect(
                                        color = if (i % 2 == 0) Color(0xFF38BDF8) else Color(0xFF34D399),
                                        topLeft = Offset(i * (segW + gap), 0f),
                                        size = Size(segW, size.height),
                                        cornerRadius = CornerRadius(4f, 4f)
                                    )
                                }
                            }
                            currentPlan.slots.take(6).forEachIndexed { idx, s ->
                                val stLabel = ShotType.fromNameSafe(s.shotType).label
                                Text(
                                    text = "${idx + 1}. ${s.title}（$stLabel）",
                                    fontSize = 10.sp,
                                    color = Color(0xFFF1F5F9),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CuePrimaryButton(
                            text = "复制离线分享码",
                            onClick = {
                                clipboard.setText(AnnotatedString(shareCode))
                                copyFeedback = "已复制（${shareCode.length} 字符），可直接粘贴发给同伴"
                            },
                            modifier = Modifier.weight(1f)
                        )
                    }
                    copyFeedback?.let { msg ->
                        Text(
                            text = msg,
                            fontSize = CueTypography.noteSize,
                            color = CueColors.AccentEmerald
                        )
                    }
                }

                CueSectionHeader(title = "导入同伴拍单")
                CueTextField(
                    value = importText,
                    onValueChange = { importText = it },
                    label = "粘贴 CUELENS-PLAN-1: 开头的短码",
                    singleLine = false,
                    minLines = 2
                )
                decodedResult?.fold(
                    onSuccess = { plan ->
                        StudioCard(
                            modifier = Modifier.fillMaxWidth(),
                            cornerRadius = 12.dp,
                            containerColor = CueColors.SurfaceSubtle,
                            contentPadding = 10.dp
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    text = "识别成功：${plan.title}（${plan.slots.size} 镜）",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = CueColors.InkPrimary
                                )
                                Text(
                                    text = plan.slots.joinToString(" · ") { it.title },
                                    fontSize = 10.sp,
                                    color = CueColors.InkSecondary,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Spacer(Modifier.height(4.dp))
                                CuePrimaryButton(
                                    text = "一键创建协同项目",
                                    onClick = {
                                        onImportPlan(plan)
                                        onDismiss()
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        }
                    },
                    onFailure = { err ->
                        Text(
                            text = err.message ?: "无法识别分享码",
                            fontSize = CueTypography.noteSize,
                            color = CueColors.AccentCoralInk
                        )
                    }
                )
            }
        },
        confirmButton = {
            CueTextAction(text = "关闭", onClick = onDismiss, status = CueStatus.NEUTRAL)
        }
    )
}
