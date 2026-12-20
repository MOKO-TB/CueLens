"""MobileCLIP-S0 ONNX 量化脚本（onnxruntime.quantization，实测结果见 README 与评测报告）。

两种模式（均在本机实测运行）：
  1) --mode dynamic（推荐）：对文本编码器 / 视觉编码器的 MatMul/Conv 权重做动态 INT8 量化。
     - 文本：加载/内存从 169.8MB 降到 42.8MB；Imagenette-100 零样本 top-1 由 0.990 → 0.970（Xenova 产物），
       桌面 CPU 单条文本 12ms → 51ms（本机 onnxruntime 1.32 CPU 上 INT8 动态量化反而更慢，端侧需以真机为准）。
     - 视觉：`--mode dynamic` 对 MCi0（Conv+SE+Attention+GELU 混合结构）会严重掉点，不建议使用。
  2) --mode static-qdq：静态 QDQ（UINT8 激活 / INT8 逐通道权重，MinMax 校准，需先把 opset 12 升级到 17）。
     - 本机实测：视觉编码器 12.5MB，但零样本 top-1 仅 0.65（cosine 与 fp32 均值 0.36，Conv-only 变体 0.70），
       故**不推荐**；视觉编码器建议保留 fp32（45.5MB，0.990）。

用法示例：
  python tools/mobileclip/quantize_onnx.py --mode dynamic --op-types MatMul Conv \
      --input <data>/exported/text_fp32.onnx --output <data>/exported/text_int8.onnx
  python tools/mobileclip/quantize_onnx.py --mode static-qdq --op-types Conv MatMul \
      --input <data>/vision_model.onnx --output <data>/exported/vision_qdq_int8.onnx --calib-dir <imagenette_dir>
"""
from __future__ import annotations

import argparse
import hashlib
import json
import os
import sys
import time
from pathlib import Path

import numpy as np


def sha256_file(path: Path) -> str:
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def main() -> int:
    ap = argparse.ArgumentParser(description="MobileCLIP-S0 ONNX 量化（onnxruntime.quantization）")
    ap.add_argument("--mode", choices=["dynamic", "static-qdq"], required=True)
    ap.add_argument("--input", required=True)
    ap.add_argument("--output", required=True)
    ap.add_argument("--op-types", nargs="*", default=["MatMul", "Conv"])
    ap.add_argument("--per-channel", action="store_true", default=True)
    ap.add_argument("--calib-dir", default="", help="static-qdq 校准图目录（.bin NCHW float32 ImageNet 归一化，取每类前 3 张）")
    ap.add_argument("--calib-per-class", type=int, default=3)
    args = ap.parse_args()

    import onnx
    from onnxruntime.quantization import (
        CalibrationDataReader, CalibrationMethod, QuantFormat, QuantType, quantize_dynamic, quantize_static,
    )

    src = Path(args.input)
    dst = Path(args.output)
    dst.parent.mkdir(parents=True, exist_ok=True)
    t0 = time.time()

    if args.mode == "dynamic":
        quantize_dynamic(
            model_input=str(src), model_output=str(dst),
            per_channel=args.per_channel, reduce_range=False,
            op_types_to_quantize=args.op_types or None,
        )
        ops = sorted(set(args.op_types))
    else:
        if not args.calib_dir:
            raise SystemExit("static-qdq 需要 --calib-dir")
        # opset 12 的模型不支持带 axis 的 (De)QuantizeLinear，先升级到 17
        model = onnx.load(str(src))
        cur_opset = max(o.version for o in model.opset_import if o.domain in ("", "ai.onnx"))
        if cur_opset < 13:
            from onnx import version_converter
            model = version_converter.convert_version(model, 17)
            tmp = dst.with_suffix(".op17.tmp.onnx")
            onnx.save(model, str(tmp))
            src = tmp
        sys.path.insert(0, str(Path(__file__).resolve().parent))
        import preprocessing as pp  # noqa: PLC0415

        calib_dir = Path(args.calib_dir)
        calib: list[np.ndarray] = []
        for cls_dir in sorted([p for p in calib_dir.iterdir() if p.is_dir()], key=lambda p: int(p.name) if p.name.isdigit() else 999)[:10]:
            bins = sorted(cls_dir.glob("*.bin"))[: args.calib_per_class]
            for b in bins:
                arr = np.frombuffer(b.read_bytes(), dtype="<f4").reshape(3, 224, 224).transpose(1, 2, 0)
                rgb = np.clip((arr * np.array([0.229, 0.224, 0.225], np.float32) + np.array([0.485, 0.456, 0.406], np.float32)) * 255.0, 0, 255).astype(np.uint8)
                calib.append(pp.preprocess_rgb(rgb)[None])

        class Reader(CalibrationDataReader):
            def __init__(self, xs: list[np.ndarray]) -> None:
                self.xs = xs
                self.i = 0

            def get_next(self):
                if self.i >= len(self.xs):
                    return None
                x = self.xs[self.i]
                self.i += 1
                return {"pixel_values": x}

            def rewind(self) -> None:
                self.i = 0

        quantize_static(
            model_input=str(src), model_output=str(dst), calibration_data_reader=Reader(calib),
            quant_format=QuantFormat.QDQ, activation_type=QuantType.QUInt8, weight_type=QuantType.QInt8,
            per_channel=True, calibrate_method=CalibrationMethod.MinMax,
            op_types_to_quantize=args.op_types or None,
        )
        ops = sorted(set(args.op_types))
        if src != Path(args.input) and src.exists():
            src.unlink()

    info = {"mode": args.mode, "input": args.input, "output": str(dst), "opTypes": ops, "sourceBytes": Path(args.input).stat().st_size, "outputBytes": dst.stat().st_size, "outputSha256": sha256_file(dst), "seconds": round(time.time() - t0, 2)}
    print(json.dumps(info, ensure_ascii=False))
    return 0


if __name__ == "__main__":
    sys.exit(main())
