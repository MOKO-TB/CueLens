@file:OptIn(ExperimentalLayoutApi::class)

package com.cuelens.app.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Fingerprint
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cuelens.app.data.CreationReceiptFileExporter
import com.cuelens.app.data.ReceiptKeystoreSigner
import com.cuelens.app.journey.CreatorJourneyInput
import com.cuelens.app.journey.JourneyLocator
import com.cuelens.app.receipt.CreationReceipt
import com.cuelens.app.receipt.CreationReceiptBuilder
import com.cuelens.app.receipt.CreationReceiptFormatter
import com.cuelens.app.receipt.CreationReceiptJson
import com.cuelens.app.receipt.CreationReceiptRequest
import com.cuelens.app.receipt.ReceiptChapterItem
import com.cuelens.app.receipt.ReceiptDigestStatus
import com.cuelens.app.receipt.ReceiptFactItem
import com.cuelens.app.receipt.ReceiptFullVerificationResult
import com.cuelens.app.receipt.ReceiptSignatureStatus
import com.cuelens.app.receipt.ReceiptSignatureVerifier
import com.cuelens.app.receipt.ReceiptSourceItem
import com.cuelens.app.ui.components.CueAlertDialog
import com.cuelens.app.ui.components.CueChoiceChips
import com.cuelens.app.ui.components.CueDialogTitle
import com.cuelens.app.ui.components.CuePrimaryButton
import com.cuelens.app.ui.components.CueSecondaryButton
import com.cuelens.app.ui.components.CueStatusBanner
import com.cuelens.app.ui.components.CueTag
import com.cuelens.app.ui.components.CueTextAction
import com.cuelens.app.ui.components.CueTextField
import com.cuelens.app.ui.components.CreationReceiptStickerRenderer
import com.cuelens.app.ui.components.StudioCard
import com.cuelens.app.ui.theme.CueColors
import com.cuelens.app.ui.theme.CueDimens
import com.cuelens.app.ui.theme.CueStatus
import com.cuelens.app.ui.theme.CueTypography
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class CreationReceiptTab(val displayName: String) {
    OVERVIEW("概览"),
    EVIDENCE("素材与事实"),
    AI_EXPORT("AI 与核验"),
    VERIFY("验签")
}

/**
 * 「可验证创作回执 / 成片数据护照」弹窗：
 * - 打开时在 IO 线程即时计算源素材与成片文件的整文件 SHA-256，并由纯 Kotlin [CreationReceiptBuilder] 生成回执，
 *   并经 [ReceiptKeystoreSigner]（Android Keystore ECDSA P-256，硬件支持优先）对「回执编号 + contentHash」签名；
 *   Keystore 不可用时安全降级，回执如实标注未签名及原因；
 * - 展示回执编号、内容摘要哈希、数字签名状态与公钥指纹、项目与成片摘要、源素材清单、AI 参与与声明、
 *   已核对 / 未核对事实、章节时间戳、配乐与来源、MP4 元数据写入状态与核验方式；
 * - 「验签」页签：对粘贴的回执 JSON 离线校验内容哈希 + 数字签名 + 公钥指纹（兼容旧版无签名回执），显示逐项结论与失败原因；
 * - 支持复制编号 / 易读文本 / JSON、导出 JSON + TXT + Markdown + 可打印 HTML、保存编号贴纸到相册；
 * - 沿用 CueDesign / CueComponents，不联网。
 */
