#!/usr/bin/env python3
"""
Generate a dark command-center 16:9 widescreen defense deck: docs/report/SLIDES.pptx.

18 slides synchronized with docs/report/SLIDES.md and verified metrics (730/730 PASS):
- 10 core slides explicitly labeled with the professor's 4 mandatory questions + 70%/30% scorecard
  (Slides 1, 3, 4, 5, 6, 7, 13, 14, 15, 16)
- 6 Q&A Appendix slides (Slides 2, 8, 9, 10, 11, 12)
- Slide 17 Conclusion
- Slide 18 Backup Demo Cheat Sheet (5+ devices + ESP32-S3 + HA + Audit Tamper Sandbox)

Design guarantees:
- 16:9 widescreen (13.333" x 7.5")
- Dark command-center palette (#0B1220 canvas, #111C30 elevated cards, high-contrast typography)
- Arial + Courier New (100% Vietnamese Unicode fidelity across macOS LibreOffice & PowerPoint)
- Readable typography (>=14pt body copy, crisp tables, zero text clipping or overlap)
- Embedded real screenshots with exact aspect-ratio preservation via Pillow
"""

from __future__ import annotations

import os
import sys
from pathlib import Path
from typing import List, Optional, Sequence, Tuple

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

# Verified evidence images
IMG_TWIN_V2 = REPO_ROOT / "docs" / "evidence" / "app-v2" / "web-3d-twin-v2.png"
IMG_POST_INCIDENT = REPO_ROOT / "docs" / "evidence" / "app-v2" / "post-incident-report.png"
IMG_HA_PROMOTED = REPO_ROOT / "docs" / "evidence" / "playbook" / "mac-step10-twin-ha-promoted.png"
IMG_ADMIN_AUDIT = REPO_ROOT / "docs" / "evidence" / "playbook" / "mac-14-tab7-admin-audit.png"
IMG_ESP32_SIM = REPO_ROOT / "docs" / "evidence" / "playbook" / "esp32-04-critical.png"
IMG_ROLLCALL_WIN = REPO_ROOT / "docs" / "evidence" / "playbook" / "win-09-operator-rollcall-after-ack.png"

# Canvas geometry
SLIDE_W = 13.333
SLIDE_H = 7.500
MX = 0.55
UW = SLIDE_W - 2 * MX  # 12.233"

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

CYAN = RGBColor(0x38, 0xBDF // 16 if False else 0xBD, 0xF8)  # #38BDF8
TEAL = RGBColor(0x2D, 0xD4, 0xBF)
EMERALD = RGBColor(0x34, 0xD3, 0x99)
AMBER = RGBColor(0xFB, 0xBF, 0x24)
ORANGE = RGBColor(0xFB, 0x92, 0x3C)
RED = RGBColor(0xF8, 0x71, 0x71)
PURPLE = RGBColor(0xA7, 0x8B, 0xFA)
BLUE_STEEL = RGBColor(0x17, 0x30, 0x54)

PILL_BLUE_BG = RGBColor(0x0E, 0x3A, 0x5C)
PILL_ORANGE_BG = RGBColor(0x7C, 0x2D, 0x12)
PILL_EMERALD_BG = RGBColor(0x06, 0x4E, 0x3B)
PILL_PURPLE_BG = RGBColor(0x3B, 0x1D, 0x6A)
PILL_RED_BG = RGBColor(0x7F, 0x1D, 0x1D)
PILL_TEAL_BG = RGBColor(0x13, 0x4E, 0x4A)

TBL_HDR_BG = RGBColor(0x16, 0x32, 0x56)
TBL_ROW_A = RGBColor(0x0F, 0x1B, 0x30)
TBL_ROW_B = RGBColor(0x14, 0x23, 0x3C)
TBL_HI_A = RGBColor(0x0C, 0x2D, 0x3A)
TBL_HI_B = RGBColor(0x10, 0x36, 0x45)

FONT_SANS = "Arial"
FONT_MONO = "Courier New"


# ---------------------------------------------------------------------------
# Low-level Drawing Primitives
# ---------------------------------------------------------------------------

def set_slide_bg(slide, color: RGBColor):
    bg = slide.background
    fill = bg.fill
    fill.solid()
    fill.fore_color.rgb = color


def add_notes(slide, text: str):
    notes_slide = slide.notes_slide
    tf = notes_slide.notes_text_frame
    tf.text = text


def add_rect(
    slide, x: float, y: float, w: float, h: float,
    fill: Optional[RGBColor] = None,
    border: Optional[RGBColor] = None,
    border_pt: float = 1.0,
    rounded: bool = False,
    radius: float = 0.06,
):
    shape_type = MSO_SHAPE.ROUNDED_RECTANGLE if rounded else MSO_SHAPE.RECTANGLE
    sh = slide.shapes.add_shape(shape_type, Inches(x), Inches(y), Inches(w), Inches(h))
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
    text: str = "",
    size: float = 14.0,
    color: RGBColor = TEXT_BODY,
    bold: bool = False,
    italic: bool = False,
    align: PP_ALIGN = PP_ALIGN.LEFT,
    valign: MSO_ANCHOR = MSO_ANCHOR.TOP,
    font: str = FONT_SANS,
    line_spacing: float = 1.15,
    margins: Tuple[float, float, float, float] = (0.04, 0.04, 0.02, 0.02),
):
    tb = slide.shapes.add_textbox(Inches(x), Inches(y), Inches(w), Inches(h))
    tf = tb.text_frame
    tf.word_wrap = True
    tf.vertical_anchor = valign
    tf.margin_left = Inches(margins[0])
    tf.margin_right = Inches(margins[1])
    tf.margin_top = Inches(margins[2])
    tf.margin_bottom = Inches(margins[3])
    if text:
        for li, line in enumerate(text.split("\n")):
            p = tf.paragraphs[0] if li == 0 else tf.add_paragraph()
            p.alignment = align
            p.line_spacing = line_spacing
            r = p.add_run()
            r.text = line
            r.font.name = font
            r.font.size = Pt(size)
            r.font.bold = bold
            r.font.italic = italic
            r.font.color.rgb = color
    return tb


def add_rich_bullets(
    slide, x: float, y: float, w: float, h: float,
    items: Sequence[Tuple[str, str]],
    size: float = 14.0,
    lead_color: RGBColor = CYAN,
    body_color: RGBColor = TEXT_BODY,
    bullet: str = "▸ ",
    bullet_color: Optional[RGBColor] = None,
    space_after: float = 6.0,
    line_spacing: float = 1.16,
    font: str = FONT_SANS,
):
    """Add clean rich bullets where each item is (bold_lead, body_text)."""
    tb = slide.shapes.add_textbox(Inches(x), Inches(y), Inches(w), Inches(h))
    tf = tb.text_frame
    tf.word_wrap = True
    tf.vertical_anchor = MSO_ANCHOR.TOP
    tf.margin_left = Inches(0.04)
    tf.margin_right = Inches(0.04)
    tf.margin_top = Inches(0.02)
    tf.margin_bottom = Inches(0.02)
    b_col = bullet_color or lead_color
    for idx, (lead, body) in enumerate(items):
        p = tf.paragraphs[0] if idx == 0 else tf.add_paragraph()
        p.space_after = Pt(space_after)
        p.line_spacing = line_spacing
        if bullet:
            rb = p.add_run()
            rb.text = bullet
            rb.font.name = font
            rb.font.size = Pt(size)
            rb.font.bold = True
            rb.font.color.rgb = b_col
        if lead:
            rl = p.add_run()
            rl.text = lead
            rl.font.name = font
            rl.font.size = Pt(size)
            rl.font.bold = True
            rl.font.color.rgb = lead_color
        if body:
            rt = p.add_run()
            rt.text = body
            rt.font.name = font
            rt.font.size = Pt(size)
            rt.font.bold = False
            rt.font.color.rgb = body_color
    return tb


def add_pill(
    slide, x: float, y: float, w: float, h: float,
    text: str,
    bg: RGBColor,
    fg: RGBColor,
    border: Optional[RGBColor] = None,
    size: float = 12.0,
    bold: bool = True,
):
    sh = add_rect(slide, x, y, w, h, fill=bg, border=border or fg, border_pt=1.0, rounded=True, radius=0.45)
    tf = sh.text_frame
    tf.word_wrap = False
    tf.vertical_anchor = MSO_ANCHOR.MIDDLE
    tf.margin_left = Inches(0.08)
    tf.margin_right = Inches(0.08)
    tf.margin_top = Inches(0.02)
    tf.margin_bottom = Inches(0.02)
    p = tf.paragraphs[0]
    p.alignment = PP_ALIGN.CENTER
    r = p.add_run()
    r.text = text
    r.font.name = FONT_SANS
    r.font.size = Pt(size)
    r.font.bold = bold
    r.font.color.rgb = fg
    return sh


def add_card(
    slide, x: float, y: float, w: float, h: float,
    accent: Optional[RGBColor] = None,
    fill: RGBColor = CARD_BG,
    border: RGBColor = BORDER_SUBTLE,
    top_bar: bool = False,
):
    """Elevated command-center card with optional left or top colored accent strip."""
    add_rect(slide, x, y, w, h, fill=fill, border=border, border_pt=1.0, rounded=True, radius=0.04)
    if accent is not None:
        if top_bar:
            add_rect(slide, x + 0.06, y + 0.02, w - 0.12, 0.055, fill=accent)
        else:
            add_rect(slide, x + 0.02, y + 0.10, 0.065, h - 0.20, fill=accent)


def add_framed_image(
    slide, img_path: Path, x: float, y: float, w: float, h: float,
    caption: str = "",
    border: RGBColor = CYAN,
    caption_color: RGBColor = TEXT_SEC,
    caption_size: float = 12.0,
):
    """Place an image inside a dark bezel card preserving exact aspect ratio."""
    add_rect(slide, x, y, w, h, fill=CARD_DARK, border=border, border_pt=1.25, rounded=True, radius=0.03)
    cap_h = (0.52 if len(caption) > 52 else 0.38) if caption else 0.08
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
    else:
        add_textbox(slide, x + 0.1, y + h / 2 - 0.2, w - 0.2, 0.4, f"[Missing: {img_path.name}]",
                    size=12, color=RED, align=PP_ALIGN.CENTER)

    if caption:
        add_textbox(
            slide, x + 0.10, y + h - cap_h + 0.02, w - 0.20, cap_h - 0.04,
            caption, size=caption_size, color=caption_color, italic=False,
            align=PP_ALIGN.CENTER, valign=MSO_ANCHOR.MIDDLE, line_spacing=1.08,
            margins=(0.02, 0.02, 0.0, 0.0),
        )


def set_cell_border(cell, color_hex: str = "233554", sz: str = "6350"):
    tcPr = cell._tc.get_or_add_tcPr()
    for tag in ("lnL", "lnR", "lnT", "lnB"):
        for old in tcPr.findall(qn(f"a:{tag}")):
            tcPr.remove(old)
        ln = OxmlElement(f"a:{tag}")
        ln.set("w", sz)
        ln.set("cap", "flat")
        ln.set("cmpd", "sng")
        ln.set("algn", "ctr")
        solidFill = OxmlElement("a:solidFill")
        srgbClr = OxmlElement("a:srgbClr")
        srgbClr.set("val", color_hex)
        solidFill.append(srgbClr)
        ln.append(solidFill)
        tcPr.append(ln)


def add_styled_table(
    slide, x: float, y: float, w: float, h: float,
    headers: Sequence[str],
    rows: Sequence[Sequence[str]],
    col_widths: Sequence[float],
    hdr_size: float = 13.5,
    body_size: float = 13.0,
    highlight_col: Optional[int] = None,
    bold_col0: bool = True,
):
    nrows = len(rows) + 1
    ncols = len(headers)
    tbl_shape = slide.shapes.add_table(nrows, ncols, Inches(x), Inches(y), Inches(w), Inches(h))
    tbl = tbl_shape.table

    for ci, cw in enumerate(col_widths):
        tbl.columns[ci].width = Inches(cw)

    # Header row
    for ci, htxt in enumerate(headers):
        cell = tbl.cell(0, ci)
        cell.fill.solid()
        cell.fill.fore_color.rgb = PILL_EMERALD_BG if ci == highlight_col else TBL_HDR_BG
        cell.vertical_anchor = MSO_ANCHOR.MIDDLE
        cell.margin_left = Inches(0.10)
        cell.margin_right = Inches(0.08)
        cell.margin_top = Inches(0.05)
        cell.margin_bottom = Inches(0.05)
        set_cell_border(cell, "2B446B", "9525")
        p = cell.text_frame.paragraphs[0]
        p.alignment = PP_ALIGN.LEFT
        r = p.add_run()
        r.text = htxt
        r.font.name = FONT_SANS
        r.font.size = Pt(hdr_size)
        r.font.bold = True
        r.font.color.rgb = EMERALD if ci == highlight_col else TEXT_PRI

    # Body rows
    for ri, rdata in enumerate(rows, start=1):
        for ci, val in enumerate(rdata):
            cell = tbl.cell(ri, ci)
            cell.fill.solid()
            if ci == highlight_col:
                cell.fill.fore_color.rgb = TBL_HI_A if ri % 2 == 1 else TBL_HI_B
            else:
                cell.fill.fore_color.rgb = TBL_ROW_A if ri % 2 == 1 else TBL_ROW_B
            cell.vertical_anchor = MSO_ANCHOR.MIDDLE
            cell.margin_left = Inches(0.10)
            cell.margin_right = Inches(0.08)
            cell.margin_top = Inches(0.04)
            cell.margin_bottom = Inches(0.04)
            set_cell_border(cell, "1E314F", "6350")
            p = cell.text_frame.paragraphs[0]
            p.alignment = PP_ALIGN.LEFT
            p.line_spacing = 1.10
            r = p.add_run()
            r.text = val
            r.font.name = FONT_SANS
            r.font.size = Pt(body_size)
            r.font.bold = (ci == 0 and bold_col0) or (ci == highlight_col and ri == 0)
            if ci == 0 and bold_col0:
                r.font.color.rgb = CYAN
            elif ci == highlight_col:
                r.font.color.rgb = TEXT_PRI
            else:
                r.font.color.rgb = TEXT_BODY
    return tbl_shape


