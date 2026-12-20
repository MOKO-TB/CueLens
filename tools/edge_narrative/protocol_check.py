# -*- coding: utf-8 -*-
"""edge-narrative-v1 协议校验的 Python 镜像（仅用于桌面评测统计分析）。

与 Android 端 `EdgeNarrativeProtocol`（Kotlin）保持同一套规则、范围与错误码；
Android JVM 单测会对同一批真实输出做独立断言，两者结论必须一致（见 evaluation_report.json）。
"""
from __future__ import annotations

import json
import re

from prompt_spec import BGM_LABELS, SHOT_TYPE_LABELS, STYLE_LABELS

PROTOCOL_VERSION = "edge-narrative-v1"
MAX_RAW_CHARS = 4096
MAX_STORYBOARD_ITEMS = 8
MIN_SUMMARY_LEN, MAX_SUMMARY_LEN = 6, 60
MAX_ROLE_LEN = 6
MIN_PURPOSE_LEN, MAX_PURPOSE_LEN = 4, 32
MIN_SUBTITLE_LEN, MAX_SUBTITLE_LEN = 4, 32
MIN_VOICEOVER_POINTS, MAX_VOICEOVER_POINTS = 2, 5
MIN_VOICEOVER_POINT_LEN, MAX_VOICEOVER_POINT_LEN = 4, 32
SHOT_TYPES = ("WIDE", "MEDIUM", "CLOSE_UP", "INTERACTION", "TRANSITION", "TALKING")

PLACEHOLDER_TEXTS = {
    "无", "无。", "暂无", "待补充", "待定", "占位", "略", "...", "…", "……",
    "一句话", "一句话叙事思路", "一句字幕文案", "口播要点一", "口播要点二",
    "null", "none", "n/a",
}
NUMBER_RE = re.compile(r"\d+(?:\.\d+)?")
EXCLUDE_RE = re.compile(r"(?:去掉|删掉|移除|不要)第?\s*(\d+)\s*段")


class CheckError(Exception):
    def __init__(self, code: str, message: str):
        super().__init__(message)
        self.code = code
        self.message = message


def fail(code: str, message: str):
    raise CheckError(code, message)


def is_placeholder(text: str) -> bool:
    t = text.strip()
    if t in PLACEHOLDER_TEXTS or t.lower() in PLACEHOLDER_TEXTS:
        return True
    core = t.strip(".。…· ，,-_—~")
    return core == ""


def strip_code_fences(raw: str) -> str:
    s = raw.strip()
    if s.startswith("```"):
        idx = s.find("\n")
        s = s[idx + 1:] if idx >= 0 else s[len("```"):]
        s = s.strip()
        if s.endswith("```"):
            s = s[:-3].strip()
    return s


def extract_json_object(raw: str):
    if raw is None or raw.strip() == "":
        raise CheckError("EMPTY_OUTPUT", "模型输出为空")
    if len(raw) > MAX_RAW_CHARS:
        raise CheckError("OUTPUT_TOO_LONG", f"模型输出 {len(raw)} 字符，超过上限 {MAX_RAW_CHARS} 字符")
    s = strip_code_fences(raw)
    if not s.startswith("{"):
        raise CheckError("NO_JSON_OBJECT", "输出不是以 { 开头的 JSON 对象")
    depth = 0
    in_string = False
    escaped = False
    end = -1
    for i, ch in enumerate(s):
        if in_string:
            if escaped:
                escaped = False
            elif ch == "\\":
                escaped = True
            elif ch == '"':
                in_string = False
        else:
            if ch == '"':
                in_string = True
            elif ch == "{":
                depth += 1
            elif ch == "}":
                depth -= 1
                if depth == 0:
                    end = i
                    break
    if end < 0:
        raise CheckError("UNTERMINATED_JSON", "JSON 对象未闭合（可能被截断或括号不配对）")
    trailing = s[end + 1:].strip()
    if trailing:
        raise CheckError("TRAILING_TEXT", f"JSON 对象之后存在多余文本：{trailing[:24]}")
    return s[: end + 1]


def request_corpus(case: dict) -> str:
    style_name, style_desc = STYLE_LABELS[case["style"]]
    clips = sorted(case["clips"], key=lambda c: c["order"])
    parts = [
        case["title"], case["userIntent"], case.get("editInstruction", ""),
        BGM_LABELS[case["bgm"]], style_name, style_desc,
    ]
    target = case.get("targetDurationSec") or 0
    if target > 0:
        parts.append(f"{target}秒")
    for c in clips:
        parts.append(
            f"{c['clipId']} {c['order']} {c['durationMs']}ms {c['qualityScore']} "
            f"{c['shotType']} {SHOT_TYPE_LABELS.get(c['shotType'], c['shotType'])}"
        )
        parts.extend([c.get("voiceNote", ""), c.get("subtitleDraft", ""), c.get("locationHint", "")])
    for f in case.get("facts") or []:
        parts.append(f"{f['categoryLabel']} {f['value']}" + (f" {f['clipId']}" if f.get("clipId") is not None else ""))
    return "\n".join(parts) + "\n"


