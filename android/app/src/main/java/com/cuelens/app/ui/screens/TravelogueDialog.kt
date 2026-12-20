package com.cuelens.app.ui.screens

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesomeMosaic
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.cuelens.app.cloud.PhotoMotionClipRenderer
import com.cuelens.app.cloud.RouteInterstitialRenderer
import com.cuelens.app.data.ClipEntity
import com.cuelens.app.travelogue.TravelogueEngineInfo
import com.cuelens.app.travelogue.TraveloguePlan
import com.cuelens.app.travelogue.TravelogueTheme
import com.cuelens.app.ui.components.CueAlertDialog
import com.cuelens.app.ui.components.CueChoiceChips
import com.cuelens.app.ui.components.CueDialogTitle
import com.cuelens.app.ui.components.CuePrimaryButton
import com.cuelens.app.ui.components.CueSecondaryButton
import com.cuelens.app.ui.components.CueStatusBanner
import com.cuelens.app.ui.components.CueSwitchRow
import com.cuelens.app.ui.components.CueTag
import com.cuelens.app.ui.components.CueTextAction
import com.cuelens.app.ui.components.CueTextField
import com.cuelens.app.ui.components.StudioCard
import com.cuelens.app.ui.theme.CueColors
import com.cuelens.app.ui.theme.CueDimens
import com.cuelens.app.ui.theme.CueStatus
import com.cuelens.app.ui.theme.CueTypography
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 实景 × 手账定格 / 动态路线过场弹窗：
 * - 3 套手账主题（漫画游记 / 水彩手账 / 胶片拍立得）；
 * - 自动从章节 / 已核对地点事实 / 真实口述提取站点，支持手动修改标题；
 * - 实时静帧预览（复用 RouteInterstitialRenderer.renderStopFrameBitmap）；
 * - 一键生成 2.5s 动态 MP4 过场并按章节边界插入时间线，或移除已有过场。
 */
