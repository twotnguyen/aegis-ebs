# HƯỚNG DẪN VẬN HÀNH — AEGIS-EBS

> 🌐 [English version](../en/USER-GUIDE.md) · [Danh mục song ngữ](../design/I18N.md)

> SIMULATION/TRAINING ONLY. Mọi lệnh chạy từ gốc repo `aegis-ebs/`.

> **Khuyến nghị khởi chạy nhanh:** Dùng bộ khởi chạy thống nhất `./run` (**Windows PowerShell bắt buộc `.\run.cmd`**, không gõ trần `run.cmd`; CMD: `run.cmd`) ở mục 0. Các mục 1–10 hướng dẫn chi tiết từng thành phần (server, JavaFX `OperatorApp` / `ClientApp`, simulator, benchmark, HA/PostgreSQL và mô hình 3 vai trò).

## 0. Demo nhanh 1 lệnh (`./run`) — Edge SQLite WAL + Java WebBridge + 3D Twin

Một lệnh khởi động `AegisServer` (Edge SQLite WAL 26 bảng + **Java `WebBridgeServer` `:9445` tích hợp sẵn — không dùng cầu nối Python runtime** + 9 dịch vụ mạng) và Web 3D Digital Twin (`:5173`); không cần cấu hình TLS thủ công.

```bash
./run                      # macOS / Linux / Git Bash (gọi scripts/demo-web.sh)
# Windows PowerShell: .\run.cmd    (CMD: run.cmd)
# Tùy chọn Tier-2: ./run --ws-tls --require-mtls | ./run ha-primary | ./run ha-standby <host>:9448 | ./run postgres | ./run --help
```

1. Mở `http://localhost:5173` (dashboard) — cầu nối HTTP Java `WebBridgeServer` chạy tại `http://127.0.0.1:9445` (RAM-only Bearer, Operator session TTL `8h`). Đợi status feed chuyển xanh (`TRỰC TIẾP` / `LIVE`).
2. Chọn tab **Vận hành (Operator)** — tab thứ 6 trong **7 tab** trên thanh điều hướng (`Twin · Sự cố · Chaos · Báo cáo · Phễu · Vận hành · Quản trị`). Đăng nhập `admin` / `admin-demo-secret`.
3. Bấm **Khởi động đội thiết bị / Fleet Start (20)** — khởi động 20 device ảo (`JavaFleetManager`); danh sách fleet chuyển sang ONLINE.
4. Chọn 1 trong 9 mẫu SOP (ví dụ `FIRE_EVAC` cho tầng `F05`) rồi bấm **Publish** — zone `F05` chuyển đỏ nhấp nháy trên digital twin; các ACK (`ACK_RECEIVED` rồi `ACK_USER`) hiện trên dashboard LIVE và bảng Điểm danh (Roll-Call).
5. Chạy **Demo thử lại (Retry demo)** — nút này tự chọn `F01-A` (12 device có thật trong fleet, 1 device im lặng): server gửi lại sau `3s, 6s, 12s` (cùng `deliveryId`, `messageId` mới); sau 4 attempt device đó chuyển `FAILED`, 11 device còn lại vẫn ACK. Không dùng `ALL/ALL` vì 460 device chưa có fleet sẽ tạo nhiều `FAILED` làm lu mờ ca retry.
6. Bấm **Báo an toàn (All-Clear)** hoặc **Hủy (Cancel)** — tombstone hủy được đồng bộ, zone trở lại trạng thái bình thường trên dashboard LIVE.
7. Chuyển sang tab **Quản trị (Admin)** (phím `7`) — thử tìm kiếm + lọc tầng trên 480 thiết bị (`#admin-device-search`, `#admin-device-floor`), cấp/khóa thiết bị Argon2id `19 MiB`, bấm **Verify Audit Chain (SHA-256)** và đăng xuất tức thì bằng `#admin-logout`.

Dừng demo bằng `Ctrl+C` tại terminal đang chạy `./run`.

