package com.cuelens.app.ui.screens

import android.os.Build
import android.view.WindowManager
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.VolumeOff
import androidx.compose.foundation.selection.selectable
import kotlinx.coroutines.launch
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import com.cuelens.app.cloud.*
import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.SubtitleCueEntity
import com.cuelens.app.model.SubtitleStylePreset
import com.cuelens.app.replace.ResolvedPictureReplacement
import com.cuelens.app.replace.pictureSources
import com.cuelens.app.quote.QuotePictureEngine
import com.cuelens.app.quote.QuoteReshootEngine
import java.io.File
import com.cuelens.app.ui.components.NleTimelineFormat.formatClock
import com.cuelens.app.ui.components.NleTimelineFormat.formatSeconds
import com.cuelens.app.ui.theme.CueColors

@Composable
internal fun ReadingCheckEntry(burn: Boolean, open: () -> Unit) {
    Row(
        Modifier.padding(vertical = 8.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp))
            .background(CueColors.AccentBlueSoft).clickable(role = Role.Button, onClick = open)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Icon(Icons.Outlined.Subtitles, null, tint = CueColors.AccentBlue)
        Column(Modifier.weight(1f)) {
            Text("静音读字幕", color = CueColors.InkPrimary, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            Text(if (burn) "预览烧录效果，检查省略和读速" else "仅检查外挂字幕，视频未开启烧录",
                color = CueColors.InkPrimary, fontSize = 12.sp, lineHeight = 17.sp)
        }
        Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, tint = CueColors.InkPrimary)
    }
}

@Composable
internal fun BurnLengthHint(zh: String, en: String, burn: Boolean) {
    if (!burn) return
    val z = zh.trim().length
    val e = en.trim().length
    val warn = z > BurnText.ZH_LIMIT || e > BurnText.EN_LIMIT
    Text("烧录长度   中 $z/${BurnText.ZH_LIMIT}   英 $e/${BurnText.EN_LIMIT}" +
        if (warn) "  ·  超出部分会省略" else "",
        color = if (warn) CueColors.AccentCoralInk else CueColors.InkSecondary,
        fontSize = 12.sp, lineHeight = 17.sp)
}

private enum class Pace(val zh: Int, val en: Int) {
    NORMAL(6, 15), RELAXED(4, 12)
}

