#!/usr/bin/env python3
"""
Generate an ultra-concise, easy-to-present 8-slide Light Editorial deck:
    docs/report/SLIDES-CORE.pptx

Keeps the detailed docs/report/SLIDES.pptx completely untouched.
Focuses strictly on the core story, architecture, protocols, 6 topic features,
real ESP32-S3 hardware, Pros|Cons, and live demo — low text, zero intimidating jargon,
and natural Vietnamese speaker notes on every slide.
"""

from __future__ import annotations

from pathlib import Path
from typing import Optional, Sequence, Tuple

from PIL import Image
from pptx import Presentation
from pptx.dml.color import RGBColor
from pptx.enum.shapes import MSO_SHAPE
from pptx.enum.text import MSO_ANCHOR, PP_ALIGN
from pptx.oxml.ns import qn
from pptx.oxml.xmlchemy import OxmlElement
from pptx.util import Inches, Pt

REPO_ROOT = Path(__file__).resolve().parent.parent
OUTPUT_PPTX = REPO_ROOT / "docs" / "report" / "SLIDES-CORE.pptx"
IMG_TWIN_V2 = REPO_ROOT / "docs" / "evidence" / "app-v2" / "web-3d-twin-v2.png"

SLIDE_W = 13.333
SLIDE_H = 7.500
MX = 0.62
UW = SLIDE_W - 2 * MX  # 12.093"
TOTAL_SLIDES = 8

# Clean Bright Light Editorial Palette (high contrast on classroom projectors)
BG_CANVAS = RGBColor(0xF8, 0xFA, 0xFC)
WHITE = RGBColor(0xFF, 0xFF, 0xFF)
SOFT_SLATE = RGBColor(0xF1, 0xF5, 0xF9)
BORDER_LIGHT = RGBColor(0xCB, 0xD5, 0xE1)
BORDER_SUBTLE = RGBColor(0xE2, 0xE8, 0xF0)

INK_DARK = RGBColor(0x0F, 0x17, 0x2A)
INK_BODY = RGBColor(0x33, 0x41, 0x55)
INK_MUTED = RGBColor(0x64, 0x74, 0x8B)

OCEAN = RGBColor(0x03, 0x69, 0xA1)
OCEAN_SOFT = RGBColor(0xE0, 0xF2, 0xFE)
TEAL = RGBColor(0x0F, 0x76, 0x6E)
TEAL_SOFT = RGBColor(0xCC, 0xFB, 0xF1)
EMERALD = RGBColor(0x05, 0x96, 0x69)
EMERALD_SOFT = RGBColor(0xEC, 0xFD, 0xF5)
EMERALD_BORDER = RGBColor(0xA7, 0xF3, 0xD0)
CRIMSON = RGBColor(0xDC, 0x26, 0x26)
CRIMSON_SOFT = RGBColor(0xFE, 0xF2, 0xF2)
CRIMSON_BORDER = RGBColor(0xFE, 0xCA, 0xCA)
AMBER = RGBColor(0xD9, 0x77, 0x06)
AMBER_SOFT = RGBColor(0xFF, 0xFB, 0xEB)
AMBER_BORDER = RGBColor(0xFD, 0xE6, 0x8A)
INDIGO = RGBColor(0x4F, 0x46, 0xE5)
INDIGO_SOFT = RGBColor(0xEE, 0xF2, 0xFF)
CODE_BG = RGBColor(0x0F, 0x17, 0x2A)
CODE_FG = RGBColor(0x5E, 0xEA, 0xD4)

FONT_SANS = "Arial"
FONT_MONO = "Courier New"


# ---------------------------------------------------------------------------
# Primitives
# ---------------------------------------------------------------------------

def set_bg(slide, color: RGBColor = BG_CANVAS):
    fill = slide.background.fill
    fill.solid()
    fill.fore_color.rgb = color


def add_notes(slide, text: str):
    slide.notes_slide.notes_text_frame.text = text.strip()


def strip_shadow(shape):
    shape.shadow.inherit = False
    spPr = shape._element.spPr
    for old in spPr.findall(qn("a:effectLst")):
        spPr.remove(old)
    spPr.append(OxmlElement("a:effectLst"))


def add_rect(
    slide, x: float, y: float, w: float, h: float,
    fill: Optional[RGBColor] = WHITE,
    border: Optional[RGBColor] = None,
    border_pt: float = 1.0,
    rounded: bool = False,
    radius: float = 0.06,
):
    st = MSO_SHAPE.ROUNDED_RECTANGLE if rounded else MSO_SHAPE.RECTANGLE
    sh = slide.shapes.add_shape(st, Inches(x), Inches(y), Inches(w), Inches(h))
    if rounded:
        try:
            sh.adjustments[0] = radius
        except Exception:
            pass
    if fill is not None:
        sh.fill.solid()
        sh.fill.fore_color.rgb = fill
    else:
        sh.fill.background()
    if border is not None:
        sh.line.color.rgb = border
        sh.line.width = Pt(border_pt)
    else:
        sh.line.fill.background()
    strip_shadow(sh)
    return sh


def add_card(
    slide, x: float, y: float, w: float, h: float,
    accent: Optional[RGBColor] = None,
    fill: RGBColor = WHITE,
    border: RGBColor = BORDER_LIGHT,
    top_bar: bool = False,
    radius: float = 0.05,
):
    add_rect(slide, x, y, w, h, fill=fill, border=border, border_pt=1.0, rounded=True, radius=radius)
    if accent is not None:
        inset = max(0.14, min(w, h) * radius * 0.95)
        if top_bar:
            add_rect(slide, x + inset, y + 0.015, max(0.2, w - 2 * inset), 0.06, fill=accent)
        else:
            add_rect(slide, x + 0.015, y + inset, 0.065, max(0.2, h - 2 * inset), fill=accent)


def add_textbox(
    slide, x: float, y: float, w: float, h: float,
    text: str = "",
    size: float = 15.5,
    color: RGBColor = INK_BODY,
    bold: bool = False,
    align: PP_ALIGN = PP_ALIGN.LEFT,
    valign: MSO_ANCHOR = MSO_ANCHOR.TOP,
    font: str = FONT_SANS,
    line_spacing: float = 1.24,
):
    tb = slide.shapes.add_textbox(Inches(x), Inches(y), Inches(w), Inches(h))
    tf = tb.text_frame
    tf.word_wrap = True
    tf.vertical_anchor = valign
    tf.margin_left = Inches(0.04)
    tf.margin_right = Inches(0.04)
    tf.margin_top = Inches(0.02)
    tf.margin_bottom = Inches(0.02)
    if text:
        for i, line in enumerate(text.split("\n")):
            p = tf.paragraphs[0] if i == 0 else tf.add_paragraph()
            p.alignment = align
            p.line_spacing = line_spacing
            r = p.add_run()
            r.text = line
            r.font.name = font
            r.font.size = Pt(size)
            r.font.bold = bold
            r.font.color.rgb = color
    return tb


