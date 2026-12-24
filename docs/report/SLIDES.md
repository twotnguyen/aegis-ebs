# AEGIS-EBS — Dàn ý slide bảo vệ đồ án (12 phút · 10 slide trọng tâm + 6 phụ lục Q&A)

**Học phần:** CMP180 — Lập trình mạng máy tính (HUTECH) · **Đồ án:** AEGIS Emergency Broadcast System (Command Center v2)  
**Giảng viên hướng dẫn:** ThS. Nguyễn Văn Cẩn · **Nhóm:** AEGIS-EBS (4 thành viên: TV1–TV4)  
**Cấu trúc chấm điểm:** Nền tảng Lập trình mạng **70%** (Bài 1–9) · Mức độ hoàn thiện, chuyên nghiệp (giao diện, chức năng & tính ứng dụng thực tế) **30%**  
**Kịch bản chuẩn 12,0 phút (duy nhất, khớp 1:1 với `SLIDES.pptx`, `PRESENTATION-BRIEF.md` và `DEMO-DEFENSE-2MACHINES.md`):**
- **5,5 phút Trình chiếu (00:00–05:30):** **10 slide trọng tâm** (`1, 3, 4, 5, 6, 7, 13, 14, 15, 16`).
- **6,0 phút Demo sống 2 máy + ESP32-S3 (05:30–11:30):** Cảnh 1+2 gộp (**3,5p**) · Cảnh 3 (**1,5p**) · Cảnh 4 (**1,0p**).
- **0,5 phút Kết luận (11:30–12:00):** **Slide 17** → Mời Hội đồng đặt câu hỏi.
- **Phụ lục / Q&A (không chiếu trong 12 phút chính, nhảy trực tiếp khi vấn đáp):** Slide **`2, 8, 9, 10, 11, 12`** gắn nhãn `[Phụ lục / Q&A]` và **Slide 18** `[Dự phòng Demo]`.

**Căn cứ:** [`PRESENTATION-BRIEF.md`](PRESENTATION-BRIEF.md), [`COURSE-MAP.md`](COURSE-MAP.md), [`DEMO-DEFENSE-2MACHINES.md`](../guides/DEMO-DEFENSE-2MACHINES.md), [`PROTOCOL.md`](../design/PROTOCOL.md), [`SECURITY.md`](../design/SECURITY.md), [`GLOSSARY.md`](../../GLOSSARY.md).

> ⚠️ **SIMULATION / TRAINING ONLY.** Mọi slide và demo đều gắn nhãn mô phỏng; không thay thế hệ thống báo cháy/sơ tán đã chứng nhận. Toàn bộ số liệu trình bày đều đo thật kèm **runId, commit SHA, cấu hình máy, thời điểm** (`docs/evidence/`).

---

## 1. Phân vai 4 thành viên & Bố cục bám sát 4 câu hỏi trọng tâm

| Thành viên | Slide chính đảm nhận | Slide `[Phụ lục / Q&A]` | Vai trò trong 6,0 phút Demo sống |
|---|---|---|---|
| **TV1** — Điều phối & Kiến trúc | **1, 3, 6, 7** (2m10s) | 2, 11 | Điều khiển màn hình chiếu **3D Digital Twin** (MacBook), click phòng 3D chọn đích, giới thiệu kiến trúc |
| **TV2** — Chức năng & Điều hành | **4, 5** (1m25s) | 9 | Thao tác `OperatorApp` trên **Laptop Windows** (SOP `WARNING`, `Escalate`, `UPDATE`, `ALL-CLEAR`, Admin Enroll/Toggle) |
| **TV3** — Nhân viên & Phần cứng ESP32 | *(hỗ trợ chuyển cảnh)* | 12 | Giơ board **ESP32-S3** thật cho Hội đồng xem đèn/còi/màn hình xanh `ALL_CLEAR`; bấm ACK/SOS thật & thao tác `ClientApp` (`Văn phòng Kinh doanh`) |
| **TV4** — Ưu điểm, Đánh giá & Kiểm chứng | **13, 14, 15, 16, 17** (2m25s) | 8, 10 | Dẫn Cảnh 3 (Retry/SYNC, Java Fleet 20, Fast channel) & Cảnh 4 (`./run rmi`, `/cap/active`, `/metrics`), trả lời số đo **579 test** & E1–E5 |

**Đối chiếu 4 câu hỏi bắt buộc của giảng viên:**
1. **Mô hình của dự án là gì?** → **Slide 3** (*TV1 — Mô hình Client–Server 4 mặt phẳng, 100% Java end-to-end trên một kênh TLS EBSP/2.0 `:9443` duy nhất*).
2. **Chức năng chính & nâng cao có tính thực tế, ứng dụng cao?** → **Slide 4** (*TV2 — 6 yêu cầu cốt lõi*), **Slide 5** (*TV2 — 4 mức ưu tiên hằng ngày → khẩn cấp, 9 mẫu SOP khớp `ServerStore.java`, 40 nhãn phòng thật, vòng 2 chiều SOS → Escalate → Roll-Call → Update → All-Clear, SOS bền vững qua server restart*), cùng Phụ lục **Slide 11–12** (*4 giao diện + ESP32-S3 thật*).
3. **Ưu điểm nổi bật của dự án là gì?** → **Slide 13** (*TV4 — Bảng so sánh trực diện 3 cột: App Socket/UDP cơ bản · Cloud Push / MQTT Broker · AEGIS-EBS*).
4. **Đánh giá mức độ hoàn thiện (70% Nền tảng LTM · 30% Hoàn thiện, Giao diện, Thực tế)?** → **Slide 14** (*TV4 — 70% Bài 1–9*), **Slide 15** (*TV4 — 30% Hoàn thiện: **579 test** xanh, E1 `CRITICAL` 176,5 ms vs `INFO` 10,9 s, E2 150 client p95 0,50 s, E5 SYNC 0,27 s, ESP32 TLS 325 ms*), **Slide 16** (*TV4 — Hạn chế trung thực & Hướng phát triển*).

