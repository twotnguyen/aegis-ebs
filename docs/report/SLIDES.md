# AEGIS-EBS — Dàn ý slide bảo vệ đồ án (12 phút · 18 slide)

**Học phần:** CMP180 — Lập trình mạng máy tính (HUTECH) · **Đồ án:** AEGIS Emergency Broadcast System (Command Center v2)  
**Giảng viên hướng dẫn:** ThS. Nguyễn Văn Cẩn · **Nhóm:** AEGIS-EBS (4 thành viên)  
**Cấu trúc chấm điểm:** Nền tảng Lập trình mạng **70%** (Bài 1–9) · Mức độ hoàn thiện, chuyên nghiệp (giao diện, chức năng & tính ứng dụng thực tế) **30%**  
**Thời lượng trình bày:** 12 phút (17 slide chính + 1 slide dự phòng lệnh demo 2 máy) · **Vấn đáp:** sau trình bày (mục §4).  
**Căn cứ:** [`PRESENTATION-BRIEF.md`](PRESENTATION-BRIEF.md), [`COURSE-MAP.md`](COURSE-MAP.md), [`DEMO-DEFENSE-2MACHINES.md`](../guides/DEMO-DEFENSE-2MACHINES.md), [`PROTOCOL.md`](../design/PROTOCOL.md), [`SECURITY.md`](../design/SECURITY.md), [`GLOSSARY.md`](../../GLOSSARY.md).

> ⚠️ **SIMULATION / TRAINING ONLY.** Mọi slide và demo đều gắn nhãn mô phỏng; không thay thế hệ thống báo cháy/sơ tán đã chứng nhận. Toàn bộ số liệu trình bày đều đo thật kèm **runId, commit SHA, cấu hình máy, thời điểm** (`docs/evidence/`).

---

## 1. Bố cục bám sát 4 câu hỏi trọng tâm của giảng viên

1. **Mô hình của dự án là gì?** → **Slide 3** (*Mô hình Client–Server 4 mặt phẳng, 100% Java end-to-end trên một kênh TLS EBSP/2.0 duy nhất*).
2. **Chức năng chính & nâng cao có tính thực tế, ứng dụng cao?** → **Slide 4** (*6 yêu cầu cốt lõi*), **Slide 5** (*4 mức ưu tiên hằng ngày → khẩn cấp, 9 mẫu SOP, 40 nhãn phòng thật, vòng 2 chiều SOS → Escalate → Roll-Call → Update → All-Clear*), **Slide 11–12** (*Hệ sinh thái 4 giao diện + ESP32-S3 thật*).
3. **Ưu điểm nổi bật của dự án là gì?** → **Slide 13** (*Bảng so sánh trực diện với App Socket/UDP cơ bản và Cloud Push / MQTT Broker + 6 ưu điểm kiểm chứng được*).
4. **Đánh giá mức độ hoàn thiện (70% Nền tảng LTM · 30% Hoàn thiện, Giao diện, Thực tế)?** → **Slide 14** (*70% Bài 1–9*), **Slide 15** (*30% Hoàn thiện: 488 test, E1 `CRITICAL` 177 ms vs `INFO` 10,9 s, E2 150 client p95 0,50 s, E5 SYNC 0,27 s*), **Slide 16** (*Hạn chế trung thực & Hướng phát triển*).

---

## 2. Mạch 18 slide theo thời gian (17 slide chính = 12:00 + 1 slide dự phòng)

