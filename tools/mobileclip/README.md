# MobileCLIP-S0 图文语义检索：下载 / 转换 / 量化 / 评测脚本（桌面端实测，端侧未集成推理）

本目录是任务「端侧 MobileCLIP 类图文语义检索（可插拔 + 回退）」的桌面端工具链与真实验证产物。
**所有数字均来自本机桌面 CPU（AMD Ryzen 9 8945HX，Windows 11，onnxruntime 1.32.0 CPU）实测；没有任何 Android 真机 / 模拟器推理实测。**
Android 端已交付「可插拔检索接口 + 分词器 + 预处理 + 向量缓存 + 打分/排序/找相似 + 回退」，并通过真实模型输出的 JVM 黄金单测；
端侧模型执行（ONNX Runtime Android）**未集成**，原因见下文「为什么没有直接跑在手机上」。

## 1. 结论先说（真实完成度与边界）

| 项 | 状态 | 证据 |
|---|---|---|
| 环境 / 许可探测 | ✅ 已实测 | 见第 2 节；官方权重 `apple/MobileCLIP-S0` 许可为 **Apple AMLR（仅限非商业科研/学术）** |
| 官方 PyTorch 权重 → ONNX 导出 | ✅ 实际执行 | `export_onnx.py` 导出 `vision_fp32.onnx`（45,559,645 B，sha256 `833f13c0…`）与 `text_fp32.onnx`（169,790,764 B）；与官方 PyTorch 输出余弦 **1.00000**，与 Xenova 社区导出件数值一致（余弦 1.00000） |
| 文本动态 INT8 量化 | ✅ 实际执行 | `quantize_onnx.py --mode dynamic --op-types MatMul Conv Gather`：169.8MB → **42,870,947 B**（sha256 `b311898b…`）；零样本 Top-1 0.990 → **0.980**（Xenova 现成 int8 为 0.970） |
| 视觉编码器量化探测 | ⚠️ 实测失败并弃用 | Xenova `vision_model_int8.onnx` 与 fp32 余弦仅 0.072（数值失效）；自写静态 QDQ（12.5MB）Top-1 仅 0.65，Conv-only 0.70 → **视觉保留 fp32（45.5MB）** |
| 小规模真实评测（Imagenette-100） | ✅ 已实测 | 英文零样本 Top-1 **0.980**、MRR 0.990、图→图同类 Top-1 **0.980**、mAP 0.869、增强视图找回原图 Top-1 1.000；对照现有 24 维特征 Top-1 0.100、图→图 0.190 |
| 中文查询 | ⚠️ 实测弱 | 直接输入中文类别名 Top-1 仅 0.320（fp32 文本 0.570）且逐类不稳定，不能宣称「中文以文搜画可用」 |
| 端侧推理（ONNX Runtime Android） | ❌ **未集成 / 未实测** | 离线构建约束（Gradle 缓存无 `com.microsoft.onnxruntime`）+ 已有 `sherpa-onnx-2.0.4.aar` 内含同名 `libonnxruntime.so` 冲突；纯 Kotlin `OnnxMiniRuntime` 仅支持 10 个 CNN 算子，无法执行 Transformer/动态量化图 |
| Android 端可插拔 + 回退 + 纯 Kotlin 逻辑 | ✅ 代码 + JVM 单测 | 分词器（真实 `tokenizer.json` 对拍 32 组 id）、预处理（逐字节对拍）、向量/缓存/检索/校准/回退全部 JVM 单测；检索链路用真实模型输出黄金数据（桌面 onnxruntime 计算）验证 |
| 端侧真机耗时 / 内存 | ❌ 未实测 | 仅桌面数据；不得外推为手机数据 |

## 2. 环境与许可探测（本机实测记录）

