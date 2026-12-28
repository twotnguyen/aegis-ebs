# Kịch bản Demo Bảo vệ Đầy đủ 5 Thiết bị: 1 MacBook + 3 Windows + 1 ESP32-S3 (SIMULATION / TRAINING ONLY)

> ⚠️ **SIMULATION / TRAINING ONLY.** Mọi kịch bản dưới đây là diễn tập học thuật cho đồ án học phần **CMP180 — Lập trình mạng máy tính (HUTECH)**. Hệ thống không thay thế tủ báo cháy, hệ thống phát thanh sơ tán hay thiết bị an toàn sinh mạng đã được chứng nhận. Tuyệt đối không phát cảnh báo giả tới người không tham gia buổi bảo vệ.

Tài liệu này mở rộng kịch bản chuẩn [`DEMO-DEFENSE-2MACHINES.md`](DEMO-DEFENSE-2MACHINES.md) cho đội hình đầy đủ **5 thiết bị thật cùng 1 mạng LAN / Wi-Fi 2,4 GHz**: **1 MacBook + 3 Laptop Windows + 1 mạch ESP32-S3 Zone Beacon**.

Ưu điểm lớn nhất của đội hình 5 thiết bị:
- **Mỗi máy 1 vai trò toàn màn hình** — không phải thu nhỏ hay Alt-Tab chung giữa `OperatorApp` và `ClientApp`.
- **Chứng minh trực quan Scoped Targeting & RBAC đa tầng** — phát cháy Tầng 5 thì Win 2 + ESP32 báo động còn **Win 3 ở Tầng 7 hoàn toàn im lặng**; tài khoản `floor7` bị chặn khi phát Tầng 5 (`FORBIDDEN`) nhưng phát hợp lệ sang Tầng 7 thì chỉ Win 3 nhận.
- **Sẵn sàng demo sống Active-Standby HA Failover xuyên máy** lúc Q&A (`kill -9` MacBook Primary → Win 3 Standby tự tiếp quản, toàn bộ đầu cuối tự nối lại, `0` mất tin).

---

## 1. Sơ đồ mạng & Phân vai 5 thiết bị (TV1–TV4)

```mermaid
flowchart LR
  subgraph MAC["Máy 1: MacBook (Cắm máy chiếu · TV1 & TV4)"]
    SRV["AegisServer Primary (Java 24 · 9 cổng mạng)<br/>TLS :9443 · WS :9444 · Bridge :9445 · RMI :9446<br/>HTTP CAP/Metrics :9447 · HA :9448 · Archive :9449<br/>UDP Discovery :9999 · Scoped Multicast :9998"]
    WEB["Web 3D Digital Twin (http://localhost:5173)<br/>Toàn màn hình chiếu · 7 tab · Eco GPU · 40 phòng"]
    CLI["Terminal CLI (TV4)<br/>floor7 RBAC · ./run rmi · ./run verify-audit · ./run archive"]
    SRV <--> WEB
  end

  NET(("1 Hotspot 2,4 GHz / LAN Offline chung<br/>(Tắt AP Isolation · Chỉ 1 Primary chạy)"))

  subgraph WIN1["Máy 2: Windows 1 (TV2 — Phòng trực & Quản trị)"]
    OP["JavaFX OperatorApp (Full màn hình)<br/>.\run.cmd operator-ui auto<br/>Đăng nhập: admin / admin-demo-secret"]
  end

  subgraph WIN2["Máy 3: Windows 2 (TV3 — Nhân viên Tầng 5)"]
    C5["JavaFX ClientApp (Full màn hình)<br/>DEV-A-F05-B-01 · F05-B (Văn phòng Kinh doanh)<br/>.\run.cmd client DEV-A-F05-B-01 auto"]
  end

  subgraph WIN3["Máy 4: Windows 3 (TV4 — Nhân viên Tầng 7 + HA Standby)"]
    C7["Cửa sổ 1: JavaFX ClientApp (Tầng 7)<br/>DEV-A-F07-A-01 · F07-A (Phòng Vận hành Hệ thống IT Ops)<br/>.\run.cmd client DEV-A-F07-A-01 auto"]
    HA["Cửa sổ 2 (Tùy chọn HA Q&A): Standby Server<br/>.\run.cmd ha-standby <IP-Mac>:9448 --lan-status"]
  end

  subgraph ESP["Thiết bị 5: ESP32-S3 Zone Beacon (TV3 — Phần cứng thật)"]
    HW["DEV-A-F05-A-02 · F05-A (Phòng Kỹ thuật & Hành lang A)<br/>Ghim aegis-ca.crt · TFT + 3 LED + Còi + ACK/SOS"]
  end

  SRV <--> NET
  NET <-->|"TLS :9443 + UDP :9999"| WIN1
  NET <-->|"TLS :9443 + Multicast :9998"| WIN2
  NET <-->|"TLS :9443 + Multicast :9998 + HA :9448"| WIN3
  NET <-->|"TLS :9443 + UDP :9999/9998"| ESP
```

### Bảng phân vai chi tiết từng thiết bị & thành viên

