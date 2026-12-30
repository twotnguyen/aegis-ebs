#!/usr/bin/env python3
"""
Generate the redesigned Light Editorial 16:9 presentation deck: docs/report/SLIDES.pptx.

12 slides synchronized 1:1 with docs/report/SLIDES.md (verified against HEAD 5e66b29):
- Slides 1..10: 10 concise, high-contrast core slides in straight order (~5 min talk + live demo)
  1. Trang bìa (Light editorial hero + daytime 3D Digital Twin)
  2. Mô hình 1/2 — Kiến trúc Hệ thống Hybrid & 9 Cổng Mạng
  3. Mô hình 2/2 — Giao thức EBSP/2.0 & Chuẩn Kỹ thuật Mạng
  4. Chức năng 1/3 — 6 Yêu cầu Cốt lõi & Tính năng Vận hành
  5. Chức năng 2/3 — Phần cứng IoT ESP32-S3: Cảm biến & SOS 3 Giây
  6. Chức năng 3/3 — Phân quyền RBAC & Nhật ký Chống Giả mạo
  7. Kiểm chứng Thực nghiệm — Số liệu Đo thật (836 Test PASS & Benchmark)
  8. Ưu điểm Nổi bật | Nhược điểm & Hạn chế
  9. So sánh Giải pháp & Lộ trình Phát triển
  10. Lộ trình Demo Trực tiếp trên 4 Thiết bị Thật & Kết luận
- Slides 11..12: 2 focused Q&A backup slides
  11. Phụ lục Q&A: HA Failover & Multicast
  12. Phụ lục Q&A: Biên bản & Lệnh Kiểm chứng

Design system:
- Bright, projector-ready Light Editorial palette (#F8FAFC canvas, #FFFFFF flat hairline cards)
- Deep Ink Navy (#0F172A) titles, Charcoal (#334155) body, Muted Slate (#64748B) metadata
- Refined Ocean Blue (#0369A1) & Teal (#0F766E) brand accents; Emerald / Crimson / Amber semantic accents
- Zero default PowerPoint drop shadows, low text density, full talking points in Speaker Notes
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
MX = 0.60
UW = SLIDE_W - 2 * MX  # 12.133"
TOTAL_SLIDES = 12

# ---------------------------------------------------------------------------
# Light Editorial Token System
# ---------------------------------------------------------------------------
CANVAS = RGBColor(0xF8, 0xFA, 0xFC)       # Crisp warm-cool alabaster
SURFACE = RGBColor(0xFF, 0xFF, 0xFF)      # Pure white elevated cards
SURFACE_ALT = RGBColor(0xF1, 0xF5, 0xF9)  # Soft slate secondary block
SURFACE_CODE = RGBColor(0x1E, 0x29, 0x3B) # High-contrast dark slate for CLI/frame

BORDER = RGBColor(0xE2, 0xE8, 0xF0)       # Hairline border
BORDER_MID = RGBColor(0xCB, 0xD5, 0xE1)   # Medium bezel / card frame
DIVIDER = RGBColor(0xE2, 0xE8, 0xF0)

INK = RGBColor(0x0F, 0x17, 0x2A)          # Deep ink navy titles
BODY = RGBColor(0x33, 0x41, 0x55)         # Dark charcoal body text
MUTED = RGBColor(0x64, 0x74, 0x8B)        # Muted slate labels / footers
WHITE = RGBColor(0xFF, 0xFF, 0xFF)
CODE_MINT = RGBColor(0x6E, 0xE7, 0xB7)

# Primary Brand Accents
OCEAN = RGBColor(0x03, 0x69, 0xA1)
OCEAN_SOFT = RGBColor(0xE0, 0xF2, 0xFE)
OCEAN_BD = RGBColor(0xBA, 0xE6, 0xFD)

TEAL = RGBColor(0x0F, 0x76, 0x6E)
TEAL_SOFT = RGBColor(0xCC, 0xFB, 0xF1)
TEAL_BD = RGBColor(0x99, 0xF6, 0xE4)

# Semantic Accents (used with discipline)
EMERALD = RGBColor(0x05, 0x96, 0x69)
EMERALD_SOFT = RGBColor(0xEC, 0xFD, 0xF5)
EMERALD_BD = RGBColor(0xA7, 0xF3, 0xD0)

CRIMSON = RGBColor(0xDC, 0x26, 0x26)
CRIMSON_SOFT = RGBColor(0xFE, 0xF2, 0xF2)
CRIMSON_BD = RGBColor(0xFE, 0xCA, 0xCA)

AMBER = RGBColor(0xD9, 0x77, 0x06)
AMBER_SOFT = RGBColor(0xFF, 0xFB, 0xEB)
AMBER_BD = RGBColor(0xFD, 0xE6, 0x8A)

FONT_SANS = "Arial"
FONT_MONO = "Courier New"


# ---------------------------------------------------------------------------
# Primitives
# ---------------------------------------------------------------------------

def _disable_shadow(shape):
    """Strip default theme shadow (effectRef idx=2) so LibreOffice/PPT renders flat crisp shapes."""
    shape.shadow.inherit = False
    sp = shape._element
    style = sp.find(qn("p:style"))
    if style is not None:
        eff_ref = style.find(qn("a:effectRef"))
        if eff_ref is not None:
            eff_ref.set("idx", "0")
    spPr = sp.find(qn("p:spPr"))
    if spPr is not None:
        for old in spPr.findall(qn("a:effectLst")):
            spPr.remove(old)
        spPr.append(OxmlElement("a:effectLst"))


def set_bg(slide, color: RGBColor = CANVAS):
    fill = slide.background.fill
    fill.solid()
    fill.fore_color.rgb = color


def add_notes(slide, text: str):
    slide.notes_slide.notes_text_frame.text = text.strip()


def add_rect(
    slide, x: float, y: float, w: float, h: float,
    fill: Optional[RGBColor] = None, border: Optional[RGBColor] = None,
    border_pt: float = 1.0, rounded: bool = False, radius: float = 0.05,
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
    _disable_shadow(sh)
    return sh


def add_textbox(
    slide, x: float, y: float, w: float, h: float,
    text: str = "", size: float = 14.0, color: RGBColor = BODY,
    bold: bool = False, align: PP_ALIGN = PP_ALIGN.LEFT,
    valign: MSO_ANCHOR = MSO_ANCHOR.TOP, font: str = FONT_SANS,
    line_spacing: float = 1.24,
):
    tb = slide.shapes.add_textbox(Inches(x), Inches(y), Inches(w), Inches(h))
    tf = tb.text_frame
    tf.word_wrap = True
    tf.vertical_anchor = valign
    tf.margin_left = Inches(0.03)
    tf.margin_right = Inches(0.03)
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
    items: Sequence[Tuple[str, str]], size: float = 13.5,
    marker_color: RGBColor = OCEAN, lead_color: RGBColor = INK,
    body_color: RGBColor = BODY, space_after: float = 8.0,
    line_spacing: float = 1.24, marker: str = "▪ ",
):
    tb = slide.shapes.add_textbox(Inches(x), Inches(y), Inches(w), Inches(h))
    tf = tb.text_frame
    tf.word_wrap = True
    tf.vertical_anchor = MSO_ANCHOR.TOP
    tf.margin_left = Inches(0.03)
    tf.margin_right = Inches(0.03)
    tf.margin_top = Inches(0.02)
    tf.margin_bottom = Inches(0.02)
    for idx, (lead, body) in enumerate(items):
        p = tf.paragraphs[0] if idx == 0 else tf.add_paragraph()
        p.space_after = Pt(space_after)
        p.line_spacing = line_spacing
        if marker:
            rm = p.add_run()
            rm.text = marker
            rm.font.name = FONT_SANS
            rm.font.size = Pt(size)
            rm.font.bold = True
            rm.font.color.rgb = marker_color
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
    text: str, bg: RGBColor, fg: RGBColor,
    border: Optional[RGBColor] = None, size: float = 11.5, bold: bool = True,
):
    sh = add_rect(
        slide, x, y, w, h,
        fill=bg, border=(border if border is not None else fg),
        border_pt=0.9, rounded=True, radius=0.45,
    )
    tf = sh.text_frame
    tf.word_wrap = False
    tf.vertical_anchor = MSO_ANCHOR.MIDDLE
    tf.margin_left = Inches(0.06)
    tf.margin_right = Inches(0.06)
    tf.margin_top = Inches(0.01)
    tf.margin_bottom = Inches(0.01)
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
    accent: Optional[RGBColor] = None, fill: RGBColor = SURFACE,
    border: RGBColor = BORDER, top_bar: bool = False,
    border_pt: float = 1.0, radius: float = 0.04,
):
    add_rect(slide, x, y, w, h, fill=fill, border=border, border_pt=border_pt, rounded=True, radius=radius)
    if accent is not None:
        corner = min(w, h) * radius
        if top_bar:
            inset = max(0.10, corner * 1.05)
            add_rect(slide, x + inset, y + 0.015, w - 2 * inset, 0.055, fill=accent)
        else:
            inset = max(0.10, corner * 1.05)
            add_rect(slide, x + 0.015, y + inset, 0.06, h - 2 * inset, fill=accent)


def add_framed_image(
    slide, img_path: Path, x: float, y: float, w: float, h: float,
    caption: str = "", border: RGBColor = BORDER_MID,
    mat_fill: RGBColor = SURFACE,
):
    add_rect(slide, x, y, w, h, fill=mat_fill, border=border, border_pt=1.25, rounded=True, radius=0.03)
    cap_h = 0.42 if caption else 0.10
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
        add_rect(slide, x + 0.12, y + h - cap_h, w - 0.24, 0.012, fill=DIVIDER)
        add_textbox(
            slide, x + 0.12, y + h - cap_h + 0.03, w - 0.24, cap_h - 0.05,
            caption, size=11.0, color=MUTED, align=PP_ALIGN.CENTER, valign=MSO_ANCHOR.MIDDLE,
        )


def set_cell_border(cell, color_hex: str = "E2E8F0", sz: str = "6350"):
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
    col_widths: Sequence[float], header_size: float = 13.5,
    body_size: float = 13.2, highlight_col: Optional[int] = None,
    bold_cols: Sequence[int] = (0,),
):
    tbl = slide.shapes.add_table(len(rows) + 1, len(headers), Inches(x), Inches(y), Inches(w), Inches(h)).table
    for ci, cw in enumerate(col_widths):
        tbl.columns[ci].width = Inches(cw)

    for ci, h_txt in enumerate(headers):
        cell = tbl.cell(0, ci)
        cell.fill.solid()
        cell.fill.fore_color.rgb = TEAL if ci == highlight_col else INK
        cell.vertical_anchor = MSO_ANCHOR.MIDDLE
        cell.margin_left = Inches(0.12)
        cell.margin_right = Inches(0.10)
        cell.margin_top = Inches(0.06)
        cell.margin_bottom = Inches(0.06)
        set_cell_border(cell, "CBD5E1")
        p = cell.text_frame.paragraphs[0]
        r = p.add_run()
        r.text = h_txt
        r.font.name = FONT_SANS
        r.font.size = Pt(header_size)
        r.font.bold = True
        r.font.color.rgb = WHITE

    for ri, row in enumerate(rows):
        for ci, val in enumerate(row):
            cell = tbl.cell(ri + 1, ci)
            cell.fill.solid()
            if ci == highlight_col:
                cell.fill.fore_color.rgb = EMERALD_SOFT if ri % 2 == 0 else RGBColor(0xD1, 0xFA, 0xE5)
            else:
                cell.fill.fore_color.rgb = SURFACE if ri % 2 == 0 else SURFACE_ALT
            cell.vertical_anchor = MSO_ANCHOR.MIDDLE
            cell.margin_left = Inches(0.12)
            cell.margin_right = Inches(0.10)
            cell.margin_top = Inches(0.05)
            cell.margin_bottom = Inches(0.05)
            set_cell_border(cell, "E2E8F0")
            p = cell.text_frame.paragraphs[0]
            p.line_spacing = 1.18
            r = p.add_run()
            r.text = val
            r.font.name = FONT_SANS
            r.font.size = Pt(body_size)
            r.font.bold = (ci in bold_cols) or (ci == highlight_col)
            if ci == highlight_col:
                r.font.color.rgb = TEAL
            elif ci in bold_cols:
                r.font.color.rgb = INK
            else:
                r.font.color.rgb = BODY
    return tbl


def add_header(
    slide, title: str, subtitle: str,
    section: str, accent: RGBColor, soft_bg: RGBColor, soft_bd: RGBColor,
    slide_no: int,
):
    set_bg(slide, CANVAS)
    add_rect(slide, 0, 0, SLIDE_W, 0.06, fill=accent)

    # Single-line crisp title + right section badge
    add_textbox(slide, MX, 0.28, 9.65, 0.50, title, size=26.0, color=INK, bold=True)
    add_pill(slide, SLIDE_W - MX - 2.30, 0.34, 2.30, 0.38, section, soft_bg, accent, border=soft_bd, size=11.0)
    add_textbox(slide, MX, 0.84, UW, 0.34, subtitle, size=13.5, color=MUTED)
    add_rect(slide, MX, 1.24, UW, 0.014, fill=DIVIDER)

    # Clean light footer
    add_rect(slide, MX, 7.02, UW, 0.014, fill=DIVIDER)
    add_textbox(
        slide, MX, 7.08, 9.6, 0.28,
        "AEGIS-EBS  |  Hệ thống Phát Thông báo Khẩn cấp LAN  |  SIMULATION / TRAINING ONLY",
        size=10.0, color=MUTED,
    )
    add_textbox(
        slide, SLIDE_W - MX - 1.2, 7.08, 1.2, 0.28,
        f"{slide_no:02d} / {TOTAL_SLIDES:02d}", size=10.5, color=INK, bold=True, align=PP_ALIGN.RIGHT,
    )


# ---------------------------------------------------------------------------
# Slide 1 — Trang bìa (Light Editorial Hero)
# ---------------------------------------------------------------------------

def slide_01_cover(prs):
    s = prs.slides.add_slide(prs.slide_layouts[6])
    set_bg(s, CANVAS)
    add_rect(s, 0, 0, SLIDE_W, 0.08, fill=OCEAN)

    # Left Editorial Column
    add_pill(s, MX, 0.56, 3.60, 0.36, "Đồ án Lập trình Mạng · HUTECH", OCEAN_SOFT, OCEAN, border=OCEAN_BD, size=11.5)
    add_textbox(s, MX, 1.08, 5.90, 0.84, "AEGIS-EBS", size=46.0, color=INK, bold=True)
    add_textbox(
        s, MX, 1.98, 5.95, 0.96,
        "Hệ thống Phát Thông báo Khẩn cấp\n& Điều hành An toàn Tòa nhà",
        size=21.0, color=OCEAN, bold=True, line_spacing=1.24,
    )
    add_textbox(
        s, MX, 3.04, 5.95, 0.42,
        "Client–Server 100% LAN Offline · Đa nền tảng & ESP32-S3",
        size=13.2, color=BODY,
    )

    # Hairline-separated editorial metric strip
    add_rect(s, MX, 3.66, 5.90, 0.015, fill=BORDER_MID)
    stats = [
        ("836", "Test PASS (0 lỗi)", EMERALD),
        ("100%", "LAN Offline + HA", OCEAN),
        ("40 + 1", "Phòng & ESP32-S3", TEAL),
    ]
    sw = 1.96
    for idx, (val, lbl, col) in enumerate(stats):
        sx = MX + idx * sw
        if idx > 0:
            add_rect(s, sx - 0.04, 3.80, 0.012, 0.78, fill=BORDER_MID)
        add_textbox(s, sx + 0.04, 3.74, sw - 0.12, 0.48, val, size=28.0, color=col, bold=True)
        add_textbox(s, sx + 0.04, 4.26, sw - 0.12, 0.34, lbl, size=12.0, color=MUTED, bold=True)
    add_rect(s, MX, 4.68, 5.90, 0.015, fill=BORDER_MID)

    # Clean 2-column Team Card (zero awkward wrapping)
    add_card(s, MX, 4.92, 5.90, 1.80, accent=OCEAN, fill=SURFACE, border=BORDER)
    add_textbox(s, MX + 0.22, 5.04, 5.50, 0.32, "GVHD: ThS. Nguyễn Văn Cẩn  |  Nhóm AEGIS-EBS", size=13.5, color=OCEAN, bold=True)
    add_textbox(
        s, MX + 0.22, 5.44, 2.75, 1.15,
        "• Nguyễn Ngọc Tình\n   2380614851\n• Nguyễn Hoàng Tùng\n   2380602485",
        size=12.2, color=BODY, line_spacing=1.22,
    )
    add_textbox(
        s, MX + 3.04, 5.44, 2.70, 1.15,
        "• Bùi Thanh Long Ẩn\n   2380600103\n• Võ Thành Đông\n   2380600518",
        size=12.2, color=BODY, line_spacing=1.22,
    )

    # Right Hero Gallery Frame (hugging 16:10 image proportion cleanly)
    add_framed_image(
        s, IMG_TWIN_V2, 6.80, 1.12, 5.93, 4.52,
        caption="Web 3D Digital Twin · 40 khu vực · Tầng 5 báo động từ cảm biến KY-026 thật",
        border=BORDER_MID, mat_fill=SURFACE,
    )
    # Compact real-device legend strip beneath the hero image
    add_card(s, 6.80, 5.80, 5.93, 0.92, accent=TEAL, fill=SURFACE, border=BORDER)
    add_textbox(s, 7.02, 5.90, 5.52, 0.28, "Hệ sinh thái Vận hành Thực tế", size=12.8, color=TEAL, bold=True)
    add_textbox(
        s, 7.02, 6.20, 5.52, 0.42,
        "Mac NOC + 3D Twin · Server Java 24 (26 bảng) · Win · Android · ESP32-S3",
        size=11.6, color=BODY,
    )

    # Subtle academic notice
    add_rect(s, MX, 6.96, UW, 0.014, fill=DIVIDER)
    add_textbox(
        s, MX, 7.03, 9.8, 0.30,
        "SIMULATION / TRAINING ONLY — Đồ án mô phỏng học thuật, không thay thế tủ PCCC chứng nhận công nghiệp.",
        size=10.5, color=AMBER, bold=True,
    )
    add_textbox(s, SLIDE_W - MX - 1.2, 7.03, 1.2, 0.30, f"01 / {TOTAL_SLIDES:02d}", size=10.5, color=INK, bold=True, align=PP_ALIGN.RIGHT)

    add_notes(s, """