| # | Slide | Thời lượng | Trả lời yêu cầu / Rubric |
|---|---|---:|---|
| 1 | Trang bìa: AEGIS — Emergency Broadcast System | 20s | Giới thiệu, 4 thành viên, disclaimer, thang 70%/30% |
| 2 | Bài toán thực tế: gửi tin thôi là chưa đủ | 40s | Tính cấp thiết tòa nhà văn phòng |
| 3 | **Mô hình dự án: Client–Server 4 mặt phẳng** | 55s | **Câu hỏi 1 — Mô hình** (100% Java, bỏ Python bridge) |
| 4 | **Chức năng chính & đối chiếu 6 yêu cầu đề tài** | 45s | **Câu hỏi 2A — Chức năng chính** |
| 5 | **Chức năng nâng cao & Tính ứng dụng thực tế** | 60s | **Câu hỏi 2B — Thực tế & Nâng cao** (4 mức + SOS → All-Clear) |
| 6 | Giao thức tự thiết kế EBSP/2.0 (37 loại thông điệp) | 50s | **70% LTM** (Bài 2, 5 — framing, mở rộng v2) |
| 7 | Một cảnh báo đi qua hệ thống & ACK 2 tầng | 45s | **70% LTM** (Durable-first, `ACK_RECEIVED` ≠ `ACK_USER`, E1) |
| 8 | Gửi lại idempotent & Khôi phục sự cố | 45s | **70% LTM** (3s/6s/12s → FAILED, Reconnect SYNC, E3/E5) |
| 9 | Phân quyền RBAC, Quản trị thiết bị & Bảo mật | 50s | **70% LTM + 30% Thực tế** (Enroll 1-lần, Khóa phiên tức thời) |
| 10 | UDP Discovery & Multicast (Bài 7–8) | 40s | **70% LTM** (−87,5% gói / −97,8% byte, Ed25519) |
| 11 | Hệ sinh thái 4 giao diện theo vai trò | 45s | **30% Giao diện** (3D Twin + Web v2 + `OperatorApp` + `ClientApp`) |
| 12 | Thiết bị thật: Zone Beacon trên ESP32-S3 | 40s | **30% Tính thực tế** (LittleFS, 30s retry, H01–H12) |
| 13 | **Ưu điểm nổi bật của dự án** | 45s | **Câu hỏi 3 — Ưu điểm** (So sánh trực diện) |
| 14 | **Đánh giá Nền tảng LTM — 70% (Bài 1 đến Bài 9)** | 40s | **Câu hỏi 4A — Đánh giá 70%** (`COURSE-MAP.md`) |
| 15 | **Đánh giá Mức độ hoàn thiện — 30% & Số liệu đo thật** | 50s | **Câu hỏi 4B — Đánh giá 30%** (488 test, E1–E5, CAP/Prometheus) |
| 16 | Hạn chế trung thực & Hướng phát triển | 35s | **Câu hỏi 4C — Trung thực học thuật** |
| 17 | Kết luận & Mời Hội đồng đặt câu hỏi | 35s | Tổng kết 3 trụ cột → Q&A |
| 18 | *(Dự phòng)* Kịch bản & Lệnh Demo 2 Máy + ESP32-S3 | — | Không tính vào 12 phút; mở khi chuyển sang demo sống |

*(Tổng thời lượng 17 slide chính = 720 giây = 12:00; phần demo sống có thể lồng trực tiếp sau Slide 12 hoặc cuối bài tùy điều phối hội đồng.)*

---

## 3. Nội dung chi tiết từng slide (đồng bộ 1:1 với `SLIDES.pptx`)

### Slide 1 — Trang bìa (0:00–0:20)
- **Tiêu đề:** AEGIS — Emergency Broadcast System · Hệ thống thông báo khẩn cấp cho tòa nhà văn phòng.
- **Nhóm AEGIS-EBS (SE 2023–2027):** Nguyễn Ngọc Tình (2380614851) · Bùi Thanh Long Ẩn (2380600103) · Nguyễn Hoàng Tùng (2380602485) · Võ Thành Đông (2380600518) · GVHD: ThS. Nguyễn Văn Cẩn · Năm học 2025–2026.
- **Nhãn bắt buộc:** `SIMULATION / TRAINING — không thay thế hệ thống báo cháy`.
- **Ghi chú người nói:** Mở đầu trong 20 giây, nêu rõ nhãn mô phỏng và bám cấu trúc chấm 70% nền tảng LTM / 30% hoàn thiện thực tế.

