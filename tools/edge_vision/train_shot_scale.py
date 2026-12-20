"""景别（3 类：WIDE / MEDIUM / CLOSE_UP）轻量 CNN 训练、交叉验证、基线与 ONNX 导出。

用法（需在含 torch 的环境运行，并确保 onnx 可导入）：
  python train_shot_scale.py --data-root D:/tmp/cuelens_vision_data --artifacts D:/bisai/tools/edge_vision/artifacts
可选：
  --pilot            只跑折 0 用于超参探路，不写最终产物
  --folds 5 --epochs 70

数据：data/shot_scale/labels.csv（859 张人工标注帧、37 部影片；按影片分组做 5 折分层交叉验证，
避免同一部影片的相邻帧同时出现在训练与验证折造成泄漏）。最终部署模型用同一配方在全部 859 张上重训。
"""
from __future__ import annotations

import argparse
import copy
import csv
import json
import math
import sys
import time
from collections import Counter, defaultdict
from pathlib import Path
from typing import Dict, List, Sequence, Tuple

import numpy as np
import torch
import torch.nn as nn

sys.path.insert(0, str(Path(__file__).resolve().parent))
import preprocessing as prep  # noqa: E402
from cnn_models import INPUT_SIZE, ShotScaleExport, ShotScaleNet, count_parameters  # noqa: E402
from heuristics_baseline import evaluate_shot_baselines  # noqa: E402
from metrics_utils import bootstrap_ci_accuracy, classification_report  # noqa: E402

COARSE_CLASSES = ["WIDE", "MEDIUM", "CLOSE_UP"]
SEED = 42
DEVICE = torch.device("cuda" if torch.cuda.is_available() else "cpu")


def read_labels(data_root: Path) -> List[Dict[str, str]]:
    csv_path = data_root / "shot_scale" / "labels.csv"
    with csv_path.open(encoding="utf-8") as f:
        return list(csv.DictReader(f))


def load_cache(data_root: Path, rows: Sequence[Dict[str, str]]) -> np.ndarray:
    """返回 N x 48 x 48 x 3 的 uint8 缓存（与 preprocessing.chw_from_source_rgb 同源）。"""
    cache = data_root / "shot_scale" / f"cache_{INPUT_SIZE}.npy"
    if cache.exists():
        arr = np.load(cache)
        if arr.shape[0] == len(rows):
            return arr
    arr = np.zeros((len(rows), INPUT_SIZE, INPUT_SIZE, 3), dtype=np.uint8)
    for i, r in enumerate(rows):
        rgb = prep.load_rgb_u8(data_root / "shot_scale" / r["image_path"])
        arr[i] = prep.resize_to_input(rgb, INPUT_SIZE)
    np.save(cache, arr)
    return arr


from folds import make_stratified_group_folds  # noqa: E402  （训练/评测共用，无 torch 依赖）


def augment_u8(u8: np.ndarray, rng: np.random.Generator) -> np.ndarray:
    """训练增强（在 48x48 uint8 上）：随机裁切 40~48 再缩放、水平翻转、亮度/对比度扰动。"""
    h = w = INPUT_SIZE
    crop = int(rng.integers(40, h + 1))
    top = int(rng.integers(0, h - crop + 1))
    left = int(rng.integers(0, w - crop + 1))
    sub = u8[top : top + crop, left : left + crop]
    if crop != h:
        sub = np.clip(np.rint(prep.bilinear_resize_rgb(sub, h, w)), 0, 255).astype(np.uint8)
    if rng.random() < 0.5:
        sub = sub[:, ::-1]
    x = sub.astype(np.float32) / np.float32(255.0)
    contrast = float(rng.uniform(0.88, 1.12))
    brightness = float(rng.uniform(-0.08, 0.08))
    x = np.clip((x - 0.5) * contrast + 0.5 + brightness, 0.0, 1.0)
    return np.ascontiguousarray(x.transpose(2, 0, 1), dtype=np.float32)


def u8_to_chw(u8: np.ndarray) -> np.ndarray:
    return np.ascontiguousarray(u8.astype(np.float32).transpose(0, 3, 1, 2) / np.float32(255.0))


