# AEGIS-EBS — Dàn ý Slide Bảo vệ Đồ án (Light Editorial · 10 Slide Chính + 2 Phụ lục Q&A)

**Đề tài:** *Xây dựng hệ thống server phát thông báo khẩn cấp đến nhiều client trong mạng, hỗ trợ mức độ ưu tiên, xác nhận đã nhận, gửi lại khi thất bại, ghi nhật ký và phân quyền người được phép phát thông báo.*  
**GVHD:** ThS. Nguyễn Văn Cẩn · **Nhóm AEGIS-EBS (HUTECH):** Nguyễn Ngọc Tình (2380614851) · Bùi Thanh Long Ẩn (2380600103) · Nguyễn Hoàng Tùng (2380602485) · Võ Thành Đông (2380600518)  
**Tệp trình chiếu đồng bộ 1:1:** [`docs/report/SLIDES.pptx`](SLIDES.pptx) (sinh bởi [`scripts/build-slides-pptx.py`](../../scripts/build-slides-pptx.py))

> **Phong cách thiết kế:** Giao diện **Light Editorial độ tương phản cao** (`#F8FAFC` / `#FFFFFF` + chữ `#0F172A`, điểm nhấn Ocean Blue `#0369A1` & Teal `#0F766E`), dễ đọc trên máy chiếu lớp học, mật độ chữ thấp, toàn bộ lời thuyết trình nằm trong **Speaker Notes** của từng slide.  
> **SIMULATION / TRAINING ONLY.** Mọi số liệu đo thật tại `HEAD 5e66b29`: **`836` test tự động PASS** (`658` Java · `85` Web 3D · `64` Flutter · `29` Python) + **`12/12` phần cứng thật ESP32-S3 `v2.3.1`**.

---

## Lộ trình Trình bày (10 Slide Chính + Demo Sống)

### Phần 1 — 10 Slide Trọng tâm (5–6 phút, theo thứ tự 1 → 10)

1. **Slide 1 — Trang bìa:** Giới thiệu **AEGIS-EBS** (*Hệ thống Phát Thông báo Khẩn cấp & Điều hành An toàn Tòa nhà*), 3 chỉ số nổi bật (`836 Test PASS`, `100% LAN Offline + HA`, `40 + 1 Phòng & ESP32-S3`), thông tin nhóm & ảnh chụp ban ngày thật của **Web 3D Digital Twin**.
2. **Slide 2 — Mô hình Kiến trúc Hệ thống *(Client–Server Hybrid)*:** Sơ đồ 3 lớp `Điều hành (MacBook NOC + 3D Twin + Web NOC & Biên bản)` ⇄ `Máy chủ Lõi Java 24 (9 cổng mạng gồm TLS :9443 / WS :9444 / WebBridge :9445 / HA :9448, Virtual Threads, 4-Shard Fanout, CSDL Hybrid 26 bảng SQLite WAL / PostgreSQL 18.3 + HikariCP)` ⇄ `Thiết bị thật (40 phòng Windows/Android/Chrome đa tab + 1 ESP32-S3)`.
3. **Slide 3 — Giao thức EBSP/2.0 & Chuẩn Kỹ thuật Mạng:** Cấu trúc khung nhị phân `4-byte Big-Endian Length + UTF-8 JSON <= 64 KiB` (`Admin <= 50 KiB`), luồng xử lý 5 giai đoạn (`TLS 1.3/mTLS → Wire RBAC → Outbox + SHA-256 → 4-Shard PriorityScheduler → ACK/Retry/SYNC`), cùng các chuẩn kỹ thuật tích hợp (`Internal Root CA`, `OWASP Argon2id 19 MiB`, `CAP 1.2 XML-DSig`, `WebSocket status/1 & /device`, `UDP Discovery + Nonce`, `Ed25519 Multicast Hint`, `JEP 290`, lưu offline `SQLite / IndexedDB / LittleFS`).
4. **Slide 4 — Chức năng Cốt lõi & Tính năng Vận hành Thực tế:** Đáp ứng trọn vẹn **6/6 yêu cầu đề tài** kèm tính năng thực tế:
   - `01` Phát đa client mặc định **chỉ nhắm máy đang ONLINE** (`targetOnlineOnly=true`), hỗ trợ Win32 single-instance mutex, Android, Web đa tab & ESP32.
   - `02` **4 mức ưu tiên** (`CRITICAL > EMERGENCY > WARNING > INFO`) + **12 mẫu phát nhanh** (3 mẫu/cấp tự điền `{scope}`), cắt mặt `10.000` tin `INFO` trong `176,5 ms`.
   - `03` **ACK 2 tầng** (`ACK_RECEIVED` ≠ `ACK_USER`) + bảng điểm danh **Roll-Call** + xuất **Biên bản Hậu kiểm HTML/PDF & CSV** có dấu `SHA-256`.
   - `04` **Retry `3s → 6s → 12s → FAILED`**, phục hồi **Reconnect `SYNC`** (`0,27 s`) + tombstone & **Server-authoritative DB Reset Sync** (`fullReset` xóa sạch lịch sử máy trạm tức thời).
   - `05` **Tab Nhật ký riêng 1.000 dòng tô màu** diễn giải tiếng Việt rõ nghĩa + nút **Verify `SHA-256`** trực tiếp.
   - `06` **Phân quyền RBAC 3 vai trò** tầng wire + báo cáo sự cố 2 chiều nhân viên ↔ NOC.