### Slide 2 — Bài toán thực tế: gửi tin thôi là chưa đủ (0:20–1:00)
- **4 trụ cột vấn đề thực tế:** (1) Đúng người, đúng phòng thực tế (10 tầng × 4 zone, target snapshot bất biến); (2) Biết chính xác ai chưa xác nhận (tách máy đã lưu `ACK_RECEIVED` khỏi người đã đọc `ACK_USER`); (3) Không mất tin khi có lỗi mạng/sập server (retry idempotent, tombstone, `SYNC`); (4) Chỉ người có thẩm quyền mới được phát (RBAC theo tầng, khóa phiên tức thời, nhật ký truy vết).
- **Ghi chú:** Nhấn mạnh bài toán thực tế của tòa nhà văn phòng hiện đại, không chỉ là "gửi một gói tin broadcast".

### Slide 3 — Mô hình dự án: Client–Server 4 mặt phẳng *(Trả lời Câu hỏi 1)* (1:00–1:55)
- **Kiến trúc Modular Monolith 4 mặt phẳng — 100% Java end-to-end:**
  - **Command Plane (trái):** Desktop JavaFX `OperatorApp` (Laptop 2 qua TLS `:9443`, hỗ trợ `--host auto`) + Web 3D Twin & Command Center (`:5173`) đi qua **cầu nối Java `WebBridgeServer` (`127.0.0.1:9445`, tích hợp sẵn — đã bỏ cầu nối Python)**.
  - **Core Server (giữa):** `AegisServer` Java 24 (Virtual Threads · TLS `:9443` · Auth/RBAC · `PriorityScheduler` · `FanoutEngine` · `AdminService`) + **SQLite WAL 26 bảng** (Transactional Outbox + Audit).
  - **Delivery Plane (phải):** Desktop JavaFX `ClientApp` (máy trạm nhân viên + SOS) · `JavaFleetManager` / Simulator (100–150+ agent) · **ESP32-S3 Zone Beacon** (phần cứng thật).
  - **Discovery & Observability (dưới):** UDP Discovery `:9999`, Multicast `239.10.10.10:9998` (ký Ed25519 — chỉ advisory hint), WS Status `:9444`, Java RMI `:9446` (loopback), HTTP CAP 1.2 & Prometheus `:9447`.
- **Ghi chú:** Chỉ rõ quy tắc bất biến: *chỉ TLS `:9443` là đường chân lý duy nhất*, mọi kênh UDP chỉ là gợi ý.

### Slide 4 — Chức năng chính & đối chiếu 6 yêu cầu đề tài *(Trả lời Câu hỏi 2A)* (1:55–2:40)
- Bảng 6 yêu cầu đề tài ↔ Cách đáp ứng kỹ thuật ↔ Cách chứng minh ngay trên 2 máy thật + ESP32-S3:
  1. Phát đến nhiều client → Server TLS `:9443`, target snapshot theo 40 nhãn phòng thật (`./run` + 2 máy + ESP32 + Java Fleet).
  2. Mức độ ưu tiên → 4 mức `CRITICAL > EMERGENCY > WARNING > INFO`, fairness chống starvation (E1: `CRITICAL` 177 ms vs `INFO` 10,9 s).
  3. Xác nhận đã nhận → ACK 2 tầng `ACK_RECEIVED` ≠ `ACK_USER` + **Live Roll-Call** đích danh phòng chưa xác nhận.
  4. Gửi lại khi thất bại → Backoff `3s/6s/12s + jitter` (4 attempt → `FAILED`) + Reconnect `SYNC` + Crash recovery.
  5. Ghi nhật ký → `audit_events` append-only chung transaction + `./run rmi` + `/metrics` + CAP 1.2 `/cap/active`.
  6. Phân quyền người phát → RBAC theo tầng/tòa + `Device Enrollment` secret 1-lần + khóa user/device ngắt phiên ngay (`FORBIDDEN`).

