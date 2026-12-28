#!/usr/bin/env python3
"""
Build HUTECH-compliant CMP180 report docs/report/BAO-CAO.docx from docs/report/BAO-CAO.md.

Strictly follows HUTECH MauBCMH.pdf formatting conventions:
- A4 paper (21.0 x 29.7 cm), margins L=3.0cm, R=2.0cm, T=2.5cm, B=2.5cm
- 3 sections:
  - Section 0: Cover page (no page number), HUTECH / CMP180 / ThS. Nguyen Van Can / 4 students
  - Section 1: Front matter (Loi cam doan, Muc luc, Danh muc viet tat, Danh muc bang, Danh muc hinh)
               with centered lowercase Roman page numbers (i, ii, iii...)
  - Section 2: Main body (Chuong 1..4, Tai lieu tham khao, Phu luc)
               with centered Arabic page numbers (1, 2, 3...)
- Times New Roman 13pt justified body (line spacing 1.3), #0F4761 headings matching MauBCMH.pdf
- Clean inline markdown parsing (bold, italic, inline code, links) with ZERO raw markdown leakage
- Styled tables (header repeat, cantSplit, zebra striping, proportional widths)
- Shaded monospace code/diagram blocks with adaptive font size to prevent ugly wrapping
- Embedded high-res real screenshots from docs/evidence/app-v2/ and docs/evidence/playbook/
- Dynamic bookmark + PAGEREF dot-leader TOC, List of Tables, and List of Figures
"""

from __future__ import annotations

import os
import re
import sys
from pathlib import Path
from typing import List, Optional, Tuple

from PIL import Image
from docx import Document
from docx.enum.section import WD_SECTION
from docx.enum.table import WD_ALIGN_VERTICAL, WD_TABLE_ALIGNMENT
from docx.enum.text import WD_ALIGN_PARAGRAPH, WD_TAB_ALIGNMENT, WD_TAB_LEADER
from docx.oxml import OxmlElement, parse_xml
from docx.oxml.ns import nsdecls, qn
from docx.shared import Cm, Inches, Pt, RGBColor

REPO_ROOT = Path(__file__).resolve().parent.parent
REPORT_DIR = REPO_ROOT / "docs" / "report"
INPUT_MD = REPORT_DIR / "BAO-CAO.md"
OUTPUT_DOCX = REPORT_DIR / "BAO-CAO.docx"

# HUTECH MauBCMH.pdf color tokens
NAVY_HEX = "0F4761"
NAVY_RGB = RGBColor(0x0F, 0x47, 0x61)
DARK_SLATE_RGB = RGBColor(0x1E, 0x29, 0x3B)
MUTED_RGB = RGBColor(0x47, 0x55, 0x69)
BLACK_RGB = RGBColor(0x00, 0x00, 0x00)
WHITE_RGB = RGBColor(0xFF, 0xFF, 0xFF)
CODE_BG_HEX = "F4F7FA"
CALLOUT_BG_HEX = "F1F5F9"
TBL_HDR_HEX = "0F4761"
TBL_ALT_HEX = "F8FAFC"
BORDER_HEX = "CBD5E1"

USABLE_WIDTH_CM = 16.0  # 21.0 - 3.0 (left) - 2.0 (right)

# Showcase screenshots to ensure are embedded in Chapter 3 if not already referenced in BAO-CAO.md
SUPPLEMENTAL_FIGURES = [
    {
        "after_heading_prefix": "3.5.7",
        "rel_path": "docs/evidence/app-v2/web-3d-twin-v2.png",
        "caption_body": (
            "Giao diện Web 3D Digital Twin & Command Center v2 (LIVE WebSocket) hiển thị đồng thời "
            "cảnh báo CRITICAL Tầng 5, báo cáo SOS từ cảm biến lửa KY-026 và báo cáo sự cố vận hành "
            "[OPEN] NET_OUTAGE (ảnh chụp thật từ kịch bản kiểm định v2)."
        ),
    },
    {
        "after_heading_prefix": "3.5.7",
        "rel_path": "docs/evidence/app-v2/post-incident-report.png",
        "caption_body": (
            "Biên bản Hậu kiểm Sự cố & Điểm danh An toàn (Post-Incident Report HTML/PDF) xuất tự động "
            "từ 26 bảng CSDL gồm bảng Roll-Call, liên kết SOS cảm biến KY-026/NET_OUTAGE và con dấu toàn vẹn "
            "chuỗi băm SHA-256 VALID (35/35 dòng)."
        ),
    },
    {
        "after_heading_prefix": "3.5.7",
        "rel_path": "docs/evidence/playbook/mac-14-tab7-admin-audit.png",
        "caption_body": (
            "Tab Quản trị (Admin) trên Command Center: cấp mật khẩu 1 lần & kiểm tra Audit SHA-256."
        ),
    },
    {
        "after_heading_prefix": "3.5.8",
        "rel_path": "docs/evidence/playbook/win-09-operator-rollcall-after-ack.png",
        "caption_body": (
            "Ứng dụng JavaFX OperatorApp trên Windows hiển thị Live Safety Roll-Call sau ACK_USER."
        ),
    },
    {
        "after_heading_prefix": "3.5.8",
        "rel_path": "docs/evidence/playbook/mac-step10-twin-ha-promoted.png",
        "caption_body": (
            "Bằng chứng Active-Standby HA (Standby PROMOTED) trực tiếp trên 3D Twin sau kill -9."
        ),
    },
]


# ---------------------------------------------------------------------------
# XML Helpers
# ---------------------------------------------------------------------------

def set_run_font(run, name: str = "Times New Roman", size_pt: Optional[float] = None,
                 bold: Optional[bool] = None, italic: Optional[bool] = None,
                 color: Optional[RGBColor] = None, strike: bool = False):
    run.font.name = name
    rPr = run._r.get_or_add_rPr()
    rFonts = rPr.find(qn("w:rFonts"))
    if rFonts is None:
        rFonts = OxmlElement("w:rFonts")
        rPr.insert(0, rFonts)
    rFonts.set(qn("w:ascii"), name)
    rFonts.set(qn("w:hAnsi"), name)
    rFonts.set(qn("w:cs"), name)
    rFonts.set(qn("w:eastAsia"), name)
    if size_pt is not None:
        run.font.size = Pt(size_pt)
    if bold is not None:
        run.bold = bold
    if italic is not None:
        run.italic = italic
    if color is not None:
        run.font.color.rgb = color
    if strike:
        run.font.strike = True


def set_para_shading(p, fill_hex: str):
    pPr = p._p.get_or_add_pPr()
    shd = parse_xml(f'<w:shd {nsdecls("w")} w:val="clear" w:color="auto" w:fill="{fill_hex}"/>')
    pPr.append(shd)


def set_para_borders(p, left_color: Optional[str] = None, left_sz: int = 18,
                     box_color: Optional[str] = None, box_sz: int = 4, space: int = 6):
    pPr = p._p.get_or_add_pPr()
    pBdr = OxmlElement("w:pBdr")
    if box_color:
        for side in ("top", "bottom", "right", "left"):
            if side == "left" and left_color:
                continue
            b = OxmlElement(f"w:{side}")
            b.set(qn("w:val"), "single")
            b.set(qn("w:sz"), str(box_sz))
            b.set(qn("w:space"), str(space))
            b.set(qn("w:color"), box_color)
            pBdr.append(b)
    if left_color:
        b = OxmlElement("w:left")
        b.set(qn("w:val"), "single")
        b.set(qn("w:sz"), str(left_sz))
        b.set(qn("w:space"), str(space + 2))
        b.set(qn("w:color"), left_color)
        pBdr.append(b)
    pPr.append(pBdr)


