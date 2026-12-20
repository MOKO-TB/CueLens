"""现有端侧 24 维低层视觉特征（EdgeVisualSemanticEngine）的 Python 对照基线。

用途：在完全相同的测试图片与查询上，与 MobileCLIP-S0 做同口径对比，量化“低层颜色/亮度/构图特征 + 关键词原型”
的检索上限（见 evaluate_retrieval.py）。

说明：逐行移植自 `android/.../edge/EdgeVisualSemanticEngine.kt` 的 24 维提取、标签、查询原型与打分公式；
唯一近似是缩放步骤（Android `Bitmap.createScaledBitmap(filter=true)` 用 half-pixel 双线性近似），
因此仅用于桌面评测对比，不参与端侧运行。数值不构成端侧实测数据。
"""
from __future__ import annotations

import colorsys
import math
from typing import List, Tuple

import numpy as np

EMBEDDING_DIM = 24
PROTO_WEIGHT = 0.75
TARGET_W = 64


def _resize_approx(rgb: np.ndarray, out_h: int, out_w: int) -> np.ndarray:
    from preprocessing import bilinear_resize_rgb

    r = bilinear_resize_rgb(rgb, out_h, out_w)
    return np.clip(np.rint(r), 0, 255).astype(np.uint8)


def _l2_normalize_nonneg(v: List[float]) -> List[float]:
    norm = math.sqrt(sum(x * x for x in v))
    norm = max(norm, 1e-6)
    return [max(0.0, x / norm) for x in v]


