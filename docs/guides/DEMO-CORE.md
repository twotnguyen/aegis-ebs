# Demo sáu yêu cầu (diễn tập, không phải sự cố thật)

Mỗi cảnh chứng minh một yêu cầu của đề tài. Lệnh chạy từ thư mục gốc của repo. Mật khẩu được hỏi khi chạy (tài khoản mẫu in ra khi server khởi động).

## Chuẩn bị

1. Máy chạy server và ESP32 chung một mạng 2.4 GHz (`include/secrets.h`; đổi mạng thì phải nạp lại firmware).
2. Đang chạy `./run` thì tắt. Rồi chạy `./run demo reset` (bật 3 thiết bị `DEV-A-F05-A-01`, `DEV-A-F05-A-02` [ESP32], `DEV-A-F05-B-01` [*Văn phòng Kinh doanh*]; hoặc truyền danh sách mã cụ thể như `./run demo reset DEV-A-F05-A-02 DEV-A-F05-B-01` cho kịch bản 2 thiết bị bảo vệ). Database cũ được giữ lại dưới tên `aegis.db.bak-…`.
3. `./run`, chờ dòng `READY`. Server chỉ lấy địa chỉ IP lúc khởi động.
4. Mở hai client: `./run client DEV-A-F05-A-01 auto` và `./run client DEV-A-F05-B-01 auto`.
5. Cắm ESP32 và chờ màn hình báo đã kết nối; nếu không, bấm nút reset trên board.

Tab Operator trên dashboard dùng `JavaFleetManager` (tự động bật các thiết bị mô phỏng khi bấm *Fleet Start* và giữ nguyên 3 thiết bị tầng 5), nên các cảnh dưới đây phát bằng dòng lệnh để giữ đúng tập 3 thiết bị tầng 5 sạch.

## Sáu cảnh

| # | Yêu cầu | Làm | Người xem thấy |
|---|---|---|---|
| 1 | Phát đến nhiều client | `./run operator publish --user admin --floor 5 --title "Diễn tập cháy" --text "Ra cầu thang bộ"` | Hai client và ESP32 cùng báo |
| 2 | Ưu tiên | Phát `--priority INFO`, sau đó `--priority CRITICAL` | ESP32 chuyển sang `CRITICAL`; đưa số đo E1 bên dưới |
| 3 | Xác nhận | Bấm xác nhận trên một máy, rồi `./run operator status <alertId> --user admin` | Đúng tên các máy còn lại chưa xác nhận |
| 4 | Gửi lại | Đóng client B, phát, đợi 45 giây, `status`, mở lại client B, `status` | `FAILED, attempts 4`, sau khi mở lại thì thành đã nhận |
| 5 | Nhật ký | `./run demo audit <alertId>` và `./run rmi` | Chuỗi phát → nhận → xác nhận, kèm người và thiết bị |
| 6 | Phân quyền | `./run operator publish --user floor7 --floor 5 --title x --text y`, rồi `./run demo revoke` | `FORBIDDEN` cả hai lần; lần sau là tài khoản bị khoá khi phiên đang mở |

Kết thúc: `./run operator cancel <alertId> --user admin` cho từng cảnh báo còn hiệu lực.

## Số đo đã có

Đo ngày 2026-12-23 trên MacBook, server và client giả lập cùng máy (loopback). File gốc: `docs/evidence/core/` và `docs/evidence/benchmark/`.

- **Ưu tiên (E1):** 100 thiết bị, 100 `INFO` rồi 1 `CRITICAL`. Trung vị từ lúc tạo đến lúc nhận: `CRITICAL` 177 ms, `INFO` 10,9 giây. Khi `CRITICAL` xong còn 9.932/10.000 lượt `INFO` chưa đến.
- **Quy mô (E2):** 100 client p95 297–322 ms; 150 client p95 432–505 ms; ba lần mỗi mức, không mất delivery.
- **Gửi lại (E3):** không ACK thì gửi 4 lần rồi `FAILED`; thiết bị offline nối lại nhận qua `SYNC` và chuyển sang đã nhận; server bị kill giữa chừng thì khởi động lại gửi tiếp; delivery đã `FAILED` không bị gửi lại sau restart.
- **Lịch sử dài (E5):** 1.000 cảnh báo cũ và 100 còn hiệu lực, `SYNC` xong trong 0,27 giây.
- **Phân quyền (E4):** 4 vai trò × trong/ngoài phạm vi × publish/update/status/cancel, chạy trong `CoreLimitsTest.permissionMatrix`.

Đo lại: `python3 scripts/core_experiments.py` và `bash scripts/bench-load.sh 150`.

## Giới hạn cần nói rõ khi bị hỏi

- Mọi thiết bị mẫu dùng chung một mật khẩu, nên ai biết mật khẩu đó giả được thiết bị khác. Vì vậy xác nhận chỉ được ghi cho thiết bị, không ghi tên người.
- Nhật ký chống sửa xoá bằng trigger; người sửa được file database vẫn gỡ được trigger.
- Cổng 9444 và 9447 không xác thực, chỉ nghe loopback (`--lan-status` để mở).
- Hộp thư của ESP32 giữ 16 cảnh báo; khi đầy, cảnh báo ít khẩn nhất bị đẩy ra trước.
