package com.cuelens.app.edge.narrative

/**
 * 端侧离线叙事小模型目录（0.5B–1.5B 级量化 GGUF，Apache-2.0）。
 *
 * 可行性与许可评估结论（详见交付说明与 `tools/edge_narrative/README.md`）：
 * - 候选：Qwen2.5-0.5B-Instruct / Qwen2.5-1.5B-Instruct 官方 GGUF 仓库，许可均为 Apache-2.0（可再分发、可商用，需保留 LICENSE 与版权声明）；
 * - Qwen3-0.6B（Apache-2.0）为备选：官方 GGUF 仅 Q8_0（约 610MB），带思考模式，小尺寸下延迟更高，本次未纳入默认预设；
 * - SmolLM2-360M / 1.7B（Apache-2.0）：参数量不在 0.5B–1.5B 区间，中文叙事可用性未评估，未纳入；
 * - Llama-3.2-1B-Instruct（Llama 3.2 Community License）：非 Apache-2.0，含可接受使用政策与署名/命名要求，不作为默认预设；
 * - 两份 GGUF 的字节数与 SHA-256 为 2026-12-20 实际下载后本地计算并与上游 ETag 对拍的值；下载直链优先 ModelScope（国内实测约 6–10MB/s），回退 hf-mirror 与 huggingface.co。
 */
enum class EdgeNarrativeModelPreset(
    val id: String,
    val displayName: String,
    val badgeText: String,
    val fileName: String,
    val approxBytes: Long,
    val sha256: String,
    val parameters: String,
    val quantization: String,
    val licenseName: String,
    val licenseUrl: String,
    val downloadUrls: List<String>,
    /** 建议应用可用内存（含模型权重常驻 + KV cache + 运行时开销的保守估计，非实测承诺）。 */
    val minFreeRamMb: Int,
    /** 下载/导入所需的最小可用存储（字节的 1.15 倍向上取整，便于下载临时文件与模型共存）。 */
    val minStorageMb: Int,
    val contextTokens: Int,
    val recommendedThreads: Int,
    /** 桌面 CPU 实测提示（真实数据；手机端未实测，不得当作端侧承诺）。 */
    val desktopMeasuredHint: String
) {
    QWEN25_05B_INSTRUCT_Q4_K_M(
        id = "qwen2.5-0.5b-instruct-q4_k_m",
        displayName = "Qwen2.5-0.5B-Instruct · Q4_K_M（推荐）",
        badgeText = "469MB · 0.5B 参数 · Q4_K_M · Apache-2.0 · 建议可用内存 ≥ 1.5GB",
        fileName = "qwen2.5-0.5b-instruct-q4_k_m.gguf",
        approxBytes = 491_400_032L,
        sha256 = "74a4da8c9fdbcd15bd1f6d01d621410d31c6fc00986f5eb687824e7b93d7a9db",
        parameters = "0.49B（Qwen2.5-0.5B-Instruct）",
        quantization = "GGUF Q4_K_M（4-bit 混合量化）",
        licenseName = "Apache-2.0",
        licenseUrl = "https://huggingface.co/Qwen/Qwen2.5-0.5B-Instruct-GGUF",
        downloadUrls = listOf(
            "https://modelscope.cn/models/Qwen/Qwen2.5-0.5B-Instruct-GGUF/resolve/master/qwen2.5-0.5b-instruct-q4_k_m.gguf",
            "https://hf-mirror.com/Qwen/Qwen2.5-0.5B-Instruct-GGUF/resolve/main/qwen2.5-0.5b-instruct-q4_k_m.gguf",
            "https://huggingface.co/Qwen/Qwen2.5-0.5B-Instruct-GGUF/resolve/main/qwen2.5-0.5b-instruct-q4_k_m.gguf"
        ),
        minFreeRamMb = 1536,
        minStorageMb = 562,
        contextTokens = 2048,
        recommendedThreads = 4,
        desktopMeasuredHint = "桌面 CPU（4 线程）实测：峰值工作集约 0.55GiB，3 个样例 9.7–14.0 秒/次（生成约 41–54 tok/s）；3 个样例输出均未通过严格协议校验并回退端侧规则（详见交付说明）"
    ),
    QWEN25_15B_INSTRUCT_Q4_K_M(
        id = "qwen2.5-1.5b-instruct-q4_k_m",
        displayName = "Qwen2.5-1.5B-Instruct · Q4_K_M（表达更完整）",
        badgeText = "1.04GB · 1.5B 参数 · Q4_K_M · Apache-2.0 · 建议可用内存 ≥ 3GB",
        fileName = "qwen2.5-1.5b-instruct-q4_k_m.gguf",
        approxBytes = 1_117_320_736L,
        sha256 = "6a1a2eb6d15622bf3c96857206351ba97e1af16c30d7a74ee38970e434e9407e",
        parameters = "1.54B（Qwen2.5-1.5B-Instruct）",
        quantization = "GGUF Q4_K_M（4-bit 混合量化）",
        licenseName = "Apache-2.0",
        licenseUrl = "https://huggingface.co/Qwen/Qwen2.5-1.5B-Instruct-GGUF",
        downloadUrls = listOf(
            "https://modelscope.cn/models/Qwen/Qwen2.5-1.5B-Instruct-GGUF/resolve/master/qwen2.5-1.5b-instruct-q4_k_m.gguf",
            "https://hf-mirror.com/Qwen/Qwen2.5-1.5B-Instruct-GGUF/resolve/main/qwen2.5-1.5b-instruct-q4_k_m.gguf",
            "https://huggingface.co/Qwen/Qwen2.5-1.5B-Instruct-GGUF/resolve/main/qwen2.5-1.5b-instruct-q4_k_m.gguf"
        ),
        minFreeRamMb = 3072,
        minStorageMb = 1070,
        contextTokens = 2048,
        recommendedThreads = 4,
        desktopMeasuredHint = "桌面 CPU（4 线程）实测：峰值工作集约 1.72GiB，3 个样例 23.1–32.0 秒/次（生成约 16–22 tok/s）；raw 与 JSON Schema 约束解码共 6/6 通过严格协议校验（详见交付说明）"
    );

    val approxMb: Int get() = ((approxBytes + 1_048_575L) / 1_048_576L).toInt()
}