def add_chrome(
    slide,
    slide_num: int,
    total_slides: int,
    title: str,
    subtitle: str,
    pill_text: str,
    pill_bg: RGBColor,
    pill_fg: RGBColor,
    accent: RGBColor,
    footer_left: str,
):
    """Standard command-center header, accent line, category pill, and footer."""
    set_slide_bg(slide, BG_DEEP)
    # Top glowing strip
    add_rect(slide, 0, 0, SLIDE_W, 0.055, fill=accent)
    # Title (auto-scale cleanly so every title stays on 1 crisp line)
    t_sz = 24.0 if len(title) <= 46 else (21.5 if len(title) <= 55 else 19.5)
    add_textbox(
        slide, MX, 0.16, 9.20, 0.54, title,
        size=t_sz, color=TEXT_PRI, bold=True, valign=MSO_ANCHOR.MIDDLE,
        margins=(0.0, 0.04, 0.0, 0.0),
    )
    # Category pill
    add_pill(slide, SLIDE_W - MX - 2.95, 0.22, 2.95, 0.44, pill_text, bg=pill_bg, fg=pill_fg, size=12.0)
    # Subtitle
    add_textbox(
        slide, MX, 0.74, UW, 0.36, subtitle,
        size=13.8, color=TEXT_MUTED, valign=MSO_ANCHOR.MIDDLE,
        margins=(0.0, 0.0, 0.0, 0.0),
    )
    # Header divider
    add_rect(slide, MX, 1.15, UW, 0.015, fill=DIVIDER_COL)
    # Footer divider
    add_rect(slide, MX, 6.95, UW, 0.015, fill=DIVIDER_COL)
    # Footer left
    add_textbox(
        slide, MX, 7.01, 10.60, 0.34, footer_left,
        size=11.0, color=TEXT_FOOT, valign=MSO_ANCHOR.MIDDLE,
        margins=(0.0, 0.0, 0.0, 0.0),
    )
    # Slide counter
    add_textbox(
        slide, SLIDE_W - MX - 1.10, 7.01, 1.10, 0.34, f"{slide_num:02d} / {total_slides:02d}",
        size=11.5, color=accent, bold=True, align=PP_ALIGN.RIGHT, valign=MSO_ANCHOR.MIDDLE,
        margins=(0.0, 0.0, 0.0, 0.0),
    )


# ---------------------------------------------------------------------------
# Slide Builders (1 .. 18)
# ---------------------------------------------------------------------------

def build_slide_01(prs: Presentation, total: int):
    slide = prs.slides.add_slide(prs.slide_layouts[6])
    set_slide_bg(slide, BG_HERO)
    add_rect(slide, 0, 0, SLIDE_W, 0.07, fill=CYAN)
    # Subtle side accent rail
    add_rect(slide, 0, 0.07, 0.08, SLIDE_H - 0.07, fill=BLUE_STEEL)

    # Eyebrow
    add_textbox(
        slide, 0.65, 0.42, 7.10, 0.36,
        "CMP180 · LẬP TRÌNH MẠNG MÁY TÍNH · HUTECH · TIER-2 (2A + HYBRID)",
        size=13.5, color=CYAN, bold=True, margins=(0, 0, 0, 0),
    )
    # Main Title
    add_textbox(
        slide, 0.65, 0.84, 7.10, 0.90,
        "AEGIS — Emergency\nBroadcast System",
        size=30.0, color=TEXT_PRI, bold=True, line_spacing=1.08, margins=(0, 0, 0, 0),
    )
    # Subtitle
    add_textbox(
        slide, 0.65, 1.92, 7.05, 0.66,
        "Hệ thống Thông báo Khẩn cấp & Điều hành An toàn Tòa nhà\n(100% LAN Offline · Đa nền tảng · IoT ESP32-S3)",
        size=15.5, color=TEXT_SEC, line_spacing=1.20, margins=(0, 0, 0, 0),
    )

    # 3 KPI Metric Pills
    add_pill(slide, 0.65, 2.74, 2.15, 0.46, "730 / 730 PASS", PILL_EMERALD_BG, EMERALD, size=12.8)
    add_pill(slide, 2.90, 2.74, 2.22, 0.46, "9/9 CMP180 · 40 MSG", PILL_BLUE_BG, CYAN, size=12.0)
    add_pill(slide, 5.22, 2.74, 2.48, 0.46, "5 ĐẦU CUỐI · ESP32", PILL_PURPLE_BG, PURPLE, size=12.0)

    # Simulation badge
    add_pill(
        slide, 0.65, 3.34, 7.05, 0.42,
        "⚠ SIMULATION / TRAINING ONLY — không thay thế hệ thống báo cháy chứng nhận",
        PILL_RED_BG, RGBColor(0xFE, 0xCA, 0xCA), border=RED, size=12.0, bold=True,
    )

    # Team Roster Card
    add_card(slide, 0.65, 3.92, 7.05, 2.82, accent=CYAN, fill=CARD_BG)
    add_textbox(
        slide, 0.88, 4.04, 6.68, 0.32,
        "NHÓM AEGIS-EBS · SE 2023–2027 · GVHD: ThS. Nguyễn Văn Cẩn",
        size=13.2, color=AMBER, bold=True, margins=(0, 0, 0, 0),
    )
    add_rich_bullets(
        slide, 0.88, 4.44, 6.68, 2.22,
        [
            ("TV1 · Nguyễn Ngọc Tình ", "(2380614851) — Kiến trúc 2A+Hybrid, EBSP & 3D Twin"),
            ("TV2 · Bùi Thanh Long Ẩn ", "(2380600103) — Vận hành SOP, Facility & Bảo mật"),
            ("TV3 · Nguyễn Hoàng Tùng ", "(2380602485) — ESP32-S3 KY-026/MQ-2 & Client"),
            ("TV4 · Võ Thành Đông ", "(2380600518) — Ưu điểm, Đánh giá 70/30, HA & Lab"),
        ],
        size=13.4, lead_color=TEXT_PRI, body_color=TEXT_SEC, bullet="• ", bullet_color=CYAN, space_after=5.5, line_spacing=1.15,
    )

    # Right Hero Visual: Live 3D Twin v2 Screenshot + Defense Agenda Card
    add_framed_image(
        slide, IMG_TWIN_V2, 7.95, 0.45, 4.82, 3.32,
        caption="3D Twin v2 LIVE · KY-026 SOS · NET_OUTAGE · CRITICAL F05",
        border=CYAN, caption_color=CYAN, caption_size=11.0,
    )

    add_card(slide, 7.95, 3.92, 4.82, 2.82, accent=EMERALD, fill=CARD_BG)
    add_textbox(
        slide, 8.20, 4.04, 4.40, 0.34,
        "LỊCH TRÌNH CHUẨN 13,0 PHÚT (12–15P)",
        size=13.2, color=EMERALD, bold=True, margins=(0, 0, 0, 0),
    )
    add_rich_bullets(
        slide, 8.20, 4.44, 4.42, 2.18,
        [
            ("10 Slide trọng tâm (5,5p): ", "4 trụ cột GV · thang 70% LTM / 30% Thực tế."),
            ("Demo sống 4 cảnh (7,0p): ", "5+ thiết bị: Mac + Win + Mobile + ESP32 (KY-026/MQ-2)."),
            ("Kết luận (0,5p) & Q&A: ", "Slide 17 + 7 Phụ lục (2, 8–12, 18) + HA kill -9."),
        ],
        size=13.2, lead_color=TEXT_PRI, body_color=TEXT_SEC, bullet="▸ ", bullet_color=EMERALD, space_after=6.5, line_spacing=1.18,
    )

    # Bottom footer
    add_rect(slide, 0.65, 6.95, 12.12, 0.015, fill=DIVIDER_COL)
    add_textbox(
        slide, 0.65, 7.01, 10.60, 0.34,
        "TV1 · Slide trọng tâm 1/10 (00:00–00:20)  |  Năm học 2025–2026  |  7 Phụ lục Q&A: Slide 2, 8–12, 18",
        size=11.0, color=TEXT_FOOT, valign=MSO_ANCHOR.MIDDLE, margins=(0, 0, 0, 0),
    )
    add_textbox(
        slide, SLIDE_W - 0.55 - 1.10, 7.01, 1.10, 0.34, f"01 / {total:02d}",
        size=11.5, color=CYAN, bold=True, align=PP_ALIGN.RIGHT, valign=MSO_ANCHOR.MIDDLE, margins=(0, 0, 0, 0),
    )
    add_notes(slide, "TV1 (20s): Mở bằng tình huống cháy/sự cố tầng 5, nhấn mạnh SIMULATION/TRAINING, 730/730 test PASS và 4 câu hỏi trọng tâm của giảng viên.")


def build_slide_02(prs: Presentation, total: int):
    slide = prs.slides.add_slide(prs.slide_layouts[6])
    add_chrome(
        slide, 2, total,
        "Bài toán thực tế: gửi tin thôi là chưa đủ",
        "Từ sự cố vận hành hằng ngày (cúp điện, rớt mạng, rò nước) đến sơ tán khẩn cấp — phải đúng phòng, biết ai chưa an toàn và không sập.",
        "PHỤ LỤC / Q&A", PILL_PURPLE_BG, PURPLE, PURPLE,
        "TV1 · [Phụ lục / Q&A] — Động lực & phân tích 4 lỗ hổng thực tế trong tòa nhà văn phòng",
    )

    cards = [
        ("01", "Đúng người, đúng khu vực (40 zone)", CYAN,
         "Chọn đích chính xác theo tòa nhà, tầng hoặc từng phòng trong 10 tầng × 4 zone; đóng băng target snapshot ngay lúc phát.\n\nVí dụ: Sự cố tầng 5 kích hoạt toàn tầng 5 nhưng máy tầng 7 giữ im lặng tuyệt đối — tránh hoảng loạn dây chuyền."),
        ("02", "Biết đích danh ai chưa ACK (2 tầng)", EMERALD,
         "Tách biệt hoàn toàn máy đã lưu bền vững vào SQLite/LittleFS (ACK_RECEIVED) với con người đã bấm xác nhận an toàn (ACK_USER).\n\nLive Safety Roll-Call chỉ đích danh từng phòng chưa xác nhận và xuất Biên bản Hậu kiểm HTML/CSV có con dấu SHA-256."),
        ("03", "100% LAN Offline & Sẵn sàng cao HA", AMBER,
         "Khi mất Internet do sự cố điện/mạng, cloud push bị tê liệt; AEGIS-EBS vẫn chạy độc lập trong LAN cho Mac, Windows, Android và ESP32-S3.\n\nMất gói tự retry 3s/6s/12s; Primary chết (kill -9) được Standby tiếp quản trong 1,99 s (ESP32 3,63 s), 0 mất tin."),
        ("04", "Phân quyền chặt, chống báo giả & hậu kiểm", RED,
         "Internal Root CA + mTLS, RBAC theo tầng đọc DB mỗi lệnh, OWASP Argon2id 19 MiB và cắt socket trong 3,5 ms khi khóa tài khoản.\n\nCảm biến KY-026/MQ-2 chỉ báo động cục bộ (Local Pre-Alarm) + gửi SOS để Operator xác minh 1 chạm — chống báo giả toàn tòa."),
    ]
    cw, ch = 5.96, 2.60
    gx, gy = 0.31, 0.24
    for idx, (num, heading, col, body) in enumerate(cards):
        col_i = idx % 2
        row_i = idx // 2
        cx = MX + col_i * (cw + gx)
        cy = 1.34 + row_i * (ch + gy)
        add_card(slide, cx, cy, cw, ch, accent=col, fill=CARD_BG)
        add_pill(slide, cx + 0.24, cy + 0.22, 0.62, 0.40, num, bg=CARD_DARK, fg=col, border=col, size=14.0)
        add_textbox(slide, cx + 0.98, cy + 0.20, cw - 1.18, 0.44, heading,
                    size=16.0, color=TEXT_PRI, bold=True, valign=MSO_ANCHOR.MIDDLE)
        add_textbox(slide, cx + 0.24, cy + 0.74, cw - 0.44, ch - 0.88, body,
                    size=14.0, color=TEXT_BODY, line_spacing=1.22)
    add_notes(slide, "Phụ lục Q&A (TV1): Dùng khi hội đồng hỏi động lực thực tiễn và khác biệt so với ứng dụng chat/loa truyền thống.")


