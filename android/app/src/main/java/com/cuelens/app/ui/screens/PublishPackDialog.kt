package com.cuelens.app.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.HealthAndSafety
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cuelens.app.cloud.PublishPackGenerator
import com.cuelens.app.model.CoverCandidate
import com.cuelens.app.model.PublishCopyPack
import com.cuelens.app.model.PublishPlatform
import com.cuelens.app.ui.components.CueAlertDialog
import com.cuelens.app.ui.components.CueDialogTitle
import com.cuelens.app.ui.components.CuePrimaryButton
import com.cuelens.app.ui.components.CueSecondaryButton
import com.cuelens.app.ui.components.CueStatusBanner
import com.cuelens.app.ui.components.CueTag
import com.cuelens.app.ui.components.CueTextAction
import com.cuelens.app.ui.components.CueTextField
import com.cuelens.app.ui.components.StudioCard
import com.cuelens.app.ui.components.StudioPill
import com.cuelens.app.ui.theme.CueColors
import com.cuelens.app.ui.theme.CueDimens
import com.cuelens.app.ui.theme.CueStatus
import com.cuelens.app.ui.theme.CueTypography

/**
 * 防幻觉“封面图 + 平台发布文案包”弹窗：
 * 严格仅引用已核对事实（Verified Facts），并将生成的带标题封面图直接存入系统相册。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PublishPackDialog(
    projectTitle: String,
    candidates: List<CoverCandidate>,
    copyPack: PublishCopyPack?,
    isGenerating: Boolean,
    coverSavedMessage: String?,
    onSelectPlatformAndGenerate: (PublishPlatform) -> Unit,
    onSaveCoverBitmap: (Bitmap) -> Unit,
    onOpenShareReview: () -> Unit = {},
    onOpenPrePublishCheck: () -> Unit = {},
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var selectedIdx by remember(candidates) { mutableIntStateOf(0) }
    var coverTitle by remember(projectTitle) { mutableStateOf(projectTitle.take(16)) }
    var coverSubtitle by remember { mutableStateOf("真实随拍 · 现场原声记录") }
    var selectedPlatform by remember { mutableStateOf(copyPack?.platform ?: PublishPlatform.XIAOHONGSHU) }
    var copiedTip by remember { mutableStateOf<String?>(null) }

    val selectedCandidate = candidates.getOrNull(selectedIdx)
    val previewBmp = remember(selectedCandidate?.filePath) {
        selectedCandidate?.let { runCatching { BitmapFactory.decodeFile(it.filePath) }.getOrNull() }
    }

    CueAlertDialog(
        onDismissRequest = onDismiss,
        title = {
            CueDialogTitle(
                title = "防幻觉封面与发布文案包",
                icon = Icons.Outlined.AutoAwesome,
                iconTint = CueColors.AccentBlue
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 480.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "端侧优选高美学封面帧；文案严格锁定仅使用「事实核对卡」已勾选确认的店名与价格。",
                    fontSize = CueTypography.noteSize,
                    lineHeight = CueTypography.noteLine,
                    color = CueColors.InkSecondary
                )

                // 分享回顾长图入口：复用封面候选，可编辑标题、切换模板并保存相册 / 分享（无 Key 可用）
                CueSecondaryButton(
                    text = "打开分享回顾长图（可编辑标题 / 模板 · 存相册或分享）",
                    onClick = onOpenShareReview,
                    icon = Icons.Outlined.PhotoLibrary,
                    compact = true,
                    modifier = Modifier.fillMaxWidth()
                )

                // 发布前合规总检入口：发布文案包生成前的一键体检（仅提示，不阻断文案生成）
                CueSecondaryButton(
                    text = "发布前合规总检（事实 / AI 声明 / 脱敏 / 字幕 / 版权）",
                    onClick = onOpenPrePublishCheck,
                    icon = Icons.Outlined.HealthAndSafety,
                    compact = true,
                    modifier = Modifier.fillMaxWidth()
                )

                // 候选封面列表
                if (candidates.isEmpty()) {
                    StudioCard(modifier = Modifier.fillMaxWidth(), containerColor = CueColors.SurfaceMuted, contentPadding = 12.dp) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (isGenerating) {
                                CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp, color = CueColors.AccentBlue)
                                Spacer(modifier = Modifier.width(8.dp))
                            }
                            Text(
                                text = if (isGenerating) "正在端侧抽帧优选高美学封面..." else "暂无候选封面帧",
                                fontSize = CueTypography.noteSize,
                                lineHeight = CueTypography.noteLine,
                                color = CueColors.InkSecondary
                            )
                        }
                    }
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        candidates.forEachIndexed { idx, cand ->
                            val bmp = remember(cand.filePath) {
                                runCatching { BitmapFactory.decodeFile(cand.filePath) }.getOrNull()
                            }
                            val sel = idx == selectedIdx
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
                                    .clickable { selectedIdx = idx }
                            ) {
                                if (bmp != null) {
                                    Image(
                                        bitmap = bmp.asImageBitmap(),
                                        contentDescription = "封面候选 ${idx + 1}",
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
                                    Text("美学${cand.score}", fontSize = CueTypography.tagSize, lineHeight = CueTypography.tagLine, color = Color.White, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }

                    CueTextField(
                        value = coverTitle,
                        onValueChange = { coverTitle = it },
                        label = "封面大字标题",
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    CueTextField(
                        value = coverSubtitle,
                        onValueChange = { coverSubtitle = it },
                        label = "封面副标题",
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    CueSecondaryButton(
                        text = "保存带标题封面到系统相册",
                        onClick = {
                            val cand = selectedCandidate ?: return@CueSecondaryButton
                            val rendered = PublishPackGenerator.renderCoverWithTitle(
                                sourcePath = cand.filePath,
                                title = coverTitle,
                                subtitle = coverSubtitle
                            ) ?: previewBmp ?: return@CueSecondaryButton
                            onSaveCoverBitmap(rendered)
                        },
                        icon = Icons.Outlined.PhotoLibrary,
                        modifier = Modifier.fillMaxWidth()
                    )

                    coverSavedMessage?.let { msg ->
                        CueStatusBanner(message = msg, status = CueStatus.SUCCESS)
                    }
                }

                // 平台切换与文案生成
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PublishPlatform.entries.forEach { p ->
                        val sel = p == selectedPlatform
                        StudioPill(
                            onClick = {
                                selectedPlatform = p
                                onSelectPlatformAndGenerate(p)
                            },
                            containerColor = if (sel) CueColors.InkPrimary else CueColors.SurfaceMuted,
                            borderColor = if (sel) null else CueColors.BorderHairline,
                            horizontalPadding = 12.dp,
                            verticalPadding = 0.dp,
                            cornerRadius = CueDimens.radiusMd,
                            minHeight = CueDimens.pillHeight,
                            minTouchTarget = true
                        ) {
                            Text(
                                text = p.displayName,
                                fontSize = CueTypography.noteSize,
                                lineHeight = CueTypography.noteLine,
                                fontWeight = CueTypography.emphasisWeight,
                                color = if (sel) CueColors.OnInkPrimary else CueColors.InkPrimary
                            )
                        }
                    }
                }

                CuePrimaryButton(
                    text = if (isGenerating) "正在生成防幻觉文案..." else "生成 ${selectedPlatform.displayName} 防幻觉文案",
                    onClick = { onSelectPlatformAndGenerate(selectedPlatform) },
                    enabled = !isGenerating,
                    icon = Icons.Outlined.AutoAwesome,
                    loading = isGenerating,
                    modifier = Modifier.fillMaxWidth()
                )

                copyPack?.let { pack ->
                    if (pack.verifiedFactsUsed.isNotEmpty()) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            pack.verifiedFactsUsed.forEach { fact ->
                                CueTag(text = "✓ $fact", status = CueStatus.SUCCESS)
                            }
                        }
                    } else {
                        Text("当前无已确认事实，已启用零编造纯画面描述模式", fontSize = CueTypography.noteSize, lineHeight = CueTypography.noteLine, color = CueColors.InkSecondary)
                    }

                    StudioCard(modifier = Modifier.fillMaxWidth(), containerColor = CueColors.SurfaceSubtle, cornerRadius = CueDimens.radiusLg, contentPadding = CueDimens.spaceMd) {
                        Text("推荐标题（点击复制）", fontSize = CueTypography.noteSize, lineHeight = CueTypography.noteLine, fontWeight = CueTypography.titleWeight, color = CueColors.InkPrimary)
                        Spacer(modifier = Modifier.height(4.dp))
                        pack.titles.forEach { t ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(CueDimens.radiusSm))
                                    .clickable {
                                        copyToClipboard(context, "CueLens Title", t)
                                        copiedTip = "已复制标题"
                                    }
                                    .heightIn(min = 44.dp)
                                    .padding(vertical = 6.dp, horizontal = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("• $t", fontSize = CueTypography.noteSize, lineHeight = CueTypography.noteLine, color = CueColors.InkPrimary, modifier = Modifier.weight(1f))
                                Icon(Icons.Outlined.ContentCopy, contentDescription = "复制", tint = CueColors.AccentBlue, modifier = Modifier.size(16.dp))
                            }
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                        Text("正文与标签", fontSize = CueTypography.noteSize, lineHeight = CueTypography.noteLine, fontWeight = CueTypography.titleWeight, color = CueColors.InkPrimary)
                        Spacer(modifier = Modifier.height(3.dp))
                        Text(pack.body, fontSize = CueTypography.noteSize, lineHeight = CueTypography.noteLine, color = CueColors.InkSecondary)
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(pack.hashtags.joinToString(" "), fontSize = CueTypography.noteSize, lineHeight = CueTypography.noteLine, color = CueColors.AccentBlue)
                        if (pack.chapterTimestamps.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(8.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("章节时间戳", fontSize = CueTypography.noteSize, lineHeight = CueTypography.noteLine, fontWeight = CueTypography.titleWeight, color = CueColors.InkPrimary, modifier = Modifier.weight(1f))
                                CueTag(text = pack.chapterSourceLabel.ifBlank { "自动章节" }, status = CueStatus.INFO, showDot = false)
                            }
                            Text(
                                text = "已随正文一起复制；来源标注如实说明标题由端侧规则、云端优化还是手动编辑生成。",
                                fontSize = CueTypography.noteSize,
                                lineHeight = CueTypography.noteLine,
                                color = CueColors.InkSecondary
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            pack.chapterTimestamps.forEach { line ->
                                Text(line, fontSize = CueTypography.noteSize, lineHeight = CueTypography.noteLine, color = CueColors.InkPrimary)
                            }
                            Spacer(modifier = Modifier.height(4.dp))
                            CueSecondaryButton(
                                text = "仅复制章节时间戳",
                                icon = Icons.Outlined.ContentCopy,
                                onClick = {
                                    copyToClipboard(context, "CueLens Chapters", pack.chapterTimestamps.joinToString("\n"))
                                    copiedTip = "已复制章节时间戳"
                                },
                                compact = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                        CueSecondaryButton(
                            text = "一键复制全部发布文案",
                            icon = Icons.Outlined.ContentCopy,
                            onClick = {
                                val full = "${pack.titles.firstOrNull().orEmpty()}\n\n${pack.body}\n\n${pack.hashtags.joinToString(" ")}"
                                copyToClipboard(context, "CueLens Copy", full)
                                copiedTip = "已复制完整标题+正文+标签"
                            },
                            compact = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        copiedTip?.let { tip ->
                            Spacer(modifier = Modifier.height(6.dp))
                            CueStatusBanner(message = tip, status = CueStatus.SUCCESS)
                        }
                    }
                }
            }
        },
        confirmButton = {
            CueTextAction(text = "完成", onClick = onDismiss, status = CueStatus.NEUTRAL)
        }
    )
}

private fun copyToClipboard(context: Context, label: String, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    cm.setPrimaryClip(ClipData.newPlainText(label, text))
}
