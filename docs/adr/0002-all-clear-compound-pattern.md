# Hiện thực thao tác All-Clear theo mẫu lệnh kép thay vì thêm trạng thái mới

*Bổ sung tiếp nối bộ quyết định nền tảng ADR-001..ADR-008 trong [`docs/design/ADR.md`](../design/ADR.md); kết hợp với chuỗi tin cậy & XML-DSig trong [`0003`](0003-tier2-ha-hybrid-trust-audit.md).*

Thao tác **All-Clear** ("Báo an toàn" một chạm sau sự cố khẩn cấp) được hiện thực ở phía điều hành (`OperatorSession.sendAllClear` và `WebBridgeServer` `/api/all-clear`) như một **tổ hợp hai lệnh EBSP/2.0 đã tồn tại**: (1) gửi `ALERT_CANCEL` để tạo tombstone chấm dứt ngay **Alert** khẩn cấp đang hiệu lực, sau đó (2) gửi `ALERT_PUBLISH` mức `INFO` với `category="ALL_CLEAR"` và thời hạn tự hết hạn 10 phút, được `CapXml` ánh xạ chuẩn sang thẻ `<responseType>AllClear</responseType>` của OASIS CAP 1.2 (ký **W3C Enveloped XML-DSig `RSA-SHA256`**, hợp lệ `CAP-v1.2.xsd`). Chúng tôi cố ý không thêm trạng thái `RESOLVED` mới vào bảng `alerts` và không thêm frame `ALL_CLEAR_PUSH` mới vào giao thức đường truyền.

## Considered Options

- **Thêm trạng thái `RESOLVED` và frame `ALL_CLEAR_PUSH` vào EBSP/2.0:** Đòi hỏi sửa schema SQLite/PostgreSQL (26 bảng), máy trạng thái giao nhận (`DeliveryRepo` rank guard), client JavaFX và đặc biệt phải sửa & nạp lại firmware C++ trên ESP32-S3, làm tăng nguy cơ lệch trạng thái khi thiết bị reconnect/SYNC.
- **Chỉ dùng `ALERT_CANCEL` (tắt báo động im lặng):** Dừng còi và đóng popup được, nhưng người trong tòa nhà không nhận được thông báo tường minh rằng khu vực đã an toàn để quay lại làm việc (dễ hiểu nhầm là mất mạng hoặc lỗi thiết bị).
- **Mẫu lệnh kép `ALERT_CANCEL` + `ALERT_PUBLISH(INFO, ALL_CLEAR, 10m)` (đã chọn):** Tận dụng trọn vẹn cơ chế tombstone hiện có để cắt ngay còi/popup khẩn cấp trên mọi client lẫn ESP32 đang hoạt động, đồng thời phát ngay một bản tin xanh lá rõ ràng tự dọn sạch sau 10 phút.

## Consequences

- **Tích cực:** Tương thích ngược 100% với firmware ESP32-S3 và mọi client EBSP/2.0 sẵn có (không đổi wire framing hay schema DB); tương thích chuẩn OASIS CAP 1.2 XSD qua `<responseType>AllClear</responseType>`.
- **Tích cực:** Khi một thiết bị offline kết nối lại sau 15 phút, tombstone chặn không cho bản tin cháy cũ hồi sinh, còn bản tin `ALL_CLEAR` đã hết hạn tự nhiên nên không làm phiền lại.
- **Đánh đổi:** Gồm hai lệnh TLS nối tiếp nhau thay vì một transaction duy nhất — nếu kết nối điều hành đứt đúng giữa hai bước, bản tin khẩn cấp đã được hủy an toàn (fail-safe) và điều hành viên có thể phát lại bản tin `ALL_CLEAR` từ mẫu SOP sẵn có.
