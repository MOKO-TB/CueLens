"""景别数据集的按影片分组分层 K 折（无 torch 依赖，训练与评测脚本共用）。"""
from __future__ import annotations

from collections import Counter, defaultdict
from typing import Dict, List, Sequence

import numpy as np


def make_stratified_group_folds(rows: Sequence[Dict[str, str]], n_splits: int = 5, seed: int = 42) -> List[int]:
    """同一部影片的全部帧只落在一个折里；按影片大小降序贪心分配到类别计数最均衡的折。"""
    film_counts: Dict[str, Counter] = defaultdict(Counter)
    for r in rows:
        film_counts[r["film"]][r["coarse_label"]] += 1
    films = sorted(film_counts.keys())
    rng = np.random.default_rng(seed)
    films = [films[i] for i in rng.permutation(len(films))]
    films.sort(key=lambda name: -sum(film_counts[name].values()))
    fold_counts = [Counter() for _ in range(n_splits)]
    fold_sizes = [0] * n_splits
    fold_of_film: Dict[str, int] = {}
    for name in films:
        fc = film_counts[name]
        best_fold, best_score = 0, None
        for k in range(n_splits):
            counts = fold_counts[k] + fc
            score = sum(v * v for v in counts.values()) + 0.001 * fold_sizes[k]
            if best_score is None or score < best_score:
                best_score, best_fold = score, k
        fold_of_film[name] = best_fold
        fold_counts[best_fold].update(fc)
        fold_sizes[best_fold] += sum(fc.values())
    return [fold_of_film[r["film"]] for r in rows]