| Thiết bị | Phụ trách | Mã thiết bị / Tài khoản | Vị trí mô phỏng trong tòa nhà | Vai trò chính trong buổi demo |
|---|---|---|---|---|
| **MacBook** *(máy chiếu)* | **TV1** (3D) & **TV4** (CLI) | `AegisServer Primary` + Web 3D | Trung tâm chỉ huy & Bản sao số 3D | Chiếu 3D Twin toàn màn hình; chạy lệnh kiểm chứng RBAC (`floor7`), `./run rmi`, `./run verify-audit`, `./run archive`, `/cap/active`, `/metrics` |
| **ESP32-S3** *(cầm tay/đặt bàn)* | **TV3** | `DEV-A-F05-A-02` | `F05-A` — *Phòng Kỹ thuật & Hành lang A* | Thiết bị IoT thật: giữ nút **SOS 3 giây**, nháy đèn + còi theo mức ưu tiên, bấm nút xác nhận `ACK_USER`, màn hình xanh `ALL_CLEAR` |
| **Windows 1** | **TV2** | `OperatorApp` (`admin` / `admin-demo-secret`) | Phòng trực An ninh & Quản trị | Phát `WARNING`, xác minh SOS → `Escalate 1 chạm`, theo dõi bảng Điểm danh Roll-Call, `UPDATE rev 2`, `ALL-CLEAR`, quản trị Tab 3 (Search/Enroll/Khóa phiên) |
| **Windows 2** | **TV3** | `DEV-A-F05-B-01` | `F05-B` — *Văn phòng Kinh doanh* (Tầng 5) | Máy trạm nhân viên Tầng 5: nhận cảnh báo cùng ESP32, chứng minh ACK 2 tầng (`2/2`), tắt/mở app test `Retry → FAILED → Reconnect SYNC` |
| **Windows 3** | **TV4** | `DEV-A-F07-A-01` *(+ tùy chọn HA Standby)* | `F07-A` — *Phòng Vận hành Hệ thống (IT Ops)* (Tầng 7) | Chứng minh **không nhận nhầm** cảnh báo Tầng 5; nhận riêng cảnh báo hợp lệ của `floor7` tại Tầng 7; kiêm nút **Standby HA** cho phần demo failover Q&A |

> 💡 **Phương án thay thế nếu muốn cả 3 đầu cuối cùng reo trên Tầng 5:** Đổi thiết bị của Windows 3 từ `DEV-A-F07-A-01` sang `DEV-A-F05-C-01` (`F05-C` — *Phòng họp 5C*). Khi đó lệnh reset trên MacBook dùng `DEV-A-F05-A-02 DEV-A-F05-B-01 DEV-A-F05-C-01`, và bảng Điểm danh Roll-Call Tầng 5 sẽ là **`3/3`** thay vì **`2/2`**. Tài liệu bên dưới dùng cấu hình mặc định **Win 3 ở Tầng 7 (`DEV-A-F07-A-01`)** để Roll-Call Tầng 5 giữ tròn **`2/2`** (khớp slide) và có thêm điểm nhấn phân tách 2 tầng thật.

---

## 2. Checklist Chuẩn bị Pre-Flight (Bắt buộc trước giờ G)

### A. Trước khi ra khỏi nhà (khi còn Internet)

1. **Đồng bộ mã nguồn nhánh `main`** trên cả MacBook và 3 máy Windows. Đặt thư mục repo ở đường dẫn **không dấu, không dấu cách** (ví dụ `C:\code\aegis-ebs`).
2. **Build sẵn Maven & npm lúc còn Internet** để vào phòng bảo vệ chạy 100% offline không bị kẹt tải JAR:
   - **MacBook:**
     ```bash
     mvn -q -pl aegis-server,aegis-client -am -DskipTests install
     cd aegis-dashboard && npm install && cd ..
     ```
   - **Windows 1 & Windows 2** (PowerShell):
     ```powershell
     mvn -q -pl aegis-client -am -DskipTests install
     ```
   - **Windows 3** (PowerShell — build thêm `aegis-server` nếu sẽ chạy HA Standby):
     ```powershell
     mvn -q -pl aegis-client,aegis-server -am -DskipTests install
     ```
3. **Chuẩn bị mạng Wi-Fi 2,4 GHz cố định:**
   - Dùng **1 điện thoại phát Hotspot băng tần 2,4 GHz** đặt đúng **SSID và mật khẩu đã nạp trong `firmware/zone-beacon/include/secrets.h`** (iPhone: bật *Tối đa hóa khả năng tương thích* / *Maximize Compatibility*).
   - Không phụ thuộc Wi-Fi trường vì Wi-Fi trường thường bật *AP Isolation* (chặn các máy thấy nhau và chặn UDP broadcast/multicast) hoặc chặn cổng nội bộ.
4. **Kiểm tra tường lửa Windows (làm 1 lần trước khi lên bảng):**
   - Trên cả 3 máy Windows, bật mạng Hotspot sang chế độ **Private network** (không để Public), và khi Windows Defender Firewall hỏi quyền cho `java.exe`, chọn **Allow access (Private networks)**.

---

### B. Tại phòng bảo vệ (`T-10 phút`) — Cập nhật SAN Chứng chỉ TLS cho mạng mới

> 🚨 **MỤC SỐNG CÒN — ĐỌC KỸ TRƯỚC KHI CHẠY!**
> - `OperatorApp` và `ClientApp` bắt buộc kiểm tra **HTTPS SAN** (IP của server phải có trong chứng chỉ TLS). Nếu mạng Hotspot tại phòng bảo vệ cấp cho MacBook IP khác với IP ở nhà (ví dụ `172.20.10.2` thay vì `192.168.1.9`), **cả 3 máy Windows sẽ báo lỗi TLS handshake**.
> - **TUYỆT ĐỐI KHÔNG** chạy `bash scripts/gen-server-cert.sh --force` trơn (không có `--node`)! Lệnh đó sẽ tạo lại `aegis-ca.p12` mới khiến **ESP32-S3 bị từ chối TLS và buộc phải nạp lại firmware**.

