#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""CueLens S02 export_qa · 核心分析库（仅依赖 Python 标准库；numpy 可选，仅加速音频对齐）。

设计口径（详见 tools/export_qa/README.md）：
- 视频逐帧 PTS / 时长 / 帧数一律来自 ffprobe -show_frames（-fps_mode passthrough 解码），
  禁止用“帧序号 ÷ 固定 30”推断时间或变速位置。
- 画面边界时间 = 首帧 PTS；结束时间 = 末帧之后一帧的 PTS（或末帧 PTS + 末帧显示时长）。
- 容差：视频边界 = 边界处一个显示帧间隔（以边界帧显示时长计，且不超过 1.5× 帧间隔中位数）；
  音频偏移参考阈值默认 80 ms（沿用任务卡 07 既有核对口径），相对基线的漂移容差默认 1 个显示帧间隔。
- 纯色/测试音自动判定只允许用于 content_kind == "synthetic_marked" 且事件/遮罩显式声明自动核验的样本；
  其余（实拍、未标记片、含义/遮罩）一律标记为 MANUAL（需人工检查），绝不自动宣称通过。
"""
from __future__ import annotations

import hashlib
import json
import math
import os
import re
import shutil
import statistics
import subprocess
import sys
from array import array

try:  # numpy 仅用于加速互相关；缺失时退回纯 Python 粗到细搜索
    import numpy as _np
except Exception:  # pragma: no cover - 环境无 numpy 时仍可运行
    _np = None

SCHEMA_VERSION = 1
AUDIO_RATE = 16000          # 音频分析统一 16 kHz 单声道左声道（实测与 48 kHz 峰值一致）
VIDEO_W, VIDEO_H = 128, 72  # 逐帧缩略图尺寸（用于纯色分类与遮罩/时间码区域检查）
TRIG_CACHE = {}

DEFAULT_TOLERANCES = {
    "video_boundary_frames": 1.0,
    "duration_tolerance_ms": 80.0,
    "tail_diff_tolerance_ms": 80.0,
    "designed_tail_audio": False,
    "audio_offset_reference_threshold_ms": 80.0,
    "audio_offset_drift_frames": 1.0,
    "audio_rms_gain_db": 3.0,
    "correlation_max_lag_ms": 250.0,
    "min_correlation": 0.5,
    "beep_min_amp": 0.02,
    "vfr_irregular_fraction": 0.05,
    "frame_gap_factor": 1.5,
    "leak_supp_ratio": 0.10,
    "leak_ref_ratio": 2.0,
    "leak_abs_floor": 0.002,
    "color_tolerance": 60.0,
    "mask_min_gray_frac": 0.45,
    "mask_min_edge": 25.0,
    "mask_absence_max_gray_frac": 0.25,
    "mask_absence_max_edge": 20.0,
    "timecode_max_abs_residual_ms": 50.0,
}

EXIT_CODES = {
    "PASS": 0,
    "FAIL": 1,
    "MANUAL_REQUIRED": 2,
    "SKIP": 3,
    "ERROR": 4,
}


class CaseConfigError(Exception):
    """case.json 本身不合法（缺字段、映射自相矛盾等）。"""


# ---------------------------------------------------------------------------
# 基础工具
# ---------------------------------------------------------------------------

def sha256_file(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1024 * 1024), b""):
            h.update(chunk)
    return h.hexdigest().upper()


def r6(x):
    return None if x is None else round(float(x), 6)


def r3(x):
    return None if x is None else round(float(x), 3)


def r2(x):
    return None if x is None else round(float(x), 2)


def find_tool(explicit, env_name, default_name):
    """按 显式参数 → 环境变量 → PATH 查找可执行文件。返回绝对路径或 None。"""
    cand = explicit or os.environ.get(env_name) or ""
    if cand:
        if os.path.isfile(cand):
            return os.path.abspath(cand)
        found = shutil.which(cand)
        return found
    return shutil.which(default_name)


def run_cmd(cmd, timeout=300):
    try:
        cp = subprocess.run(cmd, stdout=subprocess.PIPE, stderr=subprocess.PIPE, timeout=timeout)
        return cp.returncode, cp.stdout, cp.stderr.decode("utf-8", "replace")
    except FileNotFoundError as exc:
        return 127, b"", "FileNotFoundError: %s" % exc
    except subprocess.TimeoutExpired:
        return 124, b"", "TimeoutExpired after %ss" % timeout


def redact_text(text, anonymize, extra_paths=()):
    """匿名化输出时抹去错误信息/详情中的绝对路径（保留文件名）。"""
    if not text or not anonymize:
        return text
    out = str(text)
    for p in extra_paths:
        if p:
            for variant in (str(p), str(p).replace("\\", "/")):
                out = out.replace(variant, "<path>/" + os.path.basename(str(p)))
    out = re.sub(r"[A-Za-z]:[\\/][^\s:'\"\)\]]+", lambda m: "<path>/" + re.split(r"[\\/]", m.group(0))[-1], out)
    out = re.sub(r"/(?:Users|home)/[^\s:'\"\)\]]+", lambda m: "<path>/" + m.group(0).rstrip("/").split("/")[-1], out)
    return out


def parse_ratio(text):
    if not text or text in ("N/A", "0/0"):
        return None
    try:
        if "/" in text:
            a, b = text.split("/", 1)
            b = float(b)
            return float(a) / b if b else None
        return float(text)
    except Exception:
        return None


# ---------------------------------------------------------------------------
# FFprobe
# ---------------------------------------------------------------------------

def ffprobe_json(ffprobe, args, timeout=180):
    code, out, err = run_cmd([ffprobe, "-v", "error", "-print_format", "json"] + args, timeout=timeout)
    if code != 0:
        return None, err.strip() or ("ffprobe exit %s" % code)
    try:
        return json.loads(out.decode("utf-8", "replace")), ""
    except Exception as exc:
        return None, "ffprobe JSON parse error: %s" % exc


def probe_streams(ffprobe, media):
    return ffprobe_json(ffprobe, ["-show_format", "-show_streams", str(media)])


def probe_video_frames(ffprobe, media):
    return ffprobe_json(
        ffprobe,
        # P01：ffprobe 9 的帧字段是 duration_time；旧写法只请求 pkt_duration_time，取不到时末帧显示间隔
        # 退回中位数（33.33 ms），会把 VFR/长尾帧的画面结束时间算短。两者都请求以兼容新旧 ffprobe。
        ["-select_streams", "v:0", "-show_entries",
         "frame=best_effort_timestamp_time,pts_time,duration_time,pkt_duration_time,key_frame,pict_type", str(media)],
    )


def probe_audio_packets(ffprobe, media):
    data, err = ffprobe_json(
        ffprobe,
        ["-select_streams", "a:0", "-count_packets", "-show_entries", "stream=nb_read_packets", str(media)],
    )
    if not data:
        return None, err
    try:
        return int(data["streams"][0].get("nb_read_packets")), ""
    except Exception:
        return None, "nb_read_packets missing"


def stream_rotation(stream):
    for sd in stream.get("side_data_list", []) or []:
        if "rotation" in sd:
            try:
                return float(sd["rotation"])
            except Exception:
                pass
    tags = stream.get("tags") or {}
    if "rotate" in tags:
        try:
            return float(tags["rotate"])
        except Exception:
            pass
    return 0.0


def pick_streams(probe):
    video = None
    audio = None
    for st in probe.get("streams", []) or []:
        ctype = st.get("codec_type")
        if ctype == "video" and video is None:
            if (st.get("disposition") or {}).get("attached_pic") == 1:
                continue
            video = st
        elif ctype == "audio" and audio is None:
            audio = st
    return video, audio


def extract_frame_pts(frame_probe):
    pts = []
    pkt_dur = []
    missing = 0
    last_source = "missing"
    frames = (frame_probe or {}).get("frames", []) or []
    for idx, fr in enumerate(frames):
        t = fr.get("pts_time")
        if t in (None, "N/A"):
            t = fr.get("best_effort_timestamp_time")
        if t in (None, "N/A"):
            missing += 1
            continue
        try:
            pts.append(float(t))
        except Exception:
            missing += 1
            continue
        # P01：优先读取 ffprobe 帧的真实显示时长 duration_time（样本表 / 解复用器给出），
        # 旧字段 pkt_duration_time 作为兼容回退；都缺失时由 analyze_frame_timing 退回中位数。
        d = fr.get("duration_time")
        src = "duration_time"
        if d in (None, "N/A", ""):
            d = fr.get("pkt_duration_time")
            src = "pkt_duration_time"
        try:
            val = float(d) if d not in (None, "N/A", "") else None
        except Exception:
            val = None
        if val is None or val <= 0:
            src = "missing"
        pkt_dur.append(val)
        if idx == len(frames) - 1:
            last_source = src
    return pts, pkt_dur, missing, last_source


# ---------------------------------------------------------------------------
# 音频分析（16 kHz 单声道左声道 PCM，纯 Python；numpy 仅加速互相关）
# ---------------------------------------------------------------------------

def decode_audio(ffmpeg, media, rate=AUDIO_RATE, timeout=300):
    cmd = [ffmpeg, "-v", "error", "-i", str(media), "-vn", "-af", "pan=mono|c0=c0",
           "-ar", str(rate), "-f", "s16le", "-"]
    code, out, err = run_cmd(cmd, timeout=timeout)
    if code != 0:
        return None, err.strip() or ("ffmpeg audio decode exit %s" % code)
    n = len(out) // 2
    if n <= 0:
        return [], ""
    arr = array("h")
    arr.frombytes(out[: n * 2])
    if sys.byteorder != "little":
        arr.byteswap()
    return [v / 32768.0 for v in arr], ""


def _trig_tables(freq, n, rate):
    key = (round(float(freq), 3), int(n), int(rate))
    got = TRIG_CACHE.get(key)
    if got is not None:
        return got
    w = 2.0 * math.pi * float(freq) / float(rate)
    cw = [math.cos(w * i) for i in range(n)]
    sw = [math.sin(w * i) for i in range(n)]
    if len(TRIG_CACHE) > 48:
        TRIG_CACHE.pop(next(iter(TRIG_CACHE)))
    TRIG_CACHE[key] = (cw, sw)
    return cw, sw


def rms(x, rate, t0, t1):
    a = max(0, int(round(t0 * rate)))
    b = min(len(x), int(round(t1 * rate)))
    n = b - a
    if n <= 0:
        return 0.0
    seg = x[a:b]
    return math.sqrt(sum(v * v for v in seg) / n)


def tone_amp(x, rate, t0, t1, freq):
    """单频正弦幅度估计（最小二乘投影，返回等效正弦峰值幅度）。"""
    a = max(0, int(round(t0 * rate)))
    b = min(len(x), int(round(t1 * rate)))
    n = b - a
    if n < max(16, int(rate * 0.02)):
        return 0.0
    cw, sw = _trig_tables(freq, n, rate)
    seg = x[a:b]
    re = 0.0
    im = 0.0
    for i in range(n):
        v = seg[i]
        re += v * cw[i]
        im += v * sw[i]
    return 2.0 * math.hypot(re, im) / n


def beep_onset(x, rate, expected_s, freq, min_amp=0.02, before=0.15, after=0.25,
               win_ms=20.0, step_ms=2.0, rel_thr=0.45):
    """在 expected_s 附近搜索单频蜂鸣起点：20 ms 窗、2 ms 步进、峰值的 45% 为阈值、取窗中心时刻。"""
    win = int(round(rate * win_ms / 1000.0))
    step = max(1, int(round(rate * step_ms / 1000.0)))
    a = max(0, int(round((expected_s - before) * rate)))
    b = min(len(x), int(round((expected_s + after) * rate)))
    if b - a < win:
        return {"found": False, "max_amp": 0.0, "reason": "window_out_of_range"}
    cw, sw = _trig_tables(freq, win, rate)
    vals = []
    p = a
    while p + win <= b:
        seg = x[p:p + win]
        re = 0.0
        im = 0.0
        for i in range(win):
            v = seg[i]
            re += v * cw[i]
            im += v * sw[i]
        vals.append((p, 2.0 * math.hypot(re, im) / win))
        p += step
    mx = max(v for _, v in vals) if vals else 0.0
    if mx < min_amp:
        return {"found": False, "max_amp": r6(mx), "reason": "below_min_amp"}
    thr = mx * rel_thr
    for p, amp in vals:
        if amp >= thr:
            return {"found": True, "onset_s": (p + win / 2.0) / rate, "max_amp": r6(mx)}
    return {"found": False, "max_amp": r6(mx), "reason": "no_threshold_crossing"}


def envelope(x, rate, t0, t1, win_ms=50.0, silent_thr=1e-4):
    win = int(round(rate * win_ms / 1000.0))
    a = max(0, int(round(t0 * rate)))
    b = min(len(x), int(round(t1 * rate)))
    vals = []
    p = a
    while p + win <= b:
        seg = x[p:p + win]
        vals.append(math.sqrt(sum(v * v for v in seg) / win))
        p += win
    if not vals:
        return {"windows": 0, "silent": 0, "rms_mean": 0.0, "min": 0.0, "max": 0.0}
    return {
        "windows": len(vals),
        "silent": sum(1 for v in vals if v < silent_thr),
        "rms_mean": sum(vals) / len(vals),
        "min": min(vals),
        "max": max(vals),
    }


def best_lag_corr(exp, ref, rate, exp_t0, exp_t1, ref_t0, max_lag_ms=250.0, min_overlap_s=0.2):
    """在 ±max_lag_ms 内搜索使 exp[exp_t0+lag : exp_t1+lag] 与 ref[ref_t0 : ref_t0+n] 归一化相关最大的 lag。
    先 0.25 ms 粗搜，再逐采样点细搜；numpy 可用时向量化，否则纯 Python 粗到细。
    返回 {'lag_ms','corr','lag_samples','overlap_s'} 或 None。
    """
    n = int(round((exp_t1 - exp_t0) * rate))
    rs_out = int(round(exp_t0 * rate))
    rs_ref = int(round(ref_t0 * rate))
    n = min(n, len(ref) - rs_ref, len(exp) - rs_out)
    if n < int(min_overlap_s * rate) or rs_ref < 0 or rs_out < 0:
        return None
    max_lag = int(round(max_lag_ms * rate / 1000.0))
    lo = max(-max_lag, -rs_out)
    hi = min(max_lag, len(exp) - rs_out - n)
    if hi < lo:
        return None
    step = max(1, rate // 4000)
    b = ref[rs_ref: rs_ref + n]

    if _np is not None:
        a_full = _np.asarray(exp, dtype=_np.float64)
        b_arr = _np.asarray(b, dtype=_np.float64)
        b_arr = b_arr - b_arr.mean()
        nb = float(_np.sqrt(float(_np.dot(b_arr, b_arr))))
        if nb <= 1e-12:
            return None

        def corr_at(lag):
            s = rs_out + lag
            a = a_full[s: s + n]
            a = a - a.mean()
            na = float(_np.sqrt(float(_np.dot(a, a))))
            if na <= 1e-12:
                return 0.0
            return float(_np.dot(a, b_arr) / (na * nb))
    else:
        sb = sum(b)
        sbb = sum(v * v for v in b)
        vb = sbb - sb * sb / n
        if vb <= 1e-12:
            return None

        def corr_at(lag):
            s = rs_out + lag
            a = exp[s: s + n]
            sa = sum(a)
            saa = sum(v * v for v in a)
            va = saa - sa * sa / n
            if va <= 1e-12:
                return 0.0
            sab = sum(v * w for v, w in zip(a, b))
            return (sab - sa * sb / n) / math.sqrt(va * vb)

    coarse = list(range(lo, hi + 1, step))
    if coarse[-1] != hi:
        coarse.append(hi)
    best_c = -2.0
    best_l = lo
    for lag in coarse:
        c = corr_at(lag)
        if c > best_c:
            best_c = c
            best_l = lag
    for lag in range(max(lo, best_l - step + 1), min(hi, best_l + step - 1) + 1):
        c = corr_at(lag)
        if c > best_c:
            best_c = c
            best_l = lag
    return {"lag_ms": best_l * 1000.0 / rate, "corr": best_c, "lag_samples": best_l, "overlap_s": n / rate}


# ---------------------------------------------------------------------------
# 画面分析（ffmpeg 按原 PTS 透传解码为 128x72 RGB 缩略帧）
# ---------------------------------------------------------------------------

def decode_video_small(ffmpeg, media, w=VIDEO_W, h=VIDEO_H, timeout=300):
    cmd = [ffmpeg, "-v", "error", "-i", str(media), "-map", "0:v:0", "-fps_mode", "passthrough",
           "-vf", "scale=%d:%d:flags=area" % (w, h), "-pix_fmt", "rgb24", "-f", "rawvideo", "-"]
    code, out, err = run_cmd(cmd, timeout=timeout)
    if code != 0:
        return None, 0, err.strip() or ("ffmpeg video decode exit %s" % code)
    fs = w * h * 3
    if len(out) % fs != 0:
        return None, 0, "rawvideo size %d not a multiple of frame size %d" % (len(out), fs)
    return out, len(out) // fs, ""


def frame_mean_rgb(raw, n_frames, w=VIDEO_W, h=VIDEO_H):
    fs = w * h * 3
    npix = float(w * h)
    means = []
    for i in range(n_frames):
        ch = raw[i * fs: (i + 1) * fs]
        r = sum(ch[0::3]) / npix
        g = sum(ch[1::3]) / npix
        b = sum(ch[2::3]) / npix
        means.append((r, g, b))
    return means


def classify_labels(means, refs, tol):
    """refs: [(label, (r,g,b)), ...]；返回每帧最近颜色标签，距离超过 tol 记 'other'。"""
    labels = []
    for (r, g, b) in means:
        best = "other"
        best_d = 1e9
        for lab, (cr, cg, cb) in refs:
            d = math.sqrt((r - cr) ** 2 + (g - cg) ** 2 + (b - cb) ** 2)
            if d < best_d:
                best_d = d
                best = lab
        labels.append(best if best_d <= tol else "other")
    return labels


def label_segments(labels):
    segs = []
    if not labels:
        return segs
    start = 0
    for i in range(1, len(labels) + 1):
        if i == len(labels) or labels[i] != labels[start]:
            segs.append({"label": labels[start], "first": start, "last": i - 1, "count": i - start})
            start = i
    return segs


def region_pixels(region, w=VIDEO_W, h=VIDEO_H):
    l, t, r, b = region
    x0 = max(0, int(round(l * w)))
    x1 = min(w, int(round(r * w)))
    y0 = max(0, int(round(t * h)))
    y1 = min(h, int(round(b * h)))
    return x0, y0, x1, y1


def region_metrics(raw, frame_index, region, w=VIDEO_W, h=VIDEO_H):
    """在缩略帧上统计遮罩区域：灰/低饱和像素占比、边缘能量、亮度统计。
    合成样例的 MOSAIC 棋盘格：灰/低饱和且高对比，gray_frac≈0.62、edge≈53；
    未遮罩的纯色区域：gray_frac≈0.00–0.14、edge≈0–13。
    """
    x0, y0, x1, y1 = region_pixels(region, w, h)
    if x1 <= x0 or y1 <= y0:
        return None
    fs = w * h * 3
    ch = raw[frame_index * fs: (frame_index + 1) * fs]
    grays = 0
    cnt = 0
    lum_rows = []
    for y in range(y0, y1):
        row = []
        base = y * w * 3
        for x in range(x0, x1):
            i = base + x * 3
            R = ch[i]
            G = ch[i + 1]
            B = ch[i + 2]
            mx = R if R >= G and R >= B else (G if G >= B else B)
            mn = R if R <= G and R <= B else (G if G <= B else B)
            sat = (mx - mn) / mx if mx > 0 else 0.0
            if sat < 0.20 and mx > 40:
                grays += 1
            cnt += 1
            row.append(0.299 * R + 0.587 * G + 0.114 * B)
        lum_rows.append(row)
    gray_frac = grays / cnt if cnt else 0.0
    ex = 0.0
    nx = 0
    ey = 0.0
    ny = 0
    for row in lum_rows:
        for x in range(len(row) - 1):
            ex += abs(row[x + 1] - row[x])
            nx += 1
    for y in range(len(lum_rows) - 1):
        r0 = lum_rows[y]
        r1 = lum_rows[y + 1]
        for x in range(len(r0)):
            ey += abs(r1[x] - r0[x])
            ny += 1
    edge = (ex / nx if nx else 0.0) + (ey / ny if ny else 0.0)
    flat = [v for row in lum_rows for v in row]
    mean = sum(flat) / len(flat) if flat else 0.0
    std = math.sqrt(sum((v - mean) ** 2 for v in flat) / len(flat)) if flat else 0.0
    return {
        "gray_frac": round(gray_frac, 3),
        "edge_energy": round(edge, 2),
        "lum_mean": round(mean, 1),
        "lum_std": round(std, 1),
        "pixels": cnt,
    }


def bar_centroid_x(raw, frame_index, exclude_regions=(), white_thr=195, w=VIDEO_W, h=VIDEO_H):
    """在缩略帧中找白色竖向扫掠条（R,G,B 均 ≥ white_thr）的 x 质心（归一化 0..1）。
    返回 (x_frac, white_pixel_count)；找不到时 (None, 0)。
    说明：24 px 宽白条缩到 128 px 宽后经面积平均峰值约 200–220，故阈值取 195；
    调用方需把棋盘格遮罩区域列入 exclude_regions（其亮格约 205–220）。
    """
    fs = w * h * 3
    ch = raw[frame_index * fs: (frame_index + 1) * fs]
    excl = [region_pixels(r, w, h) for r in exclude_regions]
    sx = 0.0
    n = 0
    for y in range(h):
        base = y * w * 3
        for x in range(w):
            i = base + x * 3
            if ch[i] >= white_thr and ch[i + 1] >= white_thr and ch[i + 2] >= white_thr:
                skip = False
                for (x0, y0, x1, y1) in excl:
                    if x0 <= x < x1 and y0 <= y < y1:
                        skip = True
                        break
                if skip:
                    continue
                sx += x + 0.5
                n += 1
    if n == 0:
        return None, 0
    return (sx / n) / float(w), n


# ---------------------------------------------------------------------------
# 逐帧时间分析
# ---------------------------------------------------------------------------

def analyze_frame_timing(pts, pkt_dur, vfr_fraction=0.05, gap_factor=1.5, last_duration_source="unknown"):
    n = len(pts)
    deltas = [pts[i + 1] - pts[i] for i in range(n - 1)]
    med = statistics.median(deltas) if deltas else (pkt_dur[-1] if pkt_dur and pkt_dur[-1] else 0.0)
    tol = max(0.15 * med, 0.002)
    irregular = []
    for i, d in enumerate(deltas):
        kind = None
        if d <= 0:
            kind = "non_monotonic"
        elif d - med > tol:
            kind = "long_gap"
        elif med - d > tol:
            kind = "short_gap"
        if kind is None:
            continue
        missing = 0
        if med > 0 and kind == "long_gap":
            missing = max(0, int(round(d / med)) - 1)
        irregular.append({
            "frame_index": i + 1,
            "pts_s": r6(pts[i + 1]),
            "delta_ms": r2(d * 1000.0),
            "median_delta_ms": r2(med * 1000.0),
            "kind": kind,
            "missing_frames_est": missing,
        })
    irregular_frac = len(irregular) / float(max(1, len(deltas)))
    vfr = irregular_frac >= vfr_fraction
    long_gaps = [x for x in irregular if x["kind"] == "long_gap"]
    short_gaps = [x for x in irregular if x["kind"] == "short_gap"]
    non_mono = [x for x in irregular if x["kind"] == "non_monotonic"]
    # 每帧显示时长：下一帧 PTS 之差；末帧用容器给出的真实时长（duration_time），缺失才退回中位数
    disp = [deltas[i] for i in range(n - 1)]
    last_dur_source = "missing"
    if n >= 1:
        if pkt_dur and pkt_dur[-1] and pkt_dur[-1] > 0:
            last_d = pkt_dur[-1]
            last_dur_source = last_duration_source
        else:
            last_d = med
            last_dur_source = "median_fallback"
        disp.append(last_d)
    return {
        "frame_count": n,
        "deltas": deltas,
        "display_durations": disp,
        "last_frame_duration": disp[-1] if disp else None,
        "last_frame_duration_source": last_dur_source,
        "median_delta": med,
        "delta_min": min(deltas) if deltas else None,
        "delta_max": max(deltas) if deltas else None,
        "irregular": irregular,
        "irregular_count": len(irregular),
        "irregular_fraction": irregular_frac,
        "vfr_detected": vfr,
        "long_gap_count": len(long_gaps),
        "short_gap_count": len(short_gaps),
        "non_monotonic_count": len(non_mono),
        "max_gap_ms": max((x["delta_ms"] for x in irregular), default=0.0),
        "missing_frames_est": sum(x["missing_frames_est"] for x in irregular),
        "distinct_delta_clusters_ms": sorted({round(d * 1000.0, 1) for d in deltas}),
    }


# ---------------------------------------------------------------------------
# 单个 case 的完整分析
# ---------------------------------------------------------------------------

def _new_result(case, case_path):
    return {
        "case_id": case.get("case_id") or os.path.splitext(os.path.basename(str(case_path)))[0],
        "title": case.get("title", ""),
        "input_id": case.get("input_id", case.get("case_id", "")),
        "case_file": os.path.basename(str(case_path)),
        "build": case.get("build", {}) or {},
        "constructed": case.get("constructed"),
        "content_kind": case.get("content_kind"),
        "media_origin": (case.get("build") or {}).get("media_origin"),
        "expected_verdict": case.get("expected_verdict"),
        "expected_codes": case.get("expected_codes", []),
        "verdict": None,
        "exit_code": None,
        "codes": {"fail": [], "manual": [], "skip": [], "notes": []},
        "checks": [],
        "notes": [],
        "media": {},
        "container": {},
        "video": {},
        "audio": {},
        "events": [],
        "masks": [],
        "timecode": [],
        "irregular_frames": [],
        "boundary_frame_indices": [],
        "checks_text": "",
    }


def _add_check(res, cid, status, code, detail, metrics=None, affects_verdict=True):
    entry = {"id": cid, "status": status, "code": code, "detail": detail}
    if metrics is not None:
        entry["metrics"] = metrics
    res["checks"].append(entry)
    if status == "FAIL":
        if code not in res["codes"]["fail"]:
            res["codes"]["fail"].append(code)
    elif status == "MANUAL":
        if code not in res["codes"]["manual"]:
            res["codes"]["manual"].append(code)
    elif status == "SKIP":
        if code not in res["codes"]["skip"]:
            res["codes"]["skip"].append(code)
        if not affects_verdict:
            entry["affects_verdict"] = False
    elif status == "NOTE":
        if code not in res["codes"]["notes"]:
            res["codes"]["notes"].append(code)
    return entry


def _finalize(res, checks):
    if res["verdict"] is not None:
        return
    fails = res["codes"]["fail"]
    manual = res["codes"]["manual"]
    skip_affecting = any(
        c["status"] == "SKIP" and c.get("affects_verdict", True) for c in checks
    )
    if fails:
        verdict = "FAIL"
    elif manual:
        verdict = "MANUAL_REQUIRED"
    elif skip_affecting:
        verdict = "SKIP"
    else:
        verdict = "PASS"
    res["verdict"] = verdict
    res["exit_code"] = EXIT_CODES[verdict]


def _validate_case(case, case_path):
    if not isinstance(case, dict):
        raise CaseConfigError("case.json 顶层必须是对象")
    if not case.get("case_id"):
        raise CaseConfigError("缺少 case_id")
    if not case.get("media"):
        raise CaseConfigError("缺少 media")
    ck = case.get("content_kind")
    if ck not in ("synthetic_marked", "unmarked_footage", "real_footage"):
        raise CaseConfigError("content_kind 必须是 synthetic_marked / unmarked_footage / real_footage")
    if not isinstance(case.get("expected", {}), dict):
        raise CaseConfigError("expected 必须是对象")
    if not isinstance(case.get("events", []), list):
        raise CaseConfigError("events 必须是数组")
    if not isinstance(case.get("mask_regions", []), list):
        raise CaseConfigError("mask_regions 必须是数组")


def _merge_tolerances(case):
    tol = dict(DEFAULT_TOLERANCES)
    tol.update(case.get("tolerances", {}) or {})
    return tol


def _expected_window(event, default_speed, trim_start):
    declared = event.get("expected_output_window_s")
    computed = None
    if "source_window_s" in event:
        speed = float(event.get("speed", default_speed))
        s0, s1 = event["source_window_s"]
        computed = [(float(s0) - trim_start) / speed, (float(s1) - trim_start) / speed]
    if declared is not None and computed is not None:
        if abs(declared[0] - computed[0]) > 0.002 or abs(declared[1] - computed[1]) > 0.002:
            raise CaseConfigError(
                "event %s 的 source_window_s/speed/trim 推导窗口 %s 与 expected_output_window_s %s 不一致"
                % (event.get("id"), [round(v, 4) for v in computed], declared)
            )
    return computed if computed is not None else (list(declared) if declared is not None else None)


def analyze_case(case, case_path, ctx):
    """对单个 case 执行全部检查，返回结果 dict。ctx: ffmpeg, ffprobe, root, anonymize。"""
    res = _new_result(case, case_path)
    try:
        _validate_case(case, case_path)
    except CaseConfigError as exc:
        res["verdict"] = "ERROR"
        res["exit_code"] = EXIT_CODES["ERROR"]
        res["codes"]["notes"].append("CASE_CONFIG_ERROR")
        res["notes"].append({"code": "CASE_CONFIG_ERROR", "detail": str(exc)})
        return res

    ffmpeg = ctx.get("ffmpeg")
    ffprobe = ctx.get("ffprobe")
    if not ffmpeg or not ffprobe:
        _add_check(res, "preflight", "SKIP", "FFMPEG_MISSING",
                   "未找到 ffmpeg/ffprobe：ffmpeg=%s ffprobe=%s（标记跳过，不判通过）" % (ffmpeg, ffprobe))
        _finalize(res, res["checks"])
        return res

    privacy = case.get("privacy", {}) or {}
    anonymize = bool(ctx.get("anonymize") or privacy.get("anonymize"))
    display_path = privacy.get("display_path") if anonymize else None

    # 路径解析：绝对路径原样；相对路径依次尝试 仓库根、case 所在目录、当前目录
    media_decl = case["media"]
    cands = []
    if os.path.isabs(media_decl):
        cands.append(media_decl)
    else:
        cands.append(os.path.join(ctx.get("root") or "", media_decl))
        cands.append(os.path.join(os.path.dirname(os.path.abspath(str(case_path))), media_decl))
        cands.append(os.path.abspath(media_decl))
    media = next((p for p in cands if p and os.path.isfile(p)), None)
    if media is None:
        shown = display_path or (("<path>/" + os.path.basename(media_decl)) if anonymize else media_decl)
        _add_check(res, "preflight", "SKIP", "INPUT_MISSING",
                   "输入媒体不存在：%s（尝试过 %d 个路径）" % (shown, len(cands)))
        _finalize(res, res["checks"])
        return res

    tol = _merge_tolerances(case)
    expected = case.get("expected", {}) or {}
    speed = float(case.get("speed", 1.0))
    trim = case.get("trim", {}) or {}
    trim_start = float(trim.get("source_start_s", 0.0))
    if anonymize and not display_path:
        ext = os.path.splitext(media)[1] or ".bin"
        display_path = "media/%s%s" % (res["case_id"], ext)
    res["media"] = {
        "path": display_path or case["media"],
        "sha256": sha256_file(media),
        "size_bytes": os.path.getsize(media),
        "anonymized": bool(anonymize),
    }

    # ---- ffprobe ----
    probe, err = probe_streams(ffprobe, media)
    if probe is None:
        _add_check(res, "preflight", "SKIP", "PROBE_FAILED",
                   "ffprobe 读取失败：%s" % redact_text(err, anonymize, [media]))
        _finalize(res, res["checks"])
        return res
    vst, ast = pick_streams(probe)
    fmt = probe.get("format", {}) or {}
    video_required = bool(expected.get("video_required", True))
    audio_required = bool(expected.get("audio_required", True))

    if vst is None and video_required:
        _add_check(res, "video_stream", "FAIL", "NO_VIDEO_STREAM", "缺少视频流（expected.video_required=true）")
        _finalize(res, res["checks"])
        return res

    # ---- 视频逐帧 PTS ----
    frame_probe, err = probe_video_frames(ffprobe, media) if vst is not None else (None, "")
    if vst is not None and frame_probe is None:
        _add_check(res, "preflight", "SKIP", "PROBE_FAILED",
                   "ffprobe 逐帧读取失败：%s" % redact_text(err, anonymize, [media]))
        _finalize(res, res["checks"])
        return res
    pts, pkt_dur, missing_pts, last_dur_source = extract_frame_pts(frame_probe) if frame_probe else ([], [], 0, "missing")
    if vst is not None and not pts:
        _add_check(res, "preflight", "SKIP", "DECODE_FAILED", "视频无可用逐帧 PTS（帧数 0）")
        _finalize(res, res["checks"])
        return res

    raw = b""
    decoded_n = 0
    if vst is not None:
        raw, decoded_n, err = decode_video_small(ffmpeg, media)
        if raw is None:
            _add_check(res, "preflight", "SKIP", "DECODE_FAILED",
                       "ffmpeg 视频解码失败：%s" % redact_text(err, anonymize, [media]))
            _finalize(res, res["checks"])
            return res
        if decoded_n != len(pts):
            _add_check(res, "preflight", "MANUAL", "DECODE_FRAME_COUNT_MISMATCH",
                       "ffmpeg 透传解码帧数 %d 与 ffprobe 逐帧数 %d 不一致，需人工检查" % (decoded_n, len(pts)))
            res["video"]["decoded_frames"] = decoded_n
            _finalize(res, res["checks"])
            return res

    # ---- 容器/流基础事实 ----
    v_width = vst.get("width") if vst else None
    v_height = vst.get("height") if vst else None
    rotation = stream_rotation(vst) if vst else 0.0
    if vst and abs(rotation) % 180 == 90:
        disp_w, disp_h = v_height, v_width
    else:
        disp_w, disp_h = v_width, v_height
    v_r_fps = parse_ratio(vst.get("r_frame_rate")) if vst else None
    v_avg_fps = parse_ratio(vst.get("avg_frame_rate")) if vst else None
    v_start = float(vst.get("start_time", 0.0)) if vst and vst.get("start_time") not in (None, "N/A") else None
    a_start = float(ast.get("start_time", 0.0)) if ast and ast.get("start_time") not in (None, "N/A") else None
    fmt_start = float(fmt.get("start_time", 0.0)) if fmt.get("start_time") not in (None, "N/A") else None
    fmt_dur = float(fmt.get("duration")) if fmt.get("duration") not in (None, "N/A") else None

    audio_dec = None
    audio_err = ""
    if ast is not None:
        audio_dec, audio_err = decode_audio(ffmpeg, media)
        if audio_dec is None:
            _add_check(res, "audio_decode", "SKIP", "AUDIO_DECODE_FAILED",
                       "ffmpeg 音频解码失败：%s" % redact_text(audio_err, anonymize, [media]))
            audio_dec = None
    elif audio_required:
        _add_check(res, "audio_stream", "FAIL", "NO_AUDIO_STREAM",
                   "缺少音轨（expected.audio_required=true）")
    else:
        _add_check(res, "audio_stream", "NOTE", "NO_AUDIO_STREAM_OPTIONAL",
                   "无音轨；expected.audio_required=false，按无音轨样本处理")

    res["container"] = {
        "format_name": fmt.get("format_name"),
        "format_start_time_s": r6(fmt_start),
        "format_duration_s": r6(fmt_dur),
        "size_bytes": int(fmt["size"]) if fmt.get("size") not in (None, "N/A") else res["media"]["size_bytes"],
        "bit_rate": int(fmt["bit_rate"]) if fmt.get("bit_rate") not in (None, "N/A") else None,
    }

    # ---- 逐帧时间分析 ----
    timing = None
    if vst is not None:
        timing = analyze_frame_timing(
            pts, pkt_dur, tol["vfr_irregular_fraction"], tol["frame_gap_factor"], last_dur_source)
        video_end = pts[-1] + timing["display_durations"][-1]
        video_dur = video_end - pts[0]
        # P01：保留旧口径（末帧显示间隔一律取中位数）的画面结束时间作对照，便于区分媒体异常与检查器误判。
        median_heuristic_end = pts[-1] + timing["median_delta"]
        res["video"] = {
            "codec": vst.get("codec_name"),
            "profile": vst.get("profile"),
            "pix_fmt": vst.get("pix_fmt"),
            "width": v_width,
            "height": v_height,
            "display_width": disp_w,
            "display_height": disp_h,
            "rotation_deg": rotation,
            "r_frame_rate": vst.get("r_frame_rate"),
            "avg_frame_rate": vst.get("avg_frame_rate"),
            "r_fps": r3(v_r_fps),
            "avg_fps": r3(v_avg_fps),
            "time_base": vst.get("time_base"),
            "start_time_s": r6(v_start),
            "stream_duration_s": r6(float(vst["duration"])) if vst.get("duration") not in (None, "N/A") else None,
            "declared_nb_frames": int(vst["nb_frames"]) if vst.get("nb_frames") not in (None, "N/A") else None,
            "actual_frames": len(pts),
            "frames_missing_pts": missing_pts,
            "first_pts_s": r6(pts[0]),
            "last_pts_s": r6(pts[-1]),
            "video_end_s": r6(video_end),
            "video_end_median_heuristic_s": r6(median_heuristic_end),
            "last_frame_duration_ms": r2(timing["last_frame_duration"] * 1000.0) if timing["last_frame_duration"] is not None else None,
            "last_frame_duration_source": timing["last_frame_duration_source"],
            "video_end_heuristic_diff_ms": r2((video_end - median_heuristic_end) * 1000.0),
            "video_duration_s": r6(video_dur),
            "effective_fps": r3((len(pts) - 1) / (pts[-1] - pts[0])) if len(pts) > 1 and pts[-1] > pts[0] else None,
            "median_frame_delta_ms": r2(timing["median_delta"] * 1000.0),
            "delta_min_ms": r2(timing["delta_min"] * 1000.0) if timing["delta_min"] is not None else None,
            "delta_max_ms": r2(timing["delta_max"] * 1000.0) if timing["delta_max"] is not None else None,
            "irregular_frame_count": timing["irregular_count"],
            "irregular_fraction": round(timing["irregular_fraction"], 4),
            "vfr_detected": timing["vfr_detected"],
            "long_gap_count": timing["long_gap_count"],
            "short_gap_count": timing["short_gap_count"],
            "non_monotonic_count": timing["non_monotonic_count"],
            "max_gap_ms": timing["max_gap_ms"],
            "missing_frames_est": timing["missing_frames_est"],
            "distinct_delta_clusters_ms": timing["distinct_delta_clusters_ms"][:24],
        }
        res["irregular_frames"] = timing["irregular"]
    else:
        video_end = None

    # ---- 音频基础事实 ----
    audio_end = None
    audio_dur_dec = None
    a_packets = None
    if ast is not None:
        a_packets, _ = probe_audio_packets(ffprobe, media)
        if audio_dec is not None:
            audio_dur_dec = len(audio_dec) / float(AUDIO_RATE)
            audio_end = (a_start if a_start is not None else 0.0) + audio_dur_dec
        res["audio"] = {
            "codec": ast.get("codec_name"),
            "sample_rate": int(ast["sample_rate"]) if ast.get("sample_rate") not in (None, "N/A") else None,
            "channels": ast.get("channels"),
            "start_time_s": r6(a_start),
            "stream_duration_s": r6(float(ast["duration"])) if ast.get("duration") not in (None, "N/A") else None,
            "declared_nb_frames": int(ast["nb_frames"]) if ast.get("nb_frames") not in (None, "N/A") else None,
            "packets": a_packets,
            "decoded_duration_s": r6(audio_dur_dec),
            "decoded_end_s": r6(audio_end),
            "decode_rate_hz": AUDIO_RATE,
        }
    else:
        res["audio"] = {"codec": None, "present": False}

    tail_diff_ms = None
    if video_end is not None and audio_end is not None:
        tail_diff_ms = (audio_end - video_end) * 1000.0
    av_start_diff_ms = None
    if v_start is not None and a_start is not None:
        av_start_diff_ms = (a_start - v_start) * 1000.0
    res["container"]["video_end_s"] = r6(video_end)
    res["container"]["audio_end_s"] = r6(audio_end)
    res["container"]["tail_diff_ms"] = r2(tail_diff_ms)
    res["container"]["av_start_diff_ms"] = r2(av_start_diff_ms)

    checks = res["checks"]

    # ---- 结构检查：画幅 ----
    if vst is not None:
        exp_w, exp_h = expected.get("width"), expected.get("height")
        exp_aspect = expected.get("aspect")
        aspect_ok = True
        detail_parts = []
        if exp_w and exp_h:
            if int(exp_w) != int(v_width) or int(exp_h) != int(v_height):
                aspect_ok = False
            detail_parts.append("期望 %sx%s，实际编码 %sx%s（显示 %sx%s，旋转 %s°）" % (
                exp_w, exp_h, v_width, v_height, disp_w, disp_h, rotation))
        elif exp_aspect:
            try:
                aw, ah = [float(v) for v in str(exp_aspect).split(":")]
                if abs((disp_w / float(disp_h)) - (aw / ah)) > 0.02:
                    aspect_ok = False
            except Exception:
                pass
            detail_parts.append("期望画幅 %s，实际显示 %sx%s" % (exp_aspect, disp_w, disp_h))
        if exp_w or exp_aspect:
            _add_check(res, "aspect", "PASS" if aspect_ok else "FAIL",
                       "ASPECT" if aspect_ok else "ASPECT_MISMATCH", "；".join(detail_parts))

    # ---- 结构检查：帧间隔 / VFR ----
    if timing is not None:
        frame_timing = expected.get("frame_timing", "cfr_required")
        allow_gaps = bool(expected.get("allow_frame_gaps", False))
        metrics = {
            "actual_frames": timing["frame_count"],
            "median_frame_delta_ms": r2(timing["median_delta"] * 1000.0),
            "irregular_count": timing["irregular_count"],
            "irregular_fraction": round(timing["irregular_fraction"], 4),
            "vfr_detected": timing["vfr_detected"],
            "long_gap_count": timing["long_gap_count"],
            "short_gap_count": timing["short_gap_count"],
            "max_gap_ms": timing["max_gap_ms"],
            "missing_frames_est": timing["missing_frames_est"],
            "distinct_delta_clusters_ms": timing["distinct_delta_clusters_ms"][:24],
        }
        if timing["non_monotonic_count"] > 0:
            _add_check(res, "frame_timing", "FAIL", "FRAME_GAP",
                       "PTS 非单调/重复 %d 处（首处帧 %d，PTS %.4fs）" % (
                           timing["non_monotonic_count"],
                           next(x["frame_index"] for x in timing["irregular"] if x["kind"] == "non_monotonic"),
                           next(x["pts_s"] for x in timing["irregular"] if x["kind"] == "non_monotonic")),
                       metrics)
        elif timing["vfr_detected"]:
            detail = "检出可变帧间隔：%d/%d 个间隔异常（%.1f%%），中位间隔 %.2f ms，分布簇 %s ms" % (
                timing["irregular_count"], max(1, timing["frame_count"] - 1),
                100.0 * timing["irregular_fraction"], timing["median_delta"] * 1000.0,
                timing["distinct_delta_clusters_ms"][:8])
            if frame_timing == "vfr_allowed":
                _add_check(res, "frame_timing", "NOTE", "VFR_ALLOWED",
                           detail + "；case 声明 vfr_allowed，仅记录不判失败", metrics)
            else:
                _add_check(res, "frame_timing", "FAIL", "VFR",
                           detail + "；expected.frame_timing=cfr_required（边界按实际 PTS 校验，不按帧序号/固定 30 推断）",
                           metrics)
        elif timing["irregular_count"] > 0:
            first = timing["irregular"][0]
            detail = "帧间隔异常 %d 处（长间隔 %d、短间隔 %d，估计缺帧 %d），首处帧 %d PTS %.4fs 间隔 %.2f ms（中位 %.2f ms）" % (
                timing["irregular_count"], timing["long_gap_count"], timing["short_gap_count"],
                timing["missing_frames_est"], first["frame_index"], first["pts_s"],
                first["delta_ms"], first["median_delta_ms"])
            if allow_gaps:
                _add_check(res, "frame_timing", "NOTE", "FRAME_GAP_ALLOWED",
                           detail + "；case 声明 allow_frame_gaps，仅记录", metrics)
            else:
                _add_check(res, "frame_timing", "FAIL", "FRAME_GAP", detail, metrics)
        else:
            _add_check(res, "frame_timing", "PASS", "FRAME_TIMING",
                       "共 %d 帧，逐帧 PTS 间隔规则（中位 %.2f ms，无 VFR、无缺口）" % (
                           timing["frame_count"], timing["median_delta"] * 1000.0), metrics)
        declared = res["video"].get("declared_nb_frames")
        if declared is not None and declared != len(pts):
            _add_check(res, "declared_nb_frames", "NOTE", "NB_FRAMES_DECLARED_MISMATCH",
                       "流声明 nb_frames=%s，逐帧实测=%d" % (declared, len(pts)))

    # ---- 结构检查：时长 / 截断 ----
    exp_dur = expected.get("duration_s")
    res["expected_duration_s"] = float(exp_dur) if exp_dur is not None else None
    dur_tol_ms = max(float(tol["duration_tolerance_ms"]), 2.0 * (timing["median_delta"] * 1000.0 if timing else 0.0))
    if exp_dur is None:
        _add_check(res, "duration", "SKIP", "DURATION_NO_BASELINE",
                   "case 未声明 expected.duration_s，跳过时长/截断检查", affects_verdict=False)
    else:
        exp_dur = float(exp_dur)
        parts = []
        bad_short = []
        bad_long = []
        if video_end is not None:
            dv = (video_end - exp_dur) * 1000.0
            parts.append("画面显示结束 %.4fs（差 %+.1f ms）" % (video_end, dv))
            if dv < -dur_tol_ms:
                bad_short.append("画面短 %.1f ms" % (-dv))
            elif dv > dur_tol_ms:
                bad_long.append("画面长 %.1f ms" % dv)
        if audio_end is not None:
            da = (audio_end - exp_dur) * 1000.0
            parts.append("音频解码结束 %.4fs（差 %+.1f ms）" % (audio_end, da))
            if da < -dur_tol_ms:
                bad_short.append("音频短 %.1f ms" % (-da))
            elif da > dur_tol_ms:
                bad_long.append("音频长 %.1f ms" % da)
        if fmt_dur is not None:
            df = (fmt_dur - exp_dur) * 1000.0
            parts.append("容器时长 %.4fs（差 %+.1f ms）" % (fmt_dur, df))
        detail = "期望 %.4fs，容差 ±%.1f ms；%s" % (exp_dur, dur_tol_ms, "；".join(parts))
        metrics = {
            "expected_duration_s": exp_dur,
            "video_end_s": r6(video_end),
            "audio_end_s": r6(audio_end),
            "format_duration_s": r6(fmt_dur),
            "tolerance_ms": r2(dur_tol_ms),
        }
        if bad_short:
            _add_check(res, "duration", "FAIL", "TRUNCATED", "截断：" + "、".join(bad_short) + "；" + detail, metrics)
        elif bad_long:
            _add_check(res, "duration", "FAIL", "DURATION_MISMATCH", "超长：" + "、".join(bad_long) + "；" + detail, metrics)
        else:
            _add_check(res, "duration", "PASS", "DURATION", detail, metrics)

    # ---- 结构检查：音视频流尾长差 ----
    if tail_diff_ms is None:
        if vst is not None and ast is not None and audio_dec is None:
            pass  # 已有 AUDIO_DECODE_FAILED
        else:
            _add_check(res, "tail", "SKIP", "TAIL_NO_BASELINE",
                       "缺少视频或音频流，无法比较尾长差", affects_verdict=False)
    else:
        tail_tol = float(tol["tail_diff_tolerance_ms"])
        detail = "音视频尾长差（音频解码结束 − 画面显示结束）= %+.1f ms（容差 ±%.1f ms）；画面结束 %.4fs，音频结束 %.4fs" % (
            tail_diff_ms, tail_tol, video_end, audio_end)
        metrics = {"tail_diff_ms": r2(tail_diff_ms), "tolerance_ms": tail_tol}
        if abs(tail_diff_ms) <= tail_tol:
            _add_check(res, "tail", "PASS", "TAIL", detail, metrics)
        elif tail_diff_ms > 0 and tol.get("designed_tail_audio"):
            _add_check(res, "tail", "NOTE", "TAIL_DESIGNED",
                       detail + "；case 声明 designed_tail_audio=true，按设计尾音处理（需人工确认尾音内容）", metrics)
        else:
            if tail_diff_ms > 0:
                why = "音频比画面长 %.1f ms；case 未声明 designed_tail_audio，先查是否设计了尾音" % tail_diff_ms
            else:
                why = "画面比音频长 %.1f ms" % (-tail_diff_ms)
            _add_check(res, "tail", "FAIL", "TAIL_MISMATCH", why + "；" + detail, metrics)

    # ---- 画面事件 / 遮罩 / 时间码 ----
    content_kind = case.get("content_kind")
    synthetic_ok = content_kind == "synthetic_marked"
    events = case.get("events", []) or []
    masks = case.get("mask_regions", []) or []
    labels = None
    means = None
    refs = []
    if timing is not None and synthetic_ok and (events or masks):
        main_color = expected.get("main_color") or case.get("main_color")
        if main_color is None:
            # 默认按历史主片样本深蓝底
            main_color = [22, 48, 110]
        refs.append(("main", tuple(float(v) for v in main_color)))
        for ev in events:
            if ev.get("color") is not None:
                refs.append((ev["clip"], tuple(float(v) for v in ev["color"])))
            for fc in ev.get("forbidden_colors", []) or []:
                refs.append((fc["label"], tuple(float(v) for v in fc["rgb"])))
        means = frame_mean_rgb(raw, decoded_n)
        labels = classify_labels(means, refs, float(tol["color_tolerance"]))

    # 事件边界
    color_tol = float(tol["color_tolerance"])
    event_windows = {}
    for ev in events:
        eid = ev.get("id", ev.get("clip", "event"))
        clip = ev.get("clip")
        ew = _expected_window(ev, speed, trim_start)
        ev_res = {
            "id": eid, "kind": ev.get("kind", "picture_replacement"), "clip": clip,
            "fit": ev.get("fit"), "color": ev.get("color"),
            "supplement_source_start_s": ev.get("supplement_source_start_s"),
            "expected_window_s": [r6(ew[0]), r6(ew[1])] if ew else None,
            "status": None, "codes": [],
            "actual_start_s": None, "actual_end_s": None,
            "start_delta_ms": None, "end_delta_ms": None,
            "start_delta_frames": None, "end_delta_frames": None,
            "start_tolerance_ms": None, "end_tolerance_ms": None,
            "frame_count": 0, "boundary_frames": [],
        }
        event_windows[eid] = ew
        res["events"].append(ev_res)
        if ew is None:
            ev_res["status"] = "MANUAL"
            ev_res["codes"].append("EVENT_NO_EXPECTED_WINDOW")
            _add_check(res, "event:%s" % eid, "MANUAL", "EVENT_NO_EXPECTED_WINDOW",
                       "事件 %s 未给出预期时间窗，需人工核验" % eid)
            continue
        if not synthetic_ok or ev.get("verification") == "manual":
            ev_res["status"] = "MANUAL"
            ev_res["codes"].append("EVENT_MANUAL")
            _add_check(res, "event:%s" % eid, "MANUAL", "EVENT_MANUAL",
                       "事件 %s：content_kind=%s / verification=%s，纯色自动边界判定不适用，画面含义与边界需人工核验"
                       % (eid, content_kind, ev.get("verification", "auto")), {"expected_window_s": ev_res["expected_window_s"]})
            continue
        if labels is None or clip not in [r[0] for r in refs]:
            ev_res["status"] = "MANUAL"
            ev_res["codes"].append("EVENT_MANUAL")
            _add_check(res, "event:%s" % eid, "MANUAL", "EVENT_MANUAL",
                       "事件 %s 缺少可用的合成颜色标记（clip=%s），需人工核验" % (eid, clip))
            continue
        idxs = [i for i, l in enumerate(labels) if l == clip]
        segs = [s for s in label_segments(labels) if s["label"] == clip]
        if not idxs:
            ev_res["status"] = "FAIL"
            ev_res["codes"].append("EVENT_NOT_FOUND")
            _add_check(res, "event:%s" % eid, "FAIL", "EVENT_NOT_FOUND",
                       "事件 %s：在成片中未检出标记色 %s 的画面（期望窗 %s）" % (
                           eid, clip, ev_res["expected_window_s"]), {"expected_window_s": ev_res["expected_window_s"]})
            continue
        seg = max(segs, key=lambda s: s["count"])
        first, last = seg["first"], seg["last"]
        actual_start = pts[first]
        actual_end = pts[last + 1] if last + 1 < len(pts) else pts[last] + timing["display_durations"][last]
        start_interval = (pts[first + 1] - pts[first]) if first + 1 < len(pts) else timing["display_durations"][first]
        end_interval = (pts[last + 1] - pts[last]) if last + 1 < len(pts) else timing["display_durations"][last]
        cap = 1.5 * timing["median_delta"]
        start_interval_c = min(start_interval, cap) if cap > 0 else start_interval
        end_interval_c = min(end_interval, cap) if cap > 0 else end_interval
        tol_frames = float(tol["video_boundary_frames"])
        start_tol_ms = tol_frames * start_interval_c * 1000.0
        end_tol_ms = tol_frames * end_interval_c * 1000.0
        start_delta_ms = (actual_start - ew[0]) * 1000.0
        end_delta_ms = (actual_end - ew[1]) * 1000.0
        ev_res.update({
            "actual_start_s": r6(actual_start), "actual_end_s": r6(actual_end),
            "start_delta_ms": r2(start_delta_ms), "end_delta_ms": r2(end_delta_ms),
            "start_delta_frames": round(start_delta_ms / (start_interval_c * 1000.0), 3) if start_interval_c > 0 else None,
            "end_delta_frames": round(end_delta_ms / (end_interval_c * 1000.0), 3) if end_interval_c > 0 else None,
            "start_tolerance_ms": r2(start_tol_ms), "end_tolerance_ms": r2(end_tol_ms),
            "frame_count": seg["count"],
        })
        bframes = [
            {"boundary": "start", "expected_time_s": r6(ew[0]), "actual_time_s": r6(actual_start),
             "delta_ms": r2(start_delta_ms), "delta_frames": ev_res["start_delta_frames"],
             "tolerance_ms": r2(start_tol_ms), "local_frame_interval_ms": r2(start_interval_c * 1000.0),
             "idx_before": first - 1, "idx_boundary": first, "idx_after": first + 1,
             "pts_before_s": r6(pts[first - 1]) if first - 1 >= 0 else None,
             "pts_boundary_s": r6(pts[first]), "pts_after_s": r6(pts[first + 1]) if first + 1 < len(pts) else None},
            {"boundary": "end", "expected_time_s": r6(ew[1]), "actual_time_s": r6(actual_end),
             "delta_ms": r2(end_delta_ms), "delta_frames": ev_res["end_delta_frames"],
             "tolerance_ms": r2(end_tol_ms), "local_frame_interval_ms": r2(end_interval_c * 1000.0),
             "idx_before": last - 1, "idx_boundary": last, "idx_after": last + 1,
             "pts_before_s": r6(pts[last - 1]) if last - 1 >= 0 else None,
             "pts_boundary_s": r6(pts[last]), "pts_after_s": r6(pts[last + 1]) if last + 1 < len(pts) else None},
        ]
        ev_res["boundary_frames"] = bframes
        for bf in bframes:
            bf["ok"] = abs(bf["delta_ms"]) <= bf["tolerance_ms"] + 1e-6
        boundary_ok = all(bf["ok"] for bf in bframes) and len(segs) == 1
        metrics = {
            "expected_window_s": ev_res["expected_window_s"],
            "actual_window_s": [ev_res["actual_start_s"], ev_res["actual_end_s"]],
            "start_delta_ms": ev_res["start_delta_ms"], "end_delta_ms": ev_res["end_delta_ms"],
            "start_delta_frames": ev_res["start_delta_frames"], "end_delta_frames": ev_res["end_delta_frames"],
            "start_tolerance_ms": ev_res["start_tolerance_ms"], "end_tolerance_ms": ev_res["end_tolerance_ms"],
            "frame_count": seg["count"], "segments": len(segs),
        }
        if len(segs) > 1:
            ev_res["codes"].append("EVENT_SPLIT")
            _add_check(res, "event:%s" % eid, "FAIL", "EVENT_SPLIT",
                       "事件 %s：标记色 %s 被分成 %d 段（%s），边界不唯一" % (
                           eid, clip, len(segs), ["%d-%d" % (s["first"], s["last"]) for s in segs]), metrics)
        if not boundary_ok:
            ev_res["status"] = "FAIL"
            ev_res["codes"].append("VIDEO_BOUNDARY")
            _add_check(res, "event:%s" % eid, "FAIL", "VIDEO_BOUNDARY",
                       "事件 %s（%s）：期望窗 [%.4f, %.4f]s，实际 [%.4f, %.4f]s；起点偏差 %+.2f ms（%+.2f 帧，容差 %.2f ms），终点偏差 %+.2f ms（%+.2f 帧，容差 %.2f ms）"
                       % (eid, clip, ew[0], ew[1], actual_start, actual_end,
                          start_delta_ms, ev_res["start_delta_frames"] or 0.0, start_tol_ms,
                          end_delta_ms, ev_res["end_delta_frames"] or 0.0, end_tol_ms), metrics)
        elif ev_res["status"] is None:
            ev_res["status"] = "PASS"
            _add_check(res, "event:%s" % eid, "PASS", "EVENT_BOUNDARY",
                       "事件 %s（%s）：期望窗 [%.4f, %.4f]s，实际 [%.4f, %.4f]s；起点偏差 %+.2f ms（%+.2f 帧 ≤ 容差 %.2f ms），终点偏差 %+.2f ms（%+.2f 帧 ≤ 容差 %.2f ms）；%d 帧"
                       % (eid, clip, ew[0], ew[1], actual_start, actual_end,
                          start_delta_ms, ev_res["start_delta_frames"] or 0.0, start_tol_ms,
                          end_delta_ms, ev_res["end_delta_frames"] or 0.0, end_tol_ms, seg["count"]), metrics)

        # 补充片源起点 / 时间码（防止播放器重复加起点）
        tc = ev.get("timecode")
        if tc:
            tc_res = {
                "event_id": eid, "type": tc.get("type", "sweep_bar_x"),
                "expected_source_start_s": tc.get("expected_source_start_s"),
                "source_duration_s": tc.get("source_duration_s"),
                "frames_measured": 0, "mean_residual_ms": None, "max_abs_residual_ms": None,
                "mean_abs_residual_ms": None, "status": None, "residuals": [],
            }
            res["timecode"].append(tc_res)
            T = float(tc.get("source_duration_s", 3.0))
            bw = float(tc.get("bar_width_px", 24))
            sw = float(tc.get("source_width_px", 640))
            src_start = float(tc.get("expected_source_start_s", 0.0))
            ev_speed = float(ev.get("speed", speed))
            mask_regions = [m for m in masks if m.get("check") != "manual"]
            excl = [(m["l"], m["t"], m["r"], m["b"]) for m in mask_regions if m.get("check") == "presence_synthetic"]
            residuals = []
            for i in range(first, last + 1):
                cx, nwhite = bar_centroid_x(raw, i, exclude_regions=excl)
                if cx is None or nwhite < 3:
                    continue
                t_est = ((cx - 0.5 * bw / sw) / (1.0 - bw / sw)) * T
                t_exp = src_start + (pts[i] - ew[0]) * ev_speed
                residuals.append((i, r2(pts[i]), r2(t_est), r2(t_exp), r2((t_est - t_exp) * 1000.0)))
            if residuals:
                vals = [x[4] for x in residuals]
                mean_res = sum(vals) / len(vals)
                mean_abs = sum(abs(v) for v in vals) / len(vals)
                max_abs = max(abs(v) for v in vals)
                tc_res.update({
                    "frames_measured": len(vals), "mean_residual_ms": r2(mean_res),
                    "mean_abs_residual_ms": r2(mean_abs), "max_abs_residual_ms": r2(max_abs),
                    "residuals": residuals[:8] + residuals[-4:] if len(residuals) > 12 else residuals,
                })
                tc_tol = float(tc.get("max_abs_residual_ms", tol["timecode_max_abs_residual_ms"]))
                tc_ok = mean_abs <= tc_tol and max_abs <= 3.0 * tc_tol
                if tc_ok:
                    tc_res["status"] = "PASS"
                    _add_check(res, "timecode:%s" % eid, "PASS", "TIMECODE",
                               "事件 %s 扫掠条反推补充片源时间：%d 帧，平均残差 %+.2f ms，平均绝对残差 %.2f ms（≤ %.1f ms），最大绝对残差 %.2f ms（≤ 3×容差 %.1f ms）；期望源起点 %.3fs"
                               % (eid, len(vals), mean_res, mean_abs, tc_tol, max_abs, 3.0 * tc_tol, src_start))
                else:
                    tc_res["status"] = "FAIL"
                    _add_check(res, "timecode:%s" % eid, "FAIL", "TIMECODE_MISMATCH",
                               "事件 %s 扫掠条反推补充片源时间偏离：平均残差 %+.2f ms，平均绝对残差 %.2f ms，最大 %.2f ms（容差 %.1f ms）；期望源起点 %.3fs（疑似重复加起点或忽略起点）"
                               % (eid, mean_res, mean_abs, max_abs, tc_tol, src_start))
            else:
                tc_res["status"] = "FAIL"
                _add_check(res, "timecode:%s" % eid, "FAIL", "TIMECODE_MISMATCH",
                           "事件 %s 未能在补充画面中定位白色扫掠条（无法反推源起点）" % eid)
            # 前后标记颜色：期望窗内不得出现 pre/post 标记色
            forbidden = ev.get("forbidden_colors", []) or []
            if forbidden and labels is not None:
                flabels = {fc["label"] for fc in forbidden}
                bad = [(i, labels[i]) for i in range(len(pts)) if ew[0] - 1e-6 <= pts[i] < ew[1] - 1e-6 and labels[i] in flabels]
                if bad:
                    first_i = bad[0][0]
                    last_i = bad[-1][0]
                    _add_check(res, "markers:%s" % eid, "FAIL", "START_MARKER_VIOLATION",
                               "事件 %s 期望窗 [%.3f, %.3f)s 内出现补充片前后标记色 %d 帧（帧 %d–%d，首帧 PTS %.4fs，标记=%s）；疑似重复加起点或忽略起点"
                               % (eid, ew[0], ew[1], len(bad), first_i, last_i, pts[first_i], bad[0][1]),
                               {"violating_frames": [i for i, _ in bad][:64], "count": len(bad)})
                else:
                    _add_check(res, "markers:%s" % eid, "PASS", "START_MARKERS",
                               "事件 %s 期望窗内未出现 pre/post 标记色（%s）" % (eid, sorted(flabels)))

    # 遮罩区域检查
    for m in masks:
        mid = m.get("id", "mask")
        mclip = m.get("clip", "main")
        region = [float(m["l"]), float(m["t"]), float(m["r"]), float(m["b"])]
        mres = {
            "id": mid, "clip": mclip, "region": [round(v, 4) for v in region],
            "mode": m.get("mode", "MOSAIC"), "check": m.get("check", "manual"),
            "absence_check": bool(m.get("absence_check", False)),
            "status": None, "presence": None, "absence": None, "codes": [],
        }
        res["masks"].append(mres)
        if not synthetic_ok or m.get("check") == "manual":
            mres["status"] = "MANUAL"
            mres["codes"].append("MASK_MANUAL")
            _add_check(res, "mask:%s" % mid, "MANUAL", "MASK_MANUAL",
                       "遮罩 %s（%s，区域 l=%.3f t=%.3f r=%.3f b=%.3f，%s）：content_kind=%s / check=%s，遮罩是否存在与覆盖内容需人工核验"
                       % (mid, mclip, region[0], region[1], region[2], region[3], m.get("mode", "MOSAIC"),
                          content_kind, m.get("check", "manual")))
            continue
        if labels is None:
            mres["status"] = "MANUAL"
            mres["codes"].append("MASK_MANUAL")
            _add_check(res, "mask:%s" % mid, "MANUAL", "MASK_MANUAL", "遮罩 %s 缺少帧分类结果，需人工核验" % mid)
            continue
        owner_idx = [i for i, l in enumerate(labels) if l == mclip]
        min_gray = float(m.get("min_gray_frac", tol["mask_min_gray_frac"]))
        min_edge = float(m.get("min_edge", tol["mask_min_edge"]))
        if not owner_idx:
            mres["status"] = "FAIL"
            mres["codes"].append("MASK_OWNER_NOT_FOUND")
            _add_check(res, "mask:%s" % mid, "FAIL", "MASK_OWNER_NOT_FOUND",
                       "遮罩 %s 所属片段 %s 未在成片中检出，无法核验遮罩" % (mid, mclip))
            continue
        sample_idx = sorted({owner_idx[int(round(k * (len(owner_idx) - 1) / 8.0))] for k in range(9)}) if len(owner_idx) > 9 else owner_idx
        pmetrics = [region_metrics(raw, i, region) for i in sample_idx]
        pmetrics = [x for x in pmetrics if x]
        med_gray = statistics.median(x["gray_frac"] for x in pmetrics)
        med_edge = statistics.median(x["edge_energy"] for x in pmetrics)
        presence_ok = med_gray >= min_gray and med_edge >= min_edge
        mres["presence"] = {
            "frames_sampled": len(pmetrics), "median_gray_frac": med_gray, "median_edge_energy": med_edge,
            "min_gray_frac": min(x["gray_frac"] for x in pmetrics), "min_edge_energy": min(x["edge_energy"] for x in pmetrics),
            "threshold_gray_frac": min_gray, "threshold_edge": min_edge,
            "sample_frames": sample_idx[:12], "ok": presence_ok,
        }
        all_ok = presence_ok
        if not presence_ok:
            mres["codes"].append("MASK_MISSING")
            _add_check(res, "mask:%s" % mid, "FAIL", "MASK_MISSING",
                       "遮罩 %s（片段 %s，区域 %s）：存在性检查未过，中位 gray_frac=%.3f（需 ≥%.2f）、edge=%.2f（需 ≥%.1f）"
                       % (mid, mclip, mres["region"], med_gray, min_gray, med_edge, min_edge),
                       mres["presence"])
        if m.get("absence_check"):
            non_owner = [i for i, l in enumerate(labels) if l != mclip]
            ametrics = []
            if non_owner:
                asample = sorted({non_owner[int(round(k * (len(non_owner) - 1) / 11.0))] for k in range(12)}) if len(non_owner) > 12 else non_owner
                ametrics = [x for x in (region_metrics(raw, i, region) for i in asample) if x]
            if ametrics:
                ag = statistics.median(x["gray_frac"] for x in ametrics)
                ae = statistics.median(x["edge_energy"] for x in ametrics)
                abs_ok = ag <= float(tol["mask_absence_max_gray_frac"]) and ae <= float(tol["mask_absence_max_edge"])
                mres["absence"] = {
                    "frames_sampled": len(ametrics), "median_gray_frac": ag, "median_edge_energy": ae,
                    "threshold_gray_frac": float(tol["mask_absence_max_gray_frac"]),
                    "threshold_edge": float(tol["mask_absence_max_edge"]), "ok": abs_ok,
                }
                all_ok = all_ok and abs_ok
                if not abs_ok:
                    mres["codes"].append("MASK_LEAK_TO_OTHER_CLIP")
                    _add_check(res, "mask:%s" % mid, "FAIL", "MASK_LEAK_TO_OTHER_CLIP",
                               "遮罩 %s 在非所属片段帧上仍出现：中位 gray_frac=%.3f、edge=%.2f" % (mid, ag, ae),
                               mres["absence"])
        if presence_ok:
            mres["status"] = "PASS" if all_ok else "FAIL"
            extra = ""
            if mres["absence"]:
                extra = "；非所属片段帧上未见遮罩（中位 gray_frac=%.3f、edge=%.2f）" % (
                    mres["absence"]["median_gray_frac"], mres["absence"]["median_edge_energy"])
            _add_check(res, "mask:%s" % mid, "PASS", "MASK_REGION",
                       "遮罩 %s（片段 %s，区域 %s）：存在性通过，中位 gray_frac=%.3f（≥%.2f）、edge=%.2f（≥%.1f）%s"
                       % (mid, mclip, mres["region"], med_gray, min_gray, med_edge, min_edge, extra),
                       mres["presence"])

    # ---- 音频检查 ----
    if ast is not None and audio_dec is not None:
        test_tone = case.get("test_tone", {}) or {}
        ref_cfg = case.get("reference", {}) or {}
        ref_audio = None
        ref_audio_path = None
        ref_err = ""
        rp = ref_cfg.get("audio_path") or ""
        if rp:
            rcands = [rp] if os.path.isabs(rp) else [
                os.path.join(ctx.get("root") or "", rp),
                os.path.join(os.path.dirname(os.path.abspath(str(case_path))), rp),
                os.path.abspath(rp),
            ]
            ref_audio_path = next((p for p in rcands if p and os.path.isfile(p)), None)
            if ref_audio_path:
                ref_audio, ref_err = decode_audio(ffmpeg, ref_audio_path)
                if ref_audio is None:
                    ref_err = redact_text(ref_err, anonymize, [ref_audio_path, rp])
                    ref_audio_path = None
            else:
                ref_err = "reference audio not found: %s" % (
                    ("<path>/" + os.path.basename(rp)) if anonymize else rp)
        ref_disp = None
        if ref_audio_path:
            if anonymize:
                ref_disp = "reference/%s_ref%s" % (res["case_id"], os.path.splitext(ref_audio_path)[1] or ".bin")
            else:
                ref_disp = ref_cfg["audio_path"]
            res["audio"]["reference"] = {
                "path": ref_disp, "sha256": sha256_file(ref_audio_path),
                "decoded_duration_s": r6(len(ref_audio) / float(AUDIO_RATE)),
            }
        elif rp:
            res["audio"]["reference"] = {"path": None, "error": ref_err}

        median_frame_ms = timing["median_delta"] * 1000.0 if timing else 33.333
        expected_offset = float(test_tone.get("expected_audio_offset_ms", 0.0))
        ref_threshold = float(test_tone.get("audio_offset_reference_threshold_ms", tol["audio_offset_reference_threshold_ms"]))
        drift_tol_ms = float(tol["audio_offset_drift_frames"]) * median_frame_ms
        audio_summary = {
            "expected_audio_offset_ms": expected_offset,
            "audio_offset_reference_threshold_ms": ref_threshold,
            "audio_offset_drift_tolerance_ms": r2(drift_tol_ms),
            "median_frame_interval_ms": r2(median_frame_ms),
        }
        res["audio"]["summary"] = audio_summary

        # (1) 测试音蜂鸣偏移（音频相对画面时间线的延迟）
        beep_times = test_tone.get("beep_source_times_s") or []
        beep_freq = test_tone.get("beep_hz")
        if not beep_freq or not beep_times:
            _add_check(res, "beep", "SKIP", "BEEP_NO_BASELINE",
                       "case 未声明 test_tone.beep_hz / beep_source_times_s，跳过提示音偏移检查", affects_verdict=True)
        else:
            beeps = []
            missing_beeps = []
            out_of_range = []
            for t_src in beep_times:
                t_src = float(t_src)
                t_nom = (t_src - trim_start) / speed
                if t_nom < 0.05 or audio_dur_dec is None or t_nom > audio_dur_dec - 0.15:
                    out_of_range.append(t_src)
                    continue
                det = beep_onset(audio_dec, AUDIO_RATE, t_nom, float(beep_freq),
                                 min_amp=float(tol["beep_min_amp"]))
                if not det.get("found"):
                    missing_beeps.append({"source_time_s": t_src, "expected_output_s": r3(t_nom), "max_amp": det.get("max_amp")})
                    continue
                offset_ms = (det["onset_s"] - t_nom) * 1000.0
                beeps.append({
                    "source_time_s": t_src, "expected_output_s": r3(t_nom),
                    "onset_s": r6(det["onset_s"]), "offset_ms": r2(offset_ms),
                    "drift_ms": r2(offset_ms - expected_offset), "max_amp": det["max_amp"],
                })
            beep_summary = {
                "beep_hz": float(beep_freq), "declared": len(beep_times), "measured": len(beeps),
                "missing": len(missing_beeps), "out_of_range": out_of_range,
                "mean_offset_ms": r2(sum(b["offset_ms"] for b in beeps) / len(beeps)) if beeps else None,
                "max_abs_offset_ms": r2(max(abs(b["offset_ms"]) for b in beeps)) if beeps else None,
                "max_abs_drift_ms": r2(max(abs(b["drift_ms"]) for b in beeps)) if beeps else None,
                "expected_offset_ms": expected_offset, "reference_threshold_ms": ref_threshold,
                "drift_tolerance_ms": r2(drift_tol_ms),
                "items": beeps, "missing_items": missing_beeps,
            }
            res["audio"]["beeps"] = beep_summary
            metrics = {k: beep_summary[k] for k in (
                "declared", "measured", "missing", "out_of_range", "mean_offset_ms", "max_abs_offset_ms",
                "max_abs_drift_ms", "expected_offset_ms", "reference_threshold_ms", "drift_tolerance_ms")}
            if missing_beeps:
                _add_check(res, "beep", "FAIL", "BEEP_MISSING",
                           "测试音 %s Hz 缺失 %d 个（源时间 %s s，期望输出 %s s）；已测 %d 个"
                           % (beep_freq, len(missing_beeps), [m["source_time_s"] for m in missing_beeps],
                              [m["expected_output_s"] for m in missing_beeps], len(beeps)), metrics)
            elif not beeps:
                _add_check(res, "beep", "SKIP", "BEEP_NO_BASELINE",
                           "所有声明的提示音都在媒体范围外（out_of_range=%s），无法测量" % out_of_range)
            else:
                abs_ok = beep_summary["max_abs_offset_ms"] <= ref_threshold
                drift_ok = beep_summary["max_abs_drift_ms"] <= drift_tol_ms
                detail = ("2 kHz 提示音偏移（实测起点 − 源时间/speed）：%d/%d 个，均值 %+.2f ms，最大绝对值 %.2f ms（参考阈值 ≤ %.1f ms），相对基线 %.2f ms 的最大漂移 %.2f ms（容差 ≤ %.2f ms = %.1f 帧 × %.2f ms）；范围外 %d 个"
                          % (len(beeps), len(beep_times), beep_summary["mean_offset_ms"], beep_summary["max_abs_offset_ms"],
                             ref_threshold, expected_offset, beep_summary["max_abs_drift_ms"], drift_tol_ms,
                             float(tol["audio_offset_drift_frames"]), median_frame_ms, len(out_of_range)))
                if abs_ok and drift_ok:
                    _add_check(res, "beep", "PASS", "BEEP_OFFSET", detail, metrics)
                else:
                    if not abs_ok:
                        _add_check(res, "beep", "FAIL", "AUDIO_BEEP_OFFSET", detail, metrics)
                    if not drift_ok:
                        _add_check(res, "beep", "FAIL", "AUDIO_BEEP_DRIFT", detail, metrics)

        # (2) 与参考原声的互相关对齐
        corr_windows = ref_cfg.get("correlation_windows_output_s") or []
        min_corr = float(ref_cfg.get("min_correlation", tol["min_correlation"]))
        max_lag_ms = float(tol["correlation_max_lag_ms"])
        if not ref_cfg.get("audio_path"):
            _add_check(res, "correlation", "SKIP", "CORR_NO_BASELINE",
                       "case 未提供 reference.audio_path，跳过原声对齐/连续性/泄漏的参考对比")
        elif ref_audio is None:
            _add_check(res, "correlation", "SKIP", "CORR_NO_BASELINE",
                       "参考音频无法解码：%s" % ref_err)
        elif abs(speed - 1.0) > 1e-9:
            _add_check(res, "correlation", "SKIP", "CORR_SPEED_NOT_1",
                       "speed=%.3f ≠ 1.0：atempo 改变波形，互相关对齐不适用；以 2 kHz 提示音偏移校验音频同步" % speed,
                       affects_verdict=False)
        elif not corr_windows:
            _add_check(res, "correlation", "SKIP", "CORR_NO_BASELINE",
                       "reference 未声明 correlation_windows_output_s，跳过互相关对齐")
        else:
            corr_items = []
            corr_fail_low = False
            corr_fail_drift = False
            for w in corr_windows:
                a, b = float(w[0]), float(w[1])
                res_c = best_lag_corr(audio_dec, ref_audio, AUDIO_RATE, a, b, trim_start + a * speed,
                                      max_lag_ms=max_lag_ms)
                if res_c is None:
                    corr_items.append({"window_s": [a, b], "error": "overlap_or_ref_range"})
                    continue
                lag = res_c["lag_ms"]
                drift = lag - expected_offset
                ok_corr = res_c["corr"] >= min_corr
                ok_drift = abs(drift) <= drift_tol_ms
                corr_fail_low = corr_fail_low or (not ok_corr)
                corr_fail_drift = corr_fail_drift or (not ok_drift)
                corr_items.append({
                    "window_s": [a, b], "ref_source_window_s": [round(trim_start + a * speed, 4), round(trim_start + b * speed, 4)],
                    "lag_ms": r2(lag), "corr": round(res_c["corr"], 5), "drift_ms": r2(drift),
                    "overlap_s": round(res_c["overlap_s"], 4), "ok_corr": ok_corr, "ok_drift": ok_drift,
                })
            valid = [c for c in corr_items if "corr" in c]
            if not valid:
                _add_check(res, "correlation", "SKIP", "CORR_NO_BASELINE",
                           "互相关窗口与参考音频范围无有效重叠：%s" % corr_items)
            else:
                corr_summary = {
                    "min_corr": min(c["corr"] for c in valid),
                    "lag_mean_ms": r2(sum(c["lag_ms"] for c in valid) / len(valid)),
                    "lag_drift_max_abs_ms": r2(max(abs(c["drift_ms"]) for c in valid)),
                    "expected_offset_ms": expected_offset, "drift_tolerance_ms": r2(drift_tol_ms),
                    "min_correlation": min_corr, "items": corr_items,
                }
                res["audio"]["correlation"] = corr_summary
                metrics = {k: corr_summary[k] for k in ("min_corr", "lag_mean_ms", "lag_drift_max_abs_ms",
                                                         "expected_offset_ms", "drift_tolerance_ms", "min_correlation")}
                detail = ("原声互相关（16 kHz 左声道，±%.0f ms，逐采样点细搜）：%d 窗，最小相关 %.5f（阈值 ≥ %.2f），平均延迟 %+.2f ms（基线 %.2f ms），最大漂移 %.2f ms（容差 ≤ %.2f ms）"
                          % (max_lag_ms, len(valid), corr_summary["min_corr"], min_corr, corr_summary["lag_mean_ms"],
                             expected_offset, corr_summary["lag_drift_max_abs_ms"], drift_tol_ms))
                if corr_fail_low:
                    _add_check(res, "correlation", "FAIL", "AUDIO_CORR_LOW", detail, metrics)
                if corr_fail_drift:
                    _add_check(res, "correlation", "FAIL", "AUDIO_CORR_DRIFT", detail, metrics)
                if not corr_fail_low and not corr_fail_drift:
                    _add_check(res, "correlation", "PASS", "AUDIO_CORRELATION", detail, metrics)

        # (3) 原声连续性 / 电平（RMS 与 50 ms 静音窗）
        cont_windows = ref_cfg.get("continuity_windows_output_s") or []
        if ref_audio is None:
            if ref_cfg.get("audio_path"):
                pass  # 已记录 CORR_NO_BASELINE（参考不可解码/未提供）
            else:
                _add_check(res, "continuity", "SKIP", "CONTINUITY_NO_BASELINE",
                           "未提供参考原声，跳过原声连续性/电平检查")
        elif not cont_windows:
            _add_check(res, "continuity", "SKIP", "CONTINUITY_NO_BASELINE",
                       "reference 未声明 continuity_windows_output_s，跳过原声连续性/电平检查")
        else:
            gain_tol = float(tol["audio_rms_gain_db"])
            cont_items = []
            gain_fail = False
            dropout_fail = False
            for w in cont_windows:
                a, b = float(w[0]), float(w[1])
                a_c = min(a, audio_dur_dec) if audio_dur_dec is not None else a
                b_c = min(b, audio_dur_dec) if audio_dur_dec is not None else b
                r_src0 = trim_start + a * speed
                r_src1 = trim_start + b * speed
                exp_r = rms(audio_dec, AUDIO_RATE, a_c, b_c)
                ref_r = rms(ref_audio, AUDIO_RATE, r_src0, r_src1)
                gain_db = 20.0 * math.log10(max(exp_r, 1e-9) / max(ref_r, 1e-9)) if ref_r > 1e-6 else None
                env_exp = envelope(audio_dec, AUDIO_RATE, a_c, b_c, 50.0)
                env_ref = envelope(ref_audio, AUDIO_RATE, r_src0, r_src1, 50.0)
                item = {
                    "window_s": [a, b], "ref_source_window_s": [round(r_src0, 4), round(r_src1, 4)],
                    "export_rms": round(exp_r, 5), "reference_rms": round(ref_r, 5),
                    "gain_db": r2(gain_db), "export_silent_50ms": env_exp["silent"],
                    "reference_silent_50ms": env_ref["silent"], "windows": env_exp["windows"],
                }
                ok_gain = True
                if gain_db is not None and abs(gain_db) > gain_tol:
                    ok_gain = False
                    gain_fail = True
                dropout = False
                if env_ref["silent"] == 0 and env_exp["silent"] > 0:
                    dropout = True
                    dropout_fail = True
                if ref_r > 1e-3 and exp_r < 1e-3:
                    dropout = True
                    dropout_fail = True
                item["ok_gain"] = ok_gain
                item["dropout"] = dropout
                cont_items.append(item)
            valid_cont = [c for c in cont_items if c.get("gain_db") is not None]
            cont_summary = {
                "items": cont_items,
                "max_abs_gain_db": r2(max((abs(c["gain_db"]) for c in valid_cont), default=None)) if valid_cont else None,
                "gain_tolerance_db": gain_tol,
                "any_dropout": dropout_fail,
            }
            res["audio"]["continuity"] = cont_summary
            metrics = {"max_abs_gain_db": cont_summary["max_abs_gain_db"], "gain_tolerance_db": gain_tol,
                       "dropout_windows": [c["window_s"] for c in cont_items if c.get("dropout")]}
            detail = ("原声连续性（输出窗 vs 参考源窗，50 ms 包络）：%d 窗，最大 |增益| %.2f dB（容差 ≤ %.1f dB），静音窗异常 %d 窗"
                      % (len(cont_items), cont_summary["max_abs_gain_db"] or 0.0, gain_tol,
                         sum(1 for c in cont_items if c.get("dropout"))))
            if dropout_fail:
                _add_check(res, "continuity", "FAIL", "AUDIO_DROPOUT", detail, metrics)
            if gain_fail:
                _add_check(res, "continuity", "FAIL", "AUDIO_GAIN", detail, metrics)
            if not dropout_fail and not gain_fail:
                _add_check(res, "continuity", "PASS", "AUDIO_CONTINUITY", detail, metrics)

        # (4) 补充片特征音泄漏
        tones = test_tone.get("supplement_tones") or []
        if not tones:
            _add_check(res, "leak", "SKIP", "LEAK_NO_BASELINE",
                       "case 未声明 test_tone.supplement_tones，跳过补充片特征音泄漏检查")
        else:
            leak_items = []
            leak_fail = False
            leak_no_base = False
            for t in tones:
                freq = float(t["freq_hz"])
                eid = t.get("event_id") or t.get("clip")
                ew = event_windows.get(eid)
                if ew is None:
                    # 允许直接用 output_window_s
                    ow = t.get("output_window_s")
                    if ow is None:
                        leak_items.append({"event_id": eid, "freq_hz": freq, "error": "no_window"})
                        continue
                    e0, e1 = float(ow[0]), float(ow[1])
                else:
                    e0, e1 = ew[0], ew[1]
                a, b = e0 + 0.05, e1 - 0.05
                if audio_dur_dec is not None:
                    b = min(b, audio_dur_dec)
                exp_amp = tone_amp(audio_dec, AUDIO_RATE, a, b, freq)
                ref_amp = None
                if ref_audio is not None:
                    ref_amp = tone_amp(ref_audio, AUDIO_RATE, trim_start + e0 * speed, trim_start + e1 * speed, freq)
                src_amp = t.get("source_amp")
                src_amp = float(src_amp) if src_amp is not None else None
                if ref_amp is None and src_amp is None:
                    leak_no_base = True
                    leak_items.append({"event_id": eid, "freq_hz": freq, "export_amp": round(exp_amp, 5),
                                       "error": "no_baseline"})
                    continue
                limits = [float(tol["leak_abs_floor"])]
                if src_amp is not None:
                    limits.append(src_amp * float(tol["leak_supp_ratio"]))
                if ref_amp is not None:
                    limits.append(ref_amp * float(tol["leak_ref_ratio"]))
                limit = max(limits)
                ratio_supp = (exp_amp / src_amp) if src_amp else None
                ratio_ref = (exp_amp / ref_amp) if ref_amp and ref_amp > 1e-9 else None
                ok = exp_amp <= limit
                leak_fail = leak_fail or (not ok)
                leak_items.append({
                    "event_id": eid, "clip": t.get("clip"), "freq_hz": freq, "window_s": [round(a, 3), round(b, 3)],
                    "export_amp": round(exp_amp, 5),
                    "reference_amp": round(ref_amp, 5) if ref_amp is not None else None,
                    "supplement_source_amp": src_amp, "limit_amp": round(limit, 5),
                    "ratio_vs_supplement": round(ratio_supp, 5) if ratio_supp is not None else None,
                    "ratio_vs_reference": round(ratio_ref, 4) if ratio_ref is not None else None,
                    "db_vs_supplement": round(20.0 * math.log10(max(ratio_supp, 1e-9)), 2) if ratio_supp is not None else None,
                    "db_vs_reference": round(20.0 * math.log10(max(ratio_ref, 1e-9)), 2) if ratio_ref is not None else None,
                    "ok": ok,
                })
            valid_leak = [x for x in leak_items if "export_amp" in x and "ok" in x]
            leak_summary = {"items": leak_items, "no_baseline": leak_no_base}
            res["audio"]["leak"] = leak_summary
            if not valid_leak:
                if leak_no_base:
                    _add_check(res, "leak", "SKIP", "LEAK_NO_BASELINE",
                               "补充片特征音泄漏检查缺少参考基线（reference 与 source_amp 均不可用）")
            else:
                worst = max(valid_leak, key=lambda x: (x["export_amp"] / x["limit_amp"]) if x["limit_amp"] > 0 else 0)
                detail = ("补充片特征音泄漏（输出窗内缩 50 ms 单频幅度 vs 阈值=max(补充片原音×%.0f%%, 参考同窗×%.1f, %.3f)）：%s"
                          % (100.0 * float(tol["leak_supp_ratio"]), float(tol["leak_ref_ratio"]), float(tol["leak_abs_floor"]),
                             "；".join(
                                 "%s %.0f Hz 实测 %.5f / 参考 %s / 补充片原音 %s / 阈值 %.5f（相对补充片 %s dB）→ %s"
                                 % (x["event_id"], x["freq_hz"], x["export_amp"],
                                    ("%.5f" % x["reference_amp"]) if x["reference_amp"] is not None else "n/a",
                                    ("%.5f" % x["supplement_source_amp"]) if x["supplement_source_amp"] is not None else "n/a",
                                    x["limit_amp"],
                                    ("%.1f" % x["db_vs_supplement"]) if x["db_vs_supplement"] is not None else "n/a",
                                    "通过" if x["ok"] else "泄漏")
                                 for x in valid_leak)))
                metrics = {"worst_ratio_to_limit": round(worst["export_amp"] / worst["limit_amp"], 3) if worst["limit_amp"] > 0 else None,
                           "worst_event": worst["event_id"], "worst_freq_hz": worst["freq_hz"]}
                if leak_fail:
                    _add_check(res, "leak", "FAIL", "SUPPLEMENT_AUDIO_LEAK", detail, metrics)
                else:
                    _add_check(res, "leak", "PASS", "SUPPLEMENT_AUDIO_LEAK", detail, metrics)
    elif ast is not None and audio_dec is None:
        pass  # AUDIO_DECODE_FAILED 已记录

    # ---- 汇总异常边界帧索引 ----
    anomaly_indices = []
    all_boundary_indices = []
    for ev in res["events"]:
        for bf in ev.get("boundary_frames", []):
            all_boundary_indices.append({
                "event_id": ev["id"], "clip": ev.get("clip"), "boundary": bf["boundary"],
                "ok": bf.get("ok"), "idx_before": bf["idx_before"], "idx_boundary": bf["idx_boundary"],
                "idx_after": bf["idx_after"], "pts_boundary_s": bf["pts_boundary_s"],
                "delta_ms": bf["delta_ms"], "tolerance_ms": bf["tolerance_ms"],
                "expected_time_s": bf["expected_time_s"], "actual_time_s": bf["actual_time_s"],
            })
            if not bf.get("ok"):
                anomaly_indices.extend([bf["idx_before"], bf["idx_boundary"], bf["idx_after"]])
    for ir in res["irregular_frames"]:
        anomaly_indices.extend([ir["frame_index"] - 1, ir["frame_index"]])
    # 时间码/标记异常帧
    for c in checks:
        if c["code"] == "START_MARKER_VIOLATION" and c.get("metrics", {}).get("violating_frames"):
            vf = c["metrics"]["violating_frames"]
            anomaly_indices.extend(vf[:1] + vf[-1:])
    anomaly_indices = sorted({i for i in anomaly_indices if isinstance(i, int) and i >= 0})
    res["boundary_frame_indices"] = anomaly_indices
    res["all_boundary_indices"] = all_boundary_indices

    _finalize(res, checks)
    res["checks_text"] = "; ".join(
        "%s:%s%s" % (c["id"], c["status"], ("(" + c["code"] + ")") if c["status"] != "PASS" else "")
        for c in checks)
    return res
