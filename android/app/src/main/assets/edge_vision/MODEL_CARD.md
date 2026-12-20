# CueLens 自研端侧景别 / 美学模型卡（v1.0.0）

> 本模型卡由 `tools/edge_vision/export_app_assets.py` 依据真实训练 / 评测产物自动生成；所有数字均来自
> `artifacts/metrics/` 下的 JSON 与逐样本预测 CSV，可在本机按 `tools/edge_vision/README.md` 一键复现。
> 不使用随机权重，不虚构指标；模型确实在本环境完成训练、INT8 量化、验证集/测试集评测与端侧接入。

## 1. 模型概述

| 项目 | 景别模型（shot_scale_int8.onnx） | 美学模型（aesthetics_int8.onnx） |
|---|---|---|
| 任务 | 3 类景别分类：WIDE / MEDIUM / CLOSE_UP | 0..1 美学分回归（端侧映射为 0..100 整数） |
| 结构 | 3 × [Conv3x3(s2)+ReLU]（3→16→32→48）→ GAP → Flatten → Gemm(48→3) → Softmax | 同骨干 → Gemm(48→1) → Sigmoid |
| 参数量 | 19,107（FP32），INT8 权重约 30910 字节（整文件含图结构） | 19,009（FP32），INT8 权重约 30988 字节 |
| 输入 | 1×3×48×48 RGB，NCHW，/255，双线性（half-pixel center） | 同左 |
| 输出 | `logits` [1,3] 与 `probs` [1,3]（类别顺序 WIDE, MEDIUM, CLOSE_UP） | `score01` [1,1] ∈ (0,1)，端侧取 round(score01×100) |
| 量化 | ONNX Runtime 静态量化 QDQ：权重 INT8 逐通道、激活 UInt8、MinMax 校准 | 同左 |
| 运行时 | 端侧纯 Kotlin 最小 ONNX 运行时（`OnnxMiniRuntime`，受限算子白名单） | 同左 |

- **模型来源与版本标签**：`EdgeONNX-CNN v1.0.0 (自研景别/美学·INT8·端侧)`（写入 `FrameMetrics.engineTag`，相机 HUD 遥测与 AI 透明度面板如实展示）。
- **回退标签**：`EdgeINT8-MLP + FaceGuard（自研 ONNX 未启用，回退）`（资产缺失 / SHA-256 校验失败 / 算子不支持 / 推理异常时自动回退现有 `Int8EdgeShotNet` + 启发式规则）。
- **端侧集成**：`EdgeFrameAnalyzer`（实时景别 + 美观分）与 `EdgeVisualSemanticEngine`（片段 / 封面美学分）。

## 2. 景别模型：训练数据与真实指标

