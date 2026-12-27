package com.cuelens.app.ui.screens

import android.media.MediaPlayer
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.FactCheck
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.cuelens.app.meaning.MeaningCheckReport
import com.cuelens.app.meaning.MeaningFinding
import com.cuelens.app.meaning.MeaningHighlight
import com.cuelens.app.meaning.MeaningIssueKind
import com.cuelens.app.meaning.MeaningRisk
import com.cuelens.app.meaning.MeaningSemantics
import com.cuelens.app.meaning.MeaningSide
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File

/**
 * 任务卡 08 · 「剪完后检查是否改变了本意」弹窗（入口：版本对照 / 发布前检查）。
 *
 * - 按风险排序，默认只展示前 3 条（高风险 → 中风险 → 低风险 / 仅提示），可展开其余；
 * - 每条展示少量原句与成片句，高亮变化词（否定 / 转折 / 范围 / 数值单位 / 字句增删）；
 * - 提供「听原声前后文」（弹窗内直接播放原片该句前后约 2.5 秒原声，不受当前裁剪影响）、
 *   「跳到成片」（定位到成片全局位置）、「恢复原片段」（仅可靠定位、先预览、确认后由 ViewModel 执行且可撤销）、
 *   「保留当前剪法 / 这是授权改写 / 已核对新画面」（绑定本次原句与剪辑版本，改动后重新检查）、
 *   「听原声并修正 / 确认原句」（低可信转写先听原声）；
 * - 弹窗本身只读：不点「确认恢复」就不会改动任何时间线或字幕，也绝不自动改写成片。
 */
