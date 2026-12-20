package com.cuelens.app.data

import android.content.Context
import com.cuelens.app.styledna.StyleDnaEngineInfo
import com.cuelens.app.styledna.StyleDnaStore

/** 个人创作风格档案（Style DNA）本机私有持久化，仅存 SharedPreferences，绝不上传。 */
class StyleDnaPreferences(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(
        StyleDnaEngineInfo.PREF_NAME,
        Context.MODE_PRIVATE
    )
    private val store = StyleDnaStore()

    init {
        restore()
    }

    @Synchronized
    fun store(): StyleDnaStore = store

    @Synchronized
    fun persist() {
        prefs.edit().putString("state_json", store.encodeJson()).apply()
    }

    @Synchronized
    fun clear() {
        store.clear()
        prefs.edit().clear().apply()
    }

    @Synchronized
    fun restore() {
        store.decodeAndRestore(prefs.getString("state_json", null))
    }
}
