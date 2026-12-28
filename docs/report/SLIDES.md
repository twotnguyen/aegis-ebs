# AEGIS-EBS — Dàn ý slide bảo vệ đồ án (12–15 phút · 10 slide trọng tâm + 1 kết luận + 7 phụ lục Q&A)

**Học phần:** CMP180 — Lập trình mạng máy tính (HUTECH) · **Đồ án:** AEGIS Emergency Broadcast System — **Hệ sinh thái Thực tế Tier-2 (2A + Hybrid)**  
**Giảng viên hướng dẫn:** ThS. Nguyễn Văn Cẩn · **Nhóm:** AEGIS-EBS (4 thành viên: TV1–TV4)  
**Cấu trúc chấm điểm:** Nền tảng Lập trình mạng **70%** (Bài 1–9) · Mức độ hoàn thiện, chuyên nghiệp (giao diện, chức năng & tính ứng dụng thực tế) **30%**  
**Kịch bản chuẩn 13,0 phút (nằm gọn trong khung 12–15 phút, khớp 1:1 với `SLIDES.pptx`, `PRESENTATION-BRIEF.md` và `DEMO-DEFENSE-ECOSYSTEM.md`):**
- **5,5 phút Trình chiếu (00:00–05:30):** **10 slide trọng tâm** (`1, 3, 4, 5, 6, 7, 13, 14, 15, 16`) bám sát **4 trụ cột của giảng viên**.
- **7,0 phút Demo sống Hệ sinh thái 5+ Thiết bị — 4 Cảnh liên hoàn (05:30–12:30):** Cảnh 1 (`1,0p` · Zero-CLI & Pre-Flight 6 đèn xanh) · Cảnh 2 (`1,5p` · `Facility Report` 2 chiều) · Cảnh 3 (`3,0p` · Cảm biến thật `KY-026`/`MQ-2` Local Pre-Alarm → `Escalate CRITICAL` + `Mute 30s` + Scoped Targeting T7 im lặng → `ALL-CLEAR` → Biên bản Hậu kiểm HTML/CSV) · Cảnh 4 (`1,5p` · Phòng thủ RBAC `floor7`, cắt TLS `3,5 ms`, `./run demo tamper-check`, `./run rmi`, `./run archive`, CAP XML-DSig).
- **0,5 phút Kết luận (12:30–13:00):** **Slide 17** → Mời Hội đồng đặt câu hỏi *(Q&A có đòn chốt sống **`kill -9` Active-Standby HA Failover**)*.
- **7 Slide `[Phụ lục / Q&A]` (không chiếu trong 13 phút chính, nhảy trực tiếp khi vấn đáp):** Slide **`2, 8, 9, 10, 11, 12, 18`**.

**Căn cứ kiểm chứng độc lập (28/12/2026 · [`verify-2026-12-28.log`](../evidence/verify/verify-2026-12-28.log)):**
- **Kiểm thử tự động:** **`730 / 730` PASS** (`0` fail, `0` error, `0` skip) = **`618` Java** (`aegis-protocol` 58 · `aegis-core` 76 · `aegis-persistence` 81 [26 bảng, 5/5 native PG 18.3] · `aegis-network-lab` 67 [đã khử trùng lặp multicast 2 tuyến macOS] · `aegis-server` 207 [`PostIncidentReportTest` 4/4, `FacilityReportProtocolTest` 4/4, PG 2/2, HA 5/5] · `aegis-client` 109 · `aegis-simulator` 20) + **`68` Dashboard** (`node --test`, Vite 8.3.8 OK, 0 console error) + **`25` Python** (`14 + 11`) + **`19` Flutter** (`18` unit/widget + `1` LIVE Dart↔Java 24 TLS 1.3 interop, `flutter analyze` 0 issues, `AEGIS-EBS.app` `51,5 MB`).
- **Firmware ESP32-S3 (`pio run`):** **`8 / 8` env PASS** (`zone-beacon` RAM **`18,0%`** `58.988 B`, Flash **`21,0%`** `1.374.663 B` tích hợp cảm biến lửa **KY-026** `GPIO 14/2` & khí/khói **MQ-2** `GPIO 1` + `hw-test` `7/7`). Mốc đo phần cứng thật **`12/12` `H01–H12` + HA `kill -9` `3,63 s`** lưu tại [`2026-12-25-tier2-zone-beacon.md`](../evidence/hardware/2026-12-25-tier2-zone-beacon.md); mạch gắn `KY-026`/`MQ-2` đã biên dịch sạch và sẵn sàng kiểm tra bàn thử vật lý trước giờ bảo vệ.
- **Giao thức & Bằng chứng mới:** EBSP/2.0 **`40` loại thông điệp** (thêm `REPORT_LIST`, `REPORT_STATUS_UPDATE`, `REPORT_UPDATE`), giữ đúng **`26` bảng DB**, `./run demo tamper-check` PASS (bắt 1-byte flip `seq=6` exit 1 `BROKEN`, DB live `VALID`), đóng gói CI `.github/workflows/release-apps.yml` (`AEGIS-EBS-Windows-x64.zip` + `AEGIS-EBS-Android.apk` + `scripts/build-windows-app.ps1`), `--reissue-server` SAN tự cập nhật giữ nguyên Internal Root CA `aegis-ca.crt`, 2 ảnh bằng chứng sống mới [`post-incident-report.png`](../evidence/app-v2/post-incident-report.png) & [`web-3d-twin-v2.png`](../evidence/app-v2/web-3d-twin-v2.png).

> ⚠️ **SIMULATION / TRAINING ONLY.** Mọi slide và demo đều gắn nhãn mô phỏng; không thay thế hệ thống báo cháy/sơ tán đã chứng nhận. Toàn bộ số liệu trình bày đều đo thật kèm **runId, commit SHA, cấu hình máy, thời điểm** (`docs/evidence/`).

---

## 1. Phân vai 4 thành viên & Ánh xạ 4 Trụ cột Giảng viên

