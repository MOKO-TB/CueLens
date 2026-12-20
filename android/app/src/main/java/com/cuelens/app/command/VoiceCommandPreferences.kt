package com.cuelens.app.command

import android.content.Context

/**
 * 语音口令关键词的本地持久化（写入既有 `cuelens_settings` SharedPreferences，
 * 随「全部本地数据清除」一并清除，不新增存储文件）。
 *
 * 总开关不在此文件：与声音高光 / 取景教练之外的其它开关一致，走 `VlmConfig.voiceCommandEnabled`
 * → `CueRepository.saveVlmConfig` 写入同一个 `cuelens_settings` 的 `voice_command_enabled` 键。
 */
object VoiceCommandPreferences {
    private const val PREFS_NAME = "cuelens_settings"
    const val KEY_HIGHLIGHT_KEYWORDS = "voice_command_highlight_keywords"
    const val KEY_LOCK_KEYWORDS = "voice_command_lock_keywords"

    /** 读取高光口令关键词；键不存在用默认词，存成空串表示用户主动清空（关闭该类口令）。 */
    fun loadHighlightKeywords(context: Context): List<String> =
        load(context, KEY_HIGHLIGHT_KEYWORDS, VoiceCommandConfig.DEFAULT_HIGHLIGHT_KEYWORDS)

    /** 读取锁定槽位口令关键词；键不存在用默认词，存成空串表示用户主动清空。 */
    fun loadLockKeywords(context: Context): List<String> =
        load(context, KEY_LOCK_KEYWORDS, VoiceCommandConfig.DEFAULT_LOCK_KEYWORDS)

    fun saveKeywords(context: Context, highlight: List<String>, lock: List<String>) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .putString(KEY_HIGHLIGHT_KEYWORDS, VoiceCommandKeywords.format(highlight))
            .putString(KEY_LOCK_KEYWORDS, VoiceCommandKeywords.format(lock))
            .apply()
    }

    private fun load(context: Context, key: String, defaults: List<String>): List<String> {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(key, null) ?: return defaults.map { VoiceCommandMatcher.normalize(it) }
        return VoiceCommandKeywords.parse(raw)
    }
}
