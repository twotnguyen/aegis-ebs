# Kiến trúc hệ thống AEGIS-EBS

**Loại tài liệu:** Mô tả kiến trúc phần mềm (Software Architecture Description) — đồ án capstone CMP180.

**Tình trạng:** Tài liệu mô tả thiết kế đã được phê duyệt trong blueprint và ánh xạ vào mã nguồn hiện hành của repository `aegis-ebs`. Hệ thống phục vụ nghiên cứu, mô phỏng và huấn luyện học thuật (**SIMULATION / TRAINING**); không thay thế hệ thống báo cháy, sơ tán hay cảnh báo an toàn sinh mạng.

**Nguồn chính:**

- `docs/plan/AEGIS_MASTER_BLUEPRINT.md` — §5 (máy trạng thái và bất biến), §6 (kiến trúc vật lý / logic / triển khai), §7 (giao thức EBSP/2.0), §8 (kiến trúc dữ liệu).
- Mã nguồn các module: `aegis-protocol`, `aegis-core`, `aegis-persistence`, `aegis-server`, `aegis-client`, `aegis-network-lab`, `aegis-simulator`, `aegis-dashboard`.
- Schema chuẩn 26 bảng đồng nhất hai dialect: SQLite WAL (`aegis-persistence/src/main/resources/db/001..004`, gồm `004_audit_hash_chain.sql`) và PostgreSQL (`aegis-persistence/src/main/resources/db/pg/001..004`) — giữ nguyên đúng **26 bảng**, đặc tả chi tiết trong [`docs/design/ERD.md`](ERD.md) và [`docs/adr/0003-tier2-ha-hybrid-trust-audit.md`](../adr/0003-tier2-ha-hybrid-trust-audit.md).
- Tài liệu liên quan: [`docs/design/PROTOCOL.md`](PROTOCOL.md) (wire contract EBSP/2.0), `aegis-dashboard/docs/status-contract.md` (hợp đồng feed trạng thái `status/1`).

---

## 1. Tổng quan và nguyên tắc kiến trúc

AEGIS-EBS là nền tảng **chỉ huy sự cố (incident command) + phân phối cảnh báo tin cậy (reliable distribution) + bản sao số (digital twin) + phòng thí nghiệm lỗi mạng có quan sát (observable network fault lab)**, được xây dựng theo kiểu **modular monolith** bằng Java. Trục đánh giá của môn CMP180 là **tự xây dựng giao thức tầng ứng dụng trên TCP/UDP** (Socket/ServerSocket, DatagramSocket, MulticastSocket); hệ thống không sử dụng cloud push hay message broker làm kênh truyền tải chính.

Các nguyên tắc kiến trúc xuyên suốt:

1. **Tách biệt bốn mặt phẳng (four planes):** command, delivery, persistence–observability, discovery–experiment (§2). Mỗi mặt phẳng có trách nhiệm, ranh giới tin cậy và cơ chế bảo vệ riêng.
2. **Kiến trúc 2A + Hybrid (Edge mặc định + Enterprise HA tùy chọn):** mặc định chạy tức thì bằng **SQLite WAL** không cần Docker, hỗ trợ **Active-Standby HA 2 node** bằng giao thức Java TLS Socket tự cài đặt trên cổng `:9448` (`HaReplicationServer` / `HaStandbyAgent`, `VACUUM INTO` snapshot nguyên tử + SHA-256, chuyển đổi vai trò đo thật **1,99 s** thường / **2,39 s** mTLS; trên phần cứng vật lý ESP32-S3 Standby thăng cấp **2.910,4 ms**, ESP32 `ONLINE` **3.630,7 ms**, `SYNC_RESULT` **3.834,2 ms**; xuyên máy Mac→Windows **9,998 s**, `402/402 VALID`, `0` mất tin), chống split-brain bằng **`haEpoch` đơn điệu bền vững** (`1 → 2 → 3`, lưu trong payload audit `HA_PROMOTED`, truyền trên `HA_AUTH_OK`/`HA_HEARTBEAT`/`HA_SNAPSHOT`, công bố trên `/healthz` và `/api/health`, từ chối heartbeat/auth epoch cũ) và **Shared-PostgreSQL leader fencing** (`pg_try_advisory_lock(hashtext('aegis_ha_leader:' || ?))` trên kết nối keeper riêng có `tcpKeepAlive=true`, trạng thái theo dõi qua `AegisServer.haFenced()`); đồng thời hỗ trợ **PostgreSQL 18.3 + HikariCP** (`--db-type postgres`, cùng đúng 26 bảng `db/001..004` == `db/pg/001..004`, `docker-compose.yml` tùy chọn) khi cần triển khai cụm dùng chung DB.
3. **Durable-first (transactional outbox) & Chuỗi băm kiểm toán:** mọi trạng thái alert / target / delivery phải được commit vào DB (`SQLite WAL` hoặc `PostgreSQL`) **trước khi** xếp hàng phát ra mạng; hàng đợi dispatch bền vững chính là bảng `deliveries` (§6). Mọi bản ghi `audit_events` nối chuỗi băm **SHA-256** (`004_audit_hash_chain.sql`, mã hóa độ dài `<len>:<val>;` / `null;`, chỉ mục `UNIQUE idx_audit_events_seq_no`) kiểm định qua `./run verify-audit`.
4. **TCP/TLS xác thực qua Internal Root CA là kênh tin cậy duy nhất.** `scripts/gen-server-cert.sh` tạo **Internal Root CA** (`aegis-ca.p12`/`.crt`) ký chứng chỉ Primary/Standby (`eku=serverAuth,clientAuth`, `CN=AEGIS-BLD-A`) và client mTLS (`eku=clientAuth`); mọi client Java mở socket qua `TlsSupport.createVerifiedSocket` (`HTTPS` SAN + `SERVER_HELLO` `nonce`/`serverId`), `LoopbackEbspClient` cũng bật `HTTPS` endpoint identification trên socket TLS loopback, và firmware ESP32-S3 (`ebsp_client.cpp`, ghim `certs/aegis-ca.crt`) kiểm chặt `SERVER_HELLO` `nonce`/`serverId` dạng chuỗi bắt buộc (bỏ mọi nhánh bỏ qua `!isNull()`, từ chối bằng `LinkResult::BadCert`). UDP discovery và multicast hint là nguồn **không xác thực**, chỉ mang tính gợi ý (advisory); client chỉ hiển thị cảnh báo sau khi xác minh qua phiên TLS đã xác thực. Hỗ trợ tùy chọn `--ws-tls` (`wss://`) và `--require-mtls`.
5. **Tài nguyên bị chặn (bounded) ở mọi tầng:** frame tối đa 64 KiB, hàng đợi writer mỗi phiên 256 phần tử, thread pool bị chặn, giao dịch DB ngắn, retention có giới hạn — không cấp phát bộ nhớ không giới hạn từ dữ liệu dị dạng.
6. **Hợp đồng dùng chung bất biến:** `aegis-protocol` (EBSP/2.0) và schema 26 bảng là nền tảng chung của mọi module; thay đổi wire contract đòi hỏi tăng phiên bản, thay đổi schema đòi hỏi migration additive.

### 1.1 Bản đồ module hiện hành

Blueprint §6.3 đề xuất cây package tham chiếu; repository hiện thực gộp một số module đề xuất vào `aegis-core` (logic thuần) và `aegis-server` (dịch vụ ứng dụng), và hiện thực dashboard bằng web + Three.js thay cho JavaFX thuần:

