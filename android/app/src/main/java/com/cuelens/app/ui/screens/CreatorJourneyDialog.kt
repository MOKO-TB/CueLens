@file:OptIn(ExperimentalLayoutApi::class)

package com.cuelens.app.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Compare
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.cuelens.app.compare.CreatorDecisionLogic
import com.cuelens.app.compare.CreatorDecisionSummary
import com.cuelens.app.journey.CreatorJourneyEngine
import com.cuelens.app.journey.CreatorJourneyInput
import com.cuelens.app.journey.CreatorJourneyReport
import com.cuelens.app.journey.CreatorJourneySummary
import com.cuelens.app.journey.JourneyEntry
import com.cuelens.app.journey.JourneyEvidenceGrade
import com.cuelens.app.journey.JourneyLocator
import com.cuelens.app.journey.JourneyQuote
import com.cuelens.app.journey.JourneyQuoteStatus
import com.cuelens.app.journey.JourneySection
import com.cuelens.app.journey.JourneyStage
import com.cuelens.app.journey.JourneyStageBlock
import com.cuelens.app.ui.components.CueChoiceChips
import com.cuelens.app.ui.components.CueStatusBanner
import com.cuelens.app.ui.components.CueTag
import com.cuelens.app.ui.components.StudioCard
import com.cuelens.app.ui.components.StudioPill
import com.cuelens.app.ui.theme.CueColors
import com.cuelens.app.ui.theme.CueDimens
import com.cuelens.app.ui.theme.CueStatus
import com.cuelens.app.ui.theme.CueTypography

private enum class CreatorJourneyTab(val displayName: String) {
    QUOTE("原句旅程"),
    PROCESS("过程证据"),
    RESULT("成果与导出"),
    ANONYMOUS("匿名报告")
}

/**
 * 入口卡：放在「可验证创作回执」弹窗与版本对比弹窗内（各一处，按钮文案一致）。
 * 只读汇总：点击只打开 [CreatorJourneyDialog]，不修改任何工程 / 回执数据。
 */