def add_pill(
    slide, x: float, y: float, w: float, h: float,
    text: str, bg: RGBColor, fg: RGBColor,
    border: Optional[RGBColor] = None, size: float = 12.0,
):
    sh = add_rect(slide, x, y, w, h, fill=bg, border=border or fg, border_pt=0.9, rounded=True, radius=0.45)
    tf = sh.text_frame
    tf.word_wrap = False
    tf.vertical_anchor = MSO_ANCHOR.MIDDLE
    tf.margin_left = Inches(0.08)
    tf.margin_right = Inches(0.08)
    p = tf.paragraphs[0]
    p.alignment = PP_ALIGN.CENTER
    r = p.add_run()
    r.text = text
    r.font.name = FONT_SANS
    r.font.size = Pt(size)
    r.font.bold = True
    r.font.color.rgb = fg
    return sh


def add_framed_image(
    slide, img_path: Path, x: float, y: float, w: float, h: float,
    caption: str = "", border: RGBColor = BORDER_LIGHT,
):
    add_rect(slide, x, y, w, h, fill=WHITE, border=border, border_pt=1.2, rounded=True, radius=0.04)
    cap_h = 0.44 if caption else 0.10
    pad = 0.12
    avail_w = w - 2 * pad
    avail_h = h - pad - cap_h
    if img_path.exists():
        with Image.open(img_path) as im:
            iw, ih = im.size
        ratio = iw / max(ih, 1)
        if avail_w / max(avail_h, 0.01) > ratio:
            pic_h = avail_h
            pic_w = pic_h * ratio
        else:
            pic_w = avail_w
            pic_h = pic_w / ratio
        px = x + (w - pic_w) / 2.0
        py = y + pad + (avail_h - pic_h) / 2.0
        slide.shapes.add_picture(str(img_path), Inches(px), Inches(py), width=Inches(pic_w), height=Inches(pic_h))
    if caption:
        add_textbox(
            slide, x + 0.12, y + h - cap_h + 0.02, w - 0.24, cap_h - 0.04,
            caption, size=12.0, color=INK_MUTED, align=PP_ALIGN.CENTER, valign=MSO_ANCHOR.MIDDLE,
        )


def add_header(
    slide, title: str, subtitle: str,
    badge: str, badge_bg: RGBColor, badge_fg: RGBColor,
    slide_no: int,
):
    set_bg(slide, BG_CANVAS)
    add_rect(slide, 0, 0, SLIDE_W, 0.07, fill=badge_fg)
    add_textbox(slide, MX, 0.30, 9.55, 0.56, title, size=28.0, color=INK_DARK, bold=True)
    add_pill(slide, SLIDE_W - MX - 2.35, 0.36, 2.35, 0.40, badge, badge_bg, badge_fg, border=badge_fg, size=11.5)
    add_textbox(slide, MX, 0.90, UW, 0.36, subtitle, size=15.0, color=INK_MUTED)
    add_rect(slide, MX, 1.34, UW, 0.015, fill=BORDER_SUBTLE)

    add_rect(slide, MX, 7.02, UW, 0.015, fill=BORDER_SUBTLE)
    add_textbox(
        slide, MX, 7.08, 9.8, 0.30,
        "AEGIS-EBS · Hệ thống Phát Thông báo Khẩn cấp LAN  |  SIMULATION / TRAINING ONLY",
        size=10.5, color=INK_MUTED,
    )
    add_textbox(
        slide, SLIDE_W - MX - 1.3, 7.08, 1.3, 0.30,
        f"{slide_no:02d} / {TOTAL_SLIDES:02d}",
        size=11.5, color=INK_DARK, bold=True, align=PP_ALIGN.RIGHT,
    )


# ---------------------------------------------------------------------------
# Slide 1 — Trang bìa
# ---------------------------------------------------------------------------

def slide_01_cover(prs):
    s = prs.slides.add_slide(prs.slide_layouts[6])
    set_bg(s, BG_CANVAS)
    add_rect(s, 0, 0, SLIDE_W, 0.08, fill=OCEAN)

    add_pill(s, MX, 0.58, 3.70, 0.40, "Đồ án Lập trình Mạng · HUTECH", OCEAN_SOFT, OCEAN, border=OCEAN, size=12.0)
    add_textbox(s, MX, 1.24, 6.10, 0.90, "AEGIS-EBS", size=50.0, color=INK_DARK, bold=True)
    add_textbox(
        s, MX, 2.22, 6.10, 1.05,
        "Hệ thống Phát Thông báo Khẩn cấp\n& Điều hành An toàn Tòa nhà",
        size=22.0, color=OCEAN, bold=True, line_spacing=1.24,
    )
    add_textbox(
        s, MX, 3.44, 6.00, 0.44,
        "Chạy độc lập trong mạng LAN · Đa nền tảng & ESP32-S3",
        size=14.5, color=INK_BODY,
    )

    # 3 crisp hero numbers
    add_rect(s, MX, 4.02, 5.95, 0.015, fill=BORDER_SUBTLE)
    stats = [
        ("100% LAN", "Không cần Internet", OCEAN),
        ("4 Thiết bị", "Mac · Win · Android · IoT", TEAL),
        ("6 / 6", "Yêu cầu cốt lõi đề tài", EMERALD),
    ]
    for i, (num, lbl, col) in enumerate(stats):
        sx = MX + i * 2.04
        if i > 0:
            add_rect(s, sx - 0.12, 4.22, 0.015, 0.78, fill=BORDER_SUBTLE)
        add_textbox(s, sx, 4.18, 1.98, 0.48, num, size=24.0, color=col, bold=True)
        add_textbox(s, sx, 4.70, 1.98, 0.34, lbl, size=11.5, color=INK_MUTED)

    # Team box
    add_card(s, MX, 5.26, 5.95, 1.48, accent=OCEAN, fill=WHITE)
    add_textbox(s, MX + 0.24, 5.38, 5.50, 0.34, "GVHD: ThS. Nguyễn Văn Cẩn  |  Nhóm AEGIS-EBS", size=14.0, color=OCEAN, bold=True)
    add_textbox(
        s, MX + 0.24, 5.78, 2.70, 0.84,
        "• Nguyễn Ngọc Tình\n• Nguyễn Hoàng Tùng",
        size=13.5, color=INK_BODY, line_spacing=1.35,
    )
    add_textbox(
        s, MX + 3.05, 5.78, 2.70, 0.84,
        "• Bùi Thanh Long Ẩn\n• Võ Thành Đông",
        size=13.5, color=INK_BODY, line_spacing=1.35,
    )

    # Right hero visual
    add_framed_image(
        s, IMG_TWIN_V2, 6.86, 0.58, 5.85, 6.16,
        caption="Bản đồ 3D Digital Twin · 10 Tầng × 4 Khu vực · Giám sát trực tiếp",
        border=BORDER_LIGHT,
    )

    add_textbox(
        s, MX, 7.04, 9.8, 0.30,
        "SIMULATION / TRAINING ONLY — Đồ án mô phỏng học thuật, không thay thế hệ thống PCCC chứng nhận.",
        size=11.0, color=AMBER, bold=True,
    )
    add_textbox(s, SLIDE_W - MX - 1.3, 7.04, 1.3, 0.30, f"01 / {TOTAL_SLIDES:02d}", size=11.5, color=INK_DARK, bold=True, align=PP_ALIGN.RIGHT)

    add_notes(s, """
[Slide 1 — Mở đầu (20 giây)]
- Kính chào Thầy/Cô. Nhóm em trình bày đồ án AEGIS-EBS: Hệ thống server phát thông báo khẩn cấp cho tòa nhà văn phòng.
- Tên gọi AEGIS có nghĩa là tấm khiên bảo vệ, còn EBS là Hệ thống Phát thông báo Khẩn cấp.
- Toàn bộ bài thuyết trình gói gọn trong 8 slide cốt lõi (~4 phút), sau đó nhóm sẽ demo trực tiếp trên 4 thiết bị thật: MacBook, máy Windows, điện thoại Android và mạch phần cứng ESP32-S3.
""")


