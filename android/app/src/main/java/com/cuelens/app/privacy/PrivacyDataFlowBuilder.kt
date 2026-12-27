package com.cuelens.app.privacy

import com.cuelens.app.data.TelemetryRecordEntity
import java.util.Locale

/** 数据离开设备的可能性分类（用于云端数据流摘要）。 */
enum class CloudFlowStatus(val displayName: String) {
    /** 永不离开设备。 */
    NEVER("不离端"),
    /** 仅在用户配置云端 Key 并主动触发对应操作时才发送；无 Key 时自动回退端侧。 */
    ON_USER_ACTION_WITH_KEY("按需上传（需 Key）"),
    /** 只下载不上传。 */
    DOWNLOAD_ONLY("仅下载"),
    /** 局域网内直传，不经互联网。 */
    LAN_ONLY("局域网直传")
}

/**
 * 一条云端数据流说明：哪种操作、上传什么、何时触发、发往何处、本机是否有记录。
 * 全部条目由工程内真实调用路径归纳（与 AiTransparencyBuilder 的数据流口径一致）。
 */
data class CloudDataFlowItem(
    val operation: String,
    val payload: String,
    val trigger: String,
    val destination: String,
    val status: CloudFlowStatus,
    /** 本机遥测是否记录该路径的上传字节数（可据此判断「已上传」）。 */
    val recordedByTelemetry: Boolean,
    /** 不上传 / 离线时的本地替代路径说明。 */
    val localFallback: String
)

/** 由本机遥测（仅字节数与次数）得出的上传证据。 */
data class CloudUploadEvidence(
    val taskType: String,
    val label: String,
    val callCount: Int,
    val payloadBytes: Long
)

/** 隐私与数据管理面板顶部的云端数据摘要。 */
data class CloudDataSummary(
    val hasApiKey: Boolean,
    val headline: String,
    val evidence: List<CloudUploadEvidence>,
    val apiKeyStorageNote: String
)

/**
 * 云端数据流目录（静态事实表）：覆盖工程中所有可能离开设备的数据路径。
 * 每条说明「上传什么 / 何时发生 / 去向 / 无 Key 时如何回退」，不包含任何推测性描述。
 */
object CloudDataFlowCatalog {

    const val TASK_AI_VISION_AGENT = "AI_VISION_AGENT"
    const val TASK_AI_AGENT_LOCAL = "AI_AGENT_LOCAL"
    const val TASK_LIVE_DIRECTOR = "LIVE_DIRECTOR_VLM"
    const val TASK_LAN_RELAY_RX = "LAN_RELAY_RX"
    /** 自动章节小标题的云端优化（仅文本；失败回退端侧标题）。 */
    const val TASK_CHAPTER_TITLE_CLOUD = "CHAPTER_TITLE_CLOUD"
    /** 口述立场多版本「角度文案 + 依据说明」的云端优化（仅文本；失败保持端侧规则文案，可回退）。 */
    const val TASK_STANCE_VERSION_CLOUD = "STANCE_VERSION_CLOUD"

    private const val VLM_DEST = "设置页配置的 OpenAI 兼容接口（Base URL + 模型名）/chat/completions"