@Composable
internal fun CreatorJourneyEntryCard(
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
    hint: String = ""
) {
    StudioCard(
        modifier = modifier.fillMaxWidth(),
        containerColor = CueColors.SurfaceSubtle,
        cornerRadius = 16.dp,
        contentPadding = 10.dp
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = Icons.Outlined.Compare,
                contentDescription = null,
                tint = CueColors.AccentBlue,
                modifier = Modifier.size(15.dp)
            )
            Spacer(Modifier.width(6.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "创作过程与成果展示",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = CueColors.InkPrimary
                )
                Text(
                    text = hint.ifBlank {
                        "沿一条真实原句看创作意图、拍摄、选材、补拍、保留原声、用户决策与最终结果；只读汇总，不臆造未记录步骤。"
                    },
                    fontSize = 10.sp,
                    lineHeight = 14.sp,
                    color = CueColors.InkSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.width(6.dp))
            StudioPill(
                onClick = onOpen,
                containerColor = CueColors.AccentBlueSoft,
                borderColor = CueColors.AccentBlue.copy(alpha = 0.35f),
                horizontalPadding = 9.dp,
                verticalPadding = 5.dp,
                minTouchTarget = true
            ) {
                Text(
                    text = "查看创作过程",
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = CueColors.AccentBlue,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }
    }
}

/**
 * 「创作过程与成果展示」全屏弹窗（只读）：
 * - 原句旅程：任选一条真实原句（口述 / 逐句字幕），沿七阶段查看四类证据；
 * - 过程证据：镜头覆盖 / 入剪 / 换画面 / 用户修改 / 版本对比 / 核对 / AI 建议 / 人工确认 / 撤销重做与版本；
 * - 成果与导出：导出状态、成片文件、回执索引与当前所选原句的最终结果；
 * - 匿名报告：导出前明确展示将被复制 / 分享的全部匿名文本；匿名样例不是签名回执。
 * 点击有效条目的「定位来源」由宿主定位（[onLocate] 返回是否成功）；失效 / 已删除来源给出提示而不跳转。
 */
@Composable
internal fun CreatorJourneyDialog(
    input: CreatorJourneyInput,
    onLocate: (JourneyLocator) -> Boolean,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val report = remember(input) { CreatorJourneyEngine.build(input) }
    val sensitiveTokens = remember(input) {
        CreatorDecisionSummary.sensitiveTokensFrom(
            input.clips.map { clip ->
                CreatorDecisionLogic.ClipSource(
                    clipId = clip.id,
                    sourceKey = clip.filePath.trim(),
                    filePath = clip.filePath.trim(),
                    durationMs = clip.durationMs,
                    fileExists = clip.filePath.isNotBlank() && runCatching { input.mediaExists(clip.filePath) }.getOrDefault(false)
                )
            }
        )
    }
    var tab by remember { mutableStateOf(CreatorJourneyTab.QUOTE) }
    var selectedQuoteId by remember { mutableStateOf(report.defaultQuoteId) }
    var feedback by remember { mutableStateOf<String?>(null) }
    var feedbackStatus by remember { mutableStateOf(CueStatus.INFO) }
    var previewText by remember { mutableStateOf<String?>(null) }
    var previewCopied by remember { mutableStateOf(false) }
    val contentScroll = rememberScrollState()

    // 切换页签或原句后回到内容顶部，避免停在上一个页签 / 原句的底部位置
    LaunchedEffect(tab, selectedQuoteId) {
        contentScroll.scrollTo(0)
    }
    LaunchedEffect(report.defaultQuoteId, report.quotes) {
        if (selectedQuoteId == null || report.quotes.none { it.id == selectedQuoteId }) {
            selectedQuoteId = report.defaultQuoteId
        }
    }
    // 切换原句后清空旧预览，避免复制到与当前所选原句不一致的内容
    LaunchedEffect(selectedQuoteId) {
        previewText = null
        previewCopied = false
    }

    val selectedQuote = report.quotes.firstOrNull { it.id == selectedQuoteId }
        ?: report.quotes.firstOrNull { it.id == report.defaultQuoteId }
        ?: report.quotes.firstOrNull()

    fun locate(entry: JourneyEntry) {
        val locator = entry.locator
        if (locator == null) {
            feedbackStatus = CueStatus.WARNING
            feedback = "无法定位：${entry.invalidReason ?: "该项没有可定位的来源"}"
            return
        }
        val ok = runCatching { onLocate(locator) }.getOrDefault(false)
        if (ok) {
            feedbackStatus = CueStatus.SUCCESS
            feedback = "已定位：${locator.label}"
        } else {
            feedbackStatus = CueStatus.WARNING
            feedback = "定位失败：目标片段可能已删除、未入剪或媒体缺失；请重新打开本页刷新后再试。"
        }
    }

    fun copyPreview() {
        val text = previewText ?: return
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText("CueLens 创作过程匿名展示样例", text))
        previewCopied = true
        feedbackStatus = CueStatus.SUCCESS
        feedback = "已复制匿名展示样例到剪贴板（非签名回执）"
    }

    fun sharePreview() {
        val text = previewText ?: return
        runCatching {
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, "CueLens 创作过程匿名展示样例（非签名回执）")
                putExtra(Intent.EXTRA_TEXT, text)
            }
            context.startActivity(Intent.createChooser(intent, "分享创作过程匿名展示样例（非签名回执）"))
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        Surface(modifier = modifier.fillMaxSize(), color = CueColors.BgCanvas) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "创作过程与成果展示",
                            fontSize = CueTypography.dialogTitleSize,
                            fontWeight = FontWeight.Bold,
                            color = CueColors.InkPrimary
                        )
                        Text(
                            text = "只读汇总 · 沿一条真实原句看创作意图 → 拍摄 → 选材 → 补拍 → 保留原声 → 用户决策 → 最终结果",
                            fontSize = 10.sp,
                            lineHeight = 14.sp,
                            color = CueColors.InkSecondary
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
                            contentDescription = "关闭创作过程展示",
                            tint = CueColors.InkPrimary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }

                CueChoiceChips(
                    options = CreatorJourneyTab.entries,
                    selected = tab,
                    onSelect = { tab = it },
                    label = { it.displayName },
                    modifier = Modifier.fillMaxWidth()
                )

                feedback?.let { message ->
                    CueStatusBanner(
                        message = message,
                        status = feedbackStatus,
                        title = if (feedbackStatus == CueStatus.SUCCESS) "定位 / 提示" else "来源提示",
                        actionLabel = "知道了",
                        onAction = { feedback = null }
                    )
                }

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(contentScroll),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    when (tab) {
                        CreatorJourneyTab.QUOTE -> QuoteJourneyTab(
                            report = report,
                            selectedQuote = selectedQuote,
                            onSelectQuote = { q -> selectedQuoteId = q.id },
                            onEntryAction = { entry -> locate(entry) }
                        )
                        CreatorJourneyTab.PROCESS -> ProcessEvidenceTab(
                            report = report,
                            onEntryAction = { entry -> locate(entry) }
                        )
                        CreatorJourneyTab.RESULT -> ResultTab(
                            report = report,
                            selectedQuote = selectedQuote,
                            onEntryAction = { entry -> locate(entry) }
                        )
                        CreatorJourneyTab.ANONYMOUS -> AnonymousTab(
                            report = report,
                            selectedQuote = selectedQuote,
                            previewText = previewText,
                            previewCopied = previewCopied,
                            onGeneratePreview = {
                                previewText = CreatorJourneySummary.formatAnonymous(
                                    report = report,
                                    sensitiveTokens = sensitiveTokens,
                                    quoteId = selectedQuoteId
                                )
                                previewCopied = false
                            },
                            onCopyPreview = { copyPreview() },
                            onSharePreview = { sharePreview() },
                            onDismissPreview = {
                                previewText = null
                                previewCopied = false
                            }
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// 页签 1：原句旅程
// ---------------------------------------------------------------------------

@Composable
private fun QuoteJourneyTab(
    report: CreatorJourneyReport,
    selectedQuote: JourneyQuote?,
    onSelectQuote: (JourneyQuote) -> Unit,
    onEntryAction: (JourneyEntry) -> Unit
) {
    OverviewCard(report)

    if (report.quotes.isEmpty()) {
        StudioCard(
            modifier = Modifier.fillMaxWidth(),
            containerColor = CueColors.SurfaceSubtle,
            cornerRadius = 16.dp,
            contentPadding = 12.dp
        ) {
            Text(
                text = "暂无记录：该工程没有可追溯的口述 / 字幕原句",
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                color = CueColors.InkPrimary
            )
            Spacer(Modifier.height(3.dp))
            Text(
                text = "在拍摄时添加口述（场记）或在剪辑时填写字幕稿 / 逐句字幕后，这里会沿每条真实原句展示七阶段旅程；不会为没有记录的工程生成虚构过程。",
                fontSize = 11.sp,
                lineHeight = 15.sp,
                color = CueColors.InkSecondary
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = "可切换到「过程证据 / 成果与导出」查看工程现有的可观察状态与记录。",
                fontSize = 10.sp,
                lineHeight = 14.sp,
                color = CueColors.InkSecondary
            )
        }
        CalibreNotesCard(report)
        return
    }

    StudioCard(
        modifier = Modifier.fillMaxWidth(),
        containerColor = CueColors.CardSurface,
        cornerRadius = 16.dp,
        contentPadding = 10.dp
    ) {
        Text(
            text = "选择一条真实原句（共 ${report.quotes.size} 条）",
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            color = CueColors.InkPrimary
        )
        Spacer(Modifier.height(4.dp))
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            report.quotes.forEach { q ->
                val selected = q.id == selectedQuote?.id
                StudioPill(
                    onClick = { if (!selected) onSelectQuote(q) },
                    containerColor = if (selected) CueColors.InkPrimary else CueColors.SurfaceMuted,
                    horizontalPadding = 9.dp,
                    verticalPadding = 5.dp,
                    minTouchTarget = true
                ) {
                    Text(
                        text = "原句 ${q.index} · ${q.status.shortLabel}",
                        fontSize = 10.sp,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                        color = if (selected) CueColors.OnInkPrimary else CueColors.InkPrimary,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }
    }

    if (selectedQuote != null) {
        StudioCard(
            modifier = Modifier.fillMaxWidth(),
            containerColor = CueColors.AccentBlueSoft,
            borderColor = CueColors.AccentBlue.copy(alpha = 0.3f),
            cornerRadius = 16.dp,
            contentPadding = 10.dp
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(
                    text = "原句 #${selectedQuote.index}",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    color = CueColors.AccentBlue
                )
                CueTag(text = selectedQuote.status.shortLabel, status = quoteStatus(selectedQuote.status), showDot = true)
                CueTag(
                    text = if (selectedQuote.timedCue) "逐句时间码" else "片段级（无逐句时间码）",
                    status = CueStatus.NEUTRAL,
                    showDot = false
                )
            }
            Spacer(Modifier.height(4.dp))
            Text(
                text = selectedQuote.text,
                fontSize = 13.sp,
                lineHeight = 18.sp,
                fontWeight = FontWeight.SemiBold,
                color = CueColors.InkPrimary
            )
            Spacer(Modifier.height(3.dp))
            Text(
                text = buildString {
                    append("来源：${selectedQuote.sourceLabel}；片段 #${selectedQuote.clipId}")
                    if (selectedQuote.timelineStartMs != null && selectedQuote.timelineEndMs != null) {
                        append("；成片位置 ${fmtMs(selectedQuote.timelineStartMs)}–${fmtMs(selectedQuote.timelineEndMs)}")
                    }
                    append("。点阶段条目里的「定位来源」可跳到成片位置；失效条目给出原因而不跳转。")
                },
                fontSize = 10.sp,
                lineHeight = 14.sp,
                color = CueColors.InkSecondary
            )
        }

        selectedQuote.stages.forEach { block ->
            JourneyStageCard(block = block, onEntryAction = onEntryAction)
        }
    }
    CalibreNotesCard(report)
}

// ---------------------------------------------------------------------------
// 页签 2：过程证据
// ---------------------------------------------------------------------------

@Composable
private fun ProcessEvidenceTab(
    report: CreatorJourneyReport,
    onEntryAction: (JourneyEntry) -> Unit
) {
    OverviewCard(report)
    report.sections.filter { it.key != "export" }.forEach { section ->
        JourneySectionCard(section = section, onEntryAction = onEntryAction)
    }
    CalibreNotesCard(report)
}

// ---------------------------------------------------------------------------
// 页签 3：成果与导出
// ---------------------------------------------------------------------------

@Composable
private fun ResultTab(
    report: CreatorJourneyReport,
    selectedQuote: JourneyQuote?,
    onEntryAction: (JourneyEntry) -> Unit
) {
    OverviewCard(report)
    selectedQuote?.stages?.firstOrNull { it.stage == JourneyStage.OUTCOME }?.let { outcome ->
        JourneyStageCard(block = outcome, onEntryAction = onEntryAction)
    }
    report.sections.firstOrNull { it.key == "export" }?.let { section ->
        JourneySectionCard(section = section, onEntryAction = onEntryAction)
    }
    StudioCard(
        modifier = Modifier.fillMaxWidth(),
        containerColor = CueColors.SurfaceSubtle,
        cornerRadius = 16.dp,
        contentPadding = 10.dp
    ) {
        Text(
            text = "成果口径",
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            color = CueColors.InkPrimary
        )
        Spacer(Modifier.height(3.dp))
        listOf(
            "重复导出：没有持久导出次数计数，只记录首次导出时间与最近成片文件；不推算导出过几次。",
            "成片文件：只检查最近成片路径的文件是否存在 / 大小 / 最后修改时间，不输出路径、不重新计算哈希。",
            "签名回执：本页不改变「可验证创作回执」的格式与签名；匿名展示样例不是签名回执，也不冒充签名原件。",
            "换画面：只替换画面，主片原声与字幕保留；失效或未通过脱敏校验的换画面会在导出前被拦截（与 R13 诊断口径一致）。"
        ).forEach { line ->
            Text(
                text = "· $line",
                fontSize = 10.sp,
                lineHeight = 14.sp,
                color = CueColors.InkSecondary
            )
        }
    }
}

// ---------------------------------------------------------------------------
// 页签 4：匿名报告
// ---------------------------------------------------------------------------

@Composable
private fun AnonymousTab(
    report: CreatorJourneyReport,
    selectedQuote: JourneyQuote?,
    previewText: String?,
    previewCopied: Boolean,
    onGeneratePreview: () -> Unit,
    onCopyPreview: () -> Unit,
    onSharePreview: () -> Unit,
    onDismissPreview: () -> Unit
) {
    StudioCard(
        modifier = Modifier.fillMaxWidth(),
        containerColor = CueColors.SurfaceSubtle,
        borderColor = CueColors.BorderHairline,
        cornerRadius = 16.dp,
        contentPadding = 10.dp
    ) {
        Text(
            text = "匿名展示样例 · 导出前请确认内容",
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            color = CueColors.InkPrimary
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = CreatorJourneySummary.DISCLOSURE,
            fontSize = 10.sp,
            lineHeight = 14.sp,
            color = CueColors.InkSecondary
        )
        Spacer(Modifier.height(5.dp))
        Text(
            text = "将包含：",
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            color = CueColors.InkPrimary
        )
        listOf(
            "当前所选原句的七阶段匿名摘要（原句 #编号、时间码 / 成片位置，不显示原文）",
            "四类证据计数与逐条依据（字段名、状态、数值；时间字段与时间以 UTC 显示）",
            "镜头覆盖 / 入剪 / 换画面 / 核对 / 导出状态分组与「暂无记录」项",
            "口径说明与非签名回执声明"
        ).forEach { line ->
            Text(text = "· $line", fontSize = 10.sp, lineHeight = 14.sp, color = CueColors.InkSecondary)
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = "默认排除：",
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            color = CueColors.InkPrimary
        )
        CreatorJourneySummary.EXCLUDED_ITEMS.forEach { line ->
            Text(text = "· $line", fontSize = 10.sp, lineHeight = 14.sp, color = CueColors.InkSecondary)
        }
        Spacer(Modifier.height(3.dp))
        Text(
            text = "脱敏复用：现有 CreatorDecisionSummary 脱敏摘要规则（路径 / URI / 设备标识 / 素材文件名与词干替换）+ 常见密钥样式替换。",
            fontSize = 10.sp,
            lineHeight = 14.sp,
            color = CueColors.InkSecondary
        )
    }

    StudioCard(
        modifier = Modifier.fillMaxWidth(),
        containerColor = CueColors.CardSurface,
        cornerRadius = 16.dp,
        contentPadding = 10.dp
    ) {
        Text(
            text = when {
                selectedQuote == null -> "当前工程没有可追溯原句；匿名样例只包含工程现有记录与「暂无记录」项。"
                else -> "当前所选：原句 #${selectedQuote.index}（原文匿名）。切换原句后会清空旧预览，请重新生成后再复制 / 分享。"
            },
            fontSize = 10.sp,
            lineHeight = 14.sp,
            color = CueColors.InkSecondary
        )
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            StudioPill(
                onClick = onGeneratePreview,
                containerColor = CueColors.InkPrimary,
                horizontalPadding = 12.dp,
                verticalPadding = 6.dp,
                minTouchTarget = true
            ) {
                Text(
                    text = if (previewText == null) "生成匿名预览（本地）" else "重新生成匿名预览",
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = CueColors.OnInkPrimary,
                    maxLines = 1
                )
            }
            if (previewText != null) {
                StudioPill(
                    onClick = onCopyPreview,
                    containerColor = CueColors.AccentBlueSoft,
                    borderColor = CueColors.AccentBlue.copy(alpha = 0.35f),
                    horizontalPadding = 10.dp,
                    verticalPadding = 6.dp,
                    minTouchTarget = true
                ) {
                    Text("复制", fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = CueColors.AccentBlue, maxLines = 1)
                }
                StudioPill(
                    onClick = onSharePreview,
                    containerColor = CueColors.AccentBlueSoft,
                    borderColor = CueColors.AccentBlue.copy(alpha = 0.35f),
                    horizontalPadding = 10.dp,
                    verticalPadding = 6.dp,
                    minTouchTarget = true
                ) {
                    Text("分享", fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = CueColors.AccentBlue, maxLines = 1)
                }
                StudioPill(
                    onClick = onDismissPreview,
                    containerColor = CueColors.SurfaceMuted,
                    horizontalPadding = 10.dp,
                    verticalPadding = 6.dp,
                    minTouchTarget = true
                ) {
                    Text("收起", fontSize = 10.sp, color = CueColors.InkSecondary, maxLines = 1)
                }
            }
        }
        if (previewCopied) {
            Spacer(Modifier.height(4.dp))
            Text("已复制到剪贴板（非签名回执）", fontSize = 10.sp, color = CueStatus.SUCCESS.content)
        }
    }

    if (previewText != null) {
        StudioCard(
            modifier = Modifier.fillMaxWidth(),
            containerColor = CueColors.SurfaceSubtle,
            borderColor = CueColors.BorderHairline,
            cornerRadius = 16.dp,
            contentPadding = 10.dp
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Outlined.Description,
                    contentDescription = null,
                    tint = CueColors.AccentBlue,
                    modifier = Modifier.size(14.dp)
                )
                Spacer(Modifier.width(5.dp))
                Text(
                    text = "匿名展示样例预览（请先核对以下全部内容，再复制 / 分享；共 ${previewText.length} 字符）",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    color = CueColors.InkPrimary,
                    modifier = Modifier.weight(1f)
                )
            }
            Spacer(Modifier.height(5.dp))
            SelectionContainer {
                Text(
                    text = previewText,
                    fontSize = 10.sp,
                    lineHeight = 14.sp,
                    fontFamily = FontFamily.Monospace,
                    color = CueColors.InkPrimary,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp)
                        .verticalScroll(rememberScrollState())
                )
            }
        }
    }
}

