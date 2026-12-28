# Mô hình Facility Report hai chiều trên EBSP/2.0 mở rộng và chuỗi kiểm toán Audit Hash-Chain (giữ nguyên 26 bảng)

*Bổ sung tiếp nối bộ quyết định kiến trúc [`0001`](0001-unified-tls-command-plane.md)–[`0004`](0004-flutter-native-client-over-ebsp-tls.md).*

Để phân tách báo khẩn sinh mạng (**SOS Report**) khỏi báo cáo sự cố vận hành (**Facility Report**: mất mạng, mất điện, cúp/rò nước, hỏng máy) kèm vòng đời xử lý hai chiều (`OPEN → ACKNOWLEDGED → IN_PROGRESS → RESOLVED` / `ESCALATED`) mà **không phá vỡ bất biến đúng 26 bảng DB** (`db/001..004` SQLite == `db/pg/001..004` PostgreSQL) và **không ảnh hưởng firmware ESP32-S3**, chúng tôi mở rộng tương thích ngược EBSP/2.0 (`version == 2`): tái dùng `DEVICE_SOS` với các trường payload tùy chọn (`reportType`, `category`, `affectedFloor`, `affectedZone`, `affectedAsset`), bổ sung 3 lệnh additive (`REPORT_LIST`, `REPORT_STATUS_UPDATE`, `REPORT_UPDATE`), và lưu bền toàn bộ báo cáo lẫn lịch sử chuyển trạng thái dưới dạng sự kiện có cấu trúc trong bảng `audit_events` sẵn có. Vị trí của **Device** gửi luôn lấy cứng từ phiên TLS đã xác thực (chống giả mạo), còn khu vực/thiết bị bị ảnh hưởng là trường riêng để nhân viên có thể báo hộ phòng hoặc máy đang mất mạng.

## Considered Options

- **Tạo bảng DB thứ 27 (`facility_reports`) và migration `005`:** Dễ truy vấn trực tiếp hơn, nhưng phá vỡ cam kết kiến trúc "đúng 26 bảng" xuyên suốt `ERD.md`, `Agents.md`, `MigrationRunner` và bộ test kiểm tra số bảng trên cả SQLite lẫn PostgreSQL 18.3.
- **Nhồi `Facility Report` vào bảng `incidents` hiện có:** Cột `incidents.opened_by` mang khóa ngoại `NOT NULL` trỏ tới `users.id`, trong khi **Device** định danh trong bảng `devices.id`; việc mượn user giả làm mờ ranh giới trách nhiệm trong **Audit Trail**.
- **Không thêm enum `MessageType`, gộp vào `ADMIN_QUERY` và `DEVICE_SOS` thuần:** Trộn lẫn dữ liệu vận hành vào lệnh chỉ dành cho `SYSTEM_ADMIN` (chặn `SECURITY_OPERATOR` và `FLOOR_MANAGER` xử lý báo cáo tầng mình) và không đẩy được cập nhật trạng thái trực tiếp về **Device**.
- **Mở rộng additive EBSP/2.0 (`REPORT_LIST` / `REPORT_STATUS_UPDATE` / `REPORT_UPDATE`) + tái tạo trạng thái từ `audit_events` (đã chọn):** Giữ nguyên đúng 26 bảng trên cả SQLite WAL lẫn PostgreSQL 18.3, tự động thừa hưởng bảo vệ **SHA-256 Audit Hash-Chain** và nhân bản **Active-Standby HA**, áp đúng **ScopedRBAC** (`FLOOR_MANAGER` chỉ thấy/xử lý báo cáo có phòng gửi hoặc phòng bị ảnh hưởng thuộc tầng mình), và đồng bộ danh sách `facilityReports[]` lên cả **Web 3D Digital Twin**.

## Consequences

- **Tích cực:** 100% tương thích ngược với firmware C++ trên **ESP32-S3 (`Zone Beacon`)** (gửi `DEVICE_SOS` cũ tự động mang `reportType="SOS"`) và toàn bộ 695 test hiện tại.
- **Tích cực:** Mọi báo cáo sự cố vận hành và thao tác tiếp nhận/xử lý/nâng cấp của **Operator** đều được niêm phong chống sửa đổi trong chuỗi băm SHA-256 (`./run verify-audit`) mà không cần bảng phụ; hỗ trợ hàng đợi ngoại tuyến phía client khi chính máy gửi đang mất mạng.
- **Đánh đổi:** Server cần tái dựng phép chiếu trạng thái hiện tại của `Facility Report` từ các dòng `audit_events` (kết hợp bộ nhớ đệm trong `StatusFeedService` với giới hạn ngân sách khung `<= 50 KiB` trên `REPORT_LIST` và thời gian lưu trữ dài hơn cửa sổ 30 phút của `SOS Report`).