@Composable
fun TravelogueDialog(
    clips: List<ClipEntity>,
    existingInterstitialCount: Int,
    progressText: String?,
    resultMessage: String?,
    buildPlan: (theme: TravelogueTheme, showRouteLine: Boolean, includeQuoteStamp: Boolean) -> TraveloguePlan,
    onGenerateAndInsert: (TraveloguePlan) -> Unit,
    onRemoveExisting: () -> Unit,
    onDismissMessage: () -> Unit,
    onDismiss: () -> Unit
) {
    var selectedTheme by remember { mutableStateOf(TravelogueTheme.WATERCOLOR_JOURNAL) }
    var showRouteLine by remember { mutableStateOf(true) }
    var includeQuoteStamp by remember { mutableStateOf(true) }
    var previewStopIdx by remember { mutableIntStateOf(0) }

    val basePlan = remember(selectedTheme, showRouteLine, includeQuoteStamp, clips) {
        buildPlan(selectedTheme, showRouteLine, includeQuoteStamp)
    }
    val editableTitles = remember(basePlan.stops) {
        mutableStateListOf<String>().apply {
            addAll(basePlan.stops.map { it.displayTitle })
        }
    }
    val editedPlan = basePlan.copy(
        stops = basePlan.stops.mapIndexed { idx, stop ->
            stop.copy(customEditableTitle = editableTitles.getOrElse(idx) { stop.displayTitle })
        }
    )

    var previewBitmap by remember { mutableStateOf<Bitmap?>(null) }
    val safeStopIdx = previewStopIdx.coerceIn(0, (editedPlan.stops.size - 1).coerceAtLeast(0))

    LaunchedEffect(
        editedPlan.theme,
        editedPlan.showRouteLine,
        editedPlan.includeQuoteStamp,
        safeStopIdx,
        editableTitles.toList()
    ) {
        val stop = editedPlan.stops.getOrNull(safeStopIdx)
        val bmp = withContext(Dispatchers.Default) {
            val srcClip = stop?.let { s -> clips.firstOrNull { it.id == s.sourceClipId } }
            val backdrop = srcClip?.let { PhotoMotionClipRenderer.extractFrameAtMs(it.filePath, stop.sourceFrameTimeMs) }
            val rendered = RouteInterstitialRenderer.renderStopFrameBitmap(
                backdrop = backdrop,
                plan = editedPlan,
                stopIndex = safeStopIdx,
                progress = 1.0f,
                width = 960,
                height = 540
            )
            backdrop?.let { if (!it.isRecycled) it.recycle() }
            rendered
        }
        val old = previewBitmap
        previewBitmap = bmp
        if (old != null && old !== bmp && !old.isRecycled) old.recycle()
    }

    DisposableEffect(Unit) {
        onDispose {
            previewBitmap?.let { if (!it.isRecycled) it.recycle() }
        }
    }

    val isGenerating = !progressText.isNullOrBlank()

    CueAlertDialog(
        onDismissRequest = { if (!isGenerating) onDismiss() },
        title = { CueDialogTitle(title = "手账路线过场（动画游记）") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                CueStatusBanner(
                    status = CueStatus.INFO,
                    message = TravelogueEngineInfo.SHORT_NOTE
                )

                if (!resultMessage.isNullOrBlank()) {
                    CueStatusBanner(
                        status = CueStatus.SUCCESS,
                        message = resultMessage
                    )
                    CueTextAction(
                        text = "知道了",
                        onClick = onDismissMessage,
                        status = CueStatus.NEUTRAL
                    )
                }

                if (!progressText.isNullOrBlank()) {
                    CueStatusBanner(
                        status = CueStatus.WARNING,
                        message = progressText
                    )
                }

                previewBitmap?.let { bmp ->
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = "手账路线过场预览",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(16f / 9f)
                            .clip(RoundedCornerShape(CueDimens.radiusMd))
                    )
                }

                if (editedPlan.stops.size > 1) {
                    CueChoiceChips(
                        options = editedPlan.stops.indices.toList(),
                        selected = safeStopIdx,
                        onSelect = { previewStopIdx = it },
                        label = { "第 ${it + 1} 站" },
                        columns = 4,
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                Text(
                    text = "视觉主题",
                    fontSize = CueTypography.noteSize,
                    color = CueColors.InkSecondary
                )
                CueChoiceChips(
                    options = TravelogueTheme.entries,
                    selected = selectedTheme,
                    onSelect = { selectedTheme = it },
                    label = { it.displayName },
                    columns = 3,
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    text = selectedTheme.description,
                    fontSize = CueTypography.noteSize,
                    lineHeight = CueTypography.noteLine,
                    color = CueColors.InkSecondary
                )

                CueSwitchRow(
                    title = "绘制动态虚线足迹",
                    subtitle = "连接上一站与当前站，带图钉弹入动画",
                    checked = showRouteLine,
                    onCheckedChange = { showRouteLine = it }
                )
                CueSwitchRow(
                    title = "叠加真实口述金句印章",
                    subtitle = "仅引用对应片段的真实口述，无口述留空",
                    checked = includeQuoteStamp,
                    onCheckedChange = { includeQuoteStamp = it }
                )

                Text(
                    text = editedPlan.summaryNote,
                    fontSize = CueTypography.noteSize,
                    lineHeight = CueTypography.noteLine,
                    color = CueColors.InkSecondary
                )

                editedPlan.stops.forEachIndexed { idx, stop ->
                    StudioCard(
                        modifier = Modifier.fillMaxWidth(),
                        cornerRadius = CueDimens.radiusMd,
                        containerColor = CueColors.SurfaceMuted,
                        contentPadding = 10.dp
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "站点 ${idx + 1} · ${stop.chapterTitle}",
                                    fontSize = CueTypography.bodySize,
                                    fontWeight = CueTypography.titleWeight,
                                    color = CueColors.InkPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier
                                        .weight(1f)
                                        .padding(end = 8.dp)
                                )
                                CueTag(
                                    text = if (stop.verifiedFactUsed) "已核对地点" else "章节/备注",
                                    status = if (stop.verifiedFactUsed) CueStatus.SUCCESS else CueStatus.NEUTRAL
                                )
                            }
                            CueTextField(
                                value = editableTitles.getOrElse(idx) { stop.displayTitle },
                                onValueChange = { if (idx < editableTitles.size) editableTitles[idx] = it.take(18) },
                                label = "站点标题（≤ 18 字）",
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            if (stop.quoteSnippet.isNotBlank()) {
                                Text(
                                    text = "真实口述：“${stop.quoteSnippet}”",
                                    fontSize = CueTypography.noteSize,
                                    color = CueColors.InkSecondary
                                )
                            }
                        }
                    }
                }

                if (existingInterstitialCount > 0) {
                    CueSecondaryButton(
                        text = "移除已有手账过场（$existingInterstitialCount 段）",
                        onClick = onRemoveExisting,
                        enabled = !isGenerating,
                        icon = Icons.Outlined.DeleteOutline,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        },
        confirmButton = {
            CuePrimaryButton(
                text = if (isGenerating) "渲染中…" else "生成并插入时间线（${editedPlan.stops.size} 站）",
                onClick = { onGenerateAndInsert(editedPlan) },
                enabled = !isGenerating && editedPlan.stops.isNotEmpty(),
                icon = Icons.Outlined.AutoAwesomeMosaic
            )
        },
        dismissButton = {
            CueTextAction(
                text = "关闭",
                onClick = onDismiss,
                enabled = !isGenerating,
                status = CueStatus.NEUTRAL
            )
        }
    )
}
