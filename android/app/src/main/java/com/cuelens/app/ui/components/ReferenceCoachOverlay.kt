package com.cuelens.app.ui.components

import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Draw
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cuelens.app.model.ColorLutPreset
import com.cuelens.app.refcoach.ReferenceAlignmentResult
import com.cuelens.app.refcoach.ReferenceCoachAndroid
import com.cuelens.app.refcoach.ReferenceShotBlueprint
import com.cuelens.app.ui.theme.CueColors
import com.cuelens.app.ui.theme.CueDimens
import com.cuelens.app.ui.theme.CueStatus
import com.cuelens.app.ui.theme.CueTypography
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 参考大片 / 手绘草图 → 取景线稿 + 仿色推荐配置弹窗。
 */
@Composable
fun ReferenceCoachDialog(
    currentBlueprint: ReferenceShotBlueprint?,
    onApplyBlueprint: (ReferenceShotBlueprint, Bitmap) -> Unit,
    onApplyLut: (ColorLutPreset) -> Unit,
    onClearBlueprint: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var modeSketch by remember { mutableStateOf(false) }
    var previewBlueprint by remember { mutableStateOf(currentBlueprint) }
    var previewOverlay by remember(currentBlueprint) {
        mutableStateOf(currentBlueprint?.let { ReferenceCoachAndroid.renderEdgeOverlayBitmap(it) })
    }
    var statusText by remember { mutableStateOf<String?>(null) }

    val strokes = remember { mutableStateListOf<List<Pair<Float, Float>>>() }
    val activeStroke = remember { mutableStateListOf<Pair<Float, Float>>() }

    val picker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri: Uri? ->
        if (uri != null) {
            statusText = "正在端侧提取构图线稿与色板…"
            scope.launch {
                val bp = withContext(Dispatchers.Default) {
                    ReferenceCoachAndroid.loadBlueprintFromUri(context, uri)
                }
                if (bp != null) {
                    val bmp = withContext(Dispatchers.Default) {
                        ReferenceCoachAndroid.renderEdgeOverlayBitmap(bp)
                    }
                    previewBlueprint = bp
                    previewOverlay = bmp
                    statusText = "已生成参考线稿（${bp.estimatedShotType.label} · 推荐 ${bp.colorProfile.matchedLut.displayName}）"
                } else {
                    statusText = "解析图片失败，请换一张清晰照片重试"
                }
            }
        }
    }

    CueAlertDialog(
        onDismissRequest = onDismiss,
        title = { CueDialogTitle(title = "参考大片 / 草图取景教练") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "纯端侧 CV 提取 3×3 Sobel 构图线稿与色彩统计（非生成式模型），直接投射进取景器并推荐仿色 LUT。",
                    fontSize = CueTypography.noteSize,
                    lineHeight = CueTypography.noteLine,
                    color = CueColors.InkSecondary
                )

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    StudioPill(
                        onClick = {
                            modeSketch = false
                            picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                        },
                        modifier = Modifier.weight(1f),
                        containerColor = if (!modeSketch) CueColors.InkPrimary else CueColors.SurfaceMuted,
                        borderColor = if (!modeSketch) null else CueColors.BorderHairline,
                        minHeight = CueDimens.buttonHeightCompact,
                        minTouchTarget = true
                    ) {
                        Icon(
                            Icons.Outlined.PhotoLibrary,
                            contentDescription = null,
                            tint = if (!modeSketch) CueColors.OnInkPrimary else CueColors.InkPrimary,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            "导入参考图",
                            fontSize = CueTypography.captionSize,
                            color = if (!modeSketch) CueColors.OnInkPrimary else CueColors.InkPrimary,
                            fontWeight = CueTypography.emphasisWeight
                        )
                    }
                    StudioPill(
                        onClick = { modeSketch = true },
                        modifier = Modifier.weight(1f),
                        containerColor = if (modeSketch) CueColors.InkPrimary else CueColors.SurfaceMuted,
                        borderColor = if (modeSketch) null else CueColors.BorderHairline,
                        minHeight = CueDimens.buttonHeightCompact,
                        minTouchTarget = true
                    ) {
                        Icon(
                            Icons.Outlined.Draw,
                            contentDescription = null,
                            tint = if (modeSketch) CueColors.OnInkPrimary else CueColors.InkPrimary,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            "手绘草图",
                            fontSize = CueTypography.captionSize,
                            color = if (modeSketch) CueColors.OnInkPrimary else CueColors.InkPrimary,
                            fontWeight = CueTypography.emphasisWeight
                        )
                    }
                }

                if (modeSketch) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(3f / 4f)
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color(0xFF0F172A))
                            .border(1.dp, CueColors.BorderHairline, RoundedCornerShape(12.dp))
                            .pointerInput(Unit) {
                                detectDragGestures(
                                    onDragStart = { offset ->
                                        activeStroke.clear()
                                        activeStroke.add(
                                            (offset.x / size.width).coerceIn(0f, 1f) to
                                                (offset.y / size.height).coerceIn(0f, 1f)
                                        )
                                    },
                                    onDrag = { change, _ ->
                                        change.consume()
                                        activeStroke.add(
                                            (change.position.x / size.width).coerceIn(0f, 1f) to
                                                (change.position.y / size.height).coerceIn(0f, 1f)
                                        )
                                    },
                                    onDragEnd = {
                                        if (activeStroke.size >= 2) {
                                            strokes.add(activeStroke.toList())
                                        }
                                        activeStroke.clear()
                                    },
                                    onDragCancel = { activeStroke.clear() }
                                )
                            }
                    ) {
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            // 辅助三分线
                            val w = size.width
                            val h = size.height
                            val gridColor = Color(0x33FFFFFF)
                            drawLine(gridColor, Offset(w / 3f, 0f), Offset(w / 3f, h), 1f)
                            drawLine(gridColor, Offset(2f * w / 3f, 0f), Offset(2f * w / 3f, h), 1f)
                            drawLine(gridColor, Offset(0f, h / 3f), Offset(w, h / 3f), 1f)
                            drawLine(gridColor, Offset(0f, 2f * h / 3f), Offset(w, 2f * h / 3f), 1f)

                            fun drawStroke(pts: List<Pair<Float, Float>>) {
                                if (pts.size < 2) return
                                val p = Path()
                                p.moveTo(pts.first().first * w, pts.first().second * h)
                                for (i in 1 until pts.size) {
                                    p.lineTo(pts[i].first * w, pts[i].second * h)
                                }
                                drawPath(
                                    path = p,
                                    color = Color(0xFF38BDF8),
                                    style = Stroke(width = 6f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                                )
                            }
                            strokes.forEach { drawStroke(it) }
                            drawStroke(activeStroke)
                        }
                        if (strokes.isEmpty() && activeStroke.isEmpty()) {
                            Text(
                                "在此画出主体轮廓 / 地平线",
                                fontSize = 12.sp,
                                color = Color(0x88FFFFFF),
                                modifier = Modifier.align(Alignment.Center)
                            )
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CueSecondaryButton(
                            text = "撤销",
                            onClick = { if (strokes.isNotEmpty()) strokes.removeAt(strokes.lastIndex) },
                            modifier = Modifier.weight(1f)
                        )
                        CueSecondaryButton(
                            text = "清空",
                            onClick = { strokes.clear() },
                            modifier = Modifier.weight(1f)
                        )
                        CuePrimaryButton(
                            text = "生成线稿",
                            onClick = {
                                if (strokes.isNotEmpty()) {
                                    val bp = ReferenceCoachAndroid.buildBlueprintFromSketch(strokes.toList())
                                    val bmp = ReferenceCoachAndroid.renderEdgeOverlayBitmap(bp)
                                    previewBlueprint = bp
                                    previewOverlay = bmp
                                    modeSketch = false
                                    statusText = "草图已转换为取景线稿（${bp.thirdsAnchorLabel} · ${bp.estimatedShotType.label}）"
                                }
                            },
                            enabled = strokes.isNotEmpty(),
                            modifier = Modifier.weight(1.2f)
                        )
                    }
                }

                previewBlueprint?.let { bp ->
                    StudioCard(
                        modifier = Modifier.fillMaxWidth(),
                        containerColor = CueColors.SurfaceMuted,
                        contentPadding = 10.dp
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            previewOverlay?.let { bmp ->
                                Image(
                                    bitmap = bmp.asImageBitmap(),
                                    contentDescription = "参考线稿预览",
                                    contentScale = ContentScale.Fit,
                                    modifier = Modifier
                                        .size(72.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(Color(0xFF0F172A))
                                )
                            }
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    "${bp.sourceKind.label} · ${bp.estimatedShotType.label}",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = CueColors.InkPrimary
                                )
                                Text(
                                    "重心：${bp.thirdsAnchorLabel}",
                                    fontSize = 11.sp,
                                    color = CueColors.InkSecondary
                                )
                                Text(
                                    "推荐仿色：${bp.colorProfile.matchedLut.displayName} · ${bp.colorProfile.evHint}",
                                    fontSize = 11.sp,
                                    color = CueColors.AccentBlue,
                                    maxLines = 2
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    bp.colorProfile.paletteArgb.forEach { argb ->
                                        Box(
                                            modifier = Modifier
                                                .size(16.dp)
                                                .clip(CircleShape)
                                                .background(Color(argb))
                                                .border(1.dp, Color(0x44FFFFFF), CircleShape)
                                        )
                                    }
                                }
                            }
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            CueSecondaryButton(
                                text = "套用仿色 ${bp.colorProfile.matchedLut.displayName}",
                                onClick = {
                                    onApplyLut(bp.colorProfile.matchedLut)
                                    statusText = "已将「${bp.colorProfile.matchedLut.displayName}」套用到本项目"
                                },
                                modifier = Modifier.weight(1f)
                            )
                            CueTextAction(
                                text = "移除",
                                onClick = {
                                    previewBlueprint = null
                                    previewOverlay = null
                                    onClearBlueprint()
                                },
                                status = CueStatus.NEUTRAL
                            )
                        }
                    }
                }

                statusText?.let {
                    Text(it, fontSize = 11.sp, color = CueColors.AccentEmerald)
                }
            }
        },
        confirmButton = {
            val bp = previewBlueprint
            val bmp = previewOverlay
            CuePrimaryButton(
                text = "启用参考线稿",
                onClick = {
                    if (bp != null && bmp != null) {
                        onApplyBlueprint(bp, bmp)
                    }
                    onDismiss()
                },
                enabled = bp != null && bmp != null
            )
        },
        dismissButton = {
            CueTextAction(text = "关闭", onClick = onDismiss, status = CueStatus.NEUTRAL)
        }
    )
}

