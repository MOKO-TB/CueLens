# CueLens 自研轻量端侧景别 / 美学模型（训练 · 量化 · 评测 · 可插拔接入）

本目录是「自研轻量端侧 ONNX 景别/美学模型」的完整可复现流水线：真实数据准备 → PyTorch 训练 → FP32 ONNX 导出 →
onnxruntime 静态 INT8 QDQ 量化 → 验证集 / 测试集评测（含现有启发式与手工权重 MLP 对照）→ 模型卡 → Android 资产与黄金对拍向量导出。

> **真实完成度声明**：本环境具备 Python + torch（conda 环境 `yolo`）+ 网络（PyPI / Hugging Face 镜像）与两份可追溯的真实标注数据，
> 因此按任务 brief 的第 1 条路径执行：**模型确实在本环境完成了训练、INT8 量化、验证集 / 测试集评测，并通过纯 Kotlin 最小 ONNX 运行时
> 接入 Android 端侧（失败自动回退现有 EdgeINT8-MLP / 启发式，UI 如实标注来源与版本）**。
> 未使用随机权重、未虚构任何指标；所有数字都能由本目录脚本从原始数据一键复现。尚未完成的是**实体手机上的耗时 / 功耗实测**（见第 7 节）。

## 1. 离线环境探测结果（本次实测）

| 项 | 结果 |
|---|---|
| Python | Python 3.12.10（系统 PATH）：`numpy 2.5.3`、`onnxruntime 1.32.0`、`Pillow 13.0.0`、`scipy` 已有；缺 `torch`、`onnx` |
| conda 环境 `yolo` | Python 3.11.15、`torch 2.13.0+cu130`、`torchvision 0.28.0+cu130`，CUDA 可用（RTX 5070 Ti Laptop） |
| 补齐的转换依赖 | 通过 PyPI 镜像 `pip install --target <临时目录>` 安装 `onnx 1.24.0`、`pyarrow 26.0.1`（不修改系统环境，不影响 Android 构建） |
| 网络 | `hf-mirror.com`、`github.com`、`pypi` 可访问（`huggingface.co` 直连超时，走镜像）；数据集实际下载成功 |
| 真实标注数据 | 景别：`szymonrucinski/types-of-film-shots`（CC-BY-4.0）人工金标 863 帧；美学：`Iceclear/AADB`（AADB，人工美学均分，9,958 张 warp256） |
| Android 构建 | 本机 JDK 21 + Gradle 8.14.3（wrapper），`--offline` 可构建；**未新增任何 Gradle/Maven 依赖** |

> 注：构建曾尝试用 Android Studio 自带 JBR（Java 25），Gradle 8.14.3 不兼容；改用本机已有 JDK 21 后正常（与工程 README 要求的 JDK 21 一致）。

## 2. 数据来源、许可与使用边界（请先读）

| 数据 | 内容 | 许可与限制 | 本工程用法 |
|---|---|---|---|
| **What a Shot!**（`szymonrucinski/types-of-film-shots`，revision `c8bc68c4…`） | 863 张人工标注电影画面（8 类景别，来自 film-grab.com，37 部影片）；另有 AI 伪标签分片（无图像字节，未使用） | **CC-BY-4.0**（需署名 Szymon Ruciński） | 剔除 4 张 ambiguous 后 859 张，映射为 WIDE / MEDIUM / CLOSE_UP 三类，按影片分组 5 折交叉验证 |
| **AADB**（Kong et al., ECCV 2016；经 HF 镜像 `Iceclear/AADB`，revision `45ac60de…`） | 9,958 张 256×256 图像 + 人工美学均分（0..1）+ 11 个属性标注 | HF 镜像卡片声明 `apache-2.0`；**上游仓库明确：图像来自 Flickr CC 图片，「for research purpose only」，并提示专利 US20170294010A1 不鼓励商业使用** | 只用 score 训练 `aesthetics_int8.onnx`；模型卡 / manifest 将其标注为**仅限研究与非商业用途**；商用需替换数据重训或禁用该模型 |