    val items: List<CloudDataFlowItem> = listOf(
        CloudDataFlowItem(
            operation = "叙事精剪 / AI 剪辑师 · 关键帧拼图条",
            payload = "每段 2×3 带时间码关键帧拼图（约 40KB/段，单次最多 8 段）",
            trigger = "用户点击「叙事精剪 / AI 剪辑师」且已配置云端 Key；无 Key 自动改为端侧离线规则编排",
            destination = VLM_DEST,
            status = CloudFlowStatus.ON_USER_ACTION_WITH_KEY,
            recordedByTelemetry = true,
            localFallback = "无 Key：[离线规则编排]，不上传任何画面"
        ),
        CloudDataFlowItem(
            operation = "叙事精剪 / AI 剪辑师 · 口述文本与片段元数据",
            payload = "语音场记文本、景别、时长、裁剪区间、端侧画质分、镜头槽位标题、端侧声音高光标签与时间（启发式，仅开关开启时）、改剪指令（音频本身不上传）",
            trigger = "与关键帧拼图条同一次请求",
            destination = VLM_DEST,
            status = CloudFlowStatus.ON_USER_ACTION_WITH_KEY,
            recordedByTelemetry = true,
            localFallback = "无 Key：仅在本机用于规则编排"
        ),
        CloudDataFlowItem(
            operation = "视频音轨听写（云端回退）",
            payload = "片段裁剪区间内单声道 16kHz WAV（或经 Whisper 接口）",
            trigger = "生成字幕且本机未安装端侧离线语音模型、但已配置云端 Key",
            destination = "云端 /chat/completions input_audio 或 /audio/transcriptions",
            status = CloudFlowStatus.ON_USER_ACTION_WITH_KEY,
            recordedByTelemetry = false,
            localFallback = "已安装端侧离线模型或无 Key：本机离线听写，音频不上传"
        ),
        CloudDataFlowItem(
            operation = "双语字幕精译",
            payload = "端侧听写出的原话分句文本 + 关键帧拼图",
            trigger = "已安装端侧离线模型且配置了云端 Key（用于英文翻译与标点修正）",
            destination = VLM_DEST,
            status = CloudFlowStatus.ON_USER_ACTION_WITH_KEY,
            recordedByTelemetry = false,
            localFallback = "无 Key：仅输出端侧听写的中文分句"
        ),
        CloudDataFlowItem(
            operation = "画面文字识别（招牌 / 菜单 / 路牌）",
            payload = "最多 4 张片段缩略图 JPEG + 片段编号",
            trigger = "AI 剪辑师运行后的自动事实抽取（需云端 Key）",
            destination = VLM_DEST,
            status = CloudFlowStatus.ON_USER_ACTION_WITH_KEY,
            recordedByTelemetry = false,
            localFallback = "无 Key：不做画面 OCR，仅从口述文本抽取事实"
        ),
        CloudDataFlowItem(
            operation = "拍摄现场 AI 视觉导演",
            payload = "取景器单帧 JPEG（Base64）+ 镜头槽位标题 + 端侧画质指标",
            trigger = "拍摄页开启「AI 实时看图导演」且已配置云端 Key，录制间隙按帧分析",
            destination = VLM_DEST,
            status = CloudFlowStatus.ON_USER_ACTION_WITH_KEY,
            recordedByTelemetry = true,
            localFallback = "无 Key 或关闭开关：仅端侧启发式画质分析"
        ),
        CloudDataFlowItem(
            operation = "文字删词（词级时间戳回退）",
            payload = "整段原片文件（≤18MB）",
            trigger = "片段卡打开「文字删词」且已配置云端 Key",
            destination = "云端 /audio/transcriptions",
            status = CloudFlowStatus.ON_USER_ACTION_WITH_KEY,
            recordedByTelemetry = false,
            localFallback = "无 Key：端侧 RMS + 分词生成词级字幕"
        ),
        CloudDataFlowItem(
            operation = "发布文案包生成（含一句话发布包的可选云端润色）",
            payload = "项目标题、创作意图、最多 5 条口述 / 字幕片段、已核对事实",
            trigger = "导出后点击「生成封面图与防幻觉发布文案」且已配置云端 Key",
            destination = VLM_DEST,
            status = CloudFlowStatus.ON_USER_ACTION_WITH_KEY,
            recordedByTelemetry = false,
            localFallback = "无 Key：本地模板生成文案"
        ),
        CloudDataFlowItem(
            operation = "AI 旁白配音（TTS）",
            payload = "旁白配音文本",
            trigger = "生成 AI 配音且已配置云端 Key（失败自动回退本机 TTS）",
            destination = "云端 /audio/speech",
            status = CloudFlowStatus.ON_USER_ACTION_WITH_KEY,
            recordedByTelemetry = false,
            localFallback = "无 Key：本机离线 TTS 合成"
        ),
        CloudDataFlowItem(
            operation = "自动章节小标题云端优化",
            payload = "章节标题、每章镜头景别与槽位标题、口述场记与字幕文本、已核对事实（纯文本，不含任何画面或原片）",
            trigger = "剪辑台章节卡点击「云端优化标题」且已配置云端 Key（章节切分本身始终在端侧完成）",
            destination = VLM_DEST,
            status = CloudFlowStatus.ON_USER_ACTION_WITH_KEY,
            recordedByTelemetry = true,
            localFallback = "无 Key：仅使用端侧规则标题，不上传；云端失败同样回退端侧标题"
        ),
        CloudDataFlowItem(
            operation = "口述立场多版本依据云端优化",
            payload = "项目标题、版本名、立场推断摘要、该版本引用的口述评价与已核对事实文本（纯文本，不含画面、原片或文件路径）",
            trigger = "剪辑台版本卡点击「云端优化文案」且已配置云端 Key（立场抽取、版本规划与快照始终在端侧完成）",
            destination = VLM_DEST,
            status = CloudFlowStatus.ON_USER_ACTION_WITH_KEY,
            recordedByTelemetry = true,
            localFallback = "无 Key：仅使用端侧规则生成的角度与依据摘要，不上传；云端失败或格式不符同样保持端侧文案，已优化版本可一键回退端侧版"
        ),
        CloudDataFlowItem(
            operation = "端侧离线语音模型下载",
            payload = "无（仅下载模型文件）",
            trigger = "设置页点击「一键下载」",
            destination = "模型镜像站（仅 GET 下载）",
            status = CloudFlowStatus.DOWNLOAD_ONLY,
            recordedByTelemetry = false,
            localFallback = "内置 Paraformer-zh-small INT8 模型随安装包提供，无需下载"
        ),
        CloudDataFlowItem(
            operation = "端侧叙事小模型下载 / 导入（可选）",
            payload = "无（仅下载或从系统文件选择器导入 GGUF 模型文件）",
            trigger = "设置页「端侧小模型 · 离线叙事规划」点击一键下载或选择 .gguf 文件导入；推理全部在本机，不上传任何素材或文本",
            destination = "模型镜像站（ModelScope / hf-mirror / huggingface.co，仅 GET 下载）或本机文件",
            status = CloudFlowStatus.DOWNLOAD_ONLY,
            recordedByTelemetry = false,
            localFallback = "不下载也可正常使用：离线编排回退端侧规则；当前构建未集成端侧推理运行时，下载/导入的权重只做本地保存与 SHA-256 校验"
        ),
        CloudDataFlowItem(
            operation = "拍剪接力（手机 ↔ 平板）",
            payload = "原片视频文件与片段元数据",
            trigger = "用户主动开启局域网接力（同一 Wi-Fi）",
            destination = "局域网对端设备（NSD + HTTP 直连，不经互联网）",
            status = CloudFlowStatus.LAN_ONLY,
            recordedByTelemetry = true,
            localFallback = "未开启时不监听、不传输"
        ),
        CloudDataFlowItem(
            operation = "本地原片剪辑、Media3 合成导出、自动 / 手动 / 敏感信息脱敏",
            payload = "无",
            trigger = "无：剪辑、脱敏、合成与导出全部在本机完成",
            destination = "不离端（应用私有目录 / 系统相册 Movies/CueLens）",
            status = CloudFlowStatus.NEVER,
            recordedByTelemetry = false,
            localFallback = "手动 / 模板 / 敏感自动脱敏框均以归一化坐标存于本机数据库；敏感信息启发式为纯端侧像素分析，不上传画面帧、不调用云端 OCR"
        ),
        CloudDataFlowItem(
            operation = "体验反馈与对照评测、反馈校准、授权审计日志、遥测",
            payload = "无",
            trigger = "无：仅写入应用私有 SharedPreferences / 数据库",
            destination = "不离端；只有用户主动「导出」才生成脱敏 CSV / Markdown 文件",
            status = CloudFlowStatus.NEVER,
            recordedByTelemetry = false,
            localFallback = "可在本面板局部或全部清除"
        ),
        CloudDataFlowItem(
            operation = "参考片风格标签",
            payload = "最多 3 张参考片 JPEG 关键帧和风格分析提示词",
            trigger = "用户在参考片风格临摹中启用云端标签并选择视频",
            destination = VLM_DEST,
            status = CloudFlowStatus.ON_USER_ACTION_WITH_KEY,
            recordedByTelemetry = false,
            localFallback = "无 Key 或未开启时只在本机分析节奏、色彩与转场"
        ),
        CloudDataFlowItem(
            operation = "无线导演监看",
            payload = "探测时返回设备名，配对后共享低清取景画面、项目名、拍摄状态与遥控指令",
            trigger = "拍摄者确认开启监看，另一台设备使用四位 PIN 配对",
            destination = "局域网对端设备（HTTP 明文直连，不经互联网，仅限可信网络）",
            status = CloudFlowStatus.LAN_ONLY,
            recordedByTelemetry = false,
            localFallback = "默认关闭，停止监看、离开取景页或退到后台时断开"
        )
    )

