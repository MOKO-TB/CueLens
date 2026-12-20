"""统一评测脚本（仅依赖 numpy / onnx / onnxruntime，不需要 torch）：

1. 将景别 5 个折模型与最终模型、美学最终模型从 FP32 ONNX 静态量化为 INT8 QDQ ONNX；
2. 用 onnxruntime 计算：
   - 景别：INT8 与 FP32 的按影片分组 5 折 OOF 指标（准确率 / 宏 F1 / 混淆矩阵 / 95% bootstrap CI），
     最终模型 FP32↔INT8 一致性；并与现有启发式规则、现有手工权重 MLP（Int8EdgeShotNet）、
     手工特征 MLP（12 维亮度特征，逐折训练）对比；
   - 美学：INT8 与 FP32 在 AADB 官方测试集（1000 张）与验证集（373 张）上的 MAE / RMSE / PLCC / SROCC，
     FP32↔INT8 一致性；并与现有启发式（EdgeVisualSemanticEngine 美学公式、Int8EdgeShotNet.computeAestheticScore）
     以及手工特征 MLP（24 维语义特征，仅在 train 划分上训练）对比。
3. 输出 artifacts/metrics/evaluation_report.json 与逐样本预测 CSV，供模型卡与 manifest 引用。

用法：
  python evaluate.py --data-root D:/tmp/cuelens_vision_data --artifacts D:/bisai/tools/edge_vision/artifacts
"""
from __future__ import annotations

import argparse
import csv
import json
import sys
import time
from pathlib import Path
from typing import Dict, List

import numpy as np
import onnxruntime as ort

sys.path.insert(0, str(Path(__file__).resolve().parent))
from folds import make_stratified_group_folds  # noqa: E402
from metrics_utils import bootstrap_ci_accuracy, classification_report, regression_metrics  # noqa: E402
from onnx_quantize import quantize_fp32_to_int8, summarize_quantized_model  # noqa: E402

COARSE_CLASSES = ["WIDE", "MEDIUM", "CLOSE_UP"]
SEED = 42


def make_session(path: Path) -> ort.InferenceSession:
    so = ort.SessionOptions()
    so.intra_op_num_threads = 1
    so.inter_op_num_threads = 1
    so.graph_optimization_level = ort.GraphOptimizationLevel.ORT_ENABLE_ALL
    return ort.InferenceSession(str(path), so, providers=["CPUExecutionProvider"])


def run_model(sess: ort.InferenceSession, x: np.ndarray, batch: int = 1) -> Dict[str, np.ndarray]:
    # 模型为固定 batch=1（端侧最小运行时要求静态形状），逐张推理。
    iname = sess.get_inputs()[0].name
    onames = [o.name for o in sess.get_outputs()]
    acc: Dict[str, List[np.ndarray]] = {n: [] for n in onames}
    for i in range(0, len(x), batch):
        res = sess.run(None, {iname: x[i : i + batch].astype(np.float32)})
        for n, arr in zip(onames, res):
            acc[n].append(np.asarray(arr))
    return {n: np.concatenate(v, axis=0) for n, v in acc.items()}


def u8_to_chw(u8: np.ndarray) -> np.ndarray:
    return np.ascontiguousarray(u8.astype(np.float32).transpose(0, 3, 1, 2) / np.float32(255.0))


def read_csv(path: Path) -> List[Dict[str, str]]:
    with path.open(encoding="utf-8") as f:
        return list(csv.DictReader(f))


def _sigmoid(z: np.ndarray) -> np.ndarray:
    return 1.0 / (1.0 + np.exp(-np.clip(z, -30.0, 30.0)))


