# Hướng dẫn lắp ráp Zone Beacon cho người mới

Tài liệu này hướng dẫn từng bước cắm toàn bộ linh kiện lên breadboard: ESP32-S3, màn hình, 3 LED, 2 nút và còi. Sơ đồ điện (chân nào nối chân nào, vì sao) nằm ở [so-do-noi-day.md](so-do-noi-day.md). Tài liệu này chỉ nói **cắm vào lỗ nào, theo thứ tự nào**.

> **Bản có hình từng bước:** mở [huong-dan-lap-rap.html](huong-dan-lap-rap.html) bằng trình duyệt (bấm đúp vào file). Mỗi bước có hình breadboard chỉ hiện những gì đã lắp, phần mới được tô sáng, và rê chuột lên từng dây để thấy nó trên hình.

## Tin tốt: không cần hàn gì cả

- **ESP32-S3** và **màn hình TFT** đều đã **hàn sẵn hàng chân** (ảnh của cả Tuyết Nga và thegioiic đều cho thấy hàng chân vàng).
- **LED, điện trở, nút nhấn, transistor, còi** đều có chân kim loại, cắm thẳng vào lỗ breadboard.
- **Dây bẹ** đã có sẵn đầu cắm ở hai đầu.

Breadboard là bảng cắm thử: mọi mối nối đều nhờ lá kim loại kẹp bên trong lỗ, rút ra cắm lại được. Chỉ cần hàn khi muốn làm bản cố định (xem mục 9).

## 1. Chuẩn bị

**Linh kiện** (đều đã có, xem [INDEX.md](INDEX.md)):

| Món | Số lượng dùng |
|---|---|
| ESP32-S3 N16R8 | 1 |
| Breadboard MB-102 | 2 |
| Màn hình TFT 2.4" | 1 |
| LED đỏ, vàng, xanh lá | mỗi màu 1 |
| Điện trở 220Ω (vạch đỏ-đỏ-nâu) | 3 |
| Điện trở 1K (vạch nâu-đen-đỏ) | 1 |
| Nút nhấn 12×12 | 2 |
| Transistor S8050 | 1 |
| Còi 2316 | 1 |
| Dây đực–đực | khoảng 15 sợi |
| Dây đực–cái | 14 sợi (cho màn hình) |

**Dụng cụ nên có** (không bắt buộc): kìm mỏ nhọn nhỏ để nắn chân linh kiện, băng keo giấy để dán 2 breadboard và ghi nhãn dây.

## 2. Kiến thức tối thiểu (đọc 2 phút)

### Breadboard nối thông như thế nào

Vẽ theo đúng chiều bạn đang đặt board (số 1 ở trên):

```
 −  +    a  b  c  d  e       f  g  h  i  j    − +
 ●  ●  1 ●──●──●──●──●   │   ●──●──●──●──●    ● ●
 ●  ●  2 ●──●──●──●──●   │   ●──●──●──●──●    ● ●
 ●  ●  3 ●──●──●──●──●  rãnh ●──●──●──●──●    ● ●
 │  │    ...            giữa ...                │ │
 ●  ●  63●──●──●──●──●   │   ●──●──●──●──●    ● ●
 dải nguồn: mỗi vạch DỌC nối thông từ trên xuống dưới
```

- Mỗi **hàng ngang a–e** (5 lỗ cùng một số) nối thông nhau; mỗi hàng ngang **f–j** cũng vậy.
- **Không** nối qua rãnh giữa: lỗ e5 và f5 không thông nhau.
- Mỗi vạch dọc của dải nguồn (− xanh, + đỏ) thông suốt cả 63 lỗ.
- Cắm hai chân vào **cùng một số, cùng một nửa** (ví dụ c10 và e10) thì hai chân đó **được nối với nhau**.
- Cắm vào hai số khác nhau (c10 và c11) thì **không** nối.
- **Quy ước trong tài liệu này:** "P c19" nghĩa là **board P (bên phải)**, hàng chữ **c**, cột số **19**. "T" là **board T (bên trái)**. Chữ cái và số cột đọc đúng như **in trên board**.

### Linh kiện có chiều (cắm ngược sẽ không chạy)

