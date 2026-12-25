# Bằng chứng thử nghiệm phần cứng thật Tier-2 — ESP32-S3 Zone Beacon & Active-Standby HA Failover

- **Ngày thử:** 2026-12-25 (`05:51Z`–`05:58Z` UTC / `12:51`–`12:58` ICT).
- **Nhánh / Commit:** `feat/tier2-hybrid-10` @ `945e52b`.
- **Phần cứng thật:** ESP32-S3-N16R8 (`ESP32-S3 (QFN56) rev v0.2`, 240 MHz, 16 MB Flash, 8 MB PSRAM, MAC `84:c7:bb:7b:9b:24`), cổng nối tiếp `/dev/cu.usbmodem5D330671011` (`115200` baud), mã thiết bị `DEV-A-F05-A-02` (Tầng 5, Zone `F05-A` *"Phòng Kỹ thuật & Hành lang A"*), IP Wi-Fi `192.168.1.16` (RSSI `-40` đến `-43 dBm`).
- **Máy chủ thử nghiệm:** MacBook LAN IP `192.168.1.9` (chứng chỉ SAN bao gồm cả Windows PC LAN IP `192.168.1.7`), `aegis-server` chạy trực tiếp trên SQLite WAL tạm trong `/tmp/hw-t2-*` (đã dọn sạch sau khi hoàn tất).
- **Firmware build & nạp thật:** `firmware/zone-beacon` (RAM `17.9%` / `58,572 B`, Flash `20.7%` / `1,358,883 B`, nạp `esptool v5.4.0` thành công trong `38.74 s`, xác minh SHA-256). Neo tin cậy TLS duy nhất là **Internal Root CA** (`certs/aegis-ca.crt`, `AEGIS_SERVER_CERT_NAME="AEGIS-BLD-A"`), không có bất kỳ bí mật nào trong tệp header hay báo cáo này (`WIFI_PASS`, `AEGIS_DEVICE_SECRET`, `secrets.h` không bao giờ bị đọc/in; SSID Wi-Fi được ẩn thành `<REDACTED_SSID>`).
- **Mục tiêu:** Đóng toàn bộ các hạng mục Tier-1 chưa thử trong [2026-12-22-zone-beacon.md](file:///Users/twot/Documents/CODE/aegis-ebs/docs/evidence/hardware/2026-12-22-zone-beacon.md) (`EMERGENCY`, `Auto-Expiry`, `H10` mất điện/reset cứng LittleFS) và kiểm chứng trực tiếp **Tier-2 Internal Root CA + Discovery→TLS Nonce Echo + Active-Standby HA `kill -9` Failover** trên phần cứng ESP32-S3 thật. Mọi cảnh báo đều mang cờ `simulation: true`.

---

## 1. Khởi tạo Internal Root CA (PKI 2 tầng) & Nạp Firmware

### 1.1 Chứng chỉ đã tạo và kiểm chứng (`scripts/gen-server-cert.sh`)

```bash
scripts/gen-server-cert.sh certs aegis-demo --force --extra-san ip:192.168.1.9 --extra-san ip:192.168.1.7
scripts/gen-server-cert.sh certs aegis-demo --node standby --force --extra-san ip:192.168.1.9 --extra-san ip:192.168.1.7
scripts/gen-server-cert.sh certs aegis-demo --client-cert dev01 --force
```

| Tệp | Subject / CN | Issuer | SAN / Ràng buộc | Xác minh `openssl verify` |
|---|---|---|---|---|
| `certs/aegis-ca.crt` | `CN=AEGIS-EBS Internal Root CA` | Tự ký (`CA:TRUE`, `keyCertSign, cRLSign`) | Hiệu lực `2026-12-25` → `2031-12-24` (1825 ngày), SHA-256 `98:F7:7F:E8:...:5C:9D:84` | Root anchor |
| `certs/aegis-server.p12` | `CN=AEGIS-BLD-A` | Internal Root CA | `DNS:AEGIS-BLD-A, DNS:localhost, IP:127.0.0.1, IP:192.168.1.9, IP:192.168.1.7`; `EKU=serverAuth,clientAuth`; `CA:FALSE` | `OK` |
| `certs/aegis-standby.p12` | `CN=AEGIS-BLD-A` | Internal Root CA | `DNS:AEGIS-BLD-A, DNS:localhost, IP:127.0.0.1, DNS:aegis-standby, IP:192.168.1.9, IP:192.168.1.7`; `EKU=serverAuth,clientAuth`; `CA:FALSE` | `OK` |
| `certs/client-dev01.p12` | `CN=dev01` (`OU=AEGIS-EBS-Client`) | Internal Root CA | `EKU=clientAuth`; `CA:FALSE` | `OK` |
| `certs/aegis-truststore.p12` | `alias aegis-ca` (`trustedCertEntry`) | Internal Root CA | Tin cậy cả Primary, Standby và client cert mTLS | `keytool -list` OK |

### 1.2 Xuất Root CA sang firmware & nạp ESP32-S3

- Chạy `cd firmware/zone-beacon && python3 tools/gen_server_cert_h.py ../../certs/aegis-ca.crt`: sinh `include/server_cert.h` với `#define AEGIS_SERVER_CERT_NAME "AEGIS-BLD-A"` và PEM của `certs/aegis-ca.crt` (không chứa khóa riêng).
- Chạy `pio run -t upload --upload-port /dev/cu.usbmodem5D330671011`: biên dịch + nạp 3 phân vùng (`bootloader.bin`, `partitions.bin`, `firmware.bin` `1,379,136 B`) trong `38.74 s`, xác minh hash đạt, `Hard resetting via RTS pin...`.

---

## 2. Bài thử A — Internal CA Boot/Trust, `EMERGENCY`, `Auto-Expiry`, và `H10` (LittleFS Durability)

Primary chạy độc lập tại `192.168.1.9` (`--db /tmp/hw-t2-a.db --ha-role primary --ha-port 9448 --advertise-host 192.168.1.9 --lan-status --tls-port 9443 --ws-port 9444 --bridge-port 9445 --rmi-port 9446 --http-port 9447 --archive-port 9449 --discovery-port 9999`), `/healthz` trả `{"status":"UP","role":"PRIMARY","db":true}`.

### 2.1 Khởi động, Discovery→TLS Nonce Echo & Xác thực Internal Root CA (`05:54:32Z`–`05:54:42Z`)

- **Thời gian khởi động lạnh tới `ONLINE`:** `9.54 s` (`05:54:32.385Z` RTS reset → `05:54:41.923Z` `ONLINE`).
- **Wi-Fi:** `192.168.1.16`, RSSI **`-41 dBm`**; tham gia nhóm multicast `239.10.10.10:9998`.
- **UDP Discovery:** gửi `DISCOVER_EBS` với `nonce="f6f0b7e00d3dbd81"` trên `:9999` → phát hiện `AEGIS-BLD-A` tại `192.168.1.9:9443` sau `~205 ms`.
- **Đồng hồ offline & TLS Internal Root CA:** rơi về build-time UTC fallback (`2026-12-24T20:22:07.000Z`) sau cửa sổ chờ NTP → bắt tay TLS xác minh `expect cert 'AEGIS-BLD-A'` bằng Internal Root CA trong **`319 ms`** → gửi `HELLO` mang nonce discovery → `SERVER_HELLO` phản hồi nonce/`serverId` hợp lệ và đồng bộ đồng hồ chính xác tới mili-giây (`2026-12-25T05:54:41.844Z`) → `AUTH_DEVICE` thành công → `ONLINE as DEV-A-F05-A-02` (`uuid a06b0014-d282-47bc-bc01-7d55de397e1d`, floor 5, zone `F05-A`) → `SYNC_REQUEST (699 B)` / `SYNC_RESULT: 0 active alert(s)`.
- **Prometheus `/metrics`:** `aegis_devices_online 1`, `aegis_sessions_open 1`.

### 2.2 Cảnh báo mức `EMERGENCY` qua Operator Bearer Token (`05:54:43Z`–`05:54:45Z`)

- Đăng nhập `POST http://127.0.0.1:9445/api/operator/login` (`admin`, vai trò `SYSTEM_ADMIN`) nhận Bearer token.
- Phát `POST /api/publish` (`priority="EMERGENCY"`, `category="GAS_LEAK"`, floor `5`, zone `F05-A`) → `alertId = c7fcf401-6955-4cda-9af3-1834f5ac08d7`, `deliveryCount = 12`.
- **Độ trễ đầu-cuối (DB `created_at` → DB `device_acks.acked_at`):** **`232.4 ms`** (`05:54:43.279077Z` → `05:54:43.511494Z`), đã bao gồm TLS đẩy xuống ESP32, ghi nguyên tử LittleFS (`TMP` → `rename`) và gửi ngược `ACK_RECEIVED (392 B)`.
- `POST /api/alert-status` xác nhận `received: 1/12` với `DEV-A-F05-A-02` ở trạng thái `RECEIVED` (`attempts: 1`), 11 thiết bị mô phỏng còn lại không chạy ở trạng thái `RETRY_SCHEDULED`.
- Hủy gọn bằng `POST /api/cancel` trước khi thử `Auto-Expiry`: ESP32 ghi `[alert] CANCELLED c7fcf401-...` và gửi `ACK_CANCEL (443 B)` (`acked_at = 05:54:44.861105Z`).

### 2.3 Hết hạn tự động `Auto-Expiry` (`expiresAt` TTL 15 giây, `05:54:45Z`–`05:55:01Z`)

- Phát trực tiếp qua `scripts/ebsp.py` (`Operator` qua TLS `:9443`) cảnh báo `WARNING/SYSTEM_TEST`:
  - `alertId = 1d02bc7a-de15-4e16-ba2c-4985b81ce083`
  - `created_at = 2026-12-25T05:54:45.635939Z`
  - `expiresAt = 2026-12-25T05:55:00.000000000Z` (~14.4 s)
- ESP32 nhận và `ACK_RECEIVED` sau **`339.8 ms`** (`acked_at = 05:54:45.975772Z`).
- Đúng mốc `05:55:00.000Z`, đồng hồ UTC đã đồng bộ từ `SERVER_HELLO` trên ESP32 tự đánh dấu `Inbox::isActive() == false` (tắt hiển thị/báo động tức thì); `867.8 ms` sau đó (`05:55:00.867793Z`), bộ quét hết hạn chu kỳ 1 s trên server chuyển DB `alerts.state = 'EXPIRED'`, ghi audit `seq_no=11 ALERT_EXPIRED (EXPIRED)`, và đẩy `CANCEL_PUSH (reason="expired")`.
- ESP32 nhận `CANCEL_PUSH`, ghi `cancelled=true` vào LittleFS và trả `[ebsp] -> ACK_CANCEL (390 B)` tại `05:55:01.069Z` — server ghi nhận `seq_no=12 ACK_CANCEL OK` lúc `05:55:01.068322Z` (**`200.5 ms`** kể từ `ALERT_EXPIRED`).
- `POST /api/alert-status` xác nhận `state: "EXPIRED"`, `DEV-A-F05-A-02` ở trạng thái `CANCELLED` (`received: true`), 11 thiết bị offline chuyển `EXPIRED`.

### 2.4 `H10` — Độ bền LittleFS khi mất điện / Hard-Reset hoàn toàn offline (`05:55:04Z`–`05:55:20Z`)

1. Phát `CRITICAL/FIRE_DRILL` (`alertId = a1db6d73-f56f-4cdd-9ba9-4a4e385f1fa2`, `created_at = 05:55:04.714886Z`) → ESP32 ghi LittleFS và gửi `ACK_RECEIVED` (`acked_at = 05:55:04.951835Z`, **`236.9 ms`**).
2. **Tắt hoàn toàn Primary server** tại `05:55:06.268Z` (xác minh TCP `:9443` đã đóng; ESP32 ghi `[ebsp] server closed the connection` và `handshake failed (-1)`).
3. Kích **hard chip reset qua chân RTS** tại `05:55:07.591Z` (`rst:0x1 (POWERON),boot:0x8 (SPI_FAST_FLASH_BOOT)` lúc `05:55:07.784Z`).
4. Lúc **`05:55:08.997Z`** — **trước khi kết nối Wi-Fi `3.26 s`** và trong lúc **không có bất kỳ server nào đang chạy** (chứng minh bởi `[disc] retry in 820 ms` / `1642 ms`) — firmware in **`[inbox] loaded 15 alert(s) from flash`** (tăng đúng +3 bản ghi từ 12 lên 15 so với lúc khởi động đầu Bài thử A: `EMERGENCY` + `Auto-Expiry` + `H10 CRITICAL`).
5. **Kiểm chứng kép sau khi bật lại Primary (cùng `/tmp/hw-t2-a.db`):** ESP32 tự phát hiện lại server, bắt tay TLS trong **`406 ms`**, gửi `SYNC_REQUEST (822 B)` (tăng từ `699 B` do mang thêm `knownRevisions` đọc từ LittleFS sau hard reset) → server trả `SYNC_RESULT: 0 active alert(s), 2 tombstone(s)` (xác nhận `a1db6d73-... rev 1` đã có sẵn trên board nên server không phải gửi lại) → gọi `POST /api/cancel` cho `a1db6d73-...` thì ESP32 in **`[alert] CANCELLED a1db6d73-f56f-4cdd-9ba9-4a4e385f1fa2`** (dòng log chỉ xuất hiện khi `inbox.applyCancel()` tìm thấy cảnh báo **vẫn đang ACTIVE** trong flash) và tắt còi gọn gàng.
6. Kiểm tra chuỗi băm audit Test A: `./run verify-audit --db /tmp/hw-t2-a.db` → `VALID (intact)`, `20/20` dòng (`head hash: 523f3ed22e7b66994e19180c363fd60db17218a6523b05be1caee466f2059afc`).

### 2.5 Trích đoạn Serial log Bài thử A (đã ẩn SSID)

```text
2026-12-25T05:54:33.719Z [inbox] loaded 12 alert(s) from flash
2026-12-25T05:54:33.719Z === AEGIS Zone Beacon - stage 3 (alerts + two-tier ACK) ===
2026-12-25T05:54:33.719Z device DEV-A-F05-A-02
2026-12-25T05:54:33.719Z [wifi] connecting to "<REDACTED_SSID>"...
2026-12-25T05:54:37.191Z [wifi] connected: ip 192.168.1.16, rssi -41 dBm
2026-12-25T05:54:37.192Z [mcast] joined 239.10.10.10:9998
2026-12-25T05:54:37.192Z [disc] -> {"type":"DISCOVER_EBS","version":2,"nonce":"f6f0b7e00d3dbd81"} (broadcast :9999)
2026-12-25T05:54:37.397Z [disc] server AEGIS-BLD-A at 192.168.1.9:9443
2026-12-25T05:54:41.661Z [clock] NTP timeout -> build-time UTC fallback 2026-12-24T20:22:07.000Z (cert window only, awaiting SERVER_HELLO)
2026-12-25T05:54:41.662Z [tls] connecting 192.168.1.9:9443 (expect cert 'AEGIS-BLD-A') ...
2026-12-25T05:54:41.867Z [tls] handshake ok in 319 ms, server cert verified
2026-12-25T05:54:41.867Z [ebsp] -> HELLO (232 B)
2026-12-25T05:54:41.923Z [clock] synced UTC from SERVER_HELLO: 2026-12-25T05:54:41.844Z
2026-12-25T05:54:41.923Z [ebsp] -> AUTH_DEVICE (201 B)
2026-12-25T05:54:41.923Z [ebsp] ONLINE as DEV-A-F05-A-02 (uuid a06b0014-d282-47bc-bc01-7d55de397e1d, floor 5, zone F05-A "Phòng Kỹ thuật & Hành lang A"), heartbeat 10000 ms
2026-12-25T05:54:42.123Z [ebsp] -> SYNC_REQUEST (699 B)
2026-12-25T05:54:42.124Z [ebsp] <- SYNC_RESULT: 0 active alert(s), 0 tombstone(s)
--- EMERGENCY ---
2026-12-25T05:54:43.554Z [alert] NEW c7fcf401-6955-4cda-9af3-1834f5ac08d7 rev 1 [EMERGENCY/GAS_LEAK] "SIMULATION GAS LEAK F05-A" - Tier-2 live hardware test EMERGENCY alert (SIMULATION).
2026-12-25T05:54:43.554Z [ebsp] -> ACK_RECEIVED (392 B)
2026-12-25T05:54:44.978Z [alert] CANCELLED c7fcf401-6955-4cda-9af3-1834f5ac08d7 (Test A EMERGENCY verified - clearing before expiry test)
2026-12-25T05:54:44.978Z [ebsp] -> ACK_CANCEL (443 B)
--- Auto-Expiry (expiresAt=05:55:00.000Z) ---
2026-12-25T05:54:46.000Z [alert] NEW 1d02bc7a-de15-4e16-ba2c-4985b81ce083 rev 1 [WARNING/SYSTEM_TEST] "SIMULATION AUTO-EXPIRY 15S" - Auto-expiry hardware test (15s TTL, SIMULATION).
2026-12-25T05:54:46.000Z [ebsp] -> ACK_RECEIVED (392 B)
2026-12-25T05:55:01.069Z [ebsp] -> ACK_CANCEL (390 B)
--- H10 Hard-Reset LittleFS Durability (Primary STOPPED at 05:55:06.268Z) ---
2026-12-25T05:55:05.140Z [alert] NEW a1db6d73-f56f-4cdd-9ba9-4a4e385f1fa2 rev 1 [CRITICAL/FIRE_DRILL] "SIMULATION H10 LITTLEFS DURABILITY" - Persist to LittleFS then hard-reset offline (SIMULATION).
2026-12-25T05:55:05.140Z [ebsp] -> ACK_RECEIVED (392 B)
2026-12-25T05:55:06.361Z [ebsp] server closed the connection
2026-12-25T05:55:07.784Z rst:0x1 (POWERON),boot:0x8 (SPI_FAST_FLASH_BOOT)
2026-12-25T05:55:08.997Z [inbox] loaded 15 alert(s) from flash
2026-12-25T05:55:12.253Z [wifi] connected: ip 192.168.1.16, rssi -40 dBm
2026-12-25T05:55:13.889Z [disc] retry in 820 ms
2026-12-25T05:55:17.962Z [disc] server AEGIS-BLD-A at 192.168.1.9:9443
2026-12-25T05:55:18.577Z [tls] handshake ok in 406 ms, server cert verified
2026-12-25T05:55:18.778Z [ebsp] -> SYNC_REQUEST (822 B)
2026-12-25T05:55:19.183Z [ebsp] <- SYNC_RESULT: 0 active alert(s), 2 tombstone(s)
2026-12-25T05:55:20.600Z [alert] CANCELLED a1db6d73-f56f-4cdd-9ba9-4a4e385f1fa2 (H10 verified - clearing buzzer)
2026-12-25T05:55:20.600Z [ebsp] -> ACK_CANCEL (443 B)
```

---

## 3. Bài thử B — Chuyển đổi dự phòng Active-Standby HA (`kill -9`) trên ESP32-S3 thật

### 3.1 Cấu hình 2 nút HA

- **Primary:** `--db /tmp/hw-t2-ha-primary.db`, `--keystore certs/aegis-server.p12`, `--truststore certs/aegis-truststore.p12`, `--ha-role primary --ha-port 9448 --ha-secret live-hw-ha --advertise-host 192.168.1.9 --lan-status`, các cổng `9443`–`9449`, UDP discovery `9999`.
- **Standby:** `--db /tmp/hw-t2-ha-standby.db`, `--keystore certs/aegis-standby.p12`, `--truststore certs/aegis-truststore.p12`, `--ha-role standby --ha-primary 127.0.0.1:9448 --ha-secret live-hw-ha --ha-failover-ms 2500 --advertise-host 192.168.1.9 --lan-status`, các cổng `19443`–`19449`, UDP discovery `9999`, `--no-multicast`.

### 3.2 Dòng thời gian đo thực tế (`kill -9` → Standby Promoted → ESP32-S3 Reconnected & `ALL_CLEAR`)

| Mốc thời gian (UTC) | Δ từ `kill -9` | Sự kiện đo được |
|---|---:|---|
| `05:57:06.417Z` | — | Standby đồng bộ snapshot #1 (`610,304 B`, SHA-256 `008376f011a4...`), `:19447/healthz` = `STANDBY` |
| `05:57:16.612Z` | — | ESP32-S3 (`192.168.1.16`, RSSI `-43 dBm`) xác minh leaf cert Primary trong **`294 ms`** → `ONLINE` tại `192.168.1.9:9443` |
| `05:57:17.410Z` | — | Phát **Alert #1** (`892d9013-8c13-4b60-9733-d709599babc6`, `CRITICAL/FIRE_DRILL`) trên Primary `:9445` |
| `05:57:17.777Z` | — | ESP32-S3 nhận & ghi LittleFS & trả `ACK_RECEIVED` (**`357.8 ms`** DB latency); Standby đồng bộ snapshot #2 & #3 (`05:57:18.118Z`, `sha256=cf6dc3a2c301...`, `head=ed45e7d39e30...`) |
| **`05:57:19.878Z`** | **`0.0 ms`** | **`kill -9` Primary PID (`55162`)** |
| `05:57:19.888Z` | `+10 ms` | Standby phát hiện `EOFException` trên kênh nhân bản TLS `:9448` |
| `05:57:20.082Z` | `+204 ms` | ESP32-S3 phát hiện `[ebsp] server closed the connection` → bắt đầu 2 lần thử lại TLS trên `:9443` (`TLS_FAILS_BEFORE_REDISCOVER = 2`) |
| `05:57:22.317Z` | `+2,439 ms` | Standby vượt ngưỡng `2505 ms >= 2500 ms` → kích `STANDBY -> PROMOTED`, phục hồi `11` delivery còn lại (`seq=6 RECOVERY`, `seq=7 HA_PROMOTED`) |
| **`05:57:22.788Z`** | **`+2,910.4 ms`** | **Standby lên `UP/PROMOTED` hoàn tất** (`:19447/healthz`, TLS `:19443`, Bridge `:19445`, UDP `:9999` quảng bá `192.168.1.9:19443`; log server chốt lúc `05:57:22.776Z` = `2,898 ms`) |
| **`05:57:22.930Z`** | **`+3,052.4 ms`** | **ESP32-S3 phát broadcast UDP `:9999` (`nonce="132154d3086a7014"`) và phát hiện ngay Standby tại `192.168.1.9:19443`** (`+142 ms` sau khi Standby lên) |
| `05:57:23.340Z` | `+3,462 ms` | **ESP32-S3 xác minh chứng chỉ riêng của Standby (`aegis-standby.p12`, CN=`AEGIS-BLD-A`) qua cùng Internal Root CA trong `282 ms`**, xác thực nonce `SERVER_HELLO` & đồng bộ UTC (`05:57:23.171Z`) |
| **`05:57:23.509Z`** | **`+3,630.7 ms`** | **ESP32-S3 trở lại `ONLINE as DEV-A-F05-A-02` trên Promoted Standby (`192.168.1.9:19443`)** |
| **`05:57:23.712Z`** | **`+3,834.2 ms`** | Hoàn tất `SYNC_REQUEST (863 B)` → `SYNC_RESULT: 0 active alert(s), 0 tombstone(s)` (không báo động lặp) |
| `05:57:23.839Z` | `+3,961 ms` | Kiểm tra `/api/alert-status` trên Standby `:19445`: Alert #1 vẫn còn nguyên (`state="ACTIVE"`, `DEV-A-F05-A-02 = RECEIVED`, 0 cảnh báo bị mất); phát `POST /api/all-clear` (`allClearAlertId = b8b43465-8d61-4910-96d2-f843b5ef5e7f`) |
| `05:57:24.121Z`–`24.453Z` | `+4,243–4,575 ms` | ESP32-S3 hủy Alert #1 (`ACK_CANCEL`), nhận `INFO/ALL_CLEAR` (`ACK_RECEIVED`, **`419.8 ms`** DB latency), kêu 2 tiếng bíp báo bình an và **im còi hoàn toàn** |

### 3.3 Trích đoạn Serial log chuyển đổi HA trên ESP32-S3

```text
2026-12-25T05:57:20.082Z [ebsp] server closed the connection
2026-12-25T05:57:20.082Z [tls] retry in 1185 ms
2026-12-25T05:57:20.082Z [net] ONLINE -> TLS_CONNECTING
2026-12-25T05:57:21.094Z [tls] connecting 192.168.1.9:9443 (expect cert 'AEGIS-BLD-A') ...
2026-12-25T05:57:21.299Z [tls] handshake failed (-1): UNKNOWN ERROR CODE (0001)
2026-12-25T05:57:21.299Z [tls] retry in 1562 ms
2026-12-25T05:57:22.725Z [tls] connecting 192.168.1.9:9443 (expect cert 'AEGIS-BLD-A') ...
2026-12-25T05:57:22.725Z [tls] handshake failed (-1): UNKNOWN ERROR CODE (0001)
2026-12-25T05:57:22.725Z [net] TLS_CONNECTING -> DISCOVERING
2026-12-25T05:57:22.930Z [disc] -> {"type":"DISCOVER_EBS","version":2,"nonce":"132154d3086a7014"} (broadcast :9999)
2026-12-25T05:57:22.930Z [disc] server AEGIS-BLD-A at 192.168.1.9:19443
2026-12-25T05:57:22.930Z [net] DISCOVERING -> TLS_CONNECTING
2026-12-25T05:57:22.930Z [tls] connecting 192.168.1.9:19443 (expect cert 'AEGIS-BLD-A') ...
2026-12-25T05:57:23.340Z [tls] handshake ok in 282 ms, server cert verified
2026-12-25T05:57:23.341Z [ebsp] -> HELLO (232 B)
2026-12-25T05:57:23.341Z [clock] synced UTC from SERVER_HELLO: 2026-12-25T05:57:23.171Z
2026-12-25T05:57:23.341Z [ebsp] -> AUTH_DEVICE (201 B)
2026-12-25T05:57:23.509Z [ebsp] ONLINE as DEV-A-F05-A-02 (uuid 1ba53bd1-be17-4973-b2a6-f292de2fcc66, floor 5, zone F05-A "Phòng Kỹ thuật & Hành lang A"), heartbeat 10000 ms
2026-12-25T05:57:23.509Z [ebsp] -> SYNC_REQUEST (863 B)
2026-12-25T05:57:23.509Z [net] TLS_CONNECTING -> ONLINE
2026-12-25T05:57:23.712Z [ebsp] <- SYNC_RESULT: 0 active alert(s), 0 tombstone(s)
2026-12-25T05:57:24.121Z [alert] CANCELLED 892d9013-8c13-4b60-9733-d709599babc6 (ALL-CLEAR published on Promoted Standby after HA failover)
2026-12-25T05:57:24.121Z [ebsp] -> ACK_CANCEL (443 B)
2026-12-25T05:57:24.453Z [alert] NEW b8b43465-8d61-4910-96d2-f843b5ef5e7f rev 1 [INFO/ALL_CLEAR] "ĐÃ AN TOÀN — Hủy cảnh báo" - Tình huống khẩn cấp trước đó đã được xử lý an toàn. Nhân viên có thể quay trở lại làm việc bình thường. (MÔ PHỎNG)
2026-12-25T05:57:24.453Z [ebsp] -> ACK_RECEIVED (392 B)
```

### 3.4 Kiểm chứng CLI trên Promoted Standby (Audit Hash-Chain, TLS AlertArchive, TLS RMI)

| Lệnh chạy thật | Mã thoát | Kết quả xác minh |
|---|---:|---|
| `./run verify-audit --db /tmp/hw-t2-ha-standby.db` | `0` | `status: VALID (intact)`, `total rows: 14 (chained=14, legacy=0)` — nối liền mạch từ `seq 1..5` (Primary) → `seq 6 RECOVERY` → `seq 7 HA_PROMOTED` → `seq 8..14` (Promoted Standby), `head hash: cac9c4c30ac11f72f38d024051410a52239c0f98305a8bc3cfbce8a49320140a` |
| `./run archive --port 19449` | `0` | `TLS AlertArchive (tls://127.0.0.1:19449) · 2 alert(s)`: trả về đủ cả `892d9013-...` (`CRITICAL`, phát trên Primary trước `kill -9`) và `b8b43465-...` (`INFO/ALL_CLEAR`, phát trên Standby sau failover) qua JEP 290 TLS serialization |
| `./run rmi --port 19446` | `0` | `rmi+tls://127.0.0.1:19446/EbsStats`: `building AEGIS-BLD-A \| devices online 1 \| sessions 2 \| active alerts 1 \| multicast hints 0`, liệt kê đầy đủ `b8b43465-... {RECEIVED=1, RETRY_SCHEDULED=11}` và 10 dòng audit gần nhất bao gồm `HA_PROMOTED` & `RECOVERY` |

---

## 4. Ma trận tổng hợp H01–H12 & Tier-2 HA Failover

| Mã | Hạng mục kiểm thử | Trạng thái | Phiên kiểm chứng | Bằng chứng ngắn gọn |
|---|---|---|---|---|
| **H01** | UDP Discovery + Internal Root CA TLS + Nonce Echo + Auth + Heartbeat | **PASS** | **2026-12-25 (Tier-2)** | TLS verified `AEGIS-BLD-A` trong `319 ms` (Test A), `294 ms` (Primary), `282 ms` (Standby); `SERVER_HELLO` sync UTC + `HEARTBEAT_ACK` |
| **H02** | `CRITICAL`: nhận đẩy, lưu LittleFS, gửi `ACK_RECEIVED` | **PASS** | **2026-12-25 (Tier-2)** (+ trực quan 2026-12-22) | `a1db6d73-...` (`236.9 ms`), `892d9013-...` (`357.8 ms`); LED đỏ/còi 5 nhịp kiểm chứng trực quan ở phiên 2026-12-22 |
| **H03** | Xác nhận `ACK_USER` bằng nút cứng (`GPIO 7`) | **PASS** | 2026-12-22 (Tier-1) | Nhấn nút tay: tắt còi, ghi `ACK_USER` trong `device_acks` *(không bấm tay trong phiên tự động 2026-12-25)* |
| **H04** | Xác nhận `ACK_USER` bằng chạm màn hình TFT | **PASS** | 2026-12-22 (Tier-1) | Chạm màn hình trên `WARNING`, ghi `ACK_USER` *(không chạm tay trong phiên tự động 2026-12-25)* |
| **H05** | Gửi `DEVICE_SOS` bằng giữ nút SOS 3 giây (`GPIO 18`) | **PASS** | 2026-12-22 (Tier-1) | Log server `SOS from device ... floor 5 zone F05-A` *(không giữ nút tay trong phiên tự động 2026-12-25)* |
| **H06** | Cảnh báo mức `WARNING` | **PASS** | **2026-12-25 (Tier-2)** (+ trực quan 2026-12-22) | `1d02bc7a-...` (`WARNING/SYSTEM_TEST`), `ACK_RECEIVED` trong `339.8 ms` |
| **H07** | Cảnh báo mức `INFO` / `ALL_CLEAR` | **PASS** | **2026-12-25 (Tier-2)** (+ trực quan 2026-12-22) | `b8b43465-...` (`INFO/ALL_CLEAR`) từ Promoted Standby, `ACK_RECEIVED` `419.8 ms`, còi im hoàn toàn |
| **H08** | Hủy cảnh báo (`POST /api/cancel` → `CANCEL_PUSH` → `ACK_CANCEL`) | **PASS** | **2026-12-25 (Tier-2)** | Xác minh 3 lần (`c7fcf401-...`, `a1db6d73-...`, `892d9013-...`), đều nhận `[alert] CANCELLED` + `ACK_CANCEL` |
| **H09** | Mất kết nối: dừng/khởi động lại server, tự nối lại & `SYNC` | **PASS** | **2026-12-25 (Tier-2)** + 2026-12-22 | Tự reconnect TLS (`406 ms`) + `SYNC_REQUEST`/`SYNC_RESULT` trong Test A; hàng đợi `ACK_USER` offline kiểm chứng 2026-12-22 |
| **H10** | Mất điện / Hard-Reset: độ bền LittleFS khi server tắt hoàn toàn | **PASS** | **2026-12-25 (Tier-2, mới)** | Server tắt → RTS reset (`rst:0x1 POWERON`) → `[inbox] loaded 15 alert(s) from flash` trước Wi-Fi `3.26 s` → sau nối lại `SYNC_RESULT: 0 active` & `CANCEL` xác nhận `a1db6d73-...` vẫn ACTIVE trong flash |
| **H11** | `ALERT_HINT` ký Ed25519 (từ chối giả mạo / phát lại / sai chữ ký / quá hạn) | **PASS** | 2026-12-22 (Tier-1) | 6/6 dạng gói độc hại bị từ chối trong phiên 2026-12-22 *(chưa tiêm gói giả lại trong phiên 2026-12-25)* |
| **H12** | Multicast `239.10.10.10:9998` trên mạng Wi-Fi thật | **PASS** | 2026-12-22 (Tier-1) | `[mcast] joined 239.10.10.10:9998` thành công mọi lần boot 2026-12-25; 50/50 gói multicast kiểm chứng 2026-12-22 |
| **T2-EMERG** | Mức ưu tiên `EMERGENCY` (`GAS_LEAK`) qua Bearer login | **PASS** | **2026-12-25 (Tier-2, mới)** | `c7fcf401-...`, độ trễ DB `232.4 ms`, xác nhận qua `/api/alert-status` (`RECEIVED`) + serial + hủy gọn |
| **T2-EXPIRY** | Hết hạn tự động `Auto-Expiry` (`expiresAt` TTL 15 s) | **PASS** | **2026-12-25 (Tier-2, mới)** | `1d02bc7a-...`, server quét `ALERT_EXPIRED` sau `+867.8 ms`, ESP32 gửi `ACK_CANCEL` sau `+200.5 ms`, DB `state=EXPIRED` |
| **T2-HA** | Active-Standby HA `kill -9` Failover trên ESP32-S3 thật | **PASS** | **2026-12-25 (Tier-2, mới)** | Standby promoted **`2,910.4 ms`**; ESP32 phát hiện `:19443` **`3,052.4 ms`**; TLS Internal CA `282 ms`; `ONLINE` **`3,630.7 ms`**; `SYNC` **`3,834.2 ms`**; 0 cảnh báo mất; `verify-audit` (`14/14 VALID`) + `archive` + `rmi` đều `rc=0` |

---

## 5. Dọn dẹp & Trạng thái hậu kiểm

- Cảnh báo cuối cùng gửi tới board là `ALL_CLEAR` (`b8b43465-...`), còi 2316 đã ngắt hoàn toàn.
- Toàn bộ tiến trình Java tạm đã dừng (`pgrep -fl "aegis\.server|ServerMain|SimulatorMain|postgres"` trống).
- Toàn bộ tệp tạm `/tmp/hw-t2-*` đã xóa sạch.
- Cổng USB `/dev/cu.usbmodem5D330671011` đã giải phóng (`lsof /dev/cu.usbmodem5D330671011` trống → **`USB_FREE`**), các cổng `9443`–`9449` và `19443`–`19449` đều trống (`PORTS_FREE`).
- Không có tệp mã nguồn Java/JS/C++ hay bí mật nào bị chỉnh sửa hoặc theo dõi trong git.
