"""Sinh trang HTML hướng dẫn lắp ráp từng bước (Zone Beacon trên 2 breadboard dựng dọc).

python -I html_guide.py <đường-dẫn-file-html>
"""
import html
import json
import sys

OUT = sys.argv[1]

# ---------------------------------------------------------------- hình học
P = 18
X0 = 70
Y0 = 70
ROWS = {
    "T": dict(zip("abcde", range(3, 8))) | dict(zip("fghij", range(10, 15))),
    "P": dict(zip("abcde", range(17, 22))) | dict(zip("fghij", range(24, 29))),
}
RAIL = {"T-": 0, "T+": 1, "P-": 30.5, "P+": 31.5}


def X(u):
    return X0 + u * P


def Y(c):
    return Y0 + (c - 1) * P


def H(b, r, c):
    return (X(ROWS[b][r]), Y(c))


def RL(name, c):
    return (X(RAIL[name]), Y(c))


TFT_X = X(37.5)          # cột chân của màn hình
TFT_Y0 = Y(2)            # chân VCC
W = int(TFT_X + 260)
HT = int(Y(63) + 96)

# ------------------------------------------------------------- phần tử SVG
items = []      # (step, id, svg)


def item(step, iid, svg):
    items.append((step, iid, svg))


def wire_svg(p, q, color, w=3.2, curve=0.0):
    (x1, y1), (x2, y2) = p, q
    if curve:
        mx, my = (x1 + x2) / 2, (y1 + y2) / 2
        dx, dy = x2 - x1, y2 - y1
        cx, cy = mx - dy * curve, my + dx * curve
        path = f'M {x1} {y1} Q {cx} {cy} {x2} {y2}'
    else:
        path = f'M {x1} {y1} L {x2} {y2}'
    return (f'<path d="{path}" fill="none" stroke="#000" stroke-opacity=".35" stroke-width="{w+2}" stroke-linecap="round"/>'
            f'<path d="{path}" fill="none" stroke="{color}" stroke-width="{w}" stroke-linecap="round"/>'
            f'<circle cx="{x1}" cy="{y1}" r="4.5" fill="{color}" stroke="#000" stroke-width="1"/>'
            f'<circle cx="{x2}" cy="{y2}" r="4.5" fill="{color}" stroke="#000" stroke-width="1"/>')


BANDS = {"220Ω": ("#d42020", "#d42020", "#7a4a1e"), "1K": ("#7a4a1e", "#1a1a1a", "#d42020")}


def resistor_svg(p, q, label):
    (x, y1), (_, y2) = p, q
    my = (y1 + y2) / 2
    b = "".join(f'<rect x="{x-7}" y="{my-15+i*7}" width="14" height="4" fill="{c}"/>' for i, c in enumerate(BANDS[label]))
    return (f'<line x1="{x}" y1="{y1}" x2="{x}" y2="{y2}" stroke="#888" stroke-width="2"/>'
            f'<circle cx="{x}" cy="{y1}" r="3" fill="#888"/><circle cx="{x}" cy="{y2}" r="3" fill="#888"/>'
            f'<rect x="{x-7}" y="{my-22}" width="14" height="44" rx="6" fill="#e6cf9e" stroke="#a88a52"/>{b}'
            f'<rect x="{x-7}" y="{my+12}" width="14" height="3" fill="#c9a227"/>'
            f'<text x="{x-11}" y="{my+4}" font-size="10" text-anchor="end" fill="#6b4f1d">{label}</text>'
            f'<title>Điện trở {label}</title>')


# ---- bước 1: board
board = []
board.append(f'<rect x="{X(-0.8)}" y="{Y(1)-40}" width="{X(15)-X(-0.8)}" height="{Y(63)-Y(1)+60}" rx="6" fill="#f6f6f1" stroke="#999"/>')
board.append(f'<rect x="{X(16)}" y="{Y(1)-40}" width="{X(32.3)-X(16)}" height="{Y(63)-Y(1)+60}" rx="6" fill="#f6f6f1" stroke="#999"/>')
board.append(f'<text x="{X(7)}" y="{Y(1)-48}" font-size="14" font-weight="bold" text-anchor="middle">BOARD T (trái)</text>')
board.append(f'<text x="{X(24)}" y="{Y(1)-48}" font-size="14" font-weight="bold" text-anchor="middle">BOARD P (phải)</text>')
for name, col in (("T-", "#1f5fbf"), ("T+", "#d22"), ("P-", "#1f5fbf"), ("P+", "#d22")):
    x = X(RAIL[name])
    board.append(f'<line x1="{x}" y1="{Y(1)}" x2="{x}" y2="{Y(63)}" stroke="{col}" stroke-width="2"/>')
    board.append(f'<text x="{x}" y="{Y(1)-14}" font-size="13" fill="{col}" font-weight="bold" text-anchor="middle">{"−" if name[1]=="-" else "+"}</text>')
    for c in range(1, 64):
        board.append(f'<rect x="{x-3}" y="{Y(c)-3}" width="6" height="6" fill="#c4c4c4"/>')
for b in "TP":
    for r, u in ROWS[b].items():
        board.append(f'<text x="{X(u)}" y="{Y(1)-14}" font-size="11" fill="#555" text-anchor="middle">{r}</text>')
        for c in range(1, 64):
            board.append(f'<rect x="{X(u)-3}" y="{Y(c)-3}" width="6" height="6" fill="#c4c4c4"/>')
for c in (1, 5, 10, 15, 20, 25, 30, 35, 40, 45, 50, 55, 60):
    board.append(f'<text x="{X(-0.8)-6}" y="{Y(c)+4}" font-size="10" fill="#888" text-anchor="end">{c}</text>')
    board.append(f'<text x="{X(15.5)}" y="{Y(c)+4}" font-size="10" fill="#888" text-anchor="middle">{c}</text>')
    board.append(f'<text x="{X(32.3)+6}" y="{Y(c)+4}" font-size="10" fill="#888">{c}</text>')
BOARD_SVG = "".join(board)

# ---- bước 2: ESP32
left, right = X(7) - 12, X(17) + 12
top, bot = Y(1) - 14, Y(22) + 14
e = [f'<rect x="{left}" y="{top}" width="{right-left}" height="{bot-top+60}" rx="4" fill="#1d1d1d" fill-opacity="0.9"/>',
     f'<rect x="{left+30}" y="{bot}" width="{right-left-60}" height="58" fill="#333" stroke="#666"/>',
     f'<text x="{(left+right)/2}" y="{bot+34}" font-size="10" fill="#aaa" text-anchor="middle">anten</text>']
for dx in (40, 110):
    e.append(f'<rect x="{left+dx}" y="{top-26}" width="40" height="30" rx="5" fill="#aaa"/>'
             f'<text x="{left+dx+20}" y="{top-8}" font-size="9" text-anchor="middle">USB</text>')
e.append(f'<text x="{(left+right)/2}" y="{Y(11)}" font-size="15" fill="#fff" text-anchor="middle" font-weight="bold" transform="rotate(90 {(left+right)/2} {Y(11)})">ESP32-S3 N16R8</text>')
ROW1 = ["GND", "5V", "14", "13", "12", "11", "10", "9", "46", "3", "8", "18", "17", "16", "15", "7", "6", "5", "4", "RST", "3V3", "3V3"]
ROW2 = ["GND", "GND", "19", "20", "21", "47", "48", "45", "0", "35", "36", "37", "38", "39", "40", "41", "42", "2", "1", "RX", "TX", "GND"]
USED = {"4", "5", "6", "7", "8", "9", "10", "11", "12", "13", "15", "16", "17", "18"}
PIN_STYLE = {"GND": ("#111", "#fff"), "5V": ("#e02020", "#ff8080"), "3V3": ("#ff8c00", "#ffb347")}


def pin_svg(x, y, n, anchor):
    fill, txt = PIN_STYLE.get(n, ("#2ecc40", "#7dff8a") if n in USED else ("#e8c400", "#bbb"))
    stroke = ' stroke="#fff" stroke-width="1"' if n == "GND" else ""
    tx = x - 9 if anchor == "end" else x + 9
    w = "bold" if n in PIN_STYLE or n in USED else "normal"
    return (f'<rect x="{x-4.5}" y="{y-4.5}" width="9" height="9" fill="{fill}"{stroke}/>'
            f'<text x="{tx}" y="{y+4}" font-size="9.5" font-weight="{w}" fill="{txt}" text-anchor="{anchor}">{n}</text>')


for i, n in enumerate(ROW1):
    x, y = H("P", "a", i + 1)
    e.append(pin_svg(x, y, n, "end"))
for i, n in enumerate(ROW2):
    x, y = H("T", "e", i + 1)
    e.append(pin_svg(x, y, n, "start"))
cx = (left + right) / 2
e.append(f'<text x="{cx}" y="{Y(23)+2}" font-size="9" fill="#ddd" text-anchor="middle">← hàng RX/TX: board T</text>')
e.append(f'<text x="{cx}" y="{Y(23)+14}" font-size="9" fill="#ddd" text-anchor="middle">hàng 5V/3V3: board P →</text>')
ly = Y(63) + 36
lx = X(-0.8)
legend = [("#111", "GND"), ("#e02020", "5V"), ("#ff8c00", "3V3"), ("#2ecc40", "GPIO đang dùng"), ("#e8c400", "chân không dùng")]
for k, (c, t) in enumerate(legend):
    xx = lx + k * 120
    e.append(f'<rect x="{xx}" y="{ly-9}" width="10" height="10" fill="{c}" stroke="#555" stroke-width=".5"/>'
             f'<text x="{xx+15}" y="{ly}" font-size="11">{t}</text>')
e.append(f'<text x="{lx}" y="{ly+18}" font-size="11">ESP32: USB hướng lên. Hàng chân có 5V, 3V3 → P hàng a (GND ở số 1). Hàng có RX, TX → T hàng e.</text>')
e.append(f'<text x="{lx}" y="{ly+34}" font-size="11">Cổng nạp code: cổng USB nằm cạnh chip nhỏ ghi CH343 (cổng bạn vẫn dùng để nạp).</text>')
item(2, "esp32", "".join(e))

