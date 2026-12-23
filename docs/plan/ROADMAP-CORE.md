# Kế hoạch hoàn thiện phần lõi

> Đề tài: *"Hệ thống thông báo khẩn cấp cho tòa nhà văn phòng. Xây dựng hệ thống server phát thông báo khẩn cấp đến nhiều client trong mạng, hỗ trợ mức độ ưu tiên, xác nhận đã nhận, gửi lại khi thất bại, ghi nhật ký và phân quyền người được phép phát thông báo."*

Lập ngày 2026-12-23, trên branch `feat/core-requirements`. Mỗi việc phải phục vụ một trong sáu yêu cầu và có cách chứng minh.

## Kết quả (2026-12-23)

L1–L7 đã sửa; W1–W8 và E1–E5 đã làm; demo sáu cảnh ở `docs/guides/DEMO-CORE.md`. Các mục bên dưới là kế hoạch ban đầu, giữ lại để đối chiếu.

Còn lại: báo cáo, slide, `DEFENSE-QA.md`; xem lại dashboard và client JavaFX bằng mắt; hỏi giảng viên (mục 10).

## 1. Lỗi đã tái hiện (server tạm, database mới, client `scripts/ebsp.py`)

| Mã | Hiện tượng đo được | Yêu cầu | Mức |
|---|---|---|---|
| L1 | Publish `instruction` dài 65.000 ký tự được báo thành công, sau đó `SYNC` của thiết bị đích không có phản hồi | 1, 4 | Chặn |
| L2 | `SYNC` chạy được sau 300 cảnh báo đã huỷ, không có phản hồi sau 900 | 4 | Chặn |
| L3 | 50 cảnh báo còn hiệu lực, mỗi cái khoảng 1.400 ký tự: `SYNC` không có phản hồi | 1, 4 | Chặn |
| L4 | Tài khoản đã bị khoá, hoặc đã hạ xuống `EMPLOYEE`, vẫn publish được trên phiên đang mở | 6 | Cao |
| L5 | Xoá được dòng trong `audit_events` bằng SQL | 5 | Vừa |
| L6 | `SYNC` trả cảnh báo không theo mức ưu tiên (mã sắp theo `alert.id`, là UUID ngẫu nhiên) | 2 | Vừa |
| L7 | Cập nhật rồi huỷ: một thiết bị nhận 2 `CANCEL_PUSH` | 1 | Thấp |

L1–L3 cùng một gốc: `SYNC_RESULT` gói mọi thứ vào một frame, giới hạn `MAX_FRAME_BYTES` là 65.536 byte. Khi vượt, `ClientSession.writerLoop` bắt `FrameException` rồi đóng phiên mà không ghi log. Theo mã, thiết bị sẽ nối lại, gửi `SYNC`, rồi bị đóng tiếp, lặp mãi.

Database demo hiện tại chưa chạm ngưỡng (28 cảnh báo đã huỷ, tối đa 14 trên một thiết bị).

## 2. Hiện trạng theo sáu yêu cầu

| # | Yêu cầu | Đã có | Còn thiếu |
|---|---|---|---|
| 1 | Phát đến nhiều client | Fanout TLS; JavaFX, simulator, ESP32 | L1–L3, L7; chưa đo lại quy mô |
| 2 | Ưu tiên | 4 mức, `PriorityScheduler`, `BoundedWriterQueue`; ESP32 chọn cảnh báo theo mức | L6; chưa có số đo đầu-cuối |
| 3 | Xác nhận | `ACK_RECEIVED` và `ACK_USER` | Người phát chỉ thấy số đếm, chưa xem được **thiết bị nào** chưa xác nhận |
| 4 | Gửi lại | Retry 3s/6s/12s, chống trùng, khôi phục sau restart, `SYNC` khi nối lại | L1–L3; client Python không ACK cảnh báo nhận qua `SYNC` |
| 5 | Nhật ký | `audit_events`, xem qua RMI và dashboard | L5; ghi audit nằm ngoài transaction publish, lỗi ghi chỉ `LOG.warn` |
| 6 | Phân quyền | RBAC theo building/floor, đọc lại grant mỗi lệnh | L4; cổng 9444 và 9447 mở cho cả LAN, không xác thực |

## 3. Đợt 0: sửa lỗi chặn

Mỗi việc viết test đỏ trước, rồi mới sửa.

### W1. Giới hạn độ dài nội dung (L1)

