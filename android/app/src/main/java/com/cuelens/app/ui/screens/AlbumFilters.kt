package com.cuelens.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cuelens.app.data.ClipEntity
import com.cuelens.app.model.ShotType
import com.cuelens.app.ui.theme.CueColors

internal enum class AlbumView(val label: String) {
    ALL("全部素材"), PROJECT("当前项目"), UNIFIED("语句定位")
}

internal enum class EditFilter(val label: String) {
    ALL("全部"), INCLUDED("已入剪"), EXCLUDED("未入剪")
}

internal enum class AlbumFilter(val label: String) {
    ALL("筛选"), HIGH_QUALITY("高质精选"), WITH_VOICE("有场记"),
    WIDE("远景"), MEDIUM("中景"), CLOSE_UP("特写")
}

// Apply scope before ranking. Each clip's edit flag belongs to its own project.
internal fun ClipEntity.matchesAlbum(
    view: AlbumView, activeProjectId: Long?, edit: EditFilter, filter: AlbumFilter
): Boolean {
    if (view == AlbumView.PROJECT && projectId != activeProjectId) return false
    if (edit != EditFilter.ALL && includeInEdit != (edit == EditFilter.INCLUDED)) return false
    return when (filter) {
        AlbumFilter.ALL -> true
        AlbumFilter.HIGH_QUALITY -> sharpnessScore >= 60 && stabilityScore >= 60
        AlbumFilter.WITH_VOICE -> voiceNote.isNotBlank()
        AlbumFilter.WIDE -> ShotType.fromNameSafe(userShotType ?: shotType) == ShotType.WIDE
        AlbumFilter.MEDIUM -> ShotType.fromNameSafe(userShotType ?: shotType) == ShotType.MEDIUM
        AlbumFilter.CLOSE_UP -> ShotType.fromNameSafe(userShotType ?: shotType) == ShotType.CLOSE_UP
    }
}

@Composable
internal fun AlbumScopeBar(view: AlbumView, onChange: (AlbumView) -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp))
        .background(CueColors.SurfaceMuted).padding(3.dp).selectableGroup()) {
        AlbumView.entries.forEach { mode ->
            val active = mode == view
            Box(Modifier.weight(1f).heightIn(min = 48.dp).clip(RoundedCornerShape(15.dp))
                .background(if (active) CueColors.InkPrimary else CueColors.SurfaceMuted)
                .selectable(active, role = Role.Tab) { onChange(mode) }
                .padding(vertical = 6.dp), contentAlignment = Alignment.Center) {
                Text(mode.label, fontSize = 13.sp, lineHeight = 18.sp,
                    color = if (active) CueColors.OnInkPrimary else CueColors.InkSecondary,
                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium)
            }
        }
    }
}

@Composable
internal fun AlbumEditFilters(
    edit: EditFilter, filter: AlbumFilter,
    onEdit: (EditFilter) -> Unit, onFilter: (AlbumFilter) -> Unit
) {
    var open by remember { mutableStateOf(false) }
    val editOptions: @Composable (Modifier) -> Unit = { modifier ->
        Row(modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            EditFilter.entries.forEach { option ->
                val active = edit == option
                Box(Modifier.weight(1f).heightIn(min = 48.dp).clip(RoundedCornerShape(16.dp))
                    .selectable(active, role = Role.RadioButton) { onEdit(option) },
                    contentAlignment = Alignment.Center) {
                    Text(option.label, Modifier.clip(RoundedCornerShape(12.dp))
                        .background(if (active) CueColors.AccentBlueSoft else CueColors.BgCanvas)
                        .padding(horizontal = 5.dp, vertical = 7.dp),
                        fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                        fontSize = 13.sp, lineHeight = 18.sp,
                        color = if (active) CueColors.AccentBlue else CueColors.InkSecondary)
                }
            }
        }
    }
    val typeMenu: @Composable () -> Unit = {
        Box {
            TextButton(
                onClick = { open = true },
                modifier = Modifier.heightIn(min = 48.dp).semantics {
                    stateDescription = if (filter == AlbumFilter.ALL) "不限类型" else "当前筛选：${filter.label}"
                },
                contentPadding = PaddingValues(horizontal = 5.dp)
            ) {
                val tint = if (filter == AlbumFilter.ALL) CueColors.InkPrimary else CueColors.AccentBlue
                Icon(Icons.Outlined.Tune, null, Modifier.size(17.dp), tint = tint)
                Spacer(Modifier.width(4.dp))
                val shortLabel = when (filter) {
                    AlbumFilter.HIGH_QUALITY -> "精选"
                    AlbumFilter.WITH_VOICE -> "场记"
                    else -> filter.label
                }
                Text(shortLabel, fontSize = 13.sp, color = tint)
            }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }, containerColor = CueColors.CardSurface) {
                AlbumFilter.entries.forEach { option ->
                    DropdownMenuItem(
                        text = { Text(if (option == AlbumFilter.ALL) "不限类型" else option.label, color = CueColors.InkPrimary) },
                        trailingIcon = {
                            if (option == filter) Icon(Icons.Outlined.Check, "已选中", tint = CueColors.AccentBlue)
                        },
                        onClick = { open = false; onFilter(option) }
                    )
                }
            }
        }
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (stackAlbumFilters(maxWidth.value, LocalDensity.current.fontScale)) {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
                editOptions(Modifier.fillMaxWidth())
                typeMenu()
            }
        } else {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                editOptions(Modifier.weight(1f))
                typeMenu()
            }
        }
    }
}

// 三个单选项和类型菜单，按实际可用宽度判断，避免大字体下单字换行。
internal fun stackAlbumFilters(widthDp: Float, fontScale: Float): Boolean =
    widthDp < 84f + 194f * fontScale.coerceAtLeast(1f)
