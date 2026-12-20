package com.cuelens.app.styledna

import com.cuelens.app.model.ColorLutPreset
import com.cuelens.app.model.NarrativeStyle
import com.cuelens.app.model.ShotType
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/**
 * 个人创作风格档案（Style DNA）纯 Kotlin 存储与统计引擎。
 *
 * - 线程安全（内部同步锁）；
 * - 仅使用 `org.json` 编解码，可在 JVM 单元测试中直接覆盖；
 * - 样本不足（< 2 条）且无手动覆盖时，绝不编造画像、不自动调制参数。
 */
class StyleDnaStore {
    private val observations = mutableListOf<StyleDnaObservation>()
    private var overrides = StyleDnaOverrides()

    @Synchronized
    fun recordObservation(obs: StyleDnaObservation) {
        val sanitized = obs.copy(
            avgClipDurationSec = obs.avgClipDurationSec.coerceIn(0.4f, 60f),
            voiceRetainRatio = obs.voiceRetainRatio.coerceIn(0f, 1f),
            source = obs.source.trim().ifBlank { "MANUAL" }.take(32),
            dominantShotType = obs.dominantShotType.trim().ifBlank { ShotType.MEDIUM.name },
            lutName = obs.lutName.trim().ifBlank { ColorLutPreset.ORIGINAL.name },
            narrativeStyleName = obs.narrativeStyleName.trim().ifBlank { NarrativeStyle.GUIDE.name },
            stanceRoleName = obs.stanceRoleName.trim().take(48)
        )
        observations.add(sanitized)
        while (observations.size > StyleDnaEngineInfo.MAX_OBSERVATIONS) {
            observations.removeAt(0)
        }
    }

    @Synchronized
    fun updateOverrides(next: StyleDnaOverrides) {
        overrides = next
    }

    @Synchronized
    fun clear() {
        observations.clear()
        overrides = StyleDnaOverrides()
    }

    @Synchronized
    fun snapshot(): StyleDnaSnapshot = StyleDnaSnapshot(
        observations = observations.toList(),
        overrides = overrides
    )

    @Synchronized
    fun restore(snapshot: StyleDnaSnapshot) {
        observations.clear()
        observations.addAll(snapshot.observations.takeLast(StyleDnaEngineInfo.MAX_OBSERVATIONS))
        overrides = snapshot.overrides
    }

