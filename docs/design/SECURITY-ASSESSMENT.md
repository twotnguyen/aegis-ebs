# ĐÁNH GIÁ AN TOÀN ĐỘC LẬP — AEGIS-EBS

> Tài liệu thẩm định bảo mật grounded mã nguồn thật (đối chiếu ban đầu Tier-1 và **cập nhật nghiệm thu Tier-2 `main@07f4eb6`** — **695/695 test tự động PASS**, peer-review độc lập `docs/reviews/tier2-hybrid-review.md` **PASS, 0 lỗi mở**). Phân biệt rõ **đã hiện thực / đã đóng ở Tier-2** (✅), **mức demo / có giới hạn phạm vi** (🟡), **khoảng trống production còn mở** (🔧). SIMULATION/TRAINING ONLY.

## 1. Phạm vi & ranh giới tin cậy
Hệ thống 4 mặt phẳng + kênh nhân bản HA: command (`OperatorApp` + `WebBridgeServer :9445` loopback → TLS `:9443`), delivery (TCP/TLS `:9443` + Sharded `FanoutEngine`), persistence/observability (SQLite WAL mặc định hoặc PostgreSQL 18.3 + HikariCP — 26 bảng `001..004` kèm audit SHA-256 hash-chain, metrics, CAP 1.2 XML-DSig, TLS RMI `:9446`, TLS AlertArchive `:9449`, WS/WSS `:9444`), Active-Standby HA (`:9448` TLS), và discovery/experiment (UDP `:9999` / multicast `239.10.10.10:9998` **không tin cậy**). Chỉ kênh TCP/TLS đã xác thực qua **Internal Root CA** (`certs/aegis-ca.p12`/`.crt`) mới kích hoạt hiển thị cảnh báo; UDP/multicast chỉ là con trỏ/hint.

