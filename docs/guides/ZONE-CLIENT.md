# Client JavaFX nhận cảnh báo theo zone

> **SIMULATION/TRAINING ONLY.** Đây là demo lab, không phải hệ thống báo động khẩn cấp thật. Mọi banner, popup và dữ liệu đều mang tính mô phỏng.

Tài liệu này dùng cho `aegis-client` (desktop JavaFX có sẵn trong repo). Không có web client cho device trong tòa nhà.

## 1. Luồng nhận alert theo zone

1. Operator publish cảnh báo kèm scope (building/floor/zone), ví dụ floor 5, zone A.
2. Server `resolveScope(...)` chụp danh sách device thuộc scope đó và kiểm tra RBAC của operator.
3. Server fanout `ALERT_PUSH` **chỉ tới các session device nằm trong target đã resolve**. Client không tự lọc theo tầng/zone.
4. Device đăng nhập bằng `AUTH_DEVICE` với payload `{deviceCode, credential}`. CLI gọi là `--device-id`, nhưng giá trị đó đi vào payload với tên `deviceCode`; server dùng nó để tra cứu device -> building/floor/zone rồi ghi `AUTH_DEVICE_SUCCESS`. `AUTH_RESULT.deviceId` là **UUID canonical** do server trả về; mọi frame sau đó (`ACK_*`, `SYNC_REQUEST`, heartbeat) dùng UUID này, code chỉ dùng để login.
5. `AlertRecord` gửi tới client **không chứa floor/zone** — client hiển thị tiêu đề, nội dung, mức ưu tiên, v.v.; việc "ai nhận alert" hoàn toàn do server quyết.
6. Nếu mất ACK, server retry theo lịch demo (3s/6s/12s) với cùng `deliveryId`, `messageId` mới. Nếu device ngắt kết nối, khi reconnect gửi `SYNC_REQUEST` (client gửi SYNC ngay cả lần đầu kết nối): server trả alert còn active + tombstone hủy (`cancels`). Alert trùng/stale được ACK lại nhưng không hiển thị lại popup.

## 2. Durable inbox, ACK_RECEIVED và ACK_USER

- Inbox SQLite (`--inbox`, mỗi device nên dùng một file riêng) lưu alert durable theo `alertId` + `revision` (revision tăng dần), kèm tombstone hủy và trạng thái ACK. Dùng WAL + `synchronous=FULL`.
- Thứ tự bắt buộc: **ghi inbox xuống đĩa xong mới gửi `ACK_RECEIVED`**, rồi mới đánh dấu đã gửi ACK. Nếu gửi ACK hỏng, dòng inbox vẫn còn pending và được gửi lại sau reconnect — không mất alert khi crash.
- `ACK_RECEIVED` = máy đã nhận và lưu bền alert. **Không** có nghĩa là con người đã đọc.
- `ACK_USER` = người thật bấm nút **Xác nhận an toàn (`ACK_USER`)** trên cửa sổ chính hoặc trên popup không khóa của JavaFX (`PopupActionController` điều phối tái sử dụng 1 hộp thoại popup ổn định qua nhiều chu kỳ `ACK_USER` lần 1, 2, 3+ không bỏ sót hay bắn đôi). Đây là hành động xác nhận của nhân viên, được lưu bền trong inbox (`userAcked`, `userId`, `ackUserAt`). Client chỉ đánh dấu "đã gửi" khi nhận `COMMAND_RESULT{ok:true}` tương ứng; nếu không có xác nhận, `ACK_USER` vẫn ở hàng đợi và được gửi lại sau reconnect. Launcher tự truyền UUID user `employee` qua `--user-id` khi kết nối `127.0.0.1`/`localhost` (server từ chối `USER-SIM-0001`).
- **Âm thanh, SOS & HA failover:** Âm báo dùng thuần **`javax.sound.sampled`** (không gọi AWT, tránh treo/deadlock UI trên Windows); khi gửi `DEVICE_SOS`, cửa sổ hiển thị **đầy đủ `sosId` UUID** trên một hàng riêng phía trên thanh đáy; khi Primary HA sập, `ClientApp` tự tái khám phá và nối lại Standby HA mà không mất cảnh báo.

## 3. Chạy client

