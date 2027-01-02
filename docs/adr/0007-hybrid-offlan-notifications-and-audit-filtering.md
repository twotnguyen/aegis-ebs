# Thông báo ngoài LAN (Hybrid 2 lớp) & Động cơ Lọc Nhật ký Kiểm toán Thống nhất

*Bổ sung tiếp nối bộ quyết định kiến trúc [`0001`](0001-unified-tls-command-plane.md)–[`0006`](0006-sensor-local-prealarm-and-hitl-escalation.md).*

## Context

Sau buổi đánh giá ban đầu, hai yêu cầu thực tiễn quan trọng cần được giải quyết mà **tuyệt đối không phá vỡ** các bất biến cốt lõi của **AEGIS-EBS** (mặt phẳng chính EBSP/2.0 TLS `:9443` 100% offline-first trong LAN, lược đồ CSDL đúng **26 bảng** tương đương giữa SQLite WAL & PostgreSQL 18.3, chuỗi băm kiểm toán SHA-256 append-only, và tương thích ngược hoàn toàn với firmware **ESP32-S3**):

1. **Tình huống ngoài giờ / nửa đêm ngoài LAN:** Khi Ban Giám đốc, Quản trị viên hoặc nhân viên đang ở nhà (4G/Wi-Fi ngoài công ty) và không nối trực tiếp được tới IP nội bộ `:9443`, hệ thống cần vừa đánh thức trực tiếp chính **App AEGIS-EBS** (Desktop/Android), vừa có kênh ngoài băng (Telegram, Email SMTP/TLS, Webhook) đánh thức 100% kể cả khi điện thoại iOS khóa màn hình hoặc tắt App — trong khi vẫn đảm bảo mất Internet không bao giờ làm chậm hoặc chặn luồng phát LAN.
2. **Truy vết & Hậu kiểm Nhật ký Kiểm toán (`audit_events`):** Bộ lọc cũ chỉ hỗ trợ lọc theo `action`, `outcome` và từ khóa cơ bản; khi vận hành dài ngày cần lọc đa chiều theo **khoảng thời gian** (`from`/`to` UTC tận dụng chỉ mục `ix_audit_time`), **loại sự cố** (`FIRE`, `GAS_LEAK`, `EVAC_SOS`, `SECURITY`, `INFRASTRUCTURE`, `ALL_CLEAR`, `OFFSITE`, `ADMIN_SECURITY`), **mức độ** (`CRITICAL`, `EMERGENCY`, `WARNING`, `INFO`), **tầng** (`1..10`), đếm phân bố mức độ trên toàn bộ tập khớp trong CSDL (`severityCounts`), và xuất CSV an toàn chống formula injection đồng bộ trên mọi giao diện.

## Considered Options

### A. Kiến trúc Thông báo ngoài LAN
- **Phương án 1 — Mở thẳng cổng `:9443` ra Internet công cộng (Port Forwarding) hoặc phụ thuộc hoàn toàn Firebase FCM / Apple APNs:** Yêu cầu IP tĩnh/mở firewall công ty hoặc tài khoản cloud trả phí, làm mất tính tự chủ nội bộ và không đáp ứng trường hợp triển khai nhanh qua relay tự host.
- **Phương án 2 — Lưu token Telegram / mật khẩu SMTP / khóa mã hóa vào bảng mới trong CSDL:** Phá vỡ bất biến đúng **26 bảng** đồng nhất SQLite/PostgreSQL và làm lộ bí mật vào bản sao lưu/snapshot HA SQLite (`VACUUM INTO`).
- **Phương án 3 — Kiến trúc Hybrid 2 lớp bất đồng bộ + tệp cấu hình cục bộ `0600` (đã chọn):**
  - **Lớp 1 (App-to-App E2EE Remote Relay `aegis-relay/1` + tùy chọn WAN Direct Fallback):** Máy chủ mã hóa đầu-cuối mọi sự kiện bằng **AES-256-GCM** (khóa 256-bit, IV 12 byte ngẫu nhiên, auth tag 16 byte nối sau ciphertext, AAD = UTF-8 `"aegis-relay/1|<buildingId>|<topic>"`) trước khi đẩy HTTPS POST lên Relay (mặc định `https://ntfy.sh` hoặc Relay tự host) nên máy chủ trung gian không bao giờ đọc được nội dung sự cố. Khóa giải mã chỉ được cấp xuống App **bên trong phiên EBSP/2.0 TLS `:9443` đã xác thực** (`AUTH_RESULT.offsiteRelay` và `ADMIN_QUERY(OFFSITE_RELAY_BOOTSTRAP)`) theo phạm vi cấu hình `ALL` hoặc `ADMIN_OPERATOR_ONLY`.
  - **Lớp 2 (Out-of-Band dự phòng 100%):** Telegram Bot API (`HTTPS`), **Email SMTP/TLS (`SmtpTlsClient`)** tự cài đặt thuần Java `Socket`/`SSLSocket` (hỗ trợ cả implicit TLS `:465` lẫn STARTTLS `:587`, xác minh hostname `HTTPS`, `AUTH PLAIN`/`AUTH LOGIN`, MIME UTF-8 Base64, chống CRLF injection, zero Maven dependency — chuẩn tinh thần CMP180), và Generic Webhook kèm chữ ký `X-AEGIS-Signature: sha256=<hmac-sha256>`.
  - **Tách biệt mặt phẳng & An toàn bí mật:** `OffsiteNotificationService` chạy trên hàng đợi bị chặn (`256`, 2 daemon worker) sau khi giao dịch LAN đã `COMMIT`; cấu hình lưu nguyên tử tại `aegis-offsite.json` với quyền POSIX `0600` (đã loại trừ trong `.gitignore`, ghi đè được qua `AEGIS_OFFSITE_*`), không bao giờ trả bí mật gốc qua API hay ghi vào `audit_events`. Mọi URL ngoài đều bị kiểm duyệt chống SSRF (chỉ cho phép `https://`, chặn link-local `169.254.0.0/16` / `fe80::/10` / cloud metadata / loopback ở môi trường sản xuất, `HttpClient.Redirect.NEVER`, timeout `<= 5 s`).

