# AEGIS-EBS — Advanced Emergency Governance & Intelligent Signaling

**Hệ thống thông báo khẩn cấp cho tòa nhà văn phòng (Emergency Broadcast System)** — đồ án học phần **CMP180 · Lập trình mạng máy tính** (HUTECH).

> 🌐 **Ngôn ngữ / Language:** **Tiếng Việt** (bản này) · [English](README.en.md) · [Hướng dẫn song ngữ](docs/design/I18N.md) · [Tất cả tài liệu Anh ngữ](docs/en/README.md)

> ⚠️ **SIMULATION / TRAINING ONLY.** Đây là nguyên mẫu học thuật, **không** thay thế hệ thống báo cháy, phát thanh sơ tán hay thiết bị cảnh báo an toàn sinh mạng đã được chứng nhận. Không phát cảnh báo giả tới người không tham gia demo.

Một trung tâm chỉ huy phát cảnh báo khẩn cấp tới hàng trăm client trong LAN, **có ưu tiên, xác nhận 2 tầng, gửi lại idempotent, khôi phục sau sự cố, phân quyền RBAC, nhật ký truy vết**, kèm **digital twin 3D**, **phòng thí nghiệm lỗi mạng (chaos lab)** và **thí nghiệm multicast thật** — tất cả xây bằng **Java Socket tự cài đặt giao thức**, không dùng broker/cloud push làm kênh chính.

---

## Đề tài và cách đối chiếu tiêu chí

> **Đề tài:** *Hệ thống thông báo khẩn cấp cho tòa nhà văn phòng (Emergency Broadcast System).* Xây dựng hệ thống server phát thông báo khẩn cấp đến nhiều client trong mạng, hỗ trợ mức độ ưu tiên, xác nhận đã nhận, gửi lại khi thất bại, ghi nhật ký và phân quyền người được phép phát thông báo.
>
> **Chấm 2 mức:** nền tảng môn Lập trình mạng máy tính **70%**; mức độ hoàn thiện, chuyên nghiệp (giao diện và chức năng) **30%**. Được kết hợp kiến thức, kỹ thuật ngoài môn để có sản phẩm hoàn thiện.

| Yêu cầu của đề tài | Hiện thực | Xem thêm |
|---|---|---|
| Server phát đến nhiều client trong mạng | Server TLS fanout theo tòa nhà / tầng / zone tới client JavaFX, simulator 100–1000 agent, dashboard 3D và thiết bị ESP32 thật | `docs/design/ARCHITECTURE.md` |
| Mức độ ưu tiên | 4 mức `CRITICAL > EMERGENCY > WARNING > INFO`, lập lịch chống starvation; mỗi mức có nhịp còi và màu đèn riêng trên thiết bị | `docs/design/PROTOCOL.md` |
| Xác nhận đã nhận | ACK 2 tầng: `ACK_RECEIVED` (máy đã lưu bền vững) tách khỏi `ACK_USER` (người đã bấm) | `docs/report/TEST-PLAN.md` |
| Gửi lại khi thất bại | Retry idempotent 3s/6s/12s + jitter, `deliveryId` ổn định, khử trùng, khôi phục sau sự cố | `docs/design/CHAOS-DESIGN.md` |
| Ghi nhật ký | Audit append-only trong cùng transaction với lệnh, metrics p50/p95/p99, Prometheus | `docs/design/SECURITY.md` |
| Phân quyền người phát | RBAC theo phạm vi (tòa nhà / tầng), kiểm ở server mỗi lệnh; lệnh duyệt/thu hồi grant do server thực thi | `docs/design/SECURITY.md` |

| Tiêu chí | Cách đáp ứng | Tài liệu |
|---|---|---|
| **Nền tảng LTM (70%)** | Bài 1–9: TCP/UDP, luồng I/O, đa luồng, `InetAddress`, `Socket`/`ServerSocket`, đa client và tuần tự hóa đối tượng, `DatagramSocket`, `MulticastSocket`, RMI. Giao thức ứng dụng EBSP/2.0 tự cài đặt trên Java Socket, không dùng broker | `docs/report/COURSE-MAP.md` (bài, class, test, lệnh demo) |
| **Hoàn thiện, chuyên nghiệp (30%)** | Giao diện: dashboard 3D digital twin (**Eco GPU Mode** tự điều tiết FPS 0/2/10/30/60, đỏ nhấp nháy + beacon theo `activeAlerts`, tooltip 40 phòng, click phòng chọn đích, HUD `aria-pressed`, 1 Legend 5 trạng thái có `INFO #38bdf8`, 100% song ngữ VI/EN, Operator Bearer lưu RAM + nút Verify Audit Chain + bộ lọc `HA_PROMOTED`/`RECOVERY`/`SESSION_TTL_EXPIRED`), desktop JavaFX `OperatorApp` & `ClientApp`, màn hình cảm ứng + màn xanh `ALL_CLEAR` trên ESP32-S3 chạy 100% LAN offline. Chất lượng Tier-2: **663/663 test tự động PASS**, **12/12 kiểm chứng phần cứng ESP32-S3 thật** (`H01–H12`, gồm `H10` LittleFS & **HA failover vật lý 3,63 s**), Active-Standby HA failover tiến trình **1,99 s** (thường) / **2,39 s** (mTLS) với `haEpoch` đơn điệu + PG advisory lock fencing, **500/500 ACK** thực đo, PostgreSQL 18.3 Hybrid, chuỗi băm SHA-256 kiểm toán, CAP 1.2 XML-DSig, peer-review PASS 0 lỗi mở | `docs/evidence/`, `docs/report/BAO-CAO.md` |
| **Kỹ thuật ngoài môn** | Internal Root CA + mTLS + `wss://`, Ed25519, CAP 1.2 XML-DSig, SHA-256 Audit Hash-Chain, OWASP Argon2id 19 MiB, Prometheus, WebSocket tự cài đặt, Hybrid SQLite WAL + PostgreSQL/HikariCP, Active-Standby HA TLS (`:9448`), Sharded FanoutEngine, virtual threads, chaos lab, vi điều khiển ESP32-S3 | `docs/report/COURSE-MAP.md` mục 2 |

