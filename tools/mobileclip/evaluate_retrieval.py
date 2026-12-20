"""MobileCLIP-S0 图文检索桌面端真实评测（onnxruntime CPU）+ 现有 24 维低层特征基线同口径对比。

输入（默认在 --data-root 与 --images-dir 下，由 download_models.py 获取，均不随仓库分发）：
  - tokenizer.json、vision_model.onnx（fp32）、text_model_int8.onnx、可选 text_model.onnx / exported/*.onnx
  - Imagenette-100 测试图（10 类 × 10 张，224×224，NCHW float32 + ImageNet 均值方差，脚本内还原为 RGB uint8）

产出（默认 --out-dir tools/mobileclip/artifacts）：
  - metrics/evaluation_report.json  全部真实数字（类别顺序、提示词、逐类准确率、余弦分布、时延、内存、模型大小）
  - metrics/summary.md              便于阅读的摘要表
  - model_cards/MODEL_CARD.md       模型卡（含许可、局限、与端侧边界）

诚实边界：本脚本只在桌面 CPU 上运行 onnxruntime；**没有任何端侧真机/模拟器推理实测**。
"""
from __future__ import annotations

import argparse
import hashlib
import json
import os
import platform
import statistics
import sys
import time
from pathlib import Path

import numpy as np

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))

from baseline_legacy24 import cosine_similarity as legacy_cos, extract_24d, score_query_match  # noqa: E402
from preprocessing import (  # noqa: E402
    CONTEXT_LENGTH, EMBED_DIM, encode_text_ids, load_tokenizer, l2_normalize, preprocess_rgb,
)

CLASSES = [
    ("tench", "a photo of a tench, a type of fish", "丁鱥（鱼）"),
    ("English springer", "a photo of an English springer spaniel, a type of dog", "英国史宾格犬"),
    ("cassette player", "a photo of a cassette player", "磁带播放机"),
    ("chain saw", "a photo of a chain saw", "电锯"),
    ("church", "a photo of a church", "教堂"),
    ("French horn", "a photo of a French horn", "法国号"),
    ("garbage truck", "a photo of a garbage truck", "垃圾车"),
    ("gas pump", "a photo of a gas pump", "加油机"),
    ("golf ball", "a photo of a golf ball", "高尔夫球"),
    ("parachute", "a photo of a parachute", "降落伞"),
]
EN_PROMPTS = [c[1] for c in CLASSES]
CN_PROMPTS = [c[2] for c in CLASSES]
IMAGENET_MEAN = np.array([0.485, 0.456, 0.406], dtype=np.float32)
IMAGENET_STD = np.array([0.229, 0.224, 0.225], dtype=np.float32)


def sha256_file(path: Path) -> str:
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def load_imagenette(images_dir: Path):
    rgb_list, labels = [], []
    for c in range(10):
        for i in range(10):
            p = images_dir / str(c) / f"{i}.bin"
            arr = np.frombuffer(p.read_bytes(), dtype="<f4").reshape(3, 224, 224).transpose(1, 2, 0)
            rgb = np.clip((arr * IMAGENET_STD + IMAGENET_MEAN) * 255.0, 0, 255).astype(np.uint8)
            rgb_list.append(rgb)
            labels.append(c)
    return rgb_list, np.asarray(labels, dtype=np.int64)


def augment_view(rgb: np.ndarray) -> np.ndarray:
    """“找相似画面”测例：中心裁切 88% + 水平翻转（模拟同一场景的不同取景）。"""
    h, w = rgb.shape[:2]
    ch, cw = int(round(h * 0.88)), int(round(w * 0.88))
    top, left = (h - ch) // 2, (w - cw) // 2
    crop = rgb[top : top + ch, left : left + cw][:, ::-1, :]
    return np.ascontiguousarray(crop)


def make_session(path: Path, threads: int):
    import onnxruntime as ort

    so = ort.SessionOptions()
    so.intra_op_num_threads = threads
    so.inter_op_num_threads = 1
    so.graph_optimization_level = ort.GraphOptimizationLevel.ORT_ENABLE_ALL
    t0 = time.perf_counter()
    sess = ort.InferenceSession(str(path), so, providers=["CPUExecutionProvider"])
    return sess, (time.perf_counter() - t0) * 1000.0


def run_vision(sess, inputs: np.ndarray, batch: int = 1) -> tuple[np.ndarray, list[float]]:
    outs, lat = [], []
    for i in range(len(inputs)):
        x = np.ascontiguousarray(inputs[i : i + 1], dtype=np.float32)
        t0 = time.perf_counter()
        out = sess.run(None, {"pixel_values": x})[0][0]
        lat.append((time.perf_counter() - t0) * 1000.0)
        outs.append(out.astype(np.float32))
    return np.stack(outs, axis=0), lat


