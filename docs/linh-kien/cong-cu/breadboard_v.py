import sys
out = sys.argv[1]
P = 18; X0 = 70; Y0 = 150
# vị trí hàng (đơn vị bước lỗ) theo chiều ngang
ROWS = {"T": dict(zip("abcde", range(3, 8))) | dict(zip("fghij", range(10, 15))),
        "P": dict(zip("abcde", range(17, 22))) | dict(zip("fghij", range(24, 29)))}
RAIL = {"T-": 0, "T+": 1, "P-": 30.5, "P+": 31.5}
def X(u): return X0 + u * P
def Y(c): return Y0 + (c - 1) * P
def H(b, r, c): return (X(ROWS[b][r]), Y(c))
def R(name, c): return (X(RAIL[name]), Y(c))
W, Ht = int(X(31.5) + 200), int(Y(63) + 130)
o = []; add = o.append
add(f'<svg xmlns="http://www.w3.org/2000/svg" width="{W}" height="{Ht}" viewBox="0 0 {W} {Ht}" font-family="Arial, sans-serif">')
add(f'<rect width="{W}" height="{Ht}" fill="#fff"/>')
add(f'<text x="10" y="22" font-size="15" font-weight="bold">Bố trí trên 2 breadboard – đúng chiều như ảnh bạn chụp (số 1 ở trên = phía xa bạn)</text>')
add(f'<text x="10" y="42" font-size="12">Đã tháo 2 dải nguồn ở giữa. Board T (trái) và board P (phải) áp sát nhau.</text>')
# nền board
add(f'<rect x="{X(-0.8)}" y="{Y(1)-40}" width="{X(15)-X(-0.8)}" height="{Y(63)-Y(1)+60}" rx="6" fill="#f4f4ef" stroke="#999"/>')
add(f'<rect x="{X(16)}" y="{Y(1)-40}" width="{X(32.3)-X(16)}" height="{Y(63)-Y(1)+60}" rx="6" fill="#f4f4ef" stroke="#999"/>')
add(f'<text x="{X(7)}" y="{Y(1)-48}" font-size="14" font-weight="bold" text-anchor="middle">BOARD T (trái)</text>')
add(f'<text x="{X(24)}" y="{Y(1)-48}" font-size="14" font-weight="bold" text-anchor="middle">BOARD P (phải)</text>')
for name, col in (("T-", "#1f5fbf"), ("T+", "#d22"), ("P-", "#1f5fbf"), ("P+", "#d22")):
    x = X(RAIL[name]); add(f'<line x1="{x}" y1="{Y(1)}" x2="{x}" y2="{Y(63)}" stroke="{col}" stroke-width="2"/>')
    add(f'<text x="{x}" y="{Y(1)-14}" font-size="13" fill="{col}" font-weight="bold" text-anchor="middle">{name[1].replace("-","−")}</text>')
    for c in range(1, 64): add(f'<rect x="{x-3}" y="{Y(c)-3}" width="6" height="6" fill="#bbb"/>')
for b in "TP":
    for r, u in ROWS[b].items():
        add(f'<text x="{X(u)}" y="{Y(1)-14}" font-size="11" fill="#555" text-anchor="middle">{r}</text>')
        for c in range(1, 64): add(f'<rect x="{X(u)-3}" y="{Y(c)-3}" width="6" height="6" fill="#bbb"/>')
for c in (1, 5, 10, 15, 20, 25, 30, 35, 40, 45, 50, 55, 60):
    add(f'<text x="{X(-0.8)-6}" y="{Y(c)+4}" font-size="10" fill="#888" text-anchor="end">{c}</text>')
    add(f'<text x="{X(32.3)+6}" y="{Y(c)+4}" font-size="10" fill="#888">{c}</text>')
# ESP32
left, right = X(7) - 12, X(17) + 12
top, bot = Y(1) - 14, Y(22) + 14
add(f'<rect x="{left}" y="{top}" width="{right-left}" height="{bot-top+60}" rx="4" fill="#222" fill-opacity="0.88"/>')
add(f'<rect x="{left+30}" y="{bot}" width="{right-left-60}" height="58" fill="#333" stroke="#666"/>')
add(f'<text x="{(left+right)/2}" y="{bot+34}" font-size="10" fill="#aaa" text-anchor="middle">anten</text>')
for dx in (40, 110):
    add(f'<rect x="{left+dx}" y="{top-26}" width="40" height="30" rx="5" fill="#aaa"/><text x="{left+dx+20}" y="{top-8}" font-size="9" text-anchor="middle">USB</text>')
