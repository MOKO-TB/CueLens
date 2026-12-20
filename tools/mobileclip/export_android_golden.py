"""导出 Android JVM 单测用的真实 MobileCLIP 黄金数据（不参与 APK 运行）。

黄金数据内容：
  - tokenizer.json（真实 CLIP ByteLevel BPE 分词器，供 Kotlin `MobileClipTokenizer` 单测）
  - 10 张 Imagenette 测试图（原始 RGB 字节，224×224；每类 1 张；另在 artifacts/golden_preview 存 PNG 预览）+ 2 个增强视图（中心裁切 88% + 水平翻转）的
    预处理后 uint8 CHW SHA-256 与真实 onnxruntime 原始嵌入（视觉：Xenova `vision_model.onnx` fp32；
    文本：官方权重导出后动态 INT8 量化的 `text_int8.onnx`）
  - 32 条文本的真实 input_ids 与原始嵌入（10 条英文类别提示 + 10 条中文类别名 + 5 条额外查询 +
    2 条超长截断文本 + 5 条归一化/空白/重音/缩写/emoji 用例）
  - 合成 ARGB 像素测试图的预处理 CHW SHA-256 与抽样值（验证 Kotlin 预处理逐字节对齐 Python 参考实现）
  - 由真实嵌入算出的“相同图片/不同文本排序”测例与打分校准参考

端侧 Kotlin 单测通过“按输入哈希查表返回真实模型输出”的 GoldenRunner 复现完整推理后的检索链路，
从而在未集成端侧 ONNX Runtime 的前提下，仍能用**真实模型输出**验证分词、预处理、归一化、缓存、路由与打分。
"""
from __future__ import annotations

import argparse
import hashlib
import json
import sys
from pathlib import Path

import numpy as np
from PIL import Image

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))

from evaluate_retrieval import CLASSES, CN_PROMPTS, EN_PROMPTS, load_imagenette  # noqa: E402
from preprocessing import (  # noqa: E402
    CONTEXT_LENGTH, EMBED_DIM, encode_text_ids, load_tokenizer, preprocess_rgb,
)

EXTRA_TEXTS = [
    "a photo of a dog",
    "a photo of a fish",
    "a photo of an old building",
    "a photo of a red sports car",
    "a photo of a church at night",
    # 超长文本：验证截断（BOS + 前 75 个内容 token + EOS，第 77 位强制为 EOS）
    "word " * 100,
    "a photo of a church " * 30,
    # 归一化 / 空白 / 大小写 / 重音 / 缩写 / emoji：验证与 Python tokenizers 对齐
    "A Photo of a Church.",
    "  multiple   spaces\tand\nnewlines  ",
    "don't stop 'til you get enough",
    "café naïve résumé",
    "夜晚的霓虹街道 🌃",
]
SYNTHETIC_CASES = [
    {"name": "1x1", "w": 1, "h": 1, "seed": 20261220},
    {"name": "37x23_landscape", "w": 37, "h": 23, "seed": 7},
    {"name": "23x37_portrait", "w": 23, "h": 37, "seed": 99},
    {"name": "64x48", "w": 64, "h": 48, "seed": 123456},
    {"name": "300x120_wide", "w": 300, "h": 120, "seed": 424242},
    {"name": "101x257_tall", "w": 101, "h": 257, "seed": 31337},
]


def lcg_argb(w: int, h: int, seed: int) -> np.ndarray:
    """与 Kotlin 测试相同的确定性 LCG（xorshift32）生成 0xFFRRGGBB 像素。"""
    state = seed & 0xFFFFFFFF
    if state == 0:
        state = 0x9E3779B9
    out = np.zeros(w * h, dtype=np.uint32)
    for i in range(w * h):
        state ^= (state << 13) & 0xFFFFFFFF
        state ^= state >> 17
        state ^= (state << 5) & 0xFFFFFFFF
        state &= 0xFFFFFFFF
        out[i] = 0xFF000000 | (state & 0x00FFFFFF)
    return out


