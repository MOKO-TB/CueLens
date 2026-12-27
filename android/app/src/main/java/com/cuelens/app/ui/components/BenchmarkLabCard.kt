package com.cuelens.app.ui.components

import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cuelens.app.benchmark.BenchmarkReport
import com.cuelens.app.ui.theme.CueColors
import com.cuelens.app.ui.theme.CueDimens
import com.cuelens.app.ui.theme.CueTypography
import java.util.Locale

/**
 * 真机性能与端云流量基准实验室卡片（嵌入 TelemetryDashboardDialog）。
 * 一键导出对齐《项目测试文档模版》第 4.1 节的 Markdown 实测表格。
 */
@Composable
fun BenchmarkLabCard(
    report: BenchmarkReport?,
    isRunning: Boolean,
    progressText: String,
    exportedMdPath: String?,
    onRunBenchmark: () -> Unit,
    onExportMarkdown: () -> Unit,
    onCreateShareIntent: (path: String, mimeType: String) -> Intent?,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    StudioCard(
        modifier = modifier.fillMaxWidth(),
        containerColor = CueColors.SurfaceMuted,
        cornerRadius = CueDimens.radiusMd,
        contentPadding = 10.dp
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Outlined.Speed,
                    contentDescription = null,
                    tint = CueColors.AccentBlue,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(5.dp))
                Text(
                    text = "真机性能基准实验室（对齐 4.1）",
                    fontSize = CueTypography.captionSize,
                    fontWeight = CueTypography.emphasisWeight,
                    color = CueColors.InkPrimary
                )
            }
            CueSecondaryButton(
                text = if (isRunning) "测试中…" else "运行基准",
                onClick = onRunBenchmark,
                enabled = !isRunning,
                compact = true
            )
        }

        if (isRunning) {
            Spacer(modifier = Modifier.height(6.dp))
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }
        if (progressText.isNotBlank()) {
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = progressText,
                fontSize = 10.sp,
                color = CueColors.InkSecondary,
                maxLines = 2
            )
        }

        report?.let { rep ->
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "${rep.hardware.manufacturer} ${rep.hardware.model} · Android ${rep.hardware.androidRelease} · ${rep.hardware.cpuCores}核 · ${rep.hardware.totalRamMb}MB RAM",
                fontSize = 10.sp,
                color = CueColors.InkSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(4.dp))
            rep.rows.forEach { row ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "${row.caseId} ${row.name}",
                        fontSize = 10.sp,
                        color = CueColors.InkPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = String.format(Locale.US, "均值%.2f / P95 %.2fms · %s", row.avgMs, row.p95Ms, if (row.passed) "PASS" else "FAIL"),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Medium,
                        color = if (row.passed) CueColors.AccentEmerald else CueColors.AccentCoral
                    )
                }
            }
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = String.format(
                    Locale.US,
                    "流量压缩（%s）：%.2fMB → %.1fKB（省 %.2f%%）",
                    if (rep.bandwidth.isSyntheticBaseline) "参考基线" else "本地实测",
                    rep.bandwidth.rawVideoBytes / (1024.0 * 1024.0),
                    rep.bandwidth.estimatedCloudPayloadBytes / 1024.0,
                    rep.bandwidth.savedPercent
                ),
                fontSize = 10.sp,
                color = CueColors.AccentBlue
            )
            Spacer(modifier = Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                CueSecondaryButton(
                    text = "导出 4.1 Markdown",
                    onClick = onExportMarkdown,
                    compact = true
                )
                exportedMdPath?.let { path ->
                    TextButton(onClick = {
                        onCreateShareIntent(path, "text/markdown")?.let { intent ->
                            runCatching { context.startActivity(Intent.createChooser(intent, "分享基准测试报告")) }
                        }
                    }) {
                        Icon(Icons.Outlined.Share, contentDescription = null, modifier = Modifier.size(13.dp))
                        Spacer(modifier = Modifier.width(3.dp))
                        Text("分享", fontSize = 11.sp, color = CueColors.AccentBlue)
                    }
                }
            }
        }
    }
}