// ---------------------------------------------------------------------------
// 通用卡片 / 行
// ---------------------------------------------------------------------------

@Composable
private fun OverviewCard(report: CreatorJourneyReport) {
    StudioCard(
        modifier = Modifier.fillMaxWidth(),
        containerColor = CueColors.CardSurface,
        cornerRadius = 16.dp,
        contentPadding = 10.dp
    ) {
        Text(
            text = report.headline,
            fontSize = 11.sp,
            lineHeight = 15.sp,
            fontWeight = FontWeight.SemiBold,
            color = CueColors.InkPrimary
        )
        Spacer(Modifier.height(5.dp))
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            report.gradeCounts.forEach { gc ->
                CueTag(
                    text = "${gc.grade.label} ${gc.count}",
                    status = gradeStatus(gc.grade),
                    showDot = gc.count > 0
                )
            }
            if (report.isDemoData) {
                CueTag(text = "演示数据", status = CueStatus.DEMO, showDot = true)
            }
            if (report.generatedAtMs > 0L) {
                CueTag(text = "生成于 ${fmtDateTime(report.generatedAtMs)}", status = CueStatus.NEUTRAL, showDot = false)
            }
        }
        if (!report.hasAnyEvidence) {
            Spacer(Modifier.height(5.dp))
            Text(
                text = "暂无记录：当前工程没有可汇总的证据；不会为了展示而编造步骤、时间戳或节省时长。",
                fontSize = 10.sp,
                lineHeight = 14.sp,
                color = CueColors.InkSecondary
            )
        }
    }
}