[Slide 1 — Mở đầu (25 giây)]
- Kính chào Hội đồng. Nhóm AEGIS-EBS xin trình bày hệ thống phát thông báo khẩn cấp và điều hành an toàn tòa nhà hoạt động 100% trong mạng LAN nội bộ.
- Hệ thống kết nối đồng thời ứng dụng điều hành macOS/3D Digital Twin, máy trạm Windows, điện thoại Android, trình duyệt đa tab và mạch phần cứng ESP32-S3 gắn cảm biến lửa/khí gas thật.
- Lưu ý học thuật: hệ thống phục vụ mô phỏng và huấn luyện (SIMULATION / TRAINING ONLY). Phần trình bày gồm 10 slide trọng tâm về Mô hình, Chức năng, Ưu/Nhược điểm và kết thúc bằng demo trực tiếp trên 4 thiết bị thật.
""")


# ---------------------------------------------------------------------------
# Slide 2 — MÔ HÌNH 1/2: Kiến trúc Tổng thể & 9 Cổng Mạng
# ---------------------------------------------------------------------------

def slide_02_model_architecture(prs):
    s = prs.slides.add_slide(prs.slide_layouts[6])
    add_header(
        s,
        "Mô hình Kiến trúc Hệ thống (Client–Server Hybrid)",
        "100% LAN Offline · Một lõi Java 24 kết nối 40 máy trạm văn phòng & phần cứng ESP32-S3",
        "Mô hình · Kiến trúc", OCEAN, OCEAN_SOFT, OCEAN_BD, 2,
    )

    col_y, col_h = 1.44, 4.18
    w_l, w_m, w_r = 3.60, 4.21, 3.60
    x_l = MX
    x_m = x_l + w_l + 0.36
    x_r = x_m + w_m + 0.36

    add_textbox(s, x_l + w_l + 0.01, 3.28, 0.34, 0.44, "⇄", size=22.0, color=OCEAN, bold=True, align=PP_ALIGN.CENTER)
    add_textbox(s, x_m + w_m + 0.01, 3.28, 0.34, 0.44, "⇄", size=22.0, color=TEAL, bold=True, align=PP_ALIGN.CENTER)

    # Tier 1: NOC
    add_card(s, x_l, col_y, w_l, col_h, accent=OCEAN, fill=SURFACE, border=BORDER, top_bar=True)
    add_textbox(s, x_l + 0.20, col_y + 0.18, w_l - 0.40, 0.34, "1. Trung tâm Điều hành (NOC)", size=14.5, color=OCEAN, bold=True)
    for i, (t, d) in enumerate([
        ("MacBook AEGIS-EBS.app", "Flutter 3 chế độ · Bản đồ 2D 40 khu\nTab Audit riêng · Pre-Flight 6 đèn"),
        ("Web 3D Digital Twin", "Three.js (:5173) · Eco GPU 40 khu\nNhận delta WebSocket status/1"),
        ("Web NOC & Xuất Biên bản", "Điều hành qua REST Bearer (:9445)\nXuất Roll-Call HTML/PDF & CSV"),
    ]):
        by = col_y + 0.64 + i * 1.14
        add_card(s, x_l + 0.18, by, w_l - 0.36, 1.00, fill=SURFACE_ALT, border=BORDER)
        add_textbox(s, x_l + 0.30, by + 0.10, w_l - 0.60, 0.28, t, size=13.6, color=INK, bold=True)
        add_textbox(s, x_l + 0.30, by + 0.42, w_l - 0.60, 0.50, d, size=12.0, color=BODY, line_spacing=1.22)

    # Tier 2: Core Java 24
    add_card(s, x_m, col_y, w_m, col_h, accent=TEAL, fill=SURFACE, border=TEAL_BD, top_bar=True, border_pt=1.3)
    add_textbox(s, x_m + 0.20, col_y + 0.18, w_m - 0.40, 0.34, "2. Máy chủ Lõi Java 24 (aegis-server)", size=14.5, color=TEAL, bold=True)
    for i, (t, d, c) in enumerate([
        ("Xử lý Đồng thời & Ưu tiên", "Java 24 Virtual Threads · 4-Shard Fanout\nPriorityScheduler chống đói + Retry", OCEAN),
        ("CSDL Hybrid đúng 26 Bảng", "SQLite WAL (Edge, 0 Docker) hoặc\nPostgreSQL 18.3 + HikariCP (Enterprise)", TEAL),
        ("Dự phòng Active-Standby HA", "TLS Replication :9448 · VACUUM INTO\nhaEpoch đơn điệu + PG advisory lock", EMERALD),
    ]):
        by = col_y + 0.64 + i * 1.14
        add_card(s, x_m + 0.18, by, w_m - 0.36, 1.00, accent=c, fill=SURFACE_ALT, border=BORDER)
        add_textbox(s, x_m + 0.34, by + 0.10, w_m - 0.64, 0.28, t, size=13.6, color=c, bold=True)
        add_textbox(s, x_m + 0.34, by + 0.42, w_m - 0.64, 0.50, d, size=12.0, color=BODY, line_spacing=1.22)

    # Tier 3: Real Devices
    add_card(s, x_r, col_y, w_r, col_h, accent=EMERALD, fill=SURFACE, border=BORDER, top_bar=True)
    add_textbox(s, x_r + 0.20, col_y + 0.18, w_r - 0.40, 0.34, "3. Thiết bị Thật (40 Phòng + IoT)", size=14.5, color=EMERALD, bold=True)
    for i, (t, d) in enumerate([
        ("Windows & Android App", "TLS 1.3 Pin CA · Popup toàn màn hình\nWin32 mutex chống trùng · SQLite"),
        ("Web Client đa tab", "Chrome / Mobile qua /device WS\nLưu lịch sử offline bằng IndexedDB"),
        ("ESP32-S3 Beacon v2.3.1", "Cảm biến Lửa KY-026 · Gas MQ-2\nNút SOS 3s · TFT · Còi · LittleFS"),
    ]):
        by = col_y + 0.64 + i * 1.14
        add_card(s, x_r + 0.18, by, w_r - 0.36, 1.00, fill=SURFACE_ALT, border=BORDER)
        add_textbox(s, x_r + 0.30, by + 0.10, w_r - 0.60, 0.28, t, size=13.6, color=INK, bold=True)
        add_textbox(s, x_r + 0.30, by + 0.42, w_r - 0.60, 0.50, d, size=12.0, color=BODY, line_spacing=1.22)

    # Bottom 9-Port Map Strip (clean, spacious, zero wrap overflow)
    add_card(s, MX, 5.80, UW, 1.04, accent=OCEAN, fill=SURFACE, border=BORDER_MID)
    add_textbox(s, MX + 0.22, 5.88, UW - 0.44, 0.28, "9 Cổng Mạng Tập trung trên 1 Tiến trình Server:", size=13.0, color=OCEAN, bold=True)
    add_textbox(
        s, MX + 0.22, 6.20, UW - 0.44, 0.56,
        "TCP/TLS:  :9443 EBSP/2.0 (TLS 1.3/mTLS)  ·  :9444 WS status/1  ·  :9445 WebBridge  ·  :9446 TLS RMI  ·  :9447 Health/CAP  ·  :9448 HA  ·  :9449 Archive\n"
        "UDP LAN:  :9999 Auto-Discovery (chống giả bằng Nonce Echo)  ·  239.10.10.10:9998 Scoped Ed25519 Multicast Hint (tự fallback unicast)",
        size=11.4, color=BODY, line_spacing=1.32,
    )

    add_notes(s, """
