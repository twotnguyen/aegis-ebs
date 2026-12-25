# Kịch bản Demo Bảo vệ 2 Máy Thật + ESP32-S3 (SIMULATION / TRAINING ONLY)

> ⚠️ **SIMULATION / TRAINING ONLY.** Mọi kịch bản dưới đây là diễn tập học thuật cho đồ án môn **CMP180 — Lập trình mạng máy tính** (HUTECH). Không phát cảnh báo giả cho người ngoài buổi bảo vệ.

Tài liệu này là sổ tay thao tác trực tiếp cho **6,0 phút Demo sống** trong khung bảo vệ **12,0 phút duy nhất** (**5,5p Slide trọng tâm + 6,0p Demo sống + 0,5p Kết luận Slide 17** — khớp 1:1 với [`SLIDES.md`](../report/SLIDES.md), `SLIDES.pptx` và [`PRESENTATION-BRIEF.md`](../report/PRESENTATION-BRIEF.md)), thể hiện trọn vẹn cả **70% nền tảng Lập trình mạng (Bài 1–9)** lẫn **30% mức độ hoàn thiện, giao diện chuyên nghiệp và tính ứng dụng thực tế**.

---

## 1. Sơ đồ triển khai thực tế tại phòng bảo vệ

```mermaid
flowchart LR
  subgraph M1["Máy 1: MacBook (Server + Màn hình chiếu 3D · TV1 & TV4)"]
    SRV["AegisServer Tier-2 (Java 24 · 9 dịch vụ mạng)<br/>TLS/mTLS :9443 · WS/WSS :9444 · Java Bridge :9445<br/>TLS RMI :9446 (JEP 290) · CAP XML-DSig/Metrics :9447<br/>HA TLS :9448 · TLS Archive :9449 · UDP :9999 · Scoped Multicast :9998"]
    WEB["Dashboard 3D Twin + Command Center (7 tab · Eco GPU · Night Sky Dome)<br/>http://localhost:5173 (Tooltip 40 phòng · Click phòng · 0 Console Errors)"]
    C1["(Tùy chọn 3 máy) ClientApp<br/>DEV-A-F05-A-01 (Phòng Kỹ thuật & Hành lang A)"]
    SRV <-->|WS + Loopback TLS| WEB
    SRV <-->|TLS :9443| C1
  end

  NET(("Wi-Fi 2.4 GHz<br/>Hotspot 2.4 GHz / LAN Offline"))

  subgraph M2["Máy 2: Laptop Windows (Điều hành + Nhân viên · TV2 & TV3)"]
    OP["JavaFX OperatorApp<br/>.\run.cmd operator-ui auto<br/>(3 tab · Phát lệnh · SOS · Admin Search)"]
    C2["JavaFX ClientApp<br/>.\run.cmd client DEV-A-F05-B-01 auto<br/>(Văn phòng Kinh doanh · PopupActionController)"]
  end

  subgraph HW["Thiết bị phần cứng thật · TV3"]
    ESP["ESP32-S3 Zone Beacon (12/12 H01–H12 · HA 3,63 s)<br/>DEV-A-F05-A-02 (Phòng Kỹ thuật & Hành lang A)<br/>Ghim aegis-ca.crt · TFT + ALL_CLEAR xanh · 3 LED · Còi · LAN Offline"]
  end

  SRV <--> NET
  NET <-->|TLS :9443 + UDP :9999/9998| OP
  NET <-->|TLS :9443 + UDP :9999/9998| C2
  NET <-->|TLS :9443 + UDP :9999/9998| ESP
```

**Vai trò các thiết bị tầng 5 theo lệnh reset chuẩn 2 thiết bị (`./run demo reset DEV-A-F05-A-02 DEV-A-F05-B-01` → Roll-Call sạch `2/2`, 0 `FAILED`):**