def extract_24d(rgb: np.ndarray) -> Tuple[np.ndarray, List[str]]:
    """输入 H x W x 3 uint8 RGB，返回 (24 维 L2 向量, 标签列表)。"""
    h, w = rgb.shape[:2]
    target_w = TARGET_W
    target_h = max(36, min(96, (h * target_w) // max(w, 1)))
    px = _resize_approx(rgb, target_h, target_w)
    hue_bins = [0.0] * 6
    dark = bright = high_sat = warm = cool = skin = sky_top = top_px = 0
    food_c = center_px = sparkle = 0
    luma_sum = sat_sum = 0.0
    luma = np.zeros((target_h, target_w), dtype=np.float32)
    for y in range(target_h):
        for x in range(target_w):
            r, g, b = int(px[y, x, 0]), int(px[y, x, 1]), int(px[y, x, 2])
            hh, ss, vv = colorsys.rgb_to_hsv(r / 255.0, g / 255.0, b / 255.0)
            hdeg = hh * 360.0
            lm = (0.299 * r + 0.587 * g + 0.114 * b) / 255.0
            luma[y, x] = lm
            luma_sum += lm
            sat_sum += ss
            if lm < 0.22:
                dark += 1
            if lm > 0.75:
                bright += 1
            if ss > 0.48:
                high_sat += 1
            if lm > 0.88 and ss > 0.35:
                sparkle += 1
            if ss > 0.16 and vv > 0.15:
                hue_bins[min(5, max(0, int(hdeg / 60.0)))] += 1.0
            if r > b + 24 and r > 90:
                warm += 1
            if b > r + 18 and b > 80:
                cool += 1
            cb = 128 - 0.168736 * r - 0.331264 * g + 0.5 * b
            cr = 128 + 0.5 * r - 0.418688 * g - 0.081312 * b
            if r > 75 and 78 <= cb <= 126 and 134 <= cr <= 172:
                skin += 1
            if y < target_h // 3:
                top_px += 1
                if 185 <= hdeg <= 245 and ss > 0.22 and vv > 0.42:
                    sky_top += 1
            if (target_w // 4) <= x <= (target_w * 3 // 4) and (target_h // 4) <= y <= (target_h * 3 // 4):
                center_px += 1
                if (hdeg <= 50 or hdeg >= 335) and ss > 0.30 and vv > 0.35:
                    food_c += 1
    total = float(max(1, target_w * target_h))
    mean_luma = luma_sum / total
    mean_sat = sat_sum / total
    dark_r = dark / total
    bright_r = bright / total
    high_sat_r = high_sat / total
    night = min(1.0, max(0.0, dark_r * 1.4 + (1 - mean_luma) * 0.6))
    warm_cool = min(1.0, max(0.0, (warm - cool) / total + 0.5))
    colorfulness = min(1.0, max(0.0, mean_sat * 0.6 + high_sat_r * 0.4))
    c_grad = b_grad = h_grad = v_grad = thirds = 0.0
    c_cnt = b_cnt = thirds_cnt = 0
    tx1, tx2 = target_w // 3, target_w * 2 // 3
    ty1, ty2 = target_h // 3, target_h * 2 // 3
    for y in range(1, target_h - 1):
        for x in range(1, target_w - 1):
            gx = abs(float(luma[y, x + 1]) - float(luma[y, x - 1]))
            gy = abs(float(luma[y + 1, x]) - float(luma[y - 1, x]))
            g = gx + gy
            h_grad += gx
            v_grad += gy
            if abs(x - tx1) <= 2 or abs(x - tx2) <= 2 or abs(y - ty1) <= 2 or abs(y - ty2) <= 2:
                thirds += g
                thirds_cnt += 1
            if (target_w // 4) <= x <= (target_w * 3 // 4) and (target_h // 4) <= y <= (target_h * 3 // 4):
                c_grad += g
                c_cnt += 1
            else:
                b_grad += g
                b_cnt += 1
    avg_c = c_grad / max(1, c_cnt)
    avg_b = b_grad / max(1, b_cnt)
    cb_ratio = min(1.0, max(0.0, avg_c / max(0.01, avg_b) / 2.2))
    hv = min(1.0, max(0.0, h_grad / max(0.01, v_grad) / 2.0))
    thirds_n = min(1.0, max(0.0, thirds / max(1, thirds_cnt) * 4.5))
    bokeh = min(1.0, max(0.0, (avg_c - avg_b) * 4.0 + 0.3))
    skin_r = min(1.0, max(0.0, skin / total * 3.2))
    sky_r = min(1.0, max(0.0, sky_top / max(1, top_px) * 2.2))
    food_r = min(1.0, max(0.0, food_c / max(1, center_px) * 1.8))
    sparkle_r = min(1.0, max(0.0, sparkle / total * 8.0))
    raw = [
        hue_bins[0] / total * 3, hue_bins[1] / total * 3, hue_bins[2] / total * 3,
        hue_bins[3] / total * 3, hue_bins[4] / total * 3, hue_bins[5] / total * 3,
        dark_r, mean_luma, bright_r, night, high_sat_r, mean_sat, warm_cool, colorfulness,
        cb_ratio, hv, thirds_n, bokeh, skin_r, sky_r, food_r, min(1.0, max(0.0, avg_c * 4.0)), dark_r, sparkle_r,
    ]
    vec = _l2_normalize_nonneg(raw)
    tags: List[str] = []
    if food_r > 0.35 or (hue_bins[0] + hue_bins[1]) / total > 0.25:
        tags.append("暖调美食")
    if dark_r > 0.42 and sparkle_r > 0.16:
        tags.append("夜景霓虹")
    elif dark_r > 0.50:
        tags.append("暗调氛围")
    if sky_r > 0.32:
        tags.append("户外晴空")
    if hue_bins[2] / total > 0.16:
        tags.append("自然绿植")
    if skin_r > 0.22:
        tags.append("人像画面")
    if cb_ratio > 0.58:
        tags.append("微距特写")
    if bright_r > 0.28 and mean_luma > 0.58:
        tags.append("明亮通透")
    if hue_bins[0] / total > 0.14 and hue_bins[1] / total > 0.14 and mean_luma < 0.65:
        tags.append("日落黄昏")
    dedup: List[str] = []
    for t in tags:
        if t not in dedup:
            dedup.append(t)
    tags = dedup[:4] or ["日常记录"]
    return np.asarray(vec, dtype=np.float32), tags


def build_query_prototype_vector(query: str) -> np.ndarray | None:
    q = query.lower()
    v = [0.0] * EMBEDDING_DIM
    hit = False

    def has(*words: str) -> bool:
        return any(w in q for w in words)

    if has("咖啡", "美食", "吃", "探店", "甜品", "奶茶"):
        v[0] = 0.6; v[1] = 0.7; v[12] = 0.7; v[14] = 0.6; v[20] = 0.9; hit = True
    if has("夜", "霓虹", "灯", "酒吧", "晚"):
        v[4] = 0.4; v[5] = 0.6; v[6] = 0.9; v[9] = 0.95; v[22] = 0.8; v[23] = 0.85; hit = True
    if has("日落", "黄昏", "夕阳", "橘"):
        v[0] = 0.7; v[1] = 0.9; v[12] = 0.8; v[19] = 0.4; hit = True
    if has("天", "海", "户外", "街", "旅行"):
        v[3] = 0.5; v[4] = 0.7; v[7] = 0.6; v[8] = 0.6; v[19] = 0.9; hit = True
    if has("树", "草", "公园", "校园", "绿"):
        v[2] = 0.9; v[7] = 0.6; v[11] = 0.6; hit = True
    if has("人", "笑", "朋友", "自拍", "互动"):
        v[14] = 0.5; v[18] = 0.95; hit = True
    if has("特写", "细节", "近景"):
        v[14] = 0.9; v[17] = 0.85; hit = True
    if not hit:
        return None
    return np.asarray(_l2_normalize_nonneg(v), dtype=np.float32)


def cosine_similarity(a: np.ndarray, b: np.ndarray) -> float:
    n = min(len(a), len(b))
    if n == 0:
        return 0.0
    dot = float(np.dot(a[:n], b[:n]))
    na = float(np.dot(a[:n], a[:n]))
    nb = float(np.dot(b[:n], b[:n]))
    denom = math.sqrt(na) * math.sqrt(nb)
    if denom > 1e-6:
        return max(-1.0, min(1.0, dot / denom))
    return 0.0


def score_query_match(query: str, clip: dict) -> float:
    """对照 Kotlin `EdgeVisualSemanticEngine.scoreQueryMatch`（clip: voiceNote/subtitleDraft/visualTags/locationHint/embedding）。"""
    q = query.strip().lower()
    if not q:
        return 1.0
    score = 0.0
    if q in str(clip.get("voiceNote", "")).lower():
        score += 0.90
    if q in str(clip.get("subtitleDraft", "")).lower():
        score += 0.75
    if q in str(clip.get("visualTags", "")).lower():
        score += 0.80
    if q in str(clip.get("locationHint", "")).lower():
        score += 0.55
    vec = clip.get("embedding")
    proto = build_query_prototype_vector(q)
    if vec is not None and len(vec) == EMBEDDING_DIM and proto is not None:
        score += max(0.0, cosine_similarity(np.asarray(vec, dtype=np.float32), proto)) * PROTO_WEIGHT
    return score