/**
 * 取景器上的参考大片线稿叠加层 + 贴合度 HUD。
 */
@Composable
fun ReferenceCoachViewfinderOverlay(
    blueprint: ReferenceShotBlueprint,
    overlayBitmap: Bitmap,
    alignment: ReferenceAlignmentResult,
    opacity: Float,
    onOpacityChange: (Float) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    showControls: Boolean = true
) {
    Box(modifier = modifier.fillMaxSize()) {
        Image(
            bitmap = overlayBitmap.asImageBitmap(),
            contentDescription = "参考构图线稿",
            contentScale = ContentScale.Crop,
            alpha = opacity.coerceIn(0.15f, 0.90f),
            modifier = Modifier.fillMaxSize()
        )
        Canvas(modifier = Modifier.fillMaxSize()) {
            val cx = blueprint.centroidX * size.width
            val cy = blueprint.centroidY * size.height
            val ringColor = if (alignment.isAligned) Color(0xFF10B981) else Color(0xFF38BDF8)
            drawCircle(
                color = ringColor.copy(alpha = 0.85f),
                radius = 18.dp.toPx(),
                center = Offset(cx, cy),
                style = Stroke(width = 2.dp.toPx())
            )
            drawCircle(
                color = ringColor,
                radius = 3.dp.toPx(),
                center = Offset(cx, cy)
            )
        }
        if (showControls) {
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 148.dp, start = 16.dp, end = 16.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color(0xCC0E1116))
                    .border(
                        1.dp,
                        if (alignment.isAligned) Color(0xAA10B981) else Color(0x8838BDF8),
                        RoundedCornerShape(12.dp)
                    )
                    .padding(horizontal = 10.dp, vertical = 6.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "参考贴合 ${alignment.matchScore}%",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (alignment.isAligned) Color(0xFF34D399) else Color(0xFF38BDF8)
                    )
                    Text(
                        text = alignment.guidanceText,
                        fontSize = 11.sp,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Icon(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = "关闭参考线稿",
                        tint = Color(0xCCFFFFFF),
                        modifier = Modifier
                            .size(16.dp)
                            .clickable { onClose() }
                    )
                }
                Slider(
                    value = opacity,
                    onValueChange = onOpacityChange,
                    valueRange = 0.2f..0.85f,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(22.dp)
                )
            }
        }
    }
}
