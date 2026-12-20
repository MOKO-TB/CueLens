"""把官方 MobileCLIP-S0 PyTorch 权重（apple/MobileCLIP-S0 mobileclip_s0.pt）导出为静态形状 ONNX。

必须在一个带 torch/torchvision 的 Python 环境运行（本机实测：conda 环境 `yolo`，Python 3.11 + torch 2.13.0+cu130），
并需要 apple/ml-mobileclip 源码与 timm / open-clip-torch（见 README 的“导出环境”一节）。

用法（本机实测命令）：
  set PYTHONPATH=<temp_deps>;<data_root>/ml-mobileclip
  <torch_env_python> tools/mobileclip/export_onnx.py \
      --checkpoint <data_root>/mobileclip_s0.pt --out-dir <data_root>/exported

产物（均为 batch=1 静态形状，opset 17，与 Xenova/mobileclip_s0 的 fp32 ONNX 数值一致，cosine=1.00000）：
  vision_fp32.onnx : pixel_values [1,3,256,256] float32 → image_embeds [1,512]
  text_fp32.onnx   : input_ids [1,77] int64 → text_embeds [1,512]
"""
from __future__ import annotations

import argparse
import hashlib
import json
import sys
import time
from pathlib import Path

import torch


def sha256_file(path: Path) -> str:
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def main() -> int:
    ap = argparse.ArgumentParser(description="导出官方 MobileCLIP-S0 为静态形状 ONNX")
    ap.add_argument("--checkpoint", required=True, help="mobileclip_s0.pt 路径")
    ap.add_argument("--out-dir", required=True, help="ONNX 输出目录")
    ap.add_argument("--repo-dir", default="", help="apple/ml-mobileclip 源码目录（需已加入 sys.path 或在此指定）")
    ap.add_argument("--image-size", type=int, default=256)
    ap.add_argument("--context-length", type=int, default=77)
    ap.add_argument("--opset", type=int, default=17)
    args = ap.parse_args()

    if args.repo_dir:
        sys.path.insert(0, args.repo_dir)
    out_dir = Path(args.out_dir)
    out_dir.mkdir(parents=True, exist_ok=True)

    import mobileclip  # noqa: PLC0415

    torch.set_num_threads(4)
    t0 = time.time()
    model, _, _ = mobileclip.create_model_and_transforms(
        "mobileclip_s0", pretrained=args.checkpoint, device="cpu"
    )
    model.eval()
    n_img = sum(p.numel() for p in model.image_encoder.parameters())
    n_txt = sum(p.numel() for p in model.text_encoder.parameters())
    print(f"loaded official MobileCLIP-S0: image {n_img / 1e6:.2f}M + text {n_txt / 1e6:.2f}M = {(n_img + n_txt) / 1e6:.2f}M params ({time.time() - t0:.1f}s)")

    class VisionWrap(torch.nn.Module):
        def __init__(self, m: torch.nn.Module) -> None:
            super().__init__()
            self.m = m

        def forward(self, pixel_values: torch.Tensor) -> torch.Tensor:
            return self.m.encode_image(pixel_values)

    class TextWrap(torch.nn.Module):
        def __init__(self, m: torch.nn.Module) -> None:
            super().__init__()
            self.m = m

        def forward(self, input_ids: torch.Tensor) -> torch.Tensor:
            return self.m.encode_text(input_ids)

    specs = [
        ("vision_fp32.onnx", VisionWrap(model).eval(), (torch.zeros(1, 3, args.image_size, args.image_size),), ["pixel_values"], ["image_embeds"]),
        ("text_fp32.onnx", TextWrap(model).eval(), (torch.zeros(1, args.context_length, dtype=torch.long),), ["input_ids"], ["text_embeds"]),
    ]
    report = {"checkpoint": str(Path(args.checkpoint).resolve()), "checkpointSha256": sha256_file(Path(args.checkpoint)), "torch": torch.__version__, "opset": args.opset, "files": {}}
    for fname, mod, dummy, in_names, out_names in specs:
        path = out_dir / fname
        t1 = time.time()
        torch.onnx.export(
            mod, dummy, str(path), input_names=in_names, output_names=out_names,
            opset_version=args.opset, do_constant_folding=True, dynamo=False,
        )
        digest = sha256_file(path)
        report["files"][fname] = {"bytes": path.stat().st_size, "sha256": digest, "inputs": in_names, "outputs": out_names}
        print(f"  ✓ {fname}: {path.stat().st_size} B, {time.time() - t1:.1f}s, sha256={digest[:16]}…")
    (out_dir / "export_manifest.json").write_text(json.dumps(report, ensure_ascii=False, indent=2), encoding="utf-8")
    print(f"export manifest -> {out_dir / 'export_manifest.json'}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