[Slide 2 — Mô hình Kiến trúc Hệ thống (45 giây)]
- AEGIS-EBS vận hành theo mô hình Client–Server tập trung 100% trong mạng LAN, gồm 3 lớp rõ ràng:
  1. Lớp Điều hành (NOC): ứng dụng macOS native Flutter có bản đồ 2D 40 phòng, tab Nhật ký Audit riêng, kèm Web 3D Digital Twin qua cổng WebBridgeServer :9445.
  2. Lớp Máy chủ Lõi Java 24: gom gọn 9 cổng mạng vào một tiến trình, dùng Virtual Threads và 4-Shard Fanout, hỗ trợ linh hoạt 2 chế độ CSDL đồng nhất đúng 26 bảng: SQLite WAL (không cần Docker) và PostgreSQL 18.3 + HikariCP (doanh nghiệp).
  3. Lớp Thiết bị thật (mặc định 41 thiết bị khi sạch DB): 40 máy trạm (Windows có Win32 mutex chống mở trùng, Android, Web đa tab) và 1 bo mạch ESP32-S3-N16R8 tại phòng kỹ thuật Tầng 5 (F05-A).
""")


# ---------------------------------------------------------------------------
# Slide 3 — MÔ HÌNH 2/2: Giao thức EBSP/2.0 & Chuẩn Kỹ thuật Mạng
# ---------------------------------------------------------------------------

def slide_03_model_protocols(prs):
    s = prs.slides.add_slide(prs.slide_layouts[6])
    add_header(
        s,
        "Giao thức EBSP/2.0 & Chuẩn Kỹ thuật Mạng",
        "Đóng khung nhị phân chống dính gói, mã hóa TLS 1.3 đầu-cuối và bộ chuẩn bảo mật công nghiệp",
        "Mô hình · Giao thức", TEAL, TEAL_SOFT, TEAL_BD, 3,
    )

    # Top: EBSP/2.0 Binary Wire Frame Diagram
    add_card(s, MX, 1.40, UW, 1.14, fill=SURFACE, border=BORDER_MID)
    add_textbox(s, MX + 0.22, 1.48, 9.5, 0.26, "Khung Gói tin EBSP/2.0 trên TLS 1.3 (:9443) — Dùng chung Java · Flutter/Dart · C++ ESP32", size=12.8, color=OCEAN, bold=True)
    add_rect(s, MX + 0.22, 1.82, 2.80, 0.58, fill=OCEAN, rounded=True, radius=0.10)
    add_textbox(s, MX + 0.26, 1.84, 2.72, 0.54, "4-Byte Length\n(Big-Endian)", size=12.5, color=WHITE, bold=True, align=PP_ALIGN.CENTER, valign=MSO_ANCHOR.MIDDLE, font=FONT_MONO)
    add_rect(s, MX + 3.14, 1.82, 8.76, 0.58, fill=SURFACE_CODE, rounded=True, radius=0.06)
    add_textbox(
        s, MX + 3.30, 1.84, 8.46, 0.54,
        'UTF-8 JSON <= 64 KiB (Admin <= 50 KiB): {"version":2,"type":"ALERT_PUSH","payload":{...}}',
        size=11.2, color=CODE_MINT, bold=True, valign=MSO_ANCHOR.MIDDLE, font=FONT_MONO,
    )

    # Middle: 5-Stage Reliable Delivery Pipeline
    add_textbox(s, MX, 2.66, 8.0, 0.28, "Luồng Xử lý Gói tin An toàn (5 Giai đoạn)", size=13.5, color=INK, bold=True)
    stages = [
        ("1. TLS 1.3 / mTLS", "Pin Root CA nội bộ\nNonce chống giả mạo", OCEAN),
        ("2. Wire RBAC", "Kiểm quyền từng tầng\nChặn → FORBIDDEN", CRIMSON),
        ("3. Outbox + Hash", "Lưu DB 26 bảng trước\nNối chuỗi SHA-256", TEAL),
        ("4. 4-Shard Fanout", "PriorityScheduler\nJava 24 Virtual Threads", AMBER),
        ("5. ACK / SYNC", "ACK 2 tầng · Retry 3×\nReconnect + Tombstone", EMERALD),
    ]
    sw, gap, sy = 2.21, 0.27, 3.04
    for idx, (st_t, st_d, col) in enumerate(stages):
        sx = MX + idx * (sw + gap)
        add_card(s, sx, sy, sw, 1.18, accent=col, fill=SURFACE, border=BORDER, top_bar=True)
        add_textbox(s, sx + 0.10, sy + 0.14, sw - 0.20, 0.30, st_t, size=13.4, color=col, bold=True, align=PP_ALIGN.CENTER)
        add_textbox(s, sx + 0.10, sy + 0.48, sw - 0.20, 0.60, st_d, size=12.0, color=BODY, align=PP_ALIGN.CENTER, line_spacing=1.22)
        if idx < len(stages) - 1:
            add_textbox(s, sx + sw + 0.01, sy + 0.42, gap - 0.02, 0.32, "→", size=17.0, color=MUTED, bold=True, align=PP_ALIGN.CENTER)

    # Bottom: 2x2 Embedded Standards Matrix (concise 2-line max, generous padding)
    qw = (UW - 0.28) / 2.0
    qh = 1.10
    standards = [
        ("PKI, Mật mã & Chuẩn Cảnh báo", OCEAN,
         "Internal Root CA 2 tầng · mTLS · OWASP Argon2id (19 MiB)\nCAP 1.2 XML-DSig · AuthRateLimiter · Bearer RAM-only (8h)"),
        ("Kênh Thời gian thực & Khám phá LAN", TEAL,
         "WebSocket status/1 (:9444) & /device (:9445) cho 3D Twin & Web Client\nUDP Discovery (:9999) + Nonce · Multicast Hint ký Ed25519 (:9998)"),
        ("Chịu lỗi, Lưu trữ & Chống Giả mạo", EMERALD,
         "Active-Standby HA (:9448, haEpoch) · TLS Archive JEP 290 (:9449)\nSHA-256 Audit Hash-Chain · Offline SQLite / IndexedDB / LittleFS"),
        ("Hiệu năng Phân tán & Kiểm soát Tải", AMBER,
         "4-Shard FanoutEngine + PriorityScheduler chống đói cấp thấp\nJava 24 Virtual Threads · BoundedWriterQueue đuổi slow-client"),
    ]
    for idx, (title, col, desc) in enumerate(standards):
        r, c = divmod(idx, 2)
        qx = MX + c * (qw + 0.28)
        qy = 4.46 + r * (qh + 0.18)
        add_card(s, qx, qy, qw, qh, accent=col, fill=SURFACE, border=BORDER)
        add_textbox(s, qx + 0.22, qy + 0.12, qw - 0.34, 0.28, title, size=13.6, color=col, bold=True)
        add_textbox(s, qx + 0.22, qy + 0.44, qw - 0.34, 0.56, desc, size=11.9, color=BODY, line_spacing=1.25)

    add_notes(s, """
