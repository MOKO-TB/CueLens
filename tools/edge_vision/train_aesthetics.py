"""美学分（0..1 回归）轻量 CNN 训练与 ONNX 导出（AADB 官方划分）。

用法（需在含 torch 的环境运行，并确保 onnx 可导入）：
  python train_aesthetics.py --data-root D:/tmp/cuelens_vision_data --artifacts D:/bisai/tools/edge_vision/artifacts

协议：
  - 训练集：AADB 官方 train（8458 张）；验证集：官方 val 去重后 373 张，仅用于挑选最佳轮次；
  - 测试集：官方修订测试集 imgListTestNewRegression（1000 张），训练阶段完全不接触，由 evaluate.py 一次性评测；
  - 损失：BCEWithLogitsLoss(sigmoid(logit), score)，score ∈ [0,1]；
  - 数据增强（GPU 批量内）：50% 水平翻转、亮度 ±0.03、对比度 0.95..1.05；
  - 轮次选择：验证集 SROCC 最高（并列取 MAE 更低）的一轮；
  - 校准集：从训练集固定种子均匀抽取 400 张，供 onnx_quantize.py 静态 INT8 量化使用。

说明：在仅有 8458 张训练图、48×48 输入与约 1.9 万参数的自研轻量 CNN 条件下，模型仅达到「略优于
现有启发式」的弱相关水平（见 artifacts/metrics/evaluation_report.json 中真实指标）；我们在模型卡与
manifest 中如实披露，不把它宣传为高精度美学模型。
"""
from __future__ import annotations

import argparse
import csv
import json
import sys
import time
from pathlib import Path
from typing import Dict, List, Sequence

import numpy as np
import torch
import torch.nn as nn

sys.path.insert(0, str(Path(__file__).resolve().parent))
import preprocessing as prep  # noqa: E402
from cnn_models import AestheticExport, AestheticNet, INPUT_SIZE, count_parameters  # noqa: E402
from metrics_utils import regression_metrics  # noqa: E402

SEED = 42
DEVICE = torch.device("cuda" if torch.cuda.is_available() else "cpu")


def read_labels(data_root: Path) -> List[Dict[str, str]]:
    with (data_root / "aesthetics" / "labels.csv").open(encoding="utf-8") as f:
        return list(csv.DictReader(f))


def load_cache(data_root: Path, rows: Sequence[Dict[str, str]]) -> np.ndarray:
    cache = data_root / "aesthetics" / f"cache_{INPUT_SIZE}.npy"
    if cache.exists():
        arr = np.load(cache, mmap_mode="r")
        if arr.shape[0] == len(rows):
            return np.asarray(arr)
    arr = np.zeros((len(rows), INPUT_SIZE, INPUT_SIZE, 3), dtype=np.uint8)
    for i, r in enumerate(rows):
        rgb = prep.load_rgb_u8(data_root / "aesthetics" / r["image_path"])
        arr[i] = prep.resize_to_input(rgb, INPUT_SIZE)
    np.save(cache, arr)
    return arr