---

## 2. Bảng lịch trình 12,0 phút duy nhất (5,5p Slide + 6,0p Demo + 0,5p Kết luận)

| Thứ tự | Mốc thời gian | Nội dung / Slide | Thời lượng | Người nói | Vai trò / Nhãn |
|---|---|---|---:|---|---|
| 1 | 00:00 – 00:20 | **Slide 1:** Trang bìa + Câu chuyện mở đầu 15s (cúp điện & mùi khói tầng 5) | 20s | **TV1** | Trọng tâm (1/10) |
| 2 | 00:20 – 01:00 | **Slide 3:** Mô hình dự án: Client–Server 4 mặt phẳng (100% Java) | 40s | **TV1** | **Câu hỏi 1** (2/10) |
| 3 | 01:00 – 01:35 | **Slide 4:** Chức năng chính: đáp ứng 6/6 yêu cầu đề tài | 35s | **TV2** | **Câu hỏi 2A** (3/10) |
| 4 | 01:35 – 02:25 | **Slide 5:** Chức năng nâng cao & Tính ứng dụng thực tế (4 mức + SOS → All-Clear) | 50s | **TV2** | **Câu hỏi 2B** (4/10) |
| 5 | 02:25 – 03:00 | **Slide 6:** Giao thức tự thiết kế EBSP/2.0 (37 loại thông điệp) | 35s | **TV1** | **70% LTM** (5/10) |
| 6 | 03:00 – 03:35 | **Slide 7:** Một cảnh báo đi qua hệ thống & ACK 2 tầng (E1 `176,5 ms`) | 35s | **TV1** | **70% LTM** (6/10) |
| 7 | 03:35 – 04:10 | **Slide 13:** Ưu điểm nổi bật của AEGIS-EBS (so sánh 3 cột) | 35s | **TV4** | **Câu hỏi 3** (7/10) |
| 8 | 04:10 – 04:40 | **Slide 14:** Đánh giá Nền tảng LTM — 70% (Bài 1 đến Bài 9) | 30s | **TV4** | **Câu hỏi 4A** (8/10) |
| 9 | 04:40 – 05:10 | **Slide 15:** Đánh giá Mức độ hoàn thiện — 30% (**579 test** · E1–E5 · ESP32) | 30s | **TV4** | **Câu hỏi 4B** (9/10) |
| 10 | 05:10 – 05:30 | **Slide 16:** Hạn chế trung thực & Hướng phát triển | 20s | **TV4** | **Câu hỏi 4C** (10/10) |
| — | **05:30 – 09:00** | **Demo Cảnh 1+2 (gộp):** `WARNING` Roll-Call `2/2` → `SOS` ESP32 → `Escalate` `CRITICAL` → 3D nhấp nháy + click phòng → `UPDATE` rev 2 → `ALL-CLEAR` | **3,5p** | **TV1, TV2, TV3** | **Demo sống** |
| — | **09:00 – 10:30** | **Demo Cảnh 3:** Tắt `ClientApp` / Java Fleet 20 + Retry `3s/6s/12s` → `FAILED` → Mở lại `SYNC` + dẫn chứng E1/E2/E5 & Multicast `en0` | **1,5p** | **TV4, TV3** | **Demo sống** |
| — | **10:30 – 11:30** | **Demo Cảnh 4:** `floor7` `FORBIDDEN` · Admin Enroll 1-lần + khóa user cắt socket ngay (`3,5 ms`) · `./run rmi` · `/cap/active` & `/metrics` | **1,0p** | **TV2, TV4** | **Demo sống** |
| 11 | **11:30 – 12:00** | **Slide 17:** Kết luận 3 trụ cột & Mời Hội đồng đặt câu hỏi | 30s | **TV4** | **Kết luận** |

### Danh sách slide `[Phụ lục / Q&A]` & `[Dự phòng Demo]` (nhảy trực tiếp khi Hội đồng hỏi sâu)

| # | Slide | Nhãn | Người phụ trách | Dùng khi giảng viên hỏi về |
|---|---|---|---|---|
| 2 | Bài toán thực tế: gửi tin thôi là chưa đủ | `[Phụ lục / Q&A]` | **TV1** | Phân tích sâu 4 lỗ hổng broadcast truyền thống |
| 8 | Gửi lại idempotent & Khôi phục sự cố (E3/E5) | `[Phụ lục / Q&A]` | **TV4** | Chi tiết backoff `3s/6s/12s`, `kill -9` crash recovery, `SYNC` 0,27 s |
| 9 | Phân quyền RBAC, Quản trị thiết bị & Bảo mật | `[Phụ lục / Q&A]` | **TV2** | Ma trận RBAC, `closeUser()` 3,5 ms, JEP 290 RMI filter, Argon2id |
| 10 | UDP Discovery & Multicast (Bài 7–8) | `[Phụ lục / Q&A]` | **TV4** | Số đo thật `en0` (−87,5% gói / −97,8% byte) & scoped Ed25519 `AlertHint` |
| 11 | Hệ sinh thái 4 giao diện theo vai trò | `[Phụ lục / Q&A]` | **TV1** | Chi tiết 3D Twin (nhấp nháy theo activeAlert, tooltip 40 phòng, click phòng chọn đích) |
| 12 | Thiết bị thật: Zone Beacon trên ESP32-S3 | `[Phụ lục / Q&A]` | **TV3** | Phần cứng ESP32 (RAM 17,9%, Flash 20,7%, TLS 325 ms, đồng bộ UTC offline `SERVER_HELLO.serverTime`, `H01–H09, H11–H12`) |
| 18 | Kịch bản & Lệnh Demo 2 Máy + ESP32-S3 | `[Dự phòng Demo]` | **TV1–TV4** | Sổ tay lệnh mở nhanh trên màn hình phụ khi chuyển sang demo |