object EdgeNarrativeModelCatalog {
    const val MODEL_DIR_NAME = "edge_narrative_models"
    const val CUSTOM_DIR_NAME = "custom"
    const val CUSTOM_MODEL_ID = "custom-gguf"
    const val CUSTOM_STORED_FILE_NAME = "model.gguf"
    const val MANIFEST_NAME = "manifest.json"
    const val GGUF_MAGIC = "GGUF"

    /** 自定义导入的体积区间：覆盖 0.5B–1.5B 的 Q2–Q8 量化文件（约 0.2GB–2.2GB）。 */
    const val MIN_CUSTOM_BYTES: Long = 200L * 1024L * 1024L
    const val MAX_CUSTOM_BYTES: Long = 2200L * 1024L * 1024L

    val presets: List<EdgeNarrativeModelPreset> get() = EdgeNarrativeModelPreset.entries

    fun byId(id: String): EdgeNarrativeModelPreset? = EdgeNarrativeModelPreset.entries.firstOrNull { it.id == id }

    /** 自定义导入文件名校验：返回 null 表示通过，否则返回可读原因。 */
    fun validateCustomFileName(fileName: String): String? {
        val name = fileName.trim()
        if (name.isEmpty()) return "文件名为空"
        if (!name.lowercase().endsWith(".gguf")) return "仅支持 .gguf 格式的量化模型文件"
        return null
    }

