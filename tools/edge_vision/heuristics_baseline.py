"""现有端侧启发式与手工权重 MLP 的 Python 精确移植（仅用于评测对照，不参与端侧运行）。

移植来源（Kotlin）：
  - `edge/EdgeFrameAnalyzer.kt` `extractMetricsFromLuma` 的 32x24 亮度网格特征；
  - `edge/Int8EdgeShotNet.kt`  `classifyShot6` / `computeAestheticScore`（手工权重 INT8 MLP）；
  - `edge/EdgeVisualSemanticEngine.kt` `extractVisualProfileFromBitmap`（24 维语义特征与启发式美学分）。
端侧单帧评测没有上一帧，故 `motionFlowNorm = 0`（与离线抽帧/缩略图路径一致）。
"""
from __future__ import annotations

import math
from typing import Dict, Tuple

import numpy as np

from preprocessing import bilinear_resize_rgb, luma_grid_from_rgb

# ---------------------------------------------------------------------------
# Int8EdgeShotNet 权重（与 Kotlin 源码逐字节一致）
# ---------------------------------------------------------------------------
SCALE_W1 = 0.024
SCALE_B1 = 0.02
SCALE_W2 = 0.028
SCALE_B2 = 0.02

W1V2 = [
    [-10, -8, 12, 14, 68, -50, 96, 40, 22, -16, 4, 24],
    [6, -12, 8, 18, 60, -45, 90, 34, 18, -12, 0, 20],
    [14, -20, 74, 46, 12, 82, -84, -14, 16, -18, 32, 12],
    [18, -18, 66, 38, 10, 78, -76, -10, 14, -14, 28, 14],
    [24, -14, 22, 18, 44, 42, -12, -6, 34, -10, 10, 18],
    [28, -12, 18, 14, 40, 38, -10, 8, 30, -8, 8, 16],
    [8, -10, 14, 10, 16, 22, -8, 0, -10, 112, 12, -8],
    [6, -12, 12, 12, 14, 20, -6, 0, -8, 104, 10, -6],
    [20, -10, 18, 16, 32, -8, -32, 36, 76, 46, -16, 26],
    [16, -14, 20, 18, 28, -6, -28, 32, 72, 18, -12, 22],
    [-32, 86, -20, -12, 0, 0, 0, 0, -8, 0, 0, -18],
    [22, -40, 24, 20, 20, 18, 14, 10, 26, -6, 4, 22],
]
B1V2 = [-44, -40, -30, -28, -12, -10, -36, -34, -36, -38, -26, -8]
W2V2 = [
    [-64, -56, 94, 88, -14, -10, -22, -18, -18, -14, -20, 14],
    [-32, -28, -20, -18, 78, 74, -16, -14, -10, -8, -12, 24],
    [112, 108, -54, -48, -16, -14, -18, -14, -26, -24, -16, 16],
    [-12, -10, -12, -10, 24, 20, 12, 10, 82, 54, -12, 18],
    [-20, -18, -10, -8, -12, -10, 104, 96, -14, -12, -18, -10],
    [10, 8, -24, -20, 28, 22, -24, -22, 62, 74, -16, 20],
]
B2V2 = [-6, 10, -2, -14, -16, -16]
SHOT6_IDX_TO_NAME = ["WIDE", "MEDIUM", "CLOSE_UP", "INTERACTION", "TRANSITION", "TALKING"]
SHOT6_IDX_TO_COARSE = ["WIDE", "MEDIUM", "CLOSE_UP", "MEDIUM", "MEDIUM", "MEDIUM"]

FEATURE_NAMES_V2 = [
    "meanLumaNorm", "clippedRatio", "meanLapNorm", "lapStdNorm", "centerGradNorm",
    "borderGradNorm", "centerBorderRatioNorm", "centerEdgeDiffNorm", "thirdsEnergyNorm",
    "motionFlowNorm", "horizVertRatioNorm", "contrastSpanNorm",
]


def _clamp(v: float, lo: float, hi: float) -> float:
    return lo if v < lo else hi if v > hi else v


def classify_shot6(x: np.ndarray) -> Tuple[int, np.ndarray, np.ndarray]:
    """返回 (bestIdx, logits[6], hidden[12])，与 Kotlin `classifyShot6` 对齐。"""
    x = np.asarray(x, dtype=np.float32)
    qx = [int(_clamp(int(float(v) * 64.0), -127, 127)) for v in x]  # Kotlin `.toInt()` 向零截断
    hidden = np.zeros(12, dtype=np.float32)
    for h in range(12):
        acc = 0
        for i in range(12):
            acc += int(W1V2[h][i]) * qx[i]
        dequant = np.float32((acc / 64.0)) * np.float32(SCALE_W1) + np.float32(B1V2[h] * SCALE_B1)
        hidden[h] = max(np.float32(0.0), np.float32(dequant))
    logits = np.zeros(6, dtype=np.float32)
    best_idx, best_val = 1, -math.inf
    for c in range(6):
        s = np.float32(B2V2[c] * SCALE_B2)
        for h in range(12):
            s = np.float32(s + np.float32(W2V2[c][h] * SCALE_W2) * hidden[h])
        logits[c] = s
        if float(s) > best_val:
            best_val = float(s)
            best_idx = c
    return best_idx, logits, hidden