def excluded_by_instruction(case: dict) -> set:
    clips = sorted(case["clips"], key=lambda c: c["order"])
    out = set()
    for m in EXCLUDE_RE.finditer(case.get("editInstruction", "")):
        n = int(m.group(1))
        if 1 <= n <= len(clips):
            out.add(clips[n - 1]["clipId"])
    return out


def _check_text(text: str, field: str, lo: int, hi: int, code: str):
    t = text.strip()
    if not t:
        fail(code, f"{field} 为空")
    if any(ch in t for ch in "\n\r\t"):
        fail(code, f"{field} 不能包含换行或制表符")
    if not (lo <= len(t) <= hi):
        fail(code, f"{field} 长度 {len(t)} 不在 {lo}–{hi} 范围：{t}")
    if is_placeholder(t):
        fail("PLACEHOLDER_TEXT", f"{field} 为占位文本：{t}")


def _require_str(obj: dict, key: str, code: str, label: str | None = None) -> str:
    v = obj.get(key)
    if not isinstance(v, str):
        fail(code, f"{label or key} 缺失或不是字符串")
    return v


def parse_and_validate(raw: str, case: dict) -> dict:
    json_text = extract_json_object(raw)
    try:
        obj = json.loads(json_text)
    except Exception as e:  # noqa: BLE001
        fail("INVALID_JSON", f"JSON 解析失败：{e}")
    if not isinstance(obj, dict):
        fail("NO_JSON_OBJECT", "输出不是 JSON 对象")
    clips = sorted(case["clips"], key=lambda c: c["order"])
    clip_map = {c["clipId"]: c for c in clips}
    n = len(clips)
    if n == 0:
        fail("STORYBOARD_INVALID", "请求中没有素材，无法校验叙事方案")
    summary = _require_str(obj, "summary", "SUMMARY_INVALID")
    _check_text(summary, "summary", MIN_SUMMARY_LEN, MAX_SUMMARY_LEN, "SUMMARY_INVALID")

    arr = obj.get("storyboard")
    if not isinstance(arr, list):
        fail("STORYBOARD_INVALID", "缺少 storyboard 数组")
    if len(arr) > MAX_STORYBOARD_ITEMS:
        fail("STORYBOARD_INVALID", f"storyboard 超过上限 {MAX_STORYBOARD_ITEMS} 项（实际 {len(arr)} 项）")
    if len(arr) != n:
        fail("STORYBOARD_COVERAGE", f"storyboard 必须覆盖全部 {n} 段素材且不重复，实际 {len(arr)} 项")

    parsed = []
    seen = set()
    for i, item in enumerate(arr):
        if not isinstance(item, dict):
            fail("ITEM_INVALID", f"storyboard[{i}] 不是 JSON 对象")
        raw_id = item.get("clipId")
        if isinstance(raw_id, bool) or not isinstance(raw_id, (int, float)):
            fail("ITEM_INVALID", f"storyboard[{i}] 缺少整数 clipId")
        d = float(raw_id)
        if not (d == d and abs(d) != float("inf")) or d != int(d) or d < 1.0 or d > 9.0e15:
            fail("ITEM_INVALID", f"storyboard[{i}] 的 clipId 不是合法整数：{raw_id}")
        clip_id = int(d)
        if clip_id not in clip_map:
            fail("ITEM_INVALID", f"storyboard[{i}] 的 clipId={clip_id} 不在输入素材中")
        if clip_id in seen:
            fail("ITEM_INVALID", f"clipId={clip_id} 在 storyboard 中重复出现")
        seen.add(clip_id)
        included = item.get("included")
        if not isinstance(included, bool):
            fail("ITEM_INVALID", f"clipId={clip_id} 的 included 必须为布尔值 true/false")
        role_raw = _require_str(item, "role", "ITEM_INVALID", f"clipId={clip_id} 的 role").strip()
        if not included and (role_raw == "" or is_placeholder(role_raw)):
            role_norm = "备用"
        else:
            _check_text(role_raw, f"clipId={clip_id} 的 role", 1, MAX_ROLE_LEN, "ITEM_INVALID")
            role_norm = role_raw
        clip_in = clip_map[clip_id]
        shot_raw = _require_str(item, "shotType", "SHOT_TYPE_INVALID", f"clipId={clip_id} 的 shotType").strip()
        if not included and (shot_raw == "" or is_placeholder(shot_raw)):
            shot_upper = clip_in["shotType"].strip().upper()
        else:
            shot_upper = shot_raw.upper()
        if shot_upper not in SHOT_TYPES:
            fail("SHOT_TYPE_INVALID", f"clipId={clip_id} 的 shotType 非法：{shot_raw}（只允许 6 种景别枚举名）")
        purpose_raw = _require_str(item, "purpose", "ITEM_INVALID", f"clipId={clip_id} 的 purpose").strip()
        if not included and (purpose_raw == "" or is_placeholder(purpose_raw)):
            purpose_norm = "本轮不保留"
        else:
            _check_text(purpose_raw, f"clipId={clip_id} 的 purpose", MIN_PURPOSE_LEN, MAX_PURPOSE_LEN, "ITEM_INVALID")
            purpose_norm = purpose_raw
        subtitle_raw = _require_str(item, "subtitle", "ITEM_INVALID", f"clipId={clip_id} 的 subtitle").strip()
        silent = not (clip_in.get("voiceNote") or "").strip() and not (clip_in.get("subtitleDraft") or "").strip()
        if (silent or not included) and (subtitle_raw == "" or is_placeholder(subtitle_raw)):
            subtitle_norm = ""
        else:
            _check_text(subtitle_raw, f"clipId={clip_id} 的 subtitle", MIN_SUBTITLE_LEN, MAX_SUBTITLE_LEN, "ITEM_INVALID")
            subtitle_norm = subtitle_raw
        parsed.append({
            "clipId": clip_id, "included": included, "role": role_norm, "shotType": shot_upper,
            "purpose": purpose_norm, "subtitle": subtitle_norm,
        })

    if seen != set(clip_map.keys()):
        missing = sorted(set(clip_map.keys()) - seen)
        extra = sorted(seen - set(clip_map.keys()))
        fail("STORYBOARD_COVERAGE", f"storyboard 未覆盖全部素材：缺少 {missing}，多出 {extra}")

    included_count = sum(1 for p in parsed if p["included"])
    if included_count < 1:
        fail("NONE_INCLUDED", "storyboard 必须至少保留 1 个镜头")
    excluded = [p for p in parsed if not p["included"]]
    excluded_by_instr = excluded_by_instruction(case)
    max_excluded = max(1, len(excluded_by_instr))
    if len(excluded) > max_excluded:
        fail("EXCLUSION_NOT_ALLOWED", f"最多排除 {max_excluded} 个镜头（实际排除 {len(excluded)} 个）")
    for p in excluded:
        clip = clip_map[p["clipId"]]
        allowed_by_quality = bool(clip.get("lowQuality")) and not (clip.get("voiceNote") or "").strip()
        if not allowed_by_quality and p["clipId"] not in excluded_by_instr:
            fail("EXCLUSION_NOT_ALLOWED", f"clipId={p['clipId']} 画质正常或有真实口述，不能排除（仅允许排除无口述且低质的镜头，或本轮指令明确要求去掉的镜头）")

    vo = obj.get("voiceoverPoints")
    if not isinstance(vo, list):
        fail("VOICEOVER_INVALID", "缺少 voiceoverPoints 数组")
    if not (MIN_VOICEOVER_POINTS <= len(vo) <= MAX_VOICEOVER_POINTS):
        fail("VOICEOVER_INVALID", f"voiceoverPoints 需为 {MIN_VOICEOVER_POINTS}–{MAX_VOICEOVER_POINTS} 条，实际 {len(vo)} 条")
    points = []
    for i, v in enumerate(vo):
        if not isinstance(v, str):
            fail("VOICEOVER_INVALID", f"voiceoverPoints[{i}] 不是字符串")
        t = v.strip()
        _check_text(t, f"voiceoverPoints[{i}]", MIN_VOICEOVER_POINT_LEN, MAX_VOICEOVER_POINT_LEN, "VOICEOVER_INVALID")
        points.append(t)
    if len(set(points)) != len(points):
        fail("VOICEOVER_INVALID", "voiceoverPoints 存在重复条目")

    corpus = request_corpus(case)
    to_check = [("summary", summary.strip())]
    for p in parsed:
        to_check.append((f"clipId={p['clipId']} 的 purpose", p["purpose"]))
        to_check.append((f"clipId={p['clipId']} 的 subtitle", p["subtitle"]))
    for idx, pt in enumerate(points):
        to_check.append((f"voiceoverPoints[{idx}]", pt))
    for field, text in to_check:
        for m in NUMBER_RE.finditer(text):
            token = m.group(0)
            if token not in corpus:
                fail("FABRICATED_NUMBER", f"{field} 中的数字「{token}」未在输入素材中出现（疑似编造）：{text}")

    plan = {
        "summary": summary.strip(),
        "storyboard": [
            {
                "clipId": p["clipId"], "orderIndex": idx, "included": p["included"], "role": p["role"],
                "shotType": p["shotType"], "purpose": p["purpose"], "subtitle": p["subtitle"],
                "trimStartMs": 0, "trimEndMs": clip_map[p["clipId"]]["durationMs"],
                "durationMs": clip_map[p["clipId"]]["durationMs"], "source": "MODEL",
            }
            for idx, p in enumerate(parsed)
        ],
        "voiceoverPoints": points,
        "subtitleCopy": [
            {"clipId": p["clipId"], "text": p["subtitle"], "source": "MODEL_COPY"}
            for p in parsed if p["included"] and p["subtitle"]
        ],
    }
    return {"plan": plan}


def check(raw: str, case: dict) -> dict:
    """返回 {valid, errorCode, errorMessage, plan?}，不抛异常。"""
    try:
        res = parse_and_validate(raw, case)
        return {"valid": True, "errorCode": None, "errorMessage": None, "plan": res["plan"]}
    except CheckError as e:
        return {"valid": False, "errorCode": e.code, "errorMessage": e.message, "plan": None}