## 1. Chuẩn bị
```bash
brew install maven            # Java 24+ (Zulu/Temurin khuyến nghị) + Maven 3.9+
# Node 26 + npm cho dashboard (đã có hoặc brew install node)
bash scripts/dev.sh              # mvn -DskipTests package  → BUILD_OK
bash scripts/test.sh             # mvn test → 609 test Java (85 XML; tổng 695/695 PASS với 61 Dashboard + 25 Python; baseline verify-2026-12-25.log là 663/663 + 32 test PR #23–#24)
bash scripts/initdb.sh           # tạo aegis.db: 26 bảng (db/001..004, giống hệt db/pg/001..004 trên PostgreSQL 18.3), foreign_key_check sạch
# KHÔNG nạp seed_demo.sql vào aegis.db: hash placeholder chặn đăng nhập; server tự seed 480 device + 9 mẫu SOP song ngữ
bash scripts/gen-server-cert.sh  # PKI 2 tầng: Internal Root CA certs/aegis-ca.p12/.crt + leaf aegis-server.p12 + aegis-truststore.p12 (password: aegis-demo)
```

## 2. Chạy server (9 dịch vụ mạng + Vite `:5173`)
Khuyên dùng bộ khởi chạy thống nhất: `./run` (Edge SQLite WAL), `./run ha-primary` / `./run ha-standby <host>:9448` (Active-Standby HA), `./run postgres` (PostgreSQL 18.3 + HikariCP), `./run --ws-tls --require-mtls` (`wss://` + mTLS). Server mở **9 cổng mạng**: `9443` TLS/mTLS EBSP/2.0 · `9444` WS/`--ws-tls` `wss://` (kiểm `Origin` chặt) · `9445` Java `WebBridgeServer` loopback · `9446` TLS RMI loopback (JEP 290 cả 3 phía) · `9447` HTTP (`/healthz`, `/metrics`, `/cap/{id}.xml` CAP 1.2 XML-DSig) · `9448` HA TLS replication (`haEpoch` + PG `pg_try_advisory_lock`) · `9449` TLS `AlertArchive` (JEP 290) · `9999` UDP Discovery (`nonce`/`serverId`) · `239.10.10.10:9998` Scoped Ed25519 Multicast.

Hoặc chạy thủ công `ServerMain`:
```bash
mvn -q -pl aegis-server dependency:build-classpath -Dmdep.outputFile=cp.txt
# cp.txt nằm trong aegis-server/; kèm target/classes của module anh em (jar ~/.m2 có thể cũ)
java -cp "aegis-server/target/classes:aegis-core/target/classes:aegis-persistence/target/classes:aegis-protocol/target/classes:aegis-network-lab/target/classes:$(cat aegis-server/cp.txt)" \
  aegis.server.ServerMain --db aegis.db --keystore certs/aegis-server.p12 --storepass aegis-demo
```
Output mong đợi:
```
AEGIS EBS server ready
  EBSP/2.0 TLS : localhost:9443
  status feed  : ws://localhost:9444/ (status/1)
  demo operators: admin/admin-demo-secret (SYSTEM_ADMIN),
    secops/secops-demo-secret (building), floor7/floor7-demo-secret (floor 7)
  demo devices: DEV-A-F01-A-01.. (credential device-demo-secret)
```

## 3. Chạy ứng dụng Desktop JavaFX (`OperatorApp` & `ClientApp`)
**Cách nhanh nhất (khuyên dùng):**
```bash
./run operator-ui auto                 # Operator & Admin Console (3 tab, TLS/mTLS :9443, Tab 3 có Lọc thiết bị + gợi ý cắt ngưỡng 150 / N trong khung 64 KiB)
./run client DEV-A-F05-B-01 auto       # Workstation Client (PowerShell trên Windows: .\run.cmd operator-ui auto và .\run.cmd client DEV-A-F05-B-01 auto)
```
Hoặc chạy trực tiếp bằng Maven:
```bash
mvn -pl aegis-client javafx:run -Djavafx.args="--host localhost --port 9443 \
  --device-id DEV-A-F01-A-01 --device-secret device-demo-secret \
  --truststore ../certs/aegis-truststore.p12 \
  --truststore-password aegis-demo --inbox client-inbox.db --sound"
# javafx:run chạy từ aegis-client/ → truststore dùng ../certs/…
```
`ClientApp` hiện banner SIMULATION, trạng thái `CONNECTING → ONLINE`, popup không khóa tái sử dụng đa chu kỳ (`PopupActionController`), âm thanh thuần `javax.sound.sampled` (không khóa AWT trên Windows), hiển thị đầy đủ `sosId` UUID trên dòng riêng phía trên thanh đáy và tự kết nối lại khi HA failover; bấm **Xác nhận an toàn (`ACK_USER`)** để gửi `ACK_USER`.