@Composable
fun CreationReceiptDialog(
    request: CreationReceiptRequest,
    exportedFiles: List<String>,
    message: String?,
    onExportFiles: (CreationReceipt) -> Unit,
    onShareFile: (String, String) -> Intent?,
    onSaveSticker: (Bitmap, String) -> Unit,
    onDismissMessage: () -> Unit,
    onDismiss: () -> Unit,
    /** R17：创作过程与成果展示（只读输入；为 null 时不显示入口，不影响回执本身与签名格式）。 */
    journeyInput: CreatorJourneyInput? = null,
    /** R17：点击有效条目定位来源；返回 true 表示已定位（弹窗可关闭），false 表示现场无法定位。 */
    onJourneyLocate: (JourneyLocator) -> Boolean = { false }
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var receipt by remember { mutableStateOf<CreationReceipt?>(null) }
    var showJourney by remember { mutableStateOf(false) }
    var isBuilding by remember { mutableStateOf(true) }
    var buildError by remember { mutableStateOf<String?>(null) }
    var tab by remember { mutableStateOf(CreationReceiptTab.OVERVIEW) }
    var localTip by remember { mutableStateOf<String?>(null) }
    var localTipStatus by remember { mutableStateOf(CueStatus.SUCCESS) }
    var savingSticker by remember { mutableStateOf(false) }
    // 验签页签状态（提升到弹窗层，切换页签不丢失输入与结果）
    var verifyInput by remember { mutableStateOf("") }
    var verifyResult by remember { mutableStateOf<ReceiptFullVerificationResult?>(null) }
    var verifying by remember { mutableStateOf(false) }

    LaunchedEffect(request) {
        isBuilding = true
        buildError = null
        receipt = null
        val result = withContext(Dispatchers.IO) {
            runCatching { CreationReceiptBuilder.assemble(request, signer = ReceiptKeystoreSigner.signer()) }
        }
        result.onSuccess {
            receipt = it
            isBuilding = false
        }.onFailure {
            buildError = "生成回执失败：${it.message ?: "未知错误"}"
            isBuilding = false
        }
    }

    fun copyText(label: String, text: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText("CueLens Receipt", text))
        localTipStatus = CueStatus.SUCCESS
        localTip = "已复制${label}到剪贴板"
    }

    fun saveSticker(target: CreationReceipt) {
        if (savingSticker) return
        savingSticker = true
        localTip = null
        scope.launch {
            val bitmap = withContext(Dispatchers.Default) {
                runCatching { CreationReceiptStickerRenderer.render(target) }.getOrNull()
            }
            savingSticker = false
            if (bitmap == null) {
                localTipStatus = CueStatus.ERROR
                localTip = "回执编号贴纸渲染失败（可能内存不足），请重试"
            } else {
                onSaveSticker(bitmap, CreationReceiptFormatter.buildStickerFileNamePrefix(target))
                localTipStatus = CueStatus.SUCCESS
                localTip = "正在保存回执编号贴纸至系统相册 Pictures/CueLens（1080×1080 JPG）…"
            }
        }
    }

    CueAlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = Icons.Outlined.Fingerprint,
                contentDescription = null,
                tint = CueColors.AccentBlue,
                modifier = Modifier.padding(top = 6.dp)
            )
        },
        title = {
            CueDialogTitle(
                title = "可验证创作回执 / 成片数据护照",
                subtitle = "端侧 SHA-256 + Keystore 数字签名；JSON 可离线验签，HTML 可打印"
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 540.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(CueDimens.spaceMd)
            ) {
                when {
                    isBuilding -> {
                        StudioCard(
                            modifier = Modifier.fillMaxWidth(),
                            containerColor = CueColors.SurfaceSubtle,
                            cornerRadius = CueDimens.radiusLg,
                            contentPadding = CueDimens.spaceMd
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(20.dp),
                                    strokeWidth = 2.dp,
                                    color = CueColors.AccentBlue
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Column {
                                    Text(
                                        text = "正在计算回执…",
                                        fontSize = CueTypography.cardTitleSize,
                                        fontWeight = CueTypography.emphasisWeight,
                                        color = CueColors.InkPrimary
                                    )
                                    Text(
                                        text = "逐文件计算源素材与成片整文件 SHA-256，并生成内容摘要哈希（大文件可能需要数秒）",
                                        fontSize = CueTypography.noteSize,
                                        lineHeight = CueTypography.noteLine,
                                        color = CueColors.InkSecondary
                                    )
                                }
                            }
                        }
                    }

                    buildError != null -> {
                        CueStatusBanner(
                            message = buildError ?: "未知错误",
                            status = CueStatus.ERROR,
                            title = "生成回执失败"
                        )
                    }

                    else -> receipt?.let { r ->
                        ReceiptHeroCard(
                            receipt = r,
                            onCopyReceiptNo = { copyText("回执编号", r.receiptNo) }
                        )

                        // R17：从回执进入「创作过程与成果展示」（只读汇总；匿名样例不改回执格式、不冒充签名原件）
                        if (journeyInput != null) {
                            CreatorJourneyEntryCard(
                                onOpen = { showJourney = true },
                                hint = "沿一条真实原句回看创作意图、拍摄、选材、补拍、保留原声、用户决策与最终结果；只读汇总，与签名回执分开、不改回执格式。"
                            )
                        }

                        localTip?.let { tip ->
                            CueStatusBanner(message = tip, status = localTipStatus)
                        }
                        message?.let { msg ->
                            CueStatusBanner(
                                message = msg,
                                status = CueStatus.INFO,
                                actionLabel = "知道了",
                                onAction = onDismissMessage
                            )
                        }

                        CueChoiceChips(
                            options = CreationReceiptTab.entries,
                            selected = tab,
                            onSelect = { tab = it },
                            label = { it.displayName },
                            columns = 2,
                            modifier = Modifier.fillMaxWidth()
                        )

                        when (tab) {
                            CreationReceiptTab.OVERVIEW -> ReceiptOverviewTab(r)
                            CreationReceiptTab.EVIDENCE -> ReceiptEvidenceTab(r)
                            CreationReceiptTab.VERIFY -> ReceiptVerifyTab(
                                currentReceiptJson = { CreationReceiptJson.formatJson(r) },
                                input = verifyInput,
                                onInputChange = { verifyInput = it },
                                result = verifyResult,
                                verifying = verifying,
                                onVerify = { text ->
                                    if (!verifying) {
                                        verifying = true
                                        scope.launch {
                                            val outcome = withContext(Dispatchers.Default) {
                                                runCatching { ReceiptSignatureVerifier.verify(text) }.getOrNull()
                                            }
                                            verifyResult = outcome
                                            verifying = false
                                            if (outcome == null) {
                                                localTipStatus = CueStatus.ERROR
                                                localTip = "验签执行失败：输入可能不是合法的回执 JSON"
                                            }
                                        }
                                    }
                                },
                                onClear = {
                                    verifyInput = ""
                                    verifyResult = null
                                },
                                onPasteClipboard = {
                                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                    val text = cm?.primaryClip?.takeIf { it.itemCount > 0 }
                                        ?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
                                    if (text.isBlank()) {
                                        localTipStatus = CueStatus.WARNING
                                        localTip = "剪贴板为空或不含文本"
                                    } else {
                                        verifyInput = text
                                        verifyResult = null
                                        localTipStatus = CueStatus.SUCCESS
                                        localTip = "已粘贴剪贴板文本（${text.length} 字符），点击「开始验签」校验"
                                    }
                                }
                            )
                            CreationReceiptTab.AI_EXPORT -> ReceiptAiAndExportTab(
                                receipt = r,
                                exportedFiles = exportedFiles,
                                savingSticker = savingSticker,
                                onCopyReceiptNo = { copyText("回执编号", r.receiptNo) },
                                onCopyPlainText = { copyText("易读文本", CreationReceiptFormatter.formatPlainText(r)) },
                                onCopyJson = { copyText("JSON 回执", CreationReceiptJson.formatJson(r)) },
                                onSaveSticker = { saveSticker(r) },
                                onShareFile = { path ->
                                    val mime = CreationReceiptFileExporter.mimeTypeFor(path)
                                    onShareFile(path, mime)?.let { intent ->
                                        runCatching {
                                            context.startActivity(Intent.createChooser(intent, "分享创作回执"))
                                        }.onFailure {
                                            localTipStatus = CueStatus.ERROR
                                            localTip = "未找到可用的分享应用"
                                        }
                                    }
                                }
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            val r = receipt
            CuePrimaryButton(
                text = when {
                    r == null -> "生成中…"
                    tab == CreationReceiptTab.AI_EXPORT -> "导出 JSON + TXT + MD + HTML"
                    else -> "查看导出与核验"
                },
                icon = Icons.Outlined.Description,
                enabled = r != null,
                onClick = {
                    if (r != null) {
                        if (tab == CreationReceiptTab.AI_EXPORT) {
                            onExportFiles(r)
                        } else {
                            tab = CreationReceiptTab.AI_EXPORT
                        }
                    }
                }
            )
        },
        dismissButton = {
            CueTextAction(text = "关闭", onClick = onDismiss, status = CueStatus.NEUTRAL)
        }
    )

    if (showJourney && journeyInput != null) {
        CreatorJourneyDialog(
            input = journeyInput,
            onLocate = { locator ->
                val ok = onJourneyLocate(locator)
                if (ok) showJourney = false
                ok
            },
            onDismiss = { showJourney = false }
        )
    }
}

// ---------------------------------------------------------------------------
// 顶部主卡：回执编号 / 摘要哈希 / 关键状态
// ---------------------------------------------------------------------------

@Composable
private fun ReceiptHeroCard(
    receipt: CreationReceipt,
    onCopyReceiptNo: () -> Unit
) {
    StudioCard(
        modifier = Modifier.fillMaxWidth(),
        containerColor = CueColors.AccentBlueSoft,
        borderColor = CueColors.AccentBlue.copy(alpha = 0.3f),
        cornerRadius = CueDimens.radiusLg,
        contentPadding = CueDimens.spaceMd
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "回执编号",
                fontSize = CueTypography.captionSize,
                lineHeight = CueTypography.captionLine,
                color = CueColors.InkSecondary,
                modifier = Modifier.weight(1f)
            )
            CueTextAction(
                text = "复制编号",
                onClick = onCopyReceiptNo,
                status = CueStatus.INFO
            )
        }
        SelectionContainer {
            Text(
                text = receipt.receiptNo,
                fontSize = 15.sp,
                lineHeight = 20.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace,
                color = CueColors.InkPrimary
            )
        }
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = "内容摘要（SHA-256，content 规范 JSON）",
            fontSize = CueTypography.noteSize,
            lineHeight = CueTypography.noteLine,
            color = CueColors.InkSecondary
        )
        SelectionContainer {
            Text(
                text = receipt.contentHash,
                fontSize = 10.sp,
                lineHeight = 15.sp,
                fontFamily = FontFamily.Monospace,
                color = CueColors.InkPrimary
            )
        }
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = "数字签名：${CreationReceiptFormatter.signatureStatusLabel(receipt)}",
            fontSize = CueTypography.noteSize,
            lineHeight = CueTypography.noteLine,
            color = if (receipt.signature.signed) CueColors.AccentEmeraldInk else CueColors.AccentAmberInk
        )
        if (receipt.signature.signed && receipt.signature.publicKeyFingerprint.isNotBlank()) {
            SelectionContainer {
                Text(
                    text = "公钥指纹（SHA-256(SPKI)）：${receipt.signature.publicKeyFingerprint}",
                    fontSize = 10.sp,
                    lineHeight = 15.sp,
                    fontFamily = FontFamily.Monospace,
                    color = CueColors.InkPrimary
                )
            }
        }
        Spacer(modifier = Modifier.height(6.dp))
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            CueTag(
                text = if (receipt.mp4Metadata.embedded) "MP4 已写入回执编号 + AI 声明" else "MP4 未写入回执编号",
                status = if (receipt.mp4Metadata.embedded) CueStatus.SUCCESS else CueStatus.WARNING
            )
            CueTag(
                text = if (receipt.signature.signed) "已签名 · ECDSA P-256" else "未签名（如实标注）",
                status = if (receipt.signature.signed) CueStatus.SUCCESS else CueStatus.WARNING
            )
            CueTag(
                text = if (receipt.facts.unverifiedCount == 0) "事实已核对 ${receipt.facts.verifiedCount}/${receipt.facts.totalCount}" else "已核对 ${receipt.facts.verifiedCount}/${receipt.facts.totalCount} · 未核对 ${receipt.facts.unverifiedCount}",
                status = if (receipt.facts.unverifiedCount == 0) CueStatus.SUCCESS else CueStatus.WARNING
            )
            CueTag(text = "源素材 ${receipt.sources.size} 段", status = CueStatus.NEUTRAL)
            if (receipt.project.isDemoData) {
                CueTag(text = "含演示数据 · 非真实拍摄", status = CueStatus.DEMO)
            }
        }
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = "生成时间：${CreationReceiptFormatter.formatUtcTimestamp(receipt.generatedAtMs)}（Unix ms：${receipt.generatedAtMs}）",
            fontSize = CueTypography.noteSize,
            lineHeight = CueTypography.noteLine,
            color = CueColors.InkSecondary
        )
        Text(
            text = "工具版本：${receipt.tool.versionLabel} · 回执格式 ${receipt.tool.receiptSchema}",
            fontSize = CueTypography.noteSize,
            lineHeight = CueTypography.noteLine,
            color = CueColors.InkSecondary
        )
    }
}

