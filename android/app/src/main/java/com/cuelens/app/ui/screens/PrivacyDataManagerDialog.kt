package com.cuelens.app.ui.screens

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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AdminPanelSettings
import androidx.compose.material.icons.outlined.DeleteForever
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.cuelens.app.data.LocalDataCategory
import com.cuelens.app.data.LocalDataClearAction
import com.cuelens.app.privacy.CloudDataFlowCatalog
import com.cuelens.app.privacy.CloudDataSummary
import com.cuelens.app.privacy.CloudFlowStatus
import com.cuelens.app.privacy.PrivacyDataFlowBuilder
import com.cuelens.app.privacy.SensitiveCapabilityProbe
import com.cuelens.app.storage.RecycledClipItem
import com.cuelens.app.storage.StorageHealthReport
import com.cuelens.app.ui.components.CueAlertDialog
import com.cuelens.app.ui.components.StorageHealthAndTrashSection
import com.cuelens.app.ui.components.CueDialogTitle
import com.cuelens.app.ui.components.CuePrimaryButton
import com.cuelens.app.ui.components.CueSecondaryButton
import com.cuelens.app.ui.components.CueSectionHeader
import com.cuelens.app.ui.components.CueStatusBanner
import com.cuelens.app.ui.components.CueSwitchRow
import com.cuelens.app.ui.components.CueTag
import com.cuelens.app.ui.components.CueTextAction
import com.cuelens.app.ui.components.StudioCard
import com.cuelens.app.ui.theme.CueColors
import com.cuelens.app.ui.theme.CueDimens
import com.cuelens.app.ui.theme.CueStatus
import com.cuelens.app.ui.theme.CueTypography

