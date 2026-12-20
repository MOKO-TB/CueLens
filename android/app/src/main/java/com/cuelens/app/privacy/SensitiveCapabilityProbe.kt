package com.cuelens.app.privacy

import com.cuelens.app.model.SensitiveCategory

/**
 * 敏感信息脱敏的能力边界与离线 OCR 探测结论（纯 Kotlin 常量，供界面如实标注与 JVM 单测校验）。
 *
 * 探测结论（构建期离线环境实测，无网络访问）：
 * 1) `app/src/main/assets/` 仅有语音识别模型 `edge_asr/paraformer_zh_small_int8`（Sherpa-ONNX，语音转写，不能识别图像文字）；
 * 2) `app/libs/` 仅有 `sherpa-onnx-2.0.4.aar`（语音运行时）；
 * 3) 离线 Gradle 缓存（modules-2）中不存在任何 OCR / 文本检测依赖（无 ML Kit 文本识别、Tesseract4Android、PaddleOCR、OpenCV 等）；
 * 4) 约束要求不新增联网依赖、`--offline` 构建，因此无法在本次引入上述依赖与模型权重。
 *
 * 许可备注（公开资料核对）：
 * - ML Kit 文本识别：Google 专有 SDK，适用 ML Kit Terms of Service（并入 Google APIs Terms of Service），非开源；
 *   非捆绑版依赖还需经 Google Play 服务联网下载模型，不满足纯离线约束；
 * - Tesseract4Android：Apache-2.0，但需新增依赖并随包携带 chi_sim 等训练数据（离线缓存中不存在）；
 * - PaddleOCR：Apache-2.0，但需新增推理运行时与文本检测 / 识别模型权重（离线缓存与工程资产中均不存在）。
 *
 * 因此本次不接入 OCR / 文本检测模型，改为「纯 Kotlin 像素启发式候选检测 + 自动打码 + 手动框模板引导」，
 * 无法读取车牌 / 门牌 / 证件 / 屏幕上的具体文字内容，只能依据颜色、几何形状、边缘密度与文本行周期等像素特征给出疑似区域。
 */
object SensitiveCapabilityProbe {

    /** 本次是否接入离线 OCR / 文本识别模型（探测结论：不可用）。 */
    const val OCR_AVAILABLE: Boolean = false

    /** 引擎展示名。 */
    const val DISPLAY_NAME: String = "敏感信息脱敏（端侧启发式）"

    /** 引擎版本 / 口径标签。 */
    const val ENGINE_LABEL: String = "CueLens 端侧像素启发式 v1（纯 Kotlin，无 OCR / 文本检测模型）"

    /** 卡片副标题。 */
    const val SHORT_TAGLINE: String = "纯 Kotlin 像素启发式 · 离线 · 不含 OCR / 文本识别模型"

    /** 模型离线探测结论（界面直接展示）。 */
    const val MODEL_PROBE_NOTE: String =
        "离线探测：工程仅内置 Sherpa-ONNX 语音识别模型（语音转写，不能识别画面文字）；libs/ 仅有 sherpa-onnx 语音运行时；" +
            "离线 Gradle 缓存中没有 ML Kit 文本识别、Tesseract4Android、PaddleOCR 等 OCR / 文本检测依赖，且本次约束不新增联网依赖，故未接入 OCR 模型。"

    /** 许可核对结论（界面直接展示摘要）。 */
    const val LICENSE_NOTE: String =
        "许可备注：ML Kit 文本识别为 Google 专有 SDK（适用 ML Kit / Google APIs 服务条款，非开源，非捆绑版需经 Google Play 服务联网下载模型）；" +
            "Tesseract4Android 与 PaddleOCR 虽为 Apache-2.0，但需引入依赖与模型权重，当前离线环境不可得。"

    /** 能力边界声明（界面直接展示）。 */
    const val BOUNDARY_NOTE: String =
        "能力边界：启发式读不出车牌号、门牌地址、证件姓名号码或聊天内容，只按颜色 / 矩形几何 / 边缘密度 / 文本行周期给出疑似区域；" +
            "检测到即自动生成马赛克框进入预览与导出链路，但可能误报（如蓝色衣物、白墙海报、表格）或漏检（暗色模式屏幕、小目标、倾斜 / 强反光），" +
            "请逐条人工核对：误报可删除，漏检请用模板框或手绘框补打。"