[Slide 3 — Giao thức EBSP/2.0 & Chuẩn Kỹ thuật (45 giây)]
- Trên TCP stream, nhóm thiết kế giao thức nhị phân EBSP/2.0: 4 byte độ dài Big-Endian + thân UTF-8 JSON tối đa 64 KiB (truy vấn quản trị ép <= 50 KiB) để chống dính gói, tách gói và tràn bộ nhớ.
- Mọi lệnh phát đi qua 5 bước chuẩn: xác thực TLS 1.3 Pin CA / mTLS → kiểm quyền RBAC tại Server → ghi Transactional Outbox + băm SHA-256 → phân phối qua 4-Shard PriorityScheduler dùng Java 24 Virtual Threads → nhận ACK 2 tầng hoặc tự Retry / Reconnect SYNC.
- Hệ thống tích hợp chuẩn công nghiệp: OWASP Argon2id 19 MiB, CAP 1.2 XML-DSig, Ed25519 cho gói gợi ý Multicast, JEP 290 allow-list chống lỗ hổng deserialize trên :9449, và lưu trữ bền vững offline trên cả 3 lớp thiết bị (SQLite, IndexedDB, LittleFS).
""")


# ---------------------------------------------------------------------------
# Slide 4 — CHỨC NĂNG 1/3: 6 Chức năng Cốt lõi & Tính năng Vận hành
# ---------------------------------------------------------------------------

def slide_04_features_core(prs):
    s = prs.slides.add_slide(prs.slide_layouts[6])
    add_header(
        s,
        "Chức năng Cốt lõi & Tính năng Vận hành Thực tế",
        "Đáp ứng trọn vẹn 6 yêu cầu đề tài, tối ưu quy trình trực ban & báo cáo hậu kiểm",
        "Chức năng · Cốt lõi", OCEAN, OCEAN_SOFT, OCEAN_BD, 4,
    )

    items = [
        ("01", "Phát Đa Client · Chỉ Máy Online", OCEAN,
         "Mặc định chỉ gửi máy ONLINE; chạy song song Mac, Windows (Win32 mutex), Android, Chrome đa tab & ESP32."),
        ("02", "4 Mức Ưu tiên & 12 Mẫu Nhanh", CRIMSON,
         "CRITICAL > EMERGENCY > WARNING > INFO. 12 mẫu sẵn tự điền {scope}; cắt mặt 10.000 INFO trong 176,5 ms."),
        ("03", "ACK 2 Tầng · Roll-Call & Biên bản", EMERALD,
         "Tách ACK_RECEIVED (máy) ≠ ACK_USER (người đọc). Điểm danh realtime + Biên bản HTML/PDF & CSV có SHA-256."),
        ("04", "Retry · Reconnect SYNC · Reset Live", AMBER,
         "Retry 3s → 6s → 12s → FAILED; nối mạng tự SYNC (0,27 s) + tombstone; Reset DB xóa sạch máy trạm tức thời."),
        ("05", "Tab Nhật ký 1.000 Dòng & SHA-256", TEAL,
         "Tab Nhật ký riêng 1.000 dòng tô màu tiếng Việt dễ đọc, lọc/xuất CSV và nút Verify SHA-256 trực tiếp."),
        ("06", "Phân quyền RBAC 3 Vai trò Tầng Wire", OCEAN,
         "Ép quyền tại Server & DB (floor7 · secops · admin); báo sự cố 2 chiều nhân viên ↔ NOC · thu hồi TLS 3,5 ms."),
    ]

    cw = (UW - 0.30) / 2.0
    ch = 1.66
    for idx, (num, title, col, desc) in enumerate(items):
        r, c = divmod(idx, 2)
        x = MX + c * (cw + 0.30)
        y = 1.48 + r * (ch + 0.20)
        add_card(s, x, y, cw, ch, accent=col, fill=SURFACE, border=BORDER)
        add_pill(s, x + 0.20, y + 0.18, 0.54, 0.36, num, SURFACE_ALT, col, border=BORDER_MID, size=13.0)
        add_textbox(s, x + 0.84, y + 0.17, cw - 1.02, 0.38, title, size=15.0, color=INK, bold=True, valign=MSO_ANCHOR.MIDDLE)
        add_textbox(s, x + 0.20, y + 0.66, cw - 0.38, 0.86, desc, size=13.0, color=BODY, line_spacing=1.28)

    add_notes(s, """
[Slide 4 — 6 Chức năng Cốt lõi & Vận hành Thực tế (45 giây)]
- Toàn bộ 6 yêu cầu cốt lõi của đề tài đều được hiện thực sâu và bổ sung các chi tiết vận hành thực tế:
  1. Phát đa client mặc định nhắm đúng các thiết bị đang online (targetOnlineOnly=true), tránh kẹt hàng đợi Retry bởi máy tắt.
  2. 4 cấp ưu tiên đi kèm 12 mẫu phát nhanh giúp trực ban chỉ cần 2 cú nhấp là phát lệnh đúng ngữ cảnh.
  3. Xác nhận 2 tầng tách bạch máy nhận với người đọc, hiển thị bảng điểm danh Roll-Call và xuất biên bản hậu kiểm HTML/CSV có dấu niêm phong SHA-256.
  4. Cơ chế Retry 3s/6s/12s, Reconnect SYNC kèm tombstone và Server-authoritative DB Reset Sync giúp xóa lịch sử đồng bộ tức thời mọi máy trạm.
  5. Tab Nhật ký riêng 1.000 dòng tô màu, dễ đọc bằng tiếng Việt và có nút xác minh SHA-256 1 chạm.
  6. Phân quyền 3 vai trò thực thi nghiêm ngặt tại tầng giao thức và CSDL.
