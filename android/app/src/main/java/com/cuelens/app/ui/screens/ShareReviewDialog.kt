package com.cuelens.app.ui.screens

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.HealthAndSafety
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.cuelens.app.model.CoverCandidate
import com.cuelens.app.share.ReviewTemplate
import com.cuelens.app.share.ShareReviewInput
import com.cuelens.app.share.ShareReviewLogic
import com.cuelens.app.share.ShareReviewRenderer
import com.cuelens.app.ui.components.CueChoiceChips
import com.cuelens.app.ui.components.CuePrimaryButton
import com.cuelens.app.ui.components.CueSecondaryButton
import com.cuelens.app.ui.components.CueStatusBanner
import com.cuelens.app.ui.components.CueTag
import com.cuelens.app.ui.components.CueTextField
import com.cuelens.app.ui.components.StudioCard
import com.cuelens.app.ui.components.StudioPill
import com.cuelens.app.ui.theme.CueColors
import com.cuelens.app.ui.theme.CueDimens
import com.cuelens.app.ui.theme.CueStatus
import com.cuelens.app.ui.theme.CueTypography
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.TimeZone

private const val REVIEW_PREVIEW_WIDTH = 540
private const val REVIEW_TITLE_MAX_CHARS = 36

/**
 * 「分享回顾长图」全屏弹窗：
 * - 预览端侧 Canvas 渲染的 1080×1920 竖版长图（预览以 540×960 渲染降低内存占用，保存 / 分享时再按 1080×1920 全尺寸渲染）；
 * - 可编辑标题、切换三套模板样式、点选封面候选帧；内容由 [ShareReviewLogic] 从真实字段即时构建；
 * - 保存到系统相册复用 `GalleryMediaPublisher`（Pictures/CueLens）；分享写出缓存 JPEG 后经现有 FileProvider 分享；
 * - 无 Key 可用；演示数据在长图封面与页脚均显著标注。
 */
