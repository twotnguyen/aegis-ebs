# Hồ sơ Thuyết trình & Bảo vệ Đồ án AEGIS-EBS — Hệ sinh thái Thực tế Tier-2 (2A + Hybrid)

> **Học phần:** CMP180 — Lập trình mạng máy tính (HUTECH)  
> **Giảng viên hướng dẫn:** ThS. Nguyễn Văn Cẩn  
> **Nhóm thực hiện:** Nguyễn Ngọc Tình (TV1) · Bùi Thanh Long Ẩn (TV2) · Nguyễn Hoàng Tùng (TV3) · Võ Thành Đông (TV4)  
> **Cấu trúc chấm điểm:** Nền tảng Lập trình mạng **70%** · Mức độ hoàn thiện, chuyên nghiệp (giao diện, chức năng & tính ứng dụng thực tế) **30%**
>
> ⚠️ **SIMULATION / TRAINING ONLY.** Nguyên mẫu học thuật phục vụ môn học; không thay thế hệ thống PCCC hoặc thiết bị an toàn sinh mạng đã được chứng nhận.

Tài liệu này tổng hợp ngắn gọn, bám sát đúng **4 trụ cột / câu hỏi trọng tâm giảng viên yêu cầu trình bày** trong **12–15 phút bảo vệ** (kịch bản chuẩn **13,0 phút**: **5,5p slide + 7,0p demo sống hệ sinh thái 5+ thiết bị + 0,5p kết luận**, cộng đòn chốt Q&A `kill -9` HA Failover), kèm dẫn chứng mã nguồn và số liệu kiểm chứng độc lập ngày **28/12/2026** tại [`verify-2026-12-28.log`](../evidence/verify/verify-2026-12-28.log):
- **Kiểm thử tự động: `730 / 730` PASS** (`0` fail, `0` error, `0` skip) = **`618` Java** (`aegis-protocol` 58 · `aegis-core` 76 · `aegis-persistence` 81 [26 bảng, 5/5 native PG 18.3] · `aegis-network-lab` 67 [đã sửa lỗi nhân đôi multicast 2 tuyến macOS] · `aegis-server` 207 [`PostIncidentReportTest` 4/4, `FacilityReportProtocolTest` 4/4, PG 2/2, HA 5/5] · `aegis-client` 109 · `aegis-simulator` 20) + **`68` Dashboard** (`node --test`, Vite 8.3.8 OK, 0 console error) + **`25` Python** (`14 + 11`) + **`19` Flutter** (`18` unit/widget + `1` LIVE Dart↔Java 24 TLS 1.3 interop, `flutter analyze` 0 issues, `AEGIS-EBS.app` `51,5 MB`).
- **Firmware ESP32-S3 (`pio run`):** **`8 / 8` env PASS** (`zone-beacon` RAM `18,0%` `58.988 B`, Flash `21,0%` `1.374.663 B` tích hợp cảm biến lửa **KY-026** `GPIO 14/2` & khí/khói **MQ-2** `GPIO 1` + `hw-test` `7/7`). Bằng chứng đo phần cứng thật **`12/12` `H01–H12` + HA `kill -9` `3,63 s`** lưu tại [`2026-12-25-tier2-zone-beacon.md`](../evidence/hardware/2026-12-25-tier2-zone-beacon.md); mạch cảm biến `KY-026`/`MQ-2` đã biên dịch sạch và sẵn sàng kiểm tra bàn thử vật lý trước giờ bảo vệ.
- **Kiểm chứng chống sửa đổi Audit & Bằng chứng trực quan mới:** `./run demo tamper-check` bắt ngay sai lệch 1 byte ở `seq=6` (`exit 1 BROKEN`) trong khi giữ tệp `aegis.db` đang chạy nguyên vẹn byte-by-byte (`VALID 10/10`); 2 ảnh chụp thực tế mới [`post-incident-report.png`](../evidence/app-v2/post-incident-report.png) và [`web-3d-twin-v2.png`](../evidence/app-v2/web-3d-twin-v2.png) (0 console error).

---

## 1. Trụ cột 1 — Mô hình của dự án là gì? *(TV1 · Slide 3)*

