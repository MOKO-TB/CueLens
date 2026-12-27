package com.cuelens.app.ui.components

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cuelens.app.model.LanPeerDevice
import com.cuelens.app.sync.DirectorCameraStatus
import com.cuelens.app.sync.DirectorCommand
import com.cuelens.app.sync.DirectorCommandType
import com.cuelens.app.sync.DirectorMonitorClient
import com.cuelens.app.ui.theme.CueColors
import com.cuelens.app.ui.theme.CueDimens
import com.cuelens.app.ui.theme.CueTypography
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 局域网双机实时「无线导演监视器」遥控监看面板（嵌入 LanRelayDialog 的第三个标签页）。
 */
@Composable
fun DirectorMonitorPanel(
    discoveredPeers: List<LanPeerDevice>,
    onStartDiscovery: () -> Unit,
    modifier: Modifier = Modifier
) {
    val scope = rememberCoroutineScope()
    var hostInput by remember { mutableStateOf("192.168.1.") }
    var portInput by remember { mutableStateOf("") }
    var pinInput by remember { mutableStateOf("") }
    var whisperInput by remember { mutableStateOf("") }

    var isMonitoring by remember { mutableStateOf(false) }
    var latestStatus by remember { mutableStateOf<DirectorCameraStatus?>(null) }
    var previewBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var feedbackNote by remember { mutableStateOf("在机位手机取景页开启「监看」后，填入地址与 4 位 PIN 即可实时监看") }

    DisposableEffect(Unit) {
        onDispose {
            previewBitmap?.recycle()
            previewBitmap = null
        }
    }

    LaunchedEffect(isMonitoring, hostInput, portInput, pinInput) {
        val port = portInput.toIntOrNull() ?: 0
        if (!isMonitoring || hostInput.isBlank() || port <= 0 || pinInput.trim().length != 4) return@LaunchedEffect
        val host = hostInput.trim()
        val pin = pinInput.trim()
        while (isActive && isMonitoring) {
            val statusRes = withContext(Dispatchers.IO) {
                DirectorMonitorClient.fetchStatus(host, port, pin)
            }
            if (statusRes.isSuccess) {
                latestStatus = statusRes.getOrNull()
                val jpeg = withContext(Dispatchers.IO) {
                    DirectorMonitorClient.fetchPreviewJpeg(host, port, pin)
                }
                if (jpeg != null && jpeg.isNotEmpty()) {
                    val decoded = withContext(Dispatchers.Default) {
                        runCatching { BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size) }.getOrNull()
                    }
                    if (decoded != null) {
                        val old = previewBitmap
                        previewBitmap = decoded
                        old?.recycle()
                    }
                }
                feedbackNote = "已连接机位 ${latestStatus?.deviceName.orEmpty()}（每 350ms 刷新）"
            } else {
                feedbackNote = "监看断开：${statusRes.exceptionOrNull()?.message ?: "请检查 IP/端口/PIN"}"
            }
            delay(350L)
        }
    }

    fun sendCmd(type: DirectorCommandType, payload: String = "") {
        val port = portInput.toIntOrNull() ?: 0
        if (hostInput.isBlank() || port <= 0 || pinInput.trim().length != 4) {
            feedbackNote = "请先填写完整的 IP、端口与 4 位 PIN"
            return
        }
        val host = hostInput.trim()
        val pin = pinInput.trim()
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                DirectorMonitorClient.sendCommand(
                    host = host,
                    port = port,
                    pin = pin,
                    command = DirectorCommand(type = type, payload = payload)
                )
            }
            feedbackNote = res.fold(
                onSuccess = { ack -> "${type.label}：${ack.message}" },
                onFailure = { err -> "发送失败：${err.message ?: "请检查网络"}" }
            )
            if (type == DirectorCommandType.WHISPER_CUE && res.isSuccess) {
                whisperInput = ""
            }
        }
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (discoveredPeers.isNotEmpty()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                discoveredPeers.take(2).forEach { peer ->
                    StudioPill(
                        onClick = {
                            hostInput = peer.host
                            portInput = peer.port.toString()
                        },
                        containerColor = CueColors.SurfaceMuted,
                        borderColor = CueColors.BorderHairline,
                        horizontalPadding = 8.dp,
                        verticalPadding = 4.dp
                    ) {
                        Text(
                            peer.serviceName.take(12),
                            fontSize = 10.sp,
                            color = CueColors.InkPrimary
                        )
                    }
                }
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            CueTextField(
                value = hostInput,
                onValueChange = { hostInput = it },
                label = "机位 IP",
                singleLine = true,
                modifier = Modifier.weight(1.4f)
            )
            CueTextField(
                value = portInput,
                onValueChange = { portInput = it.filter { ch -> ch.isDigit() } },
                label = "端口",
                singleLine = true,
                modifier = Modifier.weight(0.8f)
            )
            CueTextField(
                value = pinInput,
                onValueChange = { pinInput = it.filter { ch -> ch.isDigit() }.take(4) },
                label = "4位PIN",
                singleLine = true,
                modifier = Modifier.weight(0.85f)
            )
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CuePrimaryButton(
                text = if (isMonitoring) "断开监看" else "连接实时监看",
                onClick = { isMonitoring = !isMonitoring },
                enabled = isMonitoring || (hostInput.isNotBlank() && (portInput.toIntOrNull() ?: 0) > 0 && pinInput.length == 4),
                modifier = Modifier.weight(1f)
            )
            CueSecondaryButton(
                text = "扫描",
                onClick = onStartDiscovery
            )
        }

        // 实时画面监看窗 + 遥测角标
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .clip(RoundedCornerShape(CueDimens.radiusMd))
                .background(Color(0xFF0E1116))
                .border(1.dp, CueColors.BorderHairline, RoundedCornerShape(CueDimens.radiusMd)),
            contentAlignment = Alignment.Center
        ) {
            val bmp = previewBitmap
            if (bmp != null) {
                Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = "机位实时监看画面",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Text(
                    text = if (isMonitoring) "等待机位端推送预览帧…" else "未连接实时监看",
                    fontSize = 11.sp,
                    color = Color(0x99FFFFFF)
                )
            }
            latestStatus?.let { st ->
                Row(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(6.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(Color(0xB8000000))
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = if (st.isRecording) "REC ${st.recordingElapsedSec}s" else "待机",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (st.isRecording) Color(0xFFEF4444) else Color(0xFF34D399)
                    )
                    Text(
                        text = "锐${st.sharpnessScore} 曝${st.exposureScore} 稳${st.stabilityScore}",
                        fontSize = 10.sp,
                        color = Color.White
                    )
                    if (st.contextPhaseLabel.isNotBlank()) {
                        Text(
                            text = st.contextPhaseLabel,
                            fontSize = 10.sp,
                            color = Color(0xFF38BDF8)
                        )
                    }
                }
            }
        }

        Text(
            text = feedbackNote,
            fontSize = CueTypography.noteSize,
            lineHeight = CueTypography.noteLine,
            color = CueColors.InkSecondary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )

        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            CuePrimaryButton(
                text = if (latestStatus?.isRecording == true) "停止录制" else "远程开录",
                onClick = { sendCmd(DirectorCommandType.TOGGLE_RECORD) },
                modifier = Modifier.weight(1f)
            )
            CueSecondaryButton(
                text = "打高光",
                onClick = { sendCmd(DirectorCommandType.MARK_HIGHLIGHT) },
                modifier = Modifier.weight(0.85f)
            )
            CueSecondaryButton(
                text = "下一槽",
                onClick = { sendCmd(DirectorCommandType.NEXT_SLOT) },
                modifier = Modifier.weight(0.85f)
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            CueTextField(
                value = whisperInput,
                onValueChange = { whisperInput = it },
                label = "发送导演提示给拍摄者（如：拉近一点）",
                singleLine = true,
                modifier = Modifier.weight(1f)
            )
            CueSecondaryButton(
                text = "发送",
                onClick = {
                    val text = whisperInput.trim()
                    if (text.isNotEmpty()) sendCmd(DirectorCommandType.WHISPER_CUE, text)
                },
                enabled = whisperInput.isNotBlank()
            )
        }
    }
}
