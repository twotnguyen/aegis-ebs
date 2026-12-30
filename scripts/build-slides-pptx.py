#!/usr/bin/env python3
"""
Generate an ultra-concise, low-text, executive 16:9 defense deck: docs/report/SLIDES.pptx.

12 slides synchronized 1:1 with docs/report/SLIDES.md (updated 30/12/2026):
- Slides 1..10: 10 short, visual-first core slides in straight order (~5 min talk + live demo)
- Slides 11..12: 2 focused Q&A appendix slides (HA + Multicast, Post-Incident Report + CLI)

Strict readability rules:
- Low text density (~90-165 Vietnamese words/slide), short phrases only, NO paragraphs
- Large typography (28pt title, 15-17pt body, 32-44pt KPIs), generous whitespace
- Full explanations stored in Slide Speaker Notes so projected slides stay crisp and scannable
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
OUTPUT_PPTX = REPO_ROOT / "docs" / "report" / "SLIDES.pptx"

IMG_TWIN_V2 = REPO_ROOT / "docs" / "evidence" / "app-v2" / "web-3d-twin-v2.png"
IMG_POST_INCIDENT = REPO_ROOT / "docs" / "evidence" / "app-v2" / "post-incident-report.png"
IMG_HA_PROMOTED = REPO_ROOT / "docs" / "evidence" / "playbook" / "mac-step10-twin-ha-promoted.png"

SLIDE_W = 13.333
SLIDE_H = 7.500
MX = 0.62
UW = SLIDE_W - 2 * MX  # 12.093"
TOTAL_SLIDES = 12

# Dark Command-Center Palette
BG_DEEP = RGBColor(0x0B, 0x12, 0x20)
BG_HERO = RGBColor(0x07, 0x0D, 0x19)
CARD_BG = RGBColor(0x11, 0x1C, 0x30)
CARD_ALT = RGBColor(0x16, 0x24, 0x3D)
CARD_DARK = RGBColor(0x0D, 0x17, 0x29)
BORDER_SUBTLE = RGBColor(0x23, 0x35, 0x54)
DIVIDER_COL = RGBColor(0x1E, 0x29, 0x3B)

TEXT_PRI = RGBColor(0xF8, 0xFA, 0xFC)
TEXT_BODY = RGBColor(0xE2, 0xE8, 0xF0)
TEXT_SEC = RGBColor(0xCB, 0xD5, 0xE1)
TEXT_MUTED = RGBColor(0x94, 0xA3, 0xB8)
TEXT_FOOT = RGBColor(0x64, 0x74, 0x8B)

CYAN = RGBColor(0x38, 0xBD, 0xF8)
EMERALD = RGBColor(0x34, 0xD3, 0x99)
AMBER = RGBColor(0xFB, 0xBF, 0x24)
ORANGE = RGBColor(0xFB, 0x92, 0x3C)
RED = RGBColor(0xF8, 0x71, 0x71)
PURPLE = RGBColor(0xA7, 0x8B, 0xFA)

PILL_BLUE_BG = RGBColor(0x0E, 0x3A, 0x5C)
PILL_ORANGE_BG = RGBColor(0x7C, 0x2D, 0x12)
PILL_EMERALD_BG = RGBColor(0x06, 0x4E, 0x3B)
PILL_PURPLE_BG = RGBColor(0x3B, 0x1D, 0x6A)

TBL_HDR_BG = RGBColor(0x16, 0x32, 0x56)
TBL_ROW_A = RGBColor(0x0F, 0x1B, 0x30)
TBL_ROW_B = RGBColor(0x14, 0x23, 0x3C)
TBL_HI_A = RGBColor(0x0C, 0x2D, 0x3A)
TBL_HI_B = RGBColor(0x10, 0x36, 0x45)

FONT_SANS = "Arial"
FONT_MONO = "Courier New"


def set_bg(slide, color: RGBColor = BG_DEEP):
    fill = slide.background.fill
    fill.solid()
    fill.fore_color.rgb = color


def add_notes(slide, text: str):
    slide.notes_slide.notes_text_frame.text = text.strip()


def add_rect(
    slide, x: float, y: float, w: float, h: float,
    fill: Optional[RGBColor] = None, border: Optional[RGBColor] = None,
    border_pt: float = 1.0, rounded: bool = False, radius: float = 0.06,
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
    sh.shadow.inherit = False
    return sh


def add_textbox(
    slide, x: float, y: float, w: float, h: float,
    text: str = "", size: float = 15.5, color: RGBColor = TEXT_BODY,
    bold: bool = False, align: PP_ALIGN = PP_ALIGN.LEFT,
    valign: MSO_ANCHOR = MSO_ANCHOR.TOP, font: str = FONT_SANS,
    line_spacing: float = 1.22,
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


def add_bullets(
    slide, x: float, y: float, w: float, h: float,
    items: Sequence[Tuple[str, str]], size: float = 15.5,
    lead_color: RGBColor = CYAN, body_color: RGBColor = TEXT_BODY,
    space_after: float = 11.0, line_spacing: float = 1.22,
):
    tb = slide.shapes.add_textbox(Inches(x), Inches(y), Inches(w), Inches(h))
    tf = tb.text_frame
    tf.word_wrap = True
    tf.vertical_anchor = MSO_ANCHOR.TOP
    tf.margin_left = Inches(0.04)
    tf.margin_right = Inches(0.04)
    tf.margin_top = Inches(0.02)
    tf.margin_bottom = Inches(0.02)
    for idx, (lead, body) in enumerate(items):
        p = tf.paragraphs[0] if idx == 0 else tf.add_paragraph()
        p.space_after = Pt(space_after)
        p.line_spacing = line_spacing
        rb = p.add_run()
        rb.text = "▸ "
        rb.font.name = FONT_SANS
        rb.font.size = Pt(size)
        rb.font.bold = True
        rb.font.color.rgb = lead_color
        if lead:
            rl = p.add_run()
            rl.text = lead
            rl.font.name = FONT_SANS
            rl.font.size = Pt(size)
            rl.font.bold = True
            rl.font.color.rgb = lead_color
        if body:
            rt = p.add_run()
            rt.text = body
            rt.font.name = FONT_SANS
            rt.font.size = Pt(size)
            rt.font.color.rgb = body_color
    return tb


def add_pill(
    slide, x: float, y: float, w: float, h: float,
    text: str, bg: RGBColor, fg: RGBColor, size: float = 12.0,
):
    sh = add_rect(slide, x, y, w, h, fill=bg, border=fg, border_pt=1.0, rounded=True, radius=0.45)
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


def add_card(
    slide, x: float, y: float, w: float, h: float,
    accent: Optional[RGBColor] = None, fill: RGBColor = CARD_BG,
    border: RGBColor = BORDER_SUBTLE, top_bar: bool = False,
):
    add_rect(slide, x, y, w, h, fill=fill, border=border, border_pt=1.0, rounded=True, radius=0.05)
    if accent is not None:
        if top_bar:
            add_rect(slide, x + 0.08, y + 0.02, w - 0.16, 0.06, fill=accent)
        else:
            add_rect(slide, x + 0.02, y + 0.14, 0.07, h - 0.28, fill=accent)


def add_framed_image(
    slide, img_path: Path, x: float, y: float, w: float, h: float,
    caption: str = "", border: RGBColor = CYAN,
):
    add_rect(slide, x, y, w, h, fill=CARD_DARK, border=border, border_pt=1.25, rounded=True, radius=0.04)
    cap_h = 0.40 if caption else 0.08
    pad = 0.08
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
            slide, x + 0.10, y + h - cap_h + 0.02, w - 0.20, cap_h - 0.04,
            caption, size=11.5, color=TEXT_SEC, align=PP_ALIGN.CENTER, valign=MSO_ANCHOR.MIDDLE,
        )


def set_cell_border(cell, color_hex: str = "233554", sz: str = "6350"):
    tcPr = cell._tc.get_or_add_tcPr()
    for tag in ("a:lnL", "a:lnR", "a:lnT", "a:lnB"):
        for old in tcPr.findall(qn(tag)):
            tcPr.remove(old)
        ln = OxmlElement(tag)
        ln.set("w", sz)
        ln.set("cap", "flat")
        ln.set("cmpd", "sng")
        ln.set("algn", "ctr")
        sf = OxmlElement("a:solidFill")
        srgb = OxmlElement("a:srgbClr")
        srgb.set("val", color_hex)
        sf.append(srgb)
        ln.append(sf)
        tcPr.append(ln)


def add_table(
    slide, x: float, y: float, w: float, h: float,
    headers: Sequence[str], rows: Sequence[Sequence[str]],
    col_widths: Sequence[float], header_size: float = 14.5,
    body_size: float = 14.5, highlight_col: Optional[int] = None,
    bold_cols: Sequence[int] = (0,),
):
    tbl = slide.shapes.add_table(len(rows) + 1, len(headers), Inches(x), Inches(y), Inches(w), Inches(h)).table
    for ci, cw in enumerate(col_widths):
        tbl.columns[ci].width = Inches(cw)

    for ci, h_txt in enumerate(headers):
        cell = tbl.cell(0, ci)
        cell.fill.solid()
        cell.fill.fore_color.rgb = PILL_EMERALD_BG if ci == highlight_col else TBL_HDR_BG
        cell.vertical_anchor = MSO_ANCHOR.MIDDLE
        cell.margin_left = Inches(0.12)
        cell.margin_right = Inches(0.10)
        cell.margin_top = Inches(0.06)
        cell.margin_bottom = Inches(0.06)
        set_cell_border(cell, "2A4365")
        p = cell.text_frame.paragraphs[0]
        r = p.add_run()
        r.text = h_txt
        r.font.name = FONT_SANS
        r.font.size = Pt(header_size)
        r.font.bold = True
        r.font.color.rgb = EMERALD if ci == highlight_col else TEXT_PRI

    for ri, row in enumerate(rows):
        for ci, val in enumerate(row):
            cell = tbl.cell(ri + 1, ci)
            cell.fill.solid()
            if ci == highlight_col:
                cell.fill.fore_color.rgb = TBL_HI_A if ri % 2 == 0 else TBL_HI_B
            else:
                cell.fill.fore_color.rgb = TBL_ROW_A if ri % 2 == 0 else TBL_ROW_B
            cell.vertical_anchor = MSO_ANCHOR.MIDDLE
            cell.margin_left = Inches(0.12)
            cell.margin_right = Inches(0.10)
            cell.margin_top = Inches(0.05)
            cell.margin_bottom = Inches(0.05)
            set_cell_border(cell, "1E314E")
            p = cell.text_frame.paragraphs[0]
            p.line_spacing = 1.14
            r = p.add_run()
            r.text = val
            r.font.name = FONT_SANS
            r.font.size = Pt(body_size)
            r.font.bold = (ci in bold_cols) or (ci == highlight_col)
            r.font.color.rgb = EMERALD if ci == highlight_col else (CYAN if ci in bold_cols else TEXT_BODY)
    return tbl


def add_header(
    slide, title: str, subtitle: str,
    badge: str, badge_bg: RGBColor, badge_fg: RGBColor,
    slide_no: int,
):
    set_bg(slide, BG_DEEP)
    add_rect(slide, 0, 0, SLIDE_W, 0.06, fill=badge_fg)
    add_textbox(slide, MX, 0.30, 9.50, 0.56, title, size=28.0, color=TEXT_PRI, bold=True)
    add_pill(slide, SLIDE_W - MX - 2.30, 0.34, 2.30, 0.42, badge, badge_bg, badge_fg, size=11.5)
    add_textbox(slide, MX, 0.90, UW, 0.36, subtitle, size=14.5, color=TEXT_MUTED)
    add_rect(slide, MX, 1.34, UW, 0.015, fill=DIVIDER_COL)
    add_rect(slide, MX, 7.02, UW, 0.015, fill=DIVIDER_COL)
    add_textbox(slide, MX, 7.08, 9.8, 0.30, "AEGIS-EBS · CMP180 HUTECH · SIMULATION / TRAINING ONLY", size=10.5, color=TEXT_FOOT)
    add_textbox(
        slide, SLIDE_W - MX - 1.3, 7.08, 1.3, 0.30,
        f"{slide_no:02d} / {TOTAL_SLIDES:02d}", size=11.0, color=TEXT_MUTED, bold=True, align=PP_ALIGN.RIGHT,
    )


# ---------------------------------------------------------------------------
# Slide 1 — Trang bìa
# ---------------------------------------------------------------------------

def slide_01_cover(prs):
    s = prs.slides.add_slide(prs.slide_layouts[6])
    set_bg(s, BG_HERO)
    add_rect(s, 0, 0, SLIDE_W, 0.08, fill=CYAN)

    add_pill(s, MX, 0.62, 4.95, 0.40, "CMP180 · LẬP TRÌNH MẠNG MÁY TÍNH · HUTECH", PILL_BLUE_BG, CYAN, size=11.5)
    add_textbox(s, MX, 1.22, 6.20, 0.90, "AEGIS-EBS", size=48.0, color=TEXT_PRI, bold=True)
    add_textbox(
        s, MX, 2.18, 6.25, 1.05,
        "Hệ thống Phát Thông báo Khẩn cấp\n& Điều hành An toàn Tòa nhà",
        size=21.5, color=CYAN, bold=True, line_spacing=1.25,
    )

    pills = [
        ("9 / 9 Bài CMP180", PILL_BLUE_BG, CYAN),
        ("815 Test PASS", PILL_EMERALD_BG, EMERALD),
        ("100% LAN Offline", PILL_PURPLE_BG, PURPLE),
    ]
    px = MX
    for txt, bg, fg in pills:
        add_pill(s, px, 3.55, 1.95, 0.46, txt, bg, fg, size=12.5)
        px += 2.08

    add_card(s, MX, 4.34, 6.18, 2.10, accent=CYAN, fill=CARD_BG)
    add_textbox(s, MX + 0.24, 4.46, 5.75, 0.34, "GVHD: ThS. Nguyễn Văn Cẩn  ·  Nhóm AEGIS-EBS", size=14.0, color=CYAN, bold=True)
    add_textbox(
        s, MX + 0.24, 4.86, 5.75, 1.48,
        "• Nguyễn Ngọc Tình (2380614851)\n"
        "• Bùi Thanh Long Ẩn (2380600103)\n"
        "• Nguyễn Hoàng Tùng (2380602485)\n"
        "• Võ Thành Đông (2380600518)",
        size=13.5, color=TEXT_BODY, line_spacing=1.28,
    )

    add_framed_image(
        s, IMG_TWIN_V2, 7.12, 0.62, 5.60, 5.82,
        caption="Web 3D Digital Twin · 10 Tầng × 4 Khu · Kết nối thực tế TLS & ESP32-S3",
        border=CYAN,
    )

    add_textbox(s, MX, 6.95, 9.5, 0.32, "⚠ SIMULATION / TRAINING ONLY — Đồ án học thuật, không thay thế hệ thống PCCC chứng nhận.", size=11.0, color=AMBER)
    add_textbox(s, SLIDE_W - MX - 1.3, 6.95, 1.3, 0.32, f"01 / {TOTAL_SLIDES:02d}", size=11.0, color=TEXT_MUTED, bold=True, align=PP_ALIGN.RIGHT)

    add_notes(s, """
