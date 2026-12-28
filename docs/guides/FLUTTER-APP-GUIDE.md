# Hướng dẫn sử dụng Ứng dụng Desktop & Mobile Flutter (`aegis-app` / `AEGIS-EBS.app`)

Tài liệu hướng dẫn cài đặt, chạy nền, đổi IP máy chủ giữa các mạng (**Wi-Fi ở nhà ↔ Hotspot điện thoại lên trường**) và vận hành ứng dụng **AEGIS-EBS Flutter Native** (Desktop macOS/Windows + Mobile Android/iOS) kết nối trực tiếp tới `aegis-server` Java 24 (SQLite WAL) qua **EBSP/2.0 TLS `:9443` + UDP `:9999`/`:9998`**.

> Xem thêm các quyết định thiết kế tại [`ADR-0004`](../adr/0004-flutter-native-client-over-ebsp-tls.md), [`ADR-0005`](../adr/0005-facility-report-over-ebsp-and-audit-chain.md) và [`GLOSSARY.md`](../../GLOSSARY.md).

---

## 1. Kiến trúc & Vai trò các đầu cuối

| Đầu cuối | Công nghệ | Vai trò |
|---|---|---|
| **Server cục bộ trên Mac** | Java 24 (`aegis-server`) + SQLite WAL (26 bảng) | Trung tâm EBSP/2.0 TLS `:9443`, giữ nguyên **9/9 bài CMP180** (70% điểm nền tảng), điều khiển trực tiếp từ tab **Máy chủ Mac** trong `AEGIS-EBS.app` (không cần gõ `./run`) |
| **Desktop & Mobile App (`aegis-app/`)** | Flutter Native (`dart:io` TLS/UDP + SQLite cục bộ) | 1 ứng dụng duy nhất có 3 chế độ: **Máy trạm Nhân viên** (chạy nền ở khay hệ thống, 4 tầng hiển thị cảnh báo, gửi `SOS Report` & `Facility Report`), **Điều hành / Quản trị (`Command Console`)**, và **Máy chủ Mac** *(chỉ hiển thị trên macOS)* |
| **Web 3D Digital Twin (`aegis-dashboard/`)** | Vite + Three.js (`http://localhost:5173`) | Bản sao số 3D tòa nhà 40 phòng, hiển thị cả `SOS Reports` lẫn `Facility Reports` |
| **ESP32-S3 (`Zone Beacon`)** | C++ / PlatformIO (`firmware/zone-beacon`) | Đèn–còi gắn tường tại hành lang hoặc phòng cụ thể: hiển thị cảnh báo, LED, còi, nút ACK và nút SOS vật lý nhanh tại chỗ |

---

## 2. Chạy ứng dụng trên macOS (`AEGIS-EBS.app`)

Sau khi build phát hành (`cd aegis-app && LANG=en_US.UTF-8 flutter build macos --release`), tệp ứng dụng nằm tại:

```text
aegis-app/build/macos/Build/Products/Release/AEGIS-EBS.app
```

Bạn có thể kéo `AEGIS-EBS.app` vào `/Applications` hoặc mở trực tiếp bằng Finder (bấm đúp) hoặc:

```bash
open aegis-app/build/macos/Build/Products/Release/AEGIS-EBS.app
```

### Khởi động Server không cần gõ lệnh (trên máy Mac)
1. Mở `AEGIS-EBS.app` → chọn tab **Máy chủ Mac** trên thanh tiêu đề.
2. Kiểm tra khung trạng thái **IP LAN & chứng chỉ TLS SAN**:
   - Khi chuyển mạng (từ Wi-Fi nhà sang Hotspot điện thoại ở trường), bấm **Quét lại IP mạng** → nếu thấy cảnh báo màu vàng *"Phát hiện đổi mạng mới!"*, bấm **Cập nhật SAN cho IP mới** (hoặc chỉ cần bấm **Khởi động Server (SQLite WAL)**, app sẽ **tự động chạy `gen-server-cert.sh --reissue-server`**).
   - **Quan trọng:** Cơ chế `--reissue-server` **chỉ ký lại `aegis-server.p12`** với IP mới và **giữ nguyên Internal Root CA (`certs/aegis-ca.crt`)** nên mọi app Desktop/Mobile và ESP32-S3 đã cài trước đó **không cần cài lại chứng chỉ**!