    /** 各类别的检测依据与局限（界面如实标注）。 */
    val CATEGORY_NOTES: Map<SensitiveCategory, String> = linkedMapOf(
        SensitiveCategory.LICENSE_PLATE to
            "车牌：蓝 / 绿（新能源）/ 黄色高饱和横向色块 + 2.0~7.0 宽高比 + 内部高低亮度字符列（≥2 列）；读不出车牌字符，反光 / 倾斜 / 过小可能漏检。",
        SensitiveCategory.ADDRESS_TEXT to
            "门牌 / 地址文本：边缘密集、笔画跳变频繁的横向文本带（1~4 行），彩色底牌（蓝底白字、红底白字）加权；墙面纹理 / 招牌花纹可能误报，艺术字 / 竖排可能漏检。",
        SensitiveCategory.ID_DOCUMENT to
            "证件：亮色低饱和矩形卡片 + 接近身份证 / 银行卡（1.58:1）或 A4（1.41:1）的宽高比 + 内部文本行，含肤色人像色块时加权；深色证件、手持倾斜、白底白墙边界不清时易漏检。",
        SensitiveCategory.SCREEN_NOTIFICATION to
            "手机屏幕通知 / 聊天界面：亮色低饱和竖向矩形（约 1:2）或横向面板 + ≥6 行间距规律的文本行；亮色模式聊天 / 通知更易命中，暗色模式屏幕与全屏录屏不自动检测，请用模板或手绘框。"
    )

    /** 如实列出的已知限制（设置 / 说明 / 测试共用）。 */
    val LIMITATIONS: List<String> = listOf(
        "不含 OCR / 文本识别模型：无法读出文字内容，也不能按关键词（如「身份证」「验证码」「聊天」）判定语义，仅依据像素特征给出疑似区域。",
        "检测到候选即自动生成马赛克脱敏框（每段最多 ${SensitiveRedactionRules.MAX_AUTO_REGIONS_PER_CLIP} 个），可能误报或漏检，必须人工逐条核对；规则分不代表准确率。",
        "暗色模式手机屏幕、全屏屏幕录制、倾斜 / 强反光 / 过小的车牌门牌、深色或白底证件不在可靠检测范围，请用四类手动框模板或手绘框补打。",
        "自动框受「敏感信息脱敏」总开关控制：关闭后不参与预览与导出，手动 / 模板框不受影响；已保存的自动框与手动框保留在片段 JSON 中。",
        "扫描只在本机对原片等间隔抽取至多 ${com.cuelens.app.privacy.SensitiveRegionHeuristics.MAX_SAMPLE_FRAMES} 帧（宽约 ${com.cuelens.app.privacy.SensitiveRegionHeuristics.SAMPLE_FRAME_WIDTH}px）做像素分析，不上传任何画面帧，也不调用云端。"
    )

    /** 离线探测证据（供说明文档与界面详情引用）。 */
    val PROBE_FACTS: List<String> = listOf(
        "assets：仅 edge_asr/paraformer_zh_small_int8（语音识别 ONNX 模型与 tokens.txt），无 OCR / 文本检测模型权重",
        "libs：仅 sherpa-onnx-2.0.4.aar（语音运行时），无 Tesseract / PaddleOCR / ML Kit / OpenCV 依赖",
        "Gradle 离线缓存：无 com.google.mlkit、Tesseract4Android、PaddleOCR、OpenCV 等 OCR 相关构件",
        "许可：ML Kit 文本识别为 Google 专有 SDK（Google APIs / ML Kit 服务条款）；Tesseract4Android、PaddleOCR 为 Apache-2.0，但离线环境均无依赖与权重",
        "结论：本次不引入 OCR 模型，采用纯 Kotlin 像素启发式候选 + 自动打码 + 手动框模板引导"
    )
}
