# Zone Beacon: thiết bị cảnh báo phần cứng (ESP32-S3)

> **SIMULATION/TRAINING ONLY.** Đây là mô hình thử nghiệm trong lab, không phải thiết bị báo động khẩn cấp đạt chuẩn an toàn.

Zone Beacon là một thiết bị thật đặt trong zone của tòa nhà (mã demo `DEV-A-F05-A-02`, tầng 5 khu A). Nó là một client EBSP/2.0 chạy trên vi điều khiển ESP32-S3 (**RAM `17,9%` = `58.572 B` · Flash `20,7%` = `1.358.911 B`**), nói cùng giao thức với `aegis-client` (JavaFX): tự tìm server qua UDP `:9999`, bắt tay TLS ghim **Internal Root CA (`certs/aegis-ca.crt`, `CN=AEGIS-BLD-A`)**, bắt buộc xác minh **`SERVER_HELLO` `nonce`/`serverId`**, đồng bộ UTC trực tiếp từ `SERVER_HELLO.serverTime` (chạy **100% LAN offline** không cần Internet NTP), tự tái khám phá Standby HA sau 2 lỗi TLS (`TLS_FAILS_BEFORE_REDISCOVER = 2`), đăng nhập bằng `AUTH_DEVICE`, nhận `ALERT_PUSH`, lưu cảnh báo nguyên tử vào LittleFS trước rồi mới gửi `ACK_RECEIVED`, và gửi `ACK_USER` khi có người bấm nút. Đã kiểm chứng thực tế **12/12 bài thử phần cứng (`H01–H12`) + `3,63 s` Active-Standby HA failover PASS** ([`2026-12-25-tier2-zone-beacon.md`](../evidence/hardware/2026-12-25-tier2-zone-beacon.md)). Khác với client JavaFX, nó trình bày cảnh báo bằng đèn, còi và màn hình, và có nút SOS vật lý.

**Xem trước không cần board:** mở [`zone-beacon-simulator.html`](zone-beacon-simulator.html) bằng trình duyệt (hình minh họa, không phải ảnh thiết bị thật). Mô phỏng này dùng cùng logic hiển thị, đèn, nhịp còi với firmware; thử được các mức ưu tiên, xác nhận bằng nút hoặc chạm, giữ SOS 3 giây, mất mạng và gửi bù.

![Mô phỏng Zone Beacon](zone-beacon-simulator.png)

Mã nguồn: `firmware/zone-beacon/` (firmware chính), `firmware/hw-test/` (các bài thử lắp ráp từng bước).

## 1. Linh kiện

| Linh kiện | Số lượng | Vai trò |
|---|---|---|
| ESP32-S3 N16R8 (16 MB flash, 8 MB PSRAM octal) | 1 | Vi điều khiển, WiFi |
| Màn hình TFT 2.4" ILI9341 240×320 kèm cảm ứng điện trở XPT2046 | 1 | Hiển thị cảnh báo, nút xác nhận cảm ứng |
| LED 5mm đỏ, vàng, xanh lá | 3 | Mức ưu tiên và trạng thái mạng |
| Điện trở 220 Ω | 3 | Hạn dòng cho mỗi LED |
| Nút nhấn 12×12 | 2 | XÁC NHẬN, SOS |
| Còi chủ động 2316 (3–24 V) | 1 | Âm báo theo mức ưu tiên |
| Transistor S8050 + điện trở 1 kΩ | 1 + 1 | Đóng ngắt còi từ chân GPIO |
| Breadboard MB-102 | 2 | Lắp mạch, không cần hàn |

## 2. Sơ đồ nối chân

Mọi chân dùng đều nằm trên hàng chân 1 của board. Chân 35–37 bị PSRAM octal chiếm; chân 0, 3, 45, 46 là chân khởi động nên tránh.