**Thực hiện đúng 3 bước sau sau khi cả 5 thiết bị đã nối vào Hotspot:**

1. **Xem IP LAN của MacBook và Windows 3:**
   - Trên **MacBook**:
     ```bash
     IP_MAC="$(ipconfig getifaddr en0)"
     echo "IP_MAC=$IP_MAC"
     ```
   - Trên **Windows 3** (chỉ cần nếu demo HA Standby): chạy `ipconfig` trong PowerShell, lấy dòng `IPv4 Address` của card Wi-Fi (đặt tên là `<IP-Win3>`).

2. **Tái ký leaf cert trên MacBook bằng ĐÚNG Root CA hiện có (5 giây, KHÔNG cần nạp lại ESP32-S3):**
   ```bash
   # Bắt buộc: ký lại aegis-server.p12 bổ sung IP mới của MacBook (GIỮ NGUYÊN aegis-ca.p12!)
   bash scripts/gen-server-cert.sh certs aegis-demo --node server --force --extra-san "ip:$IP_MAC"

   # (Chỉ chạy thêm nếu dùng Windows 3 làm HA Standby):
   bash scripts/gen-server-cert.sh certs aegis-demo --node standby --force --extra-san "ip:<IP-Win3>"

   # Xác nhận IP mới đã xuất hiện trong Subject Alternative Name:
   openssl x509 -in certs/aegis-server.crt -noout -ext subjectAltName
   ```
   *(Phải thấy `EXISTS certs/aegis-ca.p12 (reusing Internal Root CA)` và `IP Address:<IP-Mac>` trong kết quả `openssl`.)*

3. **Chép chứng chỉ sang 3 máy Windows (qua USB hoặc AirDrop/Share LAN):**
   - **Cả 3 máy Windows (Win 1, Win 2, Win 3):** đảm bảo đã có đúng tệp công khai **`certs/aegis-truststore.p12`** từ MacBook (nếu trước đó đã chép cùng Root CA thì không cần chép lại; tuyệt đối không chép khóa riêng `aegis-server.p12` hay `aegis-ca.p12`).
   - **Riêng Windows 3 (nếu chạy HA Standby):** chép thêm tệp **`certs/aegis-standby.p12`** vừa ký ở bước 2 vào đúng đường dẫn `certs/aegis-standby.p12` trên Windows 3.

---

### C. Thứ tự khởi động 5 thiết bị (`T-3 phút` trước khi bấm giờ)

