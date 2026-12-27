package com.cuelens.app.data

import android.content.Context
import com.cuelens.app.benchmark.TrialBenchmarkCodec
import com.cuelens.app.benchmark.TrialBenchmarkSnapshot
import com.cuelens.app.benchmark.TrialBenchmarkStore

/**
 * 真人试用匿名记录的本机持久化：只写入应用私有 SharedPreferences（`cuelens_trial_benchmark`），
 * 不上传、不跨设备同步；同意开关与记录一起保存，默认两个开关均关闭。
 */
class TrialBenchmarkPreferences(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
    private val store = TrialBenchmarkStore()

    init {
        restore()
    }

    @Synchronized
    fun store(): TrialBenchmarkStore = store

    @Synchronized
    fun persist() {
        prefs.edit().putString(KEY_SNAPSHOT, TrialBenchmarkCodec.encode(store.snapshot())).apply()
    }

    @Synchronized
    fun restore() {
        store.restore(TrialBenchmarkCodec.decode(prefs.getString(KEY_SNAPSHOT, null)))
    }

    @Synchronized
    fun clear() {
        prefs.edit().clear().apply()
        store.restore(TrialBenchmarkSnapshot())
    }

    companion object {
        const val PREF_NAME = "cuelens_trial_benchmark"
        private const val KEY_SNAPSHOT = "trial_benchmark_snapshot_json"
    }
}