| Thành viên | Slide chính đảm nhận | Slide `[Phụ lục / Q&A]` | Vai trò trong 7,0 phút Demo sống (Hệ sinh thái 5+ thiết bị) |
|---|---|---|---|
| **TV1** — Điều phối & Kiến trúc | **1, 3, 6, 7** (2m15s) | 2, 11 | Mở `AEGIS-EBS.app` (Zero-CLI) bấm **Pre-Flight 6 đèn xanh**, điều khiển màn hình chiếu **Web 3D Digital Twin** (MacBook), trình chiếu Biên bản Hậu kiểm HTML/PDF |
| **TV2** — Chức năng & Điều hành | **4, 5** (1m30s) | 9 | Thao tác **Win 1 (`Command Console`)**: xử lý `Facility Report` (`IN_PROGRESS → RESOLVED`), tiếp nhận `SENSOR_FIRE`/`SENSOR_GAS` SOS → **1-chạm `Escalate`**, Roll-Call, `ALL-CLEAR`, xuất Biên bản HTML/CSV, khóa phiên `floor7` (`3,5 ms`) |
| **TV3** — Nhân viên & Phần cứng IoT | *(dẫn hiện trường)* | 12 | Cầm **ESP32-S3 + KY-026/MQ-2** (Local Pre-Alarm + `SENSOR_FIRE` SOS + ACK tắt còi cục bộ), thao tác **Điện thoại Android** (gửi `Facility Report` báo hộ `F06-A`) & **Win 2 Tầng 5** (chạy nền Tray → bung full đỏ `CRITICAL` → thử **Mute 30s** → `ACK_USER`) |
| **TV4** — Ưu điểm, Đánh giá & Phòng thủ | **13, 14, 15, 16, 17** (2m15s) | 8, 10, 18 | Giữ **Win 3 Tầng 7** (chứng minh Scoped Targeting im lặng khi cháy T5 + nhận cảnh báo hợp lệ của `floor7`); chạy Cảnh 4 (`floor7` RBAC, `./run demo tamper-check`, `./run rmi`, `./run archive`, `/cap/{id}.xml` XML-DSig) & đòn chốt Q&A `kill -9` HA Standby |

**Đối chiếu rõ ràng 4 trụ cột bắt buộc của giảng viên:**
1. **Trụ cột 1 — Mô hình của dự án là gì?** → **Slide 3** (*TV1 — Kiến trúc Tier-2 4 mặt phẳng + Active-Standby HA `:9448` + Hybrid 26 bảng + Hệ sinh thái 5 đầu cuối đồng bộ qua duy nhất EBSP/2.0 TLS `:9443`, ADR-0001..0006*).
2. **Trụ cột 2 — Chức năng chính & nâng cao thực tế?** → **Slide 4** (*TV2 — 6/6 yêu cầu cốt lõi đề tài với `730/730 PASS` & `500/500 ACK`*) & **Slide 5** (*TV2 — Phần mềm chạy nền đa OS + `Mute 30s`, Đổi IP Nhà↔Hotspot `--reissue-server` giữ Root CA, `Facility Report` 2 chiều có hàng đợi offline, Cảm biến thật `KY-026`/`MQ-2` Local Pre-Alarm → 1-click Escalate → `ALL-CLEAR` → Biên bản Hậu kiểm HTML/CSV + Pre-Flight 6 đèn xanh*).
3. **Trụ cột 3 — Ưu điểm nổi bật của dự án là gì?** → **Slide 13** (*TV4 — Bảng so sánh trung thực 3 cột: App Socket/UDP cơ bản · Cloud Push / MQTT Broker · **AEGIS-EBS***).
4. **Trụ cột 4 — Đánh giá hoàn thiện (70% LTM · 30% Thực tế)?** → **Slide 14** (*TV4 — 70% phủ 9/9 bài CMP180 + Flutter `dart:io` TLS/UDP + sửa dedup multicast macOS 67/67*), **Slide 15** (*TV4 — 30% Hoàn thiện: `730/730 PASS`, `AEGIS-EBS.app` 51,5 MB + CI `.exe`/`.apk`, `8/8` firmware + `12/12` HW, `500/500 ACK`, HA `1,99 s`/`3,63 s`, Tamper Sandbox & 2 ảnh bằng chứng sống mới*), **Slide 16** (*TV4 — 4 hạn chế trung thực & Hướng phát triển*).

---

## 2. Bảng lịch trình chuẩn 13,0 phút (5,5p Slide + 7,0p Demo + 0,5p Kết luận · Khung 12–15 phút)

| Thứ tự | Mốc thời gian | Nội dung / Slide | Thời lượng | Người nói | Trụ cột / Nhãn |
|---|---|---|---:|---|---|
| 1 | 00:00 – 00:20 | **Slide 1:** Trang bìa (`730/730 PASS · 9/9 CMP180 · 5 Đầu cuối · ESP32 + KY-026/MQ-2`) + Câu chuyện 15s | 20s | **TV1** | Trọng tâm (1/10) |
| 2 | 00:20 – 01:05 | **Slide 3:** **Trụ cột 1** — Mô hình Tier-2 (2A+Hybrid) 4 mặt phẳng & Hệ sinh thái 5 đầu cuối | 45s | **TV1** | **Trụ cột 1** (2/10) |
| 3 | 01:05 – 01:40 | **Slide 4:** **Trụ cột 2A** — Chức năng chính: đáp ứng 6/6 yêu cầu đề tài (`730/730`, `500/500 ACK`) | 35s | **TV2** | **Trụ cột 2A** (3/10) |
| 4 | 01:40 – 02:35 | **Slide 5:** **Trụ cột 2B** — Chức năng nâng cao thực tế (App chạy nền, Facility Report, KY-026/MQ-2, Biên bản HTML/CSV) | 55s | **TV2** | **Trụ cột 2B** (4/10) |
| 5 | 02:35 – 03:10 | **Slide 6:** **70% LTM** — Giao thức EBSP/2.0 (**40** loại thông điệp, khung `<= 64 KiB`, `SERVER_HELLO` nonce) | 35s | **TV1** | **70% LTM** (5/10) |
| 6 | 03:10 – 03:40 | **Slide 7:** **70% LTM** — Luồng 6 bước, Sharded Fanout & ACK 2 tầng (`500/500`, E1 `176,5 ms`, HA `1,99 s`) | 30s | **TV1** | **70% LTM** (6/10) |
| 7 | 03:40 – 04:15 | **Slide 13:** **Trụ cột 3** — Ưu điểm nổi bật của AEGIS-EBS (so sánh 3 cột trung thực) | 35s | **TV4** | **Trụ cột 3** (7/10) |
| 8 | 04:15 – 04:45 | **Slide 14:** **Trụ cột 4A** — Đánh giá 70% Nền tảng LTM (9/9 bài CMP180 · 9 cổng · JEP 290 · `dart:io` TLS) | 30s | **TV4** | **Trụ cột 4A** (8/10) |
| 9 | 04:45 – 05:10 | **Slide 15:** **Trụ cột 4B** — Đánh giá 30% Thực tế (`730/730 PASS` · `.app`/`.exe`/`.apk` · `8/8` FW · `12/12` HW) | 25s | **TV4** | **Trụ cột 4B** (9/10) |
| 10 | 05:10 – 05:30 | **Slide 16:** **Trụ cột 4C** — 4 hạn chế trung thực & Hướng phát triển | 20s | **TV4** | **Trụ cột 4C** (10/10) |
| — | **05:30 – 06:30** | **Demo Cảnh 1:** `AEGIS-EBS.app` Zero-CLI → **Pre-Flight 6 đèn xanh** (Hotspot + `--reissue-server`) → Web 3D `ONLINE` | **1,0p** | **TV1** | **Demo sống** |
| — | **06:30 – 08:00** | **Demo Cảnh 2:** **`Facility Report` 2 chiều** (Điện thoại báo hộ `F06-A` → Win 1 `IN_PROGRESS → RESOLVED` → `REPORT_UPDATE` + 3D thẻ vàng) | **1,5p** | **TV3, TV2** | **Demo sống** |
| — | **08:00 – 11:00** | **Demo Cảnh 3:** **KY-026/MQ-2** ESP32-S3 → **Local Pre-Alarm** + `SENSOR_FIRE` SOS → **1-chạm `Escalate` `CRITICAL`** T5 → Win 2 & Mobile full đỏ + **Mute 30s**, **Win 3 (T7) im lặng** → `ACK_USER` Roll-Call → `ALL-CLEAR` → **Biên bản Hậu kiểm HTML/CSV** (SHA-256) | **3,0p** | **TV3, TV2, TV1** | **Demo sống** |
| — | **11:00 – 12:30** | **Demo Cảnh 4:** `floor7` `FORBIDDEN` T5 / hợp lệ Win 3 T7 · Khóa phiên `3,5 ms` · **`./run demo tamper-check`** (`seq=6` 1-byte flip → `BROKEN`, DB live `VALID`) · `./run rmi` · `./run archive` · `/cap/{id}.xml` | **1,5p** | **TV2, TV4** | **Demo sống** |
| 11 | **12:30 – 13:00** | **Slide 17:** Kết luận 3 trụ cột & Mời Hội đồng đặt câu hỏi *(Q&A bonus: `kill -9` HA Failover!)* | **30s** | **TV4** | **Kết luận** |

