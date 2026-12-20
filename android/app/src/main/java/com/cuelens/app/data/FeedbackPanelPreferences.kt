package com.cuelens.app.data

import android.content.Context
import com.cuelens.app.feedback.FeedbackPanelCodec
import com.cuelens.app.feedback.FeedbackPanelSnapshot
import com.cuelens.app.feedback.FeedbackPanelStore

/**
 * 「体验反馈与评测」本机持久化：仅写入应用私有 SharedPreferences，不上传、不跨设备同步。
 * 与 [FeedbackPreferences] 同一模式：内存 [FeedbackPanelStore] 为准，每次变更后 [persist]。
 */
class FeedbackPanelPreferences(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
    private val store = FeedbackPanelStore()

    init {
        restore()
    }

    @Synchronized
    fun store(): FeedbackPanelStore = store

    @Synchronized
    fun persist() {
        prefs.edit().putString(KEY_SNAPSHOT, FeedbackPanelCodec.encode(store.snapshot())).apply()
    }

    @Synchronized
    fun restore() {
        store.restore(FeedbackPanelCodec.decode(prefs.getString(KEY_SNAPSHOT, null)))
    }

    companion object {
        const val PREF_NAME = "cuelens_feedback_panel"
        private const val KEY_SNAPSHOT = "panel_snapshot_json"
    }
}
