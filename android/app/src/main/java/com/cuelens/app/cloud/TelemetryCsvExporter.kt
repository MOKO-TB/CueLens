package com.cuelens.app.cloud

import android.content.Context
import android.os.Environment
import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.ProjectEntity
import com.cuelens.app.data.TelemetryRecordEntity
import com.cuelens.app.model.ProjectEvaluationSummary
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 端云协同量化实验数据 CSV 导出器（用于初赛计划书与答辩基准对比表）。
 */
object TelemetryCsvExporter {

    fun computeBandwidthSavedPercent(rawVideoBytes: Long, cloudPayloadBytes: Long): Float {
        if (rawVideoBytes <= 0L) return if (cloudPayloadBytes == 0L) 100f else 0f
        val saved = ((rawVideoBytes - cloudPayloadBytes).toDouble() / rawVideoBytes.toDouble()) * 100.0
        return saved.toFloat().coerceIn(0f, 100f)
    }

    /**
     * 自动化校园对比实验评测指标汇总（总制作耗时、废片拦截率、原声保留率、带宽节省与端侧延迟分位）。
     */
    fun computeEvaluationSummary(
        projects: List<ProjectEntity>,
        allClips: List<ClipEntity>,
        records: List<TelemetryRecordEntity>
    ): ProjectEvaluationSummary {
        val exportedProjects = projects.filter { it.firstExportedAt > it.createdAt }
        val avgCreationSec = if (exportedProjects.isNotEmpty()) {
            exportedProjects.map { ((it.firstExportedAt - it.createdAt) / 1000L).coerceAtLeast(1L) }
                .average()
                .toLong()
        } else 0L

        val totalCaptured = allClips.size
        val lowQualityIntercepted = allClips.count {
            it.sharpnessScore < 38 || it.stabilityScore < 42 || it.exposureScore < 35
        }
        val wasteRate = if (totalCaptured > 0) (lowQualityIntercepted * 100f) / totalCaptured else 0f

        val withVoiceOrTalking = allClips.filter { it.voiceNote.isNotBlank() || it.subtitleDraft.isNotBlank() }
        val voiceRetained = if (withVoiceOrTalking.isNotEmpty()) {
            (withVoiceOrTalking.count { it.includeInEdit } * 100f) / withVoiceOrTalking.size
        } else 100f

        val totalRaw = records.sumOf { it.rawVideoBytes }
        val totalCloud = records.sumOf { it.cloudPayloadBytes }
        // 数据诚实：没有任何遥测记录时不伪造带宽节省率（旧实现对空记录返回 99.9%）；无记录返回 0，界面显示「—」。
        val avgSaved = if (records.isEmpty()) 0f else computeBandwidthSavedPercent(totalRaw, totalCloud)

        val sortedEdge = records.map { it.edgeLatencyMs }.sorted()
        val p50 = if (sortedEdge.isNotEmpty()) sortedEdge[sortedEdge.size / 2] else 0L
        val p95 = if (sortedEdge.isNotEmpty()) sortedEdge[((sortedEdge.size - 1) * 0.95f).toInt()] else 0L

        return ProjectEvaluationSummary(
            totalCreationSec = avgCreationSec,
            totalCapturedCount = totalCaptured,
            interceptedLowQualityCount = lowQualityIntercepted,
            wasteRatePercent = wasteRate,
            voiceRetainedPercent = voiceRetained,
            avgBandwidthSavedPercent = avgSaved,
            p50EdgeMs = p50,
            p95EdgeMs = p95
        )
    }

    fun buildCsv(records: List<TelemetryRecordEntity>): String {
        val sdf = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
        val sb = StringBuilder()
        sb.appendLine("timestamp,task_type,engine,raw_video_bytes,cloud_payload_bytes,bandwidth_saved_pct,edge_latency_ms,cloud_latency_ms,tool_steps,note")

        records.forEach { r ->
            val savedPct = computeBandwidthSavedPercent(r.rawVideoBytes, r.cloudPayloadBytes)
            val fields = listOf(
                sdf.format(Date(r.timestampMs)),
                r.taskType,
                r.engineLabel,
                r.rawVideoBytes.toString(),
                r.cloudPayloadBytes.toString(),
                String.format(Locale.US, "%.2f", savedPct),
                r.edgeLatencyMs.toString(),
                r.cloudLatencyMs.toString(),
                r.toolStepsCount.toString(),
                r.note
            )
            sb.appendLine(fields.joinToString(",") { csvEscape(it) })
        }
        return sb.toString()
    }

    fun exportCsv(context: Context, records: List<TelemetryRecordEntity>): File {
        val outDir = File(context.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS), "CueLens")
        if (!outDir.exists()) outDir.mkdirs()
        val file = File(outDir, "cuelens_telemetry_${System.currentTimeMillis()}.csv")
        file.writeText("\uFEFF" + buildCsv(records), Charsets.UTF_8)
        return file
    }

    private fun csvEscape(raw: String): String {
        val needsQuote = raw.contains(',') || raw.contains('"') || raw.contains('\n') || raw.contains('\r')
        if (!needsQuote) return raw
        return "\"${raw.replace("\"", "\"\"")}\""
    }
}
