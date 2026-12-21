# Test board (breadboard) MB-102

- **Link sản phẩm:** https://dientutuyetnga.com/products/test-board-mb-102
- **Giá tham khảo:** 18.000₫ (còn hàng) – kiểm tra ngày 2026-12-18
- **SKU:** XLAB21
- **Đang có:** 2 cái (1 cái mua đợt 1 + 1 cái mua đợt 2, 2026-12-21). Giá và tình trạng còn hàng kiểm tra lại ngày 2026-12-21: không đổi. Phần tóm tắt trên shop nay ghi thêm "830 lỗ".

![Test board MB-102](hinh-anh/test-board-mb-102.png)

## 1. Mô tả từ trang shop

Test Board MB-102 kích thước 165 × 55 × 10mm, 630 jack cắm, nhựa ABS chất lượng cao.

## 2. Thông tin từ trang shop

| Mục | Chi tiết |
|---|---|
| Kích thước | 165 × 55 × 10 mm |
| Số jack cắm | 630 (theo shop) |
| Vật liệu | Nhựa ABS |
| Giá | 18.000₫ |
| SKU | XLAB21 |
| Tình trạng | Còn hàng (2026-12-18) |

## 3. Thông tin tham khảo thêm (kiến thức chung)

- Chuẩn breadboard 2.54 mm, cắm linh kiện/chân header 2.54 mm xuyên lỗ.
- Dòng MB-102 thường có tổng **830 điểm cắm**: 630 điểm ở khu vực chính (63 cột × 10 lỗ) + 4 rail nguồn (2 rail trên, 2 rail dưới; tổng 200 điểm).
- Khu vực chính chia 2 nửa bởi rãnh giữa: mỗi cột có 5 lỗ liên thông ở nửa A–E và 5 lỗ liên thông ở nửa F–J (dùng cho IC chân DIP).
- Rail nguồn có đường kẻ đỏ (+) và xanh (−). Một số board chia rail ở giữa → nên kiểm tra thông mạch rail bằng đồng hồ trước khi dùng.
- Với ESP32-S3 (2 hàng header 2×22), có hai cách:
  - **Một breadboard:** không cắm board lên kiểu IC, vì board rộng sẽ che gần hết lỗ. Nối ra breadboard bằng dây bẹ **đực – cái** (đầu cái cắm chân ESP32-S3, đầu đực cắm lỗ breadboard).
  - **Hai breadboard** (đang có 2 cái): đặt hai board sát nhau rồi cắm ESP32-S3 bắc ngang chỗ nối, mỗi bên còn lỗ trống. Xem [so-do-noi-day.md](so-do-noi-day.md).
- Cấp nguồn 3.3 V/GND từ ESP32-S3 hoặc nguồn ngoài; nhớ nối chung GND. Không đấu nguồn ngoài > 3.3 V vào GPIO ESP32-S3.
- LED trên breadboard phải có điện trở hạn dòng nối tiếp.

## Bổ sung từ thegioiic.com

Sản phẩm tương đương: https://www.thegioiic.com/mb-102-breadboard-cam-linh-kien-830-lo (xem ngày 2026-12-21). Ảnh và thông số dưới đây lấy từ trang đó; đồ bạn có mua ở Tuyết Nga, có thể khác nhà sản xuất.

![Breadboard MB-102 830 lỗ](hinh-anh/test-board-mb-102-tgic.jpg)

| Mục | Giá trị (thegioiic) |
|---|---|
| Số lỗ | 830 |
| Kích thước | 165 × 54 × 9 mm |
| Khối lượng | 77 g |
| Dây cắm phù hợp | 20–29 AWG (lõi 0,3–0,8 mm) |
| Độ bền lỗ cắm | Trên 5.000 lần cắm rút |
| Giá | 21.660₫ / cái |

Đọc từ ảnh:
- Dải nguồn hai bên có vạch **đỏ (+)** và **xanh (−)** chạy liền một mạch từ đầu đến cuối board, tức dải không bị chia đôi ở giữa.
- Cột đánh số 1–63, hàng ghi chữ a–e và f–j, hai nửa ngăn bởi rãnh giữa. Đúng như mô tả ở [huong-dan-lap-rap.md](huong-dan-lap-rap.md).
- Cạnh bên có rãnh khớp để ghép nhiều board với nhau.