### Danh sách 7 Slide `[Phụ lục / Q&A]` (nhảy trực tiếp khi Hội đồng hỏi sâu)

| # | Slide | Nhãn | Phụ trách | Dùng khi giảng viên hỏi về |
|---|---|---|---|---|
| 2 | Bài toán thực tế: gửi tin thôi là chưa đủ | `[Phụ lục / Q&A 1/7]` | **TV1** | 4 lỗ hổng của hệ thông báo thường & vì sao phải làm từ tầng Socket/TLS |
| 8 | Retry idempotent, Crash Recovery & Active-Standby HA | `[Phụ lục / Q&A 2/7]` | **TV4** | Backoff `3s/6s/12s`, HA `:9448`, `haEpoch` đơn điệu + PG `pg_try_advisory_lock`, failover `1,99 s`/`2,39 s`/`3,63 s` |
| 9 | Bảo mật Tier-2: PKI `--reissue-server`, mTLS, Audit Tamper Sandbox & XML-DSig | `[Phụ lục / Q&A 3/7]` | **TV2** | Internal Root CA giữ nguyên khi đổi mạng, Argon2id `19 MiB`, `./run demo tamper-check` (`seq=6`), CAP XML-DSig, TLS RMI/Archive JEP 290 |
| 10 | Multicast + TLS SYNC Pull: Đánh đổi định lượng trung thực (Bài 8) | `[Phụ lục / Q&A 4/7]` | **TV4** | Fix dedup macOS 2 tuyến (`67/67`), so sánh sòng phẳng `TCP_SCOPED_FANOUT` vs `Scoped 10% E2E` (`−84,8%/−85,5%` vs `Full 100%`, `+59,5% B` vs `TCP_SCOPED`) |
| 11 | Hệ sinh thái 5 Đầu cuối: Flutter Native, Facility Report (26 bảng), Biên bản Hậu kiểm & Web 3D v2 | `[Phụ lục / Q&A 5/7]` | **TV1, TV2** | Vì sao Flutter `dart:io` (không Flutter Web, ADR-0004), `Facility Report` từ `audit_events` (ADR-0005), Biên bản HTML/CSV (`post-incident-report.png`), Web 3D (`web-3d-twin-v2.png`) |
| 12 | Thiết bị thật ESP32-S3 Zone Beacon & Cảm biến KY-026 / MQ-2 | `[Phụ lục / Q&A 6/7]` | **TV3** | Local Pre-Alarm + HITL Escalation (ADR-0006), `8/8` env `pio run` (RAM `18,0%`, Flash `21,0%`), `12/12` `H01–H12` + HA `3,63 s` (`2026-12-25`), sẵn sàng bench test cảm biến |
| 18 | Sổ tay Lệnh & Pre-Flight Demo Hệ sinh thái 5+ Thiết bị + HA `kill -9` | `[Phụ lục / Q&A 7/7]` | **TV1–TV4** | Lệnh chuẩn bị nhanh tại phòng bảo vệ (`./run app`, `--reissue-server`, `./run demo tamper-check`, `release-apps.yml`, HA `kill -9`) |

---

## 3. Nội dung chi tiết 18 Slide (khớp cấu trúc `SLIDES.pptx`)

### Slide 1 — Trang bìa *(Trọng tâm 1/10 · TV1 · 00:00–00:20)*
- **Tiêu đề:** AEGIS — Emergency Broadcast System · Hệ thống Thông báo Khẩn cấp & Điều hành An toàn Tòa nhà Văn phòng (**Tier-2 + Hệ sinh thái Thực tế 5 Đầu cuối**).
- **Huy hiệu kiểm chứng nổi bật (`verify-2026-12-28.log`):** **`730/730 PASS · 9/9 Bài CMP180 · 5 Đầu cuối · ESP32 + KY-026/MQ-2`**.
- **Nhóm AEGIS-EBS (SE 2023–2027):** Nguyễn Ngọc Tình (2380614851 · TV1) · Bùi Thanh Long Ẩn (2380600103 · TV2) · Nguyễn Hoàng Tùng (2380602485 · TV3) · Võ Thành Đông (2380600518 · TV4) · GVHD: ThS. Nguyễn Văn Cẩn · Năm học 2025–2026.
- **Lịch trình chuẩn 13,0 phút (12–15 phút):** 10 slide trọng tâm (**5,5p**) · Demo sống 4 cảnh trên 5+ thiết bị (**7,0p**) · Kết luận Slide 17 (**0,5p**) · 7 slide Phụ lục Q&A (`2, 8–12, 18`).
- **Nhãn bắt buộc:** `SIMULATION / TRAINING — không thay thế hệ thống báo cháy`.
- **Ghi chú người nói (TV1 · 20s):** Mở đầu 15 giây bằng tình huống thực tế (mất mạng Phòng 6A + tia lửa/khói Phòng kỹ thuật 5A), chốt nhãn SIMULATION và dẫn thẳng vào 4 trụ cột của giảng viên.

