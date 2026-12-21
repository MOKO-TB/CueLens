package com.cuelens.app.ui.screens

import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import com.cuelens.app.cover.CoverAspectPreset
import com.cuelens.app.cover.CoverLayoutStyle
import com.cuelens.app.cover.CoverSpecPlanner
import com.cuelens.app.cover.CoverStudioRenderer
import com.cuelens.app.data.ClipEntity
import com.cuelens.app.ui.components.CueAlertDialog
import com.cuelens.app.ui.components.CueDialogTitle
import com.cuelens.app.ui.components.CuePrimaryButton
import com.cuelens.app.ui.components.CueTag
import com.cuelens.app.ui.components.CueTextAction
import com.cuelens.app.ui.components.CueTextField
import com.cuelens.app.ui.theme.CueColors
import com.cuelens.app.ui.theme.CueStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 极简封面排版工坊（纯端侧 Canvas 渲染，支持 3:4 竖封与 16:9 横封导出到相册）。
 */
@Composable
fun CoverStudioDialog(
    initialTitle: String,
    initialSubtitle: String,
    clips: List<ClipEntity>,
    onSaved: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var titleDraft by remember(initialTitle) { mutableStateOf(initialTitle) }
    var subtitleDraft by remember(initialSubtitle) { mutableStateOf(initialSubtitle) }
    var style by remember { mutableStateOf(CoverLayoutStyle.GRADIENT_BOTTOM) }
    var aspect by remember { mutableStateOf(CoverAspectPreset.PORTRAIT_3_4) }
    var sourceFrame by remember { mutableStateOf<Bitmap?>(null) }
    var previewBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var saving by remember { mutableStateOf(false) }

    val bestClip = remember(clips) {
        clips.filter { it.filePath.isNotBlank() }.maxByOrNull { it.sharpnessScore }
    }

    LaunchedEffect(bestClip?.id) {
        val clip = bestClip ?: return@LaunchedEffect
        sourceFrame = withContext(Dispatchers.IO) {
            val file = File(clip.filePath)
            if (!file.exists()) return@withContext null
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(file.absolutePath)
                retriever.getFrameAtTime((clip.durationMs / 2L) * 1000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
            } catch (_: Throwable) {
                null
            } finally {
                runCatching { retriever.release() }
            }
        }
    }

    LaunchedEffect(sourceFrame, titleDraft, subtitleDraft, style, aspect) {
        val spec = CoverSpecPlanner.normalize(titleDraft, subtitleDraft, "CUELENS", style, aspect)
        previewBitmap = withContext(Dispatchers.Default) {
            CoverStudioRenderer.renderCoverBitmap(sourceFrame, spec)
        }
    }

    CueAlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                    CueDialogTitle("封面排版工坊")
                }
                CueTag(text = "Canvas渲染", status = CueStatus.NEUTRAL, showDot = false)
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                previewBitmap?.let { bmp ->
                    val ratio = if (aspect == CoverAspectPreset.PORTRAIT_3_4) 3f / 4f else 16f / 9f
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(210.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Image(
                            bitmap = bmp.asImageBitmap(),
                            contentDescription = "封面预览",
                            contentScale = ContentScale.Fit,
                            modifier = Modifier
                                .aspectRatio(ratio, matchHeightConstraintsFirst = true)
                                .clip(RoundedCornerShape(10.dp))
                        )
                    }
                }
                CueTextField(value = titleDraft, onValueChange = { titleDraft = it }, label = "主标题", singleLine = true)
                CueTextField(value = subtitleDraft, onValueChange = { subtitleDraft = it }, label = "副标题（可选）", singleLine = true)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    CoverLayoutStyle.entries.forEach { st ->
                        val active = style == st
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (active) CueColors.InkPrimary else CueColors.SurfaceMuted)
                                .clickable { style = st }
                                .padding(vertical = 6.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(st.label, fontSize = 10.sp, fontWeight = if (active) FontWeight.Bold else FontWeight.Normal, color = if (active) CueColors.OnInkPrimary else CueColors.InkPrimary)
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    CoverAspectPreset.entries.forEach { ap ->
                        val active = aspect == ap
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (active) CueColors.AccentBlue else CueColors.SurfaceMuted)
                                .clickable { aspect = ap }
                                .padding(vertical = 6.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(ap.label, fontSize = 10.sp, fontWeight = if (active) FontWeight.Bold else FontWeight.Normal, color = if (active) Color.White else CueColors.InkPrimary)
                        }
                    }
                }
            }
        },
        confirmButton = {
            CuePrimaryButton(
                text = if (saving) "保存中…" else "存到相册",
                enabled = !saving && previewBitmap != null,
                onClick = {
                    val bmp = previewBitmap ?: return@CuePrimaryButton
                    saving = true
                    runCatching {
                        val saved = CoverStudioRenderer.saveCoverToGallery(context, bmp)
                        onSaved("已保存${aspect.label}封面到相册 Pictures/CueLens")
                    }.onFailure { err ->
                        onSaved("保存封面失败：${err.message ?: "请检查相册权限"}")
                    }
                    saving = false
                    onDismiss()
                }
            )
        },
        dismissButton = {
            CueTextAction(text = "关闭", onClick = onDismiss)
        }
    )
}
