# -*- coding: utf-8 -*-
"""端侧小模型离线叙事规划 · 桌面端可行性实测脚本（llama.cpp + GGUF，CPU）。

用法（PowerShell）：
  python tools/edge_narrative/run_desktop_eval.py --probe-root <临时目录>\\probe \
      --out-dir tools/edge_narrative/artifacts/desktop_eval [--smoke]

说明：
- 仅用于桌面端可行性评估与采集真实输出/时延/内存；Android 端不包含推理运行时。
- 通过 subprocess 调用 llama.cpp 官方 win-cpu-x64 预编译包中的 llama-cli.exe，
  以 temperature=0、top-k=1、固定 seed=42、4 线程运行，每 50ms 轮询子进程峰值工作集内存。
"""
from __future__ import annotations

import argparse
import json
import os
import re
import subprocess
import sys
import threading
import time
from pathlib import Path

import psutil

sys.path.insert(0, str(Path(__file__).resolve().parent))
from prompt_spec import CASES, JSON_SCHEMA, PROMPT_VERSION, SYSTEM_PROMPT, build_user_prompt  # noqa: E402

MODELS = [
    {
        "modelId": "qwen2.5-0.5b-instruct-q4_k_m",
        "displayName": "Qwen2.5-0.5B-Instruct Q4_K_M",
        "file": "qwen2.5-0.5b-instruct-q4_k_m.gguf",
    },
    {
        "modelId": "qwen2.5-1.5b-instruct-q4_k_m",
        "displayName": "Qwen2.5-1.5B-Instruct Q4_K_M",
        "file": "qwen2.5-1.5b-instruct-q4_k_m.gguf",
    },
]

def parse_timings(log_text: str) -> dict:
    """解析 llama.cpp 的 common_perf_print 日志（--log-file 输出）。"""
    out = {}
    for line in log_text.splitlines():
        if "common_perf_print" not in line:
            continue
        m = re.search(r"(load|prompt eval|eval|total) time\s*=\s*([0-9.]+)\s*ms\s*/\s*(\d+)\s*(tokens|runs)", line)
        if m:
            key = m.group(1).replace(" ", "_")
            out[key + "_ms"] = float(m.group(2))
            out[key + "_count"] = int(m.group(3))
            m2 = re.search(r"([0-9.]+)\s*(tokens|ms) per (token|run)", line)
            if m2:
                out[key + "_unit"] = f"{m2.group(1)} {m2.group(2)}/{m2.group(3)}"
        m3 = re.search(r"([0-9.]+)\s*tokens per second", line)
        if m3 and "prompt eval" not in line and "eval time" not in line:
            out["eval_tokens_per_sec"] = float(m3.group(1))
    return out


def chatml_prompt(system_prompt: str, user_prompt: str) -> str:
    """Qwen2.5 的 ChatML 模板（与 Android 端未来真实 runner 使用的提示词一致）。"""
    return (
        "<|im_start|>system\n" + system_prompt + "<|im_end|>\n"
        "<|im_start|>user\n" + user_prompt + "<|im_end|>\n"
        "<|im_start|>assistant\n"
    )


def clean_generated(raw: str) -> str:
    txt = raw.replace("[end of text]", "")
    return txt.strip()