### Slide 2 `[Phụ lục / Q&A 1/7]` — Bài toán thực tế: gửi tin thôi là chưa đủ *(TV1)*
- **4 trụ cột bài toán thực tế:**
  1. **Đúng người, đúng khu vực (40 zone):** Phát theo tòa nhà, tầng hoặc từng phòng (`10 tầng × 4 zone`), đóng băng `target snapshot`, tách biệt sự cố hằng ngày (`Facility Report`) khỏi khẩn cấp (`SOS`/`CRITICAL`).
  2. **Biết đích danh ai chưa xác nhận (ACK 2 tầng + Roll-Call + Biên bản):** Tách `ACK_RECEIVED` (đã lưu bền) khỏi `ACK_USER` (người bấm nút), xuất Biên bản Hậu kiểm HTML/PDF & CSV kèm Con dấu SHA-256.
  3. **100% LAN Offline & Active-Standby HA (`1,99 s` / ESP32 `3,63 s`):** Không chết theo Internet/Cloud; nút Primary sập (`kill -9`) được Standby tiếp quản tự động (`0` mất tin).
  4. **Chống báo động giả & Chuỗi tin cậy:** Cảm biến kích hoạt **Local Pre-Alarm** tại chỗ + chờ Operator xác minh 1 chạm; PKI Internal Root CA (`--reissue-server`), RBAC tầng, Audit Hash-Chain & CAP 1.2 XML-DSig.

### Slide 3 — Trụ cột 1: Mô hình Dự án — Kiến trúc 4 Mặt phẳng & Hệ sinh thái 5 Đầu cuối *(Trọng tâm 2/10 · TV1 · 00:20–01:05)*
- **Mô hình Client–Server 4 mặt phẳng sẵn sàng cao (Active-Standby HA `:9448`) + Hybrid 26 bảng (`SQLite WAL` mặc định zero-Docker / `PostgreSQL 18.3` HikariCP) phục vụ 5 đầu cuối qua 1 lõi Java 24 (`9` cổng mạng CMP180):**
  1. **Mac Host Server (`AEGIS-EBS.app` 51,5 MB):** Khởi chạy Zero-CLI, **Pre-Flight 6 đèn xanh**, tự chạy `--reissue-server` cập nhật SAN khi đổi mạng Nhà ↔ Hotspot (giữ nguyên Root CA), QR IP Server, nút Demo Audit Tamper Sandbox.
  2. **Desktop Workstation & Command Console (`AEGIS-EBS-Windows-x64.zip` / macOS · Flutter Native `dart:io`, ADR-0004):** Nối thẳng EBSP/2.0 TLS `:9443` + UDP `:9999/:9998`, chạy nền System Tray / Launch at Login, 4 tầng cảnh báo (`Mute 30s`), Command Console 3 tab (giữ nguyên module JavaFX `aegis-client` 109 tests).
  3. **Mobile Client (`AEGIS-EBS-Android.apk` / iOS):** 100% LAN offline, đổi IP 1 chạm / quét QR + Test kết nối 4 bước, gửi `Facility Report` (hàng đợi SQLite offline) & `SOS`.
  4. **Web 3D Digital Twin (`aegis-dashboard :5173`):** 7 tab, Eco GPU, Night Sky Dome, hiển thị đồng thời `SOS` cảm biến (`KY-026`/`MQ-2`), `Facility Reports` và nút xuất Biên bản Hậu kiểm (đi qua Java `WebBridgeServer :9445`, 0 console error).
  5. **Thiết bị IoT thật ESP32-S3 (`Zone Beacon`):** Ghim `aegis-ca.crt`, LittleFS bền qua mất điện, tích hợp cảm biến lửa **KY-026** (`GPIO 14/2`) & khí/khói **MQ-2** (`GPIO 1`) theo mô hình **Local Pre-Alarm + HITL Escalation** (ADR-0006).

### Slide 4 — Trụ cột 2A: Chức năng chính — Đáp ứng 6/6 Yêu cầu Đề tài *(Trọng tâm 3/10 · TV2 · 01:05–01:40)*
- Bảng 6/6 yêu cầu cốt lõi ↔ Hiện thực AEGIS-EBS (`730/730 PASS`) ↔ Minh chứng đo thật:
  1. **Phát nhiều client trong mạng:** Sharded `FanoutEngine` (4 worker theo `deviceId`) qua TLS `:9443` tới 40 phòng (`480` thiết bị seed), target snapshot bất biến → **`500/500 ACK`** (`0` retry, publish `32,79 ms`, DB `p95=828,97 ms`).
  2. **Mức độ ưu tiên:** 4 mức `CRITICAL > EMERGENCY > WARNING > INFO`, `PriorityScheduler` chống bỏ đói (`MAX_BURST = 8`) → **E1: `CRITICAL` `176,5 ms`** vượt 10.000 `INFO` (`10,9 s`).
  3. **Xác nhận đã nhận:** ACK 2 tầng tách biệt (`ACK_RECEIVED` lưu bền SQLite/LittleFS ≠ `ACK_USER` con người bấm nút) + **Live Safety Roll-Call** chỉ đích danh thiết bị & phòng chưa xác nhận.
  4. **Gửi lại khi thất bại & HA:** Backoff `3s/6s/12s + jitter` (4 lần → `FAILED`), tombstone, `SYNC` (`0,27 s`), **Active-Standby HA `:9448`** (`1,99 s` chuẩn / `2,39 s` mTLS / `3,63 s` ESP32-S3 / `9,998 s` Mac→Win, `0` mất tin).
  5. **Ghi nhật ký truy vết:** `audit_events` append-only nối **SHA-256 Audit Hash-Chain** (`004`, kiểm chứng sống `./run demo tamper-check` bắt sửa 1 byte ở `seq=6`), **CAP 1.2 XML-DSig**, **Prometheus `/metrics`**, **TLS RMI `:9446`** & **TLS `AlertArchive :9449`**.
  6. **Phân quyền người phát:** 5 vai trò **Scoped RBAC** kiểm DB mỗi lệnh (tầng vs toàn tòa), Internal Root CA + mTLS, **Argon2id `19 MiB`**, Operator `8h` TTL + RAM Bearer, khóa phiên cắt socket TLS trong **`3,5 ms`**.