## 2. Xác minh control đã hiện thực (đối chiếu Tier-1 → Tier-2)
| Control | Hiện thực | Bằng chứng |
|---|---|---|
| TLS Internal Root CA & mTLS | ✅ *(nâng cấp Tier-2)* | `scripts/gen-server-cert.sh` tạo **Internal Root CA** (`aegis-ca.p12`/`.crt`) ký riêng node (`CN=AEGIS-BLD-A`, `EKU=serverAuth,clientAuth`) & client (`EKU=clientAuth`); `TlsSupport.createVerifiedSocket` & `LoopbackEbspClient` bật `HTTPS` SAN + bắt buộc khớp `SERVER_HELLO` `nonce`/`serverId` trên Java & ESP32-S3; tùy chọn `--require-mtls`; **không trust-all** |
| Auth gate & Rate limit | ✅ | `MessageRouter` chỉ chấp nhận `HELLO`/`AUTH_*` trước auth (`NOT_AUTHENTICATED`); `AuthRateLimiter` chống brute-force trên cả `:9443` lẫn HA `:9448` (`RATE_LIMITED`) |
| RBAC scope deny-by-default | ✅ | `RbacService.grantsFor` đọc `role_grants` từ DB mỗi lệnh; `ScopedRBAC.canPublish`: `SYSTEM_ADMIN` mọi nơi, `SECURITY_OPERATOR` building grant, `FLOOR_MANAGER` chỉ floor grant, `EMPLOYEE`/`DEVICE` không publish; khóa user/device ngắt socket TLS trong `3,5 ms` |
| Argon2id password | ✅ *(đã đóng Tier-2)* | *Phát hiện Tier-1:* từng để demo 16 MiB. **Tier-2 đã nâng mặc định lên OWASP Argon2id 19 MiB (`19.456 KiB`, `t=2`, `p=1`)** (`ServerConfig.java`) + tùy chọn `--unique-device-secrets` (`chmod 0600`) |
| Frame giới hạn & Outbound cap | ✅ *(củng cố PR #23)* | `FrameCodecImpl` chặn length `> 65536` TRƯỚC cấp phát, `StreamReadConstraints(maxNestingDepth=32)`, UTF-8 strict, JSON single object, `version==2`; `MessageRouter` áp ngân sách UTF-8 payload mảng `<= 50 KiB` (`ADMIN_QUERY`/`TEMPLATE_LIST`/`STATUS_SNAPSHOT`) tránh rơi phiên TLS (`AdminFrameBudgetTest`) |
| Bounded writer queue | ✅ | `BoundedWriterQueue` 256/session, priority eviction (`metrics.incSlowClientDrops()`), slow-client disconnect + audit `SLOW_CLIENT_DISCONNECT` |
| Pre-auth TTL & Absolute Session TTL | ✅ *(đã đóng Tier-2)* | *Phát hiện Tier-1:* thiếu absolute TTL. **Tier-2 đã đóng:** `TlsGateway` giữ pre-auth TTL 10 s (`PRE_AUTH_EXPIRED`), `maxConnections=512`; **Operator TLS session có absolute TTL 8 giờ** (`--operator-ttl-ms`, ghi audit `SESSION_TTL_EXPIRED`); `WebBridgeServer` dùng RAM-only Operator/Admin Bearer (TTL 30 phút, `POST /api/operator/logout`, `POST /api/admin/logout`) |
| requestId idempotency | ✅ | `alert_operations.request_id UNIQUE` + `payload_hash` canonical; duplicate `requestId` cùng payload → trả alert gốc (`DUPLICATE`), khác payload → `CONFLICT` |
| ACK cross-device guard | ✅ | `MessageRouter.ack` kiểm `deviceId`/`alertId`/`revision` khớp `deliveryId`; `DeliveryRepo.recordAck` ràng buộc ownership (M1 fix) + rank guard chỉ tiến |
| Sanitize error | ✅ | `INTERNAL` trả thông điệp chung, chi tiết chỉ `LOG.warn` (NFR-017, S-04 fix); `WebBridgeServer.scrub` che secret trong phản hồi lỗi |
| ACK_USER thuộc thiết bị đã xác thực | ✅ | `MessageRouter.ack` so `payload.deviceId` với `session.deviceId()` (khác → `FORBIDDEN`), ghi ACK bằng `deviceId` phiên; `userId` trong payload bị bỏ qua (S-06, khớp `PROTOCOL.md` & `SECURITY.md`) |
| Read-plane RBAC & WS/WSS Origin | ✅ / 🟡 *(cải thiện Tier-2)* | `STATUS_SUBSCRIBE` chặn `EMPLOYEE`/`DEVICE` và lọc theo grant; WS `:9444` mặc định loopback (`--lan-status` mới mở LAN), kiểm `Origin` RFC 6455 chặt (`403` nguồn lạ/rỗng), hỗ trợ **`--ws-tls` (`wss://`)**, cap 64 subscriber + writer async cô lập (`WsConnection`) |
| Audit append-only & Hash-Chain | ✅ *(đã đóng Tier-2)* | *Phát hiện Tier-1:* hash-chain chưa làm. **Tier-2 đã đóng:** `003_audit_append_only.sql` triggers + `004_audit_hash_chain.sql` **SHA-256 hash-chain** (`seq_no` `UNIQUE`, `prev_hash`, `entry_hash`), kiểm định qua `./run verify-audit` & `GET /api/admin/audit/verify` |
| CAP 1.2 XML-DSig | ✅ *(mới ở Tier-2)* | `/cap/{id}.xml` ký **W3C Enveloped XML-DSig (`RSA-SHA256`, `[Transform.ENVELOPED]`)**, tắt XXE/DTD, hợp lệ `CAP-v1.2.xsd` |
| TLS RMI & TLS AlertArchive (JEP 290) | ✅ *(mới ở Tier-2)* | RMI `rmi+tls://127.0.0.1:9446/EbsStats` (JEP 290 cả 3 phía server/registry/client + `--rmi-token` + mTLS); `AlertArchive` TLS `:9449` (`Semaphore(16)` virtual threads + JEP 290; dưới `--require-mtls` ép loopback + `setNeedClientAuth(true)`) |
| Active-Standby HA chống split-brain | ✅ *(mới ở Tier-2)* | HA TLS `:9448` (`AuthRateLimiter`, cap 8 kết nối, `VACUUM INTO` + SHA-256) + **`haEpoch` đơn điệu bền vững (`1→2→3`)** từ chối node cũ + **PostgreSQL `pg_try_advisory_lock`** leader fencing |
| Scoped Ed25519 Multicast | ✅ *(mới ở Tier-2)* | `ALERT_HINT` ký Ed25519 bao phủ `floorNumber`/`zoneCode` + cửa sổ 30 s; client Java & ESP32-S3 bỏ hint giả/ngoài phạm vi trước khi `SYNC_REQUEST` |
| Timestamp fixed-width | ✅ | `Json.ts` + `Sql.TS` `appendInstant(9)` → so sánh expiry/ordering đúng (S-08) |
| Atomic lifecycle & Recovery budget | ✅ | `ServerStore.applyUpdate/applyCancel/createIncidentAtomic/transitionIncidentAtomic` một transaction nguyên tử (S-09); `DeliveryRepo.recordAttemptAndMarkSent` nguyên tử; `FAILED` settled không vượt `maxAttempts` (S-10) |

## 3. Threat model (STRIDE)
| ID | Mối đe | STRIDE | Control | Test | Trạng thái |
|---|---|---|---|---|---|
| T1 | Rogue LAN spoof discovery / hint | Spoofing | UDP nonce echo + Internal Root CA + `HTTPS` SAN + `CN==serverId` + `SERVER_HELLO` `nonce`/`serverId` (Java & ESP32-S3) + Ed25519 scoped hint | T-24, T-25, C13, C14 | ✅ chặn |
| T2 | Stolen device credential | Spoofing | OWASP Argon2id 19 MiB ✅, revoke `enabled=0` + `closeDevice` ✅, tùy chọn `--unique-device-secrets` (`0600`) & `--require-mtls` ✅ *(quickstart mặc định vẫn dùng lab secret chung)* | T-06, `Tier2SecurityAndFeaturesTest` | ✅ / 🟡 |
| T3 | Session replay | Replay | `sessionId` UUIDv4 + TLS 1.3 + pre-auth TTL 10 s + **Operator absolute TTL 8 h (`SESSION_TTL_EXPIRED`)** + RAM-only Bearer logout | C09, `Tier2SecurityAndFeaturesTest` | ✅ |
| T4 | Role escalation | Elevation | RBAC server-side mỗi lệnh, scope đọc từ DB (`role_grants`) | T-07, C08 | ✅ |
| T5 | Out-of-scope broadcast | Elevation | `TargetResolver` snapshot bất biến + `ScopedRBAC` | T-08 | ✅ |
| T6 | Malformed / oversize frame | DoS/Tamper | Frame cap 64 KiB trước cấp phát + `maxNestingDepth=32` + UTF-8/JSON strict + `ADMIN_QUERY` budget 50 KiB | T-01..04, C10, `AdminFrameBudgetTest` | ✅ |
| T7 | Slow-client exhaustion | DoS | Bounded queue 256 + eviction (`aegis_slow_client_drops_total`) + disconnect | T-23, C16 | ✅ |
| T8 | Log exposure | Info disclosure | Sanitized error + `WebBridgeServer.scrub` ✅; masking filter Logback tập trung 🔧 | T-28 | 🟡 |
| T9 | Privileged misuse | Elevation / Repudiation | Audit append-only (`003`) + **SHA-256 hash-chain (`004` + `./run verify-audit`)** ✅; neo `headHash` ngoài DB & dual-approval 🔧 | C08, `AuditHashChainTest` | ✅ / 🟡 |
| T10 | DB exposure | Info disclosure | Argon2id 19 MiB + PII minimization + quyền file `0600` (`--unique-device-secrets`) ✅; mã hóa disk / pepper ngoài DB 🔧 | — | 🟡 / 🔧 |

## 4. RBAC matrix (role × thao tác × scope)
| Role | publish | cancel | read status | manage users/devices/audit | scope |
|---|---|---|---|---|---|
| SYSTEM_ADMIN | ✅ | ✅ | ✅ | ✅ | global |
| SECURITY_OPERATOR | ✅ | ✅ | ✅ | ❌ | building grant |
| FLOOR_MANAGER | ✅ | ✅ | ✅ (floor grant) | ❌ | floor grant |
| EMPLOYEE | ❌ | ❌ | ❌ (subscribe denied) | ❌ | device |
| DEVICE | ❌ | ❌ | ❌ | ❌ | self ACK / `DEVICE_SOS` |

## 5. Tổng kết phát hiện: Hạng mục đã đóng (Tier-2) vs Rủi ro tồn dư (Open Scope)

### 5.1 Phát hiện đánh giá ban đầu ĐÃ ĐÓNG ở Tier-2 (✅)
- ✅ **Argon2id 16 MiB → OWASP 19 MiB (`19.456 KiB, t=2, p=1`)** mặc định trong `ServerConfig` (kèm `--unique-device-secrets` tạo file `0600`).
- ✅ **WS không TLS → đã có `--ws-tls` (`wss://:9444`)**, mặc định chỉ nghe loopback (`--lan-status` opt-in) và kiểm `Origin` RFC 6455 chặt (`403` nguồn lạ/rỗng).
- ✅ **Thiếu absolute session TTL → đã có Operator absolute TTL 8 giờ** (`SESSION_TTL_EXPIRED`) trên TLS và **RAM-only Operator/Admin Bearer token** (30 phút + `/api/operator/logout`, `/api/admin/logout`) trên Java `WebBridgeServer :9445` (đã loại bỏ cầu nối Python).
- ✅ **Audit hash-chain (stretch) → đã hiện thực đầy đủ `004_audit_hash_chain.sql` (SHA-256)** đồng nhất SQLite & PostgreSQL 18.3, kiểm định bằng `./run verify-audit` và `/api/admin/audit/verify`.
- ✅ **Chứng chỉ tự ký đơn lẻ → đã nâng lên Internal Root CA (`aegis-ca`)** + `HTTPS` SAN + `--require-mtls` + bắt buộc khớp `SERVER_HELLO` `nonce`/`serverId` trên Java & ESP32-S3.
- ✅ **Plain RMI / Archive & Unsigned CAP → đã mã hóa TLS RMI (`:9446`) & TLS `AlertArchive` (`:9449`) kèm JEP 290** và ký **CAP 1.2 W3C Enveloped XML-DSig (`RSA-SHA256`)**.

### 5.2 Rủi ro tồn dư trung thực (Open Scope cho Production — 🟡 / 🔧)
- 🟡 **Internal Root CA tự quản lý** (không phải CA công cộng, không OCSP/CRL phân tán) — production dùng CA tổ chức + cơ chế xoay vòng/thu hồi tự động.
- 🟡 **Demo credentials công khai ở chế độ quickstart mặc định** (`admin-demo-secret`, `device-demo-secret`) — production bật `--unique-device-secrets` + `--require-mtls` + KMS/HSM và đổi toàn bộ mật khẩu mặc định.
- 🟡 **WS feed ở chế độ mặc định không `--ws-tls`** là read plane loopback/trusted-LAN không yêu cầu Bearer token (giới hạn 64 subscriber).
- 🔧 **Quota frame/giây trên dây (wire-level rate limit)** và **masking filter Logback tập trung** chưa cài đặt (hiện dựa vào call-site discipline + `WebBridgeServer.scrub` + `AuthRateLimiter` cho auth).
- 🔧 **Neo `auditHeadHash` ra kho bất biến ngoài hệ thống (WORM/S3)**, **dual-approval**, **pepper ngoài DB** và **xoay khóa Ed25519 tự động** là phạm vi mở rộng production.
- 🟡 **Cửa sổ RPO ngắn trên SQLite HA** giữa hai lần snapshot `VACUUM INTO` (dùng chế độ Hybrid `--db-type postgres` để triệt tiêu).

## 6. OWASP checklist (tóm tắt)
- **Authorization**: deny-by-default ✅; kiểm mỗi lệnh ✅; scope từ server ✅; không tin client role ✅; audit denied ✅.
- **Session Management**: entropy UUIDv4 ≥ 122 bit ✅; TLS 1.3 + Internal Root CA ✅; pre-auth TTL 10 s ✅; **Operator absolute TTL 8 h ✅**; RAM-only Bearer + logout/revoke (`3,5 ms`) ✅; renew `sessionId` tại chỗ khi đổi quyền 🔧.
- **Password Storage**: **OWASP Argon2id 19 MiB mặc định ✅**; salt riêng ✅; wipe `char[]` ✅; không log secret ✅; `--unique-device-secrets` (`0600`) ✅; pepper ngoài DB 🔧.

## 7. Kết luận
Sau vòng nâng cấp **Tier-2 (`2A + Hybrid`, `main@07f4eb6`)**, toàn bộ các lỗ hổng trọng yếu ghi nhận ở bản đánh giá nền tảng (Argon2id dưới ngưỡng OWASP, thiếu absolute session TTL, thiếu audit hash-chain, chứng chỉ tự ký đơn lẻ, WS không TLS, plain RMI/Archive, CAP chưa ký) đều đã được **đóng sạch và kiểm chứng bằng `695/695` test tự động PASS** cùng `12/12` bài đo phần cứng ESP32-S3 + peer-review độc lập `tier2-hybrid-review.md` (**PASS, 0 lỗi mở**). Các mục tồn dư còn lại đều là khoảng cách vận hành tiêu chuẩn từ đồ án lab sang hệ thống doanh nghiệp (CA công cộng/OCSP, KMS/HSM, WORM anchor ngoài DB, wire-level frame quota, masking filter tập trung) — được ghi nhận trung thực, không tuyên bố an toàn tuyệt đối.