| Mã thiết bị | Vị trí thực tế (`zoneLabel`, khớp `ServerStore.java`) | Chạy ở đâu | Vai trò trong demo |
|---|---|---|---|
| `DEV-A-F05-A-02` | `F05-A` — Phòng Kỹ thuật & Hành lang A | **ESP32-S3 thật (TV3)** | Đèn còi vật lý: đèn/còi/màn hình cảm ứng + nút ACK/SOS; tự đồng bộ UTC từ `SERVER_HELLO.serverTime` (chạy 100% LAN offline) |
| `DEV-A-F05-B-01` | `F05-B` — **Văn phòng Kinh doanh** | **Laptop 2 Windows (TV3)** | Máy trạm nhân viên nhận popup, bấm ACK & gửi SOS |
| `DEV-A-F05-A-01` *(tùy chọn 3 máy)* | `F05-A` — Phòng Kỹ thuật & Hành lang A | Máy 1 MacBook (chỉ bật nếu dùng `./run demo reset` mặc định → `3/3`) | Máy trạm nhân viên bổ sung trên MacBook; nếu mở thêm máy này thì chạy `./run demo reset` và kỳ vọng Roll-Call **`3/3`** |

---

## 2. Checklist chuẩn bị trước giờ lên bảng (Pre-flight)

### A. Chuẩn bị ở nhà (khi còn Internet)

1. **Đồng bộ mã nguồn & chứng chỉ giữa 2 máy:**
   - Pull nhánh mới nhất trên cả MacBook và Laptop Windows.
   - Chép tệp công khai `certs/aegis-truststore.p12` từ MacBook sang đúng đường dẫn `certs/aegis-truststore.p12` trên Laptop Windows (tệp này chỉ chứa chứng chỉ công khai để ghim TLS, **không** chứa khóa riêng).
   - Trên cả hai máy, chạy biên dịch một lần để Maven/npm cache đủ thư viện (`run.cmd` tự động bỏ qua build nếu jar đã mới hơn source):
     - MacBook: `mvn -q -pl aegis-server,aegis-client -am -DskipTests install` và `cd aegis-dashboard && npm install`.
     - Laptop Windows: `mvn -q -pl aegis-client -am -DskipTests install`.
2. **Firmware ESP32-S3 (`RAM 17,9% = 58.572 B`, `Flash 20,7% = 1.358.911 B`):**
   - Kiểm tra `firmware/zone-beacon/include/secrets.h` đã cài đúng SSID/mật khẩu **Wi-Fi 2.4 GHz** sẽ dùng tại trường (khuyến nghị phát hotspot điện thoại băng tần 2.4 GHz; iPhone bật *Tối đa hóa khả năng tương thích*). Có thể đặt thêm `AEGIS_FALLBACK_HOST` (IP tĩnh tùy chọn) nếu Wi-Fi chặn UDP broadcast.
   - **Điểm mạnh Tier-2:** Firmware ghim **Internal Root CA (`certs/aegis-ca.crt`, `CN=AEGIS-BLD-A`)**, bắt buộc kiểm khớp `SERVER_HELLO` `nonce`/`serverId`, đặt `TLS_FAILS_BEFORE_REDISCOVER = 2` (tự chuyển sang Standby HA trong `3,63 s`) và đồng bộ UTC trực tiếp từ `SERVER_HELLO.serverTime` (fallback thời điểm biên dịch cho bước kiểm hạn chứng chỉ đầu tiên) nên chạy được **100% LAN offline không cần Internet NTP**, không bao giờ `setInsecure()`. Đã kiểm chứng **12/12 bài thử phần cứng (`H01–H12`) + `3,63 s` HA failover PASS** (`docs/evidence/hardware/2026-12-25-tier2-zone-beacon.md`).
   - Nếu tạo lại Internal Root CA `certs/aegis-ca.crt`, chạy lại `python3 tools/gen_server_cert_h.py` (mặc định tự chọn `../../certs/aegis-ca.crt`) và nạp lại board trước ở nhà.
3. **Tường lửa Windows:**
   - Lần chạy đầu `.\run.cmd operator-ui auto` và `.\run.cmd client ...`, khi Windows Defender Firewall hỏi quyền cho `java.exe`, chọn **Private networks** (Allow access).

### B. Khởi động tại phòng bảo vệ (khoảng 2 phút trước khi chiếu)

**Bước 1 — Nối chung mạng:** Cả MacBook, Laptop Windows và ESP32-S3 nối vào cùng mạng Wi-Fi 2.4 GHz (hotspot điện thoại hoặc LAN riêng — có hay không có Internet đều chạy được).