### Hình ảnh

| Digital twin 3D (LIVE) | Admin console |
|---|---|
| ![Digital twin 3D theo trạng thái thật](docs/evidence/dashboard/twin-live-overview.png) | ![Admin console](docs/evidence/dashboard/admin-console-live.png) |

Video demo 12 phút: [`docs/evidence/video/aegis-ebs-demo.mp4`](docs/evidence/video/aegis-ebs-demo.mp4). Mục lục toàn bộ tài liệu: [`docs/README.md`](docs/README.md).

---

## 1. Tính năng

**Lõi tin cậy (P0):**
- Broadcast cảnh báo theo tòa nhà / tầng / zone (target snapshot bất biến).
- 4 mức ưu tiên `CRITICAL > EMERGENCY > WARNING > INFO`, lập lịch fairness chống starvation.
- **ACK 2 tầng tách biệt:** `ACK_RECEIVED` (client lưu bền vững) ≠ `ACK_USER` (người bấm xác nhận).
- Retry idempotent (3s/6s/12s + jitter, tối đa 3 lần) với `deliveryId` ổn định, `messageId` mới mỗi attempt; chống trùng lặp + tombstone hủy/hết hạn.
- Reconnect + SYNC (latest revision, không hồi sinh bản tin cũ); crash recovery từ SQLite WAL (`RecoveryScanner` cho alerts/deliveries + **SOS bền vững qua server restart**: `DEVICE_SOS` lưu JSON trong `audit_events` và `StatusFeedService.init()` tái nạp trong cửa sổ 30 phút, giữ nguyên 26 bảng).
- RBAC theo scope (tách bạch hoàn toàn building-wide `floorId == null` với quyền theo tầng) kiểm ở server mỗi lệnh; audit append-only; metrics p50/p95/p99 + `aegis_slow_client_drops_total`.

**Showcase (P1):**
- **Digital twin 3D** (Three.js): 10 tầng × 4 zone đổi màu **đỏ nhấp nháy + beacon** theo `activeAlerts`/`userAcknowledged`, **tooltip 40 phòng thật**, **click trực tiếp phòng 3D chọn đích Operator**, HUD `aria-pressed` độc lập, 1 Legend 5 trạng thái có `INFO #38bdf8`, 100% song ngữ VI/EN; timeline/replay sự cố; chaos panel; reports/export; delivery funnel nhận `received`/`acknowledged` thật.
- **Network Chaos Lab:** drop/delay/duplicate ACK, disconnect, server restart — đo lường tái lập bằng seed.
- **Multicast trên luồng chính (Bài 8):** mỗi lần publish/update, server phát đúng 1 gói **scoped `ALERT_HINT`** (kèm `floorNumber`/`zoneCode` ký Ed25519) tới `239.10.10.10:9998` (TTL 1). Client (`ClientApp` & ESP32-S3) lọc bỏ hint ngoài phạm vi của mình (chống bão `SYNC_REQUEST`) và kéo nội dung qua TLS khi đúng phạm vi. Hint không mang nội dung và không được tin; TLS push + ACK/retry vẫn là đường dự phòng khi mạng chặn UDP. Client JavaFX có dòng **Fast channel** đếm hint/SYNC để thấy được khi demo.
- **UDP discovery (Bài 7):** `--host auto` broadcast `DISCOVER_EBS` lên cổng 9999. Server trả IP LAN và cổng TLS; kết nối TLS có pin truststore mới là cổng tin cậy.
- **Serialization qua TLS (Bài 6):** `AlertArchive` phục vụ qua **TLS `:9449`** (bounded virtual threads `Semaphore(16)` + JEP 290 `ObjectInputFilter` allow-list chặn gadget). Cố ý tách khỏi giao thức chính (JSON). Chạy: `./run archive`.
- **TLS RMI (Bài 9):** server export remote object `EbsStatsService` chỉ đọc qua **TLS (`rmi+tls://127.0.0.1:9446/EbsStats`)**, chỉ nghe loopback, gắn **JEP 290 `ObjectInputFilter` cả server (`SERVER_FILTER`), registry lẫn client (`RmiStatsMain`)**, hỗ trợ `--rmi-token` và `--require-mtls` (`--client-keystore`). Chạy: `./run rmi`.
- **Active-Standby HA (`:9448`) & Hybrid Persistence (Tier-2):** mặc định chạy Edge SQLite WAL zero-Docker, có thể bật 2 node `./run ha-primary` + `./run ha-standby <host>:9448` (`VACUUM INTO` snapshot qua TLS, `haEpoch` đơn điệu lưu bền vững + từ chối stale-epoch chống split-brain; `kill -9` failover đo thật **1,99 s** thường / **2,39 s** dưới `--require-mtls` / **3,63 s** trên ESP32-S3 thật, 0 cảnh báo mất) hoặc chuyển Enterprise Hybrid PostgreSQL + HikariCP (`./run postgres` / `docker-compose.yml` tùy chọn) với khóa lãnh đạo `pg_try_advisory_lock` dùng chung đúng **26 bảng**.
- **Chuỗi băm SHA-256 kiểm toán & CAP 1.2 XML-DSig:** migration `004_audit_hash_chain.sql` giữ nguyên 26 bảng, mã hóa độ dài tường minh (`null;` / `<len>:<val>;`), kiểm định bằng `./run verify-audit` và nút trong tab Admin; `/cap/{id}.xml` ký **W3C Enveloped XML-DSig (RSA-SHA256)** (`[Transform.ENVELOPED]`, validate XSD `CAP-v1.2.xsd`).
- **Internal Root CA + mTLS + `wss://` + OWASP Argon2id 19 MiB:** `scripts/gen-server-cert.sh` tạo Internal Root CA (`aegis-ca.p12`/`.crt`) + node (`serverAuth,clientAuth`) + client mTLS (`clientAuth`); cả client Java lẫn firmware ESP32-S3 ép khớp chặt `SERVER_HELLO` `nonce`/`serverId` (từ chối khi thiếu/null) cùng `HTTPS` SAN; hỗ trợ `--ws-tls`, `--require-mtls`, `--unique-device-secrets`, Operator Bearer lưu RAM + TTL tuyệt đối 8 giờ.
- **Sharded `FanoutEngine` (4 worker theo `deviceId`) & Eco GPU 3D Twin:** thực đo **500 client TLS** đạt **500/500 ACK (100%)**, 0 retry, `POST /api/publish` **32,79 ms**, DB `p50=428,30 ms / p95=828,97 ms / p99=855,13 ms`, chuỗi audit **1.003/1.003** hợp lệ; dashboard 3D có công tắc **Eco GPU** tự điều tiết FPS (0/2/10/30 vs 60).
- **Multicast + TLS SYNC Pull (đánh đổi trung thực, so sánh ngang phạm vi):** đo thật 16 subscriber × 100 message × 512 B trên `239.10.10.10`: **Scoped 10%** (`fanout-tier2-scoped10.json`, 2/16 đúng phạm vi, 0 TLS fetch ngoài phạm vi, 1.400 hint bị lọc) tốn `500 frame / 163.901 B` — **giảm −84,8% frame / −85,5% byte** so với `Full 100%` kéo TLS không lọc (`3.300 frame / 1.134.238 B`, loại bỏ 2.800 frame bão SYNC), nhưng **tăng +150,0% frame / +59,5% byte** so với `TCP_SCOPED_FANOUT` cùng phạm vi 2/16 (`200 frame / 102.762 B`), chứng minh minh bạch vai trò kênh đánh thức phụ trợ của multicast; **Full 100%** toàn tòa (`fanout-tier2-full100.json`) tăng **+106,3% frame / +38,0% byte** so với `TCP_FANOUT` (`1.600 frame / 822.144 B`).

