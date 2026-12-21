# Buzzer còi chủ động 2316 (3–24V)

- **Link sản phẩm:** https://dientutuyetnga.com/products/2316-buzzer-coi-chu-dong-3-24v
- **Giá:** 12.000₫ (còn hàng), kiểm tra ngày 2026-12-21
- **SKU:** (shop không ghi)
- **Đang có:** 1 cái (mua đợt 2, 2026-12-21)

![Buzzer chủ động XHXDZ-2316](hinh-anh/buzzer-2316.png)

## 1. Mô tả (tóm tắt từ trang shop)

- **Buzzer chủ động** (active buzzer), model XHX DZ-2316. Mạch dao động nằm sẵn bên trong, nên chỉ cần cấp nguồn DC là kêu, không cần tạo xung hay PWM từ vi điều khiển.
- Thân hình trụ, 2 chân.
- Shop gợi ý dùng cho mạch báo động, báo trạng thái, và các dự án Arduino / ESP32 / STM32.
- **Lưu ý của shop:**
  - Xác định đúng cực + và − trước khi nối.
  - Nếu điều khiển bằng GPIO thì cần kèm mạch điều khiển phù hợp.
  - Không cấp quá điện áp cho phép.

## 2. Thông tin từ trang shop

| Mục | Chi tiết |
|---|---|
| Model | XHX DZ-2316 |
| Loại | Buzzer chủ động, tích hợp mạch dao động |
| Điện áp | Tên sản phẩm ghi **3–24V DC**; bảng thông số ghi "chưa có thông tin xác nhận" |
| Số chân | 2 |
| Đường kính thân | 24 ± 0,5 mm |
| Chiều cao thân | 16 ± 0,5 mm (ảnh kích thước ghi 17,6 mm tính cả chân lồi) |
| Chiều dài chân | 14 ± 0,5 mm |
| Đường kính chân | 0,8 ± 0,1 mm |
| Khoảng cách 2 chân | 15 ± 0,5 mm |

## 3. Thông tin tham khảo thêm (kiến thức chung)

- **Cực tính:** trên mặt có lỗ của còi có in dấu **"+"** cạnh một chân. Chân đó nối 5V.
- **Cắm breadboard:** khoảng cách 15 mm gần bằng 6 bước lỗ (6 × 2,54 = 15,24 mm), nên cắm vừa. Chân 0,8 mm cũng vừa lỗ.
- **Không nối thẳng vào GPIO:** còi thường cần vài chục mA, quá sức chân ESP32-S3. Dùng transistor S8050 làm công tắc:
  `5V → (+) còi (−) → C | S8050 | E → GND`, và `GPIO 15 → 1K → B`. Xem [so-do-noi-day.md](so-do-noi-day.md).
- **Tiếng kêu:** chỉ có một tông cố định. Muốn tạo nhịp khác nhau theo mức ưu tiên thì bật/tắt còi theo nhịp trong firmware, ví dụ kêu liên tục cho CRITICAL, kêu ngắt quãng cho WARNING.

## Bổ sung từ thegioiic.com

Đã tìm ngày 2026-12-21 nhưng thegioiic **không có loại tương đương**: chỉ có còi chíp nhỏ 9–12 mm và còi báo động cỡ lớn, không có còi trụ 24 × 16 mm loại 2316. Thông tin trong file giữ nguyên theo Tuyết Nga.