def train_handcrafted_mlp_numpy(
    x_train: np.ndarray, y_train: np.ndarray, eval_sets: Dict[str, np.ndarray],
    hidden: int = 32, epochs: int = 300, lr: float = 3e-3, weight_decay: float = 1e-3, seed: int = 0
) -> Dict[str, np.ndarray]:
    """手工特征 MLP 基线（24 → 32 → 1，ReLU，BCEWithLogits，全批量 Adam），纯 numpy 实现以便无 torch 复现。"""
    mu = x_train.mean(axis=0, keepdims=True)
    sd = x_train.std(axis=0, keepdims=True) + 1e-6
    xt = ((x_train - mu) / sd).astype(np.float64)
    yt = y_train.astype(np.float64)
    rng = np.random.default_rng(seed)
    d = xt.shape[1]
    w1 = rng.normal(0.0, np.sqrt(2.0 / d), (d, hidden))
    b1 = np.zeros(hidden)
    w2 = rng.normal(0.0, np.sqrt(1.0 / hidden), (hidden, 1))
    b2 = np.zeros(1)
    params = [w1, b1, w2, b2]
    m = [np.zeros_like(p) for p in params]
    v = [np.zeros_like(p) for p in params]
    beta1, beta2, eps = 0.9, 0.999, 1e-8
    for t in range(1, epochs + 1):
        h = np.maximum(0.0, xt @ w1 + b1)
        logit = (h @ w2 + b2).reshape(-1)
        p = _sigmoid(logit)
        d_logit = (p - yt) / len(yt)
        g_w2 = h.T @ d_logit.reshape(-1, 1) + weight_decay * w2
        g_b2 = np.array([d_logit.sum()])
        d_h = (d_logit.reshape(-1, 1) @ w2.T) * (h > 0)
        g_w1 = xt.T @ d_h + weight_decay * w1
        g_b1 = d_h.sum(axis=0)
        for i, (param, grad) in enumerate(zip(params, [g_w1, g_b1, g_w2, g_b2])):
            m[i] = beta1 * m[i] + (1 - beta1) * grad
            v[i] = beta2 * v[i] + (1 - beta2) * grad * grad
            mh = m[i] / (1 - beta1 ** t)
            vh = v[i] / (1 - beta2 ** t)
            param -= lr * mh / (np.sqrt(vh) + eps)

    out = {}
    for name, x in eval_sets.items():
        xn = (x - mu) / sd
        h = np.maximum(0.0, xn @ w1 + b1)
        out[name] = _sigmoid((h @ w2 + b2).reshape(-1)).astype(np.float32)
    return out