""")


# ---------------------------------------------------------------------------
# Slide 5 — CHỨC NĂNG 2/3: Phần cứng IoT ESP32-S3 (v2.3.1)
# ---------------------------------------------------------------------------

def slide_05_features_iot(prs):
    s = prs.slides.add_slide(prs.slide_layouts[6])
    add_header(
        s,
        "Phần cứng IoT ESP32-S3: Cảm biến & SOS 3 Giây",
        "Mạch thật DEV-A-F05-A-02 (v2.3.1, Tầng 5) nối TLS 1.3 — Lọc báo giả & Sơ tán tức thì",
        "Chức năng · IoT Thật", AMBER, AMBER_SOFT, AMBER_BD, 5,
    )

    fw, fgap = 2.72, 0.25

    # Flow 1: Fire KY-026 & Gas MQ-2
    add_card(s, MX, 1.40, UW, 2.02, accent=AMBER, fill=SURFACE, border=AMBER_BD, top_bar=True, border_pt=1.2)
    add_textbox(s, MX + 0.22, 1.54, 7.6, 0.32, "Luồng 1 — Cảm biến Lửa (KY-026) & Khí Gas (MQ-2)", size=15.0, color=AMBER, bold=True)
    add_pill(s, SLIDE_W - MX - 3.05, 1.54, 2.85, 0.32, "Lửa → Toàn tòa · Gas → Tầng 5", AMBER_SOFT, AMBER, border=AMBER_BD, size=10.8)

    f1_steps = [
        ("1. Lọc báo giả ≥ 5s", "Duy trì 5s liên tục tại mạch\nLoại tia lửa / khói thoảng", AMBER),
        ("2. Chờ Admin 10s / 0s", "Banner đếm ngược 10 giây\n(Hoặc đặt 0s Phát ngay)", OCEAN),
        ("3a. Hủy (Báo giả)", "Admin Hủy → Mạch xanh 3s\nVề IDLE · 0 cảnh báo phát", EMERALD),
        ("3b. Tự phát CRITICAL", "Hết 10s / Offline 12,5s\nCòi hú + LED đỏ nháy nhanh", CRIMSON),
    ]
    for idx, (ft, fd, col) in enumerate(f1_steps):
        fx = MX + 0.20 + idx * (fw + fgap)
        add_card(s, fx, 1.98, fw, 1.26, accent=col, fill=SURFACE_ALT, border=BORDER)
        add_textbox(s, fx + 0.16, 2.08, fw - 0.26, 0.30, ft, size=13.5, color=col, bold=True)
        add_textbox(s, fx + 0.16, 2.44, fw - 0.26, 0.72, fd, size=12.4, color=BODY, line_spacing=1.25)
        if idx < 2:
            add_textbox(s, fx + fw + 0.01, 2.44, fgap - 0.02, 0.32, "→", size=17.0, color=MUTED, bold=True, align=PP_ALIGN.CENTER)
        elif idx == 2:
            add_textbox(s, fx + fw + 0.01, 2.44, fgap - 0.02, 0.32, "/", size=15.0, color=MUTED, bold=True, align=PP_ALIGN.CENTER)

    # Flow 2: Physical SOS Hold 3s (v2.3.1)
    add_card(s, MX, 3.56, UW, 2.02, accent=CRIMSON, fill=SURFACE, border=CRIMSON_BD, top_bar=True, border_pt=1.2)
    add_textbox(s, MX + 0.22, 3.70, 7.6, 0.32, "Luồng 2 — Nút SOS Vật lý Giữ 3 Giây (v2.3.1)", size=15.0, color=CRIMSON, bold=True)
    add_pill(s, SLIDE_W - MX - 3.35, 3.70, 3.15, 0.32, "Khóa Đỏ · Chỉ xanh khi Admin All-Clear", CRIMSON_SOFT, CRIMSON, border=CRIMSON_BD, size=10.8)

    f2_steps = [
        ("1. Giữ nút SOS 3s", "Nút cứng GPIO 18 tại chỗ\nChạy được cả khi mất Wi-Fi", CRIMSON),
        ("2. Phát ngay (0s)", "Bỏ đếm ngược · Sơ tán\nToàn tòa (không nêu lý do)", AMBER),
        ("3. Bấm ACK tại chỗ", "Tắt còi cục bộ · LED & TFT\nvẫn giữ ĐỎ chờ phòng trực", OCEAN),
        ("4. Admin Báo xanh", "CHỈ chuyển XANH trở lại\nkhi Admin bấm All-Clear", EMERALD),
    ]
    for idx, (ft, fd, col) in enumerate(f2_steps):
        fx = MX + 0.20 + idx * (fw + fgap)
        add_card(s, fx, 4.14, fw, 1.26, accent=col, fill=SURFACE_ALT, border=BORDER)
        add_textbox(s, fx + 0.16, 4.24, fw - 0.26, 0.30, ft, size=13.5, color=col, bold=True)
        add_textbox(s, fx + 0.16, 4.60, fw - 0.26, 0.72, fd, size=12.4, color=BODY, line_spacing=1.25)
        if idx < 3:
            add_textbox(s, fx + fw + 0.01, 4.60, fgap - 0.02, 0.32, "→", size=17.0, color=MUTED, bold=True, align=PP_ALIGN.CENTER)

    # Bottom Strip: Remote 9-component HW Self-Test + Build Footprint
    add_card(s, MX, 5.72, UW, 1.14, accent=TEAL, fill=SURFACE, border=BORDER_MID)
    add_textbox(s, MX + 0.22, 5.82, 8.2, 0.28, "Tự Kiểm tra 9 Linh kiện từ xa (DEVICE_HW_TEST) & Firmware v2.3.1", size=13.4, color=TEAL, bold=True)
    add_textbox(
        s, MX + 0.22, 6.14, UW - 0.44, 0.60,
        "• Kiểm tra từ xa: LED 3 màu · RGB · Còi · TFT · Cảm biến · Flash · Nút bấm (ALL 7 bước: 2,84 s) + khóa Alert-Preempt (HTTP 409).\n"
        "• Chạy offline bền bỉ: LittleFS nạp 15 tin trong 3,26 s trước Wi-Fi · Bản dựng gọn nhẹ: RAM 18,3% (59.996 B) · Flash 22,8% (1,43 MiB).",
        size=12.0, color=BODY, line_spacing=1.30,
    )

    add_notes(s, """
[Slide 5 — Phần cứng IoT ESP32-S3 v2.3.1 (45 giây)]
- Điểm sáng thực tế là mạch phần cứng thật ESP32-S3-N16R8 chạy firmware v2.3.1 với 2 luồng an toàn tách biệt:
  1. Cảm biến lửa KY-026 & khí gas MQ-2: mạch tự xác minh liên tục 5 giây để chống báo giả; sau đó gửi trực ban đếm ngược 10 giây (hoặc cấu hình 0 giây phát ngay). Nếu trực ban bấm Hủy, mạch báo xanh 3 giây rồi về trạng thái chờ; nếu hết 10 giây không ai bấm hoặc mất mạng quá 12,5 giây, hệ thống tự phát CRITICAL toàn tòa (lửa) hoặc Tầng 5 (gas).
  2. Nút SOS vật lý giữ 3 giây (v2.3.1): lập tức phát sơ tán khẩn cấp toàn tòa nhà trong 0 giây không nêu nguyên nhân cụ thể. Người tại chỗ bấm ACK chỉ tắt còi cục bộ — màn hình TFT và LED giữ nguyên trạng thái đỏ cho đến khi duy nhất phòng Admin bấm Báo xanh (All-Clear).
- Ngoài ra, quản trị viên có thể chạy tự kiểm tra 9 linh kiện từ xa; bất biến Alert-Preempt đảm bảo từ chối lệnh test (HTTP 409) nếu đang có cảnh báo CRITICAL/EMERGENCY.
""")


# ---------------------------------------------------------------------------
# Slide 6 — CHỨC NĂNG 3/3: Phân quyền RBAC & Nhật ký Chống Giả mạo
# ---------------------------------------------------------------------------

def slide_06_security_rbac_audit(prs):
    s = prs.slides.add_slide(prs.slide_layouts[6])
    add_header(
        s,
        "Phân quyền RBAC & Nhật ký Chống Giả mạo",
        "Thực thi phân quyền tại tầng giao thức Server — Niêm phong lịch sử bằng chuỗi SHA-256",
        "Chức năng · Bảo mật", TEAL, TEAL_SOFT, TEAL_BD, 6,
    )

    lw = 6.04
    # Left: Clean 2-column RBAC Table (zero mid-word wrap, ample gap below heading)
    add_textbox(s, MX, 1.40, lw, 0.28, "Phân quyền Scoped RBAC (Wire-Level + Database)", size=14.0, color=OCEAN, bold=True)
    add_table(
        s, MX, 1.78, lw, 3.06,
        headers=["Tài khoản & Vai trò", "Phạm vi cho phép & Bị chặn"],
        rows=[
            ("floor7\n(FLOOR_MANAGER)", "Chỉ phát & xem Tầng 7.\nPhát tầng khác / Quản trị → FORBIDDEN."),
            ("secops\n(SECURITY_OPERATOR)", "Phát Toàn tòa, xử lý SOS, gửi All-Clear.\nBị chặn tab Quản trị & Reset DB."),
            ("admin\n(SYSTEM_ADMIN)", "CRUD User/Device (QR), Reset DB,\nTest ESP32, cấu hình cảm biến & Audit."),
        ],
        col_widths=[2.40, 3.64],
        header_size=12.8, body_size=12.0, bold_cols=(0,),
    )

    # Left bottom: Security Highlights (clean spacing below table)
    add_card(s, MX, 5.10, lw, 1.72, accent=CRIMSON, fill=SURFACE, border=BORDER)
    add_textbox(s, MX + 0.22, 5.20, lw - 0.36, 0.28, "Kiểm soát Truy cập & Thu hồi Phiên Tức thời", size=13.8, color=CRIMSON, bold=True)
    add_bullets(
        s, MX + 0.22, 5.54, lw - 0.36, 1.18,
        [
            ("Thu hồi tức thì: ", "Khóa User/Device ngắt socket TLS trong 3,5 ms."),
            ("Mật khẩu & Chống dò: ", "OWASP Argon2id (19 MiB) + AuthRateLimiter."),
            ("Mật khẩu 1 lần: ", "Cấp thiết bị mới hiển thị secret 1 lần kèm mã QR."),
        ],
        size=12.6, marker_color=CRIMSON, lead_color=INK, body_color=BODY, space_after=6.0,
    )

    # Right: SHA-256 Hash Chain & Dedicated Audit Tab
    rx = MX + lw + 0.34
    rw = UW - lw - 0.34
    add_card(s, rx, 1.44, rw, 5.38, accent=EMERALD, fill=SURFACE, border=BORDER, top_bar=True)
    add_textbox(s, rx + 0.22, 1.62, rw - 0.44, 0.32, "Chuỗi Băm Nhật ký SHA-256 (Append-Only)", size=14.6, color=EMERALD, bold=True)

    # 3 linked hash blocks
    bw = 1.62
    cy = 2.08
    for idx, (seq, h_lbl, col) in enumerate([
        ("#1 GENESIS", "0000… → a1c9", OCEAN),
        ("#2 PUBLISH", "a1c9 → f48b", AMBER),
        ("#3 FORBIDDEN", "f48b → 7e2d", CRIMSON),
    ]):
        bx = rx + 0.20 + idx * (bw + 0.24)
        add_card(s, bx, cy, bw, 0.90, accent=col, fill=SURFACE_ALT, border=BORDER, top_bar=True)
        add_textbox(s, bx + 0.06, cy + 0.14, bw - 0.12, 0.28, seq, size=11.2, color=col, bold=True, align=PP_ALIGN.CENTER)
        add_textbox(s, bx + 0.06, cy + 0.46, bw - 0.12, 0.32, h_lbl, size=11.0, color=INK, align=PP_ALIGN.CENTER, font=FONT_MONO)
        if idx < 2:
            add_textbox(s, bx + bw + 0.01, cy + 0.28, 0.22, 0.32, "→", size=16.0, color=EMERALD, bold=True, align=PP_ALIGN.CENTER)

    # 3 concise audit cards
    for i, (at, ad, col) in enumerate([
        ("Tab Nhật ký 1.000 dòng tô màu", "Đỏ (chặn RBAC/lỗi) · Cam (phát lệnh/SOS) · Xanh lá (ACK) · Xanh dương (quản trị) kèm chú thích tiếng Việt.", OCEAN),
        ("Trigger SQLite chống sửa ngầm", "Khóa từng dòng bằng prev_hash + entry_hash; sửa 1 byte trong DB lập tức báo BROKEN đúng seq_no.", CRIMSON),
        ("Xác minh 1 chạm & Hậu kiểm", "Nút Verify SHA-256 trên App, ./run demo tamper-check và in con dấu toàn vẹn lên Biên bản HTML/PDF.", EMERALD),
    ]):
        ay = 3.22 + i * 1.14
        add_card(s, rx + 0.20, ay, rw - 0.40, 1.00, accent=col, fill=SURFACE_ALT, border=BORDER)
        add_textbox(s, rx + 0.34, ay + 0.09, rw - 0.68, 0.28, at, size=13.4, color=col, bold=True)
        add_textbox(s, rx + 0.34, ay + 0.40, rw - 0.68, 0.54, ad, size=12.0, color=BODY, line_spacing=1.20)

    add_notes(s, """
