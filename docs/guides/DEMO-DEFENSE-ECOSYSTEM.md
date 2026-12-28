# Kịch bản Demo Bảo vệ Hệ sinh thái 5+ Thiết bị — AEGIS-EBS (SIMULATION / TRAINING ONLY)

> ⚠️ **SIMULATION / TRAINING ONLY.** Mọi kịch bản dưới đây là diễn tập học thuật cho đồ án học phần **CMP180 — Lập trình mạng máy tính (HUTECH)**. Hệ thống không thay thế tủ báo cháy, hệ thống phát thanh sơ tán hay thiết bị an toàn sinh mạng đã được chứng nhận. Tuyệt đối không phát cảnh báo giả tới người không tham gia buổi bảo vệ.

Tài liệu này là sổ tay vận hành thực chiến cho buổi bảo vệ **12–15 phút** (chuẩn **13,0 phút**: `5,5p` Slide trọng tâm + **`7,0p` Demo sống 4 cảnh** + `0,5p` Kết luận, kèm đòn chốt **Q&A `kill -9` HA Failover**) với đội hình **5+ thiết bị thật trên cùng 1 mạng LAN / Hotspot 2,4 GHz** (100% LAN offline):
- **1 MacBook (Máy chiếu):** `AEGIS-EBS.app` (51,5 MB, chế độ **Host Server** + **Pre-Flight 6 đèn xanh** + **Auto-SAN `--reissue-server`**) chạy `aegis-server` Java 24 (SQLite WAL 26 bảng, 9 cổng CMP180) + **Web 3D Digital Twin** (`:5173`, 40 phòng Eco GPU).
- **2–3 Laptop Windows (`AEGIS-EBS-Windows-x64.zip`):** **Win 1** (`Command Console` 3 tab) · **Win 2** (`Workstation Client` Tầng 5, chạy nền Tray, 4 tầng hiển thị + `Mute 30s`) · **Win 3** (`Workstation Client` Tầng 7 chứng minh Scoped Targeting + tùy chọn **HA Standby** cho Q&A).
- **1–2 Điện thoại Android/iOS (`AEGIS-EBS-Android.apk`):** `Mobile Client` LAN offline (đổi IP 1 chạm / quét QR + Test kết nối 4 bước, gửi `Facility Report` báo hộ phòng mất mạng, nhận `CRITICAL` + `ALL-CLEAR`).
- **1 Thiết bị IoT phần cứng thật ESP32-S3 (`Zone Beacon`):** Gắn **cảm biến lửa KY-026** (`GPIO 14/2`) & **cảm biến khí/khói MQ-2** (`GPIO 1`), kích hoạt **Local Pre-Alarm** ngay tại phòng + gửi `SENSOR_FIRE` / `SENSOR_GAS` SOS về trung tâm chỉ huy chờ Operator bấm 1 chạm `Escalate` (ADR-0006).

---

## 1. Sơ đồ Hệ sinh thái & Phân vai Đội hình (TV1–TV4)

```mermaid
flowchart TB
  subgraph MAC["Máy 1: MacBook (Máy chiếu · TV1 & TV4)"]
    APP_MAC["AEGIS-EBS.app (51,5 MB) — Tab Máy chủ Mac<br/>Pre-Flight 6 Đèn xanh · Auto-SAN --reissue-server<br/>QR IP Server · Demo sửa 1 byte Audit (Sandbox)"]
    SRV["aegis-server (Java 24 · SQLite WAL 26 bảng)<br/>9 cổng CMP180: TLS :9443 · WS :9444 · Bridge :9445<br/>RMI :9446 · CAP/Metrics :9447 · HA :9448 · Archive :9449<br/>UDP Discovery :9999 · Scoped Ed25519 Multicast :9998"]
    WEB3D["Web 3D Digital Twin (:5173)<br/>40 phòng Eco GPU · SOS (KY-026/MQ-2) + Facility Reports + Biên bản HTML/CSV"]
    APP_MAC --> SRV <--> WEB3D
  end

  NET(("1 Hotspot 2,4 GHz Chung (100% LAN Offline · Tắt AP Isolation)<br/>Đổi mạng Nhà ↔ Trường tự cập nhật SAN, GIỮ NGUYÊN Root CA aegis-ca.crt"))

  subgraph WIN["2–3 Laptop Windows (AEGIS-EBS-Windows-x64.zip · TV2, TV3, TV4)"]
    W1["Win 1 (TV2): Command Console 3 Tab<br/>Phát SOP · Escalate · Roll-Call · Facility Reports · Biên bản HTML/CSV · Admin"]
    W2["Win 2 (TV3): Workstation Client Tầng 5 (DEV-A-F05-B-01)<br/>Chạy nền Tray · 4 tầng hiển thị + Mute 30s · Facility Report"]
    W3["Win 3 (TV4): Workstation Client Tầng 7 (DEV-A-F07-A-01)<br/>Im lặng khi cháy Tầng 5 (Scoped Targeting) + HA Standby (Q&A)"]
  end

  subgraph MOB["1–2 Điện thoại Android/iOS (AEGIS-EBS-Android.apk · TV3/TV1)"]
    PHONE["Mobile Client (DEV-A-F05-C-01 hoặc F06-A-01 · LAN Offline)<br/>Quét QR / Hồ sơ mạng + Test 4 bước · Gửi Facility Report báo hộ phòng 6A"]
  end

  subgraph HW["Thiết bị IoT Thật: ESP32-S3 Zone Beacon (TV3 · DEV-A-F05-A-02)"]
    ESP["ESP32-S3 (Ghim aegis-ca.crt · LittleFS · TFT · 3 LED · Còi)<br/>+ Cảm biến lửa KY-026 (GPIO 14/2) & Khí/khói MQ-2 (GPIO 1)<br/>Local Pre-Alarm tại phòng + gửi SENSOR_FIRE / SENSOR_GAS SOS"]
  end

  SRV <--> NET
  NET <-->|"EBSP/2.0 TLS :9443 + UDP :9999/:9998"| W1 & W2 & W3 & PHONE & ESP
```

