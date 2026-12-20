"""下载 MobileCLIP-S0 官方权重 / ONNX 导出件 / 分词器 / 小规模评测数据，并按固定 SHA-256 校验。

用法示例（本机实测）：
  python tools/mobileclip/download_models.py --data-root D:/tmp/cuelens_mclip \
      --with-fp32 --with-imagenette

说明与边界：
  - 默认从 hf-mirror.com 下载（huggingface.co 直连超时时可用）；可用 --hf-base 切换回官方域名。
  - 官方权重 `apple/MobileCLIP-S0` 的许可为 Apple Machine Learning Research Model License（仅限非商业科研/学术，
    见随附 LICENSE）；`Xenova/mobileclip_s0` 是社区转换的 ONNX 导出件（字节级来源见 source_manifest.json）。
  - 本脚本只下载到 --data-root（不写入 APK / 仓库），不包含任何虚构数据；所有文件均强制 SHA-256 校验。
"""
from __future__ import annotations

import argparse
import hashlib
import json
import sys
import tempfile
import time
import urllib.request
from pathlib import Path

DEFAULT_HF = "https://hf-mirror.com"

# 固定版本（huggingface 仓库 commit sha）与文件 SHA-256（LFS oid），2026-12 实测。
MODELS = {
    "apple/MobileCLIP-S0": {
        "revision": "71aa3e13dda93115871afbd017336535ba29886c",
        "license": "apple-amlr (Apple Machine Learning Research Model License，仅限非商业科研/学术)",
        "files": {
            "LICENSE": ("apple_LICENSE.txt", 5820, "d8f5d9dfbdb60dc81b8f1720421699e7811070f0b46f6668f90253d5ac8c0b20"),
            "config.json": ("apple_config.json", 421, None),
            "mobileclip_s0.pt": ("mobileclip_s0.pt", 215934653, "809b408eff74f8058843e86a1f92967097d42ba782450e85b8f4867b7f0ca0b7"),
        },
    },
    "Xenova/mobileclip_s0": {
        "revision": "757d59c9c6870a76a4b0306f05f5061bca15c39f",
        "license": "other（仓库内附 Apple 宽松软件许可文本；上游权重仍受 apple-amlr 约束）",
        "files": {
            "LICENSE": ("xenova_LICENSE.txt", 2671, "18e4e6b95d7272051fabdad125ba0467549c181ef20b7fa0eafbac3825471483"),
            "config.json": ("xenova_config.json", 344, "8e33c1f2634a33de3e38715f9809ef86742aacbe31c310c66fc2636755458d56"),
            "preprocessor_config.json": ("preprocessor_config.json", 382, "b031f09fbd69e22a605b6cc7433993249ee893b7fc1b79321f669cd015493dd4"),
            "tokenizer.json": ("tokenizer.json", 2224081, "72ed5c96db5729294468543e4bc75fce14ca63f58e37300290189ba1c1e52b85"),
            "tokenizer_config.json": ("tokenizer_config.json", 763, "a7d9d24f248071b792e4a3b56ab0539c2f40eec8da56d6fd91fb3a50058acebd"),
            "onnx/vision_model.onnx": ("vision_model.onnx", 45543630, "17d3c037b1d488c10c50e09f6009ea5a198caef4e0e8f4ea5617b7cb2d067ac0"),
            "onnx/text_model_int8.onnx": ("text_model_int8.onnx", 42799230, "fc8d87978623385c17a46331ffb9cb5ab7fe8b61c513c094602b85f08edd0a0b"),
            "onnx/text_model.onnx": ("text_model.onnx", 169807789, "f6e9bd5742bfc515889e901634d8a2ff2a57fab8564e4ad3760e800b1a51b77c"),
            "onnx/vision_model_int8.onnx": ("vision_model_int8.onnx", 11846808, "7a1b45f57fb9f3cde9d325759883e9451d7281336caeb9c576ae918e72080f0b"),
            "onnx/vision_model_fp16.onnx": ("vision_model_fp16.onnx", 22876479, "22b1d36ecc6837e8205aee05003440a25e1c1ee0c7e2945dbb9dd597211c59dc"),
        },
    },
}

DATASETS = {
    "doyu/imagenette-224_224_100_test": {
        "revision": "cb10e30e1d614f3c9b3c05a2a8c819c056f33999",
        "license": "未单独声明（Imagenette 源自 fast.ai ImageNette / ImageNet，仅用于本地小规模评测，不随仓库分发）",
        "file": ("imagenette_100_test.tgz", 15184715, "c17554c85042aca68ab203d1bb316998e566f7f32b75455b255492ac1dc37e75"),
        "url": "https://hf-mirror.com/datasets/doyu/imagenette-224_224_100_test/resolve/main/imagenette_244_244_100_test.tgz",
    }
}

# 默认下载集合（不包含 170MB fp32 文本模型 / 215MB 官方 .pt / 已知失效的 vision int8）
DEFAULT_FILES = {
    "apple/MobileCLIP-S0": ["LICENSE", "config.json"],
    "Xenova/mobileclip_s0": [
        "LICENSE", "config.json", "preprocessor_config.json", "tokenizer.json", "tokenizer_config.json",
        "onnx/vision_model.onnx", "onnx/text_model_int8.onnx",
    ],
}
FP32_FILES = {"Xenova/mobileclip_s0": ["onnx/text_model.onnx", "onnx/vision_model_int8.onnx"]}
CHECKPOINT_FILES = {"apple/MobileCLIP-S0": ["mobileclip_s0.pt"]}