[Slide 6 — Phân quyền RBAC & Nhật ký SHA-256 (40 giây)]
- Quyền hạn được ép ở tầng wire-level tại Server chứ không chỉ ẩn nút trên giao diện: tài khoản floor7 gửi yêu cầu lên Tầng 5 sẽ bị chặn FORBIDDEN và ghi vết Audit màu đỏ.
- Khi phát hiện tài khoản/thiết bị bất thường, Admin thu hồi lập tức ngắt kết nối TLS trong 3,5 mili-giây.
- Mọi thao tác được nối chuỗi SHA-256 (append-only); tab Nhật ký riêng trên app cho phép tra cứu tới 1.000 dòng tô màu dễ hiểu và bấm Verify SHA-256 trực tiếp.
""")


# ---------------------------------------------------------------------------
# Slide 7 — KIỂM CHỨNG THỰC NGHIỆM: Số liệu Đo thật (HEAD 5e66b29)
# ---------------------------------------------------------------------------

def slide_07_verified_metrics(prs):
    s = prs.slides.add_slide(prs.slide_layouts[6])
    add_header(
        s,
        "Kết quả Kiểm chứng Thực nghiệm",
        "100% số liệu đo thật từ bộ kiểm thử tự động, benchmark tải cao và phần cứng ESP32-S3",
        "Kiểm chứng · Số liệu Thật", EMERALD, EMERALD_SOFT, EMERALD_BD, 7,
    )

    kpis = [
        ("836", "Test Tự động PASS", "658 Java · 64 Flutter\n85 Web 3D · 29 Python", EMERALD),
        ("500 / 500", "ACK 100% · 0 Retry", "4-Shard Fanout\nPublish 32,79 ms", OCEAN),
        ("176,5 ms", "CRITICAL Cắt mặt", "Vượt 10.000 tin INFO\n(Hàng INFO: 10,94 s)", CRIMSON),
        ("1,99 s", "HA Failover kill -9", "2,39 s mTLS · 3,63 s ESP32\n0 cảnh báo bị mất", AMBER),
    ]
    kw = (UW - 0.54) / 4.0
    for i, (val, title, sub, col) in enumerate(kpis):
        kx = MX + i * (kw + 0.18)
        add_card(s, kx, 1.42, kw, 2.16, accent=col, fill=SURFACE, border=BORDER, top_bar=True)
        add_textbox(s, kx + 0.12, 1.58, kw - 0.24, 0.68, val, size=34.0, color=col, bold=True, align=PP_ALIGN.CENTER, valign=MSO_ANCHOR.MIDDLE)
        add_textbox(s, kx + 0.12, 2.34, kw - 0.24, 0.32, title, size=14.0, color=INK, bold=True, align=PP_ALIGN.CENTER)
        add_textbox(s, kx + 0.12, 2.72, kw - 0.24, 0.74, sub, size=12.2, color=MUTED, align=PP_ALIGN.CENTER, line_spacing=1.24)

    bw = (UW - 0.32) / 2.0

    add_textbox(s, MX, 3.74, bw, 0.28, "Độ phủ Kiểm thử Tự động (0 Fail / 0 Error)", size=13.6, color=INK, bold=True)
    add_table(
        s, MX, 4.14, bw, 2.54,
        headers=["Thành phần", "Kết quả", "Chi tiết nổi bật"],
        rows=[
            ("Java 7 Module", "658 PASS", "server 237 · client 117\npersist 81 (5 PG) · core 76"),
            ("Web 3D Dashboard", "85 PASS", "72 logic Twin/Bridge + 13 i18n VI/EN"),
            ("Flutter Cross-OS", "64 PASS", "NOC · Command · Audit · Offline SQLite"),
            ("Python & ESP32", "29 + 12/12", "25 IT + 4 unit · H01–H12 mạch thật"),
        ],
        col_widths=[1.72, 1.12, 3.07],
        header_size=12.2, body_size=11.6, highlight_col=1, bold_cols=(0,),
    )

    rx = MX + bw + 0.32
    add_textbox(s, rx, 3.74, bw, 0.28, "Độ trễ & Độ bền Đo thực tế (docs/evidence/)", size=13.6, color=INK, bold=True)
    add_table(
        s, rx, 4.14, bw, 2.54,
        headers=["Kịch bản đo", "Số liệu thật", "Xác minh"],
        rows=[
            ("500 Client DB", "p50 428 / p99 855 ms", "Audit 1.003/1.003 VALID"),
            ("SYNC / RBAC", "0,27 s / 3,5 ms", "SYNC tin lỡ · Ngắt TLS"),
            ("ESP32 EMERGENCY", "232,4 ms · Exp 200,5 ms", "LittleFS 15 tin (3,26 s)"),
            ("HA Mac → Win", "9,998 s (LAN)", "Audit 402/402 VALID"),
        ],
        col_widths=[1.68, 2.20, 2.03],
        header_size=12.2, body_size=11.6, highlight_col=1, bold_cols=(0,),
    )

    add_notes(s, """
[Slide 7 — Kết quả Kiểm chứng Thực nghiệm (40 giây)]
- Toàn bộ kết quả đều đo thật từ mã nguồn và phần cứng, lưu vết đầy đủ trong docs/evidence/:
  • 836 kiểm thử tự động PASS (658 Java Maven, 85 Web 3D Dashboard, 64 Flutter App, 29 Python) cộng 12/12 kịch bản phần cứng ESP32-S3 (H01–H12).
  • Benchmark 500 client đồng thời qua 4 shard đạt 500/500 ACK (100%, 0 retry), thời gian publish 32,79 ms, p99 lưu DB 855,1 ms, chuỗi audit 1.003/1.003 VALID.
  • Kịch bản E1 chứng minh CRITICAL cắt mặt 10.000 tin INFO trong 176,5 ms (so với 10,94 s của hàng INFO).
  • Thử nghiệm rút nguồn kill -9 chuyển sang Standby chỉ mất 1,99 s chuẩn và 3,63 s với mạch ESP32-S3 thật, không mất cảnh báo nào.
