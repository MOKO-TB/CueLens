"""生成 CueLens 桌面小组件的静态预览图（previewImage）。

用途：在离线环境用本机绘图库（Pillow，`ImageDraw` 充当 Canvas）按 CueLens 调色板绘制 4×2 预览图，
输出到 `android/app/src/main/res/drawable-nodpi/widget_preview_*.png`，供 Android 11 及以下桌面 /
不读取 previewLayout 的启动器在组件选择器中展示。Android 12+ 的组件选择器同时提供 `previewLayout`
（真实布局 XML，由系统按实际数据主题绘制），不依赖这些静态图。

说明：
- 预览图只用于组件选择器示意，展示的是示例文案（"西湖周末日记"），不是真实用户数据；
- 不新增任何联网依赖；运行脚本不会修改 APK 资源以外的文件；
- 运行：`python tools/generate_widget_previews.py`（需要 Pillow 与任意一款已安装中文字体）。
"""
from PIL import Image, ImageDraw, ImageFont
import os

OUT = os.path.normpath(os.path.join(os.path.dirname(__file__), "..", "android", "app", "src", "main", "res", "drawable-nodpi"))
os.makedirs(OUT, exist_ok=True)

W, H = 520, 228
CARD = (255, 255, 255, 255)
BORDER = (230, 232, 236, 255)
INK = (17, 19, 24, 255)
INK2 = (107, 114, 128, 255)
PANEL = (248, 250, 252, 255)
SEC = (242, 243, 245, 255)
BLUE = (37, 99, 235, 255)
GREEN = (4, 120, 87, 255)
GREEN_SOFT = (236, 253, 245, 255)
AMBER = (180, 83, 9, 255)
AMBER_SOFT = (255, 251, 235, 255)

FONT_CANDIDATES = {
    False: [
        r"C:\Windows\Fonts\msyh.ttc",
        r"C:\Windows\Fonts\Deng.ttf",
        "/System/Library/Fonts/PingFang.ttc",
        "/usr/share/fonts/opentype/noto/NotoSansCJK-Regular.ttc",
        "/usr/share/fonts/truetype/wqy/wqy-zenhei.ttc",
    ],
    True: [
        r"C:\Windows\Fonts\msyhbd.ttc",
        r"C:\Windows\Fonts\Dengb.ttf",
        "/System/Library/Fonts/PingFang.ttc",
        "/usr/share/fonts/opentype/noto/NotoSansCJK-Bold.ttc",
        "/usr/share/fonts/truetype/wqy/wqy-zenhei.ttc",
    ],
}


def font(size, bold=False):
    for path in FONT_CANDIDATES[bold]:
        if os.path.exists(path):
            return ImageFont.truetype(path, size)
    return ImageFont.load_default()


def rr(d, box, radius, fill=None, outline=None, width=1):
    d.rounded_rectangle(box, radius=radius, fill=fill, outline=outline, width=width)


def text(d, xy, s, size=15, color=INK, bold=False, anchor="la"):
    d.text(xy, s, font=font(size, bold), fill=color, anchor=anchor)