# ---------------------------------------------------------------------------
# Slide 2 — Bài toán & Lý do xây dựng
# ---------------------------------------------------------------------------

def slide_02_problem(prs):
    s = prs.slides.add_slide(prs.slide_layouts[6])
    add_header(
        s,
        "Bài toán Thực tế & Mục tiêu Dự án",
        "Vì sao tòa nhà cần một hệ thống phát cảnh báo nội bộ thay vì nhắn tin hay loa thông thường?",
        "Vấn đề & Giải pháp", OCEAN_SOFT, OCEAN, 2,
    )

    probs = [
        ("01", "Mất Internet là đứt liên lạc", CRIMSON, CRIMSON_SOFT,
         "Khi cháy nổ hoặc cúp điện,\nmạng Internet dễ đứt làm các\nứng dụng Cloud bị tê liệt."),
        ("02", "Không biết ai đã nhận tin", AMBER, AMBER_SOFT,
         "Loa phát thanh hay tin nhắn nhóm\nkhông thống kê được phòng nào\nđã đọc và đã sơ tán an toàn."),
        ("03", "Dễ báo giả & phát nhầm quyền", OCEAN, OCEAN_SOFT,
         "Không có phân quyền chặt dễ\nphát nhầm tầng; cảm biến nhạy\ngây báo động giả hoang mang."),
    ]
    cw = (UW - 0.50) / 3.0
    for i, (num, title, col, soft, body) in enumerate(probs):
        x = MX + i * (cw + 0.25)
        add_card(s, x, 1.68, cw, 3.22, accent=col, fill=WHITE, top_bar=True)
        add_pill(s, x + 0.24, 1.98, 0.58, 0.40, num, soft, col, border=col, size=14.0)
        add_textbox(s, x + 0.24, 2.54, cw - 0.48, 0.66, title, size=18.0, color=INK_DARK, bold=True, line_spacing=1.18)
        add_textbox(s, x + 0.24, 3.30, cw - 0.48, 1.40, body, size=15.0, color=INK_BODY, line_spacing=1.34)

    # Bottom Goal Strip
    add_card(s, MX, 5.26, UW, 1.46, accent=EMERALD, fill=EMERALD_SOFT, border=EMERALD_BORDER)
    add_textbox(s, MX + 0.28, 5.42, UW - 0.56, 0.36, "MỤC TIÊU CỦA AEGIS-EBS", size=14.0, color=EMERALD, bold=True)
    add_textbox(
        s, MX + 0.28, 5.82, UW - 0.56, 0.78,
        "Xây dựng hệ thống chạy 100% trong mạng LAN nội bộ (không cần Internet), phát cảnh báo theo 4 mức ưu tiên,\n"
        "điểm danh xác nhận từng máy, tự gửi lại khi lỗi, phân quyền rõ ràng và ghi nhật ký chống sửa đổi.",
        size=15.5, color=INK_DARK, bold=True, line_spacing=1.30,
    )

    add_notes(s, """
[Slide 2 — Bài toán & Mục tiêu (30 giây)]
- Khi sự cố cháy nổ hay chập điện xảy ra trong tòa nhà, có 3 rủi ro lớn: mất Internet khiến app đám mây tê liệt; phát loa hoặc nhắn tin nhóm không biết phòng nào đã đọc; và nếu thiếu kiểm soát sẽ dễ phát nhầm tầng hoặc báo giả.
- Vì vậy nhóm xây dựng AEGIS-EBS hoạt động độc lập hoàn toàn trong mạng LAN nội bộ, giải quyết trọn vẹn cả 6 yêu cầu cốt lõi của đề tài.
""")


# ---------------------------------------------------------------------------
# Slide 3 — Mô hình Hệ thống (Đơn giản, sạch bóng, dễ trình bày)
# ---------------------------------------------------------------------------