| Linh kiện | Cách nhận chiều |
|---|---|
| LED | **Chân dài = (+)**. Chân ngắn = (−), phía vành nhựa bị vát phẳng |
| Còi | Mặt trên có in **"+"** cạnh một chân |
| Transistor S8050 | Mặt **phẳng có chữ** hướng về phía bạn: chân trái → phải là **E – B – C** |
| Điện trở | **Không có chiều**, cắm sao cũng được |
| Nút nhấn | Có chiều xoay: hai phía có chân phải nằm **hai bên rãnh giữa** (xem bước 5) |

### Ba quy tắc an toàn

1. **Rút cáp USB trước khi cắm hoặc rút bất kỳ thứ gì.** Cắm xong, kiểm tra rồi mới cắm lại USB.
2. **Không bao giờ nối 5V vào chân GPIO.** Chân GPIO chỉ chịu 3,3V. Trong mạch này còi lấy điện từ chân 3V3 (chân 5V của board thật không ra điện khi cắm cổng COM, đã đo ngày 2026-12-21).
3. **Không nối thẳng 3V3 hoặc 5V với GND** (chập mạch). Sau khi cắm USB, nếu đèn trên board tắt, board nóng hoặc có mùi khét: rút USB ngay.

## 2b. Firmware thử cho từng bước

Mỗi bước lắp có một firmware thử riêng, nằm trong project `firmware/hw-test` của repo. Mỗi firmware chỉ dùng phần linh kiện của bước đó, nên phần chưa lắp không ảnh hưởng.

| Bước | Tên firmware (env) | Thử gì |
|---|---|---|
| 4 | `buoc4-led` | 3 LED sáng lần lượt |
| 5 | `buoc5-nut` | In tên nút khi nhấn, giữ SOS 3 giây |
| 6 | `buoc6-coi` | 3 kiểu tiếng còi |
| 7 | `buoc7-man-hinh` | Màu, chữ, hiệu chỉnh cảm ứng, chạm để vẽ |
| Cuối | `tong-hop` | Tất cả chạy cùng lúc |

**Cách nạp** (cắm USB vào cổng có chip CH343, cổng dùng nạp code như trước):

1. Mở PowerShell trong thư mục `firmware\hw-test` của repo (thư mục chứa `docs`, `firmware`, `README.md`).
2. Nạp firmware của bước, ví dụ bước 4:
   ```powershell
   python -m platformio run -e buoc4-led -t upload
   ```
3. Xem chữ ESP32 in ra (Serial):
   ```powershell
   python -m platformio device monitor
   ```
   Thoát màn hình Serial bằng `Ctrl+C`.

Đổi `buoc4-led` thành tên env của bước khác. Nếu báo lỗi cổng COM bị chiếm, đóng cửa sổ Serial monitor trước khi nạp.

**Lưu ý:** nạp firmware thử sẽ thay firmware chính. Thử xong, muốn ESP32 kết nối lại server AEGIS thì nạp lại firmware chính:
```powershell
cd firmware\zone-beacon   # chạy từ thư mục gốc của repo
python -m platformio run -t upload
```

## 3. Sơ đồ bố trí tổng thể

![Sơ đồ bố trí trên 2 breadboard](hinh-anh/so-do-lap-rap-breadboard.svg)

Sơ đồ vẽ đúng theo chiều bạn đang đặt board: hai board **dựng dọc, đặt cạnh nhau**, số cột **1 ở phía trên** (phía xa bạn), **63 ở phía dưới**.

- **Board T (trái):** hàng chữ a–e ở bên trái, f–j ở bên phải.
- **Board P (phải):** cũng a–e bên trái, f–j bên phải.
- **ESP32** nằm dọc, vắt ngang chỗ ghép hai board, **cổng USB hướng lên trên**.
- **Trên board P:** 3 LED, 2 nút, dải GND, và các dây đi lên màn hình.
- **Trên board T:** transistor và còi.

Mở ảnh SVG bằng trình duyệt để phóng to. Bảng ở mục 8 liệt kê lại toàn bộ dây.

## 4. Bước 1–2: Ghép 2 breadboard và cắm ESP32

**Bước 1: ghép 2 breadboard**

Hiện tại giữa hai board có **2 dải nguồn đứng sát nhau**: dải bên phải của board T và dải bên trái của board P. ESP32 rộng đúng 10 lỗ, nên phải bỏ 2 dải này để hai board áp sát nhau.