def export_onnx(model: nn.Module, out_path: Path) -> None:
    import onnx

    wrapper = AestheticExport(model).eval().cpu()
    dummy = torch.randn(1, 3, INPUT_SIZE, INPUT_SIZE)
    out_path.parent.mkdir(parents=True, exist_ok=True)
    torch.onnx.export(
        wrapper, (dummy,), str(out_path), input_names=["input"], output_names=["score01"],
        opset_version=17, dynamo=False, do_constant_folding=True,
    )
    m = onnx.load(str(out_path))
    onnx.checker.check_model(m)
    print(f"[export] {out_path.name} bytes={out_path.stat().st_size} ops={[n.op_type for n in m.graph.node]}", flush=True)


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--data-root", default="D:/tmp/cuelens_vision_data")
    ap.add_argument("--artifacts", default=str(Path(__file__).resolve().parent / "artifacts"))
    ap.add_argument("--epochs", type=int, default=50)
    ap.add_argument("--batch", type=int, default=64)
    ap.add_argument("--lr", type=float, default=3.0e-3)
    ap.add_argument("--weight-decay", type=float, default=1.0e-5)
    ap.add_argument("--dropout", type=float, default=0.1)
    ap.add_argument("--calib-count", type=int, default=400)
    ap.add_argument("--seed", type=int, default=SEED)
    args = ap.parse_args()

    data_root = Path(args.data_root)
    artifacts = Path(args.artifacts)
    rows = read_labels(data_root)
    splits = np.array([r["split"] for r in rows])
    y_all = np.array([float(r["score"]) for r in rows], dtype=np.float32)
    print(f"[data] rows={len(rows)} splits={ {s: int((splits == s).sum()) for s in ('train','val','test')} }", flush=True)
    t0 = time.time()
    u8 = load_cache(data_root, rows)
    x_chw = np.ascontiguousarray(u8.astype(np.float32).transpose(0, 3, 1, 2) / np.float32(255.0))
    print(f"[data] cache ready in {time.time() - t0:.1f}s", flush=True)

    idx_tr = np.where(splits == "train")[0]
    idx_va = np.where(splits == "val")[0]
    x_tr = torch.from_numpy(x_chw[idx_tr]).to(DEVICE)
    y_tr = torch.from_numpy(y_all[idx_tr]).to(DEVICE)
    x_va = torch.from_numpy(x_chw[idx_va]).to(DEVICE)
    y_va = y_all[idx_va]

    torch.manual_seed(args.seed)
    model = AestheticNet(dropout=args.dropout).to(DEVICE)
    opt = torch.optim.AdamW(model.parameters(), lr=args.lr, weight_decay=args.weight_decay)
    sched = torch.optim.lr_scheduler.CosineAnnealingLR(opt, T_max=args.epochs, eta_min=args.lr * 0.02)
    criterion = nn.BCEWithLogitsLoss()

    best = {"val_srocc": -2.0, "val_mae": 1e9, "epoch": -1, "state": None, "val_metrics": None}
    history = []
    n = len(idx_tr)
    for epoch in range(1, args.epochs + 1):
        te = time.time()
        model.train()
        order = torch.randperm(n, device=DEVICE)
        loss_sum = 0.0
        for i in range(0, n, args.batch):
            idx = order[i : i + args.batch]
            xb = x_tr[idx].clone()
            yb = y_tr[idx]
            flip = torch.rand(len(idx), device=DEVICE) < 0.5
            if flip.any():
                xb[flip] = torch.flip(xb[flip], dims=[3])
            contrast = torch.empty(len(idx), 1, 1, 1, device=DEVICE).uniform_(0.95, 1.05)
            brightness = torch.empty(len(idx), 1, 1, 1, device=DEVICE).uniform_(-0.03, 0.03)
            xb = ((xb - 0.5) * contrast + 0.5 + brightness).clamp_(0.0, 1.0)
            opt.zero_grad(set_to_none=True)
            loss = criterion(model(xb).squeeze(1), yb)
            loss.backward()
            opt.step()
            loss_sum += float(loss.detach()) * len(idx)
        sched.step()
        model.eval()
        with torch.no_grad():
            val_pred = torch.sigmoid(model(x_va).squeeze(1)).cpu().numpy()
        vm = regression_metrics(y_va, val_pred)
        history.append({"epoch": epoch, "train_loss": round(loss_sum / n, 5), "val_mae": vm["mae"], "val_srocc": vm["srocc"], "val_plcc": vm["plcc"], "seconds": round(time.time() - te, 1)})
        print(f"[epoch {epoch:2d}/{args.epochs}] loss={loss_sum / n:.4f} val_mae={vm['mae']:.4f} val_srocc={vm['srocc']:.4f} val_plcc={vm['plcc']:.4f} ({history[-1]['seconds']}s)", flush=True)
        better = vm["srocc"] > best["val_srocc"] + 1e-9 or (abs(vm["srocc"] - best["val_srocc"]) <= 1e-9 and vm["mae"] < best["val_mae"])
        if better:
            best = {"val_srocc": vm["srocc"], "val_mae": vm["mae"], "epoch": epoch, "state": {k: v.detach().cpu().clone() for k, v in model.state_dict().items()}, "val_metrics": vm}

    model.load_state_dict(best["state"])
    model.eval()
    print(f"[select] best epoch={best['epoch']} val_mae={best['val_mae']} val_srocc={best['val_srocc']}", flush=True)
    with torch.no_grad():
        fit_pred = torch.sigmoid(model(x_tr).squeeze(1)).cpu().numpy()
    fit_metrics = regression_metrics(y_all[idx_tr], fit_pred)
    print(f"[fit] train(in-sample) mae={fit_metrics['mae']} srocc={fit_metrics['srocc']} (仅 sanity check，非泛化指标)", flush=True)

    (artifacts / "models").mkdir(parents=True, exist_ok=True)
    (artifacts / "metrics").mkdir(parents=True, exist_ok=True)
    (artifacts / "calib").mkdir(parents=True, exist_ok=True)
    torch.save(best["state"], artifacts / "models" / "aesthetics_final.pt")
    export_onnx(model, artifacts / "models" / "aesthetics_fp32.onnx")

    calib_rng = np.random.default_rng(args.seed + 1)
    calib_idx = np.sort(calib_rng.choice(idx_tr, size=min(args.calib_count, len(idx_tr)), replace=False))
    np.save(artifacts / "calib" / "aesthetic_calib.npy", x_chw[calib_idx].astype(np.float32))

    report = {
        "task": "aesthetic_score_regression_0_1",
        "input": {"shape": [1, 3, INPUT_SIZE, INPUT_SIZE], "layout": "NCHW", "scale": "RGB/255", "resize": "bilinear half-pixel center"},
        "protocol": {
            "train_split": "AADB train (8458)",
            "val_split": "AADB val 去除被修订测试集吸收的 127 张后 373 张，仅用于选轮次",
            "test_split": "AADB imgListTestNewRegression_score.txt (1000)，训练阶段未接触，由 evaluate.py 评测",
            "loss": "BCEWithLogitsLoss(sigmoid(logit), score)",
            "epochs": args.epochs, "batch": args.batch, "lr": args.lr, "weight_decay": args.weight_decay,
            "dropout": args.dropout, "seed": args.seed,
            "augmentation": "GPU 批量内：50% 水平翻转 + 亮度 ±0.03 + 对比度 0.95..1.05（无随机裁切）",
            "selection": "验证集 SROCC 最高（并列取 MAE 更低）",
            "selected_epoch": best["epoch"],
            "selected_val_metrics": best["val_metrics"],
            "test_metrics": "见 artifacts/metrics/evaluation_report.json（FP32 与 INT8 分别评测）",
        },
        "data": json.loads((data_root / "aesthetics" / "source_manifest.json").read_text(encoding="utf-8")),
        "train_in_sample": fit_metrics,
        "history": history,
        "param_count": count_parameters(model),
        "calibration": {"file": "calib/aesthetic_calib.npy", "count": int(len(calib_idx)), "source": "train split, seed=%d" % (args.seed + 1)},
    }
    (artifacts / "metrics" / "aesthetics_train_report.json").write_text(json.dumps(report, ensure_ascii=False, indent=2), encoding="utf-8")
    print(f"[done] report -> {artifacts / 'metrics' / 'aesthetics_train_report.json'}", flush=True)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
