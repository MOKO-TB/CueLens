package com.cuelens.app.data

import android.content.SharedPreferences

/**
 * 任务卡 01 · 轻量键值持久化抽象。
 *
 * 本任务不修改 Room 版本（保持 v19，避免与集成卡 11 的迁移编号冲突），因此「用户修改版本 / 后台任务代次 /
 * 迟到听写建议 / 待预览补拍 / 录制票据 / 人工修正事实守卫」等编辑保护状态以 JSON 形式写入既有的
 * `cuelens_settings` SharedPreferences（键前缀 `edit_protect_`），不新增数据库表、不改 Room schema。
 *
 * 抽象出 [KeyValueStore] 后，纯 JVM 单测可用内存实现验证 JSON 编解码与「断开重进」恢复；生产实现直接落到
 * 既有 SharedPreferences，写入使用 `commit()` 同步落盘，确保「确认完成后清理待办，重启不再重复插入」。
 */
internal interface KeyValueStore {
    fun getString(key: String): String?
    fun putString(key: String, value: String)
    fun remove(key: String)
}

internal class SharedPreferencesKeyValueStore(
    private val prefs: SharedPreferences
) : KeyValueStore {
    override fun getString(key: String): String? = prefs.getString(key, null)

    override fun putString(key: String, value: String) {
        // 使用同步 commit：先落盘再向用户确认，避免进程被立即回收时丢失待办清理记录。
        prefs.edit().putString(key, value).commit()
    }

    override fun remove(key: String) {
        prefs.edit().remove(key).commit()
    }
}

/** 单测 / 纯逻辑宿主使用的内存实现；与 SharedPreferences 版本共享同一套 JSON 编解码。 */
internal class InMemoryKeyValueStore private constructor(
    private val backing: Backing
) : KeyValueStore {
    private class Backing(val map: MutableMap<String, String>)

    constructor(initial: Map<String, String> = emptyMap()) : this(Backing(LinkedHashMap(initial)))

    private val map: MutableMap<String, String> get() = backing.map

    override fun getString(key: String): String? = map[key]

    override fun putString(key: String, value: String) {
        map[key] = value
    }

    override fun remove(key: String) {
        map.remove(key)
    }

    /**
     * 模拟「杀进程后重进」：用全新的存储对象读取同一份已落盘内容（共享底层模拟磁盘，
     * 因此任何实例的写入都等价于落盘，重进后的新实例能看到最新内容）。
     */
    fun reopen(): InMemoryKeyValueStore = InMemoryKeyValueStore(backing)

    fun snapshot(): Map<String, String> = map.toMap()
}