@Composable
fun MeaningCheckDialog(
    report: MeaningCheckReport,
    message: String?,
    onDismissMessage: () -> Unit,
    onJumpToFilm: (clipId: Long, globalMs: Long) -> Unit,
    onEditClipSubtitle: (clipId: Long) -> Unit,
    onApplyRestore: (MeaningFinding) -> Unit,
    onKeepCurrent: (MeaningFinding) -> Unit,
    onAuthorizeRewrite: (MeaningFinding) -> Unit,
    onAcknowledgePicture: (MeaningFinding) -> Unit,
    onConfirmSource: (MeaningFinding, String) -> Unit,
    onDismiss: () -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    var previewRestoreId by remember { mutableStateOf<String?>(null) }
    var editingSourceId by remember { mutableStateOf<String?>(null) }
    var sourceDraft by remember { mutableStateOf("") }
    var playingId by remember { mutableStateOf<String?>(null) }
    val playerRef = remember { mutableStateOf<MediaPlayer?>(null) }
    val scope = rememberCoroutineScope()

    fun stopPlayback() {
        val p = playerRef.value
        playerRef.value = null
        playingId = null
        runCatching { p?.stop() }
        runCatching { p?.release() }
    }

    fun playOriginal(finding: MeaningFinding) {
        val ctx = finding.audioContext ?: return
        if (!ctx.canPlayAudio) return
        stopPlayback()
        runCatching {
            val mp = MediaPlayer()
            mp.setDataSource(ctx.filePath)
            mp.prepare()
            mp.seekTo(ctx.audioStartMs.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
            mp.start()
            playerRef.value = mp
            playingId = finding.findingId
            val durationMs = (ctx.audioEndMs - ctx.audioStartMs).coerceAtLeast(300L)
            mp.setOnCompletionListener { if (playingId == finding.findingId) stopPlayback() }
            mp.setOnErrorListener { _, _, _ ->
                if (playingId == finding.findingId) stopPlayback()
                true
            }
            scope.launch {
                delay(durationMs)
                if (playingId == finding.findingId) stopPlayback()
            }
        }.onFailure { stopPlayback() }
    }

    DisposableEffect(Unit) {
        onDispose { stopPlayback() }
    }

    val visible = if (expanded) report.sortedFindings() else report.topFindings(MeaningSemantics.DISPLAY_LIMIT)

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        Surface(modifier = Modifier.fillMaxSize(), color = CueColors.BgCanvas) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // 标题栏
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "原意检查 · 剪完后有没有改变本意",
                                fontSize = CueTypography.dialogTitleSize,
                                fontWeight = FontWeight.Bold,
                                color = CueColors.InkPrimary
                            )
                        }
                        Text(
                            text = "${report.projectTitle.ifBlank { "未命名随拍" }} · 只做规则提示，不判断客观真伪，不自动改写成片",
                            fontSize = CueTypography.noteSize,
                            lineHeight = CueTypography.noteLine,
                            color = CueColors.InkSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Box(
                        modifier = Modifier
                            .size(CueDimens.touchTarget)
                            .clip(CircleShape)
                            .clickable { onDismiss() },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Close,
                            contentDescription = "关闭原意检查",
                            tint = CueColors.InkPrimary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    // 汇总
                    StudioCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 16.dp, contentPadding = 12.dp) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Outlined.FactCheck,
                                contentDescription = null,
                                tint = when {
                                    report.highRiskCount > 0 -> CueStatus.ERROR.accent
                                    report.hasAnyFinding -> CueStatus.WARNING.accent
                                    else -> CueStatus.SUCCESS.accent
                                },
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = report.headline,
                                fontSize = 12.sp,
                                lineHeight = 17.sp,
                                fontWeight = FontWeight.Bold,
                                color = CueColors.InkPrimary,
                                modifier = Modifier.weight(1f)
                            )
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "核对 ${report.evaluatedUtteranceCount} 句 · 高风险 ${report.highRiskCount} · 中风险 ${report.mediumRiskCount} · 低风险 / 仅提示 ${report.lowRiskCount + report.infoCount} · 已跳过 / 授权改写 ${report.skippedCount}" +
                                (if (report.delegatedPriceChanges > 0) " · 价格变化交事实核对 ${report.delegatedPriceChanges} 处" else "") +
                                if (report.staleDecisionCount > 0) " · 失效确认 ${report.staleDecisionCount} 条" else "",
                            fontSize = 10.sp,
                            lineHeight = 14.sp,
                            color = CueColors.InkSecondary
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = MeaningSemantics.DISCLAIMER,
                            fontSize = 10.sp,
                            lineHeight = 14.sp,
                            color = CueColors.InkSecondary
                        )
                        if (message != null) {
                            Spacer(Modifier.height(6.dp))
                            CueStatusBanner(
                                message = message,
                                status = if (message.contains("失败") || message.contains("不可用")) CueStatus.WARNING else CueStatus.SUCCESS,
                                actionLabel = "知道了",
                                onAction = onDismissMessage
                            )
                        }
                    }

                    if (report.evaluatedUtteranceCount == 0) {
                        StudioCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 16.dp, contentPadding = 12.dp) {
                            Text(
                                text = "这个工程还没有可核对的成片字幕 / 口述文本。先录制或自动听写出字幕，再回到这里检查是否改意。",
                                fontSize = 11.sp,
                                lineHeight = 16.sp,
                                color = CueColors.InkSecondary
                            )
                        }
                    }

                    visible.forEach { finding ->
                        MeaningFindingCard(
                            finding = finding,
                            previewOpen = previewRestoreId == finding.findingId,
                            sourceEditing = editingSourceId == finding.findingId,
                            sourceDraft = sourceDraft,
                            isPlaying = playingId == finding.findingId,
                            onStartPreviewRestore = {
                                previewRestoreId = if (previewRestoreId == finding.findingId) null else finding.findingId
                                editingSourceId = null
                            },
                            onCancelPreviewRestore = { previewRestoreId = null },
                            onConfirmRestore = {
                                previewRestoreId = null
                                onApplyRestore(finding)
                            },
                            onJumpToFilm = {
                                finding.clipId?.let { cid ->
                                    finding.timelineGlobalStartMs?.let { ms -> onJumpToFilm(cid, ms) }
                                }
                            },
                            onEditSubtitle = { finding.clipId?.let { onEditClipSubtitle(it) } },
                            onListen = { if (playingId == finding.findingId) stopPlayback() else playOriginal(finding) },
                            onKeepCurrent = { onKeepCurrent(finding) },
                            onAuthorizeRewrite = { onAuthorizeRewrite(finding) },
                            onAcknowledgePicture = { onAcknowledgePicture(finding) },
                            onStartEditSource = {
                                editingSourceId = if (editingSourceId == finding.findingId) null else finding.findingId
                                sourceDraft = finding.originalText
                                previewRestoreId = null
                            },
                            onSourceDraftChange = { sourceDraft = it },
                            onConfirmSource = {
                                editingSourceId = null
                                onConfirmSource(finding, sourceDraft)
                            },
                            onCancelEditSource = { editingSourceId = null }
                        )
                    }

                    if (report.activeCount > MeaningSemantics.DISPLAY_LIMIT) {
                        StudioCard(
                            modifier = Modifier.fillMaxWidth(),
                            cornerRadius = 16.dp,
                            contentPadding = 8.dp
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                CueTextAction(
                                    text = if (expanded) "收起，只看风险最高的 ${MeaningSemantics.DISPLAY_LIMIT} 条"
                                    else "展开其余 ${report.activeCount - MeaningSemantics.DISPLAY_LIMIT} 条（按风险排序）",
                                    onClick = { expanded = !expanded },
                                    status = CueStatus.INFO
                                )
                            }
                        }
                    }

                    if (report.skippedCount > 0 && !expanded) {
                        StudioCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 16.dp, contentPadding = 12.dp) {
                            Text(
                                text = "已跳过 / 授权改写 ${report.skippedCount} 条（仅对本次原句与剪辑版本生效；改动后会自动重新检查）：",
                                fontSize = 10.sp,
                                lineHeight = 14.sp,
                                color = CueColors.InkSecondary
                            )
                            Spacer(Modifier.height(3.dp))
                            report.sortedFindings().let { _ ->
                                report.skippedFindings.take(3).forEach { s ->
                                    Text(
                                        text = "· [${s.decisionKind?.label ?: "已跳过"}] ${s.headline}",
                                        fontSize = 10.sp,
                                        lineHeight = 14.sp,
                                        color = CueColors.InkSecondary,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }

                    // 口径与边界
                    StudioCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 16.dp, contentPadding = 12.dp) {
                        Text(
                            text = "口径与边界（如实标注，不宣称识别客观真伪）",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = CueColors.InkPrimary
                        )
                        Spacer(Modifier.height(3.dp))
                        report.caveats.forEach { c ->
                            Text(
                                text = "· $c",
                                fontSize = 10.sp,
                                lineHeight = 14.sp,
                                color = CueColors.InkSecondary
                            )
                        }
                        Text(
                            text = "· 来源标识：「${"用户确认原句"}」优先于「用户修正转写」与原始转写；规则判断 / 用户确认 / 演示素材分别标识。",
                            fontSize = 10.sp,
                            lineHeight = 14.sp,
                            color = CueColors.InkSecondary
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                }
                // 关闭方式：右上角「×」或系统返回键（与版本对照弹窗一致）。底部不再放固定按钮，
                // 避免全屏 Dialog 在部分机型上把底部按钮挤出可视区；所有恢复 / 跳过操作都在各自卡片内完成。
            }
        }
    }
}