| Thiết bị | Chân ESP32-S3 | Ghi chú |
|---|---|---|
| LED đỏ | GPIO 4 | qua 220 Ω xuống GND; mức HIGH = sáng |
| LED vàng | GPIO 5 | như trên |
| LED xanh | GPIO 6 | như trên |
| Nút XÁC NHẬN | GPIO 7 | nối xuống GND, dùng trở kéo lên bên trong; nhấn = LOW |
| Nút SOS | GPIO 18 | như trên; giữ 3 giây |
| Còi | GPIO 15 | qua 1 kΩ vào chân B của S8050; E xuống GND; C nối chân (−) còi; chân (+) còi nối **3V3** |
| Màn hình CS | GPIO 10 | |
| Màn hình DC | GPIO 9 | |
| Màn hình RESET | GPIO 8 | |
| SPI SCK (màn hình + cảm ứng) | GPIO 12 | dùng chung bus SPI2 |
| SPI MOSI | GPIO 11 | dùng chung |
| SPI MISO | GPIO 13 | dùng chung |
| Cảm ứng T_CS | GPIO 16 | |
| Cảm ứng T_IRQ | GPIO 17 | |
| Màn hình VCC, đèn nền LED | 3V3 | |
| BOOT (có sẵn trên board) | GPIO 0 | nút dự phòng: bấm ngắn = xác nhận, giữ 3 giây = SOS |

> **Còi dùng 3V3, không dùng 5V.** Trên board dùng cho đồ án này, chân `5V` không ra điện khi cắm cổng USB mang nhãn COM (đã dò bằng LED thử: 3V3 có điện, 5V không). Còi 2316 chạy từ 3 V nên đấu vào 3V3 vẫn kêu đúng nhịp, chỉ hơi nhỏ hơn.

Bảng chân nằm trong một chỗ duy nhất ở `firmware/zone-beacon/include/pins.h`.

## 3. Cảnh báo được thể hiện như thế nào

Thiết bị luôn hiển thị **một** cảnh báo: cảnh báo chưa xác nhận trước, trong nhóm đó thì mức ưu tiên cao hơn trước (`Inbox::current()`). Còn hiệu lực nghĩa là chưa hết hạn và chưa bị hủy.

| Mức ưu tiên | LED rời khi chưa xác nhận | Còi khi chưa xác nhận | Dải màu trên màn hình |
|---|---|---|---|
| CRITICAL | đỏ nháy rất nhanh (120 ms) | 5 tiếng nhanh, lặp mỗi 3 giây | đỏ đậm |
| EMERGENCY | đỏ nháy nhanh (200 ms) | 3 tiếng vừa, lặp mỗi 3 giây | cam đỏ |
| WARNING | vàng nháy chậm (400 ms) | 2 tiếng chậm, lặp mỗi 8 giây | vàng |
| INFO | vàng nháy rất chậm (800 ms) | 1 tiếng, không lặp | xanh dương |
| ALL_CLEAR (`INFO`) | xanh lá sáng đứng | 2 bíp ngắn (70 ms), không lặp | xanh lá (`ALL CLEAR / DA AN TOAN`) |

Sau khi người dùng xác nhận (nút cứng hoặc chạm màn hình): còi im, LED xanh sáng 1 giây, rồi LED mức đó sáng đứng (đỏ cho CRITICAL/EMERGENCY, vàng cho WARNING/INFO), màn hình chuyển sang "DA XAC NHAN". Cảnh báo bị hủy thì board tự chuyển sang cảnh báo còn hiệu lực tiếp theo (hoặc chuyển sang màn hình xanh `ALL_CLEAR` khi nhận lệnh kép All-Clear), hết cảnh báo thì về màn hình chờ.

Khi không có cảnh báo, LED rời thể hiện trạng thái mạng:

| Trạng thái | LED rời | Dải trạng thái trên màn hình |
|---|---|---|
| Đang nối WiFi | vàng nháy nhanh | xanh dương "Dang noi WiFi" |
| Tìm máy chủ (UDP) | vàng nháy chậm | xanh ngọc "Tim may chu" |
| Bắt tay TLS | vàng nháy nhanh | xanh ngọc "Ket noi an toan" |
| Trực tuyến | xanh sáng đứng | xanh lá "TRUC TUYEN" |
| Mất WiFi | đỏ nháy chậm | tím "MAT WIFI" |
| Sai thông tin đăng nhập hoặc chứng chỉ | đỏ nháy nhanh | tím "SAI THONG TIN" |