def sha256_file(path: Path) -> str:
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def fetch(url: str, dest: Path, expected_sha: str | None, expected_bytes: int | None, retries: int = 2) -> dict:
    if dest.is_file() and dest.stat().st_size > 0:
        digest = sha256_file(dest)
        if (expected_sha is None or digest == expected_sha) and (expected_bytes is None or dest.stat().st_size == expected_bytes):
            return {"path": str(dest), "bytes": dest.stat().st_size, "sha256": digest, "cached": True}
    last_err: Exception | None = None
    for attempt in range(retries + 1):
        try:
            tmp = dest.with_suffix(dest.suffix + ".part")
            t0 = time.time()
            req = urllib.request.Request(url, headers={"User-Agent": "cuelens-mobileclip-fetch/1.0"})
            with urllib.request.urlopen(req, timeout=120) as resp, open(tmp, "wb") as out:
                total = 0
                while True:
                    chunk = resp.read(1 << 20)
                    if not chunk:
                        break
                    out.write(chunk)
                    total += len(chunk)
                    if total % (16 << 20) < (1 << 20):
                        print(f"    {dest.name}: {total / (1 << 20):.1f} MB ...", flush=True)
            digest = sha256_file(tmp)
            size = tmp.stat().st_size
            if expected_bytes is not None and size != expected_bytes:
                raise RuntimeError(f"字节数不符：期望 {expected_bytes}，实际 {size}")
            if expected_sha is not None and digest != expected_sha:
                raise RuntimeError(f"SHA-256 不符：期望 {expected_sha}，实际 {digest}")
            tmp.replace(dest)
            print(f"  ✓ {dest.name}  {size} B  {time.time() - t0:.1f}s  sha256={digest[:16]}…", flush=True)
            return {"path": str(dest), "bytes": size, "sha256": digest, "cached": False}
        except Exception as e:  # noqa: BLE001
            last_err = e
            print(f"  ! {dest.name} 第 {attempt + 1} 次失败：{e}", flush=True)
            time.sleep(1.5)
    raise RuntimeError(f"下载失败 {url}: {last_err}")


def main() -> int:
    ap = argparse.ArgumentParser(description="下载并校验 MobileCLIP-S0 资产（桌面端脚本，不写入 APK）")
    ap.add_argument("--data-root", default="", help="资产保存目录（默认系统临时目录 cuelens_mobileclip_data）")
    ap.add_argument("--hf-base", default=DEFAULT_HF, help="HF 端点（默认 hf-mirror.com；可设为 https://huggingface.co）")
    ap.add_argument("--with-fp32", action="store_true", help="额外下载 fp32 文本模型与（数值失效的）vision int8 以复现对比")
    ap.add_argument("--with-checkpoint", action="store_true", help="额外下载官方 PyTorch 权重 mobileclip_s0.pt（215MB，供 export_onnx.py 使用）")
    ap.add_argument("--with-imagenette", action="store_true", help="额外下载 Imagenette-100 小规模评测集（15MB，100 张 224×224）")
    args = ap.parse_args()

    root = Path(args.data_root) if args.data_root else Path(tempfile.gettempdir()) / "cuelens_mobileclip_data"
    root.mkdir(parents=True, exist_ok=True)

    wanted: dict[str, list[str]] = {k: list(v) for k, v in DEFAULT_FILES.items()}
    if args.with_fp32:
        for k, v in FP32_FILES.items():
            wanted.setdefault(k, [])
            wanted[k] += [f for f in v if f not in wanted[k]]
    if args.with_checkpoint:
        for k, v in CHECKPOINT_FILES.items():
            wanted.setdefault(k, [])
            wanted[k] += [f for f in v if f not in wanted[k]]

    manifest: dict = {"schema": 1, "generatedBy": "tools/mobileclip/download_models.py", "hfBase": args.hf_base, "models": {}, "datasets": {}}
    for repo, files in wanted.items():
        meta = MODELS[repo]
        manifest["models"][repo] = {"revision": meta["revision"], "license": meta["license"], "files": {}}
        for remote in files:
            local, size, sha = meta["files"][remote]
            dest = root / local
            dest.parent.mkdir(parents=True, exist_ok=True)
            url = f"{args.hf_base.rstrip('/')}/{repo}/resolve/{meta['revision']}/{remote}"
            print(f"[{repo}] {remote} -> {local}")
            info = fetch(url, dest, sha, size)
            manifest["models"][repo]["files"][local] = {"remote": remote, "url": url, "bytes": info["bytes"], "sha256": info["sha256"]}

    if args.with_imagenette:
        for ds, meta in DATASETS.items():
            local, size, sha = meta["file"]
            dest = root / local
            print(f"[dataset] {ds} -> {local}")
            info = fetch(meta["url"], dest, sha, size)
            manifest["datasets"][ds] = {"revision": meta["revision"], "license": meta["license"], "url": meta["url"], "file": local, "bytes": info["bytes"], "sha256": info["sha256"]}

    out = root / "source_manifest.json"
    out.write_text(json.dumps(manifest, ensure_ascii=False, indent=2), encoding="utf-8")
    print(f"source manifest -> {out}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
