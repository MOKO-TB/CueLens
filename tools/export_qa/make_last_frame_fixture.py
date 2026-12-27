#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""生成 P01 独立检查器用例夹具 `fixtures/vfr_long_last_frame.mp4`（确定性、纯字节级修改，不含真实素材）。

问题：S02 的 `qa_core.extract_frame_pts()` 读取 ffprobe 帧字段 `pkt_duration_time`，但 ffprobe 9 实际输出的是
`duration_time`；取不到时末帧显示间隔退回中位数（33.33 ms）。当 MP4 末帧真实显示时长明显长于中位数时
（VFR 尾帧 / 旧 S06 导出末帧），检查器会把画面显示结束时间算短，漏报超长/尾差。

本脚本先用 ffmpeg 从 `fixtures/normal.mp4` 生成无 B 帧的 VFR 基底（每 9 帧丢 1 帧，10.0 s，音频原样复制），
再把视频轨最后一个 stts 时长改为 0.2 s（3072 ticks @15360），并同步视频 mdhd/tkhd、elst、mvhd 的时长与
所有 stco 块偏移（moov 内插入 8 字节，文件其余部分后移 8 字节）。不改任何 PTS 或音频。
预期：真实画面显示结束 = 10.1667 s（音频约 10.045 s），检查器应报 DURATION_MISMATCH + TAIL_MISMATCH
（同时仍有 VFR）；旧版（末帧退回中位数）会误判画面结束 10.0 s 而漏报。