[Slide 1 — Mở đầu (20 giây)]
- Chào Hội đồng, giới thiệu đồ án AEGIS-EBS: hệ thống server phát thông báo khẩn cấp chạy 100% trong mạng LAN, kết nối đồng thời máy tính, điện thoại, trình duyệt và mạch phần cứng ESP32-S3 có cảm biến lửa/khí gas.
- Cấu trúc trình bày: 10 slide ngắn gọn (5 phút) đi thẳng vào kiến thức trọng tâm, sau đó demo trực tiếp 6 yêu cầu đề tài trên thiết bị thật (7 phút).
""")


# ---------------------------------------------------------------------------
# Slide 2 — 6 Yêu cầu Đề tài
# ---------------------------------------------------------------------------

def slide_02_requirements(prs):
    s = prs.slides.add_slide(prs.slide_layouts[6])
    add_header(
        s,
        "6 Yêu cầu Cốt lõi của Đề tài",
        "Đáp ứng trực tiếp 1-đối-1 toàn bộ yêu cầu đề bài — có kiểm thử tự động & demo sống",
        "TRỌNG TÂM ĐỀ TÀI", PILL_BLUE_BG, CYAN, 2,
    )

    cards = [
        ("01", "Phát đa client", CYAN, "1 Server phát song song tới\nWindows, Android, Web & ESP32."),
        ("02", "4 Mức ưu tiên", RED, "CRITICAL > EMERGENCY > WARNING > INFO.\nCắt mặt 10.000 INFO trong 176,5 ms."),
        ("03", "Xác nhận 2 tầng", EMERALD, "ACK_RECEIVED (máy đã lưu)\n≠ ACK_USER (người đã đọc) + Roll-Call."),
        ("04", "Gửi lại khi lỗi", AMBER, "Retry backoff 3s → 6s → 12s → FAILED.\nCó mạng lại tự đồng bộ SYNC."),
        ("05", "Nhật ký SHA-256", PURPLE, "Tab Nhật ký 1.000 dòng tô màu.\nNối chuỗi SHA-256 chống sửa 1 byte."),
        ("06", "Phân quyền RBAC", ORANGE, "Kiểm quyền từng tầng tại Server:\nfloor7 · secops · admin."),
    ]

    cw = (UW - 0.44) / 3.0
    ch = 2.40
    for idx, (num, title, col, desc) in enumerate(cards):
        r, c = divmod(idx, 3)
        x = MX + c * (cw + 0.22)
        y = 1.66 + r * (ch + 0.28)
        add_card(s, x, y, cw, ch, accent=col, fill=CARD_BG, top_bar=True)
        add_pill(s, x + 0.22, y + 0.26, 0.56, 0.38, num, CARD_ALT, col, size=13.5)
        add_textbox(s, x + 0.90, y + 0.24, cw - 1.08, 0.44, title, size=17.5, color=TEXT_PRI, bold=True, valign=MSO_ANCHOR.MIDDLE)
        add_textbox(s, x + 0.22, y + 0.90, cw - 0.44, 1.25, desc, size=15.0, color=TEXT_BODY, line_spacing=1.34)

    add_notes(s, """
