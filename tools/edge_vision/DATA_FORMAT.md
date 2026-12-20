# 数据格式说明（景别 / 美学 / 模型资产）

本文件说明 `tools/edge_vision/` 流水线使用的输入数据、标签清单、模型 I/O 契约与 Android 侧资产格式。
所有路径以 `--data-root`（默认示例 `D:/tmp/cuelens_vision_data`，不随仓库提交）为根。

## 1. 数据根目录结构

```text
<data-root>/
├─ shots/
│  └─ test-00000-of-00001.parquet          # 原始下载：szymonrucinski/types-of-film-shots@c8bc68c4…
├─ shot_scale/                             # prepare_shot_scale.py 产物
│  ├─ images/<film>-<frame>.png            # 863 张人工标注帧（仅 859 张进入训练/评测，4 张 ambiguous 不入 CSV）
│  ├─ labels.csv
│  ├─ source_manifest.json
│  └─ cache_48.npy                         # 训练脚本自动生成的 48×48 uint8 缓存（N×48×48×3）
├─ aadb/
│  └─ AADB.zip                             # 原始下载：Iceclear/AADB@45ac60de…（2.56GB）
└─ aesthetics/                             # prepare_aesthetics.py 产物
   ├─ images/<aadb_id>.jpg                 # 9,958 张官方 datasetImages_warp256（256×256）
   ├─ labels.csv                           # 使用 9,831 张（train 8458 / val 373 / test 1000）
   ├─ source_manifest.json
   ├─ cache_48.npy                         # 训练脚本自动生成（N×48×48×3 uint8）
   └─ handcrafted_features.npz             # evaluate 用基线特征缓存（raw24 / x12 / aes_sem / aes_mlp）
```

### 原始数据下载与校验

| 文件 | URL | 字节数 | SHA-256 |
|---|---|---|---|
| `shots/test-00000-of-00001.parquet` | `https://huggingface.co/datasets/szymonrucinski/types-of-film-shots/resolve/c8bc68c41c39ab5f4d42c31329900439d752da3a/data/test-00000-of-00001.parquet`（本机经 `hf-mirror.com` 镜像下载） | 138,730,644 | `90c3c5d1bacf34377819725c6ffe9b3b988a7e6b079a982a4de9f8846c6d39a4` |
| `aadb/AADB.zip` | `https://huggingface.co/datasets/Iceclear/AADB/resolve/45ac60de914a783545a0d956aadacbb5bfc36990/AADB.zip`（本机经 `hf-mirror.com` 镜像下载） | 2,562,303,457 | 见 `aesthetics/source_manifest.json` 的 `source_file_sha256` |

> 两个数据集均只下载到本机临时数据目录，**不进入仓库**；仓库只保存可复现脚本、数据清单与模型产物。

## 2. 景别数据：`shot_scale/labels.csv`

字段（UTF-8，带表头）：

| 列 | 类型 | 说明 |
|---|---|---|
| `image_path` | string | 相对 `shot_scale/` 的图像路径（`images/<name>.png`） |
| `sha256` | hex string | PNG 文件 SHA-256 |
| `film` | string | 影片 slug（由原始文件名去掉末尾帧号得到，如 `12-angry-men`），共 37 部，用作分组折的依据 |
| `label_idx` | int | 原始 8 类标签索引（0=ambiguous, 1=closeUp, 2=detail, 3=extremeLongShot, 4=fullShot, 5=longShot, 6=mediumCloseUp, 7=mediumShot） |
| `label_name` | string | 原始细类名 |
| `coarse_label` | enum | 映射后的 CueLens 三类：`WIDE` / `MEDIUM` / `CLOSE_UP` |
| `annotator` | string | 固定为 `human`（仅人工标注金标帧进入本清单） |
| `source` | string | 原始数据来源列（`human`） |
| `orig_width` / `orig_height` | int | 原始图像尺寸（保留原始宽高比，读取时统一缩放） |

映射规则：`CLOSE_UP ← detail / closeUp / mediumCloseUp`；`MEDIUM ← mediumShot / fullShot`；`WIDE ← longShot / extremeLongShot`；`ambiguous` 剔除。
可用样本 859 张（CLOSE_UP 339 / MEDIUM 287 / WIDE 233）。折划分由 `folds.py` 按 `film` 分组贪心分层生成（`n_splits=5, seed=42`），同一影片不会跨折。

## 3. 美学数据：`aesthetics/labels.csv`

| 列 | 类型 | 说明 |
|---|---|---|
| `image_path` | string | 相对 `aesthetics/` 的图像路径（`images/<aadb_id>.jpg`） |
| `sha256` | hex string | 图像文件 SHA-256 |
| `aadb_id` | string | AADB 文件名（不含扩展名），可用于回溯原始标注文件 |
| `split` | enum | `train`（8458）/ `val`（373）/ `test`（1000） |
| `score` | float 0..1 | 官方人工美学均分（`imgList*Regression_score.txt`）；本次唯一训练目标 |
| `orig_width` / `orig_height` | int | 固定 256×256（官方 warp256） |
| `attr_Content` … `attr_MotionBlur` | float / 空 | 11 个官方属性维度标注（-1..1 左右），本次未用于训练，保留供后续多任务实验 |

划分来源：`train = imgListTrainRegression_score.txt`；`test = imgListTestNewRegression_score.txt`（官方修订测试集）；
`val = imgListValidationRegression_score.txt` 中未被修订测试集吸收的 373 张（官方 val 有 127 张被修订测试集替换进来，另外 127 张旧 test 图像不参与本次训练/评测）。

