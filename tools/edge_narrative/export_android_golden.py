# -*- coding: utf-8 -*-
"""导出 Android JVM 单测黄金资源：
- app/src/test/resources/edge_narrative/prompts.json：提示词/协议一致性黄金（Python 与 Kotlin 必须逐字一致）
- app/src/test/resources/edge_narrative/real_runs.json：桌面端真实模型输出（llama.cpp 跑出的原始文本）+ 协议镜像判定结果
"""
from __future__ import annotations

import json
import re
import sys
from pathlib import Path

import numpy as np

sys.path.insert(0, str(Path(__file__).resolve().parent))
from prompt_spec import (  # noqa: E402
    BGM_LABELS, CASES, JSON_SCHEMA, PROMPT_VERSION, SYSTEM_PROMPT, build_user_prompt,
)
from protocol_check import check, excluded_by_instruction  # noqa: E402

BASE = Path(__file__).resolve().parent
ART = BASE / "artifacts" / "desktop_eval"
OUT = BASE.parents[1] / "android" / "app" / "src" / "test" / "resources" / "edge_narrative"

CATEGORY_ENUM = {"地点/店名": "PLACE", "价格/花费": "PRICE", "时间/营业": "TIME", "其他事实": "OTHER"}


def find_scores(q: int, low: bool):
    """找一组 sharpness/exposure/stability，使 Kotlin 公式 (s*0.4f+e*0.25f+t*0.35f).toInt() == q 且低质阈值判定 == low。"""
    for s in range(max(0, q - 12), min(100, q + 12) + 1):
        for e in range(max(0, q - 12), min(100, q + 12) + 1):
            for t in range(max(0, q - 12), min(100, q + 12) + 1):
                val = int(np.float32(np.float32(s) * np.float32(0.4) + np.float32(e) * np.float32(0.25) + np.float32(t) * np.float32(0.35)))
                if val == q and ((s < 38 or e < 35 or t < 42) == low):
                    return s, e, t
    raise RuntimeError(f"no score triple for q={q} low={low}")


def main() -> int:
    OUT.mkdir(parents=True, exist_ok=True)
    cases_out = []
    for case in CASES:
        clips_out = []
        for c in case["clips"]:
            s, e, t = find_scores(c["qualityScore"], c["lowQuality"])
            clips_out.append({
                "clipId": c["clipId"], "order": c["order"], "shotType": c["shotType"], "durationMs": c["durationMs"],
                "qualityScore": c["qualityScore"], "lowQuality": c["lowQuality"],
                "voiceNote": c["voiceNote"], "subtitleDraft": c["subtitleDraft"], "locationHint": c["locationHint"],
                "sharpnessScore": s, "exposureScore": e, "stabilityScore": t,
            })
        facts_out = [
            {"category": CATEGORY_ENUM[f["categoryLabel"]], "categoryLabel": f["categoryLabel"], "value": f["value"], "clipId": f["clipId"]}
            for f in case.get("facts", [])
        ]
        cases_out.append({
            "caseId": case["caseId"], "title": case["title"], "userIntent": case["userIntent"],
            "style": case["style"], "bgm": case["bgm"], "bgmLabel": BGM_LABELS[case["bgm"]],
            "targetDurationSec": case.get("targetDurationSec", 0), "editInstruction": case.get("editInstruction", ""),
            "clips": clips_out, "facts": facts_out,
            "excludedByInstruction": sorted(excluded_by_instruction(case)),
            "userPrompt": build_user_prompt(case),
        })
    prompts = {
        "promptVersion": PROMPT_VERSION, "protocolVersion": "edge-narrative-v1",
        "systemPrompt": SYSTEM_PROMPT, "jsonSchema": JSON_SCHEMA, "cases": cases_out,
    }
    (OUT / "prompts.json").write_text(json.dumps(prompts, ensure_ascii=False, indent=2), encoding="utf-8")

    raw = json.loads((ART / "raw_outputs.json").read_text(encoding="utf-8"))
    case_map = {c["caseId"]: c for c in CASES}
    runs_out = []
    for r in raw["runs"]:
        text = (r.get("cleanedOutput") if r.get("cleanedOutput") is not None else r.get("rawOutput") or "").strip()
        res = check(text, case_map[r["caseId"]])
        runs_out.append({
            "modelId": r["modelId"], "modelDisplayName": r["modelDisplayName"], "caseId": r["caseId"], "mode": r["mode"],
            "rawOutput": text, "expectedValid": res["valid"], "expectedErrorCode": res["errorCode"],
            "expectedErrorMessage": res["errorMessage"],
            "wallLatencyMs": r["wallLatencyMs"], "peakWorkingSetBytes": r["peakWorkingSetBytes"],
            "completionTokens": r.get("timings", {}).get("eval_count"),
        })
    real = {"promptVersion": PROMPT_VERSION, "protocolVersion": "edge-narrative-v1", "source": "tools/edge_narrative/artifacts/desktop_eval/raw_outputs.json", "runs": runs_out}
    (OUT / "real_runs.json").write_text(json.dumps(real, ensure_ascii=False, indent=2), encoding="utf-8")
    print(f"wrote {OUT / 'prompts.json'} ({len(cases_out)} cases)")
    print(f"wrote {OUT / 'real_runs.json'} ({len(runs_out)} runs; valid={sum(1 for x in runs_out if x['expectedValid'])})")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