### Slide 5 — Chức năng nâng cao & Tính ứng dụng thực tế *(Trả lời Câu hỏi 2B)* (2:40–3:40)
- **Trái — Dùng hằng ngày lẫn khẩn cấp (9 mẫu SOP song ngữ VI/EN · 40 nhãn phòng thật):**
  - `CRITICAL`: Cháy sơ tán (`FIRE_EVAC`), hóa chất (`HAZMAT_LEAK`), phong tỏa (`SECURITY_LOCKDOWN`).
  - `EMERGENCY`: Cấp cứu y tế tại tầng (`MEDICAL_HELP`).
  - `WARNING`: Cúp điện (`POWER_OUTAGE`), sự cố mạng LAN (`NET_OUTAGE`), rò rỉ nước (`WATER_LEAK`).
  - `INFO`: Bảo trì định kỳ (`PLANNED_MAINT`), **Báo an toàn (`ALL_CLEAR`)**.
- **Phải — Vòng ứng phó 2 chiều khép kín (5 bước thực tế):**
  1. **SOS hiện trường:** Giữ nút ESP32 3s hoặc nút `🆘 SOS` trên `ClientApp` (vị trí gắn từ phiên TLS).
  2. **1-click Escalate:** Điều hành xác minh trên `SOS Inbox` → nâng cấp thành `CRITICAL` toàn tầng/tòa.
  3. **Live Roll-Call:** Điểm danh đích danh thiết bị/phòng chưa xác nhận `ACK_USER`.
  4. **Update (rev 2):** Cập nhật chỉ dẫn sơ tán mới, không sinh cảnh báo trùng.
  5. **1-click All-Clear:** Lệnh kép `ALERT_CANCEL` (tắt còi, tự đóng popup) + `INFO/ALL_CLEAR` 10 phút (xanh lá, CAP `<responseType>AllClear</responseType>`).

### Slide 6 — Giao thức tự thiết kế EBSP/2.0 (3:40–4:30)
- Framing `uint32 BE length L` + `L byte JSON UTF-8 chặt (1..65.536 B)`; chặn oversize **trước cấp phát**; `readFully` chống tách/dính gói.
- Phong bì chuẩn `{version:2, type, messageId, correlationId, sentAt, payload}`.
- **37 loại thông điệp** (28 lõi ban đầu + 9 mở rộng tương thích ngược `version == 2`: `ADMIN_GRANT_*`, `DEVICE_SOS`, `ALERT_STATUS`, `TEMPLATE_LIST`, `ADMIN_QUERY`, `ADMIN_DEVICE_ENROLL`, `ADMIN_DEVICE_TOGGLE`, `ADMIN_USER_TOGGLE`).

### Slide 7 — Một cảnh báo đi qua hệ thống & ACK 2 tầng (4:30–5:15)
- Chuỗi 6 bước: `1 Đăng nhập TLS` → `2 Kiểm quyền RBAC` → `3 Lưu SQLite WAL trước` → `4 Fanout ưu tiên` → `5 ACK_RECEIVED (ghi đĩa xong)` → `6 ACK_USER (người bấm)`.
- Bằng chứng thật (23/12/2026, E1 `cdc4c40107b1`): 100 thiết bị đang nghẽn 10.000 lượt `INFO`, chèn 1 `CRITICAL` → trung vị `CRITICAL` **176,5 ms** vs `INFO` **10,9 s** (9.932/10.000 `INFO` còn chờ khi `CRITICAL` đã xong hết).