---

## 3. Nội dung chi tiết từng slide (đồng bộ 1:1 với `SLIDES.pptx`)

### Slide 1 — Trang bìa *(Trọng tâm · TV1 · 00:00–00:20)*
- **Tiêu đề:** AEGIS — Emergency Broadcast System · Hệ thống thông báo khẩn cấp & điều hành an toàn cho tòa nhà văn phòng.
- **Nhóm AEGIS-EBS (SE 2023–2027):** Nguyễn Ngọc Tình (2380614851 · TV1) · Bùi Thanh Long Ẩn (2380600103 · TV2) · Nguyễn Hoàng Tùng (2380602485 · TV3) · Võ Thành Đông (2380600518 · TV4) · GVHD: ThS. Nguyễn Văn Cẩn · Năm học 2025–2026.
- **Nhãn bắt buộc:** `SIMULATION / TRAINING — không thay thế hệ thống báo cháy`.
- **Ghi chú người nói (TV1 · 20s):** Mở bằng câu chuyện 15 giây: *"10h sáng thứ Hai, tầng 5 tòa nhà cúp điện cục bộ rồi có mùi khói ở Phòng Kỹ thuật 5A — nếu chỉ nhắn nhóm chat thì ai đã đọc, ai còn kẹt trong phòng?"* Chốt ngay hệ thống là SIMULATION/TRAINING và đi thẳng vào 4 câu hỏi giảng viên (5,5p slide + 6p demo + 0,5p kết).

### Slide 2 `[Phụ lục / Q&A]` — Bài toán thực tế: gửi tin thôi là chưa đủ *(TV1)*
- **4 trụ cột vấn đề thực tế:** (1) Đúng người, đúng phòng trong 40 zone thực tế (10 tầng × 4 zone, target snapshot bất biến); (2) Biết chính xác ai chưa xác nhận (tách máy đã lưu `ACK_RECEIVED` khỏi người đã đọc `ACK_USER`); (3) Không mất tin khi rớt mạng/sập server (retry idempotent, tombstone, `SYNC`); (4) Phân quyền chặt theo tầng & báo sự cố hai chiều.

### Slide 3 — Mô hình dự án: Client–Server 4 mặt phẳng *(Trọng tâm · Câu hỏi 1 · TV1 · 00:20–01:00)*
- **Kiến trúc Modular Monolith 4 mặt phẳng — 100% Java end-to-end:**
  - **Command Plane (trái):** Desktop JavaFX `OperatorApp` (Laptop 2 qua TLS `:9443`, `--host auto`) + Web 3D Digital Twin & Command Center (`:5173`, click phòng 3D chọn đích) đi qua **cầu nối Java `WebBridgeServer` (`127.0.0.1:9445`, tích hợp sẵn, heartbeat giữ phiên Admin, khóa `/api/fleet/*`)**.
  - **Core Server (giữa):** `AegisServer` Java 24 (Virtual Threads · TLS `:9443` · Auth/RBAC · `PriorityScheduler` · `FanoutEngine` · `AdminService`) + **SQLite WAL 26 bảng** (Transactional Outbox + Audit).
  - **Delivery Plane (phải):** Desktop JavaFX `ClientApp` (máy trạm nhân viên + SOS) · `JavaFleetManager` / Simulator (20–150+ agent) · **ESP32-S3 Zone Beacon** (phần cứng thật, chạy 100% LAN offline).
  - **Discovery & Observability (dưới):** UDP Discovery `:9999`, Multicast `239.10.10.10:9998` (scoped Ed25519 hint), WS Status `:9444`, Java RMI `:9446` (loopback + JEP 290 server/client filter), HTTP CAP 1.2 & Prometheus `:9447`.
- **Ghi chú người nói (TV1 · 40s):** Nói 3 câu ngắn gọn: (1) Mô hình Client–Server 4 mặt phẳng, 100% Java không dùng broker/cloud; (2) Chỉ cổng TLS `:9443` là nguồn chân lý duy nhất, UDP/Multicast chỉ đánh thức; (3) Durable-first ở cả hai đầu, mọi lệnh Operator & Admin hợp nhất một chỗ (ADR 0001).

### Slide 4 — Chức năng chính: đáp ứng 6/6 yêu cầu đề tài *(Trọng tâm · Câu hỏi 2A · TV2 · 01:00–01:35)*
- Bảng 6 yêu cầu đề tài ↔ Hiện thực AEGIS-EBS ↔ Chứng minh trực tiếp khi demo:
  1. Phát nhiều client → Server TLS `:9443`, target snapshot 40 nhãn phòng thật (MacBook + Laptop Windows + ESP32 + Java Fleet).
  2. Mức độ ưu tiên → 4 mức `CRITICAL > EMERGENCY > WARNING > INFO`, `PriorityScheduler` burst ≤ 8 (E1: `CRITICAL` 176,5 ms vượt 10.000 `INFO` 10,9 s).
  3. Xác nhận đã nhận → ACK 2 tầng `ACK_RECEIVED` ≠ `ACK_USER` + **Live Roll-Call** đích danh phòng chưa xác nhận (`2/2` sạch).
  4. Gửi lại khi thất bại → Backoff `3s/6s/12s + jitter` (4 attempt → `FAILED`) + Reconnect `SYNC` + Crash recovery.
  5. Ghi nhật ký → `audit_events` append-only chung transaction + `./run rmi` (Bài 9) + CAP 1.2 `/cap/active` + Prometheus `/metrics`.
  6. Phân quyền người phát → RBAC theo tòa/tầng kiểm ở server từng lệnh + Device Enrollment secret 1-lần + khóa user/device đóng socket TLS ngay lập tức (`closeUser()` đo **3,5 ms**).