def build_slide_03(prs: Presentation, total: int):
    slide = prs.slides.add_slide(prs.slide_layouts[6])
    add_chrome(
        slide, 3, total,
        "Mô hình Tier-2 (2A + Hybrid): 4 mặt phẳng & Đa nền tảng",
        "Edge zero-Docker mặc định (SQLite WAL + Active-Standby HA :9448) · Tùy chọn Enterprise Hybrid PostgreSQL 18.3 + 5 loại đầu cuối.",
        "CÂU HỎI 1 · MÔ HÌNH", PILL_ORANGE_BG, ORANGE, ORANGE,
        "TV1 · Slide trọng tâm 2/10 (00:20–01:00)  |  Trả lời Câu hỏi 1: Mô hình kiến trúc của dự án",
    )

    # 3 Main Columns + Bottom Plane 4 Strip
    y0 = 1.32
    h_top = 4.30

    # Plane 1: Command Plane (Left)
    p1_x, p1_w = MX, 3.55
    add_card(slide, p1_x, y0, p1_w, h_top, accent=CYAN, fill=CARD_DARK, top_bar=True)
    add_textbox(slide, p1_x + 0.14, y0 + 0.14, p1_w - 0.28, 0.34,
                "1. COMMAND PLANE (ĐIỀU HÀNH)", size=13.5, color=CYAN, bold=True)

    c1_items = [
        ("Flutter AEGIS-EBS.app (Mac/Win)", "Console · Pre-Flight 6 đèn xanh\nBiên bản HTML/CSV · TLS 1.3", PILL_BLUE_BG, CYAN),
        ("Web 3D Digital Twin v2 (:5173)", "7 tab · Eco GPU · Night Sky · Click 3D\nSOS KY-026 + Facility · 68/68 PASS", CARD_BG, TEXT_PRI),
        ("Java WebBridgeServer (:9445)", "100% Java (0 Python) · RAM Bearer 8h\nPost-Incident + Admin Search", CARD_BG, TEXT_PRI),
        ("JavaFX OperatorApp (Desktop)", "TLS/mTLS :9443 · SOP · Roll-Call · Admin", CARD_BG, TEXT_SEC),
    ]
    cy = y0 + 0.54
    for title_c, desc_c, bg_c, col_c in c1_items:
        bh = 0.86 if "OperatorApp" not in title_c else 0.72
        add_rect(slide, p1_x + 0.14, cy, p1_w - 0.28, bh, fill=bg_c, border=BORDER_SUBTLE, rounded=True, radius=0.06)
        add_textbox(slide, p1_x + 0.22, cy + 0.05, p1_w - 0.44, 0.28, title_c, size=12.4, color=col_c, bold=True, margins=(0, 0, 0, 0))
        add_textbox(slide, p1_x + 0.22, cy + 0.34, p1_w - 0.44, bh - 0.36, desc_c, size=11.2, color=TEXT_SEC, line_spacing=1.14, margins=(0, 0, 0, 0))
        cy += bh + 0.10

    # Arrows Plane 1 -> Plane 3
    for ay, lbl in [(2.15, "TLS/mTLS"), (3.15, "ws/wss :9444"), (4.15, "Loopback")]:
        add_textbox(slide, p1_x + p1_w + 0.02, ay - 0.24, 0.88, 0.22, lbl, size=9.8, color=CYAN, bold=True, align=PP_ALIGN.CENTER, margins=(0, 0, 0, 0))
        add_textbox(slide, p1_x + p1_w + 0.02, ay - 0.02, 0.88, 0.26, "━━━▶", size=13.0, color=CYAN, bold=True, align=PP_ALIGN.CENTER, margins=(0, 0, 0, 0))

    # Plane 3: Core, HA & Hybrid Persistence (Center)
    p3_x, p3_w = p1_x + p1_w + 0.92, 3.65
    add_card(slide, p3_x, y0, p3_w, h_top, accent=ORANGE, fill=CARD_ALT, top_bar=True)
    add_textbox(slide, p3_x + 0.14, y0 + 0.14, p3_w - 0.28, 0.32,
                "3. CORE, HA & HYBRID DB", size=13.5, color=ORANGE, bold=True)
    add_textbox(slide, p3_x + 0.14, y0 + 0.48, p3_w - 0.28, 0.28,
                "AegisServer (Java 24 · Root CA)", size=13.2, color=TEXT_PRI, bold=True)
    add_rich_bullets(
        slide, p3_x + 0.16, y0 + 0.82, p3_w - 0.30, 2.34,
        [
            ("Sharded Fanout: ", "4 worker theo deviceId, Virtual Threads."),
            ("Active-Standby HA (:9448): ", "VACUUM INTO + haEpoch + PG lock."),
            ("Bảo mật & Hậu kiểm: ", "Argon2id 19 MiB, RBAC DB, SHA-256 Chain, CAP XML-DSig."),
            ("EBSP/2.0 (40 msg): ", "Alert, SOS, Facility Report, Post-Incident Builder."),
        ],
        size=12.0, lead_color=AMBER, body_color=TEXT_BODY, bullet="• ", bullet_color=ORANGE, space_after=4.5, line_spacing=1.14,
    )
    # Hybrid DB Sub-box
    add_rect(slide, p3_x + 0.14, y0 + 3.24, p3_w - 0.28, 0.94, fill=PILL_EMERALD_BG, border=EMERALD, border_pt=1.2, rounded=True, radius=0.06)
    add_textbox(slide, p3_x + 0.20, y0 + 3.30, p3_w - 0.40, 0.26,
                "HYBRID 26 BẢNG (SQLite WAL | PG 18.3)", size=11.4, color=EMERALD, bold=True, align=PP_ALIGN.CENTER, margins=(0, 0, 0, 0))
    add_textbox(slide, p3_x + 0.20, y0 + 3.58, p3_w - 0.40, 0.54,
                "Edge: SQLite WAL (zero-Docker)\nEnterprise: PG 18.3 + HikariCP (7/7 IT)", size=11.0, color=TEXT_PRI, align=PP_ALIGN.CENTER, line_spacing=1.14, margins=(0, 0, 0, 0))

    # Arrows Plane 3 -> Plane 2
    for ay, lbl in [(2.15, "EBSP/TLS"), (3.55, "ACK / SOS")]:
        add_textbox(slide, p3_x + p3_w + 0.02, ay - 0.24, 0.88, 0.22, lbl, size=9.8, color=TEAL, bold=True, align=PP_ALIGN.CENTER, margins=(0, 0, 0, 0))
        add_textbox(slide, p3_x + p3_w + 0.02, ay - 0.02, 0.88, 0.26, "◀━━━▶", size=13.0, color=TEAL, bold=True, align=PP_ALIGN.CENTER, margins=(0, 0, 0, 0))

    # Plane 2: Delivery Plane (Right)
    p2_x, p2_w = p3_x + p3_w + 0.92, 3.19
    add_card(slide, p2_x, y0, p2_w, h_top, accent=TEAL, fill=CARD_DARK, top_bar=True)
    add_textbox(slide, p2_x + 0.14, y0 + 0.14, p2_w - 0.28, 0.34,
                "2. DELIVERY PLANE (ĐẦU CUỐI)", size=13.0, color=TEAL, bold=True)

    c2_items = [
        ("Flutter Native (Win/APK/Mac)", "dart:io TLS 1.3 · Mute 30s · Facility\n19/19 PASS · CI .zip + .apk", PILL_TEAL_BG, TEAL),
        ("ESP32-S3 Zone Beacon (IoT)", "KY-026 lửa + MQ-2 khí (Pre-Alarm)\nLittleFS · Pin CA · HA 3,63s · 8/8", CARD_BG, TEXT_PRI),
        ("JavaFX ClientApp (Desktop)", "HTTPS SAN · AWT-free · SOS · HA", CARD_BG, TEXT_PRI),
        ("JavaFleetManager & Simulator", "500/500 ACK (0 retry) · Chaos C01–16", CARD_BG, TEXT_SEC),
    ]
    cy = y0 + 0.54
    for title_c, desc_c, bg_c, col_c in c2_items:
        bh = 0.90 if "Flutter" in title_c or "ESP32" in title_c else 0.72
        add_rect(slide, p2_x + 0.14, cy, p2_w - 0.28, bh, fill=bg_c, border=BORDER_SUBTLE, rounded=True, radius=0.06)
        add_textbox(slide, p2_x + 0.20, cy + 0.05, p2_w - 0.40, 0.28, title_c, size=12.0, color=col_c, bold=True, margins=(0, 0, 0, 0))
        add_textbox(slide, p2_x + 0.20, cy + 0.34, p2_w - 0.40, bh - 0.36, desc_c, size=11.0, color=TEXT_SEC, line_spacing=1.14, margins=(0, 0, 0, 0))
        cy += bh + 0.10

    # Plane 4: Discovery & Observability Plane (Bottom Full Strip)
    y4 = 5.76
    add_card(slide, MX, y4, UW, 1.06, accent=PURPLE, fill=CARD_BG)
    add_textbox(slide, MX + 0.22, y4 + 0.08, UW - 0.44, 0.30,
                "4. DISCOVERY, MULTICAST & OBSERVABILITY (9 DỊCH VỤ MẠNG)",
                size=13.0, color=PURPLE, bold=True, margins=(0, 0, 0, 0))
    ports = [
        ("UDP :9999", "Discovery + nonce"),
        ("Mcast :9998", "239.10.10.10 Ed25519"),
        ("WS/WSS :9444", "3D Twin Feed"),
        ("TLS RMI :9446", "Bài 9 · JEP 290"),
        ("HTTP :9447", "CAP XML-DSig /metrics"),
        ("Archive :9449", "Bài 6 · TLS JEP 290"),
    ]
    pw = (UW - 0.44 - 5 * 0.12) / 6.0
    for idx_p, (p_lbl, p_sub) in enumerate(ports):
        px = MX + 0.22 + idx_p * (pw + 0.12)
        add_rect(slide, px, y4 + 0.42, pw, 0.54, fill=CARD_DARK, border=BORDER_SUBTLE, rounded=True, radius=0.08)
        add_textbox(slide, px + 0.04, y4 + 0.44, pw - 0.08, 0.24, p_lbl, size=11.5, color=CYAN, bold=True, align=PP_ALIGN.CENTER, margins=(0, 0, 0, 0))
        add_textbox(slide, px + 0.04, y4 + 0.68, pw - 0.08, 0.24, p_sub, size=10.2, color=TEXT_SEC, align=PP_ALIGN.CENTER, margins=(0, 0, 0, 0))

    add_notes(slide, "TV1 (40s) — Câu hỏi 1: Trình bày 4 mặt phẳng, Edge zero-Docker + Hybrid PG 18.3 26 bảng, 5 loại thiết bị đầu cuối (Flutter macOS/Win/Android, Web 3D, JavaFX, ESP32-S3) và 9 dịch vụ mạng.")


def build_slide_04(prs: Presentation, total: int):
    slide = prs.slides.add_slide(prs.slide_layouts[6])
    add_chrome(
        slide, 4, total,
        "Chức năng chính: đáp ứng 6/6 yêu cầu đề tài",
        "Mọi yêu cầu cốt lõi của đề tài CMP180 đều có mã nguồn kiểm chứng tự động (730/730 PASS) và demo sống đa thiết bị.",
        "CÂU HỎI 2 · CHỨC NĂNG", PILL_ORANGE_BG, ORANGE, ORANGE,
        "TV2 · Slide trọng tâm 3/10 (01:00–01:35)  |  Trả lời Câu hỏi 2A: Chức năng chính của hệ thống",
    )

    headers = ["Yêu cầu đề tài (6/6)", "Hiện thực AEGIS-EBS Tier-2 v2 (730/730 PASS)", "Minh chứng đo thật"]
    rows = [
        ("1. Phát nhiều client",
         "Sharded FanoutEngine (4 worker theo deviceId) qua TLS 1.3 :9443 tới 40 phòng (480 thiết bị seed), đóng băng target snapshot.",
         "500/500 ACK (0 retry), publish 32,79 ms, DB p95 829 ms."),
        ("2. Mức độ ưu tiên",
         "4 mức CRITICAL > EMERGENCY > WARNING > INFO; PriorityScheduler chống bỏ đói (burst ≤ 8); Mute còi 30s trên client.",
         "E1: CRITICAL 176,5 ms vượt 10.000 INFO (10,9 s)."),
        ("3. Xác nhận 2 tầng",
         "Tách ACK_RECEIVED (lưu bền) ≠ ACK_USER (người bấm) + Live Safety Roll-Call + xuất Biên bản Hậu kiểm HTML/CSV.",
         "Điểm danh đích danh từng phòng + Biên bản SHA-256 VALID."),
        ("4. Gửi lại & HA",
         "Retry 3s/6s/12s + jitter (4 lần → FAILED), Reconnect SYNC (0,27 s), Active-Standby HA :9448 (haEpoch + PG lock).",
         "HA kill -9: 1,99 s (chuẩn), 2,39 s (mTLS), 3,63 s (ESP32)."),
        ("5. Nhật ký & Hậu kiểm",
         "26 bảng append-only + SHA-256 Audit Chain (004) + CAP 1.2 XML-DSig (RSA-SHA256) + TLS RMI :9446 & Archive :9449.",
         "./run demo tamper-check bắt sửa 1 byte seq=6 (exit 1)."),
        ("6. Phân quyền & Bảo mật",
         "Internal Root CA + mTLS + --reissue-server; 5 vai trò RBAC đọc DB mỗi lệnh; Argon2id 19 MiB; Operator TTL 8h RAM-only.",
         "floor7 → FORBIDDEN; khóa user cắt socket trong 3,5 ms."),
    ]
    add_styled_table(
        slide, MX, 1.34, UW, 5.42,
        headers=headers, rows=rows,
        col_widths=[2.45, 6.28, 3.50],
        hdr_size=14.0, body_size=13.5, highlight_col=2,
    )
    add_notes(slide, "TV2 (35s) — Câu hỏi 2A: Đọc lướt 6/6 yêu cầu cốt lõi gắn thẳng với con số đo thật 730/730, 500/500 ACK, 176,5 ms, HA 1,99 s và tamper-check.")