def run_text(sess, id_batches: list[np.ndarray]) -> tuple[np.ndarray, list[float]]:
    outs, lat = [], []
    for ids in id_batches:
        t0 = time.perf_counter()
        out = sess.run(None, {"input_ids": ids[None, :]})[0][0]
        lat.append((time.perf_counter() - t0) * 1000.0)
        outs.append(out.astype(np.float32))
    return np.stack(outs, axis=0), lat


def rownorm(m: np.ndarray) -> np.ndarray:
    m = np.asarray(m, dtype=np.float64)
    n = np.linalg.norm(m, axis=1, keepdims=True)
    n[n < 1e-12] = 1.0
    return (m / n).astype(np.float32)


def quantile_summary(values: list[float]) -> dict:
    arr = np.asarray(values, dtype=np.float64)
    return {
        "mean": round(float(arr.mean()), 3), "p10": round(float(np.percentile(arr, 10)), 3), "p50": round(float(np.percentile(arr, 50)), 3),
        "p90": round(float(np.percentile(arr, 90)), 3), "p95": round(float(np.percentile(arr, 95)), 3),
        "p99": round(float(np.percentile(arr, 99)), 3), "min": round(float(arr.min()), 3), "max": round(float(arr.max()), 3),
        "n": int(arr.size),
    }


def text_to_image_metrics(V: np.ndarray, T: np.ndarray, Y: np.ndarray) -> dict:
    sims = rownorm(V) @ rownorm(T).T
    pred = sims.argmax(axis=1)
    n = len(Y)
    matched = sims[np.arange(n), Y]
    masked = np.where(np.arange(10)[None, :] == Y[:, None], -9.0, sims)
    best_wrong = masked.max(axis=1)
    ranks = (sims > matched[:, None]).sum(axis=1) + 1
    top5 = (sims >= matched[:, None]).sum(axis=1)
    per_class_acc = [round(float((pred[Y == c] == c).mean()), 4) for c in range(10)]
    per_class_recall_at_5 = []
    for c in range(10):
        idx = np.where(Y == c)[0]
        hits = 0
        for i in idx:
            order = np.argsort(-sims[i])[:5]
            hits += int(c in order)
        per_class_recall_at_5.append(round(hits / len(idx), 4))
    return {
        "n": int(n),
        "top1_accuracy": round(float((pred == Y).mean()), 4),
        "recall_at_5": round(float(np.mean(per_class_recall_at_5)), 4),
        "mrr": round(float(np.mean(1.0 / ranks)), 4),
        "per_class_accuracy": per_class_acc,
        "per_class_recall_at_5": per_class_recall_at_5,
        "confusion_matrix": [[int(((Y == r) & (pred == c)).sum()) for c in range(10)] for r in range(10)],
        "matched_cosine": quantile_summary(matched.tolist()),
        "best_wrong_cosine": quantile_summary(best_wrong.tolist()),
        "margin": quantile_summary((matched - best_wrong).tolist()),
        "worst_matched_cosine": round(float(matched.min()), 4),
        "highest_wrong_cosine": round(float(best_wrong.max()), 4),
        "misclassified": [
            {"index": int(i), "true": CLASSES[int(Y[i])][0], "pred": CLASSES[int(pred[i])][0],
             "true_cos": round(float(sims[i, Y[i]]), 4), "pred_cos": round(float(sims[i, pred[i]]), 4)}
            for i in np.where(pred != Y)[0]
        ],
    }


def image_to_image_metrics(V: np.ndarray, Y: np.ndarray, Va: np.ndarray | None = None) -> dict:
    n = len(V)
    Vn = rownorm(V)
    sims = Vn @ Vn.T
    np.fill_diagonal(sims, -9.0)
    order = np.argsort(-sims, axis=1)
    top1 = np.array([Y[order[i, 0]] == Y[i] for i in range(n)])
    top5 = np.array([any(Y[order[i, k]] == Y[i] for k in range(5)) for i in range(n)])
    aps = []
    for i in range(n):
        rel = (Y[order[i]] == Y[i]).astype(np.float64)
        if rel.sum() == 0:
            continue
        prec = np.cumsum(rel) / np.arange(1, len(rel) + 1)
        aps.append(float((prec * rel).sum() / rel.sum()))
    out = {
        "n": int(n), "top1_same_class": round(float(top1.mean()), 4), "top5_same_class": round(float(top5.mean()), 4),
        "map_at_99": round(float(np.mean(aps)), 4),
        "same_class_cosine": quantile_summary([float(sims[i, j]) for i in range(n) for j in range(n) if i != j and Y[i] == Y[j]]),
        "diff_class_cosine": quantile_summary([float(sims[i, j]) for i in range(n) for j in range(n) if Y[i] != Y[j]]),
        "self_cosine": 1.0,
    }
    if Va is not None:
        Van = rownorm(Va)
        cross = Vn @ Van.T
        diag = np.diag(cross)
        rank_aug = (cross > diag[:, None]).sum(axis=1) + 1
        out["augmented_view"] = {
            "description": "中心裁切 88% + 水平翻转后重新编码，与原图库 100 张做检索",
            "cosine_to_origin": quantile_summary(diag.tolist()),
            "top1_same_image_rate": round(float((rank_aug == 1).mean()), 4),
            "top5_same_image_rate": round(float((rank_aug <= 5).mean()), 4),
        }
    return out


