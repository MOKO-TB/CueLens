"""CueLens MobileCLIP-S0 端侧语义检索：桌面端参考预处理与分词（与 Android 端 Kotlin 实现逐运算对齐）。

- 图像：ARGB/RGB → 短边双线性缩放到 256（half-pixel center，先四舍六入五成双取整到 uint8）→ 中心裁切 256×256
  → /255 → NCHW float32（MobileCLIP 不使用 ImageNet 均值方差归一化）。
  与 Android 端 `MobileClipPreprocessor.kt` 使用同一公式与同样的 round-half-even 取整，整数结果逐字节一致。
- 文本：HuggingFace `tokenizers` 的 `tokenizer.json`（CLIP ByteLevel BPE）→ 截断到 77（保留 BOS/EOS，超长时第 77 位
  改为 EOS）→ 右侧补 pad_id=0 到 77。与 Android 端 `MobileClipTokenizer.kt` 及官方 open_clip tokenizer 输出一致。
"""
from __future__ import annotations

from pathlib import Path
from typing import Tuple

import numpy as np
from PIL import Image

IMAGE_SIZE = 256
BOS_ID = 49406
EOS_ID = 49407
PAD_ID = 0
CONTEXT_LENGTH = 77
EMBED_DIM = 512


def bilinear_resize_rgb(rgb_u8: np.ndarray, out_h: int, out_w: int) -> np.ndarray:
    """H x W x 3 uint8 → out_h x out_w x 3 float32（范围 0..255，half-pixel center，无抗锯齿）。"""
    if rgb_u8.ndim != 3 or rgb_u8.shape[2] != 3:
        raise ValueError("rgb_u8 must be HxWx3")
    src_h, src_w = int(rgb_u8.shape[0]), int(rgb_u8.shape[1])
    f32 = np.float32
    ys = (np.arange(out_h, dtype=f32) + f32(0.5)) * (f32(src_h) / f32(out_h)) - f32(0.5)
    xs = (np.arange(out_w, dtype=f32) + f32(0.5)) * (f32(src_w) / f32(out_w)) - f32(0.5)
    ys = np.clip(ys, f32(0.0), f32(src_h - 1))
    xs = np.clip(xs, f32(0.0), f32(src_w - 1))
    y0 = np.floor(ys).astype(np.int32)
    x0 = np.floor(xs).astype(np.int32)
    y1 = np.minimum(y0 + 1, src_h - 1)
    x1 = np.minimum(x0 + 1, src_w - 1)
    wy = (ys - y0.astype(f32)).astype(f32)[:, None, None]
    wx = (xs - x0.astype(f32)).astype(f32)[None, :, None]
    src = rgb_u8.astype(f32)
    a = src[y0][:, x0]
    b = src[y0][:, x1]
    c = src[y1][:, x0]
    d = src[y1][:, x1]
    top = a * (f32(1.0) - wx) + b * wx
    bottom = c * (f32(1.0) - wx) + d * wx
    return (top * (f32(1.0) - wy) + bottom * wy).astype(f32)


def resize_dims(width: int, height: int, out_size: int = IMAGE_SIZE) -> Tuple[int, int]:
    """短边缩放到 out_size 后的 (新宽, 新高)；另一维保持比例且不小于 out_size。"""
    if height <= width:
        new_h = out_size
        new_w = max(out_size, int(round(width * out_size / float(height))))
    else:
        new_w = out_size
        new_h = max(out_size, int(round(height * out_size / float(width))))
    return new_w, new_h