[Slide 2 — 6 Yêu cầu cốt lõi (30 giây)]
- Nhắc lại ngắn gọn 6 yêu cầu trong tên đề tài: phát đa client, mức độ ưu tiên, xác nhận đã nhận, gửi lại khi thất bại, ghi nhật ký và phân quyền người phát.
- Mọi yêu cầu đều giải quyết trọn vẹn ở tầng giao thức mạng và sẽ được demo trực tiếp ngay sau phần slide.
""")


# ---------------------------------------------------------------------------
# Slide 3 — Mô hình Kiến trúc (Trụ cột 1)
# ---------------------------------------------------------------------------

def slide_03_architecture(prs):
    s = prs.slides.add_slide(prs.slide_layouts[6])
    add_header(
        s,
        "Mô hình Kiến trúc Hệ thống",
        "Client–Server tập trung · 100% LAN Offline · 1 lõi Server Java phục vụ 5 nền tảng",
        "TRỤ CỘT 1 · MÔ HÌNH", PILL_BLUE_BG, CYAN, 3,
    )

    col_y, col_h = 1.60, 4.44
    w_l, w_m, w_r = 3.55, 4.15, 3.63
    x_l = MX
    x_m = x_l + w_l + 0.38
    x_r = x_m + w_m + 0.38

    add_textbox(s, x_l + w_l + 0.01, 3.55, 0.36, 0.48, "⇄", size=24, color=CYAN, bold=True, align=PP_ALIGN.CENTER)
    add_textbox(s, x_m + w_m + 0.01, 3.55, 0.36, 0.48, "⇄", size=24, color=EMERALD, bold=True, align=PP_ALIGN.CENTER)

    # LEFT: Control
    add_card(s, x_l, col_y, w_l, col_h, accent=CYAN, top_bar=True)
    add_textbox(s, x_l + 0.22, col_y + 0.20, w_l - 0.44, 0.36, "1. ĐIỀU HÀNH (NOC)", size=15.0, color=CYAN, bold=True)
    for i, (t, d) in enumerate([
        ("MacBook AEGIS-EBS.app", "Điều hành · Giám sát · Nhật ký"),
        ("Web 3D Digital Twin", "Mô hình 10 tầng × 4 khu live"),
        ("Java Bridge (:9445)", "Cổng HTTP/WS · 0 Python"),
    ]):
        by = col_y + 0.78 + i * 1.18
        add_card(s, x_l + 0.20, by, w_l - 0.40, 0.98, fill=CARD_ALT)
        add_textbox(s, x_l + 0.34, by + 0.12, w_l - 0.68, 0.32, t, size=14.5, color=TEXT_PRI, bold=True)
        add_textbox(s, x_l + 0.34, by + 0.48, w_l - 0.68, 0.38, d, size=13.0, color=TEXT_SEC)

    # CENTER: Java Server Core
    add_card(s, x_m, col_y, w_m, col_h, accent=AMBER, fill=CARD_DARK, top_bar=True)
    add_textbox(s, x_m + 0.22, col_y + 0.20, w_m - 0.44, 0.36, "2. MÁY CHỦ LÕI (JAVA 24)", size=15.0, color=AMBER, bold=True)
    for i, (t, d, c) in enumerate([
        ("9 Cổng Mạng CMP180", "TLS :9443 · WS :9444 · HA :9448\nUDP :9999 · Mcast :9998 · RMI :9446", AMBER),
        ("4-Shard Fanout & IoT", "PriorityScheduler · Retry · SOS 3s", CYAN),
        ("Database 26 Bảng", "SQLite WAL (Edge) | PostgreSQL 18.3", EMERALD),
    ]):
        by = col_y + 0.76 + i * 1.20
        bh = 1.06 if i == 0 else 0.96
        add_card(s, x_m + 0.20, by, w_m - 0.40, bh, fill=CARD_BG, border=c)
        add_textbox(s, x_m + 0.34, by + 0.10, w_m - 0.68, 0.30, t, size=14.5, color=c, bold=True)
        add_textbox(s, x_m + 0.34, by + 0.42, w_m - 0.68, bh - 0.48, d, size=12.8, color=TEXT_SEC, line_spacing=1.18)

    # RIGHT: Devices
    add_card(s, x_r, col_y, w_r, col_h, accent=EMERALD, top_bar=True)
    add_textbox(s, x_r + 0.22, col_y + 0.20, w_r - 0.44, 0.36, "3. THIẾT BỊ THẬT (40 PHÒNG)", size=15.0, color=EMERALD, bold=True)
    for i, (t, d) in enumerate([
        ("Windows & Android App", "Flutter TLS 1.3 · Popup đỏ toàn màn"),
        ("Web Client đa tab", "Mở nhanh trên Chrome / Mobile"),
        ("ESP32-S3 Beacon (v2.3.1)", "Lửa KY-026 · Gas MQ-2 · SOS 3s"),
    ]):
        by = col_y + 0.78 + i * 1.18
        add_card(s, x_r + 0.20, by, w_r - 0.40, 0.98, fill=CARD_ALT)
        add_textbox(s, x_r + 0.32, by + 0.12, w_r - 0.64, 0.32, t, size=14.5, color=TEXT_PRI, bold=True)
        add_textbox(s, x_r + 0.32, by + 0.48, w_r - 0.64, 0.38, d, size=12.0, color=TEXT_SEC)

    add_card(s, MX, 6.24, UW, 0.56, accent=EMERALD, fill=CARD_ALT)
    add_textbox(
        s, MX + 0.24, 6.30, UW - 0.48, 0.44,
        "Chỉ gửi thiết bị đang ONLINE · Đồng bộ xóa DB realtime · Dự phòng Active-Standby HA chống sập Server.",
        size=14.5, color=TEXT_PRI, bold=True, valign=MSO_ANCHOR.MIDDLE,
    )

    add_notes(s, """