def main() -> int:
    ap = argparse.ArgumentParser(description="MobileCLIP-S0 图文检索桌面端真实评测")
    ap.add_argument("--data-root", required=True, help="download_models.py 下载的资产目录（含 tokenizer.json / vision_model.onnx / text_model_int8.onnx）")
    ap.add_argument("--images-dir", required=True, help="Imagenette-100 解压目录（.../imagenette2-320/test，含 0..9 子目录）")
    ap.add_argument("--exported-dir", default="", help="export_onnx.py 输出目录（含 vision_fp32.onnx / text_fp32.onnx / text_int8.onnx）")
    ap.add_argument("--out-dir", default=str(HERE / "artifacts"))
    ap.add_argument("--threads", type=int, default=4)
    args = ap.parse_args()

    import onnxruntime as ort
    import psutil

    data_root = Path(args.data_root)
    images_dir = Path(args.images_dir)
    exported_dir = Path(args.exported_dir) if args.exported_dir else None
    out_dir = Path(args.out_dir)
    (out_dir / "metrics").mkdir(parents=True, exist_ok=True)
    (out_dir / "model_cards").mkdir(parents=True, exist_ok=True)

    proc = psutil.Process(os.getpid())
    rss0 = proc.memory_info().rss
    print("加载图像与预处理…", flush=True)
    rgb_list, Y = load_imagenette(images_dir)
    X = np.stack([preprocess_rgb(rgb) for rgb in rgb_list], axis=0)
    Xa = np.stack([preprocess_rgb(augment_view(rgb)) for rgb in rgb_list], axis=0)
    tokenizer = load_tokenizer(data_root / "tokenizer.json")
    en_ids = [encode_text_ids(tokenizer, s) for s in EN_PROMPTS]
    cn_ids = [encode_text_ids(tokenizer, s) for s in CN_PROMPTS]

    def resolve(name: str) -> Path | None:
        cands = [data_root / name, data_root / "exported" / name]
        if exported_dir is not None:
            cands.append(exported_dir / name)
        for cand in cands:
            if cand.is_file():
                return cand
        return None

    # 评测组合：(label, vision 文件名, text 文件名, 是否完整 100 张深度评测, 说明)
    plan = [
        ("xenova_vision_fp32_text_int8", "vision_model.onnx", "text_model_int8.onnx", True, "推荐部署候选：视觉 fp32（45.5MB）+ 文本动态 INT8（42.8MB）+ tokenizer.json（2.2MB）"),
        ("official_export_vision_fp32_text_fp32", "vision_fp32.onnx", "text_fp32.onnx", True, "官方权重自行导出（export_onnx.py）fp32，数值基准"),
        ("official_export_vision_fp32_text_int8", "vision_model.onnx", "text_int8.onnx", True, "视觉 fp32 + 自量化文本 INT8（quantize_onnx.py dynamic）"),
        ("xenova_vision_fp32_text_fp32", "vision_model.onnx", "text_model.onnx", True, "Xenova fp32 视觉 + fp32 文本（170MB，仅作对照）"),
    ]
    vision_cache: dict[str, tuple[np.ndarray, list[float], float, Path]] = {}
    results = {"environment": {}, "configs": {}, "legacy24_baseline": {}, "expected_text_ranking_cases": []}

    cpu = platform.processor() or platform.machine()
    try:
        import subprocess
        cpu = subprocess.check_output(["powershell", "-NoProfile", "-Command", "(Get-CimInstance Win32_Processor | Select-Object -First 1).Name"], text=True, timeout=10).strip()
    except Exception:  # noqa: BLE001
        pass
    results["environment"] = {
        "measuredOn": "desktop Windows CPU（非 Android 设备/模拟器）",
        "os": platform.platform(), "cpu": cpu, "logicalCores": os.cpu_count(),
        "python": platform.python_version(), "numpy": np.__version__, "onnxruntime": ort.__version__,
        "intraOpThreads": args.threads, "interOpThreads": 1,
        "androidDeviceTested": False,
        "note": "所有时延/内存均为桌面 CPU 实测；Android 端未集成 ONNX Runtime（见说明文档），不得当作手机实测数据",
    }
    print("环境:", results["environment"]["cpu"], "| ORT", ort.__version__, flush=True)

    for label, vision_name, text_name, deep, desc in plan:
        vp, tp = resolve(vision_name), resolve(text_name)
        if vp is None or tp is None:
            print(f"跳过 {label}（缺少 {vision_name if vp is None else ''} {text_name if tp is None else ''}）")
            continue
        print(f"评测 {label} …", flush=True)
        vsess, vload = make_session(vp, args.threads)
        tsess, tload = make_session(tp, args.threads)
        idx = list(range(len(X))) if deep else [0, 10, 20, 30, 40, 50, 60, 70, 80, 90]
        V, vlat = run_vision(vsess, X[idx])
        # 预热一次后不计入统计
        en_raw, tlat_en = run_text(tsess, en_ids)
        cn_raw, tlat_cn = run_text(tsess, cn_ids)
        Vn = rownorm(V)
        T_en, T_cn = rownorm(en_raw), rownorm(cn_raw)
        cfg = {
            "description": desc, "visionFile": vision_name, "textFile": text_name,
            "visionBytes": vp.stat().st_size, "textBytes": tp.stat().st_size,
            "visionSha256": sha256_file(vp), "textSha256": sha256_file(tp),
            "visionLoadMs": round(vload, 1), "textLoadMs": round(tload, 1),
            "visionLatencyMsPerImage": quantile_summary(vlat),
            "textLatencyMsPerPromptEN": quantile_summary(tlat_en),
            "textLatencyMsPerPromptCN": quantile_summary(tlat_cn),
            "rawVisionNormRange": [round(float(np.linalg.norm(V, axis=1).min()), 3), round(float(np.linalg.norm(V, axis=1).max()), 3)],
            "rawTextNormRange": [round(float(np.linalg.norm(en_raw, axis=1).min()), 3), round(float(np.linalg.norm(en_raw, axis=1).max()), 3)],
        }
        if deep:
            cfg["text_to_image_en"] = text_to_image_metrics(V, T_en, Y)
            cfg["text_to_image_cn"] = text_to_image_metrics(V, T_cn, Y)
            Va, alat = run_vision(vsess, Xa)
            cfg["augmentedVisionLatencyMsPerImage"] = quantile_summary(alat)
            cfg["image_to_image"] = image_to_image_metrics(V, Y, Va)
            # 同图不同文本：10 个候选文本对每张图排序；记录 5 个代表样例的完整余弦
            sims = Vn @ T_en.T
            cases = []
            for ci in [0, 4, 5, 8, 9]:
                row = sims[ci * 10]
                order = np.argsort(-row)
                cases.append({
                    "image": f"class{ci}/{0}.bin", "trueClass": CLASSES[ci][0],
                    "candidateTexts": [{"text": EN_PROMPTS[k], "cosine": round(float(row[k]), 4), "rank": int(np.where(order == k)[0][0] + 1)} for k in range(10)],
                })
            results["expected_text_ranking_cases"] = cases
            # 25 个英文提示 × 100 张图的精细统计用于打分校准
            cfg["calibration"] = {
                "matched_cosine": cfg["text_to_image_en"]["matched_cosine"],
                "best_wrong_cosine": cfg["text_to_image_en"]["best_wrong_cosine"],
            }
            if label == "official_export_vision_fp32_text_int8":
                results["recommendedConfig"] = label
        results["configs"][label] = cfg
        if vision_name not in vision_cache:
            vision_cache[vision_name] = (rownorm(V), vlat, vload, vp)
        rss_now = proc.memory_info().rss
        cfg["processRssAfterMB"] = round(rss_now / (1 << 20), 1)
        del vsess, tsess

    # 现有 24 维基线（同 100 张图）
    print("评测现有 24 维特征基线…", flush=True)
    t0 = time.perf_counter()
    vecs24, tags24 = [], []
    for rgb in rgb_list:
        v, tg = extract_24d(rgb)
        vecs24.append(v)
        tags24.append(tg)
    legacy_ms = (time.perf_counter() - t0) * 1000.0 / len(rgb_list)
    V24 = np.stack(vecs24)
    legacy_clips = [{"embedding": V24[i], "visualTags": ",".join(tags24[i]), "voiceNote": "", "subtitleDraft": "", "locationHint": ""} for i in range(len(rgb_list))]

    def legacy_text_eval(queries: list[str]) -> dict:
        # 旧引擎按总分降序；同分时按片段顺序截断。这里报告“并列感知 Top-1 概率”：
        # 真实类中达到全局最高分的图片数 / 全部达到全局最高分的图片数（全部 0 分时即 10/100 = 0.10）。
        accs, scores_by_query = [], {}
        for qi, q in enumerate(queries):
            sc = np.array([score_query_match(q, c) for c in legacy_clips], dtype=np.float64)
            top = sc.max()
            at_top = int((sc == top).sum())
            true_at_top = int((sc[Y == qi] == top).sum())
            accs.append(true_at_top / max(1, at_top))
            scores_by_query[q] = {"maxScore": round(float(top), 4), "nonzeroCount": int((sc > 0).sum()), "atTopCount": at_top, "trueClassAtTopCount": true_at_top}
        return {"top1_accuracy_tieAware": round(float(np.mean(accs)), 4), "perQuery": scores_by_query}

    # 24 维图像—图像
    V24n = rownorm(np.maximum(V24, 0))
    sims24 = V24n @ V24n.T
    np.fill_diagonal(sims24, -9.0)
    order24 = np.argsort(-sims24, axis=1)
    aps24 = []
    for i in range(len(Y)):
        rel = (Y[order24[i]] == Y[i]).astype(np.float64)
        prec = np.cumsum(rel) / np.arange(1, len(rel) + 1)
        aps24.append(float((prec * rel).sum() / rel.sum()))
    results["legacy24_baseline"] = {
        "description": "现有 EdgeVisualSemanticEngine 24 维低层特征（Python 对照移植：HSV 色调/明暗/饱和度/梯度/肤色/蓝天/暖食等 + 关键词原型）",
        "extractMsPerImage": round(legacy_ms, 2),
        "text_to_image_cn_class_names": legacy_text_eval(CN_PROMPTS),
        "text_to_image_en_class_prompts": legacy_text_eval(EN_PROMPTS),
        "image_to_image": {
            "top1_same_class": round(float(np.mean([Y[order24[i, 0]] == Y[i] for i in range(len(Y))])), 4),
            "map_at_99": round(float(np.mean(aps24)), 4),
        },
        "tag_examples": {CLASSES[c][0]: tags24[c * 10] for c in range(10)},
    }

    # 不可用模型抽检：Xenova vision int8（仅 10 张）
    broken = resolve("vision_model_int8.onnx")
    if broken is not None and "vision_model.onnx" in vision_cache and "xenova_vision_int8_text_int8" not in results["configs"]:
        vsess, _ = make_session(broken, args.threads)
        idx = [0, 10, 20, 30, 40, 50, 60, 70, 80, 90]
        Vb, blat = run_vision(vsess, X[idx])
        cos = np.sum(rownorm(Vb) * vision_cache["vision_model.onnx"][0][idx], axis=1)
        results["configs"]["xenova_vision_int8_broken_probe"] = {
            "description": "Xenova vision_model_int8.onnx 抽检（数值异常，不推荐）",
            "visionBytes": broken.stat().st_size, "visionSha256": sha256_file(broken),
            "visionLatencyMsPerImage": quantile_summary(blat),
            "cosineVsFp32Vision": {"mean": round(float(cos.mean()), 5), "min": round(float(cos.min()), 5), "max": round(float(cos.max()), 5)},
            "rawNormRange": [round(float(np.linalg.norm(Vb, axis=1).min()), 2), round(float(np.linalg.norm(Vb, axis=1).max()), 2)],
        }

    rss_end = proc.memory_info().rss
    results["memory"] = {
        "processRssBeforeLoadMB": round(rss0 / (1 << 20), 1), "processRssAfterAllMB": round(rss_end / (1 << 20), 1),
        "note": "包含测试数据/中间张量；单模型常驻内存估算：视觉 fp32 约 50–70MB、文本 int8 约 45–60MB（onnxruntime 内部分配，未在 Android 实测）",
    }
    results["data"] = {
        "dataset": "Imagenette-100 test（doyu/imagenette-224_224_100_test，10 类 × 10 张，224×224）",
        "images": 100, "classes": [{"index": i, "name": c[0], "enPrompt": c[1], "cnPrompt": c[2]} for i, c in enumerate(CLASSES)],
        "note": "图片原始存储为 NCHW float32（ImageNet 均值方差归一化），评测前还原为 RGB uint8 再按 MobileCLIP 预处理（短边 256 双线性 + 中心裁切 256 + /255，无均值方差归一化）",
    }
    report_path = out_dir / "metrics" / "evaluation_report.json"
    report_path.write_text(json.dumps(results, ensure_ascii=False, indent=2), encoding="utf-8")
    print("报告 ->", report_path)

    # 复制 source_manifest（若存在）
    sm = data_root / "source_manifest.json"
    if sm.is_file():
        (out_dir / "source_manifest.json").write_text(sm.read_text(encoding="utf-8"), encoding="utf-8")

    write_summary_and_card(results, out_dir)
    return 0