5. **Slide 5 — Phần cứng IoT ESP32-S3 (`v2.3.1`): Cảm biến & SOS 3 Giây:**
   - **Luồng 1 — Cảm biến Lửa `KY-026` & Khí Gas `MQ-2`:** Xác minh liên tục **≥ 5 giây** lọc báo giả → gửi Admin đếm ngược **10 giây** (hoặc chế độ **`0s` Phát ngay**) → bấm **Hủy (Báo giả)** chuyển xanh `3s` rồi về `IDLE`, hoặc hết `10s`/offline `12,5s` tự phát **`CRITICAL`** (Lửa → Toàn tòa, Gas → Tầng 5).
   - **Luồng 2 — Nút `SOS` vật lý giữ 3 giây (`v2.3.1`):** Phát tức thì (**`0s`**) lệnh **Sơ tán Toàn tòa nhà** (không nêu lý do cụ thể); bấm ACK tại chỗ chỉ tắt còi cục bộ, **đèn LED và màn hình TFT giữ ĐỎ — CHỈ chuyển xanh lại khi Admin bấm `Báo xanh (All-Clear)`**.
   - **Tự kiểm tra 9 linh kiện từ xa (`DEVICE_HW_TEST`):** Chạy `ALL` 7 bước (`2,84 s`), bảo vệ bất biến **Alert-Preempt** (`HTTP 409`), LittleFS lưu `15` tin offline (`3,26 s`), build gọn nhẹ (**RAM `18,3%` (`59.996 B`) · Flash `22,8%` (`1,43 MiB`)**).
6. **Slide 6 — Phân quyền RBAC 3 Vai trò & Nhật ký Chống Giả mạo:** Ma trận phân quyền `floor7` / `secops` / `admin`, thu hồi socket TLS trong **`3,5 ms`**, `OWASP Argon2id (19 MiB)`, cấp secret 1 lần kèm mã QR, cùng sơ đồ chuỗi băm **`SHA-256` append-only** và tab Nhật ký `1.000` dòng tô màu.
7. **Slide 7 — Kết quả Kiểm chứng Thực nghiệm:** 4 chỉ số đo thật (**`836` Test PASS**, **`500/500` ACK 100% / `32,79 ms` publish**, **`176,5 ms` CRITICAL vượt `10.000` INFO**, **`1,99 s` / `3,63 s` HA Failover `kill -9`**) + bảng độ phủ test và bảng độ trễ/độ bền thực tế từ `docs/evidence/`.
8. **Slide 8 — Ưu điểm | Nhược điểm & Hạn chế Trung thực:** Đối chiếu 2 cột rõ ràng giữa **4 Ưu điểm nổi bật** (100% LAN Offline Zero-Cloud · Bảo mật & HA đầu-cuối · Khép kín phần mềm ↔ ESP32-S3 thật · Vận hành thực tiễn) và **4 Nhược điểm / Hạn chế trung thực** (cửa sổ RPO ngắn ở Edge SQLite HA — đã có PostgreSQL 18.3 khắc phục · đánh đổi Multicast `+59,5%` byte ở phạm vi `10%` · nguyên mẫu 1 bo mạch nạp USB chưa có OTA ký số · phạm vi mô phỏng học thuật `SIMULATION / TRAINING ONLY`).
9. **Slide 9 — So sánh Giải pháp & Lộ trình Phát triển:** Bảng so sánh 5 tiêu chí (*Socket/UDP cơ bản* vs *Cloud Push/MQTT* vs **AEGIS-EBS**) và 4 hướng phát triển tiếp theo (*OTA Firmware ký số · Đa tòa nhà Federation · PKI tự gia hạn ACME/OCSP · Chuẩn công nghiệp RS-485/BACnet*).
10. **Slide 10 — Lộ trình Demo Trực tiếp (4 Thiết bị Thật) & Kết luận:** 6 bước demo trực tiếp trên MacBook (Server + NOC + 3D Twin), Windows PC, Android Phone và mạch ESP32-S3 `v2.3.1`, kết thúc chuyển thẳng sang phần trình diễn.

---

### Phần 2 — Phụ lục Q&A (2 Slide dự phòng khi Hội đồng hỏi sâu)

- **Slide 11 — Active-Standby HA (`:9448`) & Benchmark Multicast (`239.10.10.10:9998`):** Cơ chế `VACUUM INTO`, `haEpoch`, `pg_try_advisory_lock`, ảnh thật Standby thăng cấp Primary sau `kill -9` (`1,99 s` / `2,39 s` mTLS / `3,63 s` ESP32) và bảng đo thực nghiệm đánh đổi lưu lượng Multicast (`TCP_SCOPED` `200 / 102.762 B` vs `Multicast Scoped 10%` `500 / 163.901 B` vs `Multicast Full 100%` `3.300 / 1.134.238 B`).
- **Slide 12 — Biên bản Hậu kiểm & 5 Lệnh Kiểm chứng Nhanh:** Ảnh thật Biên bản Hậu kiểm HTML/PDF kèm con dấu `SHA-256 VALID` và 5 lệnh CLI kiểm chứng tức thì (`./run demo tamper-check`, `./run verify-audit`, `./run rmi`, `./run archive`, `python3 scripts/core_experiments.py e1`).