# ---- bước 3: GND
item(3, "w-gnd", wire_svg(H("P", "e", 1), RL("P-", 1), "#111"))

# ---- bước 4: LED
def led_svg(cp, cm, color):
    (xp, yp), (_, ym) = H("P", "h", cp), H("P", "h", cm)
    cx, cy = xp + 22, (yp + ym) / 2
    return (f'<line x1="{xp}" y1="{yp}" x2="{cx-8}" y2="{cy-4}" stroke="#333" stroke-width="2"/>'
            f'<line x1="{xp}" y1="{ym}" x2="{cx-8}" y2="{cy+4}" stroke="#333" stroke-width="2"/>'
            f'<circle cx="{xp}" cy="{yp}" r="3" fill="#333"/><circle cx="{xp}" cy="{ym}" r="3" fill="#333"/>'
            f'<circle cx="{cx}" cy="{cy}" r="11" fill="{color}" stroke="#333"/>'
            f'<text x="{xp-10}" y="{yp+4}" font-size="12" font-weight="bold" text-anchor="end">+</text>'
            f'<text x="{xp-10}" y="{ym+5}" font-size="12" font-weight="bold" text-anchor="end">−</text>')


LEDS = [("do", 19, 30, "#e33", "ĐỎ", 4), ("vang", 18, 38, "#f2c200", "VÀNG", 5), ("xanh", 17, 46, "#2b2", "XANH", 6)]
for key, gp, st, color, name, gpio in LEDS:
    item(4, f"r-{key}", resistor_svg(H("P", "g", st), H("P", "g", st + 4), "220Ω"))
    item(4, f"led-{key}", led_svg(st + 4, st + 5, color)
         + f'<text x="{X(32.3)+26}" y="{(Y(st+4)+Y(st+5))/2+4}" font-size="11">LED {name}</text>')
    item(4, f"w-{key}", wire_svg(H("P", "c", gp), H("P", "f", st), color))
    item(4, f"g-{key}", wire_svg(H("P", "j", st + 5), RL("P-", st + 5), "#111", 2.4))

# ---- bước 5: nút
BTNS = [("ack", 16, 54, "XÁC NHẬN", "#ff7f00", 7), ("sos", 12, 59, "SOS", "#8a2be2", 18)]
for key, gp, c1, name, col, gpio in BTNS:
    x1, y1 = H("P", "d", c1)
    x2, y2 = H("P", "g", c1 + 2)
    s = [f'<rect x="{x1-12}" y="{y1-8}" width="{x2-x1+24}" height="{y2-y1+16}" rx="4" fill="#444" fill-opacity="0.9"/>',
         f'<circle cx="{(x1+x2)/2}" cy="{(y1+y2)/2}" r="13" fill="#2a2a2a" stroke="#888"/>']
    for r in "dg":
        for c in (c1, c1 + 2):
            x, y = H("P", r, c)
            s.append(f'<rect x="{x-4}" y="{y-4}" width="8" height="8" fill="#ddd"/>')
    s.append(f'<text x="{X(32.3)+26}" y="{(y1+y2)/2+4}" font-size="11">NÚT {name}</text>')
    item(5, f"btn-{key}", "".join(s))
    item(5, f"w-{key}", wire_svg(H("P", "c", gp), H("P", "a", c1), col))
    item(5, f"g-{key}", wire_svg(H("P", "j", c1 + 2), RL("P-", c1 + 2), "#111", 2.4))

# ---- bước 6: còi + transistor
tx, ty0, ty2 = H("T", "c", 40)[0], Y(40), Y(42)
tr = [f'<path d="M {tx-7} {ty0-10} L {tx-7} {ty2+10} L {tx+6} {ty2+10} Q {tx+22} {Y(41)} {tx+6} {ty0-10} Z" fill="#222"/>',
      f'<text x="{tx-12}" y="{Y(41)+4}" font-size="9" text-anchor="end">chữ ←</text>',
      f'<text x="{tx+40}" y="{Y(41)+4}" font-size="11">S8050</text>']
for c, n in ((40, "E"), (41, "B"), (42, "C")):
    x, y = H("T", "c", c)
    tr.append(f'<rect x="{x-3}" y="{y-3}" width="6" height="6" fill="#ddd"/><text x="{x+26}" y="{y+4}" font-size="11" font-weight="bold">{n}</text>')
item(6, "transistor", "".join(tr))
item(6, "r-1k", resistor_svg(H("T", "d", 36), H("T", "d", 41), "1K"))
item(6, "w-gpio15", wire_svg(H("P", "c", 15), H("T", "e", 36), "#00a0a0"))
item(6, "w-e", wire_svg(H("T", "a", 40), H("T", "a", 1), "#111"))
bx, by = (H("T", "d", 60)[0] + H("T", "h", 60)[0]) / 2, Y(60)
buz = [f'<circle cx="{bx}" cy="{by}" r="78" fill="#111" fill-opacity="0.85"/><circle cx="{bx}" cy="{by}" r="12" fill="#555"/>',
       f'<text x="{bx}" y="{by+36}" font-size="12" fill="#fff" text-anchor="middle">CÒI</text>']
for r, sign in (("h", "+"), ("d", "−")):
    x, y = H("T", r, 60)
    buz.append(f'<rect x="{x-4}" y="{y-4}" width="8" height="8" fill="#ddd"/><text x="{x}" y="{y-10}" font-size="14" fill="#fff" font-weight="bold" text-anchor="middle">{sign}</text>')
item(6, "buzzer", "".join(buz))
item(6, "w-c", wire_svg(H("T", "a", 42), H("T", "a", 60), "#8b5a2b"))
item(6, "w-3v3", wire_svg(H("P", "c", 21), H("T", "j", 60), "#d22"))

# ---- bước 7: màn hình
tft_body = [f'<rect x="{TFT_X-24}" y="{TFT_Y0-40}" width="230" height="{13*P+80}" rx="6" fill="#c8102e" stroke="#7a0a1c"/>',
            f'<rect x="{TFT_X+22}" y="{TFT_Y0-24}" width="168" height="{13*P+48}" fill="#111" stroke="#444"/>',
            f'<text x="{TFT_X+106}" y="{TFT_Y0+6*P}" font-size="13" fill="#9cf" text-anchor="middle">TFT 2.4"</text>',
            f'<text x="{TFT_X+106}" y="{TFT_Y0+7*P}" font-size="11" fill="#9cf" text-anchor="middle">ILI9341</text>',
            f'<text x="{TFT_X+106}" y="{TFT_Y0+8*P+4}" font-size="10" fill="#9cf" text-anchor="middle">(mặt kính hướng lên)</text>']
TFT_PINS = [("VCC", "e", 21, "#d22"), ("GND", "d", 1, "#111"), ("CS", "e", 7, "#e67e22"), ("RESET", "e", 11, "#f1c40f"),
            ("DC", "e", 8, "#16a085"), ("SDI", "e", 6, "#2980b9"), ("SCK", "e", 5, "#8e44ad"), ("LED", "d", 21, "#ff6b81"),
            ("SDO", "e", 4, "#27ae60"), ("T_CLK", "d", 5, "#8e44ad"), ("T_CS", "e", 14, "#d35400"), ("T_DIN", "d", 6, "#2980b9"),
            ("T_DO", "d", 4, "#27ae60"), ("T_IRQ", "e", 13, "#7f8c8d")]
for i, (n, r, c, col) in enumerate(TFT_PINS):
    y = TFT_Y0 + i * P
    shape = (f'<rect x="{TFT_X-5}" y="{y-5}" width="10" height="10" fill="#e8c400" stroke="#333"/>' if i == 0
             else f'<circle cx="{TFT_X}" cy="{y}" r="5" fill="#e8c400" stroke="#333"/>')
    tft_body.append(shape + f'<text x="{TFT_X-10}" y="{y+4}" font-size="10" fill="#fff" text-anchor="end">{n}</text>')
item(7, "tft", "".join(tft_body))
for i, (n, r, c, col) in enumerate(TFT_PINS):
    p = (TFT_X, TFT_Y0 + i * P)
    q = H("P", r, c)
    item(7, f"t-{n}", wire_svg(p, q, col, 2.6, curve=0.18 if i % 2 else -0.12))

# ---- bước 8 (tùy chọn): cảm biến lửa KY-026, đặt rời trên bàn, nối 3 dây
KY_X, KY_Y = X(33.5), Y(23)
KY_PINS = [("VCC", 25, "#d22", H("P", "c", 22)), ("GND", 26, "#111", RL("P-", 26)), ("DO", 27, "#f1c40f", H("P", "c", 3)),
           ("AO", 28, "#2980b9", H("T", "d", 18))]  # AO: GPIO 2 (không dùng GPIO 1, đã dành cho MQ-2)
ky = [f'<rect x="{KY_X}" y="{KY_Y}" width="120" height="110" rx="6" fill="#2d6a4f" stroke="#1b4332"/>',
      f'<circle cx="{KY_X+70}" cy="{KY_Y+34}" r="16" fill="#ff8a00" stroke="#7a3d00"/>',
      f'<text x="{KY_X+70}" y="{KY_Y+68}" font-size="11" fill="#fff" text-anchor="middle">KY-026</text>',
      f'<text x="{KY_X+70}" y="{KY_Y+82}" font-size="9" fill="#cfe" text-anchor="middle">cảm biến lửa</text>']
for n, r, _, _ in KY_PINS:
    py = Y(r)
    ky.append(f'<circle cx="{KY_X}" cy="{py}" r="5" fill="#e8c400" stroke="#333"/>'
              f'<text x="{KY_X-8}" y="{py+4}" font-size="10" fill="#333" text-anchor="end">{n}</text>')
item(8, "ky026", "".join(ky))
for n, r, col, src in KY_PINS:
    item(8, f"ky-{n}", wire_svg(src, (KY_X, Y(r)), col, 2.6))