| 项 | 结果 |
|---|---|
| 网络 | `huggingface.co` 直连超时；`hf-mirror.com`、`github.com`、`pypi.org`、`repo1.maven.org` 可访问；`download.pytorch.org` HEAD 403 |
| 系统 Python 3.12.10 | 已有 `numpy 2.5.3`、`onnxruntime 1.32.0`、`Pillow`、`tokenizers`、`psutil`、`scipy`；缺 `torch` / `onnx`（`onnx 1.19.0` 装到临时目录 `--target`，不改系统环境） |
| conda 环境 `D:\anaconda\envs\yolo`（Python 3.11.15） | `torch 2.13.0+cu130`、`torchvision 0.28.0+cu130`、CUDA 可用（RTX 5070 Ti Laptop）；`timm` / `open-clip-torch` / `onnx` 装到临时目录后成功加载 `apple/ml-mobileclip` 并导出 ONNX（导出用 CPU 即可，约 3 秒） |
| 权重 | `apple/MobileCLIP-S0`（commit `71aa3e13…`）`mobileclip_s0.pt` 215,934,653 B，SHA-256 `809b408e…0ca0b7`；ONNX 导出件 `Xenova/mobileclip_s0`（commit `757d59c9…`） |
| 许可 | 官方模型权重与衍生物：**Apple Machine Learning Research Model License（apple-amlr）**——仅限非商业科学研究/学术开发，再分发须附协议副本并署名；`apple/ml-mobileclip` 源码 MIT；`Xenova/mobileclip_s0` 仓库附 Apple 宽松软件许可文本，但不改变上游权重许可。原文见 `android_assets/edge_mobileclip/LICENSE_apple_amlr.txt`、`LICENSE_xenova_tokenizer.txt` |
| ONNX Runtime Android | Maven Central 可下载（最新 1.32.0），但 Gradle 离线缓存中没有；工程已有 `app/libs/sherpa-onnx-2.0.4.aar` 在 4 个 ABI 中打包了 `libonnxruntime.so`，再引入 `onnxruntime-android` 会产生同名 `.so` 冲突，且违背「不新增需联网依赖（--offline 构建）」；`sherpa-onnx-2.0.4.aar` 的 `classes.jar` 仅 263KB（ASR/TTS 封装），不暴露通用 ORT Java API。→ **端侧推理依赖不可用（在不破坏离线构建与既有离线 ASR 的前提下）** |
| 评测数据 | `doyu/imagenette-224_224_100_test`（commit `cb10e30e…`）15,184,715 B，10 类 × 10 张 224×224；原始为 NCHW float32 + ImageNet 均值方差，评测脚本还原为 RGB uint8；仅本地评测，不随仓库分发图片（仅 10 张小图作为 JVM 单测黄金样本） |

## 3. 文件清单

| 文件 | 作用 | 本机是否实际运行 |
|---|---|---|
| `download_models.py` | 按固定 commit + SHA-256 下载官方权重、ONNX、分词器、评测集到 `--data-root`（默认系统临时目录；不写入 APK/仓库） | ✅ 缓存校验全部通过 |
| `preprocessing.py` | 桌面参考预处理（短边 256 双线性 + 中心裁切 256 + /255）与 CLIP 分词编码（77 位，pad 0），与 Android Kotlin 实现逐运算对齐 | ✅ 被评测/黄金导出/单测对拍 |
| `export_onnx.py` | 在 torch 环境用官方 `apple/ml-mobileclip` 把 `mobileclip_s0.pt` 导出为静态形状 ONNX（vision [1,3,256,256]→[1,512]；text [1,77]→[1,512]，opset 17） | ✅ 已运行（结果与 PyTorch 余弦 1.00000） |
| `quantize_onnx.py` | onnxruntime 量化：`--mode dynamic`（文本，推荐，需含 Gather）与 `--mode static-qdq`（视觉，opset 12→17 后 MinMax 校准，实测掉点严重仅作探测记录） | ✅ 两种模式均已运行 |
| `baseline_legacy24.py` | 现有 `EdgeVisualSemanticEngine` 24 维低层特征 + 关键词原型的 Python 对照移植（仅用于同测试集对比；缩放步骤近似） | ✅ 被评测脚本调用 |
| `evaluate_retrieval.py` | 100 张真实评测：4 种模型组合 + 24 维基线 + 失效 int8 抽检；文本→图、同图不同文、图→图、增强视图找相似、时延、内存、模型大小 | ✅ 已运行，产物在 `artifacts/` |
| `export_android_golden.py` | 生成 Android JVM 单测黄金数据：10 张真实图片（原始 RGB）+ 2 个增强视图 + 32 条文本的真实 token id / 原始嵌入 + 6 组合成预处理用例 + 期望排序 | ✅ 已运行，输出到 `android/app/src/test/resources/edge_mobileclip/` |
| `artifacts/metrics/evaluation_report.json` | 全部真实数字（逐类准确率、混淆矩阵、余弦分布、时延、内存、文件哈希） | 99KB |
| `artifacts/metrics/summary.md` | 自动生成的摘要表 | ✅ |
| `artifacts/model_cards/MODEL_CARD.md` | 模型卡（来源、许可、指标、局限） | ✅ |
| `artifacts/source_manifest.json` | 下载来源 commit / URL / 字节数 / SHA-256 | ✅ |
| `artifacts/golden_preview/*.png` | 10 张黄金样本的 PNG 预览（便于人工查看；原始像素在测试资源 `.rgb`） | ✅ |
| `android_assets/edge_mobileclip/` | 端侧可选资产包模板：`manifest.json`（含真实 SHA-256/字节数/许可/校准参数）、MODEL_CARD、两份 LICENSE 原文；默认**不**进入 APK | 模板已与单测对拍 |

