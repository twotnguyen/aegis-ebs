# Anten 2.4G Wi-Fi Zigbee 3dBi FPC 20cm IPEX1

- **Link sản phẩm:** https://dientutuyetnga.com/products/anten-2-4g-wifi-zigbee-3dbi-fpc-dai-20cm-ipex1
- **Giá:** 9.000₫ (còn hàng), kiểm tra ngày 2026-12-21
- **SKU:** (shop không ghi)
- **Đang có:** 1 cái (dự phòng; mua đợt 2, 2026-12-21)

![Anten FPC 2.4G IPEX1](hinh-anh/anten-2-4g-fpc-ipex1.png)

## 1. Mô tả (tóm tắt từ trang shop)

Anten dán dạng mạch dẻo (FPC) cho băng tần 2,4 GHz (Wi-Fi / Zigbee), độ lợi 3 dBi, dây dài 20 cm, đầu nối IPEX1 (U.FL).

## 2. Thông tin từ trang shop

| Mục | Chi tiết |
|---|---|
| Tần số | 2400–2500 MHz |
| Độ lợi | 3 dBi |
| Tổng chiều dài (cả dây) | 20 cm |
| Kích thước tấm anten | 43 × 4 mm |
| Đầu nối | IPEX 1 |

## 3. Thông tin tham khảo thêm (kiến thức chung)

- **Đúng loại đầu nối:** board ESP32-S3 N16R8 bản "Cắm Anten" có đầu nối **U.FL / IPEX1** (xem [esp32-s3-n16r8.md](esp32-s3-n16r8.md)). IPEX1 và U.FL là cùng một loại đầu nối. **Không** dùng được với loại IPEX3/4 (MHF4), vì đầu nhỏ hơn.
- **Khi nào cần:** chỉ khi Wi-Fi ở phòng demo yếu.
  - Khi thử ở nhà, anten PCB có sẵn trên board bắt sóng tốt (khoảng −27 đến −53 dBm).
  - Board có cả anten PCB lẫn đầu nối ngoài. Trên nhiều board, muốn dùng anten ngoài phải chuyển một điện trở 0Ω chọn đường RF. Cần kiểm tra board thật trước khi dựa vào anten này.
- **Cắm và rút:** đầu IPEX rất nhỏ và chịu được ít lần cắm rút (khoảng vài chục lần). Ấn thẳng xuống; khi rút thì nhấc thẳng lên, không kéo bằng dây.
- **Vị trí đặt:** tấm anten để xa kim loại và xa màn hình, dán thẳng đứng nếu được.

## Bổ sung từ thegioiic.com

Đã tìm ngày 2026-12-21 nhưng thegioiic **không có loại tương đương**: chỉ có dây anten 2,4 GHz IPEX dài 12 cm (AntennaHome AH2G.303), không phải anten dán FPC 43 × 4 mm dây 20 cm. Thông tin trong file giữ nguyên theo Tuyết Nga.