3. Bấm **Hiện QR IP Server** để chiếu mã QR / chuỗi JSON cho máy Windows hoặc điện thoại kết nối nhanh, hoặc bấm **Mở Web 3D Digital Twin (:5173)**.

---

## 3. Đổi IP Server khi chuyển mạng (Nhà ↔ Hotspot lên trường) & Test kết nối 4 bước

Trên cả Desktop lẫn Mobile, bấm vào nút **IP Server** ở góc phải thanh tiêu đề (hoặc chọn **Đổi IP Server / Kiểm tra mạng...** ngay trong biểu tượng khay hệ thống / Menu Bar):

1. Chọn sẵn 1 trong các **Hồ sơ mạng** (`Tự tìm trên LAN`, `Localhost Mac`, `Mạng ở nhà (Wi-Fi)`, `Lên trường (Hotspot điện thoại)`) hoặc bấm **Thêm mạng mới** / **Quét tìm LAN ngay (UDP :9999)** / **Dán chuỗi QR**.
2. Bấm **Kiểm tra kết nối (4 bước)** để xác nhận chắc chắn đường truyền thông suốt trước khi lưu:
   - **Bước 1 — TCP (`host:9443`):** Kiểm tra thông mạng LAN & firewall.
   - **Bước 2 — TLS & Internal Root CA (`aegis-ca.crt` + SAN):** Xác minh chứng chỉ hợp lệ và IP hiện tại có nằm trong SAN của server không.
   - **Bước 3 — EBSP/2.0 `HELLO → SERVER_HELLO` (`nonce` + `serverId` + RTT ms):** Xác nhận đúng server `AEGIS-BLD-A` và đo độ trễ mili-giây.
   - **Bước 4 — Xác thực thiết bị (`AUTH_DEVICE`):** Xác nhận mã máy & trả về Tầng/Phòng thực tế.
3. Khi 4 bước xanh, bấm **Lưu & Kết nối Server này** — app tự ngắt kết nối cũ và nối sang IP mới ngay lập tức mà không cần nhập lại mật khẩu thiết bị.

---

## 4. Trải nghiệm Máy trạm Nhân viên (Desktop chạy nền & 4 tầng hiển thị)

- **Chạy nền thực thụ trên Desktop:** Khi bấm nút đóng cửa sổ (`X`), app **ẩn xuống Menu Bar / System Tray** (icon khiên đổi màu: xanh = trực tuyến, vàng = đang kết nối lại, đỏ = có cảnh báo khẩn cấp) và giữ kết nối TLS liên tục. Bật công tắc **Tự chạy khi mở máy** (`Launch at Login`) để tự khởi động & nối server mỗi khi bật máy.
- **4 mức hiển thị phù hợp mức độ sự cố:**
  - `INFO` / `ALL_CLEAR`: Thông báo nhỏ góc màn hình + thông báo OS (riêng `ALL_CLEAR` tự tắt còi, đóng khung đỏ và hiện banner xanh lá).
  - `WARNING` *(mất điện, rò nước, gián đoạn mạng)*: Thẻ nổi màu vàng góc dưới phải có nút **Đã đọc (`ACK_USER`)**, không che màn hình làm việc.
  - `EMERGENCY` *(rò khí, an ninh, y tế)*: Cửa sổ nổi giữa màn hình (`always-on-top`) + còi cảnh báo + nút `ACK_USER`.
  - `CRITICAL` *(cháy / khói sơ tán khẩn cấp)*: **Tự bật cửa sổ lên trước mọi ứng dụng**, chiếm toàn màn hình đỏ nhấp nháy + còi lặp liên tục + nút **Tắt tiếng còi tạm thời (30s)**, giữ khóa khung đỏ cho tới khi bấm **`ACK_USER`** hoặc trung tâm chỉ huy phát `ALL-CLEAR`.