**SOS.** Giữ nút SOS 3 giây: LED đỏ sáng đứng khi đang giữ, thanh tiến trình đỏ chạy trên màn hình; đủ 3 giây thì còi kêu 5 tiếng, LED đỏ nháy nhanh, firmware gửi `DEVICE_SOS`. Màn hình hiện "DANG GUI SOS..." cho tới khi server xác nhận, rồi "DA GUI SOS" và còi kêu một tiếng dài. Server gộp các lần gửi lặp thành một báo cáo.

**Tín hiệu Scoped Multicast Ed25519 (Bài 8).** Board vào nhóm `239.10.10.10:9998` và nghe `ALERT_HINT` mang phạm vi `floorNumber`/`zoneCode`. Gói này không mang nội dung: nếu chữ ký Ed25519 đúng (khóa công khai nhận trong `AUTH_RESULT` qua TLS), lệch giờ không quá 30 giây, đúng tầng/zone của thiết bị và board chưa có phiên bản cảnh báo đó, board gửi `SYNC_REQUEST` qua TLS để lấy cảnh báo. Gói ngoài phạm vi, không ký, chữ ký sai, quá hạn, sai định dạng hoặc phát lại đều bị bỏ (log `[mcast]`). Mạng chặn multicast thì cảnh báo vẫn tới qua `ALERT_PUSH`. Board tắt chế độ tiết kiệm điện WiFi để không rớt gói nhóm.

**Tiếng Việt trên màn hình.** Font tích hợp của màn hình không có dấu tiếng Việt, nên mọi chuỗi từ server được bỏ dấu trước khi vẽ ("Diễn tập cháy" thành "Dien tap chay"). Nội dung gốc vẫn lưu nguyên vẹn trong inbox; dashboard và client JavaFX hiển thị có dấu.

## 4. Nạp firmware

Cần Python và PlatformIO (`python -m pip install platformio`). Chạy trong `firmware/zone-beacon`.

1. **WiFi và danh tính thiết bị.** Chép `include/secrets.example.h` thành `include/secrets.h`, điền SSID (chỉ băng tần 2,4 GHz), mật khẩu, mã thiết bị (một mã có thật trong dữ liệu seed của server, dạng `DEV-A-F{nn}-{A..D}-{01..12}`) và bí mật thiết bị. `secrets.h` bị `.gitignore`, không lên GitHub.
2. **Chứng chỉ Internal Root CA.** Firmware ghim duy nhất **Internal Root CA (`certs/aegis-ca.crt`, `CN=AEGIS-BLD-A`)** lúc biên dịch để tin cậy liền mạch cả Primary lẫn Standby HA (`gen_server_cert_h.py` mặc định chọn `../../certs/aegis-ca.crt` nếu không truyền đối số):
   ```bash
   python3 tools/gen_server_cert_h.py ../../certs/aegis-ca.crt   # hoặc bỏ đối số để tự chọn aegis-ca.crt
   ```
   *(Nhờ ghim Root CA, đổi leaf cert Primary/Standby **không** cần nạp lại firmware — chỉ chạy lại lệnh trên và nạp lại khi `scripts/gen-server-cert.sh` tái tạo Root CA mới.)* Bằng chứng kiểm chứng phần cứng thật **12/12 `H01–H12` + HA failover `3,63 s` PASS**: [`docs/evidence/hardware/2026-12-25-tier2-zone-beacon.md`](../evidence/hardware/2026-12-25-tier2-zone-beacon.md).
3. **Nạp.** Cắm cáp vào cổng USB có nhãn **COM** (chip CH343, thường là COM4 trên Windows):
   `python -m platformio run -t upload --upload-port COM4`
4. **Xem log.** `python -m platformio device monitor` (115200 baud).
5. **Hiệu chỉnh cảm ứng (một lần).** Nạp `firmware/hw-test` bằng `python -m platformio run -e buoc7-man-hinh -t upload`, ấn lần lượt 4 mũi tên trên màn hình, rồi nạp lại `zone-beacon`. Kết quả lưu trong NVS (namespace `hwtest`, khóa `touchcal`) và `zone-beacon` dùng lại; chưa hiệu chỉnh thì dùng giá trị mặc định, có thể lệch.