### Slide 5 — Chức năng nâng cao & Tính ứng dụng thực tế *(Trọng tâm · Câu hỏi 2B · TV2 · 01:35–02:25)*
- **Trái — 4 mức ưu tiên gắn vận hành tòa nhà hằng ngày → khẩn cấp (9 mẫu SOP song ngữ VI/EN khớp `ServerStore.java`):**
  - **`CRITICAL`** *(Khẩn cấp tối đa)*: Cháy / sơ tán khẩn cấp (`FIRE_EVAC`) → chiếm hàng đợi; thẻ đỏ + popup; đèn đỏ nháy nhanh + còi liên hồi.
  - **`EMERGENCY`** *(Khẩn cấp)*: Rò rỉ khí/hóa chất (`HAZMAT_LEAK`), An ninh / hạn chế di chuyển (`SECURITY_LOCKDOWN`), Hỗ trợ y tế khẩn cấp (`MEDICAL_HELP`) → ưu tiên cao; thẻ cam đỏ; đèn + còi nhịp khẩn.
  - **`WARNING`** *(Vận hành sự cố)*: Cúp điện đột xuất (`POWER_OUTAGE`), Gián đoạn mạng (`NET_OUTAGE`), Rò rỉ nước (`WATER_LEAK`) → thẻ vàng; đèn vàng + bíp nhẹ, không gây hoảng loạn.
  - **`INFO` & `ALL_CLEAR`**: Bảo trì định kỳ (`PLANNED_MAINT`), Báo an toàn 1 chạm (`ALL_CLEAR`, 10 phút) → thẻ xanh dương / màn xanh lá; tắt còi, đóng popup khẩn; CAP `<responseType>AllClear</responseType>`.
- **Phải — Vòng ứng phó khép kín 2 chiều (5 bước):**
  1. **SOS hiện trường (`DEVICE_SOS`):** Giữ nút SOS 3s trên ESP32 hoặc nút `🆘 BÁO SỰ CỐ / SOS` trên `ClientApp` (vị trí lấy từ phiên TLS, chống giả mạo).
  2. **1-click Escalate (Chống báo động giả):** Tab `2. Báo cáo SOS` → bấm `⚡ Xác minh & Phát cảnh báo ngay (Escalate 1 chạm)` → kiểm tra phạm vi (Toàn tầng 5) → bấm `Phát cảnh báo (PUBLISH)`.
  3. **Live Safety Roll-Call:** Điểm danh đích danh phòng/thiết bị chưa xác nhận `ACK_USER`.
  4. **Cập nhật (`ALERT_UPDATE · rev 2`):** Sửa chỉ dẫn sơ tán ngay khi đang diễn ra, không tạo tin trùng.
  5. **Báo an toàn 1 chạm (`ALL-CLEAR · ADR 0002`):** Lệnh kép `ALERT_CANCEL` (tombstone tắt còi/đóng popup ngay) + `INFO/ALL_CLEAR` 10 phút → xanh lá trên cả PC & ESP32.

### Slide 6 — Giao thức tự thiết kế EBSP/2.0 *(Trọng tâm · 70% LTM · TV1 · 02:25–03:00)*
- Framing `uint32 BE length L` + `L byte JSON UTF-8 chặt (1..65.536 B)`; chặn oversize **trước cấp phát**; `DataInputStream.readFully()` (Bài 2) chống tách từng 1 byte hoặc dính khung; 57 test protocol.
- Phong bì chuẩn `{version: 2, type, messageId, correlationId, sentAt, payload}`.
- **37 loại thông điệp** (28 lõi + 9 mở rộng tương thích ngược `version == 2`: Bắt tay/xác thực 7 · Lệnh điều hành 9 · Phân phối & SOS 10 · Quản trị Admin 6 · Quan sát 5).

### Slide 7 — Một cảnh báo đi qua hệ thống & ACK 2 tầng *(Trọng tâm · 70% LTM · TV1 · 03:00–03:35)*
- Chuỗi 6 bước: `1 Đăng nhập TLS` → `2 Kiểm quyền RBAC` → `3 Lưu SQLite WAL trước` → `4 Fanout ưu tiên (burst ≤ 8)` → `5 ACK_RECEIVED (lưu đĩa SQLite/LittleFS xong)` → `6 ACK_USER (người bấm nút, cập nhật Roll-Call)`.
- **3 con số neo trí nhớ** (bằng chứng đo thật E1 `cdc4c40107b1`, 23/12/2026): **`176,5 ms`** (`CRITICAL` vượt 10.000 lượt `INFO` mất 10,9 s; 9.932/10.000 `INFO` vẫn đang chờ khi `CRITICAL` hoàn tất 100%) · **`2 tầng ACK`** · **`0,27 giây`** (`SYNC` lại 1.000 tin lịch sử).

### Slide 8 `[Phụ lục / Q&A]` — Gửi lại idempotent & Khôi phục sự cố *(TV4)*
- Timeline 4 attempt: `Lần 1 (0s)` → `Lần 2 (+3s+jitter)` → `Lần 3 (+6s+jitter)` → `Lần 4 (+12s+jitter)` → `FAILED`.
- 3 cơ chế bảo vệ: Giãn dần chống dồn tải (`FanoutEngine.resumeDevice` chỉ mục O(k) đẩy retry ngay khi nối lại) · Chống trùng & Tombstone (`deliveryId` + `DedupIndex` + rank guard SQL + guard `AND state='ACTIVE'`) · Sống qua `kill -9` (`RecoveryScanner` + **tái nạp `DEVICE_SOS` bền vững từ `audit_events` trong cửa sổ 30 phút**) & Reconnect `SYNC` (E3: `kill -9` giữa lần thử 2 vẫn giao xong ở lần 3; E5: `SYNC` 1.000 tin cũ + 100 đang hoạt động trong **0,27 s**).