### Slide 8 — Gửi lại idempotent & Khôi phục sự cố (5:15–6:00)
- Timeline 4 attempt: `Lần 1 (0s)` → `Lần 2 (+3s+jitter)` → `Lần 3 (+6s+jitter)` → `Lần 4 (+12s+jitter)` → `FAILED`.
- 3 cơ chế bảo vệ: Giãn dần chống dồn tải · Không hiện trùng (`deliveryId` + `DedupIndex` + Tombstone) · Sống qua crash & Reconnect `SYNC` (E3: `kill -9` giữa retry vẫn giao xong; E5: `SYNC` 1.000 tin cũ + 100 đang hoạt động trong **0,27 s**).

### Slide 9 — Phân quyền RBAC, Quản trị thiết bị & Bảo mật (6:00–6:50)
- Bảng kết quả kiểm soát truy cập: `floor7` phát tầng 7 (OK) vs tầng 5/toàn tòa (`FORBIDDEN`), `employee` (`FORBIDDEN`), sai mật khẩu (`AUTH_FAILED`), brute-force >10 lần (`RATE_LIMITED` trước Argon2id).
- 4 lớp phòng thủ thực chiến: **TLS ghim chứng chỉ** · **Argon2id + Device Enrollment secret 1-lần** · **Khóa user/device ngắt phiên ngay lập tức** (`ADMIN_*_TOGGLE`, lọc sạch hash trên `ADMIN_QUERY`) · **Ed25519 ký multicast + Audit append-only / RMI / CAP 1.2 / Prometheus**.

### Slide 10 — UDP Discovery & Multicast (Bài 7–8) (6:50–7:30)
- 2 biểu đồ cột đo thật (8 subscriber × 200 tin): **1.600 → 200 lần gửi (−87,5%)** và **824 → 18 KB gửi tại nguồn (−97,8%)**.
- Nguyên tắc: UDP/Multicast chỉ là **Advisory Hint** ký Ed25519 (lệch >30s hoặc giả mạo bị bỏ), nội dung luôn lấy qua TLS; UDP `:9999` giúp Laptop 2 (`--host auto`) và ESP32 tự tìm server không cần nhập IP.

### Slide 11 — Hệ sinh thái 4 giao diện theo vai trò *(30% Giao diện)* (7:30–8:15)
- Ảnh thật **3D Digital Twin LIVE** (`twin-enlarged-live.png`: 10 tầng × 4 zone đổi màu thật) + 3 thẻ mô tả:
  1. **Web 3D Twin & Command Center v2** (song ngữ VI/EN, 6 tab, cầu nối Java `:9445` tích hợp sẵn).
  2. **Desktop JavaFX `OperatorApp`** (3 tab dark-mode: Command & Roll-Call · Live SOS Inbox · Full Admin Console; chạy Laptop 2 qua TLS `:9443`).
  3. **Desktop JavaFX `ClientApp`** (thẻ ưu tiên đổi màu theo `CRITICAL`/`WARNING`/`ALL_CLEAR`, tên phòng thật, tự đóng popup khi All-Clear, nút `🆘 SOS`).

### Slide 12 — Thiết bị thật: Zone Beacon trên ESP32-S3 *(30% Tính thực tế)* (8:15–8:55)
- Hình minh họa mô phỏng giao diện Zone Beacon (`zone-beacon-simulator.png`, chú thích rõ không phải ảnh chụp) + 3 thẻ:
  1. **Cùng giao thức EBSP/2.0:** Tự tìm UDP, TLS ghim chứng chỉ (~309–355 ms), lưu bền vững **LittleFS** trước `ACK_RECEIVED`, **tự dò lại mỗi 30 giây khi `AuthFailed`**.
  2. **Tương tác tại chỗ:** Màn hình cảm ứng, 3 LED, còi theo nhịp ưu tiên, nút `ACK_USER` & nút `SOS` giữ 3 giây.
  3. **Kiểm chứng thật (H01–H12):** Đủ CRITICAL/WARNING/INFO, ACK khi mất server, hủy, SOS và multicast Ed25519 (50/50 gói khi tắt IGMP snooping).