def evaluate_shot(data_root: Path, artifacts: Path) -> Dict[str, object]:
    rows = read_csv(data_root / "shot_scale" / "labels.csv")
    y = np.array([COARSE_CLASSES.index(r["coarse_label"]) for r in rows], dtype=np.int64)
    films = [r["film"] for r in rows]
    u8 = np.load(data_root / "shot_scale" / "cache_48.npy")
    x_all = u8_to_chw(u8)
    folds = np.array(make_stratified_group_folds(rows, n_splits=5, seed=SEED))
    n = len(rows)

    fps_dir = artifacts / "models" / "folds"
    fps_dir.mkdir(parents=True, exist_ok=True)
    oof_fp32 = np.zeros((n, 3), dtype=np.float32)
    oof_int8 = np.zeros((n, 3), dtype=np.float32)
    fold_summaries = []
    for k in range(5):
        tr = np.where(folds != k)[0]
        va = np.where(folds == k)[0]
        fp32_path = fps_dir / f"shot_scale_fold{k}_fp32.onnx"
        int8_path = fps_dir / f"shot_scale_fold{k}_int8.onnx"
        # 折内校准只使用该折训练集图像，避免验证折信息进入量化参数
        calib_rng = np.random.default_rng(SEED + 100 + k)
        calib_idx = np.sort(calib_rng.choice(tr, size=min(300, len(tr)), replace=False))
        qinfo = quantize_fp32_to_int8(fp32_path, int8_path, x_all[calib_idx], "input")
        fp32_out = run_model(make_session(fp32_path), x_all[va])
        int8_out = run_model(make_session(int8_path), x_all[va])
        oof_fp32[va] = fp32_out["probs"]
        oof_int8[va] = int8_out["probs"]
        diff = np.abs(fp32_out["probs"] - int8_out["probs"])
        fold_summaries.append({
            "fold": k, "n_val": int(len(va)), "val_films": sorted({films[i] for i in va}),
            "fp32_accuracy": round(float((fp32_out["probs"].argmax(1) == y[va]).mean()), 4),
            "int8_accuracy": round(float((int8_out["probs"].argmax(1) == y[va]).mean()), 4),
            "fp32_int8_top1_agreement": round(float((fp32_out["probs"].argmax(1) == int8_out["probs"].argmax(1)).mean()), 4),
            "prob_mean_abs_diff": round(float(diff.mean()), 6),
            "prob_max_abs_diff": round(float(diff.max()), 6),
            "quant_bytes": qinfo["bytes"],
        })
        print(f"[shot fold {k}] fp32_acc={fold_summaries[-1]['fp32_accuracy']:.4f} int8_acc={fold_summaries[-1]['int8_accuracy']:.4f} "
              f"agree={fold_summaries[-1]['fp32_int8_top1_agreement']:.4f} maxdiff={fold_summaries[-1]['prob_max_abs_diff']:.5f}", flush=True)

    def full_report(probs: np.ndarray) -> Dict[str, object]:
        pred = probs.argmax(axis=1)
        rep = classification_report(y.tolist(), pred.tolist(), COARSE_CLASSES)
        rep["accuracy_ci95"] = bootstrap_ci_accuracy(y.tolist(), pred.tolist())
        return rep

    rep_fp32 = full_report(oof_fp32)
    rep_int8 = full_report(oof_int8)
    oof_diff = np.abs(oof_fp32 - oof_int8)
    oof_agree = float((oof_fp32.argmax(1) == oof_int8.argmax(1)).mean())

    # 最终部署模型 FP32 → INT8 量化与一致性检查
    final_fp32 = artifacts / "models" / "shot_scale_fp32.onnx"
    final_int8 = artifacts / "models" / "shot_scale_int8.onnx"
    shot_calib_path = artifacts / "calib" / "shot_calib.npy"
    if not shot_calib_path.exists():
        # 与 train_shot_scale.py 完全一致的可复现校准集：全部 859 张中 seed=43 抽 300 张
        shot_calib_path.parent.mkdir(parents=True, exist_ok=True)
        cidx = np.sort(np.random.default_rng(SEED + 1).choice(n, size=min(300, n), replace=False))
        np.save(shot_calib_path, x_all[cidx].astype(np.float32))
    shot_calib = np.load(shot_calib_path)
    shot_qinfo = quantize_fp32_to_int8(final_fp32, final_int8, shot_calib, "input")
    fin_fp32 = run_model(make_session(final_fp32), x_all)
    fin_int8 = run_model(make_session(final_int8), x_all)
    fin_diff = np.abs(fin_fp32["probs"] - fin_int8["probs"])
    final_parity = {
        "n": int(n),
        "top1_agreement": round(float((fin_fp32["probs"].argmax(1) == fin_int8["probs"].argmax(1)).mean()), 4),
        "prob_mean_abs_diff": round(float(fin_diff.mean()), 6),
        "prob_max_abs_diff": round(float(fin_diff.max()), 6),
        "note": "在全部 859 张（最终模型训练集）上比较 FP32 与 INT8 导出模型的前向输出一致性，不代表泛化精度。",
    }
    print(f"[shot final parity] top1_agree={final_parity['top1_agreement']} mean_diff={final_parity['prob_mean_abs_diff']} max_diff={final_parity['prob_max_abs_diff']}", flush=True)

    train_report = json.loads((artifacts / "metrics" / "shot_scale_train_report.json").read_text(encoding="utf-8"))
    baselines = {
        "existing_handweight_mlp_int8": train_report["baseline_existing_handweight_mlp"],
        "existing_heuristic_rule": train_report["baseline_existing_heuristic_rule"],
        "handcrafted_features_mlp_12dim": train_report["baseline_handcrafted_features_mlp"],
    }
    # 逐样本预测明细
    with (artifacts / "metrics" / "shot_scale_oof_int8_predictions.csv").open("w", newline="", encoding="utf-8") as f:
        w = csv.writer(f)
        w.writerow(["image_path", "film", "fold", "label_name", "coarse_true", "fp32_pred", "int8_pred", "int8_p_wide", "int8_p_medium", "int8_p_closeup"])
        for i, r in enumerate(rows):
            w.writerow([r["image_path"], r["film"], int(folds[i]), r["label_name"], r["coarse_label"],
                        COARSE_CLASSES[int(oof_fp32[i].argmax())], COARSE_CLASSES[int(oof_int8[i].argmax())],
                        f"{oof_int8[i, 0]:.5f}", f"{oof_int8[i, 1]:.5f}", f"{oof_int8[i, 2]:.5f}"])
    return {
        "protocol": {
            "cv": "5-fold stratified group CV grouped by film (37 films)",
            "int8_quantization": "onnxruntime.quantization.quantize_static, QDQ, activation UInt8, weight Int8 per-channel, MinMax calibration (300 train-fold images)",
            "fp32_oof": "5 个折模型的 FP32 ONNX 在各自留出折上的 OOF 指标",
            "int8_oof": "同 5 个折模型静态 INT8 量化后在各自留出折上的 OOF 指标（部署等价形态）",
            "baselines": "现有启发式规则 / 现有手工权重 MLP / 手工特征 MLP 均为训练无关或逐折训练后在留出折评测，与 OOF 同口径",
        },
        "int8_oof": rep_int8,
        "fp32_oof": rep_fp32,
        "fp32_int8_oof_parity": {"top1_agreement": round(oof_agree, 4), "prob_mean_abs_diff": round(float(oof_diff.mean()), 6), "prob_max_abs_diff": round(float(oof_diff.max()), 6)},
        "folds": fold_summaries,
        "final_model_fp32_int8_parity": final_parity,
        "quantization": shot_qinfo,
        "baselines": {k: {kk: vv for kk, vv in v.items() if kk in ("n", "accuracy", "macro_f1", "cohen_kappa", "accuracy_ci95", "confusion_matrix", "labels", "per_class")} for k, v in baselines.items()},
    }