def build_slide_05(prs: Presentation, total: int):
    slide = prs.slides.add_slide(prs.slide_layouts[6])
    add_chrome(
        slide, 5, total,
        "Chức năng nâng cao & Tính thực tế doanh nghiệp (2 chiều)",
        "App chạy nền đa OS (Mute 30s, --reissue-server), Facility Report 26 bảng, cảm biến KY-026/MQ-2 HITL & Biên bản Hậu kiểm.",
        "CÂU HỎI 2 · THỰC TẾ", PILL_ORANGE_BG, ORANGE, ORANGE,
        "TV2 · Slide trọng tâm 4/10 (01:40–02:35)  |  Trả lời Trụ cột 2B: Chức năng nâng cao & tính thực tế cao",
    )

    left_w = 7.75
    # Top-left Card: Multi-OS Background App + Facility Report
    add_card(slide, MX, 1.32, left_w, 2.66, accent=AMBER, fill=CARD_BG)
    add_textbox(slide, MX + 0.22, 1.42, left_w - 0.40, 0.32,
                "1. APP CHẠY NỀN ĐA OS & 2. FACILITY REPORT 2 CHIỀU (26 BẢNG)",
                size=13.6, color=AMBER, bold=True, margins=(0, 0, 0, 0))
    add_rich_bullets(
        slide, MX + 0.22, 1.78, left_w - 0.36, 2.12,
        [
            ("Chạy nền System Tray (.app/.exe/.apk): ", "INFO/WARNING hiện gọn; CRITICAL bung full đỏ + Mute còi 30s nhưng giữ khóa ACK_USER."),
            ("Đổi mạng Nhà↔Hotspot: ", "Pre-Flight 6 đèn xanh + --reissue-server giữ nguyên Root CA + QR IP & Test 4 bước."),
            ("Facility Report hằng ngày (ADR-0005): ", "Báo mất mạng/điện/nước (báo hộ phòng khác), hàng đợi SQLite offline, đẩy REPORT_UPDATE (OPEN→RESOLVED)."),
            ("9 SOP VI/EN & ALL_CLEAR (ADR-0002): ", "Từ sự cố thường nhật đến sơ tán khẩn cấp & Báo an toàn xanh lá ký CAP XML-DSig."),
        ],
        size=12.8, lead_color=TEXT_PRI, body_color=TEXT_BODY, bullet="● ", bullet_color=AMBER, space_after=3.5, line_spacing=1.13,
    )

    # Bottom-left Card: KY-026/MQ-2 HITL + Post-Incident Report
    add_card(slide, MX, 4.14, left_w, 2.66, accent=EMERALD, fill=CARD_BG)
    add_textbox(slide, MX + 0.22, 4.24, left_w - 0.40, 0.32,
                "3. CẢM BIẾN KY-026/MQ-2 HITL & 4. BIÊN BẢN HẬU KIỂM",
                size=13.6, color=EMERALD, bold=True, margins=(0, 0, 0, 0))
    add_rich_bullets(
        slide, MX + 0.22, 4.60, left_w - 0.36, 2.12,
        [
            ("Local Pre-Alarm (ADR-0006): ", "KY-026 (lửa) & MQ-2 (khí/khói) kêu tại chỗ + gửi SENSOR_FIRE/GAS SOS — không bao giờ tự broadcast."),
            ("1-Click Escalate & Scoped Targeting: ", "Operator xác minh → phát CRITICAL đúng Tầng 5 (Tầng 7 giữ im lặng hoàn toàn)."),
            ("Live Safety Roll-Call & ALL-CLEAR: ", "Điểm danh đích danh phòng chưa ACK_USER; chốt báo an toàn tắt còi mọi máy."),
            ("Biên bản Hậu kiểm (HTML/PDF & CSV): ", "Tổng hợp độ trễ p50/p95/p99, Roll-Call, SOS/Facility & Con dấu SHA-256 VALID."),
        ],
        size=12.8, lead_color=CYAN, body_color=TEXT_BODY, bullet="▸ ", bullet_color=EMERALD, space_after=3.5, line_spacing=1.13,
    )

    # Right Column: Real Post-Incident HTML Report screenshot (portrait!)
    rx = MX + left_w + 0.28
    rw = UW - left_w - 0.28  # 4.20"
    add_framed_image(
        slide, IMG_POST_INCIDENT, rx, 1.32, rw, 5.48,
        caption="Ảnh thật: Biên bản Hậu kiểm HTML/PDF (Roll-Call + KY-026 + NET_OUTAGE + SHA-256 VALID)",
        border=EMERALD, caption_color=EMERALD, caption_size=11.0,
    )
    add_notes(slide, "TV2 (50s) — Câu hỏi 2B: Nhấn mạnh tính ứng dụng thực tế: cả vận hành thường nhật (Facility Report) lẫn ứng phó khẩn cấp HITL chống báo giả + xuất Biên bản Hậu kiểm thật ngay bên phải.")


def build_slide_06(prs: Presentation, total: int):
    slide = prs.slides.add_slide(prs.slide_layouts[6])
    add_chrome(
        slide, 6, total,
        "Giao thức tự thiết kế EBSP/2.0 (40 loại thông điệp)",
        "Length-prefix 4-byte uint32 BE trên TLS 1.3 · Mở rộng tương thích ngược version==2 (thêm 3 loại Facility Report) · 58/58 test protocol PASS.",
        "70% NỀN TẢNG LTM", PILL_BLUE_BG, CYAN, CYAN,
        "TV1 · Slide trọng tâm 5/10 (02:25–03:00)  |  Nền tảng LTM: Wire Framing, Handshake & Schema 40 loại thông điệp",
    )

    # Top: Visual Wire Frame Diagram
    add_card(slide, MX, 1.32, UW, 1.48, accent=CYAN, fill=CARD_BG, top_bar=True)
    add_textbox(slide, MX + 0.20, 1.44, UW - 0.40, 0.30,
                "CẤU TRÚC KHUNG NHỊ PHÂN EBSP/2.0 TRÊN TCP / TLS 1.3",
                size=13.5, color=CYAN, bold=True, margins=(0, 0, 0, 0))
    # Header bytes box
    add_rect(slide, MX + 0.22, 1.82, 3.15, 0.80, fill=PILL_ORANGE_BG, border=ORANGE, border_pt=1.5, rounded=True, radius=0.08)
    add_textbox(slide, MX + 0.26, 1.86, 3.07, 0.36, "4-BYTE LENGTH (uint32 BE)", size=13.5, color=ORANGE, bold=True, align=PP_ALIGN.CENTER, margins=(0, 0, 0, 0))
    add_textbox(slide, MX + 0.26, 2.22, 3.07, 0.34, "Miền chặt 1 .. 65.536 B (chặn oversize)", size=12.0, color=TEXT_PRI, align=PP_ALIGN.CENTER, margins=(0, 0, 0, 0))
    # Payload box
    add_rect(slide, MX + 3.48, 1.82, 5.20, 0.80, fill=PILL_BLUE_BG, border=CYAN, border_pt=1.5, rounded=True, radius=0.08)
    add_textbox(slide, MX + 3.54, 1.86, 5.08, 0.36, "UTF-8 JSON ENVELOPE PAYLOAD (version == 2)", size=13.5, color=CYAN, bold=True, align=PP_ALIGN.CENTER, margins=(0, 0, 0, 0))
    add_textbox(slide, MX + 3.54, 2.22, 5.08, 0.34, "DataInputStream.readFully() · chịu tách từng 1 byte & dính khung", size=12.0, color=TEXT_PRI, align=PP_ALIGN.CENTER, margins=(0, 0, 0, 0))
    # Guard pill
    add_rect(slide, MX + 8.80, 1.82, 3.22, 0.80, fill=PILL_EMERALD_BG, border=EMERALD, border_pt=1.5, rounded=True, radius=0.08)
    add_textbox(slide, MX + 8.86, 1.86, 3.10, 0.36, "ADMIN / REPORT ≤ 50 KiB", size=13.0, color=EMERALD, bold=True, align=PP_ALIGN.CENTER, margins=(0, 0, 0, 0))
    add_textbox(slide, MX + 8.86, 2.22, 3.10, 0.34, "Interop Java ↔ Dart ↔ C++ · 58/58 test", size=11.6, color=TEXT_PRI, align=PP_ALIGN.CENTER, margins=(0, 0, 0, 0))

    # Bottom-Left: JSON Envelope & Anti-Spoof Handshake
    lw = 6.10
    add_card(slide, MX, 2.98, lw, 3.82, accent=TEAL, fill=CARD_DARK)
    add_textbox(slide, MX + 0.22, 3.08, lw - 0.40, 0.32,
                "PHONG BÌ CHUẨN & BẮT TAY SERVER_HELLO",
                size=13.8, color=TEAL, bold=True, margins=(0, 0, 0, 0))
    json_sample = (
        '{\n'
        '  "version": 2,  "type": "SERVER_HELLO",\n'
        '  "messageId": "9f2a-...-c01",\n'
        '  "correlationId": "req-402",\n'
        '  "sentAt": "2026-12-28T09:50:12Z",\n'
        '  "payload": {\n'
        '    "serverId": "AEGIS-BLD-A",\n'
        '    "nonce": "<echo-udp-discovery>",\n'
        '    "serverTime": "2026-12-28T09:50:12Z"\n'
        '  }\n'
        '}'
    )
    add_rect(slide, MX + 0.22, 3.46, lw - 0.44, 2.38, fill=BG_HERO, border=BORDER_SUBTLE, rounded=True, radius=0.04)
    add_textbox(slide, MX + 0.34, 3.52, lw - 0.68, 2.26, json_sample,
                size=10.6, color=EMERALD, font=FONT_MONO, line_spacing=1.08, margins=(0, 0, 0, 0))
    add_textbox(slide, MX + 0.22, 5.94, lw - 0.40, 0.76,
                "Java, Flutter (dart:io) và ESP32-S3 đều ép khớp chặt nonce + serverId + HTTPS SAN (từ chối thiếu/null) và đồng bộ UTC LAN offline.",
                size=12.8, color=TEXT_SEC, line_spacing=1.16, margins=(0, 0, 0, 0))

    # Bottom-Right: 40 Message Types Category Breakdown
    rx = MX + lw + 0.28
    rw = UW - lw - 0.28  # 5.85"
    add_card(slide, rx, 2.98, rw, 3.82, accent=AMBER, fill=CARD_BG)
    add_textbox(slide, rx + 0.22, 3.08, rw - 0.40, 0.32,
                "40 LOẠI THÔNG ĐIỆP TƯƠNG THÍCH NGƯỢC",
                size=13.8, color=AMBER, bold=True, margins=(0, 0, 0, 0))

    cats = [
        ("Bắt tay & Xác thực", "7", CYAN, "SERVER_HELLO, AUTH_DEVICE/OP, AUTH_OK/FAIL, HB"),
        ("Lệnh Điều hành & SOP", "9", ORANGE, "PUBLISH, UPDATE, CANCEL, ALERT_STATUS, INCIDENT_*"),
        ("Phân phối, SOS & Facility", "13", EMERALD, "ALERT_PUSH, ACK_*, DEVICE_SOS + REPORT_LIST / STATUS_UPDATE / UPDATE"),
        ("Quản trị Admin", "6", PURPLE, "ADMIN_QUERY, ENROLL, TOGGLE, AUDIT_VERIFY"),
        ("Đồng bộ & Quan sát", "5", TEAL, "SYNC_REQUEST/RESULT, CANCEL_PUSH, STATUS_SNAPSHOT"),
    ]
    cy = 3.48
    for cname, cnt, col, desc in cats:
        bh = 0.68 if "Facility" in cname else 0.56
        add_rect(slide, rx + 0.20, cy, rw - 0.40, bh, fill=CARD_DARK, border=BORDER_SUBTLE, rounded=True, radius=0.06)
        add_pill(slide, rx + 0.30, cy + (bh - 0.36) / 2, 0.56, 0.36, cnt, bg=BG_HERO, fg=col, border=col, size=13.2)
        add_textbox(slide, rx + 0.96, cy + 0.04, rw - 1.24, 0.24, cname, size=12.6, color=col, bold=True, margins=(0, 0, 0, 0))
        add_textbox(slide, rx + 0.96, cy + 0.27, rw - 1.24, bh - 0.29, desc, size=10.5, color=TEXT_SEC, line_spacing=1.06, margins=(0, 0, 0, 0))
        cy += bh + 0.07

    add_notes(slide, "TV1 (35s): Nhấn mạnh tự cài đặt giao thức ứng dụng EBSP/2.0 (40 loại thông điệp, tăng từ 37 nhờ 3 loại Facility Report mà vẫn giữ tương thích ngược version==2 và 26 bảng CSDL).")


