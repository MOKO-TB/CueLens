<div align="center">

<img src="assets/app_icon.png" alt="CueLens Icon" width="112" height="112" />

# CueLens · 随拍场记

**端云协同的移动端 AI 随拍导演与口述叙事剪辑助手**

[![Platform](https://img.shields.io/badge/Android-8.0%2B%20(API%2026%E2%80%9335)-3DDC84?logo=android&logoColor=white)](#下载与安装)
[![Kotlin](https://img.shields.io/badge/Kotlin-Compose-7F52FF?logo=kotlin&logoColor=white)](#技术栈与架构)
[![CameraX](https://img.shields.io/badge/CameraX-1.4.0-4285F4)](#技术栈与架构)
[![Media3](https://img.shields.io/badge/Media3-1.4.1-0F9D58)](#技术栈与架构)
[![Unit Tests](https://img.shields.io/badge/Unit%20Tests-795%20passed-brightgreen)](#源码构建与测试)
[![Release](https://img.shields.io/badge/Release-v0.11.0-111827)](https://github.com/MOKO-TB/CueLens/releases/tag/v0.11.0)

[下载安装包](https://github.com/MOKO-TB/CueLens/releases/tag/v0.11.0) · [核心特性](#核心特性) · [架构与隐私](#端云协同与隐私安全) · [源码构建](#源码构建与测试) · [技术边界](#技术边界说明)

</div>

---

## 项目简介

**CueLens（随拍场记）** 是一款原生 Android 智能影像创作应用，面向美食探店、城市旅行、校园活动与日常记录等真实拍摄场景，解决「拍了一堆雷同废片、忘了拍转场与细节、回家面对海量素材无从下手、模板文案千篇一律」的痛点。

系统把 AI 辅助前移到拍摄现场，贯通 **拍前分镜规划 → 拍中实时缺口雷达、取景教练与语音场记 → 拍后多轨叙事粗剪、手账过场、多视角共创与事实核对 → 本机合成导出、分享回顾长图与桌面小组件** 全流程。

- **原片不离端**：所有原始视频均留在手机本地，合成、混音、脱敏与导出完全由本机 Media3 完成。
- **离线可闭环**：内置 `Paraformer-zh-small INT8` 离线语音模型与自研轻量 `ONNX` 视觉模型，无网络、无 API Key 也能完整体验核心流程。
- **云端可选增强**：支持填入任意 OpenAI 兼容接口（BYO Key），按需仅发送低分辨率关键帧拼图与文本摘要。
- **透明可控**：界面与导出说明显式标注每一段素材的入选依据、来源引擎与改编属性，不把规则结果冒充云端模型。

---

## 下载与安装

前往 [**Releases 页面**](https://github.com/MOKO-TB/CueLens/releases/tag/v0.11.0) 下载最新安装包：

- **安装包**：`CueLens-v0.11.0-arm64-v8a.apk`（适用于绝大多数 Android 8.0+ 64 位真机）
- **首次体验**：App 首次启动会自动生成带「演示数据 · 程序生成」角标的 5 段演示工程，无需配置 Key、无需先拍素材即可完整体验离线编排、手账路线过场、同行多视角共创、事实核对与本地导出闭环。
- **云端能力（可选）**：进入应用右上角「设置」，填入兼容 OpenAI 接口的 `Base URL`、模型名与 `API Key` 后，即可解锁云端视觉精剪、实时看图导演、字幕精译、画面 OCR 事实抽取与文案优化。

---

## 核心特性

### 拍前 · 意图模板与动态分镜预演
- 内置「美食探店」「城市旅行」「校园活动」「自定义意图」4 套模板，自动生成 5 镜脚本、提词与可播放的动态矢量分镜预演；支持槽位增删与锁定补拍。

### 拍中 · 专业取景器、AI 配参、取景教练 2.0 与语音口令
- **实时端侧视觉分析**：CameraX `ImageAnalysis` 实时计算清晰度、曝光、运镜稳定性与景别特征，接入**自研轻量端侧 ONNX 景别 / 美学模型**（INT8 量化，异常时自动回退手工权重 MLP + 启发式，并切换真实引擎标签）。
- **专业模式与可解释 AI 配参**：支持 FPS / 分辨率 / ISO / 快门 / 白平衡 / EV / 对焦 / 防抖、斑马纹、峰值对焦与安全框；AI 配参基于最近约 1.5 秒画面证据给出逐项 `before → after` 建议卡与数值依据，用户确认后应用，不覆盖锁定项。
- **AI 取景教练 2.0**：实时绘制主体角框、三分线目标圈与移动箭头、贴边/头脚空间括角、倾斜旋转纠正与底部引导条，可一键关闭。
- **语音场记 & 免触语音口令**：场记优先调用系统识别，失败或离线时自动回退内置 `Paraformer` 模型；录像中喊「记住这个 / 高光 / 咔」免触打高光点，待机或录像中喊「锁定槽位」锁定/解锁当前槽位。

### 拍后 · 多轨 NLE、创意过场、多视角共创与个人风格 DNA
- **多轨时间线编辑器（手机 / 平板双布局）**：真实画面胶片条、播放头跟随、章节轨、声音高光轨、字幕 / 音频 / 动效轨；支持裁剪、分割、变速、转场、3D LUT 调色、变换、Ken Burns 运镜、音量与淡入淡出。
- **AI 剪辑师（25 个确定性工具）**：有 Key 时由云端多模态模型通过 Tool-Calling 完成精剪、改剪、Diff 与撤销（包含视角调权工具 `timeline_focus_contributor`）；无 Key 时由端侧高光曲线 + 节拍引擎完成离线编排。
- **实景 × 手账定格 / 动态路线过场**：复用风格化底图与原生 Canvas + Media3 预渲染 8 关键帧位图，生成 2.5s 动态 MP4 过场（漫画游记 / 水彩手账 / 胶片拍立得 3 套主题，动态虚线足迹 + 仅引用真实口述金句与已核对地点），支持预览、编辑与一键移除。
- **一旅多剪 · 同行多视角共创**：复用成员标签与版本快照，支持一键快速分组与成员分配；识别到 2 位及以上成员时，一键衍生各成员主视角版（主线 + 伙伴 B-Roll 补位，保护锁定片段）及「双视角反差版」（优先复用多机位音频对齐偏移），无缝接入 **A/B 版本并排对比**。
- **个人创作风格档案（Style DNA）**：纯本机确定性统计导出、切换版本与衍生操作中的节奏、景别、影调、风格与口述保留偏好（仅存本地，非 AI 模型）；样本不足时如实提示不自动生效，支持手动覆盖、一键微调与撤销恢复。
- **口述立场驱动多版本衍生 & 导演笔记**：基于真实口述抽取评价立场，一键衍生种草攻略 / 轻松吐槽 / 治愈日记 3 套草稿；导演笔记按四幕结构给出 0–100 评分与可执行建议（只给建议，不擅自改时间线）。

### 听写、事实核对、脱敏隐私与多形态导出
- **离线逐句听写与双语字幕**：`Sherpa-ONNX` + 内置 `Paraformer-zh-small INT8` 逐句离线听写，支持编辑、词级口播删词、烧录及导出 `.srt` / `.ass`；另有纯 DSP 基础人声降噪（默认关闭）与端侧声音事件高光打点。
- **事实核对与口述—画面冲突裁决**：抽取价格、店名、地点等事实，配置 Key 后辅以画面 OCR 比对；矛盾时高亮冲突并提供「回看原片 / 采用口述 / 采用画面 / 标为无法判断」裁决，公开发布档位导出前强制门禁。
- **多层隐私脱敏**：自动路人检测打码（同伴可豁免）+ 手动绘制马赛克/模糊框 + 敏感信息像素启发式自动框（车牌 / 门牌 / 证件 / 屏幕通知，可逐条删除、支持模板补框）。
- **本地合成导出与可验证创作回执**：Media3 预混音与重编码导出 MP4（支持 16:9 / 9:16 / 1:1 / 3:4 多画幅批量顺序导出）；可生成 1080×1920 分享回顾长图、防幻觉发布文案包、OTIO 工程以及包含 SHA-256 摘要与源素材指纹的创作回执（JSON / TXT / Markdown / 可打印 HTML，并写入 MP4 元数据）。
- **语义相册、时间胶囊、多机位接力与桌面小组件**：支持以文搜画、记忆聚类与时间胶囊回忆聚合；局域网 NSD + HTTP 拍剪接力与音频包络互相关多机位对齐；内置 5 款响应式 Android 标准桌面小组件（2×2 / 4×2 / 4×3）。

---

## 端云协同与隐私安全

- **API Key 硬件级加密**：用户配置的云端 Key 通过系统 **Android Keystore（AES-256-GCM）** 随机 IV 加密保存于应用私有 `SharedPreferences`（旧版明文自动迁移，设置界面默认遮掩并支持显隐切换；设备 Keystore 不可用时安全降级并在隐私面板如实标注）。
- **完全可查可清**：「AI 决策说明」逐片段展示入选/剪掉依据与数据流向；「隐私与数据管理」盘点本机全部存储类别与 16 条云端数据流，支持局部清除与两步确认的全部清除。
- **默认零上传**：未配置 Key 时所有云端路径关闭，全部核心功能离线运行。

---

## 技术栈与架构

- **语言与 UI**：Kotlin + Jetpack Compose（Material 3），自适应手机底栏 / 平板侧栏与双栏工作台
- **多媒体**：CameraX `1.4.0` + Jetpack Media3 `1.4.1`（`Transformer` / `ExoPlayer` / `InAppMuxer`）
- **本地存储**：Room `2.6.1`（v18，9 张表）+ 应用私有 `SharedPreferences`
- **端侧推理与信号处理**：`sherpa-onnx 2.0.4`（`Paraformer-zh-small INT8`）、纯 Kotlin 最小 ONNX 运行时（自研轻量景别/美学模型）、纯 Kotlin DSP 与确定性规则引擎
- **工程规模**：主代码 202 个 Kotlin 文件（约 7.8 万行），JVM 单元测试 56 个测试类（**795 / 795 全部通过**）

```text
.
├── assets/app_icon.png          # 应用图标
├── android/                     # Android 原生工程
│   ├── app/libs/                # sherpa-onnx-2.0.4.aar（arm64-v8a + x86_64）
│   ├── app/src/main/assets/
│   │   ├── edge_asr/            # 内置离线语音识别模型（Paraformer-zh-small INT8）
│   │   └── edge_vision/         # 自研轻量 ONNX INT8 景别 / 美学模型与模型卡
│   ├── app/src/main/java/com/cuelens/app/
│   │   ├── agent/               # AI 剪辑师 25 工具目录与执行循环
│   │   ├── audio/               # 语音场记、离线听写、预混音、DSP 降噪、配音音效
│   │   ├── capsule/             # 时间胶囊聚合
│   │   ├── cloud/               # VLM 客户端、离线规则回退、Media3 导出、手账过场渲染器
│   │   ├── command/             # 免触语音口令
│   │   ├── compare/             # 版本 A/B 对比
│   │   ├── data/                # Room v18、仓库、Keystore 加密、隐私盘点与清除
│   │   ├── edge/                # 实时分析、缺口雷达、AI 配参、取景教练、ONNX 运行时、叙事/语义可插拔层
│   │   ├── export/              # 多画幅批量导出
│   │   ├── fact/                # 口述—画面事实冲突裁决
│   │   ├── feedback/            # 体验反馈与对照评测
│   │   ├── highlight/           # 端侧声音事件高光（DSP 启发式）
│   │   ├── multicam/            # 多机位音频对齐与切机规划
│   │   ├── perspective/         # 一旅多剪 · 同行多视角共创编排
│   │   ├── privacy/             # 数据流目录、敏感启发式规则
│   │   ├── receipt/             # 可验证创作回执（SHA-256）
│   │   ├── share/               # 分享回顾长图渲染
│   │   ├── stance/              # 口述立场多版本衍生
│   │   ├── styledna/            # 个人创作风格档案（Style DNA）
│   │   ├── sync/                # 局域网拍剪接力
│   │   ├── transparency/        # AI 决策说明构建
│   │   ├── travelogue/          # 手账路线过场规划
│   │   ├── ui/                  # 设计系统、页面、弹窗与手机/平板工作台
│   │   └── widget/              # 5 款 Android 标准桌面小组件
│   └── app/src/test/            # 56 个 JVM 单元测试类（795 项）
└── tools/                       # 离线辅助脚本（BGM / 图标 / 预览生成与端侧模型评测工具）
```

---

## 源码构建与测试

- **环境要求**：JDK 21、Gradle 8.14.3（使用仓库自带 Wrapper）、Android SDK Platform 35（`minSdk 26` / `targetSdk 35`）。
- **配置 SDK 路径**：在 `android/local.properties` 中写入本机 SDK 目录（已被 `.gitignore` 排除）：
  ```properties
  sdk.dir=<你的 Android SDK 路径>
  ```
- **运行单元测试与构建 Debug APK**（Windows PowerShell）：
  ```powershell
  Set-Location android
  .\gradlew.bat :app:testDebugUnitTest :app:assembleDebug --no-daemon
  ```
- **构建精简单 `arm64-v8a` 真机包**：
  ```powershell
  .\gradlew.bat :app:assembleDebug -PsingleArm64=true --no-daemon
  ```
  或未签名 Release 包：
  ```powershell
  .\gradlew.bat :app:assembleRelease -PsingleArm64=true --no-daemon
  ```

---

## 技术边界说明

- **自研轻量 ONNX 景别 / 美学模型**：真实数据训练并静态 INT8 量化（资产见 `android/app/src/main/assets/edge_vision/`），当前景别 OOF 准确率 `0.546`、美学 SROCC `0.467`（属中等 / 中等偏弱水平，详情见同目录 `MODEL_CARD.md`）；加载失败或异常时自动回退手工权重 MLP + 启发式并在界面如实切换标签。
- **离线语音识别**：基于开源 `sherpa-onnx 2.0.4` 与公开的 `Paraformer-zh-small INT8` 模型（约 78MB 随包内置），模型非本项目训练。
- **规则与信号处理模块**：声音高光、多机位音频对齐、取景教练 2.0、导演笔记、敏感信息脱敏、DSP 基础降噪、Style DNA、手账路线过场与同行多视角共创均为纯 Kotlin 确定性规则 / Canvas / DSP，**非 AI 模型 / 非生成式模型**，界面均如实标注边界。
- **可插拔但暂未集成的端侧大模型组件**：端侧叙事小模型（GGUF 运行时未集成）与 MobileCLIP 图文检索（模型资产未随包分发、端侧推理未集成）目前仅提供协议、校验/缓存与回退机制，界面如实提示当前使用端侧规则或 24 维低层特征。
- **桌面小组件**：基于 Android 标准 `AppWidget` / `RemoteViews` 实现，未接入厂商专有卡片 SDK。
- **云端能力**：仅在用户填入自有 Key 后调用所配置的第三方接口，本项目不提供或部署任何自建服务端。