// ---------------------------------------------------------------------------
// 页签 1：概览
// ---------------------------------------------------------------------------

@Composable
private fun ReceiptOverviewTab(receipt: CreationReceipt) {
    val cut = receipt.finalCut
    Column(verticalArrangement = Arrangement.spacedBy(CueDimens.spaceMd)) {
        StudioCard(
            modifier = Modifier.fillMaxWidth(),
            containerColor = CueColors.SurfaceSubtle,
            cornerRadius = CueDimens.radiusLg,
            contentPadding = CueDimens.spaceMd
        ) {
            Text(
                text = "项目与成片摘要",
                fontSize = CueTypography.cardTitleSize,
                lineHeight = CueTypography.cardTitleLine,
                fontWeight = CueTypography.titleWeight,
                color = CueColors.InkPrimary
            )
            ReceiptInfoLine("作品", receipt.project.title)
            ReceiptInfoLine("模板 / 叙事风格", "${receipt.project.templateLabel} / ${receipt.project.narrativeStyleLabel}")
            if (receipt.project.intent.isNotBlank()) ReceiptInfoLine("创作意图", receipt.project.intent)
            ReceiptInfoLine("成片时长", "${CreationReceiptFormatter.formatDurationSummary(cut.durationMs)} · 入选 ${cut.includedClipCount} 段 / 剪掉 ${cut.excludedClipCount} 段")
            ReceiptInfoLine("成片规格", "${cut.aspectRatioLabel}（${cut.resolutionLabel}） · 调色 ${cut.colorLutLabel} · 字幕 ${cut.subtitleStyleLabel}")
            ReceiptInfoLine("字幕 / 动效 / 音效", "逐句字幕 ${cut.subtitleCueCount} 句（${cut.subtitleClipCount} 段） · 动效 ${cut.motionCount} 张 · 音效 ${cut.sfxCount} 处")
            ReceiptInfoLine("分享范围", cut.sharingScopeLabel)
            ReceiptInfoLine("隐私与降噪", "手动脱敏 ${cut.manualRedactionClipCount} 段 · 路人自动脱敏 ${if (cut.passerbyBlurEnabled) "已开启" else "未开启"} · 端侧 DSP 降噪 ${if (cut.voiceEnhanceDspEnabled) "已开启" else "未开启"}")
            ReceiptInfoLine("成片 AI 角标", if (cut.aiBadgeBurned) "已开启" else "未开启")
            Spacer(modifier = Modifier.height(4.dp))
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                receipt.aiParticipation.engineLabels.forEach { engine ->
                    CueTag(text = engine, status = CueStatus.INFO)
                }
                if (receipt.aiParticipation.engineLabels.isEmpty()) {
                    CueTag(text = "尚无引擎记录", status = CueStatus.NEUTRAL)
                }
            }
        }

        StudioCard(
            modifier = Modifier.fillMaxWidth(),
            containerColor = CueColors.SurfaceSubtle,
            cornerRadius = CueDimens.radiusLg,
            contentPadding = CueDimens.spaceMd
        ) {
            Text(
                text = "成片文件完整性",
                fontSize = CueTypography.cardTitleSize,
                lineHeight = CueTypography.cardTitleLine,
                fontWeight = CueTypography.titleWeight,
                color = CueColors.InkPrimary
            )
            ExportedVideoBlock(receipt)
            Spacer(modifier = Modifier.height(6.dp))
            val hashed = receipt.sources.count { it.hashStatus == ReceiptDigestStatus.HASHED }
            val missing = receipt.sources.size - hashed
            Text(
                text = if (receipt.sources.isEmpty()) {
                    "源素材：无启用素材"
                } else {
                    "源素材 SHA-256：已计算 $hashed / ${receipt.sources.size} 段" + if (missing > 0) "（$missing 段缺失或不可读，已在清单中如实标注）" else "（全部已计算）"
                },
                fontSize = CueTypography.noteSize,
                lineHeight = CueTypography.noteLine,
                color = if (missing > 0) CueColors.AccentAmberInk else CueColors.InkSecondary
            )
        }

        StudioCard(
            modifier = Modifier.fillMaxWidth(),
            containerColor = CueColors.SurfaceSubtle,
            cornerRadius = CueDimens.radiusLg,
            contentPadding = CueDimens.spaceMd
        ) {
            Text(
                text = "可验证性",
                fontSize = CueTypography.cardTitleSize,
                lineHeight = CueTypography.cardTitleLine,
                fontWeight = CueTypography.titleWeight,
                color = CueColors.InkPrimary
            )
            Text(
                text = "摘要算法：SHA-256（64 位小写十六进制） · 规范形式：${CreationReceiptBuilder.CANONICALIZATION}",
                fontSize = CueTypography.noteSize,
                lineHeight = CueTypography.noteLine,
                color = CueColors.InkSecondary
            )
            Text(
                text = "contentHash = SHA-256(UTF-8(键名升序、无多余空白的 content JSON))；修改回执任意字段都会改变哈希。",
                fontSize = CueTypography.noteSize,
                lineHeight = CueTypography.noteLine,
                color = CueColors.InkSecondary
            )
            Text(
                text = "MP4 元数据：${if (receipt.mp4Metadata.embedded) "已写入回执编号与 AI 辅助声明（mdta 键值）" else "未写入（详见「AI 与核验」页签说明）"}",
                fontSize = CueTypography.noteSize,
                lineHeight = CueTypography.noteLine,
                color = CueColors.InkSecondary
            )
            Text(
                text = "数字签名：${CreationReceiptFormatter.signatureStatusLabel(receipt)}。" +
                    if (receipt.signature.signed) {
                        "签名对象为「回执编号 + contentHash」，可用回执内公钥离线验签（「验签」页签或 tools/verify_receipt.py）；公钥为本机自签，无第三方 CA 背书，签名时间非可信时间戳。"
                    } else {
                        "contentHash 仍可校验内容完整性，但不能证明生成者身份；可在 Keystore 可用后重新生成回执。"
                    },
                fontSize = CueTypography.noteSize,
                lineHeight = CueTypography.noteLine,
                color = CueColors.InkSecondary
            )
            Text(
                text = "PDF 未直接生成，可导出可打印 HTML 后在浏览器「打印 → 另存为 PDF」。",
                fontSize = CueTypography.noteSize,
                lineHeight = CueTypography.noteLine,
                color = CueColors.InkSecondary
            )
        }
    }
}

