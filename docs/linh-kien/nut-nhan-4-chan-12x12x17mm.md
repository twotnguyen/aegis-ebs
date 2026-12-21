# Nút nhấn 4 chân 12×12×17mm

- **Link sản phẩm:** https://dientutuyetnga.com/products/nut-nhan-4-chan-12x12x17mm
- **Giá:** 2.500₫ / con (còn hàng), kiểm tra ngày 2026-12-21
- **SKU:** XXX-B11.10
- **Đang có:** 2 con (nút XÁC NHẬN và nút SOS; mua đợt 2, 2026-12-21)

![Nút nhấn 12x12x17mm](hinh-anh/nut-nhan-12x12x17mm.png)

## 1. Mô tả (tóm tắt từ trang shop)

Nút nhấn nhả (tact switch) 4 chân, thân 12 × 12 mm, cao 17 mm. Kèm bản vẽ kích thước và sơ đồ mạch.

## 2. Thông tin từ trang shop

| Mục | Chi tiết |
|---|---|
| Kích thước thân | 12 × 12 mm |
| Chiều cao | 17 mm |
| Số chân | 4 |
| Giá | 2.500₫ / con |

Bản vẽ trong mô tả sản phẩm:

![Bản vẽ nút nhấn 12x12](hinh-anh/nut-nhan-12x12x17mm-ban-ve.png)

Đọc từ bản vẽ:
- **Sơ đồ mạch:**
  - Chân **① và ②** luôn nối thông nhau; chân **③ và ④** cũng vậy.
  - Khi nhấn, nhóm ①② nối sang nhóm ③④.
- **Kích thước lắp:** hai chân thông nhau cách nhau **12,5 mm**, nằm **ở hai phía đối diện của thân nút**. Hai chân thuộc hai nhóm khác nhau, ở **cùng một phía**, cách nhau **5 mm** (bước 5 mm, lỗ Ø1,3 mm).
- Chân rộng 1 mm, dài khoảng 3,5 mm.

## 3. Thông tin tham khảo thêm (kiến thức chung)

- **Cách nối chắc chắn nhất:** dùng **hai chân chéo góc** (① và ④). Hai chân này chắc chắn thuộc hai nhóm khác nhau, xoay nút thế nào cũng đúng.
- **Không cần điện trở:** nối một chân vào GPIO, chân chéo góc vào GND, và bật `INPUT_PULLUP` trong firmware. Nhấn thì đọc mức LOW.
- **Chống dội phím:** firmware zone-beacon chờ tín hiệu ổn định 30 ms rồi mới nhận.
- **Dùng trong dự án:**
  - **GPIO 7:** nút XÁC NHẬN, nhấn nhanh để gửi `ACK_USER`.
  - **GPIO 18:** nút SOS, giữ 3 giây để gửi `DEVICE_SOS`.
- **Cắm breadboard:** chân to và bước 5 mm không khớp bước 2,54 mm. Nên ấn nút nằm vắt qua rãnh giữa breadboard; có thể phải ấn hơi mạnh.

## Bổ sung từ thegioiic.com

Sản phẩm tương đương: https://www.thegioiic.com/nut-nhan-12x12mm-cao-17mm-4-chan-xuyen-lo (xem ngày 2026-12-21). Ảnh và thông số dưới đây lấy từ trang đó; đồ bạn có mua ở Tuyết Nga, có thể khác nhà sản xuất.

![Nút nhấn 12x12mm cao 17mm](hinh-anh/nut-nhan-12x12x17-tgic.jpg)

| Mục | Giá trị (thegioiic) |
|---|---|
| Kích thước | 12 × 12 mm, cao 17 mm |
| Số chân | 4, xuyên lỗ |
| Kiểu | Nhấn nhả, bấm thẳng, không chống nước |
| Định mức | 0,1 A @ 12 VDC (bảng); bản vẽ ghi 50 mA @ 12 VDC |
| Vật liệu tiếp điểm | Niken |
| Tuổi thọ | 100.000 lần |
| Nhiệt độ hoạt động | −35 đến +85 °C |
| Giá | 1.482₫ / cái |

Bản vẽ và cấu tạo:

![Bản vẽ nút 12x12 (thegioiic)](hinh-anh/nut-nhan-12x12-tgic-ban-ve.jpg)

Đọc từ bản vẽ:
- **Sơ đồ (SCHEMATIC):** **A nối B** và **C nối D** cố định; công tắc nằm giữa cặp A–B và cặp C–D. A và B nằm ở hai phía đối diện của thân nút, cách nhau 12,5 mm. Kết luận này khớp với bản vẽ của Tuyết Nga và với cách cắm trong [huong-dan-lap-rap.md](huong-dan-lap-rap.md).
- **Bố trí lỗ:** 12,5 mm × 4,5 mm (Tuyết Nga ghi 5 mm), lỗ Ø1,8 mm.
- **Lực nhấn:** khoảng 180–250 gf, hành trình 0,35 mm. Điện trở tiếp điểm tối đa 50 mΩ.
- **Cấu tạo:** đế có 4 chân (1), lò xo đĩa kim loại (3), núm nhấn (4) và nắp giữ (5).