### Slide 9 `[Phụ lục / Q&A]` — Phân quyền RBAC, Quản trị thiết bị & Bảo mật *(TV2)*
- Bảng kiểm soát truy cập: `floor7` tầng 7 (OK) vs tầng 5/toàn tòa (`FORBIDDEN`), `employee` (`FORBIDDEN`), sai mật khẩu >10 lần (`RATE_LIMITED` trước Argon2id), **Admin khóa user/device (`ADMIN_*_TOGGLE`) đóng socket TLS ngay lập tức (`SessionRegistry.closeUser()` đo 3,5 ms)**.
- 4 lớp phòng thủ: **TLS ghim leaf-cert** (client LAN `discoverUntrusted()` + truststore pin; lab `discoverTrusted()` thêm hostname/SAN + `CN==serverId` + nonce echo) · **Enroll Argon2id secret 1-lần + tách bạch RBAC toàn tòa/tầng + `adminSessions <= 32` & `/api/admin/logout`** · **Scoped Multicast Ed25519 (lọc tầng/zone)** · **Chống quá tải (WS header ≤64 dòng/16 KiB, RFC 6455 control ≤125 B) + RMI JEP 290 `ObjectInputFilter` cả server & client + `/api/fleet/*` có auth**.

### Slide 10 `[Phụ lục / Q&A]` — UDP Discovery & Multicast (Bài 7–8) *(TV4)*
- 2 biểu đồ cột đo thật trên interface **`en0`** (`docs/evidence/benchmark/fanout-report.json`, 2026-12-24, 8 subscriber × 200 tin × 512 B): **1.600 → 200 lần gửi (−87,5%)** và **824 KB (`823.872 B`) → 18 KB (`17.892 B`, −97,8%)**, nhận đủ **1.600/1.600**.
- **Nâng cấp Scoped `AlertHint` (Ed25519):** `AlertHint` mang phạm vi `floorNumber`/`zoneCode` được ký trực tiếp trong chữ ký Ed25519; `ClientApp` và ESP32-S3 lọc bỏ hint ngoài phạm vi trước khi gọi `SYNC_REQUEST` → chống bão `SYNC` toàn tòa nhà.

### Slide 11 `[Phụ lục / Q&A]` — Hệ sinh thái 4 giao diện theo vai trò *(TV1)*
- Ảnh thật **3D Digital Twin LIVE** (`twin-enlarged-live.png`: 10 tầng × 4 zone · 241k tam giác) + 3 thẻ:
  1. **Web 3D Digital Twin & Command v2 (43/43 test PASS):** Zone đổi màu **đỏ nhấp nháy + beacon** theo `activeAlerts`/`userAcknowledged`, **tooltip 40 phòng thật**, **click trực tiếp phòng 3D chọn đích Operator**, HUD `aria-pressed` độc lập, 1 Legend 5 trạng thái có `INFO #38bdf8`, 100% song ngữ VI/EN; cầu nối Java `:9445` giữ sống phiên Admin bằng heartbeat nền.
  2. **Desktop JavaFX `OperatorApp`:** 3 tab tiếng Việt tối màu (`1. Phát lệnh & Điểm danh` với `"— Toàn tầng —"`, `2. Báo cáo SOS`, `3. Quản trị hệ thống (Admin)`), chạy Laptop Windows qua `run.cmd operator-ui auto`.
  3. **Desktop JavaFX `ClientApp` & ESP32-S3:** Hero Card đổi màu ưu tiên, giữ ưu tiên popup khi `SYNC`, nhãn phòng thật (`Văn phòng Kinh doanh`), tự đóng popup khi All-Clear, nút `🆘 BÁO SỰ CỐ / SOS`.

### Slide 12 `[Phụ lục / Q&A]` — Thiết bị thật: Zone Beacon trên ESP32-S3 *(TV3)*
- Hình minh họa mô phỏng giao diện Zone Beacon (`zone-beacon-simulator.png`, chú thích rõ không phải ảnh chụp) + 3 thẻ:
  1. **100% LAN Offline & TLS Pinned (C++ ↔ Java):** Tự tìm UDP `:9999` (fallback IP tĩnh `AEGIS_FALLBACK_HOST` sau 3 lần miss), bắt tay TLS ghim chứng chỉ đo sống **325 ms** (24/12/2026), **đồng bộ UTC từ `SERVER_HELLO.serverTime`** (không cần Internet NTP, vẫn pin chặt cert, không `setInsecure()`), inbox bền vững **LittleFS**, RAM **17,9%** (`58.556 B`) / Flash **20,7%** (`1.358.187 B`).
  2. **Tương tác vật lý trực quan:** Màn hình cảm ứng TFT hiển thị `zoneLabel` + hướng dẫn sơ tán đầy đủ + màn hình **xanh lá `ALL_CLEAR`**; 3 LED & còi theo nhịp ưu tiên; nút `ACK_USER` (lưu gửi bù khi mất mạng) & giữ nút `SOS` 3 giây.
  3. **Kiểm chứng thật `H01–H09, H11–H12` (trừ `H10` chưa thử):** Đủ CRITICAL/WARNING/INFO, ACK offline, SOS, hủy, tắt/bật server; nhận 50/50 gói multicast Ed25519 (lọc theo phạm vi `floorNumber`/`zoneCode`) khi tắt IGMP snooping.

