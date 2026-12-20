"""4 倍超采样生成 CueLens 极简纯白风格 App 图标及全套 Android Mipmap 资源。"""

import os
from PIL import Image, ImageDraw


BG_WHITE = (255, 255, 255, 255)
INK_BLACK = (17, 19, 24, 255)
CORAL_RED = (255, 59, 48, 255)
SUBTLE_BORDER = (230, 232, 236, 255)


def draw_master_icon(size: int = 2048) -> Image.Image:
    img = Image.new("RGBA", (size, size), BG_WHITE)
    draw = ImageDraw.Draw(img)

    # 按 108dp 自适应网格映射比例（中心主体落在 24..84 安全区内）
    s = size / 108.0

    # 外层极简取景器圆角框
    box = [round(25 * s), round(25 * s), round(83 * s), round(83 * s)]
    stroke_w = round(5.2 * s)
    radius = round(12 * s)
    draw.rounded_rectangle(box, radius=radius, outline=INK_BLACK, width=stroke_w)

    # 中心播放/剪辑三角符号
    tri = [
        (round(44.5 * s), round(40.5 * s)),
        (round(67.5 * s), round(54.0 * s)),
        (round(44.5 * s), round(67.5 * s)),
    ]
    draw.polygon(tri, fill=INK_BLACK)

    # 右上角朱红 REC 圆点
    cx, cy, r = 70.0 * s, 38.0 * s, 4.8 * s
    draw.ellipse([round(cx - r), round(cy - r), round(cx + r), round(cy + r)], fill=CORAL_RED)

    return img


def make_round_mask(img: Image.Image) -> Image.Image:
    size = img.width
    mask = Image.new("L", (size, size), 0)
    d = ImageDraw.Draw(mask)
    d.ellipse([0, 0, size - 1, size - 1], fill=255)
    out = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    out.paste(img, (0, 0), mask)
    return out


def main() -> None:
    master = draw_master_icon(2048)

    # 1) 文档展示图 1024x1024
    doc_icon = master.resize((1024, 1024), Image.Resampling.LANCZOS)
    repo_root = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
    assets_dir = os.path.join(repo_root, "assets")
    os.makedirs(assets_dir, exist_ok=True)
    doc_icon.save(os.path.join(assets_dir, "app_icon.png"))
    print("Saved d:\\bisai\\docs\\app_icon.png (1024x1024)")

    # 2) 全套 Android 传统密度 Mipmap（含极细浅灰外框避免白底图标融进浅色桌面）
    master_with_border = master.copy()
    d = ImageDraw.Draw(master_with_border)
    d.rounded_rectangle(
        [16, 16, master_with_border.width - 17, master_with_border.height - 17],
        radius=420,
        outline=SUBTLE_BORDER,
        width=28,
    )

    densities = {
        "mipmap-mdpi": 48,
        "mipmap-hdpi": 72,
        "mipmap-xhdpi": 96,
        "mipmap-xxhdpi": 144,
        "mipmap-xxxhdpi": 192,
    }
    res_root = os.path.join(repo_root, "android", "app", "src", "main", "res")
    for folder, px in densities.items():
        out_dir = os.path.join(res_root, folder)
        os.makedirs(out_dir, exist_ok=True)

        sq = master_with_border.resize((px, px), Image.Resampling.LANCZOS)
        sq.save(os.path.join(out_dir, "ic_launcher.png"))

        rnd_base = master.resize((px, px), Image.Resampling.LANCZOS)
        rnd = make_round_mask(rnd_base)
        ImageDraw.Draw(rnd).ellipse([0, 0, px - 1, px - 1], outline=SUBTLE_BORDER, width=max(1, px // 48))
        rnd.save(os.path.join(out_dir, "ic_launcher_round.png"))

        print(f"Generated {folder} ({px}px)")


if __name__ == "__main__":
    main()