def evaluate_aesthetics(data_root: Path, artifacts: Path) -> Dict[str, object]:
    rows = read_csv(data_root / "aesthetics" / "labels.csv")
    split = np.array([r["split"] for r in rows])
    y = np.array([float(r["score"]) for r in rows], dtype=np.float32)
    u8 = np.load(data_root / "aesthetics" / "cache_48.npy")
    x_all = u8_to_chw(u8)
    idx_tr = np.where(split == "train")[0]
    idx_va = np.where(split == "val")[0]
    idx_te = np.where(split == "test")[0]

    fp32_path = artifacts / "models" / "aesthetics_fp32.onnx"
    int8_path = artifacts / "models" / "aesthetics_int8.onnx"
    calib_path = artifacts / "calib" / "aesthetic_calib.npy"
    if not calib_path.exists():
        # 与 train_aesthetics.py 完全一致的可复现校准集：train 划分中 seed=43 抽 400 张
        calib_path.parent.mkdir(parents=True, exist_ok=True)
        cidx = np.sort(np.random.default_rng(SEED + 1).choice(idx_tr, size=min(400, len(idx_tr)), replace=False))
        np.save(calib_path, x_all[cidx].astype(np.float32))
    calib = np.load(calib_path)
    qinfo = quantize_fp32_to_int8(fp32_path, int8_path, calib, "input")
    s_fp32 = make_session(fp32_path)
    s_int8 = make_session(int8_path)
    out = {}
    for name, idx in (("train_in_sample", idx_tr), ("val", idx_va), ("test", idx_te)):
        p32 = run_model(s_fp32, x_all[idx])["score01"].reshape(-1)
        p8 = run_model(s_int8, x_all[idx])["score01"].reshape(-1)
        out[name] = {
            "fp32": regression_metrics(y[idx], p32),
            "int8": regression_metrics(y[idx], p8),
            "fp32_int8": {
                "mean_abs_diff": round(float(np.abs(p32 - p8).mean()), 6),
                "max_abs_diff": round(float(np.abs(p32 - p8).max()), 6),
                "score100_exact_rate": round(float((np.rint(p32 * 100) == np.rint(p8 * 100)).mean()), 4),
                "score100_mean_abs_diff": round(float(np.abs(np.rint(p32 * 100) - np.rint(p8 * 100)).mean()), 4),
            },
            "_pred_int8": p8,
            "_pred_fp32": p32,
        }
        print(f"[aesthetics {name}] int8={out[name]['int8']} fp32_mae={out[name]['fp32']['mae']} fp32_srocc={out[name]['fp32']['srocc']}", flush=True)
    te = out["test"]
    test_parity = {
        "n": int(len(idx_te)),
        "mean_abs_diff": te["fp32_int8"]["mean_abs_diff"],
        "max_abs_diff": te["fp32_int8"]["max_abs_diff"],
        "score100_exact_rate": te["fp32_int8"]["score100_exact_rate"],
        "score100_mean_abs_diff": te["fp32_int8"]["score100_mean_abs_diff"],
        "srocc_fp32": te["fp32"]["srocc"], "srocc_int8": te["int8"]["srocc"],
        "mae_fp32": te["fp32"]["mae"], "mae_int8": te["int8"]["mae"],
    }
    print(f"[aesthetics test parity] {test_parity}", flush=True)

    # 基线：现有启发式与手工特征 MLP（仅用 train 训练）
    feat = np.load(data_root / "aesthetics" / "handcrafted_features.npz")
    raw24, x12, aes_sem, aes_mlp = feat["raw24"], feat["x12"], feat["aes_sem"], feat["aes_mlp"]
    hc = train_handcrafted_mlp_numpy(raw24[idx_tr], y[idx_tr], {"val": raw24[idx_va], "test": raw24[idx_te]})
    hc_x12 = train_handcrafted_mlp_numpy(x12[idx_tr], y[idx_tr], {"val": x12[idx_va], "test": x12[idx_te]})
    baselines = {
        "existing_heuristic_semantic_aesthetic": {
            "val": regression_metrics(y[idx_va], aes_sem[idx_va] / 100.0),
            "test": regression_metrics(y[idx_te], aes_sem[idx_te] / 100.0),
            "note": "EdgeVisualSemanticEngine.extractVisualProfileFromBitmap 的启发式美学公式（0..100）/100",
        },
        "existing_heuristic_luma_mlp_aesthetic": {
            "val": regression_metrics(y[idx_va], aes_mlp[idx_va] / 100.0),
            "test": regression_metrics(y[idx_te], aes_mlp[idx_te] / 100.0),
            "note": "Int8EdgeShotNet.computeAestheticScore 启发式（0..100）/100",
        },
        "handcrafted_features_mlp_24dim": {
            "val": regression_metrics(y[idx_va], hc["val"]),
            "test": regression_metrics(y[idx_te], hc["test"]),
            "note": "24 维 EdgeVisualSemanticEngine 原始特征 → 32 → 1 MLP（BCE），仅在 AADB train 上训练",
        },
        "handcrafted_features_mlp_12dim_luma": {
            "val": regression_metrics(y[idx_va], hc_x12["val"]),
            "test": regression_metrics(y[idx_te], hc_x12["test"]),
            "note": "12 维亮度网格特征 → 32 → 1 MLP，仅在 AADB train 上训练",
        },
    }
    print("[aesthetics baselines test]")
    for k, v in baselines.items():
        print("  ", k, v["test"])

    with (artifacts / "metrics" / "aesthetics_test_predictions.csv").open("w", newline="", encoding="utf-8") as f:
        w = csv.writer(f)
        w.writerow(["image_path", "aadb_id", "split", "score_true", "cnn_int8", "cnn_fp32", "handcrafted_mlp_24", "heuristic_semantic", "heuristic_luma_mlp"])
        for j, i in enumerate(idx_te):
            w.writerow([rows[i]["image_path"], rows[i]["aadb_id"], rows[i]["split"], f"{y[i]:.4f}", f"{out['test']['_pred_int8'][j]:.5f}", f"{out['test']['_pred_fp32'][j]:.5f}",
                        f"{hc['test'][j]:.5f}", f"{aes_sem[i] / 100.0:.4f}", f"{aes_mlp[i] / 100.0:.4f}"])

    def clean(d: Dict[str, object]) -> Dict[str, object]:
        return {k: v for k, v in d.items() if not k.startswith("_")}

    return {
        "protocol": {
            "data": "AADB（train 8458 / val 373 / test 1000 官方修订测试集），score ∈ [0,1] 为人工美学均分",
            "cnn": "自研 3 层轻量 CNN（19,107 参数，48×48 RGB 输入），验证集选轮次，训练阶段未接触 test",
            "int8_quantization": "onnxruntime.quantization.quantize_static, QDQ, activation UInt8, weight Int8 per-channel, MinMax calibration (400 train images)",
            "baselines": "现有启发式直接评测；手工特征 MLP 仅在 train 训练；所有方法在同一 test（1000 张）上评测",
            "metrics_note": "分数均为 0..1 尺度；MAE 越低越好，SROCC/PLCC 越高越好",
        },
        "splits": {k: clean(v) for k, v in out.items()},
        "test_fp32_int8_parity": test_parity,
        "quantization": qinfo,
        "baselines": baselines,
    }


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--data-root", default="D:/tmp/cuelens_vision_data")
    ap.add_argument("--artifacts", default=str(Path(__file__).resolve().parent / "artifacts"))
    args = ap.parse_args()
    data_root = Path(args.data_root)
    artifacts = Path(args.artifacts)
    t0 = time.time()
    shot = evaluate_shot(data_root, artifacts)
    aes = evaluate_aesthetics(data_root, artifacts)
    report = {
        "generated_by": "tools/edge_vision/evaluate.py",
        "onnxruntime_version": ort.__version__,
        "shot_scale": shot,
        "aesthetics": aes,
        "elapsed_seconds": round(time.time() - t0, 1),
    }
    (artifacts / "metrics" / "evaluation_report.json").write_text(json.dumps(report, ensure_ascii=False, indent=2), encoding="utf-8")
    (artifacts / "metrics" / "shot_quantization.json").write_text(json.dumps(shot["quantization"], ensure_ascii=False, indent=2), encoding="utf-8")
    (artifacts / "metrics" / "aesthetics_quantization.json").write_text(json.dumps(aes["quantization"], ensure_ascii=False, indent=2), encoding="utf-8")
    print(f"[done] evaluation_report.json in {time.time() - t0:.1f}s", flush=True)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