用法：python tools/export_qa/make_last_frame_fixture.py [--fixtures-dir tools/export_qa/fixtures] [--ffmpeg ffmpeg]
"""
from __future__ import annotations

import argparse
import hashlib
import os
import struct
import subprocess
import sys
import tempfile

HERE = os.path.dirname(os.path.abspath(__file__))


def walk_boxes(data, start, end, path, out):
    i = start
    while i + 8 <= end:
        size, typ = struct.unpack(">I4s", data[i:i + 8])
        hdr = 8
        if size == 1:
            size = struct.unpack(">Q", data[i + 8:i + 16])[0]
            hdr = 16
        elif size == 0:
            size = end - i
        if size < hdr or i + size > end:
            break
        t = typ.decode("latin1")
        p = i + hdr
        out.append((path + "/" + t, p, i, i + size))
        if t in ("moov", "trak", "mdia", "minf", "stbl", "edts"):
            walk_boxes(data, p, i + size, path + "/" + t, out)
        elif t == "meta":
            walk_boxes(data, p + 4, i + size, path + "/" + t, out)
        i += size


def main(argv=None):
    ap = argparse.ArgumentParser(description="生成 P01 末帧显示时长夹具")
    ap.add_argument("--fixtures-dir", default=os.path.join(HERE, "fixtures"))
    ap.add_argument("--ffmpeg", default=os.environ.get("FFMPEG", "ffmpeg"))
    args = ap.parse_args(argv)
    fixtures = os.path.abspath(args.fixtures_dir)
    normal = os.path.join(fixtures, "normal.mp4")
    dst = os.path.join(fixtures, "vfr_long_last_frame.mp4")
    tmp_dir = tempfile.mkdtemp(prefix="cuelens_p01_fixture_")
    src = os.path.join(tmp_dir, "vfr_nobf.mp4")
    subprocess.run([
        args.ffmpeg, "-y", "-v", "error", "-i", normal,
        "-vf", "select='not(eq(mod(n\\,9)\\,8))'", "-fps_mode", "vfr", "-bf", "0",
        "-c:v", "libx264", "-pix_fmt", "yuv420p", "-preset", "veryfast", "-crf", "26", "-g", "30",
        "-c:a", "copy", "-movflags", "+faststart", src,
    ], check=True)
    data = bytearray(open(src, "rb").read())
    boxes = []
    walk_boxes(data, 0, len(data), "", boxes)

    def one(pred):
        for path, p, bs, be in boxes:
            if pred(path):
                return path, p, bs, be
        raise SystemExit("box not found")

    # 视频 trak：按 moov/trak 绝对区间归属，hdlr 为 vide 的那条
    traks = [(bs, be) for path, p, bs, be in boxes if path == "/moov/trak"]
    video_range = None
    for tbs, tbe in traks:
        for path, p, bs, be in boxes:
            if tbs <= p < tbe and path.endswith("/hdlr"):
                handler = bytes(data[p + 8:p + 12]).decode("latin1", "replace")
                if handler == "vide":
                    video_range = (tbs, tbe)
                    break
        if video_range:
            break
    if not video_range:
        raise SystemExit("video trak not found")

    def find_in_trak(suffix):
        for path, p, bs, be in boxes:
            if video_range[0] <= p < video_range[1] and path.endswith(suffix):
                return path, p, bs, be
        raise SystemExit("missing " + suffix + " in video trak")

    # 视频 stts：最后一项必须是 count >= 1 的连续时长段，把它拆成 (count-1, old_delta) + (1, 3072)
    _, p_stts, bs_stts, be_stts = find_in_trak("/stts")
    count = struct.unpack(">I", data[p_stts + 4:p_stts + 8])[0]
    last_entry_off = p_stts + 8 + 8 * (count - 1)
    last_count, old_delta = struct.unpack(">II", data[last_entry_off:last_entry_off + 8])
    new_delta = 3072  # 3072 / 15360 = 0.2 s
    if last_count < 1 or old_delta >= new_delta:
        raise SystemExit("unexpected stts tail: %d x %d" % (last_count, old_delta))
    extra_media = new_delta - old_delta

    # 1) 在 stts 末尾插入 8 字节新条目，前一项 count 减 1
    insert_at = p_stts + 8 + 8 * count
    struct.pack_into(">I", data, last_entry_off, last_count - 1)
    data[insert_at:insert_at] = struct.pack(">II", 1, new_delta)
    struct.pack_into(">I", data, p_stts + 4, count + 1)

    # 2) 含插入点的祖先 box 尺寸 +8（恰为 stts / stbl / minf / mdia / trak / moov 六层）
    for path, p, bs, be in boxes:
        if bs < insert_at <= be and path.rsplit("/", 1)[-1] in ("moov", "trak", "mdia", "minf", "stbl", "stts"):
            size = struct.unpack(">I", data[bs:bs + 4])[0]
            struct.pack_into(">I", data, bs, size + 8)

    # 3) 所有 stco/co64 块偏移 + (插入的 8 字节)
    #    重新用旧 boxes 的 offsets 计算：box 本身在插入点之后的位置整体后移 8；stco 数据在插入点之前还是之后？
    #    stco 位于 stts 之后、同一 moov 内，其条目值指向 mdat 数据（插入点之后），故所有条目 +8。
    delta = 8
    for path, p, bs, be in boxes:
        if path.endswith("/stco"):
            pos = p + delta if p > insert_at else p
            n = struct.unpack(">I", data[pos + 4:pos + 8])[0]
            for k in range(n):
                off = pos + 8 + 4 * k
                old = struct.unpack(">I", data[off:off + 4])[0]
                struct.pack_into(">I", data, off, old + delta)
        elif path.endswith("/co64"):
            pos = p + delta if p > insert_at else p
            n = struct.unpack(">I", data[pos + 4:pos + 8])[0]
            for k in range(n):
                off = pos + 8 + 8 * k
                old = struct.unpack(">Q", data[off:off + 8])[0]
                struct.pack_into(">Q", data, off, old + delta)

    # 4) mdhd / tkhd / elst / mvhd 时长（位置在插入点之前的字段不受位移影响；重新用 boxes 定位）
    def shifted(p, bs):
        return p + delta if bs > insert_at else p

    _, p_mdhd, bs_mdhd, _ = find_in_trak("/mdhd")
    p_mdhd = shifted(p_mdhd, bs_mdhd)
    mdhd_ts = struct.unpack(">I", data[p_mdhd + 12:p_mdhd + 16])[0]
    mdhd_dur = struct.unpack(">I", data[p_mdhd + 16:p_mdhd + 20])[0]
    struct.pack_into(">I", data, p_mdhd + 16, mdhd_dur + extra_media)

    _, p_tkhd, bs_tkhd, _ = find_in_trak("/tkhd")
    p_tkhd = shifted(p_tkhd, bs_tkhd)
    tkhd_dur = struct.unpack(">I", data[p_tkhd + 20:p_tkhd + 24])[0]
    _, p_elst, bs_elst, _ = find_in_trak("/elst")
    p_elst = shifted(p_elst, bs_elst)
    elst_seg = struct.unpack(">I", data[p_elst + 8:p_elst + 12])[0]

    _, p_mvhd, bs_mvhd, _ = one(lambda x: x == "/moov/mvhd")
    p_mvhd = shifted(p_mvhd, bs_mvhd)
    movie_ts = struct.unpack(">I", data[p_mvhd + 12:p_mvhd + 16])[0]
    movie_dur = struct.unpack(">I", data[p_mvhd + 16:p_mvhd + 20])[0]
    extra_movie = int(round(extra_media * movie_ts / float(mdhd_ts)))
    struct.pack_into(">I", data, p_tkhd + 20, tkhd_dur + extra_movie)
    struct.pack_into(">I", data, p_elst + 8, elst_seg + extra_movie)
    struct.pack_into(">I", data, p_mvhd + 16, max(movie_dur, tkhd_dur + extra_movie))

    with open(dst, "wb") as f:
        f.write(data)
    sha = hashlib.sha256(data).hexdigest().upper()
    print("generated %s (%d bytes, sha256 %s)" % (dst, len(data), sha))
    print("video last frame: %.3f s -> %.3f s; video end -> %.4f s" % (
        old_delta / float(mdhd_ts), new_delta / float(mdhd_ts),
        (mdhd_dur + extra_media) / float(mdhd_ts)))
    return 0


if __name__ == "__main__":
    sys.exit(main())