### Bảng phân vai 4 thành viên & thiết bị

| Thiết bị | Phụ trách | Mã thiết bị / Vai trò | Phòng mô phỏng | Nhiệm vụ chính trong 7,0 phút Demo |
|---|---|---|---|---|
| **MacBook** *(máy chiếu)* | **TV1** & **TV4** | `AEGIS-EBS.app` (Host Server) + Web 3D (`:5173`) + CLI | Trung tâm chỉ huy & 3D Twin | **TV1:** Bấm **Pre-Flight 6 đèn xanh**, chiếu 3D Twin, mở Biên bản Hậu kiểm HTML/PDF. **TV4:** Chạy Cảnh 4 (`floor7` RBAC, `./run demo tamper-check`, `./run rmi`, `./run archive`, `/cap/{id}.xml`). |
| **Windows 1** | **TV2** | `AEGIS-EBS` (`Command Console`, `admin` / `admin-demo-secret`) | Phòng trực An ninh | Xử lý `Facility Report` (`IN_PROGRESS → RESOLVED`), tiếp nhận `SENSOR_FIRE`/`SENSOR_GAS` SOS, bấm **1 chạm `Escalate`**, theo dõi Roll-Call, phát `ALL-CLEAR`, bấm **Xuất Biên bản Hậu kiểm HTML/CSV**, khóa phiên user (`3,5 ms`). |
| **Windows 2** | **TV3** | `AEGIS-EBS` (`Workstation Client` · `DEV-A-F05-B-01`) | `F05-B` — *Văn phòng Kinh doanh* (Tầng 5) | Chạy nền khay hệ thống (System Tray), nhận toàn màn hình đỏ `CRITICAL`, bấm thử **Tắt tiếng còi tạm thời (30s)** rồi bấm `ACK_USER`, nhận banner xanh `ALL-CLEAR`. |
| **Windows 3** | **TV4** | `AEGIS-EBS` (`Workstation Client` · `DEV-A-F07-A-01`) + tùy chọn HA Standby | `F07-A` — *Phòng IT Ops* (Tầng 7) | Chứng minh **Scoped Targeting** (im lặng hoàn toàn khi cháy Tầng 5), nhận cảnh báo hợp lệ do `floor7` phát sang Tầng 7; kiêm nút **Standby HA** cho Q&A `kill -9`. |
| **Điện thoại 1–2** | **TV3** / **TV1** | `AEGIS-EBS-Android.apk` (`DEV-A-F05-C-01` hoặc `DEV-A-F06-A-01`) | `F05-C` (*Phòng họp 5C*) / `F06-A` | Đổi IP / quét QR + Test 4 bước, gửi **`Facility Report`** (*"Phòng 6A mất mạng LAN — Máy PC-06-03"*), nhận phản hồi `REPORT_UPDATE` trực tiếp (`RESOLVED`), nhận `CRITICAL` & `ALL-CLEAR`. |
| **ESP32-S3 + KY-026 / MQ-2** | **TV3** | `Zone Beacon` (`DEV-A-F05-A-02`) | `F05-A` — *Phòng Kỹ thuật & Hành lang A* | Hơ lửa gần **KY-026** (hoặc gas bật lửa không đánh lửa gần **MQ-2**) → bật **Local Pre-Alarm** tại chỗ + tự gửi `SENSOR_FIRE`/`SENSOR_GAS` SOS → nhấn ACK tắt còi cục bộ → nhận `CRITICAL` toàn tầng → `ALL-CLEAR` xanh lá. |