def sha256_hex(b: bytes) -> str:
    return hashlib.sha256(b).hexdigest()


def ids_sha256(ids: np.ndarray) -> str:
    return sha256_hex(np.asarray(ids, dtype="<i4").tobytes())


def chw_u8(chw: np.ndarray) -> np.ndarray:
    return np.clip(np.rint(chw.astype(np.float32) * 255.0), 0, 255).astype(np.uint8)


def augment_rgb(rgb: np.ndarray) -> np.ndarray:
    h, w = rgb.shape[:2]
    ch, cw = int(round(h * 0.88)), int(round(w * 0.88))
    top, left = (h - ch) // 2, (w - cw) // 2
    return np.ascontiguousarray(rgb[top : top + ch, left : left + cw][:, ::-1, :])


def main() -> int:
    ap = argparse.ArgumentParser(description="导出 Android 单测黄金数据（真实 MobileCLIP-S0 ONNX 输出）")
    ap.add_argument("--data-root", required=True)
    ap.add_argument("--images-dir", required=True, help="Imagenette-100 测试目录（0..9 子目录）")
    ap.add_argument("--vision-onnx", required=True, help="推荐视觉 ONNX（fp32，如 Xenova vision_model.onnx）")
    ap.add_argument("--text-onnx", required=True, help="推荐文本 ONNX（如 exported/text_int8.onnx）")
    ap.add_argument("--out-dir", required=True, help="Android 测试资源目录：android/app/src/test/resources/edge_mobileclip")
    ap.add_argument("--preview-dir", default=str(HERE / "artifacts" / "golden_preview"), help="金标准样本 PNG 预览输出目录（不进入 APK/测试资源）")
    ap.add_argument("--threads", type=int, default=4)
    args = ap.parse_args()

    import onnxruntime as ort

    data_root = Path(args.data_root)
    out_dir = Path(args.out_dir)
    preview_dir = Path(args.preview_dir)
    (out_dir / "images").mkdir(parents=True, exist_ok=True)

    so = ort.SessionOptions()
    so.intra_op_num_threads = args.threads
    so.inter_op_num_threads = 1
    vsess = ort.InferenceSession(args.vision_onnx, so, providers=["CPUExecutionProvider"])
    tsess = ort.InferenceSession(args.text_onnx, so, providers=["CPUExecutionProvider"])
    tokenizer = load_tokenizer(data_root / "tokenizer.json")
    # 复制真实分词器（Android 单测读取）
    tok_dst = out_dir / "tokenizer.json"
    tok_dst.write_bytes((data_root / "tokenizer.json").read_bytes())

    rgb_list, _ = load_imagenette(Path(args.images_dir))

    def run_vision(chw: np.ndarray) -> np.ndarray:
        return vsess.run(None, {"pixel_values": np.ascontiguousarray(chw[None], dtype=np.float32)})[0][0].astype(np.float32)

    images = []
    base_entries = {}
    for c in range(10):
        idx = c * 10
        rgb = rgb_list[idx]
        name = f"{c}_{CLASSES[c][0].lower().replace(' ', '_')}"
        # 以原始 RGB 字节保存（224×224×3，测试端无需图像解码库即可精确复现像素；同时另存 PNG 便于人工查看）
        raw_path = out_dir / "images" / f"{name}.rgb"
        raw_path.write_bytes(np.ascontiguousarray(rgb).tobytes())
        preview_dir.mkdir(parents=True, exist_ok=True)
        Image.fromarray(rgb).save(preview_dir / f"{name}.png", format="PNG")
        chw = preprocess_rgb(rgb)
        raw = run_vision(chw)
        entry = {
            "id": name, "classIndex": c, "className": CLASSES[c][0], "file": f"images/{name}.rgb",
            "width": int(rgb.shape[1]), "height": int(rgb.shape[0]),
            "pixelSha256": sha256_hex(np.ascontiguousarray(rgb).tobytes()),
            "preprocessSha256": sha256_hex(chw_u8(chw).tobytes()),
            "rawEmbedding": [round(float(v), 6) for v in raw],
        }
        images.append(entry)
        base_entries[name] = entry
    # 2 个增强视图（中心裁切 88% + 水平翻转）
    for src_name, tag in [("9_parachute", "aug_crop_flip"), ("4_church", "aug_crop_flip")]:
        base_rgb = None
        for c in range(10):
            if f"{c}_{CLASSES[c][0].lower().replace(' ', '_')}" == src_name:
                base_rgb = rgb_list[c * 10]
        assert base_rgb is not None
        aug = augment_rgb(base_rgb)
        chw = preprocess_rgb(aug)
        raw = run_vision(chw)
        images.append({
            "id": f"{src_name}_{tag}", "classIndex": int(src_name.split("_")[0]), "className": None,
            "file": None, "baseId": src_name, "transform": "center_crop_88_hflip",
            "width": int(aug.shape[1]), "height": int(aug.shape[0]),
            "pixelSha256": sha256_hex(np.ascontiguousarray(aug).tobytes()),
            "preprocessSha256": sha256_hex(chw_u8(chw).tobytes()),
            "rawEmbedding": [round(float(v), 6) for v in raw],
        })

    all_texts = EN_PROMPTS + CN_PROMPTS + EXTRA_TEXTS
    texts = []
    text_index = {}
    for i, s in enumerate(all_texts):
        ids = encode_text_ids(tokenizer, s, CONTEXT_LENGTH)
        raw = tsess.run(None, {"input_ids": ids[None, :]})[0][0].astype(np.float32)
        entry = {
            "id": f"t{i}", "text": s, "kind": "en_prompt" if i < 10 else ("cn_prompt" if i < 20 else "extra"),
            "ids": [int(v) for v in ids], "inputIdsSha256": ids_sha256(ids),
            "rawEmbedding": [round(float(v), 6) for v in raw],
        }
        texts.append(entry)
        text_index[s] = entry

    # 预处理合成用例
    preprocess_samples = []
    for case in SYNTHETIC_CASES:
        argb = lcg_argb(case["w"], case["h"], case["seed"])
        px = argb.reshape(case["h"], case["w"])
        rgb = np.ascontiguousarray(np.stack([(px >> 16) & 255, (px >> 8) & 255, px & 255], axis=-1).astype(np.uint8))
        chw = preprocess_rgb(rgb)
        u8 = chw_u8(chw)
        samples = []
        for (y, x) in [(0, 0), (1, 7), (17, 33), (100, 100), (200, 250), (255, 255)]:
            samples.append({"y": y, "x": x, "r": int(u8[0, y, x]), "g": int(u8[1, y, x]), "b": int(u8[2, y, x])})
        preprocess_samples.append({**case, "chwSha256": sha256_hex(u8.tobytes()), "samples": samples})

    # 用真实嵌入计算期望排序（供 Kotlin 断言）
    def nrm(v):
        v = np.asarray(v, dtype=np.float64)
        return (v / np.linalg.norm(v)).astype(np.float32)

    en_texts = texts[:10]
    image_top1 = {}
    correct_count = 0
    for img in images:
        if img.get("file") is None:
            continue
        sims = [float(nrm(img["rawEmbedding"]) @ nrm(t["rawEmbedding"])) for t in en_texts]
        order = sorted(range(10), key=lambda k: -sims[k])
        image_top1[img["id"]] = {"order": order, "top1ClassIndex": order[0], "trueClassIndex": img["classIndex"], "trueCosine": round(sims[img["classIndex"]], 6)}
        correct_count += int(order[0] == img["classIndex"])

    # 相同图片 / 不同文本排序的 4 个代表性测例
    ranking_cases = []
    for img_id, cand_indices in [
        ("9_parachute", [9, 7, 4, 8]),
        ("4_church", [4, 9, 2, 6]),
        ("0_tench", [0, 1, 9, 5]),
        ("5_french_horn", [5, 2, 3, 4]),
    ]:
        img = base_entries[img_id]
        scored = []
        for k in cand_indices:
            cos = float(nrm(img["rawEmbedding"]) @ nrm(en_texts[k]["rawEmbedding"]))
            scored.append({"textIndex": k, "text": EN_PROMPTS[k], "cosine": round(cos, 6)})
        scored_sorted = sorted(scored, key=lambda d: -d["cosine"])
        ranking_cases.append({
            "imageId": img_id, "trueClassIndex": img["classIndex"],
            "candidates": scored_sorted,
            "expectedOrderTextIndices": [d["textIndex"] for d in scored_sorted],
        })

    # 中文类别名查询在 10 张图上的 top-1（如实记录：弱且不稳定）
    cn_top1 = {}
    for t in texts[10:20]:
        sims = [float(nrm(img["rawEmbedding"]) @ nrm(t["rawEmbedding"])) for img in images if img.get("file") is not None]
        cn_top1[t["text"]] = {"top1ImageIndex": int(np.argmax(sims)), "top1ClassName": CLASSES[int(np.argmax(sims))][0], "scores": [round(s, 6) for s in sims]}

    golden = {
        "schema": 1,
        "model": {
            "name": "MobileCLIP-S0",
            "embedDim": EMBED_DIM,
            "contextLength": CONTEXT_LENGTH,
            "visionOnnx": Path(args.vision_onnx).name,
            "visionSha256": sha256_hex(Path(args.vision_onnx).read_bytes()),
            "textOnnx": Path(args.text_onnx).name,
            "textSha256": sha256_hex(Path(args.text_onnx).read_bytes()),
            "tokenizerSha256": sha256_hex(tok_dst.read_bytes()),
            "note": "rawEmbedding 为 onnxruntime 1.32 CPU 对真实 ONNX 模型的原始输出（未归一化），由 Android JVM 单测中的 GoldenModelRunner 按输入哈希原样返回",
        },
        "calibration": {"cosFloor": 0.12, "cosCeil": 0.34, "semanticWeight": 0.85, "note": "桌面 100 张评测：匹配对余弦均值 0.257、p10 0.204；最佳错误类均值 0.148、p90 0.177、最大 0.201；纯语义得分 ≥ 0.28 等价 cos ≥ 0.1925"},
        "images": images,
        "texts": texts,
        "preprocessSamples": preprocess_samples,
        "expected": {
            "baseImageCount": 10, "enTop1Correct": correct_count, "imageTop1": image_top1,
            "rankingCases": ranking_cases, "cnTop1": cn_top1,
        },
    }
    out_json = out_dir / "golden.json"
    out_json.write_text(json.dumps(golden, ensure_ascii=False), encoding="utf-8")
    print(f"golden -> {out_json} ({out_json.stat().st_size} B), images -> {len(images)}, texts -> {len(texts)}, EN top1 correct {correct_count}/10")
    for c in ranking_cases:
        print(" case", c["imageId"], "->", [f"{d['textIndex']}:{d['cosine']:.3f}" for d in c["candidates"]])
    # 预先检查：每个基础图对真实类提示的余弦与最佳干扰提示余弦（用于 Kotlin 阈值断言）
    margins = []
    for img in images:
        if img.get("file") is None:
            continue
        sims = [float(nrm(img["rawEmbedding"]) @ nrm(t["rawEmbedding"])) for t in en_texts]
        true_c = sims[img["classIndex"]]
        wrong = max(v for k, v in enumerate(sims) if k != img["classIndex"])
        margins.append((img["id"], round(true_c, 4), round(wrong, 4)))
    print(" margins (true, best wrong):", margins)
    return 0


if __name__ == "__main__":
    sys.exit(main())