def build_slide_07(prs: Presentation, total: int):
    slide = prs.slides.add_slide(prs.slide_layouts[6])
    add_chrome(
        slide, 7, total,
        "Luồng cảnh báo 6 bước, Sharded Fanout & ACK 2 tầng",
        "Từ xác thực TLS 1.3 đến ghi Outbox nguyên tử, phân phối song song 4 shard và xác nhận 2 tầng bền vững.",
        "70% NỀN TẢNG LTM", PILL_BLUE_BG, CYAN, CYAN,
        "TV1 · Slide trọng tâm 6/10 (03:00–03:35)  |  Nền tảng LTM: Concurrency, Atomic Outbox & Delivery Guarantees",
    )

    steps = [
        ("1", "TLS 1.3 / mTLS", CYAN, "Internal Root CA, kiểm SAN & SERVER_HELLO nonce trên Java, Flutter & ESP32."),
        ("2", "RBAC từ DB", PURPLE, "ScopedRBAC kiểm vai trò + phạm vi tầng mỗi lệnh; kiểm TTL 8h Operator."),
        ("3", "Outbox + Hash", AMBER, "BEGIN IMMEDIATE ghi alert, deliveries (26 bảng) & nối SHA-256 Audit Chain."),
        ("4", "Sharded Fanout", ORANGE, "4 worker shard theo deviceId + PriorityScheduler (burst ≤ 8 chống đói)."),
        ("5", "ACK_RECEIVED", TEAL, "Client lưu bền hộp thư cục bộ (SQLite/LittleFS) xong mới phản hồi ACK."),
        ("6", "ACK_USER", EMERALD, "Người tại phòng bấm xác nhận an toàn → cập nhật Live Roll-Call tức thì."),
    ]
    sw = 1.91
    sg = 0.155
    for idx, (num, stitle, col, sbody) in enumerate(steps):
        sx = MX + idx * (sw + sg)
        sy = 1.40
        sh = 2.82
        add_card(slide, sx, sy, sw, sh, accent=col, fill=CARD_BG, top_bar=True)
        add_pill(slide, sx + sw / 2 - 0.28, sy + 0.18, 0.56, 0.42, num, bg=CARD_DARK, fg=col, border=col, size=15.0)
        add_textbox(slide, sx + 0.08, sy + 0.68, sw - 0.16, 0.36, stitle,
                    size=14.2, color=TEXT_PRI, bold=True, align=PP_ALIGN.CENTER, valign=MSO_ANCHOR.MIDDLE, margins=(0, 0, 0, 0))
        add_textbox(slide, sx + 0.10, sy + 1.08, sw - 0.20, 1.62, sbody,
                    size=12.8, color=TEXT_SEC, align=PP_ALIGN.LEFT, line_spacing=1.18, margins=(0.02, 0.02, 0, 0))
        if idx < 5:
            add_textbox(slide, sx + sw - 0.02, sy + 1.24, sg + 0.04, 0.36, "▶",
                        size=13.0, color=col, bold=True, align=PP_ALIGN.CENTER, margins=(0, 0, 0, 0))

    # Bottom 4 Measured Evidence KPI Strips
    kpis = [
        ("500 / 500 ACK", "0 retry · 4 shard fanout", EMERALD,
         "Publish 32,79 ms · DB p50=428 ms / p95=829 ms · 1.003/1.003 audit chain VALID."),
        ("176,5 ms (E1)", "CRITICAL vượt 10.000 INFO", RED,
         "PriorityScheduler cắt mặt hàng đợi 10.000 INFO (10,9 s) — độ trễ khẩn cấp dưới 0,2 s."),
        ("1,99 s / 3,63 s", "Active-Standby HA kill -9", AMBER,
         "1,99 s (chuẩn), 2,39 s (mTLS), 3,63 s trên ESP32-S3 thật, 9,998 s Mac→Win — 0 mất tin."),
        ("0,27 s (E5)", "Reconnect SYNC 1.100 tin", CYAN,
         "Đồng bộ 1.000 lịch sử + 100 cảnh báo đang hoạt động ngay khi thiết bị online trở lại."),
    ]
    kw = (UW - 3 * 0.22) / 4.0
    ky = 4.48
    kh = 2.28
    for idx, (kval, ksub, col, kdesc) in enumerate(kpis):
        kx = MX + idx * (kw + 0.22)
        add_card(slide, kx, ky, kw, kh, accent=col, fill=CARD_DARK)
        add_textbox(slide, kx + 0.20, ky + 0.14, kw - 0.30, 0.48, kval,
                    size=22.0, color=col, bold=True, margins=(0, 0, 0, 0))
        add_textbox(slide, kx + 0.20, ky + 0.64, kw - 0.30, 0.32, ksub,
                    size=13.5, color=TEXT_PRI, bold=True, margins=(0, 0, 0, 0))
        add_textbox(slide, kx + 0.20, ky + 1.00, kw - 0.32, 1.16, kdesc,
                    size=12.8, color=TEXT_SEC, line_spacing=1.18, margins=(0, 0, 0, 0))

    add_notes(slide, "TV1 (35s): Giải thích luồng 6 bước bảo đảm at-least-once + idempotent ACK 2 tầng, chốt bằng 4 con số đo thật từ docs/evidence/.")


def build_slide_08(prs: Presentation, total: int):
    slide = prs.slides.add_slide(prs.slide_layouts[6])
    add_chrome(
        slide, 8, total,
        "Retry idempotent, Crash Recovery & Active-Standby HA",
        "Từ retry 3s/6s/12s và khôi phục 1 nút nâng lên Active-Standby 2 nút qua Java TLS Socket :9448 — haEpoch & PG advisory lock.",
        "PHỤ LỤC / Q&A", PILL_PURPLE_BG, PURPLE, PURPLE,
        "TV4 · [Phụ lục / Q&A] — Backoff 3s/6s/12s, Rank Guard, Active-Standby HA (:9448) & PostgreSQL 18.3 Fencing",
    )

    # Top Retry Backoff Timeline
    add_card(slide, MX, 1.30, UW, 1.26, accent=CYAN, fill=CARD_BG)
    nodes = [
        ("Lần 1", "0 giây", CYAN),
        ("Lần 2", "+3s + jitter", CYAN),
        ("Lần 3", "+6s + jitter", AMBER),
        ("Lần 4", "+12s + jitter", ORANGE),
        ("FAILED", "hết ngân sách", RED),
    ]
    nx_positions = [0.80, 3.25, 5.75, 8.25, 10.75]
    # Connecting line
    add_rect(slide, 1.55, 1.88, 9.80, 0.04, fill=BORDER_SUBTLE)
    for (nlbl, nsub, ncol), nx in zip(nodes, nx_positions):
        add_pill(slide, nx, 1.46, 1.85, 0.44, nlbl, bg=CARD_DARK, fg=ncol, border=ncol, size=14.0)
        add_textbox(slide, nx, 1.98, 1.85, 0.36, nsub, size=13.0, color=TEXT_SEC, align=PP_ALIGN.CENTER, margins=(0, 0, 0, 0))

    # Bottom-Left: 2 Cards (HA + PG Hybrid)
    lw = 6.72
    add_card(slide, MX, 2.72, lw, 2.16, accent=AMBER, fill=CARD_BG)
    add_textbox(slide, MX + 0.22, 2.82, lw - 0.36, 0.32,
                "ACTIVE-STANDBY HA (:9448) & CHỐNG SPLIT-BRAIN",
                size=14.0, color=AMBER, bold=True, margins=(0, 0, 0, 0))
    add_rich_bullets(
        slide, MX + 0.22, 3.18, lw - 0.36, 1.62,
        [
            ("VACUUM INTO + SHA-256: ", "Truyền snapshot & heartbeat TLS (ReentrantLock, AuthRateLimiter)."),
            ("haEpoch đơn điệu (1→2→3): ", "Từ chối heartbeat/auth epoch cũ; cấm thăng cấp khi SSLException (5/5 HA ITs PASS)."),
            ("Chống trùng & Rank Guard: ", "Giữ deliveryId, đổi messageId; SQL rank chỉ tiến không lùi + tombstone chặn tin đã hủy."),
        ],
        size=13.0, lead_color=TEXT_PRI, body_color=TEXT_BODY, bullet="▸ ", bullet_color=AMBER, space_after=3.5, line_spacing=1.13,
    )

    add_card(slide, MX, 5.02, lw, 1.78, accent=EMERALD, fill=CARD_BG)
    add_textbox(slide, MX + 0.22, 5.12, lw - 0.36, 0.32,
                "HYBRID POSTGRESQL 18.3 & ĐO SỐNG KILL -9 (25/12/2026)",
                size=14.0, color=EMERALD, bold=True, margins=(0, 0, 0, 0))
    add_rich_bullets(
        slide, MX + 0.22, 5.46, lw - 0.36, 1.24,
        [
            ("--db-type postgres: ", "HikariCP 26 bảng + pg_try_advisory_lock chặn dual-Primary (7/7 native PG ITs PASS)."),
            ("Đo sống kill -9: ", "1,99 s chuẩn · 2,39 s mTLS · 3,63 s ESP32-S3 · 9,998 s Mac→Win (402/402 audit VALID, 0 mất tin)."),
        ],
        size=13.0, lead_color=TEXT_PRI, body_color=TEXT_BODY, bullet="▸ ", bullet_color=EMERALD, space_after=4.0, line_spacing=1.13,
    )

    # Bottom-Right: Real HA Promoted Screenshot
    rx = MX + lw + 0.26
    rw = UW - lw - 0.26  # 5.25"
    add_framed_image(
        slide, IMG_HA_PROMOTED, rx, 2.74, rw, 4.06,
        caption="Ảnh thật 3D Twin: Standby 192.168.1.7 PROMOTED sau kill -9 Primary (0 mất tin)",
        border=AMBER, caption_color=AMBER, caption_size=11.5,
    )
    add_notes(slide, "Phụ lục Q&A (TV4): Dùng khi hội đồng hỏi cách chống split-brain, haEpoch, pg_try_advisory_lock và số đo kill -9 thật.")


def build_slide_09(prs: Presentation, total: int):
    slide = prs.slides.add_slide(prs.slide_layouts[6])
    add_chrome(
        slide, 9, total,
        "Bảo mật Tier-2: PKI nội bộ, mTLS, Audit & XML-DSig",
        "Phòng thủ chiều sâu trên mọi cổng · Audit Tamper Sandbox bắt sửa 1 byte ngay tại buổi bảo vệ mà không làm hỏng DB thật.",
        "PHỤ LỤC / Q&A", PILL_PURPLE_BG, PURPLE, PURPLE,
        "TV2 · [Phụ lục / Q&A] — Internal Root CA, mTLS, Argon2id 19 MiB, SHA-256 Chain, CAP 1.2 XML-DSig & Tamper-Check",
    )

    # Left: 6-row security matrix
    lw = 6.85
    headers = ["Tình huống kiểm thử", "Cơ chế kiểm soát", "Kết quả đo thật"]
    rows = [
        ("floor7 phát tầng 5 / toàn tòa", "ScopedRBAC đọc DB mỗi lệnh", "FORBIDDEN + audit"),
        ("Sai mật khẩu >10 lần", "AuthRateLimiter trước Argon2id", "RATE_LIMITED"),
        ("Admin khóa user / thiết bị", "SessionRegistry.closeUser()", "Cắt socket 3,5 ms"),
        ("Sửa 1 byte audit_events", "./run demo tamper-check (004)", "Exit 1 · bắt seq=6"),
        ("Sửa 1 ký tự /cap/{id}.xml", "W3C Enveloped CAP XML-DSig", "verify = false"),
        ("Thiếu cert dưới --require-mtls", "TLS RMI :9446 / Archive :9449", "certificate_required"),
    ]
    add_styled_table(
        slide, MX, 1.34, lw, 4.10,
        headers=headers, rows=rows,
        col_widths=[2.40, 2.55, 1.90],
        hdr_size=13.0, body_size=12.6, highlight_col=2,
    )

    # Bottom-left security standards strip
    add_card(slide, MX, 5.58, lw, 1.22, accent=CYAN, fill=CARD_BG)
    add_rich_bullets(
        slide, MX + 0.22, 5.68, lw - 0.36, 1.04,
        [
            ("PKI & Đa mạng: ", "Internal Root CA aegis-ca.crt + --reissue-server tự cập nhật SAN IP mới mà giữ nguyên Root CA trên mọi máy."),
            ("Mật mã & Phiên: ", "OWASP Argon2id 19 MiB (t=2, p=1), Operator TTL 8h + RAM Bearer, TLS RMI/Archive JEP 290, WSS Origin guard."),
        ],
        size=12.8, lead_color=CYAN, body_color=TEXT_BODY, bullet="▸ ", bullet_color=CYAN, space_after=4.0, line_spacing=1.14,
    )

    # Right: Real Admin Audit Verify Screenshot
    rx = MX + lw + 0.26
    rw = UW - lw - 0.26  # 5.12"
    add_framed_image(
        slide, IMG_ADMIN_AUDIT, rx, 1.34, rw, 3.82,
        caption="Ảnh thật: Tab Quản trị — Cấp mật khẩu 1 lần & Kiểm tra Chuỗi Audit SHA-256",
        border=PURPLE, caption_color=TEXT_SEC, caption_size=11.0,
    )
    add_card(slide, rx, 5.32, rw, 1.48, accent=RED, fill=CARD_DARK)
    add_textbox(slide, rx + 0.20, 5.42, rw - 0.32, 0.30,
                "AUDIT TAMPER SANDBOX (./run demo tamper-check)",
                size=12.6, color=RED, bold=True, margins=(0, 0, 0, 0))
    add_textbox(slide, rx + 0.20, 5.76, rw - 0.32, 0.94,
                "Chụp bản sao tạm WAL-safe → chứng minh trigger chặn UPDATE → lật 1 byte ở seq=6 → bắt BROKEN exit 1 → xóa bản sao; aegis.db thật còn nguyên vẹn (10/10 VALID).",
                size=12.5, color=TEXT_BODY, line_spacing=1.16, margins=(0, 0, 0, 0))
    add_notes(slide, "Phụ lục Q&A (TV2): Chứng minh chiều sâu bảo mật và lệnh demo sửa 1 byte Audit ngay tại phòng bảo vệ.")