### Slide 13 — Ưu điểm nổi bật của dự án *(Trả lời Câu hỏi 3)* (8:55–9:40)
- Bảng so sánh trực diện 3 cột (*App Socket/UDP cơ bản* · *Cloud Push / MQTT Broker* · **AEGIS-EBS**) trên 5 tiêu chí:
  1. **Nền tảng LTM (70%)** — Tự cài đặt đủ Bài 1–9 bằng EBSP/2.0 (không bị broker che khuất).
  2. **Độc lập khi mất Internet** — Vận hành 100% trong LAN, tự phục hồi sau rớt mạng/sập server.
  3. **Xác nhận & Điểm danh** — Tách `ACK_RECEIVED` ≠ `ACK_USER` + điểm danh đích danh theo phòng thật.
  4. **An toàn chiều sâu trên LAN** — TLS pin + Ed25519 + Argon2id + Enroll 1-lần + khóa phiên tức thời.
  5. **Đa nền tảng & Chuẩn mở** — 100% Java + Web 3D + ESP32-S3 C++ + OASIS CAP 1.2 (XSD) + Prometheus.

### Slide 14 — Đánh giá Nền tảng LTM — 70% (Bài 1 đến Bài 9) *(Trả lời Câu hỏi 4A)* (9:40–10:20)
- Bảng ánh xạ gọn Bài 1–9 → Kỹ thuật cốt lõi → Hiện thực & kiểm chứng (dẫn chứng [`COURSE-MAP.md`](COURSE-MAP.md)). Nêu trung thực Bài 4 áp dụng `InetAddress`/`NetworkInterface`, không dùng `URL`/`URLConnection` trên luồng chính.

### Slide 15 — Đánh giá Mức độ hoàn thiện — 30% & Số liệu đo thật *(Trả lời Câu hỏi 4B)* (10:20–11:10)
- 4 thẻ KPI lớn:
  - **`488`** — *test tự động, 0 lỗi (444 Java + 23 Web + 21 Python)*
  - **`177 ms`** — *trung vị `CRITICAL` vượt 10.000 `INFO` (10,9 s)*
  - **`100%`** — *`ACK_RECEIVED` ở tải 100 & 150 client*
  - **`0,50 s`** — *p95 độ trễ tải 150 client (100 client: 0,32 s)*
- 2 thẻ dưới: **Chaos C01–C16 & E3/E5** (`SYNC` 1.000 tin cũ 0,27 s, `kill -9` giữa retry vẫn giao xong) · **CI & Chuẩn công nghiệp** (2/2 job GitHub Actions xanh, OASIS CAP 1.2 XSD, Prometheus `/metrics`, ESP32-S3 PlatformIO build sạch).

### Slide 16 — Hạn chế trung thực & Hướng phát triển *(Trả lời Câu hỏi 4C)* (11:10–11:45)
- 4 thẻ ngắn gọn, thẳng thắn:
  1. **Một server (Single-node):** Crash recovery ≠ HA → *Hướng mở rộng:* Active-passive failover + PostgreSQL.
  2. **Bảo mật mức lab:** Chứng chỉ tự ký, mật khẩu fleet mẫu công khai (thiết bị Enroll mới đã có secret riêng Argon2id 1-lần) → *Hướng mở rộng:* PKI nội bộ/mTLS.
  3. **Phụ thuộc LAN/Multicast:** TTL=1, phụ thuộc IGMP router; benchmark chính đo trên loopback → *Hướng mở rộng:* Đo LAN đa switch thật.
  4. **Nguyên mẫu phần cứng & phạm vi:** Hộp thư ESP32 tối đa 16 tin, chưa OTA; không thay thế thiết bị PCCC chứng nhận.