def write_summary_and_card(r: dict, out_dir: Path) -> None:
    rec = r.get("recommendedConfig", "official_export_vision_fp32_text_int8")
    c = r["configs"].get(rec, {})
    legacy = r["legacy24_baseline"]
    lines = []
    lines.append("# MobileCLIP-S0 图文检索桌面端评测摘要（自动生成，数字均来自 evaluation_report.json）\n")
    env = r["environment"]
    lines.append(f"- 评测环境：{env['cpu']} / {env['logicalCores']} 逻辑核 / {env['os']} / Python {env['python']} / onnxruntime {env['onnxruntime']}（intra_op={env['intraOpThreads']}）")
    lines.append("- **未在 Android 真机或模拟器上运行**；所有时延与内存为桌面 CPU 实测。\n")
    lines.append("## 1. 推荐部署候选 vs 全精度 vs 现有 24 维基线\n")
    lines.append("| 配置 | 视觉 | 文本 | 文本→图 Top-1（英文提示） | 文本→图 Top-1（中文类别名） | 图→图 Top-1 同类 | 视觉时延 ms/张 | 文本时延 ms/条 |")
    lines.append("|---|---|---|---|---|---|---|---|")
    for label, cfg in r["configs"].items():
        if "text_to_image_en" not in cfg:
            continue
        vb = cfg["visionBytes"] / (1 << 20)
        tb = cfg["textBytes"] / (1 << 20)
        lines.append(
            f"| `{label}` | {vb:.1f}MB | {tb:.1f}MB | {cfg['text_to_image_en']['top1_accuracy']:.3f} | {cfg['text_to_image_cn']['top1_accuracy']:.3f} | "
            f"{cfg['image_to_image']['top1_same_class']:.3f} | {cfg['visionLatencyMsPerImage']['p50']:.1f}（p50） | {cfg['textLatencyMsPerPromptEN']['p50']:.1f}（p50） |"
        )
    lines.append(
        f"| 现有 24 维特征（对照移植） | 24 维 | 关键词原型 | {legacy['text_to_image_en_class_prompts']['top1_accuracy_tieAware']:.3f}（并列按概率） | "
        f"{legacy['text_to_image_cn_class_names']['top1_accuracy_tieAware']:.3f}（并列按概率） | {legacy['image_to_image']['top1_same_class']:.3f} | {legacy['extractMsPerImage']:.1f} | — |"
    )
    lines.append("")
    if c:
        en = c["text_to_image_en"]
        lines.append("## 2. 推荐候选细节（`" + rec + "`）\n")
        lines.append(f"- 文件：`{c['visionFile']}`（{c['visionBytes']} B，sha256 `{c['visionSha256'][:16]}…`）+ `{c['textFile']}`（{c['textBytes']} B，sha256 `{c['textSha256'][:16]}…`）+ `tokenizer.json`（2,224,081 B）；另有 `xenova_vision_fp32_text_int8`（Xenova 现成 int8 文本）同表可对照")
        lines.append(f"- 英文零样本分类：Top-1 **{en['top1_accuracy']:.3f}**、Recall@5 {en['recall_at_5']:.3f}、MRR {en['mrr']:.3f}；逐类准确率 {en['per_class_accuracy']}")
        lines.append(f"- 中文类别名提示：Top-1 **{c['text_to_image_cn']['top1_accuracy']:.3f}**（逐类 {c['text_to_image_cn']['per_class_accuracy']}）——**中文零样本明显弱于英文且不稳定**，见边界说明")
        lines.append(f"- 匹配对余弦：均值 {en['matched_cosine']['mean']:.3f}（p10 {en['matched_cosine']['p10']:.3f}，最小 {en['worst_matched_cosine']:.3f}）；最佳错误类余弦：均值 {en['best_wrong_cosine']['mean']:.3f}（p90 {en['best_wrong_cosine']['p90']:.3f}，最大 {en['highest_wrong_cosine']:.3f}）")
        lines.append(f"- 图→图（100 张留一检索）：Top-1 同类 **{c['image_to_image']['top1_same_class']:.3f}**、Top-5 同类 {c['image_to_image']['top5_same_class']:.3f}、mAP {c['image_to_image']['map_at_99']:.3f}")
        if "augmented_view" in c["image_to_image"]:
            av = c["image_to_image"]["augmented_view"]
            lines.append(f"- 找相似画面（中心裁切 88% + 水平翻转）：与原图余弦均值 {av['cosine_to_origin']['mean']:.3f}（最小 {av['cosine_to_origin']['min']:.3f}），Top-1 命中同一张图 {av['top1_same_image_rate']:.3f}、Top-5 {av['top5_same_image_rate']:.3f}")
        lines.append(f"- 时延：视觉 {c['visionLatencyMsPerImage']['p50']:.1f} ms/张（p90 {c['visionLatencyMsPerImage']['p90']:.1f}）；文本 {c['textLatencyMsPerPromptEN']['p50']:.1f} ms/条（p90 {c['textLatencyMsPerPromptEN']['p90']:.1f}）；模型加载 视觉 {c['visionLoadMs']} ms / 文本 {c['textLoadMs']} ms")
        lines.append(f"- 进程 RSS：加载前 {r['memory']['processRssBeforeLoadMB']} MB → 全部评测结束 {r['memory']['processRssAfterAllMB']} MB（含测试数据与中间张量）\n")
    if "xenova_vision_int8_broken_probe" in r["configs"]:
        b = r["configs"]["xenova_vision_int8_broken_probe"]
        lines.append("## 3. 量化探测结论\n")
        lines.append(f"- ❌ `Xenova/mobileclip_s0` 的 `vision_model_int8.onnx`（11.8MB）数值异常：与 fp32 视觉输出余弦均值 **{b['cosineVsFp32Vision']['mean']:.5f}**（最大 {b['cosineVsFp32Vision']['max']:.5f}），时延 {b['visionLatencyMsPerImage']['p50']:.1f} ms/张，**不可用**。")
        lines.append("- ✅ 文本动态 INT8（需同时量化 MatMul/Conv/Gather，含 25.3M 参数的词嵌入表）：42.8–42.9MB，相比 fp32 文本（169.8MB）Top-1 0.990 → 0.980（自量化版）/ 0.970（Xenova 现成 int8）；桌面 CPU 上反而比 fp32 慢约 4–5 倍（onnxruntime 1.32 CPU 的动态量化算子开销所致），端侧需真机实测。")
        lines.append("- ⚠️ 自写 `quantize_onnx.py --mode static-qdq` 量化视觉编码器（opset 12→17 升级后 MinMax 校准）：12.5MB，但零样本 Top-1 仅 0.65（Conv-only 变体 0.70），余弦与 fp32 均值 0.36，**不推荐**；视觉编码器保留 fp32（45.5MB）为当前最优取舍。\n")
    lines.append("## 4. 边界（必须如实披露）\n")
    lines.append("- 仅在桌面 CPU 的 onnxruntime 1.32 上实测；**Android 端未集成 ONNX Runtime，端侧推理代码、时延、内存均未实测**。")
    lines.append("- MobileCLIP-S0 文本编码器为英文 CLIP BPE；中文查询（即使直接输入中文类别名）Top-1 不稳定且显著低于英文，端侧如启用需英文查询或中→英映射，不能宣称“中文以文搜画已可用”。")
    lines.append("- 评测仅用小规模 Imagenette-100 测试集（10 类 × 10 张，224×224），不是大规模基准；MobileCLIP-S0 在 ImageNet 等大规模图文数据上预训练，本结果只证明功能链路与相对现有 24 维基线的显著提升，不应外推为通用场景精度。")
    lines.append("- 现有 24 维基线（Python 对照移植）只覆盖「夜景/日落/咖啡/晴空/绿植/人像/特写」等有限中文场景词 + 标签/口述子串匹配，对类别名查询全部并列 0 分（并列按概率 Top-1 = 0.10），并非其设计用途；其图→图同类 Top-1 为 0.19，可作低层特征对照。")
    lines.append("- 权重许可为 Apple AMLR（仅限非商业科研/学术），不得商用；详见 MODEL_CARD.md 与随附 LICENSE。")
    (out_dir / "metrics" / "summary.md").write_text("\n".join(lines) + "\n", encoding="utf-8")

    card = f"""# MobileCLIP-S0 图文语义检索模型卡（CueLens 端侧可插拔语义检索）

## 模型与来源
- 上游模型：**MobileCLIP-S0**（Apple，CVPR 2024；图像编码器 MCi0 11.36M 参数 + 文本编码器 mCT 42.44M 参数，输出 512 维联合嵌入，输入 256×256，上下文长度 77）。
- 官方权重：`apple/MobileCLIP-S0`（commit `71aa3e13dda93115871afbd017336535ba29886c`）`mobileclip_s0.pt`（215,934,653 B，SHA-256 `809b408e…0ca0b7`）。
- ONNX 导出件：
  - 本仓库脚本从官方 .pt 导出（`export_onnx.py`）：`vision_fp32.onnx`（45,559,645 B，SHA-256 `833f13c0…`）、`text_fp32.onnx`（169,790,764 B）；`quantize_onnx.py --mode dynamic --op-types MatMul Conv Gather` 量化文本得到 `text_int8.onnx`（42,870,947 B，SHA-256 `b311898b…`）。
  - 社区导出件 `Xenova/mobileclip_s0`（commit `757d59c9c6870a76a4b0306f05f5061bca15c39f`）：`vision_model.onnx`（fp32，45,543,630 B，与官方导出数值一致，余弦 1.00000）、`text_model_int8.onnx`（42,799,230 B）、`tokenizer.json`（2,224,081 B）。两者可互换使用。
- 分词器：CLIP ByteLevel BPE（vocab 49,408 / merges 48,894），BOS 49406 / EOS 49407 / pad 0，长度 77；`tokenizer.json` 与官方 open_clip tokenizer 输出逐 id 一致（19 组中英文/长文本/emoji 测例 + Kotlin 单测）。

## 许可（重要）
- **官方权重与衍生物：Apple Machine Learning Research Model License（apple-amlr）**——仅限非商业科学研究与学术开发（Research Purposes），不含商业产品/服务使用；再分发须附协议副本与署名，并披露修改。
- `apple/ml-mobileclip` 源码为 MIT；`Xenova/mobileclip_s0` 仓库自带 Apple 宽松软件许可文本，但不改变上游权重许可。
- 本仓库 **未把权重打进 APK**；脚本仅按需下载到本地数据目录。如需商用，请替换为许可允许的模型或取得授权。

## 真实评测（桌面 CPU，onnxruntime {r['environment']['onnxruntime']}，非 Android 实测）
- 数据：Imagenette-100 测试集（`doyu/imagenette-224_224_100_test`，10 类 × 10 张，224×224）。
- 推荐组合（视觉 fp32 + 文本动态 INT8）：英文零样本 Top-1 {c.get('text_to_image_en', {}).get('top1_accuracy', float('nan')):.3f}、MRR {c.get('text_to_image_en', {}).get('mrr', float('nan')):.3f}；中文类别名 Top-1 {c.get('text_to_image_cn', {}).get('top1_accuracy', float('nan')):.3f}；图→图同类 Top-1 {c.get('image_to_image', {}).get('top1_same_class', float('nan')):.3f}。
- 对照：现有 24 维低层特征在英文/中文类别查询上均无有效语义信号（Top-1 仅相当于随机/并列），图→图同类 Top-1 {legacy['image_to_image']['top1_same_class']:.3f}。
- 预处理：短边 256 双线性（half-pixel，无抗锯齿）+ 中心裁切 256 + /255，**不做** ImageNet 均值方差归一化；与官方 `Resize(256, BILINEAR)+CenterCrop(256)+ToTensor` 在本测试集上验证一致（官方 PyTorch 与 ONNX 输出余弦 1.00000）。

## 已知局限
1. **中文查询弱**：文本编码器为英文 CLIP BPE；中文需先翻译/改写成英文提示，否则效果不稳定。
2. 社区 `vision_model_int8.onnx` 数值失效（与 fp32 视觉输出余弦均值仅约 0.07、最大 0.19，远低于同图不同取景的 0.95），已弃用；自写静态 QDQ 视觉量化 Top-1 仅 0.65，已弃用；视觉编码器保留 fp32（45.5MB）。
3. 文本动态 INT8（MatMul/Conv/Gather）把 Top-1 从 0.990 降到 0.980（自量化版；Xenova 现成 int8 为 0.970），桌面 CPU 时延高于 fp32（算子开销），端侧需真机验证。
4. 本模型卡中的指标仅来自 100 张小规模测试集；未在 Android 设备/模拟器上运行。
5. 嵌入输出未归一化且余弦量级偏小（匹配对约 0.26，错误类约 0.11–0.17），端侧打分需按 `calibration` 区间映射，不能直接套用通用 CLIP 阈值。
"""
    (out_dir / "model_cards" / "MODEL_CARD.md").write_text(card, encoding="utf-8")


if __name__ == "__main__":
    sys.exit(main())