@Composable
internal fun SubtitleReadingDialog(
    editing: Boolean,
    clips: List<ClipEntity>,
    cues: List<SubtitleCueEntity>,
    replacements: List<ResolvedPictureReplacement>,
    style: SubtitleStylePreset,
    burn: Boolean,
    onEdit: (ReadingLine) -> Unit,
    onLocate: (Long, Long) -> Unit,
    onDismiss: () -> Unit,
    pendingReshootTitle: String? = null,
    onReshoot: (ReadingLine, String) -> Unit = { _, _ -> }
) {
    var pace by remember { mutableStateOf(Pace.NORMAL) }
    var onlyRisks by remember { mutableStateOf(false) }
    val timeline = remember(clips, cues) { readingTimeline(clips, cues) }
    val checks = remember(timeline, pace, burn, replacements) {
        val replaced = replacements.filter { it.isExportable }.mapNotNull { it.mainClip?.id }.toSet()
        val exceedsWidth = CanvasOverlayRenderer.subtitleWidthCheck()
        timeline.map { it.checkReading(burn, pace.zh, pace.en, it.clipId in replaced, burn && exceedsWidth(it)) }
    }
    val flagged = remember(checks) { checks.filter { it.risks.isNotEmpty() } }
    val list = if (onlyRisks) flagged else checks
    var selection by remember { mutableStateOf<Pair<Long, Int?>?>(null) }
    val focus = list.firstOrNull { it.line.clipId == selection?.first && it.line.cueIndex == selection?.second }
        ?: flagged.firstOrNull() ?: list.firstOrNull()
    var trialActive by remember(focus, editing) { mutableStateOf(false) }
    if (editing) return

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        val blur = with(LocalDensity.current) { 40.dp.roundToPx() }
        if (Build.VERSION.SDK_INT >= 31 && window != null) {
            DisposableEffect(window, blur) {
                window.attributes = window.attributes.apply {
                    blurBehindRadius = blur
                    flags = flags or WindowManager.LayoutParams.FLAG_BLUR_BEHIND
                }
                onDispose { window.clearFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND) }
            }
        }
        Column(
            Modifier.systemBarsPadding().padding(12.dp).widthIn(max = 560.dp).fillMaxWidth()
                .heightIn(max = 760.dp)
                .then(if (trialActive) Modifier.wrapContentHeight() else Modifier.fillMaxHeight(.94f))
                .clip(RoundedCornerShape(28.dp))
                .background(CueColors.CardSurface).padding(horizontal = 12.dp)
        ) {
            Row(Modifier.fillMaxWidth().padding(top = 6.dp, start = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("静音读字幕", Modifier.weight(1f), color = CueColors.InkPrimary,
                    fontWeight = FontWeight.Bold, fontSize = 19.sp)
                IconButton(onClick = onDismiss) { Icon(Icons.Outlined.Close, "关闭字幕检查", tint = CueColors.InkPrimary) }
            }
            val scroll = androidx.compose.foundation.lazy.rememberLazyListState()
            val scope = rememberCoroutineScope()
            LaunchedEffect(focus, onlyRisks) { scroll.scrollToItem(0) }
            LazyColumn(
                state = scroll, modifier = Modifier.weight(1f, fill = false),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(bottom = 16.dp)
            ) {
                if (checks.isEmpty()) {
                    item { Text("还没有启用的镜头，请先把素材加入时间线。", Modifier.padding(12.dp)) }
                }
                if (focus != null) {
                    item { ReadingStage(focus, burn, style, trialActive, { trialActive = it }, onEdit) }
                    if (!trialActive) item {
                        ReadingSourcePanel(focus.line, clips, cues, replacements, burn, pendingReshootTitle, onLocate, onReshoot)
                    }
                }
                if (checks.isNotEmpty() && !trialActive) {
                    item {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ReadingTab("全部 ${checks.size}", !onlyRisks) { onlyRisks = false }
                            ReadingTab("待看 ${flagged.size}", onlyRisks) { onlyRisks = true }
                        }
                    }
                    item {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text("每秒 · 中 ${pace.zh} 字 / 英 ${pace.en} 字符",
                                Modifier.weight(1f), color = CueColors.InkSecondary, fontSize = 12.sp, lineHeight = 17.sp)
                            TextButton(onClick = { pace = if (pace == Pace.NORMAL) Pace.RELAXED else Pace.NORMAL }) {
                                Text(if (pace == Pace.NORMAL) "放慢读速" else "标准读速", color = CueColors.AccentBlue)
                            }
                        }
                        if (list.isEmpty()) Text("当前规则下没有待看项，仍请回看成片。", color = CueColors.InkPrimary)
                    }
                    items(list, key = { "${it.line.clipId}:${it.line.cueIndex}" }) { check ->
                        val active = check == focus
                        val line = check.line
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
                                .background(if (active) CueColors.AccentBlueSoft else CueColors.SurfaceSubtle)
                                .clickable(role = Role.Button) {
                                    selection = line.clipId to line.cueIndex
                                    if (active) scope.launch { scroll.scrollToItem(0) }
                                }
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text("${formatClock(line.startMs)}   ·   镜头 ${line.clipNumber}" +
                                    if (active) "   /   当前" else "", fontSize = 12.sp,
                                    color = if (active) CueColors.AccentBlue else CueColors.InkSecondary)
                                Text(line.zh.ifBlank { line.en }.ifBlank { "没有可见字幕" },
                                    fontSize = 14.sp, lineHeight = 20.sp, color = CueColors.InkPrimary, maxLines = 2,
                                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                                if (check.risks.isNotEmpty()) Text(check.risks.joinToString("  ·  ") { it.label() },
                                    color = CueColors.AccentCoralInk, fontSize = 12.sp, lineHeight = 17.sp)
                            }
                            Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, tint = CueColors.InkSecondary)
                        }
                    }
                    item {
                        Text("仅模拟字幕层。读速按两种语言中所需时间较长的一行估算，不含空格。画幅裁切、遮挡与实际阅读效果请回看成片。",
                            color = CueColors.InkSecondary, fontSize = 12.sp, lineHeight = 18.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun RowScope.ReadingTab(label: String, active: Boolean, select: () -> Unit) {
    Box(
        Modifier.weight(1f).clip(CircleShape)
            .background(if (active) CueColors.InkPrimary else CueColors.SurfaceMuted)
            .selectable(selected = active, role = Role.Tab, onClick = select).heightIn(min = 48.dp).padding(6.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(label, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
            color = if (active) CueColors.OnInkPrimary else CueColors.InkPrimary)
    }
}

private fun ReadingRisk.label() = when (this) {
    ReadingRisk.EMPTY -> "无字幕"
    ReadingRisk.OVERLAP -> "时间重叠"
    ReadingRisk.SHORTENED -> "烧录省略"
    ReadingRisk.TOO_WIDE -> "文字过宽"
    ReadingRisk.FAST -> "读速偏快"
    ReadingRisk.REPLACEMENT -> "换画面待看"
}

@Composable
private fun ReadingStage(
    check: ReadingCheck,
    burn: Boolean,
    style: SubtitleStylePreset,
    playing: Boolean,
    onPlaying: (Boolean) -> Unit,
    onEdit: (ReadingLine) -> Unit
) {
    val line = check.line
    val progress = remember(check) { Animatable(0f) }
    var finished by remember(check) { mutableStateOf(false) }
    LaunchedEffect(playing, check) {
        if (playing) {
            progress.snapTo(0f)
            progress.animateTo(1f, tween(check.visibleMs.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(), easing = LinearEasing))
            finished = true
            onPlaying(false)
        } else if (!finished) {
            progress.snapTo(0f)
        }
    }
    val shape = RoundedCornerShape(16.dp)
    val ink = Color.White.copy(alpha = .95f)
    val glassAlpha = if (CueColors.IsDark) .10f else .16f
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Column(
            Modifier.fillMaxWidth().clip(shape)
                .background(Brush.linearGradient(listOf(Color(0xFF172338), Color(0xFF24456A), Color(0xFF101A2C))))
                .border(1.dp, Brush.linearGradient(listOf(Color.White.copy(.55f), Color.White.copy(.08f),
                    Color.White.copy(.05f), Color.White.copy(.35f)), start = Offset(800f, 0f), end = Offset(0f, 400f)), shape)
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.AutoMirrored.Outlined.VolumeOff, null, tint = ink, modifier = Modifier.size(18.dp))
                Text(if (burn) "  烧录试读" else "  外挂试读", Modifier.weight(1f),
                    color = ink, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                Text("镜头 ${line.clipNumber}   ·   ${formatClock(line.startMs)}", color = ink, fontSize = 12.sp)
            }
            Box(Modifier.fillMaxWidth().heightIn(min = 56.dp), contentAlignment = Alignment.Center) {
                val text = listOf(line.zh, line.en).filter { it.isNotBlank() }.joinToString("\n")
                when {
                    line.empty -> Text("此段没有字幕", color = ink)
                    check.visibleMs == 0L -> Text("前一句遮住了整句", color = ink)
                    finished -> Text("时间到，读完了吗？", color = ink)
                    burn -> {
                        val bitmap = remember(line.zh, line.en, style) {
                            CanvasOverlayRenderer.drawSubtitleBitmap(line.zh, line.en, style).asImageBitmap()
                        }
                        val spoken = listOf(BurnText.displayed(line.zh, BurnText.ZH_LIMIT), BurnText.displayed(line.en, BurnText.EN_LIMIT)).joinToString(" ").trim()
                        Image(bitmap, spoken, Modifier.fillMaxWidth().aspectRatio(bitmap.width.toFloat() / bitmap.height))
                    }
                    else -> Text(text, fontSize = 16.sp, lineHeight = 22.sp, color = ink)
                }
            }
            if (!line.empty && check.visibleMs > 0) {
                LinearProgressIndicator(progress = { progress.value }, modifier = Modifier.fillMaxWidth(),
                    color = Color.White, trackColor = Color.White.copy(.25f))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("可读 ${formatSeconds(check.visibleMs)}", Modifier.weight(1f), color = ink, fontSize = 13.sp)
                    Row(Modifier.clip(CircleShape).background(Color.White.copy(glassAlpha))
                        .border(1.dp, Color.White.copy(.35f), CircleShape)
                        .clickable(role = Role.Button) { finished = false; onPlaying(!playing) }
                        .heightIn(min = 48.dp).padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Icon(if (playing) Icons.Outlined.Stop else Icons.Outlined.PlayArrow, null,
                            tint = ink, modifier = Modifier.size(20.dp))
                        Text(if (playing) "停止" else if (finished) "再读一次" else "计时试读", color = ink, fontSize = 13.sp)
                    }
                }
            }
        }
        if (!playing) {
            if (check.risks.isNotEmpty()) {
                Column(Modifier.fillMaxWidth().clip(shape).background(CueColors.AccentAmberSoft).padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    check.risks.forEach { risk ->
                        val hint = when (risk) {
                            ReadingRisk.EMPTY -> "这段没有可见字幕。如果是空镜，可以保留。"
                            ReadingRisk.OVERLAP -> if (burn) "前一句会遮住开头 ${formatSeconds(line.hiddenMs)}，请错开时间。"
                                else "两句重叠 ${formatSeconds(line.hiddenMs)}，不同播放器显示可能不同。"
                            ReadingRisk.SHORTENED -> {
                                val omitted = listOf(line.zh to BurnText.ZH_LIMIT, line.en to BurnText.EN_LIMIT)
                                    .filter { (text, limit) -> text.length > limit }
                                    .joinToString(" / ") { (text, limit) -> text.drop(BurnText.displayed(text, limit).length - 1) }
                                "烧录会省略「$omitted」\n建议精简文字或拆句。"
                            }
                            ReadingRisk.TOO_WIDE -> "文字超出烧录字幕层宽度，边缘会被裁切，请拆句或精简。"
                            ReadingRisk.FAST -> "约需 ${formatSeconds(check.suggestedMs)} 读完，可精简或延时。"
                            ReadingRisk.REPLACEMENT -> "当前使用整段字幕，换画面期间可能不显示，请回看成片。"
                        }
                        Text(hint, color = CueColors.AccentAmberInk, fontSize = 13.sp, lineHeight = 19.sp)
                    }
                }
            }
            if (!line.empty) Text(listOf(line.zh, line.en).filter { it.isNotBlank() }.joinToString("\n"),
                color = CueColors.InkPrimary, fontSize = 15.sp, lineHeight = 22.sp)
            Button(onClick = { onEdit(line) }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Text(if (line.empty) "编辑此段字幕" else "修改这一句")
            }
        }
    }
}