**AEGIS-EBS** được xây dựng theo **mô hình Client–Server 4 mặt phẳng sẵn sàng cao (Active-Standby HA) kết hợp Hệ sinh thái 5 đầu cuối đồng bộ trên mạng LAN nội bộ (100% offline)**, sử dụng **giao thức ứng dụng tự thiết kế EBSP/2.0 (40 loại thông điệp)** chạy trực tiếp trên **Java Socket (`SSLServerSocket` / `SSLSocket`)**, không dùng message broker hay cloud push làm kênh chính. Hệ thống hỗ trợ hai chế độ lưu trữ dùng chung **đúng 26 bảng** (`db/001..004 == db/pg/001..004`): **Edge mặc định zero-Docker** (SQLite WAL + Active-Standby HA TLS `:9448`) và **Enterprise Hybrid** (`--db-type postgres`, PostgreSQL 18.3 + HikariCP + khóa lãnh đạo `pg_try_advisory_lock`).

```mermaid
flowchart TB
  subgraph P1["1. Command Plane (Điều hành, Quản trị & Host Server)"]
    MAC_APP["AEGIS-EBS.app (macOS 51,5 MB · Flutter Native)<br/>Tab Máy chủ Mac: Pre-Flight 6 Đèn xanh · Auto-SAN --reissue-server · QR IP"]
    OP_CLI["Flutter Command Console (Win/Mac/Mobile) & JavaFX OperatorApp<br/>TLS/mTLS :9443 · 9 SOP · Facility Reports · Biên bản HTML/CSV"]
    WEB_UI["Web 3D Digital Twin (:5173 · 7 Tabs · Eco GPU · 0 Error)<br/>SOS (KY-026/MQ-2) + Facility Reports + Post-Incident HTML/CSV"]
    BRIDGE["Java WebBridgeServer (127.0.0.1:9445 · RAM-only Bearer 8h)<br/>Loopback TLS :9443 · /api/reports/post-incident · /api/admin/audit/verify"]
    WEB_UI -->|HTTP Loopback + Origin Check| BRIDGE
  end

  subgraph CORE["3. Core, HA & Hybrid Persistence (Java 24 · Internal Root CA)"]
    GW["TlsGateway :9443 (TLS 1.3 / mTLS)<br/>EBSP/2.0 (40 loại · ≤64 KiB · ADMIN_QUERY/REPORT_LIST ≤50 KiB)"]
    RTR["MessageRouter + AuthRateLimiter + ScopedRBAC (8h TTL)"]
    ENG["AlertService · PriorityScheduler · Sharded FanoutEngine (4 workers) · PostIncidentReportBuilder"]
    HA["Active-Standby HA TLS :9448<br/>VACUUM INTO + haEpoch (1→2→3) + PG Advisory Lock"]
    DB[("Hybrid đúng 26 bảng (001..004)<br/>Edge: SQLite WAL  |  Enterprise: PG 18.3 HikariCP<br/>Outbox + SHA-256 Audit Chain (gồm Facility Report)")]
    OBS["WS/WSS :9444 · TLS RMI :9446 (JEP 290) · HTTP CAP XML-DSig/Metrics :9447 · TLS Archive :9449"]
    GW --> RTR --> ENG --> DB
    ENG --> OBS
    HA <--> DB
  end

  subgraph P2["2. Delivery Plane (5 Đầu cuối đồng bộ)"]
    FLUTTER["Flutter Workstation & Mobile Client (.app / .exe / .apk)<br/>dart:io SecureSocket ghim aegis-ca.crt · Chạy nền Tray · 4 tầng + Mute 30s · Offline Queue"]
    CL_FX["JavaFX ClientApp (109 tests bảo toàn)"]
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

### Ba nguyên tắc bất biến của mô hình (ADR-0001 → ADR-0006)

1. **Một lõi mạng Java 24 (`:9443` + 9 cổng CMP180) phục vụ 5 đầu cuối qua chuẩn giao thức duy nhất:** Toàn bộ **Flutter Native Desktop/Mobile (`dart:io` `SecureSocket` + `RawDatagramSocket`, ADR-0004)**, **JavaFX (`OperatorApp`/`ClientApp`)**, **Web 3D Digital Twin** (qua Java `WebBridgeServer :9445`), **Simulator** và **ESP32-S3** đều quy về một mặt phẳng TLS `:9443` tin cậy **Internal Root CA (`certs/aegis-ca.crt`)**. Không mở cổng HTTP/WS thứ hai cho thiết bị, không phá vỡ 70% nền tảng CMP180.
2. **Đúng 26 bảng đồng nhất (`001..004`), Durable-first & Active-Standby HA chống split-brain:** Server ghi trạng thái + nối chuỗi băm **SHA-256 Audit Chain** (`004`) xuống DB trước khi đẩy qua `FanoutEngine` 4 shard; ngay cả vòng đời 2 chiều **`Facility Report`** (ADR-0005) cũng tái chiếu trực tiếp từ `audit_events` để bảo toàn tuyệt đối **26 bảng** và thừa hưởng niêm phong SHA-256 + nhân bản HA. Khi Primary sập (`kill -9`), Standby `:9448` tự thăng cấp với `haEpoch` đơn điệu (`1→2→3`) hoặc khóa phân tán `pg_try_advisory_lock`.
3. **Human-in-the-Loop & Không tự quảng bá từ thiết bị (ADR-0006):** Mọi đầu cuối (kể cả **ESP32-S3 gắn cảm biến KY-026/MQ-2**) chỉ có quyền bật **Local Pre-Alarm** tại phòng và gửi `DEVICE_SOS` / `Facility Report` về trung tâm chỉ huy; quyền phát **Alert** diện rộng luôn thuộc về **Operator** có **Scoped Grant** kiểm từ DB.

*(Chi tiết định nghĩa thuật ngữ xem [`GLOSSARY.md`](../../GLOSSARY.md); quyết định kiến trúc xem [`docs/adr/0001`](../adr/0001-unified-tls-command-plane.md)–[`0006`](../adr/0006-sensor-local-prealarm-and-hitl-escalation.md).)*

---

## 2. Trụ cột 2 — Các chức năng chính & nâng cao có tính thực tế, ứng dụng cao *(TV2 · Slide 4–5)*

### A. Chức năng chính (đáp ứng 6/6 yêu cầu cốt lõi của đề tài · `730/730 PASS`)

1. **Phát cảnh báo đa đích hiệu năng cao:** Sharded `FanoutEngine` (4 worker theo `deviceId`) phát qua TLS `:9443` tới tòa nhà, tầng hoặc 40 phòng thật (`480` thiết bị seed), đóng băng `target snapshot` ngay lúc phát — đo thật **`500/500 ACK`** (0 retry, publish `32,79 ms`, DB `p95 = 828,97 ms`).
2. **Phân cấp ưu tiên chống nghẽn:** 4 mức `CRITICAL > EMERGENCY > WARNING > INFO`, `PriorityScheduler` (`MAX_BURST = 8`) — đo thật **E1: `CRITICAL` `176,5 ms`** vượt 10.000 `INFO` (`10,9 s`).
3. **Xác nhận 2 tầng & Điểm danh an toàn (`Safety Roll-Call`):** Tách `ACK_RECEIVED` (đã lưu bền vào SQLite/LittleFS) khỏi `ACK_USER` (người tại phòng bấm nút); hiển thị đích danh từng phòng/thiết bị chưa xác nhận.
4. **Gửi lại bền bỉ & Sẵn sàng cao Active-Standby HA:** Backoff `3s / 6s / 12s + jitter` (4 lần → `FAILED`), SQL rank guard + tombstone, `SYNC` `0,27 s`, `RecoveryScanner`, và **Active-Standby HA `:9448`** (`1,99 s` chuẩn / `2,39 s` mTLS / `3,63 s` ESP32-S3 thật / `9,998 s` Mac→Win, 0 mất tin).
5. **Phân quyền Scoped RBAC & Bảo mật chiều sâu:** 5 vai trò kiểm từ DB mỗi lệnh; Internal Root CA + `--require-mtls`; **OWASP Argon2id `19 MiB`**; Operator `8h` TTL + RAM-only Bearer; `ADMIN_QUERY`/`REPORT_LIST <= 50 KiB`; khóa tài khoản/thiết bị đóng socket TLS ngay (**`3,5 ms`**).
6. **Nhật ký chống sửa đổi & Chuẩn mở:** `audit_events` append-only nối **SHA-256 Audit Hash-Chain** (`004`, kiểm chứng sống bằng `./run demo tamper-check` bắt sửa 1 byte ở `seq=6`), **OASIS CAP 1.2 W3C Enveloped XML-DSig**, **Prometheus `/metrics`**, **TLS RMI `:9446`** và **TLS `AlertArchive :9449`** (JEP 290).

### B. Chức năng nâng cao có tính thực tế doanh nghiệp cao (Mới hoàn thiện 28/12/2026)

1. **Phần mềm cài đặt thực thụ đa nền tảng (`AEGIS-EBS.app` 51,5 MB · `.exe` · `.apk` · ADR-0004):**
   - **Desktop chạy nền thật:** Đóng cửa sổ (`X`) tự ẩn xuống Menu Bar / System Tray (khiên đổi màu xanh/vàng/đỏ), hỗ trợ *Launch at Login*, tự hiển thị **4 tầng theo `Priority Tier`** — `INFO`/`ALL_CLEAR` gọn nhẹ, `WARNING` thẻ góc phải, `EMERGENCY` nổi giữa màn hình, `CRITICAL` **tự bật toàn màn hình đỏ đè mọi ứng dụng + nút Tắt tiếng còi tạm thời 30 giây (`Mute 30s`)** nhưng vẫn giữ khóa xác nhận `ACK_USER`.
   - **Đổi mạng Nhà ↔ Hotspot không mất chứng chỉ & Zero-CLI:** Tab **Máy chủ Mac** trên `AEGIS-EBS.app` tích hợp **Pre-Flight 6 đèn xanh**, **QR IP Server**, nút **Demo sửa 1 byte Audit (Sandbox)** và tự chạy **`--reissue-server`** tái ký SAN theo IP LAN mới mà **giữ nguyên Internal Root CA `aegis-ca.crt`**. Đầu cuối có hồ sơ mạng + **Test kết nối 4 bước** (TCP → TLS/Root CA/SAN → `SERVER_HELLO` nonce/RTT → `AUTH_DEVICE`).
   - **Đóng gói tự động đa OS:** Workflow GitHub Actions [`.github/workflows/release-apps.yml`](../../.github/workflows/release-apps.yml) dựng sẵn `AEGIS-EBS-Windows-x64.zip` + `AEGIS-EBS-Android.apk` (kèm `scripts/build-windows-app.ps1`).
2. **Báo sự cố vận hành 2 chiều (`Facility Report` — 40 loại thông điệp EBSP/2.0 · ADR-0005):**
   - Tách riêng sự cố hằng ngày (*mất mạng, mất điện, rò nước, hỏng máy*) khỏi báo khẩn sinh mạng `SOS`: tách **phòng gửi** (lấy cứng từ phiên TLS chống giả mạo) khỏi **phòng/thiết bị bị ảnh hưởng** (hỗ trợ báo hộ phòng mất mạng), lưu **hàng đợi ngoại tuyến SQLite** khi chính máy gửi rớt mạng, theo dõi vòng đời `OPEN → ACKNOWLEDGED → IN_PROGRESS → RESOLVED / ESCALATED` và đẩy cập nhật **`REPORT_UPDATE`** trực tiếp về máy nhân viên + Web 3D Twin mà **không thêm bảng DB thứ 27**.
3. **Cảm biến lửa `KY-026` & khí/khói `MQ-2` trên ESP32-S3 với Local Pre-Alarm + HITL Escalation (ADR-0006):**
   - Thiết kế chống báo giả và an toàn khi rút dây: `KY-026` (`GPIO 14` `INPUT_PULLUP`, `LOW >= 800 ms`), `MQ-2` (`GPIO 1`, tự hiệu chuẩn nền 15 giây `baselineMv >= 80 mV`, kích hoạt `>= +350 mV` liên tục `>= 1500 ms`), cooldown độc lập 60 giây.
   - Kích hoạt **Local Pre-Alarm** tức thì tại phòng (còi + LED đỏ + khung đỏ TFT có nút chạm tắt còi cục bộ) đồng thời gửi `DEVICE_SOS` (`kind="SENSOR_FIRE"|"SENSOR_GAS"`) gắn huy hiệu `🔥 Cảm biến lửa KY-026` / `💨 Cảm biến khí MQ-2` trên Command Console & Web 3D Twin để Operator bấm **1 chạm `Escalate`** phát `CRITICAL` toàn tầng → `ALL-CLEAR` xanh lá.
4. **Biên bản Hậu kiểm Sự cố & Roll-Call (HTML/PDF + UTF-8 BOM CSV + Con dấu SHA-256):**
   - `GET /api/reports/post-incident?alertId=<id>&format=html|csv` (bảo vệ Bearer + loopback TLS RBAC `401/403/404`, XSS-escaped) và bộ xuất thuần Dart trên Flutter `CommandConsoleScreen` (chạy từ bất kỳ laptop Windows/Mac nào trong LAN) — tổng hợp lịch sử cảnh báo, `p50/p95/p99`, Roll-Call chi tiết, SOS cảm biến/Facility Reports và **Con dấu toàn vẹn SHA-256 Audit Hash-Chain (`VALID`, `headHash`)** phục vụ bàn giao Ban quản lý ([`post-incident-report.png`](../evidence/app-v2/post-incident-report.png)).

---

## 3. Trụ cột 3 — Ưu điểm nổi bật của dự án *(TV4 · Slide 13)*

### So sánh trực diện, trung thực với hai hướng làm phổ biến

| Tiêu chí | App Socket Chat / UDP Broadcast cơ bản | App dùng Cloud Push (Firebase) / MQTT Broker | **AEGIS-EBS — Hệ sinh thái Thực tế Tier-2** |
|---|---|---|---|
| **Nền tảng LTM (70%)** | Thường chỉ dừng ở TCP text hoặc UDP 1 chiều | Broker/Cloud che khuất socket, framing, retry | **Tự cài đặt trọn vẹn EBSP/2.0 (40 loại)** đủ 9/9 bài CMP180 + **HA TLS `:9448`** + **TLS RMI `:9446` & Archive `:9449`** (JEP 290) + Flutter `dart:io` nối thẳng TLS/UDP |
| **Mất Internet & Sập nút** | Dễ mất gói, server chết là mất toàn bộ trạng thái | **Tê liệt** khi đứt Internet hoặc sập cloud | **100% LAN offline** (5 đầu cuối) + **Active-Standby HA `1,99 s` / ESP32 `3,63 s` / Mac→Win `9,998 s`** + Hybrid PG 18.3 + hàng đợi offline `Facility Report` |
| **Xác nhận & Quy mô** | Chỉ dựa TCP ACK (mới tới bộ đệm OS) | Chỉ biết app nhận, không điểm danh người đọc | **ACK 2 tầng tách biệt** (`ACK_RECEIVED` ≠ `ACK_USER`) + **Live Roll-Call** + **Biên bản Hậu kiểm HTML/CSV** + Sharded Fanout **`500/500 ACK`** |
| **Bảo mật & Hậu kiểm** | Gửi bản rõ, ai trong LAN cũng giả mạo được | Phụ thuộc cấu hình bên thứ ba | **Internal Root CA (`--reissue-server` đổi mạng không mất CA) + mTLS**, **Argon2id `19 MiB`**, **SHA-256 Audit Chain + Tamper Sandbox**, **CAP 1.2 XML-DSig**, **`closeUser` `3,5 ms`** |
| **Tính thực tế & Trải nghiệm** | Thường chỉ có 1 màn hình console | Thiếu phần cứng tự chủ & không dùng hằng ngày | **Hệ sinh thái 5 đầu cuối:** phần mềm chạy nền `.app`/`.exe`/`.apk` (`Mute 30s`, Pre-Flight 6 đèn xanh) + **Web 3D Eco GPU** (`0` error) + **ESP32-S3 + KY-026/MQ-2** (Local Pre-Alarm + HITL) + **9 SOP & `Facility Report`** |

---

## 4. Trụ cột 4 — Đánh giá mức độ hoàn thiện (70% LTM · 30% Thực tế) *(TV4 · Slide 14–16)*

### A. Đánh giá Kiến thức nền tảng Lập trình mạng (70% — Phủ 9/9 Bài CMP180)

Chi tiết ánh xạ từng class, test và lệnh demo xem [`COURSE-MAP.md`](COURSE-MAP.md). Điểm nhấn nổi bật:
- **Bài 1–2:** **9 cổng mạng** phân tầng; `FrameCodecImpl` (`4B BE + UTF-8 JSON`, `readFully()`, chặn `> 64 KiB` trước cấp phát, `58/58` protocol tests, **40** loại thông điệp, ngân sách `ADMIN_QUERY`/`REPORT_LIST <= 50 KiB`).
- **Bài 3–4:** Virtual threads + Sharded `FanoutEngine` 4 worker (`500/500 ACK`, 0 retry), `BoundedWriterQueue(256)`, `detectLanAddress()` lọc NIC ảo đa HĐH.
- **Bài 5–6:** `TlsGateway :9443` (Internal Root CA / mTLS + live Dart↔Java TLS 1.3 interop PASS), **`HaReplicationServer :9448`** (`haEpoch` + PG `pg_try_advisory_lock`, `5/5` HA + `7/7` native PG ITs), và **TLS `AlertArchive :9449`** (`Semaphore(16)` + JEP 290 `ObjectInputFilter`, `10/10` tests).
- **Bài 7–8–9:** UDP Discovery `:9999` (`discoverTrusted()` + `SERVER_HELLO` nonce/serverId trên Java, Flutter & ESP32), Scoped Ed25519 Multicast `239.10.10.10:9998` (**`67/67` `aegis-network-lab` PASS** sau khi khử trùng lặp `(subscriber, seq)` trên macOS 2 tuyến mạng; đánh đổi E2E trung thực `−84,8%/−85,5%` vs Full 100% pull, `+59,5% B` vs `TCP_SCOPED_FANOUT`), và **TLS RMI `:9446`** (JEP 290 cả 3 phía + mTLS/`--rmi-token`).

### B. Đánh giá Mức độ hoàn thiện, Chuyên nghiệp & Tính ứng dụng (30%)

| Khía cạnh | Kết quả kiểm chứng độc lập (`28/12/2026`) | Bằng chứng cụ thể |
|---|---|---|
| **Kiểm thử tự động toàn hệ sinh thái** | **`730 / 730` PASS** (`0` fail/error/skip): **`618` Java** (`protocol` 58 · `core` 76 · `persistence` 81 [26 bảng, 5/5 PG] · `network-lab` 67 · `server` 207 [`PostIncidentReportTest` 4/4, `FacilityReportProtocolTest` 4/4, PG 2/2, HA 5/5] · `client` 109 · `simulator` 20) + **`68` Dashboard** (`node --test`, Vite 8.3.8 OK, 0 error) + **`25` Python** (`14 + 11`) + **`19` Flutter** (`18` unit/widget + `1` LIVE Dart↔Java TLS 1.3, `flutter analyze` 0 issues). | [`verify-2026-12-28.log`](../evidence/verify/verify-2026-12-28.log) |
| **Đóng gói đa OS & Công cụ thực chiến** | `AEGIS-EBS.app` (**51,5 MB**, SHA-256 `aegis-ca.crt` khớp 100%); GitHub Actions `.github/workflows/release-apps.yml` đóng gói `AEGIS-EBS-Windows-x64.zip` & `AEGIS-EBS-Android.apk` (+ `scripts/build-windows-app.ps1`); Pre-Flight 6 đèn xanh; `./run demo tamper-check` PASS (bắt 1-byte flip `seq=6`, live DB bất biến `VALID`). | [`verify-2026-12-28.log`](../evidence/verify/verify-2026-12-28.log) · [`post-incident-report.png`](../evidence/app-v2/post-incident-report.png) · [`web-3d-twin-v2.png`](../evidence/app-v2/web-3d-twin-v2.png) |
| **Phần cứng thật ESP32-S3 + Cảm biến** | Biên dịch PlatformIO **`8 / 8` env PASS** (`zone-beacon` RAM `18,0%` `58.988 B`, Flash `21,0%` `1.374.663 B` tích hợp KY-026 & MQ-2 + `hw-test` `7/7`). Mốc kiểm chứng phần cứng thật **`12/12` `H01–H12` + HA `kill -9` `3,63 s`** ghi nhận tại `2026-12-25-tier2-zone-beacon.md`; phần thử bench vật lý KY-026/MQ-2 sẵn sàng kiểm tra trước buổi bảo vệ. | [`verify-2026-12-28.log`](../evidence/verify/verify-2026-12-28.log) · [`2026-12-25-tier2-zone-beacon.md`](../evidence/hardware/2026-12-25-tier2-zone-beacon.md) |
| **Hiệu năng & HA thực đo** | `500/500 ACK` (0 retry, publish `32,79 ms`, DB `p95=828,97 ms`, `1.003/1.003` audit VALID); HA `kill -9` `1,99 s` chuẩn / `2,39 s` mTLS / `3,63 s` ESP32-S3 / `9,998 s` Mac→Win (`402/402 VALID`), 0 mất tin; E1 `CRITICAL` `176,5 ms` vs `INFO` `10,9 s`; E5 `SYNC` `0,27 s`. | `tier2-500client-bench.json` · `smoke-2026-12-25.log` · `cdc4c40107b1.json` |

### C. Bốn giới hạn còn lại trung thực & Hướng phát triển

1. **Cửa sổ RPO ngắn ở Edge SQLite HA & giới hạn iOS LAN nền:** Snapshot `VACUUM INTO` có thể mất giao dịch giữa hai nhịp nếu Primary sập đột ngột (chế độ Hybrid PostgreSQL 18.3 + `pg_try_advisory_lock` đã xóa cửa sổ này); trên di động 100% LAN offline không Cloud Push, Android duy trì kết nối nền bằng Foreground Service còn iOS bị HĐH tạm treo socket nền và tự đồng bộ đủ qua `SYNC_REQUEST` ngay khi mở app.
2. **Internal Root CA chưa có OCSP/CRL & Neo `headHash` ngoài DB:** Phù hợp môi trường LAN đồ án; sản xuất thực tế cần KMS/HSM, OCSP/CRL, neo `headHash` ra kho WORM ngoài DB và quota frame/giây.
3. **Multicast LAN `TTL=1` & Đánh đổi lưu lượng pull:** Phụ thuộc cấu hình IGMP router; phép đo E2E minh bạch cho thấy scoped hint + TLS pull tốn `+59,5%` byte so với `TCP_SCOPED_FANOUT`, khẳng định multicast là kênh đánh thức phụ trợ chứ không thay thế TLS unicast.
4. **Nguyên mẫu 1 board ESP32-S3 + KY-026/MQ-2 & Phạm vi học thuật:** Board lõi đã vượt `12/12` `H01–H12` + HA `3,63 s`; firmware tích hợp cảm biến KY-026/MQ-2 đã biên dịch sạch (`8/8` env PASS, dùng ngưỡng tương đối mV, chưa hiệu chuẩn ppm công nghiệp) và cần một lượt thử bàn vật lý trước giờ bảo vệ; hệ thống là nguyên mẫu **`SIMULATION / TRAINING`**, chưa có OTA ký số hàng loạt.

---

## 5. Kịch bản thuyết trình 13,0 phút (12–15 phút) & Phân vai TV1–TV4

*(Khớp 1:1 với [`SLIDES.md`](SLIDES.md) và [`DEMO-DEFENSE-ECOSYSTEM.md`](../guides/DEMO-DEFENSE-ECOSYSTEM.md) — **5,5p Slide (10 slide trọng tâm) + 7,0p Demo sống (4 cảnh · 5+ thiết bị) + 0,5p Kết luận = 13,0 phút**, dư 2 phút dự phòng trong khung 12–15 phút.)*

| Mốc thời gian | Thời lượng | Nội dung | Phụ trách | Màn hình / Tài liệu |
|---|---:|---|---|---|
| **00:00 – 01:05** | 1,1p | **Slide 1** (`730/730 PASS · 5 Đầu cuối · ESP32 + KY-026/MQ-2` + mở bài 15s) & **Slide 3** (**Trụ cột 1 — Mô hình Tier-2 & Hệ sinh thái 5 đầu cuối**) | **TV1** | `SLIDES.pptx` (Slide 1, 3) |
| **01:05 – 02:35** | 1,5p | **Slide 4** (**Trụ cột 2A — 6/6 chức năng chính**) & **Slide 5** (**Trụ cột 2B — Chức năng nâng cao thực tế: App chạy nền, Facility Report, KY-026/MQ-2, Biên bản HTML/CSV**) | **TV2** | `SLIDES.pptx` (Slide 4, 5) |
| **02:35 – 03:40** | 1,1p | **Slide 6** (EBSP/2.0 · **40** loại · `SERVER_HELLO` nonce) & **Slide 7** (Luồng 6 bước · Sharded Fanout · `500/500 ACK`, E1 `176,5 ms`, HA `1,99 s`) | **TV1** | `SLIDES.pptx` (Slide 6, 7) |
| **03:40 – 05:30** | 1,8p | **Slide 13** (**Trụ cột 3 — Ưu điểm**) · **Slide 14** (**Trụ cột 4A — 70% Bài 1–9**) · **Slide 15** (**Trụ cột 4B — 30% · `730/730 PASS` · 5 đầu cuối**) · **Slide 16** (4 hạn chế trung thực) | **TV4** | `SLIDES.pptx` (Slide 13–16) |
| **05:30 – 06:30** | **1,0p** | **Demo Cảnh 1:** `AEGIS-EBS.app` Zero-CLI → **Pre-Flight 6 đèn xanh** (Hotspot + `--reissue-server` giữ Root CA) → Web 3D Twin `ONLINE` | **TV1** | MacBook (`AEGIS-EBS.app` + 3D Twin) |
| **06:30 – 08:00** | **1,5p** | **Demo Cảnh 2:** **`Facility Report` 2 chiều** (Điện thoại báo hộ `F06-A` mất mạng → Win 1 xử lý `IN_PROGRESS → RESOLVED` → Điện thoại nhận `REPORT_UPDATE` + Web 3D thẻ vàng) | **TV3, TV2** | Điện thoại + Win 1 + Web 3D |
| **08:00 – 11:00** | **3,0p** | **Demo Cảnh 3:** **KY-026/MQ-2** ESP32-S3 → **Local Pre-Alarm** + `SENSOR_FIRE` SOS → **1-chạm `Escalate` `CRITICAL`** Tầng 5 → Win 2 & Mobile full đỏ + **Mute 30s**, **Win 3 (T7) im lặng** → `ACK_USER` Roll-Call `100%` → **`ALL-CLEAR`** → **Biên bản Hậu kiểm HTML/PDF & CSV** (Con dấu SHA-256) | **TV3, TV2, TV1** | Cả 5+ thiết bị ([`DEMO-DEFENSE-ECOSYSTEM.md`](../guides/DEMO-DEFENSE-ECOSYSTEM.md)) |
| **11:00 – 12:30** | **1,5p** | **Demo Cảnh 4:** `floor7` `FORBIDDEN` T5 / hợp lệ Win 3 T7 · Khóa phiên cắt TLS `3,5 ms` · **`./run demo tamper-check`** (sửa 1 byte `seq=6` → `BROKEN`, DB live `VALID`) · `./run rmi` · `./run archive` · `/cap/{id}.xml` XML-DSig | **TV2, TV4** | Win 1 Admin + MacBook Terminal & Browser |
| **12:30 – 13:00** | **0,5p** | **Slide 17:** Kết luận 3 trụ cột & Mời Hội đồng đặt câu hỏi *(Q&A: nhảy Slide `2, 8–12, 18` + đòn chốt **`kill -9` HA Failover**)* | **TV4** | `SLIDES.pptx` (Slide 17) + [`DEFENSE-QA.md`](DEFENSE-QA.md) |
