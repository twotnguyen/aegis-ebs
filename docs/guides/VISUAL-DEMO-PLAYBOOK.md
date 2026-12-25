# Sổ tay Thực hành & Đối chiếu Trực quan AEGIS-EBS (36 Ảnh Chụp Thực Tế)

> [!CAUTION]
> **SIMULATION / TRAINING ONLY.** Đây là nguyên mẫu học thuật thuộc đồ án học phần **CMP180 — Lập trình mạng máy tính** (Đại học Công nghệ TP.HCM — **HUTECH**). Hệ thống **không** thay thế tủ báo cháy, hệ thống phát thanh sơ tán hay thiết bị an toàn sinh mạng đã được chứng nhận. Mọi cảnh báo trong quá trình thực nghiệm đều mang nhãn diễn tập (`simulation: true`, CAP `<status>Exercise</status>`); không phát cảnh báo giả tới người không tham gia thử nghiệm.

Tài liệu này là **sổ tay thực hành từng bước có ảnh chụp đối chiếu trực quan** cho toàn bộ tính năng của **AEGIS-EBS (Tier-2 `2A + Hybrid`)**. Bạn có thể tự chạy lại từng thao tác trên máy mình và so sánh trực tiếp màn hình thực tế với **36 ảnh chụp thật** (không chỉnh sửa, không cắt ghép) được ghi nhận trong phiên kiểm chứng sống đa thiết bị ngày 25/12/2026.

### Hồ sơ phiên kiểm chứng gốc (Baseline của 36 ảnh chụp)

| Thông số kiểm chứng | Giá trị thực đo |
|---|---|
| **Phiên bản mã nguồn** | Nhánh `main`, commit `8aab479` (Kiến trúc Tier-2 `2A + Hybrid` + Live QA Polish) |
| **Bộ kiểm thử tự động** | **`695 / 695` PASS** (`609` Java + `61` Dashboard `node --test` + `25` Python IT) |
| **Cấu hình 3 đầu cuối thực nghiệm** | **MacBook Primary** (`192.168.1.9`, Server + Web 3D Twin) · **Laptop Windows** (`192.168.1.7`, JavaFX `OperatorApp` & `ClientApp` `DEV-A-F05-B-01` + HA Standby) · **ESP32-S3 thật** (`DEV-A-F05-A-02`, Tầng 5 khu `F05-A`) + trình mô phỏng [`zone-beacon-simulator.html`](../hardware/zone-beacon-simulator.html) |
| **Chất lượng Web 3D & trình duyệt** | Độ phân giải Retina `2160×1350` (`1440×900 @ 1.5x`) · **`0` Console Error · `0` Console Warning · `0` Page Error · `0` Three.js Warning** |
| **Thời gian chạy kiểm chứng sống** | `2026-12-25 16:01:31Z – 16:31:18Z` (giờ địa phương `23:01 – 23:31`) · Failover xuyên máy **`7,25 s`** · Chuỗi kiểm toán **`153 / 153` VALID** |

---

## Mục lục nhảy nhanh

