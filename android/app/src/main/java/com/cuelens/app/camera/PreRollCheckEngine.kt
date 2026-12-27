package com.cuelens.app.camera

/**
 * 开拍前 1 秒防翻车体检结果等级。
 */
enum class CheckSeverity(val label: String) {
    PASS("正常"),
    WARN("提醒"),
    CRITICAL("预警")
}

data class PreRollCheckItem(
    val key: String,
    val label: String,
    val valueText: String,
    val severity: CheckSeverity
)

data class PreRollCheckReport(
    val items: List<PreRollCheckItem>,
    val overallSeverity: CheckSeverity,
    val summary: String
)

object PreRollCheckEngine {
    /**
     * 纯 Kotlin 评估开拍前 5 项关键硬件与画质状态：电量、发热、存储、清晰度、稳定性。
     */
    fun evaluate(
        batteryPercent: Int,
        thermalStatus: Int,
        freeStorageGb: Float,
        sharpnessScore: Int,
        stabilityScore: Int
    ): PreRollCheckReport {
        val batteryItem = when {
            batteryPercent in 0..10 -> PreRollCheckItem("battery", "电量", "$batteryPercent%", CheckSeverity.CRITICAL)
            batteryPercent in 11..22 -> PreRollCheckItem("battery", "电量", "$batteryPercent%", CheckSeverity.WARN)
            batteryPercent >= 0 -> PreRollCheckItem("battery", "电量", "$batteryPercent%", CheckSeverity.PASS)
            else -> PreRollCheckItem("battery", "电量", "未知", CheckSeverity.PASS)
        }
        // Android PowerManager.THERMAL_STATUS_* : 0=NONE, 1=LIGHT, 2=MODERATE, 3=SEVERE, 4+=CRITICAL
        val thermalItem = when {
            thermalStatus >= 3 -> PreRollCheckItem("thermal", "温控", "过热", CheckSeverity.CRITICAL)
            thermalStatus == 2 -> PreRollCheckItem("thermal", "温控", "偏热", CheckSeverity.WARN)
            else -> PreRollCheckItem("thermal", "温控", "正常", CheckSeverity.PASS)
        }
        val storageItem = when {
            freeStorageGb < 0.8f -> PreRollCheckItem("storage", "存储", "${"%.1f".format(freeStorageGb)}GB", CheckSeverity.CRITICAL)
            freeStorageGb < 2.5f -> PreRollCheckItem("storage", "存储", "${"%.1f".format(freeStorageGb)}GB", CheckSeverity.WARN)
            else -> PreRollCheckItem("storage", "存储", "${"%.1f".format(freeStorageGb)}GB", CheckSeverity.PASS)
        }
        val sharpnessItem = when {
            sharpnessScore < 18 -> PreRollCheckItem("lens", "镜面", "偏糊", CheckSeverity.CRITICAL)
            sharpnessScore < 35 -> PreRollCheckItem("lens", "镜面", "略软", CheckSeverity.WARN)
            else -> PreRollCheckItem("lens", "镜面", "清晰", CheckSeverity.PASS)
        }
        val stabItem = when {
            stabilityScore < 42 -> PreRollCheckItem("stab", "防抖", "晃动", CheckSeverity.WARN)
            else -> PreRollCheckItem("stab", "防抖", "稳定", CheckSeverity.PASS)
        }

        val items = listOf(batteryItem, thermalItem, storageItem, sharpnessItem, stabItem)
        val overall = when {
            items.any { it.severity == CheckSeverity.CRITICAL } -> CheckSeverity.CRITICAL
            items.any { it.severity == CheckSeverity.WARN } -> CheckSeverity.WARN
            else -> CheckSeverity.PASS
        }
        val summary = when (overall) {
            CheckSeverity.CRITICAL -> items.first { it.severity == CheckSeverity.CRITICAL }.let { "开拍前预警：${it.label}${it.valueText}" }
            CheckSeverity.WARN -> items.first { it.severity == CheckSeverity.WARN }.let { "提醒：${it.label}${it.valueText}" }
            CheckSeverity.PASS -> "设备与镜头状态良好，可直接开拍"
        }
        return PreRollCheckReport(items = items, overallSeverity = overall, summary = summary)
    }

    /** 硬件类体检项：电量 / 温控 / 存储。镜面与防抖由实时画面指标统一判定，避免同一问题两套口径。 */
    val HARDWARE_KEYS: Set<String> = setOf("battery", "thermal", "storage")

    /**
     * 仅返回硬件类未通过项（[CheckSeverity.WARN] / [CheckSeverity.CRITICAL]），按紧急程度从高到低：
     * 预警优先于提醒；同级按 存储 > 温控 > 电量。
     *
     * 供 R14 现场拍摄质量助手转为短行动建议（如「存储将满，先导出再拍」）；不改变原有体检项与文案。
     */
    fun hardwareWarnings(report: PreRollCheckReport): List<PreRollCheckItem> {
        val keyRank = mapOf("storage" to 3, "thermal" to 2, "battery" to 1)
        return report.items
            .filter { it.key in HARDWARE_KEYS && it.severity != CheckSeverity.PASS }
            .sortedWith(
                compareByDescending<PreRollCheckItem> { if (it.severity == CheckSeverity.CRITICAL) 1 else 0 }
                    .thenByDescending { keyRank[it.key] ?: 0 }
            )
    }
}