def set_cell_shading(cell, fill_hex: str):
    tcPr = cell._tc.get_or_add_tcPr()
    shd = parse_xml(f'<w:shd {nsdecls("w")} w:val="clear" w:color="auto" w:fill="{fill_hex}"/>')
    tcPr.append(shd)


def set_cell_margins(cell, top: int = 65, bottom: int = 65, left: int = 100, right: int = 100):
    tcPr = cell._tc.get_or_add_tcPr()
    tcMar = OxmlElement("w:tcMar")
    for side, val in (("top", top), ("bottom", bottom), ("left", left), ("right", right)):
        node = OxmlElement(f"w:{side}")
        node.set(qn("w:w"), str(val))
        node.set(qn("w:type"), "dxa")
        tcMar.append(node)
    tcPr.append(tcMar)


def set_table_borders(table, color_hex: str = BORDER_HEX):
    tblPr = table._tbl.tblPr
    borders = parse_xml(
        f'<w:tblBorders {nsdecls("w")}>'
        f'  <w:top w:val="single" w:sz="6" w:space="0" w:color="{NAVY_HEX}"/>'
        f'  <w:bottom w:val="single" w:sz="8" w:space="0" w:color="{NAVY_HEX}"/>'
        f'  <w:left w:val="single" w:sz="4" w:space="0" w:color="{color_hex}"/>'
        f'  <w:right w:val="single" w:sz="4" w:space="0" w:color="{color_hex}"/>'
        f'  <w:insideH w:val="single" w:sz="4" w:space="0" w:color="{color_hex}"/>'
        f'  <w:insideV w:val="single" w:sz="4" w:space="0" w:color="{color_hex}"/>'
        f'</w:tblBorders>'
    )
    tblPr.append(borders)


def set_row_header(row):
    trPr = row._tr.get_or_add_trPr()
    trPr.append(OxmlElement("w:tblHeader"))


def set_row_cant_split(row):
    trPr = row._tr.get_or_add_trPr()
    trPr.append(OxmlElement("w:cantSplit"))


def set_section_page_setup(section):
    section.page_width = Cm(21.0)
    section.page_height = Cm(29.7)
    section.left_margin = Cm(3.0)
    section.right_margin = Cm(2.0)
    section.top_margin = Cm(2.5)
    section.bottom_margin = Cm(2.5)
    section.header_distance = Cm(1.25)
    section.footer_distance = Cm(1.25)


def set_section_page_number_format(section, fmt: Optional[str] = None, start: Optional[int] = None):
    sectPr = section._sectPr
    for old in sectPr.findall(qn("w:pgNumType")):
        sectPr.remove(old)
    if fmt is not None or start is not None:
        pg = OxmlElement("w:pgNumType")
        if fmt is not None:
            pg.set(qn("w:fmt"), fmt)
        if start is not None:
            pg.set(qn("w:start"), str(start))
        sectPr.append(pg)


def add_field_to_paragraph(p, field_instr: str, placeholder: str = "1",
                           font_name: str = "Times New Roman", size_pt: float = 12.0,
                           bold: bool = False, color: RGBColor = BLACK_RGB):
    r_begin = p.add_run()
    set_run_font(r_begin, font_name, size_pt, bold=bold, color=color)
    fld_begin = OxmlElement("w:fldChar")
    fld_begin.set(qn("w:fldCharType"), "begin")
    r_begin._r.append(fld_begin)

    r_instr = p.add_run()
    set_run_font(r_instr, font_name, size_pt, bold=bold, color=color)
    instr = OxmlElement("w:instrText")
    instr.set(qn("xml:space"), "preserve")
    instr.text = f" {field_instr} "
    r_instr._r.append(instr)

    r_sep = p.add_run()
    set_run_font(r_sep, font_name, size_pt, bold=bold, color=color)
    fld_sep = OxmlElement("w:fldChar")
    fld_sep.set(qn("w:fldCharType"), "separate")
    r_sep._r.append(fld_sep)

    r_val = p.add_run(placeholder)
    set_run_font(r_val, font_name, size_pt, bold=bold, color=color)

    r_end = p.add_run()
    set_run_font(r_end, font_name, size_pt, bold=bold, color=color)
    fld_end = OxmlElement("w:fldChar")
    fld_end.set(qn("w:fldCharType"), "end")
    r_end._r.append(fld_end)


def set_centered_page_footer(section):
    section.footer.is_linked_to_previous = False
    section.header.is_linked_to_previous = False
    # Clear header
    for p in section.header.paragraphs:
        p.text = ""
    # Clear footer and insert centered PAGE field
    footer = section.footer
    p = footer.paragraphs[0] if footer.paragraphs else footer.add_paragraph()
    p.text = ""
    p.alignment = WD_ALIGN_PARAGRAPH.CENTER
    p.paragraph_format.space_before = Pt(0)
    p.paragraph_format.space_after = Pt(0)
    add_field_to_paragraph(p, "PAGE", placeholder="1", size_pt=12.0, color=BLACK_RGB)


def clear_header_footer(section):
    section.header.is_linked_to_previous = False
    section.footer.is_linked_to_previous = False
    for p in section.header.paragraphs:
        p.text = ""
    for p in section.footer.paragraphs:
        p.text = ""


def add_bookmark(paragraph, bm_id: int, bm_name: str):
    start = OxmlElement("w:bookmarkStart")
    start.set(qn("w:id"), str(bm_id))
    start.set(qn("w:name"), bm_name)
    end = OxmlElement("w:bookmarkEnd")
    end.set(qn("w:id"), str(bm_id))
    paragraph._p.insert(0, start)
    paragraph._p.append(end)


def enable_update_fields_on_open(doc: Document):
    settings = doc.settings.element
    if settings.find(qn("w:updateFields")) is None:
        uf = OxmlElement("w:updateFields")
        uf.set(qn("w:val"), "true")
        settings.append(uf)


# ---------------------------------------------------------------------------
# Inline Markdown Parser (zero raw markdown leakage)
# ---------------------------------------------------------------------------

# Pre-clean markdown links while preserving inner formatting
LINK_RE = re.compile(r"\[([^\]]+)\]\(([^)]+)\)")


def strip_markdown_links(text: str) -> str:
    """Replace [label](url) with label so no raw ](url) leaks into prose."""
    prev = None
    out = text
    while prev != out:
        prev = out
        out = LINK_RE.sub(r"\1", out)
    return out


# Tokenize inline markdown: code spans first, then bold-italic, bold (allowing inline `code` containing *), italic, strikethrough, <br>
INLINE_TOKEN_RE = re.compile(
    r"(`[^`]+`)"
    r"|(\*\*\*(?:`[^`]+`|[^*])+?\*\*\*)"
    r"|(\*\*(?:`[^`]+`|[^*])+?\*\*)"
    r"|(~~[^~]+?~~)"
    r"|(<br\s*/?>)"
    r"|((?<!\*)\*(?:`[^`]+`|[^*\n])+?\*(?!\*))",
    flags=re.IGNORECASE,
)


def strip_all_markdown_plain(text: str) -> str:
    """Return clean plain text with all markdown syntax stripped (for TOC / captions list)."""
    s = strip_markdown_links(text)
    s = re.sub(r"\*\*\*((?:`[^`]+`|[^*])+?)\*\*\*", r"\1", s)
    s = re.sub(r"\*\*((?:`[^`]+`|[^*])+?)\*\*", r"\1", s)
    s = re.sub(r"(?<!\*)\*((?:`[^`]+`|[^*\n])+?)\*(?!\*)", r"\1", s)
    s = re.sub(r"`([^`]+)`", r"\1", s)
    s = re.sub(r"~~([^~]+?)~~", r"\1", s)
    s = re.sub(r"<br\s*/?>", " ", s, flags=re.IGNORECASE)
    s = s.replace("\\*", "*").replace("\\_", "_").replace("\\|", "|")
    return re.sub(r"\s+", " ", s).strip()