# ---- bước 9 (tùy chọn): cảm biến khí MQ-2, nguồn 5V từ sạc cấp qua 1 thanh nguồn rời, AO chia áp 1K/1K
BAR_M, BAR_P = 38, 39     # cột − và + của thanh nguồn rời (đơn vị bước lỗ)
MQ_X, MQ_Y = X(43), Y(37)
def res_h(p, q, label):
    (x1, y1), (x2, y2) = p, q
    mx, my = (x1 + x2) / 2, (y1 + y2) / 2
    return (f'<line x1="{x1}" y1="{y1}" x2="{x2}" y2="{y2}" stroke="#777" stroke-width="2"/>'
            f'<rect x="{mx-16}" y="{my-7}" width="32" height="14" rx="5" fill="#e9cfa0" stroke="#8a6d3b"/>'
            f'<text x="{mx}" y="{my+4}" font-size="10" text-anchor="middle">{label}</text>'
            f'<circle cx="{x1}" cy="{y1}" r="3" fill="#888"/><circle cx="{x2}" cy="{y2}" r="3" fill="#888"/>')
bar = [f'<rect x="{X(BAR_M)-16}" y="{Y(33)-22}" width="{P+32}" height="{Y(60)-Y(33)+34}" rx="6" fill="#f6f6f1" stroke="#999"/>',
       f'<text x="{(X(BAR_M)+X(BAR_P))/2}" y="{Y(33)-28}" font-size="11" text-anchor="middle">thanh nguồn rời</text>']
for u, col, sign in ((BAR_M, "#1f5fbf", "−"), (BAR_P, "#d22", "+ 5V")):
    bar.append(f'<line x1="{X(u)}" y1="{Y(33)}" x2="{X(u)}" y2="{Y(60)}" stroke="{col}" stroke-width="2"/>'
               f'<text x="{X(u)}" y="{Y(33)-8}" font-size="11" font-weight="bold" fill="{col}" text-anchor="middle">{sign}</text>')
    bar += [f'<rect x="{X(u)-3}" y="{Y(c)-3}" width="6" height="6" fill="#c4c4c4"/>' for c in range(34, 61)]
item(9, "mq-bar", "".join(bar))
mq = [f'<rect x="{MQ_X}" y="{MQ_Y}" width="120" height="100" rx="8" fill="#c9d6df" stroke="#556"/>',
      f'<rect x="{MQ_X+30}" y="{MQ_Y+8}" width="60" height="22" rx="4" fill="#9aa9b3"/>',
      f'<text x="{MQ_X+60}" y="{MQ_Y+80}" font-size="11" text-anchor="middle">MQ-2</text>',
      f'<text x="{MQ_X+60}" y="{MQ_Y+94}" font-size="9" fill="#444" text-anchor="middle">khí gas, khói</text>']
for n, r in (("VCC", 39), ("GND", 40), ("AO", 41)):
    mq.append(f'<circle cx="{MQ_X}" cy="{Y(r)}" r="5" fill="#e8c400" stroke="#333"/>'
              f'<text x="{MQ_X+9}" y="{Y(r)+4}" font-size="10" fill="#333">{n}</text>')
item(9, "mq2", "".join(mq))
item(9, "mq-VCC", wire_svg((X(BAR_P), Y(39)), (MQ_X, Y(39)), "#d22", 2.6))
item(9, "mq-GND", wire_svg((X(BAR_M), Y(42)), (MQ_X, Y(40)), "#111", 2.6, curve=0.12))
item(9, "mq-AO", wire_svg(H("P", "f", 10), (MQ_X, Y(41)), "#f1c40f", 2.6, curve=-0.12))
item(9, "mq-cong", wire_svg(RL("P-", 34), (X(BAR_M), Y(34)), "#111", 2.6))
CU_X, CU_Y = X(43), Y(52)
item(9, "mq-nguon", f'<rect x="{CU_X}" y="{CU_Y}" width="120" height="80" rx="8" fill="#eee" stroke="#666"/>'
     f'<text x="{CU_X+60}" y="{CU_Y+36}" font-size="11" text-anchor="middle">củ sạc 5V</text>'
     f'<text x="{CU_X+60}" y="{CU_Y+52}" font-size="10" fill="#555" text-anchor="middle">dây USB-A đã cắt</text>')
item(9, "mq-sac-trang", wire_svg((CU_X, Y(53)), (X(BAR_P), Y(53)), "#555", 4.6) + wire_svg((CU_X, Y(53)), (X(BAR_P), Y(53)), "#fff", 2.6)
     + f'<text x="{X(BAR_P)+14}" y="{Y(53)-7}" font-size="11">trắng (+)</text>')
item(9, "mq-sac-do", wire_svg((CU_X, Y(55)), (X(BAR_M), Y(56)), "#d22", 2.6)
     + f'<text x="{X(BAR_P)+14}" y="{Y(56)+12}" font-size="11" fill="#d22">đỏ (−)</text>')
item(9, "mq-R1", res_h(H("P", "g", 10), H("P", "g", 14), "1K"))
item(9, "mq-R2", res_h(H("P", "h", 14), H("P", "h", 18), "1K"))
item(9, "mq-J1", wire_svg(H("T", "d", 19), H("P", "j", 14), "#00a0a0"))
item(9, "mq-J2", wire_svg(H("P", "j", 18), RL("P-", 18), "#111", 2.4))

def res_place_svg(top, bot, letter, label):
    """Hình nhìn từ trên: 1 cột chữ, các số từ top..bot, điện trở nằm dọc."""
    n = bot - top + 1
    h = 30 + n * 22
    parts = [f'<svg viewBox="0 0 300 {h+10}" width="300" height="{h+10}" font-family="Arial" font-size="11">',
             f'<rect x="40" y="6" width="120" height="{h-4}" rx="5" fill="#f6f6f1" stroke="#bbb"/>']
    for i in range(n):
        y = 22 + i * 22
        parts.append(f'<text x="34" y="{y+4}" text-anchor="end" fill="#888">{top+i}</text>')
        for k, xx in enumerate((60, 80, 100, 120, 140)):
            parts.append(f'<rect x="{xx-3}" y="{y-3}" width="6" height="6" fill="#c4c4c4"/>')
    for k, ch in enumerate("fghij" if letter in "fghij" else "abcde"):
        if ch == letter:
            xx = (60, 80, 100, 120, 140)[k]
            parts.append(f'<text x="{xx}" y="{h+4}" text-anchor="middle" font-weight="bold">{ch}</text>')
            y1, y2 = 22, 22 + (n - 1) * 22
            parts.append(f'<line x1="{xx}" y1="{y1}" x2="{xx}" y2="{y2}" stroke="#888" stroke-width="2"/>')
            parts.append(f'<circle cx="{xx}" cy="{y1}" r="4" fill="#888"/><circle cx="{xx}" cy="{y2}" r="4" fill="#888"/>')
            my = (y1 + y2) / 2
            parts.append(f'<rect x="{xx-8}" y="{my-22}" width="16" height="44" rx="7" fill="#e6cf9e" stroke="#a88a52"/>')
    parts.append(f'<text x="172" y="26" font-weight="bold">{label}</text>')
    parts.append(f'<text x="172" y="44">chân trên: {letter}{top}</text>')
    parts.append(f'<text x="172" y="60">chân dưới: {letter}{bot}</text>')
    parts.append(f'<text x="172" y="80" fill="#555">nằm dọc, song song</text>')
    parts.append(f'<text x="172" y="94" fill="#555">cạnh dài của board</text>')
    parts.append('</svg>')
    return "".join(parts)


RES_BEND_SVG = (
    '<svg viewBox="0 0 300 80" width="300" height="80" font-family="Arial" font-size="11">'
    '<text x="0" y="12" fill="#555">Nhìn ngang: bẻ 2 chân vuông góc xuống, hình chữ U</text>'
    '<path d="M 60 62 L 60 32 L 110 32 M 170 32 L 220 32 L 220 62" fill="none" stroke="#888" stroke-width="2"/>'
    '<rect x="110" y="22" width="60" height="20" rx="9" fill="#e6cf9e" stroke="#a88a52"/>'
    '<line x1="40" y1="62" x2="240" y2="62" stroke="#666" stroke-width="3"/>'
    '<text x="245" y="66" fill="#555">mặt board</text></svg>')

RES_ORIENT = (
    '<p style="margin:8px 0 2px"><b>Chiều đặt điện trở:</b> điện trở <b>không có cực</b>, đầu nào cắm lỗ nào cũng được, '
    'không cần để ý vạch màu nằm phía nào. Chỉ cần đúng <b>2 lỗ</b> như hướng dẫn: cùng một chữ cái, khác số, '
    'nên thân điện trở nằm <b>dọc</b> theo chiều dài board.</p>' + RES_BEND_SVG)