### Slide 5 — Trụ cột 2B: Chức năng Nâng cao & Tính Thực tế Doanh nghiệp Cao *(Trọng tâm 4/10 · TV2 · 01:40–02:35)*
- **4 trụ cột tính ứng dụng thực tế nổi bật (dùng hằng ngày lẫn khẩn cấp):**
  1. **Phần mềm chạy nền đa OS & 4 tầng hiển thị (`AEGIS-EBS.app`/`.exe`/`.apk`):** Tự chạy khi mở máy, ẩn System Tray; `INFO`/`WARNING` hiện gọn góc màn hình, `CRITICAL` **bung toàn màn hình đỏ đè mọi app + nút `Tắt tiếng còi tạm thời (30s)`** nhưng vẫn giữ khóa `ACK_USER`; **Pre-Flight 6 đèn xanh** & đổi mạng Nhà↔Hotspot (`--reissue-server`) giữ nguyên Root CA + Test kết nối 4 bước.
  2. **Vòng 2 chiều `Facility Report` hằng ngày (ADR-0005 · giữ đúng 26 bảng):** Báo mất mạng/điện/nước/hỏng máy; tách phòng gửi (lấy cứng từ phiên TLS) khỏi phòng/tài sản bị ảnh hưởng (báo hộ phòng mất mạng); hàng đợi SQLite offline; cập nhật `OPEN → IN_PROGRESS → RESOLVED` đẩy **`REPORT_UPDATE`** trực tiếp về máy nhân viên & Web 3D.
  3. **Cảm biến thật `KY-026` (lửa) & `MQ-2` (khí/khói) trên ESP32-S3 (ADR-0006):** Kích hoạt **Local Pre-Alarm** tức thì tại phòng (còi + LED đỏ + khung TFT tắt còi cục bộ bằng ACK) đồng thời gửi `SENSOR_FIRE`/`SENSOR_GAS` SOS gắn huy hiệu trực quan trên Command Console & 3D Twin để Operator bấm **1-chạm `Escalate` `CRITICAL`** → **`ALL-CLEAR`** xanh lá (không bao giờ tự broadcast gây báo giả).
  4. **Biên bản Hậu kiểm Sự cố & Roll-Call (HTML/PDF + UTF-8 BOM CSV):** Tổng hợp lịch sử alert, độ trễ `p50/p95/p99`, điểm danh từng phòng, SOS cảm biến/Facility Reports và **Con dấu toàn vẹn SHA-256 Audit Hash-Chain** phục vụ bàn giao Ban quản lý *(minh họa ảnh thật `docs/evidence/app-v2/post-incident-report.png`)*.

### Slide 6 — Nền tảng 70% LTM: Giao thức tự thiết kế EBSP/2.0 (40 loại thông điệp) *(Trọng tâm 5/10 · TV1 · 02:35–03:10)*
- **Khung truyền:** `4 byte độ dài (uint32 big-endian)` + thân JSON UTF-8 chặt **`1..65.536 B`** (từ chối quá cỡ **trước khi cấp phát**); đọc bằng `DataInputStream.readFully()` (Bài 2) chịu gói tách 1 byte / dính khung (**58/58 test `aegis-protocol` PASS** + interop byte-by-byte với **Dart `dart:io`** và **C++ ESP32-S3**); `ADMIN_QUERY(DEVICES)` và `REPORT_LIST` áp ngân sách khung **`<= 50 KiB`**.
- **Phong bì chuẩn & Bắt tay chống giả mạo (`SERVER_HELLO`):** `{version: 2, type: "SERVER_HELLO", messageId, correlationId, sentAt, payload: {serverId: "AEGIS-BLD-A", nonce: "<echo-discovery>", serverTime: "..."}}` — buộc khớp chặt `nonce` và `serverId` trên cả Java, Flutter và ESP32-S3.
- **40 loại thông điệp tương thích ngược `version == 2`:** Bắt tay/xác thực (7) · Lệnh điều hành (9) · Phân phối, SOS & **`Facility Report` mở rộng (`REPORT_LIST`, `REPORT_STATUS_UPDATE`, `REPORT_UPDATE`)** (13) · Quản trị Admin (6) · Quan sát (5).

### Slide 7 — Nền tảng 70% LTM: Luồng 6 Bước, Sharded Fanout & ACK 2 Tầng *(Trọng tâm 6/10 · TV1 · 03:10–03:40)*
- **Chuỗi 6 bước:** `1. TLS 1.3 / mTLS` (Internal Root CA `aegis-ca.crt` + SAN + `SERVER_HELLO` nonce) → `2. Kiểm quyền` (`ScopedRBAC` đọc DB + Operator `8h` TTL) → `3. Outbox + SHA-256 Hash` (`BEGIN IMMEDIATE` ghi alert, deliveries + Audit Chain trên 26 bảng) → `4. Sharded Fanout` (4 worker theo `deviceId` + `PriorityScheduler` `MAX_BURST = 8`) → `5. ACK_RECEIVED` (client lưu bền SQLite/LittleFS xong mới gửi) → `6. ACK_USER` (người bấm xác nhận, cập nhật Roll-Call & Biên bản Hậu kiểm).
- **4 con số đo thật nổi bật (`docs/evidence/`):**
  - **`500/500 ACK` (0 retry):** Sharded `FanoutEngine` 4 worker (`tier2-500client-bench.json`: publish `32,79 ms`, DB `p50=428,3 / p95=829,0 / p99=855,1 ms`, `1.003/1.003 VALID`).
  - **`176,5 ms` (E1):** `CRITICAL` cắt mặt 10.000 `INFO` (`10,9 s`).
  - **`1,99 s` / `3,63 s` (HA):** Active-Standby `kill -9` failover `1,99 s` chuẩn (`2,39 s` mTLS) và **`3,63 s`** `ONLINE` trên **ESP32-S3 thật** (`0` mất tin).
  - **`0,27 s` (E5):** `SYNC` 1.000 cảnh báo lịch sử + 100 đang hiệu lực.

### Slide 8 `[Phụ lục / Q&A 2/7]` — Retry idempotent, Crash Recovery & Active-Standby HA *(TV4)*
- **Retry 4 lần:** `0s → +3s → +6s → +12s (+ jitter)` → `FAILED`; giữ `deliveryId`, đổi `messageId`, `recordAttemptAndMarkSent` nguyên tử 1 tx, SQL rank guard chỉ tiến, tombstone chặn hồi sinh tin hủy.
- **Active-Standby HA (`:9448`) chống split-brain:** `HaReplicationServer` truyền `VACUUM INTO` snapshot + SHA-256 + heartbeat TLS; **`haEpoch` đơn điệu (`1→2→3`)** từ chối epoch cũ; `everAuthenticated` + cấm thăng cấp khi `SSLException` (`5/5` `HaActiveStandbyIntegrationTest` PASS).
- **Enterprise Hybrid PostgreSQL 18.3 (`7/7` native PG ITs PASS):** `--db-type postgres` (HikariCP, đúng 26 bảng `db/pg/001..004`), khóa lãnh đạo phân tán **`pg_try_advisory_lock(hashtext('aegis_ha_leader:' || ?))`**.
- **Đo sống `kill -9`:** `1,99 s` chuẩn / `2,39 s` mTLS / `3,63 s` ESP32-S3 thật (`14/14 VALID`) / `9,998 s` xuyên máy Mac→Win (`402/402 VALID`), `0` mất tin.