@Composable
private fun ExportedVideoBlock(receipt: CreationReceipt) {
    val ev = receipt.finalCut.exportedVideo
    val d = ev.digest
    if (!ev.exported) {
        Text(
            text = "尚未导出成片：${d.detail.ifBlank { "本回执基于当前时间线快照" }}",
            fontSize = CueTypography.noteSize,
            lineHeight = CueTypography.noteLine,
            color = CueColors.InkSecondary
        )
        return
    }
    Text(
        text = "成片文件：${d.fileName} · ${CreationReceiptFormatter.formatBytes(d.sizeBytes)}（${d.sizeBytes} 字节）",
        fontSize = CueTypography.noteSize,
        lineHeight = CueTypography.noteLine,
        color = CueColors.InkPrimary
    )
    if (d.hasHash && !d.sha256.isNullOrBlank()) {
        SelectionContainer {
            Text(
                text = "成片 SHA-256：${d.sha256}",
                fontSize = 10.sp,
                lineHeight = 15.sp,
                fontFamily = FontFamily.Monospace,
                color = CueColors.InkPrimary
            )
        }
    } else {
        Text(
            text = "成片 SHA-256 不可用（${d.status.label}：${d.detail.ifBlank { "未提供" }}）",
            fontSize = CueTypography.noteSize,
            lineHeight = CueTypography.noteLine,
            color = CueColors.AccentAmberInk
        )
    }
    if (ev.linkedReceiptNo != null) {
        Text(
            text = "该成片导出时已写入 MP4 元数据，回执编号 ${ev.linkedReceiptNo} 与回执一致。",
            fontSize = CueTypography.noteSize,
            lineHeight = CueTypography.noteLine,
            color = CueColors.AccentEmeraldInk
        )
    }
}

// ---------------------------------------------------------------------------
// 页签 2：素材与事实 / 章节
// ---------------------------------------------------------------------------

@Composable
private fun ReceiptEvidenceTab(receipt: CreationReceipt) {
    Column(verticalArrangement = Arrangement.spacedBy(CueDimens.spaceMd)) {
        Text(
            text = "源素材清单（成片实际使用 ${receipt.sources.size} 段，按时间线顺序）",
            fontSize = CueTypography.cardTitleSize,
            lineHeight = CueTypography.cardTitleLine,
            fontWeight = CueTypography.titleWeight,
            color = CueColors.InkPrimary
        )
        if (receipt.sources.isEmpty()) {
            Text("（无启用素材）", fontSize = CueTypography.captionSize, color = CueColors.InkSecondary)
        } else {
            receipt.sources.forEach { src -> SourceItemCard(src) }
            Text(
                text = "文件名不含本机目录；SHA-256 按源文件整文件计算（非裁剪子段），缺失或不可读时如实标注且不填充哈希。",
                fontSize = CueTypography.noteSize,
                lineHeight = CueTypography.noteLine,
                color = CueColors.InkSecondary
            )
        }

        StudioCard(
            modifier = Modifier.fillMaxWidth(),
            containerColor = CueColors.SurfaceSubtle,
            cornerRadius = CueDimens.radiusLg,
            contentPadding = CueDimens.spaceMd
        ) {
            Text(
                text = "事实核对（已核对 ${receipt.facts.verifiedCount} / 共 ${receipt.facts.totalCount} 条）",
                fontSize = CueTypography.cardTitleSize,
                lineHeight = CueTypography.cardTitleLine,
                fontWeight = CueTypography.titleWeight,
                color = CueColors.InkPrimary
            )
            Text(
                text = "已核对（${receipt.facts.verifiedCount} 条）",
                fontSize = CueTypography.captionSize,
                lineHeight = CueTypography.captionLine,
                fontWeight = CueTypography.emphasisWeight,
                color = CueColors.InkPrimary
            )
            if (receipt.facts.verified.isEmpty()) {
                Text("暂无已核对事实", fontSize = CueTypography.noteSize, color = CueColors.InkSecondary)
            } else {
                receipt.facts.verified.forEach { fact -> FactRow(fact) }
            }
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "未核对（${receipt.facts.unverifiedCount} 条）",
                fontSize = CueTypography.captionSize,
                lineHeight = CueTypography.captionLine,
                fontWeight = CueTypography.emphasisWeight,
                color = CueColors.InkPrimary
            )
            if (receipt.facts.unverified.isEmpty()) {
                Text("暂无未核对事实", fontSize = CueTypography.noteSize, color = CueColors.InkSecondary)
            } else {
                receipt.facts.unverified.forEach { fact -> FactRow(fact) }
            }
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "口径：仅「已核对」计入已核对；口述与画面不一致待裁决、标为无法判断的条目均不计为已核对。",
                fontSize = CueTypography.noteSize,
                lineHeight = CueTypography.noteLine,
                color = CueColors.InkSecondary
            )
        }

        StudioCard(
            modifier = Modifier.fillMaxWidth(),
            containerColor = CueColors.SurfaceSubtle,
            cornerRadius = CueDimens.radiusLg,
            contentPadding = CueDimens.spaceMd
        ) {
            Text(
                text = "章节时间戳（${receipt.chapters.sourceLabel}）",
                fontSize = CueTypography.cardTitleSize,
                lineHeight = CueTypography.cardTitleLine,
                fontWeight = CueTypography.titleWeight,
                color = CueColors.InkPrimary
            )
            if (receipt.chapters.items.isEmpty()) {
                Text("尚未生成章节：可在剪辑台「自动章节与小标题」卡片中生成。", fontSize = CueTypography.noteSize, color = CueColors.InkSecondary)
            } else {
                receipt.chapters.items.forEach { ch -> ChapterRow(ch) }
            }
        }
    }
}

