package com.cuelens.app.ui.components

import android.Manifest
import android.content.Context
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.RateReview
import androidx.compose.material.icons.outlined.SaveAlt
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cuelens.app.ui.theme.CueColors
import com.cuelens.app.ui.theme.CueDimens
import com.cuelens.app.ui.theme.CueStatus
import com.cuelens.app.ui.theme.CueTypography
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class PrivacyAccessType(
    val title: String,
    val subtitle: String,
    val bullets: List<String>
) {
    CAMERA_MIC(
        title = "请求相机与麦克风安全访问",
        subtitle = "用于现场取景录像、实时 AI 景别评估与同步口述场记。",
        bullets = listOf(
            "原始视频与收音仅保存在本地应用沙盒，绝不自动上传原始素材",
            "实时 AI 看图导演仅发送低分辨率抽帧摘要（可随时关闭）",
            "可随时在系统设置中撤回相机/麦克风授权"
        )
    ),
    GALLERY_MEDIA(
        title = "请求相册媒体安全访问",
        subtitle = "用于导入你主动勾选的照片与视频进行混剪、语音听写或定格创作。",
        bullets = listOf(
            "使用系统级照片选择器/最小权限，仅读取你本次选中的文件",
            "端侧自动识别路人人脸，公开导出默认开启模糊脱敏保护",
            "导入过程全部离线完成，不扫描其他无关相册目录"
        )
    ),
    AUDIO_PICKER(
        title = "请求本地音乐文件访问",
        subtitle = "用于导入自定义本地配乐并执行端侧 BPM 节拍对齐。",
        bullets = listOf(
            "仅读取你选择的单首音频文件进行本地节拍与响度分析",
            "不会检索通讯录、通话记录或其他个人隐私文档"
        )
    ),
    GALLERY_EXPORT(
        title = "允许写入系统相册导出成片",
        subtitle = "将已剪辑并核对的成片 MP4 写入设备公共相册（Movies/CueLens）。",
        bullets = listOf(
            "按你的隐私设置（私密 / 好友 / 公开）同步附加 AI 辅助声明",
            "若启用「路人脱敏」，导出帧将在本地完成人脸打码后才落盘"
        )
    ),
    FEEDBACK_PANEL(
        title = "邀请参与体验反馈与对照评测（仅存本机）",
        subtitle = "用 1 分钟记录这次拍摄剪辑体验，为比赛「真实验证」留下可导出的匿名证据。",
        bullets = listOf(
            "反馈与对照记录只保存在本机应用私有存储，不会自动上传或同步",
            "自动附带的信息仅有设备型号、Android 版本、是否配置 Key 与本机导出统计，不含姓名、账号、路径",
            "只有你主动点击「导出」才会生成脱敏 CSV / Markdown；可随时一键清除"
        )
    )
}

object PrivacyConsentStore {
    private const val PREF_NAME = "cuelens_privacy_consent"
    private const val KEY_TS_PREFIX = "consented_ts_"

    fun hasConsented(context: Context, type: PrivacyAccessType): Boolean {
        return context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .getLong(KEY_TS_PREFIX + type.name, 0L) > 0L
    }

    fun recordConsent(context: Context, type: PrivacyAccessType) {
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit()
            .putLong(KEY_TS_PREFIX + type.name, System.currentTimeMillis())
            .apply()
    }

    fun resetAllConsents(context: Context) {
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .apply()
    }

    fun getAuditSummaryLines(context: Context): List<String> {
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        val fmt = SimpleDateFormat("MM-dd HH:mm", Locale.US)
        return PrivacyAccessType.entries.map { t ->
            val ts = prefs.getLong(KEY_TS_PREFIX + t.name, 0L)
            if (ts > 0L) {
                "✓ ${t.title.removePrefix("请求").removePrefix("允许")}（已于 ${fmt.format(Date(ts))} 确认）"
            } else {
                "○ ${t.title.removePrefix("请求").removePrefix("允许")}（下次访问前弹出提示）"
            }
        }
    }

    fun galleryRuntimePermissions(): Array<String> {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            arrayOf(
                Manifest.permission.READ_MEDIA_VIDEO,
                Manifest.permission.READ_MEDIA_IMAGES
            )
        } else if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.S_V2) {
            arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
        } else {
            emptyArray()
        }
    }
}

/**
 * 统一的隐私前置同意弹窗。
 *
 * @param confirmText 主按钮文案（默认「允许访问」；体验反馈邀请可改为「参与并打开面板」）
 * @param dismissText 次按钮文案（默认「暂不允许」；体验反馈邀请可改为「不再提示」）
 * @param onDismiss 点击弹窗外部 / 返回键时的回调；为 null 时与 [onDeny] 相同
 */
@Composable
fun PrivacyAccessConsentDialog(
    type: PrivacyAccessType,
    onAllow: () -> Unit,
    onDeny: () -> Unit,
    confirmText: String = "允许访问",
    dismissText: String = "暂不允许",
    onDismiss: (() -> Unit)? = null
) {
    val icon: ImageVector = when (type) {
        PrivacyAccessType.CAMERA_MIC -> Icons.Outlined.Videocam
        PrivacyAccessType.GALLERY_MEDIA -> Icons.Outlined.PhotoLibrary
        PrivacyAccessType.AUDIO_PICKER -> Icons.Outlined.MusicNote
        PrivacyAccessType.GALLERY_EXPORT -> Icons.Outlined.SaveAlt
        PrivacyAccessType.FEEDBACK_PANEL -> Icons.Outlined.RateReview
    }
    CueAlertDialog(
        onDismissRequest = { (onDismiss ?: onDeny)() },
        icon = {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(CueColors.AccentBlueSoft),
                contentAlignment = Alignment.Center
            ) {
                Icon(icon, contentDescription = null, tint = CueColors.AccentBlue, modifier = Modifier.size(22.dp))
            }
        },
        title = {
            CueDialogTitle(title = type.title)
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(type.subtitle, fontSize = CueTypography.captionSize, lineHeight = CueTypography.captionLine, color = CueColors.InkSecondary)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(CueDimens.radiusMd))
                        .background(CueColors.SurfaceMuted)
                        .padding(CueDimens.spaceMd),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    type.bullets.forEach { bullet ->
                        Row(verticalAlignment = Alignment.Top) {
                            Icon(
                                Icons.Outlined.Shield,
                                contentDescription = null,
                                tint = CueColors.AccentEmerald,
                                modifier = Modifier
                                    .padding(top = 2.dp)
                                    .size(13.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(bullet, fontSize = CueTypography.noteSize, lineHeight = CueTypography.noteLine, color = CueColors.InkPrimary)
                        }
                    }
                }
            }
        },
        confirmButton = {
            CuePrimaryButton(text = confirmText, onClick = onAllow)
        },
        dismissButton = {
            CueTextAction(text = dismissText, onClick = onDeny, status = CueStatus.NEUTRAL)
        }
    )
}
