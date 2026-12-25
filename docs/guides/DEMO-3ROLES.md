# MÔ HÌNH DEMO 3 VAI TRÒ — AEGIS-EBS

> 🌐 [English version](../en/DEMO-3ROLES.md) · [Hướng dẫn song ngữ](../design/I18N.md)

> SIMULATION/TRAINING ONLY. Đây là nguyên mẫu học thuật, không thay thế hệ thống báo cháy hay phát thanh sơ tán đã được chứng nhận. Mọi lệnh chạy từ gốc repo `aegis-ebs/`.

## 1. Tổng quan

Demo được chiếu đồng thời trên ba màn hình, mỗi màn hình một vai trò, để phân biệt rõ ai quan sát, ai nhận cảnh báo, ai điều hành. Ba vai trò dùng chung một cụm `AegisServer` Tier-2 (`9443` TLS/mTLS EBSP/2.0, `9444` WS/`--ws-tls` `wss://` kiểm `Origin` chặt, `9445` **Java `WebBridgeServer` tích hợp sẵn** — RAM-only Bearer, 8h Operator TTL, **không dùng cầu nối Python runtime**, cùng các cổng `9446` TLS RMI, `9447` HTTP CAP 1.2 XML-DSig/Metrics, `9448` HA TLS, `9449` TLS `AlertArchive`, `9999` UDP Discovery, `239.10.10.10:9998` Scoped Ed25519 Multicast và Vite 3D Dashboard `:5173`); khởi động 1 lệnh bằng `./run` (Windows PowerShell: **`.\run.cmd`** — bắt buộc có `.\`, không gõ trần `run.cmd`; CMD: `run.cmd`; `./run` gọi `bash scripts/demo-web.sh`) hoặc các lệnh thủ công trong [`docs/guides/USER-GUIDE.md`](USER-GUIDE.md).

Số liệu kiểm định hiện hành (`main@07f4eb6`, Tier-2 2A+Hybrid): **695/695 test tự động PASS** (`609 Java trên 85 XML + 61 Dashboard + 25 Python`; baseline `docs/evidence/verify/verify-2026-12-25.log` là `663/663` + `32` test hồi quy PR #23–#24), chịu tải `500/500 ACK` (`0` retry, publish `32,79 ms`, DB `p50=428,30/p95=828,97/p99=855,13 ms`), Active-Standby HA `kill -9` failover `1,99 s` (chuẩn) / `2,39 s` (mTLS) / `3,63 s` (ESP32-S3 thật) / `9,998 s` (Mac→Win) không mất tin, **12/12 bài thử phần cứng ESP32-S3 (`H01–H12`) PASS** (`docs/evidence/hardware/2026-12-25-tier2-zone-beacon.md`), SOS bền vững 30p qua server restart, Scoped Multicast 10% (`−84,8% / −85,5%` vs `full100` pull; `+150,0% / +59,5%` vs `TCP_SCOPED_FANOUT`), thực nghiệm lõi E1–E5, và Digital Twin 3D **7 tab** (Eco GPU Mode, Night Sky Dome, tooltip 40 phòng, click phòng chọn đích, 1 Legend có `INFO #38bdf8`, 100% VI/EN, `0` console error / `0` Three.js warning). Không đưa số liệu chưa đo vào luồng demo.

## 2. Ba vai trò

| Vai trò | Màn hình | Trách nhiệm trong demo | Không làm |
|---|---|---|---|
| **3D twin** | Dashboard Three.js, `http://localhost:5173`, **7 tab** (`Twin · Sự cố · Chaos · Báo cáo · Phễu · Vận hành · Quản trị`), tab **Twin** | Màn hình nhìn (Eco GPU Mode, Night Sky Dome): zone đổi màu theo severity, timeline/replay, chaos panel (UI Mock), reports, delivery funnel; click tầng để fly-to/cutaway/explode. | Không phát, duyệt hay hủy lệnh trực tiếp từ khung 3D. |
| **Zone client** | JavaFX desktop (`./run client DEV-A-F05-B-01 auto` / PowerShell `.\run.cmd client DEV-A-F05-B-01 auto`), ví dụ `DEV-A-F05-B-01` (*Văn phòng Kinh doanh*) | Nhận `ALERT_PUSH` đúng zone đích; lưu durable inbox (SQLite WAL) rồi gửi `ACK_RECEIVED`; popup tái sử dụng đa chu kỳ (`PopupActionController`) + âm thanh `javax.sound.sampled` không khóa AWT + hiển thị đầy đủ `sosId` UUID trên hàng riêng + tự nối lại khi HA failover; người bấm **Xác nhận an toàn (`ACK_USER`)** gửi `ACK_USER`. | Không nhận alert của zone khác; không tự suy `ACK_USER` từ `ACK_RECEIVED`; không publish. |
| **Admin console** | Tab **Quản trị (Admin)** trên dashboard (`WebBridgeServer` Java `:9445`, RAM-only Bearer) và/hoặc Tab 3 trên JavaFX `OperatorApp` (`./run operator-ui auto`) | Giám sát fleet/trạng thái; tìm kiếm & lọc tầng trong 480 thiết bị (`#admin-device-search`/`#admin-device-floor`, nút `Lọc thiết bị` + gợi ý cắt ngưỡng `150 / N` trên `OperatorApp`); duyệt hoặc thu hồi grant `PUBLISH` (`ADMIN_GRANT_APPROVE`/`ADMIN_GRANT_REVOKE`), cấp phát thiết bị 1-lần Argon2id `19 MiB`, đăng xuất tức thì (`#admin-logout`), đọc `audit_events` và kiểm định chuỗi băm SHA-256 (**Audit Verify**). | Không sửa bản tin đang phân phối; scope luôn lấy từ DB, không tin payload client. |

Ghi chú: grant `PUBLISH` và log audit dùng đúng hai bảng có sẵn `role_grants` và `audit_events` trong schema **26 bảng** (`db/001..004` SQLite WAL == `db/pg/001..004` PostgreSQL 18.3, xem `docs/design/ERD.md`). Duyệt/thu hồi grant là lệnh EBSP do server thực thi; Java `WebBridgeServer` (`:9445`) chỉ chuyển tiếp qua phiên loopback TLS tới `:9443`, không ghi thẳng SQLite. Mọi mutation Admin bắt buộc có `operator` là `SYSTEM_ADMIN` đang bật; `actor_id` trong audit là ID người thật, không phải chuỗi do client tự khai. Bridge mặc định chỉ bind loopback; nếu mở rộng ra Tailscale phải giới hạn bằng ACL và dùng xác thực đầy đủ.

## 3. Luồng demo 5 bước

**Bước 1 — Admin duyệt grant PUBLISH.** Đăng nhập `admin/admin-demo-secret` (SYSTEM_ADMIN), mở tab **Admin**. Duyệt hoặc thu hồi grant `PUBLISH` cho `secops` (building) và/hoặc `floor7` (floor 7). Scope được suy từ DB. Nếu chưa có grant hợp lệ, lệnh publish của operator trả `DENIED` / `INVALID_SCOPE` và vẫn ghi audit.

**Bước 2 — Operator publish F05-B.** Operator gửi `ALERT_CREATE` rồi `ALERT_PUBLISH` với `requestId` idempotent; target snapshot là zone `F05-B` (tầng 5, zone B), bất biến sau khi activate. Server kiểm RBAC từ `role_grants`, rồi fanout `ALERT_PUSH` tới các device trong zone theo priority (CRITICAL trước).

**Bước 3 — JavaFX client `DEV-A-F05-B-01` (`Văn phòng Kinh doanh`) popup + Acknowledge.** Thiết bị đích nhận push, ghi inbox bền vững **trước** khi gửi `ACK_RECEIVED`; cửa sổ hiện banner SIMULATION, popup + beep. Người bấm **Xác nhận an toàn (`ACK_USER`)** → server ghi nhận xác nhận mức thiết bị với thời điểm riêng (trường `userId` trong payload bị bỏ qua do thiết bị mẫu dùng chung secret; xem `PROTOCOL.md`). Thiết bị ngoài zone `F05-B` không nhận alert này; retry (3s/6s/12s, tối đa 3) chỉ nhắm đúng delivery chưa ACK.

**Bước 4 — 3D twin đổi màu.** Dashboard nhận `status/1` qua WS `9444`; zone `F05-B` trên twin (10 tầng × 4 zone, footprints 72×50 m) đổi màu theo severity; delivery funnel tiến `SENT → RECEIVED` từ `ACK_RECEIVED` (máy đã lưu bền). Xác nhận của con người là trường riêng `userAcknowledged` từ `ACK_USER` — stage `RECEIVED` của funnel **không** chứng minh có người bấm nút. Twin chỉ quan sát: màu trên màn hình là hệ quả của ACK thật từ client, không phải lệnh phát từ twin.

**Bước 5 — Admin đọc audit & kiểm định chuỗi băm SHA-256.** Trở lại tab **Quản trị (Admin)**, đọc bảng `audit_events` qua Java `WebBridgeServer` (`:9445`): các dòng có action `PUBLISH`, `PUBLISH_DUPLICATE`, `DENIED`, `AUTH_OPERATOR_SUCCESS` / `AUTH_OPERATOR_REJECTED` (cùng dòng duyệt/thu hồi grant và các sự kiện Tier-2 `HA_PROMOTED`, `RECOVERY`, `SESSION_TTL_EXPIRED`) đều append-only và nối **chuỗi băm SHA-256 (`004`)**. Bấm nút **Verify Audit Chain** (`GET /api/admin/audit/verify`) hoặc chạy `./run verify-audit` để chứng minh tính toàn vẹn, rồi bấm `#admin-logout` để đăng xuất sạch phiên quản trị. Replay incident chỉ đọc, không phát lại alert.

## 4. Tailscale: dùng được và không dùng được

- **Dùng được:** Tailscale là overlay L3 với địa chỉ `100.x`. Mọi kênh TCP/TLS/HTTP/WS đi qua overlay bình thường: TLS/mTLS `9443`, status WS/`wss://` `9444`, Java bridge `9445` (loopback mặc định), HA TLS `9448`, Vite `5173`. Từ máy khác trong tailnet có thể mở `http://100.x.y.z:5173` hoặc cho client JavaFX kết nối tới `100.x.y.z:9443` (dùng đúng `certs/aegis-truststore.p12` của **Internal Root CA**, và nhớ sinh cert server kèm `--extra-san ip:100.x.y.z` vì client kiểm chặt `HTTPS` SAN).
- **Không dùng được:** multicast Bài 8 (`239.10.10.10:9998`, TTL=1). TTL=1 giữ gói trong một đoạn LAN; overlay L3 của Tailscale không chuyển tiếp multicast giữa các máy. Không chạy lab multicast qua tailnet.
- **Cách thay thế:** dùng LAN vật lý (từ 2 máy) cho demo multicast thật; trên một host, dùng fallback unicast (`UnicastHintPublisher` / `UnicastHintSubscriber`) — network-lab tự fallback khi multicast không khả dụng (xem `docs/guides/USER-GUIDE.md` mục 9 và `docs/design/ARCHITECTURE.md`).

## 5. Liên kết

- Bản tiếng Anh: [`docs/en/DEMO-3ROLES.md`](../en/DEMO-3ROLES.md)
- Hướng dẫn vận hành: [`docs/guides/USER-GUIDE.md`](USER-GUIDE.md) · Kịch bản 12 phút: [`docs/guides/DEMO-RUNBOOK.md`](DEMO-RUNBOOK.md)
