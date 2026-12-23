# Kịch bản Demo Bảo vệ 2 Máy Thật + ESP32-S3 (SIMULATION / TRAINING ONLY)

> ⚠️ **SIMULATION / TRAINING ONLY.** Mọi kịch bản dưới đây là diễn tập học thuật cho đồ án môn **CMP180 — Lập trình mạng máy tính** (HUTECH). Không phát cảnh báo giả cho người ngoài buổi bảo vệ.

Tài liệu này là sổ tay thao tác trực tiếp trên **2 máy tính thật + 1 thiết bị ESP32-S3 Zone Beacon** trong 10–12 phút bảo vệ, thể hiện trọn vẹn cả **70% nền tảng Lập trình mạng (Bài 1–9)** lẫn **30% mức độ hoàn thiện, giao diện chuyên nghiệp và tính ứng dụng thực tế**.

---

## 1. Sơ đồ triển khai thực tế tại phòng bảo vệ

```mermaid
flowchart LR
  subgraph M1["Máy 1: MacBook (Server + Màn hình chiếu 3D)"]
    SRV["AegisServer (Java 24)<br/>TLS :9443 · WS :9444 · Bridge :9445<br/>RMI :9446 · CAP/Metrics :9447<br/>UDP Discovery :9999 · Multicast :9998"]
    WEB["Dashboard 3D Twin + Command Center<br/>http://localhost:5173"]
    C1["(Tùy chọn) ClientApp<br/>DEV-A-F05-A-01 (Phòng Kỹ thuật)"]
    SRV <-->|WS + Loopback TLS| WEB
    SRV <-->|TLS :9443| C1
  end

  NET(("Wi-Fi 2.4 GHz<br/>Hotspot 'Twot' / LAN"))

  subgraph M2["Máy 2: Laptop Windows (Điều hành + Nhân viên)"]
    OP["JavaFX OperatorApp<br/>run.cmd operator-ui auto<br/>(Operator + SOS Inbox + Admin)"]
    C2["JavaFX ClientApp<br/>run.cmd client DEV-A-F05-B-01 auto<br/>(Phòng Họp 5B)"]
  end

  subgraph HW["Thiết bị phần cứng thật"]
    ESP["ESP32-S3 Zone Beacon<br/>DEV-A-F05-A-02 (Phòng Kỹ thuật)<br/>Màn hình cảm ứng · 3 LED · Còi · Nút ACK/SOS"]
  end

  SRV <--> NET
  NET <-->|TLS :9443 + UDP :9999/9998| OP
  NET <-->|TLS :9443 + UDP :9999/9998| C2
  NET <-->|TLS :9443 + UDP :9999/9998| ESP
```

**Vai trò các thiết bị tầng 5 sau khi chạy `./run demo reset`:**

| Mã thiết bị | Vị trí thực tế (`zoneLabel`) | Chạy ở đâu | Vai trò trong demo |
|---|---|---|---|
| `DEV-A-F05-A-01` | `F05-A` — Phòng Kỹ thuật & Hành lang A | Máy 1 (tùy chọn) | Máy trạm nhân viên dự phòng tại tầng 5 |
| `DEV-A-F05-A-02` | `F05-A` — Phòng Kỹ thuật & Hành lang A | **ESP32-S3 thật** | Đèn còi vật lý: đèn/còi/màn hình cảm ứng + nút ACK/SOS |
| `DEV-A-F05-B-01` | `F05-B` — Phòng Họp & Khu làm việc B | **Laptop 2 (Windows)** | Máy trạm nhân viên nhận popup, bấm ACK & gửi SOS |

---

## 2. Checklist chuẩn bị trước giờ lên bảng (Pre-flight)

### A. Chuẩn bị ở nhà (khi còn Internet)