[Slide 3 — Mô hình kiến trúc (40 giây)]
- Mô hình Client–Server tập trung gồm 3 lớp:
  1. Điều hành (MacBook NOC & Web 3D Digital Twin)
  2. Máy chủ lõi Java 24 quản lý 9 cổng mạng, hàng đợi ưu tiên 4 shard và CSDL 26 bảng (SQLite WAL hoặc PostgreSQL 18.3)
  3. Thiết bị nhận gồm máy Windows, điện thoại Android, trình duyệt Web đa tab và mạch phần cứng ESP32-S3.
""")


# ---------------------------------------------------------------------------
# Slide 4 — Giao thức EBSP/2.0 & Luồng 5 bước
# ---------------------------------------------------------------------------

def slide_04_protocol_and_flow(prs):
    s = prs.slides.add_slide(prs.slide_layouts[6])
    add_header(
        s,
        "Giao thức EBSP/2.0 & Luồng Truyền Tin",
        "Đóng khung nhị phân chống dính/tách gói — Chạy thống nhất trên Java, Dart và C++ ESP32",
        "70% LTM · GIAO THỨC", PILL_BLUE_BG, CYAN, 4,
    )

    # Binary frame visual
    add_card(s, MX, 1.56, UW, 1.32, fill=CARD_DARK, border=CYAN)
    add_textbox(s, MX + 0.24, 1.66, 6.5, 0.30, "KHUNG GÓI TIN EBSP/2.0 (TRÊN TLS 1.3 :9443)", size=13.5, color=CYAN, bold=True)
    add_rect(s, MX + 0.24, 2.04, 2.95, 0.66, fill=PILL_BLUE_BG, border=CYAN, border_pt=1.2, rounded=True, radius=0.10)
    add_textbox(s, MX + 0.28, 2.08, 2.87, 0.58, "4 Byte Length\n(Big-Endian)", size=14.0, color=TEXT_PRI, bold=True, align=PP_ALIGN.CENTER, valign=MSO_ANCHOR.MIDDLE, font=FONT_MONO)
    add_rect(s, MX + 3.30, 2.04, 8.55, 0.66, fill=CARD_ALT, border=EMERALD, border_pt=1.2, rounded=True, radius=0.05)
    add_textbox(
        s, MX + 3.44, 2.08, 8.28, 0.58,
        'JSON UTF-8 (<= 64 KiB): {"version":2, "type":"ALERT_PUSH", "payload":{...}}',
        size=13.5, color=EMERALD, bold=True, valign=MSO_ANCHOR.MIDDLE, font=FONT_MONO,
    )

    # 5-step flow
    add_textbox(s, MX, 3.12, 6.0, 0.32, "LUỒNG GỬI TIN AN TOÀN 5 BƯỚC", size=14.0, color=AMBER, bold=True)
    steps = [
        ("① TLS 1.3", "Xác thực CA\n& Nonce", CYAN),
        ("② RBAC", "Kiểm quyền\ntừng tầng", ORANGE),
        ("③ Outbox", "Lưu DB &\nSHA-256", PURPLE),
        ("④ Fanout", "4 shard &\nƯu tiên", RED),
        ("⑤ ACK", "Lưu bền → ACK\nLỗi Retry 3×", EMERALD),
    ]
    sw, gap, sy = 2.15, 0.33, 3.52
    for idx, (title, desc, col) in enumerate(steps):
        sx = MX + idx * (sw + gap)
        add_card(s, sx, sy, sw, 1.48, accent=col, fill=CARD_BG, top_bar=True)
        add_textbox(s, sx + 0.14, sy + 0.18, sw - 0.28, 0.38, title, size=15.5, color=col, bold=True, align=PP_ALIGN.CENTER)
        add_textbox(s, sx + 0.14, sy + 0.64, sw - 0.28, 0.72, desc, size=13.5, color=TEXT_BODY, align=PP_ALIGN.CENTER, line_spacing=1.22)
        if idx < len(steps) - 1:
            add_textbox(s, sx + sw + 0.01, sy + 0.54, gap - 0.02, 0.38, "→", size=20, color=TEXT_MUTED, bold=True, align=PP_ALIGN.CENTER)

    # Bottom 3 short pillars
    pw = (UW - 0.44) / 3.0
    for idx, (title, desc, col) in enumerate([
        ("PriorityScheduler", "Rút CRITICAL trước · chống đói cấp thấp.", CYAN),
        ("Retry & Tombstone", "Thử lại 3s / 6s / 12s · hủy không hồi sinh.", AMBER),
        ("Reconnect SYNC", "Có mạng lại tự đồng bộ tin lỡ (0,27 s).", EMERALD),
    ]):
        px = MX + idx * (pw + 0.22)
        add_card(s, px, 5.34, pw, 1.38, accent=col, fill=CARD_ALT)
        add_textbox(s, px + 0.22, 5.48, pw - 0.36, 0.34, title, size=15.5, color=col, bold=True)
        add_textbox(s, px + 0.22, 5.90, pw - 0.36, 0.68, desc, size=14.0, color=TEXT_BODY, line_spacing=1.25)

    add_notes(s, """
