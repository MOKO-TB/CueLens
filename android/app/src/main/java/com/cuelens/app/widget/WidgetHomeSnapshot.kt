package com.cuelens.app.widget

import org.json.JSONArray
import org.json.JSONObject

/** 待补拍 / 画质偏低的单个缺口项（来源：PostShootGapReportBuilder）。 */
data class WidgetGapItem(
    val slotId: Long,
    val title: String,
    val shotTypeLabel: String,
    val statusKey: String,
    val statusLabel: String
) {
    val isMissing: Boolean get() = statusKey == "MISSING"
}

/** 自动章节条目（来源：activeChapters）。 */
data class WidgetChapterItem(
    val title: String,
    val startMs: Long,
    val endMs: Long
)

/** 金句 / 摘录：只取真实字幕、口述场记或已核对事实，不由模型生成。 */
data class WidgetHighlight(
    val text: String,
    val sourceLabel: String
)

/**
 * 小组件共享的本机事实快照：由 MainViewModel 监听真实数据流后写入 SharedPreferences，5 款组件只读这一份。
 * 所有字段均为可序列化的普通值，缺省值与空工程状态一致。
 */
data class WidgetHomeSnapshot(
    val schemaVersion: Int = SCHEMA_VERSION,
    val updatedAtMs: Long = 0L,
    val projectId: Long? = null,
    val projectTitle: String = DEFAULT_PROJECT_TITLE,
    val isDemoData: Boolean = false,
    val clipCount: Int = 0,
    val includedClipCount: Int = 0,
    val timelineDurationMs: Long = 0L,
    val coveredSlots: Int = 0,
    val totalSlots: Int = 0,
    val completionPercent: Int = 0,
    val missingSlotCount: Int = 0,
    val lowQualitySlotCount: Int = 0,
    val gaps: List<WidgetGapItem> = emptyList(),
    val factsTotal: Int = 0,
    val factsVerified: Int = 0,
    val factsNeedsReview: Int = 0,
    val factsPendingConflict: Int = 0,
    val chapters: List<WidgetChapterItem> = emptyList(),
    val chaptersStale: Boolean = false,
    val chapterSourceLabel: String = "",
    val highlight: WidgetHighlight? = null,
    val recentExportProjectTitle: String? = null,
    val recentExportFileName: String? = null,
    val recentExportAtMs: Long = 0L,
    val projectCount: Int = 0,
    val exportedProjectCount: Int = 0,
    val telemetryCount: Int = 0,
    val telemetryP50EdgeMs: Long = 0L,
    val telemetryBandwidthSavedPercent: Float? = null,
    val feedbackCount: Int = 0,
    val comparisonCount: Int = 0,
    val avgSatisfaction: Float? = null,
    val appThemeMode: String = "SYSTEM",
    val hasApiKey: Boolean = false
) {
    val actionableGapCount: Int get() = missingSlotCount + lowQualitySlotCount
    val hasProject: Boolean get() = projectId != null

    fun toJson(): String {
        val root = JSONObject()
        root.put("schema", schemaVersion)
        root.put("updatedAtMs", updatedAtMs)
        if (projectId != null) root.put("projectId", projectId) else root.put("projectId", JSONObject.NULL)
        root.put("projectTitle", projectTitle)
        root.put("isDemoData", isDemoData)
        root.put("clipCount", clipCount)
        root.put("includedClipCount", includedClipCount)
        root.put("timelineDurationMs", timelineDurationMs)
        root.put("coveredSlots", coveredSlots)
        root.put("totalSlots", totalSlots)
        root.put("completionPercent", completionPercent)
        root.put("missingSlotCount", missingSlotCount)
        root.put("lowQualitySlotCount", lowQualitySlotCount)
        root.put("gaps", JSONArray().apply {
            gaps.forEach { g ->
                put(JSONObject().apply {
                    put("slotId", g.slotId)
                    put("title", g.title)
                    put("shotTypeLabel", g.shotTypeLabel)
                    put("statusKey", g.statusKey)
                    put("statusLabel", g.statusLabel)
                })
            }
        })
        root.put("factsTotal", factsTotal)
        root.put("factsVerified", factsVerified)
        root.put("factsNeedsReview", factsNeedsReview)
        root.put("factsPendingConflict", factsPendingConflict)
        root.put("chapters", JSONArray().apply {
            chapters.forEach { c ->
                put(JSONObject().apply {
                    put("title", c.title)
                    put("startMs", c.startMs)
                    put("endMs", c.endMs)
                })
            }
        })
        root.put("chaptersStale", chaptersStale)
        root.put("chapterSourceLabel", chapterSourceLabel)
        if (highlight != null) {
            root.put("highlight", JSONObject().apply {
                put("text", highlight.text)
                put("sourceLabel", highlight.sourceLabel)
            })
        } else {
            root.put("highlight", JSONObject.NULL)
        }
        root.put("recentExportProjectTitle", recentExportProjectTitle ?: JSONObject.NULL)
        root.put("recentExportFileName", recentExportFileName ?: JSONObject.NULL)
        root.put("recentExportAtMs", recentExportAtMs)
        root.put("projectCount", projectCount)
        root.put("exportedProjectCount", exportedProjectCount)
        root.put("telemetryCount", telemetryCount)
        root.put("telemetryP50EdgeMs", telemetryP50EdgeMs)
        root.put("telemetryBandwidthSavedPercent", telemetryBandwidthSavedPercent?.toDouble() ?: JSONObject.NULL)
        root.put("feedbackCount", feedbackCount)
        root.put("comparisonCount", comparisonCount)
        root.put("avgSatisfaction", avgSatisfaction?.toDouble() ?: JSONObject.NULL)
        root.put("appThemeMode", appThemeMode)
        root.put("hasApiKey", hasApiKey)
        return root.toString()
    }

    companion object {
        const val SCHEMA_VERSION = 1
        const val DEFAULT_PROJECT_TITLE = "CueLens 随拍场记"

        fun empty(nowMs: Long = 0L): WidgetHomeSnapshot = WidgetHomeSnapshot(
            updatedAtMs = nowMs
        )

        fun fromJson(raw: String?): WidgetHomeSnapshot? {
            if (raw.isNullOrBlank()) return null
            return runCatching {
                val root = JSONObject(raw)
                val gaps = root.optJSONArray("gaps")?.let { arr ->
                    (0 until arr.length()).mapNotNull { i ->
                        val o = arr.optJSONObject(i) ?: return@mapNotNull null
                        WidgetGapItem(
                            slotId = o.optLong("slotId", 0L),
                            title = o.optString("title", ""),
                            shotTypeLabel = o.optString("shotTypeLabel", ""),
                            statusKey = o.optString("statusKey", "MISSING"),
                            statusLabel = o.optString("statusLabel", "缺失")
                        )
                    }
                }.orEmpty()
                val chapters = root.optJSONArray("chapters")?.let { arr ->
                    (0 until arr.length()).mapNotNull { i ->
                        val o = arr.optJSONObject(i) ?: return@mapNotNull null
                        WidgetChapterItem(
                            title = o.optString("title", ""),
                            startMs = o.optLong("startMs", 0L),
                            endMs = o.optLong("endMs", 0L)
                        )
                    }
                }.orEmpty()
                val highlight = root.optJSONObject("highlight")?.let { o ->
                    val text = o.optString("text", "").trim()
                    if (text.isEmpty()) null else WidgetHighlight(
                        text = text,
                        sourceLabel = o.optString("sourceLabel", "摘录").ifBlank { "摘录" }
                    )
                }
                WidgetHomeSnapshot(
                    schemaVersion = root.optInt("schema", SCHEMA_VERSION),
                    updatedAtMs = root.optLong("updatedAtMs", 0L),
                    projectId = if (root.isNull("projectId")) null else root.optLong("projectId").takeIf { it > 0L },
                    projectTitle = root.optString("projectTitle", DEFAULT_PROJECT_TITLE).ifBlank { DEFAULT_PROJECT_TITLE },
                    isDemoData = root.optBoolean("isDemoData", false),
                    clipCount = root.optInt("clipCount", 0).coerceAtLeast(0),
                    includedClipCount = root.optInt("includedClipCount", 0).coerceAtLeast(0),
                    timelineDurationMs = root.optLong("timelineDurationMs", 0L).coerceAtLeast(0L),
                    coveredSlots = root.optInt("coveredSlots", 0).coerceAtLeast(0),
                    totalSlots = root.optInt("totalSlots", 0).coerceAtLeast(0),
                    completionPercent = root.optInt("completionPercent", 0).coerceIn(0, 100),
                    missingSlotCount = root.optInt("missingSlotCount", 0).coerceAtLeast(0),
                    lowQualitySlotCount = root.optInt("lowQualitySlotCount", 0).coerceAtLeast(0),
                    gaps = gaps,
                    factsTotal = root.optInt("factsTotal", 0).coerceAtLeast(0),
                    factsVerified = root.optInt("factsVerified", 0).coerceAtLeast(0),
                    factsNeedsReview = root.optInt("factsNeedsReview", 0).coerceAtLeast(0),
                    factsPendingConflict = root.optInt("factsPendingConflict", 0).coerceAtLeast(0),
                    chapters = chapters,
                    chaptersStale = root.optBoolean("chaptersStale", false),
                    chapterSourceLabel = root.optString("chapterSourceLabel", ""),
                    highlight = highlight,
                    recentExportProjectTitle = root.optStringOrNull("recentExportProjectTitle"),
                    recentExportFileName = root.optStringOrNull("recentExportFileName"),
                    recentExportAtMs = root.optLong("recentExportAtMs", 0L).coerceAtLeast(0L),
                    projectCount = root.optInt("projectCount", 0).coerceAtLeast(0),
                    exportedProjectCount = root.optInt("exportedProjectCount", 0).coerceAtLeast(0),
                    telemetryCount = root.optInt("telemetryCount", 0).coerceAtLeast(0),
                    telemetryP50EdgeMs = root.optLong("telemetryP50EdgeMs", 0L).coerceAtLeast(0L),
                    telemetryBandwidthSavedPercent = root.optDoubleOrNull("telemetryBandwidthSavedPercent")?.toFloat()?.coerceIn(0f, 100f),
                    feedbackCount = root.optInt("feedbackCount", 0).coerceAtLeast(0),
                    comparisonCount = root.optInt("comparisonCount", 0).coerceAtLeast(0),
                    avgSatisfaction = root.optDoubleOrNull("avgSatisfaction")?.toFloat(),
                    appThemeMode = root.optString("appThemeMode", "SYSTEM").ifBlank { "SYSTEM" },
                    hasApiKey = root.optBoolean("hasApiKey", false)
                )
            }.getOrNull()
        }

        /**
         * 兼容旧版（仅保存 4 个标量键）的快照读取：升级后首次打开时用于兜底，不丢失工程标题与分镜进度。
         */
        fun fromLegacy(
            projectTitle: String?,
            clips: Int,
            progressText: String?,
            nowMs: Long = 0L
        ): WidgetHomeSnapshot {
            val match = Regex("分镜\\s*(\\d+)\\s*/\\s*(\\d+)").find(progressText.orEmpty())
            val covered = match?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
            val total = match?.groupValues?.getOrNull(2)?.toIntOrNull() ?: 0
            val percent = if (total > 0) (covered * 100 / total).coerceIn(0, 100) else 0
            return WidgetHomeSnapshot(
                updatedAtMs = nowMs,
                projectTitle = projectTitle?.trim().orEmpty().ifBlank { DEFAULT_PROJECT_TITLE },
                clipCount = clips.coerceAtLeast(0),
                includedClipCount = clips.coerceAtLeast(0),
                coveredSlots = covered,
                totalSlots = total,
                completionPercent = percent
            )
        }
    }
}

private fun JSONObject.optStringOrNull(key: String): String? {
    if (!has(key) || isNull(key)) return null
    return optString(key, "").trim().ifBlank { null }
}

private fun JSONObject.optDoubleOrNull(key: String): Double? {
    if (!has(key) || isNull(key)) return null
    val v = optDouble(key, Double.NaN)
    return if (v.isNaN() || v.isInfinite()) null else v
}
