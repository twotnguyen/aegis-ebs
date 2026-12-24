# MÔ HÌNH DEMO 3 VAI TRÒ — AEGIS-EBS

> 🌐 [English version](../en/DEMO-3ROLES.md) · [Hướng dẫn song ngữ](../design/I18N.md)

> SIMULATION/TRAINING ONLY. Đây là nguyên mẫu học thuật, không thay thế hệ thống báo cháy hay phát thanh sơ tán đã được chứng nhận. Mọi lệnh chạy từ gốc repo `aegis-ebs/`.

## 1. Tổng quan

Demo được chiếu đồng thời trên ba màn hình, mỗi màn hình một vai trò, để phân biệt rõ ai quan sát, ai nhận cảnh báo, ai điều hành. Ba vai trò dùng chung một server TLS (`9443`), một status feed (`ws://localhost:9444`) và một HTTP bridge (`http://localhost:9445`); khởi động bằng `bash scripts/demo-web.sh` hoặc các lệnh thủ công trong `docs/guides/USER-GUIDE.md`.

Số liệu kiểm định mới nhất (24/12/2026, `docs/evidence/verify/verify-2026-12-24.log`): **579/579 test tự động** (`511 Java trên 76 XML + 43 Dashboard + 25 Python`), SOS bền vững 30p qua server restart, benchmark multicast `en0` thật (`docs/evidence/benchmark/fanout-report.json`), benchmark 100–150 client, thực nghiệm lõi E1–E5, chaos C01–C05, digital twin 3D (nhấp nháy theo activeAlert, tooltip 40 phòng, click phòng chọn đích, 1 Legend có `INFO #38bdf8`, 100% VI/EN). Không đưa số liệu chưa đo vào luồng demo.

## 2. Ba vai trò

| Vai trò | Màn hình | Trách nhiệm trong demo | Không làm |
|---|---|---|---|
| **3D twin** | Dashboard Three.js, `http://localhost:5173`, tab **Twin** | Màn hình nhìn: zone đổi màu theo severity, timeline/replay, chaos panel, reports, delivery funnel; click tầng để fly-to/cutaway/explode. | Không phát, duyệt hay hủy lệnh. |
| **Zone client** | JavaFX desktop, ví dụ thiết bị `DEV-A-F05-B-01` (*Văn phòng Kinh doanh*) | Nhận `ALERT_PUSH` đúng zone đích; lưu durable inbox (SQLite WAL) rồi gửi `ACK_RECEIVED`; popup + beep; người bấm **Xác nhận an toàn (`ACK_USER`)** gửi `ACK_USER` (gắn với danh tính thiết bị đã xác thực, `userId` trong payload được server bỏ qua). | Không nhận alert của zone khác; không tự suy `ACK_USER` từ `ACK_RECEIVED`; không publish. |
| **Admin console** | Tab **Admin** trên dashboard (HTTP bridge mở rộng `http://localhost:9445`) | Giám sát fleet/trạng thái; duyệt hoặc thu hồi grant `PUBLISH` bằng lệnh server `ADMIN_GRANT_APPROVE`/`ADMIN_GRANT_REVOKE` (chỉ `SYSTEM_ADMIN`; grant + audit trong một transaction); đọc log `audit_events` (actor, action, scope, outcome, correlationId) qua bridge mở rộng. | Không sửa bản tin đang phân phối; scope luôn lấy từ DB, không tin payload client. |

Ghi chú: grant `PUBLISH` và log audit dùng đúng hai bảng có sẵn `role_grants` và `audit_events` (xem `docs/design/ERD.md`). Duyệt/thu hồi grant là lệnh EBSP do server thực thi; bridge chỉ chuyển tiếp qua phiên TLS của admin, không ghi thẳng SQLite. Không có bảng hay cột mới. Mọi mutation Admin bắt buộc có `operator` là `SYSTEM_ADMIN` đang bật; `actor_id` trong audit là ID người thật, không phải chuỗi do client tự khai. Bridge mặc định chỉ bind loopback; nếu mở rộng ra Tailscale phải giới hạn bằng ACL và chuyển sang API có xác thực đầy đủ trước khi dùng ngoài lab.

## 3. Luồng demo 5 bước

