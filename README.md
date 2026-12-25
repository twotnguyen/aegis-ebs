<div align="center">

# AEGIS-EBS
### Advanced Emergency Governance & Intelligent Signaling

**Hệ thống Thông báo Khẩn cấp cho Tòa nhà Văn phòng (Emergency Broadcast System)**  
Đồ án học phần **CMP180 — Lập trình mạng máy tính** · Đại học Công nghệ TP.HCM (**HUTECH**)

[![CI](https://github.com/twotnguyen/aegis-ebs/actions/workflows/ci.yml/badge.svg)](https://github.com/twotnguyen/aegis-ebs/actions/workflows/ci.yml)
![Java 24](https://img.shields.io/badge/Java-24%20(Maven%20Reactor)-ED8B00?logo=openjdk&logoColor=white)
![Protocol](https://img.shields.io/badge/Protocol-EBSP%2F2.0%20TLS%20%2B%20Ed25519-0284c7)
![Tests](https://img.shields.io/badge/Automated%20Tests-695%2F695%20PASS-16a34a)
![Hardware](https://img.shields.io/badge/ESP32--S3-12%2F12%20HW%20%2B%20HA%203.63s-7c3aed)
![License](https://img.shields.io/badge/License-MIT-334155)

🌐 **Tiếng Việt** (bản chính) · [English](README.en.md) · [Mục lục Tài liệu](docs/README.md) · [Cẩm nang A–Z & Demo 12 phút](docs/guides/MASTER-GUIDE-AND-DEMO.md)

[Tổng quan](#1-tổng-quan--chỉ-số-kiểm-chứng) · [Giao diện](#2-giao-diện--thiết-bị-thực-tế) · [Đối chiếu CMP180](#3-đối-chiếu-đề-tài--thang-chấm-7030) · [Kiến trúc](#4-kiến-trúc-hệ-thống-4-mặt-phẳng--9-cổng-mạng) · [Tính năng](#5-tính-năng-cốt-lõi--nâng-cao) · [Khởi chạy nhanh](#6-khởi-chạy-nhanh-quickstart) · [Bảo mật](#7-bảo-mật-chiều-sâu-tier-2) · [Kiểm thử & Bằng chứng](#8-kiểm-thử--bằng-chứng-thực-đo) · [Tài liệu](#10-bản-đồ-tài-liệu)

</div>

> [!CAUTION]
> **SIMULATION / TRAINING ONLY.** Đây là nguyên mẫu học thuật phục vụ môn học, **không** thay thế hệ thống báo cháy, phát thanh sơ tán hay thiết bị an toàn sinh mạng đã được chứng nhận. Mọi cảnh báo trong demo đều mang nhãn mô phỏng (`simulation: true`); không phát cảnh báo giả tới người không tham gia thử nghiệm.

---

## 1. Tổng quan & Chỉ số kiểm chứng

**AEGIS-EBS** là trung tâm chỉ huy phát cảnh báo khẩn cấp nội bộ (**100% LAN offline**, không phụ thuộc Internet, cloud push hay message broker làm kênh chính) tới hàng trăm máy trạm và thiết bị đèn–còi thực tế, được xây dựng hoàn toàn bằng **Java Socket tự cài đặt giao thức ứng dụng EBSP/2.0** trên nền **TLS 1.3 / Internal Root CA**.

Hệ thống triển khai theo kiến trúc **Tier-2 (`2A + Hybrid`)**: mặc định chạy cực gọn **không cần Docker** (Edge SQLite WAL + **Active-Standby HA 2 nút** qua Java TLS Socket `:9448`) để trình diễn mượt trên 1–2 máy tính, đồng thời hỗ trợ chuyển ngay sang **Enterprise Hybrid PostgreSQL 18.3 + HikariCP** (`--db-type postgres`) dùng chung **đúng 26 bảng**.

| Chỉ số thực đo | Kết quả kiểm chứng | Nguồn bằng chứng |
|---|---|---|
| **Kiểm thử tự động** | **`695 / 695` PASS** (`609` Java · `61` Dashboard · `25` Python · CI GitHub Actions xanh) | [`verify-2026-12-25.log`](docs/evidence/verify/verify-2026-12-25.log) · PR #23–#24 |
| **Chịu tải Sharded Fanout** | **`500 / 500` ACK (100%)** · `0` retry · publish `32,79 ms` · DB `p50=428,3 / p99=855,1 ms` | [`tier2-500client-bench.json`](docs/evidence/benchmark/tier2-500client-bench.json) |
| **Active-Standby HA Failover** | **`1,99 s`** (chuẩn) · **`2,39 s`** (mTLS) · **`3,63 s`** (ESP32-S3 thật) · **`0` mất tin** | [`2026-12-25-tier2-zone-beacon.md`](docs/evidence/hardware/2026-12-25-tier2-zone-beacon.md) |
| **Phần cứng ESP32-S3 thật** | **`12 / 12` PASS (`H01–H12`)** · `EMERGENCY` `232,4 ms` · `H10` LittleFS sống qua mất điện | [`ZONE-BEACON.md`](docs/hardware/ZONE-BEACON.md) |
| **Độ phủ giáo trình CMP180** | **`9 / 9` bài học** (Bài 1 → Bài 9) ánh xạ trực tiếp tới class, test và lệnh demo | [`COURSE-MAP.md`](docs/report/COURSE-MAP.md) |
| **Chất lượng 3D Web & Desktop** | **`0` Console Error · `0` Three.js Warning** · Eco GPU FPS · JavaFX 2 đầu Mac/Windows | [`tier2-hybrid-review.md`](docs/reviews/tier2-hybrid-review.md) |

---

## 2. Giao diện & Thiết bị thực tế

| Bản sao số 3D — Cảnh báo `CRITICAL` Tầng 5 & SOS trực tiếp | Bản sao số 3D — Ban đêm (`Night Sky Dome`) & `⚡ Eco GPU` |
| :---: | :---: |
| ![3D Digital Twin Tầng 5 CRITICAL và thẻ SOS](docs/evidence/playbook/mac-06-twin-critical-f05.png) | ![3D Digital Twin Ban đêm Eco GPU](docs/evidence/playbook/mac-04-twin-night.png) |
| **Tab Quản trị — Tìm kiếm 481 thiết bị & Kiểm tra Audit SHA-256 `VALID`** | **JavaFX `OperatorApp` — Điểm danh Roll-Call 2 tầng (`ACK_RECEIVED` ≠ `ACK_USER`)** |
| ![Admin Console Tìm kiếm và Audit SHA-256](docs/evidence/playbook/mac-14-tab7-admin-audit.png) | ![Windows JavaFX OperatorApp Roll-Call](docs/evidence/playbook/win-07-operator-rollcall-before-ack.png) |
| **JavaFX `ClientApp` — Multicast Fast Channel, SOS & HA Failover (`192.168.1.7`)** | **Mô phỏng ESP32-S3 Zone Beacon — Cảnh báo `CRITICAL`, LED & Còi** |
| ![Windows JavaFX ClientApp sau HA Failover](docs/evidence/playbook/win-12-client-post-failover.png) | ![ESP32-S3 Zone Beacon CRITICAL](docs/evidence/playbook/esp32-04-critical.png) |

> 📖 **Xem trọn bộ 50 ảnh chụp thực tế đồng bộ 4 khung hình qua 10 bước cốt lõi (Mac 3D · Windows `OperatorApp` & `ClientApp` · ESP32-S3 · HA Failover · CLI/CAP/Audit):** [`docs/guides/VISUAL-DEMO-PLAYBOOK.md`](docs/guides/VISUAL-DEMO-PLAYBOOK.md) · **Trình mô phỏng ESP32-S3 tương tác:** [`docs/hardware/zone-beacon-simulator.html`](docs/hardware/zone-beacon-simulator.html) · **Video demo 12 phút:** [`docs/evidence/video/aegis-ebs-demo.mp4`](docs/evidence/video/aegis-ebs-demo.mp4).

---

## 3. Đối chiếu đề tài & Thang chấm 70%/30%

> **Yêu cầu đề tài:** *Xây dựng hệ thống server phát thông báo khẩn cấp đến nhiều client trong mạng cho tòa nhà văn phòng, hỗ trợ mức độ ưu tiên, xác nhận đã nhận, gửi lại khi thất bại, ghi nhật ký và phân quyền người được phép phát thông báo.*  
> **Cơ cấu chấm điểm:** **70%** Nền tảng Lập trình mạng máy tính (CMP180) · **30%** Mức độ hoàn thiện, chuyên nghiệp (giao diện, chức năng và tính ứng dụng thực tế).

### 1. Sáu yêu cầu cốt lõi của đề tài

| Yêu cầu | Hiện thực trong AEGIS-EBS | Tài liệu chi tiết |
|---|---|---|
| **Phát tới nhiều client trong mạng** | Sharded `FanoutEngine` (4 worker theo `deviceId`) phát qua TLS `:9443` theo Tòa nhà / Tầng / 40 phòng thật tới JavaFX, Simulator 500+ agent, Web 3D và ESP32-S3 thật | [`ARCHITECTURE.md`](docs/design/ARCHITECTURE.md) |
| **Mức độ ưu tiên** | 4 mức `CRITICAL > EMERGENCY > WARNING > INFO`, lập lịch chống bỏ đói (`MAX_BURST = 8`); đo thật `CRITICAL` `176,5 ms` vượt 10.000 `INFO` (`10,9 s`) | [`PROTOCOL.md`](docs/design/PROTOCOL.md) |
| **Xác nhận đã nhận** | **ACK 2 tầng tách biệt:** `ACK_RECEIVED` (máy lưu bền vào SQLite/LittleFS) ≠ `ACK_USER` (người đọc bấm xác nhận) kèm bảng Điểm danh chưa xác nhận (`Roll-Call`) | [`TEST-PLAN.md`](docs/report/TEST-PLAN.md) |
| **Gửi lại khi thất bại** | Backoff idempotent `3s / 6s / 12s + jitter` (tối đa 3 lần → `FAILED`), `deliveryId` ổn định, khử trùng lặp, tombstone hủy/hết hạn, `SYNC` khi nối lại & `RecoveryScanner` | [`CHAOS-DESIGN.md`](docs/design/CHAOS-DESIGN.md) |
| **Ghi nhật ký truy vết** | `audit_events` append-only ghi chung transaction với lệnh, nối **chuỗi băm SHA-256** (`./run verify-audit` phát hiện sửa 1 byte), metrics p50/p95/p99 & Prometheus | [`SECURITY.md`](docs/design/SECURITY.md) |
| **Phân quyền người phát** | **Scoped RBAC** theo Tòa nhà / Tầng (5 vai trò) kiểm trên server ở mỗi lệnh; duyệt/thu hồi quyền thực thi giao dịch trên server; khóa tài khoản cắt socket TLS trong `3,5 ms` | [`SECURITY.md`](docs/design/SECURITY.md) |

### 2. Ánh xạ 2 mức chấm điểm (70% Nền tảng · 30% Hoàn thiện)

| Trục đánh giá | Trọng số | Cách dự án đáp ứng |
|---|---:|---|
| **Nền tảng Lập trình mạng (CMP180)** | **70%** | Đủ **Bài 1 → Bài 9**: TCP/UDP, Java I/O `readFully()`, đa luồng & virtual threads, `InetAddress`, `SSLServerSocket`/`SSLSocket` với khung tự thiết kế `4B BE + JSON`, đa client & tuần tự hóa đối tượng qua TLS (JEP 290), `DatagramSocket` discovery, `MulticastSocket` ký Ed25519 kèm đánh đổi thực đo, và **TLS RMI** loopback. |
| **Hoàn thiện, chuyên nghiệp & Thực tế** | **30%** | 4 đầu cuối đồng bộ (**Web 3D Digital Twin Eco GPU**, **JavaFX `OperatorApp`**, **JavaFX `ClientApp`**, **ESP32-S3 thật**); vòng ứng phó 2 chiều `SOS → Escalate → Roll-Call → Update → All-Clear`; **Active-Standby HA** (`1,99 s` / ESP32 `3,63 s`) + **Hybrid PostgreSQL 18.3**; **Internal Root CA + mTLS + `wss://`**; **OWASP Argon2id `19 MiB`**; **OASIS CAP 1.2 XML-DSig**; `695/695` test tự động & `12/12` phần cứng thật. |

<details>
<summary><b>📚 Xem bảng ánh xạ chi tiết Bài 1 → Bài 9 giáo trình CMP180</b></summary>

<br>

| Bài | Chủ đề giáo trình CMP180 | Hiện thực chính trong dự án | Lệnh / Demo minh họa |
|---|---|---|---|
| **Bài 1** | Tổng quan mạng, TCP/UDP, mô hình Client–Server | Kiến trúc 4 mặt phẳng phân rạch TCP/TLS uy quyền và UDP advisory | [`ARCHITECTURE.md`](docs/design/ARCHITECTURE.md) |
| **Bài 2** | Quản lý luồng I/O nhị phân (`InputStream`/`OutputStream`) | `FrameCodec` (`4B Big-Endian length` + UTF-8 JSON, `readFully()`, chặn `> 64 KiB` trước cấp phát) | `mvn -pl aegis-protocol test` |
| **Bài 3** | Lập trình đa luồng (`ExecutorService`, đồng bộ hóa) | Sharded `FanoutEngine` (4 worker theo `deviceId`), virtual threads, bounded writer queue 256 + slow-client eviction | `tier2-500client-bench.json` |
| **Bài 4** | Quản lý địa chỉ mạng (`InetAddress`, `NetworkInterface`) | Lọc NIC LAN thật (loại VPN/loopback trên Windows/macOS), kiểm `HTTPS` SAN IP/DNS | `./run` + `--multicast-if` |
| **Bài 5** | `Socket` / `ServerSocket` & giao thức ứng dụng | `TlsGateway` (`:9443`), `HaReplicationServer` (`:9448`), `StatusFeedServer` (`:9444` WS/WSS tự cài đặt), `EBSP/2.0` | `./run operator-ui auto` |
| **Bài 6** | Xử lý đa client & Tuần tự hóa đối tượng | `SessionRegistry`, `AlertArchive` qua **TLS `:9449`** (`ObjectOutputStream` + JEP 290 `ObjectInputFilter` chặn gadget) | `./run archive` |
| **Bài 7** | `DatagramSocket` / UDP | UDP Discovery `DISCOVER_EBS` (`:9999`) kèm chống giả mạo bằng `nonce` phản hồi trong `SERVER_HELLO` qua TLS | `./run client DEV-A-F05-B-01 auto` |
| **Bài 8** | `MulticastSocket` | Phát 1 gói **Scoped `ALERT_HINT`** (`floorNumber`/`zoneCode`, ký Ed25519) tới `239.10.10.10:9998` + benchmark so sánh ngang phạm vi | `LabMain bench` |
| **Bài 9** | Java RMI | `EbsStatsService` chỉ đọc qua **TLS RMI (`:9446`)**, loopback-only, JEP 290 cả server/registry/client, `--rmi-token` & mTLS | `./run rmi` |

*(Xem đầy đủ bảng đối chiếu lớp, file test và kỹ thuật ngoài giáo trình tại [`docs/report/COURSE-MAP.md`](docs/report/COURSE-MAP.md).)*

</details>

---

## 4. Kiến trúc hệ thống (4 Mặt phẳng · 9 Cổng mạng)

```mermaid
flowchart TB
  subgraph P1["1. Command Plane (Điều hành & Quản trị)"]
    OP_FX["Desktop JavaFX OperatorApp<br/>(TLS/mTLS :9443 · HTTPS SAN · 3 Tabs)"]
    WEB_UI["Web Command Center + 3D Twin<br/>(Vite :5173 · Eco GPU · 7 Tabs · VI/EN)"]
    BRIDGE["Java WebBridgeServer<br/>(127.0.0.1:9445 · RAM-only Bearer · Loopback TLS)"]
    WEB_UI -->|HTTP Loopback + Origin Check| BRIDGE
  end

  subgraph CORE["3. Core, Active-Standby HA & Hybrid Persistence (Java 24 · Internal Root CA)"]
    GW["TlsGateway :9443 (TLS/mTLS)<br/>EBSP/2.0 (4B BE + UTF-8 JSON ≤ 64 KiB)"]
    RTR["MessageRouter · AuthRateLimiter · ScopedRBAC (8h TTL)"]
    ENG["AlertService · PriorityScheduler · Sharded FanoutEngine (4 workers) · AdminService"]
    HA["Active-Standby HA TLS :9448<br/>VACUUM INTO + haEpoch (1→2→3) + PG Advisory Lock"]
    DB[("Hybrid 26 bảng (001..004)<br/>Edge: SQLite WAL  |  Enterprise: PostgreSQL 18.3 HikariCP<br/>Outbox + SHA-256 Audit Hash-Chain")]
    OBS["WS/WSS :9444 · TLS RMI :9446 (JEP 290) · HTTP CAP XML-DSig/Metrics :9447 · TLS Archive :9449"]
    GW --> RTR --> ENG --> DB
    ENG --> OBS
    HA <--> DB
  end

  subgraph P2["2. Delivery Plane (Đầu cuối nhận cảnh báo)"]
    CL_FX["Desktop JavaFX ClientApp<br/>(SQLite Inbox · ACK 2 tầng · HA Failover · SOS)"]
    ESP["ESP32-S3 Zone Beacon (Phần cứng thật)<br/>(Pin aegis-ca.crt · LittleFS · TFT/LED/Còi · HA 3,63 s)"]
    SIM["Java Fleet Simulator<br/>(1–1.000 Agent · 500/500 ACK · Chaos Seed)"]
  end

  subgraph P4["4. Discovery & Advisory Plane (UDP — Không tin cậy)"]
    UDP["UDP Discovery :9999 (discoverTrusted + SERVER_HELLO nonce)<br/>Scoped Multicast 239.10.10.10:9998 (Ed25519 floor/zone)"]
  end

  OP_FX <-->|TLS/mTLS :9443| GW
  BRIDGE <-->|Loopback TLS :9443| GW
  GW <-->|TLS/mTLS :9443 + ACK 2 tầng| CL_FX
  GW <-->|TLS :9443 + ACK 2 tầng| ESP
  GW <-->|TLS :9443| SIM
  ENG -.->|Ký Ed25519 + scope| UDP
  UDP -.->|Lọc phạm vi → SYNC qua TLS| CL_FX
  UDP -.->|Lọc phạm vi → SYNC qua TLS| ESP
  OBS -->|WS/WSS status/1| WEB_UI
```

### Bản đồ 9 dịch vụ mạng & Cổng

| Cổng | Giao thức | Bind mặc định | Vai trò & Lớp bảo vệ |
|---:|---|---|---|
| **`9443`** | TCP / **TLS 1.3** (tùy chọn **mTLS**) | `0.0.0.0` | **Cổng EBSP/2.0 uy quyền duy nhất** (Operator, Client, ESP32-S3, Simulator) · `AuthRateLimiter` · khung `<= 64 KiB` |
| **`9444`** | TCP / **WS** hoặc **`wss://`** (`--ws-tls`) | `127.0.0.1` (`--lan-status`) | Luồng `status/1` thời gian thực cho 3D Digital Twin · kiểm `Origin` chặt (`403` nguồn lạ) |
| **`9445`** | HTTP Loopback | `127.0.0.1` | Cầu nối Java `WebBridgeServer` cho tab Vận hành & Quản trị Web · `/api/health` (`haRole`/`haEpoch`/`dbDialect`/`wsTls`/`mtlsRequired`/`auditHeadHash`), RAM-only Bearer (TTL 8h), `POST /api/admin/logout`, `GET /api/admin/audit/verify` · loopback TLS tới `:9443` |
| **`9446`** | **TLS RMI** (`rmi+tls://`) | `127.0.0.1` | `EbsStatsService` chỉ đọc (Bài 9) · JEP 290 `ObjectInputFilter` cả 3 phía + `--rmi-token` + mTLS |
| **`9447`** | HTTP | `127.0.0.1` | `/healthz` (`status`/`role`/`db`/`haEpoch`), `/metrics` (Prometheus), `/cap/{id}.xml` (**CAP 1.2 XML-DSig**) |
| **`9448`** | TCP / **TLS** (tùy chọn **mTLS**) | `0.0.0.0` (khi HA) | Kênh nhân bản **Active-Standby HA** (`VACUUM INTO` snapshot + SHA-256 + `haEpoch` + heartbeat không chặn) |
| **`9449`** | TCP / **TLS** (tùy chọn **mTLS**) | `127.0.0.1` | `AlertArchive` tuần tự hóa đối tượng (Bài 6) · `Semaphore(16)` + JEP 290 `ObjectInputFilter` |
| **`9999`** | UDP Broadcast | `0.0.0.0` | `DISCOVER_EBS` (Bài 7) — chỉ là gợi ý địa chỉ; `nonce` + `serverId` bắt buộc xác thực qua `SERVER_HELLO` trên TLS |
| **`9998`** | UDP Multicast (`239.10.10.10`) | LAN NIC (TTL=1) | `ALERT_HINT` ký **Ed25519** kèm phạm vi `floorNumber`/`zoneCode` (Bài 8) — lọc bỏ ngoài phạm vi trước khi `SYNC` |
| **`5173`** | HTTP (Dev UI) | `localhost` | Vite + Three.js **3D Digital Twin Dashboard** (7 tab song ngữ VI/EN) |

### Cấu trúc các module chính

| Module | Công nghệ & Vai trò | Kiểm thử |
|---|---|---:|
| [`aegis-protocol`](aegis-protocol) | EBSP/2.0: `FrameCodec` (`4B BE + JSON`), DTO, enum `Role`/`Priority`, validation bất biến | **57** |
| [`aegis-core`](aegis-core) | `AckLedger`, `RetryPolicy`, `DedupIndex`, `ScopedRbac`, `TargetResolver`, `PriorityScheduler` | **76** |
| [`aegis-persistence`](aegis-persistence) | Dual `DbDialect` (SQLite WAL + PostgreSQL 18.3 HikariCP, **26 bảng** `001..004`), `AuditRepo` SHA-256 Hash-Chain, atomic `recordAttemptAndMarkSent`, `RecoveryScanner` *(gồm 5/5 native PG IT)* | **81** |
| [`aegis-server`](aegis-server) | `TlsGateway`, `MessageRouter` (budget khung `<= 50 KiB` + DB device search/count), `FanoutEngine` 4 shard, `HaReplicationServer`/`HaStandbyAgent` (`haEpoch` + `pg_try_advisory_lock`), `WebBridgeServer`, `StatusFeedServer`, `CapXmlSigner`, TLS RMI, TLS `AlertArchive`, `AuditVerifyMain`, Argon2id `19 MiB` *(gồm 2/2 native PG IT)* | **199** |
| [`aegis-client`](aegis-client) | JavaFX `OperatorApp` (3 tab + tìm kiếm thiết bị) & `ClientApp` (`PopupActionController` tái sử dụng đa chu kỳ, không deadlock AWT, âm thanh `javax.sound.sampled`, SOS, HA rediscovery), `OperatorCli`, `TlsSupport` (`HTTPS` SAN + mTLS) | **109** |
| [`aegis-simulator`](aegis-simulator) | Headless simulator `1–1.000` agent + 6 kịch bản fault injection tái lập bằng seed (`clean`, `lossy`, `delayed`, `duplicate`, `flaky`, `mixed`) | **20** |
| [`aegis-network-lab`](aegis-network-lab) | `TrustedDiscovery`, `Ed25519` Scoped Multicast, `AlertArchive` TLS (JEP 290), `FanoutBenchmark` (`TCP_SCOPED_FANOUT` vs `MULTICAST_HINT_PLUS_TLS_SYNC`) | **67** |
| [`aegis-dashboard`](aegis-dashboard) | Web Vite + Three.js **3D Digital Twin** (Eco GPU `0/2/10/30/60` FPS, 40 phòng tương tác, Night Sky Dome, 7 tab: Twin · Sự cố · Chaos · Báo cáo · Phễu · Vận hành · Quản trị có Search/Logout/Audit Verify, 100% VI/EN) | **61** |
| [`firmware/zone-beacon`](firmware/zone-beacon) | C++/PlatformIO cho **ESP32-S3** (RAM `17,9%`, Flash `20,7%`): pin `aegis-ca.crt`, kiểm chặt `SERVER_HELLO` `nonce`/`serverId`, UTC offline, LittleFS inbox bền qua mất điện, HA rediscovery nhanh, TFT + 3 LED + còi + ACK/SOS | **12/12 HW** |
| [`scripts/`](scripts) | `demo-web.sh`, `gen-server-cert.sh` (Internal Root CA + mTLS), `ebsp.py`, bộ test tích hợp Python (`test-task2.py` + `test-admin-bridge.py`) | **25** |

---

## 5. Tính năng cốt lõi & Nâng cao

### 1. Bốn mức ưu tiên gắn với 9 mẫu kịch bản thực tế tòa nhà (SOP VI + EN)

| Mức ưu tiên | Tình huống tòa nhà thực tế (`ServerStore` SOP) | Phản hồi trên `ClientApp` (PC) & `ESP32-S3` (Phần cứng) |
|---|---|---|
| **`CRITICAL`** | Cháy / khói sơ tán khẩn cấp (`FIRE_EVAC`) | Chiếm hàng đợi ưu tiên ngay lập tức · Thẻ đỏ + popup · 3D nhấp nháy đỏ + beacon · Đèn đỏ nháy nhanh + còi 5 nhịp/3s tới khi có `ACK_USER` |
| **`EMERGENCY`** | Rò rỉ khí/hóa chất (`HAZMAT_LEAK`), An ninh (`SECURITY_LOCKDOWN`), Y tế (`MEDICAL_HELP`) | Ưu tiên cao · Thẻ cam đỏ · Đèn đỏ nháy + còi 3 nhịp/3s *(đã kiểm chứng trên ESP32-S3 thật `232,4 ms`)* |
| **`WARNING`** | Cúp điện đột xuất (`POWER_OUTAGE`), Sự cố LAN (`NET_OUTAGE`), Rò rỉ nước (`WATER_LEAK`) | Thẻ vàng · Đèn vàng + 2 tiếng bíp chậm mỗi 8s, tránh gây hoảng loạn |
| **`INFO`** | Bảo trì định kỳ (`PLANNED_MAINT`), **Báo an toàn (`ALL_CLEAR`)** | Thẻ xanh dương / **màn hình xanh lá `ALL_CLEAR`** (tự hết hạn 10 phút) · Tắt còi & đóng popup ngay · Xuất **CAP 1.2 `<responseType>AllClear</responseType>`** có chữ ký XML-DSig |

### 2. Vòng ứng phó khép kín 2 chiều (End-to-End Incident Lifecycle)

1. **Báo sự cố từ hiện trường (`DEVICE_SOS`):** Nhân viên bấm nút SOS trên `ClientApp` hoặc giữ nút SOS 3 giây trên **ESP32-S3** → Server xác thực vị trí phòng/tầng từ phiên TLS và lưu bền 30 phút qua restart.
2. **Nâng cấp 1 chạm (`Escalate`):** Trực ban kiểm tra trên `OperatorApp` hoặc Web Command Center rồi bấm **1 chạm Escalate** (chống báo động giả), phát cảnh báo xuống đúng tầng/toàn tòa nhà.
3. **Điểm danh an toàn (`Safety Roll-Call`):** Tách bạch rõ `ACK_RECEIVED` (máy đã lưu) và `ACK_USER` (người đã bấm), liệt kê đích danh từng thiết bị & phòng chưa xác nhận.
4. **Cập nhật & Báo an toàn (`UPDATE rev 2` → `ALL_CLEAR`):** Phát bản cập nhật hướng dẫn mới (tăng `revision`, không hồi sinh bản cũ khi `SYNC`), và kết thúc sự cố bằng lệnh kép **All-Clear** (ADR-0002) chuyển xanh đồng loạt trên 3D Twin, PC và ESP32-S3.

### 3. Sẵn sàng cao Active-Standby HA & Hybrid Persistence

- **Chế độ Edge mặc định (Zero-Docker):** 2 nút Java (`./run ha-primary` và `./run ha-standby <ip>:9448`) sao lưu nguyên tử SQLite bằng `VACUUM INTO` + SHA-256 qua TLS. Khi Primary sập (`kill -9`), Standby tự thăng cấp với **`haEpoch` đơn điệu (`1 → 2 → 3`)** (chặn nút cũ tái xuất gây split-brain); cả Windows `ClientApp` lẫn **ESP32-S3 thật** tự phát hiện Standby và nối lại mà **không mất bất kỳ cảnh báo nào**.
- **Chế độ Enterprise Hybrid (PostgreSQL 18.3 + HikariCP):** Chỉ cần chuyển `--db-type postgres` (`./run postgres` hoặc `docker-compose.yml` tùy chọn), dùng **cùng 26 bảng** (`db/pg/001..004`), tự động khóa lãnh đạo phân tán bằng **`pg_try_advisory_lock`** ngăn 2 Primary cùng hoạt động.

---

## 6. Khởi chạy nhanh (Quickstart)

### Yêu cầu môi trường
- **JDK 24+** (Zulu / Temurin / Homebrew) & **Maven 3.9+**
- **Node.js 20+** & **npm** (cho Web 3D Dashboard)
- *(Tùy chọn)* **PostgreSQL 18** hoặc **Docker** (chỉ khi thử chế độ Enterprise Hybrid `--db-type postgres`), **PlatformIO** (chỉ khi nạp lại ESP32-S3).

### Cách 1 — Chạy thử nhanh 1 máy (1 lệnh duy nhất, không cần Docker)

```bash
# macOS / Linux / Git Bash:
./run

# Windows PowerShell:
.\run.cmd
```

1. Mở **`http://localhost:5173`** → đợi huy hiệu góc phải chuyển **`TRỰC TIẾP`**.
2. Chuyển sang tab **Vận hành** (`Operator`) → đăng nhập `admin` / `admin-demo-secret`.
3. Bấm **Khởi động đội máy (20)** → chọn kịch bản **Cháy/Khói F05** → quan sát tòa nhà 3D chuyển đỏ nhấp nháy, xem bảng Điểm danh, thử **Demo Retry** (3s/6s/12s → `FAILED`) và kết thúc bằng **Báo an toàn (All-Clear)**.
4. Chuyển sang tab **Quản trị** (`Admin`) để thử tìm kiếm trong 480 thiết bị, cấp/khóa thiết bị mới, duyệt/thu hồi quyền và bấm **Kiểm tra chuỗi Audit (SHA-256)**.
5. Nhấn `Ctrl+C` ở terminal để dừng gọn toàn bộ dịch vụ.

### Cách 2 — Demo bảo vệ 2 máy vật lý + ESP32-S3 (Khuyến nghị lúc bảo vệ)

> 📖 Xem kịch bản chi tiết 4 cảnh tại [`docs/guides/DEMO-DEFENSE-2MACHINES.md`](docs/guides/DEMO-DEFENSE-2MACHINES.md) và cẩm nang A–Z tại [`docs/guides/MASTER-GUIDE-AND-DEMO.md`](docs/guides/MASTER-GUIDE-AND-DEMO.md).

1. **Máy 1 (MacBook — Server Primary + Web 3D Twin):**
   ```bash
   ./run demo reset DEV-A-F05-A-02 DEV-A-F05-B-01 && ./run
   ```
   *(Reset sạch về 2 thiết bị thật để bảng Điểm danh Roll-Call hiển thị gọn **`2/2`**, 0 `FAILED`; chạy 100% Java runtime + Vite.)*
2. **Đồng bộ chứng chỉ công khai:** Chép `certs/aegis-truststore.p12` (chỉ chứa Root CA công khai, không chứa khóa bí mật) từ Máy 1 sang cùng vị trí trên Máy 2.
3. **Máy 2 (Laptop Windows — 2 cửa sổ PowerShell riêng biệt):**
   ```powershell
   # Cửa sổ 1 — Trung tâm Điều hành Desktop JavaFX (Operator & Admin Console):
   .\run.cmd operator-ui auto

   # Cửa sổ 2 — Máy trạm nhân viên JavaFX (Tầng 5 · Văn phòng Kinh doanh):
   .\run.cmd client DEV-A-F05-B-01 auto
   ```
4. **Cắm nguồn ESP32-S3 (`DEV-A-F05-A-02`):** Thiết bị tự vào Wi-Fi 2,4 GHz → UDP Discovery → TLS Internal CA → lên `ONLINE` cùng phòng Tầng 5.

### Bảng lệnh nhanh `./run` (`run.cmd` trên Windows)

| Lệnh | Tác dụng |
|---|---|
| `./run` | Khởi động Edge Server (SQLite WAL) + WebBridge + Web 3D Dashboard (`:5173`) |
| `./run --ws-tls --require-mtls` | Chạy chế độ tăng cường bảo mật toàn phần (`wss://` + bắt buộc mTLS chứng chỉ client) |
| `./run operator-ui auto` | Mở ứng dụng Desktop JavaFX **Operator & Admin Console** (tự tìm server qua LAN) |
| `./run client DEV-A-F05-B-01 auto` | Mở ứng dụng Desktop JavaFX **Workstation Client** cho thiết bị cụ thể |
| `./run operator publish\|status\|cancel` | Công cụ dòng lệnh Operator 100% Java qua TLS `:9443` |
| `./run ha-primary` / `./run ha-standby <ip>:9448` | Khởi động cụm **Active-Standby HA 2 nút** (sao lưu TLS `:9448`, tự thăng cấp khi `kill -9`) |
| `./run postgres` | Chạy chế độ **Enterprise Hybrid** dùng PostgreSQL + HikariCP (`AEGIS_PG_URL`) |
| `./run verify-audit [--db ...] [--json]` | Kiểm định toàn vẹn chuỗi băm **SHA-256 Audit Hash-Chain** |
| `./run rmi` / `./run archive` | Truy vấn thống kê **TLS RMI `:9446`** (Bài 9) & kiểm tra **TLS `AlertArchive` `:9449`** (Bài 6) |
| `./run --help` | In đầy đủ danh sách lệnh và biến môi trường hỗ trợ |

### Tài khoản demo mặc định *(Lab Only — Server tự nạp bằng Argon2id `19 MiB`)*

| Tài khoản | Mật khẩu | Vai trò (`Role`) | Phạm vi quyền |
|---|---|---|---|
| `admin` | `admin-demo-secret` | `SYSTEM_ADMIN` | Toàn hệ thống, quản trị user/grant/device, kiểm định Audit |
| `secops` | `secops-demo-secret` | `SECURITY_OPERATOR` | Phát/cập nhật/hủy cảnh báo toàn tòa nhà `AEGIS-BLD-A` |
| `floor7` | `floor7-demo-secret` | `FLOOR_MANAGER` | Chỉ được phát cảnh báo trong **Tầng 7** (phát sang Tầng 5 → bị chặn `FORBIDDEN`) |
| `employee` | `employee-demo-secret` | `EMPLOYEE` | Chỉ nhận cảnh báo & xác nhận `ACK_USER`, không có quyền phát |
| `DEV-A-F{01..10}-{A..D}-{01..12}` | `device-demo-secret` | `DEVICE` | 480 thiết bị mẫu (dùng `--unique-device-secrets` để cấp khóa riêng từng thiết bị) |

<details>
<summary><b>🔧 Hướng dẫn thủ công & Nâng cao (Build, Test, PKI Internal CA, Simulator, Multicast Benchmark, ESP32-S3)</b></summary>

#### Build & Chạy toàn bộ bộ test tự động
```bash
bash scripts/dev.sh            # mvn -DskipTests package
bash scripts/test.sh           # chạy toàn bộ test Java (609 tests)
cd aegis-dashboard && npm test && npm run build   # 61 tests + Vite build
```

#### Tạo chứng chỉ PKI 2 tầng (Internal Root CA + Node + Client mTLS)
```bash
bash scripts/gen-server-cert.sh certs aegis-demo --force \
  --extra-san ip:192.168.1.9 --extra-san ip:192.168.1.7
bash scripts/gen-server-cert.sh certs aegis-demo --node standby --force \
  --extra-san ip:192.168.1.9 --extra-san ip:192.168.1.7
bash scripts/gen-server-cert.sh certs aegis-demo --client-cert dev01 --force
```

#### Chạy Simulator chịu tải (100–500 agent + fault injection)
```bash
mvn -pl aegis-simulator org.codehaus.mojo:exec-maven-plugin:3.2.0:exec \
  -Dexec.executable=java -Dexec.args="-classpath %classpath aegis.simulator.SimulatorMain \
  --agents 150 --scenario mixed --seed 42 --host localhost --port 9443 \
  --device-prefix SIM-DEV --device-secret device-demo-secret \
  --truststore ../certs/aegis-truststore.p12 --truststore-password aegis-demo --duration 30"
```
*(Lưu ý: fleet `SIM-DEV-*` cần đăng ký trước vào bảng `devices` — xem hướng dẫn tại [`docs/guides/BUILD.md`](docs/guides/BUILD.md).)*

#### Chạy thí nghiệm Multicast & Benchmark (Bài 8)
```bash
mvn -q -pl aegis-network-lab compile exec:java \
  -Dexec.mainClass=aegis.networklab.LabMain \
  -Dexec.args="bench --subscribers 16 --messages 100"
```

#### Nạp firmware cho mạch thật ESP32-S3 (`firmware/zone-beacon`)
```bash
cd firmware/zone-beacon
cp include/secrets.example.h include/secrets.h        # điền Wi-Fi 2,4 GHz + mã thiết bị
python3 tools/gen_server_cert_h.py ../../certs/aegis-ca.crt
pio run -t upload --upload-port /dev/cu.usbmodem5D330671011
```

#### Chế độ dataset offline (`seed_demo.sql` — tách riêng DB demo thật)
```bash
bash scripts/initdb.sh demo-offline.db
sqlite3 demo-offline.db < aegis-persistence/src/main/resources/db/seed_demo.sql
sqlite3 demo-offline.db 'PRAGMA foreign_key_check;'
```

</details>

---

## 7. Bảo mật chiều sâu (Tier-2)

- **PKI 2 tầng (Internal Root CA) & Xác thực mạnh:** `certs/aegis-ca.crt`/`.p12` ký chứng chỉ riêng cho Primary, Standby (`EKU=serverAuth,clientAuth`) và client (`EKU=clientAuth`). Bắt buộc xác minh `HTTPS` SAN và kiểm khớp `SERVER_HELLO` `nonce`/`serverId` trên cả Java lẫn ESP32-S3; hỗ trợ bật `--require-mtls` và `--ws-tls` (`wss://` kèm kiểm `Origin` nghiêm ngặt).
- **Mật khẩu & Phiên làm việc:** **OWASP Argon2id `19 MiB`** (`19.456 KiB`), tùy chọn `--unique-device-secrets` (`chmod 0600`), Operator Bearer lưu hoàn toàn trong RAM trình duyệt với **TTL tuyệt đối 8 giờ** (`SESSION_TTL_EXPIRED`), nút đăng xuất Admin thu hồi phiên tức thì.
- **Toàn vẹn kiểm toán & Chuẩn mở:** **SHA-256 Audit Hash-Chain** mã hóa độ dài tường minh (`004_audit_hash_chain.sql`), kiểm định bằng `./run verify-audit` và nút Verify trên tab Admin; tệp **OASIS CAP 1.2 XML** ký bằng **W3C Enveloped XML-DSig (`RSA-SHA256`)** hợp lệ XSD `CAP-v1.2.xsd`.
- **Phòng thủ tầng mạng & Deserialization:** `AuthRateLimiter` trên cả `:9443` và HA `:9448`; giới hạn khung `64 KiB`; hàng đợi ghi giới hạn 256 phần tử + loại client chậm (`aegis_slow_client_drops_total`); chữ ký **Ed25519** cho gói multicast hint; **JEP 290 `ObjectInputFilter`** bảo vệ đồng thời cả **TLS RMI (`:9446`)** và **TLS `AlertArchive` (`:9449`)**.

> [!NOTE]
> **Giới hạn trung thực (Phạm vi đồ án):** Chứng chỉ sử dụng Internal Root CA tự quản lý trong phòng lab (chưa tích hợp OCSP/CRL hoặc CA công cộng), có sẵn tài khoản mật khẩu demo phục vụ chấm bài, và neo `headHash` ra kho bất biến ngoài DB (WORM/S3) là bước nâng cấp tiếp theo cho môi trường sản xuất. Chi tiết mô hình đe dọa xem [`docs/design/SECURITY.md`](docs/design/SECURITY.md) và [`docs/adr/0003-tier2-ha-hybrid-trust-audit.md`](docs/adr/0003-tier2-ha-hybrid-trust-audit.md).

---

## 8. Kiểm thử & Bằng chứng thực đo

> Mọi con số dưới đây đều trích trực tiếp từ log thực thi thật kèm `runId`, commit SHA và cấu hình máy đo trong [`docs/evidence/`](docs/evidence/).

| Hạng mục kiểm chứng | Kết quả thực đo | Tệp bằng chứng |
|---|---|---|
| **Toàn bộ Test Suite tự động (`main`, PR #23–#24)** | **`695 / 695` PASS** (`609` Java + `61` Dashboard + `25` Python; baseline `663` + `32` test hồi quy PR #23–#24) | [`verify-2026-12-25.log`](docs/evidence/verify/verify-2026-12-25.log) · GitHub CI |
| **Chịu tải 500 Client TLS (Sharded Fanout)** | `500/500` ACK (`100%`), `0` retry, publish `32,79 ms`, DB `p50=428,30 ms / p95=828,97 ms / p99=855,13 ms`, audit `1.003/1.003 VALID` | [`tier2-500client-bench.json`](docs/evidence/benchmark/tier2-500client-bench.json) |
| **Active-Standby HA Failover (`kill -9`)** | 2 tiến trình: **`1,99 s`** (chuẩn) · **`2,39 s`** (mTLS) · ESP32-S3 thật: **`3,63 s`** (`282 ms` TLS cert Standby, `14/14` audit `VALID`) · Xuyên máy Mac→Windows: `9,998 s` (`402/402 VALID`), `0` mất tin | [`smoke-2026-12-25.log`](docs/evidence/verify/smoke-2026-12-25.log) · [`2026-12-25-tier2-zone-beacon.md`](docs/evidence/hardware/2026-12-25-tier2-zone-beacon.md) |
| **Phần cứng thật ESP32-S3 (`H01–H12`)** | **`12/12` PASS**: `EMERGENCY` `232,4 ms`, `Auto-Expiry` 15s TTL → `ACK_CANCEL` `200,5 ms`, `H10` hard-reset offline nạp 15 tin LittleFS trong `3,26 s` trước Wi-Fi | [`2026-12-25-tier2-zone-beacon.md`](docs/evidence/hardware/2026-12-25-tier2-zone-beacon.md) |
| **Ưu tiên `CRITICAL` & Khôi phục `SYNC`** | E1: `CRITICAL` **`176,5 ms`** vượt 10.000 `INFO` (`10,9 s`); E5: Reconnect `SYNC` **`0,27 s`**; Thu hồi quyền cắt TLS **`3,5 ms`** | [`cdc4c40107b1.json`](docs/evidence/core/cdc4c40107b1.json) |
| **Multicast + TLS SYNC (Đánh đổi trung thực)** | 16 sub × 100 msg × 512 B trên `239.10.10.10`: **Scoped 10%** (`500` frame / `163.901 B`) **giảm `−84,8%` frame / `−85,5%` byte** so với Full 100% pull (`3.300` frame / `1.134.238 B`), nhưng tốn hơn `TCP_SCOPED_FANOUT` (`200` frame / `102.762 B`, `+150,0%` frame / `+59,5%` byte) — khẳng định trung thực multicast là kênh đánh thức phụ trợ | [`fanout-tier2-scoped10.json`](docs/evidence/benchmark/fanout-tier2-scoped10.json) · [`fanout-tier2-full100.json`](docs/evidence/benchmark/fanout-tier2-full100.json) |
| **Peer-Review độc lập & Hội đồng thẩm định** | Peer-review Tier-2 **`PASS`** (`0` lỗi mở) · Thẩm định mù hội đồng đạt **`10,00 / 10,00`** (`7,00` LTM + `3,00` Hoàn thiện) | [`tier2-hybrid-review.md`](docs/reviews/tier2-hybrid-review.md) · [`final-council-verdict.md`](docs/reviews/final-council-verdict.md) |

---

## 9. Cấu trúc thư mục

```text
aegis-ebs/
├── pom.xml                        # Maven multi-module reactor (7 module Java)
├── run  /  run.cmd                # Bộ khởi chạy thống nhất (macOS / Linux / Windows)
├── docker-compose.yml             # PostgreSQL 18 tùy chọn cho chế độ Enterprise Hybrid
├── aegis-protocol/                # Giao thức EBSP/2.0: framing, DTO, validation
├── aegis-core/                    # Lõi nghiệp vụ: ACK, Retry, Dedup, RBAC, PriorityScheduler
├── aegis-persistence/             # Hybrid SQLite WAL + PostgreSQL 18.3 (26 bảng, Audit Hash-Chain)
├── aegis-server/                  # TLS Gateway, Sharded Fanout, Active-Standby HA, WebBridge, CAP, RMI
├── aegis-client/                  # Desktop JavaFX OperatorApp & ClientApp + OperatorCli
├── aegis-simulator/               # Fleet simulator 1–1.000 agent + Chaos fault injection
├── aegis-network-lab/             # UDP Discovery, Scoped Ed25519 Multicast, TLS AlertArchive, Benchmark
├── aegis-dashboard/               # Web Vite + Three.js 3D Digital Twin (Eco GPU, 7 Tabs, VI/EN)
├── firmware/                      # zone-beacon (ESP32-S3 thật) + hw-test (bài thử lắp ráp)
├── scripts/                       # dev.sh, test.sh, gen-server-cert.sh, demo-web.sh, ebsp.py
├── docs/                          # Toàn bộ tài liệu thiết kế, báo cáo, slide, phần cứng, bằng chứng
└── .github/workflows/ci.yml       # GitHub Actions CI (Java 24 + PostgreSQL + Dashboard + Python)
```

---

## 10. Bản đồ tài liệu

| Nhóm | Tài liệu tiêu biểu | Nội dung chính |
|---|---|---|
| **Bắt đầu & Demo** | [`VISUAL-DEMO-PLAYBOOK.md`](docs/guides/VISUAL-DEMO-PLAYBOOK.md) · [`MASTER-GUIDE-AND-DEMO.md`](docs/guides/MASTER-GUIDE-AND-DEMO.md) · [`DEMO-DEFENSE-2MACHINES.md`](docs/guides/DEMO-DEFENSE-2MACHINES.md) · [`BUILD.md`](docs/guides/BUILD.md) | Sổ tay thực hành trực quan 50 ảnh chụp thực tế (đồng bộ 4 màn hình qua 10 bước cốt lõi), cẩm nang sử dụng A–Z, kịch bản demo bảo vệ 2 máy + ESP32-S3, build tái lập < 30 phút |
| **Báo cáo & Bảo vệ** | [`PRESENTATION-BRIEF.md`](docs/report/PRESENTATION-BRIEF.md) · [`BAO-CAO.md`](docs/report/BAO-CAO.md) · [`SLIDES.md`](docs/report/SLIDES.md) · [`COURSE-MAP.md`](docs/report/COURSE-MAP.md) · [`DEFENSE-QA.md`](docs/report/DEFENSE-QA.md) | Hồ sơ trả lời 4 câu hỏi giảng viên, Báo cáo mẫu HUTECH (`BAO-CAO.docx`), Slide (`SLIDES.pptx`), 29 câu Q&A bảo vệ |
| **Kiến trúc & Bảo mật** | [`ARCHITECTURE.md`](docs/design/ARCHITECTURE.md) · [`PROTOCOL.md`](docs/design/PROTOCOL.md) · [`ERD.md`](docs/design/ERD.md) · [`SECURITY.md`](docs/design/SECURITY.md) · [`GLOSSARY.md`](GLOSSARY.md) · [`docs/adr/`](docs/adr/) | Kiến trúc 4 mặt phẳng, đặc tả EBSP/2.0, ERD 26 bảng, Threat Model, Từ điển nghiệp vụ, ADR 0001–0003 |
| **Phần cứng ESP32-S3** | [`ZONE-BEACON.md`](docs/hardware/ZONE-BEACON.md) · [`docs/hardware/parts/`](docs/hardware/parts/INDEX.md) · [`2026-12-25-tier2-zone-beacon.md`](docs/evidence/hardware/2026-12-25-tier2-zone-beacon.md) | Linh kiện, sơ đồ nối dây, hướng dẫn lắp breadboard tương tác, kết quả đo `12/12` + HA `3,63 s` |
| **Kiểm thử & Quy trình** | [`TEST-PLAN.md`](docs/report/TEST-PLAN.md) · [`docs/evidence/`](docs/evidence/) · [`docs/reviews/`](docs/reviews/) · [`Agents.md`](Agents.md) | 30 acceptance test + 16 chaos scenario (`C01–C16`), toàn bộ bằng chứng đo đạc, báo cáo peer-review & quy trình đa agent |

---

## 11. Học thuật & Giấy phép

- **Học phần:** CMP180 — Lập trình mạng máy tính · Đại học Công nghệ TP.HCM (**HUTECH**) · Năm học **2025–2026**
- **Giảng viên hướng dẫn:** ThS. Nguyễn Văn Cẩn
- **Nhóm thực hiện:** Nguyễn Ngọc Tình · Bùi Thanh Long Ẩn · Nguyễn Hoàng Tùng · Võ Thành Đông
- **Tài liệu tham khảo:** Giáo trình CMP180 (Bài 1–9), OASIS CAP v1.2, W3C XML-DSig, RFC 8032 (Ed25519), RFC 6455 (WebSocket), RFC 8085 (UDP), OWASP Password Storage Cheat Sheet, SQLite WAL, Three.js.
- **Giấy phép:** Mã nguồn và tài liệu do nhóm biên soạn phát hành theo giấy phép **[MIT](LICENSE)**. *Ngoại lệ:* thư mục [`docs/course/`](docs/course/README.md) thuộc bản quyền nhà trường/tác giả giáo trình và hình ảnh linh kiện trong `docs/hardware/parts/hinh-anh/` thuộc bên cung cấp.