    /** 自定义导入体积校验：返回 null 表示通过，否则返回可读原因。 */
    fun validateCustomSize(bytes: Long): String? {
        if (bytes < MIN_CUSTOM_BYTES) {
            return "文件过小（${formatMb(bytes)}MB）：需为 0.5B–1.5B 级 GGUF 量化模型（至少 ${MIN_CUSTOM_BYTES / (1024 * 1024)}MB）"
        }
        if (bytes > MAX_CUSTOM_BYTES) {
            return "文件过大（${formatMb(bytes)}MB）：仅支持 0.5B–1.5B 级量化模型（不超过 ${MAX_CUSTOM_BYTES / (1024 * 1024)}MB）"
        }
        return null
    }

    /** 校验文件头 4 字节是否为 GGUF 魔数。 */
    fun hasGgufMagic(header: ByteArray): Boolean {
        if (header.size < 4) return false
        return header[0] == 'G'.code.toByte() && header[1] == 'G'.code.toByte() &&
            header[2] == 'U'.code.toByte() && header[3] == 'F'.code.toByte()
    }

    fun formatMb(bytes: Long): String = String.format(java.util.Locale.US, "%.1f", bytes / 1_048_576.0)
}

/**
 * 端侧叙事小模型能力边界与探测结论（纯 Kotlin 常量，界面与单测共用，避免任何「假称已跑通」的表述）。
 */
object EdgeNarrativeCapabilityProbe {
    /** 当前 APK 是否集成端侧 GGUF 文本生成运行时（真实结论：未集成）。 */
    const val RUNTIME_INTEGRATED: Boolean = false

    /** 桌面 CPU 是否已用 llama.cpp 实际加载并运行两款 GGUF（真实结论：已跑通，仅桌面端）。 */
    const val DESKTOP_RUNTIME_VERIFIED: Boolean = true

    /** 桌面端实际运行的推理栈（仅用于可行性实测，不在 APK 内）。 */
    const val DESKTOP_RUNTIME_LABEL: String = "llama.cpp b13526（win-cpu-x64 预编译 llama-completion.exe，CPU 4 线程，桌面实测）"

    /** 当前构建未集成端侧推理运行时的如实原因（设置页横幅 / AI 助手回退说明 / 交付说明共用）。 */
    const val RUNTIME_UNAVAILABLE_REASON: String =
        "当前离线构建未集成端侧 GGUF 文本生成运行时（Gradle 离线缓存无 llama.cpp / ONNX Runtime Android / MediaPipe LLM Inference 等依赖，" +
            "app/libs 仅有 sherpa-onnx 语音 AAR，且本任务不新增需联网依赖）；已下载或导入的 GGUF 权重只做本地保存与 SHA-256 校验，不会被加载执行"

    /** 当前 APK 运行时状态的一句话结论（界面直接展示）。 */
    const val RUNTIME_STATUS_TEXT: String =
        "端侧推理运行时未集成：当前版本仅交付模型管理（下载/导入/校验/删除）、提示词协议、格式校验与回退；" +
            "离线编排由现有端侧规则完成并如实标注「未使用端侧小模型」。桌面端已用 llama.cpp 实测两款 GGUF 的时延、内存与输出样例（非手机实测）。"

    /** 可行性评估的候选模型与许可结论（用于说明文档与单测）。 */
    data class AssessedModel(
        val name: String,
        val parameters: String,
        val quantizedSize: String,
        val license: String,
        val decision: String,
        val reason: String
    )

