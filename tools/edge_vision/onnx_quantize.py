"""把 FP32 ONNX 静态量化为 INT8 QDQ ONNX（权重 INT8、激活 UInt8，MinMax 校准）。

用法：
  python onnx_quantize.py --model-in artifacts/models/shot_scale_fp32.onnx \
      --model-out artifacts/models/shot_scale_int8.onnx --calib-npy calib/shot_calib.npy
依赖：onnx、onnxruntime（onnxruntime.quantization）。
"""
from __future__ import annotations

import argparse
import json
import sys
from pathlib import Path
from typing import Dict, List

import numpy as np
import onnx
from onnxruntime.quantization import (
    CalibrationDataReader,
    CalibrationMethod,
    QuantFormat,
    QuantType,
    quant_pre_process,
    quantize_static,
)


class NpyCalibrationReader(CalibrationDataReader):
    def __init__(self, calib: np.ndarray, input_name: str, batch_size: int = 8) -> None:
        self._batches: List[np.ndarray] = [
            calib[i : i + batch_size].astype(np.float32) for i in range(0, len(calib), batch_size)
        ]
        self._input_name = input_name
        self._idx = 0

    def get_next(self) -> Dict[str, np.ndarray] | None:
        if self._idx >= len(self._batches):
            return None
        b = self._batches[self._idx]
        self._idx += 1
        return {self._input_name: b}

    def rewind(self) -> None:
        self._idx = 0


def quantize_fp32_to_int8(model_in: Path, model_out: Path, calib: np.ndarray, input_name: str = "input", batch_size: int = 1) -> Dict[str, object]:
    # 说明：导出的 ONNX 为固定 batch=1（端侧最小运行时要求静态形状），故校准逐张送入。
    tmp_pre = model_out.with_suffix(".preprocessed.onnx")
    quant_pre_process(str(model_in), str(tmp_pre))
    reader = NpyCalibrationReader(calib, input_name, batch_size=batch_size)
    quantize_static(
        model_input=str(tmp_pre),
        model_output=str(model_out),
        calibration_data_reader=reader,
        quant_format=QuantFormat.QDQ,
        activation_type=QuantType.QUInt8,
        weight_type=QuantType.QInt8,
        per_channel=True,
        calibrate_method=CalibrationMethod.MinMax,
        op_types_to_quantize=["Conv", "Gemm"],
        extra_options={"ActivationSymmetric": False, "WeightSymmetric": True, "DedicatedQDQPair": False},
    )
    tmp_pre.unlink(missing_ok=True)
    m = onnx.load(str(model_out))
    onnx.checker.check_model(m)
    info = summarize_quantized_model(model_out)
    return info


def summarize_quantized_model(path: Path) -> Dict[str, object]:
    m = onnx.load(str(path))
    ops: Dict[str, int] = {}
    for n in m.graph.node:
        ops[n.op_type] = ops.get(n.op_type, 0) + 1
    init: Dict[str, int] = {}
    for t in m.graph.initializer:
        init[str(t.data_type)] = init.get(str(t.data_type), 0) + 1
    qdq_pairs = sum(1 for n in m.graph.node if n.op_type == "QuantizeLinear")
    return {
        "file": path.name,
        "bytes": path.stat().st_size,
        "op_types": ops,
        "initializer_dtype_counts": init,  # 1=FLOAT 2=UINT8 3=INT8 6=INT32 7=INT64
        "quantize_linear_nodes": qdq_pairs,
        "opset": [{"domain": o.domain, "version": o.version} for o in m.opset_import],
        "ir_version": m.ir_version,
        "producer": f"{m.producer_name} {m.producer_version}".strip(),
        "inputs": [i.name for i in m.graph.input],
        "outputs": [o.name for o in m.graph.output],
        "unsupported_note": "端侧 OnnxMiniRuntime 仅执行受限算子集；加载时会显式校验算子白名单，不支持即回退。",
    }


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--model-in", required=True)
    ap.add_argument("--model-out", required=True)
    ap.add_argument("--calib-npy", required=True)
    ap.add_argument("--input-name", default="input")
    ap.add_argument("--info-json", default="")
    args = ap.parse_args()
    calib = np.load(args.calib_npy).astype(np.float32)
    info = quantize_fp32_to_int8(Path(args.model_in), Path(args.model_out), calib, args.input_name)
    print(json.dumps(info, ensure_ascii=False, indent=2))
    if args.info_json:
        Path(args.info_json).write_text(json.dumps(info, ensure_ascii=False, indent=2), encoding="utf-8")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
