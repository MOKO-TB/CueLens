package com.cuelens.app.feedback

import org.json.JSONArray
import org.json.JSONObject

/**
 * 面板快照 ⇄ JSON 编解码（基于 org.json，纯 Kotlin，可 JVM 单测）。
 * 解码保持宽容：单条记录损坏时跳过该条，而不是让整份数据不可用。
 */
object FeedbackPanelCodec {
    private const val KEY_FEEDBACKS = "feedbacks"
    private const val KEY_COMPARISONS = "comparisons"
    private const val KEY_EXPORT_SUCCESS = "exportSuccessCount"
    private const val KEY_EXPORT_FAIL = "exportFailCount"
    private const val KEY_EXPORT_SAMPLES = "exportDurationSamplesMs"
    private const val KEY_INVITE_MUTED = "inviteMuted"
    private const val KEY_INVITE_SOFT = "inviteSoftDismissCount"
    private const val KEY_NEXT_ID = "nextId"

    fun encode(snapshot: FeedbackPanelSnapshot): String {
        val root = JSONObject()
        root.put(KEY_FEEDBACKS, JSONArray().also { arr -> snapshot.feedbacks.forEach { arr.put(encodeFeedback(it)) } })
        root.put(KEY_COMPARISONS, JSONArray().also { arr -> snapshot.comparisons.forEach { arr.put(encodeComparison(it)) } })
        root.put(KEY_EXPORT_SUCCESS, snapshot.exportSuccessCount)
        root.put(KEY_EXPORT_FAIL, snapshot.exportFailCount)
        root.put(KEY_EXPORT_SAMPLES, JSONArray(snapshot.exportDurationSamplesMs))
        root.put(KEY_INVITE_MUTED, snapshot.inviteMuted)
        root.put(KEY_INVITE_SOFT, snapshot.inviteSoftDismissCount)
        root.put(KEY_NEXT_ID, snapshot.nextId)
        return root.toString()
    }

    fun decode(json: String?): FeedbackPanelSnapshot {
        if (json.isNullOrBlank()) return FeedbackPanelSnapshot()
        val root = runCatching { JSONObject(json) }.getOrNull() ?: return FeedbackPanelSnapshot()
        val feedbacks = root.optJSONArray(KEY_FEEDBACKS)?.let { arr ->
            (0 until arr.length()).mapNotNull { i ->
                runCatching { decodeFeedback(arr.getJSONObject(i)) }.getOrNull()
            }
        }.orEmpty()
        val comparisons = root.optJSONArray(KEY_COMPARISONS)?.let { arr ->
            (0 until arr.length()).mapNotNull { i ->
                runCatching { decodeComparison(arr.getJSONObject(i)) }.getOrNull()
            }
        }.orEmpty()
        val samples = root.optJSONArray(KEY_EXPORT_SAMPLES)?.let { arr ->
            (0 until arr.length()).mapNotNull { arr.optLong(it).takeIf { v -> v >= 0L } }
        }.orEmpty()
        return FeedbackPanelSnapshot(
            feedbacks = feedbacks,
            comparisons = comparisons,
            exportSuccessCount = root.optInt(KEY_EXPORT_SUCCESS, 0),
            exportFailCount = root.optInt(KEY_EXPORT_FAIL, 0),
            exportDurationSamplesMs = samples,
            inviteMuted = root.optBoolean(KEY_INVITE_MUTED, false),
            inviteSoftDismissCount = root.optInt(KEY_INVITE_SOFT, 0),
            nextId = root.optLong(KEY_NEXT_ID, 1L)
        )
    }

    // ------------------------------------------------------------------ feedback

    private fun encodeFeedback(f: TrialFeedback): JSONObject = JSONObject()
        .put("id", f.id)
        .put("createdAtMs", f.createdAtMs)
        .put("overallSatisfaction", f.input.overallSatisfaction)
        .put("shootingGuidanceUseful", f.input.shootingGuidanceUseful?.name)
        .put("editResultMeetsExpectation", f.input.editResultMeetsExpectation?.name)
        .put("aiHintsDisturbing", f.input.aiHintsDisturbing?.name)
        .put("wouldUseAgain", f.input.wouldUseAgain?.let { if (it) "yes" else "no" })
        .put("sceneTemplate", f.input.sceneTemplate)
        .put("suggestion", f.input.suggestion)
        .put("context", encodeContext(f.context))