---

## 5. Báo cáo 2 chiều từ Nhân viên (`SOS Report` vs `Facility Report`)

- **BÁO KHẨN SOS (`SOS Report`):** Dành cho sự cố sinh mạng (cháy, khí độc, an ninh, y tế), hiện nổi bật màu đỏ trên Command Console & Web 3D Twin để trực ban bấm **1 chạm Escalate** thành cảnh báo chính thức.
- **Báo sự cố vận hành (`Facility Report`):** Dành cho các sự cố hằng ngày (*Mất mạng LAN/Wi-Fi, Mất điện cục bộ, Cúp/Rò rỉ nước, Hỏng máy/Thiết bị, Điều hòa/Đèn*):
  - Vị trí máy gửi luôn lấy cứng từ phiên TLS (chống giả mạo); nhân viên chọn thêm **Tầng / Phòng bị ảnh hưởng** và **Tên máy / Thiết bị bị sự cố** (dùng khi báo hộ máy X đang mất mạng).
  - Nếu chính máy gửi đang ngoại tuyến, app **lưu bền vào hàng đợi SQLite cục bộ** và tự gửi ngay khi có LAN trở lại.
  - Khi Operator / Admin cập nhật trạng thái (`Đã tiếp nhận` → `Đang xử lý` → `Đã khắc phục`) kèm ghi chú, server đẩy khung **`REPORT_UPDATE`** trực tiếp về máy nhân viên theo thời gian thực.

---

## 6. Build cho Windows & Mobile (Android / iOS)

Mã nguồn trong `aegis-app/` đã cấu hình sẵn cho cả 4 nền tảng native (`macos`, `windows`, `android`, `ios`):

```bash
# Build Windows (.exe) trên máy Windows cài Flutter 3.24+ & Visual Studio C++:
cd aegis-app && flutter pub get && flutter build windows --release

# Build Android (.apk) khi máy có Android SDK / cmdline-tools:
cd aegis-app && flutter build apk --release

# Build iOS trên macOS khi đã cấu hình Apple Signing / iOS Simulator:
cd aegis-app && flutter build ios --release
```

> **Lưu ý mạng 100% LAN offline trên Mobile:** Android duy trì kết nối LAN nền bằng Foreground Service (`AndroidManifest.xml` đã khai báo đủ quyền `INTERNET`, `CHANGE_WIFI_MULTICAST_STATE`, `FOREGROUND_SERVICE_DATA_SYNC`, `POST_NOTIFICATIONS`, `showWhenLocked`). Trên iOS, hệ điều hành tạm treo socket nền sau ~30 giây khi không dùng Cloud Push — khi mở app lại, `WorkstationEngine` tự gọi `SYNC_REQUEST` để tải ngay toàn bộ cảnh báo chưa đọc.

---

## 7. Tự động cập nhật phiên bản mới (Hybrid Auto-Update: LAN Offline + GitHub Releases)

Ứng dụng `aegis-app` hỗ trợ **tự động kiểm tra, xác thực SHA-256 và cập nhật lên phiên bản mới** theo cơ chế **Hybrid 2 tầng**:

1. **Ưu tiên 1 — LAN Server nội bộ (`http://<Server-IP>:9447/updates/latest.json`):** Hoạt động **100% offline trên mạng LAN / Hotspot** (không cần Internet), phân phối trực tiếp từ `aegis-server` (`HttpApiServer` đọc-chỉ, khóa chống path-traversal, chỉ phục vụ tệp trong allowlist `.json/.zip/.apk/.dmg/.exe/.txt`).
2. **Dự phòng 2 — GitHub Releases (`twotnguyen/aegis-ebs/releases/latest`):** Khi máy chạy ngoài LAN hoặc LAN chưa có `updates/latest.json`, app tự động tra cứu bản phát hành mới nhất trên GitHub kèm tệp `checksums-sha256.txt`.
3. **An toàn tuyệt đối trong tình huống khẩn cấp:** App kiểm tra âm thầm sau khi khởi động và chỉ hiện banner nhỏ khi **không có cảnh báo `CRITICAL`/`EMERGENCY` đang chờ `ACK_USER`** (bấm biểu tượng tải cập nhật ở thanh tiêu đề hoặc chọn **Kiểm tra cập nhật ứng dụng...** trong Menu Bar / System Tray). Trước khi cài đặt, tệp tải về được **đối chiếu SHA-256 theo luồng** — nếu sai lệch 1 byte, app lập tức hủy và xóa tệp.

### Hành vi cập nhật theo từng hệ điều hành

| Hệ điều hành | Gói cập nhật | Cơ chế cài đặt |
|---|---|---|
| **macOS** | `AEGIS-EBS-macOS.zip` | Tải → kiểm SHA-256 → giải nén `ditto` → script tách tiến trình chờ app tắt, hoán đổi `AEGIS-EBS.app` (có bản sao lưu `.bak` an toàn) rồi tự mở lại bản mới |
| **Windows x64** | `AEGIS-EBS-Windows-x64.zip` | Tải → kiểm SHA-256 → giải nén PowerShell → ghi đè thư mục cài đặt (**tự giữ lại `aegis-ca.crt` tùy chỉnh** nếu có) → tự mở lại `aegis_app.exe` |
| **Android** | `AEGIS-EBS-Android.apk` | Tải → kiểm SHA-256 → gọi native `FileProvider` + `Intent.ACTION_VIEW` mở trực tiếp trình cài đặt gói của Android (`REQUEST_INSTALL_PACKAGES`, không cần Google Play) |
| **iOS** | Thông báo + liên kết | Báo có phiên bản mới và mở trang Release / TestFlight (do chính sách Apple không cho sideload `.ipa` trực tiếp) |

### Cách phát hành bản mới

- **Phát hành ngay trên LAN offline (từ máy Mac):**
  - **Bằng giao diện:** Mở `AEGIS-EBS.app` → tab **Máy chủ Mac** → bật tùy chọn **Mở HTTP LAN (`:9447 /updates`)** → bấm **Phát hành cập nhật LAN (`:9447`)**.
  - **Bằng lệnh:**
    ```bash
    ./run publish-update --version 2.2.0 --notes "Nâng cấp tính năng mới"
    ./run --lan-status   # Mở cổng :9447 trên LAN để Windows/Android tải cập nhật
    ```
  - *(Đặt sẵn `AEGIS-EBS-Windows-x64.zip` và/hoặc `AEGIS-EBS-Android.apk` vào thư mục `updates/` hoặc thư mục gốc trước khi chạy lệnh để gộp chung vào `updates/latest.json`.)*
- **Phát hành qua Internet (GitHub Releases):**
  1. Tăng phiên bản trong `aegis-app/pubspec.yaml` (`version: 2.2.0+2`) và `aegis-app/lib/core/services/app_update_service.dart` (`AppVersion.current` / `buildNumber`).
  2. Gắn thẻ và đẩy tag lên GitHub:
     ```bash
     git tag v2.2.0 && git push origin v2.2.0
     ```
  3. Workflow [`.github/workflows/release-apps.yml`](../../.github/workflows/release-apps.yml) sẽ tự build **macOS + Windows x64 + Android APK**, tính **`checksums-sha256.txt`** + **`latest.json`** và xuất bản **GitHub Release** hoàn chỉnh.