def build_slide_10(prs: Presentation, total: int):
    slide = prs.slides.add_slide(prs.slide_layouts[6])
    add_chrome(
        slide, 10, total,
        "Multicast + TLS SYNC Pull: Đánh đổi định lượng (Bài 8)",
        "Đo thật E2E (16 sub × 100 msg × 512 B trên 239.10.10.10, TTL=1) — tính đầy đủ cả hint UDP lẫn bước kéo TLS SYNC.",
        "PHỤ LỤC / Q&A", PILL_PURPLE_BG, PURPLE, PURPLE,
        "TV4 · [Phụ lục / Q&A] — Bài 8 Multicast (fanout-tier2-scoped10.json vs full100.json · 67/67 lab PASS)",
    )

    # Left: Native Vector Horizontal Bar Chart
    lw = 7.35
    add_card(slide, MX, 1.34, lw, 5.46, accent=CYAN, fill=CARD_BG, top_bar=True)
    add_textbox(slide, MX + 0.24, 1.50, lw - 0.44, 0.36,
                "TỔNG LƯU LƯỢNG SERVER (KB · 16 SUB × 100 MSG × 512 B)",
                size=13.4, color=CYAN, bold=True, margins=(0, 0, 0, 0))

    bars = [
        ("TCP_SCOPED_FANOUT (2/16 đúng phạm vi)", 102.8, "102,8 KB  (200 frames)", EMERALD),
        ("Scoped 10% E2E (Hint Ed25519 + TLS SYNC)", 163.9, "163,9 KB  (500 frames)", CYAN),
        ("TCP_FANOUT (16/16 toàn tòa nhà)", 822.1, "822,1 KB  (1.600 frames)", AMBER),
        ("Full 100% E2E (Unscoped Multicast + TLS)", 1134.2, "1.134,2 KB  (3.300 frames)", RED),
    ]
    max_val = 1134.2
    bar_max_w = lw - 2.90  # room for right label
    by = 2.08
    for label, val, val_str, col in bars:
        add_textbox(slide, MX + 0.24, by, lw - 0.48, 0.32, label,
                    size=13.6, color=TEXT_PRI, bold=True, margins=(0, 0, 0, 0))
        # Track background
        add_rect(slide, MX + 0.24, by + 0.36, bar_max_w, 0.42, fill=CARD_DARK, border=BORDER_SUBTLE, rounded=True, radius=0.15)
        bw = max(0.35, bar_max_w * (val / max_val))
        add_rect(slide, MX + 0.24, by + 0.36, bw, 0.42, fill=col, rounded=True, radius=0.15)
        add_textbox(slide, MX + 0.24 + bar_max_w + 0.12, by + 0.34, 2.38, 0.44, val_str,
                    size=13.0, color=col, bold=True, valign=MSO_ANCHOR.MIDDLE, margins=(0, 0, 0, 0))
        by += 1.00

    # Footnote inside chart card
    add_rect(slide, MX + 0.24, 6.14, lw - 0.48, 0.50, fill=CARD_DARK, border=BORDER_SUBTLE, rounded=True, radius=0.06)
    add_textbox(slide, MX + 0.34, 6.18, lw - 0.68, 0.42,
                "Ghi chú lớp datagram hint-only trên en0 (chưa tính kéo TLS): 1.600 → 200 writes (−87,5%) / 823,9 → 17,9 KB (−97,8%).",
                size=11.8, color=TEXT_MUTED, valign=MSO_ANCHOR.MIDDLE, margins=(0, 0, 0, 0))

    # Right: 2 Honest Trade-off Cards
    rx = MX + lw + 0.26
    rw = UW - lw - 0.26  # 4.62"
    add_card(slide, rx, 1.34, rw, 2.60, accent=EMERALD, fill=CARD_BG)
    add_textbox(slide, rx + 0.22, 1.46, rw - 0.36, 0.38, "−84,8% frame / −85,5% byte",
                size=18.5, color=EMERALD, bold=True, margins=(0, 0, 0, 0))
    add_textbox(slide, rx + 0.22, 1.86, rw - 0.36, 0.30, "Triệt tiêu bão TLS SYNC toàn tòa",
                size=14.0, color=TEXT_PRI, bold=True, margins=(0, 0, 0, 0))
    add_textbox(slide, rx + 0.22, 2.22, rw - 0.38, 1.58,
                "Gắn floorNumber/zoneCode ký Ed25519 giúp client bỏ qua 1.400 hint ngoài phạm vi — tránh 2.800 frame TLS SYNC thừa so với Full 100% pull.",
                size=13.8, color=TEXT_BODY, line_spacing=1.22, margins=(0, 0, 0, 0))

    add_card(slide, rx, 4.14, rw, 2.66, accent=AMBER, fill=CARD_BG)
    add_textbox(slide, rx + 0.22, 4.26, rw - 0.36, 0.38, "+150,0% frame / +59,5% byte",
                size=18.0, color=AMBER, bold=True, margins=(0, 0, 0, 0))
    add_textbox(slide, rx + 0.22, 4.66, rw - 0.36, 0.30, "Đánh đổi trung thực vs TCP_SCOPED",
                size=14.0, color=TEXT_PRI, bold=True, margins=(0, 0, 0, 0))
    add_textbox(slide, rx + 0.22, 5.02, rw - 0.38, 1.64,
                "Chứng minh sòng phẳng: multicast là kênh đánh thức advisory bổ trợ, không thay TCP unicast đích danh. Đã sửa khử trùng macOS dual-route loopback (67/67 lab PASS).",
                size=13.6, color=TEXT_BODY, line_spacing=1.20, margins=(0, 0, 0, 0))
    add_notes(slide, "Phụ lục Q&A (TV4): Trả lời sâu Bài 8 Multicast với đánh đổi định lượng trung thực và bản vá khử trùng macOS loopback trên FanoutBenchmark.")


def build_slide_11(prs: Presentation, total: int):
    slide = prs.slides.add_slide(prs.slide_layouts[6])
    add_chrome(
        slide, 11, total,
        "Hệ sinh thái đa nền tảng: Flutter, 3D Twin & Desktop",
        "Một lõi Java 24 EBSP/2.0 phục vụ đồng thời macOS, Windows, Android, Web 3D Digital Twin (Eco GPU) và thiết bị IoT ESP32-S3.",
        "PHỤ LỤC / Q&A", PILL_PURPLE_BG, PURPLE, PURPLE,
        "TV1 · [Phụ lục / Q&A] — Flutter AEGIS-EBS.app (19/19 PASS), Web 3D Twin v2 (68/68 PASS, 0 lỗi console) & JavaFX",
    )

    # Left: Real 3D Twin v2 Screenshot
    lw = 6.90
    add_framed_image(
        slide, IMG_TWIN_V2, MX, 1.34, lw, 5.44,
        caption="Web 3D Twin v2 LIVE · 10 tầng × 40 phòng · Eco GPU · KY-026 SOS · [OPEN] NET_OUTAGE · 68/68 PASS",
        border=CYAN, caption_color=CYAN, caption_size=11.5,
    )

    # Right: 3 Ecosystem Cards
    rx = MX + lw + 0.26
    rw = UW - lw - 0.26  # 5.07"
    eco_cards = [
        ("1. Flutter Native (Mac / Win / APK)", CYAN,
         "AEGIS-EBS.app (51,5 MB) + CI xuất Windows .zip & Android .apk. Dùng dart:io SecureSocket TLS 1.3 thẳng :9443 (19/19 PASS gồm live Dart↔Java 24 interop). Có Pre-Flight 6 đèn xanh & xuất Biên bản HTML/CSV."),
        ("2. Web 3D Digital Twin v2 (7 tab)", EMERALD,
         "Twin · Sự cố · Chaos · Báo cáo · Phễu · Vận hành · Quản trị. Eco GPU (0/2/10/30 vs 60 FPS), Night Sky Dome, click phòng 3D chọn đích, song ngữ VI/EN, 0 console error."),
        ("3. JavaFX OperatorApp & ClientApp", AMBER,
         "100% Java TLS/mTLS + HTTPS SAN, bảng Live Safety Roll-Call, âm thanh AWT-free, vòng lặp Popup đa chu kỳ và tự động kết nối lại sau HA failover."),
    ]
    cy = 1.34
    for title_e, col_e, desc_e in eco_cards:
        ch = 1.98 if "Flutter" in title_e else 1.62
        add_card(slide, rx, cy, rw, ch, accent=col_e, fill=CARD_BG)
        add_textbox(slide, rx + 0.22, cy + 0.12, rw - 0.34, 0.34, title_e,
                    size=14.4, color=col_e, bold=True, margins=(0, 0, 0, 0))
        add_textbox(slide, rx + 0.22, cy + 0.48, rw - 0.36, ch - 0.56, desc_e,
                    size=13.0, color=TEXT_BODY, line_spacing=1.18, margins=(0, 0, 0, 0))
        cy += ch + 0.14
    add_notes(slide, "Phụ lục Q&A (TV1): Dùng khi giảng viên hỏi về kiến trúc Flutter dart:io so với Flutter Web, 3D Eco GPU và gói cài đa HĐH.")


def build_slide_12(prs: Presentation, total: int):
    slide = prs.slides.add_slide(prs.slide_layouts[6])
    add_chrome(
        slide, 12, total,
        "Thiết bị thật: ESP32-S3 & Cảm biến KY-026 / MQ-2",
        "8/8 môi trường firmware build sạch (pio run) · Local Pre-Alarm chống báo giả (ADR-0006) · 12/12 H01–H12 & HA 3,63 s PASS.",
        "PHỤ LỤC / Q&A", PILL_PURPLE_BG, PURPLE, PURPLE,
        "TV3 · [Phụ lục / Q&A] — Firmware ESP32-S3 (RAM 18,0%, Flash 21,0%), KY-026/MQ-2 HITL & Bằng chứng phần cứng thật",
    )

    # Left: ESP32 simulator graphic with explicit academic honesty label
    lw = 4.60
    add_framed_image(
        slide, IMG_ESP32_SIM, MX, 1.34, lw, 5.44,
        caption="Hình minh họa HTML khớp firmware (không phải ảnh chụp board) — ESP32-S3 thật demo trực tiếp",
        border=ORANGE, caption_color=AMBER, caption_size=11.0,
    )

    # Right: 3 Structured Technical Cards
    rx = MX + lw + 0.28
    rw = UW - lw - 0.28  # 7.35"
    hw_cards = [
        ("1. Firmware 8/8 env PASS & PKI nội bộ", CYAN,
         "• zone-beacon: RAM 18,0% (58.988 B) · Flash 21,0% (1.374.663 B) + 7/7 hw-test (gồm buoc8-ky026, buoc9-mq2).\n"
         "• Ghim certs/aegis-ca.crt (không setInsecure), kiểm chặt SERVER_HELLO nonce/serverId & đồng bộ UTC LAN offline."),
        ("2. Cảm biến KY-026 (Lửa) & MQ-2 (Khí/Khói) — ADR-0006", RED,
         "• KY-026 (GPIO 14/2, DO==LOW ≥800 ms) & MQ-2 (GPIO 1, hiệu chuẩn 15 s, +350 mV ≥1,5 s), an toàn khi rút cảm biến.\n"
         "• Local Pre-Alarm tức thì (còi + LED đỏ + chạm tắt còi tại chỗ) + gửi DEVICE_SOS (SENSOR_FIRE/GAS) để Operator 1-click Escalate (không tự broadcast)."),
        ("3. Bằng chứng phần cứng thật (2026-12-25-tier2-zone-beacon.md)", EMERALD,
         "• 12/12 H01–H12 PASS: EMERGENCY 232,4 ms · Auto-Expiry 200,5 ms · H10 hard-reset nạp 15 tin LittleFS trong 3,26 s offline.\n"
         "• HA kill -9 thật: Standby promoted 2,91 s → ESP32 ONLINE 3,63 s → SYNC 3,83 s (0 mất tin, 14/14 audit VALID). Bài bench lửa/khói vật lý sẵn sàng kiểm trước bảo vệ."),
    ]
    cy = 1.34
    for title_h, col_h, body_h in hw_cards:
        ch = 1.72
        add_card(slide, rx, cy, rw, ch, accent=col_h, fill=CARD_BG)
        add_textbox(slide, rx + 0.22, cy + 0.10, rw - 0.34, 0.34, title_h,
                    size=14.4, color=col_h, bold=True, margins=(0, 0, 0, 0))
        add_textbox(slide, rx + 0.22, cy + 0.46, rw - 0.36, ch - 0.54, body_h,
                    size=13.0, color=TEXT_BODY, line_spacing=1.18, margins=(0, 0, 0, 0))
        cy += ch + 0.14
    add_notes(slide, "Phụ lục Q&A (TV3): Giải thích rõ ADR-0006 Local Pre-Alarm + HITL, tính trung thực học thuật giữa 12/12 H01–H12 đã đo và bài bench KY-026/MQ-2 sẵn sàng trước giờ bảo vệ.")