// Keep the project unchanged until the user explicitly chooses an editing operation.
@Composable
private fun ReadingSourcePanel(
    line: ReadingLine,
    clips: List<ClipEntity>,
    cues: List<SubtitleCueEntity>,
    replacements: List<ResolvedPictureReplacement>,
    burn: Boolean,
    pendingReshootTitle: String?,
    onLocate: (Long, Long) -> Unit,
    onReshoot: (ReadingLine, String) -> Unit
) {
    val sources = remember(line, clips, replacements, burn) {
        val window = QuotePictureEngine.timelineWindows(clips).firstOrNull { it.clip.id == line.clipId }
        window?.let { line.pictureSources(it, replacements, burn) }
    } ?: return
    var missing by remember(sources, clips) { mutableStateOf(false) }
    var confirmReshoot by remember(line, clips, cues) { mutableStateOf(false) }
    val reshootPrefill = remember(line, clips, cues) {
        val projectId = clips.firstOrNull { it.id == line.clipId }?.projectId ?: 0L
        QuoteReshootEngine.buildPrefill(projectId, clips, cues, line)
    }
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(CueColors.SurfaceSubtle)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(if (line.empty) "这段的画面来源" else "这句话用了哪些画面",
            color = CueColors.InkPrimary, fontSize = 14.sp, fontWeight = FontWeight.Bold)
        sources.warning?.let {
            Text(it, color = CueColors.AccentAmberInk, fontSize = 12.sp, lineHeight = 17.sp)
        }
        sources.spans.forEach { span ->
            val label = if (span.supplement) "补充画面" else "原画面"
            val color = if (span.supplement) CueColors.AccentBlue else CueColors.AccentEmeraldInk
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(CueColors.CardSurface)
                    .clickable(role = Role.Button, onClickLabel = "跳到成片 ${formatClock(span.startMs)}") {
                        // The preview skips missing files. Do not seek to an unrelated segment.
                        val ordered = clips.filter { it.includeInEdit }
                        val source = clips.firstOrNull { it.id == span.clipId }
                        val sameOrder = ordered.map { it.id } == ordered.sortedWith(
                            compareBy<ClipEntity> { it.timelineOrder }.thenBy { it.id }
                        ).map { it.id }
                        missing = source == null || !File(source.filePath).isFile || !sameOrder ||
                            ordered.any { !File(it.filePath).isFile }
                        if (!missing) onLocate(line.clipId, span.startMs)
                    }.heightIn(min = 54.dp).padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text("$label  #${span.clipId}   ·   ${formatClock(span.sourceStartMs)} 起",
                        color = color, fontSize = 13.sp, lineHeight = 19.sp, fontWeight = FontWeight.SemiBold)
                    Text("成片  ${formatClock(span.startMs)} – ${formatClock(span.endMs)}",
                        color = CueColors.InkPrimary, fontSize = 12.sp, lineHeight = 18.sp)
                }
                Icon(Icons.Outlined.PlayArrow, "定位成片", tint = color)
            }
        }
        if (missing) Text("素材缺失或顺序已变化，请返回时间线检查。", color = CueColors.AccentCoralInk, fontSize = 12.sp)
        if (sources.spans.isNotEmpty()) {
            Text("点按定位成片。画面是否符合原话，请回看核对。", color = CueColors.InkSecondary,
                fontSize = 12.sp, lineHeight = 17.sp)
        }
        // P03：P02 来源详情里唯一的定向补拍入口。确认前不创建任务、不改动时间线。
        if (!line.empty && reshootPrefill != null) {
            pendingReshootTitle?.let { title ->
                Text("已有待补拍任务「$title」：再次发起前需先完成或取消，本卡不会覆盖。",
                    color = CueColors.AccentAmberInk, fontSize = 12.sp, lineHeight = 17.sp)
            }
            Row(
                Modifier.fillMaxWidth().padding(top = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Column(Modifier.weight(1f)) {
                    Text("画面不符合这句话？", color = CueColors.InkPrimary, fontSize = 13.sp, lineHeight = 18.sp,
                        fontWeight = FontWeight.SemiBold)
                    Text("可回到原句发起定向补拍：只拍「${line.zh.ifBlank { line.en }.take(16)}」相关画面；" +
                        "新画面仅作示意，确认前不改时间线。",
                        color = CueColors.InkSecondary, fontSize = 12.sp, lineHeight = 17.sp)
                }
                Button(
                    onClick = { confirmReshoot = true },
                    modifier = Modifier.heightIn(min = 48.dp),
                    shape = RoundedCornerShape(14.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                ) {
                    Text("补拍这一句", fontSize = 13.sp)
                }
            }
            if (confirmReshoot) {
                QuoteReshootConfirmDialog(
                    prefill = reshootPrefill,
                    pendingConflict = pendingReshootTitle,
                    onConfirm = { goal ->
                        confirmReshoot = false
                        onReshoot(line, goal)
                    },
                    onDismiss = { confirmReshoot = false }
                )
            }
        }
    }
}