## 4. 模型输入 / 输出契约

### 4.1 预处理（Python `preprocessing.py` 与 Kotlin `RgbTensorPreprocessor.kt` 对齐）

1. 输入 RGB 图像（uint8，H×W×3）。
2. 双线性缩放到 48×48：`src = clamp((dst + 0.5) * (srcLen / 48) - 0.5, 0, srcLen - 1)`，先横向 `a*(1-wx)+b*wx` 再纵向 `top*(1-wy)+bottom*wy`，四舍五入到 0..255。
3. 归一化：`x / 255.0`，转 NCHW float32：形状 `[1, 3, 48, 48]`，张量名 `input`。
4. Android 实时相机路径：从 CameraX `YUV_420_888` 三个平面按相同 half-pixel center 规则双线性采样 Y/Cb/Cr，按 BT.601 full-range 转 RGB 后取整到 0..255 再 `/255`（与对 RGB 插图等价，线性变换与插值可交换）。

### 4.2 ONNX 图

| 模型 | 文件 | 输入 | 输出 | 节点（opset 17，INT8 QDQ 后） |
|---|---|---|---|---|
| 景别 | `shot_scale_int8.onnx` | `input` float32 `[1,3,48,48]` | `logits` `[1,3]`、`probs` `[1,3]`（softmax） | `QuantizeLinear` / `DequantizeLinear` / `Conv` / `Relu` / `GlobalAveragePool` / `Flatten` / `Gemm` / `Softmax` |
| 美学 | `aesthetics_int8.onnx` | `input` float32 `[1,3,48,48]` | `score01` `[1,1]`（sigmoid，0..1） | `QuantizeLinear` / `DequantizeLinear` / `Conv` / `Relu` / `GlobalAveragePool` / `Flatten` / `Gemm` / `Sigmoid` |

- 景别类别顺序固定为 `["WIDE", "MEDIUM", "CLOSE_UP"]`（与 `manifest.json → shot.classes` 一致）。
- 美学分：端侧 `score = round(score01 * 100).coerceIn(0, 100)`（`manifest.json → aesthetics.scale = 100`）。
- 端侧 `OnnxMiniRuntime` 仅接受：单浮点输入、静态正维度、opset 13..18、上述算子白名单、无子图 / external data / double 张量；否则加载失败并回退。

## 5. Android 资产：`android/app/src/main/assets/edge_vision/`

| 文件 | 说明 |
|---|---|
| `manifest.json` | 模型家族 / 版本 / `engineTag`（来源与版本标签）/ `fallbackTag` / 输入规格 / 两个模型文件名 + 字节数 + SHA-256 + 输出名 / 真实验证集指标摘要 / 训练数据来源与许可 / 使用限制 / 备注。端侧加载时逐项校验，SHA-256 或长度不符即回退。 |
| `shot_scale_int8.onnx` | 景别 INT8 模型 |
| `aesthetics_int8.onnx` | 美学 INT8 模型 |
| `MODEL_CARD.md` | 模型卡（由 `export_app_assets.py` 根据真实评测 JSON 生成） |

`manifest.json` 关键字段：

```json
{
  "schema": 1,
  "modelFamily": "…", "modelVersion": "1.0.0", "displayName": "…",
  "engineTag": "EdgeONNX-CNN v1.0.0 (自研景别/美学·INT8·端侧)",
  "fallbackTag": "EdgeINT8-MLP + FaceGuard（自研 ONNX 未启用，回退）",
  "input": {"name": "input", "shape": [1, 3, 48, 48], "layout": "NCHW", "normalization": "RGB/255"},
  "shot": {"file": "shot_scale_int8.onnx", "sha256": "…", "bytes": 0, "output": "probs", "classes": ["WIDE","MEDIUM","CLOSE_UP"], "metrics": {"oofAccuracy": 0.0, "oofMacroF1": 0.0, "n": 859}},
  "aesthetics": {"file": "aesthetics_int8.onnx", "sha256": "…", "bytes": 0, "output": "score01", "scale": 100, "metrics": {"testMae": 0.0, "testSrocc": 0.0, "testPlcc": 0.0, "n": 1000}},
  "trainingData": {"shotScale": {…}, "aesthetics": {…}},
  "license": "…", "usageRestriction": "…", "trainedInThisEnvironment": true, "notes": "…"
}
```

## 6. 黄金对拍向量：`android/app/src/test/resources/edge_vision_golden.json`

由 `export_app_assets.py` 用 `onnxruntime` 对 INT8 模型计算，供 JVM 单测验证 Kotlin 侧一致：

```json
{
  "tolerances": {"probAbs": 0.003, "logitsAbs": 0.02, "score01Abs": 0.003},
  "preprocessCases": [{"name": "…", "width": 7, "height": 5, "srcRgbB64": "…", "expectedGridB64": "…"}],
  "modelCases": [{
    "kind": "shot", "name": "case0_shot", "source": "…",
    "gridB64": "48×48×3 uint8 RGB（行优先）base64",
    "expectedShotProbabilities": [0.0, 0.0, 0.0], "expectedShotLogits": [0.0, 0.0, 0.0],
    "expectedShotClass": "WIDE", "expectedScore01": 0.0, "expectedAestheticScore": 0
  }]
}
```