@Composable
fun ShareReviewDialog(
    baseInput: ShareReviewInput,
    coverCandidates: List<CoverCandidate>,
    isLoadingCovers: Boolean,
    savedMessage: String?,
    onSaveBitmap: (Bitmap, String) -> Unit,
    onShareFile: (String, String) -> Intent?,
    onOpenPrePublishCheck: () -> Unit = {},
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var titleDraft by remember(baseInput.projectTitle) { mutableStateOf(baseInput.projectTitle) }
    var template by remember { mutableStateOf(ReviewTemplate.MAGAZINE) }
    var coverIdx by remember(coverCandidates) { mutableIntStateOf(0) }
    var preview by remember { mutableStateOf<Bitmap?>(null) }
    var isRendering by remember { mutableStateOf(true) }
    var renderFailed by remember { mutableStateOf(false) }
    var busyAction by remember { mutableStateOf<String?>(null) }
    var localTip by remember { mutableStateOf<String?>(null) }
    val timeZone = remember { TimeZone.getDefault() }

    val selectedCover = coverCandidates.getOrNull(coverIdx.coerceIn(0, (coverCandidates.size - 1).coerceAtLeast(0)))
    val coverPath = selectedCover?.filePath
    val plan = remember(baseInput, titleDraft, template, coverPath, timeZone) {
        ShareReviewLogic.buildPlan(
            input = baseInput,
            template = template,
            timeZone = timeZone,
            titleOverride = titleDraft
        )
    }

    // 标题 / 模板 / 封面变化时重新渲染轻量预览（120ms 合并连续输入；旧位图交由 GC 回收，避免渲染中的位图被提前 recycle）
    LaunchedEffect(plan, coverPath) {
        isRendering = true
        renderFailed = false
        localTip = null
        delay(120)
        val rendered = withContext(Dispatchers.Default) {
            ShareReviewRenderer.render(plan, coverPath, width = REVIEW_PREVIEW_WIDTH)
        }
        if (rendered != null) {
            preview = rendered
            renderFailed = false
        } else {
            renderFailed = true
        }
        isRendering = false
    }

    fun renderFullAndRun(action: String, block: suspend (Bitmap) -> Unit) {
        if (busyAction != null) return
        busyAction = action
        localTip = null
        scope.launch {
            val full = withContext(Dispatchers.Default) {
                ShareReviewRenderer.render(plan, coverPath, width = ShareReviewLogic.BASE_WIDTH)
            }
            if (full == null) {
                localTip = "长图渲染失败（可能内存不足），请关闭其他应用后重试"
                busyAction = null
                return@launch
            }
            try {
                block(full)
            } finally {
                busyAction = null
            }
        }
    }

    fun saveToGallery() {
        renderFullAndRun("save") { full ->
            onSaveBitmap(full, ShareReviewLogic.buildGalleryImageNamePrefix(titleDraft, template))
        }
    }

    fun shareImage() {
        renderFullAndRun("share") { full ->
            val shareFile = withContext(Dispatchers.IO) {
                runCatching {
                    val dir = File(context.cacheDir, "share_review").apply { if (!exists()) mkdirs() }
                    // 仅保留本次分享文件，避免缓存目录随多次分享持续增长
                    dir.listFiles()?.forEach { old -> runCatching { old.delete() } }
                    val file = File(
                        dir,
                        ShareReviewLogic.buildShareCacheFileName(
                            projectTitle = titleDraft,
                            template = template,
                            timestampMs = System.currentTimeMillis()
                        )
                    )
                    FileOutputStream(file).use { out ->
                        full.compress(Bitmap.CompressFormat.JPEG, 95, out)
                    }
                    file
                }.getOrNull()
            }
            runCatching { if (!full.isRecycled) full.recycle() }
            if (shareFile == null || shareFile.length() == 0L) {
                localTip = "生成分享图片失败，请重试"
                return@renderFullAndRun
            }
            val intent = onShareFile(shareFile.absolutePath, "image/jpeg")
            if (intent == null) {
                localTip = "生成分享图片失败，请重试"
            } else {
                runCatching {
                    context.startActivity(Intent.createChooser(intent, "分享 CueLens 分享回顾长图"))
                }.onFailure { localTip = "未找到可用的分享应用" }
            }
        }
    }

    Dialog(
        onDismissRequest = { if (busyAction == null) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        Surface(modifier = Modifier.fillMaxSize(), color = CueColors.BgCanvas) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "分享回顾长图",
                            fontSize = CueTypography.pageTitleSize,
                            lineHeight = CueTypography.pageTitleLine,
                            fontWeight = CueTypography.titleWeight,
                            color = CueColors.InkPrimary
                        )
                        Text(
                            text = "1080×1920 竖版 · 端侧 Canvas 渲染 · 无 Key 可用 · 仅引用真实文本与已核对事实",
                            fontSize = CueTypography.noteSize,
                            lineHeight = CueTypography.noteLine,
                            color = CueColors.InkSecondary
                        )
                    }
                    StudioPill(
                        onClick = { if (busyAction == null) onDismiss() },
                        containerColor = CueColors.SurfaceMuted,
                        horizontalPadding = 10.dp,
                        verticalPadding = 8.dp,
                        cornerRadius = 10.dp,
                        minTouchTarget = true
                    ) {
                        Icon(
                            Icons.Outlined.Close,
                            contentDescription = "关闭",
                            tint = CueColors.InkPrimary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 18.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    // 1) 长图预览
                    StudioCard(cornerRadius = CueDimens.radiusXl, contentPadding = 12.dp) {
                        BoxWithConstraints(
                            modifier = Modifier.fillMaxWidth(),
                            contentAlignment = Alignment.Center
                        ) {
                            val previewWidth = minOf(maxWidth * 0.66f, 300.dp)
                            Box(
                                modifier = Modifier
                                    .width(previewWidth)
                                    .aspectRatio(9f / 16f)
                                    .clip(RoundedCornerShape(CueDimens.radiusLg))
                                    .border(
                                        CueDimens.strokeHairline,
                                        CueColors.BorderHairline,
                                        RoundedCornerShape(CueDimens.radiusLg)
                                    )
                                    .background(CueColors.SurfaceMuted),
                                contentAlignment = Alignment.Center
                            ) {
                                val bmp = preview
                                if (bmp != null && !bmp.isRecycled) {
                                    Image(
                                        bitmap = bmp.asImageBitmap(),
                                        contentDescription = "分享回顾长图预览",
                                        contentScale = ContentScale.Fit,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                }
                                if (isRendering || bmp == null) {
                                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                        if (!renderFailed) {
                                            CircularProgressIndicator(
                                                modifier = Modifier.size(22.dp),
                                                strokeWidth = 2.dp,
                                                color = CueColors.AccentBlue
                                            )
                                            Spacer(modifier = Modifier.height(8.dp))
                                        }
                                        Text(
                                            text = if (renderFailed) "长图渲染失败，请尝试更换模板或关闭其他应用" else "正在端侧渲染长图…",
                                            fontSize = CueTypography.noteSize,
                                            lineHeight = CueTypography.noteLine,
                                            color = CueColors.InkSecondary
                                        )
                                    }
                                }
                            }
                        }
                        if (plan.isDemoData) {
                            Spacer(modifier = Modifier.height(10.dp))
                            CueTag(text = "演示数据：长图封面与页脚均含显著演示标注，非真实拍摄", status = CueStatus.DEMO)
                        }
                        if (plan.truncated) {
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = "部分长文本已按版面预算自动截断（标题最多 2 行、章节 5 章、金句 3 条、已核对事实 4 项），完整内容请以成片与工程为准。",
                                fontSize = CueTypography.noteSize,
                                lineHeight = CueTypography.noteLine,
                                color = CueColors.InkSecondary
                            )
                        }
                    }

                    // 2) 模板样式
                    StudioCard(modifier = Modifier.fillMaxWidth(), cornerRadius = CueDimens.radiusLg, contentPadding = 12.dp) {
                        Text(
                            text = "模板样式（切换即时预览）",
                            fontSize = CueTypography.bodySize,
                            lineHeight = CueTypography.bodyLine,
                            fontWeight = CueTypography.emphasisWeight,
                            color = CueColors.InkPrimary
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        CueChoiceChips(
                            options = ReviewTemplate.entries,
                            selected = template,
                            onSelect = { template = it },
                            label = { it.displayName }
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "当前模板：${template.displayName} · ${template.summary}",
                            fontSize = CueTypography.noteSize,
                            lineHeight = CueTypography.noteLine,
                            color = CueColors.InkSecondary
                        )
                    }

                    // 3) 标题与封面
                    StudioCard(modifier = Modifier.fillMaxWidth(), cornerRadius = CueDimens.radiusLg, contentPadding = 12.dp) {
                        Text(
                            text = "编辑标题与选择封面帧",
                            fontSize = CueTypography.bodySize,
                            lineHeight = CueTypography.bodyLine,
                            fontWeight = CueTypography.emphasisWeight,
                            color = CueColors.InkPrimary
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        CueTextField(
                            value = titleDraft,
                            onValueChange = { titleDraft = it.take(REVIEW_TITLE_MAX_CHARS) },
                            label = "长图标题（最多 $REVIEW_TITLE_MAX_CHARS 字，超长自动省略）",
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        if (coverCandidates.isEmpty()) {
                            Text(
                                text = if (isLoadingCovers) "正在端侧抽帧优选封面候选…" else "暂无候选封面帧，将使用品牌渐变占位封面",
                                fontSize = CueTypography.noteSize,
                                lineHeight = CueTypography.noteLine,
                                color = CueColors.InkSecondary
                            )
                        } else {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                coverCandidates.forEachIndexed { idx, cand ->
                                    val thumb = remember(cand.filePath) { decodeCandidateThumb(cand.filePath) }
                                    val sel = idx == coverIdx
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .aspectRatio(16f / 9f)
                                            .clip(RoundedCornerShape(CueDimens.radiusMd))
                                            .border(
                                                width = if (sel) CueDimens.strokeSelection else CueDimens.strokeHairline,
                                                color = if (sel) CueColors.InkPrimary else CueColors.BorderHairline,
                                                shape = RoundedCornerShape(CueDimens.radiusMd)
                                            )
                                            .clickable { coverIdx = idx }
                                    ) {
                                        if (thumb != null) {
                                            Image(
                                                bitmap = thumb.asImageBitmap(),
                                                contentDescription = "长图封面候选 ${idx + 1}",
                                                contentScale = ContentScale.Crop,
                                                modifier = Modifier.fillMaxSize()
                                            )
                                        }
                                        Box(
                                            modifier = Modifier
                                                .align(Alignment.BottomEnd)
                                                .padding(4.dp)
                                                .clip(RoundedCornerShape(6.dp))
                                                .background(Color(0xBB111318))
                                                .padding(horizontal = 5.dp, vertical = 1.dp)
                                        ) {
                                            Text(
                                                text = if (sel) "已选 · 美学${cand.score}" else "美学${cand.score}",
                                                fontSize = CueTypography.tagSize,
                                                lineHeight = CueTypography.tagLine,
                                                color = Color.White,
                                                fontWeight = FontWeight.Bold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }
                            }
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "复用端侧封面候选（同一封面帧也用于发布文案包）；点击缩略图切换。",
                                fontSize = CueTypography.noteSize,
                                lineHeight = CueTypography.noteLine,
                                color = CueColors.InkSecondary
                            )
                        }
                    }

                    // 4) 保存 / 分享
                    savedMessage?.let { msg ->
                        CueStatusBanner(
                            message = msg,
                            status = if (msg.contains("失败")) CueStatus.ERROR else CueStatus.SUCCESS
                        )
                    }
                    localTip?.let { tip ->
                        CueStatusBanner(message = tip, status = CueStatus.WARNING)
                    }
                    // 发布前合规总检入口：分享长图前的一键体检（仅提示，不阻断保存 / 分享）
                    CueSecondaryButton(
                        text = "发布前合规总检（事实 / AI 声明 / 脱敏 / 字幕 / 版权）",
                        onClick = onOpenPrePublishCheck,
                        icon = Icons.Outlined.HealthAndSafety,
                        compact = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        CuePrimaryButton(
                            text = if (busyAction == "save") "正在生成 1080×1920 长图…" else "保存到系统相册",
                            onClick = { saveToGallery() },
                            enabled = busyAction == null && !isRendering,
                            loading = busyAction == "save",
                            icon = Icons.Outlined.PhotoLibrary,
                            modifier = Modifier.weight(1f)
                        )
                        CueSecondaryButton(
                            text = if (busyAction == "share") "正在准备分享…" else "分享长图",
                            onClick = { shareImage() },
                            enabled = busyAction == null && !isRendering,
                            icon = Icons.Outlined.Share,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Text(
                        text = "长图内容：封面帧 + 项目标题 + 章节与小标题/时间戳 + 口述金句或字幕摘句 + 已核对事实 + AI 辅助声明与权益说明摘要 + 拍摄日期/时长。" +
                            "金句仅取现场口述与字幕原句，事实仅展示已勾选核对项；未核对事实与 AI 生成文案不会出现在长图中。",
                        fontSize = CueTypography.noteSize,
                        lineHeight = CueTypography.noteLine,
                        color = CueColors.InkSecondary
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                }
            }
        }
    }
}

/** 封面候选缩略图：按 2 的幂次降采样解码，避免直接解码整帧高分辨率 JPEG 造成内存峰值。 */
private fun decodeCandidateThumb(path: String): Bitmap? {
    return runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= 240) sample *= 2
        BitmapFactory.decodeFile(
            path,
            BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.RGB_565
            }
        )
    }.getOrNull()
}