## 4. Chạy simulator (fleet headless + fault injection)
```bash
mvn -pl aegis-simulator org.codehaus.mojo:exec-maven-plugin:3.2.0:exec \
  -Dexec.executable=java -Dexec.args="-classpath %classpath aegis.simulator.SimulatorMain \
  --agents 100 --scenario mixed --seed 42 --host localhost --port 9443 \
  --device-prefix SIM-DEV --device-secret device-demo-secret \
  --truststore ../certs/aegis-truststore.p12 --truststore-password aegis-demo --duration 30"
# exec:exec chạy từ aegis-simulator/ → ../certs/…; fleet SIM-DEV-* phải đăng ký trước (docs/guides/BUILD.md §2.2)
```
Scenarios: `clean | lossy | delayed | duplicate | flaky | mixed`. In SUMMARY (agents, connects, alerts, ACK sent/dropped/delayed, disconnects, SYNC, heartbeats).

## 5. Mở dashboard 3D (**7 tab** · Eco GPU Mode · Night Sky Dome)
```bash
cd aegis-dashboard && npm install && npm run dev   # http://localhost:5173 (61 test, 0 console error / 0 Three.js warning)
```
Tự nối `ws://localhost:9444` (hỗ trợ `?ws=wss://localhost:9444` khi server bật `--ws-tls`); chưa có server → MOCK FEED. **Phím `1–7` chuyển đủ 7 tab:** `Twin` · `Sự cố (Incidents)` · `Chaos` *(UI Mock)* · `Báo cáo (Reports)` · `Phễu (Funnel)` · **`Vận hành (Operator)`** · **`Quản trị (Admin)`**. Tab Vận hành và Quản trị dùng **Java `WebBridgeServer` tích hợp sẵn** tại `http://127.0.0.1:9445` (RAM-only Bearer, 8h Operator TTL, không dùng cầu nối Python runtime) để publish/update/all-clear/cancel alert thật, start/stop fleet device, tìm kiếm + lọc tầng trong 480 thiết bị (`#admin-device-search`, `#admin-device-floor`), đăng xuất (`#admin-logout`) và kiểm định chuỗi băm SHA-256 (**Audit Verify**). Tòa nhà 3D có **Eco GPU Mode** mặc định bật, **Night Sky Dome**, tooltip 40 phòng, đổi màu zone theo severity và click tầng để fly-to/cutaway/explode.

## 6. Phát cảnh báo FIRE_DRILL (operator)
Dùng tab **Vận hành (Operator)** trên dashboard (mục 0), ứng dụng desktop JavaFX `OperatorApp` (`./run operator-ui auto`), CLI Java `./run operator publish|status|cancel`, hoặc harness `scripts/ebsp.py`. Quy trình quan sát được:
1. Operator `ALERT_CREATE`/`ALERT_PUBLISH` (requestId idempotent) → server kiểm RBAC + snapshot target.
2. Sharded `FanoutEngine` (4 worker) đẩy `ALERT_PUSH` tới thiết bị target (`CRITICAL` ưu tiên).
3. Client lưu durable inbox (SQLite WAL / LittleFS) → `ACK_RECEIVED`; người bấm → `ACK_USER`.
4. Mất ACK → server retry `3s/6s/12s` (tối đa 3 lần retry = 4 attempt → `FAILED`) cùng `deliveryId`, `messageId` mới.
5. Client disconnect → reconnect `SYNC_REQUEST` → nhận alert active + tombstone hủy.
6. Server restart → `RecoveryScanner` khôi phục delivery dở từ DB; hoặc Active-Standby HA (`kill -9`) failover `1,99 s` (chuẩn) / `2,39 s` (mTLS) / `3,63 s` (ESP32-S3) / `9,998 s` (Mac→Win), `0` mất tin.
7. Floor manager phát trái scope → `FORBIDDEN` + `audit_events` nối chuỗi băm SHA-256.

## 7. Kiểm định, Chaos, Benchmark & Công cụ Tier-2
```bash
./run verify-audit             # kiểm định chuỗi băm SHA-256 kiểm toán (SQLite / PostgreSQL)
./run rmi                      # truy vấn TLS RMI :9446 (Bài 9, JEP 290 cả 3 phía)
./run archive                  # tải TLS AlertArchive :9449 (Bài 6, JEP 290)
bash scripts/bench-load.sh     # benchmark chịu tải → docs/evidence/benchmark/<runId>/
bash scripts/chaos-run.sh      # chaos scenarios → docs/evidence/chaos/
bash scripts/demo-e2e.sh       # chạy tay end-to-end
```
Mỗi run kèm `summary.json` (runId, commit SHA, máy đo, p50/p95/p99, ACK rate, retry). Số liệu thực đo nổi bật: **695/695 test PASS**, 500-client **`500/500 ACK`** (`0` retry, publish `32,79 ms`, DB `p50=428,30/p95=828,97/p99=855,13 ms`), **12/12 `H01–H12` + `3,63 s` HA** trên ESP32-S3 thật, Scoped Multicast 10% (`−84,8% / −85,5%` vs `full100` pull, `+150,0% / +59,5%` vs `TCP_SCOPED_FANOUT`).