**重要**：美学模型权重受 AADB 上游条款约束，仅适合研究 / 竞赛（非商业）场景。若需商业发布，请删除 `assets/edge_vision/aesthetics_int8.onnx`（或整个 `edge_vision/` 资产）——
端侧会自动回退到现有启发式并在 UI 如实标注回退，不影响其他功能。景别模型权重为 CC-BY-4.0，保留署名即可。

## 3. 目录结构

```text
tools/edge_vision/
├─ README.md / DATA_FORMAT.md / MODEL_CARD_TEMPLATE.md / requirements.txt
├─ fetch_data.py                 # 下载两份数据集（hf-mirror / huggingface 可选）并校验字节数与 SHA-256
├─ prepare_shot_scale.py         # parquet → 859 张人工金标 PNG + labels.csv + source_manifest.json
├─ prepare_aesthetics.py         # AADB.zip → warp256 图像 + labels.csv（train 8458 / val 373 / test 1000）+ source_manifest.json
├─ folds.py                      # 按影片分组的分层 5 折（训练 / 评测共用）
├─ preprocessing.py              # 48×48 双线性（half-pixel center）预处理参考实现（与 Kotlin 逐运算对齐）
├─ heuristics_baseline.py        # 现有启发式 / 手工权重 MLP（Int8EdgeShotNet、EdgeVisualSemanticEngine）的 Python 精确移植
├─ cnn_models.py                 # 轻量 CNN 骨干（16→32→48）+ 导出包装
├─ train_shot_scale.py           # 景别 CNN：5 折分组 CV、基线对比、全量重训、FP32 ONNX、折模型与校准集
├─ train_aesthetics.py           # 美学 CNN：AADB 官方划分、验证集选轮次、FP32 ONNX、校准集
├─ onnx_quantize.py              # onnxruntime 静态 INT8 QDQ 量化（Conv/Gemm，权重 Int8 逐通道，激活 UInt8，MinMax）
├─ evaluate.py                   # 折模型 INT8 OOF / 最终模型 FP32↔INT8 对拍 / 美学测试集 / 基线对比 → evaluation_report.json
├─ export_app_assets.py          # 导出 Android 资产（INT8 ONNX + manifest.json + MODEL_CARD.md）与单测黄金向量
└─ artifacts/
   ├─ models/                    # *_fp32.onnx、*_int8.onnx、*_final.pt、folds/*（5 折 .pt + fp32/int8 ONNX）
   ├─ metrics/                   # 训练报告、量化摘要、统一评测报告、逐样本预测 CSV
   └─ model_cards/MODEL_CARD.md  # 自动生成的模型卡（与 assets/edge_vision/MODEL_CARD.md 相同）
```

Android 侧新增 / 改动：