@Composable
private fun SourceItemCard(src: ReceiptSourceItem) {
    StudioCard(
        modifier = Modifier.fillMaxWidth(),
        containerColor = CueColors.SurfaceSubtle,
        cornerRadius = CueDimens.radiusLg,
        contentPadding = CueDimens.spaceMd
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "${src.index}. ${src.fileName}",
                fontSize = CueTypography.captionSize,
                lineHeight = CueTypography.captionLine,
                fontWeight = CueTypography.emphasisWeight,
                color = CueColors.InkPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Spacer(modifier = Modifier.width(6.dp))
            CueTag(
                text = src.hashStatus.label,
                status = when (src.hashStatus) {
                    ReceiptDigestStatus.HASHED -> CueStatus.SUCCESS
                    ReceiptDigestStatus.MISSING, ReceiptDigestStatus.UNREADABLE -> CueStatus.WARNING
                    ReceiptDigestStatus.NOT_EXPORTED -> CueStatus.NEUTRAL
                }
            )
        }
        Text(
            text = "原片 ${CreationReceiptFormatter.formatClock(src.durationMs)}（${CreationReceiptFormatter.formatSeconds(src.durationMs)} / ${src.durationMs} ms）",
            fontSize = CueTypography.noteSize,
            lineHeight = CueTypography.noteLine,
            color = CueColors.InkSecondary
        )
        Text(
            text = "采用 ${CreationReceiptFormatter.formatClock(src.trimStartMs)}–${CreationReceiptFormatter.formatClock(src.trimEndMs)}（${CreationReceiptFormatter.formatSeconds(src.timelineDurationMs)} / ${src.speedLabel}） · ${CreationReceiptFormatter.formatBytes(src.sizeBytes)}（${src.sizeBytes} 字节）",
            fontSize = CueTypography.noteSize,
            lineHeight = CueTypography.noteLine,
            color = CueColors.InkSecondary
        )
        Text(
            text = "来源：${src.materialSource} · ${src.contributor} · ${src.shotTypeLabel}",
            fontSize = CueTypography.noteSize,
            lineHeight = CueTypography.noteLine,
            color = CueColors.InkSecondary
        )
        if (src.hashStatus == ReceiptDigestStatus.HASHED && !src.sha256.isNullOrBlank()) {
            SelectionContainer {
                Text(
                    text = "SHA-256：${src.sha256}",
                    fontSize = 10.sp,
                    lineHeight = 15.sp,
                    fontFamily = FontFamily.Monospace,
                    color = CueColors.InkPrimary
                )
            }
        } else {
            Text(
                text = "SHA-256 不可用（${src.hashStatus.label}：${src.hashDetail.ifBlank { "未提供" }}）",
                fontSize = CueTypography.noteSize,
                lineHeight = CueTypography.noteLine,
                color = CueColors.AccentAmberInk
            )
        }
    }
}

@Composable
private fun FactRow(fact: ReceiptFactItem) {
    val verified = fact.statusLabel == "已核对"
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "[${fact.category}] ${fact.label} = ${fact.value.ifBlank { "（空）" }}",
                fontSize = CueTypography.captionSize,
                lineHeight = CueTypography.captionLine,
                fontWeight = CueTypography.emphasisWeight,
                color = CueColors.InkPrimary,
                modifier = Modifier.weight(1f)
            )
            Spacer(modifier = Modifier.width(6.dp))
            CueTag(
                text = fact.statusLabel,
                status = if (verified) CueStatus.SUCCESS else if (fact.conflictState == "PENDING" || fact.conflictState == "UNDETERMINED") CueStatus.ERROR else CueStatus.WARNING
            )
        }
        Text(
            text = "来源：${fact.sourceTypeLabel} · 画面核对：${fact.conflictStateLabel}" + if (fact.note.isNotBlank()) " · ${fact.note}" else "",
            fontSize = CueTypography.noteSize,
            lineHeight = CueTypography.noteLine,
            color = CueColors.InkSecondary
        )
    }
}

@Composable
private fun ChapterRow(ch: ReceiptChapterItem) {
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = String.format(java.util.Locale.US, "%02d", ch.index) + "  ${ch.rangeLabel}  ${ch.title}",
                fontSize = CueTypography.captionSize,
                lineHeight = CueTypography.captionLine,
                fontWeight = CueTypography.emphasisWeight,
                color = CueColors.InkPrimary,
                modifier = Modifier.weight(1f)
            )
            Spacer(modifier = Modifier.width(6.dp))
            CueTag(
                text = ch.sourceLabel,
                status = when (ch.sourceLabel) {
                    "端侧规则（离线）" -> CueStatus.SUCCESS
                    "云端优化标题" -> CueStatus.WARNING
                    else -> CueStatus.INFO
                }
            )
        }
        Text(
            text = "依据：${ch.reason.ifBlank { "未标注" }} · ${ch.clipCount} 段 · ${CreationReceiptFormatter.formatSeconds(ch.durationMs)}",
            fontSize = CueTypography.noteSize,
            lineHeight = CueTypography.noteLine,
            color = CueColors.InkSecondary
        )
    }
}

// ---------------------------------------------------------------------------
// 页签 3：AI 与核验 / 导出
// ---------------------------------------------------------------------------

