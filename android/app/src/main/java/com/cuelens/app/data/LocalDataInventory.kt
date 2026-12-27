package com.cuelens.app.data

import android.content.Context
import android.os.Environment
import com.cuelens.app.audio.EdgeAsrModelManager
import com.cuelens.app.audio.EdgeAsrModelPreset
import com.cuelens.app.privacy.PrivacyDataFlowBuilder
import com.cuelens.app.ui.components.PrivacyAccessType
import com.cuelens.app.ui.components.PrivacyConsentStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** 面板上可执行的局部清除动作。 */
enum class LocalDataClearAction(val label: String, val confirmText: String) {
    FEEDBACK_CALIBRATION("清除校准", "将删除本机的景别 / 画质纠正与提示反馈记录，缺口建议恢复默认。"),
    CONSENT_AUDIT("清除审计日志", "将删除本机记录的隐私授权确认时间，相关访问下次使用前会重新弹出说明。"),
    TELEMETRY("清除遥测", "将删除本机的端云调用次数 / 字节数记录（不含任何画面或文本内容）。"),
    FEEDBACK_PANEL("清除反馈", "将删除本机全部体验反馈与对照评测记录。"),
    TRIAL_BENCHMARK("清除试用记录", "将删除本机全部真人试用匿名记录并撤回试用记录/原片分享同意，不影响已有成片与工程。"),
    STYLE_DNA("清除风格 DNA", "将删除本机统计的个人创作风格档案与偏好覆盖，编排恢复通用默认。"),
    API_KEY("清除 Key", "将清空本机保存的 API Key（Base URL 与模型名保留），云端路径全部关闭。"),
    EXPORT_RECEIPTS("清除导出回执", "将删除本机全部成片导出回执索引（回执编号与 MP4 元数据关联），不影响已导出的成片与系统相册。");
}

/** 本机存储的一类数据：位置、占用、数量与可用的清除动作。 */
data class LocalDataCategory(
    val key: String,
    val title: String,
    val location: String,
    val sizeBytes: Long,
    val countLabel: String,
    val detail: String,
    val clearAction: LocalDataClearAction? = null
)

/**
 * 本机数据盘点：只读取真实存储（数据库文件、应用私有目录、SharedPreferences、外部私有目录），
 * 不做任何估算或推测；面板展示的每一项都能对应到设备上的一个具体位置。
 */
object LocalDataInventory {

    val PREF_FILE_NAMES = listOf(
        "cuelens_settings",
        "cuelens_feedback",
        "cuelens_feedback_panel",
        "cuelens_trial_benchmark",
        "cuelens_style_dna",
        "cuelens_privacy_consent",
        "cuelens_widget_state",
        "cuelens_recycle_bin",
        "cuelens_export_receipts"
    )