TRANSISTOR_BOX = (
    '<div class="box resbox"><b>Phân biệt 3 chân transistor S8050</b>'
    '<div class="res" style="align-items:flex-start">'
    '<svg viewBox="0 0 150 170" width="150" height="170" font-family="Arial" font-size="12">'
    '<text x="75" y="12" text-anchor="middle" fill="#555">① Cầm trên tay</text>'
    '<path d="M 40 100 L 40 50 Q 40 22 75 22 Q 110 22 110 50 L 110 100 Z" fill="#222"/>'
    '<text x="75" y="62" text-anchor="middle" fill="#ddd" font-size="11">S8050</text>'
    '<text x="75" y="78" text-anchor="middle" fill="#999" font-size="9">mặt phẳng</text>'
    '<text x="75" y="89" text-anchor="middle" fill="#999" font-size="9">có chữ</text>'
    '<line x1="55" y1="100" x2="55" y2="140" stroke="#999" stroke-width="3"/>'
    '<line x1="75" y1="100" x2="75" y2="140" stroke="#999" stroke-width="3"/>'
    '<line x1="95" y1="100" x2="95" y2="140" stroke="#999" stroke-width="3"/>'
    '<text x="55" y="156" text-anchor="middle" font-weight="bold">E</text>'
    '<text x="75" y="156" text-anchor="middle" font-weight="bold">B</text>'
    '<text x="95" y="156" text-anchor="middle" font-weight="bold">C</text></svg>'
    '<div style="flex:1;min-width:180px">Mặt <b>phẳng có chữ</b> hướng về phía bạn, chân chĩa xuống đất. '
    'Từ <b>trái sang phải</b>: <b>E</b> (emitter) – <b>B</b> (base) – <b>C</b> (collector). '
    'Mẹo nhớ: <b>E-B-C</b> theo thứ tự chữ cái, bắt đầu từ bên trái.</div></div>'
    '<div class="res" style="align-items:flex-start">'
    '<svg viewBox="0 0 190 120" width="190" height="120" font-family="Arial" font-size="12">'
    '<text x="95" y="12" text-anchor="middle" fill="#555">② Khi cắm, nhìn từ trên xuống</text>'
    '<path d="M 80 28 L 80 104 Q 130 104 130 66 Q 130 28 80 28 Z" fill="#222"/>'
    '<text x="62" y="70" text-anchor="end" fill="#c00" font-weight="bold">← chữ</text>'
    '<circle cx="100" cy="44" r="4" fill="#ccc"/><circle cx="100" cy="66" r="4" fill="#ccc"/><circle cx="100" cy="88" r="4" fill="#ccc"/>'
    '<text x="140" y="48" font-weight="bold">E · c40</text>'
    '<text x="140" y="70" font-weight="bold">B · c41</text>'
    '<text x="140" y="92" font-weight="bold">C · c42</text></svg>'
    '<div style="flex:1;min-width:180px">Trên board T: <b>mặt có chữ quay sang trái</b> (về phía dải nguồn ngoài cùng bên trái). '
    'Khi đó chân <b>E ở trên</b> (số nhỏ, 40), B ở giữa (41), C ở dưới (42), cả 3 chân cùng hàng chữ <b>c</b>.</div></div>'
    '<p style="margin:6px 0 0">Kiểm tra lại: chân <b>giữa</b> (B, T c41) phải cùng số 41 với đầu dưới của điện trở 1K (T d41). '
    'Nếu cắm ngược mặt thì E và C đổi chỗ: còi sẽ không kêu, nhưng không hỏng gì, chỉ cần xoay lại.</p>'
    '<p style="margin:6px 0 0">Ba chân quá sát nhau: tách nhẹ hai chân ngoài ra một chút cho mỗi chân vào một lỗ, '
    'giữ nguyên thứ tự E–B–C.</p></div>')

def res_pic(bands, label, use):
    xs = (28, 46, 64)
    r = ''.join(f'<rect x="{x}" y="6" width="10" height="28" fill="{c}"/>' for x, c in zip(xs, bands))
    return (f'<div class="res"><svg viewBox="0 0 170 40" width="170" height="40">'
            f'<line x1="0" y1="20" x2="170" y2="20" stroke="#999" stroke-width="2"/>'
            f'<rect x="18" y="6" width="134" height="28" rx="13" fill="#e6cf9e" stroke="#a88a52"/>{r}'
            f'<rect x="118" y="6" width="8" height="28" fill="#c9a227"/></svg>'
            f'<div><b>{label}</b> — {use}</div></div>')


RED, BROWN, BLACK = "#d42020", "#7a4a1e", "#1a1a1a"
RESISTOR_BOX = (
    '<div class="box resbox"><b>Phân biệt 2 loại điện trở</b>'
    + res_pic((RED, RED, BROWN), "220Ω", "đỏ – đỏ – nâu – nhũ vàng · cần 3 con, cho 3 LED")
    + res_pic((BROWN, BLACK, RED), "1K", "nâu – đen – đỏ – nhũ vàng · cần 1 con, cho còi")
    + '<ol style="margin:6px 0 0;padding-left:20px">'
      '<li>Xem dưới ánh sáng trắng (đèn vàng làm nâu và đỏ trông giống nhau).</li>'
      '<li>Xoay cho vạch <b>nhũ vàng</b> (ánh kim) nằm bên phải.</li>'
      '<li>Nhìn <b>vạch thứ hai</b>: <b>đỏ</b> = 220Ω, <b>đen</b> = 1K. Đây là dấu hiệu dễ nhất.</li></ol>'
      '<p style="margin:6px 0 0">Thân xanh dương, 5 vạch là loại khác: 220Ω = đỏ-đỏ-đen-đen-nâu, 1K = nâu-đen-đen-nâu-nâu. '
      'Lỡ nhầm cũng không hỏng mạch: 1K cho LED thì đèn mờ hơn, 220Ω cho còi thì còi vẫn kêu.</p>'
    + RES_ORIENT + '</div>')
RES_HINT_220 = ('<div class="box resbox">' + res_pic((RED, RED, BROWN), "220Ω", "vạch thứ hai màu <b>đỏ</b>")
                + '<p style="margin:4px 0">Ví dụ điện trở LED đỏ, cắm đầu nào lên trên cũng được:</p>'
                + res_place_svg(30, 34, "g", "220Ω · LED đỏ") + '</div>')
RES_HINT_1K = ('<div class="box resbox">' + res_pic((BROWN, BLACK, RED), "1K", "vạch thứ hai màu <b>đen</b>")
               + '<p style="margin:4px 0">Cắm đầu nào lên trên cũng được:</p>'
               + res_place_svg(36, 41, "d", "1K · còi") + '</div>')

LED_BOX = (
    '<div class="box resbox"><b>Phân biệt 2 chân LED</b>'
    '<div class="res" style="align-items:flex-start">'
    '<svg viewBox="0 0 170 170" width="170" height="170" font-family="Arial" font-size="12">'
    '<path d="M 50 80 L 50 40 Q 50 14 75 14 Q 100 14 100 40 L 100 80 Z" fill="#e33" fill-opacity=".85"/>'
    '<rect x="44" y="80" width="62" height="7" fill="#c22"/>'
    '<line x1="100" y1="80" x2="100" y2="87" stroke="#fff" stroke-width="2"/>'
    '<line x1="62" y1="87" x2="62" y2="160" stroke="#999" stroke-width="3"/>'
    '<line x1="88" y1="87" x2="88" y2="135" stroke="#999" stroke-width="3"/>'
    '<text x="56" y="140" text-anchor="end" font-weight="bold">+ dài</text>'
    '<text x="94" y="130" font-weight="bold">− ngắn</text>'
    '<text x="110" y="78" fill="#555" font-size="10">vành bị</text>'
    '<text x="110" y="90" fill="#555" font-size="10">vát phẳng = −</text></svg>'
    '<div style="flex:1;min-width:180px"><ol style="margin:0;padding-left:18px">'
    '<li><b>Chân dài là +</b> (nối điện trở), <b>chân ngắn là −</b> (nối GND). Đây là cách dễ nhất.</li>'
    '<li>Chân đã bị cắt bằng nhau: nhìn <b>vành đáy</b> của LED, phía bị <b>vát phẳng</b> là chân −.</li>'
    '<li>Nhìn xuyên qua đầu LED: bên trong có 2 miếng kim loại, miếng <b>to hơn</b> thường là −.</li></ol>'
    '<p style="margin:6px 0 0">Trên board: chân dài cắm lỗ <b>trên</b> (cùng số với đầu dưới điện trở), chân ngắn cắm lỗ <b>ngay dưới</b>. '
    'Cắm ngược thì đèn không sáng nhưng không hỏng, chỉ cần xoay lại.</p></div></div></div>')

BUZZER_BOX = (
    '<div class="box resbox"><b>Phân biệt 2 chân còi</b>'
    '<div class="res" style="align-items:flex-start">'
    '<svg viewBox="0 0 170 150" width="170" height="150" font-family="Arial" font-size="12">'
    '<text x="45" y="12" text-anchor="middle" fill="#555" font-size="10">mặt trên</text>'
    '<circle cx="45" cy="55" r="36" fill="#222"/><circle cx="45" cy="55" r="7" fill="#555"/>'
    '<text x="22" y="48" fill="#fff" font-size="16" font-weight="bold">+</text>'
    '<text x="128" y="12" text-anchor="middle" fill="#555" font-size="10">nhìn ngang</text>'
    '<rect x="98" y="24" width="60" height="30" rx="4" fill="#222"/>'
    '<line x1="114" y1="54" x2="114" y2="140" stroke="#999" stroke-width="3"/>'
    '<line x1="142" y1="54" x2="142" y2="118" stroke="#999" stroke-width="3"/>'
    '<text x="108" y="132" text-anchor="end" font-weight="bold">+ dài</text>'
    '<text x="148" y="112" font-weight="bold">−</text></svg>'
    '<div style="flex:1;min-width:180px"><ol style="margin:0;padding-left:18px">'
    '<li>Mặt trên có in dấu <b>"+"</b> ngay cạnh một chân. Chân đó là <b>+</b>.</li>'
    '<li>Chân chưa cắt: <b>chân dài là +</b>, giống LED.</li>'
    '<li>Miếng giấy dán trên mặt còi (nếu có) cứ để nguyên, còi chỉ kêu nhỏ hơn một chút. Bóc ra cho to hơn.</li></ol>'
    '<p style="margin:6px 0 0">Trên board T: chân <b>+</b> cắm <b>T h60</b> (bên phải rãnh giữa, nối dây đỏ 3V3), '
    'chân <b>−</b> cắm <b>T d60</b> (bên trái, nối chân C của transistor). '
    'Mặt đáy còi kín bằng nhựa đen là còi chủ động (đúng loại). Thấy mạch xanh lộ ra ở đáy là còi thụ động, loại khác.</p></div></div></div>')

