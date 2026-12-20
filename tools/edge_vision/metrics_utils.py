"""评测指标工具（纯 numpy，无 sklearn 依赖）。"""
from __future__ import annotations

from typing import Dict, List, Sequence

import numpy as np


def confusion_matrix(y_true: Sequence[int], y_pred: Sequence[int], num_classes: int) -> List[List[int]]:
    cm = np.zeros((num_classes, num_classes), dtype=np.int64)
    for t, p in zip(y_true, y_pred):
        cm[int(t), int(p)] += 1
    return cm.tolist()


def classification_report(
    y_true: Sequence[int], y_pred: Sequence[int], class_names: Sequence[str]
) -> Dict[str, object]:
    n = len(class_names)
    cm = np.array(confusion_matrix(y_true, y_pred, n), dtype=np.int64)
    total = int(cm.sum())
    per_class = {}
    f1s = []
    for i, name in enumerate(class_names):
        tp = int(cm[i, i])
        fp = int(cm[:, i].sum() - tp)
        fn = int(cm[i, :].sum() - tp)
        prec = tp / (tp + fp) if (tp + fp) > 0 else 0.0
        rec = tp / (tp + fn) if (tp + fn) > 0 else 0.0
        f1 = 2 * prec * rec / (prec + rec) if (prec + rec) > 0 else 0.0
        f1s.append(f1)
        per_class[name] = {
            "support": int(cm[i, :].sum()),
            "precision": round(prec, 4),
            "recall": round(rec, 4),
            "f1": round(f1, 4),
        }
    acc = float(np.trace(cm)) / total if total > 0 else 0.0
    pe = float((cm.sum(axis=0) * cm.sum(axis=1)).sum()) / (total * total) if total > 0 else 0.0
    kappa = (acc - pe) / (1 - pe) if pe < 1 else 0.0
    return {
        "n": total,
        "accuracy": round(acc, 4),
        "macro_f1": round(float(np.mean(f1s)), 4),
        "cohen_kappa": round(kappa, 4),
        "per_class": per_class,
        "confusion_matrix": cm.tolist(),
        "labels": list(class_names),
    }


def regression_metrics(y_true: Sequence[float], y_pred: Sequence[float]) -> Dict[str, float]:
    t = np.asarray(y_true, dtype=np.float64)
    p = np.asarray(y_pred, dtype=np.float64)
    err = p - t
    mae = float(np.mean(np.abs(err)))
    mse = float(np.mean(err ** 2))
    rmse = float(np.sqrt(mse))
    # Pearson
    if np.std(p) > 1e-12 and np.std(t) > 1e-12:
        plcc = float(np.corrcoef(p, t)[0, 1])
    else:
        plcc = 0.0
    # Spearman（平均秩处理并列）
    def _rank(a: np.ndarray) -> np.ndarray:
        order = np.argsort(a, kind="mergesort")
        ranks = np.empty(len(a), dtype=np.float64)
        sa = a[order]
        i = 0
        while i < len(a):
            j = i
            while j + 1 < len(a) and sa[j + 1] == sa[i]:
                j += 1
            ranks[order[i : j + 1]] = (i + j) / 2.0 + 1.0
            i = j + 1
        return ranks

    rt, rp = _rank(t), _rank(p)
    if np.std(rt) > 1e-12 and np.std(rp) > 1e-12:
        srocc = float(np.corrcoef(rt, rp)[0, 1])
    else:
        srocc = 0.0
    return {
        "n": int(len(t)),
        "mae": round(mae, 4),
        "mse": round(mse, 4),
        "rmse": round(rmse, 4),
        "plcc": round(plcc, 4),
        "srocc": round(srocc, 4),
    }


def bootstrap_ci_accuracy(y_true: Sequence[int], y_pred: Sequence[int], n_boot: int = 2000, seed: int = 7) -> List[float]:
    """准确率的 95% bootstrap 置信区间（用于小样本验证集诚实呈现不确定性）。"""
    t = np.asarray(y_true)
    p = np.asarray(y_pred)
    rng = np.random.default_rng(seed)
    n = len(t)
    accs = []
    for _ in range(n_boot):
        idx = rng.integers(0, n, n)
        accs.append(float((t[idx] == p[idx]).mean()))
    lo, hi = np.percentile(accs, [2.5, 97.5])
    return [round(float(lo), 4), round(float(hi), 4)]