def build_slide_13(prs: Presentation, total: int):
    slide = prs.slides.add_slide(prs.slide_layouts[6])
    add_chrome(
        slide, 13, total,
        "Ưu điểm nổi bật của AEGIS-EBS (Tier-2 v2)",
        "So sánh trung thực theo 5 tiêu chí cốt lõi giữa App Socket cơ bản, Cloud Push / MQTT Broker và AEGIS-EBS Tier-2 v2.",
        "CÂU HỎI 3 · ƯU ĐIỂM", PILL_ORANGE_BG, ORANGE, ORANGE,
        "TV4 · Slide trọng tâm 7/10 (03:35–04:10)  |  Trả lời Câu hỏi 3: Ưu điểm nổi bật của dự án",
    )

    headers = ["Tiêu chí đánh giá", "App Socket / UDP cơ bản", "Cloud Push / MQTT Broker", "AEGIS-EBS Tier-2 v2"]
    rows = [
        ("Nền tảng LTM (70%)",
         "Chỉ có chat TCP hoặc UDP đơn lẻ; thiếu framing & quản lý lỗi.",
         "Phụ thuộc giao thức/broker sẵn có, ít thể hiện lập trình socket.",
         "Tự cài EBSP/2.0 (40 msg) trên TLS 1.3; phủ đủ Bài 1–9 + HA :9448 + TLS RMI/Archive."),
        ("Mất Internet & Sập nút",
         "1 server chết là mất toàn bộ trạng thái và cảnh báo.",
         "Tê liệt khi đứt Internet hoặc mất kết nối cloud bên ngoài.",
         "100% LAN offline đa thiết bị + Active-Standby HA 1,99 s (ESP32 3,63 s) + Hybrid PG 18.3."),
        ("Xác nhận & Hậu kiểm",
         "Chỉ biết gửi đi, không phân biệt máy nhận hay người đã đọc.",
         "Chỉ xác nhận tới thiết bị, thiếu biên bản đối chiếu an toàn.",
         "ACK 2 tầng + Live Roll-Call + Facility Report + Biên bản Hậu kiểm HTML/CSV (SHA-256)."),
        ("Bảo mật & Chống báo giả",
         "Dữ liệu rõ (clear-text), mật khẩu yếu, thiếu phân quyền.",
         "Tin cậy vào bên thứ ba, khó kiểm soát chứng chỉ nội bộ.",
         "Internal Root CA/mTLS + Argon2id 19 MiB + Tamper-Check + HITL KY-026/MQ-2 + XML-DSig."),
        ("Hệ sinh thái & Chuẩn mở",
         "Chỉ 1 cửa sổ console đơn giản, khó vận hành thực tế.",
         "Thiếu trực quan theo mặt bằng 3D tòa nhà & thiết bị IoT.",
         "5+ thiết bị: Flutter (Mac/Win/APK) + 3D Twin Eco GPU + JavaFX + ESP32-S3 + OASIS CAP 1.2."),
    ]
    add_styled_table(
        slide, MX, 1.36, UW, 5.38,
        headers=headers, rows=rows,
        col_widths=[2.15, 2.75, 2.80, 4.53],
        hdr_size=13.5, body_size=13.0, highlight_col=3,
    )
    add_notes(slide, "TV4 (35s) — Câu hỏi 3: Nhấn mạnh 5 điểm vượt trội trung thực, đặc biệt 100% LAN offline + tự cài giao thức Bài 1–9 + hệ sinh thái 5+ thiết bị thật.")


def build_slide_14(prs: Presentation, total: int):
    slide = prs.slides.add_slide(prs.slide_layouts[6])
    add_chrome(
        slide, 14, total,
        "Đánh giá Nền tảng LTM — 70% (Bài 1 đến Bài 9)",
        "Ánh xạ trực tiếp từng bài học trong giáo trình CMP180 sang mã nguồn, cổng mạng và bộ test tự động đã kiểm chứng.",
        "CÂU HỎI 4 · 70% LTM", PILL_BLUE_BG, CYAN, CYAN,
        "TV4 · Slide trọng tâm 8/10 (04:10–04:40)  |  Trả lời Câu hỏi 4A: 70% Nền tảng Lập trình mạng (COURSE-MAP.md)",
    )

    headers = ["Giáo trình CMP180", "Kỹ thuật & Lớp cài đặt trong AEGIS-EBS", "Bằng chứng kiểm chứng"]
    rows = [
        ("Bài 1–2 · Tổng quan & Stream",
         "9 dịch vụ mạng phân tầng; FrameCodecImpl 4B uint32 BE + DataInputStream.readFully() chịu gói tách từng 1 byte.",
         "58/58 test aegis-protocol PASS"),
        ("Bài 3 · Đa luồng (Threads)",
         "Java 24 Virtual Threads + Sharded FanoutEngine (4 worker theo deviceId) + BoundedWriterQueue (256).",
         "500/500 ACK (0 retry) · 76/76 core"),
        ("Bài 4 · InetAddress & NIC",
         "detectLanAddress() lọc NIC ảo (br-/veth/virbr/podman/cni) + kiểm địa chỉ lớp D MulticastConfig.",
         "Tự phát hiện LAN đa HĐH"),
        ("Bài 5 · TCP/TLS Socket",
         "TlsGateway :9443 (TLS 1.3 + Dart dart:io interop) + HaReplicationServer :9448 (haEpoch + PG lock).",
         "207/207 server · 5/5 HA · 19/19 Flutter"),
        ("Bài 6 · Object Stream",
         "TLS AlertArchive :9449: Semaphore(16) + JEP 290 ObjectInputFilter whitelist + loopback mTLS.",
         "10/10 AlertArchiveTest · ./run archive"),
        ("Bài 7 · UDP Datagram",
         "UDP Discovery :9999 + discoverTrusted() (HTTPS SAN + CN + SERVER_HELLO nonce trên Java, Flutter, ESP32).",
         "Zero-config --host auto đa mạng"),
        ("Bài 8 · IP Multicast",
         "MulticastSocket 239.10.10.10:9998 (TTL 1), Scoped Ed25519 ALERT_HINT + vá khử trùng macOS loopback.",
         "67/67 lab PASS · −84,8% vs Full 100%"),
        ("Bài 9 · Java RMI",
         "TLS RMI EbsStatsServer (rmi+tls://127.0.0.1:9446/EbsStats) + JEP 290 server/registry/client + mTLS/token.",
         "RmiStatsIntegrationTest · ./run rmi"),
    ]
    add_styled_table(
        slide, MX, 1.32, UW, 5.48,
        headers=headers, rows=rows,
        col_widths=[2.75, 6.28, 3.20],
        hdr_size=13.2, body_size=12.4, highlight_col=2,
    )
    add_notes(slide, "TV4 (30s) — Câu hỏi 4A: Điểm nhanh đủ 9/9 bài CMP180 với minh chứng test cụ thể từ verify-2026-12-28.log.")


def build_slide_15(prs: Presentation, total: int):
    slide = prs.slides.add_slide(prs.slide_layouts[6])
    add_chrome(
        slide, 15, total,
        "Đánh giá 30% Hoàn thiện & Số liệu đo thật (Tier-2 v2)",
        "Toàn bộ chỉ số trích nguyên văn từ docs/evidence/verify/verify-2026-12-28.log — 0 lỗi, 0 bỏ qua, 0 console error.",
        "CÂU HỎI 4 · 30% THỰC TẾ", PILL_EMERALD_BG, EMERALD, EMERALD,
        "TV4 · Slide trọng tâm 9/10 (04:40–05:10)  |  Trả lời Câu hỏi 4B: 30% Mức độ hoàn thiện, giao diện & thực nghiệm",
    )

    # Top 4 Hero KPI Cards
    kpis = [
        ("730 / 730", "Test tự động PASS (0 lỗi)", "618 Java · 68 Web\n25 Python · 19 Flutter", EMERALD),
        ("500 / 500", "100% ACK · 0 retry", "Publish 32,79 ms\nDB p95 = 829,0 ms", CYAN),
        ("1,99 s / 3,63 s", "HA kill -9 Failover", "mTLS 2,39 s · ESP32 3,63 s\nMac→Win 9,998 s · 0 mất", AMBER),
        ("8/8 FW · 12/12", "ESP32-S3 + Cảm biến", "RAM 18,0% · Flash 21,0%\nKY-026 & MQ-2 HITL", ORANGE),
    ]
    kw = (UW - 3 * 0.22) / 4.0
    for idx, (val, title_k, sub_k, col) in enumerate(kpis):
        kx = MX + idx * (kw + 0.22)
        add_card(slide, kx, 1.34, kw, 2.02, accent=col, fill=CARD_DARK, top_bar=True)
        add_textbox(slide, kx + 0.14, 1.50, kw - 0.28, 0.56, val,
                    size=25.0, color=col, bold=True, align=PP_ALIGN.CENTER, margins=(0, 0, 0, 0))
        add_textbox(slide, kx + 0.14, 2.08, kw - 0.28, 0.34, title_k,
                    size=14.0, color=TEXT_PRI, bold=True, align=PP_ALIGN.CENTER, margins=(0, 0, 0, 0))
        add_textbox(slide, kx + 0.14, 2.46, kw - 0.28, 0.78, sub_k,
                    size=12.6, color=TEXT_SEC, align=PP_ALIGN.CENTER, line_spacing=1.18, margins=(0, 0, 0, 0))

    # Bottom 2 Proof Detail Cards
    bw = (UW - 0.28) / 2.0
    add_card(slide, MX, 3.56, bw, 3.22, accent=CYAN, fill=CARD_BG)
    add_textbox(slide, MX + 0.22, 3.68, bw - 0.36, 0.36,
                "KIỂM ĐỊNH ĐA NGÔN NGỮ & ĐÓNG GÓI ĐA HĐH",
                size=14.4, color=CYAN, bold=True, margins=(0, 0, 0, 0))
    add_rich_bullets(
        slide, MX + 0.22, 4.10, bw - 0.36, 2.58,
        [
            ("Java Reactor (618/618): ", "protocol 58 · core 76 · persistence 81 (5/5 PG) · network-lab 67 · server 207 (Post-Incident 4, Facility 4, HA 5, PG 2) · client 109 · sim 20."),
            ("Web 3D & Python (68 + 25): ", "Vite 8.3.8 OK (193 ms), 0 console error; pytest 25/25 PASS."),
            ("Flutter Native (19/19): ", "flutter analyze 0 lỗi, 18 unit/widget + 1 live Dart↔Java 24 TLS 1.3; AEGIS-EBS.app 51,5 MB + CI xuất Win .zip & Android .apk."),
        ],
        size=13.4, lead_color=TEXT_PRI, body_color=TEXT_BODY, bullet="▸ ", bullet_color=CYAN, space_after=7.0, line_spacing=1.18,
    )

    rx = MX + bw + 0.28
    add_card(slide, rx, 3.56, bw, 3.22, accent=EMERALD, fill=CARD_BG)
    add_textbox(slide, rx + 0.22, 3.68, bw - 0.36, 0.36,
                "HIỆU NĂNG, BẢO MẬT & BẰNG CHỨNG THỰC TẾ",
                size=14.4, color=EMERALD, bold=True, margins=(0, 0, 0, 0))
    add_rich_bullets(
        slide, rx + 0.22, 4.10, bw - 0.36, 2.58,
        [
            ("Audit Tamper Sandbox: ", "./run demo tamper-check bắt lật 1 byte seq=6 (exit 1) mà giữ nguyên aegis.db VALID (10/10)."),
            ("Biên bản Hậu kiểm v2: ", "Xuất HTML/PDF + UTF-8 BOM CSV kèm Roll-Call, SENSOR_FIRE, NET_OUTAGE & con dấu SHA-256 (35/35 VALID)."),
            ("Phần cứng & Độ trễ: ", "E1 CRITICAL 176,5 ms vs INFO 10,9 s; E5 SYNC 0,27 s; ESP32-S3 12/12 H01–H12 + HA 3,63 s; 7/7 native PostgreSQL 18.3."),
        ],
        size=13.4, lead_color=TEXT_PRI, body_color=TEXT_BODY, bullet="▸ ", bullet_color=EMERALD, space_after=7.0, line_spacing=1.18,
    )
    add_notes(slide, "TV4 (30s) — Câu hỏi 4B: Chốt 30% hoàn thiện với 730/730 test PASS, 8/8 firmware, live Dart↔Java TLS 1.3, Tamper-Check và Biên bản Hậu kiểm.")