> ⚠️ **Quy tắc vàng:** Trong PowerShell trên Windows, **bắt buộc gõ `.\run.cmd ...`** (có `.\`). Chỉ duy nhất MacBook chạy Primary server — tuyệt đối không chạy `.\run.cmd` (không tham số) trên bất kỳ máy Windows nào kẻo làm nhiễu UDP Discovery.

#### Bước 1 — MacBook (Máy 1: Server Primary + 3D Twin)
```bash
caffeinate -di &
./run demo reset DEV-A-F05-A-02 DEV-A-F05-B-01 DEV-A-F07-A-01
```
Sau đó chọn **1 trong 2** lệnh khởi động:
- **Chạy chuẩn bảo vệ 12 phút (không cần HA):**
  ```bash
  ./run
  ```
- **Chạy có sẵn HA Primary (khuyến nghị nếu muốn sẵn sàng demo `kill -9` failover lúc Q&A):**
  ```bash
  ./run ha-primary --ha-failover-ms 2500
  ```
Đợi terminal in **`AEGIS EBS READY`**, mở trình duyệt **`http://localhost:5173`** ở chế độ toàn màn hình (F11 / Fullscreen) trên máy chiếu. Đợi huy hiệu góc phải chuyển xanh **`TRỰC TIẾP`**.

#### Bước 2 — ESP32-S3 (Thiết bị 5: `DEV-A-F05-A-02`)
- Cắm cáp USB cấp nguồn vào cổng có nhãn **`COM`** (không cắm cổng `USB`/OTG).
- Đợi ~5–10 giây: đèn xanh lá sáng đứng, màn hình TFT hiện dải xanh lá **`TRUC TUYEN`** (`DEV-A-F05-A-02`, `Khong co canh bao`).

#### Bước 3 — Windows 1 (Máy 2: `OperatorApp` — TV2)
Mở PowerShell tại thư mục gốc `aegis-ebs`:
```powershell
.\run.cmd operator-ui auto
```
- Trên thanh kết nối phía trên của `OperatorApp`, đăng nhập **`admin`** / **`admin-demo-secret`** → thanh trạng thái chuyển xanh **`TLS ONLINE · admin (SYSTEM_ADMIN) @ <IP-Mac>:9443`**, Tab `3. Quản trị hệ thống (Admin)` mở khóa.

#### Bước 4 — Windows 2 (Máy 3: `ClientApp` Tầng 5 — TV3)
Mở PowerShell tại thư mục gốc `aegis-ebs`:
```powershell
Remove-Item -Force -ErrorAction SilentlyContinue client-inbox-*.db*
.\run.cmd client DEV-A-F05-B-01 auto
```
- Kiểm tra góc trên hiện **`DEV-A-F05-B-01` · `Văn phòng Kinh doanh` · `ONLINE`** và dòng **Fast channel** nghe nhóm `239.10.10.10:9998`.

#### Bước 5 — Windows 3 (Máy 4: `ClientApp` Tầng 7 + Tùy chọn HA Standby — TV4)
- **Cửa sổ PowerShell 1 (`ClientApp` Tầng 7):**
  ```powershell
  Remove-Item -Force -ErrorAction SilentlyContinue client-inbox-*.db*
  .\run.cmd client DEV-A-F07-A-01 auto
  ```
  Kiểm tra hiện **`DEV-A-F07-A-01` · `Phòng Vận hành Hệ thống (IT Ops)` · `ONLINE`**.
- **Cửa sổ PowerShell 2 (chỉ mở nếu bước 1 MacBook chạy `./run ha-primary`):**
  ```powershell
  Remove-Item -Force -ErrorAction SilentlyContinue aegis-standby.db*
  .\run.cmd ha-standby <IP-Mac>:9448 --lan-status --ha-failover-ms 2500
  ```
  Đợi log hiện đã kết nối & đồng bộ snapshot từ Primary; kiểm tra nhanh trên MacBook:
  ```bash
  curl -s http://<IP-Win3>:9447/healthz
  # Kỳ vọng: {"status":"STANDBY","role":"STANDBY","db":false,"haEpoch":1,...}
  ```

### Bảng kiểm "6 Đèn xanh Sẵn sàng" trước khi thuyết trình

- [ ] **MacBook 3D Twin (`:5173`):** hiện **`TRỰC TIẾP`**, **`Đã kết nối 3`** (`DEV-A-F05-A-02`, `DEV-A-F05-B-01`, `DEV-A-F07-A-01`), **`CẢNH BÁO HOẠT ĐỘNG 0`**.
- [ ] **ESP32-S3:** màn hình TFT **`TRUC TUYEN`**, LED xanh đứng, còi im.
- [ ] **Windows 1 (`OperatorApp`):** **`TLS ONLINE · admin (SYSTEM_ADMIN)`**, đang mở sẵn Tab `1. Phát lệnh & Điểm danh`.
- [ ] **Windows 2 (`ClientApp`):** **`DEV-A-F05-B-01` `ONLINE`** (*Văn phòng Kinh doanh*).
- [ ] **Windows 3 (`ClientApp`):** **`DEV-A-F07-A-01` `ONLINE`** (*Phòng Vận hành Hệ thống IT Ops*).
- [ ] *(Nếu bật HA)* `http://<IP-Win3>:9447/healthz` trả `"role":"STANDBY"`, `"haEpoch":1`.

---

## 3. Kịch bản Demo Sống Chi tiết (6,0 Phút + Bonus Q&A HA)

Khớp khung **12,0 phút bảo vệ** (`00:00–05:30` Slide trọng tâm · **`05:30–11:30` Demo sống 3 Khối** · `11:30–12:00` Slide 17 Kết luận · Q&A có thêm Khối 4 HA Failover).

---

### KHỐI 1 (`05:30–09:00` · 3,5 phút) — Vận hành `WARNING` đa tầng & Vòng khẩn cấp 2 chiều (`SOS → Escalate → CRITICAL → Update → All-Clear`)

#### Cảnh 1A — Vận hành hằng ngày `WARNING` + Scoped Targeting + ACK 2 tầng sạch `2/2` (1,2 phút)

1. **TV2 trên Windows 1 (`OperatorApp` · Tab `1. Phát lệnh & Điểm danh`):**
   - Chọn **Mẫu SOP:** `POWER_OUTAGE` (*Cúp điện đột xuất*, mức **`WARNING`**).
   - Chọn **Tầng:** `5` · **Khu vực:** để trống *(Toàn tầng 5)*.
   - Bấm **`Phát cảnh báo (PUBLISH)`**.

2. **Chỉ cho Hội đồng quan sát đồng thời trên 5 thiết bị:**
   - **MacBook (TV1 chỉ màn chiếu):** Tầng 5 chuyển **vàng cam** theo thời gian thực qua WebSocket `status/1`; Tầng 7 giữ nguyên màu xanh an toàn. Di chuột qua phòng `F05-B` hiện tooltip **`F05-B — Văn phòng Kinh doanh`**.
   - **Windows 2 (`DEV-A-F05-B-01` — TV3):** Thẻ chuyển viền vàng `WARNING`, trạng thái `RECEIVED` (đã ghi bền SQLite trước khi gửi `ACK_RECEIVED`), dòng **Fast channel** tăng `signed hints` (Scoped Multicast Ed25519 Bài 8).
   - **ESP32-S3 (`DEV-A-F05-A-02` — TV3 giơ board lên):** Dải vàng `CANH BAO`, LED vàng nháy chậm, còi bíp 2 tiếng chậm.
   - **Windows 3 (`DEV-A-F07-A-01` — TV4 chỉ màn hình):** **Hoàn toàn im lặng, không nhận tin!** *(Nhấn mạnh: đúng phạm vi tầng/khu, Scoped Multicast lọc bỏ gói ngoài phạm vi ngay từ tầng UDP — không spam Tầng 7.)*

3. **Chứng minh tách bạch ACK 2 tầng (`ACK_RECEIVED` ≠ `ACK_USER`) trên Roll-Call `2/2`:**
   - **TV3 trên Windows 2:** Bấm **`✓ XÁC NHẬN AN TOÀN / ĐÃ ĐỌC (GỬI ACK_USER)`** *(chưa bấm trên ESP32)*.
   - **TV2 chỉ bảng Điểm danh (`ALERT_STATUS`) trên Windows 1:**
     - `Mục tiêu: 2` · `Máy đã nhận: 2` · **`Người xác nhận: 1`** · `Thất bại: 0`.
     - Danh sách chưa xác nhận chỉ đích danh đúng **`DEV-A-F05-A-02 (F05-A — Phòng Kỹ thuật & Hành lang A)`**.
   - **TV3 bấm nút XÁC NHẬN (hoặc chạm màn hình) trên ESP32-S3:** Còi im ngay, màn hình hiện `DA XAC NHAN` → bảng trên Windows 1 nhảy tròn **`Người xác nhận: 2/2`**, danh sách chưa xác nhận trống sạch.

---

#### Cảnh 1B — Vòng ứng phó khẩn cấp 2 chiều: `SOS → Escalate → CRITICAL → Update rev 2 → All-Clear` (2,3 phút)

1. **Báo sự cố từ hiện trường (`DEVICE_SOS` — TV3):**
   - **TV3 trên ESP32-S3:** Giữ nút **SOS** liên tục **3 giây** cho tới khi thanh đỏ chạy hết và màn hình báo `DA GUI SOS` *(hoặc bấm nút **`🆘 BÁO SỰ CỐ / SOS`** trên **Windows 2**, nhập *"Có mùi khói tại phòng kỹ thuật 5A"* và gửi)*.
   - **Quan sát:**
     - **MacBook 3D:** Hiện thẻ đỏ **`SOS TỪ THIẾT BỊ 1`** nhưng tòa nhà **chưa bật đỏ** (chống báo động giả — cần người trực ban xác minh).
     - **Windows 1 (`OperatorApp`):** Tab `2. Báo cáo SOS (1)` sáng số `1`, tự gắn đúng vị trí phòng từ phiên TLS (`F05-A — Phòng Kỹ thuật & Hành lang A`), không tin vị trí client tự khai.

2. **Xác minh & Nâng cấp 1 chạm (`Escalate → CRITICAL` — TV2):**
   - **TV2 trên Windows 1:** Mở tab **`2. Báo cáo SOS (1)`** → chọn dòng SOS → bấm **`⚡ Xác minh & Phát cảnh báo ngay (Escalate 1 chạm)`**.
   - Hệ thống tự điền form `CRITICAL` (`FIRE`) và chuyển về Tab 1.
   - **Lưu ý quan trọng cho TV2:** Nút Escalate mặc định chọn đúng khu `F05-A`. Để phát cho **Toàn tầng 5** (cả ESP32 lẫn Windows 2), **xóa/bỏ chọn ô `Khu vực`** *(chọn Toàn tầng 5)* rồi bấm **`Phát cảnh báo (PUBLISH)`**.
   - **Quan sát 5 thiết bị:**
     - **MacBook 3D:** Tầng 5 chuyển **đỏ nhấp nháy + beacon cảnh báo** (tùy chọn TV1 bấm nhanh `CẮT BỎ` / `TÁCH TẦNG` hoặc `BAN ĐÊM` 3 giây để khoe 3D Twin).
     - **Windows 2:** Popup khẩn cấp đỏ bật lên ngay kèm chuông.
     - **ESP32-S3:** Dải đỏ đậm `KHAN CAP - CRITICAL`, LED đỏ nháy rất nhanh (`120 ms`), còi 5 tiếng/3 giây liên hồi.
     - **Windows 3 (Tầng 7):** Vẫn an toàn, không bị làm phiền.

3. **Cập nhật hướng dẫn thoát nạn (`UPDATE rev 2` — TV2):**
   - **TV2 trên Windows 1:** Thêm vào ô `Hướng dẫn`: *"Cầu thang bộ A bị khóa, di chuyển theo thang bộ B"* → bấm **`Cập nhật (UPDATE)`**.
   - **Quan sát:** Cả Windows 2 (`Rev = 2`, giữ nguyên `alertId`) và ESP32-S3 cập nhật nội dung mới tức thì, không sinh cảnh báo trùng lặp.

4. **Kết thúc sự cố 1 chạm (`ALL-CLEAR` — ADR-0002 — TV2):**
   - **TV2 trên Windows 1:** Bấm **`Báo an toàn (ALL-CLEAR)`** (lệnh kép `ALERT_CANCEL` tombstone + `ALERT_PUBLISH` mức `INFO`, `ALL_CLEAR`, tự hết hạn 10 phút).
   - **Quan sát đồng loạt:**
     - **Windows 2:** Popup khẩn cấp đỏ **tự đóng ngay**, chuyển sang thẻ xanh lá **`✓ ĐÃ AN TOÀN · ALL-CLEAR`**.
     - **ESP32-S3:** Còi & đèn đỏ **tắt lập tức**, màn hình chuyển xanh lá **`ALL CLEAR / DA AN TOAN`**.
     - **MacBook 3D:** Tầng 5 chuyển xanh an toàn.

---

### KHỐI 2 (`09:00–10:30` · 1,5 phút) — Độ tin cậy mạng (`Retry → FAILED → Reconnect SYNC`) & Quy mô

1. **Giả lập máy trạm rớt mạng (`Retry` & `Reconnect SYNC` — TV3 + TV2):**
   - **TV3 trên Windows 2:** Bấm dấu `X` (hoặc `Ctrl+C` ở PowerShell) **đóng hẳn `ClientApp` `DEV-A-F05-B-01`**.
   - **TV2 trên Windows 1:** Chọn mẫu **`HAZMAT_LEAK`** (mức **`EMERGENCY`**), Tầng `5` (Toàn tầng 5) → bấm **`Phát cảnh báo (PUBLISH)`**.
   - **Quan sát:**
     - **ESP32-S3** nhận ngay (`RECEIVED`, đèn đỏ nháy `200 ms`, còi 3 tiếng/3s).
     - **Windows 2** đang tắt nên trên **Windows 1** (`ALERT_STATUS`) hoặc **MacBook Tab `2. Sự cố` / Tab `5. Phễu`**, máy `DEV-A-F05-B-01` chạy đúng lịch retry `3s / 6s / 12s` (tối đa 3 lần → `FAILED`, không trùng delivery).
   - **TV3 mở lại Windows 2:**
     ```powershell
     .\run.cmd client DEV-A-F05-B-01 auto
     ```
     - **Quan sát:** `ClientApp` tự gửi `SYNC_REQUEST` ngay khi kết nối lại, kéo về đúng bản tin `EMERGENCY` đang hiệu lực (trạng thái `RECEIVED`), và **tuyệt đối không hồi sinh** cảnh báo cháy `CRITICAL` đã bị hủy trước đó (tombstone).
   - **TV2 trên Windows 1:** Bấm **`Hủy (CANCEL)`** (hoặc **`ALL-CLEAR`**) để dọn sạch còi ESP32 trước khi sang Khối 3.

2. **Dẫn chứng số đo chịu tải thật (TV4 nói trong 20 giây):**
   - **Kiểm thử tự động:** **`695 / 695` PASS** (`609` Java + `61` Web Dashboard + `25` Python).
   - **Chịu tải Sharded Fanout (4 shard):** **`500 / 500` ACK (100%)**, `0` retry, publish `32,79 ms`, DB `p50=428,3 / p99=855,1 ms`.
   - **Ưu tiên cắt hàng đợi (E1):** 10.000 tin `INFO` đang nghẽn → `CRITICAL` tới đích trung vị **`176,5 ms`** vs `INFO` **`10,9 giây`**.
   - **Phần cứng ESP32-S3 thật:** **`12 / 12` (`H01–H12`) PASS**, `H10` rút điện mất Wi-Fi vẫn giữ bền 15 tin trong LittleFS (`3,26 s`).

---

### KHỐI 3 (`10:30–11:30` · 1,0 phút) — Phân quyền Scoped RBAC (Tầng 5 vs Tầng 7), Quản trị Admin, Audit SHA-256, TLS RMI/Archive & CAP 1.2

1. **Chứng minh Scoped RBAC 2 chiều siêu trực quan nhờ có Windows 3 ở Tầng 7 (TV4 trên MacBook):**
   - **Lệnh 1 — Bị chặn (`floor7` phát trái phép sang Tầng 5):**
     ```bash
     AEGIS_PASSWORD=floor7-demo-secret ./run operator publish \
       --user floor7 --floor 5 --zone A \
       --title "Test vuot quyen" --text "Phat sang Tang 5"
     ```
     → Server từ chối ngay ở tầng giao thức (**`FORBIDDEN`**) và ghi `DENIED` vào chuỗi Audit SHA-256.
   - **Lệnh 2 — Được phép (`floor7` phát đúng phạm vi Tầng 7 — điểm nhấn riêng của 3 máy Windows!):**
     ```bash
     AEGIS_PASSWORD=floor7-demo-secret ./run operator publish \
       --user floor7 --floor 7 --priority INFO --category PLANNED_MAINT \
       --title "Bao tri mang Tang 7" --text "Kiem tra switch phong IT Ops (SIMULATION)"
     ```
     → Server chấp nhận **`OK publish`** → **MacBook 3D** sáng xanh Tầng 7 và **CHỈ Windows 3 (`DEV-A-F07-A-01`) nhận tin**; Windows 2 và ESP32 ở Tầng 5 hoàn toàn không bị ảnh hưởng!

2. **Quản trị trực tiếp trên Windows 1 (`OperatorApp` · Tab `3. Quản trị hệ thống` — TV2):**
   - Gõ từ khóa vào ô tìm kiếm rồi bấm **`Lọc thiết bị`** (cho Hội đồng thấy lọc tầng DB + gợi ý ngân sách khung `<= 50 KiB` trong giới hạn `64 KiB` của EBSP/2.0).
   - Đăng ký thử `DEV-A-F05-C-99` (Tầng 5, khu C) → Server trả về **secret ngẫu nhiên OWASP Argon2id `19 MiB` đúng 1 lần duy nhất**.
   - Chọn tài khoản `floor7` rồi bấm **`Khóa / Mở tài khoản đang chọn`** → server gọi `SessionRegistry.closeUser()` cắt socket TLS tức thì (`3,5 ms`) và ghi audit trong cùng transaction. *(Bấm mở lại sau khi demo xong.)*

3. **TLS RMI (Bài 9) + Audit SHA-256 + TLS Archive (Bài 6) + CAP 1.2 XML-DSig (TV4 trên MacBook):**
   - Chạy 1 dòng trên Terminal MacBook:
     ```bash
     ./run rmi && ./run verify-audit --db aegis.db
     ```
     *(Xác nhận `rmi+tls://127.0.0.1:9446/EbsStats` với JEP 290 cả 3 phía và chuỗi băm kiểm toán **`VALID (intact)`**; có thể chạy thêm `./run archive` nếu Hội đồng hỏi Bài 6.)*
   - Mở nhanh 3 tab trình duyệt đã ghim sẵn trên MacBook:
     - `http://localhost:9447/cap/active` → Feed Atom **OASIS CAP 1.2** (`status=Exercise`, ký **XML-DSig RSA-SHA256**).
     - `http://localhost:9447/metrics` → Chỉ số **Prometheus** (`p50/p95/p99`).
     - `http://localhost:9445/api/health` → Xác nhận `"mode": "java-ebsp-bridge"` (100% Java, không Python runtime).

*(Kết thúc Khối 3: TV4 trình bày **Slide 17 — Kết luận** `11:30–12:00` và mời Hội đồng đặt câu hỏi.)*

---

### KHỐI 4 (Bonus cho phần Q&A — 1,5 phút) — Active-Standby HA Failover xuyên máy thật (`kill -9` Mac Primary → Win 3 Standby)

> Chỉ thực hiện khối này nếu ở Phần 2.C bạn đã bật MacBook bằng `./run ha-primary --ha-failover-ms 2500` và Windows 3 đã chạy cửa sổ 2 `.\run.cmd ha-standby <IP-Mac>:9448 --lan-status --ha-failover-ms 2500`.

1. **Cho Hội đồng thấy trạng thái Standby trước khi "rút phích" (TV4 trên MacBook):**
   ```bash
   curl -s http://<IP-Win3>:9447/healthz
   # Output: {"status":"STANDBY","role":"STANDBY","db":false,"haEpoch":1,"lastSyncAt":"..."}
   ```

2. **Bắn chết đột ngột tiến trình Primary trên MacBook (`kill -9` — TV4):**
   ```bash
   pkill -9 -f aegis.server.ServerMain
   ```
   > ⚠️ **Lưu ý kỹ thuật đã kiểm chứng trên `scripts/demo-web.sh`:** Khi `ServerMain` bị `kill -9`, script `./run ha-primary` cũng sẽ tự dừng tiến trình Vite (`:5173`) sau 1 giây. Nếu muốn tiếp tục chiếu 3D Twin nối sang Windows 3 ngay trên MacBook, gõ ngay lệnh sau trong Terminal MacBook (mất ~2 giây):
   > ```bash
   > (cd aegis-dashboard && npm run dev -- --host 127.0.0.1 --port 5173 --strictPort)
   > ```
   > rồi mở URL **`http://localhost:5173/?ws=ws://<IP-Win3>:9444`**.

3. **Quan sát Standby trên Windows 3 tự thăng cấp trong ~3–7 giây:**
   - Terminal Windows 3 in log thăng cấp **`HA_PROMOTED`** (`haEpoch=2`), mở cổng TLS `:9443` & WS `:9444`.
   - Kiểm tra lại healthz trên MacBook:
     ```bash
     curl -s http://<IP-Win3>:9447/healthz
     # Output: {"status":"UP","role":"PROMOTED","db":true,"haEpoch":2}
     ```
   - **Tự phục hồi không cần thao tác tay trên đầu cuối:**
     - **Windows 2 (`DEV-A-F05-B-01`)** và **Windows 3 (`DEV-A-F07-A-01`)** tự động UDP Discovery sang **`→ <IP-Win3>:9443 ONLINE`**!
     - **ESP32-S3 (`DEV-A-F05-A-02`)** tự chuyển sang `<IP-Win3>:9443` và lên **`TRUC TUYEN`** (~3,6 s, dùng chung Internal Root CA `aegis-ca.crt`).
   - **Phát thử trên máy chủ mới (TV2 trên Windows 1):**
     - Trên `OperatorApp`, bấm **`Ngắt kết nối`** → **`Kết nối TLS`** (giữ `Host: auto`) → tự động nối tới **`@ <IP-Win3>:9443`**, vẫn giữ nguyên danh sách SOS & thiết bị vừa enroll trước khi `kill -9`.
     - Phát 1 cảnh báo `WARNING` Tầng 5 → cả Windows 2, ESP32 và 3D Twin (`ws://<IP-Win3>:9444`) sáng vàng tức thì!
   - **Kiểm định chuỗi Audit liền mạch 0 mất bản ghi trên Windows 3:**
     ```powershell
     .\run.cmd verify-audit --db aegis-standby.db
     ```
     → Kết quả **`VALID (intact)`** xuyên suốt từ các bản ghi tạo trên MacBook Primary nối sang `RECOVERY` → `HA_PROMOTED` → cảnh báo mới trên Windows 3!

---

## 4. Xử lý sự cố trong 15 giây tại phòng bảo vệ (5 thiết bị)

| Sự cố phát sinh | Nguyên nhân | Cách xử lý ngay trong 15 giây |
|---|---|---|
| 3 máy Windows báo lỗi TLS (`No subject alternative names matching IP ...`) | Đổi sang mạng Hotspot mới nên IP MacBook chưa có trong SAN của `aegis-server.p12` | Trên MacBook chạy: `bash scripts/gen-server-cert.sh certs aegis-demo --node server --force --extra-san ip:$(ipconfig getifaddr en0)` (giữ nguyên Root CA, **không cần nạp lại ESP32**) rồi khởi động lại `./run` |
| Máy Windows chạy `auto` đứng mãi không tìm thấy server | Mạng chặn UDP Broadcast `:9999` hoặc card VPN/VMware chen ngang | Thay chữ `auto` bằng IP thật của MacBook: `.\run.cmd operator-ui <IP-Mac>` và `.\run.cmd client DEV-A-F05-B-01 <IP-Mac>` |
| PowerShell báo `run.cmd is not recognized` | Gõ thiếu tiền tố `.\` trong PowerShell | Luôn gõ **`.\run.cmd ...`** (hoặc dùng cửa sổ Command Prompt `cmd.exe`) |
| ESP32-S3 kẹt ở `Dang noi WiFi` hoặc `SAI THONG TIN` | Hotspot đang phát 5 GHz (ESP32 chỉ hỗ trợ **2,4 GHz**), hoặc bật ESP32 trước khi server `READY` | Bật *Maximize Compatibility* (2,4 GHz) trên điện thoại; chờ MacBook báo `READY` rồi bấm nút **RST** trên board ESP32 |
| `ClientApp` hiện lại cảnh báo cũ từ lần test trước | Còn file `client-inbox-*.db` cũ trên máy Windows | Tắt `ClientApp`, chạy `Remove-Item -Force client-inbox-*.db*` trong PowerShell rồi mở lại |
| 1 trong 3 máy Windows bị sập nguồn / rớt mạng bất ngờ | Hết pin hoặc trục trặc máy cục bộ | • Mất **Win 3**: chạy bình thường đúng kịch bản 2 máy (bỏ phần Tầng 7/HA).<br>• Mất **Win 2**: mở `.\run.cmd client DEV-A-F05-B-01 auto` trên Win 3.<br>• Mất **Win 1**: mở `OperatorApp` trên Win 2 hoặc dùng trực tiếp Tab **Vận hành** & **Quản trị** trên Web MacBook (`:5173`). |
| Cả Wi-Fi/Hotspot sập hoàn toàn không nối được máy nào | Mất sóng hoàn toàn | **Fallback 1 máy trên MacBook:** `./run demo reset DEV-A-F05-A-01` → `./run`, mở thêm `./run operator-ui 127.0.0.1` và `./run client DEV-A-F05-A-01 127.0.0.1` ngay trên MacBook |

---

## 5. Thẻ lệnh Copy-Paste Nhanh cho 4 Thành viên

### Tài khoản demo mặc định *(Lab Only)*

| Tài khoản | Mật khẩu | Vai trò | Phạm vi |
|---|---|---|---|
| `admin` | `admin-demo-secret` | `SYSTEM_ADMIN` | Toàn hệ thống + Admin Console |
| `secops` | `secops-demo-secret` | `SECURITY_OPERATOR` | Toàn tòa nhà `AEGIS-BLD-A` |
| `floor7` | `floor7-demo-secret` | `FLOOR_MANAGER` | **Chỉ Tầng 7** (phát Tầng 5 → `FORBIDDEN`) |
| `employee` | `employee-demo-secret` | `EMPLOYEE` | Chỉ nhận & `ACK_USER` |

### Lệnh tóm tắt theo từng máy

```bash
# ── MÁY 1: MACBOOK (TV1 & TV4) ──────────────────────────────────────────────
IP_MAC="$(ipconfig getifaddr en0)" && echo "IP_MAC=$IP_MAC"
# (Chỉ chạy 1 lần khi đổi mạng mới — GIỮ NGUYÊN Root CA cho ESP32):
bash scripts/gen-server-cert.sh certs aegis-demo --node server --force --extra-san "ip:$IP_MAC"

# Reset sạch về 3 thiết bị thật (ESP32 F05-A + Win2 F05-B + Win3 F07-A):
./run demo reset DEV-A-F05-A-02 DEV-A-F05-B-01 DEV-A-F07-A-01

# Khởi động (chọn 1 trong 2):
./run                                         # Chuẩn 12 phút
./run ha-primary --ha-failover-ms 2500        # Có sẵn HA Primary cho Q&A

# Lệnh Khối 3 (RBAC + RMI + Audit):
AEGIS_PASSWORD=floor7-demo-secret ./run operator publish --user floor7 --floor 5 --zone A --title "Test" --text "Sai pham vi"
AEGIS_PASSWORD=floor7-demo-secret ./run operator publish --user floor7 --floor 7 --priority INFO --category PLANNED_MAINT --title "Bao tri Tang 7" --text "Kiem tra IT Ops (SIMULATION)"
./run rmi && ./run verify-audit --db aegis.db
```

```powershell
# ── MÁY 2: WINDOWS 1 — OPERATOR (TV2 · PowerShell) ──────────────────────────
.\run.cmd operator-ui auto

# ── MÁY 3: WINDOWS 2 — CLIENT TẦNG 5 (TV3 · PowerShell) ─────────────────────
Remove-Item -Force -ErrorAction SilentlyContinue client-inbox-*.db*
.\run.cmd client DEV-A-F05-B-01 auto

# ── MÁY 4: WINDOWS 3 — CLIENT TẦNG 7 + HA STANDBY (TV4 · PowerShell) ────────
# Cửa sổ 1 (Client Tầng 7):
Remove-Item -Force -ErrorAction SilentlyContinue client-inbox-*.db*
.\run.cmd client DEV-A-F07-A-01 auto

# Cửa sổ 2 (Tùy chọn HA Standby — thay <IP-Mac> bằng IP của MacBook):
Remove-Item -Force -ErrorAction SilentlyContinue aegis-standby.db*
.\run.cmd ha-standby <IP-Mac>:9448 --lan-status --ha-failover-ms 2500
```

**Kết thúc buổi bảo vệ:** Bấm **`Báo an toàn (ALL-CLEAR)`** (hoặc **`Hủy`** hết cảnh báo đang chạy để tắt còi ESP32) rồi nhấn `Ctrl+C` trên các cửa sổ Terminal/PowerShell.