[Slide 4 — Giao thức EBSP/2.0 & Luồng truyền tin (45 giây)]
- TCP là luồng byte liên tục nên nhóm tự định nghĩa khung 4 byte chiều dài Big-Endian + thân JSON UTF-8, đọc bằng readFully() để chống tách/dính gói (đạt 60/60 test protocol).
- Mỗi lệnh phát đi qua 5 bước: TLS 1.3 → kiểm RBAC → lưu DB + băm SHA-256 trước → 4 luồng Sharded Fanout theo mức ưu tiên → ACK 2 tầng hoặc tự Retry 3s/6s/12s.
""")


# ---------------------------------------------------------------------------
# Slide 5 — Phủ trọn 9/9 Bài Giáo trình CMP180
# ---------------------------------------------------------------------------

def slide_05_course_map(prs):
    s = prs.slides.add_slide(prs.slide_layouts[6])
    add_header(
        s,
        "Ánh xạ 9 / 9 Bài Giáo trình CMP180 (70% LTM)",
        "Toàn bộ kiến thức cốt lõi của học phần đều được áp dụng thực tế trong hệ thống",
        "70% LTM · BÀI 1–9", PILL_BLUE_BG, CYAN, 5,
    )

    headers = ["Bài học", "Kiến thức mạng", "Áp dụng trong AEGIS-EBS"]
    rows = [
        ("Bài 1–2", "Giao thức & I/O Stream", "Khung EBSP/2.0 4B + readFully() (60 test)"),
        ("Bài 3", "Đa luồng (Threads)", "Virtual Threads + 4-Shard Fanout (500/500 ACK)"),
        ("Bài 4", "Địa chỉ IP & NIC", "Tự nhận IP LAN/Hotspot + cấp SAN cert"),
        ("Bài 5", "TCP / TLS Socket", "TLS 1.3 :9443 (Pin CA) + HA Replication :9448"),
        ("Bài 6", "Lưu trữ & Truyền file", "TLS AlertArchive :9449 (Semaphore + JEP 290)"),
        ("Bài 7", "UDP Datagram", "UDP Discovery :9999 + xác thực nonce"),
        ("Bài 8", "Multicast IP", "Gợi ý Ed25519 239.10.10.10:9998 (67 test)"),
        ("Bài 9", "Java RMI", "Thống kê chỉ đọc TLS RMI :9446 (JEP 290)"),
    ]

    add_table(
        s, MX, 1.56, UW, 5.20,
        headers=headers, rows=rows,
        col_widths=[1.55, 3.35, 7.19],
        header_size=14.5, body_size=14.5, highlight_col=2, bold_cols=(0,),
    )

    add_notes(s, """
[Slide 5 — Phủ trọn 9/9 bài CMP180 (35 giây)]
- Bảng đối chiếu nhanh 70% điểm nền tảng Lập trình mạng: từ I/O Stream Bài 2, đa luồng Bài 3, TCP/TLS Bài 5, lưu trữ tệp Bài 6, UDP Bài 7, Multicast Bài 8 đến TLS RMI Bài 9 — tổng 658 test Java đạt 100%.
""")


# ---------------------------------------------------------------------------
# Slide 6 — Tính Thực tế & Phần cứng IoT ESP32-S3 (Trụ cột 2)
# ---------------------------------------------------------------------------

def slide_06_iot_and_product(prs):
    s = prs.slides.add_slide(prs.slide_layouts[6])
    add_header(
        s,
        "Chức năng Thực tế & Phần cứng ESP32-S3",
        "Tích hợp cảm biến lửa/gas thật, nút sơ tán khẩn cấp 3 giây và ứng dụng đa nền tảng",
        "TRỤ CỘT 2 · THỰC TẾ", PILL_EMERALD_BG, EMERALD, 6,
    )

    lw = 6.35
    rw = UW - lw - 0.34
    rx = MX + lw + 0.34
    bw = (lw - 0.80) / 3.0

    # LEFT TOP: Sensors 5s -> 10s -> CRITICAL
    add_card(s, MX, 1.58, lw, 2.46, accent=AMBER, fill=CARD_BG, top_bar=True)
    add_textbox(s, MX + 0.22, 1.74, lw - 0.44, 0.34, "CẢM BIẾN LỬA (KY-026) & KHÍ GAS (MQ-2)", size=15.0, color=AMBER, bold=True)
    for i, (t, d, c) in enumerate([
        ("1. Duy trì ≥ 5s", "Lọc báo giả\ntức thời", AMBER),
        ("2. Admin 10s", "Xác nhận / Hủy\n(Hoặc 0s ngay)", ORANGE),
        ("3. CRITICAL", "Còi hú liên tục\n+ LED chớp đỏ", RED),
    ]):
        bx = MX + 0.20 + i * (bw + 0.20)
        add_card(s, bx, 2.22, bw, 1.56, accent=c, fill=CARD_ALT)
        add_textbox(s, bx + 0.10, 2.34, bw - 0.20, 0.34, t, size=14.0, color=c, bold=True, align=PP_ALIGN.CENTER)
        add_textbox(s, bx + 0.10, 2.78, bw - 0.20, 0.82, d, size=13.5, color=TEXT_BODY, align=PP_ALIGN.CENTER, line_spacing=1.22)

    # LEFT BOTTOM: Physical SOS Hold 3s
    add_card(s, MX, 4.28, lw, 2.46, accent=RED, fill=CARD_BG, top_bar=True)
    add_textbox(s, MX + 0.22, 4.44, lw - 0.44, 0.34, "NÚT SOS VẬT LÝ GIỮ 3 GIÂY (v2.3.1)", size=15.0, color=RED, bold=True)
    for i, (t, d, c) in enumerate([
        ("Giữ SOS 3s", "Nút cứng GPIO 18\n(Có Offline Mode)", RED),
        ("Phát ngay (0s)", "Sơ tán Toàn tòa\nKhông nêu lý do", ORANGE),
        ("Khóa đỏ", "Chỉ xanh lại khi\nAdmin Báo xanh", EMERALD),
    ]):
        bx = MX + 0.20 + i * (bw + 0.20)
        add_card(s, bx, 4.92, bw, 1.56, accent=c, fill=CARD_ALT)
        add_textbox(s, bx + 0.10, 5.04, bw - 0.20, 0.34, t, size=14.0, color=c, bold=True, align=PP_ALIGN.CENTER)
        add_textbox(s, bx + 0.10, 5.48, bw - 0.20, 0.82, d, size=13.5, color=TEXT_BODY, align=PP_ALIGN.CENTER, line_spacing=1.22)

    # RIGHT: Key Enterprise Features (4 crisp compact cards)
    add_card(s, rx, 1.58, rw, 5.16, accent=CYAN, fill=CARD_BG, top_bar=True)
    add_textbox(s, rx + 0.24, 1.76, rw - 0.48, 0.36, "TÍNH NĂNG ĐIỀU HÀNH CHÍNH", size=15.5, color=CYAN, bold=True)
    right_feats = [
        ("Đa nền tảng chạy nền", "Mac NOC · Win .exe · Android .apk · Web đa tab"),
        ("Phát nhanh & Điểm danh", "12 mẫu sẵn 4 cấp · Roll-Call · Biên bản HTML/CSV"),
        ("Báo cáo 2 chiều", "Nhân viên gửi SOS & sự cố kỹ thuật về NOC"),
        ("Quản trị tập trung", "Reset DB đồng bộ realtime · Test 9 linh kiện ESP32"),
    ]
    for i, (ft, fd) in enumerate(right_feats):
        fy = 2.26 + i * 1.08
        add_card(s, rx + 0.22, fy, rw - 0.44, 0.92, fill=CARD_ALT)
        add_textbox(s, rx + 0.36, fy + 0.10, rw - 0.72, 0.32, f"▸ {ft}", size=14.5, color=TEXT_PRI, bold=True)
        add_textbox(s, rx + 0.36, fy + 0.46, rw - 0.72, 0.36, fd, size=12.8, color=TEXT_SEC)

    add_notes(s, """
