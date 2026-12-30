# AEGIS-EBS — Dàn ý Slide Bảo vệ Đồ án (Ngắn gọn · 10 Slide Chính + 2 Phụ lục Q&A)

**Học phần:** CMP180 — Lập trình mạng máy tính (HUTECH) · **GVHD:** ThS. Nguyễn Văn Cẩn  
**Đề tài:** *Xây dựng hệ thống server phát thông báo khẩn cấp đến nhiều client trong mạng, hỗ trợ mức độ ưu tiên, xác nhận đã nhận, gửi lại khi thất bại, ghi nhật ký và phân quyền người được phép phát thông báo.*  
**Nhóm AEGIS-EBS (SE 2023–2027):** Nguyễn Ngọc Tình (2380614851) · Bùi Thanh Long Ẩn (2380600103) · Nguyễn Hoàng Tùng (2380602485) · Võ Thành Đông (2380600518)  
**Tệp trình chiếu đồng bộ 1:1:** [`docs/report/SLIDES.pptx`](SLIDES.pptx) (sinh bởi [`scripts/build-slides-pptx.py`](../../scripts/build-slides-pptx.py))

> **Nguyên tắc thiết kế bộ slide:** Ít chữ, đi thẳng trọng tâm, mỗi thẻ chỉ giữ ý chính ngắn gọn; toàn bộ lời thuyết trình nằm sẵn trong **Speaker Notes** của từng slide để màn chiếu thoáng, dễ đọc.  
> ⚠️ **SIMULATION / TRAINING ONLY.** Mọi số liệu đều đo thật từ mã nguồn & phần cứng thực tế (`815` test PASS = `658` Java · `64` Flutter · `68` Web 3D · `25` Python · `12/12` HW ESP32-S3 `v2.3.1`).

---

## Lộ trình Trình bày Chuẩn (12–14 phút)

- **Phần 1 — Trình chiếu 10 Slide chính (5–6 phút, đi thẳng theo thứ tự 1 → 10):**
  1. **Slide 1 — Trang bìa:** Giới thiệu AEGIS-EBS, 3 chỉ số nổi bật (`9/9 CMP180`, `815 Test PASS`, `100% LAN Offline`) & ảnh 3D Digital Twin thật.
  2. **Slide 2 — Bài toán & 6 Yêu cầu Đề tài:** Đối chiếu 1-đối-1 cả 6 yêu cầu cốt lõi trong tên đề tài.
  3. **Slide 3 — Mô hình Kiến trúc Hệ thống *(Trụ cột 1)*:** Sơ đồ 3 khối `Điều hành (Mac + 3D Twin)` ⇄ `Server Java 24 (9 cổng + 26 bảng)` ⇄ `Thiết bị thật (Windows · Android · Web đa tab · ESP32-S3)`.
  4. **Slide 4 — Giao thức EBSP/2.0 & Luồng Truyền tin *(70% LTM)*:** Cấu trúc khung `4B Length + JSON <= 64 KiB`, luồng 5 bước (`TLS 1.3 → RBAC → Outbox SHA-256 → 4-Shard Priority Fanout → ACK 2 tầng/Retry`) và cơ chế `SYNC`.
  5. **Slide 5 — Phủ trọn 9/9 Bài Giáo trình CMP180 *(70% LTM)*:** Bảng ánh xạ gọn Bài 1–9 sang mã nguồn, cổng mạng và bộ kiểm thử.
  6. **Slide 6 — Tính Thực tế & Phần cứng ESP32-S3 *(Trụ cột 2)*:**
     - **Cảm biến KY-026 (Lửa) & MQ-2 (Gas):** Xác minh **5s** → Chờ Admin **10s** (hoặc **0s Phát ngay**) → Tự phát **`CRITICAL`** (bấm Hủy nếu báo giả).
     - **Nút `SOS` vật lý giữ 3 giây (`v2.3.1`):** Phát tức thì (**0s**) **`Sơ tán khẩn cấp toàn tòa nhà`** (không nêu lý do cụ thể) → **chỉ xanh lại khi phòng Admin bấm Báo xanh (`All-Clear`)**.
     - Tính năng vận hành: đa OS, **12 mẫu phát nhanh 4 cấp**, chỉ gửi máy ONLINE, báo cáo 2 chiều, Reset DB realtime, test 9 linh kiện ESP32 từ xa, biên bản HTML/CSV.
  7. **Slide 7 — Phân quyền RBAC, Bảo mật & Nhật ký SHA-256:** 3 vai trò (`floor7` / `secops` / `admin`), thu hồi socket `3,5 ms`, tab **Nhật ký 1.000 dòng tô màu** + chuỗi băm `SHA-256` & `./run demo tamper-check`.
  8. **Slide 8 — So sánh Ưu điểm Nổi bật *(Trụ cột 3)*:** Bảng 5 tiêu chí so sánh *Socket/UDP cơ bản* vs *Cloud Push/MQTT* vs **AEGIS-EBS**.
  9. **Slide 9 — Kết quả Kiểm chứng, Hạn chế & Hướng Phát triển *(Trụ cột 4)*:** 4 thẻ KPI (`815 PASS`, `500/500 ACK`, `176,5 ms` ưu tiên E1, `1,99s / 3,63s` HA) + 3 hạn chế trung thực & hướng mở rộng.
  10. **Slide 10 — Kịch bản Demo Trực tiếp & Kết luận:** Lộ trình 6 bước demo sống trên 4 thiết bị thật (MacBook · Windows · Android · ESP32-S3) và chuyển thẳng sang Demo.

- **Phần 2 — Demo Sống trên Thiết bị Thật (6–7 phút):**
  1. Tổng quan 4 thiết bị online + 3D Digital Twin.
  2. Phân quyền RBAC 3 vai trò (`floor7` bị chặn T5 → `secops` phát toàn tòa → `admin` toàn quyền).
  3. 4 mức độ ưu tiên (`INFO → WARNING → EMERGENCY → CRITICAL` bằng 12 mẫu nhanh).
  4. Xác nhận 2 tầng (`Roll-Call` `0/3 → 3/3`), `All-Clear`, xuất biên bản & thử tắt mạng Retry / `SYNC`.
  5. Tab **Nhật ký 1.000 dòng tô màu** & bấm **Kiểm tra toàn vẹn SHA-256**.
  6. Phần cứng thật **ESP32-S3**: hơ lửa/gas (`5s → 10s`) và **giữ nút SOS 3 giây** phát sơ tán toàn tòa → Admin bấm **Báo xanh (`All-Clear`)**.

- **Phụ lục Q&A (2 Slide — chỉ mở khi Hội đồng hỏi sâu):**
  - **Slide 11 — Active-Standby HA (`:9448`) & Đánh đổi Multicast (Bài 8):** Cơ chế `VACUUM INTO`, `haEpoch`, đo sống `kill -9` (`1,99 s` / `3,63 s`) và bảng đo E2E Multicast (`239.10.10.10:9998`).
  - **Slide 12 — Biên bản Hậu kiểm & 5 Lệnh Kiểm chứng Nhanh:** Ảnh thật Biên bản HTML/PDF và 5 lệnh kiểm chứng tại chỗ (`./run demo tamper-check`, `./run verify-audit`, `./run rmi`, `./run archive`, `python3 scripts/core_experiments.py e1`).