## 4. 复现命令（本机实测）

```powershell
# 0) 依赖：系统 Python 需要 onnxruntime / tokenizers / pillow / psutil；onnx 可装到临时目录
python -m pip install --target D:\tmp\cuelens_mclip\pydeps onnx==1.19.0

# 1) 下载（示例数据目录 D:\tmp\cuelens_mclip_data；全部按 SHA-256 校验）
python tools/mobileclip/download_models.py --data-root D:\tmp\cuelens_mclip_data --with-fp32 --with-checkpoint --with-imagenette
# 解压评测集：data/imagenette2-320/test/{0..9}/{0..9}.bin
tar -xzf D:\tmp\cuelens_mclip_data\imagenette_100_test.tgz -C D:\tmp\cuelens_mclip_data

# 2) 官方权重导出 ONNX（torch 环境；本机为 conda yolo + 临时安装 timm/open-clip-torch/onnx + apple/ml-mobileclip 源码）
git clone --depth 1 https://github.com/apple/ml-mobileclip.git D:\tmp\cuelens_mclip\ml-mobileclip
$env:PYTHONPATH = "D:\tmp\cuelens_mclip\yolo_deps;D:\tmp\cuelens_mclip\ml-mobileclip"
D:\anaconda\envs\yolo\python.exe tools/mobileclip/export_onnx.py --checkpoint D:\tmp\cuelens_mclip_data\mobileclip_s0.pt --out-dir D:\tmp\cuelens_mclip_data\exported --repo-dir D:\tmp\cuelens_mclip\ml-mobileclip

# 3) 文本动态 INT8 量化（需 onnx；本机 PYTHONPATH 指向临时 onnx 目录）
python tools/mobileclip/quantize_onnx.py --mode dynamic --op-types MatMul Conv Gather --input D:\tmp\cuelens_mclip_data\exported\text_fp32.onnx --output D:\tmp\cuelens_mclip_data\exported\text_int8.onnx

# 4) 真实评测（约 2 分钟，产物写入 tools/mobileclip/artifacts）
python tools/mobileclip/evaluate_retrieval.py --data-root D:\tmp\cuelens_mclip_data --images-dir D:\tmp\cuelens_mclip_data\data\imagenette2-320\test --exported-dir D:\tmp\cuelens_mclip_data\exported --out-dir tools/mobileclip/artifacts

# 5) 导出 Android JVM 单测黄金数据
python tools/mobileclip/export_android_golden.py --data-root D:\tmp\cuelens_mclip_data --images-dir D:\tmp\cuelens_mclip_data\data\imagenette2-320\test --vision-onnx D:\tmp\cuelens_mclip_data\vision_model.onnx --text-onnx D:\tmp\cuelens_mclip_data\exported\text_int8.onnx --out-dir android/app/src/test/resources/edge_mobileclip
```

## 5. 实测结果摘要（详见 `artifacts/metrics/summary.md`）