| 文件 | 作用 |
|---|---|
| `app/src/main/assets/edge_vision/{manifest.json, shot_scale_int8.onnx, aesthetics_int8.onnx, MODEL_CARD.md}` | 模型资产与清单（SHA-256、来源、版本、指标摘要、许可） |
| `edge/onnx/OnnxProto.kt`、`edge/onnx/OnnxMiniRuntime.kt` | 纯 Kotlin ONNX protobuf 解析 + 受限算子最小运行时（QDQ INT8、加载期演练与白名单校验） |
| `edge/vision/RgbTensorPreprocessor.kt` | ARGB / YUV_420_888 → 48×48 NCHW 预处理（与 Python 对齐） |
| `edge/vision/EdgeVisionModels.kt`、`edge/vision/EdgeVisionAndroid.kt` | 清单解析、后端接口、`OnnxCnnVisionBackend`、可插拔 `EdgeVisionModelRouter`（校验失败 / 推理异常自动回退）、Android 资产加载单例 |
| `edge/EdgeFrameAnalyzer.kt` | 实时相机：额外采样 RGB 运行景别 + 美学模型；回退时保持原 EdgeINT8-MLP / 启发式；`engineTag` 如实标注 |
| `edge/EdgeVisualSemanticEngine.kt` | 片段 / 封面美学分优先取自研 ONNX 美学模型，记录 `aestheticEngineTag`；默认参数保持旧调用兼容 |
| `ui/screens/CameraCueScreen.kt` | 相机 HUD 显示 `美观xx / 置信xx%`（仅模型实际输出时），遥测展开行显示 `engineTag` 来源与版本 |
| `cloud/PublishPackGenerator.kt`、`ui/MainViewModel.kt` | 封面候选与片段视觉分析传入进程级路由器 |
| `model/CueModels.kt`、`transparency/*` | `FrameMetrics` 新增 `aestheticScore` / `shotConfidence`（默认 null 兼容旧数据）；透明度面板新增 `EDGE_ONNX_MODEL` 引擎种类 |
| `app/src/test/java/com/cuelens/app/EdgeVisionOnnxRuntimeTest.kt`、`EdgeVisionIntegrationTest.kt` | 16 个 JVM 单测：资产校验、预处理黄金对拍、YUV 步长与旋转、INT8 运行时 vs onnxruntime 黄金输出、路由器端到端、缺失 / 篡改 / 非法输入回退、算子白名单拒收、景别转场优先级、透明度标签 |

## 4. 复现步骤

```powershell
# 0) 依赖：训练环境需 torch + onnx（本机 conda 环境 yolo，PYTHONPATH 指向含 onnx 的目录）；
#    准备 / 评测环境需 numpy + pillow + pyarrow + onnx + onnxruntime（本机 Python 3.12）
$DATA = "D:/tmp/cuelens_vision_data"      # 本机临时数据目录（不随仓库提交）
$ART  = "tools/edge_vision/artifacts"

# 1) 下载数据（约 2.7GB；已下载并校验则跳过）
python tools/edge_vision/fetch_data.py --data-root $DATA

# 2) 解包 / 生成清单
python tools/edge_vision/prepare_shot_scale.py --data-root $DATA
python tools/edge_vision/prepare_aesthetics.py   --data-root $DATA

# 3) 训练与 FP32 ONNX 导出（torch 环境，CUDA 可用时自动使用 GPU）
python tools/edge_vision/train_shot_scale.py --data-root $DATA --artifacts $ART
python tools/edge_vision/train_aesthetics.py --data-root $DATA --artifacts $ART

# 4) 量化 + 评测（onnx/onnxruntime 环境）
python tools/edge_vision/evaluate.py --data-root $DATA --artifacts $ART

# 5) 导出 Android 资产、模型卡与单测黄金向量
python tools/edge_vision/export_app_assets.py --data-root $DATA --artifacts $ART

# 6) Android 单测与构建（JDK 21；将 JAVA_HOME 指向本机 JDK 21）
$env:JAVA_HOME = "<本机 JDK 21 安装目录>"; $env:PATH = "$env:JAVA_HOME\bin;$env:PATH"
Set-Location android
.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug --offline --no-daemon
```

说明：`evaluate.py` 会自动重建校准集（`artifacts/calib/*.npy` 不随仓库保留，可由缓存确定性重建；抽签种子与训练脚本一致）。
`fetch_data.py`、`prepare_*.py` 与 `evaluate.py` 可在两个环境任一运行（`prepare_*` 需要 pyarrow）；`train_*.py` 必须在 torch 环境运行。

## 5. 真实评测结果（详见 `artifacts/metrics/evaluation_report.json` 与 `artifacts/model_cards/MODEL_CARD.md`）

### 5.1 景别（3 类；859 张人工金标帧 / 37 部影片，按影片分组 5 折 OOF）