@Composable
private fun CalibreNotesCard(report: CreatorJourneyReport) {
    StudioCard(
        modifier = Modifier.fillMaxWidth(),
        containerColor = CueColors.SurfaceSubtle,
        cornerRadius = 16.dp,
        contentPadding = 10.dp
    ) {
        Text(
            text = "口径与不臆造声明",
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            color = CueColors.InkPrimary
        )
        Spacer(Modifier.height(3.dp))
        report.notes.forEach { note ->
            Text(
                text = "· $note",
                fontSize = 10.sp,
                lineHeight = 14.sp,
                color = CueColors.InkSecondary
            )
        }
    }
}

@Composable
private fun JourneyStageCard(
    block: JourneyStageBlock,
    onEntryAction: (JourneyEntry) -> Unit
) {
    StudioCard(
        modifier = Modifier.fillMaxWidth(),
        containerColor = CueColors.CardSurface,
        cornerRadius = 16.dp,
        contentPadding = 10.dp
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = block.stage.label,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                color = CueColors.InkPrimary,
                modifier = Modifier.weight(1f)
            )
            CueTag(
                text = if (block.recorded) "${block.entries.size} 条记录" else "暂无记录",
                status = if (block.recorded) CueStatus.INFO else CueStatus.NEUTRAL,
                showDot = block.recorded
            )
        }
        Spacer(Modifier.height(4.dp))
        if (block.entries.isEmpty()) {
            Text(
                text = block.notRecordedReason.ifBlank { "暂无记录" },
                fontSize = 10.sp,
                lineHeight = 14.sp,
                color = CueColors.InkSecondary
            )
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                block.entries.forEach { entry ->
                    JourneyEntryRow(entry = entry, onAction = { onEntryAction(entry) })
                }
            }
        }
    }
}

