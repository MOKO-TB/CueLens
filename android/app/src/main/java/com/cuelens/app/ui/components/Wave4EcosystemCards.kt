package com.cuelens.app.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Assessment
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cuelens.app.preset.RecipePreset
import com.cuelens.app.stats.ShootingStatsReport
import com.cuelens.app.ui.theme.CueColors
import com.cuelens.app.ui.theme.CueStatus

/**
 * 可复用「剪辑配方」预设卡片（LUT / 字幕样式 / 配乐 / 画幅 / 环境声床）。
 */
@Composable
fun RecipePresetCard(
    presets: List<RecipePreset>,
    onApplyPreset: (RecipePreset) -> Unit,
    onSaveCurrentAsPreset: () -> Unit,
    modifier: Modifier = Modifier
) {
    StudioCard(
        modifier = modifier.fillMaxWidth(),
        cornerRadius = 16.dp,
        containerColor = CueColors.CardSurface,
        borderColor = CueColors.BorderHairline,
        contentPadding = 12.dp
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                Icon(Icons.Outlined.BookmarkBorder, contentDescription = null, tint = CueColors.AccentBlue, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("剪辑配方预设", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = CueColors.InkPrimary)
            }
            Text(
                text = "保存当前",
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                color = CueColors.AccentBlue,
                modifier = Modifier.clickable { onSaveCurrentAsPreset() }
            )
        }
        Spacer(Modifier.height(8.dp))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(presets, key = { it.id }) { preset ->
                Column(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(CueColors.SurfaceMuted)
                        .clickable { onApplyPreset(preset) }
                        .padding(horizontal = 10.dp, vertical = 7.dp)
                ) {
                    Text(preset.name, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = CueColors.InkPrimary)
                    Text(
                        text = "${preset.colorLut.take(6)} · ${preset.bgmTrack.take(6)}",
                        fontSize = 9.sp,
                        color = CueColors.InkSecondary
                    )
                }
            }
        }
    }
}

/**
 * 创作成长统计面板（纯本机真实项目/素材数据 + Canvas 简洁横向条形图）。
 */
@Composable
fun ShootingStatsCard(
    report: ShootingStatsReport,
    modifier: Modifier = Modifier
) {
    StudioCard(
        modifier = modifier.fillMaxWidth(),
        cornerRadius = 16.dp,
        containerColor = CueColors.CardSurface,
        borderColor = CueColors.BorderHairline,
        contentPadding = 12.dp
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                Icon(Icons.Outlined.Assessment, contentDescription = null, tint = CueColors.AccentBlue, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("创作成长统计", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = CueColors.InkPrimary)
            }
            CueTag(text = "本机实测", status = CueStatus.NEUTRAL, showDot = false)
        }
        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            StatMiniBox("工程", "${report.totalProjects}", Modifier.weight(1f))
            StatMiniBox("成片率", "${report.completionRatePercent}%", Modifier.weight(1f))
            StatMiniBox("保留率", "${report.keepRatePercent}%", Modifier.weight(1f))
            StatMiniBox("时长/分", "${"%.1f".format(report.totalFootageMinutes)}", Modifier.weight(1f))
        }
        if (report.topShotTypes.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                report.topShotTypes.forEach { st ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(st.shotType, fontSize = 10.sp, color = CueColors.InkSecondary, modifier = Modifier.width(68.dp), maxLines = 1)
                        val barColor = CueColors.AccentBlue
                        Canvas(modifier = Modifier.weight(1f).height(6.dp)) {
                            drawRoundRect(
                                color = Color(0x2294A3B8),
                                size = size,
                                cornerRadius = CornerRadius(3f, 3f)
                            )
                            drawRoundRect(
                                color = barColor,
                                size = Size((size.width * st.ratio.coerceIn(0.05f, 1f)), size.height),
                                cornerRadius = CornerRadius(3f, 3f)
                            )
                        }
                        Text("${st.count}", fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = CueColors.InkPrimary, modifier = Modifier.width(22.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun StatMiniBox(label: String, value: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(CueColors.SurfaceMuted.copy(alpha = 0.7f))
            .padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(value, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = CueColors.InkPrimary)
        Text(label, fontSize = 9.sp, color = CueColors.InkSecondary)
    }
}
