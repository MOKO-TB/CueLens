package com.cuelens.app.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.ShotSlotEntity
import com.cuelens.app.model.ShotType
import com.cuelens.app.ui.theme.CueColors
import com.cuelens.app.ui.theme.CueDimens
import com.cuelens.app.ui.theme.CueStatus
import com.cuelens.app.ui.theme.CueTypography
import com.cuelens.app.ui.components.CueTonalButton
import com.cuelens.app.util.VideoThumbnailBox
import kotlinx.coroutines.delay

/**
 * 拍前动态分镜草图预演（Animatic Storyboard）→ 实拍替换弹窗：
 * 按分镜槽位绘制端侧矢量构图草图，支持连续动态预演节奏；已拍摄槽位自动替换为实拍缩略图。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AnimaticStoryboardDialog(
    projectTitle: String,
    slots: List<ShotSlotEntity>,
    clips: List<ClipEntity>,
    onShootSlot: (ShotSlotEntity) -> Unit,
    onDismiss: () -> Unit,
    /** 任务卡 02：统一引擎的槽位三态（有素材 / 目标已确认 / 已入剪）；为空时退回旧 isCompleted 兼容。 */
    slotStates: List<com.cuelens.app.model.SlotGoalState> = emptyList(),
    /** 任务卡 09：从分镜预演进入「用已拍素材试看 · 还剩 30 秒该拍什么」；为空时不显示入口（旧调用兼容）。 */
    onOpenAnimaticPreview: (() -> Unit)? = null
) {
    var isPlayingAnimatic by remember { mutableStateOf(false) }
    var activeSlotIndex by remember { mutableIntStateOf(0) }

    val clipsBySlotId = remember(clips) {
        clips.filter { it.slotId != null }.associateBy { it.slotId!! }
    }
    val stateBySlotId = remember(slotStates) { slotStates.associateBy { it.slotId } }
    fun isConfirmed(slot: ShotSlotEntity): Boolean = stateBySlotId[slot.id]?.goalConfirmed ?: slot.isCompleted
    fun isCovered(slot: ShotSlotEntity): Boolean = stateBySlotId[slot.id]?.covered ?: slot.isCompleted
    fun isCandidateOnly(slot: ShotSlotEntity): Boolean = stateBySlotId[slot.id]?.candidateOnly ?: false

    LaunchedEffect(isPlayingAnimatic, slots.size) {
        if (!isPlayingAnimatic || slots.isEmpty()) return@LaunchedEffect
        while (isPlayingAnimatic) {
            delay(2100L)
            activeSlotIndex = (activeSlotIndex + 1) % slots.size
        }
    }

    val activeSlot = slots.getOrNull(activeSlotIndex)
    val activeClip = activeSlot?.let { clipsBySlotId[it.id] }
    val completedCount = slots.count { isCovered(it) }
    val confirmedCount = slots.count { isConfirmed(it) }
    val inEditCount = if (slotStates.isNotEmpty()) slotStates.count { it.inEdit } else completedCount

    CueAlertDialog(
        onDismissRequest = onDismiss,
        title = {
            CueDialogTitle(
                title = "动态分镜预演 · $projectTitle",
                subtitle = if (slotStates.isNotEmpty()) {
                    "有素材 $completedCount/${slots.size} 镜 · 目标已确认 $confirmedCount · 已入剪 $inEditCount · 点击任意分镜立即锁拍替换"
                } else {
                    "已完成 $completedCount/${slots.size} 镜 · 点击任意分镜立即锁拍替换"
                },
                icon = Icons.Outlined.Movie,
                iconTint = CueColors.AccentBlue
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (onOpenAnimaticPreview != null) {
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        CueTonalButton(
                            text = "用已拍素材试看 · 还剩 30 秒该拍什么",
                            onClick = onOpenAnimaticPreview,
                            status = CueStatus.INFO,
                            icon = Icons.Outlined.PlayArrow
                        )
                    }
                }
                if (activeSlot != null) {
                    val shotType = ShotType.fromNameSafe(activeSlot.shotType)
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(16f / 9f)
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color(0xFF0F172A))
                            .border(1.dp, CueColors.BorderHairline, RoundedCornerShape(14.dp))
                    ) {
                        if (activeClip != null && activeClip.thumbnailPath.isNotBlank()) {
                            VideoThumbnailBox(
                                thumbnailPath = activeClip.thumbnailPath,
                                modifier = Modifier.fillMaxSize(),
                                cornerRadius = 14.dp
                            )
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(Color(0x55000000))
                            )
                        } else {
                            ShotCompositionSketchCanvas(
                                shotType = shotType,
                                modifier = Modifier.fillMaxSize()
                            )
                        }

                        Box(
                            modifier = Modifier
                                .align(Alignment.TopStart)
                                .padding(8.dp)
                                .clip(RoundedCornerShape(50))
                                .background(if (activeClip != null) CueColors.AccentEmerald else CueColors.AccentBlue)
                                .padding(horizontal = 8.dp, vertical = 3.dp)
                        ) {
                            Text(
                                text = if (activeClip != null) "第${activeSlotIndex + 1}镜 · 已实拍替换" else "第${activeSlotIndex + 1}镜草图 · ${shotType.label}",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color.White
                            )
                        }

                        Column(
                            modifier = Modifier
                                .align(Alignment.BottomStart)
                                .fillMaxWidth()
                                .background(Color(0xB30B0F19))
                                .padding(horizontal = 10.dp, vertical = 6.dp)
                        ) {
                            Text(
                                text = activeSlot.title,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color.White
                            )
                            Text(
                                text = activeSlot.guidance,
                                fontSize = 10.sp,
                                color = Color(0xFFCBD5E1),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Button(
                            onClick = { isPlayingAnimatic = !isPlayingAnimatic },
                            colors = ButtonDefaults.buttonColors(containerColor = CueColors.InkPrimary)
                        ) {
                            Icon(
                                imageVector = if (isPlayingAnimatic) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
                                contentDescription = null,
                                tint = CueColors.OnInkPrimary,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = if (isPlayingAnimatic) "暂停预演" else "播放动态分镜",
                                fontSize = 11.sp,
                                color = CueColors.OnInkPrimary
                            )
                        }
                        if (slots.isNotEmpty()) {
                            LinearProgressIndicator(
                                progress = { (activeSlotIndex + 1f) / slots.size.toFloat() },
                                modifier = Modifier.weight(1f).padding(start = 10.dp).height(5.dp),
                                color = CueColors.AccentBlue,
                                trackColor = CueColors.SurfaceMuted
                            )
                        }
                    }
                }

                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 220.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    itemsIndexed(slots, key = { _, s -> s.id }) { idx, slot ->
                        val linkedClip = clipsBySlotId[slot.id]
                        val shotType = ShotType.fromNameSafe(slot.shotType)
                        val isActive = idx == activeSlotIndex
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (isActive) CueColors.AccentBlueSoft else CueColors.SurfaceSubtle)
                                .border(
                                    width = if (isActive) 1.5.dp else 1.dp,
                                    color = if (isActive) CueColors.AccentBlue else CueColors.BorderHairline,
                                    shape = RoundedCornerShape(12.dp)
                                )
                                .clickable { activeSlotIndex = idx }
                                .padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(width = 66.dp, height = 42.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(Color(0xFF1E293B))
                            ) {
                                if (linkedClip != null && linkedClip.thumbnailPath.isNotBlank()) {
                                    VideoThumbnailBox(
                                        thumbnailPath = linkedClip.thumbnailPath,
                                        modifier = Modifier.fillMaxSize(),
                                        cornerRadius = 8.dp
                                    )
                                } else {
                                    ShotCompositionSketchCanvas(shotType = shotType, modifier = Modifier.fillMaxSize())
                                }
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = "#${idx + 1} ${slot.title}",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = CueColors.InkPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false)
                                    )
                                    if (isConfirmed(slot)) {
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Icon(Icons.Outlined.CheckCircle, contentDescription = "目标已确认", tint = CueColors.AccentEmerald, modifier = Modifier.size(13.dp))
                                    } else if (isCandidateOnly(slot)) {
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Icon(Icons.Outlined.RadioButtonUnchecked, contentDescription = "有素材，待确认候选", tint = CueColors.AccentAmber, modifier = Modifier.size(13.dp))
                                    }
                                }
                                Text(
                                    text = "${shotType.label} · ${slot.guidance}",
                                    fontSize = CueTypography.noteSize,
                                    lineHeight = CueTypography.noteLine,
                                    color = CueColors.InkSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            StudioPill(
                                onClick = { onShootSlot(slot) },
                                containerColor = CueColors.InkPrimary,
                                horizontalPadding = 10.dp,
                                verticalPadding = 0.dp,
                                cornerRadius = CueDimens.radiusMd,
                                minHeight = 36.dp,
                                minTouchTarget = true
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Outlined.Videocam, contentDescription = null, tint = CueColors.OnInkPrimary, modifier = Modifier.size(14.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(
                                        when {
                                            isConfirmed(slot) -> "重拍"
                                            isCandidateOnly(slot) -> "候选 · 去拍"
                                            else -> "去拍"
                                        },
                                        fontSize = CueTypography.noteSize,
                                        lineHeight = CueTypography.noteLine,
                                        color = CueColors.OnInkPrimary,
                                        fontWeight = CueTypography.emphasisWeight
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            CueTextAction(text = "关闭", onClick = onDismiss, status = CueStatus.NEUTRAL)
        }
    )
}

@Composable
private fun ShotCompositionSketchCanvas(
    shotType: ShotType,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val lineColor = Color(0x6694A3B8)
        // 三分法参考线
        drawLine(lineColor, Offset(w / 3f, 0f), Offset(w / 3f, h), strokeWidth = 1f)
        drawLine(lineColor, Offset(w * 2f / 3f, 0f), Offset(w * 2f / 3f, h), strokeWidth = 1f)
        drawLine(lineColor, Offset(0f, h / 3f), Offset(w, h / 3f), strokeWidth = 1f)
        drawLine(lineColor, Offset(0f, h * 2f / 3f), Offset(w, h * 2f / 3f), strokeWidth = 1f)

        val accent = Color(0xFF60A5FA)
        when (shotType) {
            ShotType.WIDE -> {
                val path = Path().apply {
                    moveTo(0f, h * 0.72f)
                    lineTo(w * 0.25f, h * 0.45f)
                    lineTo(w * 0.48f, h * 0.65f)
                    lineTo(w * 0.74f, h * 0.36f)
                    lineTo(w, h * 0.68f)
                }
                drawPath(path, accent, style = Stroke(width = 3f))
                drawCircle(Color(0xFFFBBF24), radius = minOf(w, h) * 0.08f, center = Offset(w * 0.2f, h * 0.24f))
            }

            ShotType.MEDIUM -> {
                drawCircle(accent, radius = minOf(w, h) * 0.12f, center = Offset(w * 0.5f, h * 0.34f), style = Stroke(width = 3f))
                drawRoundRect(
                    color = accent,
                    topLeft = Offset(w * 0.36f, h * 0.48f),
                    size = Size(w * 0.28f, h * 0.40f),
                    style = Stroke(width = 3f)
                )
            }

            ShotType.CLOSE_UP -> {
                val r = minOf(w, h) * 0.26f
                drawCircle(Color(0xFF34D399), radius = r, center = Offset(w * 0.5f, h * 0.5f), style = Stroke(width = 3f))
                drawLine(Color(0xFF34D399), Offset(w * 0.5f - r * 1.3f, h * 0.5f), Offset(w * 0.5f + r * 1.3f, h * 0.5f), strokeWidth = 2f)
                drawLine(Color(0xFF34D399), Offset(w * 0.5f, h * 0.5f - r * 1.3f), Offset(w * 0.5f, h * 0.5f + r * 1.3f), strokeWidth = 2f)
            }

            ShotType.INTERACTION -> {
                drawCircle(accent, radius = minOf(w, h) * 0.10f, center = Offset(w * 0.35f, h * 0.38f), style = Stroke(width = 3f))
                drawCircle(Color(0xFFF472B6), radius = minOf(w, h) * 0.10f, center = Offset(w * 0.65f, h * 0.38f), style = Stroke(width = 3f))
                drawLine(Color.White.copy(alpha = 0.7f), Offset(w * 0.42f, h * 0.55f), Offset(w * 0.58f, h * 0.55f), strokeWidth = 2.5f)
            }

            ShotType.TRANSITION -> {
                val arrow = Path().apply {
                    moveTo(w * 0.22f, h * 0.5f)
                    lineTo(w * 0.78f, h * 0.5f)
                    moveTo(w * 0.65f, h * 0.36f)
                    lineTo(w * 0.78f, h * 0.5f)
                    lineTo(w * 0.65f, h * 0.64f)
                }
                drawPath(arrow, Color(0xFFFBBF24), style = Stroke(width = 4f))
            }

            ShotType.TALKING -> {
                drawCircle(accent, radius = minOf(w, h) * 0.11f, center = Offset(w * 0.34f, h * 0.42f), style = Stroke(width = 3f))
                for (i in 0..4) {
                    val bx = w * 0.56f + i * (w * 0.06f)
                    val bh = if (i % 2 == 0) h * 0.28f else h * 0.16f
                    drawLine(Color(0xFF34D399), Offset(bx, h * 0.5f - bh / 2f), Offset(bx, h * 0.5f + bh / 2f), strokeWidth = 3f)
                }
            }
        }
    }
}
