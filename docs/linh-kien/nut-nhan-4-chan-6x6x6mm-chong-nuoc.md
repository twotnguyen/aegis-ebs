# Nút nhấn 4 chân 6×6×6mm chống nước

- **Link sản phẩm:** https://dientutuyetnga.com/products/nut-nhan-4-chan-6x6x6mm-chong-nuoc
- **Giá tham khảo:** 2.500₫ / con (còn hàng) – kiểm tra ngày 2026-12-18
- **SKU:** không ghi trên trang

![Nút nhấn 4 chân 6x6x6mm](hinh-anh/nut-nhan-4-chan-6x6x6mm.png)

## 1. Mô tả từ trang shop

Nút Nhấn 4 Chân 6x6x6mm Chống Nước.

## 2. Thông tin từ trang shop

| Mục | Chi tiết |
|---|---|
| Loại | Nút nhấn 4 chân, kích thước danh định 6×6×6 mm, hàn xuyên lỗ (DIP) |
| Số lượng | 1 con (trang chỉ có 1 lựa chọn) |
| Giá | 2.500₫ |
| Tình trạng | Còn hàng (2026-12-18) |

Ảnh sản phẩm trên trang chụp nhiều chiều cao trục nhấn khác nhau; trang không có lựa chọn chiều cao, chỉ bán loại 6×6×6mm.

Bản vẽ trong mô tả sản phẩm của shop:

![Bản vẽ và sơ đồ chân nút nhấn 6x6](hinh-anh/nut-nhan-4-chan-6x6x6mm-ban-ve.png)

- Thân vuông 6.2 ± 0.1 × 6.2 ± 0.1 mm; trục nhấn đường kính 3.5 ± 0.1 mm.
- 4 chân Ø1 mm, khoảng cách hàng chân 6.5 × 4.5 mm.
- Sơ đồ chân: **①–② thông nhau**, **③–④ thông nhau**; khi nhấn thì nối cặp ①–② với cặp ③–④. Đây là tiếp điểm **thường mở (NO)**, dạng momentary (nhấn giữ thì nối, nhả thì hở).
- Shop chỉ ghi "chống nước" ở tên; trang không nêu tiêu chuẩn IP, vật liệu hay chi tiết chống nước.

## 3. Thông tin tham khảo thêm (kiến thức chung)

- Cách nối với ESP32-S3 (dùng trở kéo lên nội bộ): dùng 1 chân ở cặp ①–② nối **GND**, 1 chân ở cặp ③–④ nối **GPIO** (ví dụ GPIO4). Trong code: `pinMode(4, INPUT_PULLUP)` → chưa nhấn đọc **HIGH**, nhấn đọc **LOW**.
- Không nối nhầm hai chân cùng một cặp vào GPIO/GND (chúng luôn thông nhau). Có thể dùng hai chân chéo nhau của nút để chắc chắn lấy đúng 2 cặp.
- Nhấn/nhả cơ khí bị rung (bounce) → cần debounce trong code (chờ 20–50 ms) hoặc thêm tụ 100 nF + trở 10 kΩ khi đi dây dài/nhiễu.
- Nút chỉ dùng cho tín hiệu logic 3.3 V; không dùng trực tiếp để đóng tải lớn (động cơ, relay...) – phải qua transistor/relay.
- Dòng/áp định mức tối đa tùy loại 6×6 (thường khoảng 12 V / 50 mA DC); dùng 3.3 V an toàn.

## Bổ sung từ thegioiic.com

Sản phẩm tương đương: https://www.thegioiic.com/nut-nhan-6x6mm-cao-6mm-4-chan-xuyen-lo (xem ngày 2026-12-21; thegioiic không có đúng loại 6×6 xuyên lỗ chống nước, đây là loại thường cùng kích thước). Ảnh và thông số dưới đây lấy từ trang đó; đồ bạn có mua ở Tuyết Nga, có thể khác nhà sản xuất.

![Nút nhấn 6x6mm cao 6mm](hinh-anh/nut-nhan-6x6-tgic.jpg)

| Mục | Giá trị (thegioiic) |
|---|---|
| Kích thước | 6 × 6 mm, cao 6 mm |
| Số chân | 4, xuyên lỗ |
| Kiểu | Nhấn nhả, bấm thẳng, **không** chống nước |
| Định mức | 50 mA @ 12 VDC |
| Tuổi thọ | 100.000 lần |
| Nhiệt độ hoạt động | −35 đến +85 °C |
| Giá | 456₫ / cái |

![Bản vẽ nút 6x6 (thegioiic)](hinh-anh/nut-nhan-6x6-tgic-ban-ve.jpg)

- Sơ đồ mạch giống bản vẽ của Tuyết Nga: **① nối ②**, **③ nối ④**, nhấn thì hai cặp nối với nhau. Bố trí lỗ 6,5 × 4,5 mm (trên bản vẽ PCB ghi 6,5 × 5).
- Ảnh dưới cho thấy loại 6×6 có nhiều chiều cao núm (H4.3 đến H19). Loại bạn có là H6.

![Các chiều cao núm nút 6x6](hinh-anh/nut-nhan-6x6-tgic-chieu-cao.jpg)