def slide_03_model(prs):
    s = prs.slides.add_slide(prs.slide_layouts[6])
    add_header(
        s,
        "Mô hình Kiến trúc Hệ thống",
        "Mô hình Client–Server tập trung · Chạy độc lập trong mạng LAN nội bộ (không cần Internet)",
        "Mô hình · Kiến trúc", OCEAN_SOFT, OCEAN, 3,
    )

    col_y, col_h = 1.62, 4.38
    w_l, w_m, w_r = 3.60, 4.13, 3.60
    x_l = MX
    x_m = x_l + w_l + 0.38
    x_r = x_m + w_m + 0.38

    add_textbox(s, x_l + w_l + 0.01, 3.55, 0.36, 0.48, "⇄", size=26, color=OCEAN, bold=True, align=PP_ALIGN.CENTER)
    add_textbox(s, x_m + w_m + 0.01, 3.55, 0.36, 0.48, "⇄", size=26, color=TEAL, bold=True, align=PP_ALIGN.CENTER)

    # 1. Trung tâm Điều hành
    add_card(s, x_l, col_y, w_l, col_h, accent=OCEAN, fill=WHITE, top_bar=True)
    add_textbox(s, x_l + 0.22, col_y + 0.22, w_l - 0.44, 0.36, "1. Trung tâm Điều hành", size=16.5, color=OCEAN, bold=True)
    for i, (t, d) in enumerate([
        ("App Desktop (MacBook)", "Phát cảnh báo · Xem Roll-Call\nQuản trị thiết bị & Nhật ký"),
        ("Bản đồ 3D Digital Twin", "Quan sát trực quan 10 tầng\n40 khu vực theo thời gian thực"),
        ("Xuất Biên bản Hậu kiểm", "Xuất báo cáo HTML/PDF & CSV\nsau mỗi sự cố / diễn tập"),
    ]):
        by = col_y + 0.78 + i * 1.16
        add_card(s, x_l + 0.20, by, w_l - 0.40, 1.00, fill=SOFT_SLATE, border=BORDER_SUBTLE)
        add_textbox(s, x_l + 0.34, by + 0.10, w_l - 0.68, 0.30, t, size=14.5, color=INK_DARK, bold=True)
        add_textbox(s, x_l + 0.34, by + 0.44, w_l - 0.68, 0.48, d, size=12.5, color=INK_BODY, line_spacing=1.18)

    # 2. Máy chủ Trung tâm (Java Server)
    add_card(s, x_m, col_y, w_m, col_h, accent=TEAL, fill=WHITE, border=TEAL, top_bar=True)
    add_textbox(s, x_m + 0.22, col_y + 0.22, w_m - 0.44, 0.36, "2. Máy chủ Trung tâm (Java)", size=16.5, color=TEAL, bold=True)
    for i, (t, d, c) in enumerate([
        ("Điều phối & Xếp hàng Ưu tiên", "Xử lý đa luồng song song (4 shard)\nƯu tiên khẩn cấp + Tự gửi lại (Retry)", OCEAN),
        ("Xác thực & Phân quyền RBAC", "Mã hóa TLS 1.3 · Mật khẩu Argon2id\nKiểm tra quyền từng tầng tại Server", CRIMSON),
        ("Cơ sở dữ liệu & Nhật ký", "SQLite lưu 40 phòng, người dùng,\ncảnh báo & chuỗi băm SHA-256", EMERALD),
    ]):
        by = col_y + 0.78 + i * 1.16
        add_card(s, x_m + 0.20, by, w_m - 0.40, 1.00, accent=c, fill=SOFT_SLATE, border=BORDER_SUBTLE)
        add_textbox(s, x_m + 0.36, by + 0.10, w_m - 0.70, 0.30, t, size=14.5, color=c, bold=True)
        add_textbox(s, x_m + 0.36, by + 0.44, w_m - 0.70, 0.48, d, size=12.5, color=INK_BODY, line_spacing=1.18)

    # 3. Thiết bị Nhận & Cảm biến
    add_card(s, x_r, col_y, w_r, col_h, accent=EMERALD, fill=WHITE, top_bar=True)
    add_textbox(s, x_r + 0.22, col_y + 0.22, w_r - 0.44, 0.36, "3. Thiết bị Thật (40 Phòng)", size=16.5, color=EMERALD, bold=True)
    for i, (t, d) in enumerate([
        ("Máy tính Windows & Android", "Nhận cảnh báo tức thì qua TLS\nBật màn hình đỏ khóa tương tác"),
        ("Trình duyệt Web đa tab", "Mở nhanh không cần cài đặt\nHỗ trợ nhiều phòng cùng lúc"),
        ("Mạch phần cứng ESP32-S3", "Cảm biến Lửa & Gas · Nút SOS 3s\nCòi hú · Đèn LED · Màn hình TFT"),
    ]):
        by = col_y + 0.78 + i * 1.16
        add_card(s, x_r + 0.20, by, w_r - 0.40, 1.00, fill=SOFT_SLATE, border=BORDER_SUBTLE)
        add_textbox(s, x_r + 0.34, by + 0.10, w_r - 0.68, 0.30, t, size=14.5, color=INK_DARK, bold=True)
        add_textbox(s, x_r + 0.34, by + 0.44, w_r - 0.68, 0.48, d, size=12.5, color=INK_BODY, line_spacing=1.18)

    # Bottom takeaway
    add_card(s, MX, 6.20, UW, 0.60, accent=OCEAN, fill=OCEAN_SOFT, border=OCEAN)
    add_textbox(
        s, MX + 0.24, 6.28, UW - 0.48, 0.44,
        "Điểm cốt lõi: Tất cả máy tính, điện thoại, Web và ESP32 đều nối về 1 Máy chủ Java duy nhất trong LAN.",
        size=14.5, color=INK_DARK, bold=True, valign=MSO_ANCHOR.MIDDLE,
    )

    add_notes(s, """
[Slide 3 — Mô hình Kiến trúc (45 giây)]
- Hệ thống dùng mô hình Client–Server tập trung gồm 3 lớp kết nối hai chiều trong mạng LAN nội bộ:
  1. Bên trái là Trung tâm Điều hành trên MacBook: gồm app điều hành chính, bản đồ 3D 10 tầng theo dõi thời gian thực và chức năng xuất biên bản sau sự cố.
  2. Ở giữa là Máy chủ Java làm bộ não trung tâm: xử lý đa luồng theo mức ưu tiên, tự gửi lại khi lỗi, kiểm soát phân quyền và lưu toàn bộ dữ liệu cùng nhật ký SHA-256 trong SQLite.
  3. Bên phải là các thiết bị thật của 40 phòng: app Windows, app Android, trình duyệt Web đa tab và mạch phần cứng ESP32-S3 có cảm biến lửa, khí gas, còi và đèn.
""")


# ---------------------------------------------------------------------------
# Slide 4 — Giao thức & Cơ chế Mạng Cốt lõi
# ---------------------------------------------------------------------------

