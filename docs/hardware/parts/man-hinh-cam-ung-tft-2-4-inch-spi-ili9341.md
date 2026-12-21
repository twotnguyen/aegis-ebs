# Màn hình cảm ứng TFT 2.4" SPI ILI9341

- **Link sản phẩm:** https://dientutuyetnga.com/products/man-hinh-cam-ung-tft-2-4-inch-spi-ili9341
- **Giá:** 154.000₫ (còn hàng), kiểm tra ngày 2026-12-21
- **SKU:** XXX-VANGC13
- **Đang có:** 1 cái (mua đợt 2, 2026-12-21)

![Màn hình TFT 2.4 inch ILI9341](hinh-anh/man-hinh-tft-2-4-ili9341.png)

## 1. Mô tả (tóm tắt từ trang shop)

- Module màn hình màu 2,4 inch, dùng chip điều khiển ILI9341 qua giao tiếp SPI.
- Chỉ cần vài chân IO là điều khiển được.
- Có lớp cảm ứng và khe thẻ SD trên mặt sau.
- Shop ghi tương thích với Arduino Uno, STM32, C51 và các kit khác, có kèm chương trình mẫu.

## 2. Thông tin từ trang shop

| Mục | Chi tiết |
|---|---|
| Kích thước module | 77,18 × 42,72 mm |
| Kích thước màn hình | 2,4 inch |
| Độ phân giải | 320 × 240 |
| Màu | 16 bit RGB, 65K màu |
| Chip điều khiển | ILI9341 |
| Giao tiếp | SPI |
| Cảm ứng | Có |
| Mở rộng | Khe thẻ SD |
| Nguồn (bảng chân) | 5V hoặc 3,3V |

Bảng chân theo ảnh mô tả của shop:

![Bảng chân màn hình TFT 2.4 inch](hinh-anh/man-hinh-tft-2-4-ili9341-mo-ta.png)

| # | Chân | Chức năng |
|---|---|---|
| 1 | VCC | Nguồn 5V / 3,3V |
| 2 | GND | Đất |
| 3 | CS | Chọn chip LCD, tích cực mức thấp |
| 4 | RESET | Reset LCD, tích cực mức thấp |
| 5 | DC/RS | Mức thấp = lệnh (thanh ghi), mức cao = dữ liệu |
| 6 | SDI (MOSI) | Dữ liệu ghi vào SPI |
| 7 | SCK | Xung clock SPI |
| 8 | LED | Đèn nền, sáng ở mức cao. Không cần điều khiển thì nối 3,3V để luôn sáng |
| 9 | SDO (MISO) | Dữ liệu đọc từ SPI. Không cần đọc thì có thể bỏ trống |
| 10 | T_CLK | Clock SPI của cảm ứng |
| 11 | T_CS | Chọn chip cảm ứng, tích cực mức thấp |
| 12 | T_DIN | Dữ liệu vào cảm ứng |
| 13 | T_DO | Dữ liệu ra từ cảm ứng |
| 14 | T_IRQ | Ngắt cảm ứng, mức thấp khi có chạm |

Chân 10–14 chỉ cần nối khi dùng cảm ứng.

## 3. Ảnh và thông số bổ sung từ thegioiic.com

Nguồn: https://www.thegioiic.com/module-lcd-2-4inch-240x320-tft-ili9341-giao-tiep-spi (mã IC13838, xem ngày 2026-12-21).

> **Lưu ý:** thegioiic bán **bản không cảm ứng** (bảng thông số ghi "Cảm ứng: Không"). Mạch in giống hệt bản bạn mua: cùng 14 chân, cùng thứ tự, cùng kích thước. Chỉ khác là bản của bạn có thêm lớp cảm ứng trên mặt kính. Ảnh dưới đây dùng để xem chân và kích thước.

**Mặt trước và mặt sau.** Hàng 14 chân màu vàng đã được **hàn sẵn**, nên bạn không cần hàn gì.