def make_class_weights(y: np.ndarray, mode: str) -> torch.Tensor | None:
    if mode == "none":
        return None
    counts = np.bincount(y, minlength=len(COARSE_CLASSES)).astype(np.float64)
    w = len(y) / (len(COARSE_CLASSES) * np.maximum(counts, 1.0))
    if mode == "sqrt":
        w = np.sqrt(w)
    return torch.tensor(w, dtype=torch.float32, device=DEVICE)


@torch.no_grad()
def predict_probs(model: nn.Module, x_chw: np.ndarray, batch: int = 256) -> np.ndarray:
    model.eval()
    outs = []
    for i in range(0, len(x_chw), batch):
        xb = torch.from_numpy(x_chw[i : i + batch]).to(DEVICE)
        outs.append(torch.softmax(model(xb), dim=1).cpu().numpy())
    return np.concatenate(outs, axis=0)


def train_cnn(
    train_u8: np.ndarray,
    train_y: np.ndarray,
    epochs: int,
    seed: int,
    class_weight_mode: str,
    lr: float = 2.0e-3,
    batch: int = 32,
    dropout: float = 0.2,
    weight_decay: float = 1e-4,
    label_smoothing: float = 0.05,
    ema_decay: float = 0.995,
    mixup_alpha: float = 0.4,
    log_every: int = 0,
    val_chw: np.ndarray | None = None,
    val_y: np.ndarray | None = None,
) -> ShotScaleNet:
    """训练景别 CNN：AdamW + 余弦退火 + 类别加权（sqrt）+ 标签平滑 + Mixup(α=0.4, p=0.5) + 权重 EMA。"""
    torch.manual_seed(seed)
    np.random.seed(seed)
    rng = np.random.default_rng(seed)
    model = ShotScaleNet(num_classes=len(COARSE_CLASSES), dropout=dropout).to(DEVICE)
    ema_model = copy.deepcopy(model).eval()
    opt = torch.optim.AdamW(model.parameters(), lr=lr, weight_decay=weight_decay)
    sched = torch.optim.lr_scheduler.CosineAnnealingLR(opt, T_max=epochs, eta_min=lr * 0.02)
    criterion = nn.CrossEntropyLoss(
        label_smoothing=label_smoothing, weight=make_class_weights(train_y, class_weight_mode)
    )
    n = len(train_u8)
    step = 0
    for epoch in range(1, epochs + 1):
        model.train()
        order = rng.permutation(n)
        total_loss = 0.0
        for i in range(0, n, batch):
            idx = order[i : i + batch]
            xb = np.stack([augment_u8(train_u8[j], rng) for j in idx], axis=0)
            yb = train_y[idx]
            x_t = torch.from_numpy(xb).to(DEVICE)
            y_t = torch.from_numpy(yb).long().to(DEVICE)
            opt.zero_grad(set_to_none=True)
            if mixup_alpha > 0 and rng.random() < 0.5:
                lam = float(rng.beta(mixup_alpha, mixup_alpha))
                perm = torch.randperm(len(idx), device=DEVICE)
                out = model(lam * x_t + (1.0 - lam) * x_t[perm])
                loss = lam * criterion(out, y_t) + (1.0 - lam) * criterion(out, y_t[perm])
            else:
                loss = criterion(model(x_t), y_t)
            loss.backward()
            opt.step()
            step += 1
            d = min(ema_decay, (1.0 + step) / (10.0 + step))
            with torch.no_grad():
                for pe, p in zip(ema_model.parameters(), model.parameters()):
                    pe.mul_(d).add_(p, alpha=1.0 - d)
            total_loss += float(loss.detach()) * len(idx)
        sched.step()
        if log_every and (epoch % log_every == 0 or epoch == epochs):
            msg = f"  epoch {epoch:3d}/{epochs} loss={total_loss / n:.4f}"
            if val_chw is not None and val_y is not None:
                p = predict_probs(ema_model, val_chw).argmax(axis=1)
                acc = float((p == val_y).mean())
                msg += f" ema_val_acc={acc:.4f}"
            print(msg, flush=True)
    return ema_model