BUTTON_BOX = (
    '<div class="box resbox"><b>Phân biệt 4 chân nút nhấn</b>'
    '<div class="res" style="align-items:flex-start">'
    '<svg viewBox="0 0 230 210" width="230" height="210" font-family="Arial" font-size="12">'
    '<text x="115" y="12" text-anchor="middle" fill="#555" font-size="10">nhìn từ trên, đúng chiều trên board P</text>'
    '<line x1="115" y1="20" x2="115" y2="186" stroke="#999" stroke-dasharray="3 3"/>'
    '<rect x="65" y="55" width="100" height="100" rx="6" fill="#444"/><circle cx="115" cy="105" r="28" fill="#2a2a2a" stroke="#888"/>'
    '<line x1="49" y1="80" x2="65" y2="80" stroke="#bbb" stroke-width="4"/><line x1="165" y1="80" x2="181" y2="80" stroke="#bbb" stroke-width="4"/>'
    '<line x1="49" y1="130" x2="65" y2="130" stroke="#bbb" stroke-width="4"/><line x1="165" y1="130" x2="181" y2="130" stroke="#bbb" stroke-width="4"/>'
    '<text x="57" y="74" text-anchor="middle" font-size="10">d54</text><text x="173" y="74" text-anchor="middle" font-size="10">g54</text>'
    '<text x="57" y="146" text-anchor="middle" font-size="10">d56</text><text x="173" y="146" text-anchor="middle" font-size="10">g56</text>'
    '<path d="M 49 40 L 181 40" stroke="#d47a00" stroke-width="2" stroke-dasharray="4 3" fill="none"/>'
    '<text x="115" y="34" text-anchor="middle" fill="#d47a00" font-size="10">luôn nối (nhóm số 54)</text>'
    '<path d="M 49 168 L 181 168" stroke="#2a7ad4" stroke-width="2" stroke-dasharray="4 3" fill="none"/>'
    '<text x="115" y="181" text-anchor="middle" fill="#2a7ad4" font-size="10">luôn nối (nhóm số 56)</text>'
    '<text x="20" y="108" text-anchor="middle" fill="#555" font-size="10">hàng d</text><text x="210" y="108" text-anchor="middle" fill="#555" font-size="10">hàng g</text>'
    '<text x="115" y="202" text-anchor="middle" fill="#555" font-size="10">rãnh giữa ở dưới thân nút · nhấn → 54 nối 56</text></svg>'
    '<div style="flex:1;min-width:180px"><ol style="margin:0;padding-left:18px">'
    '<li>Lật ngửa nút: 4 chân mọc ra ở <b>2 cạnh đối diện</b>, mỗi cạnh 2 chân. Hai cạnh còn lại trơn, không có chân.</li>'
    '<li>Hai chân <b>đối diện nhau, cách xa</b> (khoảng 12,5 mm, qua thân nút) luôn <b>nối sẵn</b> với nhau, gọi là một nhóm.</li>'
    '<li>Hai chân <b>cùng một cạnh, gần nhau</b> (khoảng 5 mm) thuộc <b>hai nhóm khác nhau</b>. Chỉ khi nhấn chúng mới nối với nhau.</li>'
    '<li>Mẹo chắc nhất: hai chân <b>chéo góc</b> luôn thuộc hai nhóm khác nhau, xoay nút kiểu gì cũng đúng.</li></ol></div></div>'
    '<p style="margin:6px 0 0"><b>Trên board P:</b> hai cạnh có chân nằm <b>hai bên rãnh giữa</b>, một cạnh ở hàng <b>d</b>, một cạnh ở hàng <b>g</b>. '
    'Nút XÁC NHẬN: chân ở d54, d56, g54, g56. Cặp d54–g54 là một nhóm (số 54), cặp d56–g56 là nhóm kia (số 56). '
    'Dây GPIO vào số 54 (P a54), dây GND vào số 56 (P j56), đúng là hai chân chéo góc.</p>'
    '<p style="margin:6px 0 0"><b>Chỉ cắm vừa một chiều:</b> khoảng cách 12,5 mm vừa đúng 5 lỗ để vắt qua rãnh. Xoay 90° thì chân không tới lỗ. '
    'Nếu cố ấn được theo chiều khác, nút sẽ luôn "bị nhấn": firmware <code>buoc5-nut</code> sẽ cảnh báo ngay khi khởi động.</p>'
    '<p style="margin:6px 0 0">Nút <b>không có cực</b>, chân nào nối GPIO, chân nào nối GND cũng được, miễn là hai chân thuộc hai nhóm khác nhau.</p></div>')

ESP32_BOX = (
    '<div class="box resbox"><b>Nhận biết ESP32 và chiều cắm</b><ul style="margin:6px 0 0;padding-left:18px">'
    '<li>Mặt có chữ <b>ESP32-S3</b> và vỏ kim loại nằm phía trên. Cạnh có <b>2 cổng USB-C</b> hướng lên phía số 1 của board.</li>'
    '<li>Bên cạnh mỗi chân có in tên. Hàng có chữ <b>5V</b> (ngay sau GND ở đầu hàng) và <b>3V3</b> ở cuối là hàng cắm vào <b>board P</b> (bên phải). '
    'Hàng có <b>RX, TX</b> ở cuối là hàng cắm vào <b>board T</b> (bên trái).</li>'
    '<li><b>Cổng USB để nạp:</b> cổng nằm cạnh chip nhỏ ghi <b>CH343</b>, chính là cổng bạn vẫn dùng để nạp code trước đây. Máy nhận là cổng COM (ở nhà là COM4).</li>'
    '<li><b>Nút BOOT và RST</b> trên board: không cần bấm. RST chỉ để khởi động lại.</li>'
    '<li><b>Đầu cắm anten IPEX</b> (nút tròn nhỏ cạnh module): chưa cần gắn anten rời, anten in trên mạch đủ dùng trong phòng.</li>'
    '<li>Chân ESP32 là <b>chân đực</b>, cắm thẳng xuống breadboard. Không cần dây.</li></ul></div>')

TFT_BOX = (
    '<div class="box resbox"><b>Nhận biết chân màn hình</b><ul style="margin:6px 0 0;padding-left:18px">'
    '<li>Đặt màn hình <b>ngửa mặt kính lên</b>, xoay cho hàng 14 chân nằm bên trái, gần breadboard (như hình). Tên từng chân được in trên mạch, ngay cạnh hàng chân.</li>'
    '<li><b>Chân VCC có đế hàn hình vuông</b>, 13 chân còn lại đế tròn. Đây là chân số 1, nằm ở đầu hàng.</li>'
    '<li>Thứ tự từ VCC: VCC, GND, CS, RESET, DC, SDI, SCK, LED, SDO, T_CLK, T_CS, T_DIN, T_DO, T_IRQ.</li>'
    '<li>4 lỗ ghi <b>SD_</b> ở cạnh đối diện là khe thẻ nhớ, bỏ trống.</li>'
    '<li>Màn hình mới thường còn <b>miếng phim bảo vệ</b> trên mặt kính. Có thể để nguyên khi thử; bóc ra thì cảm ứng nhạy hơn.</li>'
    '<li>Chân màn hình là <b>chân đực</b>, nên dùng dây <b>đực–cái</b>: đầu cái (có lỗ) cắm vào chân màn hình, đầu đực (có kim) cắm xuống board.</li></ul></div>')

PARTS_TABLE = (
    '<div class="box resbox"><b>Linh kiện nào có chiều?</b>'
    '<table class="pt"><tr><th>Linh kiện</th><th>Có chiều?</th><th>Cách nhận biết</th><th>Xem ở bước</th></tr>'
    '<tr><td>Điện trở</td><td>Không</td><td>Chỉ cần đúng loại: vạch thứ hai đỏ = 220Ω, đen = 1K</td><td>0, 4, 6</td></tr>'
    '<tr><td>LED</td><td><b>Có</b></td><td>Chân dài = +, vành vát phẳng = −</td><td>4</td></tr>'
    '<tr><td>Nút nhấn</td><td>Chỉ vừa 1 chiều</td><td>Hai cạnh có chân nằm hai bên rãnh giữa</td><td>5</td></tr>'
    '<tr><td>Transistor S8050</td><td><b>Có</b></td><td>Mặt phẳng có chữ hướng về bạn: E–B–C từ trái sang</td><td>6</td></tr>'
    '<tr><td>Còi</td><td><b>Có</b></td><td>Dấu "+" trên mặt, chân dài = +</td><td>6</td></tr>'
    '<tr><td>ESP32</td><td><b>Có</b></td><td>USB hướng lên, hàng có chữ 5V ở bên phải</td><td>2</td></tr>'
    '<tr><td>Màn hình</td><td><b>Có</b></td><td>Chân VCC có đế vuông</td><td>7</td></tr>'
    '<tr><td>Dây cắm</td><td>Không</td><td>Đầu đực có kim, đầu cái có lỗ. Màu dây chỉ để dễ nhìn</td><td>0</td></tr>'
    '</table><p style="margin:6px 0 0">Linh kiện có chiều mà cắm ngược thì trong mạch này <b>chỉ không chạy, không cháy</b>. '
    'Riêng dây đỏ 3V3 (P c21) phải cắm đúng: không được nối 3V3 thẳng vào GND hay vào chân GPIO.</p></div>')

WIRE_BOX = (
    '<div class="box resbox"><b>Dây cắm</b><ul style="margin:6px 0 0;padding-left:18px">'
    '<li><b>Đầu đực</b> có kim kim loại, cắm vào lỗ breadboard. <b>Đầu cái</b> có lỗ, chụp lên chân kim loại.</li>'
    '<li><b>Dây đực–đực</b> (cả 2 đầu kim): nối lỗ với lỗ trên breadboard. Cần khoảng 15 sợi.</li>'
    '<li><b>Dây đực–cái</b>: nối chân màn hình xuống breadboard. Cần 14 sợi.</li>'
    '<li>Màu dây không ảnh hưởng điện, chỉ để dễ dò. Nên giữ quy ước: <b>đen = GND</b>, <b>đỏ = 3V3 (nguồn)</b>, các màu khác cho tín hiệu.</li>'
    '<li>Cắm dây sâu hết phần kim (khoảng 6–8 mm). Kéo nhẹ thử: dây không tuột là được.</li></ul></div>')

