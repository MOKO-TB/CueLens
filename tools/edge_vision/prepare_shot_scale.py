"""准备景别（shot scale）人工金标数据集 → data/shot_scale/{images,labels.csv,source_manifest.json}。

数据来源（可追溯）：
  - 数据集：szymonrucinski/types-of-film-shots（"What a Shot!"，2,919 张电影画面，8 类景别）
  - 许可证：CC-BY-4.0（数据集卡片声明）
  - 只取 test 分片中 `annotator == "human"` 的 863 张人工标注金标帧（train 分片仅含 AI 伪标签且无图像字节）
  - 4 张 ambiguous 标注在训练/评测时剔除，其余 7 个细类映射为 CueLens 的三类景别：
      CLOSE_UP ← detail / closeUp / mediumCloseUp
      MEDIUM   ← mediumShot / fullShot
      WIDE     ← longShot / extremeLongShot

用法：
  python prepare_shot_scale.py --data-root D:/tmp/cuelens_vision_data
"""
from __future__ import annotations

import argparse
import csv
import hashlib
import io
import json
import sys
from collections import Counter
from pathlib import Path

import pyarrow.parquet as pq
from PIL import Image

DATASET_ID = "szymonrucinski/types-of-film-shots"
DATASET_REVISION = "c8bc68c41c39ab5f4d42c31329900439d752da3a"
PARQUET_NAME = "test-00000-of-00001.parquet"
PARQUET_URL = (
    "https://huggingface.co/datasets/szymonrucinski/types-of-film-shots/resolve/"
    f"{DATASET_REVISION}/data/{PARQUET_NAME}"
)
LICENSE = "CC-BY-4.0"
FINE_LABELS = [
    "ambiguous", "closeUp", "detail", "extremeLongShot", "fullShot", "longShot", "mediumCloseUp", "mediumShot",
]
COARSE_MAP = {
    "detail": "CLOSE_UP", "closeUp": "CLOSE_UP", "mediumCloseUp": "CLOSE_UP",
    "mediumShot": "MEDIUM", "fullShot": "MEDIUM",
    "longShot": "WIDE", "extremeLongShot": "WIDE",
}
COARSE_CLASSES = ["WIDE", "MEDIUM", "CLOSE_UP"]


def sha256_file(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def film_slug(path: str) -> str:
    stem = path.rsplit("/", 1)[-1].rsplit(".", 1)[0]
    return stem.rsplit("-", 1)[0] if "-" in stem else stem


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--data-root", default="D:/tmp/cuelens_vision_data")
    args = ap.parse_args()
    src = Path(args.data_root) / "shots" / PARQUET_NAME
    out_dir = Path(args.data_root) / "shot_scale"
    img_dir = out_dir / "images"
    img_dir.mkdir(parents=True, exist_ok=True)
    if not src.exists():
        print(f"[error] 缺少 {src}；请先下载 {PARQUET_URL}", file=sys.stderr)
        return 2

    table = pq.read_table(src).to_pylist()
    rows = []
    skipped_ambiguous = 0
    for rec in table:
        label_idx = int(rec["label"])
        fine = FINE_LABELS[label_idx]
        if rec.get("annotator") != "human":
            continue
        raw_path = rec["image"]["path"].replace("/", "__")
        data = rec["image"]["bytes"]
        im = Image.open(io.BytesIO(data))
        im.load()
        if im.mode != "RGB":
            im = im.convert("RGB")
        dst = img_dir / (Path(raw_path).stem + ".png")
        im.save(dst, format="PNG")
        coarse = COARSE_MAP.get(fine)
        if coarse is None:
            skipped_ambiguous += 1
            continue
        rows.append(
            {
                "image_path": f"images/{dst.name}",
                "sha256": hashlib.sha256(dst.read_bytes()).hexdigest(),
                "film": film_slug(rec["image"]["path"]),
                "label_idx": label_idx,
                "label_name": fine,
                "coarse_label": coarse,
                "annotator": rec["annotator"],
                "source": rec["source"],
                "orig_width": im.width,
                "orig_height": im.height,
            }
        )
    rows.sort(key=lambda r: r["image_path"])
    csv_path = out_dir / "labels.csv"
    with csv_path.open("w", newline="", encoding="utf-8") as f:
        w = csv.DictWriter(f, fieldnames=list(rows[0].keys()))
        w.writeheader()
        w.writerows(rows)

    manifest = {
        "dataset_id": DATASET_ID,
        "dataset_revision": DATASET_REVISION,
        "source_url": PARQUET_URL,
        "license": LICENSE,
        "attribution": "\"What a Shot!\" by Szymon Ruciński (CC-BY-4.0), film frames from film-grab.com",
        "source_file": PARQUET_NAME,
        "source_file_bytes": src.stat().st_size,
        "source_file_sha256": sha256_file(src),
        "human_rows_total": len(table),
        "ambiguous_excluded": skipped_ambiguous,
        "usable_rows": len(rows),
        "coarse_class_counts": dict(Counter(r["coarse_label"] for r in rows)),
        "fine_class_counts": dict(Counter(r["label_name"] for r in rows)),
        "distinct_films": len({r["film"] for r in rows}),
        "preprocessing_note": "原始 PNG 逐字节保留（仅对非 RGB 图像转 RGB）；训练/评测时统一双线性缩放到 48x48。",
    }
    (out_dir / "source_manifest.json").write_text(json.dumps(manifest, ensure_ascii=False, indent=2), encoding="utf-8")
    print(json.dumps({k: manifest[k] for k in ("usable_rows", "ambiguous_excluded", "coarse_class_counts", "distinct_films")}, ensure_ascii=False))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
