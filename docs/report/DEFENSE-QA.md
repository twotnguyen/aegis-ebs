# CÂU HỎI BẢO VỆ ĐỒ ÁN — AEGIS-EBS (kèm trả lời grounded mã nguồn Tier-2)

> 32 câu hỏi phản biện thường gặp khi bảo vệ đồ án Lập trình mạng (đồng bộ 100% mã nguồn **Tier-2 2A+Hybrid** — **`695 / 695` test tự động PASS** trên `main` CI: **`609` Java** [`protocol` 57 · `core` 76 · `persistence` 81 · `network-lab` 67 · `server` 199 · `client` 109 · `simulator` 20] + **`61` Dashboard** + **`25` Python** [`14 + 11`]; mốc nền lưu trữ [`verify-2026-12-25.log`](../evidence/verify/verify-2026-12-25.log) ghi nhận `663/663` [`586 Java / 83 XML + 52 Dashboard + 25 Python`] trước `+32` test hồi quy PR #23–#24 + `ESP32-S3 pio run` 0 lỗi + **12/12 bài thử phần cứng `H01–H12` & HA failover `3,63 s` PASS**).

## A. Câu hỏi nền tảng (blueprint §16)

**Q1. TCP đã tin cậy, sao còn cần ACK ứng dụng?**
TCP ACK chỉ xác nhận byte tới tầng giao vận của máy nhận, không chứng minh ứng dụng đã xử lý/lưu bền vững, và không định danh được thiết bị nào đã nhận. `ACK_RECEIVED` chỉ gửi SAU khi client commit durable inbox (`AlertClientEngine.handleAlert`: inbox.store → ACK; ESP32-S3 ghi nguyên tử LittleFS `/inbox.tmp` → `rename`), chứng minh bản tin đã lưu; `ACK_USER` tách biệt xác nhận con người. Server cần biết *thiết bị nào* nhận để retry đúng đích.

**Q2. Sao không dùng MQTT/Firebase?**
Mục tiêu môn CMP180 (70% điểm) là tự xây dựng giao thức + quản lý kết nối bằng Java Socket. Dùng broker có sẵn sẽ triệt tiêu phần bị chấm (framing, đa luồng, ACK/retry, recovery, Active-Standby HA socket, UDP/multicast, TLS RMI/Archive). Ngoài ra khi tòa nhà đứt Internet, cloud push tê liệt, còn AEGIS-EBS chạy **100% LAN offline** cho cả PC lẫn ESP32-S3.

**Q3. Retry có đảm bảo exactly-once?**
Không. Mạng không thể exactly-once; ta làm **at-least-once có giới hạn** (retry `3s/6s/12s + jitter`, tối đa 4 lần thử rồi `FAILED`) + **idempotent processing**: `deliveryId` ổn định, `(alertId, revision)`, client dedup (`DedupIndex`) → UI effectively-once (không popup trùng). `requestId` UNIQUE chống tạo alert trùng.

**Q4. Sao multicast chỉ là hint? Kết quả đo E2E trung thực thế nào?**
UDP multicast không tin cậy, không xác thực, không đảm bảo tới mọi receiver. Dùng làm kênh cảnh báo chính là rủi ro an toàn. `MulticastHintPublisher` gửi `ALERT_HINT{alertId,revision,serverId,issuedAt,sig,floorNumber?,zoneCode?}` advisory có chữ ký Ed25519 bao phủ cả phạm vi `floorNumber`/`zoneCode` (Q23); client (`MulticastWakeup` & ESP32-S3) lọc bỏ hint ngoài phạm vi trước khi gửi `SYNC_REQUEST`, và chỉ hiển thị nội dung lấy qua TLS đã xác thực.
- **Lớp datagram hint-only trên `en0`** (`docs/evidence/benchmark/fanout-report.json`, 8 sub × 200 msg × 512 B): giảm **−87,5% lượt ghi / −97,8% byte nguồn** *(chưa tính bước kéo TLS)*.
- **Đo E2E đầy đủ tính cả bước kéo TLS SYNC** (`fanout-tier2-scoped10.json` & `fanout-tier2-full100.json`, 16 sub × 100 msg × 512 B trên `239.10.10.10`): ở **`scoped10`** (2/16 đúng phạm vi), `MULTICAST_HINT_PLUS_TLS_SYNC` tốn **`500 frame / 163.901 B`** (**0 TLS fetch ngoài phạm vi**, 1.400 hint bị bỏ qua) — giảm **−84,8% frame / −85,5% byte** so với unscoped `full100` pull (`3.300 frame / 1.134.238 B`, tránh 2.800 frame bão SYNC), nhưng tốn **+150,0% frame / +59,5% byte** so với `TCP_SCOPED_FANOUT` cùng phạm vi (`200 frame / 102.762 B`), còn `full100` tốn **+106,3% / +38,0%** so với `TCP_FANOUT` (`1.600 / 822.144 B`). Số liệu chứng minh trung thực multicast là kênh đánh thức phụ trợ, không thay TCP unicast theo phạm vi.

**Q5. Server chết (`kill -9`) thì sao? Hệ thống còn là Single Point of Failure không?**
Ở Tier-2, nhóm **đã xóa SPOF đơn nút** bằng **Active-Standby HA 2 node qua Java TLS Socket `:9448`** (`HaReplicationServer` ↔ `HaStandbyAgent`, nhân bản snapshot `VACUUM INTO` + SHA-256 + swap nguyên tử + heartbeat):
- **Đo sống `kill -9` Primary:** Standby thăng cấp `UP/PROMOTED` trong **`1,99 s`** (`smoke-2026-12-25.log`) / **`2,39 s`** dưới `--require-mtls` (`smoke-mtls-2026-12-25.log`), **0 cảnh báo mất**. Xuyên máy **Mac → Windows** đạt **`9,998 s`** (`402/402 VALID` chuỗi audit, 0 mất tin). Trên **ESP32-S3 phần cứng thật** (`docs/evidence/hardware/2026-12-25-tier2-zone-beacon.md`), Standby lên trong **`2.910,4 ms`**, ESP32 khám phá Standby (`:19443`) qua UDP `:9999` sau **`3.052,4 ms`**, xác minh cert riêng của Standby qua cùng Internal Root CA trong **`282 ms`**, về **`ONLINE` trong `3.630,7 ms`** và xong `SYNC_RESULT` trong **`3.834,2 ms`** (**0 mất tin**, `14/14 VALID` chuỗi audit liền mạch Primary→`RECOVERY`→`HA_PROMOTED`→Standby).
- **Chống split-brain & Crash recovery:** kết hợp `everAuthenticated`/`SSLException` guard + **`haEpoch` đơn điệu lưu bền vững (`1→2→3`)** từ chối stale leader + **PostgreSQL `pg_try_advisory_lock`** fencing (Q32). Đồng thời `TransactionalPublisher` + `RecoveryScanner` phục hồi mọi delivery dang dở và `StatusFeedService.init()` tái nạp `DEVICE_SOS` từ `audit_events` trong cửa sổ **30 phút**. Giới hạn trung thực còn lại: Edge SQLite HA có cửa sổ RPO nhỏ giữa 2 nhịp snapshot (chế độ Hybrid PostgreSQL dùng chung DB xóa hoàn toàn cửa sổ này).

**Q6. Sao chọn SQLite, hay có hỗ trợ PostgreSQL không?**
Tier-2 áp dụng kiến trúc **Hybrid Persistence** giữ nguyên **đúng 26 bảng** (`db/001..004` == `db/pg/001..004`):
- **Mặc định Edge zero-Docker:** **SQLite WAL** (`BEGIN IMMEDIATE` + `busy_timeout` + transaction ngắn), kết hợp Sharded `FanoutEngine` 4 worker đã đo thực tế đạt **500/500 ACK (0 retry)**, publish `32,79 ms`, DB `p50=428,30 / p95=828,97 / p99=855,13 ms` (`tier2-500client-bench.json`).
- **Tùy chọn Enterprise Hybrid (`--db-type postgres` / `./run postgres`):** chuyển thẳng sang **PostgreSQL 17/18 + HikariCP** kèm khóa leader `pg_try_advisory_lock` — đã kiểm chứng **7/7 native PostgreSQL 18.3 integration tests PASS** (`5/5` `PostgresHybridIntegrationTest` + `2/2` `ServerPostgresIntegrationTest`).

**Q7. Đo percentile latency thế nào?**
Server dùng đồng hồ đơn điệu: `ackReceipt - dispatchStart` mỗi delivery (`MetricsRegistry` nearest-rank p50/p95/p99). Tách timeout/FAILED khỏi mẫu thành công để tránh bias. Mỗi run kèm `runId`/commit SHA/cấu hình máy (xem `docs/evidence/benchmark/*/summary.json` và `tier2-500client-bench.json`).

**Q8. CAP export có tương thích chuẩn và có chữ ký số không?**
**Có.** `/cap/{id}.xml` xuất **OASIS CAP 1.2** và `CapXmlTest` validate bằng **`CAP-v1.2.xsd`** chính thức của OASIS (namespace, trường bắt buộc, vocabulary), đồng thời ký **W3C Enveloped XML-DSig (`RSA-SHA256`, duy nhất `[Transform.ENVELOPED]`)** (tắt XXE/DTD, `secureValidation=true`, kiểm chứng sửa 1 ký tự hoặc sai khóa bị từ chối). Vẫn ghi nhận trung thực là chưa chứng nhận theo profile đặc thù IPAWS-OPEN. Chi tiết: Q24.

## B. Câu hỏi sâu kỹ thuật

**Q9. Race giữa ACK và dispatch xử lý sao?**
**Sharded `FanoutEngine`** (4 worker chia theo `deviceId`) gọi `recordAttemptAndMarkSent` commit `recordAttempt` + `updateDispatchState(SENT)` nguyên tử trong 1 transaction TRƯỚC khi offer frame vào writer queue; `updateDispatchState` có rank guard (`WHERE state IN ('PENDING','SENT','RETRY_SCHEDULED')`) nên ACK đến sớm/muộn không bao giờ bị `SENT` đè lùi (`ACK-only-advances`).

**Q10. Idempotency của duplicate ACK?**
`DeliveryRepo.recordAck` dùng `ON CONFLICT(device_id,alert_id,revision,ack_kind) DO NOTHING`, trả cờ `inserted` và kiểm khớp `device_id` chống cross-device ACK; router đặt `duplicate=!inserted` + audit `DUPLICATE`. Duplicate không lỗi, không tạo row trùng.

**Q11. Recovery có vượt ngân sách retry?**
Không. `settled()` gồm `FAILED`; delivery `FAILED` recover sẽ untrack không thêm attempt (`attemptCount` giữ `= maxAttempts`). Test `recoveredFailedDeliveryGetsNoNewAttempts`.

**Q12. Transactional outbox là gì trong project?**
Persist deliveries chính là hàng đợi dispatch bền vững: insert alert/revision/targets/deliveries + bản ghi `audit_events` nối chuỗi SHA-256 trong MỘT transaction, commit rồi mới enqueue mạng. Crash giữa chừng → không mất việc, `RecoveryScanner` giao lại. Không cần bảng outbox riêng.

**Q13. Backpressure slow-client?**
`BoundedWriterQueue` 256/session, priority eviction (`CRITICAL` giữ chỗ), client chậm quá ngưỡng → disconnect + audit `SLOW_CLIENT_DISCONNECT` + metric `aegis_slow_client_drops_total`. Một client chậm không kẹt các client khác.

**Q14. Internal Root CA, TLS pinning, `HTTPS` SAN và mTLS hoạt động sao?**
Tier-2 nâng cấp toàn bộ hệ thống từ chứng chỉ tự ký đơn lẻ sang **PKI 2 tầng Internal Root CA** (`scripts/gen-server-cert.sh`):
- **Root CA (`certs/aegis-ca.p12` / `certs/aegis-ca.crt`):** ký chứng chỉ lá riêng cho **Primary** (`aegis-server.p12`, `CN=AEGIS-BLD-A`, `EKU=serverAuth,clientAuth`), **Standby HA** (`aegis-standby.p12`), và chứng chỉ client mTLS (`client-*.p12`, chỉ `EKU=clientAuth` — bị từ chối nếu giả làm server). `certs/aegis-truststore.p12` chứa Root CA để tin cậy liền mạch cả Primary lẫn Standby.
- **100% client Java sản xuất (`ClientApp`, `OperatorApp`, `OperatorCli`, `AlertClientEngine`, `LoopbackEbspClient`) & `aegis-network-lab`:** dùng `TlsSupport.createVerifiedSocket` bật **`HTTPS` hostname/SAN verification**, `TrustedDiscovery`/`discoverTrusted()` kiểm `CN == AEGIS-BLD-A`, và kiểm chặt `SERVER_HELLO` `nonce` + `serverId` echo (từ chối nếu thiếu/null).
- **ESP32-S3:** ghim `certs/aegis-ca.crt` (không bao giờ dùng leaf cert đơn lẻ hay `setInsecure()`), kiểm `CN=AEGIS-BLD-A` và kiểm chặt `SERVER_HELLO` `nonce`/`serverId` (từ chối thiếu/null → `LinkResult::BadCert`).
- **Mutual TLS (`--require-mtls`):** hỗ trợ bắt buộc trên `:9443` (EBSP), `:9446` (TLS RMI), `:9448` (HA Replication), và `:9449` (TLS AlertArchive, ép loopback + `setNeedClientAuth(true)`).

**Q15. RBAC scope enforce ở đâu?**
Server-side trên từng lệnh: `RbacService.grantsFor` đọc `role_grants` từ DB và tách bạch hoàn toàn quyền toàn tòa nhà (`floorId == null`) với quyền theo tầng; `ScopedRBAC.canPublish(role,grants,building,floor)` kiểm quyền deny-by-default; `MessageRouter.revoked()` kiểm lại `users.enabled` từ DB sau mỗi lệnh. `FLOOR_MANAGER` chỉ thao tác đúng tầng được cấp; không bao giờ tin role/floor client gửi lên. Target snapshot bất biến lúc activate.

**Q16. Framing chống oversize/fragment và giới hạn truy vấn danh sách thiết bị ra sao?**
`FrameCodecImpl` đọc `uint32 BE`, chặn `L > 65536` (`64 KiB`) TRƯỚC cấp phát; `readFully` xử lý partial; nhiều frame dính nhau đọc tuần tự đúng ranh giới; UTF-8 `REPORT` + JSON single object + giới hạn độ sâu + version/type validate (**57 test protocol PASS**). Riêng lệnh `ADMIN_QUERY(DEVICES)` trên 480 thiết bị seed áp ngân sách khung **`<= 50 KiB`** kết hợp tìm kiếm/lọc tầng trực tiếp tại DB (`totalCount`, `query`, `floorNumber`, cắt gọn an toàn tối đa 150 dòng khi vượt ngân sách kèm cảnh báo `150/N` trên `OperatorApp` — `AdminFrameBudgetTest`), bảo đảm không bao giờ vượt trần 64 KiB.

**Q17. Dedup revision hoạt động sao?**
`DedupIndex.seen(alertId,revision,deviceId)`: revision ≤ max đã thấy → duplicate/stale (suppress display, vẫn re-ACK); revision mới hơn → deliver. Seed từ durable inbox kể cả tombstone. Cancel tombstone chặn alert cũ hồi sinh.

**Q18. Vì sao timestamp fixed-width?**
SQLite so sánh TEXT lexicographic (và cần đồng nhất tuyệt đối với PostgreSQL trong chế độ Hybrid); ISO instant variable-width (`.5Z` vs `.500Z`) sai thứ tự. `Sql.TS`/`Json.ts` dùng `appendInstant(9)` nano fixed-width → ordering/expiry đúng trên cả SQLite và PostgreSQL.

**Q19. Đa luồng mô hình gì?**
Accept loop + reader mỗi kết nối + bounded writer thread/session + **Sharded `FanoutEngine` (4 worker theo `deviceId` giữ thứ tự per-device)** + virtual threads cho fleet/simulator và `AlertArchive` (`Semaphore(16)`). Không nhiều thread ghi xen kẽ byte một socket. Global `PriorityScheduler` (`MAX_BURST = 8`) + `BoundedWriterQueue(256)` mỗi session — đã đo **500/500 ACK (0 retry)** trên 500 client TLS đồng thời.

**Q20. Đo multicast vs TCP thế nào, kết quả?**
`FanoutBenchmark` đo 2 góc độ bổ trợ, minh bạch hoàn toàn:
1. **Lớp datagram `ALERT_HINT` hint-only trên `en0`** (`docs/evidence/benchmark/fanout-report.json`, 8 sub × 200 msg × 512 B): TCP `1.600 writes / 823.872 B` (36 ms) vs Multicast `200 writes / 17.892 B` (25 ms) → **−87,5% writes / −97,8% bytes** trên link nguồn *(chưa gồm bước kéo TLS)*.
2. **Đo E2E tính ĐẦY ĐỦ cả hint lẫn bước kéo TLS SYNC** (`fanout-tier2-scoped10.json` & `fanout-tier2-full100.json`, 16 sub × 100 msg × 512 B trên `239.10.10.10`, **67 test `aegis-network-lab` PASS**):
   - **`scoped10` (2/16 đúng phạm vi):** `MULTICAST_HINT_PLUS_TLS_SYNC` = `500 frame / 163.901 B` (0 TLS fetch ngoài phạm vi, 1.400 hint bị bỏ qua). So với unscoped `full100` pull (`3.300 frame / 1.134.238 B`), giảm **−84,8% frame / −85,5% byte** (tránh 2.800 frame bão SYNC). So với cùng phạm vi **`TCP_SCOPED_FANOUT`** (`200 frame / 102.762 B`), tăng **+150,0% frame / +59,5% byte**.
   - **`full100` (16/16):** `3.300 frame / 1.134.238 B` vs `TCP_FANOUT` (`1.600 frame / 822.144 B`) = **+106,3% frame / +38,0% byte**.
   - *Kết luận trung thực:* Scoped Ed25519 multicast triệt tiêu bão `SYNC` ngoài phạm vi và làm kênh đánh thức phụ trợ trên LAN, chứ không thay thế độ gọn của đẩy TCP unicast theo phạm vi.

## C. Câu hỏi về phần bổ sung (Bài 6, Bài 9, kỹ thuật ngoài giáo trình & Tier-2)

Bảng đối chiếu đầy đủ Bài 1–9 → class → test → demo: `docs/report/COURSE-MAP.md`.

**Q21. Bài 6 (tuần tự hóa đối tượng) nằm ở đâu? Sao kênh chính lại dùng JSON?**
`AlertArchive` (`aegis-network-lab`, tích hợp trực tiếp vào `AegisServer` trên **TLS `:9449`**): server ghi `ObjectOutputStream.writeObject(ArrayList<AlertContent>)` trên virtual thread giới hạn bằng **`Semaphore(16)`** và `10 s` `soTimeout`; client đọc bằng `ObjectInputStream.readObject()` kèm **JEP 290 `ObjectInputFilter`** chỉ cho `ArrayList`, `AlertContent`, `java.lang.*` (chặn `HashMap`/`PriorityQueue`/`EvilGadget` trước khi `readObject` chạy). Khi bật `--require-mtls` (kể cả kèm `--lan-status`), `:9449` ép **chỉ loopback + `setNeedClientAuth(true)`** (`./run archive --client-keystore ...`, `./run archive --help` exit 0). Kênh chính dùng JSON vì liên thông JavaFX, Web 3D và **C++ ESP32-S3**, tránh gadget chain Java Serialization.

**Q22. Bài 9 (RMI) dùng thế nào, có an toàn không?**
`EbsStatsService extends Remote` có 3 hàm chỉ đọc: `overview()`, `activeAlerts()`, `recentAudit(n)`. Ở Tier-2, `EbsStatsServer` chạy **TLS Java RMI (`rmi+tls://127.0.0.1:9446/EbsStats`)**, chỉ nghe loopback (`127.0.0.1`), bật `HTTPS` endpoint ID trên client socket factory, gắn **JEP 290 `ObjectInputFilter` cả 3 nơi: server (`SERVER_FILTER`), registry (`sun.rmi.registry.registryFilter`) và client (`RmiStatsMain`)**, đồng thời hỗ trợ **`--rmi-token`** (so sánh hằng thời gian) và **`--require-mtls`** (`--client-keystore`). Không có hàm ghi nên chỉ quan sát được (`RmiStatsIntegrationTest` 5/5 chạy CLI ở JVM riêng + chặn `ForeignGadget` thật trên wire). Demo: `./run rmi` (`./run rmi --help` exit 0).

**Q23. Multicast là UDP, ai cũng gửi được. Làm sao chống giả mạo và chống bão `SYNC_REQUEST`?**
Mỗi `ALERT_HINT` được server ký Ed25519 (RFC 8032) trên chuỗi chuẩn tắc `ALERT_HINT|alertId|revision|serverId|issuedAt` (toàn tòa) hoặc `...|floorNumber|zoneCode` (theo phạm vi — khớp từng byte giữa Java `HintSigner` và C++ ESP32 `hint_listener.cpp`). Public key chỉ đến thiết bị qua `AUTH_RESULT` trong phiên TLS, không bao giờ qua UDP. `MulticastWakeup` và ESP32-S3 bỏ hint không ký, sai khóa, bị sửa, quá hạn 30 giây hoặc khác `floorNumber`/`zoneCode` trước khi tốn dù chỉ một `SYNC_REQUEST` (**0 TLS fetch ngoài phạm vi**, giảm **−84,8% frame / −85,5% byte** so với `full100` pull).

**Q24. CAP 1.2 là gì, xuất ra sao, ký số XML-DSig và kiểm chuẩn thế nào?**
Chuẩn OASIS để trao đổi cảnh báo khẩn cấp (FEMA IPAWS, Google Public Alerts). `CapXml` dựng `<alert>` bằng DOM (mọi chuỗi escape): diễn tập `status=Exercise`, cập nhật `msgType=Update` + `references`, hủy `Cancel`, báo an toàn `<responseType>AllClear</responseType>`. Ở Tier-2, `/cap/{id}.xml` được ký **W3C Enveloped XML-DSig (`RSA-SHA256`, ép duy nhất `[Transform.ENVELOPED]`)**, tắt XXE/DTD và bật `secureValidation=true`. `CapXmlTest` validate cả 3 loại bằng **`CAP-v1.2.xsd` chính thức của OASIS** và kiểm chứng sửa 1 ký tự hoặc dùng sai khóa công khai bị từ chối.

**Q25. Chống dò mật khẩu và bảo vệ xác thực thế nào?**
- **OWASP Argon2id `19 MiB` (`19.456 KiB`, `t=2, p=1`, RFC 9106)** là cấu hình **mặc định** (`ServerConfig.java`), xóa sạch bộ đệm mật khẩu (`wipeArray`).
- **`AuthRateLimiter`:** token bucket theo IP nguồn trên cả **`:9443` lẫn HA `:9448`**, 10 lần sai rồi 1 lần mỗi 3 giây. Chỉ đăng nhập **sai** mới trừ token và chạy **trước** Argon2id để chống đốt CPU; lần 11 trả `RATE_LIMITED` + audit `*_THROTTLED`.
- **`--unique-device-secrets`:** tạo secret riêng nguyên tử (`0600`) cho từng thiết bị seed (bên cạnh `ADMIN_DEVICE_ENROLL` secret 1-lần).
- **Operator `8h` absolute session TTL** (`SESSION_TTL_EXPIRED`) + **Operator Bearer lưu RAM** (zero `localStorage`, lược trường `password`).

**Q26. Giám sát hệ thống và Web 3D Eco GPU thế nào?**
- `GET /metrics` (Prometheus text 0.0.4): counters, gauges, p50/p95/p99 latency summary.
- `GET /healthz` (`:9447`): trả `200/503` với `status` (`UP`/`DOWN`/`STANDBY`), `role` (`PRIMARY`/`STANDBY`/`PROMOTED`), `db` (`true`/`false`), `haEpoch?` và `lastSyncAt?`; `GET /api/health` (`:9445`, `WebBridgeServer`) trả `ok`, `mode`, `tlsPort`, `tlsOpen`, `bridgePort`, `fleetCount`, `haRole`, `haEpoch`, `dbDialect`, `wsTls`, `mtlsRequired` và `auditHeadHash?` *(trạng thái leader fencing `AegisServer.haFenced()` là kiểm tra trong tiến trình Java, không xuất khóa JSON HTTP)*.
- WebSocket `status/1` (`:9444`) hỗ trợ **`--ws-tls` (`wss://`)** + kiểm `Origin` chặt (lowercase, `403` nếu rỗng).
- Web 3D Digital Twin (**7 tab**: Twin · Sự cố · Chaos · Báo cáo · Phễu · Vận hành · Quản trị) tích hợp **Eco GPU Mode** mặc định BẬT (`0/2/10/30` FPS thay vì `60` FPS, `DPR <= 1.5`), **Night Sky Dome**, tìm kiếm/lọc tầng trong 480 thiết bị + nút đăng xuất Admin (`POST /api/admin/logout`), **0 console error / 0 Three.js warning**, **100% VI/EN** (`61/61` dashboard tests PASS), nút **Verify Audit Chain (SHA-256)** và bộ lọc `#admin-audit-action` đủ 46 action (gồm `HA_PROMOTED`, `RECOVERY`, `SESSION_TTL_EXPIRED`).

## D. Thiết bị phần cứng (ESP32-S3 Zone Beacon) & Bảo mật Tier-2

**Q27. Thiết bị ESP32 có thật sự là client của hệ thống hay chỉ là mô hình trang trí?**
Là client EBSP/2.0 đầy đủ, chạy firmware C++ trong `firmware/zone-beacon` (`pio run` 0 lỗi, **RAM `17,9%` = `58.572 / 327.680 B`**, **Flash `20,7%` = `1.358.911 / 6.553.600 B`**): tìm server bằng `DISCOVER_EBS` (UDP `:9999`), bắt tay TLS xác minh **Internal Root CA (`certs/aegis-ca.crt`)**, kiểm chặt `SERVER_HELLO` `nonce`/`serverId` và đồng bộ UTC từ `SERVER_HELLO.serverTime`, `AUTH_DEVICE`, heartbeat, `ALERT_PUSH`/`CANCEL_PUSH`, `SYNC_REQUEST`, `DEVICE_SOS`. Đã kiểm chứng thực tế trên board thật đạt **trọn vẹn 12/12 bài thử phần cứng `H01–H12` PASS** — gồm `EMERGENCY` (`GAS_LEAK`, `232,4 ms`), `Auto-Expiry` (`15 s` TTL → `ALERT_EXPIRED` `+867,8 ms` → `ACK_CANCEL` `200,5 ms`), `H10` hard-reset LittleFS offline — **cộng thêm bài thử Active-Standby HA `kill -9` Failover vật lý PASS** (`ONLINE` trên Standby trong **`3.630,7 ms`**, `SYNC` `3.834,2 ms`, `282 ms` Standby TLS, 0 mất tin, `14/14 VALID` chuỗi audit; `docs/evidence/hardware/2026-12-25-tier2-zone-beacon.md`).

**Q28. Vi điều khiển không có kho CA gốc, không có Internet NTP và khi Primary failover sang Standby thì sao?**
Firmware nhúng **Internal Root CA (`certs/aegis-ca.crt`, `CN=AEGIS-BLD-A`)** lúc biên dịch bằng `python tools/gen_server_cert_h.py ../../certs/aegis-ca.crt` (**không bao giờ gọi `setInsecure()`**). Nhờ tin cậy Root CA thay vì 1 leaf cert cố định, khi Primary bị `kill -9` và Standby thăng cấp dùng leaf cert riêng (`aegis-standby.p12`), ESP32-S3 tự tái khám phá Standby qua UDP `:9999` sau 2 lỗi TLS và xác minh chứng chỉ Standby trong **`282 ms`** mà không cần nạp lại firmware! Khi không có NTP, `clock_utc.cpp` nạp mốc biên dịch cho bước kiểm hạn mbedTLS, rồi **bắt buộc kiểm `SERVER_HELLO` `nonce` và `serverId`** (từ chối thiếu/null → `LinkResult::BadCert`) và đồng bộ UTC từ `SERVER_HELLO.serverTime`. Hạn chế còn lại: thay Root CA mới cần nạp lại firmware.

**Q29. Mất mạng hoặc rút điện đột ngột trên ESP32-S3 thì sao?**
`ACK_USER` và toàn bộ hộp thư cảnh báo (tối đa 16 tin) được ghi nguyên tử vào **LittleFS (`/inbox.tmp` → `rename` → `/inbox.json`)** **trước** khi gửi `ACK_RECEIVED` hoặc `ACK_USER`:
- **Mất mạng (`H09`, PASS):** bấm `ACK_USER` khi server tắt vẫn lưu cờ chưa gửi; `resendPending()` gửi bù đúng 1 bản ghi sau khi nối lại (`2026-12-22-zone-beacon.md`).
- **Mất điện / Hard-reset hoàn toàn offline (`H10`, PASS — `2026-12-25-tier2-zone-beacon.md`):** tắt hẳn Primary → kích hard-reset (`rst:0x1 POWERON`) → firmware nạp **`[inbox] loaded 15 alert(s) from flash` trước khi nối Wi-Fi `3,26 s`** với 0 server đang chạy; sau khi bật lại server, `SYNC_RESULT: 0 active` và `POST /api/cancel` in `[alert] CANCELLED ...` xác nhận tin vẫn `ACTIVE` nguyên vẹn trong flash (`Test A` chuỗi audit `20/20 VALID`).

**Q30. Nếu Admin khóa tài khoản một điều hành viên đang đăng nhập thì phiên đó có bị ngắt ngay không?**
**Có.** Khi `SYSTEM_ADMIN` gửi `ADMIN_USER_TOGGLE {username, enabled: false}`, `MessageRouter.adminUserToggle` cập nhật `enabled=0` + ghi audit nối chuỗi SHA-256 trong một transaction, sau đó gọi ngay `SessionRegistry.closeUser(userId)` đóng mọi socket TLS đang mở (**đo sống `3,5 ms`**), đồng bộ với `SessionRegistry.closeDevice()`. Phía `WebBridgeServer` (`127.0.0.1:9445`, **100% Java — không còn cầu nối Python khi chạy thực tế**) dùng **Operator Bearer lưu RAM** (zero `localStorage`, TTL phiên tuyệt đối server **`8h`** → `SESSION_TTL_EXPIRED`), giới hạn `adminSessions <= 32`, có `POST /api/admin/logout`, tìm kiếm thiết bị DB & `GET /api/admin/audit/verify`, khóa auth `/api/fleet/*` và gọi server qua `LoopbackEbspClient` bật `HTTPS` endpoint ID. Phía Desktop JavaFX, `ClientApp` dùng `PopupActionController` tái sử dụng sạch qua nhiều chu kỳ `ACK_USER`, âm thanh AWT-free (`javax.sound.sampled`) và dòng trạng thái SOS riêng (`ClientAppLogicTest`).

**Q31. Chuỗi băm kiểm toán SHA-256 (`004_audit_hash_chain.sql`) chống sửa lén CSDL thế nào?**
Ngoài 2 trigger append-only (`003`, chặn `UPDATE`/`DELETE` thông thường), migration `004` (giữ nguyên **đúng 26 bảng** cho cả SQLite lẫn PostgreSQL) thêm cột `seq_no` (`UNIQUE INDEX idx_audit_events_seq_no`), `prev_hash` và `entry_hash`. `AuditRepo` tính SHA-256 trên mã hóa độ dài tường minh (`<len>:<val>;` / `null;`, chống nối chuỗi mơ hồ) trong cùng transaction với bản ghi nghiệp vụ. Kể cả khi kẻ tấn công có quyền mở thẳng tệp DB, gỡ trigger `003` và sửa 1 ký tự ở `seq_no=2`, lệnh **`./run verify-audit`** (hỗ trợ `--db`, `--pg-*`, `--help`) và nút **Verify Audit Chain** trên Web Admin lập tức phát hiện đúng dòng bị sửa (exit `1`, báo `entry_hash mismatch`, đã chứng minh sống trong `smoke-2026-12-25.log`).

**Q32. Active-Standby HA chống split-brain khi nghẽn mạng hoặc Primary cũ quay lại ra sao?**
Hệ thống kết hợp 3 lớp phòng thủ (`HaActiveStandbyIntegrationTest` **5/5 PASS** + `ServerPostgresIntegrationTest` **2/2 native PG 18.3 PASS**):
1. **Cold-start & Auth/TLS guard:** Standby chỉ được thăng cấp sau khi đã `everAuthenticated` với Primary và cấm thăng cấp khi lỗi là `SSLException`/sai secret.
2. **Monotonic persisted `haEpoch` (`1→2→3`):** mỗi lần thăng cấp ghi `HA_PROMOTED {epoch, previousPrimary, recoveredDeliveries}`, trao đổi epoch trên `HA_AUTH_OK`/`HA_HEARTBEAT`/`HA_SNAPSHOT` và hiển thị trên `/healthz` + `/api/health`; mọi heartbeat/auth mang epoch cũ hơn từ Primary quay lại đều bị từ chối.
3. **Shared-PostgreSQL leader fencing:** trong chế độ Hybrid PostgreSQL, một `Connection` keeper chuyên biệt (`tcpKeepAlive=true`, mở khóa & đóng cuối cùng trong `AegisServer.close()`) giữ `SELECT pg_try_advisory_lock(hashtext('aegis_ha_leader:' || ?))` — ngăn tuyệt đối Primary thứ hai khởi động song song hoặc Standby bị chia cắt mạng tự thăng cấp trong khi Primary vẫn giữ khóa.