@Composable
private fun MeaningFindingCard(
    finding: MeaningFinding,
    previewOpen: Boolean,
    sourceEditing: Boolean,
    sourceDraft: String,
    isPlaying: Boolean,
    onStartPreviewRestore: () -> Unit,
    onCancelPreviewRestore: () -> Unit,
    onConfirmRestore: () -> Unit,
    onJumpToFilm: () -> Unit,
    onEditSubtitle: () -> Unit,
    onListen: () -> Unit,
    onKeepCurrent: () -> Unit,
    onAuthorizeRewrite: () -> Unit,
    onAcknowledgePicture: () -> Unit,
    onStartEditSource: () -> Unit,
    onSourceDraftChange: (String) -> Unit,
    onConfirmSource: () -> Unit,
    onCancelEditSource: () -> Unit
) {
    var expanded by remember(finding.findingId, finding.originalText, finding.editedText) { mutableStateOf(false) }
    val status = when (finding.risk) {
        MeaningRisk.HIGH -> CueStatus.ERROR
        MeaningRisk.MEDIUM -> CueStatus.WARNING
        MeaningRisk.LOW, MeaningRisk.INFO -> CueStatus.INFO
    }
    StudioCard(
        modifier = Modifier.fillMaxWidth(),
        cornerRadius = 16.dp,
        contentPadding = 12.dp,
        borderColor = if (finding.risk == MeaningRisk.HIGH) CueStatus.ERROR.border else CueColors.BorderHairline
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            CueTag(text = finding.risk.label, status = status)
            Spacer(Modifier.width(6.dp))
            Text(
                text = finding.headline,
                fontSize = 12.sp,
                lineHeight = 17.sp,
                fontWeight = FontWeight.Bold,
                color = CueColors.InkPrimary,
                modifier = Modifier.weight(1f)
            )
        }
        Spacer(Modifier.height(3.dp))
        Text(
            text = "片段 #${finding.clipOrderIndex + 1}" +
                (finding.sourceStartMs?.let { s -> finding.sourceEndMs?.let { e -> " · 原片 ${fmtMeaningTime(s)}–${fmtMeaningTime(e)}" } } ?: " · 片段级（无逐句时间戳）") +
                " · 原声：${finding.speech.label} · 定位：${if (finding.reliableLocation) "可靠" else "不可靠"}",
            fontSize = 10.sp,
            lineHeight = 14.sp,
            color = CueColors.InkSecondary
        )
        Spacer(Modifier.height(6.dp))

        // 低可信转写：先建议听原声
        if (finding.lowConfidence) {
            CueStatusBanner(
                title = "转写可信度低：先听原声再判断",
                message = finding.lowConfidenceNote,
                status = CueStatus.WARNING
            )
            Spacer(Modifier.height(6.dp))
        }

        // 原句 + 成片句（高亮变化词）
        Text(
            text = "原句（${finding.originalLabel}）",
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
            color = CueColors.AccentBlue
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = highlightSentence(
                text = finding.originalText,
                highlights = finding.highlightsOriginal,
                side = MeaningSide.ORIGINAL
            ),
            fontSize = 13.sp,
            lineHeight = 19.sp,
            color = CueColors.InkPrimary
        )
        val origLabels = finding.highlightsOriginal.map { it.label }.distinct()
        if (expanded && origLabels.isNotEmpty()) {
            Text(
                text = "变化词：${origLabels.joinToString(" · ").take(90)}",
                fontSize = 10.sp,
                lineHeight = 14.sp,
                color = CueStatus.ERROR.content
            )
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = "成片句（当前剪辑文本）",
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
            color = CueColors.InkSecondary
        )
        Spacer(Modifier.height(2.dp))
        if (finding.editedText.isBlank()) {
            Text(
                text = "（成片中已没有这句字幕：原声可能被剪掉，或字幕句被删去）",
                fontSize = 12.sp,
                lineHeight = 18.sp,
                fontWeight = FontWeight.Medium,
                color = CueStatus.WARNING.content
            )
        } else {
            Text(
                text = highlightSentence(
                    text = finding.editedText,
                    highlights = finding.highlightsEdited,
                    side = MeaningSide.EDITED
                ),
                fontSize = 13.sp,
                lineHeight = 19.sp,
                color = CueColors.InkPrimary
            )
            val editLabels = finding.highlightsEdited.map { it.label }.distinct()
            if (expanded && editLabels.isNotEmpty()) {
                Text(
                    text = "变化词：${editLabels.joinToString(" · ").take(90)}",
                    fontSize = 10.sp,
                    lineHeight = 14.sp,
                    color = CueStatus.ERROR.content
                )
            }
        }
        Spacer(Modifier.height(6.dp))

        CueTextAction(
            text = if (expanded) "收起核对依据" else "查看核对依据和前后文",
            onClick = { expanded = !expanded }
        )
        if (expanded) finding.explanation.lines().filter { it.isNotBlank() }.forEach { line ->
            Text(
                text = "· $line",
                fontSize = 11.sp,
                lineHeight = 16.sp,
                color = CueColors.InkSecondary
            )
            Spacer(Modifier.height(2.dp))
        }

        // 新画面与原话对应：只提示核对
        if (finding.pictureHint != null) {
            Spacer(Modifier.height(4.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(CueDimens.radiusMd))
                    .background(CueStatus.INFO.container)
                    .border(1.dp, CueStatus.INFO.border, RoundedCornerShape(CueDimens.radiusMd))
                    .padding(horizontal = 8.dp, vertical = 6.dp)
            ) {
                Text(
                    text = "新画面提示（只提示核对，不自动判断、不自动恢复）：${finding.pictureHint.label}。请确认新画面是否仍与这句原话对应。",
                    fontSize = 10.sp,
                    lineHeight = 15.sp,
                    color = CueColors.InkPrimary
                )
            }
        }

        // 原声前后文
        val audio = finding.audioContext
        if (audio != null && (expanded || isPlaying)) {
            Spacer(Modifier.height(6.dp))
            Text(
                text = "原声前后文",
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold,
                color = CueColors.AccentBlue
            )
            if (audio.beforeText.isNotBlank()) {
                Text(
                    text = "前一句：${audio.beforeText}",
                    fontSize = 11.sp,
                    lineHeight = 16.sp,
                    color = CueColors.InkSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Text(
                text = "本句：${audio.currentText}",
                fontSize = 11.sp,
                lineHeight = 16.sp,
                fontWeight = FontWeight.SemiBold,
                color = CueColors.InkPrimary,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis
            )
            if (audio.afterText.isNotBlank()) {
                Text(
                    text = "后一句：${audio.afterText}",
                    fontSize = 11.sp,
                    lineHeight = 16.sp,
                    color = CueColors.InkSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Text(
                text = audio.note,
                fontSize = 10.sp,
                lineHeight = 14.sp,
                color = CueColors.InkSecondary
            )
            if (isPlaying) {
                Text(
                    text = "正在播放原声前后文…（再点一次停止）",
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = CueStatus.SUCCESS.content
                )
            }
        }

        Spacer(Modifier.height(6.dp))

        // 预览恢复（仅可靠定位）
        val restore = finding.restore
        if (previewOpen && restore != null && restore.reliable) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(CueDimens.radiusMd))
                    .background(CueStatus.WARNING.container)
                    .border(1.dp, CueStatus.WARNING.border, RoundedCornerShape(CueDimens.radiusMd))
                    .padding(horizontal = 8.dp, vertical = 6.dp)
            ) {
                Column {
                    Text(
                        text = "恢复预览（尚未改动时间线）",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = CueColors.InkPrimary
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = restore.previewNote,
                        fontSize = 11.sp,
                        lineHeight = 16.sp,
                        color = CueColors.InkPrimary
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = "确认后只改本次原句相关的字幕 / 裁剪 / 入剪，记录一次可撤销步骤；不会导出或覆盖源文件。",
                        fontSize = 10.sp,
                        lineHeight = 14.sp,
                        color = CueColors.InkSecondary
                    )
                    Spacer(Modifier.height(2.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        StudioPill(
                            onClick = onConfirmRestore,
                            containerColor = CueColors.InkPrimary,
                            horizontalPadding = 12.dp,
                            verticalPadding = 6.dp,
                            minTouchTarget = true
                        ) {
                            Text("确认恢复（可撤销）", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = CueColors.OnInkPrimary)
                        }
                        Spacer(Modifier.width(4.dp))
                        CueTextAction(text = "取消", onClick = onCancelPreviewRestore, status = CueStatus.NEUTRAL)
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
        }

        // 修正 / 确认原句（听原声后）
        if (sourceEditing) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                CueTextField(
                    value = sourceDraft,
                    onValueChange = onSourceDraftChange,
                    modifier = Modifier.fillMaxWidth(),
                    label = "听原声后修正 / 确认原句（确认后优先作为比较基准）",
                    minLines = 2,
                    maxLines = 4
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    StudioPill(
                        onClick = onConfirmSource,
                        containerColor = CueColors.InkPrimary,
                        horizontalPadding = 12.dp,
                        verticalPadding = 6.dp,
                        minTouchTarget = true
                    ) {
                        Text("保存并确认原句", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = CueColors.OnInkPrimary)
                    }
                    Spacer(Modifier.width(4.dp))
                    CueTextAction(text = "取消", onClick = onCancelEditSource, status = CueStatus.NEUTRAL)
                }
            }
            Spacer(Modifier.height(4.dp))
        }

        // 定位 / 可靠性说明
        Text(
            text = finding.locationNote,
            fontSize = 10.sp,
            lineHeight = 14.sp,
            color = CueColors.InkSecondary
        )
        if (restore == null || !restore.reliable) {
            if (restore != null && restore.reliabilityNote.isNotBlank()) {
                Text(
                    text = "不提供自动恢复：${restore.reliabilityNote}",
                    fontSize = 10.sp,
                    lineHeight = 14.sp,
                    color = CueStatus.WARNING.content
                )
            }
        }
        Spacer(Modifier.height(4.dp))

        // 操作行（可横向滚动，窄屏不挤压）
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (audio != null && audio.canPlayAudio) {
                StudioPill(
                    onClick = onListen,
                    containerColor = if (isPlaying) CueStatus.SUCCESS.container else CueColors.AccentBlueSoft,
                    borderColor = if (isPlaying) CueStatus.SUCCESS.border else CueColors.AccentBlue.copy(alpha = 0.35f),
                    horizontalPadding = 10.dp,
                    verticalPadding = 6.dp,
                    minTouchTarget = true
                ) {
                    Text(
                        text = if (isPlaying) "停止原声" else "听原声前后文",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (isPlaying) CueStatus.SUCCESS.content else CueColors.AccentBlue,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
            if (finding.canJumpToFilm) {
                StudioPill(
                    onClick = onJumpToFilm,
                    containerColor = CueColors.SurfaceMuted,
                    horizontalPadding = 10.dp,
                    verticalPadding = 6.dp,
                    minTouchTarget = true
                ) {
                    Text("跳到成片", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = CueColors.InkPrimary, maxLines = 1, softWrap = false)
                }
            }
            if (restore != null && restore.reliable && finding.canAutoRestore) {
                StudioPill(
                    onClick = onStartPreviewRestore,
                    containerColor = CueStatus.WARNING.container,
                    borderColor = CueStatus.WARNING.border,
                    horizontalPadding = 10.dp,
                    verticalPadding = 6.dp,
                    minTouchTarget = true
                ) {
                    Text(
                        text = if (previewOpen) "收起恢复预览" else "预览恢复原片段",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = CueColors.InkPrimary,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
            if (finding.clipId != null && !finding.utteranceKey.contains("+")) {
                StudioPill(
                    onClick = onEditSubtitle,
                    containerColor = CueColors.SurfaceMuted,
                    horizontalPadding = 10.dp,
                    verticalPadding = 6.dp,
                    minTouchTarget = true
                ) {
                    Text("去字幕编辑", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = CueColors.InkPrimary, maxLines = 1, softWrap = false)
                }
            }
        }
        Spacer(Modifier.height(4.dp))
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            CueTextAction(
                text = if (finding.lowConfidence) "听原声并修正 / 确认原句" else "修正 / 确认原句",
                onClick = onStartEditSource,
                status = CueStatus.INFO
            )
            if (finding.pictureHint != null || MeaningIssueKind.PICTURE_CHANGED in finding.kinds) {
                CueTextAction(text = "已核对新画面", onClick = onAcknowledgePicture, status = CueStatus.INFO)
            }
            CueTextAction(text = "保留当前剪法", onClick = onKeepCurrent, status = CueStatus.NEUTRAL)
            CueTextAction(text = "这是明确授权改写", onClick = onAuthorizeRewrite, status = CueStatus.NEUTRAL)
        }
    }
}

/** 高亮变化词：关键变化（否定 / 转折 / 范围 / 数值）红色底，普通字句增删灰色底。 */
@Composable
private fun highlightSentence(
    text: String,
    highlights: List<MeaningHighlight>,
    side: MeaningSide
): AnnotatedString {
    val criticalBg = Color(0xFFFFD9D6)
    val softBg = Color(0xFFE8ECF2)
    val criticalInk = Color(0xFF8A1C14)
    return buildAnnotatedString {
        append(text)
        val taken = mutableListOf<IntRange>()
        highlights.filter { it.side == side }
            .sortedBy { it.start }
            .forEach { h ->
                val start = h.start.coerceIn(0, text.length)
                val end = h.end.coerceIn(start, text.length)
                if (end <= start) return@forEach
                val range = start until end
                if (taken.any { it.first <= range.last && range.first <= it.last }) return@forEach
                taken += range
                addStyle(
                    SpanStyle(
                        background = if (h.critical) criticalBg else softBg,
                        color = if (h.critical) criticalInk else Color.Unspecified,
                        fontWeight = if (h.critical) FontWeight.Bold else FontWeight.Medium
                    ),
                    start,
                    end
                )
            }
    }
}

private fun fmtMeaningTime(ms: Long): String {
    val totalSec = (ms.coerceAtLeast(0L) / 1000L)
    return String.format(java.util.Locale.US, "%02d:%02d", totalSec / 60L, totalSec % 60L)
}