# ------------------------------------------------------------- nội dung bước
STEPS = [
    {
        "title": "Chuẩn bị",
        "intro": "Gom đủ đồ, đọc qua cách breadboard nối thông. Bước này chưa cắm gì.",
        "photo": False,
        "list": [
            (None, "<b>Rút cáp USB</b> khỏi ESP32. Mọi bước cắm/rút đều làm khi chưa cắm điện."),
            (None, "Đồ cần có: ESP32-S3, 2 breadboard, màn hình TFT, LED đỏ/vàng/xanh, 3 điện trở 220Ω (đỏ-đỏ-nâu), 1 điện trở 1K (nâu-đen-đỏ), 2 nút 12×12, 1 transistor S8050, 1 còi, khoảng 15 dây đực–đực và 14 dây đực–cái."),
            (None, "Mỗi <b>hàng ngang a–e</b> (5 lỗ cùng một số) nối thông nhau; mỗi hàng ngang <b>f–j</b> cũng vậy. Hai nửa <b>không</b> thông qua rãnh giữa."),
            (None, "Mỗi vạch dọc của dải nguồn (− xanh, + đỏ) thông suốt cả 63 lỗ."),
            (None, "Ký hiệu trong trang này: <code>P c19</code> = board <b>P</b> (phải), hàng chữ <b>c</b>, số <b>19</b> in trên board. <code>T</code> = board trái."),
        ],
        "tip": "Linh kiện có chiều: LED (chân dài = +), còi (có dấu + trên mặt), transistor (mặt phẳng có chữ). Điện trở cắm chiều nào cũng được.",
        "extra": PARTS_TABLE + RESISTOR_BOX + WIRE_BOX,
    },
    {
        "title": "Tháo 2 dải nguồn ở giữa, ghép 2 board",
        "intro": "ESP32 rộng đúng 10 lỗ. Hai dải nguồn ở giữa làm hai board cách quá xa, nên phải tháo ra.",
        "photo": True,
        "list": [
            (None, "Giữ chiều đặt như ảnh: số 1 ở trên (phía xa bạn), chữ a ở bên trái mỗi board."),
            (None, "Tháo <b>2 dải nguồn khoanh đỏ</b> trong ảnh: đẩy trượt dọc lên trên hoặc xuống dưới. Cất đi."),
            (None, "Giữ lại dải ngoài cùng bên trái và dải ngoài cùng bên phải."),
            (None, "Đẩy hai board áp sát: hàng <b>j của T</b> nằm sát hàng <b>a của P</b>, số 1 ngang số 1. Có thể dán băng keo mặt dưới."),
        ],
        "tip": "Dải dính keo chặt thì đừng cạy. Chụp ảnh gửi lại để tìm cách khác.",
    },
    {
        "title": "Cắm ESP32",
        "intro": "ESP32 nằm dọc, vắt ngang chỗ ghép hai board, cổng USB hướng lên trên.",
        "list": [
            ("esp32", "Mặt có chữ hướng lên, USB hướng lên trên. Hàng chân in <code>GND 5V 14 … 3V3</code> nằm <b>bên phải</b>."),
            ("esp32", "Đặt nhẹ thử: hàng chân phải vào <b>P hàng a</b>, số 1 → 22 (GND ở số 1). Hàng chân trái rơi vào <b>T hàng e</b>."),
            ("esp32", "Đủ 44 chân đúng lỗ thì ấn đều hai tay đến khi nhựa vàng chạm mặt board. Không khớp thì <b>đừng ấn mạnh</b>."),
            ("esp32", "Sau khi cắm: mỗi chân bên phải còn 4 lỗ trống ở <b>P b, c, d, e</b>; mỗi chân bên trái còn 4 lỗ ở <b>T a, b, c, d</b>. Đây là chỗ cắm dây."),
        ],
        "test": "Cắm USB: đèn nguồn trên ESP32 sáng là được. Rút USB.",
        "extra": ESP32_BOX,
    },
    {
        "title": "Dây GND chung",
        "intro": "Đưa GND của ESP32 ra vạch − bên phải, để LED và nút dùng chung.",
        "list": [
            ("w-gnd", "Dây <b>đen</b> đực–đực: <code>P e1</code> (cùng số 1 với chân GND) → <b>vạch xanh −</b> ngoài cùng bên phải, ngang số 1."),
        ],
        "tip": "Từ giờ, mọi chân cần nối GND ở board P chỉ việc cắm vào vạch xanh − này.",
    },
    {
        "title": "3 đèn LED",
        "intro": "Mỗi LED: dây từ ESP32 → điện trở 220Ω → chân dài LED; chân ngắn LED → vạch −.",
        "list": [
            ("r-do", "Điện trở 220Ω (đỏ-đỏ-nâu) cho LED đỏ: <code>P g30</code> ↔ <code>P g34</code>. Bẻ chân thành chữ U rồi cắm."),
            ("led-do", "LED <b>đỏ</b>: chân <b>dài</b> vào <code>P h34</code>, chân ngắn vào <code>P h35</code>."),
            ("w-do", "Dây đực–đực: <code>P c19</code> (GPIO 4) → <code>P f30</code>."),
            ("g-do", "Dây đen: <code>P j35</code> → vạch −."),
            ("r-vang", "Điện trở 220Ω cho LED vàng: <code>P g38</code> ↔ <code>P g42</code>."),
            ("led-vang", "LED <b>vàng</b>: chân dài <code>P h42</code>, chân ngắn <code>P h43</code>."),
            ("w-vang", "Dây: <code>P c18</code> (GPIO 5) → <code>P f38</code>."),
            ("g-vang", "Dây đen: <code>P j43</code> → vạch −."),
            ("r-xanh", "Điện trở 220Ω cho LED xanh: <code>P g46</code> ↔ <code>P g50</code>."),
            ("led-xanh", "LED <b>xanh</b>: chân dài <code>P h50</code>, chân ngắn <code>P h51</code>."),
            ("w-xanh", "Dây: <code>P c17</code> (GPIO 6) → <code>P f46</code>."),
            ("g-xanh", "Dây đen: <code>P j51</code> → vạch −."),
        ],
        "tip": "Chân dài của LED phải cùng số với một đầu điện trở (ví dụ g34 và h34 cùng số 34).",
        "extra": LED_BOX + RES_HINT_220,
        "test": "Nạp <code>buoc4-led</code>: đỏ, vàng, xanh sáng lần lượt rồi cả ba cùng sáng. Đèn nào không sáng: thường do cắm ngược chân.",
    },
    {
        "title": "2 nút nhấn",
        "intro": "Nút vắt qua rãnh giữa của board P. Nhấn thì nối chân GPIO xuống GND.",
        "list": [
            ("btn-ack", "Nút <b>XÁC NHẬN</b>: 4 chân vào <code>P d54</code>, <code>P d56</code>, <code>P g54</code>, <code>P g56</code>. Hai bên có chân nằm hai bên rãnh giữa."),
            ("w-ack", "Dây <b>cam</b>: <code>P c16</code> (GPIO 7) → <code>P a54</code>."),
            ("g-ack", "Dây đen: <code>P j56</code> → vạch −."),
            ("btn-sos", "Nút <b>SOS</b>: 4 chân vào <code>P d59</code>, <code>P d61</code>, <code>P g59</code>, <code>P g61</code>."),
            ("w-sos", "Dây <b>tím</b>: <code>P c12</code> (GPIO 18) → <code>P a59</code>."),
            ("g-sos", "Dây đen: <code>P j61</code> → vạch −."),
        ],
        "tip": "Chân không lọt lỗ: kiểm tra lại hai cạnh có chân đã nằm hai bên rãnh giữa chưa, nắn thẳng chân rồi ấn mạnh thẳng xuống.",
        "extra": BUTTON_BOX,
        "test": "Nạp <code>buoc5-nut</code>: Serial in tên nút mỗi lần nhấn. In liên tục dù không nhấn = nút sai chiều hoặc hai dây cắm cùng một nhóm chân.",
    },
    {
        "title": "Còi và transistor",
        "intro": "Còi cần dòng lớn hơn mức chân GPIO chịu được, nên GPIO điều khiển qua transistor S8050 làm công tắc. Còi lấy điện từ chân 3V3 (chân 5V của board này không ra điện khi cắm cổng COM). Tất cả nằm ở board T.",
        "list": [
            ("transistor", "S8050: <b>mặt phẳng có chữ quay sang trái</b>. E → <code>T c40</code> (trên), B → <code>T c41</code>, C → <code>T c42</code> (dưới)."),
            ("r-1k", "Điện trở 1K (nâu-đen-đỏ): <code>T d36</code> ↔ <code>T d41</code> (d41 cùng số với chân B)."),
            ("w-gpio15", "Dây <b>xanh ngọc</b>: <code>P c15</code> (GPIO 15) → <code>T e36</code>."),
            ("w-e", "Dây đen: <code>T a40</code> (chân E) → <code>T a1</code> (cùng số 1 với chân GND của ESP32)."),
            ("buzzer", "Còi: chân <b>+</b> vào <code>T h60</code>, chân còn lại vào <code>T d60</code>. Hai chân vắt qua rãnh giữa."),
            ("w-c", "Dây <b>nâu</b>: <code>T a42</code> (chân C) → <code>T a60</code> (chân − của còi)."),
            ("w-3v3", "Dây <b>đỏ</b>: <code>P c21</code> (3V3) → <code>T j60</code> (chân + của còi). Đây là dây nguồn duy nhất của còi."),
        ],
        "tip": "Lỗ T j60 sát mép thân còi: cắm dây trước rồi mới cắm còi.",
        "extra": TRANSISTOR_BOX + BUZZER_BOX + RES_HINT_1K,
        "test": "Nạp <code>buoc6-coi</code>: bíp ngắn, 5 tiếng nhanh, 2 tiếng chậm. Kêu liên tục khi vừa cắm USB: chân B và C chạm nhau.",
    },
    {
        "title": "Màn hình (14 dây đực–cái)",
        "intro": "Đầu cái cắm vào chân màn hình, đầu đực cắm vào lỗ cạnh chân ESP32 tương ứng ở board P. Màn hình đặt phẳng bên phải breadboard.",
        "list": [(f"t-{n}", f"<b>{n}</b> → <code>P {r}{c}</code>" + extra)
                 for n, r, c, _, extra in [
                     ("VCC", "e", 21, "", " (3V3). Chân VCC có <b>đế vuông</b> trên màn hình."),
                     ("GND", "d", 1, "", " (GND)"),
                     ("CS", "e", 7, "", " (GPIO 10)"),
                     ("RESET", "e", 11, "", " (GPIO 8)"),
                     ("DC", "e", 8, "", " (GPIO 9)"),
                     ("SDI", "e", 6, "", " (GPIO 11)"),
                     ("SCK", "e", 5, "", " (GPIO 12)"),
                     ("LED", "d", 21, "", " (3V3, đèn nền)"),
                     ("SDO", "e", 4, "", " (GPIO 13)"),
                     ("T_CLK", "d", 5, "", " (chung số 5 với SCK)"),
                     ("T_CS", "e", 14, "", " (GPIO 16)"),
                     ("T_DIN", "d", 6, "", " (chung số 6 với SDI)"),
                     ("T_DO", "d", 4, "", " (chung số 4 với SDO)"),
                     ("T_IRQ", "e", 13, "", " (GPIO 17)"),
                 ]],
        "tip": "Dán băng keo ghi tên chân lên từng dây trước khi cắm. 4 lỗ SD_ ở cạnh trên màn hình bỏ trống.",
        "extra": TFT_BOX,
        "test": "Nạp <code>buoc7-man-hinh</code>: Serial in ID <code>93 41</code>, màn hình tô 5 màu, hiện chữ, rồi hiệu chỉnh cảm ứng 4 góc (ấn mạnh bằng móng tay).",
    },
    {
        "title": "KY-026 cảm biến lửa (tùy chọn, thử riêng)",
        "intro": "Mô-đun KY-026 đặt rời trên bàn, nối 4 dây vào breadboard. Không cần điện trở.",
        "list": [
            ("ky-VCC", "Dây <b>đỏ</b>: <code>P c22</code> (3V3) → chân <b>VCC</b> của KY-026. Chân 3V3 ở cột 22 hàng a."),
            ("ky-GND", "Dây <b>đen</b>: vạch <b>−</b> ngang hàng 26 → chân <b>GND</b> của KY-026."),
            ("ky-DO", "Dây <b>vàng</b>: <code>P c3</code> (GPIO 14) → chân <b>DO</b> của KY-026."),
            ("ky-AO", "Dây <b>xanh dương</b>: <code>T d18</code> (GPIO 2) → chân <b>AO</b> của KY-026. AO là tín hiệu tương tự, đọc bằng ADC."),
            ("ky026", "Mô-đun có mắt thu hồng ngoại và biến trở chỉnh độ nhạy. Chỉnh bằng tua vít nhỏ khi thử."),
        ],
        "tip": "Trên mô-đun, chân có thể ghi G / + / D / A. Đối chiếu đúng: G = GND, + = VCC, D = DO, A = AO.",
        "test": "Nạp <code>buoc8-ky026</code>. Không lửa: <code>DO=1 AO=4095</code>. Đưa bật lửa cách 10–30 cm: <code>DO=0</code> và <code>AO</code> giảm mạnh (đã đo khoảng 40–200). Không để lửa chạm cảm biến hay dây.",
    },
    {
        "title": "MQ-2 khí gas, khói (tùy chọn, nguồn 5V từ sạc)",
        "intro": "MQ-2 lấy 5V từ dây sạc đã cắt, cấp qua <b>1 thanh nguồn rời</b> (dải nguồn dư), tách hẳn khỏi nguồn của ESP32. Hai mạch chỉ chung GND. AO qua chia áp 2 điện trở 1K để GPIO 1 không vượt 3,3V. <b>Rút cả sạc và USB</b> trước khi cắm.",
        "list": [
            (None, "Tìm cực dây sạc (không cần đồng hồ), ở 3 cột trống trên breadboard, X là số cột bất kỳ: dây trắng → <code>f X</code>, điện trở 220Ω <code>g X</code> ↔ <code>g X+4</code>, LED chân dài <code>h X+4</code>, chân ngắn <code>h X+5</code>, dây đỏ → <code>j X+5</code>. Cắm sạc: LED sáng thì <b>trắng = +5V, đỏ = GND</b> (cáp của bạn ngược màu thông thường). Không sáng thì rút sạc, đảo hai dây. Xong rút sạc và tháo mạch thử."),
            ("mq-bar", "Đặt thanh nguồn rời cạnh board P. Dán băng keo ghi <b>5V</b>. Mặt sau phải còn lớp xốp dán, để lá kim loại không lộ."),
            ("mq-cong", "<b>GND chung (bắt buộc):</b> hàng <b>−</b> thanh rời → vạch <b>−</b> board P."),
            ("mq-R1", "Điện trở <b>1K</b> R1: <code>P g10</code> ↔ <code>P g14</code>."),
            ("mq-R2", "Điện trở <b>1K</b> R2: <code>P h14</code> ↔ <code>P h18</code>."),
            ("mq-J1", "Dây nối: <code>T d19</code> (GPIO 1) → <code>P j14</code> (điểm giữa chia áp)."),
            ("mq-J2", "Dây nối: <code>P j18</code> → vạch <b>−</b> (GND cho R2)."),
            ("mq-AO", "Dây đực–cái: <b>AO</b> của MQ-2 → <code>P f10</code>. Chân DO để trống."),
            ("mq-GND", "Dây đực–cái: hàng <b>−</b> thanh rời → <b>GND</b> của MQ-2."),
            ("mq-VCC", "Dây đực–cái: hàng <b>+</b> thanh rời → <b>VCC</b> của MQ-2."),
            ("mq-sac-do", "Dây <b>ĐỎ</b> của sạc là cực <b>−</b> → hàng <b>−</b> thanh rời. Lõi mảnh: quấn chặt quanh chân một dây đực, dán băng keo."),
            ("mq-sac-trang", "Dây <b>TRẮNG</b> của sạc là cực <b>+</b> → hàng <b>+</b> thanh rời, quấn và dán như trên."),
            (None, "Kiểm tra bằng mắt: đỏ không chạm trắng, trắng (+) đang ở hàng +; hàng + thanh rời <b>không nối gì sang board ESP32</b>."),
            ("mq-nguon", "Cấp điện: cắm <b>USB ESP32 trước, rồi cắm sạc</b>. Khi tắt thì rút sạc trước."),
            ("mq2", "MQ-2 ấm lên là bình thường, chờ 1–2 phút cho số ổn định. Nóng rát hoặc có mùi khét thì rút sạc ngay."),
        ],
        "tip": "Cáp này ngược màu thông thường: <b>TRẮNG = + (5V), ĐỎ = − (GND)</b>. Điện trở không có chiều. R1 và R2 đều 1K (nâu-đen-đỏ). Không nối hai dây sạc chạm nhau, không nối dây sạc vào chân 5V hoặc 3V3 của ESP32.",
        "test": "Nạp <code>buoc9-mq2</code>: Serial in <code>AO=… mV</code> (đo tại GPIO 1, bằng một nửa AO thật). Ghi số nền trong không khí sạch, rồi đưa khói nhang gần (không chạm) để số đo tăng.",
    },
    {
        "title": "Kiểm tra cuối và thử tổng hợp",
        "intro": "Rút USB, dò lại từng dây theo danh sách. Rê chuột lên từng dòng để thấy dây đó trên hình.",
        "list": [
            ("w-gnd", "GND: <code>P e1</code> → vạch −"),
            ("w-do", "GPIO 4: <code>P c19</code> → <code>P f30</code>"),
            ("w-vang", "GPIO 5: <code>P c18</code> → <code>P f38</code>"),
            ("w-xanh", "GPIO 6: <code>P c17</code> → <code>P f46</code>"),
            ("g-do", "GND LED: <code>P j35</code>, <code>P j43</code>, <code>P j51</code> → vạch −"),
            ("w-ack", "GPIO 7: <code>P c16</code> → <code>P a54</code>"),
            ("w-sos", "GPIO 18: <code>P c12</code> → <code>P a59</code>"),
            ("g-ack", "GND nút: <code>P j56</code>, <code>P j61</code> → vạch −"),
            ("w-gpio15", "GPIO 15: <code>P c15</code> → <code>T e36</code>"),
            ("w-e", "E → GND: <code>T a40</code> → <code>T a1</code>"),
            ("w-c", "C → còi −: <code>T a42</code> → <code>T a60</code>"),
            ("w-3v3", "<b>3V3 → còi +</b>: <code>P c21</code> → <code>T j60</code>"),
            ("tft", "14 dây màn hình: xem bước 7"),
            ("ky026", "KY-026 (tùy chọn): VCC → 3V3, GND → vạch −, DO → GPIO 14, AO → GPIO 2. Xem bước 8."),
            ("mq2", "MQ-2 (tùy chọn): VCC → hàng + thanh rời (5V sạc), GND → hàng − thanh rời (chung GND với board P), AO → chia áp 1K/1K → GPIO 1. Xem bước 9."),
        ],
        "tip": "Không có dây nào nối 5V vào chân GPIO, và không có dây nào nối thẳng 3V3/5V xuống GND.",
        "test": "Nạp <code>tong-hop</code>: LED vàng nháy đều; nhấn XÁC NHẬN thì LED xanh sáng và còi bíp; giữ SOS 3 giây thì còi kêu 5 tiếng và màn hình hiện SOS!; chạm màn hình thì vẽ chấm.",
    },
]