def smart_trim_caption(label: str, max_len: int = 102) -> str:
    """Trim long table/figure captions cleanly at word boundary without chopping a word."""
    s = label.strip().rstrip(".")
    if len(s) <= max_len:
        return s
    # Drop trailing parenthetical source note if it pushes over max_len
    s_no_paren = re.sub(r"\s*\([^)]*\)\s*$", "", s).strip().rstrip(".")
    if 24 <= len(s_no_paren) <= max_len:
        return s_no_paren
    cut = s[: max_len - 1]
    if " " in cut:
        cut = cut.rsplit(" ", 1)[0]
    return cut.rstrip(" ,;:(-–—") + "…"


def add_inline_markdown(
    p,
    text: str,
    base_font: str = "Times New Roman",
    base_size: float = 13.0,
    base_bold: bool = False,
    base_italic: bool = False,
    base_color: RGBColor = BLACK_RGB,
    code_size: Optional[float] = None,
):
    """Render inline markdown into Word runs with zero raw markdown markers left behind."""
    cleaned = strip_markdown_links(text)
    cleaned = cleaned.replace("\\|", "|").replace("\\*", "*")
    c_size = code_size if code_size is not None else max(8.5, base_size - 2.0)

    pos = 0
    for m in INLINE_TOKEN_RE.finditer(cleaned):
        if m.start() > pos:
            plain = cleaned[pos:m.start()]
            r = p.add_run(plain)
            set_run_font(r, base_font, base_size, bold=base_bold, italic=base_italic, color=base_color)

        tok = m.group(0)
        if m.group(1):  # `code`
            inner = tok[1:-1]
            r = p.add_run(inner)
            set_run_font(r, "Courier New", c_size, bold=base_bold, italic=False, color=DARK_SLATE_RGB)
        elif m.group(2):  # ***bold italic***
            inner = tok[3:-3]
            add_inline_markdown(p, inner, base_font, base_size, True, True, base_color, c_size)
        elif m.group(3):  # **bold**
            inner = tok[2:-2]
            add_inline_markdown(p, inner, base_font, base_size, True, base_italic, base_color, c_size)
        elif m.group(4):  # ~~strike~~
            inner = tok[2:-2]
            r = p.add_run(inner)
            set_run_font(r, base_font, base_size, bold=base_bold, italic=base_italic, color=MUTED_RGB, strike=True)
        elif m.group(5):  # <br>
            r = p.add_run()
            r.add_break()
        elif m.group(6):  # *italic*
            inner = tok[1:-1]
            add_inline_markdown(p, inner, base_font, base_size, base_bold, True, base_color, c_size)
        pos = m.end()

    if pos < len(cleaned):
        tail = cleaned[pos:]
        r = p.add_run(tail)
        set_run_font(r, base_font, base_size, bold=base_bold, italic=base_italic, color=base_color)


# ---------------------------------------------------------------------------
# Document Style Setup (MauBCMH.pdf)
# ---------------------------------------------------------------------------

def configure_styles(doc: Document):
    normal = doc.styles["Normal"]
    normal.font.name = "Times New Roman"
    normal.font.size = Pt(13)
    normal.font.color.rgb = BLACK_RGB
    rPr = normal.element.get_or_add_rPr()
    rFonts = rPr.find(qn("w:rFonts"))
    if rFonts is None:
        rFonts = OxmlElement("w:rFonts")
        rPr.insert(0, rFonts)
    for attr in ("w:ascii", "w:hAnsi", "w:cs", "w:eastAsia"):
        rFonts.set(qn(attr), "Times New Roman")
    normal.paragraph_format.alignment = WD_ALIGN_PARAGRAPH.JUSTIFY
    normal.paragraph_format.line_spacing = 1.3
    normal.paragraph_format.space_before = Pt(0)
    normal.paragraph_format.space_after = Pt(6)

    # Heading 1 — CHƯƠNG X / Front matter titles
    h1 = doc.styles["Heading 1"]
    h1.font.name = "Times New Roman"
    h1.font.size = Pt(15)
    h1.font.bold = True
    h1.font.italic = False
    h1.font.color.rgb = NAVY_RGB
    h1.paragraph_format.alignment = WD_ALIGN_PARAGRAPH.CENTER
    h1.paragraph_format.space_before = Pt(0)
    h1.paragraph_format.space_after = Pt(14)
    h1.paragraph_format.keep_with_next = True
    h1.paragraph_format.line_spacing = 1.15

    # Heading 2 — 1.1, 2.1, 3.2 ...
    h2 = doc.styles["Heading 2"]
    h2.font.name = "Times New Roman"
    h2.font.size = Pt(13.5)
    h2.font.bold = True
    h2.font.italic = False
    h2.font.color.rgb = NAVY_RGB
    h2.paragraph_format.alignment = WD_ALIGN_PARAGRAPH.LEFT
    h2.paragraph_format.space_before = Pt(12)
    h2.paragraph_format.space_after = Pt(5)
    h2.paragraph_format.keep_with_next = True
    h2.paragraph_format.line_spacing = 1.15

    # Heading 3 — 1.2.1, 3.2.1 ... (Italic matching MauBCMH.pdf!)
    h3 = doc.styles["Heading 3"]
    h3.font.name = "Times New Roman"
    h3.font.size = Pt(13)
    h3.font.bold = False
    h3.font.italic = True
    h3.font.color.rgb = NAVY_RGB
    h3.paragraph_format.alignment = WD_ALIGN_PARAGRAPH.LEFT
    h3.paragraph_format.space_before = Pt(8)
    h3.paragraph_format.space_after = Pt(4)
    h3.paragraph_format.keep_with_next = True
    h3.paragraph_format.line_spacing = 1.15

    # Heading 4 — #### deeper sub-heading if present
    h4 = doc.styles["Heading 4"]
    h4.font.name = "Times New Roman"
    h4.font.size = Pt(13)
    h4.font.bold = True
    h4.font.italic = True
    h4.font.color.rgb = DARK_SLATE_RGB
    h4.paragraph_format.alignment = WD_ALIGN_PARAGRAPH.LEFT
    h4.paragraph_format.space_before = Pt(6)
    h4.paragraph_format.space_after = Pt(3)
    h4.paragraph_format.keep_with_next = True


# ---------------------------------------------------------------------------
# Cover Page (Section 0 — strictly compliant with MauBCMH.pdf Page 1)
# ---------------------------------------------------------------------------