@Composable
private fun JourneySectionCard(
    section: JourneySection,
    onEntryAction: (JourneyEntry) -> Unit
) {
    StudioCard(
        modifier = Modifier.fillMaxWidth(),
        containerColor = CueColors.CardSurface,
        cornerRadius = 16.dp,
        contentPadding = 10.dp
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = section.title,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                color = CueColors.InkPrimary,
                modifier = Modifier.weight(1f)
            )
            CueTag(
                text = if (section.recorded) "${section.entries.size} 条" else "暂无记录",
                status = if (section.recorded) CueStatus.INFO else CueStatus.NEUTRAL,
                showDot = section.recorded
            )
        }
        if (section.summary.isNotBlank()) {
            Spacer(Modifier.height(2.dp))
            Text(
                text = section.summary,
                fontSize = 10.sp,
                lineHeight = 14.sp,
                color = CueColors.InkSecondary
            )
        }
        Spacer(Modifier.height(4.dp))
        if (section.entries.isEmpty()) {
            Text(
                text = section.notRecordedReason.ifBlank { "暂无记录" },
                fontSize = 10.sp,
                lineHeight = 14.sp,
                color = CueColors.InkSecondary
            )
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                section.entries.forEach { entry ->
                    JourneyEntryRow(entry = entry, onAction = { onEntryAction(entry) })
                }
            }
        }
    }
}