**Bước 2 — Trên MacBook (Máy 1 — TV1):**
```bash
caffeinate -di &                                           # giữ màn hình không tắt
./run demo reset DEV-A-F05-A-02 DEV-A-F05-B-01             # chuẩn 2 thiết bị thật -> Roll-Call sạch 2/2 (0 FAILED)
./run                                                      # khởi động AegisServer (Edge SQLite WAL + Java WebBridge :9445) + Dashboard 3D (:5173)
```
*(Ghi chú tùy chọn 3 thiết bị: nếu muốn chạy thêm `./run client DEV-A-F05-A-01 127.0.0.1` trên MacBook thì chạy `./run demo reset` không tham số để bật cả 3 thiết bị `F05-A-01`, `F05-A-02`, `F05-B-01` → Roll-Call **`3/3`**.)*

Đợi terminal in `READY` và ghi lại **IP LAN của MacBook** (phòng trường hợp Wi-Fi chặn UDP broadcast). Mở trình duyệt tại `http://localhost:5173` chiếu lên màn hình lớn (chế độ **3D Digital Twin**, **7 tab**, Eco GPU Mode, Night Sky Dome, `0` console error / `0` Three.js warning).

**Bước 3 — Cắm nguồn ESP32-S3 (TV3):**
Cắm cáp USB vào cổng **COM** của board. Đợi màn hình TFT báo `ONLINE` (`DEV-A-F05-A-02` · `F05-A` · `Phòng Kỹ thuật & Hành lang A`; tự tìm server qua UDP `:9999`, bắt tay TLS ghim Internal Root CA `aegis-ca.crt`, kiểm chặt `SERVER_HELLO` `nonce`/`serverId`, đồng bộ UTC từ `SERVER_HELLO.serverTime`, `SYNC_RESULT: 0 active alert(s)`).