def build_cover_page(doc: Document):
    sec0 = doc.sections[0]
    set_section_page_setup(sec0)
    clear_header_footer(sec0)

    def add_c(text: str, size: float, bold: bool = False, italic: bool = False,
              sp_before: float = 0, sp_after: float = 4, color: RGBColor = BLACK_RGB):
        p = doc.add_paragraph()
        p.alignment = WD_ALIGN_PARAGRAPH.CENTER
        p.paragraph_format.space_before = Pt(sp_before)
        p.paragraph_format.space_after = Pt(sp_after)
        p.paragraph_format.line_spacing = 1.15
        r = p.add_run(text)
        set_run_font(r, "Times New Roman", size, bold=bold, italic=italic, color=color)
        return p

    add_c("TRƯỜNG ĐẠI HỌC CÔNG NGHỆ TP.HCM (HUTECH)", 14.0, bold=True, sp_before=6, sp_after=4)
    add_c("KHOA CÔNG NGHỆ THÔNG TIN", 14.0, bold=True, sp_before=0, sp_after=4)

    # Subtle centered accent divider under department name
    p_rule = doc.add_paragraph()
    p_rule.alignment = WD_ALIGN_PARAGRAPH.CENTER
    p_rule.paragraph_format.space_before = Pt(0)
    p_rule.paragraph_format.space_after = Pt(6)
    r_rule = p_rule.add_run("────────────────────────")
    set_run_font(r_rule, "Times New Roman", 11.0, color=NAVY_RGB)

    add_c("BÁO CÁO ĐỒ ÁN HỌC PHẦN", 24.0, bold=True, sp_before=38, sp_after=8, color=NAVY_RGB)
    add_c("Môn học: CMP180 - Lập trình mạng máy tính", 13.5, bold=False, sp_before=0, sp_after=34)

    add_c("HỆ THỐNG THÔNG BÁO KHẨN CẤP CHO TÒA NHÀ VĂN PHÒNG", 15.5, bold=True, sp_before=0, sp_after=6, color=BLACK_RGB)
    add_c("(AEGIS — EMERGENCY BROADCAST SYSTEM)", 14.0, bold=True, sp_before=0, sp_after=8, color=NAVY_RGB)
    add_c(
        "SIMULATION/TRAINING — không thay thế hệ thống báo cháy, sơ tán chứng nhận",
        11.0, italic=True, sp_before=0, sp_after=40, color=MUTED_RGB
    )

    add_c("Giảng viên hướng dẫn: ThS. Nguyễn Văn Cẩn", 13.0, bold=False, sp_before=0, sp_after=6)
    add_c("Nhóm thực hiện: AEGIS-EBS", 13.0, bold=True, sp_before=0, sp_after=12)

    # Neatly aligned 4-student block using tab stops (exact HUTECH MauBCMH layout)
    members = [
        ("Thành viên 1: Nguyễn Ngọc Tình", "- MSSV: 2380614851"),
        ("Thành viên 2: Bùi Thanh Long Ẩn", "- MSSV: 2380600103"),
        ("Thành viên 3: Nguyễn Hoàng Tùng", "- MSSV: 2380602485"),
        ("Thành viên 4: Võ Thành Đông", "- MSSV: 2380600518"),
    ]
    for name_col, id_col in members:
        p = doc.add_paragraph()
        p.alignment = WD_ALIGN_PARAGRAPH.LEFT
        p.paragraph_format.left_indent = Cm(1.4)
        p.paragraph_format.space_before = Pt(0)
        p.paragraph_format.space_after = Pt(5)
        p.paragraph_format.line_spacing = 1.2
        p.paragraph_format.tab_stops.add_tab_stop(Cm(10.0), WD_TAB_ALIGNMENT.LEFT)
        r1 = p.add_run(name_col)
        set_run_font(r1, "Times New Roman", 13.0)
        r2 = p.add_run("\t" + id_col)
        set_run_font(r2, "Times New Roman", 13.0)

    p_cls = doc.add_paragraph()
    p_cls.alignment = WD_ALIGN_PARAGRAPH.LEFT
    p_cls.paragraph_format.left_indent = Cm(1.4)
    p_cls.paragraph_format.space_before = Pt(18)
    p_cls.paragraph_format.space_after = Pt(6)
    p_cls.paragraph_format.tab_stops.add_tab_stop(Cm(10.0), WD_TAB_ALIGNMENT.LEFT)
    r_l = p_cls.add_run("Lớp: SE 2023–2027")
    set_run_font(r_l, "Times New Roman", 13.0)
    r_y = p_cls.add_run("\tNăm học: 2025 - 2026")
    set_run_font(r_y, "Times New Roman", 13.0)

    add_c("TP. Hồ Chí Minh, năm 2026", 12.5, italic=True, sp_before=24, sp_after=0, color=MUTED_RGB)


# ---------------------------------------------------------------------------
# Markdown Block Parsing
# ---------------------------------------------------------------------------

def parse_md_table(lines: List[str], start_idx: int) -> Tuple[List[List[str]], int]:
    rows: List[List[str]] = []
    i = start_idx
    while i < len(lines):
        s = lines[i].strip()
        if not s.startswith("|"):
            break
        # Split on unescaped |
        raw = s.strip("|")
        cells = [c.strip() for c in re.split(r"(?<!\\)\|", raw)]
        # Skip separator line like |---|---|
        if all(re.match(r"^:?-{2,}:?$", c.replace(" ", "")) for c in cells if c != ""):
            i += 1
            continue
        rows.append(cells)
        i += 1
    return rows, i


def add_styled_table(doc: Document, rows: List[List[str]]):
    if not rows:
        return
    ncols = max(len(r) for r in rows)
    norm_rows = [r + [""] * (ncols - len(r)) for r in rows]

    table = doc.add_table(rows=len(norm_rows), cols=ncols)
    table.alignment = WD_TABLE_ALIGNMENT.CENTER
    table.autofit = False
    set_table_borders(table)

    # Compute smart proportional column widths from plain text lengths
    col_weights = []
    for c in range(ncols):
        lengths = [len(strip_all_markdown_plain(norm_rows[r][c])) for r in range(len(norm_rows))]
        hdr_len = lengths[0] if lengths else 4
        # 85th percentile / median-like weight so one giant cell doesn't crush other columns
        sorted_l = sorted(lengths[1:]) if len(lengths) > 1 else lengths
        p80 = sorted_l[min(len(sorted_l) - 1, int(len(sorted_l) * 0.8))] if sorted_l else 6
        w = max(hdr_len * 0.85, p80, 5.0)
        # Cap extreme ratio
        w = min(w, 85.0)
        col_weights.append(w)

    total_w = sum(col_weights) or 1.0
    # Enforce minimum column width of 1.4 cm (or 0.95 cm for 6+ cols)
    min_w = 0.95 if ncols >= 6 else 1.4
    raw_widths = [max(min_w, USABLE_WIDTH_CM * (w / total_w)) for w in col_weights]
    scale = USABLE_WIDTH_CM / sum(raw_widths)
    col_widths_cm = [w * scale for w in raw_widths]

    # Font size adapts slightly to column count so tables stay crisp & readable
    body_pt = 11.0 if ncols <= 3 else (10.5 if ncols == 4 else (9.5 if ncols <= 6 else 8.8))
    hdr_pt = min(11.5, body_pt + 0.5)

    for r_idx, row_data in enumerate(norm_rows):
        row = table.rows[r_idx]
        set_row_cant_split(row)
        is_hdr = (r_idx == 0)
        if is_hdr:
            set_row_header(row)
        for c_idx, cell_text in enumerate(row_data):
            cell = row.cells[c_idx]
            cell.width = Cm(col_widths_cm[c_idx])
            cell.vertical_alignment = WD_ALIGN_VERTICAL.CENTER
            set_cell_margins(cell, top=55, bottom=55, left=85, right=85)
            if is_hdr:
                set_cell_shading(cell, TBL_HDR_HEX)
            elif r_idx % 2 == 0:
                set_cell_shading(cell, TBL_ALT_HEX)

            p = cell.paragraphs[0]
            p.alignment = WD_ALIGN_PARAGRAPH.LEFT
            p.paragraph_format.space_before = Pt(0)
            p.paragraph_format.space_after = Pt(0)
            p.paragraph_format.line_spacing = 1.15
            add_inline_markdown(
                p,
                cell_text,
                base_font="Times New Roman",
                base_size=hdr_pt if is_hdr else body_pt,
                base_bold=is_hdr,
                base_color=WHITE_RGB if is_hdr else BLACK_RGB,
                code_size=max(8.0, body_pt - 1.5),
            )

    # Small spacing after table
    sp = doc.add_paragraph()
    sp.paragraph_format.space_before = Pt(0)
    sp.paragraph_format.space_after = Pt(4)
    sp.paragraph_format.line_spacing = 1.0


