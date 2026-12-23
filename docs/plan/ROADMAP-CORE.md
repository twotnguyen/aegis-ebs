# Kế hoạch phát triển: bám sát đề tài

> Đề tài: *"Hệ thống thông báo khẩn cấp cho tòa nhà văn phòng. Xây dựng hệ thống server phát thông báo khẩn cấp đến nhiều client trong mạng, hỗ trợ mức độ ưu tiên, xác nhận đã nhận, gửi lại khi thất bại, ghi nhật ký và phân quyền người được phép phát thông báo."*

Lập ngày 2026-12-23. Nguyên tắc: mỗi việc phải phục vụ một trong sáu yêu cầu và có cách chứng minh. Việc nào không trả lời được "yêu cầu nào?" thì không làm.

## 1. Hiện trạng

| # | Yêu cầu | Đã có | Còn thiếu |
|---|---|---|---|
| 1 | Phát đến nhiều client | TLS socket, fanout; client JavaFX, simulator, ESP32 | Đo lại sau các bản sửa |
| 2 | Mức độ ưu tiên | 4 mức, `PriorityScheduler`, `BoundedWriterQueue`, có unit test | Chưa chứng minh được bằng số đo hay cảnh demo |
| 3 | Xác nhận đã nhận | 2 tầng `ACK_RECEIVED` / `ACK_USER` | `userId` trong `ACK_USER` do thiết bị tự khai |
| 4 | Gửi lại khi thất bại | Retry 3s/6s/12s, chống trùng, khôi phục sau restart | Client Python không ACK cảnh báo nhận qua SYNC |
| 5 | Ghi nhật ký | `audit_events`, xem qua `./run rmi` và tab Admin | Demo bị nhiễu bởi `DELIVERY_FAILED` của thiết bị mẫu offline |
| 6 | Phân quyền phát | RBAC theo building/floor, kiểm ở server | Cổng 9444 và 9447 mở cho cả LAN, không xác thực |

Đã xong trong branch `feat/core-requirements`: sửa lỗi huỷ/cập nhật báo thành công giả, publish báo lỗi nhưng vẫn phát, SYNC ăn lượt retry, hết hạn không báo, ACK muộn không được ghi nhận, bridge nhận POST từ trang lạ, ACK giả trên ESP32; thêm client phát lệnh Java (`./run operator`).

## 2. Việc cần làm, theo thứ tự

### Giai đoạn A — Chứng minh được sáu yêu cầu (bắt buộc trước bảo vệ)

| Việc | Yêu cầu | Xong khi |
|---|---|---|
| A1. Thí nghiệm ưu tiên: xếp nhiều `INFO` vào hàng đợi, rồi phát một `CRITICAL` | 2 | Có script chạy lại được, ghi độ trễ p50/p95 của hai mức. Nếu không thấy khác biệt thì ghi đúng như vậy và tìm nguyên nhân |
| A2. Chuẩn bị dữ liệu demo sạch: DB mới, chỉ phát đến thiết bị đang online | 1, 5 | Một lệnh reset; audit sau kịch bản demo không có `DELIVERY_FAILED` ngoài cảnh retry cố ý |
| A3. Viết lại kịch bản demo theo sáu yêu cầu, dùng `./run operator` | tất cả | Mỗi yêu cầu có một lệnh và một kết quả nhìn thấy được; chạy trọn hai lần liền không lỗi |
| A4. Đo lại quy mô 100–150 client trên mã hiện tại | 1 | Có số đo kèm commit SHA và máy đo trong `docs/evidence/` |

### Giai đoạn B — Lấp chỗ hổng

| Việc | Yêu cầu | Xong khi |
|---|---|---|
| B1. Server không tin `userId` do thiết bị khai (bỏ, hoặc gắn người dùng với phiên đăng nhập) | 3, 6 | Test: thiết bị không gán được xác nhận cho người dùng tuỳ ý |
| B2. Cổng 9444 và 9447 mặc định chỉ nghe loopback | 6 | Máy khác trong LAN không kết nối được; dashboard trên máy server vẫn chạy |
| B3. `scripts/ebsp.py` ACK cả cảnh báo nhận qua `SYNC_RESULT` | 3, 4 | Test: thiết bị giả lập offline rồi nối lại thì delivery thành `RECEIVED` |
| B4. Firmware: hơn 16 cảnh báo còn hiệu lực không làm chuông báo lại sau mỗi lần nối | 3, 4 | Thử trên board với 20 cảnh báo, khởi động lại hai lần |

### Giai đoạn C — Hồ sơ nộp

| Việc | Xong khi |
|---|---|
| C1. Cập nhật báo cáo, slide, `PROTOCOL.md`: client Java, hành vi SYNC, ACK muộn, inbox LittleFS | Không còn mô tả nào trái với mã |
| C2. Cập nhật số test trong README và báo cáo | Khớp surefire của lần chạy có lưu log |
| C3. Tập trả lời ba đường mã lõi: `MessageRouter`, `FanoutEngine`, `AlertClientEngine` | Giải thích được mà không nhìn tài liệu |

## 3. Đóng băng

Giữ nguyên, không thêm tính năng: twin 3D, CAP, Prometheus, chaos lab, phần cứng mới. UDP discovery, multicast, RMI và serialization giữ vì bám bài học, chỉ trình bày sau sáu yêu cầu.

## 4. Cần xác nhận với giảng viên

- Thang chấm và thời lượng demo.
- Client phát lệnh dạng dòng lệnh có đủ không, hay cần giao diện.
