# AEGIS-EBS — Dàn ý slide bảo vệ đồ án (12 phút · 10 slide trọng tâm + 6 phụ lục Q&A)

**Học phần:** CMP180 — Lập trình mạng máy tính (HUTECH) · **Đồ án:** AEGIS Emergency Broadcast System — **Tier-2 (2A + Hybrid)**  
**Giảng viên hướng dẫn:** ThS. Nguyễn Văn Cẩn · **Nhóm:** AEGIS-EBS (4 thành viên: TV1–TV4)  
**Cấu trúc chấm điểm:** Nền tảng Lập trình mạng **70%** (Bài 1–9) · Mức độ hoàn thiện, chuyên nghiệp (giao diện, chức năng & tính ứng dụng thực tế) **30%**  
**Kịch bản chuẩn 12,0 phút (duy nhất, khớp bố cục 18 slide với `SLIDES.pptx`, `PRESENTATION-BRIEF.md` và `MASTER-GUIDE-AND-DEMO.md`):**
- **5,5 phút Trình chiếu (00:00–05:30):** **10 slide trọng tâm** (`1, 3, 4, 5, 6, 7, 13, 14, 15, 16`).
- **6,0 phút Demo sống 2 máy + ESP32-S3 + Tier-2 HA (05:30–11:30):** Cảnh 1+2 gộp (**3,5p**) · Cảnh 3 (**1,5p**) · Cảnh 4 (**1,0p**).
- **0,5 phút Kết luận (11:30–12:00):** **Slide 17** → Mời Hội đồng đặt câu hỏi.
- **Phụ lục / Q&A (không chiếu trong 12 phút chính, nhảy trực tiếp khi vấn đáp):** Slide **`2, 8, 9, 10, 11, 12`** gắn nhãn `[Phụ lục / Q&A]` và **Slide 18** `[Dự phòng Demo]`.