- **Làm:** `AlertService` từ chối khi publish hoặc update có `title` quá 120 ký tự hoặc `instruction` quá 1.000 ký tự (mã `BAD_REQUEST`). `ClientSession.writerLoop` ghi log khi gặp `FrameException`.
- **File:** `AlertService.java`, `ClientSession.java`, `PROTOCOL.md`; kiểm thông báo lỗi trên dashboard và `./run operator`.
- **Xong khi:** đúng 1.000 ký tự tiếng Việt thì nhận, 1.001 thì từ chối và không tạo dòng nào trong DB.

### W2. `SYNC` không bao giờ vượt giới hạn frame (L2, L3, L6)

- **Tombstone:** chỉ trả cho `alertId` có trong `knownRevisions` mà client gửi lên. Client Java và firmware đã gửi trường này.
- **Cảnh báo còn hiệu lực:** sắp theo ưu tiên giảm dần rồi `createdAt`, chia nhiều frame `SYNC_RESULT` cùng `correlationId`, mỗi frame tối đa 48 KiB. Thêm trường `more`. `Envelope` không đổi.
- **Client:** Java và firmware xử lý từng frame độc lập nên nhận được nhiều frame. `scripts/ebsp.py` chỉ đọc frame đầu nên phải sửa. `SimAgent` cần kiểm.
- **Kiểm trước khi làm:** `knownRevisions` phía client Java có tăng mãi không. Nếu có, chính `SYNC_REQUEST` sẽ vượt frame sau khoảng hơn một nghìn cảnh báo.
- **Không chọn:** nâng `MAX_FRAME_BYTES` (chỉ đẩy lỗi ra xa, ESP32 ít RAM); xoá lịch sử (mất nhật ký).
- **Xong khi:** ba kịch bản L2, L3, L6 chạy qua; test C12 (huỷ lúc offline) vẫn đạt; thử trên board.
- **Rủi ro:** đổi hành vi giao thức. Test nào gửi `knownRevisions` rỗng mà chờ tombstone phải sửa.

### W3. Quyền có hiệu lực ngay (L4)

- **Làm:** `MessageRouter` đọc lại `role` và `enabled` từ DB cho mỗi lệnh ghi, như `freshGrants` đang làm; tài khoản bị khoá thì đóng phiên. Kiểm luôn trường hợp **thiết bị** bị vô hiệu khi đang kết nối (chưa kiểm).
- **Xong khi:** khoá hoặc hạ quyền giữa phiên thì lệnh kế tiếp bị `FORBIDDEN` và có audit.

## 4. Đợt 1: hoàn chỉnh sáu yêu cầu

### W4. Người phát biết ai chưa xác nhận (3, 5)

- **Làm:** một lệnh đọc trạng thái theo cảnh báo: số `targeted / received / user-acked / failed`, danh sách thiết bị chưa xác nhận kèm tầng, zone, số lần gửi. Gọi bằng `./run operator status --alert <id>`, phân quyền theo phạm vi như lệnh huỷ.
- **Giao thức:** cần thêm một `MessageType` (kiểu bổ sung, giống `DEVICE_SOS`).
- **Xong khi:** tắt một client, phát, lệnh này chỉ đúng tên thiết bị đó.

### W5. Xác nhận đáng tin (3, 6)

- **Hiện trạng:** server đã kiểm `userId` trong `ACK_USER` là người dùng có thật và đang bật, nhưng thiết bị vẫn gán được cho bất kỳ ai.
- **Làm:** bỏ qua `userId` thiết bị gửi lên; xác nhận được ghi cho **thiết bị**. Cần kiểm nơi nào đang đọc `device_acks.user_id` trước khi đổi.
- **Giới hạn phải nói rõ trong báo cáo:** mọi thiết bị mẫu dùng chung một mật khẩu, nên ai có mật khẩu đó giả được thiết bị khác. Cấp mật khẩu riêng là việc tuỳ chọn.

### W6. Nhật ký đáng tin (5)

- **Làm:** (a) migration mới thêm trigger chặn `UPDATE` và `DELETE` trên `audit_events`; (b) ghi audit của publish trong cùng transaction với cảnh báo.
- **Giới hạn:** người sửa được file DB vẫn gỡ được trigger. Chuỗi băm chống việc đó nằm ngoài phạm vi môn học.
- **Xong khi:** `DELETE` báo lỗi; giả lập ghi audit hỏng thì cảnh báo không được tạo.

### W7. Đóng bề mặt không xác thực (6)

- **Làm:** cổng 9444 và 9447 mặc định chỉ nghe loopback, có cờ để mở. Kiểm lại dashboard, `./run rmi` và kịch bản hai máy.
- **Xong khi:** máy khác trong LAN không nối được hai cổng này; TLS 9443 vẫn nối được.

### W8. Gửi lại đúng trên mọi client (3, 4)

