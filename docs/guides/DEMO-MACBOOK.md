# Demo trên MacBook (SIMULATION/TRAINING)

Đã kiểm chứng thực tế trên macOS 15.7 (Apple Silicon), đồng bộ bản **Tier-2 2A+Hybrid (`main@07f4eb6`, 695/695 test PASS)**. Mọi lệnh chạy trong thư mục gốc của repo (nếu mở thêm máy Windows song song, PowerShell bắt buộc dùng **`.\run.cmd ...`**, không gõ trần `run.cmd`; CMD dùng `run.cmd ...`).

## Trước ngày demo (ở nhà, còn Internet)

1. `git pull`, rồi chạy `./run` một lần để Maven và npm tải đủ thư viện.
2. Thử đúng mạng sẽ dùng ở trường (xem mục Mạng).
3. Tập một lượt, sau đó hủy hết cảnh báo đang hoạt động rồi mới xóa database.

## Tại trường

```bash
caffeinate -di &          # giữ máy không ngủ
rm -rf aegis.db* client-inbox-*.db* docs/evidence/bridge-inboxes   # dữ liệu trống; hủy hết cảnh báo trước khi xóa
./run                     # không có Internet: MAVEN_ARGS=-o ./run
```

Mở `http://localhost:5173` (Web 3D Twin **7 tab**, Eco GPU Mode, Night Sky Dome, 0 console error / 0 Three.js warning; dùng sẵn Java `WebBridgeServer` `:9445`, không chạy cầu nối Python runtime). Ở cửa sổ Terminal khác:

```bash
./run operator-ui auto               # Trung tâm Chỉ huy JavaFX (3 tab, TLS/mTLS :9443, Tab 3 có Lọc thiết bị)
./run client DEV-A-F05-A-01          # cùng máy: ACK_USER gắn UUID user employee; âm thanh javax.sound.sampled, PopupActionController đa chu kỳ
./run client DEV-A-F05-A-01 auto     # muốn demo client tự tìm server (UDP :9999 + kiểm chặt SERVER_HELLO nonce/serverId)
./run rmi                            # Bài 9: TLS RMI :9446 (JEP 290 cả 3 phía)
./run archive                        # Bài 6: TLS AlertArchive :9449 (JEP 290)
./run verify-audit                   # Kiểm định chuỗi băm SHA-256 kiểm toán (26 bảng)
```

*(Tùy chọn Tier-2: `./run ha-primary` & `./run ha-standby <host>:9448` cho Active-Standby HA; `./run postgres` cho PostgreSQL 18.3 + HikariCP; `./run --ws-tls --require-mtls` cho `wss://` + mTLS; xem `./run --help`.)*

Lab Bài 6 và Bài 8 độc lập:

```bash
LAB="mvn -q -pl aegis-network-lab compile exec:java -Dexec.mainClass=aegis.networklab.LabMain"
$LAB -Dexec.args="probe"
$LAB -Dexec.args="bench --subscribers 16 --messages 100 --payload-bytes 512 --target-ratio 0.10"
$LAB -Dexec.args="archive-serve --port 9997"                    # cửa sổ 1 (lưu ý: AegisServer đã tích hợp sẵn TLS AlertArchive :9449 dùng qua ./run archive)
$LAB -Dexec.args="archive-fetch --host 127.0.0.1 --port 9997"   # cửa sổ 2
```

Benchmark: ở lớp datagram hint-only trên `en0`, multicast giảm 87,5% lượt gửi và 97,8% byte ở nguồn (trên loopback của Mac độ trễ cao hơn TCP). Ở benchmark E2E đầy đủ gồm cả bước kéo TLS (`scoped10`, 2/16 đúng phạm vi), Scoped Ed25519 Multicast giảm **−84,8% frame / −85,5% byte** so với bão pull `full100`, nhưng tăng **+150,0% frame / +59,5% byte** so với `TCP_SCOPED_FANOUT` cùng phạm vi — luôn nhấn mạnh đây là kênh đánh thức phụ trợ chống bão `SYNC`, không thay TCP unicast theo phạm vi.

Dừng: `Ctrl-C` ở cửa sổ đang chạy `./run`.

## Mạng

- Board ESP32 chỉ dùng Wi-Fi 2,4 GHz và không qua được trang đăng nhập web. Mạng trường cũng có thể chặn các máy
  thấy nhau.
- Cách ít việc nhất: phát hotspot từ điện thoại, đặt **cùng tên và mật khẩu** với Wi-Fi đã nạp vào board, rồi cho
  Mac nối vào đó. Không cần nạp lại board. iPhone cần bật "Tối đa hóa khả năng tương thích".
  **Cách này chưa được thử**, hãy thử ở nhà.
- Nếu macOS hỏi có cho `java` nhận kết nối đến không, chọn Allow.
- Không chạy server cùng lúc trên hai máy trong một mạng: board và client `auto` có thể nối nhầm.

## Board ESP32

- Cắm nguồn vào cổng **COM** của board; chuẩn bị cáp hoặc đầu chuyển USB-C cho MacBook.
- Board tự tìm server bằng UDP, không cần sửa địa chỉ IP.
- Board ghim **Internal Root CA (`certs/aegis-ca.crt`, `CN=AEGIS-BLD-A`)** qua `python3 tools/gen_server_cert_h.py` (mặc định chọn `certs/aegis-ca.crt`), kiểm chặt `SERVER_HELLO` `nonce`/`serverId` và có `TLS_FAILS_BEFORE_REDISCOVER = 2` (đã qua **12/12 `H01–H12` + HA failover `3,63 s` PASS**). Đổi leaf cert Primary/Standby không cần nạp lại; chỉ phải nạp lại board (cần PlatformIO) khi tái tạo Root CA `certs/aegis-ca.crt`.

## Những file không nằm trong git

`certs/` và `firmware/zone-beacon/include/{secrets.h,server_cert.h}`. Khi clone lại phải chép từ máy cũ sang,
không commit (có khóa riêng và mật khẩu Wi-Fi).