### Slide 17 — Kết luận & Mời Hội đồng đặt câu hỏi (11:45–12:00)
- Navy Hero slide tổng kết 3 trụ cột:
  - **70% Nền tảng LTM:** Tự xây EBSP/2.0 trên TCP/TLS, phủ trọn Bài 1–9 (kèm UDP, Multicast Ed25519, Serialization filter, RMI).
  - **30% Hoàn thiện & Thực tế:** 100% Java + 4 giao diện theo vai trò + phần cứng ESP32-S3 + 488 test xanh + số đo thật E1–E5.
  - **Tính ứng dụng cao:** Dùng từ vận hành tòa nhà hằng ngày (`WARNING`/`INFO`) tới ứng phó 2 chiều `SOS → Escalate → Roll-Call → Update → All-Clear`.
- Nút cam: **`Em xin mời thầy/cô đặt câu hỏi`**.

### Slide 18 *(Dự phòng)* — Kịch bản & Lệnh Demo 2 Máy + ESP32-S3
- Bảng lệnh thực chiến 1 trang:
  - MacBook (Server + 3D Twin): `./run demo reset && ./run` → mở `http://localhost:5173`
  - Laptop Windows (Operator & Admin): `run.cmd operator-ui auto` (hoặc `<IP-Mac>`)
  - Laptop Windows (Máy trạm phòng 5B): `run.cmd client DEV-A-F05-B-01 auto`
  - ESP32-S3 (Phòng 5A `DEV-A-F05-A-02`): Cắm nguồn cổng COM → tự nối Wi-Fi 2.4 GHz & TLS
  - 4 cảnh demo: `WARNING` (mẫu `POWER_OUTAGE`) → `SOS → Escalate CRITICAL → Roll-Call → Update → All-Clear` → `Retry/SYNC + Java Fleet 20` → `RBAC FORBIDDEN + Enroll + Toggle + ./run rmi + /cap/active + /metrics`
  - Fallback 15 giây: `./run operator-ui 127.0.0.1` & `./run client DEV-A-F05-A-01 127.0.0.1` trên MacBook nếu Wi-Fi trường sập.

---

## 4. Q&A dự kiến (vấn đáp sau 12 phút)

### 4.1. Câu hỏi kiến trúc & giao thức (Blueprint §16 + Command Center v2)

**Q1. Vì sao dùng TCP nếu vẫn cần ACK tầng ứng dụng?**
> TCP ACK chỉ xác nhận byte đã tới buffer OS, không chứng minh nghiệp vụ. `ACK_RECEIVED` chứng minh client **đã lưu bền vững vào hộp thư cục bộ** (`SQLite WAL`/`LittleFS`); `ACK_USER` chứng minh **con người đã bấm xác nhận** tại phòng.

**Q2. Vì sao không dùng MQTT/Firebase (cloud push/broker)?**
> Yêu cầu 70% CMP180 là **tự cài đặt giao thức trên Java Socket**; ngoài ra khi tòa nhà mất Internet do sự cố điện/mạng, cloud push sẽ tê liệt còn AEGIS-EBS vẫn chạy độc lập 100% trong LAN.

**Q3. Retry có bảo đảm exactly-once không?**
> **Không.** Mạng là **at-least-once có giới hạn** (4 lần thử `3s/6s/12s + jitter` rồi `FAILED`), kết hợp khử trùng `(alertId, revision, deviceId)` và tombstone để đạt **effectively-once trên giao diện** (đúng 1 popup).

**Q4. Vì sao multicast chỉ là Advisory Hint?**
> UDP multicast không tin cậy và dễ bị giả mạo trên LAN (RFC 8085). Server ký Ed25519 cho mỗi `ALERT_HINT` (cửa sổ 30 giây), client kiểm chữ ký bằng khóa nhận qua TLS rồi mới `SYNC_REQUEST` tải nội dung chính thức qua TLS.

**Q5. Vì sao bỏ cầu nối Python và gộp hết lệnh Admin/Template lên TLS `:9443`?**
> Xem [`docs/adr/0001-unified-tls-command-plane.md`](../adr/0001-unified-tls-command-plane.md): để demo vận hành **100% bằng Java**, cho phép Laptop 2 chạy `OperatorApp` không cần tệp SQLite cục bộ, và gom toàn bộ xác thực/RBAC/rate-limit/audit vào duy nhất một cổng TLS `:9443`.