[Slide 6 — Tính thực tế & Phần cứng ESP32-S3 (45 giây)]
- Trên mạch ESP32-S3 thật (firmware v2.3.1) có 2 luồng an toàn:
  1. Cảm biến lửa KY-026 và khí gas MQ-2: lọc báo giả 2 lớp (duy trì >= 5 giây tại mạch, gửi phòng Admin đếm ngược 10 giây — hoặc đặt 0 giây phát ngay — nếu không ai trực sẽ tự phát CRITICAL).
  2. Nút SOS cứng giữ 3 giây: phát sơ tán khẩn cấp toàn tòa nhà ngay lập tức không phân biệt nguyên nhân, giữ màn hình và đèn đỏ cho tới khi Admin bấm Báo xanh (All-Clear).
- Phía phần mềm hỗ trợ đầy đủ 4 nền tảng, 12 mẫu phát nhanh, báo sự cố 2 chiều và tự kiểm tra 9 linh kiện ESP32 từ xa.
""")


# ---------------------------------------------------------------------------
# Slide 7 — Phân quyền RBAC, Bảo mật & Nhật ký SHA-256
# ---------------------------------------------------------------------------

def slide_07_security_rbac_audit(prs):
    s = prs.slides.add_slide(prs.slide_layouts[6])
    add_header(
        s,
        "Phân quyền RBAC & Nhật ký SHA-256",
        "Ép quyền ở tầng giao thức Server — Mọi thao tác đều niêm phong chống sửa đổi",
        "BẢO MẬT & AUDIT", PILL_PURPLE_BG, PURPLE, 7,
    )

    lw = 5.95
    add_textbox(s, MX, 1.54, lw, 0.34, "SCOPED RBAC (3 VAI TRÒ ĐIỀU HÀNH)", size=14.5, color=CYAN, bold=True)
    add_table(
        s, MX, 1.96, lw, 3.05,
        headers=["Tài khoản", "Quyền được phép / Bị chặn"],
        rows=[
            ("floor7\n(Tầng 7)", "Chỉ phát & xem Tầng 7.\nPhát tầng khác → FORBIDDEN."),
            ("secops\n(An ninh)", "Phát Toàn tòa & chỉnh cảm biến.\nChặn Quản trị & Nhật ký."),
            ("admin\n(Quản trị)", "Toàn quyền User/Device, Reset DB,\nTest mạch ESP32 & Nhật ký."),
        ],
        col_widths=[1.65, 4.30],
        header_size=14.0, body_size=14.0, bold_cols=(0,),
    )

    add_card(s, MX, 5.26, lw, 1.46, accent=RED, fill=CARD_BG)
    add_bullets(
        s, MX + 0.22, 5.44, lw - 0.44, 1.16,
        [
            ("Thu hồi tức thời: ", "Ngắt socket TLS trong 3,5 ms."),
            ("Mật khẩu & Kênh: ", "Argon2id (19 MiB) · TLS 1.3 Pin CA."),
        ],
        size=14.0, lead_color=RED, body_color=TEXT_BODY, space_after=12.0,
    )

    rx = MX + lw + 0.34
    rw = UW - lw - 0.34
    add_card(s, rx, 1.54, rw, 5.18, accent=EMERALD, fill=CARD_BG, top_bar=True)
    add_textbox(s, rx + 0.24, 1.74, rw - 0.48, 0.34, "CHUỖI BĂM NHẬT KÝ SHA-256", size=15.0, color=EMERALD, bold=True)

    # Hash chain visual
    chain_y, bw = 2.24, 1.62
    for idx, (seq, lbl, col) in enumerate([
        ("#1 GENESIS", "0000… → a1c9", CYAN),
        ("#2 PUBLISH", "a1c9 → f48b", ORANGE),
        ("#3 FORBIDDEN", "f48b → 7e2d", RED),
    ]):
        bx = rx + 0.22 + idx * (bw + 0.22)
        add_card(s, bx, chain_y, bw, 0.92, fill=CARD_ALT, border=col)
        add_textbox(s, bx + 0.06, chain_y + 0.12, bw - 0.12, 0.30, seq, size=11.5, color=col, bold=True, align=PP_ALIGN.CENTER)
        add_textbox(s, bx + 0.06, chain_y + 0.46, bw - 0.12, 0.34, lbl, size=11.0, color=TEXT_BODY, align=PP_ALIGN.CENTER, font=FONT_MONO)
        if idx < 2:
            add_textbox(s, bx + bw + 0.01, chain_y + 0.28, 0.20, 0.34, "→", size=16, color=EMERALD, bold=True, align=PP_ALIGN.CENTER)

    audit_pts = [
        ("Tab Nhật ký riêng (1.000 dòng)", "Tô 5 nhóm màu + ghi chú tiếng Việt rõ nghĩa"),
        ("Chống sửa ngầm Database", "Sửa 1 byte làm gãy chuỗi (báo BROKEN ngay)"),
        ("Kiểm chứng 1 chạm", "Nút Verify SHA-256 & ./run demo tamper-check"),
    ]
    for i, (at, ad) in enumerate(audit_pts):
        ay = 3.44 + i * 1.04
        add_card(s, rx + 0.22, ay, rw - 0.44, 0.88, fill=CARD_ALT)
        add_textbox(s, rx + 0.36, ay + 0.09, rw - 0.72, 0.30, f"▸ {at}", size=14.0, color=TEXT_PRI, bold=True)
        add_textbox(s, rx + 0.36, ay + 0.44, rw - 0.72, 0.34, ad, size=12.8, color=TEXT_SEC)

    add_notes(s, """
[Slide 7 — Phân quyền & Nhật ký SHA-256 (40 giây)]
- RBAC kiểm tra trực tiếp trên DB mỗi lệnh; khóa tài khoản/thiết bị lập tức ngắt kết nối TLS trong 3,5 ms.
- Nhật ký kiểm toán có tab riêng hiển thị 1.000 dòng tô màu, ghi chú tiếng Việt dễ đọc; mỗi dòng nối mã băm SHA-256 với dòng trước nên sửa 1 byte trong SQLite sẽ bị phát hiện ngay lập tức.
""")


# ---------------------------------------------------------------------------
# Slide 8 — So sánh Ưu điểm Nổi bật (Trụ cột 3)
# ---------------------------------------------------------------------------

def slide_08_advantages(prs):
    s = prs.slides.add_slide(prs.slide_layouts[6])
    add_header(
        s,
        "Ưu điểm Nổi bật của AEGIS-EBS",
        "So sánh trực diện với ứng dụng Socket cơ bản và Cloud Push / MQTT",
        "TRỤ CỘT 3 · ƯU ĐIỂM", PILL_EMERALD_BG, EMERALD, 8,
    )

    headers = ["Tiêu chí", "Socket / UDP cơ bản", "Cloud Push / MQTT", "AEGIS-EBS"]
    rows = [
        ("Mất Internet", "Chạy LAN đơn giản", "Tê liệt hoàn toàn", "100% LAN Offline + HA"),
        ("Độ tin cậy", "Dễ mất gói", "Chỉ biết đẩy tới app", "ACK 2 tầng + Retry + SYNC"),
        ("Ưu tiên", "Không phân cấp", "Hàng đợi FIFO", "4 cấp + Cắt mặt 176,5 ms"),
        ("Bảo mật", "Truyền rõ, không log", "Phụ thuộc bên thứ 3", "TLS 1.3 + RBAC + SHA-256"),
        ("Thiết bị", "Chỉ console demo", "Khó nối còi đèn IoT", "Win · Android · 3D · ESP32"),
    ]

    add_table(
        s, MX, 1.66, UW, 4.92,
        headers=headers, rows=rows,
        col_widths=[2.20, 2.85, 2.95, 4.09],
        header_size=15.0, body_size=15.0, highlight_col=3, bold_cols=(0,),
    )

    add_notes(s, """