| Module | Công nghệ | Trách nhiệm chính |
|---|---|---|
| `aegis-protocol` | Java, Jackson | Hợp đồng wire EBSP/2.0: `FrameCodec`, `Envelope`, `MessageType`, `Priority`, `Role`; framing length-prefix, validation. |
| `aegis-core` | Java (thuần, không I/O) | Logic dùng chung hai phía server/client: `ScopedRBAC`, `TargetResolver`, `PriorityScheduler`, `RetryPolicy`, `DedupIndex`, `AckLedger`, `Grants`. |
| `aegis-persistence` | Java, sqlite-jdbc, PostgreSQL JDBC, HikariCP | `Db` (Hybrid: SQLite WAL mặc định + PostgreSQL HikariCP tùy chọn), `MigrationRunner` (`001..004` + `db/pg/001..004`, đúng 26 bảng), `AuditRepo` (chuỗi băm SHA-256 length-prefixed + `verifyChain()`), `DeliveryRepo.recordAttemptAndMarkSent` nguyên tử, `TransactionalPublisher`, `RecoveryScanner`, `DeliveryEnqueuer`. |
| `aegis-server` | Java, SLF4J/Logback, Argon2-jvm (19 MiB) | Gateway TLS (tùy chọn `--require-mtls`), `MessageRouter` (ngân sách UTF-8 payload mảng `<= 50 KiB` cho `ADMIN_QUERY(DEVICES)` + đếm `totalCount`/`truncated`/`query`/`floorNumber` + sắp xếp online/disabled-first), `ClientSession` (Operator absolute TTL 8h, audit `SESSION_TTL_EXPIRED`), `SessionRegistry` (`closeDevice`/`closeUser`), `BoundedWriterQueue`, **Sharded `FanoutEngine`** (4 worker theo `deviceId`), `HaReplicationServer` (`:9448`) & `HaStandbyAgent` (Active-Standby HA chống split-brain với `haEpoch` đơn điệu bền vững + PostgreSQL `pg_try_advisory_lock` leader fencing), `AegisServer.isVirtualOrIgnoredInterface` (lọc `br-`/`veth`/`virbr`/`podman`/`cni`/`flannel` cùng `utun`/`bridge`/`vmnet`/`docker`/`virtual`), `AuthService`/`RbacService`, `AlertService`, `IncidentService`, `SyncService`, `AuditService` + `AuditVerifyMain` (`-h`/`--help`), `MetricsRegistry`, `StatusFeedServer` (`ws://` / `--ws-tls` `wss://`, Origin chặt), `WebBridgeServer` (`:9445`, Operator/Admin Bearer token lưu RAM, `POST /api/operator/login`, `POST /api/admin/login`, `POST /api/admin/logout`, `GET /api/admin/devices`, `GET /api/admin/audit/verify`, `GET /api/health`, `LoopbackEbspClient` bật `HTTPS` endpoint ID), `JavaFleetManager`, `HttpApiServer` + `CapXml` (W3C Enveloped CAP 1.2 XML-DSig, Prometheus), `EbsStatsServer` + `RmiStatsMain` (TLS RMI `:9446` + JEP 290 server/registry/client + `--rmi-token`/mTLS + `-h`/`--help`), `AlertArchiveMain` (TLS `:9449`, hỗ trợ `--client-keystore`/`--client-keypass` + `-h`/`--help`). |
| `aegis-client` | Java, JavaFX, sqlite-jdbc | `AlertClientEngine` (headless engine + SOS + HA failover reconnect), `InboxStore`, `ClientApp` (`PopupActionController` không deadlock AWT, đa chu kỳ ACK), `OperatorSession` & `OperatorApp` (3 tab + tìm kiếm thiết bị), `OperatorCli`, `TlsSupport` (`createVerifiedSocket` ép `HTTPS` SAN + tùy chọn mTLS client keystore + bắt buộc khớp `SERVER_HELLO` `nonce`/`serverId`), `MulticastWakeup`. |
| `aegis-simulator` | Java | Tác nhân thiết bị headless số lượng lớn (kiểm chứng thực **500 client** = 500/500 ACK, 0 retry; chấp nhận 1–1000) + fault injection, chạy ở chế độ simulation tường minh. |
| `aegis-network-lab` | Java | UDP discovery (`DiscoveryServer`/`DiscoveryClient.discoverTrusted()`), scoped multicast/unicast hint + benchmark `MULTICAST_HINT_PLUS_TLS_SYNC` so sánh minh bạch với `TCP_SCOPED_FANOUT` cùng phạm vi và `full100` không lọc, TLS lab, `HintSigner` (Ed25519 kèm `floorNumber`/`zoneCode`), `AlertArchive` (Bài 6, TLS `:9449`, virtual thread có chặn + JEP 290; dưới `--require-mtls` + `--lan-status` ép loopback-only + `setNeedClientAuth(true)`). |
| `aegis-dashboard` | Node, Vite 8.3.8, Three.js | Digital twin web 3D (**Eco GPU Mode** tự điều tiết 0/2/10/30/60 FPS & `pixelRatio ≤ 1.5`, đỏ nhấp nháy + beacon, tooltip 40 phòng, click phòng 3D), **7 tab** (`Twin · Incidents · Chaos · Reports · Funnel · Operator · Admin`), Command Center v2 (Operator/Admin Bearer token in-memory, Admin search/floor filter/logout, nút kiểm định Audit Hash-Chain, bộ lọc `#admin-audit-action` gồm đầy đủ `HA_PROMOTED`, `RECOVERY`, `SESSION_TTL_EXPIRED`, health badges HA/DB/mTLS), 100% VI/EN (**61/61 test PASS** + Vite build OK); không phải backend thứ hai. |

Quan hệ phụ thuộc Maven: `protocol ← core ← {persistence, server, client, simulator}`; `server ← {protocol, core, persistence}`; `network-lab ← protocol`; `{server, client} ← network-lab` (discovery, multicast, chữ ký hint). Dashboard độc lập (Node), chỉ giao tiếp qua WebSocket `status/1`.

---

## 2. Mô hình bốn mặt phẳng (blueprint §6.1)

### 2.1 Command plane — mặt phẳng lệnh

Chịu trách nhiệm **điều khiển và quản trị có thẩm quyền**: đăng nhập operator, xác thực danh tính và phạm vi (scope), tạo / chuyển trạng thái incident, tạo / phát / cập nhật / hủy alert, điểm danh (`ALERT_STATUS`), tải mẫu SOP (`TEMPLATE_LIST`) và toàn bộ thao tác quản trị (`ADMIN_GRANT_*`, `ADMIN_QUERY`, `ADMIN_DEVICE_ENROLL`, `ADMIN_DEVICE_TOGGLE`, `ADMIN_USER_TOGGLE`). Mọi lệnh đi qua duy nhất EBSP/2.0 trên TLS `:9443` (ADR 0001) từ cả JavaFX `OperatorApp` lẫn Web Command Center (qua cầu nối Java `WebBridgeServer :9445`) và được trả lời bằng `COMMAND_RESULT` với mã lỗi typed.

Hiện thực: `AuthService` + `RbacService` (server) gọi `ScopedRBAC` (core); `IncidentService` quản lý vòng đời incident; `AlertService` điều phối publish/update/cancel trên `TransactionalPublisher`; `AdminService` quản trị grant/enroll/toggle. **RBAC được thực thi trước khi dịch vụ alert chạy**; scope target suy ra từ DB (`TargetResolver`), không bao giờ từ metadata role/floor do client gửi lên. Lệnh ngoài phạm vi hoặc sai quyền bị từ chối bằng `FORBIDDEN` và ghi audit; khóa user/device gọi `SessionRegistry.closeUser()` / `closeDevice()` ngắt socket TLS ngay lập tức.

### 2.2 Delivery plane — mặt phẳng phân phối

Chịu trách nhiệm **phân phối tin cậy** tới các phiên thiết bị đã xác thực: quản lý phiên (`SessionRegistry`), fanout theo ưu tiên (`FanoutEngine` + `PriorityScheduler`), hàng đợi writer bị chặn mỗi phiên (`BoundedWriterQueue`), retry có backoff (`RetryPolicy`), tiếp nhận ACK và đồng bộ lại sau reconnect (`SyncService`). Mỗi thiết bị đích có đúng một bản ghi `deliveries` cho mỗi bộ `(alertId, revision, deviceId)`; mỗi lần thử truyền dùng `messageId` mới nhưng giữ nguyên `deliveryId` logic.

