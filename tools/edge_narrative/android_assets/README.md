# `android_assets/edge_narrative/` 说明

本目录**只是文档与复用模板**，不会被复制进 `android/app/src/main/assets/`，也**不随 APK 分发**：

- 应用内「设置 → 端侧小模型 · 离线叙事规划」由用户主动一键下载或从系统文件选择器导入后，模型保存在应用私有目录
  `files/edge_narrative_models/<preset.id>/`（或 `custom/`），由 Kotlin 端 `EdgeNarrativeModelStore` 写入本地 `manifest.json`
  （大小、SHA-256、来源、许可、校验时间）；APK 本身不含任何 GGUF 权重。
- `edge_narrative/manifest.json` 是目录元数据模板（字段与应用内 `EdgeNarrativeModelCatalog` 一致），便于后续接入推理运行时或复用评测。
- `edge_narrative/LICENSE_Apache-2.0.txt` 为上游 Qwen2.5 GGUF 仓库的 Apache-2.0 协议全文；若将来随包或随安装流程再分发权重，必须一并保留该协议与版权声明。
- `edge_narrative/MODEL_CARD.md` 记录模型来源、字节数、SHA-256、许可、桌面实测数据与「未在手机实测 / 运行时未集成」边界。

## 后续接入推理运行时的最小步骤

1. 实现 `com.cuelens.app.edge.narrative.EdgeNarrativeModelRunner`（如 llama.cpp JNI、ONNX Runtime GenAI 等），加载 `EdgeNarrativeModelStore.firstReadyModel()` 返回的 GGUF 文件；
   建议使用协议里的 `jsonSchema` 做约束解码（llama.cpp `-jf` / GBNF），`maxTokens=768`、`temperature=0`，上下文 2048。
2. 在 `EdgeNarrativeAndroid.runtimeRunner()` 返回该实现（或直接把它传给 `EdgeNarrativeAndroid.provider(context, config, runner)`）。
3. 其余链路均为现成：模型管理（下载/导入/校验/删除）、提示词、协议校验与回退、编辑工作台应用、AI 助手卡片与设置页的引擎来源标注、透明度面板与隐私数据流目录。