1. **Đồng bộ mã nguồn & chứng chỉ giữa 2 máy:**
   - Pull nhánh `main` mới nhất trên cả MacBook và Laptop Windows.
   - Chép tệp công khai `certs/aegis-truststore.p12` từ MacBook sang đúng đường dẫn `certs/aegis-truststore.p12` trên Laptop Windows (tệp này chỉ chứa chứng chỉ công khai để ghim TLS, **không** chứa khóa riêng).
   - Trên cả hai máy, chạy biên dịch một lần để Maven/npm cache đủ thư viện:
     - MacBook: `mvn -q -pl aegis-server,aegis-client -am -DskipTests install` và `cd aegis-dashboard && npm install`.
     - Laptop Windows: `mvn -q -pl aegis-client -am -DskipTests install`.
2. **Firmware ESP32-S3:**
   - Kiểm tra `firmware/zone-beacon/include/secrets.h` đã cài đúng SSID/mật khẩu **Wi-Fi 2.4 GHz** sẽ dùng tại trường (khuyến nghị phát hotspot điện thoại tên `Twot`, iPhone bật *Tối đa hóa khả năng tương thích* để phát băng tần 2.4 GHz).
   - Nếu đổi chứng chỉ `certs/aegis-server.crt`, chạy lại `gen_server_cert_h.py` và nạp lại board trước ở nhà.
3. **Tường lửa Windows:**
   - Lần chạy đầu `run.cmd operator-ui auto` và `run.cmd client ...`, khi Windows Defender Firewall hỏi quyền cho `java.exe`, chọn **Private networks** (Allow access).

### B. Khởi động tại phòng bảo vệ (khoảng 2 phút trước khi chiếu)

**Bước 1 — Nối chung mạng:** Cả MacBook, Laptop Windows và ESP32-S3 nối vào cùng mạng Wi-Fi 2.4 GHz (`Twot`).

**Bước 2 — Trên MacBook (Máy 1):**
```bash
caffeinate -di &            # giữ màn hình không tắt
./run demo reset            # dọn DB sạch + xóa client-inbox cũ, bật đúng 3 thiết bị tầng 5
./run                       # khởi động AegisServer (Java + cầu nối :9445) + Dashboard 3D (:5173)
```
Đợi terminal in `READY` và ghi lại **IP LAN của MacBook** (phòng trường hợp Wi-Fi chặn UDP broadcast). Mở trình duyệt tại `http://localhost:5173` chiếu lên màn hình lớn (chế độ **3D Digital Twin**).

**Bước 3 — Cắm nguồn ESP32-S3:**
Cắm cáp USB vào cổng **COM** của board. Đợi màn hình TFT báo `ONLINE` (tự tìm server qua UDP `:9999`, xác thực TLS ghim chứng chỉ, `SYNC_RESULT: 0 active alert(s)`).

**Bước 4 — Trên Laptop Windows (Máy 2) — mở 2 cửa sổ cmd/PowerShell:**
```cmd
:: Cửa sổ 1 — Trung tâm Chỉ huy JavaFX (100% Java qua TLS :9443)
run.cmd operator-ui auto

:: Cửa sổ 2 — Máy trạm Nhân viên JavaFX (phòng Họp 5B)
run.cmd client DEV-A-F05-B-01 auto
```
- Trên `OperatorApp`, đăng nhập tài khoản `admin` / `admin-demo-secret` (từ cửa sổ đăng nhập có sẵn).
- *(Mẹo dự phòng nếu mạng trường chặn UDP broadcast)*: thay `auto` bằng IP LAN của MacBook, ví dụ `run.cmd operator-ui 172.20.10.2` và `run.cmd client DEV-A-F05-B-01 172.20.10.2`.

---

## 3. Phân công 4 thành viên trong buổi bảo vệ (10–12 phút)