1. Giữ nguyên chiều đặt như ảnh bạn chụp: số 1 ở trên, chữ a ở bên trái của mỗi board.
2. **Tháo 2 dải nguồn ở giữa.** Mỗi dải là một thanh riêng, khớp với board bằng rãnh: đẩy trượt dọc theo chiều dài (lên trên hoặc xuống dưới) để tách ra. Cất đi, chưa dùng.
   - **Giữ lại** dải ngoài cùng bên trái (của board T) và dải ngoài cùng bên phải (của board P).
   - Nếu dải dính chặt bằng keo ở mặt sau, đừng cố cạy. Chụp ảnh gửi mình.
3. **Đẩy hai board sát vào nhau** cho khớp rãnh. Hàng **j của board T** nằm sát hàng **a của board P**, số cột hai board thẳng hàng nhau (1 ngang 1, 63 ngang 63). Có thể dán băng keo mặt dưới cho chắc.

**Bước 2: cắm ESP32**

1. Đặt ESP32 **ngửa mặt có chữ lên**, nằm dọc, **cổng USB hướng lên trên**.
   - Hàng chân có in `GND 5V 14 13 … 3V3 3V3` nằm **bên phải**.
   - Hàng chân có in `GND GND 19 20 … TX GND` nằm **bên trái**.
2. **Đặt nhẹ thử, chưa ấn:**
   - Hàng chân bên phải vào **hàng a của board P**, từ cột 1 đến cột 22. Chân GND ở **cột 1**, trên cùng.
   - Hàng chân bên trái rơi vào **hàng e của board T**, cũng cột 1 đến 22.
3. Nếu tất cả 44 chân đều nằm đúng trên lỗ, **ấn đều hai tay** xuống cho đến khi phần nhựa vàng chạm mặt breadboard.
   - Chân không khớp lỗ thì **đừng ấn mạnh**, vì sẽ cong chân. Chụp ảnh gửi mình.
4. **Lỗ còn trống để cắm dây:**
   - Mỗi chân bên phải còn **4 lỗ trống** cùng cột, ở **P b, c, d, e**.
   - Mỗi chân bên trái còn 4 lỗ, ở **T a, b, c, d**.

Bảng tra cột của hàng chân bên phải (board P, hàng a):

| Cột | 1 | 2 | 3 | 4 | 5 | 6 | 7 | 8 | 9 | 10 | 11 | 12 | 13 | 14 | 15 | 16 | 17 | 18 | 19 | 20 | 21 | 22 |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| Chân | GND | 5V | 14 | 13 | 12 | 11 | 10 | 9 | 46 | 3 | 8 | 18 | 17 | 16 | 15 | 7 | 6 | 5 | 4 | RST | 3V3 | 3V3 |

**Thử:** cắm USB. Đèn nguồn trên board phải sáng, và firmware đang có trên ESP32 vẫn chạy như trước: firmware chính làm đèn RGB đổi màu; firmware thử thì in chữ ra Serial. Rút USB.

## 5. Bước 3: Dây GND chung

- **Dây đen đực–đực:** **P e1** (cột GND) → **vạch xanh "−" của dải ngoài cùng bên phải** (dải của board P), ở ngang cột 1.
- Từ đây, vạch "−" này là GND chung cho LED và nút.
- **Dải nguồn liền suốt:** trong ảnh bạn chụp, vạch đỏ và vạch xanh chạy liền từ trên xuống dưới, nên mỗi vạch thông suốt cả 63 cột. Không cần nối thêm.

## 6. Bước 4–6: LED, nút, còi

Làm **từng bước một**, mỗi bước xong thì thử luôn. Cách này giúp biết ngay chỗ sai.

### Bước 4: Ba đèn LED (board P, nửa f–j)

Cách cắm giống nhau cho mỗi LED:

```
chân GPIO ─dây─► cột X ─[điện trở 220Ω]─► cột X+4 ─► chân dài LED │ chân ngắn LED ở cột X+5 ─dây─► dải −
```

| LED | Dây từ ESP32 | Điện trở 220Ω | LED chân dài (+) | LED chân ngắn (−) | Dây về GND |
|---|---|---|---|---|---|
| Đỏ (GPIO 4) | P c19 → P f30 | P g30 ↔ P g34 | P h34 | P h35 | P j35 → dải − |
| Vàng (GPIO 5) | P c18 → P f38 | P g38 ↔ P g42 | P h42 | P h43 | P j43 → dải − |
| Xanh (GPIO 6) | P c17 → P f46 | P g46 ↔ P g50 | P h50 | P h51 | P j51 → dải − |

