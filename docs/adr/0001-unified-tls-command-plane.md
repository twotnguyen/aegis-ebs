# Hợp nhất toàn bộ lệnh Operator & Admin lên một kênh TLS EBSP/2.0 duy nhất

*Bổ sung tiếp nối bộ quyết định nền tảng ADR-001..ADR-008 trong [`docs/design/ADR.md`](../design/ADR.md).*

Mọi thao tác đọc và ghi của **Operator** lẫn **System Administrator** — từ cả ứng dụng desktop JavaFX `OperatorApp` (chạy trên máy thứ hai qua LAN) lẫn bảng điều khiển Web Command Center (chạy qua cầu nối loopback `WebBridgeServer` tích hợp trong server Java) — đều đi qua duy nhất một cổng **EBSP/2.0 over TLS (`:9443`)** bằng năm lệnh mở rộng tương thích ngược (`TEMPLATE_LIST`, `ADMIN_QUERY`, `ADMIN_DEVICE_ENROLL`, `ADMIN_DEVICE_TOGGLE`, `ADMIN_USER_TOGGLE`). Quyết định này loại bỏ hoàn toàn tiến trình cầu nối Python khỏi luồng chạy demo `./run` và xóa bỏ nhu cầu đọc trực tiếp tệp SQLite từ giao diện người dùng.

## Considered Options

- **Giữ cầu nối HTTP viết bằng Python đọc trực tiếp SQLite (`scripts/web-operator-bridge.py`):** Đã dùng ở giai đoạn trước và nay bỏ khỏi `./run`, vì (1) tạo lệ thuộc Python ở runtime demo dù trọng tâm đồ án là Java Socket, (2) không phục vụ được `OperatorApp` chạy từ laptop thứ hai do tệp SQLite chỉ nằm cục bộ trên máy server, và (3) bỏ qua tầng kiểm quyền phiên TLS tập trung của server khi đọc bảng quản trị.
- **Mở REST API HTTP quản trị có xác thực JWT/Session ra LAN trên cổng `:9447`:** Yêu cầu xây thêm một tầng xác thực, kiểm soát RBAC và TLS thứ hai song song với `TlsGateway`, phá vỡ nguyên tắc một giao thức tự cài đặt duy nhất của đồ án CMP180.
- **Hợp nhất lên EBSP/2.0 over TLS (`:9443`) + cầu nối loopback Java (`127.0.0.1:9445`) cho trình duyệt (đã chọn):** Giữ 100% logic xác thực, rate-limit, RBAC theo phạm vi, khóa tài khoản tức thời và audit trong đúng một `MessageRouter` phía server; `OperatorApp` kết nối thẳng TLS từ bất kỳ máy nào trong LAN (kể cả `--host auto`), còn trình duyệt web đi qua `WebBridgeServer` loopback gọi lại chính `:9443` bằng chứng chỉ ghim (pinned TLS).

## Consequences

- **Tích cực:** Demo vận hành 100% bằng Java từ Server đến cả hai đầu Client (`OperatorApp`, `ClientApp`) và Web Bridge; các cổng phụ (`:9444` WS, `:9445` Web Bridge, `:9446` RMI, `:9447` HTTP CAP/Metrics) giữ nguyên nguyên tắc chỉ nghe loopback, bề mặt tấn công LAN thu gọn về đúng một cổng TLS `:9443`.
- **Tích cực:** Mọi dữ liệu trả về qua `ADMIN_QUERY` được lọc bỏ hoàn toàn `password_hash`/`credential_hash` ngay tại `ServerStore`, bảo đảm không rò rỉ băm mật khẩu ra wire.
- **Đánh đổi:** Thêm 5 enum vào `MessageType` (tương thích ngược hoàn toàn với `version == 2`, client/firmware cũ không bị ảnh hưởng); giao diện trình duyệt vẫn cần `WebBridgeServer` loopback vì trình duyệt không mở raw TCP/TLS socket trực tiếp được.