# ---------------------------------------------------------------------------
# 手工特征 MLP 基线（12 维亮度网格特征 → 16 → 3），逐折训练以得到 OOF 预测
# ---------------------------------------------------------------------------
def train_handcrafted_mlp(x_train: np.ndarray, y_train: np.ndarray, x_val: np.ndarray, seed: int = SEED) -> np.ndarray:
    torch.manual_seed(seed)
    mean = x_train.mean(axis=0, keepdims=True)
    std = x_train.std(axis=0, keepdims=True) + 1e-6
    xt = torch.tensor((x_train - mean) / std, dtype=torch.float32)
    yt = torch.tensor(y_train, dtype=torch.long)
    xv = torch.tensor((x_val - mean) / std, dtype=torch.float32)
    net = nn.Sequential(nn.Linear(12, 16), nn.ReLU(), nn.Linear(16, 3))
    opt = torch.optim.Adam(net.parameters(), lr=0.02, weight_decay=1e-3)
    for _ in range(400):
        opt.zero_grad()
        loss = nn.functional.cross_entropy(net(xt), yt)
        loss.backward()
        opt.step()
    with torch.no_grad():
        return torch.softmax(net(xv), dim=1).numpy()


def export_onnx(model: nn.Module, out_path: Path) -> None:
    """导出 FP32 ONNX（opset 17，legacy TorchScript exporter，图仅含 Conv/Relu/GlobalAveragePool/Flatten/Gemm[/Softmax]）。"""
    import onnx

    wrapper = ShotScaleExport(model).eval().cpu()
    dummy = torch.randn(1, 3, INPUT_SIZE, INPUT_SIZE)
    out_path.parent.mkdir(parents=True, exist_ok=True)
    torch.onnx.export(
        wrapper,
        (dummy,),
        str(out_path),
        input_names=["input"],
        output_names=["logits", "probs"],
        opset_version=17,
        dynamo=False,
        do_constant_folding=True,
    )
    m = onnx.load(str(out_path))
    onnx.checker.check_model(m)
    ops = [n.op_type for n in m.graph.node]
    print(f"[export] {out_path.name} bytes={out_path.stat().st_size} ops={ops}", flush=True)


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--data-root", default="D:/tmp/cuelens_vision_data")
    ap.add_argument("--artifacts", default=str(Path(__file__).resolve().parent / "artifacts"))
    ap.add_argument("--folds", type=int, default=5)
    ap.add_argument("--epochs", type=int, default=140)
    ap.add_argument("--class-weight", default="sqrt", choices=["none", "sqrt", "inv"])
    ap.add_argument("--lr", type=float, default=2.0e-3)
    ap.add_argument("--pilot", action="store_true")
    ap.add_argument("--seeds", type=int, default=1, help="仅影响最终模型：多 seed 取验证集最优（默认 1）")
    args = ap.parse_args()

    data_root = Path(args.data_root)
    artifacts = Path(args.artifacts)
    rows = read_labels(data_root)
    y_all = np.array([COARSE_CLASSES.index(r["coarse_label"]) for r in rows], dtype=np.int64)
    films = [r["film"] for r in rows]
    print(f"[data] rows={len(rows)} films={len(set(films))} class_counts={dict(Counter(COARSE_CLASSES[i] for i in y_all))}", flush=True)
    u8 = load_cache(data_root, rows)
    x_chw = u8_to_chw(u8)

    t0 = time.time()
    print("[baseline] 计算现有启发式 / 手工权重 MLP / 手工特征 ...", flush=True)
    x12_list, mlp_pred, rule_pred, mlp_aesthetic = [], [], [], []
    for r in rows:
        rgb = prep.load_rgb_u8(data_root / "shot_scale" / r["image_path"])
        res = evaluate_shot_baselines(rgb)
        x12_list.append(res["x12"])
        mlp_pred.append(COARSE_CLASSES.index(res["mlp_coarse"]))
        rule_pred.append(COARSE_CLASSES.index(res["rule_coarse"]))
        mlp_aesthetic.append(int(res["aesthetic_mlp"]))
    x12 = np.stack(x12_list, axis=0).astype(np.float32)
    mlp_pred = np.array(mlp_pred)
    rule_pred = np.array(rule_pred)
    print(f"[baseline] done in {time.time() - t0:.1f}s", flush=True)

    folds = make_stratified_group_folds(rows, n_splits=args.folds, seed=SEED)
    fold_arr = np.array(folds)
    fold_assign_ok = all(len({fold_arr[i] for i in range(len(rows)) if films[i] == f}) == 1 for f in set(films))
    assert fold_assign_ok, "影片分组泄漏"

    oof_probs = np.zeros((len(rows), len(COARSE_CLASSES)), dtype=np.float32)
    hc_probs = np.zeros((len(rows), len(COARSE_CLASSES)), dtype=np.float32)
    fold_reports = []
    n_folds = args.folds if not args.pilot else 1
    for k in range(n_folds):
        tr = np.where(fold_arr != k)[0]
        va = np.where(fold_arr == k)[0]
        t1 = time.time()
        model = train_cnn(
            u8[tr], y_all[tr], epochs=args.epochs, seed=SEED + k, class_weight_mode=args.class_weight, lr=args.lr,
            log_every=0, val_chw=x_chw[va], val_y=y_all[va],
        )
        probs = predict_probs(model, x_chw[va])
        oof_probs[va] = probs
        hc_probs[va] = train_handcrafted_mlp(x12[tr], y_all[tr], x12[va], seed=SEED + k)
        if not args.pilot:
            (artifacts / "models" / "folds").mkdir(parents=True, exist_ok=True)
            torch.save(model.state_dict(), artifacts / "models" / "folds" / f"shot_scale_fold{k}.pt")
            export_onnx(model, artifacts / "models" / "folds" / f"shot_scale_fold{k}_fp32.onnx")
        rep = classification_report(y_all[va].tolist(), probs.argmax(axis=1).tolist(), COARSE_CLASSES)
        rep_fold = {
            "fold": k, "n_train": int(len(tr)), "n_val": int(len(va)),
            "val_films": sorted({films[i] for i in va}),
            "accuracy": rep["accuracy"], "macro_f1": rep["macro_f1"],
            "confusion_matrix": rep["confusion_matrix"],
            "seconds": round(time.time() - t1, 1),
        }
        fold_reports.append(rep_fold)
        print(f"[fold {k}] n_train={len(tr)} n_val={len(va)} acc={rep['accuracy']:.4f} macroF1={rep['macro_f1']:.4f} ({rep_fold['seconds']}s)", flush=True)

    oof_pred = oof_probs.argmax(axis=1)
    evaluated = np.arange(len(rows)) if not args.pilot else np.where(fold_arr == 0)[0]
    cnn_rep = classification_report(y_all[evaluated].tolist(), oof_pred[evaluated].tolist(), COARSE_CLASSES)
    hc_rep = classification_report(y_all[evaluated].tolist(), hc_probs[evaluated].argmax(axis=1).tolist(), COARSE_CLASSES)
    mlp_rep = classification_report(y_all[evaluated].tolist(), mlp_pred[evaluated].tolist(), COARSE_CLASSES)
    rule_rep = classification_report(y_all[evaluated].tolist(), rule_pred[evaluated].tolist(), COARSE_CLASSES)

    # 细类（7 类）上的现有手工权重 MLP 输出分布，便于说明 6 类 MLP 在 3 类任务上的映射
    print(f"\n[CV result] CNN(OOF) acc={cnn_rep['accuracy']} macroF1={cnn_rep['macro_f1']} | handcrafted-MLP acc={hc_rep['accuracy']} macroF1={hc_rep['macro_f1']}")
    print(f"[baseline] existing hand-weight MLP acc={mlp_rep['accuracy']} macroF1={mlp_rep['macro_f1']} | heuristic rule acc={rule_rep['accuracy']} macroF1={rule_rep['macro_f1']}")
    print("[CNN confusion matrix rows=true cols=pred, order WIDE/MEDIUM/CLOSE_UP]:", cnn_rep["confusion_matrix"])

    if args.pilot:
        return 0

    # ---------------- 最终部署模型：全部 859 张、同一配方 ----------------
    print("\n[train] 在全部数据上重训最终模型 ...", flush=True)
    t2 = time.time()
    final_model = train_cnn(
        u8, y_all, epochs=args.epochs, seed=SEED, class_weight_mode=args.class_weight, lr=args.lr, log_every=20,
        val_chw=x_chw, val_y=y_all,
    )
    fit_acc = float((predict_probs(final_model, x_chw).argmax(axis=1) == y_all).mean())
    print(f"[train] final fit acc on all 859 (训练集内，仅作 sanity check，不是泛化指标) = {fit_acc:.4f} in {time.time() - t2:.1f}s", flush=True)

    (artifacts / "models").mkdir(parents=True, exist_ok=True)
    (artifacts / "metrics").mkdir(parents=True, exist_ok=True)
    (artifacts / "calib").mkdir(parents=True, exist_ok=True)
    torch.save(final_model.state_dict(), artifacts / "models" / "shot_scale_final.pt")
    export_onnx(final_model, artifacts / "models" / "shot_scale_fp32.onnx")
    # 量化校准集：全部 859 张训练图中固定种子抽取 300 张（最终模型在全部 859 张上重训）
    calib_idx = np.sort(np.random.default_rng(SEED + 1).choice(len(rows), size=min(300, len(rows)), replace=False))
    np.save(artifacts / "calib" / "shot_calib.npy", x_chw[calib_idx].astype(np.float32))

    fold_accs = [f["accuracy"] for f in fold_reports]
    report = {
        "task": "shot_scale_3class",
        "classes": COARSE_CLASSES,
        "input": {"shape": [1, 3, INPUT_SIZE, INPUT_SIZE], "layout": "NCHW", "scale": "RGB/255", "resize": "bilinear half-pixel center"},
        "protocol": {
            "cv": f"{args.folds}-fold stratified group CV grouped by film",
            "seed": SEED,
            "epochs": args.epochs,
            "class_weight": args.class_weight,
            "lr": args.lr,
            "regularization": "dropout=0.2, weight_decay=1e-4, label_smoothing=0.05, mixup(alpha=0.4, p=0.5), weight EMA(0.995)",
            "train_augmentation": "random crop 40..48→48 + horizontal flip + brightness/contrast jitter",
            "final_model": "refit on all usable human-labeled frames with the same recipe",
            "note": "OOF 指标来自 5 个折模型对各自留出折的预测；部署模型为全量重训，二者不共享权重。",
        },
        "data": json.loads((data_root / "shot_scale" / "source_manifest.json").read_text(encoding="utf-8")),
        "cnn_oof": {**cnn_rep, "accuracy_ci95": bootstrap_ci_accuracy(y_all[evaluated].tolist(), oof_pred[evaluated].tolist()), "fold_accuracy_mean": round(float(np.mean(fold_accs)), 4), "fold_accuracy_std": round(float(np.std(fold_accs)), 4)},
        "baseline_existing_handweight_mlp": mlp_rep,
        "baseline_existing_heuristic_rule": rule_rep,
        "baseline_handcrafted_features_mlp": hc_rep,
        "folds": fold_reports,
        "final_fit_accuracy_on_train": round(fit_acc, 4),
        "param_count": count_parameters(final_model),
        "calibration": {"file": "calib/shot_calib.npy", "count": int(len(calib_idx)), "source": "all usable frames, seed=%d" % (SEED + 1)},
        "fold_checkpoints": [f"models/folds/shot_scale_fold{k}.pt" for k in range(args.folds)],
        "fold_onnx_fp32": [f"models/folds/shot_scale_fold{k}_fp32.onnx" for k in range(args.folds)],
    }
    (artifacts / "metrics" / "shot_scale_train_report.json").write_text(json.dumps(report, ensure_ascii=False, indent=2), encoding="utf-8")
    # OOF 明细（可追溯，逐图）
    with (artifacts / "metrics" / "shot_scale_oof_predictions.csv").open("w", newline="", encoding="utf-8") as f:
        w = csv.writer(f)
        w.writerow(["image_path", "film", "fold", "label_name", "coarse_true", "cnn_pred", "p_wide", "p_medium", "p_closeup",
                    "handcrafted_mlp_pred", "existing_mlp_pred", "heuristic_rule_pred", "mlp_aesthetic_score"])
        for i, r in enumerate(rows):
            w.writerow([
                r["image_path"], r["film"], int(fold_arr[i]), r["label_name"], r["coarse_label"], COARSE_CLASSES[int(oof_pred[i])],
                f"{oof_probs[i, 0]:.5f}", f"{oof_probs[i, 1]:.5f}", f"{oof_probs[i, 2]:.5f}",
                COARSE_CLASSES[int(hc_probs[i].argmax())], COARSE_CLASSES[int(mlp_pred[i])], COARSE_CLASSES[int(rule_pred[i])], mlp_aesthetic[i],
            ])
    print(f"[done] report -> {artifacts / 'metrics' / 'shot_scale_train_report.json'}", flush=True)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