- **Điện trở:** bẻ cong hai chân xuống thành hình chữ U, rộng 4 lỗ, rồi cắm.
- **Kiểm tra:** chân dài của LED phải nằm cùng cột với một đầu điện trở. Ví dụ đầu g34 của điện trở và chân dài h34 cùng ở cột 34.

**Thử:** nạp `buoc4-led`. Đèn đỏ, vàng, xanh sáng lần lượt mỗi đèn 0,5 giây, rồi cả ba cùng sáng 1 giây. Serial in tên đèn đang sáng; đèn nào không sáng đúng lúc Serial báo thì kiểm tra đèn đó.
- Đèn nào không sáng: thường do LED cắm ngược. Rút USB, xoay LED lại.

### Bước 5: Hai nút nhấn (board P, vắt qua rãnh giữa)

Nút 12×12 có 4 chân. Hai bên **có chân** của nút phải nằm **hai bên rãnh giữa**.

| Nút | 4 chân cắm vào | Dây từ ESP32 | Dây về GND |
|---|---|---|---|
| XÁC NHẬN (GPIO 7) | P g54, P g56, P d54, P d56 | P c16 → P a54 | P j56 → dải − |
| SOS (GPIO 18) | P g59, P g61, P d59, P d61 | P c12 → P a59 | P j61 → dải − |

- Chân nút hơi to. Nắn thẳng chân, đặt đúng lỗ rồi **ấn mạnh, thẳng xuống**.
- **Nếu chân không lọt lỗ:** xoay nút 90° rồi thử lại. Đúng chiều thì hai chân cùng một bên cách nhau 2 lỗ, còn hai bên cách nhau qua rãnh.
- **Hiểu đơn giản:** khi nhấn, cột 54 nối với cột 56. Tức là chân GPIO bị kéo xuống GND, và ESP32 biết có người nhấn.

**Thử:** nạp `buoc5-nut`. Mỗi lần nhấn hay nhả, Serial in tên nút và thời gian giữ. Giữ nút SOS 3 giây thì Serial in `DA GIU 3 GIAY`. Nếu LED đã lắp: nhấn XÁC NHẬN thì đèn xanh sáng, nhấn SOS thì đèn đỏ sáng. Khi khởi động, firmware tự cảnh báo nếu một nút đang bị nhấn sẵn (thường do cắm sai chiều).
- **In liên tục dù không nhấn:** nút bị cắm sai chiều. Xoay 90°.
- **Không in gì khi nhấn:** kiểm tra lại dây GND ở dải −.

### Bước 6: Còi và transistor (board T)

| Việc | Cắm |
|---|---|
| Transistor S8050, **mặt phẳng có chữ quay sang trái** (về phía mép trái của board T) | E → **T c40** (trên), B → **T c41**, C → **T c42** (dưới) |
| Dây xanh ngọc từ ESP32 GPIO 15 | **P c15 → T e36** |
| Điện trở 1K (nâu-đen-đỏ) | **T d36 ↔ T d41** (đầu d41 cùng hàng số 41 với chân B của transistor) |
| Dây GND cho chân E | **T a40 → T a1** (T a1 cùng hàng số 1 với chân GND của ESP32 ở hàng chân trái) |
| Còi: chân **"+"** và chân còn lại | (+) → **T h60**, (−) → **T d60**. Hai chân vắt qua rãnh giữa |
| Dây đỏ 3V3 cho còi | **P c21** (cột 3V3) **→ T j60** |
| Dây nối chân C với còi (−) | **T a42 → T a60** |

- **Chân transistor:** nếu 3 chân quá sát nhau, tách nhẹ bằng tay cho mỗi chân vào một lỗ. Nhớ giữ đúng thứ tự E–B–C.
- **Lỗ T j60** nằm sát mép thân còi. Nếu khó cắm, cắm dây vào trước rồi mới cắm còi.

**Thử:** nạp `buoc6-coi`. Còi lặp lại 3 kiểu, cách nhau 3 giây: một tiếng bíp ngắn, 5 tiếng nhanh (nhịp CRITICAL), 2 tiếng chậm (nhịp WARNING).