### Slide 9 `[Phụ lục / Q&A 3/7]` — Bảo mật Tier-2: PKI `--reissue-server`, mTLS, Audit Tamper Sandbox & XML-DSig *(TV2)*
- **Bảng phòng thủ chiều sâu (6 kịch bản kiểm chứng thật):**
  - `floor7` phát Tầng 5 → `ScopedRBAC` đọc DB mỗi lệnh → `FORBIDDEN + audit`.
  - Sai mật khẩu >10 lần (`:9443/:9448`) → `AuthRateLimiter` trước Argon2id (`19 MiB`) → `RATE_LIMITED`.
  - Admin khóa user/device → `SessionRegistry.closeUser/Device` → đóng socket TLS trong **`3,5 ms`**.
  - `./run demo tamper-check` sửa **1 byte** trên bản sao tạm (`seq=6`, `'SUSPECT'→'SUSPECt'`) → `AuditVerifyMain` bắt **`exit 1 BROKEN`** (`entry_hash mismatch at seq 6`), tệp `aegis.db` live **nguyên vẹn byte-by-byte & `VALID 10/10`**.
  - Sửa 1 ký tự `/cap/{id}.xml` → **W3C Enveloped CAP 1.2 XML-DSig (`RSA-SHA256`)** từ chối (`verifySignature = false`).
  - Đổi mạng Wi-Fi Nhà ↔ Hotspot trường → `gen-server-cert.sh --reissue-server` tái ký **chỉ leaf `aegis-server.p12/.crt`** cho IP SAN mới, **giữ nguyên Internal Root CA `aegis-ca.crt`** (SHA-256 `50d228bc...9634a` khớp 3/3 bản trong `AEGIS-EBS.app`).
- **TLS RMI (`:9446`) & TLS `AlertArchive` (`:9449`) & WSS (`:9444`):** JEP 290 `ObjectInputFilter` cả 3 phía trên RMI + mTLS/`--rmi-token`; `AlertArchive` ép loopback + mTLS; `wss://` kiểm `Origin` chặt.

### Slide 10 `[Phụ lục / Q&A 4/7]` — Multicast + TLS SYNC Pull: Đánh đổi Định lượng Trung thực (Bài 8) *(TV4)*
- **Khắc phục triệt để macOS dual-route loopback (`FanoutBenchmark.java`):** Khử trùng lặp theo `(subscriber, seq)` ngăn kernel macOS nhân đôi gói khi host có 2 tuyến mạng → **`aegis-network-lab` 67 / 67 PASS** (`FanoutBenchmarkTest` 8/8).
- **Đo thật E2E Bài 8 (`fanout-tier2-scoped10.json` vs `full100.json`, 16 sub × 100 tin × 512 B trên `239.10.10.10`, TTL=1):**
  - `TCP_SCOPED_FANOUT` (2/16 đích): **`200` frames / `102.762 B`**.
  - `Scoped 10% E2E` (`MULTICAST_HINT_PLUS_TLS_SYNC`, 0 TLS fetch ngoài phạm vi, 1.400 hint bị lọc): **`500` frames / `163.901 B`** → **−84,8% frame / −85,5% byte** so với `Full 100%` pull (`3.300` / `1.134.238 B`, triệt tiêu bão `SYNC`), nhưng **+150,0% frame / +59,5% byte** so với `TCP_SCOPED_FANOUT` — chứng minh sòng phẳng multicast là kênh đánh thức phụ trợ, không thay thế TCP unicast theo phạm vi.
  - `TCP_FANOUT` (16/16): `1.600` frames / `822.144 B` vs `Full 100% E2E`: `3.300` / `1.134.238 B` (`+106,3%` / `+38,0%`).

### Slide 11 `[Phụ lục / Q&A 5/7]` — Hệ sinh thái 5 Đầu cuối: Flutter Native, Facility Report (26 bảng), Biên bản Hậu kiểm & Web 3D v2 *(TV1 & TV2)*
- **Hình ảnh thực tế mới (`docs/evidence/app-v2/` — chụp 28/12/2026, 0 console/page error):**
  - ![Web 3D Digital Twin v2 LIVE](../evidence/app-v2/web-3d-twin-v2.png) — *Live WebSocket `TRỰC TIẾP`, 21 thiết bị TLS, Floor 5 `CRITICAL`, thẻ `🔥 Cảm biến lửa KY-026` SOS & `[OPEN] NET_OUTAGE` Facility Report.*
  - ![Biên bản Hậu kiểm Sự cố HTML/PDF](../evidence/app-v2/post-incident-report.png) — *Biên bản Roll-Call + `SENSOR_FIRE` + `NET_OUTAGE` + Con dấu SHA-256 `VALID 35/35`.*
- **Điểm nhấn kiến trúc (ADR-0004 & ADR-0005):**
  1. **Flutter Native `dart:io` (không Flutter Web):** Mở trực tiếp `SecureSocket` (TLS 1.3 ghim `aegis-ca.crt`) + `RawDatagramSocket` (`:9999/:9998`), đạt **19/19 tests** (`18` unit/widget + `1` LIVE Dart↔Java TLS 1.3 interop), `AEGIS-EBS.app` **51,5 MB** + CI `.github/workflows/release-apps.yml` build Windows `.zip` & Android `.apk`.
  2. **`Facility Report` giữ nguyên 26 bảng:** 3 lệnh additive (`REPORT_LIST`, `REPORT_STATUS_UPDATE`, `REPORT_UPDATE`), tái chiếu từ `audit_events` → tự động có SHA-256 Hash-Chain, HA replication & Scoped RBAC (`FacilityReportProtocolTest` 4/4).
  3. **Biên bản Hậu kiểm 2 đường xuất:** `WebBridgeServer` (`GET /api/reports/post-incident`, `PostIncidentReportTest` 4/4) & Flutter thuần Dart `PostIncidentExporter` (xuất được từ bất kỳ máy Windows/Mac nào trong LAN).

### Slide 12 `[Phụ lục / Q&A 6/7]` — Thiết bị thật ESP32-S3 Zone Beacon & Cảm biến KY-026 / MQ-2 *(TV3)*
- **Biên dịch & Tài nguyên (`verify-2026-12-28.log`):** `pio run` **`8 / 8` env PASS** (`zone-beacon` RAM **`18,0%`** `58.988 / 327.680 B`, Flash **`21,0%`** `1.374.663 / 6.553.600 B` + `hw-test` `7/7`: `buoc4-led` .. `buoc8-ky026`, `buoc9-mq2`, `tong-hop`).
- **Tích hợp cảm biến thật KY-026 & MQ-2 — Local Pre-Alarm + HITL Escalation (ADR-0006):**
  - **KY-026 (lửa):** `GPIO 14` (`DO`, `INPUT_PULLUP` an toàn rút dây, `LOW >= 800 ms`) + `GPIO 2` (`AO`).
  - **MQ-2 (khí/khói):** `GPIO 1` (`AO`), tự hiệu chuẩn không khí sạch 15 giây đầu (`baselineMv >= 80 mV`, kích hoạt `>= baselineMv + 350 mV` liên tục `>= 1500 ms`, an toàn rút dây), cooldown độc lập 60 giây.
  - **Phản ứng 2 lớp:** Bật **Local Pre-Alarm** tức thì tại phòng (còi + LED đỏ + TFT `"CANH BAO CAM BIEN"`, chạm/nhấn ACK tắt còi cục bộ) + gửi `DEVICE_SOS` (`kind="SENSOR_FIRE"|"SENSOR_GAS"`) chờ Operator bấm 1-chạm `Escalate` — **không bao giờ tự broadcast sang thiết bị khác**.