## 8. Phân quyền (5 vai trò · OWASP Argon2id `19 MiB`)
Mọi tài khoản và 480 thiết bị seed dùng **OWASP Argon2id `19 MiB`** (`19.456 KiB`), hỗ trợ `--unique-device-secrets` và 9 mẫu SOP song ngữ.

| Role | Làm được |
|---|---|
| `admin` (`SYSTEM_ADMIN`) | mọi tòa nhà, quản lý user/role/device, tìm kiếm 480 thiết bị, publish/cancel, kiểm định Audit |
| `secops` (`SECURITY_OPERATOR`) | publish/update/cancel trong building được cấp |
| `floor7` (`FLOOR_MANAGER`) | publish/update/cancel chỉ tầng 7 (phát tầng khác → `FORBIDDEN`) |
| `employee` (`EMPLOYEE`) | nhận cảnh báo + `ACK_USER`, không có quyền publish |
| `DEV-A-F{01..10}-{A..D}-{01..12}` (`DEVICE`) | 480 thiết bị mẫu nhận push, gửi `ACK_RECEIVED`/`ACK_USER`/`SYNC`/`DEVICE_SOS` |

## 9. Khắc phục sự cố
- **Windows PowerShell báo không tìm thấy `run.cmd`**: PowerShell bắt buộc dùng **`.\run.cmd ...`** (không gõ trần `run.cmd`; CMD dùng `run.cmd ...`).
- **Port bận**: đổi `--port`/cổng hoặc kill process cũ.
- **Cert lỗi**: chạy lại `bash scripts/gen-server-cert.sh`; client phải dùng đúng `certs/aegis-truststore.p12` (Internal Root CA).
- **Multicast không chạy (macOS `lo0`/Tailscale)**: network-lab tự fallback unicast; demo multicast dùng LAN thật 2 máy.
- **JavaFX headless**: dùng simulator + dashboard thay client GUI.

## 10. Mô hình demo 3 vai trò

Ba vai trò chiếu cùng lúc (chi tiết: [`docs/guides/DEMO-3ROLES.md`](DEMO-3ROLES.md)):

- **3D twin** — dashboard Three.js (**7 tab**, Eco GPU Mode, Night Sky Dome): màn hình nhìn, zone đổi màu theo severity; timeline/replay, chaos (UI Mock), reports, delivery funnel. Không phát lệnh từ khung 3D.
- **Zone client** — JavaFX desktop (`./run client DEV-A-F05-B-01 auto` / PowerShell `.\run.cmd client DEV-A-F05-B-01 auto`) và/hoặc ESP32-S3 (`DEV-A-F05-A-02`): nhận alert đúng zone, lưu inbox bền vững, gửi `ACK_RECEIVED`; người bấm **Xác nhận an toàn (`ACK_USER`)** → `ACK_USER`.
- **Admin console** — tab **Quản trị (Admin)** trên dashboard (Java `WebBridgeServer` `:9445`) và/hoặc Tab 3 trên JavaFX `OperatorApp` (`./run operator-ui auto`): giám sát fleet/trạng thái; tìm kiếm & lọc tầng 480 thiết bị; duyệt/thu hồi grant `PUBLISH` (`ADMIN_GRANT_APPROVE`/`ADMIN_GRANT_REVOKE`), cấp/khóa thiết bị Argon2id `19 MiB`, đăng xuất (`#admin-logout`), đọc `audit_events` và kiểm định chuỗi băm SHA-256 (**Audit Verify**).

Tailscale: dùng được cho TCP/TLS/dashboard qua IP `100.x` (nhớ thêm `--extra-san ip:100.x.y.z` khi tạo cert server vì client kiểm `HTTPS` SAN); **không** dùng cho multicast Bài 8 (TTL=1, overlay L3) — dùng LAN vật lý hoặc fallback unicast (xem mục 9). Luồng demo 5 bước xem [`docs/guides/DEMO-3ROLES.md`](DEMO-3ROLES.md).