def preprocess_rgb(rgb_u8: np.ndarray, out_size: int = IMAGE_SIZE) -> np.ndarray:
    """H x W x 3 uint8 RGB → 3 x out_size x out_size float32（/255，与 Kotlin 端逐字节一致）。"""
    src_h, src_w = int(rgb_u8.shape[0]), int(rgb_u8.shape[1])
    new_w, new_h = resize_dims(src_w, src_h, out_size)
    f32 = np.float32
    ys = (np.arange(new_h, dtype=f32) + f32(0.5)) * (f32(src_h) / f32(new_h)) - f32(0.5)
    xs = (np.arange(new_w, dtype=f32) + f32(0.5)) * (f32(src_w) / f32(new_w)) - f32(0.5)
    ys = np.clip(ys, f32(0.0), f32(src_h - 1))
    xs = np.clip(xs, f32(0.0), f32(src_w - 1))
    y0 = np.floor(ys).astype(np.int32)
    x0 = np.floor(xs).astype(np.int32)
    y1 = np.minimum(y0 + 1, src_h - 1)
    x1 = np.minimum(x0 + 1, src_w - 1)
    wy = (ys - y0.astype(f32)).astype(f32)[:, None, None]
    wx = (xs - x0.astype(f32)).astype(f32)[None, :, None]
    src = rgb_u8.astype(f32)
    a = src[y0][:, x0]
    b = src[y0][:, x1]
    c = src[y1][:, x0]
    d = src[y1][:, x1]
    top = a * (f32(1.0) - wx) + b * wx
    bottom = c * (f32(1.0) - wx) + d * wx
    resized = top * (f32(1.0) - wy) + bottom * wy
    # 与 Kotlin `round(v).toInt().coerceIn(0, 255)`（round-half-even）+ /255f 对齐
    resized_u8 = np.clip(np.rint(resized), 0, 255).astype(np.uint8)
    top_px = (new_h - out_size) // 2
    left_px = (new_w - out_size) // 2
    crop = resized_u8[top_px : top_px + out_size, left_px : left_px + out_size]
    chw = (crop.astype(np.float32) / f32(255.0)).transpose(2, 0, 1)
    return np.ascontiguousarray(chw, dtype=np.float32)


def preprocess_argb(argb: np.ndarray, width: int, height: int, out_size: int = IMAGE_SIZE) -> np.ndarray:
    """0xFFRRGGBB 的 int32 像素数组（Android Bitmap.getPixels 排布）→ CHW。"""
    px = np.asarray(argb, dtype=np.uint32).reshape(height, width)
    r = ((px >> 16) & 0xFF).astype(np.uint8)
    g = ((px >> 8) & 0xFF).astype(np.uint8)
    b = (px & 0xFF).astype(np.uint8)
    rgb = np.ascontiguousarray(np.stack([r, g, b], axis=-1))
    return preprocess_rgb(rgb, out_size)


def load_rgb_u8(path: str | Path) -> np.ndarray:
    with Image.open(path) as im:
        return np.asarray(im.convert("RGB"), dtype=np.uint8)


def preprocess_path(path: str | Path, out_size: int = IMAGE_SIZE) -> np.ndarray:
    return preprocess_rgb(load_rgb_u8(path), out_size)


def load_tokenizer(tokenizer_json: str | Path):
    from tokenizers import Tokenizer

    return Tokenizer.from_file(str(tokenizer_json))


def encode_text_ids(tokenizer, text: str, max_length: int = CONTEXT_LENGTH) -> np.ndarray:
    """返回长度 77 的 int64 数组（BOS + 内容 + EOS，超长截断保 EOS，右侧补 pad_id=0）。"""
    ids = tokenizer.encode(text).ids
    if len(ids) > max_length:
        ids = ids[:max_length]
        ids[-1] = EOS_ID
    if len(ids) < max_length:
        ids = ids + [PAD_ID] * (max_length - len(ids))
    return np.asarray(ids, dtype=np.int64)


def l2_normalize(v: np.ndarray, eps: float = 1e-12) -> np.ndarray:
    arr = np.asarray(v, dtype=np.float32)
    norm = float(np.sqrt(np.maximum((arr.astype(np.float64) ** 2).sum(axis=-1), 0.0)))
    if norm < eps:
        return np.zeros_like(arr)
    return (arr.astype(np.float64) / norm).astype(np.float32)
