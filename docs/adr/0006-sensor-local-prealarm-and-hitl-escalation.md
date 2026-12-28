# Báo động cục bộ tại chỗ (Local Pre-Alarm) và nâng cấp có con người xác minh cho cảm biến KY-026 / MQ-2

*Bổ sung tiếp nối bộ quyết định kiến trúc [`0001`](0001-unified-tls-command-plane.md)–[`0005`](0005-facility-report-over-ebsp-and-audit-chain.md).*

Khi bổ sung cảm biến lửa (`KY-026`) và cảm biến khí/khói (`MQ-2`) lên **Zone Beacon** (ESP32-S3), chúng tôi quyết định tách phản ứng thành hai lớp thay vì cho cảm biến tự phát **Alert** toàn tòa nhà: ngay khi cảm biến vượt ngưỡng duy trì (`KY-026` `GPIO 14` `INPUT_PULLUP` ở mức `LOW` liên tục `>= 800 ms`; `MQ-2` `GPIO 1` vượt nền tự hiệu chuẩn 15 giây đầu `>= +350 mV` liên tục `>= 1500 ms` với điều kiện nền `>= 80 mV`), **Zone Beacon** lập tức kích hoạt **Local Pre-Alarm** ngay tại phòng (còi + LED đỏ nháy nhanh + khung cảnh báo trên màn hình TFT, cho phép người tại chỗ nhấn/chạm ACK để tắt còi cục bộ) **đồng thời** gửi `DEVICE_SOS` (`reportType="SOS"`, `kind="SENSOR_FIRE"` hoặc `"SENSOR_GAS"`, kèm số đo thực tế và cooldown 60 giây riêng từng cảm biến) qua phiên TLS `:9443` về trung tâm chỉ huy để **Operator** xác minh và bấm **1 chạm `Escalation`** phát **Alert** chính thức sang các **Device** khác.

## Considered Options

- **Cho cảm biến trên Zone Beacon tự phát `ALERT_PUBLISH` mức `CRITICAL` ra toàn tầng hoặc toàn tòa nhà (Auto-Broadcast):** Phá vỡ bất biến phân quyền RBAC trên đường truyền (**Device** không bao giờ có quyền phát **Alert** — `MessageRouter` luôn từ chối bằng `FORBIDDEN`), đồng thời tạo rủi ro báo động giả diện rộng do bật lửa thử nghiệm, khói bếp, hơi cồn hoặc nhiễu dây nối làm hoảng loạn và chai lì cảnh báo.
- **Chỉ gửi `DEVICE_SOS` im lặng lên trung tâm chỉ huy, không bật đèn–còi tại chỗ:** Tránh phát nhầm sang các phòng khác, nhưng nếu trực ban phản ứng chậm vài chục giây hoặc Wi-Fi/máy chủ gián đoạn đúng lúc phát sinh cháy hoặc rò khí thì người đang có mặt trong chính **Zone** đó không được cảnh báo kịp thời.
- **Local Pre-Alarm tức thì tại phòng + `DEVICE_SOS` chờ Operator xác minh & nâng cấp 1 chạm (đã chọn):** Người trong phòng nhận tín hiệu đèn–còi ngay lập tức kể cả khi ngoại tuyến, trong khi quyền phát **Alert** diện rộng vẫn nằm hoàn toàn trong tay **Operator** có **Scoped Grant** và được ghi nhận đầy đủ trong **Audit Trail**.

## Consequences

- **Tích cực:** Bảo toàn 100% mô hình phân quyền RBAC ở tầng giao thức EBSP/2.0, lược đồ đúng **26 bảng** và tương thích ngược với máy chủ hiện hữu (`MessageRouter` đã tiếp nhận `reportType="SOS"`, `kind` và `note` trong `DEVICE_SOS` và lưu niêm phong trên **Audit Hash-Chain**).
- **Tích cực:** Thiết kế an toàn khi rút dây (`INPUT_PULLUP` cho `KY-026` và ngưỡng nền tự hiệu chuẩn `>= 80 mV` cho `MQ-2`) giúp một bản firmware `zone-beacon` duy nhất chạy ổn định trên cả mạch có lắp lẫn mạch không lắp cảm biến, không phát sinh báo giả khi tháo cảm biến.
- **Đánh đổi:** Cảnh báo lan truyền sang các phòng/tầng khác có thêm bước xác nhận của **Operator** (Human-in-the-Loop); giao diện Command Console và bản sao số 3D hiển thị nổi bật nhãn `SENSOR_FIRE` / `SENSOR_GAS` kèm thao tác `Escalation` một chạm để rút ngắn thời gian phản ứng.
- **Đánh đổi:** `MQ-2` cần khoảng 15 giây sau khi cấp nguồn để lấy ngưỡng nền không khí sạch và chỉ đo độ lệch tương đối theo điện áp mV ở cấu hình thử nghiệm, không thay thế đầu báo cháy/khí công nghiệp đã hiệu chuẩn ppm.

## Bổ sung: Positive Alarm Sequence 3 chế độ trên máy chủ (`SensorAutoEscalator`)

Để xử lý tình huống trực ban vắng mặt / ngoài giờ làm việc mà vẫn giữ bất biến **Device không bao giờ có quyền `ALERT_PUBLISH`**, máy chủ `aegis-server` bổ sung bộ điều phối `SensorAutoEscalator` chạy phía server với **3 chế độ cấu hình trực tiếp** (chỉ `SYSTEM_ADMIN` hoặc `SECURITY_OPERATOR` phạm vi tòa nhà được thay đổi qua `SENSOR_POLICY_SET`; `FLOOR_MANAGER` và `DEVICE` bị chặn `FORBIDDEN`; **giữ nguyên đúng 26 bảng CSDL**):

1. **`COUNTDOWN` (Mặc định khi chạy `./run`, 10 giây — Positive Alarm Sequence chuẩn NFPA 72 / TCVN 5738):** Khi nhận `SENSOR_FIRE` (`KY-026`) hoặc `SENSOR_GAS` (`MQ-2`), máy chủ kích hoạt đồng hồ đếm ngược hiển thị đồng bộ trên Web 3D Digital Twin và Flutter Command Console. Trực ban có thể bấm **Hủy (Báo giả)** (`SENSOR_AUTO_DISMISSED`) hoặc **Phát ngay**; nếu hết 10 giây không có phản hồi, máy chủ tự động phát `CRITICAL` (`FIRE`, toàn tòa nhà) hoặc `EMERGENCY` (`GAS_LEAK`, tầng cảm biến) và ghi `SENSOR_AUTO_ESCALATED` vào chuỗi Audit SHA-256.
2. **`INSTANT` (`0` giây):** Tự động phát cảnh báo chính thức ngay khi cảm biến gửi `SENSOR_FIRE` / `SENSOR_GAS` (vẫn có khóa cooldown chống spam và không bao giờ tự kích hoạt cho báo cáo vận hành `FACILITY` hay nút SOS thường).
3. **`MANUAL` (HITL thuần):** Giữ nguyên cơ chế chỉ chờ Operator bấm nâng cấp thủ công.