Yêu cầu: server đang chạy, bộ chứng chỉ PKI 2 tầng (**Internal Root CA**) đã sinh (`certs/aegis-truststore.p12`), máy có màn hình thật (JavaFX không headless). Khi bật `--require-mtls`, truyền thêm biến môi trường `AEGIS_CLIENT_KEYSTORE` / `AEGIS_CLIENT_KEYPASS` (vd `certs/client-dev01.p12`).

```bash
bash scripts/demo-zone-client.sh
```

Mặc định: `DEVICE_CODE=DEV-A-F05-A-01`, `SERVER_HOST=127.0.0.1`, `TLS_PORT=9443`, truststore `certs/aegis-truststore.p12`, password `aegis-demo`, inbox `client-inbox-DEV-A-F05-A-01.db`.

Đổi device/host/cổng (truyền theo thứ tự, có thể bỏ đuôi để lấy mặc định):

```bash
bash scripts/demo-zone-client.sh DEV-A-F05-B-02 127.0.0.1 9443
bash scripts/demo-zone-client.sh DEV-A-F05-B-02 auto        # tìm server qua UDP discovery :9999 + kiểm chặt SERVER_HELLO nonce/serverId (Bài 7)
bash scripts/demo-zone-client.sh --help
```

Lối tắt từ thư mục repo: `./run client DEV-A-F05-B-01 auto` (**Windows PowerShell bắt buộc `.\run.cmd client DEV-A-F05-B-01 auto`**, không gõ trần `run.cmd`; CMD: `run.cmd client DEV-A-F05-B-01 auto`). `USER_ID` không bắt buộc: script tự lấy từ `aegis.db` nếu kết nối `127.0.0.1`/`localhost`, bỏ trống thì `ACK_USER` là xác nhận mức thiết bị.

**Kênh nhanh Scoped Multicast Ed25519 (Bài 8).** Sau khi đăng nhập, client nhận public key Ed25519 trong `AUTH_RESULT` và join nhóm `239.10.10.10:9998`. Mỗi lần server publish/update, client nhận một `ALERT_HINT` có chữ ký kèm phạm vi `floorNumber`/`zoneCode`; hint hợp lệ đúng phạm vi và của revision chưa có sẽ kích hoạt `SYNC_REQUEST` qua TLS ngay (hint khác tầng/zone được lọc bỏ tại chỗ để chống bão `SYNC`). Dòng **Fast channel** trên cửa sổ hiển thị số hint đã ký, số hint giả bị chặn, số hint khác tầng bỏ qua và số lần `SYNC` được đánh thức. Nếu mạng chặn multicast, cảnh báo vẫn tới qua TLS push như bình thường.

Lệnh Maven tương đương (script tự chuyển path sang tuyệt đối vì `javafx:run` fork với working dir = `aegis-client/`):

```bash
mvn -pl aegis-client javafx:run -Djavafx.args="--host 127.0.0.1 --port 9443 \
  --device-id DEV-A-F05-A-01 --device-secret device-demo-secret \
  --truststore $PWD/certs/aegis-truststore.p12 --truststore-password aegis-demo \
  --inbox $PWD/client-inbox-DEV-A-F05-A-01.db"
```

`--device-id` phải là device có thật trong seed của server (`DEV-A-F{nn}-{A..D}-{01..12}`) và credential phải khớp; mặc định `simulation-secret` trong `ClientConfig` sẽ bị server từ chối, nên script dùng `device-demo-secret` của seed demo. Có thể đổi bằng biến môi trường `DEVICE_SECRET`.

## 4. Demo một ca alert theo zone

Terminal 1 — server + Java `WebBridgeServer` (`:9445`, không dùng Python bridge runtime) + dashboard 3D (`:5173`, **7 tab**):

```bash
./run                          # (hoặc bash scripts/demo-web.sh; Windows PowerShell: .\run.cmd)
```

Terminal 2 — device trong zone cần nhận (ở đây F05-A):

```bash
./run client DEV-A-F05-A-01    # (hoặc bash scripts/demo-zone-client.sh)
```

Terminal 3 — publish `FIRE_DRILL` đúng zone `F05-A` bằng Java CLI (`./run operator publish`) hoặc qua Java `WebBridgeServer` `:9445` (hỗ trợ RAM-only Bearer từ `POST /api/operator/login` và JSON credential trực tiếp cho script thử nghiệm):