def compute_aesthetic_score_mlp(x: np.ndarray) -> int:
    """`Int8EdgeShotNet.computeAestheticScore`（15..98）。"""
    mean_luma_norm, clipped, mean_lap_n, lap_std_n, _cg, _bg, _ratio, _ced, thirds_n, motion_n, _hv, contrast_n = [float(v) for v in x]
    tonal = _clamp(1.0 - abs(mean_luma_norm - 0.50) * 1.4 - clipped * 1.6, 0.1, 1.0)
    sharp = _clamp(mean_lap_n * 0.65 + lap_std_n * 0.35, 0.1, 1.2) / 1.2
    thirds = _clamp(thirds_n, 0.1, 1.2) / 1.2
    contrast = _clamp(contrast_n, 0.1, 1.0)
    motion_pen = max(motion_n - 0.7, 0.0) * 0.25
    raw = tonal * 30.0 + sharp * 34.0 + thirds * 22.0 + contrast * 14.0 - motion_pen * 30.0
    return int(_clamp(int(raw), 15, 98))


def shot_features_from_luma_grid(luma: np.ndarray) -> Dict[str, object]:
    """移植 `EdgeFrameAnalyzer.extractMetricsFromLuma` 的特征部分（单帧，motionFlowNorm=0）。"""
    h, w = int(luma.shape[0]), int(luma.shape[1])
    total = w * h
    flat = luma.reshape(-1).astype(np.int64)
    mean_luma = float(flat.sum()) / total
    clipped = int(((flat < 18) | (flat > 242)).sum())
    clipped_ratio = clipped / total
    c_left, c_right = w // 4, (w * 3) // 4
    c_top, c_bottom = h // 4, (h * 3) // 4
    t_x1, t_x2 = w // 3, (w * 2) // 3
    t_y1, t_y2 = h // 3, (h * 2) // 3
    lap_sum = 0.0
    lap_sq = 0.0
    center_grad_sum = 0.0
    border_grad_sum = 0.0
    center_luma_sum = 0
    border_luma_sum = 0
    inner = center_n = border_n = 0
    thirds_sum = 0.0
    thirds_n = 0
    horiz = 0.0
    vert = 0.0
    min_l = 255
    max_l = 0
    for y in range(1, h - 1):
        for x in range(1, w - 1):
            c = int(luma[y, x])
            if c < min_l:
                min_l = c
            if c > max_l:
                max_l = c
            up = int(luma[y - 1, x])
            down = int(luma[y + 1, x])
            left = int(luma[y, x - 1])
            right = int(luma[y, x + 1])
            lap = abs(4 * c - up - down - left - right)
            lap_sum += lap
            lap_sq += lap * lap
            inner += 1
            gx = abs(right - left)
            gy = abs(down - up)
            grad = gx + gy
            horiz += gx
            vert += gy
            if abs(x - t_x1) <= 2 or abs(x - t_x2) <= 2 or abs(y - t_y1) <= 2 or abs(y - t_y2) <= 2:
                thirds_sum += grad
                thirds_n += 1
            if c_left <= x <= c_right and c_top <= y <= c_bottom:
                center_grad_sum += grad
                center_luma_sum += c
                center_n += 1
            else:
                border_grad_sum += grad
                border_luma_sum += c
                border_n += 1
    mean_lap = lap_sum / inner
    lap_var = lap_sq / inner - mean_lap * mean_lap
    lap_std = math.sqrt(max(lap_var, 0.0))
    avg_cg = center_grad_sum / center_n
    avg_bg = border_grad_sum / border_n
    avg_cl = center_luma_sum / center_n
    avg_bl = border_luma_sum / border_n
    ratio = avg_cg / avg_bg if avg_bg > 1.0 else 1.5
    avg_thirds = thirds_sum / thirds_n if thirds_n > 0 else avg_cg
    hv_ratio = horiz / vert if vert > 1.0 else 1.0
    contrast_span = max(max_l - min_l, 0) / 255.0
    x12 = np.array(
        [
            mean_luma / 255.0,
            clipped_ratio,
            mean_lap / 36.0,
            lap_std / 28.0,
            avg_cg / 36.0,
            avg_bg / 36.0,
            ratio / 1.8,
            abs(avg_cl - avg_bl) / 128.0,
            avg_thirds / 34.0,
            0.0,
            _clamp(float(hv_ratio), 0.2, 2.0),
            contrast_span,
        ],
        dtype=np.float32,
    )
    return {
        "x12": x12,
        "ratio": ratio,
        "mean_lap": mean_lap,
        "avg_center_luma": avg_cl,
        "avg_border_luma": avg_bl,
    }


