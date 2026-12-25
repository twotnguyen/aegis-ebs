# TEST PLAN — ánh xạ kiểm thử tự động, acceptance, Tier-2, phần cứng & chaos

Chạy toàn bộ bộ kiểm thử trên nhánh `main` CI đạt **695 / 695 test tự động PASS** (0 fail/error/skip):
- **Java (`mvn -B -ntp verify`, 7 module): `609` test** — `aegis-protocol` **57** · `aegis-core` **76** · `aegis-persistence` **81** *(gồm 5/5 native PostgreSQL 18.3)* · `aegis-network-lab` **67** · `aegis-server` **199** *(gồm 2/2 native PostgreSQL 18.3 kèm `pg_try_advisory_lock` fencing + 5/5 HA epoch/failover + `+10` hồi quy PR #23–#24)* · `aegis-client` **109** *(gồm `+13` hồi quy PR #23–#24)* · `aegis-simulator` **20**. Surefire XML trong `<module>/target/surefire-reports/` cho số liệu chính xác.
- **Dashboard (`cd aegis-dashboard && npm test && npm run build`): `61` test** (`node --test` + Vite 8.3.8 build OK, 7 tab, Eco GPU, Night Sky Dome, Admin Search/Logout/Audit Verify UI, 0 console error / 0 Three.js warning, 100% VI/EN; `+9` test PR #24).
- **Python integration/regression scripts (`pytest -v scripts/test-task2.py scripts/test-admin-bridge.py`): `25` test** (`14 + 11`).
- *(Lưu ý đối chiếu: nhật ký lưu trữ [`docs/evidence/verify/verify-2026-12-25.log`](../evidence/verify/verify-2026-12-25.log) ghi nhận mốc nền Tier-2 **`663 / 663` PASS** = `586` Java trên `83` surefire XML + `52` Dashboard + `25` Python; sau đó PR #23–#24 bổ sung **`+32` test hồi quy** [`+10` server, `+13` client, `+9` dashboard] đưa `main` CI lên **`695 / 695` PASS**.)*
- **Phần cứng thật ESP32-S3 (`firmware/zone-beacon`):** `pio run` 0 lỗi (RAM `17,9%` `58.572 B`, Flash `20,7%` `1.358.911 B`), **12/12 `H01–H12` + chuyển đổi HA `kill -9` `3,63 s` PASS**.

## 1. Acceptance (từ `docs/plan/ACCEPTANCE_TEST_MATRIX.csv`, 30 test)
| Test | Kịch bản | Module phụ trách | Lệnh/verify |
|---|---|---|---|
| T-01..04 | Framing fragment/coalesce/oversize/invalid (`<= 64 KiB`, `ADMIN_QUERY <= 50 KiB`) | `aegis-protocol`, `aegis-server` | `mvn -pl aegis-protocol test` (`FrameCodecStreamTest`/`ValidationTest` 57) + `AdminFrameBudgetTest` |
| T-05,06 | TLS cert giả / Internal Root CA / mTLS / device disabled | `aegis-server`, `aegis-client` | `TlsLoopbackIntegrationTest`, `ClientMtlsAndDiscoveryTest`, `ClientTlsSmokeTest` |
| T-07 | RBAC out-of-scope (5 vai trò, deny-by-default) | `aegis-core`, `aegis-server` | `ScopedRBACTest` + `RbacServiceTest` + `ServerSecurityFixesTest` |
| T-08 | Target snapshot floors 4–6 | `aegis-core`, `aegis-persistence` | `TargetResolverTest` + `TransactionalPublisherTest` |
| T-09,10 | `requestId` idempotency/conflict | `aegis-persistence` | `TransactionalPublisherTest` + `PeerReviewFixesTest` |
| T-11,12 | Durable inbox / `ACK_RECEIVED` ≠ `ACK_USER` | `aegis-client` | `InboxStoreTest` + `ClientEngineTest` + `ClientAppLogicTest` |
| T-13,14 | Retry drop ACK (`3s/6s/12s + jitter`) / dedup | `aegis-core`, `aegis-server` | `RetryPolicyTest` + `FanoutEngineTest` + chaos C01/C03 |
| T-15,16,17 | Reconnect / expire / cancel tombstone | `aegis-server`, `aegis-client` | `TlsLoopbackIntegrationTest` + `ClientEngineTest` + chaos C04/C05 |
| T-18,19 | Crash recovery & Active-Standby HA | `aegis-persistence`, `aegis-server` | `RecoveryScannerTest` + `TlsLoopbackIntegrationTest` + `HaActiveStandbyIntegrationTest` |
| T-20,21 | 100–500 client / latency p50/p95/p99 | `aegis-simulator`, `aegis-server` | `276dedf5` (100 client), `12299999843e` (150 client), `tier2-500client-bench.json` (`500/500 ACK`, 0 retry) |
| T-22 | Priority burst (`CRITICAL` vs `INFO`, `MAX_BURST=8`) | `aegis-core`, `aegis-server` | `PrioritySchedulerTest` + E1 (`cdc4c40107b1.json`: `176,5 ms` vs `10,9 s`) |
| T-23 | Slow client queue (`BoundedWriterQueue` 256) | `aegis-server` | `BoundedWriterQueueTest` + `TlsLoopbackIntegrationTest` |
| T-24,25 | UDP spoof / multicast block & scoped Ed25519 | `aegis-network-lab` | `DiscoveryTrustTest`, `AlertHintScopeTest`, `UnicastFallbackTest`, `FanoutBenchmarkTest` |
| T-26,27 | Digital twin 3D (7 tab) counts / replay | `aegis-dashboard`, `aegis-server` | `npm test` (**61/61**) + WS `status/1` contract + LIVE evidence |
| T-28 | Secrets in logs | `aegis-server` | `ServerSecurityFixesTest` + log scan |
| T-29 | Deterministic chaos | `aegis-simulator` | `FaultInjectorTest` + seeded runs (`C01–C05`) |
| T-30 | Fresh install (`< 30 min`, NFR-015) | `scripts/`, `README.md` | `docs/evidence/fresh-install/fresh-1795688539/report.json` (`451 s` cold) |

## 2. Kiểm thử mở rộng & Tier-2 (`2A + Hybrid`, PR #22–#24)
| Tính năng | Test | Kiểm chứng |
|---|---|---|
| **Active-Standby HA (`:9448`) & chống split-brain** | `HaActiveStandbyIntegrationTest` (5/5), live `kill -9` (`smoke-2026-12-25.log`, `smoke-mtls-2026-12-25.log`) | Nhân bản `VACUUM INTO` + SHA-256 + `haEpoch` đơn điệu (`1→2→3`), cấm thăng cấp khi `SSLException`; failover **`1,99 s`** chuẩn / **`2,39 s`** mTLS / **`3,63 s`** ESP32-S3 (`14/14 VALID`) / **`9,998 s`** xuyên máy Mac→Win (`402/402 VALID`), 0 mất tin |
| **Hybrid Persistence PostgreSQL 18.3 + `pg_try_advisory_lock`** | `PostgresHybridIntegrationTest` (5/5), `ServerPostgresIntegrationTest` (2/2) | Đúng **26 bảng** (`db/001..004 == db/pg/001..004`), HikariCP, khóa lãnh đạo phân tán chặn tuyệt đối dual-active Primary/Standby |
| **SHA-256 Audit Hash-Chain (`004_audit_hash_chain.sql`)** | `AuditHashChainTest`, `./run verify-audit`, `GET /api/admin/audit/verify` | Cột `seq_no` (`UNIQUE`), `prev_hash`, `entry_hash` mã hóa độ dài tường minh; phát hiện sửa 1 byte (exit `1`, báo đúng `seq`), xác nhận `1.003/1.003` sau tải 500 client |
| **PKI Internal Root CA, mTLS, WSS & OWASP Argon2id `19 MiB`** | `ClientMtlsAndDiscoveryTest`, `Tier2SecurityAndFeaturesTest`, `Argon2idHasherTest` | `certs/aegis-ca.p12/.crt` + leaf `CN=AEGIS-BLD-A` (`serverAuth,clientAuth` node; `clientAuth` client), `HTTPS` SAN + `SERVER_HELLO` `nonce`/`serverId` chặt (Java & ESP32), `--require-mtls`, `--ws-tls` (`wss://`, strict Origin `403`), Argon2id mặc định `19 MiB` (`19.456 KiB`), `--unique-device-secrets` (`0600`), Operator `8h` TTL |
| **Scoped Ed25519 Multicast + Discovery (Bài 7, 8)** | `UdpChannelsIntegrationTest`, `HintSignerTest`, `AlertHintScopeTest`, `MulticastWakeupTest`, `FanoutBenchmarkTest` | Discovery trả IP/cổng TLS + xác minh 2 bước `discoverTrusted()`; hint ký Ed25519 kèm `floorNumber`/`zoneCode` lọc ngoài phạm vi (`fanout-tier2-scoped10.json`: `500` frame / `163.901 B`, **−84,8% / −85,5%** vs Full 100% pull, **+150,0% / +59,5%** vs `TCP_SCOPED_FANOUT`) |
| **Bài 6 — TLS `AlertArchive` (`:9449`)** | `AlertArchiveTest` (10/10), `Tier2SecurityAndFeaturesTest` | `ObjectOutputStream`/`ObjectInputStream` trên TLS với `Semaphore(16)` + `10s` `soTimeout` + **JEP 290 `ObjectInputFilter`** (chặn `HashMap`/`PriorityQueue`/`EvilGadget`) + ép loopback & mTLS khi `--require-mtls` |
| **Bài 9 — TLS RMI (`rmi+tls://127.0.0.1:9446/EbsStats`)** | `RmiStatsIntegrationTest`, `Tier2SecurityAndFeaturesTest` | Lookup TLS thật trên loopback; **3-sided JEP 290** (`SERVER_FILTER`, `sun.rmi.registry.registryFilter`, client filter), CLI chạy JVM riêng, hỗ trợ `--rmi-token` & `--require-mtls` |
| **CAP 1.2 + W3C Enveloped XML-DSig & HTTP (`:9447`)** | `CapXmlTest`, `HttpApiIntegrationTest` | XML `Alert`/`Update`/`Cancel`/`AllClear` hợp lệ theo `CAP-v1.2.xsd` chính thức và ký **W3C Enveloped XML-DSig (`RSA-SHA256`)** (tắt XXE/DTD, từ chối khi sửa 1 ký tự hoặc sai khóa); `/cap/*`, `/metrics`, `/healthz` |
| **Quản trị RBAC, chống brute-force & cắt socket tức thì** | `AdminCommandsIntegrationTest`, `AuthRateLimiterTest`, `AuthRateLimitIntegrationTest` | Chỉ `SYSTEM_ADMIN`; grant/revoke & khóa user/device có hiệu lực ngay (`SessionRegistry.closeUser/Device` cắt TLS trong **`3,5 ms`**); lần sai thứ 11 trên `:9443/:9448` trả `RATE_LIMITED` trước Argon2id |
| **Java `WebBridgeServer` (`:9445`), `ADMIN_QUERY <= 50 KiB` & Hồi quy 3 thiết bị (PR #23–#24)** | `WebBridgeServerTest`, `AdminFrameBudgetTest`, `ServerPolishRegressionTest`, `ClientAppLogicTest`, `OperatorAppLogicTest`, `OperatorSessionTest`, `aegis-dashboard` (**61/61**) | **Không dùng cầu nối Python khi chạy thực tế** (`WebBridgeServer` 100% Java loopback, RAM-only Bearer, 8h TTL, `POST /api/admin/logout`, Admin search/Audit Verify); `ADMIN_QUERY(DEVICES) <= 50 KiB` + DB `totalCount`/`query`/`floorNumber`; `ClientApp` `PopupActionController` đa chu kỳ `ACK_USER` + AWT-free `javax.sound.sampled`; `OperatorApp` `150/N`; Web 3D 7 tab Eco GPU + Night Sky Dome (**0 console error / 0 Three.js warning**). Kịch bản Python `scripts/test-task2.py` (14) + `scripts/test-admin-bridge.py` (11) = **25 test** kiểm thử tích hợp/hồi quy |

## 3. Kiểm thử phần cứng thật: ESP32-S3 Zone Beacon (`12/12 H01–H12` + HA `3,63 s` PASS)

Firmware `firmware/zone-beacon` (PlatformIO/C++, `pio run` 0 lỗi, **RAM `17,9%` = `58.572 B`**, **Flash `20,7%` = `1.358.911 B`**, ghim **Internal Root CA `certs/aegis-ca.crt`**, kiểm chặt `SERVER_HELLO` `nonce`/`serverId`, `TLS_FAILS_BEFORE_REDISCOVER = 2`) được kiểm chứng trực tiếp trên board thật `DEV-A-F05-A-02` đối chiếu log serial, `/metrics`, `device_acks` và chuỗi băm audit SHA-256 của server. Bằng chứng chi tiết: [`docs/evidence/hardware/2026-12-25-tier2-zone-beacon.md`](../evidence/hardware/2026-12-25-tier2-zone-beacon.md) (Tier-2, đóng trọn `H10` + HA failover `3,63 s`) và [`docs/evidence/hardware/2026-12-22-zone-beacon.md`](../evidence/hardware/2026-12-22-zone-beacon.md) (nền tảng `H01–H09`, `H11–H12`).

| Mã | Hạng mục | Kết quả |
|---|---|---|
| H01 | Discovery UDP `:9999`, TLS ghim **Internal Root CA (`certs/aegis-ca.crt`)**, kiểm chặt `SERVER_HELLO` `nonce`/`serverId`, đồng bộ UTC offline, `AUTH_DEVICE`, heartbeat | **Đạt** (`TLS 282–319 ms`) |
| H02 | `CRITICAL`: LED đỏ nháy nhanh, còi 5 nhịp/3s, màn hình theo mức ưu tiên | **Đạt** |
| H03 | `ACK_RECEIVED` + `ACK_USER` bằng nút cứng, server ghi nhận | **Đạt** |
| H04 | `ACK_USER` bằng chạm màn hình | **Đạt** |
| H05 | Giữ SOS 3 giây gửi `DEVICE_SOS`, server báo đúng tầng/zone (bền 30 phút qua restart) | **Đạt** |
| H06 | `WARNING` (LED vàng + 2 bíp chậm) | **Đạt** |
| H07 | `INFO` (còi một tiếng không lặp) & `ALL_CLEAR` (màn hình xanh lá) | **Đạt** |
| H08 | Hủy cảnh báo, chuyển sang cảnh báo kế tiếp, về màn hình chờ | **Đạt** |
| H09 | Tắt server, xác nhận lúc offline, bật lại: tự nối lại và gửi bù `ACK_USER` đúng một lần | **Đạt** |
| H10 | **`EMERGENCY` (`232,4 ms`), `Auto-Expiry` 15 s TTL (`ACK_CANCEL` `200,5 ms`), hard-reset/mất điện offline LittleFS (nạp 15 cảnh báo từ flash trong `3,26 s` trước khi nối Wi-Fi, 0 mất tin, `20/20 VALID` audit)** | **Đạt** *(nguyên mẫu 1 board; cấp phát hàng loạt & OTA ký số nằm ngoài phạm vi)* |
| H11 | Kiểm `ALERT_HINT` scoped Ed25519 (`floorNumber`/`zoneCode`, 30 s, chống phát lại, gói hỏng), hint chuyển tiếp bằng unicast | **Đạt** |
| H12 | Nhận multicast `239.10.10.10` trực tiếp qua router mạng thử | **Đạt** sau khi đổi router sang `Multicast Mode = Disable` (với Snooping: 0/100 gói, cảnh báo không mất nhờ TLS) |
| HA-HW | **Active-Standby HA `kill -9` Failover vật lý trên ESP32-S3:** Standby thăng cấp `2,91 s` → ESP32 khám phá Standby (`:19443`) `3,05 s` → xác minh leaf cert Standby bằng `aegis-ca.crt` (`282 ms`) → `ONLINE` **`3,63 s`** → `SYNC` `3,83 s`, 0 mất tin, `14/14 VALID` audit | **Đạt (`3,63 s`)** |

## 4. Chaos C01–C16 (blueprint §12)
C01 drop ACK · C02 delay ACK · C03 duplicate · C04 disconnect 20% · C05 reconnect · C06 kill sau commit · C07 kill sau write · C08 unauthorized · C09 cert giả · C10 oversize fuzz · C11 priority burst · C12 cancel offline · C13 UDP forged · C14 multicast block · C15 SQLite contention · C16 slow client.

| ID | Kết quả | Bằng chứng |
|---|---|---|
| C01 | **ĐO THẬT** — lossy: 15 ACK drop → 15 retry, ACK 49/50 (98%), 1 FAILED ở attempt 4; p50/p95/p99 = 493/6026/13575 ms; seed 42, runId `e1943406` | `docs/evidence/chaos/lossy.json`, `docs/evidence/chaos/runs/lossy-e1943406/` |
| C02 | **ĐO THẬT** — delayed: 50 ACK delay, ACK 50/50, 0 retry; 1585/2703/2707 ms; runId `d04af662` | `docs/evidence/chaos/delayed.json` |
| C03 | **ĐO THẬT** — duplicate: 22 ACK trùng bị khử, ACK 100%; 189/301/306 ms; runId `04c97420` | `docs/evidence/chaos/duplicate.json` |
| C04 | **ĐO THẬT** — flaky: 21 disconnect → 21 reconnect, ACK 100%; 599/1016/1033 ms; runId `8e92ca3c` | `docs/evidence/chaos/flaky.json` |
| C05 | **ĐO THẬT** — mixed: 13 reconnect, ACK 100%, 12 retry; 1286/3506/5008 ms; runId `3fe99b11` | `docs/evidence/chaos/mixed.json` |
| C06 | PASS (unit/integration) — commit trước enqueue; recovery giao lại | `RecoveryScannerTest`, `TlsLoopbackIntegrationTest.crashRecoveryRedeliversAfterRestart` |
| C07 | PASS — pending ACK gửi lại sau reconnect, dedup phía server | `ClientEngineTest.crashBetweenCommitAndAckResendsPendingAckOnReconnect` |
| C08 | PASS — deny-by-default + audit | `ScopedRBACTest`, `RbacServiceTest`, `ServerSecurityFixesTest` |
| C09 | PASS — PKIX từ chối cert lạ | `ClientTlsSmokeTest`, `DiscoveryTrustTest`, probe review-c |
| C10 | PASS — chặn oversize trước cấp phát; UTF-8 dị dạng bị từ chối | `FrameCodecValidationTest`, `FrameCodecStreamTest`, probe review-a |
| C11 | PASS — flood 5000 CRITICAL vẫn relief đúng chu kỳ | `PrioritySchedulerTest`, `BoundedWriterQueueTest`, probe review-a |
| C12 | PASS — tombstone hủy không hồi sinh alert cũ | `TlsLoopbackIntegrationTest`, `ClientEngineTest` |
| C13 | PASS — `discoverTrusted()`: nonce echo + `CN==AEGIS-BLD-A` + `HTTPS` SAN + strict `SERVER_HELLO` `nonce`/`serverId` (Java & ESP32-S3) | `DiscoveryTrustTest`, `DiscoveryNonceEchoTest`, `ClientMtlsAndDiscoveryTest` |
| C14 | PASS — unicast fallback; benchmark `en0` hint-only (−87,5% gói / −97,8% byte) & Tier-2 E2E Scoped 10% (`500` frame / `163.901 B`: −84,8% / −85,5% vs Full 100% pull, +150,0% / +59,5% vs `TCP_SCOPED_FANOUT`) | `UnicastFallbackTest`, `MulticastLoopbackTest`, `FanoutBenchmarkTest`, `docs/evidence/benchmark/fanout-tier2-scoped10.json`, `fanout-report.json` |
| C15 | PASS — 26 bảng FK sạch đồng nhất SQLite WAL & PostgreSQL 18.3, first-open mutex, `pg_try_advisory_lock` | `DbTest`, `PeerReviewFixesTest$ConcurrentFirstOpen`, `PostgresHybridIntegrationTest` (5/5), `ServerPostgresIntegrationTest` (2/2) |
| C16 | PASS — eviction ưu tiên + `SLOW_CLIENT_DISCONNECT` audit | `BoundedWriterQueueTest`, `TlsLoopbackIntegrationTest.slowClientIsDisconnectedWhenQueueOverflows` |

C01–C05: fleet 50, seed 42, ports 29443/29444, Apple M3 Pro/Java 24.0.1; mọi run có `failed=[]`. C06–C16 **không có file chaos-run riêng**; bằng chứng là surefire XML trong `docs/evidence/verify/<module>/` và probe trong `docs/reviews/`. Không tuyên bố "đã pass" cho kịch bản chưa có bằng chứng.
