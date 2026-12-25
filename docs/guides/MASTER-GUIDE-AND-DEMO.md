# AEGIS-EBS — Cẩm nang Sử dụng Toàn diện & Kịch bản Demo Bảo vệ Chuẩn chỉnh (A–Z)

> **Học phần:** CMP180 — Lập trình mạng máy tính (HUTECH) · **GVHD:** ThS. Nguyễn Văn Cẩn · **Nhóm:** AEGIS-EBS (SE 2023–2027, năm học 2025–2026)  
> **Phiên bản đồng bộ mã nguồn:** Tier-2 2A+Hybrid (`main@07f4eb6`) · **Kiểm định gần nhất:** **695/695 test tự động PASS** (`609 Java / 85 XML + 61 Dashboard + 25 Python`; baseline `verify-2026-12-25.log` là `663/663`, PR #23 & PR #24 bổ sung `+32` test hồi quy; `ESP32-S3 pio run` 0 lỗi + **12/12 bài thử phần cứng thật `H01–H12` & HA failover `3,63 s` PASS**, failover xuyên máy Mac→Win `9,998 s`, `0` console error / `0` Three.js warning, `docs/evidence/hardware/2026-12-25-tier2-zone-beacon.md`, peer-review `PASS` 0 lỗi mở)
>
> ⚠️ **SIMULATION / TRAINING ONLY.** AEGIS-EBS là nguyên mẫu học thuật phục vụ môn học và diễn tập (`Drill`), **không** thay thế hệ thống báo cháy, phát thanh sơ tán hay thiết bị cảnh báo an toàn sinh mạng đã được chứng nhận. Tuyệt đối không phát cảnh báo giả tới người không tham gia buổi demo.

---

<a id="muc-luc"></a>
## Mục lục nhanh

- [Tóm tắt 1 phút — Kiến trúc 4 mặt phẳng & Bảng 9+1 cổng](#tom-tat-1-phut)
- [**PHẦN I — HƯỚNG DẪN CÀI ĐẶT & SỬ DỤNG TOÀN DIỆN (A–Z)**](#phan-1)
  - [I.1. Yêu cầu môi trường & Cài đặt lần đầu (macOS · Windows · ESP32-S3)](#i-1-moi-truong)
  - [I.2. Bảng lệnh khởi chạy chuẩn (`./run` · `.\run.cmd` · `run.cmd`)](#i-2-lenh-khoi-chay)
  - [I.3. Tài khoản demo, Phân quyền RBAC (5 `Role`), 9 mẫu SOP & 40 phòng thật](#i-3-tai-khoan-sop-40-phong)
  - [I.4. Hướng dẫn sử dụng chi tiết 4 Giao diện + CLI / API](#i-4-giao-dien-api)
    - [I.4.1. Web 3D Digital Twin & Command Center (`http://localhost:5173`)](#i-4-1-web-3d)
    - [I.4.2. Desktop JavaFX `OperatorApp` (Trung tâm Chỉ huy)](#i-4-2-operator-app)
    - [I.4.3. Desktop JavaFX `ClientApp` (Workstation Client)](#i-4-3-client-app)
    - [I.4.4. Phần cứng ESP32-S3 Zone Beacon (`DEV-A-F05-A-02`)](#i-4-4-esp32)
    - [I.4.5. Chuẩn mở CAP 1.2 XML-DSig, Prometheus, Java Bridge `:9445`, TLS RMI `:9446`, TLS Archive `:9449` & CLI](#i-4-5-chuan-mo-cli)
    - [I.4.6. Hướng dẫn vận hành Tier-2: Internal Root CA/mTLS, Active-Standby HA (`kill -9`), `verify-audit`, `--ws-tls`, PostgreSQL & Eco GPU 3D](#i-4-6-tier2-ops)
  - [I.5. Bảng xử lý sự cố thực chiến (Troubleshooting)](#i-5-troubleshooting)
- [**PHẦN II — KỊCH BẢN THUYẾT TRÌNH & DEMO BẢO VỆ 12,0 PHÚT (2 MÁY + ESP32-S3)**](#phan-2)
  - [II.1. Bám sát 4 câu hỏi bắt buộc của giảng viên & Thang điểm 70% / 30%](#ii-1-rubric-4-cau-hoi)
  - [II.2. Checklist chuẩn bị trước giờ G (`T-24h` · `T-30p` · `T-5p`)](#ii-2-checklist-gio-g)
  - [II.3. Phân vai 4 thành viên (`TV1–TV4`) & Timeline từng phút `00:00 → 12:00`](#ii-3-phan-vai-timeline)
    - [Giai đoạn 1 (`00:00–05:30`): 10 Slide trọng tâm & 6 Slide Phụ lục Q&A](#ii-3-1-slides)
    - [Giai đoạn 2 (`05:30–11:30`): Demo sống 3 Khối (6,0 phút)](#ii-3-2-demo-song)
    - [Giai đoạn 3 (`11:30–12:00`): Slide 17 Kết luận & Đóng sạch phiên](#ii-3-3-ket-luan)
  - [II.4. 3 Phương án Dự phòng 15 giây (Fallback Drills)](#ii-4-du-phong-15s)
  - [II.5. Cẩm nang Phản biện Nhanh (Top 12 câu hỏi khó) & Bảng số liệu thật cần nhớ](#ii-5-phan-bien-so-lieu)
- [**PHỤ LỤC — TỪ ĐIỂN 34 THUẬT NGỮ, 37 `MessageType`, 26 BẢNG SQLITE/POSTGRESQL & 4 CƠ CHẾ LÕI**](#phu-luc)
  - [Phụ lục A. 34 thuật ngữ nghiệp vụ chuẩn (`GLOSSARY.md`)](#phu-luc-a-glossary)
  - [Phụ lục B. 37 `MessageType` EBSP/2.0 & 26 bảng (SQLite/PostgreSQL) + 2 trigger + SHA-256 Chain](#phu-luc-b-protocol-db)
  - [Phụ lục C. Tóm tắt kỹ thuật 4 cơ chế cốt lõi](#phu-luc-c-co-che-loi)

---

<a id="tom-tat-1-phut"></a>
## Tóm tắt 1 phút — Kiến trúc 4 mặt phẳng & Bảng 9+1 cổng

**AEGIS-EBS** là hệ thống phát thông báo khẩn cấp và điều hành an toàn cho tòa nhà văn phòng (`Building` **AEGIS Tower A**, 10 `Floor` × 4 `Zone` = **40 phòng thật**), xây dựng theo kiến trúc **Tier-2 (2A + Hybrid) Client–Server Modular Monolith 100% Java 24 end-to-end** trên giao thức tự thiết kế **EBSP/2.0** (khung `uint32 BE length` + JSON UTF-8 chặt `≤ 64 KiB` chạy qua cổng **TLS `:9443`** với Internal Root CA & tùy chọn `--require-mtls`, không phụ thuộc MQTT broker hay cloud push). Mặc định **Edge zero-Docker** dùng **SQLite WAL + Active-Standby HA `:9448`**, đồng thời hỗ trợ chuyển sang **Enterprise Hybrid PostgreSQL 18.3 + HikariCP** (đúng 26 bảng `db/001..004` == `db/pg/001..004` + `pg_try_advisory_lock` fencing) chỉ bằng 1 cờ `--db-type postgres`.

```mermaid
flowchart LR
  subgraph CMD["1. Command Plane (Điều hành & Quản trị)"]
    OPAPP["JavaFX OperatorApp (TLS/mTLS :9443)"]
    OPCLI["OperatorCli (TLS/mTLS :9443)"]
    WEB["Web 3D Digital Twin Eco GPU (:5173)"]
    BR["Java WebBridgeServer (127.0.0.1:9445)"]
    WEB -->|"HTTP JSON + RAM Bearer"| BR
  end

  subgraph CORE["2. Core Server, HA & Hybrid Persistence Plane"]
    SRV["AegisServer (Java 24 · TLS :9443 · 4-shard Fanout)"]
    HA["Active-Standby HA (:9448 · haEpoch + PG Lock)"]
    DB[("Hybrid 26 bảng: SQLite WAL / PG 18.3 + SHA-256 Chain")]
    SRV <-->|"Outbox + Audit + Recovery"| DB
    SRV <-->|"VACUUM INTO + Heartbeat"| HA
  end

  subgraph DEL["3. Delivery Plane (Đầu nhận 2 chiều)"]
    CL["JavaFX Workstation Client (HTTPS SAN + HA)"]
    ESP["ESP32-S3 Zone Beacon (aegis-ca.crt · LAN Offline · HA)"]
    SIM["JavaFleetManager / Simulator (500/500 ACK)"]
  end

  subgraph OBS["4. Discovery & Observability Plane"]
    DISC["UDP Discovery (:9999 · discoverTrusted · Bài 7)"]
    MCAST["Scoped Multicast Ed25519 (239.10.10.10:9998 · Bài 8)"]
    WS["WebSocket status/1 (ws/wss :9444)"]
    RMI["TLS Java RMI EbsStats (:9446 · JEP 290 · Bài 9)"]
    CAP["HTTP CAP 1.2 XML-DSig & Prometheus (:9447)"]
    ARC["TLS AlertArchive (:9449 · JEP 290 · Bài 6)"]
  end

  OPAPP -->|"EBSP/2.0 TLS"| SRV
  OPCLI -->|"EBSP/2.0 TLS"| SRV
  BR -->|"Loopback TLS HTTPS SAN"| SRV
  SRV <-->|"ALERT_PUSH / ACK 2 tầng / SYNC / SOS"| CL
  SRV <-->|"Internal Root CA + SERVER_HELLO nonce/UTC"| ESP
  SRV <-->|"Virtual Threads TLS"| SIM
  SRV --- OBS
  WS -->|"Snapshot / Delta 500ms"| WEB
```

### Bảng 9 cổng `aegis-server` (Tier-2) + 1 cổng Web Dashboard Vite

| Cổng | Cờ CLI / Biến môi trường | Bind mặc định | Giao thức | Thành phần & Chức năng chính |
|---:|---|---|---|---|
| **`9443`** | `--tls-port` / `AEGIS_TLS_PORT` | `*` (`0.0.0.0`, tùy chọn `tlsBindHost`) | TCP + TLS (EBSP/2.0, Internal Root CA, tùy chọn `--require-mtls`) | **`TlsGateway` → `MessageRouter`:** Kênh chân lý duy nhất (`HELLO`/`SERVER_HELLO` kiểm chặt `nonce`+`serverId` trên cả Java & ESP32-S3, OWASP Argon2id **19 MiB**, Operator absolute TTL **8h**, Sharded `FanoutEngine` 4 workers đạt **500/500 ACK**, ACK 2 tầng, retry `3s/6s/12s`, `SYNC`, heartbeat `10s`/3 misses, `DEVICE_SOS`, `ADMIN_*`; cap `512` kết nối, writer queue `256`, rate-limit `10 token / 3s`) |
| **`9444`** | `--ws-port` / `AEGIS_WS_PORT` (`--ws-tls`) | `127.0.0.1` (`*` nếu `--lan-status`) | WebSocket RFC 6455 (`ws://` hoặc `--ws-tls` `wss://`, `status/1`) | **`StatusFeedServer` → `StatusFeedService`:** Luồng chỉ đọc cho Dashboard 3D (**Eco GPU Mode**); `STATUS_SNAPSHOT` + `STATUS_DELTA` mỗi `500 ms`; kiểm `Origin` chặt (lowercase, `403` nếu `Origin:` rỗng, chỉ thêm dev origin khi chưa cấu hình `--bridge-origins`) |
| **`9445`** | `--bridge-port` / `WEB_BRIDGE_PORT` (`--no-bridge`) | `127.0.0.1` (chỉ loopback) | HTTP/1.1 + JSON (CORS chặt, body `≤ 64 KiB`) | **`WebBridgeServer`:** Cầu nối HTTP **100% Java** (không dùng Python bridge runtime): **Operator Bearer token lưu RAM** (`POST /api/operator/login`, zero `localStorage`, Operator session TTL `8h`), Admin Bearer + tìm kiếm/lọc tầng thiết bị + đăng xuất (`POST /api/admin/logout`), `GET /api/admin/audit/verify`, `GET /api/health` (`ok`, `mode`, `tlsPort`, `tlsOpen`, `bridgePort`, `fleetCount`, `haRole`, `haEpoch`, `dbDialect`, `wsTls`, `mtlsRequired`, `auditHeadHash`), chuyển lệnh qua `LoopbackEbspClient` TLS `:9443` (bật `HTTPS` endpoint ID + hỗ trợ mTLS) + `JavaFleetManager` |
| **`9446`** | `--rmi-port` (`--no-rmi`, `--rmi-token`) | `127.0.0.1` (chỉ loopback) | **TLS Java RMI** (`rmi+tls://127.0.0.1:9446/EbsStats`) | **`EbsStatsServer` (Bài 9):** Dịch vụ chỉ đọc qua **TLS**, gắn **JEP 290 `ObjectInputFilter` cả server + registry + client**, hỗ trợ `--rmi-token`, `--require-mtls` (`--client-keystore`) và `./run rmi --help` |
| **`9447`** | `--http-port` (`--no-http`) | `127.0.0.1` (`*` nếu `--lan-status`) | HTTP/1.1 (`GET`/`HEAD`) | **`HttpApiServer`:** OASIS CAP 1.2 (`/cap/active`, `/cap/{alertId}.xml` ký **W3C Enveloped XML-DSig RSA-SHA256**, XSD-validated), Prometheus (`/metrics`), kiểm tra sống kèm `role`, `db`, `haEpoch` & `lastSyncAt` (`/healthz`) |
| **`9448`** | `--ha-role primary` · `--ha-port` (`--ha-secret`, `--ha-failover-ms`) | `*` (khi `--ha-role primary`) | **TCP + TLS (HA Replication)** | **`HaReplicationServer` ↔ `HaStandbyAgent`:** Active-Standby HA 2 node (`HA_AUTH` + `AuthRateLimiter`, `MAX_HA_CONNECTIONS=8`, `VACUUM INTO` snapshot + heartbeat, tùy chọn `--require-mtls`); **chống split-brain** bằng **`haEpoch` đơn điệu lưu bền vững (`1→2→3`, từ chối heartbeat/auth epoch cũ)** + **PostgreSQL `pg_try_advisory_lock` fencing** (`2/2` native PG 18.3 PASS); failover thực đo **1,99 s** (chuẩn) / **2,39 s** (mTLS) / **3,63 s** (ESP32-S3 phần cứng thật) / **9,998 s** (xuyên máy Mac→Win) |
| **`9449`** | `--archive-port` (`--no-archive`) | `127.0.0.1` (`*` nếu `--lan-status`, ép loopback khi `--require-mtls`) | **TCP + TLS (`ObjectOutputStream`)** | **`AlertArchive` TLS (Bài 6):** Xuất lưu trữ `ArrayList<AlertContent>` qua TLS ghim CA + bounded virtual threads (`Semaphore(16)`, `10 s` timeout) + JEP 290 `ObjectInputFilter`; khi bật `--require-mtls` ép loopback-only + `setNeedClientAuth(true)` (`./run archive`, hỗ trợ `--client-keystore` & `--help`) |
| **`9998`** | `--multicast-group 239.10.10.10 --multicast-port 9998` (`--no-multicast`) | Multicast `239.10.10.10:9998` (`TTL=1`) | UDP JSON `ALERT_HINT` (ký Ed25519) | **`MulticastHintPublisher` (Bài 8):** Phát **Advisory Hint** kèm phạm vi `floorNumber`/`zoneCode` ký Ed25519: `scoped10` (2/16 đúng phạm vi) giảm **−84,8% frame / −85,5% byte** so với unscoped `full100` pull (tránh 2.800 frame TLS SYNC thừa), trong khi tăng **+150,0% frame / +59,5% byte** so với `TCP_SCOPED_FANOUT` cùng phạm vi (`full100` tăng **+106,3% / +38,0%** vs `TCP_FANOUT` — kênh đánh thức phụ trợ, không thay TCP unicast theo phạm vi) |
| **`9999`** | `--discovery-port` / `--advertise-host` (`--no-discovery`) | `*` (UDP `:9999`) | UDP JSON `DISCOVER_EBS` | **`DiscoveryServer` (Bài 7):** Quảng bá IPv4 LAN (`detectLanAddress()` lọc cả `br-`/`veth`/`virbr`/`podman`/`cni`/`flannel`) + `tlsPort` cho `--host auto`; cả Java lẫn **ESP32-S3** xác minh qua Internal Root CA + `HTTPS` SAN + `CN==AEGIS-BLD-A` + kiểm chặt `SERVER_HELLO` `nonce`/`serverId` (từ chối nếu thiếu/null) |
| **`5173`** | `AEGIS_DASH_PORT` (`demo-web.sh`) | `127.0.0.1` (`--strictPort`) | HTTP (Vite dev server) | **Web 3D Digital Twin & Command Center** (`http://localhost:5173`; thêm `?ws=wss://localhost:9444` khi bật `--ws-tls`, **7 tab**, Eco GPU Mode, Night Sky Dome, Admin device search + floor filter + `#admin-logout` + Audit Verify, `0` console error / `0` Three.js warning, **61/61 test PASS**) |

---

<a id="phan-1"></a>
# PHẦN I — HƯỚNG DẪN CÀI ĐẶT & SỬ DỤNG TOÀN DIỆN (A–Z)

<a id="i-1-moi-truong"></a>
## I.1. Yêu cầu môi trường & Cài đặt lần đầu

### Yêu cầu công cụ theo hệ điều hành

| Môi trường | Thành phần bắt buộc | Ghi chú kiểm chứng |
|---|---|---|
| **macOS** (Apple Silicon / Intel — Máy 1 Server + 3D Twin) | **JDK 24+** (Temurin 24 khuyến nghị; Homebrew Maven kéo JDK 27 nhưng `maven.compiler.release=24` biên dịch chuẩn), **Maven 3.9+** (máy đo: `3.10.1`), **Node.js 26 + npm**, **`sqlite3`** (có sẵn), **`python3`** (chỉ dùng cho script tiện ích `./run demo reset\|revoke\|audit` và thí nghiệm), **`git`** | `brew install maven node` (hoặc `brew install --cask temurin@24`) |
| **Windows 10 / 11** (Máy 2 `OperatorApp` + `ClientApp`) | **JDK 24** (Temurin), **Maven 3.9+**, **Git for Windows (Git Bash)**; *Node.js 26* chỉ cần nếu muốn chạy Web Dashboard trực tiếp trên Windows | `run.cmd` tự chạy `chcp 65001` và tìm Git Bash tại `%ProgramFiles%\Git\bin\bash.exe`, `usr\bin\bash.exe`, `ProgramFiles(x86)`, `%LOCALAPPDATA%\Programs\Git\bin\bash.exe`, rồi `where bash` (loại bỏ `\System32\bash.exe` của WSL) |
| **ESP32-S3** (chỉ cần khi nạp firmware) | **Python 3** + **PlatformIO** (`python -m pip install platformio`), driver USB-Serial **CH343** cho cổng nhãn **COM** | Nạp qua `pio run -e zone-beacon -t upload` (921600 baud), log Serial 115200 baud |

> 📌 **2 nguyên tắc sống còn trước khi bắt đầu:**
> 1. **Đặt thư mục repo ở đường dẫn KHÔNG có dấu cách và KHÔNG có dấu tiếng Việt** (ví dụ `C:\code\aegis-ebs` trên Windows, `~/Documents/CODE/aegis-ebs` trên macOS). Đường dẫn có dấu cách rất dễ làm gãy tách chuỗi classpath trên Git Bash/Windows hoặc PlatformIO.
> 2. **Đồng bộ chứng chỉ TLS khi chạy 2 máy:** Chạy `./run` (hoặc `bash scripts/gen-server-cert.sh`) trên Máy 1 (MacBook) để sinh bộ chứng chỉ trong `certs/`, sau đó **chép duy nhất tệp công khai `certs/aegis-truststore.p12`** (mật khẩu mặc định `aegis-demo`) sang đúng đường dẫn `certs/aegis-truststore.p12` trên Máy 2 (Windows). **Không** chép khóa riêng `certs/aegis-server.p12`, và **không bao giờ commit** `certs/`, `firmware/zone-beacon/include/{secrets.h,server_cert.h}` hay `*.db*`.

### Quy trình cài đặt lần đầu (< 30 phút — NFR-015)

Kiểm tra nhanh công cụ:
```bash
java -version      # >= 24
mvn -version       # >= 3.9
node --version     # v26.x (trên máy chạy Dashboard)
sqlite3 --version  # trên máy chạy Server
```

Biên dịch toàn bộ 7 module Java (**609 test / 85 surefire XML**) + **61 test Web Dashboard** + **25 test Python** (**tổng 695/695 PASS**; baseline `verify-2026-12-25.log`: `663/663` + `+32` PR #23–#24) + tạo CSDL và Internal Root CA lab (chạy từ gốc repo `aegis-ebs/`):
```bash
# 1. Build và chạy toàn bộ 609 test Java (85 surefire XML, headless — gồm 7/7 native PostgreSQL 18.3 IT)
mvn -B -ntp verify
# (Hoặc build nhanh bỏ qua test: bash scripts/dev.sh)

# 2. Cài đặt, chạy 61 test và build Web Dashboard 3D
cd aegis-dashboard && npm ci && npm test && npm run build && cd ..

# 3. Khởi tạo SQLite 26 bảng (gồm 004 SHA-256 hash-chain) và Internal Root CA + leaf cert TLS (LAB ONLY, mật khẩu aegis-demo)
bash scripts/initdb.sh
bash scripts/gen-server-cert.sh
```

Trên **Laptop Windows (Máy 2)** chỉ cần build trước module client một lần khi còn Internet (để đi bảo vệ offline hoàn toàn):
```powershell
mvn -q -pl aegis-client -am -DskipTests install
```

> ⚠️ **Không trộn 2 chế độ CSDL trên cùng một tệp `aegis.db`:**
> - **Chế độ demo thật (khuyến nghị):** chỉ chạy `bash scripts/initdb.sh` (hoặc để `./run` tự chạy) rồi khởi động server — `ServerStore.seedWorld()` tự nạp tòa nhà `AEGIS-BLD-A`, 40 phòng, **480 thiết bị** và hash Argon2id thật. **Tuyệt đối không** nạp `aegis-persistence/src/main/resources/db/seed_demo.sql` vào `aegis.db` dùng chạy server, vì `seedWorld()` sẽ bỏ qua nếu `AEGIS-BLD-A` đã tồn tại và các chuỗi hash `PLACEHOLDER` trong `seed_demo.sql` sẽ chặn toàn bộ đăng nhập.
> - **Chế độ xem ERD/SQL offline:** nạp `seed_demo.sql` vào một tệp riêng (`bash scripts/initdb.sh demo.db && sqlite3 demo.db < aegis-persistence/src/main/resources/db/seed_demo.sql`).

---

<a id="i-2-lenh-khoi-chay"></a>
## I.2. Bảng lệnh khởi chạy chuẩn (`./run` · `.\run.cmd` · `run.cmd`)

Mọi tác vụ vận hành đều đi qua **1 điểm vào duy nhất** ở thư mục gốc repo:
- **macOS / Linux / Git Bash:** `./run ...`
- **Windows PowerShell:** `.\run.cmd ...` *(bắt buộc có `.\` phía trước trong PowerShell!)*
- **Windows Command Prompt (CMD):** `run.cmd ...`

### 11 subcommand chính thức (`./run --help`)

| # | Mục đích | macOS / Linux | Windows PowerShell | Windows CMD | Ghi chú & Đối số mặc định |
|---|---|---|---|---|---|
| **1** | **Khởi động Edge Server (SQLite WAL) + Java Bridge `:9445` + 3D Twin `:5173`** | `./run [flags...]` | `.\run.cmd [flags...]` | `run.cmd [flags...]` | Cờ hỗ trợ: `--build`, `--ws-tls`, `--require-mtls`, `--lan-status`, `--unique-device-secrets`, `--db-type`, `--pg-*`, `--ha-*`. Nhấn `Ctrl+C` để dừng cả cụm. |
| **2** | **Mở Workstation Client JavaFX (`ClientApp`)** | `./run client [--no-build\|--build] [DEV] [HOST\|auto] ...` | `.\run.cmd client DEV-A-F05-B-01 auto` | `run.cmd client DEV-A-F05-B-01 auto` | Hỗ trợ `AEGIS_CLIENT_KEYSTORE`/`PASS` cho `--require-mtls`; bật `HTTPS` SAN + khớp `SERVER_HELLO` `nonce`/`serverId`. |
| **3** | **Mở Desktop Operator & Admin Console (`OperatorApp`)** | `./run operator-ui [--no-build\|--build] [HOST\|auto] ...` | `.\run.cmd operator-ui auto` | `run.cmd operator-ui auto` | 100% Java qua TLS `:9443`; hỗ trợ `AEGIS_CLIENT_KEYSTORE`/`PASS`. |
| **4** | **Phát / Hủy / Tra cứu cảnh báo dòng lệnh (`OperatorCli`)** | `./run operator <publish\|cancel\|status> ...` | `.\run.cmd operator publish ...` | `run.cmd operator publish ...` | Bỏ `--zone` = toàn tầng; bỏ cả `--floor` = toàn tòa; hỗ trợ `--request-id`. |
| **5** | **Tiện ích kịch bản Demo (`reset` · `revoke` · `audit`)** | `./run demo <reset [DEV...]\|revoke\|audit ID>` | `.\run.cmd demo reset ...` | `run.cmd demo reset ...` | Gọi `python3 scripts/demo_core.py` (ưu tiên `certs/aegis-ca.crt`). |
| **6** | **Truy vấn thống kê TLS Java RMI Bài 9 (`RmiStatsMain`)** | `./run rmi [--port 9446] [--client-keystore ...]` | `.\run.cmd rmi` | `run.cmd rmi` | Kết nối `rmi+tls://127.0.0.1:9446/EbsStats`, JEP 290 server/registry/client, hỗ trợ `--token`, mTLS & `--help` (exit `0`). |
| **7** | **Kiểm định chuỗi băm kiểm toán SHA-256 (`AuditVerifyMain`)** | `./run verify-audit [--db aegis.db] [--json]` | `.\run.cmd verify-audit` | `run.cmd verify-audit` | Hỗ trợ cả SQLite (`--db`), PostgreSQL (`--pg-url/--pg-user/--pg-pass`) & `--help` (exit `0`); exit `0` = nguyên vẹn, `1` = phát hiện sửa đổi. |
| **8** | **Tải/kiểm tra `AlertArchive` qua TLS (Bài 6, `AlertArchiveMain`)** | `./run archive [--port 9449] [--out archive.json]` | `.\run.cmd archive` | `run.cmd archive` | Kết nối TLS ghim CA + JEP 290 `ObjectInputFilter`, hỗ trợ `--client-keystore`/`AEGIS_CLIENT_KEYSTORE` (mTLS ép loopback) & `--help` (exit `0`). |
| **9** | **Khởi chạy node Primary HA (`:9448`) + Dashboard** | `./run ha-primary [flags...]` | `.\run.cmd ha-primary` | `run.cmd ha-primary` | Bật `--ha-role primary --ha-port 9448 --ha-secret ${AEGIS_HA_SECRET:-aegis-ha-demo}` kèm `haEpoch` đơn điệu (+ PG `pg_try_advisory_lock` nếu dùng `--db-type postgres`). |
| **10** | **Khởi chạy node Standby HA nhân bản từ Primary** | `./run ha-standby <host[:9448]> [flags...]` | `.\run.cmd ha-standby <host>:9448` | `run.cmd ha-standby <host>:9448` | Tự đồng bộ `VACUUM INTO` vào `${AEGIS_STANDBY_DB:-aegis-standby.db}`, tăng `haEpoch` (1→2→3) và tự thăng cấp khi Primary chết (xem Mục I.4.6). |
| **11** | **Khởi chạy Enterprise Hybrid với PostgreSQL + HikariCP** | `./run postgres [flags...]` | `.\run.cmd postgres` | `run.cmd postgres` | Kết nối `${AEGIS_PG_URL:-jdbc:postgresql://127.0.0.1:5432/aegis}`, tự chạy `db/pg/001..004` (đúng 26 bảng; `7/7` native PG 18.3 IT PASS gồm `pg_try_advisory_lock` fencing). |

### Cờ build, Biến môi trường & Cơ chế tự bỏ qua `mvn install`

| Cờ / Biến môi trường | Áp dụng cho | Giá trị mặc định & Tác dụng |
|---|---|---|
| `--build` | `./run`, `client`, `operator-ui` | Ép biên dịch lại Maven (`AEGIS_FORCE_BUILD=1`, ở 2 lệnh JavaFX cũng ghi đè `--no-build`). |
| `--no-build` | `client`, `operator-ui` | Bỏ qua hoàn toàn Maven (`AEGIS_NO_BUILD=1`); yêu cầu `target/classes` và `aegis-client/cp.txt` đã hợp lệ sẵn (nếu thiếu sẽ thoát mã lỗi `1`). |
| `MAVEN_ARGS=-o` | Mọi lệnh có Maven | Cờ chuẩn của Apache Maven 3.9+ để build **100% offline** không nối Internet (ví dụ `MAVEN_ARGS=-o ./run`). |
| `AEGIS_PASSWORD` | `./run operator ...` | Truyền mật khẩu Operator không cần gõ tay (nếu bỏ trống sẽ hỏi trên TTY; không có TTY sẽ thoát mã `2`). |
| `DEVICE_SECRET` | `./run client ...` | Secret xác thực thiết bị (mặc định `device-demo-secret`; đổi biến này khi chạy với thiết bị mới đăng ký qua `Device Enrollment`). |
| `USER_ID` | `./run client ...` | UUID người dùng gắn vào `ACK_USER`. Script **chỉ tự tra** `users.username='employee'` trong `aegis.db` khi `SERVER_HOST` là `127.0.0.1` hoặc `localhost`; khi nối server máy khác sẽ để trống để tránh gửi nhầm UUID từ DB cục bộ máy khác. |
| `AEGIS_DB` | `./run demo ...` | Đường dẫn tệp SQLite (mặc định `aegis.db`). |
| `AEGIS_TLS_PORT` / `AEGIS_WS_PORT` / `WEB_BRIDGE_PORT` / `AEGIS_DASH_PORT` / `WEB_BRIDGE_ORIGINS` | `./run` | Ghi đè các cổng mặc định `9443`, `9444`, `9445`, `5173` và danh sách CORS origin (`http://localhost:5173,http://127.0.0.1:5173`). |

**Cơ chế tự bỏ qua `mvn install` khi `cp.txt` còn mới (giúp mở app demo tức thì trong 2 giây):**
- **Với `./run` (`scripts/demo-web.sh`):** Bỏ qua `mvn -q -DskipTests install` và bước sinh classpath khi đồng thời thỏa: `ServerMain.class` và `target/classes` của đủ 5 module (`protocol`, `core`, `persistence`, `network-lab`, `server`) tồn tại; mốc thời gian mới hơn giữa `ServerMain.class` và `aegis-server/target/.demo-web-build.stamp` mới hơn mọi `pom.xml`/`src/main`; và `aegis-server/cp.txt` hợp lệ (tệp đầu tiên trong classpath tồn tại trên đĩa và `cp.txt` mới hơn mọi `pom.xml`).
- **Với `./run operator-ui` và `./run client`:** Kiểm tra `OperatorApp.class`/`ClientApp.class`, `target/classes` của `protocol`/`core`/`network-lab`, mã nguồn không mới hơn, và `aegis-client/cp.txt` tồn tại, entry đầu hợp lệ và **có chứa JAR `*javafx*`**. Nếu class còn mới mà chỉ thiếu/cũ `cp.txt`, script chỉ refresh `cp.txt` (`-Dmdep.includeScope=runtime`) chứ không chạy lại `mvn install`. Khi khởi chạy trên Windows/Git Bash, script tự đổi dấu ngăn cách classpath thành `;`, chuyển đường dẫn bằng `cygpath -m`, tách các JAR `*javafx*` sang `--module-path` (`--add-modules javafx.controls,javafx.graphics`) và chạy thẳng `java` để tránh khóa file JAR trên Windows.

---

<a id="i-3-tai-khoan-sop-40-phong"></a>
## I.3. Tài khoản demo, Phân quyền RBAC (5 `Role`), 9 mẫu SOP & 40 phòng thật

### 1. Tài khoản demo, Thiết bị mặc định & Truststore (Tòa nhà `AEGIS-BLD-A` — `AEGIS Tower A`)

Tất cả mật khẩu người dùng và thiết bị trong chế độ demo thật đều được băm bằng **OWASP Argon2id 19 MiB** (`iter=2, mem=19456 KiB, p=1`, đạt RFC 9106; hỗ trợ cờ `--unique-device-secrets` tạo secret riêng `0600` cho từng thiết bị). Mật khẩu keystore Internal Root CA (`certs/aegis-ca.p12`), node (`aegis-server.p12`, `aegis-standby.p12`), client mTLS (`client-*.p12`) và truststore hợp nhất (`certs/aegis-truststore.p12`) mặc định là **`aegis-demo`** (chỉ dùng trong lab).

| Tài khoản / Danh tính | Mật khẩu demo | `Role` (5 vai trò) | `Scoped Grant` mặc định | Quyền hạn được phép & Giới hạn bị chặn |
|---|---|---|---|---|
| **`admin`** | `admin-demo-secret` | `SYSTEM_ADMIN` | Không cần hàng `role_grants` | Toàn quyền publish/update/cancel/status mọi tòa/tầng/zone, `STATUS_SUBSCRIBE` toàn tòa, toàn bộ lệnh quản trị `ADMIN_*` (duyệt/thu hồi grant, `Device Enrollment`, khóa/mở user & device, xem `Audit Trail`). Không được tự khóa chính mình. |
| **`secops`** | `secops-demo-secret` | `SECURITY_OPERATOR` | `PUBLISH` cấp **toàn tòa** (`building_id='AEGIS-BLD-A'`, `floor_id=NULL`) | Publish/update/cancel/status, quản lý `Incident` và `STATUS_SUBSCRIBE` trên cả 10 tầng. Mọi lệnh `ADMIN_*` bị trả **`FORBIDDEN`**. |
| **`floor7`** | `floor7-demo-secret` | `FLOOR_MANAGER` | `PUBLISH` cấp **Tầng 7** (`floor_id=<UUID Tầng 7>`) | Chỉ được publish/update/cancel/status trên **Tầng 7** (`F07-A..D`). `STATUS_SUBSCRIBE` tự động lọc chỉ thấy Tầng 7, cảnh báo toàn tòa/Tầng 7 và `SOS Report` của Tầng 7. Phát sang Tầng 5, phát toàn tòa, tạo `Incident` hoặc gọi `ADMIN_*` đều bị trả **`FORBIDDEN`**. |
| `employee` *(âm tính)* | `employee-demo-secret` | `EMPLOYEE` | Không có grant | Bị **`FORBIDDEN`** ở mọi lệnh publish/incident/`STATUS_SUBSCRIBE`/fleet. Dùng làm tài khoản kiểm chứng RBAC âm tính và gắn `USER_ID` khi chạy `ClientApp` cục bộ. |
| `DEV-A-F01-A-01` .. `DEV-A-F10-D-12` | `device-demo-secret` | `DEVICE` | Định danh theo tầng & zone trong bảng `devices` / `zone_devices` | 10 tầng × 4 zone × 12 thiết bị = **480 thiết bị** seed mặc định. Được nhận `ALERT_PUSH`/`CANCEL_PUSH`, gửi `ACK_RECEIVED`, `ACK_USER`, `ACK_CANCEL`, `SYNC_REQUEST`, `HEARTBEAT`, `DEVICE_SOS`. `JavaFleetManager` luôn bảo lưu (`RESERVED_REAL_DEVICES`) 3 mã thật Tầng 5: **`DEV-A-F05-A-01`**, **`DEV-A-F05-A-02`**, **`DEV-A-F05-B-01`** để đội giả lập không bao giờ chiếm chỗ thiết bị thật. |

> 💡 **Kiểm quyền trên từng lệnh:** Mọi lệnh sau đăng nhập đều đi qua `ScopedRBAC` và `MessageRouter.revoked()` (kiểm tra lại `users.enabled` trong DB) — bảo vệ kể cả khi tài khoản bị khóa qua `ADMIN_USER_TOGGLE` (cắt socket ngay `3,5 ms`) hoặc bị tắt trực tiếp trong SQLite (`./run demo revoke`).

---

### 2. Bảng đầy đủ 9 mẫu `SOP Template` song ngữ VI / EN (`ServerStore.SOP_SEEDS`)

| # | Mã SOP | Category | `Priority Tier` | Tiêu đề tiếng Việt (nguyên văn) | Tiêu đề tiếng Anh (nguyên văn) | Tóm tắt chỉ dẫn hành động |
|---:|---|---|---|---|---|---|
| 1 | `FIRE_EVAC` | `FIRE` | **`CRITICAL`** | `CẢNH BÁO CHÁY — SƠ TÁN KHẨN CẤP` | `FIRE EMERGENCY — EVACUATE IMMEDIATELY` | Khói/cháy; sơ tán ngay qua cầu thang bộ gần nhất, KHÔNG dùng thang máy, bấm XÁC NHẬN AN TOÀN khi rời phòng. (MÔ PHỎNG) |
| 2 | `HAZMAT_LEAK` | `GAS_LEAK` | **`EMERGENCY`** | `KHẨN CẤP — RÒ RỈ KHÍ / HÓA CHẤT` | `EMERGENCY — GAS / CHEMICAL LEAK` | Đóng kín cửa phòng, tắt nguồn lửa/điện không cần thiết, che mũi miệng, di chuyển theo hướng dẫn an ninh. (MÔ PHỎNG) |
| 3 | `SECURITY_LOCKDOWN` | `SECURITY` | **`EMERGENCY`** | `CẢNH BÁO AN NINH — HẠN CHẾ DI CHUYỂN` | `SECURITY ALERT — SHELTER IN PLACE` | Sự cố an ninh; ở yên tại phòng làm việc, khóa cửa trong, chờ hướng dẫn từ bộ phận An ninh. (MÔ PHỎNG) |
| 4 | `MEDICAL_HELP` | `MEDICAL` | **`EMERGENCY`** | `HỖ TRỢ Y TẾ KHẨN CẤP` | `MEDICAL EMERGENCY RESPONSE` | Sự cố y tế cần hỗ trợ ngay; giữ thông thoáng hành lang và thang máy phục vụ đội sơ cứu. (MÔ PHỎNG) |
| 5 | `POWER_OUTAGE` | `POWER_OUTAGE` | **`WARNING`** | `CẢNH BÁO CÚP ĐIỆN ĐỘT XUẤT` | `WARNING — UNEXPECTED POWER OUTAGE` | Sự cố nguồn điện, chuyển sang UPS; lưu công việc, không dùng thang máy, bấm xác nhận đã nhận tin. (MÔ PHỎNG) |
| 6 | `NET_OUTAGE` | `NETWORK_OUTAGE` | **`WARNING`** | `CẢNH BÁO GIÁN ĐOẠN MẠNG / INTERNET` | `WARNING — NETWORK / INTERNET DISRUPTION` | Gián đoạn mạng/Internet khu vực, IT đang xử lý; lưu tài liệu cục bộ và xác nhận đã nắm thông tin. (MÔ PHỎNG) |
| 7 | `WATER_LEAK` | `WATER_LEAK` | **`WARNING`** | `CẢNH BÁO RÒ RỈ NƯỚC KHU KỸ THUẬT` | `WARNING — WATER LEAK DETECTED` | Rò rỉ nước hành lang/vệ sinh; tránh ổ điện thấp, di chuyển thiết bị khỏi sàn và xác nhận đã nhận thông báo. (MÔ PHỎNG) |
| 8 | `PLANNED_MAINT` | `MAINTENANCE` | **`INFO`** | `THÔNG BÁO BẢO TRÌ ĐIỆN / MẠNG ĐỊNH KỲ` | `INFO — SCHEDULED POWER / NETWORK MAINTENANCE` | Bảo trì hạ tầng điện/mạng định kỳ trong khung giờ thông báo; chủ động lưu dữ liệu và bấm Xác nhận đã đọc. (MÔ PHỎNG) |
| 9 | `ALL_CLEAR` | `ALL_CLEAR` | **`INFO`** | `ĐÃ AN TOÀN — Hủy cảnh báo` *(rút gọn vừa màn TFT ESP32-S3; nút All-Clear trên JavaFX `OperatorSession.allClear()` dùng tiêu đề đầy đủ cũ `ĐÃ AN TOÀN (ALL-CLEAR) — SỰ CỐ ĐÃ ĐƯỢC KHẮC PHỤC`)* | `ALL CLEAR — INCIDENT RESOLVED` | Tình huống khẩn cấp trước đó đã xử lý an toàn; nhân viên quay lại vị trí làm việc bình thường. (MÔ PHỎNG) |

---

### 3. Danh mục 40 phòng thật (`F01-A` .. `F10-D`, khớp 1:1 Server & Web 3D)

> 📌 **Tầng 5** (hiện trường chính với ESP32-S3 `F05-A` & Windows `ClientApp` `F05-B`) và **Tầng 7** (phạm vi kiểm thử RBAC của tài khoản `floor7`) được **in đậm** bên dưới để tra cứu tức thì khi bảo vệ.

| Tầng | Khu A (`*-A`) | Khu B (`*-B`) | Khu C (`*-C`) | Khu D (`*-D`) |
|---|---|---|---|---|
| **Tầng 1** | `F01-A` Sảnh lễ tân & Cửa chính | `F01-B` Phòng trực An ninh | `F01-C` Phòng Kỹ thuật điện & UPS | `F01-D` Khu thang máy & Hầm xe |
| **Tầng 2** | `F02-A` Khu Dịch vụ khách hàng | `F02-B` Phòng Hành chính & Pháp lý | `F02-C` Phòng họp lớn 2C | `F02-D` Khu tiếp khách & Thang bộ B |
| **Tầng 3** | `F03-A` Phòng Kế toán & Tài chính | `F03-B` Phòng Nhân sự (HR) | `F03-C` Phòng lưu trữ hồ sơ | `F03-D` Khu Pantry tầng 3 |
| **Tầng 4** | `F04-A` Phòng Marketing & Truyền thông | `F04-B` Phòng Thiết kế sáng tạo | `F04-C` Studio & Phòng họp 4C | `F04-D` Khu nghỉ giải lao tầng 4 |
| **Tầng 5 *(Demo chính)*** | **`F05-A` Phòng Kỹ thuật & Hành lang A** *(ESP32 `DEV-A-F05-A-02`)* | **`F05-B` Văn phòng Kinh doanh** *(Windows `DEV-A-F05-B-01`)* | **`F05-C` Phòng họp 5C** *(Enroll `DEV-A-F05-C-99`)* | **`F05-D` Khu Pantry & Thang bộ B** |
| **Tầng 6** | `F06-A` Phòng Phát triển Phần mềm A | `F06-B` Phòng Kiểm thử (QA/QC) | `F06-C` Phòng Lab Thiết bị IoT | `F06-D` Khu sinh hoạt chung tầng 6 |
| **Tầng 7 *(Demo RBAC `floor7`)*** | **`F07-A` Phòng Vận hành Hệ thống (IT Ops)** | **`F07-B` Phòng An ninh mạng (SOC)** | **`F07-C` Phòng họp kỹ thuật 7C** | **`F07-D` Khu hành lang & Thang bộ B** |
| **Tầng 8** | `F08-A` Khối Nghiên cứu & Phát triển (R&D) | `F08-B` Phòng Phân tích Dữ liệu | `F08-C` Phòng Đào tạo nội bộ | `F08-D` Khu Pantry tầng 8 |
| **Tầng 9** | `F09-A` Hội trường lớn tầng 9 | `F09-B` Phòng Hội thảo & Tiếp đón | `F09-C` Phòng Điều khiển Âm thanh | `F09-D` Sảnh chờ & Lối thoát hiểm B |
| **Tầng 10** | `F10-A` Văn phòng Ban Giám đốc | `F10-B` Phòng họp Hội đồng | `F10-C` Trung tâm Dữ liệu (Server Room) | `F10-D` Lối lên sân thượng & Kỹ thuật |

---

<a id="i-4-giao-dien-api"></a>
## I.4. Hướng dẫn sử dụng chi tiết 4 Giao diện + CLI / API

<a id="i-4-1-web-3d"></a>
### I.4.1. Web 3D Digital Twin & Command Center (`http://localhost:5173`)

Giao diện web tự động kết nối `ws://localhost:9444/` (nếu chưa có server sẽ chuyển sang `NGUỒN MÔ PHỎNG` / `MOCK FEED`) và gọi Java Web Bridge mặc định tại `http://localhost:9445` (có thể ghi đè qua `?bridge=http://...`).

#### Thanh điều hướng 7 tab, phím tắt & đổi ngôn ngữ

| Phím tắt | Nhãn Tiếng Việt | Nhãn Tiếng Anh | Chức năng chính |
|---:|---|---|---|
| `1` | **`Twin`** | `Twin` | Mô hình tòa nhà 3D 10 tầng × 4 zone (241k tam giác), tooltip 40 phòng, click phòng chọn đích, bảng SOS, Metrics & Active Alerts |
| `2` | **`Sự cố`** | `Incidents` | Phát lại dòng thời gian sự cố (`PHÁT LẠI` / `REPLAY`) trực tiếp trên 3D (`⏮ ⏪ ▶/⏸ ⏩`, tốc độ `1×`/`2×`/`4×`, thanh kéo `rp-scrub`, `Tải sự cố demo` `INC-DEMO-001`, `Xóa`, `Xuất JSON`/`CSV`) |
| `3` | **`Chaos`** | `Chaos` | **Chế độ mô phỏng giao diện (UI Mock)** — xem cảnh báo bên dưới |
| `4` | **`Báo cáo`** | `Reports` | Thống kê tổng hợp và xuất báo cáo sự cố |
| `5` | **`Phễu`** | `Funnel` | Phễu giao nhận per-alert theo số liệu thật từ `status/1 activeAlerts[]` (5 thanh + 5 chip tỷ lệ + `Xuất CSV`/`Xuất JSON`) |
| `6` | **`Vận hành`** | `Operator` | Trung tâm phát lệnh Web (9 mẫu SOP, Fleet, Publish/Update/All-Clear/Cancel, Retry demo, Live Safety Roll-Call tự cập nhật mỗi 5s) |
| `7` | **`Quản trị`** | `Admin` | Bảng điều khiển `SYSTEM_ADMIN`: tổng quan, khóa/mở user, cấp/thu hồi `Scoped Grant`, `Device Enrollment` 1-lần, `Audit Trail` |

- **Phím tắt `1`–`7`:** tự động bỏ qua khi con trỏ đang nằm trong ô `INPUT`/`SELECT`/`TEXTAREA`. Phím **`Escape`** đóng thẻ chọn phòng 3D (`#at3-selected-zone`).
- **Đổi ngôn ngữ `VI|EN` (`#lang-toggle`, góc phải trên):** mặc định `vi`, lưu vào `localStorage['aegis.lang']`, cập nhật tức thì toàn bộ 7 tab, HUD 3D, tooltip 40 phòng và 9 mẫu SOP.
- **Trạng thái kết nối (góc trên):** `ĐANG KẾT NỐI…` (`CONNECTING…`) → `TRỰC TIẾP` (`LIVE`, xanh lá) · `ĐANG KẾT NỐI LẠI…` (`RECONNECTING…`) · `NGUỒN MÔ PHỎNG` (`MOCK FEED`) · `ĐÃ ĐÓNG` (`CLOSED`).

#### Điều khiển HUD 3D, Legend 5 màu & Click phòng chọn đích

- **Chọn tầng (`Tầng` / `Floor`):** `TẤT CẢ` (`ALL`) và `F10`..`F01` (có chấm màu mức cảnh báo xấu nhất của từng tầng). Click vào tầng để camera bay mượt `1,15 giây` (giữ nguyên góc phương vị); nếu đang bật `Cắt bỏ`, mặt cắt tự trượt theo tầng mới chọn.
- **4 nút chế độ góc nhìn dưới giữa (độc lập, đều có `aria-pressed`):**
  - `▦ Tổng quan` / `Overview`: đưa camera về toàn cảnh, tắt `Cắt bỏ` / `Tách tầng` / `Ban đêm`.
  - `◧ Cắt bỏ` / `Cutaway`: ẩn vỏ kính và nội thất các tầng phía trên tầng đang chọn.
  - `✳ Tách tầng` / `Explode`: kéo giãn các tầng theo trục `+Y` để nhìn xuyên lõi cầu thang.
  - `☾ Ban đêm` / `Night`: bật ánh sáng ban đêm kết hợp **Night Sky Dome** (chuyển nền bầu trời đêm mượt, `0` console error / `0` Three.js warning) giúp hiệu ứng đèn cảnh báo và beacon nổi bật hơn.
  - *Chuột:* kéo trái để xoay (orbit), cuộn để zoom, kéo phải để dịch chuyển (pan).
- **1 bảng Legend 5 màu (`Trạng thái khu vực` / `Zone status` — `STATUS_COLORS`):**

| Trạng thái | Mã màu | Nhãn VI / EN | Hiệu ứng hiển thị 3D |
|---|---|---|---|
| `online` | **`#22c55e`** | `Bình thường / An toàn` / `Normal / All-Clear` | Xanh lá ổn định. Khi `ALL_CLEAR` chip hiện `Đã an toàn` / `All-Clear`, tắt strobe/beacon; zone có `ACK_USER >= targeted` và `failed === 0` cũng chuyển xanh lá. |
| `info` | **`#38bdf8`** | `Thông báo (INFO)` / `Info` | Xanh dương nhạt cho tin `INFO` (ví dụ bảo trì định kỳ). |
| `warning` | **`#facc15`** | `Cảnh báo (WARNING)` / `Warning` | Vàng cam cho sự cố vận hành (`POWER_OUTAGE`, `NET_OUTAGE`, `WATER_LEAK`). |
| `critical` | **`#ef4444`** | `Khẩn cấp / Nghiêm trọng` / `Critical / Emergency` | Đỏ nhấp nháy emissive, đèn strobe đỏ ~2,5 Hz, beacon xoay nhanh; khi có ACK mới, hạt xanh bay về lõi thang máy. |
| `offline` | **`#64748b`** | `Ngoại tuyến` / `Offline` | Xám đá cho khu vực chưa có thiết bị trực tuyến. |

- **Hover & Click 40 phòng 3D:**
  - **Hover** bất kỳ khối phòng nào: bật tooltip `#at3-tooltip` hiển thị mã phòng, tên phòng thật (trong 40 phòng), chip trạng thái, thanh tiến độ, `Trực tuyến / Tổng`, `Đã nhận`, `Máy ACK (ACK_RECEIVED)`, `Người xác nhận (ACK_USER)`, `Thất bại`, `Chưa ACK`, trạng thái cảnh báo và dòng gợi ý *`Nhấp vào phòng để chọn đích phát lệnh`*.
  - **Click phòng** (kéo chuột `< 6 px`): dựng khung wireframe `#38bdf8` và mở thẻ `#at3-selected-zone` với 3 nút:
    1. **`⚡ Phát cảnh báo khu vực này`** / **`⚡ Target in Operator`**: tự chuyển sang tab `Vận hành` (`6`), điền sẵn đúng `Tầng` + `Khu vực` và focus thẳng vào nút `Phát cảnh báo`.
    2. **`Tập trung tầng`** / **`Focus floor`**: bay camera vào tầng đó.
    3. **`✕`** (`Đóng` / `Close`, hoặc nhấn `Escape`).
- **Side HUD (bên cạnh 3D):**
  - `#sos-panel` (`SOS từ thiết bị` / `SOS from devices`): hiện `SOS Report` trực tiếp, có nút **`⚡ Phát cảnh báo ngay`** / **`⚡ Escalate to Alert`** (tự nạp `CRITICAL`/`FIRE` vào tab `Vận hành`).
  - `Chỉ số` / `Metrics`: `Connected`, `p50`, `p95`, `p99`, `Retries`.
  - `Cảnh báo hoạt động` / `Active alerts`: click vào bất kỳ cảnh báo nào để mở ngay tab `Phễu` chọn sẵn cảnh báo đó.

#### Chi tiết các tab chức năng quan trọng

- **Tab `Vận hành` (`Operator`, phím `6`):**
  - Chọn 1 trong **9 mẫu SOP** (tự đổi nội dung VI/EN theo ngôn ngữ đang chọn), chọn `Tầng`, `Khu vực`, checkbox `silent — 1 thiết bị KHÔNG tự ACK (thử lại → FAILED)`.
  - **9 nút thao tác:** `Ping health + stats` · `Khởi động đội thiết bị` / `Fleet start` (ô `Count` mặc định `10`, **luôn** gửi `silentFloor=1` mỗi lần bấm) · `Dừng đội thiết bị` / `Fleet stop` · `Phát cảnh báo` / `Publish` · `Cập nhật (UPDATE)` / `Update` · **`Báo an toàn (ALL-CLEAR)` / `All-Clear`** (1 bấm gọi `/api/all-clear`, tự suy luận đúng phạm vi cảnh báo cũ nếu có `alertId`) · **`Demo thử lại (F01-A + silent)` / `Retry demo (F01-A + silent)`** (chạy lỗi mạng thật trên 12 thiết bị `F01-A`: 11 ACK + 1 thiết bị im lặng retry `3s/6s/12s` → `FAILED`) · `Hủy cảnh báo` / `Cancel alert` · `Điểm danh (ALERT_STATUS)` / `Roll-call (ALERT_STATUS)`.
  - **Live Safety Roll-Call tự poll mỗi 5 giây** (`ROLLCALL_POLL_MS = 5000`, hiện nhãn `· tự cập nhật 5s` / `· auto 5s`): bảng 5 cột (`Thiết bị`, `Phòng / Khu vực`, `Trạng thái`, `Máy nhận`, `Lần gửi`), tự dừng khi rời tab, khi alert chuyển `CANCELLED`/`EXPIRED`/`ALL_CLEAR` hoặc gặp HTTP `401/403/404/429`.
- **Tab `Phễu` (`Funnel`, phím `5`):**
  - Ưu tiên tuyệt đối bộ đếm per-alert thật từ `status/1 activeAlerts[]` (`targeted`, `received`, `acknowledged`, `userAcknowledged`, `failed`, `unacked`; chỉ dùng delta zone làm dự phòng khi ở `MOCK FEED`).
  - Hiển thị 5 thanh (`Mục tiêu`, `Đã nhận`, `Đã xác nhận`, `Người xác nhận (ACK_USER)`, `Thất bại`) + 5 chip (`chờ`, `chưa ACK`, `tỷ lệ ACK = acknowledged/received`, `ACK_USER = userAcknowledged/targeted`, `tỷ lệ lỗi = failed/received`) + nút `Xuất CSV`/`Xuất JSON`.
- **Tab `Chaos` (phím `3`) — ⚠️ CHỈ LÀ MÔ PHỎNG UI MOCK:**
  - Giao diện gắn sẵn nhãn `lệnh mô phỏng` / `mock commands` và banner đỏ: *`CHẾ ĐỘ MÔ PHỎNG GIAO DIỆN (UI Mock) — Không phải lỗi mạng thật. Để thử lỗi mạng thật (Drop ACK → Retry 3s/6s/12s → FAILED), dùng nút Demo thử lại ở tab Operator.`*
  - Gồm các công tắc `C01 · Bỏ ACK`, `C02 · Trễ ACK` (`100–2000 ms`), `C04 · Ngắt kết nối` (`5–50%`), `Tắt tất cả`, `Về nguồn trực tiếp`. Khi bật bất kỳ kịch bản nào, nguồn dữ liệu chuyển sang `MOCK`.
- **Tab `Quản trị` (`Admin`, phím `7`):**
  - Dùng tài khoản `SYSTEM_ADMIN` (`admin`/`admin-demo-secret`) từ ô tài khoản của tab `Vận hành`, tự đăng nhập single-flight lấy Bearer token (xóa cache khi đổi tài khoản), kèm nút **`Đăng xuất quản trị`** (`#admin-logout`) thu hồi phiên tức thì (`POST /api/admin/logout`).
  - **4 phân khu:**
    1. `Tổng quan hệ thống`: 4 bộ đếm (`Người dùng`, `Quyền`, `Audit`, `Cảnh báo`), trạng thái fleet, nút `Làm mới` và nút `Đăng xuất quản trị` (`#admin-logout`).
    2. `Người vận hành & quyền`: bảng `Người dùng` có nút `Khóa` / `Mở` (cắt socket TLS ngay); form `Cấp quyền mới` có dropdown `Phạm vi tầng` (`Toàn tòa nhà` / `Whole building` và `Tầng 1`..`Tầng 10`), `Scope = PUBLISH`, nút `Cấp quyền` / `Approve grant`; bảng `Danh sách quyền` có nút hàng `Cấp quyền` & `Thu hồi` / `Revoke`.
    3. `Thiết bị & cấp phát (Argon2id)`: nhập `Mã thiết bị mới` (mặc định `DEV-A-F05-A-15`), chọn `Tầng` (`1`..`10`), `Khu` (`A`..`D`), bấm **`+ Đăng ký thiết bị mới`** → hiện hộp **`Mật khẩu riêng (CHỈ HIỆN 1 LẦN)`** (`oneTimeSecret`). Thanh tìm kiếm & lọc trên 480 thiết bị gồm ô tìm mã/khu (`#admin-device-search`), bộ lọc tầng (`#admin-device-floor`), checkbox `Chỉ thiết bị đang bật`, dòng tóm tắt hiển thị số lượng & cảnh báo cắt ngưỡng (`#admin-devices-summary`), và nút `Khóa` / `Mở` từng thiết bị (hiệu lực tức thì qua TLS).
    4. `Nhật ký audit` (append-only + chuỗi băm SHA-256): lọc theo `Hành động` (**46 action** + `Tất cả`, tức 47 tùy chọn — bao gồm 3 hành động Tier-2 **`HA_PROMOTED`**, **`RECOVERY`**, **`SESSION_TTL_EXPIRED`**), `Kết quả` (`ALL`, `OK`, `DENIED`, **`FORBIDDEN`**, `CONFLICT`, `DUPLICATE`, `FAILED`, `SENT`, `SUSPECT`, `DISCONNECTED`), `Giới hạn` (ô `#admin-audit-limit` trên UI cho nhập `1–500`, mặc định `50`; phía `WebBridgeServer` chặn trần thực tế ở `300`), và nút **`Verify Audit Chain (SHA-256)`** gọi `GET /api/admin/audit/verify`.

---

<a id="i-4-2-operator-app"></a>
### I.4.2. Desktop JavaFX `OperatorApp` (Trung tâm Chỉ huy 100% Java qua TLS `:9443`)

Khởi chạy:
```bash
# macOS / Linux                         # Windows PowerShell                  # Windows CMD
./run operator-ui auto                  .\run.cmd operator-ui auto            run.cmd operator-ui auto
# (Nếu mạng chặn UDP broadcast, thay auto bằng IP LAN MacBook, ví dụ 172.20.10.2)
```

- **Thanh kết nối phía trên:** `Host:` (`127.0.0.1`, `auto` dùng UDP Discovery `:9999`, hoặc IP trực tiếp), `Port:` (`9443`), `Tài khoản:` (`admin`), `Mật khẩu:` (`admin-demo-secret`), nút **`Kết nối TLS`** / **`Ngắt kết nối`**.
- **Huy hiệu trạng thái kết nối:** `CHƯA KẾT NỐI` (xám `#334155`) → `ĐANG KẾT NỐI...` → **`TLS ONLINE · <user> (<role>) @ <host>:<port>`** (xanh lá `#15803d`) · lỗi/rớt mạng hiện đỏ `#b91c1c` (`KẾT NỐI THẤT BẠI` / `MẤT KẾT NỐI (Disconnected)`). Tự poll cập nhật mỗi `2,5 giây`.
- **3 tab giao diện tối màu & nhãn nút chính xác:**
  1. **Tab `1. Phát lệnh & Điểm danh`:**
     - Khối trái (soạn lệnh): `Mẫu SOP:` (9 mẫu song ngữ), `Tầng:` (`ALL`, `1`..`10`), `Khu vực:` — **mục đầu tiên in đậm là `— Toàn tầng —`** (`ZONE_ALL_LABEL`) theo sau là 4 tên phòng thật của tầng đang chọn; checkbox `Chế độ diễn tập (SIMULATION / CAP Exercise)`.
     - **4 nút hành động:** **`Phát cảnh báo (PUBLISH)`** (đỏ `#dc2626`) · **`Cập nhật (UPDATE)`** (cam `#d97706`) · **`Báo an toàn (ALL-CLEAR)`** (xanh lá `#16a34a`, tự chạy lệnh kép ADR 0002) · **`Hủy (CANCEL)`** (xám `#475569`).
     - Khối phải (**Safety Roll-Call**): nút `Làm mới điểm danh`, bộ đếm `Mục tiêu` / `Máy đã nhận` / `Người xác nhận` / `Thất bại`, và danh sách đích danh phòng/thiết bị chưa bấm `ACK_USER`.
     > 📌 **Lưu ý quan trọng khi vận hành sau Escalate:** Khi bấm `Escalate 1 chạm` từ tab SOS, form sẽ tự điền đúng khu vực phát SOS (ví dụ `F05-A`). Nếu muốn phát sơ tán cho **cả tầng 5**, hãy chọn lại mục **`— Toàn tầng —`** ở dropdown `Khu vực` trước khi bấm `Phát cảnh báo (PUBLISH)`.
  2. **Tab `2. Báo cáo SOS (0)`** *(số lượng tự động tăng khi có `SOS Report` mới)*:
     - Hiển thị danh sách SOS kèm mã thiết bị, vị trí lấy từ phiên TLS (không tin vị trí client tự gửi), loại sự cố, ghi chú và thời gian.
     - Nút **`⚡ Xác minh & Phát cảnh báo ngay (Escalate 1 chạm)`** (`#dc2626`, nạp sẵn `CRITICAL`/`FIRE` và tự chuyển sang Tab 1) và nút **`Làm mới SOS`**.
  3. **Tab `3. Quản trị hệ thống (Admin)`** *(chỉ kích hoạt khi tài khoản là `SYSTEM_ADMIN`)*:
     - Nút `Làm mới toàn bộ Admin`.
     - **Người dùng & Quyền:** nút `Khóa / Mở tài khoản đang chọn`, dropdown tầng `(Toàn tòa nhà)` + `1`..`10`, nút `Cấp quyền PUBLISH`, nút `Thu hồi grant đang chọn`.
     - **Thiết bị:** nút `+ Đăng ký thiết bị mới (cấp mật khẩu riêng)` (bật hộp thoại hiển thị `oneTimeSecret` 1 lần kèm sẵn câu lệnh chạy client), nút `Bật / Khóa thiết bị đang chọn`, thanh tìm kiếm & lọc gồm ô `Tìm kiếm:`, dropdown `Lọc tầng:`, checkbox `Chỉ hiện thiết bị đang bật`, nút **`Lọc thiết bị`** / `Xóa lọc`, và dòng gợi ý cắt ngưỡng (**`150 / N`** trong ngân sách khung `64 KiB` của `ADMIN_QUERY`, tự đổi màu vàng khi danh sách vượt 150 thiết bị).
     - **Audit Trail:** nút `Lọc nhật ký` theo `Outcome` (`ALL`, `OK`, `FORBIDDEN`, `DENIED`, `FAILED`, `DUPLICATE`).

---

<a id="i-4-3-client-app"></a>
### I.4.3. Desktop JavaFX `ClientApp` (`Workstation Client`)

Khởi chạy (ví dụ máy trạm `F05-B — Văn phòng Kinh doanh`):
```bash
# macOS / Linux                                 # Windows PowerShell                              # Windows CMD
./run client DEV-A-F05-B-01 auto                .\run.cmd client DEV-A-F05-B-01 auto              run.cmd client DEV-A-F05-B-01 auto
```

- **Thanh trạng thái trên cùng:** hiện `Thiết bị: <CODE> (Tầng <n> · <zoneCode> · <zoneLabel>) → <host>:<port>`, huy hiệu `ONLINE` (xanh `#15803d`) / `CONNECTING`·`RECONNECTING` (cam `#d97706`) / `FAILED`·`STOPPED` (đỏ `#b91c1c`).
- **Thanh kênh nhanh Multicast Ed25519 (`239.10.10.10:9998`):** giữ cố định để quan sát khi demo, đếm riêng 4 chỉ số: **`signed hints`** (gói hợp lệ đã xác minh chữ ký), **`giả bị chặn`** (chữ ký sai/quá hạn/replay), **`khác tầng bỏ qua`** (lọc phạm vi chống bão `SYNC`), và **`SYNC đánh thức`** (chỉ tăng khi hint đến trước TLS push — lúc mạng bình thường TLS push tới trước nên số này thường là `0`, đúng vai trò dự phòng đánh thức). Các lỗi mạng tạm thời tách ra dòng `errorLabel` riêng.
- **Hero Alert Card (chọn tin chưa `ACK_USER` có `Priority Tier` cao nhất; kiểm tra `ALL_CLEAR` trước mức ưu tiên):**
  - `BÌNH THƯỜNG · KHÔNG CÓ CẢNH BÁO` (nền `#1e293b`, viền `#22c55e`)
  - `🚨 TỐI KHẨN CẤP · CRITICAL` (nền `#450a0a`, viền `#ef4444`, badge `#dc2626`)
  - `⚠ KHẨN CẤP · EMERGENCY` (nền `#431407`, viền `#f97316`, badge `#ea580c`)
  - `⚠ CẢNH BÁO · WARNING` (nền `#451a03`, viền `#f59e0b`, badge `#d97706`)
  - `ℹ THÔNG BÁO · INFO` (nền `#172554`, viền `#3b82f6`, badge `#2563eb`)
  - `✓ ĐÃ AN TOÀN · ALL-CLEAR` (nền `#14532d`, viền `#22c55e`, badge `#16a34a`)
  - Nút xác nhận lớn trên Hero Card: **`✓ XÁC NHẬN AN TOÀN / ĐÃ ĐỌC (GỬI ACK_USER)`** → sau khi bấm đổi thành `✓ BẠN ĐÃ XÁC NHẬN AN TOÀN (ACK_USER ĐÃ GHI)` (disabled `#334155`).
- **Popup cảnh báo không khóa giao diện (`Modality.NONE` — `PopupTracker` + `PopupActionController`):**
  - Không khóa cửa sổ chính nên nhân viên luôn bấm được nút SOS; chỉ mở tối đa 1 popup tái sử dụng tại một thời điểm; `PopupActionController` điều phối nút `ACK_USER` / `Để sau` và đóng cửa sổ tin cậy qua mọi chu kỳ (lần 1, 2, 3+ không bỏ sót hay bắn đôi `ACK_USER`); bỏ qua trùng `(alertId, revision)`.
  - **Bảo toàn mức ưu tiên (`KEEP_HIGHER_PRIORITY`):** một bản tin mức thấp hơn (hoặc khi chạy `SYNC`) **không bao giờ đè** popup mức cao đang mở; bản `ALERT_UPDATE` cùng `alertId` hoặc `ALL_CLEAR` sẽ cập nhật trực tiếp in-place; tự đóng khi bấm `Xác nhận an toàn (ACK_USER)` hoặc nhận `CANCEL_PUSH`. Có 2 nút: `Xác nhận an toàn (ACK_USER)` và `Để sau`.
- **Thanh đáy, Âm thanh & Tự nối lại HA:**
  - Hàng riêng phía trên thanh đáy hiển thị **đầy đủ `sosId` UUID** và trạng thái gửi SOS (không bị cắt ngắn trên màn hình nhỏ).
  - `✓ Xác nhận dòng đang chọn (ACK_USER)`
  - **`🆘 BÁO SỰ CỐ / SOS`:** mở hộp thoại `GỬI SOS NGAY` cho chọn 5 loại sự cố (`Phát hiện khói / cháy`, `Rò rỉ nước / sự cố kỹ thuật`, `Cúp điện / gián đoạn mạng`, `Sự cố an ninh / người lạ`, `Cần hỗ trợ y tế khẩn cấp`) + ô ghi chú.
  - `Đồng bộ ngay (SYNC)` và checkbox `Âm thanh cảnh báo` (phát âm báo thuần bằng **`javax.sound.sampled`** không gọi AWT, khắc phục hoàn toàn nguy cơ treo/deadlock UI trên Windows).
  - **Tự kết nối lại HA failover:** tự tái khám phá Standby HA khi Primary mất kết nối mà không mất cảnh báo.
- **Hộp thư SQLite cục bộ bền vững:** tệp `client-inbox-<DEVICE_CODE>.db` bật WAL + `synchronous=FULL`; luôn commit xuống đĩa **trước** khi trả `ACK_RECEIVED`. Nếu bấm `ACK_USER` lúc mất kết nối, bản ghi được lưu cục bộ và tự gửi bù ngay khi nối lại.

---

<a id="i-4-4-esp32"></a>
### I.4.4. Phần cứng ESP32-S3 Zone Beacon (`DEV-A-F05-A-02`)

Board **ESP32-S3 N16R8** (16 MB Flash, 8 MB PSRAM octal) chạy firmware C++/PlatformIO (`firmware/zone-beacon/`, `pio run` 0 lỗi, chiếm **RAM 17,9%** = `58.572 / 327.680 B`, **Flash 20,7%** = `1.358.911 / 6.553.600 B`), nói thẳng giao thức EBSP/2.0 qua TLS ghim **Internal Root CA (`certs/aegis-ca.crt`, `CN=AEGIS-BLD-A`)** và kiểm chặt `SERVER_HELLO` `nonce` & `serverId` (từ chối nếu thiếu/null) với `AegisServer`.

#### 1. Sơ đồ nối chân GPIO (`firmware/zone-beacon/include/pins.h`)

Mọi chân dùng nằm trên **hàng 1** của board (tránh `GPIO 35–37` của PSRAM octal và các chân strapping `0, 3, 45, 46` cho ngoại vi mới):

| Linh kiện | Chân ESP32-S3 | Cách đấu nối & Lưu ý bắt buộc |
|---|---|---|
| LED Đỏ / Vàng / Xanh lá | `GPIO 4` / `GPIO 5` / `GPIO 6` | Mỗi LED qua điện trở `220 Ω` xuống `GND`; mức `HIGH` = sáng |
| Nút nhấn `ACK` / `SOS` (12×12) | `GPIO 7` / `GPIO 18` | `INPUT_PULLUP`, nối xuống `GND`, nhấn = `LOW` |
| Nút dự phòng `BOOT` (trên board) | `GPIO 0` | Debounce `30 ms`: nhấn ngắn (`< 3s`) = `ACK`, giữ `≥ 3s` = `SOS` |
| **Còi chủ động 2316 (3–24 V)** qua transistor **S8050** | **`GPIO 15`** + nguồn **`3V3`** | Nhìn mặt phẳng S8050 từ trái sang phải `E–B–C`: `GPIO 15` → `1 kΩ` → **`B`**; **`E`** → `GND`; **`C`** → cực `−` còi; **cực `+` còi → `3V3`** |
| TFT 2.4" ILI9341 + Cảm ứng XPT2046 (SPI2 chung) | `SCK=12`, `MOSI=11`, `MISO=13`, `TFT_CS=10`, `DC=9`, `RST=8`, `TOUCH_CS=16`, `TOUCH_IRQ=17` | `VCC` và đèn nền `LED` nối **`3V3`** |
| RGB WS2812 onboard | `GPIO 48` & `GPIO 38` | Firmware lái đồng thời cả `PIN_RGB_A (48)` và `PIN_RGB_B (38)` |

> ⚠️ **BẮT BUỘC NỐI CÒI VÀO `3V3`, KHÔNG DÙNG `5V`:** Khi cấp nguồn ESP32-S3 qua cổng USB nhãn **COM** (chip CH343), chân `5V` trên board **không ra điện** (đã kiểm chứng thực tế bằng LED thử). Còi chủ động 2316 hoạt động dải `3–24 V` nên đấu cực `+` vào **`3V3`** kêu đúng nhịp, ổn định (âm lượng hơi êm hơn 5 V một chút — phù hợp phòng học).

#### 2. Thao tác vật lý (ACK, Cảm ứng, SOS 3 giây & BOOT dự phòng)

- **Xác nhận (`ACK_USER`):** nhấn ngắn nút **`ACK` (`GPIO 7`)** hoặc chạm vào vùng đáy xanh `CHAM DE XAC NHAN` (`y >= 274`, cần hiệu chỉnh 1 lần bằng `firmware/hw-test` môi trường `buoc7-man-hinh` lưu NVS `hwtest/touchcal`) → bíp `80 ms`, LED xanh sáng `1 s`, RGB trắng `300 ms`, ghi flash LittleFS + gửi `ACK_USER` và **tắt còi ngay**.
- **Báo khẩn (`DEVICE_SOS`):** giữ nút **`SOS` (`GPIO 18`)** liên tục **3 giây** (`LONG_PRESS_MS = 3000`) → trong lúc giữ LED đỏ sáng đứng + thanh đỏ `GIU NUT SOS...`; đủ 3 s hiện `DA KICH HOAT SOS`, còi kêu 5 bíp (`120/120 ms`), gửi `DEVICE_SOS` (`"button held 3s"`), dải cam `DANG GUI SOS...` (thử lại mỗi 5 s nếu chưa được server xác nhận) → khi server xác nhận hiện dải đỏ `DA GUI SOS` (3 s) + 1 tiếng còi dài `400 ms`.
- **Nút dự phòng `BOOT` (`GPIO 0`):** nhấn ngắn `< 3 s` = ACK; giữ `≥ 3 s` = SOS (cứu cánh ngay lập tức nếu lỏng dây nút breadboard).

#### 3. Bảng màu màn hình TFT (ASCII không dấu), 3 LED rời, RGB & Nhịp còi

| Trạng thái / Mức | Màn hình TFT (ASCII) | LED rời (trước → sau ACK) | RGB onboard (trước → sau ACK) | Nhịp còi (trước → sau ACK) |
|---|---|---|---|---|
| **`CRITICAL`** (rank 4) | Đỏ `RGB(200,0,0)` · `KHAN CAP - CRITICAL` | Đỏ nháy `120 ms` → Đỏ đứng | `(60,0,0)` nháy `120 ms` → `(10,0,0)` đứng | **5 tiếng** (`120/120 ms`, lặp `3000 ms`) → **Tắt** |
| **`EMERGENCY`** (rank 3) | Cam đỏ `RGB(220,70,0)` · `KHAN CAP` | Đỏ nháy `200 ms` → Đỏ đứng | `(60,0,0)` nháy `200 ms` → `(10,0,0)` đứng | **3 tiếng** (`220/220 ms`, lặp `3000 ms`) → **Tắt** |
| **`WARNING`** (rank 2) | Vàng `RGB(240,190,0)` chữ đen · `CANH BAO` | Vàng nháy `400 ms` → Vàng đứng | `(45,25,0)` nháy `400 ms` → `(7,4,0)` đứng | **2 tiếng** (`400/400 ms`, lặp `8000 ms`) → **Tắt** |
| **`INFO`** (rank 1) | Xanh dương `RGB(0,100,200)` · `THONG TIN` | Vàng nháy `800 ms` → Vàng đứng | `(45,25,0)` nháy `800 ms` → `(7,4,0)` đứng | **1 tiếng** (`150 ms`, không lặp) → **Tắt** |
| **`ALL_CLEAR`** | Header xanh `RGB(0,115,45)` `AEGIS - DA AN TOAN`, nền `RGB(0,36,16)`, banner `ALL CLEAR` / `DA AN TOAN` | **Xanh lá sáng đứng** | Xanh lá `(0,55,0)` → `(0,18,0)` | **2 bíp ngắn** (`70 ms` on / `90 ms` off, không lặp) → **Tắt** |
| `Booting` | Xám `Khoi dong` | Vàng đứng | Trắng | 1 bíp `100 ms` |
| `WifiConnecting` | Xanh dương `Dang noi WiFi` | Vàng nháy `250 ms` | Xanh dương nháy `250 ms` | Tắt |
| `Discovering` / `TlsConnecting` | Xanh ngọc `Tim may chu` / `Ket noi an toan` | Vàng nháy `500 ms` / `150 ms` | Cyan nháy `500 ms` / `150 ms` | Tắt |
| **`Online`** (chờ) | Xanh lá `TRUC TUYEN` + `Khong co canh bao` + `zoneLabel`/`zoneCode` | Xanh lá sáng đứng | Xanh lá mờ nháy nhịp tim `120 ms / 3 s` | Tắt |
| `WifiFailed` | Tím `MAT WIFI` | Đỏ nháy `1000 ms` | Tím nháy `1000 ms` (thử lại mỗi `10 s`) | Tắt |
| `AuthFailed` / `BadCert` | Tím `SAI THONG TIN` | Đỏ nháy nhanh `200 ms` | Tím nháy `200 ms` (**tự dò lại sau `30 s`**, không bao giờ hạ `setInsecure()`) | Tắt |

#### 4. Cấu hình `secrets.h`, Nhúng chứng chỉ, Nạp PlatformIO & Chạy 100% LAN Offline

1. **Tạo `include/secrets.h`** (chỉ lưu cục bộ, đã `.gitignore`, không bao giờ commit):
   ```bash
   cd firmware/zone-beacon
   cp include/secrets.example.h include/secrets.h
   ```
   Điền vào `include/secrets.h`: tên & mật khẩu Wi-Fi **2.4 GHz** (ESP32-S3 không hỗ trợ 5 GHz và không qua được trang đăng nhập captive portal), `AEGIS_DEVICE_CODE` (mặc định demo `"DEV-A-F05-A-02"`), `AEGIS_DEVICE_SECRET` (`"device-demo-secret"`), và tùy chọn dự phòng IP tĩnh khi mạng trường chặn UDP broadcast `:9999`:
   ```c
   #define AEGIS_FALLBACK_HOST "<IPv4-LAN-cua-MacBook>"
   #define AEGIS_FALLBACK_PORT 9443
   ```
   *(Firmware dùng `AEGIS_FALLBACK_HOST` tự động sau 3 lần UDP discovery thất bại.)*
2. **Nhúng Internal Root CA cho ESP32-S3** (`gen_server_cert_h.py` mặc định chọn `../../certs/aegis-ca.crt` với `CN=AEGIS-BLD-A` để ESP32 tin cậy cả Primary lẫn Standby HA; chạy lại mỗi khi tái tạo CA):
   ```bash
   python3 tools/gen_server_cert_h.py ../../certs/aegis-ca.crt   # hoặc bỏ tham số để tự chọn aegis-ca.crt
   ```
3. **Nạp firmware & xem Serial Monitor** (cắm cáp vào cổng USB có nhãn **COM** — chip CH343):
   ```bash
   # Nạp firmware (chọn đúng cổng COM trên Windows hoặc /dev/cu.usbmodem* trên macOS)
   python -m platformio run -e zone-beacon -t upload --upload-port COM4
   # (hoặc: pio run -e zone-beacon -t upload)

   # Xem nhật ký thời gian thực (115200 baud)
   python -m platformio device monitor -b 115200
   ```
4. **Cơ chế hoạt động 100% LAN Offline (không cần Internet NTP):**
   - `clockBegin()` chờ NTP tối đa `4500 ms`; nếu mất Internet sẽ gọi `clockSeedFromBuild()` lấy mốc thời gian biên dịch (`__DATE__`/`__TIME__ + 14h`) để mbedTLS xác minh hạn chứng chỉ TLS được ghim (không dùng `setInsecure()`).
   - Ngay khi bắt tay xong và nhận `SERVER_HELLO`, firmware kiểm chặt trường `nonce` và `serverId` (bắt buộc tồn tại chuỗi hợp lệ và khớp tuyệt đối, thiếu/null lập tức đóng kết nối trả `LinkResult::BadCert`), sau đó gọi `clockSyncFromIsoUtc(serverTime)` đồng bộ chuẩn giờ UTC từ server → kết hợp `WiFi.setSleep(false)` (đặt trong `main.cpp` → `startWifi()`) giúp `hint_listener.cpp` (nhóm `239.10.10.10:9998`) xác minh chữ ký Ed25519 (cửa sổ lệch `≤ 30 s`, anti-replay `16` tag) và lọc theo `floorNumber`/`zoneCode` hoạt động chính xác 100% không cần Internet. Khi Primary sập, firmware tự tái khám phá Standby HA qua UDP `:9999` sau 2 lỗi TLS (`TLS_FAILS_BEFORE_REDISCOVER = 2`) và xác minh chứng chỉ lá riêng của Standby qua cùng Internal Root CA `aegis-ca.crt` (đo sống `3,63 s` về `ONLINE`).
   - *Lưu ý router Wi-Fi:* nếu router bật `IGMP Snooping`, gói multicast có thể không vượt được sang Wi-Fi (khi tắt sang `Multicast Mode = Disable`, thực nghiệm H12 đạt **50/50 gói**); ngay cả khi mạng chặn multicast, cảnh báo vẫn tới đủ 100% qua TLS push.

#### 5. Hộp thư bền vững LittleFS & Bằng chứng kiểm chứng phần cứng thật **12/12 `H01–H12` + Active-Standby HA Failover**

- Firmware lưu tối đa **16 cảnh báo** trong `/inbox.json` bằng ghi nguyên tử (`/inbox.tmp` → `LittleFS.rename()`) cùng `/seen.txt` (`64` mục), luôn **commit flash xong mới gửi `ACK_RECEIVED`**.
- **Kết quả kiểm chứng sống trọn vẹn trên ESP32-S3 thật (`docs/evidence/hardware/2026-12-25-tier2-zone-beacon.md` + `2026-12-22-zone-beacon.md`):**
  - **12/12 bài thử phần cứng `H01–H12` PASS** (đủ `CRITICAL`/`EMERGENCY`/`WARNING`/`INFO`/`ALL_CLEAR`, ACK nút & cảm ứng, SOS 3s, hủy cảnh báo, ACK lúc offline gửi bù, multicast Ed25519 50/50 gói).
  - **`EMERGENCY` (`GAS_LEAK`):** phát qua Bearer `/api/operator/login` → LittleFS + `ACK_RECEIVED` trong **`232,4 ms`** (DB latency).
  - **`Auto-Expiry` (`expiresAt` TTL 15 s):** server quét `ALERT_EXPIRED` sau **`+867,8 ms`**, đẩy `CANCEL_PUSH`, ESP32 ghi hủy & trả `ACK_CANCEL` trong **`200,5 ms`**.
  - **`H10` (mất điện / hard-reset LittleFS hoàn toàn offline — ĐÃ KIỂM CHỨNG PASS):** phát `CRITICAL` (`236,9 ms`) → tắt hẳn Primary (`:9443` đóng) → hard-reset (`rst:0x1 POWERON`) → firmware in **`[inbox] loaded 15 alert(s) from flash` trước khi nối Wi-Fi `3,26 s`** (không có server nào chạy); sau khi bật lại Primary, `SYNC_REQUEST` → `SYNC_RESULT: 0 active` và `POST /api/cancel` in `[alert] CANCELLED ...` xác nhận tin vẫn `ACTIVE` trong flash; chuỗi audit Test A **`20/20 VALID`**.
  - **Active-Standby HA `kill -9` Failover vật lý PASS:** `kill -9` Primary → Standby thăng cấp `UP/PROMOTED` (`:19443`) trong **`2.910,4 ms`** → ESP32 khám phá Standby qua UDP `:9999` sau **`3.052,4 ms`**, xác minh leaf cert riêng của Standby (`aegis-standby.p12`) qua cùng Internal Root CA (`aegis-ca.crt`) trong **`282 ms`**, trở lại **`ONLINE` trong `3.630,7 ms`** và xong **`SYNC_RESULT` trong `3.834,2 ms`** (**0 cảnh báo mất**, Alert #1 giữ nguyên `ACTIVE`, `ALL_CLEAR` tắt còi trong **`419,8 ms`**, chuỗi audit **`14/14 VALID`** liền mạch Primary→`RECOVERY`→`HA_PROMOTED`→Standby, `./run archive` & `./run rmi` đều `rc=0`).
- **Quy trình tái diễn nhanh `H10` trực tiếp (nếu Hội đồng muốn xem tận mắt rút/cắm USB):**
  1. Phát 1 cảnh báo `CRITICAL` hoặc `WARNING` tới `F05-A` → chờ màn hình ESP32 hiện cảnh báo và server ghi nhận `ACK_RECEIVED`.
  2. **Rút đột ngột cáp USB** khỏi cổng **COM** để ngắt điện hoàn toàn board (có thể dừng server trước).
  3. Cắm lại cáp USB và mở Serial Monitor (`115200 baud`): quan sát `[inbox] loaded N alert(s) from flash` trước khi nối Wi-Fi, màn hình TFT khôi phục nguyên vẹn nội dung cảnh báo mà không hỏng JSON.

---

<a id="i-4-5-chuan-mo-cli"></a>
### I.4.5. Chuẩn mở CAP 1.2, Prometheus, Java Bridge `:9445`, RMI `:9446` & CLI / Kiểm thử

#### 1. HTTP Chuẩn mở & Giám sát (`HttpApiServer` — `http://localhost:9447`, chỉ `GET`/`HEAD`)

| Endpoint | Content-Type | Mô tả |
|---|---|---|
| `GET /cap/active` | `application/atom+xml` | Feed Atom 1.0 liệt kê các cảnh báo `ACTIVE` kèm liên kết sang `/cap/{alertId}.xml`. |
| `GET /cap/{alertId}.xml` | `application/cap+xml` | Bản tin chuẩn **OASIS CAP 1.2** (đã validate bằng `CAP-v1.2.xsd` chính thức) kèm chữ ký số **W3C Enveloped XML-DSig (`RSA-SHA256`, duy nhất `[Transform.ENVELOPED]`)**: `status=Exercise\|Actual`, `msgType=Alert\|Update\|Cancel`, `<references>`, `<responseType>` (`AllClear`/`Evacuate`/`Shelter`/`Prepare`), `<parameter>AEGIS-PRIORITY</parameter>`. |
| `GET /metrics` | `text/plain; version=0.0.4` | **Prometheus:** 8 counter (`aegis_alerts_published_total`, `aegis_ack_received_total`, `aegis_ack_user_total`, `aegis_delivery_retries_total`, `aegis_deliveries_failed_total`, `aegis_slow_client_drops_total`, `aegis_slow_client_disconnects_total`, `aegis_multicast_hints_sent_total`), 2 gauge (`aegis_devices_online`, `aegis_sessions_open`), 1 summary (`aegis_delivery_latency_ms{quantile="0.50\|0.95\|0.99"}`). |
| `GET /healthz` | `application/json` | `200 {"status":"UP","role":"PRIMARY|PROMOTED","db":true,"haEpoch":1}` (hoặc `"status":"STANDBY"` kèm `"lastSyncAt"` trên node dự phòng, `503` khi lỗi DB). |

#### 2. Java Web Bridge (`WebBridgeServer` — `http://127.0.0.1:9445`, chỉ loopback)

Mọi yêu cầu `POST` đều kiểm tra `Origin` theo allowlist `:5173`, giới hạn body `64 KiB`, xóa sạch secret/Argon2 khỏi thông báo lỗi, và ánh xạ mã lỗi EBSP sang HTTP (`FORBIDDEN→403`, `NOT_FOUND→404`, `CONFLICT→409`, `BAD_REQUEST/BAD_PAYLOAD/NO_TARGETS→400`, `RATE_LIMITED→429`, `AuthFailure→401/429`).

| Nhóm | Yêu cầu xác thực | Endpoints |
|---|---|---|
| **Công khai (loopback)** | Không | `GET /api/health` (`ok`, `"mode": "java-ebsp-bridge"`, `tlsPort`, `tlsOpen`, `bridgePort`, `fleetCount`, `haRole`, `haEpoch`, `dbDialect`, `wsTls`, `mtlsRequired`, `auditHeadHash`), `GET /api/fleet/stats`, `GET /api/templates` (`buildingId, templates, floors, zones`) |
| **Admin (`SYSTEM_ADMIN`)** | `POST /api/admin/login` trả **Bearer token** (24B Base64URL, TTL `30m`, cap `32` phiên, janitor `60s`) | `POST /api/admin/login`, `POST /api/admin/logout` (thiếu token → `401`, đóng ngay socket TLS), `GET /api/admin/overview`, `/api/admin/users`, `/api/admin/grants`, `/api/admin/devices?onlyEnabled=&limit=1..500&query=&floor=`, `/api/admin/audit?limit=1..300&action=&outcome=`; `POST /api/admin/grants/approve`, `/grants/revoke`, `/devices/enroll`, `/devices/toggle`, `/users/toggle` |
| **Fleet (`JavaFleetManager`)** | **Bắt buộc auth** (`Authorization: Bearer <admin-token>` HOẶC `{username, password}` role Operator; `EMPLOYEE`/`DEVICE` → `403`, thiếu auth → `401`) | `POST /api/fleet/start` (`{count: 1..200 (20), silentFloor: 0..10 (0)}`), `POST /api/fleet/stop` |
| **Operator** | **`POST /api/operator/login`** trả **Bearer token lưu RAM** (zero `localStorage`, TTL `30m`, cap `32`, `Authorization: Bearer` không phân biệt hoa/thường; `password` bị lược khỏi payload lệnh) | `POST /api/operator/login`, `POST /api/operator/logout`, `POST /api/publish` (`silent: true` tự gọi fleet), `POST /api/update`, `POST /api/cancel`, `POST /api/all-clear`, `POST /api/alert-status` |
| **Audit Verify** | Bearer Admin token (`SYSTEM_ADMIN`) | `GET /api/admin/audit/verify` — gọi `AuditRepo.verifyChain()`, trả `{valid, totalRows, chainedRows, legacyUnchainedRows, headHash, firstBrokenSeq, firstBrokenId, reason}` hiển thị ngay trên tab Admin |

#### 3. TLS Java RMI Bài 9 (`:9446`) & TLS `AlertArchive` Bài 6 (`:9449`)

```bash
# Bài 9 — TLS RMI (rmi+tls://127.0.0.1:9446/EbsStats, JEP 290 server+registry+client, hỗ trợ --help)
./run rmi                                                      # mặc định dùng certs/aegis-truststore.p12
./run rmi --client-keystore certs/client-dev01.p12 --client-keypass aegis-demo   # khi server bật --require-mtls

# Bài 6 — TLS AlertArchive (127.0.0.1:9449, bounded virtual threads + JEP 290; ép loopback + needClientAuth khi --require-mtls)
./run archive --port 9449 --out /tmp/aegis-archive.json
./run archive --client-keystore certs/client-dev01.p12 --client-keypass aegis-demo
```

#### 4. Bộ 695/695 test tự động & Công cụ CLI

```bash
# 1. OperatorCli (100% Java TLS :9443, HTTPS SAN + kiểm chặt SERVER_HELLO nonce/serverId)
export AEGIS_PASSWORD=admin-demo-secret
./run operator publish --user admin --floor 5 --zone A --title "Diễn tập cháy" --text "Mô phỏng" --priority CRITICAL --category FIRE_DRILL
./run operator status <ALERT_ID> --user admin
./run operator cancel <ALERT_ID> --user admin --reason "Ket thuc dien tap"

# 2. Kiểm định chuỗi băm SHA-256 kiểm toán (SQLite hoặc PostgreSQL; hỗ trợ --help exit 0)
./run verify-audit --db aegis.db

# 3. Benchmark Multicast + TLS SYNC Pull (Scoped 10% kèm baseline TCP_SCOPED_FANOUT vs Full 100%, 16 subs x 100 msgs)
LAB=(mvn -q -pl aegis-network-lab compile exec:java -Dexec.mainClass=aegis.networklab.LabMain)
"${LAB[@]}" -Dexec.args="bench --subscribers 16 --messages 100 --payload-bytes 512 --target-ratio 0.10"
"${LAB[@]}" -Dexec.args="bench --subscribers 16 --messages 100 --payload-bytes 512 --target-ratio 1.00"

# 4. Chạy lại toàn bộ 695/695 test tự động (609 Java / 85 XML + 61 Dashboard + 25 Python) + ESP32-S3
mvn -B -ntp verify
(cd aegis-dashboard && npm test && npm run build)
pytest -v scripts/test-task2.py scripts/test-admin-bridge.py
(cd firmware/zone-beacon && pio run)
```

---

<a id="i-4-6-tier2-ops"></a>
### I.4.6. Hướng dẫn vận hành Tier-2 (PKI/mTLS · Active-Standby HA · `verify-audit` · `--ws-tls` · PostgreSQL · Eco GPU)

#### 1. Sinh Internal Root CA, Chứng chỉ Standby & Client mTLS
```bash
# Sinh CA gốc (aegis-ca.p12/.crt) + Primary (CN=AEGIS-BLD-A, eku=serverAuth,clientAuth) + aegis-truststore.p12
bash scripts/gen-server-cert.sh certs aegis-demo --force
# Sinh cert cho node HA Standby (eku=serverAuth,clientAuth)
bash scripts/gen-server-cert.sh certs aegis-demo --node standby
# Sinh cert client mTLS (chỉ eku=clientAuth — bị từ chối nếu dùng làm server)
bash scripts/gen-server-cert.sh certs aegis-demo --client-cert dev01
```
*(Nếu chạy cụm Docker `docker-compose.yml --profile cluster`, thêm `--extra-san dns:node1` ở lệnh 1 và `--extra-san dns:node2` ở lệnh 2.)*

#### 2. Kịch bản Demo sống Active-Standby HA 2 tiến trình (`kill -9` Failover trong ~2 giây)
```bash
# Cửa sổ 1 — Primary HA (:9448), tự tạo aegis.db & mở 3D Twin (:5173)
./run ha-primary --ha-failover-ms 2000

# Cửa sổ 2 — Standby HA cùng máy (đổi cổng +100 để tránh trùng), đồng bộ snapshot VACUUM INTO vào aegis-standby.db
./run ha-standby 127.0.0.1:9448 \
  --tls-port 9543 --ws-port 9544 --bridge-port 9545 --rmi-port 9546 --http-port 9547 --archive-port 9549 \
  --ha-failover-ms 2000 --keystore certs/aegis-standby.p12

# Kiểm tra Standby đang ở trạng thái STANDBY và đã sync snapshot:
curl -s http://127.0.0.1:9547/healthz   # {"status":"STANDBY", ...}

# Phát 1 cảnh báo trên Primary, sau đó mô phỏng sập nguồn đột ngột (kill -9):
kill -9 $(lsof -tiTCP:9443 -sTCP:LISTEN)

# Sau ~2 giây (đo thật: 1,99 s thường / 2,39 s dưới --require-mtls / 3,63 s trên ESP32-S3 thật):
curl -s http://127.0.0.1:9547/healthz   # {"status":"UP","role":"PROMOTED","db":true,"haEpoch":2}
./run verify-audit --db aegis-standby.db   # VALID (exit 0) — có HA_PROMOTED {epoch, previousPrimary, recoveredDeliveries} nối tiếp chuỗi băm!
```
*(Chống split-brain: `haEpoch` tăng đơn điệu `1→2→3` lưu bền vững trong `HA_PROMOTED`, từ chối heartbeat/auth epoch cũ từ Primary quay lại; ở chế độ Hybrid PostgreSQL, keeper `Connection` chuyên biệt giữ `SELECT pg_try_advisory_lock(hashtext('aegis_ha_leader:' || ?))` với `tcpKeepAlive=true` chặn tuyệt đối chạy song song 2 leader.)*

#### 3. Demo phát hiện giả mạo chuỗi băm kiểm toán (`./run verify-audit`)
```bash
# Bước 1 — Kiểm tra DB hợp lệ (exit 0, hiển thị totalRows / chainedRows / headHash)
./run verify-audit --db aegis.db

# Bước 2 — Tạo bản sao bị giả mạo (gỡ trigger 003 và sửa 1 ký tự ở seq_no=2)
cp aegis.db /tmp/aegis-tampered.db
sqlite3 /tmp/aegis-tampered.db "DROP TRIGGER audit_events_no_update; UPDATE audit_events SET outcome='FAKE' WHERE seq_no=2;"

# Bước 3 — Xác minh phát hiện chính xác dòng bị sửa (exit 1, báo first broken seq=2, entry_hash mismatch)
./run verify-audit --db /tmp/aegis-tampered.db
rm -f /tmp/aegis-tampered.db
```
*(Trên Web Dashboard, vào tab **Admin** → bấm nút **Verify Audit Chain** gọi `GET /api/admin/audit/verify` để kiểm định trực quan không cần terminal.)*

#### 4. Bật `--ws-tls` (`wss://`), `--require-mtls` & Enterprise Hybrid PostgreSQL
```bash
# WebSocket mã hóa TLS (wss://localhost:9444):
# Trước khi mở trình duyệt, tin cậy certs/aegis-ca.crt (macOS Keychain / Chrome Settings) rồi mở URL script in ra:
./run --ws-tls
# URL: http://localhost:5173/?ws=wss://localhost:9444

# Bật Mutual TLS bắt buộc trên :9443, HA :9448, RMI :9446 và AlertArchive :9449 (ép loopback + needClientAuth):
./run --require-mtls
AEGIS_CLIENT_KEYSTORE=certs/client-dev01.p12 AEGIS_CLIENT_KEYPASS=aegis-demo ./run rmi
AEGIS_CLIENT_KEYSTORE=certs/client-dev01.p12 AEGIS_CLIENT_KEYPASS=aegis-demo ./run archive
AEGIS_CLIENT_KEYSTORE=certs/client-dev01.p12 AEGIS_CLIENT_KEYPASS=aegis-demo ./run client DEV-A-F05-B-01 127.0.0.1

# Chế độ Enterprise Hybrid (PostgreSQL 17/18 + HikariCP, tự chạy db/pg/001..004 đúng 26 bảng):
# Cách A (Native PostgreSQL trên host):
AEGIS_PG_URL=jdbc:postgresql://127.0.0.1:5432/aegis AEGIS_PG_USER=aegis AEGIS_PG_PASS=aegis ./run postgres
# Cách B (Docker Compose TÙY CHỌN — chỉ chạy Postgres hoặc cả cụm 2 node HA):
docker compose up -d postgres && ./run postgres
# Hoặc cả cụm 2 node (nhớ sinh cert kèm --extra-san dns:node1 và --extra-san dns:node2):
docker compose --profile cluster up
```

#### 5. Công tắc **Eco GPU** trên Bản sao số 3D (Dashboard `:5173`)
- Nút **`Eco GPU`** trên thanh HUD của 3D Digital Twin **mặc định BẬT** (lưu tùy chọn trong `localStorage`, giải quyết hoàn toàn hiện tượng nóng GPU/quạt lớn khi mở 3D lâu trên MacBook):
  - **Tab bị ẩn:** `0 FPS` (dừng hẳn vòng vẽ, giữ `dt <= 0.1 s` khi quay lại tab để không giật khung).
  - **Đang mở panel phụ (Timeline / Chaos / Operator / Admin):** `2 FPS`.
  - **Đang xem 3D tĩnh (không alert active):** `10 FPS`, giới hạn `pixelRatio ≤ 1.5`.
  - **Có alert active hoặc đang xoay/zoom/replay:** tự tăng mượt lên `30 FPS`.
  - **Tắt Eco GPU:** chạy tối đa `60 FPS` (`pixelRatio ≤ 2.0`) khi cần trình diễn mượt tối đa trên màn chiếu.

---

<a id="i-5-troubleshooting"></a>
## I.5. Bảng xử lý sự cố thực chiến (Troubleshooting)

| # | Triệu chứng gặp phải | Nguyên nhân gốc | Cách khắc phục ngay |
|---:|---|---|---|
| 1 | PowerShell báo lỗi **`run.cmd is not recognized as the name of a cmdlet...`** | PowerShell không thực thi file trong thư mục hiện tại nếu thiếu tiền tố `.\`. | Gõ **`.\run.cmd ...`** (ví dụ `.\run.cmd operator-ui auto`), hoặc chuyển sang **CMD** gõ `run.cmd ...`. |
| 2 | **Còi ESP32-S3 không kêu** khi có cảnh báo | (a) Cảnh báo đã được bấm `ACK_USER` (còi tự tắt sau ACK); (b) Đang ở `ALL_CLEAR` (chỉ kêu 2 bíp rất ngắn `70 ms`); (c) Đấu nhầm cực `+` còi vào chân **`5V`** (không ra điện qua cổng COM) hoặc lỏng `GPIO 15` / 1 kΩ / S8050. | Kiểm tra trạng thái trên TFT; kiểm tra cực `+` còi phải nối **`3V3`**, `GPIO 15` → `1 kΩ` → chân giữa **`B`** của S8050 (`E–B–C`), `E` xuống `GND`, `C` nối cực `−` còi. |
| 3 | **GPU MacBook nóng, quạt kêu lớn** khi chiếu 3D lâu | Dựng hình Three.js 60 FPS liên tục khi tắt Eco GPU. | **Bật nút `Eco GPU` trên thanh HUD 3D** (mặc định BẬT: 0 FPS khi ẩn tab, 2 FPS khi mở panel, 10 FPS khi tĩnh, tự tăng 30 FPS khi có alert/tương tác, `pixelRatio ≤ 1.5`). |
| 4 | ESP32 báo **`MAT WIFI` (`WIFI_FAILED`, status 6)** hoặc không tự tìm được server (`auto` treo) | (a) Mạng Wi-Fi 5 GHz (ESP32 chỉ dùng **2.4 GHz**) hoặc có captive portal trường học; (b) Wi-Fi chặn UDP broadcast `:9999` / multicast `:9998`; (c) Router bật **IGMP Snooping** chặn multicast. | Dùng **hotspot điện thoại 2.4 GHz** (iPhone bật *Tối đa hóa khả năng tương thích*). Nếu chặn broadcast: đặt `AEGIS_FALLBACK_HOST` trong `secrets.h` (ESP32) và thay `auto` bằng `<IP-Mac>` trên Windows. Nếu mất multicast: tắt IGMP Snooping (`Multicast Mode = Disable`) hoặc cứ demo bình thường vì TLS push vẫn giao đủ 100%. |
| 5 | ESP32 hiện **`SAI THONG TIN` (`AuthFailed` / `BadCert`)** | (a) Board bật trước server hoặc vừa chạy `./run demo reset`; (b) Internal Root CA `certs/aegis-ca.crt` mới sinh lại nhưng chưa nhúng lại vào firmware, hoặc `SERVER_HELLO` thiếu/lệch `nonce`/`serverId`. | Với (a): chờ board tự dò lại sau **30 giây** hoặc nhấn nút **RST** trên board sau khi Mac báo `READY`. Với (b): chạy lại `python tools/gen_server_cert_h.py ../../certs/aegis-ca.crt` (luôn nhúng **Internal Root CA**, không nhúng leaf cert đơn lẻ) và nạp lại firmware. |
| 6 | Windows `OperatorApp` / `ClientApp` không nối được MacBook dù cùng Wi-Fi | **Windows Defender Firewall** chặn `java.exe` hoặc thiếu tệp `certs/aegis-truststore.p12` đồng bộ từ MacBook. | Cho phép `java.exe` trên **Private networks**; chép đúng `certs/aegis-truststore.p12` từ Mac sang Windows (nếu dùng `--require-mtls`, chép thêm `certs/client-*.p12`); kiểm tra `ping <IP-Mac>`. |
| 7 | Máy có **nhiều card mạng** (VMware, VirtualBox, Radmin VPN, Tailscale, Docker, Linux `br-`/`veth`/`virbr`) khiến `auto` nhận sai IP hoặc multicast rớt | Server chọn nhầm giao diện mạng quảng bá hoặc chạy multicast qua overlay L3 (Tailscale không định tuyến multicast `TTL=1`). | `detectLanAddress()` đã tự lọc `utun`/`tailscale`/`vmnet`/`docker`/`br-`/`veth`/`virbr`/`podman`/`cni`/`flannel`; nếu vẫn lệch, truyền tường minh `--advertise-host <IP-LAN>` và `--multicast-if <iface>` (ví dụ `en0`). |
| 8 | Báo lỗi **`cp.txt` chưa sinh**, **`NoClassDefFoundError`** hoặc lỗi đường dẫn khi mở app | Chạy `./run rmi` trước khi chạy `./run`, hoặc jar trong `~/.m2` cũ hơn mã nguồn, hoặc đường dẫn repo chứa dấu cách. | Di chuyển repo về đường dẫn không dấu cách (vd `C:\code\aegis-ebs`); chạy `./run --build` (hoặc `.\run.cmd operator-ui --build`). |
| 9 | Lỗi **cổng `9443` / `5173` / `9445` đang bị chiếm** hoặc `./run demo reset` từ chối chạy | Còn phiên `./run` cũ chạy ngầm ở terminal khác. | Dừng phiên cũ bằng `Ctrl+C`, hoặc kiểm tra tiến trình chiếm cổng: macOS `lsof -i :9443`, Windows `netstat -ano \| findstr 9443` rồi `taskkill /PID <pid> /F`. |
| 10 | `ClientApp` Windows vẫn hiện cảnh báo cũ từ buổi tập hôm trước | Hộp thư SQLite cục bộ `client-inbox-DEV-A-F05-B-01.db*` trên Windows chưa được xóa. | Tắt `ClientApp`, xóa các tệp `client-inbox-DEV-A-F05-B-01.db*` ở gốc repo Windows rồi mở lại sau khi MacBook đã `./run demo reset`. |
| 11 | **Mất Internet** tại phòng thi khiến Maven đứng tải dependency | Chạy lệnh có build mà thiếu cờ offline của Maven. | Pre-build ở nhà trước (`T-24h`). Tại phòng thi dùng `MAVEN_ARGS=-o ./run` trên Mac và `.\run.cmd ... --no-build` trên Windows. |

---

<a id="phan-2"></a>
# PHẦN II — KỊCH BẢN THUYẾT TRÌNH & DEMO BẢO VỆ 12,0 PHÚT (2 MÁY + ESP32-S3)

> **Cấu trúc thời lượng duy nhất — khớp 1:1 với `SLIDES.pptx`, `SLIDES.md`, `PRESENTATION-BRIEF.md` và `DEMO-DEFENSE-2MACHINES.md`:**  
> **5,5 phút Trình chiếu (10 slide lõi: `00:00–05:30`)** + **6,0 phút Demo sống 3 Khối (`05:30–11:30`)** + **0,5 phút Kết luận Slide 17 (`11:30–12:00`)** = **12,0 phút**.

---

<a id="ii-1-rubric-4-cau-hoi"></a>
## II.1. Bám sát 4 câu hỏi bắt buộc của giảng viên & Thang điểm 70% / 30%

### Bảng ánh xạ 4 câu hỏi bắt buộc của giảng viên (đồng bộ 1:1 với `SLIDES.pptx` Tier-2)

| Câu hỏi bắt buộc của giảng viên | Slide chính | Phụ trách | Minh chứng sống trong 6,0 phút Demo |
|---|---|---|---|
| **1. Mô hình của dự án là gì?** | **Slide 3** *(+ Slide 6, 7)* | **TV1** | Kiến trúc **Tier-2 (2A + Hybrid) 4 mặt phẳng 100% Java end-to-end**: mặc định **Edge zero-Docker** (SQLite WAL + **Active-Standby HA `:9448`** với `haEpoch` đơn điệu + tùy chọn **Enterprise Hybrid PostgreSQL 18.3/HikariCP** + `pg_try_advisory_lock` fencing); duy nhất cổng TLS `:9443` (Internal Root CA/mTLS) là nguồn chân lý (`:9445/api/health` xác nhận `"mode": "java-ebsp-bridge"`, `haRole`, `haEpoch`, `dbDialect`). |
| **2. Chức năng chính & nâng cao có tính ứng dụng thực tế?** | **Slide 4, 5** *(Phụ lục 11, 12)* | **TV2** *(+ TV3)* | Đủ 6/6 yêu cầu đề tài (**695/695 test PASS**, Sharded Fanout `500/500 ACK`, HA `1,99 s` / ESP32 `3,63 s` / Mac→Win `9,998 s`, SHA-256 Audit Chain + CAP 1.2 XML-DSig, OWASP Argon2id `19 MiB` + TTL `8h`) + vòng 2 chiều thực tế: SOP `POWER_OUTAGE` (`WARNING`) → Roll-Call sạch `2/2` → `SOS` ESP32 → `Escalate 1 chạm` → `CRITICAL` Toàn tầng 5 → `UPDATE` rev 2 → `ALL-CLEAR` màn xanh lá. |
| **3. Ưu điểm nổi bật của dự án là gì?** | **Slide 13** | **TV4** | So sánh 3 cột (App Socket cơ bản · Cloud Push/MQTT · **AEGIS-EBS Tier-2**): tự cài EBSP/2.0 đủ Bài 1–9 + HA TLS `:9448` + TLS RMI/Archive; chạy **100% LAN offline** cho cả PC & ESP32-S3 + Active-Standby HA `1,99 s`/`3,63 s`/`9,998 s` + Hybrid PG 18.3; ACK 2 tầng + `500/500 ACK`; Internal Root CA/mTLS + Argon2id `19 MiB` + SHA-256 Audit Chain + CAP 1.2 XML-DSig; 4 giao diện (3D Eco GPU + ESP32-S3 **12/12 H01–H12**). |
| **4. Đánh giá mức độ hoàn thiện (70% LTM / 30% Hoàn thiện)?** | **Slide 14, 15, 16** | **TV4** | **70%:** Phủ đủ Bài 1–9 (**9 cổng**, TLS RMI `:9446` JEP 290, TLS Archive `:9449`, Active-Standby HA `:9448` + `haEpoch`/PG lock, Bài 8 Scoped Multicast trung thực, UDP `auto` + strict `SERVER_HELLO` Java & ESP32). **30%:** **695/695 test PASS** (`609 Java / 85 XML · 61 Web · 25 Py`; baseline `verify-2026-12-25.log` `663` + `+32` PR #23–#24), `500/500 ACK`, HA `1,99 s` (`2,39 s` mTLS) / **ESP32-S3 thật `3,63 s` & 12/12 H01–H12 PASS**, E1 (`176,5 ms`), E5 (`0,27 s`), nêu thẳng **4 giới hạn trung thực sau Tier-2** ở Slide 16. |

### Thang điểm Rubric 70% / 30% & 6/6 Yêu cầu cốt lõi

- **70% Nền tảng Lập trình mạng (CMP180 Bài 1–9):**
  - *Bài 1:* Phân tầng **9 cổng** dịch vụ `aegis-server` (`9443–9449`, `9998–9999`) + Vite `:5173`.
  - *Bài 2:* `FrameCodecImpl` 4B BE + `DataInputStream.readFully()` chặn tách/dính khung và oversize `> 64 KiB` trước cấp phát (**57 test protocol**).
  - *Bài 3:* Virtual threads + **Sharded `FanoutEngine` (4 worker theo `deviceId`)** + `BoundedWriterQueue(256)` + `PriorityScheduler` (`MAX_BURST = 8`) + `AckLedger` (**500/500 ACK**, 0 retry).
  - *Bài 4:* `detectLanAddress()` lọc NIC ảo (`utun`, `tailscale`, `vmnet`, `docker`, `br-`, `veth`, `virbr`, `podman`, `cni`, `flannel`) + kiểm địa chỉ lớp D (`isMulticastAddress()`); không dùng `URL`/`URLConnection` trên luồng chính.
  - *Bài 5:* `TlsGateway :9443` (**Internal Root CA + tùy chọn `--require-mtls`**) + `OperatorSession`/`AlertClientEngine`/`LoopbackEbspClient`/`ESP32-S3` kiểm `HTTPS` SAN + `SERVER_HELLO` `nonce`/`serverId`, kết hợp **`HaReplicationServer :9448` ↔ `HaStandbyAgent`** (Active-Standby HA `1,99 s` / `2,39 s` mTLS / `3,63 s` ESP32, **`haEpoch` đơn điệu `1→2→3`** + **PG `pg_try_advisory_lock`** fencing, **5/5 HA test PASS**).
  - *Bài 6:* Server đa client tương tranh + **TLS `AlertArchive :9449`** (`ObjectOutputStream` + `Semaphore(16)` + `10 s` timeout + JEP 290 `ObjectInputFilter` allow-list + ép loopback & `setNeedClientAuth(true)` khi `--require-mtls`, `./run archive`).
  - *Bài 7:* `DiscoveryServer`/`DiscoveryClient` UDP `:9999` + **`discoverTrusted()`** (`HTTPS` SAN + `CN==AEGIS-BLD-A` + kiểm chặt `SERVER_HELLO` `nonce`/`serverId` trên cả Java lẫn ESP32-S3, tự tái khám phá Standby HA).
  - *Bài 8:* `MulticastSocket` `239.10.10.10:9998` (`TTL=1`) + scoped `ALERT_HINT` ký Ed25519 (**67 test lab**); đo E2E trung thực (16 sub × 100 tin × 512 B): `scoped10` (2/16) = `500 frame / 163.901 B` (giảm **−84,8% frame / −85,5% byte** so với bão pull `full100` `3.300 / 1.134.238 B`, 0 TLS fetch thừa; tăng **+150,0% frame / +59,5% byte** so với `TCP_SCOPED_FANOUT` `200 / 102.762 B` cùng phạm vi; `full100` tăng **+106,3% / +38,0%** vs `TCP_FANOUT`; riêng lớp datagram hint-only trên `en0`: −87,5% gói / −97,8% byte).
  - *Bài 9:* **TLS Java RMI** `EbsStatsServer` (`rmi+tls://127.0.0.1:9446/EbsStats`) chỉ đọc + **JEP 290 `ObjectInputFilter` cả server + registry + client** + `--rmi-token` & `--require-mtls` (`./run rmi`).
- **30% Mức độ hoàn thiện, Giao diện chuyên nghiệp & Ứng dụng thực tế:** 100% Java end-to-end; 4 giao diện (Web 3D Twin **Eco GPU Mode** + Night Sky Dome 100% VI/EN click phòng chọn đích, Admin search/logout + Audit Verify UI, `0` console error / `0` Three.js warning, **61/61 test**; `OperatorApp` 3 tab có `Lọc thiết bị` & gợi ý cắt ngưỡng `150 / N`; `ClientApp` `PopupActionController` đa chu kỳ + âm thanh `javax.sound.sampled` + `sosId` đầy đủ; phần cứng **ESP32-S3 thật 12/12 `H01–H12` + HA `3,63 s` PASS** chạy 100% LAN offline); Hybrid Persistence SQLite WAL / **PostgreSQL 18.3 (`7/7` native IT)**; SHA-256 Audit Hash-Chain (`./run verify-audit`); chuẩn mở OASIS CAP 1.2 (**W3C Enveloped XML-DSig**, XSD) + Prometheus; **695/695 test PASS** & peer-review `PASS` 0 lỗi mở.
- **6/6 Yêu cầu cốt lõi:** (1) Phát đa client chính xác (4-shard FanoutEngine, target snapshot 40 phòng, `500/500 ACK`) · (2) 4 mức ưu tiên chống nghẽn (`CRITICAL > EMERGENCY > WARNING > INFO`) · (3) ACK 2 tầng (`ACK_RECEIVED` ≠ `ACK_USER`) + Live Safety Roll-Call · (4) Retry bền bỉ (`3s/6s/12s + jitter`, 4 attempt → `FAILED`), Reconnect `SYNC` + Active-Standby HA (`1,99 s` / `2,39 s` mTLS / `3,63 s` ESP32) + Crash recovery (alerts & SOS 30p) · (5) `Audit Trail` append-only + **SHA-256 Hash-Chain (`004`)** + TLS RMI + TLS Archive + CAP 1.2 XML-DSig + Prometheus · (6) Internal Root CA/mTLS + RBAC 5 `Role` + OWASP Argon2id `19 MiB` + Operator TTL `8h` + RAM-only Bearer + `Device Enrollment` secret 1-lần + khóa user/device ngắt socket TLS ngay (`3,5 ms`).

---

<a id="ii-2-checklist-gio-g"></a>
## II.2. Checklist chuẩn bị trước giờ G (`T-24h` · `T-30p` · `T-5p`)

### `T-24h` — Ở nhà (khi còn Internet)

- [ ] `git pull` nhánh đã nghiệm thu trên cả Máy 1 (MacBook) và Máy 2 (Laptop Windows).
- [ ] Chép tệp công khai **`certs/aegis-truststore.p12`** từ MacBook sang đúng `certs/aegis-truststore.p12` trên Laptop Windows (nếu demo bật `--require-mtls`, chép thêm `certs/client-*.p12`; **không bao giờ** chép khóa riêng `aegis-ca.p12` hay `aegis-server.p12`).
- [ ] Build sẵn thư viện cache 2 máy để đi bảo vệ offline hoàn toàn:
  - MacBook: `mvn -q -pl aegis-server,aegis-client -am -DskipTests install && (cd aegis-dashboard && npm install)`
  - Windows: `mvn -q -pl aegis-client -am -DskipTests install`
- [ ] Kiểm tra firmware ESP32-S3: `include/secrets.h` đúng SSID/mật khẩu Wi-Fi **2.4 GHz** sẽ dùng tại phòng thi (khuyến nghị hotspot điện thoại `<tên-hotspot-2.4GHz>`; trên iPhone bật *Tối đa hóa khả năng tương thích*). Nếu tái tạo Internal Root CA **`certs/aegis-ca.crt`**, chạy lại `python3 tools/gen_server_cert_h.py` (mặc định chọn `../../certs/aegis-ca.crt`) và nạp lại board (vì ESP32 ghim Root CA nên đổi leaf cert Primary/Standby không cần nạp lại!).
- [ ] Kiểm tra Windows Defender Firewall đã cho phép `java.exe` trên **Private networks**.
- [ ] Tập chạy 1 lượt trọn vẹn từ đầu tới cuối (và thử nhanh `./run verify-audit --db aegis.db` + `./run rmi`), rồi tắt sạch.

### `T-30p` — Tại phòng bảo vệ

- [ ] Nối chung **MacBook + Laptop Windows + ESP32-S3** vào cùng mạng Wi-Fi **2.4 GHz** (có hay không có Internet đều chạy được 100%).
- [ ] Cắm dây chiếu HDMI/USB-C vào **MacBook (Máy 1)**; kiểm tra độ phân giải, tắt thông báo hệ thống (Do Not Disturb), mở sẵn `SLIDES.pptx`.
- [ ] Cắm cáp USB vào cổng **COM** trên board **ESP32-S3** (`TV3` kiểm tra dây LED, nút ACK/SOS, dây còi **`3V3`** không lỏng).
- [ ] Chạy thử `ping` / kết nối nhanh giữa MacBook và Windows; ghi nhớ sẵn IP LAN của MacBook.

### `T-5p` — Lệnh chốt sạch ngay trước khi bấm giờ

1. **Terminal 1 trên MacBook (`TV1`) — Reset chuẩn 2 thiết bị thật (Roll-Call sạch `2/2`, 0 `FAILED`) & bật Server:**
   ```bash
   caffeinate -di &
   ./run demo reset DEV-A-F05-A-02 DEV-A-F05-B-01 && ./run
   ```
   *(Nếu muốn chạy thêm `DEV-A-F05-A-01` trên MacBook thì mới dùng `./run demo reset` không tham số để kỳ vọng `3/3`.)*  
   Đợi `./run` báo sẵn sàng (`localhost:5173`), rồi lấy **IP LAN của MacBook** (phòng trường hợp Wi-Fi chặn `auto`) bằng `ipconfig getifaddr en0` (hoặc xem trong `docs/evidence/demo-web/server.log` / `System Settings → Wi-Fi`, ví dụ `172.20.10.2`; lưu ý banner `./run` chỉ in địa chỉ loopback `localhost:5173` / `127.0.0.1:9445`).
2. **Terminal 2 trên MacBook (`TV4`) — Chuẩn bị sẵn lệnh Cảnh 4 khỏi gõ mật khẩu:**
   ```bash
   export AEGIS_PASSWORD=floor7-demo-secret
   ```
3. **Trình duyệt trên MacBook (`TV1`/`TV4`) — Mở sẵn 4 tab nền (nhờ **Eco GPU mặc định BẬT**, tab 3D ẩn tiêu tốn 0 FPS giữ GPU Mac mát rượi!):**
   - Tab 1: `http://localhost:5173` (kiểm tra nhanh badge `TRỰC TIẾP` / `LIVE` xanh lá, badges `HA/DB/TLS/AuditHead`, nút `⚡ Eco GPU` đang BẬT, 0 cảnh báo active, rồi **thu nhỏ/chuyển về PowerPoint Slide 1** cho tới phút `05:30`).
   - Tab 2: `http://localhost:9447/cap/active`
   - Tab 3: `http://localhost:9447/metrics`
   - Tab 4: `http://localhost:9445/api/health`
4. **Laptop Windows (`TV2` & `TV3`) — Xóa inbox cũ (nếu có) và mở sẵn 2 cửa sổ PowerShell (hoặc CMD bỏ `.\`):**
   ```powershell
   # Xóa hộp thư cũ để không còn tin từ buổi tập trước
   Remove-Item client-inbox-DEV-A-F05-B-01.db* -ErrorAction SilentlyContinue

   # Cửa sổ 1 — Trung tâm Chỉ huy (TV2): đăng nhập sẵn admin / admin-demo-secret, đứng ở tab 1
   .\run.cmd operator-ui auto

   # Cửa sổ 2 — Máy trạm Nhân viên (TV3): F05-B — Văn phòng Kinh doanh, trạng thái ONLINE
   .\run.cmd client DEV-A-F05-B-01 auto
   ```
5. **ESP32-S3 (`TV3`):** Kiểm tra màn hình TFT hiện xanh lá **`TRUC TUYEN`** · `Khong co canh bao` · `DEV-A-F05-A-02` · `F05-A`, LED xanh sáng đứng.

---

<a id="ii-3-phan-vai-timeline"></a>
## II.3. Phân vai 4 thành viên (`TV1–TV4`) & Timeline từng phút `00:00 → 12:00`

| Thành viên | Họ tên & MSSV | Slide chính (5,5p + 0,5p) | Slide `[Phụ lục]` | Nhiệm vụ trong 6,0 phút Demo sống |
|---|---|---|---|---|
| **TV1** | **Nguyễn Ngọc Tình** (`2380614851`) | **1, 3, 6, 7** (`2m10s`) | `2, 11` | Chủ máy **MacBook**: vận hành `./run`, điều khiển màn chiếu **3D Digital Twin Eco GPU** (tooltip 40 phòng, click phòng 3D chọn đích), điều phối chuyển cảnh |
| **TV2** | **Bùi Thanh Long Ẩn** (`2380600103`) | **4, 5** (`1m25s`) | `9` | Chủ **`OperatorApp` (Windows)**: Cảnh 1+2 (SOP `POWER_OUTAGE`, `Escalate 1 chạm`, chọn `— Toàn tầng —` phát `CRITICAL`, `UPDATE` rev 2, `ALL-CLEAR`) & Cảnh 4 (Admin Enroll 1-lần + khóa `floor7`) |
| **TV3** | **Nguyễn Hoàng Tùng** (`2380602485`) | *(hỗ trợ chuyển cảnh)* | `12` | Chủ **ESP32-S3** (`DEV-A-F05-A-02`, 12/12 H01–H12 + HA `3,63 s`) & **`ClientApp` (Windows, `DEV-A-F05-B-01`)**: giơ board cho Hội đồng xem LED/còi/màn xanh `ALL_CLEAR`, bấm ACK, giữ SOS 3s, đóng/mở lại `ClientApp` ở Cảnh 3 |
| **TV4** | **Võ Thành Đông** (`2380600518`) | **13, 14, 15, 16, 17** (`2m25s`) | `8, 10` | Chủ **Cảnh 3** (Web `Fleet Start (20)` + `Retry demo` + Funnel, đọc `500/500 ACK`, HA `1,99 s`/`3,63 s`, E1/E5 & Bài 8 trung thực), **Cảnh 4** (`floor7` `FORBIDDEN`, Verify Audit Chain, `./run rmi`, `./run archive`, `/cap/active`, `/metrics`, `/api/health`) & **Slide 17 Kết luận** |

---

<a id="ii-3-1-slides"></a>
### Giai đoạn 1 (`00:00 → 05:30`, 5,5 phút): 10 Slide trọng tâm (khớp 1:1 `SLIDES.pptx` Tier-2)

| Mốc giờ | Thời lượng | Slide | Người nói | Trọng tâm & Câu thoại dẫn chuyện gợi ý |
|---|---:|---|---|---|
| `00:00–00:20` | 20s | **Slide 1** — Trang bìa (`695/695 PASS · HA 1,99 s · 12/12 ESP32`) | **TV1** | *"Thưa Hội đồng, 10h sáng thứ Hai tầng 5 tòa nhà đột ngột cúp điện rồi có mùi khói ở Phòng Kỹ thuật 5A — nếu chỉ nhắn nhóm chat thì không ai biết phòng nào đã đọc, ai còn kẹt lại. Em xin trình bày **AEGIS-EBS Tier-2 (2A + Hybrid)**, gắn nhãn `SIMULATION / TRAINING ONLY`, bám sát 4 câu hỏi trọng tâm trong 5,5 phút slide và 6 phút demo sống."* |
| `00:20–01:00` | 40s | **Slide 3** — Mô hình Tier-2 (2A + Hybrid): 4 mặt phẳng & HA *(Câu hỏi 1)* | **TV1** | *"Trả lời Câu hỏi 1: AEGIS-EBS theo mô hình **Client–Server Modular Monolith 4 mặt phẳng 100% Java**, không dùng MQTT broker hay cloud push. Mặc định **Edge zero-Docker** dùng **SQLite WAL + Active-Standby HA `:9448`** (`haEpoch` đơn điệu), và có thể chuyển sang **Enterprise Hybrid PostgreSQL 18.3/HikariCP + `pg_try_advisory_lock`** chỉ bằng 1 cờ. Duy nhất cổng TLS `:9443` (Internal Root CA/mTLS) là nguồn chân lý; UDP/Multicast chỉ là `Advisory Hint`."* |
| `01:00–01:35` | 35s | **Slide 4** — 6/6 Yêu cầu cốt lõi *(Câu hỏi 2A)* | **TV2** | *"Trả lời Câu hỏi 2 về chức năng chính: hệ thống đáp ứng đủ 6/6 yêu cầu đề tài với **695/695 test PASS** — Sharded `FanoutEngine` 4 worker tới 40 phòng (`500/500 ACK`), 4 mức ưu tiên `PriorityScheduler` (E1 `176,5 ms`), ACK 2 tầng + Roll-Call, retry `3s/6s/12s` + `SYNC` + **Active-Standby HA `1,99 s` (`3,63 s` ESP32)**, `Audit Trail` nối **SHA-256 Hash-Chain** + **CAP 1.2 XML-DSig**, và Internal Root CA/mTLS + RBAC + **OWASP Argon2id 19 MiB** + TTL `8h` + `closeUser` `3,5 ms`."* |
| `01:35–02:25` | 50s | **Slide 5** — Nâng cao & Ứng dụng thực tế *(Câu hỏi 2B)* | **TV2** | *"Về tính ứng dụng thực tế, tòa nhà không đợi cháy mới bật app: AEGIS-EBS phục vụ **9 mẫu SOP song ngữ VI/EN** từ vận hành hằng ngày (`INFO`/`WARNING`: bảo trì, cúp điện, rò nước) đến khẩn cấp (`EMERGENCY`/`CRITICAL`), khép kín vòng 2 chiều: nhân viên gửi `SOS Report` (bền vững 30p qua restart) → Operator xác minh & `Escalate` chống báo động giả → điểm danh `Safety Roll-Call` → `UPDATE` rev 2 → `All-Clear` 1 chạm ký **CAP 1.2 XML-DSig**."* |
| `02:25–03:00` | 35s | **Slide 6** — Giao thức EBSP/2.0 *(70% LTM)* | **TV1** | *"Về cốt lõi LTM: giao thức tự thiết kế EBSP/2.0 dùng framing 4-byte Big-Endian + JSON UTF-8 chặt tối đa 64 KiB, đọc bằng `DataInputStream.readFully()` chống dính/tách khung và chặn oversize trước cấp phát (**57 test protocol**), bao phủ 37 `MessageType` tương thích ngược `version == 2` kèm bắt tay `SERVER_HELLO` `{serverId, nonce, serverTime}` kiểm chặt trên cả Java lẫn ESP32-S3."* |
| `03:00–03:35` | 35s | **Slide 7** — Luồng 6 bước, Sharded Fanout & ACK 2 tầng *(70% LTM)* | **TV1** | *"Một cảnh báo đi qua 6 bước chặt chẽ: TLS/mTLS (`HTTPS` SAN + nonce) → RBAC/TTL `8h` → Outbox + SHA-256 audit → Sharded Fanout 4 worker → `ACK_RECEIVED` sau khi lưu đĩa → `ACK_USER` khi người bấm nút. Bốn con số đo thật: **`500/500 ACK`** (0 retry, p95 `829 ms`), **`176,5 ms`** `CRITICAL` vượt 10.000 `INFO`, **`1,99 s` HA failover** (`3,63 s` ESP32), và **`0,27 s`** `SYNC` 1.000 tin lịch sử."* |
| `03:35–04:10` | 35s | **Slide 13** — Ưu điểm nổi bật Tier-2 *(Câu hỏi 3)* | **TV4** | *"Trả lời Câu hỏi 3, so sánh trực diện 3 cột với App Socket cơ bản và Cloud Push/MQTT: AEGIS-EBS vừa tự cài đặt trọn vẹn Bài 1–9 + **Active-Standby HA TLS `:9448`** + **TLS RMI/Archive**, vừa chạy **100% LAN offline** cho cả PC lẫn **ESP32-S3 thật (12/12 H01–H12)** kèm Hybrid PG 18.3, ACK 2 tầng `500/500`, phòng thủ chiều sâu (CA/mTLS, Argon2id 19 MiB, SHA-256 Chain, CAP XML-DSig) và 4 giao diện 3D **Eco GPU**."* |
| `04:10–04:40` | 30s | **Slide 14** — Đánh giá 70% Nền tảng LTM *(Câu hỏi 4A)* | **TV4** | *"Về 70% nền tảng CMP180: hệ thống phủ trọn Bài 1 đến Bài 9 trên **9 cổng dịch vụ** — framing `readFully()` Bài 2 (`57` test), Sharded Fanout Bài 3 (`500/500`), lọc NIC ảo gồm `br-`/`veth`/`virbr` Bài 4, TLS `:9443` & **HA `:9448` (`haEpoch` + PG advisory lock, `5/5`)** Bài 5, **TLS `AlertArchive :9449`** JEP 290 + mTLS Bài 6, UDP Discovery `:9999` + strict `SERVER_HELLO` Java & ESP32 Bài 7, Scoped Multicast Ed25519 Bài 8 (`67` test lab, đo E2E trung thực), và **TLS RMI `:9446` (`rmi+tls://`)** JEP 290 server/registry/client + mTLS ở Bài 9."* |
| `04:40–05:10` | 30s | **Slide 15** — Đánh giá 30% Hoàn thiện Tier-2 *(Câu hỏi 4B)* | **TV4** | *"Về 30% hoàn thiện: toàn bộ **695/695 test tự động PASS** (`609 Java / 85 XML · 61 Web · 25 Python`; baseline `verify-2026-12-25.log`: `663` + `+32` PR #23–#24; `ESP32-S3 pio run` 0 lỗi, peer-review PASS 0 lỗi mở); **500/500 ACK** (0 retry, p95 `829 ms`); **7/7 native PostgreSQL 18.3 IT**; HA failover **`1,99 s`** (`2,39 s` mTLS / `9,998 s` Mac→Win) và **ESP32-S3 phần cứng thật vượt trọn 12/12 `H01–H12` + HA failover `3,63 s`** (`14/14 VALID` audit chain); 3D Twin **Eco GPU** + Night Sky Dome + Admin search/logout + Audit Verify UI (`0` console error)."* |
| `05:10–05:30` | 20s | **Slide 16** — Hạn chế trung thực sau Tier-2 & Hướng phát triển *(Câu hỏi 4C)* | **TV4** | *"Tier-2 đã xóa SPOF bằng Active-Standby HA (`haEpoch` + PG lock), nâng Argon2id `19 MiB`, thêm Internal Root CA/mTLS, SHA-256 Chain và CAP XML-DSig — nhóm nêu thẳng **4 giới hạn còn lại**: (1) RPO ngắn giữa nhịp snapshot ở Edge SQLite HA (chế độ Hybrid PG xóa cửa sổ này); (2) Internal Root CA chưa có OCSP/CRL và cần neo `headHash` audit ngoài DB; (3) Multicast LAN TTL=1 phụ thuộc IGMP và `scoped10` kéo TLS tăng `+59,5% B` so với `TCP_SCOPED_FANOUT` (`full100` tăng `+38,0% B` vs `TCP_FANOUT`); (4) Nguyên mẫu 1 board ESP32-S3 (đã qua **12/12 `H01–H12` + HA `3,63 s`**) nhưng hộp thư 16 tin, chưa OTA ký số và chỉ là `SIMULATION/TRAINING`. Sau đây là **6 phút demo sống 2 máy thật + ESP32-S3**."* |

#### Bảng 6 Slide `[Phụ lục / Q&A]` + Slide 18 `[Dự phòng Demo]` *(chỉ nhảy tới khi Hội đồng hỏi sâu)*

| Slide | Nhãn | Người nói | Mở ngay khi Hội đồng hỏi về |
|---:|---|---|---|
| **2** | `[Phụ lục / Q&A]` | **TV1** | 4 trụ cột bài toán thực tế (40 zone, ACK 2 tầng, HA `1,99 s`/`3,63 s`, CA/mTLS/Audit Chain/XML-DSig) |
| **8** | `[Phụ lục / Q&A]` | **TV4** | Backoff `3s/6s/12s`, **Active-Standby HA `:9448`** (`haEpoch` `1→2→3`, stale-epoch reject, `everAuthenticated`/`SSLException`), **Hybrid PG 18.3 (`7/7` ITs gồm `pg_try_advisory_lock`)**, failover `1,99 s` / `2,39 s` / `3,63 s` ESP32 (`14/14 VALID`), E5 `0,27 s` |
| **9** | `[Phụ lục / Q&A]` | **TV2** | Phòng thủ chiều sâu Tier-2: Internal Root CA & mTLS + strict ESP32 `SERVER_HELLO`, **OWASP Argon2id `19 MiB`**, Operator TTL `8h` + RAM Bearer, **SHA-256 Audit Chain (`004`)**, **CAP 1.2 XML-DSig**, TLS RMI `:9446` + TLS Archive `:9449` + WSS `:9444`, `closeUser()` `3,5 ms` |
| **10** | `[Phụ lục / Q&A]` | **TV4** | Đánh đổi trung thực Bài 8 E2E (`16 sub × 100 msg × 512 B`): `scoped10` (`500 / 163,9 KB`) **−84,8% / −85,5%** vs `full100` pull (`3.300 / 1.134,2 KB`, tránh 2.800 frame bão SYNC), nhưng **+150,0% / +59,5%** vs `TCP_SCOPED_FANOUT` (`200 / 102,8 KB`); `full100` **+106,3% / +38,0%** vs `TCP_FANOUT` (`1.600 / 822,1 KB`); riêng hint-only `en0`: −87,5% / −97,8% |
| **11** | `[Phụ lục / Q&A]` | **TV1** | Hệ sinh thái 4 giao diện & Digital Twin 3D **Eco GPU** (`0/2/10/30` FPS, Night Sky Dome, **61/61** test gồm `HA_PROMOTED`/`RECOVERY`/`SESSION_TTL_EXPIRED`, Admin search + floor filter + `#admin-logout` + Audit Verify UI, RAM-only Operator Bearer, `0` console error / `0` Three.js warning) |
| **12** | `[Phụ lục / Q&A]` | **TV3** | Phần cứng thật **ESP32-S3** (RAM `17,9%` = `58.572 B`, Flash `20,7%` = `1.358.911 B`, ghim `aegis-ca.crt`, strict `SERVER_HELLO` nonce/serverId, **12/12 `H01–H12` PASS** gồm `EMERGENCY` `232,4 ms`, `Auto-Expiry` `200,5 ms`, `H10` LittleFS 15 tin `3,26 s` trước Wi-Fi, + **HA failover `3,63 s` PASS**, `282 ms` Standby TLS, `14/14 VALID`) |
| **18** | `[Dự phòng Demo]` | **TV1–TV4** | Sổ tay lệnh 1 trang cho 2 máy + ESP32 + demo sống Tier-2 HA (`kill -9`) + `verify-audit` tamper + TLS RMI/Archive |

---

<a id="ii-3-2-demo-song"></a>
### Giai đoạn 2 (`05:30 → 11:30`, 6,0 phút): Demo sống 3 Khối

> 💡 **Động tác chuyển cảnh đúng phút `05:30`:** `TV1` chuyển máy chiếu trên MacBook từ `SLIDES.pptx` sang trình duyệt **`http://localhost:5173`** (toàn màn hình **3D Digital Twin**, badge xanh `TRỰC TIẾP`).

#### KHỐI 1 — Cảnh 1 + Cảnh 2 gộp (`05:30 → 09:00`, 3,5 phút · TV1, TV2, TV3)
*Mục tiêu: Chứng minh vận hành hằng ngày (`WARNING`), ACK 2 tầng Roll-Call sạch `2/2`, tương tác 3D 40 phòng, vòng khép kín 2 chiều `SOS → Escalate → CRITICAL → Update rev 2 → All-Clear` trên cả PC và ESP32-S3.*

**A. Cảnh 1 — Vận hành hằng ngày `WARNING` & Roll-Call sạch `2/2` (`05:30–06:42`, 1,2 phút):**
1. **TV2** *(trên Windows `OperatorApp`, tab `1. Phát lệnh & Điểm danh`)*:
   - Chọn `Mẫu SOP`: **`POWER_OUTAGE`** (`CẢNH BÁO CÚP ĐIỆN ĐỘT XUẤT`, mức `WARNING`).
   - Chọn `Tầng`: **`5`** · `Khu vực`: giữ **`— Toàn tầng —`**.
   - Bấm **`Phát cảnh báo (PUBLISH)`** và nói: *"Em phát cảnh báo cúp điện mức `WARNING` cho toàn tầng 5 từ ứng dụng JavaFX chạy trên Laptop Windows qua TLS `:9443`."*
2. **TV1** *(chỉ trên màn hình chiếu 3D Twin MacBook)*:
   - Tầng 5 chuyển ngay sang màu **vàng cam `#facc15`**.
   - Di chuột vào `F05-B` cho Hội đồng thấy **tooltip 40 phòng thật** (`F05-B — Văn phòng Kinh doanh`, hiển thị **`Máy ACK (ACK_RECEIVED): 1`** của riêng zone `F05-B` và **`Người xác nhận (ACK_USER): 0 / 2`** theo tiến độ cảnh báo toàn tầng; tổng `2/2` đọc trên bảng Roll-Call của `OperatorApp`), rồi **click thẳng 1 phòng 3D** chỉ nút `⚡ Phát cảnh báo khu vực này` (rồi nhấn `Escape` đóng thẻ).
3. **TV3** *(chỉ Laptop 2 `ClientApp` và giơ ESP32-S3)*:
   - Trên `ClientApp` (`F05-B — Văn phòng Kinh doanh`): Hero Card viền vàng `WARNING`, dòng **Fast channel** tăng `signed hints` (Multicast Ed25519 Bài 8).
   - Trên **ESP32-S3** (`F05-A — Phòng Kỹ thuật & Hành lang A`): LED vàng nháy `400 ms`, còi 2 bíp nhẹ, màn hình vàng `CANH BAO`.
   - **Thao tác tách biệt 2 tầng ACK:** TV3 bấm **`✓ XÁC NHẬN AN TOÀN / ĐÃ ĐỌC (GỬI ACK_USER)`** trên `ClientApp` trước *(chưa bấm trên ESP32)*.
4. **TV2** *(đọc bảng Điểm danh bên phải `OperatorApp`)*:
   - Báo kết quả: *"`Mục tiêu 2`, `Máy đã nhận 2`, `Người xác nhận 1`, `Thất bại 0` — hệ thống chỉ đích danh **`DEV-A-F05-A-02 (F05-A — Phòng Kỹ thuật & Hành lang A)`** chưa có người xác nhận."*
5. **TV3** bấm nút **`ACK`** (hoặc chạm đáy màn hình) trên ESP32-S3 → còi tắt, LED xanh sáng 1 s rồi vàng đứng → bảng Roll-Call của TV2 nhảy lên **`2/2` sạch bóng**, danh sách chưa ACK trống.

**B. Cảnh 2 — Vòng khép kín `SOS → Escalate → CRITICAL → Update rev 2 → All-Clear` (`06:42–09:00`, 2,3 phút):**
1. **TV3** *(giơ ESP32-S3 cho Hội đồng thấy rõ)*:
   - Giữ nút **`SOS`** (`GPIO 18`) trong **3 giây** → thanh đỏ `GIU NUT SOS...` chạy đầy → còi 5 bíp → `DANG GUI SOS...` → `DA GUI SOS` + 1 bíp dài `400 ms`.
   - Nói: *"Nhân viên tại Phòng Kỹ thuật 5A phát hiện mùi khói và giữ nút SOS 3 giây. Báo cáo không tự broadcast để tránh báo động giả; vị trí `F05-A` do server tự gắn từ phiên TLS."*
2. **TV2** *(trên `OperatorApp`)*:
   - Mở tab **`2. Báo cáo SOS (1)`** → thấy ngay dòng SOS của `DEV-A-F05-A-02` tại `F05-A — Phòng Kỹ thuật & Hành lang A`.
   - Bấm **`⚡ Xác minh & Phát cảnh báo ngay (Escalate 1 chạm)`** → app tự nạp `CRITICAL` / `FIRE` và chuyển về tab `1. Phát lệnh & Điểm danh`.
   - **BƯỚC BẮT BUỘC CỦA TV2:** Đổi dropdown `Khu vực` từ `F05-A` sang **`— Toàn tầng —`** *(để phát cho cả `F05-A` ESP32 lẫn `F05-B` Windows `Văn phòng Kinh doanh`)*.
   - Bấm **`Phát cảnh báo (PUBLISH)`**.
3. **Quan sát đồng thời trên cả 3 thiết bị (TV1 & TV3 chỉ nhanh):**
   - **3D Twin (MacBook):** Tầng 5 chuyển **đỏ nhấp nháy `#ef4444` + đèn strobe + beacon xoay**.
   - **`ClientApp` (Windows):** Bật popup khẩn cấp đỏ `Modality.NONE` (không khóa nút SOS).
   - **ESP32-S3:** TFT đỏ `KHAN CAP - CRITICAL`, LED đỏ nháy `120 ms`, còi 5 tiếng liên hồi.
   - *(Tùy chọn 10s nếu Hội đồng hỏi về bền vững phần cứng: TV3 nêu cơ chế ghi nguyên tử LittleFS `/inbox.tmp` → `rename` trước `ACK_RECEIVED`, đã kiểm chứng thực tế trọn vẹn **12/12 `H01–H12` PASS** — gồm `H10` hard-reset offline nạp 15 tin từ flash trước Wi-Fi `3,26 s`, `EMERGENCY` `232,4 ms`, `Auto-Expiry` `200,5 ms` và HA failover vật lý `3,63 s` tại `docs/evidence/hardware/2026-12-25-tier2-zone-beacon.md` — và có thể rút/cắm nguồn minh họa sống nếu Hội đồng yêu cầu.)*
4. **Cập nhật chỉ dẫn (`Revision 2`, TV2):**
   - Sửa nhanh ô `Hướng dẫn` thêm *"Cầu thang bộ A bị khóa, di chuyển theo thang bộ B"* → bấm **`Cập nhật (UPDATE)`**.
   - Cả `ClientApp` và ESP32 cập nhật in-place lên `rev 2`, không sinh bản tin trùng.
5. **Báo an toàn 1 chạm (`ALL-CLEAR`, TV2):**
   - Bấm **`Báo an toàn (ALL-CLEAR)`** → hệ thống thực thi lệnh kép ADR 0002 (`ALERT_CANCEL` tombstone + `ALERT_PUBLISH` `INFO`/`ALL_CLEAR` tự hết hạn sau 10 phút).
   - **Kết quả kỳ vọng ngay lập tức:** Còi & đèn đỏ ESP32 **tắt ngay**, popup đỏ trên `ClientApp` **tự động đóng**, **cả `ClientApp` lẫn màn hình TFT ESP32-S3 chuyển sang màu xanh lá `ALL_CLEAR`** (ESP32 bíp ngắn 2 tiếng `70 ms` + LED xanh sáng đứng), và mô hình 3D trở về xanh lá `#22c55e`.

---

#### KHỐI 2 — Cảnh 3: Độ tin cậy mạng (`Retry → FAILED → Reconnect SYNC`) & Số liệu E1/E2/E5 (`09:00 → 10:30`, 1,5 phút · TV4, TV3)
*Mục tiêu: Chứng minh rớt mạng không mất tin, gửi lại idempotent 4 lần → `FAILED`, tombstone không hồi sinh tin cháy đã hủy và khả năng chịu tải 100–150 thiết bị.*

1. **Tạo tình huống rớt mạng & thử lại thật (TV3 + TV4):**
   - **TV3** đóng hẳn cửa sổ `ClientApp` (`DEV-A-F05-B-01`) trên Laptop Windows.
   - **TV4** *(chuyển tab Web Dashboard trên MacBook sang phím `6` `Vận hành`)*: bấm **`Khởi động đội thiết bị`** (đặt `Count = 20`, chạy 100% bằng `JavaFleetManager` virtual threads), sau đó bấm **`Demo thử lại (F01-A + silent)`** rồi nhấn phím **`5`** mở tab **`Phễu` (`Funnel`)**.
   - *(Song song, TV2 có thể phát nhanh 1 tin `EMERGENCY` — `HAZMAT_LEAK` tới Tầng 5 để đón `ClientApp` đang tắt).*
   - **Quan sát trên tab `Phễu` (TV4 chỉ màn chiếu):** Trong 12 thiết bị ở `F01-A`, 11 thiết bị ACK ngay, còn **1 thiết bị im lặng** bị server gửi lại đúng lịch **`3s → 6s → 12s + jitter`** (cùng `deliveryId`, đổi `messageId`) rồi sau attempt 4 chốt **`FAILED`** trên thanh biểu đồ Phễu.
2. **Mở lại `ClientApp` để `SYNC` (TV3):**
   - TV3 chạy lại `.\run.cmd client DEV-A-F05-B-01 auto` → app tự gửi `SYNC_REQUEST` tải bản tin đang hiệu lực về trạng thái `RECEIVED`, đồng thời **không hồi sinh** cảnh báo cháy `CRITICAL` đã hủy ở Cảnh 2 nhờ tombstone.
3. **TV4 chốt nhanh 20 giây số liệu đo định lượng (không cần rời màn hình):**
   - *"Với quy mô lớn hơn đã đo sẵn trong `docs/evidence/`: Sharded `FanoutEngine` 4 worker đạt **500/500 ACK (0 retry, DB p95 `829 ms`, `1.003/1.003` audit chain)**; Active-Standby HA `kill -9` failover trong **`1,99 s`** (`2,39 s` mTLS) và **`3,63 s`** trên **ESP32-S3 thật** (0 mất tin); ở **E1**, `CRITICAL` cắt mặt 10.000 `INFO` trong **`176,5 ms`** vs **`10,9 giây`**; ở **E5**, `SYNC` 1.000 tin lịch sử mất **`0,27 giây`**; và ở Bài 8, `scoped10` tránh 2.800 frame bão `SYNC` (giảm **`−84,8% frame / −85,5% byte`** so với `full100` pull, dù tăng **`+59,5% byte`** so với `TCP_SCOPED_FANOUT` cùng phạm vi — riêng lớp hint-only `en0` giảm `−87,5%` gói / `−97,8%` byte)."*

---

#### KHỐI 3 — Cảnh 4: RBAC, Khóa phiên tức thì (`3,5 ms`), Audit Chain, TLS RMI/Archive & Chuẩn mở (`10:30 → 11:30`, 1,0 phút · TV2, TV4)
*Mục tiêu: Chứng minh kiểm quyền chặt ở tầng wire, chuỗi băm SHA-256 kiểm toán, quản trị thiết bị không đụng DB tay, TLS RMI Bài 9, TLS Archive Bài 6 và CAP 1.2 XML-DSig.*

1. **Chặn phát lệnh trái phạm vi (`floor7` → Tầng 5, TV4 trên Terminal 2 MacBook):**
   ```bash
   ./run operator publish --user floor7 --floor 5 --zone A --title "Test RBAC" --text "Sai pham vi"
   ```
   *(Biến `AEGIS_PASSWORD=floor7-demo-secret` đã export ở `T-5p`)* → Server từ chối tức thì **`FORBIDDEN`** ở tầng giao thức và ghi 1 bản ghi append-only nối chuỗi băm SHA-256 vào `audit_events`.
2. **Enroll 1-lần, Khóa user cắt socket tức thì & Verify Audit Chain (TV2 trên `OperatorApp` Windows + TV4 trên Web Admin MacBook):**
   - Nhập `DEV-A-F05-C-99` (`Tầng 5`, `Khu C`) → bấm **`+ Đăng ký thiết bị mới (cấp mật khẩu riêng)`** → chỉ cho Hội đồng thấy secret OWASP Argon2id `19 MiB` ngẫu nhiên chỉ hiện **đúng 1 lần**.
   - Chọn tài khoản **`floor7`** → bấm **`Khóa / Mở tài khoản đang chọn`** → giải thích: server cập nhật DB + ghi `Audit Trail` nối chuỗi SHA-256 trong 1 transaction và gọi ngay `SessionRegistry.closeUser()` cắt socket TLS đang mở (**đo sống `3,5 ms`**); đồng thời trên tab **Quản trị** Web 3D có sẵn nút **`Verify Audit Chain (SHA-256)`** (và bộ lọc `#admin-audit-action` có đủ `HA_PROMOTED`, `RECOVERY`, `SESSION_TTL_EXPIRED`) và mọi `SOS Report` tự tái nạp 30 phút qua restart. *(Nhớ mở lại `floor7` nếu cần dùng tiếp.)*
3. **TLS RMI Bài 9 + `verify-audit` + CAP 1.2 XML-DSig + Prometheus + xác nhận 100% Java (TV4 trên MacBook):**
   - Terminal 2 chạy:
     ```bash
     ./run rmi && ./run verify-audit --db aegis.db
     ```
     Chỉ nhanh đầu ra `overview()`, `activeAlerts()`, `recentAudit()` qua **`rmi+tls://127.0.0.1:9446/EbsStats`** (TLS + JEP 290 `ObjectInputFilter` cả server/registry/client, hỗ trợ `--rmi-token` & `--require-mtls`) và `VALID (intact)` từ `./run verify-audit` *(có thể chạy thêm `./run archive` cho TLS `AlertArchive :9449` Bài 6 nếu Hội đồng hỏi)*.
   - Lần lượt bấm nhanh 3 tab trình duyệt đã mở sẵn từ `T-5p`:
     - `http://localhost:9447/cap/active` → Feed Atom **OASIS CAP 1.2** (`status=Exercise`, `<responseType>AllClear</responseType>`, mỗi `/cap/{id}.xml` ký **W3C Enveloped XML-DSig RSA-SHA256**).
     - `http://localhost:9447/metrics` → Chỉ số **Prometheus** (`aegis_delivery_latency_ms`, `aegis_ack_user_total`, `aegis_slow_client_drops_total`).
     - `http://localhost:9445/api/health` → Xác nhận `"mode": "java-ebsp-bridge"`, `haRole`, `haEpoch`, `dbDialect`, `auditHeadHash` (**100% Java end-to-end**).

---

<a id="ii-3-3-ket-luan"></a>
### Giai đoạn 3 (`11:30 → 12:00`, 0,5 phút): Slide 17 Kết luận & Đóng sạch phiên

- **TV1** chuyển màn chiếu về **Slide 17**.
- **TV4** chốt 3 trụ cột trong 30 giây:
  1. **70% Nền tảng LTM:** Tự thiết kế & cài đặt trọn vẹn EBSP/2.0 trên TCP/TLS, phủ đủ Bài 1–9 trên **9 cổng** — nâng cấp **TLS RMI `:9446`**, **TLS `AlertArchive :9449`**, **Active-Standby HA `:9448`** (`haEpoch` + PG `pg_try_advisory_lock`) và đánh giá trung thực E2E Scoped Multicast+TLS SYNC.
  2. **30% Hoàn thiện Tier-2:** 100% Java end-to-end, 4 giao diện (3D **Eco GPU** + Night Sky Dome + JavaFX + **ESP32-S3 thật 12/12 `H01–H12` PASS** chạy 100% LAN offline), **695/695 test tự động PASS** (`609 Java / 85 XML · 61 Web · 25 Py` + `ESP32 pio run` 0 lỗi, peer-review PASS 0 lỗi mở), **`500/500 ACK`**, HA failover **`1,99 s` (`2,39 s` mTLS / `3,63 s` ESP32 / `9,998 s` Mac→Win)**, **PostgreSQL 18.3 Hybrid (`7/7` native IT)**, **SHA-256 Audit Chain**, **CAP 1.2 XML-DSig**.
  3. **Ứng dụng thực tế:** Phục vụ cả vận hành hằng ngày (9 SOP) lẫn vòng ứng phó khẩn cấp 2 chiều chuẩn OASIS CAP 1.2.
- Kết lời: *"Nhóm AEGIS-EBS xin trân trọng cảm ơn và kính mời Hội đồng đặt câu hỏi!"*
- **Sau khi xong phần vấn đáp:** Bấm `Báo an toàn (ALL-CLEAR)` / `Hủy (CANCEL)` hết cảnh báo đang hoạt động, sau đó nhấn `Ctrl+C` ở cửa sổ `./run` để tắt sạch server và dashboard.

---

<a id="ii-4-du-phong-15s"></a>
## II.4. 3 Phương án Dự phòng 15 giây (Fallback Drills)

| # | Sự cố bất ngờ tại phòng thi | Phương án xoay sở trong đúng 15 giây |
|---:|---|---|
| **1** | **Mất UDP Broadcast** (Wi-Fi trường chặn cổng `:9999`, lệnh `auto` không tìm thấy server) | Lấy IP LAN MacBook bằng `ipconfig getifaddr en0` (hoặc xem `docs/evidence/demo-web/server.log` / `System Settings → Wi-Fi`, vd `172.20.10.2`), thay `auto` bằng IP trực tiếp trên Laptop Windows: `.\run.cmd operator-ui 172.20.10.2` và `.\run.cmd client DEV-A-F05-B-01 172.20.10.2`. Mọi luồng TLS vẫn chạy bình thường 100%. |
| **2** | **Lỗi Laptop Windows (Máy 2) hoặc Wi-Fi phòng học sập hoàn toàn** | **Chuyển về demo 1 máy trên MacBook (`127.0.0.1`):** chạy `./run demo reset DEV-A-F05-A-01 DEV-A-F05-A-02` (hoặc chỉ `DEV-A-F05-A-01`) rồi `./run`, mở thêm `./run operator-ui 127.0.0.1` và `./run client DEV-A-F05-A-01 127.0.0.1` ngay trên MacBook (giữ sẵn video dự phòng `docs/evidence/video/aegis-ebs-demo.mp4` nếu cần). |
| **3** | **Lỗi phần cứng ESP32-S3** (board không bắt được Wi-Fi, đứt dây nguồn, treo mạch) | Chuyển sang cặp **2 `ClientApp`** để vẫn giữ nguyên Roll-Call `2/2` đa máy: chạy `./run client DEV-A-F05-A-01 127.0.0.1` trên MacBook kết hợp `.\run.cmd client DEV-A-F05-B-01 <IP-Mac>` trên Laptop Windows (reset lại bằng `./run demo reset DEV-A-F05-A-01 DEV-A-F05-B-01`). Đồng thời có thể mở `docs/hardware/zone-beacon-simulator.html` bằng trình duyệt để trình bày logic đèn/còi/màn hình y hệt firmware thật. |

> 💡 **Ghi chú thêm nếu mất Internet hoàn toàn tại hội trường:** Hệ thống **không bị ảnh hưởng** — cả PC JavaFX lẫn **ESP32-S3** đều chạy **100% LAN offline** (nhờ đồng bộ UTC từ `SERVER_HELLO.serverTime`). Nếu cần khởi động lại mà không có mạng, chạy `MAVEN_ARGS=-o ./run` trên Mac và thêm `--no-build` trên Windows.

---

<a id="ii-5-phan-bien-so-lieu"></a>
## II.5. Cẩm nang Phản biện Nhanh (Top 12 câu hỏi khó) & Bảng số liệu thật cần nhớ

### Top 12 câu hỏi phản biện sắc nhất (Trả lời chuẩn 30 giây, trung thực 100% — đồng bộ Tier-2)

1. **Benchmark Multicast (`−87,5%` lượt gửi / `−97,8%` byte) có tính luôn bước kéo nội dung qua TLS không? Làm sao tránh bão `SYNC_REQUEST`?**
   > *Trả lời:* Dạ con số `−87,5%` / `−97,8%` trên `en0` chỉ đo **lớp datagram `ALERT_HINT` hint-only**. Để minh bạch tuyệt đối, nhóm đã đo E2E đầy đủ cả hint lẫn bước kéo TLS (`fanout-tier2-scoped10.json` & `fanout-tier2-full100.json`, 16 sub × 100 tin × 512 B trên `239.10.10.10`):
   > - **Scoped 10% (2/16 đúng phạm vi):** `MULTICAST_HINT_PLUS_TLS_SYNC` tốn `500 frame / 163.901 B` (**0 TLS fetch ngoài phạm vi**, 1.400 hint bị bỏ qua) → giảm **`−84,8% frame / −85,5% byte`** so với bão pull không lọc `full100` (`3.300 frame / 1.134.238 B`, tránh 2.800 frame TLS SYNC thừa).
   > - Tuy nhiên so với **`TCP_SCOPED_FANOUT` cùng phạm vi** (`200 frame / 102.762 B`), mô hình multicast+TLS pull tốn **`+150,0% frame / +59,5% byte`** (và `full100` tốn **`+106,3% / +38,0%`** so với `TCP_FANOUT` `1.600 / 822.144 B`). Điều này chứng minh trung thực scoped Ed25519 multicast là **kênh đánh thức phụ trợ** triệt tiêu bão `SYNC`, chứ không thay thế đẩy TCP unicast theo phạm vi.

2. **Client trên LAN xác thực server thế nào sau UDP Discovery (`--host auto`)? Có kiểm hostname/SAN, mTLS và `SERVER_HELLO` nonce không?**
   > *Trả lời:* Có, ở Tier-2 **100% client Java sản xuất (`ClientApp`, `OperatorApp`, `OperatorCli`, `AlertClientEngine`, `LoopbackEbspClient`) lẫn ESP32-S3** đều tin **Internal Root CA (`certs/aegis-ca.crt` / `aegis-truststore.p12`)** ký chứng chỉ riêng cho Primary và Standby (`CN=AEGIS-BLD-A`, `EKU=serverAuth,clientAuth`). Khi chạy `--host auto`, client thực hiện `discoverTrusted()` / `TrustedDiscovery` 2 chặng: kiểm **`HTTPS` hostname/SAN** (`TlsSupport.createVerifiedSocket`), kiểm `CN == AEGIS-BLD-A`, và **bắt buộc kiểm `SERVER_HELLO` `nonce` & `serverId` phản hồi đúng** (từ chối ngay nếu thiếu hoặc `null` trên **cả Java lẫn ESP32-S3**!). Ngoài ra hỗ trợ `--require-mtls` với cert client `EKU=clientAuth`-only trên `:9443`, `:9446`, `:9448` và `:9449`.

3. **Nếu server chính chết (`kill -9`) thì sao? Hệ thống còn là Single Point of Failure (SPOF) không và chống split-brain thế nào?**
   > *Trả lời:* Tier-2 **đã xóa SPOF đơn nút** bằng **Active-Standby HA qua Java TLS Socket `:9448`** (`HaReplicationServer` ↔ `HaStandbyAgent`, `VACUUM INTO` snapshot + SHA-256 + atomic swap):
   > - Đo sống `kill -9` Primary: Standby thăng cấp `UP/PROMOTED` trong **`1,99 s`** (chuẩn) / **`2,39 s`** (`--require-mtls`), và trên **ESP32-S3 phần cứng thật** board tự tái khám phá Standby qua UDP `:9999` (`3,05 s`), xác minh cert riêng của Standby qua cùng Root CA (`282 ms`), về **`ONLINE` trong `3,63 s`** và xong `SYNC` trong `3,83 s` (**0 cảnh báo mất**, chuỗi audit `14/14 VALID`).
   > - **Chống split-brain 3 lớp:** (a) chỉ thăng cấp sau `everAuthenticated` và cấm thăng cấp khi `SSLException`; (b) **`haEpoch` đơn điệu lưu bền vững (`1→2→3`)** trong `HA_PROMOTED` và từ chối heartbeat/auth epoch cũ từ Primary quay lại; (c) ở chế độ **Hybrid PostgreSQL 18.3 (`7/7` native IT)**, keeper `Connection` giữ **`SELECT pg_try_advisory_lock(hashtext('aegis_ha_leader:' || ?))`** chặn tuyệt đối 2 leader chạy song song. Giới hạn trung thực duy nhất còn lại là cửa sổ RPO nhỏ giữa 2 nhịp snapshot khi dùng Edge SQLite HA (chế độ Hybrid PG xóa cửa sổ này).

4. **Vì sao Bài 6 (Java Serialization) và Bài 9 (RMI) nằm ở dịch vụ riêng còn kênh chính dùng JSON?**
   > *Trả lời:* Kênh chính phải liên thông đa nền tảng giữa Java 24, Web Three.js và C++ trên ESP32-S3, đồng thời tránh bề mặt tấn công gadget chain của Java Serialization. Ở Tier-2, **cả Bài 6 lẫn Bài 9 đều tích hợp thẳng trong `AegisServer` qua TLS**: `AlertArchive` (`:9449`, `./run archive`) chạy TLS + `Semaphore(16)` + `10 s` timeout + **JEP 290 `ObjectInputFilter`** và ép loopback + `setNeedClientAuth(true)` dưới `--require-mtls`; còn `EbsStatsServer` (`rmi+tls://127.0.0.1:9446/EbsStats`, `./run rmi`) chạy **TLS RMI** chỉ đọc, gắn **JEP 290 cả server + registry + client**, hỗ trợ `--rmi-token` và `--require-mtls`.

5. **Giới hạn thực tế của hệ thống với tòa nhà thật (PCCC, mất điện, Wi-Fi, ESP32) là gì?**
   > *Trả lời:* Hệ thống gắn nhãn `SIMULATION / TRAINING ONLY`, không thay thế thiết bị PCCC đạt chuẩn an toàn sinh mạng. Dù chạy được 100% LAN offline không cần Internet, hệ thống vẫn cần nguồn điện UPS/switch/Wi-Fi nội bộ và router không chặn multicast TTL=1. Trên **ESP32-S3 thật**, nhóm đã hoàn thành kiểm chứng **trọn vẹn 12/12 bài thử phần cứng `H01–H12` PASS** (gồm `EMERGENCY` `232,4 ms`, `Auto-Expiry` `200,5 ms`, `H10` hard-reset LittleFS nạp 15 tin `3,26 s` trước Wi-Fi hoàn toàn offline) và **HA failover vật lý `3,63 s`** (`docs/evidence/hardware/2026-12-25-tier2-zone-beacon.md`); các giới hạn còn lại là hộp thư 16 tin, chân 5V board không ra điện (đấu còi 3V3), mới kiểm trên 1 board và chưa có OTA ký số.

6. **TCP đã bảo đảm tin cậy ở tầng giao vận, vì sao vẫn cần ACK ứng dụng 2 tầng?**
   > *Trả lời:* TCP ACK chỉ xác nhận byte đã vào bộ đệm OS của máy nhận — nếu app crash trước khi lưu đĩa hoặc người dùng chưa thấy thì tin vẫn coi như mất nghiệp vụ. `ACK_RECEIVED` chỉ gửi **sau khi commit bền vững** vào SQLite WAL / LittleFS, còn `ACK_USER` tách bạch hành vi con người bấm xác nhận phục vụ Safety Roll-Call.

7. **Vì sao không dùng MQTT Broker hay Firebase Cloud Push cho nhanh?**
   > *Trả lời:* Thứ nhất, 70% điểm CMP180 chấm việc tự cài đặt giao thức trên Java Socket (framing, đa luồng, ACK/retry, recovery, HA socket, UDP, multicast, TLS RMI/Archive). Thứ hai, khi tòa nhà cúp điện hoặc đứt cáp mất Internet, Cloud Push sẽ tê liệt hoàn toàn, trong khi AEGIS-EBS chạy độc lập 100% trong LAN nội bộ cho cả PC lẫn ESP32-S3.

8. **Cơ chế Retry có bảo đảm *exactly-once* không? Xử lý tranh chấp (race) giữa ACK và Dispatch và mở rộng 500 client ra sao?**
   > *Trả lời:* Trên mạng không có *exactly-once* tuyệt đối — hệ thống cài **at-least-once có giới hạn** (`3s/6s/12s + jitter`, tối đa 4 lần thử rồi `FAILED`), kết hợp khử trùng `(alertId, revision, deviceId)` và tombstone để đạt **effectively-once trên giao diện**. **Sharded `FanoutEngine` (4 worker theo `deviceId`)** commit nguyên tử `recordAttemptAndMarkSent` trong 1 transaction trước khi enqueue, và `DeliveryRepo.recordAck()` dùng SQL rank guard (`ACK-only-advances`) + `ON CONFLICT DO NOTHING` (đo thực tế **500/500 ACK**, 0 retry, `tier2-500client-bench.json`).

9. **Vì sao `All-Clear` dùng lệnh kép (`ALERT_CANCEL` + `INFO/ALL_CLEAR`) và vì sao bỏ cầu nối Python?**
   > *Trả lời:* Theo **ADR 0002**, lệnh kép giữ tương thích ngược 100% với firmware ESP32-S3 và máy trạng thái DB: `ALERT_CANCEL` tạo tombstone tắt còi/đóng popup ngay lập tức, còn `INFO/ALL_CLEAR` tự hết hạn sau 10 phút bật màn xanh lá và xuất CAP 1.2 `<responseType>AllClear</responseType>` ký **W3C Enveloped XML-DSig**. Theo **ADR 0001**, bỏ Python bridge để runtime 100% Java end-to-end: `WebBridgeServer` dùng Operator Bearer lưu RAM (zero `localStorage`) và chuyển lệnh qua `LoopbackEbspClient` (bật `HTTPS` SAN) về duy nhất cổng TLS `:9443`.

10. **Hệ thống chống SOS giả, chống dò mật khẩu brute-force, kiểm toán chống giả mạo và thu hồi quyền tức thời thế nào?**
    > *Trả lời:* `DEVICE_SOS` không bao giờ tự broadcast — server lấy tầng/zone từ phiên TLS, khử trùng 30 s, bền vững 30 phút qua restart và chờ Operator xác minh mới `Escalate`. `AuthRateLimiter` dùng token bucket theo IP trên cả `:9443` và HA `:9448`, kiểm **trước** Argon2id. Mọi sự kiện `audit_events` đều nối **chuỗi băm SHA-256 (`004`)** xác minh bằng `./run verify-audit` & nút Admin UI (bắt sửa 1 byte kể cả khi gỡ trigger). Khi Admin khóa tài khoản/thiết bị (`ADMIN_*_TOGGLE`), server đóng socket TLS trong **`3,5 ms`**, đồng thời Operator có **TTL phiên tuyệt đối `8h`** (`SESSION_TTL_EXPIRED`).

11. **ESP32-S3 không có kho CA gốc, không có Internet NTP và mất điện/failover HA thì xử lý thế nào?**
    > *Trả lời:* Firmware ghim **Internal Root CA (`certs/aegis-ca.crt`, `CN=AEGIS-BLD-A`)** lúc biên dịch bằng `gen_server_cert_h.py ../../certs/aegis-ca.crt` (không bao giờ gọi `setInsecure()`), nên tin cậy liền mạch **cả Primary lẫn Standby** qua failover HA (`282 ms` Standby TLS) mà không cần nạp lại firmware! Khi không có NTP, `clock_utc.cpp` nạp mốc biên dịch để mbedTLS kiểm hạn ban đầu, rồi kiểm chặt `SERVER_HELLO` `nonce`/`serverId` (từ chối nếu thiếu/null) và đồng bộ UTC từ `SERVER_HELLO.serverTime`. Mọi cảnh báo và `ACK_USER` offline đều ghi nguyên tử LittleFS (`/inbox.tmp` → `rename`) trước khi gửi — đã kiểm chứng thực tế cả `H09` (ACK offline gửi bù) lẫn **`H10`** (hard-reset offline nạp 15 tin `3,26 s` trước Wi-Fi).

12. **Cấu hình mật mã (Argon2id, secret thiết bị, TTL phiên, CAP XML-DSig) đã đạt chuẩn OWASP chưa và còn khoảng cách nào tới production?**
    > *Trả lời:* Ở Tier-2, nhóm đã nâng lên chuẩn OWASP/công nghiệp trên toàn hệ thống: **OWASP Argon2id `19 MiB` (`19.456 KiB`, `t=2, p=1`, RFC 9106)** là cấu hình **mặc định** (`ServerConfig.java`); cờ **`--unique-device-secrets`** tạo secret riêng nguyên tử (`0600`) cho từng thiết bị (bên cạnh `ADMIN_DEVICE_ENROLL` secret 1-lần); **Operator có TTL phiên tuyệt đối `8h`** + Bearer lưu RAM (zero `localStorage`); `/cap/{id}.xml` ký **W3C Enveloped CAP 1.2 XML-DSig (`RSA-SHA256`, duy nhất `[Transform.ENVELOPED]`)** và validate bằng `CAP-v1.2.xsd` (tắt XXE); `audit_events` bảo vệ bằng **SHA-256 Hash-Chain**. Các khoảng cách còn lại tới production cấp tập đoàn được ghi minh bạch ở Slide 16 & `SECURITY.md`: Internal Root CA chưa có OCSP/CRL hay HSM/KMS, `headHash` audit chưa neo ngoài DB (WORM), chưa có log-masking filter/quota frame tập trung, và CAP XML-DSig dùng khóa CA lab thay vì chứng thư định danh IPAWS-OPEN.

---

### Bảng số liệu thật cần thuộc lòng (100% có bằng chứng trong `docs/evidence/`, KHÔNG bịa số)

| Hạng mục | Con số đo thật | Nguồn bằng chứng (Commit / File) |
|---|---|---|
| **Tổng test tự động** | **695 / 695 PASS** (0 fail/err/skip): **609 Java / 85 XML** (`protocol` 57 · `core` 76 · `persistence` 81 gồm `5/5` native PG 18.3 · `network-lab` 67 · `server` 199 gồm `2/2` native PG 18.3 fencing, `5/5` HA epoch/failover, `AdminFrameBudgetTest`, `ServerPolishRegressionTest` · `client` 109 gồm `PopupActionController`, audio, `OperatorApp` search · `simulator` 20) + **61 Dashboard** (`node --test`, Vite 8.3.8 OK, `0` console error / `0` Three.js warning) + **25 Python** (`14 + 11`) + **`ESP32-S3 pio run` 0 lỗi** *(baseline `verify-2026-12-25.log`: `663/663` + PR #23 & PR #24 bổ sung `+32` test hồi quy)* | `docs/evidence/verify/verify-2026-12-25.log`, PR #23–#24 & `docs/reviews/tier2-hybrid-review.md` (`PASS`, 0 lỗi mở) |
| **500-client Sharded Fanout** | **500 thiết bị TLS** (`--fanout-workers 4`, Argon2id `19 MiB`, SQLite WAL, seed 42): auth **10,85 s** · `POST /api/publish` **`32,79 ms`** · **500/500 ACK (100%)**, **0 retry** · DB **`p50=428,30 ms / p95=828,97 ms / p99=855,13 ms`** (max `859,94 ms`) · `verify-audit` **VALID (`1.003/1.003` dòng)** | `docs/evidence/benchmark/tier2-500client-bench.json` (`runId=9e81b02c9c68`, 25/12/2026) |
| **Active-Standby HA (`kill -9` + Anti-Split-Brain)** | Failover 2 tiến trình thật (`--ha-failover-ms 2000`): **`1,99 s`** (`1.992,88 ms`, chuẩn) / **`2,39 s`** (`2.390,52 ms`, `--require-mtls`) / **`9,998 s`** (xuyên máy Mac→Win), 0 mất tin. **ESP32-S3 phần cứng thật:** Standby promoted **`2.910,4 ms`** → ESP32 phát hiện `:19443` qua UDP `:9999` **`3.052,4 ms`** → xác minh cert Standby qua Root CA **`282 ms`** → **`ONLINE` `3.630,7 ms`** → `SYNC` **`3.834,2 ms`**, 0 mất tin, **`14/14 VALID`** chuỗi audit (`RECOVERY` → `HA_PROMOTED`). Chống split-brain: **`haEpoch` đơn điệu `1→2→3`** + PG **`pg_try_advisory_lock`** (`2/2` native PG 18.3 PASS) | `docs/evidence/verify/smoke-2026-12-25.log`, `smoke-mtls-2026-12-25.log` & `docs/evidence/hardware/2026-12-25-tier2-zone-beacon.md` |
| **Multicast + TLS SYNC Pull (Bài 8 trung thực — 16 sub × 100 tin × 512 B)** | **`scoped10` (2/16 đúng phạm vi):** `MULTICAST_HINT_PLUS_TLS_SYNC` = **`500 frame / 163.901 B`** (0 TLS fetch ngoài phạm vi, 1.400 hint bỏ qua). So với unscoped `full100` pull (`3.300 / 1.134.238 B`): **`−84,8% frame / −85,5% byte`** (tránh 2.800 frame bão SYNC). So với cùng phạm vi `TCP_SCOPED_FANOUT` (`200 / 102.762 B`): **`+150,0% frame / +59,5% byte`** (kênh đánh thức phụ trợ, không thay TCP unicast theo phạm vi). **`full100` (16/16)** vs `TCP_FANOUT` (`1.600 / 822.144 B`): **`+106,3% frame / +38,0% byte`** | `docs/evidence/benchmark/fanout-tier2-scoped10.json` & `fanout-tier2-full100.json` (25/12/2026) |
| **Quy mô cấu trúc** | **37 `MessageType`** · **26 bảng (SQLite `001..004` == PG `db/pg/001..004`, `7/7` native PG 18.3 IT) + 2 trigger + SHA-256 hash-chain** · **9 cổng dịch vụ** · **40 phòng thật** (10×4) · **9 mẫu SOP** · **5 `Role`** · **480 thiết bị seed** · **34 thuật ngữ chuẩn** | `aegis-protocol`, `001`–`004`, `ServerStore.java`, `GLOSSARY.md` |
| **E1 — Ưu tiên chống nghẽn** | 100 client, 100 `INFO` (10.000 lượt) + 1 `CRITICAL`: trung vị `CRITICAL` **`176,5 ms`** (max `316,5 ms`) vs `INFO` **`10.939,5 ms`** (`9.932/10.000` `INFO` còn chờ khi 100% `CRITICAL` xong; 0 retry) | `docs/evidence/core/cdc4c40107b1.json` (`cefecfa`, 23/12/2026) |
| **E2 — Tải 100 & 150 client** | **100 client** (3 run): p50 `180,0–198,9 ms`, **p95 `297–322 ms`** (`297,2–321,9 ms`), p99 `305,5–333,4 ms`. **150 client** (3 run): p50 `213,6–255,6 ms`, **p95 `432–505 ms`** (`431,8–504,6 ms`), p99 `442,5–520,7 ms`. Cả 6 run **100% `ACK_RECEIVED`**, 0 retry | `docs/evidence/benchmark/*/summary.json` (`cefecfa`, 23/12/2026) |
| **E3 — Retry & Crash `kill -9`** | Không ACK → 4 lần thử → `FAILED`; offline → `FAILED` (4) → reconnect `SYNC` → `RECEIVED`; `kill -9` giữa retry (attempt 2 `RETRY_SCHEDULED`) → bật lại giao xong ở attempt 3 (`RECEIVED`) | `docs/evidence/core/cdc4c40107b1.json` (23/12/2026) |
| **E5 — `SYNC` lịch sử** | 1.000 tin cũ đã hủy + 100 tin đang hiệu lực → `SYNC` xong trong **`0,27 s`** (100 active, 0 tombstone rò) | `docs/evidence/core/cdc4c40107b1.json` (23/12/2026) |
| **Multicast hint-only trên `en0`** | *(Chỉ lớp datagram `ALERT_HINT`, chưa tính TLS fetch)* 8 sub × 200 tin × 512 B: TCP `1.600 writes / 823.872 B` (36 ms) vs Multicast `200 writes / 17.892 B` (25 ms) → **`−87,5%` lượt gửi / `−97,8%` byte nguồn**, nhận đủ **1.600/1.600** | `docs/evidence/benchmark/fanout-report.json` (23/12/2026, `en0`, TTL=1) |
| **ESP32-S3 Zone Beacon** | **RAM `17,9%`** (`58.572 / 327.680 B`) · **Flash `20,7%`** (`1.358.911 / 6.553.600 B`) · `pio run` **0 lỗi** · ghim `certs/aegis-ca.crt` + kiểm chặt `SERVER_HELLO` `nonce`/`serverId` · **12/12 bài thử phần cứng `H01–H12` PASS** (`EMERGENCY` `232,4 ms`, `Auto-Expiry` `15 s` TTL → `ALERT_EXPIRED` `+867,8 ms` → `ACK_CANCEL` `200,5 ms`, **`H10`** hard-reset LittleFS nạp 15 tin `3,26 s` trước Wi-Fi offline, Test A `20/20 VALID`) + **HA failover vật lý `3,63 s` PASS** (`282 ms` Standby TLS, `ALL_CLEAR` `419,8 ms`, `14/14 VALID`) | `verify-2026-12-25.log` & `docs/evidence/hardware/2026-12-25-tier2-zone-beacon.md` |
| **Ngắt phiên & SOS bền vững** | `adminUserToggle(false)` ngắt socket TLS `floor7` trong **`3,5 ms`** · Operator absolute session TTL **`8h`** (`SESSION_TTL_EXPIRED`) · `DEVICE_SOS` lưu JSON vào `audit_events` và tự tái nạp trong cửa sổ **`30 phút`** qua server restart (giữ nguyên 26 bảng) | `verify-2026-12-24.log` & `verify-2026-12-25.log` |

---

<a id="phu-luc"></a>
# PHỤ LỤC — TỪ ĐIỂN 34 THUẬT NGỮ, 37 `MessageType`, 26 BẢNG SQLITE/POSTGRESQL & 4 CƠ CHẾ LÕI

<a id="phu-luc-a-glossary"></a>
## Phụ lục A. 34 thuật ngữ nghiệp vụ chuẩn (`GLOSSARY.md`)

Cả 4 thành viên dùng nhất quán 34 thuật ngữ này (26 nền tảng + 8 Tier-2) trong slide, thuyết trình và trả lời vấn đáp:

| Nhóm | Thuật ngữ chuẩn (Nên dùng) | Từ cần tránh |
|---|---|---|
| **Không gian & Chủ thể (8)** | `Building` · `Floor` · `Zone` · `Zone Beacon` · `Workstation Client` · `Device` · `Operator` · `System Administrator` | *Site/campus/workspace · Level/story · Area/sector/channel · IoT node/board/sensor · User app/receiver/agent · Endpoint/node · Dispatcher/moderator · Superuser/root* |
| **Vòng đời Cảnh báo & Sự cố (7)** | `Incident` · `Alert` · `Priority Tier` · `SOP Template` · `Alert Revision` · `Cancellation` · `All-Clear` | *Event/ticket/case · Notification/broadcast/popup · Severity level/weight · Preset/macro/draft · Version/edit/patch · Delete/dismiss alert · Resolve/green mode* |
| **Giao nhận, Điểm danh & Báo khẩn (6)** | `Delivery` · `Receipt Acknowledgement` · `Human Acknowledgement` · `Safety Roll-Call` · `SOS Report` · `Escalation` | *Push/attempt/transmission · Transport ACK/read receipt · Seen/click/auto-ACK · Checklist/attendance · Panic alert/reverse broadcast · Auto-forward/relay* |
| **Quản trị, Tin cậy & Diễn tập (5)** | `Scoped Grant` · `Device Enrollment` · `Audit Trail` · `Advisory Hint` · `Drill` | *Role/permission flag/token · Auto-register/pairing · Debug log/console output · Fast broadcast/UDP alert · Fake alarm/mock alert* |
| **Sẵn sàng cao, Lưu trữ Lai & Chuỗi tin cậy (8 — Tier-2)** | `Active-Standby HA` · `Hybrid Persistence` · `Internal Root CA` · `Mutual TLS` · `Audit Hash-Chain` · `CAP XML-DSig` · `Sharded FanoutEngine` · `Eco GPU Mode` | *Active-Active cluster/master-slave · Dual-write DB · Self-signed cert · One-way TLS · Blockchain · Encrypted XML · Broadcast loop · Low-quality mode* |

---

<a id="phu-luc-b-protocol-db"></a>
## Phụ lục B. 37 `MessageType` EBSP/2.0 & 26 bảng (SQLite/PostgreSQL) + 2 trigger + SHA-256 Chain

### Đúng 37 `MessageType` (`aegis.protocol.MessageType`)

- **Phiên & Xác thực (7):** `HELLO`, `SERVER_HELLO`, `AUTH_OPERATOR`, `AUTH_DEVICE`, `AUTH_RESULT`, `LOGOUT`, `ERROR`.
- **Lệnh Sự cố & Cảnh báo (7):** `INCIDENT_CREATE`, `INCIDENT_TRANSITION`, `ALERT_CREATE`, `ALERT_PUBLISH`, `ALERT_UPDATE`, `ALERT_CANCEL`, `COMMAND_RESULT`.
- **Giao nhận, ACK, Sync & Heartbeat (9):** `ALERT_PUSH`, `ACK_RECEIVED`, `ACK_USER`, `CANCEL_PUSH`, `ACK_CANCEL`, `SYNC_REQUEST`, `SYNC_RESULT`, `HEARTBEAT`, `HEARTBEAT_ACK`.
- **Giám sát (5):** `STATUS_SUBSCRIBE`, `STATUS_SNAPSHOT`, `STATUS_DELTA`, `INCIDENT_EVENT`, `METRIC_SAMPLE`.
- **Quản trị & Mở rộng tương thích ngược `version == 2` (9):** `ADMIN_GRANT_APPROVE`, `ADMIN_GRANT_REVOKE`, `DEVICE_SOS`, `ALERT_STATUS`, `TEMPLATE_LIST`, `ADMIN_QUERY`, `ADMIN_DEVICE_ENROLL`, `ADMIN_DEVICE_TOGGLE`, `ADMIN_USER_TOGGLE`.

### Đúng 26 bảng SQLite + 2 trigger append-only

- **`001_base_schema.sql` (12 bảng lõi):** `buildings`, `floors`, `users`, `role_grants`, `devices`, `alerts`, `alert_targets`, `deliveries`, `delivery_attempts`, `device_acks`, `audit_events`, `alert_approvals`.
- **`002_showcase_expansion.sql` (14 bảng mở rộng):** `zones`, `zone_devices`, `incidents`, `incident_events`, `incident_alerts`, `alert_revisions`, `alert_templates`, `alert_template_locales`, `alert_operations`, `operation_receipts`, `network_fault_runs`, `network_fault_events`, `metrics_samples`, `demo_scenarios`.
- **`003_audit_append_only.sql` (2 trigger do `MigrationRunner.migrate()` áp dụng tự động):** `audit_events_no_update` và `audit_events_no_delete` — chặn tuyệt đối mọi thao tác `UPDATE`/`DELETE` trên bảng `audit_events`.
- **`004_audit_hash_chain.sql` & `db/pg/001..004` (Tier-2, vẫn đúng 26 bảng):** bổ sung cột `seq_no` (`UNIQUE INDEX idx_audit_events_seq_no`), `prev_hash`, `entry_hash` (SHA-256 mã hóa độ dài `<len>:<val>;` / `null;`) trên `audit_events` cho cả SQLite WAL lẫn PostgreSQL 17/18.

---

<a id="phu-luc-c-co-che-loi"></a>
## Phụ lục C. Tóm tắt kỹ thuật 4 cơ chế cốt lõi

1. **SOS bền vững 30 phút qua server restart:** `MessageRouter.deviceSos()` xác minh `deviceId == session.deviceId()`, gắn tầng/zone từ phiên TLS, khử trùng trong `30 s` (`SOS_DEDUP_WINDOW`), lưu vào hàng đợi `StatusFeedService.sosReports` (`SOS_MAX = 10`, `SOS_TTL = 30m`) và ghi JSON đầy đủ (`sosId, deviceId, deviceCode, floorNumber, zoneCode, zoneLabel, kind, note, at`) vào `audit_events` (`action='DEVICE_SOS'`, `outcome='OK'|'DUPLICATE'`). Khi server khởi động lại, `StatusFeedService.init()` → `restoreSosReports()` gọi `ServerStore.recentSosReports(now - 30m, 10)` (chỉ lấy `outcome='OK'`, khử trùng `sosId`) để dựng lại nguyên vẹn các báo cáo SOS mà không cần sửa schema 26 bảng.
2. **Khóa tài khoản/thiết bị đóng socket TLS tức thì (`3,5 ms`):** `AdminService.toggleUser()` cấm tự khóa tài khoản của chính mình, ghi `users.enabled=0` + bản ghi `audit_events` (`USER_DISABLED`) trong 1 giao dịch `BEGIN IMMEDIATE`; ngay sau khi commit, `MessageRouter.adminUserToggle()` gọi `sessions.closeUser(targetId)` đóng ngay mọi socket `OPERATOR` đang mở của tài khoản đó (`adminDeviceToggle(false)` gọi `sessions.closeDevice(targetId)` tương tự). Ngoài ra `MessageRouter.revoked()` vẫn kiểm lại DB trên mọi lệnh hậu auth.
3. **Lệnh kép `All-Clear` 1 chạm (ADR 0002):** Kết hợp 2 lệnh EBSP/2.0 có sẵn (tương thích 100% ESP32-S3, không đổi máy trạng thái DB): (a) `ALERT_CANCEL` tạo tombstone + đẩy `CANCEL_PUSH` tắt còi/đóng popup và chặn hồi sinh khi `SYNC` (trên `/api/all-clear`, nếu thiếu `floor`/`zone` sẽ tự suy luận qua `store.alertScope(alertId)`); (b) nếu `sendNotice != false`, phát tiếp `ALERT_PUBLISH` mức `INFO`, `category="ALL_CLEAR"`, tự hết hạn sau `10 phút` (`+600 s`), xuất CAP 1.2 `<responseType>AllClear</responseType>`, `urgency="Past"`, `severity="Minor"`.
4. **`AlertHint` scoped Ed25519 (chống giả mạo & chống bão `SYNC`):** `AegisServer` tạo cặp khóa Ed25519 (`HintSigner`), phát khóa công khai X.509 SPKI Base64 **chỉ qua `AUTH_RESULT.hintPublicKey` trên TLS ghim chứng chỉ**. Sau mỗi lần publish/update commit xong, server ký chuỗi `ALERT_HINT|alertId|revision|serverId|issuedAt` (toàn tòa) hoặc `...|floor|zone` (theo phạm vi — khớp byte-for-byte giữa Java và `firmware/zone-beacon/src/hint_listener.cpp`). Thiết bị xác minh chữ ký + cửa sổ `±30 s` (`MAX_SKEW_MILLIS = 30_000`) rồi kiểm tra `matchesScope(deviceFloor, deviceZone)` để bỏ qua mọi hint ngoài phạm vi trước khi gọi `SYNC_REQUEST`.