@Composable
private fun ReceiptAiAndExportTab(
    receipt: CreationReceipt,
    exportedFiles: List<String>,
    savingSticker: Boolean,
    onCopyReceiptNo: () -> Unit,
    onCopyPlainText: () -> Unit,
    onCopyJson: () -> Unit,
    onSaveSticker: () -> Unit,
    onShareFile: (String) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(CueDimens.spaceMd)) {
        StudioCard(
            modifier = Modifier.fillMaxWidth(),
            containerColor = CueColors.SurfaceSubtle,
            cornerRadius = CueDimens.radiusLg,
            contentPadding = CueDimens.spaceMd
        ) {
            Text(
                text = "AI 参与环节与声明",
                fontSize = CueTypography.cardTitleSize,
                lineHeight = CueTypography.cardTitleLine,
                fontWeight = CueTypography.titleWeight,
                color = CueColors.InkPrimary
            )
            Text(
                text = "AI 声明：${receipt.aiParticipation.declaration.label}",
                fontSize = CueTypography.noteSize,
                lineHeight = CueTypography.noteLine,
                color = CueColors.InkPrimary
            )
            Text(
                text = "最近一次编排引擎：${receipt.aiParticipation.lastPlanEngine}",
                fontSize = CueTypography.noteSize,
                lineHeight = CueTypography.noteLine,
                color = CueColors.InkSecondary
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "出现过的引擎（沿用「AI 决策说明」透明度面板真实引擎标签）",
                fontSize = CueTypography.noteSize,
                lineHeight = CueTypography.noteLine,
                fontWeight = CueTypography.emphasisWeight,
                color = CueColors.InkPrimary
            )
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                receipt.aiParticipation.engineLabels.forEach { engine -> CueTag(text = engine, status = CueStatus.INFO) }
                if (receipt.aiParticipation.engineLabels.isEmpty()) CueTag(text = "尚无引擎记录", status = CueStatus.NEUTRAL)
            }
            Spacer(modifier = Modifier.height(4.dp))
            Text("AI 改编汇总", fontSize = CueTypography.noteSize, lineHeight = CueTypography.noteLine, fontWeight = CueTypography.emphasisWeight, color = CueColors.InkPrimary)
            receipt.aiParticipation.adaptationSummary.forEach { item ->
                Text("· $item", fontSize = CueTypography.noteSize, lineHeight = CueTypography.noteLine, color = CueColors.InkSecondary)
            }
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "云端与数据流：${receipt.aiParticipation.cloud.summary}",
                fontSize = CueTypography.noteSize,
                lineHeight = CueTypography.noteLine,
                color = CueColors.InkSecondary
            )
            val leaving = receipt.aiParticipation.cloud.dataFlows.filter { it.leavesDevice }
            if (leaving.isNotEmpty()) {
                leaving.forEach { flow ->
                    Text("· ${flow.kind}［${flow.statusLabel}］${flow.evidence}", fontSize = CueTypography.noteSize, lineHeight = CueTypography.noteLine, color = CueColors.AccentAmberInk)
                }
            }
            Spacer(modifier = Modifier.height(4.dp))
            Text("参与环节（按成片片段）", fontSize = CueTypography.noteSize, lineHeight = CueTypography.noteLine, fontWeight = CueTypography.emphasisWeight, color = CueColors.InkPrimary)
            if (receipt.aiParticipation.processes.isEmpty()) {
                Text("（无启用片段）", fontSize = CueTypography.noteSize, color = CueColors.InkSecondary)
            } else {
                receipt.aiParticipation.processes.forEach { proc ->
                    Text(
                        text = "${proc.orderIndex}. ${proc.title}${if (proc.touchedCloud) "（涉及云端）" else ""}",
                        fontSize = CueTypography.noteSize,
                        lineHeight = CueTypography.noteLine,
                        fontWeight = CueTypography.emphasisWeight,
                        color = CueColors.InkPrimary
                    )
                    Text(
                        text = "引擎：${proc.engines.joinToString("、").ifBlank { "（无引擎记录）" }}",
                        fontSize = CueTypography.noteSize,
                        lineHeight = CueTypography.noteLine,
                        color = CueColors.InkSecondary
                    )
                    Text(
                        text = "改编：${proc.adaptations.joinToString("；")}",
                        fontSize = CueTypography.noteSize,
                        lineHeight = CueTypography.noteLine,
                        color = CueColors.InkSecondary
                    )
                }
            }
        }

        StudioCard(
            modifier = Modifier.fillMaxWidth(),
            containerColor = CueColors.SurfaceSubtle,
            cornerRadius = CueDimens.radiusLg,
            contentPadding = CueDimens.spaceMd
        ) {
            Text(
                text = "配乐与素材来源",
                fontSize = CueTypography.cardTitleSize,
                lineHeight = CueTypography.cardTitleLine,
                fontWeight = CueTypography.titleWeight,
                color = CueColors.InkPrimary
            )
            ReceiptInfoLine("素材来源", receipt.materialSourceLabel)
            ReceiptInfoLine("配乐", receipt.bgm.sourceLabel)
            ReceiptInfoLine("配乐版权提示", receipt.bgm.licenseNote)
            ReceiptInfoLine(
                "配乐信息",
                if (!receipt.bgm.customImported && receipt.bgm.trackCode == "NONE") {
                    "${receipt.bgm.displayName}（未使用背景音乐）"
                } else {
                    "${receipt.bgm.displayName}（${if (receipt.bgm.customImported) "外部导入" else "内置曲目"} · ${receipt.bgm.trackCode}" +
                        if (receipt.bgm.bpm > 0) " · ${receipt.bgm.bpm} BPM）" else "）"
                }
            )
        }

        StudioCard(
            modifier = Modifier.fillMaxWidth(),
            containerColor = if (receipt.mp4Metadata.embedded) CueColors.TintMintSoft else CueColors.AccentAmberSoft,
            borderColor = if (receipt.mp4Metadata.embedded) CueColors.AccentEmerald.copy(alpha = 0.3f) else CueColors.AccentAmber.copy(alpha = 0.35f),
            cornerRadius = CueDimens.radiusLg,
            contentPadding = CueDimens.spaceMd
        ) {
            Text(
                text = "MP4 元数据：${if (receipt.mp4Metadata.embedded) "已写入回执编号 + AI 辅助声明" else "未写入"}",
                fontSize = CueTypography.cardTitleSize,
                lineHeight = CueTypography.cardTitleLine,
                fontWeight = CueTypography.titleWeight,
                color = CueColors.InkPrimary
            )
            Text(
                text = receipt.mp4Metadata.note,
                fontSize = CueTypography.noteSize,
                lineHeight = CueTypography.noteLine,
                color = CueColors.InkSecondary
            )
            if (receipt.mp4Metadata.entries.isNotEmpty()) {
                Spacer(modifier = Modifier.height(4.dp))
                receipt.mp4Metadata.entries.forEach { entry ->
                    Text(
                        text = "${entry.key} = ${entry.value}",
                        fontSize = 10.sp,
                        lineHeight = 15.sp,
                        fontFamily = FontFamily.Monospace,
                        color = CueColors.InkPrimary
                    )
                }
            }
        }

        StudioCard(
            modifier = Modifier.fillMaxWidth(),
            containerColor = CueColors.SurfaceSubtle,
            cornerRadius = CueDimens.radiusLg,
            contentPadding = CueDimens.spaceMd
        ) {
            Text(
                text = "导出与分享",
                fontSize = CueTypography.cardTitleSize,
                lineHeight = CueTypography.cardTitleLine,
                fontWeight = CueTypography.titleWeight,
                color = CueColors.InkPrimary
            )
            Text(
                text = "导出 JSON（完整结构化 + 核验规则）、易读 TXT、Markdown 与可打印 HTML 四份文件到应用外部私有目录 Documents/CueLens/${CreationReceiptFileExporter.EXPORT_DIR_NAME}/。",
                fontSize = CueTypography.noteSize,
                lineHeight = CueTypography.noteLine,
                color = CueColors.InkSecondary
            )
            Text(
                text = "PDF 未直接生成：打开 HTML 后点击「打印 / 另存为 PDF」即可得到 PDF（无外链、无联网请求）。",
                fontSize = CueTypography.noteSize,
                lineHeight = CueTypography.noteLine,
                color = CueColors.InkSecondary
            )
            Spacer(modifier = Modifier.height(6.dp))
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(0.dp)
            ) {
                CueTextAction(text = "复制编号", onClick = onCopyReceiptNo, status = CueStatus.INFO)
                CueTextAction(text = "复制易读文本", onClick = onCopyPlainText, status = CueStatus.INFO)
                CueTextAction(text = "复制 JSON", onClick = onCopyJson, status = CueStatus.INFO)
            }
            Spacer(modifier = Modifier.height(4.dp))
            CueSecondaryButton(
                text = if (savingSticker) "正在生成编号贴纸…" else "保存回执编号贴纸到相册（1080×1080，文本编号，非二维码）",
                onClick = onSaveSticker,
                enabled = !savingSticker,
                icon = Icons.Outlined.Save,
                compact = true,
                modifier = Modifier.fillMaxWidth()
            )
            exportedFiles.forEach { path ->
                Spacer(modifier = Modifier.height(4.dp))
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = path.substringAfterLast('/').substringAfterLast('\\'),
                        fontSize = CueTypography.captionSize,
                        lineHeight = CueTypography.captionLine,
                        color = CueColors.AccentBlue,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    CueTextAction(
                        text = "分享",
                        onClick = { onShareFile(path) },
                        status = CueStatus.INFO
                    )
                }
            }
        }

        StudioCard(
            modifier = Modifier.fillMaxWidth(),
            containerColor = CueColors.SurfaceSubtle,
            cornerRadius = CueDimens.radiusLg,
            contentPadding = CueDimens.spaceMd
        ) {
            Text(
                text = "核验方式",
                fontSize = CueTypography.cardTitleSize,
                lineHeight = CueTypography.cardTitleLine,
                fontWeight = CueTypography.titleWeight,
                color = CueColors.InkPrimary
            )
            Text(
                text = "1. 取 JSON 的 content 对象，按 ${CreationReceiptBuilder.CANONICALIZATION}（键名升序、无多余空白）序列化为 UTF-8 后计算 SHA-256，应等于 contentHash。\n" +
                    "2. 核对 JSON 外层 receiptNo / generatedAt 与 content 内同名字段一致。\n" +
                    "3. 若 MP4 含 mdta 键 ${CreationReceiptBuilder.MP4_KEY_RECEIPT_NO}，其值应与 receiptNo 一致；${CreationReceiptBuilder.MP4_KEY_AI_DISCLOSURE} 为导出时冻结的 AI 辅助声明。\n" +
                    "4. 若 signature.signed=true：按 payloadSpec 构造「cuelens.receipt.sig.v1\\n回执编号\\ncontentHash」UTF-8 原文，用 publicKeySpki 还原 P-256 公钥，SHA256withECDSA 验证 DER 签名；SHA-256(SPKI DER) 应等于 publicKeyFingerprint。\n" +
                    "5. 旧版（schemaVersion 1）与未签名回执仅校验内容哈希；「验签」页签或纯函数 ReceiptSignatureVerifier.verify(json) 可一次完成全部校验，桌面可用 tools/verify_receipt.py。",
                fontSize = CueTypography.noteSize,
                lineHeight = CueTypography.noteLine,
                color = CueColors.InkSecondary
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "已知限制与口径",
                fontSize = CueTypography.cardTitleSize,
                lineHeight = CueTypography.cardTitleLine,
                fontWeight = CueTypography.titleWeight,
                color = CueColors.InkPrimary
            )
            receipt.limitations.forEach { note ->
                Text("· $note", fontSize = CueTypography.noteSize, lineHeight = CueTypography.noteLine, color = CueColors.InkSecondary)
            }
        }
    }
}