## 2. Kiến trúc

Modular monolith Java, 4 plane: **command** (dashboard/operator) · **delivery** (TCP/TLS fanout + ACK/retry) · **persistence/observability** (SQLite WAL + audit + metrics) · **discovery/experiment** (UDP/multicast, không tin cậy).

| Module | Vai trò | Test |
|---|---|---:|
| `aegis-protocol` | EBSP/2.0: framing length-prefix + DTO + validation | 57 |
| `aegis-core` | AckLedger, RetryPolicy, DedupIndex, ScopedRBAC, TargetResolver, PriorityScheduler | 76 |
| `aegis-persistence` | Hybrid SQLite WAL + PostgreSQL/HikariCP (`001..004`, đúng 26 bảng), SHA-256 Audit Hash-Chain, atomic `recordAttemptAndMarkSent`, transactional publish, recovery (gồm 5/5 native PostgreSQL 18.3 IT) | 81 |
| `aegis-server` | TLS gateway (Internal Root CA, `--require-mtls`), Active-Standby HA (`:9448`, `HaReplicationServer`/`HaStandbyAgent`, `haEpoch` đơn điệu + PG `pg_try_advisory_lock` fencing, 5/5 HA epoch/failover test), Sharded `FanoutEngine` (4 workers), OWASP Argon2id 19 MiB, Operator absolute TTL 8h, `WebBridgeServer` (`:9445`, Operator/Admin Bearer RAM-only, `/api/admin/audit/verify`), `StatusFeedServer` (`ws://`/`--ws-tls` `wss://`, Origin chặt), CAP 1.2 XML-DSig, TLS RMI (`:9446` + JEP 290), TLS `AlertArchive` (`:9449`, ép loopback + mTLS khi `--require-mtls`), `AuditVerifyMain` (gồm 2/2 native PostgreSQL 18.3 IT) | 189 |
| `aegis-client` | JavaFX desktop `ClientApp` & `OperatorApp`, `TlsSupport.createVerifiedSocket` (`HTTPS` SAN + `SERVER_HELLO` `nonce`/`serverId` + mTLS), HA failover reconnect, durable inbox, ACK 2 tầng, scoped multicast wakeup | 96 |
| `aegis-simulator` | Headless simulator 1–1000 agent (thực đo 500 client = 500/500 ACK, 0 retry) + fault injection | 20 |
| `aegis-network-lab` | UDP discovery (`discoverTrusted()`), scoped Ed25519 multicast + benchmark `MULTICAST_HINT_PLUS_TLS_SYNC` vs `TCP_SCOPED_FANOUT` & `TCP_FANOUT`, TLS `AlertArchive` (Bài 6, JEP 290) | 67 |
| `aegis-dashboard` | Web Vite + Three.js 3D twin (**Eco GPU Mode**, đỏ nhấp nháy + beacon, tooltip 40 phòng, click phòng 3D), Command Center v2 (Operator Bearer RAM-only, Verify Audit Chain, lọc `HA_PROMOTED`/`RECOVERY`/`SESSION_TTL_EXPIRED`, HA/DB/mTLS badges, 100% VI/EN), timeline/chaos/reports/funnel | 52 |
| `firmware/zone-beacon` | Thiết bị ESP32-S3 (C++/PlatformIO, `pio run` 0 lỗi, RAM **17,9%** = `58.572 B`, Flash **20,7%** = `1.358.911 B`): ghim `certs/aegis-ca.crt`, kiểm chặt `SERVER_HELLO` `nonce`/`serverId` (từ chối thiếu/null), đồng bộ UTC offline, HA rediscovery nhanh (2 lỗi TLS), inbox LittleFS, màn xanh `ALL_CLEAR`, còi, LED, ACK/SOS. **12/12 bài thử phần cứng thật `H01–H12` + `EMERGENCY` + `Auto-Expiry` + `H10` LittleFS + HA `kill -9` failover `3,63 s` PASS** (`docs/evidence/hardware/2026-12-25-tier2-zone-beacon.md`) | — |