def card_base():
    img = Image.new("RGBA", (W, H), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    rr(d, (2, 2, W - 2, H - 2), 36, fill=CARD, outline=BORDER, width=2)
    return img, d


def badge(d, right_x, y, label, fg=BLUE, bg=SEC, size=15, h=30):
    f = font(size, True)
    w = int(d.textlength(label, font=f)) + 26
    x0 = right_x - w
    rr(d, (x0, y, right_x, y + h), h // 2, fill=bg, outline=BORDER, width=1)
    text(d, (x0 + 13, y + h / 2), label, size, fg, True, "lm")


def header(d, title, badge_label, badge_fg=BLUE, badge_bg=SEC):
    text(d, (28, 22), title, 23, INK, True, "la")
    badge(d, W - 28, 20, badge_label, badge_fg, badge_bg)


def button(d, box, label, primary=True, accent=False, size=17, radius=18):
    x0, y0, x1, y1 = box
    if primary:
        rr(d, box, radius, fill=INK)
        color = (255, 255, 255, 255)
    else:
        rr(d, box, radius, fill=SEC, outline=BORDER, width=1)
        color = BLUE if accent else INK
    text(d, ((x0 + x1) / 2, (y0 + y1) / 2), label, size, color, True, "mm")


def draw_ring(d, cx, cy, r, pct, fg=BLUE, track=BORDER, width=13):
    box = (cx - r, cy - r, cx + r, cy + r)
    d.arc(box, 0, 360, fill=track, width=width)
    if pct > 0:
        d.arc(box, -90, -90 + 360 * pct / 100, fill=fg, width=width)


def generate():
    # 1. 随拍工作台
    img, d = card_base()
    header(d, "西湖周末日记", "分镜 3/5")
    text(d, (28, 58), "已录 6 段 · 成片 1 分 12 秒 · 本地隐私保护", 15, INK2)
    text(d, (28, 118), "下一镜：咖啡特写（特写 · 画质偏低）", 15, BLUE, True)
    button(d, (28, 160, 216, 206), "电影专业开拍", True)
    button(d, (224, 160, 361, 206), "AI 剪辑台", False)
    button(d, (369, 160, 492, 206), "语义相册", False, True)
    img.save(os.path.join(OUT, "widget_preview_quick.png"))

    # 2. 项目进度
    img, d = card_base()
    header(d, "西湖周末日记", "3/5 镜", GREEN, GREEN_SOFT)
    draw_ring(d, 84, 128, 46, 60)
    text(d, (84, 128), "60%", 19, INK, True, "mm")
    text(d, (150, 84), "下一镜：咖啡特写（特写 · 画质偏低）", 17, BLUE, True)
    text(d, (150, 114), "已录 6 段 · 覆盖 3/5 个槽位 · 成片 1 分 12 秒", 14, INK2)
    text(d, (150, 138), "待补拍 2 项 · 缺失 1 · 画质偏低 1", 14, INK2)
    button(d, (150, 162, 300, 198), "补拍下一镜", True, size=16)
    button(d, (308, 162, 430, 198), "缺口报告", False, True, size=16)
    text(d, (450, 128), "2", 54, AMBER, True, "mm")
    text(d, (450, 166), "项待补拍", 13, INK2, False, "mm")
    img.save(os.path.join(OUT, "widget_preview_progress.png"))

    # 3. 待补拍与事实
    img, d = card_base()
    header(d, "待补拍 · 事实核对", "2 补拍 · 1 核对", AMBER, AMBER_SOFT)
    rr(d, (28, 68, 300, 142), 22, fill=PANEL, outline=BORDER, width=1)
    text(d, (44, 84), "待补拍 2 项：缺失 1 · 画质偏低 1", 16, INK, True)
    text(d, (44, 110), "下一项：咖啡特写（特写 · 画质偏低）", 14, BLUE)
    rr(d, (312, 68, 492, 142), 22, fill=PANEL, outline=BORDER, width=1)
    text(d, (326, 80), "3/5", 30, AMBER, True)
    text(d, (384, 94), "事实已核对", 13, INK2)
    text(d, (326, 120), "待核对 1 · 待裁决 1", 14, INK, True)
    button(d, (28, 160, 240, 202), "补拍下一镜", True, size=16)
    button(d, (250, 160, 492, 202), "核对事实", False, True, size=16)
    img.save(os.path.join(OUT, "widget_preview_checklist.png"))

    # 4. 章节金句
    img, d = card_base()
    header(d, "章节金句", "4 章", GREEN, GREEN_SOFT)
    rr(d, (28, 68, 300, 148), 22, fill=PANEL, outline=BORDER, width=1)
    rr(d, (42, 82, 46, 134), 2, fill=BLUE)
    text(d, (58, 82), "“傍晚的西湖边，风把一天的", 16, INK, True)
    text(d, (58, 106), "疲惫都吹散了。”", 16, INK, True)
    text(d, (58, 132), "摘录 · 口述场记", 13, INK2)
    text(d, (318, 74), "1. 湖边开场与第一印象", 15, INK, True)
    text(d, (318, 96), "0:00–0:18 · 共 4 章", 13, INK2)
    text(d, (318, 116), "2. 咖啡店里的慢时光 0:18–0:41", 12, INK2)
    text(d, (318, 138), "最近成片 · 刚刚", 13, BLUE, True)
    button(d, (28, 164, 240, 204), "查看章节", True, size=16)
    button(d, (250, 164, 492, 204), "成片回执", False, True, size=16)
    img.save(os.path.join(OUT, "widget_preview_story.png"))

    # 5. 遥测评测
    img, d = card_base()
    header(d, "遥测评测", "本机摘要", GREEN, GREEN_SOFT)
    rr(d, (28, 66, 492, 142), 22, fill=PANEL, outline=BORDER, width=1)
    metrics = [("遥测记录", "12 条", BLUE), ("带宽节省", "96%", GREEN), ("时延 P50", "42 ms", BLUE), ("评测样本", "3 条", GREEN)]
    for i, (cap, val, col) in enumerate(metrics):
        x = 46 + i * 113
        text(d, (x, 78), cap, 14, INK2)
        text(d, (x, 100), val, 23, col, True)
    button(d, (28, 160, 240, 202), "遥测面板", True, size=16)
    button(d, (250, 160, 492, 202), "评测面板", False, True, size=16)
    img.save(os.path.join(OUT, "widget_preview_insights.png"))

    print("generated:", sorted(f for f in os.listdir(OUT) if f.startswith("widget_preview_")))


if __name__ == "__main__":
    generate()