@Composable
private fun ReceiptInfoLine(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 1.dp)) {
        Text(
            text = "$label：",
            fontSize = CueTypography.noteSize,
            lineHeight = CueTypography.noteLine,
            fontWeight = CueTypography.emphasisWeight,
            color = CueColors.InkPrimary
        )
        Text(
            text = value,
            fontSize = CueTypography.noteSize,
            lineHeight = CueTypography.noteLine,
            color = CueColors.InkSecondary,
            modifier = Modifier.weight(1f)
        )
    }
}

// ---------------------------------------------------------------------------
// 页签 4：离线验签（内容哈希 + 数字签名 + 公钥指纹，兼容旧版回执）
// ---------------------------------------------------------------------------

@Composable
private fun ReceiptVerifyTab(
    currentReceiptJson: () -> String,
    input: String,
    onInputChange: (String) -> Unit,
    result: ReceiptFullVerificationResult?,
    verifying: Boolean,
    onVerify: (String) -> Unit,
    onClear: () -> Unit,
    onPasteClipboard: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(CueDimens.spaceMd)) {
        StudioCard(
            modifier = Modifier.fillMaxWidth(),
            containerColor = CueColors.SurfaceSubtle,
            cornerRadius = CueDimens.radiusLg,
            contentPadding = CueDimens.spaceMd
        ) {
            Text(
                text = "离线验签",
                fontSize = CueTypography.cardTitleSize,
                lineHeight = CueTypography.cardTitleLine,
                fontWeight = CueTypography.titleWeight,
                color = CueColors.InkPrimary
            )
            Text(
                text = "粘贴回执 JSON 全文，一次校验内容哈希 + 数字签名（ECDSA P-256）+ 公钥指纹；全程离线，不上传任何内容。" +
                    "旧版（schemaVersion 1）或未签名回执仅校验内容哈希并如实标注。",
                fontSize = CueTypography.noteSize,
                lineHeight = CueTypography.noteLine,
                color = CueColors.InkSecondary
            )
            Spacer(modifier = Modifier.height(6.dp))
            CueTextField(
                value = input,
                onValueChange = onInputChange,
                label = "回执 JSON",
                placeholder = "粘贴回执 JSON 全文（含 schema / contentHash / signature / content）…",
                minLines = 4,
                maxLines = 8,
                modifier = Modifier.fillMaxWidth()
            )
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(0.dp)
            ) {
                CueTextAction(text = "粘贴剪贴板", onClick = onPasteClipboard, status = CueStatus.INFO)
                CueTextAction(text = "填入当前回执", onClick = { onInputChange(currentReceiptJson()) }, status = CueStatus.INFO)
                CueTextAction(text = "清空", onClick = onClear, status = CueStatus.NEUTRAL)
            }
            Spacer(modifier = Modifier.height(4.dp))
            CuePrimaryButton(
                text = if (verifying) "正在验签…" else "开始验签",
                onClick = { onVerify(input) },
                enabled = !verifying && input.isNotBlank(),
                loading = verifying,
                icon = Icons.Outlined.Fingerprint,
                modifier = Modifier.fillMaxWidth()
            )
        }

        result?.let { ReceiptVerificationResultCard(it) }
    }
}