@Composable
private fun JourneyEntryRow(
    entry: JourneyEntry,
    onAction: () -> Unit
) {
    val shape = RoundedCornerShape(CueDimens.radiusSm)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(CueColors.SurfaceSubtle)
            .border(1.dp, CueColors.BorderHairline, shape)
            .padding(horizontal = 8.dp, vertical = 6.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            CueTag(text = entry.grade.label, status = gradeStatus(entry.grade), showDot = false)
            Spacer(Modifier.weight(1f))
            if (entry.timestampMs != null) {
                Text(
                    text = "时间戳 ${fmtDateTime(entry.timestampMs)}",
                    fontSize = 9.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = CueColors.AccentBlue,
                    maxLines = 1
                )
            } else {
                Text(
                    text = "无时间戳",
                    fontSize = 9.sp,
                    color = CueColors.InkMuted,
                    maxLines = 1
                )
            }
        }
        Spacer(Modifier.height(2.dp))
        Text(
            text = entry.title,
            fontSize = 11.sp,
            lineHeight = 15.sp,
            fontWeight = FontWeight.SemiBold,
            color = CueColors.InkPrimary
        )
        Text(
            text = entry.detail,
            fontSize = 10.sp,
            lineHeight = 14.sp,
            color = CueColors.InkSecondary
        )
        Text(
            text = "依据：${entry.evidence}" + if (entry.timestampMs != null) " · 时间字段：${entry.timestampBasis}" else "",
            fontSize = 9.sp,
            lineHeight = 13.sp,
            color = CueColors.InkSecondary
        )
        if (!entry.invalidReason.isNullOrBlank()) {
            Spacer(Modifier.height(2.dp))
            Text(
                text = "来源提示：${entry.invalidReason}",
                fontSize = 10.sp,
                lineHeight = 14.sp,
                color = CueStatus.WARNING.content
            )
        }
        Spacer(Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (entry.locatable) {
                StudioPill(
                    onClick = onAction,
                    containerColor = CueColors.AccentBlueSoft,
                    borderColor = CueColors.AccentBlue.copy(alpha = 0.35f),
                    horizontalPadding = 9.dp,
                    verticalPadding = 4.dp,
                    minTouchTarget = true
                ) {
                    Text(
                        text = "定位来源",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = CueColors.AccentBlue,
                        maxLines = 1
                    )
                }
                Spacer(Modifier.width(6.dp))
                Text(
                    text = entry.locator?.label.orEmpty(),
                    fontSize = 9.sp,
                    lineHeight = 13.sp,
                    color = CueColors.InkSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            } else if (entry.hasInvalidHint) {
                StudioPill(
                    onClick = onAction,
                    containerColor = CueColors.SurfaceMuted,
                    borderColor = CueColors.BorderHairline,
                    horizontalPadding = 9.dp,
                    verticalPadding = 4.dp,
                    minTouchTarget = true
                ) {
                    Text(
                        text = "查看失效提示",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = CueColors.InkPrimary,
                        maxLines = 1
                    )
                }
            } else {
                Text(
                    text = "仅记录，无定位目标",
                    fontSize = 9.sp,
                    color = CueColors.InkMuted
                )
            }
        }
    }
}

private fun gradeStatus(grade: JourneyEvidenceGrade): CueStatus = when (grade) {
    JourneyEvidenceGrade.OBSERVED -> CueStatus.NEUTRAL
    JourneyEvidenceGrade.TIMESTAMPED -> CueStatus.INFO
    JourneyEvidenceGrade.AI_SUGGESTION -> CueStatus.WARNING
    JourneyEvidenceGrade.HUMAN -> CueStatus.SUCCESS
}

private fun quoteStatus(status: JourneyQuoteStatus): CueStatus = when (status) {
    JourneyQuoteStatus.IN_TIMELINE -> CueStatus.SUCCESS
    JourneyQuoteStatus.CUT_AWAY -> CueStatus.ERROR
    JourneyQuoteStatus.CLIP_EXCLUDED -> CueStatus.WARNING
    JourneyQuoteStatus.MEDIA_MISSING -> CueStatus.ERROR
}

private fun fmtMs(ms: Long): String = CreatorJourneyEngine.fmtMs(ms)

private fun fmtDateTime(ms: Long): String = CreatorJourneyEngine.fmtDateTime(ms)