/**
 * 「隐私与数据管理」面板：
 * 1) 云端数据流摘要（哪些操作上传什么、何时发生、去向、无 Key 时如何回退）；
 * 2) 本机存储的数据类别（真实扫描：位置、占用、数量）与局部清除；
 * 3) 全部本地数据清除（两步确认）。
 * 全部数据来自真实存储扫描与遥测记录，不做推测；API Key 如实说明存储位置与未加密事实。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PrivacyDataManagerDialog(
    cloudSummary: CloudDataSummary,
    isExporting: Boolean,
    isWiping: Boolean,
    message: String?,
    scanRevision: Int,
    /** 敏感信息脱敏（端侧像素启发式）总开关状态与切换回调（与设置页 / 剪辑台卡片同步）。 */
    sensitiveRedactionEnabled: Boolean = true,
    onToggleSensitiveRedaction: (Boolean) -> Unit = {},
    scanLocalData: suspend () -> List<LocalDataCategory>,
    onClear: (LocalDataClearAction) -> Unit,
    onWipeAll: () -> Unit,
    onDismissMessage: () -> Unit,
    onDismiss: () -> Unit,
    storageHealthReport: StorageHealthReport? = null,
    recycledItems: List<RecycledClipItem> = emptyList(),
    isCleaningStorage: Boolean = false,
    onRescanHealth: () -> Unit = {},
    onCleanOrphans: () -> Unit = {},
    onRestoreClip: (RecycledClipItem) -> Unit = {},
    onDeleteRecycledPermanently: (RecycledClipItem) -> Unit = {},
    onEmptyTrash: () -> Unit = {}
) {
    var categories by remember { mutableStateOf<List<LocalDataCategory>>(emptyList()) }
    var scanning by remember { mutableStateOf(true) }
    var scanTick by remember { mutableIntStateOf(0) }
    var pendingClear by remember { mutableStateOf<LocalDataClearAction?>(null) }
    var wipeStep by remember { mutableIntStateOf(0) }

    LaunchedEffect(scanRevision, scanTick) {
        scanning = true
        categories = runCatching { scanLocalData() }.getOrDefault(emptyList())
        scanning = false
    }

    // 局部清除确认
    pendingClear?.let { action ->
        CueAlertDialog(
            onDismissRequest = { pendingClear = null },
            icon = { androidx.compose.material3.Icon(Icons.Outlined.AdminPanelSettings, contentDescription = null, tint = CueColors.AccentBlue) },
            title = { CueDialogTitle(title = action.label) },
            text = {
                Text(
                    text = action.confirmText + " 此操作仅作用于本机，不可撤销。",
                    fontSize = CueTypography.bodySize,
                    lineHeight = CueTypography.bodyLine,
                    color = CueColors.InkSecondary
                )
            },
            confirmButton = {
                CuePrimaryButton(
                    text = "确认清除",
                    onClick = {
                        onClear(action)
                        pendingClear = null
                    }
                )
            },
            dismissButton = {
                CueTextAction(text = "取消", onClick = { pendingClear = null }, status = CueStatus.NEUTRAL)
            }
        )
    }

    // 全部清除：两步确认
    if (wipeStep > 0) {
        val second = wipeStep >= 2
        CueAlertDialog(
            onDismissRequest = { wipeStep = 0 },
            icon = {
                androidx.compose.material3.Icon(
                    Icons.Outlined.DeleteForever,
                    contentDescription = null,
                    tint = CueColors.AccentCoral
                )
            },
            title = { CueDialogTitle(title = if (second) "最后确认：删除全部本地数据？" else "全部本地数据清除（第 1 步 / 共 2 步）") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(CueDimens.spaceSm)) {
                    Text(
                        text = if (second) {
                            "再次确认：以下数据将被永久删除且无法恢复——全部项目与片段元数据、手动脱敏框、应用内保存的原片副本与导出成片、" +
                                "AI 配音、离线语音模型（内置模型下次使用时自动恢复）、体验反馈与对照评测、反馈校准、授权审计日志、遥测记录、导出回执索引、API Key（含本机 Keystore 密钥）与桌面小组件快照。" +
                                "系统相册中已导出到 Movies/CueLens 的成片由系统管理，不会被删除。"
                        } else {
                            "将删除应用私有存储中的全部数据：项目 / 片段元数据、原片副本、缩略图、导出成片、配音、离线模型、反馈、校准、授权日志、遥测、导出回执与 API Key（含本机 Keystore 密钥）。" +
                                "应用内保存的原片将被删除且无法恢复（系统相册中的成片不受影响）。是否继续？"
                        },
                        fontSize = CueTypography.bodySize,
                        lineHeight = CueTypography.bodyLine,
                        color = if (second) CueColors.AccentCoralInk else CueColors.InkPrimary
                    )
                    if (isExporting) {
                        Text(
                            text = "当前正在导出成片，请等待导出完成后再清除。",
                            fontSize = CueTypography.noteSize,
                            lineHeight = CueTypography.noteLine,
                            color = CueColors.AccentCoralInk
                        )
                    }
                }
            },
            confirmButton = {
                CuePrimaryButton(
                    text = if (second) "确认删除全部本地数据" else "继续",
                    enabled = !isExporting && !isWiping,
                    loading = isWiping,
                    onClick = { if (second) { wipeStep = 0; onWipeAll() } else wipeStep = 2 }
                )
            },
            dismissButton = {
                CueTextAction(text = "取消", onClick = { wipeStep = 0 }, status = CueStatus.NEUTRAL)
            }
        )
    }

    CueAlertDialog(
        onDismissRequest = onDismiss,
        title = {
            CueDialogTitle(
                title = "隐私与数据管理",
                subtitle = "本机数据一目了然：哪些留在本机、哪些可能上传、何时发生，以及如何清除"
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 520.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(CueDimens.spaceMd)
            ) {
                // 1) 云端数据摘要
                CueStatusBanner(
                    message = cloudSummary.headline,
                    status = if (cloudSummary.evidence.isEmpty()) CueStatus.SUCCESS else CueStatus.WARNING,
                    title = "云端数据流摘要"
                )
                Text(
                    text = cloudSummary.apiKeyStorageNote,
                    fontSize = CueTypography.noteSize,
                    lineHeight = CueTypography.noteLine,
                    color = CueColors.InkSecondary
                )

                // 1.5) 敏感信息脱敏开关（端侧像素启发式，与「设置 → 隐私脱敏」及剪辑台卡片同步）
                StudioCard(
                    modifier = Modifier.fillMaxWidth(),
                    cornerRadius = CueDimens.radiusLg,
                    containerColor = CueColors.SurfaceSubtle,
                    contentPadding = 12.dp
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = SensitiveCapabilityProbe.DISPLAY_NAME,
                                fontSize = CueTypography.cardTitleSize,
                                lineHeight = CueTypography.cardTitleLine,
                                fontWeight = CueTypography.titleWeight,
                                color = CueColors.InkPrimary,
                                modifier = Modifier.weight(1f)
                            )
                            CueTag(
                                text = if (sensitiveRedactionEnabled) "已开启" else "已关闭",
                                status = if (sensitiveRedactionEnabled) CueStatus.SUCCESS else CueStatus.NEUTRAL
                            )
                        }
                        CueSwitchRow(
                            title = "启用敏感信息脱敏",
                            subtitle = "在自动路人脱敏与手动打码框之外，自动打码疑似 车牌 / 门牌·地址文本 / 证件 / 手机屏幕通知·聊天界面。" +
                                "纯 Kotlin 像素启发式、离线运行、不上传画面帧；不含 OCR / 文本识别模型（读不出具体文字），可能误报或漏检，请人工核对，误报可删、漏检用模板 / 手绘框补打。" +
                                "关闭后自动敏感框不参与预览与导出，已保存结果与手动 / 模板框保留。",
                            checked = sensitiveRedactionEnabled,
                            onCheckedChange = onToggleSensitiveRedaction
                        )
                        Text(
                            text = SensitiveCapabilityProbe.MODEL_PROBE_NOTE,
                            fontSize = CueTypography.noteSize,
                            lineHeight = CueTypography.noteLine,
                            color = CueColors.InkSecondary
                        )
                        Text(
                            text = SensitiveCapabilityProbe.BOUNDARY_NOTE,
                            fontSize = CueTypography.noteSize,
                            lineHeight = CueTypography.noteLine,
                            color = CueColors.InkSecondary
                        )
                    }
                }

                // 2) 云端数据流明细
                CueSectionHeader(title = "哪些操作会上传什么、何时发生")
                CloudDataFlowCatalog.items.forEach { item ->
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(CueDimens.radiusMd))
                            .padding(vertical = 2.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CueTag(text = item.status.displayName, status = item.status.cueStatus(), showDot = false)
                            Spacer(modifier = Modifier.width(CueDimens.spaceSm))
                            Text(
                                text = item.operation,
                                fontSize = CueTypography.captionSize,
                                lineHeight = CueTypography.captionLine,
                                fontWeight = CueTypography.emphasisWeight,
                                color = CueColors.InkPrimary
                            )
                        }
                        Text(
                            text = "内容：${item.payload}",
                            fontSize = CueTypography.noteSize,
                            lineHeight = CueTypography.noteLine,
                            color = CueColors.InkSecondary
                        )
                        Text(
                            text = "时机：${item.trigger}",
                            fontSize = CueTypography.noteSize,
                            lineHeight = CueTypography.noteLine,
                            color = CueColors.InkSecondary
                        )
                        Text(
                            text = "去向：${item.destination}",
                            fontSize = CueTypography.noteSize,
                            lineHeight = CueTypography.noteLine,
                            color = CueColors.InkSecondary
                        )
                        Text(
                            text = "离线替代：${item.localFallback}",
                            fontSize = CueTypography.noteSize,
                            lineHeight = CueTypography.noteLine,
                            color = CueColors.InkSecondary
                        )
                    }
                }

                // 2.5) 存储体检（孤儿清理）与 30 天安全回收站
                CueSectionHeader(title = "存储体检与安全回收站")
                StorageHealthAndTrashSection(
                    report = storageHealthReport,
                    recycledItems = recycledItems,
                    isBusy = isCleaningStorage,
                    onRescanHealth = onRescanHealth,
                    onCleanOrphans = onCleanOrphans,
                    onRestoreClip = onRestoreClip,
                    onDeleteRecycledPermanently = onDeleteRecycledPermanently,
                    onEmptyTrash = onEmptyTrash
                )

                // 3) 本机数据类别
                val totalBytes = remember(categories) { categories.sumOf { it.sizeBytes } }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CueSectionHeader(
                        title = "本机存储的数据类别",
                        modifier = Modifier.weight(1f)
                    )
                    CueTextAction(text = "重新扫描", onClick = { scanTick++ }, status = CueStatus.INFO)
                }
                Text(
                    text = "合计约 ${PrivacyDataFlowBuilder.formatBytes(totalBytes)}（不含数据库内遥测表；系统相册成片不在此列）",
                    fontSize = CueTypography.noteSize,
                    lineHeight = CueTypography.noteLine,
                    color = CueColors.InkSecondary
                )
                if (scanning && categories.isEmpty()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(modifier = Modifier.width(CueDimens.iconSizeSm), strokeWidth = 2.dp)
                        Spacer(modifier = Modifier.width(CueDimens.spaceSm))
                        Text("正在扫描本机存储…", fontSize = CueTypography.captionSize, color = CueColors.InkSecondary)
                    }
                }
                categories.forEach { category ->
                    StudioCard(
                        modifier = Modifier.fillMaxWidth(),
                        cornerRadius = CueDimens.radiusMd,
                        containerColor = CueColors.SurfaceSubtle,
                        contentPadding = CueDimens.spaceMd
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(CueDimens.spaceXs)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = category.title,
                                        fontSize = CueTypography.cardTitleSize,
                                        lineHeight = CueTypography.cardTitleLine,
                                        fontWeight = CueTypography.titleWeight,
                                        color = CueColors.InkPrimary
                                    )
                                    Text(
                                        text = listOfNotNull(
                                            if (category.sizeBytes > 0L) PrivacyDataFlowBuilder.formatBytes(category.sizeBytes) else null,
                                            category.countLabel.ifBlank { null }
                                        ).joinToString(" · "),
                                        fontSize = CueTypography.captionSize,
                                        lineHeight = CueTypography.captionLine,
                                        color = CueColors.AccentBlue
                                    )
                                }
                                if (category.clearAction != null) {
                                    Spacer(modifier = Modifier.width(CueDimens.spaceSm))
                                    FlowRow(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                        CueTextAction(
                                            text = category.clearAction.label,
                                            onClick = { pendingClear = category.clearAction },
                                            status = CueStatus.ERROR
                                        )
                                    }
                                }
                            }
                            Text(
                                text = "位置：${category.location}",
                                fontSize = CueTypography.noteSize,
                                lineHeight = CueTypography.noteLine,
                                color = CueColors.InkSecondary
                            )
                            Text(
                                text = category.detail,
                                fontSize = CueTypography.noteSize,
                                lineHeight = CueTypography.noteLine,
                                color = CueColors.InkSecondary
                            )
                        }
                    }
                }

                // 4) 全部清除
                Spacer(modifier = Modifier.height(CueDimens.spaceXs))
                CueSecondaryButton(
                    text = if (isWiping) "正在清除全部本地数据…" else "全部本地数据清除…（需两次确认）",
                    onClick = { wipeStep = 1 },
                    destructive = true,
                    enabled = !isExporting && !isWiping,
                    icon = Icons.Outlined.DeleteForever,
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    text = "全部清除 = 项目与片段元数据 + 应用内原片副本 / 缩略图 / 配音 / 导出成片 + 离线模型 + 反馈 / 校准 / 授权日志 / 遥测 / 导出回执 + API Key（含 Keystore 密钥）。系统相册中的成片不受影响。",
                    fontSize = CueTypography.noteSize,
                    lineHeight = CueTypography.noteLine,
                    color = CueColors.InkSecondary
                )

                message?.let { msg ->
                    CueStatusBanner(
                        message = msg,
                        status = CueStatus.SUCCESS,
                        actionLabel = "知道了",
                        onAction = onDismissMessage
                    )
                }
            }
        },
        confirmButton = {
            CuePrimaryButton(text = "完成", onClick = onDismiss)
        }
    )
}

private fun CloudFlowStatus.cueStatus(): CueStatus = when (this) {
    CloudFlowStatus.NEVER -> CueStatus.SUCCESS
    CloudFlowStatus.ON_USER_ACTION_WITH_KEY -> CueStatus.WARNING
    CloudFlowStatus.DOWNLOAD_ONLY -> CueStatus.INFO
    CloudFlowStatus.LAN_ONLY -> CueStatus.NEUTRAL
}