@Composable
private fun ReceiptVerificationResultCard(result: ReceiptFullVerificationResult) {
    val bannerStatus = when {
        result.fullyVerified -> CueStatus.SUCCESS
        !result.valid -> CueStatus.ERROR
        else -> CueStatus.WARNING
    }
    Column(verticalArrangement = Arrangement.spacedBy(CueDimens.spaceMd)) {
        CueStatusBanner(
            message = result.summaryLabel,
            status = bannerStatus,
            title = "验签结果"
        )
        StudioCard(
            modifier = Modifier.fillMaxWidth(),
            containerColor = CueColors.SurfaceSubtle,
            cornerRadius = CueDimens.radiusLg,
            contentPadding = CueDimens.spaceMd
        ) {
            ReceiptInfoLine("回执编号", result.receiptNo.ifBlank { "（未提供）" })
            ReceiptInfoLine("回执格式版本", "schemaVersion ${result.schemaVersion}")
            ReceiptInfoLine("内容哈希（SHA-256）", if (result.hashValid) "通过：content 规范 JSON 摘要与 contentHash 一致" else "失败：content 规范 JSON 摘要与 contentHash 不一致")
            ReceiptInfoLine(
                "数字签名",
                when (result.signatureStatus) {
                    ReceiptSignatureStatus.VALID -> "有效（${result.algorithm}）"
                    ReceiptSignatureStatus.INVALID -> "无效（详见失败原因）"
                    ReceiptSignatureStatus.UNSIGNED -> "未签名：${result.unsignedReason.ifBlank { "未提供原因" }}"
                    ReceiptSignatureStatus.LEGACY -> "旧版回执无签名字段，仅校验内容哈希"
                }
            )
            ReceiptInfoLine(
                "公钥指纹",
                when (result.fingerprintValid) {
                    true -> "一致（SHA-256(公钥 SPKI DER) 与声明值相同）"
                    false -> "不一致（详见失败原因）"
                    null -> "不适用（无签名）"
                }
            )
            if (result.keyOrigin.isNotBlank()) ReceiptInfoLine("密钥来源", result.keyOrigin)
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "声明 contentHash：",
                fontSize = CueTypography.noteSize,
                lineHeight = CueTypography.noteLine,
                fontWeight = CueTypography.emphasisWeight,
                color = CueColors.InkPrimary
            )
            SelectionContainer {
                Text(
                    text = result.declaredHash.ifBlank { "（未提供）" },
                    fontSize = 10.sp,
                    lineHeight = 15.sp,
                    fontFamily = FontFamily.Monospace,
                    color = CueColors.InkPrimary
                )
            }
            Text(
                text = "重算 contentHash：",
                fontSize = CueTypography.noteSize,
                lineHeight = CueTypography.noteLine,
                fontWeight = CueTypography.emphasisWeight,
                color = CueColors.InkPrimary
            )
            SelectionContainer {
                Text(
                    text = result.computedHash.ifBlank { "（无法计算）" },
                    fontSize = 10.sp,
                    lineHeight = 15.sp,
                    fontFamily = FontFamily.Monospace,
                    color = if (result.hashValid) CueColors.InkPrimary else CueColors.AccentCoral
                )
            }
            if (result.declaredFingerprint.isNotBlank() || result.computedFingerprint.isNotBlank()) {
                Text(
                    text = "公钥指纹（声明 / 重算）：",
                    fontSize = CueTypography.noteSize,
                    lineHeight = CueTypography.noteLine,
                    fontWeight = CueTypography.emphasisWeight,
                    color = CueColors.InkPrimary
                )
                SelectionContainer {
                    Text(
                        text = "${result.declaredFingerprint.ifBlank { "（未提供）" }}\n${result.computedFingerprint.ifBlank { "（无法计算）" }}",
                        fontSize = 10.sp,
                        lineHeight = 15.sp,
                        fontFamily = FontFamily.Monospace,
                        color = CueColors.InkPrimary
                    )
                }
            }
        }
        if (result.errors.isNotEmpty()) {
            StudioCard(
                modifier = Modifier.fillMaxWidth(),
                containerColor = CueColors.AccentAmberSoft,
                borderColor = CueColors.AccentAmber.copy(alpha = 0.35f),
                cornerRadius = CueDimens.radiusLg,
                contentPadding = CueDimens.spaceMd
            ) {
                Text(
                    text = "失败原因（${result.errors.size} 项）",
                    fontSize = CueTypography.cardTitleSize,
                    lineHeight = CueTypography.cardTitleLine,
                    fontWeight = CueTypography.titleWeight,
                    color = CueColors.InkPrimary
                )
                result.errors.forEach { err ->
                    Text("· $err", fontSize = CueTypography.noteSize, lineHeight = CueTypography.noteLine, color = CueColors.AccentAmberInk)
                }
            }
        }
        if (result.notes.isNotEmpty()) {
            StudioCard(
                modifier = Modifier.fillMaxWidth(),
                containerColor = CueColors.SurfaceSubtle,
                cornerRadius = CueDimens.radiusLg,
                contentPadding = CueDimens.spaceMd
            ) {
                Text(
                    text = "说明",
                    fontSize = CueTypography.cardTitleSize,
                    lineHeight = CueTypography.cardTitleLine,
                    fontWeight = CueTypography.titleWeight,
                    color = CueColors.InkPrimary
                )
                result.notes.forEach { note ->
                    Text("· $note", fontSize = CueTypography.noteSize, lineHeight = CueTypography.noteLine, color = CueColors.InkSecondary)
                }
            }
        }
    }
}
