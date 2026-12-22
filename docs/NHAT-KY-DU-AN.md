# Nhật ký dự án: những gì đã làm (18–22/12/2026)

Tổng hợp từ các phiên làm việc trên máy phát triển, đối chiếu với lịch sử git và tài liệu trong repo ngày 22/12/2026. Giờ ghi theo GMT+7. Bản ghi phiên thô không đưa vào repo vì có thông tin riêng.

Phần mềm AEGIS-EBS đã có từ trước (tới PR #11, ngày 01/12). Tài liệu này chỉ ghi phần làm thêm sau đó.

## 1. Bối cảnh

- **Đề tài:** hệ thống thông báo khẩn cấp cho tòa nhà văn phòng: mức ưu tiên, xác nhận đã nhận, gửi lại khi thất bại, ghi nhật ký, phân quyền người phát.
- **Chấm điểm:** nền tảng Lập trình mạng 70%, mức độ hoàn thiện và chuyên nghiệp (giao diện, chức năng) 30%. Được kết hợp kỹ thuật ngoài môn.
- Bảng đối chiếu từng yêu cầu nằm ở [README](../README.md).

## 2. Quyết định chính

| Quyết định | Lý do |
|---|---|
| Làm tiếp AEGIS-EBS, không viết lại | Đã phủ đủ yêu cầu đề tài và Bài 1–9 |
| Thêm ESP32-S3 làm thiết bị thật (Zone Beacon), cùng giao thức EBSP/2.0 | Điểm "ứng dụng thực tế": trước đó mọi thiết bị đều là phần mềm |
| Chỉ mua một ESP32 | Tiết kiệm chi phí; demo đúng khu vực bằng ESP32 và client trên máy khác |
| Màn hình TFT 2.4" cảm ứng ILI9341 | Màu theo mức ưu tiên, chạm để xác nhận |
| Đưa giáo trình, slide, CMP381 và ghi chú ôn thi vào repo | Quyết định của chủ dự án, sau khi đã được cảnh báo repo public |
| Giấy phép MIT | Không áp dụng cho `docs/course/` và ảnh sản phẩm |
| Dùng bản mô phỏng HTML thay ảnh chụp board | Chủ dự án chọn; tài liệu ghi rõ là hình minh họa |

## 3. Dòng thời gian

### 18/12: khảo sát và firmware đầu tiên
- Rà bộ tài liệu môn học, sửa 4 lỗi nhỏ (số trang, một dòng không phải sai lệch).
- Build và chạy AEGIS-EBS trên Windows: 407 test Java, 0 lỗi.
- Cài PlatformIO, tự kiểm tra board (16 MB flash, 8 MB PSRAM, Wi-Fi, đèn RGB, nút BOOT).
- Firmware `zone-beacon`, ba giai đoạn:
  1. Tự tìm server bằng UDP broadcast.
  2. TLS, đăng nhập thiết bị, heartbeat.
  3. Lưu cảnh báo vào flash rồi mới `ACK_RECEIVED`, `ACK_USER`, hủy cảnh báo, SOS.
- Thêm thông điệp `DEVICE_SOS` vào protocol, server và dashboard. Test: 408 Java, 23 dashboard.
- PR #12 đã merge. Làm sạch database và flash của ESP32 để chuẩn bị demo.

### 21/12: linh kiện và lắp ráp
- Mua đợt 2 (217.000₫). Viết danh mục linh kiện kèm thông số, ảnh từ hai shop.
- Viết hướng dẫn cắm từng lỗ (Markdown và HTML), sơ đồ breadboard, 5 firmware thử trong `firmware/hw-test`.
- Kết quả thử: LED, nút, còi, màn hình và cảm ứng, thử tổng hợp đều đạt.

### Đêm 21/12 đến rạng sáng 22/12: tích hợp và hoàn thiện
- Nối LED, còi, màn hình, nút XÁC NHẬN và SOS vào `zone-beacon`.
- Thử với server thật: CRITICAL, WARNING, INFO, xác nhận bằng nút và bằng chạm, SOS, hủy, tắt rồi bật server (xác nhận lúc offline được gửi bù). Chi tiết: [bằng chứng H01–H09](evidence/hardware/2026-12-22-zone-beacon.md).
- Sắp lại `docs/` theo mục đích, thêm mục đối chiếu đề tài và tiêu chí vào README, sửa số test đã lệch.
- Thêm job CI build firmware, bổ sung báo cáo và slide, đưa tài liệu thiết kế gốc vào [plan/](plan/README.md), thêm bản mô phỏng thiết bị và LICENSE.
- PR #13 đã merge vào `main`, CI đạt.

### Tối 22/12: multicast trên ESP32
- Thêm `hint_listener` vào firmware, đã nạp lên board. Kết quả H11 và H12 đạt, chi tiết ở [bằng chứng phần cứng](evidence/hardware/2026-12-22-zone-beacon.md).
- Ban đầu gói `239.10.10.10` không tới board vì router để Multicast Mode = Snooping; đổi sang Disable thì tới được.

### Khuya 22/12: chạy thử toàn hệ thống và chuẩn bị nộp
- Sửa client JavaFX còn hiện cảnh báo đã hủy sau khi kết nối lại, và `ACK_CANCEL` thiếu `deliveryId`.
- Sửa web bridge thỉnh thoảng mất `HELLO` (hai luồng Python cùng đọc và ghi một socket TLS). Đo: [verify ngày 22/12](evidence/verify/verify-2026-12-22.md).
- Tạo [báo cáo Word](report/BAO-CAO.docx) và [slide](report/SLIDES.pptx). Sửa file `.md` không tự cập nhật hai file này.
- Cất database cũ vào `backups/`, hủy hai cảnh báo còn kẹt trên board trước khi bỏ database đó.

## 4. Lỗi đã gặp và cách xử lý

Hữu ích khi trả lời câu hỏi bảo vệ.

| Hiện tượng | Nguyên nhân | Cách xử lý |
|---|---|---|
| ESP32 không so được fingerprint chứng chỉ | Thư viện TLS không giữ chứng chỉ sau bắt tay | Nhúng chứng chỉ server làm trust anchor duy nhất, đồng bộ giờ NTP trước khi nối |
| Board tự khởi động lại sau bắt tay TLS | Bộ đệm thiếu 1 byte cho ký tự kết thúc chuỗi | Cấp phát `len + 5` |
| p50/p95/p99 khoảng 1,5 tỷ ms | Cảnh báo cũ từ 01/12 được xác nhận muộn | Tạo database mới |
| Cảnh báo cũ kẹt trên ESP32 sau khi reset database | Server mới không biết chúng nên không gửi hủy | Hủy chúng trên database cũ khi board đang nối, hoặc xóa flash ESP32 rồi nạp lại |
| Client Java còn hiện cảnh báo đã hủy | Dòng tombstone không có nội dung làm hỏng lượt xử lý `SYNC_RESULT` | Kiểm cờ đã hủy trước khi đọc nội dung |
| Phát cảnh báo từ web thỉnh thoảng lỗi 500 | Đọc và ghi một socket TLS từ hai luồng | Socket không chặn, mọi thao tác TLS qua một khóa |
| Còi không kêu | Chân 5V của board không ra điện khi cấp qua cổng COM | Chuyển còi sang 3V3 |
| Bản HTML hướng dẫn vẫn ghi 5V | HTML sinh từ `html_guide.py`, không đọc file `.md` | Sửa bộ sinh rồi sinh lại |
| Gửi cảnh báo tiếng Việt bằng `curl` bị lỗi JSON | Mã hóa dòng lệnh trên Windows | Gửi bằng script Python UTF-8 |
| LED đỏ còn sáng sau khi xác nhận WARNING | Không phải lỗi: CRITICAL trước đó chưa bị hủy | Hủy CRITICAL |

## 5. Trạng thái và việc còn lại

**Hiện có:** `main` ở commit `3518865` (merge PR #14); đã chạy lại trên MacBook ngày 22/12, xem [checklist demo](guides/DEMO-MACBOOK.md). Số test lấy từ [verify ngày 22/12](evidence/verify/verify-2026-12-22.md): 410 Java (1 bỏ qua), 23 dashboard, 20 Python.

**Chưa làm hoặc chưa thử:**
- Trên board: mức EMERGENCY, cảnh báo hết hạn, nhiều board, mất điện khi đang ghi flash.
- Multicast trên Zone Beacon chỉ mới thử trên một router. Đổi mạng demo thì phải thử lại; router chặn multicast thì cảnh báo vẫn tới qua TLS.
- Ý tưởng đã đề xuất nhưng chưa làm: client web cho điện thoại, leo thang khi không ai xác nhận, nhãn "PHYSICAL" trên dashboard, lệnh tự kiểm tra thiết bị.
- Chưa có ảnh hoặc video chụp board thật.
- Chưa tổng duyệt với các máy của thành viên khác trong nhóm.
- Firmware chưa có test tự động; CI chỉ build.

**Lưu ý trước khi demo:**
- Tạo chứng chỉ server mới thì chạy lại `firmware/zone-beacon/tools/gen_server_cert_h.py` và nạp lại.
- Reset database thì hủy hết cảnh báo đang hoạt động trước (hoặc xóa flash ESP32).
- Cắm cáp vào cổng ghi **COM** trên board.
- Chi tiết nạp và chạy: [ZONE-BEACON](hardware/ZONE-BEACON.md), [BUILD](guides/BUILD.md).

**Lưu ý về repo public:** giáo trình, slide và ảnh sản phẩm đang công khai. Nếu bị yêu cầu gỡ thì phải xóa cả trong lịch sử git.

## 6. Tài liệu liên quan

Mục lục đầy đủ: [docs/README.md](README.md). Mẫu báo cáo gốc của HUTECH: [report/MauBCMH.pdf](report/MauBCMH.pdf).
