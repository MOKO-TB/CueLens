package com.cuelens.app.ui.components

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
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cuelens.app.audio.AmbienceBedType
import com.cuelens.app.branding.ExportBrandingConfig
import com.cuelens.app.ui.theme.CueColors
import com.cuelens.app.ui.theme.CueStatus

/**
 * 成片质感包装卡片：封面排版工坊入口 + 片头/片尾/进度条开关 + 程序化环境声床合成。
 */
@Composable
fun BrandingAndAmbienceCard(
    brandingConfig: ExportBrandingConfig,
    activeAmbience: AmbienceBedType,
    onUpdateBranding: (ExportBrandingConfig) -> Unit,
    onSelectAmbience: (AmbienceBedType) -> Unit,
    onOpenCoverStudio: () -> Unit,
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
                Icon(Icons.Outlined.Image, contentDescription = null, tint = CueColors.AccentBlue, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("成片包装 · 封面与声床", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = CueColors.InkPrimary)
            }
            CueTag(text = "免版权·纯端侧", status = CueStatus.NEUTRAL, showDot = false)
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            ToggleChip("片头卡", brandingConfig.introCardEnabled) {
                onUpdateBranding(brandingConfig.copy(introCardEnabled = !brandingConfig.introCardEnabled))
            }
            ToggleChip("片尾卡", brandingConfig.outroCardEnabled) {
                onUpdateBranding(brandingConfig.copy(outroCardEnabled = !brandingConfig.outroCardEnabled))
            }
            ToggleChip("细线进度条", brandingConfig.progressBarEnabled) {
                onUpdateBranding(brandingConfig.copy(progressBarEnabled = !brandingConfig.progressBarEnabled))
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.GraphicEq, contentDescription = null, tint = CueColors.AccentBlue, modifier = Modifier.size(13.dp))
            Spacer(Modifier.width(4.dp))
            Text("环境声床（滤波粉红/棕噪）", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = CueColors.InkPrimary)
        }
        Spacer(Modifier.height(5.dp))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(AmbienceBedType.entries) { type ->
                val active = type == activeAmbience
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (active) CueColors.InkPrimary else CueColors.SurfaceMuted)
                        .clickable { onSelectAmbience(type) }
                        .padding(horizontal = 9.dp, vertical = 5.dp)
                ) {
                    Text(
                        text = type.label,
                        fontSize = 10.sp,
                        fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                        color = if (active) CueColors.OnInkPrimary else CueColors.InkPrimary,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        CueTonalButton(
            text = "打开封面排版工坊 (3:4 / 16:9)",
            onClick = onOpenCoverStudio,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
private fun ToggleChip(label: String, active: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(if (active) CueColors.AccentBlueSoft else CueColors.SurfaceMuted)
            .clickable { onClick() }
            .padding(horizontal = 10.dp, vertical = 5.dp)
    ) {
        Text(
            text = label,
            fontSize = 10.sp,
            fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
            color = if (active) CueColors.AccentBlue else CueColors.InkSecondary,
            maxLines = 1,
            softWrap = false
        )
    }
}
