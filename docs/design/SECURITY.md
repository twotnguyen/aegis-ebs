# AEGIS-EBS — Mô hình bảo mật & quyền riêng tư (SECURITY)

**Học phần:** CMP180 — Lập trình mạng máy tính · **Đồ án:** AEGIS Emergency Broadcast System (Showcase Edition)
**Loại tài liệu:** Thiết kế bảo mật + ánh xạ hiện thực + checklist OWASP.
**Nguồn:** Blueprint `docs/plan/AEGIS_MASTER_BLUEPRINT.md` §9 (Security & privacy), §7 (EBSP/2.0), §3 (NFR); `docs/design/PROTOCOL.md` (EBSP/2.0 wire contract); OWASP Cheat Sheet Series (Authorization, Session Management, Password Storage).

> ⚠️ **SIMULATION / TRAINING.** Tài liệu này mô tả thiết kế bảo mật cho một hệ thống **mô phỏng học thuật**, không phải hệ thống báo cháy/sơ tán được chứng nhận, không thay thế thiết bị an toàn sinh mạng. Mọi số liệu kiểm thử phải là **bằng chứng thật** (runId, commit SHA, cấu hình máy, timestamp) theo NFR-018; tài liệu này **không** điền số liệu đo đạc giả định.

---

## 0. Quy ước trạng thái hiện thực

Để bảo đảm tính trung thực học thuật, mỗi biện pháp được gắn nhãn trạng thái tại thời điểm soạn tài liệu:

| Nhãn | Ý nghĩa |
|---|---|
| ✅ **Đã hiện thực** | Có mã nguồn trong reactor và kiểm thử đơn vị/tích hợp tương ứng. |
| 🟡 **Một phần / demo** | Đã có mã nhưng tham số hoặc phạm vi còn ở mức demo, cần hiệu chỉnh khi triển khai thật. |
| 🔧 **Cần hardening** | Đã có mã ở mức demo nhưng cần cấu hình/kiểm thử thêm cho production (quota frame/giây, TTL tuyệt đối, masking log tập trung, dual approval…). Không còn mang nghĩa "chưa có gateway". |