    @Synchronized
    fun computeProfile(): StyleDnaProfile {
        val list = observations.toList()
        val count = list.size
        val distinctProjects = list.map { it.projectId }.distinct().size
        val demoCount = list.count { it.isDemoData }
        val isMature = count >= StyleDnaEngineInfo.MIN_OBSERVATIONS_FOR_AUTO
        val currentOverrides = overrides

        val avgSec = if (count > 0) list.map { it.avgClipDurationSec }.average().toFloat() else 0f
        val pace = currentOverrides.paceOverride
            ?: if (count > 0) PacePreference.fromAvgDurationSec(avgSec) else null

        val topShot = if (count > 0) {
            modeOf(list.map { it.dominantShotType })?.let { ShotType.fromNameSafe(it) }
        } else null

        val topLut = currentOverrides.lutOverride?.let { ColorLutPreset.fromNameSafe(it) }
            ?: if (count > 0) modeOf(list.map { it.lutName })?.let { ColorLutPreset.fromNameSafe(it) } else null

        val topStyle = currentOverrides.styleOverride?.let { NarrativeStyle.fromNameSafe(it) }
            ?: if (count > 0) modeOf(list.map { it.narrativeStyleName })?.let { NarrativeStyle.fromNameSafe(it) } else null

        val topStance = modeOf(list.mapNotNull { it.stanceRoleName.takeIf { s -> s.isNotBlank() } }).orEmpty()

        val avgVoiceRatio = if (count > 0) list.map { it.voiceRetainRatio }.average().toFloat() else 0f
        val voicePercent = currentOverrides.preferKeepVoice?.let { if (it) 100 else 0 }
            ?: (avgVoiceRatio * 100f).toInt().coerceIn(0, 100)

        val evidence = mutableListOf<String>()
        if (count > 0) {
            val demoNote = if (demoCount > 0) "（含演示工程操作 $demoCount 次）" else ""
            evidence += "样本来源：近 $count 次创作操作，覆盖 $distinctProjects 个项目$demoNote。"
            evidence += "镜头节奏：平均 ${formatOneDecimal(avgSec)}s/镜 → ${PacePreference.fromAvgDurationSec(avgSec).displayName}" +
                (currentOverrides.paceOverride?.let { "（已手动覆盖为 ${it.displayName}）" } ?: "")
            topShot?.let { evidence += "常用景别：${it.label}" }
            topLut?.let {
                evidence += "常用影调：${it.displayName}" +
                    (currentOverrides.lutOverride?.let { "（手动覆盖）" } ?: "")
            }
            topStyle?.let {
                evidence += "常用风格：${it.displayName}" +
                    (currentOverrides.styleOverride?.let { "（手动覆盖）" } ?: "")
            }
            evidence += "口述保留：均值 ${(avgVoiceRatio * 100f).toInt().coerceIn(0, 100)}%" +
                (currentOverrides.preferKeepVoice?.let { if (it) "（已手动设：优先保留）" else "（已手动设：精简少说）" } ?: "")
        } else if (currentOverrides.hasAnyManualOverride()) {
            evidence += "尚无历史统计样本，当前仅使用你手动指定的覆盖偏好。"
        } else {
            evidence += "尚无创作记录。完成导出、切换版本或衍生多版本后将自动在本机累计（不上传）。"
        }

        val summaryLine = when {
            !currentOverrides.enabled -> "已关闭风格 DNA，始终使用通用方案"
            !isMature && !currentOverrides.hasAnyManualOverride() ->
                "样本积累中（$count/${StyleDnaEngineInfo.MIN_OBSERVATIONS_FOR_AUTO}），暂不自动生效"
            else -> buildList {
                pace?.let {
                    val dur = if (currentOverrides.paceOverride != null || count == 0) {
                        it.displayName
                    } else {
                        "${it.displayName} ${formatOneDecimal(avgSec)}s/镜"
                    }
                    add(dur)
                }
                topLut?.let { add(it.displayName) }
                topStyle?.let { add(it.displayName) }
                if (count > 0 || currentOverrides.preferKeepVoice != null) {
                    add("保留口述 ${voicePercent}%")
                }
            }.joinToString(" · ").ifBlank { "已启用，等待更多偏好" }
        }

        return StyleDnaProfile(
            sampleCount = count,
            distinctProjectCount = distinctProjects,
            demoSampleCount = demoCount,
            isMature = isMature,
            avgClipDurationSec = avgSec,
            pace = pace,
            preferredShotType = topShot,
            preferredLut = topLut,
            preferredNarrativeStyle = topStyle,
            preferredStanceRole = topStance,
            voiceRetainPercent = voicePercent,
            summaryLine = summaryLine,
            evidenceLines = evidence,
            overrides = currentOverrides
        )
    }

    /** 计算本次编排 / 一键应用的确定性调制参数。 */
    @Synchronized
    fun computeModulation(requireAutoApply: Boolean = true): StyleDnaModulation {
        val profile = computeProfile()
        val ov = profile.overrides
        if (!ov.enabled) {
            return StyleDnaModulation(
                applied = false,
                explanationBanner = "风格 DNA 已关闭，当前使用通用方案"
            )
        }
        if (requireAutoApply && !ov.autoApplyEnabled) {
            return StyleDnaModulation(
                applied = false,
                explanationBanner = "已关闭自动应用，当前使用通用方案（可点「应用到当前项目」手动生效）"
            )
        }
        if (!profile.isMature && !ov.hasAnyManualOverride()) {
            return StyleDnaModulation(
                applied = false,
                explanationBanner = "样本积累中（${profile.sampleCount}/${StyleDnaEngineInfo.MIN_OBSERVATIONS_FOR_AUTO}），暂不自动应用风格 DNA"
            )
        }
        val keepVoice = ov.preferKeepVoice ?: (profile.sampleCount > 0 && profile.voiceRetainPercent >= 65)
        val bonus = when {
            ov.preferKeepVoice == true -> 0.2f
            ov.preferKeepVoice == false -> -0.15f
            profile.sampleCount > 0 && profile.voiceRetainPercent >= 65 -> 0.15f
            profile.sampleCount > 0 && profile.voiceRetainPercent <= 30 -> -0.1f
            else -> 0f
        }
        val sourceDesc = if (profile.sampleCount >= StyleDnaEngineInfo.MIN_OBSERVATIONS_FOR_AUTO) {
            "基于近 ${profile.sampleCount} 次本机创作" +
                if (profile.demoSampleCount > 0) "（含演示 ${profile.demoSampleCount} 次）" else ""
        } else {
            "基于你的手动风格覆盖"
        }
        val banner = "已参考个人风格 DNA（$sourceDesc：${profile.summaryLine}）" +
            if (keepVoice && profile.sampleCount == 0 && ov.preferKeepVoice == null) "" else ""
        return StyleDnaModulation(
            applied = true,
            targetClipMs = profile.pace?.targetClipMs,
            recommendedLut = profile.preferredLut,
            recommendedStyle = profile.preferredNarrativeStyle,
            voiceWeightBonus = bonus,
            explanationBanner = banner
        )
    }