- **Bằng chứng phần cứng thật trung thực:** Mốc lõi **`12/12` `H01–H12` + HA `kill -9` `3,63 s`** (`282 ms` TLS cert Standby, `H10` LittleFS nạp 15 tin trong `3,26 s` offline, `14/14 VALID` audit) ghi nhận tại [`2026-12-25-tier2-zone-beacon.md`](../evidence/hardware/2026-12-25-tier2-zone-beacon.md); mạch tích hợp KY-026/MQ-2 đã biên dịch sạch `8/8` và sẵn sàng kiểm tra bàn thử vật lý trước giờ bảo vệ.

### Slide 13 — Trụ cột 3: Ưu điểm nổi bật của AEGIS-EBS *(Trọng tâm 7/10 · TV4 · 03:40–04:15)*
- Bảng so sánh trung thực 3 cột (*App Socket/UDP cơ bản* · *Cloud Push / MQTT Broker* · **AEGIS-EBS**) trên 5 tiêu chí:
  1. **Nền tảng LTM (70%):** Tự cài EBSP/2.0 (**40** loại), đủ 9/9 bài CMP180 + HA TLS `:9448` + TLS RMI `:9446` / Archive `:9449` + Flutter `dart:io` nối thẳng TLS/UDP.
  2. **Mất Internet & Sập nút:** **100% LAN offline** trên 5 đầu cuối + Active-Standby HA (`1,99 s` / ESP32 `3,63 s` / Mac→Win `9,998 s`) + Hybrid PG 18.3 + hàng đợi offline `Facility Report`.
  3. **Xác nhận & Quy mô:** ACK 2 tầng (`ACK_RECEIVED` ≠ `ACK_USER`) + Roll-Call + **Biên bản Hậu kiểm HTML/CSV** + Sharded Fanout **`500/500 ACK`** (`0` retry).
  4. **Bảo mật & Chống sửa đổi:** Internal Root CA (`--reissue-server` đổi mạng không mất CA) + mTLS + Argon2id `19 MiB` + **SHA-256 Audit Chain + Tamper Sandbox** + CAP 1.2 XML-DSig + `closeUser 3,5 ms`.
  5. **Hoàn thiện thực tế (30%):** Phần mềm cài đặt chạy nền `.app`/`.exe`/`.apk` (`Mute 30s`, Pre-Flight 6 đèn xanh) + Web 3D Eco GPU (`0` error) + ESP32-S3 gắn cảm biến KY-026/MQ-2 + 9 SOP & `Facility Report`.

### Slide 14 — Trụ cột 4A: Đánh giá Hoàn thiện 70% Nền tảng LTM (Bài 1 đến Bài 9) *(Trọng tâm 8/10 · TV4 · 04:15–04:45)*
- Phủ trọn **9 / 9 bài giáo trình CMP180** (`COURSE-MAP.md` · `618/618` Java tests PASS):
  - **Bài 1–2:** **9 cổng** phân tầng; `FrameCodecImpl` 4B BE + `readFully()` (**58** test protocol, **40** loại thông điệp, `ADMIN_QUERY`/`REPORT_LIST <= 50 KiB`, interop Java↔Dart↔C++).
  - **Bài 3:** Virtual threads + Sharded `FanoutEngine` 4 worker, `BoundedWriterQueue(256)` (**`500/500 ACK`**, `0` retry).
  - **Bài 4:** `detectLanAddress()` lọc NIC ảo đa HĐH + tự nhận IP Hotspot cập nhật SAN (`--reissue-server`).
  - **Bài 5:** `TlsGateway :9443` (TLS 1.3 Internal CA/mTLS, LIVE Dart↔Java interop PASS) + `HaReplicationServer :9448` (`haEpoch` + PG `pg_try_advisory_lock`, `5/5` HA + `7/7` PG).
  - **Bài 6:** TLS `AlertArchive :9449` (`Semaphore(16)` + JEP 290 `ObjectInputFilter` + loopback mTLS; `10/10` tests, `./run archive`).
  - **Bài 7:** UDP Discovery `:9999` + `discoverTrusted()` + `SERVER_HELLO` nonce/serverId (Java, Flutter `RawDatagramSocket` & ESP32).
  - **Bài 8:** Scoped Ed25519 Multicast `239.10.10.10:9998` (**`67/67`** `aegis-network-lab` sau fix dedup macOS 2 tuyến; E2E `−84,8%/−85,5%` vs `Full 100%`, `+59,5% B` vs `TCP_SCOPED`).
  - **Bài 9:** TLS RMI `EbsStatsServer` (`rmi+tls://127.0.0.1:9446/EbsStats`) + JEP 290 server/registry/client + mTLS/`--rmi-token` (`./run rmi`).

### Slide 15 — Trụ cột 4B: Đánh giá Hoàn thiện 30% Giao diện, Chức năng & Thực tế *(Trọng tâm 9/10 · TV4 · 04:45–05:10)*
- **4 thẻ KPI lớn (`verify-2026-12-28.log`):**
  - **`730 / 730`** — *Test tự động PASS (`618` Java · `68` Web · `25` Py · `19` Flutter incl. Live Dart↔Java TLS 1.3; `0` lỗi)*
  - **`5 Đầu cuối`** — *`AEGIS-EBS.app` `51,5 MB` · CI `.exe`/`.apk` · Web 3D `0` error · JavaFX · ESP32-S3 (`8/8` PIO envs)*
  - **`500 / 500`** — *100% `ACK_RECEIVED` · `0` retry · HA failover `1,99 s` (`3,63 s` ESP32-S3 thật · `12/12` H01–H12)*
  - **`1-Byte Catch`** — *`./run demo tamper-check` bắt sửa 1 byte `seq=6` + Biên bản Hậu kiểm HTML/CSV Con dấu SHA-256*
- **Điểm cộng thực tế:** Pre-Flight 6 đèn xanh, đổi mạng Nhà↔Hotspot giữ nguyên Root CA (`--reissue-server`), `Facility Report` 2 chiều giữ đúng 26 bảng, cảm biến `KY-026`/`MQ-2` Local Pre-Alarm + HITL, 2 ảnh bằng chứng sống mới (`post-incident-report.png`, `web-3d-twin-v2.png`).