| 配置 | 视觉 / 文本 | 英文文本→图 Top-1 | 中文类别名 Top-1 | 图→图同类 Top-1 | 视觉 p50 | 文本 p50 |
|---|---|---|---|---|---|---|
| 推荐：`vision_model.onnx`(fp32) + `text_int8.onnx`(自量化) | 43.4MiB / 40.9MiB | **0.980** | 0.320 | 0.980 | 20.6 ms/张 | 52.3 ms/条 |
| `vision_model.onnx`(fp32) + `text_model_int8.onnx`(Xenova) | 43.4MiB / 40.8MiB | 0.970 | 0.340 | 0.980 | 20.7 ms/张 | 51.5 ms/条 |
| 官方导出 fp32 + fp32（数值基准） | 43.4MiB / 161.9MiB | 0.990 | 0.570 | 0.980 | 20.3 ms/张 | 11.0 ms/条 |
| 现有 24 维特征（Python 对照移植） | 24 维 | 0.100（全并列） | 0.100（全并列） | 0.190 | 8.3 ms/张（提取） | — |

- 推荐组合细节：MRR 0.990；匹配对余弦均值 0.257（p10 0.204、min 0.157），最佳错误类余弦均值 0.148（p90 0.177、max 0.201）；同图不同文测例（如降落伞图：0.284 vs 次优 0.124）全部正确；增强视图（中心裁切 88% + 水平翻转）与原图余弦均值 0.952（min 0.734），在 100 张中 Top-1 找回原图 1.000。
- 打分校准：`cosFloor=0.12, cosCeil=0.34, semanticWeight=0.85`（随清单下发）；纯语义得分 ≥ 0.28 约等价 cos ≥ 0.1925。
- 文本 INT8 在桌面 CPU 上反而比 fp32 慢约 4–5 倍（onnxruntime 1.32 CPU 动态量化算子开销），但体积从 169.8MB 降到 42.9MB；端侧速度未实测。
- 中文提示效果弱且逐类不稳定（如教堂/电锯/降落伞接近 0），端侧如启用需英文查询或中→英查询映射，**不得宣称中文以文搜画已可用**。

## 6. 为什么没有直接跑在手机上（端侧边界）

1. 工程要求 `--offline` 构建且不新增需联网依赖：Gradle 缓存中没有 `com.microsoft.onnxruntime`，新增 AAR 需要联网拉取或把二进制塞进仓库（且约 +30–50MB APK）。
2. 工程已有 `app/libs/sherpa-onnx-2.0.4.aar` 内含 4 个 ABI 的 `libonnxruntime.so`；再引入 `onnxruntime-android` 会同名冲突，若强行 `pickFirst` 可能破坏既有离线 ASR。
3. 既有纯 Kotlin `OnnxMiniRuntime` 只覆盖 10 个 CNN 算子（Conv/Relu/GAP/Flatten/Reshape/Gemm/Sigmoid/Softmax/QDQ），MobileCLIP-S0 的视觉图含 BatchNorm/Erf/ReduceMean/Transpose/MatMul/Softmax/Pool，文本图含 4 层 Transformer（MatMul/Embedding/动态量化 MatMulInteger 等），扩展运行时工作量与端侧纯 Kotlin 性能风险都很大。
4. 许可：官方权重仅限非商业科研/学术，也不宜直接随 APK 分发。

因此按任务分支 ② 交付：**桌面端真实转换/量化/评测脚本（已运行） + Android 可插拔检索接口 + 现有 24 维特征回退 + 真实模型输出黄金单测**，并明确标注端侧推理未集成、未实测。
若后续要启用：见 `android_assets/README.md`（放入资产 + 注入 `MobileClipModelRunner`），其余链路全部现成。

## 7. 许可与匿名

- 官方权重：Apple Machine Learning Research Model License（非商业科研/学术）；`apple/ml-mobileclip` 源码 MIT；`Xenova/mobileclip_s0` 转换件随附 Apple 宽松软件许可文本。
- 评测数据 Imagenette 源自 fast.ai ImageNette / ImageNet，仅本地小规模评测；仓库只保留 10 张 224×224 像素用于单测对拍。
- 本目录脚本与文档不含校名、成员姓名、账号或本机私人路径（示例命令中的 `D:\tmp\...` 为通用临时目录）。