    @Synchronized
    fun encodeJson(): String {
        val root = JSONObject()
        val ovObj = JSONObject()
            .put("enabled", overrides.enabled)
            .put("autoApplyEnabled", overrides.autoApplyEnabled)
            .put("paceOverride", overrides.paceOverride?.name ?: "")
            .put("lutOverride", overrides.lutOverride ?: "")
            .put("styleOverride", overrides.styleOverride ?: "")
            .put(
                "preferKeepVoice",
                when (overrides.preferKeepVoice) {
                    true -> "TRUE"
                    false -> "FALSE"
                    null -> ""
                }
            )
        root.put("overrides", ovObj)
        val arr = JSONArray()
        observations.forEach { obs ->
            arr.put(
                JSONObject()
                    .put("projectId", obs.projectId)
                    .put("timestampMs", obs.timestampMs)
                    .put("source", obs.source)
                    .put("avgClipDurationSec", obs.avgClipDurationSec.toDouble())
                    .put("dominantShotType", obs.dominantShotType)
                    .put("lutName", obs.lutName)
                    .put("narrativeStyleName", obs.narrativeStyleName)
                    .put("stanceRoleName", obs.stanceRoleName)
                    .put("voiceRetainRatio", obs.voiceRetainRatio.toDouble())
                    .put("isDemoData", obs.isDemoData)
            )
        }
        root.put("observations", arr)
        return root.toString()
    }

    @Synchronized
    fun decodeAndRestore(raw: String?) {
        if (raw.isNullOrBlank()) {
            clear()
            return
        }
        val root = runCatching { JSONObject(raw) }.getOrNull() ?: run {
            clear()
            return
        }
        val ovObj = root.optJSONObject("overrides")
        val nextOverrides = if (ovObj != null) {
            StyleDnaOverrides(
                enabled = ovObj.optBoolean("enabled", true),
                autoApplyEnabled = ovObj.optBoolean("autoApplyEnabled", true),
                paceOverride = PacePreference.fromNameSafe(ovObj.optString("paceOverride").takeIf { it.isNotBlank() }),
                lutOverride = ovObj.optString("lutOverride").takeIf { it.isNotBlank() },
                styleOverride = ovObj.optString("styleOverride").takeIf { it.isNotBlank() },
                preferKeepVoice = when (ovObj.optString("preferKeepVoice")) {
                    "TRUE" -> true
                    "FALSE" -> false
                    else -> null
                }
            )
        } else {
            StyleDnaOverrides()
        }
        val arr = root.optJSONArray("observations") ?: JSONArray()
        val parsed = mutableListOf<StyleDnaObservation>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            parsed.add(
                StyleDnaObservation(
                    projectId = o.optLong("projectId", 0L),
                    timestampMs = o.optLong("timestampMs", 0L),
                    source = o.optString("source", "MANUAL"),
                    avgClipDurationSec = o.optDouble("avgClipDurationSec", 3.0).toFloat().coerceIn(0.4f, 60f),
                    dominantShotType = o.optString("dominantShotType", ShotType.MEDIUM.name),
                    lutName = o.optString("lutName", ColorLutPreset.ORIGINAL.name),
                    narrativeStyleName = o.optString("narrativeStyleName", NarrativeStyle.GUIDE.name),
                    stanceRoleName = o.optString("stanceRoleName", ""),
                    voiceRetainRatio = o.optDouble("voiceRetainRatio", 0.5).toFloat().coerceIn(0f, 1f),
                    isDemoData = o.optBoolean("isDemoData", false)
                )
            )
        }
        restore(StyleDnaSnapshot(observations = parsed, overrides = nextOverrides))
    }

    private fun modeOf(values: List<String>): String? {
        if (values.isEmpty()) return null
        val counts = LinkedHashMap<String, Int>()
        // 逆序计数确保平票时偏向最近一次创作偏好
        for (i in values.lastIndex downTo 0) {
            val key = values[i]
            counts[key] = (counts[key] ?: 0) + 1
        }
        return counts.maxByOrNull { it.value }?.key
    }

    private fun formatOneDecimal(value: Float): String =
        String.format(Locale.US, "%.1f", value)
}
