# AEGIS-EBS — Bộ Slide Cốt lõi Ngắn gọn (`SLIDES-CORE.pptx`)

> **Bản rút gọn chuyên dùng để thuyết trình (~3,5 – 4 phút + Demo sống):** Chỉ giữ những phần cốt lõi, thực tế nhất mà bạn đang trực tiếp vận hành & demo — **dễ nói, dễ nhớ, không nhồi thuật ngữ khó**.  
> *(Bản đầy đủ 12 slide kỹ thuật chuyên sâu vẫn được giữ nguyên tại [`SLIDES.pptx`](SLIDES.pptx) để dùng khi Hội đồng hỏi sâu.)*

---

## Tóm tắt 8 Slide & Gợi ý Lời nói Nhanh

| Slide | Chủ đề | Ý chính cần nói (~30s/slide) |
|---|---|---|
| **1** | **Trang bìa (`AEGIS-EBS`)** | Giới thiệu tên đề tài (*AEGIS* = tấm khiên bảo vệ, *EBS* = hệ thống phát thông báo khẩn cấp), chạy 100% LAN nội bộ trên 4 thiết bị thật, gắn nhãn mô phỏng học thuật. |
| **2** | **Bài toán & Mục tiêu** | 3 vấn đề thực tế (mất Internet → Cloud tê liệt; không biết ai đã đọc; dễ báo giả/phát nhầm) → Mục tiêu xây hệ thống LAN nội bộ đáp ứng đủ 6 yêu cầu đề tài. |
| **3** | **Mô hình Kiến trúc** | 3 khối rõ ràng: **Trung tâm Điều hành (MacBook + 3D Twin)** ⇄ **Máy chủ Java trung tâm (ưu tiên, Retry, RBAC, SQLite)** ⇄ **40 phòng thật (Windows, Android, Web, ESP32-S3)**. |
| **4** | **Giao thức & Truyền tin** | Kênh chính **TCP + TLS 1.3 (`:9443`)** tự đóng khung **EBSP/2.0 (`4 byte độ dài + JSON`)** chống dính/tách gói; luồng 4 bước an toàn; phụ trợ **WebSocket (`:9444`)** và **UDP tìm LAN (`:9999`)**. |
| **5** | **6 Chức năng Cốt lõi** | Đúng 6 yêu cầu đề bài: Phát đa máy online · 4 mức ưu tiên (12 mẫu nhanh) · ACK 2 tầng + Roll-Call · Tự gửi lại `3s→6s→12s` & `SYNC` · Tab Nhật ký 1.000 dòng tô màu SHA-256 · Phân quyền 3 vai trò. |
| **6** | **Phần cứng ESP32-S3** | **Luồng 1:** Cảm biến lửa KY-026 & khí gas MQ-2 duy trì `5s` → chờ Admin `10s` (hoặc `0s`) → Hủy hoặc tự phát `CRITICAL`. **Luồng 2:** Giữ nút `SOS 3s` → phát sơ tán toàn tòa, khóa đỏ cho tới khi Admin **Báo xanh (All-Clear)**. |
| **7** | **Ưu điểm \| Nhược điểm** | **Ưu:** 100% LAN không cần Internet · Tin cậy & bảo mật đầu-cuối · Khép kín phần mềm + phần cứng thật. **Hạn chế:** Mới 1 mạch nạp USB · Phạm vi 1 mạng LAN · Mức mô phỏng học thuật → Hướng phát triển OTA & đa tòa nhà. |
| **8** | **Demo Trực tiếp & Cảm ơn** | Chốt 6 bước demo trên 4 thiết bị thật (**MacBook · Windows · Android · ESP32-S3**) và mời Hội đồng xem demo. |

*(Mỗi slide trong [`SLIDES-CORE.pptx`](SLIDES-CORE.pptx) đã nhúng sẵn lời thuyết trình mẫu trong mục **Presenter Notes / Speaker Notes**.)*