### 2.3 Persistence & Observability plane — mặt phẳng lưu trữ và quan sát

Chịu trách nhiệm **nguồn sự thật bền vững và đo lường**: SQLite WAL (26 bảng), publish nguyên tử (`TransactionalPublisher`), khôi phục sau crash (`RecoveryScanner`), audit append-only (`AuditService`), nhật ký sự kiện incident (`incident_events`) cho replay chỉ đọc, metrics (`MetricsRegistry`) và cầu nối feed trạng thái dashboard (`StatusNotifier` → `StatusFeedService`, WebSocket `status/1`). Điểm nghẽn một writer của SQLite được thừa nhận và giảm thiểu bằng giao dịch ngắn, `busy_timeout` và pool worker bị chặn (§5.5).

### 2.4 Discovery & Experiment plane — mặt phẳng khám phá và thực nghiệm

Chịu trách nhiệm **khám phá server và thực nghiệm mạng có kiểm soát** trên LAN demo cô lập: UDP `DISCOVER_EBS` cổng 9999 (nonce, protocolVersion, clientType; phản hồi chứa serverId, host, tlsPort, nonce echo) và multicast `ALERT_HINT` tới nhóm `239.10.10.10:9998` (nhóm administratively-scoped). Server bật cả hai mặc định (`ServerMain`; tắt bằng `--no-multicast`/`--no-discovery`) và phát đúng 1 hint cho mỗi lần publish/update. Cả hai đều **không được tin cậy**: hint được ký Ed25519 và chỉ kích hoạt `SYNC_REQUEST` qua TLS; client luôn xác minh danh tính server bằng truststore trước khi xác thực. Chaos lab (drop/delay ACK, duplicate, force disconnect, reorder ở tầng mô phỏng message, restart server) chạy qua simulator và các adapter của gateway, có seed để tái lập deterministically.

### 2.5 Sơ đồ tổng hợp bốn mặt phẳng

```mermaid
flowchart TB
  subgraph CP["Command plane — mặt phẳng lệnh"]
    OP["Operator JavaFX / UI lệnh"]
    AUTH["AuthService + RbacService + ScopedRBAC"]
    INC["IncidentService — vòng đời incident"]
    ALS["AlertService — create / publish / update / cancel"]
    OP -->|"AUTH_OPERATOR, INCIDENT_*, ALERT_*"| AUTH
    AUTH --> INC
    AUTH --> ALS
  end

  subgraph DP["Delivery plane — mặt phẳng phân phối"]
    REG["SessionRegistry — phiên TLS + heartbeat"]
    FAN["FanoutEngine + PriorityScheduler"]
    BQ["BoundedWriterQueue mỗi phiên — 256"]
    RET["RetryPolicy + bộ hẹn giờ ScheduledExecutorService"]
    RET --> FAN
    FAN --> BQ
  end

  subgraph PO["Persistence & Observability plane"]
    TP["TransactionalPublisher — BEGIN IMMEDIATE … COMMIT"]
    DBX["SQLite WAL — 26 bảng"]
    REC["RecoveryScanner — dựng lại lịch sau crash"]
    AUD["AuditService + incident_events"]
    MET["MetricsRegistry + StatusFeedService"]
    TP --> DBX
    REC --> DBX
    AUD --> DBX
    MET --> DBX
  end

  subgraph DE["Discovery & Experiment plane — không tin cậy"]
    UDP["UDP DISCOVER_EBS :9999"]
    MC["Multicast ALERT_HINT 239.10.10.10:9998"]
    CHAOS["Chaos lab + aegis-simulator — tiêm lỗi có seed"]
  end

  DEV["Floor agents / device clients / simulator"]
  DASH["Dashboard web + Three.js"]

  ALS --> TP
  TP -->|"DeliveryEnqueuer — CHỈ sau COMMIT"| FAN
  REG --> FAN
  BQ -->|"ALERT_PUSH / CANCEL_PUSH — EBSP TLS :9443"| DEV
  DEV -->|"ACK_RECEIVED / ACK_USER / HEARTBEAT / SYNC_REQUEST"| REG
  REC -->|"recoverEnqueue khi khởi động"| FAN
  FAN --> MET
  MET -->|"WebSocket status/1 :9444"| DASH
  UDP -.->|"hint server — phải xác minh lại TLS"| DEV
  MC -.->|"hint advisory — kích hoạt SYNC_REQUEST"| DEV
  CHAOS -.->|"drop / delay / disconnect / reorder"| DP
```

---

## 3. Mô hình triển khai (blueprint §6.2)

### 3.1 Sơ đồ triển khai

```mermaid
flowchart LR
  subgraph LAN["LAN demo cô lập — SIMULATION / TRAINING"]
    OPJ["Operator JavaFX<br/>(command center)"]
    FA["Floor agents ×N<br/>(device client)"]
    SIM["aegis-simulator<br/>100–500 headless agents"]
    DASH["Dashboard web + Three.js<br/>(Vite dev :5173)"]
    SRV["Java AEGIS Server<br/>gateway EBSP/2.0"]
    DBF["SQLite WAL<br/>aegis.db — 26 bảng"]
    OPJ -->|"EBSP/2.0 — TLS :9443"| SRV
    FA -->|"EBSP/2.0 — TLS :9443"| SRV
    SIM -->|"EBSP/2.0 — TLS :9443<br/>credential simulation"| SRV
    DASH -->|"WebSocket status/1 :9444"| SRV
    SRV -->|"JDBC — WAL, foreign_keys=ON"| DBF
    FA -.->|"UDP :9999 — DISCOVER_EBS"| SRV
    SRV -.->|"Multicast 239.10.10.10:9998 — ALERT_HINT"| FA
    SRV -.->|"Multicast — ALERT_HINT"| SIM
  end
```

### 3.2 Bảng cổng và kênh truyền