| Thành viên | Vai trò chính | Phụ trách lúc thuyết trình & demo |
|---|---|---|
| **Thành viên 1** | Điều phối & Kiến trúc | Trình bày Mô hình 4 mặt phẳng, EBSP/2.0 (Bài 1–6), thao tác màn hình chiếu **3D Twin** trên MacBook |
| **Thành viên 2** | Điều hành viên (`OperatorApp`) | Thao tác trên **Laptop Windows** (Cảnh 1, 2, 4: Mẫu SOP, Escalate SOS, Roll-Call, Update, All-Clear, Admin) |
| **Thành viên 3** | Nhân viên & Phần cứng ESP32 | Giơ **ESP32-S3** cho giảng viên thấy đèn/còi/màn hình; bấm nút SOS/ACK thật & điều khiển `ClientApp` trên Laptop 2 |
| **Thành viên 4** | Kiểm chứng & Nền tảng LTM | Thao tác Cảnh 3 (Retry/SYNC, Java Fleet 20, Fast channel Bài 8), chạy `./run rmi` (Bài 9), mở CAP 1.2 + Prometheus và trả lời số đo E1–E5 |

---

## 4. Bốn cảnh Demo thực tế (bám sát 4 câu hỏi của giảng viên)

### Cảnh 1 — Vận hành tòa nhà ngày thường (`WARNING` · 2 phút)
*Chứng minh: Hệ thống dùng được hằng ngày cho quản trị tòa nhà, không chỉ chờ cháy.*

1. **Thao tác (Laptop 2 — `OperatorApp`, tab Command & Roll-Call):**
   - Chọn mẫu SOP **`POWER_OUTAGE`** (*Cúp điện bảo trì*) hoặc **`NET_OUTAGE`** (*Sự cố mạng LAN*), mức **`WARNING`**, đích **`Tầng 5`** (gồm `F05-A` Phòng Kỹ thuật & `F05-B` Phòng Họp).
   - Bấm **Publish Alert**.
2. **Quan sát trực tiếp:**
   - **MacBook 3D Twin:** Tầng 5 chuyển màu **vàng cam** theo thời gian thực qua WebSocket `status/1`.
   - **Laptop 2 (`ClientApp`):** Thẻ **Hero Card** đổi sang viền vàng `WARNING`, hiển thị đúng tên phòng *Phòng Họp & Khu làm việc B*, trạng thái `RECEIVED` (đã ghi bền vững cục bộ → gửi `ACK_RECEIVED`).
   - **ESP32-S3 (`DEV-A-F05-A-02`):** Đèn LED vàng sáng, còi bíp ngắn nhịp `WARNING`, màn hình hiện nội dung.
   - Dòng **Fast channel** trên `ClientApp` tăng `signed hints` (chứng minh multicast Bài 8 có chữ ký Ed25519).
3. **Điểm nhấn ACK 2 tầng:**
   - Nhấn nút **Acknowledge** trên `ClientApp` (nhưng **chưa** bấm trên ESP32) → xem bảng **Live Roll-Call** trên `OperatorApp`: `Received 2/2`, `Human Confirmed 1/2`, liệt kê đích danh `DEV-A-F05-A-02 (F05-A — Phòng Kỹ thuật)` chưa xác nhận.
   - Chạm màn hình/nút trên ESP32 → `Human Confirmed 2/2` ngay lập tức.

### Cảnh 2 — Vòng khép kín sự cố khẩn cấp (`SOS → Escalate → CRITICAL → Update → All-Clear` · 3 phút)
*Chứng minh: Tương tác 2 chiều thực tế, chống báo động giả (thiết bị chỉ báo SOS, quyền phát lệnh thuộc Operator), cập nhật đa phiên bản và Báo an toàn 1 chạm.*

1. **Báo khẩn từ hiện trường:**
   - Giữ nút **SOS** trên ESP32-S3 trong 3 giây (hoặc bấm nút **`🆘 BÁO SỰ CỐ / SOS`** trên `ClientApp`, nhập ghi chú *"Có mùi khói tại phòng máy chủ 5A"*).
   - Server gắn vị trí từ phiên TLS đã xác thực (`F05-A — Phòng Kỹ thuật`), **không tin vị trí tự khai**.