**Ghi chú hiện trạng (cập nhật 25/12/2026 — `main@07f4eb6`, Tier-2 2A + Hybrid):** Toàn hệ thống đạt **695/695 test tự động PASS** (0 fail/err/skip: **609 Java** — `aegis-protocol` 57 · `aegis-core` 76 · `aegis-persistence` 81 [gồm 5/5 PostgreSQL 18.3 bản địa] · `aegis-network-lab` 67 · `aegis-server` 199 [gồm 2/2 PostgreSQL 18.3 advisory lock fencing + 5/5 HA epoch/failover + `AdminFrameBudgetTest`/`ServerPolishRegressionTest`] · `aegis-client` 109 · `aegis-simulator` 20 + **61 Dashboard** [`npm test` + Vite 8.3.8 build, gồm 7 tab VI/EN, tìm kiếm thiết bị, đăng xuất Admin, `HA_PROMOTED`, `RECOVERY`, `SESSION_TTL_EXPIRED` trong `#admin-audit-action`] + **25 Python** [`test-task2.py` 14, `test-admin-bridge.py` 11]; nền `verify-2026-12-25.log` là `663/663`, PR #23–#24 bổ sung `+32` test hồi quy; cộng biên dịch sạch ESP32-S3 `pio run` 0 lỗi, RAM **17,9%** `58.572 B`, Flash **20,7%** `1.358.911 B`, **12/12 kiểm chứng phần cứng vật lý H01–H12 PASS** + **Physical ESP32-S3 HA `kill -9` Failover PASS** tại `docs/evidence/hardware/2026-12-25-tier2-zone-beacon.md`; peer-review PASS 0 lỗi mở tại `docs/reviews/tier2-hybrid-review.md`). Các lớp bảo mật Tier-2 đã được hiện thực và kiểm chứng end-to-end:
- **Internal Root CA (`aegis-ca.p12`/`.crt`) + `HTTPS` SAN + tùy chọn `--require-mtls`:** `scripts/gen-server-cert.sh` ký chứng chỉ node (`eku=serverAuth,clientAuth`, `CN=AEGIS-BLD-A`, hỗ trợ `--extra-san`) và chứng chỉ client mTLS (`--client-cert`, chỉ `eku=clientAuth`); `TlsSupport.createVerifiedSocket` bật `HTTPS` endpoint identification và bắt buộc khớp `SERVER_HELLO` `nonce`/`serverId` trên mọi client Java (`ClientApp`, `OperatorSession`, `OperatorCli`), `LoopbackEbspClient` bật `HTTPS` endpoint identification trên socket TLS loopback, và firmware ESP32-S3 (`firmware/zone-beacon/src/ebsp_client.cpp`, ghim `certs/aegis-ca.crt`) kiểm chặt `SERVER_HELLO` `nonce`/`serverId` dạng chuỗi bắt buộc (gỡ bỏ `!isNull()` bypass, từ chối bằng `LinkResult::BadCert`, đồng nhất với Java client).
- **OWASP Argon2id 19 MiB mặc định (`19456 KiB, t=2, p=1`)** + tùy chọn `--unique-device-secrets` (băm ngoài khóa ghi DB, ghi tệp `demo-device-secrets.json` quyền `0600` nguyên tử).
- **Operator/Admin Bearer token & Absolute Session TTL:** `WebBridgeServer` (`:9445`, tích hợp sẵn trong `aegis-server`, không có cầu nối Python ở runtime) dùng Operator & Admin Bearer token lưu hoàn toàn trong RAM (không `localStorage`, TTL 30 phút, thu hồi tức thì qua `POST /api/operator/logout` và `POST /api/admin/logout`, tách `operatorRequest` khỏi lỗi HTTP write), còn `ClientSession` TLS áp **TTL tuyệt đối 8 giờ** (`--operator-ttl-ms`, ghi audit `SESSION_TTL_EXPIRED`).
- **Chuỗi băm SHA-256 kiểm toán (`004_audit_hash_chain.sql` & `db/pg/004`) + W3C Enveloped CAP 1.2 XML-DSig:** giữ nguyên đúng **26 bảng** đồng nhất giữa SQLite (`db/001..004`) và PostgreSQL (`db/pg/001..004`); `AuditRepo` liên kết `seq_no` (`UNIQUE`), `prev_hash`, `entry_hash` với mã hóa độ dài tường minh (`null;` / `<len>:<val>;`), kiểm định bằng `./run verify-audit` (`-h`/`--help`) và `/api/admin/audit/verify`; `/cap/{id}.xml` ký RSA-SHA256 chỉ chấp nhận `[Transform.ENVELOPED]`.
- **Cứng hóa HA chống split-brain & mọi cổng phụ:** `--ws-tls` (`wss://:9444`) + kiểm `Origin` chặt (lowercase, chặn `Origin:` rỗng bằng `403`, không chèn dev origin khi đã cấu hình `--bridge-origins`); **TLS RMI (`:9446`)** kèm JEP 290 server/registry/client filter + `--rmi-token` + mTLS (`RmiStatsMain` hỗ trợ `-h`/`--help`); **TLS `AlertArchive` (`:9449`)** chạy virtual thread có chặn (`Semaphore(16)`) + JEP 290 — dưới `--require-mtls` (+ `--lan-status`), ép bind loopback-only + `setNeedClientAuth(true)` và `AlertArchiveMain` hỗ trợ `--client-keystore`/`--client-keypass` (`AEGIS_CLIENT_KEYSTORE`/`PASS`) + `-h`/`--help`; **HA TLS (`:9448`)** bảo vệ bằng `AuthRateLimiter`, giới hạn 8 kết nối, chặn split-brain bằng `everAuthenticated`, từ chối thăng cấp khi gặp `SSLException`, **`haEpoch` đơn điệu bền vững** (`1 → 2 → 3`, lưu trong `HA_PROMOTED` `{epoch, previousPrimary, recoveredDeliveries}`, truyền trên `HA_AUTH_OK`/`HA_HEARTBEAT`/`HA_SNAPSHOT`, công bố trên `/healthz` và `/api/health`, từ chối heartbeat/auth epoch cũ) và **Shared-PostgreSQL leader fencing** (`SELECT pg_try_advisory_lock(hashtext('aegis_ha_leader:' || ?))` trên kết nối keeper riêng `tcpKeepAlive=true`); `AegisServer.isVirtualOrIgnoredInterface` lọc `br-`, `veth`, `virbr`, `podman`, `cni`, `flannel` (cùng `utun`/`bridge`/`vmnet`/`docker`/`virtual`).
- Các mục 🔧 còn lại là **khoảng cách production ở tầng vận hành** (quota frame/giây, log masking filter tập trung, neo `headHash` ngoài DB, HSM/KMS, dual-approval).

---

## 1. Phạm vi, ranh giới tin cậy & giả định

### 1.1. Bốn mặt phẳng (blueprint §6.1) và ranh giới tin cậy

| Mặt phẳng | Kênh | Mức tin cậy | Ghi chú bảo mật |
|---|---|---|---|
| Command plane | EBSP/2.0 qua **TCP/TLS** cổng 9443 | **Tin cậy** sau xác thực | Dashboard/operator đăng nhập, kiểm tra scope, tạo/sửa/hủy incident & alert. |
| Delivery plane | EBSP/2.0 qua **TCP/TLS** 9443 | **Tin cậy** sau xác thực | Phiên thiết bị đã xác thực, hàng đợi bounded, retry, ACK. |
| Persistence/observability | SQLite WAL (mặc định) hoặc PostgreSQL 17/18 + HikariCP (`--db-type postgres`) | Tin cậy nội bộ | Cùng đúng 26 bảng (`001..004`); audit append-only + **chuỗi băm SHA-256** (`UNIQUE seq_no`); metrics; replay chỉ đọc. |
| Active-Standby HA | **TCP/TLS cổng 9448** (`HaReplicationServer` ↔ `HaStandbyAgent`) | **Tin cậy nội bộ** | Internal Root CA + `HA_AUTH` (`AuthRateLimiter`) + `MAX_HA_CONNECTIONS=8` + tùy chọn `--require-mtls`; chống split-brain bằng `everAuthenticated`, từ chối thăng cấp khi gặp `SSLException`, **`haEpoch` đơn điệu bền vững** (`1 → 2 → 3`, từ chối heartbeat/auth cũ) và **PostgreSQL `pg_try_advisory_lock`** leader fencing ở chế độ dùng chung DB. |
| Discovery/experiment | **UDP 9999** + **Multicast 239.10.10.10:9998** | **KHÔNG tin cậy** | Chỉ là *hint/advisory*; không bao giờ kích hoạt hiển thị cảnh báo chính thức. Hint multicast mang chữ ký Ed25519 kèm phạm vi, client bỏ hint không hợp lệ/ngoài phạm vi trước khi SYNC. |
| Quan sát & lưu trữ chỉ đọc | **HTTP 9447** (`/cap/*` ký XML-DSig, `/metrics`, `/healthz`) · **TLS RMI 9446** · **TLS AlertArchive 9449** · **WS/WSS 9444** | Chỉ đọc, loopback mặc định | Không endpoint nào đổi trạng thái hay lộ credential; RMI dùng TLS + JEP 290 server/registry/client + tùy chọn `--rmi-token`/mTLS; AlertArchive dùng TLS + JEP 290 + bounded virtual threads (dưới `--require-mtls` + `--lan-status` ép loopback-only + `setNeedClientAuth(true)`, `AlertArchiveMain` hỗ trợ `--client-keystore`); WS hỗ trợ `--ws-tls` và kiểm `Origin` chặt. |

**Nguyên tắc ranh giới tin cậy (blueprint §0.2, §7.7; PROTOCOL.md):**

1. **Chỉ TCP/TLS đã xác thực** mới được kích hoạt hiển thị cảnh báo. UDP discovery và multicast hint **không** phải nguồn tin đã xác thực.
2. Client **không bao giờ** coi multicast/UDP là lệnh operator (bất biến §5).
3. Server **suy ra scope được phép từ DB**, không bao giờ từ metadata role/floor do client gửi lên (§7.2).
4. Trường `simulation` trong payload **không** phải ranh giới bảo mật; chế độ demo của server + allowlist thiết bị riêng mới là kiểm soát (§7.2).
5. `sessionId` **không** tự nó là bằng chứng phân quyền bên ngoài kết nối đã xác thực (§7.4).
6. Môi trường demo chạy trên **LAN cô lập**; không phát cảnh báo giả lên mạng công cộng hoặc môi trường người dùng thật.

### 1.2. Giả định cứng

- **Chế độ Edge đơn nút** có thể nâng thành **Active-Standby HA 2 node** (`:9448`, failover thực đo **1,99 s** thường / **2,39 s** mTLS; failover `kill -9` trên phần cứng ESP32-S3 vật lý: Standby thăng cấp `2.910,4 ms`, ESP32 `ONLINE` `3.630,7 ms`, `SYNC_RESULT` `3.834,2 ms`, 0 cảnh báo mất, chuỗi audit `14/14 VALID`; xuyên máy Mac→Windows `9,998 s`, `402/402 VALID`) hoặc **cụm 2 node dùng chung PostgreSQL** (`--db-type postgres`); trên SQLite WAL có cửa sổ RPO ngắn giữa hai snapshot `VACUUM INTO`, còn chế độ Hybrid PostgreSQL dùng chung DB vừa loại bỏ cửa sổ RPO vừa khóa dual-active split-brain bằng `pg_try_advisory_lock` + `haEpoch` đơn điệu bền vững.
- TLS dùng **Internal Root CA tự quản lý** (`certs/aegis-ca.p12`/`.crt`) cho lab/LAN nội bộ (xem §6); không phải CA công cộng (không OCSP/CRL).
- Mặc định lab dùng credential thiết bị dùng chung (`device-demo-secret`) để chạy nhanh, nhưng hỗ trợ cờ **`--unique-device-secrets`** sinh mật khẩu Argon2id riêng cho từng thiết bị (file `0600` nguyên tử) và **`--require-mtls`** cấp chứng chỉ riêng từng thiết bị (`--client-cert`).
- Không điều khiển còi, thang máy, cửa, khóa thật; kịch bản chỉ tác động client demo và nguyên mẫu ESP32-S3 được cấp quyền.

---

## 2. Mô hình mối đe dọa (Threat Model)

Phương pháp: liệt kê tác nhân/vector → tài sản bị đe dọa → tác động → biện pháp đối phó → ánh xạ kiểm thử. Ký hiệu STRIDE: **S**poofing, **T**ampering, **R**epudiation, **I**nformation disclosure, **D**enial of service, **E**levation of privilege.

| ID | Mối đe dọa | STRIDE | Vector / tác nhân | Tài sản & tác động | Biện pháp đối phó (mục §3) | Trạng thái | Kiểm thử |
|---|---|---|---|---|---|---|---|
| **T1** | **Rogue LAN spoof discovery** — kẻ xấu trong LAN giả mạo phản hồi `DISCOVER_EBS`/`ALERT_HINT` để chuyển hướng client tới server giả | S, T | UDP unicast/broadcast 9999; multicast 239.10.10.10:9998 không xác thực | Client kết nối nhầm server attacker → lộ credential, hiển thị cảnh báo giả | Hint chỉ advisory; mọi client Java (`ClientApp`, `OperatorSession`, `OperatorCli`) dùng `DiscoveryClient.discoverTrusted()` + `TlsSupport.createVerifiedSocket` neo vào **Internal Root CA (`aegis-truststore.p12`)**, kiểm đủ `HTTPS` SAN + `CN==serverId` + `SERVER_HELLO` `nonce`/`serverId` bắt buộc (server giả thiếu private key CA bị từ chối ngay `PKIX path building failed`); **ESP32-S3** (`ebsp_client.cpp`) ghim `certs/aegis-ca.crt` và kiểm chặt `SERVER_HELLO` `nonce`/`serverId` dạng chuỗi bắt buộc (bỏ `!isNull()` bypass, từ chối bằng `LinkResult::BadCert`); nội dung authoritative chỉ lấy qua TLS; `ALERT_HINT` ký Ed25519 bao phủ `floorNumber`/`zoneCode`, public key chỉ gửi qua `AUTH_RESULT` trong TLS, client bỏ hint không ký/sai khóa/bị sửa/ngoài phạm vi/lệch >30 s | ✅ | T-24, T-25; C13, C14; `DiscoveryTrustTest`, `DiscoveryNonceEchoTest`, `VerifiedAlertSubscriberTest`, `HintSignerTest`, `AlertHintScopeTest`, `MulticastWakeupTest`, `UdpChannelsIntegrationTest`, `ClientMtlsAndDiscoveryTest` |
| **T2** | **Stolen device credential** — đánh cắp credential thiết bị (file inbox, bộ nhớ, log, mạng) để mạo danh thiết bị | S, I | Lộ `device-secret`; đọc trộm DB `credential_hash` | Mạo danh thiết bị nhận/gửi ACK sai; leo thang sang phiên operator | Argon2id (memory-hard, salt duy nhất) thay vì plaintext/SHA nhanh; wipe mảng ký tự; tài khoản `enabled=0` không xác thực được; thu hồi/rotate credential; không log secret; TLS chống nghe lén | ✅ 🟡 | T-05, T-06; `AuthService`, `Argon2idHasher`; C09 |
| **T3** | **Session replay** — bắt và phát lại frame/sessionId để tái sử dụng phiên hoặc ACK cũ | S, R | Nghe lén TCP (nếu không TLS); phát lại `ALERT_PUSH`/ACK; đoán sessionId | Tái diễn cảnh báo cũ; ACK giả; mạo danh phiên | TLS chống nghe lén/replay tầng transport; sessionId UUIDv4 (122-bit entropy, CSPRNG); hết hạn phiên (idle + absolute); `deviceOnline()` đóng phiên cũ khi thiết bị kết nối lại; ACK chỉ tiến trạng thái (rank guard); dedup `(alertId,revision,deviceId)`; tombstone chống hồi sinh alert cũ | ✅ 🔧 | T-13..17; C03, C05, C12; `AckLedgerTest`, `DedupIndexTest`, `InboxStoreTest` |
| **T4** | **Role escalation** — operator/device tự nâng quyền (sửa role/grant trong payload, gọi lệnh vượt vai trò) | E, T | Client gửi role/floor tự khai; gọi `ALERT_PUBLISH` khi là EMPLOYEE/DEVICE | Phát cảnh báo trái phép; sửa quyền chính mình | Server suy scope từ DB (`RbacService.grantsFor`), bỏ qua role client gửi; `ScopedRBAC.canPublish` deny-by-default; router kiểm tra type message theo role đã xác thực; EMPLOYEE/DEVICE không bao giờ publish; không tự đổi quyền | ✅ 🔧 | T-07; C08; `ScopedRBACTest` |
| **T5** | **Out-of-scope broadcast** — Floor Manager/Security Operator phát tới tầng/tòa ngoài phạm vi được cấp | E, T | Payload target tùy ý mở rộng floor/zone | Cảnh báo tới thiết bị ngoài scope → nhiễu loạn, lộ thông tin khu vực | `Grants` bất biến (defensive copy); `canPublish` kiểm tra building/floor; `TargetResolver` snapshot bất biến từ DB; target rỗng → lỗi rõ; audit mọi lần DENIED | ✅ | T-07, T-08; C08; `ScopedRBACTest`, `TargetResolverTest`, `TransactionalPublisherTest` |
| **T6** | **Malformed frame** — frame oversize, UTF-8 lỗi, JSON sâu/lỗi, sai version/type để gây crash hoặc cạn bộ nhớ | T, D | Length prefix > 64KiB; JSON lồng sâu; UTF-8 không hợp lệ; trailing tokens | Tràn bộ nhớ, crash server, từ chối dịch vụ | `FrameCodecImpl` chặn oversize **TRƯỚC** cấp phát; `readFully` xử lý partial/coalesced; strict UTF-8 (REPORT); chỉ JSON object, cấm trailing tokens; `version==2`; type thuộc enum; giới hạn độ sâu JSON (Jackson `StreamReadConstraints`); read timeout + quota | ✅ 🟡 | T-01..04; C10; `FrameCodecStreamTest`, `FrameCodecValidationTest` |
| **T7** | **Slow-client exhaustion** — client đọc chậm/không đọc làm đầy hàng đợi, kéo chậm toàn hệ thống | D | Client không drain socket; flood INFO | Cạn bộ nhớ hàng đợi; chặn phân phối tới client khác | `BoundedWriterQueue` capacity 256/phiên; chính sách eviction theo priority (CRITICAL không bị INFO chặn); `REJECTED_SLOW` → ngắt client chậm; một writer thread/phiên (không trộn frame); metrics queue depth | ✅ | T-23; C16, C04; `BoundedWriterQueue` (bounded queue test) |
| **T8** | **Log exposure** — secret/password/token/raw PII lọt vào log hoặc báo cáo | I | Log lệnh auth, payload, exception chứa credential | Lộ credential/PII qua log, báo cáo incident | Không log password/credential; `Argon2idHasher.wipeArray`; audit chỉ ghi actor/action/scope/outcome/correlationId; masking filter (thiết kế); báo cáo incident phân quyền; T-28 log scan | 🟡 🔧 | T-28; NFR-016 |
| **T9** | **Privileged operator misuse** — operator hợp lệ lạm dụng quyền (phát/hủy sai, xóa dấu vết) | R, E | SYSTEM_ADMIN/SECURITY_OPERATOR thao tác ác ý | Cảnh báo sai; chối bỏ trách nhiệm | Audit append-only + **chuỗi băm SHA-256 kiểm toán (`004_audit_hash_chain.sql` + `./run verify-audit`)** ✅ (giới hạn neo `headHash` ngoài DB §3.10); dual-approval 🔧 (demo, tùy chọn); đặc quyền tối thiểu (least privilege) | ✅ 🔧 | FR-020; C08 (audit); `AuditHashChainTest` |
| **T10** | **Database & log data exposure** — đọc trộm file SQLite/backup chứa hash, PII, audit | I | Truy cập file `aegis.db`, WAL, backup | Lộ hash credential, PII, lịch sử incident | Argon2id (hash không đảo ngược); PII minimization; phân quyền file DB; retention bounded (NFR-012); pepper (tùy chọn, defense-in-depth) | 🟡 🔧 | NFR-012, NFR-016 |

---

## 3. Biện pháp kiểm soát (Controls)

### 3.1. Xác thực server bằng Internal Root CA, `HTTPS` SAN & mTLS (chống T1, T2, T3)

- **Chuỗi tin cậy Internal Root CA & xác thực nghiêm ngặt (không trust-all):** `scripts/gen-server-cert.sh` tạo **Internal Root CA** (`certs/aegis-ca.p12`/`.crt`, RSA 2048, 1825 ngày, `CA:true`), ký chứng chỉ node Primary (`aegis-server.p12`, `CN=AEGIS-BLD-A`, `eku=serverAuth,clientAuth`, SAN gồm `dns:AEGIS-BLD-A,dns:localhost,ip:127.0.0.1,ip:<lan-ip>` cộng `--extra-san`), chứng chỉ node Standby (`--node standby`, `eku=serverAuth,clientAuth`), và chứng chỉ client mTLS (`--client-cert <name>`, **chỉ `eku=clientAuth`**). Mọi client dùng chung `certs/aegis-truststore.p12` (chứa alias `aegis-ca`) hoặc `certs/aegis-ca.crt` (Python `scripts/ebsp.py` và ESP32-S3 `gen_server_cert_h.py`). Không có `X509TrustManager` rỗng hay `setInsecure()` ở bất kỳ cấu hình nào (NFR-009).
- **`HTTPS` endpoint identification & bắt buộc khớp `SERVER_HELLO` `nonce`/`serverId` trên mọi client Java & ESP32-S3 (✅):**
  - `DiscoveryClient.discoverTrusted()` kiểm đủ 4 điều kiện: (1) nonce discovery khớp, (2) TLS handshake + `HTTPS` SAN thành công, (3) `CN == serverId` (`AEGIS-BLD-A`), (4) `SERVER_HELLO` echo đúng `nonce` + `serverId` trên phiên TLS.
  - `TlsSupport.createVerifiedSocket(...)` là hàm tạo socket TLS **duy nhất** trong toàn `aegis-client/src/main` (`ClientApp`, `OperatorSession`, `OperatorCli`), luôn bật `SSLParameters.setEndpointIdentificationAlgorithm("HTTPS")` (tránh MitM bằng cert khác cùng CA). `LoopbackEbspClient` (trong `WebBridgeServer`) cũng bật `HTTPS` endpoint identification trên socket TLS loopback. Với kết nối từ discovery, client **bắt buộc** `SERVER_HELLO` phải chứa `nonce` và `serverId` không rỗng khớp với discovery (không bỏ qua khi thiếu).
  - Trên **ESP32-S3** (`firmware/zone-beacon/src/ebsp_client.cpp`), firmware ghim `certs/aegis-ca.crt`, xác minh `CN=AEGIS-BLD-A` và kiểm chặt `SERVER_HELLO` `nonce`/`serverId` dạng chuỗi bắt buộc — đã gỡ bỏ mọi nhánh bỏ qua `!isNull()`; thiếu hoặc sai kiểu/sai giá trị sẽ lập tức từ chối bằng `LinkResult::BadCert` (đồng nhất hoàn toàn với client Java) trước khi đồng bộ UTC và gửi `AUTH_DEVICE`.
- **Mutual TLS (`--require-mtls`, ✅):** khi bật trên server, `TlsGateway` (`:9443`), `HaReplicationServer` (`:9448`) và `EbsStatsServer` (`:9446`) bật `setNeedClientAuth(true)`; đồng thời `AlertArchive` (`:9449`) dưới `--require-mtls` (+ `--lan-status`) ép bind loopback-only + `setNeedClientAuth(true)`. Client không có cert do `aegis-ca` ký bị từ chối ngay tại TLS handshake (`certificate_required`). `WebBridgeServer` (`LoopbackEbspClient`) và `HaStandbyAgent` xuất trình cert node (`serverAuth,clientAuth`), còn `client` / `operator-ui` / `./run rmi` / `./run archive` (`AlertArchiveMain`) nhận `--client-keystore` / `--client-keypass` (hoặc `AEGIS_CLIENT_KEYSTORE` / `AEGIS_CLIENT_KEYPASS`).
- **Nội dung authoritative chỉ qua TLS:** `VerifiedAlertSubscriber` nhận hint → fetch qua TLS → bỏ qua revision trong hint. `TlsGateway` từ chối mọi message ứng dụng trước khi xác thực (FR-001).

### 3.2. RBAC + scope tại MỖI lệnh (chống T4, T5)

- **Deny-by-default, đặc quyền tối thiểu (least privilege)** (OWASP Authorization). `aegis.core.ScopedRBAC.canPublish(role, grants, buildingId, floorId)` ✅:
  - `SYSTEM_ADMIN` → mọi nơi;
  - `SECURITY_OPERATOR` → trong building được cấp (mọi tầng của building đó);
  - `FLOOR_MANAGER` → chỉ tầng được cấp thuộc building được cấp;
  - `EMPLOYEE`, `DEVICE` → **không bao giờ** publish.
- **Grants bất biến** (`aegis.core.Grants`): defensive copy ở constructor, accessor trả unmodifiable view → sửa collection nguồn sau khi tạo không ảnh hưởng scope.
- **Scope lấy từ DB, không từ client** (`aegis.server.RbacService.grantsFor(userId)` ✅): nạp `role_grants` → `Grants` và **tách bạch hoàn toàn quyền toàn tòa nhà (`floor_id IS NULL`) với quyền xem/phát theo tầng**, ngăn tuyệt đối việc quản lý tầng mở rộng phạm vi sang tầng khác hoặc xem dữ liệu toàn tòa.
- **Target snapshot bất biến** (`TargetResolver` + `TransactionalPublisher` ✅): resolve thiết bị từ DB tại thời điểm activate; không device ngoài scope; snapshot không đổi sau activate (FR-009, T-08).
- ✅ **Router thực thi theo từng message** (`MessageRouter.requireOperator`/`requireDevice` + `freshGrants`): `MessageType` được kiểm so với role/scope đã xác thực **trước khi** gọi service; mọi từ chối → FORBIDDEN/INVALID_SCOPE + audit (FR-006, FR-020, NFR-008).
- **Không tự nâng quyền**: operator không đổi được role/grant của chính mình (persona Security Operator, blueprint §1.1); quản trị grant chỉ thuộc SYSTEM_ADMIN.

### 3.3. Lưu trữ mật khẩu Argon2id (chống T2, T10)

- **Thuật toán**: `aegis.server.Argon2idHasher` ✅ dùng `de.mkammerer:argon2-jvm:2.11`, `Argon2Factory.Argon2Types.ARGON2id` (native libs bundled linux/win/darwin kể cả aarch64).
- **Tham số đạt chuẩn OWASP mặc định (✅):** `ServerConfig` đặt mặc định **`iterations=2`, `memoryKib=19456` (19 MiB), `parallelism=1`** — đáp ứng ngưỡng tối thiểu của OWASP Password Storage Cheat Sheet (RFC 9106) ngay khi khởi chạy mà không cần chỉnh cờ, đồng thời vẫn injectable cho kiểm thử tốc độ cao (`Tier2SecurityAndFeaturesTest`).
- **Tùy chọn mật khẩu riêng từng thiết bị (`--unique-device-secrets`, ✅):** ngoài chế độ lab nhanh dùng chung `device-demo-secret`, `ServerStore.seedWorld` hỗ trợ `--unique-device-secrets` băm Argon2id trước ngoài khóa ghi DB rồi xuất tệp `demo-device-secrets.json` với quyền `rw-------` (`0600`) nguyên tử qua `PosixFilePermissions`.
- **Salt duy nhất mỗi mật khẩu**: Argon2id tự sinh salt ngẫu nhiên nhúng trong chuỗi mã hóa `$argon2id$...` → chống rainbow table.
- **Không plaintext, không hash nhanh**: SHA-256 chỉ dùng cho `payload_hash` idempotency (không phải mật khẩu). Mật khẩu/credential luôn qua Argon2id.
- **Wipe bộ nhớ**: `hash()`/`verify()` dùng `char[]` và `argon2.wipeArray(chars)` trong `finally` → giảm vết credential trong RAM.
- **Verify an toàn**: chỉ chấp nhận chuỗi bắt đầu `$argon2id$`; hash malformed → `false` (không crash auth); `raw==null` → `false`.
- **Tài khoản vô hiệu hóa**: `AuthService.authenticateOperator/authenticateDevice` ✅ kiểm tra `enabled()`; tài khoản/thiết bị `enabled=0` **không bao giờ** xác thực (FR-003, T-06).
- **Pepper** (tùy chọn, defense-in-depth — OWASP): có thể thêm pepper khóa ngoài DB; tự nó không tăng đặc tính bảo mật nếu dùng đơn lẻ.
- 🟡 **Demo**: `ServerStore.seedWorld` hash credential demo (`admin-demo-secret`, `secops-demo-secret`, `floor7-demo-secret`, `employee-demo-secret`, `device-demo-secret` dùng chung cả fleet). Các giá trị này **công khai trong mã nguồn** → chỉ cho lab, tuyệt đối không dùng production (xem §6.5).

### 3.4. Idempotency theo requestId (chống T3, replay lệnh)

- **CREATE/PUBLISH**: `TransactionalPublisher.publish(Request)` ✅ ghi `alert_operations(request_id UNIQUE, state DONE, payload_hash sha256)` trong **một** transaction `BEGIN IMMEDIATE`; enqueue chỉ **sau** commit (transactional outbox).
- **Replay cùng requestId** → trả về alert GỐC, không fanout lần hai (`AlertService.publish` ✅: `findOperationByRequestId` → `CommandOutcome.ok(..., duplicate=true)` + audit `PUBLISH_DUPLICATE`).
- **Race đồng thời**: va chạm `UNIQUE request_id` → đọc lại người thắng và trả kết quả idempotent (✅ bắt `SQLException duplicateRace`).
- **UPDATE/CANCEL**: `ServerStore.insertOperation` ghi `request_id` + `payload_hash` (sha256 canonical) ✅; replay trả kết quả gốc.
- **Phân biệt CONFLICT** (blueprint UC-01/§5) ✅: requestId trùng nhưng **payload khác** (so `payload_hash` sha256 canonical) → `AlertService.publish` trả `CommandOutcome.error("CONFLICT", "requestId reused with a different payload")` + audit `PUBLISH_CONFLICT`/`CONFLICT` (cả nhánh đọc trước và nhánh race `UNIQUE`); UPDATE/CANCEL tái dùng requestId cho lệnh khác cũng trả `CONFLICT` (`requestId reused by a different command`). Chỉ khi payload **trùng khớp** mới trả bản gốc (`PUBLISH_DUPLICATE`).
- **Delivery idempotent**: mỗi delivery có `deliveryId` ổn định + `alertId` + `revision`; mỗi lần thử transport dùng `messageId` mới; ACK chỉ tiến trạng thái (PROTOCOL.md, `DeliveryRepo.recordAck` rank guard).

### 3.5. Frame tối đa 64KiB + giới hạn độ sâu (chống T6)

- **Hard cap**: `Protocol.MAX_FRAME_BYTES = 65536`, `PREFIX_BYTES = 4` ✅. `FrameCodecImpl.checkLength` từ chối `L < 1 || L > 65536` **TRƯỚC khi cấp phát body** (cả `decode`, `readFrame`, `encode`) → không cấp phát bộ nhớ không giới hạn (NFR-010).
- **Đọc đúng byte contract**: `uint32 BE length L` + `L bytes strict UTF-8 JSON`; `DataInputStream.readFully` cho 4 byte header rồi body → xử lý partial read; coalesced frames được tiêu thụ đúng, không over-read (✅ `FrameCodecStreamTest`).
- **Strict UTF-8**: `CharsetDecoder.onMalformedInput(REPORT).onUnmappableCharacter(REPORT)` → UTF-8 lỗi bị từ chối (✅).
- **JSON chặt**: chỉ chấp nhận JSON object; cấm trailing tokens sau object; `version` phải là integer == 2; `type` thuộc `MessageType` enum; `messageId`/`sentAt` bắt buộc non-blank; `payload` bắt buộc (✅ `FrameCodecValidationTest`).
- **Giới hạn độ sâu (max depth) & ngân sách phản hồi đầu ra — ✅ tường minh:** `FrameCodecImpl.java:34-38` đặt `maxNestingDepth=32`, `maxStringLength=65536`, `maxNumberLength=64` trên `ObjectMapper` decode, cộng hard cap frame 64 KiB. Đồng thời `MessageRouter` áp ngân sách UTF-8 payload mảng **`<= 50 KiB`** (`MAX_REPLY_ARRAY_BYTES = 50_000`, `MAX_REPLY_PAYLOAD_BYTES = 56_000`) cho `ADMIN_QUERY(DEVICES/USERS/GRANTS/AUDIT)`, `TEMPLATE_LIST` và `STATUS_SNAPSHOT` (kèm `totalCount`/`truncated`), bảo đảm mọi phản hồi lớn không bao giờ vượt 64 KiB làm rơi phiên TLS (`AdminFrameBudgetTest`).
- **Read timeout + quota mỗi kết nối** (blueprint §7.1): 🔧 gateway phải đặt `setSoTimeout`, giới hạn số kết nối và quota frame/giây để chống flood (kèm `RATE_LIMITED`, `SERVER_BUSY`).

### 3.6. Hàng đợi bounded + chính sách slow-client (chống T7)

- **`BoundedWriterQueue`** ✅ capacity mặc định **256**/phiên (`ServerConfig.writerQueueCapacity`), `TreeSet` sắp theo priority (cao trước) rồi FIFO trong tier:
  - chưa đầy → `ACCEPTED`;
  - đầy & frame mới priority cao hơn frame thấp nhất → `EVICTED_LOWER` (evict frame thấp; CRITICAL không bị INFO flood chặn);
  - đầy & không evict được → `REJECTED_SLOW` → caller **ngắt client chậm** (`ClientSession.onSlowClient`).
- **Một writer thread/phiên** (`ClientSession.writerLoop` ✅): mọi frame server→client đi qua một hàng đợi + một writer → **không trộn byte của các frame khác nhau** trên cùng Socket (blueprint §6.4).
- **Priority scheduling toàn cục** (`PriorityScheduler` + `FanoutEngine` ✅): `CRITICAL > EMERGENCY > WARNING > INFO` (enum `Priority` ordinal tăng dần), bounded burst + fairness (xử lý tối đa 8 item tier cao rồi xét tier thấp — blueprint §7.6); không drop thầm lặng job critical; INFO có thể delay/coalesce theo chính sách ghi rõ.
- **Metrics**: queue depth theo priority/phiên, high-water mark, `evictedCount()` và bộ đếm `aegis_slow_client_drops_total` gắn từ `ClientSession` (NFR-011, NFR-014).
- **Network I/O ngoài DB transaction** (blueprint §7.6, §8.3): enqueue chỉ sau commit; retry scheduling idempotent.

### 3.7. Hết hạn phiên & quản lý session (chống T3)

- **Heartbeat/presence** ✅ (`SessionRegistry`): heartbeat 10s, suspect sau **3 miss** (`heartbeatIntervalMs=10000`, `heartbeatMaxMissed=3`); `sweep(now, interval, maxMissed)` thuần logic trên `Clock` inject → test deterministic; caller audit + đóng suspect.
- **Đóng phiên cũ khi reconnect** ✅: `deviceOnline(session)` thay phiên cũ của cùng `deviceId` và `close()` phiên trước → chống phiên stale song song.
- **sessionId ngẫu nhiên mạnh**: `Json.uuid()` = `UUID.randomUUID()` (UUIDv4, **122-bit entropy từ CSPRNG `SecureRandom`**) → đạt OWASP Session Management (entropy ≥ 64 bit, chiều dài ≥ 128 bit, nội dung vô nghĩa). `messageId`/`correlationId` cũng UUIDv4.
- **sessionId không là bằng chứng phân quyền ngoài kết nối xác thực** (PROTOCOL §7.4): mọi lệnh vẫn phải qua kiểm tra role/scope trên phiên đã xác thực.
- **Hết hạn phiên tuyệt đối (Absolute Session TTL, ✅):** phiên Operator trên TLS `ClientSession` áp dụng **absolute TTL mặc định 8 giờ** (`--operator-ttl-ms`, `28_800_000 ms`, có thể thu gọn trong kiểm thử); hết hạn thì server ghi audit `SESSION_TTL_EXPIRED` (lọc được trong `#admin-audit-action`), từ chối lệnh và ngắt phiên buộc đăng nhập lại.
- **Operator Bearer token trên `WebBridgeServer` (✅):** trình duyệt đăng nhập qua `POST /api/operator/login` nhận Bearer token chỉ lưu trong RAM trình duyệt (tuyệt đối không ghi `localStorage`, lược bỏ `password` khỏi payload lệnh), TTL 30 phút, tối đa 32 phiên, phân tích `Authorization: Bearer` không phân biệt hoa/thường và chỉ evict phiên khi lỗi socket EBSP (`operatorRequest`), không evict nhầm khi trình duyệt đóng HTTP.
- **Thu hồi & LOGOUT:** `LOGOUT`, `POST /api/operator/logout`, `POST /api/admin/logout` và khóa user/device (`SessionRegistry.closeUser()` / `closeDevice()`, đo sống 3,5 ms) thu hồi phiên tức thời. 🔧 Còn thiếu: tự renew `sessionId` khi đổi quyền tại chỗ (hiện đổi quyền áp dụng ngay ở lệnh kế tiếp nhờ đọc DB mỗi lệnh, hoặc reconnect tạo phiên mới).

### 3.8. Che secret trong log (chống T8, T10)

- **Không log credential** ✅: `AuthService` không log password/credential; `Argon2idHasher` wipe `char[]`; `AlertService`/`FanoutEngine` chỉ log `requestId`/`deliveryId`/`alertId` (định danh nghiệp vụ, không phải secret).
- **Audit tối thiểu PII** ✅ (`AuditService`): ghi `actorId, action, scope, outcome, correlationId, payload` — payload là metadata nghiệp vụ (requestId/alertId/priority/targets), không chứa mật khẩu.
- 🟡 **Masking filter tập trung** (NFR-016): 🔧 cần bộ lọc log (logback pattern/layout) che mọi trường nhạy cảm (password, token, credential, secret) trước khi ghi; hiện chưa có filter tập trung — việc không log secret đang dựa vào kỷ luật từng call-site.
- **T-28 log scan** (TEST-PLAN): quét log tìm secret/password/raw token phải cho kết quả sạch; bằng chứng thật cần lưu runId.
- **Báo cáo incident phân quyền** (NFR-016): chỉ role được phép mới xem báo cáo chứa thông tin nhạy cảm.

### 3.9. Lỗi đã sanitize (chống T8, information disclosure)

- **Typed error codes** (PROTOCOL §7.3): `AUTH_REQUIRED, ACCESS_DENIED, INVALID_SCOPE, INVALID_FRAME, INVALID_VERSION, MESSAGE_TOO_LARGE, RATE_LIMITED, CONFLICT, EXPIRED, SERVER_BUSY, INTERNAL_ERROR` — kèm `correlationId` để trace mà không lộ nội bộ (NFR-017).
- **Payload lỗi chặt** ✅ (`Json.BadPayload`): thiếu/sai kiểu trường → `BadPayload` với tên trường, map sang `ERROR/BAD_PAYLOAD` trên wire.
- ✅ **Exception đã sanitize** (S-04): `AlertService.publish/update/cancel` trả `CommandOutcome.error("INTERNAL", "publish failed" | "update failed" | "cancel failed")` — thông điệp chung, **không** nối `e.getMessage()`; chi tiết exception (SQL/đường dẫn) chỉ ghi vào log server qua `LOG.warn(..., e)` kèm `requestId`/`alertId` để trace, đúng NFR-017.
- **Không lộ stack trace/đường dẫn/SQL ra client**; lỗi xác thực không phân biệt "user không tồn tại" vs "sai mật khẩu" (tránh user enumeration) — `AuthService` trả `Optional.empty()` cho cả hai.

### 3.10. Audit, tamper-evidence & các kiểm soát bổ sung

- **Audit append-only** ✅ (`AuditService` + `audit_events`): mọi thao tác rủi ro cao (PUBLISH, UPDATE, CANCEL, DENIED, RETRY, DELIVERY_FAILED, SUPERSEDED, DEDUP_SUPPRESS, ALERT_FULLY_ACKED) ghi actor/scope/outcome/correlationId. Best-effort: lỗi ghi audit được log nhưng **không phá đường lệnh** (cần cân nhắc đánh đổi này khi triển khai thật — xem §7).
- **Dual operator approval** (blueprint §9, 🔧 tùy chọn): cho workflow training không khẩn cấp; demo có thể yêu cầu 2 phê duyệt trước khi publish kịch bản mô phỏng tới tập target rộng. **Không** phải quy tắc cho cảnh báo khẩn cấp thật nếu chưa có quy trình an toàn được phê duyệt.
- **Chuỗi băm kiểm toán phát hiện giả mạo (Tamper-Evident SHA-256 Audit Hash-Chain, ✅):** migration additive `004_audit_hash_chain.sql` (SQLite) & `db/pg/004_audit_hash_chain.sql` (PostgreSQL) giữ nguyên đúng **26 bảng**, thêm các cột `seq_no` (`UNIQUE INDEX idx_audit_events_seq_no`), `prev_hash`, `entry_hash` trên `audit_events`. `AuditRepo.computeEntryHash(...)` băm SHA-256 trên chuỗi mã hóa độ dài tường minh (`null;` vs `<charLength>:<value>;`, `<seqNo>;`) ngăn tuyệt đối va chạm dấu phân cách; `AuditRepo.insertOn` đảm bảo tính nguyên tử trên cả SQLite (`BEGIN IMMEDIATE`) và PostgreSQL (`LOCK TABLE`). Công cụ `./run verify-audit` (`AuditVerifyMain`) và API `GET /api/admin/audit/verify` (nút trong tab Admin) kiểm tra toàn chuỗi — sửa dù 1 byte kể cả khi đã drop trigger `003` vẫn bị bắt chính xác tại `seq_no` đầu tiên (exit code `1`). **Giới hạn trung thực:** chuỗi băm đơn lẻ cần neo `headHash` (xuất tại `/api/health`) ra ngoài DB để chống administrator viết lại toàn bộ lịch sử DB.
- **Chữ ký số W3C Enveloped CAP 1.2 XML-DSig (✅):** `CapXml` ký bản tin `/cap/{id}.xml` bằng RSA-SHA256 từ khóa server (`<Signature xmlns="http://www.w3.org/2000/09/xmldsig#">`), tương thích XSD `CAP-v1.2.xsd`; `CapXml.verifySignature` tắt XXE/DTD, bật `secureValidation=true`, ghim `PublicKey` và kiểm chặt `<Reference>` chỉ chứa `[Transform.ENVELOPED]`.
- **Giới hạn kết nối, WS `Origin` & `--ws-tls` (`wss://`, ✅):** `TlsGateway` từ chối kết nối vượt `maxConnections` (512), đóng sạch `SSLSocket` lỗi và cắt phiên pre-auth sau 10 s. `StatusFeedServer` (`:9444`) hỗ trợ `--ws-tls` (`wss://`), giới hạn HTTP upgrade 64 dòng / 16 KiB, kiểm khung điều khiển RFC 6455 `<= 125 B`, chuẩn hóa `Origin` chữ thường (bỏ `/` cuối), **chỉ thêm dev origin khi chưa đặt `--bridge-origins`** và từ chối header `Origin:` rỗng bằng `403 Forbidden`.
- **Chống dò mật khẩu & cứng hóa HA chống split-brain (`AuthRateLimiter` + `haEpoch` + PostgreSQL leader fencing, ✅):** `AuthRateLimiter` bảo vệ cả `AUTH_OPERATOR`/`AUTH_DEVICE` (`:9443`) lẫn `HA_AUTH` (`:9448`, giới hạn `MAX_HA_CONNECTIONS = 8`) trước Argon2id 19 MiB; `HaStandbyAgent` chỉ thăng cấp sau `everAuthenticated` và từ chối thăng cấp khi gặp `SSLException`. **Cứng hóa chống split-brain bổ sung:** (1) **`haEpoch` đơn điệu bền vững** (`1 → 2 → 3` qua các lần thăng cấp/khởi động lại), lưu trong payload audit `HA_PROMOTED` (`{epoch, previousPrimary, recoveredDeliveries}`), truyền trên `HA_AUTH_OK`/`HA_HEARTBEAT`/`HA_SNAPSHOT`, công bố trên `/healthz` và `/api/health`, từ chối heartbeat/auth epoch cũ ngăn Primary cũ quay lại cướp quyền (`5/5` `HaActiveStandbyIntegrationTest` PASS); (2) **Shared-PostgreSQL leader fencing** dùng kết nối keeper riêng (`tcpKeepAlive=true`, mở khóa & đóng sau cùng trong `AegisServer.close()`) giữ `SELECT pg_try_advisory_lock(hashtext('aegis_ha_leader:' || ?))` — Primary thứ 2 bị từ chối khởi động (`IllegalStateException`), Standby phân vùng giữ trạng thái `haFenced=true` (`tlsPort=-1`) khi Primary còn giữ khóa và lập tức chiếm khóa + tăng `haEpoch` khi Primary mất (`2/2` `ServerPostgresIntegrationTest` PASS trên PG 18.3 bản địa).
- **Tuần tự hóa Java qua TLS + JEP 290 & tiện ích CLI (✅):** `AlertArchive` (Bài 6, `:9449`) chạy trên **TLS** với bounded virtual threads (`Semaphore(16)`, `10 s` `soTimeout`) và JEP 290 `ObjectInputFilter` (`./run archive`); khi bật `--require-mtls` (+ `--lan-status`), ép bind loopback-only + `setNeedClientAuth(true)` và `AlertArchiveMain` hỗ trợ `--client-keystore`/`--client-keypass` (`AEGIS_CLIENT_KEYSTORE`/`PASS`). **RMI (Bài 9, `:9446`)** chạy trên **TLS (`rmi+tls://`)** với JEP 290 `ObjectInputFilter` cả **server (`SERVER_FILTER`) + registry + client (`RmiStatsMain` siết chặt không còn wildcard `java.util.*`)**, tùy chọn `--rmi-token` và `--require-mtls`. Cả `AuditVerifyMain`, `AlertArchiveMain` và `RmiStatsMain` đều hỗ trợ `-h`/`--help` (exit `0`). `AegisServer.isVirtualOrIgnoredInterface` lọc thêm giao diện ảo container/VM `br-`, `veth`, `virbr`, `podman`, `cni`, `flannel` (cùng `utun`/`bridge`/`vmnet`/`docker`/`virtual`).
- **Scoped Multicast Ed25519** ✅: `ALERT_HINT` mang phạm vi `floorNumber`/`zoneCode` được ký chung trong chữ ký Ed25519 (`HintSigner` & `hint_listener.cpp`); client bỏ hint giả, hết hạn >30 s hoặc ngoài tầng/zone trước khi gửi `SYNC_REQUEST`.
- **PII minimization** (blueprint §9): chỉ thu thập dữ liệu cá nhân tối thiểu cần cho quy trách nhiệm ACK_USER; retention bounded (NFR-012).
- **Credential rotation/revocation** (FR-003): thiết bị/user có thể rotate credential và disable; `enabled=0` chặn xác thực ngay.

---

## 4. Ma trận RBAC (role × thao tác × scope)

### 4.1. Vai trò trong mã nguồn

`aegis.protocol.Role` ✅ gồm **5** giá trị: `SYSTEM_ADMIN, SECURITY_OPERATOR, FLOOR_MANAGER, EMPLOYEE, DEVICE`.

**Ánh xạ persona blueprint §1.1 → Role:**

| Persona (blueprint) | Role trong mã | Ghi chú |
|---|---|---|
| System Administrator | `SYSTEM_ADMIN` | Quản lý tòa nhà/thiết bị/user/grant/retention/policy. |
| Emergency Operations Controller | `SECURITY_OPERATOR` (grant toàn building) hoặc `SYSTEM_ADMIN` | Điều phối incident/alert theo tòa/tầng. |
| Security Operator | `SECURITY_OPERATOR` | Phát/thu hồi trong phạm vi được cấp; không tự đổi quyền. |
| Floor Manager | `FLOOR_MANAGER` | Chỉ phát tới tầng thuộc scope; không mở rộng target bằng payload tùy ý. |
| Employee | `EMPLOYEE` | Nhận cảnh báo + ACK_USER; xác thực cá nhân nếu quy trách nhiệm. |
| Device Agent | `DEVICE` | Định danh thiết bị, lưu cục bộ, ACK_RECEIVED, heartbeat, sync. |
| Instructor/Observer | *(không phải Role enum)* | Chế độ demonstration **chỉ đọc**, không phát alert thật. |

### 4.2. Ma trận thao tác

Quy ước ô: **✓** = được phép; **✗** = từ chối (deny-by-default); **S** = được phép *trong scope* (xem §4.3). Các lệnh server→client (`ALERT_PUSH`, `CANCEL_PUSH`, `COMMAND_RESULT`, `SYNC_RESULT`, `SERVER_HELLO`, `AUTH_RESULT`, `HEARTBEAT_ACK`, `STATUS_*`) không phải lệnh client khởi tạo nên không liệt kê như quyền client.

| Nhóm thao tác (MessageType) | SYSTEM_ADMIN | SECURITY_OPERATOR | FLOOR_MANAGER | EMPLOYEE | DEVICE | Scope / điều kiện |
|---|:--:|:--:|:--:|:--:|:--:|---|
| Quản trị user/device enrolment, role grants, retention/policy | ✓ | ✗ | ✗ | ✗ | ✗ | Toàn hệ thống; không tự nâng quyền chính mình |
| `INCIDENT_CREATE`, `INCIDENT_TRANSITION` | ✓ | S | S | ✗ | ✗ | Trong building (SECOPS) / tầng (FM) được cấp — *thiết kế* |
| `ALERT_CREATE`, `ALERT_PUBLISH` | ✓ | S | S | ✗ | ✗ | **`ScopedRBAC.canPublish` ✅**; scope building/floor từ DB |
| `ALERT_UPDATE`, `ALERT_CANCEL` | ✓ | S | S | ✗ | ✗ | Phải đúng scope của alert đang sửa/hủy — *router kiểm tra* |
| `STATUS_SUBSCRIBE` (dashboard đọc) | ✓ | S | S | ✗ | ✗ | Đọc trong scope; Instructor/Observer chế độ demo chỉ đọc |
| `ACK_RECEIVED` | ✗ | ✗ | ✗ | ✗ | ✓ | Chỉ delivery của **chính thiết bị** đã xác thực |
| `ACK_USER` | ✗ | ✗ | ✗ | ✗ | ✓ | Xác nhận của con người qua phiên thiết bị đã xác thực (`userId` trong payload bị bỏ qua do shared lab secret; ghi riêng `userAcknowledged`) |
| `ACK_CANCEL` | ✗ | ✗ | ✗ | ✗ | ✓ | Xác nhận hủy tới đúng thiết bị |
| `SYNC_REQUEST` | ✗ | ✗ | ✗ | ✗ | ✓ | Chỉ trạng thái của chính thiết bị |
| `HEARTBEAT` | ✓ | ✓ | ✓ | ✗ | ✓ | Keepalive phiên đã xác thực |
| `AUTH_OPERATOR` | ✓ | ✓ | ✓ | ✓ | ✗ | Xác thực operator (Argon2id) |
| `AUTH_DEVICE` | ✗ | ✗ | ✗ | ✗ | ✓ | Xác thực thiết bị (Argon2id) |
| `HELLO`, `LOGOUT` | ✓ | ✓ | ✓ | ✓ | ✓ | Vòng đời phiên |

> **Trạng thái thực thi:** `MessageRouter` là auth gate duy nhất: từ chối mọi message ứng dụng trước `AUTH_*`, tách device/operator, gọi `ScopedRBAC.canPublish` với grant **nạp lại từ DB mỗi lệnh có quyền** (revoke có hiệu lực ngay). `RbacService` chỉ nạp grant `PUBLISH`. Ma trận trên là chính sách đã chạy end-to-end cùng chuỗi băm kiểm toán SHA-256 (`004_audit_hash_chain.sql`); riêng dual-approval vẫn là mở rộng thiết kế.

### 4.3. Quy tắc scope theo role (nguồn: DB `role_grants`)

| Role | Scope publish | Cơ chế |
|---|---|---|
| `SYSTEM_ADMIN` | Mọi building/floor/zone | `canPublish → true` |
| `SECURITY_OPERATOR` | Building được cấp (mọi tầng của building đó) | `Grants.coversBuilding(buildingId)`; grant có `floor_id=NULL` → toàn building |
| `FLOOR_MANAGER` | Chỉ tầng được cấp thuộc building được cấp | `Grants.coversFloor(buildingId, floorId)`; grant có `floor_id` cụ thể |
| `EMPLOYEE` | Không publish | `canPublish → false` |
| `DEVICE` | Không publish | `canPublish → false` |

- `Grants.none()` (rỗng) → mọi role scoped bị từ chối.
- `RbacService.canPublish` thay `floorId=null` bằng `BUILDING_WIDE_FLOOR="*"` (không khớp floor grant cụ thể) → chỉ SYSTEM_ADMIN hoặc grant toàn building mới qua.
- **Target snapshot** resolve từ DB (`TargetResolver.resolveBuilding/resolveFloor/resolveZone`), không từ payload client; tập target rỗng → `NO_TARGETS` (lỗi rõ, không phát thầm lặng).

---

## 5. Ánh xạ kiểm soát ↔ NFR/FR ↔ kiểm thử

| Kiểm soát | NFR/FR | Test (TEST-PLAN) | Chaos |
|---|---|---|---|
| TLS truststore verify, no trust-all | NFR-009, FR-001 | T-05, T-06 | C09 |
| RBAC scope mỗi lệnh, deny-by-default | NFR-008, FR-006 | T-07 | C08 |
| Target snapshot bất biến | FR-009 | T-08 | — |
| Argon2id, disabled account | FR-003 | T-06 | C09 |
| requestId idempotency | FR-016 | T-09, T-10 | C03 |
| Frame 64KiB + depth + strict parse | NFR-010, FR-002 | T-01..04 | C10 |
| Bounded queue + slow-client | NFR-011 | T-23 | C16, C04 |
| Session expiry / reconnect / tombstone | FR-004, FR-015, FR-017 | T-15..17 | C05, C12 |
| Mask secrets in logs | NFR-016 | T-28 | — |
| Sanitized errors | NFR-017 | T-01..04 (ERROR) | C10 |
| UDP spoof / multicast untrusted | FR-031, FR-032 | T-24, T-25 | C13, C14 |
| Audit append-only | FR-020 | T-07 (deny audited) | C08 |

---

## 6. Hướng dẫn Internal Root CA, Truststore & mTLS (`scripts/gen-server-cert.sh`)

> Mục đích: tạo **Internal Root CA** (`aegis-ca.p12`/`.crt`), chứng chỉ Primary/Standby (`eku=serverAuth,clientAuth`, `CN=AEGIS-BLD-A`), chứng chỉ client mTLS (`eku=clientAuth`) và truststore hợp nhất `aegis-truststore.p12`. **Chỉ dùng cho lab / LAN nội bộ.** Script chuẩn: `scripts/gen-server-cert.sh`.

### 6.1. Cách nhanh (Internal Root CA + Standby + Client mTLS)

```bash
cd <repo-root>   # thư mục gốc repo aegis-ebs
# 1) Sinh Internal Root CA + chứng chỉ Primary (CN=AEGIS-BLD-A, tự phát hiện IP LAN) + truststore
bash scripts/gen-server-cert.sh certs aegis-demo
# 2) Sinh thêm chứng chỉ cho node HA Standby (và/hoặc --extra-san dns:node1 cho Docker)
bash scripts/gen-server-cert.sh certs aegis-demo --node standby
# 3) Sinh thêm chứng chỉ client mTLS riêng cho thiết bị/RMI (chỉ eku=clientAuth)
bash scripts/gen-server-cert.sh certs aegis-demo --client-cert dev01
```

Sinh ra:
- `certs/aegis-ca.p12` & `certs/aegis-ca.crt` — **Internal Root CA** (RSA 2048, 1825 ngày, `CA:true`; Python `scripts/ebsp.py`, trình duyệt `--ws-tls`, và ESP32-S3 `gen_server_cert_h.py` ưu tiên dùng `aegis-ca.crt`);
- `certs/aegis-server.p12` / `.crt` — PKCS12 keystore Primary (`CN=AEGIS-BLD-A`, `eku=serverAuth,clientAuth`, SAN gồm `dns:AEGIS-BLD-A,dns:localhost,ip:127.0.0.1,ip:<lan-ip>` + chuỗi đầy đủ);
- `certs/aegis-standby.p12` / `.crt` — keystore node Standby (`eku=serverAuth,clientAuth`, cho Active-Standby HA `:9448` kể cả dưới `--require-mtls`);
- `certs/client-dev01.p12` / `.crt` — keystore client mTLS (`eku=clientAuth` thuần, bị JSSE từ chối nếu giả mạo làm server);
- `certs/aegis-truststore.p12` — PKCS12 truststore hợp nhất (alias `aegis-ca`, tin cậy đồng thời Primary, Standby và mọi chứng chỉ do Internal Root CA ký).

Thêm `--force` khi cần tái tạo lại toàn bộ keystore/CA; thêm `--extra-san dns:node1` hoặc `--extra-san ip:192.168.1.7` khi chạy cụm Docker hoặc đa subnet.

### 6.2. Kiểm tra truststore & EKU bằng `keytool`

```bash
keytool -list -v -keystore certs/aegis-truststore.p12 -storetype PKCS12 -storepass aegis-demo
# Kỳ vọng: alias aegis-ca (CN=AEGIS-EBS Internal Root CA, BasicConstraints CA:true)
keytool -list -v -keystore certs/aegis-server.p12 -storetype PKCS12 -storepass aegis-demo | grep -E "Owner|DNSName|IPAddress|ExtendedKeyUsages"
# Kỳ vọng: CN=AEGIS-BLD-A, ExtendedKeyUsages [serverAuth, clientAuth], SAN gồm AEGIS-BLD-A, localhost, 127.0.0.1, IP LAN
```

### 6.3. Cấu hình client & mTLS dùng truststore

`aegis.client.ClientConfig` ✅ hỗ trợ cả truststore lẫn client keystore (khi server bật `--require-mtls`):

```bash
java ... aegis.client.ClientApp \
  --host localhost --port 9443 \
  --device-id DEV-A-F07-C-01 --device-secret <credential> \
  --truststore certs/aegis-truststore.p12 --truststore-password aegis-demo \
  --client-keystore certs/client-dev01.p12 --client-keypass aegis-demo \
  --inbox aegis-client-inbox.db
```

Hoặc đặt biến môi trường `AEGIS_CLIENT_KEYSTORE=certs/client-dev01.p12` và `AEGIS_CLIENT_KEYPASS=aegis-demo` khi chạy `./run client`, `./run operator-ui`, `./run rmi`, hay `./run archive` (`AlertArchiveMain`).

> ⚠️ **Mật khẩu phải khớp.** Mặc định `ClientConfig.defaults()` là `truststore.p12` / `"changeit"`, trong khi script sinh cert dùng `"aegis-demo"`. `TlsSupport.createVerifiedSocket(...)` luôn bật kiểm tra `HTTPS` SAN.

### 6.4. Demo 2 máy LAN & cụm Docker (`--extra-san`)

- **2 máy LAN thật:** `scripts/gen-server-cert.sh` tự động phát hiện IP LAN hiện tại đưa vào SAN; chỉ cần chép `certs/aegis-truststore.p12` (chỉ chứa cert công khai của CA, không chứa private key) sang máy thứ 2. Nếu đổi mạng/subnet mới, chạy lại `bash scripts/gen-server-cert.sh certs aegis-demo --force --extra-san ip:<IP-mới>` hoặc thêm `--node standby`.
- **Cụm Docker (`docker-compose.yml`):** sinh cert kèm tên service Docker để khớp `HTTPS` SAN khi `node2` nối `node1:9448`:
```bash
bash scripts/gen-server-cert.sh certs aegis-demo --force --extra-san dns:node1
bash scripts/gen-server-cert.sh certs aegis-demo --node standby --extra-san dns:node2
```

### 6.5. Giới hạn của Internal Root CA nội bộ (BẮT BUỘC nêu khi bảo vệ)

1. **Không phải CA công cộng.** `aegis-ca.crt` không có sẵn trong trust store hệ điều hành/trình duyệt; hoạt động vì client chủ động nạp `aegis-truststore.p12` / `aegis-ca.crt` (khi bật `--ws-tls`, trình duyệt cũng cần tin cậy `aegis-ca.crt`).
2. **Không OCSP/CRL phân tán.** Thu hồi chứng chỉ thực hiện bằng xoay khóa/tái sinh CA hoặc vô hiệu hóa định danh (`ADMIN_DEVICE_TOGGLE`/`ADMIN_USER_TOGGLE`).
3. **Mật khẩu demo công khai ở chế độ mặc định.** `aegis-demo` và các secret seed mặc định chỉ dành cho lab; dùng `--unique-device-secrets` + `--require-mtls` + đổi mật khẩu keystore và chuyển sang KMS/HSM khi triển khai thật.
4. **Không thay thế hạ tầng PKI doanh nghiệp chuẩn hóa.** Đây là mô phỏng hoàn chỉnh chuỗi tin cậy Internal Root CA + mTLS + SAN verification để minh họa NFR-009 và chống T1/T2.

---

## 7. Checklist OWASP

Trạng thái: **Đạt** ✅ · **Một phần/demo** 🟡 · **Cần hardening (production gap)** 🔧 · **Chưa** ✗.

### 7.1. OWASP Authorization Cheat Sheet

| # | Khuyến nghị OWASP | Hiện trạng AEGIS | Trạng thái | Bằng chứng |
|---|---|---|---|---|
| A1 | Enforce least privilege (đặc quyền tối thiểu) | Role scoped; EMPLOYEE/DEVICE không publish; grant tối thiểu | ✅ | `ScopedRBAC`, `Grants` |
| A2 | Deny by default | `Grants.none()` → từ chối; role không khớp → false | ✅ | `ScopedRBAC.canPublish` |
| A3 | Kiểm tra phân quyền tại MỖI request/command | `MessageRouter.requireOperator`/`requireDevice` kiểm type theo role trước service | ✅ | `MessageRouter.java:293-319`; `ScopedRBACTest` |
| A4 | Chống leo thang ngang/dọc (horizontal/vertical) | Scope building/floor từ DB; không tự đổi quyền | ✅ | `RbacService.grantsFor`; router |
| A5 | Không tin client-supplied role/scope | Server suy scope từ DB, bỏ qua metadata client | ✅ | blueprint §7.2; `TargetResolver` |
| A6 | Ghi log vi phạm phân quyền (attributable) | Audit DENIED + actor/scope/correlationId | ✅ | `AuditService`; router ghi DENIED |
| A7 | Fail-safe khi kiểm tra lỗi (terminate safely) | `Objects.requireNonNull`; null grants → none | ✅ | `ScopedRBAC`, `Grants` |
| A8 | Test deny-by-default + abnormal conditions | `ScopedRBACTest` (T-07, C08) | ✅ | 76 test core |
| A9 | Tách authentication ≠ authorization | `AuthService` (identity) ≠ `RbacService` (scope) | ✅ | hai service riêng |

### 7.2. OWASP Session Management Cheat Sheet

| # | Khuyến nghị OWASP | Hiện trạng AEGIS | Trạng thái | Bằng chứng |
|---|---|---|---|---|
| S1 | Session ID entropy ≥ 64 bit, CSPRNG | UUIDv4 = 122-bit entropy (`SecureRandom`) | ✅ | `Json.uuid()` |
| S2 | Session ID length ≥ 128 bit, nội dung vô nghĩa | UUID 128-bit, không chứa PII | ✅ | `Json.uuid()` |
| S3 | Session ID không là bằng chứng phân quyền ngoài kết nối xác thực | Kiểm role/scope mỗi lệnh trên phiên | ✅ | PROTOCOL §7.4; router |
| S4 | Hết hạn idle + absolute | Heartbeat suspect (10s/3 miss) ✅ + **Operator absolute TTL 8h** (`--operator-ttl-ms`) ✅ + WebBridge Bearer 30m ✅ | ✅ | `ClientSession`, `SessionRegistry.sweep`, `WebBridgeServer` |
| S5 | Renew session ID khi đổi quyền / chống fixation | Reconnect tạo phiên mới; đổi quyền đọc DB mỗi lệnh; renew tại chỗ chưa có | 🟡 🔧 | UC-03; `MessageRouter` |
| S6 | Thu hồi phiên (logout/revoke) | `LOGOUT`, `/api/operator/logout`, `/api/admin/logout`, `closeUser`/`closeDevice` (3,5 ms) | ✅ | `SessionRegistry`, `WebBridgeServer` |
| S7 | Bảo vệ session store khỏi lộ | Phiên trong RAM server; không persist raw token | ✅ | `SessionRegistry` (ConcurrentHashMap) |
| S8 | Không lộ session ID qua URL/log | sessionId không log; kênh TLS | 🟡 🔧 | masking filter §3.8 |
| S9 | TLS bảo vệ kênh trao đổi session | TLS 9443, truststore verify | ✅ | `TlsSupport`; NFR-009 |

### 7.3. OWASP Password Storage Cheat Sheet

| # | Khuyến nghị OWASP | Hiện trạng AEGIS | Trạng thái | Bằng chứng |
|---|---|---|---|---|
| P1 | Không lưu plaintext | Chỉ lưu Argon2id hash | ✅ | `users.password_hash`, `devices.credential_hash` |
| P2 | Dùng Argon2id (memory-hard) | `Argon2Factory.Argon2Types.ARGON2id` | ✅ | `Argon2idHasher` |
| P3 | Tham số tối thiểu m=19 MiB, t=2, p=1 | **Mặc định m=19 MiB (`19456 KiB`), t=2, p=1** (đạt chuẩn OWASP RFC 9106) | ✅ | `ServerConfig`, `Tier2SecurityAndFeaturesTest` |
| P4 | Salt duy nhất mỗi mật khẩu | Argon2id tự sinh salt nhúng `$argon2id$` | ✅ | `Argon2idHasher.hash` |
| P5 | Không dùng hash nhanh (SHA-256) cho mật khẩu | SHA-256 chỉ cho payload_hash idempotency | ✅ | `AlertService.sha256` (không phải password) |
| P6 | Wipe secret khỏi bộ nhớ | `wipeArray(char[])` trong finally | ✅ | `Argon2idHasher` |
| P7 | Verify an toàn, không crash với hash lỗi | `$argon2id$` prefix check; malformed → false | ✅ | `Argon2idHasher.verify` |
| P8 | Pepper (defense-in-depth, tùy chọn) | Chưa dùng | ✗ | khuyến nghị thêm khóa ngoài DB |
| P9 | Rotate/revoke credential | `enabled=0` chặn auth; rotate qua cập nhật hash | ✅ 🟡 | `AuthService`; FR-003 |
| P10 | Không log mật khẩu | Không log credential; wipe | ✅ 🟡 | §3.8; T-28 |

---

## 8. Hạn chế bảo mật & việc chưa hoàn thiện (trung thực)

1. 🔧 **Quota frame/giây ở tầng wire chưa có.** Đã có: auth gate, pre-auth TTL, `maxConnections` (512 TLS / 8 HA), `RATE_LIMITED` cho đăng nhập sai theo IP (`AuthRateLimiter` trên cả `:9443` và `:9448`), giới hạn header WS và kích thước frame 64 KiB.
2. ✅ **Hết hạn phiên tuyệt đối (Operator absolute TTL 8 giờ + `SESSION_TTL_EXPIRED`)**, **Operator/Admin Bearer token lưu RAM + logout tức thì**, **OWASP Argon2id 19 MiB mặc định**, **Chuỗi băm SHA-256 kiểm toán (`004` + `./run verify-audit`)**, **CAP 1.2 XML-DSig**, **Internal Root CA + `HTTPS` SAN (kể cả `LoopbackEbspClient`) + strict ESP32 `SERVER_HELLO` `nonce`/`serverId` + `--require-mtls` + `--ws-tls`**, **HA `haEpoch` đơn điệu bền vững + PostgreSQL `pg_try_advisory_lock` leader fencing**, **TLS RMI (`:9446`) + TLS AlertArchive (`:9449`, ép loopback+mTLS dưới `--require-mtls`)** và **ngân sách khung `ADMIN_QUERY` `<= 50 KiB`** đều đã hiện thực và kiểm chứng (**695/695 test PASS**: `609 Java` + `61 Dashboard` + `25 Python`, cùng **12/12 kiểm chứng phần cứng ESP32-S3 H01–H12 + HA failover vật lý PASS**, peer-review PASS 0 lỗi mở).
3. 🟡 **Chưa có masking filter log tập trung**; việc không lộ secret dựa vào kỷ luật call-site + scrub lỗi trong `WebBridgeServer` + T-28 scan.
4. 🟡 **Mật khẩu demo công khai ở chế độ chạy nhanh** (dù đã có `--unique-device-secrets` tạo secret riêng `0600` và `--require-mtls`) → production cần KMS/HSM và đổi toàn bộ mật khẩu mặc định.
5. 🔧 **Dual-approval, pepper ngoài DB, xoay vòng tự động khóa ký Ed25519 và neo `headHash` audit ra kho bất biến ngoài hệ thống** chưa hiện thực.
6. **Internal Root CA tự quản lý** không phải CA công cộng, không có OCSP/CRL phân tán (thu hồi bằng cập nhật truststore/keystore); với `--ws-tls`, trình duyệt cần tin cậy `certs/aegis-ca.crt`.
7. **RPO ở chế độ SQLite HA:** Active-Standby HA trên SQLite WAL sao chép snapshot `VACUUM INTO` định kỳ/theo sự kiện (chế độ Hybrid `--db-type postgres` dùng chung DB vừa loại bỏ cửa sổ RPO này vừa chống split-brain bằng `pg_try_advisory_lock` + `haEpoch` đơn điệu bền vững).
8. **Không phải hệ thống an toàn sinh mạng được chứng nhận**; mọi kịch bản là SIMULATION/TRAINING.

---

## 9. Tài liệu tham khảo

1. `docs/plan/AEGIS_MASTER_BLUEPRINT.md` — §9 (Security & privacy), §7 (EBSP/2.0), §3 (NFR-008..018), §5 (invariants), §6 (architecture), §12 (chaos), §16 (Q&A).
2. `docs/design/PROTOCOL.md` — EBSP/2.0 wire contract (framing, envelope, idempotency, message catalog, TLS primary / multicast advisory).
3. OWASP **Authorization** Cheat Sheet — https://cheatsheetseries.owasp.org/cheatsheets/Authorization_Cheat_Sheet.html
4. OWASP **Session Management** Cheat Sheet — https://cheatsheetseries.owasp.org/cheatsheets/Session_Management_Cheat_Sheet.html
5. OWASP **Password Storage** Cheat Sheet — https://cheatsheetseries.owasp.org/cheatsheets/Password_Storage_Cheat_Sheet.html
6. IETF **RFC 9106** — Argon2 Inputs and Outputs (tham số Argon2id).
7. IETF **RFC 8085** — UDP Usage Guidelines (multicast/discovery không tin cậy).
8. Oracle Java SE — `SSLSocket` / `SSLServerSocket` / `TrustManagerFactory` / `KeyStore`.
9. OASIS **CAP 1.2** — xuất XML qua `/cap/*`, validate bằng `CAP-v1.2.xsd` chính thức trong `CapXmlTest`; severity/urgency/certainty tách biệt priority broadcast. IETF **RFC 8032** — Ed25519 (ký hint multicast).
10. Mã nguồn đối chiếu: `aegis.protocol.{Protocol,FrameCodecImpl,Role,MessageType,Priority}`, `aegis.core.{ScopedRBAC,Grants,AckLedger,DedupIndex,RetryPolicy,PriorityScheduler,TargetResolver}`, `aegis.server.{AuthService,Argon2idHasher,RbacService,SessionRegistry,ClientSession,BoundedWriterQueue,FanoutEngine,AlertService,AuditService,ServerStore}`, `aegis.client.{TlsSupport,ClientConfig,InboxStore}`, `aegis-network-lab` (lab-guide.md), `scripts/gen-server-cert.sh`.