### Slide 13 — Ưu điểm nổi bật của dự án *(Trọng tâm · Câu hỏi 3 · TV4 · 03:35–04:10)*
- Bảng so sánh trực diện 3 cột (*App Socket Chat / UDP cơ bản* · *Cloud Push / MQTT Broker* · **AEGIS-EBS**) trên 5 tiêu chí:
  1. **Nền tảng LTM (70%):** Tự cài đặt trọn vẹn EBSP/2.0, đủ Bài 1–9 (kèm JEP 290 RMI server+client filter & scoped Ed25519 multicast).
  2. **Hoạt động khi mất Internet:** Chạy độc lập **100% trong LAN** cho cả PC JavaFX lẫn **ESP32-S3** (nhờ đồng bộ UTC từ `SERVER_HELLO.serverTime`, vẫn pin chặt TLS), tự phục hồi từ SQLite WAL.
  3. **Ngữ nghĩa xác nhận:** ACK 2 tầng (`ACK_RECEIVED` ≠ `ACK_USER`) + điểm danh đích danh phòng chưa xác nhận.
  4. **Bảo mật trên mạng nội bộ:** TLS pinned + Ed25519 scoped + Argon2id + Enroll 1-lần + khóa user/device đóng socket ngay (**3,5 ms**).
  5. **Tính thực tế & Mở rộng:** 100% Java + 4 giao diện (3D click-to-target) + ESP32-S3 + OASIS CAP 1.2 (XSD) & Prometheus.

### Slide 14 — Đánh giá Nền tảng LTM — 70% (Bài 1 đến Bài 9) *(Trọng tâm · Câu hỏi 4A · TV4 · 04:10–04:40)*
- Bảng ánh xạ gọn Bài 1–9 → Kỹ thuật cốt lõi → Hiện thực & kiểm chứng (`COURSE-MAP.md`):
  - **Bài 1–2:** 7 cổng phân tầng; `FrameCodecImpl` 4B BE + `DataInputStream.readFully()` (`FrameCodecStreamTest`).
  - **Bài 3:** Virtual threads + `BoundedWriterQueue` (256), `PriorityScheduler`, `AckLedger`.
  - **Bài 4:** `detectLanAddress()`, kiểm lớp D (`MulticastConfig`; không dùng `URL`/`URLConnection` trên luồng chính).
  - **Bài 5:** `TlsGateway` (`SSLServerSocket`), `OperatorSession`/`AlertClientEngine` (`SSLSocket`).
  - **Bài 6:** Server đa client tương tranh; `AlertArchive` (`ObjectOutputStream` + `ObjectInputFilter`).
  - **Bài 7:** `DiscoveryServer`/`DiscoveryClient` (`DISCOVER_EBS :9999` + nonce echo, `--host auto`).
  - **Bài 8:** `MulticastSocket` `239.10.10.10:9998` (TTL 1), scoped `ALERT_HINT` ký Ed25519; benchmark `en0` (−87,5% gói / −97,8% byte).
  - **Bài 9:** `EbsStatsService`/`EbsStatsServer` (`rmi://127.0.0.1:9446/EbsStats`) gắn JEP 290 `ObjectInputFilter` cả **server & client** (`./run rmi`).

### Slide 15 — Đánh giá Mức độ hoàn thiện — 30% & Số liệu đo thật *(Trọng tâm · Câu hỏi 4B · TV4 · 04:40–05:10)*
- 4 thẻ KPI lớn:
  - **`579`** — *test tự động, 0 lỗi (`511 Java / 76 XML · 43 Web · 25 Python`)*
  - **`177 ms`** — *trung vị `CRITICAL` vượt 10.000 `INFO` (10,9 s, E1)*
  - **`100%`** — *`ACK_RECEIVED` ở tải 100 & 150 client, 0 rơi gói (E2)*
  - **`325 ms`** — *TLS handshake ESP32-S3 thật (`150 client p95: 0,50 s`)*
- 2 thẻ dưới:
  - **Độ tin cậy & Bảo mật đo sống (E3–E5 · Chaos · Hardening P2):** `kill -9` giữa retry vẫn giao xong & **SOS bền vững 30p qua restart** (`audit_events`); `SYNC` 1.000 tin cũ **0,27 s**; `adminUserToggle(false)` ngắt socket trong **3,5 ms**; đánh sạch lỗi biên P2 server (`Tier1PolishTest`); Chaos C01–C05 chạy thật + C06–C16 unit/integration.
  - **Hoàn thiện sản phẩm & Chuẩn mở:** 100% Java + Windows `run.cmd` (auto-skip build); 3D Twin 100% VI/EN (`43/43` test); OASIS CAP 1.2 (XSD) & Prometheus `/metrics` (`aegis_slow_client_drops_total`); ESP32-S3 RAM **17,9%** / Flash **20,7%**; bằng chứng lưu tại `docs/evidence/verify/verify-2026-12-24.log` & `docs/evidence/benchmark/fanout-report.json`.

### Slide 16 — Hạn chế trung thực & Hướng phát triển *(Trọng tâm · Câu hỏi 4C · TV4 · 05:10–05:30)*
- 4 thẻ ngắn gọn, thẳng thắn:
  1. **Một server (Single-node):** Crash recovery ≠ HA → *Hướng mở rộng:* Active-passive failover + PostgreSQL.
  2. **Bảo mật mức lab:** Chứng chỉ tự ký leaf-cert pin trên LAN (chưa bật hostname check cho raw socket LAN), mật khẩu fleet mẫu công khai (thiết bị Enroll mới đã có secret riêng Argon2id 1-lần) → *Hướng mở rộng:* PKI nội bộ/mTLS, Argon2id ≥19 MiB.
  3. **Phạm vi LAN & Multicast:** TTL=1, phụ thuộc IGMP router; benchmark chính đo trên 1 máy (kèm `en0` thật) → *Hướng mở rộng:* Đo tải định lượng đa switch thật.
  4. **Nguyên mẫu phần cứng & phạm vi:** Hộp thư ESP32 tối đa 16 tin, `H10` chưa thử, chưa OTA; chỉ phục vụ `SIMULATION/TRAINING`.