---

## 2. Chuẩn bị trước khi lên phòng bảo vệ (`T-24 giờ` khi còn Internet)

### A. Tải gói cài đặt đa hệ điều hành (không cần cài Flutter SDK trên máy Windows/Android)

1. **Trên MacBook (đã build sẵn bản Release):**
   - Kiểm tra gói `aegis-app/build/macos/Build/Products/Release/AEGIS-EBS.app` (**51,5 MB**, đã ghim sẵn `certs/aegis-ca.crt` SHA-256 `50d228bc...9634a`), hoặc khởi chạy bằng `./run app` (thêm `--build` để build lại).
   - Build sẵn Maven & npm để chạy 100% offline:
     ```bash
     mvn -q -pl aegis-server,aegis-client -am -DskipTests install
     cd aegis-dashboard && npm install && cd ..
     ```
2. **Cho 2–3 Laptop Windows & 1–2 Điện thoại Android (qua GitHub Actions `.github/workflows/release-apps.yml`):**
   - Vào GitHub → **Actions** → **Release Apps** → **Run workflow** (hoặc tạo tag `v*`) để tải 2 gói dựng sẵn:
     - **`AEGIS-EBS-Windows-x64.zip`:** Giải nén vào thư mục không dấu (ví dụ `C:\AEGIS-EBS\`) trên Win 1, Win 2, Win 3 → bấm đúp `aegis_app.exe` chạy ngay! *(Dự phòng build cục bộ trên máy Windows có Flutter: chạy `powershell -ExecutionPolicy Bypass -File scripts\build-windows-app.ps1`.)*
     - **`AEGIS-EBS-Android.apk`:** Chép sang 1–2 điện thoại Android và cài trực tiếp (cho phép cài từ nguồn tin cậy & cấp quyền thông báo/chạy nền).
   - **Lưu ý Root CA:** Cả `AEGIS-EBS.app`, `AEGIS-EBS-Windows-x64.zip` và `AEGIS-EBS-Android.apk` đều ghim sẵn **Internal Root CA (`certs/aegis-ca.crt`)** khớp với MacBook (khi build CI bằng `ca_crt_b64` hoặc chép sidecar `aegis-ca.crt` đặt cạnh `aegis_app.exe` trên Windows).
3. **Kiểm tra mạch thật ESP32-S3 + KY-026 / MQ-2 (Pre-Defense Bench Check):**
   - Nạp firmware `firmware/zone-beacon` (`pio run -t upload` — đã biên dịch sạch **8/8 envs PASS**, RAM `18,0%`, Flash `21,0%`, kiểm tra nối dây `KY-026 DO=GPIO 14 / AO=GPIO 2`, `MQ-2 AO=GPIO 1` khớp [`huong-dan-lap-rap.md`](../hardware/parts/huong-dan-lap-rap.md)).
   - **Thử bench vật lý tại nhà trước giờ G:** cấp nguồn cổng `COM`, đợi **15 giây** hiệu chuẩn nền không khí sạch cho MQ-2 (`baselineMv >= 80 mV`), xác nhận để yên 2 phút không báo giả → hơ nhẹ bật lửa cách `KY-026` 5–10 cm (`>= 0,8 s`) xác nhận bật **Local Pre-Alarm** + gửi `SENSOR_FIRE` SOS → bấm ACK tắt còi cục bộ. *(Nếu chưa gắn cảm biến hoặc rút dây trên bàn bảo vệ, thiết kế `INPUT_PULLUP` + ngưỡng nền MQ-2 bảo đảm an toàn không báo giả; luôn có thể giữ nút **SOS vật lý 3 giây** làm phương án dự phòng tức thì.)*
4. **Mạng Hotspot 2,4 GHz cố định:** Đặt sẵn 1 điện thoại phát Hotspot 2,4 GHz đúng SSID/mật khẩu trong `firmware/zone-beacon/include/secrets.h` (iPhone: bật *Maximize Compatibility*). Trên Windows đặt mạng Hotspot là **Private network** và bấm **Allow** khi Firewall hỏi.

---

## 3. Khởi động tại phòng bảo vệ (`T-5 phút` — Zero-CLI & Pre-Flight 6 Đèn xanh)

1. **Nối toàn bộ 5+ thiết bị vào cùng 1 Hotspot 2,4 GHz.**
2. **Reset danh sách thiết bị demo sạch trên MacBook (1 lần trước buổi bảo vệ):**
   ```bash
   caffeinate -di &
   ./run demo reset DEV-A-F05-A-02 DEV-A-F05-B-01 DEV-A-F05-C-01 DEV-A-F07-A-01
   ```
   *(Để Roll-Call Tầng 5 chỉ tính đúng các thiết bị thật tham gia trình diễn — ví dụ `3/3` gồm ESP32 + Win 2 + Điện thoại — không bị nhiễu bởi 476 thiết bị seed ảo.)*
3. **Mở `AEGIS-EBS.app` trên MacBook (bấm đúp Finder hoặc `./run app`) → chọn tab `Máy chủ Mac`:**
   - Nếu mới chuyển từ Wi-Fi nhà sang Hotspot trường, app phát hiện IP LAN mới và tự chạy **`scripts/gen-server-cert.sh --reissue-server`** (chỉ tái ký `aegis-server.p12/.crt` bổ sung IP Hotspot, **giữ nguyên Internal Root CA `certs/aegis-ca.crt`** — không phải cài lại app hay nạp lại ESP32-S3!).
   - Bấm **`Khởi động Server (SQLite WAL)`** và **`Mở Web 3D Digital Twin (:5173)`** (mở toàn màn hình trên máy chiếu).
   - Bấm **`Hiện QR IP Server`** nếu cần cho Windows/Điện thoại quét nhanh IP mới.
4. **Kết nối các đầu cuối (Windows 1–3, Điện thoại 1–2, ESP32-S3):**
   - Trên **Win 1, Win 2, Win 3** & **Điện thoại**: mở `AEGIS-EBS` → bấm nút **`IP Server`** → chọn hồ sơ **`Lên trường (Hotspot)`** / quét QR / bấm **`Quét tìm LAN ngay (UDP :9999)`** → bấm **`Kiểm tra kết nối (4 bước)`** xác nhận **4/4 XANH** → **`Lưu & Kết nối`**.
     - **Win 1 (TV2):** Chuyển sang chế độ **`Command Console`**, đăng nhập `admin` / `admin-demo-secret`.
     - **Win 2 (TV3):** Đăng nhập `DEV-A-F05-B-01` / `device-demo-secret` → bấm nút đóng (`X`) để app **ẩn chạy nền xuống System Tray** (icon khiên xanh).
     - **Win 3 (TV4):** Đăng nhập `DEV-A-F07-A-01` / `device-demo-secret` (mở sẵn trên màn hình để Hội đồng thấy máy hoàn toàn im khi cháy Tầng 5).
     - **Điện thoại (TV3/TV1):** Đăng nhập `DEV-A-F05-C-01` / `device-demo-secret`.
   - **ESP32-S3 (TV3):** Cắm USB vào cổng `COM` → đợi 15 giây (hiệu chuẩn nền MQ-2 + UDP Discovery + TLS Internal Root CA) → màn TFT hiện **`TRUC TUYEN`**, đèn xanh sáng đứng.
5. **Bấm nút `Kiểm tra sẵn sàng (Pre-Flight 6 đèn xanh)` trên tab `Máy chủ Mac` của `AEGIS-EBS.app`:**
   - [ ] **Đèn 1 — IP LAN MacBook:** Hiện đúng IP Hotspot hiện tại.
   - [ ] **Đèn 2 — TLS SAN & Root CA:** `aegis-server.crt` chứa đúng IP Hotspot, giữ nguyên `aegis-ca.crt`.
   - [ ] **Đèn 3 — Cổng TLS `:9443` & Bridge `:9445`:** Đang phản hồi `OK`.
   - [ ] **Đèn 4 — Chuỗi Audit SHA-256:** `VALID` (0 lỗi toàn vẹn).
   - [ ] **Đèn 5 — Web 3D Digital Twin (`:5173`):** Sẵn sàng & WebSocket `TRỰC TIẾP`.
   - [ ] **Đèn 6 — Thiết bị `ONLINE`:** Đủ số thiết bị thật (`DEV-A-F05-A-02`, `DEV-A-F05-B-01`, `DEV-A-F05-C-01`, `DEV-A-F07-A-01`).

---

## 4. Kịch bản Demo Sống 4 Cảnh Liên hoàn (`05:30–12:30` · Đúng 7,0 phút)

*(Nối tiếp ngay sau `5,5 phút` chiếu 10 slide trọng tâm và trước `0,5 phút` Slide 17 Kết luận → tổng **13,0 phút**, vừa đẹp trong khung **12–15 phút**.)*

### Cảnh 1 (`05:30–06:30` · 1,0 phút · TV1) — Khởi chạy Zero-CLI, Pre-Flight 6 Đèn xanh & 3D Digital Twin

1. **TV1 trên MacBook (máy chiếu):** Đưa cửa sổ `AEGIS-EBS.app` tab **`Máy chủ Mac`** lên trước màn hình, bấm **`Kiểm tra sẵn sàng (Pre-Flight 6 đèn xanh)`**.
2. **Chỉ nhanh 3 ý đắt giá cho Hội đồng:**
   - **Zero-CLI & Đổi mạng Nhà ↔ Trường tự động:** App tự phát hiện IP Hotspot, tái ký `aegis-server.crt` bằng `--reissue-server` mà **không thay Internal Root CA**, nên 5+ thiết bị kết nối lại ngay lập tức.
   - **6/6 đèn xanh:** TLS `:9443`, Bridge `:9445`, chuỗi băm SHA-256 `VALID`, Web 3D `:5173` và danh sách thiết bị đang `ONLINE`.
3. Chuyển sang cửa sổ **Web 3D Digital Twin (`http://localhost:5173`)**: chỉ huy hiệu **`TRỰC TIẾP`**, chế độ **`⚡ Eco GPU`**, tòa nhà 10 tầng × 40 phòng thật đang ở trạng thái xanh an toàn.

---

### Cảnh 2 (`06:30–08:00` · 1,5 phút · TV3 + TV2) — Báo sự cố vận hành 2 chiều (`Facility Report` · ADR-0005)

*Mục tiêu: Chứng minh hệ thống hữu ích hằng ngày cho tòa nhà văn phòng và tách bạch rạch ròi sự cố vận hành khỏi báo khẩn sinh mạng SOS, giữ nguyên **đúng 26 bảng DB**.*

1. **TV3 trên Điện thoại (`Mobile Client`) hoặc Win 2:** Mở mục **`Báo sự cố vận hành (Facility Report)`**:
   - Loại sự cố: **`Mất mạng LAN / Wi-Fi`** (`NET_OUTAGE`).
   - **Điểm nhấn báo hộ phòng mất mạng:** Chọn **Tầng bị ảnh hưởng:** `Tầng 6` · **Phòng bị ảnh hưởng:** `F06-A` · **Thiết bị/Tài sản:** `SW-F06-01 / PC-06-03` · Ghi chú: *"Switch tầng 6A mất kết nối LAN, báo hộ từ phòng 5C"*.
   - Bấm **`Gửi báo cáo`** *(nhắc thêm: nếu máy gửi đang rớt LAN, app tự lưu hàng đợi SQLite cục bộ và gửi bù ngay khi có mạng)*.
2. **TV2 trên Win 1 (`Command Console` · Tab `Báo cáo vận hành`):**
   - Chỉ ngay sự phân tách: **Phòng máy gửi** (`F05-C`, lấy cứng từ phiên TLS chống giả mạo) ≠ **Phòng bị ảnh hưởng** (`F06-A`, tài sản `SW-F06-01`).
   - Chuyển trạng thái **`OPEN → Đang xử lý (IN_PROGRESS)`** → nhập ghi chú *"IT đang kiểm tra nguồn switch 6A"* → sau đó cập nhật **`Đã khắc phục (RESOLVED)`**.
3. **Quan sát đồng bộ 2 chiều thời gian thực:**
   - **Điện thoại (TV3 giơ màn hình):** Nhận ngay khung đẩy **`REPORT_UPDATE`** trực tiếp qua TLS chuyển thẻ sang **`Đã khắc phục (RESOLVED)`** kèm ghi chú của trực ban.
   - **MacBook Web 3D Twin (TV1 chỉ màn chiếu):** Hiện bảng **`Báo cáo vận hành (Facility)`** thẻ vàng tách biệt hoàn toàn khỏi thẻ đỏ `SOS`, cập nhật trạng thái live.

---

### Cảnh 3 (`08:00–11:00` · 3,0 phút · TV3 + TV2 + TV1) — Cảm biến thật KY-026 / MQ-2 → Local Pre-Alarm → Escalate `CRITICAL` → Mute 30s → Roll-Call → `ALL-CLEAR` → Biên bản Hậu kiểm

*Mục tiêu: Đỉnh cao ứng dụng thực tế & kỹ thuật — khép kín từ cảm biến phần cứng thật tới biên bản bàn giao có con dấu SHA-256.*

1. **Kích hoạt cảm biến thật trên ESP32-S3 (TV3 · 40 giây):**
   - Hơ nhẹ ngọn lửa bật lửa cách **KY-026** ~5–10 cm trong `>= 0,8 s` *(hoặc xì nhẹ khí gas bật lửa gần **MQ-2** `>= 1,5 s`; phương án dự phòng nếu cần: giữ nút SOS vật lý 3 giây)*.
   - **Quan sát tức thì (ADR-0006):**
     - **Tại ESP32-S3:** Lập tức bật **Local Pre-Alarm** — còi hú + LED đỏ nháy nhanh + màn TFT hiện khung đỏ **`CANH BAO CAM BIEN`**. TV3 nhấn nút/chạm **`CHAM DE TAT COI`** chứng minh người tại chỗ tắt được còi cục bộ.
     - **Tại các máy khác:** Win 2, Win 3 và Điện thoại **chưa bị báo động giả** — vì **Device không bao giờ tự broadcast**!
     - **Tại Win 1 (`Command Console`) & MacBook Web 3D Twin:** Lập tức nổi thẻ đỏ gắn huy hiệu **`🔥 CẢM BIẾN LỬA KY-026`** (`SENSOR_FIRE`, hoặc **`💨 CẢM BIẾN KHÍ MQ-2`**) kèm số đo thực tế từ phiên TLS của `F05-A`, **đồng thời thanh đếm ngược Positive Alarm Sequence (`10s → 9s → ...`)** xuất hiện ngay trên đầu màn hình!
   - **Điểm nhấn 3 chế độ cảm biến (`SensorAutoEscalator` · ADR-0006):**
     - **Chống báo giả:** Bấm **`✓ Hủy (Báo giả)`** trong vòng 10 giây → dừng ngay đếm ngược, không làm phiền tòa nhà, ghi log `SENSOR_AUTO_DISMISSED`.
     - **Tự động cứu người khi trực ban vắng mặt:** Hơ lửa/xì gas lần nữa rồi **rời tay khỏi bàn phím** — hết 10 giây (hoặc chuyển sang chế độ **`Tự phát ngay 0s`**), máy chủ **tự động phát `CRITICAL` (Lửa) / `EMERGENCY` (Gas)** tới toàn bộ máy trạm & bản đồ 3D mà không cần thao tác tay!
     - **Hoặc bấm `🚨 Phát ngay`** ngay trên thanh đếm ngược (hoặc `Escalate 1 chạm` nếu đang để chế độ `Thủ công HITL`).
2. **Quan sát đồng loạt khi cảnh báo `CRITICAL` kích hoạt (TV2 · 40 giây):**
   - **TV2 trên Win 1:** Mở hộp thư SOS → chọn thẻ `🔥 CẢM BIẾN LỬA KY-026` → bấm **`⚡ Xác minh & Phát cảnh báo ngay (Escalate 1 chạm)`** → chọn **Toàn tầng 5** → bấm **`Phát cảnh báo (PUBLISH)`**.
   - **Quan sát đồng loạt trên 5+ thiết bị:**
     - **MacBook 3D Twin (TV1):** Tầng 5 chuyển **đỏ nhấp nháy + beacon**, Tầng 7 vẫn xanh.
     - **Win 2 (`DEV-A-F05-B-01`, đang ẩn trong System Tray — TV3):** Tự động **bật bung cửa sổ toàn màn hình đỏ `CRITICAL` đè lên mọi ứng dụng** kèm còi báo động! TV3 bấm nút **`Tắt tiếng còi tạm thời (30s)`** → còi im để tập trung đọc hướng dẫn sơ tán, nhưng **khung đỏ vẫn khóa an toàn chưa tắt**.
     - **Điện thoại (Tầng 5):** Rung/chuông và hiện thẻ khẩn cấp đỏ `CRITICAL`.
     - **Win 3 (`DEV-A-F07-A-01`, Tầng 7 — TV4 chỉ màn hình):** **Hoàn toàn im lặng!** Chứng minh **Scoped Targeting** & Scoped Ed25519 Multicast lọc bỏ ngoài phạm vi.
     - **ESP32-S3 (`F05-A`):** Chuyển từ Local Pre-Alarm sang cảnh báo chính thức `CRITICAL` toàn tầng.
3. **Điểm danh an toàn 2 tầng (`Safety Roll-Call`) & Báo an toàn `ALL-CLEAR` (TV3 + TV2 · 50 giây):**
   - **TV3:** Bấm **`✓ XÁC NHẬN AN TOÀN (ACK_USER)`** trên Win 2 (chưa bấm trên ESP32) → **TV2 chỉ bảng Roll-Call trên Win 1:** phân biệt rõ **`Máy đã nhận (ACK_RECEIVED)`** vs **`Người xác nhận (ACK_USER)`**, chỉ đích danh đúng thiết bị chưa bấm kèm tên phòng (`DEV-A-F05-A-02 · F05-A`).
   - **TV3:** Bấm xác nhận trên ESP32-S3 & Điện thoại → Roll-Call nhảy tròn **`100%`**, danh sách chưa xác nhận trống sạch.
   - **TV2:** Bấm **`Báo an toàn (ALL-CLEAR)`** (ADR-0002: lệnh kép `ALERT_CANCEL` tombstone + `INFO/ALL_CLEAR` 10 phút ký CAP 1.2 XML-DSig) → toàn bộ Win 2, Điện thoại, ESP32-S3 và 3D Twin đồng loạt **tắt báo động, đóng khung đỏ, chuyển xanh lá `ALL-CLEAR`**.
4. **Xuất Biên bản Hậu kiểm Sự cố HTML/PDF & CSV (TV2 / TV1 · 50 giây):**
   - **TV2 trên Win 1 (`Command Console` · khung Roll-Call)** hoặc **TV1 trên Web 3D (Tab `Vận hành`):** Bấm **`Xuất Biên bản HTML/PDF`** (và **`Xuất CSV`**).
   - **Chiếu trang Biên bản Hậu kiểm lên màn hình chính:** chỉ rõ 4 thành phần chuẩn bàn giao Ban quản lý:
     1. Nhãn `SIMULATION / TRAINING`, siêu dữ liệu cảnh báo & lịch sử revision/`ALL-CLEAR`,
     2. Chỉ số độ trễ phân phối (`p50/p95/p99`) và bảng **Safety Roll-Call** chi tiết từng thiết bị/phòng,
     3. Danh sách **SOS (`🔥 Cảm biến lửa KY-026`)** & **Facility Report (`NET_OUTAGE`)** liên quan,
     4. **Con dấu toàn vẹn SHA-256 Audit Hash-Chain (`VALID`, số dòng, `headHash`)** kèm nút *In / Lưu PDF*.

---

### Cảnh 4 (`11:00–12:30` · 1,5 phút · TV2 + TV4) — Phòng thủ Chiều sâu & Kiểm chứng 70% Nền tảng LTM

*Mục tiêu: Khóa chặt điểm tối đa cho trục **70% Lập trình mạng** và bảo mật trên đường truyền.*

1. **Scoped RBAC đa tầng (`floor7` bị chặn Tầng 5, hợp lệ Tầng 7 — TV4 trên Terminal MacBook · 25 giây):**
   ```bash
   # 1. Phát sang Tầng 5 -> Server từ chối FORBIDDEN ngay trên tầng giao thức + ghi Audit:
   ./run operator publish --host 127.0.0.1 --user floor7 --password floor7-demo-secret \
     --floor 5 --priority WARNING --title "Thu phat trai tang" --body "Phai bi chan"

   # 2. Phát sang đúng Tầng 7 -> Hợp lệ! Chỉ Win 3 (F07-A) bật thẻ WARNING vàng, Tầng 5 im lặng:
   ./run operator publish --host 127.0.0.1 --user floor7 --password floor7-demo-secret \
     --floor 7 --priority WARNING --title "Kiem tra nguon IT Ops T7" --body "Chi tang 7 nhan"
   ```
2. **Thu hồi quyền cắt socket TLS tức thì `3,5 ms` (TV2 trên Win 1 Tab `Quản trị` · 20 giây):**
   - Khóa tài khoản `floor7` (`enabled = false`) → `SessionRegistry.closeUser()` đóng ngay mọi socket TLS đang mở (**đo thật `3,5 ms`**), mọi lệnh tiếp theo bị từ chối tức thì. *(Bật lại `enabled = true` sau khi demo nếu muốn.)*
3. **Chứng minh Chống sửa đổi 1 Byte Audit Hash-Chain (Sandbox an toàn — TV4 trên MacBook · 25 giây):**
   - Bấm nút **`Demo sửa 1 byte Audit (Sandbox)`** ngay trên tab `Máy chủ Mac` của `AEGIS-EBS.app` hoặc chạy lệnh:
     ```bash
     ./run demo tamper-check
     ```
   - Chỉ kết quả trên màn chiếu: tạo bản sao tạm read-only → bản gốc **`VALID (exit 0)`** → trigger chặn `UPDATE` trực tiếp → gỡ trigger trên bản sao tạm & sửa đúng **1 byte** (`'SUSPECT' → 'SUSPECt'`) → `AuditVerifyMain` bắt trúng **`BROKEN (exit 1)`** chỉ rõ số thứ tự `seq` và sai lệch SHA-256 → xóa bản sao tạm → **tệp `aegis.db` đang chạy còn nguyên vẹn byte-by-byte & `VALID`**.
4. **Chốt nhanh Bài 6, Bài 9 & Chuẩn mở OASIS CAP 1.2 XML-DSig (TV4 · 20 giây):**
   ```bash
   ./run rmi          # Bài 9: TLS Java RMI :9446 + JEP 290 ObjectInputFilter
   ./run archive      # Bài 6: TLS AlertArchive :9449 + ObjectInputStream + JEP 290
   curl -s http://127.0.0.1:9447/cap/active | head -n 25   # OASIS CAP 1.2 + W3C XML-DSig
   ```

> **Kết thúc Demo (`12:30`):** TV4 chuyển về **Slide 17 (Kết luận · `0,5 phút`)** chốt đúng 3 trụ cột và mời Hội đồng đặt câu hỏi (`13:00`).

---

## 5. Đòn chốt Q&A (Tùy chọn khi Hội đồng hỏi về Single Point of Failure) — Live `kill -9` Active-Standby HA Failover

Khi Hội đồng hỏi: *"Nếu máy chủ MacBook sập điện hoặc chết tiến trình giữa lúc khẩn cấp thì hệ thống có tê liệt không?"* — thực hiện màn **HA Failover thật** (chỉ mất ~45 giây nếu đã bật sẵn Primary/Standby):

1. **Chuẩn bị (nếu bật sẵn từ đầu hoặc chạy 2 tiến trình cục bộ):**
   - **Trên MacBook (Primary):** `./run ha-primary --ha-failover-ms 2500`
   - **Trên Win 3 (Standby — đã chép `certs/aegis-standby.p12` ký từ cùng Root CA):**
     ```powershell
     .\run.cmd ha-standby <IP-Mac>:9448 --lan-status --ha-failover-ms 2500
     ```
   - Xác nhận `curl -s http://<IP-Win3>:9447/healthz` trả `"role":"STANDBY","haEpoch":1`.
2. **Bấm đòn `kill -9` ngay trước mặt Hội đồng:**
   ```bash
   pkill -9 -f aegis.server.ServerMain
   ```
3. **Quan sát phép màu HA (`0` mất cảnh báo):**
   - **Win 3 Standby:** Tự thăng cấp thành **`PROMOTED`** với **`haEpoch: 1 → 2`** (chống split-brain, ghi `HA_PROMOTED` nối tiếp chuỗi băm SHA-256).
   - **Win 1, Win 2, Điện thoại & ESP32-S3:** Tự tái khám phá Standby qua UDP `:9999`, xác minh leaf cert Standby bằng **cùng Internal Root CA `aegis-ca.crt`**, tự nối lại TLS và `SYNC_REQUEST` (**đo chuẩn: `1,99 s` tiến trình · `2,39 s` mTLS · `3,63 s` ESP32-S3 thật · `9,998 s` xuyên máy Mac→Win, `0` mất tin**).
   - **TV2 trên Win 1:** Phát thử 1 cảnh báo `INFO` qua nút Standby mới → toàn bộ thiết bị nhận đủ, khẳng định **zero SPOF**!

---

## 6. Bảng Xử lý Sự cố nhanh (Contingency Plan)

| Tình huống tại phòng bảo vệ | Cách xử lý tức thì (< 15 giây) |
|---|---|
| **Hotspot đổi IP MacBook khiến Windows/Mobile báo lỗi TLS SAN** | Mở `AEGIS-EBS.app` → tab `Máy chủ Mac` → bấm **`Cập nhật SAN cho IP mới`** (hoặc chạy `bash scripts/gen-server-cert.sh certs aegis-demo --reissue-server --extra-san ip:<IP-Mac>`). Khởi động lại server; **không cần cài lại app hay nạp lại ESP32-S3**. |
| **Wi-Fi chặn UDP Discovery `:9999`** | Trên app Windows/Mobile bấm `IP Server` → chọn **Nhập IP thủ công** hoặc **Quét QR** từ MacBook → bấm **Test kết nối 4 bước** xác nhận 4/4 xanh. Trên ESP32-S3 đã có sẵn `AEGIS_FALLBACK_HOST`. |
| **Cảm biến KY-026 / MQ-2 chưa kịp nóng hoặc không mang bật lửa vào phòng** | Nhấn giữ **nút SOS vật lý 3 giây** trên ESP32-S3 (hoặc nút `BÁO KHẨN SOS` trên Win 2/Mobile) để kích hoạt luồng `SOS → 1-click Escalate` tương đương; đồng thời chiếu ảnh chụp bằng chứng thật `docs/evidence/app-v2/web-3d-twin-v2.png` & `post-incident-report.png`. |
| **Một laptop Windows bị tường lửa chặn** | Kiểm tra Windows Security → chuyển mạng Hotspot sang **Private**, hoặc dùng ngay **MacBook (`AEGIS-EBS.app`) + Web 3D Twin + Điện thoại + ESP32-S3** tiếp tục không gián đoạn. |
| **Quá giờ ở Cảnh 3** | Rút gọn Cảnh 4 còn **30 giây**: chỉ chạy `./run demo tamper-check` (chứng minh Audit SHA-256) và `./run rmi` (Bài 9), sau đó chốt ngay Slide 17. |