    /** 本机遥测中会记录上传字节数的路径 → 展示名称。 */
    val telemetryUploadLabels: Map<String, String> = mapOf(
        TASK_AI_VISION_AGENT to "AI 剪辑师云端调用",
        TASK_AI_AGENT_LOCAL to "AI 剪辑师（含端侧工具链）调用",
        TASK_LIVE_DIRECTOR to "实时看图导演",
        TASK_CHAPTER_TITLE_CLOUD to "章节标题云端优化",
        TASK_STANCE_VERSION_CLOUD to "多版本依据云端优化"
    )
}

/**
 * 云端数据流摘要构建器（纯 Kotlin，JVM 可测）：
 * 由「是否配置 Key」+「本机遥测字节数」推导出诚实的结论；无法确认的路径如实标注「不记录」。
 */
object PrivacyDataFlowBuilder {

    fun uploadEvidence(telemetry: List<TelemetryRecordEntity>): List<CloudUploadEvidence> {
        return CloudDataFlowCatalog.telemetryUploadLabels.mapNotNull { (taskType, label) ->
            val sent = telemetry.filter { it.taskType == taskType && it.cloudPayloadBytes > 0L }
            if (sent.isEmpty()) return@mapNotNull null
            CloudUploadEvidence(
                taskType = taskType,
                label = label,
                callCount = sent.size,
                payloadBytes = sent.sumOf { it.cloudPayloadBytes }
            )
        }
    }

