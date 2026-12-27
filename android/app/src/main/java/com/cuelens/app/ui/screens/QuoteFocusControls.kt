package com.cuelens.app.ui.screens

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.SubtitleCueEntity
import com.cuelens.app.edge.ManualRedactionCodec
import com.cuelens.app.model.ExportAspectRatio
import com.cuelens.app.quote.QuoteLine
import com.cuelens.app.quote.filterQuoteLines
import com.cuelens.app.quote.replacementPreview
import com.cuelens.app.replace.PictureReplacementDraft
import com.cuelens.app.ui.components.CueTextAction
import com.cuelens.app.ui.components.CueTextField
import com.cuelens.app.ui.components.VideoClipPreviewPlayer
import com.cuelens.app.ui.theme.CueColors

@Composable
internal fun QuoteLinePicker(
    lines: List<QuoteLine>,
    current: QuoteLine?,
    enabled: Boolean,
    open: Boolean,
    onOpenChange: (Boolean) -> Unit,
    onSelect: (QuoteLine) -> Unit
) {
    val focus = LocalFocusManager.current
    var query by remember(current?.key) { mutableStateOf("") }
    var details by remember(current?.key) { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("选原话 · 共 ${lines.size} 句", fontWeight = FontWeight.SemiBold, fontSize = 14.sp,
            color = CueColors.InkPrimary, modifier = Modifier.weight(1f))
        if (lines.size > 1) {
            CueTextAction(if (open) "收起列表" else "换一句", onClick = {
                focus.clearFocus()
                query = ""
                onOpenChange(!open)
            }, enabled = enabled)
        }
        if (!open && current != null) {
            CueTextAction(if (details) "收起位置" else "查看位置", onClick = { details = !details })
        }
    }
    if (lines.isEmpty()) {
        Text("时间线上还没有原话。先添加字幕或录一条口述场记。", color = CueColors.InkSecondary, fontSize = 13.sp)
    } else if (open || current == null) {
        CueTextField(value = query, onValueChange = { query = it.take(80) },
            placeholder = "搜索中英文原话", singleLine = true, enabled = enabled,
            modifier = Modifier.fillMaxWidth())
        val matches = remember(lines, query) { filterQuoteLines(lines, query) }
        if (matches.isEmpty()) {
            Text("没有匹配的原话，换个词试试", color = CueColors.InkSecondary, fontSize = 12.sp)
        } else key(query) {
            LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 236.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(matches, key = { it.key }) { line ->
                    QuoteLineCard(line, line.key == current?.key, enabled) {
                        focus.clearFocus()
                        onOpenChange(false)
                        query = ""
                        if (line.key != current?.key) onSelect(line)
                    }
                }
            }
        }
    } else {
        QuoteLineCard(current, selected = true, enabled = enabled && lines.size > 1,
            showLocation = details, onClick = { onOpenChange(true) })
    }
}

@Composable
internal fun QuoteReplacementPlayer(
    main: ClipEntity,
    supplement: ClipEntity,
    draft: PictureReplacementDraft,
    cues: List<SubtitleCueEntity>,
    aspect: ExportAspectRatio
) {
    val mapping = remember(main, supplement, draft) { replacementPreview(main, supplement, draft) }
    val preview = mapping?.mainClip
    if (preview == null) {
        QuotePreviewFrame(Modifier.fillMaxWidth()) {
            Text("无法试放，请重新选择片段和范围。", color = CueColors.AccentCoralInk)
        }
        return
    }
    QuotePreviewFrame(Modifier.fillMaxWidth()) {
        Text("仅试放本次替换和前后原片，尚未保存。", fontSize = 12.sp, color = CueColors.InkSecondary)
        key(draft, preview.filePath, supplement.filePath) {
            VideoClipPreviewPlayer(
                clip = preview,
                playlistClips = listOf(preview),
                subtitleCues = cues.filter { it.clipId == preview.id && it.projectId == preview.projectId },
                manualRedactionsByClip = mapOf(preview.id to ManualRedactionCodec.decode(preview.manualRedactRegionsJson)),
                pictureReplacements = listOf(mapping),
                aspectRatio = aspect,
                modifier = Modifier.fillMaxWidth().height(210.dp),
                compactReplacementPreview = true,
                defaultFullSequence = true,
                holdOriginalEnabled = false,
                fillParentHeight = true,
                autoPlay = true
            )
        }
    }
}

/** 固定操作栏触发试放，等播放器完成布局再滚动到对应区域。 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun QuotePreviewFrame(modifier: Modifier, content: @Composable () -> Unit) {
    val requester = remember { BringIntoViewRequester() }
    Column(modifier.bringIntoViewRequester(requester)) { content() }
    LaunchedEffect(Unit) {
        withFrameNanos { }
        requester.bringIntoView()
    }
}
