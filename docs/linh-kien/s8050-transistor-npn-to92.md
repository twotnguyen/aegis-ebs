# Transistor S8050 NPN TO-92

- **Link sản phẩm:** https://dientutuyetnga.com/products/s8050-transistor-8050-npn-to-92
- **Giá:** 1.000₫ / con (còn hàng), kiểm tra ngày 2026-12-21
- **SKU:** A622-A7.26
- **Đang có:** 3 con (1 dùng, 2 dự phòng; mua đợt 2, 2026-12-21)

![Transistor S8050 TO-92](hinh-anh/s8050-to92.png)

## 1. Mô tả (tóm tắt từ trang shop)

Transistor S8050 loại NPN, vỏ TO-92, 3 chân xuyên lỗ. Shop không ghi thêm thông số.

## 2. Thông tin từ trang shop

| Mục | Chi tiết |
|---|---|
| Loại | NPN |
| Vỏ | TO-92, 3 chân xuyên lỗ |
| Giá | 1.000₫ / con |
| SKU | A622-A7.26 |

## 3. Thông tin tham khảo thêm (kiến thức chung, shop không ghi)

- **Thông số tiêu biểu của S8050:**
  - Dòng collector tối đa khoảng 500 mA, V_CEO khoảng 25V.
  - Hệ số khuếch đại h_FE khoảng 85–300 (chữ cái sau mã, ví dụ "D", cho biết dải h_FE).
- **Thứ tự chân thường gặp:** để **mặt phẳng có chữ hướng về phía mình**, chân chĩa xuống, từ trái sang phải là **E – B – C**.
  - Một số nhà sản xuất xếp khác. Nếu mạch không chạy, đo bằng đồng hồ vạn năng ở thang diode: B là chân dẫn tới cả E và C khi que đỏ đặt ở B.
- **Dùng trong dự án:** công tắc phía thấp (low-side) cho còi 2316.
  - B nối GPIO 15 qua điện trở 1K.
  - C nối cực (−) của còi; cực (+) của còi nối 5V.
  - E nối GND.
  - GPIO lên mức HIGH thì còi kêu.
- **Cắm ngược C–E:** transistor vẫn dẫn yếu hoặc không dẫn, còi kêu nhỏ hoặc không kêu. Cắm sai có thể làm hỏng transistor, vì vậy mua 2 con dự phòng.

## Bổ sung từ thegioiic.com

Sản phẩm tương đương: https://www.thegioiic.com/s8050-d-transistor-npn-25v-1-5a-3-chan-to-92 (xem ngày 2026-12-21). Ảnh và thông số dưới đây lấy từ trang đó; đồ bạn có mua ở Tuyết Nga, có thể khác nhà sản xuất.

![Transistor S8050 TO-92](hinh-anh/s8050-tgic.jpg)

| Mục | Giá trị (thegioiic) |
|---|---|
| Loại | NPN, vỏ TO-92, 3 chân xuyên lỗ |
| V_CE tối đa | 25 V |
| I_C tối đa | 1,5 A |
| Công suất tối đa | 625 mW |
| h_FE tối thiểu | 40 (ở I_C = 800 mA, V_CE = 1 V) |
| V_CE(sat) tối đa | 500 mV (ở I_C = 800 mA, I_B = 80 mA) |
| Tần số chuyển đổi | 190 MHz |
| Nhiệt độ hoạt động | −55 đến 150 °C |
| Giá | 342₫ / cái |

Ghi chú:
- Ảnh cho thấy rõ mặt phẳng in chữ `S8050 / D 331`: chữ **D** là nhóm h_FE. Đặt mặt chữ này hướng về phía bạn để đọc thứ tự chân E – B – C.
- thegioiic ghi I_C tối đa 1,5 A; nhiều datasheet S8050 khác ghi 0,5–0,7 A, tùy nhà sản xuất. Còi chỉ cần khoảng 30 mA nên cả hai đều thừa sức.
