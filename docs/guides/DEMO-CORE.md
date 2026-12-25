# Demo sáu yêu cầu (diễn tập, không phải sự cố thật)

Mỗi cảnh chứng minh một yêu cầu của đề tài. Lệnh chạy từ thư mục gốc của repo (**macOS/Linux:** `./run ...`; **Windows PowerShell:** **`.\run.cmd ...`** — bắt buộc có `.\`, không gõ trần `run.cmd`; **Windows CMD:** `run.cmd ...`). Mật khẩu được hỏi khi chạy (tài khoản mẫu in ra khi server khởi động).

## Chuẩn bị

1. Máy chạy server và ESP32-S3 (`DEV-A-F05-A-02`, ghim Internal Root CA `certs/aegis-ca.crt` với `CN=AEGIS-BLD-A`, kiểm chặt `SERVER_HELLO` `nonce`/`serverId`) chung một mạng 2.4 GHz (`include/secrets.h`; đổi mạng thì phải nạp lại firmware).
2. Đang chạy `./run` thì tắt. Rồi chạy `./run demo reset` (bật 3 thiết bị `DEV-A-F05-A-01`, `DEV-A-F05-A-02` [ESP32], `DEV-A-F05-B-01` [*Văn phòng Kinh doanh*]; hoặc truyền danh sách mã cụ thể như `./run demo reset DEV-A-F05-A-02 DEV-A-F05-B-01` cho kịch bản 2 thiết bị bảo vệ). Database cũ được giữ lại dưới tên `aegis.db.bak-…`.
3. `./run` (khởi động Edge SQLite WAL + Java `WebBridgeServer` `:9445` không cần Python bridge runtime + Vite 3D Dashboard `:5173` **7 tab**), chờ dòng `READY`. Server chỉ lấy địa chỉ IP lúc khởi động.
4. Mở hai client: `./run client DEV-A-F05-A-01 auto` và `./run client DEV-A-F05-B-01 auto` (Windows PowerShell: `.\run.cmd client ... auto`).
5. Cắm ESP32 và chờ màn hình báo đã kết nối; nếu không, bấm nút reset trên board.

Tab Vận hành (Operator) trên dashboard dùng `JavaFleetManager` (tự động bật các thiết bị mô phỏng khi bấm *Fleet Start* và giữ nguyên 3 thiết bị tầng 5), nên các cảnh dưới đây phát bằng dòng lệnh để giữ đúng tập 3 thiết bị tầng 5 sạch.

## Sáu cảnh

| # | Yêu cầu | Làm | Người xem thấy |
|---|---|---|---|
| 1 | Phát đến nhiều client | `./run operator publish --user admin --floor 5 --title "Diễn tập cháy" --text "Ra cầu thang bộ"` | Hai client và ESP32 cùng báo |
| 2 | Ưu tiên | Phát `--priority INFO`, sau đó `--priority CRITICAL` | ESP32 chuyển sang `CRITICAL`; đưa số đo E1 bên dưới |
| 3 | Xác nhận | Bấm xác nhận trên một máy, rồi `./run operator status <alertId> --user admin` | Đúng tên các máy còn lại chưa xác nhận |
| 4 | Gửi lại | Đóng client B, phát, đợi 45 giây, `status`, mở lại client B, `status` | `FAILED, attempts 4`, sau khi mở lại thì thành đã nhận |
| 5 | Nhật ký | `./run demo audit <alertId>`, `./run verify-audit` và `./run rmi` *(tùy chọn `./run archive` cho Bài 6)* | Chuỗi phát → nhận → xác nhận kèm người/thiết bị, xác minh chuỗi băm SHA-256 `VALID` và truy vấn TLS RMI `:9446` (JEP 290) |
| 6 | Phân quyền | `./run operator publish --user floor7 --floor 5 --title x --text y`, rồi `./run demo revoke` | `FORBIDDEN` cả hai lần; lần sau là tài khoản bị khoá khi phiên đang mở |

Kết thúc: `./run operator cancel <alertId> --user admin` cho từng cảnh báo còn hiệu lực.

## Số đo đã có

**Kiểm định tổng hợp Tier-2 (`main@07f4eb6`, 25/12/2026):**
- **Kiểm thử tự động:** **695 / 695 PASS** (`609` Java / `85 XML` + `61` Dashboard + `25` Python; baseline `docs/evidence/verify/verify-2026-12-25.log` là `663/663`, PR #23 & PR #24 bổ sung `+32` test hồi quy).
- **Quy mô Sharded Fanout 500 client (`tier2-500client-bench.json`):** `500/500 ACK`, `0` retry, publish `32,79 ms`, DB `p50=428,30 / p95=828,97 / p99=855,13 ms`.
- **Active-Standby HA (`kill -9` failover):** `1,99 s` (chuẩn) / `2,39 s` (mTLS) / `3,63 s` (ESP32-S3 phần cứng thật) / `9,998 s` (Mac→Win), `0` mất tin (`haEpoch` đơn điệu + PG `pg_try_advisory_lock`).
- **Phần cứng ESP32-S3 thật (`docs/evidence/hardware/2026-12-25-tier2-zone-beacon.md`):** **12/12 `H01–H12` PASS** + `3,63 s` HA failover (RAM `17,9%` = `58.572 B`, Flash `20,7%` = `1.358.911 B`).
- **Multicast Scoped 10% (Bài 8 E2E):** giảm `−84,8% / −85,5%` so với `full100` pull; tăng `+150,0% / +59,5%` so với `TCP_SCOPED_FANOUT`.

**Thực nghiệm lõi E1–E5 (đo ngày 2026-12-23 trên MacBook loopback; file gốc `docs/evidence/core/` và `docs/evidence/benchmark/`):**

- **Ưu tiên (E1):** 100 thiết bị, 100 `INFO` rồi 1 `CRITICAL`. Trung vị từ lúc tạo đến lúc nhận: `CRITICAL` 177 ms, `INFO` 10,9 giây. Khi `CRITICAL` xong còn 9.932/10.000 lượt `INFO` chưa đến.
- **Quy mô (E2):** 100 client p95 297–322 ms; 150 client p95 432–505 ms; ba lần mỗi mức, không mất delivery.
- **Gửi lại (E3):** không ACK thì gửi 4 lần rồi `FAILED`; thiết bị offline nối lại nhận qua `SYNC` và chuyển sang đã nhận; server bị kill giữa chừng thì khởi động lại gửi tiếp; delivery đã `FAILED` không bị gửi lại sau restart.
- **Lịch sử dài (E5):** 1.000 cảnh báo cũ và 100 còn hiệu lực, `SYNC` xong trong 0,27 giây.
- **Phân quyền (E4):** 4 vai trò × trong/ngoài phạm vi × publish/update/status/cancel, chạy trong `CoreLimitsTest.permissionMatrix`.

Đo lại: `python3 scripts/core_experiments.py` và `bash scripts/bench-load.sh 150`.

## Giới hạn cần nói rõ khi bị hỏi

- Mọi thiết bị seed mặc định dùng chung một mật khẩu lab `device-demo-secret` (OWASP Argon2id `19 MiB`) để demo gọn; khi cần cô lập danh tính thiết bị, bật cờ `--unique-device-secrets`, đăng ký qua `ADMIN_DEVICE_ENROLL` (secret riêng 1 lần) và/hoặc bật `--require-mtls`.
- Nhật ký `audit_events` chống sửa/xoá bằng 2 trigger SQLite (`003`) **và nối chuỗi băm SHA-256 (`004`)**: kể cả gỡ trigger sửa 1 byte vẫn bị phát hiện ngay qua `./run verify-audit` hoặc nút Audit Verify trên tab Quản trị (bước nâng cấp production là neo `headHash` ra kho WORM ngoài DB).
- Cổng `9444` hỗ trợ `--ws-tls` (`wss://`) + kiểm `Origin` chặt và mặc định chỉ nghe loopback; cổng `9447` (`/healthz`, `/metrics`, `/cap/{id}.xml` ký CAP 1.2 XML-DSig) mặc định chỉ nghe loopback (`--lan-status` để mở).
- Hộp thư LittleFS của ESP32 giữ tối đa 16 cảnh báo (khi đầy, cảnh báo ít khẩn nhất bị đẩy ra trước) và chưa có OTA ký số.