**Kiểm định mới nhất ngày 2026-12-25 (`docs/evidence/verify/verify-2026-12-25.log`, peer-review `PASS` 0 lỗi mở tại `docs/reviews/tier2-hybrid-review.md`):** **586 test Java** trên **83 surefire XML** (`mvn verify`, 0 fail/err/skip — gồm 5/5 `PostgresHybridIntegrationTest` + 2/2 `ServerPostgresIntegrationTest` có advisory lock fencing trên native PostgreSQL 18.3 và 5/5 HA epoch/failover) + **52 test dashboard** (`npm test` + Vite 8.3.8 build OK) + **25 test Python** (`test-task2.py` 14 + `test-admin-bridge.py` 11) = **663/663 test tự động PASS** + `ESP32-S3 pio run` 0 lỗi + **12/12 kiểm chứng phần cứng thật ESP32-S3 & HA failover `3,63 s` PASS**. Cổng (9 dịch vụ): TLS `9443` · WS/WSS status `9444` · cầu nối Java `WebBridgeServer` `9445` (loopback) · **TLS RMI** `9446` (loopback, JEP 290 server+registry+client) · HTTP CAP XML-DSig/Metrics/Healthz `9447` · **HA TLS replication `9448`** · **TLS `AlertArchive` `9449`** · UDP discovery `9999` · multicast `239.10.10.10:9998` · Vite `5173`.

## 3. Công nghệ

Java 24 (Maven 3.10) · `Socket`/`ServerSocket`/`SSLSocket`/`SSLServerSocket` · `DatagramSocket`/`MulticastSocket` · `ObjectOutputStream`/`ObjectInputFilter` · Java RMI · `ExecutorService`/virtual threads · Ed25519 (JDK) · JDK `HttpServer` · SQLite WAL (`sqlite-jdbc`) · Jackson (JSON) · Argon2id (`argon2-jvm`) · JavaFX 24 · Three.js + Vite (Node 26) · JUnit 5 · ESP32-S3 (Arduino/PlatformIO, LovyanGFX, mbedTLS).

## 4. Cấu trúc thư mục

```
aegis-ebs/
├── pom.xml                  # Maven reactor (7 module Java)
├── run                     # ./run (Git Bash) · run.cmd (cmd/PowerShell)
├── aegis-protocol/  aegis-core/  aegis-persistence/  aegis-server/
├── aegis-client/    aegis-simulator/  aegis-network-lab/
├── aegis-dashboard/         # Node + Vite + Three.js (3D twin)
├── firmware/                # zone-beacon (ESP32-S3 thiết bị thật) + hw-test (bài thử lắp ráp)
├── scripts/                 # dev.sh, test.sh, initdb.sh, gen-server-cert.sh, demo-web.sh
├── docs/                    # mục lục: docs/README.md
│   ├── design/              #   kiến trúc, giao thức, ERD, bảo mật, hiệu năng, ADR
│   ├── guides/              #   build, vận hành, kịch bản demo
│   ├── report/              #   báo cáo (BAO-CAO), slide, hỏi đáp bảo vệ, kế hoạch test
│   ├── hardware/            #   Zone Beacon ESP32-S3 + parts/ (linh kiện, nối dây, lắp ráp)
│   ├── evidence/  reviews/  #   bằng chứng đo thật · peer-review từng module
│   ├── course/              #   giáo trình CMP180/CMP381 và slide
│   └── en/                  #   bản tiếng Anh các tài liệu chính
├── certs/                   # chứng chỉ TLS demo sinh cục bộ (không commit)
└── .github/workflows/ci.yml
```

## 5. Quickstart

### Phát lệnh bằng client Java (dòng lệnh)

Cần `./run` đang chạy. Toàn bộ đường đi là Java: client → TLS socket → server → thiết bị.

```bash
./run operator publish --user admin --floor 5 --zone A --title "Diễn tập cháy" --text "Mô phỏng"
./run operator status <alertId> --user admin    # ai chưa xác nhận
./run operator cancel <alertId> --user admin
./run operator publish --user floor7 --floor 5 --zone A --title x --text y   # bị từ chối: FORBIDDEN
```

Mật khẩu được hỏi khi chạy (hoặc đặt biến `AEGIS_PASSWORD`). Nếu mất kết nối giữa chừng, chạy lại với `--request-id` được in ra: server không phát lần thứ hai.

### Demo web-only — khuyến nghị cho bảo vệ

Chỉ một lệnh từ thư mục repo (hoặc `bash <đường-dẫn>/run` từ nơi khác):

```bash
./run
```

Trên cmd/PowerShell gõ `run.cmd`. Wrapper gọi `scripts/demo-web.sh` nên không cần nhớ đường dẫn dài.

- Mở `http://localhost:5173` → tab **Operator** (tab thứ sáu; bridge HTTP `http://localhost:9445`).
- **Fleet Start (20)** → **Publish FIRE_DRILL F05** (zone đỏ + ACK trên dashboard LIVE) → **Retry demo** (1 device im lặng, `FAILED` sau 3s/6s/12s) → **Cancel**.
- `Ctrl+C` để dừng. Các lệnh thiết lập thủ công bên dưới chỉ cần khi muốn studio/chaos thật; chi tiết xem `docs/guides/USER-GUIDE.md` mục 0.

