# Hồ sơ Thuyết trình & Bảo vệ Đồ án AEGIS-EBS — Tier-2 (2A + Hybrid)

> **Học phần:** CMP180 — Lập trình mạng máy tính (HUTECH)  
> **Giảng viên hướng dẫn:** ThS. Nguyễn Văn Cẩn  
> **Nhóm thực hiện:** Nguyễn Ngọc Tình (TV1) · Bùi Thanh Long Ẩn (TV2) · Nguyễn Hoàng Tùng (TV3) · Võ Thành Đông (TV4)  
> **Cấu trúc chấm điểm:** Nền tảng Lập trình mạng **70%** · Mức độ hoàn thiện, chuyên nghiệp (giao diện, chức năng & tính ứng dụng thực tế) **30%**
>
> ⚠️ **SIMULATION / TRAINING ONLY.** Nguyên mẫu học thuật phục vụ môn học; không thay thế hệ thống PCCC hoặc thiết bị an toàn sinh mạng đã được chứng nhận.

Tài liệu này tổng hợp ngắn gọn, bám sát đúng **4 câu hỏi trọng tâm giảng viên yêu cầu trình bày** trong **12,0 phút bảo vệ** (**5,5p slide + 6,0p demo sống + 0,5p kết luận**), kèm dẫn chứng mã nguồn và số liệu đo thật Tier-2 đã kiểm chứng trên `main` CI (**`695 / 695` test tự động PASS**: `609` Java + `61` Dashboard + `25` Python; lưu trữ mốc nền Tier-2 `663/663` ngày 25/12/2026 tại [`verify-2026-12-25.log`](../evidence/verify/verify-2026-12-25.log) [`586 Java / 83 XML + 52 Dashboard + 25 Python`] trước `+32` test hồi quy PR #23–#24 · [`2026-12-25-tier2-zone-beacon.md`](../evidence/hardware/2026-12-25-tier2-zone-beacon.md): **12/12 phần cứng ESP32-S3 H01–H12 + chuyển đổi HA `3,63 s` PASS**).

---

## 1. Mô hình của dự án là gì? *(TV1 · Slide 3)*

**AEGIS-EBS Tier-2 (2A + Hybrid)** được xây dựng theo **mô hình Client–Server 4 mặt phẳng sẵn sàng cao (Active-Standby HA)** trên mạng cục bộ tòa nhà (LAN), sử dụng **giao thức ứng dụng tự thiết kế EBSP/2.0** chạy trực tiếp trên **Java Socket (`SSLServerSocket` / `SSLSocket`)**, không dùng message broker hay cloud push làm kênh chính. Hệ thống hỗ trợ hai chế độ lưu trữ đồng nhất **đúng 26 bảng** (`db/001..004 == db/pg/001..004`): **Edge mặc định zero-Docker** (SQLite WAL + Active-Standby HA TLS `:9448`) và **Enterprise Hybrid** (`--db-type postgres`, PostgreSQL 18.3 + HikariCP + khóa lãnh đạo `pg_try_advisory_lock`).

```mermaid
flowchart TB
  subgraph P1["1. Command Plane (Điều hành & Quản trị)"]
    OP_FX["Desktop JavaFX OperatorApp<br/>(Laptop 2 · TLS/mTLS :9443 · 3 Tabs · Device Search)"]
    WEB_UI["Web Command Center + 3D Twin<br/>(Vite :5173 · 7 Tabs · Eco GPU · Night Sky Dome)"]
    BRIDGE["Java WebBridgeServer (100% Java)<br/>(127.0.0.1:9445 · RAM-only Bearer · 8h TTL · Admin Search/Logout/Audit)"]
    WEB_UI -->|HTTP Loopback + Origin Check| BRIDGE
  end

  subgraph CORE["3. Core, HA & Hybrid Persistence (Java 24 · Internal Root CA)"]
    GW["TlsGateway :9443 (TLS/mTLS)<br/>EBSP/2.0 (≤64 KiB · ADMIN_QUERY ≤50 KiB)"]
    RTR["MessageRouter + AuthRateLimiter + ScopedRBAC (8h TTL)"]
    ENG["AlertService · PriorityScheduler · Sharded FanoutEngine (4 workers) · AdminService"]
    HA["Active-Standby HA TLS :9448<br/>VACUUM INTO + haEpoch (1→2→3) + PG Advisory Lock"]
    DB[("Hybrid 26 bảng (001..004)<br/>Edge: SQLite WAL  |  Enterprise: PG 18.3 HikariCP<br/>Outbox + SHA-256 Audit Chain")]
    OBS["WS/WSS :9444 · TLS RMI :9446 (JEP 290) · HTTP CAP XML-DSig/Metrics :9447 · TLS Archive :9449"]
    GW --> RTR --> ENG --> DB
    ENG --> OBS
    HA <--> DB
  end

  subgraph P2["2. Delivery Plane (Đầu cuối nhận cảnh báo)"]
    CL_FX["Desktop JavaFX ClientApp<br/>(HTTPS SAN · mTLS · HA Failover · SOS)"]
    ESP["ESP32-S3 Zone Beacon (Thật)<br/>(Pin aegis-ca.crt · 12/12 HW · HA 3,63 s)"]
    SIM["Java Fleet Simulator<br/>(500/500 ACK · 0 retry · Chaos Seed)"]
  end

  subgraph P4["4. Discovery & Advisory Plane (UDP — Không tin cậy)"]
    UDP["UDP Discovery :9999 (discoverTrusted + SERVER_HELLO nonce)<br/>Scoped Multicast 239.10.10.10:9998 (Ed25519 floor/zone)"]
  end

  OP_FX <-->|TLS/mTLS :9443| GW
  BRIDGE <-->|Loopback TLS :9443| GW
  GW <-->|TLS/mTLS :9443 + ACK 2 tầng| CL_FX
  GW <-->|TLS :9443 (Internal CA) + ACK 2 tầng| ESP
  GW <-->|TLS :9443| SIM
  ENG -.->|Ký Ed25519 + scope| UDP
  UDP -.->|Lọc phạm vi → SYNC qua TLS| CL_FX
  UDP -.->|Lọc phạm vi → SYNC qua TLS| ESP
  OBS -->|WS/WSS status/1| WEB_UI
```

### Ba nguyên tắc bất biến của mô hình

1. **Internal Root CA + TLS (`:9443`) là nguồn chân lý duy nhất trên 9 cổng phân tầng:** Mọi lệnh phát, cập nhật, hủy, xác nhận, báo SOS và quản trị đều đi qua cổng TLS `:9443` (hỗ trợ `--require-mtls`), bảo vệ bởi PKI 2 tầng (`certs/aegis-ca.crt`/`.p12`), `HTTPS` SAN và kiểm chặt `SERVER_HELLO` `nonce`/`serverId` trên cả Java lẫn ESP32-S3. UDP Discovery (`:9999`) và Multicast (`239.10.10.10:9998`) chỉ là kênh phát hiện/đánh thức advisory ký Ed25519 kèm phạm vi `floorNumber`/`zoneCode`.
2. **Durable-first, Sharded Fanout & Active-Standby HA chống split-brain:** Server ghi trạng thái + nối chuỗi băm **SHA-256 Audit Chain** (`004`) xuống DB trước khi đẩy qua `FanoutEngine` 4 shard (theo `deviceId`); thiết bị lưu bền vào `SQLite WAL`/`LittleFS` trước khi gửi `ACK_RECEIVED`. Khi nút Primary sập (`kill -9`), nút Standby trên cổng HA TLS `:9448` tự thăng cấp với **`haEpoch` đơn điệu (`1→2→3`)** (từ chối epoch cũ) hoặc khóa phân tán **`pg_try_advisory_lock`** trong chế độ PostgreSQL 18.3.
3. **100% Java từ Server tới 2 đầu Client & Trải nghiệm 3D Eco GPU:** Toàn bộ đường dẫn chính (Server, `WebBridgeServer` — không còn cầu nối Python khi chạy thực tế, `JavaFleetManager`, `OperatorApp`, `ClientApp`, `RmiStatsMain`, `AlertArchiveMain`, `AuditVerifyMain`, `LabMain`) chạy thuần Java 24, không phụ thuộc Python hay Docker ở chế độ Edge; giao diện Web 3D Digital Twin (**7 tab**: Twin · Sự cố · Chaos · Báo cáo · Phễu · Vận hành · Quản trị) bật sẵn **Eco GPU Mode** (`0/2/10/30` vs `60` FPS, `DPR <= 1.5`), **Night Sky Dome**, tìm kiếm thiết bị/đăng xuất Admin & nút **Audit Verify UI** (**0 console error / 0 Three.js warning**).

*(Chi tiết định nghĩa 34 thuật ngữ xem [`GLOSSARY.md`](../../GLOSSARY.md); quyết định kiến trúc xem [`docs/design/ADR.md`](../design/ADR.md) và [`docs/adr/0003-tier2-ha-hybrid-trust-audit.md`](../adr/0003-tier2-ha-hybrid-trust-audit.md).)*

---

## 2. Các chức năng chính và nâng cao — Tính thực tế & Ứng dụng cao *(TV2 · Slide 4–5)*

Thay vì đóng khung vào công cụ "báo cháy chỉ dùng 1 năm 1 lần", AEGIS-EBS được thiết kế theo **mô hình 3 lớp thực tế cho tòa nhà văn phòng hiện đại**:

1. **Lớp 1 — Vận hành & An toàn tòa nhà hằng ngày (4 mức ưu tiên · 9 SOP VI+EN):** Dùng xuyên suốt từ bảo trì định kỳ, sự cố hạ tầng (cúp điện, rớt mạng, rò nước) đến sơ tán khẩn cấp.
2. **Lớp 2 — Diễn tập số & Điểm danh an toàn (`Drill` & `Safety Roll-Call`):** Gắn nhãn `Exercise`, tách bạch máy đã nhận (`ACK_RECEIVED`) và người đã đọc (`ACK_USER`), chỉ đích danh từng phòng chưa xác nhận.
3. **Lớp 3 — Kiến trúc doanh nghiệp, Chuẩn mở & Hậu kiểm:** Sẵn sàng cao Active-Standby HA, Hybrid PostgreSQL 18.3, chuỗi băm kiểm toán SHA-256, chuẩn **OASIS CAP 1.2 có chữ ký số W3C Enveloped XML-DSig (`RSA-SHA256`)** và giám sát **Prometheus**.

### Bảng 4 mức ưu tiên gắn với tình huống tòa nhà thực tế (9 mẫu SOP song ngữ VI+EN khớp `ServerStore.java`)

| Mức ưu tiên | Tình huống tòa nhà thực tế (SOP Templates) | Hành vi tại Máy trạm (`ClientApp`) & Đèn còi (`ESP32-S3`) |
|---|---|---|
| **`CRITICAL`** | Cháy/khói sơ tán khẩn cấp (`FIRE_EVAC`) | Chiếm quyền ưu tiên hàng đợi ngay lập tức; thẻ đỏ + popup; 3D nhấp nháy đỏ; đèn đỏ nháy nhanh + còi liên hồi tới khi có `ACK_USER` |
| **`EMERGENCY`** | Rò rỉ khí/hóa chất (`HAZMAT_LEAK`), An ninh / hạn chế di chuyển (`SECURITY_LOCKDOWN`), Hỗ trợ y tế khẩn cấp (`MEDICAL_HELP`) | Ưu tiên cao; thẻ cam đỏ; đèn đỏ nháy + còi khẩn nhịp trung *(đã kiểm chứng sống trên ESP32-S3 thật `232,4 ms`)* |
| **`WARNING`** | Cúp điện đột xuất (`POWER_OUTAGE`), Gián đoạn mạng LAN (`NET_OUTAGE`), Rò rỉ nước (`WATER_LEAK`) | Thẻ vàng; đèn vàng + bíp cảnh báo nhẹ, không gây hoảng loạn |
| **`INFO`** | Bảo trì định kỳ (`PLANNED_MAINT`), **Báo an toàn (`ALL_CLEAR`)** | Thẻ xanh dương / màn xanh lá (`ALL_CLEAR`, tự hết hạn sau 10 phút); tắt còi & đóng popup ngay; xuất CAP 1.2 `<responseType>AllClear</responseType>` có chữ ký XML-DSig |

### A. Chức năng chính (đáp ứng 6/6 yêu cầu cốt lõi của đề tài · `695/695 PASS`)

- **Phát cảnh báo đa đích hiệu năng cao:** Sharded `FanoutEngine` (4 worker theo `deviceId`) phát qua TLS `:9443` tới tòa nhà, tầng hoặc từng phòng trong **40 nhãn phòng thật** (`10 tầng × 4 zone`, `480` thiết bị seed), đóng băng `target snapshot` ngay lúc phát — đã đo thật **`500/500 ACK`** (0 retry, publish `32,79 ms`).
- **Phân cấp ưu tiên chống nghẽn:** `PriorityScheduler` ưu tiên `CRITICAL > EMERGENCY > WARNING > INFO` với cơ chế chống bỏ đói (`MAX_BURST = 8`) — đo thật **E1: `CRITICAL` `176,5 ms`** vượt 10.000 `INFO` (`10,9 s`).
- **Xác nhận 2 tầng & Điểm danh an toàn (`Safety Roll-Call`):** Tách `ACK_RECEIVED` (lưu bền) khỏi `ACK_USER` (người bấm); màn hình điều hành liệt kê đích danh từng thiết bị & phòng chưa xác nhận (`2/2` sạch).
- **Gửi lại bền bỉ & Sẵn sàng cao Active-Standby HA:** Backoff `3s / 6s / 12s + jitter` (4 lần → `FAILED`), SQL rank guard + tombstone, `SYNC` `0,27 s`, `RecoveryScanner` + tái nạp `DEVICE_SOS` 30 phút, và **Active-Standby HA `:9448`** (`1,99 s` chuẩn / `2,39 s` `--require-mtls` / **`3,63 s`** trên ESP32-S3 thật `14/14 VALID` / **`9,998 s`** xuyên máy Mac→Win `402/402 VALID`, 0 mất tin) với `haEpoch` đơn điệu + khóa PostgreSQL `pg_try_advisory_lock`.
- **Phân quyền RBAC & Bảo mật chiều sâu:** 5 vai trò `aegis.protocol.Role` kiểm DB mỗi lệnh; **Internal Root CA + `--require-mtls`**; **OWASP Argon2id `19 MiB`** (`19.456 KiB`) mặc định; **Operator `8h` absolute session TTL** + RAM-only Bearer; `--unique-device-secrets` (`0600`); `ADMIN_QUERY` giới hạn khung `<= 50 KiB` + tìm kiếm/đếm từ DB (`totalCount`/`query`/`floorNumber`); khóa tài khoản/thiết bị đóng socket TLS ngay (**`3,5 ms`**).
- **Nhật ký chống sửa đổi (`SHA-256 Audit Chain`) & Chuẩn mở:** `audit_events` append-only gắn chuỗi băm SHA-256 (`004_audit_hash_chain.sql` & `db/pg/004`, giữ đúng 26 bảng, `./run verify-audit` bắt sửa 1 byte & Admin UI Verify), **CAP 1.2 W3C Enveloped XML-DSig**, **Prometheus `/metrics`**, **TLS RMI `:9446`** và **TLS AlertArchive `:9449`**.

### B. Chức năng nâng cao tạo giá trị ứng dụng thực tế

- **Vòng ứng phó khép kín 2 chiều (`SOS → Escalate → Roll-Call → UPDATE rev 2 → ALL-CLEAR`):** Báo sự cố từ ESP32 (giữ 3 s) hoặc `ClientApp` (vị trí xác thực từ phiên TLS, bền 30 phút qua restart) → Operator bấm 1 chạm `Escalate` (chống báo động giả) → theo dõi Roll-Call → `UPDATE` rev 2 → `ALL-CLEAR` (ADR 0002, màn xanh lá cả PC & ESP32, ký CAP 1.2 XML-DSig).
- **Cặp giao diện chỉ huy chuyên nghiệp & Eco GPU 3D Digital Twin:** JavaFX `OperatorApp` 3 tab tiếng Việt tối màu (`HTTPS` SAN, mTLS, tìm kiếm 480 thiết bị + thông báo cắt gọn `150/N`, HA reconnect) & `ClientApp` (`PopupActionController` tái dùng đa chu kỳ `ACK_USER`, AWT-free `javax.sound.sampled`, dòng trạng thái SOS riêng, HA failover) kết hợp **Web 3D Digital Twin (7 tab)** bật mặc định **Eco GPU Mode** (`0/2/10/30` vs `60` FPS, `DPR <= 1.5`), **Night Sky Dome**, 100% VI/EN, tìm kiếm/lọc tầng/đăng xuất Admin, Audit Verify UI, huy hiệu HA/DB/mTLS, `#admin-audit-action` có `HA_PROMOTED`/`RECOVERY`/`SESSION_TTL_EXPIRED`, **0 console error / 0 Three.js warning** (**`61/61` test PASS**).
- **Phần cứng thật ESP32-S3 (`Zone Beacon`) đạt `12/12` kiểm chứng + HA `3,63 s`:** Chạy chung giao thức EBSP/2.0 TLS ghim **Internal Root CA (`certs/aegis-ca.crt`, `CN=AEGIS-BLD-A`)**, kiểm chặt `SERVER_HELLO` `nonce`/`serverId` (từ chối thiếu/`null`), đồng bộ UTC offline từ `SERVER_HELLO.serverTime`, hộp thư bền LittleFS đã chứng minh sống qua mất điện/hard-reset offline (`H10`: nạp 15 tin từ flash `3,26 s` trước Wi-Fi), `EMERGENCY` (`232,4 ms`), `Auto-Expiry` (`200,5 ms`) và tự chuyển đổi sang Standby sau `kill -9` trong **`3,63 s`** (`282 ms` TLS cert riêng của Standby).

---

## 3. Ưu điểm nổi bật của dự án *(TV4 · Slide 13)*

### So sánh trực diện, trung thực với hai hướng làm phổ biến

| Tiêu chí | App Socket Chat / UDP Broadcast cơ bản | App dùng Cloud Push (Firebase) / MQTT Broker | **AEGIS-EBS — Tier-2 (2A + Hybrid)** |
|---|---|---|---|
| **Nền tảng LTM (70%)** | Thường chỉ dừng ở TCP text hoặc UDP gửi 1 chiều | Broker/Cloud che khuất socket, framing, retry | **Tự cài đặt trọn vẹn EBSP/2.0** đủ Bài 1–9 + **Active-Standby HA TLS `:9448`** + **TLS RMI `:9446` & TLS AlertArchive `:9449`** (JEP 290) |
| **Mất Internet & Sập nút** | Dễ mất gói, server chết là mất toàn bộ trạng thái | **Tê liệt** khi đứt Internet hoặc sập cloud | **100% LAN offline** (PC + ESP32-S3) + **Active-Standby HA `1,99 s` / ESP32 `3,63 s` / Mac→Win `9,998 s`** (`haEpoch` + PG `pg_try_advisory_lock`) + Hybrid PG 18.3 |
| **Xác nhận & Quy mô** | Chỉ dựa TCP ACK (mới tới bộ đệm OS) | Chỉ biết app nhận, không điểm danh người đọc | **ACK 2 tầng tách biệt** (`ACK_RECEIVED` ≠ `ACK_USER`) + **Live Roll-Call** + Sharded Fanout **`500/500 ACK`** (0 retry) |
| **Bảo mật & Hậu kiểm** | Gửi bản rõ, ai trong LAN cũng giả mạo được | Phụ thuộc cấu hình bên thứ ba | **Internal Root CA + mTLS**, **Argon2id `19 MiB`**, **Operator `8h` TTL**, **SHA-256 Audit Chain**, **CAP 1.2 XML-DSig**, **`closeUser` `3,5 ms`** |
| **Trải nghiệm & Chuẩn mở** | Thường chỉ có 1 màn hình console | Thiếu tương tác phần cứng tự chủ | **4 giao diện (3D Eco GPU 7 tab `61/61` · 0 console error) + ESP32-S3 thật (`12/12` H01–H12) + OASIS CAP 1.2 & Prometheus** |

### Sáu ưu điểm cốt lõi dễ kiểm chứng trực tiếp khi bảo vệ

1. **Làm chủ hoàn toàn giao thức & 9 cổng mạng (70% LTM):** Khung `4B BE + UTF-8 JSON` chặn oversize trước cấp phát (`readFully()`, `ADMIN_QUERY <= 50 KiB`), nâng cấp TLS trên cả RMI (`:9446`), AlertArchive (`:9449`), WS (`:9444`) và kênh nhân bản HA (`:9448`).
2. **Sẵn sàng cao thực thụ không cần Docker nặng nề — mở rộng mượt sang Enterprise:** Chế độ Edge mặc định 2 tiến trình Java đạt failover **`1,99 s`** (`2,39 s` mTLS, **`3,63 s`** ESP32-S3 thật, **`9,998 s`** xuyên máy Mac→Win) với `haEpoch` chống split-brain; bật `--db-type postgres` chuyển ngay sang PostgreSQL 18.3 HikariCP kèm `pg_try_advisory_lock` (`7/7` native PG ITs PASS).
3. **Chứng minh bằng đo đạc định lượng trung thực:** `500/500 ACK` (DB p50 `428,3` / p95 `829,0` / p99 `855,1 ms`, `1.003/1.003` audit chain), E1 `CRITICAL` `176,5 ms` vs `INFO` `10,9 s`, E5 `SYNC` `0,27 s`, và đánh đổi Bài 8 sòng phẳng (`−84,8% / −85,5%` vs Full 100% pull, `+59,5% B` vs `TCP_SCOPED_FANOUT`).
4. **Phòng thủ chiều sâu đạt chuẩn doanh nghiệp:** Internal Root CA (`aegis-ca.crt`) + mTLS + `HTTPS` SAN + strict `SERVER_HELLO` nonce/serverId trên cả Java và ESP32-S3; OWASP Argon2id **`19 MiB`**; Operator `8h` TTL + RAM-only Bearer; SHA-256 Audit Chain (`./run verify-audit`) & CAP 1.2 W3C Enveloped XML-DSig.
5. **Phần cứng thật ESP32-S3 kiểm chứng trọn vẹn `12/12` + HA:** Đóng sạch `EMERGENCY`, `Auto-Expiry`, `H10` mất điện LittleFS và chứng minh chuyển đổi Primary→Standby `kill -9` trong `3,63 s` với 0 mất tin và chuỗi audit `14/14 VALID`.
6. **Kỷ luật kỹ thuật & Khả năng kiểm thử cao:** **`695 / 695` test tự động PASS** trên `main` CI (`609 Java · 61 Dashboard · 25 Python` + ESP32 `pio run` 0 lỗi; mốc nền lưu trữ `663/663` tại `verify-2026-12-25.log` + `+32` test hồi quy PR #23–#24), peer-review Tier-2 PASS (0 lỗi mở), mọi bằng chứng lưu vết kèm runId & commit SHA (`docs/evidence/`).

---

## 4. Tự đánh giá mức độ hoàn thiện (Thang 70% Nền tảng · 30% Hoàn thiện) *(TV4 · Slide 14–16)*

### A. Đánh giá Kiến thức nền tảng Lập trình mạng (70%)

Phủ trọn vẹn **9/9 bài của giáo trình CMP180** với nâng cấp bảo mật/HA chuẩn Tier-2 (chi tiết từng lớp và test xem [`COURSE-MAP.md`](COURSE-MAP.md)):

| Bài CMP180 | Hiện thực trọng tâm trong AEGIS-EBS Tier-2 | Chứng minh trực tiếp |
|---|---|---|
| **Bài 1 — Client–Server, TCP/UDP, Cổng** | **9 cổng** phân tầng (`9443` TLS/mTLS, `9444` WS/WSS, `9445` Java Bridge, `9446` `rmi+tls://`, `9447` HTTP CAP/Metrics, `9448` Active-Standby HA TLS, `9449` TLS AlertArchive, `9998` Multicast, `9999` Discovery) | Banner `./run` + `TlsLoopbackIntegrationTest` |
| **Bài 2 — Luồng I/O, `DataInputStream.readFully`** | `FrameCodecImpl` 4B BE + `readFully()` chống tách 1B/dính khung & strict UTF-8 (`1..65.536 B`) | `FrameCodecStreamTest` (**57** protocol tests) |
| **Bài 3 — Đa luồng, đồng bộ hóa, Producer–Consumer** | Virtual threads + Sharded `FanoutEngine` (4 worker theo `deviceId`), `BoundedWriterQueue` (256), `PriorityScheduler`, `AckLedger` | `tier2-500client-bench.json` (**`500/500 ACK`**, 0 retry) |
| **Bài 4 — `InetAddress`, `NetworkInterface`** | `AegisServer.detectLanAddress()` lọc NIC ảo (bao gồm Linux `br-`/`veth`/`virbr`/`podman`/`cni`/`flannel`), kiểm lớp D (`MulticastConfig`; không dùng `URL`) | `MulticastLoopbackTest`, `Tier2SecurityAndFeaturesTest` |
| **Bài 5 — `Socket` / `ServerSocket` (TLS & HA)** | `TlsGateway :9443` (Internal Root CA / mTLS), `TlsSupport` (`HTTPS` SAN trên JavaFX & `LoopbackEbspClient`), **`HaReplicationServer :9448` + `HaStandbyAgent`** (`haEpoch` + PG `pg_try_advisory_lock`) | `HaActiveStandbyIntegrationTest` (**5/5**), `ServerPostgresIntegrationTest` (**2/2**), live `kill -9` (`1,99 s` / `2,39 s` / `3,63 s`) |
| **Bài 6 — Đa client & Tuần tự hóa đối tượng** | Production **TLS `AlertArchive :9449`** (`Semaphore(16)` virtual threads + `10s` `soTimeout` + JEP 290 `ObjectInputFilter` + loopback mTLS) | `AlertArchiveTest` (**10/10**), `./run archive` (`--help` exit 0) |
| **Bài 7 — `DatagramSocket` & Broadcast** | `DiscoveryServer`/`DiscoveryClient` (`:9999`) + 2 giai đoạn `discoverTrusted()` (`HTTPS` SAN + `CN==AEGIS-BLD-A` + kiểm chặt `SERVER_HELLO` `nonce`/`serverId` trên **cả Java & ESP32-S3**) + HA rediscovery | `DiscoveryTrustTest`, `ClientFailoverTest`, `ClientMtlsAndDiscoveryTest`, `--host auto` |
| **Bài 8 — `MulticastSocket`, lớp D, TTL** | Scoped Ed25519 `ALERT_HINT` (`239.10.10.10:9998`, TTL 1); đo E2E trung thực (**−84,8% frame / −85,5% B** vs Full 100% pull; **+150,0% / +59,5% B** vs `TCP_SCOPED_FANOUT`; hint-only `en0` −87,5%/−97,8%) | **67** lab tests (`FanoutBenchmarkTest` 8/8, `AlertHintScopeTest`), Fast channel |
| **Bài 9 — Java RMI** | **TLS RMI** `EbsStatsService` / `EbsStatsServer` (`rmi+tls://127.0.0.1:9446/EbsStats`) + JEP 290 `ObjectInputFilter` ở **cả server, registry & client** + mTLS / `--rmi-token` | `RmiStatsIntegrationTest`, `./run rmi` (`--help` exit 0) |

### B. Đánh giá Mức độ hoàn thiện, Chuyên nghiệp & Tính ứng dụng (30%)

| Khía cạnh | Mức độ hoàn thiện hiện tại (kiểm chứng 25/12/2026) | Bằng chứng cụ thể |
|---|---|---|
| **Kiểm thử & Chất lượng mã** | **`695 / 695` test tự động PASS** trên `main` CI (0 fail/error/skip): **`609 Java`** (`protocol` 57 · `core` 76 · `persistence` 81 incl. `5/5` native PG 18.3 · `network-lab` 67 · `server` 199 incl. `2/2` native PG 18.3 w/ advisory lock + `5/5` HA epoch/failover + `+10` hồi quy PR #23–#24 · `client` 109 incl. `+13` hồi quy PR #23–#24 · `simulator` 20) + **`61 Dashboard`** (`npm test` + Vite 8.3.8 build OK, `+9` PR #24) + **`25 Python`** (`14 + 11`). Mốc nền lưu trữ Tier-2 tại `verify-2026-12-25.log` đạt `663/663` (`586 Java / 83 XML + 52 Dashboard + 25 Python`). Peer-review Tier-2 PASS (0 lỗi mở). Firmware ESP32-S3 `pio run` 0 lỗi (RAM **`17,9%`** `58.572 B`, Flash **`20,7%`** `1.358.911 B`). | [`verify-2026-12-25.log`](../evidence/verify/verify-2026-12-25.log) · [`tier2-hybrid-review.md`](../reviews/tier2-hybrid-review.md) |
| **Giao diện & Trải nghiệm (UX)** | **4 giao diện chuyên biệt:** (1) Web 3D Digital Twin (**7 tab**: Twin · Sự cố · Chaos · Báo cáo · Phễu · Vận hành · Quản trị) bật mặc định **Eco GPU Mode** (`0/2/10/30` vs `60` FPS, `DPR <= 1.5`), **Night Sky Dome**, Operator Bearer lưu RAM, tìm kiếm/lọc tầng 480 thiết bị + nút đăng xuất Admin (`POST /api/admin/logout`), Audit Verify UI, huy hiệu HA/DB/mTLS, `#admin-audit-action` đủ `HA_PROMOTED`/`RECOVERY`/`SESSION_TTL_EXPIRED`, **0 console error / 0 Three.js warning**, 100% VI/EN (`61/61` test); (2) Desktop JavaFX `OperatorApp` 3 tab (`HTTPS` SAN, mTLS, tìm kiếm thiết bị + `150/N`, HA reconnect); (3) Desktop JavaFX `ClientApp` Hero Card + `PopupActionController` đa chu kỳ `ACK_USER` + AWT-free `javax.sound.sampled` + dòng trạng thái SOS riêng + HA failover; (4) ESP32-S3 màn TFT + màn xanh `ALL_CLEAR` + 3 LED + còi + nút ACK/SOS. | Chạy live 2 máy thật + ESP32-S3 ([`MASTER-GUIDE-AND-DEMO.md`](../guides/MASTER-GUIDE-AND-DEMO.md)) |
| **Hiệu năng, HA & Phần cứng thật** | • **500 client (4 shard, SQLite WAL + Argon2id `19 MiB`):** **`500/500 ACK`** (0 retry), publish **`32,79 ms`**, DB **`p50=428,3 / p95=829,0 / p99=855,1 ms`**, `1.003/1.003` chuỗi audit.<br/>• **Active-Standby HA `kill -9`:** Process-level **`1,99 s`** chuẩn / **`2,39 s`** `--require-mtls`; xuyên máy **Mac→Windows `9,998 s`** (`402/402 VALID`); **ESP32-S3 thật:** Standby promoted `2.910,4 ms` → UDP `:9999` `3.052,4 ms` → TLS Internal CA `282 ms` → **`ONLINE` `3,63 s`** (`3.630,7 ms`) → `SYNC` `3,83 s`, 0 mất tin, **`14/14 VALID`** chuỗi audit.<br/>• **Phần cứng ESP32-S3 `12/12` H01–H12 PASS:** `EMERGENCY` `232,4 ms`, `Auto-Expiry` 15 s TTL `200,5 ms`, `H10` hard-reset LittleFS nạp 15 tin từ flash `3,26 s` trước Wi-Fi offline.<br/>• **E1/E5 & Bài 8 trung thực:** E1 `CRITICAL` `176,5 ms` vs 10.000 `INFO` `10,9 s`; E5 `SYNC` 1.000 tin `0,27 s`; `scoped10` (`500` frame / `163.901 B`) **−84,8% / −85,5%** vs `full100` (`3.300` / `1.134.238 B`), **+150,0% / +59,5%** vs `TCP_SCOPED_FANOUT` (`200` / `102.762 B`). | `tier2-500client-bench.json` · `smoke-2026-12-25.log` · `smoke-mtls-2026-12-25.log` · [`2026-12-25-tier2-zone-beacon.md`](../evidence/hardware/2026-12-25-tier2-zone-beacon.md) · `fanout-tier2-*.json` |

### C. Giới hạn còn lại trung thực sau Tier-2 & Hướng phát triển (Trung thực học thuật)

Tier-2 đã xóa SPOF bằng Active-Standby HA `:9448` (`haEpoch` + PG `pg_try_advisory_lock`), nâng OWASP Argon2id lên `19 MiB`, thêm Internal Root CA/mTLS, SHA-256 Audit Chain, CAP 1.2 XML-DSig và hoàn tất `12/12` phần cứng ESP32-S3. Nhóm chủ động trình bày **4 giới hạn còn lại**:

1. **Cửa sổ RPO ngắn ở Edge SQLite HA:** Nhân bản snapshot `VACUUM INTO` có thể mất giao dịch vừa ghi giữa hai nhịp nếu nút Primary chết đột ngột (**chế độ Enterprise Hybrid PostgreSQL 18.3 dùng chung DB + `pg_try_advisory_lock` đã xóa bỏ cửa sổ RPO này**). *Hướng mở rộng:* Cụm Active-Active hoặc floor relay đa site.
2. **Internal Root CA chưa có OCSP/CRL & Neo `headHash` ngoài DB:** Bật `--ws-tls` yêu cầu trình duyệt tin `aegis-ca.crt`; chuỗi SHA-256 cần neo `headHash` ra kho bất biến ngoài cơ sở dữ liệu; chưa có quota frame/giây theo phiên và bộ lọc log masking tập trung. *Hướng mở rộng:* KMS/HSM, OCSP/CRL, external audit anchor.
3. **Multicast LAN `TTL=1` & Đánh đổi pull:** Phụ thuộc cấu hình IGMP router; phép đo sòng phẳng cho thấy scoped hint+TLS pull tốn **`+59,5%` byte** so với `TCP_SCOPED_FANOUT` cùng phạm vi (và full-building `100%` tốn **`+38,0%`** so với `TCP_FANOUT`), khẳng định multicast chỉ là kênh đánh thức advisory bổ trợ. *Hướng mở rộng:* Thu thập CPU/RSS/WAL chi tiết & benchmark trên mạng LAN đa switch thật.
4. **Nguyên mẫu 1 board ESP32-S3 & Phạm vi học thuật:** Đã vượt qua toàn bộ **`12/12` H01–H12 + chuyển đổi HA `3,63 s`**, nhưng vẫn là nguyên mẫu 1 board (hộp thư LittleFS tối đa 16 cảnh báo, chưa cấp phát hàng loạt hay OTA ký số) và chỉ phục vụ **`SIMULATION / TRAINING`**.

---

## 5. Kịch bản thuyết trình 12,0 phút duy nhất & Phân vai TV1–TV4

*(Khớp 1:1 với [`SLIDES.md`](SLIDES.md), `SLIDES.pptx` và [`MASTER-GUIDE-AND-DEMO.md`](../guides/MASTER-GUIDE-AND-DEMO.md) — tổng **5,5p Slide + 6,0p Demo + 0,5p Kết luận = 12,0 phút**.)*

| Mốc thời gian | Thời lượng | Nội dung | Người phụ trách | Màn hình / Tài liệu |
|---|---:|---|---|---|
| **00:00 – 01:00** | 1,0p | **Slide 1** (Tier-2 `695/695 · HA 1,99 s · 12/12 ESP32` + câu chuyện 15s) & **Slide 3** (**Câu hỏi 1 — Mô hình Tier-2 4 mặt phẳng & HA**) | **TV1** | `SLIDES.pptx` (Slide 1, 3) |
| **01:00 – 02:25** | 1,4p | **Slide 4** (**Câu hỏi 2A — 6/6 chức năng chính**) & **Slide 5** (**Câu hỏi 2B — 4 mức / 9 SOP + vòng khép kín 2 chiều**) | **TV2** | `SLIDES.pptx` (Slide 4, 5) |
| **02:25 – 03:35** | 1,2p | **Slide 6** (EBSP/2.0 · 37 loại · `SERVER_HELLO` nonce) & **Slide 7** (Luồng 6 bước · Sharded Fanout · `500/500 ACK`, E1 `176,5 ms`, HA `1,99 s`, E5 `0,27 s`) | **TV1** | `SLIDES.pptx` (Slide 6, 7) |
| **03:35 – 05:30** | 1,9p | **Slide 13** (**Câu hỏi 3 — Ưu điểm**) · **Slide 14** (**70% Bài 1–9**) · **Slide 15** (**30% · 695 test · 500/500 · 12/12 HW**) · **Slide 16** (4 giới hạn còn lại sau Tier-2) | **TV4** | `SLIDES.pptx` (Slide 13–16) |
| **05:30 – 09:00** | **3,5p** | **Demo Cảnh 1+2 (gộp):** `WARNING` (`POWER_OUTAGE` tầng 5, Roll-Call `2/2`) → `SOS` ESP32 → `Escalate` `CRITICAL` → 3D Eco GPU nhấp nháy & click phòng → `UPDATE` rev 2 → `ALL-CLEAR` xanh lá | **TV1, TV2, TV3** | MacBook 3D Twin + Laptop 2 + ESP32-S3 ([`MASTER-GUIDE-AND-DEMO.md`](../guides/MASTER-GUIDE-AND-DEMO.md)) |
| **09:00 – 10:30** | **1,5p** | **Demo Cảnh 3:** Đóng `ClientApp` / Java Fleet (20) + Retry `3s/6s/12s` → `FAILED` → Mở lại tự `SYNC` + dẫn chứng `500/500 ACK`, E1/E5 & Bài 8 | **TV4, TV3** | Web Funnel + Laptop 2 `ClientApp` |
| **10:30 – 11:30** | **1,0p** | **Demo Cảnh 4:** `floor7` `FORBIDDEN` · Admin Enroll 1-lần + khóa user (`3,5 ms`) + Audit Verify UI · `./run verify-audit` · `./run rmi` · `./run archive` · `/cap/{id}.xml` (XML-DSig) & `/metrics` | **TV2, TV4** | Laptop 2 Admin tab + MacBook Terminal & Browser |
| **11:30 – 12:00** | **0,5p** | **Slide 17:** Kết luận 3 trụ cột & Mời Hội đồng đặt câu hỏi *(nhảy sang Slide 2, 8–12 `[Phụ lục / Q&A]` & demo HA `kill -9` khi cần)* | **TV4** | `SLIDES.pptx` (Slide 17) + [`DEFENSE-QA.md`](DEFENSE-QA.md) |