def slide_04_protocols(prs):
    s = prs.slides.add_slide(prs.slide_layouts[6])
    add_header(
        s,
        "Giao thức & Cơ chế Truyền tin Cốt lõi",
        "Đóng khung dữ liệu rõ ràng, mã hóa đầu-cuối và đảm bảo không mất gói tin khẩn cấp",
        "Mô hình · Giao thức", TEAL_SOFT, TEAL, 4,
    )

    # Top: Binary Frame Diagram
    add_card(s, MX, 1.54, UW, 1.36, fill=WHITE, border=BORDER_LIGHT)
    add_textbox(s, MX + 0.24, 1.66, 9.5, 0.30, "Giao thức Tự thiết kế EBSP/2.0 trên TCP + TLS 1.3 (Cổng :9443)", size=14.5, color=OCEAN, bold=True)
    add_rect(s, MX + 0.24, 2.04, 3.05, 0.66, fill=OCEAN, rounded=True, radius=0.12)
    add_textbox(s, MX + 0.28, 2.08, 2.97, 0.58, "4 Byte Độ dài\n(Chống dính/tách gói)", size=13.5, color=WHITE, bold=True, align=PP_ALIGN.CENTER, valign=MSO_ANCHOR.MIDDLE)
    add_rect(s, MX + 3.42, 2.04, 8.42, 0.66, fill=CODE_BG, rounded=True, radius=0.06)
    add_textbox(
        s, MX + 3.58, 2.08, 8.12, 0.58,
        'Dữ liệu JSON UTF-8 (<= 64 KiB): {"type":"ALERT_PUSH", "priority":"CRITICAL", ...}',
        size=13.0, color=CODE_FG, bold=True, valign=MSO_ANCHOR.MIDDLE, font=FONT_MONO,
    )

    # Middle: 4-step pipeline
    add_textbox(s, MX, 3.12, 8.0, 0.32, "Quy trình 4 bước gửi một cảnh báo an toàn", size=15.0, color=INK_DARK, bold=True)
    steps = [
        ("1. Kiểm quyền", "Server xác thực TLS\n& kiểm quyền tầng", OCEAN),
        ("2. Lưu & Băm", "Ghi DB SQLite trước\n& nối chuỗi SHA-256", TEAL),
        ("3. Phát ưu tiên", "Tin CRITICAL đi trước\ntới các máy ONLINE", CRIMSON),
        ("4. ACK & Retry", "Máy nhận & Người đọc\nLỗi thử lại 3s/6s/12s", EMERALD),
    ]
    sw, gap, sy = 2.75, 0.36, 3.54
    for i, (t, d, col) in enumerate(steps):
        sx = MX + i * (sw + gap)
        add_card(s, sx, sy, sw, 1.44, accent=col, fill=WHITE, top_bar=True)
        add_textbox(s, sx + 0.14, sy + 0.22, sw - 0.28, 0.36, t, size=15.5, color=col, bold=True, align=PP_ALIGN.CENTER)
        add_textbox(s, sx + 0.14, sy + 0.66, sw - 0.28, 0.66, d, size=13.5, color=INK_BODY, align=PP_ALIGN.CENTER, line_spacing=1.24)
        if i < len(steps) - 1:
            add_textbox(s, sx + sw + 0.02, sy + 0.54, gap - 0.04, 0.36, "→", size=20, color=INK_MUTED, bold=True, align=PP_ALIGN.CENTER)

    # Bottom: 3 clean protocol cards
    protos = [
        ("TCP + TLS 1.3 (:9443)", OCEAN, "Kênh chính gửi cảnh báo & ACK.\nGhim Root CA nội bộ, chạy đa nền tảng."),
        ("WebSocket (:9444) & HTTP (:9445)", TEAL, "Đẩy dữ liệu realtime lên 3D Twin\nvà chạy Web Client trên trình duyệt."),
        ("UDP Discovery (:9999) & SYNC", AMBER, "Tự tìm địa chỉ Server trong LAN.\nRớt mạng nối lại tự đồng bộ tin lỡ."),
    ]
    pw = (UW - 0.44) / 3.0
    for i, (t, col, d) in enumerate(protos):
        px = MX + i * (pw + 0.22)
        add_card(s, px, 5.28, pw, 1.48, accent=col, fill=WHITE)
        add_textbox(s, px + 0.24, 5.42, pw - 0.38, 0.34, t, size=14.5, color=col, bold=True)
        add_textbox(s, px + 0.24, 5.84, pw - 0.38, 0.80, d, size=13.5, color=INK_BODY, line_spacing=1.26)

    add_notes(s, """
[Slide 4 — Giao thức & Cơ chế Truyền tin (45 giây)]
- Kênh truyền chính sử dụng TCP bọc mã hóa TLS 1.3 ở cổng 9443. Vì TCP là luồng byte liên tục, nhóm thiết kế giao thức EBSP/2.0 gồm 4 byte độ dài ở đầu và thân JSON bên trong để chống dính gói và tách gói, giúp Java, Flutter và C++ trên ESP32 hiểu nhau chính xác.
- Mỗi cảnh báo đi qua 4 bước: kiểm quyền tại Server → lưu DB và nối chuỗi SHA-256 → đẩy theo thứ tự ưu tiên tới các máy đang online → theo dõi ACK 2 tầng hoặc tự gửi lại 3s, 6s, 12s khi mất phản hồi.
- Ngoài ra có WebSocket cho 3D Twin / Web Client và UDP Discovery để thiết bị tự tìm Server trong LAN.
""")


# ---------------------------------------------------------------------------
# Slide 5 — 6 Chức năng Cốt lõi (1-đối-1 theo đúng tên đề tài)
# ---------------------------------------------------------------------------