**Bước 1 — Admin duyệt grant PUBLISH.** Đăng nhập `admin/admin-demo-secret` (SYSTEM_ADMIN), mở tab **Admin**. Duyệt hoặc thu hồi grant `PUBLISH` cho `secops` (building) và/hoặc `floor7` (floor 7). Scope được suy từ DB. Nếu chưa có grant hợp lệ, lệnh publish của operator trả `DENIED` / `INVALID_SCOPE` và vẫn ghi audit.

**Bước 2 — Operator publish F05-B.** Operator gửi `ALERT_CREATE` rồi `ALERT_PUBLISH` với `requestId` idempotent; target snapshot là zone `F05-B` (tầng 5, zone B), bất biến sau khi activate. Server kiểm RBAC từ `role_grants`, rồi fanout `ALERT_PUSH` tới các device trong zone theo priority (CRITICAL trước).

**Bước 3 — JavaFX client `DEV-A-F05-B-01` (`Văn phòng Kinh doanh`) popup + Acknowledge.** Thiết bị đích nhận push, ghi inbox bền vững **trước** khi gửi `ACK_RECEIVED`; cửa sổ hiện banner SIMULATION, popup + beep. Người bấm **Xác nhận an toàn (`ACK_USER`)** → server ghi nhận xác nhận mức thiết bị với thời điểm riêng (trường `userId` trong payload bị bỏ qua do thiết bị mẫu dùng chung secret; xem `PROTOCOL.md`). Thiết bị ngoài zone `F05-B` không nhận alert này; retry (3s/6s/12s, tối đa 3) chỉ nhắm đúng delivery chưa ACK.

**Bước 4 — 3D twin đổi màu.** Dashboard nhận `status/1` qua WS `9444`; zone `F05-B` trên twin (10 tầng × 4 zone, footprints 72×50 m) đổi màu theo severity; delivery funnel tiến `SENT → RECEIVED` từ `ACK_RECEIVED` (máy đã lưu bền). Xác nhận của con người là trường riêng `userAcknowledged` từ `ACK_USER` — stage `RECEIVED` của funnel **không** chứng minh có người bấm nút. Twin chỉ quan sát: màu trên màn hình là hệ quả của ACK thật từ client, không phải lệnh phát từ twin.

**Bước 5 — Admin đọc audit.** Trở lại tab **Admin**, đọc bảng `audit_events` qua bridge mở rộng: các dòng có action `PUBLISH`, `PUBLISH_DUPLICATE`, `DENIED`, `AUTH_OPERATOR_SUCCESS` / `AUTH_OPERATOR_REJECTED` (cùng dòng ghi thao tác duyệt grant do bridge tạo ra) đều append-only, kèm actor/scope/outcome/correlationId. Replay incident chỉ đọc, không phát lại alert.

## 4. Tailscale: dùng được và không dùng được

- **Dùng được:** Tailscale là overlay L3 với địa chỉ `100.x`. Mọi kênh TCP/TLS/HTTP/WS đi qua overlay bình thường: TLS `9443`, status WS `9444`, bridge `9445`, Vite `5173`. Từ máy khác trong tailnet có thể mở `http://100.x.y.z:5173` hoặc cho client JavaFX kết nối tới `100.x.y.z:9443` (vẫn dùng đúng truststore của cert self-signed).
- **Không dùng được:** multicast Bài 8 (`239.10.10.10:9998`, TTL=1). TTL=1 giữ gói trong một đoạn LAN; overlay L3 của Tailscale không chuyển tiếp multicast giữa các máy. Không chạy lab multicast qua tailnet.
- **Cách thay thế:** dùng LAN vật lý (từ 2 máy) cho demo multicast thật; trên một host, dùng fallback unicast (`UnicastHintPublisher` / `UnicastHintSubscriber`) — network-lab tự fallback khi multicast không khả dụng (xem `docs/guides/USER-GUIDE.md` mục 9 và `docs/design/ARCHITECTURE.md`).

## 5. Liên kết

- Bản tiếng Anh: [`docs/en/DEMO-3ROLES.md`](../en/DEMO-3ROLES.md)
- Hướng dẫn vận hành: [`docs/guides/USER-GUIDE.md`](USER-GUIDE.md) · Kịch bản 12 phút: [`docs/guides/DEMO-RUNBOOK.md`](DEMO-RUNBOOK.md)