""")


# ---------------------------------------------------------------------------
# Slide 8 — ƯU ĐIỂM | NHƯỢC ĐIỂM (Side-by-Side Honest Assessment)
# ---------------------------------------------------------------------------

def slide_08_pros_and_cons(prs):
    s = prs.slides.add_slide(prs.slide_layouts[6])
    add_header(
        s,
        "Ưu điểm Nổi bật  |  Nhược điểm & Hạn chế",
        "Đánh giá khách quan hai chiều giữa giá trị triển khai thực tế và giới hạn hiện tại",
        "Ưu điểm | Nhược điểm", EMERALD, EMERALD_SOFT, EMERALD_BD, 8,
    )

    bw = (UW - 0.34) / 2.0
    ch = 5.38

    # LEFT: PROS (Emerald)
    add_card(s, MX, 1.44, bw, ch, accent=EMERALD, fill=SURFACE, border=EMERALD_BD, top_bar=True, border_pt=1.2)
    add_rect(s, MX + 0.04, 1.52, bw - 0.08, 0.52, fill=EMERALD_SOFT)
    add_textbox(s, MX + 0.24, 1.58, bw - 0.48, 0.40, "✓  ƯU ĐIỂM NỔI BẬT", size=15.5, color=EMERALD, bold=True, valign=MSO_ANCHOR.MIDDLE)

    pros = [
        ("100% LAN Offline · Zero-Cloud",
         "Hoạt động độc lập khi đứt Internet; độ trễ nội bộ mili-giây, không phụ thuộc FCM/APNs."),
        ("Tin cậy & Bảo mật Đầu-Cuối",
         "TLS 1.3 + CA/mTLS, Argon2id 19 MiB, SHA-256 chống sửa lén, RBAC wire & HA 1,99–3,63 s."),
        ("Khép kín Phần mềm ↔ IoT Thật",
         "Đồng bộ realtime Mac NOC, 3D Twin, Win, Android, Web đa tab cùng ESP32-S3 thật."),
        ("Sẵn sàng Vận hành Thực tiễn",
         "ACK 2 tầng + Roll-Call + Biên bản HTML/CSV, chỉ gửi máy online, 12 preset & test mạch từ xa."),
    ]
    for i, (pt, pd) in enumerate(pros):
        py = 2.20 + i * 1.13
        add_card(s, MX + 0.20, py, bw - 0.40, 1.00, accent=EMERALD, fill=SURFACE_ALT, border=BORDER)
        add_textbox(s, MX + 0.36, py + 0.10, bw - 0.68, 0.28, pt, size=13.8, color=INK, bold=True)
        add_textbox(s, MX + 0.36, py + 0.42, bw - 0.68, 0.50, pd, size=12.4, color=BODY, line_spacing=1.22)

    # RIGHT: CONS (Crimson)
    rx = MX + bw + 0.34
    add_card(s, rx, 1.44, bw, ch, accent=CRIMSON, fill=SURFACE, border=CRIMSON_BD, top_bar=True, border_pt=1.2)
    add_rect(s, rx + 0.04, 1.52, bw - 0.08, 0.52, fill=CRIMSON_SOFT)
    add_textbox(s, rx + 0.24, 1.58, bw - 0.48, 0.40, "✕  NHƯỢC ĐIỂM & HẠN CHẾ TRUNG THỰC", size=15.5, color=CRIMSON, bold=True, valign=MSO_ANCHOR.MIDDLE)

    cons = [
        ("Cửa sổ RPO ngắn ở Edge SQLite HA",
         "VACUUM INTO định kỳ qua :9448 có thể mất tin giữa 2 nhịp đẩy (PostgreSQL 18.3 đã khắc phục)."),
        ("Đánh đổi Multicast ở Phạm vi Hẹp",
         "Phạm vi 10% giảm −84,8% frame vs Full Pull nhưng +59,5% byte vs TCP Scoped; dễ bị AP lọc."),
        ("Nguyên mẫu 1 Bo mạch & Nạp USB",
         "Chưa có OTA ký số hàng loạt; LittleFS giới hạn 16 tin; PKI nội bộ chưa tự gia hạn OCSP/CRL."),
        ("Phạm vi Học thuật (SIMULATION ONLY)",
         "Phục vụ mô phỏng và huấn luyện; chưa thay thế tủ báo cháy đạt chuẩn PCCC (TCVN / EN 54)."),
    ]
    for i, (ct, cd) in enumerate(cons):
        cy = 2.20 + i * 1.13
        add_card(s, rx + 0.20, cy, bw - 0.40, 1.00, accent=CRIMSON, fill=SURFACE_ALT, border=BORDER)
        add_textbox(s, rx + 0.36, cy + 0.10, bw - 0.68, 0.28, ct, size=13.8, color=INK, bold=True)
        add_textbox(s, rx + 0.36, cy + 0.42, bw - 0.68, 0.50, cd, size=12.4, color=BODY, line_spacing=1.22)

    add_notes(s, """
[Slide 8 — Ưu điểm | Nhược điểm (45 giây)]
- Nhóm trình bày thẳng thắn cả hai mặt để Hội đồng đánh giá khách quan:
  • 4 ưu điểm nổi bật: vận hành 100% LAN Offline không cần Internet; kiến trúc bảo mật/HA đầy đủ đầu-cuối; khép kín giữa 4 nền tảng phần mềm và phần cứng IoT thật; trải nghiệm trực ban thực tế.
  • 4 hạn chế trung thực: chế độ Edge SQLite HA còn cửa sổ RPO ngắn (đã có chế độ PostgreSQL 18.3 xử lý); Multicast có đánh đổi băng thông khi phạm vi hẹp; hiện mới kiểm chứng trên 1 bo mạch ESP32 nạp USB (chưa có OTA ký số); và hệ thống thuộc phạm vi mô phỏng học thuật, không thay thế thiết bị PCCC đạt chuẩn TCVN/EN 54.
""")


# ---------------------------------------------------------------------------
# Slide 9 — So sánh Giải pháp & Lộ trình Phát triển
# ---------------------------------------------------------------------------

def slide_09_comparison_and_roadmap(prs):
    s = prs.slides.add_slide(prs.slide_layouts[6])
    add_header(
        s,
        "So sánh Giải pháp & Lộ trình Phát triển",
        "Đặt AEGIS-EBS cạnh mô hình Socket cơ bản, Cloud Push / MQTT và định hướng mở rộng",
        "So sánh & Lộ trình", OCEAN, OCEAN_SOFT, OCEAN_BD, 9,
    )

    add_table(
        s, MX, 1.44, UW, 3.30,
        headers=["Tiêu chí", "Socket / UDP cơ bản", "Cloud Push / MQTT", "AEGIS-EBS"],
        rows=[
            ("Khi mất Internet", "Chạy LAN đơn giản", "Tê liệt hoàn toàn", "100% LAN Offline + HA"),
            ("Độ tin cậy phát tin", "Dễ rớt gói, mất tin", "Chỉ biết đã đẩy tới App", "ACK 2 tầng + Retry + SYNC"),
            ("Cơ chế ưu tiên", "Không phân cấp", "Hàng đợi FIFO thông thường", "4 cấp · Cắt mặt 176,5 ms"),
            ("Bảo mật & Audit", "Truyền rõ, không log", "Phụ thuộc hạ tầng bên thứ 3", "TLS 1.3 · RBAC · SHA-256"),
            ("Hệ sinh thái thiết bị", "Chỉ console minh họa", "Khó nối còi đèn phần cứng", "Mac · Win · Android · 3D · ESP32"),
        ],
        col_widths=[2.15, 2.75, 3.00, 4.23],
        header_size=13.8, body_size=13.4, highlight_col=3, bold_cols=(0,),
    )

    add_textbox(s, MX, 4.94, UW, 0.28, "Lộ trình Phát triển Tiếp theo", size=14.2, color=INK, bold=True)
    roadmap = [
        ("01  OTA Firmware Ký số", "Cập nhật không dây đồng loạt đội mạch ESP32 kèm chữ ký số.", OCEAN),
        ("02  Đa Tòa nhà (Federation)", "Mở rộng cụm Active-Active & trạm chuyển tiếp từng tầng.", TEAL),
        ("03  PKI Tự Gia hạn", "Tự động cấp phát & xoay vòng chứng chỉ mTLS (ACME/OCSP).", EMERALD),
        ("04  Chuẩn Công nghiệp", "Liên thông tủ báo cháy qua RS-485 / Modbus / BACnet.", AMBER),
    ]
    rw = (UW - 0.48) / 4.0
    for idx, (rt, rd, col) in enumerate(roadmap):
        rx = MX + idx * (rw + 0.16)
        add_card(s, rx, 5.34, rw, 1.46, accent=col, fill=SURFACE, border=BORDER, top_bar=True)
        add_textbox(s, rx + 0.16, 5.48, rw - 0.32, 0.32, rt, size=13.2, color=col, bold=True)
        add_textbox(s, rx + 0.16, 5.86, rw - 0.32, 0.78, rd, size=12.2, color=BODY, line_spacing=1.24)

    add_notes(s, """
[Slide 9 — So sánh Giải pháp & Lộ trình Phát triển (35 giây)]
- So với bài tập Socket cơ bản và dịch vụ Cloud Push/MQTT, AEGIS-EBS giải quyết đồng thời bài toán mất Internet, xác nhận 2 tầng có điểm danh, hàng đợi ưu tiên chống đói và kết nối phần cứng IoT thật.
- Để tiến tới triển khai sản phẩm thực tế, nhóm định hướng 4 bước tiếp theo: OTA ký số cho đội IoT, liên thông nhiều tòa nhà (Multi-site Federation), tự động gia hạn chứng chỉ PKI/mTLS và kết nối giao thức công nghiệp RS-485/BACnet.
""")


# ---------------------------------------------------------------------------
# Slide 10 — Lộ trình Demo Trực tiếp & Kết luận
# ---------------------------------------------------------------------------

def slide_10_demo_and_closing(prs):
    s = prs.slides.add_slide(prs.slide_layouts[6])
    add_header(
        s,
        "Lộ trình Demo Trực tiếp trên 4 Thiết bị Thật",
        "MacBook (Server + NOC + 3D Twin) · Windows PC · Android Phone · Mạch ESP32-S3 v2.3.1",
        "Demo & Kết luận", EMERALD, EMERALD_SOFT, EMERALD_BD, 10,
    )

    steps = [
        ("01", "Hệ sinh thái & 3D Twin", "4 thiết bị thật online đồng thời\nHiển thị realtime trên bản đồ 2D & 3D.", OCEAN),
        ("02", "Phân quyền RBAC 3 Vai trò", "floor7 bị chặn Tầng 5 (FORBIDDEN)\nsecops phát Toàn tòa · admin quản trị.", CRIMSON),
        ("03", "4 Cấp Ưu tiên & 12 Preset", "Phát nhanh INFO → CRITICAL\nPopup đỏ toàn màn · chỉ máy online.", AMBER),
        ("04", "ACK 2 Tầng · Roll-Call · SYNC", "Điểm danh 0/N → N/N · Xuất biên bản\nNgắt mạng thử Retry & tự đồng bộ SYNC.", EMERALD),
        ("05", "Tab Nhật ký 1.000 Dòng", "Lọc nhật ký tô màu tiếng Việt\nBấm Verify chuỗi băm SHA-256 trực tiếp.", TEAL),
        ("06", "ESP32-S3: Lửa/Gas & SOS 3s", "Hơ lửa/gas (5s → 10s) & giữ SOS 3s\nSơ tán đỏ → Chỉ xanh khi Admin All-Clear.", CRIMSON),
    ]
    cw, ch = (UW - 0.40) / 3.0, 1.66
    for idx, (num, title, desc, col) in enumerate(steps):
        r, c = divmod(idx, 3)
        x = MX + c * (cw + 0.20)
        y = 1.50 + r * (ch + 0.20)
        add_card(s, x, y, cw, ch, accent=col, fill=SURFACE, border=BORDER, top_bar=True)
        add_pill(s, x + 0.18, y + 0.20, 0.50, 0.34, num, SURFACE_ALT, col, border=BORDER_MID, size=12.5)
        add_textbox(s, x + 0.78, y + 0.19, cw - 0.94, 0.36, title, size=14.0, color=INK, bold=True, valign=MSO_ANCHOR.MIDDLE)
        add_textbox(s, x + 0.18, y + 0.68, cw - 0.34, 0.84, desc, size=12.6, color=BODY, line_spacing=1.25)

    # Refined Closing Banner
    add_rect(s, MX, 5.34, UW, 1.44, fill=INK, rounded=True, radius=0.05)
    add_rect(s, MX, 5.34, 0.12, 1.44, fill=EMERALD)
    add_textbox(
        s, MX + 0.36, 5.50, UW - 0.72, 0.58,
        "Cảm ơn Hội đồng đã lắng nghe — Xin mời xem Demo trực tiếp!",
        size=22.5, color=WHITE, bold=True, align=PP_ALIGN.CENTER, valign=MSO_ANCHOR.MIDDLE,
    )
    add_textbox(
        s, MX + 0.36, 6.12, UW - 0.72, 0.46,
        "Kính mời Thầy/Cô đặt câu hỏi sau phần trình diễn  ·  Nhóm AEGIS-EBS (HUTECH)",
        size=13.5, color=EMERALD_BD, align=PP_ALIGN.CENTER, valign=MSO_ANCHOR.MIDDLE,
    )

    add_notes(s, """