def slide_05_features(prs):
    s = prs.slides.add_slide(prs.slide_layouts[6])
    add_header(
        s,
        "6 Chức năng Cốt lõi của Hệ thống",
        "Đáp ứng trực tiếp toàn bộ yêu cầu đề tài — dễ thao tác, trực quan khi vận hành",
        "Chức năng · Cốt lõi", OCEAN_SOFT, OCEAN, 5,
    )

    cards = [
        ("01", "Phát đa thiết bị", OCEAN, OCEAN_SOFT,
         "1 lệnh phát đồng thời tới Windows,\nAndroid, Web & ESP32 online."),
        ("02", "4 Mức độ ưu tiên", CRIMSON, CRIMSON_SOFT,
         "CRITICAL > EMERGENCY > WARNING > INFO.\nSẵn 12 mẫu nhanh · tin khẩn đi trước."),
        ("03", "Xác nhận 2 tầng", EMERALD, EMERALD_SOFT,
         "Tách Máy nhận (ACK_RECEIVED),\nNgười đọc (ACK_USER) & Roll-Call."),
        ("04", "Gửi lại khi thất bại", AMBER, AMBER_SOFT,
         "Mất ACK tự gửi lại 3s → 6s → 12s.\nCó mạng lại tự đồng bộ SYNC."),
        ("05", "Nhật ký chống sửa", INDIGO, INDIGO_SOFT,
         "Tab Nhật ký 1.000 dòng tô màu,\nchú thích Việt + băm SHA-256."),
        ("06", "Phân quyền RBAC", TEAL, TEAL_SOFT,
         "Kiểm quyền tại Server theo 3 vai trò:\nTầng 7 · Trực ban · Admin."),
    ]
    cw, ch = (UW - 0.48) / 3.0, 2.38
    for idx, (num, title, col, soft, desc) in enumerate(cards):
        r, c = divmod(idx, 3)
        x = MX + c * (cw + 0.24)
        y = 1.66 + r * (ch + 0.28)
        add_card(s, x, y, cw, ch, accent=col, fill=WHITE, top_bar=True)
        add_pill(s, x + 0.22, y + 0.26, 0.56, 0.38, num, soft, col, border=col, size=13.5)
        add_textbox(s, x + 0.90, y + 0.24, cw - 1.06, 0.44, title, size=17.5, color=INK_DARK, bold=True, valign=MSO_ANCHOR.MIDDLE)
        add_textbox(s, x + 0.22, y + 0.92, cw - 0.44, 1.18, desc, size=14.0, color=INK_BODY, line_spacing=1.34)

    add_notes(s, """
[Slide 5 — 6 Chức năng cốt lõi (40 giây)]
- Hệ thống đáp ứng đủ 6 yêu cầu trong tên đề tài:
  1. Phát đồng thời tới nhiều client đang online trong mạng.
  2. Phân 4 mức độ ưu tiên từ INFO đến CRITICAL, kèm 12 mẫu tiêu đề/nội dung chọn nhanh 1 chạm.
  3. Xác nhận 2 tầng tách bạch máy đã nhận và người thực sự đã bấm đọc, theo dõi qua bảng điểm danh Roll-Call.
  4. Gửi lại tự động 3s, 6s, 12s khi mất phản hồi và tự đồng bộ khi có mạng trở lại.
  5. Ghi nhật ký toàn bộ thao tác vào tab Nhật ký 1.000 dòng tô màu dễ đọc, niêm phong bằng chuỗi băm SHA-256.
  6. Phân quyền chặt 3 vai trò ngay tại Server: quản lý tầng 7 bị chặn khi phát sang tầng khác, trực ban phát được toàn tòa, và Admin có toàn quyền quản trị.
""")


# ---------------------------------------------------------------------------
# Slide 6 — Phần cứng Thực tế ESP32-S3
# ---------------------------------------------------------------------------

def slide_06_esp32(prs):
    s = prs.slides.add_slide(prs.slide_layouts[6])
    add_header(
        s,
        "Tích hợp Phần cứng Thực tế (ESP32-S3)",
        "Vừa là cảm biến phát hiện cháy/gas, vừa là trạm phát còi đèn và nút sơ tán khẩn cấp",
        "Chức năng · IoT Thật", AMBER_SOFT, AMBER, 6,
    )

    # Row 1: Sensor flow (KY-026 & MQ-2)
    add_card(s, MX, 1.56, UW, 2.04, accent=AMBER, fill=WHITE, border=AMBER_BORDER, top_bar=True)
    add_textbox(s, MX + 0.24, 1.72, 8.2, 0.36, "Luồng 1 · Cảm biến Lửa (KY-026) & Khí Gas (MQ-2)", size=16.5, color=AMBER, bold=True)
    add_pill(s, SLIDE_W - MX - 2.65, 1.70, 2.40, 0.34, "Chống báo giả 2 lớp", AMBER_SOFT, AMBER, border=AMBER, size=11.5)

    s1 = [
        ("1. Lọc nhiễu 5s", "Lửa/Gas phải duy trì\nliên tục >= 5 giây", AMBER),
        ("2. Chờ Admin 10s", "Hoặc chọn 0s phát ngay\ntừ ứng dụng Admin", OCEAN),
        ("3a. Báo giả → Hủy", "Admin bấm Hủy:\nKhông phát ra tòa nhà", EMERALD),
        ("3b. Khẩn → CRITICAL", "Hết 10s tự hú còi liên tục\n& phát toàn tòa nhà", CRIMSON),
    ]
    bw, gap = 2.66, 0.30
    for i, (t, d, c) in enumerate(s1):
        bx = MX + 0.24 + i * (bw + gap)
        add_card(s, bx, 2.20, bw, 1.22, accent=c, fill=SOFT_SLATE, border=BORDER_SUBTLE)
        add_textbox(s, bx + 0.16, 2.30, bw - 0.26, 0.32, t, size=14.0, color=c, bold=True)
        add_textbox(s, bx + 0.16, 2.66, bw - 0.26, 0.66, d, size=13.0, color=INK_BODY, line_spacing=1.22)
        if i < 3:
            sym = "/" if i == 2 else "→"
            add_textbox(s, bx + bw + 0.02, 2.62, gap - 0.04, 0.36, sym, size=17, color=INK_MUTED, bold=True, align=PP_ALIGN.CENTER)

    # Row 2: Physical SOS Hold 3s
    add_card(s, MX, 3.82, UW, 2.00, accent=CRIMSON, fill=WHITE, border=CRIMSON_BORDER, top_bar=True)
    add_textbox(s, MX + 0.24, 3.98, 8.2, 0.36, "Luồng 2 · Nút SOS Vật lý giữ 3 giây (Sơ tán khẩn cấp)", size=16.5, color=CRIMSON, bold=True)
    add_pill(s, SLIDE_W - MX - 3.05, 3.96, 2.80, 0.34, "Chỉ xanh khi Admin Báo xanh", CRIMSON_SOFT, CRIMSON, border=CRIMSON, size=11.5)

    s2 = [
        ("1. Giữ nút SOS 3s", "Nút cứng tại trạm tầng\n(Chạy cả khi mất Wi-Fi)", CRIMSON),
        ("2. Phát ngay (0s)", "Phát sơ tán toàn tòa\nkhông cần nêu lý do", AMBER),
        ("3. Bấm ACK tại chỗ", "Tắt còi tại trạm nhưng\nđèn & màn hình vẫn ĐỎ", OCEAN),
        ("4. Admin Báo xanh", "Chỉ chuyển XANH an toàn\nkhi Admin gửi All-Clear", EMERALD),
    ]
    for i, (t, d, c) in enumerate(s2):
        bx = MX + 0.24 + i * (bw + gap)
        add_card(s, bx, 4.44, bw, 1.20, accent=c, fill=SOFT_SLATE, border=BORDER_SUBTLE)
        add_textbox(s, bx + 0.16, 4.54, bw - 0.26, 0.32, t, size=14.0, color=c, bold=True)
        add_textbox(s, bx + 0.16, 4.90, bw - 0.26, 0.64, d, size=13.0, color=INK_BODY, line_spacing=1.22)
        if i < 3:
            add_textbox(s, bx + bw + 0.02, 4.86, gap - 0.04, 0.36, "→", size=17, color=INK_MUTED, bold=True, align=PP_ALIGN.CENTER)

    # Bottom strip: Extra hardware features
    add_card(s, MX, 6.04, UW, 0.78, accent=TEAL, fill=WHITE)
    add_textbox(
        s, MX + 0.26, 6.14, UW - 0.52, 0.58,
        "Tính năng đi kèm:  Màn hình TFT · Còi hú · 3 LED màu · Lưu tin offline qua mất điện · Tự kiểm tra 9 linh kiện từ xa ngay trên app Admin.",
        size=14.5, color=INK_DARK, bold=True, valign=MSO_ANCHOR.MIDDLE,
    )

    add_notes(s, """
[Slide 6 — Phần cứng thực tế ESP32-S3 (40 giây)]
- Điểm nổi bật của dự án là kết nối trực tiếp mạch phần cứng thật ESP32-S3 với 2 luồng hoạt động sát thực tế:
  1. Cảm biến lửa KY-026 và khí gas MQ-2: lọc báo giả 2 lớp — tín hiệu phải duy trì đủ 5 giây mới báo về phòng Admin đếm ngược 10 giây (hoặc đặt 0 giây phát ngay). Nếu báo giả Admin bấm Hủy, còn nếu không ai trực sẽ tự động phát báo động CRITICAL toàn tòa nhà.
  2. Nút SOS vật lý giữ 3 giây: dùng khi có sự cố khẩn cấp bất kỳ, phát lệnh sơ tán toàn tòa nhà ngay lập tức và giữ trạng thái đỏ cho tới khi phòng Admin bấm Báo xanh (All-Clear).
- Ngoài ra Admin có thể bấm kiểm tra từng linh kiện đèn, còi, cảm biến trên mạch từ xa.
""")