    val ASSESSED_MODELS: List<AssessedModel> = listOf(
        AssessedModel(
            name = "Qwen2.5-0.5B-Instruct-GGUF（Qwen 官方）",
            parameters = "0.49B",
            quantizedSize = "Q4_K_M 491,400,032 B（约 469MB）",
            license = "Apache-2.0",
            decision = "纳入预设（推荐）",
            reason = "体积最小、Apache-2.0 可再分发；桌面实测峰值工作集约 0.55GiB，但小模型严格协议通过率低，校验失败会回退规则"
        ),
        AssessedModel(
            name = "Qwen2.5-1.5B-Instruct-GGUF（Qwen 官方）",
            parameters = "1.54B",
            quantizedSize = "Q4_K_M 1,117,320,736 B（约 1.04GB）",
            license = "Apache-2.0",
            decision = "纳入预设（更高质量）",
            reason = "表达更完整、结构遵循更好；桌面实测峰值工作集约 1.72GiB、约 27–37 秒/次（4 线程），内存与耗时显著高于 0.5B"
        ),
        AssessedModel(
            name = "Qwen3-0.6B-GGUF（Qwen 官方）",
            parameters = "0.6B",
            quantizedSize = "官方仅 Q8_0 639,446,688 B（约 610MB）",
            license = "Apache-2.0",
            decision = "备选，未纳入默认预设",
            reason = "官方无 Q4 量化；默认带思考模式会增加小模型延迟与输出长度，长思考片段会破坏严格 JSON 协议"
        ),
        AssessedModel(
            name = "SmolLM2-360M / SmolLM2-1.7B-Instruct-GGUF",
            parameters = "0.36B / 1.7B",
            quantizedSize = "Q8_0 约 386MB / Q4_K_M 约 1.0GB",
            license = "Apache-2.0",
            decision = "不纳入",
            reason = "参数量不在 0.5B–1.5B 区间，中文叙事与 JSON 结构遵循未评估"
        ),
        AssessedModel(
            name = "Llama-3.2-1B-Instruct-GGUF（社区量化）",
            parameters = "1.24B",
            quantizedSize = "Q4_K_M 约 0.8GB",
            license = "Llama 3.2 Community License",
            decision = "不纳入默认预设",
            reason = "非 Apache-2.0：含可接受使用政策、署名与命名要求，再分发需附协议，匿名参赛项目默认不捆绑"
        )
    )

    /** 离线环境探测证据（供说明文档与界面详情引用）。 */
    val ENVIRONMENT_EVIDENCE: List<String> = listOf(
        "网络：huggingface.co 直连超时；hf-mirror.com / modelscope.cn / github.com / pypi.org / repo1.maven.org 可达",
        "桌面实测：ModelScope 下载两款 GGUF（实测约 6–10MB/s），本地 SHA-256 与上游 ETag 对拍一致；llama.cpp b13526 win-cpu-x64 预编译包（27,726,376 B，经 gh-proxy 镜像分片下载）在桌面 CPU 跑通",
        "Android 依赖：Gradle 离线缓存（modules-2）无 onnxruntime-android / llama.cpp AAR / MediaPipe LLM Inference 等文本生成运行时；org.tensorflow 仅有 tensorflow-lite-metadata 传递依赖",
        "app/libs 仅有 sherpa-onnx-2.0.4.aar（语音识别/TTS，classes.jar 263KB，自带 libonnxruntime.so 但无通用 LLM 能力）；APK 未新增任何 GGUF 或权重资产",
        "Android SDK 未安装 NDK / CMake，无法本地编译 llama.cpp JNI；GitHub 发布的 Android 预编译包仅 arm64 CLI 可执行文件，不是可链接 AAR/JNI 库",
        "无实体 Android 设备；Android 模拟器（x86_64 API 35）可用于界面与回退路径实测，但无法运行 arm64 llama.cpp 预编译二进制"
    )

    /** 后续真正启用端侧推理的接入点说明（界面与说明文档共用）。 */
    const val FUTURE_INTEGRATION_NOTE: String =
        "接入方式：实现 EdgeNarrativeModelRunner（如 llama.cpp JNI 或 ONNX Runtime GenAI），在 EdgeNarrativeAndroid.runtimeRunner() 注入；" +
            "模型下载/导入、SHA-256 校验、提示词（含 JSON Schema）、协议校验、回退与界面引擎标注均为现成链路。建议运行时用 JSON Schema/GBNF 约束解码，并在低端机上限制为 0.5B Q4 模型。"
}