[Slide 10 — Chuyển sang Demo Trực tiếp (20 giây)]
- Trên đây là 6 kịch bản nhóm sẽ biểu diễn trực tiếp trên 4 thiết bị thật (MacBook Server/NOC, Windows PC, điện thoại Android và mạch ESP32-S3 v2.3.1).
- Em xin phép chuyển màn hình sang ứng dụng AEGIS-EBS và Web 3D Digital Twin để bắt đầu phần demo sống.
""")


# ---------------------------------------------------------------------------
# Slide 11 [Phụ lục Q&A 1/2] — HA Failover & Multicast
# ---------------------------------------------------------------------------

def slide_11_qa_ha_multicast(prs):
    s = prs.slides.add_slide(prs.slide_layouts[6])
    add_header(
        s,
        "Phụ lục Q&A: HA Failover & Multicast",
        "Chi tiết kỹ thuật dự phòng khi Hội đồng hỏi sâu về chịu lỗi Server và lưu lượng Multicast",
        "Phụ lục Q&A · 1/2", TEAL, TEAL_SOFT, TEAL_BD, 11,
    )

    bw = (UW - 0.32) / 2.0

    # Left: HA Failover + Daytime Screenshot
    add_card(s, MX, 1.46, bw, 5.36, accent=OCEAN, fill=SURFACE, border=BORDER, top_bar=True)
    add_textbox(s, MX + 0.22, 1.62, bw - 0.44, 0.32, "Active-Standby HA Replication (:9448)", size=14.6, color=OCEAN, bold=True)
    add_bullets(
        s, MX + 0.22, 2.02, bw - 0.44, 1.56,
        [
            ("Đồng bộ: ", "VACUUM INTO snapshot + SHA-256 + heartbeat TLS."),
            ("Chống split-brain: ", "haEpoch đơn điệu & pg_try_advisory_lock."),
            ("Đo kill -9: ", "1,99 s chuẩn · 2,39 s mTLS · 3,63 s ESP32 (0 mất tin)."),
        ],
        size=13.0, marker_color=OCEAN, lead_color=INK, body_color=BODY, space_after=6.0,
    )
    add_framed_image(
        s, IMG_HA_PROMOTED, MX + 0.22, 3.66, bw - 0.44, 2.98,
        caption="Standby tự thăng cấp Primary sau kill -9 (3D Twin realtime)",
        border=BORDER_MID, mat_fill=SURFACE_ALT,
    )

    # Right: Multicast Benchmark
    rx = MX + bw + 0.32
    add_card(s, rx, 1.46, bw, 5.36, accent=AMBER, fill=SURFACE, border=BORDER, top_bar=True)
    add_textbox(s, rx + 0.22, 1.62, bw - 0.44, 0.32, "Scoped Ed25519 Multicast (239.10.10.10:9998)", size=14.6, color=AMBER, bold=True)
    add_bullets(
        s, rx + 0.22, 2.02, bw - 0.44, 1.44,
        [
            ("Gợi ý ký số: ", "Multicast Ed25519 kích kéo tin qua TLS."),
            ("Giảm bão SYNC: ", "Scoped 10% giảm −84,8% frame vs Full."),
            ("Đánh đổi thật: ", "+59,5% byte vs TCP_SCOPED → kênh phụ."),
        ],
        size=12.5, marker_color=AMBER, lead_color=INK, body_color=BODY, space_after=8.0,
    )
    add_table(
        s, rx + 0.22, 3.66, bw - 0.44, 2.94,
        headers=["Chế độ (16 sub × 100 tin)", "Frames", "Bytes"],
        rows=[
            ("TCP_SCOPED (2/16 đích)", "200", "102.762 B"),
            ("Multicast Scoped 10%", "500", "163.901 B"),
            ("Multicast Full 100%", "3.300", "1.134.238 B"),
        ],
        col_widths=[2.76, 1.12, 1.59],
        header_size=12.6, body_size=12.8, highlight_col=None, bold_cols=(0,),
    )

    add_notes(s, "[Phụ lục Q&A 1/2] Mở khi Hội đồng hỏi sâu về cơ chế Active-Standby HA (:9448), chống split-brain (haEpoch/advisory lock) hoặc đo đạc đánh đổi Multicast 239.10.10.10:9998.")


# ---------------------------------------------------------------------------
# Slide 12 [Phụ lục Q&A 2/2] — Biên bản & Lệnh Kiểm chứng
# ---------------------------------------------------------------------------

def slide_12_qa_report_and_cli(prs):
    s = prs.slides.add_slide(prs.slide_layouts[6])
    add_header(
        s,
        "Phụ lục Q&A: Biên bản & Lệnh Kiểm chứng",
        "Bằng chứng hậu kiểm HTML/PDF có dấu SHA-256 và 5 lệnh kiểm tra nhanh tại buổi bảo vệ",
        "Phụ lục Q&A · 2/2", TEAL, TEAL_SOFT, TEAL_BD, 12,
    )

    # Left: Hugs portrait aspect ratio cleanly (no wasted side bars)
    img_w = 4.38
    add_framed_image(
        s, IMG_POST_INCIDENT, MX, 1.46, img_w, 5.36,
        caption="Biên bản HTML/PDF kèm Con dấu SHA-256 VALID",
        border=EMERALD_BD, mat_fill=SURFACE,
    )

    # Right: Spacious 5 CLI verification commands
    rx = MX + img_w + 0.32
    rw = UW - img_w - 0.32
    add_card(s, rx, 1.46, rw, 5.36, accent=OCEAN, fill=SURFACE, border=BORDER, top_bar=True)
    add_textbox(s, rx + 0.24, 1.62, rw - 0.48, 0.34, "5 Lệnh Kiểm chứng Trực tiếp (CLI)", size=15.0, color=OCEAN, bold=True)

    cmds = [
        ("1. Chứng minh phát hiện sửa 1 byte Audit (Sandbox):", "./run demo tamper-check"),
        ("2. Xác minh toàn vẹn chuỗi SHA-256 trên DB live:", "./run verify-audit"),
        ("3. Đọc thống kê giám sát qua TLS RMI (:9446):", "./run rmi"),
        ("4. Kiểm tra TLS AlertArchive bảo vệ JEP 290 (:9449):", "./run archive"),
        ("5. Chạy benchmark ưu tiên CRITICAL cắt mặt INFO:", "python3 scripts/core_experiments.py e1"),
    ]
    cy = 2.12
    for label, cmd in cmds:
        add_textbox(s, rx + 0.24, cy, rw - 0.48, 0.28, label, size=13.0, color=INK, bold=True)
        add_rect(s, rx + 0.24, cy + 0.30, rw - 0.48, 0.42, fill=SURFACE_CODE, rounded=True, radius=0.14)
        add_textbox(s, rx + 0.38, cy + 0.33, rw - 0.76, 0.36, cmd, size=12.4, color=CODE_MINT, bold=True, font=FONT_MONO, valign=MSO_ANCHOR.MIDDLE)
        cy += 0.90

    add_notes(s, "[Phụ lục Q&A 2/2] Minh họa biên bản hậu kiểm tự xuất kèm dấu SHA-256 và 5 lệnh kiểm chứng nhanh trên Terminal khi Hội đồng yêu cầu xác thực thực tế.")


# ---------------------------------------------------------------------------
# Entrypoint
# ---------------------------------------------------------------------------

def build_deck():
    prs = Presentation()
    prs.slide_width = Inches(SLIDE_W)
    prs.slide_height = Inches(SLIDE_H)

    slide_01_cover(prs)
    slide_02_model_architecture(prs)
    slide_03_model_protocols(prs)
    slide_04_features_core(prs)
    slide_05_features_iot(prs)
    slide_06_security_rbac_audit(prs)
    slide_07_verified_metrics(prs)
    slide_08_pros_and_cons(prs)
    slide_09_comparison_and_roadmap(prs)
    slide_10_demo_and_closing(prs)
    slide_11_qa_ha_multicast(prs)
    slide_12_qa_report_and_cli(prs)

    OUTPUT_PPTX.parent.mkdir(parents=True, exist_ok=True)
    prs.save(str(OUTPUT_PPTX))
    print(f"Generated {OUTPUT_PPTX} ({len(prs.slides)} slides)")


if __name__ == "__main__":
    build_deck()