| 方法 | 准确率 | 宏平均 F1 | 备注 |
|---|---|---|---|
| 自研轻量 CNN（INT8 ONNX，部署形态） | **0.5460**（95% CI 0.5111–0.5786） | **0.5473** | 5 折 OOF；FP32 为 0.5530 / 0.5540 |
| 手工特征 MLP（12 维亮度特征，逐折训练） | 0.5413 | 0.5362 | OOF 同口径 |
| 现有手工权重 MLP（`Int8EdgeShotNet.classifyShot6` 映射 3 类） | 0.3364 | 0.3094 | 现有端侧基线 |
| 现有启发式规则 | 0.3458 | 0.3286 | 现有端侧基线 |

- 混淆矩阵（INT8，行=真实 WIDE/MEDIUM/CLOSE_UP）：`[[143, 61, 29], [73, 149, 65], [53, 109, 177]]`；主要混淆发生在相邻景别。
- FP32↔INT8：OOF top-1 一致率 0.9837，概率平均绝对差 0.0041；最终模型（859 张样本内）top-1 一致率 0.9895，概率最大绝对差 0.0368。
- 参数量 19,107；INT8 模型文件 30,910 字节；FP32↔INT8 权重由 onnxruntime 量化产生。

### 5.2 美学（AADB 官方修订测试集 n=1000；分数 0..1）

| 方法 | MAE ↓ | RMSE ↓ | SROCC ↑ | PLCC ↑ |
|---|---|---|---|---|
| 自研轻量 CNN（INT8 ONNX，部署形态） | **0.1471** | **0.1800** | **0.4667** | **0.4831** |
| 自研轻量 CNN（FP32） | 0.1470 | 0.1800 | 0.4673 | 0.4834 |
| 手工特征 MLP（24 维语义特征，仅 train 训练） | 0.1473 | 0.1807 | 0.4573 | 0.4734 |
| 现有启发式美学公式（`EdgeVisualSemanticEngine` /100） | 0.2296 | 0.2768 | 0.2346 | 0.2578 |
| 现有亮度启发式（`Int8EdgeShotNet.computeAestheticScore` /100） | 0.3648 | 0.4137 | 0.1655 | 0.1769 |

- 验证集（n=373，来自官方 val 的另一份标签文件、子集更难且样本少）INT8：MAE 0.1008，SROCC 0.2272（与测试集差异较大，说明泛化稳定性有限）。
- FP32↔INT8（test）：输出平均绝对差 0.00174、最大 0.0629；映射到 0..100 整数后 84.0% 完全一致（平均差 0.184 分），SROCC 0.4673→0.4667。
- 参数量 19,107；INT8 模型文件 30,988 字节。

### 5.3 如何解读

- **景别**：自研 CNN 相对现有手工权重 MLP / 启发式提升约 21 个百分点，与同数据逐折训练的手工特征 MLP 基本持平（+0.5 个百分点），说明「学到的视觉特征」确有价值，
  但在 859 张小样本 + 约 1.9 万参数约束下整体准确率只有约 55%，相邻景别混淆仍多，不应宣传为高精度。
- **美学**：自研 CNN 的 MAE 明显优于两个现有启发式，SROCC 约 0.47（中等偏弱），仅略优于手工特征 MLP；适合作为端侧排序信号（例如封面候选评分的一部分），不是可靠的美学判定。
- **量化影响**：景别 INT8 相对 FP32 OOF 低约 0.7 个百分点（0.5530→0.5460）；美学几乎无损（MAE +0.0001，SROCC −0.0006）。

## 6. 端侧推理与回退设计

1. **输入预处理**：`RgbTensorPreprocessor` 对 ARGB 像素或 YUV_420_888 三平面做 48×48 双线性采样（half-pixel center，支持 0/90/180/270 旋转与 rowStride / pixelStride 交错布局），
   与 Python 参考实现 `preprocessing.py` 逐运算对齐（单测含 5 个尺寸的逐像素对拍）。
