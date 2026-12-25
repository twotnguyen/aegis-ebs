# Sổ tay Thực hành & Đối chiếu Trực quan AEGIS-EBS (50 Ảnh Chụp Thực Tế · Đồng bộ 4 Khung hình)

> [!CAUTION]
> **SIMULATION / TRAINING ONLY.** Đây là nguyên mẫu học thuật thuộc đồ án học phần **CMP180 — Lập trình mạng máy tính** (Đại học Công nghệ TP.HCM — **HUTECH**). Hệ thống **không** thay thế tủ báo cháy, hệ thống phát thanh sơ tán hay thiết bị an toàn sinh mạng đã được chứng nhận. Mọi cảnh báo trong quá trình thực nghiệm đều mang nhãn diễn tập (`simulation: true`, CAP `<status>Exercise</status>`); không phát cảnh báo giả tới người không tham gia thử nghiệm.

Tài liệu này là **sổ tay thực hành từng bước có ảnh chụp đối chiếu trực quan đồng bộ 4 khung hình** cho toàn bộ tính năng của **AEGIS-EBS (Tier-2 `2A + Hybrid`)**. Ngay tại **từng bước trong 10 bước cốt lõi** ([Phần 1](#phần-1--10-bước-thực-hành-cốt-lõi-đồng-bộ-4-màn-hình-macbook-3d--windows-2-cửa-sổ--esp32-s3)), bạn có thể đối chiếu song song cùng lúc **4 màn hình (lưới 2×2)** của 3 thiết bị:

1. **Khung 1 (MacBook):** Web 3D Digital Twin (`http://localhost:5173`)
2. **Khung 2 (Windows — Cửa sổ 1):** Desktop JavaFX `OperatorApp` (Phòng trực & Quản trị)
3. **Khung 3 (Windows — Cửa sổ 2):** Desktop JavaFX `ClientApp` (Máy trạm Nhân viên `DEV-A-F05-B-01`)
4. **Khung 4 (ESP32-S3):** Mô phỏng màn hình TFT + 3 LED + Còi ([`zone-beacon-simulator.html`](../hardware/zone-beacon-simulator.html))

Toàn bộ **50 ảnh chụp thật** (không chỉnh sửa, không cắt ghép) nằm trong [`docs/evidence/playbook/`](../evidence/playbook/) và được ghi nhận qua **2 phiên kiểm chứng sống đa thiết bị** (ghi chú minh bạch ở bảng dưới để mọi UUID, thời gian và số thiết bị online khớp chính xác tới từng điểm ảnh).

### Hồ sơ 2 phiên kiểm chứng gốc (Baseline của 50 ảnh chụp)

| Thông số kiểm chứng | Phiên 1 (36 ảnh gốc · Đủ 3 thiết bị vật lý) | Phiên 2 (14 ảnh đồng bộ bổ sung `mac-step*` / `win-step*`) |
|---|---|---|
| **Phiên bản mã nguồn** | Nhánh `main`, commit `8aab479` (Tier-2 `2A + Hybrid` + Live QA Polish) | Nhánh `main`, commit `3c55a49` (đồng bộ 4 khung hình cho mọi mức ưu tiên & HA) |
| **Bộ kiểm thử tự động** | **`695 / 695` PASS** (`609` Java + `61` Dashboard `node --test` + `25` Python IT) | **`695 / 695` PASS** (giữ nguyên mã nguồn, không thay đổi logic) |
| **Đầu cuối trực tuyến lúc chụp** | MacBook Primary (`192.168.1.9`) + Windows `OperatorApp`/`ClientApp` (`192.168.1.7`, `DEV-A-F05-B-01`) + **ESP32-S3 thật** (`DEV-A-F05-A-02`) → `Đã kết nối 2` | MacBook Primary (`192.168.1.9`) + Windows `OperatorApp`/`ClientApp` (`192.168.1.7`, `DEV-A-F05-B-01`) + Windows Standby HA → `Đã kết nối 1` *(mạch ESP32-S3 rút USB)* |
| **Chất lượng Web 3D & trình duyệt** | Retina `2160×1350` (`1440×900 @ 1.5x`) · **`0` Console Error · `0` Page Error · `0` Three.js Warning** | Retina `2160×1350` (`1440×900 @ 1.5x`) · **`0` Page Error · `0` Three.js Warning** *(riêng ảnh HA `ws://192.168.1.7:9444` bỏ qua poll `:9445` loopback của Mac vừa bị `kill -9`)* |
| **Thời gian & Kết quả HA Failover** | `2026-12-25 16:01–16:31Z` (`23:01–23:31` VN) · Failover xuyên máy **`7,25 s`** · Audit **`153 / 153` VALID** | `2026-12-25 20:22–20:31Z` (`2026-12-26 03:22–03:31` VN) · Failover xuyên máy **`6,51 s`** (`6,505 s` `PROMOTED haEpoch=2`, TLS `:9443` ở `6,526 s`, WS `:9444` ở `6,530 s`) |

---

## Mục lục nhảy nhanh

- [Bản đồ 50 ảnh chụp thực tế](#bản-đồ-50-ảnh-chụp-thực-tế)
- [Phần 0 — Chuẩn bị môi trường & Khởi động 3 thiết bị](#phần-0--chuẩn-bị-môi-trường--khởi-động-3-thiết-bị)
- [Phần 1 — 10 Bước Thực hành Cốt lõi Đồng bộ 4 Màn hình (MacBook 3D · Windows 2 Cửa sổ · ESP32-S3)](#phần-1--10-bước-thực-hành-cốt-lõi-đồng-bộ-4-màn-hình-macbook-3d--windows-2-cửa-sổ--esp32-s3)
  - [Bước 1 — Khởi động & Kết nối (`IDLE / ONLINE`)](#bước-1--khởi-động--kết-nối-idle--online)
  - [Bước 2 — Nhân viên gửi báo sự cố (`DEVICE_SOS`)](#bước-2--nhân-viên-gửi-báo-sự-cố-device_sos)
  - [Bước 3 — Cảnh báo mức `WARNING` (Tầng 5 vàng — Mất điện / Rò rỉ nước)](#bước-3--cảnh-báo-mức-warning-tầng-5-vàng--mất-điện--rò-rỉ-nước)
  - [Bước 4 — Cảnh báo mức `EMERGENCY` (Tầng 5 cam-đỏ — Rò rỉ khí / An ninh)](#bước-4--cảnh-báo-mức-emergency-tầng-5-cam-đỏ--rò-rỉ-khí--an-ninh)
  - [Bước 5 — Cảnh báo mức `CRITICAL` (Escalate từ SOS — Cháy Tầng 5, TRƯỚC `ACK_USER`)](#bước-5--cảnh-báo-mức-critical-escalate-từ-sos--cháy-tầng-5-trước-ack_user)
  - [Bước 6 — Nhân viên bấm `ACK_USER` (Tách bạch ACK 2 tầng + Retry `3s/6s/12s → FAILED`)](#bước-6--nhân-viên-bấm-ack_user-tách-bạch-ack-2-tầng--retry-3s6s12s--failed)
  - [Bước 7 — Cập nhật hướng dẫn (`UPDATE rev 2`)](#bước-7--cập-nhật-hướng-dẫn-update-rev-2)
  - [Bước 8 — Báo an toàn (`ALL_CLEAR` — Lệnh kép ADR-0002)](#bước-8--báo-an-toàn-all_clear--lệnh-kép-adr-0002)
  - [Bước 9 — Quản trị hệ thống, RBAC & Kiểm tra Audit SHA-256](#bước-9--quản-trị-hệ-thống-rbac--kiểm-tra-audit-sha-256)
  - [Bước 10 — Active-Standby HA Failover xuyên 2 máy (`kill -9` Mac Primary → Windows Standby `192.168.1.7`)](#bước-10--active-standby-ha-failover-xuyên-2-máy-kill--9-mac-primary--windows-standby-19216817)
- [Phần 2 — Chế độ hiển thị 3D mở rộng & 6 Tab chuyên sâu trên Web Command Center](#phần-2--chế-độ-hiển-thị-3d-mở-rộng--6-tab-chuyên-sâu-trên-web-command-center)
- [Phần 3 — Bảng tổng hợp 8 trạng thái ESP32-S3 Zone Beacon](#phần-3--bảng-tổng-hợp-8-trạng-thái-esp32-s3-zone-beacon)
- [Phần 4 — Kiểm chứng CLI, Bảo mật RBAC, Giao thức CMP180 & Chế độ Enterprise Hybrid](#phần-4--kiểm-chứng-cli-bảo-mật-rbac-giao-thức-cmp180--chế-độ-enterprise-hybrid)
- [Phần 5 — Checklist đối chiếu nhanh & Xử lý sự cố thường gặp](#phần-5--checklist-đối-chiếu-nhanh--xử-lý-sự-cố-thường-gặp)

---

## Bản đồ 50 ảnh chụp thực tế

Toàn bộ **50 tệp PNG** nằm trong [`docs/evidence/playbook/`](../evidence/playbook/): **20 ảnh Web 3D trên MacBook** (`mac-01..14` + `6` ảnh đồng bộ `mac-step*`), **22 ảnh Desktop JavaFX trên Windows** (`win-01..12` + `win-04a`, `win-10a` + `8` ảnh đồng bộ `win-step*`) và **8 ảnh mô phỏng phần cứng ESP32-S3** (`esp32-01..08`).

<details>
<summary><b>📋 Mở bảng danh mục đầy đủ 50 ảnh chụp đối chiếu</b></summary>

<br>

| STT | Tệp ảnh | Thiết bị / Nhóm | Vị trí trong sổ tay | Điểm kiểm chứng chính |
|---:|---|---|---|---|
| 01 | [`mac-01-twin-day.png`](../evidence/playbook/mac-01-twin-day.png) | Mac Web 3D | [Bước 1](#bước-1--khởi-động--kết-nối-idle--online) | Tòa nhà 3D ban ngày, HUD `PRIMARY \| SQLite \| WS \| VI \| EN \| TRỰC TIẾP`, `⚡ ECO GPU`, ESP32-S3 online |
| 02 | [`win-01-operator-login.png`](../evidence/playbook/win-01-operator-login.png) | Windows JavaFX | [Bước 1](#bước-1--khởi-động--kết-nối-idle--online) | `OperatorApp` trước login: `Host: auto`, `Port: 9443`, `CHƯA KẾT NỐI`, Tab 3 đang khóa |
| 03 | [`win-02-operator-tab1-compose.png`](../evidence/playbook/win-02-operator-tab1-compose.png) | Windows JavaFX | [Bước 1](#bước-1--khởi-động--kết-nối-idle--online) | `TLS ONLINE · admin (SYSTEM_ADMIN) @ 192.168.1.9:9443`, 9 mẫu SOP, mở khóa Tab 3 |
| 04 | [`win-03-client-idle-online.png`](../evidence/playbook/win-03-client-idle-online.png) | Windows JavaFX | [Bước 1](#bước-1--khởi-động--kết-nối-idle--online) · [Bước 9](#bước-9--quản-trị-hệ-thống-rbac--kiểm-tra-audit-sha-256) | `DEV-A-F05-B-01` `ONLINE`, Multicast `239.10.10.10:9998`, hộp thư SQLite bền vững |
| 05 | [`esp32-01-idle-online.png`](../evidence/playbook/esp32-01-idle-online.png) | ESP32-S3 Sim | [Bước 1](#bước-1--khởi-động--kết-nối-idle--online) · [Bước 9](#bước-9--quản-trị-hệ-thống-rbac--kiểm-tra-audit-sha-256) | TFT `TRUC TUYEN` + `Khong co canh bao`, LED xanh đứng, còi tắt |
| 06 | [`mac-step02-sos-card.png`](../evidence/playbook/mac-step02-sos-card.png) | Mac Web 3D | [Bước 2](#bước-2--nhân-viên-gửi-báo-sự-cố-device_sos) | Thẻ đỏ `SOS TỪ THIẾT BỊ 1` (`DEV-A-F05-B-01`), `CẢNH BÁO HOẠT ĐỘNG 0` (chưa bật đỏ tòa nhà) |
| 07 | [`win-04a-client-sos-dialog.png`](../evidence/playbook/win-04a-client-sos-dialog.png) | Windows JavaFX | [Bước 2](#bước-2--nhân-viên-gửi-báo-sự-cố-device_sos) | Hộp thoại `Báo sự cố khẩn cấp (DEVICE_SOS)` chọn loại sự cố & ghi chú vị trí |
| 08 | [`win-04-client-sos-sent.png`](../evidence/playbook/win-04-client-sos-sent.png) | Windows JavaFX | [Bước 2](#bước-2--nhân-viên-gửi-báo-sự-cố-device_sos) | Gửi `DEVICE_SOS` thành công kèm mã `0d49f63d-d921-490e-aa59-ec8da120419d` |
| 09 | [`win-05-operator-sos-inbox.png`](../evidence/playbook/win-05-operator-sos-inbox.png) | Windows JavaFX | [Bước 2](#bước-2--nhân-viên-gửi-báo-sự-cố-device_sos) | Tab `2. Báo cáo SOS (1)` hiện đúng Tầng 5/F05-B & nút `Escalate 1 chạm` |
| 10 | [`esp32-06-sos-sent.png`](../evidence/playbook/esp32-06-sos-sent.png) | ESP32-S3 Sim | [Bước 2](#bước-2--nhân-viên-gửi-báo-sự-cố-device_sos) | Giữ nút SOS 3 giây → dải đỏ chân màn hình `DA GUI SOS`, còi xác nhận, server ghi nhận |
| 11 | [`mac-step03-warning-f05.png`](../evidence/playbook/mac-step03-warning-f05.png) | Mac Web 3D | [Bước 3](#bước-3--cảnh-báo-mức-warning-tầng-5-vàng--mất-điện--rò-rỉ-nước) | Tầng 5 sáng **vàng** (`Cảnh báo (WARNING): 4`), thẻ vàng `MẤT ĐIỆN / RÒ RỈ NƯỚC` |
| 12 | [`win-step03-op-warning.png`](../evidence/playbook/win-step03-op-warning.png) | Windows JavaFX | [Bước 3](#bước-3--cảnh-báo-mức-warning-tầng-5-vàng--mất-điện--rò-rỉ-nước) | `OperatorApp` Tab 1 phát `WARNING` (`59518aed...`) + Roll-Call `48/1/0/47` |
| 13 | [`win-step03-cl-warning.png`](../evidence/playbook/win-step03-cl-warning.png) | Windows JavaFX | [Bước 3](#bước-3--cảnh-báo-mức-warning-tầng-5-vàng--mất-điện--rò-rỉ-nước) | `ClientApp` thẻ vàng `WARNING · POWER_OUTAGE`, multicast `signed hints 1` |
| 14 | [`esp32-02-warning.png`](../evidence/playbook/esp32-02-warning.png) | ESP32-S3 Sim | [Bước 3](#bước-3--cảnh-báo-mức-warning-tầng-5-vàng--mất-điện--rò-rỉ-nước) | Dải vàng `CANH BAO`, LED vàng nháy chậm (`400 ms`), còi 2 tiếng/8s, log `ACK_RECEIVED` |
| 15 | [`mac-step04-emergency-f05.png`](../evidence/playbook/mac-step04-emergency-f05.png) | Mac Web 3D | [Bước 4](#bước-4--cảnh-báo-mức-emergency-tầng-5-cam-đỏ--rò-rỉ-khí--an-ninh) | Tầng 5 bật đỏ `Khẩn cấp / Nghiêm trọng: 4`, thẻ `KHẨN CẤP RÒ RỈ KHÍ TẦNG 5` |
| 16 | [`win-step04-op-emergency.png`](../evidence/playbook/win-step04-op-emergency.png) | Windows JavaFX | [Bước 4](#bước-4--cảnh-báo-mức-emergency-tầng-5-cam-đỏ--rò-rỉ-khí--an-ninh) | `OperatorApp` Tab 1 phát `EMERGENCY · GAS_LEAK` (`437bc42a...`), Roll-Call `48/1/0/0` |
| 17 | [`win-step04-cl-emergency.png`](../evidence/playbook/win-step04-cl-emergency.png) | Windows JavaFX | [Bước 4](#bước-4--cảnh-báo-mức-emergency-tầng-5-cam-đỏ--rò-rỉ-khí--an-ninh) | `ClientApp` thẻ cam-đỏ `KHẨN CẤP · EMERGENCY · GAS_LEAK`, `signed hints 2` |
| 18 | [`esp32-03-emergency.png`](../evidence/playbook/esp32-03-emergency.png) | ESP32-S3 Sim | [Bước 4](#bước-4--cảnh-báo-mức-emergency-tầng-5-cam-đỏ--rò-rỉ-khí--an-ninh) | Dải cam đỏ `KHAN CAP`, LED đỏ nháy nhanh (`200 ms`), còi 3 tiếng/3s |
| 19 | [`mac-06-twin-critical-f05.png`](../evidence/playbook/mac-06-twin-critical-f05.png) | Mac Web 3D | [Bước 5](#bước-5--cảnh-báo-mức-critical-escalate-từ-sos--cháy-tầng-5-trước-ack_user) | Tầng 5 đỏ rực (`4` khu), `SOS TỪ THIẾT BỊ 1`, `Đã kết nối 2`, `ACK_USER 0/48` |
| 20 | [`win-07-operator-rollcall-before-ack.png`](../evidence/playbook/win-07-operator-rollcall-before-ack.png) | Windows JavaFX | [Bước 5](#bước-5--cảnh-báo-mức-critical-escalate-từ-sos--cháy-tầng-5-trước-ack_user) | Roll-Call `48/2/0/0`: hiện cả ESP32 `DEV-A-F05-A-02` & Windows `DEV-A-F05-B-01` (`RECEIVED`) |
| 21 | [`win-06-client-critical-popup.png`](../evidence/playbook/win-06-client-critical-popup.png) | Windows JavaFX | [Bước 5](#bước-5--cảnh-báo-mức-critical-escalate-từ-sos--cháy-tầng-5-trước-ack_user) | Popup đỏ `CRITICAL` rev 1 (`38113fb8...`) bật ngay với nút `Xác nhận an toàn (ACK_USER)` |
| 22 | [`esp32-04-critical.png`](../evidence/playbook/esp32-04-critical.png) | ESP32-S3 Sim | [Bước 5](#bước-5--cảnh-báo-mức-critical-escalate-từ-sos--cháy-tầng-5-trước-ack_user) · [Bước 7](#bước-7--cập-nhật-hướng-dẫn-update-rev-2) | Dải đỏ đậm `KHAN CAP - CRITICAL`, LED đỏ nháy rất nhanh (`120 ms`), còi 5 tiếng/3s |
| 23 | [`mac-step06-twin-after-ack.png`](../evidence/playbook/mac-step06-twin-after-ack.png) | Mac Web 3D | [Bước 6](#bước-6--nhân-viên-bấm-ack_user-tách-bạch-ack-2-tầng--retry-3s6s12s--failed) | Thẻ đỏ Tầng 5 cập nhật **`ACK_USER 1/48`** ngay sau khi nhân viên xác nhận |
| 24 | [`win-09-operator-rollcall-after-ack.png`](../evidence/playbook/win-09-operator-rollcall-after-ack.png) | Windows JavaFX | [Bước 6](#bước-6--nhân-viên-bấm-ack_user-tách-bạch-ack-2-tầng--retry-3s6s12s--failed) | Roll-Call `48/2/1/46`: `DEV-A-F05-B-01` biến mất khỏi danh sách chưa ACK, `46` máy `FAILED` |
| 25 | [`win-08-client-acked.png`](../evidence/playbook/win-08-client-acked.png) | Windows JavaFX | [Bước 6](#bước-6--nhân-viên-bấm-ack_user-tách-bạch-ack-2-tầng--retry-3s6s12s--failed) | `✓ BẠN ĐÃ XÁC NHẬN AN TOÀN`, Multicast `signed hints 1 (giả bị chặn 0)` |
| 26 | [`esp32-05-acked.png`](../evidence/playbook/esp32-05-acked.png) | ESP32-S3 Sim | [Bước 6](#bước-6--nhân-viên-bấm-ack_user-tách-bạch-ack-2-tầng--retry-3s6s12s--failed) | Chữ xanh `DA XAC NHAN`, LED đỏ sáng đứng (tắt nháy), **còi tắt hẳn** |
| 27 | [`mac-step07-twin-rev2.png`](../evidence/playbook/mac-step07-twin-rev2.png) | Mac Web 3D | [Bước 7](#bước-7--cập-nhật-hướng-dẫn-update-rev-2) | Tầng 5 giữ `CRITICAL` và đặt lại `ACK_USER 0/48` cho bản cập nhật `rev 2` |
| 28 | [`win-step07-op-rev2.png`](../evidence/playbook/win-step07-op-rev2.png) | Windows JavaFX | [Bước 7](#bước-7--cập-nhật-hướng-dẫn-update-rev-2) | `ĐÃ CẬP NHẬT rev 2 · alertId=dd127d5e...`, giữ nguyên UUID, `Người xác nhận 0` |
| 29 | [`win-step07-cl-rev2.png`](../evidence/playbook/win-step07-cl-rev2.png) | Windows JavaFX | [Bước 7](#bước-7--cập-nhật-hướng-dẫn-update-rev-2) | Hero header `rev 2`, cột `Rev = 2`, hướng dẫn cầu thang bộ A, bật lại `• Chờ xác nhận` |
| 30 | [`mac-07-twin-allclear.png`](../evidence/playbook/mac-07-twin-allclear.png) | Mac Web 3D | [Bước 8](#bước-8--báo-an-toàn-all_clear--lệnh-kép-adr-0002) | Tầng 5 chuyển xanh an toàn (`Bình thường / An toàn: 2`), thẻ xanh `ALL-CLEAR` |
| 31 | [`win-step08-op-allclear.png`](../evidence/playbook/win-step08-op-allclear.png) | Windows JavaFX | [Bước 8](#bước-8--báo-an-toàn-all_clear--lệnh-kép-adr-0002) | `ĐÃ PHÁT BÁO AN TOÀN (ALL-CLEAR) · hủy=dd127d5e... · tin mới=7f2ed425... (tự hết hạn 10 phút)` |
| 32 | [`win-10a-client-allclear-popup.png`](../evidence/playbook/win-10a-client-allclear-popup.png) | Windows JavaFX | [Bước 8](#bước-8--báo-an-toàn-all_clear--lệnh-kép-adr-0002) | Popup xanh lá `✓ ĐÃ AN TOÀN (ALL-CLEAR)` tái sử dụng mượt trên `ClientApp` |
| 33 | [`win-10-client-allclear.png`](../evidence/playbook/win-10-client-allclear.png) | Windows JavaFX | [Bước 8](#bước-8--báo-an-toàn-all_clear--lệnh-kép-adr-0002) | Thẻ xanh `✓ ĐÃ AN TOÀN · ALL-CLEAR` (`260afd59...`), tự hết hạn sau 10 phút |
| 34 | [`esp32-07-all-clear.png`](../evidence/playbook/esp32-07-all-clear.png) | ESP32-S3 Sim | [Bước 8](#bước-8--báo-an-toàn-all_clear--lệnh-kép-adr-0002) | Hủy cảnh báo về `TRUC TUYEN` xanh lá + đối chiếu banner `ALL CLEAR` trên firmware thật |
| 35 | [`mac-14-tab7-admin-audit.png`](../evidence/playbook/mac-14-tab7-admin-audit.png) | Mac Web 3D | [Bước 9](#bước-9--quản-trị-hệ-thống-rbac--kiểm-tra-audit-sha-256) | Tab 7: `Chuỗi toàn vẹn · 136 bản ghi · Head: cd9df48c5f5d` + nhật ký `DEVICE_ENROLLED` |
| 36 | [`mac-13-tab7-admin-devices.png`](../evidence/playbook/mac-13-tab7-admin-devices.png) | Mac Web 3D | [Bước 9](#bước-9--quản-trị-hệ-thống-rbac--kiểm-tra-audit-sha-256) · [Phần 2.2](#226-tab-7--quản-trị-chi-tiết-cấp-phát-argon2id--audit-sha-256) | Đăng ký `DEV-PLAYBOOK-01` (mật khẩu 1 lần), lọc tầng DB `PLAYBOOK` → `1 / 1` trên `481` thiết bị |
| 37 | [`win-11-operator-tab3-admin.png`](../evidence/playbook/win-11-operator-tab3-admin.png) | Windows JavaFX | [Bước 9](#bước-9--quản-trị-hệ-thống-rbac--kiểm-tra-audit-sha-256) | Tab 3: `481/481` thiết bị, ngân sách `150 / 481` (`64 KiB`), Users & Grants RBAC |
| 38 | [`mac-step10-twin-ha-promoted.png`](../evidence/playbook/mac-step10-twin-ha-promoted.png) | Mac Web 3D | [Bước 10](#bước-10--active-standby-ha-failover-xuyên-2-máy-kill--9-mac-primary--windows-standby-19216817) | Web 3D nối trực tiếp `ws://192.168.1.7:9444`, `TRỰC TIẾP`, giữ nguyên SOS + ALL-CLEAR + cảnh báo mới |
| 39 | [`win-step10-op-post-failover.png`](../evidence/playbook/win-step10-op-post-failover.png) | Windows JavaFX | [Bước 10](#bước-10--active-standby-ha-failover-xuyên-2-máy-kill--9-mac-primary--windows-standby-19216817) | `TLS ONLINE @ 192.168.1.7:9443`, giữ `2. Báo cáo SOS (1)` & phát cảnh báo mới sau failover |
| 40 | [`win-12-client-post-failover.png`](../evidence/playbook/win-12-client-post-failover.png) | Windows JavaFX | [Bước 10](#bước-10--active-standby-ha-failover-xuyên-2-máy-kill--9-mac-primary--windows-standby-19216817) | Tự chuyển sang `→ 192.168.1.7:9443 ONLINE`, nhận & ACK cảnh báo mới sau `kill -9` |
| 41 | [`esp32-08-offline-littlefs.png`](../evidence/playbook/esp32-08-offline-littlefs.png) | ESP32-S3 Sim | [Bước 10](#bước-10--active-standby-ha-failover-xuyên-2-máy-kill--9-mac-primary--windows-standby-19216817) | Dải tím `MAT WIFI` giữ nguyên `CRITICAL` trong LittleFS; mạch thật tự lên Standby trong `3,63 s` |
| 42 | [`mac-02-twin-cutaway.png`](../evidence/playbook/mac-02-twin-cutaway.png) | Mac Web 3D | [Phần 2.1](#21-các-chế-độ-hiển-thị-3d-mở-rộng--chuyển-ngôn-ngữ-tức-thì) | Chế độ `CẮT BỎ` bóc mặt kính để lộ 10 mặt sàn và lõi thang máy |
| 43 | [`mac-03-twin-explode.png`](../evidence/playbook/mac-03-twin-explode.png) | Mac Web 3D | [Phần 2.1](#21-các-chế-độ-hiển-thị-3d-mở-rộng--chuyển-ngôn-ngữ-tức-thì) | Chế độ `TÁCH TẦNG` giãn cách 10 tầng theo trục dọc thấy rõ nội thất 40 phòng |
| 44 | [`mac-04-twin-night.png`](../evidence/playbook/mac-04-twin-night.png) | Mac Web 3D | [Phần 2.1](#21-các-chế-độ-hiển-thị-3d-mở-rộng--chuyển-ngôn-ngữ-tức-thì) | Chế độ `BAN ĐÊM` với Night Sky Dome, viền neon cyan và đèn quảng trường ấm |
| 45 | [`mac-05-twin-en.png`](../evidence/playbook/mac-05-twin-en.png) | Mac Web 3D | [Phần 2.1](#21-các-chế-độ-hiển-thị-3d-mở-rộng--chuyển-ngôn-ngữ-tức-thì) | Giao diện chuyển 100% tiếng Anh (`LIVE`, `DIGITAL TWIN`, 7 tab EN) |
| 46 | [`mac-08-tab2-incidents.png`](../evidence/playbook/mac-08-tab2-incidents.png) | Mac Web 3D | [Phần 2.2.1](#221-tab-2--sự-cố-dòng-thời-gian--phát-lại-timeline-replay) | `107` sự kiện trực tiếp (`RETRY_SCHEDULED`, `DELIVERY_FAILED`), thanh tua phát lại |
| 47 | [`mac-09-tab3-chaos.png`](../evidence/playbook/mac-09-tab3-chaos.png) | Mac Web 3D | [Phần 2.2.2](#222-tab-3--chaos-phòng-thí-nghiệm-mô-phỏng-giao-diện) | `C01 Bỏ ACK`, `C02 Trễ ACK`, `C04 Ngắt kết nối` + biểu ngữ minh bạch UI Mock |
| 48 | [`mac-10-tab4-reports.png`](../evidence/playbook/mac-10-tab4-reports.png) | Mac Web 3D | [Phần 2.2.3](#223-tab-4--báo-cáo-độ-trễ-phân-phối-p50p95p99--xuất-csvjson) | `37` mẫu đo, bảng Hiện tại/Nhỏ nhất/TB/Lớn nhất, 3 biểu đồ sparkline, xuất CSV/JSON |
| 49 | [`mac-11-tab5-funnel.png`](../evidence/playbook/mac-11-tab5-funnel.png) | Mac Web 3D | [Phần 2.2.4](#224-tab-5--phễu-phễu-phân-phối--tỷ-lệ-chuyển-đổi-theo-từng-cảnh-báo) | Phễu `48 → 2 → 2 → 1` và bảng `TẤT CẢ CẢNH BÁO` theo dõi đa sự cố |
| 50 | [`mac-12-tab6-operator-web.png`](../evidence/playbook/mac-12-tab6-operator-web.png) | Mac Web 3D | [Phần 2.2.5](#225-tab-6--vận-hành-web-command-center-qua-java-webbridgeserver-9445) | Phiên `admin` Bearer RAM-only (`30 phút`), đội máy `20` online (`1` im lặng), `Đã kết nối 22` |

</details>

---

## Phần 0 — Chuẩn bị môi trường & Khởi động 3 thiết bị

### 0.1. Yêu cầu tiên quyết (Pre-flight Checklist)

- **Phần mềm trên MacBook (Máy 1 — Server Primary & 3D Twin):** JDK 24+, Maven 3.9+, Node.js 20+ & npm.
- **Phần mềm trên Laptop Windows (Máy 2 — JavaFX & Standby HA):** JDK 24+, Maven 3.9+, Git for Windows (để `run.cmd` gọi Git Bash).
- **Mạng chung:** Cả MacBook, Laptop Windows và ESP32-S3 nối vào cùng mạng LAN hoặc Wi-Fi **2,4 GHz** (có hay không có Internet đều chạy được 100% LAN offline).
- **Đồng bộ chứng chỉ tin cậy (Internal Root CA):** Chép duy nhất tệp công khai **`certs/aegis-truststore.p12`** (chỉ chứa chứng chỉ Root CA công khai, **không** chứa khóa riêng) từ Máy 1 sang đúng đường dẫn `certs/aegis-truststore.p12` trên Máy 2. Nếu chạy cụm HA xuyên máy ([Bước 10](#bước-10--active-standby-ha-failover-xuyên-2-máy-kill--9-mac-primary--windows-standby-19216817)), tạo sẵn chứng chỉ node kèm SAN IP của cả 2 máy:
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
# Chế độ tiêu chuẩn (480 thiết bị mẫu — thấy rõ cơ chế Retry 3s/6s/12s -> FAILED ở Bước 3–6):
./run

# Hoặc chế độ trình diễn sạch 2 thiết bị thật (Roll-Call gọn 2/2, 0 FAILED khi bảo vệ):
./run demo reset DEV-A-F05-A-02 DEV-A-F05-B-01 && ./run

# Hoặc chế độ Active-Standby HA Primary (mở thêm cổng nhân bản TLS :9448 cho Bước 10):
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
- **Không cần board thật (xem trước ngay trên trình duyệt):** Mở trực tiếp tệp [`docs/hardware/zone-beacon-simulator.html`](../hardware/zone-beacon-simulator.html) bằng Chrome/Edge/Safari để đối chiếu Khung 4 trong tất cả 10 bước ở Phần 1 và bảng tổng hợp ở [Phần 3](#phần-3--bảng-tổng-hợp-8-trạng-thái-esp32-s3-zone-beacon).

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
| **`9443`** | TCP / TLS 1.3 *(opt. mTLS)* | `0.0.0.0` | Kênh EBSP/2.0 uy quyền duy nhất (Operator, Client, ESP32-S3, Simulator) · khung `<= 64 KiB` · TTL phiên TLS `8 giờ` |
| **`9444`** | WS hoặc `wss://` (`--ws-tls`) | `127.0.0.1` (`--lan-status`) | Luồng `status/1` thời gian thực cho 3D Digital Twin (kiểm `Origin` chặt) |
| **`9445`** | HTTP Loopback | `127.0.0.1` | Cầu nối Java `WebBridgeServer` (RAM-only Bearer TTL `30 phút`, `/api/health`, `/api/operator/*`, `/api/admin/*`) |
| **`9446`** | TLS RMI (`rmi+tls://`) | `127.0.0.1` | `EbsStatsService` chỉ đọc (Bài 9 CMP180 · JEP 290 cả 3 phía) |
| **`9447`** | HTTP | `127.0.0.1` | `/healthz`, `/metrics` (Prometheus), `/cap/{id}.xml` (OASIS CAP 1.2 XML-DSig) |
| **`9448`** | TCP / TLS *(opt. mTLS)* | `0.0.0.0` (HA) | Kênh nhân bản Active-Standby HA (`VACUUM INTO` + SHA-256 + `haEpoch`) |
| **`9449`** | TCP / TLS *(opt. mTLS)* | `127.0.0.1` | `AlertArchive` tuần tự hóa đối tượng (Bài 6 CMP180 · JEP 290 `ObjectInputFilter`) |
| **`9999`** | UDP Broadcast | `0.0.0.0` | `DISCOVER_EBS` (Bài 7 CMP180 · chống giả mạo bằng `nonce`/`serverId` trong `SERVER_HELLO`) |
| **`9998`** | UDP Multicast (`239.10.10.10`) | LAN NIC (TTL=1) | `ALERT_HINT` ký Ed25519 kèm phạm vi `floorNumber`/`zoneCode` (Bài 8 CMP180) |
| **`5173`** | HTTP (Vite Dev UI) | `localhost` | Giao diện Web 3D Digital Twin & Command Center (7 tab song ngữ VI/EN) |

---

## Phần 1 — 10 Bước Thực hành Cốt lõi Đồng bộ 4 Màn hình (MacBook 3D · Windows 2 Cửa sổ · ESP32-S3)

Bảng ma trận dưới đây cho phép bạn nhảy thẳng tới bất kỳ bước nào trong **10 bước nghiệp vụ cốt lõi** — mỗi bước đều đặt **đồng thời 4 màn hình của 3 thiết bị** cạnh nhau theo lưới **2×2**:

| Bước | Chức năng / Trạng thái kiểm chứng | Điểm nổi bật đồng bộ 4 khung hình |
|---:|---|---|
| **[Bước 1](#bước-1--khởi-động--kết-nối-idle--online)** | Khởi động & Kết nối (`IDLE / ONLINE`) | Trusted UDP Discovery + Internal Root CA TLS + Multicast `239.10.10.10:9998` |
| **[Bước 2](#bước-2--nhân-viên-gửi-báo-sự-cố-device_sos)** | Nhân viên gửi báo sự cố (`DEVICE_SOS`) | Thẻ đỏ `SOS TỪ THIẾT BỊ 1` trên 3D & Tab 2 `OperatorApp`, tòa nhà chưa báo động đỏ |
| **[Bước 3](#bước-3--cảnh-báo-mức-warning-tầng-5-vàng--mất-điện--rò-rỉ-nước)** | Cảnh báo mức **`WARNING`** (Tầng 5 vàng) | Mất điện / rò rỉ nước: 3D vàng, thẻ vàng `ClientApp`, LED vàng nháy chậm + còi 2 tiếng |
| **[Bước 4](#bước-4--cảnh-báo-mức-emergency-tầng-5-cam-đỏ--rò-rỉ-khí--an-ninh)** | Cảnh báo mức **`EMERGENCY`** (Tầng 5 cam-đỏ) | Rò rỉ khí `GAS_LEAK`: 3D đỏ, thẻ cam-đỏ `ClientApp`, LED đỏ nháy `200 ms` + còi 3 tiếng |
| **[Bước 5](#bước-5--cảnh-báo-mức-critical-escalate-từ-sos--cháy-tầng-5-trước-ack_user)** | Cảnh báo mức **`CRITICAL`** (TRƯỚC `ACK_USER`) | Escalate 1 chạm: popup đỏ `CRITICAL`, Roll-Call tách bạch `Máy đã nhận 2` ≠ `Người xác nhận 0` |
| **[Bước 6](#bước-6--nhân-viên-bấm-ack_user-tách-bạch-ack-2-tầng--retry-3s6s12s--failed)** | Nhân viên bấm **`ACK_USER`** & Retry → `FAILED` | `ACK_USER 1/48` trên 3D, biến mất khỏi danh sách chưa ACK, 46 máy offline → `FAILED`, còi ESP32 tắt |
| **[Bước 7](#bước-7--cập-nhật-hướng-dẫn-update-rev-2)** | Cập nhật hướng dẫn (**`UPDATE rev 2`**) | Giữ nguyên UUID, tăng `rev 2`, đổi nội dung sơ tán & đặt lại yêu cầu `ACK_USER 0/48` |
| **[Bước 8](#bước-8--báo-an-toàn-all_clear--lệnh-kép-adr-0002)** | Báo an toàn (**`ALL_CLEAR`** — Lệnh kép ADR-0002) | Hủy `CRITICAL` tombstone + phát tin xanh lá tự hết hạn 10 phút đồng bộ cả 4 màn hình |
| **[Bước 9](#bước-9--quản-trị-hệ-thống-rbac--kiểm-tra-audit-sha-256)** | Quản trị hệ thống, RBAC & Kiểm tra Audit SHA-256 | Cấp thiết bị Argon2id, lọc DB `481` máy (`<= 64 KiB`), kiểm tra chuỗi băm Audit `VALID` |
| **[Bước 10](#bước-10--active-standby-ha-failover-xuyên-2-máy-kill--9-mac-primary--windows-standby-19216817)** | **Active-Standby HA Failover** (`kill -9` xuyên máy) | Windows Standby `192.168.1.7` thăng cấp `6,51 s` / `7,25 s` (`haEpoch=2`), 0 mất tin, Audit `153/153 VALID` |

---

### Bước 1 — Khởi động & Kết nối (`IDLE / ONLINE`)

- **Thao tác thực hiện:**
  1. **MacBook:** Chạy `./run` (hoặc `./run ha-primary`) rồi mở `http://localhost:5173` (Tab `Twin`).
  2. **Windows (Cửa sổ 1):** Chạy `.\run.cmd operator-ui auto` → quan sát màn hình trước khi kết nối (`CHƯA KẾT NỐI`, Tab 3 đang khóa) → nhập mật khẩu `admin-demo-secret` và bấm **`Kết nối TLS`**.
  3. **Windows (Cửa sổ 2):** Chạy `.\run.cmd client DEV-A-F05-B-01 auto`.
  4. **ESP32-S3:** Cắm nguồn board thật (`DEV-A-F05-A-02`) hoặc mở [`zone-beacon-simulator.html`](../hardware/zone-beacon-simulator.html).

*Màn hình khởi chạy `OperatorApp` trên Windows TRƯỚC khi bấm `Kết nối TLS` (`Host: auto`, `Port: 9443`, `CHƯA KẾT NỐI`, Tab 3 đang bị khóa):*

![Windows JavaFX OperatorApp màn hình trước khi đăng nhập TLS](../evidence/playbook/win-01-operator-login.png)

*Đối chiếu đồng bộ 4 khung hình SAU khi kết nối TLS thành công (`IDLE / ONLINE`):*

| MacBook — Web 3D Digital Twin | Windows (Cửa sổ 1) — `OperatorApp` |
| :---: | :---: |
| ![MacBook Web 3D Digital Twin trạng thái IDLE ONLINE ban ngày](../evidence/playbook/mac-01-twin-day.png) | ![Windows OperatorApp đã kết nối TLS ONLINE vai trò SYSTEM_ADMIN](../evidence/playbook/win-02-operator-tab1-compose.png) |
| **Windows (Cửa sổ 2) — `ClientApp`** | **ESP32-S3 — Mô phỏng màn hình & Đèn–Còi** |
| ![Windows ClientApp trạng thái ONLINE và Multicast Fast Channel](../evidence/playbook/win-03-client-idle-online.png) | ![ESP32-S3 Simulator trạng thái Idle ONLINE](../evidence/playbook/esp32-01-idle-online.png) |

- **Dấu hiệu đạt chuẩn cần đối chiếu trên 3 thiết bị:**
  - **MacBook 3D:** Thanh trên đủ 7 tab (`Twin · Sự cố · Chaos · Báo cáo · Phễu · Vận hành · Quản trị`); cụm HUD góc phải sáng **`PRIMARY | SQLite | WS | VI | EN | TRỰC TIẾP`**; thanh đáy bật **`TỔNG QUAN`** và **`⚡ ECO GPU`**; nhãn **`• MÔ PHỎNG`** (`10 TẦNG · 4 KHU/TẦNG · 40 KHU VỰC`); bảng `CHỈ SỐ` báo **`Đã kết nối 1`** *(khi ESP32-S3 thật `DEV-A-F05-A-02` đã lên mạng trước)*; dòng đáy ghi `nguồn: trực tiếp ws://localhost:9444`.
  - **Windows (2 cửa sổ):**
    - `OperatorApp` tự dò UDP `:9999` → xác minh chứng chỉ `aegis-truststore.p12` (Internal Root CA + `HTTPS` SAN) + kiểm khớp `nonce`/`serverId` trong `SERVER_HELLO` → góc phải chuyển xanh **`TLS ONLINE · admin (SYSTEM_ADMIN) @ 192.168.1.9:9443`**, mở khóa tab **`3. Quản trị hệ thống (Admin)`** và sẵn đủ **9 mẫu SOP**.
    - `ClientApp` hiện **`Thiết bị: DEV-A-F05-B-01 (Tầng 5 · F05-B · Văn phòng Kinh doanh) → 192.168.1.9:9443`** cùng huy hiệu **`ONLINE`**, thẻ xanh **`BÌNH THƯỜNG - KHÔNG CÓ CẢNH BÁO`** và dòng **`Fast channel: multicast 239.10.10.10:9998 đã tham gia — chờ hint ký Ed25519`**.
  - **ESP32-S3:** Màn hình TFT hiện dải xanh **`TRUC TUYEN`**, dòng **`Khong co canh bao`**, mã `DEV-A-F05-A-02`; đèn **Xanh (GPIO 6)** sáng đứng, còi tắt, nhật ký ghi `thiết bị khởi động, đang trực tuyến`.

---

### Bước 2 — Nhân viên gửi báo sự cố (`DEVICE_SOS`)

- **Thao tác thực hiện:**
  1. Trên **Windows `ClientApp`**, bấm nút đỏ **`🆘 BÁO SỰ CỐ / SOS`**, chọn loại **`Phát hiện khói / cháy`**, nhập ghi chú *"Phát hiện khói gần phòng kỹ thuật tầng 5 (SIMULATION)"* rồi bấm gửi.
  2. Trên **Windows `OperatorApp`**, chuyển sang tab **`2. Báo cáo SOS (1)`** để xem hộp thư sự cố.
  3. Trên **ESP32-S3** (hoặc trình mô phỏng), nhấn **giữ liên tục 3 giây** nút đỏ **`SOS (giữ 3 s) · GPIO 18`** tới khi thanh tiến trình đỏ chạy đầy.

*Hộp thoại nhập báo cáo sự cố `DEVICE_SOS` trên Windows `ClientApp`:*

![Hộp thoại Báo sự cố khẩn cấp DEVICE_SOS trên Windows ClientApp](../evidence/playbook/win-04a-client-sos-dialog.png)

*Đối chiếu đồng bộ 4 khung hình ngay sau khi nhân viên gửi `DEVICE_SOS` (TRƯỚC khi Phòng trực Escalate):*

| MacBook — Web 3D Digital Twin | Windows (Cửa sổ 1) — `OperatorApp` |
| :---: | :---: |
| ![MacBook Web 3D hiện thẻ đỏ SOS TỪ THIẾT BỊ 1 khi tòa nhà chưa báo động đỏ](../evidence/playbook/mac-step02-sos-card.png) | ![Windows OperatorApp Tab 2 hộp thư SOS thời gian thực](../evidence/playbook/win-05-operator-sos-inbox.png) |
| **Windows (Cửa sổ 2) — `ClientApp`** | **ESP32-S3 — Mô phỏng màn hình & Đèn–Còi** |
| ![Windows ClientApp xác nhận đã gửi SOS tới Phòng trực](../evidence/playbook/win-04-client-sos-sent.png) | ![ESP32-S3 Simulator sau khi nhấn giữ nút SOS 3 giây](../evidence/playbook/esp32-06-sos-sent.png) |

- **Dấu hiệu đạt chuẩn cần đối chiếu trên 3 thiết bị:**
  - **MacBook 3D:** Góc trên phải lập tức xuất hiện thẻ viền đỏ **`SOS TỪ THIẾT BỊ 1`** (`SOS DEV-A-F05-B-01`, `Tầng 5 · khu F05-B · Văn phòng Kinh doanh`, `Phát hiện khói / cháy — Phát hiện khói gần phòng kỹ thuật tầng 5 (SIMULATION)`) kèm nút **`⚡ Phát cảnh báo ngay`**. Quan trọng: **`CẢNH BÁO HOẠT ĐỘNG 0`** và mô hình tòa nhà **chưa bật đỏ** (`Khẩn cấp / Nghiêm trọng: 0`) vì hệ thống chống báo động giả — bắt buộc qua trực ban xác minh trước khi phát còi toàn tầng.
  - **Windows (2 cửa sổ):**
    - `OperatorApp` tự tăng số đếm tab thành **`2. Báo cáo SOS (1)`**, hiển thị đủ `Thiết bị: DEV-A-F05-B-01`, `Tầng: 5`, `Zone: F05-B`, `Phòng / Khu vực: Văn phòng Kinh doanh`, ghi chú sự cố và nút đỏ **`⚡ Xác minh & Phát cảnh báo ngay (Escalate 1 chạm)`**.
    - `ClientApp` hiện dòng xác nhận màu vàng phía đáy: **`✓ Đã gửi SOS tới Phòng trực (id: 0d49f63d-d921-490e-aa59-ec8da120419d)`** *(vị trí Tầng 5 / F05-B do server gắn từ phiên TLS đã xác thực, không cho phép client giả mạo vị trí tầng khác; SOS được lưu bền 30 phút qua restart)*.
  - **ESP32-S3:** Giữ đủ 3 giây → chân màn hình bật dải đỏ đậm **`DA GUI SOS`**, đèn đỏ sáng đứng, còi phát tiếng xác nhận dài, nhật ký ghi `SOS giữ đủ 3 giây: gửi DEVICE_SOS, chờ server xác nhận` và `server xác nhận SOS (ghi nhận tầng 5, zone A)`.

---

### Bước 3 — Cảnh báo mức `WARNING` (Tầng 5 vàng — Mất điện / Rò rỉ nước)

- **Thao tác thực hiện:**
  1. Trên **Windows `OperatorApp` Tab 1**, chọn mẫu SOP **`[WARNING] POWER_OUTAGE — CẢNH BÁO CÚP ĐIỆN ĐỘT XUẤT`**, chọn `Tầng: 5`, nhập tiêu đề `CẢNH BÁO MẤT ĐIỆN / RÒ RỈ NƯỚC TẦNG 5 (MÔ PHỎNG)` rồi bấm **`Phát cảnh báo (PUBLISH)`** và bấm **`Làm mới điểm danh`**.
  2. Trên **Windows `ClientApp`**, quan sát thẻ vàng bật lên (bấm `Để sau` trên popup để xem rõ cửa sổ chính).
  3. Trên trình mô phỏng **ESP32-S3**, bấm nút **`WARNING`** ở bảng server mô phỏng. *(Sau khi đối chiếu xong bước này, bấm **`Hủy (CANCEL)`** trên `OperatorApp` để chuyển sang Bước 4.)*

| MacBook — Web 3D Digital Twin | Windows (Cửa sổ 1) — `OperatorApp` |
| :---: | :---: |
| ![MacBook Web 3D Tầng 5 phát sáng vàng cảnh báo WARNING](../evidence/playbook/mac-step03-warning-f05.png) | ![Windows OperatorApp Tab 1 phát cảnh báo WARNING Tầng 5 và Roll-Call](../evidence/playbook/win-step03-op-warning.png) |
| **Windows (Cửa sổ 2) — `ClientApp`** | **ESP32-S3 — Mô phỏng màn hình & Đèn–Còi** |
| ![Windows ClientApp thẻ vàng WARNING mất điện rò rỉ nước tầng 5](../evidence/playbook/win-step03-cl-warning.png) | ![ESP32-S3 Simulator cảnh báo WARNING dải vàng LED vàng](../evidence/playbook/esp32-02-warning.png) |

- **Dấu hiệu đạt chuẩn cần đối chiếu trên 3 thiết bị:**
  - **MacBook 3D:** Toàn bộ **4 khu vực của Tầng 5** trên mô hình 3D chuyển sang màu **vàng hổ phách**; `TRẠNG THÁI KHU VỰC 40` báo **`Cảnh báo (WARNING): 4`**, `Khẩn cấp / Nghiêm trọng: 0`; `CHỈ SỐ` đo độ trễ `p50/p95/p99 = 206 ms`; thẻ **`CẢNH BÁO HOẠT ĐỘNG 1`** có thanh dọc màu vàng: **`F05 CẢNH BÁO MẤT ĐIỆN / RÒ RỈ NƯỚC TẦNG 5 (MÔ PHỎNG) · 0 FAILED · 47 unacked · ACK_USER 0/48`**.
  - **Windows (2 cửa sổ):**
    - `OperatorApp` báo xanh **`ĐÃ PHÁT THÀNH CÔNG · alertId=59518aed-d5fb-4edf-94b9-b53ee493ce62 · mục tiêu=48`**, bảng Roll-Call ghi **`Mục tiêu 48 | Máy đã nhận 1 | Người xác nhận 0 | Thất bại 47`** (sau 3 vòng retry backoff cho 47 máy offline), dòng `DEV-A-F05-B-01` ở trạng thái **`RECEIVED | Đã nhận | 1`**.
    - `ClientApp` hiển thị thẻ viền vàng **`⚠ CẢNH BÁO · WARNING · POWER_OUTAGE`** (`Alert 59518aed... · rev 1`), nút xanh **`✓ XÁC NHẬN AN TOÀN / ĐÃ ĐỌC (GỬI ACK_USER)`**, bảng hộp thư dòng `WARNING | POWER_OUTAGE | 1 | • Chờ xác nhận | SIMULATION`, và dòng kênh nhanh **`multicast 239.10.10.10:9998 — signed hints 1 (giả bị chặn 0)`**.
  - **ESP32-S3:** Dải vàng **`CANH BAO`** (`Ro ri nuoc tang 5`), chữ vàng `CHO XAC NHAN`, nút cảm ứng xanh **`CHAM DE XAC NHAN`**, đèn **Vàng (GPIO 5)** nháy chậm (`400 ms`), còi kêu nhẹ **2 tiếng chậm / 8 s** (tránh gây hoảng loạn), nhật ký ghi `ALERT_PUSH` → lưu flash → `ACK_RECEIVED`.

---

### Bước 4 — Cảnh báo mức `EMERGENCY` (Tầng 5 cam-đỏ — Rò rỉ khí / An ninh)

- **Thao tác thực hiện:**
  1. Trên **Windows `OperatorApp` Tab 1**, chọn mẫu SOP **`[EMERGENCY] HAZMAT_LEAK — KHẨN CẤP — RÒ RỈ KHÍ / HÓA CHẤT`**, chọn `Tầng: 5`, tiêu đề `KHẨN CẤP RÒ RỈ KHÍ TẦNG 5 (MÔ PHỎNG)` rồi bấm **`Phát cảnh báo (PUBLISH)`** và **`Làm mới điểm danh`**.
  2. Quan sát **MacBook 3D**, **Windows `ClientApp`**, và bấm **`EMERGENCY`** trên trình mô phỏng **ESP32-S3**. *(Hủy cảnh báo `EMERGENCY` trước khi thực hiện Bước 5.)*

| MacBook — Web 3D Digital Twin | Windows (Cửa sổ 1) — `OperatorApp` |
| :---: | :---: |
| ![MacBook Web 3D Tầng 5 bật đỏ mức EMERGENCY rò rỉ khí](../evidence/playbook/mac-step04-emergency-f05.png) | ![Windows OperatorApp Tab 1 phát cảnh báo EMERGENCY GAS_LEAK](../evidence/playbook/win-step04-op-emergency.png) |
| **Windows (Cửa sổ 2) — `ClientApp`** | **ESP32-S3 — Mô phỏng màn hình & Đèn–Còi** |
| ![Windows ClientApp thẻ cam đỏ EMERGENCY GAS_LEAK tầng 5](../evidence/playbook/win-step04-cl-emergency.png) | ![ESP32-S3 Simulator cảnh báo EMERGENCY dải cam đỏ LED đỏ](../evidence/playbook/esp32-03-emergency.png) |

- **Dấu hiệu đạt chuẩn cần đối chiếu trên 3 thiết bị:**
  - **MacBook 3D:** Tầng 5 bật **đỏ cảnh báo** trên cả 4 khu (`TRẠNG THÁI KHU VỰC 40`: **`Khẩn cấp / Nghiêm trọng: 4`**), chấm `TẤT CẢ` và `F05` chuyển đỏ; `CHỈ SỐ` hiện `p50 (ms): 88`, `p95/p99 (ms): 206`; thẻ **`CẢNH BÁO HOẠT ĐỘNG 1`** viền đỏ ghi **`F05 KHẨN CẤP RÒ RỈ KHÍ TẦNG 5 (MÔ PHỎNG) · 0 FAILED · 47 unacked · ACK_USER 0/48`**.
  - **Windows (2 cửa sổ):**
    - `OperatorApp` báo **`ĐÃ PHÁT THÀNH CÔNG · alertId=437bc42a-f159-42ac-ba01-444d371378ed · mục tiêu=48`**, `Ưu tiên: EMERGENCY`, `Loại: GAS_LEAK`; Roll-Call cho thấy `DEV-A-F05-B-01` đã **`RECEIVED`** (`Máy đã nhận 1`, `Người xác nhận 0`), còn 47 thiết bị offline đang ở trạng thái **`RETRY_SCHEDULED`** (`Lần gửi: 3`).
    - `ClientApp` đổi sang thẻ cam-đỏ **`⚠ KHẨN CẤP · EMERGENCY · GAS_LEAK`** (`Alert 437bc42a... · rev 1`), nội dung hướng dẫn *"Đóng kín cửa phòng, tắt nguồn lửa/điện không cần thiết, che mũi miệng..."*, cột bảng màu cam-đỏ `EMERGENCY | GAS_LEAK | 1 | • Chờ xác nhận`, và dòng multicast tăng lên **`signed hints 2 (giả bị chặn 0), SYNC đánh thức 1`**.
  - **ESP32-S3:** Dải cam đỏ **`KHAN CAP`** (`Su co dien tang 5`), đèn **Đỏ (GPIO 4)** nháy nhanh (`200 ms`), còi kêu **3 tiếng vừa / chu kỳ 3 s**, nhật ký ghi `ALERT_PUSH` + `ACK_RECEIVED`. *(Trên mạch thật ESP32-S3, độ trễ nhận `EMERGENCY` đo đạt `232,4 ms`.)*

---

### Bước 5 — Cảnh báo mức `CRITICAL` (Escalate từ SOS — Cháy Tầng 5, TRƯỚC `ACK_USER`)

- **Thao tác thực hiện:**
  1. Trên **Windows `OperatorApp` Tab 2** (`2. Báo cáo SOS (1)`), chọn dòng SOS của `DEV-A-F05-B-01` rồi bấm **`⚡ Xác minh & Phát cảnh báo ngay (Escalate 1 chạm)`** và xác nhận.
  2. **Chưa bấm `ACK_USER`** trên `ClientApp`: đối chiếu ngay popup đỏ trên `ClientApp`, bảng Điểm danh Roll-Call trên `OperatorApp` Tab 1, mô hình 3D trên MacBook, và mức **`CRITICAL`** trên ESP32-S3.

| MacBook — Web 3D Digital Twin | Windows (Cửa sổ 1) — `OperatorApp` |
| :---: | :---: |
| ![MacBook Web 3D Tầng 5 đỏ rực CRITICAL và thẻ SOS trực tiếp](../evidence/playbook/mac-06-twin-critical-f05.png) | ![Windows OperatorApp bảng Điểm danh Roll-Call trước khi bấm ACK_USER](../evidence/playbook/win-07-operator-rollcall-before-ack.png) |
| **Windows (Cửa sổ 2) — `ClientApp`** | **ESP32-S3 — Mô phỏng màn hình & Đèn–Còi** |
| ![Windows ClientApp bật popup cảnh báo CRITICAL rev 1](../evidence/playbook/win-06-client-critical-popup.png) | ![ESP32-S3 Simulator cảnh báo CRITICAL dải đỏ đậm còi 5 tiếng](../evidence/playbook/esp32-04-critical.png) |

- **Dấu hiệu đạt chuẩn cần đối chiếu trên 3 thiết bị:**
  - **MacBook 3D:** Toàn bộ **4 khu của Tầng 5** sáng đỏ rực (`Khẩn cấp / Nghiêm trọng: 4`, `Ngoại tuyến: 36`); thẻ đỏ **`SOS TỪ THIẾT BỊ 1`** vẫn hiện phía trên; `CHỈ SỐ` báo **`Đã kết nối 2`** (ESP32-S3 thật + Windows `ClientApp`), `p50: 57 ms`, `p95/p99: 297 ms`; thẻ **`CẢNH BÁO HOẠT ĐỘNG 1`** ghi rõ **`F05 KHẨN CẤP TỪ SOS — F05-B (Văn phòng Kinh doanh) · 0 FAILED · 46 unacked · ACK_USER 0/48`**.
  - **Windows (2 cửa sổ):**
    - `OperatorApp` Tab 1 chứng minh sự **tách bạch tuyệt đối giữa ACK tầng 1 (`ACK_RECEIVED`) và ACK tầng 2 (`ACK_USER`)**: **`Mục tiêu: 48` | `Máy đã nhận: 2` | `Người xác nhận: 0` | `Thất bại: 0`**. Bảng `Danh sách thiết bị CHƯA bấm Xác nhận an toàn (ACK_USER)` hiển thị **đồng thời cả 2 thiết bị thật** là **`DEV-A-F05-A-02`** (mạch ESP32-S3 thật, `F05-A · RECEIVED · Đã nhận · 1`) và **`DEV-A-F05-B-01`** (Windows JavaFX, `F05-B · RECEIVED · Đã nhận · 1`), còn 46 máy offline đang ở **`RETRY_SCHEDULED`** (`Lần gửi: 2`).
    - `ClientApp` lập tức bật cửa sổ popup trên cùng **`⚠ CRITICAL — KHẨN CẤP TỪ SOS — F05-B (Văn phòng Kinh doanh)`** (`Alert: 38113fb8-db11-488d-90d1-686109b58693 rev 1 | Mức độ: CRITICAL | Loại: FIRE`) với 2 nút **`Xác nhận an toàn (ACK_USER)`** và `Để sau`.
  - **ESP32-S3:** Dải đỏ đậm **`KHAN CAP - CRITICAL`** (`Dien tap chay tang 5`), đèn **Đỏ (GPIO 4)** nháy rất nhanh (`120 ms`), còi kêu dồn dập **5 tiếng / chu kỳ 3 s**, nút cảm ứng xanh **`CHAM DE XAC NHAN`** chờ người có mặt xác nhận.

---

### Bước 6 — Nhân viên bấm `ACK_USER` (Tách bạch ACK 2 tầng + Retry `3s/6s/12s → FAILED`)

- **Thao tác thực hiện:**
  1. Trên popup `CRITICAL` của **Windows `ClientApp`**, bấm nút **`Xác nhận an toàn (ACK_USER)`**.
  2. Trên trình mô phỏng **ESP32-S3**, bấm nút cứng xanh **`XÁC NHẬN (GPIO 7)`** (hoặc chạm nút `CHAM DE XAC NHAN` trên màn hình TFT).
  3. Đợi ~20–25 giây để server hoàn tất hết 3 vòng thử lại backoff (`3 s / 6 s / 12 s`) cho các máy offline, rồi bấm **`Làm mới điểm danh`** trên `OperatorApp` Tab 1.

| MacBook — Web 3D Digital Twin | Windows (Cửa sổ 1) — `OperatorApp` |
| :---: | :---: |
| ![MacBook Web 3D cập nhật ACK_USER 1 trên 48 sau khi nhân viên xác nhận](../evidence/playbook/mac-step06-twin-after-ack.png) | ![Windows OperatorApp Roll-Call sau ACK_USER và 46 máy offline chuyển FAILED](../evidence/playbook/win-09-operator-rollcall-after-ack.png) |
| **Windows (Cửa sổ 2) — `ClientApp`** | **ESP32-S3 — Mô phỏng màn hình & Đèn–Còi** |
| ![Windows ClientApp sau khi bấm ACK_USER và nhận multicast signed hint](../evidence/playbook/win-08-client-acked.png) | ![ESP32-S3 Simulator sau khi bấm XÁC NHẬN gửi ACK_USER còi tắt hẳn](../evidence/playbook/esp32-05-acked.png) |

- **Dấu hiệu đạt chuẩn cần đối chiếu trên 3 thiết bị:**
  - **MacBook 3D:** Tầng 5 vẫn giữ màu đỏ vì sự cố đang hiệu lực, nhưng thẻ **`CẢNH BÁO HOẠT ĐỘNG 1`** cập nhật tức thì bộ đếm xác nhận của con người thành **`ACK_USER 1/48`** (`F05 CẢNH BÁO CHÁY TẦNG 5 — SƠ TÁN KHẨN CẤP (MÔ PHỎNG) · 0 FAILED · 47 unacked · ACK_USER 1/48`, `p50: 121 ms`).
  - **Windows (2 cửa sổ):**
    - `OperatorApp` cập nhật chuẩn xác 4 thẻ đếm: **`Mục tiêu: 48` | `Máy đã nhận: 2` | `Người xác nhận: 1` | `Thất bại: 46`**. Thiết bị **`DEV-A-F05-B-01` biến mất khỏi bảng chưa xác nhận**, chỉ còn `DEV-A-F05-A-02` (chưa bấm nút vật lý GPIO 7) ở `RECEIVED` và 46 máy offline đã thử đủ **`Lần gửi: 4`** (1 lần đầu + 3 lần retry) chuyển sang **`FAILED`**.
    - `ClientApp` đóng popup, nút trên thẻ chính đổi sang màu xám **`✓ BẠN ĐÃ XÁC NHẬN AN TOÀN (ACK_USER ĐÃ GHI)`**, cột `Xác nhận` trong hộp thư chuyển xanh **`✓ Đã xác nhận`**, dòng kênh nhanh xác nhận **`multicast 239.10.10.10:9998 — signed hints 1 (giả bị chặn 0)`**.
  - **ESP32-S3:** Chữ `CHO XAC NHAN` đổi thành xanh lá **`DA XAC NHAN`**, ẩn nút chạm, **còi tắt hẳn** (không còn vòng sóng âm thanh), đèn **Đỏ** chuyển sang sáng đứng (không nháy) báo hiệu sự cố vẫn đang hiệu lực nhưng đã có người tiếp nhận.

---

### Bước 7 — Cập nhật hướng dẫn (`UPDATE rev 2`)

- **Thao tác thực hiện:**
  1. Trên **Windows `OperatorApp` Tab 1** (giữ nguyên `Alert ID` của cảnh báo `CRITICAL` hiện hành), sửa ô `Hướng dẫn` thành *"CẬP NHẬT REV 2: Di chuyển ngay theo cầu thang bộ A, tuyệt đối không dùng thang máy! (MÔ PHỎNG)"*.
  2. Bấm nút màu cam **`Cập nhật (UPDATE)`** rồi bấm **`Làm mới điểm danh`**.

| MacBook — Web 3D Digital Twin | Windows (Cửa sổ 1) — `OperatorApp` |
| :---: | :---: |
| ![MacBook Web 3D cập nhật rev 2 giữ CRITICAL và đặt lại ACK_USER 0 trên 48](../evidence/playbook/mac-step07-twin-rev2.png) | ![Windows OperatorApp Tab 1 báo ĐÃ CẬP NHẬT rev 2 và reset Roll-Call](../evidence/playbook/win-step07-op-rev2.png) |
| **Windows (Cửa sổ 2) — `ClientApp`** | **ESP32-S3 — Mô phỏng màn hình & Đèn–Còi** |
| ![Windows ClientApp hiển thị rev 2 nội dung sơ tán mới và yêu cầu ACK lại](../evidence/playbook/win-step07-cl-rev2.png) | ![ESP32-S3 giao diện đỏ CRITICAL giữ màu khi cập nhật rev 2](../evidence/playbook/esp32-04-critical.png) |

- **Dấu hiệu đạt chuẩn cần đối chiếu trên 3 thiết bị:**
  - **MacBook 3D:** Tầng 5 giữ nguyên sắc đỏ **`Khẩn cấp / Nghiêm trọng: 4`**, đồng thời bộ đếm trên thẻ cảnh báo **đặt lại từ `ACK_USER 1/48` về `ACK_USER 0/48`** để bảo đảm nhân viên xác nhận lại hướng dẫn sơ tán mới (`rev 2`) thay vì dùng lại xác nhận cũ của `rev 1`.
  - **Windows (2 cửa sổ):**
    - `OperatorApp` hiện dòng vàng **`ĐÃ CẬP NHẬT rev 2 · alertId=dd127d5e-82ab-42ef-91af-8a43eafeef2e`** (giữ nguyên đúng UUID cũ, chỉ tăng số phiên bản `revision=2`), thẻ **`Người xác nhận`** quay về **`0`** và `DEV-A-F05-B-01` quay lại bảng chưa xác nhận ở trạng thái `RECEIVED | Đã nhận | 1`.
    - `ClientApp` giữ nguyên 1 dòng duy nhất trong hộp thư (không tạo bản ghi trùng lặp!), tăng cột **`Rev`** thành **`2`**, tiêu đề góc phải thẻ đổi thành **`Alert dd127d5e-82ab-42ef-91af-8a43eafeef2e · rev 2`**, nội dung thân thẻ hiển thị đúng **`CẬP NHẬT REV 2: Di chuyển ngay theo cầu thang bộ A, tuyệt đối không dùng thang máy! (MÔ PHỎNG)`**, cột trạng thái trở lại **`• Chờ xác nhận`** và bật lại nút xanh **`✓ XÁC NHẬN AN TOÀN / ĐÃ ĐỌC (GỬI ACK_USER)`**.
  - **ESP32-S3 *(ghi chú trung thực)*:** Trên **firmware thật** (`firmware/zone-beacon`), khi nhận `UPDATE rev 2` cho cùng `alertId`, thiết bị ghi đè bản `rev 1` trong LittleFS, hiển thị nội dung hướng dẫn mới ngay trên đúng giao diện đỏ **`KHAN CAP - CRITICAL`**, bật lại còi/đèn nháy và yêu cầu người dùng nhấn xác nhận lại. Trình mô phỏng HTML (`zone-beacon-simulator.html`) chỉ mô phỏng cố định 1 mẫu nội dung `CRITICAL` (nên ảnh minh họa ở Khung 4 dùng lại bố cục đỏ `esp32-04-critical.png`). *(Bản `rev=2` thật cũng được lưu vết trong TLS `AlertArchive :9449` và CAP 1.2 XML `<references>` ở [Phần 4.3](#43-tls-alertarchive-9449-bài-6-cmp180--tuần-tự-hóa-đối-tượng-qua-tls--jep-290) & [Phần 4.5](#45-chuẩn-mở-oasis-cap-12-ký-số-w3c-enveloped-xml-dsig).)*

---

### Bước 8 — Báo an toàn (`ALL_CLEAR` — Lệnh kép ADR-0002)

- **Thao tác thực hiện:**
  1. Trên **Windows `OperatorApp` Tab 1**, bấm nút xanh lá **`Báo an toàn (ALL-CLEAR)`** (mẫu lệnh kép **ADR-0002**: tự động hủy cảnh báo `CRITICAL` hiện hành bằng tombstone và phát cảnh báo mới mức `INFO` loại `ALL_CLEAR` tự hết hạn sau **10 phút**).
  2. Trên **Windows `ClientApp`**, quan sát popup xanh lá **`✓ ĐÃ AN TOÀN (ALL-CLEAR)`** bật lên mượt mà (`PopupActionController` tái sử dụng đa chu kỳ, không deadlock AWT) rồi bấm **`Xác nhận an toàn (ACK_USER)`**.
  3. Trên trình mô phỏng **ESP32-S3**, bấm **`Hủy cảnh báo đang hiển thị`** (`#btnCancel`).

*Popup xanh lá `✓ ĐÃ AN TOÀN (ALL-CLEAR)` bật tự động trên Windows `ClientApp` trước khi nhân viên bấm xác nhận:*

![Popup xanh lá ĐÃ AN TOÀN ALL-CLEAR trên Windows ClientApp](../evidence/playbook/win-10a-client-allclear-popup.png)

*Đối chiếu đồng bộ 4 khung hình sau lệnh Báo an toàn (`ALL_CLEAR`):*

| MacBook — Web 3D Digital Twin | Windows (Cửa sổ 1) — `OperatorApp` |
| :---: | :---: |
| ![MacBook Web 3D Tầng 5 chuyển xanh an toàn sau ALL-CLEAR](../evidence/playbook/mac-07-twin-allclear.png) | ![Windows OperatorApp báo ĐÃ PHÁT BÁO AN TOÀN ALL-CLEAR hủy tin cũ và phát tin mới 10 phút](../evidence/playbook/win-step08-op-allclear.png) |
| **Windows (Cửa sổ 2) — `ClientApp`** | **ESP32-S3 — Mô phỏng màn hình & Đèn–Còi** |
| ![Windows ClientApp trạng thái Báo an toàn ALL-CLEAR đã xác nhận](../evidence/playbook/win-10-client-allclear.png) | ![ESP32-S3 Simulator trở về màn hình xanh an toàn sau khi hủy cảnh báo](../evidence/playbook/esp32-07-all-clear.png) |

- **Dấu hiệu đạt chuẩn cần đối chiếu trên 3 thiết bị:**
  - **MacBook 3D:** Tầng 5 tắt hoàn toàn ánh đỏ, chuyển sang trạng thái an toàn (`Bình thường / An toàn: 2`, `Khẩn cấp / Nghiêm trọng: 0`); thẻ **`CẢNH BÁO HOẠT ĐỘNG 1`** đổi sang viền xanh lá: **`F05 ĐÃ AN TOÀN (ALL-CLEAR) — SỰ CỐ ĐÃ ĐƯỢC KHẮC PHỤC · 0 FAILED · 46 unacked · ACK_USER 1/48`**.
  - **Windows (2 cửa sổ):**
    - `OperatorApp` xác nhận rõ cấu trúc lệnh kép ADR-0002 ở dòng trạng thái xanh: **`ĐÃ PHÁT BÁO AN TOÀN (ALL-CLEAR · Tầng 5) · hủy=dd127d5e-82ab-42ef-91af-8a43eafeef2e · tin mới=7f2ed425-cc5a-45e2-8bee-9e4887e21cb4 (tự hết hạn 10 phút)`**; sau khi nhân viên xác nhận, Roll-Call báo **`Người xác nhận: 1`** và `DEV-A-F05-B-01` biến mất khỏi bảng chưa xác nhận.
    - `ClientApp` thay thẻ đỏ `CRITICAL` bằng thẻ xanh lá **`✓ ĐÃ AN TOÀN · ALL-CLEAR · ALL_CLEAR`** kèm mốc tự hết hạn sau 10 phút (`Hết hạn: 2026-12-25T16:23:25...`), nút chuyển **`✓ BẠN ĐÃ XÁC NHẬN AN TOÀN (ACK_USER ĐÃ GHI)`**, hộp thư chỉ còn duy nhất dòng `INFO | ALL_CLEAR | ✓ Đã xác nhận | SIMULATION` (bản `CRITICAL` cũ đã bị tombstone nên không bao giờ bị hồi sinh khi bấm `SYNC`).
  - **ESP32-S3 *(ghi chú trung thực Simulator HTML vs Firmware thật)*:** Trong tệp mô phỏng `zone-beacon-simulator.html` (xây dựng trước ADR-0002), nút **`Hủy cảnh báo đang hiển thị`** (`#btnCancel`) đưa màn hình về xanh **`TRUC TUYEN`** + **`Khong co canh bao`**, LED **Xanh (GPIO 6)** sáng đứng, còi tắt. Trên **firmware ESP32-S3 thật** (`firmware/zone-beacon/src/display.cpp`, dòng 155–237), khi nhận lệnh kép `ALL_CLEAR`, màn hình TFT hiển thị hẳn giao diện xanh lục đậm với tiêu đề **`AEGIS - DA AN TOAN`**, dải xanh **`ALL CLEAR / DA AN TOAN`**, LED xanh đứng và **2 tiếng bíp ngắn `70 ms`** không lặp trước khi tự hết hạn sau 10 phút.

---

### Bước 9 — Quản trị hệ thống, RBAC & Kiểm tra Audit SHA-256

- **Thao tác thực hiện:**
  1. **MacBook Web (Tab `7. Quản trị`):** Đăng ký thiết bị mới **`DEV-PLAYBOOK-01`** (Tầng 5, Khu A) → quan sát mật khẩu ngẫu nhiên Argon2id **chỉ hiện 1 lần** → gõ `PLAYBOOK` vào ô tìm kiếm tầng DB → cuộn xuống mục `NHẬT KÝ AUDIT` và bấm **`Kiểm tra chuỗi Audit (SHA-256)`** (`GET /api/admin/audit/verify`). *(Nhấn `Đăng xuất` ở đầu tab để thu hồi phiên qua `POST /api/admin/logout` khi xong.)*
  2. **Windows `OperatorApp` (Tab `3. Quản trị hệ thống (Admin)`):** Bấm **`Làm mới toàn bộ Admin`** để xem đồng bộ tổng quan, danh sách Users, Grants RBAC và giới hạn khung EBSP/2.0 `64 KiB`.
  3. **Tác động lên đầu cuối (`ClientApp` & `ESP32-S3`):** Ở trạng thái bình thường cả hai giữ `ONLINE`; nếu khóa tài khoản hoặc khóa thiết bị ngay trên tab Quản trị, server lập tức **đóng socket TLS trong `3,5 ms`** và thiết bị bị đẩy khỏi trạng thái `ONLINE`.

*Thao tác cấp phát thiết bị mới `DEV-PLAYBOOK-01` (mật khẩu 1 lần Argon2id `19 MiB`) & tìm kiếm trực tiếp tầng DB trên Web Tab 7 (`1 / 1` trên tổng `481` thiết bị):*

![Web Dashboard Tab 7 Quản trị đăng ký thiết bị mới và tìm kiếm tầng DB](../evidence/playbook/mac-13-tab7-admin-devices.png)

*Đối chiếu đồng bộ 4 khung hình cho quản trị RBAC & kiểm định toàn vẹn Audit SHA-256:*

| MacBook — Web 3D Digital Twin (Tab 7 Quản trị) | Windows (Cửa sổ 1) — `OperatorApp` (Tab 3 Admin) |
| :---: | :---: |
| ![Web Dashboard Tab 7 xác minh chuỗi băm Audit SHA-256 toàn vẹn](../evidence/playbook/mac-14-tab7-admin-audit.png) | ![Windows OperatorApp Tab 3 Quản trị hệ thống RBAC và giới hạn khung 64 KiB](../evidence/playbook/win-11-operator-tab3-admin.png) |
| **Windows (Cửa sổ 2) — `ClientApp`** | **ESP32-S3 — Mô phỏng màn hình & Đèn–Còi** |
| ![Windows ClientApp giữ kết nối ONLINE cho tới khi bị Admin thu hồi hoặc khóa](../evidence/playbook/win-03-client-idle-online.png) | ![ESP32-S3 trạng thái ONLINE bình thường trước khi bị Admin khóa thiết bị](../evidence/playbook/esp32-01-idle-online.png) |

- **Dấu hiệu đạt chuẩn cần đối chiếu trên 3 thiết bị:**
  - **MacBook (Web Tab 7 Quản trị):**
    - Hộp kết quả xanh lá dưới nút Verify xác nhận **`Chuỗi toàn vẹn · 136 bản ghi · Head: cd9df48c5f5d`** (nếu 1 byte bất kỳ trong bảng `audit_events` bị sửa lén bằng SQL, hệ thống lập tức báo đỏ và chỉ đích danh bản ghi đầu tiên bị gãy chuỗi).
    - Ở ảnh `mac-13-tab7-admin-devices.png`: thanh xanh báo **`Mật khẩu riêng (CHỈ HIỆN 1 LẦN) cho DEV-PLAYBOOK-01`** (băm ngay bằng **OWASP Argon2id `19 MiB`**), bảng lọc tầng DB trả về **`Hiển thị 1 / 1 thiết bị`** trên tổng `481` thiết bị, nhật ký ghi dòng mới nhất **`admin | DEVICE_ENROLLED | AEGIS-BLD-A | OK`**. *(Thiết bị `DEV-PLAYBOOK-01` này cũng chính là bằng chứng "0 mất dữ liệu" sẽ sang Windows Standby ở Bước 10.)*
  - **Windows (2 cửa sổ):**
    - `OperatorApp` Tab 3 hiển thị 6 thẻ **`Tổng quan hệ thống (ADMIN_QUERY qua TLS)`**: `Users 4` · `Grants 2` · **`Devices bật/tổng 481/481`** (đã có `DEV-PLAYBOOK-01` vừa tạo từ Web!) · `Online 2` · `Alerts 0` · `Audit 142`, kèm dòng vàng **`Hiển thị 150 / 481 thiết bị (giới hạn khung EBSP 64 KiB)`** (server tự ép ngân sách khung `<= 50 KiB` kèm tìm kiếm/đếm tầng DB để không bao giờ bị đóng socket). Bảng Grants minh bạch phân quyền: `floor7` chỉ được `PUBLISH` ở `Tầng 7`; `secops` được `Toàn tòa nhà`.
    - `ClientApp` giữ **`ONLINE`** trong lúc thiết bị còn bật; ngay khi Admin bấm khóa thiết bị hoặc thu hồi quyền tài khoản đang mở phiên, server đóng socket TLS trong **`3,5 ms`** và `ClientApp` rớt khỏi `ONLINE`.
  - **ESP32-S3:** Ở trạng thái bình thường màn hình giữ **`TRUC TUYEN`** xanh lá; khi bị khóa thiết bị từ bảng Admin, server đóng kết nối TLS tức thì và thiết bị lập tức rớt khỏi `ONLINE`, từ chối mọi lần đăng nhập lại cho tới khi Admin mở khóa.

---

### Bước 10 — Active-Standby HA Failover xuyên 2 máy (`kill -9` Mac Primary → Windows Standby `192.168.1.7`)

- **Thao tác thực hiện:**
  1. **Khởi động cụm HA 2 nút xuyên máy:**
     - Trên **MacBook (`192.168.1.9`)**: chạy `./run ha-primary` (mở cổng nhân bản TLS `:9448` với `AEGIS_HA_SECRET=aegis-ha-demo`).
     - Trên **Windows (`192.168.1.7`)**: chép `certs/aegis-truststore.p12` & `certs/aegis-standby.p12` (cùng Internal Root CA, có SAN IP của cả 2 máy) rồi chạy:
       ```powershell
       .\run.cmd ha-standby 192.168.1.9:9448
       ```
  2. **Kiểm tra Standby TRƯỚC khi rút phích Primary:**
     ```bash
     curl -s http://192.168.1.7:9447/healthz
     # Output thực tế: {"status":"STANDBY","role":"STANDBY","db":false,"haEpoch":1,"lastSyncAt":"2026-12-25T16:28:52.726557200Z"}
     ```
  3. **Mô phỏng sập đột ngột (`kill -9`) trên MacBook Primary:**
     ```bash
     kill -9 <PRIMARY_PID>
     ```
     Đợi vài giây rồi kiểm tra lại `http://192.168.1.7:9447/healthz` trên Windows Standby:
     ```json
     {"status":"UP","role":"PROMOTED","db":true,"haEpoch":2}
     ```
  4. **Đối chiếu vận hành sau Failover trên cả 4 khung hình:**
     - **MacBook Web 3D:** Mở `http://127.0.0.1:5173/?ws=ws://192.168.1.7:9444` để nối trực tiếp WebSocket sang luồng `--lan-status` của Windows Standby vừa thăng cấp.
     - **Windows `OperatorApp`:** Bấm `Ngắt kết nối` → `Kết nối TLS` (giữ `Host: auto`) để tự dò sang **`192.168.1.7:9443`** và phát thử 1 cảnh báo `WARNING` Tầng 5 (`HA FAILOVER VERIFIED — STANDBY 192.168.1.7 PROMOTED (MÔ PHỎNG)`).
     - **Windows `ClientApp` & ESP32-S3:** Tự động phát hiện UDP Discovery sang `192.168.1.7:9443` mà **không cần thao tác tay**!

| MacBook — Web 3D Digital Twin (`ws://192.168.1.7:9444`) | Windows (Cửa sổ 1) — `OperatorApp` (`@ 192.168.1.7:9443`) |
| :---: | :---: |
| ![MacBook Web 3D nối trực tiếp Windows Standby 192.168.1.7:9444 sau HA failover](../evidence/playbook/mac-step10-twin-ha-promoted.png) | ![Windows OperatorApp kết nối Standby 192.168.1.7:9443 phát cảnh báo sau failover](../evidence/playbook/win-step10-op-post-failover.png) |
| **Windows (Cửa sổ 2) — `ClientApp` (`→ 192.168.1.7:9443`)** | **ESP32-S3 — Giữ bền LittleFS (`MAT WIFI`) & Tự nối Standby** |
| ![Windows ClientApp tự chuyển sang máy chủ Standby 192.168.1.7 sau failover](../evidence/playbook/win-12-client-post-failover.png) | ![ESP32-S3 Simulator mất mạng giữ nguyên CRITICAL trong LittleFS trước khi nối Standby](../evidence/playbook/esp32-08-offline-littlefs.png) |

- **Dấu hiệu đạt chuẩn cần đối chiếu trên 3 thiết bị:**
  - **MacBook 3D:** Thanh đáy hiển thị rõ **`nguồn: trực tiếp ws://192.168.1.7:9444`** cùng huy hiệu xanh **`TRỰC TIẾP`**; Tầng 5 sáng vàng cho cảnh báo mới sau failover (`Cảnh báo (WARNING): 4`); quan trọng hơn, bảng phải bảo toàn **đủ 100% trạng thái trước `kill -9`** từ Mac Primary gồm thẻ đỏ **`SOS TỪ THIẾT BỊ 1`** (`03:22:23`) và cả 2 dòng trong **`CẢNH BÁO HOẠT ĐỘNG 2`** (`F05 ĐÃ AN TOÀN (ALL-CLEAR)` nhân bản từ Primary + `F05 HA FAILOVER VERIFIED — STANDBY 192.168.1.7 PROMOTED` mới phát trên Standby). Thời gian failover đo thực tế xuyên 2 máy đạt **`6,51 s`** ở Phiên 2 (`6,505 s` `PROMOTED haEpoch=2`) và **`7,25 s`** ở Phiên 1 *(so với `1,99 s` cùng máy chuẩn, `2,39 s` mTLS trong benchmark Tier-2)*.
  - **Windows (2 cửa sổ):**
    - `OperatorApp` tự nối tới **`TLS ONLINE · admin (SYSTEM_ADMIN) @ 192.168.1.7:9443`** qua `Host: auto`, giữ nguyên tab **`2. Báo cáo SOS (1)`** và cả 2 cảnh báo (`7f2ed425...` `ALL-CLEAR` từ Primary + `d62b5d80...` `HA FAILOVER VERIFIED` mới phát), Roll-Call xác nhận `DEV-A-F05-B-01` đã **`RECEIVED`**.
    - `ClientApp` tự chuyển dòng địa chỉ sang **`→ 192.168.1.7:9443`** kèm huy hiệu xanh **`ONLINE`**, nhận multicast mới từ Windows (**`signed hints 2 (giả bị chặn 0)`**), hiển thị thẻ vàng **`HA FAILOVER VERIFIED — STANDBY PROMOTED`** và ghi nhận **`✓ BẠN ĐÃ XÁC NHẬN AN TOÀN`** qua popup tái sử dụng.
  - **ESP32-S3:** Trong vài giây Primary vừa bị `kill -9`, thanh mạng TFT chuyển tím **`MAT WIFI`** nhưng toàn bộ cảnh báo đang lưu trong flash **LittleFS** vẫn hiển thị nguyên vẹn (trên mạch thật bài thử `H10`, thậm chí rút điện cắm lại không có Wi-Fi vẫn nạp lại 15 tin trong `3,26 s`); sau **`3,63 s`** (đo thực tế trên mạch thật ESP32-S3 với HA Tier-2), mạch tự phát hiện Standby qua UDP `:9999`, bắt tay TLS bằng cùng Internal Root CA (`282 ms`), tự lên lại **`ONLINE`** và gửi bù mọi `ACK_USER` offline.

- **Bằng chứng CLI chứng minh `0` mất dữ liệu & chuỗi Audit SHA-256 liền mạch xuyên 2 máy (Phiên 1):**
  ```bash
  # Phát thử từ MacBook sang Windows Standby vừa thăng cấp (192.168.1.7:9443):
  AEGIS_PASSWORD=admin-demo-secret ./run operator publish --host 192.168.1.7 --port 9443 \
    --truststore certs/aegis-truststore.p12 --truststore-password aegis-demo \
    --user admin --floor 5 --priority WARNING --category POWER_OUTAGE \
    --title "HA FAILOVER VERIFIED — STANDBY PROMOTED" \
    --text "May chu Standby Windows (192.168.1.7) da tiep quan thanh cong (haEpoch=2). Moi thiet bi dang hoat dong binh thuong! (SIMULATION)"
  ```
  - **Output thực tế:** `OK publish alertId=d1739416-cc61-4309-9f8d-aac3ff3c2535 revision=1 deliveries=49 duplicate=false` → **`deliveries=49`** = `48` thiết bị gốc + đúng **`DEV-PLAYBOOK-01`** vừa tạo trên Mac Primary ở Bước 9 trước khi `kill -9`!
  - **Kiểm định chuỗi Audit trên DB của Windows Standby (`.\run.cmd verify-audit --db aegis-standby.db --json`):**
    ```json
    {"valid":true,"totalRows":153,"chainedRows":153,"legacyUnchainedRows":0,"headHash":"57ad06ea5ae648e00cc7505fa5917efb7cd722ebcccffd104890cebd047cbbe6","firstBrokenId":null,"firstBrokenSeq":0,"reason":null}
    ```
    Toàn bộ **`153 / 153`** bản ghi kiểm toán (nối tiếp liền mạch từ 138 bản ghi tạo trên Mac Primary + các sự kiện mới tạo trên Windows Standby) đều **`valid: true`**, `0` bản ghi gãy chuỗi!

---

## Phần 2 — Chế độ hiển thị 3D mở rộng & 6 Tab chuyên sâu trên Web Command Center

Ngoài 10 bước đồng bộ 4 màn hình ở Phần 1, giao diện Web Command Center (`http://localhost:5173`) cung cấp thêm **4 chế độ hiển thị 3D / song ngữ** trên Tab 1 và **6 tab quan sát–vận hành–quản trị chuyên sâu** (bấm nhanh bằng phím **`1–7`**).

### 2.1. Các chế độ hiển thị 3D mở rộng & Chuyển ngôn ngữ tức thì

| Chế độ `CẮT BỎ` (Cutaway — Bóc mặt kính) | Chế độ `TÁCH TẦNG` (Explode — Giãn 10 tầng) |
| :---: | :---: |
| ![Web 3D Digital Twin chế độ Cắt bỏ mặt kính](../evidence/playbook/mac-02-twin-cutaway.png) | ![Web 3D Digital Twin chế độ Tách tầng](../evidence/playbook/mac-03-twin-explode.png) |
| **Chế độ `BAN ĐÊM` (Night Sky Dome & `⚡ ECO GPU`)** | **Chuyển ngôn ngữ tức thì (`VI \| EN` → Tiếng Anh 100%)** |
| ![Web 3D Digital Twin chế độ Ban đêm với Night Sky Dome](../evidence/playbook/mac-04-twin-night.png) | ![Web 3D Digital Twin giao diện hoàn toàn tiếng Anh](../evidence/playbook/mac-05-twin-en.png) |

- **Dấu hiệu đạt chuẩn cần thấy khi thử từng nút trên thanh công cụ đáy / góc phải:**
  - **`CẮT BỎ` (`Cutaway`):** Lớp kính mặt đứng biến mất hoàn toàn, lộ rõ 10 bản sàn bê tông, hệ cột, lõi thang máy ở giữa và hành lang từng tầng.
  - **`TÁCH TẦNG` (`Explode`):** 10 tầng giãn cách theo trục thẳng đứng, nhìn trực diện bàn làm việc, phòng họp và vách ngăn trong đủ **40 phòng** (trỏ chuột vào phòng xem tên).
  - **`BAN ĐÊM` (`Night Sky Dome`):** Bầu trời chuyển vòm đêm sâu, viền tầng phát sáng cyan, biển `AEGIS TOWER` trên mái và đèn cột quảng trường sáng ánh vàng ấm, **`⚡ ECO GPU`** vẫn bật (tự hạ FPS về `0/2/10/30/60`), **`0` lỗi console / `0` cảnh báo Three.js**.
  - **`VI | EN`:** Chuyển toàn bộ 7 tab (`Twin | Incidents | Chaos | Reports | Funnel | Operator | Admin`), `TRỰC TIẾP` → `LIVE`, `• MÔ PHỎNG` → `• SIMULATION`, thanh đáy thành `OVERVIEW | CUTAWAY | EXPLODE | NIGHT | ⚡ ECO GPU` tức thì không cần tải lại trang (lưu vào `localStorage` với khóa `aegis.lang`).

### 2.2. Chi tiết các Tab 2–6 & Tab 7 trên Web Command Center

#### 2.2.1. Tab 2 — `Sự cố` (Dòng thời gian & Phát lại Timeline Replay)

- **Thao tác thực hiện:** Bấm tab **`Sự cố`** (phím `2`); bấm **`▶`** (`1x`) để tua phát lại diễn biến lên mô hình 3D, hoặc xuất báo cáo bằng **`Xuất JSON` / `Xuất CSV`**.

![Web Dashboard Tab 2 Dòng thời gian sự cố trực tiếp](../evidence/playbook/mac-08-tab2-incidents.png)

- **Dấu hiệu đạt chuẩn:** Tiêu đề **`DÒNG THỜI GIAN SỰ CỐ`** kèm huy hiệu **`107`** và **`NGUỒN TRỰC TIẾP`**; đủ thanh điều khiển phát lại (`|<`, `<<`, `▶`, `>>`, `1x`, thanh trượt `0 / 107`) và 4 nút `Tải sự cố demo`, `Xóa`, `Xuất JSON`, `Xuất CSV`; nhật ký sự kiện hiện rõ nhãn màu **`RETRY_SCHEDULED`** (vàng cam) và **`DELIVERY_FAILED`** (đỏ) gắn đúng mã `INC-260afd59-dc61-...` cùng khu vực `F05-B`/`F05-C`/`F05-D`.

#### 2.2.2. Tab 3 — `Chaos` (Phòng thí nghiệm mô phỏng giao diện)

- **Thao tác thực hiện:** Bấm tab **`Chaos`** (phím `3`).

![Web Dashboard Tab 3 Điều khiển Chaos mô phỏng giao diện](../evidence/playbook/mac-09-tab3-chaos.png)

- **Dấu hiệu đạt chuẩn:** Tiêu đề **`ĐIỀU KHIỂN CHAOS`** (`LỆNH MÔ PHỎNG`) kèm biểu ngữ vàng minh bạch: **`CHẾ ĐỘ MÔ PHỎNG GIAO DIỆN (UI Mock) — Không phải lỗi mạng thật. Để thử lỗi mạng thật (Drop ACK → Retry 3s/6s/12s → FAILED), dùng nút Demo thử lại ở tab Operator.`**; đủ 3 kịch bản **`C01 · Bỏ ACK`**, **`C02 · Trễ ACK`** (`500 ms`), **`C04 · Ngắt kết nối`** (`20%`), nút `Tắt tất cả`, `Về nguồn trực tiếp`, huy hiệu `nguồn: live` và `NHẬT KÝ LỆNH`.

#### 2.2.3. Tab 4 — `Báo cáo` (Độ trễ phân phối p50/p95/p99 & Xuất CSV/JSON)

- **Thao tác thực hiện:** Bấm tab **`Báo cáo`** (phím `4`).

![Web Dashboard Tab 4 Báo cáo độ trễ phân phối p50/p95/p99](../evidence/playbook/mac-10-tab4-reports.png)

- **Dấu hiệu đạt chuẩn:** Tiêu đề **`BÁO CÁO ĐỘ TRỄ PHÂN PHỐI`** kèm huy hiệu **`37 MẪU`** và cửa sổ lấy mẫu `23:02:25 → 23:14:07`; bảng 4 cột (`HIỆN TẠI`, `NHỎ NHẤT`, `TRUNG BÌNH`, `LỚN NHẤT`) cho `Đã kết nối`, `p50 (ms)`, `p95 (ms)`, `p99 (ms)`, `Số lần thử lại`; 3 biểu đồ sparkline xanh lá (`p50`), vàng (`p95`), đỏ (`p99`) và 3 nút **`Xuất chỉ số CSV`**, **`Xuất chỉ số JSON`**, **`Đặt lại cửa sổ`**.

#### 2.2.4. Tab 5 — `Phễu` (Phễu phân phối & Tỷ lệ chuyển đổi theo từng cảnh báo)

- **Thao tác thực hiện:** Bấm tab **`Phễu`** (phím `5`); chọn cảnh báo cần đối chiếu ở hộp chọn phía trên.

![Web Dashboard Tab 5 Phễu phân phối theo từng cảnh báo](../evidence/playbook/mac-11-tab5-funnel.png)

- **Dấu hiệu đạt chuẩn:** Tiêu đề **`PHỄU PHÂN PHỐI`** kèm huy hiệu **`1 HOẠT ĐỘNG / 2 ĐANG THEO DÕI`**; khi chọn `38113fb8-db11-488d-90d1-686109b58693 · F05 · critical (đã đóng)`, 5 thanh phễu hiện rõ từng tầng: `Mục tiêu 48 · 100%` → `Đã nhận 2 · 4%` → `Đã xác nhận 2 · 4%` → `Người xác nhận (ACK_USER) 1 · 2%` → `Thất bại 0 · 0%` (tại thời điểm đóng), kèm bảng **`TẤT CẢ CẢNH BÁO`** liệt kê đủ cả 2 cảnh báo đã phát (`260afd59...` `hoạt động` và `38113fb8...` `đã đóng`).

#### 2.2.5. Tab 6 — `Vận hành` (Web Command Center qua Java `WebBridgeServer :9445`)

- **Thao tác thực hiện:** Bấm tab **`Vận hành`** (phím `6`), đăng nhập `admin` / `admin-demo-secret` → bấm **`Đăng nhập phiên`** → đặt `Số lượng: 20` và bấm **`Khởi động đội thiết bị`**. *(Nhớ bấm **`Dừng đội thiết bị`** trước khi chạy HA Failover ở Bước 10.)*

![Web Dashboard Tab 6 Trung tâm chỉ huy Web qua Java Bridge](../evidence/playbook/mac-12-tab6-operator-web.png)

- **Dấu hiệu đạt chuẩn:**
  - Dải trạng thái xanh trên cùng ghi rõ: **`bridge: http://127.0.0.1:9445`** | **`phiên: admin (SYSTEM_ADMIN)`** (Bearer token chỉ lưu trong RAM trình duyệt, TTL **`30 phút`** trên `WebBridgeServer`; còn phiên TLS `ClientSession` có TTL tuyệt đối **`8 giờ`**) | **`đội thiết bị: 20 · trực tuyến 20 · im lặng 1`** | **`ổn`**.
  - Chú thích khẳng định kiến trúc **100% Java qua EBSP/TLS**: `Lệnh thật qua EBSP/TLS (100% Java, không dùng Python); tab Chaos chỉ là mô phỏng giao diện.`
  - Bảng `CHỈ SỐ` nhảy lên **`Đã kết nối 22`** (`20` đội máy mô phỏng + `1` Windows `ClientApp` + `1` ESP32-S3 thật).
  - Đủ các nút điều hành: `Đăng nhập phiên`, `Đăng xuất` (`POST /api/operator/logout`), `Ping health + stats`, `Khởi động đội thiết bị`, `Dừng đội thiết bị`, `Phát cảnh báo`, `Cập nhật (UPDATE)`, `Báo an toàn (ALL-CLEAR)`, **`Demo thử lại (F01-A + silent)`** (thử lỗi rớt ACK thật qua TLS), `Hủy cảnh báo`, `Điểm danh (ALERT_STATUS)`.

#### 2.2.6. Tab 7 — `Quản trị` chi tiết (Cấp phát Argon2id & Audit SHA-256)

- Toàn bộ 2 ảnh chụp thực tế của Tab 7 ([`mac-13-tab7-admin-devices.png`](../evidence/playbook/mac-13-tab7-admin-devices.png) và [`mac-14-tab7-admin-audit.png`](../evidence/playbook/mac-14-tab7-admin-audit.png)) được trình bày đối chiếu trực tiếp cạnh Windows `OperatorApp` Tab 3 ngay tại **[Bước 9 — Quản trị hệ thống, RBAC & Kiểm tra Audit SHA-256](#bước-9--quản-trị-hệ-thống-rbac--kiểm-tra-audit-sha-256)**.
- Các điểm cuối quản trị trên Java `WebBridgeServer :9445`: `POST /api/admin/devices` (sinh mật khẩu 1 lần băm **Argon2id `19 MiB`**), lọc/đếm trực tiếp tầng DB (`totalCount`/`query`/`floorNumber` trong khung `<= 50 KiB`), `GET /api/admin/audit/verify` (xác minh chuỗi băm SHA-256) và `POST /api/admin/logout` (thu hồi Bearer token tức thì khi đăng xuất).

---

## Phần 3 — Bảng tổng hợp 8 trạng thái ESP32-S3 Zone Beacon

Mở tệp [`docs/hardware/zone-beacon-simulator.html`](../hardware/zone-beacon-simulator.html) trực tiếp trên trình duyệt (không cần cắm board thật). Trình mô phỏng dùng chung logic hiển thị (`display.cpp`), 3 đèn LED rời (`hw_leds.cpp`), nhịp còi (`buzzer.cpp`) và máy trạng thái (`main.cpp`) với firmware chạy trên mạch thật ESP32-S3 (`DEV-A-F05-A-02`).

| # | Trạng thái | Màn hình TFT (`240×320`) | 3 LED rời (`GPIO 4/5/6`) & RGB onboard *(board thật)* | Nhịp còi (`GPIO 15`) | Hành vi nút `XÁC NHẬN (GPIO 7)` / `SOS (GPIO 18)` | Ảnh & Bước đối chiếu |
|---:|---|---|---|---|---|---|
| 1 | **Idle `ONLINE`** | Dải xanh `TRUC TUYEN`, chữ xanh `Khong co canh bao`, `DEV-A-F05-A-02` | **Xanh đứng** · *(RGB: xanh mờ + nhịp tim 3s)* | Tắt | `XÁC NHẬN` không tác dụng; giữ `SOS` 3 giây để báo khẩn | [`esp32-01`](../evidence/playbook/esp32-01-idle-online.png) · [Bước 1](#bước-1--khởi-động--kết-nối-idle--online) · [Bước 9](#bước-9--quản-trị-hệ-thống-rbac--kiểm-tra-audit-sha-256) |
| 2 | **`WARNING`** *(chưa ACK)* | Dải vàng `CANH BAO`, `CHO XAC NHAN`, nút xanh `CHAM DE XAC NHAN` | **Vàng nháy chậm (`400 ms`)** · *(RGB: vàng nháy `400 ms`)* | **2 tiếng chậm** (`400 ms` / `8 s`) | Nhấn `XÁC NHẬN` hoặc chạm màn hình → gửi `ACK_USER` | [`esp32-02`](../evidence/playbook/esp32-02-warning.png) · [Bước 3](#bước-3--cảnh-báo-mức-warning-tầng-5-vàng--mất-điện--rò-rỉ-nước) |
| 3 | **`EMERGENCY`** *(chưa ACK)* | Dải cam đỏ `KHAN CAP`, `CHO XAC NHAN`, `CHAM DE XAC NHAN` | **Đỏ nháy nhanh (`200 ms`)** · *(RGB: đỏ nháy `200 ms`)* | **3 tiếng vừa** (`220 ms` / `3 s`) | Nhấn `XÁC NHẬN` hoặc chạm màn hình → gửi `ACK_USER` | [`esp32-03`](../evidence/playbook/esp32-03-emergency.png) · [Bước 4](#bước-4--cảnh-báo-mức-emergency-tầng-5-cam-đỏ--rò-rỉ-khí--an-ninh) |
| 4 | **`CRITICAL`** *(chưa ACK)* | Dải đỏ đậm `KHAN CAP - CRITICAL`, `CHO XAC NHAN`, `CHAM DE XAC NHAN` | **Đỏ nháy rất nhanh (`120 ms`)** · *(RGB: đỏ nháy `120 ms`)* | **5 tiếng nhanh** (`120 ms` / `3 s`) | Nhấn `XÁC NHẬN` hoặc chạm màn hình → gửi `ACK_USER` | [`esp32-04`](../evidence/playbook/esp32-04-critical.png) · [Bước 5](#bước-5--cảnh-báo-mức-critical-escalate-từ-sos--cháy-tầng-5-trước-ack_user) · [Bước 7](#bước-7--cập-nhật-hướng-dẫn-update-rev-2) |
| 5 | **Đã `ACK_USER`** *(trên `CRITICAL`)* | Giữ nội dung cảnh báo, đổi chữ xanh **`DA XAC NHAN`**, ẩn nút chạm | Xanh xác nhận `1 s` → **Đỏ sáng đứng** · *(RGB: đỏ mờ đứng)* | **Tắt hẳn** | Sự cố đã xác nhận; giữ `SOS` 3s vẫn luôn khả dụng | [`esp32-05`](../evidence/playbook/esp32-05-acked.png) · [Bước 6](#bước-6--nhân-viên-bấm-ack_user-tách-bạch-ack-2-tầng--retry-3s6s12s--failed) |
| 6 | **Gửi `DEVICE_SOS`** *(giữ 3s)* | Chân màn hình bật dải đỏ đậm **`DA GUI SOS`** (sau thanh tiến trình 3s) | Giữ: đỏ đứng; gửi: đỏ nháy nhanh; xác nhận: **đỏ đứng** · *(RGB: xanh dương)* | 5 tiếng khi gửi + **1 tiếng dài** khi server xác nhận | Server gộp bản gửi lặp thành 1 báo cáo SOS tại Tầng 5, khu A | [`esp32-06`](../evidence/playbook/esp32-06-sos-sent.png) · [Bước 2](#bước-2--nhân-viên-gửi-báo-sự-cố-device_sos) |
| 7 | **Hủy / An toàn** | Simulator (`#btnCancel`): về xanh `TRUC TUYEN` + `Khong co canh bao` *(Board thật `ALL_CLEAR`: banner xanh **`AEGIS - DA AN TOAN`** / **`ALL CLEAR / DA AN TOAN`**)* | **Xanh lá sáng đứng** · *(RGB: xanh lá đứng)* | Simulator: tắt *(Board thật `ALL_CLEAR`: 2 bíp ngắn `70 ms` không lặp)* | Kết thúc tình huống khẩn cấp, trả phòng về bình thường | [`esp32-07`](../evidence/playbook/esp32-07-all-clear.png) · [Bước 8](#bước-8--báo-an-toàn-all_clear--lệnh-kép-adr-0002) |
| 8 | **Mất Wi-Fi + LittleFS (`H10`)** | Thanh mạng đổi tím **`MAT WIFI`** nhưng vẫn giữ trọn **`KHAN CAP - CRITICAL`** từ flash | Đỏ nháy rất nhanh *(ưu tiên cảnh báo đang tồn tại trên flash)* | Vẫn kêu theo cảnh báo chưa ACK | Bấm `XÁC NHẬN` lúc offline sẽ lưu flash và tự gửi bù `ACK_USER` khi có mạng lại | [`esp32-08`](../evidence/playbook/esp32-08-offline-littlefs.png) · [Bước 10](#bước-10--active-standby-ha-failover-xuyên-2-máy-kill--9-mac-primary--windows-standby-19216817) |

> [!NOTE]
> **Ghi chú trung thực học thuật:** Tệp [`zone-beacon-simulator.html`](../hardware/zone-beacon-simulator.html) mô phỏng độc lập 1 nội dung `CRITICAL` cố định và nút `#btnCancel` (viết trước ADR-0002). Trên **firmware ESP32-S3 thật** (`firmware/zone-beacon/src/display.cpp` dòng 155–237), lệnh `UPDATE rev 2` cập nhật nội dung mới và yêu cầu xác nhận lại trên đúng màn hình đỏ `CRITICAL`; lệnh kép `ALL_CLEAR` bật hẳn giao diện xanh lục `AEGIS - DA AN TOAN` / `ALL CLEAR` kèm 2 tiếng bíp ngắn `70 ms`; còn bài thử `H10` chứng minh rút điện cắm lại không có Wi-Fi vẫn nạp lại 15 cảnh báo từ LittleFS trong `3,26 s` ([`2026-12-25-tier2-zone-beacon.md`](../evidence/hardware/2026-12-25-tier2-zone-beacon.md)).

---

## Phần 4 — Kiểm chứng CLI, Bảo mật RBAC, Giao thức CMP180 & Chế độ Enterprise Hybrid

Các lệnh dưới đây chạy trực tiếp từ terminal trên máy đang chạy Server (MacBook hoặc Windows với `.\run.cmd`). Mỗi mục đính kèm **output thực đo nguyên bản** từ phiên kiểm chứng để đối chiếu 1:1.

### 4.1. Kiểm chứng Phân quyền Scoped RBAC (`floor7` bị chặn khi phát sang Tầng 5)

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

### 4.2. TLS RMI `:9446` (Bài 9 CMP180 · JEP 290 `ObjectInputFilter`)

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
- Dòng đầu mục `Recent audit` lưu vết đầy đủ lệnh `ALERT_PUBLISH FORBIDDEN` vừa bị chặn ở mục 4.1 và `DEVICE_ENROLLED` ở Bước 9.

### 4.3. TLS `AlertArchive` `:9449` (Bài 6 CMP180 · Tuần tự hóa đối tượng qua TLS + JEP 290)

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

### 4.4. Kiểm định chuỗi băm SHA-256 Audit Hash-Chain bằng CLI

**Lệnh thực hiện:**
```bash
./run verify-audit --db aegis.db --json
```
*(Thay `aegis.db` bằng đường dẫn tệp SQLite thực tế của bạn. Trên JDK 24/27, `sqlite-jdbc` có thể in kèm cảnh báo `native-access` vô hại ra `stderr`, phần JSON chuẩn nằm trên `stdout`.)*

**Output thực tế đối chiếu trên Primary (`rc=0`):**
```json
{"valid":true,"totalRows":138,"chainedRows":138,"legacyUnchainedRows":0,"headHash":"c31b66fd115fea01af9973d6c622e5b4c4876d9a976d3673d19ac659c1d1aab3","firstBrokenId":null,"firstBrokenSeq":0,"reason":null}
```

### 4.5. Chuẩn mở OASIS CAP 1.2 ký số W3C Enveloped XML-DSig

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

### 4.6. Endpoints sức khỏe (`/healthz`, `/api/health`) & Prometheus (`/metrics`)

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

### 4.7. Chế độ Enterprise Hybrid (PostgreSQL 18.3), Bảo mật `wss://` + mTLS & Multicast Benchmark

| Tính năng nâng cao | Lệnh chạy thực tế | Dấu hiệu đạt chuẩn cần đối chiếu |
|---|---|---|
| **Enterprise Hybrid PostgreSQL 18.3 + HikariCP** (`26` bảng `db/pg/001..004` + `pg_try_advisory_lock`) | `docker compose up -d && ./run postgres` | `/api/health` trả về `"dbDialect":"POSTGRES"`, HUD Web chuyển từ `SQLite` sang `PostgreSQL`; mở thêm server thứ 2 vào cùng DB sẽ bị khóa lãnh đạo phân tán chặn split-brain |
| **Chế độ tăng cường toàn phần (`wss://` + bắt buộc mTLS)** | `./run --ws-tls --require-mtls` *(tạo cert client bằng `scripts/gen-server-cert.sh certs aegis-demo --client-cert dev01`, rồi truyền `AEGIS_CLIENT_KEYSTORE=certs/client-dev01.p12`)* | `/api/health` trả về `"wsTls":true,"mtlsRequired":true`, HUD Web chuyển thành `WSS`, client không có chứng chỉ `clientAuth` hợp lệ bị từ chối ngay tầng TLS handshake |
| **Cấp mật khẩu riêng Argon2id cho từng thiết bị** | `./run --unique-device-secrets` | Server sinh khóa riêng cho toàn bộ thiết bị thay vì `device-demo-secret` và lưu bảng mật khẩu tạm với quyền `chmod 0600` |
| **Benchmark Scoped Ed25519 Multicast (Bài 8 CMP180)** | `mvn -q -pl aegis-network-lab compile exec:java -Dexec.mainClass=aegis.networklab.LabMain -Dexec.args="bench --subscribers 16 --messages 100 --target-ratio 0.1"` *(đổi `--target-ratio 1.0` cho mốc kéo toàn phần 100%)* | Đo thực tế trên `239.10.10.10`: **Scoped 10%** (`500` frame / `163.901 B`) giảm **`−84,8%` frame / `−85,5%` byte** so với kéo toàn phần (`3.300` / `1.134.238 B`), và tốn `+150,0%` frame / `+59,5%` byte so với `TCP_SCOPED_FANOUT` (`200` / `102.762 B`) — khẳng định trung thực multicast là kênh đánh thức phụ trợ |

---

## Phần 5 — Checklist đối chiếu nhanh & Xử lý sự cố thường gặp

### 5.1. Checklist tự nghiệm thu 10 bước

- [ ] **Bước 1 — Khởi động & Kết nối (`IDLE / ONLINE`):** Web 3D hiện `PRIMARY | SQLite | WS | VI | EN | TRỰC TIẾP`, `⚡ ECO GPU`; `OperatorApp` hiện `TLS ONLINE · admin` và mở khóa Tab 3; `ClientApp` hiện `ONLINE` + `multicast 239.10.10.10:9998`; ESP32-S3 xanh `TRUC TUYEN`.
- [ ] **Bước 2 — `DEVICE_SOS`:** Gửi SOS từ `ClientApp` hoặc giữ nút SOS 3s trên ESP32-S3 → thẻ đỏ `SOS TỪ THIẾT BỊ 1` hiện trên 3D (`CẢNH BÁO HOẠT ĐỘNG 0`), Tab 2 `OperatorApp` tăng `(1)`.
- [ ] **Bước 3 — `WARNING`:** Phát `WARNING` Tầng 5 → 3D sáng vàng (`Cảnh báo: 4`), `ClientApp` thẻ vàng, ESP32-S3 dải vàng `CANH BAO` + LED vàng nháy chậm + còi 2 tiếng/8s.
- [ ] **Bước 4 — `EMERGENCY`:** Phát `EMERGENCY` Tầng 5 → 3D bật đỏ, `ClientApp` thẻ cam-đỏ `GAS_LEAK`, ESP32-S3 dải cam đỏ `KHAN CAP` + LED đỏ nháy `200 ms` + còi 3 tiếng/3s.
- [ ] **Bước 5 — `CRITICAL` (TRƯỚC `ACK_USER`):** Escalate 1 chạm từ SOS → popup đỏ `CRITICAL` bật trên `ClientApp`, Tầng 5 đỏ rực trên 3D, Roll-Call tách bạch `Máy đã nhận = 2` (cả ESP32-S3 lẫn Windows) ≠ `Người xác nhận = 0`.
- [ ] **Bước 6 — `ACK_USER` & Retry → `FAILED`:** Bấm `ACK_USER` → 3D cập nhật `ACK_USER 1/48`, `DEV-A-F05-B-01` biến mất khỏi bảng chưa ACK, 46 máy offline sau 4 lần gửi chuyển `FAILED`, ESP32-S3 đổi `DA XAC NHAN` và tắt hẳn còi.
- [ ] **Bước 7 — `UPDATE rev 2`:** Sửa hướng dẫn & bấm `Cập nhật (UPDATE)` → giữ nguyên UUID, tăng `rev 2` trên `ClientApp`, đặt lại `ACK_USER 0/48` trên 3D và Roll-Call.
- [ ] **Bước 8 — `ALL_CLEAR` (ADR-0002):** Bấm `Báo an toàn (ALL-CLEAR)` → hủy `CRITICAL` tombstone + phát tin xanh tự hết hạn 10 phút, popup xanh tái sử dụng mượt trên `ClientApp`, 3D & ESP32-S3 chuyển xanh an toàn.
- [ ] **Bước 9 — Quản trị, RBAC & Audit SHA-256:** Đăng ký thiết bị Argon2id (mật khẩu 1 lần), tìm kiếm tầng DB trong khung `<= 64 KiB`, Verify Audit xanh **`Chuỗi toàn vẹn`**, `floor7` phát tầng 5 bị `FORBIDDEN`.
- [ ] **Bước 10 — Active-Standby HA Failover (`kill -9`) & Chế độ mở rộng:** Standby chuyển `STANDBY (haEpoch=1)` → `PROMOTED (haEpoch=2)` (`6,51 s` / `7,25 s`), 3D nối `ws://192.168.1.7:9444`, `OperatorApp`/`ClientApp`/ESP32-S3 nối `192.168.1.7:9443`, giữ đủ `deliveries=49` & Audit `153/153 VALID`; 4 chế độ 3D (`CẮT BỎ`, `TÁCH TẦNG`, `BAN ĐÊM`, `VI ↔ EN`) và Tabs 2–6 hoạt động với `0` lỗi Three.js; dừng gọn bằng `Ctrl+C`.

### 5.2. Bảng xử lý sự cố thường gặp khi tự chạy lại

| Triệu chứng gặp phải | Nguyên nhân thường gặp | Cách xử lý nhanh |
|---|---|---|
| PowerShell báo `run.cmd : The term 'run.cmd' is not recognized` | Gõ trần `run.cmd` trong PowerShell thay vì `.\run.cmd` | Luôn thêm `.\` trước lệnh trên PowerShell: `.\run.cmd operator-ui auto`, `.\run.cmd client DEV-A-F05-B-01 auto` |
| `OperatorApp` / `ClientApp` không tìm thấy server khi dùng `auto` | Wi-Fi trường học hoặc hotspot bật *AP Isolation* chặn UDP broadcast `:9999`, hoặc Windows Firewall chặn `java.exe` | Cho phép `java.exe` trên Private network; truyền thẳng IP LAN của MacBook thay cho `auto` (ví dụ `.\run.cmd client DEV-A-F05-B-01 192.168.1.9`). Với ESP32-S3, đặt `AEGIS_FALLBACK_HOST` trong `secrets.h` |
| Lỗi `PKIX path building failed` hoặc `No subject alternative names matching IP` | Chưa chép `certs/aegis-truststore.p12` từ Máy 1 sang Máy 2, hoặc IP LAN đổi khác SAN lúc tạo cert | Tạo lại chứng chỉ kèm `--extra-san ip:<IP_MAC> --extra-san ip:<IP_WIN>` bằng `scripts/gen-server-cert.sh` rồi chép `certs/aegis-truststore.p12` sang Máy 2 |
| Roll-Call hiện `46 FAILED` hoặc `47 FAILED` thay vì `2/2` sạch đẹp | Đang dùng CSDL mặc định 480 thiết bị (các máy tầng 5 còn lại không bật) | Bình thường khi muốn demo cơ chế Retry `3s/6s/12s → FAILED`. Nếu muốn bảng Roll-Call gọn `2/2` (`0 FAILED`) khi bảo vệ, chạy `./run demo reset DEV-A-F05-A-02 DEV-A-F05-B-01 && ./run` |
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
