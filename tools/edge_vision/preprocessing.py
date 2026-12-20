"""CueLens 自研端侧景别/美学模型的共享预处理（Python 参考实现）。

本文件中的双线性缩放公式与 Android 端 `RgbTensorPreprocessor.kt` 保持逐运算一致：
  - 输入：H x W x 3 的 uint8 RGB 像素；
  - 输出：48 x 48 的双线性缩放结果，再按 /255 归一化为 NCHW float32（0..1）。
  - 采用 half-pixel center（align_corners=False）：src = (dst + 0.5) * (srcLen / dstLen) - 0.5，
    坐标截断到 [0, srcLen - 1]，先横向后纵向做 `a*(1-w) + b*w` 插值。
"""
from __future__ import annotations

from pathlib import Path
from typing import Tuple

import numpy as np
from PIL import Image

INPUT_SIZE = 48
IMAGENET_MEAN = None  # 不使用 ImageNet 均值，端侧只做 /255 归一化


def bilinear_resize_rgb(rgb_u8: np.ndarray, out_h: int, out_w: int) -> np.ndarray:
    """把 H x W x 3 的 uint8 RGB 图像双线性缩放到 out_h x out_w（float32，范围 0..255）。"""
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


def resize_to_input(rgb_u8: np.ndarray, size: int = INPUT_SIZE) -> np.ndarray:
    """返回 uint8 的 size x size x 3 缩放图像（四舍五入），用于缓存与端侧对拍。"""
    resized = bilinear_resize_rgb(rgb_u8, size, size)
    return np.clip(np.rint(resized), 0, 255).astype(np.uint8)


def rgb_u8_to_chw(rgb_u8_small: np.ndarray) -> np.ndarray:
    """把 size x size x 3 的 uint8 RGB 转为 3 x size x size 的 float32（/255）。"""
    x = rgb_u8_small.astype(np.float32) / np.float32(255.0)
    return np.ascontiguousarray(x.transpose(2, 0, 1), dtype=np.float32)


def chw_from_source_rgb(rgb_u8: np.ndarray, size: int = INPUT_SIZE) -> np.ndarray:
    """直接从原图做双线性缩放并归一化（与端侧从 YUV/Bitmap 采样的语义一致）。"""
    return rgb_u8_to_chw(resize_to_input(rgb_u8, size))


def load_rgb_u8(path: str | Path) -> np.ndarray:
    with Image.open(path) as im:
        return np.asarray(im.convert("RGB"), dtype=np.uint8)


def preprocess_path(path: str | Path, size: int = INPUT_SIZE) -> np.ndarray:
    return chw_from_source_rgb(load_rgb_u8(path), size)


def preprocess_pil(im: Image.Image, size: int = INPUT_SIZE) -> np.ndarray:
    return chw_from_source_rgb(np.asarray(im.convert("RGB"), dtype=np.uint8), size)


def random_crop_resize_chw(
    rgb_u8: np.ndarray,
    rng: np.random.Generator,
    min_scale: float = 0.82,
    size: int = INPUT_SIZE,
) -> np.ndarray:
    """景别训练用数据增强：随机裁切 82%~100% 区域后再双线性缩放到 size x size。"""
    h, w = rgb_u8.shape[:2]
    scale = float(rng.uniform(min_scale, 1.0))
    crop_h = max(8, int(round(h * scale)))
    crop_w = max(8, int(round(w * scale)))
    top = int(rng.integers(0, h - crop_h + 1))
    left = int(rng.integers(0, w - crop_w + 1))
    crop = rgb_u8[top : top + crop_h, left : left + crop_w]
    return chw_from_source_rgb(crop, size)


def luma_grid_from_rgb(rgb_u8: np.ndarray, out_h: int = 24, out_w: int = 32) -> np.ndarray:
    """复现端侧 32x24 亮度采样网格（BT.601），用于评测现有启发式与手工权重 MLP。

    端侧直接对 Y 平面做最近格点采样；这里对 RGB 先转亮度再做双线性缩放并取整，
    与端侧采样网格的语义一致，像素级会有轻微取整差异（已在说明中标注）。
    """
    scaled = bilinear_resize_rgb(rgb_u8, out_h, out_w)
    luma = 0.299 * scaled[..., 0] + 0.587 * scaled[..., 1] + 0.114 * scaled[..., 2]
    return np.clip(np.rint(luma), 0, 255).astype(np.int32)


def rgb_u8_to_int_argb(rgb_u8: np.ndarray) -> np.ndarray:
    """把 HxWx3 uint8 打包为 0xFFRRGGBB（与 Android Bitmap.getPixels 的 ARGB_8888 排布一致）。"""
    r = rgb_u8[..., 0].astype(np.int32)
    g = rgb_u8[..., 1].astype(np.int32)
    b = rgb_u8[..., 2].astype(np.int32)
    return (0xFF << 24) | (r << 16) | (g << 8) | b


def tuple_shape(arr: np.ndarray) -> Tuple[int, ...]:
    return tuple(int(v) for v in arr.shape)
