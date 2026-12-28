<div align="center">

# AEGIS-EBS
### Advanced Emergency Governance & Intelligent Signaling

**Hệ thống Thông báo Khẩn cấp cho Tòa nhà Văn phòng (Emergency Broadcast System)**  
Đồ án học phần **CMP180 — Lập trình mạng máy tính** · Đại học Công nghệ TP.HCM (**HUTECH**)

[![CI](https://github.com/twotnguyen/aegis-ebs/actions/workflows/ci.yml/badge.svg)](https://github.com/twotnguyen/aegis-ebs/actions/workflows/ci.yml)
[![Release Apps](https://github.com/twotnguyen/aegis-ebs/actions/workflows/release-apps.yml/badge.svg)](https://github.com/twotnguyen/aegis-ebs/actions/workflows/release-apps.yml)
![Java 24](https://img.shields.io/badge/Java-24%20(Maven%20Reactor)-ED8B00?logo=openjdk&logoColor=white)
![Flutter](https://img.shields.io/badge/Flutter-Native%20Desktop%20%26%20Mobile-02569B?logo=flutter&logoColor=white)
![Protocol](https://img.shields.io/badge/Protocol-EBSP%2F2.0%20(40%20Types)%20TLS%20%2B%20Ed25519-0284c7)
![Tests](https://img.shields.io/badge/Automated%20Tests-748%2F748%20PASS-16a34a)
![Hardware](https://img.shields.io/badge/ESP32--S3-8%2F8%20PIO%20%2B%2012%2F12%20HW%20%2B%20HA%203.63s-7c3aed)
![License](https://img.shields.io/badge/License-MIT-334155)

🌐 **Tiếng Việt** (bản chính) · [English](README.en.md) · [Mục lục Tài liệu](docs/README.md) · [Kịch bản Demo Hệ sinh thái 5+ Thiết bị](docs/guides/DEMO-DEFENSE-ECOSYSTEM.md) · [Hướng dẫn Flutter App](docs/guides/FLUTTER-APP-GUIDE.md)

[Tổng quan](#1-tổng-quan--chỉ-số-kiểm-chứng) · [Giao diện](#2-giao-diện--bằng-chứng-thực-tế) · [Đối chiếu CMP180](#3-đối-chiếu-đề-tài--thang-chấm-7030) · [Kiến trúc](#4-kiến-trúc-hệ-thống-4-mặt-phẳng--5-đầu-cuối) · [Tính năng](#5-tính-năng-cốt-lõi--nâng-cao-thực-tế) · [Khởi chạy nhanh](#6-khởi-chạy-nhanh-quickstart) · [Bảo mật](#7-bảo-mật-chiều-sâu-tier-2) · [Kiểm thử & Bằng chứng](#8-kiểm-thử--bằng-chứng-thực-đo) · [Tài liệu](#10-bản-đồ-tài-liệu)

</div>

> [!CAUTION]
> **SIMULATION / TRAINING ONLY.** Đây là nguyên mẫu học thuật phục vụ môn học, **không** thay thế hệ thống báo cháy, phát thanh sơ tán hay thiết bị an toàn sinh mạng đã được chứng nhận. Mọi cảnh báo trong demo đều mang nhãn mô phỏng (`simulation: true`); không phát cảnh báo giả tới người không tham gia thử nghiệm.

---

## 1. Tổng quan & Chỉ số kiểm chứng

**AEGIS-EBS** là trung tâm chỉ huy phát cảnh báo khẩn cấp và điều hành an toàn nội bộ (**100% LAN offline**, không phụ thuộc Internet, cloud push hay message broker làm kênh chính) cho **hệ sinh thái 5 đầu cuối đồng bộ** (**Mac Host Server `AEGIS-EBS.app`** · **Desktop Windows/macOS** · **Mobile Android/iOS** · **Web 3D Digital Twin** · **ESP32-S3 Zone Beacon tích hợp cảm biến lửa KY-026 & khí/khói MQ-2**), xây dựng trên lõi **Java 24 Socket tự cài đặt giao thức EBSP/2.0 (40 loại thông điệp)** và **TLS 1.3 / Internal Root CA**.

Hệ thống triển khai theo kiến trúc **Tier-2 (`2A + Hybrid`)**: mặc định chạy cực gọn **không cần Docker** (Edge SQLite WAL + **Active-Standby HA 2 nút** qua Java TLS Socket `:9448`) để trình diễn mượt trên mạng LAN/Hotspot, đồng thời hỗ trợ chuyển ngay sang **Enterprise Hybrid PostgreSQL 18.3 + HikariCP** (`--db-type postgres`) dùng chung **đúng 26 bảng** (`db/001..004 == db/pg/001..004`).

| Chỉ số thực đo | Kết quả kiểm chứng (28/12/2026) | Nguồn bằng chứng |
|---|---|---|
| **Kiểm thử tự động** | **`748 / 748` PASS** (`626` Java · `69` Dashboard · `25` Python · `28` Flutter incl. Live Dart↔Java TLS 1.3 · `0` lỗi) | [`verify-2026-12-28.log`](docs/evidence/verify/verify-2026-12-28.log) |
| **Đóng gói & Auto-Update đa OS** | macOS **`AEGIS-EBS.app` (51,8 MB)** + CI [`.github/workflows/release-apps.yml`](.github/workflows/release-apps.yml) (`macOS` + `Windows x64` + `Android APK` + GitHub Release) + **Hybrid Auto-Update** (`LAN :9447/updates/` → GitHub, SHA-256) + `--reissue-server` Auto-SAN | [`verify-2026-12-28.log`](docs/evidence/verify/verify-2026-12-28.log) |
| **Firmware & Phần cứng ESP32-S3** | **`8 / 8` env `pio run` PASS** (`zone-beacon` RAM `18,0%`, Flash `21,0%` với **KY-026 & MQ-2** + `hw-test` 7/7); mốc đo phần cứng thật **`12 / 12` `H01–H12` + HA `3,63 s`** *(cảm biến KY-026/MQ-2 sẵn sàng bench test vật lý trước giờ bảo vệ)* | [`verify-2026-12-28.log`](docs/evidence/verify/verify-2026-12-28.log) · [`2026-12-25-tier2-zone-beacon.md`](docs/evidence/hardware/2026-12-25-tier2-zone-beacon.md) |
| **Chịu tải Sharded Fanout** | **`500 / 500` ACK (100%)** · `0` retry · publish `32,79 ms` · DB `p50=428,3 / p99=855,1 ms` | [`tier2-500client-bench.json`](docs/evidence/benchmark/tier2-500client-bench.json) |
| **Active-Standby HA Failover** | **`1,99 s`** (chuẩn) · **`2,39 s`** (mTLS) · **`3,63 s`** (ESP32-S3 thật) · **`9,998 s`** (Mac→Win) · **`0` mất tin** | [`smoke-2026-12-25.log`](docs/evidence/verify/smoke-2026-12-25.log) · [`2026-12-25-tier2-zone-beacon.md`](docs/evidence/hardware/2026-12-25-tier2-zone-beacon.md) |
| **Chống sửa Audit & Độ phủ CMP180** | `./run demo tamper-check` bắt sửa **1 byte (`seq=6`)** trên bản sao tạm (DB live bất biến `VALID`) · Phủ **`9 / 9` bài CMP180** | [`verify-2026-12-28.log`](docs/evidence/verify/verify-2026-12-28.log) · [`COURSE-MAP.md`](docs/report/COURSE-MAP.md) |

---

## 2. Giao diện & Bằng chứng thực tế

| Bản sao số 3D v2 — `CRITICAL` Tầng 5, `🔥 Cảm biến lửa KY-026` SOS & `Facility Report` (`NET_OUTAGE`) | Biên bản Hậu kiểm Sự cố & Roll-Call (HTML/PDF + Con dấu SHA-256 `VALID 35/35`) |
| :---: | :---: |
| ![Web 3D Digital Twin v2 LIVE với SOS KY-026 và Facility Report](docs/evidence/app-v2/web-3d-twin-v2.png) | ![Biên bản Hậu kiểm Sự cố kèm Con dấu SHA-256](docs/evidence/app-v2/post-incident-report.png) |
| **Bản sao số 3D — Ban đêm (`Night Sky Dome`) & `⚡ Eco GPU`** | **Tab Quản trị — Tìm kiếm 481 thiết bị & Kiểm tra Audit SHA-256 `VALID`** |
| ![3D Digital Twin Ban đêm Eco GPU](docs/evidence/playbook/mac-04-twin-night.png) | ![Admin Console Tìm kiếm và Audit SHA-256](docs/evidence/playbook/mac-14-tab7-admin-audit.png) |
| **Desktop Client — Multicast Fast Channel, SOS & HA Failover** | **Mô phỏng ESP32-S3 Zone Beacon — Cảnh báo `CRITICAL`, LED & Còi** |
| ![Windows JavaFX ClientApp sau HA Failover](docs/evidence/playbook/win-12-client-post-failover.png) | ![ESP32-S3 Zone Beacon CRITICAL](docs/evidence/playbook/esp32-04-critical.png) |

> 📖 **Xem thêm:** Kịch bản demo 5+ thiết bị mới nhất [`docs/guides/DEMO-DEFENSE-ECOSYSTEM.md`](docs/guides/DEMO-DEFENSE-ECOSYSTEM.md) · Hướng dẫn Flutter App [`docs/guides/FLUTTER-APP-GUIDE.md`](docs/guides/FLUTTER-APP-GUIDE.md) · Sổ tay 50 ảnh chụp 4 khung hình [`docs/guides/VISUAL-DEMO-PLAYBOOK.md`](docs/guides/VISUAL-DEMO-PLAYBOOK.md) · Trình mô phỏng ESP32-S3 [`docs/hardware/zone-beacon-simulator.html`](docs/hardware/zone-beacon-simulator.html).

---

## 3. Đối chiếu đề tài & Thang chấm 70%/30%

> **Yêu cầu đề tài:** *Xây dựng hệ thống server phát thông báo khẩn cấp đến nhiều client trong mạng cho tòa nhà văn phòng, hỗ trợ mức độ ưu tiên, xác nhận đã nhận, gửi lại khi thất bại, ghi nhật ký và phân quyền người được phép phát thông báo.*  
> **Cơ cấu chấm điểm:** **70%** Nền tảng Lập trình mạng máy tính (CMP180) · **30%** Mức độ hoàn thiện, chuyên nghiệp (giao diện, chức năng và tính ứng dụng thực tế).

### 1. Sáu yêu cầu cốt lõi của đề tài

| Yêu cầu | Hiện thực trong AEGIS-EBS | Tài liệu chi tiết |
|---|---|---|
| **Phát tới nhiều client trong mạng** | Sharded `FanoutEngine` (4 worker theo `deviceId`) phát qua TLS `:9443` theo Tòa nhà / Tầng / 40 phòng thật tới Flutter `.app`/`.exe`/`.apk`, JavaFX, Simulator 500+ agent, Web 3D và ESP32-S3 thật | [`ARCHITECTURE.md`](docs/design/ARCHITECTURE.md) |
| **Mức độ ưu tiên** | 4 mức `CRITICAL > EMERGENCY > WARNING > INFO`, lập lịch chống bỏ đói (`MAX_BURST = 8`); đo thật `CRITICAL` `176,5 ms` vượt 10.000 `INFO` (`10,9 s`) | [`PROTOCOL.md`](docs/design/PROTOCOL.md) |
| **Xác nhận đã nhận** | **ACK 2 tầng tách biệt:** `ACK_RECEIVED` (máy lưu bền vào SQLite/LittleFS) ≠ `ACK_USER` (người đọc bấm xác nhận) + bảng Điểm danh (`Safety Roll-Call`) + **Biên bản Hậu kiểm HTML/PDF & CSV** | [`TEST-PLAN.md`](docs/report/TEST-PLAN.md) |
| **Gửi lại khi thất bại** | Backoff idempotent `3s / 6s / 12s + jitter` (tối đa 3 lần → `FAILED`), `deliveryId` ổn định, khử trùng lặp, tombstone hủy/hết hạn, `SYNC` (`0,27 s`) & Active-Standby HA (`1,99 s`) | [`CHAOS-DESIGN.md`](docs/design/CHAOS-DESIGN.md) |
| **Ghi nhật ký truy vết** | `audit_events` append-only ghi chung transaction với lệnh, nối **chuỗi băm SHA-256** (`./run verify-audit` & `./run demo tamper-check` bắt sửa 1 byte), lưu luôn `Facility Report`, metrics p50/p95/p99 & Prometheus | [`SECURITY.md`](docs/design/SECURITY.md) |
| **Phân quyền người phát** | **Scoped RBAC** theo Tòa nhà / Tầng (5 vai trò) kiểm trên server ở mỗi lệnh (gồm cả `REPORT_LIST` và `/api/reports/post-incident`); khóa tài khoản cắt socket TLS trong `3,5 ms` | [`SECURITY.md`](docs/design/SECURITY.md) |

### 2. Ánh xạ 2 mức chấm điểm (70% Nền tảng · 30% Hoàn thiện)

| Trục đánh giá | Trọng số | Cách dự án đáp ứng |
|---|---:|---|
| **Nền tảng Lập trình mạng (CMP180)** | **70%** | Đủ **Bài 1 → Bài 9**: 9 cổng mạng phân tầng, `FrameCodec` `4B BE + JSON` (`40` loại thông điệp, interop Java↔Dart↔C++), Sharded Fanout & virtual threads, lọc NIC LAN, `SSLServerSocket`/`SSLSocket` + Active-Standby HA `:9448`, TLS `AlertArchive :9449` (JEP 290), UDP Discovery `:9999`, Scoped Ed25519 Multicast `:9998` (**67/67** sau fix dedup macOS 2 tuyến) và **TLS RMI `:9446`** (JEP 290). |
| **Hoàn thiện, chuyên nghiệp & Thực tế** | **30%** | **Hệ sinh thái 5 đầu cuối:** ứng dụng cài đặt chạy nền Flutter Native `AEGIS-EBS.app` (51,5 MB) / `.exe` / `.apk` (`Mute 30s`, Pre-Flight 6 đèn xanh, đổi mạng Nhà↔Hotspot `--reissue-server` giữ nguyên Root CA), **Web 3D Digital Twin Eco GPU** (`68` test, `0` error), **JavaFX** (`109` test), **ESP32-S3 + cảm biến lửa KY-026 & khí/khói MQ-2** (Local Pre-Alarm + HITL 1-click Escalate), **`Facility Report` 2 chiều giữ đúng 26 bảng**, **Biên bản Hậu kiểm HTML/CSV Con dấu SHA-256**, và **`730/730` test PASS**. |

---

## 4. Kiến trúc hệ thống (4 Mặt phẳng · 5 Đầu cuối · 9 Cổng mạng)

```mermaid
flowchart TB
  subgraph P1["1. Command Plane (Điều hành, Quản trị & Host Server)"]
    MAC_APP["AEGIS-EBS.app (51,5 MB · Tab Máy chủ Mac)<br/>Pre-Flight 6 Đèn xanh · Auto-SAN --reissue-server · QR IP"]
    OP_CLI["Flutter Command Console (.app/.exe/.apk) & JavaFX OperatorApp<br/>TLS/mTLS :9443 · 9 SOP · Facility Reports · Biên bản HTML/CSV"]
    WEB_UI["Web Command Center + 3D Twin (:5173 · 7 Tabs · Eco GPU)<br/>SOS (KY-026/MQ-2) + Facility Reports + Post-Incident HTML/CSV"]
    BRIDGE["Java WebBridgeServer (127.0.0.1:9445 · RAM-only Bearer 8h)<br/>Loopback TLS :9443 · /api/reports/post-incident · /api/admin/audit/verify"]
    WEB_UI -->|HTTP Loopback + Origin Check| BRIDGE
  end

  subgraph CORE["3. Core, Active-Standby HA & Hybrid Persistence (Java 24 · Internal Root CA)"]
    GW["TlsGateway :9443 (TLS 1.3 / mTLS)<br/>EBSP/2.0 (40 loại · ≤64 KiB · ADMIN_QUERY/REPORT_LIST ≤50 KiB)"]
    RTR["MessageRouter · AuthRateLimiter · ScopedRBAC (8h TTL)"]
    ENG["AlertService · PriorityScheduler · Sharded FanoutEngine (4 workers) · PostIncidentReportBuilder"]
    HA["Active-Standby HA TLS :9448<br/>VACUUM INTO + haEpoch (1→2→3) + PG Advisory Lock"]
    DB[("Hybrid đúng 26 bảng (001..004)<br/>Edge: SQLite WAL  |  Enterprise: PostgreSQL 18.3 HikariCP<br/>Outbox + SHA-256 Audit Hash-Chain (gồm Facility Reports)")]
    OBS["WS/WSS :9444 · TLS RMI :9446 (JEP 290) · HTTP CAP XML-DSig/Metrics :9447 · TLS Archive :9449"]
    GW --> RTR --> ENG --> DB
    ENG --> OBS
    HA <--> DB
  end

  subgraph P2["2. Delivery Plane (Đầu cuối nhận cảnh báo)"]
    FLUTTER["Flutter Workstation & Mobile Client (.app / .exe / .apk)<br/>dart:io SecureSocket · Chạy nền Tray · 4 tầng + Mute 30s · Hàng đợi Offline"]
    CL_FX["Desktop JavaFX ClientApp (109 tests)"]
    ESP["ESP32-S3 Zone Beacon (Phần cứng thật)<br/>Pin aegis-ca.crt · LittleFS · KY-026 (lửa) & MQ-2 (khí/khói) · Local Pre-Alarm"]
    SIM["Java Fleet Simulator (500/500 ACK · 0 retry · Chaos Seed)"]
  end

  subgraph P4["4. Discovery & Advisory Plane (UDP — Không tin cậy)"]
    UDP["UDP Discovery :9999 (discoverTrusted + SERVER_HELLO nonce)<br/>Scoped Multicast 239.10.10.10:9998 (Ed25519 floor/zone)"]
  end

  MAC_APP --> GW
  OP_CLI <-->|TLS/mTLS :9443| GW
  BRIDGE <-->|Loopback TLS :9443| GW
  GW <-->|TLS/mTLS :9443 + ACK 2 tầng| FLUTTER & CL_FX & ESP & SIM
  ENG -.->|Ký Ed25519 + scope| UDP
  UDP -.->|Lọc phạm vi → SYNC qua TLS| FLUTTER & CL_FX & ESP
  OBS -->|WS/WSS status/1| WEB_UI
```

### Bản đồ 9 dịch vụ mạng & Cổng

| Cổng | Giao thức | Bind mặc định | Vai trò & Lớp bảo vệ |
|---:|---|---|---|
| **`9443`** | TCP / **TLS 1.3** (tùy chọn **mTLS**) | `0.0.0.0` | **Cổng EBSP/2.0 (40 loại) uy quyền duy nhất** (Flutter `.app`/`.exe`/`.apk`, JavaFX, ESP32-S3, Simulator) · `AuthRateLimiter` · khung `<= 64 KiB` |
| **`9444`** | TCP / **WS** hoặc **`wss://`** (`--ws-tls`) | `127.0.0.1` (`--lan-status`) | Luồng `status/1` thời gian thực cho 3D Digital Twin (gồm `SOS` + `facilityReports[]`) · kiểm `Origin` chặt (`403` nguồn lạ) |
| **`9445`** | HTTP Loopback | `127.0.0.1` | Cầu nối Java `WebBridgeServer`: `/api/health`, RAM-only Bearer (TTL 8h), `GET /api/reports/post-incident?alertId=...&format=html\|csv`, `POST /api/admin/logout`, `GET /api/admin/audit/verify` · loopback TLS tới `:9443` |
| **`9446`** | **TLS RMI** (`rmi+tls://`) | `127.0.0.1` | `EbsStatsService` chỉ đọc (Bài 9) · JEP 290 `ObjectInputFilter` cả 3 phía + `--rmi-token` + mTLS |
| **`9447`** | HTTP | `127.0.0.1` (`--lan-status`) | `/healthz` (`status`/`role`/`db`/`haEpoch`), `/metrics` (Prometheus), `/cap/{id}.xml` (**CAP 1.2 XML-DSig**), **`/updates/<file>`** (LAN Auto-Update đọc-chỉ chống path-traversal) |
| **`9448`** | TCP / **TLS** (tùy chọn **mTLS**) | `0.0.0.0` (khi HA) | Kênh nhân bản **Active-Standby HA** (`VACUUM INTO` snapshot + SHA-256 + `haEpoch` + heartbeat không chặn) |
| **`9449`** | TCP / **TLS** (tùy chọn **mTLS**) | `127.0.0.1` | `AlertArchive` tuần tự hóa đối tượng (Bài 6) · `Semaphore(16)` + JEP 290 `ObjectInputFilter` |
| **`9999`** | UDP Broadcast | `0.0.0.0` | `DISCOVER_EBS` (Bài 7) — chỉ là gợi ý địa chỉ; `nonce` + `serverId` bắt buộc xác thực qua `SERVER_HELLO` trên TLS |
| **`9998`** | UDP Multicast (`239.10.10.10`) | LAN NIC (TTL=1) | `ALERT_HINT` ký **Ed25519** kèm phạm vi `floorNumber`/`zoneCode` (Bài 8) — lọc bỏ ngoài phạm vi trước khi `SYNC` |
| **`5173`** | HTTP (Dev UI) | `localhost` | Vite + Three.js **3D Digital Twin Dashboard** (7 tab song ngữ VI/EN) |

### Cấu trúc các module chính (`748 / 748` PASS)

| Module | Công nghệ & Vai trò | Kiểm thử |
|---|---|---:|
| [`aegis-protocol`](aegis-protocol) | EBSP/2.0 (**40** loại thông điệp, thêm `REPORT_LIST`, `REPORT_STATUS_UPDATE`, `REPORT_UPDATE`): `FrameCodec` (`4B BE + JSON`), DTO, enum `Role`/`Priority`, validation bất biến | **58** |
| [`aegis-core`](aegis-core) | `AckLedger`, `RetryPolicy`, `DedupIndex`, `ScopedRbac`, `TargetResolver`, `PriorityScheduler` | **76** |
| [`aegis-persistence`](aegis-persistence) | Dual `DbDialect` (SQLite WAL + PostgreSQL 18.3 HikariCP, **đúng 26 bảng** `001..004`), `AuditRepo` SHA-256 Hash-Chain, atomic `recordAttemptAndMarkSent`, `RecoveryScanner` *(gồm 5/5 native PG IT)* | **81** |
| [`aegis-network-lab`](aegis-network-lab) | `TrustedDiscovery`, `Ed25519` Scoped Multicast, `AlertArchive` TLS (JEP 290), `FanoutBenchmark` (đã khử trùng lặp `(subscriber, seq)` trên macOS 2 tuyến) | **67** |
| [`aegis-server`](aegis-server) | `TlsGateway`, `MessageRouter` (`ADMIN_QUERY`/`REPORT_LIST <= 50 KiB`), `FanoutEngine` 4 shard, `SensorAutoEscalator` (3 chế độ `MANUAL`/`COUNTDOWN`/`INSTANT`), `HaReplicationServer`/`HaStandbyAgent` (`haEpoch` + `pg_try_advisory_lock`), `PostIncidentReportBuilder`, `WebBridgeServer`, `StatusFeedServer`, `HttpApiServer` (`/updates/` LAN OTA), `CapXmlSigner`, TLS RMI, TLS `AlertArchive`, `AuditVerifyMain`, Argon2id `19 MiB` *(gồm `SensorAutoEscalatorTest` 5/5, `AppUpdateHttpTest` 3/3, `PostIncidentReportTest` 4/4, `FacilityReportProtocolTest` 4/4, PG 2/2, HA 5/5)* | **215** |
| [`aegis-client`](aegis-client) | Desktop JavaFX `OperatorApp` & `ClientApp`, `OperatorCli`, `TlsSupport` (`HTTPS` SAN + mTLS) | **109** |
| [`aegis-simulator`](aegis-simulator) | Headless simulator `1–1.000` agent + 6 kịch bản fault injection tái lập bằng seed (`500/500 ACK`) | **20** |
| [`aegis-dashboard`](aegis-dashboard) | Web Vite 8.3.8 + Three.js **3D Digital Twin** (Eco GPU, Night Sky Dome, 7 tab, huy hiệu & thanh đếm ngược cảm biến KY-026/MQ-2 3 chế độ, bảng `Facility Reports`, nút xuất Biên bản HTML/CSV, 100% VI/EN, `0` console error) | **69** |
| [`aegis-app`](aegis-app) | **Ứng dụng Flutter Native đa nền tảng** (macOS `AEGIS-EBS.app` **51,8 MB** / Windows `.zip` / Android `.apk` / iOS) nối thẳng **EBSP/2.0 TLS `:9443` + UDP `:9999/:9998`**: chạy nền Tray + Launch at Login, 4 tầng cảnh báo (`Mute 30s`), **Hybrid Auto-Update** (`LAN :9447` → GitHub + SHA-256), Đổi IP + Test 4 bước, `SOS`/`Facility Report` hàng đợi offline, `Command Console` (thanh đếm ngược cảm biến 3 chế độ + Biên bản HTML/CSV LAN), Tab **Máy chủ Mac** (**Pre-Flight 6 đèn xanh** + `--reissue-server` + Audit Tamper Sandbox) *(27 unit/widget + 1 LIVE Dart↔Java TLS 1.3 interop, `flutter analyze` 0 issues)* | **28** |
| [`scripts/`](scripts) | `demo_audit_tamper.py` (`./run demo tamper-check`), `gen-server-cert.sh` (`--reissue-server` giữ Root CA), `build-windows-app.ps1`, bộ test tích hợp Python (`test-task2.py` 14 + `test-admin-bridge.py` 11) | **25** |
| [`firmware/`](firmware) | `zone-beacon` (ESP32-S3: RAM `18,0%` `58.988 B`, Flash `21,0%` `1.374.663 B`, tích hợp **KY-026** `GPIO 14/2` & **MQ-2** `GPIO 1` Local Pre-Alarm + HITL SOS) + `hw-test` (7 env) | **8/8 PIO + 12/12 HW** |

---

## 5. Tính năng cốt lõi & Nâng cao thực tế

1. **Bốn mức ưu tiên & 9 mẫu SOP tòa nhà (VI + EN):** Từ vận hành hằng ngày (`INFO` bảo trì, `WARNING` cúp điện/mất mạng/rò nước) tới khẩn cấp (`EMERGENCY` rò khí/an ninh/y tế, `CRITICAL` cháy sơ tán) và **Báo an toàn (`ALL-CLEAR`, ADR-0002)** chuyển xanh lá đồng loạt, xuất CAP 1.2 XML-DSig.
2. **Phần mềm cài đặt thực thụ chạy nền đa OS (`ADR-0004`):** `AEGIS-EBS.app` (macOS), `AEGIS-EBS-Windows-x64.zip`, `AEGIS-EBS-Android.apk` ẩn xuống khay hệ thống, bung toàn màn hình đỏ `CRITICAL` kèm **Mute 30s** giữ khóa `ACK_USER`; **Pre-Flight 6 đèn xanh** & đổi mạng Nhà↔Hotspot (`--reissue-server`) không làm mất Internal Root CA.
3. **Báo cáo 2 chiều `Facility Report` giữ đúng 26 bảng (`ADR-0005`):** Tách phòng gửi (lấy cứng từ phiên TLS) khỏi phòng/thiết bị bị ảnh hưởng (báo hộ phòng mất mạng), có hàng đợi SQLite offline, cập nhật `OPEN → IN_PROGRESS → RESOLVED` đẩy **`REPORT_UPDATE`** trực tiếp về máy nhân viên & Web 3D, niêm phong trong SHA-256 Audit Chain.
4. **Cảm biến lửa `KY-026` & khí/khói `MQ-2` trên ESP32-S3 (`ADR-0006`):** An toàn khi rút dây (`INPUT_PULLUP`, tự hiệu chuẩn nền 15 giây `>= 80 mV`), bật **Local Pre-Alarm** tức thì tại phòng (tắt còi cục bộ bằng ACK) + gửi `SENSOR_FIRE`/`SENSOR_GAS` SOS để Operator xác minh bấm **1-chạm `Escalate`** — không bao giờ tự broadcast gây báo giả.
5. **Biên bản Hậu kiểm Sự cố (HTML/PDF + UTF-8 BOM CSV + Con dấu SHA-256):** Xuất từ Web 3D (`GET /api/reports/post-incident`) hoặc trực tiếp từ Flutter `Command Console` trên bất kỳ laptop nào trong LAN.
6. **Active-Standby HA (`:9448`) & Hybrid PostgreSQL 18.3:** Failover `1,99 s` chuẩn / `2,39 s` mTLS / `3,63 s` ESP32-S3 thật / `9,998 s` Mac→Win với `haEpoch` đơn điệu & `pg_try_advisory_lock`.

---

## 6. Khởi chạy nhanh (Quickstart)

### Cách 1 — Mở ngay `AEGIS-EBS.app` trên macOS (Zero-CLI · Khuyến nghị)

```bash
./run app            # Mở AEGIS-EBS.app (thêm --build nếu muốn rebuild Release)
```
Trong `AEGIS-EBS.app`, chọn tab **Máy chủ Mac** → bấm **Khởi động Server (SQLite WAL)** (tự cập nhật SAN bằng `--reissue-server` nếu vừa đổi mạng Wi-Fi/Hotspot mà vẫn giữ nguyên Root CA) → bấm **Kiểm tra sẵn sàng (Pre-Flight 6 đèn xanh)** → **Mở Web 3D Digital Twin (:5173)**.

### Cách 2 — Chạy nhanh 1 lệnh trên terminal (macOS / Linux / Windows)

```bash
# macOS / Linux / Git Bash:
./run

# Windows PowerShell:
.\run.cmd
```
Mở **`http://localhost:5173`**, đăng nhập tab **Vận hành** (`admin` / `admin-demo-secret`), thử phát SOP, xem Roll-Call, bấm **Xuất Biên bản Hậu kiểm (HTML/PDF)** & **CSV**, hoặc kiểm tra **Demo sửa 1 byte Audit an toàn**:
```bash
./run demo tamper-check
```

### Cách 3 — Demo bảo vệ Hệ sinh thái 5+ Thiết bị (1 MacBook + 2–3 Windows + 1–2 Mobile + ESP32-S3)

> 📖 Xem sổ tay chi tiết từng phút tại [`docs/guides/DEMO-DEFENSE-ECOSYSTEM.md`](docs/guides/DEMO-DEFENSE-ECOSYSTEM.md).
- Tải sẵn **`AEGIS-EBS-Windows-x64.zip`** và **`AEGIS-EBS-Android.apk`** từ GitHub Actions [**Release Apps**](.github/workflows/release-apps.yml) *(hoặc build cục bộ trên Windows bằng `powershell -ExecutionPolicy Bypass -File scripts\build-windows-app.ps1`)*.
- Cả Windows, Mobile & ESP32-S3 đều nối vào cùng Hotspot 2,4 GHz của MacBook; khi MacBook đổi mạng, `--reissue-server` giữ nguyên Internal Root CA `certs/aegis-ca.crt` nên không cần cài lại app hay nạp lại ESP32-S3.

### Bảng lệnh nhanh `./run` (`run.cmd` trên Windows)

| Lệnh | Tác dụng |
|---|---|
| `./run app [--build]` | Mở ứng dụng đóng gói Flutter **`AEGIS-EBS.app`** (macOS; tự build Release nếu chưa có hoặc truyền `--build`) |
| `./run publish-update [flags...]` | Đóng gói `AEGIS-EBS-macOS.zip` / gom `.zip` Windows & `.apk` Android, tính SHA-256 và xuất `updates/latest.json` cho LAN Auto-Update (`:9447/updates/`) |
| `./run` | Khởi động Edge Server (SQLite WAL) + WebBridge + Web 3D Dashboard (`:5173`) |
| `./run demo tamper-check` | Chạy **Sandbox sửa 1 byte `audit_events`** trên bản sao tạm → chứng minh `AuditVerifyMain` báo `BROKEN` (exit 1) trong khi giữ `aegis.db` live bất biến & `VALID` |
| `./run --ws-tls --require-mtls` | Chạy chế độ tăng cường bảo mật toàn phần (`wss://` + bắt buộc mTLS chứng chỉ client) |
| `./run operator-ui auto` / `./run client <ID> auto` | Mở ứng dụng Desktop JavaFX **Operator & Admin Console** / **Workstation Client** |
| `./run operator publish\|status\|cancel` | Công cụ dòng lệnh Operator 100% Java qua TLS `:9443` |
| `./run ha-primary` / `./run ha-standby <ip>:9448` | Khởi động cụm **Active-Standby HA 2 nút** (sao lưu TLS `:9448`, tự thăng cấp khi `kill -9`) |
| `./run postgres` | Chạy chế độ **Enterprise Hybrid** dùng PostgreSQL 18.3 + HikariCP (`AEGIS_PG_URL`) |
| `./run verify-audit [--db ...] [--json]` | Kiểm định toàn vẹn chuỗi băm **SHA-256 Audit Hash-Chain** |
| `./run rmi` / `./run archive` | Truy vấn thống kê **TLS RMI `:9446`** (Bài 9) & kiểm tra **TLS `AlertArchive` `:9449`** (Bài 6) |
| `./run --help` | In đầy đủ danh sách lệnh và biến môi trường hỗ trợ |

### Tài khoản demo mặc định *(Lab Only — Server tự nạp bằng Argon2id `19 MiB`)*

| Tài khoản | Mật khẩu | Vai trò (`Role`) | Phạm vi quyền |
|---|---|---|---|
| `admin` | `admin-demo-secret` | `SYSTEM_ADMIN` | Toàn hệ thống, quản trị user/grant/device, kiểm định Audit |
| `secops` | `secops-demo-secret` | `SECURITY_OPERATOR` | Phát/cập nhật/hủy cảnh báo toàn tòa nhà `AEGIS-BLD-A` |
| `floor7` | `floor7-demo-secret` | `FLOOR_MANAGER` | Chỉ được phát cảnh báo & xử lý báo cáo trong **Tầng 7** (Tầng 5 → `FORBIDDEN`) |
| `employee` | `employee-demo-secret` | `EMPLOYEE` | Chỉ nhận cảnh báo & xác nhận `ACK_USER` |
| `DEV-A-F{01..10}-{A..D}-{01..12}` | `device-demo-secret` | `DEVICE` | 480 thiết bị mẫu (`--unique-device-secrets` để cấp khóa riêng từng thiết bị) |

---

## 7. Bảo mật chiều sâu (Tier-2)

- **PKI 2 tầng (Internal Root CA) & `--reissue-server`:** `certs/aegis-ca.crt`/`.p12` ký chứng chỉ riêng cho Primary, Standby (`EKU=serverAuth,clientAuth`) và client (`EKU=clientAuth`). `scripts/gen-server-cert.sh --reissue-server` cập nhật IP SAN khi đổi mạng mà **giữ nguyên Root CA**; bắt buộc xác minh `HTTPS` SAN và `SERVER_HELLO` `nonce`/`serverId` trên Java, Flutter & ESP32-S3; hỗ trợ `--require-mtls` và `--ws-tls` (`wss://`).
- **Mật khẩu & Phiên làm việc:** **OWASP Argon2id `19 MiB`** (`19.456 KiB`), `--unique-device-secrets` (`chmod 0600`), Operator Bearer lưu RAM thuần (**TTL tuyệt đối 8 giờ**), nút đăng xuất Admin thu hồi phiên tức thì, khóa tài khoản đóng socket TLS trong **`3,5 ms`**.
- **Toàn vẹn kiểm toán & Chuẩn mở:** **SHA-256 Audit Hash-Chain** (`004`, kiểm chứng sống bằng `./run demo tamper-check`), **Biên bản Hậu kiểm** có Con dấu SHA-256 & bảo vệ RBAC `401/403`, tệp **OASIS CAP 1.2 XML** ký **W3C Enveloped XML-DSig (`RSA-SHA256`)** hợp lệ XSD `CAP-v1.2.xsd`.
- **Phòng thủ tầng mạng & Deserialization:** `AuthRateLimiter` trên `:9443` & `:9448`; trần khung `64 KiB` (`ADMIN_QUERY`/`REPORT_LIST <= 50 KiB`); hàng đợi ghi 256 + loại client chậm; chữ ký **Ed25519** cho Scoped Multicast; **JEP 290 `ObjectInputFilter`** bảo vệ cả **TLS RMI (`:9446`)** và **TLS `AlertArchive` (`:9449`)**.

---

## 8. Kiểm thử & Bằng chứng thực đo

> Mọi con số dưới đây trích trực tiếp từ log thực thi thật trong [`docs/evidence/`](docs/evidence/).

| Hạng mục kiểm chứng | Kết quả thực đo | Tệp bằng chứng |
|---|---|---|
| **Toàn bộ Test Suite tự động (28/12/2026)** | **`730 / 730` PASS** (`618` Java + `68` Dashboard + `25` Python + `19` Flutter incl. Live Dart↔Java TLS 1.3; `0` fail/err/skip) | [`verify-2026-12-28.log`](docs/evidence/verify/verify-2026-12-28.log) |
| **Audit Tamper Sandbox (`./run demo tamper-check`)** | 1-byte flip `seq=6` (`'SUSPECT'→'SUSPECt'`) bị bắt `exit 1 BROKEN`; `aegis.db` live bất biến SHA-256 & `VALID 10/10` | [`verify-2026-12-28.log`](docs/evidence/verify/verify-2026-12-28.log) |
| **Firmware ESP32-S3 + KY-026 / MQ-2 & Phần cứng thật** | **`8/8` env `pio run` PASS** (`zone-beacon` RAM `18,0%`, Flash `21,0%` + `hw-test` `7/7`); mốc đo phần cứng thật **`12/12` `H01–H12` + HA `3,63 s`** (`H10` LittleFS 15 tin `3,26 s` offline) | [`verify-2026-12-28.log`](docs/evidence/verify/verify-2026-12-28.log) · [`2026-12-25-tier2-zone-beacon.md`](docs/evidence/hardware/2026-12-25-tier2-zone-beacon.md) |
| **Chịu tải 500 Client TLS (Sharded Fanout)** | `500/500` ACK (`100%`), `0` retry, publish `32,79 ms`, DB `p50=428,30 / p95=828,97 / p99=855,13 ms`, audit `1.003/1.003 VALID` | [`tier2-500client-bench.json`](docs/evidence/benchmark/tier2-500client-bench.json) |
| **Active-Standby HA Failover (`kill -9`)** | **`1,99 s`** (chuẩn) · **`2,39 s`** (mTLS) · **`3,63 s`** (ESP32-S3 thật, `14/14 VALID`) · **`9,998 s`** (Mac→Win, `402/402 VALID`), `0` mất tin | [`smoke-2026-12-25.log`](docs/evidence/verify/smoke-2026-12-25.log) · [`2026-12-25-tier2-zone-beacon.md`](docs/evidence/hardware/2026-12-25-tier2-zone-beacon.md) |
| **Ưu tiên `CRITICAL` & Khôi phục `SYNC`** | E1: `CRITICAL` **`176,5 ms`** vượt 10.000 `INFO` (`10,9 s`); E5: Reconnect `SYNC` **`0,27 s`**; Thu hồi quyền cắt TLS **`3,5 ms`** | [`cdc4c40107b1.json`](docs/evidence/core/cdc4c40107b1.json) |
| **Multicast + TLS SYNC (Đánh đổi trung thực)** | 16 sub × 100 msg × 512 B trên `239.10.10.10`: **Scoped 10%** (`500` frame / `163.901 B`) **giảm `−84,8%` frame / `−85,5%` byte** so với Full 100% pull (`3.300` / `1.134.238 B`), và `+150,0%` / `+59,5%` so với `TCP_SCOPED_FANOUT` (`200` / `102.762 B`); đã sửa dedup macOS 2 tuyến (`67/67`) | [`fanout-tier2-scoped10.json`](docs/evidence/benchmark/fanout-tier2-scoped10.json) · [`fanout-tier2-full100.json`](docs/evidence/benchmark/fanout-tier2-full100.json) |

---

## 9. Cấu trúc thư mục

```text
aegis-ebs/
├── pom.xml                        # Maven multi-module reactor (7 module Java)
├── run  /  run.cmd                # Bộ khởi chạy thống nhất (./run app, ./run demo tamper-check, ...)
├── docker-compose.yml             # PostgreSQL 18 tùy chọn cho chế độ Enterprise Hybrid
├── aegis-protocol/                # Giao thức EBSP/2.0 (40 loại): framing, DTO, validation
├── aegis-core/                    # Lõi nghiệp vụ: ACK, Retry, Dedup, RBAC, PriorityScheduler
├── aegis-persistence/             # Hybrid SQLite WAL + PostgreSQL 18.3 (đúng 26 bảng, Audit Hash-Chain)
├── aegis-server/                  # TLS Gateway, Sharded Fanout, HA, PostIncidentReportBuilder, WebBridge, CAP, RMI
├── aegis-client/                  # Desktop JavaFX OperatorApp & ClientApp + OperatorCli
├── aegis-simulator/               # Fleet simulator 1–1.000 agent + Chaos fault injection
├── aegis-network-lab/             # UDP Discovery, Scoped Ed25519 Multicast, TLS AlertArchive, Benchmark
├── aegis-dashboard/               # Web Vite + Three.js 3D Digital Twin (Eco GPU, 7 Tabs, VI/EN)
├── aegis-app/                     # Ứng dụng Flutter Native Desktop (macOS/Windows) & Mobile (Android/iOS)
├── firmware/                      # zone-beacon (ESP32-S3 + KY-026/MQ-2) + hw-test (7 env)
├── scripts/                       # demo_audit_tamper.py, gen-server-cert.sh, build-windows-app.ps1, tests
├── docs/                          # Thiết kế, ADR 0001–0006, Báo cáo, Slide, Phần cứng, Bằng chứng
└── .github/workflows/             # ci.yml (Java/PG/Web/Py) + release-apps.yml (macOS/Win/Android + GitHub Release)
```

---

## 10. Bản đồ tài liệu

| Nhóm | Tài liệu tiêu biểu | Nội dung chính |
|---|---|---|
| **Bắt đầu & Demo** | [`DEMO-DEFENSE-ECOSYSTEM.md`](docs/guides/DEMO-DEFENSE-ECOSYSTEM.md) · [`FLUTTER-APP-GUIDE.md`](docs/guides/FLUTTER-APP-GUIDE.md) · [`VISUAL-DEMO-PLAYBOOK.md`](docs/guides/VISUAL-DEMO-PLAYBOOK.md) · [`MASTER-GUIDE-AND-DEMO.md`](docs/guides/MASTER-GUIDE-AND-DEMO.md) · [`BUILD.md`](docs/guides/BUILD.md) | Kịch bản demo 5+ thiết bị (4 cảnh 7 phút + Q&A HA), hướng dẫn `AEGIS-EBS.app` & đổi IP đa mạng, sổ tay 50 ảnh chụp, cẩm nang A–Z |
| **Báo cáo & Bảo vệ** | [`PRESENTATION-BRIEF.md`](docs/report/PRESENTATION-BRIEF.md) · [`BAO-CAO.md`](docs/report/BAO-CAO.md) · [`SLIDES.md`](docs/report/SLIDES.md) · [`COURSE-MAP.md`](docs/report/COURSE-MAP.md) · [`DEFENSE-QA.md`](docs/report/DEFENSE-QA.md) | Hồ sơ trả lời 4 trụ cột giảng viên, Báo cáo mẫu HUTECH (`BAO-CAO.docx`), Slide (`SLIDES.pptx`), 37 câu Q&A bảo vệ |
| **Kiến trúc & ADRs** | [`ARCHITECTURE.md`](docs/design/ARCHITECTURE.md) · [`PROTOCOL.md`](docs/design/PROTOCOL.md) · [`ERD.md`](docs/design/ERD.md) · [`SECURITY.md`](docs/design/SECURITY.md) · [`GLOSSARY.md`](GLOSSARY.md) · **ADRs [`0001`](docs/adr/0001-unified-tls-command-plane.md) · [`0002`](docs/adr/0002-all-clear-compound-pattern.md) · [`0003`](docs/adr/0003-tier2-ha-hybrid-trust-audit.md) · [`0004`](docs/adr/0004-flutter-native-client-over-ebsp-tls.md) · [`0005`](docs/adr/0005-facility-report-over-ebsp-and-audit-chain.md) · [`0006`](docs/adr/0006-sensor-local-prealarm-and-hitl-escalation.md)** | Kiến trúc 4 mặt phẳng, EBSP/2.0 (40 loại), ERD 26 bảng, Threat Model, Từ điển nghiệp vụ, bộ 6 ADR xuyên suốt |
| **Phần cứng ESP32-S3** | [`ZONE-BEACON.md`](docs/hardware/ZONE-BEACON.md) · [`docs/hardware/parts/`](docs/hardware/parts/INDEX.md) · [`2026-12-25-tier2-zone-beacon.md`](docs/evidence/hardware/2026-12-25-tier2-zone-beacon.md) | Linh kiện (gồm KY-026 & MQ-2), sơ đồ nối dây, hướng dẫn lắp breadboard, bằng chứng đo `12/12` + HA `3,63 s` |
| **Kiểm thử & Quy trình** | [`TEST-PLAN.md`](docs/report/TEST-PLAN.md) · [`verify-2026-12-28.log`](docs/evidence/verify/verify-2026-12-28.log) · [`docs/evidence/`](docs/evidence/) · [`docs/reviews/`](docs/reviews/) · [`Agents.md`](Agents.md) | 30 acceptance test + 16 chaos scenario, bằng chứng kiểm định `730/730 PASS`, báo cáo peer-review & quy trình đa agent |

---

## 11. Học thuật & Giấy phép

- **Học phần:** CMP180 — Lập trình mạng máy tính · Đại học Công nghệ TP.HCM (**HUTECH**) · Năm học **2025–2026**
- **Giảng viên hướng dẫn:** ThS. Nguyễn Văn Cẩn
- **Nhóm thực hiện:** Nguyễn Ngọc Tình · Bùi Thanh Long Ẩn · Nguyễn Hoàng Tùng · Võ Thành Đông
- **Tài liệu tham khảo:** Giáo trình CMP180 (Bài 1–9), OASIS CAP v1.2, W3C XML-DSig, RFC 8032 (Ed25519), RFC 6455 (WebSocket), RFC 8085 (UDP), OWASP Password Storage Cheat Sheet, SQLite WAL, Three.js, Flutter (`dart:io`).
- **Giấy phép:** Mã nguồn và tài liệu do nhóm biên soạn phát hành theo giấy phép **[MIT](LICENSE)**. *Ngoại lệ:* thư mục [`docs/course/`](docs/course/README.md) thuộc bản quyền nhà trường/tác giả giáo trình và hình ảnh linh kiện trong `docs/hardware/parts/hinh-anh/` thuộc bên cung cấp.
