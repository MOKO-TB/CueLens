package com.cuelens.app.ui.components

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.cuelens.app.clapper.ClapperboardLogic
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 全屏数字场记板弹窗：
 * 极简黑白斜纹翻板 + 精确毫秒时钟 + 镜号 / Take 计数 + 合成打板清脆声效与 1 帧白闪同步标记。
 */
@Composable
fun DigitalClapperboardDialog(
    projectTitle: String,
    sceneTitle: String,
    sceneIndex: Int,
    initialTake: Int = 1,
    onClapMarked: (noteTag: String, nextTake: Int) -> Unit,
    onDismiss: () -> Unit
) {
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    var take by remember { mutableIntStateOf(initialTake.coerceAtLeast(1)) }
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var flashActive by remember { mutableStateOf(false) }

    // 仅在场记板打开期间刷新毫秒时钟，关闭后零开销
    LaunchedEffect(Unit) {
        while (true) {
            nowMs = System.currentTimeMillis()
            delay(40L)
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(if (flashActive) Color.White else Color(0xFF0A0A0A))
                .padding(20.dp)
        ) {
            if (!flashActive) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .border(2.dp, Color.White, RoundedCornerShape(16.dp))
                        .clip(RoundedCornerShape(16.dp)),
                    verticalArrangement = Arrangement.SpaceBetween
                ) {
                    // 顶部黑白斜纹打板条
                    Canvas(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(54.dp)
                            .background(Color.White)
                    ) {
                        val stripeW = 46f
                        val h = size.height
                        var x = -h
                        while (x < size.width + h) {
                            val p = Path().apply {
                                moveTo(x, h)
                                lineTo(x + stripeW, h)
                                lineTo(x + stripeW + h * 0.55f, 0f)
                                lineTo(x + h * 0.55f, 0f)
                                close()
                            }
                            drawPath(p, color = Color(0xFF0A0A0A))
                            x += stripeW * 2f
                        }
                    }

                    // 中间信息区
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .padding(horizontal = 24.dp, vertical = 20.dp),
                        verticalArrangement = Arrangement.spacedBy(18.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "CUELENS DIGITAL SLATE",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFF94A3B8),
                                letterSpacing = 1.2.sp
                            )
                            Text(
                                text = "关闭",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = Color.White,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(Color(0xFF1E293B))
                                    .clickable { onDismiss() }
                                    .padding(horizontal = 12.dp, vertical = 5.dp)
                            )
                        }

                        // 工程与镜头标题
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(1.dp, Color(0xFF334155), RoundedCornerShape(10.dp))
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text("PROJECT / 项目", fontSize = 9.sp, color = Color(0xFF94A3B8), letterSpacing = 1.sp)
                            Text(
                                text = projectTitle.ifBlank { "随拍工程" },
                                fontSize = 20.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color.White,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(Modifier.height(4.dp))
                            Text("SCENE / 当前槽位", fontSize = 9.sp, color = Color(0xFF94A3B8), letterSpacing = 1.sp)
                            Text(
                                text = sceneTitle.ifBlank { "自由拍摄" },
                                fontSize = 15.sp,
                                color = Color(0xFFE2E8F0),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        // 大号镜号 & Take 计数器
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .border(1.dp, Color(0xFF334155), RoundedCornerShape(10.dp))
                                    .padding(vertical = 14.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Text("SCENE", fontSize = 10.sp, color = Color(0xFF94A3B8), letterSpacing = 1.sp)
                                Text(
                                    text = "%02d".format(sceneIndex.coerceIn(1, 99)),
                                    fontSize = 42.sp,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.Bold,
                                    color = Color.White
                                )
                            }
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .border(1.dp, Color(0xFF334155), RoundedCornerShape(10.dp))
                                    .padding(vertical = 14.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Text("TAKE", fontSize = 10.sp, color = Color(0xFF94A3B8), letterSpacing = 1.sp)
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                                    Text(
                                        text = "−",
                                        fontSize = 24.sp,
                                        color = Color(0xFFCBD5E1),
                                        modifier = Modifier.clickable { take = (take - 1).coerceAtLeast(1) }
                                    )
                                    Text(
                                        text = "%02d".format(take.coerceIn(1, 99)),
                                        fontSize = 42.sp,
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.Bold,
                                        color = Color.White
                                    )
                                    Text(
                                        text = "+",
                                        fontSize = 24.sp,
                                        color = Color(0xFFCBD5E1),
                                        modifier = Modifier.clickable { take = (take + 1).coerceAtMost(99) }
                                    )
                                }
                            }
                        }

                        // 毫秒同步时钟
                        Text(
                            text = ClapperboardLogic.formatTimecode(nowMs),
                            fontSize = 34.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFF34D399),
                            letterSpacing = 2.sp
                        )
                    }

                    // 底部打板触发区
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Color.White)
                            .clickable {
                                val currentTag = ClapperboardLogic.formatNoteTag(sceneIndex, take)
                                val nextTake = (take + 1).coerceAtMost(99)
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                scope.launch(Dispatchers.IO) { playSyntheticClapSound() }
                                scope.launch {
                                    flashActive = true
                                    delay(110L)
                                    flashActive = false
                                    take = nextTake
                                    onClapMarked(currentTag, nextTake)
                                }
                            }
                            .padding(vertical = 22.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                text = "打板 · 白闪 + 拍手声",
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFF0A0A0A)
                            )
                            Text(
                                text = "标记 ${ClapperboardLogic.formatSlateCode(sceneIndex, take)} 供多机位对齐",
                                fontSize = 11.sp,
                                color = Color(0xFF475569)
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun playSyntheticClapSound() {
    runCatching {
        val pcm = ClapperboardLogic.synthesizeClapPcm(120)
        val bufferBytes = pcm.size * 2
        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(ClapperboardLogic.SAMPLE_RATE_HZ)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setTransferMode(AudioTrack.MODE_STATIC)
            .setBufferSizeInBytes(bufferBytes)
            .build()
        track.write(pcm, 0, pcm.size)
        track.play()
        Thread.sleep(160L)
        track.stop()
        track.release()
    }
}