[Slide 8 — Ưu điểm nổi bật (30 giây)]
- Nhấn mạnh 3 điểm khác biệt rõ nhất: chạy độc lập 100% mạng LAN khi đứt Internet, phân tách ACK máy vs người đọc kèm Retry/SYNC, và kết hợp hoàn chỉnh phần mềm đa OS với phần cứng cảm biến ESP32-S3.
""")


# ---------------------------------------------------------------------------
# Slide 9 — Kết quả Kiểm chứng, Hạn chế & Hướng phát triển (Trụ cột 4)
# ---------------------------------------------------------------------------

def slide_09_results_and_limits(prs):
    s = prs.slides.add_slide(prs.slide_layouts[6])
    add_header(
        s,
        "Kết quả Kiểm chứng & Đánh giá Hoàn thiện",
        "Số liệu đo thật từ kiểm thử tự động, benchmark và phần cứng ESP32-S3 (docs/evidence/)",
        "TRỤ CỘT 4 · ĐÁNH GIÁ", PILL_ORANGE_BG, AMBER, 9,
    )

    kpis = [
        ("815", "Test PASS (0 lỗi)", "658 Java · 64 Flutter\n68 Web · 25 Python", EMERALD),
        ("500 / 500", "ACK 100% · 0 Retry", "4-Shard Fanout\nPublish 32,79 ms", CYAN),
        ("176,5 ms", "Ưu tiên CRITICAL", "Vượt 10.000 INFO\n(Hàng INFO: 10,9 s)", RED),
        ("1,99 s", "HA Failover kill -9", "ESP32 thật: 3,63 s\n0 cảnh báo bị mất", AMBER),
    ]
    kw = (UW - 0.60) / 4.0
    for i, (val, title, sub, col) in enumerate(kpis):
        kx = MX + i * (kw + 0.20)
        add_card(s, kx, 1.58, kw, 2.24, accent=col, fill=CARD_BG, top_bar=True)
        add_textbox(s, kx + 0.12, 1.78, kw - 0.24, 0.72, val, size=32.0, color=col, bold=True, align=PP_ALIGN.CENTER, valign=MSO_ANCHOR.MIDDLE)
        add_textbox(s, kx + 0.12, 2.56, kw - 0.24, 0.34, title, size=14.5, color=TEXT_PRI, bold=True, align=PP_ALIGN.CENTER)
        add_textbox(s, kx + 0.12, 2.96, kw - 0.24, 0.74, sub, size=13.0, color=TEXT_SEC, align=PP_ALIGN.CENTER, line_spacing=1.22)

    bw = (UW - 0.32) / 2.0
    add_card(s, MX, 4.12, bw, 2.62, accent=ORANGE, fill=CARD_BG)
    add_textbox(s, MX + 0.24, 4.28, bw - 0.44, 0.34, "HẠN CHẾ TRUNG THỰC", size=15.0, color=ORANGE, bold=True)
    add_bullets(
        s, MX + 0.22, 4.74, bw - 0.44, 1.85,
        [
            ("SQLite HA: ", "Có cửa sổ RPO ngắn (PostgreSQL 18.3 đã khắc phục)."),
            ("PKI nội bộ: ", "Chưa tích hợp OCSP/CRL & HSM."),
            ("Phần cứng mẫu: ", "1 board ESP32-S3 mức mô phỏng học thuật."),
        ],
        size=14.0, lead_color=TEXT_PRI, body_color=TEXT_SEC, space_after=10.0,
    )

    rx = MX + bw + 0.32
    add_card(s, rx, 4.12, bw, 2.62, accent=EMERALD, fill=CARD_BG)
    add_textbox(s, rx + 0.24, 4.28, bw - 0.44, 0.34, "HƯỚNG PHÁT TRIỂN", size=15.0, color=EMERALD, bold=True)
    add_bullets(
        s, rx + 0.22, 4.74, bw - 0.44, 1.85,
        [
            ("Đa tòa nhà: ", "Cụm Active-Active & trạm chuyển tiếp tầng."),
            ("Phần cứng: ", "Cảm biến chuẩn PCCC & cập nhật OTA ký số."),
            ("Doanh nghiệp: ", "Neo Audit Hash ra kho WORM & đăng nhập SSO."),
        ],
        size=14.0, lead_color=TEXT_PRI, body_color=TEXT_SEC, space_after=10.0,
    )

    add_notes(s, """
[Slide 9 — Kết quả & Hạn chế (35 giây)]
- Tóm tắt 4 con số đo thật nổi bật (815 test PASS, 500/500 ACK, ưu tiên 176,5 ms, HA failover 1,99s / 3,63s).
- Nêu ngắn gọn 3 hạn chế thực tế và 3 hướng mở rộng trong tương lai.
""")


# ---------------------------------------------------------------------------
# Slide 10 — Kịch bản Demo Sống & Kết luận
# ---------------------------------------------------------------------------

def slide_10_demo_and_closing(prs):
    s = prs.slides.add_slide(prs.slide_layouts[6])
    add_header(
        s,
        "Lộ trình Demo Trực tiếp (4 Thiết bị Thật)",
        "MacBook (Server + NOC) · Windows PC · Android Phone · Mạch ESP32-S3 thật",
        "DEMO & KẾT LUẬN", PILL_EMERALD_BG, EMERALD, 10,
    )

    steps = [
        ("01", "Đa thiết bị & 3D Twin", "4 thiết bị online đồng thời", CYAN),
        ("02", "Phân quyền RBAC", "floor7 → secops → admin", ORANGE),
        ("03", "4 Mức ưu tiên", "INFO → WARNING → CRITICAL", RED),
        ("04", "ACK 2 tầng & Retry", "Roll-Call 0/3 → 3/3 · SYNC", EMERALD),
        ("05", "Nhật ký SHA-256", "1.000 dòng tô màu · Verify", PURPLE),
        ("06", "ESP32-S3 Thật", "Lửa/Gas & SOS 3s → Báo xanh", AMBER),
    ]
    cw, ch = (UW - 0.44) / 3.0, 1.56
    for idx, (num, title, desc, col) in enumerate(steps):
        r, c = divmod(idx, 3)
        x = MX + c * (cw + 0.22)
        y = 1.62 + r * (ch + 0.22)
        add_card(s, x, y, cw, ch, accent=col, fill=CARD_BG)
        add_pill(s, x + 0.22, y + 0.22, 0.52, 0.34, num, CARD_ALT, col, size=12.5)
        add_textbox(s, x + 0.86, y + 0.20, cw - 1.02, 0.40, title, size=16.0, color=TEXT_PRI, bold=True, valign=MSO_ANCHOR.MIDDLE)
        add_textbox(s, x + 0.22, y + 0.80, cw - 0.40, 0.56, desc, size=14.0, color=TEXT_SEC)

    add_card(s, MX, 5.30, UW, 1.46, accent=EMERALD, fill=PILL_EMERALD_BG, border=EMERALD, top_bar=True)
    add_textbox(
        s, MX + 0.30, 5.48, UW - 0.60, 0.56,
        "Cảm ơn Thầy/Cô đã lắng nghe — Xin mời xem Demo trực tiếp!",
        size=22.0, color=TEXT_PRI, bold=True, align=PP_ALIGN.CENTER, valign=MSO_ANCHOR.MIDDLE,
    )
    add_textbox(
        s, MX + 0.30, 6.12, UW - 0.60, 0.42,
        "Kính mời Hội đồng đặt câu hỏi sau phần trình diễn · Nhóm AEGIS-EBS",
        size=14.5, color=EMERALD, align=PP_ALIGN.CENTER, valign=MSO_ANCHOR.MIDDLE,
    )

    add_notes(s, """
