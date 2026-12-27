#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""CueLens S02 · export_qa 成片音画验收工具（单案 / 批量）。

用法示例：
  python tools/export_qa/export_qa.py --case tools/export_qa/cases/syn_normal.case.json
  python tools/export_qa/export_qa.py --batch tools/export_qa/cases --out-dir deliverables/S02/results --anonymize
  python tools/export_qa/selftest.py --out-dir deliverables/S02/results

退出码：0=PASS；1=FAIL；2=MANUAL_REQUIRED（需人工检查）；3=SKIP（缺 ffmpeg/解码失败/缺基准/不适用）；
        4=ERROR（case 配置错误或用法错误）。批量模式优先级：FAIL > ERROR > MANUAL_REQUIRED > SKIP > PASS。
"""
from __future__ import annotations

import argparse
import csv
import glob
import json
import os
import shlex
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
if HERE not in sys.path:
    sys.path.insert(0, HERE)

import qa_core as core  # noqa: E402


def _reconfigure_stdout():
    for stream in (sys.stdout, sys.stderr):
        try:
            stream.reconfigure(encoding="utf-8", errors="replace")
        except Exception:
            pass


def detect_root(explicit):
    if explicit:
        return os.path.abspath(explicit)
    return os.path.dirname(os.path.dirname(HERE))


def _looks_like_path(arg):
    return bool(arg) and (os.path.isabs(arg) or (len(arg) > 1 and arg[1] == ":") or arg.startswith("/") or arg.startswith("\\"))


def sanitize_command(argv, root, anonymize):
    """记录可复跑的生成命令；匿名化时把绝对路径替换为 <path>/<basename>，仓库内路径记为相对路径。"""
    parts = []
    for arg in argv:
        val = arg
        # --opt=/abs/path 形式
        if "=" in arg and arg.startswith("-") and _looks_like_path(arg.split("=", 1)[1]):
            opt, p = arg.split("=", 1)
            val = opt + "=" + _sanitize_path(p, root, anonymize)
        elif _looks_like_path(arg):
            val = _sanitize_path(arg, root, anonymize)
        parts.append(shlex.quote(val))
    return "python tools/export_qa/export_qa.py " + " ".join(parts)


def _sanitize_path(p, root, anonymize):
    ap = os.path.abspath(p)
    try:
        rel = os.path.relpath(ap, root)
        if not rel.startswith("..") and not os.path.isabs(rel):
            return rel.replace("\\", "/")
    except Exception:
        pass
    if anonymize:
        return "<path>/" + os.path.basename(p)
    return ap.replace("\\", "/")


def collect_case_files(args):
    files = []
    for c in args.case or []:
        p = os.path.abspath(c)
        if os.path.isdir(p):
            files.extend(sorted(glob.glob(os.path.join(p, "*.case.json"))))
        else:
            files.append(p)
    for b in args.batch or []:
        p = os.path.abspath(b)
        if os.path.isdir(p):
            found = sorted(glob.glob(os.path.join(p, "*.case.json")))
            if not found:
                found = [x for x in sorted(glob.glob(os.path.join(p, "*.json")))
                         if not os.path.basename(x).startswith("_")]
            files.extend(found)
        elif os.path.isfile(p):
            with open(p, "r", encoding="utf-8") as f:
                content = f.read()
            try:
                listed = json.loads(content)
                if isinstance(listed, list):
                    for item in listed:
                        if isinstance(item, str):
                            files.append(item if os.path.isabs(item) else os.path.join(os.path.dirname(p), item))
                            continue
                        break
                elif isinstance(listed, dict) and isinstance(listed.get("cases"), list):
                    for item in listed["cases"]:
                        files.append(item if os.path.isabs(item) else os.path.join(os.path.dirname(p), item))
                    continue
            except Exception:
                pass
            files.append(p)
        else:
            files.append(p)
    # 去重保持顺序
    seen = set()
    out = []
    for f in files:
        af = os.path.abspath(f)
        if af not in seen:
            seen.add(af)
            out.append(af)
    return out


def _error_result(case, cf, code, detail):
    cid = (case or {}).get("case_id") if isinstance(case, dict) else None
    return {
        "case_id": cid or os.path.splitext(os.path.basename(cf))[0],
        "title": (case or {}).get("title", "") if isinstance(case, dict) else "",
        "input_id": (case or {}).get("input_id", "") if isinstance(case, dict) else "",
        "case_file": os.path.basename(cf),
        "build": (case or {}).get("build", {}) if isinstance(case, dict) else {},
        "constructed": (case or {}).get("constructed") if isinstance(case, dict) else None,
        "content_kind": (case or {}).get("content_kind") if isinstance(case, dict) else None,
        "media_origin": ((case or {}).get("build") or {}).get("media_origin") if isinstance(case, dict) else None,
        "expected_verdict": (case or {}).get("expected_verdict") if isinstance(case, dict) else None,
        "expected_codes": (case or {}).get("expected_codes", []) if isinstance(case, dict) else [],
        "verdict": "ERROR", "exit_code": core.EXIT_CODES["ERROR"],
        "codes": {"fail": [], "manual": [], "skip": [], "notes": [code]},
        "checks": [], "notes": [{"code": code, "detail": detail}],
        "media": {}, "container": {}, "video": {}, "audio": {}, "events": [], "masks": [],
        "timecode": [], "irregular_frames": [], "boundary_frame_indices": [], "all_boundary_indices": [],
        "checks_text": "",
    }


def run_cases(case_files, ctx):
    results = []
    for cf in case_files:
        try:
            with open(cf, "r", encoding="utf-8") as f:
                case = json.load(f)
        except Exception as exc:
            res = _error_result(None, cf, "CASE_JSON_ERROR", "无法解析 case.json：%s" % exc)
            results.append(res)
            continue
        try:
            res = core.analyze_case(case, cf, ctx)
        except core.CaseConfigError as exc:
            res = _error_result(case, cf, "CASE_CONFIG_ERROR", str(exc))
        except Exception as exc:  # 工具内部异常也必须显式暴露为 ERROR(4)，不能伪装成 FAIL/SKIP
            res = _error_result(case, cf, "INTERNAL_ERROR", "%s: %s" % (type(exc).__name__, exc))
        results.append(res)
    return results


def batch_exit_code(results):
    verdicts = [r["verdict"] for r in results]
    if not verdicts:
        return core.EXIT_CODES["ERROR"]
    if "FAIL" in verdicts:
        return core.EXIT_CODES["FAIL"]
    if "ERROR" in verdicts:
        return core.EXIT_CODES["ERROR"]
    if "MANUAL_REQUIRED" in verdicts:
        return core.EXIT_CODES["MANUAL_REQUIRED"]
    if "SKIP" in verdicts:
        return core.EXIT_CODES["SKIP"]
    return core.EXIT_CODES["PASS"]


# ---------------------------------------------------------------------------
# 输出
# ---------------------------------------------------------------------------

def _join(vals, sep=";"):
    return sep.join(str(v) for v in vals if v not in (None, ""))


def _event_summary(res):
    parts = []
    for ev in res.get("events", []):
        if ev.get("start_delta_ms") is None:
            parts.append("%s:%s" % (ev["id"], ev.get("status")))
            continue
        parts.append("%s:start=%+.1fms(%+.2ff),end=%+.1fms(%+.2ff)[%s]" % (
            ev["id"], ev["start_delta_ms"], ev["start_delta_frames"] or 0.0,
            ev["end_delta_ms"], ev["end_delta_frames"] or 0.0, ev.get("status")))
    return " | ".join(parts)


def _boundary_indices_all(res):
    parts = []
    for b in res.get("all_boundary_indices", []):
        parts.append("%s.%s=%s/%s/%s" % (b["event_id"], b["boundary"], b["idx_before"], b["idx_boundary"], b["idx_after"]))
    return " | ".join(parts)


def _mask_summary(res):
    parts = []
    for m in res.get("masks", []):
        if m.get("presence"):
            parts.append("%s[%s,gray=%.2f,edge=%.1f]" % (m["id"], m.get("status"), m["presence"]["median_gray_frac"],
                                                         m["presence"]["median_edge_energy"]))
        else:
            parts.append("%s[%s]" % (m["id"], m.get("status")))
    return " | ".join(parts)


def result_to_row(res):
    b = res.get("build") or {}
    v = res.get("video") or {}
    a = res.get("audio") or {}
    c = res.get("container") or {}
    exp = res.get("expected_duration_s")
    beeps = a.get("beeps") or {}
    corr = a.get("correlation") or {}
    cont = a.get("continuity") or {}
    leak = a.get("leak") or {}
    leak_valid = [x for x in leak.get("items", []) if x.get("limit_amp")]
    worst = max(leak_valid, key=lambda x: x["export_amp"] / x["limit_amp"]) if leak_valid else None
    tcs = res.get("timecode") or []
    tc_mean = max((t.get("mean_abs_residual_ms") or 0.0 for t in tcs), default=None) if tcs else None
    tc_max = max((t.get("max_abs_residual_ms") or 0.0 for t in tcs), default=None) if tcs else None
    events = res.get("events", [])
    b_max_ms = max((max(abs(e.get("start_delta_ms") or 0.0), abs(e.get("end_delta_ms") or 0.0))
                    for e in events if e.get("start_delta_ms") is not None), default=None)
    b_max_f = max((max(abs(e.get("start_delta_frames") or 0.0), abs(e.get("end_delta_frames") or 0.0))
                   for e in events if e.get("start_delta_frames") is not None), default=None)
    dur_dv = None
    dur_da = None
    if exp is not None:
        if v.get("video_end_s") is not None:
            dur_dv = round((v["video_end_s"] - exp) * 1000.0, 2)
        if a.get("decoded_end_s") is not None:
            dur_da = round((a["decoded_end_s"] - exp) * 1000.0, 2)
    row = {
        "case_id": res.get("case_id"),
        "title": res.get("title"),
        "input_id": res.get("input_id"),
        "build_version": b.get("version"),
        "build_commit": b.get("commit"),
        "build_apk_sha256": b.get("apk_sha256"),
        "media_origin": res.get("media_origin"),
        "constructed": res.get("constructed"),
        "content_kind": res.get("content_kind"),
        "media_path": (res.get("media") or {}).get("path"),
        "media_sha256": (res.get("media") or {}).get("sha256"),
        "media_size_bytes": (res.get("media") or {}).get("size_bytes"),
        "verdict": res.get("verdict"),
        "exit_code": res.get("exit_code"),
        "fail_codes": _join(res.get("codes", {}).get("fail", [])),
        "manual_codes": _join(res.get("codes", {}).get("manual", [])),
        "skip_codes": _join(res.get("codes", {}).get("skip", [])),
        "note_codes": _join(res.get("codes", {}).get("notes", [])),
        "format_duration_s": c.get("format_duration_s"),
        "video_codec": v.get("codec"),
        "width": v.get("width"),
        "height": v.get("height"),
        "display_width": v.get("display_width"),
        "display_height": v.get("display_height"),
        "rotation_deg": v.get("rotation_deg"),
        "r_frame_rate": v.get("r_frame_rate"),
        "avg_frame_rate": v.get("avg_frame_rate"),
        "effective_fps": v.get("effective_fps"),
        "declared_nb_frames": v.get("declared_nb_frames"),
        "actual_video_frames": v.get("actual_frames"),
        "first_video_pts_s": v.get("first_pts_s"),
        "last_video_pts_s": v.get("last_pts_s"),
        "video_end_s": v.get("video_end_s"),
        "video_duration_s": v.get("video_duration_s"),
        "median_frame_delta_ms": v.get("median_frame_delta_ms"),
        "delta_min_ms": v.get("delta_min_ms"),
        "delta_max_ms": v.get("delta_max_ms"),
        "irregular_frame_count": v.get("irregular_frame_count"),
        "irregular_fraction": v.get("irregular_fraction"),
        "vfr_detected": v.get("vfr_detected"),
        "long_gap_count": v.get("long_gap_count"),
        "short_gap_count": v.get("short_gap_count"),
        "max_gap_ms": v.get("max_gap_ms"),
        "missing_frames_est": v.get("missing_frames_est"),
        "audio_present": bool(a.get("codec")),
        "audio_codec": a.get("codec"),
        "audio_sample_rate": a.get("sample_rate"),
        "audio_channels": a.get("channels"),
        "audio_declared_nb_frames": a.get("declared_nb_frames"),
        "audio_packets": a.get("packets"),
        "audio_decoded_duration_s": a.get("decoded_duration_s"),
        "audio_end_s": a.get("decoded_end_s"),
        "av_start_diff_ms": c.get("av_start_diff_ms"),
        "tail_diff_ms": c.get("tail_diff_ms"),
        "expected_duration_s": exp,
        "duration_delta_video_ms": dur_dv,
        "duration_delta_audio_ms": dur_da,
        "boundary_max_abs_ms": round(b_max_ms, 2) if b_max_ms is not None else None,
        "boundary_max_abs_frames": round(b_max_f, 3) if b_max_f is not None else None,
        "boundary_events_summary": _event_summary(res),
        "beep_declared": beeps.get("declared"),
        "beep_measured": beeps.get("measured"),
        "beep_mean_offset_ms": beeps.get("mean_offset_ms"),
        "beep_max_abs_offset_ms": beeps.get("max_abs_offset_ms"),
        "beep_max_abs_drift_ms": beeps.get("max_abs_drift_ms"),
        "beep_expected_offset_ms": beeps.get("expected_offset_ms"),
        "beep_reference_threshold_ms": beeps.get("reference_threshold_ms"),
        "beep_drift_tolerance_ms": beeps.get("drift_tolerance_ms"),
        "corr_min": corr.get("min_corr"),
        "corr_lag_mean_ms": corr.get("lag_mean_ms"),
        "corr_drift_max_abs_ms": corr.get("lag_drift_max_abs_ms"),
        "corr_drift_tolerance_ms": corr.get("drift_tolerance_ms"),
        "rms_max_abs_gain_db": cont.get("max_abs_gain_db"),
        "rms_gain_tolerance_db": cont.get("gain_tolerance_db"),
        "leak_worst_event": worst.get("event_id") if worst else None,
        "leak_worst_freq_hz": worst.get("freq_hz") if worst else None,
        "leak_worst_ratio_to_limit": round(worst["export_amp"] / worst["limit_amp"], 3) if worst and worst["limit_amp"] > 0 else None,
        "timecode_mean_abs_residual_ms": tc_mean,
        "timecode_max_abs_residual_ms": tc_max,
        "mask_summary": _mask_summary(res),
        "anomaly_boundary_frame_indices": _join(res.get("boundary_frame_indices", [])),
        "boundary_frame_indices_all": _boundary_indices_all(res),
        "checks_text": res.get("checks_text"),
        "notes": " | ".join(n.get("detail", "") for n in res.get("notes", [])),
    }
    return row


RESULT_COLUMNS = [
    "case_id", "title", "input_id", "build_version", "build_commit", "build_apk_sha256", "media_origin",
    "constructed", "content_kind", "media_path", "media_sha256", "media_size_bytes", "verdict", "exit_code",
    "fail_codes", "manual_codes", "skip_codes", "note_codes",
    "format_duration_s", "video_codec", "width", "height", "display_width", "display_height", "rotation_deg",
    "r_frame_rate", "avg_frame_rate", "effective_fps", "declared_nb_frames", "actual_video_frames",
    "first_video_pts_s", "last_video_pts_s", "video_end_s", "video_duration_s", "median_frame_delta_ms",
    "delta_min_ms", "delta_max_ms", "irregular_frame_count", "irregular_fraction", "vfr_detected",
    "long_gap_count", "short_gap_count", "max_gap_ms", "missing_frames_est",
    "audio_present", "audio_codec", "audio_sample_rate", "audio_channels", "audio_declared_nb_frames",
    "audio_packets", "audio_decoded_duration_s", "audio_end_s", "av_start_diff_ms", "tail_diff_ms",
    "expected_duration_s", "duration_delta_video_ms", "duration_delta_audio_ms",
    "boundary_max_abs_ms", "boundary_max_abs_frames", "boundary_events_summary",
    "beep_declared", "beep_measured", "beep_mean_offset_ms", "beep_max_abs_offset_ms", "beep_max_abs_drift_ms",
    "beep_expected_offset_ms", "beep_reference_threshold_ms", "beep_drift_tolerance_ms",
    "corr_min", "corr_lag_mean_ms", "corr_drift_max_abs_ms", "corr_drift_tolerance_ms",
    "rms_max_abs_gain_db", "rms_gain_tolerance_db",
    "leak_worst_event", "leak_worst_freq_hz", "leak_worst_ratio_to_limit",
    "timecode_mean_abs_residual_ms", "timecode_max_abs_residual_ms", "mask_summary",
    "anomaly_boundary_frame_indices", "boundary_frame_indices_all", "checks_text", "notes",
]

BOUNDARY_COLUMNS = [
    "case_id", "event_id", "clip", "boundary", "status", "expected_time_s", "actual_time_s", "delta_ms",
    "delta_frames", "tolerance_ms", "local_frame_interval_ms", "idx_before", "idx_boundary", "idx_after",
    "pts_before_s", "pts_boundary_s", "pts_after_s",
]

IRREGULAR_COLUMNS = [
    "case_id", "frame_index", "pts_s", "delta_ms", "median_delta_ms", "kind", "missing_frames_est", "vfr_detected",
]


def boundary_rows(results):
    rows = []
    for res in results:
        for ev in res.get("events", []):
            for bf in ev.get("boundary_frames", []):
                rows.append({
                    "case_id": res["case_id"], "event_id": ev["id"], "clip": ev.get("clip"),
                    "boundary": bf["boundary"], "status": "PASS" if bf.get("ok") else "FAIL",
                    "expected_time_s": bf["expected_time_s"], "actual_time_s": bf["actual_time_s"],
                    "delta_ms": bf["delta_ms"], "delta_frames": bf["delta_frames"],
                    "tolerance_ms": bf["tolerance_ms"], "local_frame_interval_ms": bf["local_frame_interval_ms"],
                    "idx_before": bf["idx_before"], "idx_boundary": bf["idx_boundary"], "idx_after": bf["idx_after"],
                    "pts_before_s": bf["pts_before_s"], "pts_boundary_s": bf["pts_boundary_s"],
                    "pts_after_s": bf["pts_after_s"],
                })
    return rows


def irregular_rows(results):
    rows = []
    for res in results:
        for ir in res.get("irregular_frames", []):
            row = dict(ir)
            row["case_id"] = res["case_id"]
            row["vfr_detected"] = (res.get("video") or {}).get("vfr_detected")
            rows.append(row)
    return rows


def render_markdown(results, meta):
    lines = []
    lines.append("# export_qa 批量检查报告")
    lines.append("")
    lines.append("- 生成命令：`%s`" % meta.get("command", ""))
    lines.append("- 工具版本：export_qa schema v%s；ffmpeg：%s（%s）；ffprobe：%s" % (
        core.SCHEMA_VERSION, meta.get("ffmpeg") or "未找到", meta.get("ffmpeg_version") or "版本未知",
        meta.get("ffprobe") or "未找到"))
    lines.append("- 匿名化输出：%s" % ("是" if meta.get("anonymize") else "否"))
    lines.append("- 判定口径：视频边界容差 = 边界处 1 个显示帧间隔；音频偏移参考阈值默认 80 ms、相对基线漂移容差默认 1 个显示帧间隔；纯色/测试音自动判定仅用于 `synthetic_marked`。")
    lines.append("")
    lines.append("## 汇总")
    lines.append("")
    lines.append("| case_id | 判定 | 退出码 | 失败项 | 人工项 | 跳过项 | 画面帧 | 实际帧率 | VFR | 音频偏移(均值/最大/漂移 ms) | 边界最大偏差(ms/帧) | 备注 |")
    lines.append("| :--- | :--- | ---: | :--- | :--- | :--- | ---: | ---: | :--- | :--- | :--- | :--- |")
    for res in results:
        v = res.get("video") or {}
        a = res.get("audio") or {}
        beeps = a.get("beeps") or {}
        row = result_to_row(res)
        beep_txt = "%s / %s / %s" % (beeps.get("mean_offset_ms"), beeps.get("max_abs_offset_ms"), beeps.get("max_abs_drift_ms")) if beeps.get("measured") else "-"
        b_txt = "%s / %s" % (row["boundary_max_abs_ms"], row["boundary_max_abs_frames"]) if row["boundary_max_abs_ms"] is not None else "-"
        fps_txt = "%s" % (v.get("effective_fps") if v.get("effective_fps") is not None else "-")
        lines.append("| `%s` | **%s** | %s | %s | %s | %s | %s | %s | %s | %s | %s | %s |" % (
            res["case_id"], res.get("verdict"), res.get("exit_code"),
            _join(res.get("codes", {}).get("fail", []), ", ") or "-",
            _join(res.get("codes", {}).get("manual", []), ", ") or "-",
            _join(res.get("codes", {}).get("skip", []), ", ") or "-",
            v.get("actual_frames", "-"), fps_txt, v.get("vfr_detected", "-"), beep_txt, b_txt,
            _join(res.get("codes", {}).get("notes", []), ", ") or "-"))
    lines.append("")
    lines.append("## 逐案明细")
    lines.append("")
    status_mark = {"PASS": "[PASS]", "FAIL": "[FAIL]", "MANUAL": "[MANUAL]", "SKIP": "[SKIP]", "NOTE": "[NOTE]"}
    for res in results:
        v = res.get("video") or {}
        a = res.get("audio") or {}
        c = res.get("container") or {}
        b = res.get("build") or {}
        lines.append("### `%s` — **%s**（退出码 %s）" % (res["case_id"], res.get("verdict"), res.get("exit_code")))
        lines.append("")
        if res.get("title"):
            lines.append("- 标题：%s" % res["title"])
        lines.append("- 输入标识：`%s`；构建：version=%s，commit=%s，APK SHA-256=%s；是否构造：%s；内容类型：`%s`；媒体来源：%s" % (
            res.get("input_id") or "-", b.get("version") or "-", b.get("commit") or "-", b.get("apk_sha256") or "-",
            res.get("constructed"), res.get("content_kind"), res.get("media_origin") or "-"))
        m = res.get("media") or {}
        if m:
            lines.append("- 媒体：`%s`；SHA-256 `%s`；%s 字节" % (m.get("path"), m.get("sha256"), m.get("size_bytes")))
        lines.append("- 判定码：失败=%s；人工=%s；跳过=%s；备注=%s" % (
            _join(res.get("codes", {}).get("fail", []), ", ") or "-",
            _join(res.get("codes", {}).get("manual", []), ", ") or "-",
            _join(res.get("codes", {}).get("skip", []), ", ") or "-",
            _join(res.get("codes", {}).get("notes", []), ", ") or "-"))
        if v:
            lines.append("- 画面：%sx%s（显示 %sx%s，旋转 %s°），%s 帧，r_frame_rate=%s，avg_frame_rate=%s，有效帧率 %s，首 PTS %s s，末 PTS %s s，画面显示结束 %s s，帧间隔中位 %s ms（min %s / max %s），不规则帧间隔 %s 个（%.2f%%），VFR=%s，长缺口 %s 个，估计缺帧 %s；流声明 nb_frames=%s" % (
                v.get("width"), v.get("height"), v.get("display_width"), v.get("display_height"), v.get("rotation_deg"),
                v.get("actual_frames"), v.get("r_frame_rate"), v.get("avg_frame_rate"), v.get("effective_fps"),
                v.get("first_pts_s"), v.get("last_pts_s"), v.get("video_end_s"), v.get("median_frame_delta_ms"),
                v.get("delta_min_ms"), v.get("delta_max_ms"), v.get("irregular_frame_count"),
                100.0 * (v.get("irregular_fraction") or 0.0), v.get("vfr_detected"), v.get("long_gap_count"),
                v.get("missing_frames_est"), v.get("declared_nb_frames")))
        if a.get("codec"):
            lines.append("- 音频：%s %s Hz %s 声道，流时长 %s s，包数 %s，声明 nb_frames %s，解码时长 %s s，解码结束 %s s；流起点差（音频−视频）%s ms；尾长差（音频−画面）%s ms" % (
                a.get("codec"), a.get("sample_rate"), a.get("channels"), a.get("stream_duration_s"), a.get("packets"),
                a.get("declared_nb_frames"), a.get("decoded_duration_s"), a.get("decoded_end_s"),
                c.get("av_start_diff_ms"), c.get("tail_diff_ms")))
        else:
            lines.append("- 音频：无音轨；容器时长 %s s；尾长差 %s ms" % (c.get("format_duration_s"), c.get("tail_diff_ms")))
        if res.get("boundary_frame_indices"):
            lines.append("- 异常边界帧索引：`%s`" % _join(res.get("boundary_frame_indices", []), ", "))
        for ev in res.get("events", []):
            if ev.get("start_delta_ms") is not None:
                lines.append("- 事件 `%s`（%s/%s）：期望 [%s, %s] s，实际 [%s, %s] s，起点 %+.2f ms（%+.2f 帧，容差 %.2f ms），终点 %+.2f ms（%+.2f 帧，容差 %.2f ms），%d 帧 → %s" % (
                    ev["id"], ev.get("clip"), ev.get("fit"), ev["expected_window_s"][0], ev["expected_window_s"][1],
                    ev["actual_start_s"], ev["actual_end_s"], ev["start_delta_ms"], ev["start_delta_frames"] or 0.0,
                    ev["start_tolerance_ms"], ev["end_delta_ms"], ev["end_delta_frames"] or 0.0, ev["end_tolerance_ms"],
                    ev["frame_count"], ev.get("status")))
            else:
                lines.append("- 事件 `%s`（%s）：期望 [%s, %s] s → %s（需人工或未检出）" % (
                    ev["id"], ev.get("clip"),
                    (ev.get("expected_window_s") or ["-", "-"])[0], (ev.get("expected_window_s") or ["-", "-"])[1],
                    ev.get("status")))
        for tc in res.get("timecode", []):
            lines.append("- 时间码 `%s`：%s 帧，平均绝对残差 %s ms，最大绝对残差 %s ms，期望源起点 %s s → %s" % (
                tc.get("event_id"), tc.get("frames_measured"), tc.get("mean_abs_residual_ms"),
                tc.get("max_abs_residual_ms"), tc.get("expected_source_start_s"), tc.get("status")))
        for m in res.get("masks", []):
            if m.get("presence"):
                lines.append("- 遮罩 `%s`（%s，区域 %s）：存在性 gray_frac=%.3f / edge=%.2f（采样 %d 帧）；非所属片段检查=%s → %s" % (
                    m["id"], m.get("clip"), m.get("region"), m["presence"]["median_gray_frac"],
                    m["presence"]["median_edge_energy"], m["presence"]["frames_sampled"],
                    ("中位 gray=%.3f / edge=%.2f" % (m["absence"]["median_gray_frac"], m["absence"]["median_edge_energy"])) if m.get("absence") else "未启用",
                    m.get("status")))
            else:
                lines.append("- 遮罩 `%s`（%s，区域 %s）：%s（人工核验或未执行）" % (m["id"], m.get("clip"), m.get("region"), m.get("status")))
        lines.append("- 检查项：")
        for chk in res.get("checks", []):
            lines.append("  - %s `%s` %s — %s" % (status_mark.get(chk["status"], chk["status"]), chk["code"], chk["id"], chk["detail"]))
        for n in res.get("notes", []):
            lines.append("  - [NOTE] `%s` — %s" % (n.get("code"), n.get("detail")))
        lines.append("")
    return "\n".join(lines) + "\n"


def write_outputs(results, out_dir, meta):
    os.makedirs(out_dir, exist_ok=True)
    rows = [result_to_row(r) for r in results]
    with open(os.path.join(out_dir, "results.csv"), "w", encoding="utf-8", newline="") as f:
        w = csv.DictWriter(f, fieldnames=RESULT_COLUMNS)
        w.writeheader()
        for row in rows:
            w.writerow({k: ("" if row.get(k) is None else row.get(k)) for k in RESULT_COLUMNS})
    brows = boundary_rows(results)
    with open(os.path.join(out_dir, "boundary_frames.csv"), "w", encoding="utf-8", newline="") as f:
        w = csv.DictWriter(f, fieldnames=BOUNDARY_COLUMNS)
        w.writeheader()
        for row in brows:
            w.writerow({k: ("" if row.get(k) is None else row.get(k)) for k in BOUNDARY_COLUMNS})
    irows = irregular_rows(results)
    with open(os.path.join(out_dir, "irregular_frames.csv"), "w", encoding="utf-8", newline="") as f:
        w = csv.DictWriter(f, fieldnames=IRREGULAR_COLUMNS)
        w.writeheader()
        for row in irows:
            w.writerow({k: ("" if row.get(k) is None else row.get(k)) for k in IRREGULAR_COLUMNS})
    with open(os.path.join(out_dir, "results.json"), "w", encoding="utf-8") as f:
        json.dump({"meta": meta, "results": results}, f, ensure_ascii=False, indent=2)
    md = render_markdown(results, meta)
    with open(os.path.join(out_dir, "report.md"), "w", encoding="utf-8") as f:
        f.write(md)
    return md


def main(argv=None):
    _reconfigure_stdout()
    ap = argparse.ArgumentParser(description="CueLens export_qa：离线可重复的成片音画验收工具（S02）")
    ap.add_argument("--case", action="append", help="单个 case.json（可重复；也可是包含 *.case.json 的目录）")
    ap.add_argument("--batch", action="append", help="批量 case 目录（*.case.json）或列表 JSON")
    ap.add_argument("--out-dir", help="输出目录（results.csv / boundary_frames.csv / irregular_frames.csv / results.json / report.md）")
    ap.add_argument("--anonymize", action="store_true", help="输出中匿名化原始路径（media/<case_id>.<ext>）")
    ap.add_argument("--root", help="仓库根目录（相对路径解析基准；默认 tools/export_qa 的上两级）")
    ap.add_argument("--ffmpeg", help="ffmpeg 可执行文件路径（默认 PATH 或环境变量 FFMPEG）")
    ap.add_argument("--ffprobe", help="ffprobe 可执行文件路径（默认 PATH 或环境变量 FFPROBE）")
    ap.add_argument("--json", action="store_true", help="在标准输出打印完整 JSON（不打印 Markdown）")
    ap.add_argument("--quiet", action="store_true", help="标准输出保持安静，只用退出码表达结果")
    args = ap.parse_args(argv)

    case_files = collect_case_files(args)
    if not case_files:
        print("ERROR: 未指定 --case 或 --batch，或未找到任何 case 文件", file=sys.stderr)
        return core.EXIT_CODES["ERROR"]

    root = detect_root(args.root)
    ffmpeg = core.find_tool(args.ffmpeg, "FFMPEG", "ffmpeg")
    ffprobe = core.find_tool(args.ffprobe, "FFPROBE", "ffprobe")
    ctx = {"ffmpeg": ffmpeg, "ffprobe": ffprobe, "root": root, "anonymize": bool(args.anonymize)}
    results = run_cases(case_files, ctx)
    exit_code = batch_exit_code(results)
    ffmpeg_version = ""
    if ffmpeg:
        try:
            import subprocess
            cp = subprocess.run([ffmpeg, "-version"], stdout=subprocess.PIPE, stderr=subprocess.PIPE, timeout=30)
            lines = cp.stdout.decode("utf-8", "replace").splitlines()
            ffmpeg_version = lines[0] if lines else ""
        except Exception:
            ffmpeg_version = ""
    meta = {
        "tool": "tools/export_qa/export_qa.py",
        "schema_version": core.SCHEMA_VERSION,
        "command": sanitize_command(sys.argv[1:], root, bool(args.anonymize)),
        "ffmpeg": ("ffmpeg (PATH)" if args.anonymize else ffmpeg),
        "ffprobe": ("ffprobe (PATH)" if args.anonymize else ffprobe),
        "ffmpeg_version": ffmpeg_version,
        "root": root if not args.anonymize else "<repo>",
        "anonymize": bool(args.anonymize),
        "case_count": len(results),
        "exit_code": exit_code,
    }
    md = None
    if args.out_dir:
        md = write_outputs(results, os.path.abspath(args.out_dir), meta)
    if not args.quiet:
        if args.json:
            print(json.dumps({"meta": meta, "results": results}, ensure_ascii=False, indent=2))
        else:
            if md is None:
                md = render_markdown(results, meta)
            print(md)
    return exit_code


if __name__ == "__main__":
    sys.exit(main())