2. **纯 Kotlin 最小 ONNX 运行时**（`OnnxMiniRuntime`）：不新增第三方依赖（工程 `--offline` 构建），解析 ONNX protobuf 并执行本模型用到的算子子集
   （QuantizeLinear / DequantizeLinear / Conv / Relu / GlobalAveragePool / Flatten / Gemm / Sigmoid / Softmax）。加载时校验 opset 13..18、单浮点输入、
   静态正维度、算子与属性白名单，并用零输入演练一次核对输出形状；任何不满足即抛 `OnnxMiniException`。
   - 未引入 `onnxruntime-android`：Gradle 离线缓存没有该依赖，且已有 `sherpa-onnx-2.0.4.aar` 内置同名 `libonnxruntime.so`，直接加入会冲突或增大包体；
   - 数值正确性由黄金向量保证：Kotlin 运行时输出与 onnxruntime 1.32 在 9 个样例（6 景别 + 3 美学）上的 `probs`/`logits`/`score01` 均在容差内（单测）。
3. **可插拔路由器**（`EdgeVisionModelRouter`）：启动时校验 `manifest.json` → 文件长度 → SHA-256 → 运行时加载 → 输入/输出契约，全部通过才启用自研模型；
   任一失败（缺资产、字节篡改、非法 ONNX、算子不支持、输入维度不符、推理异常）立即停用 ONNX 并返回 null，调用方保持 / 回退到现有 `Int8EdgeShotNet` + 启发式，
   同时把 `engineTag` 切为如实标注的回退标签（`EdgeINT8-MLP + FaceGuard（自研 ONNX 未启用，回退）`）。
4. **UI 诚实标注**：
   - 相机实时 HUD：`美观xx · 置信xx%` 仅在自研 ONNX 实际输出时出现；遥测展开行显示 `engineTag`（`EdgeONNX-CNN v1.0.0 (自研景别/美学·INT8·端侧)` 或回退标签）；
   - 片段写入数据库的 `engineTag` 为当时真实来源；AI 透明度面板新增「端侧自研 ONNX INT8 模型（景别/美学）」引擎种类；
   - 回退帧的 `aestheticScore` / `shotConfidence` 为 null，不冒充模型输出。
5. **景别类别边界**：模型只输出 WIDE / MEDIUM / CLOSE_UP；`TRANSITION` 仍由帧间 SAD 规则优先判定；`TALKING` / `INTERACTION` 仍由现有锁定槽位 / 口述场记 / 规则处理。

## 7. 已知边界与未完成项（如实）

- **未做实体手机 / 模拟器上的真实相机推理与耗时、功耗、内存实测**：本轮只做了 JVM 单测（解析、数值对拍、回退、集成）与 `--offline` 构建；
  `EdgeFrameAnalyzer.analyze()` 中 YUV → 48×48 采样与两次 ONNX 前向的端侧耗时尚未实测（理论估算：采样 O(48×48) 可忽略，两次 CNN 共约 2.8M MAC 量级）。
- **未在真机上截屏**：本轮交付的是模型与接入代码，UI 仅改动相机 HUD 一行文案与透明度引擎种类，未启动模拟器截图验证。
- **域偏移**：景别模型训练于横版电影静帧，竖屏相机帧直接拉伸到 48×48；真实相机画面的表现可能低于 5 折 OOF 指标。
- **美学模型**：AADB 仅限研究 / 非商业；SROCC ≈ 0.47 为中等偏弱；AADB 验证集子集（373 张）指标更低（SROCC 0.227），泛化稳定性有限。
- **运行时不通用**：`OnnxMiniRuntime` 只覆盖当前模型的算子子集，不追求加载任意 ONNX；替换模型时需同步确认算子白名单与 `manifest.json`。
- **未改动**：`docs/02_初赛项目计划书.md`、Gradle 依赖、版本号（仍为 `0.11.0-preliminary-enhancements` / versionCode 15）、既有测试。