### Demo 2 máy (Mac làm server + 3D Twin, Laptop Windows làm Operator & Client) + ESP32-S3

Xem kịch bản chi tiết 4 cảnh tại [`docs/guides/DEMO-DEFENSE-2MACHINES.md`](docs/guides/DEMO-DEFENSE-2MACHINES.md):

1. **Mac:** `./run demo reset DEV-A-F05-A-02 DEV-A-F05-B-01 && ./run` (chuẩn 2 thiết bị thật → Roll-Call sạch **`2/2`**, 0 `FAILED`; server Java kèm cầu nối `:9445` + dashboard 3D `:5173`, không dùng tiến trình Python). Banner in ra `multicast : 239.10.10.10:9998` và `discovery : udp :9999`.
2. Chép **`certs/aegis-truststore.p12`** từ Mac sang cùng đường dẫn trong repo trên PC. File này chỉ chứa cert công khai, không chứa khóa.
3. **PC (mở 2 cửa sổ cmd/PowerShell — `run.cmd` tự bỏ qua build nếu jar còn mới):**
   - `run.cmd operator-ui auto` — ứng dụng Desktop JavaFX **Operator & Admin Console** (runtime 100% Java qua TLS `:9443` — không dùng cầu nối Python khi vận hành; riêng script tiện ích `./run demo reset` vẫn gọi `python3` để chuẩn bị SQLite: 9 mẫu SOP, Live Roll-Call chưa xác nhận, SOS Inbox + 1-click Escalate, Update, 1-click All-Clear, Admin Enroll/Toggle).
   - `run.cmd client DEV-A-F05-B-01 auto` — máy trạm nhân viên JavaFX (**`Văn phòng Kinh doanh`**: thẻ ưu tiên, nhãn phòng thật, nút `SOS`, tự đóng popup khi All-Clear).
4. Publish trên `OperatorApp` (hoặc tab Operator Web). Popup hiện ra (bấm **Acknowledge** ngay trên popup để gửi `ACK_USER`), dòng **Fast channel** trên PC tăng `signed hints`. `SYNC woken` thường đứng ở 0 vì TLS push tới trước hint; nó chỉ tăng khi push bị trễ hoặc mất, đúng vai trò "đánh thức" của multicast.

Lần đầu Windows hỏi tường lửa cho Java: chọn **Private network**. Wi-Fi chặn multicast hoặc broadcast thì dùng `run.cmd client DEV-A-F05-B-01 <IP-Mac>`; cảnh báo vẫn đến qua TLS push. Tắt hai kênh UDP ở server: `--no-multicast` / `--no-discovery`; ép NIC: `--multicast-if en0`.

### Zone Beacon: thiết bị thật trên ESP32-S3

![Mô phỏng thiết bị Zone Beacon](docs/hardware/zone-beacon-simulator.png)

*Hình minh họa bằng HTML (không phải ảnh chụp thiết bị): mở [`docs/hardware/zone-beacon-simulator.html`](docs/hardware/zone-beacon-simulator.html) bằng trình duyệt để tự phát cảnh báo, bấm xác nhận, giữ SOS, ngắt mạng và xem màn hình, LED, còi phản ứng như firmware thật.*

Một board ESP32-S3 với màn hình cảm ứng, 3 LED, còi và 2 nút đóng vai client EBSP/2.0 trong một zone: cảnh báo đến qua TLS thì còi, LED và màn hình thể hiện theo mức ưu tiên cho tới khi có người xác nhận (nút hoặc chạm màn hình, gửi `ACK_USER`); giữ nút SOS 3 giây gửi `DEVICE_SOS`. Xác nhận lúc mất mạng được lưu lại và gửi bù khi nối lại. Sơ đồ chân, bảng hành vi, cách nạp firmware và kết quả thử thật: `docs/hardware/ZONE-BEACON.md`.

```bash
cd firmware/zone-beacon
cp include/secrets.example.h include/secrets.h        # điền WiFi 2,4 GHz + mã thiết bị
python tools/gen_server_cert_h.py ../../certs/aegis-ca.crt
python -m platformio run -t upload --upload-port COM4  # cổng USB có nhãn COM
```

### Mô hình demo 3 vai trò

Demo được chiếu bằng ba vai trò phân biệt (chi tiết: `docs/guides/DEMO-3ROLES.md`):

| Vai trò | Màn hình | Hành động trong demo |
|---|---|---|
| **3D twin** | Dashboard Three.js (`http://localhost:5173`) | Màn hình nhìn: zone đổi màu theo severity, timeline/replay, delivery funnel. Chỉ quan sát, không phát lệnh. |
| **Zone client** | JavaFX desktop (`DEV-A-F05-B-01`) | Nhận `ALERT_PUSH` đúng zone `F05-B`; lưu durable inbox rồi gửi `ACK_RECEIVED`; người bấm **Acknowledge** gửi `ACK_USER`. |
| **Admin console** | Tab Admin trên dashboard | Giám sát fleet/trạng thái; duyệt/thu hồi grant `PUBLISH` bằng lệnh server `ADMIN_GRANT_APPROVE`/`ADMIN_GRANT_REVOKE` (chỉ `SYSTEM_ADMIN`, grant + audit ghi trong 1 transaction); đọc log `audit_events`. |

Luồng 5 bước: admin duyệt grant → operator publish `F05-B` → client JavaFX popup + Acknowledge → twin đổi màu → admin đọc audit. Tailscale dùng được cho TCP/TLS/dashboard qua IP `100.x`, **không** dùng cho multicast Bài 8 (TTL=1, overlay L3) — dùng LAN vật lý hoặc fallback unicast.

