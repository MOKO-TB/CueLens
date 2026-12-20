"""准备美学（aesthetic score）数据集 → data/aesthetics/{images,labels.csv,source_manifest.json}。

数据来源（可追溯）：
  - 数据集：AADB — "Photo Aesthetics Ranking Network with Attributes and Content Adaptation" (Kong et al., ECCV 2016)
  - 获取渠道：Hugging Face 镜像 `Iceclear/AADB`（revision 45ac60de914a783545a0d956aadacbb5bfc36990，卡片声明 license: apache-2.0）
  - 上游声明（https://github.com/aimerykong/deepImageAestheticsAnalysis）：图像来自 Flickr 的 Creative Commons 图片，
    “the dataset is for research purpose only”，并提示存在专利 US20170294010A1 不鼓励商业使用。
    → 本模型据此标注为「仅限研究 / 非商业用途」，详见模型卡；如需商用请替换为自有授权数据重训或使用现有启发式。
  - 图像：官方 `datasetImages_warp256`（256x256，9,958 张）
  - 标签：官方 `imgList{Set}Regression_score.txt`；人工标注的美学均分（0..1）。
    train = imgListTrainRegression_score.txt (8458)
    test  = imgListTestNewRegression_score.txt (1000，官方修订测试集)
    val   = imgListValidationRegression_score.txt 中不在 test 的 373 张（官方 val 有 127 张被修订测试集吸收）
  另附 11 个属性维度的官方标注（attr_* 列），本次仅使用 score 训练，保留供后续多任务研究。

用法：
  python prepare_aesthetics.py --data-root D:/tmp/cuelens_vision_data
"""
from __future__ import annotations

import argparse
import csv
import hashlib
import io
import json
import sys
import zipfile
from collections import Counter
from pathlib import Path

import numpy as np
from PIL import Image

DATASET_ID = "Iceclear/AADB"
DATASET_REVISION = "45ac60de914a783545a0d956aadacbb5bfc36990"
UPSTREAM_REPO = "https://github.com/aimerykong/deepImageAestheticsAnalysis"
HF_URL = f"https://huggingface.co/datasets/Iceclear/AADB/resolve/{DATASET_REVISION}/AADB.zip"
MIRROR_LICENSE = "apache-2.0 (HF 镜像卡片声明)"
UPSTREAM_TERMS = "Flickr Creative Commons images; dataset for research purpose only; patent US20170294010A1 discourages commercial use"
ATTRS = [
    ("Content", "Content"), ("Object", "Object"), ("Light", "Light"), ("ColorHarmony", "ColorHarmony"),
    ("VividColor", "VividColor"), ("RuleOfThirds", "RuleOfThirds"), ("BalancingElements", "BalacingElements"),
    ("Repetition", "Repetition"), ("Symmetry", "Symmetry"), ("DoF", "DoF"), ("MotionBlur", "MotionBlur"),
]


