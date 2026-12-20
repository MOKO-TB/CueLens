# MobileCLIP-S0 图文语义检索模型卡（CueLens 端侧可插拔语义检索）

## 模型与来源
- 上游模型：**MobileCLIP-S0**（Apple，CVPR 2024；图像编码器 MCi0 11.36M 参数 + 文本编码器 mCT 42.44M 参数，输出 512 维联合嵌入，输入 256×256，上下文长度 77）。
- 官方权重：`apple/MobileCLIP-S0`（commit `71aa3e13dda93115871afbd017336535ba29886c`）`mobileclip_s0.pt`（215,934,653 B，SHA-256 `809b408e…0ca0b7`）。
- ONNX 导出件：
  - 本仓库脚本从官方 .pt 导出（`export_onnx.py`）：`vision_fp32.onnx`（45,559,645 B，SHA-256 `833f13c0…`）、`text_fp32.onnx`（169,790,764 B）；`quantize_onnx.py --mode dynamic --op-types MatMul Conv Gather` 量化文本得到 `text_int8.onnx`（42,870,947 B，SHA-256 `b311898b…`）。
  - 社区导出件 `Xenova/mobileclip_s0`（commit `757d59c9c6870a76a4b0306f05f5061bca15c39f`）：`vision_model.onnx`（fp32，45,543,630 B，与官方导出数值一致，余弦 1.00000）、`text_model_int8.onnx`（42,799,230 B）、`tokenizer.json`（2,224,081 B）。两者可互换使用。
- 分词器：CLIP ByteLevel BPE（vocab 49,408 / merges 48,894），BOS 49406 / EOS 49407 / pad 0，长度 77；`tokenizer.json` 与官方 open_clip tokenizer 输出逐 id 一致（19 组中英文/长文本/emoji 测例 + Kotlin 单测）。

## 许可（重要）
- **官方权重与衍生物：Apple Machine Learning Research Model License（apple-amlr）**——仅限非商业科学研究与学术开发（Research Purposes），不含商业产品/服务使用；再分发须附协议副本与署名，并披露修改。
- `apple/ml-mobileclip` 源码为 MIT；`Xenova/mobileclip_s0` 仓库自带 Apple 宽松软件许可文本，但不改变上游权重许可。
- 本仓库 **未把权重打进 APK**；脚本仅按需下载到本地数据目录。如需商用，请替换为许可允许的模型或取得授权。

## 真实评测（桌面 CPU，onnxruntime 1.32.0，非 Android 实测）
- 数据：Imagenette-100 测试集（`doyu/imagenette-224_224_100_test`，10 类 × 10 张，224×224）。
- 推荐组合（视觉 fp32 + 文本动态 INT8）：英文零样本 Top-1 0.980、MRR 0.990；中文类别名 Top-1 0.320；图→图同类 Top-1 0.980。
- 对照：现有 24 维低层特征在英文/中文类别查询上均无有效语义信号（Top-1 仅相当于随机/并列），图→图同类 Top-1 0.190。
- 预处理：短边 256 双线性（half-pixel，无抗锯齿）+ 中心裁切 256 + /255，**不做** ImageNet 均值方差归一化；与官方 `Resize(256, BILINEAR)+CenterCrop(256)+ToTensor` 在本测试集上验证一致（官方 PyTorch 与 ONNX 输出余弦 1.00000）。

## 已知局限
1. **中文查询弱**：文本编码器为英文 CLIP BPE；中文需先翻译/改写成英文提示，否则效果不稳定。
2. 社区 `vision_model_int8.onnx` 数值失效（与 fp32 视觉输出余弦均值仅约 0.07、最大 0.19，远低于同图不同取景的 0.95），已弃用；自写静态 QDQ 视觉量化 Top-1 仅 0.65，已弃用；视觉编码器保留 fp32（45.5MB）。
3. 文本动态 INT8（MatMul/Conv/Gather）把 Top-1 从 0.990 降到 0.980（自量化版；Xenova 现成 int8 为 0.970），桌面 CPU 时延高于 fp32（算子开销），端侧需真机验证。
4. 本模型卡中的指标仅来自 100 张小规模测试集；未在 Android 设备/模拟器上运行。
5. 嵌入输出未归一化且余弦量级偏小（匹配对约 0.26，错误类约 0.11–0.17），端侧打分需按 `calibration` 区间映射，不能直接套用通用 CLIP 阈值。
