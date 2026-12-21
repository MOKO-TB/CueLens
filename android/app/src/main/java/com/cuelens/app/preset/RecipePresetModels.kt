package com.cuelens.app.preset

import org.json.JSONArray
import org.json.JSONObject

/**
 * 可复用「剪辑配方」预设（零 Room 迁移，序列化存入 SharedPreferences / 随工程包共享）。
 */
data class RecipePreset(
    val id: String,
    val name: String,
    val colorLut: String = "ORIGINAL",
    val subtitleStyle: String = "CLASSIC_DARK",
    val bgmTrack: String = "CAFE_LOFI",
    val aspectRatio: String = "ORIGINAL",
    val ambienceType: String = "OFF",
    val progressBarEnabled: Boolean = true,
    val createdAtMs: Long = System.currentTimeMillis()
)

object RecipePresetCodec {
    val BUILT_IN: List<RecipePreset> = listOf(
        RecipePreset(
            id = "builtin_film_cafe",
            name = "胶片探店",
            colorLut = "WARM_FILM",
            subtitleStyle = "CLASSIC_DARK",
            bgmTrack = "CAFE_LOFI",
            aspectRatio = "PORTRAIT_9_16",
            ambienceType = "WARM_CAFE",
            progressBarEnabled = true
        ),
        RecipePreset(
            id = "builtin_clean_vlog",
            name = "清爽Vlog",
            colorLut = "ORIGINAL",
            subtitleStyle = "MINIMAL_WHITE",
            bgmTrack = "CITY_WALK",
            aspectRatio = "LANDSCAPE_16_9",
            ambienceType = "CITY_AMBIENCE",
            progressBarEnabled = true
        )
    )

    fun encodeList(presets: List<RecipePreset>): String {
        val arr = JSONArray()
        presets.forEach { p ->
            arr.put(JSONObject().apply {
                put("id", p.id)
                put("name", p.name)
                put("colorLut", p.colorLut)
                put("subtitleStyle", p.subtitleStyle)
                put("bgmTrack", p.bgmTrack)
                put("aspectRatio", p.aspectRatio)
                put("ambienceType", p.ambienceType)
                put("progressBarEnabled", p.progressBarEnabled)
                put("createdAtMs", p.createdAtMs)
            })
        }
        return arr.toString()
    }

    fun decodeList(json: String): List<RecipePreset> {
        if (json.isBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(json)
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                RecipePreset(
                    id = o.optString("id", "preset_$i"),
                    name = o.optString("name", "未命名配方"),
                    colorLut = o.optString("colorLut", "ORIGINAL"),
                    subtitleStyle = o.optString("subtitleStyle", "CLASSIC_DARK"),
                    bgmTrack = o.optString("bgmTrack", "CAFE_LOFI"),
                    aspectRatio = o.optString("aspectRatio", "ORIGINAL"),
                    ambienceType = o.optString("ambienceType", "OFF"),
                    progressBarEnabled = o.optBoolean("progressBarEnabled", true),
                    createdAtMs = o.optLong("createdAtMs", 0L)
                )
            }
        }.getOrDefault(emptyList())
    }
}