### Prerequisites
```bash
brew install maven          # Java 24+ (Temurin), Maven 3.10
# Node 26 + npm cho dashboard (đã có sẵn hoặc cài qua brew/node)
```

### Build + test + DB
```bash
bash scripts/dev.sh            # mvn -DskipTests package
bash scripts/test.sh           # mvn test  (586 test Java trên 83 surefire XML)
bash scripts/initdb.sh         # tạo aegis.db: 26 bảng, foreign_key_check sạch
```

**Dữ liệu demo — 2 chế độ, KHÔNG trộn trên cùng 1 DB** (chi tiết: `docs/guides/BUILD.md`):
- **Chế độ 1 — demo thật (khuyến nghị):** chỉ cần `initdb.sh` rồi chạy server. `ServerStore.seedWorld` tự nạp thế giới demo với hash Argon2id thật: building `AEGIS-BLD-A` (code A), 10 tầng × 4 zone × 12 device = **480 device** `DEV-A-F01-A-01`…`DEV-A-F10-D-12`. **Không** nạp `seed_demo.sql` vào DB này (seedWorld sẽ bỏ qua vì building đã tồn tại, và hash placeholder trong file sẽ chặn mọi đăng nhập).
- **Chế độ 2 — dataset offline (xem ERD/SQL/dashboard mock):** dùng file DB riêng:
```bash
bash scripts/initdb.sh demo.db
sqlite3 demo.db < aegis-persistence/src/main/resources/db/seed_demo.sql
sqlite3 demo.db 'PRAGMA foreign_key_check;'   # phải sạch (không output)
```
`seed_demo.sql` đã đồng bộ **đúng thế giới server** (cùng building/device code/user/grant) nhưng hash là PLACEHOLDER có chủ đích — muốn đăng nhập trên DB này phải thay hash bằng output PasswordHasher (recipe trong `docs/guides/BUILD.md`).

### Chứng chỉ TLS Internal Root CA (PKI 2 tầng, LAB ONLY)
```bash
bash scripts/gen-server-cert.sh   # sinh Internal Root CA (certs/aegis-ca.p12/.crt) + certs/aegis-server.p12 + aegis-truststore.p12 (mật khẩu: aegis-demo)
```

### Chạy server
```bash
mvn -q -pl aegis-server dependency:build-classpath -Dmdep.outputFile=cp.txt
# Lưu ý: cp.txt nằm trong aegis-server/ (module dir). Phải kèm target/classes của
# các module anh em trong working tree — jar aegis-* cài trong ~/.m2 có thể CŨ
# (thiếu class mới → NoClassDefFoundError khi client kết nối).
java -cp "aegis-server/target/classes:aegis-core/target/classes:aegis-persistence/target/classes:aegis-protocol/target/classes:aegis-network-lab/target/classes:$(cat aegis-server/cp.txt)" \
  aegis.server.ServerMain --db aegis.db --keystore certs/aegis-server.p12 --storepass aegis-demo
# TLS :9443 · WS status :9444 · RMI :9446 · HTTP :9447 · multicast/discovery bật
# tùy chọn: --tls-port --ws-port --building --devices-per-zone --no-seed --heartbeat-ms --retry-base-ms
#          --multicast-group --multicast-port --multicast-if --no-multicast
#          --discovery-port --no-discovery --advertise-host --rmi-port --no-rmi
#          --http-port --no-http
```
Demo logins (chế độ 1 — server tự seed, in ra lúc khởi động): `admin/admin-demo-secret` (SYSTEM_ADMIN), `secops/secops-demo-secret` (building), `floor7/floor7-demo-secret` (floor 7), `employee/employee-demo-secret` (EMPLOYEE). Device credential: `device-demo-secret` (shared fleet hash, lab only); device code `DEV-A-F{nn}-{A..D}-{01..12}`.

### Chạy client JavaFX
```bash
mvn -pl aegis-client javafx:run -Djavafx.args="--host localhost --port 9443 \
  --device-id DEV-A-F05-A-01 --device-secret device-demo-secret \
  --truststore ../certs/aegis-truststore.p12 \
  --truststore-password aegis-demo --inbox client-inbox.db --sound"
# javafx:run fork với working dir = aegis-client/ → truststore dùng ../certs/…
# --device-id phải là device CÓ THẬT trong server seed (DEV-A-F{nn}-{A..D}-{01..12})
# và --device-secret phải khớp; mặc định DEV-SIM-0001/simulation-secret sẽ bị từ chối.
```

### Chạy simulator (100–200 agent + fault injection)
```bash
mvn -pl aegis-simulator org.codehaus.mojo:exec-maven-plugin:3.2.0:exec \
  -Dexec.executable=java -Dexec.args="-classpath %classpath aegis.simulator.SimulatorMain \
  --agents 150 --scenario mixed --seed 42 --host localhost --port 9443 \
  --device-prefix SIM-DEV --device-secret device-demo-secret \
  --truststore ../certs/aegis-truststore.p12 --truststore-password aegis-demo --duration 30"
# scenarios: clean | lossy | delayed | duplicate | flaky | mixed
# exec:exec fork với working dir = aegis-simulator/ → truststore dùng ../certs/…
```
> ⚠️ **Fleet phải được đăng ký trước.** Simulator đặt device code `<prefix>-0001…<prefix>-NNNN`;
> server chỉ xác thực device đã có trong bảng `devices` (không auto-enroll). Fleet `SIM-DEV-*`
> KHÔNG nằm trong server seed → chạy ngay sẽ bị `auth rejections (permanent)`.
> Đăng ký fleet bằng hash Argon2id của `device-demo-secret` — recipe đã kiểm chứng
> (jshell + SQL, kết quả nối tiếp 2/2 thành công) trong `docs/guides/BUILD.md` mục "Simulator fleet".

