package com.cuelens.app.benchmark

/**
 * 纯 Kotlin 匿名试用记录存储。所有写操作同步；持久化由现有 FeedbackPanelPreferences 负责。
 * 记录功能与创作流程解耦：拒绝或撤回同意只会让 add/update 返回 false，不阻止拍摄、剪辑或导出。
 */
class TrialBenchmarkStore {
    private var recordingConsent = false
    private var mediaSharingConsent = false
    private val records = LinkedHashMap<Long, TrialBenchmarkRecord>()
    private var nextId = 1L

    @Synchronized
    fun setRecordingConsent(allowed: Boolean) {
        recordingConsent = allowed
    }

    @Synchronized
    fun setMediaSharingConsent(allowed: Boolean) {
        mediaSharingConsent = allowed
    }

    @Synchronized
    fun addRecord(record: TrialBenchmarkRecord): TrialBenchmarkRecord? {
        if (!recordingConsent || !record.isValid) return null
        val added = record.copy(id = nextId++)
        records[added.id] = added
        return added
    }

    @Synchronized
    fun updateRecord(record: TrialBenchmarkRecord): Boolean {
        if (!recordingConsent || !record.isValid || !records.containsKey(record.id)) return false
        records[record.id] = record
        return true
    }

    @Synchronized
    fun deleteRecord(id: Long): Boolean = records.remove(id) != null

    @Synchronized
    fun clearRecords() {
        records.clear()
        nextId = 1L
    }

    /** 一键清除匿名试用数据，同时撤回两个同意开关，避免下次无意继续记录。 */
    @Synchronized
    fun clearAll() {
        clearRecords()
        recordingConsent = false
        mediaSharingConsent = false
    }

    @Synchronized
    fun snapshot(): TrialBenchmarkSnapshot = TrialBenchmarkSnapshot(
        recordingConsent = recordingConsent,
        mediaSharingConsent = mediaSharingConsent,
        records = records.values.toList(),
        nextId = nextId
    )

    @Synchronized
    fun restore(snapshot: TrialBenchmarkSnapshot) {
        recordingConsent = snapshot.recordingConsent
        mediaSharingConsent = snapshot.mediaSharingConsent
        records.clear()
        snapshot.records.filter { it.isValid }.forEach { records[it.id] = it }
        nextId = maxOf(snapshot.nextId, (records.keys.maxOrNull() ?: 0L) + 1L, 1L)
    }
}