    private fun decodeFeedback(o: JSONObject): TrialFeedback {
        val input = TrialFeedbackInput(
            overallSatisfaction = o.getInt("overallSatisfaction"),
            shootingGuidanceUseful = triState(o.optString("shootingGuidanceUseful")),
            editResultMeetsExpectation = triState(o.optString("editResultMeetsExpectation")),
            aiHintsDisturbing = triState(o.optString("aiHintsDisturbing")),
            wouldUseAgain = when (o.optString("wouldUseAgain")) {
                "yes" -> true
                "no" -> false
                else -> null
            },
            sceneTemplate = o.optString("sceneTemplate"),
            suggestion = o.optString("suggestion")
        )
        if (!input.isValid) throw IllegalArgumentException("invalid satisfaction")
        val ctx = o.optJSONObject("context")?.let { decodeContext(it) } ?: AnonymousContextBuilder.build(
            deviceModel = "", androidVersion = "", appVersionName = "", hasApiKey = false,
            exportSuccessCount = 0, exportFailCount = 0, exportDurationSamplesMs = emptyList(), telemetryRecords = emptyList()
        )
        return TrialFeedback(
            id = o.getLong("id"),
            createdAtMs = o.optLong("createdAtMs", 0L),
            input = input,
            context = ctx
        )
    }

    private fun encodeContext(c: AnonymousContext): JSONObject = JSONObject()
        .put("deviceModel", c.deviceModel)
        .put("androidVersion", c.androidVersion)
        .put("appVersionName", c.appVersionName)
        .put("hasApiKey", c.hasApiKey)
        .put("exportSuccessCount", c.exportSuccessCount)
        .put("exportFailCount", c.exportFailCount)
        .put("exportDurationP50Ms", c.exportDurationP50Ms)
        .put("exportDurationP95Ms", c.exportDurationP95Ms)
        .put("liveDirectorCallCount", c.liveDirectorCallCount)
        .put("telemetryRecordCount", c.telemetryRecordCount)

    private fun decodeContext(o: JSONObject): AnonymousContext = AnonymousContext(
        deviceModel = o.optString("deviceModel"),
        androidVersion = o.optString("androidVersion"),
        appVersionName = o.optString("appVersionName"),
        hasApiKey = o.optBoolean("hasApiKey", false),
        exportSuccessCount = o.optInt("exportSuccessCount", 0),
        exportFailCount = o.optInt("exportFailCount", 0),
        exportDurationP50Ms = o.optLong("exportDurationP50Ms", 0L),
        exportDurationP95Ms = o.optLong("exportDurationP95Ms", 0L),
        liveDirectorCallCount = o.optInt("liveDirectorCallCount", 0),
        telemetryRecordCount = o.optInt("telemetryRecordCount", 0)
    )

    // ------------------------------------------------------------------ comparison

    private fun encodeComparison(r: ComparisonRecord): JSONObject = JSONObject()
        .put("id", r.id)
        .put("createdAtMs", r.createdAtMs)
        .put("scene", r.scene)
        .put("cueLens", encodeArm(r.cueLens))
        .put("baseline", encodeArm(r.baseline))

    private fun decodeComparison(o: JSONObject): ComparisonRecord {
        val record = ComparisonRecord(
            id = o.getLong("id"),
            createdAtMs = o.optLong("createdAtMs", 0L),
            scene = o.optString("scene"),
            cueLens = decodeArm(o.getJSONObject("cueLens")),
            baseline = decodeArm(o.getJSONObject("baseline"))
        )
        if (!record.isValid) throw IllegalArgumentException("invalid comparison")
        return record
    }

    private fun encodeArm(a: ComparisonArm): JSONObject = JSONObject()
        .put("materialCount", a.materialCount)
        .put("wasteCount", a.wasteCount)
        .put("totalMinutes", a.totalMinutes)
        .put("finished", a.finished)
        .put("score", a.score)

    private fun decodeArm(o: JSONObject): ComparisonArm = ComparisonArm(
        materialCount = o.optInt("materialCount", 0),
        wasteCount = o.optInt("wasteCount", 0),
        totalMinutes = o.optInt("totalMinutes", 0),
        finished = o.optBoolean("finished", false),
        score = o.optInt("score", 0)
    )

    private fun triState(name: String): TriState? = runCatching { TriState.valueOf(name) }.getOrNull()
}
