package com.cuelens.app.benchmark

import org.json.JSONArray
import org.json.JSONObject

/** 匿名试用快照 JSON 编解码；单条损坏记录跳过，不拖垮全部反馈数据。 */
object TrialBenchmarkCodec {
    fun encode(snapshot: TrialBenchmarkSnapshot): String = JSONObject()
        .put("recordingConsent", snapshot.recordingConsent)
        .put("mediaSharingConsent", snapshot.mediaSharingConsent)
        .put("records", JSONArray().also { arr -> snapshot.records.forEach { arr.put(encodeRecord(it)) } })
        .put("nextId", snapshot.nextId)
        .toString()

    fun decode(json: String?): TrialBenchmarkSnapshot {
        if (json.isNullOrBlank()) return TrialBenchmarkSnapshot()
        val root = runCatching { JSONObject(json) }.getOrNull() ?: return TrialBenchmarkSnapshot()
        val records = root.optJSONArray("records")?.let { arr ->
            (0 until arr.length()).mapNotNull { index ->
                runCatching { decodeRecord(arr.getJSONObject(index)) }.getOrNull()
            }
        }.orEmpty()
        return TrialBenchmarkSnapshot(
            recordingConsent = root.optBoolean("recordingConsent", false),
            mediaSharingConsent = root.optBoolean("mediaSharingConsent", false),
            records = records,
            nextId = root.optLong("nextId", 1L).coerceAtLeast(1L)
        )
    }

    private fun encodeRecord(record: TrialBenchmarkRecord): JSONObject = JSONObject()
        .put("id", record.id)
        .put("sessionCode", record.sessionCode)
        .put("participantCode", record.participantCode)
        .put("sampleSource", record.sampleSource.name)
        .put("arm", record.arm.name)
        .put("appVersion", record.appVersion)
        .put("scenario", record.scenario.name)
        .put("order", record.order.name)
        .put("taskType", record.taskType.name)
        .put("editingExperience", record.editingExperience.name)
        .put("attemptOrdinal", record.attemptOrdinal)
        .put("startedAtMs", record.startedAtMs)
        .put("durationMs", record.durationMs)
        .put("completed", record.completed)
        .put("helpCount", record.helpCount)
        .put("undoCount", record.undoCount)
        .put("abandonReason", record.abandonReason.name)
        .put("primaryError", record.primaryError.name)
        .put("wrongSelectionCount", record.wrongSelectionCount)
        .put("falseAlertCount", record.falseAlertCount)
        .put("finalFileStatus", record.finalFileStatus.name)
        .put("queriesWithUsableClip", record.queriesWithUsableClip)
        .put("top3HitCount", record.top3HitCount)
        .put("noMatchQueryCount", record.noMatchQueryCount)
        .put("noMatchFalseRecommendationCount", record.noMatchFalseRecommendationCount)
        .put("noMatchExitFailureCount", record.noMatchExitFailureCount)
        .put("requiredGoalCount", record.requiredGoalCount)
        .put("missingGoalAfterLeaveCount", record.missingGoalAfterLeaveCount)
        .put("recommendedClipCount", record.recommendedClipCount)
        .put("retainedRecommendationCount", record.retainedRecommendationCount)
        .put("manualAdjustedRecommendationCount", record.manualAdjustedRecommendationCount)
        .put("annotatedRiskCount", record.annotatedRiskCount)
        .put("promptedRiskCount", record.promptedRiskCount)
        .put("correctPromptCount", record.correctPromptCount)
        .put("totalPromptCount", record.totalPromptCount)

    private fun decodeRecord(o: JSONObject): TrialBenchmarkRecord {
        val record = TrialBenchmarkRecord(
            id = o.getLong("id"),
            sessionCode = o.getString("sessionCode"),
            participantCode = o.getString("participantCode"),
            sampleSource = TrialSampleSource.valueOf(o.getString("sampleSource")),
            arm = TrialArm.valueOf(o.getString("arm")),
            appVersion = o.getString("appVersion"),
            scenario = TrialScenario.valueOf(o.getString("scenario")),
            order = TrialOrder.valueOf(o.getString("order")),
            taskType = TrialTaskType.valueOf(o.getString("taskType")),
            editingExperience = EditingExperience.valueOf(o.getString("editingExperience")),
            attemptOrdinal = o.getInt("attemptOrdinal"),
            startedAtMs = o.getLong("startedAtMs"),
            durationMs = o.getLong("durationMs"),
            completed = o.getBoolean("completed"),
            helpCount = o.getInt("helpCount"),
            undoCount = o.getInt("undoCount"),
            abandonReason = AbandonReason.valueOf(o.getString("abandonReason")),
            primaryError = TrialErrorCategory.valueOf(o.getString("primaryError")),
            wrongSelectionCount = o.optInt("wrongSelectionCount", 0),
            falseAlertCount = o.optInt("falseAlertCount", 0),
            finalFileStatus = FinalFileStatus.valueOf(o.getString("finalFileStatus")),
            queriesWithUsableClip = o.optNullableInt("queriesWithUsableClip"),
            top3HitCount = o.optNullableInt("top3HitCount"),
            noMatchQueryCount = o.optNullableInt("noMatchQueryCount"),
            noMatchFalseRecommendationCount = o.optNullableInt("noMatchFalseRecommendationCount"),
            noMatchExitFailureCount = o.optNullableInt("noMatchExitFailureCount"),
            requiredGoalCount = o.optNullableInt("requiredGoalCount"),
            missingGoalAfterLeaveCount = o.optNullableInt("missingGoalAfterLeaveCount"),
            recommendedClipCount = o.optNullableInt("recommendedClipCount"),
            retainedRecommendationCount = o.optNullableInt("retainedRecommendationCount"),
            manualAdjustedRecommendationCount = o.optNullableInt("manualAdjustedRecommendationCount"),
            annotatedRiskCount = o.optNullableInt("annotatedRiskCount"),
            promptedRiskCount = o.optNullableInt("promptedRiskCount"),
            correctPromptCount = o.optNullableInt("correctPromptCount"),
            totalPromptCount = o.optNullableInt("totalPromptCount")
        )
        require(record.isValid) { "invalid anonymous trial record" }
        return record
    }

    private fun JSONObject.optNullableInt(key: String): Int? =
        if (has(key) && !isNull(key)) getInt(key) else null
}
