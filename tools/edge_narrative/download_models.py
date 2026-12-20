# -*- coding: utf-8 -*-
"""下载并校验端侧叙事小模型（Qwen2.5-0.5B/1.5B-Instruct GGUF Q4_K_M，Apache-2.0）。

用法：
  python tools/edge_narrative/download_models.py --out-dir <临时目录>\\probe\\models [--models 0.5b,1.5b]

说明：
- 仅用于桌面端可行性实测与复现，不属于 APK 构建流程；
- 优先从 ModelScope 官方仓库下载（实测约 6–10MB/s），失败时回退 hf-mirror / huggingface.co；
- 下载后校验字节数与 SHA-256（与上游 ETag 对拍一致），并保存上游 LICENSE（Apache-2.0）。
"""
from __future__ import annotations

import argparse
import hashlib
import sys
import time
import urllib.request
from pathlib import Path

MODELS = {
    "0.5b": {
        "file": "qwen2.5-0.5b-instruct-q4_k_m.gguf",
        "bytes": 491_400_032,
        "sha256": "74a4da8c9fdbcd15bd1f6d01d621410d31c6fc00986f5eb687824e7b93d7a9db",
        "urls": [
            "https://modelscope.cn/models/Qwen/Qwen2.5-0.5B-Instruct-GGUF/resolve/master/qwen2.5-0.5b-instruct-q4_k_m.gguf",
            "https://hf-mirror.com/Qwen/Qwen2.5-0.5B-Instruct-GGUF/resolve/main/qwen2.5-0.5b-instruct-q4_k_m.gguf",
            "https://huggingface.co/Qwen/Qwen2.5-0.5B-Instruct-GGUF/resolve/main/qwen2.5-0.5b-instruct-q4_k_m.gguf",
        ],
        "license_urls": [
            "https://modelscope.cn/models/Qwen/Qwen2.5-0.5B-Instruct-GGUF/resolve/master/LICENSE",
            "https://hf-mirror.com/Qwen/Qwen2.5-0.5B-Instruct-GGUF/resolve/main/LICENSE",
        ],
        "license_file": "LICENSE_Qwen2.5-0.5B-Instruct-GGUF.txt",
    },
    "1.5b": {
        "file": "qwen2.5-1.5b-instruct-q4_k_m.gguf",
        "bytes": 1_117_320_736,
        "sha256": "6a1a2eb6d15622bf3c96857206351ba97e1af16c30d7a74ee38970e434e9407e",
        "urls": [
            "https://modelscope.cn/models/Qwen/Qwen2.5-1.5B-Instruct-GGUF/resolve/master/qwen2.5-1.5b-instruct-q4_k_m.gguf",
            "https://hf-mirror.com/Qwen/Qwen2.5-1.5B-Instruct-GGUF/resolve/main/qwen2.5-1.5b-instruct-q4_k_m.gguf",
            "https://huggingface.co/Qwen/Qwen2.5-1.5B-Instruct-GGUF/resolve/main/qwen2.5-1.5b-instruct-q4_k_m.gguf",
        ],
        "license_urls": [
            "https://modelscope.cn/models/Qwen/Qwen2.5-1.5B-Instruct-GGUF/resolve/master/LICENSE",
            "https://hf-mirror.com/Qwen/Qwen2.5-1.5B-Instruct-GGUF/resolve/main/LICENSE",
        ],
        "license_file": "LICENSE_Qwen2.5-1.5B-Instruct-GGUF.txt",
    },
}


def sha256_of(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as f:
        while True:
            chunk = f.read(4 * 1024 * 1024)
            if not chunk:
                break
            h.update(chunk)
    return h.hexdigest()


def fetch(url: str, dest: Path, retries: int = 2) -> None:
    part = dest.with_suffix(dest.suffix + ".part")
    for attempt in range(retries + 1):
        try:
            req = urllib.request.Request(url, headers={"User-Agent": "CueLens-EdgeNarrative/1.0"})
            with urllib.request.urlopen(req, timeout=60) as resp, part.open("wb") as out:
                total = int(resp.headers.get("Content-Length") or 0)
                done = 0
                t0 = time.time()
                while True:
                    chunk = resp.read(1024 * 1024)
                    if not chunk:
                        break
                    out.write(chunk)
                    done += len(chunk)
                    if total and done % (32 * 1024 * 1024) < 1024 * 1024:
                        speed = done / 1048576.0 / max(time.time() - t0, 1e-3)
                        print(f"    {done / 1048576:.0f}/{total / 1048576:.0f} MiB ({speed:.1f} MiB/s)", flush=True)
            part.replace(dest)
            return
        except Exception as e:  # noqa: BLE001
            print(f"    attempt {attempt + 1} failed: {e}", flush=True)
            if part.exists():
                part.unlink()
    raise RuntimeError(f"download failed: {url}")


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--out-dir", required=True)
    ap.add_argument("--models", default="0.5b,1.5b")
    args = ap.parse_args()
    out = Path(args.out_dir)
    out.mkdir(parents=True, exist_ok=True)
    ok = True
    for key in [k.strip() for k in args.models.split(",") if k.strip()]:
        spec = MODELS[key]
        dest = out / spec["file"]
        print(f"[{key}] {spec['file']} ({spec['bytes'] / 1048576:.1f} MiB)")
        if dest.exists() and dest.stat().st_size == spec["bytes"] and sha256_of(dest) == spec["sha256"]:
            print("    already downloaded and sha256 verified")
        else:
            if dest.exists():
                dest.unlink()
            last_err = None
            for url in spec["urls"]:
                try:
                    print(f"    downloading from {url.split('/')[2]} ...", flush=True)
                    fetch(url, dest)
                    break
                except Exception as e:  # noqa: BLE001
                    last_err = e
            if not dest.exists():
                print(f"    FAILED: {last_err}")
                ok = False
                continue
            actual = sha256_of(dest)
            if dest.stat().st_size != spec["bytes"] or actual != spec["sha256"]:
                print(f"    VERIFY FAILED size={dest.stat().st_size} sha256={actual}")
                ok = False
                continue
            print(f"    sha256 verified: {actual}")
        lic = out / spec["license_file"]
        if not lic.exists():
            for url in spec["license_urls"]:
                try:
                    fetch(url, lic)
                    break
                except Exception:  # noqa: BLE001
                    continue
    return 0 if ok else 1


if __name__ == "__main__":
    raise SystemExit(main())