| Hiện tượng | Kiểm tra |
|---|---|
| Không kêu | Chiều transistor (mặt chữ quay sang trái? E ở cột 40, phía trên?), chiều còi (+ ở T h60?), dây đỏ 3V3 (P c21 → T j60) |
| Kêu liên tục ngay khi cắm USB | Chân B và C của transistor chạm nhau, hoặc dây (−) của còi cắm nhầm vào GND |

## 7. Bước 7: Màn hình (14 dây đực–cái)

1. **Đầu cái** cắm vào 14 chân của màn hình. **Đầu đực** cắm vào lỗ trên board P.
2. Màn hình đặt phẳng bên cạnh breadboard, mặt kính hướng lên.
3. Trên màn hình, **chân VCC có đế vuông**, nằm ở đầu hàng.
4. **Mẹo:** dán băng keo ghi tên chân lên từng dây trước khi cắm.

| Chân màn hình | Cắm đầu đực vào | Là chân ESP32 |
|---|---|---|
| VCC | P e21 | 3V3 |
| GND | P d1 | GND |
| CS | P e7 | GPIO 10 |
| RESET | P e11 | GPIO 8 |
| DC | P e8 | GPIO 9 |
| SDI (MOSI) | P e6 | GPIO 11 |
| SCK | P e5 | GPIO 12 |
| LED | P d21 | 3V3 |
| SDO (MISO) | P e4 | GPIO 13 |
| T_CLK | P d5 | GPIO 12 (chung với SCK) |
| T_CS | P e14 | GPIO 16 |
| T_DIN | P d6 | GPIO 11 (chung với SDI) |
| T_DO | P d4 | GPIO 13 (chung với SDO) |
| T_IRQ | P e13 | GPIO 17 |

- **Ba cặp chân dùng chung** (SCK/T_CLK, SDI/T_DIN, SDO/T_DO) chỉ cần cắm **hai dây vào cùng một cột**. Cột đó đã nối sẵn với chân ESP32.
- **Bốn lỗ SD_ ở cạnh trên màn hình:** bỏ trống.

**Thử:** nạp `buoc7-man-hinh`. Diễn ra theo thứ tự:
1. Serial in **ID màn hình**. Thấy `93 41` là dây SDO đúng.
2. Màn hình tô lần lượt đỏ, xanh lá, xanh dương, trắng, đen, rồi hiện chữ **"AEGIS Zone Beacon / Man hinh OK"**.
3. **Hiệu chỉnh cảm ứng:** màn hình hiện mũi tên ở từng góc. Ấn mạnh bằng móng tay hoặc bút vào đầu mũi tên, lần lượt 4 góc. Kết quả được lưu lại, lần sau không phải làm lại. Muốn làm lại thì giữ nút XÁC NHẬN trong lúc cắm USB.
4. **Chế độ vẽ:** chạm đâu, chấm vàng hiện ở đó và Serial in tọa độ. Nhấn nút XÁC NHẬN để xóa.

| Hiện tượng | Kiểm tra |
|---|---|
| Chỉ sáng trắng | CS, DC, RESET, SDI, SCK |
| Không sáng gì | VCC, GND, LED |
| Tối hoặc chập chờn | Màn hình đã cấp 3V3 sẵn. Kiểm tra lại dây VCC ở P e21 và dây GND (chân 5V của board này không ra điện nên không dùng được) |
| Chạm không ăn | T_CS, T_IRQ. Đây là cảm ứng điện trở, phải ấn mạnh |

## 7a. Cảm biến lửa KY-026 (tùy chọn, thử riêng)

Mô-đun đặt rời trên bàn, không cắm vào breadboard. Không cần điện trở.

| Dây | Từ | Đến KY-026 |
|---|---|---|
| Đỏ | `P c22` (3V3) | VCC |
| Đen | vạch − ngang hàng 26 | GND |
| Vàng | `P c3` (GPIO 14) | DO |
| Xanh dương | `T d18` (GPIO 2) | AO |

- Trên mô-đun có thể ghi G / + / D / A: G = GND, + = VCC, D = DO, A = AO.
- AO đọc bằng ADC, không dùng GPIO 1 vì GPIO 1 dành cho MQ-2.
- Thử bằng đồng hồ: đo DO với GND, khi có và không có lửa. Chưa có firmware thử riêng.

Sơ đồ có hình: [huong-dan-lap-rap.html](huong-dan-lap-rap.html), bước 8.

## 7a2. Cảm biến khí MQ-2 (tùy chọn, nguồn 5V từ dây sạc)