```bash
curl -sS -X POST http://127.0.0.1:9445/api/publish \
  -H 'Content-Type: application/json' \
  -d '{"username":"admin","password":"admin-demo-secret","floor":5,"zone":"A","category":"FIRE_DRILL","priority":"CRITICAL","title":"Zone drill","instruction":"Simulation drill.","simulation":true}'
```

Quan sát: cửa sổ JavaFX chuyển `CONNECTING -> ONLINE`, popup hiện kèm banner SIMULATION; client gửi `ACK_RECEIVED` ngay sau khi lưu inbox; bấm **Xác nhận an toàn (`ACK_USER`)** để gửi `ACK_USER`. Để publish toàn tòa nhà, **xóa cả `floor` lẫn `zone`** (đặt riêng `"zone":"ALL"` mà vẫn giữ `floor:5` chỉ phát tới tầng 5). Dừng toàn demo bằng `Ctrl+C` ở terminal 1.

## 5. Demo qua Tailscale

Trên máy server lấy IP tailnet (`tailscale ip -4`). Vì `ClientApp` (`TlsSupport.createVerifiedSocket`) **bật chặt `HTTPS` endpoint identification (kiểm tra SAN)** trên nền **PKI 2 tầng Internal Root CA** (`certs/aegis-ca.crt` + `certs/aegis-truststore.p12`), hãy sinh chứng chỉ server kèm IP tailnet trước rồi chép tệp công khai `certs/aegis-truststore.p12` sang máy client:

```bash
# Trên máy server:
bash scripts/gen-server-cert.sh certs aegis-demo --force --extra-san ip:<IP-tailnet-cua-server>

# Trên máy client (đã join cùng tailnet, mở port TLS 9443 tới server):
./run client DEV-A-F05-A-01 <IP-tailnet-cua-server> 9443
# (Windows PowerShell: .\run.cmd client DEV-A-F05-A-01 <IP-tailnet-cua-server> 9443)
```

Đây là bộ Internal Root CA nội bộ cho lab — không dùng cho production.

Không dùng multicast hay `auto` qua Tailscale (overlay L3 không chuyển broadcast/multicast); luồng này là TLS unicast trực tiếp tới `SERVER_HOST:TLS_PORT`, dòng Fast channel sẽ đứng yên ở 0.

## 6. Xem log ACK trong `audit_events` & Kiểm định chuỗi băm SHA-256

Server ghi mỗi ACK vào bảng `audit_events` (`aegis.db`, nối **chuỗi băm SHA-256** `004_audit_hash_chain.sql` — kiểm định toàn vẹn bằng `./run verify-audit` hoặc nút Audit Verify trên tab Quản trị Web): `actor_id` = **UUID canonical** của device (không phải deviceCode), `action` = `ACK_RECEIVED` / `ACK_USER` / `ACK_CANCEL`, `scope` = `alertId`, `outcome` = `OK` hoặc `DUPLICATE`, `payload_json` chứa `deliveryId` và `revision`. Với `ACK_USER`, `correlation_id` là `messageId` của **push frame** mà client đang ACK — không phải `correlationId` của lệnh publish trên browser.

```bash
sqlite3 -header -column aegis.db \
  "SELECT a.occurred_at, a.action, a.scope, a.outcome, a.payload_json \
   FROM audit_events a JOIN devices d ON d.id=a.actor_id \
   WHERE d.device_code='DEV-A-F05-A-01' AND a.action LIKE 'ACK_%' \
   ORDER BY a.occurred_at, a.rowid;"
```

Để thấy đúng ca ACK của một alert (mọi revision, mọi device), lọc theo `scope` = alertId rồi ghép `deliveryId` trong `payload_json`:

```bash
sqlite3 -header -column aegis.db \
  "SELECT occurred_at, actor_id, action, outcome, payload_json FROM audit_events \
   WHERE scope='<alert-id>' AND action LIKE 'ACK_%' ORDER BY occurred_at, rowid;"
```

`ACK_RECEIVED` xuất hiện ngay khi client commit inbox; `ACK_USER` chỉ xuất hiện sau khi bấm nút Acknowledge. Nếu thấy `DUPLICATE`, đó là ACK lặp do retry/SYNC (idempotent, server vẫn ghi vết).