2. **Nâng cấp 1 chạm (`Escalate`):**
   - Trên `OperatorApp` (Laptop 2), chuyển tab **Live SOS Inbox**: bản ghi SOS xuất hiện kèm tên phòng và ghi chú.
   - Bấm **`Escalate → CRITICAL`** (chọn mẫu `FIRE_EVAC` toàn tầng 5 / toàn tòa nhà) → phát `CRITICAL`.
   - **Quan sát:** 3D Twin chuyển **đỏ**, `ClientApp` bật popup khẩn cấp đỏ toàn thẻ, ESP32 nháy đèn đỏ + còi báo động liên hồi.
3. **Cập nhật chỉ dẫn (`Revision 2`):**
   - Trong `OperatorApp`, bấm **Update Alert** thêm chỉ dẫn *"Cầu thang bộ A bị khóa, di chuyển theo thang bộ B"*.
   - Cả `ClientApp` lẫn ESP32 cập nhật lên `rev 2`, không tạo trùng cảnh báo.
4. **Điểm danh & Báo an toàn 1 chạm (`All-Clear`):**
   - Xem **Live Roll-Call** xác nhận nhân viên đã phản hồi.
   - Bấm **`All-Clear (Báo an toàn)`**:
     - Hệ thống gửi lệnh kép `ALERT_CANCEL` (tombstone) + `ALERT_PUBLISH(INFO, ALL_CLEAR, 10 phút)`.
     - **Quan sát ngay:** Popup khẩn cấp trên `ClientApp` **tự động đóng**, còi/đèn đỏ ESP32 **tắt ngay**, và cả hai chuyển sang banner **xanh lá "BÁO AN TOÀN — ALL CLEAR"** (được ánh xạ chuẩn CAP 1.2 `<responseType>AllClear</responseType>`).

### Cảnh 3 — Độ tin cậy mạng, Retry/SYNC và Quy mô 100–150 thiết bị (2,5 phút)
*Chứng minh: Xử lý mất gói, rớt mạng, gửi lại idempotent không trùng lặp và ưu tiên không bị nghẽn.*

1. **Mất mạng & tự khôi phục (`Retry → FAILED → Reconnect SYNC`):**
   - Đóng `ClientApp` trên Laptop 2 (`DEV-A-F05-B-01`).
   - Phát một cảnh báo `EMERGENCY` tới Tầng 5. (Nếu muốn minh họa nhanh hơn trên Web Dashboard MacBook, mở tab **Operator** trên Web → bấm **Fleet Start (20)** — chạy 100% bằng `JavaFleetManager` virtual threads, không dùng Python — rồi bấm **Retry demo** để xem 1 thiết bị im lặng chạy đủ 4 lần thử `3s/6s/12s` → `FAILED` ngay trên biểu đồ Funnel).
   - Mở lại `run.cmd client DEV-A-F05-B-01 auto`: client tự động gửi `SYNC_REQUEST` và tải bản tin còn hiệu lực về trạng thái `RECEIVED` mà không bỏ sót, không hiện lại các bản tin đã hủy (tombstone).
2. **Dẫn chứng số đo thực tế đã ghi nhận (`docs/evidence/core/cdc4c40107b1.json`):**
   - **E1 (Ưu tiên):** 100 thiết bị đang nghẽn 100 bản tin `INFO` (10.000 lượt giao), chèn 1 `CRITICAL` → trung vị `CRITICAL` chỉ **176,5 ms** trong khi `INFO` là **10,9 giây** (9.932/10.000 lượt `INFO` vẫn đang chờ khi `CRITICAL` đã xong hết).
   - **E2 (Quy mô):** 100 client p95 **297–322 ms**; 150 client p95 **432–505 ms** (100% `ACK_RECEIVED`, 0 mất gói).
   - **Multicast (Bài 8):** Giảm **87,5%** lượt gửi và **97,8%** byte ở link nguồn publisher (8 subscriber × 200 bản tin).

### Cảnh 4 — Phân quyền RBAC, Quản trị thiết bị & Chuẩn công nghiệp (2,5 phút)
*Chứng minh: An toàn hệ thống, quản trị thực tế không cần sửa DB tay, RMI Bài 9 và CAP 1.2 / Prometheus.*