### B. Động cơ Lọc Nhật ký Kiểm toán Thống nhất
- **Phương án 1 — Dùng toán tử JSON đặc thù (`json_extract` trên SQLite / `->>` trên PostgreSQL) hoặc lọc ở phía Client sau khi tải trang:** Gây lệch cú pháp giữa 2 hệ CSDL hoặc làm sai lệch tổng số bản ghi (`dbTotalCount`) và bộ đếm `severityCounts` khi phân trang.
- **Phương án 2 — Động cơ SQL ANSI thuần trong `ServerStore` + làm giàu `payload_json` tại `AlertService` (đã chọn):**
  - `AlertService` bổ sung sẵn `category`, `priority`, `title`, `floorNumber`, `zoneCode` vào `payload_json` của `PUBLISH`/`UPDATE`/`CANCEL`.
  - `ServerStore.AuditFilter` kết hợp `LEFT JOIN alerts` (theo khóa chính `scope` và `correlation_id` tách biệt để không bao giờ nhân dòng) cùng các biểu thức `CASE WHEN ... LIKE ...` thuần ANSI SQL (`auditSeveritySqlExpr()` và `auditIncidentTypeSqlExpr()`) chạy đồng nhất 100% trên SQLite WAL và PostgreSQL 18.3, đồng thời tận dụng trực tiếp chỉ mục `ix_audit_time` qua định dạng UTC 9 chữ số nano cố định (`Json.ts(instant)`).
  - `WebBridgeServer` cung cấp `GET /api/admin/audit` và `GET /api/admin/audit/export.csv` (tối đa 5.000 dòng, xác thực lại phiên `SYSTEM_ADMIN` qua loopback TLS trước khi xuất, trung hòa CSV formula injection bằng `PostIncidentReportBuilder.csvCell`).

## Consequences

- **Tích cực:** Giữ nguyên tuyệt đối **26 bảng CSDL**, chuỗi băm kiểm toán SHA-256 `VALID` (niêm phong đầy đủ `OFFSITE_CONFIG_UPDATED` và `OFFSITE_DISPATCH`), không thêm bất kỳ dependency Maven/pubspec nào, và bảo toàn 100% khả năng hoạt động offline-first trong LAN khi mất Internet.
- **Tích cực:** Bộ lọc Nhật ký & Xuất CSV nhất quán tuyệt đối giữa Backend, Flutter App, Web 3D Digital Twin, Web Client, và JavaFX `OperatorApp`.
- **Đánh đổi:** Trên iOS, hệ điều hành hạn chế kết nối SSE nền dài hạn khi App bị đóng; người dùng iPhone dựa vào Lớp 2 (Telegram Bot / Email SMTP/TLS) để đánh thức tức thì khi khóa máy ngoài giờ, còn Desktop (macOS/Windows) và Android nhận trực tiếp cả Lớp 1 (App-to-App E2EE) lẫn Lớp 2.
- **Đánh đổi:** Tệp `aegis-offsite.json` nằm ngoài CSDL nên khi triển khai HA nhiều nút máy chủ cần đồng bộ cấu hình ngoài LAN riêng (hoặc truyền qua biến môi trường `AEGIS_OFFSITE_*`).
