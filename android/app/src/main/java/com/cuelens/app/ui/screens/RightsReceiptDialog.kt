package com.cuelens.app.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.cuelens.app.cloud.RightsReceiptBuilder
import com.cuelens.app.model.RightsAttributionReceipt
import com.cuelens.app.ui.components.CueAlertDialog
import com.cuelens.app.ui.components.CueDialogTitle
import com.cuelens.app.ui.components.CuePrimaryButton
import com.cuelens.app.ui.components.CueStatusBanner
import com.cuelens.app.ui.components.CueTag
import com.cuelens.app.ui.components.CueTextAction
import com.cuelens.app.ui.components.StudioCard
import com.cuelens.app.ui.theme.CueColors
import com.cuelens.app.ui.theme.CueDimens
import com.cuelens.app.ui.theme.CueStatus
import com.cuelens.app.ui.theme.CueTypography

/**
 * 素材授权、隐私保护范围与 AI 辅助改动透明披露回执弹窗。
 */
@Composable
fun RightsReceiptDialog(
    receipt: RightsAttributionReceipt,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var copied by remember { mutableStateOf(false) }

    CueAlertDialog(
        onDismissRequest = onDismiss,
        title = {
            CueDialogTitle(
                title = "素材权益与 AI 改动披露单",
                icon = Icons.Outlined.VerifiedUser,
                iconTint = CueColors.AccentEmerald
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 440.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                StudioCard(modifier = Modifier.fillMaxWidth(), containerColor = CueColors.AccentBlueSoft, borderColor = CueColors.AccentBlue.copy(alpha = 0.3f), cornerRadius = CueDimens.radiusLg, contentPadding = CueDimens.spaceMd) {
                    Text(
                        text = "当前分享范围：${receipt.sharingScope.displayName}",
                        fontSize = CueTypography.bodySize,
                        lineHeight = CueTypography.bodyLine,
                        fontWeight = CueTypography.titleWeight,
                        color = CueColors.AccentBlue
                    )
                    Text(
                        text = receipt.sharingScope.summary,
                        fontSize = CueTypography.noteSize,
                        lineHeight = CueTypography.noteLine,
                        color = CueColors.InkSecondary
                    )
                }

                StudioCard(modifier = Modifier.fillMaxWidth(), containerColor = CueColors.SurfaceSubtle, cornerRadius = CueDimens.radiusLg, contentPadding = CueDimens.spaceMd) {
                    Text("素材来源构成", fontSize = CueTypography.cardTitleSize, lineHeight = CueTypography.cardTitleLine, fontWeight = CueTypography.titleWeight, color = CueColors.InkPrimary)
                    Text(
                        text = "• 现场原创实拍：${receipt.originalClipCount} 段\n" +
                            "• 相册导入视频：${receipt.importedClipCount} 段\n" +
                            "• 照片 Ken Burns 运镜：${receipt.photoMotionCount} 段\n" +
                            "• 风格化创意定格：${receipt.aiStylizedCount} 段",
                        fontSize = CueTypography.noteSize,
                        lineHeight = CueTypography.noteLine,
                        color = CueColors.InkSecondary
                    )
                }

                StudioCard(modifier = Modifier.fillMaxWidth(), containerColor = CueColors.SurfaceSubtle, cornerRadius = CueDimens.radiusLg, contentPadding = CueDimens.spaceMd) {
                    Text("音乐版权与隐私保护", fontSize = CueTypography.cardTitleSize, lineHeight = CueTypography.cardTitleLine, fontWeight = CueTypography.titleWeight, color = CueColors.InkPrimary)
                    Text(receipt.bgmLicenseNote, fontSize = CueTypography.noteSize, lineHeight = CueTypography.noteLine, color = CueColors.InkSecondary)
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        CueTag(
                            text = if (receipt.passerbyBlurEnabled) "路人脱敏已启用" else "路人脱敏未开启",
                            status = if (receipt.passerbyBlurEnabled) CueStatus.SUCCESS else CueStatus.WARNING
                        )
                        CueTag(
                            text = "事实核对 ${receipt.verifiedFactCount}/${receipt.totalFactCount}",
                            status = CueStatus.INFO
                        )
                    }
                }

                StudioCard(modifier = Modifier.fillMaxWidth(), containerColor = CueColors.SurfaceSubtle, cornerRadius = CueDimens.radiusLg, contentPadding = CueDimens.spaceMd) {
                    Text("AI 辅助修改透明清单", fontSize = CueTypography.cardTitleSize, lineHeight = CueTypography.cardTitleLine, fontWeight = CueTypography.titleWeight, color = CueColors.InkPrimary)
                    receipt.aiModifications.forEach { mod ->
                        Text("✓ $mod", fontSize = CueTypography.noteSize, lineHeight = CueTypography.noteLine, color = CueColors.InkSecondary)
                    }
                }

                if (copied) {
                    CueStatusBanner(message = "已复制完整合规声明文本到剪贴板", status = CueStatus.SUCCESS)
                }
            }
        },
        confirmButton = {
            CuePrimaryButton(
                text = "复制合规声明",
                icon = Icons.Outlined.ContentCopy,
                onClick = {
                    val txt = RightsReceiptBuilder.formatShareableDisclosureText(receipt)
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    cm?.setPrimaryClip(ClipData.newPlainText("CueLens Attribution", txt))
                    copied = true
                }
            )
        },
        dismissButton = {
            CueTextAction(text = "关闭", onClick = onDismiss, status = CueStatus.NEUTRAL)
        }
    )
}