# ---------------------------------------------------------------------------
# Slide 7 — Ưu điểm | Nhược điểm & Hướng phát triển
# ---------------------------------------------------------------------------

def slide_07_pros_cons(prs):
    s = prs.slides.add_slide(prs.slide_layouts[6])
    add_header(
        s,
        "Ưu điểm  |  Nhược điểm & Hướng Phát triển",
        "Đánh giá ngắn gọn, khách quan về giá trị thực tế và giới hạn hiện tại của dự án",
        "Ưu điểm | Nhược điểm", EMERALD_SOFT, EMERALD, 7,
    )

    bw = (UW - 0.36) / 2.0
    col_h = 4.24

    # LEFT: Ưu điểm
    add_card(s, MX, 1.56, bw, col_h, accent=EMERALD, fill=WHITE, border=EMERALD_BORDER, top_bar=True)
    add_rect(s, MX + 0.02, 1.64, bw - 0.04, 0.56, fill=EMERALD_SOFT)
    add_textbox(s, MX + 0.24, 1.72, bw - 0.48, 0.40, "✓  ƯU ĐIỂM NỔI BẬT", size=16.5, color=EMERALD, bold=True, valign=MSO_ANCHOR.MIDDLE)

    pros = [
        ("Chạy 100% trong LAN nội bộ", "Không cần Internet hay dịch vụ Cloud, độ trễ thấp và chủ động hoàn toàn."),
        ("Tin cậy & Bảo mật cao", "Mã hóa TLS 1.3, phân quyền RBAC tại Server, ACK 2 tầng, tự Retry và nhật ký SHA-256."),
        ("Khép kín Phần mềm ↔ Phần cứng", "Đồng bộ trực tiếp MacBook, Windows, Android, Web 3D cùng mạch cảm biến ESP32-S3 thật."),
    ]
    for i, (t, d) in enumerate(pros):
        py = 2.38 + i * 1.10
        add_card(s, MX + 0.20, py, bw - 0.40, 0.96, accent=EMERALD, fill=SOFT_SLATE, border=BORDER_SUBTLE)
        add_textbox(s, MX + 0.38, py + 0.08, bw - 0.72, 0.30, t, size=14.5, color=INK_DARK, bold=True)
        add_textbox(s, MX + 0.38, py + 0.40, bw - 0.72, 0.48, d, size=13.0, color=INK_BODY, line_spacing=1.20)

    # RIGHT: Nhược điểm
    rx = MX + bw + 0.36
    add_card(s, rx, 1.56, bw, col_h, accent=CRIMSON, fill=WHITE, border=CRIMSON_BORDER, top_bar=True)
    add_rect(s, rx + 0.02, 1.64, bw - 0.04, 0.56, fill=CRIMSON_SOFT)
    add_textbox(s, rx + 0.24, 1.72, bw - 0.48, 0.40, "×  NHƯỢC ĐIỂM & HẠN CHẾ", size=16.5, color=CRIMSON, bold=True, valign=MSO_ANCHOR.MIDDLE)

    cons = [
        ("Mới thử nghiệm 1 mạch phần cứng", "Nạp firmware qua dây USB thủ công, chưa có cập nhật OTA hàng loạt."),
        ("Phạm vi 1 mạng LAN tòa nhà", "Chưa liên thông nhiều chi nhánh hoặc gửi cảnh báo khi nhân viên ở ngoài tòa nhà."),
        ("Mức mô phỏng học thuật", "Cảm biến KY-026/MQ-2 phục vụ học tập (SIMULATION), chưa thay thế tủ PCCC chuẩn."),
    ]
    for i, (t, d) in enumerate(cons):
        py = 2.38 + i * 1.10
        add_card(s, rx + 0.20, py, bw - 0.40, 0.96, accent=CRIMSON, fill=SOFT_SLATE, border=BORDER_SUBTLE)
        add_textbox(s, rx + 0.38, py + 0.08, bw - 0.72, 0.30, t, size=14.5, color=INK_DARK, bold=True)
        add_textbox(s, rx + 0.38, py + 0.40, bw - 0.72, 0.48, d, size=13.0, color=INK_BODY, line_spacing=1.20)

    # Bottom: Future roadmap
    add_card(s, MX, 6.02, UW, 0.80, accent=OCEAN, fill=OCEAN_SOFT, border=OCEAN)
    add_textbox(
        s, MX + 0.26, 6.12, UW - 0.52, 0.60,
        "Hướng phát triển:  Cập nhật firmware OTA cho nhiều mạch ESP32 · Mở rộng cụm đa tòa nhà · Tích hợp cảm biến đạt chuẩn công nghiệp.",
        size=14.5, color=INK_DARK, bold=True, valign=MSO_ANCHOR.MIDDLE,
    )

    add_notes(s, """
[Slide 7 — Ưu điểm | Nhược điểm (35 giây)]
- Về ưu điểm: hệ thống chạy độc lập trong mạng LAN kể cả khi đứt Internet; đảm bảo tin cậy và bảo mật với TLS 1.3, ACK 2 tầng, tự Retry, phân quyền RBAC và nhật ký SHA-256; đồng thời kết nối liền mạch từ phần mềm đa nền tảng tới phần cứng ESP32-S3 thật.
- Về hạn chế trung thực: hiện mới kiểm thử trên 1 mạch phần cứng nạp USB thủ công, hoạt động trong phạm vi 1 mạng LAN tòa nhà và là nguyên mẫu học thuật chưa thay thế tủ PCCC chuyên dụng.
- Hướng mở rộng tiếp theo là hỗ trợ cập nhật OTA hàng loạt, kết nối đa tòa nhà và chuẩn hóa phần cứng công nghiệp.
""")