def add_code_block(doc: Document, code_lines: List[str]):
    # Trim leading/trailing blank lines
    while code_lines and not code_lines[0].strip():
        code_lines.pop(0)
    while code_lines and not code_lines[-1].strip():
        code_lines.pop()
    if not code_lines:
        return

    max_len = max(len(l) for l in code_lines)
    # Adaptive font size so wide ASCII diagrams & long commands fit inside 16 cm cleanly
    if max_len <= 76:
        font_pt = 9.0
    elif max_len <= 92:
        font_pt = 8.0
    elif max_len <= 108:
        font_pt = 7.2
    else:
        font_pt = 6.5

    # Wrap in a single-cell shaded table for rock-solid box rendering across Word & LibreOffice!
    tbl = doc.add_table(rows=1, cols=1)
    tbl.alignment = WD_TABLE_ALIGNMENT.CENTER
    tbl.autofit = False
    cell = tbl.rows[0].cells[0]
    cell.width = Cm(USABLE_WIDTH_CM)
    set_cell_shading(cell, CODE_BG_HEX)
    set_cell_margins(cell, top=80, bottom=80, left=130, right=110)

    # Left thick navy accent + thin outer border
    tcPr = cell._tc.get_or_add_tcPr()
    tcBorders = parse_xml(
        f'<w:tcBorders {nsdecls("w")}>'
        f'  <w:top w:val="single" w:sz="4" w:space="0" w:color="{BORDER_HEX}"/>'
        f'  <w:bottom w:val="single" w:sz="4" w:space="0" w:color="{BORDER_HEX}"/>'
        f'  <w:right w:val="single" w:sz="4" w:space="0" w:color="{BORDER_HEX}"/>'
        f'  <w:left w:val="single" w:sz="18" w:space="0" w:color="{NAVY_HEX}"/>'
        f'</w:tcBorders>'
    )
    tcPr.append(tcBorders)
    # Keep short diagrams together; allow long code snippets (>30 lines) to split cleanly across pages
    if len(code_lines) <= 28:
        set_row_cant_split(tbl.rows[0])

    p = cell.paragraphs[0]
    p.alignment = WD_ALIGN_PARAGRAPH.LEFT
    p.paragraph_format.space_before = Pt(0)
    p.paragraph_format.space_after = Pt(0)
    p.paragraph_format.line_spacing = 1.08

    full_code = "\n".join(code_lines)
    r = p.add_run(full_code)
    set_run_font(r, "Courier New", font_pt, bold=False, color=DARK_SLATE_RGB)

    sp = doc.add_paragraph()
    sp.paragraph_format.space_before = Pt(0)
    sp.paragraph_format.space_after = Pt(4)
    sp.paragraph_format.line_spacing = 1.0


def add_callout_box(doc: Document, lines: List[str]):
    text = " ".join(l.strip() for l in lines if l.strip())
    if not text:
        return
    p = doc.add_paragraph()
    p.alignment = WD_ALIGN_PARAGRAPH.JUSTIFY
    p.paragraph_format.left_indent = Cm(0.4)
    p.paragraph_format.right_indent = Cm(0.3)
    p.paragraph_format.space_before = Pt(4)
    p.paragraph_format.space_after = Pt(8)
    p.paragraph_format.line_spacing = 1.22
    set_para_shading(p, CALLOUT_BG_HEX)
    set_para_borders(p, left_color=NAVY_HEX, left_sz=18, box_color=BORDER_HEX, box_sz=4, space=6)
    add_inline_markdown(p, text, base_size=12.0, base_italic=True, base_color=DARK_SLATE_RGB)


def add_embedded_image(doc: Document, img_path: Path, max_w_cm: float = 15.2, max_h_cm: float = 18.0) -> bool:
    if not img_path.exists():
        print(f"WARNING: image not found: {img_path}", file=sys.stderr)
        return False
    with Image.open(img_path) as im:
        w_px, h_px = im.size
    ratio = w_px / max(h_px, 1)
    target_w = max_w_cm
    target_h = target_w / ratio
    if target_h > max_h_cm:
        target_h = max_h_cm
        target_w = target_h * ratio

    p = doc.add_paragraph()
    p.alignment = WD_ALIGN_PARAGRAPH.CENTER
    p.paragraph_format.space_before = Pt(8)
    p.paragraph_format.space_after = Pt(3)
    p.paragraph_format.keep_with_next = True
    run = p.add_run()
    run.add_picture(str(img_path), width=Cm(target_w))
    return True


def add_caption_paragraph(doc: Document, text: str, is_table: bool, bm_id: int, bm_name: str):
    p = doc.add_paragraph()
    p.alignment = WD_ALIGN_PARAGRAPH.CENTER
    if is_table:
        p.paragraph_format.space_before = Pt(8)
        p.paragraph_format.space_after = Pt(4)
        p.paragraph_format.keep_with_next = True
    else:
        p.paragraph_format.space_before = Pt(4)
        p.paragraph_format.space_after = Pt(10)
        p.paragraph_format.keep_with_next = False
    p.paragraph_format.line_spacing = 1.15
    add_bookmark(p, bm_id, bm_name)
    add_inline_markdown(p, text, base_size=12.0, base_italic=(not is_table), base_color=BLACK_RGB)
    return p


def add_toc_entry_line(p_container_doc: Document, insert_before_elem, label: str,
                       bm_name: str, indent_cm: float = 0.0, bold: bool = False,
                       italic: bool = False, size_pt: float = 12.5, space_after: float = 3.0,
                       roman: bool = False):
    """Create a dot-leader TOC / List-of-Tables / List-of-Figures line with live PAGEREF."""
    p = p_container_doc.add_paragraph()
    p.alignment = WD_ALIGN_PARAGRAPH.LEFT
    p.paragraph_format.left_indent = Cm(indent_cm)
    p.paragraph_format.space_before = Pt(0)
    p.paragraph_format.space_after = Pt(space_after)
    p.paragraph_format.line_spacing = 1.18
    p.paragraph_format.tab_stops.add_tab_stop(
        Cm(USABLE_WIDTH_CM), WD_TAB_ALIGNMENT.RIGHT, WD_TAB_LEADER.DOTS
    )
    r_lbl = p.add_run(label)
    set_run_font(r_lbl, "Times New Roman", size_pt, bold=bold, italic=italic, color=BLACK_RGB)
    r_tab = p.add_run("\t")
    set_run_font(r_tab, "Times New Roman", size_pt)
    field_code = f"PAGEREF {bm_name} \\* roman \\h" if roman else f"PAGEREF {bm_name} \\h"
    add_field_to_paragraph(p, field_code, placeholder="i" if roman else "1",
                           size_pt=size_pt, bold=bold, color=BLACK_RGB)
    if insert_before_elem is not None:
        insert_before_elem.addprevious(p._p)
    return p


# ---------------------------------------------------------------------------
# Main Builder
# ---------------------------------------------------------------------------

