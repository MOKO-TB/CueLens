#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""export_qa 自测：逐案运行工具，核对判定与失败码是否与 case.json 的 expected_* 一致，
并验证批量模式、匿名化、缺 ffmpeg（SKIP）与非法 case（ERROR）守卫。

用法：
  python tools/export_qa/selftest.py --out-dir deliverables/S02/results

退出码：0 = 全部期望匹配（负例均被工具抓到）；1 = 存在不匹配或运行异常。
注意：selftest 退出码 0 不代表所有样例 PASS，而是代表“工具判定与预期一致”；批量结果本身见 <out-dir>/results.csv。
"""
from __future__ import annotations

import argparse
import csv
import glob
import json
import os
import shutil
import subprocess
import sys
import tempfile

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(os.path.dirname(HERE))
TOOL = os.path.join(HERE, "export_qa.py")
sys.path.insert(0, HERE)
import qa_core as core  # noqa: E402


def run_tool(args, timeout=600):
    cmd = [sys.executable, TOOL] + args
    cp = subprocess.run(cmd, stdout=subprocess.PIPE, stderr=subprocess.PIPE, timeout=timeout)
    return cp.returncode, cp.stdout.decode("utf-8", "replace"), cp.stderr.decode("utf-8", "replace"), cmd


def compare(result, case):
    exp_v = case.get("expected_verdict")
    exp_codes = sorted(case.get("expected_codes", []) or [])
    act_v = result.get("verdict")
    codes = result.get("codes", {}) or {}
    fails = sorted(codes.get("fail", []) or [])
    manuals = sorted(codes.get("manual", []) or [])
    skips = sorted(codes.get("skip", []) or [])
    notes = sorted(codes.get("notes", []) or [])
    problems = []
    if act_v != exp_v:
        problems.append("verdict: expected %s, got %s" % (exp_v, act_v))
    if result.get("exit_code") != core.EXIT_CODES.get(exp_v):
        problems.append("exit_code: expected %s, got %s" % (core.EXIT_CODES.get(exp_v), result.get("exit_code")))
    if exp_v == "FAIL":
        if fails != exp_codes:
            problems.append("fail codes: expected %s, got %s" % (exp_codes, fails))
    elif exp_v == "MANUAL_REQUIRED":
        if manuals != exp_codes:
            problems.append("manual codes: expected %s, got %s" % (exp_codes, manuals))
        if fails:
            problems.append("unexpected fail codes: %s" % fails)
    elif exp_v == "SKIP":
        if not set(exp_codes).issubset(set(skips)):
            problems.append("skip codes %s missing expected %s" % (skips, exp_codes))
        if fails or manuals:
            problems.append("unexpected fail/manual codes: %s / %s" % (fails, manuals))
    elif exp_v == "PASS":
        if fails or manuals:
            problems.append("unexpected fail/manual codes: %s / %s" % (fails, manuals))
        affecting = [c["code"] for c in result.get("checks", []) if c.get("status") == "SKIP" and c.get("affects_verdict", True)]
        if affecting:
            problems.append("unexpected verdict-affecting SKIP: %s" % affecting)
    return problems, {
        "actual_verdict": act_v, "actual_exit_code": result.get("exit_code"),
        "actual_fail_codes": ";".join(fails), "actual_manual_codes": ";".join(manuals),
        "actual_skip_codes": ";".join(skips), "actual_note_codes": ";".join(notes),
    }


def main(argv=None):
    ap = argparse.ArgumentParser(description="export_qa 自测")
    ap.add_argument("--cases-dir", default=os.path.join(HERE, "cases"))
    ap.add_argument("--out-dir", default=os.path.join(ROOT, "deliverables", "S02", "results"))
    ap.add_argument("--keep-per-case", action="store_true")
    args = ap.parse_args(argv)
    out_dir = os.path.abspath(args.out_dir)
    os.makedirs(out_dir, exist_ok=True)
    case_files = sorted(glob.glob(os.path.join(os.path.abspath(args.cases_dir), "*.case.json")))
    if not case_files:
        print("ERROR: no case files in", args.cases_dir)
        return 1

    rows = []
    all_ok = True
    tmp_root = tempfile.mkdtemp(prefix="export_qa_selftest_")
    try:
        for cf in case_files:
            with open(cf, "r", encoding="utf-8") as f:
                case = json.load(f)
            cid = case.get("case_id") or os.path.splitext(os.path.basename(cf))[0]
            per_dir = os.path.join(tmp_root, "per_case", cid)
            rc, out, err, cmd = run_tool(["--case", cf, "--out-dir", per_dir, "--anonymize", "--quiet"])
            res_path = os.path.join(per_dir, "results.json")
            problems = []
            result = None
            if os.path.isfile(res_path):
                with open(res_path, "r", encoding="utf-8") as f:
                    data = json.load(f)
                result = data["results"][0]
                problems, info = compare(result, case)
                if rc != result.get("exit_code"):
                    problems.append("process exit %s != result exit_code %s" % (rc, result.get("exit_code")))
            else:
                info = {}
                problems.append("no results.json produced (rc=%s, stderr=%s)" % (rc, err[-300:]))
            ok = not problems
            all_ok = all_ok and ok
            row = {
                "case_id": cid, "title": case.get("title", ""),
                "expected_verdict": case.get("expected_verdict"),
                "expected_codes": ";".join(case.get("expected_codes", []) or []),
                "actual_verdict": info.get("actual_verdict"),
                "actual_exit_code": info.get("actual_exit_code"),
                "actual_fail_codes": info.get("actual_fail_codes"),
                "actual_manual_codes": info.get("actual_manual_codes"),
                "actual_skip_codes": info.get("actual_skip_codes"),
                "actual_note_codes": info.get("actual_note_codes"),
                "match": "YES" if ok else "NO",
                "problems": " | ".join(problems),
                "command": "python tools/export_qa/export_qa.py --case %s --out-dir <tmp>/%s --anonymize --quiet" % (
                    os.path.relpath(cf, ROOT).replace("\\", "/"), cid),
                "process_exit_code": rc,
            }
            rows.append(row)
            print("[%s] %-26s expected=%-15s actual=%-15s exit=%s %s" % (
                "OK" if ok else "XX", cid, row["expected_verdict"], row["actual_verdict"], rc,
                ("; ".join(problems)) if problems else ""))

        # ---- 守卫测试 ----
        guards = []

        # 1) 缺 ffmpeg/ffprobe → SKIP(FFMPEG_MISSING)，退出码 3
        cid = "syn_normal"
        cf = os.path.join(os.path.abspath(args.cases_dir), cid + ".case.json")
        gdir = os.path.join(tmp_root, "guard_missing_ffmpeg")
        rc, out, err, cmd = run_tool(["--case", cf, "--out-dir", gdir, "--quiet",
                                      "--ffmpeg", os.path.join(tmp_root, "no_ffmpeg.exe"),
                                      "--ffprobe", os.path.join(tmp_root, "no_ffprobe.exe")])
        ok = rc == 3
        detail = "exit=%s" % rc
        if os.path.isfile(os.path.join(gdir, "results.json")):
            with open(os.path.join(gdir, "results.json"), "r", encoding="utf-8") as f:
                g = json.load(f)["results"][0]
            ok = ok and g["verdict"] == "SKIP" and "FFMPEG_MISSING" in g["codes"]["skip"]
            detail += " verdict=%s skip=%s" % (g["verdict"], g["codes"]["skip"])
        guards.append({"guard": "missing_ffmpeg_ffprobe", "expected": "SKIP(FFMPEG_MISSING), exit 3",
                       "ok": ok, "detail": detail, "command": " ".join(cmd)})

        # 2) 非法 case（事件映射自相矛盾）→ ERROR，退出码 4
        bad_dir = os.path.join(tmp_root, "bad_case")
        os.makedirs(bad_dir, exist_ok=True)
        with open(cf, "r", encoding="utf-8") as f:
            bad = json.load(f)
        bad["case_id"] = "syn_bad_mapping"
        bad["events"][0]["expected_output_window_s"] = [3.5, 5.5]
        bad["expected_verdict"] = "ERROR"
        bad_path = os.path.join(bad_dir, "syn_bad_mapping.case.json")
        with open(bad_path, "w", encoding="utf-8") as f:
            json.dump(bad, f, ensure_ascii=False, indent=2)
        gdir = os.path.join(tmp_root, "guard_bad_case")
        rc, out, err, cmd = run_tool(["--case", bad_path, "--out-dir", gdir, "--quiet"])
        ok = rc == 4
        detail = "exit=%s" % rc
        if os.path.isfile(os.path.join(gdir, "results.json")):
            with open(os.path.join(gdir, "results.json"), "r", encoding="utf-8") as f:
                g = json.load(f)["results"][0]
            ok = ok and g["verdict"] == "ERROR" and any("不一致" in n.get("detail", "") for n in g.get("notes", []))
            detail += " verdict=%s notes=%s" % (g["verdict"], [n.get("code") for n in g.get("notes", [])])
        guards.append({"guard": "inconsistent_case_mapping", "expected": "ERROR, exit 4", "ok": ok,
                       "detail": detail, "command": " ".join(cmd)})

        # 3) 批量模式输出到 out-dir（交付物）并核对与逐案结果一致、匿名化生效、批量退出码=1
        batch_dir = out_dir
        rc, out, err, cmd = run_tool(["--batch", os.path.abspath(args.cases_dir), "--out-dir", batch_dir, "--anonymize", "--quiet"])
        batch_ok = rc == 1
        batch_detail = "exit=%s" % rc
        with open(os.path.join(batch_dir, "results.json"), "r", encoding="utf-8") as f:
            bdata = json.load(f)
        bmap = {r["case_id"]: r for r in bdata["results"]}
        mism = []
        for row in rows:
            br = bmap.get(row["case_id"])
            if br is None:
                mism.append("%s missing in batch" % row["case_id"])
                continue
            if br["verdict"] != row["actual_verdict"] or br["exit_code"] != row["actual_exit_code"]:
                mism.append("%s batch(%s/%s) != per-case(%s/%s)" % (
                    row["case_id"], br["verdict"], br["exit_code"], row["actual_verdict"], row["actual_exit_code"]))
        if mism:
            batch_ok = False
            batch_detail += "; " + "; ".join(mism)
        leak_tokens = (ROOT, ROOT.replace("\\", "/"), "C:\\Users\\", "D:\\bisai", "/Users/")
        for fn in ("results.csv", "report.md", "results.json", "boundary_frames.csv", "irregular_frames.csv"):
            fp = os.path.join(batch_dir, fn)
            if not os.path.isfile(fp):
                batch_ok = False
                batch_detail += "; missing %s" % fn
                continue
            with open(fp, "r", encoding="utf-8", newline="") as f:
                text = f.read()
            leaked = [tok for tok in leak_tokens if tok in text]
            if leaked:
                batch_ok = False
                batch_detail += "; path leak in %s: %s" % (fn, leaked)
        guards.append({"guard": "batch_mode_and_anonymize", "expected": "exit 1; per-case == batch; no absolute path in results.csv",
                       "ok": batch_ok, "detail": batch_detail, "command": " ".join(cmd)})
        for g in guards:
            all_ok = all_ok and g["ok"]
            print("[%s] guard %-28s %s — %s" % ("OK" if g["ok"] else "XX", g["guard"], g["expected"], g["detail"]))

        # ---- 写自测报告 ----
        csv_path = os.path.join(out_dir, "selftest_results.csv")
        cols = ["case_id", "title", "expected_verdict", "expected_codes", "actual_verdict", "actual_exit_code",
                "actual_fail_codes", "actual_manual_codes", "actual_skip_codes", "actual_note_codes",
                "match", "problems", "command", "process_exit_code"]
        with open(csv_path, "w", encoding="utf-8", newline="") as f:
            w = csv.DictWriter(f, fieldnames=cols)
            w.writeheader()
            for row in rows:
                w.writerow({k: ("" if row.get(k) is None else row.get(k)) for k in cols})
        md = []
        md.append("# export_qa 自测报告")
        md.append("")
        md.append("- 工具：`tools/export_qa/export_qa.py` + `tools/export_qa/selftest.py`")
        md.append("- 用例目录：`%s`（%d 个 case）" % (os.path.relpath(os.path.abspath(args.cases_dir), ROOT).replace("\\", "/"), len(rows)))
        md.append("- 自测结论：**%s**（%d/%d 个 case 与期望一致；守卫测试 %d/%d 通过）" % (
            "全部匹配" if all_ok else "存在不匹配", sum(1 for r in rows if r["match"] == "YES"), len(rows),
            sum(1 for g in guards if g["ok"]), len(guards)))
        md.append("- 说明：负例被判 FAIL 是预期行为，因此批量结果退出码为 1；selftest 退出码 0 表示“工具判定与预期一致、负例均被抓到”。")
        md.append("")
        md.append("## 逐案期望与实际")
        md.append("")
        md.append("| case_id | 期望判定 | 期望码 | 实际判定 | 进程退出码 | 实际失败码 | 实际人工码 | 实际跳过码 | 备注码 | 匹配 |")
        md.append("| :--- | :--- | :--- | :--- | ---: | :--- | :--- | :--- | :--- | :--- |")
        for r in rows:
            md.append("| `%s` | %s | %s | %s | %s | %s | %s | %s | %s | %s |" % (
                r["case_id"], r["expected_verdict"], r["expected_codes"] or "-", r["actual_verdict"],
                r["actual_exit_code"], r["actual_fail_codes"] or "-", r["actual_manual_codes"] or "-",
                r["actual_skip_codes"] or "-", r["actual_note_codes"] or "-",
                "YES" if r["match"] == "YES" else "NO：" + r["problems"]))
        md.append("")
        md.append("## 守卫测试")
        md.append("")
        md.append("| 守卫 | 期望 | 结果 | 实测 |")
        md.append("| :--- | :--- | :--- | :--- |")
        for g in guards:
            md.append("| %s | %s | %s | %s |" % (g["guard"], g["expected"], "PASS" if g["ok"] else "FAIL", g["detail"]))
        md.append("")
        md.append("## 复跑命令")
        md.append("")
        md.append("```powershell")
        md.append("python tools/export_qa/selftest.py --out-dir deliverables/S02/results")
        md.append("python tools/export_qa/export_qa.py --batch tools/export_qa/cases --out-dir deliverables/S02/results --anonymize")
        md.append("```")
        md.append("")
        with open(os.path.join(out_dir, "selftest_report.md"), "w", encoding="utf-8") as f:
            f.write("\n".join(md) + "\n")
        print("selftest: %s (%d/%d cases matched, %d/%d guards ok)" % (
            "ALL OK" if all_ok else "MISMATCH", sum(1 for r in rows if r["match"] == "YES"), len(rows),
            sum(1 for g in guards if g["ok"]), len(guards)))
        print("outputs:", csv_path, os.path.join(out_dir, "selftest_report.md"))
        return 0 if all_ok else 1
    finally:
        if args.keep_per_case:
            print("kept temp dir:", tmp_root)
        else:
            shutil.rmtree(tmp_root, ignore_errors=True)


if __name__ == "__main__":
    sys.exit(main())