- **数据来源**：[szymonrucinski/types-of-film-shots](https://huggingface.co/datasets/szymonrucinski/types-of-film-shots/resolve/c8bc68c41c39ab5f4d42c31329900439d752da3a/data/test-00000-of-00001.parquet)，数据集卡片声明许可证 **CC-BY-4.0**，署名："What a Shot!" by Szymon Ruciński (CC-BY-4.0), film frames from film-grab.com。
- **使用范围**：仅使用 `annotator == "human"` 的 **863 张人工标注帧**（来自 37 部影片；train 分片仅含 AI 伪标签且无图像字节，未使用）；
  剔除 4 张 `ambiguous` 后可用 **859 张**。
- **细类 → 三类映射**：CLOSE_UP ← detail / closeUp / mediumCloseUp；MEDIUM ← mediumShot / fullShot；WIDE ← longShot / extremeLongShot。
- **类别分布**：{'CLOSE_UP': 339, 'MEDIUM': 287, 'WIDE': 233}。
- **验证协议**：按影片分组的 5 折分层交叉验证（37 部影片，同一影片的帧不会跨训练 / 验证折），OOF 指标如下；
  部署模型使用同一配方在全部 859 张上重训（训练集内拟合准确率 0.5972 仅作 sanity check，不是泛化指标）。

### 2.1 景别 OOF 对比（INT8 ONNX，真实评测）

| 方法 | 准确率 | 宏平均 F1 | 说明 |
|---|---|---|---|
| **自研轻量 CNN（INT8 ONNX）** | **0.5460**（95% CI 0.5111–0.5786） | **0.5473** | 5 折 OOF，INT8 QDQ 模型 |
| 自研轻量 CNN（FP32 ONNX） | 0.5530 | 0.5540 | 5 折 OOF，量化前 |
| 手工特征 MLP（12 维亮度特征，逐折训练） | 0.5413 | 0.5362 | 逐折训练，OOF 同口径 |
| 现有手工权重 MLP（`Int8EdgeShotNet.classifyShot6` 映射到 3 类） | 0.3364 | 0.3094 | 训练无关基线 |
| 现有启发式规则（中心/边缘梯度比 + 手工权重 MLP） | 0.3458 | 0.3286 | 训练无关基线 |

> 结论（如实）：自研 CNN（INT8）相对现有手工权重 MLP 提升 21.0 个百分点，高于同数据逐折训练的手工特征 MLP +0.5 个百分点；三类 OOF 准确率整体约 54.6%，
> 相邻景别（中景 vs 特写、远景 vs 中景）仍是最主要的混淆来源，属于「小样本（859 张 / 37 部影片）+ 自研小模型」的真实水平，不应被理解为高精度景别识别。

**INT8 景别混淆矩阵（行=真实，列=预测）**

| 真实 \ 预测 | WIDE | MEDIUM | CLOSE_UP |
|---|---|---|---|
| WIDE | 143 | 61 | 29 |
| MEDIUM | 73 | 149 | 65 |
| CLOSE_UP | 53 | 109 | 177 |

- 逐类指标（INT8 OOF）：{"WIDE": {"support": 233, "precision": 0.5316, "recall": 0.6137, "f1": 0.5697}, "MEDIUM": {"support": 287, "precision": 0.4671, "recall": 0.5192, "f1": 0.4917}, "CLOSE_UP": {"support": 339, "precision": 0.6531, "recall": 0.5221, "f1": 0.5803}}
- 各折准确率：折0=0.5824(FP32 0.5934), 折1=0.4724(FP32 0.4847), 折2=0.5272(FP32 0.5380), 折3=0.6098(FP32 0.6159), 折4=0.5361(FP32 0.5301)。
- FP32↔INT8 一致性（OOF）：top-1 一致率 0.9837，概率平均绝对差 0.004106，最大绝对差 0.170308。
- 最终模型 FP32↔INT8 一致性（859 张，样本内）：top-1 一致率 0.9895，概率最大绝对差 0.036838。

## 3. 美学模型：训练数据与真实指标

- **数据来源**：AADB（Kong et al., ECCV 2016），经 Hugging Face 镜像 `Iceclear/AADB`（revision `45ac60de914a783545a0d956aadacbb5bfc36990`）获取；
  镜像卡片声明许可证 apache-2.0 (HF 镜像卡片声明)；上游仓库（https://github.com/aimerykong/deepImageAestheticsAnalysis）声明：Flickr Creative Commons images; dataset for research purpose only; patent US20170294010A1 discourages commercial use。
- **划分**：官方 train 8458 张 / 验证 373 张（仅用于选轮次）/ 官方修订测试集 1000 张（训练阶段完全未接触）。
  图像为官方 `datasetImages_warp256`（256×256），训练 / 评测统一缩放到 48×48。
- **标签**：人工美学均分（0..1），本次仅使用 score 列；11 个官方属性标注保留在数据清单中未用于训练。
- **训练轮次选择**：验证集 SROCC 最高的一轮（27 / 50）。

### 3.1 美学测试集对比（AADB 官方修订测试集，n=1000，真实评测）

| 方法 | MAE ↓ | RMSE ↓ | SROCC ↑ | PLCC ↑ |
|---|---|---|---|---|
| **自研轻量 CNN（INT8 ONNX）** | **0.1471** | **0.1800** | **0.4667** | **0.4831** |
| 自研轻量 CNN（FP32 ONNX） | 0.1470 | 0.1799 | 0.4673 | 0.4825 |
| 手工特征 MLP（24 维语义特征，仅 train 训练） | 0.1473 | 0.1807 | 0.4573 | 0.4734 |
| 现有启发式美学公式（`EdgeVisualSemanticEngine`，0..100 → /100） | 0.2296 | 0.2768 | 0.2346 | 0.2578 |
| 现有亮度启发式（`Int8EdgeShotNet.computeAestheticScore`） | 0.3648 | 0.4137 | 0.1655 | 0.1769 |

> 结论（如实）：在 AADB 官方修订测试集（n=1000）上，自研 CNN（INT8）的 MAE 明显低于两个现有启发式（0..100 公式的标定维度与 AADB 人工均分不一致），
> 排序相关性 SROCC 为 0.467（中等偏弱，属可用但不强的水平），与 24 维手工特征 MLP（MAE 0.1473、SROCC 0.4573）基本相当（SROCC +0.0094）。
> 验证集（n=373，来自另一份标签文件、子集更难且样本少）INT8：MAE 0.1008，SROCC 0.2272，与测试集差异较大，说明泛化稳定性有限；
> 该模型适合作为「端侧低成本美学排序信号」，不应被解读为可靠的美学质量判定。
> FP32↔INT8（test，n=1000）：输出（0..1）平均绝对差 0.001742、最大绝对差 0.062874，
> 映射到 0..100 整数后完全一致率 84.0%（平均绝对差 0.184 分）。

## 4. 适用范围与已知局限

1. **景别模型**训练于电影静帧（16:9 ~ 2.39:1 横幅），端侧应用到竖屏 / 4:3 实时画面时会直接拉伸到 48×48，构图比例变化可能带来域偏移；
   仅输出 WIDE / MEDIUM / CLOSE_UP 三个视觉景别；`TALKING` / `INTERACTION` / `TRANSITION` 属于语义或时间维类别，仍由现有规则（帧间 SAD 转场判定、锁定槽位 / 口述场记）处理。
2. **美学模型**在 48×48 低分辨率、约 1.9 万参数与 8458 张训练图条件下排序能力中等偏弱（测试集 SROCC 0.47，验证集子集 SROCC 0.23）；
   AADB 标签本身为众包均值，对「构图 / 光线 / 色彩」的细粒度判断有限。封面候选仍融合清晰度分，模型输出占 65%。
3. **非商用限制**：美学模型源自 AADB，上游条款限定研究用途且提示相关专利不鼓励商业使用；若用于商业发布，请移除 / 替换美学模型，
   仅保留许可证清晰的景别模型（CC-BY-4.0，需署名 "What a Shot!" by Szymon Ruciński (CC-BY-4.0), film frames from film-grab.com）或回退启发式。
4. **端侧运行时边界**：`OnnxMiniRuntime` 仅支持本模型使用的算子子集（Conv/Relu/GlobalAveragePool/Flatten/Reshape/Gemm/Sigmoid/Softmax/QDQ），
   不追求通用 ONNX 兼容；遇到不支持结构会拒绝加载并回退，不会静默产生错误结果。
5. **未做真机耗时实测**：本轮验证为 JVM 单元测（数值对拍 + 加载 + 回退）与构建验证，未在实体手机上测量 FPS / 功耗。

## 5. 复现

```powershell
# 数据准备（见 tools/edge_vision/README.md 的下载命令）
python tools/edge_vision/prepare_shot_scale.py --data-root D:/tmp/cuelens_vision_data
python tools/edge_vision/prepare_aesthetics.py   --data-root D:/tmp/cuelens_vision_data
# 训练与导出（需 torch 环境）
python tools/edge_vision/train_shot_scale.py --data-root D:/tmp/cuelens_vision_data --artifacts tools/edge_vision/artifacts
python tools/edge_vision/train_aesthetics.py --data-root D:/tmp/cuelens_vision_data --artifacts tools/edge_vision/artifacts
# 量化评测与资产导出（需 onnx / onnxruntime）
python tools/edge_vision/evaluate.py --data-root D:/tmp/cuelens_vision_data --artifacts tools/edge_vision/artifacts
python tools/edge_vision/export_app_assets.py --data-root D:/tmp/cuelens_vision_data --artifacts tools/edge_vision/artifacts --android-root D:/bisai/android
```

## 6. 许可与署名

- 景别训练数据："What a Shot!" by Szymon Ruciński，CC-BY-4.0（https://huggingface.co/datasets/szymonrucinski/types-of-film-shots/resolve/c8bc68c41c39ab5f4d42c31329900439d752da3a/data/test-00000-of-00001.parquet），画面来自 film-grab.com。
- 美学训练数据：AADB（Kong et al., ECCV 2016）；HF 镜像卡片声明 apache-2.0；上游声明仅限研究用途，专利 US20170294010A1 不鼓励商业使用。
- **权重许可**：景别模型权重（源自 “What a Shot!” CC-BY-4.0，需署名 Szymon Ruciński）；美学模型权重（源自 AADB，仅限研究 / 非商业用途）
- **使用限制**：美学模型：仅限研究与非商业用途（AADB 上游条款：research purpose only；专利 US20170294010A1 不鼓励商业使用）；商用前请替换为自有授权数据重训或禁用美学模型。景别模型：CC-BY-4.0，需保留署名。