### Slide 17 — Kết luận & Mời Hội đồng đặt câu hỏi *(Kết luận · TV4 · 11:30–12:00)*
- Navy Hero slide tổng kết 3 trụ cột:
  - **70% Nền tảng LTM:** Tự thiết kế & cài đặt trọn vẹn EBSP/2.0 trên TCP/TLS, phủ đủ Bài 1–9 (UDP discovery, Scoped Multicast Ed25519, Serialization filter, Java RMI JEP 290 server+client filter).
  - **30% Hoàn thiện & Chuyên nghiệp:** 100% Java từ Server tới 2 đầu Client, 4 giao diện (3D Twin nhấp nháy & click chọn phòng, 100% VI/EN), ESP32-S3 chạy 100% LAN offline, **579 test tự động xanh 100%**, SOS bền vững qua restart và số đo E1–E5.
  - **Tính ứng dụng thực tế cao:** Vận hành tòa nhà hằng ngày (4 mức ưu tiên, 9 SOP) kết hợp vòng khép kín `SOS → Escalate → Roll-Call → Update → All-Clear` chuẩn CAP 1.2.
- Nút cam: **`Em xin mời thầy/cô đặt câu hỏi`**.

### Slide 18 `[Dự phòng Demo]` — Kịch bản & Lệnh Demo 2 Máy + ESP32-S3 *(TV1–TV4)*
- Bảng lệnh thực chiến 1 trang:
  - **MacBook (Máy 1 — TV1):** `caffeinate -di &` · **`./run demo reset DEV-A-F05-A-02 DEV-A-F05-B-01`** *(Roll-Call sạch `2/2`, 0 `FAILED`; nếu mở thêm `F05-A-01` trên Mac dùng `./run demo reset` → `3/3`)* · `./run` → mở `http://localhost:5173` (3D Twin).
  - **Laptop Windows (Máy 2 · Operator — TV2):** `run.cmd operator-ui auto` (hoặc `<IP-Mac>`, đăng nhập `admin` / `admin-demo-secret`).
  - **Laptop Windows (Máy 2 · Nhân viên — TV3):** `run.cmd client DEV-A-F05-B-01 auto` (**`Văn phòng Kinh doanh`**; chép `certs/aegis-truststore.p12` từ Mac).
  - **ESP32-S3 (Phòng Kỹ thuật 5A — TV3):** Cắm cổng COM → tự nối Wi-Fi 2.4 GHz, TLS 325 ms & đồng bộ UTC offline từ `SERVER_HELLO` → `ONLINE` (`DEV-A-F05-A-02`).
  - **Cảnh 1+2 (3,5p):** Tab `1. Phát lệnh & Điểm danh` chọn `POWER_OUTAGE` (`WARNING`, Tầng 5) → `Phát cảnh báo (PUBLISH)` → ACK `2/2` → Giữ SOS ESP32 → Tab `2. Báo cáo SOS` → `⚡ Xác minh & Phát cảnh báo ngay (Escalate 1 chạm)` *(bỏ chọn Khu vực → Toàn tầng 5)* → `Phát cảnh báo (PUBLISH)` `CRITICAL` → `Cập nhật (UPDATE)` rev 2 → `Báo an toàn (ALL-CLEAR)`.
  - **Cảnh 3 (1,5p):** Đóng `ClientApp` / Java Fleet (20) + Retry demo → 4 attempt `FAILED` → mở lại tự `SYNC` về `RECEIVED` + nêu E1/E2/E5 & Multicast `en0`.
  - **Cảnh 4 (1,0p):** `floor7` tầng 5 → `FORBIDDEN` · Tab `3. Quản trị hệ thống (Admin)` Enroll 1-lần + khóa user (`closeUser()` 3,5 ms) · `./run rmi` · `:9447/cap/active` & `/metrics`.
  - **Fallback 15s nếu Wi-Fi sập:** `./run operator-ui 127.0.0.1` & `./run client DEV-A-F05-A-01 127.0.0.1` trên MacBook.

---

## 4. Q&A dự kiến (vấn đáp sau 12 phút)

### 4.1. Câu hỏi kiến trúc & giao thức (Blueprint §16 + Command Center v2)

**Q1. Vì sao dùng TCP nếu vẫn cần ACK tầng ứng dụng?**
> TCP ACK chỉ xác nhận byte đã tới buffer OS, không chứng minh nghiệp vụ. `ACK_RECEIVED` chứng minh client **đã lưu bền vững vào hộp thư cục bộ** (`SQLite WAL`/`LittleFS`); `ACK_USER` chứng minh **con người đã bấm xác nhận** tại phòng.

**Q2. Vì sao không dùng MQTT/Firebase (cloud push/broker)?**
> Yêu cầu 70% CMP180 là **tự cài đặt giao thức trên Java Socket**; ngoài ra khi tòa nhà mất Internet do sự cố điện/mạng, cloud push sẽ tê liệt còn AEGIS-EBS vẫn chạy độc lập **100% trong LAN cho cả PC lẫn ESP32-S3** (nhờ đồng bộ UTC từ `SERVER_HELLO.serverTime`).

