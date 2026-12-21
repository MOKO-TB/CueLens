package com.cuelens.app.branding

/**
 * 成片极简包装配置（片头标题卡 / 片尾摘要卡 / 底部细线播放进度条）。
 * 仅使用真实工程元数据，持久化在既有 `cuelens_settings` 中，零 Room 迁移。
 */
data class ExportBrandingConfig(
    val introCardEnabled: Boolean = false,
    val outroCardEnabled: Boolean = false,
    val progressBarEnabled: Boolean = true,
    val introSubtitle: String = ""
)

data class ExportBrandingSummary(
    val introTitle: String,
    val introMeta: String,
    val outroHeadline: String,
    val outroStatsLine: String
)

object ExportBrandingBuilder {
    fun buildSummary(
        projectTitle: String,
        verifiedLocation: String,
        dateLabel: String,
        includedClipCount: Int,
        totalDurationMs: Long,
        resolutionLabel: String = "1080P",
        fps: Int = 30
    ): ExportBrandingSummary {
        val sec = (totalDurationMs / 1000.0).coerceAtLeast(0.0)
        val introMetaParts = buildList {
            if (verifiedLocation.isNotBlank()) add(verifiedLocation.trim())
            if (dateLabel.isNotBlank()) add(dateLabel.trim())
        }
        return ExportBrandingSummary(
            introTitle = projectTitle.trim().ifBlank { "随拍记录" },
            introMeta = introMetaParts.joinToString(" · "),
            outroHeadline = "CueLens · 随拍场记",
            outroStatsLine = "$includedClipCount 镜 · ${"%.1f".format(sec)}s · $resolutionLabel ${fps}fps"
        )
    }
}