def build_docx(input_md: Path = INPUT_MD, output_docx: Path = OUTPUT_DOCX):
    md_text = input_md.read_text(encoding="utf-8")
    lines = md_text.splitlines()

    doc = Document()
    configure_styles(doc)
    enable_update_fields_on_open(doc)

    # ── Section 0: Cover Page ──
    build_cover_page(doc)

    # ── Section 1: Front Matter (Roman numerals i, ii, iii...) ──
    sec1 = doc.add_section(WD_SECTION.NEW_PAGE)
    set_section_page_setup(sec1)
    set_section_page_number_format(sec1, fmt="lowerRoman", start=1)
    set_centered_page_footer(sec1)

    # Trackers for dynamic TOC, List of Tables, and List of Figures
    bm_counter = 100
    toc_entries: List[Tuple[int, str, str]] = []       # (level 1/2/3, label, bm_name)
    table_entries: List[Tuple[str, str]] = []          # (label, bm_name)
    figure_entries: List[Tuple[str, str]] = []         # (label, bm_name)
    embedded_img_rels: set[str] = set()
    max_chap3_fig_num = 0

    def next_bm(prefix: str) -> Tuple[int, str]:
        nonlocal bm_counter
        bm_counter += 1
        return bm_counter, f"{prefix}_{bm_counter}"

    # Placeholders where TOC / List of Tables / List of Figures will be inserted after body pass
    toc_anchor_p = None
    lot_anchor_p = None
    lof_anchor_p = None

    # Pre-scan BAO-CAO.md for existing chapter 3 figure numbers & embedded image paths
    for l in lines:
        m_img = re.search(r"!\[[^\]]*\]\(([^)]+)\)", l)
        if m_img:
            resolved = (REPORT_DIR / m_img.group(1)).resolve()
            try:
                embedded_img_rels.add(resolved.relative_to(REPO_ROOT).as_posix())
            except ValueError:
                pass
        m_fig = re.match(r"^\*\*Hình\s+3\.(\d+)\.\*\*", l.strip())
        if m_fig:
            max_chap3_fig_num = max(max_chap3_fig_num, int(m_fig.group(1)))

    # Track supplemental figures to inject right before leaving a matching subsection
    pending_supp_by_prefix: dict[str, List[dict]] = {}
    for sf in SUPPLEMENTAL_FIGURES:
        if sf["rel_path"] not in embedded_img_rels and (REPO_ROOT / sf["rel_path"]).exists():
            pending_supp_by_prefix.setdefault(sf["after_heading_prefix"], []).append(sf)

    def flush_supplemental_for(prefix: Optional[str]):
        nonlocal max_chap3_fig_num
        if not prefix or prefix not in pending_supp_by_prefix:
            return
        items = pending_supp_by_prefix.pop(prefix)
        for sf in items:
            max_chap3_fig_num += 1
            fig_num = f"3.{max_chap3_fig_num}"
            img_abs = REPO_ROOT / sf["rel_path"]
            if add_embedded_image(doc, img_abs, max_w_cm=15.0, max_h_cm=17.5):
                cap_md = f"**Hình {fig_num}.** {sf['caption_body']}"
                bid, bname = next_bm("fig")
                add_caption_paragraph(doc, cap_md, is_table=False, bm_id=bid, bm_name=bname)
                figure_entries.append((strip_all_markdown_plain(cap_md), bname))
                embedded_img_rels.add(sf["rel_path"])

    # State machine over lines of BAO-CAO.md
    mode = "PREAMBLE"  # PREAMBLE | LOI_CAM_DOAN | MUC_LUC | VIET_TAT | DM_BANG | DM_HINH | BODY
    in_section_2 = False
    current_sub_prefix: Optional[str] = None
    i = 0
    n = len(lines)

    while i < n:
        line = lines[i]
        s = line.strip()

        # Skip top preamble before ## LỜI CAM ĐOAN
        if mode == "PREAMBLE":
            if re.match(r"^##\s+LỜI CAM ĐOAN", s, re.IGNORECASE):
                mode = "LOI_CAM_DOAN"
                # Heading 1 for Lời cam đoan (no extra page break needed on first page of sec1)
                p = doc.add_paragraph(style="Heading 1")
                bid, bname = next_bm("sec")
                add_bookmark(p, bid, bname)
                r = p.add_run("LỜI CAM ĐOAN")
                set_run_font(r, "Times New Roman", 15.0, bold=True, color=NAVY_RGB)
                toc_entries.append((1, "LỜI CAM ĐOAN", bname))
            i += 1
            continue

        # Detect major ## section transitions
        if s.startswith("## ") and not s.startswith("### "):
            title_raw = s[3:].strip()
            title_plain = strip_all_markdown_plain(title_raw)
            title_upper = title_plain.upper()

            # Flush any pending supplemental figures from prior subsection
            flush_supplemental_for(current_sub_prefix)
            current_sub_prefix = None

            if title_upper.startswith("MỤC LỤC"):
                mode = "MUC_LUC"
                p = doc.add_paragraph(style="Heading 1")
                p.paragraph_format.page_break_before = True
                r = p.add_run("MỤC LỤC")
                set_run_font(r, "Times New Roman", 15.0, bold=True, color=NAVY_RGB)
                # Anchor paragraph (will be removed or kept subtle after inserting entries)
                toc_anchor_p = doc.add_paragraph()
                toc_anchor_p.paragraph_format.space_before = Pt(0)
                toc_anchor_p.paragraph_format.space_after = Pt(0)
                i += 1
                continue

            if title_upper.startswith("DANH MỤC KÝ HIỆU"):
                mode = "VIET_TAT"
                p = doc.add_paragraph(style="Heading 1")
                p.paragraph_format.page_break_before = True
                bid, bname = next_bm("sec")
                add_bookmark(p, bid, bname)
                r = p.add_run("DANH MỤC KÝ HIỆU VÀ CHỮ VIẾT TẮT")
                set_run_font(r, "Times New Roman", 15.0, bold=True, color=NAVY_RGB)
                toc_entries.append((1, "DANH MỤC KÝ HIỆU VÀ CHỮ VIẾT TẮT", bname))
                i += 1
                continue

            if title_upper.startswith("DANH MỤC BẢNG") or title_upper.startswith("DANH MỤC CÁC BẢNG"):
                mode = "DM_BANG"
                p = doc.add_paragraph(style="Heading 1")
                p.paragraph_format.page_break_before = True
                bid, bname = next_bm("sec")
                add_bookmark(p, bid, bname)
                r = p.add_run("DANH MỤC CÁC BẢNG")
                set_run_font(r, "Times New Roman", 15.0, bold=True, color=NAVY_RGB)
                toc_entries.append((1, "DANH MỤC CÁC BẢNG", bname))
                lot_anchor_p = doc.add_paragraph()
                lot_anchor_p.paragraph_format.space_before = Pt(0)
                lot_anchor_p.paragraph_format.space_after = Pt(0)
                i += 1
                continue

            if title_upper.startswith("DANH MỤC HÌNH") or title_upper.startswith("DANH MỤC CÁC HÌNH"):
                mode = "DM_HINH"
                p = doc.add_paragraph(style="Heading 1")
                p.paragraph_format.page_break_before = True
                bid, bname = next_bm("sec")
                add_bookmark(p, bid, bname)
                r = p.add_run("DANH MỤC CÁC HÌNH VẼ, ĐỒ THỊ")
                set_run_font(r, "Times New Roman", 15.0, bold=True, color=NAVY_RGB)
                toc_entries.append((1, "DANH MỤC CÁC HÌNH VẼ, ĐỒ THỊ", bname))
                lof_anchor_p = doc.add_paragraph()
                lof_anchor_p.paragraph_format.space_before = Pt(0)
                lof_anchor_p.paragraph_format.space_after = Pt(0)
                i += 1
                continue

            # Entering Main Body (CHƯƠNG 1, CHƯƠNG 2, ..., TÀI LIỆU THAM KHẢO, PHỤ LỤC)
            mode = "BODY"
            if not in_section_2:
                sec2 = doc.add_section(WD_SECTION.NEW_PAGE)
                set_section_page_setup(sec2)
                set_section_page_number_format(sec2, fmt="decimal", start=1)
                set_centered_page_footer(sec2)
                in_section_2 = True
                p = doc.add_paragraph(style="Heading 1")
            else:
                p = doc.add_paragraph(style="Heading 1")
                p.paragraph_format.page_break_before = True

            bid, bname = next_bm("ch")
            add_bookmark(p, bid, bname)
            r = p.add_run(title_plain.upper())
            set_run_font(r, "Times New Roman", 15.0, bold=True, color=NAVY_RGB)
            toc_entries.append((1, title_plain, bname))
            i += 1
            continue

        # Inside MUC_LUC / DM_BANG / DM_HINH: skip manual MD placeholders (we populate dynamically!)
        if mode in ("MUC_LUC", "DM_BANG", "DM_HINH"):
            i += 1
            continue

        # Inside LOI_CAM_DOAN: format body + HUTECH signature block
        if mode == "LOI_CAM_DOAN":
            if not s:
                i += 1
                continue
            # Detect student signature lines in MD and format them cleanly in HUTECH style
            if re.search(r"23806\d{5}", s):
                # Collect consecutive student lines
                sign_lines = []
                while i < n:
                    cur = lines[i].strip()
                    if cur.startswith("## "):
                        break
                    if cur:
                        sign_lines.append(cur)
                    i += 1
                p_date = doc.add_paragraph()
                p_date.alignment = WD_ALIGN_PARAGRAPH.RIGHT
                p_date.paragraph_format.space_before = Pt(18)
                p_date.paragraph_format.space_after = Pt(6)
                r = p_date.add_run("TP. Hồ Chí Minh, ngày ..... tháng ..... năm 2026")
                set_run_font(r, "Times New Roman", 13.0, italic=True)

                for txt, bld, itl, spb in [
                    ("Nhóm thực hiện", True, False, 4),
                    ("(Ký và ghi rõ họ tên)", False, True, 0),
                ]:
                    ps = doc.add_paragraph()
                    ps.alignment = WD_ALIGN_PARAGRAPH.RIGHT
                    ps.paragraph_format.right_indent = Cm(1.4)
                    ps.paragraph_format.space_before = Pt(spb)
                    ps.paragraph_format.space_after = Pt(4)
                    rr = ps.add_run(txt)
                    set_run_font(rr, "Times New Roman", 13.0, bold=bld, italic=itl)

                for idx_s, sl in enumerate(sign_lines):
                    ps = doc.add_paragraph()
                    ps.alignment = WD_ALIGN_PARAGRAPH.RIGHT
                    ps.paragraph_format.right_indent = Cm(0.8)
                    ps.paragraph_format.space_before = Pt(24 if idx_s == 0 else 18)
                    ps.paragraph_format.space_after = Pt(2)
                    rr = ps.add_run(strip_all_markdown_plain(sl))
                    set_run_font(rr, "Times New Roman", 13.0, bold=False)
                continue
            else:
                p = doc.add_paragraph()
                p.paragraph_format.first_line_indent = Cm(1.0)
                add_inline_markdown(p, s, base_size=13.0)
                i += 1
                continue

        # ── Generic rendering for VIET_TAT & BODY ──
        if not s:
            i += 1
            continue

        # Horizontal rules -> skip cleanly
        if re.match(r"^[-*_]{3,}$", s):
            i += 1
            continue

        # Fenced code blocks
        if s.startswith("```"):
            code_lines: List[str] = []
            i += 1
            while i < n and not lines[i].strip().startswith("```"):
                code_lines.append(lines[i].rstrip())
                i += 1
            i += 1  # consume closing ```
            add_code_block(doc, code_lines)
            continue

        # Heading 2 (###)
        if s.startswith("### ") and not s.startswith("#### "):
            flush_supplemental_for(current_sub_prefix)
            h_text = strip_all_markdown_plain(s[4:].strip())
            m_num = re.match(r"^(\d+\.\d+(?:\.\d+)?)", h_text)
            current_sub_prefix = m_num.group(1) if m_num else None
            p = doc.add_paragraph(style="Heading 2")
            bid, bname = next_bm("h2")
            add_bookmark(p, bid, bname)
            r = p.add_run(h_text)
            set_run_font(r, "Times New Roman", 13.5, bold=True, color=NAVY_RGB)
            toc_entries.append((2, h_text, bname))
            i += 1
            continue

        # Heading 3 (####)
        if s.startswith("#### "):
            flush_supplemental_for(current_sub_prefix)
            h_text = strip_all_markdown_plain(s[5:].strip())
            m_num = re.match(r"^(\d+\.\d+\.\d+)", h_text)
            current_sub_prefix = m_num.group(1) if m_num else None
            p = doc.add_paragraph(style="Heading 3")
            bid, bname = next_bm("h3")
            add_bookmark(p, bid, bname)
            r = p.add_run(h_text)
            set_run_font(r, "Times New Roman", 13.0, bold=False, italic=True, color=NAVY_RGB)
            toc_entries.append((3, h_text, bname))
            i += 1
            continue

        # Markdown Tables
        if s.startswith("|") and i + 1 < n and re.match(r"^\|[\s:|-]+\|$", lines[i + 1].strip()):
            rows, next_i = parse_md_table(lines, i)
            add_styled_table(doc, rows)
            i = next_i
            continue

        # Blockquotes (> ...)
        if s.startswith(">"):
            bq_lines: List[str] = []
            while i < n and lines[i].strip().startswith(">"):
                bq_lines.append(lines[i].strip().lstrip(">").strip())
                i += 1
            add_callout_box(doc, bq_lines)
            continue

        # Table Caption (**Bảng X.Y.** ...)
        if re.match(r"^(\*\*|\*)?Bảng\s+\d+\.\d+", s):
            bid, bname = next_bm("tbl")
            add_caption_paragraph(doc, s, is_table=True, bm_id=bid, bm_name=bname)
            table_entries.append((strip_all_markdown_plain(s), bname))
            i += 1
            continue

        # Figure Caption (**Hình X.Y.** ...) — check if immediately followed by ![alt](path)
        if re.match(r"^(\*\*|\*)?Hình\s+\d+\.\d+", s):
            # Look ahead past blank lines for an image line
            j = i + 1
            while j < n and not lines[j].strip():
                j += 1
            m_next_img = re.match(r"^!\[([^\]]*)\]\(([^)]+)\)$", lines[j].strip()) if j < n else None
            if m_next_img:
                img_rel = m_next_img.group(2).strip()
                img_abs = (REPORT_DIR / img_rel).resolve()
                add_embedded_image(doc, img_abs)
                bid, bname = next_bm("fig")
                add_caption_paragraph(doc, s, is_table=False, bm_id=bid, bm_name=bname)
                figure_entries.append((strip_all_markdown_plain(s), bname))
                i = j + 1
                continue
            else:
                bid, bname = next_bm("fig")
                add_caption_paragraph(doc, s, is_table=False, bm_id=bid, bm_name=bname)
                figure_entries.append((strip_all_markdown_plain(s), bname))
                i += 1
                continue

        # Standalone Markdown Image ![alt](path)
        m_img = re.match(r"^!\[([^\]]*)\]\(([^)]+)\)$", s)
        if m_img:
            alt_text = m_img.group(1).strip()
            img_rel = m_img.group(2).strip()
            img_abs = (REPORT_DIR / img_rel).resolve()
            add_embedded_image(doc, img_abs)
            # Check if next non-empty line is already a Hình caption
            j = i + 1
            while j < n and not lines[j].strip():
                j += 1
            if not (j < n and re.match(r"^(\*\*|\*)?Hình\s+\d+\.\d+", lines[j].strip())):
                if alt_text:
                    max_chap3_fig_num += 1
                    cap_md = f"**Hình 3.{max_chap3_fig_num}.** {alt_text}"
                    bid, bname = next_bm("fig")
                    add_caption_paragraph(doc, cap_md, is_table=False, bm_id=bid, bm_name=bname)
                    figure_entries.append((strip_all_markdown_plain(cap_md), bname))
            i += 1
            continue

        # Unordered bullet list (- or * or indented)
        m_ul = re.match(r"^(\s*)[-*]\s+(.+)$", line)
        if m_ul:
            indent_spaces = len(m_ul.group(1))
            level = min(2, indent_spaces // 2)
            bullet_char = "•" if level == 0 else ("◦" if level == 1 else "▪")
            p = doc.add_paragraph()
            p.alignment = WD_ALIGN_PARAGRAPH.JUSTIFY
            left_cm = 0.65 + level * 0.55
            p.paragraph_format.left_indent = Cm(left_cm)
            p.paragraph_format.first_line_indent = Cm(-0.4)
            p.paragraph_format.space_before = Pt(0)
            p.paragraph_format.space_after = Pt(3.5)
            p.paragraph_format.line_spacing = 1.25
            r_b = p.add_run(f"{bullet_char}  ")
            set_run_font(r_b, "Times New Roman", 13.0, bold=(level == 0), color=NAVY_RGB)
            add_inline_markdown(p, m_ul.group(2).strip(), base_size=13.0)
            i += 1
            continue

        # Ordered list (1. / 2. / [1] references)
        m_ol = re.match(r"^(\s*)(\d+\.)\s+(.+)$", line)
        if m_ol:
            indent_spaces = len(m_ol.group(1))
            level = min(2, indent_spaces // 2)
            p = doc.add_paragraph()
            p.alignment = WD_ALIGN_PARAGRAPH.JUSTIFY
            left_cm = 0.75 + level * 0.55
            p.paragraph_format.left_indent = Cm(left_cm)
            p.paragraph_format.first_line_indent = Cm(-0.55)
            p.paragraph_format.space_before = Pt(0)
            p.paragraph_format.space_after = Pt(3.5)
            p.paragraph_format.line_spacing = 1.25
            r_num = p.add_run(m_ol.group(2) + " ")
            set_run_font(r_num, "Times New Roman", 13.0, bold=True, color=NAVY_RGB)
            add_inline_markdown(p, m_ol.group(3).strip(), base_size=13.0)
            i += 1
            continue

        # Bibliography entry [1] ...
        m_ref = re.match(r"^(\[\d+\])\s+(.+)$", s)
        if m_ref:
            p = doc.add_paragraph()
            p.alignment = WD_ALIGN_PARAGRAPH.JUSTIFY
            p.paragraph_format.left_indent = Cm(0.95)
            p.paragraph_format.first_line_indent = Cm(-0.95)
            p.paragraph_format.space_before = Pt(0)
            p.paragraph_format.space_after = Pt(5)
            p.paragraph_format.line_spacing = 1.25
            r_ref = p.add_run(m_ref.group(1) + " ")
            set_run_font(r_ref, "Times New Roman", 13.0, bold=True, color=NAVY_RGB)
            add_inline_markdown(p, m_ref.group(2).strip(), base_size=13.0)
            i += 1
            continue

        # Standard prose paragraph (merge consecutive non-special lines)
        para_parts = [s]
        i += 1
        while i < n:
            nxt = lines[i]
            ns = nxt.strip()
            if (
                not ns
                or ns.startswith("#")
                or ns.startswith("```")
                or ns.startswith(">")
                or ns.startswith("|")
                or ns.startswith("![")
                or re.match(r"^[-*_]{3,}$", ns)
                or re.match(r"^\s*[-*]\s+", nxt)
                or re.match(r"^\s*\d+\.\s+", nxt)
                or re.match(r"^\[\d+\]\s+", ns)
                or re.match(r"^(\*\*|\*)?(Bảng|Hình)\s+\d+\.\d+", ns)
            ):
                break
            para_parts.append(ns)
            i += 1

        p = doc.add_paragraph()
        p.alignment = WD_ALIGN_PARAGRAPH.JUSTIFY
        p.paragraph_format.first_line_indent = Cm(0.75)
        add_inline_markdown(p, " ".join(para_parts), base_size=13.0)

    # Flush any remaining supplemental figures
    flush_supplemental_for(current_sub_prefix)

    # ── Populate Dynamic TOC, List of Tables, and List of Figures ──
    if toc_anchor_p is not None:
        anchor_el = toc_anchor_p._p
        for lvl, label, bname in toc_entries:
            indent = 0.0 if lvl == 1 else (0.6 if lvl == 2 else 1.25)
            is_roman = bname.startswith("sec_")
            add_toc_entry_line(
                doc, anchor_el, label, bname,
                indent_cm=indent,
                bold=(lvl == 1),
                italic=(lvl == 3),
                size_pt=12.5 if lvl <= 2 else 12.0,
                space_after=4.0 if lvl == 1 else 2.5,
                roman=is_roman,
            )
        anchor_el.getparent().remove(anchor_el)

    if lot_anchor_p is not None:
        anchor_el = lot_anchor_p._p
        for label, bname in table_entries:
            short = smart_trim_caption(label, max_len=104)
            add_toc_entry_line(
                doc, anchor_el, short, bname,
                indent_cm=0.0, bold=False, size_pt=12.0, space_after=3.0
            )
        anchor_el.getparent().remove(anchor_el)

    if lof_anchor_p is not None:
        anchor_el = lof_anchor_p._p
        for label, bname in figure_entries:
            short = smart_trim_caption(label, max_len=104)
            add_toc_entry_line(
                doc, anchor_el, short, bname,
                indent_cm=0.0, bold=False, size_pt=12.0, space_after=3.0
            )
        anchor_el.getparent().remove(anchor_el)

    output_docx.parent.mkdir(parents=True, exist_ok=True)
    doc.save(str(output_docx))

    # Self-audit for raw markdown leakage in non-code paragraphs & table cells
    leaks = []
    for idx_p, p in enumerate(doc.paragraphs):
        t = p.text
        if "**" in t or "](" in t or re.search(r"(^|\s)#{2,4}\s", t):
            leaks.append((f"P{idx_p}", t[:90]))
    for idx_t, tbl in enumerate(doc.tables):
        # Skip single-cell code boxes
        if len(tbl.rows) == 1 and len(tbl.columns) == 1:
            continue
        for r_i, row in enumerate(tbl.rows):
            for c_i, cell in enumerate(row.cells):
                t = cell.text
                if "**" in t or "](" in t:
                    leaks.append((f"T{idx_t}({r_i},{c_i})", t[:90]))

    print(
        f"Generated {output_docx} ({output_docx.stat().st_size:,} bytes) | "
        f"TOC={len(toc_entries)}, Tables={len(table_entries)}, Figures={len(figure_entries)}, "
        f"Images={len(doc.inline_shapes)}, MarkdownLeaks={len(leaks)}"
    )
    if leaks:
        print("WARNING: Potential raw markdown leaks:", leaks[:10], file=sys.stderr)
    return len(leaks)


if __name__ == "__main__":
    rc = build_docx()
    sys.exit(0 if rc == 0 else 1)