### Slide 16 — Trụ cột 4C: 4 Hạn chế Trung thực & Hướng Phát triển *(Trọng tâm 10/10 · TV4 · 05:10–05:30)*
1. **RPO ngắn ở Edge SQLite HA & giới hạn nền iOS:** SQLite `VACUUM INTO` có cửa sổ RPO nhỏ (chế độ Hybrid PostgreSQL 18.3 đã xóa); trên LAN offline không Cloud Push, Android chạy nền bằng Foreground Service còn iOS tạm treo socket nền và tự `SYNC_REQUEST` ngay khi mở lại app. *→ Hướng mở rộng:* Cụm Active-Active / floor relay.
2. **Internal Root CA chưa có OCSP/CRL & Neo `headHash` ngoài DB:** Phù hợp môi trường LAN đồ án; thực tế sản xuất cần KMS/HSM, OCSP/CRL, neo `headHash` ra kho WORM ngoài DB và quota frame/giây.
3. **Multicast LAN `TTL=1` & Đánh đổi lưu lượng pull:** Phụ thuộc IGMP router; scoped hint + TLS pull tốn `+59,5%` byte so với `TCP_SCOPED_FANOUT` → khẳng định multicast là kênh đánh thức bổ trợ. *→ Hướng mở rộng:* Đo CPU/RSS/WAL & LAN đa switch thật.
4. **Nguyên mẫu 1 board ESP32-S3 + KY-026/MQ-2 & Phạm vi học thuật:** Board lõi đã đạt `12/12` `H01–H12` + HA `3,63 s`; firmware tích hợp cảm biến `KY-026`/`MQ-2` đã biên dịch sạch (`8/8` env PASS, đo độ lệch mV tương đối chưa hiệu chuẩn ppm công nghiệp) và sẵn sàng thử bàn vật lý trước giờ bảo vệ; hệ thống là nguyên mẫu `SIMULATION / TRAINING`, chưa có OTA ký số hàng loạt.

### Slide 17 — Kết luận & Mời Hội đồng đặt câu hỏi *(Kết luận · TV4 · 12:30–13:00)*
- **70% Nền tảng LTM:** Tự cài đặt trọn vẹn EBSP/2.0 (`40` loại) phủ **9/9 bài CMP180** trên 9 cổng mạng, TLS RMI/Archive JEP 290, Active-Standby HA `:9448` (`haEpoch` + PG lock), Flutter `dart:io` nói thẳng TLS/UDP và đo E2E Scoped Multicast trung thực (`67/67`).
- **30% Hoàn thiện Thực tế:** **`730 / 730` test PASS** (`618` Java · `68` Web · `25` Py · `19` Flutter) + **`8/8` firmware envs** + **`12/12` HW ESP32-S3**, gói chạy nền `.app`/`.exe`/`.apk`, đổi mạng giữ nguyên Root CA (`--reissue-server`), `Facility Report` 26 bảng, cảm biến `KY-026`/`MQ-2` Local Pre-Alarm + HITL, Biên bản Hậu kiểm HTML/CSV & Audit Tamper Sandbox.
- **Sẵn sàng phản biện & Đòn chốt Q&A:** Sẵn sàng biểu diễn trực tiếp **`kill -9` Active-Standby HA Failover** (`haEpoch 1→2`, `0` mất tin) khi Hội đồng yêu cầu!
- Nút cam: **`Em xin mời thầy/cô đặt câu hỏi`**.

### Slide 18 `[Phụ lục / Q&A 7/7 — Dự phòng Demo]` — Sổ tay Lệnh Demo Hệ sinh thái 5+ Thiết bị & HA *(TV1–TV4)*
- **Chuẩn bị MacBook (TV1):** `./run demo reset DEV-A-F05-A-02 DEV-A-F05-B-01 DEV-A-F05-C-01 DEV-A-F07-A-01` → `./run app` (bấm **Pre-Flight 6 đèn xanh**, tự `--reissue-server` cập nhật SAN giữ Root CA `aegis-ca.crt`).
- **Windows 1–3 & Android (TV2, TV3, TV4):** Tải từ `.github/workflows/release-apps.yml` (`AEGIS-EBS-Windows-x64.zip` & `AEGIS-EBS-Android.apk`, hoặc `scripts/build-windows-app.ps1`) → `IP Server` → Quét QR / Hồ sơ Hotspot → **Test kết nối 4 bước** (4/4 xanh).
- **ESP32-S3 + KY-026/MQ-2 (TV3):** Cắm cổng `COM`, đợi 15s hiệu chuẩn nền MQ-2 → màn TFT `TRUC TUYEN`.
- **4 Cảnh Demo (7,0 phút — [`DEMO-DEFENSE-ECOSYSTEM.md`](../guides/DEMO-DEFENSE-ECOSYSTEM.md)):**
  - *Cảnh 1 (`1,0p`):* Pre-Flight 6 đèn xanh + Web 3D `ONLINE`.
  - *Cảnh 2 (`1,5p`):* `Facility Report` 2 chiều (`F06-A` mất mạng → `IN_PROGRESS → RESOLVED` → `REPORT_UPDATE`).
  - *Cảnh 3 (`3,0p`):* KY-026/MQ-2 Local Pre-Alarm + `SENSOR_FIRE` SOS → 1-chạm `Escalate CRITICAL` T5 → Win 2 & Mobile full đỏ + `Mute 30s`, Win 3 T7 im → `ACK_USER` → `ALL-CLEAR` → **Biên bản HTML/CSV**.
  - *Cảnh 4 (`1,5p`):* `floor7` RBAC (`FORBIDDEN` T5 / hợp lệ Win 3 T7) · Khóa phiên `3,5 ms` · **`./run demo tamper-check`** · `./run rmi` · `./run archive` · `/cap/{id}.xml`.
- **Đòn chốt Q&A HA `kill -9`:** `./run ha-primary --ha-failover-ms 2500` & `.\run.cmd ha-standby <IP-Mac>:9448 --lan-status --ha-failover-ms 2500` → `pkill -9 -f ServerMain` → Win 3 thăng cấp `haEpoch 1→2`, app Flutter & ESP32 tự nối lại `0` mất tin!

---

## 4. Tài liệu đối chiếu nhanh

1. [`docs/guides/DEMO-DEFENSE-ECOSYSTEM.md`](../guides/DEMO-DEFENSE-ECOSYSTEM.md) — Kịch bản thực chiến 5+ thiết bị (4 cảnh 7 phút + Q&A HA `kill -9`).
2. [`docs/report/PRESENTATION-BRIEF.md`](PRESENTATION-BRIEF.md) · [`docs/report/COURSE-MAP.md`](COURSE-MAP.md) · [`docs/report/DEFENSE-QA.md`](DEFENSE-QA.md) · [`docs/report/BAO-CAO.md`](BAO-CAO.md).
3. [`docs/evidence/verify/verify-2026-12-28.log`](../evidence/verify/verify-2026-12-28.log) · [`docs/evidence/app-v2/post-incident-report.png`](../evidence/app-v2/post-incident-report.png) · [`docs/evidence/app-v2/web-3d-twin-v2.png`](../evidence/app-v2/web-3d-twin-v2.png).
4. [`GLOSSARY.md`](../../GLOSSARY.md) · [`docs/adr/0004`](../adr/0004-flutter-native-client-over-ebsp-tls.md) · [`0005`](../adr/0005-facility-report-over-ebsp-and-audit-chain.md) · [`0006`](../adr/0006-sensor-local-prealarm-and-hitl-escalation.md).