Các bài thử lắp ráp trong `firmware/hw-test`, chạy theo thứ tự để dò lỗi dây từng bộ phận: `buoc4-led`, `buoc5-nut`, `buoc6-coi`, `buoc7-man-hinh`, `tong-hop`. Hướng dẫn cắm từng lỗ breadboard cho người không chuyên điện tử: [linh-kien/huong-dan-lap-rap.md](parts/huong-dan-lap-rap.md) (bản có hình, bấm từng bước: [linh-kien/huong-dan-lap-rap.html](parts/huong-dan-lap-rap.html)); sơ đồ chân và lý do chọn: [linh-kien/so-do-noi-day.md](parts/so-do-noi-day.md); danh mục linh kiện và link mua: [linh-kien/INDEX.md](parts/INDEX.md).

## 5. Chạy thử với server

```bash
./run                                   # Edge SQLite WAL + Java WebBridgeServer :9445 + 3D Twin :5173 (Windows PowerShell: .\run.cmd)
```

Publish cảnh báo thử tới tầng 5 zone A (đúng với thiết bị `DEV-A-F05-A-02`) bằng CLI (`./run operator publish --user admin --floor 5 --zone A --title "Diễn tập cháy tầng 5" --text "Đây là bản mô phỏng." --priority CRITICAL`), JavaFX `OperatorApp` (`./run operator-ui auto`), hoặc gửi JSON UTF-8 tới Java `WebBridgeServer` (`:9445`, hỗ trợ cả RAM-only Bearer từ `POST /api/operator/login` lẫn JSON credential cho script):

```python
import json, urllib.request
body = {"username": "admin", "password": "admin-demo-secret", "floor": 5, "zone": "A",
        "category": "FIRE_DRILL", "priority": "CRITICAL", "title": "Diễn tập cháy tầng 5",
        "instruction": "Đây là bản mô phỏng.", "simulation": True}
req = urllib.request.Request("http://127.0.0.1:9445/api/publish",
                             json.dumps(body, ensure_ascii=False).encode("utf-8"),
                             {"Content-Type": "application/json; charset=utf-8"})
print(urllib.request.urlopen(req).read().decode())
```

Hủy cảnh báo: `POST /api/cancel` (hoặc `/api/all-clear` để bật màn xanh lá `ALL_CLEAR`). Kiểm tra phía server: `http://localhost:9447/metrics` (`aegis_ack_received_total`, `aegis_ack_user_total`), `./run verify-audit` (chuỗi băm SHA-256 kiểm toán) hoặc bảng `device_acks` trong `aegis.db`.

## 6. Kết quả thử trên phần cứng thật (**12/12 `H01–H12` + HA failover `3,63 s` PASS**)

### A. Kiểm chứng Tier-2 (`2026-12-25`, `docs/evidence/hardware/2026-12-25-tier2-zone-beacon.md`)

- **Tài nguyên firmware (`pio run`, 0 lỗi):** RAM **`17,9%`** (`58.572 / 327.680 B`) · Flash **`20,7%`** (`1.358.911 / 6.553.600 B`).
- **Bảo mật & Chống giả mạo:** ghim Internal Root CA `certs/aegis-ca.crt` (`CN=AEGIS-BLD-A`), kiểm chặt `SERVER_HELLO` `nonce`/`serverId` (từ chối nếu thiếu/null), `TLS_FAILS_BEFORE_REDISCOVER = 2`.
- **`EMERGENCY` (`GAS_LEAK`):** phát qua RAM-only Bearer (`/api/operator/login`) → lưu LittleFS + `ACK_RECEIVED` trong **`232,4 ms`**.
- **`Auto-Expiry` (`expiresAt` TTL 15 s):** server phát `CANCEL_PUSH`, board ghi hủy & trả `ACK_CANCEL` trong **`200,5 ms`**.
- **`H10` (mất điện / hard-reset LittleFS hoàn toàn offline):** tắt hẳn server → hard-reset (`rst:0x1 POWERON`) → firmware nạp **`15` cảnh báo từ flash trong `3,26 s` trước khi nối Wi-Fi**; chuỗi audit Test A **`20/20 VALID`**.
- **Active-Standby HA `kill -9` failover vật lý:** `kill -9` Primary → Standby thăng cấp (`:19443`) `2.910,4 ms` → ESP32 tái khám phá Standby qua UDP `:9999` (`3.052,4 ms`), xác minh leaf cert riêng của Standby qua cùng Root CA `aegis-ca.crt` (`282 ms`), về **`ONLINE` trong `3,63 s`** (`3.630,7 ms`) và xong `SYNC` trong `3.834,2 ms` (**0 cảnh báo mất**, `ALL_CLEAR` tắt còi trong `419,8 ms`, chuỗi audit **`14/14 VALID`** liền mạch Primary→`RECOVERY`→`HA_PROMOTED`→Standby).

