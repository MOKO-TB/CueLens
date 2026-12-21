package com.cuelens.app.stats

import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.ProjectEntity
import kotlin.math.roundToInt

/**
 * 创作成长统计面板（纯本机真实数据统计，不上传、不编造）。
 */
data class ShotTypeCount(
    val shotType: String,
    val count: Int,
    val ratio: Float
)

data class ShootingStatsReport(
    val totalProjects: Int,
    val exportedProjects: Int,
    val completionRatePercent: Int,
    val totalClips: Int,
    val includedClips: Int,
    val keepRatePercent: Int,
    val totalFootageMinutes: Float,
    val topShotTypes: List<ShotTypeCount>
)

object ShootingStatsEngine {
    fun compute(projects: List<ProjectEntity>, clips: List<ClipEntity>): ShootingStatsReport {
        val totalProj = projects.size
        val exportedProj = projects.count { !it.lastExportPath.isNullOrBlank() || it.firstExportedAt > 0L }
        val completionPct = if (totalProj > 0) ((exportedProj.toFloat() / totalProj) * 100f).roundToInt() else 0

        val totalClips = clips.size
        val included = clips.count { it.includeInEdit }
        val keepPct = if (totalClips > 0) ((included.toFloat() / totalClips) * 100f).roundToInt() else 0
        val totalMin = clips.sumOf { it.durationMs.coerceAtLeast(0L) } / 60_000f

        val topShots = if (totalClips == 0) {
            emptyList()
        } else {
            clips.groupBy { it.userShotType?.takeIf { s -> s.isNotBlank() } ?: it.shotType }
                .entries
                .sortedByDescending { it.value.size }
                .take(4)
                .map { (type, list) ->
                    ShotTypeCount(
                        shotType = type,
                        count = list.size,
                        ratio = list.size.toFloat() / totalClips
                    )
                }
        }

        return ShootingStatsReport(
            totalProjects = totalProj,
            exportedProjects = exportedProj,
            completionRatePercent = completionPct.coerceIn(0, 100),
            totalClips = totalClips,
            includedClips = included,
            keepRatePercent = keepPct.coerceIn(0, 100),
            totalFootageMinutes = totalMin,
            topShotTypes = topShots
        )
    }
}