def run_once(
    llama_completion: Path,
    model_path: Path,
    system_prompt: str,
    user_prompt: str,
    threads: int,
    ctx: int,
    max_tokens: int,
    schema_path: Path | None,
    work_dir: Path,
    tag: str,
    timeout_sec: int = 600,
) -> dict:
    prompt_file = work_dir / f"{tag}.prompt.txt"
    prompt_file.write_text(chatml_prompt(system_prompt, user_prompt), encoding="utf-8", newline="")
    stdout_file = work_dir / f"{tag}.stdout.txt"
    log_file = work_dir / f"{tag}.log.txt"
    cmd = [
        str(llama_completion),
        "-m", str(model_path),
        "-f", str(prompt_file),
        "-no-cnv",
        "-n", str(max_tokens),
        "--temp", "0",
        "--top-k", "1",
        "--seed", "42",
        "-t", str(threads),
        "-c", str(ctx),
        "--no-display-prompt",
        "--simple-io",
        "--log-file", str(log_file),
    ]
    if schema_path is not None:
        cmd += ["-jf", str(schema_path)]

    env = dict(os.environ)
    env["PYTHONIOENCODING"] = "utf-8"
    t0 = time.perf_counter()
    with open(stdout_file, "wb") as out_f, open(os.devnull, "wb") as err_f:
        proc = subprocess.Popen(
            cmd, stdin=subprocess.DEVNULL, stdout=out_f, stderr=err_f, cwd=str(work_dir), env=env
        )
        peak_ws = 0
        peak_rss = 0
        stop_flag = threading.Event()

        def poll_mem():
            nonlocal peak_ws, peak_rss
            try:
                p = psutil.Process(proc.pid)
                while not stop_flag.is_set():
                    try:
                        mi = p.memory_info()
                        peak_ws = max(peak_ws, mi.rss)
                        try:
                            peak_rss = max(peak_rss, mi.private)
                        except Exception:
                            pass
                    except psutil.Error:
                        break
                    time.sleep(0.05)
            except psutil.Error:
                pass

        th = threading.Thread(target=poll_mem, daemon=True)
        th.start()
        try:
            exit_code = proc.wait(timeout=timeout_sec)
        except subprocess.TimeoutExpired:
            proc.kill()
            exit_code = -9
        stop_flag.set()
        th.join(timeout=1.0)
    elapsed_ms = (time.perf_counter() - t0) * 1000.0
    raw_stdout = stdout_file.read_bytes().decode("utf-8", errors="replace")
    log_text = log_file.read_bytes().decode("utf-8", errors="replace") if log_file.exists() else ""
    timings = parse_timings(log_text)
    return {
        "tag": tag,
        "mode": "json_schema" if schema_path is not None else "raw",
        "threads": threads,
        "ctx": ctx,
        "maxTokens": max_tokens,
        "exitCode": exit_code,
        "wallLatencyMs": round(elapsed_ms, 1),
        "peakWorkingSetBytes": peak_ws,
        "peakPrivateBytes": peak_rss,
        "timings": timings,
        "rawOutput": raw_stdout,
        "cleanedOutput": clean_generated(raw_stdout),
        "logTail": "\n".join(
            [l for l in log_text.splitlines() if "common_perf_print" in l][-8:]
        ),
        "promptChars": len(user_prompt),
        "systemPromptChars": len(system_prompt),
    }


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--probe-root", required=True)
    ap.add_argument("--out-dir", required=True)
    ap.add_argument("--threads", type=int, default=4)
    ap.add_argument("--ctx", type=int, default=2048)
    ap.add_argument("--max-tokens", type=int, default=512)
    ap.add_argument("--repeat", type=int, default=1, help="重复运行次数（取中位数时延）")
    ap.add_argument("--models", default="qwen2.5-0.5b-instruct-q4_k_m,qwen2.5-1.5b-instruct-q4_k_m")
    ap.add_argument("--cases", default="")
    ap.add_argument("--modes", default="raw,json_schema")
    ap.add_argument("--smoke", action="store_true", help="只跑 0.5B 的第一个样例 raw 模式各 1 次")
    args = ap.parse_args()

    probe_root = Path(args.probe_root).resolve()
    out_dir = Path(args.out_dir).resolve()
    work_dir = out_dir / "runs"
    work_dir.mkdir(parents=True, exist_ok=True)
    llama_cli = probe_root / "bin" / "llama" / "llama-completion.exe"
    if not llama_cli.exists():
        print(f"llama-completion not found: {llama_cli}", file=sys.stderr)
        return 2

    schema_path = out_dir / "edge_narrative_v1.schema.json"
    schema_path.write_text(json.dumps(JSON_SCHEMA, ensure_ascii=False, indent=2), encoding="utf-8")

    selected_models = [m for m in MODELS if m["modelId"] in args.models.split(",")]
    selected_cases = [c for c in CASES if (not args.cases or c["caseId"] in args.cases.split(","))]
    modes = args.modes.split(",")
    repeat = args.repeat
    if args.smoke:
        selected_models = selected_models[:1]
        selected_cases = selected_cases[:1]
        modes = ["raw"]
        repeat = 1

    runs = []
    for model in selected_models:
        model_path = probe_root / "models" / model["file"]
        if not model_path.exists():
            print(f"[skip] missing model {model_path}")
            continue
        for case in selected_cases:
            user_prompt = build_user_prompt(case)
            prompt_file = out_dir / f"prompt_{case['caseId']}.txt"
            prompt_file.write_text(SYSTEM_PROMPT + "\n\n" + user_prompt + "\n", encoding="utf-8")
            for mode in modes:
                for rep in range(repeat):
                    tag = f"{model['modelId']}__{case['caseId']}__{mode}__r{rep}"
                    print(f"[run] {tag}", flush=True)
                    res = run_once(
                        llama_completion=llama_cli,
                        model_path=model_path,
                        system_prompt=SYSTEM_PROMPT,
                        user_prompt=user_prompt,
                        threads=args.threads,
                        ctx=args.ctx,
                        max_tokens=args.max_tokens,
                        schema_path=schema_path if mode == "json_schema" else None,
                        work_dir=work_dir,
                        tag=tag,
                    )
                    res.update(
                        {
                            "modelId": model["modelId"],
                            "modelDisplayName": model["displayName"],
                            "caseId": case["caseId"],
                            "repeat": rep,
                        }
                    )
                    runs.append(res)
                    print(
                        f"    exit={res['exitCode']} wall={res['wallLatencyMs']}ms "
                        f"peakWS={res['peakWorkingSetBytes'] / 1048576:.1f}MiB "
                        f"eval={res['timings'].get('eval_tokens_per_sec', '?')} tok/s",
                        flush=True,
                    )

    payload = {
        "promptVersion": PROMPT_VERSION,
        "generatedAt": time.strftime("%Y-%m-%dT%H:%M:%S%z"),
        "runner": "llama.cpp b13526 llama-completion.exe (win-cpu-x64, CPU only, ChatML, -no-cnv, temp=0, top-k=1, seed=42)",
        "threads": args.threads,
        "ctx": args.ctx,
        "maxTokens": args.max_tokens,
        "systemPrompt": SYSTEM_PROMPT,
        "jsonSchema": JSON_SCHEMA,
        "cases": CASES,
        "runs": runs,
    }
    if args.smoke:
        out_file = out_dir / "smoke.json"
    else:
        out_file = out_dir / "raw_outputs.json"
    out_file.write_text(json.dumps(payload, ensure_ascii=False, indent=2), encoding="utf-8")
    print(f"saved: {out_file}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