- `scripts/ebsp.py` ACK cả cảnh báo nhận qua `SYNC_RESULT`.
- Firmware: hơn 16 cảnh báo còn hiệu lực không làm chuông báo lại sau mỗi lần nối (thử board với 20 cảnh báo, khởi động lại hai lần).
- `applyCancel` lọc trùng `deviceId` (L7).
- **Giữ nguyên thiết kế:** thiết bị offline quá ba lần thử thì `FAILED`, khi nối lại lấy nội dung qua `SYNC` và ACK muộn chuyển thành đã nhận. Phải giải thích được điều này khi bảo vệ.

## 5. Đợt 2: chứng minh bằng số đo

| Việc | Cách làm | Đạt khi |
|---|---|---|
| E1. Ưu tiên | Nhiều `INFO` đến toàn đội thiết bị, ngay sau đó một `CRITICAL`; đo publish → `ACK_RECEIVED` | `CRITICAL` xong trước phần `INFO` còn tồn. Ghi cả số retry và `FAILED` do tắc hàng |
| E2. Quy mô | 100 và 150 client, ba lần chạy | Có p50/p95/p99, commit SHA, máy đo; không mất delivery |
| E3. Gửi lại | Chặn ACK, ngắt mạng client, restart server | Mỗi tình huống có log và trạng thái delivery cuối |
| E4. Ma trận quyền | 4 vai trò × trong/ngoài phạm vi × publish/update/cancel/status, qua TLS thật | Toàn bộ đúng như bảng mong đợi |
| E5. Kết nối lại dài ngày | 1.000 cảnh báo cũ, rồi nối lại | `SYNC` thành công |

Nếu E1 không cho thấy khác biệt thì ghi đúng như vậy rồi tìm nguyên nhân (dispatcher một thread, nhiều thao tác SQLite mỗi delivery).

## 6. Đợt 3: demo và hồ sơ

- **Reset demo một lệnh:** DB mới, chỉ phát đến thiết bị đang online, để audit không lẫn `DELIVERY_FAILED` của thiết bị mẫu offline.
- **Kịch bản sáu cảnh, mỗi yêu cầu một cảnh:**

| Cảnh | Làm | Người xem thấy |
|---|---|---|
| 1. Phát | `./run operator publish` | JavaFX, ESP32, client khác cùng báo |
| 2. Ưu tiên | `INFO` rồi `CRITICAL` | ESP32 chuyển sang `CRITICAL`; số đo E1 |
| 3. Xác nhận | Bấm nút trên một máy | `status` chỉ ra máy còn lại chưa xác nhận |
| 4. Gửi lại | Ngắt một client, phát, nối lại | Retry trong audit, client nhận qua `SYNC` |
| 5. Nhật ký | `./run rmi` | Chuỗi sự kiện của đúng cảnh báo đó |
| 6. Phân quyền | `floor7` phát tầng 5; khoá tài khoản giữa phiên | `FORBIDDEN` cả hai lần |

- Chạy trọn kịch bản hai lần liền không lỗi.
- Cập nhật `PROTOCOL.md`, báo cáo, slide, `DEFENSE-QA.md`, số test trong README theo surefire.
- Tập giải thích `MessageRouter`, `FanoutEngine`, `AlertClientEngine`.

## 7. Thứ tự và phụ thuộc

`W1 → W2 → W3` rồi `W6, W7, W5, W4, W8`, sau đó đợt 2 và 3. W2 cần W1 (mỗi cảnh báo phải nhỏ hơn một frame). E4 cần W4. E5 cần W2. Mỗi W là một commit, chạy `mvn verify` trước khi sang việc kế.

Nếu thiếu thời gian, làm theo mức: **bắt buộc** W1, W2, W3, E1, kịch bản demo; **nên có** W4, W6, W7, E2; **thêm** W5, W8, E3–E5.

## 8. Đóng băng

Không thêm tính năng cho twin 3D, CAP, Prometheus, chaos lab, phần cứng. UDP discovery, multicast, RMI, serialization giữ vì bám bài học, trình bày sau sáu yêu cầu.

## 9. Chưa kiểm

- Vòng kết nối lại vô hạn ở L1–L3 suy ra từ mã; mới tái hiện một lần `SYNC` không phản hồi, chưa thử trên board.
- `RecoveryScanner` lấy cả delivery `FAILED`; cần kiểm restart có làm chúng sống lại không.
- Dashboard, client JavaFX và phần lớn `aegis-network-lab` chưa review kỹ.

## 10. Cần hỏi giảng viên

Thang chấm, thời lượng demo, và client phát lệnh dạng dòng lệnh có đủ không.
