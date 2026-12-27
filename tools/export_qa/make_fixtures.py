#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""生成 S02 export_qa 的合成测试样例（确定性、脱敏、纯程序生成）。

所有画面与声音均为程序生成（ffmpeg lavfi + 纯 Python 写棋盘格/移动条 PNG），不含真实人物、环境或用户数据。
主片与补充片使用明显纯色与单频测试音，仅用于“明确标记的合成样本”；不可据此对真人片宣称通过。

说明：ffmpeg 9 的 drawbox 不再按帧重新计算 x/y 表达式，因此移动白条/白块统一用
“小 PNG + overlay 的 x/y 时间表达式”实现（overlay 默认逐帧求值）。

用法：
  python tools/export_qa/make_fixtures.py [--out-dir tools/export_qa/fixtures] [--ffmpeg <path>]
"""
from __future__ import annotations

import argparse
import hashlib
import json
import os
import struct
import subprocess
import sys
import zlib

HERE = os.path.dirname(os.path.abspath(__file__))
W, H = 640, 360
VW, VH = 360, 640  # 竖版补充片

MAIN_AUDIO_EXPR = (
    "0.055*sin(2*PI*330*t)*(0.75+0.25*sin(2*PI*0.5*t))"
    "+0.025*sin(2*PI*550*t)"
    "+0.30*sin(2*PI*2000*t)*lt(mod(t\\,1)\\,0.07)"
)


def sha256_file(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1024 * 1024), b""):
            h.update(chunk)
    return h.hexdigest().upper()


def write_png(path, width, height, rows, alpha=False):
    """rows: list of bytes/bytearray, each length width*(3 or 4) (RGB/RGBA)."""
    raw = b"".join(b"\x00" + bytes(r) for r in rows)

    def chunk(tag, data):
        c = struct.pack(">I", len(data)) + tag + data
        return c + struct.pack(">I", zlib.crc32(tag + data) & 0xFFFFFFFF)

    png = b"\x89PNG\r\n\x1a\n"
    png += chunk(b"IHDR", struct.pack(">IIBBBBB", width, height, 8, 6 if alpha else 2, 0, 0, 0))
    png += chunk(b"IDAT", zlib.compress(raw, 9))
    png += chunk(b"IEND", b"")
    with open(path, "wb") as f:
        f.write(png)


def write_checker(path, width, height, cell=16, light=(205, 210, 220), dark=(95, 105, 125)):
    rows = []
    for y in range(height):
        row = bytearray()
        for x in range(width):
            c = light if ((x // cell) + (y // cell)) % 2 == 0 else dark
            row.extend(c)
        rows.append(row)
    write_png(path, width, height, rows)


def write_bar(path, width, height, rgb=(255, 255, 255), alpha=255):
    row = bytearray()
    for _ in range(width):
        row.extend((rgb[0], rgb[1], rgb[2], alpha))
    write_png(path, width, height, [bytearray(row) for _ in range(height)], alpha=True)


def main(argv=None):
    ap = argparse.ArgumentParser(description="生成 S02 合成测试样例")
    ap.add_argument("--out-dir", default=os.path.join(HERE, "fixtures"))
    ap.add_argument("--ffmpeg", default=os.environ.get("FFMPEG", "ffmpeg"))
    args = ap.parse_args(argv)
    out = os.path.abspath(args.out_dir)
    os.makedirs(out, exist_ok=True)
    ffmpeg = args.ffmpeg
    log = []

    def run(label, fargs):
        cmd = [ffmpeg, "-y", "-v", "error"] + fargs
        cp = subprocess.run(cmd, cwd=out, stdout=subprocess.PIPE, stderr=subprocess.PIPE)
        err = cp.stderr.decode("utf-8", "replace").strip()
        log.append({"label": label, "args": fargs, "returncode": cp.returncode, "stderr_tail": err[-600:] if err else ""})
        if cp.returncode != 0:
            raise RuntimeError("ffmpeg failed for %s (exit %s): %s" % (label, cp.returncode, err[-1200:]))

    # 0) 棋盘格遮罩图与移动条/移动块（RGBA）
    write_checker(os.path.join(out, "checker_main.png"), 128, 54)   # 0.75–0.95 × 0.70–0.85
    write_checker(os.path.join(out, "checker_supp.png"), 147, 72)   # 0.05–0.28 × 0.05–0.25
    write_checker(os.path.join(out, "checker_vert.png"), 108, 160)  # 0.35–0.65 × 0.35–0.60
    write_bar(os.path.join(out, "bar_wide.png"), 48, H, (255, 255, 255), 153)   # white@0.6
    write_bar(os.path.join(out, "bar_vert.png"), VW, 36, (255, 255, 255), 115)  # white@0.45（CROP 后约占输出高度 18%，避免均值色漂移过大）
    write_bar(os.path.join(out, "bar_tc.png"), 24, H, (255, 255, 255), 255)     # 纯白时间码扫掠条
    write_bar(os.path.join(out, "mover_main.png"), 40, 40, (255, 255, 255), 204)  # white@0.8

    # 1) 主片原声参考 WAV（16 kHz 立体声 PCM；纯程序合成：330 Hz + 550 Hz 连续音 + 每秒 2 kHz 70 ms 蜂鸣；
    #    不含 1000/1200/1500 Hz 成分，便于特征音泄漏测量。
    #    注意：与 main_base 一样用 -ac 2 把单声道 aevalsrc 上混为立体声（每声道 -3 dB），
    #    这样参考与导出的左声道电平一致，RMS 增益应≈0 dB，而不是固定的 -3 dB 上混差。）
    run("main_ref_wav", [
        "-f", "lavfi", "-i", "aevalsrc=%s:s=16000:d=10" % MAIN_AUDIO_EXPR,
        "-ac", "2", "-c:a", "pcm_s16le", "main_base_audio_reference.wav",
    ])

    # 2) 主片底片：深蓝底 0x16306e + 顶部进度条 + 移动白块 + 右下棋盘格遮罩 + 原声（48 kHz AAC 立体声）
    run("main_base", [
        "-f", "lavfi", "-i", "color=c=0x16306e:s=%dx%d:r=30:d=10" % (W, H),
        "-i", "mover_main.png",
        "-i", "checker_main.png",
        "-f", "lavfi", "-i", "aevalsrc=%s:s=48000:d=10" % MAIN_AUDIO_EXPR,
        "-filter_complex",
        "[0:v]drawbox=x=0:y=0:w=%d:h=6:color=0x60a5fa:t=fill[bg];"
        "[bg][1:v]overlay=x='mod(t*64\\,560)':y=150[o1];"
        "[o1][2:v]overlay=x=480:y=252[v]" % W,
        "-map", "[v]", "-map", "3:a", "-ac", "2",
        "-c:v", "libx264", "-pix_fmt", "yuv420p", "-preset", "veryfast", "-crf", "26", "-g", "30",
        "-c:a", "aac", "-b:a", "128k", "-t", "10", "-movflags", "+faststart", "main_base.mp4",
    ])

    # 3) 横版补充片：亮橙 0xff7a00 + 移动白条 + 左上棋盘格遮罩 + 1000 Hz 0.04375 特征音
    run("supp_wide", [
        "-f", "lavfi", "-i", "color=c=0xff7a00:s=%dx%d:r=30:d=3" % (W, H),
        "-i", "bar_wide.png",
        "-i", "checker_supp.png",
        "-f", "lavfi", "-i", "aevalsrc=0.04375*sin(2*PI*1000*t):s=48000:d=3",
        "-filter_complex",
        "[0:v][1:v]overlay=x='mod(t*140\\,500)':y=0[o1];"
        "[o1][2:v]overlay=x=32:y=18[v]",
        "-map", "[v]", "-map", "3:a", "-ac", "2",
        "-c:v", "libx264", "-pix_fmt", "yuv420p", "-preset", "veryfast", "-crf", "26", "-g", "30",
        "-c:a", "aac", "-b:a", "128k", "-t", "3", "-movflags", "+faststart", "supp_wide.mp4",
    ])

    # 4) 竖版补充片：亮洋红 0xff00aa + 移动白条 + 中部棋盘格遮罩 + 1500 Hz 0.04375 特征音
    run("supp_vert", [
        "-f", "lavfi", "-i", "color=c=0xff00aa:s=%dx%d:r=30:d=3" % (VW, VH),
        "-i", "bar_vert.png",
        "-i", "checker_vert.png",
        "-f", "lavfi", "-i", "aevalsrc=0.04375*sin(2*PI*1500*t):s=48000:d=3",
        "-filter_complex",
        "[0:v][1:v]overlay=x=0:y='mod(t*180\\,520)'[o1];"
        "[o1][2:v]overlay=x=126:y=224[v]",
        "-map", "[v]", "-map", "3:a", "-ac", "2",
        "-c:v", "libx264", "-pix_fmt", "yuv420p", "-preset", "veryfast", "-crf", "26", "-g", "30",
        "-c:a", "aac", "-b:a", "128k", "-t", "3", "-movflags", "+faststart", "supp_vert.mp4",
    ])

    # 5) 时间码补充片（源起点 0.5 s 测试用）：青绿 0x00a080；t<0.5 s 灰 0x606060 前标记；
    #    t>=2.5 s 蓝 0x5050ff 后标记；白色竖条 0..3 s 线性扫过 x=0..616；1200 Hz 0.05 特征音。
    run("supp_tc", [
        "-f", "lavfi", "-i", "color=c=0x00a080:s=%dx%d:r=30:d=3" % (W, H),
        "-i", "bar_tc.png",
        "-i", "checker_supp.png",
        "-f", "lavfi", "-i", "aevalsrc=0.05*sin(2*PI*1200*t):s=48000:d=3",
        "-filter_complex",
        "[0:v]drawbox=x=0:y=0:w=%d:h=%d:color=0x606060:t=fill:enable='lt(t,0.5)',"
        "drawbox=x=0:y=0:w=%d:h=%d:color=0x5050ff:t=fill:enable='gte(t,2.5)'[bg];"
        "[bg][1:v]overlay=x='(t/3)*616':y=0[o1];"
        "[o1][2:v]overlay=x=32:y=18[v]" % (W, H, W, H),
        "-map", "[v]", "-map", "3:a", "-ac", "2",
        "-c:v", "libx264", "-pix_fmt", "yuv420p", "-preset", "veryfast", "-crf", "26", "-g", "30",
        "-c:a", "aac", "-b:a", "128k", "-t", "3", "-movflags", "+faststart", "supp_tc.mp4",
    ])

    def overlay_cmd(label, inputs, filter_complex, maps, duration, out_name):
        fargs = []
        for inp in inputs:
            fargs += ["-i", inp]
        fargs += ["-filter_complex", filter_complex] + maps
        fargs += ["-c:v", "libx264", "-pix_fmt", "yuv420p", "-preset", "veryfast", "-crf", "26", "-g", "30",
                  "-c:a", "aac", "-b:a", "128k", "-t", str(duration), "-movflags", "+faststart", out_name]
        run(label, fargs)

    # 6) 正常样例：主片 + 3–5 s 横版 FIT 补充片（主片原声持续，补充片静音）
    overlay_cmd(
        "normal", ["main_base.mp4", "supp_wide.mp4"],
        "[1:v]setpts=PTS+3/TB[s];[0:v][s]overlay=enable='gte(t,3)*lt(t,5)':eof_action=pass[v]",
        ["-map", "[v]", "-map", "0:a"], 10, "normal.mp4",
    )

    # 7) 双换画面正常样例：3–5 s 横版 FIT + 6–7.5 s 竖版 CROP
    overlay_cmd(
        "double_1x", ["main_base.mp4", "supp_wide.mp4", "supp_vert.mp4"],
        "[1:v]setpts=PTS+3/TB[s1];"
        "[2:v]scale=%d:%d:force_original_aspect_ratio=increase,crop=%d:%d,setpts=PTS+6/TB[s2];"
        "[0:v][s1]overlay=enable='gte(t,3)*lt(t,5)':eof_action=pass[v1];"
        "[v1][s2]overlay=enable='gte(t,6)*lt(t,7.5)':eof_action=pass[v]" % (W, H, W, H),
        ["-map", "[v]", "-map", "0:a"], 10, "double_1x.mp4",
    )

    # 8) 故意画面错移：补充片窗口整体后移 0.5 s（3.5–5.5 s，期望 3.0–5.0 s）
    overlay_cmd(
        "vshift", ["main_base.mp4", "supp_wide.mp4"],
        "[1:v]setpts=PTS+3.5/TB[s];[0:v][s]overlay=enable='gte(t,3.5)*lt(t,5.5)':eof_action=pass[v]",
        ["-map", "[v]", "-map", "0:a"], 10, "vshift.mp4",
    )

    # 9) 故意音频错移：在 normal 基础上音频整体延迟 150 ms
    run("audio_shift", [
        "-i", "normal.mp4", "-map", "0:v", "-map", "0:a",
        "-af", "adelay=150:all=1", "-c:v", "copy", "-c:a", "aac", "-b:a", "128k",
        "-t", "10", "-movflags", "+faststart", "audio_shift.mp4",
    ])

    # 10) 补充片混音泄漏：3–5 s 混入 1000 Hz 0.04375（模拟补充片原音泄漏进成片）
    run("supp_mixed", [
        "-i", "normal.mp4",
        "-f", "lavfi", "-i", "aevalsrc=0.04375*sin(2*PI*1000*t)*between(t\\,3\\,5):s=48000:d=10",
        "-filter_complex", "[1:a]aformat=channel_layouts=stereo[a1];[0:a][a1]amix=inputs=2:duration=first:normalize=0[a]",
        "-map", "0:v", "-map", "[a]", "-c:v", "copy", "-c:a", "aac", "-b:a", "128k",
        "-t", "10", "-movflags", "+faststart", "supp_mixed.mp4",
    ])

    # 11) 截断：画面与音频同时截到 7.0 s（期望 10.0 s）
    run("truncated", [
        "-i", "normal.mp4", "-t", "7",
        "-c:v", "libx264", "-pix_fmt", "yuv420p", "-preset", "veryfast", "-crf", "26", "-g", "30",
        "-c:a", "aac", "-b:a", "128k", "-movflags", "+faststart", "truncated.mp4",
    ])

    # 12) 尾长差：画面截到 7.0 s、音频保留 10.0 s（非设计尾音）
    run("tail_mismatch", [
        "-i", "normal.mp4",
        "-filter_complex", "[0:v]trim=duration=7,setpts=PTS-STARTPTS[v];[0:a]atrim=duration=10,asetpts=PTS-STARTPTS[a]",
        "-map", "[v]", "-map", "[a]",
        "-c:v", "libx264", "-pix_fmt", "yuv420p", "-preset", "veryfast", "-crf", "26", "-g", "30",
        "-c:a", "aac", "-b:a", "128k", "-movflags", "+faststart", "tail_mismatch.mp4",
    ])

    # 13) 可变帧率：每 9 帧丢 1 帧并保留原始 PTS（-fps_mode vfr）
    run("vfr", [
        "-i", "normal.mp4", "-vf", "select='not(eq(mod(n\\,9)\\,8))'", "-fps_mode", "vfr",
        "-c:v", "libx264", "-pix_fmt", "yuv420p", "-preset", "veryfast", "-crf", "26", "-g", "30",
        "-c:a", "copy", "-movflags", "+faststart", "vfr.mp4",
    ])

    # 14) 无音轨
    run("no_audio", [
        "-i", "normal.mp4", "-map", "0:v", "-c:v", "copy", "-an", "-movflags", "+faststart", "no_audio.mp4",
    ])

    # 15) 裁剪 1.0 s 起点：主片源 [1.0, 9.0] s → 输出 8.0 s；补充片 3–5 s 对应源 [4.0, 6.0] s
    run("main_trim", [
        "-ss", "1", "-t", "8", "-i", "main_base.mp4",
        "-c:v", "libx264", "-pix_fmt", "yuv420p", "-preset", "veryfast", "-crf", "26", "-g", "30",
        "-c:a", "aac", "-b:a", "128k", "-movflags", "+faststart", "main_trim.mp4",
    ])
    overlay_cmd(
        "trim_1s", ["main_trim.mp4", "supp_wide.mp4"],
        "[1:v]setpts=PTS+3/TB[s];[0:v][s]overlay=enable='gte(t,3)*lt(t,5)':eof_action=pass[v]",
        ["-map", "[v]", "-map", "0:a"], 8, "trim_1s.mp4",
    )
    try:
        os.remove(os.path.join(out, "main_trim.mp4"))
    except OSError:
        pass

    # 16) 补充片源起点 0.5 s：正常（输出 3–5 s 显示补充片源 0.5–2.5 s）
    overlay_cmd(
        "start_ok", ["main_base.mp4", "supp_tc.mp4"],
        "[1:v]setpts=PTS+2.5/TB[s];[0:v][s]overlay=enable='gte(t,3)*lt(t,5)':eof_action=pass[v]",
        ["-map", "[v]", "-map", "0:a"], 10, "start_ok.mp4",
    )
    # 17) 负例：播放器重复加起点（显示补充片源 1.0–3.0 s，尾部露出后标记蓝）
    overlay_cmd(
        "start_double", ["main_base.mp4", "supp_tc.mp4"],
        "[1:v]setpts=PTS+2/TB[s];[0:v][s]overlay=enable='gte(t,3)*lt(t,5)':eof_action=pass[v]",
        ["-map", "[v]", "-map", "0:a"], 10, "start_double.mp4",
    )
    # 18) 负例：忽略起点（显示补充片源 0.0–2.0 s，头部露出前标记灰）
    overlay_cmd(
        "start_ignored", ["main_base.mp4", "supp_tc.mp4"],
        "[1:v]setpts=PTS+3/TB[s];[0:v][s]overlay=enable='gte(t,3)*lt(t,5)':eof_action=pass[v]",
        ["-map", "[v]", "-map", "0:a"], 10, "start_ignored.mp4",
    )

    # 19) 未标记片（非纯色标记，模拟实拍/测试图）：用于验证工具拒绝自动通过，转人工检查
    run("manual_unmarked", [
        "-f", "lavfi", "-i", "smptebars=s=%dx%d:r=30:d=6" % (W, H),
        "-f", "lavfi", "-i", "aevalsrc=0.05*sin(2*PI*440*t)+0.30*sin(2*PI*2000*t)*lt(mod(t\\,1)\\,0.07):s=48000:d=6",
        "-ac", "2", "-c:v", "libx264", "-pix_fmt", "yuv420p", "-preset", "veryfast", "-crf", "28", "-g", "30",
        "-c:a", "aac", "-b:a", "128k", "-t", "6", "-movflags", "+faststart", "manual_unmarked.mp4",
    ])

    # 20) 损坏文件（用于验证解码失败标记 SKIP）
    with open(os.path.join(out, "corrupt_not_a_video.mp4"), "wb") as f:
        f.write(b"NOT-A-VALID-MP4-FIXTURE\x00" * 4)

    # 清理临时图片（仅保留生成产物，可重复生成）
    for png in ("checker_main.png", "checker_supp.png", "checker_vert.png", "bar_wide.png",
                "bar_vert.png", "bar_tc.png", "mover_main.png"):
        try:
            os.remove(os.path.join(out, png))
        except OSError:
            pass

    files = []
    for name in sorted(os.listdir(out)):
        if name == "manifest.json":
            continue
        p = os.path.join(out, name)
        if os.path.isfile(p):
            files.append({"file": name, "size_bytes": os.path.getsize(p), "sha256": sha256_file(p)})
    try:
        ver = subprocess.run([ffmpeg, "-version"], stdout=subprocess.PIPE, stderr=subprocess.PIPE).stdout.decode("utf-8", "replace").splitlines()[0]
    except Exception:
        ver = "unknown"
    manifest = {
        "generator": "tools/export_qa/make_fixtures.py",
        "ffmpeg_version": ver,
        "note": "全部为程序生成的脱敏合成样例（纯色/测试音/棋盘格遮罩/扫掠条时间码），不含真实人物或用户素材；不可用于对真人片宣称通过。",
        "files": files,
        "commands": log,
    }
    with open(os.path.join(out, "manifest.json"), "w", encoding="utf-8") as f:
        json.dump(manifest, f, ensure_ascii=False, indent=2)
    total = sum(x["size_bytes"] for x in files)
    print("generated %d files in %s (%.1f KB)" % (len(files), out, total / 1024.0))
    for x in files:
        print("  %-32s %8d B  %s" % (x["file"], x["size_bytes"], x["sha256"][:16]))
    return 0


if __name__ == "__main__":
    sys.exit(main())