**Bước 4 — Trên Laptop Windows (Máy 2 — TV2 & TV3) — mở 2 cửa sổ PowerShell (lưu ý PowerShell bắt buộc có `.\`, KHÔNG gõ trần `run.cmd`; nếu dùng CMD thì bỏ `.\`):**
```powershell
# Cửa sổ 1 — Trung tâm Chỉ huy JavaFX (100% Java qua TLS :9443, TV2)
.\run.cmd operator-ui auto

# Cửa sổ 2 — Máy trạm Nhân viên JavaFX (F05-B — Văn phòng Kinh doanh, TV3)
.\run.cmd client DEV-A-F05-B-01 auto
```
- Trên `OperatorApp`, đăng nhập tài khoản `admin` / `admin-demo-secret` (cửa sổ thanh kết nối phía trên).
- *(Mẹo dự phòng nếu mạng trường chặn UDP broadcast)*: thay `auto` bằng IP LAN của MacBook, ví dụ `.\run.cmd operator-ui 172.20.10.2` và `.\run.cmd client DEV-A-F05-B-01 172.20.10.2` (CMD: `run.cmd ...`).

---

## 3. Phân công 4 thành viên trong 12,0 phút bảo vệ (5,5p Slide + 6,0p Demo + 0,5p Kết luận)

| Thành viên | Slide chính & Phụ lục | Vai trò chính lúc 6,0 phút Demo sống |
|---|---|---|
| **TV1** — Điều phối & Kiến trúc | Slide **1, 3, 6, 7** *(Phụ lục 2, 11)* | Điều khiển màn hình chiếu **3D Digital Twin** trên MacBook (di chuột xem tooltip 40 phòng, click phòng 3D chọn đích Operator, chuyển tab Web khi cần) |
| **TV2** — Chức năng & Điều hành | Slide **4, 5** *(Phụ lục 9)* | Thao tác `OperatorApp` trên **Laptop Windows** (Cảnh 1+2: Mẫu SOP `WARNING`, `Escalate`, `UPDATE`, `ALL-CLEAR`; Cảnh 4: Admin Enroll & Toggle khóa user tức thì) |
| **TV3** — Nhân viên & Phần cứng ESP32 | *(Phụ lục 12)* | Giơ board **ESP32-S3** cho giảng viên thấy LED/còi/màn hình xanh `ALL_CLEAR`; bấm nút SOS/ACK thật & thao tác `ClientApp` (`Văn phòng Kinh doanh`) trên Laptop 2 |
| **TV4** — Ưu điểm, Đánh giá & Kiểm chứng | Slide **13, 14, 15, 16, 17** *(Phụ lục 8, 10)* | Dẫn Cảnh 3 (Retry/SYNC, Java Fleet 20, Fast channel) & Cảnh 4 (`./run rmi`, `./run verify-audit`, `./run archive`, `/cap/active`, `/metrics`), báo cáo số đo **695/695 test PASS** (`609 Java / 85 XML · 61 Dashboard · 25 Python`; baseline `verify-2026-12-25.log`: `663` + `+32` PR #23–#24), `500/500 ACK`, HA `1,99 s`/`2,39 s`/`3,63 s`/`9,998 s`, `12/12 H01–H12` & E1–E5 |

---

## 4. Kịch bản Demo sống 6,0 phút (gồm 3 khối mạch lạc, khớp 12,0 phút bảo vệ)

### Khối 1 — Cảnh 1 + Cảnh 2 gộp: Vận hành hằng ngày (`WARNING`) → Vòng khẩn cấp 2 chiều (`SOS → Escalate → CRITICAL → Update → All-Clear`) *(3,5 phút · 05:30–09:00 · TV1, TV2, TV3)*
*Chứng minh: Dùng hằng ngày cho quản trị tòa nhà, ACK 2 tầng sạch `2/2`, tương tác 2 chiều chống báo động giả, 3D Twin nhấp nháy + click phòng chọn đích, cập nhật rev 2 và All-Clear 1 chạm.*

1. **Cảnh 1 — Vận hành hằng ngày `WARNING` (1,2 phút):**
   - **TV2 (`OperatorApp`, tab `1. Phát lệnh & Điểm danh`):** Chọn **Mẫu SOP** **`POWER_OUTAGE`** (*Cúp điện đột xuất*, mức **`WARNING`**), chọn **Tầng** `5`, để trống **Khu vực** (*Toàn tầng 5* — gồm `F05-A: Phòng Kỹ thuật & Hành lang A` và `F05-B: Văn phòng Kinh doanh`). Bấm **`Phát cảnh báo (PUBLISH)`**.
   - **Quan sát trực tiếp (TV1 chỉ trên màn lớn):**
     - **MacBook 3D Twin:** Tầng 5 chuyển **vàng cam** theo thời gian thực qua WebSocket `status/1`; TV1 di chuột lên khu `F05-B` hiện tooltip **40 phòng thật** (*F05-B — Văn phòng Kinh doanh*) và thử click 1 phòng trên mô hình 3D để cho Hội đồng thấy khả năng chọn đích trực tiếp cho tab Operator Web.
     - **Laptop 2 (`ClientApp` — TV3):** Thẻ Hero Card đổi sang viền vàng `WARNING`, hiển thị đúng tên phòng **`Văn phòng Kinh doanh`**, trạng thái `RECEIVED` (đã ghi bền vững SQLite cục bộ → gửi `ACK_RECEIVED`), âm thanh `javax.sound.sampled` không khóa AWT/UI Windows, dòng **Fast channel** tăng `signed hints` (chứng minh scoped multicast Ed25519 Bài 8).
     - **ESP32-S3 (`DEV-A-F05-A-02` — TV3):** Đèn LED vàng sáng, còi bíp ngắn nhịp `WARNING`, màn hình hiện `zoneLabel` và nội dung đầy đủ.
   - **Điểm nhấn ACK 2 tầng & Live Roll-Call sạch `2/2`:**
     - TV3 bấm **`✓ XÁC NHẬN AN TOÀN / ĐÃ ĐỌC (GỬI ACK_USER)`** trên `ClientApp` (hoặc trên popup `PopupActionController` tái sử dụng ổn định qua mọi chu kỳ — chưa bấm trên ESP32) → TV2 nhìn bảng **Điểm danh an toàn (`ALERT_STATUS`)** bên phải: **`Mục tiêu 2`**, **`Máy đã nhận 2`**, **`Người xác nhận 1`**, **`Thất bại 0`**, danh sách chưa xác nhận chỉ đích danh **`DEV-A-F05-A-02 (F05-A — Phòng Kỹ thuật & Hành lang A)`**.
     - TV3 chạm màn hình/nút trên ESP32 → **`Người xác nhận 2/2`** ngay lập tức, danh sách chưa xác nhận trống sạch.

2. **Cảnh 2 — Vòng khép kín sự cố khẩn cấp `SOS → Escalate → CRITICAL → Update → All-Clear` (2,3 phút):**
   - **Báo khẩn từ hiện trường (TV3):** Giữ nút **SOS** trên ESP32-S3 trong 3 giây (hoặc bấm **`🆘 BÁO SỰ CỐ / SOS`** trên `ClientApp`, nhập *"Có mùi khói tại phòng kỹ thuật 5A"* — `ClientApp` hiển thị đầy đủ `sosId` UUID trên dòng riêng phía trên thanh đáy). Server gắn vị trí từ phiên TLS đã xác thực (`F05-A — Phòng Kỹ thuật & Hành lang A`), **không tin vị trí tự khai**.
   - **Xác minh & Nâng cấp 1 chạm (TV2):**
     - Chuyển sang tab **`2. Báo cáo SOS (1)`** trên `OperatorApp`: dòng SOS hiện kèm tên phòng và ghi chú.
     - Bấm **`⚡ Xác minh & Phát cảnh báo ngay (Escalate 1 chạm)`**: hệ thống nạp sẵn vị trí SOS vào form mức `CRITICAL` và tự chuyển về tab **`1. Phát lệnh & Điểm danh`**.
     - **Lưu ý quan trọng cho TV2:** Nút Escalate tự chọn đúng khu vực phát SOS (`F05-A`). Để phát cho **Toàn tầng 5** (cả ESP32 lẫn Laptop Windows `Văn phòng Kinh doanh`), TV2 **bỏ chọn/xóa ô `Khu vực`** *(chọn Toàn tầng 5)*, kiểm tra `Ưu tiên: CRITICAL`, `Loại: FIRE`, rồi bấm **`Phát cảnh báo (PUBLISH)`**.
     - **Quan sát:** 3D Twin chuyển **đỏ nhấp nháy + beacon cảnh báo** theo `activeAlerts`/`userAcknowledged`; `ClientApp` bật popup khẩn cấp đỏ; ESP32 nháy đèn đỏ nhanh + còi báo động liên hồi.
   - **Cập nhật chỉ dẫn (`Revision 2`, TV2):** Sửa ô `Hướng dẫn` thêm *"Cầu thang bộ A bị khóa, di chuyển theo thang bộ B"* rồi bấm **`Cập nhật (UPDATE)`** → cả `ClientApp` lẫn ESP32 cập nhật lên `rev 2`, không sinh cảnh báo trùng.
   - **Báo an toàn 1 chạm (`All-Clear`, TV2):** Bấm **`Báo an toàn (ALL-CLEAR)`** → hệ thống phát lệnh kép `ALERT_CANCEL` (tombstone) + `ALERT_PUBLISH(INFO, ALL_CLEAR, 10 phút)`.
     - **Quan sát ngay:** Popup khẩn cấp trên `ClientApp` **tự động đóng**, còi/đèn đỏ ESP32 **tắt ngay**, và **cả `ClientApp` lẫn màn hình TFT ESP32-S3 chuyển sang màn hình xanh lá `ALL_CLEAR`** (ánh xạ chuẩn CAP 1.2 `<responseType>AllClear</responseType>`).

---

### Khối 2 — Cảnh 3: Độ tin cậy mạng (`Retry → FAILED → Reconnect SYNC`) & Quy mô 100–150 thiết bị *(1,5 phút · 09:00–10:30 · TV4, TV3)*
*Chứng minh: Xử lý rớt mạng, mất gói, gửi lại idempotent không trùng lặp, tombstone không hồi sinh tin đã hủy và ưu tiên cắt hàng đợi.*

1. **Mất mạng & tự khôi phục (TV3 + TV4):**
   - TV3 đóng cửa sổ `ClientApp` (`DEV-A-F05-B-01`).
   - TV2 phát nhanh 1 cảnh báo `EMERGENCY` (`HAZMAT_LEAK` hoặc `MEDICAL_HELP`) tới Tầng 5 *(hoặc TV4 thao tác nhanh trên tab **Operator** của Web Dashboard MacBook: bấm **Fleet Start (20)** — chạy 100% bằng `JavaFleetManager` virtual threads, có xác thực Bearer/Operator — rồi bấm **Retry demo** để thấy 1 thiết bị im lặng chạy đủ 4 lần thử `3s/6s/12s` → `FAILED` trên biểu đồ Funnel)*.
   - TV3 mở lại `.\run.cmd client DEV-A-F05-B-01 auto` (CMD: `run.cmd ...`): client tự gửi `SYNC_REQUEST` và tải bản tin còn hiệu lực về trạng thái `RECEIVED` mà không bỏ sót (và tự nối lại cả khi HA failover), đồng thời **không hiện lại** cảnh báo cháy đã hủy trước đó nhờ tombstone.
2. **Dẫn chứng số đo thực tế đã lưu vết (TV4 nói nhanh 20 giây):**
   - **500-client Sharded Fanout (`tier2-500client-bench.json`):** **`500/500 ACK`** (`0` retry), publish `32,79 ms`, DB `p50=428,30 / p95=828,97 / p99=855,13 ms`.
   - **Active-Standby HA (`kill -9`):** failover **`1,99 s`** (chuẩn) / **`2,39 s`** (mTLS) / **`3,63 s`** (ESP32-S3 phần cứng thật, **12/12 `H01–H12` PASS**) / **`9,998 s`** (Mac→Win), **`0` mất tin**.
   - **E1 (Ưu tiên, `cdc4c40107b1.json`):** 100 thiết bị nghẽn 100 `INFO` (10.000 lượt giao), chèn 1 `CRITICAL` → trung vị `CRITICAL` **176,5 ms** vs `INFO` **10,9 giây** (9.932/10.000 `INFO` còn chờ).
   - **E2 (Quy mô, `12299999843e`) & E5 (`SYNC`):** 100 client p95 **297–322 ms**; 150 client p95 **432–505 ms** (**100% `ACK_RECEIVED`**); E5 `SYNC` 1.000 tin cũ + 100 tin hiệu lực xong trong **0,27 giây**.
   - **Multicast Bài 8 E2E trung thực (`fanout-tier2-scoped10.json` / `full100.json`):** `scoped10` (2/16 đúng phạm vi) giảm **−84,8% frame / −85,5% byte** so với `full100` pull, nhưng tăng **+150,0% frame / +59,5% byte** so với `TCP_SCOPED_FANOUT` cùng phạm vi (riêng lớp datagram hint-only trên `en0` trong `fanout-report.json`: −87,5% gói / −97,8% byte).

---

### Khối 3 — Cảnh 4: Phân quyền RBAC, Quản trị thiết bị (`closeUser`), Audit Chain, TLS RMI/Archive & CAP 1.2 XML-DSig *(1,0 phút · 10:30–11:30 · TV2, TV4)*
*Chứng minh: Bảo mật chiều sâu ở tầng wire, chuỗi băm SHA-256 kiểm toán, quản trị trực tiếp không sửa DB tay, TLS RMI/Archive có JEP 290 filter và chuẩn mở công nghiệp.*

1. **Chặn phát lệnh ngoài phạm vi (RBAC — TV4 trên MacBook):**
   ```bash
   ./run operator publish --user floor7 --floor 5 --zone A --title "Test" --text "Sai phạm vi"
   ```
   *(mật khẩu `floor7-demo-secret`)* → Server trả ngay **`FORBIDDEN`** ở tầng giao thức và ghi `audit_events` nối chuỗi băm SHA-256.
2. **Tìm kiếm 480 thiết bị, Cấp phát 1-lần & Khóa phiên tức thì (TV2 trên Laptop 2, tab `3. Quản trị hệ thống (Admin)`):**
   - **Tìm kiếm & lọc tầng:** Gõ vào ô tìm kiếm hoặc chọn tầng rồi bấm **`Lọc thiết bị`** (bảng hiển thị gợi ý cắt ngưỡng **`150 / N`** trong ngân sách khung `64 KiB`); trên Web Admin (`:5173`) cũng có tìm kiếm + lọc tầng + nút đăng xuất **`#admin-logout`** + **Verify Audit Chain (SHA-256)**.
   - **Device Enrollment:** Đăng ký thử thiết bị mới `DEV-A-F05-C-99` vào khu `F05-C` → server sinh **secret ngẫu nhiên OWASP Argon2id `19 MiB` trả về đúng 1 lần duy nhất** (không lưu bản rõ, không in log).
   - **Khóa tài khoản / thiết bị tức thì:** Chọn `floor7` (hoặc `DEV-A-F05-C-99`) rồi bấm **`Khóa / Mở tài khoản đang chọn`** → server gọi `SessionRegistry.closeUser()` / `closeDevice()` **đóng socket TLS đang mở ngay lập tức** (đo sống **3,5 ms** trong `verify-2026-12-24.log`) và ghi **Audit Trail** nối chuỗi SHA-256 trong cùng một transaction.
3. **TLS RMI (Bài 9) + `verify-audit` + TLS `AlertArchive` (Bài 6) + CAP 1.2 XML-DSig & Prometheus (TV4 trên MacBook):**
   - Chạy `./run rmi && ./run verify-audit --db aegis.db` → đọc tổng quan, cảnh báo hiệu lực và audit qua `rmi+tls://127.0.0.1:9446/EbsStats` (TLS RMI, có JEP 290 `ObjectInputFilter` cả 3 phía) và kiểm định chuỗi băm SHA-256 `VALID` *(tùy chọn `./run archive` cho TLS `AlertArchive` `:9449`)*.
   - Mở nhanh trình duyệt MacBook:
     - `http://localhost:9447/cap/active` → Feed Atom **OASIS CAP 1.2** (`status=Exercise`, `<responseType>AllClear</responseType>` / `Evacuate`, mỗi `/cap/{id}.xml` ký **W3C Enveloped XML-DSig RSA-SHA256**, validate XSD chính thức).
     - `http://localhost:9447/metrics` → Chỉ số giám sát **Prometheus** (`p50/p95/p99`).
     - `http://localhost:9445/api/health` → Xác nhận `"mode": "java-ebsp-bridge"` (100% Java, không có cầu nối Python).

*(Sau Cảnh 4, TV4 chuyển ngay sang **Slide 17 — Kết luận (0,5 phút · 11:30–12:00)** và mời Hội đồng đặt câu hỏi.)*

---

## 5. Phương án dự phòng & Xử lý nhanh sự cố tại phòng bảo vệ

| Tình huống gặp phải | Cách xử lý trong 15 giây |
|---|---|
| Laptop 2 chạy `auto` không tìm thấy server (Wi-Fi chặn UDP broadcast) | Thay `auto` bằng IP LAN in trên banner MacBook: PowerShell `.\run.cmd operator-ui <IP-Mac>` và `.\run.cmd client DEV-A-F05-B-01 <IP-Mac>` (CMD bỏ `.\`) |
| Mạng Wi-Fi phòng học sập hoàn toàn, không kết nối được Laptop 2 | **Fallback 1 máy trên MacBook:** chạy `./run demo reset DEV-A-F05-A-01 DEV-A-F05-A-02` (hoặc chỉ `DEV-A-F05-A-01`), rồi mở `./run operator-ui 127.0.0.1` và `./run client DEV-A-F05-A-01 127.0.0.1` ngay trên MacBook |
| Mạng hội trường mất Internet hoàn toàn (chỉ còn LAN/hotspot offline) | **Chạy bình thường 100%:** Cả PC JavaFX lẫn **ESP32-S3** hoạt động hoàn toàn trong LAN (ESP32 đồng bộ giờ UTC từ `SERVER_HELLO.serverTime`, không cần Internet NTP) |
| ESP32-S3 hiện `AuthFailed` sau khi reset DB hoặc khởi động trước server | Firmware tự động dò lại mỗi **30 giây**, hoặc bấm nút **RST** trên board sau khi MacBook báo `READY` |
| Client hiện lại cảnh báo cũ từ buổi tập hôm trước | Tắt client, chạy `./run demo reset DEV-A-F05-A-02 DEV-A-F05-B-01` trên MacBook (tự xóa `client-inbox-*.db*` cục bộ); trên Laptop 2 xóa tệp `client-inbox-DEV-A-F05-B-01.db*` rồi mở lại |
| Không có Internet lúc mở Maven trên máy mới | Thêm cờ offline `MAVEN_ARGS=-o ./run` (và `run.cmd` trên Windows đã tự skip build khi jar còn mới) |

**Kết thúc buổi bảo vệ:** Bấm **`Báo an toàn (ALL-CLEAR)`** (hoặc **`Hủy (CANCEL)`** hết cảnh báo đang hoạt động) rồi nhấn `Ctrl+C` tại cửa sổ `./run` để dừng sạch server và dashboard.
