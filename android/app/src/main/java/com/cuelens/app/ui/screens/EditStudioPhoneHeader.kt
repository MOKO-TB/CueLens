package com.cuelens.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Menu
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cuelens.app.ui.components.CuePrimaryButton
import com.cuelens.app.ui.theme.CueColors

/** 项目返回与导出常驻，次要导航收进更多菜单。 */
@Composable
internal fun EditStudioPhoneHeader(
    projectTitle: String,
    includedCount: Int,
    onOpenLanRelay: () -> Unit,
    onGoCamera: () -> Unit,
    onTriggerExport: () -> Unit,
    onOpenAiTransparency: () -> Unit,
    onMatchQuote: (() -> Unit)?,
    onReadCaptions: () -> Unit,
    onOpenGapReport: (() -> Unit)?,
    onGoProjects: () -> Unit = {},
    onGoAlbum: () -> Unit = {},
    navCollapsed: Boolean = true,
    onToggleNav: () -> Unit = {}
) {
    var showMenu by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        IconButton(
            onClick = onGoProjects,
            modifier = Modifier
                .size(48.dp)
                .semantics { contentDescription = "返回项目" }
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                contentDescription = null,
                tint = CueColors.InkPrimary
            )
        }
        Column(modifier = Modifier.weight(1f).padding(horizontal = 2.dp)) {
            Text(
                projectTitle,
                color = CueColors.InkPrimary,
                fontSize = 18.sp,
                lineHeight = 22.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                "$includedCount 段已入选",
                color = CueColors.InkSecondary,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                maxLines = 1
            )
        }
        CuePrimaryButton("导出", onClick = onTriggerExport, enabled = includedCount > 0)
        Box {
            IconButton(
                onClick = { showMenu = true },
                modifier = Modifier
                    .size(48.dp)
                    .semantics { contentDescription = "剪辑更多操作" }
            ) {
                Icon(Icons.Outlined.MoreVert, contentDescription = null, tint = CueColors.InkPrimary)
            }
            DropdownMenu(expanded = showMenu, onDismissRequest = { showMenu = false }) {
                if (onMatchQuote != null) {
                    DropdownMenuItem(
                        text = { Text("从原话找画面") },
                        onClick = {
                            showMenu = false
                            onMatchQuote()
                        }
                    )
                }
                DropdownMenuItem(
                    text = { Text("静音读字幕") },
                    onClick = {
                        showMenu = false
                        onReadCaptions()
                    },
                    enabled = includedCount > 0
                )
                if (onOpenGapReport != null) {
                    DropdownMenuItem(
                        text = { Text("拍摄清单") },
                        onClick = {
                            showMenu = false
                            onOpenGapReport()
                        }
                    )
                }
                DropdownMenuItem(
                    text = { Text("转相册") },
                    leadingIcon = { Icon(Icons.Outlined.PhotoLibrary, contentDescription = null) },
                    onClick = {
                        showMenu = false
                        onGoAlbum()
                    }
                )
                DropdownMenuItem(
                    text = { Text(if (navCollapsed) "展开导航" else "收起导航") },
                    leadingIcon = { Icon(Icons.Outlined.Menu, contentDescription = null) },
                    onClick = {
                        showMenu = false
                        onToggleNav()
                    }
                )
                DropdownMenuItem(
                    text = { Text("去拍摄") },
                    onClick = {
                        showMenu = false
                        onGoCamera()
                    }
                )
                DropdownMenuItem(
                    text = { Text("拍剪接力") },
                    onClick = {
                        showMenu = false
                        onOpenLanRelay()
                    }
                )
                DropdownMenuItem(
                    text = { Text("AI 决策说明") },
                    onClick = {
                        showMenu = false
                        onOpenAiTransparency()
                    }
                )
            }
        }
    }
}
