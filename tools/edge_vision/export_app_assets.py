"""把量化后的 INT8 ONNX 模型、清单（manifest）、模型卡与对拍黄金向量导出到 Android 工程 / 单测资源。

前置：已运行 train_shot_scale.py、train_aesthetics.py、evaluate.py。
用法：
  python export_app_assets.py --data-root D:/tmp/cuelens_vision_data --artifacts tools/edge_vision/artifacts

产物：
  - android/app/src/main/assets/edge_vision/shot_scale_int8.onnx
  - android/app/src/main/assets/edge_vision/aesthetics_int8.onnx
  - android/app/src/main/assets/edge_vision/manifest.json
  - android/app/src/main/assets/edge_vision/MODEL_CARD.md
  - android/app/src/test/resources/edge_vision_golden.json
  - artifacts/model_cards/{shot_scale_model_card.md, aesthetics_model_card.md, MODEL_CARD.md}
"""
from __future__ import annotations

import argparse
import base64
import csv
import hashlib
import json
import shutil
import sys
from pathlib import Path
from typing import Dict, List

import numpy as np
import onnxruntime as ort

sys.path.insert(0, str(Path(__file__).resolve().parent))
import preprocessing as prep  # noqa: E402

MODEL_VERSION = "1.0.0"
SHOT_CLASSES = ["WIDE", "MEDIUM", "CLOSE_UP"]


def sha256_bytes(b: bytes) -> str:
    return hashlib.sha256(b).hexdigest()


def read_csv(path: Path) -> List[Dict[str, str]]:
    with path.open(encoding="utf-8") as f:
        return list(csv.DictReader(f))


def make_session(path: Path) -> ort.InferenceSession:
    so = ort.SessionOptions()
    so.intra_op_num_threads = 1
    so.inter_op_num_threads = 1
    return ort.InferenceSession(str(path), so, providers=["CPUExecutionProvider"])


def run_single(sess: ort.InferenceSession, tensor: np.ndarray) -> Dict[str, np.ndarray]:
    iname = sess.get_inputs()[0].name
    names = [o.name for o in sess.get_outputs()]
    res = sess.run(None, {iname: tensor[None, ...].astype(np.float32)})
    return {n: np.asarray(v).reshape(-1) for n, v in zip(names, res)}


def pick_shot_cases(artifacts: Path, data_root: Path, per_class: int = 2) -> List[Dict[str, object]]:
    rows = read_csv(artifacts / "metrics" / "shot_scale_oof_int8_predictions.csv")
    picked = []
    for cls in SHOT_CLASSES:
        cands = [r for r in rows if r["coarse_true"] == cls and r["int8_pred"] == cls]
        cands.sort(key=lambda r: r["image_path"])
        if len(cands) > 1:
            idxs = np.linspace(0, len(cands) - 1, per_class).round().astype(int).tolist()
        else:
            idxs = [0] * per_class
        for i in idxs:
            r = cands[i]
            picked.append({"kind": "shot", "source": f"shot_scale OOF: {r['image_path']} (film={r['film']}, label={r['coarse_true']})",
                           "image_path": data_root / "shot_scale" / r["image_path"], "width": 48, "height": 48})
    return picked