- [Bản đồ 36 ảnh chụp thực tế](#bản-đồ-36-ảnh-chụp-thực-tế)
- [Phần 0 — Chuẩn bị môi trường & Khởi động 3 thiết bị](#phần-0--chuẩn-bị-môi-trường--khởi-động-3-thiết-bị)
- [Phần 1 — Giao diện Web 3D Digital Twin trên MacBook (Tab 1 & Chế độ hiển thị)](#phần-1--giao-diện-web-3d-digital-twin-trên-macbook-tab-1--chế-độ-hiển-thị)
- [Phần 2 — Khởi chạy & Kết nối Desktop JavaFX trên Windows (OperatorApp & ClientApp)](#phần-2--khởi-chạy--kết-nối-desktop-javafx-trên-windows-operatorapp--clientapp)
- [Phần 3 — Luồng nghiệp vụ khép kín 2 chiều (SOS → Escalate → CRITICAL → Roll-Call → ACK 2 tầng → UPDATE rev 2 → ALL_CLEAR)](#phần-3--luồng-nghiệp-vụ-khép-kín-2-chiều-sos--escalate--critical--roll-call--ack-2-tầng--update-rev-2--all_clear)
- [Phần 4 — Chi tiết 6 Tab còn lại trên Web Command Center & Quản trị Windows OperatorApp Tab 3](#phần-4--chi-tiết-6-tab-còn-lại-trên-web-command-center--quản-trị-windows-operatorapp-tab-3)
- [Phần 5 — Đối chiếu trực quan 8 trạng thái màn hình mô phỏng ESP32-S3 Zone Beacon](#phần-5--đối-chiếu-trực-quan-8-trạng-thái-màn-hình-mô-phỏng-esp32-s3-zone-beacon)
- [Phần 6 — Luồng Active-Standby HA Failover xuyên 2 máy (kill -9 Mac Primary → Windows Standby)](#phần-6--luồng-active-standby-ha-failover-xuyên-2-máy-kill--9-mac-primary--windows-standby)
- [Phần 7 — Kiểm chứng CLI, Bảo mật RBAC, Giao thức CMP180 & Chế độ Enterprise Hybrid](#phần-7--kiểm-chứng-cli-bảo-mật-rbac-giao-thức-cmp180--chế-độ-enterprise-hybrid)
- [Phần 8 — Checklist đối chiếu nhanh & Xử lý sự cố thường gặp](#phần-8--checklist-đối-chiếu-nhanh--xử-lý-sự-cố-thường-gặp)

---

## Bản đồ 36 ảnh chụp thực tế

Toàn bộ 36 tệp ảnh nằm trong [`docs/evidence/playbook/`](../evidence/playbook/): **14 ảnh Web 3D trên MacBook** (`mac-01..14`), **14 ảnh JavaFX trên Windows** (`win-01..12`, gồm thêm 2 hộp thoại riêng `win-04a` & `win-10a`) và **8 ảnh mô phỏng phần cứng ESP32-S3** (`esp32-01..08`).

<details>
<summary><b>📋 Mở bảng danh mục đầy đủ 36 ảnh chụp đối chiếu</b></summary>

<br>

| STT | Tệp ảnh | Nhóm / Thiết bị | Mục trong sổ tay | Điểm kiểm chứng chính |
|---:|---|---|---|---|
| 01 | [`mac-01-twin-day.png`](../evidence/playbook/mac-01-twin-day.png) | Mac Web 3D | [Phần 1.1](#11-tổng-quan-ban-ngày-hud-tier-2--chú-giải-5-trạng-thái) | Tòa nhà 3D ban ngày, HUD `PRIMARY \| SQLite \| WS \| VI \| EN \| TRỰC TIẾP`, `⚡ ECO GPU`, ESP32-S3 online |
| 02 | [`mac-02-twin-cutaway.png`](../evidence/playbook/mac-02-twin-cutaway.png) | Mac Web 3D | [Phần 1.2](#12-chế-độ-cắt-bỏ-mặt-kính-cắt-bỏ--cutaway) | Chế độ `CẮT BỎ` bóc mặt kính để lộ 10 mặt sàn và lõi thang máy |
| 03 | [`mac-03-twin-explode.png`](../evidence/playbook/mac-03-twin-explode.png) | Mac Web 3D | [Phần 1.3](#13-chế-độ-tách-tầng-tách-tầng--explode) | Chế độ `TÁCH TẦNG` giãn cách 10 tầng theo trục dọc thấy rõ nội thất 40 phòng |
| 04 | [`mac-04-twin-night.png`](../evidence/playbook/mac-04-twin-night.png) | Mac Web 3D | [Phần 1.4](#14-chế-độ-ban-đêm-ban-đêm--night-sky-dome) | Chế độ `BAN ĐÊM` với Night Sky Dome, viền neon xanh và đèn đường ấm |
| 05 | [`mac-05-twin-en.png`](../evidence/playbook/mac-05-twin-en.png) | Mac Web 3D | [Phần 1.5](#15-chuyển-ngôn-ngữ-tức-thì-vi--en) | Giao diện chuyển hoàn toàn sang tiếng Anh (`LIVE`, `DIGITAL TWIN`, 7 tab EN) |
| 06 | [`win-01-operator-login.png`](../evidence/playbook/win-01-operator-login.png) | Windows JavaFX | [Phần 2.1](#21-màn-hình-khởi-chạy-operatorapp-trước-khi-kết-nối) | `OperatorApp` khởi chạy với `Host: auto`, `Port: 9443`, `CHƯA KẾT NỐI`, Tab 3 khóa |
| 07 | [`win-02-operator-tab1-compose.png`](../evidence/playbook/win-02-operator-tab1-compose.png) | Windows JavaFX | [Phần 2.2](#22-kết-nối-tls-thành-công-trusted-udp-discovery--internal-root-ca) | `TLS ONLINE · admin (SYSTEM_ADMIN) @ 192.168.1.9:9443`, 9 mẫu SOP, mở khóa Tab 3 |
| 08 | [`win-03-client-idle-online.png`](../evidence/playbook/win-03-client-idle-online.png) | Windows JavaFX | [Phần 2.3](#23-máy-trạm-nhân-viên-clientapp-trạng-thái-sẵn-sàng-online) | `DEV-A-F05-B-01` `ONLINE`, Multicast `239.10.10.10:9998`, hộp thư SQLite bền vững |
| 09a | [`win-04a-client-sos-dialog.png`](../evidence/playbook/win-04a-client-sos-dialog.png) | Windows JavaFX | [Bước 3.1](#bước-31-nhân-viên-gửi-báo-sự-cố-sos-từ-clientapp) | Hộp thoại `Báo sự cố khẩn cấp (DEVICE_SOS)` chọn loại sự cố & ghi chú vị trí |
| 09b | [`win-04-client-sos-sent.png`](../evidence/playbook/win-04-client-sos-sent.png) | Windows JavaFX | [Bước 3.1](#bước-31-nhân-viên-gửi-báo-sự-cố-sos-từ-clientapp) | Gửi `DEVICE_SOS` thành công kèm mã `0d49f63d-d921-490e-aa59-ec8da120419d` |
| 10 | [`win-05-operator-sos-inbox.png`](../evidence/playbook/win-05-operator-sos-inbox.png) | Windows JavaFX | [Bước 3.2](#bước-32-phòng-trực-nhận-báo-cáo-sos-thời-gian-thực-tab-2) | Tab `2. Báo cáo SOS (1)` hiện đúng tầng/phòng & nút `Escalate 1 chạm` |
| 11 | [`win-06-client-critical-popup.png`](../evidence/playbook/win-06-client-critical-popup.png) | Windows JavaFX | [Bước 3.3](#bước-33-escalate-1-chạm--popup-critical-bật-lên-trên-clientapp) | Popup `CRITICAL` rev 1 (`38113fb8...`) bật ngay với nút `Xác nhận an toàn (ACK_USER)` |
| 12 | [`mac-06-twin-critical-f05.png`](../evidence/playbook/mac-06-twin-critical-f05.png) | Mac Web 3D | [Bước 3.4](#bước-34-tòa-nhà-3d-bật-đỏ-tầng-5--thẻ-sos-trực-tiếp) | Tầng 5 đỏ rực (`4` khu), thẻ `SOS TỪ THIẾT BỊ 1`, `ACK_USER 0/48` |
| 13 | [`win-07-operator-rollcall-before-ack.png`](../evidence/playbook/win-07-operator-rollcall-before-ack.png) | Windows JavaFX | [Bước 3.5](#bước-35-điểm-danh-an-toàn-trước-khi-người-dùng-xác-nhận-ack_received--ack_user) | Roll-Call `48` mục tiêu, `2` máy nhận (`DEV-A-F05-A-02` ESP32 + `DEV-A-F05-B-01`), `0` `ACK_USER` |
| 14 | [`win-08-client-acked.png`](../evidence/playbook/win-08-client-acked.png) | Windows JavaFX | [Bước 3.6](#bước-36-nhân-viên-bấm-xác-nhận-an-toàn-ack_user--multicast-signed-hint) | `✓ BẠN ĐÃ XÁC NHẬN AN TOÀN`, Multicast `signed hints 1 (giả bị chặn 0)` |
| 15 | [`win-09-operator-rollcall-after-ack.png`](../evidence/playbook/win-09-operator-rollcall-after-ack.png) | Windows JavaFX | [Bước 3.7](#bước-37-điểm-danh-sau-ack_user--cơ-chế-retry-3s6s12s--failed) | `Người xác nhận 1`, `DEV-A-F05-B-01` biến mất khỏi danh sách chưa ACK, `46` máy offline → `FAILED` |
| 16a | [`win-10a-client-allclear-popup.png`](../evidence/playbook/win-10a-client-allclear-popup.png) | Windows JavaFX | [Bước 3.8](#bước-38-cập-nhật-update-rev-2--báo-an-toàn-all-clear-trên-clientapp) | Popup xanh lá `✓ ĐÃ AN TOÀN (ALL-CLEAR)` tái sử dụng mượt trên `ClientApp` |
| 16b | [`win-10-client-allclear.png`](../evidence/playbook/win-10-client-allclear.png) | Windows JavaFX | [Bước 3.8](#bước-38-cập-nhật-update-rev-2--báo-an-toàn-all-clear-trên-clientapp) | Thẻ xanh `✓ ĐÃ AN TOÀN · ALL-CLEAR` (`260afd59...`), xác nhận qua popup tái sử dụng |
| 17 | [`mac-07-twin-allclear.png`](../evidence/playbook/mac-07-twin-allclear.png) | Mac Web 3D | [Bước 3.9](#bước-39-tòa-nhà-3d-chuyển-xanh-an-toàn-đồng-bộ) | Tầng 5 xanh lá (`Bình thường / An toàn: 2`), thẻ `ALL-CLEAR` xanh lá |
| 18 | [`mac-08-tab2-incidents.png`](../evidence/playbook/mac-08-tab2-incidents.png) | Mac Web 3D | [Phần 4.1](#41-tab-2--sự-cố-dòng-thời-gian--phát-lại-timeline-replay) | `107` sự kiện trực tiếp (`RETRY_SCHEDULED`, `DELIVERY_FAILED`), thanh tua phát lại |
| 19 | [`mac-09-tab3-chaos.png`](../evidence/playbook/mac-09-tab3-chaos.png) | Mac Web 3D | [Phần 4.2](#42-tab-3--chaos-phòng-thí-nghiệm-mô-phỏng-giao-diện) | `C01 Bỏ ACK`, `C02 Trễ ACK`, `C04 Ngắt kết nối` + biểu ngữ minh bạch UI Mock |
| 20 | [`mac-10-tab4-reports.png`](../evidence/playbook/mac-10-tab4-reports.png) | Mac Web 3D | [Phần 4.3](#43-tab-4--báo-cáo-độ-trễ-phân-phối-p50p95p99--xuất-csvjson) | `37` mẫu đo, bảng Hiện tại/Nhỏ nhất/TB/Lớn nhất, 3 biểu đồ sparkline, xuất CSV/JSON |
| 21 | [`mac-11-tab5-funnel.png`](../evidence/playbook/mac-11-tab5-funnel.png) | Mac Web 3D | [Phần 4.4](#44-tab-5--phễu-phễu-phân-phối--tỷ-lệ-chuyển-đổi-theo-từng-cảnh-báo) | Phễu `48 → 2 → 2 → 1` và bảng `TẤT CẢ CẢNH BÁO` theo dõi 2 sự cố |
| 22 | [`mac-12-tab6-operator-web.png`](../evidence/playbook/mac-12-tab6-operator-web.png) | Mac Web 3D | [Phần 4.5](#45-tab-6--vận-hành-web-command-center-qua-java-webbridgeserver-9445) | Phiên `admin` Bearer RAM-only, đội máy `20` online (`1` im lặng), `Đã kết nối 22` |
| 23 | [`mac-13-tab7-admin-devices.png`](../evidence/playbook/mac-13-tab7-admin-devices.png) | Mac Web 3D | [Phần 4.6](#46-tab-7--quản-trị-cấp-phát-thiết-bị-argon2id--tìm-kiếm-tầng-db) | Đăng ký `DEV-PLAYBOOK-01` (mật khẩu 1 lần), lọc DB `PLAYBOOK` → `1 / 1` trên `481` thiết bị |
| 24 | [`mac-14-tab7-admin-audit.png`](../evidence/playbook/mac-14-tab7-admin-audit.png) | Mac Web 3D | [Phần 4.7](#47-tab-7--quản-trị-kiểm-tra-toàn-vẹn-chuỗi-audit-sha-256) | `Chuỗi toàn vẹn · 136 bản ghi · Head: cd9df48c5f5d` + nhật ký `DEVICE_ENROLLED` |
| 25 | [`win-11-operator-tab3-admin.png`](../evidence/playbook/win-11-operator-tab3-admin.png) | Windows JavaFX | [Phần 4.8](#48-quản-trị-trên-desktop-javafx-operatorapp-tab-3--giới-hạn-khung-64-kib) | `481/481` thiết bị, ngân sách `150 / 481` (`64 KiB`), quản lý Users & Grants RBAC |
| 26 | [`esp32-01-idle-online.png`](../evidence/playbook/esp32-01-idle-online.png) | ESP32-S3 Sim | [Trạng thái 5.1](#51-chờ-trực-tuyến-idle-online) | TFT `TRUC TUYEN` + `Khong co canh bao`, LED xanh đứng, còi tắt |
| 27 | [`esp32-02-warning.png`](../evidence/playbook/esp32-02-warning.png) | ESP32-S3 Sim | [Trạng thái 5.2](#52-cảnh-báo-mức-warning-rò-rỉ-nước-tầng-5) | Dải vàng `CANH BAO`, LED vàng nháy chậm, còi 2 tiếng, log `ACK_RECEIVED` |
| 28 | [`esp32-03-emergency.png`](../evidence/playbook/esp32-03-emergency.png) | ESP32-S3 Sim | [Trạng thái 5.3](#53-cảnh-báo-mức-emergency-sự-cố-điện-tầng-5) | Dải cam đỏ `KHAN CAP`, LED đỏ nháy nhanh, còi 3 tiếng |
| 29 | [`esp32-04-critical.png`](../evidence/playbook/esp32-04-critical.png) | ESP32-S3 Sim | [Trạng thái 5.4](#54-cảnh-báo-mức-critical-diễn-tập-cháy-tầng-5) | Dải đỏ đậm `KHAN CAP - CRITICAL`, LED đỏ nháy rất nhanh, còi 5 tiếng |
| 30 | [`esp32-05-acked.png`](../evidence/playbook/esp32-05-acked.png) | ESP32-S3 Sim | [Trạng thái 5.5](#55-đã-xác-nhận-tại-chỗ-ack_user) | Dòng xanh `DA XAC NHAN`, LED đỏ sáng đứng (tắt nháy), còi im |
| 31 | [`esp32-06-sos-sent.png`](../evidence/playbook/esp32-06-sos-sent.png) | ESP32-S3 Sim | [Trạng thái 5.6](#56-nhấn-giữ-nút-sos-vật-lý-3-giây-device_sos) | Dải đỏ chân màn hình `DA GUI SOS`, còi xác nhận, log `server xác nhận SOS` |
| 32 | [`esp32-07-all-clear.png`](../evidence/playbook/esp32-07-all-clear.png) | ESP32-S3 Sim | [Trạng thái 5.7](#57-hủy-cảnh-báo-trở-về-xanh-an-toàn-kèm-đối-chiếu-firmware-all_clear) | Hủy cảnh báo về `TRUC TUYEN` xanh lá + ghi chú đối chiếu banner `ALL CLEAR` trên firmware thật |
| 33 | [`esp32-08-offline-littlefs.png`](../evidence/playbook/esp32-08-offline-littlefs.png) | ESP32-S3 Sim | [Trạng thái 5.8](#58-mất-wi-fi-nhưng-vẫn-giữ-cảnh-báo-critical-trong-littlefs-h10) | Dải tím `MAT WIFI` vẫn duy trì trọn vẹn cảnh báo `CRITICAL` đã lưu flash |
| 34 | [`win-12-client-post-failover.png`](../evidence/playbook/win-12-client-post-failover.png) | Windows JavaFX | [Phần 6.4](#64-đối-chiếu-màn-hình-clientapp-sau-failover-và-chuỗi-audit-xuyên-máy) | Tự chuyển sang `192.168.1.7:9443` `ONLINE`, nhận & ACK cảnh báo mới sau `kill -9` |

</details>

---

## Phần 0 — Chuẩn bị môi trường & Khởi động 3 thiết bị

### 0.1. Yêu cầu tiên quyết (Pre-flight Checklist)

- **Phần mềm trên MacBook (Máy 1 — Server Primary & 3D Twin):** JDK 24+, Maven 3.9+, Node.js 20+ & npm.
- **Phần mềm trên Laptop Windows (Máy 2 — JavaFX & Standby HA):** JDK 24+, Maven 3.9+, Git for Windows (để `run.cmd` gọi Git Bash).
- **Mạng chung:** Cả MacBook, Laptop Windows và ESP32-S3 nối vào cùng mạng LAN hoặc Wi-Fi **2,4 GHz** (có hay không có Internet đều chạy được 100% LAN offline).
- **Đồng bộ chứng chỉ tin cậy (Internal Root CA):** Chép duy nhất tệp công khai **`certs/aegis-truststore.p12`** (chỉ chứa chứng chỉ Root CA công khai, **không** chứa khóa riêng) từ Máy 1 sang đúng đường dẫn `certs/aegis-truststore.p12` trên Máy 2. Nếu chạy cụm HA xuyên máy, tạo sẵn chứng chỉ node kèm SAN IP của cả 2 máy:
  ```bash
  bash scripts/gen-server-cert.sh certs aegis-demo --force \
    --extra-san ip:192.168.1.9 --extra-san ip:192.168.1.7
  bash scripts/gen-server-cert.sh certs aegis-demo --node standby --force \
    --extra-san ip:192.168.1.9 --extra-san ip:192.168.1.7
  ```
- **Tường lửa Windows:** Lần chạy đầu tiên, chọn **Allow access (Private networks)** cho `java.exe` trên Windows Defender Firewall để UDP Discovery (`:9999`), Multicast (`:9998`) và TLS (`:9443`) hoạt động thông suốt.

### 0.2. Lệnh khởi động từng thiết bị

**1. Trên MacBook (Máy 1 — Primary Server + Web 3D Command Center):**

```bash
# Chế độ tiêu chuẩn (480 thiết bị mẫu — giống ảnh chụp Phần 1–4 để thấy rõ cơ chế Retry 3s/6s/12s -> FAILED):
./run

# Hoặc chế độ trình diễn sạch 2 thiết bị thật (Roll-Call gọn 2/2, 0 FAILED khi bảo vệ):
./run demo reset DEV-A-F05-A-02 DEV-A-F05-B-01 && ./run

# Hoặc chế độ Active-Standby HA Primary (mở thêm cổng nhân bản TLS :9448 cho Phần 6):
./run ha-primary
```

Đợi terminal in `READY` rồi mở trình duyệt tại **`http://localhost:5173`**.

**2. Trên Laptop Windows (Máy 2 — mở 2 cửa sổ PowerShell riêng biệt):**

> [!WARNING]
> **Bắt buộc gõ `.\run.cmd` trong PowerShell — KHÔNG gõ trần `run.cmd`!** Windows PowerShell chặn thực thi file trong thư mục hiện tại nếu thiếu tiền tố `.\` (chỉ Command Prompt `cmd.exe` mới chấp nhận `run.cmd` trần).

```powershell
# Cửa sổ PowerShell 1 — Trung tâm Điều hành & Quản trị Desktop JavaFX (OperatorApp):
.\run.cmd operator-ui auto

# Cửa sổ PowerShell 2 — Máy trạm Nhân viên JavaFX (Tầng 5 · F05-B · Văn phòng Kinh doanh):
.\run.cmd client DEV-A-F05-B-01 auto
```

*(Nếu Wi-Fi phòng học bật AP Isolation chặn UDP broadcast `:9999`, thay `auto` bằng IP LAN thật của MacBook, ví dụ `.\run.cmd operator-ui 192.168.1.9` và `.\run.cmd client DEV-A-F05-B-01 192.168.1.9`.)*

**3. Thiết bị ESP32-S3 thật (`DEV-A-F05-A-02`) & Trình mô phỏng trình duyệt:**

- **Mạch thật:** Cắm cáp USB vào cổng **COM** trên board ESP32-S3 (`DEV-A-F05-A-02`, đặt tại Tầng 5 · `F05-A` · Phòng Kỹ thuật & Hành lang A). Board tự kết nối Wi-Fi 2,4 GHz → UDP Discovery `:9999` → bắt tay TLS ghim `certs/aegis-ca.crt` → đồng bộ UTC từ `SERVER_HELLO.serverTime` → màn hình TFT chuyển xanh **`TRUC TUYEN`**.
- **Không cần board thật (xem trước ngay trên trình duyệt):** Mở trực tiếp tệp [`docs/hardware/zone-beacon-simulator.html`](../hardware/zone-beacon-simulator.html) bằng Chrome/Edge/Safari để trải nghiệm đủ 8 trạng thái ở [Phần 5](#phần-5--đối-chiếu-trực-quan-8-trạng-thái-màn-hình-mô-phỏng-esp32-s3-zone-beacon).

### 0.3. Tài khoản demo mặc định *(Lab Only — tự nạp bằng OWASP Argon2id `19 MiB`)*

| Tài khoản | Mật khẩu mặc định | Vai trò (`Role`) | Phạm vi quyền hạn |
|---|---|---|---|
| `admin` | `admin-demo-secret` | `SYSTEM_ADMIN` | Toàn quyền: phát/cập nhật/hủy lệnh, quản trị user/grant/device, kiểm tra chuỗi Audit |
| `secops` | `secops-demo-secret` | `SECURITY_OPERATOR` | Phát/cập nhật/hủy cảnh báo toàn tòa nhà `AEGIS-BLD-A` |
| `floor7` | `floor7-demo-secret` | `FLOOR_MANAGER` | Chỉ được phát cảnh báo trong **Tầng 7** (phát sang Tầng 5 sẽ bị chặn `FORBIDDEN`) |
| `employee` | `employee-demo-secret` | `EMPLOYEE` | Chỉ nhận cảnh báo & xác nhận `ACK_USER`, không có quyền phát |
| `DEV-A-F{01..10}-{A..D}-{01..12}` | `device-demo-secret` | `DEVICE` | 480 thiết bị mẫu theo 10 tầng × 4 khu × 12 máy *(thêm `--unique-device-secrets` để cấp khóa riêng)* |

### 0.4. Bản đồ nhanh 9 dịch vụ mạng (+ Vite UI `:5173`)

| Cổng | Giao thức | Bind mặc định | Vai trò chính |
|---:|---|---|---|
| **`9443`** | TCP / TLS 1.3 *(opt. mTLS)* | `0.0.0.0` | Kênh EBSP/2.0 uy quyền duy nhất (Operator, Client, ESP32-S3, Simulator) · khung `<= 64 KiB` · TTL phiên TLS `8h` |
| **`9444`** | WS hoặc `wss://` (`--ws-tls`) | `127.0.0.1` | Luồng `status/1` thời gian thực cho 3D Digital Twin (kiểm `Origin` chặt) |
| **`9445`** | HTTP Loopback | `127.0.0.1` | Cầu nối Java `WebBridgeServer` (RAM-only Bearer TTL `30 phút`, `/api/health`, `/api/operator/*`, `/api/admin/*`) |
| **`9446`** | TLS RMI (`rmi+tls://`) | `127.0.0.1` | `EbsStatsService` chỉ đọc (Bài 9 CMP180 · JEP 290 cả 3 phía) |
| **`9447`** | HTTP | `127.0.0.1` | `/healthz`, `/metrics` (Prometheus), `/cap/{id}.xml` (OASIS CAP 1.2 XML-DSig) |
| **`9448`** | TCP / TLS *(opt. mTLS)* | `0.0.0.0` (HA) | Kênh nhân bản Active-Standby HA (`VACUUM INTO` + SHA-256 + `haEpoch`) |
| **`9449`** | TCP / TLS *(opt. mTLS)* | `127.0.0.1` | `AlertArchive` tuần tự hóa đối tượng (Bài 6 CMP180 · JEP 290 `ObjectInputFilter`) |
| **`9999`** | UDP Broadcast | `0.0.0.0` | `DISCOVER_EBS` (Bài 7 CMP180 · chống giả mạo bằng `nonce`/`serverId` trong `SERVER_HELLO`) |
| **`9998`** | UDP Multicast (`239.10.10.10`) | LAN NIC (TTL=1) | `ALERT_HINT` ký Ed25519 kèm phạm vi `floorNumber`/`zoneCode` (Bài 8 CMP180) |
| **`5173`** | HTTP (Vite Dev UI) | `localhost` | Giao diện Web 3D Digital Twin & Command Center (7 tab song ngữ VI/EN) |

---

## Phần 1 — Giao diện Web 3D Digital Twin trên MacBook (Tab 1 & Chế độ hiển thị)

Mở `http://localhost:5173` trên MacBook ngay sau khi `./run` (hoặc `./run ha-primary`) báo sẵn sàng. Bạn có thể xoay camera bằng chuột trái, cuộn chuột để phóng to/thu nhỏ, trỏ vào từng phòng để xem tên 40 phòng, hoặc bấm phím **`1–7`** để chuyển nhanh giữa 7 tab.

### 1.1. Tổng quan ban ngày, HUD Tier-2 & Chú giải 5 trạng thái

- **Thao tác thực hiện:** Mở `http://localhost:5173` ở tab mặc định **`Twin`** (phím `1`). Đảm bảo chế độ **`TỔNG QUAN`** đang sáng xanh ở thanh công cụ phía dưới.
- **Ảnh chụp đối chiếu:**

![Web 3D Digital Twin chế độ Tổng quan ban ngày](../evidence/playbook/mac-01-twin-day.png)

- **Dấu hiệu đạt chuẩn cần thấy trên màn hình:**
  - **Thanh điều hướng 7 tab phía trên:** `Twin` · `Sự cố` · `Chaos` · `Báo cáo` · `Phễu` · `Vận hành` · `Quản trị`.
  - **Cụm huy hiệu HUD góc trên bên phải:**
    - `PRIMARY` (xanh lá — vai trò HA hiện tại; khi chuyển sang Standby sẽ hiện `STANDBY`/`PROMOTED`),
    - `SQLite` (hoặc `PostgreSQL` khi chạy `./run postgres`),
    - `WS` (hoặc `WSS` khi bật `--ws-tls`),
    - `VI | EN` (chuyển ngôn ngữ tức thì),
    - `TRỰC TIẾP` (nền xanh lá — xác nhận đã nối WebSocket `:9444`).
  - **Nhãn diễn tập:** Hộp góc trên bên trái ghi `AEGIS TOWER B01 — BẢN SAO SỐ` kèm huy hiệu **`• MÔ PHỎNG`** (`10 TẦNG · 4 KHU/TẦNG · 40 KHU VỰC`).
  - **Bảng `TRẠNG THÁI KHU VỰC 40` (góc dưới trái — chú giải 5 màu):** Xanh lá `Bình thường / An toàn` · Xanh dương `Thông báo (INFO)` · Vàng `Cảnh báo (WARNING)` · Đỏ `Khẩn cấp / Nghiêm trọng` · Xám `Ngoại tuyến`. *(Trong ảnh thực tế này, mạch ESP32-S3 thật `DEV-A-F05-A-02` ở Tầng 5 đã tự lên mạng sẵn nên `CHỈ SỐ` báo **`Đã kết nối 1`**, tầng **`F05`** có chấm vàng biểu thị khu vực mới có một phần thiết bị online.)*
  - **Thanh công cụ đáy:** `TỔNG QUAN` · `CẮT BỎ` · `TÁCH TẦNG` · `BAN ĐÊM` · **`⚡ ECO GPU`** (đang bật màu xanh lá — tự hạ FPS về `0/2/10/30/60` theo tương tác để máy mát khi trình chiếu).
  - **Dòng trạng thái đáy:** `nguồn: trực tiếp ws://localhost:9444 · cập nhật lần cuối: ... · phím 1–7 đổi tab`.

### 1.2. Chế độ cắt bỏ mặt kính (`CẮT BỎ` / Cutaway)

- **Thao tác thực hiện:** Bấm nút **`CẮT BỎ`** trên thanh công cụ đáy.
- **Ảnh chụp đối chiếu:**

![Web 3D Digital Twin chế độ Cắt bỏ mặt kính](../evidence/playbook/mac-02-twin-cutaway.png)

- **Dấu hiệu đạt chuẩn cần thấy trên màn hình:** Nút **`CẮT BỎ`** chuyển nền xanh lam nổi bật; toàn bộ lớp kính mặt đứng tòa nhà biến mất hoàn toàn, để lộ rõ 10 bản sàn bê tông, hệ cột, lõi thang máy ở giữa và các điểm đánh dấu hành lang bên trong từng tầng.

### 1.3. Chế độ tách tầng (`TÁCH TẦNG` / Explode)

- **Thao tác thực hiện:** Bấm nút **`TÁCH TẦNG`** trên thanh công cụ đáy.
- **Ảnh chụp đối chiếu:**

![Web 3D Digital Twin chế độ Tách tầng](../evidence/playbook/mac-03-twin-explode.png)

- **Dấu hiệu đạt chuẩn cần thấy trên màn hình:** Nút **`TÁCH TẦNG`** sáng xanh; 10 tầng tòa nhà giãn tách theo trục thẳng đứng thành từng lớp có khoảng hở rộng, nhìn trực diện được bàn làm việc, phòng họp và vách ngăn trong 40 phòng mà không bị tầng trên che khuất.

### 1.4. Chế độ ban đêm (`BAN ĐÊM` / Night Sky Dome)

- **Thao tác thực hiện:** Bấm **`TỔNG QUAN`** để khép tòa nhà về dạng chuẩn, sau đó bấm **`BAN ĐÊM`**.
- **Ảnh chụp đối chiếu:**

![Web 3D Digital Twin chế độ Ban đêm với Night Sky Dome](../evidence/playbook/mac-04-twin-night.png)

- **Dấu hiệu đạt chuẩn cần thấy trên màn hình:** Nút **`BAN ĐÊM`** sáng xanh cùng **`⚡ ECO GPU`** vẫn bật; bầu trời chuyển sang vòm đêm sâu (*Night Sky Dome*), viền các tầng phát sáng nét xanh cyan, bảng hiệu `AEGIS TOWER` trên mái và dàn đèn cột quanh quảng trường sáng ánh vàng ấm, **`0` lỗi console / `0` cảnh báo Three.js**.

### 1.5. Chuyển ngôn ngữ tức thì (`VI | EN`)

- **Thao tác thực hiện:** Tắt chế độ ban đêm để quay về ban ngày, sau đó bấm **`EN`** trên cụm **`VI | EN`** ở góc trên phải (trạng thái được lưu vào `localStorage` với khóa `aegis.lang`).
- **Ảnh chụp đối chiếu:**

![Web 3D Digital Twin giao diện hoàn toàn tiếng Anh](../evidence/playbook/mac-05-twin-en.png)

- **Dấu hiệu đạt chuẩn cần thấy trên màn hình:** 100% nhãn giao diện chuyển sang tiếng Anh tức thì không cần tải lại trang: 7 tab thành `Twin | Incidents | Chaos | Reports | Funnel | Operator | Admin`, `TRỰC TIẾP` → `LIVE`, `• MÔ PHỎNG` → `• SIMULATION`, `CHỈ SỐ` → `METRICS`, `CẢNH BÁO HOẠT ĐỘNG` → `ACTIVE ALERTS`, `TRẠNG THÁI KHU VỰC` → `ZONE STATUS`, thanh đáy thành `OVERVIEW | CUTAWAY | EXPLODE | NIGHT | ⚡ ECO GPU`. Bấm lại **`VI`** để trở về tiếng Việt cho các phần tiếp theo.

---

## Phần 2 — Khởi chạy & Kết nối Desktop JavaFX trên Windows (`OperatorApp` & `ClientApp`)

Phần này thực hiện trên **Laptop Windows (`192.168.1.7`)** bằng 2 cửa sổ PowerShell đã chuẩn bị ở [Phần 0.2](#02-lệnh-khởi-động-từng-thiết-bị).

### 2.1. Màn hình khởi chạy `OperatorApp` trước khi kết nối

- **Thao tác thực hiện:** Tại PowerShell 1 trên Windows, chạy `.\run.cmd operator-ui auto`.
- **Ảnh chụp đối chiếu:**

![Windows JavaFX OperatorApp màn hình trước khi đăng nhập TLS](../evidence/playbook/win-01-operator-login.png)

- **Dấu hiệu đạt chuẩn cần thấy trên màn hình:**
  - Tiêu đề cửa sổ `AEGIS-EBS Operator & Admin Console (JavaFX · TLS)` và dải cảnh báo đỏ `⚠ SIMULATION / TRAINING ONLY — AEGIS-EBS DESKTOP OPERATOR CONSOLE (100% JAVA · EBSP/2.0 TLS) ⚠`.
  - Thanh kết nối mặc định điền sẵn `Host: auto`, `Port: 9443`, `Tài khoản: admin`; huy hiệu góc phải ghi **`CHƯA KẾT NỐI`**.
  - Tab `1. Phát lệnh & Điểm danh` và `2. Báo cáo SOS (0)` hiển thị, còn **`3. Quản trị hệ thống (Admin)` đang bị làm mờ/khóa** cho tới khi đăng nhập thành công bằng vai trò `SYSTEM_ADMIN`.

### 2.2. Kết nối TLS thành công (Trusted UDP Discovery + Internal Root CA)

- **Thao tác thực hiện:** Nhập mật khẩu `admin-demo-secret` vào ô `Mật khẩu` và bấm **`Kết nối TLS`**.
- **Ảnh chụp đối chiếu:**

![Windows JavaFX OperatorApp sau khi đăng nhập TLS thành công](../evidence/playbook/win-02-operator-tab1-compose.png)

- **Dấu hiệu đạt chuẩn cần thấy trên màn hình:**
  - Ứng dụng gửi gói UDP `DISCOVER_EBS` (`:9999`), nhận gợi ý địa chỉ `192.168.1.9`, mở phiên TLS `:9443` xác minh chứng chỉ `aegis-truststore.p12` (Internal Root CA + `HTTPS` SAN) và kiểm khớp `nonce`/`serverId` trong `SERVER_HELLO`.
  - Góc trên phải chuyển nền xanh lá: **`TLS ONLINE · admin (SYSTEM_ADMIN) @ 192.168.1.9:9443`**.
  - Dòng trạng thái xanh phía dưới form phát lệnh xác nhận: **`Kết nối TLS thành công (SYSTEM_ADMIN) · Trusted TLS discovery: AEGIS-BLD-A`**.
  - Tab **`3. Quản trị hệ thống (Admin)`** tự động mở khóa; danh sách `Mẫu SOP` cung cấp đủ **9 mẫu kịch bản thực tế** tòa nhà (cháy nổ, rò rỉ hóa chất, an ninh, y tế, cúp điện, mất mạng, rò rỉ nước, bảo trì, báo an toàn).

### 2.3. Máy trạm nhân viên `ClientApp` trạng thái sẵn sàng (`ONLINE`)

- **Thao tác thực hiện:** Tại PowerShell 2 trên Windows, chạy `.\run.cmd client DEV-A-F05-B-01 auto`.
- **Ảnh chụp đối chiếu:**

![Windows JavaFX ClientApp trạng thái ONLINE sẵn sàng](../evidence/playbook/win-03-client-idle-online.png)

- **Dấu hiệu đạt chuẩn cần thấy trên màn hình:**
  - Tiêu đề `AEGIS Workstation Client — SIMULATION — DEV-A-F05-B-01`, dòng thiết bị ghi rõ vị trí nhận từ server: **`Thiết bị: DEV-A-F05-B-01 (Tầng 5 · F05-B · Văn phòng Kinh doanh) → 192.168.1.9:9443`** cùng huy hiệu xanh **`ONLINE`**.
  - Dòng kênh nhanh multicast hiện: **`Fast channel: multicast 239.10.10.10:9998 đã tham gia — chờ hint ký Ed25519 (Trusted TLS discovery: AEGIS-BLD-A)`**.
  - Thẻ chính viền xanh lá **`BÌNH THƯỜNG - KHÔNG CÓ CẢNH BÁO`** / `Hệ thống sẵn sàng — Không có sự cố đang hiệu lực`.
  - Vùng bảng hộp thư xác nhận tệp hộp thư SQLite bền vững tại máy trạm; thanh đáy có đủ 3 nút: **`✓ Xác nhận dòng đang chọn (ACK_USER)`**, **`🆘 BÁO SỰ CỐ / SOS`**, **`Đồng bộ ngay (SYNC)`** và hộp kiểm `Âm thanh cảnh báo`.

---

## Phần 3 — Luồng nghiệp vụ khép kín 2 chiều (`SOS → Escalate → CRITICAL → Roll-Call → ACK 2 tầng → UPDATE rev 2 → ALL_CLEAR`)

Đây là chuỗi 9 bước liên hoàn chứng minh toàn bộ vòng đời ứng phó khẩn cấp 2 chiều giữa **Windows `ClientApp`**, **Windows `OperatorApp`**, **ESP32-S3 thật (`DEV-A-F05-A-02`)** và **MacBook 3D Digital Twin**.

### Bước 3.1. Nhân viên gửi báo sự cố SOS từ `ClientApp`

- **Thao tác thực hiện:** Trên cửa sổ `ClientApp` (Windows), bấm nút đỏ **`🆘 BÁO SỰ CỐ / SOS`**, chọn loại sự cố **`Phát hiện khói / cháy`**, nhập ghi chú *"Phát hiện khói gần phòng kỹ thuật tầng 5 (SIMULATION)"* rồi bấm gửi.
- **Ảnh chụp đối chiếu (Hộp thoại nhập SOS & Trạng thái sau khi gửi):**

![Hộp thoại Báo sự cố khẩn cấp DEVICE_SOS trên Windows ClientApp](../evidence/playbook/win-04a-client-sos-dialog.png)

![Windows ClientApp sau khi gửi SOS thành công](../evidence/playbook/win-04-client-sos-sent.png)

- **Dấu hiệu đạt chuẩn cần thấy trên màn hình:**
  - Thanh trạng thái màu vàng ngay trên hàng nút đáy xác nhận: **`✓ Đã gửi SOS tới Phòng trực (id: 0d49f63d-d921-490e-aa59-ec8da120419d)`** *(UUID thay đổi theo mỗi lần chạy)*.
  - Server tự gắn thông tin `Tầng 5 · F05-B · Văn phòng Kinh doanh` từ phiên TLS đã xác thực của `DEV-A-F05-B-01` (client không thể giả mạo vị trí tầng khác) và lưu bền SOS trong 30 phút qua restart.

### Bước 3.2. Phòng trực nhận báo cáo SOS thời gian thực (Tab 2)

- **Thao tác thực hiện:** Trên `OperatorApp` (Windows), bấm sang tab **`2. Báo cáo SOS (1)`** và chọn dòng SOS vừa hiện ra.
- **Ảnh chụp đối chiếu:**

![Windows OperatorApp Tab 2 hộp thư SOS thời gian thực](../evidence/playbook/win-05-operator-sos-inbox.png)

- **Dấu hiệu đạt chuẩn cần thấy trên màn hình:**
  - Nhãn tab tự tăng số đếm thành **`2. Báo cáo SOS (1)`**.
  - Bảng hiển thị đúng 1 bản ghi: `Thiết bị: DEV-A-F05-B-01` · `Tầng: 5` · `Zone: F05-B` · `Phòng / Khu vực: Văn phòng Kinh doanh` · `Ghi chú sự cố: Phát hiện khói / cháy — Phát hiện khói gần phòng kỹ thuật tầng 5...`.
  - Nút đỏ **`⚡ Xác minh & Phát cảnh báo ngay (Escalate 1 chạm)`** sẵn sàng kích hoạt (tránh phát cảnh báo tự động từ báo động giả mà không qua trực ban xác minh).

### Bước 3.3. Escalate 1 chạm → Popup `CRITICAL` bật lên trên `ClientApp`

- **Thao tác thực hiện:** Chọn dòng SOS của `DEV-A-F05-B-01` trên `OperatorApp` Tab 2 rồi bấm **`⚡ Xác minh & Phát cảnh báo ngay (Escalate 1 chạm)`** (và xác nhận hộp thoại). Quan sát màn hình `ClientApp`.
- **Ảnh chụp đối chiếu:**

![Windows ClientApp bật popup cảnh báo CRITICAL rev 1](../evidence/playbook/win-06-client-critical-popup.png)

- **Dấu hiệu đạt chuẩn cần thấy trên màn hình:**
  - Cửa sổ popup **`SIMULATION — Cảnh báo khẩn cấp`** lập tức bật lên trên cùng với dải tiêu đề đỏ đậm: **`⚠ CRITICAL — KHẨN CẤP TỪ SOS — F05-B (Văn phòng Kinh doanh)`**.
  - Phần chi tiết ghi rõ mã cảnh báo & phiên bản: **`Alert: 38113fb8-db11-488d-90d1-686109b58693 rev 1 | Mức độ: CRITICAL | Loại: FIRE | Hết hạn: —`**.
  - Ngay thời điểm nhận, `ClientApp` (và mạch **ESP32-S3 thật** trên bàn) đã tự lưu bền cảnh báo vào SQLite/LittleFS rồi tự động gửi tầng 1 **`ACK_RECEIVED`** về server, nhưng **chưa** gửi `ACK_USER` cho tới khi người dùng bấm **`Xác nhận an toàn (ACK_USER)`** (hoặc chọn `Để sau`).

### Bước 3.4. Tòa nhà 3D bật đỏ Tầng 5 + thẻ SOS trực tiếp

- **Thao tác thực hiện:** Nhìn sang màn hình MacBook (`http://localhost:5173`, tab `Twin`).
- **Ảnh chụp đối chiếu:**

![MacBook 3D Digital Twin Tầng 5 đỏ rực CRITICAL và thẻ SOS trực tiếp](../evidence/playbook/mac-06-twin-critical-f05.png)

- **Dấu hiệu đạt chuẩn cần thấy trên màn hình:**
  - Toàn bộ **4 khu vực của Tầng 5** trên mô hình 3D bật sáng đỏ rực; chấm `TẤT CẢ` và `F05` ở cột trái chuyển đỏ; bảng `TRẠNG THÁI KHU VỰC 40` báo **`Khẩn cấp / Nghiêm trọng: 4`**, `Ngoại tuyến: 36`.
  - Góc trên phải hiển thị thẻ viền đỏ **`SOS TỪ THIẾT BỊ 1`** (`SOS DEV-A-F05-B-01`, `Tầng 5 · khu F05-B · Văn phòng Kinh doanh`) kèm nút đỏ **`⚡ Phát cảnh báo ngay`** (cho phép Escalate trực tiếp từ Web nếu muốn).
  - Bảng **`CHỈ SỐ`**: **`Đã kết nối 2`** (ESP32-S3 + Windows ClientApp), `p50 (ms): 57`, `p95 (ms): 297`, `p99 (ms): 297`, `Số lần thử lại: 0`.
  - Bảng **`CẢNH BÁO HOẠT ĐỘNG 1`** có thanh đỏ: **`F05 KHẨN CẤP TỪ SOS — F05-B (Văn phòng Kinh doanh) · 0 FAILED · 46 unacked · ACK_USER 0/48`**.

### Bước 3.5. Điểm danh an toàn TRƯỚC khi người dùng xác nhận (`ACK_RECEIVED` ≠ `ACK_USER`)

- **Thao tác thực hiện:** Quay lại `OperatorApp` Tab 1 (`1. Phát lệnh & Điểm danh`) và bấm **`Làm mới điểm danh`**.
- **Ảnh chụp đối chiếu:**

![Windows OperatorApp bảng Điểm danh an toàn trước khi bấm ACK_USER](../evidence/playbook/win-07-operator-rollcall-before-ack.png)

- **Dấu hiệu đạt chuẩn cần thấy trên màn hình:**
  - Dòng trạng thái xanh dưới form phát lệnh xác nhận: **`ĐÃ PHÁT THÀNH CÔNG · alertId=38113fb8-db11-488d-90d1-686109b58693 · mục tiêu=48`**.
  - 4 thẻ đếm Roll-Call hiển thị chính xác sự tách bạch 2 tầng ACK:
    - **`Mục tiêu: 48`** (48 thiết bị Tầng 5 = 4 khu × 12 máy)
    - **`Máy đã nhận: 2`** (nền xanh dương — `ACK_RECEIVED`)
    - **`Người xác nhận: 0`** (nền xanh lá — `ACK_USER`, chưa ai bấm nút!)
    - **`Thất bại: 0`** (nền đỏ)
  - Trong bảng **`Danh sách thiết bị CHƯA bấm Xác nhận an toàn (ACK_USER)`**, bạn thấy **đồng thời cả 2 thiết bị thật**:
    - **`DEV-A-F05-A-02`** (`F05-A · Phòng Kỹ thuật & Hành lang A · RECEIVED · Đã nhận · Lần gửi 1`) ← **mạch phần cứng ESP32-S3 thật!**
    - **`DEV-A-F05-B-01`** (`F05-B · Văn phòng Kinh doanh · RECEIVED · Đã nhận · Lần gửi 1`) ← **máy trạm Windows JavaFX!**
  - 46 thiết bị Tầng 5 còn lại đang offline nên ở trạng thái **`RETRY_SCHEDULED`** (`Máy nhận: Chưa`, `Lần gửi: 2`), cho thấy lịch retry backoff `3s / 6s / 12s` đang chạy thật trên server.

### Bước 3.6. Nhân viên bấm Xác nhận an toàn (`ACK_USER`) + Multicast Signed Hint

- **Thao tác thực hiện:** Trên popup cảnh báo của `ClientApp` (Windows), bấm nút **`Xác nhận an toàn (ACK_USER)`** rồi quan sát cửa sổ chính `ClientApp`.
- **Ảnh chụp đối chiếu:**

![Windows ClientApp sau khi xác nhận an toàn ACK_USER và nhận multicast signed hint](../evidence/playbook/win-08-client-acked.png)

- **Dấu hiệu đạt chuẩn cần thấy trên màn hình:**
  - Popup đóng gọn; thẻ chính `🚨 TỐI KHẨN CẤP · CRITICAL · FIRE` (`Alert 38113fb8-db11-488d-90d1-686109b58693 · rev 1`) chuyển nút xác nhận sang trạng thái đã ghi nhận màu xám: **`✓ BẠN ĐÃ XÁC NHẬN AN TOÀN (ACK_USER ĐÃ GHI)`**.
  - Bảng hộp thư bên dưới cập nhật cột `Xác nhận` thành **`✓ Đã xác nhận`** và cột `Nhãn` là **`SIMULATION`**.
  - Dòng kênh nhanh multicast phía trên chứng minh **Bài 8 CMP180 (Scoped Ed25519 Multicast)** đã chạy thực tế qua LAN:
    `Fast channel: multicast 239.10.10.10:9998 — signed hints 1 (giả bị chặn 0), SYNC đánh thức 0 — cuối 38113fb8-db11-488d-90d1-686109b58693 rev 1 lúc 23:12:04`.

### Bước 3.7. Điểm danh SAU `ACK_USER` + Cơ chế Retry `3s/6s/12s → FAILED`

- **Thao tác thực hiện:** Đợi khoảng 20–25 giây để server hoàn tất hết 3 vòng thử lại cho các thiết bị offline, sau đó bấm **`Làm mới điểm danh`** trên `OperatorApp` Tab 1.
- **Ảnh chụp đối chiếu:**

![Windows OperatorApp Roll-Call sau khi DEV-A-F05-B-01 đã ACK_USER và 46 máy offline chuyển FAILED](../evidence/playbook/win-09-operator-rollcall-after-ack.png)

- **Dấu hiệu đạt chuẩn cần thấy trên màn hình:**
  - 4 thẻ đếm cập nhật chuẩn xác: **`Mục tiêu: 48`** | **`Máy đã nhận: 2`** | **`Người xác nhận: 1`** | **`Thất bại: 46`**.
  - Thiết bị **`DEV-A-F05-B-01` đã biến mất khỏi bảng chưa xác nhận** (vì nhân viên vừa bấm `ACK_USER` thành công).
  - **`DEV-A-F05-A-02` (ESP32-S3)** vẫn nằm trong danh sách với trạng thái `RECEIVED | Đã nhận | 1` (vì chưa bấm nút cứng GPIO 7 trên mạch).
  - Toàn bộ 46 thiết bị offline đã thử đủ **`Lần gửi: 4`** (1 lần đầu + 3 lần retry backoff `3s / 6s / 12s`) và chuyển chuẩn sang trạng thái **`FAILED`**.

### Bước 3.8. Cập nhật (`UPDATE rev 2`) → Báo an toàn (`ALL-CLEAR`) trên `ClientApp`

- **Thao tác thực hiện:**
  1. Trên `OperatorApp` Tab 1 (giữ nguyên `Alert ID: 38113fb8-db11-488d-90d1-686109b58693`), sửa ô `Hướng dẫn` thành *"CẬP NHẬT REV 2: Đã xác định vị trí khói gần phòng kỹ thuật tầng 5. Toàn bộ nhân viên tầng 5 tiếp tục sơ tán theo cầu thang bộ A, không dùng thang máy! (MÔ PHỎNG)"* rồi bấm nút cam **`Cập nhật (UPDATE)`**. *(Bản cập nhật giữ nguyên UUID, tăng `revision=2` — có thể đối chiếu lại ở [Phần 7.3](#73-tls-alertarchive-9449-bài-6-cmp180--tuần-tự-hóa-đối-tượng-qua-tls--jep-290) và [Phần 7.5](#75-chuẩn-mở-oasis-cap-12-ký-số-w3c-enveloped-xml-dsig).)*
  2. Tiếp tục bấm nút xanh lá **`Báo an toàn (ALL-CLEAR)`** (mẫu lệnh kép **ADR-0002**: tự động hủy cảnh báo `CRITICAL` hiện hành bằng tombstone và phát cảnh báo mới mức `INFO` loại `ALL_CLEAR` tự hết hạn sau 10 phút).
  3. Trên popup xanh bật lại ở `ClientApp`, bấm **`Xác nhận an toàn (ACK_USER)`** (kiểm chứng `PopupActionController` tái sử dụng mượt qua nhiều chu kỳ liên tiếp mà không deadlock AWT).
- **Ảnh chụp đối chiếu (Popup xanh lá ALL-CLEAR & Màn hình chính sau khi bấm xác nhận):**

![Popup xanh lá ĐÃ AN TOÀN ALL-CLEAR trên Windows ClientApp](../evidence/playbook/win-10a-client-allclear-popup.png)

![Windows ClientApp trạng thái Báo an toàn ALL-CLEAR đã xác nhận](../evidence/playbook/win-10-client-allclear.png)

- **Dấu hiệu đạt chuẩn cần thấy trên màn hình:**
  - Thẻ đỏ `CRITICAL` biến mất; hộp thư thay bằng thẻ xanh lá **`✓ ĐÃ AN TOÀN · ALL-CLEAR · ALL_CLEAR`** mang mã cảnh báo mới **`Alert 260afd59-dc61-4c77-baf6-66a28027694d · rev 1 · Hết hạn: 2026-12-25T16:23:25.387542400Z`** (tự hết hạn đúng 10 phút).
  - Tiêu đề **`ĐÃ AN TOÀN (ALL-CLEAR) — SỰ CỐ ĐÃ ĐƯỢC KHẮC PHỤC`**, nút chuyển **`✓ BẠN ĐÃ XÁC NHẬN AN TOÀN (ACK_USER ĐÃ GHI)`**, bảng hộp thư còn duy nhất dòng `INFO | ALL_CLEAR | ✓ Đã xác nhận | SIMULATION` (bản `CRITICAL` cũ đã bị hủy tombstone, không bị hồi sinh khi `SYNC`).

### Bước 3.9. Tòa nhà 3D chuyển xanh an toàn đồng bộ

- **Thao tác thực hiện:** Nhìn sang màn hình MacBook (`http://localhost:5173`, tab `Twin`).
- **Ảnh chụp đối chiếu:**

![MacBook 3D Digital Twin Tầng 5 chuyển xanh an toàn sau ALL-CLEAR](../evidence/playbook/mac-07-twin-allclear.png)

- **Dấu hiệu đạt chuẩn cần thấy trên màn hình:**
  - Tầng 5 trên mô hình 3D tắt hoàn toàn ánh đỏ, chuyển về trạng thái an toàn; bảng `TRẠNG THÁI KHU VỰC 40` ghi **`Bình thường / An toàn: 2`** (khu `F05-A` và `F05-B`), **`Khẩn cấp / Nghiêm trọng: 0`**, `Ngoại tuyến: 38`.
  - Thẻ **`CẢNH BÁO HOẠT ĐỘNG 1`** đổi sang viền xanh lá: **`F05 ĐÃ AN TOÀN (ALL-CLEAR) — SỰ CỐ ĐÃ ĐƯỢC KHẮC PHỤC · 0 FAILED · 46 unacked · ACK_USER 1/48`**.

---

## Phần 4 — Chi tiết 6 Tab còn lại trên Web Command Center & Quản trị Windows `OperatorApp` Tab 3

Tiếp nối ngay trên phiên đang chạy, bấm lần lượt các phím **`2 → 7`** trên Web Command Center (`http://localhost:5173`) và chuyển sang **Tab 3** trên Windows `OperatorApp` để kiểm chứng toàn bộ khả năng quan sát, mô phỏng, điều hành và quản trị.

### 4.1. Tab 2 — `Sự cố` (Dòng thời gian & Phát lại Timeline Replay)

- **Thao tác thực hiện:** Bấm tab **`Sự cố`** (phím `2`). Có thể bấm nút **`▶`** (tốc độ `1x` hoặc chỉnh tốc độ) để tua phát lại toàn bộ diễn biến lên mô hình 3D, hoặc bấm **`Xuất JSON` / `Xuất CSV`**.
- **Ảnh chụp đối chiếu:**

![Web Dashboard Tab 2 Dòng thời gian sự cố trực tiếp](../evidence/playbook/mac-08-tab2-incidents.png)

- **Dấu hiệu đạt chuẩn cần thấy trên màn hình:**
  - Tiêu đề **`DÒNG THỜI GIAN SỰ CỐ`** kèm huy hiệu **`107`** và **`NGUỒN TRỰC TIẾP`**.
  - Bộ điều khiển phát lại (`|<`, `<<`, `▶`, `>>`, `1x`, thanh trượt `0 / 107`) và đủ 4 nút `Tải sự cố demo`, `Xóa`, `Xuất JSON`, `Xuất CSV`.
  - Nhật ký từng sự kiện hiển thị theo thời gian thực với nhãn màu **`RETRY_SCHEDULED`** (vàng cam) và **`DELIVERY_FAILED`** (đỏ) gắn đúng mã `INC-260afd59-dc61-...` cùng khu vực `F05-B`/`F05-C`/`F05-D`.

### 4.2. Tab 3 — `Chaos` (Phòng thí nghiệm mô phỏng giao diện)

- **Thao tác thực hiện:** Bấm tab **`Chaos`** (phím `3`).
- **Ảnh chụp đối chiếu:**

![Web Dashboard Tab 3 Điều khiển Chaos mô phỏng giao diện](../evidence/playbook/mac-09-tab3-chaos.png)

- **Dấu hiệu đạt chuẩn cần thấy trên màn hình:**
  - Tiêu đề **`ĐIỀU KHIỂN CHAOS`** (`LỆNH MÔ PHỎNG`) và hộp cảnh báo minh bạch màu vàng: **`CHẾ ĐỘ MÔ PHỎNG GIAO DIỆN (UI Mock) — Không phải lỗi mạng thật. Để thử lỗi mạng thật (Drop ACK → Retry 3s/6s/12s → FAILED), dùng nút Demo thử lại ở tab Operator.`**
  - Đủ 3 kịch bản bật/tắt trực tiếp: **`C01 · Bỏ ACK`**, **`C02 · Trễ ACK`** (thanh kéo `500 ms`), **`C04 · Ngắt kết nối`** (thanh kéo `20%`), nút **`Tắt tất cả`**, **`Về nguồn trực tiếp`**, huy hiệu `nguồn: live` và bảng **`NHẬT KÝ LỆNH`** ở dưới.

### 4.3. Tab 4 — `Báo cáo` (Độ trễ phân phối p50/p95/p99 & Xuất CSV/JSON)

- **Thao tác thực hiện:** Bấm tab **`Báo cáo`** (phím `4`).
- **Ảnh chụp đối chiếu:**

![Web Dashboard Tab 4 Báo cáo độ trễ phân phối p50/p95/p99](../evidence/playbook/mac-10-tab4-reports.png)

- **Dấu hiệu đạt chuẩn cần thấy trên màn hình:**
  - Tiêu đề **`BÁO CÁO ĐỘ TRỄ PHÂN PHỐI`** kèm huy hiệu **`37 MẪU`** và cửa sổ lấy mẫu `23:02:25 → 23:14:07 · lấy mẫu từ mọi snapshot/delta`.
  - Bảng thống kê 4 cột (`HIỆN TẠI`, `NHỎ NHẤT`, `TRUNG BÌNH`, `LỚN NHẤT`) cho `Đã kết nối`, `p50 (ms)`, `p95 (ms)`, `p99 (ms)`, `Số lần thử lại` (`p50` hiện tại `297 ms`, `p95`/`p99` phản ánh độ trễ chu kỳ sau khi mở `ALL-CLEAR`).
  - 3 đường biểu đồ xu hướng (sparkline) xanh lá (`p50`), vàng (`p95`), đỏ (`p99`) và 3 nút **`Xuất chỉ số CSV`**, **`Xuất chỉ số JSON`**, **`Đặt lại cửa sổ`**.

### 4.4. Tab 5 — `Phễu` (Phễu phân phối & Tỷ lệ chuyển đổi theo từng cảnh báo)

- **Thao tác thực hiện:** Bấm tab **`Phễu`** (phím `5`). Dùng hộp chọn phía trên để đổi qua lại giữa cảnh báo `CRITICAL` (`38113fb8...`) và `ALL_CLEAR` (`260afd59...`).
- **Ảnh chụp đối chiếu:**

![Web Dashboard Tab 5 Phễu phân phối theo từng cảnh báo](../evidence/playbook/mac-11-tab5-funnel.png)

- **Dấu hiệu đạt chuẩn cần thấy trên màn hình:**
  - Tiêu đề **`PHỄU PHÂN PHỐI`** kèm huy hiệu **`1 HOẠT ĐỘNG / 2 ĐANG THEO DÕI`**.
  - Khi chọn `38113fb8-db11-488d-90d1-686109b58693 · F05 · critical (đã đóng)`, 5 thanh phễu hiển thị rõ từng tầng: `Mục tiêu 48 · 100%` → `Đã nhận 2 · 4%` → `Đã xác nhận 2 · 4%` → `Người xác nhận (ACK_USER) 1 · 2%` → `Thất bại 0 · 0%` (tại thời điểm đóng), kèm nút `Xuất CSV` / `Xuất JSON`.
  - Bảng **`TẤT CẢ CẢNH BÁO`** liệt kê đủ cả 2 cảnh báo đã phát (`260afd59...` đang `hoạt động` và `38113fb8...` `đã đóng`).

### 4.5. Tab 6 — `Vận hành` (Web Command Center qua Java `WebBridgeServer :9445`)

- **Thao tác thực hiện:** Bấm tab **`Vận hành`** (phím `6`). Nhập `admin` / `admin-demo-secret` → bấm **`Đăng nhập phiên`** → đặt `Số lượng: 20` rồi bấm **`Khởi động đội thiết bị`**. *(Quan trọng: nhớ bấm **`Dừng đội thiết bị`** sau khi quan sát xong để dọn gọn trước khi thử HA Failover ở Phần 6.)*
- **Ảnh chụp đối chiếu:**

![Web Dashboard Tab 6 Trung tâm chỉ huy Web qua Java Bridge](../evidence/playbook/mac-12-tab6-operator-web.png)

- **Dấu hiệu đạt chuẩn cần thấy trên màn hình:**
  - Dải trạng thái xanh trên cùng ghi rõ: **`bridge: http://127.0.0.1:9445`** | **`phiên: admin (SYSTEM_ADMIN)`** (Bearer token chỉ lưu trong RAM trình duyệt, TTL `30 phút` trên `WebBridgeServer`; còn phiên TLS `ClientSession` có TTL tuyệt đối `8 giờ`) | **`đội thiết bị: 20 · trực tuyến 20 · im lặng 1`** | **`ổn`**.
  - Dòng chú thích khẳng định kiến trúc **100% Java qua EBSP/TLS**: `Lệnh thật qua EBSP/TLS (100% Java, không dùng Python); tab Chaos chỉ là mô phỏng giao diện.`
  - Bảng `CHỈ SỐ` bên phải nhảy lên **`Đã kết nối 22`** (`20` thiết bị đội máy mô phỏng + `1` Windows `ClientApp` + `1` ESP32-S3 thật).
  - Đủ các nút điều hành: `Đăng nhập phiên`, `Đăng xuất` (`POST /api/operator/logout`), `Ping health + stats`, `Khởi động đội thiết bị`, `Dừng đội thiết bị`, `Phát cảnh báo`, `Cập nhật (UPDATE)`, `Báo an toàn (ALL-CLEAR)`, **`Demo thử lại (F01-A + silent)`** (thử lỗi rớt ACK thật qua TLS), `Hủy cảnh báo`, `Điểm danh (ALERT_STATUS)`.

### 4.6. Tab 7 — `Quản trị` (Cấp phát thiết bị Argon2id & Tìm kiếm tầng DB)

- **Thao tác thực hiện:** Bấm tab **`Quản trị`** (phím `7`). Ở mục `THIẾT BỊ & CẤP PHÁT (ARGON2ID)`:
  1. Nhập `Mã thiết bị mới: DEV-PLAYBOOK-01`, chọn `Tầng: 5`, `Khu: A` → bấm **`+ Đăng ký thiết bị mới`**.
  2. Gõ `PLAYBOOK` vào ô tìm kiếm (hoặc lọc theo tầng / `Chỉ thiết bị đang bật`) rồi bấm **`Làm mới`**.
- **Ảnh chụp đối chiếu:**

![Web Dashboard Tab 7 Quản trị đăng ký thiết bị mới và tìm kiếm tầng DB](../evidence/playbook/mac-13-tab7-admin-devices.png)

- **Dấu hiệu đạt chuẩn cần thấy trên màn hình:**
  - Thanh thông báo xanh lá hiện ra ngay sau khi đăng ký: **`Mật khẩu riêng (CHỈ HIỆN 1 LẦN) cho DEV-PLAYBOOK-01: <chuỗi ngẫu nhiên>`** — server băm ngay bằng **OWASP Argon2id `19 MiB`** trước khi lưu xuống DB và sẽ không bao giờ hiển thị lại mật khẩu gốc.
  - Khi chưa lọc, bảng Web hiển thị `200 / 481` thiết bị (giữ khung EBSP/2.0 `<= 50 KiB`); khi gõ `PLAYBOOK`, truy vấn tìm kiếm chạy trực tiếp ở tầng DB trả về **`Hiển thị 1 / 1 thiết bị`**: `DEV-PLAYBOOK-01 | F05-A · Phòng Kỹ thuật & Hành lang A | có | Ngoại tuyến | Khóa`.
  - Mục `NHẬT KÝ AUDIT` ở dưới lập tức ghi thêm dòng mới nhất: **`admin | DEVICE_ENROLLED | AEGIS-BLD-A | OK`**. *(Thiết bị `DEV-PLAYBOOK-01` này cũng chính là bằng chứng "0 mất dữ liệu" sẽ được nhân bản sang Windows Standby ở Phần 6!)*

### 4.7. Tab 7 — `Quản trị` (Kiểm tra toàn vẹn chuỗi Audit SHA-256)

- **Thao tác thực hiện:** Cuộn xuống mục `NHẬT KÝ AUDIT` trên Tab 7 và bấm nút **`Kiểm tra chuỗi Audit (SHA-256)`** (gọi `GET /api/admin/audit/verify`). *(Bạn cũng có thể bấm nút `Đăng xuất` ở đầu tab Quản trị — gọi `POST /api/admin/logout` — khi kết thúc phiên làm việc để thu hồi Bearer token tức thì.)*
- **Ảnh chụp đối chiếu:**

![Web Dashboard Tab 7 Quản trị xác minh chuỗi băm Audit SHA-256 toàn vẹn](../evidence/playbook/mac-14-tab7-admin-audit.png)

- **Dấu hiệu đạt chuẩn cần thấy trên màn hình:**
  - Hộp kết quả xanh lá bật sáng ngay dưới nút kiểm tra: **`Chuỗi toàn vẹn · 136 bản ghi · Head: cd9df48c5f5d`** (tổng số bản ghi tăng theo thao tác thực tế của bạn; nếu 1 byte bất kỳ trong bảng `audit_events` bị sửa lén bằng SQL, hệ thống sẽ báo đỏ và chỉ đích danh bản ghi đầu tiên bị phá vỡ).

### 4.8. Quản trị trên Desktop JavaFX (`OperatorApp` Tab 3 & Giới hạn khung `64 KiB`)

- **Thao tác thực hiện:** Chuyển sang cửa sổ **`OperatorApp`** trên Windows và bấm vào tab **`3. Quản trị hệ thống (Admin)`** → bấm **`Làm mới toàn bộ Admin`**.
- **Ảnh chụp đối chiếu:**

![Windows JavaFX OperatorApp Tab 3 Quản trị hệ thống qua TLS](../evidence/playbook/win-11-operator-tab3-admin.png)

- **Dấu hiệu đạt chuẩn cần thấy trên màn hình:**
  - 6 thẻ tổng quan **`Tổng quan hệ thống (ADMIN_QUERY qua TLS)`**: `Users 4` · `Grants 2` · **`Devices bật/tổng 481/481`** (đã có `DEV-PLAYBOOK-01` vừa tạo từ Web!) · `Online 2` · `Alerts 0` · `Audit 142`.
  - Dòng trạng thái vàng giải thích cơ chế bảo vệ trần khung giao thức EBSP/2.0: **`Đã tải Admin · Hiển thị 150 / 481 thiết bị (giới hạn khung EBSP 64 KiB)`** (server tự ép ngân sách phản hồi `<= 50 KiB` kèm tìm kiếm/đếm tầng DB để không bao giờ bị ngắt socket vì vượt trần `64 KiB`).
  - Khối **`Người dùng & Phân quyền RBAC`**: bảng Users (`admin`, `employee`, `floor7`, `secops`) kèm nút `Khóa / Mở tài khoản đang chọn`, và bảng Grants (`floor7` chỉ được `PUBLISH` ở `Tầng 7`; `secops` được `PUBLISH` `Toàn tòa nhà`) kèm nút `Cấp quyền PUBLISH` / `Thu hồi grant đang chọn`. Phía dưới là khối `Quản lý & Cấp phát thiết bị (Per-device Argon2id Secret)`.

---

## Phần 5 — Đối chiếu trực quan 8 trạng thái màn hình mô phỏng ESP32-S3 Zone Beacon

Mở tệp [`docs/hardware/zone-beacon-simulator.html`](../hardware/zone-beacon-simulator.html) trực tiếp trên trình duyệt (không cần cắm board thật). Trình mô phỏng sử dụng cùng logic hiển thị (`display.cpp`), 3 đèn LED rời (`hw_leds.cpp`), nhịp còi (`buzzer.cpp`) và máy trạng thái (`main.cpp`) với firmware chạy trên mạch thật ESP32-S3 (`DEV-A-F05-A-02`).

### Bảng đối chiếu tổng hợp 8 trạng thái (TFT · 3 LED rời + RGB · Nhịp còi · Nút bấm)

| # | Trạng thái | Màn hình TFT (`240×320`) | 3 LED rời (`GPIO 4/5/6`) & RGB onboard *(board thật)* | Nhịp còi (`GPIO 15`) | Hành vi nút `XÁC NHẬN (GPIO 7)` / `SOS (GPIO 18)` |
|---:|---|---|---|---|---|
| 1 | **Idle `ONLINE`** | Dải xanh `TRUC TUYEN`, chữ xanh `Khong co canh bao`, thông tin `DEV-A-F05-A-02` / IP | **Xanh đứng** · *(RGB: xanh mờ + chớp nhịp tim mỗi 3s)* | Tắt | `XÁC NHẬN` không tác dụng; giữ `SOS` 3 giây để báo khẩn |
| 2 | **`WARNING`** *(chưa ACK)* | Dải vàng `CANH BAO`, chữ vàng `CHO XAC NHAN`, nút xanh `CHAM DE XAC NHAN` | **Vàng nháy chậm (`400 ms`)** · *(RGB: vàng nháy `400 ms`)* | **2 tiếng chậm** (`400 ms` / chu kỳ `8 s`) | Nhấn `XÁC NHẬN` hoặc chạm nút xanh màn hình → gửi `ACK_USER` |
| 3 | **`EMERGENCY`** *(chưa ACK)* | Dải cam đỏ `KHAN CAP`, `CHO XAC NHAN`, `CHAM DE XAC NHAN` | **Đỏ nháy nhanh (`200 ms`)** · *(RGB: đỏ nháy `200 ms`)* | **3 tiếng vừa** (`220 ms` / chu kỳ `3 s`) | Nhấn `XÁC NHẬN` hoặc chạm màn hình → gửi `ACK_USER` |
| 4 | **`CRITICAL`** *(chưa ACK)* | Dải đỏ đậm `KHAN CAP - CRITICAL`, `CHO XAC NHAN`, `CHAM DE XAC NHAN` | **Đỏ nháy rất nhanh (`120 ms`)** · *(RGB: đỏ nháy `120 ms`)* | **5 tiếng nhanh** (`120 ms` / chu kỳ `3 s`) | Nhấn `XÁC NHẬN` hoặc chạm màn hình → gửi `ACK_USER` |
| 5 | **Đã `ACK_USER`** *(trên `CRITICAL`)* | Giữ nội dung cảnh báo, đổi sang chữ xanh **`DA XAC NHAN`**, ẩn nút chạm | Xanh xác nhận `1 s` → **Đỏ sáng đứng** · *(RGB: đỏ mờ đứng)* | **Tắt hẳn** | Cảnh báo đã xác nhận; giữ `SOS` 3s vẫn luôn khả dụng |
| 6 | **Gửi `DEVICE_SOS`** *(giữ 3s)* | Chân màn hình bật dải đỏ đậm **`DA GUI SOS`** (sau thanh tiến trình 3s) | Khi giữ: đỏ đứng; gửi: đỏ nháy nhanh; xác nhận: **đỏ đứng** · *(RGB: xanh dương đứng)* | 5 tiếng khi gửi + **1 tiếng dài** khi server xác nhận | Server gộp bản gửi lặp thành 1 báo cáo SOS tại Tầng 5, khu A |
| 7 | **Hủy / An toàn** | Simulator (`#btnCancel`): về xanh `TRUC TUYEN` + `Khong co canh bao` *(Board thật `ALL_CLEAR`: banner xanh **`AEGIS - DA AN TOAN`** / **`ALL CLEAR / DA AN TOAN`**)* | **Xanh lá sáng đứng** · *(RGB: xanh lá đứng)* | Simulator: tắt *(Board thật `ALL_CLEAR`: 2 bíp ngắn `70 ms` không lặp)* | Kết thúc tình huống khẩn cấp, trả phòng về bình thường |
| 8 | **Mất Wi-Fi + LittleFS (`H10`)** | Thanh mạng đổi sang tím **`MAT WIFI`** nhưng vẫn giữ nguyên cảnh báo **`KHAN CAP - CRITICAL`** từ flash | Đỏ nháy rất nhanh *(ưu tiên cảnh báo đang tồn tại trên flash)* | Vẫn kêu theo cảnh báo chưa ACK | Bấm `XÁC NHẬN` lúc offline sẽ lưu flash và tự gửi bù `ACK_USER` khi có mạng lại |

---

### 5.1. Chờ trực tuyến (`Idle ONLINE`)

- **Thao tác thực hiện:** Mở [`zone-beacon-simulator.html`](../hardware/zone-beacon-simulator.html) (hoặc bấm `Xóa hết, về màn hình chờ`).
- **Ảnh chụp đối chiếu:**

![ESP32-S3 Simulator trạng thái Idle ONLINE](../evidence/playbook/esp32-01-idle-online.png)

- **Dấu hiệu đạt chuẩn:** Màn hình TFT hiện `AEGIS Zone Beacon`, thanh `TRUC TUYEN` màu xanh lá, chữ `Khong co canh bao`, mã `Thiet bi: DEV-A-F05-A-02`; đèn **Xanh (GPIO 6)** sáng đứng, còi tắt, `NHẬT KÝ` ghi `thiết bị khởi động, đang trực tuyến`.

### 5.2. Cảnh báo mức `WARNING` (Rò rỉ nước tầng 5)

- **Thao tác thực hiện:** Bấm nút **`WARNING`** ở bảng `SERVER PHÁT CẢNH BÁO (TẦNG 5, ZONE A)` *(có thể tích chọn `Bật âm thanh còi` để nghe tiếng còi Web Audio thật)*.
- **Ảnh chụp đối chiếu:**

![ESP32-S3 Simulator cảnh báo WARNING](../evidence/playbook/esp32-02-warning.png)

- **Dấu hiệu đạt chuẩn:** Thanh mức ưu tiên vàng **`CANH BAO`** (`Ro ri nuoc tang 5`), dòng `CHO XAC NHAN` vàng và nút cảm ứng xanh **`CHAM DE XAC NHAN`**; đèn **Vàng (GPIO 5)** sáng/nháy chậm, còi xuất hiện vòng sóng âm thanh; nhật ký ghi `server phát WARNING: ALERT_PUSH tới thiết bị, thiết bị lưu flash rồi gửi ACK_RECEIVED`.

### 5.3. Cảnh báo mức `EMERGENCY` (Sự cố điện tầng 5)

- **Thao tác thực hiện:** Bấm nút **`EMERGENCY`**.
- **Ảnh chụp đối chiếu:**

![ESP32-S3 Simulator cảnh báo EMERGENCY](../evidence/playbook/esp32-03-emergency.png)

- **Dấu hiệu đạt chuẩn:** Thanh cam đỏ **`KHAN CAP`** (`Su co dien tang 5`), đèn **Đỏ (GPIO 4)** nháy nhanh `200 ms`, còi kêu nhịp 3 tiếng/3s, nhật ký ghi `ALERT_PUSH` + `ACK_RECEIVED`.

### 5.4. Cảnh báo mức `CRITICAL` (Diễn tập cháy tầng 5)

- **Thao tác thực hiện:** Bấm nút **`CRITICAL`**.
- **Ảnh chụp đối chiếu:**

![ESP32-S3 Simulator cảnh báo CRITICAL](../evidence/playbook/esp32-04-critical.png)

- **Dấu hiệu đạt chuẩn:** Thanh đỏ đậm **`KHAN CAP - CRITICAL`** (`Dien tap chay tang 5`), đèn **Đỏ (GPIO 4)** nháy rất nhanh `120 ms`, còi kêu dồn dập 5 tiếng/3s, nút xanh `CHAM DE XAC NHAN` chờ người có mặt xác nhận.

### 5.5. Đã xác nhận tại chỗ (`ACK_USER`)

- **Thao tác thực hiện:** Bấm nút cứng xanh **`XÁC NHẬN (GPIO 7)`** (hoặc chạm trực tiếp vào nút xanh `CHAM DE XAC NHAN` trên màn hình TFT).
- **Ảnh chụp đối chiếu:**

![ESP32-S3 Simulator sau khi bấm XÁC NHẬN gửi ACK_USER](../evidence/playbook/esp32-05-acked.png)

- **Dấu hiệu đạt chuẩn:** Chữ `CHO XAC NHAN` đổi thành xanh lá **`DA XAC NHAN`**, nút cảm ứng ẩn đi thay bằng dòng `Giu nut SOS 3 giay = bao khan`, **còi tắt hoàn toàn** (không còn vòng sóng), đèn **Đỏ** chuyển sang sáng đứng báo hiệu sự cố vẫn đang hiệu lực nhưng đã có người tiếp nhận. Nhật ký ghi `nút XÁC NHẬN xác nhận "Dien tap chay tang 5": gửi ACK_USER, server ghi nhận`.

### 5.6. Nhấn giữ nút SOS vật lý 3 giây (`DEVICE_SOS`)

- **Thao tác thực hiện:** Nhấn và **giữ liên tục 3 giây** nút đỏ **`SOS (giữ 3 s) · GPIO 18`** cho tới khi thanh tiến trình đỏ chạy đầy.
- **Ảnh chụp đối chiếu:**

![ESP32-S3 Simulator sau khi giữ nút SOS 3 giây và được server xác nhận](../evidence/playbook/esp32-06-sos-sent.png)

- **Dấu hiệu đạt chuẩn:** Chân màn hình bật dải đỏ đậm **`DA GUI SOS`**, đèn đỏ sáng và còi phát tiếng xác nhận; `NHẬT KÝ` ghi đủ 2 mốc: `SOS giữ đủ 3 giây: gửi DEVICE_SOS, chờ server xác nhận` và `server xác nhận SOS (ghi nhận tầng 5, zone A)`.

### 5.7. Hủy cảnh báo trở về xanh an toàn *(kèm đối chiếu firmware `ALL_CLEAR`)*

- **Thao tác thực hiện:** Sau chu kỳ `CRITICAL` → `XÁC NHẬN`, bấm nút **`Hủy cảnh báo đang hiển thị`** (`#btnCancel`) trên bảng điều khiển server mô phỏng.
- **Ảnh chụp đối chiếu:**

![ESP32-S3 Simulator hủy cảnh báo trở về màn hình xanh an toàn](../evidence/playbook/esp32-07-all-clear.png)

- **Dấu hiệu đạt chuẩn:** Màn hình trở về **`TRUC TUYEN`** xanh lá + **`Khong co canh bao`**, đèn **Xanh (GPIO 6)** sáng đứng, còi tắt, nhật ký ghi `server hủy "Dien tap chay tang 5": thiết bị chuyển sang cảnh báo kế tiếp hoặc về màn hình chờ`.

> [!NOTE]
> **Ghi chú trung thực học thuật (Simulator HTML vs Firmware ESP32-S3 thật):** Tệp mô phỏng trình duyệt `docs/hardware/zone-beacon-simulator.html` được xây dựng trước **ADR-0002**, nên chỉ có nút `Hủy cảnh báo đang hiển thị` (`#btnCancel`) đưa thiết bị thẳng về màn hình chờ xanh lá. Trên **mạch phần cứng ESP32-S3 thật** chạy firmware hiện tại (`firmware/zone-beacon/src/display.cpp`, dòng 155–237), khi nhận lệnh kép **`ALL_CLEAR`**, màn hình TFT hiển thị hẳn giao diện xanh lá riêng gồm tiêu đề **`AEGIS - DA AN TOAN`**, dải xanh **`ALL CLEAR / DA AN TOAN`**, nền xanh lục đậm, LED xanh lá sáng đứng và 2 tiếng bíp ngắn nhẹ `70 ms` không lặp trước khi tự hết hạn sau 10 phút.

### 5.8. Mất Wi-Fi nhưng vẫn giữ cảnh báo `CRITICAL` trong LittleFS (`H10`)

- **Thao tác thực hiện:** Phát lại cảnh báo **`CRITICAL`** (cảnh báo được ghi bền vào flash), sau đó ở mục `MẠNG CỦA THIẾT BỊ` đổi dropdown sang **`Mất WiFi`** (`WifiFailed`).
- **Ảnh chụp đối chiếu:**

![ESP32-S3 Simulator mất Wi-Fi nhưng vẫn giữ cảnh báo CRITICAL từ LittleFS](../evidence/playbook/esp32-08-offline-littlefs.png)

- **Dấu hiệu đạt chuẩn:** Thanh mạng trên TFT lập tức chuyển sang màu tím **`MAT WIFI`**, nhưng toàn bộ cảnh báo **`KHAN CAP - CRITICAL`**, đèn đỏ nháy nhanh, còi và nút **`CHAM DE XAC NHAN`** vẫn hoạt động nguyên vẹn từ bộ nhớ flash LittleFS; nhật ký ghi `mạng: Online → WifiFailed`. Nếu bấm xác nhận ngay lúc mất mạng, `ACK_USER` được giữ cục bộ và tự động gửi bù khi chọn lại `Trực tuyến`. *(Trên mạch thật bài thử `H10`, ESP32-S3 thậm chí rút nguồn cắm lại hoàn toàn không có Wi-Fi vẫn nạp lại 15 cảnh báo từ LittleFS trong `3,26 s`.)*

---

## Phần 6 — Luồng Active-Standby HA Failover xuyên 2 máy (`kill -9` Mac Primary → Windows Standby)

Phần này kiểm chứng trực tiếp kiến trúc **Active-Standby HA Zero-Docker** qua kênh TLS `:9448` (`VACUUM INTO` snapshot nguyên tử + SHA-256 + `haEpoch` đơn điệu) giữa **MacBook Primary (`192.168.1.9`)** và **Windows Standby (`192.168.1.7`)**, với cả **Windows `ClientApp` (`DEV-A-F05-B-01`)** lẫn **ESP32-S3 thật (`DEV-A-F05-A-02`)** tự chuyển mạch không mất dữ liệu.

### 6.1. Khởi động cụm HA 2 nút xuyên máy

1. **Trên MacBook (`192.168.1.9` — Primary):**
   ```bash
   ./run ha-primary
   ```
   *(Mở cổng nhân bản HA TLS `:9448` dùng bí mật mặc định `AEGIS_HA_SECRET=aegis-ha-demo`.)*
2. **Trên Laptop Windows (`192.168.1.7` — Standby):** Chép `certs/aegis-truststore.p12` và `certs/aegis-standby.p12` (đã ký bằng cùng Internal Root CA với SAN gồm cả IP Mac & Windows), rồi chạy tại PowerShell:
   ```powershell
   .\run.cmd ha-standby 192.168.1.9:9448
   ```
   *(Nếu thử trên cùng 1 máy để tránh trùng cổng, xem hướng dẫn cổng `9543..9549` bằng `./run ha-standby --help`.)*

### 6.2. Kiểm tra Standby TRƯỚC khi rút phích Primary

Chạy lệnh kiểm tra `/healthz` trên Windows Standby (`192.168.1.7:9447`):

```bash
curl -s http://192.168.1.7:9447/healthz
```

**Output thực tế ghi nhận trước `kill -9`:**
```json
{"status":"STANDBY","role":"STANDBY","db":false,"haEpoch":1,"lastSyncAt":"2026-12-25T16:28:52.726557200Z"}
```
- `role: "STANDBY"`, `haEpoch: 1`, `db: false` (chưa mở cổng phục vụ client), `lastSyncAt` cập nhật đều đặn chứng tỏ bản sao nguyên tử SQLite `VACUUM INTO` (bao gồm cả thiết bị `DEV-PLAYBOOK-01` vừa đăng ký ở Phần 4.6) đã nhân bản đầy đủ sang Windows!

### 6.3. Mô phỏng sập đột ngột (`kill -9`) và đo thời gian thăng cấp

1. **Giết cứng tiến trình Primary trên MacBook (không cho graceful shutdown):**
   ```bash
   kill -9 <PRIMARY_PID>
   ```
   *(Trong phiên kiểm chứng: Mac Primary PID `54428` bị `SIGKILL` trực tiếp.)*
2. **Kiểm tra lại `/healthz` trên Windows Standby ngay sau khi rớt nhịp tim:**
   ```bash
   curl -s http://192.168.1.7:9447/healthz
   ```
   **Output thực tế ghi nhận sau thăng cấp:**
   ```json
   {"status":"UP","role":"PROMOTED","db":true,"haEpoch":2}
   ```
   - **Thời gian failover đo thực tế xuyên 2 máy Mac → Windows:** **`7,25 s`** *(so với `1,99 s` cùng máy chuẩn, `2,39 s` mTLS, và `3,63 s` với ESP32-S3 thật trong hồ sơ benchmark Tier-2)*.
   - **`haEpoch` tăng đơn điệu `1 → 2`:** Chặn triệt để split-brain nếu nút Primary cũ khởi động lại với epoch lỗi thời.
   - **Cả 2 đầu cuối tự động tái kết nối không cần can thiệp tay:** Cả Windows `ClientApp` (`DEV-A-F05-B-01`) lẫn mạch thật ESP32-S3 (`DEV-A-F05-A-02`) tự phát hiện UDP Discovery sang `192.168.1.7:9443` (`aegis_devices_online 2` trên `/metrics` của Windows).

### 6.4. Đối chiếu màn hình `ClientApp` sau Failover và Chuỗi Audit xuyên máy

Phát thử 1 cảnh báo `WARNING` trực tiếp từ MacBook qua TLS sang **Windows Standby vừa thăng cấp (`192.168.1.7:9443`)**:

```bash
AEGIS_PASSWORD=admin-demo-secret ./run operator publish --host 192.168.1.7 --port 9443 \
  --truststore certs/aegis-truststore.p12 --truststore-password aegis-demo \
  --user admin --floor 5 --priority WARNING --category POWER_OUTAGE \
  --title "HA FAILOVER VERIFIED — STANDBY PROMOTED" \
  --text "May chu Standby Windows (192.168.1.7) da tiep quan thanh cong (haEpoch=2). Moi thiet bi dang hoat dong binh thuong! (SIMULATION)"
```

**Output thực tế trả về từ Windows Standby (`192.168.1.7`):**
```text
OK publish alertId=d1739416-cc61-4309-9f8d-aac3ff3c2535 revision=1 deliveries=49 duplicate=false
```
> **Chứng minh 0 mất dữ liệu:** Số lượng mục tiêu tầng 5 là **`deliveries=49`** = `48` thiết bị gốc + đúng **`DEV-PLAYBOOK-01`** vừa được đăng ký trên Mac Primary trước khi `kill -9`!

- **Ảnh chụp đối chiếu trên Windows `ClientApp` sau khi nhận & bấm `ACK_USER` trên popup tái sử dụng chu kỳ thứ 4:**

![Windows ClientApp tự động chuyển sang máy chủ Standby Windows sau HA failover](../evidence/playbook/win-12-client-post-failover.png)

- **Dấu hiệu đạt chuẩn cần thấy trên màn hình:**
  - Địa chỉ máy chủ trên dòng đầu tự chuyển từ `192.168.1.9:9443` sang **`→ 192.168.1.7:9443`** kèm huy hiệu xanh **`ONLINE`**.
  - Dòng Multicast ghi nhận gói mới từ máy chủ Windows: **`signed hints 2 (giả bị chặn 0), SYNC đánh thức 0 — cuối d1739416-cc61-4309-9f8d-aac3ff3c2535 rev 1`**.
  - Thẻ màu vàng cam **`⚠ CẢNH BÁO · WARNING · POWER_OUTAGE`** hiển thị **`HA FAILOVER VERIFIED — STANDBY PROMOTED`** (`Alert d1739416-cc61-4309-9f8d-aac3ff3c2535 · rev 1`) cùng nút **`✓ BẠN ĐÃ XÁC NHẬN AN TOÀN (ACK_USER ĐÃ GHI)`** và dòng `✓ Đã xác nhận` trong bảng hộp thư.

- **Kiểm định chuỗi băm SHA-256 Audit xuyên 2 máy trên DB của Windows Standby:**
  ```powershell
  .\run.cmd verify-audit --db aegis-standby.db --json
  ```
  **Output thực tế:**
  ```json
  {"valid":true,"totalRows":153,"chainedRows":153,"legacyUnchainedRows":0,"headHash":"57ad06ea5ae648e00cc7505fa5917efb7cd722ebcccffd104890cebd047cbbe6","firstBrokenId":null,"firstBrokenSeq":0,"reason":null}
  ```
  Toàn bộ **`153 / 153`** bản ghi kiểm toán (nối tiếp liền mạch từ 138 bản ghi tạo trên MacBook Primary + các sự kiện mới tạo trên Windows Standby sau failover) đều **`valid: true`**, `0` bản ghi gãy chuỗi!

---

## Phần 7 — Kiểm chứng CLI, Bảo mật RBAC, Giao thức CMP180 & Chế độ Enterprise Hybrid

Các lệnh dưới đây chạy trực tiếp từ terminal trên máy đang chạy Server (MacBook hoặc Windows với `.\run.cmd`). Mỗi mục đều đính kèm **output thực đo nguyên bản** từ phiên kiểm chứng để bạn đối chiếu 1:1.

### 7.1. Kiểm chứng Phân quyền Scoped RBAC (`floor7` bị chặn khi phát sang Tầng 5)

**Lệnh thực hiện:**
```bash
AEGIS_PASSWORD=floor7-demo-secret ./run operator publish --host 127.0.0.1 --port 9443 \
  --truststore certs/aegis-truststore.p12 --truststore-password aegis-demo \
  --user floor7 --floor 5 --zone A \
  --title "RBAC Test" --text "Should deny"
```
*(Truyền mật khẩu qua biến môi trường `AEGIS_PASSWORD=floor7-demo-secret`, hoặc bỏ biến môi trường để nhập trực tiếp tại dấu nhắc tương tác TTY.)*

**Output thực tế đối chiếu (mã thoát `rc=1`):**
```text
REFUSED FORBIDDEN role FLOOR_MANAGER lacks scope for ALERT_PUBLISH
```
- Kiểm tra ngay trên máy chủ ở tầng giao thức (wire-level RBAC): mọi nỗ lực phát ngoài phạm vi tầng đều bị từ chối cứng `FORBIDDEN` và lập tức ghi vào `audit_events` (`ALERT_PUBLISH | FORBIDDEN`).

### 7.2. TLS RMI `:9446` (Bài 9 CMP180 · JEP 290 `ObjectInputFilter`)

**Lệnh thực hiện:**
```bash
./run rmi
```

**Output thực tế đối chiếu (`rc=0`):**
```text
AEGIS EBS — TLS RMI stats (rmi+tls://127.0.0.1:9446/EbsStats)
  building AEGIS-BLD-A | devices online 2 | sessions 5 | active alerts 1 | multicast hints 3

Active alerts:
  260afd59-dc61-4c77-baf6-66a28027694d INFO       ALL_CLEAR    {ACKNOWLEDGED=1, FAILED=46, RECEIVED=1}

Recent audit:
  2026-12-25T16:15:03.099875Z    ALERT_PUBLISH              FORBIDDEN 44e22290-14b3-4cf5-9ffa-9a866acc1fcf
  2026-12-25T16:15:03.095846Z    AUTH_OPERATOR_SUCCESS      OK       44e22290-14b3-4cf5-9ffa-9a866acc1fcf
  2026-12-25T16:14:19.334632Z    DEVICE_ENROLLED            OK       2a750607-1a61-49e4-bac7-bf181624616d
  2026-12-25T16:14:16.734017Z    AUTH_OPERATOR_SUCCESS      OK       2a750607-1a61-49e4-bac7-bf181624616d
  2026-12-25T16:14:12.178011Z    AUTH_DEVICE_SUCCESS        OK       3bb13438-88fa-4dd1-8a84-39f370f42108
```
- Chú ý dòng đầu mục `Recent audit`: lưu vết đầy đủ lệnh `ALERT_PUBLISH FORBIDDEN` vừa bị chặn ở mục 7.1 và `DEVICE_ENROLLED` ở mục 4.6.

### 7.3. TLS `AlertArchive` `:9449` (Bài 6 CMP180 · Tuần tự hóa đối tượng qua TLS + JEP 290)

**Lệnh thực hiện:**
```bash
./run archive
```

**Output thực tế đối chiếu (`rc=0`):**
```text
AEGIS EBS — TLS AlertArchive (tls://127.0.0.1:9449) · 2 alert(s)
  260afd59-dc61-4c77-baf6-66a28027694d rev=1  INFO       2026-12-25T16:13:25.303484000Z ĐÃ AN TOÀN (ALL-CLEAR) — SỰ CỐ ĐÃ ĐƯỢC KHẮC PHỤC
  38113fb8-db11-488d-90d1-686109b58693 rev=2  CRITICAL   2026-12-25T16:13:16.769652000Z KHẨN CẤP TỪ SOS — F05-B (Văn phòng Kinh doanh)
```
- Kiểm chứng cả tuần tự hóa đối tượng qua TLS có `ObjectInputFilter` chặn gadget lẫn trạng thái `rev=2` của cảnh báo `CRITICAL` sau bước `UPDATE`.

### 7.4. Kiểm định chuỗi băm SHA-256 Audit Hash-Chain bằng CLI

**Lệnh thực hiện:**
```bash
./run verify-audit --db aegis.db --json
```
*(Thay `aegis.db` bằng đường dẫn tệp SQLite thực tế của bạn. Trên JDK 24/27, `sqlite-jdbc` có thể in kèm cảnh báo `native-access` vô hại ra `stderr`, phần JSON chuẩn nằm trên `stdout`.)*

**Output thực tế đối chiếu trên Primary (`rc=0`):**
```json
{"valid":true,"totalRows":138,"chainedRows":138,"legacyUnchainedRows":0,"headHash":"c31b66fd115fea01af9973d6c622e5b4c4876d9a976d3673d19ac659c1d1aab3","firstBrokenId":null,"firstBrokenSeq":0,"reason":null}
```

### 7.5. Chuẩn mở OASIS CAP 1.2 ký số W3C Enveloped XML-DSig

**Lệnh thực hiện (thay UUID bằng `Alert ID` thực tế của bạn):**
```bash
curl -s http://127.0.0.1:9447/cap/38113fb8-db11-488d-90d1-686109b58693.xml
```

**Trích đoạn XML thực tế đối chiếu (`rc=0`):**
```xml
<?xml version="1.0" encoding="UTF-8" standalone="no"?><alert xmlns="urn:oasis:names:tc:emergency:cap:1.2">
    <identifier>urn:aegis:AEGIS-BLD-A:38113fb8-db11-488d-90d1-686109b58693:2</identifier>
    <sender>aegis-ebs@AEGIS-BLD-A</sender>
    <sent>2026-12-25T16:13:16+00:00</sent>
    <status>Exercise</status>
    <msgType>Cancel</msgType>
    <scope>Restricted</scope>
    <restriction>Occupants of building AEGIS-BLD-A</restriction>
    <note>SIMULATION / TRAINING ONLY - not a real emergency</note>
    <references>aegis-ebs@AEGIS-BLD-A,urn:aegis:AEGIS-BLD-A:38113fb8-db11-488d-90d1-686109b58693:1,2026-12-25T16:12:04+00:00</references>
    <info>
        <language>vi-VN</language>
        <category>Fire</category>
        <event>FIRE</event>
        <responseType>Evacuate</responseType>
        <urgency>Immediate</urgency>
        <severity>Extreme</severity>
        <certainty>Observed</certainty>
        <senderName>AEGIS-EBS AEGIS-BLD-A</senderName>
        <headline>KHẨN CẤP TỪ SOS — F05-B (Văn phòng Kinh doanh)</headline>
        <instruction>CẬP NHẬT REV 2: Đã xác định vị trí khói gần phòng kỹ thuật tầng 5. Toàn bộ nhân viên tầng 5 tiếp tục sơ tán theo cầu thang bộ A, không dùng thang máy! (MÔ PHỎNG)</instruction>
        <parameter>
            <valueName>AEGIS-PRIORITY</valueName>
            <value>CRITICAL</value>
        </parameter>
        <area>
            <areaDesc>Building AEGIS-BLD-A, floor 5</areaDesc>
        </area>
    </info>
<Signature xmlns="http://www.w3.org/2000/09/xmldsig#"><SignedInfo><CanonicalizationMethod Algorithm="http://www.w3.org/TR/2001/REC-xml-c14n-20010315"/><SignatureMethod Algorithm="http://www.w3.org/2001/04/xmldsig-more#rsa-sha256"/><Reference URI=""><Transforms><Transform Algorithm="http://www.w3.org/2000/09/xmldsig#enveloped-signature"/></Transforms><DigestMethod Algorithm="http://www.w3.org/2001/04/xmlenc#sha256"/><DigestValue>T4teqQ4cM80q74Xsz4Csi8hDNuJQZH5q41hzS8W9MP8=</DigestValue></Reference></SignedInfo><SignatureValue>PLs3VqbI...JnAFwQ==</SignatureValue><KeyInfo><X509Data><X509Certificate>MIID7DCC...58p0ff</X509Certificate></X509Data></KeyInfo></Signature></alert>
```
- Hội đủ các tiêu chuẩn: `<status>Exercise</status>`, `<references>` trỏ ngược về `rev 1`, `<instruction>` chứa đúng nội dung `CẬP NHẬT REV 2`, và khối `<Signature xmlns="http://www.w3.org/2000/09/xmldsig#">` ký **`rsa-sha256`** kèm chứng chỉ X.509 của **`AEGIS-EBS Internal Root CA`**.

### 7.6. Endpoints sức khỏe (`/healthz`, `/api/health`) & Prometheus (`/metrics`)

**Lệnh thực hiện:**
```bash
curl -s http://127.0.0.1:9447/healthz
curl -s http://127.0.0.1:9445/api/health
curl -s http://127.0.0.1:9447/metrics | grep '^aegis_' | head -n 20
```

**Output thực tế đối chiếu:**

1. `/healthz` (`status`, `role`, `db`, `haEpoch` — và có thêm `lastSyncAt` khi ở chế độ `STANDBY`):
   ```json
   {"status":"UP","role":"PRIMARY","db":true,"haEpoch":1}
   ```
2. `/api/health` (`haRole`, `haEpoch`, `dbDialect`, `wsTls`, `mtlsRequired`, `auditHeadHash`):
   ```json
   {"ok":true,"mode":"java-ebsp-bridge","tlsPort":9443,"tlsOpen":true,"bridgePort":9445,"fleetCount":0,"haRole":"PRIMARY","haEpoch":1,"dbDialect":"SQLITE","wsTls":false,"mtlsRequired":false,"auditHeadHash":"c31b66fd115fea01af9973d6c622e5b4c4876d9a976d3673d19ac659c1d1aab3"}
   ```
3. `/metrics` (Prometheus exposition format):
   ```text
   aegis_alerts_published_total 2
   aegis_ack_received_total 6
   aegis_ack_user_total 3
   aegis_delivery_retries_total 0
   aegis_deliveries_failed_total 92
   aegis_slow_client_drops_total 0
   aegis_slow_client_disconnects_total 0
   aegis_multicast_hints_sent_total 3
   aegis_devices_online 2
   aegis_sessions_open 5
   aegis_delivery_latency_ms{quantile="0.50"} 297
   aegis_delivery_latency_ms{quantile="0.95"} 72691
   aegis_delivery_latency_ms{quantile="0.99"} 72691
   ```

### 7.7. Chế độ Enterprise Hybrid (PostgreSQL 18.3), Bảo mật `wss://` + mTLS & Multicast Benchmark

| Tính năng nâng cao | Lệnh chạy thực tế | Dấu hiệu đạt chuẩn cần đối chiếu |
|---|---|---|
| **Enterprise Hybrid PostgreSQL 18.3 + HikariCP** (`26` bảng `db/pg/001..004` + `pg_try_advisory_lock`) | `docker compose up -d && ./run postgres` | `/api/health` trả về `"dbDialect":"POSTGRES"`, HUD Web chuyển từ `SQLite` sang `PostgreSQL`; mở thêm server thứ 2 vào cùng DB sẽ bị khóa lãnh đạo phân tán chặn split-brain |
| **Chế độ tăng cường toàn phần (`wss://` + bắt buộc mTLS)** | `./run --ws-tls --require-mtls` *(tạo cert client bằng `scripts/gen-server-cert.sh certs aegis-demo --client-cert dev01`, rồi truyền `AEGIS_CLIENT_KEYSTORE=certs/client-dev01.p12`)* | `/api/health` trả về `"wsTls":true,"mtlsRequired":true`, HUD Web chuyển thành `WSS`, client không có chứng chỉ `clientAuth` hợp lệ bị từ chối ngay tầng TLS handshake |
| **Cấp mật khẩu riêng Argon2id cho từng thiết bị** | `./run --unique-device-secrets` | Server sinh khóa riêng cho toàn bộ thiết bị thay vì `device-demo-secret` và lưu bảng mật khẩu tạm với quyền `chmod 0600` |
| **Benchmark Scoped Ed25519 Multicast (Bài 8 CMP180)** | `mvn -q -pl aegis-network-lab compile exec:java -Dexec.mainClass=aegis.networklab.LabMain -Dexec.args="bench --subscribers 16 --messages 100 --target-ratio 0.1"` *(đổi `--target-ratio 1.0` cho mốc kéo toàn phần 100%)* | Đo thực tế trên `239.10.10.10`: **Scoped 10%** (`500` frame / `163.901 B`) giảm **`−84,8%` frame / `−85,5%` byte** so với kéo toàn phần (`3.300` / `1.134.238 B`), và tốn `+150,0%` frame / `+59,5%` byte so với `TCP_SCOPED_FANOUT` (`200` / `102.762 B`) — khẳng định trung thực multicast là kênh đánh thức phụ trợ |

---

## Phần 8 — Checklist đối chiếu nhanh & Xử lý sự cố thường gặp

### 8.1. Checklist tự nghiệm thu 10 điểm

- [ ] **Web 3D Twin (`:5173`):** HUD hiển thị `PRIMARY | SQLite | WS | VI | EN | TRỰC TIẾP`, `⚡ ECO GPU` bật, chuyển mượt 4 góc nhìn (`TỔNG QUAN`, `CẮT BỎ`, `TÁCH TẦNG`, `BAN ĐÊM`) và `VI ↔ EN`, `0` lỗi Console / Three.js.
- [ ] **JavaFX 2 đầu trên Windows:** `OperatorApp` hiện `TLS ONLINE · admin (SYSTEM_ADMIN)` và mở khóa Tab 3; `ClientApp` hiện `ONLINE` + `Fast channel: multicast 239.10.10.10:9998`.
- [ ] **Vòng khép kín SOS → Escalate → CRITICAL:** Gửi SOS từ `ClientApp` → Tab 2 `OperatorApp` tăng `(1)` → Escalate 1 chạm bật popup `CRITICAL` trên `ClientApp` và nhuộm đỏ Tầng 5 trên 3D Twin.
- [ ] **ACK 2 tầng & Roll-Call:** Trước khi bấm xác nhận, `Máy đã nhận = 2` (cả ESP32-S3 lẫn Windows `ClientApp`) nhưng `Người xác nhận = 0`; sau khi bấm, `Người xác nhận = 1` và `DEV-A-F05-B-01` biến mất khỏi danh sách chưa ACK.
- [ ] **Retry → FAILED & Update → All-Clear:** Thiết bị offline thử đủ 4 lần chuyển `FAILED`; `UPDATE rev 2` cập nhật nội dung giữ nguyên UUID; `ALL-CLEAR` chuyển xanh đồng bộ trên `ClientApp`, 3D Twin và ESP32-S3.
- [ ] **Tabs 2–7 Web + Tab 3 Desktop:** Timeline ghi đủ sự kiện, Reports có sparkline, Funnel có tỷ lệ chuyển đổi, Operator Web chạy được đội máy `20` online, Admin đăng ký được thiết bị mới + tìm kiếm tầng DB + Audit Verify xanh **`Chuỗi toàn vẹn`**.
- [ ] **Mô phỏng ESP32-S3 (`zone-beacon-simulator.html`):** Quan sát đủ 8 trạng thái `Idle → WARNING → EMERGENCY → CRITICAL → ACK → SOS 3s → Cancel/All-Clear → Mất WiFi (LittleFS)`.
- [ ] **Active-Standby HA Failover (`kill -9`):** Standby chuyển `STANDBY (haEpoch=1)` → `PROMOTED (haEpoch=2)`, thiết bị tự nối lại sang Standby, giữ trọn `49` thiết bị tầng 5 và chuỗi Audit `VALID`.
- [ ] **Bảo mật & Chuẩn CMP180:** `floor7` phát sang tầng 5 bị `FORBIDDEN`; `./run rmi`, `./run archive`, `./run verify-audit --json`, `/cap/{id}.xml` XML-DSig và `/metrics` đều trả kết quả hợp lệ.
- [ ] **Dọn dẹp gọn sau khi thử:** Bấm `Dừng đội thiết bị` trên Tab 6 (nếu đã bật) và nhấn `Ctrl+C` ở các terminal để giải phóng cổng `9443–9449` và `5173`.

### 8.2. Bảng xử lý sự cố thường gặp khi tự chạy lại

| Triệu chứng gặp phải | Nguyên nhân thường gặp | Cách xử lý nhanh |
|---|---|---|
| PowerShell báo `run.cmd : The term 'run.cmd' is not recognized` | Gõ trần `run.cmd` trong PowerShell thay vì `.\run.cmd` | Luôn thêm `.\` trước lệnh trên PowerShell: `.\run.cmd operator-ui auto`, `.\run.cmd client DEV-A-F05-B-01 auto` |
| `OperatorApp` / `ClientApp` không tìm thấy server khi dùng `auto` | Wi-Fi trường học hoặc hotspot bật *AP Isolation* chặn UDP broadcast `:9999`, hoặc Windows Firewall chặn `java.exe` | Cho phép `java.exe` trên Private network; truyền thẳng IP LAN của MacBook thay cho `auto` (ví dụ `.\run.cmd client DEV-A-F05-B-01 192.168.1.9`). Với ESP32-S3, đặt `AEGIS_FALLBACK_HOST` trong `secrets.h` |
| Lỗi `PKIX path building failed` hoặc `No subject alternative names matching IP` | Chưa chép `certs/aegis-truststore.p12` từ Máy 1 sang Máy 2, hoặc IP LAN đổi khác SAN lúc tạo cert | Tạo lại chứng chỉ kèm `--extra-san ip:<IP_MAC> --extra-san ip:<IP_WIN>` bằng `scripts/gen-server-cert.sh` rồi chép `certs/aegis-truststore.p12` sang Máy 2 |
| Roll-Call hiện `46 FAILED` thay vì `2/2` sạch đẹp | Đang dùng CSDL mặc định 480 thiết bị (46 thiết bị tầng 5 không mở máy) | Bình thường khi muốn demo cơ chế Retry `3s/6s/12s → FAILED`. Nếu muốn bảng Roll-Call gọn `2/2` (`0 FAILED`) khi bảo vệ, chạy `./run demo reset DEV-A-F05-A-02 DEV-A-F05-B-01 && ./run` |
| Cổng `9443–9449` hoặc `5173` báo `Address already in use` | Phiên `./run` trước chưa tắt hết, hoặc chạy HA Primary & Standby trên cùng 1 máy không đổi cổng | Dừng tiến trình cũ (`Ctrl+C` hoặc `lsof -i :9443`); khi chạy HA cùng máy, truyền bộ cổng `--tls-port 9543 --ws-port 9544 --bridge-port 9545 --rmi-port 9546 --http-port 9547 --archive-port 9549` cho Standby |
| `signed hints 0` trên máy chạy cục bộ hoặc đang bật VPN | Loopback `lo0` trên macOS không định tuyến multicast, hoặc card mạng ảo VPN giành route `239.10.10.10` | Tắt VPN khi demo LAN; chỉ định rõ card LAN thật bằng `--multicast-if en0` (macOS) hoặc tên Wi-Fi adapter (Windows). Kênh TLS `:9443` vẫn phát cảnh báo đầy đủ ngay cả khi multicast bị chặn |
| Tab Vận hành / Quản trị Web báo `401` (`operator session expired`) hoặc phiên TLS báo `SESSION_TTL_EXPIRED` | Bearer token RAM-only trên `WebBridgeServer` hết hạn sau `30 phút` (hoặc phiên TLS `ClientSession` hết hạn tuyệt đối sau `8 giờ`, hoặc vừa tải lại trang / khởi động lại server) | Đăng nhập lại `admin` / `admin-demo-secret` ngay trên giao diện; thiết kế cố ý không lưu token xuống `localStorage` để chống XSS |
| Còi trên board ESP32-S3 thật không kêu khi cắm cổng USB COM | Đấu chân `(+)` còi vào chân `5V` (không ra điện qua cổng COM trên board ESP32-S3 N16R8) | Đấu chân `(+)` của còi chủ động 2316 sang chân **`3V3`** theo đúng [`so-do-noi-day.md`](../hardware/parts/so-do-noi-day.md) |

---

### Tài liệu liên quan

- [`MASTER-GUIDE-AND-DEMO.md`](MASTER-GUIDE-AND-DEMO.md) — Cẩm nang sử dụng A–Z & kịch bản demo bảo vệ 12 phút hợp nhất.
- [`DEMO-DEFENSE-2MACHINES.md`](DEMO-DEFENSE-2MACHINES.md) — Kịch bản trình diễn 4 cảnh cho 2 máy vật lý + ESP32-S3 trong 6 phút bảo vệ sống.
- [`ZONE-BEACON.md`](../hardware/ZONE-BEACON.md) & [`2026-12-25-tier2-zone-beacon.md`](../evidence/hardware/2026-12-25-tier2-zone-beacon.md) — Sơ đồ mạch ESP32-S3 và bằng chứng kiểm thử phần cứng `12/12` + HA `3,63 s`.
- [`ARCHITECTURE.md`](../design/ARCHITECTURE.md) · [`PROTOCOL.md`](../design/PROTOCOL.md) · [`SECURITY.md`](../design/SECURITY.md) · [`0003-tier2-ha-hybrid-trust-audit.md`](../adr/0003-tier2-ha-hybrid-trust-audit.md) — Đặc tả kiến trúc, giao thức EBSP/2.0 và bảo mật Tier-2.
- [`Agents.md`](../../Agents.md) — Quy trình đa agent, bản đồ sở hữu module và tổng hợp bằng chứng kiểm định `695/695`.