**Căn cứ kiểm chứng (`main` CI · Tier-2 2A+Hybrid):** **`695 / 695` test tự động PASS** (`609` Java [`protocol` 57 · `core` 76 · `persistence` 81 incl. `5/5` native PG 18.3 · `network-lab` 67 · `server` 199 incl. `2/2` native PG 18.3 + `5/5` HA epoch/failover · `client` 109 · `simulator` 20] · **`61` Dashboard** · **`25` Python** · ESP32-S3 `pio run` 0 lỗi; lưu trữ mốc nền Tier-2 `663/663` ngày 25/12/2026 tại [`verify-2026-12-25.log`](../evidence/verify/verify-2026-12-25.log) [`586 Java / 83 XML + 52 Dashboard + 25 Python`] trước `+32` test hồi quy PR #23–#24), [`2026-12-25-tier2-zone-beacon.md`](../evidence/hardware/2026-12-25-tier2-zone-beacon.md) (**12/12 phần cứng H01–H12 + chuyển đổi HA `3,63 s` PASS**), [`PRESENTATION-BRIEF.md`](PRESENTATION-BRIEF.md), [`COURSE-MAP.md`](COURSE-MAP.md), [`MASTER-GUIDE-AND-DEMO.md`](../guides/MASTER-GUIDE-AND-DEMO.md), [`0003-tier2-ha-hybrid-trust-audit.md`](../adr/0003-tier2-ha-hybrid-trust-audit.md), [`PROTOCOL.md`](../design/PROTOCOL.md), [`SECURITY.md`](../design/SECURITY.md), [`GLOSSARY.md`](../../GLOSSARY.md).

> ⚠️ **SIMULATION / TRAINING ONLY.** Mọi slide và demo đều gắn nhãn mô phỏng; không thay thế hệ thống báo cháy/sơ tán đã chứng nhận. Toàn bộ số liệu trình bày đều đo thật kèm **runId, commit SHA, cấu hình máy, thời điểm** (`docs/evidence/`).

---

## 1. Phân vai 4 thành viên & Bố cục bám sát 4 câu hỏi trọng tâm

| Thành viên | Slide chính đảm nhận | Slide `[Phụ lục / Q&A]` | Vai trò trong 6,0 phút Demo sống |
|---|---|---|---|
| **TV1** — Điều phối & Kiến trúc | **1, 3, 6, 7** (2m10s) | 2, 11 | Điều khiển màn hình chiếu **3D Digital Twin (Eco GPU)** trên MacBook, click phòng 3D chọn đích, giới thiệu kiến trúc Tier-2 (2A + Hybrid) |
| **TV2** — Chức năng & Điều hành | **4, 5** (1m25s) | 9 | Thao tác `OperatorApp` trên **Laptop Windows** (SOP `WARNING`, `Escalate`, `UPDATE`, `ALL-CLEAR`, Admin Enroll/Toggle, Audit Verify) |
| **TV3** — Nhân viên & Phần cứng ESP32 | *(hỗ trợ chuyển cảnh)* | 12 | Giơ board **ESP32-S3** thật (pin `aegis-ca.crt`, **12/12 H01–H12 + HA `3,63 s`**) cho Hội đồng xem đèn/còi/màn xanh `ALL_CLEAR`; bấm ACK/SOS thật & thao tác `ClientApp` (`Văn phòng Kinh doanh`) |
| **TV4** — Ưu điểm, Đánh giá & Kiểm chứng | **13, 14, 15, 16, 17** (2m25s) | 8, 10 | Dẫn Cảnh 3 (Retry/SYNC, Java Fleet 20, Fast channel) & Cảnh 4 (`./run rmi`, `./run archive`, `./run verify-audit`, `/cap/{id}.xml` XML-DSig, `/metrics`), trả lời số đo **695/695 test**, `500/500 ACK`, HA `1,99 s`/`3,63 s`/`9,998 s`, PG 18.3 & Bài 8 |

**Đối chiếu 4 câu hỏi bắt buộc của giảng viên:**
1. **Mô hình của dự án là gì?** → **Slide 3** (*TV1 — Kiến trúc Tier-2 (2A + Hybrid) 4 mặt phẳng, Edge zero-Docker SQLite WAL + Active-Standby HA `:9448` [epoch + PG advisory lock] + tùy chọn Enterprise PostgreSQL 18.3 HikariCP trên 9 cổng*).
2. **Chức năng chính & nâng cao có tính thực tế, ứng dụng cao?** → **Slide 4** (*TV2 — 6/6 yêu cầu cốt lõi với `695/695 PASS` & `500/500 ACK`*), **Slide 5** (*TV2 — 4 mức ưu tiên hằng ngày → khẩn cấp, 9 mẫu SOP VI+EN khớp `ServerStore.java`, vòng 2 chiều khép kín `SOS → Escalate → Roll-Call → UPDATE rev 2 → ALL-CLEAR` ký CAP 1.2 XML-DSig*), cùng Phụ lục **Slide 11–12** (*4 giao diện Eco GPU 3D 7 tab + ESP32-S3 thật 12/12 H01–H12 & HA `3,63 s`*).
3. **Ưu điểm nổi bật của dự án là gì?** → **Slide 13** (*TV4 — Bảng so sánh trung thực 3 cột: App Socket/UDP cơ bản · Cloud Push / MQTT Broker · AEGIS-EBS Tier-2 2A+Hybrid*).
4. **Đánh giá mức độ hoàn thiện (70% Nền tảng LTM · 30% Hoàn thiện, Giao diện, Thực tế)?** → **Slide 14** (*TV4 — 70% Bài 1–9 kèm TLS RMI `:9446`, TLS AlertArchive `:9449`, HA `:9448`, `discoverTrusted()`, Bài 8 trung thực*), **Slide 15** (*TV4 — 30%: **695/695 test** xanh, `500/500 ACK`, HA `1,99 s`/`2,39 s` mTLS/ESP32 `3,63 s`/Mac→Win `9,998 s`, `12/12 HW` ESP32-S3, `7/7` native PG 18.3*), **Slide 16** (*TV4 — 4 hạn chế còn lại trung thực sau Tier-2 & Hướng phát triển*).

---

## 2. Bảng lịch trình 12,0 phút duy nhất (5,5p Slide + 6,0p Demo + 0,5p Kết luận)

| Thứ tự | Mốc thời gian | Nội dung / Slide | Thời lượng | Người nói | Vai trò / Nhãn |
|---|---|---|---:|---|---|
| 1 | 00:00 – 00:20 | **Slide 1:** Trang bìa Tier-2 (`695/695 PASS · HA 1,99 s · 12/12 ESP32`) + Câu chuyện mở đầu 15s | 20s | **TV1** | Trọng tâm (1/10) |
| 2 | 00:20 – 01:00 | **Slide 3:** Mô hình Tier-2 (2A + Hybrid): 4 mặt phẳng, HA `:9448` & Edge/Enterprise DB | 40s | **TV1** | **Câu hỏi 1** (2/10) |
| 3 | 01:00 – 01:35 | **Slide 4:** Chức năng chính: đáp ứng 6/6 yêu cầu đề tài (`695/695`, `500/500 ACK`) | 35s | **TV2** | **Câu hỏi 2A** (3/10) |
| 4 | 01:35 – 02:25 | **Slide 5:** Chức năng nâng cao & Tính ứng dụng thực tế (4 mức / 9 SOP + SOS → All-Clear XML-DSig) | 50s | **TV2** | **Câu hỏi 2B** (4/10) |
| 5 | 02:25 – 03:00 | **Slide 6:** Giao thức tự thiết kế EBSP/2.0 (37 loại thông điệp + `SERVER_HELLO` nonce/serverId) | 35s | **TV1** | **70% LTM** (5/10) |
| 6 | 03:00 – 03:35 | **Slide 7:** Luồng cảnh báo 6 bước, Sharded Fanout & ACK 2 tầng (`500/500`, E1 `176,5 ms`, HA `1,99 s`) | 35s | **TV1** | **70% LTM** (6/10) |
| 7 | 03:35 – 04:10 | **Slide 13:** Ưu điểm nổi bật của AEGIS-EBS Tier-2 (so sánh 3 cột trung thực) | 35s | **TV4** | **Câu hỏi 3** (7/10) |
| 8 | 04:10 – 04:40 | **Slide 14:** Đánh giá Nền tảng LTM — 70% (Bài 1 đến Bài 9 · 9 cổng · JEP 290 · HA · Bài 8) | 30s | **TV4** | **Câu hỏi 4A** (8/10) |
| 9 | 04:40 – 05:10 | **Slide 15:** Đánh giá Mức độ hoàn thiện — 30% (**695 test** · `500/500` · HA `1,99 s`/`3,63 s`/`9,998 s` · `12/12 HW`) | 30s | **TV4** | **Câu hỏi 4B** (9/10) |
| 10 | 05:10 – 05:30 | **Slide 16:** Hạn chế còn lại trung thực (sau Tier-2) & Hướng phát triển | 20s | **TV4** | **Câu hỏi 4C** (10/10) |
| — | **05:30 – 09:00** | **Demo Cảnh 1+2 (gộp):** `WARNING` Roll-Call `2/2` → `SOS` ESP32 → `Escalate` `CRITICAL` → 3D Eco GPU nhấp nháy & click phòng → `UPDATE` rev 2 → `ALL-CLEAR` | **3,5p** | **TV1, TV2, TV3** | **Demo sống** |
| — | **09:00 – 10:30** | **Demo Cảnh 3:** Đóng `ClientApp` / Java Fleet 20 + Retry `3s/6s/12s` → `FAILED` → Mở lại `SYNC` + dẫn chứng `500/500 ACK`, E1/E5 & Bài 8 | **1,5p** | **TV4, TV3** | **Demo sống** |
| — | **10:30 – 11:30** | **Demo Cảnh 4:** `floor7` `FORBIDDEN` · Admin Enroll 1-lần + khóa user (`3,5 ms`) + Audit Verify UI · `./run verify-audit` · `./run rmi` · `./run archive` · `/cap/{id}.xml` (XML-DSig) | **1,0p** | **TV2, TV4** | **Demo sống** |
| 11 | **11:30 – 12:00** | **Slide 17:** Kết luận 3 trụ cột (70% LTM + 30% Tier-2 + Thực tế) & Mời Hội đồng đặt câu hỏi | 30s | **TV4** | **Kết luận** |

### Danh sách slide `[Phụ lục / Q&A]` & `[Dự phòng Demo]` (nhảy trực tiếp khi Hội đồng hỏi sâu)

| # | Slide | Nhãn | Người phụ trách | Dùng khi giảng viên hỏi về |
|---|---|---|---|---|
| 2 | Bài toán thực tế: gửi tin thôi là chưa đủ | `[Phụ lục / Q&A]` | **TV1** | 4 lỗ hổng thực tế: target 40 zone, ACK 2 tầng + Roll-Call, Active-Standby HA `1,99 s`/`3,63 s`, Internal CA/mTLS/Audit Chain/XML-DSig |
| 8 | Retry idempotent, Crash Recovery & Active-Standby HA | `[Phụ lục / Q&A]` | **TV4** | Backoff `3s/6s/12s`, HA `:9448`, `haEpoch` đơn điệu + chống split-brain, PG 18.3 `pg_try_advisory_lock` (`7/7`), failover `1,99 s`/`2,39 s`/`3,63 s` |
| 9 | Bảo mật Tier-2: PKI nội bộ, mTLS, Audit Chain & XML-DSig | `[Phụ lục / Q&A]` | **TV2** | Internal Root CA + mTLS, Argon2id `19 MiB`, Operator `8h` TTL + RAM Bearer, SHA-256 Chain `004`, CAP XML-DSig, TLS RMI `:9446` + Archive `:9449` + WSS `:9444` |
| 10 | Multicast + TLS SYNC Pull: Đánh đổi định lượng trung thực (Bài 8) | `[Phụ lục / Q&A]` | **TV4** | So sánh sòng phẳng `TCP_SCOPED_FANOUT` (`102,8 KB`) vs `Scoped 10% E2E` (`163,9 KB`, −84,8% frame / −85,5% B vs `Full 100%`, +150,0% / +59,5% vs `TCP_SCOPED`) vs `TCP_FANOUT` vs `Full 100%` |
| 11 | Hệ sinh thái 4 giao diện & Eco GPU 3D Digital Twin | `[Phụ lục / Q&A]` | **TV1** | 7 tab, Eco GPU (`0/2/10/30` vs `60` FPS, `DPR <= 1.5`), Night Sky Dome, `61/61` test Dashboard (0 console error / 0 Three.js warning, incl. `HA_PROMOTED`/`RECOVERY`/`SESSION_TTL_EXPIRED`), Admin Search/Logout/Audit Verify UI, HA/DB/mTLS badges |
| 12 | Thiết bị thật: Zone Beacon trên ESP32-S3 | `[Phụ lục / Q&A]` | **TV3** | RAM `17,9%` (`58.572 B`), Flash `20,7%` (`1.358.911 B`), pin `aegis-ca.crt`, strict `SERVER_HELLO` nonce/serverId, **12/12 H01–H12 PASS** + **HA `kill -9` `3,63 s` PASS** |
| 18 | Dự phòng: Sổ tay Lệnh Demo 2 Máy, ESP32 & Tier-2 HA | `[Dự phòng Demo]` | **TV1–TV4** | Sổ tay lệnh thực chiến 2 máy + ESP32 + Tier-2 HA + `./run verify-audit` + `./run rmi` + `./run archive` |

---

## 3. Nội dung chi tiết từng slide (khớp bố cục 18 slide với `SLIDES.pptx`)

### Slide 1 — Trang bìa *(Trọng tâm 1/10 · TV1 · 00:00–00:20)*
- **Tiêu đề:** AEGIS — Emergency Broadcast System · Hệ thống thông báo khẩn cấp & điều hành an toàn cho tòa nhà văn phòng (**Tier-2: 2A + Hybrid**).
- **Huy hiệu kiểm chứng nổi bật:** **`695/695 PASS · HA 1,99 s · 12/12 ESP32`**.
- **Nhóm AEGIS-EBS (SE 2023–2027):** Nguyễn Ngọc Tình (2380614851 · TV1) · Bùi Thanh Long Ẩn (2380600103 · TV2) · Nguyễn Hoàng Tùng (2380602485 · TV3) · Võ Thành Đông (2380600518 · TV4) · GVHD: ThS. Nguyễn Văn Cẩn · Năm học 2025–2026.
- **Lịch trình 12,0 phút:** 10 slide trọng tâm (**5,5p**) · Demo sống (**6,0p**) · Kết luận Slide 17 (**0,5p**) · Phụ lục Q&A: Slide `2, 8–12` · Dự phòng Demo: Slide `18`.
- **Nhãn bắt buộc:** `SIMULATION / TRAINING — không thay thế hệ thống báo cháy`.
- **Ghi chú người nói (TV1 · 20s):** Mở bằng tình huống 15 giây (cúp điện + mùi khói Phòng Kỹ thuật 5A), chốt nhãn SIMULATION/TRAINING và dẫn thẳng vào 4 câu hỏi giảng viên.

### Slide 2 `[Phụ lục / Q&A]` — Bài toán thực tế: gửi tin thôi là chưa đủ *(TV1)*
- **4 trụ cột bài toán thực tế:**
  1. **Đúng người, đúng khu vực (40 zone):** Chọn đích theo tòa nhà, tầng hoặc từng phòng trong `10 tầng × 4 zone`, đóng băng `target snapshot` ngay lúc phát.
  2. **Biết đích danh ai chưa xác nhận (ACK 2 tầng + Roll-Call):** Tách máy đã lưu bền vững (`ACK_RECEIVED`) khỏi người đã bấm xác nhận (`ACK_USER`), theo dõi Live Safety Roll-Call.
  3. **Sẵn sàng cao Active-Standby HA (`1,99 s` / ESP32 `3,63 s`):** Mất gói tự retry `3s/6s/12s`; nút chính chết (`kill -9`) được nút dự phòng tiếp quản tự động (`1,99 s` ở mức tiến trình / `3,63 s` trên ESP32-S3 thật) không mất cảnh báo.
  4. **Phân quyền chặt, chuỗi tin cậy & hậu kiểm:** Internal Root CA + mTLS, RBAC theo tầng, SOS 2 chiều, chuỗi băm SHA-256 kiểm toán (`004`) và chữ ký số CAP 1.2 XML-DSig.

### Slide 3 — Mô hình Tier-2 (2A + Hybrid): 4 mặt phẳng & HA *(Trọng tâm 2/10 · Câu hỏi 1 · TV1 · 00:20–01:00)*
- **Kiến trúc Modular Monolith 4 mặt phẳng — Edge mặc định zero-Docker + Enterprise Hybrid:**
  - **1. Command Plane:** Desktop JavaFX `OperatorApp` (Laptop 2 qua TLS/mTLS `:9443`, 3 tab + tìm kiếm thiết bị + `150/N`, `HTTPS` SAN + `discoverTrusted()`) + Web 3D Digital Twin & Command Center v2 (`:5173`, **7 tab**, Eco GPU Mode, Night Sky Dome, Admin Search/Logout/Audit Verify UI, click phòng 3D, **0 console error / 0 Three.js warning**) đi qua **Java `WebBridgeServer` (`127.0.0.1:9445`, 100% Java — không còn cầu nối Python khi chạy thực tế)** dùng Operator/Admin Bearer **lưu RAM thuần (zero `localStorage`, TTL 8h)**.
  - **2. Delivery Plane:** Desktop JavaFX `ClientApp` (`HTTPS` SAN, mTLS, `PopupActionController` đa chu kỳ `ACK_USER`, AWT-free `javax.sound.sampled`, dòng trạng thái SOS riêng, HA auto-failover reconnect) · `JavaFleetManager` / Simulator (**500/500 ACK**, 0 retry, Chaos seed) · **ESP32-S3 Zone Beacon thật** (ghim `certs/aegis-ca.crt`, LAN offline, HA rediscovery `3,63 s`).
  - **3. Core, HA & Hybrid Persistence Plane:** `AegisServer` Java 24 (Virtual Threads · Sharded `FanoutEngine` 4 workers · **Active-Standby HA TLS `:9448`** với `haEpoch` đơn điệu + PostgreSQL `pg_try_advisory_lock` fencing · OWASP Argon2id `19 MiB` · Operator TTL `8h` · `ADMIN_QUERY <= 50 KiB` + DB `totalCount`/`query`/`floorNumber` · SHA-256 Audit Chain · CAP 1.2 XML-DSig · `RecoveryScanner` + `closeUser 3,5 ms`) trên **Hybrid 26 bảng đồng nhất (`001..004 == db/pg/001..004`)**: **Edge SQLite WAL** (zero-Docker mặc định) hoặc **Enterprise PostgreSQL 18.3 + HikariCP** (`--db-type postgres`).
  - **4. Discovery & Observability Plane (9 dịch vụ mạng + Vite `:5173`):** UDP Discovery `:9999` (`discoverTrusted()`) · Scoped Multicast `239.10.10.10:9998` (Ed25519) · WS/WSS Status `:9444` (`--ws-tls`) · TLS RMI `:9446` (`rmi+tls://`, JEP 290 server/registry/client + mTLS/`--rmi-token`) · HTTP `:9447` (CAP 1.2 XML-DSig, Prometheus `/metrics`, `/healthz`) · TLS `AlertArchive :9449` (Bài 6, `Semaphore(16)` + JEP 290 + loopback mTLS).

### Slide 4 — Chức năng chính: đáp ứng 6/6 yêu cầu đề tài *(Trọng tâm 3/10 · Câu hỏi 2A · TV2 · 01:00–01:35)*
- Bảng 6/6 yêu cầu đề tài ↔ Hiện thực AEGIS-EBS Tier-2 (`695/695 PASS`) ↔ Minh chứng sống:
  1. **Phát nhiều client:** Sharded `FanoutEngine` (4 worker theo `deviceId`) qua TLS `:9443` tới 40 phòng (`480` thiết bị seed), target snapshot đóng băng → Benchmark **500/500 ACK** (0 retry, publish `32,79 ms`, DB p95 `829,0 ms`).
  2. **Mức độ ưu tiên:** 4 mức `CRITICAL > EMERGENCY > WARNING > INFO`, `PriorityScheduler` chống bỏ đói (`burst <= 8`) → Đo thật **E1: `CRITICAL` `176,5 ms`** vượt 10.000 `INFO` (`10,9 s`).
  3. **Xác nhận đã nhận:** ACK 2 tầng `ACK_RECEIVED` (lưu bền) ≠ `ACK_USER` (người bấm) + **Live Safety Roll-Call** → Bấm ACK trên `ClientApp` thấy Roll-Call sạch `2/2` chỉ rõ đúng ESP32 phòng 5A.
  4. **Gửi lại & Sẵn sàng cao:** Retry `3s/6s/12s + jitter` (4 lần → `FAILED`), Reconnect `SYNC` (`0,27 s`), **Active-Standby HA `:9448`** (failover **`1,99 s`** chuẩn / **`2,39 s`** mTLS / **`3,63 s`** trên ESP32-S3 thật / **`9,998 s`** xuyên máy Mac→Win, 0 mất tin).
  5. **Ghi nhật ký & Hậu kiểm:** `audit_events` append-only + **SHA-256 Audit Hash-Chain** (`004`, `./run verify-audit` bắt sửa 1 byte) + **CAP 1.2 XML-DSig** (`RSA-SHA256`) + **TLS RMI `:9446`** & **TLS AlertArchive `:9449`**.
  6. **Phân quyền & Bảo mật:** **Internal Root CA + `--require-mtls`**, 5 vai trò RBAC kiểm từ DB mỗi lệnh, **OWASP Argon2id `19 MiB`** (`19.456 KiB`), **Operator `8h` absolute TTL** + RAM-only Bearer, Enroll 1-lần & `closeUser/Device` cắt socket ngay (**`3,5 ms`**).

### Slide 5 — Chức năng nâng cao & Tính ứng dụng thực tế *(Trọng tâm 4/10 · Câu hỏi 2B · TV2 · 01:35–02:25)*
- **Trái — 4 mức ưu tiên gắn vận hành tòa nhà hằng ngày → khẩn cấp (9 mẫu SOP song ngữ VI+EN khớp `ServerStore.java`):**
  - **`CRITICAL`** *(Khẩn cấp tối đa)*: Cháy / sơ tán khẩn cấp (`FIRE_EVAC`) → chiếm hàng đợi; thẻ đỏ + popup; 3D nhấp nháy đỏ; LED đỏ + còi liên hồi.
  - **`EMERGENCY`** *(Khẩn cấp)*: Rò khí/hóa chất (`HAZMAT_LEAK`), An ninh (`SECURITY_LOCKDOWN`), Cấp cứu y tế (`MEDICAL_HELP`) → ưu tiên cao; thẻ cam đỏ; đèn đỏ nháy + còi khẩn nhịp trung (đã đo sống trên ESP32-S3 thật `232,4 ms`).
  - **`WARNING`** *(Vận hành sự cố)*: Cúp điện (`POWER_OUTAGE`), Gián đoạn mạng (`NET_OUTAGE`), Rò rỉ nước (`WATER_LEAK`) → thẻ vàng; đèn vàng + bíp nhẹ, không gây hoảng loạn.
  - **`INFO` & `ALL_CLEAR`**: Bảo trì định kỳ (`PLANNED_MAINT`), **Báo an toàn 1 chạm (`ALL_CLEAR`, 10 phút, ký CAP 1.2 XML-DSig)** → xanh dương / màn xanh lá `ALL_CLEAR`, tắt còi & đóng popup ngay, CAP `<responseType>AllClear</responseType>`.
- **Phải — Vòng ứng phó khép kín 2 chiều (5 bước):**
  1. **`DEVICE_SOS` hiện trường:** Giữ nút SOS 3s trên ESP32-S3 hoặc nút `🆘 BÁO SỰ CỐ / SOS` trên `ClientApp` (vị trí lấy từ phiên TLS, bền vững 30 phút qua restart).
  2. **1-click Escalate (Chống báo động giả):** Tab `2. Báo cáo SOS` → `⚡ Xác minh & Phát cảnh báo ngay (Escalate 1 chạm)` → chọn Toàn tầng 5 → `Phát cảnh báo (PUBLISH)`.
  3. **Live Safety Roll-Call:** Điểm danh đích danh phòng/thiết bị chưa xác nhận `ACK_USER`.
  4. **`ALERT_UPDATE` (rev 2):** Cập nhật chỉ dẫn sơ tán ngay khi đang diễn ra, tăng revision không tạo bản tin trùng.
  5. **`ALL-CLEAR` (ADR 0002):** Lệnh kép `ALERT_CANCEL` (tombstone tắt còi/đóng popup ngay) + `INFO/ALL_CLEAR` 10 phút → màn xanh lá cả PC & ESP32, ký số **CAP 1.2 XML-DSig**.

### Slide 6 — Giao thức tự thiết kế EBSP/2.0 *(Trọng tâm 5/10 · 70% LTM · TV1 · 02:25–03:00)*
- **Khung truyền:** `4 byte độ dài (uint32 big-endian)` + thân JSON UTF-8 chặt **`1..65.536 B`** (từ chối quá cỡ **trước khi cấp phát**); đọc bằng `DataInputStream.readFully()` (Bài 2) chịu gói tách từng 1 byte hoặc dính khung (**57/57 test protocol PASS**); lệnh `ADMIN_QUERY(DEVICES)` giới hạn ngân sách khung **`<= 50 KiB`** + tìm kiếm/đếm trực tiếp DB (`totalCount`/`query`/`floorNumber`).
- **Phong bì chuẩn & Bắt tay chống giả mạo (`SERVER_HELLO`):** `{version: 2, type: "SERVER_HELLO", messageId, correlationId, sentAt, payload: {serverId: "AEGIS-BLD-A", nonce: "<echo-discovery>", serverTime: "..."}}` — buộc khớp chặt `nonce` và `serverId` trên cả Java client lẫn ESP32-S3 (từ chối nếu thiếu/`null`).
- **37 loại thông điệp tương thích ngược `version == 2`:** Bắt tay/xác thực (7) · Lệnh điều hành (9) · Phân phối & SOS (10) · Quản trị Admin (6) · Quan sát (5).

### Slide 7 — Luồng cảnh báo 6 bước, Sharded Fanout & ACK 2 tầng *(Trọng tâm 6/10 · 70% LTM · TV1 · 03:00–03:35)*
- **Chuỗi 6 bước:** `1. TLS / mTLS` (Internal CA + `HTTPS` SAN + `SERVER_HELLO` nonce/serverId) → `2. Kiểm quyền` (`ScopedRBAC` đọc DB + Operator `8h` TTL) → `3. Outbox + Hash` (`BEGIN IMMEDIATE` ghi alert, deliveries + SHA-256 Audit Chain) → `4. Sharded Fanout` (4 worker theo `deviceId` + `PriorityScheduler` burst ≤ 8) → `5. ACK_RECEIVED` (client lưu bền SQLite/LittleFS xong mới gửi) → `6. ACK_USER` (người tại phòng bấm nút, cập nhật Roll-Call).
- **4 con số đo thật nổi bật (`docs/evidence/`):**
  - **`500/500 ACK` (0 retry):** Sharded `FanoutEngine` 4 worker trên SQLite WAL + Argon2id `19 MiB` (`tier2-500client-bench.json`: publish `32,79 ms`, DB `p50=428,3 / p95=829,0 / p99=855,1 ms`, `1.003/1.003` audit chain hợp lệ).
  - **`176,5 ms` (E1):** `CRITICAL` cắt mặt 10.000 `INFO` (`10,9 s`).
  - **`1,99 s` / `3,63 s` (HA):** Active-Standby `kill -9` failover `1,99 s` chuẩn (`2,39 s` `--require-mtls`) và **`3,63 s`** `ONLINE` trở lại trên **ESP32-S3 thật** (0 mất tin).
  - **`0,27 s` (E5):** `SYNC` 1.000 cảnh báo lịch sử + 100 đang hoạt động.

### Slide 8 `[Phụ lục / Q&A]` — Retry idempotent, Crash Recovery & Active-Standby HA *(TV4)*
- **Timeline Retry 4 lần:** `Lần 1 (0s)` → `Lần 2 (+3s + jitter)` → `Lần 3 (+6s + jitter)` → `Lần 4 (+12s + jitter)` → `FAILED`; giữ `deliveryId`, đổi `messageId`, `recordAttemptAndMarkSent` ghi nguyên tử 1 tx, SQL rank guard chỉ tiến không lùi, tombstone chặn hồi sinh tin hủy.
- **Active-Standby HA (`:9448`) chống split-brain:** `HaReplicationServer` truyền `VACUUM INTO` snapshot + SHA-256 + heartbeat qua TLS (`ReentrantLock`, max 8 peer, `AuthRateLimiter`); **`haEpoch` đơn điệu lưu bền vững (`1→2→3`)** ghi trong `HA_PROMOTED` payload và trao đổi trên `HA_AUTH_OK`/`HA_HEARTBEAT`/`HA_SNAPSHOT` (lộ trên `/healthz` & `/api/health`) — **từ chối mọi heartbeat/auth mang epoch cũ** để chặn Primary cũ quay lại chiếm quyền; kèm `everAuthenticated` & cấm thăng cấp khi `SSLException` (`5/5` `HaActiveStandbyIntegrationTest` PASS).
- **Hybrid PostgreSQL 18.3 & Leader Fencing (`7/7` native PG 18.3 ITs PASS):** Chuyển Enterprise bằng 1 cờ `--db-type postgres` (HikariCP, đúng 26 bảng `db/pg/001..004`), kết nối keeper giữ khóa phân tán **`pg_try_advisory_lock(hashtext('aegis_ha_leader:' || ?))`** chặn tuyệt đối 2 Primary song song hoặc Standby bị cô lập tự thăng cấp (`5/5` persistence + `2/2` server native PG 18.3 ITs PASS).
- **Đo sống `kill -9` (25/12/2026):** Process-level **`1,99 s`** chuẩn (`smoke-2026-12-25.log`) / **`2,39 s`** `--require-mtls` (`smoke-mtls-2026-12-25.log`); xuyên máy **Mac→Windows `9,998 s`** (`402/402 VALID`, 0 mất tin); **ESP32-S3 thật** Standby promoted `2.910,4 ms` → ESP32 `ONLINE` **`3,63 s`** (`3.630,7 ms`) → `SYNC` `3,83 s`, 0 cảnh báo mất, **`14/14 VALID`** chuỗi băm SHA-256 nối liền Primary → `RECOVERY` → `HA_PROMOTED` → Standby; E5 `SYNC` 1.000 tin trong `0,27 s`.

### Slide 9 `[Phụ lục / Q&A]` — Bảo mật Tier-2: PKI nội bộ, mTLS, Audit Chain & XML-DSig *(TV2)*
- **Bảng phòng thủ chiều sâu (6 tình huống đo thật):**
  - `floor7` phát tầng 5 / toàn tòa → `ScopedRBAC` đọc DB mỗi lệnh → `FORBIDDEN + audit`.
  - Sai mật khẩu >10 lần (`:9443/:9448`) → `AuthRateLimiter` trước Argon2id → `RATE_LIMITED`.
  - Admin khóa user/device → `SessionRegistry.closeUser/Device` → đóng socket TLS trong **`3,5 ms`**.
  - `./run rmi` thiếu client cert dưới `--require-mtls` → TLS RMI `:9446` `needClientAuth` → `certificate_required`.
  - Sửa 1 byte bảng `audit_events` → SHA-256 Chain (`004`) + `./run verify-audit` → `exit 1` (chỉ đích danh `seq=2`).
  - Sửa 1 ký tự `/cap/{id}.xml` → W3C Enveloped CAP 1.2 XML-DSig → `verifySignature = false`.
- **Chuẩn mật mã & phiên mặc định:** **OWASP Argon2id `19 MiB`** (`19.456 KiB`, `t=2, p=1`), `--unique-device-secrets` (file quyền `0600`), **Operator absolute session TTL `8h`**, Operator Bearer **chỉ lưu RAM**.
- **4 thẻ trụ cột bảo mật:**
  1. **Internal Root CA & mTLS:** `aegis-ca.p12/.crt` ký Primary/Standby (`serverAuth,clientAuth`) & client (`clientAuth`); Java client + `LoopbackEbspClient` ép `HTTPS` SAN + `SERVER_HELLO` nonce/serverId; ESP32-S3 kiểm chặt `nonce`/`serverId` (từ chối thiếu/`null`).
  2. **SHA-256 Audit Chain (`004`):** Giữ đúng 26 bảng (`004_audit_hash_chain.sql` & `db/pg/004`), `UNIQUE seq_no`, mã hóa tiền tố độ dài (`<len>:<val>;` / `null;`), kiểm định bằng `./run verify-audit` & nút Admin UI Verify.
  3. **CAP 1.2 XML-DSig:** Ký `RSA-SHA256` enveloped trên `/cap/{id}.xml`, kiểm XSD `CAP-v1.2.xsd`, tắt XXE/DTD, ép duy nhất `[Transform.ENVELOPED]`.
  4. **TLS RMI `:9446`, TLS Archive `:9449` & WSS `:9444`:** RMI gắn JEP 290 server/registry/client + mTLS/`--rmi-token`; `AlertArchive :9449` gắn JEP 290 + ép loopback-only & mTLS khi `--require-mtls`; WS hỗ trợ `--ws-tls` (`wss://`) & Origin lowercase (`403` nếu rỗng).

### Slide 10 `[Phụ lục / Q&A]` — Multicast + TLS SYNC Pull: Đánh đổi định lượng trung thực *(TV4)*
- **Đo thật E2E Bài 8 (`fanout-tier2-scoped10.json` & `fanout-tier2-full100.json`, 25/12/2026 — `16 subscriber × 100 tin × 512 B` trên `239.10.10.10`, TTL=1, tính đầy đủ hint + bước kéo TLS SYNC):**
  - **`TCP_SCOPED_FANOUT`** *(cùng phạm vi 2/16, 200 deliveries)*: **`102,8 KB` (`102.762 B`) / `200` frames**.
  - **`Scoped 10% E2E`** *(`MULTICAST_HINT_PLUS_TLS_SYNC`, 2/16 đúng phạm vi, 0 lượt TLS fetch ngoài phạm vi, 1.400 hint bị bỏ qua)*: **`163,9 KB` (`163.901 B`) / `500` frames**
    - So với **`Full 100% E2E` (unscoped pull `3.300` frames / `1.134.238 B`)**: **−84,8% frame / −85,5% byte** (tránh `2.800` frame TLS SYNC ngoài phạm vi — **triệt tiêu bão SYNC toàn tòa nhà**!).
    - So với **`TCP_SCOPED_FANOUT` cùng phạm vi (`200` frames / `102.762 B`)**: **+150,0% frame / +59,5% byte** (chứng minh sòng phẳng rằng scoped multicast là **kênh đánh thức advisory bổ trợ** cho TLS push có thẩm quyền, không thay thế TCP unicast đích danh!).
  - **`TCP_FANOUT`** *(toàn tòa 16/16, 1.600 deliveries)*: **`822,1 KB` (`822.144 B`) / `1.600` frames**.
  - **`Full 100% E2E`** *(toàn tòa 16/16 kéo TLS)*: **`1.134,2 KB` (`1.134.238 B`) / `3.300` frames** (**+106,3% frame / +38,0% byte** so với `TCP_FANOUT`).
- *(Ghi chú rõ lớp datagram hint-only trên `en0` — `fanout-report.json`, 8 sub × 200 tin, chưa tính bước kéo TLS: `1.600 → 200` writes **−87,5%** / `823,9 KB → 17,9 KB` **−97,8%**).*

### Slide 11 `[Phụ lục / Q&A]` — Hệ sinh thái 4 giao diện & Eco GPU 3D Digital Twin *(TV1)*
- Ảnh chụp thật Dashboard 3D LIVE (`twin-current-overview.png`, `tier2-twin-night.png`, `tier2-admin-audit.png`, `tier2-win-client.png`: 10 tầng × 4 zone · 241k tam giác · **`61/61` test Dashboard PASS**, Vite 8.3.8 build OK, **0 console error / 0 Three.js warning**):
  1. **Web 3D Digital Twin (7 tab) & Eco GPU Mode:** Twin · Sự cố · Chaos · Báo cáo · Phễu · Vận hành · Quản trị; nút `⚡ Eco GPU` (mặc định BẬT): `0 FPS` khi ẩn tab, `2 FPS` khi mở panel, `10 FPS` tĩnh, `30 FPS` khi có alert/tương tác (so với `60 FPS` khi tắt), `DPR <= 1.5`; **Night Sky Dome**; click phòng 3D chọn đích, 100% song ngữ VI/EN.
  2. **Command Center v2 & `OperatorApp`:** Operator Bearer chỉ lưu RAM (zero `localStorage`, 8h TTL), tìm kiếm/lọc tầng trên 480 thiết bị + nút đăng xuất Admin (`POST /api/admin/logout`), nút **Verify Audit Chain** trên Admin UI, bộ lọc `#admin-audit-action` có đủ **`HA_PROMOTED`, `RECOVERY`, `SESSION_TTL_EXPIRED`**, huy hiệu sức khỏe HA/DB/mTLS; JavaFX `OperatorApp` 3 tab + tìm kiếm thiết bị + cảnh báo cắt gọn `150/N` qua TLS/mTLS (`HTTPS` SAN).
  3. **`ClientApp` (PC) & 4. `ESP32-S3`:** Hero Card đổi màu ưu tiên, `PopupActionController` đa chu kỳ `ACK_USER`, âm thanh AWT-free (`javax.sound.sampled`), dòng trạng thái SOS riêng, tự reconnect chuyển đổi HA failover, nhãn 40 phòng thật, màn xanh `ALL_CLEAR` & nút báo SOS 2 chiều.

### Slide 12 `[Phụ lục / Q&A]` — Thiết bị thật: Zone Beacon trên ESP32-S3 *(TV3)*
- Hình minh họa giao diện mô phỏng (`zone-beacon-simulator.png`, chú thích rõ board thật trình diễn trực tiếp):
  1. **Build sạch & Tin cậy PKI 2 tầng:** `pio run` 0 lỗi — RAM **`17,9%` (`58.572 / 327.680 B`)**, Flash **`20,7%` (`1.358.911 / 6.553.600 B`)**; ghim **`certs/aegis-ca.crt`** (Internal Root CA, `CN=AEGIS-BLD-A`, không `setInsecure()`), kiểm chặt `SERVER_HELLO` **`nonce`/`serverId`** (từ chối nếu thiếu/`null`), đồng bộ UTC LAN offline từ `SERVER_HELLO.serverTime`.
  2. **12/12 kiểm chứng phần cứng thật `H01–H12 PASS` (`docs/evidence/hardware/2026-12-25-tier2-zone-beacon.md`):** Đóng sạch các hạng mục Tier-1 chưa thử — **`EMERGENCY`** (`GAS_LEAK`, **`232,4 ms`**), **`Auto-Expiry`** (TTL 15 s → `ALERT_EXPIRED` `+867,8 ms` → `CANCEL_PUSH` → `ACK_CANCEL` **`200,5 ms`**), và **`H10` mất điện / hard-reset LittleFS** (tắt Primary → RTS reset `POWERON` → nạp **15 cảnh báo từ flash trước Wi-Fi `3,26 s`** khi 0 server chạy; sau bật lại `SYNC` 0 lặp & `CANCEL` xác nhận tin vẫn `ACTIVE`; chuỗi audit Test A **`20/20 VALID`**).
  3. **Chuyển đổi dự phòng HA `kill -9` thật trên ESP32-S3 (`3,63 s` PASS):** `kill -9` Primary → Standby thăng cấp trong **`2.910,4 ms`** → ESP32 khám phá Standby (`:19443`) qua UDP `:9999` trong **`3.052,4 ms`**, xác minh leaf cert riêng của Standby bằng Internal Root CA trong **`282 ms`**, trở lại **`ONLINE` trong `3.630,7 ms`** và **`SYNC_RESULT` trong `3.834,2 ms`** (0 cảnh báo mất, `ALL_CLEAR` im còi `419,8 ms`, **`14/14 VALID`** chuỗi audit nối liền Primary→`RECOVERY`→`HA_PROMOTED`→Standby, `./run archive` & `./run rmi` đều `rc=0`).

### Slide 13 — Ưu điểm nổi bật của AEGIS-EBS (Tier-2) *(Trọng tâm 7/10 · Câu hỏi 3 · TV4 · 03:35–04:10)*
- Bảng so sánh trung thực 3 cột (*App Socket Chat / UDP cơ bản* · *Cloud Push / MQTT Broker* · **AEGIS-EBS Tier-2 2A + Hybrid**) trên 5 tiêu chí:
  1. **Nền tảng LTM (70%):** Tự cài EBSP/2.0, đủ Bài 1–9 + Active-Standby HA TLS `:9448` + TLS RMI `:9446` / TLS AlertArchive `:9449`.
  2. **Mất Internet & Sập nút:** Chạy độc lập **100% LAN offline** (PC + ESP32-S3) + **Active-Standby HA `1,99 s` / ESP32 `3,63 s` / Mac→Win `9,998 s`** (`haEpoch` + PG `pg_try_advisory_lock`) + Hybrid PostgreSQL 18.3.
  3. **Xác nhận & Quy mô:** ACK 2 tầng (`ACK_RECEIVED` ≠ `ACK_USER`) + Live Roll-Call + Sharded Fanout **`500/500 ACK`** (0 retry).
  4. **Bảo mật & Hậu kiểm:** Internal Root CA / mTLS + OWASP Argon2id `19 MiB` + Operator `8h` TTL + SHA-256 Audit Chain + W3C Enveloped CAP 1.2 XML-DSig.
  5. **Trải nghiệm & Chuẩn mở:** 4 giao diện (3D Twin Eco GPU 7 tab `61/61` · 0 console error) + phần cứng ESP32-S3 thật (`12/12` H01–H12) + OASIS CAP 1.2 & Prometheus.

### Slide 14 — Đánh giá Nền tảng LTM — 70% (Bài 1 đến Bài 9) *(Trọng tâm 8/10 · Câu hỏi 4A · TV4 · 04:10–04:40)*
- Bảng ánh xạ Bài 1–9 (`COURSE-MAP.md`):
  - **Bài 1–2:** **9 cổng** phân tầng; `FrameCodecImpl` 4B BE + `DataInputStream.readFully()` (**57** test protocol, tách từng 1B).
  - **Bài 3:** Virtual threads + Sharded `FanoutEngine` (4 worker theo `deviceId`), `BoundedWriterQueue` (256) (**`500/500 ACK`**, 0 retry).
  - **Bài 4:** `detectLanAddress()` lọc NIC ảo (bao gồm Linux `br-`/`veth`/`virbr`/`podman`/`cni`/`flannel`), kiểm lớp D (`MulticastConfig`; không dùng `URL`).
  - **Bài 5:** `TlsGateway :9443` (Internal Root CA / mTLS) + `HaReplicationServer :9448` (`haEpoch` đơn điệu + PG `pg_try_advisory_lock`; **`5/5`** HA + **`2/2`** PG server ITs, live `kill -9` `1,99 s` / `2,39 s` / ESP32 `3,63 s`).
  - **Bài 6:** TLS `AlertArchive :9449` (bounded virtual threads + JEP 290 `ObjectInputFilter` + loopback mTLS; `AlertArchiveTest` 10/10, `./run archive`).
  - **Bài 7:** UDP Discovery `:9999` + `discoverTrusted()` (`HTTPS` SAN + `CN==AEGIS-BLD-A` + kiểm chặt `SERVER_HELLO` `nonce`/`serverId` trên cả **Java lẫn ESP32-S3**; `--host auto`).
  - **Bài 8:** `MulticastSocket` `239.10.10.10:9998` (TTL 1), Scoped Ed25519 `ALERT_HINT` (**67** test lab) — đo E2E trung thực: **−84,8% frame / −85,5% B so với Full 100% pull**, **+150,0% frame / +59,5% B so với `TCP_SCOPED_FANOUT`** (hint-only `en0` −87,5%/−97,8%).
  - **Bài 9:** TLS RMI `EbsStatsServer` (`rmi+tls://127.0.0.1:9446/EbsStats`) + JEP 290 server/registry/client + mTLS/`--rmi-token` (`RmiStatsIntegrationTest`, `./run rmi`).

### Slide 15 — Đánh giá 30% Hoàn thiện & Số liệu đo thật (Tier-2) *(Trọng tâm 9/10 · Câu hỏi 4B · TV4 · 04:40–05:10)*
- **4 thẻ KPI lớn:**
  - **`695`** — *test tự động PASS, 0 lỗi (`609 Java · 61 Web · 25 Python`; nền lưu trữ `663` tại `verify-2026-12-25.log` + `32` test hồi quy PR #23–#24)*
  - **`500/500`** — *100% `ACK_RECEIVED` · 0 retry (publish `32,8 ms` · DB p95 `829 ms`)*
  - **`1,99 s`** — *HA `kill -9` failover (`2,39 s` mTLS · **`3,63 s` ESP32-S3 thật** · `9,998 s` Mac→Win · 0 mất tin)*
  - **`12/12 HW`** — *ESP32-S3 `H01–H12` + HA PASS (RAM `17,9%` · Flash `20,7%` · TLS `282–319 ms`)*
- **2 thẻ tổng kết dưới:**
  - **Hiệu năng, HA & Hybrid Persistence đo thật:** 500 client (4 shard): `500/500 ACK`, DB `p50=428,3 / p95=829,0 / p99=855,1 ms`, `1.003/1.003` chuỗi audit; Active-Standby HA (`haEpoch` 1→2→3, Mac→Win `9,998 s` `402/402 VALID`) & **7/7 native PostgreSQL 18.3 ITs** (kèm `pg_try_advisory_lock`); Bài 8 trung thực (`−84,8% / −85,5%` vs Full 100% pull, `+59,5% B` vs `TCP_SCOPED`); E1 `CRITICAL` `176,5 ms` vs `INFO` `10,9 s`; E5 `SYNC` `0,27 s`.
  - **Bảo mật chiều sâu, Kiểm định & Eco GPU:** `695/695 PASS` trên `main` CI (nền `663/663` tại `verify-2026-12-25.log` + `+32` hồi quy PR #23–#24) + peer-review Tier-2 PASS (0 lỗi mở) + CLI `--help` (`verify-audit`/`rmi`/`archive` exit 0); Internal Root CA + mTLS + WSS + Argon2id `19 MiB` + Operator `8h` TTL + SHA-256 Audit Chain + CAP 1.2 XML-DSig; 3D Twin 7 tab Eco GPU + Night Sky Dome (`0/2/10/30` FPS, **0 console error / 0 Three.js warning**, `61/61` test incl. `HA_PROMOTED`/`RECOVERY`/`SESSION_TTL_EXPIRED`); ESP32-S3 `12/12` H01–H12 + HA `3,63 s`.

### Slide 16 — Hạn chế trung thực (sau Tier-2) & Hướng phát triển *(Trọng tâm 10/10 · Câu hỏi 4C · TV4 · 05:10–05:30)*
- Tier-2 đã xóa SPOF, nâng Argon2id `19 MiB`, thêm PG 18.3 Hybrid + `pg_try_advisory_lock`, `haEpoch`, XML-DSig, Audit Chain và đóng `12/12` phần cứng ESP32 — dưới đây là **4 giới hạn còn lại trung thực**:
  1. **Cửa sổ RPO ngắn ở Edge SQLite HA:** Active-Standby SQLite WAL sao chép snapshot `VACUUM INTO` nên có RPO nhỏ giữa hai nhịp nếu Primary chết đột ngột (**chế độ Hybrid PostgreSQL dùng chung DB + `pg_try_advisory_lock` đã xóa cửa sổ này**). *→ Hướng mở rộng:* Cụm Active-Active / floor relay đa site.
  2. **Internal Root CA chưa có OCSP/CRL & Neo `headHash` ngoài DB:** Bật `--ws-tls` yêu cầu trình duyệt tin `aegis-ca.crt`; chuỗi SHA-256 cần neo `headHash` ra kho bất biến ngoài DB; còn thiếu quota frame/giây & bộ lọc log masking tập trung. *→ Hướng mở rộng:* KMS/HSM, OCSP/CRL, external audit anchor.
  3. **Multicast LAN `TTL=1` & Đánh đổi lưu lượng pull:** Phụ thuộc IGMP router; scoped hint+TLS pull tốn **`+59,5%` byte** so với `TCP_SCOPED_FANOUT` cùng phạm vi (và full-building `100%` tốn **`+38,0%`** so với `TCP_FANOUT`), chứng minh multicast chỉ là kênh đánh thức advisory. *→ Hướng mở rộng:* Đo CPU/RSS/WAL & benchmark đa switch LAN thật.
  4. **Nguyên mẫu 1 board ESP32-S3 & Phạm vi học thuật:** Dù đã kiểm chứng đủ **`12/12` H01–H12 + HA `3,63 s`** (`pio run` 0 lỗi), vẫn chỉ là 1 board nguyên mẫu với hộp thư LittleFS tối đa 16 tin, chưa cấp phát hàng loạt / OTA ký số; hệ thống phục vụ `SIMULATION/TRAINING`. *→ Hướng mở rộng:* Cấp phát hàng loạt, OTA ký số & chuẩn PCCC.

### Slide 17 — Kết luận & Mời Hội đồng đặt câu hỏi *(Kết luận · TV4 · 11:30–12:00)*
- **70% Nền tảng LTM:** Tự cài đặt trọn vẹn EBSP/2.0 trên TCP/TLS, phủ đủ Bài 1–9 — nâng cấp TLS RMI `:9446`, TLS AlertArchive `:9449`, Active-Standby HA `:9448` (`haEpoch` + PG lock) và đo E2E Scoped Multicast+TLS SYNC trung thực.
- **30% Hoàn thiện Tier-2:** **`695/695` test PASS** trên `main` CI (`609 Java · 61 Web · 25 Py` + ESP32 0 lỗi; nền lưu trữ `663/663` tại `verify-2026-12-25.log`), **`12/12` phần cứng ESP32-S3 + HA `3,63 s`**, **`500/500 ACK`**, HA failover **`1,99 s` / `2,39 s` mTLS / `9,998 s` Mac→Win**, PostgreSQL 18.3 Hybrid (`7/7` native ITs), SHA-256 Audit Chain, CAP 1.2 XML-DSig, Eco GPU 3D 7 tab (0 console error).
- **Tính ứng dụng thực tế:** 100% LAN offline cho cả PC & ESP32-S3; vận hành hằng ngày (9 SOP) + vòng khép kín `SOS → Escalate → Roll-Call → Update → All-Clear` chuẩn OASIS CAP 1.2.
- Nút cam: **`Em xin mời thầy/cô đặt câu hỏi`**.

### Slide 18 `[Dự phòng Demo]` — Sổ tay Lệnh Demo 2 Máy, ESP32 & Tier-2 HA *(TV1–TV4)*
- **MacBook (TV1):** `./run demo reset DEV-A-F05-A-02 DEV-A-F05-B-01 && ./run` *(hoặc `./run --ws-tls` / `./run --require-mtls` / `./run postgres`)* → mở `http://localhost:5173` (3D Twin Eco GPU).
- **Laptop Windows (TV2 & TV3 — PowerShell):** `.\run.cmd operator-ui auto` (`admin` / `admin-demo-secret`) · `.\run.cmd client DEV-A-F05-B-01 auto` (chép `certs/aegis-truststore.p12` từ Mac).
- **ESP32-S3 · F05-A (TV3):** Cắm cổng COM → tự tìm UDP `:9999`, ghim `certs/aegis-ca.crt` (`CN=AEGIS-BLD-A`), TLS `282–319 ms`, đồng bộ UTC offline → `ONLINE` (`DEV-A-F05-A-02`).
- **Khối 1 · Cảnh 1+2 (3,5p):** `POWER_OUTAGE` (`WARNING`, Tầng 5) → ACK `2/2` → Giữ SOS ESP32 3s → Tab 2 `Escalate` (Toàn tầng 5) → `CRITICAL` → `UPDATE` rev 2 → `ALL-CLEAR` xanh lá.
- **Khối 2 · Cảnh 3 (1,5p):** Đóng `ClientApp` / Fleet Start (20) + Retry demo → `FAILED` → mở lại tự `SYNC`; dẫn `500/500 ACK`, E1 (`176,5 ms`), E5 (`0,27 s`) & Bài 8 (`−84,8%/−85,5%` vs Full 100%, `+59,5% B` vs `TCP_SCOPED`).
- **Khối 3 · Cảnh 4 (1,0p):** `floor7` tầng 5 → `FORBIDDEN` · Admin Enroll 1-lần + Khóa user (`3,5 ms`) + Verify Audit Chain · `./run verify-audit` · `./run rmi` (`rmi+tls://`) · `./run archive` (`tls://:9449`) · `/cap/{id}.xml` (XML-DSig).
- **Demo sống Tier-2 HA (Q&A):** `./run ha-primary --ha-failover-ms 2000` & `./run ha-standby 127.0.0.1:9448 --tls-port 9543 --http-port 9547 ...` → `kill -9` Primary → `1,99 s` `UP/PROMOTED` (`3,63 s` ESP32-S3 tự chuyển sang Standby!).
- **Demo Audit Tamper & CLI `--help` (Q&A):** `./run verify-audit --db aegis.db` (exit 0) → sửa 1 dòng `seq_no=2` trên bản sao → `./run verify-audit` (exit 1, báo đúng `seq=2`); `./run verify-audit --help`, `./run rmi --help`, `./run archive --help` đều exit `0`.

---

## 4. Q&A dự kiến (vấn đáp sau 12 phút)

### 4.1. Câu hỏi kiến trúc & giao thức (Tier-2 2A + Hybrid)

**Q1. Vì sao dùng TCP nếu vẫn cần ACK tầng ứng dụng?**
> TCP ACK chỉ xác nhận byte đã tới buffer OS, không chứng minh nghiệp vụ. `ACK_RECEIVED` chứng minh client **đã lưu bền vững vào hộp thư cục bộ** (`SQLite WAL`/`LittleFS`); `ACK_USER` chứng minh **con người đã bấm xác nhận** tại phòng.

**Q2. Vì sao không dùng MQTT/Firebase (cloud push/broker)?**
> Yêu cầu 70% CMP180 là **tự cài đặt giao thức trên Java Socket**; ngoài ra khi tòa nhà mất Internet do sự cố điện/mạng, cloud push sẽ tê liệt còn AEGIS-EBS vẫn chạy độc lập **100% trong LAN cho cả PC lẫn ESP32-S3** (nhờ đồng bộ UTC từ `SERVER_HELLO.serverTime`), đồng thời có Active-Standby HA `:9448` ngay trong mạng nội bộ.

**Q3. Retry có bảo đảm exactly-once không?**
> **Không.** Mạng là **at-least-once có giới hạn** (4 lần thử `3s/6s/12s + jitter` rồi `FAILED`), kết hợp khử trùng `(alertId, revision, deviceId)`, SQL rank guard và tombstone để đạt **effectively-once trên giao diện** (đúng 1 popup).

**Q4. Vì sao multicast chỉ là Advisory Hint? Đánh đổi thực tế ra sao?**
> UDP multicast không tin cậy và dễ giả mạo (RFC 8085). Server ký Ed25519 cho mỗi `ALERT_HINT` kèm `floorNumber`/`zoneCode` (cửa sổ 30 s) để client lọc bỏ hint ngoài phạm vi. Đo thật 16 sub × 100 tin (`fanout-tier2-scoped10.json` vs `full100.json`): `scoped10` (`500` frame / `163.901 B`, 0 fetch ngoài phạm vi) giảm **−84,8% frame / −85,5% byte** so với unscoped `full100` pull (triệt tiêu bão `SYNC`), nhưng tăng **+150,0% frame / +59,5% byte** so với `TCP_SCOPED_FANOUT` cùng phạm vi (`200` frame / `102.762 B`). Điều này chứng minh minh bạch multicast là kênh đánh thức bổ trợ chứ không thay thế TCP unicast đích danh.

**Q5. Nếu server trung tâm chết (`kill -9`) thì sao? Làm sao chống split-brain?**
> Xem [`docs/adr/0003-tier2-ha-hybrid-trust-audit.md`](../adr/0003-tier2-ha-hybrid-trust-audit.md): Ở **Edge HA**, `HaReplicationServer` (`:9448`) truyền snapshot `VACUUM INTO` + SHA-256 + heartbeat TLS; Standby chỉ thăng cấp sau `everAuthenticated`, cấm thăng cấp khi `SSLException`, tăng **`haEpoch` đơn điệu lưu bền vững (`1→2→3`)** và từ chối mọi heartbeat/auth mang epoch cũ (`1,99 s` chuẩn / `2,39 s` mTLS / **`3,63 s`** trên ESP32-S3 thật, 0 mất tin, `14/14 VALID` chuỗi audit). Ở **Enterprise PostgreSQL 18.3**, mỗi nút giữ khóa phân tán `pg_try_advisory_lock(hashtext('aegis_ha_leader:' || ?))` trên kết nối keeper riêng, chặn tuyệt đối dual-active Primary hay Standby bị chia cắt mạng (`7/7` native PG 18.3 ITs PASS).

**Q6. Vì sao bỏ cầu nối Python và vì sao All-Clear là lệnh kép?**
> Xem [`0001-unified-tls-command-plane.md`](../adr/0001-unified-tls-command-plane.md) (100% Java, mọi xác thực/RBAC/audit quy về TLS `:9443`, `WebBridgeServer` dùng RAM-only Bearer) và [`0002-all-clear-compound-pattern.md`](../adr/0002-all-clear-compound-pattern.md) (`ALERT_CANCEL` tombstone tắt còi ngay + `INFO/ALL_CLEAR` 10 phút màn xanh lá chuẩn CAP 1.2 `<responseType>AllClear</responseType>` ký XML-DSig).

**Q7. Thiết bị tự phát cảnh báo giả bằng nút SOS thì sao?**
> `DEVICE_SOS` **không bao giờ tự broadcast**. Server lấy vị trí từ phiên TLS đã xác thực, khử trùng 30 s, lưu bền 30 phút trong `audit_events` và đẩy vào tab `2. Báo cáo SOS` để **Operator có thẩm quyền** xác minh rồi mới bấm `Escalate` và `PUBLISH`.

### 4.2. Câu hỏi bảo mật & hiệu năng

- **Internal Root CA & mTLS + `SERVER_HELLO` nonce:** Hệ thống dùng PKI 2 tầng (`certs/aegis-ca.crt`/`.p12`) ký riêng Primary, Standby (`serverAuth,clientAuth`) và client (`clientAuth`). JavaFX/CLI + `LoopbackEbspClient` bật `HTTPS` SAN; cả Java client lẫn ESP32-S3 đều ép chặt `SERVER_HELLO` `nonce`/`serverId` (từ chối thiếu/`null`).
- **OWASP Argon2id `19 MiB` & Phiên Operator:** Mặc định **19 MiB (`19.456 KiB`, `t=2, p=1`)** đạt chuẩn OWASP RFC 9106; rate-limit trước Argon2id; Operator **absolute session TTL `8h`** + Bearer chỉ lưu RAM; `--unique-device-secrets` (`0600`); khóa tài khoản cắt socket TLS ngay (**`3,5 ms`**).
- **Hậu kiểm chống sửa đổi:** Chuỗi băm **SHA-256 Audit Chain** (`004`, giữ đúng 26 bảng trên cả SQLite & PG, `./run verify-audit` + Admin UI) và chữ ký **W3C Enveloped CAP 1.2 XML-DSig** (`RSA-SHA256`, `[Transform.ENVELOPED]`, XSD-valid).
- **TLS RMI (`:9446`) & TLS AlertArchive (`:9449`):** Đều mã hóa TLS, gắn JEP 290 `ObjectInputFilter` (RMI có cả server + registry + client filter), hỗ trợ mTLS (`AlertArchive` ép loopback + `needClientAuth` dưới `--require-mtls`) và `--rmi-token`.

---

## 5. Tài liệu tham khảo & đối chiếu nhanh

1. [`docs/report/PRESENTATION-BRIEF.md`](PRESENTATION-BRIEF.md) — Hồ sơ thuyết trình chi tiết theo 4 câu hỏi giảng viên (Tier-2).
2. [`docs/guides/MASTER-GUIDE-AND-DEMO.md`](../guides/MASTER-GUIDE-AND-DEMO.md) & [`docs/guides/DEMO-DEFENSE-2MACHINES.md`](../guides/DEMO-DEFENSE-2MACHINES.md) — Sổ tay thao tác demo 2 máy + ESP32-S3 + Tier-2 HA.
3. [`docs/report/COURSE-MAP.md`](COURSE-MAP.md) · [`docs/report/DEFENSE-QA.md`](DEFENSE-QA.md) · [`docs/report/BAO-CAO.md`](BAO-CAO.md).
4. [`GLOSSARY.md`](../../GLOSSARY.md) · [`docs/adr/0003-tier2-ha-hybrid-trust-audit.md`](../adr/0003-tier2-ha-hybrid-trust-audit.md) · [`docs/design/PROTOCOL.md`](../design/PROTOCOL.md) · [`docs/design/SECURITY.md`](../design/SECURITY.md).