add(f'<text x="{(left+right)/2}" y="{Y(11)}" font-size="15" fill="#fff" text-anchor="middle" font-weight="bold" transform="rotate(90 {(left+right)/2} {Y(11)})">ESP32-S3 N16R8</text>')
row1 = ["GND","5V","14","13","12","11","10","9","46","3","8","18","17","16","15","7","6","5","4","RST","3V3","3V3"]
row2 = ["GND","GND","19","20","21","47","48","45","0","35","36","37","38","39","40","41","42","2","1","RX","TX","GND"]
for i, n in enumerate(row1):
    x, y = H("P", "a", i + 1)
    add(f'<rect x="{x-4}" y="{y-4}" width="8" height="8" fill="#e8c400"/><text x="{x-9}" y="{y+4}" font-size="9" fill="#fff" text-anchor="end">{n}</text>')
for i, n in enumerate(row2):
    x, y = H("T", "e", i + 1)
    add(f'<rect x="{x-4}" y="{y-4}" width="8" height="8" fill="#e8c400"/><text x="{x+9}" y="{y+4}" font-size="9" fill="#fff">{n}</text>')
add(f'<text x="10" y="60" font-size="12" fill="#8a6d00">ESP32: USB hướng lên. Hàng chân phải (GND, 5V, 14 … 3V3) → P hàng a, GND ở cột 1. Hàng chân trái → T hàng e.</text>')
def wire(p, q, color, w=3):
    add(f'<line x1="{p[0]}" y1="{p[1]}" x2="{q[0]}" y2="{q[1]}" stroke="{color}" stroke-width="{w}" stroke-linecap="round" opacity="0.9"/>')
    for a, b in (p, q): add(f'<circle cx="{a}" cy="{b}" r="4" fill="{color}" stroke="#000" stroke-width="0.8"/>')
def resistor(p, q, label):
    add(f'<line x1="{p[0]}" y1="{p[1]}" x2="{q[0]}" y2="{q[1]}" stroke="#777" stroke-width="2"/>')
    my = (p[1] + q[1]) / 2
    add(f'<rect x="{p[0]-7}" y="{my-20}" width="14" height="40" rx="6" fill="#e9cfa0" stroke="#8a6d3b"/>')
    add(f'<text x="{p[0]}" y="{my+4}" font-size="8" text-anchor="middle" transform="rotate(90 {p[0]} {my})">{label}</text>')
def led(cp, cm, color, name):
    (xp, yp), (_, ym) = H("P", "h", cp), H("P", "h", cm)
    cx, cy = xp + 22, (yp + ym) / 2
    add(f'<line x1="{xp}" y1="{yp}" x2="{cx-8}" y2="{cy-4}" stroke="#333" stroke-width="2"/><line x1="{xp}" y1="{ym}" x2="{cx-8}" y2="{cy+4}" stroke="#333" stroke-width="2"/>')
    add(f'<circle cx="{cx}" cy="{cy}" r="11" fill="{color}" stroke="#333"/>')
    add(f'<text x="{xp-10}" y="{yp+4}" font-size="11" font-weight="bold" text-anchor="end">+</text><text x="{xp-10}" y="{ym+5}" font-size="11" font-weight="bold" text-anchor="end">−</text>')
    add(f'<text x="{X(32.3)+6}" y="{cy+4}" font-size="11">{name}</text>')
# GND
wire(H("P", "e", 1), R("P-", 1), "#111")
add(f'<text x="10" y="78" font-size="12">Dây đen: GND (P e1) → vạch xanh − của dải ngoài cùng bên phải. LED và nút nối GND vào vạch này.</text>')
for gp, st, color, name in ((19, 30, "#e33", "LED ĐỎ"), (18, 38, "#f2c200", "LED VÀNG"), (17, 46, "#2b2", "LED XANH")):
    wire(H("P", "c", gp), H("P", "f", st), color)
    resistor(H("P", "g", st), H("P", "g", st + 4), "220Ω")
    led(st + 4, st + 5, color, name)
    wire(H("P", "j", st + 5), R("P-", st + 5), "#111", 2)