| Cổng | Vận chuyển | Mục đích | Mức tin cậy |
|---|---|---|---|
| 9443 | TCP + TLS 1.3/1.2 | EBSP/2.0: handshake (`HELLO`/`SERVER_HELLO` `nonce`+`serverId`), lệnh operator/admin, `ALERT_PUSH`/`CANCEL_PUSH`, ACK, SYNC, HEARTBEAT, `DEVICE_SOS` | Xác thực qua **Internal Root CA** (`aegis-truststore.p12`, `HTTPS` SAN) + credential Argon2id 19 MiB; tùy chọn `--require-mtls`; kênh chính duy nhất |
| 9444 | TCP + WebSocket (`ws://` hoặc `--ws-tls` `wss://`) | Feed `status/1` cho dashboard: `STATUS_SNAPSHOT` / `STATUS_DELTA` | Chỉ đọc, loopback mặc định (`--lan-status` mở LAN); kiểm `Origin` chặt (lowercase, từ chối `Origin:` rỗng bằng `403`, chỉ thêm dev origin khi chưa cấu hình `--bridge-origins`) |
| 9445 | TCP + HTTP (loopback) | Cầu nối Java tích hợp sẵn **`WebBridgeServer`** (`aegis-server`, không dùng cầu nối Python) cho tab Operator/Admin: **Operator/Admin Bearer** lưu RAM (`POST /api/operator/login`, `POST /api/admin/login`, `POST /api/admin/logout`), `GET /api/admin/devices` (`query`/`floor`/`onlyEnabled`/`totalCount`), `GET /api/admin/audit/verify`, `GET /api/health` (`haRole`, `haEpoch`, `dbDialect`, `wsTls`, `mtlsRequired`, `auditHeadHash`), chuyển lệnh qua `LoopbackEbspClient` TLS `:9443` (bật `HTTPS` endpoint identification + hỗ trợ mTLS) | Chỉ nghe `127.0.0.1`; kiểm `Origin` chặt (`403` nguồn lạ/rỗng); xác thực/RBAC thực thi tại TLS `:9443` |
| 9446 | TCP + **TLS**, Java RMI (loopback) | `EbsStatsService` / `EbsStatsServer` chỉ đọc (`rmi+tls://127.0.0.1:9446/EbsStats`) — Bài 9 (`RmiStatsMain` hỗ trợ `-h`/`--help`) | Chỉ `127.0.0.1`; **TLS bắt buộc**, JEP 290 `ObjectInputFilter` cả **server + registry + client**, tùy chọn `--rmi-token` và `--require-mtls` (`--client-keystore`) |
| 9447 | TCP + HTTP | `/cap/active` (Atom), `/cap/{id}.xml` (CAP 1.2 ký **W3C Enveloped XML-DSig RSA-SHA256**), `/metrics` (Prometheus), `/healthz` (`status`, `role`, `db`, `haEpoch`, `lastSyncAt?`) | Chỉ đọc, loopback mặc định (`--lan-status` mở LAN); GET/HEAD |
| **9448** | **TCP + TLS** | **Active-Standby HA replication** (`HaReplicationServer` ↔ `HaStandbyAgent`): `HA_AUTH`/`HA_AUTH_OK` + `VACUUM INTO` snapshot (`HA_SNAPSHOT`) + `HA_HEARTBEAT` mang **`haEpoch` đơn điệu bền vững** (`1 → 2 → 3`) | Internal Root CA + `HA_AUTH` secret + `AuthRateLimiter` + `MAX_HA_CONNECTIONS=8` + từ chối heartbeat/auth epoch cũ + PostgreSQL `pg_try_advisory_lock` leader fencing + tùy chọn `--require-mtls`; chỉ mở khi `--ha-role primary` |
| **9449** | **TCP + TLS** | **`AlertArchive` TLS** (Bài 6, `ObjectOutputStream`/`ObjectInputStream` đọc qua `./run archive`; `AlertArchiveMain` hỗ trợ `-h`/`--help` và `--client-keystore`/`--client-keypass` / `AEGIS_CLIENT_KEYSTORE`/`PASS`) | Loopback mặc định (`--lan-status` mở LAN); **khi bật `--require-mtls` (+ `--lan-status`), ép bind loopback-only + `setNeedClientAuth(true)`**; TLS ghim CA + bounded virtual threads (`Semaphore(16)`, `10 s` timeout) + JEP 290 `ObjectInputFilter` |
| 9999 | UDP | `DISCOVER_EBS` / phản hồi discovery (`serverId`, `host`, `tlsPort`, `nonce` echo) | Không tin cậy; client bắt buộc xác minh lại qua TLS `HTTPS` SAN + `CN==serverId` + `SERVER_HELLO` `nonce` |
| 9998 | UDP multicast, nhóm `239.10.10.10` (TTL 1) | `ALERT_HINT {alertId, revision, serverId, issuedAt, sig, floorNumber?, zoneCode?}` | Không tin cậy; chữ ký Ed25519 bao phủ phạm vi; lọc ngoài phạm vi trước khi SYNC (**`scoped10` giảm −84,8% frame / −85,5% byte so với pull không lọc `full100` nhưng tăng +150,0% frame / +59,5% byte so với `TCP_SCOPED_FANOUT` cùng phạm vi; `full100` tăng +106,3% frame / +38,0% byte so với `TCP_FANOUT`; riêng datagram hint-only trên `en0` giảm −87,5% gói / −97,8% byte**) |
| 5173 | TCP + HTTP | Vite dev server của dashboard (chỉ môi trường phát triển) | Không phải kênh nghiệp vụ |

Cấu hình mặc định của server (`ServerConfig`): `tlsPort=9443`, `wsPort=9444`, `bridgePort=9445`, `rmiPort=9446`, `httpPort=9447`, `haPort=9448` (khi `--ha-role primary`), `archivePort=9449` (trong `ServerMain`), `buildingId="AEGIS-BLD-A"`, tối đa 512 kết nối TLS, phiên chưa xác thực đóng sau 10 s, heartbeat 10 s / suspect sau 3 lần lỡ, **Operator absolute session TTL 8 giờ** (`--operator-ttl-ms 28800000`), retry nền 3 s tối đa 3 lần, hàng đợi writer 256, **Sharded `FanoutEngine` 4 worker** (`--fanout-workers 4`), gom batch status 500 ms, **OWASP Argon2id 19 MiB** (`iterations=2, memory=19456 KiB, parallelism=1`), `haFailoverMs=4000`, `dbDialect=SQLITE` (tùy chọn `--db-type postgres --pg-url ... --pg-pool-size 16`). Cổng có thể đặt 0 (ephemeral) trong kiểm thử.

### 3.3 Ghi chú triển khai

- **Hai chế độ lưu trữ & Active-Standby HA chống split-brain (2A + Hybrid):**
  - **Edge mặc định (zero-Docker):** `aegis.db` (SQLite WAL, 26 bảng) chạy tức thì bằng `./run`; chạy cặp HA 2 tiến trình với `./run ha-primary` (`:9448`) và `./run ha-standby <host>:9448`. Khi Primary chết (`kill -9`), Standby sau khi đã xác thực (`everAuthenticated`) và không bị `SSLException` tự động thăng cấp (`UP/PROMOTED`), tăng **`haEpoch` đơn điệu bền vững** (`1 → 2 → 3`), chạy `RecoveryScanner` và ghi `HA_PROMOTED` (`{epoch, previousPrimary, recoveredDeliveries}`) nối tiếp chuỗi băm audit (**1,99 s** thường / **2,39 s** dưới `--require-mtls`, 0 cảnh báo mất; `5/5` `HaActiveStandbyIntegrationTest` PASS xác nhận heartbeat/auth epoch cũ bị từ chối).
  - **Enterprise Hybrid tùy chọn:** `./run postgres` hoặc `docker compose up -d postgres` / `docker compose --profile cluster up` (`node1` Primary + `node2` Standby cùng dùng PostgreSQL 17/18 + HikariCP, sinh cert với `--extra-san dns:node1` / `--extra-san dns:node2`). Ở chế độ dùng chung PostgreSQL, mỗi leader giữ khóa **advisory lock** `SELECT pg_try_advisory_lock(hashtext('aegis_ha_leader:' || ?))` trên kết nối keeper riêng (`tcpKeepAlive=true`, mở khóa & đóng sau cùng trong `AegisServer.close()`): Primary thứ 2 khởi động bị từ chối (`IllegalStateException`), Standby bị phân vùng mạng giữ trạng thái `haFenced=true`, `tlsPort=-1` khi Primary còn giữ khóa, và lập tức chiếm khóa + tăng `haEpoch` khi Primary ngắt (`2/2` `ServerPostgresIntegrationTest` PASS trên PostgreSQL 18.3 bản địa).