def sha256_file(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def read_pairs(z: zipfile.ZipFile, name: str) -> dict:
    out = {}
    raw = z.read("AADB/imgListFiles_label/" + name).decode("utf-8", "replace")
    for line in raw.splitlines():
        parts = line.split()
        if len(parts) >= 2:
            out[parts[0]] = float(parts[1])
    return out


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--data-root", default="D:/tmp/cuelens_vision_data")
    args = ap.parse_args()
    data_root = Path(args.data_root)
    zip_path = data_root / "aadb" / "AADB.zip"
    out_dir = data_root / "aesthetics"
    img_dir = out_dir / "images"
    img_dir.mkdir(parents=True, exist_ok=True)
    if not zip_path.exists():
        print(f"[error] 缺少 {zip_path}；请从 {HF_URL} 下载", file=sys.stderr)
        return 2
    if not (img_dir / ".extracted").exists():
        with zipfile.ZipFile(zip_path) as z:
            members = [m for m in z.infolist() if m.filename.startswith("AADB/datasetImages_warp256/") and not m.filename.endswith("/")]
            for m in members:
                name = m.filename.rsplit("/", 1)[-1]
                dst = img_dir / name
                if not dst.exists():
                    dst.write_bytes(z.read(m.filename))
        (img_dir / ".extracted").write_text(str(len(members)), encoding="utf-8")
        print(f"[extract] {len(members)} images -> {img_dir}", flush=True)

    with zipfile.ZipFile(zip_path) as z:
        score_train = read_pairs(z, "imgListTrainRegression_score.txt")
        score_val = read_pairs(z, "imgListValidationRegression_score.txt")
        score_test_old = read_pairs(z, "imgListTestRegression_score.txt")
        score_test_new = read_pairs(z, "imgListTestNewRegression_score.txt")
        attr_maps = {name: {} for name, _ in ATTRS}
        for set_name in ("Train", "Validation", "Test", "TestNew"):
            for name, fname in ATTRS:
                key = f"imgList{set_name}Regression_{fname}.txt"
                try:
                    attr_maps[name].update(read_pairs(z, key))
                except KeyError:
                    pass

    rows = []
    # 划分顺序：test(官方修订测试集) > train > val
    split_of = {}
    for fn in score_test_new:
        split_of[fn] = "test"
    for fn in score_train:
        split_of[fn] = "train"
    for fn in score_val:
        if fn not in split_of:
            split_of[fn] = "val"
    scores = {}
    scores.update(score_val)
    scores.update(score_train)
    scores.update(score_test_new)

    for fn, split in sorted(split_of.items(), key=lambda kv: (kv[1], kv[0])):
        p = img_dir / fn
        if not p.exists():
            print(f"[error] 缺图 {fn}", file=sys.stderr)
            return 3
        with Image.open(p) as im:
            w, h = im.size
            if im.mode != "RGB":
                im.convert("RGB").save(p, format="JPEG", quality=95)
        row = {
            "image_path": f"images/{fn}",
            "sha256": hashlib.sha256(p.read_bytes()).hexdigest(),
            "aadb_id": fn.rsplit(".", 1)[0],
            "split": split,
            "score": f"{scores[fn]:.4f}",
            "orig_width": w,
            "orig_height": h,
        }
        for name, _ in ATTRS:
            v = attr_maps[name].get(fn)
            row[f"attr_{name}"] = "" if v is None else f"{v:.4f}"
        rows.append(row)

    csv_path = out_dir / "labels.csv"
    with csv_path.open("w", newline="", encoding="utf-8") as f:
        w = csv.DictWriter(f, fieldnames=list(rows[0].keys()))
        w.writeheader()
        w.writerows(rows)

    counts = Counter(r["split"] for r in rows)
    stats = {}
    for split in ("train", "val", "test"):
        vals = np.array([float(r["score"]) for r in rows if r["split"] == split])
        stats[split] = {
            "n": int(len(vals)), "mean": round(float(vals.mean()), 4), "std": round(float(vals.std()), 4),
            "min": round(float(vals.min()), 4), "max": round(float(vals.max()), 4),
        }
    manifest = {
        "dataset_id": DATASET_ID,
        "dataset_revision": DATASET_REVISION,
        "source_url": HF_URL,
        "upstream_repo": UPSTREAM_REPO,
        "mirror_declared_license": MIRROR_LICENSE,
        "upstream_terms": UPSTREAM_TERMS,
        "usage_restriction": "research / non-commercial only",
        "source_file": "AADB.zip",
        "source_file_bytes": zip_path.stat().st_size,
        "source_file_sha256": sha256_file(zip_path),
        "score_label_source": {
            "train": "imgListTrainRegression_score.txt",
            "val": "imgListValidationRegression_score.txt（剔除被修订测试集吸收的 127 张）",
            "test": "imgListTestNewRegression_score.txt（官方修订测试集 1000 张）",
        },
        "split_counts": dict(counts),
        "score_stats": stats,
        "attribute_columns_note": "11 个官方属性标注以 attr_* 列保留，本次未用于训练。",
    }
    (out_dir / "source_manifest.json").write_text(json.dumps(manifest, ensure_ascii=False, indent=2), encoding="utf-8")
    print(json.dumps({"split_counts": dict(counts), "score_stats": stats}, ensure_ascii=False))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
