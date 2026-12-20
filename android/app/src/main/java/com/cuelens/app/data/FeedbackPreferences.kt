package com.cuelens.app.data

import android.content.Context
import com.cuelens.app.model.FeedbackCalibrationStore
import org.json.JSONObject

/** 反馈校准仅写入应用私有 SharedPreferences，不上传、不跨设备同步。 */
class FeedbackPreferences(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("cuelens_feedback", Context.MODE_PRIVATE)
    private val store = FeedbackCalibrationStore()

    init {
        restore()
    }

    @Synchronized
    fun calibration(): FeedbackCalibrationStore = store

    @Synchronized
    fun persist() {
        val snapshot = store.snapshot()
        val shot = JSONObject()
        snapshot.shotCorrections.forEach { (key, value) -> shot.put(key, value) }
        val quality = JSONObject()
        snapshot.qualityCorrections.forEach { (key, value) -> quality.put(key, value) }
        prefs.edit()
            .putString("shot_corrections", shot.toString())
            .putString("quality_corrections", quality.toString())
            .putString("rejected_hints", snapshot.rejectedHintTypes.joinToString(","))
            .putString("useful_hints", snapshot.usefulHintTypes.joinToString(","))
            .apply()
    }

    @Synchronized
    fun clear() {
        store.clear()
        prefs.edit().clear().apply()
    }

    private fun restore() {
        val shot = runCatching { JSONObject(prefs.getString("shot_corrections", "{}").orEmpty()) }.getOrNull() ?: JSONObject()
        val quality = runCatching { JSONObject(prefs.getString("quality_corrections", "{}").orEmpty()) }.getOrNull() ?: JSONObject()
        store.restore(
            FeedbackCalibrationStore.CalibrationSnapshot(
                shotCorrections = shot.keys().asSequence().associateWith { shot.optInt(it, 0) },
                qualityCorrections = quality.keys().asSequence().associateWith { quality.optInt(it, 0) },
                rejectedHintTypes = prefs.getString("rejected_hints", "").orEmpty()
                    .split(',').filter { it.isNotBlank() }.toSet(),
                usefulHintTypes = prefs.getString("useful_hints", "").orEmpty()
                    .split(',').filter { it.isNotBlank() }.toSet()
            )
        )
    }
}