- **Tổng bằng chứng kiểm định & 500-client benchmark (`main@07f4eb6`):** toàn hệ thống đạt **695 / 695 test tự động PASS** (0 fail/err/skip: **609 Java** — `aegis-protocol` 57 · `aegis-core` 76 · `aegis-persistence` 81 [5/5 PG 18.3] · `aegis-network-lab` 67 · `aegis-server` 199 [2/2 PG 18.3 advisory lock fencing + 5/5 HA epoch/failover + `AdminFrameBudgetTest`/`ServerPolishRegressionTest`] · `aegis-client` 109 · `aegis-simulator` 20; **61 Dashboard** [`npm test` + Vite 8.3.8 build]; **25 Python** [`test-task2.py` 14, `test-admin-bridge.py` 11]; nền `verify-2026-12-25.log` là `663/663`, PR #23–#24 bổ sung `+32` test hồi quy). Simulator chấp nhận 1–1000 agent ở chế độ simulation tường minh; đo thật 500 thiết bị TLS trên SQLite WAL + 4 shard đạt **500/500 ACK (100%)**, 0 retry, `POST /api/publish` **32,79 ms**, `p50=428,30 ms / p95=828,97 ms / p99=855,13 ms`, chuỗi audit `1.003/1.003` hợp lệ (`docs/evidence/benchmark/tier2-500client-bench.json`). E1 ưu tiên `CRITICAL` đạt `176,5 ms` vượt 10.000 `INFO` (`10,9 s`); E5 `SYNC` `0,27 s`; thu hồi tài khoản cắt TLS `3,5 ms`.
- **Đánh đổi trung thực của `MULTICAST_HINT_PLUS_TLS_SYNC` (Bài 8):** đo thật `16 subscriber × 100 message × 512 B` trên `239.10.10.10` (`ttl=1`):
  - **Scoped 10% (`fanout-tier2-scoped10.json`, 2/16 đúng phạm vi):** `MULTICAST_HINT_PLUS_TLS_SYNC` phát **`500 frame / 163.901 B`** (`0` TLS fetch ngoài phạm vi, `1.400` hint bị bỏ qua).
    - So với multicast+TLS pull không lọc `full100` (`3.300 frame / 1.134.238 B`): giảm **−84,8% frame / −85,5% byte** (tránh **2.800 frame TLS SYNC** ngoài phạm vi — triệt tiêu bão SYNC!).
    - So với **`TCP_SCOPED_FANOUT` cùng phạm vi 2/16** (`200 frame / 102.762 B`): tăng **+150,0% frame / +59,5% byte** — chứng minh minh bạch rằng scoped multicast là **kênh đánh thức nhanh mang tính gợi ý (advisory fast-wake)** bổ trợ cho TLS push có thẩm quyền, không thay thế TCP unicast nhắm đích.
  - **Full 100% (`fanout-tier2-full100.json`, 16/16 đúng phạm vi):** `3.300 frame / 1.134.238 B` so với `TCP_FANOUT` (`1.600 frame / 822.144 B`) = **+106,3% frame / +38,0% byte**, vì toàn bộ 16 client đều phải kéo `SYNC_REQUEST` + `SYNC_RESULT` qua TLS sau khi nhận hint.
  - **Tầng datagram hint-only trên `en0`:** giảm **−87,5% gói / −97,8% byte** so với TCP fanout (chỉ đo tầng datagram hint không mang nội dung cảnh báo, chưa tính TLS SYNC).
- **Dashboard 3D & Eco GPU:** ứng dụng web Vite 8.3.8 + Three.js render bản sao số từ feed `status/1` (`ws://` hoặc `wss://` qua `?ws=wss://localhost:9444`). Chế độ **Eco GPU** mặc định BẬT tự điều tiết FPS (`0` khi ẩn tab, `2` khi mở panel phụ, `10` khi tĩnh, `30` khi tương tác/replay/có alert active, `60` khi tắt Eco) và giới hạn `pixelRatio ≤ 1.5`.
- Không điều khiển thiết bị cơ điện tòa nhà thật; nguyên mẫu phần cứng vật lý duy nhất của đồ án là board **ESP32-S3 Zone Beacon** (`firmware/zone-beacon`, `pio run` 0 lỗi, RAM **17,9%** `58.572 B`, Flash **20,7%** `1.358.911 B`) ghim `certs/aegis-ca.crt`, kiểm chặt `SERVER_HELLO` `nonce`/`serverId` dạng chuỗi bắt buộc (bỏ `!isNull()` bypass, từ chối bằng `LinkResult::BadCert`), đồng bộ UTC offline và tự tái khám phá sau 2 lỗi TLS (`TLS_FAILS_BEFORE_REDISCOVER = 2`). Kiểm chứng phần cứng vật lý (`docs/evidence/hardware/2026-12-25-tier2-zone-beacon.md`) đạt **12/12 hạng mục H01–H12 PASS** (`EMERGENCY` `232,4 ms`, `Auto-Expiry` 15 s TTL → `ACK_CANCEL` `200,5 ms`, `H10` hard-reset LittleFS nạp 15 cảnh báo trong `3,26 s` trước khi có Wi-Fi offline) và **HA `kill -9` Failover vật lý PASS** (Standby thăng cấp `2.910,4 ms`, ESP32 khám phá UDP `:9999` `3.052,4 ms`, TLS Standby qua `aegis-ca.crt` `282 ms`, `ONLINE` `3.630,7 ms`, `SYNC_RESULT` `3.834,2 ms`, 0 cảnh báo mất, chuỗi audit `14/14 VALID` không đứt gãy).

---

## 4. Hợp đồng module (blueprint §6.4)

### 4.1 Bảng hợp đồng

Ánh xạ bảng hợp đồng nội bộ của blueprint vào module hiện hành:

| Module / thành phần | Input | Output / Contract | Phụ thuộc |
|---|---|---|---|
| Protocol (`aegis-protocol`) | bytes, envelope | Frame đã validate + typed message; framing `uint32 BE length + UTF-8 JSON`, L ∈ [1, 65536]; từ chối frame quá khổ **trước khi** cấp phát | Jackson, Java I/O |
| Gateway (`ClientSession`, accept loop) | TLS socket | Sự kiện AuthenticatedSession; mỗi phiên một reader + một writer | Protocol, Auth |
| Identity (`AuthService`, `RbacService`, `ScopedRBAC`) | credential / session | principal + scope (grants suy từ DB) | Persistence, Argon2id |
| Incident (`IncidentService`) | create / transition | Dòng sự kiện bền vững (`incident_events`) | Persistence, Policy |
| Alert (`AlertService`, `TransactionalPublisher`) | create / publish / cancel | Revision bất biến + target snapshot bất biến; bản ghi idempotency `alert_operations` | Auth, Persistence |
| Fanout (`FanoutEngine`, `TargetResolver`, `PriorityScheduler`) | target snapshot | Phần tử hàng đợi bị chặn theo thiết bị; thứ tự ưu tiên có fairness | Persistence, SessionRegistry |
| Delivery (`FanoutEngine`, `RetryPolicy`, `DeliveryRepo`) | ACK / timeout | Cập nhật trạng thái chỉ tiến (rank guard), retry task, `delivery_attempts` | Persistence, Fanout |
| Presence (`SessionRegistry`) | heartbeat / connect | Trạng thái online / suspect / offline + kích hoạt sync | SessionRegistry |
| Client (`AlertClientEngine`, `InboxStore`) | frames | Commit DB cục bộ **trước** ACK + sự kiện UI + ACK; dedup, reconnect | Protocol, Core, ClientStore |
| Dashboard (`aegis-dashboard`) | Sự kiện trạng thái `status/1` | Biểu đồ, bản đồ số, lệnh operator | Auth/TLS (lệnh), WS (feed) |
| Chaos Lab (`aegis-simulator`, `aegis-network-lab`) | scenario + seed | Fault events + kết quả tái lập được | Simulator / Gateway adapters |

### 4.2 Quy tắc hợp đồng bắt buộc

1. **Một `SessionWriter` sở hữu toàn bộ ghi lên một stream.** Nhiều task executor không bao giờ được trộn byte của các frame khác nhau trên cùng một Socket; hiện thực: mỗi `ClientSession` có đúng một writer thread chạy `writerLoop()` lấy frame từ `BoundedWriterQueue`.
2. **Không thực hiện I/O mạng bên trong giao dịch DB.** Giao dịch chỉ chứa thao tác SQLite ngắn; enqueue mạng xảy ra sau COMMIT.
3. **Hàng đợi bị chặn ở mọi nơi** để chống tăng trưởng bộ nhớ không giới hạn; mỗi hàng đợi writer có chính sách slow-client tường minh (§5.2).
4. **`DeliveryEnqueuer` chỉ được gọi sau khi giao dịch publish commit** (hoặc bởi `RecoveryScanner` khi dựng lại lịch sau restart). Đây là hợp đồng then chốt của transactional outbox.
5. **Hợp đồng wire và schema là bất biến dùng chung**: không module nào tự ý đổi framing, enum, hay cột; thay đổi phải qua version bump / migration additive.

---

## 5. Mô hình đồng thời (concurrency model)

### 5.1 Accept loop + reader mỗi kết nối + writer mỗi phiên

Mô hình luồng của server theo blueprint §6.4 và hiện thực `ClientSession`:

- **Accept loop:** một luồng chấp nhận kết nối trên `SSLServerSocket` (TLS :9443). Mỗi socket được chấp nhận tạo thành một `ClientSession` (khởi đầu `UNAUTHENTICATED`), đăng ký vào `SessionRegistry` và được gán tác vụ đọc riêng.
- **Reader mỗi kết nối:** một task trong `ExecutorService` đọc tuần tự từng frame bằng `FrameCodec` (`readFully` 4 byte length rồi payload), validate UTF-8 / JSON / version / enum / quyền theo role, rồi dispatch tới dịch vụ tương ứng (Auth, Alert, Incident, Sync, Heartbeat). Một kết nối chỉ có một reader nên thứ tự frame vào được bảo toàn.
- **Writer mỗi phiên:** ngay khi tạo session, `writerExecutor.execute(this::writerLoop)` chạy **một luồng ghi duy nhất** cho phiên đó: `queue.take()` (chặn tới khi có frame hoặc queue đóng) rồi `codec.writeFrame(out, next)`. Nhờ đó frame không bao giờ xen kẽ byte, và broken pipe / lỗi codec chỉ đóng đúng kết nối đó.
- **Bộ hẹn giờ:** `ScheduledExecutorService` (`timers` trong `FanoutEngine`) lên lịch retry theo `next_retry_at`, quét heartbeat suspect, và gom batch feed trạng thái (mặc định 500 ms). Logic thời gian thuần được tiêm `Clock` để kiểm thử deterministic.

```mermaid
flowchart LR
  ACC["Accept loop<br/>SSLServerSocket :9443"] -->|"mỗi socket mới"| CS["ClientSession<br/>UNAUTHENTICATED → OPERATOR / DEVICE"]
  CS --> RD["Reader task / kết nối<br/>(ExecutorService)"]
  RD -->|"FrameCodec.readFrame<br/>validate + dispatch theo role"| SVC["AuthService / AlertService /<br/>IncidentService / SyncService"]
  SVC -->|"send(priority, envelope)"| BQ["BoundedWriterQueue — 256<br/>ưu tiên + FIFO trong tầng"]
  BQ --> WR["Writer thread duy nhất / phiên<br/>writerLoop()"]
  WR -->|"writeFrame — không xen kẽ frame"| SOCK["TLS socket → client"]
  TIM["ScheduledExecutorService<br/>retry · heartbeat sweep · status batch 500 ms"] --> SVC
```

### 5.2 Hàng đợi writer bị chặn và chính sách slow-client

`BoundedWriterQueue` (mặc định 256 phần tử / phiên) hiện thực chính sách tất định:

| Kết quả `offer` | Điều kiện | Hành vi |
|---|---|---|
| `ACCEPTED` | Queue chưa đầy | Nhận frame; FIFO trong cùng tầng ưu tiên |
| `EVICTED_LOWER` | Đầy, frame mới outrank frame ưu tiên thấp nhất đang xếp | đuổi frame thấp nhất, nhận frame mới — traffic CRITICAL không bao giờ bị chặn bởi flood INFO |
| `REJECTED_SLOW` | Đầy, không thể evict | Gọi `onSlowClient` → **ngắt kết nối client chậm** (nó không drain socket); một client chậm không được làm đình trệ các client khác |

Thứ tự ưu tiên là **application-level** (`Priority` enum), không phải Java thread priority. Blueprint dành một số slot nhỏ cho thông điệp điều khiển hủy / critical; khi bão hòa, không bao giờ lặng lẽ drop job critical — đánh dấu `QUEUE_BLOCKED` và escalate lên monitoring/retry; INFO chỉ được hoãn / gộp theo chính sách ghi nhận tường minh.

### 5.3 Điều phối ưu tiên toàn cục có fairness & Sharded `FanoutEngine`

`PriorityScheduler` (core) dispatch theo thứ tự `CRITICAL > EMERGENCY > WARNING > INFO`, FIFO trong tầng. Quy tắc fairness: tối đa `MAX_BURST = 8` lần dispatch liên tiếp từ tầng cao nhất không rỗng, rồi một lần từ tầng thấp hơn, xoay vòng qua các tầng thấp theo thứ tự giảm dần — tầng thấp không bị bỏ đói (starvation).

Ở Tier-2, `FanoutEngine` phân mảnh công việc sang **`--fanout-workers 4` worker shard** (mặc định 4, có thể cấu hình), gán cố định mỗi thiết bị vào một shard bằng `Math.floorMod(deviceId.hashCode(), shards.length)` để **bảo toàn thứ tự tuyệt đối trên từng thiết bị** trong khi tăng thông lượng xử lý hàng trăm thiết bị song song. Đồng thời, `DeliveryRepo.recordAttemptAndMarkSent` gộp bước chèn `delivery_attempts` và cập nhật trạng thái `SENT` có rank guard vào **một giao dịch nguyên tử duy nhất**, giảm một nửa tranh chấp khóa ghi trên đường nóng.

### 5.4 Đồng thời phía client

Client dùng engine headless (`AlertClientEngine`) với cùng mô hình reader/writer tách biệt; inbox cục bộ SQLite WAL (`synchronous=FULL`) commit **trước** khi gửi `ACK_RECEIVED` (durable-first). Reconnect dùng backoff mũ + jitter (`RetryPolicy`, mục tiêu NFR-007: ≤ 15 s sau khi mạng phục hồi) và hỗ trợ tự nối sang node HA Standby sau thăng cấp, sau đó `SYNC_REQUEST` để nhận trạng thái authoritative. UI JavaFX cập nhật qua `Platform.runLater`, tách khỏi luồng I/O.

### 5.5 Đồng thời SQLite WAL & PostgreSQL HikariCP (Hybrid Persistence)

`Db` hỗ trợ đồng thời hai động cơ trên cùng đúng **26 bảng** (`db/001..004` và `db/pg/001..004`):

- **Chế độ Edge (SQLite WAL — mặc định):** cho phép đọc song song với ghi nhưng chỉ một writer commit tại một thời điểm. Kỷ luật trong `Db`: `PRAGMA foreign_keys=ON`, `journal_mode=WAL`, `busy_timeout=5000`; giao dịch ghi dùng `BEGIN IMMEDIATE` / `COMMIT` / `ROLLBACK` thủ công; không I/O mạng trong giao dịch; `recordAttemptAndMarkSent` giảm nửa số lượt commit.
- **Chế độ Enterprise Hybrid (`--db-type postgres`):** kết nối PostgreSQL 17/18 qua **HikariCP** (`--pg-pool-size`, mặc định **16**), dùng `pg_advisory_xact_lock` trong `MigrationRunner`, khóa bảng an toàn khi chèn `seq_no` cho chuỗi băm kiểm toán (`AuditRepo.insertOn`), và **leader fencing cấp phiên** bằng `SELECT pg_try_advisory_lock(hashtext('aegis_ha_leader:' || ?))` trên kết nối keeper riêng (`tcpKeepAlive=true`, mở khóa & đóng sau cùng trong `AegisServer.close()`) — từ chối Primary thứ 2 (`IllegalStateException`), giữ Standby phân vùng ở `AegisServer.haFenced() == true` (`tlsPort=-1`) khi Primary còn giữ khóa, và xóa bỏ giới hạn single-writer khi cụm HA cùng truy cập DB.

### 5.6 Heartbeat và presence

Heartbeat mỗi 10 s; session bị đánh dấu **suspect** sau 3 khoảng lỡ liên tiếp (`SessionRegistry`, logic thuần trên `Clock` tiêm được). Caller audit + đóng session suspect; thiết bị reconnect tạo phiên mới, `deviceOnline` thay thế kết nối cũ (đóng phiên stale). Trạng thái online / suspect / offline được feed dashboard phản ánh qua `connectivityChanged`.

---

## 6. Luồng publish → fanout → ACK → retry → recovery

### 6.1 Publish nguyên tử (transactional outbox)

Trình tự `TransactionalPublisher.publish(Request)` — tương ứng UC-01 và blueprint §8.3:

1. **Validate quyền** (RBAC + scope suy từ DB) và `requestId`; target set rỗng → lỗi rõ ràng.
2. `BEGIN IMMEDIATE`.
3. Ghi trong **một transaction**: `alerts` (ACTIVE, revision 1) + `alert_revisions` (nội dung bất biến theo revision) + `alert_targets` (snapshot đích bất biến) + `deliveries` (PENDING, mỗi thiết bị đích một dòng) + `alert_operations` (bản ghi idempotency: `request_id` UNIQUE, `payload_hash` SHA-256, state DONE).
4. `COMMIT`.
5. **Chỉ sau commit** mới gọi `DeliveryEnqueuer.enqueue(batch)` để đưa vào `FanoutEngine`.

Mọi thất bại → `ROLLBACK`, không gì được enqueue. `requestId` trùng → không tạo alert mới (trả kết quả duplicate; payload khác → `CONFLICT`). Nếu enqueuer lỗi **sau** commit, các dòng vẫn bền vững và `RecoveryScanner` dựng lại lịch khi restart — không mất alert, không phát trùng ngoài dedup.

### 6.2 Fanout

`FanoutEngine` nhận batch PENDING, xếp qua `PriorityScheduler` toàn cục rồi `ClientSession.send(priority, envelope)` vào hàng đợi writer của từng thiết bị đích. `DedupIndex` chặn **lần dispatch đầu** của delivery mới: nếu revision bằng hoặc mới hơn đã dispatch tới cùng thiết bị, push stale bị triệt tiêu (ví dụ retry revision 1 đến muộn sau khi revision 2 đã phát). Retry và delivery recovery **bypass** cổng này vì chúng tiếp tục vòng đời đã sở hữu. Mỗi frame `ALERT_PUSH` mang `deliveryId` ổn định và `messageId` mới; sự kiện `pushWritten` được báo cho `StatusNotifier`.

### 6.3 ACK và ngữ nghĩa trạng thái

- Client validate payload, kiểm tra `(alertId, revision)` bằng `DedupIndex` (seed từ inbox bền vững), **commit inbox cục bộ rồi mới gửi `ACK_RECEIVED`**; message trùng được re-ACK idempotent nhưng không popup lần hai.
- Server xác minh ACK đúng thiết bị đã xác thực, đúng alert / revision / deliveryId; ghi `device_acks` và cập nhật `deliveries` trong **một transaction** (`DeliveryRepo.recordAck`). Trạng thái chỉ tiến theo rank guard SQL: `PENDING(0) < SENT/RETRY_SCHEDULED(1) < RECEIVED(2) < ACKNOWLEDGED/FAILED(3) < EXPIRED/CANCELLED(4)` — không bao giờ thoái lui RECEIVED → SENT sau retry.
- `ACK_RECEIVED` (xác nhận lưu cục bộ) **khác** `ACK_USER` (thao tác người dùng, cần danh tính người đã xác thực nếu quy trách nhiệm); `ACK_USER` không bao giờ suy ra từ `ACK_RECEIVED`. `ACK_CANCEL` xác nhận ngữ nghĩa hủy.

### 6.4 Retry có giới hạn

Khi thiếu ACK, `RetryPolicy` lên lịch backoff mũ: **3 s / 6 s / 12 s + jitter** (jitter đều trong `[0, baseDelay)`), tối đa **3 retry sau lần gửi đầu**, rồi `FAILED`. Mỗi lần thử: `messageId` mới, `deliveryId` không đổi, một dòng `delivery_attempts` mới; delivery chuyển `RETRY_SCHEDULED` với `next_retry_at`. Bản ghi FAILED của alert còn hiệu lực có thể được lên lịch lại bằng sự kiện recovery tường minh sau reconnect; alert hết hạn / đã hủy không bao giờ được enqueue như alert active mới.

### 6.5 Recovery sau crash / restart

Khi khởi động, `RecoveryScanner.scan()` (chỉ đọc) truy vấn các delivery còn thuộc sở hữu scheduler — `PENDING / SENT / RETRY_SCHEDULED / FAILED` — theo thứ tự `created_at, id`; `FanoutEngine.recoverEnqueue(...)` dựng lại hàng đợi từ trạng thái bền vững. Chuyển trạng thái vẫn thuộc về scheduler; scanner không tự đổi state. Đây chính là **transactional outbox pattern**: bảng `deliveries` là hàng đợi dispatch bền vững, không cần bảng outbox riêng.

### 6.6 Hủy và đồng bộ lại

Hủy là **operation ngữ nghĩa riêng** (`ALERT_CANCEL` → tombstone + `CANCEL_PUSH` + `ACK_CANCEL`, operationId/revision mới, theo dõi receipt độc lập trong `operation_receipts`); retry của `ALERT_PUSH` cũ không được hồi sinh revision đã hủy. Sau reconnect, client gửi `SYNC_REQUEST {knownLatestRevisionByAlert}` và nhận `SYNC_RESULT` gồm công việc active authoritative + cancel tombstones; alert expired/cancelled/superseded không bao giờ hiển thị lại như alert mới. Đóng incident không tương đương force-ACK thiết bị; replay timeline chỉ đọc `incident_events`, không gọi Publish.

### 6.7 Sơ đồ tuần tự tổng hợp

```mermaid
sequenceDiagram
  autonumber
  participant OP as Operator
  participant SV as Server (RBAC + AlertService)
  participant PB as TransactionalPublisher
  participant DB as SQLite WAL
  participant FE as FanoutEngine
  participant CL as Device client

  OP->>SV: ALERT_PUBLISH (requestId, scope, priority)
  SV->>SV: ScopedRBAC — scope suy từ DB, không từ payload
  SV->>PB: publish(Request)
  PB->>DB: BEGIN IMMEDIATE
  PB->>DB: alerts (ACTIVE, rev 1) + alert_revisions
  PB->>DB: alert_targets — snapshot bất biến
  PB->>DB: deliveries PENDING — mỗi thiết bị một dòng
  PB->>DB: alert_operations (requestId UNIQUE, payload_hash, DONE)
  PB->>DB: COMMIT
  PB-->>FE: DeliveryEnqueuer.enqueue(batch) — chỉ sau commit
  FE->>FE: PriorityScheduler (CRITICAL trước, burst tối đa 8)
  FE->>CL: ALERT_PUSH (deliveryId ổn định, messageId mới)
  CL->>CL: DedupIndex + commit inbox bền vững (WAL, FULL)
  CL-->>FE: ACK_RECEIVED
  FE->>DB: device_acks + recordAck (rank guard — chỉ tiến)
  Note over FE,DB: PENDING → SENT → RECEIVED, ACK_USER → ACKNOWLEDGED
  alt ACK thất lạc (mạng / chaos injection)
    FE->>FE: RetryPolicy 3s/6s/12s + jitter (tối đa 3 retry)
    FE->>CL: ALERT_PUSH retry — cùng deliveryId, messageId mới
    CL-->>FE: re-ACK idempotent — không popup trùng
    FE->>DB: hết retry → FAILED, mỗi lần thử ghi delivery_attempts
  end
  Note over FE,DB: Server crash sau COMMIT — restart
  FE->>DB: RecoveryScanner.scan() (PENDING/SENT/RETRY_SCHEDULED/FAILED)
  DB-->>FE: deliveries tồn đọng, thứ tự created_at rồi id
  FE->>FE: recoverEnqueue — dựng lại lịch, không tạo alert mới
```

### 6.8 Bất biến trọng yếu (blueprint §5)

- Mỗi thiết bị trong snapshot activation có **nhiều nhất một** dòng `deliveries` cho `(alertId, revision, deviceId)`.
- Mỗi lần gửi có `messageId` riêng, dùng lại `deliveryId` ổn định.
- ACK chỉ được chấp nhận đúng thiết bị đã xác thực + alert + revision + deliveryId; ACK chỉ tiến trạng thái.
- `ACK_USER` không suy ra từ `ACK_RECEIVED`.
- `requestId` của CREATE_ALERT duy nhất toàn cục theo operation được cấp quyền; payload fingerprint chặn reuse xung đột.
- Client không bao giờ tin multicast/UDP như lệnh operator.
- Alert expired/cancelled/superseded không tái hiển thị như alert active mới sau sync.
- Mỗi hàng đợi writer bị chặn có chính sách slow-client; một client chậm không làm đình trệ các client khác.
- Priority của alert và CAP `severity`/`urgency`/`certainty` là các ngữ nghĩa tách biệt.

---

## 7. Quan sát và feed trạng thái dashboard

- **`MetricsRegistry`** đo lường phía server: số kết nối, latency phân vị p50/p95/p99 (đồng hồ monotonic cho RTT/ACK cục bộ), retry count, queue depth, tài nguyên (CPU, RSS, thread, WAL size) theo NFR-014.
- **`StatusNotifier`** là giao diện hook mà `FanoutEngine` gọi để giữ feed hiện hành: `pushWritten`, `ackReceived` (lần đầu, monotonic), `deliveryFailed`, `alertsChanged`, `connectivityChanged`. `StatusFeedService` gom batch (mặc định 500 ms) và phát qua WebSocket :9444.
- **Hợp đồng `status/1`** (xem `aegis-dashboard/docs/status-contract.md`): envelope `{version:1, type, buildingId, ts}`; `STATUS_SNAPSHOT` gửi ngay khi client kết nối (và sau resync), `STATUS_DELTA` chỉ chứa phần thay đổi; `activeAlerts` thay toàn bộ danh sách khi hiện diện; delta trước snapshot bị loại bỏ. Severity zone suy theo quy tắc chuẩn tắc (offline / critical / warning / online) từ các bộ đếm delivery thật — **không dùng số client online làm mẫu số ACK**.
- **Audit append-only** (`audit_events`): actor, action, scope, outcome, correlationId; publish bị từ chối vẫn hiện trong audit view. **Replay incident** đọc `incident_events` chỉ đọc, không phát lại alert.
- Dashboard đếm funnel targeted / written / received / user-ack từ bản ghi delivery thật, không double-count sau retry (FR-025).

---

## 8. Ranh giới bảo mật (tóm tắt)

1. **Internal Root CA & xác thực TLS nghiêm ngặt:** `scripts/gen-server-cert.sh` tạo Internal Root CA (`aegis-ca.p12`/`.crt`) và truststore hợp nhất; `TlsSupport.createVerifiedSocket` bật `HTTPS` SAN + `CN==AEGIS-BLD-A` + khớp `SERVER_HELLO` `nonce`/`serverId`; `LoopbackEbspClient` bật `HTTPS` endpoint identification trên socket TLS loopback; ESP32-S3 (`ebsp_client.cpp`) kiểm chặt `SERVER_HELLO` `nonce`/`serverId` dạng chuỗi bắt buộc (bỏ `!isNull()` bypass, từ chối bằng `LinkResult::BadCert`); hỗ trợ tùy chọn `--require-mtls` (server/node `eku=serverAuth,clientAuth`, client `eku=clientAuth`) và `--ws-tls` (`wss://`).
2. **OWASP Argon2id 19 MiB** (`19456 KiB, t=2, p=1`) cho password operator và credential thiết bị (`Argon2idHasher`); tùy chọn `--unique-device-secrets` ghi `0600` nguyên tử; thiết bị disabled bị ngắt phiên tức thời (`closeDevice`/`closeUser`, 3,5 ms).
3. **RBAC theo scope** (`role_grants`) + **Operator absolute session TTL 8 giờ** (`--operator-ttl-ms`, ghi audit `SESSION_TTL_EXPIRED`) + **WebBridge Operator Bearer token** lưu RAM (không `localStorage`, TTL 30 phút).
4. **Chuỗi băm kiểm toán SHA-256 & CAP 1.2 XML-DSig:** mỗi bản ghi `audit_events` liên kết `seq_no` (`UNIQUE`), `prev_hash`, `entry_hash` (mã hóa độ dài tường minh), kiểm chứng bằng `./run verify-audit` (`-h`/`--help`) và `/api/admin/audit/verify`; bản tin `/cap/{id}.xml` ký W3C Enveloped XML-DSig RSA-SHA256 (`[Transform.ENVELOPED]`).
5. **UDP/multicast không tin cậy:** discovery response phải xác minh lại qua TLS `discoverTrusted()`; hint ký Ed25519 kèm phạm vi (cửa sổ 30 s) và chỉ kích hoạt `SYNC_REQUEST` qua TLS; `AegisServer.isVirtualOrIgnoredInterface` lọc giao diện ảo (`br-`, `veth`, `virbr`, `podman`, `cni`, `flannel`, `utun`, `bridge`, `vmnet`, `docker`, `virtual`).
6. **Chống dò mật khẩu & bảo vệ kênh HA chống split-brain:** `AuthRateLimiter` bảo vệ cả `AUTH_OPERATOR`/`AUTH_DEVICE` lẫn `HA_AUTH` (`:9448`, tối đa 8 kết nối); `HaStandbyAgent` chống split-brain (chỉ thăng cấp sau `everAuthenticated`, từ chối thăng cấp khi gặp `SSLException`), kết hợp **`haEpoch` đơn điệu bền vững** (`1 → 2 → 3`, chặn heartbeat/auth cũ) và **PostgreSQL `pg_try_advisory_lock`** leader fencing ở chế độ dùng chung DB.
7. **Bề mặt quan sát & lưu trữ cứng hóa:** HTTP `:9447` chỉ đọc; **TLS RMI (`:9446`)** và **TLS `AlertArchive` (`:9449`)** chạy qua TLS + JEP 290 `ObjectInputFilter`, mặc định loopback; dưới `--require-mtls` (+ `--lan-status`), `AlertArchive :9449` ép bind loopback-only + `setNeedClientAuth(true)` và `AlertArchiveMain` hỗ trợ `--client-keystore`/`--client-keypass` (`AEGIS_CLIENT_KEYSTORE`/`PASS`).
8. **Simulation marking** bắt buộc trên UI/nội dung; không secrets trong log; lỗi control plane đã sanitize kèm `correlationId`.

---

## Tài liệu tham khảo

1. `docs/plan/AEGIS_MASTER_BLUEPRINT.md` — AEGIS EBS Command Center / Showcase Edition, CMP180 Capstone Blueprint v2.0 (§5–§8).
2. `docs/design/PROTOCOL.md` — EBSP/2.0 wire contract (framing, envelope, idempotency, retry, message catalog).
3. `aegis-dashboard/docs/status-contract.md` — hợp đồng feed trạng thái `status/1` (WebSocket :9444).
4. `aegis-persistence/src/main/resources/db/001..004` & `db/pg/001..004` — schema 26 bảng đồng nhất hai dialect (SQLite WAL & PostgreSQL); đặc tả quan hệ trong [`docs/design/ERD.md`](ERD.md).
5. Mã nguồn tham chiếu: `ClientSession`, `BoundedWriterQueue`, `FanoutEngine`, `SessionRegistry`, `ServerConfig` (aegis-server); `PriorityScheduler`, `RetryPolicy`, `TargetResolver`, `ScopedRBAC`, `DedupIndex` (aegis-core); `TransactionalPublisher`, `RecoveryScanner`, `DeliveryRepo`, `Db`, `MigrationRunner` (aegis-persistence); `AlertClientEngine`, `InboxStore` (aegis-client); `LabDefaults`, `DiscoveryServer`, `MulticastHintPublisher` (aegis-network-lab).