    suspend fun scan(context: Context, hasApiKey: Boolean): List<LocalDataCategory> =
        withContext(Dispatchers.IO) {
            val app = context.applicationContext
            val dao = CueDatabase.getInstance(app).cueDao()
            val projects = dao.getAllProjectsOnce()
            val clips = dao.getAllClipsOnce()
            val telemetryCount = dao.getTelemetryRecords().size
            val dbBytes = listOf("cuelens_local.db", "cuelens_local.db-wal", "cuelens_local.db-shm")
                .sumOf { name -> File(app.getDatabasePath("cuelens_local.db").parentFile, name).length() }

            val mediaDirs = listOf("clips", "thumbs", "voiceover", "sfx", "demo_clips", "bgm", "timelapse", "imported_bundles", "crash_logs", "recycle_bin")
            val mediaBytes = mediaDirs.sumOf { dirSize(File(app.filesDir, it)) }
            val mediaFiles = mediaDirs.sumOf { countFiles(File(app.filesDir, it)) }

            val modelDir = File(app.filesDir, "edge_asr")
            val modelBytes = dirSize(modelDir)
            val installedPresets = EdgeAsrModelPreset.entries.filter { EdgeAsrModelManager.isModelInstalled(app, it) }

            val calibration = runCatching { FeedbackPreferences(app).calibration().snapshot() }.getOrNull()
            val calibrationCount = calibration?.let { it.shotCorrections.size + it.qualityCorrections.size + it.rejectedHintTypes.size + it.usefulHintTypes.size } ?: 0
            val styleDnaCount = runCatching { StyleDnaPreferences(app).store().snapshot().observations.size }.getOrDefault(0)
            val panelSnap = runCatching { FeedbackPanelPreferences(app).store().snapshot() }.getOrNull()
            val panelCount = panelSnap?.let { it.feedbacks.size + it.comparisons.size } ?: 0
            val trialSnap = runCatching { TrialBenchmarkPreferences(app).store().snapshot() }.getOrNull()
            val trialCount = trialSnap?.records?.size ?: 0
            val receiptCount = runCatching { ExportReceiptStore.count(app) }.getOrDefault(0)
            val consentCount = PrivacyAccessType.entries.count { PrivacyConsentStore.hasConsented(app, it) }

            val exportDirs = listOfNotNull(
                app.getExternalFilesDir(Environment.DIRECTORY_MOVIES),
                app.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS),
                app.getExternalFilesDir(null)?.let { File(it, "exports") }
            )
            val exportBytes = exportDirs.sumOf { dirSize(it) }
            val exportFiles = exportDirs.sumOf { countFiles(it) }