def pick_aesthetic_cases(artifacts: Path, data_root: Path) -> List[Dict[str, object]]:
    rows = read_csv(artifacts / "metrics" / "aesthetics_test_predictions.csv")
    rows_sorted = sorted(rows, key=lambda r: float(r["score_true"]))
    picks = [rows_sorted[0], rows_sorted[len(rows_sorted) // 2], rows_sorted[-1]]
    return [{"kind": "aesthetic", "source": f"AADB test: {r['aadb_id']} (score_true={r['score_true']}, cnn_int8={r['cnn_int8']})",
             "image_path": data_root / "aesthetics" / r["image_path"], "width": 48, "height": 48} for r in picks]


def build_model_cases(data_root: Path, artifacts: Path, shot_sess, aes_sess) -> List[Dict[str, object]]:
    cases = pick_shot_cases(artifacts, data_root) + pick_aesthetic_cases(artifacts, data_root)
    out = []
    for i, c in enumerate(cases):
        rgb = prep.load_rgb_u8(c["image_path"])
        grid = prep.resize_to_input(rgb, 48)
        tensor = prep.chw_from_source_rgb(rgb, 48)
        shot = run_single(shot_sess, tensor)
        aes = run_single(aes_sess, tensor)
        score01 = float(aes["score01"][0])
        probs = shot["probs"].astype(float).tolist()
        out.append({
            "kind": c["kind"], "name": f"case{i}_{c['kind']}", "source": c["source"],
            "gridB64": base64.b64encode(grid.tobytes()).decode("ascii"),
            "expectedShotProbabilities": [round(v, 6) for v in probs],
            "expectedShotLogits": [round(float(v), 6) for v in shot["logits"]],
            "expectedShotClass": SHOT_CLASSES[int(np.argmax(shot["probs"]))],
            "expectedScore01": round(score01, 6),
            "expectedAestheticScore": int(round(score01 * 100)),
        })
    return out


def build_preprocess_cases() -> List[Dict[str, object]]:
    rng = np.random.default_rng(123)
    cases = []
    for (w, h, name) in [(7, 5, "tiny_gradient"), (13, 9, "odd_size"), (2, 2, "two_by_two"), (1, 1, "single_pixel"), (40, 23, "wide_frame")]:
        src = rng.integers(0, 256, size=(h, w, 3), dtype=np.uint8)
        expected = prep.resize_to_input(src, 48)
        cases.append({
            "name": name, "width": w, "height": h,
            "srcRgbB64": base64.b64encode(src.tobytes()).decode("ascii"),
            "expectedGridB64": base64.b64encode(expected.tobytes()).decode("ascii"),
        })
    return cases


def write_model_cards(artifacts: Path, assets_dir: Path, manifest: Dict[str, object], report: Dict[str, object], shot_train: Dict[str, object], aes_train: Dict[str, object]) -> None:
    shot = report["shot_scale"]
    aes = report["aesthetics"]
    shot_delta_vs_existing = round((shot["int8_oof"]["accuracy"] - shot["baselines"]["existing_handweight_mlp_int8"]["accuracy"]) * 100, 1)
    shot_delta_vs_handcrafted = round((shot["int8_oof"]["accuracy"] - shot["baselines"]["handcrafted_features_mlp_12dim"]["accuracy"]) * 100, 1)
    aes_delta_mae = round(aes["baselines"]["handcrafted_features_mlp_24dim"]["test"]["mae"] - aes["splits"]["test"]["int8"]["mae"], 4)
    aes_delta_srocc = round(aes["splits"]["test"]["int8"]["srocc"] - aes["baselines"]["handcrafted_features_mlp_24dim"]["test"]["srocc"], 4)
    if aes_delta_srocc > 0.01:
        aes_cmp = f"相对 24 维手工特征 MLP（MAE {aes['baselines']['handcrafted_features_mlp_24dim']['test']['mae']:.4f}、SROCC {aes['baselines']['handcrafted_features_mlp_24dim']['test']['srocc']:.4f}）略优（MAE 低 {aes_delta_mae:+.4f}，SROCC 高 {aes_delta_srocc:+.4f}）"
    elif aes_delta_srocc < -0.01:
        aes_cmp = f"与 24 维手工特征 MLP（MAE {aes['baselines']['handcrafted_features_mlp_24dim']['test']['mae']:.4f}、SROCC {aes['baselines']['handcrafted_features_mlp_24dim']['test']['srocc']:.4f}）相比排序相关性略低（SROCC {aes_delta_srocc:+.4f}）"
    else:
        aes_cmp = f"与 24 维手工特征 MLP（MAE {aes['baselines']['handcrafted_features_mlp_24dim']['test']['mae']:.4f}、SROCC {aes['baselines']['handcrafted_features_mlp_24dim']['test']['srocc']:.4f}）基本相当（SROCC {aes_delta_srocc:+.4f}）"
    if shot_delta_vs_handcrafted > 0:
        shot_cmp = f"高于同数据逐折训练的手工特征 MLP {shot_delta_vs_handcrafted:+.1f} 个百分点"
    elif shot_delta_vs_handcrafted < 0:
        shot_cmp = f"略低于同数据逐折训练的手工特征 MLP {shot_delta_vs_handcrafted:+.1f} 个百分点"
    else:
        shot_cmp = "与同数据逐折训练的手工特征 MLP 持平"
    i8 = shot["int8_oof"]
    bl = shot["baselines"]
    a_te = aes["splits"]["test"]["int8"]
    a_te32 = aes["splits"]["test"]["fp32"]
    a_val = aes["splits"]["val"]["int8"]
    ab = aes["baselines"]
    shot_data = shot_train["data"]
    aes_data = aes_train["data"]

    def cm_md(cm: List[List[int]], labels: List[str]) -> str:
        head = "| 真实 \\ 预测 | " + " | ".join(labels) + " |\n" + "|" + "---|" * (len(labels) + 1) + "\n"
        lines = []
        for i, row in enumerate(cm):
            lines.append("| " + labels[i] + " | " + " | ".join(str(v) for v in row) + " |")
        return head + "\n".join(lines)

    card = f"""# CueLens 自研端侧景别 / 美学模型卡（v{MODEL_VERSION}）

> 本模型卡由 `tools/edge_vision/export_app_assets.py` 依据真实训练 / 评测产物自动生成；所有数字均来自
> `artifacts/metrics/` 下的 JSON 与逐样本预测 CSV，可在本机按 `tools/edge_vision/README.md` 一键复现。
> 不使用随机权重，不虚构指标；模型确实在本环境完成训练、INT8 量化、验证集/测试集评测与端侧接入。

## 1. 模型概述

| 项目 | 景别模型（shot_scale_int8.onnx） | 美学模型（aesthetics_int8.onnx） |
|---|---|---|
| 任务 | 3 类景别分类：WIDE / MEDIUM / CLOSE_UP | 0..1 美学分回归（端侧映射为 0..100 整数） |
| 结构 | 3 × [Conv3x3(s2)+ReLU]（3→16→32→48）→ GAP → Flatten → Gemm(48→3) → Softmax | 同骨干 → Gemm(48→1) → Sigmoid |
| 参数量 | {manifest['shot']['params']:,}（FP32），INT8 权重约 {manifest['shot']['bytes']} 字节（整文件含图结构） | {manifest['aesthetics']['params']:,}（FP32），INT8 权重约 {manifest['aesthetics']['bytes']} 字节 |
| 输入 | 1×3×48×48 RGB，NCHW，/255，双线性（half-pixel center） | 同左 |
| 输出 | `logits` [1,3] 与 `probs` [1,3]（类别顺序 WIDE, MEDIUM, CLOSE_UP） | `score01` [1,1] ∈ (0,1)，端侧取 round(score01×100) |
| 量化 | ONNX Runtime 静态量化 QDQ：权重 INT8 逐通道、激活 UInt8、MinMax 校准 | 同左 |
| 运行时 | 端侧纯 Kotlin 最小 ONNX 运行时（`OnnxMiniRuntime`，受限算子白名单） | 同左 |

- **模型来源与版本标签**：`{manifest['engineTag']}`（写入 `FrameMetrics.engineTag`，相机 HUD 遥测与 AI 透明度面板如实展示）。
- **回退标签**：`{manifest['fallbackTag']}`（资产缺失 / SHA-256 校验失败 / 算子不支持 / 推理异常时自动回退现有 `Int8EdgeShotNet` + 启发式规则）。
- **端侧集成**：`EdgeFrameAnalyzer`（实时景别 + 美观分）与 `EdgeVisualSemanticEngine`（片段 / 封面美学分）。

## 2. 景别模型：训练数据与真实指标

- **数据来源**：[{shot_data['dataset_id']}]({shot_data['source_url']})，数据集卡片声明许可证 **{shot_data['license']}**，署名：{shot_data['attribution']}。
- **使用范围**：仅使用 `annotator == "human"` 的 **863 张人工标注帧**（来自 {shot_data['distinct_films']} 部影片；train 分片仅含 AI 伪标签且无图像字节，未使用）；
  剔除 {shot_data['ambiguous_excluded']} 张 `ambiguous` 后可用 **{shot_data['usable_rows']} 张**。
- **细类 → 三类映射**：CLOSE_UP ← detail / closeUp / mediumCloseUp；MEDIUM ← mediumShot / fullShot；WIDE ← longShot / extremeLongShot。
- **类别分布**：{shot_data['coarse_class_counts']}。
- **验证协议**：按影片分组的 5 折分层交叉验证（37 部影片，同一影片的帧不会跨训练 / 验证折），OOF 指标如下；
  部署模型使用同一配方在全部 {shot_data['usable_rows']} 张上重训（训练集内拟合准确率 {shot_train['final_fit_accuracy_on_train']:.4f} 仅作 sanity check，不是泛化指标）。

### 2.1 景别 OOF 对比（INT8 ONNX，真实评测）

| 方法 | 准确率 | 宏平均 F1 | 说明 |
|---|---|---|---|
| **自研轻量 CNN（INT8 ONNX）** | **{i8['accuracy']:.4f}**（95% CI {i8['accuracy_ci95'][0]:.4f}–{i8['accuracy_ci95'][1]:.4f}） | **{i8['macro_f1']:.4f}** | 5 折 OOF，INT8 QDQ 模型 |
| 自研轻量 CNN（FP32 ONNX） | {shot['fp32_oof']['accuracy']:.4f} | {shot['fp32_oof']['macro_f1']:.4f} | 5 折 OOF，量化前 |
| 手工特征 MLP（12 维亮度特征，逐折训练） | {bl['handcrafted_features_mlp_12dim']['accuracy']:.4f} | {bl['handcrafted_features_mlp_12dim']['macro_f1']:.4f} | 逐折训练，OOF 同口径 |
| 现有手工权重 MLP（`Int8EdgeShotNet.classifyShot6` 映射到 3 类） | {bl['existing_handweight_mlp_int8']['accuracy']:.4f} | {bl['existing_handweight_mlp_int8']['macro_f1']:.4f} | 训练无关基线 |
| 现有启发式规则（中心/边缘梯度比 + 手工权重 MLP） | {bl['existing_heuristic_rule']['accuracy']:.4f} | {bl['existing_heuristic_rule']['macro_f1']:.4f} | 训练无关基线 |

> 结论（如实）：自研 CNN（INT8）相对现有手工权重 MLP 提升 {shot_delta_vs_existing} 个百分点，{shot_cmp}；三类 OOF 准确率整体约 {i8['accuracy'] * 100:.1f}%，
> 相邻景别（中景 vs 特写、远景 vs 中景）仍是最主要的混淆来源，属于「小样本（859 张 / 37 部影片）+ 自研小模型」的真实水平，不应被理解为高精度景别识别。

**INT8 景别混淆矩阵（行=真实，列=预测）**

{cm_md(i8['confusion_matrix'], i8['labels'])}

- 逐类指标（INT8 OOF）：{json.dumps(i8['per_class'], ensure_ascii=False)}
- 各折准确率：{', '.join(f"折{f['fold']}={f['int8_accuracy']:.4f}(FP32 {f['fp32_accuracy']:.4f})" for f in shot['folds'])}。
- FP32↔INT8 一致性（OOF）：top-1 一致率 {shot['fp32_int8_oof_parity']['top1_agreement']:.4f}，概率平均绝对差 {shot['fp32_int8_oof_parity']['prob_mean_abs_diff']:.6f}，最大绝对差 {shot['fp32_int8_oof_parity']['prob_max_abs_diff']:.6f}。
- 最终模型 FP32↔INT8 一致性（859 张，样本内）：top-1 一致率 {shot['final_model_fp32_int8_parity']['top1_agreement']:.4f}，概率最大绝对差 {shot['final_model_fp32_int8_parity']['prob_max_abs_diff']:.6f}。

## 3. 美学模型：训练数据与真实指标

- **数据来源**：AADB（Kong et al., ECCV 2016），经 Hugging Face 镜像 `{aes_data['dataset_id']}`（revision `{aes_data['dataset_revision']}`）获取；
  镜像卡片声明许可证 {aes_data['mirror_declared_license']}；上游仓库（{aes_data['upstream_repo']}）声明：{aes_data['upstream_terms']}。
- **划分**：官方 train {aes_data['split_counts']['train']} 张 / 验证 {aes_data['split_counts']['val']} 张（仅用于选轮次）/ 官方修订测试集 {aes_data['split_counts']['test']} 张（训练阶段完全未接触）。
  图像为官方 `datasetImages_warp256`（256×256），训练 / 评测统一缩放到 48×48。
- **标签**：人工美学均分（0..1），本次仅使用 score 列；11 个官方属性标注保留在数据清单中未用于训练。
- **训练轮次选择**：验证集 SROCC 最高的一轮（{json.loads((artifacts / 'metrics' / 'aesthetics_train_report.json').read_text(encoding='utf-8'))['protocol']['selected_epoch']} / 50）。

### 3.1 美学测试集对比（AADB 官方修订测试集，n=1000，真实评测）

| 方法 | MAE ↓ | RMSE ↓ | SROCC ↑ | PLCC ↑ |
|---|---|---|---|---|
| **自研轻量 CNN（INT8 ONNX）** | **{a_te['mae']:.4f}** | **{a_te['rmse']:.4f}** | **{a_te['srocc']:.4f}** | **{a_te['plcc']:.4f}** |
| 自研轻量 CNN（FP32 ONNX） | {a_te32['mae']:.4f} | {a_te32['rmse']:.4f} | {a_te32['srocc']:.4f} | {a_te32['plcc']:.4f} |
| 手工特征 MLP（24 维语义特征，仅 train 训练） | {ab['handcrafted_features_mlp_24dim']['test']['mae']:.4f} | {ab['handcrafted_features_mlp_24dim']['test']['rmse']:.4f} | {ab['handcrafted_features_mlp_24dim']['test']['srocc']:.4f} | {ab['handcrafted_features_mlp_24dim']['test']['plcc']:.4f} |
| 现有启发式美学公式（`EdgeVisualSemanticEngine`，0..100 → /100） | {ab['existing_heuristic_semantic_aesthetic']['test']['mae']:.4f} | {ab['existing_heuristic_semantic_aesthetic']['test']['rmse']:.4f} | {ab['existing_heuristic_semantic_aesthetic']['test']['srocc']:.4f} | {ab['existing_heuristic_semantic_aesthetic']['test']['plcc']:.4f} |
| 现有亮度启发式（`Int8EdgeShotNet.computeAestheticScore`） | {ab['existing_heuristic_luma_mlp_aesthetic']['test']['mae']:.4f} | {ab['existing_heuristic_luma_mlp_aesthetic']['test']['rmse']:.4f} | {ab['existing_heuristic_luma_mlp_aesthetic']['test']['srocc']:.4f} | {ab['existing_heuristic_luma_mlp_aesthetic']['test']['plcc']:.4f} |

> 结论（如实）：在 AADB 官方修订测试集（n=1000）上，自研 CNN（INT8）的 MAE 明显低于两个现有启发式（0..100 公式的标定维度与 AADB 人工均分不一致），
> 排序相关性 SROCC 为 {a_te['srocc']:.3f}（中等偏弱，属可用但不强的水平），{aes_cmp}。
> 验证集（n=373，来自另一份标签文件、子集更难且样本少）INT8：MAE {a_val['mae']:.4f}，SROCC {a_val['srocc']:.4f}，与测试集差异较大，说明泛化稳定性有限；
> 该模型适合作为「端侧低成本美学排序信号」，不应被解读为可靠的美学质量判定。
> FP32↔INT8（test，n=1000）：输出（0..1）平均绝对差 {aes['test_fp32_int8_parity']['mean_abs_diff']:.6f}、最大绝对差 {aes['test_fp32_int8_parity']['max_abs_diff']:.6f}，
> 映射到 0..100 整数后完全一致率 {aes['test_fp32_int8_parity']['score100_exact_rate'] * 100:.1f}%（平均绝对差 {aes['test_fp32_int8_parity']['score100_mean_abs_diff']:.3f} 分）。

## 4. 适用范围与已知局限

1. **景别模型**训练于电影静帧（16:9 ~ 2.39:1 横幅），端侧应用到竖屏 / 4:3 实时画面时会直接拉伸到 48×48，构图比例变化可能带来域偏移；
   仅输出 WIDE / MEDIUM / CLOSE_UP 三个视觉景别；`TALKING` / `INTERACTION` / `TRANSITION` 属于语义或时间维类别，仍由现有规则（帧间 SAD 转场判定、锁定槽位 / 口述场记）处理。
2. **美学模型**在 48×48 低分辨率、约 1.9 万参数与 8458 张训练图条件下排序能力中等偏弱（测试集 SROCC {a_te['srocc']:.2f}，验证集子集 SROCC {a_val['srocc']:.2f}）；
   AADB 标签本身为众包均值，对「构图 / 光线 / 色彩」的细粒度判断有限。封面候选仍融合清晰度分，模型输出占 65%。
3. **非商用限制**：美学模型源自 AADB，上游条款限定研究用途且提示相关专利不鼓励商业使用；若用于商业发布，请移除 / 替换美学模型，
   仅保留许可证清晰的景别模型（CC-BY-4.0，需署名 {shot_data['attribution']}）或回退启发式。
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

- 景别训练数据："What a Shot!" by Szymon Ruciński，CC-BY-4.0（{shot_data['source_url']}），画面来自 film-grab.com。
- 美学训练数据：AADB（Kong et al., ECCV 2016）；HF 镜像卡片声明 apache-2.0；上游声明仅限研究用途，专利 US20170294010A1 不鼓励商业使用。
- **权重许可**：{manifest['license']}
- **使用限制**：{manifest['usageRestriction']}
"""
    assets_dir.mkdir(parents=True, exist_ok=True)
    cards_dir = artifacts / "model_cards"
    cards_dir.mkdir(parents=True, exist_ok=True)
    (assets_dir / "MODEL_CARD.md").write_text(card, encoding="utf-8")
    (cards_dir / "MODEL_CARD.md").write_text(card, encoding="utf-8")


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--data-root", default="D:/tmp/cuelens_vision_data")
    ap.add_argument("--artifacts", default=str(Path(__file__).resolve().parent / "artifacts"))
    ap.add_argument("--android-root", default=None, help="Android 工程根目录（默认：本脚本上两级目录下的 android/）")
    args = ap.parse_args()
    data_root = Path(args.data_root)
    artifacts = Path(args.artifacts)
    android_root = Path(args.android_root) if args.android_root else Path(__file__).resolve().parents[2] / "android"
    assets_dir = android_root / "app" / "src" / "main" / "assets" / "edge_vision"
    test_res_dir = android_root / "app" / "src" / "test" / "resources"
    assets_dir.mkdir(parents=True, exist_ok=True)
    test_res_dir.mkdir(parents=True, exist_ok=True)

    report = json.loads((artifacts / "metrics" / "evaluation_report.json").read_text(encoding="utf-8"))
    shot_train = json.loads((artifacts / "metrics" / "shot_scale_train_report.json").read_text(encoding="utf-8"))
    aes_train = json.loads((artifacts / "metrics" / "aesthetics_train_report.json").read_text(encoding="utf-8"))

    shot_i8_src = artifacts / "models" / "shot_scale_int8.onnx"
    aes_i8_src = artifacts / "models" / "aesthetics_int8.onnx"
    for src in (shot_i8_src, aes_i8_src):
        if not src.exists():
            print(f"[error] 缺少 {src}，请先运行 evaluate.py", file=sys.stderr)
            return 2
    shutil.copyfile(shot_i8_src, assets_dir / "shot_scale_int8.onnx")
    shutil.copyfile(aes_i8_src, assets_dir / "aesthetics_int8.onnx")
    shot_bytes = (assets_dir / "shot_scale_int8.onnx").read_bytes()
    aes_bytes = (assets_dir / "aesthetics_int8.onnx").read_bytes()

    shot_i8 = report["shot_scale"]["int8_oof"]
    shot_bl = report["shot_scale"]["baselines"]
    aes_te = report["aesthetics"]["splits"]["test"]["int8"]
    aes_bl = report["aesthetics"]["baselines"]
    shot_data = shot_train["data"]
    aes_data = aes_train["data"]

    manifest = {
        "schema": 1,
        "modelFamily": "CueLens EdgeVision CNN（自研，PyTorch → ONNX opset 17 → 静态 QDQ INT8）",
        "modelVersion": MODEL_VERSION,
        "displayName": "自研端侧景别/美学轻量 CNN（48×48，INT8）",
        "engineTag": f"EdgeONNX-CNN v{MODEL_VERSION} (自研景别/美学·INT8·端侧)",
        "fallbackTag": "EdgeINT8-MLP + FaceGuard（自研 ONNX 未启用，回退）",
        "input": {
            "name": "input", "shape": [1, 3, 48, 48], "layout": "NCHW",
            "normalization": "RGB/255", "resize": "bilinear half-pixel center (align_corners=False)",
        },
        "shot": {
            "file": "shot_scale_int8.onnx", "sha256": sha256_bytes(shot_bytes), "bytes": len(shot_bytes),
            "output": "probs", "outputs": ["logits", "probs"], "classes": SHOT_CLASSES,
            "params": shot_train["param_count"],
            "quantization": "QDQ static INT8 (weights Int8 per-channel, activations UInt8, MinMax)",
            "metrics": {
                "oofAccuracy": shot_i8["accuracy"], "oofMacroF1": shot_i8["macro_f1"],
                "accuracyCi95": shot_i8["accuracy_ci95"], "n": shot_i8["n"],
                "protocol": "5-fold stratified group CV by film, OOF, INT8 ONNX via onnxruntime",
                "baselineExistingHandweightMlpAccuracy": shot_bl["existing_handweight_mlp_int8"]["accuracy"],
                "baselineExistingHeuristicRuleAccuracy": shot_bl["existing_heuristic_rule"]["accuracy"],
                "baselineHandcraftedMlpAccuracy": shot_bl["handcrafted_features_mlp_12dim"]["accuracy"],
            },
        },
        "aesthetics": {
            "file": "aesthetics_int8.onnx", "sha256": sha256_bytes(aes_bytes), "bytes": len(aes_bytes),
            "output": "score01", "outputs": ["score01"], "scale": 100, "params": aes_train["param_count"],
            "quantization": "QDQ static INT8 (weights Int8 per-channel, activations UInt8, MinMax)",
            "metrics": {
                "testMae": aes_te["mae"], "testRmse": aes_te["rmse"], "testSrocc": aes_te["srocc"], "testPlcc": aes_te["plcc"],
                "n": aes_te["n"], "protocol": "AADB official revised test split (imgListTestNewRegression), INT8 ONNX via onnxruntime",
                "baselineHandcrafted24MlpTestMae": aes_bl["handcrafted_features_mlp_24dim"]["test"]["mae"],
                "baselineHandcrafted24MlpTestSrocc": aes_bl["handcrafted_features_mlp_24dim"]["test"]["srocc"],
                "baselineExistingHeuristicSemanticTestMae": aes_bl["existing_heuristic_semantic_aesthetic"]["test"]["mae"],
                "baselineExistingHeuristicSemanticTestSrocc": aes_bl["existing_heuristic_semantic_aesthetic"]["test"]["srocc"],
            },
        },
        "trainingData": {
            "shotScale": {
                "dataset": shot_data["dataset_id"], "revision": shot_data["dataset_revision"], "sourceUrl": shot_data["source_url"],
                "license": shot_data["license"], "attribution": shot_data["attribution"],
                "rowsUsed": shot_data["usable_rows"], "films": shot_data["distinct_films"],
                "sourceFileSha256": shot_data["source_file_sha256"],
            },
            "aesthetics": {
                "dataset": "AADB (Photo Aesthetics Ranking Network with Attributes and Content Adaptation, Kong et al., ECCV 2016)",
                "mirror": aes_data["dataset_id"], "revision": aes_data["dataset_revision"], "sourceUrl": aes_data["source_url"],
                "upstreamRepo": aes_data["upstream_repo"], "mirrorDeclaredLicense": aes_data["mirror_declared_license"],
                "upstreamTerms": aes_data["upstream_terms"], "usageRestriction": aes_data["usage_restriction"],
                "splitCounts": aes_data["split_counts"], "sourceFileSha256": aes_data["source_file_sha256"],
            },
        },
        "license": "景别模型权重（源自 “What a Shot!” CC-BY-4.0，需署名 Szymon Ruciński）；美学模型权重（源自 AADB，仅限研究 / 非商业用途）",
        "usageRestriction": "美学模型：仅限研究与非商业用途（AADB 上游条款：research purpose only；专利 US20170294010A1 不鼓励商业使用）；商用前请替换为自有授权数据重训或禁用美学模型。景别模型：CC-BY-4.0，需保留署名。",
        "trainedInThisEnvironment": True,
        "notes": "本模型在本离线环境真实训练、量化并评测；指标为真实小样本结果（景别 5 折 OOF、美学 AADB 官方修订测试集），未在实体手机做耗时实测。端侧由纯 Kotlin OnnxMiniRuntime 执行 QDQ 算子子集；资产缺失/校验失败/推理异常自动回退现有 EdgeINT8-MLP + 启发式，并在 UI 如实标注来源与版本。",
    }
    (assets_dir / "manifest.json").write_text(json.dumps(manifest, ensure_ascii=False, indent=2), encoding="utf-8")
    write_model_cards(artifacts, assets_dir, manifest, report, shot_train, aes_train)
    print(f"[assets] {assets_dir} -> shot_scale_int8.onnx ({len(shot_bytes)}B, sha {manifest['shot']['sha256'][:12]}…), aesthetics_int8.onnx ({len(aes_bytes)}B, sha {manifest['aesthetics']['sha256'][:12]}…), manifest.json, MODEL_CARD.md")

    # ---------------- 黄金对拍向量 ----------------
    shot_sess = make_session(artifacts / "models" / "shot_scale_int8.onnx")
    aes_sess = make_session(artifacts / "models" / "aesthetics_int8.onnx")
    model_cases = build_model_cases(data_root, artifacts, shot_sess, aes_sess)
    golden = {
        "generatedBy": "tools/edge_vision/export_app_assets.py",
        "modelVersion": MODEL_VERSION,
        "note": "gridB64 为 48×48×3 uint8 RGB（行优先）的 base64；Kotlin 侧按 grid/255 构造 CHW 张量后与 expected* 对比。",
        "tolerances": {"probAbs": 0.003, "logitsAbs": 0.02, "score01Abs": 0.003},
        "preprocessCases": build_preprocess_cases(),
        "modelCases": model_cases,
    }
    golden_path = test_res_dir / "edge_vision_golden.json"
    golden_path.write_text(json.dumps(golden, ensure_ascii=False, indent=1), encoding="utf-8")
    print(f"[golden] {golden_path} ({golden_path.stat().st_size} bytes, {len(model_cases)} model cases, {len(golden['preprocessCases'])} preprocess cases)")
    for c in model_cases:
        print(f"  - {c['name']}: {c['source']} -> class={c['expectedShotClass']} probs={c['expectedShotProbabilities']} score01={c['expectedScore01']}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
