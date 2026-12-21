# Sơ đồ nối dây – AEGIS Zone Beacon (ESP32-S3 N16R8)

Áp dụng cho đồ đã có sau đợt mua 2026-12-21. Firmware: `firmware/zone-beacon` (xem tổng quan ở [../ZONE-BEACON.md](../ZONE-BEACON.md)).

> **Rút cáp USB khỏi ESP32 trước khi cắm hoặc rút bất kỳ dây nào.** Cắm xong, kiểm tra lại toàn bộ rồi mới cấp điện.

## 1. Chọn chân

Mọi chân dùng đều nằm trên **hàng 1** của board:
`3V3, 3V3, RST, 4, 5, 6, 7, 15, 16, 17, 18, 8, 3, 46, 9, 10, 11, 12, 13, 14, 5V, GND`

Các chân **không dùng**, và lý do:

| Chân | Lý do |
|---|---|
| 35, 36, 37 | Nối sẵn với PSRAM octal của bản N16R8 |
| 0, 3, 45, 46 | Chân strapping: ảnh hưởng chế độ khởi động. GPIO 0 là nút BOOT, giữ làm nút dự phòng |
| 19, 20 | USB native |
| 43, 44 (TX/RX) | Nối với chip CH343, dùng để nạp code và xem log |
| 48, 38 | Đèn RGB trên board |

## 2. Bảng nối dây

### Màn hình TFT 2.4" ILI9341 + cảm ứng XPT2046 (SPI dùng chung)

| Chân màn hình | Nối với ESP32 | Ghi chú |
|---|---|---|
| VCC | 3V3 | |
| GND | GND | |
| CS | GPIO 10 | Chọn chip màn hình |
| RESET | GPIO 8 | |
| DC | GPIO 9 | Phân biệt lệnh / dữ liệu |
| SDI (MOSI) | GPIO 11 | Nối chung với T_DIN |
| SCK | GPIO 12 | Nối chung với T_CLK |
| LED | 3V3 | Đèn nền. Nối thẳng 3V3 cho an toàn; chỉnh độ sáng bằng PWM để sau |
| SDO (MISO) | GPIO 13 | Nối chung với T_DO |
| T_CLK | GPIO 12 | Chung với SCK |
| T_CS | GPIO 16 | Chọn chip cảm ứng |
| T_DIN | GPIO 11 | Chung với SDI |
| T_DO | GPIO 13 | Chung với SDO |
| T_IRQ | GPIO 17 | Báo có chạm (mức thấp khi chạm) |

Bốn chân của khe thẻ SD (SD_CS, SD_MOSI, SD_MISO, SD_SCK) để trống.

Với các chân dùng chung (11, 12, 13), nối từ ESP32 vào **một hàng trên breadboard**, rồi từ hàng đó kéo 2 dây: một tới chân màn hình, một tới chân cảm ứng.

### 3 đèn LED (mỗi LED một điện trở 220Ω)

```
GPIO 4 ──[220Ω]──►|── GND    LED ĐỎ    (CRITICAL / EMERGENCY)
GPIO 5 ──[220Ω]──►|── GND    LED VÀNG  (WARNING / INFO)
GPIO 6 ──[220Ω]──►|── GND    LED XANH  (trực tuyến)
```

- **Chân dài** của LED (cực +) nối về phía điện trở. **Chân ngắn** (cực −, mép vành LED bị vát phẳng) nối GND.
- Điện trở cắm chiều nào cũng được.
- Dòng mỗi LED khoảng (3,3 − 2,0) / 220 ≈ 6 mA, an toàn cho chân GPIO.

### 2 nút nhấn 12×12 (dùng trở kéo lên có sẵn trong ESP32, không cần điện trở)

```
GPIO 7  ──[NÚT XÁC NHẬN]── GND    nhấn nhanh  = ACK_USER
GPIO 18 ──[NÚT SOS]─────── GND    giữ 3 giây  = DEVICE_SOS
```

- Nút 4 chân: theo bản vẽ của shop, hai chân **ở hai phía đối diện của thân nút** (cách 12,5 mm) luôn nối thông nhau. Hai chân **cùng một phía** (cách 5 mm) thì chỉ nối khi nhấn. Cách chắc chắn nhất là nối **hai chân chéo góc** (xem [nut-nhan-4-chan-12x12x17mm.md](nut-nhan-4-chan-12x12x17mm.md)).
- Nút BOOT trên board (GPIO 0) vẫn hoạt động như cũ, làm dự phòng.

### Còi chủ động 2316 qua transistor S8050

```
              3V3
               │
           (+) còi 2316
           (−) │
               └── C ┐
GPIO 15 ──[1KΩ]── B  ├ S8050
               ┌── E ┘
               │
              GND
```

- **Chân S8050:** để mặt phẳng có chữ hướng về phía bạn, chân chĩa xuống. Từ trái sang phải là **E – B – C**.
  - Cắm ngược sẽ không kêu hoặc làm hỏng transistor. Đã có 2 con dự phòng.
- **Cực còi:** chân dài hoặc có dấu "+" là cực dương, nối 3V3.
- **Vì sao cần transistor:** còi cần khoảng 30 mA (còi chạy được từ 3V). Chân GPIO chỉ có 3,3V và không nên cấp dòng lớn trực tiếp, nên dùng transistor làm công tắc.
- Chân **5V** của board này **không ra điện** khi cắm cổng COM (đo ngày 2026-12-21), nên còi dùng 3V3. Tiếng hơi nhỏ hơn nhưng đúng nhịp.

## 3. Bố trí trên breadboard

ESP32-S3 DevKit rộng đúng 10 lỗ giữa hai hàng chân (25,40 mm). Nếu cắm trên một breadboard thì gần như không còn lỗ trống.

**Cách làm:** đặt **2 board MB-102** dựng dọc cạnh nhau, tháo 2 dải nguồn ở giữa cho hai board áp sát, rồi cắm ESP32 bắc ngang (USB hướng lên). Hàng chân `GND 5V … 3V3` vào hàng a của board P (phải), hàng chân còn lại vào hàng e của board T (trái). Mỗi chân còn 4 lỗ trống để cắm dây.

- **Board P (phải):** 3 LED, 2 nút, dải GND, và 14 dây đi lên màn hình.
- **Board T (trái):** transistor và còi.

Hướng dẫn cắm **từng lỗ một**, có hình minh họa: [huong-dan-lap-rap.md](huong-dan-lap-rap.md).

## 4. Thứ tự lắp và thử (mỗi bước nạp firmware thử riêng)

1. **LED:** nháy lần lượt từng đèn. Dễ nhất, kiểm tra được dải GND.
2. **Hai nút nhấn:** in ra Serial khi nhấn.
3. **Còi:** kêu 0,2 giây. Kiểm tra transistor cắm đúng chân.
4. **Màn hình:** hiện chữ và màu. Sau đó thử cảm ứng: chạm và in tọa độ.

Lỗi thường gặp:

| Hiện tượng | Nguyên nhân hay gặp |
|---|---|
| Màn hình trắng xóa | Sai chân DC / RESET / CS, hoặc chưa nối SDO–SDI đúng chiều |
| Đèn nền sáng nhưng không có hình | Sai thứ tự SDI/SCK |
| Chạm không ăn | T_CS / T_IRQ sai; loại cảm ứng điện trở phải ấn mạnh bằng móng tay hoặc bút |
| Còi kêu liên tục | Chân B và C của transistor chạm nhau, hoặc dây (−) của còi cắm nhầm vào GND |
| LED không sáng | LED cắm ngược chân |