def evaluate_shot_baselines(rgb_u8: np.ndarray) -> Dict[str, object]:
    """对单张 RGB 图像运行现有启发式与手工权重 MLP，返回 3 类粗粒度景别。"""
    luma = luma_grid_from_rgb(rgb_u8, 24, 32)
    feat = shot_features_from_luma_grid(luma)
    x12 = feat["x12"]
    best_idx, logits, _ = classify_shot6(x12)
    mlp_coarse = SHOT6_IDX_TO_COARSE[best_idx]
    ratio = float(feat["ratio"])
    mean_lap = float(feat["mean_lap"])
    if ratio >= 1.85:
        rule_coarse = "CLOSE_UP"
    elif ratio <= 0.92 and mean_lap >= 16.0:
        rule_coarse = "WIDE"
    else:
        rule_coarse = mlp_coarse
    return {
        "x12": x12,
        "mlp_idx": best_idx,
        "mlp_fine": SHOT6_IDX_TO_NAME[best_idx],
        "mlp_coarse": mlp_coarse,
        "rule_coarse": rule_coarse,
        "aesthetic_mlp": compute_aesthetic_score_mlp(x12),
    }


# ---------------------------------------------------------------------------
# EdgeVisualSemanticEngine 24 维特征 + 启发式美学分
# ---------------------------------------------------------------------------
def _rgb_to_hsv_arrays(r: np.ndarray, g: np.ndarray, b: np.ndarray):
    """Android `Color.RGBToHSV` 语义（输入 0..255 的浮点数组）。"""
    maxc = np.maximum(np.maximum(r, g), b)
    minc = np.minimum(np.minimum(r, g), b)
    v = maxc
    delta = maxc - minc
    s = np.where(maxc == 0, 0.0, delta / np.where(maxc == 0, 1.0, maxc))
    h = np.zeros_like(maxc)
    nz = delta != 0
    with np.errstate(divide="ignore", invalid="ignore"):
        rc = np.where(nz, (maxc - r) / np.where(nz, delta, 1.0), 0.0)
        gc = np.where(nz, (maxc - g) / np.where(nz, delta, 1.0), 0.0)
        bc = np.where(nz, (maxc - b) / np.where(nz, delta, 1.0), 0.0)
        h = np.where(r == maxc, bc - gc, np.where(g == maxc, 2.0 + rc - bc, 4.0 + gc - rc))
        h = np.where(nz, (h / 6.0) % 1.0, 0.0) * 360.0
    return h, s, v / 255.0