# ------------------------------------------------------------- xuất HTML
svg_items = "".join(f'<g class="it" data-step="{s}" data-id="{i}">{g}</g>' for s, i, g in items)
SVG = (f'<svg id="bb" viewBox="0 0 {W} {HT}" xmlns="http://www.w3.org/2000/svg" font-family="Arial, sans-serif">'
       f'<g id="board">{BOARD_SVG}</g>{svg_items}</svg>')

steps_json = json.dumps([
    {**{k: v for k, v in st.items() if k != "list"},
     "list": [{"id": i, "html": t} for i, t in st["list"]]}
    for st in STEPS
], ensure_ascii=False)

PAGE = """<!DOCTYPE html>
<html lang="vi">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>Lắp ráp Zone Beacon – từng bước</title>
<style>
  :root { --bg:#fafaf7; --fg:#1d1d1f; --muted:#666; --line:#ddd; --accent:#0a66c2; --new:#ff2d55; }
  * { box-sizing: border-box; }
  body { margin:0; font: 15px/1.55 system-ui, -apple-system, "Segoe UI", Roboto, sans-serif; background:var(--bg); color:var(--fg); }
  header { padding:14px 20px; border-bottom:1px solid var(--line); background:#fff; position:sticky; top:0; z-index:5; }
  header h1 { margin:0 0 8px; font-size:18px; }
  .steps { display:flex; gap:6px; flex-wrap:wrap; }
  .steps button { border:1px solid var(--line); background:#fff; border-radius:999px; padding:4px 11px; cursor:pointer; font-size:13px; }
  .steps button.done { background:#e8f2ff; border-color:#b6d4fb; }
  .steps button.cur { background:var(--accent); color:#fff; border-color:var(--accent); }
  main { display:grid; grid-template-columns: minmax(0,1.25fr) minmax(320px,1fr); gap:0; min-height:calc(100vh - 90px); }
  @media (max-width: 900px) { main { grid-template-columns: 1fr; } }
  .stage { padding:12px; border-right:1px solid var(--line); overflow:auto; background:#fff; position:relative; }
  .stage svg { width:100%; height:auto; display:block; }
  .zoom { position:sticky; top:0; display:flex; gap:6px; justify-content:flex-end; margin-bottom:6px; z-index:2; }
  .zoom button { border:1px solid var(--line); background:#fff; border-radius:6px; padding:3px 10px; cursor:pointer; }
  .panel { padding:18px 22px 40px; }
  .panel h2 { margin:0 0 4px; font-size:22px; }
  .kicker { color:var(--muted); font-size:13px; text-transform:uppercase; letter-spacing:.04em; }
  .intro { margin:6px 0 14px; }
  ol.acts { padding-left:22px; margin:0 0 14px; }
  ol.acts li { padding:6px 8px; margin:2px 0; border-radius:6px; cursor:default; }
  ol.acts li[data-id]:hover, ol.acts li.hl { background:#fff1c7; }
  ol.acts li.checked { color:#888; text-decoration: line-through; }
  ol.acts input { margin-right:6px; vertical-align:-2px; }
  code { background:#eef1f5; border-radius:4px; padding:1px 5px; font-size:13.5px; }
  .box { border-radius:8px; padding:10px 12px; margin:10px 0; }
  .tip { background:#fff8e1; border:1px solid #f3dc8f; }
  .test { background:#e9f7ef; border:1px solid #a7dcbc; }
  .resbox { background:#f3f0ff; border:1px solid #cfc6f5; }
  .pt { border-collapse:collapse; width:100%; margin-top:6px; font-size:13.5px; background:#fff; }
  .pt th, .pt td { border:1px solid #ddd; padding:4px 6px; text-align:left; vertical-align:top; }
  .pt th { background:#eee9ff; }
  .res { display:flex; align-items:center; gap:10px; margin:6px 0; flex-wrap:wrap; }
  .nav { display:flex; justify-content:space-between; margin-top:18px; }
  .nav button { font-size:15px; padding:8px 16px; border-radius:8px; border:1px solid var(--accent); background:var(--accent); color:#fff; cursor:pointer; }
  .nav button[disabled] { opacity:.35; cursor:default; }
  .legend { font-size:12.5px; color:var(--muted); margin-top:14px; }
  .photo { position:relative; max-width:520px; margin:8px 0 12px; }
  .photo img { width:100%; display:block; border-radius:6px; border:1px solid var(--line); }
  .photo .mark { position:absolute; left:44.6%; width:11.9%; top:1%; height:97.5%; border:3px solid var(--new); border-radius:6px; background:rgba(255,45,85,.12); }
  .photo .lbl { position:absolute; top:2%; font-weight:bold; background:rgba(255,255,255,.9); padding:2px 6px; border-radius:4px; font-size:13px; }
  /* trạng thái phần tử trên hình */
  .it { display:none; }
  .it.show { display:inline; opacity:.5; }
  .it.new { display:inline; opacity:1; }
  .it.new { animation: pulse 1.6s ease-in-out 2; }
  .it.focus { opacity:1 !important; filter: drop-shadow(0 0 5px var(--new)) drop-shadow(0 0 2px var(--new)); }
  @keyframes pulse { 50% { filter: drop-shadow(0 0 6px var(--new)); } }
</style>
</head>
<body>
<header>
  <h1>Lắp ráp AEGIS Zone Beacon – từng bước (2 breadboard dựng dọc)</h1>
  <div class="steps" id="steps"></div>
</header>
<main>
  <section class="stage" id="stage">
    <div class="zoom"><button id="zin">Phóng to</button><button id="zout">Thu nhỏ</button><button id="zfit">Vừa khung</button></div>
    __SVG__
  </section>
  <section class="panel">
    <div class="kicker" id="kicker"></div>
    <h2 id="title"></h2>
    <p class="intro" id="intro"></p>
    <div id="photo"></div>
    <ol class="acts" id="acts"></ol>
    <div id="extra"></div>
    <div class="nav"><button id="prev">← Bước trước</button><button id="next">Bước tiếp →</button></div>
    <p class="legend">Phần <b>mới</b> của bước hiện tại hiện rõ và nhấp nháy viền đỏ; phần đã lắp ở các bước trước hiện mờ.
      Rê chuột lên một dòng để làm nổi phần đó trên hình. Đánh dấu ô vuông khi làm xong. Phím ← → để chuyển bước.
      Tài liệu chi tiết: <a href="huong-dan-lap-rap.md">huong-dan-lap-rap.md</a>.</p>
  </section>
</main>
<script>
const STEPS = __STEPS__;
let cur = 0, scale = 1;
const $ = (id) => document.getElementById(id);
const svg = $("bb");
const items = [...svg.querySelectorAll(".it")];
const done = JSON.parse(localStorage.getItem("zb-done") || "{}");

function render() {
  const st = STEPS[cur];
  $("kicker").textContent = "Bước " + cur + " / " + (STEPS.length - 1);
  $("title").textContent = st.title;
  $("intro").innerHTML = st.intro;
  $("photo").innerHTML = st.photo
    ? '<div class="photo"><img src="hinh-anh/breadboard-cua-ban.webp" alt="Ảnh 2 breadboard của bạn">' +
      '<div class="mark"></div><span class="lbl" style="left:20%">T</span><span class="lbl" style="left:47%;color:#ff2d55">tháo</span>' +
      '<span class="lbl" style="left:72%">P</span></div>' : "";
  const acts = $("acts");
  acts.innerHTML = "";
  st.list.forEach((a, i) => {
    const li = document.createElement("li");
    const key = cur + ":" + i;
    if (a.id) li.dataset.id = a.id;
    li.innerHTML = '<label><input type="checkbox"' + (done[key] ? " checked" : "") + "> " + a.html + "</label>";
    if (done[key]) li.classList.add("checked");
    li.querySelector("input").addEventListener("change", (e) => {
      done[key] = e.target.checked; li.classList.toggle("checked", e.target.checked);
      localStorage.setItem("zb-done", JSON.stringify(done));
    });
    li.addEventListener("mouseenter", () => focusIds(relatedIds(a.id)));
    li.addEventListener("mouseleave", () => focusIds([]));
    acts.appendChild(li);
  });
  let extra = st.extra || "";
  if (st.tip) extra += '<div class="box tip"><b>Mẹo:</b> ' + st.tip + "</div>";
  if (st.test) extra += '<div class="box test"><b>Thử:</b> ' + st.test + "</div>";
  $("extra").innerHTML = extra;
  items.forEach((g) => {
    const s = +g.dataset.step;
    g.classList.toggle("show", s < cur || (cur === STEPS.length - 1 && s <= cur));
    g.classList.toggle("new", s === cur && cur !== STEPS.length - 1);
    g.classList.remove("focus");
  });
  svg.setAttribute("viewBox", cur >= 7 ? "0 0 __W__ __H__" : "0 0 __BW__ __H__");
  $("prev").disabled = cur === 0;
  $("next").disabled = cur === STEPS.length - 1;
  [...$("steps").children].forEach((b, i) => { b.className = i === cur ? "cur" : (i < cur ? "done" : ""); });
  location.hash = "buoc-" + cur;
}
function relatedIds(id) {
  if (!id) return [];
  if (id === "g-do") return ["g-do", "g-vang", "g-xanh"];
  if (id === "g-ack") return ["g-ack", "g-sos"];
  if (id === "tft") return items.filter((g) => g.dataset.step === "7").map((g) => g.dataset.id);
  return [id];
}
function focusIds(ids) {
  items.forEach((g) => g.classList.toggle("focus", ids.includes(g.dataset.id)));
  [...$("acts").children].forEach((li) => li.classList.toggle("hl", ids.length > 0 && ids.includes(li.dataset.id)));
}
function go(i) { cur = Math.max(0, Math.min(STEPS.length - 1, i)); render(); window.scrollTo({top: 0}); }
STEPS.forEach((st, i) => {
  const b = document.createElement("button");
  b.textContent = i + ". " + st.title.split(/[,(]/)[0].trim();
  b.onclick = () => go(i);
  $("steps").appendChild(b);
});
$("prev").onclick = () => go(cur - 1);
$("next").onclick = () => go(cur + 1);
document.addEventListener("keydown", (e) => {
  if (e.key === "ArrowRight") go(cur + 1);
  if (e.key === "ArrowLeft") go(cur - 1);
});
function setScale(s) { scale = Math.max(0.6, Math.min(3, s)); svg.style.width = (scale * 100) + "%"; }
$("zin").onclick = () => setScale(scale * 1.3);
$("zout").onclick = () => setScale(scale / 1.3);
$("zfit").onclick = () => setScale(1);
const m = location.hash.match(/buoc-(\\d+)/);
go(m ? +m[1] : 0);
</script>
</body>
</html>
"""

PAGE = PAGE.replace("__W__", str(W)).replace("__BW__", str(int(X(32.3) + 110))).replace("__H__", str(HT))
open(OUT, "w", encoding="utf-8").write(PAGE.replace("__SVG__", SVG).replace("__STEPS__", steps_json))
print("written", OUT, len(items), "items")