### Chạy dashboard 3D
```bash
cd aegis-dashboard && npm install && npm run dev   # http://localhost:5173
# tự nối ws://localhost:9444; chưa có server thì chạy MOCK FEED
```

### Multicast / UDP lab + benchmark
```bash
mvn -q -pl aegis-network-lab compile exec:java \
  -Dexec.mainClass=aegis.networklab.LabMain -Dexec.args="bench --subscribers 8 --messages 200"
# lệnh khác: probe | serve | discover | publish | subscribe  (xem aegis-network-lab/src/main/resources/lab-guide.md)
```

## 6. Kiểm thử & bằng chứng

- `mvn verify` chạy toàn reactor; số liệu chính xác từ `target/surefire-reports/*.xml`.
- Test plan: `docs/report/TEST-PLAN.md` (30 acceptance + 16 chaos scenario C01–C16).
- Peer-review độc lập từng module: `docs/reviews/` (verdict + issues + khuyến nghị).
- **500-client Sharded Fanout (`docs/evidence/benchmark/tier2-500client-bench.json`, `runId=9e81b02c9c68`):** 500 thiết bị TLS (4 shard, Argon2id 19 MiB, SQLite WAL, seed 42) xác thực trong **10,85 s** → `POST /api/publish` **32,79 ms** → **500/500 ACK (100%)**, **0 retry**, độ trễ DB **`p50 = 428,30 ms / p95 = 828,97 ms / p99 = 855,13 ms`** (max 859,94 ms), `verify-audit` **VALID (`1.003/1.003` dòng)**.
- **Active-Standby HA `kill -9` Failover 2 tiến trình & phần cứng ESP32-S3 thật (`smoke-2026-12-25.log`, `smoke-mtls-2026-12-25.log`, `docs/evidence/hardware/2026-12-25-tier2-zone-beacon.md`):** Standby thăng cấp `UP/PROMOTED` trong **1,99 s** (`1.992,88 ms`, chuẩn) và **2,39 s** (`2.390,52 ms`, bật `--require-mtls`), **0 cảnh báo mất**; trên phần cứng ESP32-S3 thật, Primary bị `kill -9` → Standby thăng cấp `2.910,4 ms` → ESP32 khám phá Standby qua UDP `:9999` trong `3.052,4 ms`, xác minh cert leaf riêng của Standby qua `aegis-ca.crt` trong `282 ms`, lên `ONLINE` trong **`3.630,7 ms`** (`3,63 s`) và hoàn tất `SYNC_RESULT` trong `3.834,2 ms`, 0 mất tin, chuỗi audit SHA-256 nối tiếp hợp lệ **`14/14 VALID`**. Toàn bộ **12/12 bài thử phần cứng `H01–H12`** (gồm `EMERGENCY` `232,4 ms`, `Auto-Expiry` 15 s TTL → `ACK_CANCEL` `200,5 ms`, `H10` hard-reset LittleFS đọc 15 tin từ flash `3,26 s` trước Wi-Fi khi tắt server) đều **PASS**.
- **Scoped vs Full Multicast + TLS SYNC Pull — so sánh ngang phạm vi (16 subscriber × 100 message × 512 B trên `239.10.10.10`):** Scoped 10% (`fanout-tier2-scoped10.json`, 2/16 đúng phạm vi) tốn `500 frame / 163.901 B` (0 TLS fetch ngoài phạm vi, 1.400 hint bị bỏ qua) — **giảm −84,8% frame / −85,5% byte** so với `Full 100%` kéo TLS không lọc (`3.300 frame / 1.134.238 B`, tránh 2.800 frame bão SYNC), nhưng **tăng +150,0% frame / +59,5% byte** so với `TCP_SCOPED_FANOUT` cùng đích 2/16 (`200 frame / 102.762 B`), khẳng định minh bạch multicast là kênh đánh thức phụ trợ trên nền TLS push uy quyền; Full 100% toàn tòa (`fanout-tier2-full100.json`) tăng **+106,3% frame / +38,0% byte** so với `TCP_FANOUT` (`1.600 frame / 822.144 B`).
- Bằng chứng đo đạc lưu tại `docs/evidence/`: `verify/verify-2026-12-25.log` (**663/663 test**: 586 Java trên 83 XML + 52 Dashboard + 25 Python + `ESP32-S3 pio run` 0 lỗi), `verify/smoke-2026-12-25.log`, `verify/smoke-mtls-2026-12-25.log`, `hardware/2026-12-25-tier2-zone-beacon.md` (**12/12 H01–H12 + HA failover `3,63 s`**), `benchmark/` (`tier2-500client-bench.json`, `fanout-tier2-scoped10.json`, `fanout-tier2-full100.json`, `fanout-report.json`), `core/cdc4c40107b1.json`, `chaos/`, `dashboard/`, `fresh-install/`, `video/aegis-ebs-demo.mp4`; peer-review độc lập Tier-2 lưu tại `docs/reviews/tier2-hybrid-review.md` (`PASS`, 0 lỗi mở). Mỗi bộ kèm runId/commit SHA/máy đo.
- **Demo web-only (`scripts/demo-web.sh`):** bằng chứng `docs/evidence/dashboard/web-only-demo-live.{png}` + `web-only-demo-meta.json` — Fleet Start 20 → publish F05 (12 delivery, ACK) → Retry F01-A (11 RECEIVED + 1 FAILED attempt_count=4) → Cancel, thao tác 100% trên tab Operator.
- **Không bịa số liệu** — mọi kết quả báo cáo đều từ lần chạy thật kèm runId/commit SHA/máy đo.

## 7. Bảo mật (Tier-2)