def semantic_profile_features(rgb_u8: np.ndarray) -> Dict[str, object]:
    """移植 `EdgeVisualSemanticEngine.extractVisualProfileFromBitmap` 的原始特征与美学分。"""
    h, w = rgb_u8.shape[:2]
    target_w = 64
    target_h = int(min(max((h * target_w) // max(w, 1), 36), 96))
    scaled = bilinear_resize_rgb(rgb_u8, target_h, target_w)
    pixels = np.clip(np.rint(scaled), 0, 255).astype(np.int32)
    r = pixels[..., 0].astype(np.float64)
    g = pixels[..., 1].astype(np.float64)
    b = pixels[..., 2].astype(np.float64)
    hue, sat, val = _rgb_to_hsv_arrays(r, g, b)
    luma = (0.299 * r + 0.587 * g + 0.114 * b) / 255.0
    total = float(target_w * target_h)
    luma_sum = float(luma.sum())
    sat_sum = float(sat.sum())
    dark = luma < 0.22
    bright = luma > 0.75
    high_sat = sat > 0.48
    sparkle = (luma > 0.88) & (sat > 0.35)
    hue_bins = np.zeros(6, dtype=np.float64)
    valid_hue = (sat > 0.16) & (val > 0.15)
    bins = np.clip((hue / 60.0).astype(np.int32), 0, 5)
    for i in range(6):
        hue_bins[i] = float(((bins == i) & valid_hue).sum())
    warm = (r > b + 24) & (r > 90)
    cool = (b > r + 18) & (b > 80)
    cb = 128.0 - 0.168736 * r - 0.331264 * g + 0.5 * b
    cr = 128.0 + 0.5 * r - 0.418688 * g - 0.081312 * b
    skin = (r > 75) & (cb >= 78) & (cb <= 126) & (cr >= 134) & (cr <= 172)
    top_mask = np.zeros_like(dark)
    top_mask[: target_h // 3, :] = True
    top_count = int(top_mask.sum())
    sky_top = top_mask & (hue >= 185) & (hue <= 245) & (sat > 0.22) & (val > 0.42)
    center_mask = np.zeros_like(dark)
    center_mask[target_h // 4 : target_h * 3 // 4 + 1, target_w // 4 : target_w * 3 // 4 + 1] = True
    center_count = int(center_mask.sum())
    food_center = center_mask & ((hue <= 50) | (hue >= 335)) & (sat > 0.30) & (val > 0.35)
    mean_luma = luma_sum / total
    mean_sat = sat_sum / total
    dark_ratio = float(dark.sum()) / total
    bright_ratio = float(bright.sum()) / total
    high_sat_ratio = float(high_sat.sum()) / total
    sparkle_ratio = float(sparkle.sum()) / total
    night_index = _clamp(dark_ratio * 1.4 + (1.0 - mean_luma) * 0.6, 0.0, 1.0)
    warm_cool = _clamp((float(warm.sum()) - float(cool.sum())) / total + 0.5, 0.0, 1.0)
    colorfulness = _clamp(mean_sat * 0.6 + high_sat_ratio * 0.4, 0.0, 1.0)

    center_g = border_g = 0.0
    cg_n = bg_n = 0
    h_grad = v_grad = thirds_grad = 0.0
    thirds_n = 0
    tx1, tx2 = target_w // 3, target_w * 2 // 3
    ty1, ty2 = target_h // 3, target_h * 2 // 3
    for y in range(1, target_h - 1):
        for x in range(1, target_w - 1):
            gx = abs(float(luma[y, x + 1]) - float(luma[y, x - 1]))
            gy = abs(float(luma[y + 1, x]) - float(luma[y - 1, x]))
            gg = gx + gy
            h_grad += gx
            v_grad += gy
            if abs(x - tx1) <= 2 or abs(x - tx2) <= 2 or abs(y - ty1) <= 2 or abs(y - ty2) <= 2:
                thirds_grad += gg
                thirds_n += 1
            if target_w // 4 <= x <= target_w * 3 // 4 and target_h // 4 <= y <= target_h * 3 // 4:
                center_g += gg
                cg_n += 1
            else:
                border_g += gg
                bg_n += 1
    avg_cg = center_g / max(cg_n, 1)
    avg_bg = border_g / max(bg_n, 1)
    center_border_ratio = _clamp(avg_cg / max(avg_bg, 0.01) / 2.2, 0.0, 1.0)
    hv_ratio = _clamp(h_grad / max(v_grad, 0.01) / 2.0, 0.0, 1.0)
    thirds_norm = _clamp(thirds_grad / max(thirds_n, 1) * 4.5, 0.0, 1.0)
    bokeh = _clamp((avg_cg - avg_bg) * 4.0 + 0.3, 0.0, 1.0)
    skin_ratio = _clamp(float(skin.sum()) / total * 3.2, 0.0, 1.0)
    sky_ratio = _clamp(float(sky_top.sum()) / max(top_count, 1) * 2.2, 0.0, 1.0)
    food_ratio = _clamp(float(food_center.sum()) / max(center_count, 1) * 1.8, 0.0, 1.0)

    raw24 = np.array(
        [
            hue_bins[0] / total * 3.0, hue_bins[1] / total * 3.0, hue_bins[2] / total * 3.0,
            hue_bins[3] / total * 3.0, hue_bins[4] / total * 3.0, hue_bins[5] / total * 3.0,
            dark_ratio, mean_luma, bright_ratio, night_index, high_sat_ratio, mean_sat,
            warm_cool, colorfulness, center_border_ratio, hv_ratio, thirds_norm, bokeh,
            skin_ratio, sky_ratio, food_ratio, _clamp(avg_cg * 4.0, 0.0, 1.0), dark_ratio, sparkle_ratio,
        ],
        dtype=np.float32,
    )
    aesthetic = int(
        _clamp(
            round(
                _clamp(1.0 - abs(mean_luma - 0.52) * 1.3, 0.2, 1.0) * 35.0
                + thirds_norm * 28.0
                + colorfulness * 20.0
                + _clamp(avg_cg * 3.5, 0.15, 1.0) * 17.0
            ),
            25,
            98,
        )
    )
    return {"raw24": raw24, "aesthetic": aesthetic}