def build_slide_16(prs: Presentation, total: int):
    slide = prs.slides.add_slide(prs.slide_layouts[6])
    add_chrome(
        slide, 16, total,
        "Hạn chế trung thực & Hướng phát triển",
        "Tier-2 v2 đã xóa SPOF, nâng Argon2id 19 MiB, thêm PG 18.3, Flutter đa HĐH & KY-026/MQ-2 — dưới đây là 4 giới hạn còn lại.",
        "CÂU HỎI 4 · HẠN CHẾ", PILL_ORANGE_BG, AMBER, AMBER,
        "TV4 · Slide trọng tâm 10/10 (05:10–05:30)  |  Trả lời Câu hỏi 4C: Đánh giá khách quan hạn chế & hướng mở rộng",
    )

    items = [
        ("01", "RPO ngắn ở Edge SQLite HA & nền iOS", AMBER,
         "SQLite VACUUM INTO có cửa sổ RPO ngắn (Hybrid PG 18.3 đã xóa); trên LAN offline không Cloud Push, Android chạy nền bằng Foreground Service còn iOS tạm treo socket nền và tự SYNC_REQUEST khi mở lại app.",
         "Hướng phát triển: Cụm Active-Active / floor relay đa tòa nhà."),
        ("02", "PKI nội bộ chưa có OCSP/CRL & Neo Audit ngoài DB", PURPLE,
         "Bật --ws-tls yêu cầu trình duyệt tin aegis-ca.crt; chuỗi SHA-256 cần neo headHash ra kho bất biến ngoài DB; còn thiếu quota frame/giây & bộ lọc log masking tập trung.",
         "Hướng phát triển: Tích hợp KMS/HSM, OCSP/CRL & external audit anchor."),
        ("03", "Multicast LAN TTL=1 & Đánh đổi lưu lượng pull", CYAN,
         "Multicast phụ thuộc IGMP router; đo E2E Scoped 10% tốn +59,5% byte so với TCP_SCOPED cùng phạm vi (chứng minh chỉ làm kênh đánh thức advisory, không thay TCP).",
         "Hướng phát triển: Đo CPU/RSS/WAL & benchmark đa switch LAN thực tế."),
        ("04", "Nguyên mẫu 1 board ESP32-S3 & Phạm vi học thuật", RED,
         "Board lõi đạt 12/12 H01–H12 + HA 3,63 s; firmware KY-026/MQ-2 build 8/8 PASS (đo độ lệch mV tương đối, chưa hiệu chuẩn ppm) sẵn sàng thử vật lý trước bảo vệ; phạm vi SIMULATION/TRAINING.",
         "Hướng phát triển: Cấp phát hàng loạt, OTA ký số & chứng nhận PCCC."),
    ]
    cw, ch = 5.96, 2.58
    gx, gy = 0.31, 0.24
    for idx, (num, title_i, col, desc, road) in enumerate(items):
        cx = MX + (idx % 2) * (cw + gx)
        cy = 1.34 + (idx // 2) * (ch + gy)
        add_card(slide, cx, cy, cw, ch, accent=col, fill=CARD_BG)
        add_pill(slide, cx + 0.22, cy + 0.18, 0.56, 0.38, num, bg=CARD_DARK, fg=col, border=col, size=13.5)
        add_textbox(slide, cx + 0.88, cy + 0.16, cw - 1.06, 0.42, title_i,
                    size=15.0, color=TEXT_PRI, bold=True, valign=MSO_ANCHOR.MIDDLE, margins=(0, 0, 0, 0))
        add_textbox(slide, cx + 0.22, cy + 0.64, cw - 0.42, 1.22, desc,
                    size=13.2, color=TEXT_BODY, line_spacing=1.16, margins=(0, 0, 0, 0))
        add_rect(slide, cx + 0.22, cy + 1.92, cw - 0.44, 0.52, fill=CARD_DARK, border=BORDER_SUBTLE, rounded=True, radius=0.08)
        add_textbox(slide, cx + 0.32, cy + 1.94, cw - 0.64, 0.48, road,
                    size=12.0, color=EMERALD, bold=True, valign=MSO_ANCHOR.MIDDLE, line_spacing=1.10, margins=(0, 0, 0, 0))
    add_notes(slide, "TV4 (20s) — Câu hỏi 4C: Thừa nhận trung thực 4 hạn chế còn lại sau Tier-2 v2 rồi chuyển ngay sang phần Demo sống 5+ thiết bị.")


def build_slide_17(prs: Presentation, total: int):
    slide = prs.slides.add_slide(prs.slide_layouts[6])
    set_slide_bg(slide, BG_HERO)
    add_rect(slide, 0, 0, SLIDE_W, 0.07, fill=EMERALD)

    add_textbox(slide, MX, 0.32, 9.20, 0.56, "Kết luận: 3 Trụ cột Hoàn thiện AEGIS-EBS",
                size=28.0, color=TEXT_PRI, bold=True, margins=(0, 0, 0, 0))
    add_pill(slide, SLIDE_W - MX - 2.40, 0.36, 2.40, 0.44, "KẾT LUẬN", PILL_EMERALD_BG, EMERALD, size=13.0)
    add_textbox(slide, MX, 0.92, UW, 0.38,
                "Hội tụ trọn vẹn 70% Nền tảng Lập trình mạng CMP180 và 30% Hoàn thiện thực tế chuẩn Tier-2 v2.",
                size=14.8, color=TEXT_MUTED, margins=(0, 0, 0, 0))

    pillars = [
        ("70% NỀN TẢNG LTM", CYAN,
         "• Tự thiết kế & cài đặt trọn vẹn EBSP/2.0 (40 loại thông điệp) trên TCP/TLS 1.3.\n\n"
         "• Phủ đủ Bài 1 → Bài 9: Active-Standby HA :9448 (haEpoch + PG lock), TLS RMI :9446, TLS AlertArchive :9449 (JEP 290), UDP nonce & Scoped Multicast trung thực."),
        ("30% HOÀN THIỆN TIER-2 v2", EMERALD,
         "• 730 / 730 test tự động PASS (618 Java · 68 Web · 25 Py · 19 Flutter) + 8/8 firmware ESP32-S3.\n\n"
         "• 500/500 ACK (0 retry) · HA failover 1,99 s / ESP32 3,63 s · PostgreSQL 18.3 · Tamper-Check · CAP 1.2 XML-DSig · 3D Twin Eco GPU (0 console error)."),
        ("ỨNG DỤNG THỰC TẾ", ORANGE,
         "• 100% LAN offline đa thiết bị thật: macOS, Windows (.exe), Android (.apk), Web 3D & ESP32-S3.\n\n"
         "• Vận hành thường nhật (9 SOP + Facility Report) đến vòng khép kín HITL KY-026/MQ-2 → Escalate → Roll-Call → All-Clear → Biên bản Hậu kiểm PDF/CSV."),
    ]
    pw = (UW - 2 * 0.28) / 3.0
    for idx, (ptitle, col, pbody) in enumerate(pillars):
        px = MX + idx * (pw + 0.28)
        add_card(slide, px, 1.50, pw, 3.88, accent=col, fill=CARD_BG, top_bar=True)
        add_textbox(slide, px + 0.22, 1.72, pw - 0.44, 0.42, ptitle,
                    size=16.5, color=col, bold=True, align=PP_ALIGN.CENTER, margins=(0, 0, 0, 0))
        add_textbox(slide, px + 0.22, 2.24, pw - 0.44, 3.00, pbody,
                    size=14.2, color=TEXT_BODY, line_spacing=1.22, margins=(0, 0, 0, 0))

    # Prominent CTA Banner
    add_rect(slide, MX + 1.60, 5.66, UW - 3.20, 0.94, fill=PILL_ORANGE_BG, border=ORANGE, border_pt=1.8, rounded=True, radius=0.25)
    add_textbox(slide, MX + 1.80, 5.72, UW - 3.60, 0.48,
                "Em xin cảm ơn và kính mời Hội đồng đặt câu hỏi!",
                size=21.0, color=TEXT_PRI, bold=True, align=PP_ALIGN.CENTER, valign=MSO_ANCHOR.MIDDLE, margins=(0, 0, 0, 0))
    add_textbox(slide, MX + 1.80, 6.20, UW - 3.60, 0.34,
                "Nhóm AEGIS-EBS · CMP180 HUTECH · SIMULATION/TRAINING · Sẵn sàng Hỏi – Đáp (Phụ lục 2, 8–12)",
                size=12.0, color=AMBER, align=PP_ALIGN.CENTER, valign=MSO_ANCHOR.MIDDLE, margins=(0, 0, 0, 0))

    add_rect(slide, MX, 6.95, UW, 0.015, fill=DIVIDER_COL)
    add_textbox(slide, MX, 7.01, 10.60, 0.34,
                "TV4 · Kết luận (12:30–13:00 · 0,5 phút cuối)  |  Chuyển sang Hỏi – Đáp & Đòn chốt Q&A HA kill -9",
                size=11.0, color=TEXT_FOOT, valign=MSO_ANCHOR.MIDDLE, margins=(0, 0, 0, 0))
    add_textbox(slide, SLIDE_W - MX - 1.10, 7.01, 1.10, 0.34, f"17 / {total:02d}",
                size=11.5, color=EMERALD, bold=True, align=PP_ALIGN.RIGHT, valign=MSO_ANCHOR.MIDDLE, margins=(0, 0, 0, 0))
    add_notes(slide, "TV4 (30s): Kết luận 3 trụ cột rồi mời Hội đồng đặt câu hỏi. Nhảy trực tiếp Slide 2, 8–12 khi vấn đáp.")


def build_slide_18(prs: Presentation, total: int):
    slide = prs.slides.add_slide(prs.slide_layouts[6])
    add_chrome(
        slide, 18, total,
        "Dự phòng: Sổ tay Lệnh Demo 5+ Thiết bị & Tier-2 HA",
        "Bảng tra nhanh cho 4 thành viên khi vận hành trực tiếp 1 MacBook + 2–3 Windows + 1–2 Android + 1 ESP32-S3 (KY-026/MQ-2).",
        "DỰ PHÒNG DEMO", PILL_TEAL_BG, TEAL, TEAL,
        "TV1–TV4 · [Dự phòng Demo] — Sổ tay thao tác nhanh (docs/guides/DEMO-DEFENSE-ECOSYSTEM.md)",
    )

    bw = (UW - 0.28) / 2.0
    # Left Card: Setup & Multi-OS Launch
    add_card(slide, MX, 1.32, bw, 5.46, accent=CYAN, fill=CARD_BG, top_bar=True)
    add_textbox(slide, MX + 0.22, 1.48, bw - 0.36, 0.34,
                "KHỞI CHẠY 5+ THIẾT BỊ & PRE-FLIGHT 6 ĐÈN XANH",
                size=14.2, color=CYAN, bold=True, margins=(0, 0, 0, 0))

    left_blocks = [
        ("1. MacBook Host (TV1) — Zero-CLI & Pre-Flight 6 đèn:",
         "./run demo reset DEV-A-F05-A-02 DEV-A-F05-B-01 \\\n"
         "  DEV-A-F05-C-01 DEV-A-F07-A-01\n"
         "./run app   # Pre-Flight 6 đèn + tự --reissue-server"),
        ("2. Windows 1–3 & Android (TV2, TV3, TV4):",
         "Tải .zip / .apk từ release-apps.yml (hoặc build-windows-app.ps1)\n"
         "Quét QR IP Server → Test kết nối 4 bước (4/4 xanh)"),
        ("3. ESP32-S3 + KY-026/MQ-2 (TV3):",
         "Cắm cổng COM (DEV-A-F05-A-02) · chờ 15s hiệu chuẩn MQ-2\n"
         "KY-026 GPIO 14/2 · MQ-2 GPIO 1 → TFT TRUC TUYEN"),
    ]
    cy = 1.90
    for hdr, cmd in left_blocks:
        add_textbox(slide, MX + 0.22, cy, bw - 0.36, 0.30, hdr, size=13.0, color=TEXT_PRI, bold=True, margins=(0, 0, 0, 0))
        add_rect(slide, MX + 0.22, cy + 0.32, bw - 0.44, 1.06, fill=BG_HERO, border=BORDER_SUBTLE, rounded=True, radius=0.05)
        add_textbox(slide, MX + 0.32, cy + 0.40, bw - 0.64, 0.92, cmd,
                    size=10.6, color=EMERALD, font=FONT_MONO, line_spacing=1.20, margins=(0, 0, 0, 0))
        cy += 1.54

    # Right Card: 4 Live Demo Scenes + Q&A Killers
    rx = MX + bw + 0.28
    add_card(slide, rx, 1.32, bw, 5.46, accent=ORANGE, fill=CARD_BG, top_bar=True)
    add_textbox(slide, rx + 0.22, 1.48, bw - 0.36, 0.34,
                "4 CẢNH DEMO LIÊN HOÀN (7,0 PHÚT) + Q&A HA",
                size=14.2, color=ORANGE, bold=True, margins=(0, 0, 0, 0))
    add_rich_bullets(
        slide, rx + 0.22, 1.90, bw - 0.36, 3.34,
        [
            ("Cảnh 1 (1,0p · Zero-CLI): ", "AEGIS-EBS.app bấm Pre-Flight 6 đèn xanh (Hotspot + --reissue-server) → Web 3D ONLINE."),
            ("Cảnh 2 (1,5p · Facility Report): ", "Mobile báo hộ F06-A NET_OUTAGE → Win 1 IN_PROGRESS→RESOLVED → đẩy REPORT_UPDATE."),
            ("Cảnh 3 (3,0p · KY-026 → Hậu kiểm): ", "ESP32 Pre-Alarm + SOS → 1-chạm CRITICAL T5 → Mute 30s, Win 3 T7 im → ACK → ALL-CLEAR → HTML/CSV."),
            ("Cảnh 4 (1,5p · Phòng thủ & LTM): ", "floor7 RBAC · Khóa cắt 3,5 ms · ./run demo tamper-check (seq=6) · ./run rmi · ./run archive · /cap/{id}.xml."),
        ],
        size=12.8, lead_color=AMBER, body_color=TEXT_BODY, bullet="▸ ", bullet_color=ORANGE, space_after=6.0, line_spacing=1.16,
    )
    add_rect(slide, rx + 0.22, 5.38, bw - 0.44, 1.24, fill=PILL_PURPLE_BG, border=PURPLE, border_pt=1.2, rounded=True, radius=0.06)
    add_textbox(slide, rx + 0.32, 5.46, bw - 0.64, 0.28,
                "ĐÒN CHỐT Q&A: ACTIVE-STANDBY HA KILL -9", size=12.8, color=PURPLE, bold=True, margins=(0, 0, 0, 0))
    add_textbox(slide, rx + 0.32, 5.76, bw - 0.64, 0.80,
                "./run ha-primary --ha-failover-ms 2500\n"
                ".\\run.cmd ha-standby <IP-Mac>:9448 --lan-status ...\n"
                "pkill -9 -f ServerMain → haEpoch 1→2 (0 mất tin!)",
                size=10.6, color=TEXT_PRI, font=FONT_MONO, line_spacing=1.18, margins=(0, 0, 0, 0))
    add_notes(slide, "Dự phòng Demo: Dùng làm bảng lệnh kiểm tra nhanh khi chạy trực tiếp trên hội trường.")


def build_slides(output_pptx: Path = OUTPUT_PPTX):
    prs = Presentation()
    prs.slide_width = Inches(SLIDE_W)
    prs.slide_height = Inches(SLIDE_H)

    builders = [
        build_slide_01,
        build_slide_02,
        build_slide_03,
        build_slide_04,
        build_slide_05,
        build_slide_06,
        build_slide_07,
        build_slide_08,
        build_slide_09,
        build_slide_10,
        build_slide_11,
        build_slide_12,
        build_slide_13,
        build_slide_14,
        build_slide_15,
        build_slide_16,
        build_slide_17,
        build_slide_18,
    ]
    total = len(builders)
    for fn in builders:
        fn(prs, total)

    output_pptx.parent.mkdir(parents=True, exist_ok=True)
    prs.save(str(output_pptx))
    print(f"Generated {output_pptx} ({output_pptx.stat().st_size:,} bytes) | Slides={len(prs.slides)}")


if __name__ == "__main__":
    build_slides()
