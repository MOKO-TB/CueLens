"""下载两份可追溯的真实标注数据集到本机临时数据目录，并校验字节数与 SHA-256。

用法：
  python fetch_data.py --data-root D:/tmp/cuelens_vision_data [--mirror hf-mirror]

说明：
  - 景别：szymonrucinski/types-of-film-shots@c8bc68c4… 的 test 分片（138,730,644 字节，仅取其中 863 张人工标注金标帧）；
  - 美学：Iceclear/AADB@45ac60de… 的 AADB.zip（2,562,303,457 字节，AADB 官方数据 + warp256 图像）；
  - 两份数据仅落到 --data-root（不进入仓库）；数据许可见 DATA_FORMAT.md 与模型卡。
"""
from __future__ import annotations

import argparse
import hashlib
import sys
import time
import urllib.request
from pathlib import Path

SOURCES = [
    {
        "name": "shot_scale parquet",
        "rel": "shots/test-00000-of-00001.parquet",
        "path": "datasets/szymonrucinski/types-of-film-shots/resolve/c8bc68c41c39ab5f4d42c31329900439d752da3a/data/test-00000-of-00001.parquet",
        "bytes": 138730644,
        "sha256": "90c3c5d1bacf34377819725c6ffe9b3b988a7e6b079a982a4de9f8846c6d39a4",
    },
    {
        "name": "AADB zip",
        "rel": "aadb/AADB.zip",
        "path": "datasets/Iceclear/AADB/resolve/45ac60de914a783545a0d956aadacbb5bfc36990/AADB.zip",
        "bytes": 2562303457,
        "sha256": "d4fbf021d37c96c251d61e478421f23851773100b12728d2238cc9f3c4c78f7f",
    },
]


def sha256_file(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def download(url: str, dst: Path, expected_bytes: int) -> None:
    dst.parent.mkdir(parents=True, exist_ok=True)
    tmp = dst.with_suffix(dst.suffix + ".part")
    req = urllib.request.Request(url, headers={"User-Agent": "CueLens-edge-vision-data-fetch/1.0"})
    t0 = time.time()
    done = 0
    with urllib.request.urlopen(req, timeout=120) as resp, tmp.open("wb") as out:
        total = int(resp.headers.get("Content-Length") or expected_bytes)
        while True:
            chunk = resp.read(1 << 20)
            if not chunk:
                break
            out.write(chunk)
            done += len(chunk)
            if done % (64 << 20) < (1 << 20):
                speed = done / max(time.time() - t0, 1e-6) / (1 << 20)
                print(f"  {dst.name}: {done / (1 << 20):.0f}/{total / (1 << 20):.0f} MB ({speed:.1f} MB/s)", flush=True)
    if done != expected_bytes:
        raise RuntimeError(f"{dst.name} 字节数不符：期望 {expected_bytes}，实际 {done}")
    tmp.replace(dst)


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--data-root", default="D:/tmp/cuelens_vision_data")
    ap.add_argument("--mirror", default="hf-mirror", choices=["hf-mirror", "huggingface"])
    args = ap.parse_args()
    base = "https://hf-mirror.com/" if args.mirror == "hf-mirror" else "https://huggingface.co/"
    root = Path(args.data_root)
    for src in SOURCES:
        dst = root / src["rel"]
        if dst.exists() and dst.stat().st_size == src["bytes"] and sha256_file(dst) == src["sha256"]:
            print(f"[skip] {src['name']} 已存在且校验通过：{dst}", flush=True)
            continue
        print(f"[get ] {src['name']} -> {dst}", flush=True)
        download(base + src["path"], dst, src["bytes"])
        got = sha256_file(dst)
        if got != src["sha256"]:
            print(f"[error] {src['name']} SHA-256 不符：{got}", file=sys.stderr)
            return 2
        print(f"[ok  ] {src['name']} {src['bytes']} 字节，SHA-256 校验通过", flush=True)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