# ---------------------------------------------------------------------------
# Slide 8 — Kịch bản Demo & Kết luận
# ---------------------------------------------------------------------------

def slide_08_demo_closing(prs):
    s = prs.slides.add_slide(prs.slide_layouts[6])
    add_header(
        s,
        "Demo Trực tiếp trên 4 Thiết bị Thật",
        "MacBook (Server + Admin) · Máy Windows · Điện thoại Android · Mạch ESP32-S3",
        "Demo & Kết luận", EMERALD_SOFT, EMERALD, 8,
    )

    steps = [
        ("01", "Kết nối Đa thiết bị", "Mac NOC · Win · Android · ESP32\nvà bản đồ 3D trực tuyến", OCEAN),
        ("02", "Phân quyền 3 vai trò", "Quản lý Tầng 7 bị chặn Tầng 5\nTrực ban & Admin toàn tòa", TEAL),
        ("03", "4 Mức độ ưu tiên", "Phát nhanh INFO → WARNING\n→ EMERGENCY → CRITICAL", CRIMSON),
        ("04", "Xác nhận & Gửi lại", "Roll-Call 0/3 → 3/3 · All-Clear\nTắt mạng thử Retry & SYNC", EMERALD),
        ("05", "Nhật ký SHA-256", "Tab Nhật ký 1.000 dòng tô màu\n& Kiểm tra toàn vẹn chuỗi", INDIGO),
        ("06", "Phần cứng ESP32-S3", "Hơ lửa/gas (5s→10s) & Giữ SOS\n3s sơ tán → Admin Báo xanh", AMBER),
    ]
    cw, ch = (UW - 0.48) / 3.0, 1.58
    for idx, (num, title, desc, col) in enumerate(steps):
        r, c = divmod(idx, 3)
        x = MX + c * (cw + 0.24)
        y = 1.62 + r * (ch + 0.22)
        add_card(s, x, y, cw, ch, accent=col, fill=WHITE)
        add_pill(s, x + 0.22, y + 0.22, 0.54, 0.34, num, SOFT_SLATE, col, border=col, size=12.5)
        add_textbox(s, x + 0.88, y + 0.20, cw - 1.04, 0.40, title, size=16.0, color=INK_DARK, bold=True, valign=MSO_ANCHOR.MIDDLE)
        add_textbox(s, x + 0.22, y + 0.78, cw - 0.40, 0.66, desc, size=13.5, color=INK_BODY, line_spacing=1.22)

    # Closing Hero
    add_card(s, MX, 5.34, UW, 1.46, accent=EMERALD, fill=EMERALD_SOFT, border=EMERALD, top_bar=True)
    add_textbox(
        s, MX + 0.30, 5.52, UW - 0.60, 0.56,
        "Cảm ơn Thầy/Cô đã lắng nghe — Nhóm xin chuyển sang phần Demo trực tiếp!",
        size=21.0, color=INK_DARK, bold=True, align=PP_ALIGN.CENTER, valign=MSO_ANCHOR.MIDDLE,
    )
    add_textbox(
        s, MX + 0.30, 6.14, UW - 0.60, 0.44,
        "Kính mời Hội đồng đặt câu hỏi sau phần trình diễn  ·  Nhóm AEGIS-EBS",
        size=14.5, color=EMERALD, bold=True, align=PP_ALIGN.CENTER, valign=MSO_ANCHOR.MIDDLE,
    )

    add_notes(s, """
[Slide 8 — Chuyển sang Demo (20 giây)]
- Trên đây là toàn bộ phần kiến trúc, chức năng và đánh giá ưu nhược điểm cốt lõi của AEGIS-EBS.
- Sau đây nhóm xin trình diễn trực tiếp 6 bước demo trên 4 thiết bị thật gồm MacBook, Windows, điện thoại Android và mạch ESP32-S3. Em xin cảm ơn Thầy/Cô!
""")


def build():
    prs = Presentation()
    prs.slide_width = Inches(SLIDE_W)
    prs.slide_height = Inches(SLIDE_H)

    slide_01_cover(prs)
    slide_02_problem(prs)
    slide_03_model(prs)
    slide_04_protocols(prs)
    slide_05_features(prs)
    slide_06_esp32(prs)
    slide_07_pros_cons(prs)
    slide_08_demo_closing(prs)

    OUTPUT_PPTX.parent.mkdir(parents=True, exist_ok=True)
    prs.save(str(OUTPUT_PPTX))
    print(f"Generated {OUTPUT_PPTX} ({len(prs.slides)} slides)")


if __name__ == "__main__":
    build()