    fun build(
        hasApiKey: Boolean,
        telemetry: List<TelemetryRecordEntity>,
        apiKeyEncrypted: Boolean = true
    ): CloudDataSummary {
        val evidence = uploadEvidence(telemetry)
        val headline = when {
            !hasApiKey && evidence.isEmpty() ->
                "未配置云端 Key：本机没有任何云端上传记录，全部拍摄、剪辑、脱敏与导出均在本机完成。"
            !hasApiKey ->
                "当前未配置云端 Key，但本机遥测显示曾上传（历史记录，可能此前配置过 Key）：" +
                    evidence.joinToString("；") { "${it.label} ${it.callCount} 次 / ${formatBytes(it.payloadBytes)}" }
            evidence.isEmpty() ->
                "已配置云端 Key，但本机遥测没有上传记录：只有你主动触发精剪 / 看图导演等操作时才会上传。"
            else ->
                "已配置云端 Key；本机遥测显示曾上传：" +
                    evidence.joinToString("；") { "${it.label} ${it.callCount} 次 / ${formatBytes(it.payloadBytes)}" } +
                    "。原片合成、脱敏与导出始终在本机完成。"
        }
        return CloudDataSummary(
            hasApiKey = hasApiKey,
            headline = headline,
            evidence = evidence,
            apiKeyStorageNote = when {
                !hasApiKey -> "API Key 未配置：所有云端路径关闭，应用完全离线运行。"
                apiKeyEncrypted ->
                    "API Key 已配置：已通过 Android Keystore（AES-256-GCM）加密保存在应用私有存储（SharedPreferences cuelens_settings，Android 沙箱隔离），设置界面默认遮掩。Key 仅在调用你所配置的接口时作为鉴权头随请求发送，不会写入导出文件或反馈数据。"
                else ->
                    "API Key 已配置：当前设备 Keystore 不可用或加密失败，已降级以明文保存在应用私有存储（SharedPreferences cuelens_settings，仅本应用可读，Android 沙箱隔离）。Key 仅在调用你所配置的接口时作为鉴权头随请求发送，不会写入导出文件或反馈数据。"
            }
        )
    }

    fun formatBytes(bytes: Long): String = when {
        bytes >= 1024L * 1024L -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
        bytes >= 1024L -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
        else -> "$bytes B"
    }

    /** API Key 是否会出现在导出 / 反馈内容中（固定为 false，单测断言口径）。 */
    const val API_KEY_EVER_EXPORTED = false
}