[Slide 10 — Chuyển sang Demo sống (20 giây)]
- Trình bày 6 bước sẽ demo ngay bây giờ trên 4 thiết bị thật, sau đó chuyển màn hình sang AEGIS-EBS.app và 3D Digital Twin.
""")


# ---------------------------------------------------------------------------
# Slide 11 [Phụ lục Q&A 1/2] — HA Failover & Multicast (Bài 8)
# ---------------------------------------------------------------------------

def slide_11_qa_ha_multicast(prs):
    s = prs.slides.add_slide(prs.slide_layouts[6])
    add_header(
        s,
        "Phụ lục Q&A: Active-Standby HA & Multicast",
        "Mở khi Hội đồng hỏi sâu về chịu lỗi sập Server và đánh đổi lưu lượng Bài 8",
        "PHỤ LỤC Q&A · 1/2", PILL_PURPLE_BG, PURPLE, 11,
    )

    bw = (UW - 0.34) / 2.0
    add_card(s, MX, 1.56, bw, 5.20, accent=CYAN, fill=CARD_BG, top_bar=True)
    add_textbox(s, MX + 0.24, 1.72, bw - 0.48, 0.34, "ACTIVE-STANDBY HA (:9448)", size=15.0, color=CYAN, bold=True)
    add_bullets(
        s, MX + 0.22, 2.16, bw - 0.44, 1.55,
        [
            ("Đồng bộ: ", "VACUUM INTO + SHA-256 + heartbeat TLS."),
            ("Chống split-brain: ", "haEpoch đơn điệu & PG advisory lock."),
            ("Đo kill -9: ", "1,99 s chuẩn · 3,63 s ESP32 (0 mất tin)."),
        ],
        size=14.0, lead_color=TEXT_PRI, body_color=TEXT_SEC, space_after=6.0,
    )
    add_framed_image(
        s, IMG_HA_PROMOTED, MX + 0.22, 3.84, bw - 0.44, 2.74,
        caption="Standby tự thăng cấp Primary sau kill -9",
        border=CYAN,
    )

    rx = MX + bw + 0.34
    add_card(s, rx, 1.56, bw, 5.20, accent=AMBER, fill=CARD_BG, top_bar=True)
    add_textbox(s, rx + 0.24, 1.72, bw - 0.48, 0.34, "MULTICAST 239.10.10.10:9998 (BÀI 8)", size=15.0, color=AMBER, bold=True)
    add_bullets(
        s, rx + 0.22, 2.16, bw - 0.44, 1.55,
        [
            ("Kênh gợi ý: ", "UDP Multicast ký Ed25519 → kéo tin qua TLS."),
            ("Giảm bão SYNC: ", "Scoped 10% giảm −84,8% frame vs Full 100%."),
            ("Đánh đổi thật: ", "+59,5% byte vs TCP Scoped → kênh bổ trợ."),
        ],
        size=14.0, lead_color=TEXT_PRI, body_color=TEXT_SEC, space_after=6.0,
    )
    add_table(
        s, rx + 0.22, 3.92, bw - 0.44, 2.60,
        headers=["Chế độ (16 sub × 100 tin)", "Frames", "Bytes"],
        rows=[
            ("TCP_SCOPED (2/16 đích)", "200", "102.762 B"),
            ("Multicast Scoped 10%", "500", "163.901 B"),
            ("Multicast Full 100%", "3.300", "1.134.238 B"),
        ],
        col_widths=[2.75, 1.15, 1.55],
        header_size=13.0, body_size=13.0, bold_cols=(0,),
    )

    add_notes(s, "[Phụ lục Q&A 1/2] Dự phòng khi Hội đồng hỏi về chịu lỗi HA :9448 hoặc benchmark Multicast Bài 8.")


# ---------------------------------------------------------------------------
# Slide 12 [Phụ lục Q&A 2/2] — Biên bản Hậu kiểm & 5 Lệnh Nhanh
# ---------------------------------------------------------------------------

def slide_12_qa_report_and_cli(prs):
    s = prs.slides.add_slide(prs.slide_layouts[6])
    add_header(
        s,
        "Phụ lục Q&A: Biên bản & Lệnh Kiểm chứng",
        "Chứng minh bằng chứng hậu kiểm và kiểm tra nhanh qua CLI khi vấn đáp",
        "PHỤ LỤC Q&A · 2/2", PILL_PURPLE_BG, PURPLE, 12,
    )

    add_framed_image(
        s, IMG_POST_INCIDENT, MX, 1.56, 6.20, 5.20,
        caption="Biên bản Hậu kiểm HTML/PDF kèm Con dấu SHA-256",
        border=EMERALD,
    )

    rx = MX + 6.52
    rw = UW - 6.52
    add_card(s, rx, 1.56, rw, 5.20, accent=CYAN, fill=CARD_BG, top_bar=True)
    add_textbox(s, rx + 0.24, 1.74, rw - 0.48, 0.34, "5 LỆNH KIỂM CHỨNG NHANH", size=15.0, color=CYAN, bold=True)

    cmds = [
        ("1. Kiểm tra sửa 1 byte Audit (Sandbox):", "./run demo tamper-check"),
        ("2. Xác minh chuỗi SHA-256 DB live:", "./run verify-audit"),
        ("3. Thống kê TLS RMI (Bài 9):", "./run rmi"),
        ("4. Lưu trữ TLS Archive (Bài 6):", "./run archive"),
        ("5. Benchmark ưu tiên E1 (CRITICAL):", "python3 scripts/core_experiments.py e1"),
    ]
    cy = 2.24
    for label, cmd in cmds:
        add_textbox(s, rx + 0.24, cy, rw - 0.48, 0.28, label, size=13.5, color=TEXT_PRI, bold=True)
        add_rect(s, rx + 0.24, cy + 0.30, rw - 0.48, 0.42, fill=CARD_DARK, border=BORDER_SUBTLE, rounded=True, radius=0.12)
        add_textbox(s, rx + 0.36, cy + 0.33, rw - 0.72, 0.36, cmd, size=12.5, color=EMERALD, bold=True, font=FONT_MONO, valign=MSO_ANCHOR.MIDDLE)
        cy += 0.88

    add_notes(s, "[Phụ lục Q&A 2/2] Biên bản hậu kiểm xuất từ hệ thống và 5 lệnh CLI dự phòng khi Hội đồng hỏi sâu.")


def build_deck():
    prs = Presentation()
    prs.slide_width = Inches(SLIDE_W)
    prs.slide_height = Inches(SLIDE_H)

    slide_01_cover(prs)
    slide_02_requirements(prs)
    slide_03_architecture(prs)
    slide_04_protocol_and_flow(prs)
    slide_05_course_map(prs)
    slide_06_iot_and_product(prs)
    slide_07_security_rbac_audit(prs)
    slide_08_advantages(prs)
    slide_09_results_and_limits(prs)
    slide_10_demo_and_closing(prs)
    slide_11_qa_ha_multicast(prs)
    slide_12_qa_report_and_cli(prs)

    OUTPUT_PPTX.parent.mkdir(parents=True, exist_ok=True)
    prs.save(str(OUTPUT_PPTX))
    print(f"Generated {OUTPUT_PPTX} ({len(prs.slides)} slides)")


if __name__ == "__main__":
    build_deck()
