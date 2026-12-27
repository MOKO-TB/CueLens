package com.cuelens.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cuelens.app.contextdirector.ContextActionType
import com.cuelens.app.contextdirector.ContextDirectorState
import com.cuelens.app.ui.theme.CueColors

/**
 * 取景页紧凑型「情境感知 · 现场剧情状态机」HUD 胶囊条。
 * 明确标注为端侧多传感规则融合（非 AI 模型）。
 */
@Composable
fun ContextDirectorStrip(
    state: ContextDirectorState,
    onActionClick: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val accent = when (state.actionType) {
        ContextActionType.MARK_HIGHLIGHT -> CueColors.AccentAmber
        ContextActionType.LOCK_WB_WARM -> Color(0xFFF59E0B)
        ContextActionType.SHOOT_DETAIL -> CueColors.AccentEmerald
        else -> CueColors.AccentBlue
    }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0xD90E1116))
            .border(1.dp, accent.copy(alpha = 0.55f), RoundedCornerShape(12.dp))
            .padding(horizontal = 10.dp, vertical = 7.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(accent.copy(alpha = 0.22f))
                    .padding(horizontal = 6.dp, vertical = 2.dp)
            ) {
                Text(
                    text = "幕${state.phaseProgressIndex + 1}/${state.totalPhases} · ${state.phaseDisplayLabel}",
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = accent,
                    maxLines = 1
                )
            }
            Text(
                text = "规则分 ${state.confidence}",
                fontSize = 10.sp,
                color = Color(0xB3FFFFFF),
                maxLines = 1
            )
            Spacer(modifier = Modifier.weight(1f))
            if (state.actionType != ContextActionType.NONE) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(accent)
                        .clickable { onActionClick() }
                        .padding(horizontal = 8.dp, vertical = 3.dp)
                ) {
                    Text(
                        text = state.actionType.buttonLabel,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFF0E1116),
                        maxLines = 1
                    )
                }
            }
            Icon(
                imageVector = Icons.Outlined.Close,
                contentDescription = "关闭情境感知",
                tint = Color(0xB3FFFFFF),
                modifier = Modifier
                    .size(16.dp)
                    .clickable { onDismiss() }
            )
        }
        Spacer(modifier = Modifier.height(3.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(
                imageVector = Icons.Outlined.AutoAwesome,
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(12.dp)
            )
            Text(
                text = state.suggestionText,
                fontSize = 11.sp,
                lineHeight = 14.sp,
                color = Color.White,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
        }
        if (state.evidenceChips.isNotEmpty()) {
            Spacer(modifier = Modifier.height(3.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                state.evidenceChips.forEach { chip ->
                    Text(
                        text = chip,
                        fontSize = 9.sp,
                        color = Color(0xCCFFFFFF),
                        maxLines = 1,
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .background(Color(0x26FFFFFF))
                            .padding(horizontal = 5.dp, vertical = 1.dp)
                    )
                }
            }
        }
    }
}
