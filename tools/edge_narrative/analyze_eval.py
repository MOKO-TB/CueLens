# -*- coding: utf-8 -*-
"""汇总桌面端实测结果：用 edge-narrative-v1 协议镜像校验每条真实输出，生成 evaluation_report.json 与 summary.md。"""
from __future__ import annotations

import json
import statistics
import sys
import time
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from prompt_spec import CASES, PROMPT_VERSION  # noqa: E402
from protocol_check import check  # noqa: E402

BASE = Path(__file__).resolve().parent
ART = BASE / "artifacts" / "desktop_eval"


def main() -> int:
    raw = json.loads((ART / "raw_outputs.json").read_text(encoding="utf-8"))
    cases = {c["caseId"]: c for c in CASES}
    rows = []
    for r in raw["runs"]:
        case = cases[r["caseId"]]
        text = r.get("cleanedOutput") or r.get("rawOutput") or ""
        res = check(text, case)
        t = r.get("timings", {})
        ev = t.get("eval_count")
        ev_ms = t.get("eval_ms")
        pe = t.get("prompt_eval_count")
        pe_ms = t.get("prompt_eval_ms")
        row = {
            "modelId": r["modelId"],
            "modelDisplayName": r["modelDisplayName"],
            "caseId": r["caseId"],
            "mode": r["mode"],
            "repeat": r.get("repeat", 0),
            "wallLatencyMs": r["wallLatencyMs"],
            "loadMs": t.get("load_ms"),
            "promptTokens": pe,
            "promptEvalMs": pe_ms,
            "completionTokens": ev,
            "evalMs": ev_ms,
            "evalTokensPerSec": round(ev / (ev_ms / 1000.0), 1) if ev and ev_ms else None,
            "peakWorkingSetMiB": round(r["peakWorkingSetBytes"] / 1048576.0, 1),
            "peakPrivateMiB": round(r.get("peakPrivateBytes", 0) / 1048576.0, 1),
            "jsonValid": res["valid"],
            "errorCode": res["errorCode"],
            "errorMessage": res["errorMessage"],
            "outputChars": len(text.strip()),
            "planSummary": (res["plan"] or {}).get("summary") if res["valid"] else None,
            "storyboardCount": len((res["plan"] or {}).get("storyboard", [])) if res["valid"] else None,
            "includedCount": sum(1 for s in (res["plan"] or {}).get("storyboard", []) if s["included"]) if res["valid"] else None,
            "voiceoverPoints": (res["plan"] or {}).get("voiceoverPoints") if res["valid"] else None,
            "cleanedOutput": text.strip(),
        }
        rows.append(row)

    # 聚合统计
    summary = {}
    for model_id in sorted({r["modelId"] for r in rows}):
        for mode in ("raw", "json_schema"):
            subset = [r for r in rows if r["modelId"] == model_id and r["mode"] == mode]
            if not subset:
                continue
            walls = [r["wallLatencyMs"] for r in subset]
            summary[f"{model_id}__{mode}"] = {
                "runs": len(subset),
                "valid": sum(1 for r in subset if r["jsonValid"]),
                "validRate": round(sum(1 for r in subset if r["jsonValid"]) / len(subset), 3),
                "wallLatencyMsMedian": round(statistics.median(walls), 1),
                "wallLatencyMsMin": round(min(walls), 1),
                "wallLatencyMsMax": round(max(walls), 1),
                "peakWorkingSetMiBMedian": round(statistics.median([r["peakWorkingSetMiB"] for r in subset]), 1),
                "evalTokensPerSecMedian": round(
                    statistics.median([r["evalTokensPerSec"] for r in subset if r["evalTokensPerSec"]]), 1
                ) if any(r["evalTokensPerSec"] for r in subset) else None,
                "errorCodes": [r["errorCode"] for r in subset if not r["jsonValid"]],
                "perCaseValid": {r["caseId"]: r["jsonValid"] for r in subset},
            }

    report = {
        "promptVersion": PROMPT_VERSION,
        "protocolVersion": "edge-narrative-v1",
        "generatedAt": time.strftime("%Y-%m-%dT%H:%M:%S%z"),
        "runner": raw.get("runner"),
        "threads": raw.get("threads"),
        "ctx": raw.get("ctx"),
        "maxTokens": raw.get("maxTokens"),
        "hardwareNote": "桌面 x86 CPU（AMD Ryzen 9 8945HX，32 逻辑核，仅用 4 线程；32GB 内存）——不是手机实测，不可当作端侧性能承诺",
        "aggregates": summary,
        "runs": [{k: v for k, v in r.items() if k != "cleanedOutput"} for r in rows],
    }
    (ART / "evaluation_report.json").write_text(json.dumps(report, ensure_ascii=False, indent=2), encoding="utf-8")

    lines = []
    lines.append("# 端侧小模型离线叙事规划 · 桌面端可行性实测汇总\n")
    lines.append(f"- 协议/提示词版本：`{PROMPT_VERSION}`")
    lines.append(f"- 推理栈：{raw.get('runner')}；线程 {raw.get('threads')}，上下文 {raw.get('ctx')}，最大生成 {raw.get('maxTokens')} tokens，temperature=0、top-k=1、seed=42")
    lines.append("- 硬件：桌面 x86 CPU（AMD Ryzen 9 8945HX，仅用 4 线程；32GB 内存）；**非手机实测**，不能当作端侧耗时/内存承诺\n")
    lines.append("| 模型 | 解码模式 | 有效/总数 | 墙钟时延 中位（最小–最大） | 峰值工作集 中位 | 生成速度 中位 | 未通过原因码 |")
    lines.append("|---|---|---|---|---|---|---|")
    for key, a in summary.items():
        model_id, mode = key.rsplit("__", 1)
        errs = "、".join(a["errorCodes"]) if a["errorCodes"] else "—"
        lines.append(
            f"| {model_id} | {mode} | {a['valid']}/{a['runs']} | {a['wallLatencyMsMedian']:.0f} ms（{a['wallLatencyMsMin']:.0f}–{a['wallLatencyMsMax']:.0f} ms） | "
            f"{a['peakWorkingSetMiBMedian']:.0f} MiB | {a['evalTokensPerSecMedian']} tok/s | {errs} |"
        )
    lines.append("\n## 逐条结果\n")
    lines.append("| 模型 | 样例 | 模式 | 墙钟时延(ms) | 生成 tokens | 峰值工作集(MiB) | 协议校验 | 说明 |")
    lines.append("|---|---|---|---|---|---|---|---|")
    for r in rows:
        verdict = "✅ 通过" if r["jsonValid"] else f"❌ {r['errorCode']}"
        note = (r["errorMessage"] or r.get("planSummary") or "").replace("|", "／")[:90]
        lines.append(
            f"| {r['modelDisplayName']} | {r['caseId']} | {r['mode']} | {r['wallLatencyMs']:.0f} | {r['completionTokens']} | "
            f"{r['peakWorkingSetMiB']:.0f} | {verdict} | {note} |"
        )
    (ART / "summary.md").write_text("\n".join(lines) + "\n", encoding="utf-8")

    # 控制台输出
    sys.stdout.reconfigure(encoding="utf-8")
    for r in rows:
        print(
            f"{r['modelId']:34s} {r['caseId']:16s} {r['mode']:11s} wall={r['wallLatencyMs']:7.0f}ms "
            f"outTok={r['completionTokens']} tps={r['evalTokensPerSec']} WS={r['peakWorkingSetMiB']:.0f}MiB "
            f"=> {'VALID' if r['jsonValid'] else 'INVALID ' + str(r['errorCode'])}"
        )
        if not r["jsonValid"]:
            print("      ", (r["errorMessage"] or "")[:180])
    print("saved:", ART / "evaluation_report.json")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