Internal Root CA (`aegis-ca.p12`/`.crt`) + `HTTPS` SAN + `SERVER_HELLO` `nonce`/`serverId` chặt (trên cả Java & ESP32-S3) + tùy chọn `--require-mtls` & `--ws-tls`; chống split-brain bằng `haEpoch` đơn điệu + khóa `pg_try_advisory_lock` trên PostgreSQL; RBAC scope kiểm ở server + Operator Bearer RAM-only + TTL tuyệt đối 8 giờ; **OWASP Argon2id 19 MiB** (`19.456 KiB`) + tùy chọn `--unique-device-secrets`; frame 64 KiB; bounded writer queue 256 + slow-client eviction; `requestId` idempotency; **SHA-256 Audit Hash-Chain (`004` + `./run verify-audit`)**; **W3C Enveloped CAP 1.2 XML-DSig**; hint multicast ký Ed25519 kèm phạm vi; `AuthRateLimiter` trên cả `:9443` và HA `:9448`; **TLS RMI (`:9446`)** & **TLS `AlertArchive` (`:9449`, ép loopback + mTLS khi `--require-mtls`)** có JEP 290 `ObjectInputFilter`. **Giới hạn trung thực:** Internal Root CA tự quản lý (không CA công cộng / OCSP), mật khẩu demo mặc định cho lab, neo `headHash` ngoài DB là nâng cấp production. Chi tiết: `docs/design/SECURITY.md` và `docs/adr/0003-tier2-ha-hybrid-trust-audit.md`.

## 8. Tài liệu

| File | Nội dung |
|---|---|
| [`docs/guides/MASTER-GUIDE-AND-DEMO.md`](docs/guides/MASTER-GUIDE-AND-DEMO.md) | **Cẩm nang Sử dụng Toàn diện (A–Z) & Kịch bản Demo Bảo vệ 12 phút** (tệp chính hợp nhất 1 cửa) |
| `GLOSSARY.md` | **Từ điển nghiệp vụ** (domain language thống nhất cho toàn dự án) |
| `docs/report/PRESENTATION-BRIEF.md` | **Hồ sơ thuyết trình bảo vệ** bám sát 4 câu hỏi giảng viên (Mô hình · Chức năng · Ưu điểm · Đánh giá 70%/30%) |
| `docs/guides/DEMO-DEFENSE-2MACHINES.md` | **Kịch bản demo bảo vệ 2 máy thật + ESP32-S3** (MacBook + Laptop Windows + 4 cảnh thực tế) |
| `docs/adr/` | Quyết định kiến trúc bổ sung (`0001` kênh TLS hợp nhất, `0002` All-Clear lệnh kép, `0003` Tier-2 2A+Hybrid HA/PKI/Audit) |
| `docs/report/COURSE-MAP.md` | **Bản đồ học phần**: Bài 1–9 + kỹ thuật ngoài giáo trình → class → test → demo |
| `docs/report/DEFENSE-QA.md` | Câu hỏi bảo vệ kèm trả lời bám mã nguồn (Q1–Q29) |
| `docs/design/PROTOCOL.md` | EBSP/2.0 wire contract (framing, envelope, message catalog, ACK/retry) |
| `docs/design/ARCHITECTURE.md` | Sơ đồ 4 plane + deployment + concurrency (mermaid) |
| `docs/design/ERD.md` | ERD 26 bảng + 36 quan hệ FK |
| `docs/design/SECURITY.md` | Threat model, controls, RBAC matrix, truststore guide, OWASP |
| `docs/report/BAO-CAO.md` | Báo cáo đồ án theo mẫu HUTECH MauBCMH (4 chương) |
| `docs/report/SLIDES.md` | Dàn ý slide bảo vệ 12 phút + Q&A |
| `docs/guides/BUILD.md` | Build tái lập, fresh-install <30 phút |
| `docs/guides/DEMO-CORE.md` | Demo sáu yêu cầu của đề tài, kèm số đo |
| `docs/guides/DEMO-RUNBOOK.md` | Kịch bản demo 12 phút |
| `docs/course/` | Giáo trình CMP180 (PDF + bản văn bản + ảnh), slide Bài 1–4, giáo trình CMP381, mục lục tra cứu và ghi chú Bài 1–4, dùng đối chiếu với `COURSE-MAP.md` |
| `docs/hardware/parts/` | Phần cứng Zone Beacon: danh mục linh kiện + link mua, sơ đồ nối chân, hướng dẫn lắp breadboard từng bước (`huong-dan-lap-rap.html`) |
| `docs/hardware/ZONE-BEACON.md` | Thiết bị thật ESP32-S3: linh kiện, sơ đồ chân, hành vi theo mức ưu tiên, nạp firmware, kết quả thử |
| `docs/guides/DEMO-3ROLES.md` | Mô hình demo 3 vai trò (3D twin / zone client JavaFX / admin console) + luồng 5 bước + Tailscale |
| `Agents.md` | Quy trình điều phối đa agent + peer-review đã dùng để xây dự án |

## 9. Học thuật

Đồ án CMP180 — Lập trình mạng máy tính, HUTECH. GVHD: ThS. Nguyễn Văn Cẩn. Năm học 2025–2026. Tham khảo: giáo trình CMP180 (Bài 1–9), OASIS CAP 1.2, RFC 8032 (Ed25519), RFC 8085, OWASP, SQLite WAL, Three.js. Xem `docs/report/BAO-CAO.md` mục Tài liệu tham khảo.

## 10. Giấy phép

Mã nguồn và tài liệu do nhóm tự viết: [MIT](LICENSE). **Ngoại lệ:** `docs/course/` (giáo trình, slide, CMP381) là tài liệu của nhà trường và các tác giả, không thuộc giấy phép MIT; ảnh sản phẩm trong `docs/hardware/parts/hinh-anh/` thuộc bên bán.
