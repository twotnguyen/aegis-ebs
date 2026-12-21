# LED xanh lá 5mm

- **Link sản phẩm:** https://dientutuyetnga.com/products/led-xanh-la-5mm
- **Giá tham khảo:** 3.000₫ / bịch 10 con – 20.000₫ / bịch 100 con (còn hàng) – kiểm tra ngày 2026-12-18
- **SKU:** G034a-XLADOC23 (bịch 10 con) – XLADOC23 (bịch 100 con)

![LED xanh lá 5mm](hinh-anh/led-xanh-la-5mm.png)

## 1. Mô tả từ trang shop

Led xanh lá 5mm được sử dụng rất phổ biến trong nhiều mạch điện.

## 2. Thông tin từ trang shop

| Mục | Chi tiết |
|---|---|
| Loại | LED đơn, màu xanh lá, chân xuyên lỗ (DIP), đường kính 5 mm |
| Đóng gói | Bịch 10 con (3.000₫) hoặc bịch 100 con (20.000₫) |
| SKU | G034a-XLADOC23 (10 con), XLADOC23 (100 con) |
| Tình trạng | Còn hàng (2026-12-18) |

Kích thước theo ảnh bản vẽ trong mô tả sản phẩm (dùng chung bản vẽ LED 5mm):

![Bản vẽ kích thước LED 5mm](hinh-anh/led-5mm-kich-thuoc.png)

- Đường kính thân: 5.0 ± 0.2 mm; vành: 6.0 ± 0.2 mm.
- Chiều cao thân: 8.6 ± 0.3 mm.
- Chiều dài chân: 27.0 ± 3.0 mm; bước chân: 2.54 mm; chân 0.6 mm.
- **Anode (+)** là chân dài hơn; **Cathode (−)** là chân ngắn hơn, cạnh vành có vát phẳng.

## 3. Thông tin tham khảo thêm (kiến thức chung)

- LED phải có **điện trở hạn dòng** nối tiếp, không nối trực tiếp vào GPIO hay nguồn.
- Điện áp thuận tham khảo (shop không ghi): LED xanh lá 5mm thường $V_f \approx 2.0\text{–}2.2\,V$ (có loại xanh lá sáng cao hơn ~3 V), dòng làm việc thường 10–20 mA (dùng ~5–10 mA là đủ sáng và an toàn cho GPIO ESP32-S3).
- Công thức chọn trở với GPIO ESP32-S3 (3.3 V): $R = \frac{3.3 - V_f}{I}$. Ví dụ $V_f = 2.1\,V$, $I = 10\,mA \Rightarrow R \approx 120\,\Omega$ → dùng **150–330 Ω**.
- Cách nối phổ biến (bật mức HIGH): `GPIO → điện trở → chân dài (Anode +)`, `chân ngắn (Cathode −) → GND`.
- ESP32-S3 dùng logic 3.3 V, không đưa 5 V trực tiếp vào GPIO.

## Bổ sung từ thegioiic.com

Sản phẩm tương đương: https://www.thegioiic.com/led-xanh-la-5mm-duc-chan-dai (xem ngày 2026-12-21). Ảnh và thông số dưới đây lấy từ trang đó; đồ bạn có mua ở Tuyết Nga, có thể khác nhà sản xuất.

![LED xanh lá 5mm đục](hinh-anh/led-xanh-la-5mm-tgic.jpg)

| Mục | Giá trị (thegioiic) |
|---|---|
| Màu | Xanh lá |
| Loại | 5 mm, lens tròn, **đục** (khuếch tán ánh sáng), chân dài, xuyên lỗ |
| Điện áp thuận | 2,4 V |
| Góc nhìn | 35° |
| Giá | 285₫ / con |

Ghi chú:
- Ảnh LED của Tuyết Nga cũng là loại **lens đục**, nên đây là loại tương đương gần nhất.
- Bản vẽ của thegioiic khớp với bản vẽ ở trên: thân 5,0 mm, vành 6,0 mm có cạnh vát, chân dài 27 mm, bước chân 2,54 mm. Chân có chữ **ANODE** (dài hơn) là cực (+).
- Với V_f = 2,4 V và điện trở 220Ω, dòng khoảng (3,3 − 2,4) / 220 ≈ 4 mA. LED vẫn sáng rõ khi nhìn gần. Nếu thấy hơi tối khi demo, đổi sang điện trở nhỏ hơn (ví dụ 100–150Ω) vẫn an toàn.

![Bản vẽ kích thước LED 5mm (thegioiic)](hinh-anh/led-5mm-tgic-ban-ve.jpg)