for gp, c1, name, col in ((16, 54, "NÚT XÁC NHẬN", "#ff7f00"), (12, 59, "NÚT SOS", "#8a2be2")):
    x1, y1 = H("P", "d", c1); x2, y2 = H("P", "g", c1 + 2)
    add(f'<rect x="{x1-12}" y="{y1-8}" width="{x2-x1+24}" height="{y2-y1+16}" rx="4" fill="#444" fill-opacity="0.85"/>')
    add(f'<circle cx="{(x1+x2)/2}" cy="{(y1+y2)/2}" r="13" fill="#2a2a2a" stroke="#888"/>')
    for r in "dg":
        for c in (c1, c1 + 2):
            x, y = H("P", r, c); add(f'<rect x="{x-4}" y="{y-4}" width="8" height="8" fill="#ccc"/>')
    add(f'<text x="{X(32.3)+6}" y="{(y1+y2)/2+4}" font-size="11">{name}</text>')
    wire(H("P", "c", gp), H("P", "a", c1), col)
    wire(H("P", "j", c1 + 2), R("P-", c1 + 2), "#111", 2)
# còi + transistor (board T)
bx, by = (H("T", "d", 60)[0] + H("T", "h", 60)[0]) / 2, Y(60)
add(f'<circle cx="{bx}" cy="{by}" r="78" fill="#111" fill-opacity="0.8"/><circle cx="{bx}" cy="{by}" r="12" fill="#555"/>')
add(f'<text x="{bx}" y="{by+34}" font-size="12" fill="#fff" text-anchor="middle">CÒI</text>')
for r, sign in (("h", "+"), ("d", "−")):
    x, y = H("T", r, 60); add(f'<rect x="{x-4}" y="{y-4}" width="8" height="8" fill="#ccc"/><text x="{x}" y="{y-10}" font-size="13" fill="#fff" font-weight="bold" text-anchor="middle">{sign}</text>')
tx, ty0, ty2 = H("T", "c", 40)[0], Y(40), Y(42)
add(f'<path d="M {tx-7} {ty0-10} L {tx-7} {ty2+10} L {tx+6} {ty2+10} Q {tx+22} {Y(41)} {tx+6} {ty0-10} Z" fill="#222"/>')
add(f'<text x="{tx-12}" y="{Y(41)+4}" font-size="9" text-anchor="end">mặt chữ ←</text>')
for c, n in ((40, "E"), (41, "B"), (42, "C")):
    x, y = H("T", "c", c); add(f'<rect x="{x-3}" y="{y-3}" width="6" height="6" fill="#ccc"/><text x="{x+26}" y="{y+4}" font-size="11" font-weight="bold">{n}</text>')
add(f'<text x="{tx+40}" y="{Y(41)+4}" font-size="11">S8050</text>')
wire(H("P", "c", 15), H("T", "e", 36), "#00a0a0")
resistor(H("T", "d", 36), H("T", "d", 41), "1K")
wire(H("T", "a", 40), H("T", "a", 1), "#111")
wire(H("T", "a", 42), H("T", "a", 60), "#6b3e1f")
wire(H("P", "c", 21), H("T", "j", 60), "#d22")
add(f'<text x="{X(-0.8)}" y="{Y(63)+40}" font-size="11" fill="#d22">Dây đỏ: 3V3 (P c21) → (+) còi (T j60)</text>')
# chấm tím = dây đi màn hình
tft = [("e",21,"VCC"),("d",1,"GND"),("e",7,"CS"),("e",11,"RESET"),("e",8,"DC"),("e",6,"SDI"),("e",5,"SCK"),("d",21,"LED"),
       ("e",4,"SDO"),("d",5,"T_CLK"),("e",14,"T_CS"),("d",6,"T_DIN"),("d",4,"T_DO"),("e",13,"T_IRQ")]
for r, c, n in tft:
    x, y = H("P", r, c)
    add(f'<circle cx="{x}" cy="{y}" r="5" fill="#c000c0" stroke="#000" stroke-width="0.8"/>')
    if r == "e": add(f'<text x="{X(29)+70}" y="{y+4}" font-size="10" fill="#900090">● {n} (P e{c})</text>')
    else: add(f'<text x="{X(29)+150}" y="{y+4}" font-size="10" fill="#900090">● {n} (P d{c})</text>')
ly = Ht - 60
add(f'<text x="10" y="{ly}" font-size="12">Chấm tím = lỗ cắm đầu đực của dây đực–cái đi lên màn hình (tên chân màn hình ghi bên phải). Đường màu = dây đực–đực.</text>')
add(f'<text x="10" y="{ly+18}" font-size="12">Mỗi hàng ngang 5 lỗ a–e thông nhau; 5 lỗ f–j thông nhau; hai nửa KHÔNG thông qua rãnh giữa. Vạch dọc + / − thông suốt từ trên xuống.</text>')
add(f'<text x="10" y="{ly+36}" font-size="12">Ảnh minh họa, thân linh kiện không đúng tỉ lệ.</text>')
add('</svg>')
open(out, "w", encoding="utf-8").write("\n".join(o)); print("written")