**Q6. Vì sao All-Clear là lệnh kép (`ALERT_CANCEL` + `INFO/ALL_CLEAR`) thay vì thêm trạng thái `RESOLVED`?**
> Xem [`docs/adr/0002-all-clear-compound-pattern.md`](../adr/0002-all-clear-compound-pattern.md): giữ tương thích ngược 100% với firmware ESP32-S3 và máy trạng thái DB, tắt còi/đóng popup khẩn cấp ngay nhờ tombstone, đồng thời hiện banner xanh lá tự hết hạn sau 10 phút và khớp chuẩn CAP 1.2 `<responseType>AllClear</responseType>`.

**Q7. Nếu server trung tâm chết thì sao?**
> Nhờ transactional outbox trên SQLite WAL (`TransactionalPublisher` + `RecoveryScanner`), mọi cảnh báo đã commit không bị mất và tự gửi tiếp sau restart (đã đo E3). Tuy nhiên server đơn nút **không phải HA** — nhóm thừa nhận thẳng thắn và nêu lộ trình HA ở Slide 16.

**Q8. Thiết bị tự phát cảnh báo giả bằng nút SOS thì sao?**
> `DEVICE_SOS` **không bao giờ tự broadcast**. Server lấy vị trí từ phiên TLS đã xác thực (không tin payload), khử trùng 30 giây, đẩy vào `SOS Inbox` để **Operator có thẩm quyền** xác minh rồi mới bấm `Escalate`.

### 4.2. Câu hỏi bảo mật & hiệu năng

- **TLS self-signed vs CA công cộng:** Phù hợp mạng LAN cô lập nhờ truststore pinning (chặn rogue server); production thay bằng PKI nội bộ/mTLS.
- **Argon2id:** Demo dùng 16 MiB (injectable để nâng ≥19 MiB theo OWASP RFC 9106); kiểm rate-limit theo IP **trước** Argon2id để chống đốt CPU; `Device Enrollment` sinh secret ngẫu nhiên Argon2id trả về **đúng 1 lần**.
- **Slow client:** `BoundedWriterQueue` 256/phiên — khung ưu tiên cao đẩy khung thấp (`EVICTED_LOWER`), client quá chậm bị ngắt (`SLOW_CLIENT_DISCONNECT`), không làm kẹt client khác.
- **Đo độ trễ:** Dùng đồng hồ monotonic phía server, tách riêng timeout/FAILED; số liệu thật E1 (`CRITICAL` 176,5 ms vs `INFO` 10,9 s), E2 (150 client p95 432–505 ms), E5 (`SYNC` 0,27 s) lưu trong `docs/evidence/core/` và `docs/evidence/benchmark/`.

---

## 5. Tài liệu tham khảo & đối chiếu nhanh

1. [`docs/report/PRESENTATION-BRIEF.md`](PRESENTATION-BRIEF.md) — Hồ sơ thuyết trình chi tiết theo 4 câu hỏi giảng viên.
2. [`docs/guides/DEMO-DEFENSE-2MACHINES.md`](../guides/DEMO-DEFENSE-2MACHINES.md) — Sổ tay thao tác demo 2 máy + ESP32-S3.
3. [`docs/report/COURSE-MAP.md`](COURSE-MAP.md) · [`docs/report/DEFENSE-QA.md`](DEFENSE-QA.md) · [`docs/report/BAO-CAO.md`](BAO-CAO.md).
4. [`GLOSSARY.md`](../../GLOSSARY.md) · [`docs/adr/`](../adr/) · [`docs/design/PROTOCOL.md`](../design/PROTOCOL.md) · [`docs/design/SECURITY.md`](../design/SECURITY.md).