1. **Chặn phát lệnh ngoài phạm vi (RBAC):**
   - Trên MacBook chạy nhanh:
     ```bash
     ./run operator publish --user floor7 --floor 5 --zone A --title "Test" --text "Sai phạm vi"
     ```
     (mật khẩu `floor7-demo-secret`) → Server trả ngay `FORBIDDEN` ở tầng giao thức.
2. **Cấp phát thiết bị mới & Khóa tức thời (Admin Console trên `OperatorApp`):**
   - Chuyển sang tab **Admin Console** trên Laptop 2 (đang đăng nhập `admin`).
   - **Device Enrollment:** Đăng ký thử thiết bị mới `DEV-A-F05-C-99` vào khu `F05-C` → server sinh **secret ngẫu nhiên Argon2id trả về đúng 1 lần duy nhất** (không bao giờ lưu bản rõ, không in log).
   - **Khóa thiết bị / tài khoản tức thì (`Toggle`):** Vô hiệu hóa thử `DEV-A-F05-C-99` hoặc tài khoản `floor7` → server đóng phiên đang mở ngay lập tức và ghi vào **Audit Trail** trong cùng một transaction.
3. **RMI (Bài 9) + Chuẩn công nghiệp CAP 1.2 & Prometheus (trên MacBook):**
   - Chạy `./run rmi` → hiển thị tổng quan, trạng thái giao nhận và nhật ký audit đọc qua `rmi://127.0.0.1:9446/EbsStats` (có `ObjectInputFilter`).
   - Mở trên trình duyệt MacBook:
     - `http://localhost:9447/cap/active` → Feed Atom **OASIS CAP 1.2** (`status=Exercise`, `<responseType>AllClear</responseType>` / `Evacuate`, đã kiểm định XSD chính thức).
     - `http://localhost:9447/metrics` → Số liệu giám sát chuẩn **Prometheus** (`p50/p95/p99`).
     - `http://localhost:9445/api/health` → Xác nhận `"mode": "java-ebsp-bridge"` (100% Java, không có cầu nối Python).

---

## 5. Phương án dự phòng & Xử lý nhanh sự cố tại phòng bảo vệ

| Tình huống gặp phải | Cách xử lý trong 15 giây |
|---|---|
| Laptop 2 chạy `auto` không tìm thấy server (Wi-Fi chặn UDP broadcast) | Thay `auto` bằng IP LAN in trên banner MacBook: `run.cmd operator-ui <IP-Mac>` và `run.cmd client DEV-A-F05-B-01 <IP-Mac>` |
| Mạng Wi-Fi phòng học sập hoàn toàn, không kết nối được Laptop 2 | **Fallback 1 máy trên MacBook:** mở `./run operator-ui 127.0.0.1` và `./run client DEV-A-F05-A-01 127.0.0.1` ngay trên MacBook; mọi kịch bản giữ nguyên |
| ESP32-S3 hiện `AuthFailed` sau khi reset DB hoặc khởi động trước server | Firmware mới tự động dò lại mỗi **30 giây**, hoặc bấm nút **RST** trên board sau khi MacBook báo `READY` |
| Client hiện lại cảnh báo cũ từ buổi tập hôm trước | Tắt client, chạy `./run demo reset` trên MacBook (tự xóa `client-inbox-*.db*` cục bộ); trên Laptop 2 xóa tệp `client-inbox-DEV-A-F05-B-01.db*` rồi mở lại |
| Không có Internet lúc mở Maven trên máy mới | Thêm cờ offline `MAVEN_ARGS=-o ./run` (đã cache sẵn ở nhà) |

**Kết thúc buổi bảo vệ:** Bấm **All-Clear** (hoặc hủy hết cảnh báo đang hoạt động) rồi nhấn `Ctrl+C` tại cửa sổ `./run` để dừng sạch server và dashboard.