Mô-đun đặt rời trên bàn. MQ-2 lấy 5V từ dây sạc đã cắt, không lấy từ ESP32. AO qua mạch chia áp 2 điện trở 1K để GPIO 1 không vượt 3,3V.

| Dây | Từ | Đến |
|---|---|---|
| Trắng (+5V sạc) | Dây **trắng** sạc | VCC MQ-2 |
| Đỏ (GND sạc) | Dây **đỏ** sạc | Vạch − ngang hàng 12 |
| Đen | GND MQ-2 | Vạch − ngang hàng 40 |
| Vàng | AO MQ-2 | `P f10` |
| Điện trở 1K R1 | `P g10` ↔ `P g14` | |
| Điện trở 1K R2 | `P h14` ↔ `P h18` | |
| Dây nối | `T d19` (GPIO 1) | `P j14` |
| Dây nối | `P j18` | Vạch − |

- Cáp này ngược màu thông thường: **trắng = + (5V), đỏ = − (GND)**. Kiểm tra lại bằng LED + 220Ω trước khi nối MQ-2.
- Không nối DO vào ESP32.
- Nạp `buoc9-mq2`, đọc Serial `AO=… mV`. Ghi số nền, rồi đưa khói nhang gần để số đo tăng.
- Sơ đồ có hình: [huong-dan-lap-rap.html](huong-dan-lap-rap.html), bước 9.

## 7b. Thử tổng hợp

Lắp xong cả 4 phần thì nạp `tong-hop`:

- **Khi khởi động:** 3 LED sáng lần lượt, còi bíp, màn hình hiện bảng trạng thái.
- **LED vàng** nhấp nháy mỗi giây, cho biết chương trình đang chạy.
- **Nhấn XÁC NHẬN:** LED xanh sáng 1 giây, còi bíp, bộ đếm trên màn hình tăng.
- **Giữ SOS 3 giây:** còi kêu 5 tiếng, màn hình hiện **SOS!**, LED đỏ nháy nhanh khi còn giữ.
- **Chạm vùng vẽ** ở nửa dưới màn hình: còi "tích", chấm vàng hiện ra.

Chạy đúng hết là phần cứng đã sẵn sàng để gắn vào firmware chính.

## 8. Bảng kiểm tra cuối (đánh dấu từng dây)

Rút USB, rồi dò lại từng dòng trước khi cắm điện lần đầu.

| ✓ | Từ | Đến | Loại dây | Ghi chú |
|---|---|---|---|---|
| ☐ | P e1 | dải − board P | đực–đực | GND chung |
| ☐ | P c19 | P f30 | đực–đực | GPIO 4 → LED đỏ |
| ☐ | P c18 | P f38 | đực–đực | GPIO 5 → LED vàng |
| ☐ | P c17 | P f46 | đực–đực | GPIO 6 → LED xanh |
| ☐ | P j35, P j43, P j51 | dải − | đực–đực ×3 | GND của LED |
| ☐ | P c16 | P a54 | đực–đực | GPIO 7 → nút XÁC NHẬN |
| ☐ | P c12 | P a59 | đực–đực | GPIO 18 → nút SOS |
| ☐ | P j56, P j61 | dải − | đực–đực ×2 | GND của nút |
| ☐ | P c15 | T e36 | đực–đực | GPIO 15 → điện trở 1K |
| ☐ | T a40 | T a1 | đực–đực | E transistor → GND |
| ☐ | T a42 | T a60 | đực–đực | C transistor → còi (−) |
| ☐ | P c21 | T j60 | đực–đực | **3V3 → còi (+)** |
| ☐ | 14 chân màn hình | P e/d (bảng mục 7) | đực–cái ×14 | |

Tổng cộng **15 dây đực–đực** và **14 dây đực–cái**. Số dây đang có đủ dùng.

## 9. Khi nào mới cần hàn?

- **Bản demo trên breadboard:** không cần hàn.
- **Cần hàn khi:**
  - Muốn làm bản cố định, gọn, mang đi không bị lỏng dây. Khi đó chuyển mạch sang **board đục lỗ** và hàn.
  - Hoặc một chân header bị lỏng hay gãy.
- Đó là bước sau và cần mỏ hàn, thiếc, nhựa thông. Khi nào đến bước đó, mình sẽ viết hướng dẫn hàn riêng.