**Q3. Retry có bảo đảm exactly-once không?**
> **Không.** Mạng là **at-least-once có giới hạn** (4 lần thử `3s/6s/12s + jitter` rồi `FAILED`), kết hợp khử trùng `(alertId, revision, deviceId)` và tombstone để đạt **effectively-once trên giao diện** (đúng 1 popup).

**Q4. Vì sao multicast chỉ là Advisory Hint? Làm sao chống bão `SYNC_REQUEST`?**
> UDP multicast không tin cậy và dễ giả mạo trên LAN (RFC 8085). Server ký Ed25519 cho mỗi `ALERT_HINT` kèm phạm vi `floorNumber`/`zoneCode` (cửa sổ 30 giây). `ClientApp` và ESP32-S3 kiểm chữ ký bằng khóa nhận qua TLS rồi **bỏ qua ngay hint ngoài tầng/zone của mình** trước khi gọi `SYNC_REQUEST`.

**Q5. Vì sao bỏ cầu nối Python và gộp hết lệnh Admin/Template lên TLS `:9443`?**
> Xem [`docs/adr/0001-unified-tls-command-plane.md`](../adr/0001-unified-tls-command-plane.md): để demo vận hành **100% bằng Java**, cho phép Laptop 2 chạy `OperatorApp` không cần tệp SQLite cục bộ, và gom toàn bộ xác thực/RBAC/rate-limit/audit vào duy nhất một cổng TLS `:9443`. `WebBridgeServer` chạy heartbeat nền giữ phiên Admin và khóa xác thực `/api/fleet/*`.

**Q6. Vì sao All-Clear là lệnh kép (`ALERT_CANCEL` + `INFO/ALL_CLEAR`) thay vì thêm trạng thái `RESOLVED`?**
> Xem [`docs/adr/0002-all-clear-compound-pattern.md`](../adr/0002-all-clear-compound-pattern.md): giữ tương thích ngược 100% với firmware ESP32-S3 và máy trạng thái DB, tắt còi/đóng popup khẩn cấp ngay nhờ tombstone, đồng thời hiện màn hình xanh lá tự hết hạn sau 10 phút và khớp chuẩn CAP 1.2 `<responseType>AllClear</responseType>`.

**Q7. Nếu server trung tâm chết thì sao?**
> Nhờ transactional outbox trên SQLite WAL (`TransactionalPublisher` + `RecoveryScanner`), mọi cảnh báo đã commit không bị mất và tự gửi tiếp sau restart (đã đo E3); đồng thời báo cáo **`DEVICE_SOS` nay cũng bền vững qua server restart** (lưu JSON trong `audit_events` và `StatusFeedService.init()` tái nạp trong cửa sổ 30 phút, giữ nguyên 26 bảng SQLite). Tuy nhiên server đơn nút **không phải HA** — nhóm thừa nhận thẳng thắn và nêu lộ trình HA ở Slide 16.

**Q8. Thiết bị tự phát cảnh báo giả bằng nút SOS thì sao?**
> `DEVICE_SOS` **không bao giờ tự broadcast**. Server lấy vị trí từ phiên TLS đã xác thực (không tin payload), khử trùng 30 giây, đẩy vào tab `2. Báo cáo SOS` để **Operator có thẩm quyền** xác minh rồi mới bấm `Escalate` và `Phát cảnh báo (PUBLISH)`.

### 4.2. Câu hỏi bảo mật & hiệu năng

- **TLS leaf-cert pin trên LAN vs CA công cộng:** Phù hợp mạng LAN cô lập nhờ ghim đúng leaf cert trong truststore/firmware (chặn rogue server, không `setInsecure()`); production thay bằng PKI nội bộ/mTLS và bật hostname verification (`HTTPS`).
- **Argon2id & Khóa phiên tức thời:** Demo dùng 16 MiB (injectable để nâng ≥19 MiB theo OWASP RFC 9106); kiểm rate-limit theo IP **trước** Argon2id; `Device Enrollment` sinh secret 1-lần; khóa tài khoản (`ADMIN_USER_TOGGLE`) gọi `SessionRegistry.closeUser()` cắt socket TLS của operator ngay lập tức (đo sống **3,5 ms**).
- **RMI an toàn (Bài 9):** `EbsStatsServer` chỉ nghe `127.0.0.1:9446`, chỉ có 3 hàm đọc, gắn JEP 290 `ObjectInputFilter` (`SERVER_FILTER`) ở **cả server lẫn client** (`RmiStatsMain`).
- **Đo độ trễ:** Dùng đồng hồ monotonic phía server, tách riêng timeout/FAILED; số liệu thật E1 (`CRITICAL` 176,5 ms vs `INFO` 10,9 s), E2 (150 client p95 432–505 ms), E5 (`SYNC` 0,27 s), Multicast `en0` (−87,5% / −97,8%) lưu trong `docs/evidence/`.

---

## 5. Tài liệu tham khảo & đối chiếu nhanh

1. [`docs/report/PRESENTATION-BRIEF.md`](PRESENTATION-BRIEF.md) — Hồ sơ thuyết trình chi tiết theo 4 câu hỏi giảng viên.
2. [`docs/guides/DEMO-DEFENSE-2MACHINES.md`](../guides/DEMO-DEFENSE-2MACHINES.md) — Sổ tay thao tác demo 2 máy + ESP32-S3.
3. [`docs/report/COURSE-MAP.md`](COURSE-MAP.md) · [`docs/report/DEFENSE-QA.md`](DEFENSE-QA.md) · [`docs/report/BAO-CAO.md`](BAO-CAO.md).
4. [`GLOSSARY.md`](../../GLOSSARY.md) · [`docs/adr/`](../adr/) · [`docs/design/PROTOCOL.md`](../design/PROTOCOL.md) · [`docs/design/SECURITY.md`](../design/SECURITY.md).