![Mặt trước màn hình TFT 2.4 inch](hinh-anh/tft-2-4-tgic-mat-truoc.jpg)

![Mặt sau màn hình TFT 2.4 inch, có tên từng chân](hinh-anh/tft-2-4-tgic-mat-sau.jpg)

**Bản vẽ kích thước, có tên 14 chân.** Đây là ảnh dễ đọc nhất để biết chân nào là chân nào:

![Bản vẽ kích thước và thứ tự chân](hinh-anh/tft-2-4-tgic-ban-ve-kich-thuoc.jpg)

Đọc từ bản vẽ:
- **Thứ tự chân J2**, từ trái sang phải khi màn hình ngửa lên và hàng chân ở phía dưới: `VCC, GND, CS, RESET, D/C, SDI(MOSI), SCK, LED, SDO(MISO), T_CLK, T_CS, T_DIN, T_DO, T_IRQ`. Chân **VCC có đế vuông**, các chân khác đế tròn. Đây là cách nhận ra chân số 1.
- Năm chân cuối (T_...) được ghi chú là **TOUCH**.
- **J4** ở cạnh trên là 4 lỗ của khe thẻ SD (SD_CS, SD_MOSI, SD_MISO, SD_SCK). Các lỗ này chưa hàn chân, và dự án không dùng.
- **Kích thước bo:** 77,18 × 42,72 mm. Vùng hiển thị cao khoảng 60,26 mm. 4 lỗ bắt vít Ø3,2 mm, tâm lỗ cách mép 3 mm.
- **Bước chân:** 2,54 mm, cắm vừa đầu cái của dây bẹ.

**Thông số theo bảng của thegioiic:**

| Mục | Giá trị |
|---|---|
| Kích thước đường chéo | 2,4 inch |
| IC điều khiển | ILI9341 |
| Giao tiếp | SPI |
| Độ phân giải | 240 × 320 pixel |
| Kích thước vùng nhìn | 36,72 × 48,96 mm |
| Điện áp cấp | 5 VDC (ghi trong bảng) |
| Đèn nền | LED |
| Chế độ hiển thị | Transmissive |
| Công nghệ | TFT, 65.536 màu |
| Kích thước | 77,18 × 42,72 mm |
| Nhiệt độ hoạt động | −10 đến +60 °C |

**Về điện áp:**
- thegioiic ghi 5V; Tuyết Nga ghi "5V/3,3V". Trên mặt sau có một IC ổn áp nhỏ (U2) hạ nguồn VCC xuống 3,3V cho màn hình.
- Chân tín hiệu (CS, SCK, SDI…) **chạy ở mức 3,3V**, khớp với ESP32-S3. Không được đưa tín hiệu 5V vào các chân này.
- Dự án cấp **VCC = 3V3** của ESP32. Đa số module loại này chạy tốt như vậy. Nếu màn hình tối, nhấp nháy hoặc trắng xóa dù đã nối đúng, chuyển dây VCC sang chân **5V** của ESP32. Cách này an toàn vì tín hiệu vẫn là 3,3V.

## 4. Thông tin tham khảo thêm (kiến thức chung)

- **Chip cảm ứng:** ảnh mặt sau cho thấy chip XPT2046, loại **cảm ứng điện trở**. Phải ấn hơi mạnh, bằng móng tay hoặc bút; chạm nhẹ như điện thoại sẽ không nhận.
- **Dùng chung SPI:** màn hình và cảm ứng có thể chung đường SPI (MOSI/SCK/MISO), phân biệt bằng hai chân CS riêng.
- **Thư viện cho ESP32-S3:** TFT_eSPI hoặc LovyanGFX. Cả hai đều hỗ trợ ILI9341 + XPT2046; LovyanGFX hiển thị được font tiếng Việt.
- **Chân trên ESP32-S3 của dự án:** xem [so-do-noi-day.md](so-do-noi-day.md).