### B. Danh mục chi tiết các bài thử lắp ráp & chức năng `H01–H12` (2026-12-21..2026-12-25)

| Hạng mục | Kết quả |
|---|---|
| Bài thử lắp ráp: LED, 2 nút, còi, màn hình + cảm ứng, thử tổng hợp | đạt |
| Tìm server qua UDP, TLS ghim chứng chỉ, đăng nhập thiết bị | đạt |
| Cảnh báo CRITICAL: còi 5 tiếng, LED đỏ nháy, nội dung trên màn hình | đạt |
| Nút XÁC NHẬN: còi im, LED xanh 1 giây, màn hình "DA XAC NHAN"; server ghi `ACK_RECEIVED` và `ACK_USER` | đạt |
| Chạm nút xanh trên màn hình để xác nhận | đạt |
| Giữ SOS 3 giây: "DANG GUI SOS..." rồi "DA GUI SOS"; server ghi `SOS ... floor 5 zone F05-A` | đạt |
| Cảnh báo WARNING: hiển thị đúng, xác nhận bằng cảm ứng, LED vàng sáng đứng sau khi xác nhận | đạt |
| Cảnh báo INFO: dải xanh dương, LED vàng nháy chậm, còi một tiếng không lặp lại, LED vàng sáng đứng sau khi xác nhận | đạt |
| Hủy cảnh báo: board chuyển sang cảnh báo còn hiệu lực rồi về màn hình chờ | đạt |
| Tắt server khi cảnh báo chưa xác nhận: cảnh báo vẫn hiện; xác nhận lúc offline được gửi lại sau khi nối lại, server ghi `ACK_USER` đúng một lần | đạt |
| Kiểm `ALERT_HINT` trên board, hint thật của server được PC chuyển tiếp bằng unicast: hợp lệ thì `SYNC_REQUEST`; phát lại, sửa nội dung, chữ ký giả, không ký, trường lạ, không phải JSON, quá cỡ, quá 30 giây đều bị bỏ | đạt |
| Nhận multicast `239.10.10.10` trực tiếp (PC cắm dây, board dùng WiFi), router đặt Multicast Mode = Disable: 50/50 gói thử tới board; hint thật của server và các gói giả được xử lý đúng | đạt |

## 7. Giới hạn đã biết

- Router có thể chặn multicast. Trên router đã thử, Multicast Mode = Snooping làm gói `239.10.10.10` từ PC cắm dây không tới board WiFi (0/100); đổi sang Disable (menu Internet → Multicast) thì tới được (50/50). Đổi mạng demo thì phải thử lại. Cảnh báo vẫn tới đủ qua TLS dù multicast bị chặn.
- Chân 5V của board không ra điện khi cấp nguồn qua cổng COM, nên còi dùng 3V3 (tiếng nhỏ hơn).
- Cổng đọc ID màn hình qua MISO trả `00 00 00 00` thay vì `93 41` trong bài thử `buoc7-man-hinh`; hiển thị và cảm ứng vẫn hoạt động bình thường.
- Cảm ứng là loại điện trở nên phải ấn chắc tay; thiết bị phải hiệu chỉnh một lần.
- Mỗi thiết bị cần một mã thiết bị riêng và được nạp thủ công; chưa có cơ chế cấp phát (provisioning) hàng loạt.
- Font không có dấu tiếng Việt; màn hình chỉ hiển thị tối đa 3 dòng tiêu đề, phần hướng dẫn dài bị cắt bằng dấu "...".
- Chứng chỉ **Internal Root CA (`certs/aegis-ca.crt`)** được nhúng lúc biên dịch: thay đổi leaf cert Primary/Standby **không** cần nạp lại firmware, nhưng nếu tái tạo Internal Root CA mới thì phải chạy lại `gen_server_cert_h.py` và nạp lại firmware (chưa có OTA ký số).