            listOf(
                LocalDataCategory(
                    key = "metadata",
                    title = "项目与片段元数据",
                    location = "应用私有目录 databases/cuelens_local.db（Room 数据库）",
                    sizeBytes = dbBytes,
                    countLabel = "${projects.size} 个项目 · ${clips.size} 段片段",
                    detail = "项目 / 镜头槽位 / 片段裁剪与字幕 / 事实核对 / 时间线版本 / 手动、模板与敏感自动脱敏框坐标 / 敏感扫描记录 / 端云遥测（仅次数与字节数）。"
                ),
                LocalDataCategory(
                    key = "media",
                    title = "原片副本、配乐、工程包与临时帧",
                    location = "应用私有目录 files/clips · thumbs · voiceover · bgm · timelapse · imported_bundles · crash_logs · recycle_bin",
                    sizeBytes = mediaBytes,
                    countLabel = "$mediaFiles 个文件",
                    detail = "相册导入的原片副本、现场录制原片、AI 配音 WAV、程序化配乐/环境声床、定格临时帧与导入的便携工程包媒体；系统相册原件不受影响。"
                ),
                LocalDataCategory(
                    key = "models",
                    title = "内置 / 下载的离线语音模型",
                    location = "应用私有目录 files/edge_asr",
                    sizeBytes = modelBytes,
                    countLabel = if (installedPresets.isEmpty()) "尚未解压" else installedPresets.joinToString(" · ") { it.displayName },
                    detail = "随安装包提供的 Paraformer-zh-small INT8 模型（删除后下次使用自动恢复）与可选下载的大模型（需重新下载）。"
                ),
                LocalDataCategory(
                    key = "narrative_model",
                    title = "端侧叙事小模型（0.5B–1.5B GGUF，可选）",
                    location = "应用私有目录 files/edge_narrative_models",
                    sizeBytes = dirSize(File(app.filesDir, "edge_narrative_models")),
                    countLabel = "${countFiles(File(app.filesDir, "edge_narrative_models"))} 个文件",
                    detail = "用户在设置页可选下载或导入的 GGUF 量化小模型与校验清单（含大小 / SHA-256 / 许可标注），默认不随包分发；当前构建未集成端侧推理运行时，权重不会被加载执行；「全部清除」时一并删除。"
                ),
                LocalDataCategory(
                    key = "semantic",
                    title = "端侧语义向量缓存（MobileCLIP）",
                    location = "应用私有目录 files/edge_semantic",
                    sizeBytes = dirSize(File(app.filesDir, "edge_semantic")),
                    countLabel = "${countFiles(File(app.filesDir, "edge_semantic"))} 个文件",
                    detail = "可插拔 MobileCLIP 图文语义检索的 512 维向量缓存（TSV：片段编号、原片指纹、模型版本与向量数值，不含画面或文本）；当前构建未启用端侧推理，通常为空；「全部清除」时一并删除。"
                ),
                LocalDataCategory(
                    key = "calibration",
                    title = "反馈校准",
                    location = "SharedPreferences cuelens_feedback（应用私有）",
                    sizeBytes = prefFileBytes(app, "cuelens_feedback"),
                    countLabel = "$calibrationCount 条纠正记录",
                    detail = "你对景别 / 画质标签的纠正与对缺口提示「有用 / 没用」的反馈，只用于调整本机建议，从不上传。",
                    clearAction = LocalDataClearAction.FEEDBACK_CALIBRATION
                ),
                LocalDataCategory(
                    key = "style_dna",
                    title = "个人创作风格档案（Style DNA）",
                    location = "SharedPreferences cuelens_style_dna（应用私有）",
                    sizeBytes = prefFileBytes(app, "cuelens_style_dna"),
                    countLabel = "$styleDnaCount 条创作样本",
                    detail = "端侧确定性统计的节奏、景别、影调、风格与口述保留偏好（仅存轻量数值与枚举，非 AI 模型），从不上传云端。",
                    clearAction = LocalDataClearAction.STYLE_DNA
                ),
                LocalDataCategory(
                    key = "panel",
                    title = "体验反馈与对照评测",
                    location = "SharedPreferences cuelens_feedback_panel（应用私有）",
                    sizeBytes = prefFileBytes(app, "cuelens_feedback_panel"),
                    countLabel = "$panelCount 条记录",
                    detail = "结构化试用反馈与「CueLens vs 系统相机」对照记录，匿名、仅存本机；只有你主动导出才生成文件。",
                    clearAction = LocalDataClearAction.FEEDBACK_PANEL
                ),
                LocalDataCategory(
                    key = "trial_benchmark",
                    title = "真人试用匿名记录（任务卡 10）",
                    location = "SharedPreferences cuelens_trial_benchmark（应用私有）",
                    sizeBytes = prefFileBytes(app, "cuelens_trial_benchmark"),
                    countLabel = "$trialCount 条匿名试用记录",
                    detail = "仅记录匿名会话/参与者编号、版本标签、任务类型、耗时、是否完成、撤销与错误类别、候选命中/缺口/推荐/原意检查计数；需明确同意后记录，不含原话、原片、文件路径、地点或设备标识；可查看、逐条删除或一键清除。",
                    clearAction = LocalDataClearAction.TRIAL_BENCHMARK
                ),
                LocalDataCategory(
                    key = "audit",
                    title = "隐私授权审计日志",
                    location = "SharedPreferences cuelens_privacy_consent（应用私有）",
                    sizeBytes = prefFileBytes(app, "cuelens_privacy_consent"),
                    countLabel = "已确认 $consentCount / ${PrivacyAccessType.entries.size} 项授权",
                    detail = "记录你何时同意相机 / 相册 / 音乐 / 导出 / 反馈弹访，用于避免重复弹窗；不含任何个人身份信息。",
                    clearAction = LocalDataClearAction.CONSENT_AUDIT
                ),
                LocalDataCategory(
                    key = "telemetry",
                    title = "端云遥测记录",
                    location = "Room 数据库 telemetry_records 表",
                    sizeBytes = 0L,
                    countLabel = "$telemetryCount 条",
                    detail = "仅记录任务类型、引擎标签、原始视频字节数、云端载荷字节数与耗时，用于说明「是否上传了多少」；不含画面或文本。",
                    clearAction = LocalDataClearAction.TELEMETRY
                ),
                LocalDataCategory(
                    key = "apikey",
                    title = "API Key 与端云配置",
                    location = run {
                        val enc = runCatching {
                            app.getSharedPreferences("cuelens_settings", Context.MODE_PRIVATE)
                                .getBoolean("vlm_api_key_encrypted_flag", false)
                        }.getOrDefault(false)
                        if (hasApiKey && enc) {
                            "SharedPreferences cuelens_settings（Keystore AES-256-GCM 加密）"
                        } else if (hasApiKey) {
                            "SharedPreferences cuelens_settings（应用私有，明文回退）"
                        } else {
                            "SharedPreferences cuelens_settings（应用私有）"
                        }
                    },
                    sizeBytes = prefFileBytes(app, "cuelens_settings"),
                    countLabel = if (hasApiKey) "已配置 Key" else "未配置 Key",
                    detail = run {
                        val enc = runCatching {
                            app.getSharedPreferences("cuelens_settings", Context.MODE_PRIVATE)
                                .getBoolean("vlm_api_key_encrypted_flag", false)
                        }.getOrDefault(false)
                        PrivacyDataFlowBuilder.build(hasApiKey, emptyList(), apiKeyEncrypted = enc).apiKeyStorageNote +
                            " 「全部本地数据清除」时同时删除 Android Keystore 中的 API Key 加密密钥（cuelens_vlm_api_key_v1）与回执签名密钥（cuelens_receipt_sign_v1）。"
                    },
                    clearAction = if (hasApiKey) LocalDataClearAction.API_KEY else null
                ),
                LocalDataCategory(
                    key = "export_receipts",
                    title = "成片导出回执索引",
                    location = "SharedPreferences cuelens_export_receipts（应用私有）",
                    sizeBytes = prefFileBytes(app, "cuelens_export_receipts"),
                    countLabel = "$receiptCount 条导出回执",
                    detail = "记录本机导出成片对应的回执编号与写入 MP4 的元数据键值（键名为成片路径的 SHA-256 前 24 位，不含路径、素材原名或设备标识）；仅用于导出后按成片反查同一回执编号，从不上传；随「全部本地数据清除」一并清空。",
                    clearAction = LocalDataClearAction.EXPORT_RECEIPTS
                ),
                LocalDataCategory(
                    key = "exports",
                    title = "导出成片、字幕与说明文档",
                    location = "应用专属外部目录 Android/data/com.cuelens.app/files/{Movies/CueLens · Documents/CueLens · exports}（非公共 Documents/Movies）",
                    sizeBytes = exportBytes,
                    countLabel = "$exportFiles 个文件",
                    detail = "Media3 导出的 MP4、SRT / ASS / OTIO、`.cuelens.zip` 便携工程包、AI 决策说明与反馈导出文件；已写入系统相册的成片由系统管理，不在此列。"
                ),
                LocalDataCategory(
                    key = "cache",
                    title = "临时缓存",
                    location = "应用私有目录 cache",
                    sizeBytes = dirSize(app.cacheDir),
                    countLabel = "${countFiles(app.cacheDir)} 个文件",
                    detail = "音效预览、混音预渲染、封面候选等临时文件，系统存储不足时可自动回收。"
                )
            )
        }

    fun totalBytes(categories: List<LocalDataCategory>): Long = categories.sumOf { it.sizeBytes }

    fun prefFileBytes(context: Context, prefName: String): Long {
        val sharedPrefsDir = File(context.applicationContext.filesDir.parentFile, "shared_prefs")
        return File(sharedPrefsDir, "$prefName.xml").length()
    }

    fun dirSize(dir: File): Long {
        if (!dir.exists()) return 0L
        if (dir.isFile) return dir.length()
        var total = 0L
        dir.walkTopDown().forEach { f -> if (f.isFile) total += f.length() }
        return total
    }

    fun countFiles(dir: File): Int {
        if (!dir.exists()) return 0
        if (dir.isFile) return 1
        return dir.walkTopDown().count { it.isFile }
    }
}
